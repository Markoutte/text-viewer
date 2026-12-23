package com.markoutte.textviewer;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.Layout;
import android.text.Selection;
import android.text.Spannable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.TextWatcher;
import android.text.method.LinkMovementMethod;
import android.text.style.BackgroundColorSpan;
import android.text.style.ClickableSpan;
import android.text.style.DynamicDrawableSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.ImageSpan;
import android.text.style.StyleSpan;
import android.view.ActionMode;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.Menu;
import android.view.MenuItem;
import android.view.MotionEvent;
import android.view.PixelCopy;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewConfiguration;
import android.view.ViewTreeObserver;
import android.view.WindowInsets;
import android.view.WindowInsetsAnimation;
import android.view.WindowInsetsController;
import android.view.VelocityTracker;
import android.view.Window;
import android.view.animation.DecelerateInterpolator;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.webkit.MimeTypeMap;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.webkit.JavascriptInterface;
import android.widget.FrameLayout;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.OverScroller;
import android.widget.PopupMenu;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Calendar;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;

/** Editor mode toggling, scroll anchoring and editor fling gestures. */
final class EditorModeController {

    private final ViewerActivity activity;

    EditorModeController(ViewerActivity activity) {
        this.activity = activity;
    }

    void installEditorFling() {
        final int touchSlop = ViewConfiguration.get(activity).getScaledTouchSlop();
        final int minFling = ViewConfiguration.get(activity).getScaledMinimumFlingVelocity();
        final int maxFling = ViewConfiguration.get(activity).getScaledMaximumFlingVelocity();
        activity.editor.setOnTouchListener((v, event) -> {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                cancelEditorFling();
                if (activity.editorVelocityTracker != null) activity.editorVelocityTracker.recycle();
                activity.editorVelocityTracker = VelocityTracker.obtain();
                activity.editorVelocityTracker.addMovement(event);
                activity.editorActivePointerId = event.getPointerId(0);
                activity.editorDownY = event.getY();
                activity.editorDragStarted = false;
                return false;
            }
            if (action == MotionEvent.ACTION_MOVE) {
                if (activity.editorVelocityTracker != null) {
                    activity.editorVelocityTracker.addMovement(event);
                    int index = event.findPointerIndex(activity.editorActivePointerId);
                    if (index >= 0
                            && Math.abs(event.getY(index) - activity.editorDownY) > touchSlop) {
                        activity.editorDragStarted = true;
                    }
                }
                return false;
            }
            if (action == MotionEvent.ACTION_UP) {
                if (activity.editorVelocityTracker != null) {
                    activity.editorVelocityTracker.addMovement(event);
                    if (activity.editorDragStarted) {
                        activity.editorVelocityTracker.computeCurrentVelocity(1000, maxFling);
                        float velocityY = activity.editorVelocityTracker.getYVelocity(
                                activity.editorActivePointerId);
                        if (Math.abs(velocityY) >= minFling) {
                            startEditorFling(velocityY);
                        }
                    }
                    activity.editorVelocityTracker.recycle();
                    activity.editorVelocityTracker = null;
                }
                activity.editorActivePointerId = MotionEvent.INVALID_POINTER_ID;
                activity.editorDragStarted = false;
                if (activity.markdownToolbarController.isShown()) {
                    v.post(activity.markdownToolbarController::syncHeadingFromCursor);
                }
                return false;
            }
            if (action == MotionEvent.ACTION_CANCEL) {
                if (activity.editorVelocityTracker != null) {
                    activity.editorVelocityTracker.recycle();
                    activity.editorVelocityTracker = null;
                }
                activity.editorActivePointerId = MotionEvent.INVALID_POINTER_ID;
                activity.editorDragStarted = false;
            }
            return false;
        });
    }

    private final Runnable editorFlingRunnable = new Runnable() {
        @Override
        public void run() {
            if (!activity.editorFlingActive || activity.editorFlingScroller == null || activity.editor == null) return;
            if (!activity.editorFlingScroller.computeScrollOffset()) {
                activity.editorFlingActive = false;
                return;
            }
            int x = activity.editorFlingScroller.getCurrX();
            int y = activity.editorFlingScroller.getCurrY();
            if (activity.editor.getScrollX() != x || activity.editor.getScrollY() != y) {
                activity.editor.scrollTo(x, y);
                if (activity.editorLayout != null) activity.editorLayout.invalidate();
            }
            activity.editor.postOnAnimation(editorFlingRunnable);
        }
    };

    void startEditorFling(float velocityY) {
        if (activity.editor == null) return;
        Layout layout = activity.editor.getLayout();
        if (layout == null) return;
        int padding = activity.editor.getTotalPaddingTop() + activity.editor.getTotalPaddingBottom();
        int maxY = Math.max(0, layout.getHeight() - (activity.editor.getHeight() - padding));
        if (maxY <= 0 || activity.editor.getLayout() == null) return;
        if (activity.editorFlingScroller == null) {
            activity.editorFlingScroller = new OverScroller(activity);
        } else {
            activity.editorFlingScroller.abortAnimation();
        }
        int startY = Math.max(0, Math.min(maxY, activity.editor.getScrollY()));
        activity.editorFlingScroller.fling(activity.editor.getScrollX(), startY, 0,
                -Math.round(velocityY), 0, 0, 0, maxY);
        activity.editorFlingActive = true;
        activity.editor.removeCallbacks(editorFlingRunnable);
        activity.editor.postOnAnimation(editorFlingRunnable);
    }

    void cancelEditorFling() {
        if (!activity.editorFlingActive && activity.editorFlingScroller == null) return;
        activity.editorFlingActive = false;
        if (activity.editorFlingScroller != null) activity.editorFlingScroller.abortAnimation();
        if (activity.editor != null) activity.editor.removeCallbacks(editorFlingRunnable);
    }

    class ToggleScrollAnchor {
        final String webAnchorJson;
        final String editorAnchorJson;
        final float ratio;

        ToggleScrollAnchor(String webAnchorJson, String editorAnchorJson, float ratio) {
            this.webAnchorJson = webAnchorJson;
            this.editorAnchorJson = editorAnchorJson;
            this.ratio = clampRatio(ratio);
        }
    }

    interface ToggleAnchorCallback {
        void onAnchor(ToggleScrollAnchor anchor);
    }

    void toggleEditor() {
        AppLog.log("VIEW", "toggleEditor start activity.editing=" + activity.editing
                + " activity.kind=" + activity.kind + " activity.loaded=" + (activity.loaded != null)
                + " activity.saving=" + activity.saving + " pending=" + activity.modeTogglePending
                + " webVisible=" + (activity.webView != null
                && activity.webView.getVisibility() == View.VISIBLE));
        if (activity.loaded == null || activity.saving || activity.modeTogglePending) return;
        activity.imagePreviewController.close();
        if (!activity.canToggleMode()) {
            AppLog.log("VIEW", "toggleEditor cannot toggle mode");
            return;
        }
        if (!activity.editing && !activity.loadedEditable) {
            PillNotifications.makeText(activity, R.string.edit_unavailable, PillNotifications.LENGTH_LONG).show();
            return;
        }
        if (!activity.editing) activity.ensureEditorInitialized();
        if (activity.editing && !activity.refreshDraftPreview()) {
            AppLog.log("VIEW", "toggleEditor activity.refreshDraftPreview failed");
            return;
        }
        if (activity.webView != null && activity.webView.getVisibility() == View.VISIBLE
                && (activity.isPreviewActive() || activity.isHexEditing())) {
            AppLog.log("VIEW", "toggleEditor source=web preview=" + activity.isPreviewActive()
                    + " hex=" + activity.isHexEditing() + " scrollY=" + activity.webView.getScrollY()
                    + " viewport=" + activity.webView.getHeight());
            captureWebToggleAnchor(this::performToggleEditor);
            return;
        }
        String editorAnchor = buildEditorAnchorJson();
        float ratio = captureCurrentScrollRatio();
        AppLog.log("VIEW", "toggleEditor source=activity.editor editorScrollY="
                + (activity.editor != null ? activity.editor.getScrollY() : -1)
                + " editorViewport=" + (activity.editor != null ? activity.editor.getHeight() : -1)
                + " editorAnchor=" + (editorAnchor == null ? "null"
                : truncateForLog(editorAnchor, 700)) + " ratio=" + ratio);
        performToggleEditor(new ToggleScrollAnchor(null, editorAnchor, ratio));
    }

    float captureCurrentScrollRatio() {
        if (activity.editorLayout != null && activity.editorLayout.getVisibility() == View.VISIBLE
                && activity.showsTextEditor() && activity.editor != null && activity.editor.getLayout() != null) {
            int max = Math.max(0, activity.editor.getLayout().getHeight()
                    + activity.editor.getTotalPaddingTop() + activity.editor.getTotalPaddingBottom()
                    - activity.editor.getHeight());
            return max > 0 ? clampRatio(activity.editor.getScrollY() / (float) max) : 0f;
        }
        if (activity.verticalScroll != null && activity.verticalScroll.getChildCount() > 0) {
            View child = activity.verticalScroll.getChildAt(0);
            int max = Math.max(0, child.getHeight() - activity.verticalScroll.getHeight());
            return max > 0 ? clampRatio(activity.verticalScroll.getScrollY() / (float) max) : 0f;
        }
        return 0f;
    }

    float clampRatio(float value) {
        if (Float.isNaN(value)) return 0f;
        return Math.max(0f, Math.min(1f, value));
    }

    float estimateWebScrollRatio() {
        if (activity.webView == null) return 0f;
        try {
            int contentHeight = activity.webView.getContentHeight();
            if (contentHeight <= 0) return 0f;
            float scale = activity.webView.getScale();
            int contentPx = Math.round(contentHeight * Math.max(0.01f, scale));
            int max = Math.max(0, contentPx - activity.webView.getHeight());
            if (max <= 0) return 0f;
            return clampRatio(activity.webView.getScrollY() / (float) max);
        } catch (Exception ignored) {
            return 0f;
        }
    }

    void rememberPreviewViewport(String anchorJson) {
        if (anchorJson == null) return;
        try {
            JSONObject saved = new JSONObject(anchorJson);
            double viewport = saved.optDouble("viewportHeight", 0);
            if (viewport > 0) activity.lastPreviewCssViewportHeight = (float) viewport;
        } catch (Exception ignored) {
            // Keep the previous viewport value.
        }
    }

    float previewCssScale() {
        if (activity.lastPreviewCssViewportHeight > 0f && activity.webView != null
                && activity.webView.getHeight() > 0) {
            return activity.webView.getHeight() / activity.lastPreviewCssViewportHeight;
        }
        return Math.max(0.01f, activity.getResources().getDisplayMetrics().density);
    }

    float parseAnchorRatio(String anchorJson, float fallback) {
        if (anchorJson == null) return fallback;
        try {
            JSONObject saved = new JSONObject(anchorJson);
            double ratio = saved.optDouble("ratio", Double.NaN);
            if (Double.isNaN(ratio)) return fallback;
            return clampRatio((float) ratio);
        } catch (Exception ignored) {
            return fallback;
        }
    }

    String truncateForLog(String value, int max) {
        if (value == null) return "null";
        return value.length() <= max ? value : value.substring(0, max) + "…";
    }

    void captureWebToggleAnchor(final ToggleAnchorCallback callback) {
        if (activity.webView == null) {
            AppLog.log("VIEW", "webAnchor no activity.webView");
            callback.onAnchor(new ToggleScrollAnchor(null, null,
                    captureCurrentScrollRatio()));
            return;
        }
        activity.modeTogglePending = true;
        final int token = ++activity.modeToggleToken;
        final boolean[] handled = {false};
        final Runnable fallback = () -> {
            if (handled[0] || !activity.modeTogglePending || token != activity.modeToggleToken) return;
            handled[0] = true;
            activity.modeTogglePending = false;
            float ratio = estimateWebScrollRatio();
            AppLog.log("VIEW", "webAnchor timeout fallback ratio=" + ratio);
            callback.onAnchor(new ToggleScrollAnchor(null, null, ratio));
        };
        activity.webView.postDelayed(fallback, 600L);
        try {
            AppLog.log("VIEW", "webAnchor capture request");
            activity.webView.evaluateJavascript(ReloadAnchorScripts.CAPTURE, value -> {
                if (handled[0] || !activity.modeTogglePending || token != activity.modeToggleToken) {
                    AppLog.log("VIEW", "webAnchor callback ignored");
                    return;
                }
                handled[0] = true;
                activity.modeTogglePending = false;
                String anchorJson = DocumentSupport.decodeEvaluateString(value);
                rememberPreviewViewport(anchorJson);
                float ratio = parseAnchorRatio(anchorJson, estimateWebScrollRatio());
                AppLog.log("VIEW", "webAnchor captured ratio=" + ratio
                        + " json=" + truncateForLog(anchorJson, 900));
                callback.onAnchor(new ToggleScrollAnchor(anchorJson, null, ratio));
            });
        } catch (Exception e) {
            AppLog.log("VIEW", "webAnchor capture error=" + e);
            fallback.run();
        }
    }

    String cleanAnchorText(String line) {
        if (line == null) return "";
        String cleaned = line.trim();
        while (cleaned.startsWith(">")) cleaned = cleaned.substring(1).trim();
        cleaned = cleaned.replaceFirst("^#{1,6}\\s*", "");
        cleaned = cleaned.replaceFirst("^(?:[-*+]|\\d+\\.)\\s+", "");
        cleaned = cleaned.replaceFirst("^\\[[ xX]\\]\\s*", "");
        cleaned = cleaned.replaceAll("\\$\\$[^$]*\\$\\$", " ");
        cleaned = cleaned.replaceAll("\\$[^$]*\\$", " ");
        cleaned = cleaned.replaceAll("\\\\\\(.*?\\\\\\)", " ");
        cleaned = cleaned.replaceAll("\\\\\\[.*?\\\\\\]", " ");
        cleaned = cleaned.replaceAll("!\\[([^\\]]*)\\]\\([^)]*\\)", "$1");
        cleaned = cleaned.replaceAll("\\[([^\\]]+)\\]\\([^)]*\\)", "$1");
        cleaned = cleaned.replaceAll("`([^`]*)`", "$1");
        cleaned = cleaned.replaceAll("(\\*\\*|__)(.*?)\\1", "$2");
        cleaned = cleaned.replaceAll("(\\*|_)(.*?)\\1", "$2");
        cleaned = cleaned.replaceAll("~~(.*?)~~", "$1");
        cleaned = cleaned.replaceAll("<[^>]+>", "");
        cleaned = cleaned.replace("&nbsp;", " ");
        return cleaned.replaceAll("\\s+", " ").trim();
    }

    String buildEditorAnchorJson() {
        if (activity.editor == null || !activity.showsTextEditor() || activity.editor.getLayout() == null) return null;
        try {
            Layout layout = activity.editor.getLayout();
            CharSequence content = activity.editor.getText();
            if (layout == null || content == null) return null;
            int scrollY = activity.editor.getScrollY();
            int paddingTop = activity.editor.getTotalPaddingTop();
            int paddingBottom = activity.editor.getTotalPaddingBottom();
            int height = activity.editor.getHeight();
            int layoutHeight = Math.max(0, layout.getHeight());
            int max = Math.max(0, layoutHeight + paddingTop + paddingBottom - height);
            int firstLine = layout.getLineForVertical(Math.max(0,
                    Math.min(Math.max(0, layoutHeight - 1), scrollY - paddingTop)));
            JSONArray anchors = new JSONArray();
            int lineCount = layout.getLineCount();
            for (int line = firstLine; line < lineCount && anchors.length() < 8; line++) {
                int start = layout.getLineStart(line);
                int end = layout.getLineEnd(line);
                if (end <= start) continue;
                String raw = content.subSequence(start, end).toString();
                String cleaned = cleanAnchorText(raw);
                if (cleaned.length() < 2) continue;
                int top = paddingTop + layout.getLineTop(line) - scrollY;
                if (anchors.length() > 0 && top > height + 120) break;
                JSONObject item = new JSONObject();
                String trimmedRaw = raw.trim();
                String kind = trimmedRaw.matches("^#{1,6}\\s+.*") ? "heading" : "block";
                item.put("kind", kind);
                item.put("index", -1);
                item.put("id", "");
                item.put("text", cleaned);
                item.put("alt", "");
                float scale = previewCssScale();
                item.put("top", top / Math.max(0.01f, scale));
                anchors.put(item);
            }
            if (anchors.length() == 0) return null;
            JSONObject saved = new JSONObject();
            float scale = previewCssScale();
            saved.put("scrollX", 0);
            saved.put("scrollY", scrollY / Math.max(0.01f, scale));
            saved.put("ratio", captureCurrentScrollRatio());
            saved.put("docHeight", (layoutHeight + paddingTop + paddingBottom)
                    / Math.max(0.01f, scale));
            saved.put("viewportHeight", height / Math.max(0.01f, scale));
            saved.put("anchors", anchors);
            String result = saved.toString();
            AppLog.log("VIEW", "editorAnchor built count=" + anchors.length()
                    + " scrollY=" + scrollY + " layoutHeight=" + layoutHeight
                    + " viewport=" + height + " json=" + truncateForLog(result, 900));
            return result;
        } catch (Exception e) {
            AppLog.log("VIEW", "editorAnchor error=" + e);
            return null;
        }
    }

    String normalizeAnchorForMatch(String text) {
        if (text == null) return "";
        StringBuilder builder = new StringBuilder(text.length());
        boolean lastSpace = true;
        for (int i = 0; i < text.length(); i++) {
            char c = Character.toLowerCase(text.charAt(i));
            if (Character.isLetterOrDigit(c)) {
                builder.append(c);
                lastSpace = false;
            } else if (!lastSpace) {
                builder.append(' ');
                lastSpace = true;
            }
        }
        int length = builder.length();
        while (length > 0 && builder.charAt(length - 1) == ' ') length--;
        builder.setLength(length);
        return builder.toString();
    }

    int findAnchorOffsetInSource(String source, String anchorText) {
        if (source == null || source.isEmpty() || anchorText == null) return -1;
        String needle = normalizeAnchorForMatch(anchorText);
        if (needle.isEmpty()) return -1;
        StringBuilder normalized = new StringBuilder(source.length());
        java.util.ArrayList<Integer> offsets = new java.util.ArrayList<>();
        boolean lastSpace = true;
        int length = source.length();
        for (int i = 0; i < length; i++) {
            char c = source.charAt(i);
            if (c == '\\' && i + 1 < length) {
                char next = source.charAt(i + 1);
                if ("\\`*_{}[]()#+-.!~|<>".indexOf(next) >= 0) {
                    i++;
                    c = next;
                }
            }
            if (c == '$') {
                if (i + 1 < length && source.charAt(i + 1) == '$') {
                    int close = source.indexOf("$$", i + 2);
                    if (close > i) {
                        i = close + 1;
                        continue;
                    }
                }
                int close = source.indexOf('$', i + 1);
                if (close > i) {
                    i = close;
                    continue;
                }
            }
            if (c == '\\' && i + 1 < length
                    && (source.charAt(i + 1) == '(' || source.charAt(i + 1) == '[')) {
                String closeToken = source.charAt(i + 1) == '(' ? "\\)" : "\\]";
                int close = source.indexOf(closeToken, i + 2);
                if (close > i) {
                    i = close + 1;
                    continue;
                }
            }
            if (c == '<' && i + 1 < length) {
                char next = source.charAt(i + 1);
                if (Character.isLetter(next) || next == '/' || next == '!') {
                    int close = source.indexOf('>', i + 1);
                    if (close > i) {
                        i = close;
                        continue;
                    }
                }
            }
            if (c == ']' && i + 1 < length && source.charAt(i + 1) == '(') {
                int depth = 1;
                int j = i + 2;
                while (j < length && depth > 0) {
                    char ch = source.charAt(j);
                    if (ch == '(') depth++;
                    else if (ch == ')') depth--;
                    j++;
                }
                i = j - 1;
                continue;
            }
            if (c == '!' && i + 1 < length && source.charAt(i + 1) == '[') {
                continue;
            }
            char lower = Character.toLowerCase(c);
            if (Character.isLetterOrDigit(lower)) {
                normalized.append(lower);
                offsets.add(i);
                lastSpace = false;
            } else if ("*_~`#[]!>|".indexOf(c) < 0 && !lastSpace) {
                normalized.append(' ');
                offsets.add(i);
                lastSpace = true;
            }
        }
        String haystack = normalized.toString();
        int index = haystack.indexOf(needle);
        if (index < 0 && needle.length() > 90) {
            String shorter = needle.substring(0, 90);
            int cut = shorter.lastIndexOf(' ');
            if (cut > 20) shorter = shorter.substring(0, cut);
            index = haystack.indexOf(shorter);
        }
        if (index < 0) return -1;
        return offsets.get(index);
    }

    int resolveEditorAnchorFromWebJson(String anchorJson, Layout layout) {
        if (anchorJson == null || layout == null || activity.editor == null) return -1;
        CharSequence content = activity.editor.getText();
        if (content == null) return -1;
        String source = content.toString();
        int paddingTop = activity.editor.getTotalPaddingTop();
        int max = Math.max(0, layout.getHeight() + paddingTop
                + activity.editor.getTotalPaddingBottom() - activity.editor.getHeight());
        try {
            JSONObject saved = new JSONObject(anchorJson);
            JSONArray anchors = saved.optJSONArray("anchors");
            if (anchors == null) {
                AppLog.log("VIEW", "anchorToEditor no anchors json");
                return -1;
            }
            double viewportCss = saved.optDouble("viewportHeight", 0);
            if (viewportCss > 0) activity.lastPreviewCssViewportHeight = (float) viewportCss;
            float cssScale = viewportCss > 0
                    ? activity.editor.getHeight() / (float) viewportCss
                    : activity.getResources().getDisplayMetrics().density;
            if (cssScale <= 0.01f) cssScale = activity.getResources().getDisplayMetrics().density;
            for (int i = 0; i < anchors.length(); i++) {
                JSONObject anchor = anchors.optJSONObject(i);
                if (anchor == null) continue;
                String text = anchor.optString("text", "");
                if (text == null || text.trim().isEmpty()) continue;
                int offset = findAnchorOffsetInSource(source, text);
                int topCss = anchor.optInt("top", 0);
                int top = Math.round(topCss * cssScale);
                if (offset < 0) {
                    AppLog.log("VIEW", "anchorToEditor try index=" + i
                            + " activity.kind=" + anchor.optString("kind", "")
                            + " top=" + topCss + " topPx=" + top
                            + " text=" + truncateForLog(text, 80)
                            + " offset=-1");
                    continue;
                }
                offset = Math.max(0, Math.min(source.length(), offset));
                int line = layout.getLineForOffset(offset);
                int target = paddingTop + layout.getLineTop(line) - top;
                int clamped = Math.max(0, Math.min(max, target));
                AppLog.log("VIEW", "anchorToEditor match index=" + i
                        + " activity.kind=" + anchor.optString("kind", "")
                        + " top=" + topCss + " topPx=" + top
                        + " scale=" + cssScale
                        + " text=" + truncateForLog(text, 80)
                        + " offset=" + offset + " line=" + line
                        + " lineTop=" + layout.getLineTop(line)
                        + " target=" + clamped);
                return clamped;
            }
            AppLog.log("VIEW", "anchorToEditor no matching anchor in activity.editor");
        } catch (Exception e) {
            AppLog.log("VIEW", "anchorToEditor error=" + e);
            return -1;
        }
        return -1;
    }

    void performToggleEditor(ToggleScrollAnchor anchor) {
        if (activity.loaded == null || activity.saving) return;
        AppLog.log("VIEW", "performToggle anchorWebLen="
                + (anchor.webAnchorJson == null ? 0 : anchor.webAnchorJson.length())
                + " anchorEditorLen="
                + (anchor.editorAnchorJson == null ? 0 : anchor.editorAnchorJson.length())
                + " ratio=" + anchor.ratio + " editingBefore=" + activity.editing);
        cancelEditorFling();
        activity.cancelRestoreScrollAnimation();
        activity.pendingToggleWebRatio = -1f;
        activity.pendingToggleWebAnchorJson = null;
        activity.pendingToggleWebGeneration = -1;
        activity.pendingToggleWebApplied = false;
        final int generation = ++activity.toggleScrollGeneration;
        activity.editing = !activity.editing;
        activity.saveCurrentDocumentMode();
        activity.fontSettings.loadForCurrentMode();
        activity.applyFontSettings();
        activity.previewLoaded = false;
        if (!activity.editing) {
            ((android.view.inputmethod.InputMethodManager)
                    activity.getSystemService(Context.INPUT_METHOD_SERVICE))
                    .hideSoftInputFromWindow(activity.editor.getWindowToken(), 0);
        }
        activity.resetHeader();
        activity.renderContent(true);
        AppLog.log("VIEW", "performToggle afterRender activity.editing=" + activity.editing
                + " activity.showsTextEditor=" + activity.showsTextEditor()
                + " previewActive=" + activity.isPreviewActive()
                + " hexEditing=" + activity.isHexEditing()
                + " webVisible=" + (activity.webView != null
                && activity.webView.getVisibility() == View.VISIBLE));
        if (activity.showsTextEditor()) {
            applyToggleAnchorToEditor(anchor, generation);
        } else if (activity.webView != null && activity.webView.getVisibility() == View.VISIBLE) {
            activity.pendingToggleWebRatio = clampRatio(anchor.ratio);
            activity.pendingToggleWebAnchorJson = anchor.editorAnchorJson;
            activity.pendingToggleWebGeneration = generation;
            activity.pendingToggleWebApplied = false;
            activity.pendingToggleGestureBaseline = SystemClock.uptimeMillis();
            waitAndApplyWebToggle(anchor.ratio, anchor.editorAnchorJson, generation, 0);
        } else {
            applyPlainScrollRatio(anchor.ratio, generation, 0);
        }
        activity.searchController.refreshIfVisible();
    }

    void applyToggleAnchorToEditor(final ToggleScrollAnchor anchor,
                                           final int generation) {
        if (activity.editor == null) return;
        final int[] attempts = {0};
        final Runnable[] apply = new Runnable[1];
        apply[0] = () -> {
            if (activity.destroyed || generation != activity.toggleScrollGeneration || !activity.showsTextEditor()) {
                return;
            }
            Layout layout = activity.editor.getLayout();
            if (layout == null || activity.editor.getHeight() <= 0 || layout.getHeight() <= 0) {
                if (attempts[0]++ < 30) activity.editor.postDelayed(apply[0], 30L);
                return;
            }
            int target = -1;
            if (anchor.webAnchorJson != null) {
                target = resolveEditorAnchorFromWebJson(anchor.webAnchorJson, layout);
            }
            int max = Math.max(0, layout.getHeight()
                    + activity.editor.getTotalPaddingTop() + activity.editor.getTotalPaddingBottom()
                    - activity.editor.getHeight());
            if (target < 0) {
                target = Math.round(max * clampRatio(anchor.ratio));
                AppLog.log("VIEW", "activity.editorScroll using ratio fallback target=" + target
                        + " max=" + max + " ratio=" + anchor.ratio);
            }
            int finalTarget = Math.max(0, Math.min(max, target));
            int before = activity.editor.getScrollY();
            activity.editor.scrollTo(0, finalTarget);
            AppLog.log("VIEW", "activity.editorScroll before=" + before + " after="
                    + activity.editor.getScrollY() + " target=" + finalTarget
                    + " max=" + max + " layoutHeight=" + layout.getHeight()
                    + " viewport=" + activity.editor.getHeight());
        };
        Layout layout = activity.editor.getLayout();
        if (generation == activity.toggleScrollGeneration && activity.showsTextEditor()
                && layout != null && activity.editor.getHeight() > 0 && layout.getHeight() > 0) {
            apply[0].run();
        } else {
            activity.editor.post(apply[0]);
        }
    }

    void waitAndApplyWebToggle(final float ratio, final String anchorJson,
                                       final int generation, final int attempts) {
        if (activity.destroyed || generation != activity.toggleScrollGeneration || activity.webView == null) {
            return;
        }
        if (!(activity.isPreviewActive() || activity.isHexEditing())) return;
        if (!activity.previewPageReady) {
            if (attempts == 0) {
                AppLog.log("VIEW", "webToggle waiting pageReady ratio=" + ratio
                        + " anchorLen=" + (anchorJson == null ? 0 : anchorJson.length()));
            }
            if (attempts < 80) {
                activity.webView.postDelayed(() -> waitAndApplyWebToggle(ratio, anchorJson,
                        generation, attempts + 1), 50L);
            } else {
                AppLog.log("VIEW", "webToggle pageReady timeout attempts=" + attempts);
            }
            return;
        }
        if (activity.pendingToggleWebGeneration == generation && activity.pendingToggleWebApplied) {
            AppLog.log("VIEW", "webToggle already applied generation=" + generation);
            return;
        }
        if (activity.pendingToggleWebGeneration == generation) {
            activity.pendingToggleWebApplied = true;
        }
        AppLog.log("VIEW", "webToggle applying attempts=" + attempts
                + " ratio=" + ratio + " anchorLen="
                + (anchorJson == null ? 0 : anchorJson.length()));
        applyToggleAnchorToWeb(anchorJson, ratio);
    }

    void applyToggleAnchorToWeb(String anchorJson, float ratio) {
        if (activity.webView == null) return;
        if (anchorJson != null && !anchorJson.isEmpty()) {
            try {
                AppLog.log("VIEW", "webAnchor apply json="
                        + truncateForLog(anchorJson, 900) + " scrollYBefore="
                        + activity.webView.getScrollY());
                activity.webView.evaluateJavascript(ReloadAnchorScripts.apply(anchorJson), value -> {
                    AppLog.log("VIEW", "webAnchor apply result=" + value
                            + " scrollYAfter=" + (activity.webView != null
                            ? activity.webView.getScrollY() : -1));
                    if (activity.destroyed) return;
                    if ("false".equals(value) && activity.webView != null
                            && (activity.isPreviewActive() || activity.isHexEditing())) {
                        AppLog.log("VIEW", "webAnchor apply failed -> ratio fallback="
                                + ratio);
                        applyWebScrollRatioScript(ratio);
                    }
                });
                return;
            } catch (Exception e) {
                AppLog.log("VIEW", "webAnchor apply error=" + e);
            }
        }
        AppLog.log("VIEW", "webScroll applying ratio=" + ratio);
        applyWebScrollRatioScript(ratio);
    }

    void scheduleToggleWebRealign(final String anchorJson, final float ratio,
                                          final int generation, final long gestureBaseline,
                                          final long delayMs) {
        if (activity.webView == null) return;
        activity.webView.postDelayed(() -> {
            if (activity.destroyed || generation != activity.toggleScrollGeneration || activity.webView == null) return;
            if (!(activity.isPreviewActive() || activity.isHexEditing())) return;
            if (activity.lastUserGestureTime > gestureBaseline) return;
            AppLog.log("VIEW", "webAnchor realign delay=" + delayMs
                    + " scrollY=" + activity.webView.getScrollY());
            applyToggleAnchorToWeb(anchorJson, ratio);
        }, delayMs);
    }

    void applyWebScrollRatioScript(float ratio) {
        if (activity.webView == null) return;
        String value = String.format(Locale.US, "%.6f", clampRatio(ratio));
        String script = "(function(){var d=document.documentElement,b=document.body;"
                + "var h=Math.max(d?d.scrollHeight:0,b?b.scrollHeight:0);"
                + "var v=window.innerHeight||(d?d.clientHeight:0)||0;"
                + "var m=Math.max(0,h-v);var y=Math.round(m*" + value + ");"
                + "var s=window.__appRestoreScrollState;"
                + "if(s){s.active=false;if(s.raf)cancelAnimationFrame(s.raf);}"
                + "window.__appRestoreScrollState=null;"
                + "window.scrollTo(0,y);if(d)d.scrollTop=y;if(b)b.scrollTop=y;"
                + "return y;})()";
        try {
            activity.webView.evaluateJavascript(script, callbackValue ->
                    AppLog.log("VIEW", "webScroll ratio=" + ratio
                            + " result=" + callbackValue + " scrollY="
                            + (activity.webView != null ? activity.webView.getScrollY() : -1)));
        } catch (Exception e) {
            AppLog.log("VIEW", "webScroll error=" + e);
        }
    }

    void applyPlainScrollRatio(final float ratio, final int generation,
                                       final int attempts) {
        if (activity.destroyed || generation != activity.toggleScrollGeneration || activity.verticalScroll == null) return;
        View child = activity.verticalScroll.getChildCount() > 0
                ? activity.verticalScroll.getChildAt(0) : activity.contentView;
        if (child == null || child.getHeight() <= activity.verticalScroll.getHeight()) {
            if (attempts < 30) {
                activity.verticalScroll.postDelayed(
                        () -> applyPlainScrollRatio(ratio, generation, attempts + 1), 30L);
            }
            return;
        }
        int max = Math.max(0, child.getHeight() - activity.verticalScroll.getHeight());
        activity.verticalScroll.scrollTo(0, Math.round(max * clampRatio(ratio)));
    }

    public final class PreviewLinksBridge {
        @JavascriptInterface
        public void openLink(String href) {
            activity.cancelPendingToolbarTapToggle();
            activity.runOnUiThread(() -> activity.openMarkdownLink(href));
        }

        @JavascriptInterface
        public void open(String href) {
            activity.cancelPendingToolbarTapToggle();
            activity.runOnUiThread(() -> activity.openMarkdownLink(href));
        }

        @JavascriptInterface
        public void openImage(String src, String title) {
            activity.cancelPendingToolbarTapToggle();
            activity.runOnUiThread(() -> activity.imagePreviewController.openMarkdownImage(src, title));
        }
    }

    public final class MarkdownTasksBridge {
        @JavascriptInterface
        public void toggle(int line, boolean checked) {
            activity.cancelPendingToolbarTapToggle();
            activity.runOnUiThread(() -> activity.toggleMarkdownTask(line, checked));
        }
    }

    public final class TodoEditorBridge {
        @JavascriptInterface
        public double headerHeightCss() {
            return activity.headerScrollController.headerVisibleCssHeight;
        }

        @JavascriptInterface
        public void update(String text) {
            activity.cancelPendingToolbarTapToggle();
            activity.runOnUiThread(() -> activity.updateTodoText(text));
        }

        @JavascriptInterface
        public void page(boolean open) {
            activity.cancelPendingToolbarTapToggle();
            activity.runOnUiThread(() -> activity.todoDocumentController.setSubpageOpen(open));
        }

        @JavascriptInterface
        public void composer(boolean open) {
            activity.runOnUiThread(() -> activity.todoDocumentController.setComposerOpen(open));
        }

        @JavascriptInterface
        public void log(String message) {
            if (message != null) AppLog.log("TODO", message);
        }

        @JavascriptInterface
        public void cardMenu(int line, boolean completed, String dueDate) {
            activity.cancelPendingToolbarTapToggle();
            activity.runOnUiThread(() -> activity.todoDocumentController.showCardMenu(line, completed, dueDate));
        }

        @JavascriptInterface
        public void pickDate(String key, String current) {
            activity.cancelPendingToolbarTapToggle();
            activity.runOnUiThread(() -> activity.todoDocumentController.showDatePicker(key, current));
        }

        @JavascriptInterface
        public void focusInput() {
            activity.cancelPendingToolbarTapToggle();
            AppLog.log("TODO", "composer focusInput bridge");
            activity.runOnUiThread(activity.todoDocumentController::focusInput);
        }

        @JavascriptInterface
        public void hideInput() {
            AppLog.log("TODO", "composer hideInput bridge");
            activity.runOnUiThread(() -> {
                if (activity.destroyed || activity.webView == null) return;
                activity.todoDocumentController.hideKeyboard();
            });
        }
    }

}
