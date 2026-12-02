package org.nx2a.shell;

import android.content.ContentResolver;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

final class AutoPortJob {
    static final int MAX_INPUTS = 64;
    private static final long LIMIT = 64L * 1024 * 1024 * 1024;
    private static final long RESERVE = 64L * 1024 * 1024;
    private static final Pattern TITLE_TAG = Pattern.compile("\\[01[0-9a-fA-F]{14}\\]");
    private static final Pattern VERSION_TAG = Pattern.compile("\\[[vV][0-9]{1,10}\\]");
    final File directory;
    final String name;

    private AutoPortJob(File directory, String name) {
        this.directory = directory;
        this.name = name;
    }

    static String extension(String name) {
        int point = name.lastIndexOf('.');
        String suffix = name.substring(point + 1).toLowerCase(Locale.ROOT);
        return point >= 0 && suffix.matches("nsp|xci|nsz|xcz") ? suffix : "";
    }

    static String fileName(ContentResolver resolver, Uri uri) {
        try (Cursor fields = resolver.query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (fields != null && fields.moveToFirst() && !fields.isNull(0)) return fields.getString(0);
        } catch (IllegalArgumentException | SecurityException ignored) {
        }
        return uri.getLastPathSegment() == null ? "" : uri.getLastPathSegment();
    }

    static AutoPortJob current(File root) {
        if (root == null) return null;
        File[] jobs = root.listFiles(file -> file.getName().matches("[0-9a-f]{32}") && file.isDirectory());
        if (jobs == null) return null;
        for (File job : jobs) {
            try (InputStream input = Files.newInputStream(new File(job, "request.json").toPath())) {
                JSONObject request = new JSONObject(RuntimeStore.utf8(RuntimeStore.read(input, 32768)));
                int version = request.optInt("version");
                if (version == 1 || version == 2) return new AutoPortJob(job, request.getString("name"));
            } catch (IOException | JSONException error) {
                android.util.Log.w("NX2A", "Ignoring an unreadable automatic port request", error);
            }
        }
        return null;
    }

    static synchronized void stage(File root, ContentResolver resolver, Uri uri, String name)
            throws IOException, JSONException {
        stage(root, resolver, List.of(uri), List.of(name), false);
    }

    static synchronized AutoPortJob stage(File root, ContentResolver resolver, List<Uri> uris)
            throws IOException, JSONException {
        if (uris.isEmpty() || uris.size() > MAX_INPUTS) throw new RuntimeStore.Failure(R.string.autoport_bad_package);
        return stage(root, resolver, uris,
            uris.stream().map(uri -> fileName(resolver, uri)).collect(java.util.stream.Collectors.toList()), true);
    }

    private static AutoPortJob stage(File root, ContentResolver resolver, List<Uri> uris, List<String> names, boolean baseFirst)
            throws IOException, JSONException {
        for (String name : names)
            if (extension(name).isEmpty()) throw new RuntimeStore.Failure(R.string.autoport_bad_package);
        File stage = prepare(root);
        try {
            long budget = Math.min(LIMIT, Math.max(0, stage.getUsableSpace() - RESERVE));
            JSONArray inputs = new JSONArray();
            byte[] buffer = new byte[1024 * 1024];
            for (int index = 0; index < uris.size(); index++) {
                String name = names.get(index);
                String extension = extension(name);
                long size = 0;
                File copy = new File(stage, "input-" + index + "." + extension);
                try (InputStream input = resolver.openInputStream(uris.get(index));
                     OutputStream output = Files.newOutputStream(copy.toPath())) {
                    if (input == null) throw new IOException("Game document unavailable");
                    for (int count; (count = input.read(buffer)) != -1; ) {
                        if (count > budget - size) throw new RuntimeStore.Failure(R.string.space);
                        output.write(buffer, 0, count);
                        size += count;
                    }
                }
                if (size == 0) throw new RuntimeStore.Failure(R.string.autoport_bad_package);
                budget -= size;
                inputs.put(new JSONObject().put("name", packageTags(name)).put("extension", extension).put("size", size));
            }
            return publish(root, stage, new JSONObject().put("version", 2).put("source", "phone")
                .put("name", label(names.get(0))).put("inputs", inputs).put("base_first", baseFirst));
        } finally {
            if (stage.exists()) RuntimeStore.deleteTree(stage);
        }
    }

    static synchronized void stagePc(File root, String title, String name) throws IOException, JSONException {
        if (!title.matches("01[0-9A-F]{11}000")) throw new RuntimeStore.Failure(R.string.autoport_bad_package);
        File stage = prepare(root);
        try {
            publish(root, stage, new JSONObject().put("version", 2).put("source", "pc")
                .put("name", label(name)).put("title_id", title));
        } finally {
            if (stage.exists()) RuntimeStore.deleteTree(stage);
        }
    }

