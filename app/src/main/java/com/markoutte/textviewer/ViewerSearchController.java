package com.markoutte.textviewer;

import android.app.Activity;
import android.content.Context;
import android.text.Layout;
import android.text.Editable;
import android.text.Spannable;
import android.text.Spanned;
import android.text.TextWatcher;
import android.text.style.BackgroundColorSpan;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.webkit.WebView;
import android.widget.EditText;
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
    }

    private final Activity activity;
    private final Host host;
    private View searchBar;
    private EditText searchInput;
    private TextView searchCount;
    private boolean updating;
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
        searchBar = activity.findViewById(R.id.viewer_search_bar);
        searchInput = activity.findViewById(R.id.viewer_search_input);
        searchCount = activity.findViewById(R.id.viewer_search_count);
        activity.findViewById(R.id.viewer_search_prev)
                .setOnClickListener(v -> navigate(false));
        activity.findViewById(R.id.viewer_search_next)
                .setOnClickListener(v -> navigate(true));
        activity.findViewById(R.id.viewer_search_close)
                .setOnClickListener(v -> close());
        if (searchInput == null) return;
        searchInput.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (updating || !isVisible()) return;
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

    boolean isVisible() {
        return searchBar != null && searchBar.getVisibility() == View.VISIBLE;
    }

    boolean isWebMode() {
        return host.hasDocument() && (host.isPreviewActive() || host.isHexEditing());
    }

    void show() {
        if (!host.hasDocument() || host.isLoading() || searchBar == null) return;
        searchBar.setVisibility(View.VISIBLE);
        if (searchInput == null) return;
        searchInput.requestFocus();
        searchInput.post(() -> {
            if (searchInput == null) return;
            InputMethodManager imm = (InputMethodManager)
                    activity.getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) {
                imm.showSoftInput(searchInput, InputMethodManager.SHOW_IMPLICIT);
            }
            if (searchInput.getText().length() > 0) {
                searchInput.selectAll();
                scheduleRefresh(false);
            }
        });
    }

    void close() {
        if (searchBar == null) return;
        cancelPending();
        searchBar.setVisibility(View.GONE);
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
    }

    void cancelPending() {
        if (searchBar != null) searchBar.removeCallbacks(refreshRunnable);
        refreshPending = false;
    }

    void scheduleRefresh(boolean preserveCurrent) {
        if (!isVisible() || searchBar == null) return;
        searchBar.removeCallbacks(refreshRunnable);
        refreshPending = true;
        refreshPreserve = preserveCurrent;
        searchBar.postDelayed(refreshRunnable, 160L);
    }

    void refreshIfVisible() {
        if (isVisible() && searchInput != null && searchInput.length() > 0) {
            scheduleRefresh(true);
        }
    }

    private void refreshNow(boolean preserveCurrent) {
        if (!isVisible() || !host.hasDocument() || searchInput == null) return;
        String newQuery = searchInput.getText().toString();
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
        if (!isVisible() || searchInput == null) return;
        String currentQuery = searchInput.getText().toString();
        if (currentQuery.isEmpty()) return;
        if (!currentQuery.equals(query)) {
            cancelPending();
            refreshNow(false);
            return;
        }
        if (host.showsTextEditor() || !isWebMode()) {
            if (matches.isEmpty()) return;
            int size = matches.size();
            if (currentIndex < 0) {
                currentIndex = 0;
            } else {
                currentIndex = forward
                        ? (currentIndex + 1) % size
                        : (currentIndex - 1 + size) % size;
            }
            boolean editorMode = host.showsTextEditor();
            applyHighlights(editorMode);
            updateCount();
            scrollToMatch(editorMode);
        } else {
            ObservableWebView view = host.webView();
            if (view != null) {
                host.clearDocumentUserScrollState();
                view.findNext(forward);
            }
        }
    }

    void onFindResult(boolean isDoneCounting, int activeMatchOrdinal,
                      int numberOfMatches) {
        if (!isDoneCounting || !isVisible() || !isWebMode()) return;
        String currentQuery = searchInput == null ? "" : searchInput.getText().toString();
        if (currentQuery.isEmpty() || !currentQuery.equals(query)) return;
        if (searchCount != null) {
            if (numberOfMatches <= 0) {
                searchCount.setText("0/0");
            } else {
                searchCount.setText((activeMatchOrdinal + 1) + "/" + numberOfMatches);
            }
        }
    }

    void onPageFinished(WebView view) {
        if (view == null || !isVisible() || !isWebMode() || searchInput == null) return;
        String currentQuery = searchInput.getText().toString();
        if (currentQuery.isEmpty()) return;
        query = currentQuery;
        webMode = true;
        matches.clear();
        currentIndex = -1;
        if (searchCount != null) searchCount.setText("…");
        host.clearDocumentUserScrollState();
        view.clearMatches();
        view.findAllAsync(currentQuery);
    }
}
