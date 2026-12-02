package org.nx2a.shell;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

final class CloudSaves {
    private static final String BUNDLE = "save.dmsync";
    enum Choice { ASK, PHONE, CLOUD }

    static final class Result {
        final boolean conflict;
        final String phone, cloud;
        final long phoneDate, cloudDate;
        Result(boolean conflict, String phone, String cloud, long phoneDate, long cloudDate) {
            this.conflict = conflict;
            this.phone = phone;
            this.cloud = cloud;
            this.phoneDate = phoneDate;
            this.cloudDate = cloudDate;
        }
    }

    static Result sync(Context context, RuntimeStore store, RuntimeStore.Game game, Uri location, Choice choice, Result observed) throws IOException {
        if (location == null) return new Result(false, "", "", 0, 0);
        ContentResolver resolver = context.getContentResolver();
        String root = DocumentsContract.getTreeDocumentId(location);
        Path state = store.state(game).toPath();
        Files.createDirectories(state);
        Path scratch = Files.createTempDirectory(state, ".cloud-");
        try {
            Uri folder = titleFolder(resolver, location, root, game.title);
            Uri remote = find(resolver, location, DocumentsContract.getDocumentId(folder), BUNDLE);
            Path localFile = scratch.resolve("local.dmsync");
            Path remoteState = Files.createDirectory(scratch.resolve("remote"));
            DmsyncArchive.Snapshot phone = DmsyncArchive.pack(state, game.title, localFile);
            DmsyncArchive.Snapshot cloud = remote == null ? null : read(resolver, remote, game.title, remoteState);
            String remoteHash = cloud == null ? "" : cloud.hash;
            File ledger = state.resolve("save.sync").toFile();
            String base = readBase(ledger);
            boolean conflicts = !phone.hash.equals(remoteHash) && !phone.hash.isEmpty()
                && (remoteHash.isEmpty() ? !base.isEmpty() : !phone.hash.equals(base) && !remoteHash.equals(base));
            if (observed != null && (!phone.hash.equals(observed.phone) || !remoteHash.equals(observed.cloud))) choice = Choice.ASK;
            if (conflicts && choice == Choice.ASK) {
                return new Result(true, phone.hash, remoteHash, phone.saved, cloud == null ? 0 : cloud.saved);
            }
            String finished = phone.hash;
            if (!phone.hash.equals(remoteHash)) {
                boolean pull = cloud != null && (choice == Choice.CLOUD || (choice == Choice.ASK && (phone.hash.isEmpty() || phone.hash.equals(base))));
                if (pull) {
                    requireCurrent(resolver, location, folder, remote, remoteHash, game.title, scratch);
                    SaveArchives.replaceSnapshot(state, remoteState);
                    finished = remoteHash;
                } else if (!phone.hash.isEmpty()) {
                    publish(resolver, location, folder, remote, remoteHash, game.title, localFile, phone.hash, scratch);
                }
            }
            RuntimeStore.writeAtomically(ledger, ("base\t" + finished + "\n").getBytes(StandardCharsets.US_ASCII));
            return new Result(false, finished, finished, 0, 0);
        } catch (RuntimeException error) {
            throw new IOException("Cloud folder is unavailable", error);
        } finally {
            RuntimeStore.deleteTree(scratch.toFile());
        }
    }

    private static String readBase(File ledger) throws IOException {
        if (!ledger.isFile() || ledger.length() > 8192) return "";
        for (String line : Files.readAllLines(ledger.toPath(), StandardCharsets.US_ASCII)) {
            if (line.matches("base\t[0-9a-f]{32}")) return line.substring(5);
        }
        return "";
    }

    private static Uri titleFolder(ContentResolver resolver, Uri tree, String root, String title) throws IOException {
        if (root.equals(title) || root.endsWith("/" + title) || root.endsWith(":" + title)) {
            return DocumentsContract.buildDocumentUriUsingTree(tree, root);
        }
        Uri existing = find(resolver, tree, root, title);
        if (existing != null) return existing;
        Uri folder = DocumentsContract.createDocument(resolver, DocumentsContract.buildDocumentUriUsingTree(tree, root),
            Document.MIME_TYPE_DIR, title);
        if (folder == null || !folder.equals(find(resolver, tree, root, title))) throw new IOException("Could not create the cloud title folder");
        return folder;
    }

