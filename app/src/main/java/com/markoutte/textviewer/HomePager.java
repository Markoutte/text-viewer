package com.markoutte.textviewer;

import android.animation.ValueAnimator;
import android.content.Context;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;

/** A lightweight horizontal pager with three full-width pages and snapping. */
public final class HomePager extends ViewGroup {

    interface OnPageChangeListener {
        void onPageSelected(int position);
        void onPageScrolled(float position);
    }

    private final int touchSlop;
    private final int minFlingVelocity;
    private final int maxFlingVelocity;
    private VelocityTracker velocityTracker;
    private float downX;
    private float downY;
    private float lastX;
    private int activePointerId = -1;
    private boolean dragging;
    private int currentPage;
    private boolean pagingEnabled = true;
    private ValueAnimator settleAnimator;
    private OnPageChangeListener listener;
    private boolean laidOutOnce;
    private boolean selectionDispatched;
    private int lastLaidOutWidth;

    public HomePager(Context context) {
        this(context, null);
    }

    public HomePager(Context context, AttributeSet attrs) {
        super(context, attrs);
        ViewConfiguration configuration = ViewConfiguration.get(context);
        touchSlop = configuration.getScaledTouchSlop();
        minFlingVelocity = configuration.getScaledMinimumFlingVelocity();
        maxFlingVelocity = configuration.getScaledMaximumFlingVelocity();
        setClipChildren(true);
    }

    void setOnPageChangeListener(OnPageChangeListener value) {
        listener = value;
    }

    int getCurrentPage() {
        return currentPage;
    }

    float getCurrentPosition() {
        int width = getWidth();
        if (width <= 0) return currentPage;
        return (float) getScrollX() / (float) width;
    }

    void setPagingEnabled(boolean enabled) {
        if (pagingEnabled == enabled) return;
        pagingEnabled = enabled;
        if (!enabled) {
            cancelSettle();
            dragging = false;
            releaseVelocityTracker();
            snapToPage(currentPage, true);
        }
    }

