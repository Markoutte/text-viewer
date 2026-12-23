package com.markoutte.textviewer;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Build;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsAnimation;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.LinearLayout;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;

/** Native side of the TODO document: composer lifecycle, dialogs and IME back handling. */
final class TodoDocumentController {

    interface Host {
        ObservableWebView webView();
        boolean isTodoDocument();
        boolean isPreviewActive();
        boolean isDestroyed();
        int imeBottomInset();
        View screenRoot();
        int dp(int value);
        void cancelPendingToolbarTapToggle();
        boolean isPillImeTracking();
        void onTodoSubpageChanged();
    }

    private interface DatePickedListener {
        void onPicked(String date);
    }

    private final Activity activity;
    private final Host host;
    private boolean subpageOpen;
    private boolean composerOpen;
    private boolean backClosePending;
    private Runnable backCloseRunnable;
    private Runnable imeCloseRunnable;
    private boolean composerCloseAfterImeAnimation;
    private boolean composerCloseAnimationRequested;
    private WindowInsetsAnimation.Callback composerImeCallback;

    TodoDocumentController(Activity activity, Host host) {
        this.activity = activity;
        this.host = host;
    }

    boolean isSubpageOpen() {
        return subpageOpen;
    }

    boolean isComposerOpen() {
        return composerOpen;
    }

    void setSubpageOpen(boolean open) {
        subpageOpen = open;
        host.onTodoSubpageChanged();
    }

    void setComposerOpen(boolean open) {
        if (composerOpen == open) return;
        composerOpen = open;
        cancelPendingImeClose();
        if (open) {
            composerCloseAfterImeAnimation = false;
            composerCloseAnimationRequested = false;
            startComposerImeTracking();
        } else {
            cancelPendingBackClose();
            finishComposerImeTracking();
        }
        AppLog.log("TODO", "composer state open=" + open);
    }

    void resetForNewDocument() {
        subpageOpen = false;
        composerOpen = false;
        backClosePending = false;
        backCloseRunnable = null;
        imeCloseRunnable = null;
        composerCloseAfterImeAnimation = false;
        composerCloseAnimationRequested = false;
        composerImeCallback = null;
    }

    void clearPageFlags() {
        subpageOpen = false;
        composerOpen = false;
    }

