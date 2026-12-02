// Atmosphere VM adapted from dm/host/hle_cheats.c (MIT, copyright 2026 seedds).
// Android evaluates the same instruction formats in the title's own game process.
#include "dm.h"
#include <errno.h>
#include <inttypes.h>
#include <pthread.h>
#include <stdarg.h>
#include <stdatomic.h>
#include <strings.h>
#include <sys/uio.h>
#include <unistd.h>

enum { CHEAT_MAX = 256, INS_MAX = 0x2000, VM_STEP_CAP = 65536 };
typedef struct {
    char name[256], why[80];
    uint32_t ins[INS_MAX];
    int nins, master, broken, dead, heap_wait, failed;
} cheat_t;

static cheat_t g_cheats[CHEAT_MAX];
static unsigned g_count;
static module_t *g_main_mod;
static pthread_once_t load_once = PTHREAD_ONCE_INIT;
static pthread_mutex_t run_lock = PTHREAD_MUTEX_INITIALIZER;
static _Atomic int reload_requested;
static unsigned remaining_steps;

void svc_cheat_heap_range(uint64_t *base, size_t *opened);
void svc_guest_range(uint8_t **base, size_t *size);
void svc_alias_range(uint8_t **base, size_t *size, uint64_t *mapped);
int dm_guest_as_contains(uintptr_t address);
uint64_t dm_android_cheat_buttons(void);
void dm_android_baked_load(const module_t *main);
void dm_android_baked_begin(void);
void dm_android_baked_end(void);
int dm_android_baked_write(const char *owner, uint64_t address, unsigned width, uint64_t value);

static void cheat_kill(cheat_t *cheat, const char *format, ...) {
    if (cheat->dead) return;
    cheat->dead = 1;
    va_list args;
    va_start(args, format);
    vsnprintf(cheat->why, sizeof cheat->why, format, args);
    va_end(args);
    LOG("[RED] cheat \"%s\" disabled: %s", cheat->name, cheat->why);
}

static unsigned op_kind(uint32_t w) {
    unsigned op = w >> 28;
    if (op >= 0xC) op = (op << 4) | ((w >> 24) & 0xF);
    if (op >= 0xF0) op = (op << 4) | ((w >> 20) & 0xF);
    return op;
}

// Conditional begins (1 / 8 / C0 / C4): when a failed conditional is skipped, its whole nested block must be walked to its
// own end / else, so each of these increases the depth counter
static int op_cond_begin(unsigned op) { return op == 1 || op == 8 || op == 0xC0 || op == 0xC4; }

// The reason of the last decode failure (UNSUP / ins_unsupported), for the run's own message. A dry run never marks the
// cheat (a preview must leave it as it was: the decoder runs under the dry flag only from vm_run / vm_skip, and a
// failure there is described, not recorded), so the reason lives here rather than only in c->why
static char g_dec_why[48];
static int ins_unsupported(cheat_t *cheat, const uint32_t *word) {
    snprintf(g_dec_why, sizeof g_dec_why, "unsupported opcode %X", op_kind(*word));
    cheat->broken = 1;
    return 0;
}

#define UNSUP(c, what) do { snprintf(g_dec_why, sizeof g_dec_why, "%s", what); (c)->broken = 1; return 0; } while (0)

// The instruction the way the run and the load verdict must both see it: fields from the reference's decode, one place.
// rel = the 40-bit (36-bit for A / C0) relative address, val = the static value / a loop's iterations / the key mask;
// s = the source register (A) or the compared register (C0), o = the offset type (A) or the operand type (C0)
typedef struct {
    unsigned op, len, t, m, r, x, c, flags, s, o;
    uint64_t rel, val;
} ins_t;

// The width nibble every sized form shares: 1, 2, 4 or 8 bytes
static int width_ok(unsigned t) { return t == 1 || t == 2 || t == 4 || t == 8; }

// The width's mask for conditions, arithmetic results and immediates (the reference truncates to the width)
static uint64_t width_mask(unsigned t) { return t == 8 ? UINT64_MAX : (1ull << (8 * t)) - 1; }

