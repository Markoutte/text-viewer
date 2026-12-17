package com.markoutte.textviewer;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

/** Small animated line wave shown while a voice note is being recorded. */
final class RecordingWaveView extends View {

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final float density;
    private boolean running;
    private float phase;

    RecordingWaveView(Context context, int color) {
        super(context);
        density = context.getResources().getDisplayMetrics().density;
        paint.setColor(color);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(2.4f));
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        setLayerType(View.LAYER_TYPE_SOFTWARE, null);
    }

    private float dp(float value) {
        return value * density;
    }

    void startWave() {
        if (running) return;
        running = true;
        phase = 0f;
        invalidate();
        postOnAnimation(ticker);
    }

    void stopWave() {
        running = false;
        removeCallbacks(ticker);
    }

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            if (!running) return;
            phase = (phase + 0.025f) % 1f;
            invalidate();
            postOnAnimation(this);
        }
    };

    @Override
    protected void onDetachedFromWindow() {
        stopWave();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float width = getWidth();
        float height = getHeight();
        if (width <= 0 || height <= 0) return;
        float margin = dp(4f);
        float startX = margin;
        float endX = width - margin;
        float centerY = height / 2f;
        float amplitude = Math.max(dp(5f), height * 0.28f);
        float span = Math.max(1f, endX - startX);
        path.reset();
        int steps = 64;
        int crests = 2;
        for (int i = 0; i <= steps; i++) {
            float t = i / (float) steps;
            float x = startX + span * t;
            // Two crests moving left-to-right as phase increases.
            float angle = (float) (Math.PI * 2.0 * (crests * t - phase));
            float envelope = (float) Math.sin(Math.PI * t);
            float y = centerY + (float) Math.sin(angle) * amplitude
                    * Math.max(0.25f, envelope);
            if (i == 0) path.moveTo(x, y);
            else path.lineTo(x, y);
        }
        canvas.drawPath(path, paint);
    }
}