    private static Uri find(ContentResolver resolver, Uri tree, String folder, String name) throws IOException {
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, folder);
        String[] columns = {Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME};
        Uri found = null;
        try (Cursor cursor = resolver.query(children, columns, null, null, null)) {
            if (cursor == null) throw new IOException("Could not list saves in the cloud folder");
            while (cursor.moveToNext()) {
                if (!name.equals(cursor.getString(1))) continue;
                if (found != null) throw new IOException("Duplicate filenames in the cloud folder");
                found = DocumentsContract.buildDocumentUriUsingTree(tree, cursor.getString(0));
            }
            android.os.Bundle extras = cursor.getExtras();
            if (extras != null && extras.getBoolean(DocumentsContract.EXTRA_LOADING, false)) {
                throw new IOException("Cloud folder is still loading");
            }
        }
        return found;
    }

    private static DmsyncArchive.Snapshot read(ContentResolver resolver, Uri file, String title, Path destination) throws IOException {
        try (InputStream input = resolver.openInputStream(file)) {
            if (input == null) throw new IOException("Could not open the cloud archive");
            return DmsyncArchive.read(input, title, destination);
        }
    }

    private static void requireCurrent(ContentResolver resolver, Uri tree, Uri folder, Uri previous, String hash, String title, Path scratch) throws IOException {
        Uri current = find(resolver, tree, DocumentsContract.getDocumentId(folder), BUNDLE);
        if (!java.util.Objects.equals(previous, current)) throw new IOException("Cloud progress changed during sync");
        if (current != null) {
            Path verification = Files.createTempDirectory(scratch, "verify-");
            if (!hash.equals(read(resolver, current, title, verification).hash)) throw new IOException("Cloud progress changed during sync");
        }
    }

    private static void publish(ContentResolver resolver, Uri tree, Uri folder, Uri previous, String previousHash,
                                String title, Path local, String expected, Path scratch) throws IOException {
        String nonce = UUID.randomUUID().toString();
        Uri upload = DocumentsContract.createDocument(resolver, folder, "application/octet-stream", "upload-" + nonce + ".dmsync");
        if (upload == null) throw new IOException("Could not create a pending cloud save");
        Uri backup = null;
        boolean renamed = false;
        try {
            try (OutputStream output = resolver.openOutputStream(upload, "wt")) {
                if (output == null) throw new IOException("Could not write the cloud save");
                Files.copy(local, output);
            }
            if (!expected.equals(read(resolver, upload, title, Files.createTempDirectory(scratch, "uploaded-")).hash)) {
                throw new IOException("Cloud upload verification failed");
            }
            requireCurrent(resolver, tree, folder, previous, previousHash, title, scratch);
            if (previous != null) {
                backup = DocumentsContract.renameDocument(resolver, previous, "previous-" + previousHash + "-" + nonce + ".dmsync");
                if (backup == null) throw new IOException("Cloud folder cannot preserve the previous save");
            }
            Uri sent = DocumentsContract.renameDocument(resolver, upload, BUNDLE);
            renamed = sent != null;
            if (!renamed || !sent.equals(find(resolver, tree, DocumentsContract.getDocumentId(folder), BUNDLE))) {
                throw new IOException("Cloud folder could not publish the new save");
            }
        } finally {
            if (!renamed) {
                try {
                    if (backup != null && find(resolver, tree, DocumentsContract.getDocumentId(folder), BUNDLE) == null) {
                        DocumentsContract.renameDocument(resolver, backup, BUNDLE);
                    }
                } catch (IOException | RuntimeException ignored) { /* The prior version remains in the provider as a backup. */ }
                try { DocumentsContract.deleteDocument(resolver, upload); }
                catch (IOException | RuntimeException ignored) { /* The staging name will never be selected as the cloud save. */ }
            }
        }
    }
}
