package org.nx2a.shell;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.json.JSONException;
import org.json.JSONObject;

/** Atmosphère text and the original online catalogue, scoped to the game's main NSO build. */
final class CheatLibrary {
    private static final int MAX_TEXT = 2 * 1024 * 1024;
    private static final int MAX_WORDS = 0x8000;
    private static final int WORDS_PER_CHEAT = 0x2000;
    private static final String[] SOURCES = {"cheats", "cheats_gbatemp", "cheats_gfx"};
    private final RuntimeStore.Game game;
    private final File directory;

    static final class Entry {
        final String title, header;
        final List<String> lines = new ArrayList<>();
        final List<String> words = new ArrayList<>();
        boolean supported = true;
        Entry(String name, String header) { title = name; this.header = header; }
        boolean playable() { return supported && !words.isEmpty(); }
        boolean master() { return header.startsWith("{"); }
    }

    CheatLibrary(RuntimeStore store, RuntimeStore.Game game) {
        this.game = game;
        directory = new File(store.state(game), "cheats");
    }

    String build() {
        return game.buildId.matches("[a-fA-F0-9]{16,64}") ? game.buildId.substring(0, 16).toUpperCase(Locale.ROOT) : "";
    }

    File compiled() { return new File(directory, build() + ".active"); }
    private File sourceFile() { return new File(directory, build() + ".txt"); }
    private File choices() { return new File(directory, build() + ".selected"); }

    List<Entry> current() throws IOException {
        File file = sourceFile();
        if (!file.isFile()) return new ArrayList<>();
        try (InputStream source = Files.newInputStream(file.toPath())) {
            return analyze(RuntimeStore.utf8(RuntimeStore.read(source, MAX_TEXT)));
        }
    }

    void importText(String name, InputStream source) throws IOException {
        if (!name.equalsIgnoreCase(build() + ".txt")) throw new IOException("Cheat filename does not match the game build");
        replace(RuntimeStore.utf8(RuntimeStore.read(source, MAX_TEXT)));
    }

    void replace(String text) throws IOException {
        if (build().isEmpty() || parse(text).isEmpty()) throw new IOException("No cheat entries for this build");
        Files.deleteIfExists(compiled().toPath());
        Files.deleteIfExists(choices().toPath());
        RuntimeStore.writeAtomically(sourceFile(), text.getBytes(StandardCharsets.UTF_8));
    }

    void merge(String online) throws IOException {
        Map<String, Entry> entries = new LinkedHashMap<>();
        for (Entry entry : current()) entries.putIfAbsent(entry.header, entry);
        for (Entry entry : parse(online)) entries.putIfAbsent(entry.header, entry);
        StringBuilder output = new StringBuilder();
        for (Entry entry : entries.values()) {
            output.append(entry.header).append('\n').append(String.join("\n", entry.lines)).append("\n\n");
        }
        if (output.length() > MAX_TEXT) throw new IOException("Merged cheat catalog exceeds the size limit");
        replace(output.toString());
    }

    List<Entry> analyze(String text) throws IOException {
        return parse(text);
    }

    String fetch() throws IOException {
        if (build().isEmpty()) throw new IOException("Unknown game build");
        Map<String, String> merged = new LinkedHashMap<>();
        boolean available = false;
        for (String folder : SOURCES) {
            URL address = new URL("https://raw.githubusercontent.com/HamletDuFromage/switch-cheats-db/master/" + folder + "/" + game.title + ".json");
            HttpURLConnection request = (HttpURLConnection)address.openConnection();
            request.setConnectTimeout(3500);
            request.setReadTimeout(4500);
            request.setInstanceFollowRedirects(false);
            try {
                int status = request.getResponseCode();
                if (status == 404) { available = true; continue; }
                if (status != 200) continue;
                try (InputStream response = request.getInputStream()) {
                    JSONObject catalogue = new JSONObject(RuntimeStore.utf8(RuntimeStore.read(response, MAX_TEXT)));
                    available = true;
                    for (java.util.Iterator<String> keys = catalogue.keys(); keys.hasNext();) {
                        String key = keys.next();
                        if (!key.matches("(?i)[0-9a-f]{16,64}") || !key.substring(0, 16).equalsIgnoreCase(build())) continue;
                        JSONObject entries = catalogue.optJSONObject(key);
                        if (entries == null) continue;
                        java.util.TreeSet<String> names = new java.util.TreeSet<>();
                        for (java.util.Iterator<String> iterator = entries.keys(); iterator.hasNext();) names.add(iterator.next());
                        for (String name : names) {
                            String trimmed = name.trim();
                            String body = entries.optString(name).trim();
                            if (trimmed.isEmpty() || body.isEmpty() || trimmed.contains("\n") || trimmed.contains("\r")) continue;
                            String header = header(trimmed) ? trimmed : "[" + trimmed + "]";
                            merged.putIfAbsent(header, body.startsWith(header + "\n") ? body : header + "\n" + body);
                        }
                    }
                }
            } catch (JSONException | IOException error) {
                android.util.Log.w("NX2A", "Could not read cheat catalogue " + folder, error);
            } finally { request.disconnect(); }
        }
        if (!available) throw new IOException("The online cheat catalogue is unavailable");
        String text = String.join("\n\n", merged.values());
        if (text.getBytes(StandardCharsets.UTF_8).length > MAX_TEXT) throw new IOException("Online cheat catalog exceeds the size limit");
        return text;
    }

