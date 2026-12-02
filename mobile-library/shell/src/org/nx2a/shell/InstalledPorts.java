package org.nx2a.shell;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ProviderInfo;
import android.content.pm.ResolveInfo;
import android.content.pm.Signature;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import java.io.IOException;
import java.io.InputStream;
import java.util.LinkedHashMap;
import java.util.Map;
import org.json.JSONException;
import org.json.JSONObject;
import org.nx2a.common.DriverPackages;

/** Discover prepared ports from the identity embedded in their signed APKs. */
final class InstalledPorts {
    private static final String PLAY = "org.nx2a.action.PLAY_PORT";
    private static final String PROVIDER = "org.nx2a.library.bridge.PortStatusProvider";
    private final Context context;

    InstalledPorts(Context context) { this.context = context; }

    static final class Port {
        final ComponentName component;
        final String title, name, version;
        final long versionCode;
        final boolean adjustFps, renderScale, graphics, romfsMods, shaders, customDriver, packagedDriver, compatibilityLaunch;

        Port(ComponentName component, String title, String name, PackageInfo apk, JSONObject metadata) {
            this.component = component;
            this.title = title;
            this.name = name;
            version = apk.versionName;
            versionCode = apk.getLongVersionCode();
            adjustFps = metadata.optBoolean("adjust_fps");
            renderScale = metadata.optBoolean("render_scale");
            graphics = metadata.optBoolean("graphics");
            romfsMods = metadata.optBoolean("romfs_mods");
            shaders = metadata.optBoolean("shaders");
            customDriver = metadata.optBoolean("custom_driver");
            packagedDriver = !metadata.optString("packaged_driver").isEmpty();
            compatibilityLaunch = metadata.optBoolean("compatibility_launch");
        }

        Intent launch() {
            return new Intent(PLAY).addCategory(Intent.CATEGORY_DEFAULT).setComponent(component)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        }

        Uri status() {
            return Uri.parse("content://" + component.getPackageName() + ".nx2a.status");
        }
    }

    Map<String, RuntimeStore.Game> discover() throws IOException {
        Map<String, RuntimeStore.Game> games = new LinkedHashMap<>();
        if (PcPairing.isPreview(context)) return games;
        String expectedSigner, shellSigner;
        try (InputStream asset = context.getAssets().open("port-signer.txt")) {
            expectedSigner = RuntimeStore.utf8(RuntimeStore.read(asset, 64));
        }
        PackageManager packages = context.getPackageManager();
        try {
            shellSigner = signer(packages.getPackageInfo(context.getPackageName(), PackageManager.GET_SIGNING_CERTIFICATES));
        } catch (PackageManager.NameNotFoundException unavailable) {
            throw new IOException("Library signer unavailable", unavailable);
        }
        Intent filter = new Intent(PLAY).addCategory(Intent.CATEGORY_DEFAULT);
        for (ResolveInfo entry : packages.queryIntentActivities(filter, PackageManager.MATCH_DEFAULT_ONLY)) {
            String pkg = entry.activityInfo.packageName;
            String name = entry.activityInfo.name;
            if (!entry.activityInfo.exported || pkg.equals(context.getPackageName())) continue;
            try {
                PackageInfo apk = packages.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES);
                if (!expectedSigner.equals(signer(apk))) continue;
                ProviderInfo provider = packages.resolveContentProvider(pkg + ".nx2a.status", 0);
                if (provider == null || !pkg.equals(provider.packageName) || !PROVIDER.equals(provider.name)) continue;
                JSONObject metadata;
                try (InputStream asset = packages.getResourcesForApplication(pkg).getAssets().open("nx2a-library.json")) {
                    metadata = new JSONObject(RuntimeStore.utf8(RuntimeStore.read(asset, 4096)));
                }
                String title = metadata.optString("title_id");
                if (metadata.optInt("schema") != 1 || !pkg.equals(metadata.optString("package"))
                        || !shellSigner.equals(metadata.optString("shell_signer_sha256"))
                        || !title.matches("[0-9A-F]{16}") || apk.versionName == null) continue;
                Port port = new Port(new ComponentName(pkg, name), title, entry.loadLabel(packages).toString(), apk, metadata);
                RuntimeStore.Game old = games.get(title);
                if (old == null || port.versionCode > old.port.versionCode) games.put(title, new RuntimeStore.Game(port));
            } catch (PackageManager.NameNotFoundException | IOException | JSONException
                    | SecurityException | IllegalArgumentException unavailable) {
                // It may have been removed during discovery, or built without shell integration.
            }
        }
        return games;
    }

    private static String signer(PackageInfo apk) {
        Signature[] signatures = apk.signingInfo.getApkContentsSigners();
        return signatures.length == 1 ? RuntimeStore.hex(RuntimeStore.digest().digest(signatures[0].toByteArray())) : "";
    }

    Bundle options(Port port) throws IOException { return call(port, "shell.read.v1", null); }

    void save(Port port, Bundle options) throws IOException { call(port, "shell.write.v1", options); }

    void selectDriver(Port port, String selection, DriverPackages.Entry entry) throws IOException {
        Bundle request = new Bundle();
        request.putString("selection", selection);
        if (entry == null) {
            call(port, "shell.driver.v2", request);
            return;
        }
        try (ParcelFileDescriptor archive = ParcelFileDescriptor.open(entry.archive, ParcelFileDescriptor.MODE_READ_ONLY)) {
            request.putParcelable("archive", archive);
            call(port, "shell.driver.v2", request);
        }
    }

    Bundle mods(Port port) throws IOException { return call(port, "shell.mods.read.v1", null); }

    void importMod(Port port, ParcelFileDescriptor archive, String name) throws IOException {
        Bundle request = new Bundle();
        request.putParcelable("archive", archive);
        request.putString("name", name);
        call(port, "shell.mods.import.v1", request);
    }

    void setModEnabled(Port port, boolean enabled) throws IOException {
        Bundle request = new Bundle();
        request.putBoolean("enabled", enabled);
        call(port, "shell.mods.enable.v1", request);
    }

    void deleteMod(Port port) throws IOException { call(port, "shell.mods.delete.v1", null); }

    Bundle call(Port port, String method, Bundle options) throws IOException {
        try {
            Bundle result = context.getContentResolver().call(port.status(), method, null, options);
            if (result != null) return result;
            throw new IOException("Game settings unavailable");
        } catch (SecurityException | IllegalArgumentException unavailable) {
            throw new IOException("Game settings unavailable", unavailable);
        }
    }

    Bitmap artwork(Port port) {
        try {
            Drawable icon = context.getPackageManager().getActivityIcon(port.component);
            Bitmap image = Bitmap.createBitmap(216, 216, Bitmap.Config.ARGB_8888);
            icon.setBounds(0, 0, image.getWidth(), image.getHeight());
            icon.draw(new Canvas(image));
            return image;
        } catch (PackageManager.NameNotFoundException unavailable) {
            return null;
        }
    }
}
