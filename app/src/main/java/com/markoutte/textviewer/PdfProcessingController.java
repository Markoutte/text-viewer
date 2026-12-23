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

/** PDF session lifecycle, text-layer batches and processing progress reporting. */
final class PdfProcessingController {

    private final ViewerActivity activity;

    PdfProcessingController(ViewerActivity activity) {
        this.activity = activity;
    }

    void adoptPdfSession(PdfPreview.Session next) {
        if (activity.pdfSession != null && activity.pdfSession != next) {
            PdfPreview.Session old = activity.pdfSession;
            activity.pdfSession = null;
            if (!isPdfSessionCached(old)) {
                old.close();
                PdfPreview.deleteDirectory(old.pageDir);
            }
        }
        activity.pdfSession = next;
        activity.pageTotalPages = next == null ? 0 : next.getPageCount();
        if (next != null && activity.pageTotalPages > 0) {
            activity.pageCurrentPage = Math.max(1,
                    Math.min(activity.pageTotalPages, next.getPriorityPage() + 1));
        } else {
            activity.pageCurrentPage = 1;
        }
        activity.pageControlDragging = false;
        activity.pdfPriorityPage = activity.pageCurrentPage;
        activity.appliedPdfTextPages.clear();
        activity.pdfProgressCompleteLogged = false;
        activity.pdfTextUiScheduled = false;
        activity.pdfTextRefreshScheduled = false;
        activity.pdfTextSelectionActive = false;
        if (activity.contentArea != null) {
            activity.contentArea.removeCallbacks(activity.pdfSelectionExtractionResume);
            activity.contentArea.removeCallbacks(activity.pdfTextUiRunnable);
            activity.contentArea.removeCallbacks(activity.pdfTextRefreshRunnable);
        }
        if (next != null) {
            next.setTextListener(session -> activity.runOnUiThread(() -> {
                if (activity.destroyed || activity.pdfSession != session || activity.kind != Kind.PDF) return;
                if (!activity.pdfTextUiScheduled) {
                    activity.pdfTextUiScheduled = true;
                    if (activity.contentArea != null) {
                        activity.contentArea.postDelayed(activity.pdfTextUiRunnable, 120L);
                    } else {
                        activity.pdfTextUiRunnable.run();
                    }
                }
            }));
        }
    }

    void maybeLoadPdfVisibleImages() {
        if (activity.kind != Kind.PDF || activity.webView == null || !activity.isPreviewActive()
                || !activity.previewPageReady) {
            return;
        }
        final ObservableWebView target = activity.webView;
        boolean restoring = activity.documentSession.pendingWebScroll || activity.documentSession.pendingWebAnchorScript != null;
        long delay = restoring ? 140L : 40L;
        target.postDelayed(() -> {
            if (activity.destroyed || activity.webView != target || activity.kind != Kind.PDF
                    || !activity.isPreviewActive()) {
                return;
            }
            try {
                target.evaluateJavascript(
                        "window.__appPdfLoadVisibleImages && window.__appPdfLoadVisibleImages()",
                        null);
            } catch (Exception ignored) {
                // Page may already be gone.
            }
        }, delay);
    }

    void schedulePdfTextRefresh(PdfPreview.Session session) {
        if (activity.destroyed || activity.pdfSession != session) return;
        if (activity.pdfTextRefreshScheduled) return;
        activity.pdfTextRefreshScheduled = true;
        if (activity.contentArea != null) {
            activity.contentArea.postDelayed(activity.pdfTextRefreshRunnable, 280L);
        } else {
            activity.pdfTextRefreshRunnable.run();
        }
    }

    void maybeApplyPdfTextLayers() {
        if (activity.kind != Kind.PDF || activity.pdfSession == null || activity.webView == null
                || !activity.isPreviewActive() || !activity.previewPageReady
                || activity.pdfTextSelectionActive) {
            return;
        }
        final PdfPreview.Session session = activity.pdfSession;
        List<PdfTextExtractor.PageText> pages = session.getPageTexts();
        if (pages == null || pages.isEmpty() || activity.webView == null) return;
        try {
            final int maxLayers = 6;
            List<JSONObject> layers = new ArrayList<>();
            int total = pages.size();
            int priorityPage = activity.pdfPriorityPage;
            if (priorityPage > 0) {
                int center = priorityPage - 1;
                int start = Math.max(0, center - 3);
                int end = Math.min(total, center + 4);
                collectPdfTextLayers(pages, start, end, maxLayers, layers);
            }
            if (layers.size() < maxLayers) {
                collectPdfTextLayers(pages, 0, total, maxLayers, layers);
            }
            boolean more = hasUnappliedPdfTextPages(pages);
            if (layers.isEmpty()) {
                if (more) scheduleNextPdfTextBatch();
                return;
            }
            JSONArray chunk = new JSONArray();
            for (int i = 0; i < layers.size(); i++) chunk.put(layers.get(i));
            activity.webView.evaluateJavascript(
                    "window.__appSetPdfTextLayers && window.__appSetPdfTextLayers("
                            + chunk.toString() + ")", null);
            if (more) {
                scheduleNextPdfTextBatch();
            } else {
                schedulePdfTextRefresh(session);
            }
        } catch (Exception ignored) {
            // Text layer injection is an enhancement.
        }
    }

