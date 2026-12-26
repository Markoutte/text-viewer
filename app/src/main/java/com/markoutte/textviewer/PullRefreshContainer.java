package com.markoutte.textviewer;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.drawable.Drawable;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.animation.AccelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.LinearInterpolator;
import android.widget.FrameLayout;

/** FrameLayout container with an animated pull-down-to-refresh indicator. */
public final class PullRefreshContainer extends FrameLayout {
    interface OnRefreshListener {
        void onRefresh();
    }

    interface OnRefreshCancelListener {
        void onRefreshCancel();
    }

    private final int touchSlop;
    private final int triggerDistance;
    private final int maxPullDistance;
    private final int cancelThreshold;
    private final int indicatorRadius;
    private final Paint circlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Drawable refreshIcon;
    private OnRefreshListener refreshListener;
    private OnRefreshCancelListener refreshCancelListener;
    private boolean pullEnabled = true;
    private boolean cancelDragging;
    private float cancelStartY;
    private float refreshIndicatorY;
    private float cancelMoved;
    private ValueAnimator returnAnimator;
    private float downX;
    private float downY;
    private boolean pulling;
    private boolean refreshing;
    private float pullDistance;
    private float rawPull;
    private float indicatorY = -1f;
    private int indicatorTopInset;
    private float indicatorAlpha;
    private float rotation;
    private ValueAnimator collapseAnimator;
    private ValueAnimator spinAnimator;
    private ValueAnimator hideAnimator;

    public PullRefreshContainer(Context context) {
        this(context, null);
    }

    public PullRefreshContainer(Context context, AttributeSet attrs) {
        super(context, attrs);
        float density = getResources().getDisplayMetrics().density;
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        triggerDistance = Math.round(72f * density);
        maxPullDistance = Math.round(140f * density);
        cancelThreshold = Math.round(56f * density);
        indicatorRadius = Math.round(20f * density);
        circlePaint.setColor(getContext().getColor(R.color.surface));
        circlePaint.setStyle(Paint.Style.FILL);
        borderPaint.setColor(getContext().getColor(R.color.divider));
        borderPaint.setStyle(Paint.Style.STROKE);
        borderPaint.setStrokeWidth(Math.max(1f, density));
        Drawable icon = getContext().getDrawable(R.drawable.ic_reload);
        refreshIcon = icon == null ? null : icon.mutate();
        if (refreshIcon != null) {
            refreshIcon.setTint(getContext().getColor(R.color.accent));
        }
        setOverScrollMode(OVER_SCROLL_NEVER);
    }

    void setOnRefreshListener(OnRefreshListener listener) {
        refreshListener = listener;
    }

    void setOnRefreshCancelListener(OnRefreshCancelListener listener) {
        refreshCancelListener = listener;
    }

    void setPullEnabled(boolean enabled) {
        pullEnabled = enabled;
        if (!enabled) pulling = false;
    }

    void setIndicatorTopInset(int inset) {
        indicatorTopInset = Math.max(0, inset);
    }

    void setRefreshing(boolean value) {
        if (value) {
            if (!refreshing) {
                refreshing = true;
                startSpinning();
            }
        } else if (refreshing) {
            refreshing = false;
            cancelDragging = false;
            stopSpinning();
            animateIndicatorAway();
        }
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (refreshing && refreshCancelListener != null
                && action == MotionEvent.ACTION_DOWN
                && isOnIndicator(event.getX(), event.getY())) {
            cancelAnimators();
            cancelDragging = true;
            cancelStartY = event.getY();
            refreshIndicatorY = indicatorY;
            cancelMoved = 0f;
            return true;
        }
        if (!refreshing) cancelDragging = false;
        if (action == MotionEvent.ACTION_DOWN) {
            downX = event.getX();
            downY = event.getY();
            rawPull = 0f;
            pulling = false;
            return super.onInterceptTouchEvent(event);
        }
        if (action == MotionEvent.ACTION_MOVE && !refreshing && pullEnabled
                && event.getPointerCount() == 1
                && !canChildScrollUp()
                && event.getY() - downY > touchSlop
                && Math.abs(event.getY() - downY) > Math.abs(event.getX() - downX)) {
            pulling = true;
            cancelAnimators();
            return true;
        }
        return super.onInterceptTouchEvent(event);
    }

