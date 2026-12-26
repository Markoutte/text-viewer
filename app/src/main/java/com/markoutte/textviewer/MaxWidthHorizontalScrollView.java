package com.markoutte.textviewer;

import android.content.Context;
import android.util.AttributeSet;
import android.widget.HorizontalScrollView;

/** A horizontal scroller that wraps its content up to a configurable maximum width. */
public class MaxWidthHorizontalScrollView extends HorizontalScrollView {

    private int maxWidth = Integer.MAX_VALUE;

    public MaxWidthHorizontalScrollView(Context context) {
        super(context);
    }

    public MaxWidthHorizontalScrollView(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public MaxWidthHorizontalScrollView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    public void setMaxWidth(int width) {
        int next = Math.max(1, width);
        if (maxWidth == next) return;
        maxWidth = next;
        requestLayout();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int mode = MeasureSpec.getMode(widthMeasureSpec);
        if (mode == MeasureSpec.EXACTLY) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec);
            return;
        }
        int available = MeasureSpec.getSize(widthMeasureSpec);
        int limit = maxWidth > 0 ? Math.min(maxWidth, 0x3fffffff) : 0;
        if (mode == MeasureSpec.AT_MOST && available > 0) {
            limit = limit > 0 ? Math.min(limit, available) : available;
        }
        if (limit <= 0) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec);
            return;
        }
        super.onMeasure(MeasureSpec.makeMeasureSpec(limit, MeasureSpec.AT_MOST),
                heightMeasureSpec);
        if (getChildCount() > 0) {
            int desired = getChildAt(0).getMeasuredWidth()
                    + getPaddingLeft() + getPaddingRight();
            int measuredWidth = Math.min(limit, desired);
            if (measuredWidth != getMeasuredWidth()) {
                setMeasuredDimension(measuredWidth, getMeasuredHeight());
            }
        }
    }
}
