package org.nx2a.shell;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;

final class CoverCrop extends View {
    private final Bitmap photo;
    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final RectF frame = new RectF();
    private final ScaleGestureDetector zoom;
    private float minimum, scale, left, top, lastX, lastY;

    CoverCrop(Context context, Bitmap photo) {
        super(context);
        this.photo = photo;
        setContentDescription(context.getString(R.string.crop_help));
        setBackgroundColor(0xff0e0e0f);
        zoom = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override public boolean onScale(ScaleGestureDetector detector) {
                float next = clamp(scale * detector.getScaleFactor(), minimum, 6 * minimum);
                float ratio = next / scale;
                left = detector.getFocusX() - (detector.getFocusX() - left) * ratio;
                top = detector.getFocusY() - (detector.getFocusY() - top) * ratio;
                scale = next;
                constrain();
                return true;
            }
        });
        zoom.setQuickScaleEnabled(false);
    }

    @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        float cropWidth = Math.min(width, height * 16f / 9);
        float cropHeight = cropWidth * 9 / 16;
        frame.set((width - cropWidth) / 2, (height - cropHeight) / 2, (width + cropWidth) / 2, (height + cropHeight) / 2);
        minimum = Math.max(frame.width() / photo.getWidth(), frame.height() / photo.getHeight());
        scale = minimum;
        left = frame.centerX() - photo.getWidth() * scale / 2;
        top = frame.centerY() - photo.getHeight() * scale / 2;
    }

    @Override protected void onDraw(Canvas canvas) {
        canvas.save();
        canvas.clipRect(frame);
        drawPhoto(canvas);
        canvas.restore();
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN && getParent() != null)
            getParent().requestDisallowInterceptTouchEvent(true);
        zoom.onTouchEvent(event);
        float x = event.getX(), y = event.getY();
        if (event.getActionMasked() == MotionEvent.ACTION_MOVE && event.getPointerCount() == 1 && !zoom.isInProgress()) {
            left += x - lastX;
            top += y - lastY;
            constrain();
        }
        int remaining = event.getActionMasked() == MotionEvent.ACTION_POINTER_UP && event.getActionIndex() == 0 ? 1 : 0;
        lastX = event.getX(remaining);
        lastY = event.getY(remaining);
        return true;
    }

    Bitmap result() {
        Bitmap result = Bitmap.createBitmap(960, 540, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(result);
        canvas.scale(result.getWidth() / frame.width(), result.getHeight() / frame.height());
        canvas.translate(-frame.left, -frame.top);
        drawPhoto(canvas);
        return result;
    }

    private void drawPhoto(Canvas canvas) {
        canvas.drawBitmap(photo, null, new RectF(left, top, left + photo.getWidth() * scale, top + photo.getHeight() * scale), paint);
    }

    private void constrain() {
        left = clamp(left, frame.right - photo.getWidth() * scale, frame.left);
        top = clamp(top, frame.bottom - photo.getHeight() * scale, frame.top);
        invalidate();
    }

    private static float clamp(float value, float min, float max) { return Math.max(min, Math.min(value, max)); }
}
