// FidelityFX 3.1.4 Vulkan upscaler. The AMD shader bytes in fsr3/ are MIT licensed.
// Host pass layout adapted from Swap2-Native and Banana Native (MIT).
// The inputs are the BotW scene before its HUD, reversed depth, and motion in render texels.
#include "gfx_vk.h"
#include <float.h>
#include <math.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>

#include "fsr3/fsr3_prepare_inputs.h"
#include "fsr3/fsr3_luma_pyramid_nowave.h"
#include "fsr3/fsr3_luma_pyramid.h"
#include "fsr3/fsr3_shading_change_pyramid.h"
#include "fsr3/fsr3_shading_change_pyramid_nowave.h"
#include "fsr3/fsr3_shading_change.h"
#include "fsr3/fsr3_prepare_reactivity.h"
#include "fsr3/fsr3_luma_instability.h"
#include "fsr3/fsr3_accumulate.h"
#include "fsr3/fsr3_accumulate_sharpen.h"
#include "fsr3/fsr3_rcas.h"

enum { P_PREP, P_LUMA, P_SCP, P_SC, P_REACT, P_INSTAB, P_ACC, P_ACCS, P_RCAS, P_N };
// Each pass's bindings in order: T a sampled image, I a storage image, U a uniform buffer (FSR3UPSCALER_BIND_* in the pass files)
static const char *const g_kinds[P_N] = {"TTTIIIIIU", "TTIIIIIIIIIUU", "TTTTIIIIIIIUU", "TIU", "TTTTTTTTTIIIU", "TTTTTTTIIU", "TTTTTTTTTIIIU", "TTTTTTTTTIIIU", "TTIUU"};
static struct { const uint32_t *code; size_t size; } g_code[P_N] = {
    {FSR3_UPSCALER_PREPARE_INPUTS_COMP_SPV, sizeof FSR3_UPSCALER_PREPARE_INPUTS_COMP_SPV},
    {FSR3_UPSCALER_LUMA_PYRAMID_NOWAVE_COMP_SPV, sizeof FSR3_UPSCALER_LUMA_PYRAMID_NOWAVE_COMP_SPV},
    {FSR3_UPSCALER_SHADING_CHANGE_PYRAMID_NOWAVE_COMP_SPV, sizeof FSR3_UPSCALER_SHADING_CHANGE_PYRAMID_NOWAVE_COMP_SPV},
    {FSR3_UPSCALER_SHADING_CHANGE_COMP_SPV, sizeof FSR3_UPSCALER_SHADING_CHANGE_COMP_SPV},
    {FSR3_UPSCALER_PREPARE_REACTIVITY_COMP_SPV, sizeof FSR3_UPSCALER_PREPARE_REACTIVITY_COMP_SPV},
    {FSR3_UPSCALER_LUMA_INSTABILITY_COMP_SPV, sizeof FSR3_UPSCALER_LUMA_INSTABILITY_COMP_SPV},
    {FSR3_UPSCALER_ACCUMULATE_COMP_SPV, sizeof FSR3_UPSCALER_ACCUMULATE_COMP_SPV},
    {FSR3_UPSCALER_ACCUMULATE_SHARPEN_COMP_SPV, sizeof FSR3_UPSCALER_ACCUMULATE_SHARPEN_COMP_SPV},
    {FSR3_UPSCALER_RCAS_COMP_SPV, sizeof FSR3_UPSCALER_RCAS_COMP_SPV},
};

// cbFSR3Upscaler (std140, 148 bytes), cbSPD and cbRCAS
typedef struct {
    int32_t render_size[2], previous_render_size[2], upscale_size[2], previous_upscale_size[2], max_render_size[2], max_upscale_size[2];
    float device_to_view_depth[4], jitter[2], previous_jitter[2], motion_vector_scale[2], downscale_factor[2], motion_vector_jitter_cancellation[2];
    float tan_half_fov, jitter_phase_count, delta_time, delta_pre_exposure, view_space_to_meters, frame_index, velocity_factor, reactiveness_scale,
          shading_change_scale, accumulation_added_per_frame, min_disocclusion_accumulation;
} f3_consts;
_Static_assert(sizeof(f3_consts) == 148, "cbFSR3Upscaler");
typedef struct { uint32_t mips, num_work_groups, work_group_offset[2], render_size[2]; } f3_spd;

