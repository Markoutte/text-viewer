package com.markoutte.textviewer;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Typeface;
import android.os.Build;
import android.os.SystemClock;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsAnimation;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONObject;

import java.util.List;
import java.util.Locale;

/** Floating TODO pill toolbar with search, filter/sort menus and IME tracking. */
final class TodoPillController {

    interface Host {
        ObservableWebView webView();
        boolean isTodoDocument();
        boolean isPreviewActive();
        boolean isLoading();
        boolean isEditable();
        boolean isSubpageOpen();
        boolean isSearchPillOpen();
        boolean isFontSettingsPillOpen();
        boolean isDisplaySettingsPillOpen();
        int imeBottomInset();
        int systemBarBottomInset();
        View screenRoot();
        int dp(int value);
        int color(int resourceId);
    }

    private interface OptionListener {
        void onSelected(String value);
    }

    private final Activity activity;
    private final Host host;
    private View overlay;
    private LinearLayout pill;
    private ImageButton filterButton;
    private ImageButton sortButton;
    private ImageButton addButton;
    private ImageButton searchButton;
    private EditText searchInput;
    private boolean searchActive;
    private boolean searchUpdating;
    private ValueAnimator widthAnimator;
    private WindowInsetsAnimation.Callback imeCallback;
    private ValueAnimator imeFallbackAnimator;
    private int imeBaselineHeight;
    private float imeAnimatedHeight;
    private float imeTargetHeight;
    private boolean imeTracking;
    private boolean imeGotProgress;
    private long imeAnimStartMs;
    private long widthAnimStartMs;
    private int imeSamples;
    private int widthSamples;
    private final Runnable imeStopRunnable = () -> {
        if (!searchActive) finishImeTracking();
    };
    private int collapsedWidth;
    private boolean hiddenForNotification;
    private String filter = "open";
    private String sort = "file";
    private String query = "";

    TodoPillController(Activity activity, Host host) {
        this.activity = activity;
        this.host = host;
    }

    void attach() {
        overlay = activity.findViewById(R.id.viewer_todo_pill_overlay);
        if (overlay != null) {
            overlay.addOnLayoutChangeListener((v, left, top, right, bottom,
                    oldLeft, oldTop, oldRight, oldBottom) -> {
                if ((right - left) != (oldRight - oldLeft)
                        || (bottom - top) != (oldBottom - oldTop)) {
                    onRootLayoutChanged();
                }
            });
        }
        pill = activity.findViewById(R.id.viewer_todo_pill);
        filterButton = activity.findViewById(R.id.viewer_todo_pill_filter);
        sortButton = activity.findViewById(R.id.viewer_todo_pill_sort);
        addButton = activity.findViewById(R.id.viewer_todo_pill_add);
        searchButton = activity.findViewById(R.id.viewer_todo_pill_search);
        searchInput = activity.findViewById(R.id.viewer_todo_pill_search_input);
        if (filterButton != null) {
            filterButton.setOnClickListener(v -> showFilterMenu());
        }
        if (sortButton != null) {
            sortButton.setOnClickListener(v -> showSortMenu());
        }
        if (addButton != null) {
            addButton.setOnClickListener(v -> {
                ObservableWebView view = host.webView();
                if (view != null) {
                    view.evaluateJavascript(
                            "window.todoOpenComposer && window.todoOpenComposer()", null);
                }
            });
        }
        if (searchButton != null) {
            searchButton.setOnClickListener(v -> {
                if (searchActive) closeSearch();
                else openSearch();
            });
        }
        if (searchInput != null) {
            searchInput.addTextChangedListener(new TextWatcher() {
                @Override
                public void beforeTextChanged(CharSequence s, int start, int count, int after) {
                }

                @Override
                public void onTextChanged(CharSequence s, int start, int before, int count) {
                }

                @Override
                public void afterTextChanged(Editable s) {
                    if (searchUpdating) return;
                    query = s == null ? "" : s.toString().trim();
                    ObservableWebView view = host.webView();
                    if (view != null) {
                        view.evaluateJavascript("window.todoSetSearch && "
                                + "window.todoSetSearch("
                                + JSONObject.quote(query) + ")", null);
                    }
                }
            });
        }
    }

    boolean isSearchActive() {
        return searchActive;
    }

    boolean isImeTracking() {
        return imeTracking;
    }

