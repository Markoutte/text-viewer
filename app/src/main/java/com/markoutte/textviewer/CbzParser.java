package com.markoutte.textviewer;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** Extracts images from a CBZ archive and builds a local comic reading page. */
final class CbzParser {
    private static final long MAX_TOTAL_BYTES = 512L * 1024 * 1024;
    private static final long MAX_PAGE_BYTES = 32L * 1024 * 1024;
    private static final int MAX_PAGES = 2000;
    private static int sessionCounter;

    private CbzParser() {
    }

    static final class Result {
        final String html;
        final File resourceRoot;
        final int pageCount;
        final long archiveSize;

        Result(String html, File resourceRoot, int pageCount, long archiveSize) {
            this.html = html;
            this.resourceRoot = resourceRoot;
            this.pageCount = pageCount;
            this.archiveSize = archiveSize;
        }
    }

    private static final class Page {
        final String sourceName;
        final String fileName;

        Page(String sourceName, String fileName) {
            this.sourceName = sourceName;
            this.fileName = fileName;
        }
    }

    static Result parse(Context context, Uri uri, File file, boolean dark) throws Exception {
        if (context == null) throw new IOException("Missing context");
        int session;
        synchronized (CbzParser.class) {
            session = ++sessionCounter;
        }
        File root = new File(context.getCacheDir(),
                "cbz-" + System.currentTimeMillis() + "-" + session);
        if (!root.mkdirs()) throw new IOException("Could not create CBZ cache");
        long totalBytes = 0L;
        try {
            List<Page> pages = new ArrayList<>();
            InputStream opened = null;
            if (uri != null) {
                opened = context.getContentResolver().openInputStream(uri);
            } else if (file != null) {
                opened = new FileInputStream(file);
            }
            if (opened == null) throw new IOException("Could not open CBZ");
            byte[] buffer = new byte[32 * 1024];
            try (InputStream input = new BufferedInputStream(opened);
                 ZipInputStream zip = new ZipInputStream(input)) {
                ZipEntry entry;
                while ((entry = zip.getNextEntry()) != null) {
                    if (entry.isDirectory()) continue;
                    String name = normalizeName(entry.getName());
                    if (name == null || !isImageName(name) || isIgnoredName(name)) continue;
                    if (pages.size() >= MAX_PAGES) {
                        throw new IOException(context.getString(R.string.cbz_too_large));
                    }
                    String extension = extensionOf(name);
                    int index = pages.size() + 1;
                    File output = new File(root, "page-" + index + "." + extension);
                    long entryBytes = 0L;
                    try (OutputStream out = new FileOutputStream(output)) {
                        int read;
                        while ((read = zip.read(buffer)) != -1) {
                            entryBytes += read;
                            totalBytes += read;
                            if (entryBytes > MAX_PAGE_BYTES || totalBytes > MAX_TOTAL_BYTES) {
                                throw new IOException(context.getString(
                                        R.string.cbz_too_large));
                            }
                            out.write(buffer, 0, read);
                        }
                    }
                    if (entryBytes <= 0) {
                        //noinspection ResultOfMethodCallIgnored
                        output.delete();
                        continue;
                    }
                    pages.add(new Page(name, output.getName()));
                }
            }
            if (pages.isEmpty()) {
                throw new IOException(context.getString(R.string.cbz_empty));
            }
            pages.sort((left, right) -> compareNatural(left.sourceName, right.sourceName));
            StringBuilder body = new StringBuilder(pages.size() * 96);
            StringBuilder panelsJson = new StringBuilder(pages.size() * 48);
            panelsJson.append('[');
            int detectedPanels = 0;
            for (int i = 0; i < pages.size(); i++) {
                String alt = context.getString(R.string.pdf_page_alt, i + 1);
                body.append("<div class=\"comic-page-wrap\" data-comic-page=\"")
                        .append(i + 1)
                        .append("\"><img class=\"comic-page\" src=\"/")
                        .append(pages.get(i).fileName)
                        .append("\" alt=\"")
                        .append(escapeAttr(alt))
                        .append("\" loading=\"lazy\" decoding=\"async\"></div>\n");
                List<float[]> panels = ComicPanelDetector.detect(
                        new File(root, pages.get(i).fileName));
                if (panels.isEmpty()) {
                    panels.add(new float[]{0f, 0f, 1f, 1f});
                }
                detectedPanels += panels.size();
                if (i > 0) panelsJson.append(',');
                panelsJson.append('[');
                for (int j = 0; j < panels.size(); j++) {
                    if (j > 0) panelsJson.append(',');
                    float[] rect = panels.get(j);
                    panelsJson.append('[');
                    for (int k = 0; k < rect.length; k++) {
                        if (k > 0) panelsJson.append(',');
                        panelsJson.append(Math.round(rect[k] * 10000) / 10000f);
                    }
                    panelsJson.append(']');
                }
                panelsJson.append(']');
            }
            panelsJson.append(']');
            long archiveSize = archiveSize(context, uri, file);
            if (archiveSize <= 0) archiveSize = totalBytes;
            AppLog.log("FILE", "cbz parsed pages=" + pages.size()
                    + " panels=" + detectedPanels + " bytes=" + archiveSize);
            return new Result(PreviewHtml.comic(body.toString(), panelsJson.toString(),
                    context.getString(R.string.comic_guided),
                    context.getString(R.string.comic_pages), dark),
                    root, pages.size(), archiveSize);
        } catch (Exception failure) {
            EpubParser.deleteDirectory(root);
            throw failure;
        }
    }

