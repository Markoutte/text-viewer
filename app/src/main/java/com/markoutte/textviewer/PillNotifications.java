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
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.animation.AccelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.PathInterpolator;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayDeque;

/** Reusable pills used instead of system toast notifications. */
final class PillNotifications {

    static final int LENGTH_SHORT = 0;
    static final int LENGTH_LONG = 1;

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final long OVERLAY_APPEAR_DURATION_MS = 280L;
    private static final long CONTENT_OUT_DURATION_MS = 220L;
    private static final long RESIZE_DURATION_MS = 280L;
    private static final long CONTENT_IN_DURATION_MS = 340L;
    private static final long HIDE_DURATION_MS = 240L;

    private static final int[] PILL_IDS = {
            R.id.rss_entry_pill,
            R.id.rss_feed_pill,
            R.id.all_comments_action_pill,
            R.id.viewer_todo_pill,
            R.id.viewer_bubble,
            R.id.recent_action_pill,
            R.id.notes_action_pill,
            R.id.comments_action_pill,
            R.id.app_info_pill
    };

    private static final class Message {
        final String text;
        final int duration;

        Message(String text, int duration) {
            this.text = text;
            this.duration = duration;
        }
    }

    private static final ArrayDeque<Message> QUEUE = new ArrayDeque<>();

    private static Dialog pillDialog;
    private static boolean overlayRiseFromBottom;
    private static Activity pillActivity;
    private static FrameLayout pillContainer;
    private static TextView pillText;
    private static Runnable hideRunnable;
    private static ValueAnimator sizeAnimator;
    private static int generation;
    private static boolean hiding;
    private static String currentMessage = "";
    private static int currentDuration = LENGTH_SHORT;

    private static LinearLayout reusedPill;
    private static Activity reusedPillActivity;
    private static TextView reusedPillText;
    private static View[] reusedOriginalChildren;
    private static LinearLayout reusedOriginalHolder;
    private static int reusedOriginalWidth;
    private static int reusedOriginalHeight;
    private static int reusedOriginalParamWidth;
    private static int reusedOriginalParamHeight;
    private static boolean reusedOriginalClipChildren;
    private static boolean reusedOriginalClipToPadding;
    private static float reusedOriginalTranslationY;
    private static View.OnLayoutChangeListener reusedLayoutListener;

    private static boolean foregroundPreludeActive;
    private static Activity foregroundPreludeActivity;
    private static View foregroundHiddenPill;
    private static Activity foregroundHiddenPillActivity;
    private static int foregroundHiddenPillVisibility;
    private static float foregroundHiddenPillTranslationY;

    private static Activity resumedActivity;
    private static CharSequence pendingMessage;
    private static int pendingDuration;
    private static long pendingExpiresAt;

    private PillNotifications() {
    }

    private static void log(String stage, String details) {
        AppLog.log("PILL", "notify " + stage + (details == null || details.isEmpty()
                ? "" : " " + details));
    }

    private static String viewInfo(View view) {
        if (view == null) return "null";
        int[] loc = new int[2];
        view.getLocationOnScreen(loc);
        return "pos=" + loc[0] + "," + loc[1]
                + " size=" + view.getWidth() + "x" + view.getHeight()
                + " y=" + Math.round(view.getY())
                + " ty=" + Math.round(view.getTranslationY())
                + " alpha=" + String.format(java.util.Locale.US, "%.2f", view.getAlpha());
    }

    private static String paramsInfo(View view) {
        ViewGroup.LayoutParams params = view == null ? null : view.getLayoutParams();
        return params == null ? "null" : params.width + "x" + params.height;
    }

    private static String fractionInfo(float fraction) {
        return String.format(java.util.Locale.US, "%.3f", fraction);
    }

