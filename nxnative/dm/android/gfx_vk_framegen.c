#include "gfx_vk.h"
#include "framegen_comp.spv.h"
#include "framegen_match_comp.spv.h"
#include <pthread.h>

extern pthread_mutex_t g_vk_queue_mu;

static struct {
    PFN_vkGetPhysicalDeviceOpticalFlowImageFormatsNV formats;
    PFN_vkCreateOpticalFlowSessionNV create;
    PFN_vkDestroyOpticalFlowSessionNV destroy;
    PFN_vkBindOpticalFlowSessionImageNV bind;
    PFN_vkCmdOpticalFlowExecuteNV execute;
    PFN_vkCmdPipelineBarrier2 barrier;
    VkOpticalFlowSessionNV session;
    vkimg_t previous, current, reference, input, flow, output;
    VkBuffer vectors;
    VkDeviceMemory vectors_memory;
    VkSampler sampler;
    VkDescriptorSetLayout set_layout;
    VkDescriptorPool descriptors;
    VkDescriptorSet set;
    VkPipelineLayout layout;
    VkPipeline pipeline, motion;
    VkCommandPool pool;
    VkCommandBuffer cmd;
    VkFence fence;
    VkFormat source_format;
    int primed, busy, initialized, disabled, optical;
} fg;

static void image_drop(vkimg_t *im) {
    if (im->full) vkDestroyImageView(V.dev, im->full, NULL);
    if (im->img) vkDestroyImage(V.dev, im->img, NULL);
    if (im->mem) vkFreeMemory(V.dev, im->mem, NULL);
    *im = (vkimg_t){0};
}

static void framegen_drop(void) {
    if (fg.session) fg.destroy(V.dev, fg.session, NULL);
    if (fg.pipeline) vkDestroyPipeline(V.dev, fg.pipeline, NULL);
    if (fg.motion) vkDestroyPipeline(V.dev, fg.motion, NULL);
    if (fg.layout) vkDestroyPipelineLayout(V.dev, fg.layout, NULL);
    if (fg.descriptors) vkDestroyDescriptorPool(V.dev, fg.descriptors, NULL);
    if (fg.set_layout) vkDestroyDescriptorSetLayout(V.dev, fg.set_layout, NULL);
    if (fg.sampler) vkDestroySampler(V.dev, fg.sampler, NULL);
    if (fg.fence) vkDestroyFence(V.dev, fg.fence, NULL);
    if (fg.pool) vkDestroyCommandPool(V.dev, fg.pool, NULL);
    if (fg.vectors) vkDestroyBuffer(V.dev, fg.vectors, NULL);
    if (fg.vectors_memory) vkFreeMemory(V.dev, fg.vectors_memory, NULL);
    image_drop(&fg.previous); image_drop(&fg.current);
    image_drop(&fg.reference); image_drop(&fg.input);
    image_drop(&fg.flow); image_drop(&fg.output);
    __builtin_memset(&fg, 0, sizeof fg);
}

static VkResult allocate(VkMemoryRequirements mem, VkDeviceMemory *memory) {
    uint32_t type = vk_mem_type(mem.memoryTypeBits, VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT, 0);
    if (type == UINT32_MAX) return VK_ERROR_FEATURE_NOT_PRESENT;
    VkMemoryAllocateInfo ai = {VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO, NULL, mem.size, type};
    return vkAllocateMemory(V.dev, &ai, NULL, memory);
}

