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

/** Document cache, history, reading positions and reload anchors. */
final class DocumentSessionController {

    private final ViewerActivity activity;

    DocumentSessionController(ViewerActivity activity) {
        this.activity = activity;
    }

    void saveCurrentDocumentMode() {
        if (activity.loaded == null || !activity.loadedEditable || activity.loaded.isBinary()) return;
        String key = activity.currentCommentKey();
        if (key == null || key.startsWith("shared:")) return;
        CommentStore.saveDocumentMode(activity, key, activity.editing);
    }

    void cacheCurrentDocumentIfClean() {
        if (activity.loaded == null || activity.loading || activity.isDirty()) return;
        String key = activity.currentCommentKey();
        if (key == null || key.startsWith("shared:")) return;
        CachedDocument cached = new CachedDocument();
        cached.result = activity.loaded;
        cached.language = activity.language;
        cached.highlighted = activity.highlightedText;
        cached.kind = activity.kind;
        cached.html = activity.previewHtml;
        cached.editable = activity.loadedEditable;
        cached.editing = activity.editing;
        cached.pdfSession = activity.pdfSession;
        cached.resourceRoot = activity.epubResourceRoot;
        cached.comicPageCount = activity.kind == Kind.COMIC ? activity.pageTotalPages : 0;
        cached.comicPage = activity.kind == Kind.COMIC ? activity.pageCurrentPage : 1;
        cached.contentHash = activity.currentDocumentHash;
        cached.comicPageFiles = activity.kind == Kind.COMIC
                ? new ArrayList<>(activity.comicPageFiles) : null;
        boolean usesWebView = activity.isPreviewActive() || activity.isHexEditing();
        if (usesWebView && activity.webView != null && activity.previewLoaded && activity.previewPageReady) {
            cached.webView = activity.webView;
            cached.previewLoaded = true;
            cached.previewPageReady = true;
            cached.previewCommentsReady = activity.commentController.previewCommentsReady;
            cached.previewCommentsScriptReady = activity.commentController.previewCommentsScriptReady;
            cached.webTopFreeSpacePx = activity.headerScrollController.webDocumentTopFreeSpacePx;
            cached.relatedImages = activity.relatedImages;
        }
        CachedDocument old = activity.documentSession.documentCache.put(key, cached);
        disposeCachedDocument(old, activity.webView, activity.pdfSession, activity.relatedImages);
        trimDocumentCache(key);
    }

    void disposeCachedDocument(CachedDocument cached, ObservableWebView activeView,
                                       PdfPreview.Session activeSession,
                                       RelatedImages activeRelated) {
        if (cached == null) return;
        if (cached.pdfSession != null && cached.pdfSession != activeSession
                && cached.pdfSession != activity.pdfSession) {
            activity.closeCachedPdfSession(cached.pdfSession);
        }
        if (cached.relatedImages != null && cached.relatedImages != activeRelated
                && cached.relatedImages != activity.relatedImages) {
            cached.relatedImages.disable();
        }
        if (cached.webView != null && cached.webView != activeView && cached.webView != activity.webView) {
            ObservableWebView view = cached.webView;
            cached.webView = null;
            view.stopLoading();
            if (view.getParent() instanceof ViewGroup) {
                ((ViewGroup) view.getParent()).removeView(view);
            }
            view.destroy();
        }
    }

    void trimDocumentCache(String currentKey) {
        while (activity.documentSession.documentCache.size() > activity.MAX_CACHED_DOCUMENTS) {
            String removeKey = null;
            for (String key : new ArrayList<>(activity.documentSession.documentCache.keySet())) {
                if (!key.equals(currentKey)) {
                    removeKey = key;
                    break;
                }
            }
            if (removeKey == null) break;
            CachedDocument removed = activity.documentSession.documentCache.remove(removeKey);
            disposeCachedDocument(removed, activity.webView, activity.pdfSession, activity.relatedImages);
        }
    }

    boolean isWebViewCached(ObservableWebView view) {
        if (view == null) return false;
        for (CachedDocument cached : activity.documentSession.documentCache.values()) {
            if (cached != null && cached.webView == view) return true;
        }
        return false;
    }

    boolean isRelatedImagesCached(RelatedImages bridge) {
        if (bridge == null) return false;
        for (CachedDocument cached : activity.documentSession.documentCache.values()) {
            if (cached != null && cached.relatedImages == bridge) return true;
        }
        return false;
    }

    void discardRelatedImages() {
        if (activity.relatedImages == null) return;
        if (!isRelatedImagesCached(activity.relatedImages)) {
            activity.relatedImages.disable();
        }
        activity.relatedImages = null;
    }

