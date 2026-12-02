package org.nx2a.common;

import java.io.IOException;

/** Validated values shared by in-app games and standalone ports. */
public final class LaunchOptions {
    public static final String[] EXTRA = {"language", "async_replay", "dynamic_resolution", "gpu_timing", "gpu_memory",
        "temporal_upscale"};
    public static final String[] LANGUAGES = {"", "system", "en-US", "ja-JP", "fr-FR", "de-DE", "es-ES", "it-IT", "ru-RU", "ko-KR", "zh-CN", "zh-TW"};
    public static final String[] FRAME_RATES = {"0", "30", "60"};
    public static final String[] SCALES = {"1.0", "0.85", "0.75", "0.67", "0.6", "0.5"};
    public static final String[] ASYNC = {"", "0", "1"};
    public static final String[] DYNAMIC = {"", "0", "low", "medium", "high"};
    public static final String[] GPU_TIMINGS = {"", "segment", "submission"};
    public static final String[] GPU_MEMORY_MODES = {"", "prefer", "copy"};
    public static final String[] GPU_PLACED_MODES = {"", "prefer", "placed", "copy"};
    public static final String[] TEMPORAL_UPSCALERS = {"off", "sgsr2", "fsr31"};

    private LaunchOptions() {}

    public static String environmentKey(String key) {
        switch (key) {
            case "language": return "DM_LANG";
            case "async_replay": return "DM_NVN_ASYNC";
            case "dynamic_resolution": return "DM_DYN_SCALE";
            case "gpu_timing": return "DM_NVN_GPU_TS";
            case "gpu_memory": return "DM_VK_ALIAS";
            case "temporal_upscale": return "DM_VK_TEMPORAL";
            default: throw new IllegalArgumentException(key);
        }
    }

    public static void validate(String key, String value) throws IOException {
        String[] allowed;
        switch (key) {
            case "language": allowed = LANGUAGES; break;
            case "async_replay": allowed = ASYNC; break;
            case "dynamic_resolution": allowed = DYNAMIC; break;
            case "gpu_timing": allowed = GPU_TIMINGS; break;
            case "gpu_memory": allowed = GPU_PLACED_MODES; break;
            case "temporal_upscale": allowed = TEMPORAL_UPSCALERS; break;
            case "fps_target": allowed = FRAME_RATES; break;
            case "render_scale": allowed = SCALES; break;
            default: throw new IOException("Unknown launch option: " + key);
        }
        for (String item : allowed) if (item.equals(value)) return;
        throw new IOException("Invalid launch option: " + key);
    }
}