static int image_make(vkimg_t *im, uint32_t w, uint32_t h, VkFormat fmt, VkImageUsageFlags usage,
                      VkOpticalFlowUsageFlagsNV flow, int view) {
    VkOpticalFlowImageFormatInfoNV optical = {VK_STRUCTURE_TYPE_OPTICAL_FLOW_IMAGE_FORMAT_INFO_NV, NULL, flow};
    VkImageCreateInfo ci = {VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO, flow ? &optical : NULL, 0, VK_IMAGE_TYPE_2D,
        fmt, {w, h, 1}, 1, 1, VK_SAMPLE_COUNT_1_BIT, VK_IMAGE_TILING_OPTIMAL, usage, VK_SHARING_MODE_EXCLUSIVE};
    if (vkCreateImage(V.dev, &ci, NULL, &im->img)) return 0;
    VkMemoryRequirements req;
    vkGetImageMemoryRequirements(V.dev, im->img, &req);
    if (allocate(req, &im->mem) || vkBindImageMemory(V.dev, im->img, im->mem, 0)) return 0;
    if (view) {
        VkImageViewCreateInfo vi = {VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO, NULL, 0, im->img,
            VK_IMAGE_VIEW_TYPE_2D, fmt, {0}, {VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1}};
        if (vkCreateImageView(V.dev, &vi, NULL, &im->full)) return 0;
    }
    im->w = w; im->h = h; im->d = im->levels = im->layers = im->samples = 1;
    im->vtype = VK_IMAGE_VIEW_TYPE_2D; im->aspect = VK_IMAGE_ASPECT_COLOR_BIT; im->fmt = fmt; im->usage = usage;
    return 1;
}

static int supports(VkFormat format, VkFormatFeatureFlags features) {
    VkFormatProperties props;
    vkGetPhysicalDeviceFormatProperties(V.pd, format, &props);
    return (props.optimalTilingFeatures & features) == features;
}

static VkFormat choose_format(VkOpticalFlowUsageFlagsNV usage, const VkFormat *accept, uint32_t count,
                              VkFormatFeatureFlags features) {
    VkOpticalFlowImageFormatInfoNV info = {VK_STRUCTURE_TYPE_OPTICAL_FLOW_IMAGE_FORMAT_INFO_NV, NULL, usage};
    VkOpticalFlowImageFormatPropertiesNV found[32];
    uint32_t n = 32;
    for (uint32_t i = 0; i < n; ++i) found[i] = (VkOpticalFlowImageFormatPropertiesNV){VK_STRUCTURE_TYPE_OPTICAL_FLOW_IMAGE_FORMAT_PROPERTIES_NV};
    VkResult result = fg.formats(V.pd, &info, &n, found);
    if (result < 0) return VK_FORMAT_UNDEFINED;
    for (uint32_t i = 0; i < count; ++i)
        for (uint32_t j = 0; j < n; ++j)
            if (found[j].format == accept[i] && supports(accept[i], features)) return accept[i];
    return VK_FORMAT_UNDEFINED;
}

static int compute_make(const uint32_t *code, size_t bytes, VkPipeline *pipeline) {
    VkShaderModule shader;
    VkShaderModuleCreateInfo sm = {VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO, NULL, 0, bytes, code};
    if (vkCreateShaderModule(V.dev, &sm, NULL, &shader)) return 0;
    VkComputePipelineCreateInfo ci = {VK_STRUCTURE_TYPE_COMPUTE_PIPELINE_CREATE_INFO, NULL, 0,
        {VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO, NULL, 0, VK_SHADER_STAGE_COMPUTE_BIT, shader, "main"}, fg.layout};
    VkResult result = vkCreateComputePipelines(V.dev, VK_NULL_HANDLE, 1, &ci, NULL, pipeline);
    vkDestroyShaderModule(V.dev, shader, NULL);
    return result == VK_SUCCESS;
}