    private void showOptionsDialog(int titleRes, final String[] values,
                                   String[] labels, int[] icons, String current,
                                   final OptionListener listener) {
        LinearLayout list = new LinearLayout(activity);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(host.dp(8), host.dp(6), host.dp(8), host.dp(8));
        int ripple = 0;
        android.util.TypedValue rippleValue = new android.util.TypedValue();
        if (activity.getTheme().resolveAttribute(android.R.attr.selectableItemBackground,
                rippleValue, true)) {
            ripple = rippleValue.resourceId;
        }
        final AlertDialog[] dialogHolder = new AlertDialog[1];
        for (int i = 0; i < values.length; i++) {
            final String value = values[i];
            boolean selected = value.equals(current);
            LinearLayout row = new LinearLayout(activity);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setMinimumHeight(host.dp(48));
            row.setPadding(host.dp(12), host.dp(8), host.dp(12), host.dp(8));
            if (ripple != 0) row.setBackgroundResource(ripple);

            ImageView icon = new ImageView(activity);
            icon.setImageResource(icons[i]);
            icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
            icon.setColorFilter(host.color(selected ? R.color.accent : R.color.text_secondary));
            row.addView(icon, new LinearLayout.LayoutParams(host.dp(22), host.dp(22)));

            TextView label = new TextView(activity);
            label.setText(labels[i]);
            label.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 15f);
            label.setTextColor(host.color(selected ? R.color.accent : R.color.text_primary));
            label.setTypeface(Typeface.create(selected
                    ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
            LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            labelParams.leftMargin = host.dp(14);
            row.addView(label, labelParams);

            row.setOnClickListener(v -> {
                if (dialogHolder[0] != null) dialogHolder[0].dismiss();
                if (listener != null) listener.onSelected(value);
            });
            list.addView(row, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        ScrollView scroll = new ScrollView(activity);
        scroll.addView(list);
        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle(titleRes)
                .setView(scroll)
                .create();
        dialogHolder[0] = dialog;
        dialog.show();
    }

    private void showFilterMenu() {
        final String[] values = {"open", "all", "today", "done"};
        int[] labels = {R.string.todo_filter_open, R.string.todo_filter_all,
                R.string.todo_filter_today, R.string.todo_filter_done};
        int[] icons = {R.drawable.ic_circle_outline, R.drawable.ic_format_bullet_list,
                R.drawable.ic_reminder, R.drawable.ic_canvas_done};
        String[] labelStrings = new String[labels.length];
        for (int i = 0; i < labels.length; i++) {
            labelStrings[i] = activity.getString(labels[i]);
        }
        showOptionsDialog(R.string.todo_pill_filter, values, labelStrings, icons,
                filter, selected -> {
                    filter = selected;
                    ObservableWebView view = host.webView();
                    if (view != null) {
                        view.evaluateJavascript(
                                "window.todoSetFilter && window.todoSetFilter("
                                        + JSONObject.quote(filter) + ")", null);
                    }
                    AppLog.log("TODO", "pill filter=" + filter);
                });
    }

    private void showSortMenu() {
        final String[] values = {"file", "priority", "due", "newest", "oldest", "alpha"};
        int[] labels = {R.string.todo_sort_file, R.string.todo_sort_priority,
                R.string.todo_sort_due, R.string.todo_sort_newest,
                R.string.todo_sort_oldest, R.string.todo_sort_alpha};
        int[] icons = {R.drawable.ic_format_bullet_list, R.drawable.ic_flag,
                R.drawable.ic_calendar, R.drawable.ic_chevron_down,
                R.drawable.ic_chevron_up, R.drawable.ic_sort_alpha};
        String[] labelStrings = new String[labels.length];
        for (int i = 0; i < labels.length; i++) {
            labelStrings[i] = activity.getString(labels[i]);
        }
        showOptionsDialog(R.string.todo_pill_sort, values, labelStrings, icons,
                sort, selected -> {
                    sort = selected;
                    ObservableWebView view = host.webView();
                    if (view != null) {
                        view.evaluateJavascript(
                                "window.todoSetSort && window.todoSetSort("
                                        + JSONObject.quote(sort) + ")", null);
                    }
                    AppLog.log("TODO", "pill sort=" + sort);
                });
    }

    void applyStateToWeb() {
        ObservableWebView view = host.webView();
        if (view == null) return;
        view.evaluateJavascript(
                "window.todoSetFilter && window.todoSetFilter("
                        + JSONObject.quote(filter) + ");"
                        + "window.todoSetSort && window.todoSetSort("
                        + JSONObject.quote(sort) + ");"
                        + "window.todoSetSearch && window.todoSetSearch("
                        + JSONObject.quote(query) + ");", null);
    }

    private float layoutIme() {
        return Math.max(0f, host.imeBottomInset() - host.systemBarBottomInset());
    }

    private void applyImeTranslation() {
        if (pill == null || !imeTracking) return;
        pill.setTranslationY(layoutIme() - imeAnimatedHeight);
    }

    private void cancelImeFallback() {
        ValueAnimator animator = imeFallbackAnimator;
        imeFallbackAnimator = null;
        if (animator != null) animator.cancel();
    }

    private void startImeFallback(final float target) {
        cancelImeFallback();
        final float from = imeAnimatedHeight;
        AppLog.log("TODO", "search ime fallback start from=" + Math.round(from)
                + " to=" + Math.round(target)
                + " active=" + searchActive
                + " rootH=" + (host.screenRoot() != null ? host.screenRoot().getHeight() : 0)
                + " baseline=" + imeBaselineHeight);
        if (Math.abs(target - from) < 1f) {
            imeAnimatedHeight = target;
            applyImeTranslation();
            if (!searchActive) finishImeTracking();
            return;
        }
        // Compensate the layout resize in the very same frame before the first
        // animator tick, otherwise the pill flashes at the new position.
        applyImeTranslation();
        final ValueAnimator animator = ValueAnimator.ofFloat(from, target);
        animator.setDuration(260L);
        animator.setInterpolator(
                new android.view.animation.PathInterpolator(0.2f, 0.2f, 0f, 1f));
        animator.addUpdateListener(a -> {
            if (imeFallbackAnimator != a) return;
            imeAnimatedHeight = (Float) a.getAnimatedValue();
            applyImeTranslation();
        });
        animator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                if (imeFallbackAnimator != animation) return;
                imeFallbackAnimator = null;
                imeAnimatedHeight = target;
                applyImeTranslation();
                AppLog.log("TODO", "search ime fallback end animated="
                        + Math.round(imeAnimatedHeight)
                        + " trans=" + Math.round(pill != null
                        ? pill.getTranslationY() : 0f));
                if (!searchActive) finishImeTracking();
            }
        });
        imeFallbackAnimator = animator;
        animator.start();
    }

