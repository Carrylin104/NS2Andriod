package org.nx2a.shell;

import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.GeneralSecurityException;
import java.security.Signature;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Game hosts are verified against the configured signer and live in the app's private directory. */
final class HotModules {
    private static final int DESCRIPTOR_LIMIT = 64 * 1024;
    private static final int FILE_LIMIT = 64 * 1024 * 1024;
    private static final String LIBRARY = "libdmhost.so";

    private static File location(RuntimeStore store) { return new File(store.root, "modules"); }

    static Map<String, RuntimeStore.Game> installed(RuntimeStore store) {
        Map<String, RuntimeStore.Game> installed = new LinkedHashMap<>();
        File[] titles = location(store).listFiles(dir -> dir.isDirectory() && dir.getName().matches("[0-9A-F]{16}"));
        if (titles == null) return installed;
        for (File title : titles) {
            try {
                File pointer = new File(title, "current");
                if (!pointer.isFile() || pointer.length() != 64) continue;
                String identity = RuntimeStore.utf8(Files.readAllBytes(pointer.toPath()));
                if (!identity.matches("[0-9a-f]{64}")) continue;
                File directory = new File(title, identity);
                try (InputStream manifest = Files.newInputStream(new File(directory, "module.json").toPath());
                     InputStream signature = Files.newInputStream(new File(directory, "module.sig").toPath())) {
                    byte[] descriptor = RuntimeStore.read(manifest, DESCRIPTOR_LIMIT);
                    if (!identity.equals(RuntimeStore.hex(RuntimeStore.digest().digest(descriptor)))) continue;
                    RuntimeStore.Game game = verify(store, descriptor, RuntimeStore.read(signature, 1024));
                    if (!title.getName().equals(game.title)) continue;
                    game.module = directory;
                    if (new File(directory, LIBRARY).isFile()) installed.put(game.title, game);
                }
            } catch (IOException | JSONException error) {
                android.util.Log.w("NX2A", "Ignoring an invalid game module under " + title.getName(), error);
            }
        }
        return installed;
    }

    private static RuntimeStore.Game verify(RuntimeStore store, byte[] data, byte[] signature)
            throws IOException, JSONException {
        try {
            Signature verifier = Signature.getInstance("SHA256withRSA");
            if (PcPairing.isPreview(store.context)) verifier.initVerify(PcPairing.read(store.context));
            else verifier.initVerify(shellCertificate(store));
            verifier.update(data);
            if (!verifier.verify(signature)) throw new GeneralSecurityException("Invalid game module signature");
        } catch (IOException | GeneralSecurityException | PackageManager.NameNotFoundException failure) {
            throw new RuntimeStore.Failure(PcPairing.isPreview(store.context)
                ? R.string.pc_pair_module_signature : R.string.module_signature);
        }
        JSONObject metadata = new JSONObject(RuntimeStore.utf8(data));
        RuntimeStore.Game game = new RuntimeStore.Game(metadata);
        if (metadata.getInt("hot_module_version") != 1 || !"HotPort".equals(game.activity) || game.hostHash.isEmpty())
            throw new RuntimeStore.Failure(R.string.unsupported);
        return game;
    }

    private static Certificate shellCertificate(RuntimeStore store)
            throws GeneralSecurityException, PackageManager.NameNotFoundException {
        PackageInfo info = store.context.getPackageManager().getPackageInfo(
            store.context.getPackageName(), PackageManager.GET_SIGNING_CERTIFICATES);
        android.content.pm.Signature[] signers = info.signingInfo.getApkContentsSigners();
        if (signers.length != 1) throw new GeneralSecurityException("Expected one shell signer");
        return CertificateFactory.getInstance("X.509")
            .generateCertificate(new ByteArrayInputStream(signers[0].toByteArray()));
    }

