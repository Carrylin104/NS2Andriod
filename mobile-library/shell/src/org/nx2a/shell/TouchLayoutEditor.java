package org.nx2a.shell;

import android.animation.ValueAnimator;
import android.app.Dialog;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

final class TouchLayoutEditor {
    private static final int PREVIEW_HIGHLIGHT = 0xffffffff;
    private static final String[] POSES = {"landscape", "portrait"};
    private static final float[] SIZES = {0.82f, 1f, 1.18f};
    private final ShellActivity activity;
    private final LauncherColors colors;
    private final boolean light;
    private final File settingsFile;
    private final List<String> settings;
    private final List<Control> landscape = new ArrayList<>(), portrait = new ArrayList<>();
    private final Draft[] drafts = {new Draft(), new Draft()};
    private final int defaultSize, defaultStick;
    private final String landscapeSlot;
    private final Bitmap cover;
    private final Typeface type;
    private final float ratio;
    private final Dialog dialog;
    static final String PREVIEW = "touch.preview";
    private LinearLayout orientationBar, controlsBar, selectionBar;
    private Preview preview;
    private CheckBox rotate;
    private int pose;
    private boolean dirty;

    private static final class Draft {
        final Map<String, Position> positions = new LinkedHashMap<>();
        int size, stick, mode;
    }

    private static final class Position {
        int x = -1, y = -1, size, hidden;
    }

    private static final class Control {
        final String id, kind, label;
        final float anchor, x, y, width, height;

        Control(JSONObject row) throws JSONException {
            id = row.getString("name");
            kind = row.getString("kind");
            String name = row.getString("label");
            label = name.isEmpty() ? id.equals("menu") ? "☰" : id.equals("dpad") ? "✚" : "" : name;
            anchor = (float)row.getDouble("anchor");
            x = (float)row.getDouble("x");
            y = (float)row.getDouble("y");
            width = (float)row.getDouble("w");
            height = (float)row.getDouble("h");
        }

        boolean simplified() { return id.equals("dpad") || id.equals("ls") || id.equals("rs"); }
        boolean face() { return id.length() == 1 && "abxy".contains(id); }
    }

