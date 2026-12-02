package org.nx2a.shell;

import android.content.ContentResolver;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.json.JSONException;

final class GameFolder {
    static final class Scan {
        final Map<String, RuntimeStore.Game> imported = new LinkedHashMap<>();
        int rawGames, failed;
    }

    private static final class Archive {
        final Uri uri;
        final long modified;
        final boolean module;

        Archive(Uri uri, long modified, boolean module) {
            this.uri = uri;
            this.modified = modified;
            this.module = module;
        }
    }

    static Scan scan(ContentResolver resolver, Uri tree, RuntimeStore store, Map<String, RuntimeStore.Game> catalog)
            throws IOException {
        Scan result = new Scan();
        List<Archive> archives = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        ArrayDeque<String> pending = new ArrayDeque<>();
        pending.add(DocumentsContract.getTreeDocumentId(tree));
        String[] columns = {Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE,
            Document.COLUMN_LAST_MODIFIED};
        while (!pending.isEmpty()) {
            String parent = pending.remove();
            if (!seen.add(parent)) continue;
            Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parent);
            try (Cursor cursor = resolver.query(children, columns, null, null, null)) {
                if (cursor == null) throw new IOException("Cannot list game folder");
                while (cursor.moveToNext()) {
                    String id = cursor.getString(0);
                    if (id == null) continue;
                    if (Document.MIME_TYPE_DIR.equals(cursor.getString(2))) {
                        pending.add(id);
                    } else {
                        String name = cursor.getString(1);
                        if (name == null) continue;
                        name = name.toLowerCase(Locale.ROOT);
                        boolean module = name.endsWith(".nx2amodule");
                        if (module || name.endsWith(".nx2agame")) {
                            archives.add(new Archive(DocumentsContract.buildDocumentUriUsingTree(tree, id),
                                cursor.getLong(3), module));
                        } else if (name.endsWith(".nsp") || name.endsWith(".xci") || name.endsWith(".nsz")
                                || name.endsWith(".xcz")) result.rawGames++;
                    }
                }
            }
        }
        archives.sort(Comparator.comparing((Archive file) -> !file.module)
            .thenComparing(Comparator.comparingLong((Archive file) -> file.modified).reversed())
            .thenComparing(file -> file.uri.toString()));
        for (Archive archive : archives) {
            try (InputStream input = resolver.openInputStream(archive.uri)) {
                if (input == null) throw new IOException("Missing game archive");
                RuntimeStore.Game game = store.installAutomatic(input, catalog);
                if (game == null) continue;
                catalog.put(game.title, game);
                result.imported.put(game.title, game);
            } catch (IOException | JSONException | SecurityException error) {
                android.util.Log.w("NX2A", "Folder archive could not be imported", error);
                result.failed++;
            }
        }
        return result;
    }
}
