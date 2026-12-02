package org.nx2a.shell;

import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.format.DateFormat;
import android.text.format.DateUtils;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.text.NumberFormat;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.time.format.TextStyle;
import java.time.temporal.WeekFields;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

final class PlayHistory {
    private static final int MAX_SESSIONS = 2048;
    private static final int MATCH = LinearLayout.LayoutParams.MATCH_PARENT;
    private static final int WRAP = LinearLayout.LayoutParams.WRAP_CONTENT;
    private final ShellActivity activity;
    private final RuntimeStore store;
    private final SharedPreferences history;
    private final LauncherColors colors;
    private final Typeface regular;
    private final Typeface semibold;

    PlayHistory(ShellActivity activity, RuntimeStore store) {
        this.activity = activity;
        this.store = store;
        history = activity.getSharedPreferences("play_history", android.content.Context.MODE_PRIVATE);
        colors = activity.launcherColors();
        regular = Typeface.createFromAsset(activity.getAssets(), "Manrope.ttf");
        semibold = Typeface.create(regular, 650, false);
    }

    private JSONArray sessions() {
        try { return new JSONArray(history.getString("sessions", "[]")); }
        catch (JSONException error) { return new JSONArray(); }
    }

    void record(String title, long from, long duration) {
        try {
            JSONArray old = sessions();
            JSONArray retained = new JSONArray();
            for (int i = Math.max(0, old.length() - MAX_SESSIONS + 1); i < old.length(); i++) {
                JSONObject row = old.optJSONObject(i);
                if (row != null && !(title.equals(row.optString("title")) && from == row.optLong("start"))) retained.put(row);
            }
            retained.put(new JSONObject().put("title", title).put("start", from).put("duration", duration));
            history.edit().putString("sessions", retained.toString()).apply();
        } catch (JSONException error) {
            android.util.Log.w("NX2A", "Could not store gameplay activity", error);
        }
    }

    void show() {
        JSONArray recorded = sessions();
        Map<String, Entry> titles = new LinkedHashMap<>();
        Map<LocalDate, Long> days = new LinkedHashMap<>();
        long millis = 0;
        int total = 0;
        for (int i = 0; i < recorded.length(); i++) {
            JSONObject row = recorded.optJSONObject(i);
            if (row == null || row.optLong("duration") <= 0) continue;
            String title = row.optString("title");
            long start = row.optLong("start"), length = row.optLong("duration");
            if (!title.matches("[0-9A-F]{16}") || start <= 0) continue;
            Entry entry = titles.computeIfAbsent(title, Entry::new);
            entry.duration += length;
            entry.sessions++;
            entry.latest = Math.max(entry.latest, start);
            LocalDate date = Instant.ofEpochMilli(start).atZone(ZoneId.systemDefault()).toLocalDate();
            days.merge(date, length, Long::sum);
            millis += length;
            total++;
        }
        SettingsPage page = new SettingsPage(activity, R.string.activity_log);
        if (total == 0) {
            page.note(R.string.no_play_history);
        } else {
            Locale locale = activity.getResources().getConfiguration().getLocales().get(0);
            page.intro(activity.getString(R.string.activity_summary), totals(millis, total), null);
            page.section(R.string.activity_recent);
            page.item(recent(days, locale));
            page.section(R.string.activity_calendar);
            page.item(calendar(days, locale));
            page.section(R.string.collection);
            SettingsPage.Choice sort = page.choice(R.string.activity_sort, R.array.play_sort, 0);
            LinearLayout rows = column();
            page.item(rows);
            renderEntries(rows, titles, sort.selected());
            sort.onChanged(order -> renderEntries(rows, titles, order));
        }
        page.footer(R.string.done, page::dismiss);
        activity.showSettingsPage(page);
    }