// Decode the instruction at p (n words left) or 0 when it cannot run here (c->why: why). Mirrors the reference
// DecodeNextOpcode field by field, so the run never miscounts a word; outside what the host implements
// (opcodes 0..A, C0..C4 with the reference's value widths and its six comparisons) the verdict is unsupported. The
// memory-type nybble is never a verdict: every value selects a base (region_base), as the reference's
// GetCheatProcessAddress has a base for each (5..F share main's)
static int ins_dec(cheat_t *c, const uint32_t *p, int n, ins_t *o) {
    unsigned t;
    if (n <= 0) UNSUP(c, "truncated");
    memset(o, 0, sizeof *o);
    uint32_t w = p[0];
    o->op = op_kind(w); o->len = 1;
    switch (o->op) {
        case 0: {   // 0TMR00AA AAAAAAAA VVVVVVVV (VVVVVVVV): store the value at memory base + rel + reg[r]
                    // (the reference adds the offset register unconditionally: all registers start at 0)
            if ((t = (w >> 24) & 0xF, !width_ok(t))) UNSUP(c, "width");
            o->m = (w >> 20) & 0xF;
            o->t = t; o->r = (w >> 16) & 0xF;
            if (n < 2) UNSUP(c, "truncated");
            o->rel = ((uint64_t)(w & 0xFF) << 32) | p[1];
            o->len = 3;
            if (o->t == 8) {   // a width-8 value comes in the reference's word order: first dword high, second low
                if (n < 4) UNSUP(c, "truncated");
                o->val = ((uint64_t)p[2] << 32) | p[3]; o->len = 4;
            } else o->val = p[2];
        } break;
        case 1: {   // 1TMCXrAA AAAAAAAA VVVVVVVV (VVVVVVVV): compare memory at base + rel (+ reg[x] for X=1) with the value
            if ((t = (w >> 24) & 0xF, !width_ok(t))) UNSUP(c, "width");
            o->m = (w >> 20) & 0xF;
            o->t = t; o->c = (w >> 16) & 0xF;
            if (o->c < 1 || o->c > 6) UNSUP(c, "condition");   // only the six comparisons run
            o->flags = ((w >> 12) & 0xF) != 0;                 // X, taken as a boolean like the reference does
            o->x = (w >> 8) & 0xF;
            if (n < 2) UNSUP(c, "truncated");
            o->rel = ((uint64_t)(w & 0xFF) << 32) | p[1];
            o->len = 3;
            if (o->t == 8) {
                if (n < 4) UNSUP(c, "truncated");
                o->val = ((uint64_t)p[2] << 32) | p[3]; o->len = 4;
            } else o->val = p[2];
        } break;
        case 2:     // 2X000000: end of a conditional, else for X = 1 (the reference reads it as an else flag)
            o->flags = ((w >> 24) & 0xF) == 1;
            break;
        case 3: {   // 300R0000 VVVVVVVV starts (the reference's Loop, reg r counted), 310R0000 ends (the same r again;
                    // any X but 0 at nibble 1 is the end form, the way DecodeNextOpcode reads start_loop == 0)
            o->flags = ((w >> 24) & 0xF) != 0;
            o->r = (w >> 16) & 0xF;
            if (!o->flags) {
                if (n < 2) UNSUP(c, "truncated");
                o->val = p[1]; o->len = 2;
            }
        } break;
        case 4: {   // 400R0000 VVVVVVVV VVVVVVVV: reg[r] = the 64-bit value
            if (n < 3) UNSUP(c, "truncated");
            o->r = (w >> 16) & 0xF;
            o->val = ((uint64_t)p[1] << 32) | p[2]; o->len = 3;
        } break;
        case 5: {   // 5TMR00AA / 5T0R10AA / 5T0R2SAA / 5TMR3SAA AAAAAAAA: reg[r] = the width bytes of one address
            if ((t = (w >> 24) & 0xF, !width_ok(t))) UNSUP(c, "width");
            o->t = t; o->m = (w >> 20) & 0xF; o->r = (w >> 16) & 0xF;
            o->flags = (w >> 12) & 0xF; o->x = (w >> 8) & 0xF;   // flags: 0 fixed, 1 reg[r] + rel, 2 reg[x] + rel, 3 region + reg[x] + rel
            if (o->flags > 3) UNSUP(c, "operand");
            if (n < 2) UNSUP(c, "truncated");
            o->rel = ((uint64_t)(w & 0xFF) << 32) | p[1]; o->len = 2;
        } break;
        case 6: {   // 6T0RIor0 VVVVVVVV VVVVVVVV: the value at reg[r] (+ reg[x] for o=1), reg[r] + width for I=1
            if ((t = (w >> 24) & 0xF, !width_ok(t))) UNSUP(c, "width");
            if (n < 3) UNSUP(c, "truncated");
            o->t = t; o->r = (w >> 16) & 0xF;
            o->flags = (((w >> 12) & 0xF) != 0) | (((w >> 8) & 0xF) != 0) << 1;   // 1 = increment reg[r], 2 = add reg[x]
            o->x = (w >> 4) & 0xF;
            o->val = ((uint64_t)p[1] << 32) | p[2]; o->len = 3;
        } break;
        case 7: {   // 7T0RC000 VVVVVVVV: reg[r] performs the width arithmetic with the value
            if ((t = (w >> 24) & 0xF, !width_ok(t))) UNSUP(c, "width");
            if ((o->c = (w >> 12) & 0xF) > 4) UNSUP(c, "arithmetic");   // the five legacy operations
            o->t = t; o->r = (w >> 16) & 0xF;
            if (n < 2) UNSUP(c, "truncated");
            o->val = p[1]; o->len = 2;
        } break;
        case 8:     // 8kkkkkkk: a 28-bit mask, every key of it held on any controller (the reference ORs the held keys of
                    // the handheld and players 1..8; dm_cheats_keys ORs every input source the same way). The DM_BTN_*
                    // bit order (nn::hid::NpadButton), the sticks' directions on 16..23 (dm_input.h); the Joy-Cons' SL / SR
                    // on 24..27 can never be held here, no input source of this host reports them, so such a mask is never met
            o->val = w & 0x0FFFFFFFu;
            break;
        case 9: {   // 9TCRSIs0 (VVVVVVVV (VVVVVVVV)): reg[r] = reg[s] op operand, the operand reg[x] or, for I != 0, an
                    // immediate of T bytes (the low T bytes of one word; two words, high first, for T = 8); C the math
                    // type (0..9 integer, 10..13 float); the result is truncated to T bytes at run time
            if ((t = (w >> 24) & 0xF, !width_ok(t))) UNSUP(c, "width");
            o->t = t; o->c = (w >> 20) & 0xF; o->r = (w >> 16) & 0xF; o->s = (w >> 12) & 0xF;
            o->flags = ((w >> 8) & 0xF) != 0; o->x = (w >> 4) & 0xF;
            if (o->flags) {
                if (n < (t == 8 ? 3 : 2)) UNSUP(c, "truncated");
                o->val = t == 8 ? ((uint64_t)p[1] << 32) | p[2] : p[1] & width_mask(t); o->len = t == 8 ? 3 : 2;
            }
        } break;
        case 0xA: { // ATSRIOxa (aaaaaaaa): store reg[s] (width T) at an address from reg[r] and the offset type O:
                    // 0 reg[r], 1 reg[r] + reg[x], 2 reg[r] + a, 3 region x + reg[r], 4 region x + a, 5 region x + reg[r] + a;
                    // I (flags) adds the width to reg[r] afterwards
            if ((t = (w >> 24) & 0xF, !width_ok(t))) UNSUP(c, "width");
            o->t = t; o->s = (w >> 20) & 0xF; o->r = (w >> 16) & 0xF;
            o->flags = ((w >> 12) & 0xF) != 0; o->o = (w >> 8) & 0xF; o->x = (w >> 4) & 0xF;
            if (o->o > 5) UNSUP(c, "operand");
            if (o->o >= 3) o->m = o->x;
            if (o->o == 2 || o->o == 4 || o->o == 5) {
                if (n < 2) UNSUP(c, "truncated");
                o->rel = ((uint64_t)(w & 0xF) << 32) | p[1]; o->len = 2;
            }
        } break;
        case 0xC0: {   // C0TcSX..: compare reg[s] (width T) with operand X under condition c, a conditional block like 1:
                       // 0 memory region M + a, 1 region M + reg[r], 2 reg[R] + a, 3 reg[R] + reg[r], 4 a static value,
                       // 5 another register
            if ((t = (w >> 20) & 0xF, !width_ok(t))) UNSUP(c, "width");
            o->t = t; o->c = (w >> 16) & 0xF;
            if (o->c < 1 || o->c > 6) UNSUP(c, "condition");
            o->s = (w >> 12) & 0xF; o->o = (w >> 8) & 0xF;
            switch (o->o) {
                case 0: case 1:
                    o->m = (w >> 4) & 0xF;
                    if (o->o == 1) { o->x = w & 0xF; break; }
                    if (n < 2) UNSUP(c, "truncated");
                    o->rel = ((uint64_t)(w & 0xF) << 32) | p[1]; o->len = 2;
                    break;
                case 2:
                    o->r = (w >> 4) & 0xF;
                    if (n < 2) UNSUP(c, "truncated");
                    o->rel = ((uint64_t)(w & 0xF) << 32) | p[1]; o->len = 2;
                    break;
                case 3: o->r = (w >> 4) & 0xF; o->x = w & 0xF; break;
                case 4:
                    if (n < (t == 8 ? 3 : 2)) UNSUP(c, "truncated");
                    o->val = t == 8 ? ((uint64_t)p[1] << 32) | p[2] : p[1]; o->len = t == 8 ? 3 : 2;
                    break;
                case 5: o->x = (w >> 4) & 0xF; break;
                default: UNSUP(c, "operand");
            }
        } break;
        case 0xC1:  // C10D0Sx0: the operation x (c) between reg[d] (r) and saved[s]: 0 reg[d] = saved[s], 1 saved[d] = reg[s],
                    // 2 saved[d] = 0, 3 reg[d] = 0 (any other x restores, the reference's default)
            o->r = (w >> 16) & 0xF; o->s = (w >> 8) & 0xF; o->c = (w >> 4) & 0xF;
            break;
        case 0xC2:  // C2x0XXXX: the C1 operation x (c) on every register i whose bit of the 16-bit mask (val) is set, reg[i] <-> saved[i]
            o->c = (w >> 20) & 0xF; o->val = w & 0xFFFF;
            break;
        case 0xC4: {   // C4r00000 kkkkkkkk kkkkkkkk: a 64-bit key mask (high word first). r != 0 (flags): auto-repeat, met
                       // while every key is held like 8; r = 0: met only on the pass where the mask became fully held
            if (n < 3) UNSUP(c, "truncated");
            o->flags = ((w >> 20) & 0xF) != 0;
            o->val = ((uint64_t)p[1] << 32) | p[2]; o->len = 3;
        } break;
        case 0xC3:  // C3000XXx: static register XX: 0x00..0x7F read into reg[x], 0x80..0xFF written from reg[x]
            o->x = (w >> 4) & 0xFF; o->r = w & 0xF;
            break;
        default:    // B, C5..CF, F... (pause / resume, the debug log) and any unknown form
            return ins_unsupported(c, p);
    }
    if (o->len > (unsigned)n) UNSUP(c, "truncated");   // the cheat's words end in the middle of an instruction
    return (int)o->len;
}


