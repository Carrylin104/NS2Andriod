/* Applies the NX2Apple baker's verified selectors without writing executable pages. */
#include "dm.h"
#include <errno.h>
#include <strings.h>

enum { SLOTS = 4096, PAGE = 16384, MAX_SITES = 8192, MAX_MIRRORS = 1024 };
typedef struct {
    uint32_t offset, original, word;
    uint16_t slot, group;
    uint8_t mask, group_size;
    char owner[256];
} site_t;
typedef struct { uint32_t offset, relative, size; } mirror_t;
static site_t sites[MAX_SITES];
static mirror_t mirrors[MAX_MIRRORS];
static size_t site_count, mirror_count;
static uint8_t next_slots[SLOTS];
static _Atomic uint32_t *state;
static const module_t *main_image;

static int number(const char *text, uint32_t *value) {
    char *end;
    if (!text || !*text || *text == '-') return 0;
    errno = 0;
    unsigned long long parsed = strtoull(text, &end, 0);
    if (errno || *end || parsed > UINT32_MAX) return 0;
    *value = (uint32_t)parsed;
    return 1;
}

static int by_offset(const void *left, const void *right) {
    uint32_t a = ((const site_t *)left)->offset, b = ((const site_t *)right)->offset;
    return (a > b) - (a < b);
}

static int add_site(char **col, uint32_t offset) {
    if (site_count == MAX_SITES || (offset & 3) || offset + 4ull > main_image->text_end) return 0;
    site_t *site = &sites[site_count];
    site->offset = offset;
    if (strlen(col[2]) >= sizeof site->owner || !number(col[7], &site->word)) return 0;
    strcpy(site->owner, col[2]);
    unsigned orig;
    if (sscanf(col[9], "orig=0x%x", &orig) != 1) return 0;
    site->original = orig;
    if (!strcmp(col[0], "cave")) {
        site->group_size = 0;
    } else {
        uint32_t slot, mask;
        if (!number(col[4], &slot) || slot >= SLOTS || !number(col[5], &mask) || !mask || mask > 255) return 0;
        site->slot = slot;
        site->mask = mask;
        unsigned group = slot, size = 1;
        const char *details = strstr(col[9], "group=");
        if (details && sscanf(details, "group=%u:%u", &group, &size) != 2) return 0;
        if ((size != 1 && size != 4) || group % size || group >= SLOTS || size > SLOTS - group
                || slot < group || slot - group >= size) return 0;
        site->group = group;
        site->group_size = size;
    }
    site_count++;
    return 1;
}

static int hex_digit(char digit) {
    if (digit >= '0' && digit <= '9') return digit - '0';
    if (digit >= 'a' && digit <= 'f') return digit - 'a' + 10;
    if (digit >= 'A' && digit <= 'F') return digit - 'A' + 10;
    return -1;
}

static int add_mirror(char **col, uint32_t offset) {
    uint32_t relative;
    if (mirror_count == MAX_MIRRORS || !number(col[7], &relative) || relative < SLOTS || relative >= PAGE) return 0;
    unsigned size;
    int start = 0;
    if (sscanf(col[9], "size=%u init=%n", &size, &start) != 1 || start == 0 || !size
            || size > PAGE - relative || offset + (uint64_t)size > main_image->text_end
            || strlen(col[9] + start) != size * 2u) return 0;
    for (unsigned i = 0; i < size * 2u; i++) if (hex_digit(col[9][start + i]) < 0) return 0;
    uint8_t *memory = (uint8_t *)state + relative;
    for (unsigned i = 0; i < size; i++) {
        const char *hex = col[9] + start + 2 * i;
        memory[i] = (hex_digit(hex[0]) << 4) | hex_digit(hex[1]);
    }
    mirrors[mirror_count++] = (mirror_t){offset, relative, size};
    return 1;
}

