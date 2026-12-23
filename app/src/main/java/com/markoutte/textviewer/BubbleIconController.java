package com.markoutte.textviewer;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.ImageButton;

import java.util.HashMap;

/** Animated show/hide width transitions for action buttons in the viewer bubble. */
final class BubbleIconController {

    interface Host {
        boolean isDestroyed();
        int dp(int value);
    }

    private static final long ANIM_MS = 180L;

    private final Host host;
    private final HashMap<View, ValueAnimator> animators = new HashMap<>();
    private final HashMap<View, Boolean> targets = new HashMap<>();
    private final HashMap<View, Integer> fullWidths = new HashMap<>();
    private final Handler handler = new Handler(Looper.getMainLooper());

    BubbleIconController(Context context, Host host) {
        this.host = host;
    }

    private boolean hasRunning() {
        for (ValueAnimator animator : animators.values()) {
            if (animator != null && animator.isRunning()) return true;
        }
        return false;
    }

    void runAfter(Runnable action) {
        if (!hasRunning()) {
            action.run();
            return;
        }
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (host.isDestroyed()) return;
                if (!hasRunning()) {
                    action.run();
                } else {
                    handler.postDelayed(this, 16L);
                }
            }
        }, 16L);
    }

    private int fullWidth(View button) {
        Integer cached = fullWidths.get(button);
        if (cached != null && cached > 0) return cached;
        ViewGroup.LayoutParams params = button.getLayoutParams();
        int width = params != null && params.width > 0 ? params.width : 0;
        if (width <= 0 && button.getWidth() > 0) width = button.getWidth();
        if (width <= 0 && button.getMeasuredWidth() > 0) {
            width = button.getMeasuredWidth();
        }
        if (width <= 0) width = host.dp(44);
        fullWidths.put(button, width);
        return width;
    }

    private void cancel(View button, boolean resetWidth) {
        targets.remove(button);
        ValueAnimator animator = animators.remove(button);
        if (animator == null) return;
        animator.cancel();
        if (resetWidth) {
            ViewGroup.LayoutParams params = button.getLayoutParams();
            int full = fullWidth(button);
            if (params != null && params.width != full) {
                params.width = full;
                button.setLayoutParams(params);
            }
        }
    }

    void update(final ImageButton button, final boolean visible,
                final boolean enabled, final float visibleAlpha,
                final boolean animate) {
        if (button == null) return;
        button.setEnabled(enabled);
        final int full = fullWidth(button);
        final boolean isVisible = button.getVisibility() == View.VISIBLE;
        ValueAnimator running = animators.get(button);
        Boolean runningTarget = targets.get(button);
        if (!animate) {
            cancel(button, false);
            ViewGroup.LayoutParams params = button.getLayoutParams();
            if (params != null) {
                params.width = full;
                button.setLayoutParams(params);
            }
            button.setVisibility(visible ? View.VISIBLE : View.GONE);
            button.setAlpha(visible ? visibleAlpha : 0f);
            return;
        }
        if (running != null && runningTarget != null && runningTarget == visible) {
            return;
        }
        if (running == null && isVisible == visible) {
            if (visible) {
                ViewGroup.LayoutParams params = button.getLayoutParams();
                if (params != null && params.width != full) {
                    params.width = full;
                    button.setLayoutParams(params);
                }
                button.setAlpha(visibleAlpha);
            } else {
                ViewGroup.LayoutParams params = button.getLayoutParams();
                if (params != null && params.width != full) {
                    params.width = full;
                    button.setLayoutParams(params);
                }
                button.setAlpha(visibleAlpha);
            }
            return;
        }
        ViewGroup.LayoutParams params = button.getLayoutParams();
        if (params == null) return;
        int startWidth = params.width > 0 ? params.width : (isVisible ? full : 0);
        float startAlpha = button.getAlpha();
        if (!isVisible && visible) {
            startWidth = 0;
            startAlpha = 0f;
            button.setVisibility(View.VISIBLE);
            params.width = 0;
            button.setLayoutParams(params);
            button.setAlpha(0f);
        }
        cancel(button, false);
        final int endWidth = visible ? full : 0;
        final float endAlpha = visible ? visibleAlpha : 0f;
        final int fromWidth = startWidth;
        final float fromAlpha = startAlpha;
        if (fromWidth == endWidth && Math.abs(fromAlpha - endAlpha) < 0.01f) {
            ViewGroup.LayoutParams current = button.getLayoutParams();
            if (current != null) {
                current.width = full;
                button.setLayoutParams(current);
            }
            button.setVisibility(visible ? View.VISIBLE : View.GONE);
            button.setAlpha(visibleAlpha);
            return;
        }
        final ValueAnimator animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(ANIM_MS);
        animator.setInterpolator(new DecelerateInterpolator());
        animator.addUpdateListener(animation -> {
            float fraction = (Float) animation.getAnimatedValue();
            int width = Math.round(fromWidth + (endWidth - fromWidth) * fraction);
            float alpha = fromAlpha + (endAlpha - fromAlpha) * fraction;
            ViewGroup.LayoutParams current = button.getLayoutParams();
            if (current != null && current.width != width) {
                current.width = width;
                button.setLayoutParams(current);
            }
            button.setAlpha(alpha);
            if (!visible && fraction >= 0.99f) {
                button.setVisibility(View.GONE);
            }
        });
        animator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                if (animators.get(button) == animator) {
                    animators.remove(button);
                    targets.remove(button);
                }
                ViewGroup.LayoutParams current = button.getLayoutParams();
                if (current != null && current.width != full) {
                    current.width = full;
                    button.setLayoutParams(current);
                }
                button.setVisibility(visible ? View.VISIBLE : View.GONE);
                button.setAlpha(visibleAlpha);
            }
        });
        animators.put(button, animator);
        targets.put(button, visible);
        animator.start();
    }

    void cancelAll() {
        handler.removeCallbacksAndMessages(null);
        for (ValueAnimator animator : animators.values()) {
            if (animator != null) animator.cancel();
        }
        animators.clear();
        targets.clear();
    }
}
