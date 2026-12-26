package com.markoutte.textviewer;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.Editable;
import android.text.Layout;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.LineHeightSpan;
import android.text.style.StyleSpan;
import android.view.PixelCopy;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.WindowInsets;
import android.view.inputmethod.InputMethodManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;
import java.util.Arrays;
import java.util.Locale;
import org.json.JSONObject;

/** Typography, reading appearance, zoom anchoring and editor highlighting. */
final class PresentationController {
    private static final java.util.concurrent.Executor HIGHLIGHT_EXECUTOR =
            java.util.concurrent.Executors.newSingleThreadExecutor(runnable -> {
                Thread thread = new Thread(runnable, "editor-highlighter");
                thread.setDaemon(true);
                return thread;
            });

    private final ViewerActivity activity;
    private final EditorTopInsetSpan editorTopInsetSpan = new EditorTopInsetSpan();

    private static final class EditorTopInsetSpan implements LineHeightSpan {
        int extraHeight;

        @Override
        public void chooseHeight(CharSequence text, int start, int end,
                                 int spanstartv, int lineHeight, Paint.FontMetricsInt fm) {
            if (extraHeight <= 0 || start != 0) return;
            fm.ascent -= extraHeight;
            fm.top -= extraHeight;
        }
    }

    PresentationController(ViewerActivity activity) {
        this.activity = activity;
        this.highlightEditor = () -> {
            final int generation = activity.highlightGeneration;
            final String text = activity.editor.getText().toString();
            final SyntaxHighlighter.Language target = activity.language;
            HIGHLIGHT_EXECUTOR.execute(() -> {
                CharSequence highlighted = activity.makeHighlightedText(target, text);
                activity.runOnUiThread(() -> {
                    if (!activity.destroyed && generation == activity.highlightGeneration
                            && activity.syntaxEnabled) {
                        applyEditorHighlight(highlighted);
                    }
                });
            });
        };
    }

