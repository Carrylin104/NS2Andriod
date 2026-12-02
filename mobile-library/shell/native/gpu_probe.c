#include <dlfcn.h>
#include <jni.h>
#include <stdio.h>
#define VK_NO_PROTOTYPES
#include <vulkan/vulkan.h>

JNIEXPORT jobjectArray JNICALL Java_org_nx2a_shell_DeviceGraphics_probe(JNIEnv *env, jclass type) {
    (void)type;
    void *library = dlopen("libvulkan.so", RTLD_LOCAL | RTLD_NOW);
    if (!library) return NULL;
    PFN_vkGetInstanceProcAddr get_proc = (PFN_vkGetInstanceProcAddr)dlsym(library, "vkGetInstanceProcAddr");
    PFN_vkCreateInstance create = get_proc ? (PFN_vkCreateInstance)get_proc(NULL, "vkCreateInstance") : NULL;
    VkInstanceCreateInfo info = { .sType = VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO };
    VkInstance instance;
    jobjectArray result = NULL;
    if (!create || create(&info, NULL, &instance) != VK_SUCCESS) goto unload;

    PFN_vkDestroyInstance destroy = (PFN_vkDestroyInstance)get_proc(instance, "vkDestroyInstance");
    PFN_vkEnumeratePhysicalDevices enumerate =
        (PFN_vkEnumeratePhysicalDevices)get_proc(instance, "vkEnumeratePhysicalDevices");
    PFN_vkGetPhysicalDeviceProperties properties =
        (PFN_vkGetPhysicalDeviceProperties)get_proc(instance, "vkGetPhysicalDeviceProperties");
    PFN_vkGetPhysicalDeviceFeatures features =
        (PFN_vkGetPhysicalDeviceFeatures)get_proc(instance, "vkGetPhysicalDeviceFeatures");
    if (enumerate && properties && features) {
        uint32_t count = 1;
        VkPhysicalDevice gpu;
        VkResult status = enumerate(instance, &count, &gpu);
        if ((status == VK_SUCCESS || status == VK_INCOMPLETE) && count == 1) {
            VkPhysicalDeviceProperties prop;
            VkPhysicalDeviceFeatures flags;
            properties(gpu, &prop);
            features(gpu, &flags);
            char version[48];
            snprintf(version, sizeof version, "%u.%u.%u", VK_API_VERSION_MAJOR(prop.apiVersion),
                     VK_API_VERSION_MINOR(prop.apiVersion), VK_API_VERSION_PATCH(prop.apiVersion));
            jclass string = (*env)->FindClass(env, "java/lang/String");
            if (string) result = (*env)->NewObjectArray(env, 3, string, NULL);
            const char *values[] = {prop.deviceName, version, flags.textureCompressionBC ? "1" : "0"};
            for (int i = 0; result && i < 3; i++) {
                jstring value = (*env)->NewStringUTF(env, values[i]);
                if (!value) break;
                (*env)->SetObjectArrayElement(env, result, i, value);
                (*env)->DeleteLocalRef(env, value);
            }
        }
    }
    if (destroy) destroy(instance, NULL);
unload:
    dlclose(library);
    return result;
}
