package org.nx2a.shell;

import android.app.Instrumentation;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.PointF;
import android.graphics.Rect;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inspector.WindowInspector;
import android.widget.TextView;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;

/** Runs the shipping editor's real controls and gesture handlers in its own test app. */
final class TouchEditorSmoke {
    private final Instrumentation tests;
    private final Context context;
    private final File settings;
    private final String layout;
    private final float ratio, density;
    private final StringBuilder evidence = new StringBuilder();

    TouchEditorSmoke(Instrumentation tests, Context context, RuntimeStore store, RuntimeStore.Game game) throws IOException {
        this.tests = tests;
        this.context = context;
        settings = new File(store.state(game), "settings.txt");
        RuntimeStore.mkdir(settings.getParentFile());
        Files.writeString(settings.toPath(), "fps=1\n");
        Rect display = context.getSystemService(WindowManager.class).getMaximumWindowMetrics().getBounds();
        ratio = (float)Math.max(display.width(), display.height()) / Math.min(display.width(), display.height());
        layout = ratio >= 1.9f ? "phone" : "tablet";
        density = context.getResources().getDisplayMetrics().density;
    }

    String run() throws Exception {
        open();
        choice(R.string.touch_landscape);
        choice("2D");
        choice("3D");
        String[] sizes = context.getResources().getStringArray(R.array.touch_sizes);
        String[] sticks = context.getResources().getStringArray(R.array.touch_sticks);
        for (String value : sizes) choice(value);
        choice(sizes[1]);
        for (String value : sticks) choice(value);
        point(ACTION_PINCH, null);
        click(R.string.touch_move_face);
        point(ACTION_DRAG, null);
        shot("touch-landscape-v060.png");
        choice(R.string.touch_portrait);
        choice("2D");
        choice(sizes[0]);
        choice(sticks[1]);
        click(R.string.touch_allow_portrait);
        shot("touch-portrait-v060.png");
        clickDescription(R.string.done);
        List<String> saved = Files.readAllLines(settings.toPath());
        expect(saved, "touch_size_landscape=1", "touch_stick_landscape=2", "touch_2d_landscape=0",
            "touch_size_portrait=0", "touch_stick_portrait=1", "touch_2d_portrait=1", "touch_portrait=1", "fps=1");
        for (String id : new String[]{"a", "b", "x", "y"}) position(saved, id);
        String[] a = position(saved, "a");
        if (Integer.parseInt(a[4]) <= 1000) throw new AssertionError("Pinch did not enlarge the selected A button");
        pass("Landscape and portrait choices, three sizes, three stick presets, 2D/3D, pinch, grouped drag and save");

        open();
        point(ACTION_TAP, a);
        click(R.string.touch_reset_control);
        clickDescription(R.string.done);
        List<String> singleReset = Files.readAllLines(settings.toPath());
        if (singleReset.stream().anyMatch(row -> row.startsWith("ui=" + layout + ",a,")))
            throw new AssertionError("Reset left the selected control's override");
        position(singleReset, "b");
        pass("Reset selected control while preserving adjacent controls");

        open();
        click(R.string.touch_reset);
        click(R.string.touch_reset);
        clickDescription(R.string.done);
        List<String> reset = Files.readAllLines(settings.toPath());
        expect(reset, "touch_size_landscape=1", "touch_stick_landscape=0", "touch_2d_landscape=0",
            "touch_size_portrait=0", "touch_stick_portrait=1", "touch_2d_portrait=1", "touch_portrait=1", "fps=1");
        if (reset.stream().anyMatch(row -> row.startsWith("ui=" + layout + ",")))
            throw new AssertionError("Reset did not restore the landscape control positions");
        pass("Restore one orientation while preserving the other");

        open();
        choice(R.string.touch_portrait);
        choice("3D");
        choice(sizes[2]);
        clickDescription(android.R.string.cancel);
        click(R.string.touch_discard);
        if (!Files.readAllLines(settings.toPath()).equals(reset)) throw new AssertionError("Discard saved draft changes");
        pass("Cancel with confirmation leaves saved settings unchanged");
        return evidence.toString();
    }

    private void open() throws Exception {
        click(R.string.settings);
        click(R.string.touch_layout_editor);
        find(view -> TouchLayoutEditor.PREVIEW.equals(view.getTag()) && view.getHeight() > 0);
    }

    private void expect(List<String> saved, String... values) {
        for (String value : values) if (!saved.contains(value)) throw new AssertionError("Missing saved option: " + value + " in " + saved);
    }

    private String[] position(List<String> saved, String id) {
        String prefix = "ui=" + layout + "," + id + ",";
        return saved.stream().filter(row -> row.startsWith(prefix)).findFirst()
            .orElseThrow(() -> new AssertionError("No movement for " + id)).split(",");
    }

    private void pass(String check) {
        evidence.append("PASS ").append(check).append('\n');
        android.util.Log.i("NX2A-EditorTest", check);
    }

    private static final int ACTION_TAP = 0, ACTION_DRAG = 1, ACTION_PINCH = 2;

