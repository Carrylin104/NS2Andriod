package org.nx2a.shell;

import android.content.Context;
import android.content.pm.PackageManager;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

final class RuntimeStore {
    private static final int MAX_MANIFEST = 16 * 1024 * 1024;
    private static final int MAX_FILES = 50000;
    private static final long MAX_BYTES = 64L * 1024 * 1024 * 1024;
    private static final long RESERVE = 64L * 1024 * 1024;

    static final class Failure extends IOException {
        final int message;
        Failure(int message) { this.message = message; }
    }

    static final class Game {
        final String title, name, version, activity, hash, artifactsHash, gameVersion, buildId, hostHash;
        final InstalledPorts.Port port;
        File module;
        final boolean vulkan, bcRequired, fpsCounterOptions;
        final long dataBytes;
        final long cheatStart, cheatEnd;
        Game(JSONObject record) throws JSONException {
            port = null;
            checkAbi(record);
            title = id(record.getString("title_id"), "[0-9A-F]{16}");
            name = record.getString("name");
            version = record.getString("display");
            activity = id(record.getString("activity"), "(?:Port[0-9]{1,2}|HotPort)");
            hostHash = record.has("host_sha256") ? id(record.getString("host_sha256"), "[0-9a-f]{64}") : "";
            hash = id(record.getString("manifest_sha256"), "[0-9a-f]{64}");
            artifactsHash = record.has("artifacts_sha256") ? id(record.getString("artifacts_sha256"), "[0-9a-f]{64}") : "";
            gameVersion = record.optString("game_version");
            JSONObject modules = record.optJSONObject("module_build_ids");
            buildId = modules == null ? "" : modules.optString("main");
            JSONArray cheatRange = record.optJSONArray("cheat_data_range");
            cheatStart = cheatRange == null ? 0 : cheatRange.optLong(0);
            cheatEnd = cheatRange == null ? 0 : cheatRange.optLong(1);
            dataBytes = record.optLong("data_bytes");
            JSONArray gpu = record.getJSONArray("gpu_features");
            Set<String> requirements = new HashSet<>();
            for (int i = 0; i < gpu.length(); i++) {
                String feature = gpu.getString(i);
                if ((!feature.equals("vulkan") && !feature.equals("bcn")) || !requirements.add(feature)) {
                    throw new JSONException("Unsupported GPU requirements");
                }
            }
            vulkan = requirements.contains("vulkan");
            bcRequired = requirements.contains("bcn");
            fpsCounterOptions = vulkan && record.optBoolean("fps_counter_options");
        }

        Game(InstalledPorts.Port port) {
            this.port = port;
            title = port.title;
            name = port.name;
            version = port.version;
            activity = hash = artifactsHash = gameVersion = buildId = hostHash = "";
            vulkan = bcRequired = fpsCounterOptions = false;
            dataBytes = cheatStart = cheatEnd = 0;
        }
    }

    final Context context;
    final File root;
    final Map<String, Game> games = new LinkedHashMap<>();
    Map<String, Game> installed = java.util.Collections.emptyMap();
    private final Map<String, File> compatible = new ConcurrentHashMap<>();

    RuntimeStore(Context context, File files) throws IOException, JSONException {
        this.context = context;
        root = new File(files, "runtime");
        try (InputStream asset = context.getAssets().open("runtime.json")) {
            JSONObject registry = new JSONObject(utf8(read(asset, 256 * 1024)));
            checkAbi(registry);
            JSONArray entries = registry.getJSONArray("games");
            for (int i = 0; i < entries.length(); i++) {
                Game game = new Game(entries.getJSONObject(i));
                if (games.put(game.title, game) != null) throw new JSONException("Repeated title");
            }
        }
        games.putAll(HotModules.installed(this));
    }

    private static void checkAbi(JSONObject obj) throws JSONException {
        if (obj.getInt("schema_version") != 1 || obj.getInt("host_abi_version") != 1
                || obj.getInt("shader_abi_version") != 2 || !"android-arm64".equals(obj.getString("target"))
                || !"nx2a-patched-v1".equals(obj.getString("module_format"))) {
            throw new JSONException("Unsupported runtime ABI");
        }
    }

    private static String id(String value, String pattern) throws JSONException {
        if (!value.matches(pattern)) throw new JSONException("Invalid registry identifier");
        return value;
    }

