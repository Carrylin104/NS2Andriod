package org.nx2a.shell;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.os.BatteryManager;
import android.os.Build;
import android.text.format.DateFormat;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.text.NumberFormat;
import java.util.Date;

/** Adapted from Swap2-Native 0.2.0.2-beta's HeaderStatus under the MIT license. */
final class ConsoleHeaderStatus extends LinearLayout {
    private final TextView clock, percent;
    private final View divider;
    private final ImageView battery;
    private final BatteryIcon icon;
    private final boolean showPercent;
    private int level = -1;
    private boolean charging;

    private final BroadcastReceiver status = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (Intent.ACTION_BATTERY_CHANGED.equals(intent.getAction())) readBattery(intent);
            update();
        }
    };

    ConsoleHeaderStatus(ShellActivity activity, boolean compact, int textColor, int secondary, int border) {
        super(activity);
        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER_VERTICAL);
        setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        showPercent = getResources().getConfiguration().screenWidthDp >= 380;

        clock = text(compact ? 13 : 15, textColor, 600);
        addView(clock, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));

        divider = new View(activity);
        divider.setBackgroundColor(border);
        divider.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LayoutParams dividerSize = new LayoutParams(activity.dp(1), activity.dp(compact ? 14 : 18));
        dividerSize.setMarginStart(activity.dp(compact ? 8 : 12));
        dividerSize.setMarginEnd(activity.dp(compact ? 8 : 12));
        addView(divider, dividerSize);

        percent = text(compact ? 12 : 13, secondary, 500);
        LayoutParams percentSize = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        percentSize.setMarginEnd(activity.dp(6));
        addView(percent, percentSize);

        icon = new BatteryIcon(getResources().getDisplayMetrics().density, textColor, secondary);
        battery = new ImageView(activity);
        battery.setImageDrawable(icon);
        battery.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        addView(battery, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
        update();
    }

    private TextView text(int size, int color, int weight) {
        TextView view = new TextView(getContext());
        view.setTextSize(size);
        view.setTextColor(color);
        view.setTypeface(Typeface.create(Typeface.SANS_SERIF, weight, false));
        view.setSingleLine(true);
        view.setIncludeFontPadding(false);
        view.setFontFeatureSettings("tnum");
        view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return view;
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        IntentFilter events = new IntentFilter(Intent.ACTION_BATTERY_CHANGED);
        events.addAction(Intent.ACTION_TIME_TICK);
        events.addAction(Intent.ACTION_TIME_CHANGED);
        events.addAction(Intent.ACTION_TIMEZONE_CHANGED);
        Context context = getContext();
        Intent batteryState = Build.VERSION.SDK_INT >= 33
            ? context.registerReceiver(status, events, Context.RECEIVER_NOT_EXPORTED)
            : context.registerReceiver(status, events);
        if (batteryState != null) readBattery(batteryState);
        update();
    }

    @Override protected void onDetachedFromWindow() {
        getContext().unregisterReceiver(status);
        super.onDetachedFromWindow();
    }

    private void readBattery(Intent state) {
        int raw = state.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int scale = state.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
        boolean present = state.getBooleanExtra(BatteryManager.EXTRA_PRESENT, true);
        level = present && raw >= 0 && scale > 0 ? Math.round(raw * 100f / scale) : -1;
        charging = state.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0;
    }

    private void update() {
        String now = DateFormat.getTimeFormat(getContext()).format(new Date());
        clock.setText(now);
        boolean available = level >= 0;
        divider.setVisibility(available ? VISIBLE : GONE);
        battery.setVisibility(available ? VISIBLE : GONE);
        percent.setVisibility(available && showPercent ? VISIBLE : GONE);
        if (available) {
            String percentage = NumberFormat.getPercentInstance().format(level / 100.0);
            percent.setText(percentage);
            icon.setLevel(level, charging);
            setContentDescription(now + ", " + getContext().getString(R.string.console_battery, percentage));
        } else {
            setContentDescription(now);
        }
    }

    private static final class BatteryIcon extends Drawable {
        private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint clear = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF shape = new RectF();
        private final Path bolt = new Path();
        private final float density;
        private final int width, height, textColor, secondary;
        private int level = 100;
        private int alpha = 255;
        private boolean charging;

        BatteryIcon(float density, int textColor, int secondary) {
            this.density = density;
            this.textColor = textColor;
            this.secondary = secondary;
            width = Math.round(28 * density);
            height = Math.round(16 * density);
            line.setStyle(Paint.Style.STROKE);
            line.setStrokeWidth(1.6f * density);
            line.setStrokeJoin(Paint.Join.ROUND);
            line.setStrokeCap(Paint.Cap.ROUND);
            line.setColor(textColor);
            clear.setStyle(Paint.Style.FILL_AND_STROKE);
            clear.setStrokeWidth(1.4f * density);
            clear.setStrokeJoin(Paint.Join.ROUND);
            clear.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.CLEAR));
        }

        void setLevel(int value, boolean plugged) {
            if (level == value && charging == plugged) return;
            level = value;
            charging = plugged;
            invalidateSelf();
        }

        @Override public void draw(Canvas canvas) {
            float d = density;
            float x = getBounds().left + (getBounds().width() - width) / 2f;
            float y = getBounds().top + (getBounds().height() - height) / 2f;
            float stroke = line.getStrokeWidth() / 2;
            shape.set(x + d + stroke, y + d + stroke, x + 25 * d - stroke, y + 15 * d - stroke);
            canvas.drawRoundRect(shape, 3.5f * d, 3.5f * d, line);
            float terminal = x + 27 * d - stroke;
            canvas.drawLine(terminal, y + 6 * d, terminal, y + 10 * d, line);

            float left = x + 4.2f * d;
            float chargeWidth = 17.6f * d * Math.max(0, Math.min(100, level)) / 100f;
            if (level > 0) chargeWidth = Math.max(chargeWidth, 1.5f * d);
            shape.set(left, y + 4.2f * d, left + chargeWidth, y + 11.8f * d);
            fill.setColor(charging || level <= 15 ? secondary : textColor);
            fill.setAlpha(alpha);
            if (!charging) {
                canvas.drawRoundRect(shape, 1.5f * d, 1.5f * d, fill);
                return;
            }

            int layer = canvas.saveLayer(x, y, x + width, y + height, null);
            canvas.drawRoundRect(shape, 1.5f * d, 1.5f * d, fill);
            float cx = x + 13 * d, cy = y + 8 * d;
            bolt.reset();
            bolt.moveTo(cx + 1.2f * d, cy - 4.6f * d);
            bolt.lineTo(cx - 2.8f * d, cy + 0.7f * d);
            bolt.lineTo(cx - 0.2f * d, cy + 0.7f * d);
            bolt.lineTo(cx - 1.2f * d, cy + 4.6f * d);
            bolt.lineTo(cx + 2.8f * d, cy - 0.7f * d);
            bolt.lineTo(cx + 0.2f * d, cy - 0.7f * d);
            bolt.close();
            canvas.drawPath(bolt, clear);
            fill.setColor(textColor);
            fill.setAlpha(alpha);
            canvas.drawPath(bolt, fill);
            canvas.restoreToCount(layer);
        }

        @Override public int getIntrinsicWidth() { return width; }
        @Override public int getIntrinsicHeight() { return height; }

        @Override public void setAlpha(int value) {
            alpha = value;
            line.setAlpha(value);
            invalidateSelf();
        }

        @Override public void setColorFilter(ColorFilter filter) {
            line.setColorFilter(filter);
            fill.setColorFilter(filter);
            invalidateSelf();
        }

        @SuppressWarnings("deprecation")
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