    private View recent(Map<LocalDate, Long> days, Locale locale) {
        LocalDate today = LocalDate.now();
        LinearLayout chart = new LinearLayout(activity);
        chart.setPadding(dp(12), dp(16), dp(12), dp(12));
        DateTimeFormatter dates = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale);
        TextStyle weekdayStyle = weekdayStyle();
        long highest = 1;
        for (int i = 0; i < 7; i++) highest = Math.max(highest, days.getOrDefault(today.minusDays(i), 0L));
        for (int i = 6; i >= 0; i--) {
            LocalDate day = today.minusDays(i);
            long played = days.getOrDefault(day, 0L);
            LinearLayout tower = column();
            tower.setGravity(Gravity.CENTER_HORIZONTAL);
            LinearLayout well = column();
            well.setGravity(Gravity.CENTER_HORIZONTAL | Gravity.BOTTOM);
            View bar = new View(activity);
            bar.setBackground(shape(played > 0 ? colors.accent : colors.outline, 5));
            int height = Math.max(4, Math.round(64f * played / highest));
            well.addView(bar, new LinearLayout.LayoutParams(dp(15), dp(height)));
            tower.addView(well, new LinearLayout.LayoutParams(MATCH, dp(64)));
            TextView label = text(day.getDayOfWeek().getDisplayName(weekdayStyle, locale), 11, colors.muted);
            label.setGravity(Gravity.CENTER);
            label.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(MATCH, WRAP);
            labelParams.topMargin = dp(8);
            tower.addView(label, labelParams);
            tower.setContentDescription(day.format(dates) + " · " + duration(played));
            tower.setScreenReaderFocusable(true);
            chart.addView(tower, new LinearLayout.LayoutParams(0, WRAP, 1));
        }
        return chart;
    }

    private View calendar(Map<LocalDate, Long> days, Locale locale) {
        LinearLayout body = column();
        body.setPadding(dp(12), dp(12), dp(12), dp(12));
        LinearLayout nav = new LinearLayout(activity);
        nav.setGravity(Gravity.CENTER_VERTICAL);
        ImageButton previous = monthButton(R.string.previous_month, true);
        ImageButton next = monthButton(R.string.next_month, false);
        TextView month = text("", 16, colors.text);
        month.setTypeface(semibold);
        month.setGravity(Gravity.CENTER);
        month.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        nav.addView(previous, new LinearLayout.LayoutParams(dp(48), dp(48)));
        nav.addView(month, new LinearLayout.LayoutParams(0, WRAP, 1));
        nav.addView(next, new LinearLayout.LayoutParams(dp(48), dp(48)));
        body.addView(nav, new LinearLayout.LayoutParams(MATCH, WRAP));

        DayOfWeek first = WeekFields.of(locale).getFirstDayOfWeek();
        LinearLayout weekdays = new LinearLayout(activity);
        TextStyle weekdayStyle = weekdayStyle();
        for (int i = 0; i < 7; i++) {
            TextView label = text(first.plus(i).getDisplayName(weekdayStyle, locale), 11, colors.muted);
            label.setGravity(Gravity.CENTER);
            label.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            weekdays.addView(label, cellLayout());
        }
        body.addView(weekdays, new LinearLayout.LayoutParams(MATCH, WRAP));
        LinearLayout grid = column();
        body.addView(grid, new LinearLayout.LayoutParams(MATCH, WRAP));

        LocalDate today = LocalDate.now();
        YearMonth current = YearMonth.from(today);
        YearMonth[] viewed = {current};
        DateTimeFormatter months = DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, "yMMMM"), locale);
        DateTimeFormatter dates = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale);
        NumberFormat numbers = NumberFormat.getIntegerInstance(locale);
        numbers.setGroupingUsed(false);
        Runnable draw = () -> {
            grid.removeAllViews();
            YearMonth at = viewed[0];
            month.setText(at.format(months));
            next.setEnabled(at.isBefore(current));
            int offset = Math.floorMod(at.atDay(1).getDayOfWeek().getValue() - first.getValue(), 7);
            for (int week = 0; week < 6; week++) {
                LinearLayout row = new LinearLayout(activity);
                for (int weekday = 0; weekday < 7; weekday++) {
                    int day = week * 7 + weekday - offset + 1;
                    LocalDate date = day >= 1 && day <= at.lengthOfMonth() ? at.atDay(day) : null;
                    String label = date == null ? "" : numbers.format(day);
                    Long played = date == null ? null : days.get(date);
                    TextView cell = text(label, 13, colors.text);
                    cell.setGravity(Gravity.CENTER);
                    if (played != null) {
                        cell.setBackground(shape(colors.accent, 10));
                        cell.setTextColor(colors.onAccent);
                        cell.setTypeface(semibold);
                    } else if (today.equals(date)) {
                        GradientDrawable marker = shape(colors.selection, 10);
                        marker.setStroke(dp(1), colors.accent);
                        cell.setBackground(marker);
                        cell.setTypeface(semibold);
                    }
                    if (date == null) {
                        cell.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                    } else {
                        cell.setContentDescription(date.format(dates) + (played == null ? "" : " · " + duration(played)));
                    }
                    row.addView(cell, cellLayout());
                }
                grid.addView(row, new LinearLayout.LayoutParams(MATCH, WRAP));
            }
        };
        previous.setOnClickListener(view -> { viewed[0] = viewed[0].minusMonths(1); draw.run(); });
        next.setOnClickListener(view -> {
            if (viewed[0].isBefore(current)) {
                viewed[0] = viewed[0].plusMonths(1);
                draw.run();
            }
        });
        draw.run();
        return body;
    }

    private LinearLayout.LayoutParams cellLayout() {
        LinearLayout.LayoutParams cell = new LinearLayout.LayoutParams(0, dp(34), 1);
        cell.setMargins(dp(2), dp(2), dp(2), dp(2));
        return cell;
    }

    private TextStyle weekdayStyle() {
        return activity.getResources().getConfiguration().fontScale > 1.2f
            ? TextStyle.NARROW : TextStyle.SHORT;
    }

    private ImageButton monthButton(int label, boolean previous) {
        ImageButton button = new ImageButton(activity);
        button.setContentDescription(activity.getText(label));
        button.setImageResource(R.drawable.settings_forward);
        button.setImageTintList(new ColorStateList(
            new int[][] {{-android.R.attr.state_enabled}, {}}, new int[] {colors.outline, colors.accent}));
        button.setScaleType(ImageView.ScaleType.CENTER);
        button.setScaleX(previous ? -1 : 1);
        button.setBackground(feedback(colors.selection, 12));
        return button;
    }

    private void renderEntries(LinearLayout rows, Map<String, Entry> titles, int order) {
        rows.removeAllViews();
        List<Entry> list = new ArrayList<>(titles.values());
        Comparator<Entry> key = Comparator.comparingLong(entry -> order == 0 ? entry.duration
            : order == 1 ? entry.sessions : entry.latest);
        list.sort(key.reversed().thenComparing(entry -> entry.title));
        for (Entry entry : list) {
            if (rows.getChildCount() > 0) {
                View divider = new View(activity);
                divider.setBackgroundColor(colors.outline);
                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(MATCH, dp(1));
                params.setMargins(dp(16), 0, dp(16), 0);
                rows.addView(divider, params);
            }
            RuntimeStore.Game game = store.games.get(entry.title);
            String name = game == null ? entry.title : game.name;
            SpannableString label = new SpannableString(name + "\n" + totals(entry.duration, entry.sessions));
            int detail = name.length() + 1;
            label.setSpan(new RelativeSizeSpan(0.82f), detail, label.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            label.setSpan(new ForegroundColorSpan(colors.muted), detail, label.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            Button item = new Button(activity);
            item.setAllCaps(false);
            item.setText(label);
            item.setTextSize(16);
            item.setLetterSpacing(0);
            item.setTypeface(semibold);
            item.setTextColor(game == null ? colors.muted : colors.text);
            item.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            item.setMinimumHeight(dp(62));
            item.setPaddingRelative(dp(16), dp(12), dp(16), dp(12));
            item.setBackground(feedback(Color.TRANSPARENT, 0));
            item.setStateListAnimator(null);
            item.setEnabled(game != null);
            if (game != null) {
                Drawable arrow = activity.getDrawable(R.drawable.settings_forward).mutate();
                arrow.setTint(colors.muted);
                item.setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, arrow, null);
                item.setCompoundDrawablePadding(dp(12));
                item.setOnClickListener(view -> {
                    activity.dismissSettingsPages();
                    activity.selectGame(game);
                });
            }
            rows.addView(item, new LinearLayout.LayoutParams(MATCH, WRAP));
        }
    }

    private LinearLayout column() {
        LinearLayout column = new LinearLayout(activity);
        column.setOrientation(LinearLayout.VERTICAL);
        return column;
    }

    private TextView text(String label, int size, int color) {
        TextView text = new TextView(activity);
        text.setText(label);
        text.setTextSize(size);
        text.setTextColor(color);
        text.setTypeface(regular);
        return text;
    }

    private Drawable feedback(int fill, int radius) {
        StateListDrawable surface = new StateListDrawable();
        GradientDrawable focused = shape(colors.selection, radius);
        focused.setStroke(dp(1), colors.accent);
        surface.addState(new int[] {android.R.attr.state_focused}, focused);
        surface.addState(new int[0], shape(fill, radius));
        return new RippleDrawable(ColorStateList.valueOf(colors.ripple), surface, shape(Color.WHITE, radius));
    }

    private GradientDrawable shape(int fill, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(fill);
        shape.setCornerRadius(dp(radius));
        return shape;
    }

    private int dp(int value) {
        return activity.dp(value);
    }

    private String totals(long millis, int count) {
        return activity.getString(R.string.activity_totals, duration(millis), count);
    }

    private String duration(long millis) {
        return DateUtils.formatElapsedTime(millis / 1000);
    }

    private static final class Entry {
        final String title;
        long duration, latest;
        int sessions;
        Entry(String title) { this.title = title; }
    }
}
