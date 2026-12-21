package com.markoutte.textviewer;

import android.content.Context;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.LinearLayout;

/** A full-screen editor surface that can be dragged down to dismiss. */
public class SwipeDownDismissLayout extends LinearLayout {

    public interface OnDismissListener {
        void onDismissRequested();
    }

    private final int touchSlop;
    private final float thresholdMin;
    private float downRawX;
    private float downRawY;
    private boolean dragging;
    private boolean dragAllowed;
    private OnDismissListener dismissListener;

    public SwipeDownDismissLayout(Context context) {
        super(context);
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        thresholdMin = 48f * context.getResources().getDisplayMetrics().density;
    }

    public void setOnDismissListener(OnDismissListener listener) {
        dismissListener = listener;
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        int action = ev.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            downRawX = ev.getRawX();
            downRawY = ev.getRawY();
            dragging = false;
            dragAllowed = !touchCanScrollUp(ev);
            animate().cancel();
            return false;
        }
        if (action == MotionEvent.ACTION_MOVE && dragAllowed && !dragging) {
            float dx = ev.getRawX() - downRawX;
            float dy = ev.getRawY() - downRawY;
            if (dy > touchSlop && dy > Math.abs(dx)) {
                dragging = true;
                animate().cancel();
                setTranslationY(Math.max(0f, dy - touchSlop));
                return true;
            }
        }
        return dragging;
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        int action = ev.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            downRawX = ev.getRawX();
            downRawY = ev.getRawY();
            dragging = false;
            dragAllowed = !touchCanScrollUp(ev);
            animate().cancel();
            return true;
        }
        if (action == MotionEvent.ACTION_MOVE) {
            float dx = ev.getRawX() - downRawX;
            float dy = ev.getRawY() - downRawY;
            if (!dragging && dragAllowed && dy > touchSlop && dy > Math.abs(dx)) {
                dragging = true;
                animate().cancel();
            }
            if (dragging) {
                setTranslationY(Math.max(0f, dy - touchSlop));
            }
            return true;
        }
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            float dy = Math.max(0f, ev.getRawY() - downRawY - touchSlop);
            boolean dismiss = dragging && action == MotionEvent.ACTION_UP
                    && dy > Math.max(thresholdMin, getHeight() * 0.12f);
            dragging = false;
            animate().cancel();
            float hideDistance = getHeight();
            View root = getRootView();
            if (root != null && root.getHeight() > hideDistance) {
                hideDistance = root.getHeight();
            }
            if (hideDistance <= 0f) {
                hideDistance = getResources().getDisplayMetrics().heightPixels;
            }
            animate().translationY(dismiss ? hideDistance : 0f)
                    .setDuration(dismiss ? 170L : 150L)
                    .setInterpolator(new DecelerateInterpolator())
                    .withEndAction(() -> {
                        if (dismiss && dismissListener != null) {
                            dismissListener.onDismissRequested();
                        }
                    })
                    .start();
            return true;
        }
        return true;
    }

    private boolean touchCanScrollUp(MotionEvent ev) {
        View target = findChildAt(this, ev.getX(), ev.getY());
        for (View view = target; view != null && view != this;
             view = view.getParent() instanceof View ? (View) view.getParent() : null) {
            if (view.canScrollVertically(-1)) return true;
        }
        return false;
    }

    private static View findChildAt(ViewGroup parent, float x, float y) {
        for (int i = parent.getChildCount() - 1; i >= 0; i--) {
            View child = parent.getChildAt(i);
            if (child.getVisibility() != View.VISIBLE) continue;
            float localX = x + parent.getScrollX() - child.getLeft();
            float localY = y + parent.getScrollY() - child.getTop();
            if (localX < 0f || localY < 0f
                    || localX >= child.getWidth() || localY >= child.getHeight()) {
                continue;
            }
            if (child instanceof ViewGroup) {
                View nested = findChildAt((ViewGroup) child, localX, localY);
                if (nested != null) return nested;
            }
            return child;
        }
        return null;
    }
}