    private static File prepare(File root) throws IOException {
        if (root == null) throw new RuntimeStore.Failure(R.string.autoport_storage);
        RuntimeStore.mkdir(root);
        AutoPortJob prior = current(root);
        if (prior != null) {
            if (!prior.finished(prior.status())) throw new RuntimeStore.Failure(R.string.autoport_busy);
            RuntimeStore.deleteTree(prior.directory);
        }
        File stage = new File(root, ".staging");
        RuntimeStore.deleteTree(stage);
        RuntimeStore.mkdir(stage);
        return stage;
    }

    private static String label(String name) {
        String safe = name.replaceAll("[\\p{Cc}\\p{Cf}]", " ");
        return safe.substring(0, Math.min(100, safe.length()));
    }

    private static String packageTags(String name) {
        Matcher title = TITLE_TAG.matcher(name);
        Matcher version = VERSION_TAG.matcher(name);
        return (title.find() ? title.group() : "") + (version.find() ? version.group().toLowerCase(Locale.ROOT) : "");
    }

    private static AutoPortJob publish(File root, File stage, JSONObject request) throws IOException {
        byte[] bytes = request.toString().getBytes(StandardCharsets.UTF_8);
        if (bytes.length > 32768) throw new RuntimeStore.Failure(R.string.autoport_bad_package);
        Files.write(new File(stage, "request.json").toPath(), bytes);
        File directory = new File(root, UUID.randomUUID().toString().replace("-", ""));
        Files.move(stage.toPath(), directory.toPath(), StandardCopyOption.ATOMIC_MOVE);
        return new AutoPortJob(directory, request.optString("name"));
    }

    String status() {
        try (InputStream input = Files.newInputStream(new File(directory, "status").toPath())) {
            return RuntimeStore.utf8(RuntimeStore.read(input, 64)).trim();
        } catch (IOException error) {
            return "queued";
        }
    }

    JSONObject progress(String state) {
        try (InputStream input = Files.newInputStream(new File(directory, "progress.json").toPath())) {
            JSONObject data = new JSONObject(RuntimeStore.utf8(RuntimeStore.read(input, 8192)));
            return state.equals(data.optString("state")) ? data : null;
        } catch (IOException | JSONException error) {
            return null;
        }
    }

    boolean finished(String state) {
        switch (state) {
            case "installed":
            case "bad_package":
            case "selection_mismatch":
            case "unsupported":
            case "gpu_bc_required":
            case "failed":
            case "space":
            case "import_failed":
            case "older":
            case "send_blocked":
                return true;
            default:
                return false;
        }
    }

    boolean waiting(String state) {
        return "queued".equals(state) || "missing_keys".equals(state);
    }

    void cancel() throws IOException {
        if (!waiting(status())) return;
        File cancelled = new File(directory.getParentFile(), ".cancelled-" + directory.getName());
        Files.move(directory.toPath(), cancelled.toPath(), StandardCopyOption.ATOMIC_MOVE);
        RuntimeStore.deleteTree(cancelled);
    }

    RuntimeStore.Game install(RuntimeStore store) throws IOException, JSONException {
        try (InputStream host = Files.newInputStream(new File(directory, "host.nx2amodule").toPath());
             InputStream game = Files.newInputStream(new File(directory, "game.nx2agame").toPath())) {
            return store.installPort(host, game);
        }
    }

    void complete(String state) throws IOException {
        RuntimeStore.writeAtomically(new File(directory, "status"), state.getBytes(StandardCharsets.US_ASCII));
        if (!state.equals("space") && !state.equals("import_failed")) {
            Files.deleteIfExists(new File(directory, "host.nx2amodule").toPath());
            Files.deleteIfExists(new File(directory, "game.nx2agame").toPath());
        }
    }

    boolean canRetry(String state) {
        return "send_blocked".equals(state) || ("space".equals(state) || "import_failed".equals(state))
            && new File(directory, "host.nx2amodule").isFile() && new File(directory, "game.nx2agame").isFile();
    }

    synchronized void retry() throws IOException {
        String state = status();
        if (!canRetry(state)) throw new IOException("Reusable import data is unavailable");
        String next = "send_blocked".equals(state) ? "send_retry" : "ready";
        RuntimeStore.writeAtomically(new File(directory, "status"), next.getBytes(StandardCharsets.US_ASCII));
    }
}
