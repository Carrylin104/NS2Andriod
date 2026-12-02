package org.nx2a.common;

import java.io.File;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import org.json.JSONException;
import org.json.JSONObject;

/** Stores verified ARM64 driver packages in application-private storage. */
public final class DriverPackages {
    private static final long MAX_ARCHIVE = 192L * 1024 * 1024;
    private static final long MAX_EXTRACTED = 512L * 1024 * 1024;
    private static final int MAX_META = 64 * 1024;
    private final File root;
    private final int sdk;

    public static final class Entry {
        public final String id, name, version, vendor;
        public final File library, archive;

        Entry(String id, JSONObject info, File library, File archive) throws IOException {
            this.id = id;
            this.library = library;
            this.archive = archive;
            name = label(info.optString("name"));
            if (name.isEmpty()) throw new IOException("The driver package has no name");
            version = label(info.optString("driverVersion"));
            vendor = label(info.optString("vendor"));
        }

        private static String label(String value) {
            String clean = value.replaceAll("[\\p{Cc}\\p{Cf}]", " ").trim();
            return clean.substring(0, Math.min(120, clean.length()));
        }
    }

    public DriverPackages(File privateFiles, int sdk) {
        root = new File(privateFiles, "vulkan-drivers");
        this.sdk = sdk;
    }

    public Entry get(String id) {
        if (id == null || !id.matches("[a-f0-9]{64}")) return null;
        try { return read(new File(root, id), id); }
        catch (IOException | JSONException unreadable) { return null; }
    }

    public List<Entry> entries() {
        List<Entry> result = new ArrayList<>();
        File[] folders = root.listFiles();
        if (folders != null) for (File folder : folders) {
            Entry entry = get(folder.getName());
            if (entry != null) result.add(entry);
        }
        result.sort(Comparator.comparing(entry -> entry.name, String.CASE_INSENSITIVE_ORDER));
        return result;
    }

    public synchronized Entry install(InputStream input, String expected) throws IOException {
        if (input == null) throw new IOException("Cannot open the driver ZIP");
        Files.createDirectories(root.toPath());
        File stage = Files.createTempDirectory(root.toPath(), ".install-").toFile();
        try {
            MessageDigest hash = sha256();
            File archive = new File(stage, "archive.zip");
            try (OutputStream output = Files.newOutputStream(archive.toPath())) {
                copy(input, output, MAX_ARCHIVE, hash);
            }
            StringBuilder hex = new StringBuilder();
            for (byte b : hash.digest()) hex.append(Character.forDigit((b >> 4) & 15, 16)).append(Character.forDigit(b & 15, 16));
            String id = hex.toString();
            if (expected != null && !expected.equals(id)) throw new IOException("Driver archive digest does not match");
            Entry existing = get(id);
            if (existing != null) return existing;
            unpack(archive, stage);
            read(stage, id);
            File folder = new File(root, id);
            Files.move(stage.toPath(), folder.toPath(), StandardCopyOption.ATOMIC_MOVE);
            return read(folder, id);
        } catch (JSONException | IllegalArgumentException error) {
            throw new IOException("Invalid driver package metadata", error);
        } finally {
            erase(stage.toPath());
        }
    }

    private void unpack(File archive, File stage) throws IOException {
        try (ZipFile zip = new ZipFile(archive)) {
            long left = MAX_EXTRACTED;
            Set<String> names = new HashSet<>();
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                if (entry.isDirectory()) continue;
                String path = entry.getName().replace('\\', '/');
                String name = path.substring(path.lastIndexOf('/') + 1);
                if (!name.equals("meta.json") && !name.matches("lib[A-Za-z0-9._+-]{1,120}\\.so")) continue;
                if (path.startsWith("/") || path.contains("../") || !names.add(name) || names.size() > 256) {
                    throw new IOException("Invalid driver ZIP entries");
                }
                long limit = name.equals("meta.json") ? Math.min(left, MAX_META) : left;
                try (InputStream input = zip.getInputStream(entry);
                     OutputStream output = Files.newOutputStream(new File(stage, name).toPath())) {
                    left -= copy(input, output, limit, null);
                }
            }
        }
    }

    private Entry read(File folder, String id) throws IOException, JSONException {
        File meta = new File(folder, "meta.json");
        File archive = new File(folder, "archive.zip");
        if (!meta.isFile() || meta.length() > MAX_META || !archive.isFile()) throw new IOException("Missing driver metadata");
        JSONObject info = new JSONObject(new String(Files.readAllBytes(meta.toPath()), StandardCharsets.UTF_8));
        if (info.optInt("minApi", 1) > sdk) throw new IOException("Driver requires a newer Android release");
        String name = info.optString("libraryName");
        if (!name.matches("lib[A-Za-z0-9._+-]{1,120}\\.so")) throw new IOException("Invalid Vulkan library name");
        File library = new File(folder, name);
        try (DataInputStream input = new DataInputStream(Files.newInputStream(library.toPath()))) {
            byte[] elf = new byte[20];
            input.readFully(elf);
            if (elf[0] != 127 || elf[1] != 'E' || elf[2] != 'L'
                    || elf[3] != 'F' || elf[4] != 2 || elf[5] != 1 || elf[16] != 3 || elf[17] != 0
                    || (elf[18] & 255) != 183 || elf[19] != 0) throw new IOException("Expected an ARM64 shared library");
        }
        return new Entry(id, info, library, archive);
    }

    private static long copy(InputStream input, OutputStream output, long max, MessageDigest hash) throws IOException {
        byte[] bytes = new byte[64 * 1024];
        long total = 0;
        for (int n; (n = input.read(bytes)) != -1;) {
            if (n > max - total) throw new IOException("Driver ZIP exceeds the size limit");
            if (hash != null) hash.update(bytes, 0, n);
            output.write(bytes, 0, n);
            total += n;
        }
        return total;
    }

    private static MessageDigest sha256() throws IOException {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException missing) { throw new IOException(missing); }
    }

    private static void erase(Path stage) throws IOException {
        if (!Files.exists(stage)) return;
        try (java.util.stream.Stream<Path> paths = Files.walk(stage)) {
            for (Path path : (Iterable<Path>) paths.sorted(Comparator.reverseOrder())::iterator) Files.deleteIfExists(path);
        }
    }
}
