package org.nx2a.shell;

import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.hardware.input.InputManager;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Shows the console shortcuts when Android exposes a gamepad input source. */
final class ConsoleGamepadHints extends HorizontalScrollView implements InputManager.InputDeviceListener {
    private final InputManager devices;
    private final boolean compact;
    private final int ink, muted, outline;
    private final View primary, back, settings, browse, pages;
    private final TextView primaryLabel;
    private boolean connected;

    ConsoleGamepadHints(ShellActivity activity, boolean compact, int textColor, int muted, int outline) {
        super(activity);
        devices = activity.getSystemService(InputManager.class);
        this.compact = compact;
        ink = textColor;
        this.muted = muted;
        this.outline = outline;
        setFillViewport(true);
        setFocusable(false);
        setHorizontalScrollBarEnabled(false);
        setOverScrollMode(OVER_SCROLL_NEVER);
        setVisibility(GONE);
        LinearLayout row = new LinearLayout(activity);
        row.setGravity(Gravity.CENTER);
        primaryLabel = label("");
        primary = hint(primaryLabel, "A");
        back = hint(label(activity.getText(R.string.settings_back)), "B");
        settings = hint(label(activity.getText(R.string.console_hint_settings)), "Y");
        browse = hint(label(activity.getText(R.string.console_hint_browse)), "X");
        pages = hint(label(activity.getText(R.string.console_hint_pages)), "L", "R");
        for (View item : new View[]{primary, back, settings, browse, pages}) {
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, -2);
            if (item != primary) params.setMarginStart(dp(compact ? 18 : 24));
            row.addView(item, params);
            item.setVisibility(GONE);
        }
        addView(row, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
    }

    void update(CharSequence primaryAction, boolean hasGame) {
        primaryLabel.setText(primaryAction);
        primary.setContentDescription(TextUtils.isEmpty(primaryAction) ? null : "A " + primaryAction);
        primary.setVisibility(TextUtils.isEmpty(primaryAction) ? GONE : VISIBLE);
        int show = hasGame ? VISIBLE : GONE;
        back.setVisibility(show);
        settings.setVisibility(show);
        browse.setVisibility(show);
        pages.setVisibility(show);
        updateVisibility();
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (devices != null) devices.registerInputDeviceListener(this, new Handler(Looper.getMainLooper()));
        refresh();
    }

    @Override protected void onDetachedFromWindow() {
        if (devices != null) devices.unregisterInputDeviceListener(this);
        connected = false;
        super.onDetachedFromWindow();
    }

    @Override public void onInputDeviceAdded(int id) { refresh(); }
    @Override public void onInputDeviceChanged(int id) { refresh(); }
    @Override public void onInputDeviceRemoved(int id) { refresh(); }

    private void refresh() {
        connected = false;
        if (devices != null) for (int id : devices.getInputDeviceIds()) {
            InputDevice device = devices.getInputDevice(id);
            if (device != null && !device.isVirtual() && device.supportsSource(InputDevice.SOURCE_GAMEPAD)) {
                connected = true;
                break;
            }
        }
        updateVisibility();
    }

    private void updateVisibility() {
        boolean hasAction = primary.getVisibility() == VISIBLE || back.getVisibility() == VISIBLE;
        setVisibility(connected && hasAction ? VISIBLE : GONE);
    }

    private View hint(TextView label, String... buttons) {
        LinearLayout item = new LinearLayout(getContext());
        item.setGravity(Gravity.CENTER_VERTICAL);
        int size = dp(compact ? 18 : 22);
        for (String button : buttons) {
            TextView cap = new TextView(getContext());
            cap.setText(button);
            cap.setTextColor(ink);
            cap.setTextSize(compact ? 11 : 12);
            cap.setTypeface(Typeface.create(Typeface.DEFAULT, 750, false));
            cap.setGravity(Gravity.CENTER);
            cap.setIncludeFontPadding(false);
            cap.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            GradientDrawable ring = new GradientDrawable();
            ring.setShape(GradientDrawable.OVAL);
            ring.setColor(Color.TRANSPARENT);
            ring.setStroke(Math.max(1, dp(1)), outline);
            cap.setBackground(ring);
            LinearLayout.LayoutParams placement = new LinearLayout.LayoutParams(size, size);
            if (item.getChildCount() > 0) placement.setMarginStart(dp(3));
            item.addView(cap, placement);
        }
        item.addView(label);
        item.setFocusable(false);
        item.setContentDescription(String.join(" ", buttons) + " " + label.getText());
        item.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        return item;
    }

    private TextView label(CharSequence text) {
        TextView label = new TextView(getContext());
        label.setText(text);
        label.setTextColor(muted);
        label.setTextSize(compact ? 12 : 13);
        label.setSingleLine();
        label.setEllipsize(TextUtils.TruncateAt.END);
        label.setMaxWidth(dp(compact ? 140 : 176));
        label.setPaddingRelative(dp(6), 0, 0, 0);
        label.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return label;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
