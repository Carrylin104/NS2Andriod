package org.nx2a.shell;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import org.json.JSONException;
import org.json.JSONObject;

final class SaveArchives {
    static final List<String> ROOTS = Arrays.asList("save", "save_device");
    static final long MAX_BYTES = 256L * 1024 * 1024;
    static final int MAX_FILES = 4096;
    private static final List<String> AREAS = Arrays.asList("save", "save_device", "save.size", "save_device.size");
    private final RuntimeStore store;

    SaveArchives(RuntimeStore store) { this.store = store; }

    boolean exists(RuntimeStore.Game game) {
        for (String name : ROOTS) {
            String[] children = new File(store.state(game), name).list();
            if (children != null && children.length > 0) return true;
        }
        return false;
    }

    void exportGame(RuntimeStore.Game game, OutputStream destination) throws IOException, JSONException {
        if (!exists(game)) throw new IOException("No committed save yet");
        Path state = store.state(game).toPath();
        try (ZipOutputStream zip = new ZipOutputStream(destination)) {
            zip.putNextEntry(new ZipEntry("save.json"));
            zip.write(new JSONObject().put("schema", 1).put("title_id", game.title).toString().getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            for (String name : ROOTS) {
                Path base = state.resolve(name);
                if (!Files.isDirectory(base)) continue;
                try (java.util.stream.Stream<Path> paths = Files.walk(base)) {
                    for (Path path : (Iterable<Path>) paths.sorted()::iterator) {
                        if (Files.isSymbolicLink(path)) throw new IOException("Unexpected symbolic link in save");
                        if (!Files.isRegularFile(path)) continue;
                        zip.putNextEntry(new ZipEntry(state.relativize(path).toString().replace(File.separatorChar, '/')));
                        Files.copy(path, zip);
                        zip.closeEntry();
                    }
                }
            }
        }
    }

    void importGame(RuntimeStore.Game game, InputStream source) throws IOException, JSONException {
        Path state = store.state(game).toPath();
        Files.createDirectories(state);
        Path staging = Files.createTempDirectory(state, ".save-import-");
        try (ZipInputStream zip = new ZipInputStream(source, StandardCharsets.UTF_8)) {
            ZipEntry first = zip.getNextEntry();
            if (first == null || first.isDirectory() || !"save.json".equals(first.getName())) throw new IOException("Missing save manifest");
            ByteArrayOutputStream header = new ByteArrayOutputStream();
            copy(zip, header, 16 * 1024);
            JSONObject identity = new JSONObject(RuntimeStore.utf8(header.toByteArray()));
            if (identity.getInt("schema") != 1 || !game.title.equals(identity.getString("title_id"))) {
                throw new IOException("This archive belongs to a different title");
            }
            Set<String> entries = new HashSet<>();
            Set<String> populated = new HashSet<>();
            long remaining = MAX_BYTES;
            for (ZipEntry entry; (entry = zip.getNextEntry()) != null;) {
                String name = entry.getName();
                if (entry.isDirectory() && name.endsWith("/")) name = name.substring(0, name.length() - 1);
                int split = name.indexOf('/');
                String root = split > 0 ? name.substring(0, split) : name;
                if (!ROOTS.contains(root) || (split < 0 && !entry.isDirectory()) || !RuntimeStore.safePath(name)
                        || entries.size() >= MAX_FILES || !entries.add(name.toLowerCase(Locale.ROOT))) {
                    throw new IOException("Invalid save member");
                }
                Path output = staging.resolve(name);
                if (entry.isDirectory()) {
                    Files.createDirectories(output);
                    continue;
                }
                Files.createDirectories(output.getParent());
                try (OutputStream file = Files.newOutputStream(output)) { remaining -= copy(zip, file, remaining); }
                populated.add(root);
            }
            if (populated.isEmpty()) throw new IOException("Empty save archive");
            replace(state, staging, populated);
        } finally {
            RuntimeStore.deleteTree(staging.toFile());
        }
    }

    private static long copy(InputStream input, OutputStream output, long limit) throws IOException {
        byte[] buffer = new byte[64 * 1024];
        long size = 0;
        for (int n; (n = input.read(buffer)) != -1;) {
            size += n;
            if (size > limit) throw new IOException("Save archive exceeds its size limit");
            output.write(buffer, 0, n);
        }
        return size;
    }

    File[] backups(RuntimeStore.Game game) {
        File parent = new File(store.state(game), "save-backups");
        File[] entries = parent.listFiles(entry -> entry.isDirectory() && entry.getName().startsWith("previous-"));
        if (entries == null) return new File[0];
        Arrays.sort(entries, java.util.Comparator.comparingLong(File::lastModified).reversed());
        return entries;
    }

    void restoreBackup(RuntimeStore.Game game, File backup) throws IOException {
        if (!Arrays.asList(backups(game)).contains(backup)) throw new IOException("Backup no longer exists");
        Path state = store.state(game).toPath();
        Path stage = Files.createTempDirectory(state, ".restore-");
        try {
            Set<String> restored = new HashSet<>();
            for (String name : AREAS) {
                Path source = backup.toPath().resolve(name);
                if (!Files.exists(source)) continue;
                try (java.util.stream.Stream<Path> paths = Files.walk(source)) {
                    for (Path path : (Iterable<Path>) paths.sorted()::iterator) {
                        if (Files.isSymbolicLink(path)) throw new IOException("Unexpected symbolic link in backup");
                        Path target = stage.resolve(backup.toPath().relativize(path));
                        Files.copy(path, target, StandardCopyOption.COPY_ATTRIBUTES);
                    }
                }
                restored.add(name);
            }
            if (restored.isEmpty()) throw new IOException("Empty backup");
            replace(state, stage, restored);
        } finally { RuntimeStore.deleteTree(stage.toFile()); }
    }

    static synchronized void replace(Path state, Path staging, Set<String> populated) throws IOException {
        Path backups = Files.createDirectories(state.resolve("save-backups"));
        Path backup = Files.createTempDirectory(backups, "previous-");
        List<String> installed = new ArrayList<>(), saved = new ArrayList<>();
        try {
            for (String root : AREAS) {
                Path target = state.resolve(root);
                Path next = staging.resolve(root);
                if (!populated.contains(root)) continue;
                if (Files.exists(target)) {
                    Files.move(target, backup.resolve(root), StandardCopyOption.ATOMIC_MOVE);
                    saved.add(root);
                }
                if (Files.exists(next)) {
                    Files.move(next, target, StandardCopyOption.ATOMIC_MOVE);
                    installed.add(root);
                }
            }
        } catch (IOException error) {
            for (String root : installed) {
                try { Files.move(state.resolve(root), staging.resolve(root), StandardCopyOption.ATOMIC_MOVE); }
                catch (IOException rollback) { error.addSuppressed(rollback); }
            }
            for (String root : saved) {
                try { Files.move(backup.resolve(root), state.resolve(root), StandardCopyOption.ATOMIC_MOVE); }
                catch (IOException rollback) { error.addSuppressed(rollback); }
            }
            throw error;
        } finally {
            try { Files.delete(backup); } catch (IOException occupied) { /* Keep an exported previous save. */ }
        }
    }

    static void replaceSnapshot(Path state, Path staging) throws IOException {
        replace(state, staging, new HashSet<>(AREAS));
    }
}