    void detachActiveWebViewForSwitch() {
        activity.cancelRestoreScrollAnimation();
        activity.documentSession.pendingWebScroll = false;
        activity.documentSession.pendingWebScrollSmooth = false;
        activity.documentSession.pendingWebAnchorScript = null;
        discardRelatedImages();
        if (activity.webView == null) return;
        ObservableWebView old = activity.webView;
        activity.webView = null;
        activity.previewLoaded = false;
        activity.previewPageReady = false;
        activity.commentController.previewCommentsReady = false;
        activity.commentController.previewCommentsScriptReady = false;
        if (old.getParent() instanceof ViewGroup) {
            ((ViewGroup) old.getParent()).removeView(old);
        }
        if (!isWebViewCached(old)) {
            old.stopLoading();
            old.destroy();
        }
    }

    boolean restoreCachedDocument(HistoryEntry historyEntry,
                                          File localFile, File root) {
        String key = historyEntry != null ? activity.historyEntryKey(historyEntry)
                : activity.documentKeyForFile(localFile);
        CachedDocument cached = key == null ? null : activity.documentSession.documentCache.get(key);
        if (cached == null || cached.result == null) return false;
        activity.documentSession.loadToken++;
        activity.loading = false;
        activity.clearDocumentWatch();
        activity.imagePreviewController.close();
        if (activity.searchController.isVisible()) activity.searchController.close();
        activity.todoDocumentController.clearPageFlags();
        if (historyEntry != null) {
            activity.documentSession.pendingRestore = historyEntry;
            activity.uri = historyEntry.uri;
            activity.openedLocalFile = historyEntry.openedLocalFile;
            activity.resolvedDocumentFile = historyEntry.resolvedDocumentFile;
            activity.displayName = historyEntry.displayName;
            activity.relatedDirHint = historyEntry.relatedDirHint;
        } else {
            activity.documentSession.pendingRestore = null;
            activity.uri = null;
            activity.openedLocalFile = localFile;
            activity.resolvedDocumentFile = null;
            activity.displayName = localFile == null ? activity.getString(R.string.default_file_name)
                    : localFile.getName();
            activity.relatedDirHint = null;
            activity.allowMarkdownPreview = true;
        }
        activity.restoredDraft = null;
        activity.restoredSourceHash = null;
        activity.restoredConflict = false;
        activity.loadedFallbackCopy = null;
        activity.allowExternalResources = activity.externalResourcesController.isPersisted();
        activity.documentSession.pendingCachedRestore = cached;
        activity.documentSession.pendingCachedEditingMode = cached.editing;
        activity.headerScrollController.webDocumentTopFreeSpacePx = cached.webTopFreeSpacePx;
        activity.resetHeader();
        activity.bind(cached.result, cached.language, cached.highlighted, cached.kind,
                cached.html, cached.editable, false, cached.pdfSession,
                cached.resourceRoot, cached.comicPageCount, cached.comicPage,
                cached.comicPageFiles, cached.contentHash);
        activity.documentSession.pendingCachedRestore = null;
        activity.documentSession.pendingCachedEditingMode = null;
        return true;
    }

    HistoryEntry captureHistoryEntry() {
        int mode = 0;
        int scrollX = 0;
        int scrollY = 0;
        if (activity.webView != null && activity.webView.getVisibility() == View.VISIBLE
                && (activity.isPreviewActive() || activity.isHexEditing())) {
            mode = 1;
            scrollX = activity.webView.getScrollX();
            scrollY = activity.webView.getScrollY();
        } else if (activity.editorLayout.getVisibility() == View.VISIBLE && activity.showsTextEditor()) {
            mode = 2;
            scrollX = activity.editor.getScrollX();
            scrollY = activity.editor.getScrollY();
        } else {
            scrollX = activity.horizontalScroll.getScrollX();
            scrollY = activity.verticalScroll.getScrollY();
        }
        return new HistoryEntry(activity.uri, activity.openedLocalFile, activity.resolvedDocumentFile, activity.displayName,
                activity.relatedDirHint, scrollX, scrollY, mode);
    }

