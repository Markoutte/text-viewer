package com.markoutte.textviewer;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.AccelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Animation coordination for pill notifications. */
final class PillNotificationAnimator {

    private final PillNotificationState state;

    PillNotificationAnimator(PillNotificationState state) {
        this.state = state;
    }

    void beginForegroundPrelude(final Activity activity, final View pill) {
        restoreForegroundHiddenPill(false);
        state.foregroundPreludeActive = true;
        state.foregroundPreludeActivity = activity;
        state.foregroundHiddenPill = pill;
        state.foregroundHiddenPillActivity = activity;
        state.foregroundHiddenPillVisibility = pill.getVisibility();
        state.foregroundHiddenPillTranslationY = pill.getTranslationY();
        final float startY = pill.getTranslationY();
        int[] location = new int[2];
        pill.getLocationOnScreen(location);
        state.foregroundHiddenPillCenterY = location[1]
                + Math.max(1, pill.getHeight()) / 2f;
        PillNotifications.dispatchActionPillUpdaters();
        int bottom = location[1] + Math.max(1, pill.getHeight());
        View root = pill.getRootView();
        if (root != null && root.getHeight() > 0) {
            int[] rootLocation = new int[2];
            root.getLocationOnScreen(rootLocation);
            bottom = Math.max(bottom, rootLocation[1] + root.getHeight());
        }
        int displayHeight = pill.getResources().getDisplayMetrics().heightPixels;
        if (displayHeight > 0) bottom = Math.max(bottom, displayHeight);
        float travel = Math.max(Math.max(1, pill.getHeight())
                        + PillNotifications.dp(activity, 48),
                bottom - location[1] + PillNotifications.dp(activity, 8));
        final float targetY = Math.max(startY, 0f) + Math.max(0f, travel);
        PillNotifications.log("foreground slide out start", "pill=" + PillNotifications.viewInfo(pill)
                + " targetTy=" + Math.round(targetY) + " bottom=" + bottom
                + " displayH=" + displayHeight
                + " centerY=" + Math.round(state.foregroundHiddenPillCenterY));
        pill.animate().cancel();
        pill.animate()
                .translationY(targetY)
                .setDuration(PillNotifications.CONTENT_OUT_DURATION_MS)
                .setInterpolator(new AccelerateInterpolator())
                .withEndAction(() -> {
                    if (!state.foregroundPreludeActive
                            || state.foregroundPreludeActivity != activity) {
                        return;
                    }
                    if (state.foregroundHiddenPill != null) {
                        state.foregroundHiddenPill.setVisibility(View.INVISIBLE);
                    }
                    state.foregroundPreludeActive = false;
                    state.foregroundPreludeActivity = null;
                    if (activity.isFinishing() || activity.isDestroyed()
                            || state.resumedActivity != activity) {
                        restoreForegroundHiddenPill(false);
                        PillNotifications.maybeStartQueued(activity);
                        return;
                    }
                    PillNotifications.Message next = state.queue.poll();
                    if (next == null) {
                        restoreForegroundHiddenPill(false);
                        return;
                    }
                    PillNotifications.log("foreground slide out end", "nextLen=" + next.text.length()
                            + " pill=" + PillNotifications.viewInfo(pill));
                    PillNotifications.createAndShowOverlay(activity, next, true);
                })
                .start();
    }

