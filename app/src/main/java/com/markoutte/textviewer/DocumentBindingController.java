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

/** Binds loaded content into the viewer UI and renders preview/error states. */
final class DocumentBindingController {

    private final ViewerActivity activity;

    DocumentBindingController(ViewerActivity activity) {
        this.activity = activity;
    }

    void bind(TextLoader.Result result, SyntaxHighlighter.Language detected,
                      CharSequence highlighted, Kind newKind, String html, boolean editable,
                      boolean preserveState, PdfPreview.Session previewSession,
                      File resourceRoot, int comicPageCount, int comicPage,
                      List<File> comicPageFiles, String contentHash) {
        activity.currentDocumentHash = contentHash != null ? contentHash
                : (result != null && result.originalBytes != null
                ? RecentFiles.sha256Hex(result.originalBytes) : null);
        activity.cancelRestoreScrollAnimation();
        activity.imagePreviewController.resetZoomGesture();
        activity.epubResourceRoot = (newKind == Kind.EPUB || newKind == Kind.COMIC)
                ? resourceRoot : null;
        if (resourceRoot != null) activity.epubResourceRoots.add(resourceRoot);
        boolean preserve = preserveState && activity.loaded != null;
        boolean keepPreview = preserve && activity.canKeepRenderedPreview();
        CachedDocument restoreCache = activity.documentSession.pendingCachedRestore;
        boolean cachedPreview = restoreCache != null && restoreCache.webView != null
                && restoreCache.previewLoaded;
        activity.adoptPdfSession(newKind == Kind.PDF ? previewSession : null);
        if (newKind == Kind.COMIC) {
            activity.pageTotalPages = Math.max(1, comicPageCount);
            activity.pageCurrentPage = Math.max(1, Math.min(activity.pageTotalPages,
                    comicPage > 0 ? comicPage : 1));
            activity.comicPageFiles = comicPageFiles == null
                    ? Collections.emptyList() : new ArrayList<>(comicPageFiles);
        } else {
            activity.comicPageFiles = Collections.emptyList();
        }
        if (activity.ocrController != null) activity.ocrController.reset();
        activity.loading = false;
        activity.loaded = result;
        activity.loadedEditable = editable;
        activity.language = detected;
        activity.highlightedText = highlighted;
        activity.kind = newKind;
        activity.previewHtml = html;
        activity.previewLoaded = keepPreview || cachedPreview;
        if (restoreCache != null && restoreCache.webView != null) {
            ObservableWebView restoredView = restoreCache.webView;
            if (restoredView.getParent() instanceof ViewGroup) {
                ((ViewGroup) restoredView.getParent()).removeView(restoredView);
            }
            activity.webView = restoredView;
            activity.contentArea.addView(restoredView, 1, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
            activity.relatedImages = restoreCache.relatedImages;
            activity.previewPageReady = restoreCache.previewPageReady;
            activity.commentController.previewCommentsReady = restoreCache.previewCommentsReady;
            activity.commentController.previewCommentsScriptReady = restoreCache.previewCommentsScriptReady;
            if (newKind == Kind.PDF && activity.pdfSession != null
                    && !activity.pdfSession.isTextFinished()) {
                activity.progress.showIndicator();
                activity.updatePdfProcessingTasks();
                activity.startProcessingProgressPoller();
            } else {
                activity.progress.hideIndicator();
            }
        }
        activity.previewText = result.text;
        activity.hasExternalReferences = ExternalReferences.contains(result.text);
        if (!preserve) {
            activity.clearHistory();
            activity.editorInitialized = false;
            activity.historyEnabled = false;
            activity.commentController.comments.clear();
            if (!result.isBinary() || activity.kind == Kind.PDF || activity.kind == Kind.IMAGE
                    || activity.kind == Kind.COMIC) {
                String commentKey = activity.currentCommentKey();
                if (commentKey != null) {
                    activity.commentController.comments.addAll(CommentStore.load(activity, commentKey));
                }
            }
        }
        activity.highlightGeneration++;
        boolean startEditing = false;
        boolean hadRestoredDraft = !preserve && activity.restoredDraft != null;
        if (editable) {
            if (activity.restoredDraft != null && activity.restoredSourceHash != null
                    && !Arrays.equals(activity.restoredSourceHash, activity.sha256(result.originalBytes))) {
                activity.restoredConflict = true;
                PillNotifications.makeText(activity, R.string.save_conflict, PillNotifications.LENGTH_LONG).show();
            }
            if (result.isBinary()) {
                activity.savedEditorText = null;
                if (preserve && activity.draftBytes != null) {
                    activity.draftBytes = result.data.clone();
                } else if (activity.restoredDraft != null) {
                    try {
                        activity.draftBytes = DocumentEncoding.parseHex(activity.restoredDraft);
                    } catch (IllegalArgumentException damagedDraft) {
                        activity.draftBytes = result.data.clone();
                        activity.restoredDraft = null;
                        activity.restoredSourceHash = null;
                        activity.restoredConflict = false;
                        PillNotifications.makeText(activity, R.string.draft_restore_failed,
                                PillNotifications.LENGTH_LONG).show();
                    }
                } else {
                    activity.draftBytes = result.data.clone();
                }
            } else {
                activity.draftBytes = null;
                activity.savedEditorText = result.text;
                if (!preserve && activity.restoredDraft != null) {
                    activity.editorInitialized = true;
                    activity.settingEditor = true;
                    activity.historyEnabled = false;
                    activity.editor.setText(activity.restoredDraft);
                    activity.settingEditor = false;
                    activity.applyEditorHighlight(null);
                } else if (preserve) {
                    activity.historyEnabled = true;
                }
            }
            if (!preserve && activity.restoredDraft != null) {
                activity.editing = activity.restoredEditing;
                activity.restoredDraft = null;
            }
            startEditing = !preserve && activity.pendingStartEditing;
            if (startEditing) {
                activity.pendingStartEditing = false;
                if (!result.isBinary()) activity.editing = true;
            }
            // Non-image binary files have a single hex editing mode: open them
            // directly in it instead of starting in a separate read-only view.
            if (editable && result.isBinary() && newKind == Kind.HEX) {
                activity.editing = true;
            }
            if (!preserve && !startEditing && editable && !result.isBinary()
                    && !hadRestoredDraft) {
                if (activity.documentSession.pendingCachedEditingMode != null) {
                    activity.editing = activity.documentSession.pendingCachedEditingMode;
                } else {
                    int savedMode = CommentStore.loadDocumentMode(
                            activity, activity.currentCommentKey());
                    if (savedMode >= 0) activity.editing = savedMode != 0;
                }
            }
            activity.documentSession.pendingCachedEditingMode = null;
            if (!preserve && activity.editorInitialized && activity.isDirty() && !activity.editing
                    && !activity.refreshDraftPreview()) {
                activity.editing = true;
            }
            if (activity.editing && activity.savedEditorText != null) {
                activity.ensureEditorInitialized();
            }
            if (activity.editorInitialized) {
                activity.historyEnabled = !result.isBinary();
                activity.scheduleEditorHighlight();
            }
        } else {
            activity.savedEditorText = null;
            activity.draftBytes = null;
            activity.editing = false;
        }
        activity.errorBox.setVisibility(View.GONE);
        if (result.truncated && activity.kind != Kind.PDF) {
            activity.banner.setText(activity.getString(R.string.large_file_notice,
                    Util.formatBytes(result.bytesRead)));
            activity.banner.setVisibility(View.VISIBLE);
        } else {
            activity.banner.setVisibility(View.GONE);
        }
        activity.fontSettings.loadForCurrentMode();
        activity.applyFontSettings();
        renderContent(!preserve && !cachedPreview);
        if (activity.webView != null && activity.previewLoaded) activity.applyWebInstantScrollFlag();
        if (startEditing && activity.editing && activity.loadedEditable && !result.isBinary()) {
            activity.saveCurrentDocumentMode();
        }
        if (startEditing && activity.editing && showsTextEditor()) {
            if (activity.getWindow() != null) {
                activity.getWindow().setSoftInputMode(
                        android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                                | android.view.WindowManager.LayoutParams
                                .SOFT_INPUT_STATE_VISIBLE);
            }
            activity.editor.post(() -> {
                activity.requestEditorKeyboard();
                activity.editor.postDelayed(() -> {
                    if (!activity.destroyed && showsTextEditor() && !activity.isImeVisible()) {
                        activity.requestEditorKeyboard();
                    }
                }, 180L);
            });
        }
        if (keepPreview && result.isBinary() && isHexEditing() && activity.webView != null) {
            activity.webView.evaluateJavascript(
                    "window.hexCommitData && window.hexCommitData()", null);
        }
        if (!result.isBinary() && activity.kind != Kind.IMAGE) {
            String commentText = activity.editorInitialized
                    ? activity.editor.getText().toString() : result.text;
            activity.reconcileComments(commentText);
        }
        activity.updateCommentOverlays();
        boolean restoreStoredPosition = !preserve && !startEditing
                && activity.commentController.pendingCommentId < 0 && activity.documentSession.pendingRestore == null
                && activity.documentSession.pendingReloadPosition == null;
        if (activity.kind == Kind.EPUB) {
            AppLog.log("EPUB", "bind key=" + activity.currentCommentKey()
                    + " preserve=" + preserve + " cachedPreview=" + cachedPreview
                    + " restoreStored=" + restoreStoredPosition
                    + " documentSession.pendingRestore=" + (activity.documentSession.pendingRestore != null)
                    + " pendingReload=" + (activity.documentSession.pendingReloadPosition != null)
                    + " pendingComment=" + (activity.commentController.pendingCommentId >= 0)
                    + " editing=" + activity.editing + " previewLoaded=" + activity.previewLoaded
                    + " previewPageReady=" + activity.previewPageReady
                    + " web=" + (activity.webView != null)
                    + " resourceRoot=" + activity.epubResourceRoot);
        }
        AppLog.log("COMMENTS", "bind kind=" + activity.kind + " commentController.comments=" + activity.commentController.comments.size()
                + " pendingId=" + activity.commentController.pendingCommentId + " editing=" + activity.editing
                + " previewActive=" + isPreviewActive()
                + " previewReady=" + activity.commentController.previewCommentsReady
                + " web=" + (activity.webView != null));
        activity.maybeOpenPendingComment();
        activity.maybeRestorePendingCommentEditor();
        activity.schedulePendingScrollRestore();
        if (restoreStoredPosition) activity.restoreSavedReadingPosition();
        if (activity.headerScrollController.headerHidden && !activity.headerScrollController.suppressHeaderDuringPositionRestore) {
            activity.resetHeader();
        }
        activity.resetDocumentWatchBaseline();
        if (activity.loaded != null && (activity.uri != null || activity.openedLocalFile != null)) {
            String sourceFolder = null;
            File related = activity.relatedLocalDir();
            if (related != null && Util.isAllowedStorageFile(related)) {
                sourceFolder = related.getAbsolutePath();
            }
            RecentFiles.record(activity, activity.uri,
                    activity.openedLocalFile != null ? activity.openedLocalFile : activity.resolvedDocumentFile,
                    activity.loadedFallbackCopy, activity.displayName, sourceFolder, activity.currentDocumentHash);
        }
        AppLog.log("UI", "bind kind=" + activity.kind + " name=" + activity.displayName);
        activity.updatePageControl();
        if (activity.kind == Kind.PDF && activity.pdfSession != null) {
            activity.updatePdfProcessingTasks();
        } else {
            activity.showCompletedInitialTasks();
        }
        activity.maybeApplyPdfTextLayers();
    }


    void renderContent(boolean resetScroll) {
        if (activity.loaded == null) {
            return;
        }
        if (activity.isToolbarAlwaysVisibleKind() && (activity.headerScrollController.headerHidden || activity.headerScrollController.headerCollapseOffset != 0)) {
            activity.resetHeader();
            resetScroll = false;
        }
        activity.zoomAnchorValid = false;
        activity.previewAnchorValid = false;
        activity.updateEditorControls();
        if (showsTextEditor()) {
            activity.progress.hideIndicator();
            activity.htmlPreviewActive = false;
            activity.htmlResourceRoot = null;
            activity.verticalScroll.setVisibility(View.GONE);
            if (activity.webView != null) activity.webView.setVisibility(View.GONE);
            activity.editorLayout.setVisibility(View.VISIBLE);
            activity.updateCommentOverlays();
            updateHeader();
            activity.todoPillController.updateVisibility();
            return;
        }
        activity.editorLayout.setVisibility(View.GONE);
        boolean preview = isPreviewActive() || isHexEditing();
        if (preview) {
            activity.ensureWebView();
            if (activity.webView != null) {
                activity.webView.setSelectionCommentsEnabled(activity.canCommentInPreview());
                activity.webView.setSelectionEditEnabled(activity.canCommentInPreview() && !activity.commentController.comments.isEmpty());
            }
            WebSettings webSettings = activity.webView.getSettings();
            boolean zoomable = (activity.kind == Kind.IMAGE || activity.kind == Kind.PDF
                    || activity.kind == Kind.COMIC) && !isHexEditing();
            boolean htmlPage = (activity.kind == Kind.HTML || activity.kind == Kind.EPUB
                    || activity.kind == Kind.COMIC) && !isHexEditing();
            activity.htmlPreviewActive = htmlPage;
            if (activity.kind == Kind.EPUB || activity.kind == Kind.COMIC) {
                activity.htmlResourceRoot = activity.epubResourceRoot;
            } else if (htmlPage) {
                activity.htmlResourceRoot = activity.relatedLocalDir();
            } else {
                activity.htmlResourceRoot = null;
            }
            webSettings.setJavaScriptEnabled(true);
            // HTML pages are rendered with a synthetic https origin and scoped
            // resource interception. They must not have direct file:// access.
            webSettings.setAllowFileAccess(!htmlPage);
            webSettings.setAllowContentAccess(false);
            webSettings.setAllowFileAccessFromFileURLs(false);
            webSettings.setAllowUniversalAccessFromFileURLs(false);
            boolean localPdfPreview = isPreviewActive() && activity.kind == Kind.PDF;
            boolean networkAllowed = isNetworkAllowed();
            webSettings.setCacheMode(localPdfPreview
                    ? WebSettings.LOAD_NO_CACHE : WebSettings.LOAD_DEFAULT);
            // The PDF preview is generated locally and only references the local
            // pdf-preview host served by shouldInterceptRequest. Do not let
            // WebSettings block those local image requests.
            webSettings.setBlockNetworkLoads(!(networkAllowed || localPdfPreview));
            webSettings.setBlockNetworkImage(
                    !(htmlPage || networkAllowed || localPdfPreview));
            webSettings.setSupportZoom(zoomable);
            webSettings.setBuiltInZoomControls(zoomable);
            webSettings.setDisplayZoomControls(false);
            boolean comicZoom = activity.kind == Kind.COMIC;
            webSettings.setUseWideViewPort(comicZoom);
            webSettings.setLoadWithOverviewMode(false);
            activity.verticalScroll.setVisibility(View.GONE);
            activity.webView.setVisibility(View.VISIBLE);
            activity.applyWebTextZoom();
            activity.applyWebFontSettings();
            if (activity.previewLoaded) activity.applyWebHeaderHeightVariable(true);
            if (!activity.previewLoaded) {
                activity.previewLoaded = true;
                activity.previewPageReady = false;
                activity.commentController.previewCommentsReady = false;
                activity.commentController.previewCommentsScriptReady = false;
                activity.headerScrollController.webDocumentTopFreeSpacePx = 0;
                activity.webView.removeJavascriptInterface("HexEditor");
                if (isHexEditing()) {
                    activity.webView.addJavascriptInterface(activity.documentSessionController.new HexEditorBridge(), "HexEditor");
                }
                activity.webView.removeJavascriptInterface("MarkdownTasks");
                if (isPreviewActive() && activity.kind == Kind.MARKDOWN) {
                    activity.webView.addJavascriptInterface(activity.editorModeController.new MarkdownTasksBridge(),
                            "MarkdownTasks");
                }
                activity.webView.removeJavascriptInterface("TodoEditor");
                if (isPreviewActive() && activity.kind == Kind.TODO) {
                    activity.webView.addJavascriptInterface(activity.editorModeController.new TodoEditorBridge(), "TodoEditor");
                }
                activity.webView.removeJavascriptInterface("PreviewLinks");
                activity.webView.removeJavascriptInterface("RelatedImages");
                activity.webView.removeJavascriptInterface("PreviewComments");
                activity.discardRelatedImages();
                if (isPreviewActive() && activity.kind == Kind.MARKDOWN) {
                    activity.configureRelatedImages(activity.webView);
                    activity.webView.addJavascriptInterface(activity.editorModeController.new PreviewLinksBridge(), "PreviewLinks");
                }
                if (isPreviewActive() && (activity.kind == Kind.MARKDOWN || activity.kind == Kind.HTML
                        || activity.kind == Kind.PDF || activity.kind == Kind.IMAGE || activity.kind == Kind.FB2
                        || activity.kind == Kind.EPUB || activity.kind == Kind.DOCX || activity.kind == Kind.RTF
                        || activity.kind == Kind.COMIC)) {
                    activity.webView.addJavascriptInterface(activity.commentController.new PreviewCommentsBridge(), "PreviewComments");
                }
                String html;
                String baseUrl;
                if (isHexEditing()) {
                    html = PreviewHtml.hex(activity.draftBytes, activity.draftBytes.length, activity.darkTheme, true);
                    baseUrl = "file:///android_asset/";
                    activity.webView.loadDataWithBaseURL(baseUrl, html, "text/html", "UTF-8", null);
                } else if (htmlPage) {
                    html = activity.previewHtml != null ? activity.previewHtml
                            : (activity.previewText != null ? activity.previewText : activity.loaded.text);
                    if (activity.kind != Kind.HTML) html = activity.withWebHeaderHeightStyle(html);
                    if (activity.kind == Kind.EPUB) {
                        AppLog.log("EPUB", "loadData htmlLen=" + html.length()
                                + " base=" + activity.HTML_BASE_URL + " resetScroll=" + resetScroll);
                    }
                    activity.webView.loadDataWithBaseURL(activity.HTML_BASE_URL, html, "text/html",
                            "UTF-8", null);
                } else {
                    html = activity.withWebHeaderHeightStyle(activity.previewHtml);
                    baseUrl = isPreviewActive() && activity.kind == Kind.PDF
                            ? activity.PDF_PREVIEW_BASE_URL : "file:///android_asset/";
                    activity.webView.loadDataWithBaseURL(baseUrl, html, "text/html", "UTF-8", null);
                }
            }
            if (resetScroll) {
                activity.webView.scrollTo(0, 0);
            }
        } else {
            activity.progress.hideIndicator();
            activity.htmlPreviewActive = false;
            activity.htmlResourceRoot = null;
            if (activity.webView != null) {
                activity.webView.setVisibility(View.GONE);
            }
            activity.verticalScroll.setVisibility(View.VISIBLE);
            if (activity.syntaxEnabled && activity.highlightedText != null) {
                activity.contentView.setText(activity.highlightedText, TextView.BufferType.SPANNABLE);
            } else {
                activity.contentView.setText(activity.previewText != null ? activity.previewText : activity.loaded.text,
                        TextView.BufferType.SPANNABLE);
            }
            activity.contentView.setTextIsSelectable(true);
            if (resetScroll) {
                activity.verticalScroll.scrollTo(0, 0);
                activity.horizontalScroll.scrollTo(0, 0);
            }
            activity.searchController.refreshIfVisible();
        }
        if (resetScroll && activity.headerScrollController.headerHidden) {
            activity.showHeader();
        }
        activity.updateCommentOverlays();
        updateHeader();
        activity.todoPillController.updateVisibility();
    }

    boolean isNetworkAllowed() {
        return activity.allowExternalResources
                && activity.checkPermission(Manifest.permission.INTERNET,
                Process.myPid(), Process.myUid()) == PackageManager.PERMISSION_GRANTED;
    }

    boolean isPreviewActive() {
        if (activity.editing || activity.previewHtml == null || activity.loaded == null) {
            return false;
        }
        return true;
    }

    boolean isHexEditing() {
        return activity.editing && activity.loaded != null && activity.loaded.isBinary() && activity.draftBytes != null;
    }

    boolean showsTextEditor() {
        return activity.loaded != null && !activity.loaded.isBinary() && activity.savedEditorText != null && activity.editing;
    }

    void vibrateAudioButton() {
        try {
            android.os.Vibrator vibrator;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                android.os.VibratorManager manager =
                        (android.os.VibratorManager) activity.getSystemService(
                                android.content.Context.VIBRATOR_MANAGER_SERVICE);
                vibrator = manager != null ? manager.getDefaultVibrator() : null;
            } else {
                //noinspection deprecation
                vibrator = (android.os.Vibrator) activity.getSystemService(
                        android.content.Context.VIBRATOR_SERVICE);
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

    boolean isDotPreview() {
        return activity.kind == Kind.DOT && isPreviewActive();
    }

    void updateHeader() {
        activity.titleView.setText(activity.displayName != null ? activity.displayName : activity.getString(R.string.app_name));
        if (activity.imagePreviewController.isShowing()) {
            String label = activity.getString(R.string.image_preview);
            if (activity.imagePreviewController.title() != null && !activity.imagePreviewController.title().isEmpty()) {
                label += " · " + activity.imagePreviewController.title();
            }
            activity.subtitleView.setText(label);
            activity.subtitleView.setVisibility(View.VISIBLE);
            return;
        }
        if (activity.loaded != null) {
            activity.subtitleView.setText(buildSubtitle(activity.loaded));
            activity.subtitleView.setVisibility(View.VISIBLE);
        } else {
            activity.subtitleView.setVisibility(View.GONE);
        }
    }

    boolean canToggleMode() {
        if (activity.loaded == null || (activity.uri == null && activity.openedLocalFile == null)) return false;
        if (activity.loaded.isBinary()) {
            return activity.loadedEditable && (activity.kind == Kind.IMAGE || activity.kind == Kind.PDF);
        }
        return activity.previewHtml != null || activity.editing || activity.savedEditorText != null;
    }

    CharSequence buildSubtitle(TextLoader.Result result) {
        StringBuilder subtitle = new StringBuilder();
        if (result.isBinary()) {
            String binaryLabel = activity.kind == Kind.IMAGE && !isHexEditing()
                    ? activity.getString(R.string.image)
                    : activity.kind == Kind.PDF && !isHexEditing()
                            ? activity.getString(R.string.pdf)
                            : activity.kind == Kind.COMIC && !isHexEditing()
                                    ? activity.getString(R.string.comic) : activity.getString(R.string.binary);
            long shownSize = result.totalSize > 0 ? result.totalSize : result.bytesRead;
            subtitle.append(Util.formatBytes(shownSize)).append(" · ")
                    .append(binaryLabel);
            if (activity.isDirty() && !isPreviewActive()) {
                subtitle.append(" · ").append(activity.getString(R.string.unsaved));
            }
        } else {
            subtitle.append(result.lines).append(' ')
                    .append(activity.getString(result.lines == 1 ? R.string.line : R.string.lines));
            if (result.bytesRead > 0) {
                subtitle.append(" · ").append(Util.formatBytes(result.bytesRead));
            }
            if (result.charset != null) {
                subtitle.append(" · ").append(result.charset);
            }
            if (activity.syntaxEnabled && activity.language != SyntaxHighlighter.Language.PLAIN
                    && (activity.highlightedText != null || activity.kind == Kind.MARKDOWN
                    || activity.kind == Kind.HTML || activity.kind == Kind.DOT)) {
                subtitle.append(" · ").append(activity.language.label);
            }
            if (result.note != null) {
                subtitle.append(" · ").append(result.note);
            }
            if (activity.isDirty() && !isPreviewActive()) {
                subtitle.append(" · ").append(activity.getString(R.string.unsaved));
            }
        }
        if (activity.loading || !canToggleMode()) {
            return subtitle.toString();
        }
        if (subtitle.length() > 0) subtitle.append(" · ");
        int iconStart = subtitle.length();
        subtitle.append("\u00A0");
        SpannableStringBuilder spannable = new SpannableStringBuilder(subtitle.toString());
        Drawable icon = activity.getDrawable(activity.editing
                ? R.drawable.ic_edit : R.drawable.ic_preview);
        if (icon != null) {
            icon = icon.mutate();
            int iconSize = Math.max(1, Math.round(activity.subtitleView.getTextSize() * 1.2f));
            icon.setBounds(0, 0, iconSize, iconSize);
            icon.setTint(activity.color(R.color.accent));
            spannable.setSpan(new ImageSpan(icon, DynamicDrawableSpan.ALIGN_CENTER),
                    iconStart, iconStart + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        spannable.setSpan(new ClickableSpan() {
            @Override
            public void onClick(View widget) {
                activity.toggleEditor();
            }

            @Override
            public void updateDrawState(TextPaint ds) {
                ds.setColor(activity.color(R.color.accent));
                ds.setUnderlineText(false);
            }
        }, iconStart, iconStart + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return spannable;
    }

    void showError(String message) {
        activity.imagePreviewController.close();
        activity.adoptPdfSession(null);
        if (activity.ocrController != null) activity.ocrController.reset();
        activity.pageTotalPages = 0;
        activity.pageCurrentPage = 1;
        activity.clearDocumentWatch();
        activity.documentSession.pendingReloadPosition = null;
        activity.documentSession.pendingReloadKind = null;
        activity.documentSession.pendingWebAnchorScript = null;
        if (activity.searchController.isVisible()) activity.searchController.close();
        activity.todoDocumentController.clearPageFlags();
        activity.loading = false;
        activity.progress.hideIndicator();
        activity.verticalScroll.setVisibility(View.INVISIBLE);
        activity.banner.setVisibility(View.GONE);
        activity.errorBox.setVisibility(View.VISIBLE);
        activity.errorText.setText(message);
        activity.retryButton.setVisibility(activity.uri != null ? View.VISIBLE : View.GONE);
        activity.loaded = null;
        activity.savedEditorText = null;
        activity.draftBytes = null;
        activity.editing = false;
        activity.highlightedText = null;
        activity.previewHtml = null;
        activity.epubResourceRoot = null;
        activity.commentController.comments.clear();
        activity.updateCommentOverlays();
        activity.kind = Kind.TEXT;
        activity.previewLoaded = false;
        activity.previewPageReady = false;
        activity.zoomAnchorValid = false;
        activity.previewAnchorValid = false;
        if (activity.webView != null) {
            activity.webView.setVisibility(View.GONE);
        }
        activity.editorLayout.setVisibility(View.GONE);
        activity.updateEditorControls();
        activity.language = SyntaxHighlighter.Language.PLAIN;
        activity.resetHeader();
        updateHeader();
        activity.todoPillController.updateVisibility();
    }

}