    static List<Entry> parse(String text) throws IOException {
        List<Entry> entries = new ArrayList<>();
        Entry current = null;
        for (String raw : text.replace("\ufeff", "")
                .replaceAll("(?m)(^|[ \\t])([0-9a-fA-F]{8})(?=[\\[{])", "$1$2\n").split("\\R")) {
            String line = raw.trim();
            if (line.isEmpty()) continue;
            if (line.equals("20000001") && current != null && current.words.isEmpty()) continue;
            if (header(line)) {
                if (line.length() > 256 || entries.size() >= 256) throw new IOException("Too many or oversized cheat names");
                current = new Entry(line.substring(1, line.length() - 1), line);
                entries.add(current);
            } else if (current != null && !line.startsWith("#") && !line.startsWith("//")) {
                current.lines.add(line);
                String[] words = line.split("\\s+");
                if (current.words.size() + words.length > WORDS_PER_CHEAT) current.supported = false;
                for (String word : words) {
                    if (word.matches("(?i)[0-9a-f]{8}") && current.words.size() < WORDS_PER_CHEAT)
                        current.words.add(word);
                    else current.supported = false;
                }
            }
        }
        return entries;
    }

    private static boolean header(String line) {
        return line.length() > 2 && ((line.startsWith("[") && line.endsWith("]")) || (line.startsWith("{") && line.endsWith("}")));
    }

    boolean[] selected(int count) throws IOException {
        boolean[] enabled = new boolean[count];
        File file = choices();
        if (!file.isFile() || file.length() > 4096) return enabled;
        try (InputStream input = Files.newInputStream(file.toPath())) {
            for (String item : RuntimeStore.utf8(RuntimeStore.read(input, 4096)).split("\\s+")) {
                if (!item.matches("[0-9]{1,3}")) continue;
                int index = Integer.parseInt(item);
                if (index < count) enabled[index] = true;
            }
        }
        return enabled;
    }

    void apply(List<Entry> entries, boolean[] enabled, boolean master) throws IOException {
        StringBuilder active = new StringBuilder("NX2ACHEATS2 ").append(build()).append('\n');
        StringBuilder indexes = new StringBuilder();
        Map<String, Integer> counts = new LinkedHashMap<>();
        int words = 0;
        for (int i = 0; i < entries.size(); i++) {
            Entry entry = entries.get(i);
            int occurrence = counts.merge(entry.title, 1, Integer::sum);
            if (!entry.playable() || (!enabled[i] && !entry.master())) continue;
            if (words + entry.words.size() > MAX_WORDS) throw new IOException("Too many cheat instructions selected");
            words += entry.words.size();
            if (!entry.master()) indexes.append(i).append('\n');
            String name = entry.title + (occurrence > 1 ? " #" + occurrence : "");
            while (name.getBytes(StandardCharsets.UTF_8).length > 255) name = name.substring(0, name.offsetByCodePoints(name.length(), -1));
            active.append(entry.master() ? 1 : 0).append(' ').append(entry.words.size()).append(' ')
                .append(name).append('\n');
            for (String word : entry.words) active.append(word).append('\n');
        }
        if (master && words > 0) RuntimeStore.writeAtomically(compiled(), active.toString().getBytes(StandardCharsets.UTF_8));
        else Files.deleteIfExists(compiled().toPath());
        RuntimeStore.writeAtomically(choices(), indexes.toString().getBytes(StandardCharsets.US_ASCII));
    }

    File forLaunch() throws IOException {
        File file = compiled();
        if (file.isFile()) {
            try (InputStream input = Files.newInputStream(file.toPath())) {
                if (RuntimeStore.utf8(input.readNBytes(11)).equals("NX2ACHEATS2")) return file;
            }
            List<Entry> entries = current();
            apply(entries, selected(entries.size()), true);
        }
        return file;
    }

    void appendScan(String name, int region, int width, long offset, long value) throws IOException {
        String title = name.trim();
        if (title.isEmpty() || title.length() > 128 || title.matches(".*[\\[\\]{}\\p{Cc}].*")
                || offset < 0 || offset >= (1L << 40)) throw new IOException("Invalid scan result");
        String text = "";
        File source = sourceFile();
        if (source.isFile()) {
            try (InputStream input = Files.newInputStream(source.toPath())) {
                text = RuntimeStore.utf8(RuntimeStore.read(input, MAX_TEXT)).stripTrailing() + "\n\n";
            }
        }
        int instruction = (width << 24) | (region << 20) | (int)(offset >>> 32);
        String words = String.format(Locale.ROOT, "%08X %08X ", instruction, (int)offset);
        words += width == 8 ? String.format(Locale.ROOT, "%08X %08X", (int)(value >>> 32), (int)value)
            : String.format(Locale.ROOT, "%08X", (int)value);
        byte[] updated = (text + "[" + title + "]\n" + words + "\n").getBytes(StandardCharsets.UTF_8);
        if (updated.length > MAX_TEXT || parse(RuntimeStore.utf8(updated)).size() > 256)
            throw new IOException("Cheat file too large");
        RuntimeStore.writeAtomically(source, updated);
    }
}
