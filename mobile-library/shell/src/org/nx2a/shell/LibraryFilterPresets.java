package org.nx2a.shell;

import java.util.Iterator;
import org.json.JSONException;
import org.json.JSONObject;

final class LibraryFilterPresets {
    static final String KEY = "filter_presets";
    static final int MAX_NAME = 40;
    static final int MAX_QUERY = 200;
    static final int MAX_PRESETS = 30;

    final String collection;
    final String query;
    final boolean favoritesOnly;
    final int kind;
    final int progress;

    LibraryFilterPresets(String collection, String query, boolean favoritesOnly, int kind, int progress) {
        this.collection = collection;
        this.query = query;
        this.favoritesOnly = favoritesOnly;
        this.kind = kind;
        this.progress = progress;
    }

    static boolean validName(String name) {
        return !name.trim().isEmpty() && name.length() <= MAX_NAME && !name.matches("(?s).*\\p{Cntrl}.*");
    }

    JSONObject toJson() throws JSONException {
        return new JSONObject().put("collection", collection == null ? "" : collection)
            .put("query", query).put("favorites", favoritesOnly).put("kind", kind).put("progress", progress);
    }

    private static LibraryFilterPresets fromJson(JSONObject data) throws JSONException {
        Object collection = data.get("collection");
        Object query = data.get("query");
        Object favorites = data.get("favorites");
        Object kind = data.get("kind");
        Object progress = data.get("progress");
        if (!(collection instanceof String) || !((String)collection).isEmpty() && !validName((String)collection)
                || !(query instanceof String) || ((String)query).length() > MAX_QUERY
                || !(favorites instanceof Boolean)
                || !(kind instanceof Integer) || (Integer)kind < 0 || (Integer)kind > 4
                || !(progress instanceof Integer) || (Integer)progress < -1 || (Integer)progress > 4) {
            throw new JSONException("Invalid library filters");
        }
        String group = (String)collection;
        return new LibraryFilterPresets(group.isEmpty() ? null : group, (String)query,
            (Boolean)favorites, (Integer)kind, (Integer)progress);
    }

    static JSONObject decode(String text) throws JSONException {
        JSONObject presets = new JSONObject(text);
        if (presets.length() > MAX_PRESETS) throw new JSONException("Too many filter presets");
        for (Iterator<String> names = presets.keys(); names.hasNext();) {
            String name = names.next();
            if (!validName(name)) throw new JSONException("Invalid filter preset name");
            fromJson(presets.getJSONObject(name));
        }
        return presets;
    }

    static LibraryFilterPresets get(JSONObject presets, String name) throws JSONException {
        return fromJson(presets.getJSONObject(name));
    }

    static boolean renameCollection(JSONObject presets, String original, String renamed) throws JSONException {
        boolean changed = false;
        for (Iterator<String> names = presets.keys(); names.hasNext();) {
            JSONObject filters = presets.getJSONObject(names.next());
            if (original.equals(filters.optString("collection"))) {
                filters.put("collection", renamed);
                changed = true;
            }
        }
        return changed;
    }
}
