package com.markoutte.textviewer;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.Layout;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.method.LinkMovementMethod;
import android.text.style.BackgroundColorSpan;
import android.text.style.ClickableSpan;
import android.view.ActionMode;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** Reader screen for one RSS entry with on-demand article extraction. */
public class RssEntryActivity extends Activity implements CommentEditorHost {
    static final String EXTRA_ENTRY_ID = "com.markoutte.textviewer.extra.RSS_ENTRY_ID";
    static final String EXTRA_CATEGORY = "com.markoutte.textviewer.extra.RSS_ENTRY_CATEGORY";
    static final String EXTRA_COMMENT_ID = "com.markoutte.textviewer.extra.COMMENT_ID";
    static final String CATEGORY_FAVORITES = "favorites";
    static final String CATEGORY_NEW = "new";
    static final String CATEGORY_READ = "read";

    private static final String FONT_PREFS = "rss_font_settings";
    private static final String KEY_FONT_SIZE = "font_size";
    private static final String KEY_FONT_FAMILY = "font_family";
    private static final String KEY_LINE_SPACING = "line_spacing";
    private static final String KEY_PAGE_MARGIN = "page_margin";
    private static final int DEFAULT_FONT_SIZE = 15;
    private static final int MIN_FONT_SIZE = 9;
    private static final int MAX_FONT_SIZE = 32;
    private static final int DEFAULT_LINE_SPACING = 0;
    private static final int BASE_LINE_SPACING = 150;
    private static final int MIN_LINE_SPACING = 100;
    private static final int MAX_LINE_SPACING = 250;
    private static final int LINE_SPACING_STEP = 10;
    private static final int DEFAULT_PAGE_MARGIN = 0;
    private static final int BASE_PAGE_MARGIN = 24;
    private static final int MIN_PAGE_MARGIN = 8;
    private static final int MAX_PAGE_MARGIN = 64;
    private static final int PAGE_MARGIN_STEP = 8;
    private static final String FONT_FAMILY_DEFAULT = "default";
    private static final int REQUEST_RECORD_AUDIO = 2004;