// Only ranges owned by the guest and confirmed before asking the kernel to copy
// may be reached. process_vm_* obeys page protection even as the guest remaps.
static int guest_range(uint64_t address, unsigned width, int write) {
    if (!width || address + width < address) return 0;
    for (int index = 0; index < g_nmod; index++) {
        module_t *module = &g_mod[index];
        uint64_t base = (uintptr_t)module->base, off = address - base;
        if (!base || address < base || off >= module->size) continue;
        if (!module->key_page_off || off >= module->key_page_off || width > module->key_page_off - off) return 0;
        uint64_t text = (module->text_end + 0x3fff) & ~UINT64_C(0x3fff);
        return !write || (off >= module->data_off && off >= text);
    }
    return dm_guest_as_contains(address) && dm_guest_as_contains(address + width - 1);
}

static int copy_guest(uint64_t address, void *value, unsigned width, int write) {
    if (!guest_range(address, width, write)) return -1;
    struct iovec local = { value, width }, remote = { (void *)(uintptr_t)address, width };
    if (write) dm_guest_write_prepare(remote.iov_base, width);
    ssize_t copied = write ? process_vm_writev(getpid(), &local, 1, &remote, 1, 0)
                           : process_vm_readv(getpid(), &local, 1, &remote, 1, 0);
    return copied == (ssize_t)width ? 0 : -1;
}