    private static String childrenInfo(ViewGroup group) {
        if (group == null) return "null";
        StringBuilder result = new StringBuilder();
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (child == null) continue;
            if (result.length() > 0) result.append(' ');
            result.append(i).append("=vis").append(child.getVisibility())
                    .append("/a").append(String.format(java.util.Locale.US, "%.2f",
                            child.getAlpha()));
        }
        return result.toString();
    }

    private static int[] measureRestoredPillSize(Activity activity, LinearLayout pill) {
        int width = pill.getWidth();
        int height = pill.getHeight();
        ViewGroup.LayoutParams params = pill.getLayoutParams();
        if (params == null) return new int[]{width, height};
        boolean wrapWidth = params.width == ViewGroup.LayoutParams.WRAP_CONTENT;
        boolean wrapHeight = params.height == ViewGroup.LayoutParams.WRAP_CONTENT;
        if (!wrapWidth && !wrapHeight) return new int[]{width, height};
        int parentWidth = 0;
        int parentHeight = 0;
        ViewParent parent = pill.getParent();
        if (parent instanceof View) {
            parentWidth = ((View) parent).getWidth();
            parentHeight = ((View) parent).getHeight();
        }
        if (parentWidth <= 0) {
            parentWidth = activity.getResources().getDisplayMetrics().widthPixels;
        }
        if (parentHeight <= 0) {
            parentHeight = activity.getResources().getDisplayMetrics().heightPixels;
        }
        int widthSpec = wrapWidth
                ? View.MeasureSpec.makeMeasureSpec(parentWidth, View.MeasureSpec.AT_MOST)
                : View.MeasureSpec.makeMeasureSpec(params.width, View.MeasureSpec.EXACTLY);
        int heightSpec = wrapHeight
                ? View.MeasureSpec.makeMeasureSpec(parentHeight, View.MeasureSpec.AT_MOST)
                : View.MeasureSpec.makeMeasureSpec(params.height, View.MeasureSpec.EXACTLY);
        pill.measure(widthSpec, heightSpec);
        int measuredWidth = pill.getMeasuredWidth();
        int measuredHeight = pill.getMeasuredHeight();
        if (measuredWidth > 0) width = measuredWidth;
        if (measuredHeight > 0) height = measuredHeight;
        return new int[]{width, height};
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
        QUEUE.clear();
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
        boolean activeHere = (reusedPillActivity == activity && reusedPill != null)
                || (pillActivity == activity && pillDialog != null)
                || (foregroundPreludeActive && foregroundPreludeActivity == activity);
        if (activeHere) {
            if (!hiding && currentMessage != null && !currentMessage.isEmpty()) {
                pendingMessage = currentMessage;
                pendingDuration = currentDuration;
                pendingExpiresAt = SystemClock.uptimeMillis() + 1500L;
            }
            dismissImmediate();
        }
        if (resumedActivity == null) QUEUE.clear();
    }

    static void onActivityDestroyed(Activity activity) {
        if (resumedActivity == activity) resumedActivity = null;
        boolean activeHere = (reusedPillActivity == activity && reusedPill != null)
                || (pillActivity == activity && pillDialog != null)
                || (foregroundPreludeActive && foregroundPreludeActivity == activity);
        if (activeHere) dismissImmediate();
        if (resumedActivity == null) QUEUE.clear();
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
            log("pending request", "len=" + text.length() + " duration=" + duration);
            return;
        }
        pendingMessage = null;
        pendingDuration = LENGTH_SHORT;
        pendingExpiresAt = 0L;
        log("request", "len=" + text.length() + " duration=" + duration
                + " active=" + hasActiveDisplay() + " queue=" + QUEUE.size()
                + " activity=" + activity.getClass().getSimpleName());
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

    private static boolean hasActiveDisplay() {
        return reusedPill != null || pillDialog != null || foregroundPreludeActive;
    }

    private static Activity activeActivity() {
        if (reusedPill != null) return reusedPillActivity;
        if (pillDialog != null) return pillActivity;
        if (foregroundPreludeActive) return foregroundPreludeActivity;
        return null;
    }

    private static void showOnActivity(Activity activity, String message, int duration) {
        if (hasActiveDisplay() && activeActivity() != activity) {
            log("switch activity clear queue", "queue=" + QUEUE.size());
            QUEUE.clear();
            dismissImmediate();
        }
        QUEUE.offer(new Message(message, duration));
        log("enqueue", "len=" + message.length() + " duration=" + duration
                + " queue=" + QUEUE.size() + " active=" + hasActiveDisplay()
                + " activeMode=" + (reusedPill != null ? "reused" : pillDialog != null
                ? "overlay" : "none"));
        if (!hasActiveDisplay()) {
            startNextOnActivity(activity);
        }
    }

    private static void maybeStartQueued(Activity activity) {
        log("maybe start queued", "queue=" + QUEUE.size()
                + " active=" + hasActiveDisplay()
                + " activity=" + (activity == null ? "null"
                : activity.getClass().getSimpleName())
                + " resumed=" + (resumedActivity == activity));
        if (QUEUE.isEmpty() || hasActiveDisplay()) return;
        if (activity == null || activity.isFinishing() || activity.isDestroyed()
                || resumedActivity != activity) {
            log("drop queued", "queue=" + QUEUE.size());
            QUEUE.clear();
            return;
        }
        startNextOnActivity(activity);
    }

    private static void startNextOnActivity(Activity activity) {
        if (hasActiveDisplay() || QUEUE.isEmpty()) return;
        if (activity instanceof NotesActivity) {
            ((NotesActivity) activity).onBeforePillNotification();
        }
        View reusable = findReusablePill(activity);
        if (reusable != null && !activity.hasWindowFocus()) {
            Message peeked = QUEUE.peek();
            if (peeked == null) return;
            currentMessage = peeked.text;
            currentDuration = peeked.duration;
            hiding = false;
            log("start next", "len=" + peeked.text.length() + " duration="
                    + peeked.duration + " remaining=" + (QUEUE.size() - 1)
                    + " mode=foreground-slide reusable=" + reusable.getId());
            beginForegroundPrelude(activity, reusable);
            return;
        }
        Message next = QUEUE.poll();
        if (next == null) return;
        log("start next", "len=" + next.text.length() + " duration=" + next.duration
                + " remaining=" + QUEUE.size()
                + " mode=" + (reusable instanceof LinearLayout ? "reused" : "overlay")
                + " reusable=" + (reusable == null ? "null" : reusable.getId()));
        if (reusable instanceof LinearLayout) {
            showInReusedPill(activity, (LinearLayout) reusable, next);
        } else {
            createAndShowOverlay(activity, next, false);
        }
    }

    private static void beginForegroundPrelude(final Activity activity, final View pill) {
        restoreForegroundHiddenPill(false);
        foregroundPreludeActive = true;
        foregroundPreludeActivity = activity;
        foregroundHiddenPill = pill;
        foregroundHiddenPillActivity = activity;
        foregroundHiddenPillVisibility = pill.getVisibility();
        foregroundHiddenPillTranslationY = pill.getTranslationY();
        final float startY = pill.getTranslationY();
        final float targetY = Math.max(startY, 0f)
                + Math.max(1, pill.getHeight()) + dp(activity, 48);
        log("foreground slide out start", "pill=" + viewInfo(pill)
                + " targetTy=" + Math.round(targetY));
        pill.animate().cancel();
        pill.animate()
                .translationY(targetY)
                .setDuration(CONTENT_OUT_DURATION_MS)
                .setInterpolator(new AccelerateInterpolator())
                .withEndAction(() -> {
                    if (!foregroundPreludeActive
                            || foregroundPreludeActivity != activity) {
                        return;
                    }
                    if (foregroundHiddenPill != null) {
                        foregroundHiddenPill.setVisibility(View.INVISIBLE);
                    }
                    foregroundPreludeActive = false;
                    foregroundPreludeActivity = null;
                    if (activity.isFinishing() || activity.isDestroyed()
                            || resumedActivity != activity) {
                        restoreForegroundHiddenPill(false);
                        maybeStartQueued(activity);
                        return;
                    }
                    Message next = QUEUE.poll();
                    if (next == null) {
                        restoreForegroundHiddenPill(false);
                        return;
                    }
                    log("foreground slide out end", "nextLen=" + next.text.length()
                            + " pill=" + viewInfo(pill));
                    createAndShowOverlay(activity, next, true);
                })
                .start();
    }

    private static void restoreForegroundHiddenPill(boolean animate) {
        if (foregroundHiddenPill == null) return;
        View pill = foregroundHiddenPill;
        Activity activity = foregroundHiddenPillActivity;
        int visibility = foregroundHiddenPillVisibility;
        float translationY = foregroundHiddenPillTranslationY;
        foregroundHiddenPill = null;
        foregroundHiddenPillActivity = null;
        foregroundHiddenPillVisibility = View.VISIBLE;
        foregroundHiddenPillTranslationY = 0f;
        try {
            pill.animate().cancel();
            boolean canAnimate = animate && activity != null
                    && !activity.isFinishing() && !activity.isDestroyed()
                    && resumedActivity == activity && pill.isAttachedToWindow();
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
            log("foreground slide in start", "pill=" + viewInfo(pill)
                    + " targetTy=" + Math.round(translationY));
            pill.animate()
                    .translationY(translationY)
                    .setDuration(CONTENT_IN_DURATION_MS)
                    .setInterpolator(new DecelerateInterpolator())
                    .withEndAction(() -> log("foreground slide in end",
                            "pill=" + viewInfo(pill)))
                    .start();
        } catch (Exception ignored) {
            // The owning view may already be detached.
        }
    }

    private static View findReusablePill(Activity activity) {
        if (activity == null) return null;
        for (int id : PILL_IDS) {
            View candidate = activity.findViewById(id);
            if (!(candidate instanceof LinearLayout)) continue;
            if (isPillUsable(candidate)) {
                return candidate;
            }
            String name;
            try {
                name = activity.getResources().getResourceEntryName(id);
            } catch (Exception ignored) {
                name = String.valueOf(id);
            }
            Rect visible = new Rect();
            boolean hasVisible = candidate.getGlobalVisibleRect(visible);
            int[] loc = new int[2];
            candidate.getLocationOnScreen(loc);
            log("reusable reject", "id=" + name
                    + " vis=" + candidate.getVisibility()
                    + " alpha=" + fractionInfo(candidate.getAlpha())
                    + " shown=" + candidate.isShown()
                    + " size=" + candidate.getWidth() + "x" + candidate.getHeight()
                    + " pos=" + loc[0] + "," + loc[1]
                    + " ty=" + Math.round(candidate.getTranslationY())
                    + " visible=" + hasVisible + " rect="
                    + visible.left + "," + visible.top + ","
                    + visible.right + "," + visible.bottom
                    + " focusedEdit=" + containsFocusedEditText(candidate));
        }
        return null;
    }

    private static boolean isPillUsable(View pill) {
        if (pill == null) return false;
        if (pill.getVisibility() != View.VISIBLE) return false;
        if (pill.getAlpha() < 0.5f) return false;
        if (!pill.isShown()) return false;
        if (pill.getParent() == null) return false;
        if (pill.getWidth() <= 0 || pill.getHeight() <= 0) return false;
        Rect visible = new Rect();
        if (!pill.getGlobalVisibleRect(visible)) return false;
        if (visible.width() <= 0 || visible.height() <= 0) return false;
        return !containsFocusedEditText(pill);
    }

    private static boolean containsFocusedEditText(View view) {
        if (view instanceof EditText && view.isFocused()) return true;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                if (containsFocusedEditText(group.getChildAt(i))) return true;
            }
        }
        return false;
    }

    private static void showInReusedPill(Activity activity, LinearLayout pill, Message message) {
        cancelHideAndAnimators();
        generation++;
        final int myGeneration = generation;
        int oldWidth = pill.getWidth();
        int oldHeight = pill.getHeight();
        ViewGroup.LayoutParams params = pill.getLayoutParams();
        if (oldWidth <= 0 || oldHeight <= 0 || params == null) {
            createAndShowOverlay(activity, message, false);
            return;
        }
        int[] restoredSize = measureRestoredPillSize(activity, pill);
        int childCount = pill.getChildCount();
        View[] children = new View[childCount];
        for (int i = 0; i < childCount; i++) {
            children[i] = pill.getChildAt(i);
        }
        LinearLayout holder = new LinearLayout(activity);
        holder.setOrientation(pill.getOrientation());
        holder.setVisibility(View.GONE);
        for (View child : children) {
            pill.removeView(child);
            if (child != null) holder.addView(child);
        }
        reusedPill = pill;
        reusedPillActivity = activity;
        reusedOriginalChildren = children;
        reusedOriginalHolder = holder;
        reusedOriginalWidth = restoredSize[0];
        reusedOriginalHeight = restoredSize[1];
        reusedOriginalParamWidth = params.width;
        reusedOriginalParamHeight = params.height;
        reusedOriginalClipChildren = pill.getClipChildren();
        reusedOriginalClipToPadding = pill.getClipToPadding();
        reusedOriginalTranslationY = pill.getTranslationY();
        log("reused capture", "pill=" + viewInfo(pill) + " restored="
                + restoredSize[0] + "x" + restoredSize[1] + " params="
                + params.width + "x" + params.height + " children=" + childCount
                + " textLen=" + message.text.length());

        TextView text = createReusedTextView(activity, message.text);
        text.setAlpha(0f);
        reusedPillText = text;
        pill.setClipChildren(true);
        pill.setClipToPadding(false);
        pill.addView(holder, new LinearLayout.LayoutParams(0, 0));
        pill.addView(text, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        final TextView traceText = text;
        final View.OnLayoutChangeListener layoutListener =
                (v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) ->
                        log("reused layout", "rect=" + left + "," + top + "-"
                                + right + "," + bottom + " old=" + oldLeft + ","
                                + oldTop + "-" + oldRight + "," + oldBottom
                                + " pill=" + viewInfo(v) + " params=" + paramsInfo(v)
                                + " text=" + viewInfo(traceText));
        reusedLayoutListener = layoutListener;
        pill.addOnLayoutChangeListener(layoutListener);
        params.width = oldWidth;
        params.height = oldHeight;
        pill.setLayoutParams(params);
        currentMessage = message.text;
        currentDuration = message.duration;
        hiding = false;

        int[] target = measureReusedPillTarget(activity, pill, text, oldWidth, oldHeight);
        log("reused target", "from=" + oldWidth + "x" + oldHeight
                + " target=" + target[0] + "x" + target[1]
                + " pill=" + viewInfo(pill) + " text=" + viewInfo(text)
                + " textMeasured=" + text.getMeasuredWidth()
                + "x" + text.getMeasuredHeight());
        animateReusedPillTo(text, oldWidth, oldHeight, target[0], target[1],
                myGeneration, message.duration, true);
    }

    private static void animateReusedPillTo(final TextView text, int fromWidth, int fromHeight,
                                             final int targetWidth, final int targetHeight,
                                             final int expectedGeneration, final int duration,
                                             final boolean revealText) {
        final LinearLayout pill = reusedPill;
        if (pill == null || expectedGeneration != generation) return;
        cancelSizeAnimatorOnly();
        log("reused size", "from=" + fromWidth + "x" + fromHeight
                + " to=" + targetWidth + "x" + targetHeight
                + " reveal=" + revealText + " pill=" + viewInfo(pill)
                + " text=" + viewInfo(text));
        pill.setTranslationY(reusedPillCenterTranslation(fromHeight));
        if (fromWidth == targetWidth && fromHeight == targetHeight) {
            if (revealText) showReusedTextIn(text, targetHeight, expectedGeneration, duration);
            return;
        }
        ViewGroup.LayoutParams params = pill.getLayoutParams();
        if (params == null) return;
        params.width = fromWidth;
        params.height = fromHeight;
        pill.setLayoutParams(params);
        final long startedAt = SystemClock.uptimeMillis();
        final int[] frame = {0};
        sizeAnimator = ValueAnimator.ofFloat(0f, 1f);
        sizeAnimator.setDuration(RESIZE_DURATION_MS);
        sizeAnimator.setInterpolator(new PathInterpolator(0.2f, 0f, 0f, 1f));
        sizeAnimator.addUpdateListener(animation -> {
            if (expectedGeneration != generation || reusedPill != pill) return;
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
            log("reused size frame", "frame=" + frame[0] + " t="
                    + (SystemClock.uptimeMillis() - startedAt) + " f="
                    + fractionInfo(fraction) + " req=" + width + "x" + height
                    + " changed=" + changed + " pill=" + viewInfo(pill)
                    + " params=" + paramsInfo(pill) + " text=" + viewInfo(text));
        });
        sizeAnimator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                sizeAnimator = null;
                if (expectedGeneration != generation || reusedPill != pill) return;
                ViewGroup.LayoutParams current = pill.getLayoutParams();
                if (current != null) {
                    current.width = targetWidth;
                    current.height = targetHeight;
                    pill.setLayoutParams(current);
                }
                pill.setTranslationY(reusedPillCenterTranslation(targetHeight));
                log("reused size end", "frames=" + frame[0] + " target="
                        + targetWidth + "x" + targetHeight
                        + " pill=" + viewInfo(pill) + " text=" + viewInfo(text));
                if (revealText) showReusedTextIn(text, targetHeight, expectedGeneration, duration);
            }
        });
        sizeAnimator.start();
    }

    private static void showReusedTextIn(final TextView text, int pillHeight,
                                         final int expectedGeneration, final int duration) {
        final LinearLayout pill = reusedPill;
        if (pill == null || reusedPillText != text || expectedGeneration != generation) return;
        int offset = Math.max(pillHeight, text.getHeight()) + dp(pill.getContext(), 2);
        log("reused text in", "pillHeightArg=" + pillHeight
                + " pill=" + viewInfo(pill) + " text=" + viewInfo(text)
                + " textMeasured=" + text.getMeasuredWidth()
                + "x" + text.getMeasuredHeight()
                + " offset=" + offset + " duration=" + duration);
        text.animate().cancel();
        text.setAlpha(0f);
        text.setTranslationY(offset);
        log("reused text in start", "offset=" + offset
                + " pill=" + viewInfo(pill) + " text=" + viewInfo(text));
        final long startedAt = SystemClock.uptimeMillis();
        final int[] frame = {0};
        text.animate()
                .translationY(0f)
                .alpha(1f)
                .setDuration(CONTENT_IN_DURATION_MS)
                .setInterpolator(new DecelerateInterpolator())
                .setUpdateListener(animation -> {
                    frame[0]++;
                    log("reused text in frame", "frame=" + frame[0] + " t="
                            + (SystemClock.uptimeMillis() - startedAt) + " f="
                            + fractionInfo(animation.getAnimatedFraction())
                            + " pill=" + viewInfo(pill) + " text=" + viewInfo(text));
                })
                .withEndAction(() -> {
                    log("reused text in end", "frames=" + frame[0]
                            + " pill=" + viewInfo(pill) + " text=" + viewInfo(text));
                    if (expectedGeneration == generation) {
                        scheduleHide(duration, expectedGeneration);
                    }
                })
                .start();
    }

    private static void startReusedPillHide() {
        final LinearLayout pill = reusedPill;
        final TextView text = reusedPillText;
        if (pill == null || text == null) {
            restoreReusedPillImmediate();
            currentMessage = "";
            hiding = false;
            return;
        }
        generation++;
        final int myGeneration = generation;
        final Activity activity = reusedPillActivity;
        hiding = true;
        cancelSizeAnimatorOnly();
        text.animate().cancel();
        final int offset = Math.max(pill.getHeight(), text.getHeight())
                + dp(pill.getContext(), 2);
        log("reused hide start", "queue=" + QUEUE.size()
                + " offset=" + offset + " pill=" + viewInfo(pill)
                + " text=" + viewInfo(text));
        final long startedAt = SystemClock.uptimeMillis();
        final int[] frame = {0};
        text.animate()
                .translationY(offset)
                .alpha(0f)
                .setDuration(CONTENT_OUT_DURATION_MS)
                .setInterpolator(new AccelerateInterpolator())
                .setUpdateListener(animation -> {
                    frame[0]++;
                    log("reused text out frame", "frame=" + frame[0] + " t="
                            + (SystemClock.uptimeMillis() - startedAt) + " f="
                            + fractionInfo(animation.getAnimatedFraction())
                            + " pill=" + viewInfo(pill) + " text=" + viewInfo(text));
                })
                .withEndAction(() -> {
                    if (myGeneration != generation || reusedPill != pill) return;
                    log("reused text out end", "frames=" + frame[0]
                            + " queue=" + QUEUE.size()
                            + " pill=" + viewInfo(pill) + " text=" + viewInfo(text));
                    if (!QUEUE.isEmpty()) {
                        Message next = QUEUE.poll();
                        currentMessage = next.text;
                        currentDuration = next.duration;
                        text.setText(next.text);
                        text.setAlpha(0f);
                        int fromWidth = pill.getWidth();
                        int fromHeight = pill.getHeight();
                        int[] target = measureReusedPillTarget(activity, pill, text,
                                reusedOriginalWidth, reusedOriginalHeight);
                        log("reused next start", "len=" + next.text.length()
                                + " remaining=" + QUEUE.size()
                                + " from=" + fromWidth + "x" + fromHeight
                                + " target=" + target[0] + "x" + target[1]
                                + " beforeText=" + viewInfo(text));
                        generation++;
                        final int nextGeneration = generation;
                        animateReusedPillTo(text, fromWidth, fromHeight,
                                target[0], target[1], nextGeneration, next.duration, true);
                        return;
                    }
                    rollbackReusedPill(activity, pill, text, myGeneration);
                })
                .start();
    }

    private static void rollbackReusedPill(final Activity activity, final LinearLayout pill,
                                           final TextView text, final int expectedGeneration) {
        if (expectedGeneration != generation || reusedPill != pill) return;
        final int fromWidth = pill.getWidth();
        final int fromHeight = pill.getHeight();
        final int targetWidth = reusedOriginalWidth;
        final int targetHeight = reusedOriginalHeight;
        log("reused rollback", "from=" + fromWidth + "x" + fromHeight
                + " to=" + targetWidth + "x" + targetHeight
                + " pill=" + viewInfo(pill));
        if (fromWidth == targetWidth && fromHeight == targetHeight) {
            pill.setTranslationY(reusedOriginalTranslationY);
            finishReusedPillRestore(activity);
            return;
        }
        cancelSizeAnimatorOnly();
        final long startedAt = SystemClock.uptimeMillis();
        final int[] frame = {0};
        sizeAnimator = ValueAnimator.ofFloat(0f, 1f);
        sizeAnimator.setDuration(RESIZE_DURATION_MS);
        sizeAnimator.setInterpolator(new PathInterpolator(0.2f, 0f, 0f, 1f));
        sizeAnimator.addUpdateListener(animation -> {
            if (expectedGeneration != generation || reusedPill != pill) return;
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
            log("reused rollback frame", "frame=" + frame[0] + " t="
                    + (SystemClock.uptimeMillis() - startedAt) + " f="
                    + fractionInfo(fraction) + " req=" + width + "x" + height
                    + " changed=" + changed + " pill=" + viewInfo(pill)
                    + " params=" + paramsInfo(pill) + " text=" + viewInfo(text));
        });
        sizeAnimator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                sizeAnimator = null;
                if (expectedGeneration != generation || reusedPill != pill) return;
                ViewGroup.LayoutParams params = pill.getLayoutParams();
                if (params != null) {
                    params.width = targetWidth;
                    params.height = targetHeight;
                    pill.setLayoutParams(params);
                }
                pill.setTranslationY(reusedOriginalTranslationY);
                log("reused rollback end", "frames=" + frame[0]
                        + " pill=" + viewInfo(pill));
                finishReusedPillRestore(activity);
            }
        });
        sizeAnimator.start();
    }

    private static float reusedPillCenterTranslation(int height) {
        return reusedOriginalTranslationY
                + (height - reusedOriginalHeight) / 2f;
    }

    private static void finishReusedPillRestore(Activity activity) {
        restoreReusedPillImmediate();
        currentMessage = "";
        hiding = false;
        maybeStartQueued(activity);
    }

    private static int[] measureReusedPillTarget(Activity activity, LinearLayout pill,
                                                 TextView text, int baseWidth, int baseHeight) {
        int paddingH = pill.getPaddingLeft() + pill.getPaddingRight();
        int paddingV = pill.getPaddingTop() + pill.getPaddingBottom();
        int maxWidth = maxReusedPillWidth(activity, pill);
        int maxTextWidth = Math.max(1, maxWidth - paddingH);
        int restoreWidth = pill.getWidth() > 0
                ? pill.getWidth() - paddingH : Math.max(1, baseWidth - paddingH);
        int restoreHeight = pill.getHeight() > 0
                ? pill.getHeight() - paddingV : Math.max(1, baseHeight - paddingV);
        text.forceLayout();
        text.measure(View.MeasureSpec.makeMeasureSpec(maxTextWidth, View.MeasureSpec.AT_MOST),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int textWidth = text.getMeasuredWidth();
        int textHeight = text.getMeasuredHeight();
        // TextView.getBoxHeight() uses getMeasuredHeight(), so leave the live view
        // measured with its real MATCH_PARENT size instead of the single-line probe.
        text.measure(
                View.MeasureSpec.makeMeasureSpec(restoreWidth, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(restoreHeight, View.MeasureSpec.EXACTLY));
        int targetWidth = Math.max(1, Math.min(maxWidth, textWidth + paddingH));
        int targetHeight = Math.max(1, textHeight + paddingV);
        return new int[]{targetWidth, targetHeight};
    }

    private static int maxReusedPillWidth(Activity activity, LinearLayout pill) {
        int maxWidth = activity.getResources().getDisplayMetrics().widthPixels
                - dp(activity, 24);
        ViewParent parent = pill.getParent();
        if (parent instanceof View) {
            View parentView = (View) parent;
            int parentWidth = parentView.getWidth();
            if (parentWidth > 0) {
                int available = parentWidth - parentView.getPaddingLeft()
                        - parentView.getPaddingRight();
                ViewGroup.LayoutParams params = pill.getLayoutParams();
                if (params instanceof ViewGroup.MarginLayoutParams) {
                    ViewGroup.MarginLayoutParams margins = (ViewGroup.MarginLayoutParams) params;
                    available -= margins.leftMargin + margins.rightMargin;
                }
                maxWidth = Math.min(maxWidth, available);
            }
        }
        return Math.max(dp(activity, 120), maxWidth);
    }

    private static TextView createReusedTextView(Activity activity, String message) {
        TextView text = new TextView(activity);
        text.setText(message);
        text.setTextColor(activity.getResources().getColor(R.color.text_primary));
        text.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        text.setGravity(Gravity.CENTER);
        text.setMaxLines(4);
        text.setEllipsize(TextUtils.TruncateAt.END);
        text.setLineSpacing(0f, 1.15f);
        text.setPadding(dp(activity, 10), dp(activity, 2),
                dp(activity, 10), dp(activity, 2));
        return text;
    }

    private static void restoreReusedPillImmediate() {
        LinearLayout pill = reusedPill;
        TextView text = reusedPillText;
        View[] children = reusedOriginalChildren;
        LinearLayout holder = reusedOriginalHolder;
        int paramWidth = reusedOriginalParamWidth;
        int paramHeight = reusedOriginalParamHeight;
        boolean clipChildren = reusedOriginalClipChildren;
        boolean clipToPadding = reusedOriginalClipToPadding;
        float originalTranslationY = reusedOriginalTranslationY;
        reusedPill = null;
        reusedPillActivity = null;
        reusedPillText = null;
        reusedOriginalChildren = null;
        reusedOriginalHolder = null;
        reusedOriginalWidth = 0;
        reusedOriginalHeight = 0;
        reusedOriginalParamWidth = 0;
        reusedOriginalParamHeight = 0;
        reusedOriginalTranslationY = 0f;
        View.OnLayoutChangeListener layoutListener = reusedLayoutListener;
        reusedLayoutListener = null;
        if (pill == null) return;
        log("restore reused", "pill=" + viewInfo(pill) + " params="
                + paramWidth + "x" + paramHeight + " children=" + childrenInfo(pill));
        pill.animate().cancel();
        if (text != null) {
            text.animate().cancel();
            if (text.getParent() == pill) pill.removeView(text);
        }
        if (holder != null) {
            for (int i = holder.getChildCount() - 1; i >= 0; i--) {
                holder.removeViewAt(i);
            }
            if (holder.getParent() == pill) pill.removeView(holder);
        }
        if (children != null) {
            for (int i = 0; i < children.length; i++) {
                View child = children[i];
                if (child != null && child.getParent() == null) {
                    pill.addView(child, Math.min(i, pill.getChildCount()));
                }
            }
        }
        ViewGroup.LayoutParams params = pill.getLayoutParams();
        if (params != null) {
            params.width = paramWidth;
            params.height = paramHeight;
            pill.setLayoutParams(params);
        }
        pill.setTranslationY(originalTranslationY);
        pill.setClipChildren(clipChildren);
        pill.setClipToPadding(clipToPadding);
        pill.requestLayout();
        MAIN.postDelayed(() -> {
            if (pill.getParent() != null) {
                log("restored layout", "pill=" + viewInfo(pill)
                        + " params=" + paramsInfo(pill)
                        + " children=" + childrenInfo(pill));
            }
            if (layoutListener != null) {
                pill.removeOnLayoutChangeListener(layoutListener);
            }
        }, 120L);
    }

    private static void createAndShowOverlay(final Activity activity, Message message,
                                              final boolean riseFromBottom) {
        cancelHideAndAnimators();
        generation++;
        final int myGeneration = generation;
        overlayRiseFromBottom = riseFromBottom;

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
        container.setClipChildren(true);
        container.setClipToPadding(false);

        TextView text = createOverlayTextView(activity, message.text);
        text.setAlpha(0f);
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
            if (pillDialog == d) {
                clearOverlayState();
                restoreForegroundHiddenPill(false);
            }
        });

        pillDialog = dialog;
        pillActivity = activity;
        pillContainer = container;
        pillText = text;
        currentMessage = message.text;
        currentDuration = message.duration;
        hiding = false;
        dialog.show();
        if (window != null) {
            window.setLayout(WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT);
        }
        log("overlay create", "len=" + message.text.length()
                + " container=" + viewInfo(container) + " text=" + viewInfo(text));
        container.setAlpha(0f);
        container.setTranslationY(dp(activity, riseFromBottom ? 200 : 14));
        container.setScaleX(riseFromBottom ? 1f : 0.94f);
        container.setScaleY(riseFromBottom ? 1f : 0.94f);
        container.post(() -> {
            if (myGeneration != generation) return;
            log("overlay post layout", "container=" + viewInfo(container)
                    + " text=" + viewInfo(text)
                    + " textMeasured=" + text.getMeasuredWidth()
                    + "x" + text.getMeasuredHeight()
                    + " riseFromBottom=" + riseFromBottom);
            if (riseFromBottom) {
                int hiddenOffset = container.getHeight()
                        + root.getPaddingBottom() + dp(activity, 8);
                container.setAlpha(1f);
                container.setTranslationY(hiddenOffset);
                container.setScaleX(1f);
                container.setScaleY(1f);
                log("overlay rise start", "offset=" + hiddenOffset
                        + " container=" + viewInfo(container));
                container.animate()
                        .translationY(0f)
                        .setDuration(OVERLAY_APPEAR_DURATION_MS)
                        .setInterpolator(new DecelerateInterpolator())
                        .withEndAction(() -> log("overlay rise end",
                                "container=" + viewInfo(container)))
                        .start();
            } else {
                container.animate()
                        .alpha(1f)
                        .translationY(0f)
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(OVERLAY_APPEAR_DURATION_MS)
                        .setInterpolator(new DecelerateInterpolator())
                        .start();
            }
            showOverlayTextIn(container, text, myGeneration, message.duration);
        });
    }

    private static void showOverlayTextIn(final FrameLayout container, final TextView text,
                                          final int expectedGeneration, final int duration) {
        showOverlayTextIn(container, text, expectedGeneration, duration, 0);
    }

    private static void showOverlayTextIn(final FrameLayout container, final TextView text,
                                          final int expectedGeneration, final int duration,
                                          int knownHeight) {
        if (pillContainer != container || pillText != text || expectedGeneration != generation) {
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
        int offset = baseHeight + dp(container.getContext(), 2);
        log("overlay text in", "offset=" + offset + " knownHeight=" + knownHeight
                + " duration=" + duration
                + " container=" + viewInfo(container) + " text=" + viewInfo(text)
                + " textMeasured=" + text.getMeasuredWidth()
                + "x" + text.getMeasuredHeight());
        text.animate().cancel();
        text.setAlpha(0f);
        text.setTranslationY(offset);
        text.animate()
                .translationY(0f)
                .alpha(1f)
                .setDuration(CONTENT_IN_DURATION_MS)
                .setInterpolator(new DecelerateInterpolator())
                .withEndAction(() -> {
                    log("overlay text in end", "container=" + viewInfo(container)
                            + " text=" + viewInfo(text));
                    if (expectedGeneration == generation) {
                        scheduleHide(duration, expectedGeneration);
                    }
                })
                .start();
    }

    private static void animateOverlayToNext(final FrameLayout container, final TextView text,
                                             int targetWidth, int targetHeight,
                                             final int expectedGeneration, final int duration) {
        if (expectedGeneration != generation || pillContainer != container) return;
        cancelSizeAnimatorOnly();
        final int fromWidth = container.getWidth();
        final int fromHeight = container.getHeight();
        log("overlay resize", "from=" + fromWidth + "x" + fromHeight
                + " to=" + targetWidth + "x" + targetHeight
                + " container=" + viewInfo(container) + " text=" + viewInfo(text));
        if (fromWidth == targetWidth && fromHeight == targetHeight) {
            showOverlayTextIn(container, text, expectedGeneration, duration, targetHeight);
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
        sizeAnimator = ValueAnimator.ofFloat(0f, 1f);
        sizeAnimator.setDuration(RESIZE_DURATION_MS);
        sizeAnimator.setInterpolator(new PathInterpolator(0.2f, 0f, 0f, 1f));
        sizeAnimator.addUpdateListener(animation -> {
            if (expectedGeneration != generation || pillContainer != container) return;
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
        sizeAnimator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                sizeAnimator = null;
                if (expectedGeneration != generation || pillContainer != container) return;
                ViewGroup.LayoutParams current = container.getLayoutParams();
                if (current != null) {
                    current.width = targetWidth;
                    current.height = targetHeight;
                    container.setLayoutParams(current);
                }
                container.setTranslationY(baseTranslationY
                        + (targetHeight - fromHeight) / 2f);
                showOverlayTextIn(container, text, expectedGeneration, duration, targetHeight);
            }
        });
        sizeAnimator.start();
    }

    private static TextView createOverlayTextView(Activity activity, String message) {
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
            if (expectedGeneration != generation
                    || (pillDialog == null && reusedPill == null)) {
                return;
            }
            hideRunnable = null;
            startHide();
        };
        MAIN.postDelayed(hideRunnable, delay);
    }

    private static void startHide() {
        if (reusedPill != null) {
            startReusedPillHide();
            return;
        }
        if (pillContainer == null || pillActivity == null) {
            dismissImmediate();
            return;
        }
        generation++;
        final int myGeneration = generation;
        final FrameLayout container = pillContainer;
        final TextView text = pillText;
        final Activity activity = pillActivity;
        hiding = true;
        cancelSizeAnimatorOnly();
        text.animate().cancel();
        int offset = Math.max(container.getHeight(), text.getHeight())
                + dp(container.getContext(), 2);
        if (offset <= dp(container.getContext(), 2)) offset = dp(container.getContext(), 48);
        log("overlay hide start", "queue=" + QUEUE.size()
                + " offset=" + offset + " container=" + viewInfo(container)
                + " text=" + viewInfo(text));
        if (overlayRiseFromBottom && QUEUE.isEmpty()) {
            text.animate().cancel();
            text.setAlpha(1f);
            text.setTranslationY(0f);
            View parent = container.getParent() instanceof View
                    ? (View) container.getParent() : null;
            int paddingBottom = parent != null ? parent.getPaddingBottom() : 0;
            int hiddenOffset = container.getHeight()
                    + paddingBottom + dp(activity, 8);
            log("overlay hide with text down", "offset=" + hiddenOffset
                    + " container=" + viewInfo(container)
                    + " text=" + viewInfo(text));
            container.animate().cancel();
            container.animate()
                    .translationY(hiddenOffset)
                    .alpha(1f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(HIDE_DURATION_MS)
                    .setInterpolator(new AccelerateInterpolator())
                    .withEndAction(() -> {
                        if (myGeneration == generation) {
                            log("overlay hide end", "container=" + viewInfo(container)
                                    + " queue=" + QUEUE.size());
                            dismissImmediate();
                            maybeStartQueued(activity);
                        }
                    })
                    .start();
            return;
        }
        text.animate()
                .translationY(offset)
                .alpha(0f)
                .setDuration(CONTENT_OUT_DURATION_MS)
                .setInterpolator(new AccelerateInterpolator())
                .withEndAction(() -> {
                    if (myGeneration != generation || pillContainer != container) return;
                    log("overlay text out end", "queue=" + QUEUE.size()
                            + " container=" + viewInfo(container)
                            + " text=" + viewInfo(text));
                    if (!QUEUE.isEmpty()) {
                        Message next = QUEUE.poll();
                        currentMessage = next.text;
                        currentDuration = next.duration;
                        text.setText(next.text);
                        text.setAlpha(0f);
                        int maxWidth = maxPillWidth(activity);
                        text.setMaxWidth(maxWidth);
                        text.forceLayout();
                        text.measure(
                                View.MeasureSpec.makeMeasureSpec(maxWidth, View.MeasureSpec.AT_MOST),
                                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
                        int targetWidth = Math.max(1, text.getMeasuredWidth());
                        int targetHeight = Math.max(1, text.getMeasuredHeight());
                        log("overlay next start", "len=" + next.text.length()
                                + " remaining=" + QUEUE.size()
                                + " target=" + targetWidth + "x" + targetHeight
                                + " beforeText=" + viewInfo(text));
                        generation++;
                        final int nextGeneration = generation;
                        animateOverlayToNext(container, text, targetWidth, targetHeight,
                                nextGeneration, next.duration);
                        return;
                    }
                    container.animate().cancel();
                    if (overlayRiseFromBottom) {
                        View parent = container.getParent() instanceof View
                                ? (View) container.getParent() : null;
                        int paddingBottom = parent != null ? parent.getPaddingBottom() : 0;
                        int hiddenOffset = container.getHeight()
                                + paddingBottom + dp(activity, 8);
                        log("overlay hide down", "offset=" + hiddenOffset
                                + " container=" + viewInfo(container));
                        container.animate()
                                .translationY(hiddenOffset)
                                .alpha(1f)
                                .scaleX(1f)
                                .scaleY(1f)
                                .setDuration(HIDE_DURATION_MS)
                                .setInterpolator(new AccelerateInterpolator())
                                .withEndAction(() -> {
                                    if (myGeneration == generation) {
                                        log("overlay hide end", "container="
                                                + viewInfo(container)
                                                + " queue=" + QUEUE.size());
                                        dismissImmediate();
                                        maybeStartQueued(activity);
                                    }
                                })
                                .start();
                    } else {
                        container.animate()
                                .alpha(0f)
                                .translationY(dp(activity, 14))
                                .scaleX(0.96f)
                                .scaleY(0.96f)
                                .setDuration(HIDE_DURATION_MS)
                                .setInterpolator(new AccelerateInterpolator())
                                .withEndAction(() -> {
                                    if (myGeneration == generation) {
                                        log("overlay hide end", "container="
                                                + viewInfo(container)
                                                + " queue=" + QUEUE.size());
                                        dismissImmediate();
                                        maybeStartQueued(activity);
                                    }
                                })
                                .start();
                    }
                })
                .start();
    }

    private static void cancelSizeAnimatorOnly() {
        if (sizeAnimator != null) {
            sizeAnimator.cancel();
            sizeAnimator = null;
        }
    }

    private static void cancelHideAndAnimators() {
        cancelHideRunnable();
        cancelSizeAnimatorOnly();
        if (pillText != null) pillText.animate().cancel();
        if (pillContainer != null) pillContainer.animate().cancel();
        if (reusedPillText != null) reusedPillText.animate().cancel();
        if (reusedPill != null) reusedPill.animate().cancel();
    }

    private static void cancelHideRunnable() {
        if (hideRunnable != null) {
            MAIN.removeCallbacks(hideRunnable);
            hideRunnable = null;
        }
    }

    private static void dismissImmediate() {
        log("dismiss", "mode=" + (reusedPill != null ? "reused"
                : pillDialog != null ? "overlay" : "none")
                + " queue=" + QUEUE.size()
                + " reused=" + viewInfo(reusedPill)
                + " overlay=" + viewInfo(pillContainer));
        generation++;
        cancelHideAndAnimators();
        foregroundPreludeActive = false;
        foregroundPreludeActivity = null;
        restoreReusedPillImmediate();
        restoreForegroundHiddenPill(true);
        Dialog dialog = pillDialog;
        clearOverlayState();
        currentMessage = "";
        hiding = false;
        if (dialog != null) {
            try {
                if (dialog.isShowing()) dialog.dismiss();
            } catch (Exception ignored) {
                // The owning activity may already be gone.
            }
        }
    }

    private static void clearOverlayState() {
        pillDialog = null;
        overlayRiseFromBottom = false;
        pillActivity = null;
        pillContainer = null;
        pillText = null;
    }

    private static int maxPillWidth(Activity activity) {
        int width = activity.getResources().getDisplayMetrics().widthPixels;
        return Math.max(dp(activity, 180), width - dp(activity, 40));
    }

    private static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
