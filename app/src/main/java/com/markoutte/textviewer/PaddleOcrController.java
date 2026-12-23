package com.markoutte.textviewer;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Owns PaddleOCR queueing, background recognition and progress state for
 * image and comic documents in the viewer.
 */
final class PaddleOcrController {

    enum Target { IMAGE, COMIC }

    interface Host {
        Context appContext();
        boolean isDestroyed();
        boolean isLoading();
        boolean hasDocument();
        boolean isPreviewActive();
        boolean isPreviewReady();
        Target currentTarget();
        byte[] documentBytes();
        File documentFile();
        int currentComicPage();
        int totalComicPages();
        List<File> comicPageFiles();
        ObservableWebView webView();
        void postToUi(Runnable action);
        String string(int resourceId);
        void showProgress(List<ProcessingProgressView.Task> tasks);
        void hideProgress();
        void toast(int resourceId);
        PaddleOcr.Language loadLanguage();
    }

    private final Host host;
    private final Object lock = new Object();
    private final ArrayDeque<int[]> queue = new ArrayDeque<>();
    private final Set<Integer> queuedPages = new HashSet<>();
    private final Set<Integer> donePages = new HashSet<>();
    private final Map<Integer, String> layerPayloads = new HashMap<>();
    private String imagePayload;
    private volatile int generation;
    private volatile boolean enabled;
    private volatile PaddleOcr.Language language;
    private volatile Target target;
    private volatile List<File> comicFiles = Collections.emptyList();
    private volatile byte[] imageBytes;
    private volatile File imageFile;
    private boolean workerRunning;
    private volatile Thread workerThread;
    private int uiPage = 1;
    private int uiPrepare;
    private int uiDetect;
    private int uiRecognizeCurrent;
    private int uiRecognizeTotal;
    private int uiApply;

    PaddleOcrController(Host host) {
        this.host = host;
    }

    boolean isEnabled() {
        return enabled;
    }

    void reset() {
        generation++;
        synchronized (lock) {
            queue.clear();
            queuedPages.clear();
        }
        donePages.clear();
        layerPayloads.clear();
        imagePayload = null;
        enabled = false;
        language = null;
        target = null;
        comicFiles = Collections.emptyList();
        imageBytes = null;
        imageFile = null;
        uiPage = 1;
        uiPrepare = 0;
        uiDetect = 0;
        uiRecognizeCurrent = 0;
        uiRecognizeTotal = 0;
        uiApply = 0;
    }

    void destroy() {
        generation++;
        synchronized (lock) {
            queue.clear();
        }
        Thread worker = workerThread;
        if (worker != null) {
            worker.interrupt();
            workerThread = null;
        }
    }

    void start(PaddleOcr.Language chosen) {
        Target current = host.currentTarget();
        if (current == null || chosen == null || !host.hasDocument() || host.isLoading()
                || !host.isPreviewActive() || host.webView() == null) {
            return;
        }
        int page = current == Target.COMIC ? host.currentComicPage() : 1;
        startForPage(chosen, current, page);
    }

    private void startForPage(PaddleOcr.Language chosen, Target targetKind, int page) {
        if (chosen == null || targetKind == null || !host.hasDocument()
                || host.isLoading() || !host.isPreviewActive() || host.webView() == null) {
            return;
        }
        if (targetKind == Target.COMIC
                && (page < 1 || page > host.totalComicPages())) {
            return;
        }
        reset();
        PaddleOcr.resetAutoDetection();
        enabled = true;
        language = chosen;
        target = targetKind;
        comicFiles = targetKind == Target.COMIC
                ? new ArrayList<>(host.comicPageFiles()) : Collections.emptyList();
        if (targetKind == Target.IMAGE) {
            imageBytes = host.documentBytes();
            imageFile = host.documentFile();
        }
        int currentGeneration = generation;
        host.webView().evaluateJavascript(
                "window.__appClearOcrLayers && window.__appClearOcrLayers();", null);
        enqueuePage(page, currentGeneration);
    }