#define F3_SPD_STORED_MIPS 6
#define F3_SLOT 256u                      // one constant block per slot (Adreno's offset alignment is 64)
#define F3_FRAME (3u * F3_SLOT)           // FSR, SPD, RCAS constants of one evaluation

typedef struct { VkImage img; VkDeviceMemory mem; VkImageView view, lv[16]; uint32_t levels; } f3_tex;
typedef struct {
    f3_tex acc[2], luma[2], luma_hist[2], up[2];
    f3_tex farthest, shading, locks, spd, farthest_mip1, dmv, ddepth, prev_depth, dreact, info, spd_atomic, lut, def_react;
    uint32_t rw, rh, uw, uh;
} f3_res;

static struct {
    int state;   // 0 not tried, 1 ready, -1 failed
    VkSampler point, linear;
    VkDescriptorSetLayout dsl[P_N]; VkPipelineLayout lay[P_N]; VkPipeline pipe[P_N];
    f3_res *res;
    int first, parity;
    int32_t prev_rs[2], prev_us[2]; float prev_jitter[2], phase_count, frame_index;
    struct timespec last;
} F;

static void tex_free(f3_tex *t) {
    for (uint32_t i = 0; i < t->levels && t->levels > 1; i++) if (t->lv[i]) vkDestroyImageView(V.dev, t->lv[i], NULL);
    if (t->view) vkDestroyImageView(V.dev, t->view, NULL);
    if (t->img) vkDestroyImage(V.dev, t->img, NULL);
    if (t->mem) vkFreeMemory(V.dev, t->mem, NULL);
    memset(t, 0, sizeof *t);
}
static void res_free(void *p) {
    f3_res *r = p;
    f3_tex *all = (f3_tex *)r; size_t n = offsetof(f3_res, rw) / sizeof(f3_tex);
    for (size_t i = 0; i < n; i++) tex_free(&all[i]);
    free(r);
}
static VkImageView mkview(VkImage img, VkFormat fmt, uint32_t base, uint32_t n) {
    VkImageViewCreateInfo vi = {VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO, .image = img, .viewType = VK_IMAGE_VIEW_TYPE_2D, .format = fmt,
                                .subresourceRange = {VK_IMAGE_ASPECT_COLOR_BIT, base, n, 0, 1}};
    VkImageView v = VK_NULL_HANDLE;
    return vkCreateImageView(V.dev, &vi, NULL, &v) ? VK_NULL_HANDLE : v;
}
static int tex_make(f3_tex *t, VkFormat fmt, uint32_t w, uint32_t h, uint32_t levels, VkImageUsageFlags extra) {
    VkImageUsageFlags usage = VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT | extra | (fmt == VK_FORMAT_R16_SNORM ? 0 : VK_IMAGE_USAGE_STORAGE_BIT);
    VkImageCreateInfo ci = {VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO, .imageType = VK_IMAGE_TYPE_2D, .format = fmt, .extent = {w ? w : 1, h ? h : 1, 1}, .mipLevels = levels,
                            .arrayLayers = 1, .samples = VK_SAMPLE_COUNT_1_BIT, .tiling = VK_IMAGE_TILING_OPTIMAL, .usage = usage};
    if (vkCreateImage(V.dev, &ci, NULL, &t->img)) return 0;
    VkMemoryRequirements mr; vkGetImageMemoryRequirements(V.dev, t->img, &mr);
    VkMemoryAllocateInfo ai = {VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO, .allocationSize = mr.size, .memoryTypeIndex = vk_mem_type(mr.memoryTypeBits, VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT, 0)};
    if (ai.memoryTypeIndex == UINT32_MAX || vkAllocateMemory(V.dev, &ai, NULL, &t->mem) || vkBindImageMemory(V.dev, t->img, t->mem, 0)) return 0;
    t->levels = levels;
    if (!(t->view = mkview(t->img, fmt, 0, levels))) return 0;
    if (levels > 1) for (uint32_t i = 0; i < levels && i < 16; i++) if (!(t->lv[i] = mkview(t->img, fmt, i, 1))) return 0;
    return 1;
}

