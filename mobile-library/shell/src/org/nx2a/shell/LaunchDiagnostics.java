package org.nx2a.shell;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Bundle;
import java.io.File;
import java.io.IOException;
import java.util.List;
import org.nx2a.common.RuntimeLog;

final class LaunchDiagnostics {
    static final int DATA = 0, ACTIVITY = 1, HOST = 2, GAME = 3;
    private static final int[] LABELS = {
        R.string.diagnostics_data, R.string.diagnostics_activity, R.string.diagnostics_host, R.string.diagnostics_game
    };
    private final Context context;
    private final SharedPreferences prefs;

    LaunchDiagnostics(Context context) {
        this.context = context;
        prefs = context.getSharedPreferences("launch_diagnostics", 0);
    }

    void record(RuntimeStore.Game game, int phase, int reason, int status) {
        record(game, phase, reason, status, System.currentTimeMillis());
    }

    void record(RuntimeStore.Game game, int phase, int reason, int status, long date) {
        if (game == null || date <= prefs.getLong("date_" + game.title, 0)) return;
        prefs.edit().putInt("phase_" + game.title, phase).putInt("reason_" + game.title, reason)
            .putInt("status_" + game.title, status).putLong("date_" + game.title, date).apply();
    }

    String details(RuntimeStore.Game game) {
        int phase = prefs.getInt("phase_" + game.title, -1);
        if (phase < 0 || phase >= LABELS.length) return context.getString(R.string.diagnostics_empty);
        long date = prefs.getLong("date_" + game.title, 0);
        String message = context.getString(LABELS[phase]) + "\n"
            + android.text.format.DateUtils.formatDateTime(context, date,
                android.text.format.DateUtils.FORMAT_SHOW_DATE | android.text.format.DateUtils.FORMAT_SHOW_TIME);
        int reason = prefs.getInt("reason_" + game.title, -1);
        if (reason >= 0) message += "\n" + context.getString(R.string.diagnostics_exit, reason,
            prefs.getInt("status_" + game.title, 0));
        return message;
    }

    String runtime(RuntimeStore.Game game, RuntimeStore store, InstalledPorts ports) {
        List<String> rows;
        if (game.port == null) {
            rows = RuntimeLog.summary(new File(store.data(game), "log.txt"));
        } else {
            if (!game.port.graphics) return "";
            try {
                Bundle recent = ports.call(game.port, "shell.diagnose.v1", null);
                record(game, GAME, recent.getInt("reason"), recent.getInt("status"), recent.getLong("date"));
                rows = recent.getStringArrayList("runtime_log");
            } catch (IOException | RuntimeException error) {
                android.util.Log.w("NX2A", "Could not read the game's runtime information", error);
                return "";
            }
        }
        return rows == null || rows.isEmpty() ? "" : String.join("\n", rows);
    }

    boolean failedSince(RuntimeStore.Game game, InstalledPorts ports, long since) {
        if (game.port == null || !game.port.graphics) return false;
        try {
            Bundle exit = ports.call(game.port, "shell.diagnose.v1", null);
            long date = exit.getLong("date");
            if (date < since || date == 0) return false;
            record(game, GAME, exit.getInt("reason"), exit.getInt("status"), date);
            return true;
        } catch (IOException | RuntimeException unavailable) {
            android.util.Log.w("NX2A", "Could not check the game's exit", unavailable);
            return false;
        }
    }

    String report(RuntimeStore.Game game, RuntimeStore store, InstalledPorts ports) {
        String runtime = runtime(game, store, ports);
        if (!runtime.isEmpty()) runtime = "\n\n" + context.getString(R.string.diagnostics_runtime) + "\n" + runtime;
        return context.getString(R.string.diagnostics) + "\n\n" + game.name + "\n"
            + game.title + "  " + game.version + "\n"
            + Build.MODEL + "  Android " + Build.VERSION.RELEASE + "\n\n" + details(game) + runtime + "\n";
    }
}