    void saveReadingPosition() {
        if (activity.loaded == null || activity.loading || activity.destroyed) return;
        String key = activity.currentCommentKey();
        if (key == null) return;
        if (activity.kind == Kind.EPUB && activity.documentSession.pendingEpubRestorePosition != null) {
            AppLog.log("EPUB", "activity.save skipped key=" + key
                    + " reason=pendingRestoreFinalize generation="
                    + activity.documentSession.restoreScrollGeneration);
            return;
        }
        ScrollState fallback = activity.captureReloadScrollState();
        if (fallback == null) {
            if (activity.kind == Kind.EPUB) {
                AppLog.log("EPUB", "activity.save skipped key=" + key + " reason=noScrollState");
            }
            return;
        }
        ReloadPosition position = activity.captureReloadPosition(fallback, null);
        if (position == null) return;
        String data = ReloadPositionCodec.serialize(position);
        if (data != null) CommentStore.saveDocumentPosition(activity, key, data);
        if (activity.kind == Kind.EPUB) {
            AppLog.log("EPUB", "activity.save fallback key=" + key
                    + " mode=" + fallback.mode + " x=" + fallback.x + " y=" + fallback.y
                    + " saved=" + (data != null)
                    + " web=" + (activity.webView != null)
                    + " activity.previewLoaded=" + activity.previewLoaded
                    + " activity.previewPageReady=" + activity.previewPageReady
                    + " pendingAnchor=" + (activity.documentSession.pendingWebAnchorScript != null)
                    + " pendingFinalize=" + (activity.documentSession.pendingEpubRestorePosition != null)
                    + " smooth=" + activity.documentSession.smoothWebRestoreActive
                    + " generation=" + activity.documentSession.restoreScrollGeneration);
        }
        if (fallback.mode == 1 && activity.webView != null) {
            final String savedKey = key;
            final ReloadPosition base = position;
            final int saveToken = activity.documentSession.loadToken;
            final boolean epubSave = activity.kind == Kind.EPUB;
            final ObservableWebView saveView = activity.webView;
            try {
                saveView.evaluateJavascript(ReloadAnchorScripts.CAPTURE, value -> {
                    String anchor = DocumentSupport.decodeEvaluateString(value);
                    if (epubSave) {
                        AppLog.log("EPUB", "activity.save anchor capture token=" + saveToken
                                + "/" + activity.documentSession.loadToken + " kindNow=" + activity.kind
                                + " currentView=" + (activity.webView == saveView)
                                + " key=" + savedKey
                                + " savedKeyNow=" + activity.currentCommentKey()
                                + " anchor=" + DocumentSupport.summarizeWebAnchor(anchor));
                    }
                    if (anchor == null) return;
                    String updated = ReloadPositionCodec.serialize(base.withWebAnchor(anchor));
                    if (updated != null) {
                        CommentStore.saveDocumentPosition(
                                activity.getApplicationContext(), savedKey, updated);
                        if (epubSave) {
                            AppLog.log("EPUB", "activity.save anchor written key=" + savedKey
                                    + " anchor=" + DocumentSupport.summarizeWebAnchor(anchor));
                        }
                    }
                });
            } catch (Exception e) {
                if (epubSave) {
                    AppLog.log("EPUB", "activity.save anchor capture error=" + e);
                }
                // The page may already be activity.destroyed; the simple scroll offset is enough.
            }
        }
    }

