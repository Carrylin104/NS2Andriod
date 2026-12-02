#include <android/log.h>
#include <android/native_activity.h>
#include <dlfcn.h>
#include <stdlib.h>

/* Java verifies the signed private module before NativeActivity calls this entry. */
__attribute__((visibility("default")))
void ANativeActivity_onCreate(ANativeActivity *act, void *saved, size_t saved_size) {
    const char *path = getenv("NX2A_HOT_HOST");
    void *module = path ? dlopen(path, RTLD_NOW | RTLD_LOCAL) : NULL;
    ANativeActivity_createFunc *create = module ?
        (ANativeActivity_createFunc *)dlsym(module, "ANativeActivity_onCreate") : NULL;
    if (!create) {
        const char *error = dlerror();
        __android_log_print(ANDROID_LOG_ERROR, "NX2A", "Cannot load signed game module: %s",
                            error ? error : "no module");
        /* The process owns the module until it exits, including native callback threads. */
        abort();
    }
    create(act, saved, saved_size);
}
