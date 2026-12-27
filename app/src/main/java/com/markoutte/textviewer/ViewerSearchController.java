package com.markoutte.textviewer;

import android.app.Activity;
import android.content.Context;
import android.text.Layout;
import android.text.Editable;
import android.text.Spannable;
import android.text.Spanned;
import android.text.TextWatcher;
import android.text.style.BackgroundColorSpan;
import android.transition.ChangeBounds;
import android.transition.Fade;
import android.transition.Transition;
import android.transition.TransitionManager;
import android.transition.TransitionSet;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.animation.PathInterpolator;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.webkit.WebView;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Text and WebView find-in-document controller for the viewer. */
final class ViewerSearchController {

    private static final int MAX_MATCHES = 2000;

    interface Host {
        boolean hasDocument();
        boolean isLoading();
        boolean showsTextEditor();
        boolean isPreviewActive();
        boolean isHexEditing();
        EditText editor();
        TextView contentView();
        ObservableWebView webView();
        WrapHorizontalScrollView horizontalScroll();
        ScrollView verticalScroll();
        int color(int resourceId);
        int dp(int value);
        void clearDocumentUserScrollState();
        void onSearchPillOpening();
        void onSearchPillClosed();
    }

    private final Activity activity;
    private final Host host;
    private View searchBar;
    private View searchPill;
    private View searchPillRow;
    private View searchPillScroll;
    private EditText searchInput;
    private TextView searchCount;
    private View searchPrev;
    private View searchNext;
    private View searchClose;
    private View searchActions;
    private boolean updating;
    private boolean openingTransition;
    private boolean focusPending;
    private boolean focusRecoveryAllowed;
    private boolean webMode;
    private boolean refreshPending;
    private boolean refreshPreserve;
    private boolean truncated;
    private int currentIndex = -1;
    private String query = "";
    private final List<int[]> matches = new ArrayList<>();
    private final List<Object> editorSpans = new ArrayList<>();
    private final List<Object> contentSpans = new ArrayList<>();
    private final Runnable refreshRunnable = () -> {
        refreshPending = false;
        if (!isVisible()) return;
        refreshNow(refreshPreserve);
    };

    ViewerSearchController(Activity activity, Host host) {
        this.activity = activity;
        this.host = host;
    }

