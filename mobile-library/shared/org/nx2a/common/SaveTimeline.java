package org.nx2a.common;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

public final class SaveTimeline {
    public static final List<String> AREAS = Arrays.asList("save", "save_device", "save.size", "save_device.size");
    private static final String MARKER = ".digest";
    private static final int MAX_FILES = 4096;
    private static final long MAX_BYTES = 256L * 1024 * 1024;
    private static final int AUTO_COUNT = 8;

    private SaveTimeline() {}

    public static final class Entry {
        public final String id;
        public final long date, size;

        private Entry(Path directory) throws IOException {
            id = directory.getFileName().toString();
            date = Files.getLastModifiedTime(directory).toMillis();
            try (Stream<Path> paths = Files.walk(directory)) {
                long bytes = 0;
                for (Path file : (Iterable<Path>) paths::iterator) {
                    if (Files.isRegularFile(file) && !Files.isSymbolicLink(file)
                        && !file.getFileName().toString().equals(MARKER)) bytes += Files.size(file);
                }
                size = bytes;
            }
        }
    }

    public static List<Entry> entries(Path state) throws IOException {
        Path archive = state.resolve("save-backups");
        List<Entry> result = new ArrayList<>();
        if (!Files.isDirectory(archive)) return result;
        try (Stream<Path> paths = Files.list(archive)) {
            for (Path path : (Iterable<Path>) paths::iterator) {
                if (valid(path.getFileName().toString()) && Files.isDirectory(path) && !Files.isSymbolicLink(path))
                    result.add(new Entry(path));
            }
        }
        result.sort(Comparator.comparingLong((Entry entry) -> entry.date).reversed());
        return result;
    }

    private static boolean valid(String id) { return id.matches("(auto|manual|previous)-[a-zA-Z0-9-]{1,80}"); }

    public static synchronized boolean snapshot(Path state, boolean automatic) throws IOException {
        Path parent = Files.createDirectories(state.resolve("save-backups"));
        Path draft = Files.createTempDirectory(parent, ".pending-");
        try {
            String fingerprint = copy(state, draft);
            if (fingerprint == null) return false;
            List<Entry> before = entries(state);
            if (automatic) {
                for (Entry entry : before) {
                    if (!entry.id.startsWith("auto-")) continue;
                    Path previous = parent.resolve(entry.id).resolve(MARKER);
                    if (Files.isRegularFile(previous) && fingerprint.equals(new String(Files.readAllBytes(previous), StandardCharsets.US_ASCII)))
                        return false;
                    break;
                }
            }
            Files.write(draft.resolve(MARKER), fingerprint.getBytes(StandardCharsets.US_ASCII));
            String id = (automatic ? "auto-" : "manual-") + UUID.randomUUID();
            Files.move(draft, parent.resolve(id), StandardCopyOption.ATOMIC_MOVE);
            if (automatic) {
                int remaining = AUTO_COUNT - 1;
                for (Entry entry : before) {
                    if (entry.id.startsWith("auto-") && remaining-- <= 0) {
                        try { delete(parent.resolve(entry.id)); } catch (IOException ignored) { }
                    }
                }
            }
            return true;
        } finally {
            delete(draft);
        }
    }

    public static synchronized void restore(Path state, String id) throws IOException {
        if (!valid(id)) throw new IOException("Invalid backup ID");
        Path source = state.resolve("save-backups").resolve(id);
        if (!Files.isDirectory(source) || Files.isSymbolicLink(source)) throw new IOException("Backup unavailable");
        Path stage = Files.createTempDirectory(state, ".restore-");
        Path rollback = Files.createTempDirectory(state, ".rollback-");
        List<String> displaced = new ArrayList<>(), installed = new ArrayList<>();
        boolean preserveRollback = false;
        try {
            String fingerprint = copy(source, stage);
            if (fingerprint == null) throw new IOException("Empty backup");
            Path savedDigest = source.resolve(MARKER);
            if (Files.isRegularFile(savedDigest) && (Files.size(savedDigest) != fingerprint.length()
                    || !fingerprint.equals(new String(Files.readAllBytes(savedDigest), StandardCharsets.US_ASCII))))
                throw new IOException("Backup contents changed");
            snapshot(state, false);
            for (String area : AREAS) {
                Path current = state.resolve(area);
                Path incoming = stage.resolve(area);
                if (!Files.exists(incoming)) continue;
                if (Files.exists(current)) {
                    Files.move(current, rollback.resolve(area), StandardCopyOption.ATOMIC_MOVE);
                    displaced.add(area);
                }
                Files.move(incoming, current, StandardCopyOption.ATOMIC_MOVE);
                installed.add(area);
            }
        } catch (IOException failure) {
            try {
                for (String area : installed)
                    Files.move(state.resolve(area), stage.resolve(area), StandardCopyOption.ATOMIC_MOVE);
                for (String area : displaced)
                    Files.move(rollback.resolve(area), state.resolve(area), StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException recovery) {
                preserveRollback = true;
                failure.addSuppressed(recovery);
            }
            throw failure;
        } finally {
            delete(stage);
            if (!preserveRollback) delete(rollback);
        }
    }

    private static String copy(Path source, Path target) throws IOException {
        MessageDigest digest;
        try { digest = MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException unavailable) { throw new IOException(unavailable); }
        long bytes = 0;
        int files = 0;
        byte[] buffer = new byte[65536];
        for (String area : AREAS) {
            Path tree = source.resolve(area);
            if (!Files.exists(tree)) continue;
            try (Stream<Path> paths = Files.walk(tree)) {
                for (Path path : (Iterable<Path>) paths.sorted()::iterator) {
                    if (Files.isSymbolicLink(path)) throw new IOException("Symbolic link in save");
                    Path relative = source.relativize(path);
                    Path out = target.resolve(relative);
                    if (Files.isDirectory(path)) { Files.createDirectories(out); continue; }
                    long size = Files.size(path), stamp = Files.getLastModifiedTime(path).toMillis();
                    if (++files > MAX_FILES || size > MAX_BYTES - bytes)
                        throw new IOException("Save backup limit exceeded");
                    digest.update((relative + "\n" + size + "\n").getBytes(StandardCharsets.UTF_8));
                    long copied = 0;
                    try (InputStream input = Files.newInputStream(path); OutputStream output = Files.newOutputStream(out)) {
                        int n;
                        while ((n = input.read(buffer)) > 0) {
                            copied += n;
                            if (copied > size) throw new IOException("Save changed during backup");
                            digest.update(buffer, 0, n);
                            output.write(buffer, 0, n);
                        }
                    }
                    if (copied != size || Files.getLastModifiedTime(path).toMillis() != stamp)
                        throw new IOException("Save changed during backup");
                    bytes += copied;
                }
            }
        }
        return files == 0 ? null : java.util.Base64.getEncoder().encodeToString(digest.digest());
    }

    private static void delete(Path root) throws IOException {
        if (!Files.exists(root)) return;
        try (Stream<Path> paths = Files.walk(root)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).collect(Collectors.toList())) Files.delete(path);
        }
    }
}
