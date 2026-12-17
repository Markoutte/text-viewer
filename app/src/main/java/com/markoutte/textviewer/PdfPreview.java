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
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Renders PDF pages on demand to cache files for the offline WebView preview. */
final class PdfPreview {

    private static final int MAX_PAGES = 40;
    private static final int MAX_PAGE_WIDTH = 2400;
    private static final int MAX_PAGE_HEIGHT = 6000;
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
        private final List<PdfTextExtractor.OutlineItem> outline;
        private final int limit;
        private final int screenTarget;
        private final float pageFactor;
        private final Map<Integer, String> extensions = new HashMap<>();
        private boolean closed;

        Session(File pageDir, PdfRenderer renderer, ParcelFileDescriptor descriptor,
                File tempFile, List<PdfTextExtractor.PageText> pageTexts,
                List<PdfTextExtractor.OutlineItem> outline, int limit,
                int screenTarget, float pageFactor) {
            this.pageDir = pageDir;
            this.renderer = renderer;
            this.descriptor = descriptor;
            this.tempFile = tempFile;
            this.pageTexts = pageTexts;
            this.outline = outline == null ? new ArrayList<>() : outline;
            this.limit = limit;
            this.screenTarget = screenTarget;
            this.pageFactor = pageFactor;
        }

        List<PdfTextExtractor.OutlineItem> getOutline() {
            return outline;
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
                return renderPageLocked(pageNumber);
            } catch (Throwable ignored) {
                return null;
            }
        }

        private File renderPageLocked(int pageNumber) throws IOException {
            PdfRenderer.Page page = renderer.openPage(pageNumber - 1);
            try {
                int pageWidth = page.getWidth();
                int pageHeight = page.getHeight();
                if (pageWidth <= 0 || pageHeight <= 0) return null;
                int desiredWidth = Math.max(1440, pageWidth * 3);
                desiredWidth = Math.max(desiredWidth, screenTarget);
                desiredWidth = Math.round(desiredWidth * pageFactor);
                desiredWidth = Math.max(1000, desiredWidth);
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
                    boolean hasText = pageTexts != null && pageNumber - 1 < pageTexts.size()
                            && !pageTexts.get(pageNumber - 1).lines.isEmpty();
                    if (hasText) {
                        try {
                            ByteArrayOutputStream pngOutput = new ByteArrayOutputStream();
                            if (bitmap.compress(Bitmap.CompressFormat.PNG, 100, pngOutput)) {
                                byte[] png = pngOutput.toByteArray();
                                if (png.length <= 2_500_000) {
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
                        bitmap.compress(Bitmap.CompressFormat.JPEG, 95, jpegOutput);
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
                             boolean dark) throws IOException {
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
            List<PdfTextExtractor.PageText> pageTexts = null;
            List<PdfTextExtractor.OutlineItem> outline = null;
            try {
                byte[] pdfBytes = readDocumentBytes(context, data, uri, file);
                if (pdfBytes != null) {
                    PdfTextExtractor.Extracted extracted =
                            PdfTextExtractor.extractDocument(pdfBytes);
                    pageTexts = extracted.pages;
                    outline = extracted.outline;
                }
            } catch (Throwable ignored) {
                // Text selection and outline are enhancements; page rendering still works.
            }
            int totalPages = renderer.getPageCount();
            int limit = Math.min(totalPages, MAX_PAGES);
            pageDir = createPageDirectory(context);
            if (limit <= 0) {
                String html = PreviewHtml.pdf(new ArrayList<String>(), new ArrayList<int[]>(),
                        pageTexts, dark, context.getString(R.string.pdf_page_alt),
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
            int screenWidth = 0;
            try {
                android.util.DisplayMetrics metrics = context.getResources().getDisplayMetrics();
                if (metrics != null) screenWidth = metrics.widthPixels;
            } catch (Throwable ignored) {
                screenWidth = 0;
            }
            int screenTarget = Math.round(screenWidth * 1.5f);
            float pageFactor = pageFactorFor(limit);
            List<String> pageUrls = new ArrayList<>();
            List<int[]> pageSizes = new ArrayList<>();
            for (int i = 0; i < limit; i++) {
                pageUrls.add("pages/page-" + (i + 1));
                int width = 0;
                int height = 0;
                if (pageTexts != null && i < pageTexts.size()) {
                    PdfTextExtractor.PageText text = pageTexts.get(i);
                    if (text != null && text.width > 0 && text.height > 0) {
                        width = (int) Math.round(text.width);
                        height = (int) Math.round(text.height);
                    }
                }
                if (width <= 0 || height <= 0) {
                    PdfRenderer.Page page = renderer.openPage(i);
                    try {
                        width = page.getWidth();
                        height = page.getHeight();
                    } finally {
                        page.close();
                    }
                }
                if (width <= 0 || height <= 0) {
                    width = 612;
                    height = 792;
                }
                pageSizes.add(new int[]{width, height});
            }
            boolean truncated = limit < totalPages;
            String note = truncated
                    ? context.getString(R.string.pdf_showing_pages, limit, totalPages)
                    : null;
            String html = PreviewHtml.pdf(pageUrls, pageSizes, pageTexts, dark,
                    context.getString(R.string.pdf_page_alt), note);
            Session session = new Session(pageDir, renderer, descriptor, tempFile,
                    pageTexts, outline, limit, screenTarget, pageFactor);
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

    private static float pageFactorFor(int limit) {
        if (limit <= 3) return 1.0f;
        if (limit <= 10) return 0.86f;
        if (limit <= 20) return 0.74f;
        return 0.64f;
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
