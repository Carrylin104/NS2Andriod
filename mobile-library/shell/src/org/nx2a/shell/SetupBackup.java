package org.nx2a.shell;

import android.content.SharedPreferences;
import android.os.Bundle;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.nx2a.common.LaunchOptions;

final class SetupBackup {
    private static final int LIMIT = 1024 * 1024;
    private static final String[] GLOBAL = {"launcher_dark", LauncherEffects.SOUNDS, LauncherEffects.REDUCED_MOTION,
        LauncherEffects.OPENING, LauncherEffects.NINTENDO_BUTTONS, LauncherEffects.FOLLOW_TOUCH,
        GameActivity.DEFAULT_FPS, GameActivity.MIX_AUDIO};
    private final ShellActivity activity;
    private final RuntimeStore store;

    SetupBackup(ShellActivity activity, RuntimeStore store) { this.activity = activity; this.store = store; }

    byte[] exportSetup(List<RuntimeStore.Game> games) throws IOException, JSONException {
        JSONObject settings = new JSONObject(), catalog = new JSONObject(), controllers = new JSONObject(), titles = new JSONObject();
        for (Map.Entry<String, ?> row : LauncherEffects.preferences(activity).getAll().entrySet()) {
            if (allowedGlobalKey(row.getKey())) { validateGlobal(row.getKey(), row.getValue()); settings.put(row.getKey(), row.getValue()); }
        }
        for (Map.Entry<String, ?> row : activity.getSharedPreferences("catalog", 0).getAll().entrySet()) {
            if (allowedCatalogKey(row.getKey())) { validateCatalog(row.getKey(), row.getValue()); catalog.put(row.getKey(), row.getValue()); }
        }
        addMap(controllers, "pad-map.txt");
        for (int i = 1; i <= 3; i++) addMap(controllers, "pad-profile-" + i + ".txt");
        File[] states = new File(store.root, "state").listFiles(file -> file.isDirectory() && file.getName().matches("[0-9A-F]{16}"));
        if (states != null) for (File file : states) addMap(controllers, "state/" + file.getName() + "/pad-map.txt");
        for (RuntimeStore.Game game : games) {
            Bundle options = activity.readPortableGameSettings(game);
            if (!options.isEmpty()) titles.put(game.title, new JSONObject(GraphicsProfiles.encode(options)));
        }
        JSONObject backup = new JSONObject().put("format", "ns2andriod-setup").put("version", 1)
            .put("launcher", settings).put("catalog", catalog).put("controllers", controllers).put("games", titles);
        byte[] bytes = backup.toString(2).getBytes(StandardCharsets.UTF_8);
        if (bytes.length > LIMIT) throw new IOException("Backup exceeds the size limit");
        return bytes;
    }

    private void addMap(JSONObject controller, String path) throws IOException, JSONException {
        File file = new File(store.root, path);
        if (!file.isFile()) return;
        if (file.length() > 8192) throw new IOException("Controller map exceeds the size limit");
        controller.put(path, PadMapping.validatedBackup(RuntimeStore.utf8(Files.readAllBytes(file.toPath()))));
    }

    static JSONObject read(InputStream stream) throws IOException, JSONException {
        JSONObject backup = new JSONObject(RuntimeStore.utf8(RuntimeStore.read(stream, LIMIT)));
        if (!"ns2andriod-setup".equals(backup.getString("format")) || backup.getInt("version") != 1) throw new IOException("Unknown backup format");
        JSONObject launcher = backup.getJSONObject("launcher"), catalog = backup.getJSONObject("catalog");
        JSONObject controllers = backup.getJSONObject("controllers"), games = backup.getJSONObject("games");
        for (Iterator<String> it = launcher.keys(); it.hasNext();) { String key = it.next(); validateGlobal(key, launcher.get(key)); }
        for (Iterator<String> it = catalog.keys(); it.hasNext();) { String key = it.next(); validateCatalog(key, catalog.get(key)); }
        for (Iterator<String> it = controllers.keys(); it.hasNext();) {
            String path = it.next();
            if (!path.matches("pad-map\\.txt|pad-profile-[1-3]\\.txt|state/[0-9A-F]{16}/pad-map\\.txt")) throw new IOException("Invalid map path");
            PadMapping.validatedBackup(controllers.getString(path));
        }
        for (Iterator<String> it = games.keys(); it.hasNext();) {
            String title = it.next();
            if (!title.matches("[0-9A-F]{16}")) throw new IOException("Invalid title identifier");
            gameOptions(games.getJSONObject(title));
        }
        return backup;
    }