static int pipeline_make(void) {
    VkDescriptorType types[] = {VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER, VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER,
                                VK_DESCRIPTOR_TYPE_STORAGE_BUFFER, VK_DESCRIPTOR_TYPE_STORAGE_IMAGE};
    VkDescriptorSetLayoutBinding bindings[4];
    for (uint32_t i = 0; i < 4; ++i) bindings[i] = (VkDescriptorSetLayoutBinding){i, types[i], 1, VK_SHADER_STAGE_COMPUTE_BIT};
    VkDescriptorSetLayoutCreateInfo di = {VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO, NULL, 0, 4, bindings};
    if (vkCreateDescriptorSetLayout(V.dev, &di, NULL, &fg.set_layout)) return 0;
    VkDescriptorPoolSize sizes[] = {{types[0], 2}, {types[2], 1}, {types[3], 1}};
    VkDescriptorPoolCreateInfo dpi = {VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO, NULL, 0, 1, 3, sizes};
    if (vkCreateDescriptorPool(V.dev, &dpi, NULL, &fg.descriptors)) return 0;
    VkDescriptorSetAllocateInfo dsa = {VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO, NULL, fg.descriptors, 1, &fg.set_layout};
    if (vkAllocateDescriptorSets(V.dev, &dsa, &fg.set)) return 0;
    VkSamplerCreateInfo si = {.sType = VK_STRUCTURE_TYPE_SAMPLER_CREATE_INFO, .magFilter = VK_FILTER_LINEAR, .minFilter = VK_FILTER_LINEAR,
        .addressModeU = VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE, .addressModeV = VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE,
        .addressModeW = VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE};
    if (vkCreateSampler(V.dev, &si, NULL, &fg.sampler)) return 0;
    VkDescriptorImageInfo images[] = {{fg.sampler, fg.previous.full, VK_IMAGE_LAYOUT_GENERAL},
        {fg.sampler, fg.current.full, VK_IMAGE_LAYOUT_GENERAL}, {0, fg.output.full, VK_IMAGE_LAYOUT_GENERAL}};
    VkDescriptorBufferInfo buffer = {fg.vectors, 0, VK_WHOLE_SIZE};
    VkWriteDescriptorSet writes[4];
    for (uint32_t i = 0; i < 4; ++i) writes[i] = (VkWriteDescriptorSet){VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET,
        NULL, fg.set, i, 0, 1, types[i], i == 2 ? NULL : &images[i < 2 ? i : 2], i == 2 ? &buffer : NULL};
    vkUpdateDescriptorSets(V.dev, 4, writes, 0, NULL);
    VkPushConstantRange params = {VK_SHADER_STAGE_COMPUTE_BIT, 0, 20};
    VkPipelineLayoutCreateInfo pli = {VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO, NULL, 0, 1, &fg.set_layout, 1, &params};
    if (vkCreatePipelineLayout(V.dev, &pli, NULL, &fg.layout)) return 0;
    return compute_make(framegen_comp_spv, sizeof framegen_comp_spv, &fg.pipeline)
        && (fg.optical || compute_make(framegen_match_comp_spv, sizeof framegen_match_comp_spv, &fg.motion));
}

static uint32_t input_size(uint32_t size, uint32_t min, uint32_t grid) {
    size = size / 2;
    if (size > 640) size = 640;
    if (size < min) size = min;
    return (size + grid - 1) & ~(grid - 1);
}