    private boolean canChildScrollUp() {
        for (int i = getChildCount() - 1; i >= 0; i--) {
            View child = getChildAt(i);
            if (child.getVisibility() != VISIBLE) continue;
            if (child.canScrollVertically(-1) || child.getScrollY() > 0) {
                return true;
            }
        }
        return false;
    }

    private boolean isOnIndicator(float x, float y) {
        if (indicatorY <= 0f) return false;
        float dx = x - getWidth() / 2f;
        float dy = y - indicatorY;
        float hit = indicatorRadius + dp(12);
        return dx * dx + dy * dy <= hit * hit;
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (cancelDragging) {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_MOVE) {
                cancelMoved = Math.max(0f, cancelStartY - event.getY());
                indicatorY = refreshIndicatorY - cancelMoved;
                invalidate();
                return true;
            }
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                cancelDragging = false;
                if (action == MotionEvent.ACTION_UP && cancelMoved >= cancelThreshold) {
                    refreshing = false;
                    stopSpinning();
                    if (refreshCancelListener != null) refreshCancelListener.onRefreshCancel();
                    animateIndicatorAway();
                } else {
                    animateIndicatorBack();
                }
                return true;
            }
        }
        if (pulling) {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_MOVE) {
                rawPull = Math.max(0f, event.getY() - downY);
                pullDistance = Math.min(maxPullDistance, rawPull * 0.55f);
                updatePullVisuals();
                return true;
            }
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                pulling = false;
                if (action == MotionEvent.ACTION_UP && !refreshing && pullEnabled
                        && pullDistance >= triggerDistance) {
                    beginRefreshing();
                } else {
                    collapseList();
                }
                return true;
            }
        }
        return super.onTouchEvent(event);
    }

    private void updatePullVisuals() {
        updatePullIndicator();
        invalidate();
    }

    private float indicatorBoundaryY() {
        return getPaddingTop() + indicatorTopInset;
    }

    private float hiddenIndicatorY() {
        return indicatorBoundaryY() - indicatorRadius;
    }

    private void updatePullIndicator() {
        if (pullDistance <= 0f) {
            indicatorAlpha = 0f;
            indicatorY = -1f;
            rotation = 0f;
            rawPull = 0f;
            return;
        }
        float boundary = indicatorBoundaryY();
        float hidden = boundary - indicatorRadius;
        float maxCenterOffset = (indicatorRadius + dp(12) + dp(24)) * 2f;
        float maxY = boundary + maxCenterOffset;
        float progress = Math.max(0f, Math.min(1f,
                pullDistance / Math.max(1f, maxPullDistance)));
        indicatorY = hidden + (maxY - hidden) * progress;
        indicatorAlpha = Math.min(1f, progress * 2f);
        float maxRaw = maxPullDistance / 0.55f;
        rotation = rawPull * 360f / Math.max(1f, maxRaw);
    }

    private void beginRefreshing() {
        refreshing = true;
        float minY = indicatorBoundaryY() + indicatorRadius + dp(8);
        if (indicatorY < minY || indicatorY <= 0f) {
            indicatorY = minY;
        }
        indicatorAlpha = 1f;
        collapseList();
        startSpinning();
        if (refreshListener != null) refreshListener.onRefresh();
    }

    private void collapseList() {
        if (collapseAnimator != null) collapseAnimator.cancel();
        final float start = pullDistance;
        if (start <= 0.01f) {
            pullDistance = 0f;
            if (!refreshing) {
                indicatorAlpha = 0f;
                indicatorY = -1f;
            }
            invalidate();
            return;
        }
        collapseAnimator = ValueAnimator.ofFloat(start, 0f);
        collapseAnimator.setDuration(180L);
        collapseAnimator.setInterpolator(new DecelerateInterpolator());
        collapseAnimator.addUpdateListener(animation -> {
            pullDistance = (Float) animation.getAnimatedValue();
            if (!refreshing) updatePullIndicator();
            invalidate();
        });
        collapseAnimator.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(android.animation.Animator animation) {
                pullDistance = 0f;
                if (!refreshing) {
                    indicatorAlpha = 0f;
                    indicatorY = -1f;
                }
                invalidate();
            }
        });
        collapseAnimator.start();
    }

    private void startSpinning() {
        stopSpinning();
        refreshIndicatorY = indicatorY;
        indicatorAlpha = 1f;
        final float startRotation = rotation;
        spinAnimator = ValueAnimator.ofFloat(startRotation, startRotation + 360f);
        spinAnimator.setDuration(950L);
        spinAnimator.setRepeatCount(ValueAnimator.INFINITE);
        spinAnimator.setInterpolator(new LinearInterpolator());
        spinAnimator.addUpdateListener(animation -> {
            rotation = (Float) animation.getAnimatedValue();
            invalidate();
        });
        spinAnimator.start();
    }

    private void stopSpinning() {
        if (spinAnimator != null) {
            spinAnimator.cancel();
            spinAnimator = null;
        }
    }

    private void animateIndicatorAway() {
        if (hideAnimator != null) hideAnimator.cancel();
        if (indicatorY <= 0f) {
            indicatorAlpha = 0f;
            invalidate();
            return;
        }
        final float startY = indicatorY;
        final float endY = hiddenIndicatorY();
        hideAnimator = ValueAnimator.ofFloat(startY, endY);
        hideAnimator.setDuration(220L);
        hideAnimator.setInterpolator(new AccelerateInterpolator());
        hideAnimator.addUpdateListener(animation -> {
            indicatorY = (Float) animation.getAnimatedValue();
            indicatorAlpha = 1f;
            invalidate();
        });
        hideAnimator.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(android.animation.Animator animation) {
                indicatorY = -1f;
                indicatorAlpha = 0f;
                invalidate();
            }
        });
        hideAnimator.start();
    }

    private void animateIndicatorBack() {
        if (indicatorY < 0f) return;
        if (returnAnimator != null) returnAnimator.cancel();
        float startY = indicatorY;
        returnAnimator = ValueAnimator.ofFloat(startY, refreshIndicatorY);
        returnAnimator.setDuration(150L);
        returnAnimator.setInterpolator(new DecelerateInterpolator());
        returnAnimator.addUpdateListener(animation -> {
            indicatorY = (Float) animation.getAnimatedValue();
            invalidate();
        });
        returnAnimator.start();
    }

    private void cancelAnimators() {
        if (collapseAnimator != null) {
            collapseAnimator.cancel();
            collapseAnimator = null;
        }
        if (hideAnimator != null) {
            hideAnimator.cancel();
            hideAnimator = null;
        }
        if (returnAnimator != null) {
            returnAnimator.cancel();
            returnAnimator = null;
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        cancelAnimators();
        stopSpinning();
        super.onDetachedFromWindow();
    }

    @Override
    protected void dispatchDraw(Canvas canvas) {
        super.dispatchDraw(canvas);
        if (indicatorY <= 0f) return;
        int cx = getWidth() / 2;
        float cy = indicatorY;
        int iconAlpha = Math.max(0, Math.min(255,
                Math.round(indicatorAlpha * 255f)));
        int save = canvas.save();
        canvas.clipRect(0f, indicatorBoundaryY(), getWidth(), getHeight());
        circlePaint.setAlpha(255);
        borderPaint.setAlpha(255);
        canvas.drawCircle(cx, cy, indicatorRadius, circlePaint);
        canvas.drawCircle(cx, cy, indicatorRadius, borderPaint);
        if (refreshIcon != null) {
            int iconSize = Math.round(indicatorRadius * 1.15f);
            int half = iconSize / 2;
            refreshIcon.setBounds(cx - half, Math.round(cy) - half,
                    cx + half, Math.round(cy) + half);
            int iconSave = canvas.save();
            canvas.rotate(rotation, cx, cy);
            refreshIcon.setAlpha(iconAlpha);
            refreshIcon.draw(canvas);
            canvas.restoreToCount(iconSave);
        }
        canvas.restoreToCount(save);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
