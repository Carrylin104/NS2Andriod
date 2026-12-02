package org.nx2a.common;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.Base64;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** One independently selectable RomFS overlay per game. */
public final class RomfsMods {
    private static final int ENTRIES_LIMIT = 30000;
    private static final long FILE_LIMIT = 512L * 1024 * 1024;
    private static final long ARCHIVE_LIMIT = 2L * 1024 * 1024 * 1024;
    private static final int METADATA_LIMIT = 1024;
    private static final String ID = "[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}";
    private final Path root;

    public static final class State {
        private final String id;
        public final String name;
        public final boolean enabled;
        public final long bytes;

        private State(String id, String name, boolean enabled, long bytes) {
            this.id = id;
            this.name = name;
            this.enabled = enabled;
            this.bytes = bytes;
        }
    }

    public RomfsMods(File state) {
        root = state.toPath().resolve("romfs-mod");
    }

    public State info() throws IOException {
        synchronized (RomfsMods.class) { return read(); }
    }

    public File overlay() throws IOException {
        synchronized (RomfsMods.class) {
            State state = read();
            return state == null || !state.enabled ? null : directory(state).toFile();
        }
    }

    public State importZip(InputStream input, String displayName) throws IOException {
        synchronized (RomfsMods.class) {
            State before;
            try { before = read(); }
            catch (IOException invalid) { before = null; }
            Files.createDirectories(root);
            if (!Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Invalid mod directory");
            Path stage = Files.createTempDirectory(root, ".import-");
            Path generation = null;
            boolean published = false;
            try {
                Path archive = stage.resolve("import.zip");
                byte[] buffer = new byte[65536];
                try (OutputStream copy = Files.newOutputStream(archive)) {
                    transfer(input, copy, buffer, ARCHIVE_LIMIT, null);
                }
                int entries = validateDirectory(archive);
                Path unpacked = Files.createDirectory(stage.resolve("unpacked"));
                Extracted mod = extract(archive, unpacked, entries, buffer);
                generation = Files.createDirectory(root.resolve(UUID.randomUUID().toString()));
                Files.move(mod.directory, generation.resolve("romfs"), StandardCopyOption.ATOMIC_MOVE);
                State state = new State(generation.getFileName().toString(), name(displayName), before == null || before.enabled, mod.bytes);
                publish(state);
                published = true;
                return state;
            } finally {
                cleanup(stage);
                if (published) cleanupInactive(generation);
                else if (generation != null) cleanup(generation);
            }
        }
    }

    public void setEnabled(boolean active) throws IOException {
        synchronized (RomfsMods.class) {
            State state = read();
            if (state == null) throw new IOException("No RomFS mod is installed");
            if (state.enabled != active) publish(new State(state.id, state.name, active, state.bytes));
        }
    }

    public void delete() throws IOException {
        synchronized (RomfsMods.class) {
            if (Files.exists(root, LinkOption.NOFOLLOW_LINKS) && !Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS))
                throw new IOException("Invalid mod directory");
            Files.deleteIfExists(root.resolve("active.tsv"));
            cleanupInactive(null);
        }
    }

