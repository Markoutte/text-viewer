package com.markoutte.textviewer;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.pdf.PdfRenderer;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Renders PDF pages on demand to cache files for the offline WebView preview. */
final class PdfPreview {

    private static final int MAX_PAGE_WIDTH = 2800;
    private static final int MAX_PAGE_HEIGHT = 7500;
    private static final long MAX_COPY_BYTES = 64L * 1024 * 1024;
    private static final long MAX_TEXT_SOURCE_BYTES = 16L * 1024 * 1024;

    private PdfPreview() {
    }

    static final class Result {
        final String html;
        final Session session;

        Result(String html, Session session) {
            this.html = html;
            this.session = session;
        }
    }

    /**
     * Keeps the PDF renderer open for one preview and renders pages lazily when
     * WebView asks for them from shouldInterceptRequest.
     */
    static final class Session {
        final File pageDir;
        private final PdfRenderer renderer;
        private final ParcelFileDescriptor descriptor;
        private final File tempFile;
        private final List<PdfTextExtractor.PageText> pageTexts;
        private final List<String> pageLayers;
        private volatile List<PdfTextExtractor.OutlineItem> outline;
        private volatile TextListener textListener;
        private volatile int priorityPage;
        private volatile boolean textFinished;
        private volatile boolean outlineReady;
        private volatile boolean documentPrepared;
        private volatile int parseProgress;
        private volatile int streamProgress;
        private volatile int pageTreeProgress;
        private volatile int extractedPageCount;
        private volatile boolean cacheFinished;
        private volatile int cacheProgress;
        private final int limit;
        private final int screenTarget;
        private final float pageFactor;
        private final Map<Integer, String> extensions = new HashMap<>();
        private volatile boolean closed;
        private volatile boolean textExtractionPaused;

        Session(File pageDir, PdfRenderer renderer, ParcelFileDescriptor descriptor,
                File tempFile, List<PdfTextExtractor.PageText> pageTexts,
                List<String> pageLayers, List<PdfTextExtractor.OutlineItem> outline,
                int limit, int screenTarget, float pageFactor, boolean cachedResult) {
            this.pageDir = pageDir;
            this.renderer = renderer;
            this.descriptor = descriptor;
            this.tempFile = tempFile;
            this.pageTexts = new ArrayList<>(Collections.nCopies(
                    Math.max(0, limit), (PdfTextExtractor.PageText) null));
            this.pageLayers = new ArrayList<>(Collections.nCopies(
                    Math.max(0, limit), (String) null));
            if (pageTexts != null) {
                for (int i = 0; i < pageTexts.size() && i < this.pageTexts.size(); i++) {
                    PdfTextExtractor.PageText text = pageTexts.get(i);
                    this.pageTexts.set(i, text);
                    if (text != null) extractedPageCount++;
                }
            }
            if (pageLayers != null) {
                for (int i = 0; i < pageLayers.size() && i < this.pageLayers.size(); i++) {
                    this.pageLayers.set(i, pageLayers.get(i));
                }
            }
            this.outline = outline == null ? Collections.emptyList() : outline;
            this.limit = limit;
            this.screenTarget = screenTarget;
            this.pageFactor = pageFactor;
            if (cachedResult) {
                documentPrepared = true;
                parseProgress = 100;
                streamProgress = 100;
                pageTreeProgress = 100;
                outlineReady = true;
                textFinished = true;
                cacheFinished = true;
                cacheProgress = 100;
            }
        }

        interface TextListener {
            void onPdfTextReady(Session session);
        }

        void setTextListener(TextListener listener) {
            this.textListener = listener;
        }

        void setPriorityPage(int pageIndex) {
            if (pageIndex < 0) pageIndex = 0;
            if (limit > 0 && pageIndex >= limit) pageIndex = limit - 1;
            priorityPage = pageIndex;
        }

        int getPriorityPage() {
            return priorityPage;
        }

        boolean isClosed() {
            return closed;
        }

        boolean isTextFinished() {
            return textFinished;
        }

        int getPageCount() {
            return limit;
        }

        int getExtractedPageCount() {
            return extractedPageCount;
        }

        boolean isOutlineReady() {
            return outlineReady;
        }

        boolean isCacheFinished() {
            return cacheFinished;
        }

        int getCacheProgress() {
            return Math.max(0, Math.min(100, cacheProgress));
        }

