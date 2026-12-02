package org.nx2a.common;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;

/** The limited set of host-generated lines safe to put in a game report. */
public final class RuntimeLog {
    private static final int HEAD_BYTES = 32768;
    private static final int TAIL_BYTES = 32768;
    private static final String[] PREFIXES = {
        "[runtime] ", "[launch options] ", "[vk] GPU ", "[vk] active driver: ", "[vk] driver fallback: ",
        "[vk] [perf] picture: ", "[perf] presentation rate: ", "[vk] frame generation: ", "[mod] managed RomFS overlay enabled"
    };

    private RuntimeLog() {}

    public static ArrayList<String> summary(File path) {
        String[] entries = new String[PREFIXES.length];
        if (path.isFile()) try (RandomAccessFile file = new RandomAccessFile(path, "r")) {
            long size = file.length();
            int startBytes = (int) Math.min(size, HEAD_BYTES);
            scan(file, 0, startBytes, entries);
            if (size > startBytes) {
                long start = Math.max(0, size - TAIL_BYTES);
                scan(file, start, (int) (size - start), entries);
            }
        } catch (IOException ignored) {
            // A game can rotate its log while the library opens the report.
        }
        ArrayList<String> result = new ArrayList<>();
        for (String row : entries) if (row != null) result.add(row);
        return result;
    }

    private static void scan(RandomAccessFile file, long start, int length, String[] entries) throws IOException {
        byte[] bytes = new byte[length];
        file.seek(start);
        file.readFully(bytes);
        String[] lines = new String(bytes, StandardCharsets.UTF_8).split("\n", -1);
        for (int i = start == 0 ? 0 : 1; i + 1 < lines.length; ++i) {
            String line = lines[i];
            if (!line.startsWith("[dm] ") || line.length() > 512) continue;
            int stampEnd = line.indexOf("s ", 5);
            if (stampEnd < 0 || stampEnd > 32 || !line.substring(5, stampEnd).trim().matches("[0-9]+\\.[0-9]+")) continue;
            String detail = line.substring(stampEnd + 2).trim();
            for (int category = 0; category < PREFIXES.length; ++category) {
                if (!detail.startsWith(PREFIXES[category])) continue;
                if (detail.indexOf('\t') == -1 && !detail.contains("://") && !detail.contains("/data/")
                        && !detail.contains("/storage/") && !detail.contains("/sdcard/") && !detail.contains(":\\"))
                    entries[category] = detail;
                break;
            }
        }
    }
}
