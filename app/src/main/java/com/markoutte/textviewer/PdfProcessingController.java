package com.markoutte.textviewer;

import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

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
            final int maxLayers = session.isTextFinished() ? 16 : 6;
            List<JSONObject> layers = new ArrayList<>();
            int total = pages.size();
            int priorityPage = activity.pdfPriorityPage;
            if (priorityPage > 0) {
                int center = priorityPage - 1;
                int start = Math.max(0, center - 3);
                int end = Math.min(total, center + 4);
                collectPdfTextLayers(session, pages, start, end, maxLayers, layers);
            }
            if (layers.size() < maxLayers) {
                collectPdfTextLayers(session, pages, 0, total, maxLayers, layers);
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

    void collectPdfTextLayers(PdfPreview.Session session,
                                      List<PdfTextExtractor.PageText> pages,
                                      int start, int end, int maxLayers,
                                      List<JSONObject> layers) throws Exception {
        for (int i = start; i < end && layers.size() < maxLayers; i++) {
            PdfTextExtractor.PageText pageText = pages.get(i);
            if (pageText == null) continue;
            int pageNumber = i + 1;
            if (activity.appliedPdfTextPages.contains(pageNumber)) continue;
            activity.appliedPdfTextPages.add(pageNumber);
            String layerHtml = session == null ? null
                    : session.getPageLayerHtml(pageNumber - 1);
            if (layerHtml == null) {
                layerHtml = PreviewHtml.pdfTextLayerHtml(pageText);
                if (session != null) session.setPageLayerHtml(pageNumber - 1, layerHtml);
            }
            if (layerHtml.isEmpty()) continue;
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
        PdfPreview.Session session = activity.pdfSession;
        long delay = session != null && session.isTextFinished() ? 0L : 35L;
        if (activity.contentArea != null) {
            activity.contentArea.postDelayed(activity.pdfTextUiRunnable, delay);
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
