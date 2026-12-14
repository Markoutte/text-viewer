package com.markoutte.textviewer;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.Layout;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.PopupMenu;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/** Full screen text reader. Also the entry point for ACTION_VIEW / ACTION_SEND intents. */
public class ViewerActivity extends Activity {

    public static final String EXTRA_NAME = "com.markoutte.textviewer.extra.NAME";

    private static final String PREFS = "viewer_settings";
    private static final String KEY_FONT_SIZE = "font_size";
    private static final String KEY_WRAP = "wrap";
    private static final String KEY_WHITESPACE = "show_whitespace";
    private static final String KEY_SYNTAX = "syntax_highlighting";
    private static final String KEY_MARKDOWN_PREVIEW = "markdown_preview";
    private static final int DEFAULT_FONT_SIZE = 15;
    private static final int MIN_FONT_SIZE = 9;
    private static final int MAX_FONT_SIZE = 32;
    // Images and hex dumps are embedded in the page as base64, so they are capped.
    private static final int IMAGE_MAX_BYTES = 6 * 1024 * 1024;
    private static final int HEX_MAX_BYTES = 1024 * 1024;

    private enum Kind { TEXT, MARKDOWN, TODO, IMAGE, HEX }

    /** The outcome of classifying a loaded file. */
    private static final class Prepared {
        final TextLoader.Result result;
        final Kind kind;
        final String html;

        Prepared(TextLoader.Result result, Kind kind, String html) {
            this.result = result;
            this.kind = kind;
            this.html = html;
        }
    }

    private TextView contentView;
    private WhitespaceLayout whitespaceLayout;
    private TextView banner;
    private TextView errorText;
    private TextView titleView;
    private TextView subtitleView;
    private View headerView;
    private ScrollView verticalScroll;
    private WrapHorizontalScrollView horizontalScroll;
    private FrameLayout contentArea;
    private ObservableWebView webView;
    private ProgressBar progress;
    private View errorBox;
    private View retryButton;
    private View overflowButton;

