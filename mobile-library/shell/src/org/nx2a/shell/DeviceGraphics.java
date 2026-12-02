package org.nx2a.shell;

final class DeviceGraphics {
    private static final DeviceGraphics UNAVAILABLE = new DeviceGraphics("", "", false);
    final String gpu;
    final String vulkan;
    final boolean bc;
    private static DeviceGraphics result;

    private DeviceGraphics(String gpu, String vulkan, boolean bc) {
        this.gpu = gpu;
        this.vulkan = vulkan;
        this.bc = bc;
    }

    static synchronized DeviceGraphics inspect() {
        if (result == null) {
            result = UNAVAILABLE;
            try {
                System.loadLibrary("nx2ahot");
                String[] values = probe();
                if (values != null && values[0] != null && values[1] != null && values[2] != null)
                    result = new DeviceGraphics(values[0], values[1], "1".equals(values[2]));
            } catch (LinkageError error) {
                android.util.Log.w("NX2A", "Vulkan device probe unavailable", error);
            }
        }
        return result;
    }

    int status() {
        return this == UNAVAILABLE ? R.string.device_graphics_unavailable
            : bc ? R.string.device_graphics_bc : R.string.device_graphics_no_bc;
    }

    private static native String[] probe();
}
