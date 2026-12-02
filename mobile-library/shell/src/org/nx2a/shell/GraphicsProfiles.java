package org.nx2a.shell;

import android.os.Bundle;
import java.io.IOException;
import java.util.List;
import org.json.JSONException;
import org.json.JSONObject;
import org.nx2a.common.LaunchOptions;

final class GraphicsProfiles {
    static final int[] SLOTS = {R.string.profile_slot_a, R.string.profile_slot_b, R.string.profile_slot_c};
    static final String[] DISPLAY = {"aspect", "sr", "sharpness", "fxaa", "framegen"};
    static final String[] ENVIRONMENT = {"render_scale", "fps_target", "temporal_upscale", "dynamic_resolution",
        "async_replay", "gpu_memory", "gpu_timing"};

    static Bundle capture(List<String> settings, Bundle installed, boolean graphics, boolean scalable, boolean limit) {
        Bundle result = new Bundle();
        if (graphics) for (String key : DISPLAY) {
            result.putString(key, LibraryPreferences.option(settings, key, "0"));
        }
        if (scalable) result.putString("render_scale", installed.getString("render_scale", "1.0"));
        if (limit) result.putString("fps_target", installed.getString("fps_target", installed.getInt("options_version") >= 2 ? "0" : "60"));
        if (installed != null && installed.getInt("options_version") >= 2) {
            if (scalable) result.putString("dynamic_resolution", installed.getString("dynamic_resolution", ""));
            if (graphics) result.putString("async_replay", installed.getString("async_replay", ""));
            if (installed.getBoolean("temporal_upscale_supported")) {
                result.putString("temporal_upscale", installed.getString("temporal_upscale", "off"));
            }
            if (installed.getBoolean("gpu_tuning")) {
                result.putString("gpu_memory", installed.getString("gpu_memory", ""));
                result.putString("gpu_timing", installed.getString("gpu_timing", ""));
            }
        }
        for (String key : List.copyOf(result.keySet())) {
            if (!valid(key, result.getString(key))) result.remove(key);
        }
        return result;
    }

    static String encode(Bundle settings) {
        JSONObject object = new JSONObject();
        for (String key : settings.keySet()) {
            try { object.put(key, settings.getString(key)); }
            catch (JSONException impossible) { throw new IllegalArgumentException(impossible); }
        }
        return object.toString();
    }

    static Bundle decode(String source) throws IOException {
        Bundle settings = new Bundle();
        try {
            JSONObject object = new JSONObject(source);
            for (java.util.Iterator<String> keys = object.keys(); keys.hasNext();) {
                String key = keys.next();
                Object value = object.get(key);
                if (!(value instanceof String) || !valid(key, (String)value)) throw new IOException("Invalid graphics profile");
                settings.putString(key, (String)value);
            }
        } catch (JSONException error) { throw new IOException("Invalid graphics profile", error); }
        return settings;
    }

    static boolean valid(String key, String value) {
        switch (key) {
            case "aspect": case "sr": return value.matches("[012]");
            case "sharpness": return value.matches("0|25|50|75|100");
            case "fxaa": case "framegen": return value.matches("[01]");
            default:
                if (!List.of(ENVIRONMENT).contains(key)) return false;
                try { LaunchOptions.validate(key, value); return true; }
                catch (IOException error) { return false; }
        }
    }

    static Bundle compatible(Bundle saved, Bundle current, Bundle installed) {
        Bundle apply = new Bundle();
        for (String key : saved.keySet()) {
            if (!current.containsKey(key)) continue;
            String value = saved.getString(key);
            if ("sr".equals(key) && "2".equals(value) && installed != null && !installed.getBoolean("fsr1")) continue;
            if ("gpu_memory".equals(key) && "placed".equals(value) && installed != null && !installed.getBoolean("gpu_placed")) continue;
            if (installed != null && installed.getInt("options_version") < 2 &&
                    ("fps_target".equals(key) && "0".equals(value) || "render_scale".equals(key)
                    && !List.of("1.0", "0.85", "0.75").contains(value))) continue;
            apply.putString(key, value);
        }
        return apply;
    }
}
