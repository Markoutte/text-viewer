package com.markoutte.textviewer;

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
import android.view.ViewTreeObserver;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.WeakHashMap;

/** Reusable pills used instead of system toast notifications. */
final class PillNotifications {

    static final int LENGTH_SHORT = 0;
    static final int LENGTH_LONG = 1;

    static final Handler MAIN = new Handler(Looper.getMainLooper());
    static final long OVERLAY_APPEAR_DURATION_MS = 280L;
    static final long CONTENT_OUT_DURATION_MS = 220L;
    static final long RESIZE_DURATION_MS = 280L;
    static final long CONTENT_IN_DURATION_MS = 340L;
    static final long HIDE_DURATION_MS = 240L;

    private static final int[] PILL_IDS = {
            R.id.rss_entry_pill,
            R.id.rss_feed_pill,
            R.id.all_comments_action_pill,
            R.id.viewer_todo_pill,
            R.id.viewer_bubble,
            R.id.recent_action_pill,
            R.id.notes_action_pill,
            R.id.comments_action_pill
    };

    static final class Message {
        final String text;
        final int duration;

        Message(String text, int duration) {
            this.text = text;
            this.duration = duration;
        }
    }

    private static final PillNotificationState STATE = new PillNotificationState();
    private static final PillNotificationAnimator ANIMATOR = new PillNotificationAnimator(STATE);
    private static final WeakHashMap<Activity, Runnable> ACTION_PILL_UPDATERS =
            new WeakHashMap<>();

    private PillNotifications() {
    }

    static void log(String stage, String details) {
        AppLog.log("PILL", "notify " + stage + (details == null || details.isEmpty()
                ? "" : " " + details));
    }

    static boolean isForegroundHiddenPill(View view) {
        return view != null && STATE.foregroundHiddenPill == view;
    }

    static boolean isNotificationVisible() {
        return hasActiveDisplay();
    }

    static boolean isPillOwnedByNotification(View view) {
        return view != null && (view == STATE.reusedPill
                || view == STATE.foregroundHiddenPill);
    }

    static void showActionPillSmoothly(View pill) {
        if (pill == null || pill.getVisibility() == View.VISIBLE) return;
        revealActionPill(pill);
    }

    static void revealActionPill(View pill) {
        if (pill == null) return;
        ANIMATOR.revealActionPill(pill);
    }

    static void registerActionPillUpdater(Activity activity, Runnable updater) {
        if (activity == null || updater == null) return;
        ACTION_PILL_UPDATERS.put(activity, updater);
        updater.run();
    }

    static void unregisterActionPillUpdater(Activity activity) {
        if (activity != null) ACTION_PILL_UPDATERS.remove(activity);
    }