        void setCacheProgress(int percent) {
            if (closed) return;
            int clamped = Math.max(0, Math.min(100, percent));
            if (clamped > cacheProgress) cacheProgress = clamped;
        }

        void markCacheFinished() {
            if (closed) return;
            cacheProgress = 100;
            cacheFinished = true;
            notifyTextListener();
        }

        boolean isDocumentPrepared() {
            return documentPrepared;
        }

        int getParseProgress() {
            return Math.max(0, Math.min(100, parseProgress));
        }

        int getStreamProgress() {
            return Math.max(0, Math.min(100, streamProgress));
        }

        int getPageTreeProgress() {
            return Math.max(0, Math.min(100, pageTreeProgress));
        }

        void setDocumentStageProgress(int stage, int percent) {
            if (closed) return;
            int clamped = Math.max(0, Math.min(100, percent));
            if (stage == PdfTextExtractor.ProgressListener.STAGE_PARSE) {
                if (clamped > parseProgress) parseProgress = clamped;
            } else if (stage == PdfTextExtractor.ProgressListener.STAGE_OBJECT_STREAMS) {
                if (clamped > streamProgress) streamProgress = clamped;
            } else if (stage == PdfTextExtractor.ProgressListener.STAGE_PAGE_TREE) {
                if (clamped > pageTreeProgress) pageTreeProgress = clamped;
            }
        }

        void setDocumentPrepared() {
            if (closed) return;
            parseProgress = 100;
            streamProgress = 100;
            pageTreeProgress = 100;
            documentPrepared = true;
            notifyTextListener();
        }

        List<PdfTextExtractor.PageText> getPageTexts() {
            synchronized (pageTexts) {
                return new ArrayList<>(pageTexts);
            }
        }

        String getPageLayerHtml(int index) {
            synchronized (pageLayers) {
                if (index < 0 || index >= pageLayers.size()) return null;
                return pageLayers.get(index);
            }
        }

        void setPageLayerHtml(int index, String html) {
            if (closed || index < 0 || index >= pageLayers.size()) return;
            synchronized (pageLayers) {
                pageLayers.set(index, html == null ? "" : html);
            }
        }

        List<String> getPageLayerHtmls() {
            synchronized (pageLayers) {
                return new ArrayList<>(pageLayers);
            }
        }

        List<PdfTextExtractor.OutlineItem> getOutline() {
            List<PdfTextExtractor.OutlineItem> value = outline;
            return value == null ? Collections.emptyList() : value;
        }

        void setOutline(List<PdfTextExtractor.OutlineItem> outline) {
            if (closed) return;
            this.outline = outline == null ? Collections.emptyList() : outline;
            outlineReady = true;
            notifyTextListener();
        }

        void setPageText(int index, PdfTextExtractor.PageText text) {
            if (closed || index < 0 || index >= pageTexts.size()) return;
            synchronized (pageTexts) {
                boolean wasNull = pageTexts.get(index) == null;
                pageTexts.set(index, text);
                if (wasNull && text != null) extractedPageCount++;
            }
            notifyTextListener();
        }

        void markTextFinished() {
            if (closed) return;
            if (!documentPrepared) {
                parseProgress = 100;
                streamProgress = 100;
                pageTreeProgress = 100;
                documentPrepared = true;
            }
            textFinished = true;
            notifyTextListener();
        }

        private void notifyTextListener() {
            TextListener listener = textListener;
            if (listener != null) listener.onPdfTextReady(this);
        }

        private PdfTextExtractor.PageText pageTextAt(int pageNumber) {
            synchronized (pageTexts) {
                if (pageNumber - 1 < 0 || pageNumber - 1 >= pageTexts.size()) return null;
                return pageTexts.get(pageNumber - 1);
            }
        }

        synchronized File pageFile(int pageNumber) {
            if (closed || pageNumber < 1 || pageNumber > limit) return null;
            String known = extensions.get(pageNumber);
            if (known != null) {
                File file = new File(pageDir, "page-" + pageNumber + "." + known);
                if (file.isFile()) return file;
            }
            File png = new File(pageDir, "page-" + pageNumber + ".png");
            if (png.isFile()) {
                extensions.put(pageNumber, "png");
                return png;
            }
            File jpg = new File(pageDir, "page-" + pageNumber + ".jpg");
            if (jpg.isFile()) {
                extensions.put(pageNumber, "jpg");
                return jpg;
            }
            try {
                long started = System.currentTimeMillis();
                File rendered = renderPageLocked(pageNumber);
                AppLog.log("PDF", "full render page=" + pageNumber
                        + " ms=" + (System.currentTimeMillis() - started)
                        + " ok=" + (rendered != null));
                return rendered;
            } catch (Throwable ignored) {
                AppLog.log("PDF", "full render page=" + pageNumber + " failed");
                return null;
            }
        }