static int optical_make(vkimg_t *source, VkImageUsageFlags colors) {
    fg.formats = (PFN_vkGetPhysicalDeviceOpticalFlowImageFormatsNV)vk_instance_proc("vkGetPhysicalDeviceOpticalFlowImageFormatsNV");
    fg.create = (PFN_vkCreateOpticalFlowSessionNV)vkGetDeviceProcAddr(V.dev, "vkCreateOpticalFlowSessionNV");
    fg.destroy = (PFN_vkDestroyOpticalFlowSessionNV)vkGetDeviceProcAddr(V.dev, "vkDestroyOpticalFlowSessionNV");
    fg.bind = (PFN_vkBindOpticalFlowSessionImageNV)vkGetDeviceProcAddr(V.dev, "vkBindOpticalFlowSessionImageNV");
    fg.execute = (PFN_vkCmdOpticalFlowExecuteNV)vkGetDeviceProcAddr(V.dev, "vkCmdOpticalFlowExecuteNV");
    if (!fg.formats || !fg.create || !fg.destroy || !fg.bind || !fg.execute) return 0;
    VkPhysicalDeviceOpticalFlowPropertiesNV optical = {VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_OPTICAL_FLOW_PROPERTIES_NV};
    VkPhysicalDeviceProperties2 props = {VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_PROPERTIES_2, &optical};
    vkGetPhysicalDeviceProperties2(V.pd, &props);
    uint32_t grid = optical.supportedOutputGridSizes & VK_OPTICAL_FLOW_GRID_SIZE_8X8_BIT_NV ? 8 :
                    optical.supportedOutputGridSizes & VK_OPTICAL_FLOW_GRID_SIZE_4X4_BIT_NV ? 4 : 0;
    if (!grid) return 0;
    uint32_t width = input_size(source->w, optical.minWidth, grid);
    uint32_t height = input_size(source->h, optical.minHeight, grid);
    if (width > optical.maxWidth || height > optical.maxHeight) return 0;
    const VkFormat input_formats[] = {VK_FORMAT_R8_UNORM, VK_FORMAT_R8G8B8A8_UNORM, VK_FORMAT_B8G8R8A8_UNORM};
    // Adreno exposes the X and Y components in the first two half-float channels.
    const VkFormat flow_formats[] = {VK_FORMAT_R16G16_S10_5_NV, VK_FORMAT_R16G16B16A16_SFLOAT};
    VkFormat input = choose_format(VK_OPTICAL_FLOW_USAGE_INPUT_BIT_NV, input_formats, 3,
                                   VK_FORMAT_FEATURE_BLIT_DST_BIT | VK_FORMAT_FEATURE_TRANSFER_SRC_BIT | VK_FORMAT_FEATURE_SAMPLED_IMAGE_BIT);
    VkFormat flow = choose_format(VK_OPTICAL_FLOW_USAGE_OUTPUT_BIT_NV, flow_formats, 2,
                                  VK_FORMAT_FEATURE_TRANSFER_SRC_BIT | VK_FORMAT_FEATURE_SAMPLED_IMAGE_BIT);
    if (!input || !flow) {
        VKLOG("frame generation: no compatible optical-flow image formats (input %d, vectors %d)", input, flow);
        return 0;
    }
    int float_vectors = flow == VK_FORMAT_R16G16B16A16_SFLOAT;
    VkImageUsageFlags flow_usage = VK_IMAGE_USAGE_TRANSFER_SRC_BIT | VK_IMAGE_USAGE_SAMPLED_BIT;
    if (float_vectors) flow_usage |= VK_IMAGE_USAGE_STORAGE_BIT;
    if (!image_make(&fg.input, width, height, input, colors, VK_OPTICAL_FLOW_USAGE_INPUT_BIT_NV, 1) ||
        !image_make(&fg.reference, width, height, input, colors, VK_OPTICAL_FLOW_USAGE_INPUT_BIT_NV, 1) ||
        !image_make(&fg.flow, width / grid, height / grid, flow, flow_usage, VK_OPTICAL_FLOW_USAGE_OUTPUT_BIT_NV, 1)) return 0;
    VkOpticalFlowPerformanceLevelNV quality = float_vectors ? VK_OPTICAL_FLOW_PERFORMANCE_LEVEL_MEDIUM_NV : VK_OPTICAL_FLOW_PERFORMANCE_LEVEL_FAST_NV;
    VkOpticalFlowSessionCreateInfoNV ci = {VK_STRUCTURE_TYPE_OPTICAL_FLOW_SESSION_CREATE_INFO_NV, NULL, width, height,
        input, flow, VK_FORMAT_UNDEFINED, grid, 0, quality};
    if (fg.create(V.dev, &ci, NULL, &fg.session) ||
        fg.bind(V.dev, fg.session, VK_OPTICAL_FLOW_SESSION_BINDING_POINT_INPUT_NV, fg.reference.full, VK_IMAGE_LAYOUT_GENERAL) ||
        fg.bind(V.dev, fg.session, VK_OPTICAL_FLOW_SESSION_BINDING_POINT_REFERENCE_NV, fg.input.full, VK_IMAGE_LAYOUT_GENERAL) ||
        fg.bind(V.dev, fg.session, VK_OPTICAL_FLOW_SESSION_BINDING_POINT_FLOW_VECTOR_NV, fg.flow.full, VK_IMAGE_LAYOUT_GENERAL)) return 0;
    return 1;
}