    void attach() {
        searchPill = activity.findViewById(R.id.viewer_bubble);
        searchPillRow = activity.findViewById(R.id.viewer_bubble_row);
        searchPillScroll = activity.findViewById(R.id.viewer_bubble_scroll);
        searchInput = activity.findViewById(R.id.viewer_search_input);
        searchBar = searchInput;
        searchCount = activity.findViewById(R.id.viewer_search_count);
        searchPrev = activity.findViewById(R.id.viewer_search_prev);
        searchNext = activity.findViewById(R.id.viewer_search_next);
        searchClose = activity.findViewById(R.id.viewer_search_close);
        searchActions = activity.findViewById(R.id.viewer_bubble_actions);
        if (searchCount != null) {
            searchCount.addOnLayoutChangeListener((v, left, top, right, bottom,
                    oldLeft, oldTop, oldRight, oldBottom) -> {
                if (searchInput != null && searchInput.getVisibility() == View.VISIBLE
                        && right - left != oldRight - oldLeft) {
                    updateSearchInputWidth();
                }
            });
        }
        if (searchPill != null) {
            searchPill.addOnLayoutChangeListener((v, left, top, right, bottom,
                    oldLeft, oldTop, oldRight, oldBottom) -> {
                if (searchInput != null && searchInput.getVisibility() == View.VISIBLE) {
                    updateSearchInputWidth();
                }
            });
        }
        if (searchPrev != null) {
            searchPrev.setOnClickListener(v -> {
                AppLog.logSync("SEARCH", "previous click");
                navigate(false);
            });
        }
        if (searchNext != null) {
            searchNext.setOnClickListener(v -> {
                AppLog.logSync("SEARCH", "next click");
                navigate(true);
            });
        }
        if (searchClose != null) {
            searchClose.setOnClickListener(v -> {
                AppLog.logSync("SEARCH", "close click");
                close();
            });
        }
        if (searchInput != null) {
            searchInput.setOnFocusChangeListener((v, hasFocus) -> {
                if (hasFocus) focusPending = false;
                AppLog.logSync("SEARCH", "input focus changed hasFocus=" + hasFocus
                        + " focused=" + searchInput.isFocused()
                        + " visible=" + isVisible()
                        + " pending=" + focusPending
                        + " textLen=" + searchInput.getText().length());
            });
            searchInput.setOnTouchListener((v, event) -> {
                int action = event.getActionMasked();
                if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_UP
                        || action == MotionEvent.ACTION_CANCEL) {
                    AppLog.logSync("SEARCH", "input touch action=" + action
                            + " x=" + Math.round(event.getX())
                            + " y=" + Math.round(event.getY())
                            + " focused=" + searchInput.isFocused());
                }
                return false;
            });
            searchInput.addOnLayoutChangeListener((v, left, top, right, bottom,
                    oldLeft, oldTop, oldRight, oldBottom) -> {
                if (focusPending && isVisible() && searchInput.getWidth() > 0
                        && !searchInput.isFocused()) {
                    AppLog.logSync("SEARCH", "input layout retry width="
                            + searchInput.getWidth() + " height="
                            + searchInput.getHeight());
                    focusSearchInput("inputLayoutRetry");
                }
            });
        }
        View decor = activity.getWindow() != null
                ? activity.getWindow().getDecorView() : null;
        if (decor != null) {
            decor.getViewTreeObserver().addOnGlobalFocusChangeListener(
                    (oldFocus, newFocus) -> {
                        if (isVisible() || oldFocus == searchInput || newFocus == searchInput) {
                            AppLog.logSync("SEARCH", "global focus old="
                                    + viewName(oldFocus) + " new=" + viewName(newFocus)
                                    + " searchVisible=" + isVisible());
                        }
                    });
        }
        if (searchInput == null) return;
        searchInput.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (updating) return;
                if (!isVisible()) {
                    AppLog.logSync("SEARCH", "text changed while hidden len="
                            + (s == null ? -1 : s.length()));
                    return;
                }
                AppLog.logSync("SEARCH", "text changed len="
                        + (s == null ? -1 : s.length()) + " count=" + count);
                if (s.length() == 0) {
                    cancelPending();
                    refreshNow(false);
                } else {
                    scheduleRefresh(false);
                }
            }

            public void afterTextChanged(Editable s) {}
        });
        searchInput.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH
                    || actionId == EditorInfo.IME_ACTION_DONE
                    || (event != null && event.getAction() == KeyEvent.ACTION_DOWN
                    && event.getKeyCode() == KeyEvent.KEYCODE_ENTER)) {
                navigate(true);
                return true;
            }
            return false;
        });
    }

    private String viewName(View view) {
        if (view == null) return "null";
        int id = view.getId();
        if (id != View.NO_ID) {
            try {
                return activity.getResources().getResourceEntryName(id);
            } catch (Exception ignored) {
                // Fall through to the class name.
            }
        }
        return view.getClass().getSimpleName();
    }

    private String describeView(String label, View view) {
        if (view == null) return label + "=null";
        int[] loc = new int[2];
        view.getLocationOnScreen(loc);
        ViewGroup.LayoutParams lp = view.getLayoutParams();
        String params = lp == null ? "null" : lp.width + "x" + lp.height;
        return label + "{vis=" + view.getVisibility()
                + " en=" + (view.isEnabled() ? 1 : 0)
                + " a=" + String.format(Locale.US, "%.2f", view.getAlpha())
                + " screen=" + loc[0] + "," + loc[1]
                + " box=" + view.getLeft() + "," + view.getTop() + ","
                + view.getRight() + "," + view.getBottom()
                + " size=" + view.getWidth() + "x" + view.getHeight()
                + " measured=" + view.getMeasuredWidth() + "x" + view.getMeasuredHeight()
                + " lp=" + params
                + " tx=" + Math.round(view.getTranslationX())
                + " ty=" + Math.round(view.getTranslationY())
                + "}";
    }

    private String describeButton(View view) {
        if (view == null) return "null";
        int[] loc = new int[2];
        view.getLocationOnScreen(loc);
        ViewGroup.LayoutParams lp = view.getLayoutParams();
        return viewName(view) + "{vis=" + view.getVisibility()
                + " en=" + (view.isEnabled() ? 1 : 0)
                + " a=" + String.format(Locale.US, "%.2f", view.getAlpha())
                + " screen=" + loc[0] + "," + loc[1]
                + " xy=" + view.getLeft() + "," + view.getTop()
                + " size=" + view.getWidth() + "x" + view.getHeight()
                + " measured=" + view.getMeasuredWidth() + "x" + view.getMeasuredHeight()
                + " lp=" + (lp == null ? "null" : lp.width + "x" + lp.height)
                + "}";
    }

    private void logSearchLayout(String stage) {
        StringBuilder line = new StringBuilder("layout stage=").append(stage)
                .append(' ').append(describeView("pill", searchPill))
                .append(' ').append(describeView("pillScroll", searchPillScroll))
                .append(' ').append(describeView("searchBar", searchBar))
                .append(' ').append(describeView("input", searchInput))
                .append(' ').append(describeView("count", searchCount))
                .append(' ').append(describeView("prev", searchPrev))
                .append(' ').append(describeView("next", searchNext))
                .append(' ').append(describeView("close", searchClose));
        if (searchInput != null) {
            line.append(" inputState{focused=").append(searchInput.isFocused())
                    .append(" textLen=").append(searchInput.getText().length())
                    .append(" sel=").append(searchInput.getSelectionStart())
                    .append(',').append(searchInput.getSelectionEnd())
                    .append(" token=").append(searchInput.getWindowToken() != null)
                    .append('}');
        }
        if (searchCount != null) {
            line.append(" countText=").append(searchCount.getText());
        }
        AppLog.logSync("SEARCH", line.toString());
        StringBuilder buttons = new StringBuilder("buttons stage=").append(stage);
        if (searchActions instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) searchActions;
            for (int i = 0; i < group.getChildCount(); i++) {
                buttons.append(' ').append(describeButton(group.getChildAt(i)));
            }
        } else {
            buttons.append(" actions=").append(searchActions);
        }
        AppLog.logSync("SEARCH", buttons.toString());
    }

    void logSearchTouch(MotionEvent event, int action) {
        if (searchPill == null) return;
        if (action == MotionEvent.ACTION_DOWN) {
            focusPending = false;
            focusRecoveryAllowed = false;
            openingTransition = false;
        }
        int[] loc = new int[2];
        searchPill.getLocationOnScreen(loc);
        float rawX = event.getRawX();
        float rawY = event.getRawY();
        boolean inPill = rawX >= loc[0] && rawX <= loc[0] + searchPill.getWidth()
                && rawY >= loc[1] && rawY <= loc[1] + searchPill.getHeight();
        boolean inInput = false;
        if (searchInput != null) {
            int[] inputLoc = new int[2];
            searchInput.getLocationOnScreen(inputLoc);
            inInput = searchInput.getVisibility() == View.VISIBLE
                    && rawX >= inputLoc[0] && rawX <= inputLoc[0] + searchInput.getWidth()
                    && rawY >= inputLoc[1] && rawY <= inputLoc[1] + searchInput.getHeight();
        }
        View focused = activity.getCurrentFocus();
        AppLog.logSync("SEARCH", "touch action=" + action
                + " raw=" + Math.round(rawX) + "," + Math.round(rawY)
                + " pillRect=" + loc[0] + "," + loc[1] + ","
                + (loc[0] + searchPill.getWidth()) + ","
                + (loc[1] + searchPill.getHeight())
                + " inPill=" + inPill + " inInput=" + inInput
                + " focus=" + viewName(focused)
                + " inputFocused=" + (searchInput != null && searchInput.isFocused()));
        if (action == MotionEvent.ACTION_DOWN && !inPill) {
            logSearchLayout("outsideTouchDown");
        }
    }

    boolean isVisible() {
        return searchBar != null && searchBar.getVisibility() == View.VISIBLE;
    }

    boolean isWebMode() {
        return host.hasDocument() && (host.isPreviewActive() || host.isHexEditing());
    }

    void show() {
        AppLog.logSync("SEARCH", "show requested hasDocument=" + host.hasDocument()
                + " loading=" + host.isLoading() + " bar=" + (searchBar != null)
                + " visible=" + isVisible() + " editor=" + host.showsTextEditor()
                + " preview=" + host.isPreviewActive() + " hex=" + host.isHexEditing());
        if (!host.hasDocument() || host.isLoading() || searchBar == null || isVisible()) return;
        openingTransition = true;
        focusPending = true;
        focusRecoveryAllowed = true;
        host.onSearchPillOpening();
        animateSearchPillChange(true, () -> focusSearchInput("transitionStart"), null);
        applySearchPillMode(true);
        if (searchInput == null) return;
        searchInput.post(() -> {
            if (searchInput == null || !isVisible()) {
                AppLog.logSync("SEARCH", "show post skipped visible=" + isVisible()
                        + " input=" + (searchInput != null));
                return;
            }
            focusSearchInput("showPost");
            logSearchLayout("showPost");
            if (searchInput.getText().length() > 0) {
                searchInput.selectAll();
                scheduleRefresh(false);
            }
        });
    }

    private void focusSearchInput(String source) {
        if (searchInput == null || !isVisible()) {
            AppLog.logSync("SEARCH", "focus skipped source=" + source
                    + " visible=" + isVisible() + " input=" + (searchInput != null));
            return;
        }
        boolean hadFocus = searchInput.isFocused();
        boolean requested = searchInput.requestFocus();
        boolean focused = searchInput.isFocused();
        if (focused) focusPending = false;
        boolean token = searchInput.getWindowToken() != null;
        boolean shown = false;
        InputMethodManager imm = (InputMethodManager)
                activity.getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null && focused) {
            shown = imm.showSoftInput(searchInput, InputMethodManager.SHOW_IMPLICIT);
        }
        AppLog.logSync("SEARCH", "focus source=" + source + " had=" + hadFocus
                + " requested=" + requested + " focused=" + focused
                + " pending=" + focusPending
                + " width=" + searchInput.getWidth()
                + " measured=" + searchInput.getMeasuredWidth()
                + " token=" + token + " immShown=" + shown
                + " barVis=" + (searchBar != null ? searchBar.getVisibility() : -1)
                + " pill=" + PillNotifications.viewInfo(searchPill));
        logSearchLayout("focus:" + source);
        if (!focused && focusPending) {
            scheduleFocusRetry("after:" + source, 0);
        }
    }

    private void scheduleFocusRetry(String source, int attempt) {
        if (searchInput == null || attempt > 12) return;
        searchInput.postDelayed(() -> {
            if (!isVisible() || searchInput == null || !focusPending) return;
            if (searchInput.isFocused()) {
                focusPending = false;
                return;
            }
            if (searchInput.getWidth() <= 0) {
                AppLog.logSync("SEARCH", "focus retry deferred source=" + source
                        + " attempt=" + attempt + " width=" + searchInput.getWidth());
                scheduleFocusRetry(source, attempt + 1);
                return;
            }
            focusSearchInput(source + "#" + attempt);
        }, attempt == 0 ? 16L : 32L);
    }

    void close() {
        if (searchBar == null) return;
        AppLog.logSync("SEARCH", "close requested visible=" + isVisible()
                + " query=" + query + " matches=" + matches.size()
                + " index=" + currentIndex + " web=" + webMode);
        cancelPending();
        focusPending = false;
        focusRecoveryAllowed = false;
        openingTransition = false;
        boolean wasVisible = isVisible();
        updating = true;
        if (searchInput != null) searchInput.setText("");
        updating = false;
        if (searchInput != null) {
            searchInput.clearFocus();
            InputMethodManager imm = (InputMethodManager)
                    activity.getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) {
                imm.hideSoftInputFromWindow(searchInput.getWindowToken(), 0);
            }
        }
        clearHighlights();
        matches.clear();
        currentIndex = -1;
        truncated = false;
        query = "";
        webMode = false;
        if (searchCount != null) searchCount.setText("");
        if (!wasVisible) {
            AppLog.logSync("SEARCH", "close immediate (not visible)");
            host.onSearchPillClosed();
            return;
        }
        animateSearchPillChange(false, null, () -> host.onSearchPillClosed());
        applySearchPillMode(false);
    }

    private int layoutWidth(View view) {
        if (view == null || view.getVisibility() == View.GONE) return 0;
        int width = view.getWidth();
        if (width > 0) return width;
        width = view.getMeasuredWidth();
        if (width > 0) return width;
        ViewGroup.LayoutParams params = view.getLayoutParams();
        if (params != null && params.width > 0) return params.width;
        return 0;
    }

    private void updateSearchInputWidth() {
        if (searchInput == null || searchPill == null
                || searchInput.getVisibility() != View.VISIBLE) return;
        View parent = searchPill.getParent() instanceof View
                ? (View) searchPill.getParent() : null;
        ViewGroup.LayoutParams pillParams = searchPill.getLayoutParams();
        int margins = pillParams instanceof ViewGroup.MarginLayoutParams
                ? ((ViewGroup.MarginLayoutParams) pillParams).leftMargin
                + ((ViewGroup.MarginLayoutParams) pillParams).rightMargin : 0;
        int pillWidth = parent != null && parent.getWidth() > 0
                ? parent.getWidth() - margins : searchPill.getWidth();
        if (pillWidth <= 0) return;
        int padding = searchPill.getPaddingLeft() + searchPill.getPaddingRight();
        int fixed = layoutWidth(searchCount) + layoutWidth(searchPrev)
                + layoutWidth(searchNext) + layoutWidth(searchClose);
        int target = Math.max(0, pillWidth - padding - fixed);
        ViewGroup.LayoutParams raw = searchInput.getLayoutParams();
        if (raw instanceof LinearLayout.LayoutParams) {
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) raw;
            if (lp.width != target || lp.weight != 0f) {
                lp.width = target;
                lp.weight = 0f;
                searchInput.setLayoutParams(lp);
                AppLog.logSync("SEARCH", "input width set pillW=" + pillWidth
                        + " parentW=" + (parent != null ? parent.getWidth() : -1)
                        + " margins=" + margins + " padding=" + padding
                        + " fixed=" + fixed + " inputW=" + target);
            }
        }
    }

    private void applySearchPillMode(boolean active) {
        AppLog.logSync("SEARCH", "apply pill mode active=" + active
                + " pill=" + PillNotifications.viewInfo(searchPill)
                + " params=" + PillNotifications.paramsInfo(searchPill)
                + " scrollBefore=" + (searchPillScroll != null
                ? searchPillScroll.getVisibility() : -1)
                + " barBefore=" + (searchBar != null ? searchBar.getVisibility() : -1));
        if (searchPillScroll != null) {
            searchPillScroll.setVisibility(active ? View.GONE : View.VISIBLE);
        }
        int controlsVisibility = active ? View.VISIBLE : View.GONE;
        if (searchInput != null) searchInput.setVisibility(controlsVisibility);
        if (searchCount != null) searchCount.setVisibility(controlsVisibility);
        if (searchPrev != null) searchPrev.setVisibility(controlsVisibility);
        if (searchNext != null) searchNext.setVisibility(controlsVisibility);
        if (searchClose != null) searchClose.setVisibility(controlsVisibility);
        if (searchBar != null) {
            searchBar.setVisibility(controlsVisibility);
        }
        if (searchPill != null) {
            ViewGroup.LayoutParams raw = searchPill.getLayoutParams();
            if (raw instanceof FrameLayout.LayoutParams) {
                FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) raw;
                params.width = active ? ViewGroup.LayoutParams.MATCH_PARENT
                        : ViewGroup.LayoutParams.WRAP_CONTENT;
                params.leftMargin = active ? host.dp(8) : 0;
                params.rightMargin = active ? host.dp(8) : 0;
                searchPill.setLayoutParams(params);
            }
            int pad = host.dp(6);
            searchPill.setPadding(pad, pad, pad, pad);
        }
        if (searchPillRow != null) {
            ViewGroup.LayoutParams rowRaw = searchPillRow.getLayoutParams();
            if (rowRaw != null) {
                int desired = active ? ViewGroup.LayoutParams.MATCH_PARENT
                        : ViewGroup.LayoutParams.WRAP_CONTENT;
                if (rowRaw.width != desired) {
                    rowRaw.width = desired;
                    searchPillRow.setLayoutParams(rowRaw);
                }
            }
        }
        if (searchInput != null) {
            ViewGroup.LayoutParams raw = searchInput.getLayoutParams();
            if (raw instanceof LinearLayout.LayoutParams) {
                LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) raw;
                if (active) {
                    updateSearchInputWidth();
                } else if (lp.width != 0 || lp.weight != 1f) {
                    lp.width = 0;
                    lp.weight = 1f;
                    searchInput.setLayoutParams(lp);
                }
            }
        }
        AppLog.logSync("SEARCH", "apply pill mode done active=" + active
                + " scroll=" + (searchPillScroll != null
                ? searchPillScroll.getVisibility() : -1)
                + " bar=" + (searchBar != null ? searchBar.getVisibility() : -1)
                + " params=" + PillNotifications.paramsInfo(searchPill));
        logSearchLayout("applyMode:" + active);
    }

    private void animateSearchPillChange(boolean opening, Runnable onStart, Runnable onEnd) {
        if (searchPill == null || !(searchPill.getParent() instanceof ViewGroup)) {
            if (onStart != null) onStart.run();
            if (onEnd != null) onEnd.run();
            return;
        }
        PathInterpolator interpolator = opening
                ? new PathInterpolator(0.2f, 0.2f, 0f, 1f)
                : new PathInterpolator(0.3f, 0f, 0.1f, 1f);
        TransitionSet transition = new TransitionSet()
                .setOrdering(TransitionSet.ORDERING_TOGETHER)
                .setDuration(300L)
                .setInterpolator(interpolator);
        ChangeBounds bounds = new ChangeBounds();
        if (searchInput != null) bounds.excludeTarget(searchInput, true);
        if (searchCount != null) bounds.excludeTarget(searchCount, true);
        if (searchPrev != null) bounds.excludeTarget(searchPrev, true);
        if (searchNext != null) bounds.excludeTarget(searchNext, true);
        if (searchClose != null) bounds.excludeTarget(searchClose, true);
        transition.addTransition(new Fade(Fade.OUT));
        transition.addTransition(bounds);
        transition.addTransition(new Fade(Fade.IN));
        AppLog.logSync("SEARCH", "animate pill start opening=" + opening
                + " parent=" + searchPill.getParent().getClass().getSimpleName());
        if (onStart != null || onEnd != null) {
            transition.addListener(new Transition.TransitionListener() {
                private boolean ended;
                private void finish(Transition t, String reason) {
                    if (ended) return;
                    ended = true;
                    AppLog.logSync("SEARCH", "transition " + reason + " opening=" + opening);
                    logSearchLayout("transition:" + reason + ":" + opening);
                    if (opening) {
                        openingTransition = false;
                        if (isVisible() && searchInput != null && !searchInput.isFocused()) {
                            focusPending = true;
                            AppLog.logSync("SEARCH", "transition ended without focus, scheduling retry width="
                                    + searchInput.getWidth() + " measured="
                                    + searchInput.getMeasuredWidth());
                            scheduleFocusRetry("transitionEnd", 0);
                        } else {
                            focusPending = false;
                        }
                        if (searchInput != null) {
                            searchInput.postDelayed(() -> {
                                if (!isVisible() || searchInput == null || !focusRecoveryAllowed) {
                                    AppLog.logSync("SEARCH", "post-transition focus check skipped visible="
                                            + isVisible() + " allowed=" + focusRecoveryAllowed);
                                    return;
                                }
                                focusRecoveryAllowed = false;
                                if (!searchInput.isFocused()) {
                                    focusPending = true;
                                    AppLog.logSync("SEARCH", "post-transition focus lost, retrying width="
                                            + searchInput.getWidth() + " measured="
                                            + searchInput.getMeasuredWidth());
                                    focusSearchInput("transitionEndCheck");
                                } else {
                                    AppLog.logSync("SEARCH", "post-transition focus ok");
                                }
                            }, 40L);
                        }
                    }
                    if (onEnd != null) onEnd.run();
                }

                @Override
                public void onTransitionStart(Transition t) {
                    AppLog.logSync("SEARCH", "transition start opening=" + opening
                            + " pill=" + PillNotifications.viewInfo(searchPill));
                    logSearchLayout("transitionStart:" + opening);
                    if (onStart != null) onStart.run();
                }

                @Override
                public void onTransitionEnd(Transition t) {
                    finish(t, "end");
                }

                @Override
                public void onTransitionCancel(Transition t) {
                    finish(t, "cancel");
                }

                @Override
                public void onTransitionPause(Transition t) {
                    AppLog.logSync("SEARCH", "transition pause opening=" + opening);
                }

                @Override
                public void onTransitionResume(Transition t) {
                    AppLog.logSync("SEARCH", "transition resume opening=" + opening);
                }
            });
        }
        TransitionManager.beginDelayedTransition((ViewGroup) searchPill.getParent(), transition);
    }

    void cancelPending() {
        if (searchBar != null) searchBar.removeCallbacks(refreshRunnable);
        refreshPending = false;
    }

    void scheduleRefresh(boolean preserveCurrent) {
        if (!isVisible() || searchBar == null) {
            AppLog.logSync("SEARCH", "schedule skipped visible=" + isVisible()
                    + " preserve=" + preserveCurrent);
            return;
        }
        searchBar.removeCallbacks(refreshRunnable);
        refreshPending = true;
        refreshPreserve = preserveCurrent;
        AppLog.logSync("SEARCH", "schedule refresh preserve=" + preserveCurrent
                + " textLen=" + (searchInput == null ? -1
                : searchInput.getText().length()));
        searchBar.postDelayed(refreshRunnable, 160L);
    }

    void refreshIfVisible() {
        if (isVisible() && searchInput != null && searchInput.length() > 0) {
            scheduleRefresh(true);
        }
    }

    private void refreshNow(boolean preserveCurrent) {
        if (!isVisible() || !host.hasDocument() || searchInput == null) {
            AppLog.logSync("SEARCH", "refresh skipped visible=" + isVisible()
                    + " document=" + host.hasDocument()
                    + " input=" + (searchInput != null));
            return;
        }
        String newQuery = searchInput.getText().toString();
        AppLog.logSync("SEARCH", "refresh queryLen=" + newQuery.length()
                + " preserve=" + preserveCurrent + " editor=" + host.showsTextEditor()
                + " webMode=" + isWebMode());
        if (newQuery.isEmpty()) {
            query = "";
            matches.clear();
            currentIndex = -1;
            truncated = false;
            webMode = false;
            clearHighlights();
            if (searchCount != null) searchCount.setText("");
            return;
        }
        if (host.showsTextEditor()) {
            query = newQuery;
            webMode = false;
            runTextSearch(host.editor().getText().toString(), newQuery, true,
                    preserveCurrent);
        } else if (isWebMode()) {
            query = newQuery;
            webMode = true;
            clearTextHighlights();
            matches.clear();
            currentIndex = -1;
            truncated = false;
            if (searchCount != null) searchCount.setText("…");
            ObservableWebView view = host.webView();
            if (view != null) {
                host.clearDocumentUserScrollState();
                view.clearMatches();
                view.findAllAsync(newQuery);
            }
        } else {
            query = newQuery;
            webMode = false;
            CharSequence text = host.contentView().getText();
            runTextSearch(text == null ? "" : text.toString(), newQuery, false,
                    preserveCurrent);
        }
    }

    private void runTextSearch(String text, String newQuery, boolean editorMode,
                               boolean preserveCurrent) {
        int previousIndex = currentIndex;
        clearHighlights();
        matches.clear();
        currentIndex = -1;
        truncated = false;
        findMatches(text, newQuery);
        AppLog.logSync("SEARCH", "text search mode=" + (editorMode ? "editor" : "text")
                + " textLen=" + text.length() + " matches=" + matches.size()
                + " truncated=" + truncated + " preserve=" + preserveCurrent
                + " previousIndex=" + previousIndex);
        if (!matches.isEmpty()) {
            if (preserveCurrent && previousIndex >= 0) {
                currentIndex = Math.min(previousIndex, matches.size() - 1);
            } else {
                currentIndex = 0;
            }
            applyHighlights(editorMode);
        }
        updateCount();
        if (currentIndex >= 0) {
            scrollToMatch(editorMode);
        }
    }

    private void findMatches(String text, String newQuery) {
        int queryLength = newQuery.length();
        if (queryLength == 0 || text.isEmpty()) return;
        String lowerText = text.toLowerCase(Locale.ROOT);
        String lowerQuery = newQuery.toLowerCase(Locale.ROOT);
        if (lowerText.length() == text.length() && lowerQuery.length() == queryLength) {
            int from = 0;
            while (from <= text.length() - queryLength) {
                int index = lowerText.indexOf(lowerQuery, from);
                if (index < 0) break;
                matches.add(new int[]{index, index + queryLength});
                if (matches.size() >= MAX_MATCHES) {
                    truncated = true;
                    break;
                }
                from = index + Math.max(1, queryLength);
            }
            return;
        }
        for (int i = 0; i + queryLength <= text.length(); i++) {
            if (text.regionMatches(true, i, newQuery, 0, queryLength)) {
                matches.add(new int[]{i, i + queryLength});
                if (matches.size() >= MAX_MATCHES) {
                    truncated = true;
                    break;
                }
                i += queryLength - 1;
            }
        }
    }

    private void updateCount() {
        if (searchCount == null) return;
        if (query == null || query.isEmpty()) {
            searchCount.setText("");
            return;
        }
        if (matches.isEmpty()) {
            searchCount.setText("0/0");
            return;
        }
        String total = matches.size() + (truncated ? "+" : "");
        searchCount.setText((currentIndex + 1) + "/" + total);
        if (isVisible()) searchCount.post(this::updateSearchInputWidth);
    }

    private void clearHighlights() {
        clearTextHighlights();
        ObservableWebView view = host.webView();
        if (view != null) view.clearMatches();
    }

    private void clearTextHighlights() {
        clearEditorSpans();
        clearContentSpans();
    }

    private void clearEditorSpans() {
        EditText editor = host.editor();
        if (editor != null) {
            Editable text = editor.getText();
            if (text != null) {
                for (Object span : editorSpans) text.removeSpan(span);
            }
        }
        editorSpans.clear();
    }

    private void clearContentSpans() {
        TextView content = host.contentView();
        if (content != null) {
            CharSequence text = content.getText();
            if (text instanceof Spannable) {
                for (Object span : contentSpans) {
                    ((Spannable) text).removeSpan(span);
                }
            }
        }
        contentSpans.clear();
    }

    private void applyHighlights(boolean editorMode) {
        if (editorMode) {
            clearEditorSpans();
            EditText editor = host.editor();
            Editable text = editor.getText();
            int length = text.length();
            for (int i = 0; i < matches.size(); i++) {
                int[] match = matches.get(i);
                int start = Math.max(0, Math.min(match[0], length));
                int end = Math.max(start, Math.min(match[1], length));
                if (end <= start) continue;
                BackgroundColorSpan span = new BackgroundColorSpan(
                        host.color(i == currentIndex
                                ? R.color.search_current : R.color.search_match));
                text.setSpan(span, start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                editorSpans.add(span);
            }
            return;
        }
        clearContentSpans();
        TextView content = host.contentView();
        CharSequence current = content.getText();
        if (!(current instanceof Spannable)) {
            content.setText(current == null ? "" : current,
                    TextView.BufferType.SPANNABLE);
            current = content.getText();
        }
        if (!(current instanceof Spannable)) return;
        Spannable text = (Spannable) current;
        int length = text.length();
        for (int i = 0; i < matches.size(); i++) {
            int[] match = matches.get(i);
            int start = Math.max(0, Math.min(match[0], length));
            int end = Math.max(start, Math.min(match[1], length));
            if (end <= start) continue;
            BackgroundColorSpan span = new BackgroundColorSpan(
                    host.color(i == currentIndex
                            ? R.color.search_current : R.color.search_match));
            text.setSpan(span, start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            contentSpans.add(span);
        }
    }

    private void scrollToMatch(boolean editorMode) {
        if (currentIndex < 0 || currentIndex >= matches.size()) return;
        host.clearDocumentUserScrollState();
        int[] match = matches.get(currentIndex);
        if (editorMode) {
            scrollEditorToMatch(match[0]);
        } else {
            scrollTextViewToMatch(match[0]);
        }
    }

    void scrollEditorToMatch(int offset) {
        host.clearDocumentUserScrollState();
        EditText editor = host.editor();
        editor.post(() -> {
            if (!host.showsTextEditor()) {
                AppLog.log("COMMENTS", "scrollEditor skipped offset=" + offset
                        + " modeChanged editing=" + host.showsTextEditor());
                return;
            }
            Editable text = editor.getText();
            int position = Math.max(0, Math.min(offset, text.length()));
            Layout layout = editor.getLayout();
            if (layout == null) {
                AppLog.log("COMMENTS", "scrollEditor fallback offset=" + offset
                        + " layout=null");
                editor.bringPointIntoView(position);
                return;
            }
            int margin = host.dp(48);
            int line = layout.getLineForOffset(position);
            int padTop = editor.getTotalPaddingTop();
            int padBottom = editor.getTotalPaddingBottom();
            int viewHeight = Math.max(1,
                    editor.getHeight() - padTop - padBottom);
            int lineTop = padTop + layout.getLineTop(line);
            int lineBottom = padTop + layout.getLineBottom(line);
            int scrollY = editor.getScrollY();
            int targetY = scrollY;
            if (lineTop < scrollY + margin) {
                targetY = Math.max(0, lineTop - margin);
            } else if (lineBottom > scrollY + viewHeight - margin) {
                targetY = lineBottom - viewHeight + margin;
            }
            int maxY = Math.max(0,
                    layout.getHeight() + padTop + padBottom - editor.getHeight());
            targetY = Math.max(0, Math.min(maxY, targetY));

            int padLeft = editor.getTotalPaddingLeft();
            int viewWidth = Math.max(1,
                    editor.getWidth() - padLeft - editor.getTotalPaddingRight());
            int charX = padLeft + Math.round(layout.getPrimaryHorizontal(position));
            int scrollX = editor.getScrollX();
            int targetX = scrollX;
            if (charX < scrollX + margin) {
                targetX = Math.max(0, charX - margin);
            } else if (charX > scrollX + viewWidth - margin) {
                targetX = charX - viewWidth + margin;
            }
            int maxX = Math.max(0,
                    (int) Math.ceil(layout.getLineRight(line)) + padLeft - editor.getWidth());
            targetX = Math.max(0, Math.min(maxX, targetX));
            editor.scrollTo(targetX, targetY);
            AppLog.log("COMMENTS", "scrollEditor offset=" + offset
                    + " line=" + line + " targetY=" + targetY
                    + " scrollYBefore=" + scrollY + " scrollYAfter=" + editor.getScrollY()
                    + " targetX=" + targetX + " scrollXAfter=" + editor.getScrollX()
                    + " maxY=" + maxY);
        });
    }

    void scrollTextViewToMatch(int offset) {
        host.clearDocumentUserScrollState();
        TextView content = host.contentView();
        content.post(() -> {
            if (host.showsTextEditor() || host.isPreviewActive() || host.isHexEditing()) {
                AppLog.log("COMMENTS", "scrollText skipped offset=" + offset
                        + " editing=" + host.showsTextEditor()
                        + " preview=" + host.isPreviewActive()
                        + " hex=" + host.isHexEditing());
                return;
            }
            CharSequence text = content.getText();
            if (text == null) return;
            int position = Math.max(0, Math.min(offset, text.length()));
            Layout layout = content.getLayout();
            if (layout == null) {
                AppLog.log("COMMENTS", "scrollText fallback offset=" + offset
                        + " layout=null");
                return;
            }
            int margin = host.dp(48);
            int line = layout.getLineForOffset(position);
            ScrollView vertical = host.verticalScroll();
            WrapHorizontalScrollView horizontal = host.horizontalScroll();
            int textTop = horizontal.getTop() + content.getTop()
                    + content.getTotalPaddingTop();
            int lineTop = textTop + layout.getLineTop(line);
            int lineBottom = textTop + layout.getLineBottom(line);
            int viewHeight = vertical.getHeight();
            int scrollY = vertical.getScrollY();
            int targetY = scrollY;
            if (lineTop < scrollY + margin) {
                targetY = Math.max(0, lineTop - margin);
            } else if (lineBottom > scrollY + viewHeight - margin) {
                targetY = lineBottom - viewHeight + margin;
            }
            int maxY = Math.max(0, horizontal.getHeight() - vertical.getHeight());
            vertical.scrollTo(0, Math.max(0, Math.min(maxY, targetY)));

            int textLeft = content.getLeft() + content.getTotalPaddingLeft();
            int charX = textLeft + Math.round(layout.getPrimaryHorizontal(position));
            int viewWidth = horizontal.getWidth();
            int scrollX = horizontal.getScrollX();
            int targetX = scrollX;
            if (charX < scrollX + margin) {
                targetX = Math.max(0, charX - margin);
            } else if (charX > scrollX + viewWidth - margin) {
                targetX = charX - viewWidth + margin;
            }
            int maxX = Math.max(0,
                    content.getWidth() + content.getLeft() - horizontal.getWidth());
            int finalTargetX = Math.max(0, Math.min(maxX, targetX));
            horizontal.scrollTo(finalTargetX, 0);
            AppLog.log("COMMENTS", "scrollText offset=" + offset
                    + " line=" + line + " targetY=" + targetY
                    + " scrollYBefore=" + scrollY
                    + " scrollYAfter=" + vertical.getScrollY()
                    + " targetX=" + finalTargetX
                    + " scrollXAfter=" + horizontal.getScrollX()
                    + " maxY=" + maxY);
        });
    }

    private void navigate(boolean forward) {
        AppLog.logSync("SEARCH", "navigate forward=" + forward + " visible=" + isVisible()
                + " query=" + query + " matches=" + matches.size()
                + " index=" + currentIndex + " webMode=" + webMode
                + " editor=" + host.showsTextEditor());
        if (!isVisible() || searchInput == null) return;
        String currentQuery = searchInput.getText().toString();
        if (currentQuery.isEmpty()) {
            AppLog.logSync("SEARCH", "navigate ignored empty query");
            return;
        }
        if (!currentQuery.equals(query)) {
            AppLog.logSync("SEARCH", "navigate query pending refresh inputLen="
                    + currentQuery.length());
            cancelPending();
            refreshNow(false);
            return;
        }
        if (host.showsTextEditor() || !isWebMode()) {
            if (matches.isEmpty()) {
                AppLog.logSync("SEARCH", "navigate ignored no matches");
                return;
            }
            int size = matches.size();
            if (currentIndex < 0) {
                currentIndex = 0;
            } else {
                currentIndex = forward
                        ? (currentIndex + 1) % size
                        : (currentIndex - 1 + size) % size;
            }
            boolean editorMode = host.showsTextEditor();
            AppLog.logSync("SEARCH", "navigate text index=" + currentIndex + "/" + size
                    + " offset=" + matches.get(currentIndex)[0]);
            applyHighlights(editorMode);
            updateCount();
            scrollToMatch(editorMode);
        } else {
            ObservableWebView view = host.webView();
            if (view != null) {
                host.clearDocumentUserScrollState();
                AppLog.logSync("SEARCH", "navigate web findNext forward=" + forward);
                view.findNext(forward);
            }
        }
    }

    void onFindResult(boolean isDoneCounting, int activeMatchOrdinal,
                      int numberOfMatches) {
        AppLog.logSync("SEARCH", "find result done=" + isDoneCounting
                + " ordinal=" + activeMatchOrdinal + " total=" + numberOfMatches
                + " visible=" + isVisible() + " webMode=" + isWebMode()
                + " query=" + query);
        if (!isDoneCounting || !isVisible() || !isWebMode()) return;
        String currentQuery = searchInput == null ? "" : searchInput.getText().toString();
        if (currentQuery.isEmpty() || !currentQuery.equals(query)) return;
        if (searchCount != null) {
            if (numberOfMatches <= 0) {
                searchCount.setText("0/0");
            } else {
                searchCount.setText((activeMatchOrdinal + 1) + "/" + numberOfMatches);
            }
            searchCount.post(this::updateSearchInputWidth);
        }
    }

    void onPageFinished(WebView view) {
        AppLog.logSync("SEARCH", "page finished visible=" + isVisible()
                + " webMode=" + isWebMode() + " query=" + query);
        if (view == null || !isVisible() || !isWebMode() || searchInput == null) return;
        String currentQuery = searchInput.getText().toString();
        if (currentQuery.isEmpty()) return;
        query = currentQuery;
        webMode = true;
        matches.clear();
        currentIndex = -1;
        if (searchCount != null) {
            searchCount.setText("…");
            searchCount.post(this::updateSearchInputWidth);
        }
        host.clearDocumentUserScrollState();
        view.clearMatches();
        view.findAllAsync(currentQuery);
    }
}