static void failed_access(cheat_t *cheat, const char *operation, uint64_t address) {
    if (!cheat->failed) LOG("[RED] cheat \"%s\": failed to %s guest address %#" PRIx64, cheat->name, operation, address);
    cheat->failed = 1;
}

static int cheat_read(cheat_t *cheat, uint64_t address, unsigned width, uint64_t *out) {
    uint64_t result = 0;
    if (copy_guest(address, &result, width, 0)) {
        failed_access(cheat, "read", address);
        return -1;
    }
    *out = result;
    return 0;
}

static void cheat_write(cheat_t *cheat, uint64_t address, unsigned width, uint64_t value) {
    if (dm_android_baked_write(cheat->name, address, width, value)) return;
    if (copy_guest(address, &value, width, 1)) failed_access(cheat, "write", address);
}

// ---------- the cheat VM: one pass ----------

static uint64_t g_reg[16];     // the reference's registers: reset once per pass, shared by its cheats
static uint64_t g_saved[16];   // the reference's saved values (C1 / C2): reset once per pass with the registers, shared the same way
static uint64_t g_held;        // the keys held, read once at the start of the pass (the reference's one GetKeysHeld per
                               // Execute): every key conditional (8, C4) of the pass sees the same keys. Written under g_lock only
static uint64_t g_keyold;      // the keys held at the end of the last pass that ran a cheat (the reference's s_keyold, one
                               // static for every C4): a C4 without auto-repeat is met only when its mask is held now and
                               // was not fully held then. Never updated by a dry run. Under g_lock only
static uint64_t g_looptop[16]; // the reference's loop tops, word indexes into the program that set them; each cheat is its own
                               // program here, so they are reset at the start of every cheat (vm_run): a loop end without
                               // its start jumps to word 0 of its own cheat, never to an index inside another cheat's words
static uint64_t g_static[256];              // the reference's static registers (C3): kept across passes, cleared on load

// Region base for the memory-type nybble m, the reference's GetCheatProcessAddress table (docs/reference/cheats.md,
// Memory regions): 0 main NSO, 1 heap, 2 alias, 3 aslr, 4 non-relative (the offset is an absolute address), 5..F main
// (the reference's default case). The bases come from the host's own layout: main from the loader, the heap and the
// block and the alias region from hle_svc.c (dm_guest_heap_range, svc_guest_range, svc_alias_range). The caller checks
// region_ready(m) first: with no span open the base is 0, and a cheat resolved against 0 could by luck fall inside
// main's mapped span, which a failed-access line then does not explain
static uint64_t region_base(int m) {
    uint64_t hb; size_t hopen;
    switch (m) {
        case 1: svc_cheat_heap_range(&hb, &hopen); return hb && hopen ? hb : 0;
        case 2: { uint8_t *ap = NULL; size_t an = 0; uint64_t mapped; svc_alias_range(&ap, &an, &mapped); return (uint64_t)(uintptr_t)ap; }
        case 3: { uint8_t *as = NULL; size_t n = 0; svc_guest_range(&as, &n); return (uint64_t)(uintptr_t)as; }
        case 4: return 0;
        default: return g_main_mod ? (uint64_t)(uintptr_t)g_main_mod->base : 0;
    }
}

// The named region must have its base right now: a cheat that names the heap (region 1) before the game's first
// SetHeapSize would compute its addresses from base 0, so its pass stops here and it waits (logged once): a cheat turned
// on from <build>.enabled at launch runs as soon as the game opens its heap instead of failing its accesses before that.
// The alias region (2) is ready as soon as the block is reserved, which is before any cheat runs; its base must lie in
// the block, else region 2 stays refused, logged once
static int region_ready(cheat_t *c, int m) {
    if (m == 1) {
        uint64_t hb; size_t hopen; svc_cheat_heap_range(&hb, &hopen);
        if (hb && hopen) return 1;
        if (!c->heap_wait) { c->heap_wait = 1; LOG("cheats: \"%s\" waits for the game's heap (region 1 has no span opened yet)", c->name); }
        return 0;
    }
    if (m == 2) {
        static int warned;
        uint64_t ab = region_base(2), as = region_base(3);
        if (!ab || !as) {   // the block is not reserved yet (the idle thread passes from start-up, before mem_init): wait, silently
            return 0;
        }
        if (dm_guest_as_contains((uintptr_t)ab)) return 1;
        if (!warned++) LOG("[RED] cheat \"%s\": region 2 (alias) refused: its base 0x%llx is not in the guest block at 0x%llx", c->name, (unsigned long long)ab, (unsigned long long)as);
        return 0;
    }
    if (m == 3) return region_base(3) != 0;
    if (m == 4) return 1;
    return g_main_mod != NULL;   // main is always mapped by the time a cheat file was picked
}

