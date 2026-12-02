#include "scene_motion_comp.spv.h"
#include "gsr2_convert_comp.spv.h"
#include "gsr2_activate_comp.spv.h"
#include "gsr2_upscale_comp.spv.h"

// Experimental BotW 1.9.0 path. The original upscale draw and all following HUD
// passes remain available whenever the scene or its camera cannot be identified.
typedef struct { VkImage image; VkImageView view; VkDeviceMemory memory; } temporal_image_t;
enum { TS_MOTION, TS_CONVERT, TS_ACTIVATE, TS_UPSCALE, TS_PASSES };
enum { TS_VELOCITY, TS_DEPTH, TS_COLOR, TS_CLIP, TS_MD0, TS_MD1, TS_LUMA0,
       TS_LUMA1, TS_HISTORY0, TS_HISTORY1, TS_OUTPUT, TS_IMAGES };

static struct {
    VkSampler point, linear;
    VkDescriptorSetLayout sets;
    VkPipelineLayout layout;
    VkPipeline pipelines[TS_PASSES];
    temporal_image_t targets[TS_IMAGES];
    uint32_t iw, ih, ow, oh;
    uint64_t camera_frame, scene_frame, last, frames;
    float view[12], previous_view[12];
    double vp[4][4], previous_vp[4][4];
    tex_t color, depth;
    int state, have_history, mode;
} T;

int vk_fsr31_run(VkCommandBuffer command, VkImageView color, VkImageView depth, VkImageView velocity,
                 VkImageView output, uint32_t iw, uint32_t ih, uint32_t ow, uint32_t oh,
                 float near_plane, float far_plane, float cotangent_y, const float jitter[2], int reset);

static int temporal_configured(void) {
    static int supported = -1;
    if (supported < 0) {
        supported = !strcmp(DM_GAME_ID, "01007EF00011E000") &&
            !strcmp(dm_main_build(), "cd57b23fa4bbad65803d9788c01821ee");
    }
    const char *mode = supported ? getenv("DM_VK_TEMPORAL") : NULL;
    if (mode && !strcmp(mode, "sgsr2")) return 1;
    if (mode && !strcmp(mode, "fsr31")) return 2;
    T.have_history = 0;
    return 0;
}