    void applyFontSize() {
        float size = activity.fontSettings.fontSize();
        activity.contentView.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, size);
        activity.editor.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, size);
        activity.appliedFontSize = size;
        if (activity.whitespaceLayout != null) activity.whitespaceLayout.refreshLineNumberGutter();
        if (activity.editorLayout != null) activity.editorLayout.refreshLineNumberGutter();
        applyWebTextZoom();
        if (activity.pinching && activity.loaded != null) {
            if (activity.isPreviewActive() || activity.isHexEditing()) schedulePreviewScrollRestore();
            else if (activity.zoomAnchorEditor) activity.editor.post(activity::restoreTextAnchor);
        }
    }

    interface ContentSnapshotCallback {
        void onSnapshot(Bitmap bitmap);
    }

    ImageView buildFontSnapshotView(Bitmap bitmap) {
        if (bitmap == null) return null;
        ImageView view = new ImageView(activity);
        view.setImageBitmap(bitmap);
        view.setScaleType(ImageView.ScaleType.FIT_XY);
        view.setClickable(true);
        view.setFocusable(false);
        return view;
    }

    Bitmap captureContentBitmapSoftware() {
        if (activity.contentArea == null) return null;
        int width = activity.contentArea.getWidth();
        int height = activity.contentArea.getHeight();
        if (width <= 0 || height <= 0) return null;
        try {
            Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bitmap);
            activity.contentArea.draw(canvas);
            return bitmap;
        } catch (Throwable ignored) {
            return null;
        }
    }

    void captureContentBitmapAsync(final ContentSnapshotCallback callback) {
        if (activity.contentArea == null) {
            callback.onSnapshot(null);
            return;
        }
        int width = activity.contentArea.getWidth();
        int height = activity.contentArea.getHeight();
        if (width <= 0 || height <= 0) {
            callback.onSnapshot(null);
            return;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            final Bitmap bitmap;
            try {
                bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            } catch (Throwable ignored) {
                callback.onSnapshot(captureContentBitmapSoftware());
                return;
            }
            final int token = ++activity.fontSnapshotToken;
            int[] location = new int[2];
            activity.contentArea.getLocationInWindow(location);
            Rect source = new Rect(location[0], location[1],
                    location[0] + width, location[1] + height);
            try {
                PixelCopy.request(activity.getWindow(), source, bitmap, result -> {
                    if (activity.destroyed || token != activity.fontSnapshotToken) {
                        if (!bitmap.isRecycled()) bitmap.recycle();
                        return;
                    }
                    if (result == PixelCopy.SUCCESS) {
                        callback.onSnapshot(bitmap);
                    } else {
                        if (!bitmap.isRecycled()) bitmap.recycle();
                        callback.onSnapshot(captureContentBitmapSoftware());
                    }
                }, new Handler(Looper.getMainLooper()));
                return;
            } catch (Throwable ignored) {
                if (!bitmap.isRecycled()) bitmap.recycle();
            }
        }
        callback.onSnapshot(captureContentBitmapSoftware());
    }

    void showFontSnapshot(Bitmap bitmap) {
        if (bitmap == null || activity.contentArea == null) return;
        ImageView view = buildFontSnapshotView(bitmap);
        if (view == null) return;
        activity.fontSnapshotView = view;
        activity.fontSnapshotBitmap = bitmap;
        activity.contentArea.addView(view, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        view.bringToFront();
    }

    void clearFontSnapshot() {
        if (activity.contentArea != null) {
            activity.contentArea.removeCallbacks(activity.fontSnapshotHideRunnable);
            ViewTreeObserver observer = activity.contentArea.getViewTreeObserver();
            if (activity.fontSnapshotPreDrawListener != null && observer != null && observer.isAlive()) {
                observer.removeOnPreDrawListener(activity.fontSnapshotPreDrawListener);
            }
        }
        activity.fontSnapshotPreDrawListener = null;
        ImageView view = activity.fontSnapshotView;
        activity.fontSnapshotView = null;
        if (view != null) {
            if (view.getParent() instanceof ViewGroup) {
                ((ViewGroup) view.getParent()).removeView(view);
            }
            view.setImageDrawable(null);
        }
        Bitmap bitmap = activity.fontSnapshotBitmap;
        activity.fontSnapshotBitmap = null;
        if (bitmap != null && !bitmap.isRecycled()) {
            bitmap.recycle();
        }
    }

    void scheduleFontSnapshotReveal() {
        if (activity.fontSnapshotView == null || activity.contentArea == null) return;
        boolean preview = activity.webView != null && activity.webView.getVisibility() == View.VISIBLE
                && (activity.isPreviewActive() || activity.isHexEditing());
        if (preview) {
            activity.contentArea.removeCallbacks(activity.fontSnapshotHideRunnable);
            activity.contentArea.postDelayed(activity.fontSnapshotHideRunnable, 230L);
            return;
        }
        if (activity.contentArea != null) {
            activity.contentArea.removeCallbacks(activity.fontSnapshotHideRunnable);
        }
        if (activity.fontSnapshotPreDrawListener != null) {
            ViewTreeObserver observer = activity.contentArea.getViewTreeObserver();
            if (observer != null && observer.isAlive()) {
                observer.removeOnPreDrawListener(activity.fontSnapshotPreDrawListener);
            }
            activity.fontSnapshotPreDrawListener = null;
        }
        final ViewTreeObserver observer = activity.contentArea.getViewTreeObserver();
        if (observer == null || !observer.isAlive()) {
            clearFontSnapshot();
            return;
        }
        ViewTreeObserver.OnPreDrawListener listener = new ViewTreeObserver.OnPreDrawListener() {
            @Override
            public boolean onPreDraw() {
                ViewTreeObserver current = activity.contentArea == null ? null
                        : activity.contentArea.getViewTreeObserver();
                if (current != null && current.isAlive()) {
                    current.removeOnPreDrawListener(this);
                }
                if (activity.fontSnapshotPreDrawListener == this) {
                    activity.fontSnapshotPreDrawListener = null;
                }
                clearFontSnapshot();
                return true;
            }
        };
        activity.fontSnapshotPreDrawListener = listener;
        observer.addOnPreDrawListener(listener);
    }

    void applyFontSettingsWithAnchor() {
        long now = SystemClock.uptimeMillis();
        boolean rapid = activity.lastFontSettingsChangeAt > 0
                && now - activity.lastFontSettingsChangeAt < 400L;
        activity.lastFontSettingsChangeAt = now;
        if (rapid) {
            if (activity.fontSnapshotView != null) clearFontSnapshot();
            performFontSettingsWithAnchor();
            return;
        }
        if (activity.fontSnapshotCapturing) return;
        if (activity.fontSnapshotView != null) {
            performFontSettingsWithAnchor();
            scheduleFontSnapshotReveal();
            return;
        }
        if (activity.contentArea == null || activity.contentArea.getWidth() <= 0 || activity.contentArea.getHeight() <= 0) {
            performFontSettingsWithAnchor();
            return;
        }
        activity.fontSnapshotCapturing = true;
        captureContentBitmapAsync(bitmap -> {
            activity.fontSnapshotCapturing = false;
            if (activity.destroyed) {
                if (bitmap != null && !bitmap.isRecycled()) bitmap.recycle();
                return;
            }
            if (bitmap != null && activity.fontSnapshotView == null) {
                showFontSnapshot(bitmap);
            }
            performFontSettingsWithAnchor();
            scheduleFontSnapshotReveal();
        });
    }

    void performFontSettingsWithAnchor() {
        activity.headerScrollController.suppressHeaderDuringFontSettings = true;
        if (activity.contentArea != null) {
            activity.contentArea.removeCallbacks(activity.headerScrollController.endFontSettingsHeaderSuppression);
            activity.contentArea.postDelayed(activity.headerScrollController.endFontSettingsHeaderSuppression, 900L);
        }
        boolean previewAnchor = false;
        boolean textAnchor = false;
        if (activity.loaded != null && !activity.imagePreviewController.isShowing() && activity.contentArea != null
                && activity.contentArea.getWidth() > 0 && activity.contentArea.getHeight() > 0) {
            int[] location = new int[2];
            activity.contentArea.getLocationOnScreen(location);
            float focusX = location[0] + activity.contentArea.getWidth() / 2f;
            float focusY = location[1] + activity.contentArea.getHeight() / 2f;
            if (activity.webView != null && activity.webView.getVisibility() == View.VISIBLE
                    && (activity.isPreviewActive() || activity.isHexEditing())) {
                capturePreviewAnchor(focusX, focusY);
                previewAnchor = activity.previewAnchorValid;
            } else if (activity.showsTextEditor() || !activity.isPreviewActive()) {
                captureFirstVisibleTextLineAnchor();
                textAnchor = activity.zoomAnchorValid && activity.fontTextAnchorValid;
            }
        }
        applyFontSettings();
        if (previewAnchor && activity.webView != null) {
            schedulePreviewScrollRestore();
            activity.webView.postDelayed(previewScrollRestore, 160L);
            activity.webView.postDelayed(() -> activity.previewAnchorValid = false, 500L);
        } else if (textAnchor) {
            if (activity.zoomAnchorEditor && activity.editor != null) {
                activity.editor.post(activity::restoreTextAnchor);
                activity.editor.postDelayed(activity::restoreTextAnchor, 120L);
            } else if (activity.contentView != null) {
                activity.contentView.post(activity::restoreTextAnchor);
                if (activity.verticalScroll != null) {
                    activity.verticalScroll.post(activity::restoreTextAnchor);
                    activity.verticalScroll.postDelayed(activity::restoreTextAnchor, 120L);
                }
            }
            if (activity.contentArea != null) {
                activity.contentArea.postDelayed(() -> {
                    activity.zoomAnchorValid = false;
                    activity.fontTextAnchorValid = false;
                }, 700L);
            }
        }
    }

    Typeface monospaceTypeface() {
        if (activity.jetBrainsMonoTypeface == null) {
            try {
                activity.jetBrainsMonoTypeface = Typeface.createFromAsset(
                        activity.getAssets(), "fonts/JetBrainsMono-Regular.ttf");
            } catch (Exception ignored) {
                activity.jetBrainsMonoTypeface = Typeface.MONOSPACE;
            }
        }
        return activity.jetBrainsMonoTypeface;
    }

    void applyFontSettings() {
        Typeface typeface;
        switch (activity.fontSettings.fontFamily() == null ? FontSettingsStore.FONT_FAMILY_DEFAULT : activity.fontSettings.fontFamily()) {
            case "sans":
                typeface = Typeface.SANS_SERIF;
                break;
            case "serif":
                typeface = Typeface.SERIF;
                break;
            case "monospace":
                typeface = monospaceTypeface();
                break;
            default:
                typeface = monospaceTypeface();
                break;
        }
        if (activity.contentView != null) activity.contentView.setTypeface(typeface);
        if (activity.editor != null) activity.editor.setTypeface(typeface);
        applyTextReadingMetrics();
        applyFontSize();
        applyWebFontSettings();
    }

    void applyTextReadingMetrics() {
        boolean customLineSpacing = activity.fontSettings.lineSpacingPercent() > 0;
        float multiplier = customLineSpacing
                ? Math.max(1.0f, activity.fontSettings.lineSpacingPercent() / 100f) : 1f;
        boolean customMargin = activity.fontSettings.pageMarginDp() > 0;
        int customHorizontal = customMargin ? activity.dp(activity.fontSettings.pageMarginDp()) : 0;
        int header = activity.headerScrollController.headerFullHeight > 0 ? activity.headerScrollController.headerFullHeight
                : (activity.headerView != null ? activity.headerView.getHeight() : 0);
        if (header <= 0) header = activity.dp(56);
        if (activity.contentView != null) {
            if (customLineSpacing) {
                activity.contentView.setLineSpacing(0f, multiplier);
            } else {
                activity.contentView.setLineSpacing(activity.baseContentLineSpacingExtra,
                        activity.baseContentLineSpacingMultiplier);
            }
            int leftPadding = customMargin
                    ? customHorizontal : activity.baseContentPaddingLeft;
            int rightPadding = customMargin
                    ? customHorizontal : activity.baseContentPaddingRight;
            activity.contentView.setPadding(
                    leftPadding,
                    header + activity.baseContentPaddingTop,
                    rightPadding,
                    activity.baseContentPaddingBottom);
            if (activity.whitespaceLayout != null) {
                activity.whitespaceLayout.setBasePaddingStart(leftPadding);
            }
        }
        if (activity.editor != null) {
            applyEditorPadding();
        }
    }

    private int currentHeaderHeight() {
        int header = activity.headerScrollController.headerFullHeight > 0
                ? activity.headerScrollController.headerFullHeight
                : (activity.headerView != null ? activity.headerView.getHeight() : 0);
        return header > 0 ? header : activity.dp(56);
    }

    boolean applyEditorPadding() {
        if (activity.editor == null) return false;
        int header = currentHeaderHeight();
        int base = activity.dp(8);
        Editable editable = activity.editor.getText();
        int length = editable == null ? 0 : editable.length();
        int visibleHeader = Math.max(0, header - activity.headerScrollController.headerCollapseOffset);
        int top = length == 0 ? base + visibleHeader : base;
        int bottom = activity.markdownToolbarController.isShown()
                ? 0 : activity.baseEditorPaddingBottom;
        boolean changed = false;
        if (activity.editor.getPaddingTop() != top
                || activity.editor.getPaddingBottom() != bottom) {
            int oldTop = activity.editor.getPaddingTop();
            int oldBottom = activity.editor.getPaddingBottom();
            activity.editor.setPaddingRelative(activity.editor.getPaddingStart(), top,
                    activity.editor.getPaddingEnd(), bottom);
            changed = true;
            AppLog.log("VIEW", "editor padding changed top=" + oldTop + "->" + top
                    + " bottom=" + oldBottom + "->" + bottom
                    + " header=" + header
                    + " visibleHeader=" + visibleHeader
                    + " textLen=" + length
                    + " headerFull=" + activity.headerScrollController.headerFullHeight
                    + " scrollY=" + activity.editor.getScrollY()
                    + " editing=" + activity.editor.isFocused());
        }
        syncEditorTopInsetSpan(editable, header);
        return changed;
    }

    void ensureEditorTopInsetSpan() {
        if (activity.editor == null) return;
        Editable editable = activity.editor.getText();
        if (editable == null) return;
        int header = currentHeaderHeight();
        int base = activity.dp(8);
        int visibleHeader = Math.max(0, header - activity.headerScrollController.headerCollapseOffset);
        int top = editable.length() == 0 ? base + visibleHeader : base;
        int bottom = activity.markdownToolbarController.isShown()
                ? 0 : activity.baseEditorPaddingBottom;
        if (activity.editor.getPaddingTop() != top
                || activity.editor.getPaddingBottom() != bottom) {
            activity.editor.setPaddingRelative(activity.editor.getPaddingStart(), top,
                    activity.editor.getPaddingEnd(), bottom);
        }
        syncEditorTopInsetSpan(editable, header);
    }

    private void syncEditorTopInsetSpan(Editable editable, int header) {
        if (editable == null || activity.editor == null) return;
        int extra = Math.max(0, header);
        boolean extraChanged = editorTopInsetSpan.extraHeight != extra;
        editorTopInsetSpan.extraHeight = extra;
        if (editable.length() == 0) {
            if (editable.getSpanStart(editorTopInsetSpan) >= 0) {
                editable.removeSpan(editorTopInsetSpan);
                activity.editor.invalidate();
            }
            return;
        }
        int oldStart = editable.getSpanStart(editorTopInsetSpan);
        int oldEnd = editable.getSpanEnd(editorTopInsetSpan);
        if (oldStart == 0 && oldEnd == 1 && !extraChanged) return;
        if (oldStart >= 0) editable.removeSpan(editorTopInsetSpan);
        editable.setSpan(editorTopInsetSpan, 0, 1, Spanned.SPAN_INCLUSIVE_EXCLUSIVE);
        activity.editor.requestLayout();
        activity.editor.invalidate();
    }

    boolean isReadingPreviewKind() {
        return activity.kind == Kind.MARKDOWN || activity.kind == Kind.TODO || activity.kind == Kind.HTML
                || activity.kind == Kind.FB2 || activity.kind == Kind.EPUB || activity.kind == Kind.DOCX
                || activity.kind == Kind.RTF;
    }

    String cssFontFamily() {
        switch (activity.fontSettings.fontFamily() == null ? FontSettingsStore.FONT_FAMILY_DEFAULT : activity.fontSettings.fontFamily()) {
            case "sans":
                return "-apple-system, BlinkMacSystemFont, \"Segoe UI\", Roboto, \"Helvetica Neue\", Arial, sans-serif";
            case "serif":
                return "Georgia, \"Times New Roman\", Times, serif";
            case "monospace":
                return "\"JetBrains Mono\", ui-monospace, SFMono-Regular, Menlo, \"Roboto Mono\", monospace";
            default:
                return null;
        }
    }

    String buildWebFontSettingsScript(boolean reading) {
        boolean customFamily = activity.fontSettings.fontFamily() != null
                && !FontSettingsStore.FONT_FAMILY_DEFAULT.equals(activity.fontSettings.fontFamily());
        boolean customLineSpacing = activity.fontSettings.lineSpacingPercent() > 0;
        boolean customMargin = activity.fontSettings.pageMarginDp() > 0;
        String family = customFamily ? cssFontFamily() : null;
        String lineHeight = customLineSpacing
                ? String.format(java.util.Locale.US, "%.2f",
                activity.fontSettings.lineSpacingPercent() / 100f) : null;
        String margin = customMargin ? activity.dp(activity.fontSettings.pageMarginDp()) + "px" : null;
        StringBuilder script = new StringBuilder();
        script.append("(function(){var r=document.documentElement;if(!r)return;");
        if (family == null) {
            script.append("r.style.removeProperty('--app-font-family');");
        } else {
            script.append("r.style.setProperty('--app-font-family',")
                    .append(JSONObject.quote(family)).append(");");
        }
        script.append("r.style.removeProperty('--app-line-height');")
                .append("r.style.removeProperty('--app-page-margin');");
        StringBuilder css = new StringBuilder();
        if (reading) {
            if (customFamily && family != null) {
                css.append("body,body p,body div,body span,body li,body td,"
                        + "body th,body blockquote,body dd,body dt,body h1,"
                        + "body h2,body h3,body h4,body h5,body h6{font-family:")
                        .append(family).append(" !important;}");
            }
            if (customLineSpacing) {
                css.append("body{line-height:").append(lineHeight)
                        .append(" !important;}")
                        .append("body p,body div,body section,body article,"
                                + "body li,body td,body th,body blockquote,")
                        .append("body dd,body dt,body pre{line-height:")
                        .append(lineHeight).append(" !important;}");
            }
            if (customMargin) {
                css.append("body{padding-left:").append(margin)
                        .append(" !important;padding-right:").append(margin)
                        .append(" !important;}");
            }
        }
        script.append("var s=document.getElementById('app-reading-style');");
        if (css.length() == 0) {
            script.append("if(s&&s.parentNode)s.parentNode.removeChild(s);");
        } else {
            script.append("if(!s){s=document.createElement('style');")
                    .append("s.id='app-reading-style';")
                    .append("(document.head||r).appendChild(s);}")
                    .append("s.textContent=")
                    .append(JSONObject.quote(css.toString())).append(";");
        }
        script.append("})()");
        return script.toString();
    }

    void applyWebFontSettings() {
        if (activity.webView == null) return;
        try {
            boolean reading = isReadingPreviewKind();
            String script = buildWebFontSettingsScript(reading);
            activity.webView.evaluateJavascript(script, null);
            if (activity.kind == Kind.EPUB && activity.webView != null) {
                activity.webView.postDelayed(activity::refreshEpubPageControlFromView, 180L);
                activity.webView.postDelayed(activity::refreshEpubPageControlFromView, 480L);
            }
            if (reading && activity.kind == Kind.MARKDOWN && !activity.editing) {
                for (CachedDocument cached : activity.documentSession.documentCache.values()) {
                    if (cached == null || cached.kind != Kind.MARKDOWN
                            || cached.webView == null || cached.webView == activity.webView
                            || !cached.previewLoaded) {
                        continue;
                    }
                    try {
                        cached.webView.evaluateJavascript(script, null);
                    } catch (Exception ignored) {
                        // A cached page may already be gone.
                    }
                }
            }
        } catch (Exception ignored) {
            // The page may already be gone.
        }
    }

    void applyWebTextZoom() {
        if (activity.webView != null) {
            int zoom = Math.max(40, Math.min(240, Math.round(activity.fontSettings.fontSize() * 100f / 15f)));
            activity.webView.getSettings().setTextZoom(zoom);
        }
    }

    /**
     * Remembers the character under the pinch focus together with the offset
     * from that character's baseline. Layout changes during the gesture then
     * keep that point under the fingers instead of pinning the top of the page.
     */
    void captureTextZoomAnchor(float focusScreenX, float focusScreenY) {
        activity.zoomAnchorValid = false;
        activity.previewAnchorValid = false;
        activity.fontTextAnchorValid = false;
        activity.zoomAnchorEditor = activity.showsTextEditor();
        if (activity.zoomAnchorEditor) {
            Layout layout = activity.editor.getLayout();
            if (layout == null || activity.editor.length() == 0) return;
            int[] location = new int[2];
            activity.editor.getLocationOnScreen(location);
            float x = focusScreenX - location[0];
            float y = focusScreenY - location[1];
            int offset = activity.editor.getOffsetForPosition(x, y);
            int line = layout.getLineForOffset(offset);
            activity.zoomAnchorOffset = offset;
            activity.zoomAnchorCharDeltaX = x + activity.editor.getScrollX() - activity.editor.getTotalPaddingLeft()
                    - layout.getPrimaryHorizontal(offset);
            activity.zoomAnchorBaselineDelta = y + activity.editorVisualScrollY()
                    - activity.editorVisualPaddingTop() - layout.getLineBaseline(line);
            activity.zoomAnchorFontSize = activity.appliedFontSize;
            activity.zoomFocusScreenX = focusScreenX;
            activity.zoomFocusScreenY = focusScreenY;
            activity.zoomAnchorValid = true;
            return;
        }
        Layout layout = activity.contentView.getLayout();
        CharSequence text = activity.contentView.getText();
        if (layout == null || text == null || text.length() == 0) {
            return;
        }
        int layoutHeight = layout.getHeight();
        if (layoutHeight <= 0 || activity.verticalScroll.getHeight() <= 0) {
            return;
        }

        int[] scrollLocation = new int[2];
        activity.verticalScroll.getLocationOnScreen(scrollLocation);
        int[] horizontalLocation = new int[2];
        activity.horizontalScroll.getLocationOnScreen(horizontalLocation);

        float focusViewportY = clamp(focusScreenY - scrollLocation[1],
                0f, activity.verticalScroll.getHeight());
        float focusViewportX = clamp(focusScreenX - horizontalLocation[0],
                0f, Math.max(0, activity.horizontalScroll.getWidth()));
        int textTop = activity.horizontalScroll.getTop() + activity.contentView.getTop()
                + activity.contentView.getTotalPaddingTop();
        int textLeft = activity.horizontalScroll.getLeft() + activity.contentView.getLeft()
                + activity.contentView.getTotalPaddingLeft();

        float layoutY = activity.verticalScroll.getScrollY() + focusViewportY - textTop;
        int line = layout.getLineForVertical((int) clamp(layoutY, 0f, layoutHeight - 1f));
        float layoutX = activity.horizontalScroll.getScrollX() + focusViewportX - textLeft;
        // Clamp to the visual line so a pinch in the empty area to the right of
        // a line anchors to that line rather than causing a large jump.
        float anchorX = clamp(layoutX, layout.getLineLeft(line), layout.getLineRight(line));
        int offset = layout.getOffsetForHorizontal(line, anchorX);
        offset = Math.max(0, Math.min(offset, text.length() - 1));
        int anchorLine = layout.getLineForOffset(offset);

        activity.zoomAnchorOffset = offset;
        activity.zoomAnchorBaselineDelta = layoutY - layout.getLineBaseline(anchorLine);
        activity.zoomAnchorCharDeltaX = anchorX - layout.getPrimaryHorizontal(offset);
        activity.zoomAnchorFontSize = activity.appliedFontSize;
        activity.zoomFocusScreenX = horizontalLocation[0] + focusViewportX;
        activity.zoomFocusScreenY = scrollLocation[1] + focusViewportY;
        activity.zoomAnchorValid = true;
    }

    void captureFirstVisibleTextLineAnchor() {
        activity.zoomAnchorValid = false;
        activity.previewAnchorValid = false;
        activity.fontTextAnchorValid = false;
        activity.zoomAnchorEditor = activity.showsTextEditor();
        boolean editorMode = activity.zoomAnchorEditor;
        TextView view = editorMode ? activity.editor : activity.contentView;
        Layout layout = view == null ? null : view.getLayout();
        CharSequence text = view == null ? null : view.getText();
        if (layout == null || text == null || text.length() == 0
                || layout.getLineCount() <= 0) {
            return;
        }
        int scrollY;
        int scrollX;
        int textTop;
        if (editorMode) {
            scrollY = activity.editorVisualScrollY();
            scrollX = activity.editor.getScrollX();
            textTop = activity.editorVisualPaddingTop();
        } else {
            scrollY = activity.verticalScroll.getScrollY();
            scrollX = activity.horizontalScroll.getScrollX();
            textTop = activity.horizontalScroll.getTop() + activity.contentView.getTop()
                    + activity.contentView.getTotalPaddingTop();
        }
        int layoutHeight = Math.max(1, layout.getHeight());
        int layoutY = scrollY - textTop;
        int firstLine = layout.getLineForVertical(
                Math.max(0, Math.min(layoutHeight - 1, layoutY)));
        int lineCount = layout.getLineCount();
        int anchorLine = -1;
        String snippet = null;
        int anchorOffset = 0;
        for (int candidate = firstLine;
             candidate < Math.min(lineCount, firstLine + 12); candidate++) {
            int start = layout.getLineStart(candidate);
            int end = layout.getLineEnd(candidate);
            if (end <= start) continue;
            String raw = text.subSequence(start, end).toString();
            int lead = 0;
            while (lead < raw.length() && Character.isWhitespace(raw.charAt(lead))) lead++;
            String trimmed = raw.trim();
            if (trimmed.isEmpty()) continue;
            if (trimmed.length() > 240) trimmed = trimmed.substring(0, 240);
            anchorLine = candidate;
            snippet = trimmed;
            anchorOffset = start + lead;
            break;
        }
        if (anchorLine < 0 || snippet == null) return;
        activity.fontTextAnchorEditor = editorMode;
        activity.fontTextAnchorSnippet = snippet;
        activity.fontTextAnchorOldOffset = anchorOffset;
        activity.fontTextAnchorOldLength = text.length();
        activity.fontTextAnchorViewportOffset = scrollY
                - (textTop + layout.getLineTop(anchorLine));
        activity.fontTextAnchorScrollX = scrollX;
        activity.fontTextAnchorOldLayoutHeight = layoutHeight;
        activity.fontTextAnchorOldScrollY = scrollY;
        activity.fontTextAnchorValid = true;
        activity.zoomAnchorValid = true;
    }

    void restoreFirstVisibleTextLineAnchor() {
        if (!activity.fontTextAnchorValid || activity.isPreviewActive()) return;
        boolean editorMode = activity.fontTextAnchorEditor;
        if (editorMode && !activity.showsTextEditor()) return;
        if (!editorMode && (activity.showsTextEditor() || activity.isPreviewActive() || activity.isHexEditing())) return;
        TextView view = editorMode ? activity.editor : activity.contentView;
        Layout layout = view == null ? null : view.getLayout();
        CharSequence content = view == null ? null : view.getText();
        if (layout == null || content == null) return;
        int newOffset = activity.fontTextAnchorSnippet == null ? -1
                : ReloadPositionCodec.findReloadTextMatch(content.toString(), activity.fontTextAnchorSnippet,
                activity.fontTextAnchorOldOffset, activity.fontTextAnchorOldLength);
        if (newOffset >= 0) {
            int safeOffset = Math.min(newOffset, Math.max(0, content.length() - 1));
            int line = layout.getLineForOffset(safeOffset);
            if (editorMode) {
                int targetY = activity.editorVisualPaddingTop() + layout.getLineTop(line)
                        + activity.fontTextAnchorViewportOffset;
                int maxY = activity.editorVisualMaxScrollY();
                targetY = Math.max(0, Math.min(maxY, targetY));
                activity.setEditorVisualScrollY(activity.fontTextAnchorScrollX, targetY);
            } else {
                int targetY = activity.horizontalScroll.getTop() + activity.contentView.getTop()
                        + activity.contentView.getTotalPaddingTop() + layout.getLineTop(line)
                        + activity.fontTextAnchorViewportOffset;
                activity.horizontalScroll.scrollTo(activity.fontTextAnchorScrollX, 0);
                activity.verticalScroll.scrollTo(0, Math.max(0, targetY));
            }
            return;
        }
        int layoutHeight = Math.max(1, layout.getHeight());
        int fallbackY = Math.round(activity.fontTextAnchorOldScrollY
                * (float) layoutHeight / Math.max(1, activity.fontTextAnchorOldLayoutHeight));
        if (editorMode) {
            int maxY = activity.editorVisualMaxScrollY();
            activity.setEditorVisualScrollY(activity.fontTextAnchorScrollX,
                    Math.max(0, Math.min(maxY, fallbackY)));
        } else {
            activity.horizontalScroll.scrollTo(activity.fontTextAnchorScrollX, 0);
            activity.verticalScroll.scrollTo(0, Math.max(0, fallbackY));
        }
    }

    void restoreTextAnchor() {
        if (!activity.zoomAnchorValid || activity.isPreviewActive()) {
            return;
        }
        if (activity.fontTextAnchorValid) {
            restoreFirstVisibleTextLineAnchor();
            return;
        }
        if (activity.zoomAnchorEditor) {
            Layout layout = activity.editor.getLayout();
            if (!activity.showsTextEditor() || layout == null || activity.editor.length() == 0) return;
            int offset = Math.max(0, Math.min(activity.zoomAnchorOffset, activity.editor.length()));
            int line = layout.getLineForOffset(offset);
            float scale = activity.zoomAnchorFontSize > 0 ? activity.fontSettings.fontSize() / activity.zoomAnchorFontSize : 1f;
            int[] location = new int[2];
            activity.editor.getLocationOnScreen(location);
            int x = Math.round(activity.editor.getTotalPaddingLeft() + layout.getPrimaryHorizontal(offset)
                    + activity.zoomAnchorCharDeltaX * scale - (activity.zoomFocusScreenX - location[0]));
            int y = Math.round(activity.editorVisualPaddingTop() + layout.getLineBaseline(line)
                    + activity.zoomAnchorBaselineDelta * scale - (activity.zoomFocusScreenY - location[1]));
            int maxX = Math.max(0, (int) Math.ceil(layout.getLineRight(line))
                    + activity.editor.getTotalPaddingLeft() + activity.editor.getTotalPaddingRight() - activity.editor.getWidth());
            int maxY = activity.editorVisualMaxScrollY();
            activity.setEditorVisualScrollY(Math.max(0, Math.min(maxX, x)),
                    Math.max(0, Math.min(maxY, y)));
            return;
        }
        Layout layout = activity.contentView.getLayout();
        CharSequence text = activity.contentView.getText();
        if (layout == null || text == null || text.length() == 0) {
            return;
        }
        int offset = Math.max(0, Math.min(activity.zoomAnchorOffset, text.length() - 1));
        int line = layout.getLineForOffset(offset);
        float scale = activity.zoomAnchorFontSize > 0f ? activity.fontSettings.fontSize() / activity.zoomAnchorFontSize : 1f;
        int textTop = activity.horizontalScroll.getTop() + activity.contentView.getTop()
                + activity.contentView.getTotalPaddingTop();
        int textLeft = activity.horizontalScroll.getLeft() + activity.contentView.getLeft()
                + activity.contentView.getTotalPaddingLeft();

        float baseline = layout.getLineBaseline(line);
        int[] vLoc = new int[2];
        activity.verticalScroll.getLocationOnScreen(vLoc);
        int[] hLoc = new int[2];
        activity.horizontalScroll.getLocationOnScreen(hLoc);
        float viewportY = activity.zoomFocusScreenY - vLoc[1];
        float viewportX = activity.zoomFocusScreenX - hLoc[0];
        int targetY = Math.round(textTop + baseline - viewportY
                + activity.zoomAnchorBaselineDelta * scale);
        int maxY = Math.max(0, activity.horizontalScroll.getHeight() - activity.verticalScroll.getHeight());
        activity.verticalScroll.scrollTo(0, Math.max(0, Math.min(maxY, targetY)));

        float charX = layout.getPrimaryHorizontal(offset);
        int targetX = Math.round(textLeft + charX + activity.zoomAnchorCharDeltaX * scale
                - viewportX);
        int maxX = 0;
        if (activity.horizontalScroll.getChildCount() > 0) {
            maxX = Math.max(0, activity.horizontalScroll.getChildAt(0).getWidth()
                    - activity.horizontalScroll.getWidth());
        }
        activity.horizontalScroll.scrollTo(Math.max(0, Math.min(maxX, targetX)), 0);
    }

    /**
     * The preview is HTML, so the closest equivalent of a character anchor is
     * the fractional position of the content under the pinch focus. Scaling that
     * position by the change in content height keeps the focus in place.
     */
    void capturePreviewAnchor(float focusScreenX, float focusScreenY) {
        activity.zoomAnchorValid = false;
        activity.previewAnchorValid = false;
        activity.fontTextAnchorValid = false;
        if (activity.webView == null || activity.webView.getHeight() <= 0) {
            return;
        }
        int[] location = new int[2];
        activity.webView.getLocationOnScreen(location);
        float focusViewportY = clamp(focusScreenY - location[1], 0f, activity.webView.getHeight());
        int range = activity.webView.contentScrollRange();
        int extent = activity.webView.contentScrollExtent();
        if (range <= extent) {
            return;
        }
        activity.previewAnchorFocusScreenY = location[1] + focusViewportY;
        activity.previewAnchorContentY = activity.webView.contentScrollOffset() + focusViewportY;
        activity.previewAnchorRange = Math.max(1f, range);
        activity.previewAnchorValid = true;
    }

    void restorePreviewAnchor() {
        if (activity.webView == null || (!activity.isPreviewActive() && !activity.isHexEditing()) || !activity.previewAnchorValid) {
            return;
        }
        int range = activity.webView.contentScrollRange();
        int extent = activity.webView.contentScrollExtent();
        int max = Math.max(0, range - extent);
        if (max == 0) {
            activity.webView.scrollTo(0, 0);
            return;
        }
        int[] location = new int[2];
        activity.webView.getLocationOnScreen(location);
        float focusViewportY = clamp(activity.previewAnchorFocusScreenY - location[1],
                0f, activity.webView.getHeight());
        float scale = range / Math.max(1f, activity.previewAnchorRange);
        int target = Math.round(activity.previewAnchorContentY * scale - focusViewportY);
        activity.webView.scrollTo(0, Math.max(0, Math.min(max, target)));
    }

    void schedulePreviewScrollRestore() {
        if (activity.webView == null) {
            return;
        }
        activity.webView.removeCallbacks(previewScrollRestore);
        activity.webView.postDelayed(previewScrollRestore, 60L);
    }

    private final Runnable previewScrollRestore = new Runnable() {
        @Override
        public void run() {
            restorePreviewAnchor();
        }
    };

    static float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
    }

    void applyWrap() {
        activity.zoomAnchorValid = false;
        activity.previewAnchorValid = false;
        activity.horizontalScroll.setWrapContent(activity.wrap);
        activity.editorScroll.setWrapContent(activity.wrap);
        ViewGroup.LayoutParams params = activity.contentView.getLayoutParams();
        params.width = activity.wrap
                ? ViewGroup.LayoutParams.MATCH_PARENT
                : ViewGroup.LayoutParams.WRAP_CONTENT;
        activity.contentView.setLayoutParams(params);
        ViewGroup.LayoutParams textLayoutParams = activity.whitespaceLayout.getLayoutParams();
        textLayoutParams.width = activity.wrap
                ? ViewGroup.LayoutParams.MATCH_PARENT
                : ViewGroup.LayoutParams.WRAP_CONTENT;
        activity.whitespaceLayout.setLayoutParams(textLayoutParams);
        ViewGroup.LayoutParams editorParams = activity.editor.getLayoutParams();
        editorParams.width = activity.wrap
                ? ViewGroup.LayoutParams.MATCH_PARENT
                : ViewGroup.LayoutParams.WRAP_CONTENT;
        activity.editor.setLayoutParams(editorParams);
        activity.contentView.setHorizontallyScrolling(!activity.wrap);
        activity.horizontalScroll.setHorizontalScrollBarEnabled(!activity.wrap);
        activity.editor.setHorizontallyScrolling(!activity.wrap);
        activity.editor.setHorizontalScrollBarEnabled(!activity.wrap);
        activity.editorScroll.setHorizontalScrollBarEnabled(!activity.wrap);
        activity.contentView.requestLayout();
        activity.editor.requestLayout();
    }

    void applyWhitespace() {
        activity.whitespaceLayout.setShowWhitespace(activity.showWhitespace);
        activity.editorLayout.setShowWhitespace(activity.showWhitespace);
    }

    void applyLineNumbers() {
        activity.whitespaceLayout.setShowLineNumbers(activity.showLineNumbers);
        activity.editorLayout.setShowLineNumbers(activity.showLineNumbers);
    }

    boolean isImeVisible() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || activity.getWindow() == null) {
            return false;
        }
        View decor = activity.getWindow().getDecorView();
        WindowInsets insets = decor == null ? null : decor.getRootWindowInsets();
        return insets != null && insets.isVisible(WindowInsets.Type.ime());
    }

    void requestEditorKeyboard() {
        if (activity.destroyed || activity.isFinishing() || activity.editor == null || !activity.showsTextEditor()) return;
        activity.editor.requestFocus();
        android.view.inputmethod.InputMethodManager imm =
                (android.view.inputmethod.InputMethodManager)
                        activity.getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.showSoftInput(activity.editor,
                    android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
        }
    }

    boolean isDirty() {
        if (activity.loaded != null && activity.loaded.isBinary()) {
            return activity.draftBytes != null && !Arrays.equals(activity.draftBytes, activity.loaded.data);
        }
        return activity.editorInitialized && activity.savedEditorText != null
                && !activity.savedEditorText.contentEquals(activity.editor.getText());
    }

    void scheduleEditorHighlight() {
        activity.highlightGeneration++;
        activity.editor.removeCallbacks(highlightEditor);
        if (!activity.syntaxEnabled || activity.language == SyntaxHighlighter.Language.PLAIN) {
            applyEditorHighlight(null);
            return;
        }
        activity.editor.postDelayed(highlightEditor, 250L);
    }

    private final Runnable highlightEditor;

    void applyEditorHighlight(CharSequence highlighted) {
        Editable editable = activity.editor.getText();
        for (Object span : activity.editorSyntaxSpans) editable.removeSpan(span);
        activity.editorSyntaxSpans.clear();
        if (!activity.syntaxEnabled || !(highlighted instanceof Spanned)
                || highlighted.length() != editable.length()) return;
        Spanned source = (Spanned) highlighted;
        for (Object span : source.getSpans(0, source.length(), Object.class)) {
            if (span instanceof ForegroundColorSpan || span instanceof StyleSpan) {
                editable.setSpan(span, source.getSpanStart(span), source.getSpanEnd(span),
                        source.getSpanFlags(span));
                activity.editorSyntaxSpans.add(span);
            }
        }
    }

}
