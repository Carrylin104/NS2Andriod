package org.nx2a.library.bridge;

import android.app.ActivityManager;
import android.app.ApplicationExitInfo;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.Binder;
import android.os.ParcelFileDescriptor;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.StandardCopyOption;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONException;
import org.json.JSONObject;
import org.nx2a.common.DriverPackages;
import org.nx2a.common.LaunchOptions;
import org.nx2a.common.RomfsMods;
import org.nx2a.common.RuntimeLog;
import org.nx2a.common.SaveTimeline;

/** Reports the installer's completion marker and required bootstrap files. */
public final class PortStatusProvider extends ContentProvider {
    private static final String LIBRARY = "org.nx2a.library";
    private static final String SHELL = "org.nx2a.shell";
    private static final String READ_STATUS = LIBRARY + ".permission.READ_STATUS";
    private static final String[] OPTIONS = {"docked", "overlay", "rumble", "fps"};
    private static final String BUTTON = "(?:A|B|X|Y|L|R|ZL|ZR|Up|Down|Left|Right|LS|RS|Plus|Minus)";
    private static final String MAPPING = BUTTON + "=(?:" + BUTTON + "|none)";
    private static final String VULKAN_DRIVER = "DM_VK_DRIVER=";

    @Override public boolean onCreate() { return true; }

    @Override public Bundle call(String method, String arg, Bundle expected) {
        if (method.startsWith("shell.")) return callShell(method, expected);
        Context context = getContext();
        context.enforceCallingPermission(READ_STATUS, "Game data status requires the library permission");
        if (!LIBRARY.equals(getCallingPackage())) throw new SecurityException("Game library required");
        if (!"status.v1".equals(method) || expected == null) return null;
        Bundle result = new Bundle();
        try {
            JSONObject identity = readJson(context.getAssets().open("nx2a-library.json"), 4096);
            File files = context.getExternalFilesDir(null);
            if (files == null) files = context.getFilesDir();
            result.putString("status", inspect(files, context.getPackageName(), identity, expected));
        } catch (IOException | JSONException | SecurityException error) {
            result.putString("status", "missing");
        }
        return result;
    }