void dm_android_baked_load(const module_t *main) {
    if (!main || !main->cheat_state_off) return;
    uint64_t off = main->cheat_state_off;
    uint64_t upper = main->patch_off > 0 ? (uint64_t)main->patch_off : main->size;
    if ((off & (PAGE - 1)) || off < main->key_page_off + PAGE || off > upper || PAGE > upper - off
            || (main->fps_state_off && off == main->fps_state_off)) {
        LOG("[RED] baked cheat state is outside the reserved writable page");
        return;
    }
    const char *root = getenv("DM_ROOT");
    if (!root) return;
    char path[1024];
    int length = snprintf(path, sizeof path, "%s/mods/cheat_trampolines.tsv", root);
    if (length <= 0 || length >= (int)sizeof path) return;
    FILE *input = fopen(path, "r");
    if (!input) return;
    main_image = main;
    state = (_Atomic uint32_t *)(main->base + off);
    char *line = NULL;
    size_t allocated = 0;
    unsigned records = 0;
    int build_ok = 0, state_ok = 0, valid = 1;
    for (ssize_t read; valid && (read = getline(&line, &allocated, input)) != -1;) {
        if (read > 2 * PAGE + 1024 || ++records > 4 * MAX_SITES) { valid = 0; break; }
        line[strcspn(line, "\r\n")] = 0;
        if (!strncmp(line, "# FULL_BUILD_ID\t", 16)) {
            build_ok = strlen(main->build_id) == 32 && !strcasecmp(line + 16, main->build_id);
        } else if (!strncmp(line, "# CHEAT_STATE_OFF\t", 18)) {
            uint32_t parsed;
            state_ok = number(line + 18, &parsed) && parsed == off;
        } else if (*line != '#' && strncmp(line, "row_type", 8) && strncmp(line, "entry\t", 6)) {
            char *next = line, *col[10];
            for (unsigned i = 0; i < 10; i++) col[i] = strsep(&next, "\t");
            uint32_t offset;
            if (!build_ok || !state_ok || !col[9] || !number(col[6], &offset)) { valid = 0; break; }
            if (!strcmp(col[0], "mirror")) valid = add_mirror(col, offset);
            else if (!strcmp(col[0], "site") || !strcmp(col[0], "cave")) valid = add_site(col, offset);
            else valid = 0;
        }
    }
    free(line);
    fclose(input);
    if (!valid || !build_ok || !state_ok) {
        memset((void *)state, 0, PAGE);
        state = NULL;
        site_count = mirror_count = 0;
        LOG("[RED] ignoring incompatible baked cheat metadata");
        return;
    }
    qsort(sites, site_count, sizeof sites[0], by_offset);
    LOG("[cheats] %zu baked sites and %zu data mirrors", site_count, mirror_count);
}

void dm_android_baked_begin(void) { if (state) memset(next_slots, 0, sizeof next_slots); }

void dm_android_baked_end(void) {
    if (!state) return;
    for (size_t i = 0; i < SLOTS / sizeof(uint32_t); i++) {
        uint32_t next;
        memcpy(&next, next_slots + i * sizeof next, sizeof next);
        if (atomic_load_explicit(&state[i], memory_order_relaxed) != next)
            atomic_store_explicit(&state[i], next, memory_order_release);
    }
}

static const site_t *site_at(uint32_t offset) {
    size_t first = 0, last = site_count;
    while (first < last) {
        size_t mid = first + (last - first) / 2;
        if (sites[mid].offset < offset) first = mid + 1;
        else last = mid;
    }
    return first < site_count && sites[first].offset == offset ? sites + first : NULL;
}

int dm_android_baked_write(const char *owner, uint64_t address, unsigned width, uint64_t value) {
    if (!state) return 0;
    uint64_t offset = address - (uintptr_t)main_image->base;
    if (offset >= main_image->text_end || width > main_image->text_end - offset) return 0;
    for (size_t i = 0; i < mirror_count; i++) {
        const mirror_t *mirror = &mirrors[i];
        uint64_t delta = offset - mirror->offset;
        if (offset >= mirror->offset && delta < mirror->size && width <= mirror->size - delta) {
            memcpy((uint8_t *)state + mirror->relative + delta, &value, width);
            return 1;
        }
    }
    unsigned count = width == 8 ? 2 : 1;
    const site_t *actions[2] = {NULL, NULL};
    int restore[2] = {0, 0};
    for (unsigned i = 0; i < count; i++) {
        const site_t *site = site_at((uint32_t)(offset & ~3ull) + 4 * i);
        if (!site || (width >= 4 && (offset & 3))) return 0;
        uint32_t word = (uint32_t)(value >> (32 * i));
        if (width < 4) {
            unsigned shift = (offset & 3) * 8;
            if (shift + width * 8 > 32) return 0;
            uint32_t mask = ((1u << (width * 8)) - 1) << shift;
            word = (site->original & ~mask) | ((word << shift) & mask);
        }
        if (site->group_size && word == site->original) {
            restore[i] = 1;
            actions[i] = site;
            continue;
        }
        for (const site_t *candidate = site;
                candidate < sites + site_count && candidate->offset == site->offset; candidate++) {
            if (candidate->word == word && (!candidate->group_size || !strcmp(candidate->owner, owner))) {
                actions[i] = candidate;
                break;
            }
        }
        if (!actions[i]) return 0;
    }
    for (unsigned i = 0; i < count; i++) {
        const site_t *site = actions[i];
        if (!site->group_size) continue;
        memset(next_slots + site->group, 0, site->group_size);
        if (!restore[i]) next_slots[site->slot] = site->mask;
    }
    return 1;
}