static int temporal_pipelines(void) {
    if (T.state) return T.state > 0;
    T.state = -1;
    const VkFormat format = VK_FORMAT_R16G16B16A16_SFLOAT;
    VkFormatProperties properties;
    vkGetPhysicalDeviceFormatProperties(V.pd, format, &properties);
    const VkFormatFeatureFlags required = VK_FORMAT_FEATURE_SAMPLED_IMAGE_BIT |
        VK_FORMAT_FEATURE_SAMPLED_IMAGE_FILTER_LINEAR_BIT | VK_FORMAT_FEATURE_STORAGE_IMAGE_BIT |
        VK_FORMAT_FEATURE_BLIT_SRC_BIT;
    if ((properties.optimalTilingFeatures & required) != required) return 0;

    VkDescriptorSetLayoutBinding binding[6];
    for (uint32_t i = 0; i < 6; ++i) {
        binding[i] = (VkDescriptorSetLayoutBinding){i, i < 4 ? VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER :
            VK_DESCRIPTOR_TYPE_STORAGE_IMAGE, 1, VK_SHADER_STAGE_COMPUTE_BIT, NULL};
    }
    VkDescriptorSetLayoutCreateInfo sets = {VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO,
        .bindingCount = 6, .pBindings = binding};
    if (vkCreateDescriptorSetLayout(V.dev, &sets, NULL, &T.sets)) goto failed;
    VkPushConstantRange range = {VK_SHADER_STAGE_COMPUTE_BIT, 0, 128};
    VkPipelineLayoutCreateInfo layout = {VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO,
        .setLayoutCount = 1, .pSetLayouts = &T.sets, .pushConstantRangeCount = 1, .pPushConstantRanges = &range};
    if (vkCreatePipelineLayout(V.dev, &layout, NULL, &T.layout)) goto failed;
    VkSamplerCreateInfo sampler = {VK_STRUCTURE_TYPE_SAMPLER_CREATE_INFO,
        .magFilter = VK_FILTER_NEAREST, .minFilter = VK_FILTER_NEAREST,
        .addressModeU = VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE,
        .addressModeV = VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE,
        .addressModeW = VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE};
    if (vkCreateSampler(V.dev, &sampler, NULL, &T.point)) goto failed;
    sampler.magFilter = sampler.minFilter = VK_FILTER_LINEAR;
    if (vkCreateSampler(V.dev, &sampler, NULL, &T.linear)) goto failed;
    const struct { const uint32_t *code; size_t bytes; } modules[TS_PASSES] = {
        {scene_motion_comp_spv, sizeof scene_motion_comp_spv},
        {gsr2_convert_comp_spv, sizeof gsr2_convert_comp_spv},
        {gsr2_activate_comp_spv, sizeof gsr2_activate_comp_spv},
        {gsr2_upscale_comp_spv, sizeof gsr2_upscale_comp_spv},
    };
    for (int i = 0; i < TS_PASSES; ++i) {
        VkShaderModuleCreateInfo info = {VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO,
            .codeSize = modules[i].bytes, .pCode = modules[i].code};
        VkShaderModule shader;
        if (vkCreateShaderModule(V.dev, &info, NULL, &shader)) goto failed;
        VkComputePipelineCreateInfo pipeline = {VK_STRUCTURE_TYPE_COMPUTE_PIPELINE_CREATE_INFO,
            .stage = {VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO,
                .stage = VK_SHADER_STAGE_COMPUTE_BIT, .module = shader, .pName = "main"}, .layout = T.layout};
        VkResult result = vkCreateComputePipelines(V.dev, V.pcache, 1, &pipeline, NULL, &T.pipelines[i]);
        vkDestroyShaderModule(V.dev, shader, NULL);
        if (result) goto failed;
    }
    T.state = 1;
    return 1;

failed:
    VKLOG("temporal upscale: could not create SGSR 2 pipelines");
    for (int i = 0; i < TS_PASSES; ++i) if (T.pipelines[i]) vkDestroyPipeline(V.dev, T.pipelines[i], NULL);
    if (T.linear) vkDestroySampler(V.dev, T.linear, NULL);
    if (T.point) vkDestroySampler(V.dev, T.point, NULL);
    if (T.layout) vkDestroyPipelineLayout(V.dev, T.layout, NULL);
    if (T.sets) vkDestroyDescriptorSetLayout(V.dev, T.sets, NULL);
    return 0;
}

static int temporal_image(temporal_image_t *target, uint32_t w, uint32_t h) {
    VkImageCreateInfo info = {VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO,
        .imageType = VK_IMAGE_TYPE_2D, .format = VK_FORMAT_R16G16B16A16_SFLOAT,
        .extent = {w, h, 1}, .mipLevels = 1, .arrayLayers = 1, .samples = VK_SAMPLE_COUNT_1_BIT,
        .tiling = VK_IMAGE_TILING_OPTIMAL, .usage = VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_STORAGE_BIT |
            VK_IMAGE_USAGE_TRANSFER_SRC_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT};
    if (vkCreateImage(V.dev, &info, NULL, &target->image)) return 0;
    VkMemoryRequirements req;
    vkGetImageMemoryRequirements(V.dev, target->image, &req);
    uint32_t type = vk_mem_type(req.memoryTypeBits, VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT, 0);
    VkMemoryAllocateInfo mem = {VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO,
        .allocationSize = req.size, .memoryTypeIndex = type};
    if (type == UINT32_MAX || vkAllocateMemory(V.dev, &mem, NULL, &target->memory) ||
        vkBindImageMemory(V.dev, target->image, target->memory, 0)) return 0;
    VkImageViewCreateInfo view = {VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO,
        .image = target->image, .viewType = VK_IMAGE_VIEW_TYPE_2D, .format = info.format,
        .subresourceRange = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1}};
    return !vkCreateImageView(V.dev, &view, NULL, &target->view);
}