// Skipping a failed / finished conditional the reference's way: walk nested begins and ends (each counted once at its
// decode), and a not-taken if also meets its else at the same depth as the skip's end (the else block is skipped too)
static int vm_skip(cheat_t *c, const uint32_t *ins, int nins, int *pidx, int *pdepth, int is_if) {
    int desired = *pdepth - 1;
    while (*pdepth > desired && *pidx < nins) {
        ins_t in;
        int len = ins_dec(c, ins + *pidx, nins - *pidx, &in);
        if (len <= 0) return -1;      // validated before the first pass; keep the walk safe anyway
        if (op_cond_begin(in.op)) (*pdepth)++;
        else if (in.op == 2) {
            if (!in.flags) (*pdepth)--;
            else if (is_if && *pdepth - 1 == desired) { *pidx += len; return 0; }   // an else of a not-taken if: stop there
        }
        *pidx += len;
    }
    return 0;
}

// The float operations of opcode 9 (c = 10 add, 11 sub, 12 mul, 13 div) on the bit patterns of the two operands, the
// way the reference's bit_casts have them: T = 4 single precision on the low 32 bits of each operand, T = 8 double, any
// other width 0. Plain IEEE arithmetic (the build has no fast-math): a NaN, an infinity (a division by 0 traps nowhere)
// (the pass runs on the game's presenting thread, so a game that sets FPCR flush-to-zero or another rounding mode sees its own settings in these results, where dmnt in its own process would not: rare, and no game is known to)
// or a denormal comes out bit for bit as the Switch's own FPU gives it
static uint64_t float_math(unsigned c, unsigned t, uint64_t a, uint64_t b) {
    if (t == 4) {
        uint32_t ua = (uint32_t)a, ub = (uint32_t)b, ur; float x, y, r;
        memcpy(&x, &ua, 4); memcpy(&y, &ub, 4);
        r = c == 10 ? x + y : c == 11 ? x - y : c == 12 ? x * y : x / y;
        memcpy(&ur, &r, 4);
        return ur;
    }
    if (t == 8) {
        uint64_t ur; double x, y, r;
        memcpy(&x, &a, 8); memcpy(&y, &b, 8);
        r = c == 10 ? x + y : c == 11 ? x - y : c == 12 ? x * y : x / y;
        memcpy(&ur, &r, 8);
        return ur;
    }
    return 0;
}

// The six comparisons in the reference's number order (opcodes 1 and C0, both unsigned): 1 >, 2 >=, 3 <, 4 <=, 5 ==, 6 !=
static int cond_met(unsigned cond, uint64_t got, uint64_t want) {
    return cond == 1 ? got > want : cond == 2 ? got >= want : cond == 3 ? got < want :
           cond == 4 ? got <= want : cond == 5 ? got == want : got != want;
}