    TouchLayoutEditor(ShellActivity activity, RuntimeStore store, LibraryPreferences preferences,
                      RuntimeStore.Game game, Bitmap cover, SharedPreferences defaults) throws IOException, JSONException {
        this.activity = activity;
        this.cover = cover;
        colors = activity.launcherColors();
        light = colors.background == activity.getColor(R.color.launcher_light_background);
        type = Typeface.createFromAsset(activity.getAssets(), "Manrope.ttf");
        settingsFile = new File(store.state(game), "settings.txt");
        settings = preferences.options(game);
        defaultSize = defaults.getInt(GameActivity.TOUCH_SIZE, 1);
        defaultStick = defaults.getInt(GameActivity.TOUCH_STICK, 0);
        Rect bounds = activity.getWindowManager().getMaximumWindowMetrics().getBounds();
        ratio = (float)Math.max(bounds.width(), bounds.height()) / Math.max(1, Math.min(bounds.width(), bounds.height()));
        landscapeSlot = ratio >= 1.9f ? "phone" : "tablet";
        try (InputStream source = game.module == null
                ? activity.getAssets().open("runtime/" + game.title + "/overlay/editor.json")
                : Files.newInputStream(new File(game.module, "overlay/editor.json").toPath())) {
            JSONArray rows = new JSONArray(RuntimeStore.utf8(RuntimeStore.read(source, 64 * 1024)));
            for (int i = 0; i < rows.length(); i++) {
                JSONObject row = rows.getJSONObject(i);
                String layout = row.getString("layout");
                if (layout.equals(landscapeSlot)) landscape.add(new Control(row));
                if (layout.equals("tablet")) portrait.add(new Control(row));
            }
        }
        for (int i = 0; i < drafts.length; i++) {
            Draft draft = drafts[i];
            draft.size = option("touch_size_" + POSES[i], defaultSize);
            draft.stick = option("touch_stick_" + POSES[i], defaultStick);
            draft.mode = option("touch_2d_" + POSES[i], 0);
            String prefix = prefix(i);
            for (String line : settings) {
                if (!line.startsWith(prefix)) continue;
                String[] cells = line.substring(prefix.length()).split(",");
                if (cells.length < 4) continue;
                try {
                    Position position = new Position();
                    position.x = Integer.parseInt(cells[1]);
                    position.y = Integer.parseInt(cells[2]);
                    position.size = Integer.parseInt(cells[3]);
                    position.hidden = cells.length > 4 ? Integer.parseInt(cells[4]) : 0;
                    draft.positions.put(cells[0], position);
                } catch (NumberFormatException ignored) { }
            }
        }
        dialog = new Dialog(activity, light ? R.style.LibraryTheme : R.style.DarkLibraryTheme) {
            @Override public void onBackPressed() { cancelDraft(); }
            @Override public boolean dispatchKeyEvent(KeyEvent event) {
                if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                    if (event.getKeyCode() == KeyEvent.KEYCODE_BUTTON_START) { save(); return true; }
                    if (event.getKeyCode() == KeyEvent.KEYCODE_BUTTON_A) { cancelDraft(); return true; }
                }
                return super.dispatchKeyEvent(event);
            }
        };
        dialog.setCanceledOnTouchOutside(false);
    }

    private String prefix(int pose) { return "ui=" + (pose == 1 ? "portrait" : landscapeSlot) + ","; }

    private int option(String key, int fallback) {
        String value = LibraryPreferences.option(settings, key, Integer.toString(fallback));
        return value.matches("[0-2]") ? Integer.parseInt(value) : fallback;
    }

    void show() {
        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(colors.background);
        root.setAccessibilityPaneTitle(activity.getText(R.string.touch_layout_editor));
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            android.graphics.Insets safe = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            view.setPadding(safe.left + dp(12), safe.top, safe.right + dp(12), safe.bottom + dp(5));
            return WindowInsets.CONSUMED;
        });
        LinearLayout header = row();
        Button cancel = pill("×", false, this::cancelDraft);
        cancel.setContentDescription(activity.getText(android.R.string.cancel));
        header.addView(cancel);
        orientationBar = row();
        orientationBar.setGravity(Gravity.CENTER);
        header.addView(orientationBar, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        Button done = pill("✓", false, this::save);
        done.setContentDescription(activity.getText(R.string.done));
        done.setTextColor(colors.onAccent);
        done.setBackground(buttonBackground(colors.accent, colors.accent, colors.onAccent));
        header.addView(done);
        root.addView(header);
        preview = new Preview();
        preview.setTag(PREVIEW);
        root.addView(preview, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        selectionBar = row();
        selectionBar.setGravity(Gravity.CENTER);
        selectionBar.setVisibility(View.GONE);
        root.addView(selectionBar);
        rotate = new CheckBox(activity);
        rotate.setText(R.string.touch_allow_portrait);
        rotate.setTextColor(colors.text);
        rotate.setTypeface(type);
        rotate.setButtonTintList(new ColorStateList(
            new int[][] {{android.R.attr.state_checked}, {}},
            new int[] {colors.accent, colors.muted}));
        rotate.setChecked(option("touch_portrait", 0) == 1);
        rotate.setOnCheckedChangeListener((button, checked) -> dirty = true);
        root.addView(rotate);
        controlsBar = new LinearLayout(activity);
        controlsBar.setOrientation(LinearLayout.VERTICAL);
        controlsBar.setBackground(shape(colors.surface, 18, colors.outline));
        controlsBar.setPadding(dp(7), dp(5), dp(7), dp(5));
        root.addView(controlsBar);
        rebuildBars();
        dialog.setContentView(root);
        Window window = dialog.getWindow();
        if (window != null) {
            window.setDecorFitsSystemWindows(false);
            window.setBackgroundDrawableResource(android.R.color.transparent);
            window.setStatusBarColor(Color.TRANSPARENT);
            window.setNavigationBarColor(Color.TRANSPARENT);
            window.setStatusBarContrastEnforced(false);
            window.setNavigationBarContrastEnforced(false);
            window.setWindowAnimations(R.style.PanelMotion);
        }
        dialog.show();
        if (window != null) {
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            WindowInsetsController controller = window.getInsetsController();
            if (controller != null) {
                int mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                    | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                controller.setSystemBarsAppearance(light ? mask : 0, mask);
            }
        }
        root.requestApplyInsets();
        entrance(preview, 200);
    }

    void dismiss() {
        dialog.dismiss();
    }

    void setOnDismissListener(Runnable action) {
        dialog.setOnDismissListener(ignored -> action.run());
    }

    private interface Choice { void set(int value); }

    private void rebuildBars() {
        orientationBar.removeAllViews();
        int[] names = {R.string.touch_landscape, R.string.touch_portrait};
        for (int i = 0; i < names.length; i++) {
            int next = i;
            orientationBar.addView(pill(activity.getString(names[i]), pose == next, () -> {
                if (pose == next) return;
                pose = next;
                preview.clearSelection();
                rebuildBars();
                preview.invalidate();
                entrance(preview, 200);
            }));
        }
        controlsBar.removeAllViews();
        Draft draft = drafts[pose];
        group(R.string.touch_layout, new String[]{"2D", "3D"}, draft.mode == 1 ? 0 : 1, value -> draft.mode = 1 - value);
        group(R.string.touch_size, activity.getResources().getStringArray(R.array.touch_sizes), draft.size, value -> draft.size = value);
        group(R.string.touch_stick, activity.getResources().getStringArray(R.array.touch_sticks), draft.stick, value -> draft.stick = value);
        Button reset = pill(activity.getString(R.string.touch_reset), false, () ->
            confirm(R.string.touch_reset_question, R.string.touch_reset, () -> {
                draft.positions.clear();
                draft.size = defaultSize;
                draft.stick = defaultStick;
                draft.mode = 0;
                preview.clearSelection();
                changed();
            }));
        controlsBar.addView(reset);
    }

    private void group(int title, String[] values, int selected, Choice update) {
        LinearLayout line = row();
        line.setGravity(Gravity.CENTER_VERTICAL);
        TextView label = new TextView(activity);
        label.setText(title);
        label.setTextColor(colors.text);
        label.setTypeface(type);
        label.setTextSize(12);
        line.addView(label, new LinearLayout.LayoutParams(dp(72), ViewGroup.LayoutParams.WRAP_CONTENT));
        HorizontalScrollView scroll = new HorizontalScrollView(activity);
        scroll.setHorizontalScrollBarEnabled(false);
        LinearLayout choices = row();
        for (int i = 0; i < values.length; i++) {
            int index = i;
            choices.addView(pill(values[i], index == selected, () -> {
                update.set(index);
                changed();
            }));
        }
        scroll.addView(choices);
        line.addView(scroll, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        controlsBar.addView(line);
    }

    private void changed() {
        dirty = true;
        if (drafts[pose].mode == 1 && preview.selected != null && preview.selected.simplified())
            preview.clearSelection();
        rebuildBars();
        preview.invalidate();
    }

    private void showSelection(boolean animate) {
        boolean visible = preview.selected != null;
        boolean changed = (selectionBar.getVisibility() == View.VISIBLE) != visible;
        selectionBar.setVisibility(visible ? View.VISIBLE : View.GONE);
        selectionBar.removeAllViews();
        if (!visible) return;
        selectionBar.addView(pill(activity.getString(R.string.touch_reset_control), false, () -> {
            Draft draft = drafts[pose];
            if (preview.grouped) {
                for (Control control : preview.controls()) if (control.face()) draft.positions.remove(control.id);
            } else draft.positions.remove(preview.selected.id);
            dirty = true;
            preview.snapFeedback();
            preview.invalidate();
        }));
        if (preview.selected.face()) {
            selectionBar.addView(pill(activity.getString(R.string.touch_move_face), preview.grouped, () -> {
                preview.grouped = !preview.grouped;
                showSelection(false);
                preview.invalidate();
            }));
        }
        if (changed && animate && ValueAnimator.areAnimatorsEnabled()) {
            selectionBar.animate().cancel();
            selectionBar.setAlpha(0);
            selectionBar.setTranslationY(dp(12));
            selectionBar.animate().alpha(1).translationY(0).setDuration(160)
                .setInterpolator(new DecelerateInterpolator()).start();
        }
    }

    private void cancelDraft() {
        if (!dirty) { dismiss(); return; }
        confirm(R.string.touch_discard_question, R.string.touch_discard, this::dismiss);
    }

    private void confirm(int title, int action, Runnable run) {
        SettingsPage page = new SettingsPage(activity, title);
        page.confirmation(null, action, run);
        activity.showSettingsPage(page);
    }

    private void save() {
        List<String> output = new ArrayList<>(settings);
        output.removeIf(line -> line.startsWith(prefix(0)) || line.startsWith(prefix(1)) || line.startsWith("touch_portrait=")
            || line.startsWith("touch_size_") || line.startsWith("touch_stick_") || line.startsWith("touch_2d_"));
        output.add("touch_portrait=" + (rotate.isChecked() ? "1" : "0"));
        for (int i = 0; i < drafts.length; i++) {
            Draft draft = drafts[i];
            output.add("touch_size_" + POSES[i] + "=" + draft.size);
            output.add("touch_stick_" + POSES[i] + "=" + draft.stick);
            output.add("touch_2d_" + POSES[i] + "=" + draft.mode);
            String prefix = prefix(i);
            draft.positions.forEach((id, p) -> output.add(prefix + id + "," + p.x + "," + p.y + "," + p.size + "," + p.hidden));
        }
        try {
            RuntimeStore.writeAtomically(settingsFile, (String.join("\n", output) + "\n").getBytes(StandardCharsets.UTF_8));
            dismiss();
        } catch (IOException error) {
            SettingsPage page = new SettingsPage(activity, R.string.touch_controls);
            page.note(R.string.options_error);
            page.footer(R.string.done, page::dismiss);
            activity.showSettingsPage(page);
        }
    }

    private Button pill(String label, boolean selected, Runnable action) {
        Button pill = new Button(activity);
        pill.setText(label);
        pill.setAllCaps(false);
        pill.setTextSize(13);
        pill.setTypeface(Typeface.create(type, 650, false));
        pill.setMinWidth(0);
        pill.setMinimumWidth(0);
        pill.setMinHeight(dp(38));
        pill.setMinimumHeight(dp(38));
        pill.setPadding(dp(11), dp(4), dp(11), dp(4));
        pill.setTextColor(selected ? colors.accent : colors.text);
        pill.setStateListAnimator(null);
        pill.setBackground(buttonBackground(selected ? colors.selection : colors.surface,
            selected ? colors.accent : colors.outline, colors.accent));
        pill.setSelected(selected);
        pill.setOnClickListener(view -> action.run());
        return pill;
    }

    private LinearLayout row() {
        LinearLayout row = new LinearLayout(activity);
        row.setGravity(Gravity.CENTER_VERTICAL);
        return row;
    }

    private RippleDrawable buttonBackground(int color, int border, int focus) {
        StateListDrawable fill = new StateListDrawable();
        fill.addState(new int[] {android.R.attr.state_focused}, shape(color, 12, focus));
        fill.addState(new int[0], shape(color, 12, border));
        return new RippleDrawable(ColorStateList.valueOf(colors.ripple), fill,
            shape(Color.WHITE, 12, Color.TRANSPARENT));
    }

    private GradientDrawable shape(int color, int radius, int border) {
        GradientDrawable background = new GradientDrawable();
        background.setColor(color);
        background.setCornerRadius(dp(radius));
        if (border != Color.TRANSPARENT) background.setStroke(dp(1), border);
        return background;
    }

    private void entrance(View view, int duration) {
        if (!ValueAnimator.areAnimatorsEnabled()) return;
        view.animate().cancel();
        view.setAlpha(0.48f);
        view.setTranslationY(dp(8));
        view.animate().alpha(1).translationY(0).setDuration(duration)
            .setInterpolator(new DecelerateInterpolator()).start();
    }

    private int dp(int pixels) { return Math.round(pixels * activity.getResources().getDisplayMetrics().density); }

    private final class Preview extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final RectF screen = new RectF(), pad = new RectF(), box = new RectF();
        private final ScaleGestureDetector scale;
        private Control selected;
        private boolean dragging, grouped, pinched;
        private float startX, startY, bounced = 1, horizontalOut, verticalOut;
        private ValueAnimator feedback;
        private final Map<String, RectF> origins = new LinkedHashMap<>();

        Preview() {
            super(activity);
            setContentDescription(activity.getString(R.string.touch_layout_editor));
            scale = new ScaleGestureDetector(activity, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                @Override public boolean onScale(ScaleGestureDetector gesture) {
                    if (selected == null) return false;
                    Draft draft = drafts[pose];
                    Position position = draft.positions.computeIfAbsent(selected.id, key -> new Position());
                    float initial = position.size == 0 ? SIZES[draft.size] * 1000 : position.size;
                    position.size = Math.round(clamp(initial * gesture.getScaleFactor(), 500, 2000));
                    pinched = true;
                    dirty = true;
                    invalidate();
                    return true;
                }
            });
            scale.setQuickScaleEnabled(false);
        }

        void clearSelection() { selected = null; dragging = false; grouped = false; showSelection(false); }
        private List<Control> controls() { return pose == 1 ? portrait : landscape; }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float aspect = pose == 0 ? ratio : 1f / ratio;
            float width = Math.min(getWidth() - dp(12), (getHeight() - dp(20)) * aspect);
            if (width <= 0) return;
            float height = width / aspect;
            float x = (getWidth() - width) / 2, y = (getHeight() - height) / 2;
            screen.set(x, y, x + width, y + height);
            float band = pose == 1 ? Math.min(height - width * 9 / 16, width / 1.6f) : height;
            pad.set(x, screen.bottom - band, screen.right, screen.bottom);
            paint.setColor(0xff1c1c1c);
            canvas.drawRoundRect(screen, dp(12), dp(12), paint);
            float picture = Math.min(height, width * 9 / 16);
            float top = y + ((pose == 1 ? pad.top - y : height) - picture) / 2;
            if (cover != null) {
                paint.setAlpha(132);
                canvas.drawBitmap(cover, null, new RectF(x, top, x + width, top + picture), paint);
                paint.setAlpha(255);
            }
            if (dragging) {
                paint.setColor(0x30ffffff);
                for (int line = 1; line < 10; line++) {
                    float grid = pad.top + pad.height() * line / 10;
                    canvas.drawLine(pad.left, grid, pad.right, grid, paint);
                }
            }
            for (Control control : controls()) {
                if (drafts[pose].mode == 1 && control.simplified()) continue;
                box(control);
                drawControl(canvas, control);
            }
        }

        private void box(Control control) {
            Position saved = drafts[pose].positions.get(control.id);
            Draft draft = drafts[pose];
            float normalized = saved == null || saved.size <= 0 ? SIZES[draft.size] : saved.size / 1000f;
            float x = saved != null && saved.x >= 0 ? saved.x * pad.width() / 10000
                : control.anchor * pad.width() + control.x * pad.height();
            float y = saved != null && saved.y >= 0 ? saved.y * pad.height() / 10000 : control.y * pad.height();
            if (control.id.equals("stick_l") && (saved == null || saved.x < 0 || saved.y < 0)) {
                if (draft.stick == 1) y -= 0.105f * pad.height();
                if (draft.stick == 2) x += 0.12f * pad.height();
            }
            float halfWidth = normalized * control.width * pad.height() / 2;
            float halfHeight = normalized * control.height * pad.height() / 2;
            box.set(pad.left + x - halfWidth, pad.top + y - halfHeight, pad.left + x + halfWidth, pad.top + y + halfHeight);
        }

        private void drawControl(Canvas canvas, Control control) {
            float round = Math.min(box.width(), box.height()) / (control.kind.equals("menu") || control.width == control.height ? 2 : 4);
            Position position = drafts[pose].positions.get(control.id);
            paint.setColor(position != null && position.hidden != 0 ? 0x46555555 : 0xb8474747);
            canvas.drawRoundRect(box, round, round, paint);
            paint.setStyle(Paint.Style.STROKE);
            boolean active = control == selected || (grouped && control.face());
            paint.setStrokeWidth(dp(active ? 2 : 1));
            paint.setColor(active ? PREVIEW_HIGHLIGHT : 0x87ffffff);
            if (active && bounced != 1) {
                canvas.save();
                canvas.scale(bounced, bounced, box.centerX(), box.centerY());
            }
            canvas.drawRoundRect(box, round, round, paint);
            paint.setStyle(Paint.Style.FILL);
            if (control.kind.startsWith("stick_")) {
                canvas.drawCircle(box.centerX(), box.centerY(), round * 0.42f, paint);
            } else {
                paint.setTypeface(type);
                paint.setTextAlign(Paint.Align.CENTER);
                paint.setTextSize(Math.min(dp(16), box.height() * 0.57f));
                canvas.drawText(control.label, box.centerX(), box.centerY() - (paint.ascent() + paint.descent()) / 2, paint);
            }
            if (active && bounced != 1) canvas.restore();
        }

        void snapFeedback() {
            if (!ValueAnimator.areAnimatorsEnabled()) return;
            if (feedback != null) feedback.cancel();
            feedback = ValueAnimator.ofFloat(0.90f, 1);
            feedback.setDuration(350);
            feedback.setInterpolator(new OvershootInterpolator(1.15f));
            feedback.addUpdateListener(animation -> {
                bounced = (float)animation.getAnimatedValue();
                invalidate();
            });
            feedback.start();
        }

        @Override public boolean onTouchEvent(MotionEvent event) {
            scale.onTouchEvent(event);
            float x = event.getX(), y = event.getY();
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    Control prior = selected;
                    selected = null;
                    startX = x;
                    startY = y;
                    float distance = Float.MAX_VALUE;
                    for (Control control : controls()) {
                        if (drafts[pose].mode == 1 && control.simplified()) continue;
                        box(control);
                        float hit = (float)Math.hypot(x - box.centerX(), y - box.centerY());
                        if (hit < distance && (box.contains(x, y) || hit <= dp(20))) {
                            distance = hit;
                            selected = control;
                        }
                    }
                    if (selected == null || !selected.face() || prior == null || !prior.face()) grouped = false;
                    origins.clear();
                    if (selected != null) {
                        for (Control control : controls()) {
                            if (control != selected && !(grouped && control.face())) continue;
                            box(control);
                            origins.put(control.id, new RectF(box));
                        }
                    }
                    dragging = false;
                    pinched = false;
                    horizontalOut = verticalOut = 0;
                    // Do not remeasure the preview until the gesture completes.
                    invalidate();
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (selected != null && !pinched && !scale.isInProgress() && event.getPointerCount() == 1
                            && (dragging || Math.hypot(x - startX, y - startY) >= dp(3))) {
                        drag(x - startX, y - startY);
                        dragging = dirty = true;
                        invalidate();
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                    performClick();
                    if (horizontalOut > dp(2) || verticalOut > dp(2)) snapFeedback();
                    showSelection(true);
                case MotionEvent.ACTION_CANCEL:
                    dragging = false;
                    invalidate();
                    return true;
                default:
                    return true;
            }
        }

        private void drag(float dx, float dy) {
            RectF anchor = origins.get(selected.id);
            if (anchor == null || pad.isEmpty()) return;
            float lowestX = -Float.MAX_VALUE, highestX = Float.MAX_VALUE;
            float lowestY = -Float.MAX_VALUE, highestY = Float.MAX_VALUE;
            for (RectF original : origins.values()) {
                lowestX = Math.max(lowestX, pad.left - original.left);
                highestX = Math.min(highestX, pad.right - original.right);
                lowestY = Math.max(lowestY, pad.top - original.top);
                highestY = Math.min(highestY, pad.bottom - original.bottom);
            }
            float step = pad.height() / 10f;
            float targetY = anchor.centerY() + dy - pad.top;
            float snap = Math.round(targetY / step) * step;
            if (Math.abs(snap - targetY) < step * 0.1f) dy += snap - targetY;
            float shiftX = clamp(dx, lowestX, Math.max(lowestX, highestX));
            float shiftY = clamp(dy, lowestY, Math.max(lowestY, highestY));
            horizontalOut = Math.abs(dx - shiftX);
            verticalOut = Math.abs(dy - shiftY);
            Draft draft = drafts[pose];
            origins.forEach((id, original) -> {
                Position position = draft.positions.computeIfAbsent(id, key -> new Position());
                position.x = Math.round(clamp((original.centerX() + shiftX - pad.left) / pad.width(), 0, 1) * 10000);
                position.y = Math.round(clamp((original.centerY() + shiftY - pad.top) / pad.height(), 0, 1) * 10000);
            });
        }

        @Override public boolean performClick() { super.performClick(); return true; }
    }

    private static float clamp(float value, float low, float high) { return Math.max(low, Math.min(high, value)); }
}
