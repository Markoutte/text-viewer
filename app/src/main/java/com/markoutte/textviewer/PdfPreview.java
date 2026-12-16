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
import java.util.List;

/** Renders PDF pages to JPEG images for the offline WebView preview. */
final class PdfPreview {

    private static final int MAX_PAGES = 40;
    private static final int MAX_PAGE_WIDTH = 1200;
    private static final int MAX_PAGE_HEIGHT = 4000;
    private static final long MAX_TOTAL_IMAGE_BYTES = 20L * 1024 * 1024;
    private static final long MAX_COPY_BYTES = 64L * 1024 * 1024;

    private PdfPreview() {
    }

    static String renderHtml(Context context, byte[] data, Uri uri, File file,
                             boolean dark) throws IOException {
        File tempFile = null;
        ParcelFileDescriptor descriptor = null;
        PdfRenderer renderer = null;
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
            return renderPages(context, renderer, dark);
        } finally {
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
        }
    }

    private static String renderPages(Context context, PdfRenderer renderer, boolean dark)
            throws IOException {
        int totalPages = renderer.getPageCount();
        List<byte[]> pages = new ArrayList<>();
        long totalBytes = 0;
        int limit = Math.min(totalPages, MAX_PAGES);
        for (int index = 0; index < limit; index++) {
            PdfRenderer.Page page = renderer.openPage(index);
            try {
                int pageWidth = page.getWidth();
                int pageHeight = page.getHeight();
                if (pageWidth <= 0 || pageHeight <= 0) continue;
                int targetWidth = Math.min(MAX_PAGE_WIDTH, Math.max(720, pageWidth * 2));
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
                            PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                    ByteArrayOutputStream output = new ByteArrayOutputStream();
                    bitmap.compress(Bitmap.CompressFormat.JPEG, 88, output);
                    byte[] jpeg = output.toByteArray();
                    if (!pages.isEmpty()
                            && totalBytes + jpeg.length > MAX_TOTAL_IMAGE_BYTES) {
                        break;
                    }
                    pages.add(jpeg);
                    totalBytes += jpeg.length;
                    if (totalBytes >= MAX_TOTAL_IMAGE_BYTES) break;
                } finally {
                    bitmap.recycle();
                }
            } finally {
                page.close();
            }
        }
        boolean truncated = pages.size() < totalPages;
        String note = null;
        if (pages.isEmpty()) {
            note = context.getString(R.string.pdf_no_pages);
        } else if (truncated) {
            note = context.getString(R.string.pdf_showing_pages, pages.size(), totalPages);
        }
        return PreviewHtml.pdf(pages, dark,
                context.getString(R.string.pdf_page_alt), note);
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