static int temporal_targets(VkCommandBuffer command, uint32_t iw, uint32_t ih, uint32_t ow, uint32_t oh, int mode) {
    if (T.iw == iw && T.ih == ih && T.ow == ow && T.oh == oh && T.mode == mode) return 1;
    temporal_image_t fresh[TS_IMAGES] = {0};
    for (int i = 0; i < TS_IMAGES; ++i) {
        if (mode == 2 && i > TS_DEPTH && i != TS_OUTPUT) continue;
        if (temporal_image(&fresh[i], i >= TS_HISTORY0 ? ow : iw, i >= TS_HISTORY0 ? oh : ih)) continue;
        for (int j = 0; j <= i; ++j) {
            if (fresh[j].view) vkDestroyImageView(V.dev, fresh[j].view, NULL);
            if (fresh[j].image) vkDestroyImage(V.dev, fresh[j].image, NULL);
            if (fresh[j].memory) vkFreeMemory(V.dev, fresh[j].memory, NULL);
        }
        return 0;
    }
    const VkImageSubresourceRange range = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1};
    VkImageMemoryBarrier barriers[TS_IMAGES];
    uint32_t count = 0;
    for (int i = 0; i < TS_IMAGES; ++i) {
        if (T.targets[i].view) vk_defer_free_view(T.targets[i].view);
        if (T.targets[i].image) vk_defer_free_image(T.targets[i].image, T.targets[i].memory);
        if (!fresh[i].image) continue;
        barriers[count++] = (VkImageMemoryBarrier){VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER,
            .dstAccessMask = VK_ACCESS_TRANSFER_WRITE_BIT, .oldLayout = VK_IMAGE_LAYOUT_UNDEFINED,
            .newLayout = VK_IMAGE_LAYOUT_GENERAL, .srcQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED,
            .dstQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED, .image = fresh[i].image, .subresourceRange = range};
    }
    vkCmdPipelineBarrier(command, VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT, 0,
                         0, NULL, 0, NULL, count, barriers);
    const VkClearColorValue zero = {{0}};
    for (int i = TS_MD0; i <= TS_HISTORY1; ++i)
        if (fresh[i].image) vkCmdClearColorImage(command, fresh[i].image, VK_IMAGE_LAYOUT_GENERAL, &zero, 1, &range);
    vk_img_barrier_all(command);
    memcpy(T.targets, fresh, sizeof fresh);
    T.iw = iw; T.ih = ih; T.ow = ow; T.oh = oh;
    T.mode = mode;
    T.have_history = 0;
    return 1;
}

static void temporal_dispatch(VkCommandBuffer command, int pass, const VkImageView inputs[4], int linear,
                              int out0, int out1, const void *constants, uint32_t bytes, uint32_t w, uint32_t h) {
    VkDescriptorSet set = vk_alloc_set(T.sets);
    VkDescriptorImageInfo images[6];
    VkWriteDescriptorSet writes[6];
    for (uint32_t i = 0; i < 6; ++i) {
        images[i] = (VkDescriptorImageInfo){i < 4 ? ((linear & (1 << i)) ? T.linear : T.point) : VK_NULL_HANDLE,
            i < 4 ? inputs[i] : T.targets[i == 4 ? out0 : out1].view, VK_IMAGE_LAYOUT_GENERAL};
        writes[i] = (VkWriteDescriptorSet){VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET, .dstSet = set, .dstBinding = i,
            .descriptorCount = 1, .descriptorType = i < 4 ? VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER :
                VK_DESCRIPTOR_TYPE_STORAGE_IMAGE, .pImageInfo = &images[i]};
    }
    vkUpdateDescriptorSets(V.dev, 6, writes, 0, NULL);
    vkCmdBindPipeline(command, VK_PIPELINE_BIND_POINT_COMPUTE, T.pipelines[pass]);
    vkCmdBindDescriptorSets(command, VK_PIPELINE_BIND_POINT_COMPUTE, T.layout, 0, 1, &set, 0, NULL);
    vkCmdPushConstants(command, T.layout, VK_SHADER_STAGE_COMPUTE_BIT, 0, bytes, constants);
    vkCmdDispatch(command, (w + 7) / 8, (h + 7) / 8, 1);
    vk_img_barrier_all(command);
}

