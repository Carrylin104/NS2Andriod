package org.nx2a.shell;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class Switch2Library {
    private static final Pattern PACKAGE_SUFFIX = Pattern.compile("\\s+\\[[0-9A-Fa-f]{16}\\]\\s*\\[([vV][0-9]+)\\]\\s*\\z");

    static final class Entry {
        final Uri uri;
        final String name, key, displayName, packageVersion;
        Entry(String uri, String name) {
            this.uri = Uri.parse(uri);
            this.name = name;
            key = "nup_" + RuntimeStore.hex(RuntimeStore.digest().digest(uri.getBytes(StandardCharsets.UTF_8)));
            Matcher suffix = PACKAGE_SUFFIX.matcher(name);
            if (suffix.find() && suffix.start() > 0) {
                displayName = name.substring(0, suffix.start());
                packageVersion = suffix.group(1);
            } else {
                displayName = name;
                packageVersion = "";
            }
        }
    }

    private final Context context;
    private final SharedPreferences prefs;

    Switch2Library(Context context) {
        this.context = context;
        prefs = context.getSharedPreferences("switch2_library", 0);
    }

    void remember(Uri document, String name) {
        prefs.edit().putString(document.toString(), name.replaceFirst("(?i)\\.nup$", "")).apply();
    }

    boolean accessible(Entry entry) {
        return context.getContentResolver().getPersistedUriPermissions().stream()
            .anyMatch(permission -> permission.isReadPermission() && permission.getUri().equals(entry.uri));
    }

    int count() {
        return (int) prefs.getAll().values().stream().filter(String.class::isInstance).count();
    }

    List<Entry> entries() {
        List<Entry> result = new ArrayList<>();
        prefs.getAll().forEach((uri, name) -> {
            if (name instanceof String) result.add(new Entry(uri, (String)name));
        });
        java.text.Collator collator = java.text.Collator.getInstance();
        result.sort(Comparator.comparing((Entry entry) -> entry.displayName, collator)
            .thenComparing(entry -> entry.name, collator));
        return result;
    }
}
