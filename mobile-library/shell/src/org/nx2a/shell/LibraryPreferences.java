package org.nx2a.shell;

import android.content.ContentResolver;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ImageDecoder;
import android.net.Uri;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import android.os.Bundle;
import java.util.List;

final class LibraryPreferences {
    private final Context context;
    private final RuntimeStore store;

    LibraryPreferences(Context context, RuntimeStore store) {
        this.context = context;
        this.store = store;
    }

    File cover(RuntimeStore.Game game) { return new File(store.state(game), "cover.webp"); }

    Bitmap artwork(RuntimeStore.Game game) {
        Bitmap custom = BitmapFactory.decodeFile(cover(game).getPath());
        if (custom != null) return custom;
        if (game.module != null) {
            Bitmap bundled = BitmapFactory.decodeFile(new File(game.module, "cover.png").getPath());
            if (bundled != null) return bundled;
        }
        try (InputStream asset = context.getAssets().open("runtime/" + game.title + "/cover.png")) {
            return BitmapFactory.decodeStream(asset);
        } catch (IOException unavailable) {
            return null;
        }
    }

    Bitmap coverPhoto(Uri uri) throws IOException {
        ContentResolver resolver = context.getContentResolver();
        return ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri), (decoder, image, source) -> {
            int width = image.getSize().getWidth();
            int height = image.getSize().getHeight();
            int sample = Math.max(1, (Math.max(width, height) + 1099) / 1100);
            decoder.setTargetSampleSize(sample);
            decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
        });
    }

    void changeCover(RuntimeStore.Game game, Bitmap bitmap) throws IOException {
        writeCover(cover(game), bitmap);
    }

    static void writeCover(File output, Bitmap bitmap) throws IOException {
        RuntimeStore.mkdir(output.getParentFile());
        File staging = File.createTempFile("cover-", ".tmp", output.getParentFile());
        try {
            try (FileOutputStream stream = new FileOutputStream(staging)) {
                if (!bitmap.compress(Bitmap.CompressFormat.WEBP_LOSSY, 90, stream)) throw new IOException("Cover encoding failed");
            }
            Files.move(staging.toPath(), output.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(staging.toPath());
        }
    }

    List<String> options(RuntimeStore.Game game) throws IOException {
        File settings = new File(store.state(game), "settings.txt");
        if (!settings.isFile()) settings = new File(store.data(game), "settings.txt");
        return readOptions(settings);
    }

    String launchOption(RuntimeStore.Game game, String key) throws IOException {
        String environment = org.nx2a.common.LaunchOptions.environmentKey(key);
        List<String> overrides = readOptions(new File(store.state(game), "launch-options.env"));
        String value = option(overrides, environment, null);
        return value != null ? value : option(readOptions(new File(store.data(game), "env.txt")), environment, "");
    }

    void saveLaunchOption(RuntimeStore.Game game, String key, String value) throws IOException {
        org.nx2a.common.LaunchOptions.validate(key, value);
        File file = new File(store.state(game), "launch-options.env");
        String environment = org.nx2a.common.LaunchOptions.environmentKey(key);
        List<String> rows = readOptions(file);
        rows.removeIf(row -> row.startsWith(environment + "="));
        if (!value.isEmpty()) rows.add(environment + "=" + value);
        RuntimeStore.writeAtomically(file, (String.join("\n", rows) + "\n").getBytes(StandardCharsets.UTF_8));
    }

    private static List<String> readOptions(File settings) throws IOException {
        if (!settings.isFile()) return new ArrayList<>();
        if (settings.length() > 128 * 1024) throw new IOException("Settings file exceeds the size limit");
        return Files.readAllLines(settings.toPath(), StandardCharsets.UTF_8);
    }

    static String option(List<String> rows, String key, String fallback) {
        String value = fallback;
        for (String row : rows) if (row.startsWith(key + "=")) value = row.substring(key.length() + 1).trim();
        return value;
    }

    void restoreLaunchGraphics(RuntimeStore.Game game) throws IOException {
        List<String> defaults = readOptions(new File(store.data(game), "settings.txt"));
        Bundle settings = new Bundle();
        for (String key : new String[]{"docked", "fps", "aspect", "sr", "sharpness", "fxaa", "framegen"}) {
            settings.putString(key, option(defaults, key, ""));
        }
        save(game, settings);
    }

    void save(RuntimeStore.Game game, Bundle settings) throws IOException {
        List<String> rows = options(game);
        for (String key : settings.keySet()) {
            rows.removeIf(row -> row.startsWith(key + "="));
            String value = settings.getString(key, "");
            if (!value.isEmpty()) rows.add(key + "=" + value);
        }
        RuntimeStore.writeAtomically(new File(store.state(game), "settings.txt"),
            (String.join("\n", rows) + "\n").getBytes(StandardCharsets.UTF_8));
    }
}