    private Bundle callShell(String method, Bundle options) {
        if (!SHELL.equals(getCallingPackage())) throw new SecurityException("NX2 game library required");
        Context context = getContext();
        try {
            JSONObject identity = readJson(context.getAssets().open("nx2a-library.json"), 4096);
            enforceShellSigner(context, identity);
            File files = context.getExternalFilesDir(null);
            if (files == null) throw new IOException("Game storage is unavailable");
            Bundle fields = new Bundle();
            for (String key : new String[]{"title_id", "version", "profile_h"}) {
                fields.putString(key, identity.getString(key));
            }
            if (!"ready".equals(inspect(files, context.getPackageName(), identity, fields))) return null;
            if (method.startsWith("shell.mods.")) {
                if (!identity.optBoolean("romfs_mods")) return null;
                return romfsMods(context, method, options);
            }
            if ("shell.game.v1".equals(method)) {
                fields.putBoolean("adjust_fps", identity.optBoolean("adjust_fps"));
                fields.putBoolean("render_scale", identity.optBoolean("render_scale"));
                return fields;
            }
            File settings = new File(files, "settings.txt");
            File launch = new File(files, "env.txt");
            if ("shell.driver.v2".equals(method) && options != null && supportsDrivers(context, identity)) {
                synchronized (this) { selectDriver(context, identity, launch, options); }
                return Bundle.EMPTY;
            }
            if (identity.optBoolean("graphics")) {
                if ("shell.controller.v1".equals(method) && options != null) {
                    String mapping = options.getString("mapping", "");
                    int deadzone = options.getInt("deadzone", 12);
                    if (mapping.length() > 192 || !mapping.matches("(?:" + MAPPING + "(?:," + MAPPING + "){0,15})?")
                            || deadzone < 0 || deadzone > 35) throw new IOException("Invalid controller settings");
                    synchronized (this) {
                        ArrayList<String> environment = entries(launch);
                        boolean changed = replace(environment, "NX2A_PAD_MAP", mapping);
                        changed |= replace(environment, "NX2A_PAD_MERGE", options.getBoolean("merge") ? "1" : "0");
                        changed |= replace(environment, "NX2A_PAD_DEADZONE", Integer.toString(deadzone));
                        if (changed) publish(launch, environment);
                    }
                    return fields;
                }
                if ("shell.diagnose.v1".equals(method)) {
                    fields.putStringArrayList("runtime_log", RuntimeLog.summary(new File(files, "log.txt")));
                    long caller = Binder.clearCallingIdentity();
                    try {
                        ActivityManager manager = context.getSystemService(ActivityManager.class);
                        if (manager != null) for (ApplicationExitInfo exit : manager
                                .getHistoricalProcessExitReasons(context.getPackageName(), 0, 12)) {
                            int reason = exit.getReason();
                            if (reason != ApplicationExitInfo.REASON_CRASH && reason != ApplicationExitInfo.REASON_CRASH_NATIVE
                                    && reason != ApplicationExitInfo.REASON_ANR && reason != ApplicationExitInfo.REASON_INITIALIZATION_FAILURE) continue;
                            fields.putLong("date", exit.getTimestamp());
                            fields.putInt("reason", reason);
                            fields.putInt("status", exit.getStatus());
                            break;
                        }
                    } finally {
                        Binder.restoreCallingIdentity(caller);
                    }
                    return fields;
                }
                java.nio.file.Path saveState = context.getFilesDir().toPath();
                if ("shell.timeline.v1".equals(method)) {
                    ArrayList<Bundle> backups = new ArrayList<>();
                    for (SaveTimeline.Entry entry : SaveTimeline.entries(saveState)) {
                        Bundle row = new Bundle();
                        row.putString("id", entry.id);
                        row.putLong("date", entry.date);
                        row.putLong("size", entry.size);
                        backups.add(row);
                    }
                    fields.putParcelableArrayList("backups", backups);
                    return fields;
                }
                if ("shell.snapshot.v1".equals(method) && options != null) {
                    fields.putBoolean("created", SaveTimeline.snapshot(saveState, options.getBoolean("automatic")));
                    return fields;
                }
                if ("shell.restore.v1".equals(method) && options != null) {
                    if (gameTaskRunning(context)) throw new IOException("Exit the game before restoring a save");
                    SaveTimeline.restore(saveState, options.getString("backup", ""));
                    return fields;
                }
            }
            if ("shell.read.v1".equals(method)) {
                fields.putBoolean("graphics", identity.optBoolean("graphics"));
                fields.putBoolean("fsr1", identity.optBoolean("fsr1"));
                fields.putBoolean("gpu_tuning", identity.optBoolean("gpu_tuning"));
                fields.putBoolean("gpu_placed", identity.optBoolean("gpu_placed"));
                fields.putBoolean("temporal_upscale_supported", identity.optBoolean("temporal_upscale"));
                fields.putBoolean("fps_counter_options_supported", identity.optBoolean("fps_counter_options"));
                fields.putInt("options_version", 2);
                fields.putStringArrayList("options", entries(settings));
                String driver = packagedDriver(context, identity);
                String selectedDriver = "";
                for (String row : entries(launch)) {
                    if (row.startsWith("DM_FPS_TARGET=")) fields.putString("fps_target", row.substring(14).trim());
                    if (row.startsWith("DM_RENDER_SCALE=")) fields.putString("render_scale", row.substring(16).trim());
                    if (row.startsWith(VULKAN_DRIVER)) selectedDriver = row.substring(VULKAN_DRIVER.length()).trim();
                    for (String key : LaunchOptions.EXTRA) {
                        String prefix = LaunchOptions.environmentKey(key) + "=";
                        if (row.startsWith(prefix)) fields.putString(key, row.substring(prefix.length()).trim());
                    }
                }
                fields.putBoolean("vulkan_driver_supported", !driver.isEmpty());
                boolean custom = supportsDrivers(context, identity);
                fields.putBoolean("custom_driver_supported", custom);
                if (custom || !driver.isEmpty()) {
                    String choice = driver.equals(selectedDriver) && !driver.isEmpty() ? "packaged" : "system";
                    if (custom && selectedDriver.startsWith(context.getFilesDir().getPath() + "/vulkan-drivers/")) {
                        String id = new File(selectedDriver).getParentFile().getName();
                        DriverPackages.Entry entry = drivers(context).get(id);
                        if (entry != null && entry.library.getAbsolutePath().equals(selectedDriver)) choice = id;
                    }
                    fields.putString("vulkan_driver", choice);
                }
                return fields;
            }
            if ("shell.compatibility.v1".equals(method) && identity.optBoolean("compatibility_launch")) {
                fields.putBoolean("running", gameTaskRunning(context));
                return fields;
            }
            if ("shell.write.v1".equals(method) && options != null) {
                synchronized (this) {
                    writeOptions(context, identity, settings, launch, options);
                }
                return Bundle.EMPTY;
            }
            return null;
        } catch (IOException | JSONException error) {
            android.util.Log.w("NX2A", "Port settings unavailable", error);
            return null;
        }
    }

