package org.nx2a.shell;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;

/** Monochrome adaptation of the Swap2-Native cover frame. */
final class ConsoleCoverFrame extends Drawable {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF path = new RectF();
    private final float density;
    private final int padding, ink, edge;
    private boolean visible;

    ConsoleCoverFrame(float density, int padding, int ink, int edge) {
        this.density = density;
        this.padding = padding;
        this.ink = ink;
        this.edge = edge;
        paint.setStyle(Paint.Style.STROKE);
    }

    @Override public boolean isStateful() { return true; }

    @Override protected boolean onStateChange(int[] states) {
        boolean selected = false;
        for (int state : states) {
            if (state == android.R.attr.state_selected || state == android.R.attr.state_focused) selected = true;
        }
        if (visible == selected) return false;
        visible = selected;
        invalidateSelf();
        return true;
    }

    @Override public void draw(Canvas canvas) {
        Rect bounds = getBounds();
        int side = bounds.width() - 2 * padding;
        if (!visible || side <= 0) return;
        float gap = 3.5f * density;
        float offset = 1.25f * density;
        float radius = 15.5f * density;
        path.set(bounds.left + padding, bounds.top + padding,
            bounds.left + padding + side, bounds.top + padding + side);
        path.inset(-gap, -gap);
        paint.setColor(edge);
        paint.setAlpha(170);
        paint.setStrokeWidth(density);
        path.offset(-offset, -offset);
        canvas.drawRoundRect(path, radius, radius, paint);
        path.offset(2 * offset, 2 * offset);
        canvas.drawRoundRect(path, radius, radius, paint);
        path.offset(-offset, -offset);
        paint.setColor(ink);
        paint.setStrokeWidth(1.75f * density);
        canvas.drawRoundRect(path, radius, radius, paint);
    }

    @Override public void setAlpha(int alpha) {}
    @Override public void setColorFilter(ColorFilter filter) { paint.setColorFilter(filter); invalidateSelf(); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