    private String displayName;
    private Uri uri;
    private TextLoader.Result loaded;
    private float fontSize;
    private boolean wrap;
    private boolean showWhitespace;
    private boolean syntaxEnabled;
    private boolean markdownPreview;
    // Set to false for content pushed by another app via ACTION_SEND. The
    // JavaScript preview is only auto-loaded for files the user opened.
    private boolean allowMarkdownPreview = true;
    private boolean darkTheme;
    private boolean previewLoaded;
    private SyntaxHighlighter.Language language = SyntaxHighlighter.Language.PLAIN;
    private Kind kind = Kind.TEXT;
    private CharSequence highlightedText;
    private String previewHtml;
    private SyntaxHighlighter.Palette palette;
    private ScaleGestureDetector scaleDetector;
    private boolean pinching;
    private boolean zoomAnchorValid;
    private int zoomAnchorOffset;
    private float zoomAnchorBaselineDelta;
    private float zoomAnchorCharDeltaX;
    private float zoomAnchorFontSize;
    private float zoomFocusScreenX;
    private float zoomFocusScreenY;
    private boolean previewAnchorValid;
    private float previewAnchorContentY;
    private float previewAnchorFocusScreenY;
    private float previewAnchorRange;
    private float windowOffsetX;
    private float windowOffsetY;
    private boolean suppressChildTouches;
    private int headerFullHeight;
    private boolean headerHidden;
    private ValueAnimator headerAnimator;
    private int lastScrollY = -1;
    private int scrollDownAmount;
    private int scrollUpAmount;
    private volatile boolean destroyed;
    private int loadToken;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        setTheme(ThemeUtil.isNight(this) ? R.style.AppTheme_Dark : R.style.AppTheme_Light);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_viewer);

        titleView = findViewById(R.id.viewer_title);
        subtitleView = findViewById(R.id.viewer_subtitle);
        headerView = findViewById(R.id.viewer_header);
        contentView = findViewById(R.id.viewer_text);
        whitespaceLayout = findViewById(R.id.viewer_text_layout);
        contentView.setSaveEnabled(false);
        banner = findViewById(R.id.viewer_banner);
        errorText = findViewById(R.id.viewer_error_text);
        verticalScroll = findViewById(R.id.viewer_scroll);
        horizontalScroll = findViewById(R.id.viewer_hscroll);
        contentArea = findViewById(R.id.viewer_content_area);
        progress = findViewById(R.id.viewer_progress);
        errorBox = findViewById(R.id.viewer_error_box);
        retryButton = findViewById(R.id.viewer_retry);
        retryButton.setOnClickListener(v -> loadFile());
        overflowButton = findViewById(R.id.viewer_more);
        overflowButton.setOnClickListener(this::showViewerMenu);
        findViewById(R.id.viewer_back).setOnClickListener(v -> finish());

        SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        fontSize = prefs.getInt(KEY_FONT_SIZE, DEFAULT_FONT_SIZE);
        wrap = prefs.getBoolean(KEY_WRAP, true);
        showWhitespace = prefs.getBoolean(KEY_WHITESPACE, false);
        syntaxEnabled = prefs.getBoolean(KEY_SYNTAX, true);
        markdownPreview = prefs.getBoolean(KEY_MARKDOWN_PREVIEW, true);
        darkTheme = ThemeUtil.isNight(this);
        palette = new SyntaxHighlighter.Palette(
                color(R.color.syntax_keyword),
                color(R.color.syntax_string),
                color(R.color.syntax_comment),
                color(R.color.syntax_number),
                color(R.color.syntax_function),
                color(R.color.syntax_annotation));
        scaleDetector = new ScaleGestureDetector(this,
                new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                    @Override
                    public boolean onScaleBegin(ScaleGestureDetector detector) {
                        if (loaded == null) {
                            return false;
                        }
                        pinching = true;
                        float focusScreenX = detector.getFocusX() + windowOffsetX;
                        float focusScreenY = detector.getFocusY() + windowOffsetY;
                        if (isPreviewActive() && webView != null) {
                            capturePreviewAnchor(focusScreenX, focusScreenY);
                        } else {
                            captureTextZoomAnchor(focusScreenX, focusScreenY);
                        }
                        return true;
                    }

                    @Override
                    public boolean onScale(ScaleGestureDetector detector) {
                        if (loaded == null) {
                            return false;
                        }
                        float next = fontSize * detector.getScaleFactor();
                        next = Math.max(MIN_FONT_SIZE, Math.min(MAX_FONT_SIZE, next));
                        if (Math.abs(next - fontSize) >= 0.1f) {
                            fontSize = next;
                            applyFontSize();
                        }
                        return true;
                    }

                    @Override
                    public void onScaleEnd(ScaleGestureDetector detector) {
                        pinching = false;
                        getSharedPreferences(PREFS, MODE_PRIVATE)
                                .edit()
                                .putInt(KEY_FONT_SIZE, Math.round(fontSize))
                                .apply();
                        // Let the final layout pass finish and restore the anchor once
                        // more before forgetting it.
                        contentView.postDelayed(() -> {
                            if (!pinching) {
                                zoomAnchorValid = false;
                            }
                        }, 200L);
                        lastScrollY = -1;
                        scrollDownAmount = 0;
                        scrollUpAmount = 0;
                    }
                });
        applyFontSize();
        applyWrap();
        applyWhitespace();

        headerView.post(() -> headerFullHeight = headerView.getHeight());
        contentView.addOnLayoutChangeListener((view, left, top, right, bottom,
                                               oldLeft, oldTop, oldRight, oldBottom) -> {
            if (zoomAnchorValid) {
                restoreTextAnchor();
            }
        });
        verticalScroll.getViewTreeObserver().addOnScrollChangedListener(() -> {
            if (!isPreviewActive()) {
                handleDocumentScroll(verticalScroll.getScrollY());
            }
        });

        handleIntent(getIntent());
    }

    private void handleIntent(Intent intent) {
        if (intent == null) {
            showError(getString(R.string.error_no_file));
            return;
        }

        String action = intent.getAction();
        if (Intent.ACTION_SEND.equals(action)
                && intent.getType() != null
                && intent.getType().startsWith("text/")) {
            allowMarkdownPreview = false;
            String text = intent.getStringExtra(Intent.EXTRA_TEXT);
            Uri stream = getStreamExtra(intent);
            if (text != null) {
                String subject = intent.getStringExtra(Intent.EXTRA_SUBJECT);
                displayName = subject != null && !subject.trim().isEmpty()
                        ? subject.trim() : getString(R.string.shared_text);
                TextLoader.Result result = TextLoader.fromSharedText(text);
                bindSharedText(result);
                return;
            }
            if (stream != null) {
                uri = stream;
            }
        }

        displayName = intent.getStringExtra(EXTRA_NAME);
        if (uri == null) {
            uri = intent.getData();
        }
        if (uri == null) {
            if (intent.hasExtra(Intent.EXTRA_TEXT)) {
                TextLoader.Result result =
                        TextLoader.fromSharedText(intent.getStringExtra(Intent.EXTRA_TEXT));
                displayName = getString(R.string.shared_text);
                bindSharedText(result);
                return;
            }
            showError(getString(R.string.error_no_file));
            return;
        }

        if ("file".equalsIgnoreCase(uri.getScheme())) {
            // A file:// URI from another app can point into this app's sandbox or
            // at any file the app can read. Only provider-backed content://
            // documents are accepted from external intents.
            uri = null;
            showError(getString(R.string.error_unsupported_location));
            return;
        }

        if (displayName == null || displayName.trim().isEmpty()) {
            displayName = Util.queryDisplayName(this, uri);
        }
        persistPermission(uri);
        loadFile();
    }

    @SuppressWarnings("deprecation")
    private static Uri getStreamExtra(Intent intent) {
        Object extra = intent.getParcelableExtra(Intent.EXTRA_STREAM);
        return extra instanceof Uri ? (Uri) extra : null;
    }

    private void persistPermission(Uri target) {
        if (target == null || !"content".equals(target.getScheme())) {
            return;
        }
        try {
            getContentResolver().takePersistableUriPermission(
                    target, Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (Exception ignored) {
            // The provider may only offer a one-shot grant; the cached copy is the fallback.
        }
    }

    private void loadFile() {
        if (uri == null || "file".equalsIgnoreCase(uri.getScheme())) {
            return;
        }
        final int token = ++loadToken;
        progress.setVisibility(View.VISIBLE);
        errorBox.setVisibility(View.GONE);
        verticalScroll.setVisibility(View.INVISIBLE);
        if (webView != null) {
            webView.setVisibility(View.GONE);
        }
        previewLoaded = false;
        banner.setVisibility(View.GONE);
        titleView.setText(displayName != null ? displayName : getString(R.string.app_name));
        subtitleView.setText(R.string.loading);
        subtitleView.setVisibility(View.VISIBLE);
        resetHeader();

        final Uri target = uri;
        final android.content.Context appContext = getApplicationContext();
        final String name = displayName;
        new Thread(() -> {
            Prepared prepared = null;
            Exception failure = null;
            if (target != null) {
                try {
                    boolean raster = DocumentKind.isRasterImageName(name);
                    TextLoader.Result result = TextLoader.load(appContext, target,
                            raster ? IMAGE_MAX_BYTES : TextLoader.MAX_BYTES, raster);
                    prepared = prepare(name, result, allowMarkdownPreview);
                } catch (Exception e) {
                    failure = e;
                }
            }
            final Prepared finalPrepared = prepared;
            final SyntaxHighlighter.Language finalLanguage = prepared != null
                    && !prepared.result.isBinary()
                    ? SyntaxHighlighter.detect(name) : SyntaxHighlighter.Language.PLAIN;
            final CharSequence finalHighlighted = prepared != null
                    && !prepared.result.isBinary()
                    ? makeHighlightedText(finalLanguage, prepared.result.text) : null;
            final Exception finalFailure = failure;
            runOnUiThread(() -> {
                if (destroyed || isFinishing() || token != loadToken) {
                    return;
                }
                if (finalPrepared != null) {
                    bind(finalPrepared.result, finalLanguage, finalHighlighted,
                            finalPrepared.kind, finalPrepared.html);
                } else {
                    showError(describeFailure(finalFailure));
                }
            });
        }, "text-loader").start();
    }

    /**
     * Shared text comes from another app and is not a file the user picked.
     * Never auto-load the JavaScript Markdown preview for it: the sender
     * controls both the content and the display name used to detect the
     * language.
     */
    private void bindSharedText(TextLoader.Result result) {
        SyntaxHighlighter.Language detected = SyntaxHighlighter.detect(displayName);
        if (detected == SyntaxHighlighter.Language.MARKDOWN) {
            detected = SyntaxHighlighter.Language.PLAIN;
        }
        bind(result, detected, makeHighlightedText(detected, result.text), Kind.TEXT, null);
    }

    private CharSequence makeHighlightedText(SyntaxHighlighter.Language target,
                                             String text) {
        if (target == SyntaxHighlighter.Language.PLAIN || palette == null
                || text == null || text.length() > SyntaxHighlighter.MAX_HIGHLIGHT_CHARS) {
            return null;
        }
        try {
            return SyntaxHighlighter.highlight(text, target, palette);
        } catch (Exception ignored) {
            return null;
        }
    }

    /** Picks the preview for a loaded file. Runs on the loader thread. */
    private Prepared prepare(String name, TextLoader.Result result, boolean allowPreview) {
        try {
            if (result.isBinary()) {
                return prepareBinary(name, result);
            }
            if (!allowPreview || result.text.length() > SyntaxHighlighter.MAX_HIGHLIGHT_CHARS) {
                return new Prepared(result, Kind.TEXT, null);
            }
            if (DocumentKind.isSvgName(name) && !result.truncated) {
                byte[] svg = result.text.getBytes(java.nio.charset.StandardCharsets.UTF_8);
                return new Prepared(result, Kind.IMAGE,
                        PreviewHtml.image(svg, "image/svg+xml", darkTheme));
            }
            if (DocumentKind.isTodoName(name)) {
                return new Prepared(result, Kind.TODO, PreviewHtml.todo(result.text, darkTheme));
            }
            if (SyntaxHighlighter.detect(name) == SyntaxHighlighter.Language.MARKDOWN) {
                return new Prepared(result, Kind.MARKDOWN,
                        PreviewHtml.markdown(result.text, darkTheme));
            }
        } catch (Exception ignored) {
            // Fall back to the plain text view below.
        }
        return new Prepared(result, Kind.TEXT, null);
    }

    private Prepared prepareBinary(String name, TextLoader.Result result) {
        byte[] data = result.data;
        if (!result.truncated) {
            String mime = DocumentKind.sniffImageMime(data);
            if (mime == null && name != null && name.toLowerCase(java.util.Locale.US)
                    .endsWith(".ico")) {
                mime = "image/x-icon";
            }
            if (mime != null) {
                return new Prepared(result, Kind.IMAGE, PreviewHtml.image(data, mime, darkTheme));
            }
        }
        boolean truncated = result.truncated || data.length > HEX_MAX_BYTES;
        if (data.length > HEX_MAX_BYTES) {
            data = java.util.Arrays.copyOf(data, HEX_MAX_BYTES);
        }
        TextLoader.Result capped = TextLoader.binaryResult(data, truncated);
        return new Prepared(capped, Kind.HEX, PreviewHtml.hex(data, data.length, darkTheme));
    }

    private String describeFailure(Exception failure) {
        String message = failure != null && failure.getMessage() != null
                ? failure.getMessage() : getString(R.string.error_read_failed);
        if (failure instanceof SecurityException) {
            return message + "\n\n" + getString(R.string.error_permission);
        }
        return message;
    }

    private void bind(TextLoader.Result result, SyntaxHighlighter.Language detected,
                      CharSequence highlighted, Kind newKind, String html) {
        loaded = result;
        language = detected;
        highlightedText = highlighted;
        kind = newKind;
        previewHtml = html;
        previewLoaded = false;
        progress.setVisibility(View.GONE);
        errorBox.setVisibility(View.GONE);
        if (result.truncated) {
            banner.setText(getString(R.string.large_file_notice,
                    Util.formatBytes(result.bytesRead)));
            banner.setVisibility(View.VISIBLE);
        } else {
            banner.setVisibility(View.GONE);
        }
        renderContent(true);
    }

    private void renderContent(boolean resetScroll) {
        if (loaded == null) {
            return;
        }
        zoomAnchorValid = false;
        previewAnchorValid = false;
        boolean preview = isPreviewActive();
        if (preview) {
            ensureWebView();
            WebSettings webSettings = webView.getSettings();
            boolean zoomable = kind == Kind.IMAGE;
            webSettings.setSupportZoom(zoomable);
            webSettings.setBuiltInZoomControls(zoomable);
            webSettings.setDisplayZoomControls(false);
            verticalScroll.setVisibility(View.GONE);
            webView.setVisibility(View.VISIBLE);
            applyWebTextZoom();
            if (!previewLoaded) {
                previewLoaded = true;
                webView.loadDataWithBaseURL("file:///android_asset/",
                        previewHtml, "text/html", "UTF-8", null);
            }
            if (resetScroll) {
                webView.scrollTo(0, 0);
            }
        } else {
            if (webView != null) {
                webView.setVisibility(View.GONE);
            }
            verticalScroll.setVisibility(View.VISIBLE);
            if (syntaxEnabled && highlightedText != null) {
                contentView.setText(highlightedText);
            } else {
                contentView.setText(loaded.text);
            }
            contentView.setTextIsSelectable(true);
            if (resetScroll) {
                verticalScroll.scrollTo(0, 0);
                horizontalScroll.scrollTo(0, 0);
            }
        }
        if (resetScroll && headerHidden) {
            showHeader();
        }
        updateHeader();
    }

    private boolean isPreviewActive() {
        if (previewHtml == null || loaded == null) {
            return false;
        }
        // Binary files have no text view, so their preview is always shown.
        return loaded.isBinary() || markdownPreview;
    }

    private boolean isImagePreview() {
        return kind == Kind.IMAGE && isPreviewActive();
    }

    private void updateHeader() {
        titleView.setText(displayName != null ? displayName : getString(R.string.app_name));
        if (loaded != null) {
            subtitleView.setText(buildSubtitle(loaded));
            subtitleView.setVisibility(View.VISIBLE);
        } else {
            subtitleView.setVisibility(View.GONE);
        }
    }

    private String buildSubtitle(TextLoader.Result result) {
        StringBuilder subtitle = new StringBuilder();
        if (result.isBinary()) {
            subtitle.append(Util.formatBytes(result.bytesRead)).append(" · ")
                    .append(getString(kind == Kind.IMAGE ? R.string.image : R.string.binary));
            return subtitle.toString();
        }
        subtitle.append(result.lines).append(' ')
                .append(getString(result.lines == 1 ? R.string.line : R.string.lines));
        if (result.bytesRead > 0) {
            subtitle.append(" · ").append(Util.formatBytes(result.bytesRead));
        }
        if (result.charset != null) {
            subtitle.append(" · ").append(result.charset);
        }
        if (syntaxEnabled && highlightedText != null
                && language != SyntaxHighlighter.Language.PLAIN) {
            subtitle.append(" · ").append(language.label);
        }
        if (isPreviewActive()) {
            subtitle.append(" · ").append(getString(R.string.preview));
        }
        if (result.note != null) {
            subtitle.append(" · ").append(result.note);
        }
        return subtitle.toString();
    }

    private void showError(String message) {
        progress.setVisibility(View.GONE);
        verticalScroll.setVisibility(View.INVISIBLE);
        banner.setVisibility(View.GONE);
        errorBox.setVisibility(View.VISIBLE);
        errorText.setText(message);
        retryButton.setVisibility(uri != null ? View.VISIBLE : View.GONE);
        loaded = null;
        highlightedText = null;
        previewHtml = null;
        kind = Kind.TEXT;
        previewLoaded = false;
        zoomAnchorValid = false;
        previewAnchorValid = false;
        if (webView != null) {
            webView.setVisibility(View.GONE);
        }
        language = SyntaxHighlighter.Language.PLAIN;
        resetHeader();
        updateHeader();
    }

    private void applyFontSize() {
        contentView.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, fontSize);
        applyWebTextZoom();
        if (pinching && loaded != null && isPreviewActive()) {
            schedulePreviewScrollRestore();
        }
    }

    private void applyWebTextZoom() {
        if (webView != null) {
            int zoom = Math.max(40, Math.min(240, Math.round(fontSize * 100f / 15f)));
            webView.getSettings().setTextZoom(zoom);
        }
    }

    /**
     * Remembers the character under the pinch focus together with the offset
     * from that character's baseline. Layout changes during the gesture then
     * keep that point under the fingers instead of pinning the top of the page.
     */
    private void captureTextZoomAnchor(float focusScreenX, float focusScreenY) {
        zoomAnchorValid = false;
        previewAnchorValid = false;
        Layout layout = contentView.getLayout();
        CharSequence text = contentView.getText();
        if (layout == null || text == null || text.length() == 0) {
            return;
        }
        int layoutHeight = layout.getHeight();
        if (layoutHeight <= 0 || verticalScroll.getHeight() <= 0) {
            return;
        }

        int[] scrollLocation = new int[2];
        verticalScroll.getLocationOnScreen(scrollLocation);
        int[] horizontalLocation = new int[2];
        horizontalScroll.getLocationOnScreen(horizontalLocation);

        float focusViewportY = clamp(focusScreenY - scrollLocation[1],
                0f, verticalScroll.getHeight());
        float focusViewportX = clamp(focusScreenX - horizontalLocation[0],
                0f, Math.max(0, horizontalScroll.getWidth()));
        int textTop = horizontalScroll.getTop() + contentView.getTop()
                + contentView.getTotalPaddingTop();
        int textLeft = horizontalScroll.getLeft() + contentView.getLeft()
                + contentView.getTotalPaddingLeft();

        float layoutY = verticalScroll.getScrollY() + focusViewportY - textTop;
        int line = layout.getLineForVertical((int) clamp(layoutY, 0f, layoutHeight - 1f));
        float layoutX = horizontalScroll.getScrollX() + focusViewportX - textLeft;
        // Clamp to the visual line so a pinch in the empty area to the right of
        // a line anchors to that line rather than causing a large jump.
        float anchorX = clamp(layoutX, layout.getLineLeft(line), layout.getLineRight(line));
        int offset = layout.getOffsetForHorizontal(line, anchorX);
        offset = Math.max(0, Math.min(offset, text.length() - 1));
        int anchorLine = layout.getLineForOffset(offset);

        zoomAnchorOffset = offset;
        zoomAnchorBaselineDelta = layoutY - layout.getLineBaseline(anchorLine);
        zoomAnchorCharDeltaX = anchorX - layout.getPrimaryHorizontal(offset);
        zoomAnchorFontSize = fontSize;
        zoomFocusScreenX = horizontalLocation[0] + focusViewportX;
        zoomFocusScreenY = scrollLocation[1] + focusViewportY;
        zoomAnchorValid = true;
    }

    private void restoreTextAnchor() {
        if (!zoomAnchorValid || isPreviewActive()) {
            return;
        }
        Layout layout = contentView.getLayout();
        CharSequence text = contentView.getText();
        if (layout == null || text == null || text.length() == 0) {
            return;
        }
        int offset = Math.max(0, Math.min(zoomAnchorOffset, text.length() - 1));
        int line = layout.getLineForOffset(offset);
        float scale = zoomAnchorFontSize > 0f ? fontSize / zoomAnchorFontSize : 1f;
        int textTop = horizontalScroll.getTop() + contentView.getTop()
                + contentView.getTotalPaddingTop();
        int textLeft = horizontalScroll.getLeft() + contentView.getLeft()
                + contentView.getTotalPaddingLeft();

        float baseline = layout.getLineBaseline(line);
        int[] vLoc = new int[2];
        verticalScroll.getLocationOnScreen(vLoc);
        int[] hLoc = new int[2];
        horizontalScroll.getLocationOnScreen(hLoc);
        float viewportY = zoomFocusScreenY - vLoc[1];
        float viewportX = zoomFocusScreenX - hLoc[0];
        int targetY = Math.round(textTop + baseline - viewportY
                + zoomAnchorBaselineDelta * scale);
        int maxY = Math.max(0, horizontalScroll.getHeight() - verticalScroll.getHeight());
        verticalScroll.scrollTo(0, Math.max(0, Math.min(maxY, targetY)));

        float charX = layout.getPrimaryHorizontal(offset);
        int targetX = Math.round(textLeft + charX + zoomAnchorCharDeltaX * scale
                - viewportX);
        int maxX = 0;
        if (horizontalScroll.getChildCount() > 0) {
            maxX = Math.max(0, horizontalScroll.getChildAt(0).getWidth()
                    - horizontalScroll.getWidth());
        }
        horizontalScroll.scrollTo(Math.max(0, Math.min(maxX, targetX)), 0);
    }

    /**
     * The preview is HTML, so the closest equivalent of a character anchor is
     * the fractional position of the content under the pinch focus. Scaling that
     * position by the change in content height keeps the focus in place.
     */
    private void capturePreviewAnchor(float focusScreenX, float focusScreenY) {
        zoomAnchorValid = false;
        previewAnchorValid = false;
        if (webView == null || webView.getHeight() <= 0) {
            return;
        }
        int[] location = new int[2];
        webView.getLocationOnScreen(location);
        float focusViewportY = clamp(focusScreenY - location[1], 0f, webView.getHeight());
        int range = webView.contentScrollRange();
        int extent = webView.contentScrollExtent();
        if (range <= extent) {
            return;
        }
        previewAnchorFocusScreenY = location[1] + focusViewportY;
        previewAnchorContentY = webView.contentScrollOffset() + focusViewportY;
        previewAnchorRange = Math.max(1f, range);
        previewAnchorValid = true;
    }

    private void restorePreviewAnchor() {
        if (webView == null || !isPreviewActive() || !previewAnchorValid) {
            return;
        }
        int range = webView.contentScrollRange();
        int extent = webView.contentScrollExtent();
        int max = Math.max(0, range - extent);
        if (max == 0) {
            webView.scrollTo(0, 0);
            return;
        }
        int[] location = new int[2];
        webView.getLocationOnScreen(location);
        float focusViewportY = clamp(previewAnchorFocusScreenY - location[1],
                0f, webView.getHeight());
        float scale = range / Math.max(1f, previewAnchorRange);
        int target = Math.round(previewAnchorContentY * scale - focusViewportY);
        webView.scrollTo(0, Math.max(0, Math.min(max, target)));
    }

    private void schedulePreviewScrollRestore() {
        if (webView == null) {
            return;
        }
        webView.removeCallbacks(previewScrollRestore);
        webView.postDelayed(previewScrollRestore, 60L);
    }

    private final Runnable previewScrollRestore = new Runnable() {
        @Override
        public void run() {
            restorePreviewAnchor();
        }
    };

    private static float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
    }

    private void applyWrap() {
        zoomAnchorValid = false;
        previewAnchorValid = false;
        horizontalScroll.setWrapContent(wrap);
        ViewGroup.LayoutParams params = contentView.getLayoutParams();
        params.width = wrap
                ? ViewGroup.LayoutParams.MATCH_PARENT
                : ViewGroup.LayoutParams.WRAP_CONTENT;
        contentView.setLayoutParams(params);
        contentView.setHorizontallyScrolling(!wrap);
        horizontalScroll.setHorizontalScrollBarEnabled(!wrap);
    }

    private void applyWhitespace() {
        whitespaceLayout.setShowWhitespace(showWhitespace);
    }

    private void showViewerMenu(View anchor) {
        boolean previewActive = isPreviewActive();
        PopupMenu popup = new PopupMenu(this, anchor);
        popup.getMenuInflater().inflate(R.menu.menu_viewer, popup.getMenu());
        popup.getMenu().findItem(R.id.action_wrap).setChecked(wrap);
        popup.getMenu().findItem(R.id.action_wrap).setVisible(!previewActive);
        popup.getMenu().findItem(R.id.action_whitespace).setChecked(showWhitespace);
        popup.getMenu().findItem(R.id.action_whitespace).setVisible(!previewActive);
        popup.getMenu().findItem(R.id.action_markdown).setChecked(markdownPreview);
        popup.getMenu().findItem(R.id.action_markdown)
                .setVisible(previewHtml != null && loaded != null && !loaded.isBinary());
        popup.getMenu().findItem(R.id.action_syntax).setChecked(syntaxEnabled);
        popup.getMenu().findItem(R.id.action_syntax)
                .setVisible(highlightedText != null && !previewActive);
        popup.getMenu().findItem(R.id.action_reload)
                .setVisible(uri != null);
        popup.getMenu().findItem(R.id.action_share)
                .setVisible(loaded != null && !loaded.isBinary());
        popup.setOnMenuItemClickListener(item -> handleMenuAction(item.getItemId()));
        popup.show();
    }

    private boolean handleMenuAction(int id) {
        if (id == R.id.action_wrap) {
            wrap = !wrap;
            getSharedPreferences(PREFS, MODE_PRIVATE)
                    .edit().putBoolean(KEY_WRAP, wrap).apply();
            applyWrap();
            return true;
        }
        if (id == R.id.action_whitespace) {
            showWhitespace = !showWhitespace;
            getSharedPreferences(PREFS, MODE_PRIVATE)
                    .edit().putBoolean(KEY_WHITESPACE, showWhitespace).apply();
            applyWhitespace();
            return true;
        }
        if (id == R.id.action_markdown) {
            if (previewHtml == null) {
                return true;
            }
            markdownPreview = !markdownPreview;
            getSharedPreferences(PREFS, MODE_PRIVATE)
                    .edit().putBoolean(KEY_MARKDOWN_PREVIEW, markdownPreview).apply();
            resetHeader();
            renderContent(true);
            return true;
        }
        if (id == R.id.action_reload) {
            loadFile();
            return true;
        }
        if (id == R.id.action_syntax) {
            if (highlightedText == null) {
                return true;
            }
            syntaxEnabled = !syntaxEnabled;
            getSharedPreferences(PREFS, MODE_PRIVATE)
                    .edit().putBoolean(KEY_SYNTAX, syntaxEnabled).apply();
            renderContent(false);
            return true;
        }
        if (id == R.id.action_share) {
            shareText();
            return true;
        }
        return false;
    }

    private void shareText() {
        if (loaded == null) {
            return;
        }
        String text = loaded.text;
        if (text.length() > 100_000) {
            text = text.substring(0, 100_000) + "\n\n[...]";
        }
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("text/plain");
        send.putExtra(Intent.EXTRA_SUBJECT, displayName);
        send.putExtra(Intent.EXTRA_TEXT, text);
        try {
            startActivity(Intent.createChooser(send, getString(R.string.share)));
        } catch (Exception e) {
            Toast.makeText(this, R.string.share_failed, Toast.LENGTH_SHORT).show();
        }
    }

    @SuppressWarnings("deprecation")
    private void ensureWebView() {
        if (webView != null) {
            return;
        }
        ObservableWebView view = new ObservableWebView(this);
        view.setBackgroundColor(color(R.color.background));
        WebSettings settings = view.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setAllowFileAccess(true);
        settings.setAllowContentAccess(false);
        // The preview page is local and its scripts come from assets. Raw Markdown
        // HTML is escaped and sanitized before it reaches the page. Do not let
        // JavaScript on the file:// page read other file:// URLs.
        settings.setAllowFileAccessFromFileURLs(false);
        settings.setAllowUniversalAccessFromFileURLs(false);
        settings.setBlockNetworkLoads(true);
        settings.setBlockNetworkImage(true);
        // Network loads are blocked above; only embedded data: images can render.
        settings.setLoadsImagesAutomatically(true);
        settings.setSupportZoom(false);
        settings.setBuiltInZoomControls(false);
        settings.setDisplayZoomControls(false);
        settings.setUseWideViewPort(true);
        settings.setLoadWithOverviewMode(false);
        settings.setJavaScriptCanOpenWindowsAutomatically(false);
        settings.setMediaPlaybackRequiresUserGesture(true);
        settings.setCacheMode(WebSettings.LOAD_NO_CACHE);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            settings.setAlgorithmicDarkeningAllowed(false);
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            settings.setForceDark(WebSettings.FORCE_DARK_OFF);
        }
        view.setVerticalScrollBarEnabled(false);
        view.setHorizontalScrollBarEnabled(false);
        view.setOverScrollMode(View.OVER_SCROLL_NEVER);
        view.setVisibility(View.GONE);
        view.setOnScrollListener(scrollY -> {
            if (isPreviewActive()) {
                handleDocumentScroll(scrollY);
            }
        });
        view.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView webView, String url) {
                openExternalLink(url);
                return true;
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView webView,
                                                    WebResourceRequest request) {
                openExternalLink(request.getUrl().toString());
                return true;
            }
        });
        webView = view;
        contentArea.addView(view, 1, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        applyWebTextZoom();
    }

    private void openExternalLink(String url) {
        if (url == null) {
            return;
        }
        Uri target;
        try {
            target = Uri.parse(url);
        } catch (Exception ignored) {
            return;
        }
        String scheme = target.getScheme();
        if (scheme == null) {
            return;
        }
        if ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme)
                || "mailto".equalsIgnoreCase(scheme)) {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, target));
            } catch (Exception ignored) {
                // No browser or mail app available.
            }
        }
    }

    private void handleDocumentScroll(int scrollY) {
        if (destroyed || loaded == null || pinching) {
            return;
        }
        if (headerAnimator != null) {
            lastScrollY = scrollY;
            scrollDownAmount = 0;
            scrollUpAmount = 0;
            return;
        }
        if (lastScrollY < 0) {
            lastScrollY = scrollY;
            return;
        }
        int delta = scrollY - lastScrollY;
        lastScrollY = scrollY;

        if (scrollY <= dp(2)) {
            scrollDownAmount = 0;
            scrollUpAmount = 0;
            showHeader();
            return;
        }
        if (delta > 0) {
            scrollUpAmount = 0;
            scrollDownAmount += delta;
            if (!headerHidden && scrollDownAmount > dp(14)) {
                scrollDownAmount = 0;
                hideHeader();
            }
        } else if (delta < 0) {
            scrollDownAmount = 0;
            scrollUpAmount -= delta;
            if (headerHidden && scrollUpAmount > dp(8)) {
                scrollUpAmount = 0;
                showHeader();
            }
        }
    }

    private void hideHeader() {
        if (headerHidden) {
            return;
        }
        if (headerFullHeight <= 0) {
            headerFullHeight = headerView.getHeight();
        }
        if (headerFullHeight <= 0) {
            return;
        }
        headerHidden = true;
        animateHeader(0);
    }

    private void showHeader() {
        if (!headerHidden) {
            return;
        }
        headerHidden = false;
        if (headerFullHeight <= 0) {
            headerFullHeight = headerView.getHeight();
        }
        if (headerFullHeight <= 0) {
            resetHeader();
            return;
        }
        animateHeader(headerFullHeight);
    }

    private void animateHeader(final int targetHeight) {
        if (headerAnimator != null) {
            headerAnimator.cancel();
            headerAnimator = null;
        }
        final int startHeight = headerView.getHeight();
        if (startHeight == targetHeight) {
            if (targetHeight == 0) {
                headerView.setVisibility(View.GONE);
            } else {
                ViewGroup.LayoutParams params = headerView.getLayoutParams();
                params.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                headerView.setLayoutParams(params);
                headerView.setAlpha(1f);
            }
            return;
        }

        headerView.setVisibility(View.VISIBLE);
        final ValueAnimator animator = ValueAnimator.ofInt(startHeight, targetHeight);
        animator.setDuration(180L);
        animator.setInterpolator(new DecelerateInterpolator());
        animator.addUpdateListener(animation -> {
            int height = (int) animation.getAnimatedValue();
            ViewGroup.LayoutParams params = headerView.getLayoutParams();
            params.height = height;
            headerView.setLayoutParams(params);
            headerView.setAlpha(headerFullHeight > 0
                    ? Math.max(0f, Math.min(1f, (float) height / headerFullHeight)) : 1f);
        });
        animator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                if (headerAnimator != animator) {
                    return;
                }
                headerAnimator = null;
                lastScrollY = -1;
                scrollDownAmount = 0;
                scrollUpAmount = 0;
                if (targetHeight == 0) {
                    headerView.setVisibility(View.GONE);
                } else {
                    ViewGroup.LayoutParams params = headerView.getLayoutParams();
                    params.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                    headerView.setLayoutParams(params);
                    headerView.setAlpha(1f);
                }
            }
        });
        headerAnimator = animator;
        animator.start();
    }

    private void resetHeader() {
        if (headerAnimator != null) {
            headerAnimator.cancel();
            headerAnimator = null;
        }
        headerHidden = false;
        ViewGroup.LayoutParams params = headerView.getLayoutParams();
        params.height = ViewGroup.LayoutParams.WRAP_CONTENT;
        headerView.setLayoutParams(params);
        headerView.setAlpha(1f);
        headerView.setVisibility(View.VISIBLE);
        lastScrollY = -1;
        scrollDownAmount = 0;
        scrollUpAmount = 0;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        resetHeader();
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent event) {
        if (event.getPointerCount() > 0) {
            // Detector coordinates are window-local; remember the window offset
            // so the focal point can be mapped to screen and viewport space.
            windowOffsetX = event.getRawX() - event.getX();
            windowOffsetY = event.getRawY() - event.getY();
        }
        if (isImagePreview()) {
            // The WebView handles pinch zoom and panning of images itself.
            return super.dispatchTouchEvent(event);
        }
        if (scaleDetector != null) {
            scaleDetector.onTouchEvent(event);
        }

        // Two-finger gestures belong to the zoom handler. If the ScrollView or
        // the preview WebView also processed them, they would scroll the content
        // (and auto-hide the header) while the zoom is anchoring the focal point.
        // Cancel the child gesture when the second finger arrives and swallow the
        // rest until every finger is up.
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
            suppressChildTouches = false;
        }
        if (event.getPointerCount() >= 2) {
            if (event.getActionMasked() == MotionEvent.ACTION_CANCEL) {
                suppressChildTouches = false;
            } else if (!suppressChildTouches) {
                suppressChildTouches = true;
                MotionEvent cancel = MotionEvent.obtain(event);
                cancel.setAction(MotionEvent.ACTION_CANCEL);
                super.dispatchTouchEvent(cancel);
                cancel.recycle();
            }
            return true;
        }
        if (suppressChildTouches) {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                suppressChildTouches = false;
            }
            return true;
        }
        return super.dispatchTouchEvent(event);
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        if (headerAnimator != null) {
            headerAnimator.cancel();
            headerAnimator = null;
        }
        if (webView != null) {
            webView.stopLoading();
            if (webView.getParent() instanceof ViewGroup) {
                ((ViewGroup) webView.getParent()).removeView(webView);
            }
            webView.destroy();
            webView = null;
        }
        super.onDestroy();
    }

    @SuppressWarnings("deprecation")
    private int color(int resourceId) {
        return getResources().getColor(resourceId);
    }
}