    private Bundle romfsMods(Context context, String method, Bundle options) throws IOException {
        RomfsMods mods = new RomfsMods(context.getFilesDir());
        synchronized (this) {
            switch (method) {
                case "shell.mods.read.v1":
                    break;
                case "shell.mods.import.v1":
                    ParcelFileDescriptor archive = options == null ? null : options.getParcelable("archive");
                    if (archive == null) throw new IOException("Mod archive is unavailable");
                    try (InputStream input = new ParcelFileDescriptor.AutoCloseInputStream(archive)) {
                        ensureGameClosed(context);
                        mods.importZip(input, options.getString("name", ""));
                    }
                    break;
                case "shell.mods.enable.v1":
                    ensureGameClosed(context);
                    if (options == null || !options.containsKey("enabled")) throw new IOException("Missing mod setting");
                    mods.setEnabled(options.getBoolean("enabled"));
                    break;
                case "shell.mods.delete.v1":
                    ensureGameClosed(context);
                    mods.delete();
                    break;
                default:
                    return null;
            }
            RomfsMods.State state = mods.info();
            Bundle result = new Bundle();
            if (state != null) {
                result.putString("name", state.name);
                result.putBoolean("enabled", state.enabled);
                result.putLong("bytes", state.bytes);
            }
            return result;
        }
    }

    private static void ensureGameClosed(Context context) throws IOException {
        if (gameTaskRunning(context)) throw new IOException("Exit the game before changing its RomFS mod");
    }

    private static boolean gameTaskRunning(Context context) {
        long caller = Binder.clearCallingIdentity();
        try {
            ActivityManager manager = context.getSystemService(ActivityManager.class);
            if (manager == null) return true;
            for (ActivityManager.AppTask task : manager.getAppTasks()) {
                ActivityManager.RecentTaskInfo info = task.getTaskInfo();
                if (info != null && info.numActivities > 0) return true;
            }
            return false;
        } finally {
            Binder.restoreCallingIdentity(caller);
        }
    }

