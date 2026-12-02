package org.nx2a.shell;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.KeyEvent;
import android.view.View;
import java.util.ArrayList;
import java.util.List;

final class ControllerDpad extends View {
    static final int UP = 1, DOWN = 2, LEFT = 4, RIGHT = 8;

    private final ShellActivity activity;
    private final LauncherColors colors;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final String label;
    private final String[] directionNames;
    private int active;

    ControllerDpad(ShellActivity activity) {
        super(activity);
        this.activity = activity;
        colors = activity.launcherColors();
        label = activity.getString(R.string.controller_test_dpad);
        directionNames = getResources().getStringArray(R.array.controller_dpad_directions);
        setMinimumHeight(activity.dp(108));
        setContentDescription(label);
    }

    static int directionsForKey(int key) {
        switch (key) {
            case KeyEvent.KEYCODE_DPAD_UP: return UP;
            case KeyEvent.KEYCODE_DPAD_DOWN: return DOWN;
            case KeyEvent.KEYCODE_DPAD_LEFT: return LEFT;
            case KeyEvent.KEYCODE_DPAD_RIGHT: return RIGHT;
            case KeyEvent.KEYCODE_DPAD_UP_LEFT: return UP | LEFT;
            case KeyEvent.KEYCODE_DPAD_UP_RIGHT: return UP | RIGHT;
            case KeyEvent.KEYCODE_DPAD_DOWN_LEFT: return DOWN | LEFT;
            case KeyEvent.KEYCODE_DPAD_DOWN_RIGHT: return DOWN | RIGHT;
            default: return 0;
        }
    }

    static int directionsForHat(float x, float y) {
        int directions = 0;
        if (x < -0.5f) directions |= LEFT;
        if (x > 0.5f) directions |= RIGHT;
        if (y < -0.5f) directions |= UP;
        if (y > 0.5f) directions |= DOWN;
        return directions;
    }

    void setDirections(int directions) {
        if (active == directions) return;
        active = directions;
        List<String> names = new ArrayList<>();
        for (int i = 0; i < directionNames.length; i++) {
            if ((active & (1 << i)) != 0) names.add(directionNames[i]);
        }
        setContentDescription(names.isEmpty() ? label : label + " " + String.join(" · ", names));
        invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        float step = Math.min(activity.dp(25), getWidth() / 3f);
        float x = getWidth() * 0.5f, y = activity.dp(44);
        tile(canvas, x, y, step, 0, "");
        tile(canvas, x, y - step, step, UP, "↑");
        tile(canvas, x, y + step, step, DOWN, "↓");
        tile(canvas, x - step, y, step, LEFT, "←");
        tile(canvas, x + step, y, step, RIGHT, "→");
        paint.setColor(colors.text);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTextSize(activity.dp(12));
        canvas.drawText(label, x, activity.dp(96), paint);
    }

    private void tile(Canvas canvas, float x, float y, float step, int direction, String arrow) {
        float half = step / 2 - activity.dp(1);
        float radius = activity.dp(5);
        boolean down = (active & direction) != 0;
        paint.setColor(down ? colors.accent : colors.outline);
        canvas.drawRoundRect(x - half, y - half, x + half, y + half, radius, radius, paint);
        paint.setColor(down ? colors.onAccent : colors.text);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTextSize(activity.dp(15));
        canvas.drawText(arrow, x, y - (paint.ascent() + paint.descent()) / 2, paint);
    }
}