    void restoreSavedReadingPosition() {
        String key = activity.currentCommentKey();
        if (key == null) return;
        String rawSaved = CommentStore.loadDocumentPosition(activity, key);
        ReloadPosition saved = ReloadPositionCodec.parse(rawSaved);
        boolean epub = activity.kind == Kind.EPUB;
        if (epub) {
            AppLog.log("EPUB", "restore lookup key=" + key
                    + " found=" + (rawSaved != null && !rawSaved.isEmpty())
                    + " rawLen=" + (rawSaved == null ? 0 : rawSaved.length())
                    + " parsed=" + (saved != null && saved.fallback != null)
                    + " rawHead=" + (rawSaved == null ? ""
                    : rawSaved.substring(0, Math.min(180, rawSaved.length()))));
        }
        if (saved == null || saved.fallback == null) return;
        int currentMode = activity.showsTextEditor() ? 2
                : (activity.webView != null && activity.webView.getVisibility() == View.VISIBLE
                && (activity.isPreviewActive() || activity.isHexEditing())) ? 1 : 0;
        ScrollState state = saved.fallback;
        if (state.mode != currentMode) {
            if ((state.mode == 0 || state.mode == 2)
                    && (currentMode == 0 || currentMode == 2)) {
                state = new ScrollState(currentMode, state.x, state.y);
                saved = new ReloadPosition(state, saved.textSnippet,
                        saved.oldTextOffset, saved.oldTextLength,
                        saved.lineDelta, saved.webAnchorJson);
                if (epub) {
                    AppLog.log("EPUB", "restore mode remap from=" + state.mode
                            + " to=" + currentMode);
                }
            } else {
                if (epub) {
                    AppLog.log("EPUB", "restore skipped modeMismatch savedMode="
                            + state.mode + " currentMode=" + currentMode);
                }
                return;
            }
        }
        if (activity.kind == Kind.PDF && currentMode == 1) {
            int targetPage = DocumentSupport.pdfPageFromWebAnchor(saved.webAnchorJson);
            if (targetPage > 0) activity.prewarmPdfPage(targetPage);
        }
        if (state.y > activity.dp(2)) {
            activity.hideHeaderInstantlyForPositionRestore(
                    currentMode == 1 && saved.webAnchorJson != null ? 2200 : 1200);
        }
        boolean smooth = activity.documentSession.pendingCachedRestore == null && !activity.isLargeDocument()
                && activity.kind != Kind.PDF;
        if (epub) {
            AppLog.log("EPUB", "restore apply currentMode=" + currentMode
                    + " x=" + state.x + " y=" + state.y + " smooth=" + smooth
                    + " cached=" + (activity.documentSession.pendingCachedRestore != null)
                    + " large=" + activity.isLargeDocument()
                    + " activity.previewLoaded=" + activity.previewLoaded
                    + " activity.previewPageReady=" + activity.previewPageReady
                    + " web=" + (activity.webView != null)
                    + " anchor=" + DocumentSupport.summarizeWebAnchor(saved.webAnchorJson));
        }
        if (currentMode == 1) {
            if (saved.webAnchorJson != null && !saved.webAnchorJson.isEmpty()) {
                applyReloadWebAnchor(saved, smooth);
            } else {
                activity.restoreScrollState(state, smooth);
            }
        } else if (saved.textSnippet != null && !saved.textSnippet.isEmpty()) {
            applyReloadTextAnchor(saved, smooth);
        } else {
            activity.restoreScrollState(state, smooth);
        }
    }

    void schedulePendingScrollRestore() {
        final int generation = activity.documentSession.restoreScrollGeneration;
        if (activity.kind == Kind.EPUB) {
            AppLog.log("EPUB", "schedulePendingRestore hasHistory=" + (activity.documentSession.pendingRestore != null)
                    + " historyY=" + (activity.documentSession.pendingRestore == null ? -1 : activity.documentSession.pendingRestore.scrollY)
                    + " hasReload=" + (activity.documentSession.pendingReloadPosition != null)
                    + " reloadY=" + (activity.documentSession.pendingReloadPosition == null
                    || activity.documentSession.pendingReloadPosition.fallback == null ? -1
                    : activity.documentSession.pendingReloadPosition.fallback.y)
                    + " activity.previewLoaded=" + activity.previewLoaded
                    + " activity.previewPageReady=" + activity.previewPageReady);
        }
        final HistoryEntry restore = activity.documentSession.pendingRestore;
        if (restore != null) {
            activity.documentSession.pendingRestore = null;
            if (restore.scrollY > 0) {
                activity.hideHeaderInstantlyForPositionRestore(1200);
            }
            if (restore.mode == 1 && activity.webView != null) {
                activity.documentSession.pendingWebScrollX = restore.scrollX;
                activity.documentSession.pendingWebScrollY = restore.scrollY;
                activity.documentSession.pendingWebScroll = true;
                activity.documentSession.pendingWebScrollSmooth = false;
                Runnable apply = () -> {
                    if (generation != activity.documentSession.restoreScrollGeneration) return;
                    applyPendingWebScroll();
                };
                activity.webView.postDelayed(apply, 120L);
                activity.webView.postDelayed(apply, 450L);
                activity.webView.postDelayed(() -> {
                    if (generation != activity.documentSession.restoreScrollGeneration) return;
                    applyPendingWebScroll();
                    activity.documentSession.pendingWebScroll = false;
                }, 900L);
            } else if (restore.mode == 2) {
                Runnable apply = () -> {
                    if (generation != activity.documentSession.restoreScrollGeneration) return;
                    activity.editor.scrollTo(restore.scrollX, restore.scrollY);
                };
                activity.editor.post(apply);
                activity.editor.postDelayed(apply, 120L);
            } else {
                Runnable apply = () -> {
                    if (generation != activity.documentSession.restoreScrollGeneration) return;
                    activity.horizontalScroll.scrollTo(restore.scrollX, 0);
                    activity.verticalScroll.scrollTo(0, restore.scrollY);
                };
                activity.verticalScroll.post(apply);
                activity.verticalScroll.postDelayed(apply, 120L);
            }
        }
        final ReloadPosition reloadPosition = activity.documentSession.pendingReloadPosition;
        final Kind reloadKind = activity.documentSession.pendingReloadKind;
        activity.documentSession.pendingReloadPosition = null;
        activity.documentSession.pendingReloadKind = null;
        if (reloadPosition != null && reloadKind == activity.kind
                && isReloadScrollStateApplicable(reloadPosition.fallback)) {
            boolean meaningful = reloadPosition.fallback.y > activity.dp(2);
            if (meaningful) {
                activity.hideHeaderInstantlyForPositionRestore(
                        reloadPosition.fallback.mode == 1
                                && reloadPosition.webAnchorJson != null ? 2200 : 1200);
            }
            if (reloadPosition.fallback.mode == 1) {
                if (reloadPosition.webAnchorJson != null) {
                    applyReloadWebAnchor(reloadPosition);
                } else {
                    activity.restoreScrollState(reloadPosition.fallback);
                }
            } else if (reloadPosition.textSnippet != null) {
                applyReloadTextAnchor(reloadPosition);
            } else {
                activity.restoreScrollState(reloadPosition.fallback);
            }
        }
    }