    void revealActionPill(final View pill) {
        if (pill == null) return;
        float restTranslationY = pill.getTranslationY();
        int[] location = new int[2];
        pill.getLocationOnScreen(location);
        int bottom = location[1] + Math.max(1, pill.getHeight());
        View root = pill.getRootView();
        if (root != null && root.getHeight() > 0) {
            int[] rootLocation = new int[2];
            root.getLocationOnScreen(rootLocation);
            bottom = Math.max(bottom, rootLocation[1] + root.getHeight());
        }
        int displayHeight = pill.getResources().getDisplayMetrics().heightPixels;
        if (displayHeight > 0) bottom = Math.max(bottom, displayHeight);
        float travel = Math.max(Math.max(1, pill.getHeight())
                        + PillNotifications.dp(pill.getContext(), 48),
                bottom - location[1] + PillNotifications.dp(pill.getContext(), 8));
        float hiddenY = Math.max(restTranslationY, 0f) + Math.max(0f, travel);
        pill.animate().cancel();
        pill.setTranslationY(hiddenY);
        pill.setVisibility(View.VISIBLE);
        PillNotifications.log("action pill slide in start", "pill="
                + PillNotifications.viewInfo(pill) + " targetTy="
                + Math.round(restTranslationY));
        pill.animate()
                .translationY(restTranslationY)
                .setDuration(PillNotifications.CONTENT_IN_DURATION_MS)
                .setInterpolator(new DecelerateInterpolator())
                .withEndAction(() -> PillNotifications.log("action pill slide in end",
                        "pill=" + PillNotifications.viewInfo(pill)))
                .start();
    }

    void restoreForegroundHiddenPill(boolean animate) {
        if (state.foregroundHiddenPill == null) return;
        View pill = state.foregroundHiddenPill;
        Activity activity = state.foregroundHiddenPillActivity;
        int visibility = state.foregroundHiddenPillVisibility;
        float translationY = state.foregroundHiddenPillTranslationY;
        state.foregroundHiddenPill = null;
        state.foregroundHiddenPillActivity = null;
        state.foregroundHiddenPillVisibility = View.VISIBLE;
        state.foregroundHiddenPillTranslationY = 0f;
        state.foregroundHiddenPillCenterY = 0f;
        PillNotifications.dispatchActionPillUpdaters();
        try {
            pill.animate().cancel();
            boolean canAnimate = animate && activity != null
                    && !activity.isFinishing() && !activity.isDestroyed()
                    && state.resumedActivity == activity && pill.isAttachedToWindow();
            if (!canAnimate) {
                pill.setTranslationY(translationY);
                pill.setVisibility(visibility);
                return;
            }
            pill.setVisibility(visibility);
            float currentY = pill.getTranslationY();
            if (Math.abs(currentY - translationY) < 0.5f) {
                pill.setTranslationY(translationY);
                return;
            }
            PillNotifications.log("foreground slide in start", "pill=" + PillNotifications.viewInfo(pill)
                    + " targetTy=" + Math.round(translationY));
            pill.animate()
                    .translationY(translationY)
                    .setDuration(PillNotifications.CONTENT_IN_DURATION_MS)
                    .setInterpolator(new DecelerateInterpolator())
                    .withEndAction(() -> PillNotifications.log("foreground slide in end",
                            "pill=" + PillNotifications.viewInfo(pill)))
                    .start();
        } catch (Exception ignored) {
            // The owning view may already be detached.
        }
    }

