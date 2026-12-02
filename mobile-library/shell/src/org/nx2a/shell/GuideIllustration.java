package org.nx2a.shell;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.widget.ImageView;

/** An annotated guide screenshot. Target coordinates are relative to the full image. */
final class GuideIllustration extends View {
    private static final int MAX_WIDTH_DP = 460;
    private static final int TARGET_COLOR = 0xffe31c39;

    private final int resource, frameColor;
    private final float[] targets;
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF highlight = new RectF();
    private Drawable screenshot;

    GuideIllustration(ShellActivity activity, int drawable, CharSequence description, float... targets) {
        super(activity);
        if (targets.length % 4 != 0) throw new IllegalArgumentException("Each guide target needs four coordinates");
        for (int i = 0; i < targets.length; i += 4) {
            if (!(targets[i] >= 0 && targets[i + 1] >= 0 && targets[i + 2] <= 1 && targets[i + 3] <= 1
                    && targets[i] < targets[i + 2] && targets[i + 1] < targets[i + 3])) {
                throw new IllegalArgumentException("Guide target must be a non-empty rectangle within the screenshot");
            }
        }
        resource = drawable;
        frameColor = activity.launcherColors().outline;
        this.targets = targets.clone();
        stroke.setStyle(Paint.Style.STROKE);
        setContentDescription(description);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
    }

    @Override public CharSequence getAccessibilityClassName() { return ImageView.class.getName(); }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        screenshot = getContext().getDrawable(resource);
        requestLayout();
        invalidate();
    }

    @Override protected void onDetachedFromWindow() {
        screenshot = null;
        super.onDetachedFromWindow();
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int maxWidth = Math.round(MAX_WIDTH_DP * getResources().getDisplayMetrics().density);
        int horizontalPadding = getPaddingLeft() + getPaddingRight();
        int width = MeasureSpec.getMode(widthSpec) == MeasureSpec.UNSPECIFIED ? maxWidth
            : Math.max(0, Math.min(maxWidth, MeasureSpec.getSize(widthSpec) - horizontalPadding));
        int height = screenshot == null || screenshot.getIntrinsicWidth() <= 0 ? 0
            : Math.round(width * (screenshot.getIntrinsicHeight() / (float) screenshot.getIntrinsicWidth()));
        setMeasuredDimension(resolveSize(width + horizontalPadding, widthSpec),
            resolveSize(height + getPaddingTop() + getPaddingBottom(), heightSpec));
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (screenshot == null) return;
        int sourceWidth = screenshot.getIntrinsicWidth();
        int sourceHeight = screenshot.getIntrinsicHeight();
        if (sourceWidth <= 0 || sourceHeight <= 0) return;

        float density = getResources().getDisplayMetrics().density;
        int roomWidth = getWidth() - getPaddingLeft() - getPaddingRight();
        int roomHeight = getHeight() - getPaddingTop() - getPaddingBottom();
        float scale = Math.min(Math.min(roomWidth, MAX_WIDTH_DP * density) / sourceWidth, roomHeight / (float) sourceHeight);
        if (scale <= 0) return;
        int width = Math.round(sourceWidth * scale), height = Math.round(sourceHeight * scale);
        int left = getPaddingLeft() + (roomWidth - width) / 2;
        int top = getPaddingTop() + (roomHeight - height) / 2;
        screenshot.setBounds(left, top, left + width, top + height);
        screenshot.draw(canvas);

        stroke.setColor(frameColor);
        stroke.setStrokeWidth(density);
        float frameInset = density / 2;
        canvas.drawRect(left + frameInset, top + frameInset,
            left + width - frameInset, top + height - frameInset, stroke);

        float haloWidth = 5f * density;
        float inset = haloWidth / 2;
        for (int i = 0; i < targets.length; i += 4) {
            highlight.set(Math.max(left + inset, left + targets[i] * width),
                Math.max(top + inset, top + targets[i + 1] * height),
                Math.min(left + width - inset, left + targets[i + 2] * width),
                Math.min(top + height - inset, top + targets[i + 3] * height));
            if (highlight.isEmpty()) continue;
            float radius = Math.min(5 * density, Math.min(highlight.width(), highlight.height()) / 4);
            stroke.setColor(Color.WHITE);
            stroke.setStrokeWidth(haloWidth);
            canvas.drawRoundRect(highlight, radius, radius, stroke);
            stroke.setColor(TARGET_COLOR);
            stroke.setStrokeWidth(3f * density);
            canvas.drawRoundRect(highlight, radius, radius, stroke);
        }
    }
}