    private void point(int action, String[] saved) throws Exception {
        View preview = find(view -> TouchLayoutEditor.PREVIEW.equals(view.getTag()) && view.getHeight() > 0);
        tests.runOnMainSync(() -> {
            float w = Math.min(preview.getWidth() - Math.round(12 * density), (preview.getHeight() - Math.round(20 * density)) * ratio);
            float h = w / ratio, left = (preview.getWidth() - w) / 2, top = (preview.getHeight() - h) / 2;
            float x = left + (saved != null ? Integer.parseInt(saved[2]) * w / 10000
                : w - (layout.equals("phone") ? 0.2209f : 0.1421f) * h);
            float y = top + (saved != null ? Integer.parseInt(saved[3]) * h / 10000
                : (layout.equals("phone") ? 0.6505f : 0.5658f) * h);
            PointF one = new PointF(x, y);
            long start = SystemClock.uptimeMillis();
            event(preview, start, 0, MotionEvent.ACTION_DOWN, one);
            if (action == ACTION_DRAG) {
                one.offset(-w * 0.06f, -h * 0.12f);
                event(preview, start, 40, MotionEvent.ACTION_MOVE, one);
            } else if (action == ACTION_PINCH) {
                PointF two = new PointF(x + 18 * density, y);
                event(preview, start, 15, MotionEvent.ACTION_POINTER_DOWN | (1 << MotionEvent.ACTION_POINTER_INDEX_SHIFT), one, two);
                for (int i = 1; i <= 5; i++) {
                    one.x = x - i * 3 * density;
                    two.x = x + (18 + i * 3) * density;
                    event(preview, start, 15 + 20L * i, MotionEvent.ACTION_MOVE, one, two);
                }
                event(preview, start, 130, MotionEvent.ACTION_POINTER_UP | (1 << MotionEvent.ACTION_POINTER_INDEX_SHIFT), one, two);
            }
            event(preview, start, 140, MotionEvent.ACTION_UP, one);
        });
        tests.waitForIdleSync();
    }

    private void event(View view, long start, long delay, int action, PointF... points) {
        MotionEvent.PointerProperties[] ids = new MotionEvent.PointerProperties[points.length];
        MotionEvent.PointerCoords[] positions = new MotionEvent.PointerCoords[points.length];
        for (int i = 0; i < points.length; i++) {
            ids[i] = new MotionEvent.PointerProperties();
            ids[i].id = i;
            ids[i].toolType = MotionEvent.TOOL_TYPE_FINGER;
            positions[i] = new MotionEvent.PointerCoords();
            positions[i].x = points[i].x;
            positions[i].y = points[i].y;
            positions[i].pressure = 1;
            positions[i].size = 1;
        }
        MotionEvent event = MotionEvent.obtain(start, start + delay, action, points.length, ids, positions, 0, 0,
            1, 1, 0, 0, android.view.InputDevice.SOURCE_TOUCHSCREEN, 0);
        try { view.dispatchTouchEvent(event); }
        finally { event.recycle(); }
    }

    private void shot(String name) throws Exception {
        View preview = find(view -> TouchLayoutEditor.PREVIEW.equals(view.getTag()));
        AtomicReference<Bitmap> captured = new AtomicReference<>();
        tests.runOnMainSync(() -> {
            View root = preview.getRootView();
            Bitmap bitmap = Bitmap.createBitmap(root.getWidth(), root.getHeight(), Bitmap.Config.ARGB_8888);
            root.draw(new Canvas(bitmap));
            captured.set(bitmap);
        });
        Bitmap image = captured.get();
        try (java.io.OutputStream file = Files.newOutputStream(new File(context.getExternalFilesDir(null), name).toPath())) {
            if (!image.compress(Bitmap.CompressFormat.PNG, 100, file)) throw new IOException("Cannot save " + name);
        } finally { image.recycle(); }
    }

    private void choice(int id) throws Exception { choice(context.getString(id)); }
    private void choice(String label) throws Exception {
        click(label);
        find(view -> label(view, label) && view.isSelected());
    }
    private void click(int id) throws Exception { click(context.getString(id)); }
    private void click(String text) throws Exception { perform(find(view -> label(view, text) && view.isClickable())); }
    private void clickDescription(int id) throws Exception {
        perform(find(view -> context.getString(id).contentEquals(view.getContentDescription() == null ? "" : view.getContentDescription())
            && view.isClickable()));
    }

    private void perform(View view) {
        tests.runOnMainSync(() -> { if (!view.performClick()) throw new AssertionError("No click handler for " + view); });
        tests.waitForIdleSync();
    }

    private boolean label(View view, String text) {
        return view instanceof TextView && text.contentEquals(((TextView)view).getText());
    }

    private View find(Predicate<View> matches) throws InterruptedException {
        AtomicReference<View> result = new AtomicReference<>();
        for (int attempt = 0; attempt < 20; attempt++) {
            tests.runOnMainSync(() -> {
                List<View> windows = WindowInspector.getGlobalWindowViews();
                for (int i = windows.size() - 1; i >= 0 && result.get() == null; i--)
                    result.set(find(windows.get(i), matches));
            });
            if (result.get() != null) return result.get();
            Thread.sleep(150);
        }
        throw new AssertionError("Expected editor control was not found");
    }

    private View find(View view, Predicate<View> matches) {
        if (!view.isShown()) return null;
        if (matches.test(view)) return view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup)view;
            for (int i = 0; i < group.getChildCount(); i++) {
                View match = find(group.getChildAt(i), matches);
                if (match != null) return match;
            }
        }
        return null;
    }
}