    static void dispatchActionPillUpdaters() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            MAIN.post(PillNotifications::dispatchActionPillUpdaters);
            return;
        }
        for (Runnable updater : new ArrayList<>(ACTION_PILL_UPDATERS.values())) {
            if (updater == null) continue;
            try {
                updater.run();
            } catch (RuntimeException ignored) {
                // A screen may already be tearing down; visibility refresh is best effort.
            }
        }
    }

    static String viewInfo(View view) {
        if (view == null) return "null";
        int[] loc = new int[2];
        view.getLocationOnScreen(loc);
        return "pos=" + loc[0] + "," + loc[1]
                + " size=" + view.getWidth() + "x" + view.getHeight()
                + " y=" + Math.round(view.getY())
                + " ty=" + Math.round(view.getTranslationY())
                + " alpha=" + String.format(java.util.Locale.US, "%.2f", view.getAlpha());
    }

    static String paramsInfo(View view) {
        ViewGroup.LayoutParams params = view == null ? null : view.getLayoutParams();
        return params == null ? "null" : params.width + "x" + params.height;
    }

    static String fractionInfo(float fraction) {
        return String.format(java.util.Locale.US, "%.3f", fraction);
    }

    static String childrenInfo(ViewGroup group) {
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
        if (parentWidth <= 0) parentWidth = WindowSize.width(activity);
        if (parentHeight <= 0) parentHeight = WindowSize.height(activity);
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
        STATE.resumedActivity = activity;
        if (STATE.pendingMessage == null) return;
        final long expiresAt = STATE.pendingExpiresAt;
        final CharSequence message = STATE.pendingMessage;
        final int duration = STATE.pendingDuration;
        STATE.pendingMessage = null;
        STATE.pendingDuration = LENGTH_SHORT;
        STATE.pendingExpiresAt = 0L;
        STATE.queue.clear();
        if (SystemClock.uptimeMillis() > expiresAt) {
            dispatchActionPillUpdaters();
            return;
        }
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) {
            dispatchActionPillUpdaters();
            return;
        }
        MAIN.post(() -> {
            if (STATE.resumedActivity == activity && !activity.isFinishing() && !activity.isDestroyed()) {
                showOnActivity(activity, message.toString(), duration);
            }
            dispatchActionPillUpdaters();
        });
    }

    static void onActivityPaused(Activity activity) {
        if (STATE.layoutWaitActivity == activity) clearLayoutWait();
        if (STATE.resumedActivity == activity) STATE.resumedActivity = null;
        boolean activeHere = (STATE.reusedPillActivity == activity && STATE.reusedPill != null)
                || (STATE.pillActivity == activity && STATE.pillDialog != null)
                || (STATE.foregroundPreludeActive && STATE.foregroundPreludeActivity == activity);
        if (activeHere) {
            if (!STATE.hiding && STATE.currentMessage != null && !STATE.currentMessage.isEmpty()) {
                STATE.pendingMessage = STATE.currentMessage;
                STATE.pendingDuration = STATE.currentDuration;
                STATE.pendingExpiresAt = SystemClock.uptimeMillis() + 1500L;
            }
            dismissImmediate();
        }
        if (STATE.resumedActivity == null) STATE.queue.clear();
        dispatchActionPillUpdaters();
    }

    static void onActivityDestroyed(Activity activity) {
        if (STATE.layoutWaitActivity == activity) clearLayoutWait();
        if (STATE.resumedActivity == activity) STATE.resumedActivity = null;
        boolean activeHere = (STATE.reusedPillActivity == activity && STATE.reusedPill != null)
                || (STATE.pillActivity == activity && STATE.pillDialog != null)
                || (STATE.foregroundPreludeActive && STATE.foregroundPreludeActivity == activity);
        if (activeHere) dismissImmediate();
        if (STATE.resumedActivity == null) STATE.queue.clear();
        dispatchActionPillUpdaters();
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
        Activity activity = STATE.resumedActivity;
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) {
            activity = findActivity(context);
        }
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        if (STATE.resumedActivity != activity) {
            STATE.pendingMessage = text;
            STATE.pendingDuration = duration;
            STATE.pendingExpiresAt = SystemClock.uptimeMillis() + 1500L;
            log("pending request", "len=" + text.length() + " duration=" + duration);
            return;
        }
        STATE.pendingMessage = null;
        STATE.pendingDuration = LENGTH_SHORT;
        STATE.pendingExpiresAt = 0L;
        log("request", "len=" + text.length() + " duration=" + duration
                + " active=" + hasActiveDisplay() + " queue=" + STATE.queue.size()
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
        return STATE.reusedPill != null || STATE.pillDialog != null || STATE.foregroundPreludeActive;
    }

    private static Activity activeActivity() {
        if (STATE.reusedPill != null) return STATE.reusedPillActivity;
        if (STATE.pillDialog != null) return STATE.pillActivity;
        if (STATE.foregroundPreludeActive) return STATE.foregroundPreludeActivity;
        return null;
    }

    private static void showOnActivity(Activity activity, String message, int duration) {
        if (hasActiveDisplay() && activeActivity() != activity) {
            log("switch activity clear queue", "queue=" + STATE.queue.size());
            STATE.queue.clear();
            dismissImmediate();
        }
        STATE.queue.offer(new Message(message, duration));
        log("enqueue", "len=" + message.length() + " duration=" + duration
                + " queue=" + STATE.queue.size() + " active=" + hasActiveDisplay()
                + " activeMode=" + (STATE.reusedPill != null ? "reused" : STATE.pillDialog != null
                ? "overlay" : "none"));
        dispatchActionPillUpdaters();
        if (!hasActiveDisplay()) {
            startNextOnActivity(activity);
        }
    }

    static void maybeStartQueued(Activity activity) {
        log("maybe start queued", "queue=" + STATE.queue.size()
                + " active=" + hasActiveDisplay()
                + " activity=" + (activity == null ? "null"
                : activity.getClass().getSimpleName())
                + " resumed=" + (STATE.resumedActivity == activity));
        if (STATE.queue.isEmpty() || hasActiveDisplay()) return;
        if (activity == null || activity.isFinishing() || activity.isDestroyed()
                || STATE.resumedActivity != activity) {
            log("drop queued", "queue=" + STATE.queue.size());
            STATE.queue.clear();
            dispatchActionPillUpdaters();
            return;
        }
        startNextOnActivity(activity);
    }

    private static void startNextOnActivity(Activity activity) {
        if (hasActiveDisplay() || STATE.queue.isEmpty()) return;
        if (!isActivityLaidOut(activity)) {
            waitForActivityLayout(activity);
            return;
        }
        startNextOnActivityNow(activity);
    }

    private static boolean isActivityLaidOut(Activity activity) {
        if (activity == null || activity.getWindow() == null) return false;
        View decor = activity.getWindow().getDecorView();
        return decor != null && decor.isLaidOut()
                && decor.getWidth() > 0 && decor.getHeight() > 0;
    }

    private static void waitForActivityLayout(final Activity activity) {
        if (STATE.layoutWaitView != null) return;
        if (activity == null || activity.getWindow() == null) return;
        final View decor = activity.getWindow().getDecorView();
        if (decor == null) return;
        final ViewTreeObserver observer = decor.getViewTreeObserver();
        if (!observer.isAlive()) return;
        log("wait layout", "activity=" + activity.getClass().getSimpleName());
        final ViewTreeObserver.OnGlobalLayoutListener listener =
                new ViewTreeObserver.OnGlobalLayoutListener() {
                    @Override
                    public void onGlobalLayout() {
                        if (STATE.layoutWaitView != decor) return;
                        clearLayoutWait();
                        startNextOnActivity(activity);
                    }
                };
        STATE.layoutWaitView = decor;
        STATE.layoutWaitActivity = activity;
        STATE.layoutWaitListener = listener;
        observer.addOnGlobalLayoutListener(listener);
        STATE.layoutWaitTimeout = () -> {
            if (STATE.layoutWaitView != decor) return;
            clearLayoutWait();
            if (STATE.resumedActivity == activity && !activity.isFinishing()
                    && !activity.isDestroyed()) {
                startNextOnActivityNow(activity);
            }
        };
        MAIN.postDelayed(STATE.layoutWaitTimeout, 400L);
    }

    private static void clearLayoutWait() {
        View decor = STATE.layoutWaitView;
        ViewTreeObserver.OnGlobalLayoutListener listener = STATE.layoutWaitListener;
        Runnable timeout = STATE.layoutWaitTimeout;
        STATE.layoutWaitView = null;
        STATE.layoutWaitActivity = null;
        STATE.layoutWaitListener = null;
        STATE.layoutWaitTimeout = null;
        if (timeout != null) MAIN.removeCallbacks(timeout);
        if (decor != null && listener != null) {
            ViewTreeObserver observer = decor.getViewTreeObserver();
            if (observer.isAlive()) observer.removeOnGlobalLayoutListener(listener);
        }
    }

    private static void startNextOnActivityNow(Activity activity) {
        if (hasActiveDisplay() || STATE.queue.isEmpty()) return;
        if (activity instanceof NotesActivity) {
            ((NotesActivity) activity).onBeforePillNotification();
        } else if (activity instanceof MainActivity) {
            ((MainActivity) activity).onBeforePillNotification();
        }
        View reusable = findReusablePill(activity);
        if (reusable != null && !activity.hasWindowFocus()) {
            Message peeked = STATE.queue.peek();
            if (peeked == null) return;
            STATE.currentMessage = peeked.text;
            STATE.currentDuration = peeked.duration;
            STATE.hiding = false;
            log("start next", "len=" + peeked.text.length() + " duration="
                    + peeked.duration + " remaining=" + (STATE.queue.size() - 1)
                    + " mode=foreground-slide reusable=" + reusable.getId());
            ANIMATOR.beginForegroundPrelude(activity, reusable);
            dispatchActionPillUpdaters();
            return;
        }
        Message next = STATE.queue.poll();
        if (next == null) return;
        log("start next", "len=" + next.text.length() + " duration=" + next.duration
                + " remaining=" + STATE.queue.size()
                + " mode=" + (reusable instanceof LinearLayout ? "reused" : "overlay")
                + " reusable=" + (reusable == null ? "null" : reusable.getId()));
        if (reusable instanceof LinearLayout) {
            showInReusedPill(activity, (LinearLayout) reusable, next);
        } else {
            createAndShowOverlay(activity, next, false);
        }
        dispatchActionPillUpdaters();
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
        return !containsFocusedEditText(pill) && !containsVisibleEditText(pill);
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

    private static boolean containsVisibleEditText(View view) {
        if (view == null || view.getVisibility() != View.VISIBLE) return false;
        if (view instanceof EditText) return true;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                if (containsVisibleEditText(group.getChildAt(i))) return true;
            }
        }
        return false;
    }

    private static void showInReusedPill(Activity activity, LinearLayout pill, Message message) {
        ANIMATOR.cancelHideAndAnimators();
        STATE.generation++;
        final int myGeneration = STATE.generation;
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
        STATE.reusedPill = pill;
        STATE.reusedPillActivity = activity;
        dispatchActionPillUpdaters();
        STATE.reusedOriginalChildren = children;
        STATE.reusedOriginalHolder = holder;
        STATE.reusedOriginalWidth = restoredSize[0];
        STATE.reusedOriginalHeight = restoredSize[1];
        STATE.reusedOriginalParamWidth = params.width;
        STATE.reusedOriginalParamHeight = params.height;
        STATE.reusedOriginalClipChildren = pill.getClipChildren();
        STATE.reusedOriginalClipToPadding = pill.getClipToPadding();
        STATE.reusedOriginalTranslationY = pill.getTranslationY();
        log("reused capture", "pill=" + viewInfo(pill) + " restored="
                + restoredSize[0] + "x" + restoredSize[1] + " params="
                + params.width + "x" + params.height + " children=" + childCount
                + " textLen=" + message.text.length());

        TextView text = createReusedTextView(activity, message.text);
        text.setAlpha(0f);
        STATE.reusedPillText = text;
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
        STATE.reusedLayoutListener = layoutListener;
        pill.addOnLayoutChangeListener(layoutListener);
        params.width = oldWidth;
        params.height = oldHeight;
        pill.setLayoutParams(params);
        STATE.currentMessage = message.text;
        STATE.currentDuration = message.duration;
        STATE.hiding = false;

        int[] target = measureReusedPillTarget(activity, pill, text, oldWidth, oldHeight);
        log("reused target", "from=" + oldWidth + "x" + oldHeight
                + " target=" + target[0] + "x" + target[1]
                + " pill=" + viewInfo(pill) + " text=" + viewInfo(text)
                + " textMeasured=" + text.getMeasuredWidth()
                + "x" + text.getMeasuredHeight());
        ANIMATOR.animateReusedPillTo(text, oldWidth, oldHeight, target[0], target[1],
                myGeneration, message.duration, true, false);
    }

    static void finishReusedPillRestore(Activity activity) {
        restoreReusedPillImmediate();
        STATE.currentMessage = "";
        STATE.hiding = false;
        dispatchActionPillUpdaters();
        maybeStartQueued(activity);
    }

    static int[] measureReusedPillTarget(Activity activity, LinearLayout pill,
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
        int maxWidth = WindowSize.width(activity) - dp(activity, 24);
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
        text.setTextColor(activity.getColor(R.color.text_primary));
        text.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        text.setGravity(Gravity.CENTER);
        text.setMaxLines(4);
        text.setEllipsize(TextUtils.TruncateAt.END);
        text.setLineSpacing(0f, 1.15f);
        text.setPadding(dp(activity, 10), dp(activity, 2),
                dp(activity, 10), dp(activity, 2));
        return text;
    }

    static void restoreReusedPillImmediate() {
        LinearLayout pill = STATE.reusedPill;
        TextView text = STATE.reusedPillText;
        View[] children = STATE.reusedOriginalChildren;
        LinearLayout holder = STATE.reusedOriginalHolder;
        int paramWidth = STATE.reusedOriginalParamWidth;
        int paramHeight = STATE.reusedOriginalParamHeight;
        boolean clipChildren = STATE.reusedOriginalClipChildren;
        boolean clipToPadding = STATE.reusedOriginalClipToPadding;
        float originalTranslationY = STATE.reusedOriginalTranslationY;
        STATE.reusedPill = null;
        STATE.reusedPillActivity = null;
        STATE.reusedPillText = null;
        STATE.reusedOriginalChildren = null;
        STATE.reusedOriginalHolder = null;
        STATE.reusedOriginalWidth = 0;
        STATE.reusedOriginalHeight = 0;
        STATE.reusedOriginalParamWidth = 0;
        STATE.reusedOriginalParamHeight = 0;
        STATE.reusedOriginalTranslationY = 0f;
        View.OnLayoutChangeListener layoutListener = STATE.reusedLayoutListener;
        STATE.reusedLayoutListener = null;
        if (pill == null) return;
        log("restore reused", "pill=" + viewInfo(pill) + " params="
                + paramWidth + "x" + paramHeight + " children=" + childrenInfo(pill));
        ANIMATOR.cancelViewAnimations(pill, text);
        if (text != null && text.getParent() == pill) pill.removeView(text);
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

    static void createAndShowOverlay(final Activity activity, Message message,
                                              final boolean riseFromBottom) {
        ANIMATOR.cancelHideAndAnimators();
        STATE.generation++;
        final int myGeneration = STATE.generation;
        STATE.overlayRiseFromBottom = riseFromBottom;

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
            if (STATE.pillDialog == d) {
                clearOverlayState();
                ANIMATOR.restoreForegroundHiddenPill(false);
            }
        });

        STATE.pillDialog = dialog;
        STATE.pillActivity = activity;
        STATE.pillContainer = container;
        STATE.pillText = text;
        STATE.currentMessage = message.text;
        STATE.currentDuration = message.duration;
        STATE.hiding = false;
        dispatchActionPillUpdaters();
        dialog.show();
        if (window != null) {
            window.setLayout(WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT);
        }
        log("overlay create", "len=" + message.text.length()
                + " container=" + viewInfo(container) + " text=" + viewInfo(text));
        ANIMATOR.showOverlay(activity, root, container, text, myGeneration,
                riseFromBottom, message.duration);
    }

    private static TextView createOverlayTextView(Activity activity, String message) {
        TextView text = new TextView(activity);
        text.setText(message);
        text.setTextColor(activity.getColor(R.color.text_primary));
        text.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        text.setGravity(Gravity.CENTER);
        text.setMaxLines(4);
        text.setEllipsize(TextUtils.TruncateAt.END);
        text.setLineSpacing(0f, 1.15f);
        text.setPadding(dp(activity, 18), dp(activity, 10),
                dp(activity, 18), dp(activity, 10));
        return text;
    }

    static void dismissImmediate() {
        log("dismiss", "mode=" + (STATE.reusedPill != null ? "reused"
                : STATE.pillDialog != null ? "overlay" : "none")
                + " queue=" + STATE.queue.size()
                + " reused=" + viewInfo(STATE.reusedPill)
                + " overlay=" + viewInfo(STATE.pillContainer));
        STATE.generation++;
        clearLayoutWait();
        ANIMATOR.cancelHideAndAnimators();
        STATE.foregroundPreludeActive = false;
        STATE.foregroundPreludeActivity = null;
        restoreReusedPillImmediate();
        ANIMATOR.restoreForegroundHiddenPill(true);
        Dialog dialog = STATE.pillDialog;
        clearOverlayState();
        STATE.currentMessage = "";
        STATE.hiding = false;
        if (dialog != null) {
            try {
                if (dialog.isShowing()) dialog.dismiss();
            } catch (Exception ignored) {
                // The owning activity may already be gone.
            }
        }
        dispatchActionPillUpdaters();
    }

    private static void clearOverlayState() {
        STATE.pillDialog = null;
        STATE.overlayRiseFromBottom = false;
        STATE.pillActivity = null;
        STATE.pillContainer = null;
        STATE.pillText = null;
    }

    static int maxPillWidth(Activity activity) {
        int width = WindowSize.width(activity);
        return Math.max(dp(activity, 180), width - dp(activity, 40));
    }

    static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