    void setCurrentPage(int page, boolean animate) {
        int max = Math.max(0, getChildCount() - 1);
        int target = Math.max(0, Math.min(max, page));
        boolean changed = currentPage != target || !selectionDispatched;
        currentPage = target;
        if (changed) dispatchSelected(target);
        if (getWidth() <= 0) {
            requestLayout();
            return;
        }
        if (animate) {
            animateToPage(target);
        } else {
            cancelSettle();
            scrollTo(target * getWidth(), 0);
            dispatchScrolled();
        }
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int width = MeasureSpec.getSize(widthMeasureSpec);
        int height = MeasureSpec.getSize(heightMeasureSpec);
        setMeasuredDimension(width, height);
        int childWidthSpec = MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY);
        int childHeightSpec = MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY);
        int count = getChildCount();
        for (int i = 0; i < count; i++) {
            getChildAt(i).measure(childWidthSpec, childHeightSpec);
        }
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int width = r - l;
        int height = b - t;
        int count = getChildCount();
        for (int i = 0; i < count; i++) {
            View child = getChildAt(i);
            child.layout(i * width, 0, (i + 1) * width, height);
        }
        if (width > 0 && (!laidOutOnce || width != lastLaidOutWidth)) {
            laidOutOnce = true;
            lastLaidOutWidth = width;
            cancelSettle();
            scrollTo(currentPage * width, 0);
            dispatchScrolled();
        }
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent event) {
        if (!pagingEnabled || getChildCount() <= 1) return false;
        int action = event.getActionMasked();
        switch (action) {
            case MotionEvent.ACTION_DOWN:
                beginTouch(event);
                return false;
            case MotionEvent.ACTION_MOVE: {
                if (activePointerId == -1) return false;
                int index = event.findPointerIndex(activePointerId);
                if (index < 0) return false;
                float x = event.getX(index);
                float y = event.getY(index);
                float dx = x - downX;
                float dy = y - downY;
                if (Math.abs(dx) > touchSlop && Math.abs(dx) > Math.abs(dy)) {
                    dragging = true;
                    cancelSettle();
                    lastX = x;
                    if (getParent() != null) {
                        getParent().requestDisallowInterceptTouchEvent(true);
                    }
                    return true;
                }
                return false;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                releaseVelocityTracker();
                activePointerId = -1;
                dragging = false;
                return false;
            default:
                return false;
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (!pagingEnabled || getChildCount() <= 1) return false;
        int action = event.getActionMasked();
        switch (action) {
            case MotionEvent.ACTION_DOWN:
                beginTouch(event);
                return true;
            case MotionEvent.ACTION_POINTER_DOWN: {
                int pointerIndex = event.getActionIndex();
                activePointerId = event.getPointerId(pointerIndex);
                lastX = event.getX(pointerIndex);
                downX = lastX;
                if (velocityTracker != null) velocityTracker.clear();
                return true;
            }
            case MotionEvent.ACTION_MOVE: {
                if (activePointerId == -1) return true;
                int index = event.findPointerIndex(activePointerId);
                if (index < 0) return true;
                if (velocityTracker != null) velocityTracker.addMovement(event);
                float x = event.getX(index);
                if (!dragging) {
                    float dx = x - downX;
                    if (Math.abs(dx) > touchSlop) {
                        dragging = true;
                        lastX = x;
                    }
                    return true;
                }
                float delta = lastX - x;
                lastX = x;
                if (getParent() != null) {
                    getParent().requestDisallowInterceptTouchEvent(true);
                }
                cancelSettle();
                int maxScroll = Math.max(0, (getChildCount() - 1) * getWidth());
                int next = Math.max(0, Math.min(maxScroll, getScrollX() + Math.round(delta)));
                scrollTo(next, 0);
                dispatchScrolled();
                return true;
            }
            case MotionEvent.ACTION_POINTER_UP: {
                int pointerIndex = event.getActionIndex();
                int pointerId = event.getPointerId(pointerIndex);
                if (pointerId == activePointerId) {
                    int newIndex = pointerIndex == 0 ? 1 : 0;
                    if (newIndex < event.getPointerCount()) {
                        activePointerId = event.getPointerId(newIndex);
                        lastX = event.getX(newIndex);
                    }
                }
                return true;
            }
            case MotionEvent.ACTION_UP: {
                if (!dragging) {
                    releaseVelocityTracker();
                    activePointerId = -1;
                    return true;
                }
                dragging = false;
                if (velocityTracker != null) {
                    velocityTracker.addMovement(event);
                    velocityTracker.computeCurrentVelocity(1000, maxFlingVelocity);
                }
                float velocityX = velocityTracker == null || activePointerId == -1
                        ? 0f : velocityTracker.getXVelocity(activePointerId);
                int width = getWidth();
                float position = width > 0 ? (float) getScrollX() / (float) width : currentPage;
                int maxPage = getChildCount() - 1;
                int target;
                if (Math.abs(velocityX) > minFlingVelocity) {
                    if (velocityX < 0f) {
                        target = Math.min(maxPage, (int) Math.floor(position) + 1);
                    } else {
                        target = Math.max(0, (int) Math.ceil(position) - 1);
                    }
                } else {
                    target = Math.max(0, Math.min(maxPage, Math.round(position)));
                }
                releaseVelocityTracker();
                activePointerId = -1;
                if (target != currentPage) {
                    currentPage = target;
                    dispatchSelected(target);
                }
                animateToPage(target);
                return true;
            }
            case MotionEvent.ACTION_CANCEL: {
                dragging = false;
                releaseVelocityTracker();
                activePointerId = -1;
                animateToPage(currentPage);
                return true;
            }
            default:
                return true;
        }
    }

    private void beginTouch(MotionEvent event) {
        if (velocityTracker == null) {
            velocityTracker = VelocityTracker.obtain();
        } else {
            velocityTracker.clear();
        }
        velocityTracker.addMovement(event);
        activePointerId = event.getPointerId(0);
        downX = event.getX(0);
        downY = event.getY(0);
        lastX = downX;
        dragging = false;
    }

    private void releaseVelocityTracker() {
        if (velocityTracker != null) {
            velocityTracker.recycle();
            velocityTracker = null;
        }
    }

    private void cancelSettle() {
        if (settleAnimator != null) {
            settleAnimator.cancel();
            settleAnimator = null;
        }
    }

    private void snapToPage(int page, boolean notify) {
        int width = getWidth();
        if (width <= 0) return;
        cancelSettle();
        scrollTo(page * width, 0);
        dispatchScrolled(notify);
    }

    private void animateToPage(final int page) {
        int width = getWidth();
        if (width <= 0) return;
        final int targetX = page * width;
        final int startX = getScrollX();
        if (startX == targetX) {
            dispatchScrolled();
            return;
        }
        cancelSettle();
        settleAnimator = ValueAnimator.ofInt(startX, targetX);
        settleAnimator.setDuration(260L);
        settleAnimator.setInterpolator(new DecelerateInterpolator(1.6f));
        settleAnimator.addUpdateListener(animation -> {
            scrollTo((Integer) animation.getAnimatedValue(), 0);
            dispatchScrolled();
        });
        settleAnimator.start();
    }

    private void dispatchSelected(int position) {
        selectionDispatched = true;
        if (listener != null) listener.onPageSelected(position);
    }

    private void dispatchScrolled() {
        dispatchScrolled(true);
    }

    private void dispatchScrolled(boolean notify) {
        if (!notify || listener == null) return;
        int width = getWidth();
        if (width <= 0) return;
        listener.onPageScrolled((float) getScrollX() / (float) width);
    }
}
