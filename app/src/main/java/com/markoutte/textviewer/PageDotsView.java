package com.markoutte.textviewer;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.View;

/** Three small page-indicator dots; the active one is highlighted with the accent colour. */
public final class PageDotsView extends View {

    private final Paint activePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint inactivePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float density;
    private final float dotRadius;
    private final float dotGap;
    private int count = 3;
    private int selectedIndex;

    public PageDotsView(Context context) {
        this(context, null);
    }

    public PageDotsView(Context context, AttributeSet attrs) {
        super(context, attrs);
        density = getResources().getDisplayMetrics().density;
        dotRadius = 3.5f * density;
        dotGap = 9f * density;
        activePaint.setColor(getResources().getColor(R.color.accent));
        activePaint.setStyle(Paint.Style.FILL);
        inactivePaint.setColor(getResources().getColor(R.color.text_secondary));
        inactivePaint.setStyle(Paint.Style.FILL);
        inactivePaint.setAlpha(115);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
    }

    void setPageCount(int value) {
        count = Math.max(1, value);
        requestLayout();
        invalidate();
    }

    void setSelectedPage(int index) {
        int clamped = Math.max(0, Math.min(count - 1, index));
        if (selectedIndex == clamped) return;
        selectedIndex = clamped;
        invalidate();
    }

    int getSelectedPage() {
        return selectedIndex;
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        float dotsWidth = count * dotRadius * 2f + Math.max(0, count - 1) * dotGap;
        int width = (int) Math.ceil(dotsWidth) + getPaddingLeft() + getPaddingRight();
        int height = (int) Math.ceil(dotRadius * 2f)
                + getPaddingTop() + getPaddingBottom();
        setMeasuredDimension(
                resolveSize(width, widthMeasureSpec),
                resolveSize(height, heightMeasureSpec));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float totalWidth = count * dotRadius * 2f + Math.max(0, count - 1) * dotGap;
        float startX = (getWidth() - totalWidth) / 2f + dotRadius;
        float centerY = getHeight() / 2f;
        for (int i = 0; i < count; i++) {
            float cx = startX + i * (dotRadius * 2f + dotGap);
            canvas.drawCircle(cx, centerY, dotRadius,
                    i == selectedIndex ? activePaint : inactivePaint);
        }
    }
}
