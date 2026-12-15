package com.markoutte.textviewer;

import android.content.Context;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.HorizontalScrollView;

/**
 * A HorizontalScrollView that can measure its child at exactly the viewport width.
 *
 * <p>Plain HorizontalScrollView always measures children with an UNSPECIFIED width,
 * which makes a TextView lay out long lines at full length instead of wrapping. In wrap
 * mode this view measures the child with an EXACT width and disables horizontal
 * scrolling.</p>
 */
public class WrapHorizontalScrollView extends HorizontalScrollView {

    private boolean wrapContent = true;

    public WrapHorizontalScrollView(Context context) {
        super(context);
    }

    public WrapHorizontalScrollView(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public WrapHorizontalScrollView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    public void setWrapContent(boolean wrap) {
        if (wrapContent != wrap) {
            wrapContent = wrap;
            requestLayout();
            scrollTo(0, 0);
        }
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        return !wrapContent && super.onInterceptTouchEvent(ev);
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        return !wrapContent && super.onTouchEvent(ev);
    }

    @Override
    protected void measureChildWithMargins(View child, int parentWidthMeasureSpec,
                                           int widthUsed, int parentHeightMeasureSpec,
                                           int heightUsed) {
        if (!wrapContent) {
            super.measureChildWithMargins(child, parentWidthMeasureSpec, widthUsed,
                    parentHeightMeasureSpec, heightUsed);
            return;
        }
        int availableWidth = MeasureSpec.getSize(parentWidthMeasureSpec)
                - getPaddingLeft() - getPaddingRight() - widthUsed;
        int childWidthSpec = MeasureSpec.makeMeasureSpec(
                Math.max(0, availableWidth), MeasureSpec.EXACTLY);
        int childHeightSpec = ViewGroup.getChildMeasureSpec(parentHeightMeasureSpec,
                getPaddingTop() + getPaddingBottom() + heightUsed,
                child.getLayoutParams().height);
        child.measure(childWidthSpec, childHeightSpec);
    }
}