    private State read() throws IOException {
        if (!Files.exists(root, LinkOption.NOFOLLOW_LINKS)) return null;
        if (!Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Invalid mod directory");
        Path pointer = root.resolve("active.tsv");
        if (!Files.exists(pointer, LinkOption.NOFOLLOW_LINKS)) return null;
        if (!Files.isRegularFile(pointer, LinkOption.NOFOLLOW_LINKS) || Files.size(pointer) > METADATA_LIMIT)
            throw new IOException("Invalid RomFS mod metadata");
        String[] fields = new String(Files.readAllBytes(pointer), StandardCharsets.UTF_8).trim().split("\t", -1);
        if (fields.length != 4 || !fields[0].matches(ID) || !fields[1].matches("[01]"))
            throw new IOException("Invalid RomFS mod metadata");
        try {
            long bytes = Long.parseLong(fields[2]);
            if (bytes < 0 || bytes > ARCHIVE_LIMIT) throw new IOException("Invalid RomFS mod size");
            String name = new String(Base64.getUrlDecoder().decode(fields[3]), StandardCharsets.UTF_8);
            State state = new State(fields[0], name(name), "1".equals(fields[1]), bytes);
            if (!Files.isDirectory(root.resolve(state.id), LinkOption.NOFOLLOW_LINKS)
                    || !Files.isDirectory(directory(state), LinkOption.NOFOLLOW_LINKS))
                throw new IOException("RomFS mod files are unavailable");
            return state;
        } catch (IllegalArgumentException invalid) {
            throw new IOException("Invalid RomFS mod metadata", invalid);
        }
    }

    private Path directory(State state) {
        return root.resolve(state.id).resolve("romfs");
    }

    private void publish(State state) throws IOException {
        Path stage = Files.createTempFile(root, ".active-", ".tmp");
        try {
            String encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(state.name.getBytes(StandardCharsets.UTF_8));
            String line = state.id + "\t" + (state.enabled ? "1" : "0") + "\t" + state.bytes + "\t" + encoded + "\n";
            Files.write(stage, line.getBytes(StandardCharsets.UTF_8));
            Files.move(stage, root.resolve("active.tsv"), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            cleanup(stage);
        }
    }

    private static String name(String value) {
        if (value == null) return "RomFS";
        String clean = value.replaceAll("[\\p{Cc}\\p{Cf}]", " ").trim();
        if (clean.isEmpty()) return "RomFS";
        return clean.substring(0, clean.offsetByCodePoints(0, Math.min(100, clean.codePointCount(0, clean.length()))));
    }

    private static final class Extracted {
        final Path directory;
        final long bytes;

        Extracted(Path directory, long bytes) { this.directory = directory; this.bytes = bytes; }
    }

    private static Extracted extract(Path archive, Path dest, int count, byte[] buffer) throws IOException {
        Set<String> written = new HashSet<>();
        Set<Path> directories = new HashSet<>();
        Path payload = null;
        long total = 0;
        boolean foundFile = false;
        try (ZipFile zip = new ZipFile(archive.toFile())) {
            if (zip.size() != count) throw new IOException("Inconsistent ZIP directory");
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                String raw = entry.getName();
                String relative = entry.isDirectory() ? raw.substring(0, raw.length() - 1) : raw;
                String[] parts = validatedPath(relative);
                Path target = dest.resolve(relative);
                if (!target.startsWith(dest) || !written.add(relative)) throw new IOException("Duplicate or unsafe ZIP path");
                Path base = dest;
                for (int i = 0; i < parts.length - (entry.isDirectory() ? 0 : 1); i++) {
                    base = base.resolve(parts[i]);
                    if (parts[i].equalsIgnoreCase("romfs")) {
                        if (payload != null && !payload.equals(base))
                            throw new IOException("ZIP contains more than one RomFS directory");
                        payload = base;
                        break;
                    }
                }
                if (payload == null || !target.startsWith(payload)) continue;
                Path parent = entry.isDirectory() ? target : target.getParent();
                for (Path dir = parent; !dir.equals(dest) && directories.add(dir); dir = dir.getParent())
                    if (directories.size() > 2 * ENTRIES_LIMIT) throw new IOException("Too many mod directories");
                if (entry.isDirectory()) {
                    if (entry.getSize() != 0) throw new IOException("ZIP directory has file data");
                    Files.createDirectories(parent);
                    continue;
                }
                long size = entry.getSize();
                if (size < 0 || size > FILE_LIMIT || size > ARCHIVE_LIMIT - total)
                    throw new IOException("Expanded mod exceeds the size limit");
                Files.createDirectories(parent);
                CRC32 crc = new CRC32();
                try (InputStream source = zip.getInputStream(entry);
                     OutputStream out = Files.newOutputStream(target, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
                    if (transfer(source, out, buffer, size, crc) != size || crc.getValue() != entry.getCrc())
                        throw new IOException("Damaged ZIP entry");
                }
                total += size;
                foundFile = true;
            }
        } catch (IllegalArgumentException invalid) {
            throw new IOException("Invalid ZIP archive", invalid);
        }
        if (payload == null) throw new IOException("ZIP has no RomFS directory");
        if (!foundFile) throw new IOException("RomFS directory has no files");
        return new Extracted(payload, total);
    }

    private static String[] validatedPath(String value) throws IOException {
        if (value.isEmpty() || value.getBytes(StandardCharsets.UTF_8).length > 768 || value.indexOf('\\') >= 0
                || value.indexOf(':') >= 0 || value.chars().anyMatch(c -> c < 32 || c == 127))
            throw new IOException("Unsafe ZIP path");
        String[] parts = value.split("/", -1);
        if (parts.length > 48) throw new IOException("ZIP path is too deep");
        for (String part : parts)
            if (part.isEmpty() || part.endsWith(".") || part.endsWith(" ") || part.getBytes(StandardCharsets.UTF_8).length > 255)
                throw new IOException("Unsafe ZIP path");
        return parts;
    }

    private static long transfer(InputStream input, OutputStream out, byte[] buffer, long limit, CRC32 crc) throws IOException {
        long total = 0;
        for (int n; (n = input.read(buffer)) != -1; ) {
            if (n > limit - total) throw new IOException("Mod archive exceeds the size limit");
            if (crc != null) crc.update(buffer, 0, n);
            out.write(buffer, 0, n);
            total += n;
        }
        return total;
    }

    // ZipEntry does not expose Unix modes. Inspect central-directory attributes before opening any entries.
    private static int validateDirectory(Path archive) throws IOException {
        try (RandomAccessFile zip = new RandomAccessFile(archive.toFile(), "r")) {
            int tailSize = (int) Math.min(zip.length(), 65557);
            byte[] tail = new byte[tailSize];
            zip.seek(zip.length() - tailSize);
            zip.readFully(tail);
            for (int end = tailSize - 22; end >= 0; end--) {
                if (u32(tail, end) != 0x06054b50L || end + 22 + u16(tail, end + 20) != tailSize)
                    continue;
                int count = u16(tail, end + 10);
                long size = u32(tail, end + 12), start = u32(tail, end + 16);
                if (u16(tail, end + 4) != 0 || u16(tail, end + 6) != 0 || count != u16(tail, end + 8)
                        || count == 0 || count > ENTRIES_LIMIT || start + size != zip.length() - tailSize + end)
                    throw new IOException("Unsupported or damaged ZIP directory");
                zip.seek(start);
                byte[] header = new byte[46];
                for (int entry = 0; entry < count; entry++) {
                    zip.readFully(header);
                    int type = (int) (u32(header, 38) >>> 16) & 0xf000;
                    int system = header[5] & 255;
                    if (u32(header, 0) != 0x02014b50L || (u16(header, 8) & 1) != 0 || u16(header, 34) != 0
                            || type == 0xa000 || ((system == 3 || system == 19) && type != 0 && type != 0x8000 && type != 0x4000))
                        throw new IOException("Unsupported ZIP entry");
                    long next = zip.getFilePointer() + u16(header, 28) + u16(header, 30) + u16(header, 32);
                    if (next > start + size) throw new IOException("Damaged ZIP directory");
                    zip.seek(next);
                }
                if (zip.getFilePointer() != start + size) throw new IOException("Damaged ZIP directory");
                return count;
            }
            throw new IOException("Invalid ZIP archive");
        }
    }

    private static int u16(byte[] data, int offset) {
        return (data[offset] & 255) | ((data[offset + 1] & 255) << 8);
    }

    private static long u32(byte[] data, int offset) {
        return (long) u16(data, offset) | ((long) u16(data, offset + 2) << 16);
    }

    private void cleanupInactive(Path keep) {
        try (DirectoryStream<Path> previous = Files.newDirectoryStream(root)) {
            for (Path candidate : previous) {
                String filename = candidate.getFileName().toString();
                if (!candidate.equals(keep) && (filename.matches(ID) || filename.startsWith(".import-")
                        || filename.startsWith(".active-"))) cleanup(candidate);
            }
        } catch (IOException ignored) { /* Current selection is already consistent. */ }
    }

    private static void cleanup(Path path) {
        try {
            if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS))
                try (DirectoryStream<Path> children = Files.newDirectoryStream(path)) {
                    for (Path child : children) cleanup(child);
                }
            Files.deleteIfExists(path);
        } catch (IOException ignored) { /* Current selection is already consistent. */ }
    }
}
