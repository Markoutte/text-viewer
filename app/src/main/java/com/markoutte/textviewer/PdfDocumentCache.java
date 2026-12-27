package com.markoutte.textviewer;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Typeface;
import android.net.Uri;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/** Persistent cache of parsed PDF text layers, outlines and source document copies. */
final class PdfDocumentCache {

    interface ProgressListener {
        void onProgress(int percent);
    }

    static final class Loaded {
        final List<PdfTextExtractor.PageText> pages;
        final List<PdfTextExtractor.OutlineItem> outline;
        final List<String> layers;

        Loaded(List<PdfTextExtractor.PageText> pages,
               List<PdfTextExtractor.OutlineItem> outline,
               List<String> layers) {
            this.pages = pages;
            this.outline = outline;
            this.layers = layers;
        }
    }

    static final class Entry {
        File dir;
        String key;
        String fingerprint;
        String name;
        long createdAt;
        long updatedAt;
        int pageCount;
        int textPageCount;
        int lineCount;
        int outlineCount;
        boolean documentStored;
        long documentSize;
        long parsedSize;
        long totalSize;
    }

    private static final String ROOT_DIR = "pdf-cache";
    private static final String META_FILE = "meta.json";
    private static final String PARSED_FILE = "parsed.bin";
    private static final String LAYERS_FILE = "layers.bin";
    private static final String DOCUMENT_FILE = "document.pdf";
    private static final int FORMAT_VERSION = 1;
    private static final int LAYERS_FORMAT_VERSION = 1;
    private static final int MAGIC = 0x50444643;
    private static final int LAYERS_MAGIC = 0x5044464C;
    private static final int MAX_PAGES = 200_000;
    private static final int MAX_LINES_PER_PAGE = 500_000;
    private static final int MAX_TEXT_LENGTH = 4_000_000;
    private static final int MAX_OUTLINE_ITEMS = 200_000;

    private PdfDocumentCache() {
    }

    static synchronized Loaded load(Context context, String key, String fingerprint,
                                    int expectedPages) {
        if (context == null || key == null || key.isEmpty()
                || fingerprint == null || fingerprint.isEmpty()) {
            return null;
        }
        File dir = directory(context, key);
        if (!dir.isDirectory()) return null;
        try {
            JSONObject meta = new JSONObject(readText(new File(dir, META_FILE)));
            if (meta.optInt("version", 0) != FORMAT_VERSION) {
                deleteDirectory(dir);
                return null;
            }
            if (!key.equals(meta.optString("key", ""))
                    || !fingerprint.equals(meta.optString("fingerprint", ""))) {
                deleteDirectory(dir);
                return null;
            }
            File parsedFile = new File(dir, PARSED_FILE);
            if (!parsedFile.isFile()) {
                deleteDirectory(dir);
                return null;
            }
            Loaded loaded = readParsed(parsedFile);
            if (loaded == null || (expectedPages > 0 && loaded.pages.size() != expectedPages)) {
                deleteDirectory(dir);
                return null;
            }
            List<String> layers = readLayers(new File(dir, LAYERS_FILE),
                    loaded.pages.size());
            if (layers == null) {
                try {
                    layers = buildLayers(loaded.pages);
                    writeLayersAtomic(dir, layers);
                } catch (Throwable ignored) {
                    layers = null;
                }
            }
            return new Loaded(loaded.pages, loaded.outline, layers);
        } catch (Throwable ignored) {
            deleteDirectory(dir);
            return null;
        }
    }

