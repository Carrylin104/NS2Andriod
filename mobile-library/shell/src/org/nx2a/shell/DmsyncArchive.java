package org.nx2a.shell;

import java.io.BufferedInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.UserDefinedFileAttributeView;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/** The NX2Apple DMSYNC1 save format, with the same payload hash as the Apple host. */
final class DmsyncArchive {
    private static final byte[] MAGIC = "DMSYNC1\n".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] END = "DMSYNCE\n".getBytes(StandardCharsets.US_ASCII);
    private static final int HEADER = 144, ENTRY = 24;
    private static final String GUEST_NAME = "org.d2rmobile.guest-name";
    private static final String CAPACITY = "([1-9][0-9]{0,18}) ([0-9]{1,19})\n";

    static final class Snapshot {
        final String hash;
        final long saved;
        final Set<String> areas;
        Snapshot(String hash, long saved, Set<String> areas) {
            this.hash = hash;
            this.saved = saved;
            this.areas = areas;
        }
    }

    static Snapshot pack(Path state, String title, Path archive) throws IOException {
        try (RandomAccessFile out = new RandomAccessFile(archive.toFile(), "rw")) {
            out.setLength(0);
            out.seek(HEADER);
            Packing writer = new Packing(state, out);
            for (String root : SaveArchives.ROOTS) {
                Path folder = state.resolve(root);
                if (Files.isDirectory(folder, LinkOption.NOFOLLOW_LINKS)) writer.walk(folder);
            }
            if (writer.areas.isEmpty()) return new Snapshot("", 0, writer.areas);
            for (String root : SaveArchives.ROOTS) {
                Path file = state.resolve(root + ".size");
                if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) >= 128) continue;
                String raw = Files.readString(file, StandardCharsets.US_ASCII).trim();
                String[] numbers = raw.split("\\s+");
                if (numbers.length != 2) continue;
                try {
                    long size = Long.parseLong(numbers[0]), journal = Long.parseLong(numbers[1]);
                    if (size > 0 && journal >= 0) writer.write(file, 3, (size + " " + journal + "\n").getBytes(StandardCharsets.US_ASCII));
                } catch (NumberFormatException ignored) { /* Invalid capacity records are not part of a save. */ }
            }
            out.write(END);
            String hash = hex(writer.hash.digest());
            ByteBuffer header = buffer(HEADER);
            header.put(MAGIC).putInt(1).putInt(writer.entries).put(hash.getBytes(StandardCharsets.US_ASCII)).putLong(writer.saved);
            header.put(title.getBytes(StandardCharsets.US_ASCII));
            header.position(80);
            header.put("NX2Apple Android".getBytes(StandardCharsets.US_ASCII));
            out.seek(0);
            out.write(header.array());
            out.getFD().sync();
            return new Snapshot(hash, writer.saved, writer.areas);
        }
    }

    private static final class Packing {
        final Path state;
        final RandomAccessFile out;
        final MessageDigest hash = digest();
        final Set<String> areas = new HashSet<>();
        final byte[] chunk = new byte[65536];
        int entries;
        long remaining = SaveArchives.MAX_BYTES, saved;
        Packing(Path state, RandomAccessFile out) { this.state = state; this.out = out; }

        void walk(Path folder) throws IOException {
            Path[] children;
            try (java.util.stream.Stream<Path> entries = Files.list(folder)) {
                children = entries.filter(path -> !".DS_Store".equals(path.getFileName().toString()))
                    .sorted((a, b) -> compare(a.getFileName().toString(), b.getFileName().toString())).toArray(Path[]::new);
            }
            for (Path child : children) {
                if (Files.isDirectory(child, LinkOption.NOFOLLOW_LINKS)) {
                    write(child, 1, null);
                    walk(child);
                } else if (Files.isRegularFile(child, LinkOption.NOFOLLOW_LINKS)) {
                    write(child, 2, null);
                    areas.add(state.relativize(child).getName(0).toString());
                } else if (Files.isSymbolicLink(child)) throw new IOException("Save contains a symbolic link");
            }
        }

        void write(Path file, int type, byte[] capacity) throws IOException {
            String name = state.relativize(file).toString().replace(java.io.File.separatorChar, '/');
            if (!RuntimeStore.safePath(name) || ++entries > SaveArchives.MAX_FILES) throw new IOException("Invalid save path or too many entries");
            byte[] path = name.getBytes(StandardCharsets.UTF_8), guest = type == 3 ? new byte[0] : alias(file);
            long size = type == 1 ? 0 : type == 3 ? capacity.length : Files.size(file);
            if (size > remaining) throw new IOException("Save exceeds the size limit");
            remaining -= size;
            long time = Files.getLastModifiedTime(file).to(TimeUnit.SECONDS);
            if (type != 1) saved = Math.max(saved, time);
            ByteBuffer row = buffer(ENTRY);
            row.put((byte)type).put((byte)0).putShort((short)path.length).putShort((short)guest.length).putShort((short)0)
                .putLong(size).putLong(time);
            hash.update(row.array(), 0, 16);
            hash.update(path);
            hash.update(guest);
            out.write(row.array());
            out.write(path);
            out.write(guest);
            if (type == 3) {
                hash.update(capacity);
                out.write(capacity);
            } else if (type == 2) {
                try (InputStream input = Files.newInputStream(file)) {
                    for (long left = size; left != 0;) {
                        int count = input.read(chunk, 0, (int)Math.min(left, chunk.length));
                        if (count <= 0) throw new EOFException("Save changed while packing");
                        hash.update(chunk, 0, count);
                        out.write(chunk, 0, count);
                        left -= count;
                    }
                    if (input.read() != -1) throw new IOException("Save changed while packing");
                }
            }
        }
    }

    static Snapshot read(InputStream source, String title, Path destination) throws IOException {
        InputStream in = new BufferedInputStream(source);
        byte[] raw = bytes(in, HEADER);
        ByteBuffer header = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
        int count = header.getInt(12);
        long saved = header.getLong(48);
        String want = new String(raw, 16, 32, StandardCharsets.US_ASCII);
        if (!Arrays.equals(Arrays.copyOf(raw, 8), MAGIC) || header.getInt(8) != 1 || count <= 0 || count > SaveArchives.MAX_FILES
                || !want.matches("[0-9a-f]{32}") || !Arrays.equals(title.getBytes(StandardCharsets.US_ASCII), Arrays.copyOfRange(raw, 56, 72))
                || raw[72] != 0) throw new IOException("Invalid DMSYNC save header");
        MessageDigest hash = digest();
        Set<String> seen = new HashSet<>(), areas = new HashSet<>(), capacities = new HashSet<>();
        byte[] chunk = new byte[65536];
        long remaining = SaveArchives.MAX_BYTES;
        for (int i = 0; i < count; i++) {
            byte[] record = bytes(in, ENTRY);
            ByteBuffer row = ByteBuffer.wrap(record).order(ByteOrder.LITTLE_ENDIAN);
            int type = record[0], pathLength = row.getShort(2) & 65535, aliasLength = row.getShort(4) & 65535;
            long size = row.getLong(8), date = row.getLong(16);
            if (type < 1 || type > 3 || pathLength == 0 || pathLength > 1024 || aliasLength > 1024 || size < 0 || size > remaining
                    || (type == 1 && size != 0) || (type == 3 && (aliasLength != 0 || size == 0 || size >= 128))) {
                throw new IOException("Invalid DMSYNC save entry");
            }
            remaining -= size;
            byte[] path = bytes(in, pathLength), guest = bytes(in, aliasLength);
            String name = decode(path);
            int slash = name.indexOf('/');
            String root = slash < 0 ? name : name.substring(0, slash);
            if (!RuntimeStore.safePath(name) || !seen.add(name)
                    || (type == 3 ? !("save.size".equals(name) || "save_device.size".equals(name))
                                  : slash < 0 || !SaveArchives.ROOTS.contains(root))) throw new IOException("Invalid DMSYNC save path");
            hash.update(record, 0, 16);
            hash.update(path);
            hash.update(guest);
            Path target = destination.resolve(name);
            if (type == 1) {
                Files.createDirectories(target);
            } else if (type == 3) {
                byte[] capacity = bytes(in, (int)size);
                String value = new String(capacity, StandardCharsets.US_ASCII);
                if (!value.matches(CAPACITY)) throw new IOException("Invalid DMSYNC save capacity");
                hash.update(capacity);
                Files.write(target, capacity);
                capacities.add(name);
            } else {
                Files.createDirectories(target.getParent());
                try (java.io.OutputStream out = Files.newOutputStream(target, java.nio.file.StandardOpenOption.CREATE_NEW, java.nio.file.StandardOpenOption.WRITE)) {
                    for (long left = size; left != 0;) {
                        int got = in.read(chunk, 0, (int)Math.min(left, chunk.length));
                        if (got <= 0) throw new EOFException("Truncated DMSYNC save");
                        hash.update(chunk, 0, got);
                        out.write(chunk, 0, got);
                        left -= got;
                    }
                }
                areas.add(root);
            }
            if (guest.length != 0) {
                String original = decode(guest);
                if (!RuntimeStore.safePath(original) || original.indexOf('/') >= 0) throw new IOException("Invalid save alias");
                UserDefinedFileAttributeView view = Files.getFileAttributeView(target, UserDefinedFileAttributeView.class);
                if (view == null) throw new IOException("The filesystem cannot preserve this save's filename metadata");
                view.write(GUEST_NAME, ByteBuffer.wrap(guest));
            }
            if (type != 1 && date >= 0) Files.setLastModifiedTime(target, FileTime.from(date, TimeUnit.SECONDS));
        }
        if (areas.isEmpty() || !Arrays.equals(bytes(in, END.length), END) || in.read() != -1 || !want.equals(hex(hash.digest()))) {
            throw new IOException("Incomplete DMSYNC save or digest mismatch");
        }
        areas.addAll(capacities);
        return new Snapshot(want, saved, areas);
    }

    private static byte[] alias(Path file) throws IOException {
        if (!file.getFileName().toString().startsWith(".dm-case-")) return new byte[0];
        UserDefinedFileAttributeView view = Files.getFileAttributeView(file, UserDefinedFileAttributeView.class);
        if (view == null || !view.list().contains(GUEST_NAME)) throw new IOException("Could not preserve a save filename alias");
        int size = view.size(GUEST_NAME);
        if (size <= 0 || size > 1024) throw new IOException("Invalid save alias");
        ByteBuffer alias = ByteBuffer.allocate(size);
        if (view.read(GUEST_NAME, alias) != size) throw new IOException("Save alias changed while packing");
        return alias.array();
    }

    private static byte[] bytes(InputStream in, int length) throws IOException {
        byte[] value = new byte[length];
        int offset = 0;
        while (offset < length) {
            int got = in.read(value, offset, length - offset);
            if (got <= 0) throw new EOFException("Truncated DMSYNC save");
            offset += got;
        }
        return value;
    }

    private static String decode(byte[] bytes) throws CharacterCodingException {
        return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
    }

    private static int compare(String left, String right) {
        byte[] a = left.getBytes(StandardCharsets.UTF_8), b = right.getBytes(StandardCharsets.UTF_8);
        for (int i = 0; i < Math.min(a.length, b.length); i++) {
            int difference = (a[i] & 255) - (b[i] & 255);
            if (difference != 0) return difference;
        }
        return a.length - b.length;
    }

    private static ByteBuffer buffer(int size) { return ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN); }
    private static MessageDigest digest() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException error) { throw new AssertionError(error); }
    }
    private static String hex(byte[] digest) {
        char[] chars = "0123456789abcdef".toCharArray();
        StringBuilder value = new StringBuilder(32);
        for (int i = 0; i < 16; i++) value.append(chars[(digest[i] & 255) >>> 4]).append(chars[digest[i] & 15]);
        return value.toString();
    }
}