    boolean blockFootnote(Target targetKind, int page) {
        if (targetKind == null || host.currentTarget() != targetKind) return false;
        if (!host.hasDocument() || host.isLoading() || !host.isPreviewActive()
                || host.webView() == null || page <= 0) {
            return false;
        }
        if (!enabled || target != targetKind || language == null) {
            startForPage(host.loadLanguage(), targetKind,
                    targetKind == Target.COMIC ? page : 1);
            return true;
        }
        boolean pageDone = donePages.contains(page);
        boolean pageQueued = queuedPages.contains(page);
        if (!pageDone || pageQueued || !queuedPages.isEmpty()) {
            if (!pageDone && !pageQueued) {
                enqueuePage(page, generation);
            }
            showProgressUi();
            return true;
        }
        return false;
    }

    void enqueuePage(int page) {
        if (!enabled || target == null) return;
        enqueuePage(page, generation);
    }

    private void enqueuePage(int page, int requestGeneration) {
        if (requestGeneration != generation || !enabled || target == null) return;
        if (target == Target.COMIC) {
            if (page < 1 || page > host.totalComicPages()) return;
        } else if (target == Target.IMAGE) {
            if (page != 1) return;
        } else {
            return;
        }
        boolean startWorker = false;
        synchronized (lock) {
            if (requestGeneration != generation || !enabled) return;
            if (donePages.contains(page) || queuedPages.contains(page)) return;
            queuedPages.add(page);
            queue.addLast(new int[]{requestGeneration, page});
            if (!workerRunning) {
                workerRunning = true;
                startWorker = true;
            }
        }
        showProgressUi();
        if (startWorker) {
            Thread worker = new Thread(this::runWorker, "paddle-ocr");
            workerThread = worker;
            worker.start();
        }
    }

    private List<ProcessingProgressView.Task> buildProgressTasks() {
        List<ProcessingProgressView.Task> tasks = new ArrayList<>(4);
        tasks.add(new ProcessingProgressView.Task(
                host.string(R.string.ocr_task_prepare),
                Math.max(0, Math.min(100, uiPrepare)), 100));
        tasks.add(new ProcessingProgressView.Task(
                host.string(R.string.ocr_task_detect),
                Math.max(0, Math.min(100, uiDetect)), 100));
        tasks.add(new ProcessingProgressView.Task(
                host.string(R.string.ocr_task_recognize),
                Math.max(0, uiRecognizeCurrent),
                Math.max(1, uiRecognizeTotal)));
        tasks.add(new ProcessingProgressView.Task(
                host.string(R.string.ocr_task_apply), uiApply, 1));
        return tasks;
    }

    private void showProgressUi() {
        if (host.isDestroyed()) return;
        host.showProgress(buildProgressTasks());
    }

    private void startPageProgress(int requestGeneration, int page) {
        if (host.isDestroyed() || requestGeneration != generation) return;
        uiPage = page;
        uiPrepare = 0;
        uiDetect = 0;
        uiRecognizeCurrent = 0;
        uiRecognizeTotal = 0;
        uiApply = 0;
        showProgressUi();
    }

    private void onProgress(int requestGeneration, int stage, int current, int total) {
        if (host.isDestroyed() || requestGeneration != generation) return;
        if (stage == PaddleOcr.ProgressListener.STAGE_PREPARE) {
            uiPrepare = Math.max(0, Math.min(100, current));
        } else if (stage == PaddleOcr.ProgressListener.STAGE_DETECT) {
            uiDetect = Math.max(0, Math.min(100, current));
        } else if (stage == PaddleOcr.ProgressListener.STAGE_RECOGNIZE) {
            uiRecognizeCurrent = Math.max(0, current);
            uiRecognizeTotal = Math.max(1, total);
        }
        showProgressUi();
    }