// Gauss-Jordan with partial pivoting. Keep the multiply in double precision so
// absolute world coordinates do not turn into a one-pixel error on distant hills.
static int temporal_reproject(float out[16]) {
    double w[4][8];
    for (int i = 0; i < 4; ++i) for (int j = 0; j < 4; ++j) {
        w[i][j] = T.vp[i][j];
        w[i][j + 4] = i == j;
    }
    for (int c = 0; c < 4; ++c) {
        int pivot = c;
        for (int i = c + 1; i < 4; ++i) if (fabs(w[i][c]) > fabs(w[pivot][c])) pivot = i;
        if (!isfinite(w[pivot][c]) || fabs(w[pivot][c]) < 1e-10) return 0;
        for (int j = 0; j < 8; ++j) {
            double value = w[c][j]; w[c][j] = w[pivot][j]; w[pivot][j] = value;
        }
        double scale = w[c][c];
        for (int j = 0; j < 8; ++j) w[c][j] /= scale;
        for (int i = 0; i < 4; ++i) if (i != c) {
            scale = w[i][c];
            for (int j = 0; j < 8; ++j) w[i][j] -= scale * w[c][j];
        }
    }
    for (int i = 0; i < 4; ++i) for (int j = 0; j < 4; ++j) {
        double value = 0;
        for (int k = 0; k < 4; ++k) value += T.previous_vp[i][k] * w[k][j + 4];
        if (!isfinite(value) || fabs(value) > 128) return 0;
        out[4 * i + j] = (float)value;
    }
    return 1;
}

static int temporal_camera_cut(void) {
    double distance = 0;
    for (int column = 0; column < 3; ++column) {
        double delta = 0;
        for (int row = 0; row < 3; ++row) {
            delta += (double)T.view[4 * row + column] * T.view[4 * row + 3] -
                (double)T.previous_view[4 * row + column] * T.previous_view[4 * row + 3];
        }
        distance += delta * delta;
    }
    if (distance > 25000) return 1;
    for (int row = 0; row < 3; ++row) {
        double dot = 0;
        for (int column = 0; column < 3; ++column)
            dot += (double)T.view[4 * row + column] * T.previous_view[4 * row + column];
        if (dot < 0.85) return 1;
    }
    return 0;
}

static void temporal_note_camera(void) {
    const p_bind_buf *slot = &S.ubo[0][0];
    float block[28];
    if (!S.rt_has_dep || slot->size != 2336 || !slot->addr ||
        !vk_pool_of(slot->addr, sizeof block)) return;
    vk_ubd_read(slot->addr, sizeof block, (uint8_t *)block);
    for (uint32_t i = 0; i < 28; ++i) if (!isfinite(block[i])) return;
    if (block[15] == 0 || block[27] == 0) return;
    memcpy(T.view, block, sizeof T.view);
    for (int i = 0; i < 4; ++i) for (int j = 0; j < 4; ++j) T.vp[i][j] = block[12 + i * 4 + j];
    T.camera_frame = g_tex_frame;
}

