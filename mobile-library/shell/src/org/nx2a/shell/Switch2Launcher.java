package org.nx2a.shell;

import android.content.ClipData;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.provider.DocumentsContract;

final class Switch2Launcher {
    private static final String PACKAGE = "com.swap2native";
    private static final String SOURCE =
        "https://github.com/mamcjr/Swap2-Native/releases/tag/v0.2.0.2-beta";
    private static final ComponentName LAUNCH = new ComponentName(PACKAGE, PACKAGE + ".Launch");

    private Switch2Launcher() {}

    static Intent library(PackageManager packages) {
        return packages.getLaunchIntentForPackage(PACKAGE);
    }

    static boolean available(PackageManager packages) {
        try {
            ActivityInfo activity = packages.getActivityInfo(LAUNCH, 0);
            return activity.exported && activity.enabled;
        } catch (PackageManager.NameNotFoundException error) {
            return false;
        }
    }

    static Intent source() {
        return new Intent(Intent.ACTION_VIEW, Uri.parse(SOURCE));
    }

    static Intent open(Uri document, String displayName) {
        if (!isLocalNup(document, displayName)) return null;
        // The public Launch alias has no intent filter. Open has an ACTION_VIEW filter for file managers.
        Intent intent = new Intent(Intent.ACTION_VIEW, document).setComponent(LAUNCH)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        intent.setClipData(ClipData.newRawUri("Switch 2 game", document));
        return intent;
    }

    static boolean isLocalNup(Uri document, String displayName) {
        if (document == null || !"content".equals(document.getScheme())) return false;
        String id;
        try {
            id = DocumentsContract.getDocumentId(document);
        } catch (IllegalArgumentException error) {
            return false;
        }
        int colon = id.indexOf(':');
        for (String part : id.substring(colon + 1).split("/"))
            if ("..".equals(part)) return false;
        String authority = document.getAuthority();
        boolean namedNup = displayName != null && displayName.endsWith(".nup");
        // The pinned release resolves local SAF paths and some system MediaStore IDs.
        if ("com.android.externalstorage.documents".equals(authority)) {
            return id.endsWith(".nup") && colon > 0
                && id.substring(0, colon).matches("primary|home|[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}");
        }
        if ("com.android.providers.downloads.documents".equals(authority)) {
            if (id.matches("msf:[0-9]{1,18}")) return namedNup;
            return id.endsWith(".nup") && (id.startsWith("raw:/storage/") || id.startsWith("raw:/sdcard/")
                || id.startsWith("msf:/storage/") || id.startsWith("msf:/sdcard/"));
        }
        return "com.android.providers.media.documents".equals(authority)
            && id.matches("document:[0-9]{1,18}") && namedNup;
    }
}
