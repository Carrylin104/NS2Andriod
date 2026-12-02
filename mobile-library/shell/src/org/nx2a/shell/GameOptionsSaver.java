package org.nx2a.shell;

import android.os.Bundle;
import android.widget.Switch;
import java.io.IOException;

/** Persists one completed edit and rolls the control back if the write fails. */
final class GameOptionsSaver {
    interface Writer { void save(Bundle changes) throws IOException; }

    private final Writer writer;
    private final Runnable failure;

    GameOptionsSaver(Writer writer, Runnable failure) {
        this.writer = writer;
        this.failure = failure;
    }

    void choice(SettingsPage.Choice choice, String key, String[] values) {
        int[] current = {choice.selected()};
        choice.onChanged(next -> {
            if (current[0] == next) return;
            if (save(key, values[next])) current[0] = next;
            else choice.select(current[0]);
        });
    }

    void toggle(Switch control, String key) {
        boolean[] current = {control.isChecked()};
        control.setOnCheckedChangeListener((button, next) -> {
            if (current[0] == next) return;
            if (save(key, next ? "1" : "0")) current[0] = next;
            else control.setChecked(current[0]);
        });
    }

    Bitmask bitmask(String key, int value) { return new Bitmask(key, value); }

    final class Bitmask {
        private final String key;
        private int value;

        Bitmask(String key, int value) {
            this.key = key;
            this.value = value;
        }

        boolean enabled(int bits) { return (value & bits) != 0; }

        void bind(Switch control, int bits) {
            control.setOnCheckedChangeListener((button, checked) -> {
                if (enabled(bits) == checked) return;
                int next = checked ? value | bits : value & ~bits;
                if (save(key, Integer.toString(next))) value = next;
                else control.setChecked(enabled(bits));
            });
        }
    }

    private boolean save(String key, String value) {
        Bundle changes = new Bundle();
        changes.putString(key, value);
        try {
            writer.save(changes);
            return true;
        } catch (IOException error) {
            android.util.Log.w("NX2A", "Could not save a game option", error);
            failure.run();
            return false;
        }
    }

    static int index(String[] values, String stored, int fallback) {
        for (int i = 0; i < values.length; i++) if (values[i].equals(stored)) return i;
        return fallback;
    }
}