// One pass of cheat c; the VM state is whatever the caller reset. Returns -1 when the cheat killed itself (its
// word-boundary verdicts already marked it broken at load; a skip over a shuffled word could still fail here)
static int vm_run(cheat_t *c) {
    const uint32_t *ins = c->ins; int nins = c->nins;
    int idx = 0, depth = 0;   // like the reference Execute: one instruction pointer, one conditional depth
    long steps = 0;
    memset(g_looptop, 0, sizeof g_looptop);   // loop tops index this cheat's own words (see their declaration); the registers stay
    while (idx < nins) {
        if (!remaining_steps) return -1;
        remaining_steps--;
        if (++steps > VM_STEP_CAP) { cheat_kill(c, "over %d instructions in one pass: runaway loop", VM_STEP_CAP); return -1; }
        ins_t in;
        int len = ins_dec(c, ins + idx, nins - idx, &in);
        if (len <= 0) { cheat_kill(c, "malformed instruction at word %d (%s)", idx, g_dec_why); return -1; }
        switch (in.op) {
            case 0: {   // static store: base + rel + reg[r] (the bounds check is the span check inside cheat_write)
                if (!region_ready(c, in.m)) return -1;
                cheat_write(c, region_base(in.m) + in.rel + g_reg[in.r], in.t, in.val & width_mask(in.t));
            } break;
            case 8: case 0xC4: case 1: {   // key-press conditionals (8, C4) / memory conditional (1): depth counted like the reference, before the verdict
                depth++;
                int met = 1;
                if (in.op == 8) {
                    met = (g_held & in.val) == in.val;   // every key of the mask held (the keys of this pass)
                } else if (in.op == 0xC4) {
                    // Every key of the 64-bit mask held now; without auto-repeat, only if the mask was not fully held at
                    // the end of the last pass (the reference's one s_keyold, which no C4 of the pass changes: two C4s
                    // of the same mask both fire on that pass). An empty mask without auto-repeat is never met: the old
                    // keys always hold all of nothing, as they do in the reference
                    int now = (g_held & in.val) == in.val;
                    met = in.flags ? now : now && (g_keyold & in.val) != in.val;
                } else {
                    if (!region_ready(c, in.m)) return -1;   // the conditional reads the region it names
                    // The reference reads into a zeroed value and compares whatever is there afterwards: a failed read
                    // (counted by cheat_read) compares against 0, as docs/reference/cheats.md has it ("opcodes 1 and C0
                    // compare against 0")
                    uint64_t src = 0;
                    cheat_read(c, region_base(in.m) + in.rel + (in.flags ? g_reg[in.x] : 0), in.t, &src);
                    met = cond_met(in.c, src & width_mask(in.t), in.val & width_mask(in.t));
                }
                if (!met) { idx += len; if (vm_skip(c, ins, nins, &idx, &depth, 1)) return -1; continue; }   // block (else too) skipped
            } break;
            case 0xC0: {   // register conditional: reg[s] against memory, a static value or another register, a block like 1's;
                           // a memory operand that cannot be read stays 0 (the reference's zeroed value), the failure counted
                depth++;
                uint64_t want = 0, got = g_reg[in.s] & width_mask(in.t);
                switch (in.o) {
                    case 0: if (!region_ready(c, in.m)) return -1; cheat_read(c, region_base(in.m) + in.rel, in.t, &want); break;
                    case 1: if (!region_ready(c, in.m)) return -1; cheat_read(c, region_base(in.m) + g_reg[in.x], in.t, &want); break;
                    case 2: cheat_read(c, g_reg[in.r] + in.rel, in.t, &want); break;
                    case 3: cheat_read(c, g_reg[in.r] + g_reg[in.x], in.t, &want); break;
                    case 4: want = in.val; break;
                    default: want = g_reg[in.x]; break;
                }
                if (!cond_met(in.c, got, want & width_mask(in.t))) { idx += len; if (vm_skip(c, ins, nins, &idx, &depth, 1)) return -1; continue; }
            } break;
            case 2:   // end / else of a conditional: an else skips its block, a plain end closes the block
                if (in.flags) {   // an else: skip its block like the reference. An else at depth 0 is mismatched: the
                                  // reference aborts the whole of dmnt there (SkipConditionalBlock's R_ABORT_UNLESS on
                                  // the depth), which no host can copy; turning that one cheat off for the session is
                                  // the lenient choice, and the one file error the host keeps as a kill
                    if (depth == 0) { cheat_kill(c, "mismatched else at conditional depth 0"); return -1; }
                    idx += len; if (vm_skip(c, ins, nins, &idx, &depth, 0)) return -1; continue;
                }
                if (depth > 0) depth--;   // a plain end (a no-op at depth 0, the reference's own gracious assumption)
                break;
            case 3:   // loop: start (counter set, jump-back point kept), end (decrement, jump back until it reaches 0)
                if (!in.flags) { g_reg[in.r] = in.val; g_looptop[in.r] = idx + 2; idx += (int)in.len; continue; }
                g_reg[in.r]--;
                if (g_reg[in.r]) { idx = (int)g_looptop[in.r]; continue; }
                break;
            case 4:   // register = static 64-bit value
                g_reg[in.r] = in.val;
                break;
            case 5: {   // register = the width bytes of one address (fixed, by register, or region + register, the reference's four forms)
                uint64_t addr, v0 = 0;
                switch (in.flags) {
                    case 0: if (!region_ready(c, in.m)) return -1; addr = region_base(in.m) + in.rel; break;
                    case 1: addr = g_reg[in.r] + in.rel; break;
                    case 2: addr = g_reg[in.x] + in.rel; break;
                    default: if (!region_ready(c, in.m)) return -1; addr = region_base(in.m) + g_reg[in.x] + in.rel; break;
                }
                // The reference reads the T bytes straight into the register's storage (little-endian): a load narrower
                // than 8 bytes replaces the low T bytes and keeps the upper ones, it does not zero-extend
                // (docs/reference/cheats.md, opcode 5). A failed read leaves the register as it was (counted by cheat_read)
                if (cheat_read(c, addr, in.t, &v0) == 0) g_reg[in.r] = (g_reg[in.r] & ~width_mask(in.t)) | (v0 & width_mask(in.t));
            } break;
            case 6: {   // store the value at reg[r] (+ reg[x] for o=1); reg[r] gains the width for I=1, like the reference
                cheat_write(c, g_reg[in.r] + (in.flags & 2 ? g_reg[in.x] : 0), in.t, in.val & width_mask(in.t));
                if (in.flags & 1) g_reg[in.r] += in.t;
            } break;
            case 7: {   // register arithmetic the reference's order: the full dword (its u64 zero-extension) goes into
                        // the operation and only the result is truncated to the width, as its ((u8)(reg - 0x100)) does
                        // (masking the operand to the width first happens to give the same add / sub / mul, but there
                        // is no reason to rely on that). The shift counts are masked to 63 bits, aarch64's LSLV / LSRV
                uint64_t v = in.val, r = g_reg[in.r];
                switch (in.c) {
                    case 0: r += v; break;   // 0 add
                    case 1: r -= v; break;   // 1 sub
                    case 2: r *= v; break;   // 2 mul
                    case 3: r <<= (v & 63); break;   // 3 lsl
                    case 4: r >>= (v & 63); break;   // 4 lsr
                }
                g_reg[in.r] = r & width_mask(in.t);
            } break;
            case 9: {   // register arithmetic: reg[r] = reg[s] op (reg[x] or the immediate), the full 64-bit operands into the
                        // operation (the immediate already cut to T bytes, zero-extended, as the reference's GetVmInt gives
                        // it) and only the result truncated to the width; an unknown math type stores 0 (the reference's
                        // res_val stays 0). The shift counts are masked to 63 bits: the reference's C++ shift of a 64-bit
                        // value is undefined past 63, and the Switch's own core, where it compiles to LSLV / LSRV, takes
                        // the count modulo 64, as opcode 7 does here
                uint64_t a = g_reg[in.s], b = in.flags ? in.val : g_reg[in.x], r;
                switch (in.c) {
                    case 0: r = a + b; break;           // 0 add
                    case 1: r = a - b; break;           // 1 sub
                    case 2: r = a * b; break;           // 2 mul
                    case 3: r = a << (b & 63); break;   // 3 lsl
                    case 4: r = a >> (b & 63); break;   // 4 lsr
                    case 5: r = a & b; break;           // 5 and
                    case 6: r = a | b; break;           // 6 or
                    case 7: r = ~a; break;              // 7 not (the operand is ignored)
                    case 8: r = a ^ b; break;           // 8 xor
                    case 9: r = a; break;               // 9 move
                    case 10: case 11: case 12: case 13: r = float_math(in.c, in.t, a, b); break;   // float add / sub / mul / div
                    default: r = 0; break;              // 14, 15: no operation defined, the reference stores 0
                }
                g_reg[in.r] = r & width_mask(in.t);
            } break;
            case 0xC1:   // save / restore one register: 0 restore reg[r] from saved[s], 1 save reg[s] into saved[r], 2 clear saved[r], 3 clear reg[r]
                switch (in.c) {
                    case 1: g_saved[in.r] = g_reg[in.s]; break;
                    case 2: g_saved[in.r] = 0; break;
                    case 3: g_reg[in.r] = 0; break;
                    default: g_reg[in.r] = g_saved[in.s]; break;   // 0, and the reference's default for any other x
                }
                break;
            case 0xC2:   // the same operation on every register of the 16-bit mask, each with its own saved slot
                for (unsigned i = 0; i < 16; i++) {
                    if (!(in.val & (1u << i))) continue;
                    if (in.c == 1) g_saved[i] = g_reg[i]; else if (in.c == 2) g_saved[i] = 0; else if (in.c == 3) g_reg[i] = 0; else g_reg[i] = g_saved[i];
                }
                break;
            case 0xA: {   // store register: reg[s] (width) at the address of the offset type, reg[r] += width for I=1
                uint64_t addr;
                switch (in.o) {
                    case 0: addr = g_reg[in.r]; break;
                    case 1: addr = g_reg[in.r] + g_reg[in.x]; break;
                    case 2: addr = g_reg[in.r] + in.rel; break;
                    case 3: if (!region_ready(c, in.m)) return -1; addr = region_base(in.m) + g_reg[in.r]; break;
                    case 4: if (!region_ready(c, in.m)) return -1; addr = region_base(in.m) + in.rel; break;
                    default: if (!region_ready(c, in.m)) return -1; addr = region_base(in.m) + g_reg[in.r] + in.rel; break;
                }
                cheat_write(c, addr, in.t, g_reg[in.s] & width_mask(in.t));
                if (in.flags) g_reg[in.r] += in.t;
            } break;
            case 0xC3:   // static registers: 0x00..0x7F are read into a register, 0x80..0xFF written from one
                if (in.x < 0x80) g_reg[in.r] = g_static[in.x]; else g_static[in.x] = g_reg[in.r];
                break;
            default:
                cheat_kill(c, "instruction the VM does not run reached it");   // cannot happen: validation turned the cheat off
                return -1;
        }
        idx += len;
    }
    return 0;
}