    static synchronized boolean save(Context context, String key, String fingerprint,
                                     String name, List<PdfTextExtractor.PageText> pages,
                                     List<String> preparedLayers,
                                     List<PdfTextExtractor.OutlineItem> outline,
                                     byte[] sourceData, Uri sourceUri, File sourceFile,
                                     ProgressListener listener) {
        if (context == null || key == null || key.isEmpty()
                || fingerprint == null || fingerprint.isEmpty() || pages == null) {
            return false;
        }
        File root = root(context);
        File targetDir = directory(context, key);
        File tempDir = new File(root, "." + dirName(key) + ".tmp");
        boolean success = false;
        try {
            if (!root.isDirectory() && !root.mkdirs()) return false;
            deleteDirectory(tempDir);
            if (!tempDir.mkdirs()) return false;
            if (listener != null) listener.onProgress(2);

            List<PdfTextExtractor.OutlineItem> safeOutline =
                    outline == null ? Collections.emptyList() : outline;
            File parsedFile = new File(tempDir, PARSED_FILE);
            writeParsed(parsedFile, pages, safeOutline);
            try {
                List<String> layers = layersForPages(pages, preparedLayers);
                writeLayers(new File(tempDir, LAYERS_FILE), layers);
            } catch (Throwable ignored) {
                // The layer cache is optional; parsed data still works.
                new File(tempDir, LAYERS_FILE).delete();
            }
            if (listener != null) listener.onProgress(55);

            File documentFile = new File(tempDir, DOCUMENT_FILE);
            boolean documentStored = false;
            try {
                documentStored = copyDocument(context, documentFile, sourceData,
                        sourceUri, sourceFile, listener);
                if (!documentStored) documentFile.delete();
            } catch (Throwable ignored) {
                documentFile.delete();
                documentStored = false;
            }
            if (listener != null) listener.onProgress(Math.max(55, 92));

            long now = System.currentTimeMillis();
            long createdAt = readCreatedAt(targetDir);
            if (createdAt <= 0) createdAt = now;
            JSONObject meta = new JSONObject();
            meta.put("version", FORMAT_VERSION);
            meta.put("key", key);
            meta.put("fingerprint", fingerprint);
            meta.put("name", name == null || name.trim().isEmpty() ? "PDF" : name);
            meta.put("createdAt", createdAt);
            meta.put("updatedAt", now);
            meta.put("pageCount", pages.size());
            meta.put("textPageCount", countTextPages(pages));
            meta.put("lineCount", countLines(pages));
            meta.put("outlineCount", countOutlineItems(safeOutline));
            meta.put("documentStored", documentStored);
            meta.put("documentSize", documentStored ? documentFile.length() : 0L);
            meta.put("parsedSize", parsedFile.length());
            writeText(new File(tempDir, META_FILE), meta.toString());

            deleteDirectory(targetDir);
            if (!tempDir.renameTo(targetDir)) {
                throw new IOException("Could not store PDF cache");
            }
            success = true;
            if (listener != null) listener.onProgress(100);
            return true;
        } catch (Throwable ignored) {
            return false;
        } finally {
            if (!success) deleteDirectory(tempDir);
        }
    }

    static synchronized List<Entry> list(Context context) {
        List<Entry> entries = new ArrayList<>();
        if (context == null) return entries;
        File root = root(context);
        File[] children = root.listFiles();
        if (children == null) return entries;
        for (File child : children) {
            if (child == null || !child.isDirectory() || child.getName().startsWith(".")) {
                continue;
            }
            Entry entry = readEntry(child);
            if (entry != null) entries.add(entry);
        }
        entries.sort((left, right) -> Long.compare(right.updatedAt, left.updatedAt));
        return entries;
    }

    static synchronized void delete(Context context, Entry entry) {
        if (entry != null && entry.dir != null) deleteDirectory(entry.dir);
    }

    static synchronized void clearAll(Context context) {
        if (context == null) return;
        File root = root(context);
        File[] children = root.listFiles();
        if (children == null) return;
        for (File child : children) {
            if (child != null) deleteDirectory(child);
        }
    }