    int restore(JSONObject backup, List<RuntimeStore.Game> available) throws IOException, JSONException {
        JSONObject controllers = backup.getJSONObject("controllers"), games = backup.getJSONObject("games");
        for (Iterator<String> it = controllers.keys(); it.hasNext();) {
            String path = it.next();
            RuntimeStore.writeAtomically(new File(store.root, path), PadMapping.validatedBackup(controllers.getString(path)).getBytes(StandardCharsets.UTF_8));
        }
        putPreferences(LauncherEffects.preferences(activity), backup.getJSONObject("launcher"));
        putPreferences(activity.getSharedPreferences("catalog", 0), backup.getJSONObject("catalog"));
        int skipped = games.length();
        for (RuntimeStore.Game game : available) {
            JSONObject options = games.optJSONObject(game.title);
            if (options == null) continue;
            try { if (activity.restorePortableGameSettings(game, gameOptions(options))) skipped--; }
            catch (IOException | RuntimeException unavailable) { android.util.Log.w("NX2A", "Could not restore settings for " + game.title, unavailable); }
        }
        return skipped;
    }

    private static void putPreferences(SharedPreferences prefs, JSONObject values) throws JSONException {
        SharedPreferences.Editor editor = prefs.edit();
        for (Iterator<String> keys = values.keys(); keys.hasNext();) {
            String key = keys.next();
            Object value = values.get(key);
            if (value instanceof Boolean) editor.putBoolean(key, (Boolean)value);
            else if (value instanceof Integer) editor.putInt(key, (Integer)value);
            else editor.putString(key, (String)value);
        }
        editor.apply();
    }

    private static boolean allowedGlobalKey(String key) {
        return List.of(GLOBAL).contains(key) || key.matches("launcher_theme|launcher_orientation|interface_volume|touch_size|touch_stick|autobackup_[0-9A-F]{16}|graphics_slot_[0-9A-F]{16}_[0-2](_name)?");
    }

    private static void validateGlobal(String key, Object value) throws IOException {
        if (!allowedGlobalKey(key)) throw new IOException("Unknown launcher option");
        if (key.startsWith("graphics_slot_")) {
            if (!(value instanceof String)) throw new IOException("Invalid graphics profile");
            String text = (String)value;
            if (!key.endsWith("_name")) GraphicsProfiles.decode(text);
            else if (text.length() > 40 || text.trim().isEmpty() || text.matches("(?s).*\\p{Cntrl}.*")) throw new IOException("Invalid profile name");
        } else if (List.of(GLOBAL).contains(key) || key.startsWith("autobackup_")) {
            if (!(value instanceof Boolean)) throw new IOException("Invalid launcher switch");
        } else {
            int max = key.equals(LauncherEffects.VOLUME) ? 100 : 2;
            if (!(value instanceof Integer) || (Integer)value < 0 || (Integer)value > max) throw new IOException("Invalid launcher choice");
        }
    }

    private static boolean allowedCatalogKey(String key) {
        return key.equals(LibraryFilterPresets.KEY)
            || key.matches("(favorite|pinned|unlisted|progress)_[0-9A-F]{16}|order|collections");
    }

    private static void validateCatalog(String key, Object value) throws IOException, JSONException {
        if (!allowedCatalogKey(key)) throw new IOException("Unknown catalog option");
        if (key.equals("order")) {
            if (!(value instanceof Integer) || (Integer)value < 0 || (Integer)value > 1) throw new IOException("Unknown catalog sort");
        } else if (key.startsWith("progress_")) {
            if (!(value instanceof Integer) || (Integer)value < 1 || (Integer)value > 4) throw new IOException("Invalid game progress");
        } else if (key.equals(LibraryFilterPresets.KEY)) {
            if (!(value instanceof String)) throw new IOException("Invalid filter presets");
            LibraryFilterPresets.decode((String)value);
        } else if (key.equals("collections")) {
            if (!(value instanceof String)) throw new IOException("Invalid collections");
            JSONObject groups = new JSONObject((String)value);
            if (groups.length() > 50) throw new IOException("Too many collections");
            for (Iterator<String> names = groups.keys(); names.hasNext();) {
                String name = names.next();
                if (name.trim().isEmpty() || name.length() > 40 || name.matches("(?s).*\\p{Cntrl}.*")) throw new IOException("Invalid collection name");
                JSONArray members = groups.getJSONArray(name);
                Set<String> seen = new LinkedHashSet<>();
                for (int i = 0; i < members.length(); i++) {
                    String id = members.getString(i);
                    if (!id.matches("[0-9A-F]{16}|nup_[0-9a-f]{64}") || !seen.add(id)) throw new IOException("Invalid collection member");
                }
            }
        } else if (!(value instanceof Boolean)) throw new IOException("Invalid catalog switch");
    }

    private static Bundle gameOptions(JSONObject object) throws IOException, JSONException {
        Bundle result = new Bundle();
        for (Iterator<String> keys = object.keys(); keys.hasNext();) {
            String key = keys.next(), value = object.getString(key);
            if ("language".equals(key)) LaunchOptions.validate(key, value);
            else if (!GraphicsProfiles.valid(key, value) && !(key.equals("docked") && value.matches("[01]?")
                || List.of("overlay", "rumble", "fps").contains(key) && value.matches("[01]"))) throw new IOException("Invalid game option");
            result.putString(key, value);
        }
        return result;
    }
}
