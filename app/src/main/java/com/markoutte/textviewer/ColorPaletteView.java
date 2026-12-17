package com.markoutte.textviewer;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.MotionEvent;
import android.view.View;

/** Square dead-pixel-test colour picker: 4x4 cells, white and black are 2x2. */
public class ColorPaletteView extends View {

    public interface OnColorSelectedListener {
        void onColorSelected(int color);
    }

    private static final int[] COLORS = {
            0xFFFFFFFF, 0xFFFFFFFF, 0xFFFF0000, 0xFF00FF00,
            0xFFFFFFFF, 0xFFFFFFFF, 0xFF0000FF, 0xFF00FFFF,
            0xFFFF00FF, 0xFFFFFF00, 0xFF000000, 0xFF000000,
            0xFFFF8000, 0xFF8000FF, 0xFF000000, 0xFF000000
    };

    private final Paint paint = new Paint();
    private OnColorSelectedListener listener;
    private float downX;
    private float downY;
    private boolean moved;
    private final float touchSlop;

    public ColorPaletteView(Context context) {
        super(context);
        touchSlop = android.view.ViewConfiguration.get(context).getScaledTouchSlop();
        setFocusable(true);
    }

    public void setOnColorSelectedListener(OnColorSelectedListener listener) {
        this.listener = listener;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float size = Math.min(getWidth(), getHeight());
        float cell = size / 4f;
        float left = (getWidth() - size) / 2f;
        float top = (getHeight() - size) / 2f;
        for (int row = 0; row < 4; row++) {
            for (int col = 0; col < 4; col++) {
                paint.setColor(COLORS[row * 4 + col]);
                float x = left + col * cell;
                float y = top + row * cell;
                canvas.drawRect(x, y, x + cell, y + cell, paint);
            }
        }
    }

    private int colorAt(float x, float y) {
        float size = Math.min(getWidth(), getHeight());
        if (size <= 0f) return 0;
        float cell = size / 4f;
        float left = (getWidth() - size) / 2f;
        float top = (getHeight() - size) / 2f;
        int col = (int) ((x - left) / cell);
        int row = (int) ((y - top) / cell);
        if (col < 0 || col >= 4 || row < 0 || row >= 4) return 0;
        return COLORS[row * 4 + col];
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = event.getX();
                downY = event.getY();
                moved = false;
                return true;
            case MotionEvent.ACTION_MOVE:
                if (!moved && (Math.abs(event.getX() - downX) > touchSlop
                        || Math.abs(event.getY() - downY) > touchSlop)) {
                    moved = true;
                }
                return true;
            case MotionEvent.ACTION_UP:
                if (!moved && listener != null) {
                    int color = colorAt(event.getX(), event.getY());
                    if (color != 0) {
                        performClick();
                        listener.onColorSelected(color);
                    }
                }
                return true;
            case MotionEvent.ACTION_CANCEL:
                moved = false;
                return true;
            default:
                return true;
        }
    }

    @Override
    public boolean performClick() {
        return super.performClick();
    }
}