    boolean isReloadScrollStateApplicable(ScrollState state) {
        if (state == null) return false;
        if (state.mode == 1) {
            return activity.previewLoaded && activity.webView != null
                    && activity.webView.getVisibility() == View.VISIBLE
                    && (activity.isPreviewActive() || activity.isHexEditing());
        }
        if (state.mode == 2) {
            return activity.editorLayout != null && activity.editorLayout.getVisibility() == View.VISIBLE
                    && activity.showsTextEditor();
        }
        return !activity.showsTextEditor() && !activity.isPreviewActive() && !activity.isHexEditing();
    }

    void scheduleEpubRestoreFinalize(final ObservableWebView target,
                                             final int generation) {
        final ReloadPosition position = activity.documentSession.pendingEpubRestorePosition;
        if (activity.kind != Kind.EPUB || target == null || position == null
                || position.webAnchorJson == null) {
            return;
        }
        final boolean smooth = activity.documentSession.pendingEpubRestoreSmooth;
        final String script = smooth
                ? ReloadAnchorScripts.applySmooth(position.webAnchorJson)
                : ReloadAnchorScripts.apply(position.webAnchorJson);
        final long[] delays = {0L, 250L, 700L, 1400L};
        for (final long delay : delays) {
            target.postDelayed(() -> {
                if (activity.destroyed || activity.kind != Kind.EPUB || activity.webView != target
                        || generation != activity.documentSession.restoreScrollGeneration
                        || activity.documentSession.pendingEpubRestorePosition != position) {
                    return;
                }
                if (activity.isDocumentUserScrollActive()) {
                    AppLog.log("EPUB", "restore finalize cancelled by user delay="
                            + delay + " gen=" + generation);
                    activity.documentSession.pendingEpubRestorePosition = null;
                    activity.documentSession.pendingEpubRestoreSmooth = false;
                    activity.documentSession.pendingEpubRestoreLayoutReady = false;
                    return;
                }
                AppLog.log("EPUB", "restore finalize apply delay=" + delay
                        + " gen=" + generation + " smooth=" + smooth
                        + " viewY=" + target.getScrollY()
                        + " viewRange=" + target.contentScrollRange());
                target.evaluateJavascript(script, value -> {
                    if (activity.destroyed) return;
                    AppLog.log("EPUB", "restore finalize result delay=" + delay
                            + " value=" + value + " gen=" + generation
                            + "/" + activity.documentSession.restoreScrollGeneration
                            + " pending=" + (activity.documentSession.pendingEpubRestorePosition == position));
                    activity.logEpubDiagnostics(target, "finalize+" + delay, generation);
                    activity.refreshEpubPageControlFromView();
                });
            }, delay);
        }
        target.postDelayed(() -> {
            if (activity.destroyed || activity.kind != Kind.EPUB
                    || activity.documentSession.pendingEpubRestorePosition != position) {
                return;
            }
            activity.documentSession.pendingEpubRestorePosition = null;
            activity.documentSession.pendingEpubRestoreSmooth = false;
            activity.documentSession.pendingEpubRestoreLayoutReady = false;
            AppLog.log("EPUB", "restore finalize complete gen=" + generation
                    + " viewY=" + target.getScrollY()
                    + " viewRange=" + target.contentScrollRange());
            activity.refreshEpubPageControlFromView();
        }, 2000L);
    }