// What the passes need from the device, checked before anything is made (the caller then uses FSR 1): push descriptors (every pass binds that way), the storage image features
// the SPIR-V declares (StorageImageExtendedFormats, StorageImageWriteWithoutFormat; vka_dev.c enables every feature the device has, so supported means enabled), and each
// internal format as a sampled + storage image (R32_UINT also with atomics: the pyramids' counter and the previous depth)
static const VkFormat g_storage_fmts[] = {VK_FORMAT_R8_UNORM, VK_FORMAT_R16_SFLOAT, VK_FORMAT_R8G8B8A8_UNORM, VK_FORMAT_R16G16B16A16_SFLOAT, VK_FORMAT_R16G16_SFLOAT,
                                          VK_FORMAT_R32_SFLOAT, VK_FORMAT_R32_UINT, VK_FORMAT_R32G32B32A32_SFLOAT};
static const char *f3_missing(void) {
    VkPhysicalDeviceFeatures2 features = {VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_FEATURES_2};
    vkGetPhysicalDeviceFeatures2(V.pd, &features);
    VkPhysicalDeviceFeatures pf = features.features;
    if (!pf.shaderStorageImageExtendedFormats) return "shaderStorageImageExtendedFormats";
    if (!pf.shaderStorageImageWriteWithoutFormat) return "shaderStorageImageWriteWithoutFormat";
    for (size_t i = 0; i < sizeof g_storage_fmts / sizeof *g_storage_fmts; i++) {
        VkFormatProperties fp; vkGetPhysicalDeviceFormatProperties(V.pd, g_storage_fmts[i], &fp);
        VkFormatFeatureFlags need = VK_FORMAT_FEATURE_SAMPLED_IMAGE_BIT | VK_FORMAT_FEATURE_STORAGE_IMAGE_BIT | (g_storage_fmts[i] == VK_FORMAT_R32_UINT ? VK_FORMAT_FEATURE_STORAGE_IMAGE_ATOMIC_BIT : 0);
        if ((fp.optimalTilingFeatures & need) != need) { static char b[64]; snprintf(b, sizeof b, "storage format %d", g_storage_fmts[i]); return b; }
    }
    VkFormatProperties fp; vkGetPhysicalDeviceFormatProperties(V.pd, VK_FORMAT_R16_SNORM, &fp);
    if (!(fp.optimalTilingFeatures & VK_FORMAT_FEATURE_SAMPLED_IMAGE_BIT)) return "sampled R16_SNORM";
    return NULL;
}
static void f3_teardown(void) {   // a setup that failed part way: what was made goes, F.state stays -1
    for (int p = 0; p < P_N; p++) {
        if (F.pipe[p]) vkDestroyPipeline(V.dev, F.pipe[p], NULL);
        if (F.lay[p]) vkDestroyPipelineLayout(V.dev, F.lay[p], NULL);
        if (F.dsl[p]) vkDestroyDescriptorSetLayout(V.dev, F.dsl[p], NULL);
        F.pipe[p] = VK_NULL_HANDLE; F.lay[p] = VK_NULL_HANDLE; F.dsl[p] = VK_NULL_HANDLE;
    }
    if (F.point) vkDestroySampler(V.dev, F.point, NULL);
    if (F.linear) vkDestroySampler(V.dev, F.linear, NULL);
}

