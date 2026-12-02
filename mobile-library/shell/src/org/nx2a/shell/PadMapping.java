package org.nx2a.shell;

import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.Switch;
import android.widget.TextView;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

final class PadMapping {
    private static final String[] BUTTONS = {"A", "B", "X", "Y", "L", "R", "ZL", "ZR", "Up", "Down", "Left", "Right", "LS", "RS", "Plus", "Minus"};
    private static final int[] GROUPS = {R.string.pad_face, R.string.pad_shoulders, R.string.pad_dpad, R.string.pad_more};
    private static final String NONE = "none";
    private static final String INHERIT = "inherit";
    private static final List<String> OUTPUTS = new ArrayList<>(Arrays.asList(BUTTONS));
    static { OUTPUTS.add(NONE); }

    private static File file(RuntimeStore store, RuntimeStore.Game game) {
        return new File(game == null ? store.root : store.state(game), "pad-map.txt");
    }

    private static File profileFile(RuntimeStore store, int profile) {
        return profile == 0 ? file(store, null) : new File(store.root, "pad-profile-" + profile + ".txt");
    }

    private static Map<String, String> read(RuntimeStore store, RuntimeStore.Game game) throws IOException {
        return read(file(store, game));
    }

    private static Map<String, String> read(File file) throws IOException {
        Map<String, String> settings = new LinkedHashMap<>();
        if (!file.isFile()) return settings;
        if (file.length() > 8192) throw new IOException("Controller settings are too large");
        return parse(Files.readAllLines(file.toPath(), StandardCharsets.UTF_8));
    }

    private static Map<String, String> parse(List<String> lines) {
        Map<String, String> settings = new LinkedHashMap<>();
        for (String line : lines) {
            int split = line.indexOf('=');
            if (split < 1) continue;
            String key = line.substring(0, split), value = line.substring(split + 1);
            if ((Arrays.asList(BUTTONS).contains(key) && OUTPUTS.contains(value))
                    || ("merge".equals(key) && "1".equals(value))
                    || ("profile".equals(key) && value.matches("[0-3]"))
                    || ("deadzone".equals(key) && value.matches("[0-3]"))) settings.put(key, value);
        }
        return settings;
    }

    static String validatedBackup(String source) throws IOException {
        if (source.length() > 8192) throw new IOException("Controller settings are too large");
        List<String> rows = new ArrayList<>();
        for (String line : source.split("\\R")) if (!line.trim().isEmpty()) rows.add(line);
        Map<String, String> values = parse(rows);
        if (rows.size() != values.size()) throw new IOException("Invalid controller mapping");
        StringBuilder result = new StringBuilder();
        values.forEach((key, value) -> result.append(key).append('=').append(value).append('\n'));
        return result.toString();
    }

    static String environment(RuntimeStore store, RuntimeStore.Game game) throws IOException {
        Map<String, String> own = read(store, game);
        Map<String, String> used = read(profileFile(store, setting(own, "profile", 0)));
        used.putAll(own);
        List<String> pairs = new ArrayList<>();
        for (String button : BUTTONS) {
            String output = used.get(button);
            if (output != null && !button.equals(output)) pairs.add(button + "=" + output);
        }
        return String.join(",", pairs);
    }

    static boolean merge(RuntimeStore store) throws IOException {
        return "1".equals(read(store, null).get("merge"));
    }

    private static int setting(Map<String, String> entries, String key, int fallback) {
        return entries.containsKey(key) ? Integer.parseInt(entries.get(key)) : fallback;
    }

    static int deadZone(RuntimeStore store, RuntimeStore.Game game) throws IOException {
        Map<String, String> own = read(store, game);
        Map<String, String> defaults = read(profileFile(store, setting(own, "profile", 0)));
        return new int[]{8, 12, 22, 30}[setting(own, "deadzone", setting(defaults, "deadzone", 1))];
    }

    static void show(ShellActivity activity, RuntimeStore store, RuntimeStore.Game game) {
        show(activity, store, game, 0);
    }