    void onEpubRestoreLayoutReady(final ObservableWebView target) {
        if (activity.kind != Kind.EPUB || target == null
                || activity.documentSession.pendingEpubRestorePosition == null
                || activity.documentSession.pendingEpubRestoreLayoutReady) {
            return;
        }
        if (activity.webView != target || activity.destroyed) return;
        activity.documentSession.pendingEpubRestoreLayoutReady = true;
        final int generation = activity.documentSession.restoreScrollGeneration;
        AppLog.log("EPUB", "restore layout ready gen=" + generation
                + " smooth=" + activity.documentSession.pendingEpubRestoreSmooth
                + " viewY=" + target.getScrollY()
                + " viewRange=" + target.contentScrollRange());
        scheduleEpubRestoreFinalize(target, generation);
    }

    void applyReloadWebAnchor(final ReloadPosition position) {
        applyReloadWebAnchor(position, false);
    }

    void applyReloadWebAnchor(final ReloadPosition position, final boolean smooth) {
        if (activity.webView == null || position == null || position.webAnchorJson == null) {
            if (activity.kind == Kind.EPUB) {
                AppLog.log("EPUB", "anchor skipped web=" + (activity.webView != null)
                        + " position=" + (position != null)
                        + " anchor=" + (position == null ? "none"
                        : DocumentSupport.summarizeWebAnchor(position.webAnchorJson)));
            }
            if (position != null) activity.restoreScrollState(position.fallback, smooth);
            return;
        }
        final int generation = activity.documentSession.restoreScrollGeneration;
        if (activity.kind == Kind.EPUB) {
            activity.documentSession.pendingEpubRestorePosition = position;
            activity.documentSession.pendingEpubRestoreSmooth = smooth;
            activity.documentSession.pendingEpubRestoreLayoutReady = false;
            activity.documentSession.pendingWebAnchorScript = null;
            AppLog.log("EPUB", "anchor deferred gen=" + generation
                    + " smooth=" + smooth + " fallbackY=" + position.fallback.y
                    + " activity.previewLoaded=" + activity.previewLoaded
                    + " activity.previewPageReady=" + activity.previewPageReady
                    + " commentsReady=" + activity.commentController.previewCommentsReady
                    + " commentsScriptReady=" + activity.commentController.previewCommentsScriptReady
                    + " anchor=" + DocumentSupport.summarizeWebAnchor(position.webAnchorJson));
            if (activity.previewLoaded && activity.previewPageReady && activity.commentController.previewCommentsReady
                    && activity.commentController.previewCommentsScriptReady) {
                final ObservableWebView target = activity.webView;
                activity.webView.post(() -> onEpubRestoreLayoutReady(target));
            }
            return;
        }
        final String script = smooth
                ? ReloadAnchorScripts.applySmooth(position.webAnchorJson)
                : ReloadAnchorScripts.apply(position.webAnchorJson);
        activity.documentSession.pendingWebAnchorScript = script;
        if (smooth) activity.documentSession.smoothWebRestoreActive = true;
        final boolean pdfAnchor = activity.kind == Kind.PDF;
        final Runnable apply = () -> {
            if (generation != activity.documentSession.restoreScrollGeneration) {
                if (activity.kind == Kind.EPUB) {
                    AppLog.log("EPUB", "anchor apply skipped generation=" + generation
                            + "/" + activity.documentSession.restoreScrollGeneration);
                }
                return;
            }
            if (activity.destroyed || activity.webView == null || activity.documentSession.pendingWebAnchorScript != script) {
                if (activity.kind == Kind.EPUB) {
                    AppLog.log("EPUB", "anchor apply skipped activity.destroyed=" + activity.destroyed
                            + " web=" + (activity.webView != null)
                            + " pending=" + (activity.documentSession.pendingWebAnchorScript == script));
                }
                return;
            }
            if (!(activity.isPreviewActive() || activity.isHexEditing())) {
                if (activity.kind == Kind.EPUB) {
                    AppLog.log("EPUB", "anchor apply skipped previewInactive");
                }
                return;
            }
            final ObservableWebView target = activity.webView;
            if (activity.kind == Kind.EPUB) {
                AppLog.log("EPUB", "anchor apply gen=" + generation
                        + " ready=" + activity.previewPageReady
                        + " viewY=" + target.getScrollY()
                        + " viewRange=" + target.contentScrollRange());
            }
            target.evaluateJavascript(script, value -> {
                if (activity.kind == Kind.EPUB) {
                    AppLog.log("EPUB", "anchor result value=" + value
                            + " gen=" + generation + "/" + activity.documentSession.restoreScrollGeneration
                            + " pending=" + (activity.documentSession.pendingWebAnchorScript == script)
                            + " currentView=" + (activity.webView == target));
                    activity.logEpubDiagnostics(target, "anchorResult", generation);
                }
                if (pdfAnchor && value != null && "true".equals(value.trim())
                        && generation == activity.documentSession.restoreScrollGeneration
                        && activity.documentSession.pendingWebAnchorScript == script) {
                    activity.documentSession.pendingWebAnchorScript = null;
                }
            });
        };
        activity.webView.post(apply);
        activity.webView.postDelayed(apply, 120L);
        activity.webView.postDelayed(apply, 350L);
        activity.webView.postDelayed(apply, 700L);
        activity.webView.postDelayed(apply, 1200L);
        activity.webView.postDelayed(() -> {
            if (generation != activity.documentSession.restoreScrollGeneration) return;
            if (activity.documentSession.pendingWebAnchorScript == script) {
                if (activity.kind == Kind.EPUB) {
                    AppLog.log("EPUB", "anchor final apply gen=" + generation);
                }
                apply.run();
                activity.documentSession.pendingWebAnchorScript = null;
            }
        }, 1800L);
    }