    static RuntimeStore.Game install(RuntimeStore store, ZipInputStream zip, String expectedTitle,
                                     Map<String, RuntimeStore.Game> automatic, boolean activate) throws IOException, JSONException {
        byte[] descriptor = RuntimeStore.read(zip, DESCRIPTOR_LIMIT);
        ZipEntry signatureEntry = zip.getNextEntry();
        if (signatureEntry == null || !signatureEntry.getName().equals("module.sig") || signatureEntry.isDirectory())
            throw new RuntimeStore.Failure(R.string.malformed);
        byte[] signature = RuntimeStore.read(zip, 1024);
        RuntimeStore.Game game = verify(store, descriptor, signature);
        if (expectedTitle != null && !expectedTitle.equals(game.title)) throw new RuntimeStore.Failure(R.string.unsupported);
        if (automatic != null) {
            RuntimeStore.Game prior = automatic.get(game.title);
            if (store.removed(game) || (prior != null && (store.ready(prior) || atLeastAsNew(prior, game)))) return null;
        }
        if (game.bcRequired) {
            int block = store.playbackBlock(game);
            if (block != 0) throw new RuntimeStore.Failure(block);
        }
        Map<String, JSONObject> files = new LinkedHashMap<>();
        JSONArray rows = new JSONObject(RuntimeStore.utf8(descriptor)).getJSONArray("module_files");
        long total = 0;
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.getJSONObject(i);
            String name = row.getString("path"), sha = row.getString("sha256");
            long size = row.getLong("size");
            if (!name.matches("(?:libdmhost\\.so|cover\\.png|overlay/[A-Za-z0-9_.-]+)")
                    || !RuntimeStore.safePath(name) || !sha.matches("[0-9a-f]{64}")
                    || size < 0 || size > FILE_LIMIT - total || files.put(name, row) != null)
                throw new RuntimeStore.Failure(R.string.malformed);
            total += size;
        }
        JSONObject nativeFile = files.get(LIBRARY);
        if (nativeFile == null || !game.hostHash.equals(nativeFile.getString("sha256")))
            throw new RuntimeStore.Failure(R.string.malformed);
        File title = new File(location(store), game.title);
        RuntimeStore.mkdir(title);
        if (title.getUsableSpace() < total + 64 * 1024 * 1024) throw new RuntimeStore.Failure(R.string.space);
        File stage = Files.createTempDirectory(title.toPath(), ".import-").toFile();
        try {
            for (ZipEntry entry; (entry = zip.getNextEntry()) != null; ) {
                JSONObject row = files.remove(entry.getName());
                if (row == null || entry.isDirectory()) throw new RuntimeStore.Failure(R.string.malformed);
                File file = new File(stage, entry.getName());
                RuntimeStore.mkdir(file.getParentFile());
                RuntimeStore.copyArtifact(zip, file, row.getLong("size"), row.getString("sha256"));
            }
            if (!files.isEmpty()) throw new RuntimeStore.Failure(R.string.malformed);
            Files.write(new File(stage, "module.json").toPath(), descriptor);
            Files.write(new File(stage, "module.sig").toPath(), signature);
            String identity = RuntimeStore.hex(RuntimeStore.digest().digest(descriptor));
            File destination = new File(title, identity);
            if (!destination.exists()) {
                if (!new File(stage, LIBRARY).setReadOnly()) throw new RuntimeStore.Failure(R.string.malformed);
                Files.move(stage.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE);
            }
            game.module = destination;
            library(game);
            if (activate) activate(game);
            return game;
        } finally {
            if (stage.exists()) RuntimeStore.deleteTree(stage);
        }
    }

    static void activate(RuntimeStore.Game game) throws IOException {
        RuntimeStore.writeAtomically(new File(game.module.getParentFile(), "current"),
            game.module.getName().getBytes(StandardCharsets.US_ASCII));
    }

    private static boolean atLeastAsNew(RuntimeStore.Game prior, RuntimeStore.Game candidate) {
        if (prior.gameVersion.equals(candidate.gameVersion)) return true;
        try {
            return Long.parseLong(prior.gameVersion.substring(1)) >= Long.parseLong(candidate.gameVersion.substring(1));
        } catch (NumberFormatException | IndexOutOfBoundsException invalid) {
            return false;
        }
    }

    static File library(RuntimeStore.Game game) throws IOException {
        File file = new File(game.module, LIBRARY);
        if (!file.isFile() || file.length() > FILE_LIMIT || Files.isSymbolicLink(file.toPath()))
            throw new RuntimeStore.Failure(R.string.module_signature);
        java.security.MessageDigest hash = RuntimeStore.digest();
        try (InputStream input = Files.newInputStream(file.toPath())) {
            byte[] buffer = new byte[65536];
            for (int n; (n = input.read(buffer)) != -1; ) hash.update(buffer, 0, n);
        }
        if (!game.hostHash.equals(RuntimeStore.hex(hash.digest()))) throw new RuntimeStore.Failure(R.string.module_signature);
        return file;
    }
}
