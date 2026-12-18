package com.markoutte.textviewer;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

/** A subtle wavy line marking the end of an expanded folder's contents. */
public class WaveLineView extends View {

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final float density;

    public WaveLineView(Context context, int color) {
        super(context);
        density = getResources().getDisplayMetrics().density;
        paint.setColor(color);
        paint.setAlpha(170);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1.4f * density);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float width = getWidth();
        float height = getHeight();
        if (width <= 0f || height <= 0f) return;
        float centerY = height / 2f;
        float amplitude = 3.2f * density;
        float halfWave = 9f * density;
        path.reset();
        path.moveTo(0f, centerY);
        float x = 0f;
        int index = 0;
        while (x < width) {
            float end = Math.min(width, x + halfWave);
            float span = end - x;
            float direction = (index % 2 == 0) ? -1f : 1f;
            float peak = centerY + direction * amplitude * 1.33f;
            path.cubicTo(x + span * 0.33f, peak,
                    x + span * 0.67f, peak, end, centerY);
            x = end;
            index++;
        }
        canvas.drawPath(path, paint);
    }
}