    private static void show(ShellActivity activity, RuntimeStore store, RuntimeStore.Game game, int editProfile) {
        final Map<String, String> defaults, saved;
        int gameProfile;
        try {
            File target = game == null ? profileFile(store, editProfile) : file(store, game);
            saved = read(target);
            gameProfile = setting(saved, "profile", 0);
            defaults = game == null ? saved : read(profileFile(store, gameProfile));
        } catch (IOException error) {
            activity.feedback(R.string.options_error);
            return;
        }
        boolean global = game == null;
        CharSequence[] profiles = activity.getResources().getTextArray(R.array.pad_profile_names);
        SettingsPage page = editProfile == 0 ? new SettingsPage(activity, R.string.pad_mapping)
            : new SettingsPage(activity, profiles[editProfile]);
        if (global && editProfile == 0) page.action(R.string.pad_profiles, true, () -> {
            SettingsPage picker = new SettingsPage(activity, R.string.pad_profiles);
            for (int i = 1; i < profiles.length; i++) {
                int profile = i;
                picker.action(profiles[i], true, () -> show(activity, store, null, profile));
            }
            activity.showSettingsPage(picker);
        });
        SettingsPage.Choice profile = global ? null
            : page.choice(R.string.pad_profiles, R.array.pad_profile_names, gameProfile);
        SettingsPage.Choice deadzone = page.choice(R.string.pad_deadzone, R.array.pad_deadzone_levels,
            setting(saved, "deadzone", setting(defaults, "deadzone", 1)));
        Switch merge = global && editProfile == 0 ? page.toggle(R.string.pad_merge, defaults.containsKey("merge")) : null;
        Map<String, String> selected = new LinkedHashMap<>();
        Map<String, TextView> rows = new LinkedHashMap<>();
        TextView reset = page.action(R.string.reset_defaults, true, () -> {
            if (merge != null) merge.setChecked(false);
            deadzone.select(1);
            rows.forEach((button, row) -> {
                String value = global ? button : INHERIT;
                selected.put(button, value);
                setOutput(row, outputLabel(activity, value, defaults.getOrDefault(button, button)));
            });
        });
        reset.setCompoundDrawablesRelative(null, null, null, null);
        for (int i = 0; i < BUTTONS.length; i++) {
            if (i % 4 == 0) page.section(GROUPS[i / 4]);
            String button = BUTTONS[i];
            String fallback = defaults.getOrDefault(button, button);
            String current = saved.getOrDefault(button, global ? button : INHERIT);
            selected.put(button, current);
            TextView value = mappingRow(activity, page, button, outputLabel(activity, current, fallback));
            View row = (View) value.getParent();
            row.setOnClickListener(view -> selectOutput(activity, button, selected.get(button),
                    global ? null : defaults.getOrDefault(button, button), output -> {
                        selected.put(button, output);
                        setOutput(value, outputLabel(activity, output, defaults.getOrDefault(button, button)));
                    }));
            rows.put(button, value);
        }
        if (profile != null) profile.onChanged(index -> {
            try {
                Map<String, String> chosen = read(profileFile(store, index));
                defaults.clear();
                defaults.putAll(chosen);
                if (!saved.containsKey("deadzone")) deadzone.select(setting(defaults, "deadzone", 1));
                rows.forEach((button, row) ->
                    setOutput(row, outputLabel(activity, selected.get(button), defaults.getOrDefault(button, button))));
            } catch (IOException error) {
                activity.feedback(R.string.options_error);
            }
        });
        page.footer(R.string.save_settings, () -> {
            StringBuilder text = new StringBuilder();
            if (merge != null && merge.isChecked()) text.append("merge=1\n");
            if (profile != null) text.append("profile=").append(profile.selected()).append('\n');
            text.append("deadzone=").append(deadzone.selected()).append('\n');
            selected.forEach((button, output) -> {
                if (!INHERIT.equals(output) && (!global || !button.equals(output))) {
                    text.append(button).append('=').append(output).append('\n');
                }
            });
            try {
                RuntimeStore.writeAtomically(global ? profileFile(store, editProfile) : file(store, game),
                    text.toString().getBytes(StandardCharsets.UTF_8));
                page.dismiss();
                activity.feedback(R.string.options_saved);
            } catch (IOException error) {
                activity.feedback(R.string.options_error);
            }
        });
        activity.showSettingsPage(page);
    }