    private static long archiveSize(Context context, Uri uri, File file) {
        if (file != null && file.isFile()) return file.length();
        if (uri == null) return 0L;
        try (Cursor cursor = context.getContentResolver().query(uri,
                new String[]{OpenableColumns.SIZE}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst() && !cursor.isNull(0)) {
                return cursor.getLong(0);
            }
        } catch (Exception ignored) {
            // Size is optional.
        }
        return 0L;
    }

    private static String normalizeName(String raw) {
        if (raw == null) return null;
        String name = raw.replace('\\', '/').trim();
        while (name.startsWith("/")) name = name.substring(1);
        if (name.isEmpty() || name.indexOf('\0') >= 0) return null;
        return name;
    }

    private static boolean isIgnoredName(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        if (lower.startsWith("__macosx/") || lower.contains("/__macosx/")) return true;
        int slash = lower.lastIndexOf('/');
        String base = slash >= 0 ? lower.substring(slash + 1) : lower;
        if (base.startsWith(".")) return true;
        return "thumbs.db".equals(base) || "desktop.ini".equals(base);
    }

    private static boolean isImageName(String name) {
        String ext = extensionOf(name);
        return "jpg".equals(ext) || "jpeg".equals(ext) || "png".equals(ext)
                || "webp".equals(ext) || "gif".equals(ext) || "bmp".equals(ext)
                || "avif".equals(ext) || "svg".equals(ext);
    }

    private static String extensionOf(String name) {
        int dot = name.lastIndexOf('.');
        if (dot < 0 || dot == name.length() - 1) return "";
        return name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    private static int compareNatural(String left, String right) {
        String a = left == null ? "" : left.replace('\\', '/').toLowerCase(Locale.ROOT);
        String b = right == null ? "" : right.replace('\\', '/').toLowerCase(Locale.ROOT);
        int i = 0;
        int j = 0;
        while (i < a.length() && j < b.length()) {
            char ca = a.charAt(i);
            char cb = b.charAt(j);
            if (Character.isDigit(ca) && Character.isDigit(cb)) {
                int aStart = i;
                while (i < a.length() && Character.isDigit(a.charAt(i))) i++;
                int bStart = j;
                while (j < b.length() && Character.isDigit(b.charAt(j))) j++;
                int aSignificant = aStart;
                while (aSignificant < i - 1 && a.charAt(aSignificant) == '0') aSignificant++;
                int bSignificant = bStart;
                while (bSignificant < j - 1 && b.charAt(bSignificant) == '0') bSignificant++;
                int aLength = i - aSignificant;
                int bLength = j - bSignificant;
                if (aLength != bLength) return Integer.compare(aLength, bLength);
                for (int k = 0; k < aLength; k++) {
                    int cmp = Character.compare(a.charAt(aSignificant + k),
                            b.charAt(bSignificant + k));
                    if (cmp != 0) return cmp;
                }
                continue;
            }
            if (ca != cb) return Character.compare(ca, cb);
            i++;
            j++;
        }
        return Integer.compare(a.length() - i, b.length() - j);
    }

    private static String escapeAttr(String value) {
        if (value == null) return "";
        return value.replace("&", "&amp;").replace("\"", "&quot;")
                .replace("<", "&lt;").replace(">", "&gt;");
    }
}