    private void runWorker() {
        Context appContext = host.appContext();
        while (true) {
            int[] request;
            synchronized (lock) {
                if (queue.isEmpty()) {
                    workerRunning = false;
                    workerThread = null;
                    request = null;
                } else {
                    request = queue.pollFirst();
                }
            }
            if (request == null) {
                host.postToUi(this::onWorkerIdle);
                return;
            }
            final int requestGeneration = request[0];
            final int page = request[1];
            if (requestGeneration != generation || !enabled) continue;
            final Target targetKind = target;
            final PaddleOcr.Language chosen = language;
            if (targetKind == null || chosen == null) continue;
            host.postToUi(() -> startPageProgress(requestGeneration, page));
            final PaddleOcr.ProgressListener progressListener = (stage, current, total) -> {
                if (requestGeneration != generation) return;
                host.postToUi(() -> onProgress(requestGeneration, stage, current, total));
            };
            String payload = null;
            int lineCount = 0;
            Exception failure = null;
            try {
                PaddleOcr.Result result;
                if (targetKind == Target.COMIC) {
                    List<File> files = comicFiles;
                    if (page < 1 || page > files.size()) {
                        throw new IOException("Comic page is unavailable");
                    }
                    result = PaddleOcr.recognizeFile(appContext, files.get(page - 1),
                            chosen, progressListener);
                } else {
                    result = PaddleOcr.recognizeBytes(appContext, imageBytes,
                            imageFile, chosen, progressListener);
                }
                lineCount = result.lines.size();
                payload = buildPayload(
                        targetKind == Target.COMIC ? "comic" : "image", page, result);
            } catch (Throwable error) {
                failure = error instanceof Exception ? (Exception) error
                        : new Exception(error.toString(), error);
                AppLog.log("OCR", "failed kind=" + targetKind + " page=" + page
                        + " error=" + error);
            }
            final String finalPayload = payload;
            final int finalLineCount = lineCount;
            final Exception finalFailure = failure;
            host.postToUi(() -> finishPage(requestGeneration, page, targetKind,
                    finalPayload, finalLineCount, finalFailure));
        }
    }

    private void onWorkerIdle() {
        if (host.isDestroyed()) return;
        if (host.currentTarget() == null) return;
        if (!enabled || queuedPages.isEmpty()) {
            host.hideProgress();
        } else {
            showProgressUi();
        }
    }

    private void finishPage(int requestGeneration, int page, Target targetKind,
                            String payload, int lineCount, Exception failure) {
        if (host.isDestroyed() || requestGeneration != generation) return;
        if (failure != null) {
            queuedPages.remove(page);
            donePages.add(page);
            host.toast(R.string.ocr_failed);
            if (queuedPages.isEmpty()) {
                host.hideProgress();
            } else {
                showProgressUi();
            }
            return;
        }
        if (payload != null) {
            if (targetKind == Target.COMIC) {
                layerPayloads.put(page, payload);
            } else {
                imagePayload = payload;
            }
            uiPrepare = 100;
            uiDetect = 100;
            if (uiRecognizeTotal <= 0) {
                uiRecognizeTotal = Math.max(1, lineCount);
            }
            uiRecognizeCurrent = uiRecognizeTotal;
            uiApply = 0;
            showProgressUi();
            applyPayload(payload);
            uiApply = 1;
            showProgressUi();
            if (targetKind == Target.IMAGE && lineCount == 0) {
                host.toast(R.string.ocr_no_text);
            }
        }
        queuedPages.remove(page);
        donePages.add(page);
        if (queuedPages.isEmpty()) {
            host.hideProgress();
        } else {
            showProgressUi();
        }
    }

    private static String buildPayload(String kind, int page, PaddleOcr.Result result)
            throws Exception {
        JSONObject root = new JSONObject();
        root.put("kind", kind);
        root.put("page", page);
        JSONArray lines = new JSONArray();
        for (PaddleOcr.Line line : result.lines) {
            if (line == null || line.text == null || line.text.isEmpty()) continue;
            JSONObject item = new JSONObject();
            item.put("text", line.text);
            item.put("x", line.x);
            item.put("y", line.y);
            item.put("w", line.width);
            item.put("h", line.height);
            item.put("angle", line.angle);
            lines.put(item);
        }
        root.put("lines", lines);
        return root.toString();
    }

    private void applyPayload(String payload) {
        ObservableWebView view = host.webView();
        if (payload == null || view == null || host.isDestroyed()
                || !host.isPreviewActive() || !host.isPreviewReady()) {
            return;
        }
        view.evaluateJavascript(
                "window.__appApplyOcrLayer && window.__appApplyOcrLayer("
                        + JSONObject.quote(payload) + ");", null);
    }

    void reapplyIfReady() {
        ObservableWebView view = host.webView();
        if (host.isDestroyed() || view == null || !host.isPreviewActive()
                || !host.isPreviewReady()) {
            return;
        }
        Target current = host.currentTarget();
        if (current == Target.IMAGE && imagePayload != null) {
            applyPayload(imagePayload);
        } else if (current == Target.COMIC && !layerPayloads.isEmpty()) {
            for (Map.Entry<Integer, String> entry : layerPayloads.entrySet()) {
                applyPayload(entry.getValue());
            }
        }
    }
}