static void load_cheats(void) {
    g_count = 0;
    const char *path = getenv("NX2A_ACTIVE_CHEATS");
    if (!path || !*path) return;
    FILE *file = fopen(path, "r");
    if (!file) return;
    for (int i = 0; i < g_nmod; i++) {
        if (!strcmp(g_mod[i].name, "main")) { g_main_mod = &g_mod[i]; break; }
    }
    char line[320], build[17];
    if (!g_main_mod || !fgets(line, sizeof line, file)
            || sscanf(line, "NX2ACHEATS2 %16[0-9A-Fa-f]", build) != 1 || strlen(build) != 16
            || strncasecmp(g_main_mod->build_id, build, 16) != 0) {
        fclose(file);
        LOG("[RED] enabled cheats do not match the guest build");
        return;
    }
    unsigned total = 0;
    while (g_count < CHEAT_MAX && fgets(line, sizeof line, file)) {
        cheat_t *cheat = &g_cheats[g_count];
        memset(cheat, 0, sizeof *cheat);
        unsigned words, master;
        if (sscanf(line, "%u %u %255[^\r\n]", &master, &words, cheat->name) != 3
                || master > 1 || !words || words > INS_MAX || total + words > 4 * INS_MAX) break;
        cheat->master = master;
        cheat->nins = words;
        for (unsigned i = 0; i < words; i++) {
            char extra;
            if (!fgets(line, sizeof line, file) || sscanf(line, "%8" SCNx32 " %c", &cheat->ins[i], &extra) != 1) {
                LOG("[RED] incomplete instructions for cheat \"%s\"", cheat->name);
                fclose(file);
                return;
            }
        }
        for (int offset = 0; offset < cheat->nins;) {
            ins_t decoded;
            int consumed = ins_dec(cheat, cheat->ins + offset, cheat->nins - offset, &decoded);
            if (!consumed) { LOG("[RED] cheat \"%s\" rejected: %s", cheat->name, g_dec_why); break; }
            offset += consumed;
        }
        total += words;
        g_count++;
    }
    fclose(file);
    if (g_count) LOG("[cheats] %u selected programs for build %s", g_count, build);
}

