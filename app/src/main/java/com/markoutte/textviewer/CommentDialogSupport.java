package com.markoutte.textviewer;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Rect;
import android.os.Build;
import android.view.View;
import android.view.ViewTreeObserver;
import android.view.WindowInsets;
import android.view.WindowInsetsAnimation;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;

import java.util.List;
import java.util.function.BooleanSupplier;

/** Appear animation and compact log helpers for the comment editor dialog. */
final class CommentDialogSupport {

    private CommentDialogSupport() {
    }

    private static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    private static float hideDistance(Context context, FrameLayout root, View card) {
        int height = 0;
        if (root != null) height = Math.max(height, root.getHeight());
        if (card != null) height = Math.max(height, card.getHeight() + dp(context, 32));
        if (height <= 0) {
            height = context.getResources().getDisplayMetrics().heightPixels;
        }
        return height;
    }

    static void prepareAppear(Context context, BooleanSupplier destroyed,
                              Dialog dialog, FrameLayout root, View card) {
        if (dialog == null || root == null || card == null) return;
        card.setAlpha(1f);
        card.setTranslationY(hideDistance(context, root, card));
        final boolean[] started = {false};
        final Runnable start = () -> {
            if (started[0] || destroyed.getAsBoolean() || !dialog.isShowing()) return;
            started[0] = true;
            card.animate().cancel();
            card.setAlpha(1f);
            card.animate()
                    .translationY(0f)
                    .setDuration(240L)
                    .setInterpolator(new DecelerateInterpolator())
                    .start();
        };
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            root.setWindowInsetsAnimationCallback(new WindowInsetsAnimation.Callback(
                    WindowInsetsAnimation.Callback.DISPATCH_MODE_CONTINUE_ON_SUBTREE) {
                @Override
                public WindowInsets onProgress(WindowInsets insets,
                                               List<WindowInsetsAnimation> running) {
                    if (started[0] || destroyed.getAsBoolean() || !dialog.isShowing()) {
                        return insets;
                    }
                    boolean ime = false;
                    float fraction = 0f;
                    for (WindowInsetsAnimation animation : running) {
                        if ((animation.getTypeMask() & WindowInsets.Type.ime()) != 0) {
                            ime = true;
                            fraction = Math.max(fraction,
                                    animation.getInterpolatedFraction());
                        }
                    }
                    if (ime) {
                        card.setAlpha(1f);
                        card.setTranslationY(hideDistance(context, root, card)
                                * (1f - Math.max(0f, Math.min(1f, fraction))));
                        if (fraction >= 0.99f) {
                            started[0] = true;
                            card.setAlpha(1f);
                            card.setTranslationY(0f);
                        }
                    }
                    return insets;
                }

                @Override
                public void onEnd(WindowInsetsAnimation animation) {
                    if (!started[0] && (animation.getTypeMask()
                            & WindowInsets.Type.ime()) != 0) {
                        start.run();
                    }
                }
            });
        }
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            if (!started[0] && !destroyed.getAsBoolean() && dialog.isShowing()) {
                int imeBottom;
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    imeBottom = insets.getInsets(WindowInsets.Type.ime()).bottom;
                } else {
                    //noinspection deprecation
                    imeBottom = insets.getSystemWindowInsetBottom();
                }
                if (imeBottom > dp(context, 80)) start.run();
            }
            return insets;
        });
        final int[] initialHeight = {0};
        root.addOnLayoutChangeListener((v, left, top, right, bottom,
                                        oldLeft, oldTop, oldRight, oldBottom) -> {
            if (started[0]) return;
            int height = bottom - top;
            if (initialHeight[0] <= 0) {
                initialHeight[0] = height;
            } else if (height < initialHeight[0] - dp(context, 80)) {
                start.run();
            }
        });
        root.getViewTreeObserver().addOnGlobalLayoutListener(
                new ViewTreeObserver.OnGlobalLayoutListener() {
                    @Override
                    public void onGlobalLayout() {
                        if (started[0] || destroyed.getAsBoolean() || !dialog.isShowing()) return;
                        Rect visible = new Rect();
                        root.getWindowVisibleDisplayFrame(visible);
                        int total = root.getRootView().getHeight();
                        if (total > 0 && total - visible.bottom > dp(context, 80)) {
                            root.getViewTreeObserver().removeOnGlobalLayoutListener(this);
                            start.run();
                        }
                    }
                });
        root.postDelayed(start, 350L);
    }

    static String quoteForLog(String quote) {
        if (quote == null) return "null";
        String compact = quote.replaceAll("\\s+", " ").trim();
        if (compact.length() > 80) compact = compact.substring(0, 80) + "…";
        return compact;
    }
}