static int f3_ready(void) {
    if (F.state) return F.state > 0;
    F.state = -1;
    const char *miss = f3_missing();
    if (miss) { VKLOG("FSR 3.1: the device lacks %s; the original upscale draw stays active", miss); return 0; }
    VkSamplerCreateInfo si = {VK_STRUCTURE_TYPE_SAMPLER_CREATE_INFO, .magFilter = VK_FILTER_NEAREST, .minFilter = VK_FILTER_NEAREST, .mipmapMode = VK_SAMPLER_MIPMAP_MODE_NEAREST,
        .addressModeU = VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE, .addressModeV = VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE, .addressModeW = VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE,
        .maxAnisotropy = 1, .maxLod = VK_LOD_CLAMP_NONE};
    VkResult r = vkCreateSampler(V.dev, &si, NULL, &F.point);
    si.magFilter = si.minFilter = VK_FILTER_LINEAR; si.mipmapMode = VK_SAMPLER_MIPMAP_MODE_LINEAR;
    if (!r) r = vkCreateSampler(V.dev, &si, NULL, &F.linear);
    VkSampler samplers[2] = {F.point, F.linear};
    int quads = (V.sg_ops & VK_SUBGROUP_FEATURE_QUAD_BIT) && (V.sg_stages & VK_SHADER_STAGE_COMPUTE_BIT);
    if (quads) {
        g_code[P_LUMA].code = FSR3_UPSCALER_LUMA_PYRAMID_COMP_SPV; g_code[P_LUMA].size = sizeof FSR3_UPSCALER_LUMA_PYRAMID_COMP_SPV;
        g_code[P_SCP].code = FSR3_UPSCALER_SHADING_CHANGE_PYRAMID_COMP_SPV; g_code[P_SCP].size = sizeof FSR3_UPSCALER_SHADING_CHANGE_PYRAMID_COMP_SPV;
    }
    for (int p = 0; p < P_N && !r; p++) {
        VkDescriptorSetLayoutBinding b[16]; uint32_t n = 0;
        for (const char *k = g_kinds[p]; *k; k++, n++)
            b[n] = (VkDescriptorSetLayoutBinding){n, *k == 'T' ? VK_DESCRIPTOR_TYPE_SAMPLED_IMAGE : *k == 'I' ? VK_DESCRIPTOR_TYPE_STORAGE_IMAGE : VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER,
                                                  1, VK_SHADER_STAGE_COMPUTE_BIT, NULL};
        for (int s = 0; s < 2; s++, n++) b[n] = (VkDescriptorSetLayoutBinding){1000 + s, VK_DESCRIPTOR_TYPE_SAMPLER, 1, VK_SHADER_STAGE_COMPUTE_BIT, &samplers[s]};
        VkDescriptorSetLayoutCreateInfo dci = {VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO, .bindingCount = n, .pBindings = b};
        r = vkCreateDescriptorSetLayout(V.dev, &dci, NULL, &F.dsl[p]);
        VkPipelineLayoutCreateInfo li = {VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO, .setLayoutCount = 1, .pSetLayouts = &F.dsl[p]};
        if (!r) r = vkCreatePipelineLayout(V.dev, &li, NULL, &F.lay[p]);
        VkShaderModuleCreateInfo mi = {VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO, .codeSize = g_code[p].size, .pCode = g_code[p].code};
        VkShaderModule m = VK_NULL_HANDLE;
        if (!r) r = vkCreateShaderModule(V.dev, &mi, NULL, &m);
        VkComputePipelineCreateInfo ci = {VK_STRUCTURE_TYPE_COMPUTE_PIPELINE_CREATE_INFO,
            .stage = {VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO, .stage = VK_SHADER_STAGE_COMPUTE_BIT, .module = m, .pName = "main"}, .layout = F.lay[p]};
        if (!r) r = vkCreateComputePipelines(V.dev, VK_NULL_HANDLE, 1, &ci, NULL, &F.pipe[p]);
        if (m) vkDestroyShaderModule(V.dev, m, NULL);
        if (r) VKLOG("FSR 3.1: pass %d: %d", p, r);
    }
    if (r) { VKLOG("FSR 3.1: setup %d; the original upscale draw stays active", r); f3_teardown(); return 0; }
    F.state = 1;
    VKLOG("FSR 3.1: Vulkan pipelines ready, pyramids %s", quads ? "with quad shuffles" : "wave-free");
    return 1;
}

