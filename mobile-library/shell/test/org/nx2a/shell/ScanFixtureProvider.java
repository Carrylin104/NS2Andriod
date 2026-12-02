package org.nx2a.shell;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract.Document;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;

public final class ScanFixtureProvider extends ContentProvider {
    @Override public boolean onCreate() { return true; }

    @Override public Cursor query(Uri uri, String[] projection, String selection, String[] args, String sort) {
        MatrixCursor cursor = new MatrixCursor(projection);
        String parent = uri.getPathSegments().get(uri.getPathSegments().size() - 2);
        if ("games".equals(parent)) {
            cursor.addRow(new Object[]{"nested", "Nested games", Document.MIME_TYPE_DIR, 0L});
            cursor.addRow(new Object[]{"slot1", "First.NX2AGAME", "application/zip", 1L});
        } else if ("nested".equals(parent)) {
            cursor.addRow(new Object[]{"slot2", "Second.nx2agame", "application/zip", 2L});
            cursor.addRow(new Object[]{"raw", "Fixture.xci", "application/octet-stream", 1L});
        }
        return cursor;
    }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        String id = uri.getLastPathSegment();
        if (!"slot1".equals(id) && !"slot2".equals(id)) throw new FileNotFoundException();
        int slot = "slot1".equals(id) ? 1 : 2;
        File data = new File(getContext().getCacheDir(), "scan-slot" + slot);
        try (InputStream archive = getContext().getAssets().open("test/F10000000000000" + slot + "-v0.nx2agame")) {
            Files.copy(archive, data.toPath(), StandardCopyOption.REPLACE_EXISTING);
            return ParcelFileDescriptor.open(data, ParcelFileDescriptor.MODE_READ_ONLY);
        } catch (IOException error) {
            throw new FileNotFoundException(error.toString());
        }
    }

    @Override public String getType(Uri uri) { return "application/zip"; }
    @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri uri, String selection, String[] args) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] args) {
        throw new UnsupportedOperationException();
    }
}