    private long entryId;
    private String entryCategory = CATEGORY_NEW;
    private RssStore.Entry entry;
    private TextView heading;
    private TextView dateView;
    private TextView textView;
    private ScrollView contentScroll;
    private ObservableWebView webView;
    private ImageButton prevButton;
    private ImageButton nextButton;
    private ImageButton summaryButton;
    private ImageButton markReadButton;
    private ImageButton favoriteButton;
    private ImageButton originalButton;
    private View pillView;
    private View headerOverlay;
    private android.view.View summaryBox;
    private TextView summaryShimmer;
    private TextView summaryText;
    private PullRefreshContainer contentFrame;
    private View textContainer;
    private TextView loadingLabel;
    private WebView imagePreviewWebView;
    private String imagePreviewTitle;
    private float fontSize = DEFAULT_FONT_SIZE;
    private String fontFamily = FONT_FAMILY_DEFAULT;
    private int lineSpacingPercent = DEFAULT_LINE_SPACING;
    private int pageMarginDp = DEFAULT_PAGE_MARGIN;
    private float baseFallbackLineSpacingExtra;
    private float baseFallbackLineSpacingMultiplier;
    private Typeface monospaceTypeface;
    private final List<DocumentComment> rssComments = new ArrayList<>();
    private final CommentAudioPlayer audioPlayer = new CommentAudioPlayer();
    private CommentAudioRecorder audioRecorder;
    private PendingCommentEditor activeCommentEditor;
    private PendingCommentEditor pendingCommentEditorRestore;
    private SyntaxHighlighter.Palette rssPalette;
    private ReloadPosition pendingRssRestore;
    private long pendingRssCommentId = -1;
    private int rssRestoreGeneration;
    private boolean rssPreviewReady;
    private boolean rssCommentsScriptReady;
    private String rssCommentsScript;
    private int headerFullHeight;
    private int headerCollapseOffset;
    private int lastEntryScrollY = -1;
    private boolean loading;
    private boolean loadingSummary;
    private boolean destroyed;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        setTheme(ThemeUtil.isNight(this) ? R.style.AppTheme_Dark : R.style.AppTheme_Light);
        super.onCreate(savedInstanceState);
        entryId = getIntent() == null ? -1 : getIntent().getLongExtra(EXTRA_ENTRY_ID, -1);
        pendingRssCommentId = getIntent() == null ? -1
                : getIntent().getLongExtra(EXTRA_COMMENT_ID, -1);
        if (entryId <= 0) {
            finish();
            return;
        }
        setContentView(R.layout.activity_rss_entry);
        if (savedInstanceState != null) {
            pendingCommentEditorRestore = PendingCommentEditorCodec.parse(
                    savedInstanceState.getString("comment_editor_state"));
        }
        ImageButton back = findViewById(R.id.rss_entry_back);
        back.setOnClickListener(v -> {
            if (imagePreviewWebView != null) {
                closeImagePreview();
            } else {
                finish();
            }
        });
        TextView toolbarTitle = findViewById(R.id.rss_entry_toolbar_title);
        ImageButton shareButton = findViewById(R.id.rss_entry_share);
        shareButton.setOnClickListener(v -> {
            if (entry != null) {
                String link = entry.link == null ? "" : entry.link.trim();
                String title = entry.title == null ? "" : entry.title.trim();
                shareEntryLink(title, link);
            }
        });
        originalButton = findViewById(R.id.rss_entry_original);
        originalButton.setOnClickListener(v -> {
            if (entry == null) return;
            String link = entry.link == null ? "" : entry.link.trim();
            if (!link.isEmpty()) openInternalBrowser(link);
        });
        ImageButton fontButton = findViewById(R.id.rss_entry_font);
        fontButton.setOnClickListener(v -> showFontSettingsDialog());
        heading = findViewById(R.id.rss_entry_heading);
        dateView = findViewById(R.id.rss_entry_date);
        textView = findViewById(R.id.rss_entry_text);
        textView.setCustomSelectionActionModeCallback(createRssTextActionModeCallback());
        baseFallbackLineSpacingExtra = textView.getLineSpacingExtra();
        baseFallbackLineSpacingMultiplier = textView.getLineSpacingMultiplier();
        textContainer = findViewById(R.id.rss_entry_text_container);
        contentScroll = findViewById(R.id.rss_entry_scroll);
        webView = findViewById(R.id.rss_entry_web);
        loadFontSettings();
        rssPalette = new SyntaxHighlighter.Palette(
                color(R.color.syntax_keyword),
                color(R.color.syntax_string),
                color(R.color.syntax_comment),
                color(R.color.syntax_number),
                color(R.color.syntax_function),
                color(R.color.syntax_annotation));
        prevButton = findViewById(R.id.rss_entry_prev);
        nextButton = findViewById(R.id.rss_entry_next);
        summaryButton = findViewById(R.id.rss_entry_summary);
        markReadButton = findViewById(R.id.rss_entry_mark_read);
        markReadButton.setOnClickListener(v -> markEntryAsRead());
        favoriteButton = findViewById(R.id.rss_entry_favorite);
        favoriteButton.setOnClickListener(v -> toggleFavorite());
        pillView = findViewById(R.id.rss_entry_pill);
        summaryBox = findViewById(R.id.rss_entry_summary_box);
        summaryShimmer = findViewById(R.id.rss_entry_summary_shimmer);
        summaryText = findViewById(R.id.rss_entry_summary_text);
        contentFrame = findViewById(R.id.rss_entry_content_frame);
        loadingLabel = findViewById(R.id.rss_entry_loading_label);
        headerOverlay = findViewById(R.id.rss_entry_header_overlay);
        headerFullHeight = headerHeightPx();
        if (headerOverlay != null) {
            headerOverlay.addOnLayoutChangeListener((view, left, top, right, bottom,
                                                      oldLeft, oldTop, oldRight, oldBottom) -> {
                int height = bottom - top;
                if (height <= 0 || height == headerFullHeight) return;
                headerFullHeight = height;
                updateContentHeaderInsets();
                if (webView != null && webView.getVisibility() == View.VISIBLE) {
                    applyRssFontSettingsToWeb();
                }
            });
        }
        contentScroll.setOnScrollChangeListener((view, scrollX, scrollY,
                                                 oldScrollX, oldScrollY) -> {
            if (contentScroll.getVisibility() == View.VISIBLE
                    && imagePreviewWebView == null) {
                handleEntryScroll(scrollY);
            }
        });
        updateContentHeaderInsets();
        contentFrame.setOnRefreshListener(this::reloadArticleContent);
        prevButton.setOnClickListener(v -> navigateEntry(-1));
        nextButton.setOnClickListener(v -> navigateEntry(1));
        summaryButton.setOnClickListener(v -> requestArticleSummary());
        setupWebView();
        entry = RssStore.getEntry(this, entryId);
        if (entry == null) {
            AppLog.log("RSS", "entry screen missing id=" + entryId);
            finish();
            return;
        }
        String requestedCategory = getIntent() == null ? null
                : getIntent().getStringExtra(EXTRA_CATEGORY);
        entryCategory = isValidCategory(requestedCategory)
                ? requestedCategory : inferCategory(entry);
        AppLog.log("RSS", "entry screen open id=" + entryId
                + " title=" + entry.title + " link=" + entry.link
                + " read=" + entry.read + " category=" + entryCategory
                + " commentId=" + pendingRssCommentId);
        RssStore.markEntryOpened(this, entry.id);
        maybeRecordRecentArticle();
        if (originalButton != null) {
            String originalLink = entry.link == null ? "" : entry.link.trim();
            originalButton.setVisibility(originalLink.isEmpty() ? View.GONE : View.VISIBLE);
        }
        updateMarkReadButton();
        updateFavoriteButton();
        String title = entry.title == null ? "" : entry.title.trim();
        if (title.isEmpty()) title = getString(R.string.rss_entry_title);
        toolbarTitle.setText(title);
        heading.setText(title);
        long time = entry.publishedAt > 0 ? entry.publishedAt : entry.fetchedAt;
        dateView.setText(CommentStore.formatTimestamp(this, time));
        rssComments.clear();
        rssComments.addAll(CommentStore.load(this, rssCommentKey()));
        pendingRssRestore = ReloadPositionCodec.parse(
                CommentStore.loadDocumentPosition(this, rssCommentKey()));
        showEntryContent();
        updateNavigation();
        maybeRestoreRssCommentEditor();
        File articleHtml = RssStore.articleHtmlFile(this, entryId);
        AppLog.log("RSS", "entry full load decision id=" + entryId
                + " cached=" + articleHtml.isFile()
                + " link=" + entry.link
                + " extractedChars=" + (entry.extractedText == null
                ? 0 : entry.extractedText.length()));
        if (!articleHtml.isFile()) {
            loadArticleText();
        } else {
            AppLog.log("RSS", "article cache used id=" + entryId);
        }
    }

    private void setupWebView() {
        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(false);
        settings.setAllowFileAccess(true);
        settings.setAllowContentAccess(false);
        try {
            settings.setAllowFileAccessFromFileURLs(true);
        } catch (Throwable ignored) {
            // Best effort for local article images.
        }
        settings.setBlockNetworkLoads(true);
        settings.setSupportZoom(true);
        settings.setBuiltInZoomControls(true);
        settings.setDisplayZoomControls(false);
        webView.setBackgroundColor(color(R.color.background));
        webView.addJavascriptInterface(new ArticleImageBridge(), "ArticleImages");
        webView.addJavascriptInterface(new RssCommentsBridge(), "PreviewComments");
        webView.setSelectionTranslationEnabled(true);
        webView.setOnSelectionTranslationListener((view, mode) ->
                requestArticleTranslation(view, mode));
        webView.setSelectionCommentsEnabled(true);
        webView.setOnSelectionCommentListener(new ObservableWebView.OnSelectionCommentListener() {
            @Override
            public void onAddComment(ObservableWebView observableWebView, android.view.ActionMode mode) {
                requestRssPreviewComment(observableWebView, mode);
            }

            @Override
            public void onEditComment(ObservableWebView observableWebView, android.view.ActionMode mode) {
            }
        });
        webView.setOnScrollListener(scrollY -> {
            if (webView != null && webView.getVisibility() == View.VISIBLE
                    && imagePreviewWebView == null) {
                if (webView.isUserScrollActive() && rssRestoreGeneration > 0) {
                    rssRestoreGeneration++;
                }
                handleEntryScroll(scrollY);
            }
        });
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view,
                                                    WebResourceRequest request) {
                if (request != null && request.getUrl() != null) {
                    return handleArticleLink(request.getUrl().toString());
                }
                return true;
            }

            @Override
            @SuppressWarnings("deprecation")
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                return handleArticleLink(url);
            }

            @Override
            public void onReceivedError(WebView view, int errorCode,
                                        String description, String failingUrl) {
                AppLog.log("RSS", "article web error code=" + errorCode
                        + " desc=" + description + " url=" + failingUrl);
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                if (view != webView) return;
                if (pendingRssCommentId > 0) pendingRssRestore = null;
                applyRssFontSettingsToWeb();
                rssPreviewReady = true;
                syncWebSummary();
                refreshRssPreviewComments();
                applyPendingRssRestoreIfNeeded();
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request,
                                        WebResourceError error) {
                AppLog.log("RSS", "article web resource error url="
                        + (request == null ? null : request.getUrl())
                        + " desc=" + (error == null ? null : error.getDescription()));
            }
        });
    }

    private void requestArticleTranslation(final ObservableWebView view,
                                           final android.view.ActionMode mode) {
        if (view == null) {
            if (mode != null) mode.finish();
            return;
        }
        view.evaluateJavascript(
                "(function(){try{var s=window.getSelection?window.getSelection():null;"
                        + "return s&&!s.isCollapsed?s.toString():'';}catch(e){return '';}})()",
                value -> {
                    String selected = DocumentSupport.decodeEvaluateString(value);
                    if (mode != null) mode.finish();
                    if (destroyed || selected == null || selected.trim().isEmpty()) return;
                    LocalTranslation.start(this, selected, null);
                });
    }

    private String rssCommentKey() {
        return "rss:" + entryId;
    }

    private String rssCommentName() {
        if (entry != null) {
            String title = entry.title == null ? "" : entry.title.trim();
            if (!title.isEmpty()) return title;
            String link = entry.link == null ? "" : entry.link.trim();
            if (!link.isEmpty()) return link;
        }
        return getString(R.string.rss_entry_title);
    }

    private ActionMode.Callback createRssTextActionModeCallback() {
        return new ActionMode.Callback() {
            @Override
            public boolean onCreateActionMode(ActionMode mode, Menu menu) {
                Util.ensureActionFirst(menu, R.id.action_add_comment,
                        getString(R.string.menu_footnote), R.id.action_translate);
                Util.ensureActionAtEnd(menu, R.id.action_translate,
                        getString(R.string.menu_local_translate));
                return true;
            }

            @Override
            public boolean onPrepareActionMode(ActionMode mode, Menu menu) {
                MenuItem add = Util.ensureActionFirst(menu, R.id.action_add_comment,
                        getString(R.string.menu_footnote), R.id.action_translate);
                if (add != null) {
                    int start = textView == null ? -1 : textView.getSelectionStart();
                    int end = textView == null ? -1 : textView.getSelectionEnd();
                    add.setVisible(start >= 0 && end > start);
                }
                Util.ensureActionAtEnd(menu, R.id.action_translate,
                        getString(R.string.menu_local_translate));
                return true;
            }

            @Override
            public boolean onActionItemClicked(ActionMode mode, MenuItem item) {
                if (item.getItemId() == R.id.action_add_comment) {
                    addRssFallbackCommentFromSelection();
                    mode.finish();
                    return true;
                }
                if (item.getItemId() == R.id.action_translate) {
                    LocalTranslation.translateFromTextView(RssEntryActivity.this, textView, false);
                    mode.finish();
                    return true;
                }
                return false;
            }

            @Override
            public void onDestroyActionMode(ActionMode mode) {
            }
        };
    }

    private void addRssFallbackCommentFromSelection() {
        if (textView == null) return;
        CharSequence content = textView.getText();
        if (content == null || content.length() == 0) return;
        int start = Math.max(0, Math.min(textView.getSelectionStart(), content.length()));
        int end = Math.max(0, Math.min(textView.getSelectionEnd(), content.length()));
        if (start > end) {
            int swap = start;
            start = end;
            end = swap;
        }
        if (start >= end) return;
        String quote = content.subSequence(start, end).toString();
        if (quote.trim().isEmpty()) return;
        String source = content.toString();
        int occurrence = countRssOccurrencesBefore(source, quote, start);
        DocumentComment created = CommentStore.addComment(this, rssCommentKey(),
                rssCommentName(), start, end, quote, "", occurrence);
        if (created == null) return;
        updateRssCommentAnchor(created, source, start, end);
        rssComments.add(created);
        sortRssComments(created);
        applyRssCommentOverlays();
        AppLog.log("RSS", "footnote added id=" + created.id + " entry=" + entryId
                + " start=" + start + " end=" + end + " quoteLen=" + quote.length());
    }

    private static int countRssOccurrencesBefore(String text, String quote, int position) {
        if (text == null || quote == null || quote.isEmpty() || position <= 0) return 0;
        int count = 0;
        int from = 0;
        while (from < position) {
            int index = text.indexOf(quote, from);
            if (index < 0 || index >= position) break;
            count++;
            from = index + Math.max(1, quote.length());
        }
        return count;
    }

    private void updateRssCommentAnchor(DocumentComment comment, String source,
                                        int start, int end) {
        if (comment == null || source == null || start < 0 || end > source.length()) return;
        int beforeStart = Math.max(0, start - 96);
        int afterEnd = Math.min(source.length(), end + 96);
        String before = source.substring(beforeStart, start);
        String after = source.substring(end, afterEnd);
        float ratio = source.isEmpty() ? 0f : (float) start / source.length();
        CommentStore.updateCommentAnchorContext(this, comment, before, after, ratio);
    }

    private void sortRssComments(final DocumentComment added) {
        Collections.sort(rssComments, (left, right) -> {
            if (left == added && right != added) return 1;
            if (right == added && left != added) return -1;
            int cmp = Integer.compare(left.start, right.start);
            if (cmp != 0) return cmp;
            return Long.compare(left.id, right.id);
        });
    }

    private void requestRssPreviewComment(final ObservableWebView view, final ActionMode mode) {
        if (view == null || destroyed) {
            if (mode != null) mode.finish();
            return;
        }
        view.evaluateJavascript(
                "(function(){return window.__appCaptureSelection ? "
                        + "window.__appCaptureSelection() : '';})()",
                value -> {
                    String decoded = DocumentSupport.decodeEvaluateString(value);
                    if (mode != null) mode.finish();
                    if (destroyed || decoded == null || decoded.isEmpty()) return;
                    try {
                        JSONObject selection = new JSONObject(decoded);
                        String quote = selection.optString("quote", "").trim();
                        if (quote.isEmpty()) return;
                        int occurrence = selection.optInt("occurrence", 0);
                        double ratio = selection.optDouble("ratio", 0d);
                        String before = selection.optString("anchorBefore", "");
                        String after = selection.optString("anchorAfter", "");
                        DocumentComment created = CommentStore.addComment(this,
                                rssCommentKey(), rssCommentName(), -1, -1,
                                quote, "", occurrence);
                        if (created == null) return;
                        float safeRatio = ratio >= 0d && ratio <= 1d ? (float) ratio : 0f;
                        CommentStore.updateCommentAnchorContext(this, created,
                                before, after, safeRatio);
                        created.anchorBefore = before;
                        created.anchorAfter = after;
                        created.anchorRatio = safeRatio;
                        rssComments.add(created);
                        sortRssComments(created);
                        applyRssCommentOverlays();
                        clearRssPreviewSelection();
                        AppLog.log("RSS", "footnote added id=" + created.id
                                + " entry=" + entryId + " quoteLen=" + quote.length()
                                + " occurrence=" + occurrence
                                + " ratio=" + safeRatio);
                    } catch (Exception ignored) {
                        // Invalid selection payload.
                    }
                });
    }

    private void clearRssPreviewSelection() {
        if (webView == null) return;
        try {
            webView.evaluateJavascript(
                    "(function(){try{var s=window.getSelection?window.getSelection():null;"
                            + "if(s&&s.removeAllRanges)s.removeAllRanges();}catch(e){}"
                            + "return true;})()", null);
        } catch (Exception ignored) {
            // The page may already be gone.
        }
    }

    private String loadRssCommentsScript() {
        if (rssCommentsScript != null) return rssCommentsScript;
        try (InputStream input = getAssets().open("preview_comments.js")) {
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int read;
            while ((read = input.read(buffer)) != -1) output.write(buffer, 0, read);
            rssCommentsScript = new String(output.toByteArray(), StandardCharsets.UTF_8);
        } catch (Exception ignored) {
            rssCommentsScript = "";
        }
        return rssCommentsScript;
    }

    private void putRssCommentAudioJson(JSONObject item, DocumentComment comment)
            throws Exception {
        JSONArray audios = new JSONArray();
        long totalDuration = 0L;
        if (comment.audios != null) {
            for (CommentAudio audio : comment.audios) {
                if (audio == null || audio.path == null || audio.path.trim().isEmpty()
                        || !new File(audio.path).isFile()) {
                    continue;
                }
                JSONObject entry = new JSONObject();
                entry.put("id", audio.id);
                entry.put("duration", audio.duration);
                entry.put("durationLabel", CommentStore.formatAudioDuration(audio.duration));
                entry.put("waveform", audio.waveform == null ? "" : audio.waveform);
                audios.put(entry);
                totalDuration += Math.max(0L, audio.duration);
            }
        }
        item.put("hasAudio", audios.length() > 0);
        item.put("audios", audios);
        item.put("audioCount", audios.length());
        item.put("audioDuration", totalDuration);
        item.put("audioDurationLabel",
                CommentStore.formatAudioDuration(totalDuration));
        item.put("audioVoiceLabel", getString(R.string.comment_audio_voice_note));
        item.put("audioPlayLabel", getString(R.string.comment_audio_play));
        item.put("audioStopLabel", getString(R.string.comment_audio_stop_playback));
    }

    private String buildRssCommentsJson() {
        JSONArray array = new JSONArray();
        for (DocumentComment comment : rssComments) {
            if (comment == null || comment.quote == null || comment.quote.isEmpty()) continue;
            try {
                JSONObject item = new JSONObject();
                item.put("id", comment.id);
                item.put("quote", comment.quote);
                item.put("comment", comment.comment == null ? "" : comment.comment);
                item.put("occurrence", comment.occurrence);
                item.put("anchorBefore", comment.anchorBefore == null ? "" : comment.anchorBefore);
                item.put("anchorAfter", comment.anchorAfter == null ? "" : comment.anchorAfter);
                item.put("anchorRatio", comment.anchorRatio);
                item.put("date", CommentStore.formatTimestamp(this,
                        comment.createdAt > 0 ? comment.createdAt : comment.updatedAt));
                item.put("bookmark", getString(R.string.comment_bookmark));
                item.put("editLabel", getString(R.string.edit));
                putRssCommentAudioJson(item, comment);
                array.put(item);
            } catch (Exception ignored) {
                // Skip malformed comment entry.
            }
        }
        return array.toString();
    }

    private void refreshRssPreviewComments() {
        if (webView == null || !rssPreviewReady
                || webView.getVisibility() != View.VISIBLE) {
            return;
        }
        String json = buildRssCommentsJson();
        String quoted = JSONObject.quote(json);
        String apply = "window.__appApplyComments && window.__appApplyComments("
                + quoted + ");";
        if (pendingRssCommentId > 0) {
            long commentId = pendingRssCommentId;
            pendingRssCommentId = -1;
            apply += "window.__appOpenComment && window.__appOpenComment("
                    + commentId + ");";
            AppLog.log("RSS", "footnote open web id=" + commentId
                    + " entry=" + entryId);
        }
        try {
            if (!rssCommentsScriptReady) {
                String script = loadRssCommentsScript();
                if (script == null || script.isEmpty()) return;
                rssCommentsScriptReady = true;
                webView.evaluateJavascript(script + "\n;(function(){" + apply + "})()", null);
            } else {
                webView.evaluateJavascript(apply, null);
            }
        } catch (Exception ignored) {
            // The page may already be gone.
        }
    }

    private void applyFallbackRssComments() {
        if (textView == null) return;
        CharSequence raw = textView.getText();
        if (raw == null) return;
        String plain = raw.toString();
        SpannableStringBuilder spannable = new SpannableStringBuilder(plain);
        final int normalColor = color(R.color.text_primary);
        for (final DocumentComment comment : rssComments) {
            if (comment == null || comment.quote == null || comment.quote.isEmpty()) continue;
            int start = ReloadPositionCodec.findSelectionStartOffset(plain, comment.quote,
                    comment.occurrence, comment.anchorRatio);
            if (start < 0) continue;
            int end = Math.min(plain.length(), start + comment.quote.length());
            if (start >= end) continue;
            spannable.setSpan(new BackgroundColorSpan(0x55FFD54F), start, end,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            spannable.setSpan(new ClickableSpan() {
                @Override
                public void onClick(View widget) {
                    showRssCommentEditor(rssComments.indexOf(comment), comment);
                }

                @Override
                public void updateDrawState(TextPaint ds) {
                    ds.setColor(normalColor);
                    ds.setUnderlineText(false);
                }
            }, start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        textView.setText(spannable);
        textView.setMovementMethod(LinkMovementMethod.getInstance());
    }

    private void applyRssCommentOverlays() {
        if (destroyed || imagePreviewWebView != null) return;
        if (webView != null && webView.getVisibility() == View.VISIBLE) {
            refreshRssPreviewComments();
        } else {
            applyFallbackRssComments();
        }
    }

    private DocumentComment findRssComment(long id) {
        for (DocumentComment comment : rssComments) {
            if (comment != null && comment.id == id) return comment;
        }
        return null;
    }

    private void showRssCommentEditor(int index, final DocumentComment comment) {
        if (destroyed || comment == null) return;
        if (index < 0) index = rssComments.indexOf(comment);
        if (index < 0) return;
        new CommentEditorDialog(this, this).show(index, comment.start, comment.end,
                comment.quote, comment.occurrence, comment.comment,
                comment.anchorPage, comment.anchorX, comment.anchorY);
    }

    private void maybeRestoreRssCommentEditor() {
        PendingCommentEditor state = pendingCommentEditorRestore;
        if (state == null) return;
        if (state.editIndex >= 0 && state.editIndex < rssComments.size()) {
            DocumentComment comment = rssComments.get(state.editIndex);
            if (comment != null) {
                showRssCommentEditor(state.editIndex, comment);
                return;
            }
        }
        pendingCommentEditorRestore = null;
    }

    private void notifyRssAudioPlaybackState(long audioId, boolean playing) {
        if (webView == null || webView.getVisibility() != View.VISIBLE) return;
        try {
            webView.evaluateJavascript(
                    "window.__appAudioState && window.__appAudioState(" + audioId + ","
                            + (playing ? "true" : "false") + ")", null);
        } catch (Exception ignored) {
            // The page may already be gone.
        }
    }

    private void deleteRssCommentAt(int index) {
        if (index < 0 || index >= rssComments.size()) return;
        DocumentComment removed = rssComments.remove(index);
        if (removed != null) {
            if (removed.audios != null) {
                for (CommentAudio audio : removed.audios) {
                    if (audio != null && audioPlayer.isCurrent(audio.path)) {
                        audioPlayer.stop();
                        break;
                    }
                }
            }
            CommentStore.deleteComment(this, removed.id);
            AppLog.log("RSS", "footnote deleted id=" + removed.id + " entry=" + entryId);
        }
        applyRssCommentOverlays();
    }

    @Override
    public int hostDp(int value) {
        return dp(value);
    }

    @Override
    public int hostColor(int res) {
        return color(res);
    }

    @Override
    public boolean hostDestroyed() {
        return destroyed;
    }

    @Override
    public int hostImeBottomInset() {
        return 0;
    }

    @Override
    public void hostCancelPendingToolbarTapToggle() {
    }

    @Override
    public CommentAudioPlayer hostAudioPlayer() {
        return audioPlayer;
    }

    @Override
    public CommentAudioRecorder hostAudioRecorder() {
        return audioRecorder;
    }

    @Override
    public void hostSetAudioRecorder(CommentAudioRecorder recorder) {
        audioRecorder = recorder;
    }

    @Override
    public SyntaxHighlighter.Palette hostPalette() {
        return rssPalette;
    }

    @Override
    public List<DocumentComment> hostComments() {
        return rssComments;
    }

    @Override
    public DocumentComment hostFindCommentById(long id) {
        return findRssComment(id);
    }

    @Override
    public PendingCommentEditor hostPendingCommentEditorRestore() {
        return pendingCommentEditorRestore;
    }

    @Override
    public void hostSetPendingCommentEditorRestore(PendingCommentEditor state) {
        pendingCommentEditorRestore = state;
    }

    @Override
    public PendingCommentEditor hostActiveCommentEditor() {
        return activeCommentEditor;
    }

    @Override
    public void hostSetActiveCommentEditor(PendingCommentEditor state) {
        activeCommentEditor = state;
    }

    @Override
    public String hostCommentKey() {
        return rssCommentKey();
    }

    @Override
    public String hostCommentDisplayName() {
        return rssCommentName();
    }

    @Override
    public void hostUpdateCommentOverlays() {
        applyRssCommentOverlays();
    }

    @Override
    public void hostDeleteCommentAt(int index) {
        deleteRssCommentAt(index);
    }

    @Override
    public int hostCommentAudioListLimit(View content, View handle, View header,
                                        int headerTopMargin, int inputMinHeight,
                                        int preferredMax) {
        if (content == null || content.getHeight() <= 0) return preferredMax;
        int fixed = content.getPaddingTop() + content.getPaddingBottom()
                + handle.getHeight() + header.getHeight() + headerTopMargin
                + inputMinHeight;
        int available = content.getHeight() - fixed;
        return Math.max(0, Math.min(preferredMax, available));
    }

    @Override
    public void hostVibrateAudioButton() {
        try {
            android.os.Vibrator vibrator;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                android.os.VibratorManager manager =
                        (android.os.VibratorManager) getSystemService(
                                VIBRATOR_MANAGER_SERVICE);
                vibrator = manager != null ? manager.getDefaultVibrator() : null;
            } else {
                //noinspection deprecation
                vibrator = (android.os.Vibrator) getSystemService(VIBRATOR_SERVICE);
            }
            if (vibrator == null || !vibrator.hasVibrator()) return;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator.vibrate(android.os.VibrationEffect.createOneShot(
                        40L, android.os.VibrationEffect.DEFAULT_AMPLITUDE));
            } else {
                //noinspection deprecation
                vibrator.vibrate(40L);
            }
        } catch (Throwable ignored) {
            // Vibration is best effort and may be unavailable on this device.
        }
    }

    @Override
    public void hostUpdateAnchorContext(DocumentComment comment, int start, int end) {
        if (comment == null || textView == null || webView == null
                || webView.getVisibility() == View.VISIBLE) {
            return;
        }
        CharSequence content = textView.getText();
        if (content == null || start < 0 || end < start || end > content.length()) return;
        String source = content.toString();
        if (comment.quote == null || !source.regionMatches(start, comment.quote, 0,
                Math.min(comment.quote.length(), end - start))) {
            return;
        }
        updateRssCommentAnchor(comment, source, start, end);
    }

    @Override
    public int hostRecordAudioPermissionCode() {
        return REQUEST_RECORD_AUDIO;
    }

    private final class RssCommentsBridge {
        @JavascriptInterface
        public void logEvent(String name, String detail) {
            AppLog.log("RSSJS/" + (name == null || name.isEmpty() ? "event" : name),
                    detail == null ? "" : detail);
        }

        @JavascriptInterface
        public void edit(final String idText) {
            runOnUiThread(() -> {
                if (destroyed) return;
                try {
                    DocumentComment comment = findRssComment(Long.parseLong(idText));
                    if (comment != null) {
                        showRssCommentEditor(rssComments.indexOf(comment), comment);
                    }
                } catch (Exception ignored) {
                    // Invalid comment id from the page.
                }
            });
        }

        @JavascriptInterface
        public void deleteComment(final String idText) {
            runOnUiThread(() -> {
                if (destroyed) return;
                try {
                    DocumentComment comment = findRssComment(Long.parseLong(idText));
                    if (comment != null) {
                        deleteRssCommentAt(rssComments.indexOf(comment));
                    }
                } catch (Exception ignored) {
                    // Invalid comment id from the page.
                }
            });
        }

        @JavascriptInterface
        public void stopAudio() {
            runOnUiThread(() -> {
                if (!destroyed) audioPlayer.stop();
            });
        }

        @JavascriptInterface
        public void playAudio(String idText) {
            runOnUiThread(() -> {
                if (destroyed) return;
                try {
                    long audioId = Long.parseLong(idText);
                    CommentAudio target = null;
                    for (DocumentComment comment : rssComments) {
                        if (comment == null || comment.audios == null) continue;
                        for (CommentAudio audio : comment.audios) {
                            if (audio != null && audio.id == audioId
                                    && audio.path != null
                                    && new File(audio.path).isFile()) {
                                target = audio;
                                break;
                            }
                        }
                        if (target != null) break;
                    }
                    if (target == null) return;
                    final String path = target.path;
                    final long id = target.id;
                    audioPlayer.toggle(path, () -> notifyRssAudioPlaybackState(
                            id, audioPlayer.isPlaying(path)));
                } catch (Exception ignored) {
                    // Invalid audio id from the page.
                }
            });
        }
    }

    private boolean handleArticleLink(String url) {
        if (url == null || url.trim().isEmpty()) return true;
        String value = url.trim();
        String lower = value.toLowerCase(java.util.Locale.US);
        if (lower.startsWith("http://") || lower.startsWith("https://")) {
            openInternalBrowser(value);
            return true;
        }
        if (lower.startsWith("mailto:") || lower.startsWith("tel:")) {
            try {
                Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(value));
                startActivity(intent);
                AppLog.log("RSS", "article link opened externally url=" + value);
            } catch (Exception failure) {
                AppLog.log("RSS", "article link open failed url=" + value
                        + " error=" + failure);
                PillNotifications.makeText(this, R.string.rss_link_open_failed,
                        PillNotifications.LENGTH_SHORT).show();
            }
            return true;
        }
        if (lower.startsWith("file://")) {
            File articleDir = RssStore.articleDir(this, entryId);
            if (value.contains(articleDir.getAbsolutePath())) {
                AppLog.log("RSS", "article local link allowed url=" + value);
                return false;
            }
            return true;
        }
        if (lower.startsWith("javascript:") || lower.startsWith("data:")
                || lower.startsWith("about:")) {
            return true;
        }
        return true;
    }

    @Override
    public void onConfigurationChanged(android.content.res.Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        handleRssWindowResize();
    }

    @Override
    public void onMultiWindowModeChanged(boolean isInMultiWindowMode,
                                         android.content.res.Configuration newConfig) {
        super.onMultiWindowModeChanged(isInMultiWindowMode, newConfig);
        handleRssWindowResize();
    }

    private void handleRssWindowResize() {
        if (destroyed) return;
        applyRssFontSettings();
        updateContentHeaderInsets();
        if (contentFrame != null) contentFrame.requestLayout();
        if (contentScroll != null) contentScroll.requestLayout();
        if (webView != null) webView.requestLayout();
    }

    @Override
    protected void onResume() {
        super.onResume();
        PillNotifications.registerActionPillUpdater(this, this::updateActionPillForNotification);
    }

    @Override
    protected void onPause() {
        PillNotifications.unregisterActionPillUpdater(this);
        audioPlayer.stop();
        saveRssReadingPosition();
        super.onPause();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        String commentEditorJson = PendingCommentEditorCodec.toJson(activeCommentEditor);
        if (commentEditorJson != null) {
            outState.putString("comment_editor_state", commentEditorJson);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions,
                                           int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQUEST_RECORD_AUDIO) return;
        boolean granted = grantResults != null && grantResults.length > 0
                && grantResults[0] == PackageManager.PERMISSION_GRANTED;
        if (!granted) {
            PillNotifications.makeText(this, R.string.comment_audio_permission_denied,
                    PillNotifications.LENGTH_LONG).show();
        }
    }

    private void updateActionPillForNotification() {
        if (pillView == null) return;
        boolean active = PillNotifications.isNotificationVisible();
        boolean owned = PillNotifications.isPillOwnedByNotification(pillView);
        if (active && !owned) {
            pillView.animate().cancel();
            pillView.setVisibility(View.INVISIBLE);
        } else if (!active) {
            applyEntryPillTranslation();
            PillNotifications.showActionPillSmoothly(pillView);
            if (entry != null) updateNavigation();
        }
    }

    private int headerHeightPx() {
        if (headerOverlay != null) {
            int height = headerOverlay.getHeight();
            if (height > 0) {
                headerFullHeight = height;
                return height;
            }
        }
        if (headerFullHeight > 0) return headerFullHeight;
        headerFullHeight = dp(57);
        return headerFullHeight;
    }

    private void updateContentHeaderInsets() {
        int top = headerHeightPx();
        setTopMargin(loadingLabel, top + dp(8));
        if (textContainer != null) {
            int horizontal = pageMarginDp > 0 ? dp(pageMarginDp) : dp(16);
            textContainer.setPadding(horizontal, top + dp(14), horizontal, dp(96));
        }
        if (contentFrame != null) {
            contentFrame.setIndicatorTopInset(top);
        }
    }

    private static void setTopMargin(View view, int margin) {
        if (view == null) return;
        ViewGroup.LayoutParams params = view.getLayoutParams();
        if (!(params instanceof ViewGroup.MarginLayoutParams)) return;
        ViewGroup.MarginLayoutParams margins = (ViewGroup.MarginLayoutParams) params;
        if (margins.topMargin == margin) return;
        margins.topMargin = margin;
        view.setLayoutParams(margins);
    }

    private void handleEntryScroll(int scrollY) {
        if (destroyed) return;
        int full = headerHeightPx();
        if (full <= 0) return;
        if (lastEntryScrollY < 0) {
            lastEntryScrollY = scrollY;
            return;
        }
        int delta = scrollY - lastEntryScrollY;
        lastEntryScrollY = scrollY;
        if (delta == 0) return;
        int next;
        if (scrollY <= dp(2)) {
            next = 0;
        } else {
            next = headerCollapseOffset + delta;
        }
        next = Math.max(0, Math.min(full, next));
        if (next == headerCollapseOffset) return;
        headerCollapseOffset = next;
        applyEntryHeaderCollapse();
    }

    private void applyEntryHeaderCollapse() {
        if (headerOverlay != null) {
            headerOverlay.setTranslationY(-headerCollapseOffset);
        }
        applyEntryPillTranslation();
    }

    private void applyEntryPillTranslation() {
        if (pillView == null) return;
        if (PillNotifications.isNotificationVisible()
                || PillNotifications.isPillOwnedByNotification(pillView)) {
            return;
        }
        float progress = headerFullHeight > 0
                ? Math.min(1f, headerCollapseOffset / (float) headerFullHeight) : 0f;
        int hiddenDistance = Math.max(pillView.getHeight(), dp(60)) + dp(34);
        pillView.setTranslationY(hiddenDistance * progress);
    }

    private void resetEntryScrollState() {
        lastEntryScrollY = -1;
        headerCollapseOffset = 0;
        if (headerOverlay != null) headerOverlay.setTranslationY(0f);
        applyEntryPillTranslation();
    }

    private void applyPendingRssRestoreIfNeeded() {
        if (pendingRssCommentId > 0) return;
        ReloadPosition saved = pendingRssRestore;
        if (saved == null || saved.fallback == null || destroyed) return;
        if (webView != null && webView.getVisibility() == View.VISIBLE) {
            if (!rssPreviewReady) return;
            pendingRssRestore = null;
            applyRssWebReadingPosition(saved);
        } else if (contentScroll != null
                && contentScroll.getVisibility() == View.VISIBLE) {
            if (saved.fallback.mode == 1 && loading) return;
            pendingRssRestore = null;
            applyRssTextReadingPosition(saved);
        }
    }

    private void applyRssWebReadingPosition(final ReloadPosition saved) {
        if (webView == null || saved == null || saved.fallback == null) return;
        final int generation = ++rssRestoreGeneration;
        final String script = saved.webAnchorJson != null && !saved.webAnchorJson.isEmpty()
                ? ReloadAnchorScripts.apply(saved.webAnchorJson) : null;
        final Runnable apply = () -> {
            if (destroyed || generation != rssRestoreGeneration) return;
            if (webView == null || webView.getVisibility() != View.VISIBLE) return;
            if (webView.isUserScrollActive()) return;
            try {
                if (script != null) webView.evaluateJavascript(script, null);
                else webView.scrollTo(saved.fallback.x, saved.fallback.y);
            } catch (Exception ignored) {
                // The page may already be gone.
            }
        };
        long[] delays = {0L, 120L, 350L, 700L, 1200L};
        for (long delay : delays) {
            if (delay == 0L) webView.post(apply);
            else webView.postDelayed(apply, delay);
        }
        AppLog.log("RSS", "reading position restore scheduled entry=" + entryId
                + " webY=" + saved.fallback.y
                + " anchor=" + (script != null));
    }

    private void applyRssTextReadingPosition(final ReloadPosition saved) {
        if (contentScroll == null || textView == null || saved == null
                || saved.fallback == null) {
            return;
        }
        final int[] attempts = {0};
        final Runnable[] apply = new Runnable[1];
        apply[0] = () -> {
            if (destroyed || contentScroll != null
                    && contentScroll.getVisibility() != View.VISIBLE) {
                return;
            }
            Layout layout = textView.getLayout();
            if (layout == null && attempts[0]++ < 20) {
                textView.postDelayed(apply[0], 50L);
                return;
            }
            int targetY = saved.fallback.y;
            if (layout != null && saved.textSnippet != null
                    && !saved.textSnippet.isEmpty()) {
                CharSequence content = textView.getText();
                if (content != null) {
                    int offset = ReloadPositionCodec.findReloadTextMatch(
                            content.toString(), saved.textSnippet,
                            saved.oldTextOffset, saved.oldTextLength);
                    if (offset >= 0) {
                        int safeOffset = Math.max(0, Math.min(offset,
                                Math.max(0, content.length() - 1)));
                        int line = layout.getLineForOffset(safeOffset);
                        int textTop = (textContainer != null ? textContainer.getTop() : 0)
                                + textView.getTop();
                        targetY = textTop + layout.getLineTop(line) + saved.lineDelta;
                    }
                }
            }
            int maxY = textContainer == null ? Integer.MAX_VALUE
                    : Math.max(0, textContainer.getHeight() - contentScroll.getHeight());
            targetY = Math.max(0, Math.min(maxY, targetY));
            contentScroll.scrollTo(saved.fallback.x, targetY);
            AppLog.log("RSS", "reading position restored text entry=" + entryId
                    + " y=" + targetY + " saved=" + saved.fallback.y);
        };
        contentScroll.post(apply[0]);
        contentScroll.postDelayed(apply[0], 150L);
        contentScroll.postDelayed(apply[0], 400L);
    }

    private void saveRssReadingPosition() {
        if (entry == null || destroyed || entryId <= 0 || loading) return;
        if (webView != null && webView.getVisibility() == View.VISIBLE) {
            if (!rssPreviewReady) return;
            final int x = webView.getScrollX();
            final int y = webView.getScrollY();
            final ReloadPosition base = new ReloadPosition(
                    new ScrollState(1, x, y), null, 0, 0, 0, null);
            String data = ReloadPositionCodec.serialize(base);
            if (data != null) CommentStore.saveDocumentPosition(this, rssCommentKey(), data);
            try {
                webView.evaluateJavascript(ReloadAnchorScripts.CAPTURE, value -> {
                    if (destroyed) return;
                    String anchor = DocumentSupport.decodeEvaluateString(value);
                    if (anchor == null || anchor.isEmpty()) return;
                    String enriched = ReloadPositionCodec.serialize(base.withWebAnchor(anchor));
                    if (enriched != null) {
                        CommentStore.saveDocumentPosition(getApplicationContext(),
                                rssCommentKey(), enriched);
                    }
                });
            } catch (Exception ignored) {
                // Keep the basic scroll offset if the page is unavailable.
            }
            AppLog.log("RSS", "reading position saved entry=" + entryId
                    + " mode=web y=" + y);
            return;
        }
        if (contentScroll == null || contentScroll.getVisibility() != View.VISIBLE) return;
        int x = contentScroll.getScrollX();
        int y = contentScroll.getScrollY();
        String snippet = null;
        int oldOffset = 0;
        int oldLength = 0;
        int lineDelta = 0;
        if (textView != null) {
            Layout layout = textView.getLayout();
            CharSequence content = textView.getText();
            if (layout != null && content != null && content.length() > 0) {
                int textTop = (textContainer != null ? textContainer.getTop() : 0)
                        + textView.getTop();
                int layoutY = y - textTop;
                int layoutHeight = Math.max(1, layout.getHeight());
                int line = layout.getLineForVertical(
                        Math.max(0, Math.min(layoutHeight - 1, layoutY)));
                int lineCount = layout.getLineCount();
                for (int candidate = line;
                     candidate < Math.min(lineCount, line + 6); candidate++) {
                    int start = layout.getLineStart(candidate);
                    int end = layout.getLineEnd(candidate);
                    if (end <= start) continue;
                    String raw = content.subSequence(start, end).toString();
                    int lead = 0;
                    while (lead < raw.length() && Character.isWhitespace(raw.charAt(lead))) {
                        lead++;
                    }
                    String trimmed = raw.trim();
                    if (trimmed.length() < 2) continue;
                    if (trimmed.length() > 240) trimmed = trimmed.substring(0, 240);
                    snippet = trimmed;
                    oldOffset = start + lead;
                    oldLength = content.length();
                    lineDelta = layoutY - layout.getLineTop(candidate);
                    break;
                }
            }
        }
        ReloadPosition position = new ReloadPosition(
                new ScrollState(0, x, y), snippet, oldOffset, oldLength, lineDelta, null);
        String data = ReloadPositionCodec.serialize(position);
        if (data != null) CommentStore.saveDocumentPosition(this, rssCommentKey(), data);
        AppLog.log("RSS", "reading position saved entry=" + entryId
                + " mode=text y=" + y + " snippetLen="
                + (snippet == null ? 0 : snippet.length()));
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        rssRestoreGeneration++;
        pendingRssRestore = null;
        audioPlayer.release();
        if (audioRecorder != null) {
            audioRecorder.cancel();
            audioRecorder = null;
        }
        closeImagePreview();
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (imagePreviewWebView != null) {
            closeImagePreview();
            return;
        }
        super.onBackPressed();
    }

    public final class ArticleImageBridge {
        @android.webkit.JavascriptInterface
        public void openImage(String src, String title) {
            runOnUiThread(() -> openArticleImage(src, title));
        }

        @android.webkit.JavascriptInterface
        public void openLink(String href) {
            runOnUiThread(() -> openInternalBrowser(href));
        }
    }

    private void shareEntryLink(String title, String link) {
        String text;
        if (!title.isEmpty() && !link.isEmpty()) {
            text = title + "\n" + link;
        } else if (!link.isEmpty()) {
            text = link;
        } else {
            text = title;
        }
        if (text.isEmpty()) {
            PillNotifications.makeText(this, R.string.share_failed, PillNotifications.LENGTH_SHORT).show();
            return;
        }
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("text/plain");
        if (!title.isEmpty()) send.putExtra(Intent.EXTRA_SUBJECT, title);
        send.putExtra(Intent.EXTRA_TEXT, text);
        try {
            startActivity(Intent.createChooser(send, getString(R.string.menu_share)));
            AppLog.log("RSS", "entry share id=" + entryId + " link=" + link);
        } catch (Exception failure) {
            AppLog.log("RSS", "entry share failed id=" + entryId
                    + " error=" + failure);
            PillNotifications.makeText(this, R.string.share_failed, PillNotifications.LENGTH_SHORT).show();
        }
    }

    private void openInternalBrowser(String href) {
        if (href == null) return;
        String value = href.trim();
        String lower = value.toLowerCase(java.util.Locale.US);
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
            AppLog.log("RSS", "internal browser ignored url=" + value);
            return;
        }
        try {
            Intent intent = new Intent(this, BrowserActivity.class);
            intent.putExtra(BrowserActivity.EXTRA_URL, value);
            startActivity(intent);
            AppLog.log("RSS", "internal browser launch url=" + value);
        } catch (Exception failure) {
            AppLog.log("RSS", "internal browser launch failed url=" + value
                    + " error=" + failure);
            PillNotifications.makeText(this, R.string.rss_link_open_failed,
                    PillNotifications.LENGTH_SHORT).show();
        }
    }

    private void openArticleImage(String src, String title) {
        if (src == null || src.trim().isEmpty()) return;
        String value = src.trim();
        if (value.startsWith("file://")) {
            Uri uri = Uri.parse(value);
            String path = uri.getPath();
            if (path == null) {
                AppLog.log("RSS", "article image preview rejected reason=no-path src=" + value);
                return;
            }
            File file = new File(path);
            try {
                String dirPath = RssStore.articleDir(this, entryId).getCanonicalPath();
                String filePath = file.getCanonicalPath();
                if (!filePath.startsWith(dirPath + File.separator) || !file.isFile()) {
                    AppLog.log("RSS", "article image preview rejected reason=outside src=" + value);
                    return;
                }
                String safeTitle = title == null ? "" : title.trim();
                AppLog.log("RSS", "article image preview open file=" + filePath
                        + " title=" + safeTitle);
                showImagePreviewOverlay(value, safeTitle);
            } catch (Exception failure) {
                AppLog.log("RSS", "article image preview open failed src=" + value
                        + " error=" + failure);
            }
            return;
        }
        if (!value.contains("/") && !value.contains(":")) {
            File file = new File(RssStore.articleDir(this, entryId), value);
            if (file.isFile()) {
                String safeTitle = title == null ? "" : title.trim();
                AppLog.log("RSS", "article image preview open relative=" + value);
                showImagePreviewOverlay(Uri.fromFile(file).toString(), safeTitle);
            }
            return;
        }
        AppLog.log("RSS", "article image preview rejected reason=unsupported src="
                + value.substring(0, Math.min(value.length(), 120)));
    }

    private void showImagePreviewOverlay(String src, String title) {
        if (destroyed || contentFrame == null) return;
        closeImagePreview();
        contentFrame.setPullEnabled(false);
        WebView view = new WebView(this);
        view.setBackgroundColor(color(R.color.viewer_background));
        WebSettings settings = view.getSettings();
        settings.setJavaScriptEnabled(false);
        settings.setAllowFileAccess(true);
        settings.setAllowContentAccess(false);
        try {
            settings.setAllowFileAccessFromFileURLs(true);
            settings.setAllowUniversalAccessFromFileURLs(false);
        } catch (Throwable ignored) {
            // Best effort for local article images.
        }
        settings.setBlockNetworkLoads(true);
        settings.setBlockNetworkImage(false);
        settings.setLoadsImagesAutomatically(true);
        settings.setSupportZoom(true);
        settings.setBuiltInZoomControls(true);
        settings.setDisplayZoomControls(false);
        settings.setUseWideViewPort(true);
        settings.setLoadWithOverviewMode(false);
        settings.setMediaPlaybackRequiresUserGesture(true);
        settings.setCacheMode(WebSettings.LOAD_DEFAULT);
        view.setVerticalScrollBarEnabled(false);
        view.setHorizontalScrollBarEnabled(false);
        view.setOverScrollMode(android.view.View.OVER_SCROLL_NEVER);
        view.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView webView, String url) {
                return true;
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView webView,
                                                    WebResourceRequest request) {
                return true;
            }
        });
        imagePreviewWebView = view;
        imagePreviewTitle = title;
        contentFrame.addView(view, new android.widget.FrameLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.MATCH_PARENT));
        view.bringToFront();
        view.loadDataWithBaseURL("file:///android_asset/",
                PreviewHtml.imageSrc(src.trim(), title == null ? "" : title,
                        ThemeUtil.isNight(this)),
                "text/html", "UTF-8", null);
    }

    private void closeImagePreview() {
        if (imagePreviewWebView == null) return;
        WebView view = imagePreviewWebView;
        imagePreviewWebView = null;
        imagePreviewTitle = null;
        view.stopLoading();
        if (view.getParent() instanceof android.view.ViewGroup) {
            ((android.view.ViewGroup) view.getParent()).removeView(view);
        }
        view.destroy();
        if (contentFrame != null) contentFrame.setPullEnabled(true);
        AppLog.log("RSS", "article image preview closed id=" + entryId);
    }

    private void showEntryContent() {
        if (entry == null) return;
        resetEntryScrollState();
        File htmlFile = RssStore.articleHtmlFile(this, entryId);
        if (htmlFile.isFile()) {
            try (FileInputStream in = new FileInputStream(htmlFile)) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                int read;
                while ((read = in.read(buffer)) != -1) out.write(buffer, 0, read);
                String html = new String(out.toByteArray(), StandardCharsets.UTF_8);
                if (ThemeUtil.isNight(this)) {
                    html = html.replaceFirst("(?i)<html>", "<html data-theme=\"dark\">");
                }
                html = injectMathSupport(html);
                contentScroll.setVisibility(android.view.View.GONE);
                webView.setVisibility(android.view.View.VISIBLE);
                rssPreviewReady = false;
                rssCommentsScriptReady = false;
                AppLog.log("RSS", "article html loaded id=" + entryId
                        + " chars=" + html.length());
                webView.getSettings().setTextZoom(rssTextZoom());
                webView.loadDataWithBaseURL(Uri.fromFile(htmlFile).toString(),
                        html, "text/html", "UTF-8", null);
                return;
            } catch (Exception failure) {
                AppLog.log("RSS", "article html load failed id=" + entryId
                        + " error=" + failure);
            }
        }
        webView.setVisibility(android.view.View.GONE);
        contentScroll.setVisibility(android.view.View.VISIBLE);
        String text = firstNonEmpty(entry.extractedText, entry.content, entry.summary);
        AppLog.log("RSS", "entry fallback text shown id=" + entryId
                + " chars=" + (text == null ? 0 : text.length()));
        textView.setText(text == null || text.trim().isEmpty()
                ? getString(R.string.rss_no_text) : text.trim());
        applyFallbackFontSettings();
        applyFallbackRssComments();
        if (pendingRssCommentId > 0) {
            pendingRssRestore = null;
            openPendingRssCommentFallback();
        } else {
            applyPendingRssRestoreIfNeeded();
        }
    }

    private void openPendingRssCommentFallback() {
        final long id = pendingRssCommentId;
        if (id <= 0 || textView == null || contentScroll == null) return;
        final DocumentComment target = findRssComment(id);
        if (target == null) {
            AppLog.log("RSS", "footnote open text missing id=" + id);
            return;
        }
        CharSequence content = textView.getText();
        String plain = content == null ? "" : content.toString();
        int start = ReloadPositionCodec.findSelectionStartOffset(plain, target.quote,
                target.occurrence, target.anchorRatio);
        if (start < 0) start = Math.max(0, Math.min(target.start, plain.length()));
        final int offset = start;
        AppLog.log("RSS", "footnote open text id=" + id + " offset=" + offset
                + " quoteLen=" + (target.quote == null ? 0 : target.quote.length()));
        final int[] attempts = {0};
        final Runnable[] apply = new Runnable[1];
        apply[0] = () -> {
            if (destroyed || contentScroll == null
                    || contentScroll.getVisibility() != View.VISIBLE) return;
            Layout layout = textView.getLayout();
            if (layout == null && attempts[0]++ < 25) {
                textView.postDelayed(apply[0], 40L);
                return;
            }
            if (layout == null) return;
            int safeOffset = Math.max(0, Math.min(offset,
                    Math.max(0, textView.length() - 1)));
            int line = layout.getLineForOffset(safeOffset);
            int textTop = (textContainer != null ? textContainer.getTop() : 0)
                    + textView.getTop();
            int lineTop = textTop + layout.getLineTop(line);
            int lineBottom = textTop + layout.getLineBottom(line);
            int viewport = contentScroll.getHeight();
            int targetY = lineTop - Math.max(dp(64),
                    (viewport - (lineBottom - lineTop)) / 2);
            int maxY = textContainer == null ? Integer.MAX_VALUE
                    : Math.max(0, textContainer.getHeight() - viewport);
            targetY = Math.max(0, Math.min(maxY, targetY));
            contentScroll.scrollTo(0, targetY);
            AppLog.log("RSS", "footnote scroll text id=" + id
                    + " line=" + line + " y=" + targetY);
        };
        contentScroll.post(apply[0]);
        contentScroll.postDelayed(apply[0], 150L);
        contentScroll.postDelayed(apply[0], 400L);
        contentScroll.postDelayed(apply[0], 800L);
    }

    private String injectMathSupport(String html) {
        String fontStyle = "<style id=\"rss-reading-style\">"
                + buildReadingFontCss() + "</style>";
        String summaryStyle = "<style id=\"rss-summary-style\">"
                + buildRssSummaryCss() + "</style>";
        String style = fontStyle + summaryStyle
                + "<link rel=\"stylesheet\" href=\"file:///android_asset/katex/katex.min.css\">";
        String imageScript = "<script>(function(){"
                + "function findImg(node){while(node&&node.nodeType===1){"
                + "if(node.tagName==='IMG')return node;node=node.parentElement;}return null;}"
                + "function findLink(node){while(node&&node.nodeType===1){"
                + "if(node.tagName==='A')return node;node=node.parentElement;}return null;}"
                + "document.addEventListener('click',function(event){"
                + "var img=findImg(event.target);if(!img)return;"
                + "var someLink=findLink(img);"
                + "var href=someLink?(someLink.href||someLink.getAttribute('href')||''):'';"
                + "if(href&&/^https?:\\/\\//i.test(href)){"
                + "event.preventDefault();event.stopPropagation();"
                + "try{if(window.ArticleImages&&ArticleImages.openLink){"
                + "ArticleImages.openLink(href);return;}}catch(error){}}"
                + "var src=img.currentSrc||img.src||img.getAttribute('src')||'';"
                + "if(!src)return;event.preventDefault();event.stopPropagation();"
                + "try{if(window.ArticleImages&&ArticleImages.openImage){"
                + "ArticleImages.openImage(src,img.getAttribute('alt')||'');}}"
                + "catch(error){}},true);})();</script>";
        String scripts = imageScript
                + "<script src=\"file:///android_asset/katex/katex.min.js\"></script>"
                + "<script src=\"file:///android_asset/rss_math.js\"></script>";
        String result = html;
        int headEnd = result.toLowerCase(java.util.Locale.US).indexOf("</head>");
        if (headEnd >= 0) {
            result = result.substring(0, headEnd) + style + result.substring(headEnd);
        } else {
            result = style + result;
        }
        int bodyEnd = result.toLowerCase(java.util.Locale.US).lastIndexOf("</body>");
        if (bodyEnd >= 0) {
            result = result.substring(0, bodyEnd) + scripts + result.substring(bodyEnd);
        } else {
            result = result + scripts;
        }
        return result;
    }

    private void setFullLoadingUi(boolean loadingUi) {
        AppLog.log("RSS", "entry loading ui id=" + entryId + " visible=" + loadingUi
                + " cached=" + RssStore.articleHtmlFile(this, entryId).isFile());
        if (loadingLabel != null) {
            loadingLabel.setVisibility(loadingUi
                    ? android.view.View.VISIBLE : android.view.View.GONE);
        }
        float alpha = loadingUi ? 0.35f : 1f;
        if (webView != null) webView.setAlpha(alpha);
        if (contentScroll != null) contentScroll.setAlpha(alpha);
    }

    private void markEntryAsRead() {
        if (entry == null || entry.read) return;
        RssStore.markEntryRead(this, entry.id);
        entry.read = true;
        entry.readAt = System.currentTimeMillis();
        updateMarkReadButton();
        AppLog.log("RSS", "entry marked read id=" + entryId);
        if (!navigateEntry(1)) {
            AppLog.log("RSS", "entry marked read no next id=" + entryId);
            finish();
        }
    }

    private void updateMarkReadButton() {
        if (markReadButton == null) return;
        boolean read = entry != null && entry.read;
        markReadButton.setEnabled(!read);
        markReadButton.setAlpha(read ? 0.35f : 1f);
        markReadButton.setContentDescription(getString(read
                ? R.string.rss_tab_read : R.string.rss_mark_read));
    }

    private void updateFavoriteButton() {
        if (entry == null || favoriteButton == null) return;
        favoriteButton.setImageResource(entry.saved
                ? R.drawable.ic_bookmark_filled : R.drawable.ic_bookmark_outline);
        favoriteButton.setContentDescription(getString(entry.saved
                ? R.string.rss_favorite_remove : R.string.rss_favorite_add));
        favoriteButton.setAlpha(entry.saved ? 1f : 0.75f);
    }

    private void toggleFavorite() {
        if (entry == null) return;
        entry.saved = !entry.saved;
        RssStore.setEntrySaved(this, entry.id, entry.saved);
        updateFavoriteButton();
        PillNotifications.makeText(this, entry.saved ? R.string.rss_favorite_added
                : R.string.rss_favorite_removed, PillNotifications.LENGTH_SHORT).show();
        AppLog.log("RSS", "favorite toggled id=" + entry.id + " saved=" + entry.saved);
        if (entry.saved) {
            maybeRecordRecentArticle();
            File htmlFile = RssStore.articleHtmlFile(this, entryId);
            if (!htmlFile.isFile() && !loading) loadArticleText();
        }
    }

    private void maybeRecordRecentArticle() {
        if (entry == null) return;
        boolean savedPage = RssStore.isSavedPageFeed(this, entry.feedId);
        if (!entry.saved && !savedPage) return;
        String title = entry.title == null ? "" : entry.title.trim();
        if (title.isEmpty()) title = entry.link == null ? "" : entry.link.trim();
        if (title.isEmpty()) title = getString(R.string.rss_entry_title);
        String folder = "";
        if (savedPage) {
            folder = RssStore.savedPageSite(entry.link);
        } else {
            RssStore.Feed feed = RssStore.getFeed(this, entry.feedId);
            if (feed != null) {
                String feedTitle = feed.title == null ? "" : feed.title.trim();
                if (!feedTitle.isEmpty()) folder = feedTitle;
                else folder = RssStore.savedPageSite(feed.url);
            }
        }
        if (folder.isEmpty()) folder = RssStore.savedPageSite(entry.link);
        RecentFiles.recordRssEntry(this, entry.id, title, folder, "rss:" + entry.id);
        AppLog.log("RSS", "recent article recorded id=" + entry.id
                + " savedPage=" + savedPage + " folder=" + folder);
    }

    private static boolean isValidCategory(String value) {
        return CATEGORY_FAVORITES.equals(value) || CATEGORY_NEW.equals(value)
                || CATEGORY_READ.equals(value);
    }

    private static String inferCategory(RssStore.Entry item) {
        if (item == null) return CATEGORY_NEW;
        if (item.saved) return CATEGORY_FAVORITES;
        if (item.read) return CATEGORY_READ;
        return CATEGORY_NEW;
    }

    private static boolean matchesCategory(RssStore.Entry item, String category) {
        if (item == null) return false;
        if (CATEGORY_FAVORITES.equals(category)) return item.saved;
        if (CATEGORY_READ.equals(category)) return !item.saved && item.read;
        return !item.saved && !item.read;
    }

    private int compareEntryOrder(RssStore.Entry left, RssStore.Entry right) {
        if (CATEGORY_FAVORITES.equals(entryCategory)) {
            return RssStore.compareFavoritesOrder(left, right);
        }
        if (CATEGORY_READ.equals(entryCategory)) {
            return RssStore.compareReadOrder(left, right);
        }
        return RssStore.compareNewOrder(left, right);
    }

    private List<RssStore.Entry> categoryEntries() {
        List<RssStore.Entry> result = new ArrayList<>();
        List<RssStore.Entry> all = RssStore.getEntries(this, entry.feedId);
        for (RssStore.Entry item : all) {
            if (matchesCategory(item, entryCategory)) result.add(item);
        }
        result.sort(this::compareEntryOrder);
        return result;
    }

    private RssStore.Entry findAdjacentEntry(int direction) {
        if (entry == null) return null;
        List<RssStore.Entry> scoped = categoryEntries();
        int index = -1;
        for (int i = 0; i < scoped.size(); i++) {
            if (scoped.get(i) != null && scoped.get(i).id == entry.id) {
                index = i;
                break;
            }
        }
        if (index >= 0) {
            int target = index + direction;
            return target >= 0 && target < scoped.size() ? scoped.get(target) : null;
        }
        if (direction > 0) {
            for (RssStore.Entry candidate : scoped) {
                if (compareEntryOrder(entry, candidate) < 0) return candidate;
            }
        } else {
            for (int i = scoped.size() - 1; i >= 0; i--) {
                RssStore.Entry candidate = scoped.get(i);
                if (compareEntryOrder(candidate, entry) < 0) return candidate;
            }
        }
        return null;
    }

    private void updateNavigation() {
        if (entry == null) return;
        boolean hasPrev = findAdjacentEntry(-1) != null;
        boolean hasNext = findAdjacentEntry(1) != null;
        prevButton.setEnabled(hasPrev);
        prevButton.setAlpha(hasPrev ? 1f : 0.3f);
        nextButton.setEnabled(hasNext);
        nextButton.setAlpha(hasNext ? 1f : 0.3f);
        boolean show = hasPrev || hasNext;
        prevButton.setVisibility(show ? android.view.View.VISIBLE : android.view.View.GONE);
        nextButton.setVisibility(show ? android.view.View.VISIBLE : android.view.View.GONE);
    }

    private boolean navigateEntry(int direction) {
        if (entry == null) return false;
        RssStore.Entry target = findAdjacentEntry(direction);
        if (target == null) return false;
        long targetId = target.id;
        AppLog.log("RSS", "entry navigate from=" + entry.id + " to=" + targetId
                + " direction=" + direction + " category=" + entryCategory);
        Intent intent = new Intent(this, RssEntryActivity.class);
        intent.putExtra(EXTRA_ENTRY_ID, targetId);
        intent.putExtra(EXTRA_CATEGORY, entryCategory);
        startActivity(intent);
        finish();
        return true;
    }

    private void requestArticleSummary() {
        if (entry == null || loadingSummary) return;
        final String text = firstNonEmpty(entry.extractedText, entry.content, entry.summary);
        if (text == null || text.trim().isEmpty()) {
            PillNotifications.makeText(this, R.string.rss_entry_summary_failed, PillNotifications.LENGTH_SHORT).show();
            return;
        }
        if (!QwenModel.isInstalled(this)) {
            showQwenDownloadDialog();
            return;
        }
        startArticleSummary();
    }

    private void showQwenDownloadDialog() {
        if (QwenModel.isDownloading()) {
            PillNotifications.makeText(this, getString(R.string.rss_qwen_downloading,
                    Math.max(0, QwenModel.getPercent())), PillNotifications.LENGTH_SHORT).show();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.rss_qwen_download_title)
                .setMessage(R.string.rss_qwen_download_message)
                .setPositiveButton(R.string.rss_qwen_download_action,
                        (dialog, which) -> downloadQwenModel())
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void downloadQwenModel() {
        summaryBox.setVisibility(android.view.View.VISIBLE);
        summaryShimmer.setVisibility(android.view.View.VISIBLE);
        summaryText.setVisibility(android.view.View.GONE);
        summaryShimmer.setText(getString(R.string.rss_qwen_downloading, 0));
        syncWebSummary();
        QwenModel.startDownload(this, new QwenModel.Listener() {
            @Override
            public void onProgress(int percent) {
                if (isFinishing() || isDestroyed()) return;
                summaryShimmer.setText(getString(R.string.rss_qwen_downloading, percent));
                syncWebSummary();
            }

            @Override
            public void onFinished(boolean success) {
                if (isFinishing() || isDestroyed()) return;
                if (success) {
                    PillNotifications.makeText(RssEntryActivity.this, R.string.rss_qwen_downloaded,
                            PillNotifications.LENGTH_SHORT).show();
                    startArticleSummary();
                } else {
                    summaryBox.setVisibility(android.view.View.GONE);
                    syncWebSummary();
                    PillNotifications.makeText(RssEntryActivity.this, R.string.rss_qwen_download_failed,
                            PillNotifications.LENGTH_LONG).show();
                }
            }
        });
    }

    private void startArticleSummary() {
        if (loadingSummary || entry == null) return;
        final String text = firstNonEmpty(entry.extractedText, entry.content, entry.summary);
        if (text == null || text.trim().isEmpty()) {
            PillNotifications.makeText(this, R.string.rss_entry_summary_failed, PillNotifications.LENGTH_SHORT).show();
            return;
        }
        loadingSummary = true;
        summaryBox.setVisibility(android.view.View.VISIBLE);
        summaryShimmer.setText(R.string.rss_summary_processing);
        summaryShimmer.setVisibility(android.view.View.VISIBLE);
        summaryText.setVisibility(android.view.View.GONE);
        syncWebSummary();
        summaryButton.setEnabled(false);
        summaryButton.setAlpha(0.4f);
        final long id = entry.id;
        final String title = entry.title == null ? "" : entry.title;
        AppExecutors.io().execute(() -> {
            String result = null;
            try {
                result = RssSummarizer.summarizeArticle(getApplicationContext(), title, text);
            } catch (Throwable failure) {
                AppLog.log("RSS", "entry summary failed id=" + id + " error=" + failure);
            }
            final String summary = result;
            runOnUiThread(() -> {
                if (destroyed) return;
                loadingSummary = false;
                summaryButton.setEnabled(true);
                summaryButton.setAlpha(1f);
                if (summary != null && !summary.trim().isEmpty()) {
                    summaryShimmer.setVisibility(android.view.View.GONE);
                    summaryText.setText(SimpleMarkdown.format(summary.trim()));
                    summaryText.setVisibility(android.view.View.VISIBLE);
                    summaryBox.setVisibility(android.view.View.VISIBLE);
                    syncWebSummary();
                    AppLog.log("RSS", "entry summary shown id=" + id);
                } else {
                    summaryBox.setVisibility(android.view.View.GONE);
                    syncWebSummary();
                    PillNotifications.makeText(RssEntryActivity.this,
                            R.string.rss_entry_summary_failed, PillNotifications.LENGTH_SHORT).show();
                }
            });
        });
    }

    private void reloadArticleContent() {
        if (entry == null) {
            contentFrame.setRefreshing(false);
            return;
        }
        if (loading) {
            contentFrame.setRefreshing(false);
            return;
        }
        AppLog.log("RSS", "entry pull reload start id=" + entryId);
        closeImagePreview();
        loadArticleText(true);
    }

    private void loadArticleText() {
        loadArticleText(false);
    }

    private void loadArticleText(boolean fromPull) {
        if (loading || entry == null) {
            if (fromPull) contentFrame.setRefreshing(false);
            return;
        }
        final String link = entry.link == null ? "" : entry.link.trim();
        if (link.isEmpty()) {
            if (fromPull) contentFrame.setRefreshing(false);
            PillNotifications.makeText(this, R.string.rss_load_text_failed, PillNotifications.LENGTH_SHORT).show();
            return;
        }
        loading = true;
        setFullLoadingUi(true);
        AppLog.log("RSS", "article auto load start id=" + entryId + " url=" + link
                + (fromPull ? " source=pull" : ""));
        if (entry.extractedText == null || entry.extractedText.trim().isEmpty()) {
            String fallback = firstNonEmpty(entry.content, entry.summary);
            if (fallback == null || fallback.trim().isEmpty()) {
                textView.setText(R.string.rss_loading_text);
            }
        }
        final long id = entry.id;
        AppExecutors.io().execute(() -> {
            RssTextExtractor.Article article = null;
            String error = null;
            try {
                article = RssTextExtractor.fetchArticle(link, getApplicationContext(), id);
                RssStore.saveExtractedText(getApplicationContext(), id, article.plainText);
            } catch (Exception failure) {
                error = failure.getMessage() == null ? failure.toString() : failure.getMessage();
                AppLog.log("RSS", "article extract failed id=" + id
                        + " url=" + link + " error=" + error);
            }
            final RssTextExtractor.Article result = article;
            final String failure = error;
            runOnUiThread(() -> {
                if (destroyed) return;
                loading = false;
                if (result != null) {
                    AppLog.log("RSS", "article load success id=" + entryId
                            + " chars=" + result.plainText.length());
                    entry.extractedText = result.plainText;
                    showEntryContent();
                    setFullLoadingUi(false);
                    contentFrame.setRefreshing(false);
                } else {
                    String message = getString(R.string.rss_load_text_failed);
                    if (failure != null && !failure.trim().isEmpty()) {
                        message += ": " + failure;
                    }
                    AppLog.log("RSS", "article load error id=" + entryId
                            + " message=" + message);
                    showEntryContent();
                    setFullLoadingUi(false);
                    contentFrame.setRefreshing(false);
                    PillNotifications.makeText(this, message, PillNotifications.LENGTH_LONG).show();
                }
            });
        });
    }

    private void loadFontSettings() {
        SharedPreferences prefs = getSharedPreferences(FONT_PREFS, MODE_PRIVATE);
        fontSize = clampFontSizeValue(prefs.getInt(KEY_FONT_SIZE, DEFAULT_FONT_SIZE));
        String family = prefs.getString(KEY_FONT_FAMILY, FONT_FAMILY_DEFAULT);
        if (!"sans".equals(family) && !"serif".equals(family)
                && !"monospace".equals(family)) {
            family = FONT_FAMILY_DEFAULT;
        }
        fontFamily = family;
        lineSpacingPercent = clampLineSpacingValue(
                prefs.getInt(KEY_LINE_SPACING, DEFAULT_LINE_SPACING));
        pageMarginDp = clampPageMarginValue(
                prefs.getInt(KEY_PAGE_MARGIN, DEFAULT_PAGE_MARGIN));
    }

    private void saveFontSettings() {
        SharedPreferences prefs = getSharedPreferences(FONT_PREFS, MODE_PRIVATE);
        prefs.edit()
                .putInt(KEY_FONT_SIZE, clampFontSizeValue(Math.round(fontSize)))
                .putString(KEY_FONT_FAMILY, fontFamily == null
                        ? FONT_FAMILY_DEFAULT : fontFamily)
                .putInt(KEY_LINE_SPACING, clampLineSpacingValue(lineSpacingPercent))
                .putInt(KEY_PAGE_MARGIN, clampPageMarginValue(pageMarginDp))
                .apply();
    }

    private static int clampFontSizeValue(int value) {
        return Math.max(MIN_FONT_SIZE, Math.min(MAX_FONT_SIZE, value));
    }

    private static int clampLineSpacingValue(int value) {
        if (value <= 0) return 0;
        return Math.max(MIN_LINE_SPACING, Math.min(MAX_LINE_SPACING, value));
    }

    private static int clampPageMarginValue(int value) {
        if (value <= 0) return 0;
        return Math.max(MIN_PAGE_MARGIN, Math.min(MAX_PAGE_MARGIN, value));
    }

    private int rssTextZoom() {
        return Math.max(40, Math.min(240, Math.round(fontSize * 100f / 15f)));
    }

    private String rssCssFontFamily() {
        switch (fontFamily == null ? FONT_FAMILY_DEFAULT : fontFamily) {
            case "sans":
                return "-apple-system, BlinkMacSystemFont, \"Segoe UI\", Roboto, "
                        + "\"Helvetica Neue\", Arial, sans-serif";
            case "serif":
                return "Georgia, \"Times New Roman\", Times, serif";
            case "monospace":
                return "\"JetBrains Mono\", ui-monospace, SFMono-Regular, Menlo, "
                        + "\"Roboto Mono\", monospace";
            default:
                return null;
        }
    }

    private String cssColor(int resourceId) {
        return String.format(Locale.US, "#%06X", color(resourceId) & 0xFFFFFF);
    }

    private String buildRssSummaryCss() {
        return "#rss-summary-box{display:none;margin:0 0 14px 0;padding:12px;"
                + "border-radius:12px;background:" + cssColor(R.color.code_bg)
                + ";border:1px solid " + cssColor(R.color.divider)
                + ";color:" + cssColor(R.color.text_primary)
                + ";font-size:14px;line-height:1.4;white-space:pre-wrap;}"
                + "#rss-summary-shimmer{color:" + cssColor(R.color.text_secondary) + ";}"
                + "#rss-summary-text{color:" + cssColor(R.color.text_primary)
                + ";white-space:pre-wrap;}";
    }

    private void syncWebSummary() {
        if (destroyed || webView == null || webView.getVisibility() != View.VISIBLE
                || !rssPreviewReady || summaryBox == null) {
            return;
        }
        boolean visible = summaryBox.getVisibility() == View.VISIBLE;
        boolean shimmer = false;
        String text = "";
        if (visible && summaryShimmer != null
                && summaryShimmer.getVisibility() == View.VISIBLE) {
            shimmer = true;
            CharSequence value = summaryShimmer.getText();
            text = value == null ? "" : value.toString();
        } else if (visible && summaryText != null
                && summaryText.getVisibility() == View.VISIBLE) {
            CharSequence value = summaryText.getText();
            text = value == null ? "" : value.toString();
        } else {
            visible = false;
        }
        String script = "(function(){var b=document.body;if(!b)return;"
                + "var box=document.getElementById('rss-summary-box');"
                + "if(!box){box=document.createElement('div');box.id='rss-summary-box';"
                + "var article=b.querySelector('article');"
                + "if(article&&article.parentNode===b)b.insertBefore(box,article);"
                + "else b.insertBefore(box,b.firstChild);"
                + "var sh=document.createElement('div');sh.id='rss-summary-shimmer';"
                + "box.appendChild(sh);"
                + "var tx=document.createElement('div');tx.id='rss-summary-text';"
                + "box.appendChild(tx);}"
                + "box.style.display=" + (visible ? "'block'" : "'none'") + ";"
                + "var sh=document.getElementById('rss-summary-shimmer');"
                + "var tx=document.getElementById('rss-summary-text');"
                + "if(sh){sh.style.display=" + (visible && shimmer ? "'block'" : "'none'")
                + ";sh.textContent=" + JSONObject.quote(shimmer ? text : "") + ";}"
                + "if(tx){tx.style.display=" + (visible && !shimmer ? "'block'" : "'none'")
                + ";tx.textContent=" + JSONObject.quote(!shimmer && visible ? text : "") + ";}"
                + "})()";
        try {
            webView.evaluateJavascript(script, null);
        } catch (Exception ignored) {
            // The page may already be gone.
        }
    }

    private String buildReadingFontCss() {
        boolean customFamily = fontFamily != null
                && !FONT_FAMILY_DEFAULT.equals(fontFamily);
        boolean customLineSpacing = lineSpacingPercent > 0;
        boolean customMargin = pageMarginDp > 0;
        String family = customFamily ? rssCssFontFamily() : null;
        StringBuilder css = new StringBuilder();
        if (customFamily && family != null) {
            css.append("body,body p,body div,body span,body li,body td,body th,")
                    .append("body blockquote,body dd,body dt,body h1,body h2,body h3,")
                    .append("body h4,body h5,body h6{font-family:")
                    .append(family).append(" !important;}");
        }
        if (customLineSpacing) {
            String lineHeight = String.format(java.util.Locale.US, "%.2f",
                    lineSpacingPercent / 100f);
            css.append("body{line-height:").append(lineHeight).append(" !important;}")
                    .append("body p,body div,body section,body article,body li,body td,")
                    .append("body th,body blockquote,body dd,body dt,body pre{line-height:")
                    .append(lineHeight).append(" !important;}");
        }
        float density = getResources().getDisplayMetrics().density;
        float topPadding = headerHeightPx() / Math.max(1f, density) + 14f;
        css.append("body{padding-top:")
                .append(String.format(java.util.Locale.US, "%.2f", topPadding))
                .append("px !important;}");
        if (customMargin) {
            String margin = dp(pageMarginDp) + "px";
            css.append("body{padding-left:").append(margin)
                    .append(" !important;padding-right:").append(margin)
                    .append(" !important;}");
        }
        return css.toString();
    }

    private String buildRssFontSettingsScript() {
        String css = buildReadingFontCss();
        String quotedCss = org.json.JSONObject.quote(css);
        return "(function(){var r=document.documentElement;if(!r)return;"
                + "var s=document.getElementById('rss-reading-style');"
                + "if(!s){s=document.createElement('style');"
                + "s.id='rss-reading-style';(document.head||r).appendChild(s);}"
                + "s.textContent=" + quotedCss + ";})()";
    }

    private void applyRssFontSettings() {
        applyFallbackFontSettings();
        if (webView != null && webView.getVisibility() == View.VISIBLE) {
            applyRssFontSettingsToWeb();
        }
    }

    private void applyRssFontSettingsToWeb() {
        if (webView == null) return;
        try {
            webView.getSettings().setTextZoom(rssTextZoom());
            webView.evaluateJavascript(buildRssFontSettingsScript(), null);
        } catch (Exception ignored) {
            // The page may already be gone.
        }
    }

    private void applyFallbackFontSettings() {
        if (textView != null) {
            Typeface typeface;
            switch (fontFamily == null ? FONT_FAMILY_DEFAULT : fontFamily) {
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
                    typeface = Typeface.SANS_SERIF;
                    break;
            }
            textView.setTypeface(typeface);
            textView.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, fontSize);
            if (lineSpacingPercent > 0) {
                textView.setLineSpacing(0f,
                        Math.max(1f, lineSpacingPercent / 100f));
            } else {
                textView.setLineSpacing(baseFallbackLineSpacingExtra,
                        baseFallbackLineSpacingMultiplier);
            }
        }
        updateContentHeaderInsets();
    }

    private Typeface monospaceTypeface() {
        if (monospaceTypeface == null) {
            try {
                monospaceTypeface = Typeface.createFromAsset(
                        getAssets(), "fonts/JetBrainsMono-Regular.ttf");
            } catch (Exception ignored) {
                monospaceTypeface = Typeface.MONOSPACE;
            }
        }
        return monospaceTypeface;
    }

    private ImageButton makeFontSettingsButton(int iconRes, int descriptionRes) {
        ImageButton button = new ImageButton(this);
        button.setImageResource(iconRes);
        button.setColorFilter(color(R.color.text_primary));
        button.setContentDescription(getString(descriptionRes));
        android.util.TypedValue ripple = new android.util.TypedValue();
        if (getTheme().resolveAttribute(
                android.R.attr.selectableItemBackgroundBorderless, ripple, true)
                && ripple.resourceId != 0) {
            button.setBackgroundResource(ripple.resourceId);
        }
        button.setPadding(dp(4), dp(10), dp(4), dp(10));
        button.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        return button;
    }

    private ImageButton addFontSettingsButton(LinearLayout row, int iconRes,
                                              int descriptionRes) {
        ImageButton button = makeFontSettingsButton(iconRes, descriptionRes);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                0, dp(48), 1f);
        row.addView(button, params);
        return button;
    }

    private TextView makeFontSettingsTextButton(CharSequence text, Typeface typeface,
                                                float sizeSp, int descriptionRes) {
        TextView button = new TextView(this);
        button.setText(text);
        button.setTypeface(typeface);
        button.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, sizeSp);
        button.setTextColor(color(R.color.text_primary));
        button.setGravity(android.view.Gravity.CENTER);
        button.setIncludeFontPadding(false);
        button.setContentDescription(getString(descriptionRes));
        android.util.TypedValue ripple = new android.util.TypedValue();
        if (getTheme().resolveAttribute(
                android.R.attr.selectableItemBackgroundBorderless, ripple, true)
                && ripple.resourceId != 0) {
            button.setBackgroundResource(ripple.resourceId);
        }
        button.setClickable(true);
        button.setFocusable(true);
        return button;
    }

    private TextView addFontSettingsTextButton(LinearLayout row, CharSequence text,
                                               Typeface typeface, float sizeSp,
                                               int descriptionRes) {
        TextView button = makeFontSettingsTextButton(text, typeface, sizeSp,
                descriptionRes);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                0, dp(48), 1f);
        row.addView(button, params);
        return button;
    }

    private void addFontSettingsSpacer(LinearLayout row) {
        View spacer = new View(this);
        row.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));
    }

    private void showFontSettingsDialog() {
        if (destroyed || imagePreviewWebView != null) return;
        final Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setBackgroundResource(R.drawable.dialog_background);
        container.setPadding(0, dp(10), 0, dp(10));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        addFontSettingsSpacer(row);

        final String[] familyValues = {"sans", "serif", "monospace"};
        final int[] familyDescriptions = {
                R.string.font_family_sans, R.string.font_family_serif,
                R.string.font_family_monospace
        };
        final Typeface[] familyTypefaces = {
                Typeface.SANS_SERIF, Typeface.SERIF, monospaceTypeface()
        };
        LinearLayout familyGroup = new LinearLayout(this);
        familyGroup.setOrientation(LinearLayout.HORIZONTAL);
        familyGroup.setBackgroundResource(R.drawable.font_family_group_background);
        familyGroup.setPadding(dp(4), dp(4), dp(4), dp(4));
        LinearLayout.LayoutParams familyGroupParams =
                new LinearLayout.LayoutParams(0, dp(36));
        familyGroupParams.width = dp(28) * familyValues.length + dp(8);
        row.addView(familyGroup, familyGroupParams);
        addFontSettingsSpacer(row);

        final TextView[] familyButtons = new TextView[familyValues.length];
        for (int i = 0; i < familyValues.length; i++) {
            TextView option = makeFontSettingsTextButton("Aa", familyTypefaces[i],
                    15f, familyDescriptions[i]);
            option.setBackground(null);
            option.setPadding(0, 0, 0, 0);
            LinearLayout.LayoutParams optionParams =
                    new LinearLayout.LayoutParams(dp(28),
                            ViewGroup.LayoutParams.MATCH_PARENT);
            familyGroup.addView(option, optionParams);
            familyButtons[i] = option;
        }

        final IconStepSliderView fontSizeControl = new IconStepSliderView(this);
        fontSizeControl.setIconResource(R.drawable.ic_font_settings);
        fontSizeControl.setRange(MIN_FONT_SIZE, MAX_FONT_SIZE, 1);
        fontSizeControl.setValue(Math.round(fontSize));
        fontSizeControl.setOnValueChangeListener(value -> {
            fontSize = clampFontSizeValue(value);
            saveFontSettings();
            applyRssFontSettings();
        });
        LinearLayout.LayoutParams fontSizeParams =
                new LinearLayout.LayoutParams(dp(54), dp(48));
        row.addView(fontSizeControl, fontSizeParams);
        addFontSettingsSpacer(row);

        final IconStepSliderView lineSpacingControl = new IconStepSliderView(this);
        lineSpacingControl.setIconResource(R.drawable.ic_line_spacing_decrease);
        lineSpacingControl.setContentDescription(
                getString(R.string.font_line_spacing_label));
        lineSpacingControl.setRange(MIN_LINE_SPACING, MAX_LINE_SPACING,
                LINE_SPACING_STEP);
        lineSpacingControl.setValue(lineSpacingPercent > 0
                ? lineSpacingPercent : BASE_LINE_SPACING);
        lineSpacingControl.setOnValueChangeListener(value -> {
            lineSpacingPercent = clampLineSpacingValue(value);
            saveFontSettings();
            applyRssFontSettings();
        });
        LinearLayout.LayoutParams lineParams =
                new LinearLayout.LayoutParams(dp(54), dp(48));
        row.addView(lineSpacingControl, lineParams);
        addFontSettingsSpacer(row);

        final IconStepSliderView marginControl = new IconStepSliderView(this);
        marginControl.setIconResource(R.drawable.ic_margin_decrease);
        marginControl.setContentDescription(getString(R.string.font_margin_label));
        marginControl.setRange(MIN_PAGE_MARGIN, MAX_PAGE_MARGIN, PAGE_MARGIN_STEP);
        marginControl.setValue(pageMarginDp > 0 ? pageMarginDp : BASE_PAGE_MARGIN);
        marginControl.setOnValueChangeListener(value -> {
            pageMarginDp = clampPageMarginValue(value);
            saveFontSettings();
            applyRssFontSettings();
        });
        LinearLayout.LayoutParams marginParams =
                new LinearLayout.LayoutParams(dp(54), dp(48));
        row.addView(marginControl, marginParams);
        addFontSettingsSpacer(row);

        final View resetButton = new View(this);
        resetButton.setBackgroundResource(R.drawable.reset_circle_background);
        resetButton.setClickable(true);
        resetButton.setFocusable(true);
        resetButton.setContentDescription(getString(R.string.font_settings_reset));
        LinearLayout.LayoutParams resetParams =
                new LinearLayout.LayoutParams(dp(28), dp(28));
        row.addView(resetButton, resetParams);
        addFontSettingsSpacer(row);

        container.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(52)));

        final Runnable updateFontControls = new Runnable() {
            @Override
            public void run() {
                fontSizeControl.setValue(Math.round(fontSize));
                lineSpacingControl.setValue(lineSpacingPercent > 0
                        ? lineSpacingPercent : BASE_LINE_SPACING);
                marginControl.setValue(pageMarginDp > 0
                        ? pageMarginDp : BASE_PAGE_MARGIN);

                int activeFamily = -1;
                for (int i = 0; i < familyValues.length; i++) {
                    if (familyValues[i].equals(fontFamily)) activeFamily = i;
                }
                for (int i = 0; i < familyButtons.length; i++) {
                    boolean selected = i == activeFamily;
                    familyButtons[i].setTextColor(color(selected
                            ? R.color.surface : R.color.text_secondary));
                    familyButtons[i].setBackgroundResource(selected
                            ? R.drawable.font_family_selected_background : 0);
                }
            }
        };
        for (int i = 0; i < familyButtons.length; i++) {
            final int index = i;
            familyButtons[i].setOnClickListener(v -> {
                String value = familyValues[index];
                if (value.equals(fontFamily)) return;
                fontFamily = value;
                saveFontSettings();
                applyRssFontSettings();
                updateFontControls.run();
            });
        }
        updateFontControls.run();
        resetButton.setOnClickListener(v -> new AlertDialog.Builder(this)
                .setTitle(R.string.font_settings_reset)
                .setMessage(R.string.font_settings_reset_message)
                .setPositiveButton(R.string.font_settings_reset_action,
                        (confirmDialog, which) -> {
                            fontSize = DEFAULT_FONT_SIZE;
                            fontFamily = FONT_FAMILY_DEFAULT;
                            lineSpacingPercent = DEFAULT_LINE_SPACING;
                            pageMarginDp = DEFAULT_PAGE_MARGIN;
                            updateFontControls.run();
                            saveFontSettings();
                            applyRssFontSettings();
                        })
                .setNegativeButton(android.R.string.cancel, null)
                .show());

        dialog.setContentView(container);
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(
                    Color.TRANSPARENT));
            window.setGravity(android.view.Gravity.BOTTOM);
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            window.setDimAmount(0.25f);
        }
        dialog.setCanceledOnTouchOutside(true);
        dialog.show();
        ButtonHints.install(dialog);
        if (window != null) {
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            window.setGravity(android.view.Gravity.BOTTOM);
        }
        container.setTranslationY(dp(90));
        container.animate()
                .translationY(0f)
                .setDuration(220L)
                .setInterpolator(new android.view.animation.DecelerateInterpolator())
                .start();
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private static String firstNonEmpty(String... values) {
        for (String value : values) {
            if (value != null && !value.trim().isEmpty()) return value;
        }
        return null;
    }

    private int color(int res) {
        return getColor(res);
    }
}