static f3_res *res_make(uint32_t rw, uint32_t rh, uint32_t uw, uint32_t uh) {
    f3_res *r = calloc(1, sizeof *r);
    if (!r) return NULL;
    int ok = 1;
    for (int i = 0; i < 2 && ok; i++)
        ok = tex_make(&r->acc[i], VK_FORMAT_R8_UNORM, rw, rh, 1, 0) && tex_make(&r->luma[i], VK_FORMAT_R16_SFLOAT, rw, rh, 1, 0) &&
             tex_make(&r->luma_hist[i], VK_FORMAT_R8G8B8A8_UNORM, rw, rh, 1, 0) && tex_make(&r->up[i], VK_FORMAT_R16G16B16A16_SFLOAT, uw, uh, 1, 0);
    uint32_t hw = rw / 2, hh = rh / 2, m = hw > hh ? hw : hh, levels = 1;
    while ((1u << levels) <= m) levels++;   // floor(log2(max)) + 1
    if (levels < F3_SPD_STORED_MIPS) levels = F3_SPD_STORED_MIPS;
    ok = ok && tex_make(&r->farthest, VK_FORMAT_R16_SFLOAT, rw, rh, 1, 0) && tex_make(&r->shading, VK_FORMAT_R8_UNORM, hw, hh, 1, 0) &&
         tex_make(&r->locks, VK_FORMAT_R8_UNORM, uw, uh, 1, 0) && tex_make(&r->spd, VK_FORMAT_R16G16_SFLOAT, hw, hh, levels, 0) &&
         tex_make(&r->farthest_mip1, VK_FORMAT_R16_SFLOAT, hw, hh, 1, 0) && tex_make(&r->dmv, VK_FORMAT_R16G16_SFLOAT, rw, rh, 1, 0) &&
         tex_make(&r->ddepth, VK_FORMAT_R32_SFLOAT, rw, rh, 1, 0) && tex_make(&r->prev_depth, VK_FORMAT_R32_UINT, rw, rh, 1, 0) &&
         tex_make(&r->dreact, VK_FORMAT_R8G8B8A8_UNORM, rw, rh, 1, 0) && tex_make(&r->info, VK_FORMAT_R32G32B32A32_SFLOAT, 1, 1, 1, 0) &&
         tex_make(&r->spd_atomic, VK_FORMAT_R32_UINT, 1, 1, 1, 0) && tex_make(&r->lut, VK_FORMAT_R16_SNORM, 128, 1, 1, 0) &&
         tex_make(&r->def_react, VK_FORMAT_R8_UNORM, 1, 1, 1, 0);
    if (!ok) { VKLOG("FSR 3.1: internal images %ux%u -> %ux%u could not be made", rw, rh, uw, uh); res_free(r); return NULL; }
    r->rw = rw; r->rh = rh; r->uw = uw; r->uh = uh;
    return r;
}

static void pass(VkCommandBuffer cb, int p, const VkImageView *views, uint32_t gx, uint32_t gy, VkBuffer constants, VkDeviceSize ubo_off) {
    VkDescriptorSet set = vk_alloc_set(F.dsl[p]);
    VkWriteDescriptorSet w[16]; VkDescriptorImageInfo ii[16]; VkDescriptorBufferInfo bi[4]; uint32_t n = 0, nb = 0, ni = 0;
    for (const char *k = g_kinds[p]; *k; k++, n++) {
        w[n] = (VkWriteDescriptorSet){VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET, .dstSet = set, .dstBinding = n, .descriptorCount = 1};
        if (*k == 'U') {
            // the pass's uniform blocks in order: cbFSR3Upscaler, then cbSPD (the pyramids) or cbRCAS
            uint32_t which = nb == 0 ? 0 : (p == P_RCAS ? 2 : 1);
            bi[nb] = (VkDescriptorBufferInfo){constants, ubo_off + which * F3_SLOT, F3_SLOT};
            w[n].descriptorType = VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER; w[n].pBufferInfo = &bi[nb++];
        } else {
            ii[ni] = (VkDescriptorImageInfo){VK_NULL_HANDLE, views[ni], VK_IMAGE_LAYOUT_GENERAL};
            w[n].descriptorType = *k == 'T' ? VK_DESCRIPTOR_TYPE_SAMPLED_IMAGE : VK_DESCRIPTOR_TYPE_STORAGE_IMAGE; w[n].pImageInfo = &ii[ni++];
        }
    }
    vkCmdBindPipeline(cb, VK_PIPELINE_BIND_POINT_COMPUTE, F.pipe[p]);
    vkUpdateDescriptorSets(V.dev, n, w, 0, NULL);
    vkCmdBindDescriptorSets(cb, VK_PIPELINE_BIND_POINT_COMPUTE, F.lay[p], 0, 1, &set, 0, NULL);
    vkCmdDispatch(cb, gx, gy, 1);
    VkMemoryBarrier mb = {VK_STRUCTURE_TYPE_MEMORY_BARRIER, .srcAccessMask = VK_ACCESS_SHADER_WRITE_BIT, .dstAccessMask = VK_ACCESS_SHADER_READ_BIT | VK_ACCESS_SHADER_WRITE_BIT};
    vkCmdPipelineBarrier(cb, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, 0, 1, &mb, 0, NULL, 0, NULL);
}
static uint32_t dc(uint32_t v, uint32_t t) { return (v + t - 1) / t; }
static uint32_t fbits(float f) { uint32_t u; memcpy(&u, &f, 4); return u; }
static uint16_t f16(float f) { _Float16 h = (_Float16)f; uint16_t u; memcpy(&u, &h, 2); return u; }
static void clear(VkCommandBuffer cb, VkImage img, float v0, float v1) {
    VkClearColorValue c = {.float32 = {v0, v1, 0, 0}};
    VkImageSubresourceRange all = {VK_IMAGE_ASPECT_COLOR_BIT, 0, VK_REMAINING_MIP_LEVELS, 0, 1};
    vkCmdClearColorImage(cb, img, VK_IMAGE_LAYOUT_GENERAL, &c, 1, &all);
}