    void onRootLayoutChanged() {
        View root = host.screenRoot();
        if (!imeTracking || root == null) return;
        float layoutIme = layoutIme();
        AppLog.log("TODO", "search layout rootH=" + root.getHeight()
                + " layoutIme=" + Math.round(layoutIme)
                + " animated=" + Math.round(imeAnimatedHeight)
                + " trans=" + Math.round(pill != null
                ? pill.getTranslationY() : 0f)
                + " active=" + searchActive
                + " progress=" + imeGotProgress);
        if (searchActive) {
            if (layoutIme <= 2f && imeAnimatedHeight > host.dp(80)) {
                // Back (or another keyboard dismiss) hid the IME while the
                // search field was still open: cancel the search together
                // with the keyboard.
                AppLog.log("TODO", "search ime hidden while active, close"
                        + " animated=" + Math.round(imeAnimatedHeight));
                closeSearch();
                if (imeTracking) {
                    if (!imeGotProgress) {
                        startImeFallback(0f);
                    } else {
                        applyImeTranslation();
                    }
                }
                return;
            }
            if (imeGotProgress) {
                if (layoutIme >= imeAnimatedHeight - 0.5f) {
                    imeAnimatedHeight = layoutIme;
                    imeTargetHeight = Math.max(imeTargetHeight, layoutIme);
                }
                applyImeTranslation();
            } else if (Math.abs(layoutIme - imeAnimatedHeight) > 1f) {
                // Keyboard shown, hidden or resized while search stays active.
                startImeFallback(layoutIme);
            } else {
                applyImeTranslation();
            }
        } else if (!imeGotProgress && imeAnimatedHeight > 1f
                && layoutIme < imeAnimatedHeight - 1f) {
            startImeFallback(0f);
        } else {
            applyImeTranslation();
        }
    }