    void applyReloadTextAnchor(final ReloadPosition position) {
        applyReloadTextAnchor(position, false);
    }

    void applyReloadTextAnchor(final ReloadPosition position, final boolean smooth) {
        if (position == null || position.fallback == null) return;
        final int mode = position.fallback.mode;
        final TextView view = mode == 2 ? activity.editor : activity.contentView;
        if (!smooth && activity.isLargeDocument()) {
            activity.applyReloadTextAnchorInstant(position, view);
            return;
        }
        if (smooth) {
            final int[] attempts = {0};
            final int generation = activity.documentSession.restoreScrollGeneration;
            final Runnable[] task = new Runnable[1];
            task[0] = () -> {
                if (activity.destroyed || activity.loaded == null || generation != activity.documentSession.restoreScrollGeneration) return;
                if (mode == 2 && !activity.showsTextEditor()) return;
                if (mode == 0 && (activity.showsTextEditor() || activity.isPreviewActive() || activity.isHexEditing())) return;
                if (view.getLayout() == null || view.getText() == null) {
                    if (++attempts[0] < 12) {
                        view.postDelayed(task[0], 50L);
                    } else {
                        applyReloadTextAnchorNow(position, view);
                    }
                    return;
                }
                int targetY = resolveReloadTextTarget(position, view);
                int startY = mode == 2 ? activity.editor.getScrollY() : activity.verticalScroll.getScrollY();
                activity.animateRestoreScroll(new ScrollState(mode, position.fallback.x, targetY),
                        activity.restoreScrollDuration(targetY - startY));
            };
            view.postDelayed(task[0], 60L);
            return;
        }
        final int generation = activity.documentSession.restoreScrollGeneration;
        final Runnable apply = () -> {
            if (generation != activity.documentSession.restoreScrollGeneration) return;
            applyReloadTextAnchorNow(position, view);
        };
        view.post(apply);
        view.postDelayed(apply, 120L);
        view.postDelayed(apply, 350L);
    }

    int resolveReloadTextTarget(ReloadPosition position, TextView view) {
        final int mode = position.fallback.mode;
        Layout layout = view.getLayout();
        CharSequence content = view.getText();
        if (layout == null || content == null) return position.fallback.y;
        int targetY = -1;
        if (position.textSnippet != null && !position.textSnippet.isEmpty()) {
            int newOffset = ReloadPositionCodec.findReloadTextMatch(content.toString(), position.textSnippet,
                    position.oldTextOffset, position.oldTextLength);
            if (newOffset >= 0) {
                int safeOffset = Math.min(newOffset, Math.max(0, content.length() - 1));
                int line = layout.getLineForOffset(safeOffset);
                int textTop = mode == 2
                        ? view.getTotalPaddingTop()
                        : activity.horizontalScroll.getTop() + activity.contentView.getTop()
                                + activity.contentView.getTotalPaddingTop();
                targetY = layout.getLineTop(line) + position.lineDelta + textTop;
            }
        }
        if (targetY < 0) targetY = position.fallback.y;
        if (mode == 2) {
            int maxY = Math.max(0, layout.getHeight() + view.getTotalPaddingTop()
                    + view.getTotalPaddingBottom() - view.getHeight());
            targetY = Math.max(0, Math.min(maxY, targetY));
        }
        return targetY;
    }