    boolean canRun(Game game) {
        return playbackBlock(game) == 0;
    }

    int playbackBlock(Game game) {
        if (game.vulkan && !context.getPackageManager().hasSystemFeature(PackageManager.FEATURE_VULKAN_HARDWARE_LEVEL)) {
            return R.string.no_vulkan;
        }
        return game.bcRequired && !DeviceGraphics.inspect().bc ? R.string.gpu_bc_required : 0;
    }

    File data(Game game) {
        File parent = gameDirectory(game);
        File current = new File(parent, game.hash);
        if (published(game, current) || game.artifactsHash.isEmpty()) return current;
        File prior = compatible.get(game.hash);
        if (prior != null && published(game, prior)) return prior;
        File[] candidates = parent.listFiles(file -> file.getName().matches("[0-9a-f]{64}"));
        if (candidates == null) return current;
        for (File candidate : candidates) {
            if (candidate.equals(current) || !published(game, candidate)) continue;
            try (InputStream marker = Files.newInputStream(new File(candidate, ".ready").toPath())) {
                byte[] manifest = read(marker, MAX_MANIFEST);
                if (!candidate.getName().equals(hex(digest().digest(manifest)))) continue;
                if (compatible(game, new JSONObject(utf8(manifest)))) {
                    compatible.put(game.hash, candidate);
                    return candidate;
                }
            } catch (IOException | JSONException ignored) {
                // An incomplete or incompatible import remains available to its original host.
            }
        }
        return current;
    }

    private File gameDirectory(Game game) {
        return new File(new File(root, "games"), game.title);
    }

    private File removedDirectory(Game game) {
        File directory = gameDirectory(game);
        return new File(directory.getParentFile(), ".removed-" + game.title);
    }

    boolean hidden(Game game) {
        return game.port == null && removedDirectory(game).isDirectory() && !ready(game);
    }

    List<Game> visibleGames() {
        Map<String, Game> visible = new LinkedHashMap<>(installed);
        for (Game game : games.values()) if (!hidden(game) && (ready(game) || !visible.containsKey(game.title))) {
            visible.put(game.title, game);
        }
        return new java.util.ArrayList<>(visible.values());
    }

    Game find(String title) {
        Game game = games.get(title);
        if (game != null && !hidden(game) && ready(game)) return game;
        return installed.getOrDefault(title, game);
    }

    void removeGameData(Game game) throws IOException {
        synchronized (RuntimeStore.class) {
            File directory = gameDirectory(game);
            File removed = removedDirectory(game);
            if (directory.exists()) {
                clearRemovedData(removed);
                Files.deleteIfExists(removed.toPath());
                // The rename hides every installed version even if cleaning up the files is interrupted.
                Files.move(directory.toPath(), removed.toPath(), StandardCopyOption.ATOMIC_MOVE);
            } else {
                mkdir(removed);
            }
            compatible.remove(game.hash);
            clearRemovedData(removed);
        }
    }

    void finishRemovals() {
        synchronized (RuntimeStore.class) {
            File[] removed = new File(root, "games").listFiles(file -> file.getName().matches("\\.removed-[0-9A-F]{16}"));
            if (removed == null) return;
            for (File directory : removed) {
                try { clearRemovedData(directory); }
                catch (IOException error) { android.util.Log.w("NX2A", "Game deletion cleanup could not finish", error); }
            }
        }
    }

    private static void clearRemovedData(File directory) throws IOException {
        if (!Files.isDirectory(directory.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)) return;
        try (DirectoryStream<Path> children = Files.newDirectoryStream(directory.toPath())) {
            for (Path child : children) deleteTree(child.toFile());
        }
    }

    File state(Game game) {
        return new File(new File(root, "state"), game.title);
    }

    File session(String token) { return new File(new File(root, "sessions"), token); }

    boolean ready(Game game) {
        return game.port != null || published(game, data(game));
    }

    private boolean published(Game game, File path) {
        return new File(path, ".ready").isFile() && new File(path, "env.txt").isFile()
            && new File(path, "mods/main.patched.bin").isFile()
            && (!game.vulkan || new File(path, "shaders.dmsv").isFile());
    }

