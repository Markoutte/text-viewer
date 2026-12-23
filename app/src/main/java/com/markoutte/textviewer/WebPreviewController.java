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

/** Creates the preview WebView and enforces local resource/navigation policy. */
final class WebPreviewController {

    private final ViewerActivity activity;

    WebPreviewController(ViewerActivity activity) {
        this.activity = activity;
    }

    void ensureWebView() {
        if (activity.webView != null) {
            return;
        }
        ObservableWebView view = new ObservableWebView(activity);
        view.setBackgroundColor(activity.color(R.color.viewer_background));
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
        settings.setCacheMode(WebSettings.LOAD_DEFAULT);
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
            if (activity.webView == view && activity.isPreviewActive() && !activity.imagePreviewController.isDragging()
                    && !activity.pinching) {
                activity.logEpubScroll(view, scrollY);
                activity.updateEpubPageFromScroll(view, scrollY);
                activity.handleDocumentScroll(scrollY);
            }
        });
        view.setOnSelectionCommentListener(new ObservableWebView.OnSelectionCommentListener() {
            @Override
            public void onAddComment(ObservableWebView observableWebView, ActionMode mode) {
                activity.requestPreviewComment(observableWebView, mode);
            }

            @Override
            public void onEditComment(ObservableWebView observableWebView, ActionMode mode) {
                activity.requestPreviewEditComment(observableWebView, mode);
            }
        });
        view.setFindListener((activeMatchOrdinal, numberOfMatches, isDoneCounting) ->
                activity.searchController.onFindResult(isDoneCounting, activeMatchOrdinal,
                        numberOfMatches));
        view.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView webView, String url) {
                // On API < 24 activity legacy callback has no gesture flag. Do not
                // treat automatic redirects (meta refresh, location.href) as a
                // user-initiated navigation.
                return handleWebViewNavigation(url, activity.hasRecentUserGesture());
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView webView,
                                                    WebResourceRequest request) {
                return handleWebViewNavigation(request.getUrl().toString(),
                        request.hasGesture());
            }

            @Override
            public WebResourceResponse shouldInterceptRequest(WebView webView,
                                                              WebResourceRequest request) {
                return interceptHtmlResource(request);
            }

            @Override
            public WebResourceResponse shouldInterceptRequest(WebView webView,
                                                              String url) {
                return interceptHtmlResource(url == null ? null : Uri.parse(url), null);
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                if (activity.webView != view) return;
                AppLog.log("WEB", "onPageFinished activity.kind=" + activity.kind);
                activity.previewPageReady = true;
                if (activity.kind == Kind.TODO) {
                    activity.todoPillController.applyStateToWeb();
                    activity.todoPillController.updateVisibility();
                }
                if (activity.kind == Kind.EPUB && view instanceof ObservableWebView) {
                    final ObservableWebView target = (ObservableWebView) view;
                    final int epubGeneration = activity.documentSession.restoreScrollGeneration;
                    AppLog.log("EPUB", "pageFinished url=" + url
                            + " pendingScroll=" + activity.documentSession.pendingWebScroll
                            + " pendingScrollY=" + (activity.documentSession.pendingWebScroll ? activity.documentSession.pendingWebScrollY : -1)
                            + " pendingAnchor=" + (activity.documentSession.pendingWebAnchorScript != null)
                            + " pendingFinalize=" + (activity.documentSession.pendingEpubRestorePosition != null)
                            + " viewY=" + target.getScrollY());
                    if (activity.documentSession.pendingEpubRestorePosition != null
                            && !activity.documentSession.pendingEpubRestoreLayoutReady) {
                        target.postDelayed(() -> {
                            if (!activity.destroyed && activity.kind == Kind.EPUB && activity.webView == target
                                    && activity.documentSession.pendingEpubRestorePosition != null
                                    && !activity.documentSession.pendingEpubRestoreLayoutReady
                                    && epubGeneration == activity.documentSession.restoreScrollGeneration) {
                                AppLog.log("EPUB", "restore layout fallback after pageFinished");
                                activity.onEpubRestoreLayoutReady(target);
                            }
                        }, 1200L);
                    }
                    target.postDelayed(() -> activity.logEpubDiagnostics(
                            target, "pageFinished+120", epubGeneration), 120L);
                    target.postDelayed(() -> activity.logEpubDiagnostics(
                            target, "pageFinished+600", epubGeneration), 600L);
                    target.postDelayed(() -> activity.logEpubDiagnostics(
                            target, "pageFinished+1600", epubGeneration), 1600L);
                    target.postDelayed(activity::refreshEpubPageControlFromView, 180L);
                    target.postDelayed(activity::refreshEpubPageControlFromView, 700L);
                }
                if (activity.pendingToggleWebRatio >= 0f
                        && activity.pendingToggleWebGeneration == activity.toggleScrollGeneration
                        && !activity.pendingToggleWebApplied) {
                    activity.pendingToggleWebApplied = true;
                    AppLog.log("VIEW", "onPageFinished applying pending toggle ratio="
                            + activity.pendingToggleWebRatio + " anchorLen="
                            + (activity.pendingToggleWebAnchorJson == null ? 0
                            : activity.pendingToggleWebAnchorJson.length()));
                    activity.applyToggleAnchorToWeb(activity.pendingToggleWebAnchorJson,
                            activity.pendingToggleWebRatio);
                    int generation = activity.pendingToggleWebGeneration;
                    long baseline = activity.pendingToggleGestureBaseline;
                    String anchorJson = activity.pendingToggleWebAnchorJson;
                    float ratio = activity.pendingToggleWebRatio;
                    for (long delay : new long[]{100L, 250L, 550L, 1000L}) {
                        activity.scheduleToggleWebRealign(anchorJson, ratio, generation,
                                baseline, delay);
                    }
                }
                activity.applyWebInstantScrollFlag();
                activity.applyWebFontSettings();
                activity.applyWebHeaderHeightVariable(true);
                if (activity.kind != Kind.PDF) activity.progress.hideIndicator();
                if (activity.isPreviewActive() && (activity.kind == Kind.MARKDOWN || activity.kind == Kind.HTML
                        || activity.kind == Kind.PDF || activity.kind == Kind.IMAGE || activity.kind == Kind.FB2
                        || activity.kind == Kind.EPUB || activity.kind == Kind.DOCX || activity.kind == Kind.RTF
                        || activity.kind == Kind.COMIC)
                        && !activity.imagePreviewController.isShowing()) {
                    activity.commentController.previewCommentsReady = true;
                    activity.commentController.previewCommentsScriptReady = false;
                    view.postDelayed(activity::refreshPreviewComments, 80L);
                    if (activity.kind == Kind.IMAGE || activity.kind == Kind.COMIC) {
                        view.postDelayed(() -> { if (activity.ocrController != null) activity.ocrController.reapplyIfReady(); }, 220L);
                    }
                }
                if (activity.kind == Kind.PDF) {
                    activity.appliedPdfTextPages.clear();
                    activity.pdfProgressCompleteLogged = false;
                    activity.pdfTextSelectionActive = false;
                }
                activity.maybeApplyPdfTextLayers();
                if (activity.kind == Kind.PDF) activity.updatePdfProcessingTasks();
                activity.maybeFinishPdfProgress();
                activity.maybeLoadPdfVisibleImages();
                if (activity.documentSession.pendingWebScroll) {
                    if (activity.documentSession.pendingWebScrollSmooth) {
                        view.postDelayed(() -> {
                            activity.applyPendingWebScroll();
                            activity.documentSession.pendingWebScroll = false;
                            activity.documentSession.pendingWebScrollSmooth = false;
                        }, 60L);
                    } else {
                        view.postDelayed(() -> activity.applyPendingWebScroll(), 60L);
                    }
                }
                final String anchorScript = activity.documentSession.pendingWebAnchorScript;
                if (anchorScript != null) {
                    Runnable applyAnchor = () -> {
                        if (activity.webView != null && activity.documentSession.pendingWebAnchorScript == anchorScript) {
                            activity.webView.evaluateJavascript(anchorScript, null);
                        }
                    };
                    view.postDelayed(applyAnchor, 80L);
                    view.postDelayed(applyAnchor, 350L);
                }
                activity.searchController.onPageFinished(view);
            }
        });
        activity.webView = view;
        activity.contentArea.addView(view, 1, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        activity.applyWebTextZoom();
    }

    boolean handleWebViewNavigation(String url, boolean hasGesture) {
        if (url == null) {
            return true;
        }
        Uri target;
        try {
            target = Uri.parse(url);
        } catch (Exception ignored) {
            return true;
        }
        String scheme = target.getScheme();
        if (scheme == null) return true;
        if (("https".equalsIgnoreCase(scheme) || "http".equalsIgnoreCase(scheme))
                && activity.HTML_DOCUMENT_HOST.equalsIgnoreCase(target.getHost())) {
            if (!activity.htmlPreviewActive || !"https".equalsIgnoreCase(scheme)
                    || !hasGesture) {
                return true;
            }
            File root = activity.htmlResourceRoot;
            if (root == null) return true;
            String path = target.getPath();
            if (path == null || path.isEmpty() || path.equals("/")
                    || path.equals("/__document.html")) {
                return true;
            }
            File file = HtmlResourcePolicy.resolveResource(root, path);
            if (file == null) {
                File linked = activity.resolveRelativeLinkFile(root, path);
                if (linked != null && activity.isAllowedLinkTarget(linked)) file = linked;
            }
            if (file != null) {
                activity.openLinkedLocalDocument(file, root);
            }
            return true;
        }
        if ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme)
                || "mailto".equalsIgnoreCase(scheme) || "tel".equalsIgnoreCase(scheme)) {
            if (!hasGesture) return true;
            openExternalLink(url);
        }
        return true;
    }

    WebResourceResponse interceptHtmlResource(WebResourceRequest request) {
        if (request == null) return null;
        return interceptHtmlResource(request.getUrl(), request);
    }

    WebResourceResponse interceptPdfPreviewResource(Uri uri,
                                                            WebResourceRequest request) {
        if (request != null && request.isForMainFrame()) {
            return HtmlResourcePolicy.blockedResponse();
        }
        String path = uri.getPath();
        if (path == null) return HtmlResourcePolicy.blockedResponse();
        if ("/preview.css".equals(path) || "/i18n.js".equals(path)
                || "/preview_comments.js".equals(path)
                || "/fonts/JetBrainsMono-Regular.ttf".equals(path)) {
            String asset = path.substring(1);
            try {
                String mime = HtmlResourcePolicy.mimeTypeForName(asset);
                String encoding = "preview.css".equals(asset) ? "utf-8" : "UTF-8";
                java.util.Map<String, String> headers = new java.util.HashMap<>();
                headers.put("Cache-Control", "no-store");
                return new WebResourceResponse(mime, encoding, 200, "OK", headers,
                        activity.getAssets().open(asset));
            } catch (Exception e) {
                return HtmlResourcePolicy.blockedResponse();
            }
        }
        if (path.startsWith("/pages/") || path.startsWith("/thumbs/")) {
            PdfPreview.Session session = activity.pdfSession;
            if (session == null) return HtmlResourcePolicy.blockedResponse();
            boolean preview = path.startsWith("/thumbs/");
            String prefix = preview ? "/thumbs/" : "/pages/";
            String name = path.substring(prefix.length());
            if (!name.matches("page-[0-9]{1,7}")) {
                return HtmlResourcePolicy.blockedResponse();
            }
            int pageNumber;
            try {
                pageNumber = Integer.parseInt(name.substring("page-".length()));
            } catch (Exception e) {
                return HtmlResourcePolicy.blockedResponse();
            }
            File file = preview
                    ? session.previewPageFile(pageNumber)
                    : session.pageFile(pageNumber);
            if (file == null || !file.isFile()) return HtmlResourcePolicy.blockedResponse();
            try {
                String mime = file.getName().endsWith(".png")
                        ? "image/png" : "image/jpeg";
                java.util.Map<String, String> headers = new java.util.HashMap<>();
                headers.put("Content-Length", String.valueOf(file.length()));
                headers.put("Cache-Control", "no-store, no-cache");
                return new WebResourceResponse(mime, null, 200, "OK", headers,
                        new FileInputStream(file));
            } catch (Exception e) {
                return HtmlResourcePolicy.blockedResponse();
            }
        }
        return HtmlResourcePolicy.blockedResponse();
    }

    WebResourceResponse interceptHtmlResource(Uri uri, WebResourceRequest request) {
        if (uri == null) return null;
        String scheme = uri.getScheme();
        if (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)) {
            return null;
        }
        if ("https".equalsIgnoreCase(scheme)
                && activity.PDF_PREVIEW_HOST.equalsIgnoreCase(uri.getHost())) {
            return interceptPdfPreviewResource(uri, request);
        }
        boolean localDocument = activity.htmlPreviewActive && "https".equalsIgnoreCase(scheme)
                && activity.HTML_DOCUMENT_HOST.equalsIgnoreCase(uri.getHost());
        if (!localDocument) {
            if (activity.allowExternalResources) return null;
            return HtmlResourcePolicy.blockedResponse();
        }
        if (request != null) {
            if (request.isForMainFrame() || !HtmlResourcePolicy.isAllowedRequest(request)) {
                return HtmlResourcePolicy.blockedResponse();
            }
        }
        String path = uri.getPath();
        File root = activity.htmlResourceRoot;
        if (root != null) {
            File file = HtmlResourcePolicy.resolveResource(root, path);
            if (file != null && HtmlResourcePolicy.isAllowedResourceName(file.getName())) {
                try {
                    return new WebResourceResponse(HtmlResourcePolicy.mimeTypeForName(file.getName()),
                            "UTF-8", new FileInputStream(file));
                } catch (Exception e) {
                    return HtmlResourcePolicy.blockedResponse();
                }
            }
        }
        WebResourceResponse asset = previewAssetResponse(path);
        if (asset != null) return asset;
        return HtmlResourcePolicy.blockedResponse();
    }

    /** Serves the bundled preview stylesheet/scripts for HTML/EPUB preview pages. */
    WebResourceResponse previewAssetResponse(String path) {
        if (path == null) return null;
        String asset;
        if ("/preview.css".equals(path) || "/i18n.js".equals(path)
                || "/fb2.js".equals(path) || "/preview_comments.js".equals(path)
                || "/fonts/JetBrainsMono-Regular.ttf".equals(path)) {
            asset = path.substring(1);
        } else {
            return null;
        }
        try {
            String mime = HtmlResourcePolicy.mimeTypeForName(asset);
            String encoding = "preview.css".equals(asset) ? "utf-8" : "UTF-8";
            return new WebResourceResponse(mime, encoding, activity.getAssets().open(asset));
        } catch (Exception e) {
            return null;
        }
    }

    void openExternalLink(String url) {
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
        if (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)
                && !"mailto".equalsIgnoreCase(scheme) && !"tel".equalsIgnoreCase(scheme)) {
            return;
        }
        new AlertDialog.Builder(activity)
                .setTitle(R.string.open_link_title)
                .setMessage(activity.getString(R.string.open_link_external_message, url))
                .setPositiveButton(R.string.open_link_confirm,
                        (dialog, which) -> launchExternalLink(target))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    void launchExternalLink(Uri target) {
        try {
            activity.startActivity(new Intent(Intent.ACTION_VIEW, target));
        } catch (Exception ignored) {
            // No browser or mail app available.
        }
    }

}