static void retire(f3_res *r) {
    f3_tex *all = (f3_tex *)r;
    size_t n = offsetof(f3_res, rw) / sizeof(f3_tex);
    for (size_t i = 0; i < n; ++i) {
        f3_tex *t = &all[i];
        for (uint32_t l = 0; l < t->levels && t->levels > 1; ++l)
            if (t->lv[l]) vk_defer_free_view(t->lv[l]);
        if (t->view) vk_defer_free_view(t->view);
        if (t->img) vk_defer_free_image(t->img, t->mem);
    }
    free(r);
}

int vk_fsr31_run(VkCommandBuffer cb, VkImageView vcol, VkImageView vdep, VkImageView vmv,
                 VkImageView vout, uint32_t rw, uint32_t rh, uint32_t uw, uint32_t uh,
                 float near_plane, float far_plane, float cotangent_y, const float jitter[2], int clear_history) {
    if (rw < 64 || rh < 64 || uw < rw || uh < rh || !vcol || !vdep || !vmv || !vout || !f3_ready()) return 0;
    f3_res *R = F.res;
    if (!R || R->rw != rw || R->rh != rh || R->uw != uw || R->uh != uh) {
        f3_res *next = res_make(rw, rh, uw, uh);
        if (!next) return 0;
        if (R) retire(R);
        F.res = R = next;
        F.first = 1;
        F.parity = 0;
    }
    VkBuffer constants;
    VkDeviceSize offset;
    uint8_t *cpu = vk_scratch(F3_FRAME + 256, V.props.limits.minUniformBufferOffsetAlignment,
                              &constants, &offset);
    if (!cpu || V.props.limits.minUniformBufferOffsetAlignment > F3_SLOT) return 0;

    struct timespec now; clock_gettime(CLOCK_MONOTONIC, &now);
    float dt_ms = F.last.tv_sec ? (float)((now.tv_sec - F.last.tv_sec) * 1e3 + (now.tv_nsec - F.last.tv_nsec) / 1e6) : 1000.f / 30;
    F.last = now;
    const int first = F.first, reset = first || clear_history || dt_ms > 250.f;
    F.first = 0;

    // Constants as fsr3upscalerDispatch computes them. The jitter is the game's (input pixels), the motion vector scale the game's (DLSS's: to input pixels);
    // DM_VK_FSR3_JX / _JY / _MX / _MY multiply them (sign checks)
    f3_consts k = {0};
    k.render_size[0] = (int32_t)rw; k.render_size[1] = (int32_t)rh; k.upscale_size[0] = (int32_t)uw; k.upscale_size[1] = (int32_t)uh;
    memcpy(k.previous_render_size, first ? k.render_size : F.prev_rs, 8); memcpy(k.previous_upscale_size, first ? k.upscale_size : F.prev_us, 8);
    memcpy(k.max_render_size, k.render_size, 8); memcpy(k.max_upscale_size, k.upscale_size, 8);
    {
        const float aspect = (float)rw / rh;
        const float inverse_range = 1.f / (far_plane - near_plane);
        k.device_to_view_depth[0] = -near_plane * inverse_range;
        k.device_to_view_depth[1] = near_plane * far_plane * inverse_range;
        k.device_to_view_depth[2] = aspect / cotangent_y;
        k.device_to_view_depth[3] = 1.f / cotangent_y;
        k.tan_half_fov = aspect / cotangent_y;
    }
    memcpy(k.jitter, jitter, sizeof k.jitter);
    memcpy(k.previous_jitter, first ? k.jitter : F.prev_jitter, 8);
    k.motion_vector_scale[0] = 1.f / rw;
    k.motion_vector_scale[1] = 1.f / rh;
    k.downscale_factor[0] = (float)rw / uw; k.downscale_factor[1] = (float)rh / uh;
    float ratio = (float)uw / rw, phases = (float)(int)(8.f * ratio * ratio);
    if (reset || F.phase_count == 0) F.phase_count = phases;
    else if (phases > F.phase_count) F.phase_count += 1;
    else if (phases < F.phase_count) F.phase_count -= 1;
    k.jitter_phase_count = F.phase_count;
    k.delta_time = dt_ms / 1000.f > 1 ? 1 : dt_ms < 0 ? 0 : dt_ms / 1000.f;
    k.delta_pre_exposure = 1; k.view_space_to_meters = 1;
    F.frame_index = reset ? 0 : F.frame_index + 1; k.frame_index = F.frame_index;
    k.velocity_factor = 1; k.reactiveness_scale = 1; k.shading_change_scale = 1; k.accumulation_added_per_frame = 1.f / 3; k.min_disocclusion_accumulation = -1.f / 3;
    memcpy(F.prev_rs, k.render_size, 8); memcpy(F.prev_us, k.upscale_size, 8); memcpy(F.prev_jitter, k.jitter, 8);
    uint32_t sgx = (rw - 1) / 64 + 1, sgy = (rh - 1) / 64 + 1, mx = rw > rh ? rw : rh, mips = 0;
    while ((2u << mips) <= mx) mips++;   // floor(log2(max))
    f3_spd spd = {mips > 12 ? 12 : mips, sgx * sgy, {0, 0}, {rw, rh}};
    float sharp = 0.25f, stops = 2.f - 2.f * (sharp < 0 ? 0 : sharp > 1 ? 1 : sharp), sx = exp2f(-stops);
    int sharpen = sharp > 0;
    uint32_t rcas[4] = {fbits(sx), (uint32_t)f16(sx) | (uint32_t)f16(sx) << 16, 0, 0};
    memcpy(cpu, &k, sizeof k);
    memcpy(cpu + F3_SLOT, &spd, sizeof spd);
    memcpy(cpu + 2 * F3_SLOT, rcas, sizeof rcas);

    // The game's draws wrote the inputs; the previous evaluation our images
    vk_img_barrier_all(cb);
    const int p = F.parity, q = p ^ 1;
    if (first) {
        f3_tex *all = (f3_tex *)R; size_t n = offsetof(f3_res, rw) / sizeof(f3_tex);
        for (size_t i = 0; i < n; i++) if (all[i].img) {
            VkImageMemoryBarrier barrier = {VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER,
                .dstAccessMask = VK_ACCESS_TRANSFER_WRITE_BIT, .oldLayout = VK_IMAGE_LAYOUT_UNDEFINED,
                .newLayout = VK_IMAGE_LAYOUT_GENERAL, .srcQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED,
                .dstQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED, .image = all[i].img,
                .subresourceRange = {VK_IMAGE_ASPECT_COLOR_BIT, 0, all[i].levels, 0, 1}};
            vkCmdPipelineBarrier(cb, VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT, 0,
                                 0, NULL, 0, NULL, 1, &barrier);
        }
        int16_t lut[128];   // FSR's Lanczos-2 table (fsr3upscalerCreate)
        for (int i = 0; i < 128; i++) {
            float x = 2.f * i / 127, px = 3.14159265f * x, y = fabsf(x) < FLT_EPSILON ? 1.f : (sinf(px) / px) * (sinf(0.5f * px) / (0.5f * px));
            lut[i] = (int16_t)lroundf(y * 32767.f);
        }
        memcpy(cpu + F3_FRAME, lut, sizeof lut);
        VkBufferImageCopy bc = {.bufferOffset = offset + F3_FRAME, .imageSubresource = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1}, .imageExtent = {128, 1, 1}};
        vkCmdCopyBufferToImage(cb, constants, R->lut.img, VK_IMAGE_LAYOUT_GENERAL, 1, &bc);
        for (size_t i = 0; i < n; i++) if (all[i].img && &all[i] != &R->lut && &all[i] != &R->info) clear(cb, all[i].img, 0, 0);
    }
    clear(cb, R->prev_depth.img, 0, 0); clear(cb, R->spd_atomic.img, 0, 0); clear(cb, R->spd.img, 0, 0);
    if (reset) { clear(cb, R->acc[p].img, 0, 0); clear(cb, R->info.img, -1, 1); }
    vk_img_barrier_all(cb);

    VkImageView exposure = R->info.view, cur_luma = R->luma[p].view;