    private static Entry readEntry(File dir) {
        try {
            File metaFile = new File(dir, META_FILE);
            File parsedFile = new File(dir, PARSED_FILE);
            if (!metaFile.isFile() || !parsedFile.isFile()) return null;
            JSONObject meta = new JSONObject(readText(metaFile));
            if (meta.optInt("version", 0) != FORMAT_VERSION) return null;
            Entry entry = new Entry();
            entry.dir = dir;
            entry.key = meta.optString("key", "");
            entry.fingerprint = meta.optString("fingerprint", "");
            entry.name = meta.optString("name", "PDF");
            entry.createdAt = meta.optLong("createdAt", 0L);
            entry.updatedAt = meta.optLong("updatedAt", 0L);
            entry.pageCount = Math.max(0, meta.optInt("pageCount", 0));
            entry.textPageCount = Math.max(0, meta.optInt("textPageCount", 0));
            entry.lineCount = Math.max(0, meta.optInt("lineCount", 0));
            entry.outlineCount = Math.max(0, meta.optInt("outlineCount", 0));
            entry.documentStored = meta.optBoolean("documentStored", false)
                    && new File(dir, DOCUMENT_FILE).isFile();
            entry.documentSize = entry.documentStored
                    ? new File(dir, DOCUMENT_FILE).length()
                    : Math.max(0L, meta.optLong("documentSize", 0L));
            entry.parsedSize = parsedFile.length();
            entry.totalSize = directorySize(dir);
            if (entry.key == null || entry.key.isEmpty()) return null;
            return entry;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static long readCreatedAt(File dir) {
        try {
            File metaFile = new File(dir, META_FILE);
            if (!metaFile.isFile()) return 0L;
            return new JSONObject(readText(metaFile)).optLong("createdAt", 0L);
        } catch (Throwable ignored) {
            return 0L;
        }
    }

    private static File root(Context context) {
        return new File(context.getFilesDir(), ROOT_DIR);
    }

    private static File directory(Context context, String key) {
        return new File(root(context), dirName(key));
    }

    private static String dirName(String key) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] bytes = digest.digest(key.getBytes(StandardCharsets.UTF_8));
            StringBuilder builder = new StringBuilder(bytes.length * 2);
            for (byte value : bytes) {
                builder.append(String.format(Locale.US, "%02x", value & 0xff));
            }
            return builder.toString();
        } catch (Exception ignored) {
            return Integer.toHexString(key.hashCode());
        }
    }

    private static void writeParsed(File file, List<PdfTextExtractor.PageText> pages,
                                    List<PdfTextExtractor.OutlineItem> outline)
            throws IOException {
        try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(
                new FileOutputStream(file)))) {
            out.writeInt(MAGIC);
            out.writeInt(FORMAT_VERSION);
            out.writeInt(pages.size());
            for (PdfTextExtractor.PageText page : pages) {
                if (page == null) {
                    out.writeBoolean(false);
                    continue;
                }
                out.writeBoolean(true);
                out.writeDouble(page.width);
                out.writeDouble(page.height);
                out.writeInt(page.lines.size());
                for (PdfTextExtractor.Line line : page.lines) {
                    if (line == null) {
                        out.writeBoolean(false);
                        continue;
                    }
                    out.writeBoolean(true);
                    out.writeDouble(line.x);
                    out.writeDouble(line.y);
                    out.writeDouble(line.width);
                    out.writeDouble(line.height);
                    out.writeDouble(line.rotate);
                    writeString(out, line.text);
                }
            }
            writeOutline(out, outline == null ? Collections.emptyList() : outline, 0,
                    new int[]{0});
        }
    }

    private static Loaded readParsed(File file) throws IOException {
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(
                new FileInputStream(file)))) {
            if (in.readInt() != MAGIC || in.readInt() != FORMAT_VERSION) return null;
            int pageCount = in.readInt();
            if (pageCount < 0 || pageCount > MAX_PAGES) return null;
            List<PdfTextExtractor.PageText> pages = new ArrayList<>(pageCount);
            for (int i = 0; i < pageCount; i++) {
                if (!in.readBoolean()) {
                    pages.add(null);
                    continue;
                }
                double width = in.readDouble();
                double height = in.readDouble();
                int lineCount = in.readInt();
                if (lineCount < 0 || lineCount > MAX_LINES_PER_PAGE) return null;
                PdfTextExtractor.PageText page = new PdfTextExtractor.PageText(width, height);
                for (int j = 0; j < lineCount; j++) {
                    if (!in.readBoolean()) continue;
                    double x = in.readDouble();
                    double y = in.readDouble();
                    double lineWidth = in.readDouble();
                    double lineHeight = in.readDouble();
                    double rotate = in.readDouble();
                    String text = readString(in);
                    page.lines.add(new PdfTextExtractor.Line(
                            x, y, lineWidth, lineHeight, rotate, text));
                }
                pages.add(page);
            }
            List<PdfTextExtractor.OutlineItem> outline =
                    readOutlineList(in, 0, new int[]{0});
            if (outline == null) return null;
            return new Loaded(pages, outline, null);
        } catch (IOException e) {
            return null;
        }
    }

    private static void writeOutline(DataOutputStream out,
                                     List<PdfTextExtractor.OutlineItem> items, int depth,
                                     int[] counter) throws IOException {
        if (depth > 64 || counter[0] > MAX_OUTLINE_ITEMS) {
            throw new IOException("Outline is too deep");
        }
        out.writeInt(items.size());
        for (PdfTextExtractor.OutlineItem item : items) {
            if (item == null) {
                out.writeBoolean(false);
                continue;
            }
            counter[0]++;
            if (counter[0] > MAX_OUTLINE_ITEMS) throw new IOException("Outline too large");
            out.writeBoolean(true);
            writeString(out, item.title);
            out.writeInt(item.page);
            writeOutline(out, item.children, depth + 1, counter);
        }
    }

    private static List<PdfTextExtractor.OutlineItem> readOutlineList(
            DataInputStream in, int depth, int[] counter) throws IOException {
        if (depth > 64) return null;
        int count = in.readInt();
        if (count < 0 || count > MAX_OUTLINE_ITEMS) return null;
        List<PdfTextExtractor.OutlineItem> items = new ArrayList<>(Math.min(count, 1024));
        for (int i = 0; i < count; i++) {
            if (!in.readBoolean()) continue;
            counter[0]++;
            if (counter[0] > MAX_OUTLINE_ITEMS) return null;
            String title = readString(in);
            int page = in.readInt();
            List<PdfTextExtractor.OutlineItem> children =
                    readOutlineList(in, depth + 1, counter);
            if (children == null) return null;
            PdfTextExtractor.OutlineItem item =
                    new PdfTextExtractor.OutlineItem(title, page);
            item.children.addAll(children);
            items.add(item);
        }
        return items;
    }

    static List<String> buildLayers(List<PdfTextExtractor.PageText> pages) {
        List<String> layers = new ArrayList<>(pages == null ? 0 : pages.size());
        if (pages != null) {
            for (PdfTextExtractor.PageText page : pages) {
                String html = PreviewHtml.pdfTextLayerHtml(page);
                layers.add(html == null ? "" : html);
            }
        }
        return layers;
    }

    private static List<String> layersForPages(List<PdfTextExtractor.PageText> pages,
                                                List<String> preparedLayers) {
        if (preparedLayers == null || pages == null
                || preparedLayers.size() != pages.size()) {
            return buildLayers(pages);
        }
        List<String> layers = new ArrayList<>(preparedLayers.size());
        for (String layer : preparedLayers) {
            layers.add(layer == null ? "" : layer);
        }
        return layers;
    }

    private static void writeLayers(File file, List<String> layers) throws IOException {
        try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(
                new GZIPOutputStream(new FileOutputStream(file))))) {
            out.writeInt(LAYERS_MAGIC);
            out.writeInt(LAYERS_FORMAT_VERSION);
            out.writeInt(layers.size());
            for (String layer : layers) writeString(out, layer == null ? "" : layer);
        }
    }

    private static List<String> readLayers(File file, int expectedPages) {
        if (!file.isFile()) return null;
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(
                new GZIPInputStream(new FileInputStream(file))))) {
            if (in.readInt() != LAYERS_MAGIC
                    || in.readInt() != LAYERS_FORMAT_VERSION) return null;
            int count = in.readInt();
            if (count < 0 || count > MAX_PAGES || count != expectedPages) return null;
            List<String> layers = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                layers.add(readString(in));
            }
            return layers;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static void writeLayersAtomic(File dir, List<String> layers) {
        File temp = new File(dir, LAYERS_FILE + ".tmp");
        File target = new File(dir, LAYERS_FILE);
        try {
            writeLayers(temp, layers);
            if (!temp.renameTo(target)) {
                deleteFile(target);
                if (!temp.renameTo(target)) temp.delete();
            }
        } catch (Throwable ignored) {
            temp.delete();
        }
    }

    private static void deleteFile(File file) {
        if (file != null && file.exists()) {
            //noinspection ResultOfMethodCallIgnored
            file.delete();
        }
    }

    private static void writeString(DataOutputStream out, String value) throws IOException {
        if (value == null) {
            out.writeInt(-1);
            return;
        }
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        out.writeInt(bytes.length);
        out.write(bytes);
    }

    private static String readString(DataInputStream in) throws IOException {
        int length = in.readInt();
        if (length < 0) return "";
        if (length > MAX_TEXT_LENGTH) throw new IOException("String is too long");
        byte[] bytes = new byte[length];
        in.readFully(bytes);
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private static int countTextPages(List<PdfTextExtractor.PageText> pages) {
        int count = 0;
        if (pages == null) return 0;
        for (PdfTextExtractor.PageText page : pages) {
            if (page != null && page.lines != null && !page.lines.isEmpty()) count++;
        }
        return count;
    }

    private static int countLines(List<PdfTextExtractor.PageText> pages) {
        int count = 0;
        if (pages == null) return 0;
        for (PdfTextExtractor.PageText page : pages) {
            if (page == null || page.lines == null) continue;
            count += page.lines.size();
        }
        return count;
    }

    private static int countOutlineItems(List<PdfTextExtractor.OutlineItem> items) {
        if (items == null || items.isEmpty()) return 0;
        int count = 0;
        for (PdfTextExtractor.OutlineItem item : items) {
            if (item == null) continue;
            count += 1 + countOutlineItems(item.children);
        }
        return count;
    }

    private static boolean copyDocument(Context context, File target, byte[] sourceData,
                                        Uri sourceUri, File sourceFile,
                                        ProgressListener listener) throws IOException {
        InputStream in = null;
        long total = -1;
        if (sourceData != null && sourceData.length > 0) {
            total = sourceData.length;
            try (OutputStream out = new BufferedOutputStream(new FileOutputStream(target))) {
                out.write(sourceData);
            }
            if (listener != null) listener.onProgress(90);
            return true;
        }
        if (sourceFile != null && sourceFile.isFile()) {
            total = sourceFile.length();
            in = new FileInputStream(sourceFile);
        } else if (sourceUri != null) {
            try {
                in = context.getContentResolver().openInputStream(sourceUri);
            } catch (Exception ignored) {
                in = null;
            }
        }
        if (in == null) return false;
        try (InputStream input = in;
             OutputStream out = new BufferedOutputStream(new FileOutputStream(target))) {
            byte[] buffer = new byte[32 * 1024];
            long copied = 0;
            int lastPercent = -1;
            int read;
            while ((read = input.read(buffer)) != -1) {
                out.write(buffer, 0, read);
                copied += read;
                if (listener != null && total > 0) {
                    int percent = 55 + (int) Math.min(35L, copied * 35L / total);
                    if (percent != lastPercent) {
                        lastPercent = percent;
                        listener.onProgress(percent);
                    }
                }
            }
            if (listener != null) listener.onProgress(90);
            return true;
        } catch (IOException e) {
            target.delete();
            throw e;
        }
    }

    private static String readText(File file) throws IOException {
        try (InputStream in = new BufferedInputStream(new FileInputStream(file))) {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
                if (out.size() > 1_000_000) throw new IOException("Metadata is too large");
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static void writeText(File file, String text) throws IOException {
        try (OutputStream out = new BufferedOutputStream(new FileOutputStream(file))) {
            out.write(text.getBytes(StandardCharsets.UTF_8));
        }
    }

    private static long directorySize(File dir) {
        if (dir == null || !dir.exists()) return 0L;
        if (dir.isFile()) return dir.length();
        long size = 0L;
        File[] children = dir.listFiles();
        if (children != null) {
            for (File child : children) {
                if (child != null) size += directorySize(child);
            }
        }
        return size;
    }

    private static void deleteDirectory(File dir) {
        if (dir == null || !dir.exists()) return;
        if (dir.isDirectory()) {
            File[] children = dir.listFiles();
            if (children != null) {
                for (File child : children) deleteDirectory(child);
            }
        }
        //noinspection ResultOfMethodCallIgnored
        dir.delete();
    }

    private static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    static void showManagerDialog(final Activity activity) {
        final LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(activity, 20);
        root.setPadding(pad, dp(activity, 14), pad, dp(activity, 6));

        final TextView totalView = new TextView(activity);
        totalView.setTextColor(activity.getColor(R.color.text_secondary));
        totalView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        totalView.setPadding(0, 0, 0, dp(activity, 8));
        root.addView(totalView, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        final LinearLayout list = new LinearLayout(activity);
        list.setOrientation(LinearLayout.VERTICAL);
        final ScrollView scroll = new ScrollView(activity);
        scroll.addView(list, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        final AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle(R.string.cached_data_title)
                .setView(root)
                .setNegativeButton(android.R.string.ok, null)
                .setNeutralButton(R.string.cached_data_clear_all, null)
                .create();
        dialog.setOnShowListener(d -> {
            Button clearButton = dialog.getButton(AlertDialog.BUTTON_NEUTRAL);
            if (clearButton != null) {
                clearButton.setOnClickListener(v -> {
                    if (list(activity).isEmpty()) return;
                    new AlertDialog.Builder(activity)
                            .setTitle(R.string.cached_data_clear_confirm_title)
                            .setMessage(R.string.cached_data_clear_confirm_message)
                            .setPositiveButton(R.string.cached_data_clear_all,
                                    (confirm, which) -> {
                                        clearAll(activity);
                                        PillNotifications.makeText(activity,
                                                R.string.cached_data_cleared,
                                                PillNotifications.LENGTH_SHORT).show();
                                        populateManager(activity, list, totalView, dialog);
                                    })
                            .setNegativeButton(android.R.string.cancel, null)
                            .show();
                });
            }
            populateManager(activity, list, totalView, dialog);
        });
        dialog.show();
    }

    private static void populateManager(final Activity activity, final LinearLayout list,
                                        final TextView totalView, final AlertDialog dialog) {
        list.removeAllViews();
        List<Entry> entries = list(activity);
        long totalSize = 0L;
        for (Entry entry : entries) totalSize += entry.totalSize;
        totalView.setText(activity.getString(R.string.cached_data_total,
                entries.size(), Util.formatBytes(totalSize)));
        Button clearButton = dialog.getButton(AlertDialog.BUTTON_NEUTRAL);
        if (clearButton != null) clearButton.setEnabled(!entries.isEmpty());

        int primary = activity.getColor(R.color.text_primary);
        int secondary = activity.getColor(R.color.text_secondary);
        int accent = activity.getColor(R.color.accent);
        int divider = activity.getColor(R.color.divider);
        if (entries.isEmpty()) {
            TextView empty = new TextView(activity);
            empty.setText(R.string.cached_data_empty);
            empty.setTextColor(secondary);
            empty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(0, dp(activity, 28), 0, dp(activity, 28));
            list.addView(empty, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT));
            return;
        }
        for (final Entry entry : entries) {
            LinearLayout row = new LinearLayout(activity);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(0, dp(activity, 10), 0, dp(activity, 10));

            TextView nameView = new TextView(activity);
            nameView.setText(entry.name);
            nameView.setTextColor(primary);
            nameView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
            nameView.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            nameView.setMaxLines(2);
            nameView.setEllipsize(TextUtils.TruncateAt.MIDDLE);
            row.addView(nameView, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT));

            if (entry.key != null && !entry.key.isEmpty()) {
                TextView keyView = new TextView(activity);
                keyView.setText(entry.key);
                keyView.setTextColor(secondary);
                keyView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
                keyView.setMaxLines(1);
                keyView.setEllipsize(TextUtils.TruncateAt.MIDDLE);
                row.addView(keyView, new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT));
            }

            StringBuilder details = new StringBuilder();
            if (entry.documentStored) {
                details.append(activity.getString(R.string.cached_data_document_cached,
                        Util.formatBytes(entry.documentSize)));
            } else {
                details.append(activity.getString(R.string.cached_data_document_not_cached));
            }
            details.append('\n').append(activity.getString(
                    R.string.cached_data_pages, entry.pageCount));
            details.append('\n').append(activity.getString(
                    R.string.cached_data_text, entry.textPageCount, entry.lineCount));
            details.append('\n').append(activity.getString(
                    R.string.cached_data_outline, entry.outlineCount));
            details.append('\n').append(activity.getString(
                    R.string.cached_data_size, Util.formatBytes(entry.totalSize)));
            if (entry.updatedAt > 0) {
                details.append('\n').append(activity.getString(
                        R.string.cached_data_updated,
                        CommentStore.formatTimestamp(activity, entry.updatedAt)));
            }
            TextView detailsView = new TextView(activity);
            detailsView.setText(details.toString());
            detailsView.setTextColor(secondary);
            detailsView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            detailsView.setLineSpacing(dp(activity, 2), 1f);
            row.addView(detailsView, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT));

            TextView deleteView = new TextView(activity);
            deleteView.setText(R.string.cached_data_delete);
            deleteView.setTextColor(accent);
            deleteView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
            deleteView.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            deleteView.setGravity(Gravity.END);
            deleteView.setPadding(dp(activity, 10), dp(activity, 8),
                    dp(activity, 4), dp(activity, 4));
            TypedValue rippleValue = new TypedValue();
            if (activity.getTheme().resolveAttribute(
                    android.R.attr.selectableItemBackgroundBorderless, rippleValue, true)) {
                deleteView.setBackgroundResource(rippleValue.resourceId);
            }
            deleteView.setClickable(true);
            deleteView.setOnClickListener(v -> new AlertDialog.Builder(activity)
                    .setTitle(R.string.cached_data_delete_confirm_title)
                    .setMessage(R.string.cached_data_delete_confirm_message)
                    .setPositiveButton(R.string.cached_data_delete, (confirm, which) -> {
                        delete(activity, entry);
                        PillNotifications.makeText(activity, R.string.cached_data_deleted,
                                PillNotifications.LENGTH_SHORT).show();
                        populateManager(activity, list, totalView, dialog);
                    })
                    .setNegativeButton(android.R.string.cancel, null)
                    .show());
            row.addView(deleteView, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT));

            list.addView(row, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT));
            View line = new View(activity);
            line.setBackgroundColor(divider);
            list.addView(line, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, dp(activity, 1))));
        }
    }
}
