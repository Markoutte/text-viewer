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
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;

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
    private int scrimInsetLeft;
    private int scrimInsetTop;
    private int scrimInsetRight;
    private int scrimInsetBottom;

    public HomePager(Context context) {
        this(context, null);
    }

    public HomePager(Context context, AttributeSet attrs) {
        super(context, attrs);
        ViewConfiguration configuration = ViewConfiguration.get(context);
        touchSlop = configuration.getScaledTouchSlop();
        minFlingVelocity = configuration.getScaledMinimumFlingVelocity();
        maxFlingVelocity = configuration.getScaledMaximumFlingVelocity();
        setClipChildren(false);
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

    void setScrimInsets(int left, int top, int right, int bottom) {
        scrimInsetLeft = Math.max(0, left);
        scrimInsetTop = Math.max(0, top);
        scrimInsetRight = Math.max(0, right);
        scrimInsetBottom = Math.max(0, bottom);
        for (int i = 0; i < getChildCount(); i++) {
            View page = getChildAt(i);
            if (page == null) continue;
            View scrim = page.findViewWithTag("page_scrim");
            if (scrim != null) updateScrimParams(scrim);
        }
    }

    void setPageInsets(int left, int top, int right, int bottom) {
        int l = Math.max(0, left);
        int t = Math.max(0, top);
        int r = Math.max(0, right);
        int b = Math.max(0, bottom);
        for (int i = 0; i < getChildCount(); i++) {
            View page = getChildAt(i);
            if (page != null) page.setPadding(l, t, r, b);
        }
    }

    void setCurrentPagePush(int page) {
        int max = Math.max(0, getChildCount() - 1);
        int target = Math.max(0, Math.min(max, page));
        if (target == currentPage) return;
        int width = getWidth();
        if (width <= 0) {
            setCurrentPage(target, false);
            return;
        }
        int old = currentPage;
        cancelSettle();
        resetPageTransforms();
        currentPage = target;
        dispatchSelected(target);
        scrollTo(target * width, 0);
        dispatchScrolled();
        final View incoming = getChildAt(target);
        final View outgoing = getChildAt(old);
        if (incoming == null || outgoing == null) return;
        final PathInterpolator interpolator = new PathInterpolator(0.23f, 0f, 0.16f, 1f);
        final long duration = 460L;
        final float oldBase = (old - target) * width;
        final boolean forward = target > old;
        if (forward) {
            incoming.setTranslationX(width);
            outgoing.setTranslationX(-oldBase);
            View outgoingScrim = ensureScrim(outgoing);
            outgoingScrim.setAlpha(0f);
            outgoingScrim.setVisibility(View.VISIBLE);
            incoming.animate().translationX(0f)
                    .setDuration(duration).setInterpolator(interpolator).start();
            outgoingScrim.animate().alpha(1f)
                    .setDuration(duration).setInterpolator(new DecelerateInterpolator(1.6f))
                    .start();
        } else {
            incoming.setTranslationX(0f);
            View incomingScrim = ensureScrim(incoming);
            incomingScrim.setVisibility(View.VISIBLE);
            incomingScrim.setAlpha(1f);
            outgoing.setTranslationX(-oldBase);
            outgoing.animate().translationX(width - oldBase)
                    .setDuration(duration).setInterpolator(interpolator).start();
            incomingScrim.animate().alpha(0f)
                    .setDuration(duration).setInterpolator(new DecelerateInterpolator(1.6f))
                    .start();
        }
        incoming.postDelayed(() -> {
            if (currentPage == target) resetPageTransforms();
        }, duration + 50L);
    }

    private View ensureScrim(View page) {
        View scrim = page.findViewWithTag("page_scrim");
        if (scrim == null) {
            scrim = new View(getContext());
            scrim.setTag("page_scrim");
            scrim.setBackgroundColor(0x40000000);
            scrim.setVisibility(View.GONE);
            if (page instanceof ViewGroup) {
                ViewGroup group = (ViewGroup) page;
                group.setClipChildren(false);
                group.setClipToPadding(false);
                group.addView(scrim, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT));
            }
        }
        updateScrimParams(scrim);
        return scrim;
    }

    private void updateScrimParams(View scrim) {
        if (scrim == null || !(scrim.getLayoutParams() instanceof FrameLayout.LayoutParams)) {
            return;
        }
        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) scrim.getLayoutParams();
        params.leftMargin = -scrimInsetLeft;
        params.topMargin = -scrimInsetTop;
        params.rightMargin = -scrimInsetRight;
        params.bottomMargin = -scrimInsetBottom;
        scrim.setLayoutParams(params);
    }

    private void resetPageTransforms() {
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            if (child == null) continue;
            child.animate().cancel();
            child.setTranslationX(0f);
            child.setAlpha(1f);
            View scrim = child.findViewWithTag("page_scrim");
            if (scrim != null) {
                scrim.animate().cancel();
                scrim.setVisibility(View.GONE);
                scrim.setAlpha(1f);
            }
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