static int temporal_eval(int mode) {
    vk_end_pass();
    vkimg_t *color, *depth, *destination;
    VkImageView cv = vk_tex_view(&T.color, NULL, 2, 0, 0, &color);
    VkImageView dv = vk_tex_view(&T.depth, NULL, 2, 0, 0, &depth);
    if (!cv || !dv || !color || !depth || color->fmt != VK_FORMAT_A2B10G10R10_UNORM_PACK32 ||
        depth->fmt != VK_FORMAT_D32_SFLOAT || color->w != depth->w || color->h != depth->h ||
        color->samples != 1 || depth->samples != 1 || color->levels != 1 || depth->levels != 1 ||
        color->layers != 1 || depth->layers != 1) return 0;
    destination = vk_tex(&S.rt_col[0]);
    if (!destination || destination->fmt != color->fmt || destination->samples != 1 ||
        destination->levels != 1 || destination->layers != 1 ||
        destination->w != 1920 || destination->h != 1080 ||
        (destination->usage & VK_IMAGE_USAGE_TRANSFER_DST_BIT) == 0) return 0;
    if (!temporal_pipelines()) return 0;
    VkFormatProperties properties;
    vkGetPhysicalDeviceFormatProperties(V.pd, destination->fmt, &properties);
    if (!(properties.optimalTilingFeatures & VK_FORMAT_FEATURE_BLIT_DST_BIT)) return 0;
    VkCommandBuffer command = vk_cmd();
    if (!temporal_targets(command, color->w, color->h, destination->w, destination->h, mode)) return 0;
    int reset = !T.have_history || T.last + 1 != g_tex_frame || temporal_camera_cut();
    struct { float matrix[16]; int32_t size[2], reset; } motion = {.size = {(int32_t)T.iw, (int32_t)T.ih}};
    if (!reset && !temporal_reproject(motion.matrix)) reset = 1;
    motion.reset = reset;
    vk_tex_prepare(command, color);
    vk_tex_prepare(command, depth);
    vk_img_barrier_all(command);
    temporal_dispatch(command, TS_MOTION, (VkImageView[]){dv, dv, dv, dv}, 0, TS_VELOCITY, TS_DEPTH,
                      &motion, sizeof motion, T.iw, T.ih);

    const temporal_image_t *t = T.targets;
    if (mode == 2) {
        double a = 0, cotangent_y = 0;
        for (int i = 0; i < 3; ++i) {
            a += T.vp[2][i] * T.view[i + 8];
            cotangent_y += T.vp[1][i] * T.view[i + 4];
        }
        double b = T.vp[2][3] - a * T.view[11];
        float near_plane = (float)(b / (a - 1));
        float far_plane = a < -1.000001 ? (float)(b / (a + 1)) : 25000.0f;
        const float jitter[2] = {0};
        if (!(near_plane > 0.0f && far_plane > near_plane && cotangent_y > 0.0)) return 0;
        if (!vk_fsr31_run(command, cv, t[TS_DEPTH].view, t[TS_VELOCITY].view, t[TS_OUTPUT].view,
                          T.iw, T.ih, T.ow, T.oh, near_plane, far_plane, (float)cotangent_y, jitter, reset)) return 0;
    } else {
    float iw = T.iw, ih = T.ih, ow = T.ow, oh = T.oh;
    struct { float render[2], reciprocal[2], scale[2], fov, reset; int32_t base[2]; float rejection[3]; } convert = {
        {iw, ih}, {1 / iw, 1 / ih}, {1 / iw, 1 / ih}, 1, (float)reset, {0, 0}, {.5f, .5f, 1}
    };
    int prev = (int)(T.frames & 1), next = prev ^ 1;
    temporal_dispatch(command, TS_CONVERT, (VkImageView[]){t[TS_DEPTH].view, cv, t[TS_VELOCITY].view, dv},
                      0, TS_COLOR, TS_MD0 + next, &convert, sizeof convert, T.iw, T.ih);
    temporal_dispatch(command, TS_ACTIVATE, (VkImageView[]){t[TS_LUMA0 + prev].view, t[TS_MD0 + next].view,
                      t[TS_COLOR].view, t[TS_MD0 + prev].view}, 0, TS_CLIP, TS_LUMA0 + next, &convert, sizeof convert, T.iw, T.ih);

    struct { float render[2], output[2], rr[2], ro[2], jitter[2], scale[2], lerp, reset;
             int32_t tone, taps; float hmin, motw, box, boxmotion, hscale, lo, ramp, moving, anti, sharp, cubic, near;
    } upscale = {{iw, ih}, {ow, oh}, {1 / iw, 1 / ih}, {1 / ow, 1 / oh}, {0, 0},
        {ow / iw, fminf(powf((ow * oh) / (iw * ih), 3), 4)}, .3f, (float)reset, 0, 1,
        .1f, .05f, .03f, .30f, 1.25f, 2, 1.0f / 6, 1.25f, 0, 1, 2, 1};
    temporal_dispatch(command, TS_UPSCALE, (VkImageView[]){t[TS_HISTORY0 + prev].view, t[TS_CLIP].view,
                      t[TS_COLOR].view, t[TS_COLOR].view}, 3, TS_HISTORY0 + next, TS_OUTPUT, &upscale, sizeof upscale, T.ow, T.oh);
    }
    VkImageBlit blit = {{VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1}, {{0, 0, 0}, {(int32_t)T.ow, (int32_t)T.oh, 1}},
                        {VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1}, {{0, 0, 0}, {(int32_t)T.ow, (int32_t)T.oh, 1}}};
    if (!vk_tex_view(&S.rt_col[0], NULL, 2, 0, 1, &destination)) return 0;
    vk_tex_prepare(command, destination);
    vk_img_barrier_all(command);
    vkCmdBlitImage(command, t[TS_OUTPUT].image, VK_IMAGE_LAYOUT_GENERAL, destination->img,
                   VK_IMAGE_LAYOUT_GENERAL, 1, &blit, VK_FILTER_NEAREST);
    vk_img_barrier_all(command);
    destination->gpu_w = 1;
    T.have_history = 1;
    T.last = g_tex_frame;
    memcpy(T.previous_vp, T.vp, sizeof T.vp);
    memcpy(T.previous_view, T.view, sizeof T.view);
    T.frames++;
    if (T.frames <= 8 || !(T.frames & (T.frames - 1)))
        VKLOG("%s: %ux%u -> %ux%u, same-frame D32F and camera velocity, before HUD (%llu frames)",
              mode == 2 ? "FSR 3.1" : "SGSR 2", T.iw, T.ih, T.ow, T.oh, (unsigned long long)T.frames);
    return 1;
}

