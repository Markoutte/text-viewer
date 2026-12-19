package com.markoutte.textviewer;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;

/** Red circular background that can be scaled independently from the mic icon. */
final class AudioPulseDrawable extends Drawable {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Rect bounds = new Rect();
    private float scale = 1.5f;

    AudioPulseDrawable(int color) {
        paint.setColor(color);
        paint.setStyle(Paint.Style.FILL);
    }

    void setScale(float value) {
        value = Math.max(0.1f, value);
        if (Math.abs(scale - value) < 0.001f) return;
        scale = value;
        invalidateSelf();
    }

    float getScale() {
        return scale;
    }

    @Override
    public void draw(Canvas canvas) {
        bounds.set(getBounds());
        if (bounds.width() <= 0 || bounds.height() <= 0) return;
        float centerX = bounds.exactCenterX();
        float centerY = bounds.exactCenterY();
        float radius = Math.min(bounds.width(), bounds.height()) / 2f * scale;
        canvas.drawCircle(centerX, centerY, radius, paint);
    }

    @Override
    public void setAlpha(int alpha) {
        paint.setAlpha(alpha);
        invalidateSelf();
    }

    @Override
    public void setColorFilter(ColorFilter colorFilter) {
        paint.setColorFilter(colorFilter);
        invalidateSelf();
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
