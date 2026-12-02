// Included by gfx_vk_core.c. Placed maps are used only for non-overlapping eager pools. A pool that
// needs a file-backed map, dirty-page remap, or shared alignment granule retains its existing backing.

static int placed_anonymous_range(uintptr_t lo, size_t len) {
    FILE *maps = fopen("/proc/self/maps", "r");
    if (!maps) return 0;
    int valid = 0;
    char line[512];
    while (fgets(line, sizeof line, maps)) {
        unsigned long start, end, offset, inode;
        char perms[5];
        if (sscanf(line, "%lx-%lx %4s %lx %*s %lu", &start, &end, perms, &offset, &inode) != 5) continue;
        if (start > lo) break;
        if (start <= lo && lo < end) {
            valid = len <= end - lo && !strcmp(perms, "rw-p") && !inode && !offset;
            break;
        }
    }
    fclose(maps);
    return valid;
}

static void *placed_snapshot(const void *from, size_t size) {
    void *copy = mmap(NULL, size, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
    if (copy != MAP_FAILED) memcpy(copy, from, size);
    return copy;
}

static void placed_restore(void *snapshot, void *target, size_t size) {
    if (mremap(snapshot, size, size, MREMAP_MAYMOVE | MREMAP_FIXED, target) != target)
        die("[vk] could not restore placed pool at %p (%zu bytes, errno %d)", target, size, errno);
}

// Fault in each page while the driver's mapping is still whole. KGSL can resolve a previously
// untouched page relative to the wrong offset after the guest dirty tracker splits the mapping.
static void placed_prefault(void *address, size_t size, size_t page) {
#ifndef MADV_POPULATE_READ
#define MADV_POPULATE_READ 22
#endif
    if (madvise(address, size, MADV_POPULATE_READ) == 0) return;
    const volatile uint8_t *mapped = address;
    for (size_t offset = 0; offset < size; offset += page) (void)mapped[offset];
}

static int pool_try_placed(vkpool_t *p) {
    size_t size = p->hi - p->lo;
    void *guest = (void *)(uintptr_t)p->lo;
    size_t page = (size_t)getpagesize();
    if (size < 64 * 1024 || size > 64 * 1024 * 1024 || p->lo % page || size % page ||
            p->lo % g_placed_align || size % g_placed_align || !placed_anonymous_range(p->lo, size)) return 0;

    VkBuffer buffer = VK_NULL_HANDLE;
    VkDeviceMemory memory = VK_NULL_HANDLE;
    VkBufferCreateInfo buffer_info = {VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO, NULL, 0, size, POOL_USAGE, VK_SHARING_MODE_EXCLUSIVE};
    if (vkCreateBuffer(V.dev, &buffer_info, NULL, &buffer) != VK_SUCCESS) return 0;
    VkMemoryRequirements req;
    vkGetBufferMemoryRequirements(V.dev, buffer, &req);
    uint32_t type = vk_mem_type(req.memoryTypeBits, VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT |
        VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT, 0);
    if (req.size != size || type == UINT32_MAX) goto fallback;
    VkMemoryAllocateInfo allocation = {VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO, NULL, req.size, type};
    if (vkAllocateMemory(V.dev, &allocation, NULL, &memory) != VK_SUCCESS) goto fallback;
    if (vkBindBufferMemory(V.dev, buffer, memory, 0) != VK_SUCCESS) goto fallback;
    void *staging;
    if (vkMapMemory(V.dev, memory, 0, VK_WHOLE_SIZE, 0, &staging) != VK_SUCCESS) goto fallback;
    VkMemoryUnmapInfoKHR unmap = {VK_STRUCTURE_TYPE_MEMORY_UNMAP_INFO_KHR, NULL, 0, memory};
    void *snapshot = placed_snapshot(guest, size);
    if (snapshot == MAP_FAILED) {
        VKCHK(g_placed_unmap(V.dev, &unmap));
        goto fallback;
    }
    memcpy(staging, snapshot, size);
    VKCHK(g_placed_unmap(V.dev, &unmap));

    VkMemoryMapPlacedInfoEXT place = {VK_STRUCTURE_TYPE_MEMORY_MAP_PLACED_INFO_EXT, NULL, guest};
    VkMemoryMapInfoKHR map = {VK_STRUCTURE_TYPE_MEMORY_MAP_INFO_KHR, &place, VK_MEMORY_MAP_PLACED_BIT_EXT, memory, 0, VK_WHOLE_SIZE};
    void *mapped = NULL;
    VkResult result = g_placed_map(V.dev, &map, &mapped);
    if (result != VK_SUCCESS || mapped != guest) {
        if (result == VK_SUCCESS) VKCHK(g_placed_unmap(V.dev, &unmap));
        static int failures;
        if (failures++ < 4) VKLOG("direct mapping: placed pool refused (%d), using shared backing", result);
        goto restore;
    }
    placed_prefault(guest, size, page);
    if (memcmp(guest, snapshot, size) != 0) {
        VKCHK(g_placed_unmap(V.dev, &unmap));
        static int noted;
        if (!noted++) VKLOG("direct mapping: pool contents changed after placing; using shared backing");
        goto restore;
    }
    munmap(snapshot, size);
    p->buf = buffer;
    p->mem = memory;
    p->zero_copy = p->placed = 1;
    static int placed_count;
    if (placed_count++ < 12) VKLOG("direct mapping: placed Vulkan pool %zu bytes", size);
    return 1;

restore:
    vkDestroyBuffer(V.dev, buffer, NULL);
    vkFreeMemory(V.dev, memory, NULL);
    placed_restore(snapshot, guest, size);
    return 0;

fallback:
    vkDestroyBuffer(V.dev, buffer, NULL);
    if (memory) vkFreeMemory(V.dev, memory, NULL);
    return 0;
}

static void pool_release_placed(const vkpool_t *p) {
    void *guest = (void *)(uintptr_t)p->lo;
    size_t size = p->hi - p->lo;
    mtl_wait(mtl_last_fence(), ~0ull);
    void *snapshot = placed_snapshot(guest, size);
    if (snapshot == MAP_FAILED) die("[vk] could not copy a placed pool before unmapping it");
    VkMemoryUnmapInfoKHR unmap = {VK_STRUCTURE_TYPE_MEMORY_UNMAP_INFO_KHR, NULL, VK_MEMORY_UNMAP_RESERVE_BIT_EXT, p->mem};
    VKCHK(g_placed_unmap(V.dev, &unmap));
    // Some drivers remove their reserved address in vkFreeMemory, so give the address back only afterwards.
    vk_tbuf_drop_pool(p->serial, 1);
    vkDestroyBuffer(V.dev, p->buf, NULL);
    vkFreeMemory(V.dev, p->mem, NULL);
    placed_restore(snapshot, guest, size);
}
