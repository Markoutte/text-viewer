package com.markoutte.textviewer;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.ContextWrapper;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.drawable.ColorDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.animation.AccelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.TextView;

/** Reusable bottom-centered pills used instead of system toast notifications. */
final class PillNotifications {

    static final int LENGTH_SHORT = 0;
    static final int LENGTH_LONG = 1;

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final long APPEAR_DURATION_MS = 220L;
    private static final long CONTENT_OUT_DURATION_MS = 110L;
    private static final long RESIZE_DURATION_MS = 190L;
    private static final long CONTENT_IN_DURATION_MS = 150L;
    private static final long HIDE_DURATION_MS = 180L;

    private static Dialog pillDialog;
    private static Activity pillActivity;
    private static FrameLayout pillContainer;
    private static TextView pillText;
    private static Runnable hideRunnable;
    private static ValueAnimator sizeAnimator;
    private static int generation;
    private static boolean hiding;
    private static String currentMessage = "";
    private static int currentDuration = LENGTH_SHORT;

    private static Activity resumedActivity;
    private static CharSequence pendingMessage;
    private static int pendingDuration;
    private static long pendingExpiresAt;

    private PillNotifications() {
    }

    static Request makeText(Context context, int messageRes, int duration) {
        return new Request(context, messageRes, null, duration);
    }

    static Request makeText(Context context, CharSequence message, int duration) {
        return new Request(context, 0, message, duration);
    }

    static final class Request {
        final Context context;
        final int messageRes;
        final CharSequence message;
        final int duration;

        Request(Context context, int messageRes, CharSequence message, int duration) {
            this.context = context;
            this.messageRes = messageRes;
            this.message = message;
            this.duration = duration;
        }

        Request show() {
            PillNotifications.showInternal(context, messageRes, message, duration);
            return this;
        }
    }

    static void onActivityResumed(Activity activity) {
        resumedActivity = activity;
        if (pendingMessage == null) return;
        final long expiresAt = pendingExpiresAt;
        final CharSequence message = pendingMessage;
        final int duration = pendingDuration;
        pendingMessage = null;
        pendingDuration = LENGTH_SHORT;
        pendingExpiresAt = 0L;
        if (SystemClock.uptimeMillis() > expiresAt) return;
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        MAIN.post(() -> {
            if (resumedActivity == activity && !activity.isFinishing() && !activity.isDestroyed()) {
                showOnActivity(activity, message.toString(), duration);
            }
        });
    }

    static void onActivityPaused(Activity activity) {
        if (resumedActivity == activity) resumedActivity = null;
        if (pillActivity == activity) {
            if (pillDialog != null && pillDialog.isShowing() && !hiding
                    && currentMessage != null && !currentMessage.isEmpty()) {
                pendingMessage = currentMessage;
                pendingDuration = currentDuration;
                pendingExpiresAt = SystemClock.uptimeMillis() + 1500L;
            }
            dismissImmediate();
        }
    }

    static void onActivityDestroyed(Activity activity) {
        if (resumedActivity == activity) resumedActivity = null;
        if (pillActivity == activity) dismissImmediate();
    }