    private static void enforceShellSigner(Context context, JSONObject identity) {
        try {
            String signer = identity.optString("shell_signer_sha256");
            if (!signer.matches("[0-9a-f]{64}")) throw new SecurityException("This port is not linked to NX2");
            Signature[] signatures = context.getPackageManager().getPackageInfo(
                SHELL, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo.getApkContentsSigners();
            if (signatures.length == 1) {
                byte[] hash = MessageDigest.getInstance("SHA-256").digest(signatures[0].toByteArray());
                StringBuilder actual = new StringBuilder();
                for (byte part : hash) actual.append(Character.forDigit((part >>> 4) & 15, 16))
                    .append(Character.forDigit(part & 15, 16));
                if (signer.contentEquals(actual)) return;
            }
        } catch (PackageManager.NameNotFoundException | NoSuchAlgorithmException unavailable) {
            throw new SecurityException("Cannot verify NX2 game library", unavailable);
        }
        throw new SecurityException("NX2 game library signer did not match");
    }

    private static String packagedDriver(Context context, JSONObject identity) {
        String name = identity.optString("packaged_driver");
        String libraries = context.getApplicationInfo().nativeLibraryDir;
        if (libraries == null || !name.matches("lib[A-Za-z0-9._+-]{1,120}\\.so")) return "";
        File dir = new File(libraries);
        return payload(new File(dir, name)) && payload(new File(dir, "libadrenotools.so")) ? name : "";
    }

    private static boolean supportsDrivers(Context context, JSONObject identity) {
        String libraries = context.getApplicationInfo().nativeLibraryDir;
        return identity.optBoolean("custom_driver") && libraries != null
            && payload(new File(libraries, "libadrenotools.so"));
    }

    private static DriverPackages drivers(Context context) {
        return new DriverPackages(context.getFilesDir(), android.os.Build.VERSION.SDK_INT);
    }

    private static void selectDriver(Context context, JSONObject identity, File launch, Bundle choice) throws IOException {
        String selected = choice.getString("selection", "");
        String value;
        if ("system".equals(selected)) value = "";
        else if ("packaged".equals(selected)) {
            value = packagedDriver(context, identity);
            if (value.isEmpty()) throw new IOException("No packaged driver");
        } else {
            if (!selected.matches("[a-f0-9]{64}")) throw new IOException("Invalid driver package ID");
            DriverPackages packs = drivers(context);
            DriverPackages.Entry driver = packs.get(selected);
            ParcelFileDescriptor archive = choice.getParcelable("archive");
            if (archive != null) try (InputStream input = new ParcelFileDescriptor.AutoCloseInputStream(archive)) {
                if (driver == null) driver = packs.install(input, selected);
            }
            if (driver == null) throw new IOException("The Vulkan driver package is missing");
            value = driver.library.getAbsolutePath();
        }
        ArrayList<String> environment = entries(launch);
        if (replace(environment, "DM_VK_DRIVER", value)) publish(launch, environment);
    }

    private static void writeOptions(Context context, JSONObject identity, File settings, File launch, Bundle choice)
            throws IOException {
        ArrayList<String> display = entries(settings);
        boolean changeSettings = false;
        for (String key : OPTIONS) {
            if (!choice.containsKey(key)) continue;
            String value = choice.getString(key, "");
            if (!value.matches(key.equals("docked") ? "[01]?" : "[01]")) throw new IOException("Invalid setting");
            changeSettings |= replace(display, key, value);
        }
        if (identity.optBoolean("graphics")) {
            for (String key : new String[]{"aspect", "sr", "sharpness", "fxaa", "framegen"}) {
                if (!choice.containsKey(key)) continue;
                String allowed = key.equals("aspect") || (key.equals("sr") && identity.optBoolean("fsr1")) ? "[012]"
                    : key.equals("sharpness") ? "0|25|50|75|100" : "[01]";
                String value = choice.getString(key, "");
                if (!value.matches(allowed)) throw new IOException("Invalid graphics setting");
                changeSettings |= replace(display, key, value);
            }
        }
        if (identity.optBoolean("fps_counter_options")) {
            for (String key : new String[]{"fps_rows", "fps_pos", "fps_size"}) {
                if (!choice.containsKey(key)) continue;
                String value = choice.getString(key, "");
                String allowed = key.equals("fps_rows") ? "[0-9]|[12][0-9]|3[01]" : "[0-3]";
                if (!value.matches(allowed)) throw new IOException("Invalid frame counter option");
                changeSettings |= replace(display, key, value);
            }
        }
        ArrayList<String> environment = entries(launch);
        boolean changeEnvironment = false;
        if (identity.optBoolean("adjust_fps") && choice.containsKey("fps_target")) {
            String fps = choice.getString("fps_target", "");
            LaunchOptions.validate("fps_target", fps);
            changeEnvironment |= replace(environment, "DM_FPS_TARGET", fps);
        }
        if (identity.optBoolean("render_scale") && choice.containsKey("render_scale")) {
            String scale = choice.getString("render_scale", "");
            LaunchOptions.validate("render_scale", scale);
            changeEnvironment |= replace(environment, "DM_RENDER_SCALE", scale);
        }
        if (choice.containsKey("vulkan_driver")) {
            String driver = packagedDriver(context, identity);
            String selected = choice.getString("vulkan_driver", "");
            if (driver.isEmpty() || !("system".equals(selected) || "packaged".equals(selected)))
                throw new IOException("Invalid Vulkan driver");
            changeEnvironment |= replace(environment, "DM_VK_DRIVER", "packaged".equals(selected) ? driver : "");
        }
        if (identity.optBoolean("graphics")) for (String key : LaunchOptions.EXTRA) {
            if (!choice.containsKey(key)) continue;
            if (key.equals("temporal_upscale") && !identity.optBoolean("temporal_upscale"))
                throw new IOException("Temporal upscaling is unavailable for this game build");
            String value = choice.getString(key, "");
            LaunchOptions.validate(key, value);
            changeEnvironment |= replace(environment, LaunchOptions.environmentKey(key), value);
        }
        if (changeEnvironment) publish(launch, environment);
        if (changeSettings) publish(settings, display);
    }

    private static boolean replace(List<String> rows, String key, String value) {
        String line = key + "=" + value;
        int count = 0;
        boolean same = false;
        for (String row : rows) if (row.startsWith(key + "=")) {
            count++;
            same = line.equals(row);
        }
        if (count == 0 && value.isEmpty() || count == 1 && same && !value.isEmpty()) return false;
        boolean changed = rows.removeIf(row -> row.startsWith(key + "="));
        if (!value.isEmpty()) rows.add(line);
        return changed || !value.isEmpty();
    }

    private static ArrayList<String> entries(File file) throws IOException {
        if (!file.exists()) return new ArrayList<>();
        if (file.length() > 128 * 1024) throw new IOException("Oversized settings file");
        try {
            return new ArrayList<>(Files.readAllLines(file.toPath(), StandardCharsets.UTF_8));
        } catch (NoSuchFileException error) {
            return new ArrayList<>();
        }
    }

    private static void publish(File file, List<String> rows) throws IOException {
        File stage = File.createTempFile("settings-", ".tmp", file.getParentFile());
        try {
            Files.write(stage.toPath(), rows, StandardCharsets.UTF_8);
            Files.move(stage.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(stage.toPath());
        }
    }

    private static String inspect(File files, String packageName, JSONObject identity, Bundle expected)
            throws IOException, JSONException {
        if (identity.optInt("schema") != 1 || !packageName.equals(identity.optString("package"))) {
            return "incompatible";
        }
        for (String field : new String[] {"title_id", "version", "profile_h"}) {
            String value = expected.getString(field, "");
            if (value.isEmpty() || !value.equals(identity.optString(field))) return "incompatible";
        }
        File marker = new File(files, "nx2a-data.json");
        if (!payload(marker) || marker.length() > 64 * 1024) return "missing";
        JSONObject manifest = readJson(new FileInputStream(marker), 64 * 1024);
        for (String field : new String[] {"package", "title_id", "version", "profile_h"}) {
            if (!identity.getString(field).equals(manifest.optString(field))) return "incompatible";
        }
        File env = new File(files, "env.txt");
        if (!payload(env) || env.length() > 128 * 1024 || !payload(new File(files, "mods/main.patched.bin"))) {
            return "missing";
        }
        if (identity.getBoolean("shaders") && !payload(new File(files, "shaders.dmsv"))) return "missing";
        JSONObject parts = manifest.optJSONObject("parts");
        JSONObject romfs = parts == null ? null : parts.optJSONObject("RomFS");
        if (romfs != null && romfs.optInt("files") > 0) {
            File directory = new File(files, "RomFS");
            try (BufferedReader reader = read(env)) {
                for (String line; (line = reader.readLine()) != null; ) {
                    if (line.startsWith("DM_ROMFS=")) directory = new File(line.substring(9).trim());
                }
            }
            String[] contents = directory.isAbsolute() && directory.canRead() ? directory.list() : null;
            if (contents == null || contents.length == 0) return "missing";
        }
        return "ready";
    }

    private static BufferedReader read(File path) throws IOException {
        return new BufferedReader(new InputStreamReader(new FileInputStream(path), StandardCharsets.UTF_8));
    }

    private static JSONObject readJson(InputStream input, int limit) throws IOException, JSONException {
        StringBuilder json = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8))) {
            char[] buffer = new char[1024];
            for (int count; (count = reader.read(buffer)) != -1; ) {
                if (json.length() + count > limit) throw new IOException("Oversized game marker");
                json.append(buffer, 0, count);
            }
        }
        return new JSONObject(json.toString());
    }

    private static boolean payload(File path) {
        return path.isFile() && path.canRead() && path.length() > 0;
    }

    @Override public Cursor query(Uri uri, String[] cols, String filter, String[] args, String order) {
        throw new UnsupportedOperationException();
    }
    @Override public String getType(Uri uri) { return null; }
    @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri uri, String filter, String[] args) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri, ContentValues values, String filter, String[] args) {
        throw new UnsupportedOperationException();
    }
}