static int temporal_scene_draw(void) {
    if (!S.sh[1]) return 0;
    const uint64_t fs = S.sh[1]->key, vs = S.sh[0]->key;
    int camera_shader = vs == 0xe45f3f51c8c2dc54ull || vs == 0x362679b14007e5ccull;
    if (fs != 0xf7ee6fe10b925543ull && fs != 0xbd7ffdd435c6c3bcull && !camera_shader)
        return 0;
    int mode = temporal_configured();
    if (!mode) return 0;
    if (camera_shader && T.camera_frame != g_tex_frame) temporal_note_camera();
    if (fs == 0xf7ee6fe10b925543ull && S.rt_has_dep && S.rt_has_col[0] &&
        (!S.rt_has_cview[0] || (!S.rt_cview[0].base_level && !S.rt_cview[0].min_layer)) &&
        (!S.rt_has_dview || (!S.rt_dview.base_level && !S.rt_dview.min_layer))) {
        T.color = S.rt_col[0];
        T.depth = S.rt_dep;
        T.scene_frame = g_tex_frame;
    }
    if (fs == 0xbd7ffdd435c6c3bcull && vs == 0x5e9f57168d89a543ull) {
        int ready = S.rt_has_col[0] && !S.rt_has_dep &&
            (!S.rt_has_cview[0] || (!S.rt_cview[0].base_level && !S.rt_cview[0].min_layer)) &&
            T.camera_frame == g_tex_frame && T.scene_frame == g_tex_frame &&
            (!T.have_history || T.last != g_tex_frame);
        if (ready && temporal_eval(mode)) return 1;
        static unsigned rejected;
        if (rejected++ < 4) VKLOG("temporal upscale: original draw at %llu, camera %llu, scene %llu, rt %d, color view %d",
             (unsigned long long)g_tex_frame, (unsigned long long)T.camera_frame,
             (unsigned long long)T.scene_frame, S.rt_n, S.rt_has_cview[0]);
    }
    return 0;
}