    private static boolean compatible(Game game, JSONObject descriptor) throws JSONException {
        if (game.artifactsHash.isEmpty() || !game.title.equals(descriptor.optString("title_id"))
                || !game.gameVersion.equals(descriptor.optString("game_version")) || game.dataBytes != descriptor.optLong("bytes", -1)) {
            return false;
        }
        checkAbi(descriptor);
        JSONArray rows = descriptor.getJSONArray("artifacts");
        if (rows.length() < 2 || rows.length() > MAX_FILES) return false;
        MessageDigest hash = digest();
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.getJSONObject(i);
            String path = row.getString("path");
            String sha = row.getString("sha256");
            if (!safePath(path) || !sha.matches("[0-9a-f]{64}")) return false;
            hash.update((path + "\n" + row.getLong("size") + "\n" + sha + "\n").getBytes(StandardCharsets.UTF_8));
        }
        return game.artifactsHash.equals(hex(hash.digest()));
    }

    Game install(InputStream source) throws IOException, JSONException {
        return install(source, null);
    }

    Game install(InputStream source, Game expected) throws IOException, JSONException {
        synchronized (RuntimeStore.class) {
            return installArchive(source, expected, games, false, false);
        }
    }

    Game installAutomatic(InputStream source, Map<String, Game> catalog) throws IOException, JSONException {
        synchronized (RuntimeStore.class) {
            return installArchive(source, null, catalog, true, false);
        }
    }

    Game installPort(InputStream module, InputStream pack) throws IOException, JSONException {
        synchronized (RuntimeStore.class) {
            try (ZipInputStream zip = new ZipInputStream(module, StandardCharsets.UTF_8)) {
                ZipEntry first = zip.getNextEntry();
                if (first == null || first.isDirectory() || !"module.json".equals(first.getName()))
                    throw new Failure(R.string.malformed);
                Game game = HotModules.install(this, zip, null, null, false);
                Game prior = games.get(game.title);
                if (prior != null && ready(prior) && version(prior) > version(game))
                    throw new Failure(R.string.autoport_older);
                installArchive(pack, game, games, false, true);
                HotModules.activate(game);
                return game;
            }
        }
    }

    private static long version(Game game) {
        if (game.gameVersion.matches("v[0-9]{1,10}")) return Long.parseLong(game.gameVersion.substring(1));
        return 0;
    }

    boolean removed(Game game) {
        return removedDirectory(game).isDirectory();
    }

    private Game installArchive(InputStream source, Game expected, Map<String, Game> catalog, boolean automatic,
                                boolean requireData)
            throws IOException, JSONException {
        try (ZipInputStream zip = new ZipInputStream(source, StandardCharsets.UTF_8)) {
            ZipEntry first = zip.getNextEntry();
            if (first != null && !first.isDirectory() && "module.json".equals(first.getName())) {
                if (requireData) throw new Failure(R.string.malformed);
                Game game = HotModules.install(this, zip, expected == null ? null : expected.title, automatic ? catalog : null, true);
                if (game == null) return null;
                File removed = removedDirectory(game);
                clearRemovedData(removed);
                Files.deleteIfExists(removed.toPath());
                return game;
            }
            if (first == null || first.isDirectory() || !"game.json".equals(first.getName())) {
                throw new Failure(R.string.malformed);
            }
            byte[] manifest = read(zip, MAX_MANIFEST);
            JSONObject descriptor = new JSONObject(utf8(manifest));
            String title = descriptor.optString("title_id");
            Game game = expected == null ? catalog.get(title) : title.equals(expected.title) ? expected : null;
            if (automatic && game != null && removed(game)) return null;
            if (game == null || (!game.hash.equals(hex(digest().digest(manifest))) && !compatible(game, descriptor))) {
                throw new Failure(R.string.unsupported);
            }
            checkAbi(descriptor);
            if (ready(game)) return automatic ? null : game;
            File removed = removedDirectory(game);
            clearRemovedData(removed);

            Map<String, JSONObject> artifacts = new LinkedHashMap<>();
            JSONArray rows = descriptor.getJSONArray("artifacts");
            if (rows.length() < 2 || rows.length() > MAX_FILES) throw new Failure(R.string.malformed);
            long total = 0;
            for (int i = 0; i < rows.length(); i++) {
                JSONObject row = rows.getJSONObject(i);
                String path = row.getString("path");
                long size = row.getLong("size");
                if (!safePath(path) || size < 0 || size > MAX_BYTES - total
                        || !row.getString("sha256").matches("[0-9a-f]{64}")
                        || artifacts.put(path, row) != null) {
                    throw new Failure(R.string.malformed);
                }
                total += size;
            }
            if (total != descriptor.getLong("bytes")) throw new Failure(R.string.malformed);
            String importedHash = hex(digest().digest(manifest));
            File destination = new File(gameDirectory(game), importedHash);
            File parent = destination.getParentFile();
            mkdir(parent);
            if (parent.getUsableSpace() < total + RESERVE) throw new Failure(R.string.space);
            File staging = Files.createTempDirectory(parent.toPath(), ".import-").toFile();
            try {
                for (ZipEntry next; (next = zip.getNextEntry()) != null; ) {
                    JSONObject row = artifacts.remove(next.getName());
                    if (next.isDirectory() || row == null) throw new Failure(R.string.malformed);
                    File file = new File(staging, next.getName());
                    mkdir(file.getParentFile());
                    copyArtifact(zip, file, row.getLong("size"), row.getString("sha256"));
                }
                if (!artifacts.isEmpty()) throw new Failure(R.string.malformed);
                Files.write(new File(staging, ".ready").toPath(), manifest);
                if (destination.exists()) deleteTree(destination);
                Files.move(staging.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE);
                Files.deleteIfExists(removed.toPath());
                return game;
            } catch (IOException error) {
                if (!(error instanceof Failure) && parent.getUsableSpace() < RESERVE) throw new Failure(R.string.space);
                throw error;
            } finally {
                if (staging.exists()) deleteTree(staging);
            }
        }
    }

    static void copyArtifact(InputStream source, File file, long size, String expected) throws IOException {
        MessageDigest hash = digest();
        byte[] buffer = new byte[128 * 1024];
        long copied = 0;
        try (OutputStream output = Files.newOutputStream(file.toPath())) {
            for (int n; (n = source.read(buffer)) != -1; ) {
                if (size - copied < n) throw new Failure(R.string.malformed);
                output.write(buffer, 0, n);
                hash.update(buffer, 0, n);
                copied += n;
            }
        }
        if (copied != size || !expected.equals(hex(hash.digest()))) throw new Failure(R.string.malformed);
    }

    static boolean safePath(String path) {
        if (path.isEmpty() || path.indexOf('\\') >= 0 || path.indexOf(':') >= 0
                || path.matches(".*[\\p{Cc}].*") || path.getBytes(StandardCharsets.UTF_8).length > 1024) return false;
        for (String part : path.split("/", -1)) {
            if (part.isEmpty() || ".".equals(part) || "..".equals(part) || part.getBytes(StandardCharsets.UTF_8).length > 255) {
                return false;
            }
        }
        return !".ready".equals(path) && !"game.json".equals(path);
    }

    static void mkdir(File dir) throws IOException {
        if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) throw new IOException("Cannot create directory");
    }

    static void writeAtomically(File file, byte[] content) throws IOException {
        mkdir(file.getParentFile());
        File stage = File.createTempFile(".write-", ".tmp", file.getParentFile());
        try {
            Files.write(stage.toPath(), content);
            Files.move(stage.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(stage.toPath());
        }
    }

    static void deleteTree(File dir) throws IOException {
        File[] children = Files.isSymbolicLink(dir.toPath()) ? null : dir.listFiles();
        if (children != null) for (File child : children) deleteTree(child);
        Files.deleteIfExists(dir.toPath());
    }

    static MessageDigest digest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException error) {
            throw new AssertionError(error);
        }
    }

    static String hex(byte[] binary) {
        char[] result = new char[binary.length * 2];
        char[] digits = "0123456789abcdef".toCharArray();
        for (int i = 0; i < binary.length; i++) {
            result[i * 2] = digits[(binary[i] & 255) >>> 4];
            result[i * 2 + 1] = digits[binary[i] & 15];
        }
        return new String(result);
    }

    static String utf8(byte[] source) { return new String(source, StandardCharsets.UTF_8); }

    static byte[] read(InputStream source, int max) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        for (int n; (n = source.read(buffer)) != -1; ) {
            if (bytes.size() + n > max) throw new Failure(R.string.malformed);
            bytes.write(buffer, 0, n);
        }
        return bytes.toByteArray();
    }
}