        synchronized File previewPageFile(int pageNumber) {
            if (closed || pageNumber < 1 || pageNumber > limit) return null;
            String known = extensions.get(pageNumber);
            if (known != null) {
                File full = new File(pageDir, "page-" + pageNumber + "." + known);
                if (full.isFile()) return full;
            }
            File fullPng = new File(pageDir, "page-" + pageNumber + ".png");
            if (fullPng.isFile()) return fullPng;
            File fullJpg = new File(pageDir, "page-" + pageNumber + ".jpg");
            if (fullJpg.isFile()) return fullJpg;
            File existing = new File(pageDir, "thumb-" + pageNumber + ".jpg");
            if (existing.isFile()) return existing;
            try {
                long started = System.currentTimeMillis();
                File rendered = renderPreviewPageLocked(pageNumber);
                AppLog.log("PDF", "preview render page=" + pageNumber
                        + " ms=" + (System.currentTimeMillis() - started)
                        + " ok=" + (rendered != null));
                return rendered;
            } catch (Throwable ignored) {
                AppLog.log("PDF", "preview render page=" + pageNumber + " failed");
                return null;
            }
        }

        private File renderPreviewPageLocked(int pageNumber) throws IOException {
            PdfRenderer.Page page = renderer.openPage(pageNumber - 1);
            try {
                int pageWidth = page.getWidth();
                int pageHeight = page.getHeight();
                if (pageWidth <= 0 || pageHeight <= 0) return null;
                int desiredWidth = Math.min(900, Math.max(540, screenTarget / 2));
                int targetHeight = (int) Math.round(
                        (double) pageHeight * desiredWidth / pageWidth);
                if (targetHeight > MAX_PAGE_HEIGHT) {
                    targetHeight = MAX_PAGE_HEIGHT;
                }
                Bitmap bitmap = Bitmap.createBitmap(
                        desiredWidth, Math.max(1, targetHeight), Bitmap.Config.ARGB_8888);
                try {
                    bitmap.eraseColor(Color.WHITE);
                    page.render(bitmap, null, null,
                            PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                    File target = new File(pageDir, "thumb-" + pageNumber + ".jpg");
                    File temp = new File(pageDir, "thumb-" + pageNumber + ".jpg.tmp");
                    try (FileOutputStream output = new FileOutputStream(temp)) {
                        if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 80, output)) {
                            temp.delete();
                            return null;
                        }
                    }
                    if (!temp.renameTo(target)) {
                        try (FileOutputStream output = new FileOutputStream(target)) {
                            if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 80, output)) {
                                target.delete();
                                temp.delete();
                                return null;
                            }
                        }
                        //noinspection ResultOfMethodCallIgnored
                        temp.delete();
                    }
                    return target;
                } finally {
                    bitmap.recycle();
                }
            } finally {
                page.close();
            }
        }

        private File renderPageLocked(int pageNumber) throws IOException {
            PdfRenderer.Page page = renderer.openPage(pageNumber - 1);
            try {
                int pageWidth = page.getWidth();
                int pageHeight = page.getHeight();
                if (pageWidth <= 0 || pageHeight <= 0) return null;
                int desiredWidth = Math.max(1800, Math.round(pageWidth * 3.5f));
                desiredWidth = Math.max(desiredWidth, screenTarget);
                desiredWidth = Math.round(desiredWidth * pageFactor);
                desiredWidth = Math.max(1600, desiredWidth);
                int targetWidth = Math.min(MAX_PAGE_WIDTH, desiredWidth);
                int targetHeight = (int) Math.round(
                        (double) pageHeight * targetWidth / pageWidth);
                if (targetHeight > MAX_PAGE_HEIGHT) {
                    targetHeight = MAX_PAGE_HEIGHT;
                    targetWidth = Math.max(1, (int) Math.round(
                            (double) pageWidth * targetHeight / pageHeight));
                }
                Bitmap bitmap = Bitmap.createBitmap(
                        targetWidth, targetHeight, Bitmap.Config.ARGB_8888);
                try {
                    bitmap.eraseColor(Color.WHITE);
                    page.render(bitmap, null, null,
                            PdfRenderer.Page.RENDER_MODE_FOR_PRINT);
                    byte[] encoded = null;
                    String extension = "jpg";
                    PdfTextExtractor.PageText pageText = pageTextAt(pageNumber);
                    boolean textUnknown = pageText == null && pageTexts.size() > 0;
                    boolean hasText = pageText != null && !pageText.lines.isEmpty();
                    if (hasText || textUnknown) {
                        try {
                            ByteArrayOutputStream pngOutput = new ByteArrayOutputStream();
                            if (bitmap.compress(Bitmap.CompressFormat.PNG, 100, pngOutput)) {
                                byte[] png = pngOutput.toByteArray();
                                if (png.length <= 8_000_000) {
                                    encoded = png;
                                    extension = "png";
                                }
                            }
                        } catch (Throwable ignored) {
                            // Fall back to JPEG below.
                        }
                    }
                    if (encoded == null) {
                        ByteArrayOutputStream jpegOutput = new ByteArrayOutputStream();
                        bitmap.compress(Bitmap.CompressFormat.JPEG, 100, jpegOutput);
                        encoded = jpegOutput.toByteArray();
                        extension = "jpg";
                    }
                    File target = new File(pageDir, "page-" + pageNumber + "." + extension);
                    File temp = new File(pageDir,
                            "page-" + pageNumber + "." + extension + ".tmp");
                    try (FileOutputStream output = new FileOutputStream(temp)) {
                        output.write(encoded);
                    }
                    if (!temp.renameTo(target)) {
                        try (FileOutputStream output = new FileOutputStream(target)) {
                            output.write(encoded);
                        }
                        //noinspection ResultOfMethodCallIgnored
                        temp.delete();
                    }
                    extensions.put(pageNumber, extension);
                    return target;
                } finally {
                    bitmap.recycle();
                }
            } finally {
                page.close();
            }
        }

        void setTextExtractionPaused(boolean paused) {
            textExtractionPaused = paused;
        }

        boolean isTextExtractionPaused() {
            return textExtractionPaused;
        }

        synchronized void close() {
            if (closed) return;
            closed = true;
            try {
                renderer.close();
            } catch (Exception ignored) {
                // Nothing useful to do while closing the preview.
            }
            closeQuietly(descriptor);
            if (tempFile != null) {
                //noinspection ResultOfMethodCallIgnored
                tempFile.delete();
            }
        }
    }

    static Result renderHtml(Context context, byte[] data, Uri uri, File file,
                             boolean dark, int preferredPage, String cacheKey,
                             String cacheName, String cacheFingerprint) throws IOException {
        long htmlStarted = System.currentTimeMillis();
        File tempFile = null;
        ParcelFileDescriptor descriptor = null;
        PdfRenderer renderer = null;
        File pageDir = null;
        boolean success = false;
        try {
            if (file != null && file.isFile()) {
                descriptor = ParcelFileDescriptor.open(
                        file, ParcelFileDescriptor.MODE_READ_ONLY);
            } else if (uri != null) {
                try {
                    descriptor = context.getContentResolver().openFileDescriptor(uri, "r");
                } catch (Exception ignored) {
                    descriptor = null;
                }
            }
            if (descriptor == null) {
                tempFile = copyToTemp(context, data, uri, file);
                descriptor = ParcelFileDescriptor.open(
                        tempFile, ParcelFileDescriptor.MODE_READ_ONLY);
            }
            try {
                renderer = new PdfRenderer(descriptor);
            } catch (IOException seekableOrInvalid) {
                closeQuietly(descriptor);
                descriptor = null;
                if (tempFile == null && (uri != null || data != null || file != null)) {
                    tempFile = copyToTemp(context, data, uri, file);
                    descriptor = ParcelFileDescriptor.open(
                            tempFile, ParcelFileDescriptor.MODE_READ_ONLY);
                    renderer = new PdfRenderer(descriptor);
                } else {
                    throw seekableOrInvalid;
                }
            }
            int totalPages = renderer.getPageCount();
            int limit = totalPages;
            pageDir = createPageDirectory(context);
            if (limit <= 0) {
                String html = PreviewHtml.pdf(new ArrayList<String>(), new ArrayList<int[]>(),
                        null, dark, context.getString(R.string.pdf_page_alt),
                        context.getString(R.string.pdf_no_pages));
                try {
                    renderer.close();
                } catch (Exception ignored) {
                    // Nothing useful to do while closing the preview.
                }
                renderer = null;
                closeQuietly(descriptor);
                descriptor = null;
                if (tempFile != null) {
                    //noinspection ResultOfMethodCallIgnored
                    tempFile.delete();
                    tempFile = null;
                }
                deleteDirectory(pageDir);
                pageDir = null;
                success = true;
                return new Result(html, null);
            }
            PdfDocumentCache.Loaded cached = null;
            if (cacheKey != null && !cacheKey.isEmpty()
                    && cacheFingerprint != null && !cacheFingerprint.isEmpty()) {
                long cacheStarted = System.currentTimeMillis();
                cached = PdfDocumentCache.load(context, cacheKey, cacheFingerprint, limit);
                AppLog.log("PDF", "cache lookup hit=" + (cached != null)
                        + " ms=" + (System.currentTimeMillis() - cacheStarted));
            }
            final boolean fromCache = cached != null;
            final List<PdfTextExtractor.PageText> initialPages =
                    fromCache ? cached.pages : null;
            final List<PdfTextExtractor.OutlineItem> initialOutline =
                    fromCache ? cached.outline : Collections.emptyList();
            final List<String> initialLayers =
                    fromCache ? cached.layers : null;
            int screenWidth = 0;
            try {
                screenWidth = WindowSize.width(context);
            } catch (Throwable ignored) {
                screenWidth = 0;
            }
            int screenTarget = Math.round(screenWidth * 2.0f);
            float pageFactor = pageFactorFor(limit);
            List<String> pageUrls = new ArrayList<>();
            List<int[]> pageSizes = new ArrayList<>();
            final String previewToken = Long.toString(System.nanoTime(), 36);
            int probeLimit = Math.min(limit, 60);
            int[] firstPageSize = null;
            for (int i = 0; i < limit; i++) {
                pageUrls.add("pages/page-" + (i + 1) + "?v=" + previewToken);
                int width = 0;
                int height = 0;
                if (i < probeLimit) {
                    PdfRenderer.Page page = renderer.openPage(i);
                    try {
                        width = page.getWidth();
                        height = page.getHeight();
                    } finally {
                        page.close();
                    }
                    if (i == 0 && width > 0 && height > 0) {
                        firstPageSize = new int[]{width, height};
                    }
                } else {
                    if (firstPageSize == null) {
                        PdfRenderer.Page page = renderer.openPage(0);
                        try {
                            width = page.getWidth();
                            height = page.getHeight();
                        } finally {
                            page.close();
                        }
                        if (width > 0 && height > 0) {
                            firstPageSize = new int[]{width, height};
                        }
                    }
                    if (firstPageSize != null) {
                        width = firstPageSize[0];
                        height = firstPageSize[1];
                    }
                }
                if (width <= 0 || height <= 0) {
                    width = 612;
                    height = 792;
                }
                pageSizes.add(new int[]{width, height});
            }
            String note = null;
            String html = PreviewHtml.pdf(pageUrls, pageSizes, null, dark,
                    context.getString(R.string.pdf_page_alt), note);
            Session session = new Session(pageDir, renderer, descriptor, tempFile,
                    initialPages, initialLayers, initialOutline, limit, screenTarget,
                    pageFactor, fromCache);
            if (preferredPage > 0 && preferredPage <= limit) {
                session.setPriorityPage(preferredPage - 1);
                final Session prewarmSession = session;
                final int prewarmPage = preferredPage;
                AppExecutors.io().execute(() -> {
                    try {
                        prewarmSession.pageFile(prewarmPage);
                    } catch (Throwable ignored) {
                        // The WebView request will retry rendering if needed.
                    }
                });
            }
            final Context appContext = context.getApplicationContext();
            final byte[] sourceData = data;
            final Uri sourceUri = uri;
            final File sourceFile = file;
            if (!fromCache) {
                final Context cacheContext = appContext;
                final String finalCacheKey = cacheKey;
                final String finalCacheName = cacheName;
                final String finalCacheFingerprint = cacheFingerprint;
                AppExecutors.background().execute(() -> {
                    long textStarted = System.currentTimeMillis();
                    AppLog.log("PDF", "text extraction start");
                    PdfTextExtractor.Document document = null;
                    Thread outlineThread = null;
                    boolean outlineStarted = false;
                    try {
                        byte[] pdfBytes = readDocumentBytes(
                                appContext, sourceData, sourceUri, sourceFile);
                        if (pdfBytes != null) {
                            long parseStarted = System.currentTimeMillis();
                            document = PdfTextExtractor.openDocument(pdfBytes,
                                    session::setDocumentStageProgress);
                            AppLog.log("PDF", "parsed bytes=" + pdfBytes.length
                                    + " ms=" + (System.currentTimeMillis() - parseStarted));
                            final PdfTextExtractor.Document outlineDocument = document;
                            session.setDocumentPrepared();
                            outlineStarted = true;
                            outlineThread = new Thread(() -> {
                                try {
                                    android.os.Process.setThreadPriority(
                                            android.os.Process.THREAD_PRIORITY_BACKGROUND);
                                } catch (Throwable ignored) {
                                    // Continue with the default priority if this fails.
                                }
                                long outlineAt = System.currentTimeMillis();
                                try {
                                    List<PdfTextExtractor.OutlineItem> items =
                                            outlineDocument.extractOutline();
                                    session.setOutline(items);
                                    AppLog.log("PDF", "outline ready items=" + items.size()
                                            + " ms=" + (System.currentTimeMillis() - outlineAt));
                                } catch (Throwable ignored) {
                                    session.setOutline(Collections.emptyList());
                                    AppLog.log("PDF", "outline failed");
                                }
                            }, "pdf-outline-extract");
                            outlineThread.start();
                            int total = document.getPageCount();
                            boolean[] extracted = new boolean[total];
                            int remaining = total;
                            while (remaining > 0 && !session.isClosed()) {
                                if (session.isTextExtractionPaused()) {
                                    try {
                                        Thread.sleep(20L);
                                    } catch (InterruptedException e) {
                                        Thread.currentThread().interrupt();
                                        break;
                                    }
                                    continue;
                                }
                                int page = nearestUnextracted(extracted,
                                        session.getPriorityPage());
                                if (page < 0) break;
                                PdfTextExtractor.PageText pageText =
                                        document.extractPage(page);
                                session.setPageLayerHtml(page,
                                        PreviewHtml.pdfTextLayerHtml(pageText));
                                session.setPageText(page, pageText);
                                extracted[page] = true;
                                remaining--;
                            }
                        } else {
                            session.setOutline(Collections.emptyList());
                        }
                    } catch (Throwable ignored) {
                        // Text selection and outline are enhancements; page rendering still works.
                        if (!outlineStarted) {
                            session.setOutline(Collections.emptyList());
                        }
                    }
                    if (outlineThread != null) {
                        try {
                            outlineThread.join();
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                        }
                    }
                    AppLog.log("PDF", "text extraction done pages="
                            + session.getExtractedPageCount()
                            + " ms=" + (System.currentTimeMillis() - textStarted));
                    if (document != null && !session.isClosed()
                            && session.getExtractedPageCount() >= document.getPageCount()
                            && session.isOutlineReady()
                            && finalCacheKey != null && !finalCacheKey.isEmpty()
                            && finalCacheFingerprint != null
                            && !finalCacheFingerprint.isEmpty()) {
                        try {
                            long cacheSaveStarted = System.currentTimeMillis();
                            boolean saved = PdfDocumentCache.save(cacheContext, finalCacheKey,
                                    finalCacheFingerprint, finalCacheName,
                                    session.getPageTexts(), session.getPageLayerHtmls(),
                                    session.getOutline(), sourceData, sourceUri, sourceFile,
                                    session::setCacheProgress);
                            AppLog.log("PDF", "cache save ok=" + saved
                                    + " ms=" + (System.currentTimeMillis() - cacheSaveStarted));
                        } catch (Throwable ignored) {
                            // Caching is an optional enhancement.
                        }
                    }
                    session.markCacheFinished();
                    session.markTextFinished();
                });
            }
            AppLog.log("PDF", "renderHtml pages=" + limit + " fromCache=" + fromCache
                    + " ms=" + (System.currentTimeMillis() - htmlStarted));
            success = true;
            return new Result(html, session);
        } finally {
            if (!success) {
                if (renderer != null) {
                    try {
                        renderer.close();
                    } catch (Exception ignored) {
                        // Nothing useful to do while closing the preview.
                    }
                }
                closeQuietly(descriptor);
                if (tempFile != null) {
                    //noinspection ResultOfMethodCallIgnored
                    tempFile.delete();
                }
                deleteDirectory(pageDir);
            }
        }
    }

    private static int nearestUnextracted(boolean[] extracted, int priority) {
        int count = extracted.length;
        if (count <= 0) return -1;
        int center = Math.max(0, Math.min(count - 1, priority));
        if (!extracted[center]) return center;
        for (int d = 1; d < count; d++) {
            if (center + d < count && !extracted[center + d]) return center + d;
            if (center - d >= 0 && !extracted[center - d]) return center - d;
        }
        return -1;
    }

    private static float pageFactorFor(int limit) {
        if (limit <= 3) return 1.0f;
        if (limit <= 10) return 0.96f;
        if (limit <= 20) return 0.94f;
        return 0.90f;
    }

    static File createPageDirectory(Context context) throws IOException {
        File root = new File(context.getCacheDir(), "pdf-pages");
        if (!root.isDirectory() && !root.mkdirs()) {
            throw new IOException("Could not create PDF cache directory");
        }
        long cutoff = System.currentTimeMillis() - 24L * 60 * 60 * 1000;
        File[] old = root.listFiles();
        if (old != null) {
            for (File entry : old) {
                if (entry != null && entry.isDirectory()
                        && entry.lastModified() > 0 && entry.lastModified() < cutoff) {
                    deleteDirectory(entry);
                }
            }
        }
        File dir = new File(root, "p" + System.nanoTime());
        if (!dir.mkdirs()) throw new IOException("Could not create PDF page directory");
        return dir;
    }

    static void deleteDirectory(File directory) {
        if (directory == null) return;
        File[] files = directory.listFiles();
        if (files != null) {
            for (File file : files) {
                if (file == null) continue;
                if (file.isDirectory()) deleteDirectory(file);
                else {
                    //noinspection ResultOfMethodCallIgnored
                    file.delete();
                }
            }
        }
        //noinspection ResultOfMethodCallIgnored
        directory.delete();
    }

    private static byte[] readDocumentBytes(Context context, byte[] data, Uri uri, File file) {
        if (data != null) return data;
        try {
            InputStream input = null;
            try {
                if (file != null && file.isFile()) {
                    input = new FileInputStream(file);
                } else if (uri != null) {
                    input = context.getContentResolver().openInputStream(uri);
                }
            } catch (Exception ignored) {
                input = null;
            }
            if (input == null) return null;
            try (InputStream in = input) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buffer = new byte[32 * 1024];
                long total = 0;
                int read;
                while ((read = in.read(buffer)) != -1) {
                    total += read;
                    if (total > MAX_TEXT_SOURCE_BYTES) return null;
                    out.write(buffer, 0, read);
                }
                return out.toByteArray();
            }
        } catch (Exception ignored) {
            return null;
        }
    }

    private static File copyToTemp(Context context, byte[] data, Uri uri, File file)
            throws IOException {
        File temp = File.createTempFile("pdf-", ".pdf", context.getCacheDir());
        InputStream input = null;
        try {
            if (uri != null) {
                try {
                    input = context.getContentResolver().openInputStream(uri);
                } catch (Exception ignored) {
                    input = null;
                }
            }
            if (input == null && data != null) {
                input = new ByteArrayInputStream(data);
            }
            if (input == null && file != null && file.isFile()) {
                input = new FileInputStream(file);
            }
            if (input == null) {
                throw new IOException("Could not open PDF file");
            }
            try (InputStream in = input; OutputStream out = new FileOutputStream(temp)) {
                byte[] buffer = new byte[32 * 1024];
                long total = 0;
                int read;
                while ((read = in.read(buffer)) != -1) {
                    total += read;
                    if (total > MAX_COPY_BYTES) {
                        throw new IOException("PDF file is too large to render");
                    }
                    out.write(buffer, 0, read);
                }
            }
            return temp;
        } catch (IOException | RuntimeException e) {
            //noinspection ResultOfMethodCallIgnored
            temp.delete();
            throw e;
        }
    }

    private static void closeQuietly(ParcelFileDescriptor descriptor) {
        if (descriptor != null) {
            try {
                descriptor.close();
            } catch (IOException ignored) {
                // Nothing useful to do while closing the preview.
            }
        }
    }
}