    private void finishImeTracking() {
        View root = host.screenRoot();
        if (imeTracking) {
            AppLog.log("TODO", "search ime tracking finish animated="
                    + Math.round(imeAnimatedHeight)
                    + " trans=" + Math.round(pill != null
                    ? pill.getTranslationY() : 0f)
                    + " rootH=" + (root != null ? root.getHeight() : 0));
        }
        cancelImeFallback();
        imeTracking = false;
        imeGotProgress = false;
        imeAnimatedHeight = 0f;
        imeTargetHeight = 0f;
        imeBaselineHeight = 0;
        if (pill != null) {
            pill.removeCallbacks(imeStopRunnable);
            pill.setTranslationY(0f);
        }
        if (root != null) {
            root.setWindowInsetsAnimationCallback(null);
        }
    }

    private void startImeTracking() {
        View root = host.screenRoot();
        if (root == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return;
        finishImeTracking();
        imeBaselineHeight = root.getHeight();
        imeAnimStartMs = SystemClock.uptimeMillis();
        imeSamples = 0;
        AppLog.log("TODO", "search ime tracking start rootH=" + imeBaselineHeight
                + " overlayW=" + (overlay != null
                ? overlay.getWidth() : 0)
                + " pillW=" + (pill != null ? pill.getWidth() : 0));
        imeAnimatedHeight = 0f;
        imeTargetHeight = 0f;
        imeTracking = true;
        imeGotProgress = false;
        if (imeCallback == null) {
            imeCallback = new WindowInsetsAnimation.Callback(
                    WindowInsetsAnimation.Callback.DISPATCH_MODE_CONTINUE_ON_SUBTREE) {
                @Override
                public WindowInsetsAnimation.Bounds onStart(
                        WindowInsetsAnimation animation, WindowInsetsAnimation.Bounds bounds) {
                    if (imeTracking
                            && (animation.getTypeMask() & WindowInsets.Type.ime()) != 0) {
                        imeAnimStartMs = SystemClock.uptimeMillis();
                        imeSamples = 0;
                        AppLog.log("TODO", "search ime anim start duration="
                                + animation.getDurationMillis() + "ms"
                                + " rootH=" + (host.screenRoot() != null
                                ? host.screenRoot().getHeight() : 0)
                                + " layoutIme=" + Math.round(layoutIme())
                                + " animated=" + Math.round(imeAnimatedHeight)
                                + " trans=" + Math.round(pill != null
                                ? pill.getTranslationY() : 0f)
                                + " frac=" + String.format(Locale.US, "%.3f",
                                animation.getFraction())
                                + " interp=" + String.format(Locale.US, "%.3f",
                                animation.getInterpolatedFraction()));
                    }
                    return bounds;
                }

                @Override
                public WindowInsets onProgress(WindowInsets insets,
                                               List<WindowInsetsAnimation> runningAnimations) {
                    if (!imeTracking) return insets;
                    WindowInsetsAnimation imeAnim = null;
                    for (WindowInsetsAnimation animation : runningAnimations) {
                        if ((animation.getTypeMask() & WindowInsets.Type.ime()) != 0) {
                            imeAnim = animation;
                            break;
                        }
                    }
                    if (imeAnim != null) {
                        imeGotProgress = true;
                        cancelImeFallback();
                        imeAnimatedHeight = insets.getInsets(
                                WindowInsets.Type.ime()).bottom;
                        imeTargetHeight = Math.max(imeTargetHeight,
                                imeAnimatedHeight);
                        applyImeTranslation();
                        if (imeSamples < 100) {
                            long elapsed = Math.max(0L,
                                    SystemClock.uptimeMillis() - imeAnimStartMs);
                            AppLog.log("TODO", "search ime progress t=" + elapsed + "ms"
                                    + " frac=" + String.format(Locale.US, "%.3f",
                                    imeAnim.getFraction())
                                    + " interp=" + String.format(Locale.US, "%.3f",
                                    imeAnim.getInterpolatedFraction())
                                    + " ime=" + Math.round(imeAnimatedHeight)
                                    + " layoutIme=" + Math.round(layoutIme())
                                    + " trans=" + Math.round(pill != null
                                    ? pill.getTranslationY() : 0f)
                                    + " rootH=" + (host.screenRoot() != null
                                    ? host.screenRoot().getHeight() : 0));
                        }
                        imeSamples++;
                    }
                    return insets;
                }

                @Override
                public void onEnd(WindowInsetsAnimation animation) {
                    if ((animation.getTypeMask() & WindowInsets.Type.ime()) == 0) return;
                    if (!imeTracking) return;
                    long elapsed = Math.max(0L,
                            SystemClock.uptimeMillis() - imeAnimStartMs);
                    AppLog.log("TODO", "search ime anim end t=" + elapsed + "ms"
                            + " samples=" + imeSamples
                            + " active=" + searchActive
                            + " ime=" + Math.round(imeAnimatedHeight)
                            + " layoutIme=" + Math.round(layoutIme())
                            + " trans=" + Math.round(pill != null
                            ? pill.getTranslationY() : 0f)
                            + " rootH=" + (host.screenRoot() != null
                            ? host.screenRoot().getHeight() : 0));
                    if (!searchActive) {
                        imeAnimatedHeight = 0f;
                        applyImeTranslation();
                        finishImeTracking();
                    } else {
                        applyImeTranslation();
                    }
                }
            };
        }
        root.setWindowInsetsAnimationCallback(imeCallback);
        if (pill != null) pill.setTranslationY(0f);
    }

    private void cancelWidthAnimation() {
        ValueAnimator animator = widthAnimator;
        widthAnimator = null;
        if (animator != null) {
            AppLog.log("TODO", "search width anim cancel w="
                    + (pill != null ? pill.getWidth() : 0));
            animator.cancel();
        }
    }

    private void animateWidth(int from, int to, final boolean opening,
                              final Runnable endAction) {
        if (pill == null) return;
        cancelWidthAnimation();
        FrameLayout.LayoutParams params =
                (FrameLayout.LayoutParams) pill.getLayoutParams();
        params.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        params.leftMargin = 0;
        params.rightMargin = 0;
        params.width = from;
        pill.setLayoutParams(params);
        widthAnimStartMs = SystemClock.uptimeMillis();
        widthSamples = 0;
        AppLog.log("TODO", "search width anim start open=" + opening
                + " from=" + from + " to=" + to
                + " rootH=" + (host.screenRoot() != null ? host.screenRoot().getHeight() : 0)
                + " trans=" + Math.round(pill.getTranslationY()));
        if (from == to) {
            params.width = opening ? to : ViewGroup.LayoutParams.WRAP_CONTENT;
            pill.setLayoutParams(params);
            AppLog.log("TODO", "search width anim immediate width=" + to);
            if (endAction != null) endAction.run();
            return;
        }
        final ValueAnimator animator = ValueAnimator.ofInt(from, to);
        animator.setDuration(300L);
        animator.setInterpolator(
                new android.view.animation.PathInterpolator(0.2f, 0.2f, 0f, 1f));
        animator.addUpdateListener(animation -> {
            if (widthAnimator != animation) return;
            int value = (Integer) animation.getAnimatedValue();
            FrameLayout.LayoutParams lp =
                    (FrameLayout.LayoutParams) pill.getLayoutParams();
            lp.width = value;
            pill.setLayoutParams(lp);
            float fraction = to == from ? 1f
                    : Math.max(0f, Math.min(1f,
                    (value - from) / (float) (to - from)));
            if (widthSamples < 100) {
                long elapsed = Math.max(0L,
                        SystemClock.uptimeMillis() - widthAnimStartMs);
                AppLog.log("TODO", "search width anim t=" + elapsed + "ms"
                        + " w=" + value + " frac="
                        + String.format(Locale.US, "%.3f", fraction)
                        + " trans=" + Math.round(pill.getTranslationY())
                        + " rootH=" + (host.screenRoot() != null
                        ? host.screenRoot().getHeight() : 0));
            }
            widthSamples++;
            if (!opening) {
                if (searchInput != null) {
                    searchInput.setAlpha(1f - fraction);
                    searchInput.setTranslationX(host.dp(16) * fraction);
                }
                if (filterButton != null) filterButton.setAlpha(fraction);
                if (sortButton != null) sortButton.setAlpha(fraction);
                if (addButton != null) addButton.setAlpha(fraction);
            }
        });
        animator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                if (widthAnimator != animator) return;
                widthAnimator = null;
                FrameLayout.LayoutParams lp =
                        (FrameLayout.LayoutParams) pill.getLayoutParams();
                lp.width = opening ? to : ViewGroup.LayoutParams.WRAP_CONTENT;
                pill.setLayoutParams(lp);
                long elapsed = Math.max(0L,
                        SystemClock.uptimeMillis() - widthAnimStartMs);
                AppLog.log("TODO", "search width anim end open=" + opening
                        + " t=" + elapsed + "ms w=" + pill.getWidth()
                        + " samples=" + widthSamples
                        + " trans=" + Math.round(pill.getTranslationY())
                        + " rootH=" + (host.screenRoot() != null
                        ? host.screenRoot().getHeight() : 0));
                if (endAction != null) endAction.run();
            }
        });
        widthAnimator = animator;
        animator.start();
    }

    private int targetWidth() {
        int overlayWidth = overlay != null ? overlay.getWidth() : 0;
        if (overlayWidth <= 0) {
            overlayWidth = WindowSize.width(activity);
        }
        return Math.max(host.dp(160), overlayWidth - host.dp(16));
    }

    private void openSearch() {
        if (searchActive || pill == null || searchInput == null) return;
        searchActive = true;
        int currentWidth = pill.getWidth() > 0 ? pill.getWidth()
                : pill.getMeasuredWidth();
        if (currentWidth <= 0) currentWidth = host.dp(168);
        collapsedWidth = currentWidth;
        if (filterButton != null) filterButton.setVisibility(View.GONE);
        if (sortButton != null) sortButton.setVisibility(View.GONE);
        if (addButton != null) addButton.setVisibility(View.GONE);
        searchUpdating = true;
        searchInput.setText(query);
        searchInput.setSelection(searchInput.length());
        searchUpdating = false;
        searchInput.setVisibility(View.VISIBLE);
        searchInput.setAlpha(1f);
        searchInput.setTranslationX(0f);
        if (searchButton != null) {
            searchButton.setImageResource(R.drawable.ic_close);
            searchButton.setContentDescription(activity.getString(R.string.search_close));
            searchButton.setPadding(host.dp(12), host.dp(12), host.dp(12), host.dp(12));
        }
        final int target = targetWidth();
        AppLog.log("TODO", "search open currentW=" + currentWidth
                + " targetW=" + target
                + " rootH=" + (host.screenRoot() != null ? host.screenRoot().getHeight() : 0)
                + " overlayW=" + (overlay != null
                ? overlay.getWidth() : 0)
                + " collapsedW=" + collapsedWidth);
        startImeTracking();
        animateWidth(currentWidth, target, true, null);
        boolean focused = searchInput.requestFocus();
        InputMethodManager imm = (InputMethodManager) activity.getSystemService(
                Activity.INPUT_METHOD_SERVICE);
        boolean shown = imm != null
                && imm.showSoftInput(searchInput,
                InputMethodManager.SHOW_IMPLICIT);
        AppLog.log("TODO", "search open keyboard request focused=" + focused
                + " requested=" + shown);
    }

    void closeSearch() {
        if (!searchActive) return;
        searchActive = false;
        AppLog.log("TODO", "search close w=" + (pill != null
                ? pill.getWidth() : 0)
                + " rootH=" + (host.screenRoot() != null ? host.screenRoot().getHeight() : 0)
                + " ime=" + Math.round(imeAnimatedHeight)
                + " trans=" + Math.round(pill != null
                ? pill.getTranslationY() : 0f));
        cancelWidthAnimation();
        if (searchInput != null) {
            searchUpdating = true;
            searchInput.setText("");
            searchUpdating = false;
            InputMethodManager imm = (InputMethodManager) activity.getSystemService(
                    Activity.INPUT_METHOD_SERVICE);
            if (imm != null) {
                imm.hideSoftInputFromWindow(searchInput.getWindowToken(), 0);
            }
            AppLog.log("TODO", "search close keyboard hide requested");
            searchInput.clearFocus();
            searchInput.setAlpha(1f);
            searchInput.setTranslationX(0f);
        }
        ObservableWebView view = host.webView();
        if (!query.isEmpty()) {
            query = "";
            if (view != null) {
                view.evaluateJavascript(
                        "window.todoSetSearch && window.todoSetSearch('')", null);
            }
        }
        if (pill != null) {
            if (filterButton != null) {
                filterButton.setVisibility(View.VISIBLE);
                filterButton.setAlpha(0f);
            }
            if (sortButton != null) {
                sortButton.setVisibility(View.VISIBLE);
                sortButton.setAlpha(0f);
            }
            if (addButton != null) {
                addButton.setVisibility(host.isEditable()
                        ? View.VISIBLE : View.GONE);
                addButton.setAlpha(0f);
            }
            if (searchButton != null) {
                searchButton.setImageResource(R.drawable.ic_search);
                searchButton.setContentDescription(
                        activity.getString(R.string.todo_pill_search_hint));
                searchButton.setPadding(host.dp(12), host.dp(12), host.dp(12), host.dp(12));
            }
            int currentWidth = pill.getWidth() > 0 ? pill.getWidth()
                    : pill.getMeasuredWidth();
            int target = collapsedWidth > 0
                    ? collapsedWidth : host.dp(168);
            animateWidth(currentWidth, target, false, () -> {
                if (searchInput != null) {
                    searchInput.setVisibility(View.GONE);
                    searchInput.setAlpha(1f);
                    searchInput.setTranslationX(0f);
                }
                if (filterButton != null) filterButton.setAlpha(1f);
                if (sortButton != null) sortButton.setAlpha(1f);
                if (addButton != null) addButton.setAlpha(1f);
            });
            pill.removeCallbacks(imeStopRunnable);
            pill.postDelayed(imeStopRunnable, 450L);
        }
    }

    void updateVisibility() {
        if (overlay == null) return;
        if (PillNotifications.isNotificationVisible()) {
            if (PillNotifications.isPillOwnedByNotification(pill)) return;
            if (overlay.getVisibility() == View.VISIBLE) {
                hiddenForNotification = true;
                if (pill != null) {
                    pill.animate().cancel();
                    pill.setVisibility(View.INVISIBLE);
                }
            }
            overlay.setVisibility(View.GONE);
            return;
        }
        ObservableWebView view = host.webView();
        boolean show = host.isTodoDocument() && host.isPreviewActive() && view != null
                && view.getVisibility() == View.VISIBLE && !host.isSubpageOpen()
                && !host.isLoading() && !host.isSearchPillOpen()
                && !host.isFontSettingsPillOpen()
                && !host.isDisplaySettingsPillOpen();
        if (!show) {
            hiddenForNotification = false;
            if (pill != null) {
                pill.animate().cancel();
                pill.setVisibility(View.VISIBLE);
            }
            overlay.setVisibility(View.GONE);
            if (searchActive) closeSearch();
            return;
        }
        overlay.setVisibility(View.VISIBLE);
        if (hiddenForNotification) {
            hiddenForNotification = false;
            PillNotifications.showActionPillSmoothly(pill);
        } else if (pill != null && pill.getVisibility() != View.VISIBLE) {
            PillNotifications.showActionPillSmoothly(pill);
        }
        if (searchActive) {
            if (filterButton != null) filterButton.setVisibility(View.GONE);
            if (sortButton != null) sortButton.setVisibility(View.GONE);
            if (addButton != null) addButton.setVisibility(View.GONE);
            if (searchInput != null) {
                searchInput.setVisibility(View.VISIBLE);
            }
            if (searchButton != null) {
                searchButton.setImageResource(R.drawable.ic_close);
                searchButton.setContentDescription(activity.getString(R.string.search_close));
            }
        } else {
            if (filterButton != null) {
                filterButton.setVisibility(View.VISIBLE);
            }
            if (sortButton != null) {
                sortButton.setVisibility(View.VISIBLE);
            }
            if (addButton != null) {
                addButton.setVisibility(host.isEditable()
                        ? View.VISIBLE : View.GONE);
            }
            if (searchInput != null) {
                searchInput.setVisibility(View.GONE);
            }
            if (searchButton != null) {
                searchButton.setImageResource(R.drawable.ic_search);
                searchButton.setContentDescription(
                        activity.getString(R.string.todo_pill_search_hint));
            }
        }
    }

    boolean containsScreenPoint(float x, float y, int[] rootLocation) {
        if (pill == null || overlay == null || overlay.getVisibility() != View.VISIBLE) {
            return false;
        }
        int[] pillAt = new int[2];
        pill.getLocationOnScreen(pillAt);
        float left = pillAt[0] - rootLocation[0] + pill.getTranslationX();
        float top = pillAt[1] - rootLocation[1] + pill.getTranslationY();
        float right = left + pill.getWidth();
        float bottom = top + pill.getHeight();
        return x >= left && x <= right && y >= top && y <= bottom;
    }
}