static void init_cheats(void) {
    for (int i = 0; i < g_nmod; i++) {
        if (!strcmp(g_mod[i].name, "main")) { dm_android_baked_load(&g_mod[i]); break; }
    }
    load_cheats();
}

void dm_android_cheats_reload(void) { atomic_store(&reload_requested, 1); }

void dm_android_cheats_present(void) {
    pthread_once(&load_once, init_cheats);
    if (pthread_mutex_trylock(&run_lock)) return;
    if (atomic_exchange(&reload_requested, 0)) {
        load_cheats();
        memset(g_static, 0, sizeof g_static);
        dm_android_baked_begin();
        dm_android_baked_end();
    }
    if (!g_count) { pthread_mutex_unlock(&run_lock); return; }
    remaining_steps = 4 * VM_STEP_CAP;
    memset(g_reg, 0, sizeof g_reg);
    memset(g_saved, 0, sizeof g_saved);
    g_held = dm_android_cheat_buttons();
    dm_android_baked_begin();
    for (int master = 1; master >= 0; master--) {
        for (unsigned i = 0; i < g_count; i++) {
            cheat_t *cheat = &g_cheats[i];
            if (!cheat->broken && !cheat->dead && cheat->master == master) vm_run(cheat);
        }
    }
    g_keyold = g_held;
    dm_android_baked_end();
    pthread_mutex_unlock(&run_lock);
}

/* Memory search reads only the selected game's data image or open heap. */
enum { SCAN_CANDIDATES = 65536, SCAN_RESULTS = 64, SCAN_CHUNK = 65536 };
static pthread_mutex_t scan_lock = PTHREAD_MUTEX_INITIALIZER;
static uint64_t scan_candidates[SCAN_CANDIDATES];
static size_t scan_count;
static unsigned scan_region, scan_width;
static int scan_truncated;

size_t dm_android_cheats_scan(unsigned region, unsigned width, uint64_t value, int refine, uint64_t result[66]) {
    if (region > 1 || !width_ok(width)) return 0;
    pthread_mutex_lock(&scan_lock);
    uint64_t begin = 0, offset = 0;
    size_t size = 0;
    if (region == 1) svc_cheat_heap_range(&begin, &size);
    else {
        for (int i = 0; i < g_nmod; i++) {
            module_t *main = &g_mod[i];
            if (strcmp(main->name, "main") || main->data_off >= main->key_page_off) continue;
            begin = (uintptr_t)main->base;
            offset = main->data_off;
            size = main->key_page_off;
            break;
        }
    }
    if (!begin || !size || (refine && (region != scan_region || width != scan_width))) {
        pthread_mutex_unlock(&scan_lock);
        return 0;
    }
    value &= width_mask(width);
    if (refine) {
        size_t keep = 0;
        for (size_t i = 0; i < scan_count; i++) {
            uint64_t at = scan_candidates[i], current = 0;
            if (at >= offset && at < size && width <= size - at
                    && !copy_guest(begin + at, &current, width, 0) && current == value)
                scan_candidates[keep++] = at;
        }
        scan_count = keep;
    } else {
        scan_region = region;
        scan_width = width;
        scan_count = 0;
        const size_t limit = 512u * 1024 * 1024;
        scan_truncated = size - offset > limit;
        if (scan_truncated) size = (size_t)offset + limit;
        uint8_t *buffer = malloc(SCAN_CHUNK);
        if (!buffer) { pthread_mutex_unlock(&scan_lock); return 0; }
        unsigned errors = 0;
        for (uint64_t at = offset; at < size && scan_count < SCAN_CANDIDATES; at += SCAN_CHUNK) {
            size_t chunk = size - at < SCAN_CHUNK ? size - at : SCAN_CHUNK;
            struct iovec local = {buffer, chunk}, remote = {(void *)(uintptr_t)(begin + at), chunk};
            ssize_t read = process_vm_readv(getpid(), &local, 1, &remote, 1, 0);
            if (read < 0 && (errno == ENOSYS || errno == EPERM)) { errors++; break; }
            for (size_t i = 0; read >= (ssize_t)width && i <= (size_t)read - width; i += width) {
                uint64_t current = 0;
                memcpy(&current, buffer + i, width);
                if (current == value) scan_candidates[scan_count++] = at + i;
                if (scan_count == SCAN_CANDIDATES) { scan_truncated = 1; break; }
            }
        }
        free(buffer);
        if (errors) { pthread_mutex_unlock(&scan_lock); return 0; }
    }
    size_t shown = scan_count < SCAN_RESULTS ? scan_count : SCAN_RESULTS;
    result[0] = scan_count;
    result[1] = scan_truncated;
    memcpy(result + 2, scan_candidates, shown * sizeof *result);
    pthread_mutex_unlock(&scan_lock);
    return shown + 2;
}