    private static void showInternal(Context context, int messageRes, CharSequence message,
                                     int duration) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            MAIN.post(() -> showInternal(context, messageRes, message, duration));
            return;
        }
        CharSequence resolved = message;
        if (resolved == null && messageRes != 0 && context != null) {
            try {
                resolved = context.getText(messageRes);
            } catch (Exception ignored) {
                resolved = null;
            }
        }
        if (resolved == null) return;
        String text = resolved.toString();
        if (text.trim().isEmpty()) return;
        Activity activity = resumedActivity;
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) {
            activity = findActivity(context);
        }
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        if (resumedActivity != activity) {
            pendingMessage = text;
            pendingDuration = duration;
            pendingExpiresAt = SystemClock.uptimeMillis() + 1500L;
            return;
        }
        pendingMessage = null;
        pendingDuration = LENGTH_SHORT;
        pendingExpiresAt = 0L;
        showOnActivity(activity, text, duration);
    }

    private static Activity findActivity(Context context) {
        Context current = context;
        while (current instanceof ContextWrapper) {
            if (current instanceof Activity) return (Activity) current;
            Context base = ((ContextWrapper) current).getBaseContext();
            if (base == null || base == current) break;
            current = base;
        }
        return current instanceof Activity ? (Activity) current : null;
    }

    private static void showOnActivity(Activity activity, String message, int duration) {
        if (pillDialog != null && pillActivity == activity && pillDialog.isShowing()
                && pillContainer != null && pillText != null) {
            updateExisting(activity, message, duration);
            return;
        }
        createAndShow(activity, message, duration);
    }

    private static void createAndShow(Activity activity, String message, int duration) {
        dismissImmediate();
        generation++;
        final int myGeneration = generation;

        FrameLayout root = new FrameLayout(activity);
        root.setClipChildren(false);
        root.setClipToPadding(false);
        root.setPadding(dp(activity, 20), dp(activity, 20),
                dp(activity, 20), dp(activity, 96));
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            Insets bars = insets.getInsets(
                    WindowInsets.Type.systemBars() | WindowInsets.Type.ime());
            v.setPadding(dp(activity, 20) + bars.left, dp(activity, 20),
                    dp(activity, 20) + bars.right, dp(activity, 96) + bars.bottom);
            return insets;
        });

        FrameLayout container = new FrameLayout(activity);
        container.setBackgroundResource(R.drawable.bubble_background);
        container.setElevation(dp(activity, 8));
        container.setClipChildren(false);
        container.setClipToPadding(false);

        TextView text = createTextView(activity, message);
        container.addView(text, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        FrameLayout.LayoutParams containerParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        root.addView(container, containerParams);

        Dialog dialog = new Dialog(activity, android.R.style.Theme_Translucent_NoTitleBar);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(root, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        dialog.setCancelable(false);
        dialog.setCanceledOnTouchOutside(false);
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                    | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                    | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                    | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                    | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS);
            window.setDecorFitsSystemWindows(false);
            WindowManager.LayoutParams params = window.getAttributes();
            params.width = WindowManager.LayoutParams.MATCH_PARENT;
            params.height = WindowManager.LayoutParams.MATCH_PARENT;
            params.gravity = Gravity.TOP | Gravity.START;
            params.dimAmount = 0f;
            window.setAttributes(params);
            window.setLayout(WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT);
        }
        dialog.setOnDismissListener(d -> {
            if (pillDialog == d) clearActiveState();
        });

        pillDialog = dialog;
        pillActivity = activity;
        pillContainer = container;
        pillText = text;
        currentMessage = message;
        currentDuration = duration;
        hiding = false;
        dialog.show();
        if (window != null) {
            window.setLayout(WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT);
        }

        container.setAlpha(0f);
        container.setTranslationY(dp(activity, 18));
        container.setScaleX(0.94f);
        container.setScaleY(0.94f);
        container.animate()
                .alpha(1f)
                .translationY(0f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(APPEAR_DURATION_MS)
                .setInterpolator(new DecelerateInterpolator())
                .withEndAction(() -> {
                    if (myGeneration == generation) scheduleHide(duration, myGeneration);
                })
                .start();
    }

    private static void updateExisting(Activity activity, String message, int duration) {
        generation++;
        final int myGeneration = generation;
        cancelHideAndAnimators();
        hiding = false;

        final FrameLayout container = pillContainer;
        final TextView text = pillText;
        if (container == null || text == null) {
            createAndShow(activity, message, duration);
            return;
        }
        currentMessage = message;
        currentDuration = duration;

        container.animate().cancel();
        container.setAlpha(1f);
        container.setTranslationY(0f);
        container.setScaleX(1f);
        container.setScaleY(1f);
        text.animate().cancel();
        text.setAlpha(1f);

        final int oldWidth = container.getWidth();
        final int oldHeight = container.getHeight();
        if (oldWidth <= 0 || oldHeight <= 0) {
            text.setText(message);
            text.setAlpha(1f);
            scheduleHide(duration, myGeneration);
            return;
        }
        final int maxWidth = maxPillWidth(activity);
        text.setMaxWidth(maxWidth);
        text.animate().alpha(0f)
                .setDuration(CONTENT_OUT_DURATION_MS)
                .setInterpolator(new AccelerateInterpolator())
                .withEndAction(() -> {
                    if (myGeneration != generation || pillContainer != container
                            || pillText != text) {
                        return;
                    }
                    text.setText(message);
                    text.setAlpha(0f);
                    container.measure(
                            View.MeasureSpec.makeMeasureSpec(maxWidth, View.MeasureSpec.AT_MOST),
                            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
                    final int targetWidth = Math.max(1, container.getMeasuredWidth());
                    final int targetHeight = Math.max(1, container.getMeasuredHeight());
                    ViewGroup.LayoutParams raw = container.getLayoutParams();
                    final FrameLayout.LayoutParams params = raw instanceof FrameLayout.LayoutParams
                            ? (FrameLayout.LayoutParams) raw
                            : new FrameLayout.LayoutParams(oldWidth, oldHeight,
                            Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
                    params.width = oldWidth;
                    params.height = oldHeight;
                    container.setLayoutParams(params);

                    sizeAnimator = ValueAnimator.ofFloat(0f, 1f);
                    sizeAnimator.setDuration(RESIZE_DURATION_MS);
                    sizeAnimator.setInterpolator(new PathInterpolator(0.2f, 0f, 0f, 1f));
                    sizeAnimator.addUpdateListener(animation -> {
                        if (myGeneration != generation) return;
                        float fraction = (Float) animation.getAnimatedValue();
                        int width = Math.round(oldWidth
                                + (targetWidth - oldWidth) * fraction);
                        int height = Math.round(oldHeight
                                + (targetHeight - oldHeight) * fraction);
                        ViewGroup.LayoutParams current = container.getLayoutParams();
                        if (current.width != width || current.height != height) {
                            current.width = width;
                            current.height = height;
                            container.setLayoutParams(current);
                        }
                    });
                    sizeAnimator.addListener(new AnimatorListenerAdapter() {
                        @Override
                        public void onAnimationEnd(Animator animation) {
                            sizeAnimator = null;
                            if (myGeneration != generation || pillContainer != container
                                    || pillText != text) {
                                return;
                            }
                            ViewGroup.LayoutParams current = container.getLayoutParams();
                            current.width = ViewGroup.LayoutParams.WRAP_CONTENT;
                            current.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                            container.setLayoutParams(current);
                            container.requestLayout();
                            text.setAlpha(0f);
                            text.animate().alpha(1f)
                                    .setDuration(CONTENT_IN_DURATION_MS)
                                    .setInterpolator(new DecelerateInterpolator())
                                    .withEndAction(() -> {
                                        if (myGeneration == generation) {
                                            scheduleHide(duration, myGeneration);
                                        }
                                    })
                                    .start();
                        }
                    });
                    sizeAnimator.start();
                })
                .start();
    }

    private static TextView createTextView(Activity activity, String message) {
        TextView text = new TextView(activity);
        text.setText(message);
        text.setTextColor(activity.getResources().getColor(R.color.text_primary));
        text.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        text.setGravity(Gravity.CENTER);
        text.setMaxLines(4);
        text.setEllipsize(TextUtils.TruncateAt.END);
        text.setLineSpacing(0f, 1.15f);
        text.setPadding(dp(activity, 18), dp(activity, 10),
                dp(activity, 18), dp(activity, 10));
        return text;
    }

    private static void scheduleHide(int duration, int expectedGeneration) {
        cancelHideRunnable();
        long delay = (duration == LENGTH_LONG ? 3000L : 1800L)
                + Math.min(1200L, currentMessage.length() * 20L);
        hideRunnable = () -> {
            if (expectedGeneration != generation || pillDialog == null) return;
            hideRunnable = null;
            startHide(expectedGeneration);
        };
        MAIN.postDelayed(hideRunnable, delay);
    }

    private static void startHide(int expectedGeneration) {
        if (pillContainer == null || pillActivity == null) {
            dismissImmediate();
            return;
        }
        hiding = true;
        pillContainer.animate().cancel();
        pillContainer.animate()
                .alpha(0f)
                .translationY(dp(pillActivity, 14))
                .scaleX(0.96f)
                .scaleY(0.96f)
                .setDuration(HIDE_DURATION_MS)
                .setInterpolator(new AccelerateInterpolator())
                .withEndAction(() -> {
                    if (expectedGeneration == generation) dismissImmediate();
                })
                .start();
    }

    private static void cancelHideAndAnimators() {
        cancelHideRunnable();
        if (sizeAnimator != null) {
            sizeAnimator.cancel();
            sizeAnimator = null;
        }
        if (pillText != null) pillText.animate().cancel();
        if (pillContainer != null) pillContainer.animate().cancel();
    }

    private static void cancelHideRunnable() {
        if (hideRunnable != null) {
            MAIN.removeCallbacks(hideRunnable);
            hideRunnable = null;
        }
    }

    private static void dismissImmediate() {
        generation++;
        cancelHideAndAnimators();
        Dialog dialog = pillDialog;
        clearActiveState();
        if (dialog != null) {
            try {
                if (dialog.isShowing()) dialog.dismiss();
            } catch (Exception ignored) {
                // The owning activity may already be gone.
            }
        }
    }

    private static void clearActiveState() {
        pillDialog = null;
        pillActivity = null;
        pillContainer = null;
        pillText = null;
        currentMessage = "";
        hiding = false;
    }

    private static int maxPillWidth(Activity activity) {
        int width = activity.getResources().getDisplayMetrics().widthPixels;
        return Math.max(dp(activity, 180), width - dp(activity, 40));
    }

    private static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