    void collectPdfTextLayers(List<PdfTextExtractor.PageText> pages,
                                      int start, int end, int maxLayers,
                                      List<JSONObject> layers) throws Exception {
        for (int i = start; i < end && layers.size() < maxLayers; i++) {
            PdfTextExtractor.PageText pageText = pages.get(i);
            if (pageText == null) continue;
            int pageNumber = i + 1;
            if (activity.appliedPdfTextPages.contains(pageNumber)) continue;
            activity.appliedPdfTextPages.add(pageNumber);
            String layerHtml = PreviewHtml.pdfTextLayerHtml(pageText);
            if (layerHtml == null || layerHtml.isEmpty()) continue;
            JSONObject item = new JSONObject();
            item.put("page", pageNumber);
            item.put("html", layerHtml);
            layers.add(item);
        }
    }

    boolean hasUnappliedPdfTextPages(List<PdfTextExtractor.PageText> pages) {
        for (int i = 0; i < pages.size(); i++) {
            if (pages.get(i) != null && !activity.appliedPdfTextPages.contains(i + 1)) {
                return true;
            }
        }
        return false;
    }

    void scheduleNextPdfTextBatch() {
        if (activity.destroyed || activity.pdfTextUiScheduled) return;
        activity.pdfTextUiScheduled = true;
        if (activity.contentArea != null) {
            activity.contentArea.postDelayed(activity.pdfTextUiRunnable, 35L);
        } else {
            activity.pdfTextUiRunnable.run();
        }
    }

    void startProcessingProgressPoller() {
        if (activity.contentArea == null) return;
        activity.contentArea.removeCallbacks(activity.processingProgressPoller);
        activity.contentArea.postDelayed(activity.processingProgressPoller, 120L);
    }

    void showInitialProcessingTasks() {
        List<ProcessingProgressView.Task> tasks = new ArrayList<>(1);
        tasks.add(new ProcessingProgressView.Task(
                activity.getString(R.string.processing_task_read), 0, 1));
        activity.progress.setTasks(tasks);
    }

    void showCompletedInitialTasks() {
        List<ProcessingProgressView.Task> tasks = new ArrayList<>(1);
        tasks.add(new ProcessingProgressView.Task(
                activity.getString(R.string.processing_task_read), 1, 1));
        activity.progress.setTasks(tasks);
    }

    void updatePdfProcessingTasks() {
        if (activity.destroyed || activity.loading || activity.kind != Kind.PDF) return;
        PdfPreview.Session session = activity.pdfSession;
        if (session == null || session.isClosed()) return;
        int total = Math.max(0, session.getPageCount());
        int extracted = Math.min(total, session.getExtractedPageCount());
        int applied = Math.min(total, activity.appliedPdfTextPages.size());
        int outline = session.isOutlineReady() ? 1 : 0;
        List<ProcessingProgressView.Task> tasks = new ArrayList<>(7);
        tasks.add(new ProcessingProgressView.Task(
                activity.getString(R.string.processing_task_read), 1, 1));
        tasks.add(new ProcessingProgressView.Task(
                activity.getString(R.string.processing_task_parse),
                session.getParseProgress(), 100));
        tasks.add(new ProcessingProgressView.Task(
                activity.getString(R.string.processing_task_streams),
                session.getStreamProgress(), 100));
        tasks.add(new ProcessingProgressView.Task(
                activity.getString(R.string.processing_task_pages),
                session.getPageTreeProgress(), 100));
        tasks.add(new ProcessingProgressView.Task(
                activity.getString(R.string.processing_task_outline), outline, 1));
        tasks.add(new ProcessingProgressView.Task(
                activity.getString(R.string.processing_task_text), extracted, total));
        tasks.add(new ProcessingProgressView.Task(
                activity.getString(R.string.processing_task_layers), applied, total));
        tasks.add(new ProcessingProgressView.Task(
                activity.getString(R.string.processing_task_cache), session.getCacheProgress(), 100));
        activity.progress.setTasks(tasks);
    }

    void maybeFinishPdfProgress() {
        if (activity.destroyed || activity.loading || !activity.previewPageReady || activity.kind != Kind.PDF) return;
        final PdfPreview.Session session = activity.pdfSession;
        if (session == null || session.isClosed()) {
            activity.progress.hideIndicator();
            return;
        }
        if (!session.isTextFinished() || !session.isOutlineReady()
                || !session.isCacheFinished()
                || activity.pdfTextUiScheduled || activity.pdfTextSelectionActive) {
            return;
        }
        List<PdfTextExtractor.PageText> pages = session.getPageTexts();
        if (pages == null) return;
        for (int i = 0; i < pages.size(); i++) {
            if (pages.get(i) != null && !activity.appliedPdfTextPages.contains(i + 1)) {
                return;
            }
        }
        if (!activity.pdfProgressCompleteLogged) {
            activity.pdfProgressCompleteLogged = true;
            AppLog.log("PDF", "activity.progress complete pages=" + pages.size()
                    + " textFinished=" + session.isTextFinished());
        }
        activity.progress.hideIndicator();
    }

    boolean isPdfSessionCached(PdfPreview.Session session) {
        if (session == null) return false;
        for (CachedDocument cached : activity.documentSession.documentCache.values()) {
            if (cached != null && cached.pdfSession == session) return true;
        }
        return false;
    }

    void closeCachedPdfSession(PdfPreview.Session session) {
        if (session == null || session == activity.pdfSession || isPdfSessionCached(session)) return;
        PdfPreview.Session old = session;
        old.close();
        PdfPreview.deleteDirectory(old.pageDir);
    }

}