    void focusInput() {
        host.cancelPendingToolbarTapToggle();
        if (host.isDestroyed() || activity.isFinishing() || host.webView() == null) return;
        AppLog.log("TODO", "composer native focus request");
        if (activity.getWindow() != null) {
            activity.getWindow().setSoftInputMode(
                    WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                            | WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        }
        Runnable attempt = () -> {
            ObservableWebView view = host.webView();
            if (host.isDestroyed() || activity.isFinishing() || view == null) return;
            AppLog.log("TODO", "composer native focus attempt focused="
                    + view.hasWindowFocus() + " h=" + view.getHeight());
            view.evaluateJavascript(
                    "window.todoFocusComposer && window.todoFocusComposer()", null);
            view.requestFocus();
            try {
                InputMethodManager imm = (InputMethodManager) activity.getSystemService(
                        Activity.INPUT_METHOD_SERVICE);
                if (imm != null) {
                    imm.showSoftInput(view, InputMethodManager.SHOW_IMPLICIT);
                }
            } catch (Exception ignored) {
                // Showing the keyboard is best effort.
            }
        };
        ObservableWebView view = host.webView();
        view.post(attempt);
        view.postDelayed(attempt, 140L);
    }

    void showCardMenu(final int line, boolean completed, final String dueDate) {
        host.cancelPendingToolbarTapToggle();
        if (host.isDestroyed() || activity.isFinishing()) return;
        List<IconMenu.Item> actions = new ArrayList<>();
        actions.add(new IconMenu.Item(activity.getString(R.string.edit), R.drawable.ic_edit,
                R.color.text_secondary,
                () -> sendCardMenuAction(line, "edit", null)));
        actions.add(new IconMenu.Item(
                activity.getString(completed ? R.string.todo_card_restore
                        : R.string.todo_card_complete),
                completed ? R.drawable.ic_undo : R.drawable.ic_canvas_done,
                R.color.accent,
                () -> sendCardMenuAction(line, "toggle", null)));
        actions.add(new IconMenu.Item(activity.getString(R.string.todo_card_move_day),
                R.drawable.ic_calendar, R.color.text_secondary,
                () -> showDateDialog(dueDate, date ->
                        sendCardMenuAction(line, "due", date))));
        actions.add(new IconMenu.Item(activity.getString(R.string.notes_delete),
                R.drawable.ic_delete, R.color.danger,
                () -> sendCardMenuAction(line, "delete", null)));
        IconMenu.showActions(activity, null, actions);
    }

    private void sendCardMenuAction(int line, String action, String value) {
        ObservableWebView view = host.webView();
        if (host.isDestroyed() || view == null) return;
        String valueJson = value == null ? "null" : JSONObject.quote(value);
        view.evaluateJavascript(
                "window.todoCardMenuAction && window.todoCardMenuAction("
                        + line + "," + JSONObject.quote(action) + ","
                        + valueJson + ")", null);
    }

    void showDatePicker(final String key, final String current) {
        host.cancelPendingToolbarTapToggle();
        showDateDialog(current, date -> sendDatePicked(key, date));
    }

    private void showDateDialog(final String current, final DatePickedListener listener) {
        if (host.isDestroyed() || activity.isFinishing() || host.webView() == null) return;
        Calendar now = Calendar.getInstance();
        int year = now.get(Calendar.YEAR);
        int month = now.get(Calendar.MONTH) + 1;
        int day = now.get(Calendar.DAY_OF_MONTH);
        if (current != null && current.matches("\\d{4}-\\d{2}-\\d{2}")) {
            try {
                year = Integer.parseInt(current.substring(0, 4));
                month = Integer.parseInt(current.substring(5, 7));
                day = Integer.parseInt(current.substring(8, 10));
            } catch (Exception ignored) {
                // Keep today's date.
            }
        }
        final DrumDateTimePicker picker = new DrumDateTimePicker(activity);
        picker.setDateOnly(true);
        picker.setDateTime(year, month, day, false, 0, 0);
        LinearLayout container = new LinearLayout(activity);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(host.dp(20), host.dp(16), host.dp(20), 0);
        container.addView(picker, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle(R.string.todo_pick_date)
                .setView(container)
                .setPositiveButton(android.R.string.ok, (d, which) -> {
                    String date = String.format(Locale.US, "%04d-%02d-%02d",
                            picker.getYear(), picker.getMonth(), picker.getDay());
                    if (listener != null) listener.onPicked(date);
                })
                .setNegativeButton(android.R.string.cancel, (d, which) -> {
                    if (listener != null) listener.onPicked(null);
                })
                .setNeutralButton(R.string.todo_clear_date, (d, which) -> {
                    if (listener != null) listener.onPicked("");
                })
                .create();
        try {
            InputMethodManager imm = (InputMethodManager) activity.getSystemService(
                    Activity.INPUT_METHOD_SERVICE);
            ObservableWebView view = host.webView();
            if (imm != null && view != null) {
                imm.hideSoftInputFromWindow(view.getWindowToken(), 0);
            }
        } catch (Exception ignored) {
            // The keyboard may already be hidden.
        }
        dialog.show();
    }

    private void sendDatePicked(String key, String date) {
        ObservableWebView view = host.webView();
        if (host.isDestroyed() || view == null) return;
        String keyJson = JSONObject.quote(key == null ? "" : key);
        String dateJson = date == null ? "null" : JSONObject.quote(date);
        view.evaluateJavascript("window.todoOnDatePicked && window.todoOnDatePicked("
                + keyJson + "," + dateJson + ")", null);
        view.postDelayed(() -> {
            ObservableWebView current = host.webView();
            if (host.isDestroyed() || current == null) return;
            current.requestFocus();
            try {
                InputMethodManager imm = (InputMethodManager) activity.getSystemService(
                        Activity.INPUT_METHOD_SERVICE);
                if (imm != null) {
                    imm.showSoftInput(current, InputMethodManager.SHOW_IMPLICIT);
                }
            } catch (Exception ignored) {
                // Restoring the keyboard is best effort.
            }
        }, 100L);
    }

    boolean handleBackPressed() {
        if (!(composerOpen || subpageOpen) || !host.isTodoDocument()
                || !host.isPreviewActive() || host.webView() == null) {
            return false;
        }
        AppLog.log("TODO", "back close composer=" + composerOpen
                + " subpage=" + subpageOpen + " ime=" + host.imeBottomInset());
        if (composerOpen && host.imeBottomInset() > 0) {
            waitForKeyboardHideThenClose("back");
            return true;
        }
        closeFromNative("back");
        return true;
    }

    boolean handlePreImeBack() {
        if (host.isDestroyed() || !host.isTodoDocument() || !host.isPreviewActive()
                || host.webView() == null || !composerOpen) {
            return false;
        }
        AppLog.log("TODO", "pre-ime back composer=true subpage="
                + subpageOpen + " ime=" + host.imeBottomInset());
        if (host.imeBottomInset() > 0) {
            waitForKeyboardHideThenClose("pre-ime-back");
        } else {
            closeFromNative("pre-ime-back");
        }
        return true;
    }

    void closeComposerOnImeHidden() {
        if (host.isDestroyed() || !composerOpen || !host.isTodoDocument()
                || !host.isPreviewActive() || host.webView() == null) {
            return;
        }
        final boolean pending = backClosePending;
        cancelPendingBackClose();
        composerCloseAfterImeAnimation = true;
        AppLog.log("TODO", "ime hidden wait animation pending=" + pending
                + " ime=" + host.imeBottomInset() + " animationRequested="
                + composerCloseAnimationRequested);
        startComposerAnimatedClose("ime-hidden", 300);
    }

    private void startComposerAnimatedClose(String source, long durationMs) {
        ObservableWebView target = host.webView();
        if (host.isDestroyed() || !composerOpen || target == null) return;
        if (composerCloseAnimationRequested) return;
        composerCloseAnimationRequested = true;
        final long duration = Math.max(80L, Math.min(600L, durationMs));
        AppLog.log("TODO", "composer close animation start source=" + source
                + " duration=" + duration + " ime=" + host.imeBottomInset());
        target.evaluateJavascript(
                "window.todoCloseComposerAnimated && "
                        + "window.todoCloseComposerAnimated('back',"
                        + duration + ")", null);
        cancelPendingImeClose();
        Runnable fallback = () -> {
            if (host.isDestroyed() || host.webView() != target || !composerOpen
                    || !host.isTodoDocument() || !host.isPreviewActive()) {
                return;
            }
            imeCloseRunnable = null;
            AppLog.log("TODO", "composer animated close fallback source=" + source
                    + " ime=" + host.imeBottomInset());
            ObservableWebView view = host.webView();
            if (view != null) {
                view.evaluateJavascript(
                        "window.todoForceCloseComposer && "
                                + "window.todoForceCloseComposer()", null);
            }
        };
        imeCloseRunnable = fallback;
        target.postDelayed(fallback, duration + 400L);
    }

    private void cancelPendingImeClose() {
        ObservableWebView view = host.webView();
        if (view != null && imeCloseRunnable != null) {
            view.removeCallbacks(imeCloseRunnable);
        }
        imeCloseRunnable = null;
    }

    private void closeFromNative(String source) {
        ObservableWebView view = host.webView();
        if (host.isDestroyed() || !host.isPreviewActive() || view == null) return;
        AppLog.log("TODO", source + " request close composer");
        view.evaluateJavascript(
                "window.todoClosePage && window.todoClosePage()", null);
    }

    private void waitForKeyboardHideThenClose(String source) {
        ObservableWebView target = host.webView();
        if (host.isDestroyed() || target == null) return;
        cancelPendingBackClose();
        backClosePending = true;
        AppLog.log("TODO", source + " wait keyboard hide ime=" + host.imeBottomInset());
        hideKeyboard();
        Runnable fallback = () -> {
            if (host.isDestroyed() || host.webView() != target || !composerOpen
                    || !backClosePending) {
                return;
            }
            AppLog.log("TODO", source + " close fallback timeout");
            backClosePending = false;
            backCloseRunnable = null;
            closeFromNative(source + "-fallback");
        };
        backCloseRunnable = fallback;
        target.postDelayed(fallback, 500L);
    }

    private void cancelPendingBackClose() {
        ObservableWebView view = host.webView();
        if (view != null && backCloseRunnable != null) {
            view.removeCallbacks(backCloseRunnable);
        }
        backCloseRunnable = null;
        backClosePending = false;
    }

    private void startComposerImeTracking() {
        View root = host.screenRoot();
        if (root == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return;
        if (composerImeCallback == null) {
            composerImeCallback = new WindowInsetsAnimation.Callback(
                    WindowInsetsAnimation.Callback.DISPATCH_MODE_CONTINUE_ON_SUBTREE) {
                private int samples;

                @Override
                public WindowInsetsAnimation.Bounds onStart(
                        WindowInsetsAnimation animation,
                        WindowInsetsAnimation.Bounds bounds) {
                    if ((animation.getTypeMask() & WindowInsets.Type.ime()) != 0) {
                        samples = 0;
                        AppLog.log("TODO", "composer ime anim start duration="
                                + animation.getDurationMillis() + "ms"
                                + " ime=" + host.imeBottomInset()
                                + " closeAfter=" + composerCloseAfterImeAnimation
                                + " requested=" + composerCloseAnimationRequested);
                        if (composerOpen && host.imeBottomInset() == 0) {
                            composerCloseAfterImeAnimation = true;
                            startComposerAnimatedClose("ime-animation-start",
                                    animation.getDurationMillis());
                        }
                    }
                    return bounds;
                }

                @Override
                public WindowInsets onProgress(WindowInsets insets,
                                               List<WindowInsetsAnimation> runningAnimations) {
                    for (WindowInsetsAnimation animation : runningAnimations) {
                        if ((animation.getTypeMask() & WindowInsets.Type.ime()) == 0) continue;
                        int ime = insets.getInsets(WindowInsets.Type.ime()).bottom;
                        if (samples < 120 && (samples % 5 == 0)) {
                            AppLog.log("TODO", "composer ime anim progress"
                                    + " sample=" + samples
                                    + " ime=" + ime
                                    + " frac=" + String.format(Locale.US, "%.3f",
                                    animation.getFraction())
                                    + " interp=" + String.format(Locale.US, "%.3f",
                                    animation.getInterpolatedFraction())
                                    + " layoutIme=" + host.imeBottomInset());
                        }
                        samples++;
                        break;
                    }
                    return insets;
                }

                @Override
                public void onEnd(WindowInsetsAnimation animation) {
                    if ((animation.getTypeMask() & WindowInsets.Type.ime()) == 0) return;
                    boolean closeAfter = composerCloseAfterImeAnimation;
                    AppLog.log("TODO", "composer ime anim end samples=" + samples
                            + " ime=" + host.imeBottomInset()
                            + " composer=" + composerOpen
                            + " closeAfter=" + closeAfter);
                    if (composerOpen && host.imeBottomInset() == 0 && closeAfter) {
                        AppLog.log("TODO", "composer ime animation finished"
                                + " requested=" + composerCloseAnimationRequested);
                    }
                }
            };
        }
        root.setWindowInsetsAnimationCallback(composerImeCallback);
    }

    private void finishComposerImeTracking() {
        composerCloseAfterImeAnimation = false;
        composerCloseAnimationRequested = false;
        View root = host.screenRoot();
        if (root != null && composerImeCallback != null
                && !host.isPillImeTracking()) {
            root.setWindowInsetsAnimationCallback(null);
        }
    }

    void hideKeyboard() {
        ObservableWebView view = host.webView();
        if (view == null) return;
        try {
            InputMethodManager imm = (InputMethodManager) activity.getSystemService(
                    Activity.INPUT_METHOD_SERVICE);
            if (imm != null) {
                imm.hideSoftInputFromWindow(view.getWindowToken(), 0);
            }
        } catch (Exception ignored) {
            // Hiding the keyboard is best effort.
        }
    }
}