    void animateReusedPillTo(final TextView text, int fromWidth, int fromHeight,
                                             final int targetWidth, final int targetHeight,
                                             final int expectedGeneration, final int duration,
                                             final boolean revealText, final boolean fadeTextOnly) {
        final LinearLayout pill = state.reusedPill;
        if (pill == null || expectedGeneration != state.generation) return;
        cancelSizeAnimatorOnly();
        PillNotifications.log("reused size", "from=" + fromWidth + "x" + fromHeight
                + " to=" + targetWidth + "x" + targetHeight
                + " reveal=" + revealText + " pill=" + PillNotifications.viewInfo(pill)
                + " text=" + PillNotifications.viewInfo(text));
        pill.setTranslationY(reusedPillCenterTranslation(fromHeight));
        if (fromWidth == targetWidth && fromHeight == targetHeight) {
            if (revealText) showReusedTextIn(text, targetHeight, expectedGeneration, duration, fadeTextOnly);
            return;
        }
        ViewGroup.LayoutParams params = pill.getLayoutParams();
        if (params == null) return;
        params.width = fromWidth;
        params.height = fromHeight;
        pill.setLayoutParams(params);
        final long startedAt = SystemClock.uptimeMillis();
        final int[] frame = {0};
        state.sizeAnimator = ValueAnimator.ofFloat(0f, 1f);
        state.sizeAnimator.setDuration(PillNotifications.RESIZE_DURATION_MS);
        state.sizeAnimator.setInterpolator(new PathInterpolator(0.2f, 0f, 0f, 1f));
        state.sizeAnimator.addUpdateListener(animation -> {
            if (expectedGeneration != state.generation || state.reusedPill != pill) return;
            float fraction = (Float) animation.getAnimatedValue();
            int width = Math.round(fromWidth + (targetWidth - fromWidth) * fraction);
            int height = Math.round(fromHeight + (targetHeight - fromHeight) * fraction);
            ViewGroup.LayoutParams current = pill.getLayoutParams();
            boolean changed = false;
            if (current != null && (current.width != width || current.height != height)) {
                current.width = width;
                current.height = height;
                pill.setLayoutParams(current);
                changed = true;
            }
            pill.setTranslationY(reusedPillCenterTranslation(height));
            frame[0]++;
            PillNotifications.log("reused size frame", "frame=" + frame[0] + " t="
                    + (SystemClock.uptimeMillis() - startedAt) + " f="
                    + PillNotifications.fractionInfo(fraction) + " req=" + width + "x" + height
                    + " changed=" + changed + " pill=" + PillNotifications.viewInfo(pill)
                    + " params=" + PillNotifications.paramsInfo(pill) + " text=" + PillNotifications.viewInfo(text));
        });
        state.sizeAnimator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                state.sizeAnimator = null;
                if (expectedGeneration != state.generation || state.reusedPill != pill) return;
                ViewGroup.LayoutParams current = pill.getLayoutParams();
                if (current != null) {
                    current.width = targetWidth;
                    current.height = targetHeight;
                    pill.setLayoutParams(current);
                }
                pill.setTranslationY(reusedPillCenterTranslation(targetHeight));
                PillNotifications.log("reused size end", "frames=" + frame[0] + " target="
                        + targetWidth + "x" + targetHeight
                        + " pill=" + PillNotifications.viewInfo(pill) + " text=" + PillNotifications.viewInfo(text));
                if (revealText) showReusedTextIn(text, targetHeight, expectedGeneration, duration, fadeTextOnly);
            }
        });
        state.sizeAnimator.start();
    }

    void showReusedTextIn(final TextView text, int pillHeight,
                                         final int expectedGeneration, final int duration,
                                         final boolean fadeOnly) {
        final LinearLayout pill = state.reusedPill;
        if (pill == null || state.reusedPillText != text || expectedGeneration != state.generation) return;
        int offset = fadeOnly ? 0
                : Math.max(pillHeight, text.getHeight()) + PillNotifications.dp(pill.getContext(), 2);
        PillNotifications.log("reused text in", "pillHeightArg=" + pillHeight
                + " pill=" + PillNotifications.viewInfo(pill) + " text=" + PillNotifications.viewInfo(text)
                + " textMeasured=" + text.getMeasuredWidth()
                + "x" + text.getMeasuredHeight()
                + " offset=" + offset + " fadeOnly=" + fadeOnly + " duration=" + duration);
        text.animate().cancel();
        text.setAlpha(0f);
        text.setTranslationY(offset);
        PillNotifications.log("reused text in start", "offset=" + offset
                + " fadeOnly=" + fadeOnly
                + " pill=" + PillNotifications.viewInfo(pill) + " text=" + PillNotifications.viewInfo(text));
        final long startedAt = SystemClock.uptimeMillis();
        final int[] frame = {0};
        text.animate()
                .translationY(0f)
                .alpha(1f)
                .setDuration(PillNotifications.CONTENT_IN_DURATION_MS)
                .setInterpolator(new DecelerateInterpolator())
                .setUpdateListener(animation -> {
                    frame[0]++;
                    PillNotifications.log("reused text in frame", "frame=" + frame[0] + " t="
                            + (SystemClock.uptimeMillis() - startedAt) + " f="
                            + PillNotifications.fractionInfo(animation.getAnimatedFraction())
                            + " pill=" + PillNotifications.viewInfo(pill) + " text=" + PillNotifications.viewInfo(text));
                })
                .withEndAction(() -> {
                    PillNotifications.log("reused text in end", "frames=" + frame[0]
                            + " pill=" + PillNotifications.viewInfo(pill) + " text=" + PillNotifications.viewInfo(text));
                    if (expectedGeneration == state.generation) {
                        scheduleHide(duration, expectedGeneration);
                    }
                })
                .start();
    }

    void startReusedPillHide() {
        final LinearLayout pill = state.reusedPill;
        final TextView text = state.reusedPillText;
        if (pill == null || text == null) {
            PillNotifications.restoreReusedPillImmediate();
            state.currentMessage = "";
            state.hiding = false;
            return;
        }
        state.generation++;
        final int myGeneration = state.generation;
        final Activity activity = state.reusedPillActivity;
        state.hiding = true;
        cancelSizeAnimatorOnly();
        text.animate().cancel();
        final int offset = Math.max(pill.getHeight(), text.getHeight())
                + PillNotifications.dp(pill.getContext(), 2);
        PillNotifications.log("reused hide start", "queue=" + state.queue.size()
                + " offset=" + offset + " pill=" + PillNotifications.viewInfo(pill)
                + " text=" + PillNotifications.viewInfo(text));
        final boolean switchingText = !state.queue.isEmpty();
        final long startedAt = SystemClock.uptimeMillis();
        final int[] frame = {0};
        if (switchingText) {
            text.animate().translationY(0f);
        } else {
            text.animate().translationY(offset);
        }
        text.animate()
                .alpha(0f)
                .setDuration(PillNotifications.CONTENT_OUT_DURATION_MS)
                .setInterpolator(new AccelerateInterpolator())
                .setUpdateListener(animation -> {
                    frame[0]++;
                    PillNotifications.log("reused text out frame", "frame=" + frame[0] + " t="
                            + (SystemClock.uptimeMillis() - startedAt) + " f="
                            + PillNotifications.fractionInfo(animation.getAnimatedFraction())
                            + " switching=" + switchingText
                            + " pill=" + PillNotifications.viewInfo(pill) + " text=" + PillNotifications.viewInfo(text));
                })
                .withEndAction(() -> {
                    if (myGeneration != state.generation || state.reusedPill != pill) return;
                    PillNotifications.log("reused text out end", "frames=" + frame[0]
                            + " queue=" + state.queue.size()
                            + " pill=" + PillNotifications.viewInfo(pill) + " text=" + PillNotifications.viewInfo(text));
                    if (!state.queue.isEmpty()) {
                        PillNotifications.Message next = state.queue.poll();
                        state.currentMessage = next.text;
                        state.currentDuration = next.duration;
                        text.setText(next.text);
                        text.setAlpha(0f);
                        text.setTranslationY(0f);
                        int fromWidth = pill.getWidth();
                        int fromHeight = pill.getHeight();
                        int[] target = PillNotifications.measureReusedPillTarget(activity, pill, text,
                                state.reusedOriginalWidth, state.reusedOriginalHeight);
                        PillNotifications.log("reused next start", "len=" + next.text.length()
                                + " remaining=" + state.queue.size()
                                + " from=" + fromWidth + "x" + fromHeight
                                + " target=" + target[0] + "x" + target[1]
                                + " beforeText=" + PillNotifications.viewInfo(text));
                        state.generation++;
                        final int nextGeneration = state.generation;
                        animateReusedPillTo(text, fromWidth, fromHeight,
                                target[0], target[1], nextGeneration, next.duration, true, true);
                        return;
                    }
                    rollbackReusedPill(activity, pill, text, myGeneration);
                })
                .start();
    }

    void rollbackReusedPill(final Activity activity, final LinearLayout pill,
                                           final TextView text, final int expectedGeneration) {
        if (expectedGeneration != state.generation || state.reusedPill != pill) return;
        final int fromWidth = pill.getWidth();
        final int fromHeight = pill.getHeight();
        final int targetWidth = state.reusedOriginalWidth;
        final int targetHeight = state.reusedOriginalHeight;
        PillNotifications.log("reused rollback", "from=" + fromWidth + "x" + fromHeight
                + " to=" + targetWidth + "x" + targetHeight
                + " pill=" + PillNotifications.viewInfo(pill));
        if (fromWidth == targetWidth && fromHeight == targetHeight) {
            pill.setTranslationY(state.reusedOriginalTranslationY);
            PillNotifications.finishReusedPillRestore(activity);
            return;
        }
        cancelSizeAnimatorOnly();
        final long startedAt = SystemClock.uptimeMillis();
        final int[] frame = {0};
        state.sizeAnimator = ValueAnimator.ofFloat(0f, 1f);
        state.sizeAnimator.setDuration(PillNotifications.RESIZE_DURATION_MS);
        state.sizeAnimator.setInterpolator(new PathInterpolator(0.2f, 0f, 0f, 1f));
        state.sizeAnimator.addUpdateListener(animation -> {
            if (expectedGeneration != state.generation || state.reusedPill != pill) return;
            float fraction = (Float) animation.getAnimatedValue();
            int width = Math.round(fromWidth + (targetWidth - fromWidth) * fraction);
            int height = Math.round(fromHeight + (targetHeight - fromHeight) * fraction);
            ViewGroup.LayoutParams params = pill.getLayoutParams();
            boolean changed = false;
            if (params != null && (params.width != width || params.height != height)) {
                params.width = width;
                params.height = height;
                pill.setLayoutParams(params);
                changed = true;
            }
            pill.setTranslationY(reusedPillCenterTranslation(height));
            frame[0]++;
            PillNotifications.log("reused rollback frame", "frame=" + frame[0] + " t="
                    + (SystemClock.uptimeMillis() - startedAt) + " f="
                    + PillNotifications.fractionInfo(fraction) + " req=" + width + "x" + height
                    + " changed=" + changed + " pill=" + PillNotifications.viewInfo(pill)
                    + " params=" + PillNotifications.paramsInfo(pill) + " text=" + PillNotifications.viewInfo(text));
        });
        state.sizeAnimator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                state.sizeAnimator = null;
                if (expectedGeneration != state.generation || state.reusedPill != pill) return;
                ViewGroup.LayoutParams params = pill.getLayoutParams();
                if (params != null) {
                    params.width = targetWidth;
                    params.height = targetHeight;
                    pill.setLayoutParams(params);
                }
                pill.setTranslationY(state.reusedOriginalTranslationY);
                PillNotifications.log("reused rollback end", "frames=" + frame[0]
                        + " pill=" + PillNotifications.viewInfo(pill));
                PillNotifications.finishReusedPillRestore(activity);
            }
        });
        state.sizeAnimator.start();
    }

    float reusedPillCenterTranslation(int height) {
        return state.reusedOriginalTranslationY
                + (height - state.reusedOriginalHeight) / 2f;
    }

    void showOverlayTextIn(final FrameLayout container, final TextView text,
                                          final int expectedGeneration, final int duration) {
        showOverlayTextIn(container, text, expectedGeneration, duration, 0, false);
    }

    void showOverlayTextIn(final FrameLayout container, final TextView text,
                                          final int expectedGeneration, final int duration,
                                          int knownHeight, final boolean fadeOnly) {
        if (state.pillContainer != container || state.pillText != text || expectedGeneration != state.generation) {
            return;
        }
        int baseHeight = knownHeight > 0 ? knownHeight
                : Math.max(container.getHeight(), text.getHeight());
        if (baseHeight <= 0) {
            text.forceLayout();
            text.measure(View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            baseHeight = text.getMeasuredHeight();
        }
        int offset = fadeOnly ? 0
                : baseHeight + PillNotifications.dp(container.getContext(), 2);
        PillNotifications.log("overlay text in", "offset=" + offset + " knownHeight=" + knownHeight
                + " fadeOnly=" + fadeOnly
                + " duration=" + duration
                + " container=" + PillNotifications.viewInfo(container) + " text=" + PillNotifications.viewInfo(text)
                + " textMeasured=" + text.getMeasuredWidth()
                + "x" + text.getMeasuredHeight());
        text.animate().cancel();
        text.setAlpha(0f);
        text.setTranslationY(offset);
        text.animate()
                .translationY(0f)
                .alpha(1f)
                .setDuration(PillNotifications.CONTENT_IN_DURATION_MS)
                .setInterpolator(new DecelerateInterpolator())
                .withEndAction(() -> {
                    PillNotifications.log("overlay text in end", "container=" + PillNotifications.viewInfo(container)
                            + " text=" + PillNotifications.viewInfo(text));
                    if (expectedGeneration == state.generation) {
                        scheduleHide(duration, expectedGeneration);
                    }
                })
                .start();
    }

    void animateOverlayToNext(final FrameLayout container, final TextView text,
                                             int targetWidth, int targetHeight,
                                             final int expectedGeneration, final int duration) {
        if (expectedGeneration != state.generation || state.pillContainer != container) return;
        cancelSizeAnimatorOnly();
        final int fromWidth = container.getWidth();
        final int fromHeight = container.getHeight();
        PillNotifications.log("overlay resize", "from=" + fromWidth + "x" + fromHeight
                + " to=" + targetWidth + "x" + targetHeight
                + " container=" + PillNotifications.viewInfo(container) + " text=" + PillNotifications.viewInfo(text));
        if (fromWidth == targetWidth && fromHeight == targetHeight) {
            showOverlayTextIn(container, text, expectedGeneration, duration, targetHeight, true);
            return;
        }
        final float baseTranslationY = container.getTranslationY();
        ViewGroup.LayoutParams raw = container.getLayoutParams();
        final FrameLayout.LayoutParams params = raw instanceof FrameLayout.LayoutParams
                ? (FrameLayout.LayoutParams) raw
                : new FrameLayout.LayoutParams(fromWidth, fromHeight,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        params.width = fromWidth;
        params.height = fromHeight;
        container.setLayoutParams(params);
        state.sizeAnimator = ValueAnimator.ofFloat(0f, 1f);
        state.sizeAnimator.setDuration(PillNotifications.RESIZE_DURATION_MS);
        state.sizeAnimator.setInterpolator(new PathInterpolator(0.2f, 0f, 0f, 1f));
        state.sizeAnimator.addUpdateListener(animation -> {
            if (expectedGeneration != state.generation || state.pillContainer != container) return;
            float fraction = (Float) animation.getAnimatedValue();
            int width = Math.round(fromWidth + (targetWidth - fromWidth) * fraction);
            int height = Math.round(fromHeight + (targetHeight - fromHeight) * fraction);
            ViewGroup.LayoutParams current = container.getLayoutParams();
            if (current != null && (current.width != width || current.height != height)) {
                current.width = width;
                current.height = height;
                container.setLayoutParams(current);
            }
            container.setTranslationY(baseTranslationY + (height - fromHeight) / 2f);
        });
        state.sizeAnimator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                state.sizeAnimator = null;
                if (expectedGeneration != state.generation || state.pillContainer != container) return;
                ViewGroup.LayoutParams current = container.getLayoutParams();
                if (current != null) {
                    current.width = targetWidth;
                    current.height = targetHeight;
                    container.setLayoutParams(current);
                }
                container.setTranslationY(baseTranslationY
                        + (targetHeight - fromHeight) / 2f);
                showOverlayTextIn(container, text, expectedGeneration, duration, targetHeight, true);
            }
        });
        state.sizeAnimator.start();
    }

    void scheduleHide(int duration, int expectedGeneration) {
        cancelHideRunnable();
        long delay = (duration == PillNotifications.LENGTH_LONG ? 3000L : 1800L)
                + Math.min(1200L, state.currentMessage.length() * 20L);
        state.hideRunnable = () -> {
            if (expectedGeneration != state.generation
                    || (state.pillDialog == null && state.reusedPill == null)) {
                return;
            }
            state.hideRunnable = null;
            startHide();
        };
        PillNotifications.MAIN.postDelayed(state.hideRunnable, delay);
    }

    void startHide() {
        if (state.reusedPill != null) {
            startReusedPillHide();
            return;
        }
        if (state.pillContainer == null || state.pillActivity == null) {
            PillNotifications.dismissImmediate();
            return;
        }
        state.generation++;
        final int myGeneration = state.generation;
        final FrameLayout container = state.pillContainer;
        final TextView text = state.pillText;
        final Activity activity = state.pillActivity;
        state.hiding = true;
        cancelSizeAnimatorOnly();
        text.animate().cancel();
        int offset = Math.max(container.getHeight(), text.getHeight())
                + PillNotifications.dp(container.getContext(), 2);
        if (offset <= PillNotifications.dp(container.getContext(), 2)) offset = PillNotifications.dp(container.getContext(), 48);
        PillNotifications.log("overlay hide start", "queue=" + state.queue.size()
                + " offset=" + offset + " container=" + PillNotifications.viewInfo(container)
                + " text=" + PillNotifications.viewInfo(text));
        if (state.queue.isEmpty()) {
            animateOverlayHideTogether(activity, container, text, myGeneration);
            return;
        }
        text.animate().translationY(0f);
        text.animate()
                .alpha(0f)
                .setDuration(PillNotifications.CONTENT_OUT_DURATION_MS)
                .setInterpolator(new AccelerateInterpolator())
                .withEndAction(() -> {
                    if (myGeneration != state.generation || state.pillContainer != container) return;
                    PillNotifications.log("overlay text out end", "queue=" + state.queue.size()
                            + " container=" + PillNotifications.viewInfo(container)
                            + " text=" + PillNotifications.viewInfo(text));
                    if (!state.queue.isEmpty()) {
                        PillNotifications.Message next = state.queue.poll();
                        state.currentMessage = next.text;
                        state.currentDuration = next.duration;
                        text.setText(next.text);
                        text.setAlpha(0f);
                        text.setTranslationY(0f);
                        int maxWidth = PillNotifications.maxPillWidth(activity);
                        text.setMaxWidth(maxWidth);
                        text.forceLayout();
                        text.measure(
                                View.MeasureSpec.makeMeasureSpec(maxWidth, View.MeasureSpec.AT_MOST),
                                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
                        int targetWidth = Math.max(1, text.getMeasuredWidth());
                        int targetHeight = Math.max(1, text.getMeasuredHeight());
                        PillNotifications.log("overlay next start", "len=" + next.text.length()
                                + " remaining=" + state.queue.size()
                                + " target=" + targetWidth + "x" + targetHeight
                                + " beforeText=" + PillNotifications.viewInfo(text));
                        state.generation++;
                        final int nextGeneration = state.generation;
                        animateOverlayToNext(container, text, targetWidth, targetHeight,
                                nextGeneration, next.duration);
                        return;
                    }
                    animateOverlayHideTogether(activity, container, text, myGeneration);
                })
                .start();
    }

    void animateOverlayHideTogether(final Activity activity,
                                                   final FrameLayout container,
                                                   final TextView text,
                                                   final int expectedGeneration) {
        if (expectedGeneration != state.generation || state.pillContainer != container) return;
        // Keep the text at its natural position inside the pill and slide the
        // whole pill out together, so the two never drift apart when dismissed.
        text.animate().cancel();
        text.setAlpha(1f);
        text.setTranslationY(0f);
        View parent = container.getParent() instanceof View
                ? (View) container.getParent() : null;
        int paddingBottom = parent != null ? parent.getPaddingBottom() : 0;
        int hiddenOffset = container.getHeight() + paddingBottom + PillNotifications.dp(activity, 8);
        PillNotifications.log("overlay hide together", "offset=" + hiddenOffset
                + " container=" + PillNotifications.viewInfo(container)
                + " text=" + PillNotifications.viewInfo(text));
        container.animate().cancel();
        container.animate()
                .translationY(hiddenOffset)
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(PillNotifications.HIDE_DURATION_MS)
                .setInterpolator(new AccelerateInterpolator())
                .withEndAction(() -> {
                    if (expectedGeneration != state.generation) return;
                    PillNotifications.log("overlay hide end", "container=" + PillNotifications.viewInfo(container)
                            + " queue=" + state.queue.size());
                    PillNotifications.dismissImmediate();
                    PillNotifications.maybeStartQueued(activity);
                })
                .start();
    }

    void showOverlay(final Activity activity, final FrameLayout root,
                     final FrameLayout container, final TextView text,
                     final int expectedGeneration, final boolean riseFromBottom,
                     final int duration) {
        container.setAlpha(0f);
        container.setTranslationY(PillNotifications.dp(activity, riseFromBottom ? 200 : 14));
        container.setScaleX(riseFromBottom ? 1f : 0.94f);
        container.setScaleY(riseFromBottom ? 1f : 0.94f);
        container.post(() -> {
            if (expectedGeneration != state.generation) return;
            float baseTranslationY = 0f;
            float anchorCenterY = state.foregroundHiddenPill == null
                    ? 0f : state.foregroundHiddenPillCenterY;
            if (anchorCenterY > 0f && root.getHeight() > 0) {
                int[] rootLocation = new int[2];
                root.getLocationOnScreen(rootLocation);
                int margin = PillNotifications.dp(activity, 8);
                int desiredTop = Math.round(anchorCenterY - rootLocation[1]
                        - container.getHeight() / 2f);
                int maxTop = Math.max(0, root.getHeight() - container.getHeight() - margin);
                desiredTop = Math.max(margin, Math.min(maxTop, desiredTop));
                baseTranslationY = desiredTop - container.getTop();
            }
            PillNotifications.log("overlay post layout", "container=" + PillNotifications.viewInfo(container)
                    + " text=" + PillNotifications.viewInfo(text)
                    + " textMeasured=" + text.getMeasuredWidth()
                    + "x" + text.getMeasuredHeight()
                    + " riseFromBottom=" + riseFromBottom
                    + " anchorY=" + Math.round(anchorCenterY)
                    + " baseTy=" + Math.round(baseTranslationY));
            if (riseFromBottom) {
                int hiddenOffset = container.getHeight()
                        + root.getPaddingBottom() + PillNotifications.dp(activity, 8);
                text.animate().cancel();
                text.setAlpha(1f);
                text.setTranslationY(0f);
                container.setAlpha(1f);
                container.setTranslationY(baseTranslationY + hiddenOffset);
                container.setScaleX(1f);
                container.setScaleY(1f);
                PillNotifications.log("overlay rise start", "offset=" + hiddenOffset
                        + " container=" + PillNotifications.viewInfo(container)
                        + " text=" + PillNotifications.viewInfo(text));
                container.animate()
                        .translationY(baseTranslationY)
                        .setDuration(PillNotifications.OVERLAY_APPEAR_DURATION_MS)
                        .setInterpolator(new DecelerateInterpolator())
                        .withEndAction(() -> {
                            PillNotifications.log("overlay rise end",
                                    "container=" + PillNotifications.viewInfo(container));
                            if (expectedGeneration == state.generation) {
                                scheduleHide(duration, expectedGeneration);
                            }
                        })
                        .start();
                return;
            }
            container.animate()
                    .alpha(1f)
                    .translationY(baseTranslationY)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(PillNotifications.OVERLAY_APPEAR_DURATION_MS)
                    .setInterpolator(new DecelerateInterpolator())
                    .start();
            showOverlayTextIn(container, text, expectedGeneration, duration);
        });
    }

    void cancelViewAnimations(View pill, View text) {
        if (pill != null) pill.animate().cancel();
        if (text != null) text.animate().cancel();
    }

    void cancelSizeAnimatorOnly() {
        if (state.sizeAnimator != null) {
            state.sizeAnimator.cancel();
            state.sizeAnimator = null;
        }
    }

    void cancelHideAndAnimators() {
        cancelHideRunnable();
        cancelSizeAnimatorOnly();
        if (state.pillText != null) state.pillText.animate().cancel();
        if (state.pillContainer != null) state.pillContainer.animate().cancel();
        if (state.reusedPillText != null) state.reusedPillText.animate().cancel();
        if (state.reusedPill != null) state.reusedPill.animate().cancel();
    }

    void cancelHideRunnable() {
        if (state.hideRunnable != null) {
            PillNotifications.MAIN.removeCallbacks(state.hideRunnable);
            state.hideRunnable = null;
        }
    }

}
