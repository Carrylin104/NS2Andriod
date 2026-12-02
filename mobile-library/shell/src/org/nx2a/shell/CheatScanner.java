package org.nx2a.shell;

import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.IOException;
import java.util.Locale;

final class CheatScanner {
    private static final int[] WIDTHS = {1, 2, 4, 8, 4, 8};
    private final GameActivity activity;
    private final CheatLibrary library;
    private GameQuickPanel dialog;
    private int regionSelected, typeSelected = 2;
    private EditText value;
    private TextView search, filter;
    private LinearLayout results;
    private int previousRegion = -1, previousType = -1;

    CheatScanner(GameActivity activity, CheatLibrary library) {
        this.activity = activity;
        this.library = library;
    }

    void show() {
        dialog = new GameQuickPanel(activity, R.string.cheat_scan);
        LinearLayout content = dialog.column();
        addChoices(content, new String[]{activity.getString(R.string.cheat_main_data), activity.getString(R.string.cheat_heap)},
            2, regionSelected, next -> regionSelected = next);
        addChoices(content, new String[]{"u8", "u16", "u32", "u64", "f32", "f64"}, 3, typeSelected, next -> typeSelected = next);
        value = dialog.field(R.string.cheat_scan_value);
        content.addView(value, dialog.spaced(4, 10));
        LinearLayout actions = new LinearLayout(activity);
        search = dialog.action(R.string.cheat_scan, true, () -> scan(false));
        filter = dialog.action(R.string.cheat_filter, false, () -> scan(true));
        setEnabled(filter, false);
        actions.addView(search, chipLayout(false));
        actions.addView(filter, chipLayout(true));
        content.addView(actions);
        results = dialog.column();
        content.addView(results);
        dialog.configureSheet(content, R.string.done, dialog::dismiss, R.string.cheats, () -> {
            dialog.dismiss();
            activity.openCheatMenu();
        });
        dialog.show();
    }

    private void addChoices(LinearLayout parent, String[] labels, int columns, int selected,
                            java.util.function.IntConsumer apply) {
        TextView[] chips = new TextView[labels.length];
        for (int i = 0; i < labels.length; i += columns) {
            LinearLayout row = new LinearLayout(activity);
            for (int col = 0; col < columns && i + col < labels.length; col++) {
                int index = i + col;
                chips[index] = dialog.action(labels[index], index == selected, () -> {
                    apply.accept(index);
                    for (int k = 0; k < chips.length; k++) dialog.selectAction(chips[k], k == index);
                });
                row.addView(chips[index], chipLayout(col > 0));
            }
            parent.addView(row, dialog.spaced(0, dialog.dp(5)));
        }
    }

    private LinearLayout.LayoutParams chipLayout(boolean gap) {
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(0, -2, 1);
        if (gap) size.setMarginStart(dialog.dp(6));
        return size;
    }

    private void setEnabled(TextView action, boolean enabled) {
        action.setEnabled(enabled);
        action.setAlpha(enabled ? 1f : 0.42f);
    }

    private long parsed(String input, int type) {
        String text = input.trim();
        if (type == 4) return Float.floatToRawIntBits(Float.parseFloat(text)) & 0xffffffffL;
        if (type == 5) return Double.doubleToRawLongBits(Double.parseDouble(text));
        long target = text.startsWith("0x") || text.startsWith("0X")
            ? Long.parseUnsignedLong(text.substring(2), 16) : Long.parseUnsignedLong(text);
        int bits = WIDTHS[type] * 8;
        if (bits < 64 && target >>> bits != 0) throw new NumberFormatException();
        return target;
    }

    private void scan(boolean refine) {
        int region = regionSelected, type = typeSelected;
        if (refine && (region != previousRegion || type != previousType)) {
            value.setError(activity.getString(R.string.cheat_scan_reselect));
            return;
        }
        long target;
        try { target = parsed(value.getText().toString(), type); }
        catch (NumberFormatException invalid) { value.setError(activity.getString(R.string.cheat_bad_value)); return; }
        setEnabled(search, false);
        setEnabled(filter, false);
        results.removeAllViews();
        note(activity.getString(R.string.cheat_scanning));
        new Thread(() -> {
            long[] matches;
            try { matches = activity.scanHostCheats(region, WIDTHS[type], target, refine); }
            catch (LinkageError error) { matches = new long[0]; }
            long[] output = matches;
            activity.runOnUiThread(() -> display(region, type, target, output));
        }, "nx2a-memory-search").start();
    }

    private void display(int region, int type, long target, long[] matches) {
        if (activity.isFinishing() || !dialog.isShowing()) return;
        setEnabled(search, true);
        results.removeAllViews();
        if (matches == null || matches.length < 2) {
            note(activity.getString(R.string.cheats_error));
            return;
        }
        previousRegion = region;
        previousType = type;
        setEnabled(filter, matches[0] > 0);
        note(activity.getString(R.string.cheat_matches, matches[0], matches.length - 2));
        if (matches[1] != 0) note(activity.getString(R.string.cheat_scan_partial));
        for (int i = 2; i < matches.length; i++) {
            long offset = matches[i];
            String label = activity.getString(region == 0 ? R.string.cheat_main_data : R.string.cheat_heap);
            TextView match = dialog.action(String.format(Locale.ROOT, "%s + 0x%X", label, offset), false,
                () -> create(region, type, offset, target));
            results.addView(match, dialog.spaced(0, dialog.dp(5)));
        }
    }

    private void create(int region, int type, long offset, long target) {
        GameQuickPanel entry = new GameQuickPanel(activity, R.string.cheat_create);
        LinearLayout form = entry.column();
        EditText name = entry.field(R.string.cheat_name), content = entry.field(R.string.cheat_scan_value);
        if (type == 4) content.setText(Float.toString(Float.intBitsToFloat((int)target)));
        else if (type == 5) content.setText(Double.toString(Double.longBitsToDouble(target)));
        else content.setText(Long.toUnsignedString(target));
        form.addView(name, entry.spaced(0, entry.dp(8)));
        form.addView(content);
        entry.configureSheet(form, R.string.save_settings, () -> {
            try {
                long replacement = parsed(content.getText().toString(), type);
                library.appendScan(name.getText().toString(), region, WIDTHS[type], offset, replacement);
                entry.dismiss();
                dialog.dismiss();
                activity.openCheatMenu();
            } catch (NumberFormatException invalid) {
                content.setError(activity.getString(R.string.cheat_bad_value));
            } catch (IOException invalid) {
                name.setError(activity.getString(R.string.cheats_error));
            }
        }, android.R.string.cancel, entry::dismiss);
        entry.show();
    }

    private void note(String message) {
        results.addView(dialog.note(message));
    }
}