    private static TextView mappingRow(ShellActivity activity, SettingsPage page, String button, String output) {
        LauncherColors colors = activity.launcherColors();
        LinearLayout row = new LinearLayout(activity);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(activity.dp(56));
        row.setPaddingRelative(activity.dp(16), activity.dp(10), activity.dp(16), activity.dp(10));
        row.setFocusable(true);
        row.setBackground(buttonBackground(activity, 0));
        row.setContentDescription(label(activity, button));
        row.setStateDescription(output);
        row.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View view, AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(view, info);
                info.setClassName(Button.class.getName());
            }
        });

        TextView name = new TextView(activity);
        name.setText(label(activity, button));
        name.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        name.setTextColor(colors.text);
        name.setTextSize(16);
        name.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        row.addView(name);

        TextView value = new TextView(activity);
        value.setText(output);
        value.setTextColor(colors.muted);
        value.setTextSize(14);
        value.setGravity(Gravity.END);
        value.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams valueParams = new LinearLayout.LayoutParams(0, -2, 1);
        valueParams.setMarginStart(activity.dp(12));
        row.addView(value, valueParams);

        ImageView forward = new ImageView(activity);
        forward.setImageResource(R.drawable.settings_forward);
        forward.setImageTintList(ColorStateList.valueOf(colors.muted));
        forward.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(activity.dp(20), activity.dp(20));
        iconParams.setMarginStart(activity.dp(10));
        row.addView(forward, iconParams);
        page.item(row);
        return value;
    }

    private static void selectOutput(ShellActivity activity, String button, String selected,
                                     String fallback, Consumer<String> onSelected) {
        String title = activity.getString(R.string.pad_select_output, label(activity, button));
        SettingsPage picker = new SettingsPage(activity, title);
        Consumer<String> choose = output -> {
            onSelected.accept(output);
            picker.dismiss();
        };
        if (fallback != null) {
            LinearLayout row = outputRow(activity);
            addOutput(activity, row, outputLabel(activity, INHERIT, fallback), INHERIT.equals(selected),
                    () -> choose.accept(INHERIT));
            picker.item(row);
        }
        int columns = activity.getResources().getConfiguration().fontScale > 1.3f ? 2 : 4;
        for (int group = 0; group < GROUPS.length; group++) {
            picker.section(GROUPS[group]);
            for (int i = 0; i < 4; i += columns) {
                LinearLayout row = outputRow(activity);
                for (int j = 0; j < columns; j++) {
                    String output = BUTTONS[group * 4 + i + j];
                    addOutput(activity, row, label(activity, output), output.equals(selected), () -> choose.accept(output));
                }
                picker.item(row);
            }
        }
        LinearLayout row = outputRow(activity);
        addOutput(activity, row, label(activity, NONE), NONE.equals(selected), () -> choose.accept(NONE));
        picker.item(row);
        activity.showSettingsPage(picker);
    }

    private static LinearLayout outputRow(ShellActivity activity) {
        LinearLayout row = new LinearLayout(activity);
        row.setPadding(activity.dp(8), activity.dp(8), activity.dp(8), activity.dp(8));
        return row;
    }

    private static void addOutput(ShellActivity activity, LinearLayout row, String label, boolean selected, Runnable choose) {
        LauncherColors colors = activity.launcherColors();
        RadioButton option = new RadioButton(activity);
        option.setButtonDrawable(null);
        option.setAllCaps(false);
        option.setText(label);
        option.setTextSize(16);
        option.setTextColor(selected ? colors.accent : colors.text);
        option.setGravity(Gravity.CENTER);
        option.setMinWidth(0);
        option.setMinimumHeight(activity.dp(48));
        option.setPadding(activity.dp(4), activity.dp(8), activity.dp(4), activity.dp(8));
        option.setChecked(selected);
        option.setBackground(buttonBackground(activity, 12));
        option.setOnClickListener(view -> choose.run());
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1);
        params.setMargins(activity.dp(3), 0, activity.dp(3), 0);
        row.addView(option, params);
    }

    private static RippleDrawable buttonBackground(ShellActivity activity, int radius) {
        LauncherColors colors = activity.launcherColors();
        StateListDrawable states = new StateListDrawable();
        GradientDrawable focused = shape(activity, radius, colors.background, colors.accent);
        focused.setStroke(activity.dp(2), colors.accent);
        states.addState(new int[] {android.R.attr.state_focused}, focused);
        states.addState(new int[] {android.R.attr.state_checked}, shape(activity, radius, colors.selection, colors.accent));
        states.addState(new int[0], shape(activity, radius, Color.TRANSPARENT, radius == 0 ? Color.TRANSPARENT : colors.outline));
        return new RippleDrawable(ColorStateList.valueOf(colors.ripple), states, shape(activity, radius, Color.WHITE, Color.TRANSPARENT));
    }

    private static GradientDrawable shape(ShellActivity activity, int radius, int fill, int outline) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(fill);
        shape.setCornerRadius(activity.dp(radius));
        shape.setStroke(activity.dp(1), outline);
        return shape;
    }

    private static void setOutput(TextView view, String output) {
        view.setText(output);
        ((View) view.getParent()).setStateDescription(output);
    }

    private static String outputLabel(ShellActivity activity, String value, String fallback) {
        return INHERIT.equals(value) ? activity.getString(R.string.pad_inherit, label(activity, fallback)) : label(activity, value);
    }

    private static String label(ShellActivity activity, String button) {
        switch (button) {
            case NONE: return activity.getString(R.string.pad_none);
            case "Plus": return "+";
            case "Minus": return "−";
            case "Up": return "↑";
            case "Down": return "↓";
            case "Left": return "←";
            case "Right": return "→";
            default: return button;
        }
    }
}