static int framegen_make(vkimg_t *source, int optical) {
    fg.barrier = (PFN_vkCmdPipelineBarrier2)vkGetDeviceProcAddr(V.dev, "vkCmdPipelineBarrier2");
    if (!fg.barrier) return 0;
    fg.optical = optical;
    const VkImageUsageFlags colors = VK_IMAGE_USAGE_TRANSFER_SRC_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT | VK_IMAGE_USAGE_SAMPLED_BIT;
    const VkFormat color = VK_FORMAT_R8G8B8A8_UNORM;
    if (!image_make(&fg.previous, source->w, source->h, color, colors, 0, 1) ||
        !image_make(&fg.current, source->w, source->h, color, colors, 0, 1) ||
        !image_make(&fg.output, source->w, source->h, color, colors | VK_IMAGE_USAGE_STORAGE_BIT, 0, 1)) return 0;
    if (optical) {
        if (!optical_make(source, colors)) return 0;
    } else {
        fg.input.w = input_size(source->w > 768 ? 768 : source->w, 128, 8);
        fg.input.h = input_size(source->h > 432 ? 432 : source->h, 72, 8);
        fg.flow.w = fg.input.w / 8; fg.flow.h = fg.input.h / 8;
    }
    uint32_t vector_bytes = fg.flow.fmt == VK_FORMAT_R16G16B16A16_SFLOAT ? 8 : 4;
    VkBufferCreateInfo bi = {VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO, NULL, 0, (VkDeviceSize)fg.flow.w * fg.flow.h * vector_bytes,
        VK_BUFFER_USAGE_TRANSFER_DST_BIT | VK_BUFFER_USAGE_STORAGE_BUFFER_BIT, VK_SHARING_MODE_EXCLUSIVE};
    if (vkCreateBuffer(V.dev, &bi, NULL, &fg.vectors)) return 0;
    VkMemoryRequirements req;
    vkGetBufferMemoryRequirements(V.dev, fg.vectors, &req);
    if (allocate(req, &fg.vectors_memory) || vkBindBufferMemory(V.dev, fg.vectors, fg.vectors_memory, 0)) return 0;
    if (!pipeline_make()) return 0;
    VkCommandPoolCreateInfo pool = {VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO, NULL, VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT, V.qf};
    if (vkCreateCommandPool(V.dev, &pool, NULL, &fg.pool)) return 0;
    VkCommandBufferAllocateInfo cb = {VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO, NULL, fg.pool, VK_COMMAND_BUFFER_LEVEL_PRIMARY, 1};
    VkFenceCreateInfo fence = {VK_STRUCTURE_TYPE_FENCE_CREATE_INFO};
    if (vkAllocateCommandBuffers(V.dev, &cb, &fg.cmd) || vkCreateFence(V.dev, &fence, NULL, &fg.fence)) return 0;
    fg.source_format = source->fmt;
    VKLOG("frame generation: %ux%u output, %ux%u %s, %ux%u motion grid",
        source->w, source->h, fg.input.w, fg.input.h, optical ? "driver optical flow" : "compute motion estimation",
        fg.flow.w, fg.flow.h);
    return 1;
}

static const VkImageSubresourceLayers layer = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1};

static void prepare(vkimg_t *im) {
    if (im->layout == VK_IMAGE_LAYOUT_GENERAL) return;
    VkImageMemoryBarrier2 change = {VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER_2, NULL,
        VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT, 0, VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT,
        VK_ACCESS_2_MEMORY_READ_BIT | VK_ACCESS_2_MEMORY_WRITE_BIT, VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_GENERAL,
        VK_QUEUE_FAMILY_IGNORED, VK_QUEUE_FAMILY_IGNORED, im->img, {VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1}};
    VkDependencyInfo dep = {.sType = VK_STRUCTURE_TYPE_DEPENDENCY_INFO, .imageMemoryBarrierCount = 1, .pImageMemoryBarriers = &change};
    fg.barrier(fg.cmd, &dep);
    im->layout = VK_IMAGE_LAYOUT_GENERAL;
}

static void order(VkPipelineStageFlags2 src, VkAccessFlags2 written, VkPipelineStageFlags2 dst, VkAccessFlags2 needed) {
    VkMemoryBarrier2 memory = {VK_STRUCTURE_TYPE_MEMORY_BARRIER_2, NULL, src, written, dst, needed};
    VkDependencyInfo dep = {VK_STRUCTURE_TYPE_DEPENDENCY_INFO, NULL, 0, 1, &memory};
    fg.barrier(fg.cmd, &dep);
}