    void applyReloadTextAnchorNow(ReloadPosition position, TextView view) {
        if (activity.destroyed || activity.loaded == null) return;
        final int mode = position.fallback.mode;
        if (mode == 2 && !activity.showsTextEditor()) return;
        if (mode == 0 && (activity.showsTextEditor() || activity.isPreviewActive() || activity.isHexEditing())) return;
        Layout layout = view.getLayout();
        CharSequence content = view.getText();
        if (layout == null || content == null) return;
        int targetY = resolveReloadTextTarget(position, view);
        activity.applyRestoreScroll(mode, position.fallback.x, targetY);
    }

    void applyPendingWebScroll() {
        if (!activity.documentSession.pendingWebScroll || activity.webView == null || activity.loaded == null) return;
        if (activity.kind == Kind.EPUB) {
            AppLog.log("EPUB", "activity.documentSession.pendingWebScroll apply x=" + activity.documentSession.pendingWebScrollX
                    + " y=" + activity.documentSession.pendingWebScrollY + " smooth=" + activity.documentSession.pendingWebScrollSmooth
                    + " previewReady=" + activity.previewPageReady
                    + " viewY=" + activity.webView.getScrollY()
                    + " viewRange=" + activity.webView.contentScrollRange());
        }
        activity.clearDocumentUserScrollState();
        if (activity.documentSession.pendingWebScrollSmooth) {
            if (!(activity.isPreviewActive() || activity.isHexEditing())) return;
            if (!activity.previewPageReady) return;
            try {
                activity.webView.evaluateJavascript(ReloadAnchorScripts.smoothScrollTo(
                        activity.documentSession.pendingWebScrollX, activity.documentSession.pendingWebScrollY), null);
            } catch (Exception ignored) {
                // Fall back to absolute scroll below if the page is unavailable.
                activity.webView.scrollTo(activity.documentSession.pendingWebScrollX, activity.documentSession.pendingWebScrollY);
            }
            return;
        }
        activity.webView.scrollTo(activity.documentSession.pendingWebScrollX, activity.documentSession.pendingWebScrollY);
    }

    void navigateBackInHistory() {
        if (activity.documentSession.history.isEmpty() || activity.isTransitionAnimating()) return;
        HistoryEntry entry = activity.documentSession.history.remove(activity.documentSession.history.size() - 1);
        String targetKey = activity.historyEntryKey(entry);
        saveReadingPosition();
        cacheCurrentDocumentIfClean();
        saveCurrentDocumentMode();
        activity.runBackNavigation(() -> {
            detachActiveWebViewForSwitch();
            CachedDocument cached = targetKey == null ? null : activity.documentSession.documentCache.get(targetKey);
            if (cached != null && restoreCachedDocument(entry, null, null)) {
                return;
            }
            activity.hasExternalReferences = false;
            activity.documentSession.pendingRestore = entry;
            activity.uri = entry.uri;
            activity.openedLocalFile = entry.openedLocalFile;
            activity.resolvedDocumentFile = entry.resolvedDocumentFile;
            activity.displayName = entry.displayName;
            activity.relatedDirHint = entry.relatedDirHint;
            activity.restoredDraft = null;
            activity.restoredSourceHash = null;
            activity.restoredConflict = false;
            activity.editing = false;
            activity.allowExternalResources = activity.externalResourcesController.isPersisted();
            activity.resetHeader();
            activity.loadFile();
        });
    }

    void startLocalDocument(File file, File root) {
        activity.hasExternalReferences = false;
        activity.openedLocalFile = file;
        activity.resolvedDocumentFile = null;
        activity.relatedDirHint = null;
        activity.uri = null;
        activity.restoredDraft = null;
        activity.restoredSourceHash = null;
        activity.restoredConflict = false;
        activity.displayName = file.getName();
        activity.allowMarkdownPreview = true;
        activity.allowExternalResources = activity.externalResourcesController.isPersisted();
        activity.resetHeader();
        activity.loadFile();
    }

    public final class HexEditorBridge {
        @JavascriptInterface
        public void request(int offset, boolean ascii, boolean insert) {
            activity.runOnUiThread(() -> {
                if (!activity.isHexEditing() || activity.saving || offset < 0
                        || offset > activity.draftBytes.length || (!insert && offset == activity.draftBytes.length)) {
                    return;
                }
                activity.showByteEditor(offset, ascii, insert);
            });
        }
    }

}