#define MIP(l) R->spd.lv[(l) < R->spd.levels ? (l) : R->spd.levels - 1]
    { VkImageView v[] = {vmv, vdep, vcol, R->dmv.view, R->ddepth.view, R->prev_depth.view, R->farthest.view, cur_luma};
      pass(cb, P_PREP, v, dc(rw, 8), dc(rh, 8), constants, offset); }
    { VkImageView v[] = {cur_luma, R->farthest.view, R->spd_atomic.view, R->info.view, MIP(0), MIP(1), MIP(2), MIP(3), MIP(4), MIP(5), R->farthest_mip1.view};
      pass(cb, P_LUMA, v, sgx, sgy, constants, offset); }
    { VkImageView v[] = {cur_luma, R->luma[q].view, R->dmv.view, exposure, R->spd_atomic.view, MIP(0), MIP(1), MIP(2), MIP(3), MIP(4), MIP(5)};
      pass(cb, P_SCP, v, sgx, sgy, constants, offset); }
    { VkImageView v[] = {R->spd.view, R->shading.view}; pass(cb, P_SC, v, dc(rw / 2, 8), dc(rh / 2, 8), constants, offset); }
    { VkImageView v[] = {R->prev_depth.view, R->dmv.view, R->ddepth.view, R->def_react.view, R->def_react.view, R->acc[p].view, R->shading.view, cur_luma, exposure,
                         R->dreact.view, R->locks.view, R->acc[q].view};
      pass(cb, P_REACT, v, dc(rw, 8), dc(rh, 8), constants, offset); }
    { VkImageView v[] = {exposure, R->dreact.view, R->dmv.view, R->info.view, R->luma_hist[p].view, R->farthest_mip1.view, cur_luma, R->luma_hist[q].view, R->farthest.view};
      pass(cb, P_INSTAB, v, dc(rw, 8), dc(rh, 8), constants, offset); }
    { VkImageView v[] = {exposure, R->dreact.view, R->dmv.view, R->up[p].view, R->lut.view, R->farthest_mip1.view, cur_luma, R->farthest.view, vcol, R->up[q].view,
                         vout, R->locks.view};
      pass(cb, sharpen ? P_ACCS : P_ACC, v, dc(uw, 8), dc(uh, 8), constants, offset); }
    if (sharpen) { VkImageView v[] = {exposure, R->up[q].view, vout}; pass(cb, P_RCAS, v, dc(uw, 16), dc(uh, 16), constants, offset); }
#undef MIP
    vk_img_barrier_all(cb);
    F.parity = q;
    return 1;
}
