package org.nx2a.shell;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;

final class ControllerMeter extends View {
    private final ShellActivity activity;
    private final LauncherColors colors;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float leftX, leftY, rightX, rightY, leftTrigger, rightTrigger;

    ControllerMeter(ShellActivity activity) {
        super(activity);
        this.activity = activity;
        colors = activity.launcherColors();
        setMinimumHeight(activity.dp(178));
        setContentDescription(activity.getString(R.string.controller_test_axes));
    }

    void clear() {
        leftX = leftY = rightX = rightY = leftTrigger = rightTrigger = 0f;
        invalidate();
    }

    void update(InputDevice device, MotionEvent event) {
        leftX = signed(event.getAxisValue(MotionEvent.AXIS_X));
        leftY = signed(event.getAxisValue(MotionEvent.AXIS_Y));
        int source = event.getSource();
        boolean useZ = device.getMotionRange(MotionEvent.AXIS_Z, source) != null
            && device.getMotionRange(MotionEvent.AXIS_RZ, source) != null;
        rightX = signed(event.getAxisValue(useZ ? MotionEvent.AXIS_Z : MotionEvent.AXIS_RX));
        rightY = signed(event.getAxisValue(useZ ? MotionEvent.AXIS_RZ : MotionEvent.AXIS_RY));
        leftTrigger = trigger(event, MotionEvent.AXIS_LTRIGGER, MotionEvent.AXIS_BRAKE);
        rightTrigger = trigger(event, MotionEvent.AXIS_RTRIGGER, MotionEvent.AXIS_GAS);
        invalidate();
    }

    private static float signed(float value) { return Math.max(-1, Math.min(1, value)); }

    private static float trigger(MotionEvent event, int primary, int alternate) {
        return Math.max(0, Math.min(1, Math.max(event.getAxisValue(primary), event.getAxisValue(alternate))));
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        setMeasuredDimension(MeasureSpec.getSize(widthSpec), resolveSize(getSuggestedMinimumHeight(), heightSpec));
    }

    @Override protected void onDraw(Canvas canvas) {
        float middle = getWidth() * 0.5f;
        drawAxis(canvas, middle * 0.5f, leftX, leftY, leftTrigger, R.string.pad_left_stick, R.string.pad_left_trigger);
        drawAxis(canvas, middle * 1.5f, rightX, rightY, rightTrigger, R.string.pad_right_stick, R.string.pad_right_trigger);
    }

    private void drawAxis(Canvas canvas, float x, float horizontal, float vertical, float trigger, int stick, int triggerLabel) {
        float y = activity.dp(63), r = Math.min(activity.dp(32), getWidth() / 9f);
        paint.setColor(colors.outline);
        canvas.drawCircle(x, y, r, paint);
        paint.setColor(colors.background);
        canvas.drawCircle(x, y, r - activity.dp(1), paint);
        paint.setColor(colors.outline);
        paint.setStrokeWidth(activity.dp(1));
        canvas.drawLine(x - r, y, x + r, y, paint);
        canvas.drawLine(x, y - r, x, y + r, paint);
        float length = Math.max(1f, (float) Math.hypot(horizontal, vertical));
        paint.setColor(colors.accent);
        float travel = r - activity.dp(6);
        canvas.drawCircle(x + horizontal / length * travel, y + vertical / length * travel, activity.dp(5), paint);
        label(canvas, activity.getString(stick), x, activity.dp(20));
        label(canvas, activity.getString(triggerLabel) + "  " + Math.round(trigger * 100) + "%", x, activity.dp(129));
        float yBar = activity.dp(142), left = x - r, right = x + r;
        paint.setColor(colors.outline);
        canvas.drawRoundRect(left, yBar, right, yBar + activity.dp(7), activity.dp(3), activity.dp(3), paint);
        paint.setColor(colors.accent);
        canvas.drawRoundRect(left, yBar, left + (right - left) * trigger, yBar + activity.dp(7),
            activity.dp(3), activity.dp(3), paint);
    }

    private void label(Canvas canvas, String label, float x, float y) {
        paint.setColor(colors.text);
        paint.setTextSize(activity.dp(12));
        paint.setTextAlign(Paint.Align.CENTER);
        canvas.drawText(label, x, y, paint);
    }
}