static void blit(vkimg_t *src, vkimg_t *dst) {
    VkImageBlit b = {layer, {{0, 0, 0}, {src->w, src->h, 1}}, layer, {{0, 0, 0}, {dst->w, dst->h, 1}}};
    vkCmdBlitImage(fg.cmd, src->img, VK_IMAGE_LAYOUT_GENERAL, dst->img, VK_IMAGE_LAYOUT_GENERAL, 1, &b, VK_FILTER_LINEAR);
}

static void copy(vkimg_t *src, vkimg_t *dst) {
    VkImageCopy copy = {layer, {0}, layer, {0}, {src->w, src->h, 1}};
    vkCmdCopyImage(fg.cmd, src->img, VK_IMAGE_LAYOUT_GENERAL, dst->img, VK_IMAGE_LAYOUT_GENERAL, 1, &copy);
}

static void estimate_optical(void) {
    int float_vectors = fg.flow.fmt == VK_FORMAT_R16G16B16A16_SFLOAT;
    VkOpticalFlowExecuteInfoNV ex = {VK_STRUCTURE_TYPE_OPTICAL_FLOW_EXECUTE_INFO_NV, NULL,
                                    float_vectors ? 0 : VK_OPTICAL_FLOW_EXECUTE_DISABLE_TEMPORAL_HINTS_BIT_NV};
    fg.execute(fg.cmd, fg.session, &ex);
    order(VK_PIPELINE_STAGE_2_OPTICAL_FLOW_BIT_NV, VK_ACCESS_2_OPTICAL_FLOW_WRITE_BIT_NV,
          VK_PIPELINE_STAGE_2_TRANSFER_BIT, VK_ACCESS_2_TRANSFER_READ_BIT);
    VkBufferImageCopy region = {0, 0, 0, layer, {0}, {fg.flow.w, fg.flow.h, 1}};
    vkCmdCopyImageToBuffer(fg.cmd, fg.flow.img, VK_IMAGE_LAYOUT_GENERAL, fg.vectors, 1, &region);
    order(VK_PIPELINE_STAGE_2_TRANSFER_BIT, VK_ACCESS_2_TRANSFER_WRITE_BIT,
          VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT, VK_ACCESS_2_SHADER_READ_BIT);
}

static void interpolate(void) {
    uint32_t vector_format = fg.optical ? fg.flow.fmt == VK_FORMAT_R16G16B16A16_SFLOAT : 2;
    uint32_t params[] = {fg.input.w, fg.input.h, fg.flow.w, fg.flow.h, vector_format};
    vkCmdBindDescriptorSets(fg.cmd, VK_PIPELINE_BIND_POINT_COMPUTE, fg.layout, 0, 1, &fg.set, 0, NULL);
    vkCmdPushConstants(fg.cmd, fg.layout, VK_SHADER_STAGE_COMPUTE_BIT, 0, sizeof params, params);
    if (fg.optical) estimate_optical();
    else {
        vkCmdBindPipeline(fg.cmd, VK_PIPELINE_BIND_POINT_COMPUTE, fg.motion);
        vkCmdDispatch(fg.cmd, (fg.flow.w + 7) / 8, (fg.flow.h + 7) / 8, 1);
        order(VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT, VK_ACCESS_2_SHADER_WRITE_BIT,
              VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT, VK_ACCESS_2_SHADER_READ_BIT);
    }
    vkCmdBindPipeline(fg.cmd, VK_PIPELINE_BIND_POINT_COMPUTE, fg.pipeline);
    vkCmdDispatch(fg.cmd, (fg.output.w + 7) / 8, (fg.output.h + 7) / 8, 1);
    order(VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT | (fg.optical ? VK_PIPELINE_STAGE_2_OPTICAL_FLOW_BIT_NV : 0),
          VK_ACCESS_2_SHADER_WRITE_BIT,
          VK_PIPELINE_STAGE_2_TRANSFER_BIT | VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT,
          VK_ACCESS_2_TRANSFER_READ_BIT | VK_ACCESS_2_TRANSFER_WRITE_BIT | VK_ACCESS_2_SHADER_READ_BIT);
}

void vk_framegen_reset(void) { fg.primed = 0; }

vkimg_t *vk_framegen(vkimg_t *source) {
    if (fg.disabled || !V.has_framegen || source->layout != VK_IMAGE_LAYOUT_GENERAL ||
        source->samples != 1 || source->d != 1 || source->aspect != VK_IMAGE_ASPECT_COLOR_BIT ||
        !(source->usage & VK_IMAGE_USAGE_TRANSFER_SRC_BIT) || source->w > 1920 || source->h > 1080) {
        vk_framegen_reset();
        return NULL;
    }
    if (fg.busy && vkGetFenceStatus(V.dev, fg.fence) != VK_SUCCESS) {
        vk_framegen_reset();
        return NULL;
    }
    if (!fg.initialized || fg.output.w != source->w || fg.output.h != source->h || fg.source_format != source->fmt) {
        if (!supports(source->fmt, VK_FORMAT_FEATURE_BLIT_SRC_BIT | VK_FORMAT_FEATURE_SAMPLED_IMAGE_FILTER_LINEAR_BIT)) {
            vk_framegen_reset();
            return NULL;
        }
        if (fg.initialized) {
            pthread_mutex_lock(&g_vk_queue_mu);
            VkResult idle = vkQueueWaitIdle(V.q);
            pthread_mutex_unlock(&g_vk_queue_mu);
            if (idle != VK_SUCCESS) { fg.disabled = 1; return NULL; }
            framegen_drop();
        }
        if (V.has_optical_flow && !framegen_make(source, 1)) {
            framegen_drop();
            VKLOG("frame generation: trying compute after optical-flow setup failed");
        }
        if (!fg.optical && !framegen_make(source, 0)) {
            VKLOG("frame generation: session setup failed, continuing with source frames");
            framegen_drop();
            fg.disabled = 1;
            return NULL;
        }
        fg.initialized = 1;
    }
    VkCommandBufferBeginInfo begin = {VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO, NULL, VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT};
    if (vkResetCommandBuffer(fg.cmd, 0) || vkBeginCommandBuffer(fg.cmd, &begin)) { fg.disabled = 1; return NULL; }
    prepare(&fg.previous); prepare(&fg.current); prepare(&fg.output);
    if (fg.optical) { prepare(&fg.reference); prepare(&fg.input); prepare(&fg.flow); }
    order(VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT, VK_ACCESS_2_MEMORY_WRITE_BIT,
          VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT, VK_ACCESS_2_MEMORY_READ_BIT | VK_ACCESS_2_MEMORY_WRITE_BIT);
    blit(source, &fg.current);
    if (fg.optical) blit(source, &fg.input);
    VkPipelineStageFlags2 optical_stage = fg.optical ? VK_PIPELINE_STAGE_2_OPTICAL_FLOW_BIT_NV : 0;
    VkAccessFlags2 optical_read = fg.optical ? VK_ACCESS_2_OPTICAL_FLOW_READ_BIT_NV : 0;
    order(VK_PIPELINE_STAGE_2_TRANSFER_BIT, VK_ACCESS_2_TRANSFER_WRITE_BIT,
          VK_PIPELINE_STAGE_2_TRANSFER_BIT | VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT | optical_stage,
          VK_ACCESS_2_TRANSFER_READ_BIT | VK_ACCESS_2_SHADER_READ_BIT | optical_read);
    int made = fg.primed;
    if (made) interpolate();
    copy(&fg.current, &fg.previous);
    if (fg.optical) copy(&fg.input, &fg.reference);
    if (vkEndCommandBuffer(fg.cmd) || vkResetFences(V.dev, 1, &fg.fence)) { fg.disabled = 1; return NULL; }
    VkSubmitInfo sub = {.sType = VK_STRUCTURE_TYPE_SUBMIT_INFO, .commandBufferCount = 1, .pCommandBuffers = &fg.cmd};
    pthread_mutex_lock(&g_vk_queue_mu);
    VkResult status = vkQueueSubmit(V.q, 1, &sub, fg.fence);
    pthread_mutex_unlock(&g_vk_queue_mu);
    if (status != VK_SUCCESS) {
        VKLOG("frame generation: submission failed (%d), continuing with source frames", status);
        fg.disabled = 1;
        return NULL;
    }
    fg.busy = fg.primed = 1;
    return made ? &fg.output : NULL;
}
