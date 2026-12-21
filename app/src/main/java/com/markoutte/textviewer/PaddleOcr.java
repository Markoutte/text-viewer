package com.markoutte.textviewer;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.media.ExifInterface;
import android.os.Build;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.FloatBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtSession;

/**
 * On-device PaddleOCR PP-OCRv5 text detection and recognition using ONNX Runtime.
 *
 * <p>Large comic pages are detected in overlapping tiles to preserve small speech-bubble
 * text. Detected word fragments are merged into text lines before recognition. Recognition
 * uses contrast/inversion/rotation augmentation for stylised comic lettering and supports
 * an automatic script-based language choice.</p>
 */
final class PaddleOcr {
    enum Language {
        AUTO("auto", null, null),
        RU("ru", "rec_eslav.onnx", "ocr/dict_eslav.txt"),
        EN("en", "rec_en.onnx", "ocr/dict_en.txt"),
        ZH("zh", "rec_ch.onnx", "ocr/dict_ch.txt");

        final String code;
        final String modelAssetName;
        final String dictAsset;
        final String modelAsset;

        Language(String code, String modelAssetName, String dictAsset) {
            this.code = code;
            this.modelAssetName = modelAssetName;
            this.dictAsset = dictAsset;
            this.modelAsset = modelAssetName == null ? null : "ocr/" + modelAssetName;
        }

        static Language fromCode(String value) {
            if (value != null) {
                for (Language language : values()) {
                    if (language.code.equalsIgnoreCase(value)) return language;
                }
            }
            return AUTO;
        }

        static Language defaultForLocale(Locale locale) {
            String language = locale == null ? "" : locale.getLanguage();
            if ("ru".equalsIgnoreCase(language)) return RU;
            if ("zh".equalsIgnoreCase(language)) return ZH;
            return EN;
        }
    }

    static final class Line {
        final String text;
        final float confidence;
        final float x;
        final float y;
        final float width;
        final float height;
        final float angle;

        Line(String text, float confidence,
             float x, float y, float width, float height, float angle) {
            this.text = text;
            this.confidence = confidence;
            this.x = x;
            this.y = y;
            this.width = width;
            this.height = height;
            this.angle = angle;
        }
    }

    static final class Result {
        final List<Line> lines;

        Result(List<Line> lines) {
            this.lines = lines == null ? Collections.emptyList() : lines;
        }
    }

    interface ProgressListener {
        int STAGE_PREPARE = 0;
        int STAGE_DETECT = 1;
        int STAGE_RECOGNIZE = 2;

        void onProgress(int stage, int current, int total);
    }

    private static final class Point {
        final double x;
        final double y;

        Point(double x, double y) {
            this.x = x;
            this.y = y;
        }
    }

    private static final class RotRect {
        double cx;
        double cy;
        double width;
        double height;
        double ux;
        double uy;
        double vx;
        double vy;
    }

    private static final class Box {
        Point[] corners;
        double left;
        double top;
        double right;
        double bottom;
        double width;
        double height;
        double angle;
        int lineId;
    }

    private static final class Tile {
        final int left;
        final int top;
        final int right;
        final int bottom;
        double ownLeft;
        double ownTop;
        double ownRight;
        double ownBottom;

        Tile(int left, int top, int right, int bottom) {
            this.left = left;
            this.top = top;
            this.right = right;
            this.bottom = bottom;
        }

        int width() {
            return right - left;
        }

        int height() {
            return bottom - top;
        }
    }

    private static final class Recognized {
        final String text;
        final float score;

        Recognized(String text, float score) {
            this.text = text;
            this.score = score;
        }
    }

    private static final class ScriptCounts {
        int cjk;
        int cyrillic;
        int latin;
    }

    private static final Object LOCK = new Object();
    private static final float DET_THRESHOLD = 0.25f;
    private static final float BOX_THRESHOLD = 0.45f;
    private static final float UNCLIP_RATIO = 1.60f;
    private static final int DET_MIN_SIZE = 3;
    private static final int DET_MAX_CANDIDATES = 1500;
    private static final int DET_LIMIT_SIDE = 1280;
    private static final int TILE_TARGET = 1600;
    private static final int TILE_OVERLAP = 160;
    private static final int MAX_IMAGE_SIDE = 3072;
    private static final int MAX_DECODE_SIDE = 4096;
    private static final int REC_HEIGHT = 48;
    private static final int REC_MIN_WIDTH = 320;
    private static final int REC_MAX_WIDTH = 3200;
    private static final float MIN_TEXT_SCORE = 0.30f;
    private static final int MODE_INVERT = 1;
    private static final int MODE_CONTRAST = 2;
    private static final int MODE_ROTATE_180 = 4;

    private static OrtEnvironment environment;
    private static OrtSession detSession;
    private static OrtSession recSession;
    private static Language recLanguage;
    private static List<String> recCharacters;
    private static Language autoLanguage;

    private PaddleOcr() {
    }

    static void resetAutoDetection() {
        synchronized (LOCK) {
            autoLanguage = null;
        }
    }

    private static File modelFile(Context context, String assetName) throws IOException {
        File dir = new File(context.getCacheDir(), "paddleocr-models");
        if (!dir.isDirectory() && !dir.mkdirs()) {
            throw new IOException("Could not create OCR model cache");
        }
        File target = new File(dir, new File(assetName).getName());
        if (target.isFile() && target.length() > 0) return target;
        File temp = new File(dir, target.getName() + ".tmp");
        try (InputStream in = context.getAssets().open(assetName);
             FileOutputStream out = new FileOutputStream(temp)) {
            byte[] buffer = new byte[64 * 1024];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
        }
        if (!temp.renameTo(target)) {
            //noinspection ResultOfMethodCallIgnored
            temp.delete();
            if (!target.isFile() || target.length() == 0) {
                throw new IOException("Could not cache OCR model " + assetName);
            }
        }
        return target;
    }

    private static List<String> loadDictionary(Context context, String assetName)
            throws IOException {
        List<String> characters = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                context.getAssets().open(assetName), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                characters.add(line);
            }
        }
        if (characters.isEmpty()) {
            throw new IOException("OCR dictionary is empty: " + assetName);
        }
        return characters;
    }

    private static OrtSession.SessionOptions newSessionOptions() throws Exception {
        OrtSession.SessionOptions options = new OrtSession.SessionOptions();
        int threads = Math.max(1, Math.min(4,
                Runtime.getRuntime().availableProcessors()));
        options.setIntraOpNumThreads(threads);
        options.setInterOpNumThreads(1);
        options.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT);
        options.setMemoryPatternOptimization(true);
        options.setCPUArenaAllocator(false);
        return options;
    }

    private static void ensureSessions(Context context, Language language)
            throws Exception {
        if (language == null || language == Language.AUTO) {
            throw new IOException("Concrete OCR language is required");
        }
        if (environment == null) environment = OrtEnvironment.getEnvironment();
        if (detSession == null) {
            try (OrtSession.SessionOptions options = newSessionOptions()) {
                File detFile = modelFile(context, "ocr/det.onnx");
                detSession = environment.createSession(detFile.getAbsolutePath(), options);
            }
            AppLog.log("OCR", "detector loaded");
        }
        if (recSession == null || recLanguage != language) {
            if (recSession != null) {
                try {
                    recSession.close();
                } catch (Exception ignored) {
                    // Ignore close failures while switching models.
                }
                recSession = null;
            }
            recLanguage = null;
            recCharacters = null;
            try (OrtSession.SessionOptions options = newSessionOptions()) {
                File recFile = modelFile(context, language.modelAsset);
                recSession = environment.createSession(recFile.getAbsolutePath(), options);
            }
            recCharacters = loadDictionary(context, language.dictAsset);
            recLanguage = language;
            AppLog.log("OCR", "recognizer loaded lang=" + language.code
                    + " chars=" + recCharacters.size());
        }
    }

    static Result recognizeBytes(Context context, byte[] data, File fallbackFile,
                                 Language language) throws Exception {
        return recognizeBytes(context, data, fallbackFile, language, null);
    }

    static Result recognizeBytes(Context context, byte[] data, File fallbackFile,
                                 Language language, ProgressListener listener)
            throws Exception {
        if (listener != null) listener.onProgress(ProgressListener.STAGE_PREPARE, 0, 100);
        Bitmap bitmap = decodeImage(data, fallbackFile);
        try {
            return recognizeBitmap(context, bitmap, language, listener);
        } finally {
            if (bitmap != null && !bitmap.isRecycled()) bitmap.recycle();
        }
    }

    static Result recognizeFile(Context context, File file, Language language)
            throws Exception {
        return recognizeFile(context, file, language, null);
    }

    static Result recognizeFile(Context context, File file, Language language,
                                ProgressListener listener) throws Exception {
        if (listener != null) listener.onProgress(ProgressListener.STAGE_PREPARE, 0, 100);
        Bitmap bitmap = decodeImage(null, file);
        try {
            return recognizeBitmap(context, bitmap, language, listener);
        } finally {
            if (bitmap != null && !bitmap.isRecycled()) bitmap.recycle();
        }
    }

    private static Bitmap decodeImage(byte[] data, File file) throws IOException {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        if (file != null && file.isFile()) {
            BitmapFactory.decodeFile(file.getAbsolutePath(), bounds);
        } else if (data != null && data.length > 0) {
            BitmapFactory.decodeByteArray(data, 0, data.length, bounds);
        } else {
            throw new IOException("No image data for OCR");
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            throw new IOException("Could not decode image for OCR");
        }
        int maxSide = Math.max(bounds.outWidth, bounds.outHeight);
        int sample = 1;
        while (maxSide / sample > MAX_DECODE_SIDE) sample *= 2;
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = sample;
        options.inPreferredConfig = Bitmap.Config.ARGB_8888;
        Bitmap decoded;
        if (file != null && file.isFile()) {
            decoded = BitmapFactory.decodeFile(file.getAbsolutePath(), options);
        } else {
            decoded = BitmapFactory.decodeByteArray(data, 0, data.length, options);
        }
        if (decoded == null) throw new IOException("Could not decode image for OCR");
        if (decoded.getConfig() != Bitmap.Config.ARGB_8888) {
            Bitmap converted = decoded.copy(Bitmap.Config.ARGB_8888, false);
            if (converted != null) {
                decoded.recycle();
                decoded = converted;
            }
        }
        int decodedMax = Math.max(decoded.getWidth(), decoded.getHeight());
        if (decodedMax > MAX_IMAGE_SIDE) {
            float scale = (float) MAX_IMAGE_SIDE / (float) decodedMax;
            int targetW = Math.max(1, Math.round(decoded.getWidth() * scale));
            int targetH = Math.max(1, Math.round(decoded.getHeight() * scale));
            Bitmap scaled = Bitmap.createScaledBitmap(decoded, targetW, targetH, true);
            if (scaled != null && scaled != decoded) {
                decoded.recycle();
                decoded = scaled;
            }
        }
        int orientation = ExifInterface.ORIENTATION_NORMAL;
        try {
            if (file != null && file.isFile()) {
                orientation = new ExifInterface(file.getAbsolutePath())
                        .getAttributeInt(ExifInterface.TAG_ORIENTATION,
                                ExifInterface.ORIENTATION_NORMAL);
            } else if (data != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                orientation = new ExifInterface(new ByteArrayInputStream(data))
                        .getAttributeInt(ExifInterface.TAG_ORIENTATION,
                                ExifInterface.ORIENTATION_NORMAL);
            }
        } catch (Throwable ignored) {
            // EXIF orientation is optional and often absent for comic pages.
        }
        Bitmap oriented = applyExifOrientation(decoded, orientation);
        if (oriented != decoded) decoded.recycle();
        return oriented;
    }

    private static Bitmap applyExifOrientation(Bitmap source, int orientation) {
        if (source == null || orientation == ExifInterface.ORIENTATION_NORMAL
                || orientation == ExifInterface.ORIENTATION_UNDEFINED) {
            return source;
        }
        Matrix matrix = new Matrix();
        switch (orientation) {
            case ExifInterface.ORIENTATION_FLIP_HORIZONTAL:
                matrix.setScale(-1f, 1f);
                break;
            case ExifInterface.ORIENTATION_ROTATE_180:
                matrix.setRotate(180f);
                break;
            case ExifInterface.ORIENTATION_FLIP_VERTICAL:
                matrix.setRotate(180f);
                matrix.postScale(-1f, 1f);
                break;
            case ExifInterface.ORIENTATION_TRANSPOSE:
                matrix.setRotate(90f);
                matrix.postScale(-1f, 1f);
                break;
            case ExifInterface.ORIENTATION_ROTATE_90:
                matrix.setRotate(90f);
                break;
            case ExifInterface.ORIENTATION_TRANSVERSE:
                matrix.setRotate(-90f);
                matrix.postScale(-1f, 1f);
                break;
            case ExifInterface.ORIENTATION_ROTATE_270:
                matrix.setRotate(-90f);
                break;
            default:
                return source;
        }
        Bitmap rotated = Bitmap.createBitmap(source, 0, 0, source.getWidth(),
                source.getHeight(), matrix, true);
        return rotated == null ? source : rotated;
    }

    static Result recognizeBitmap(Context context, Bitmap source, Language language)
            throws Exception {
        return recognizeBitmap(context, source, language, null);
    }

    static Result recognizeBitmap(Context context, Bitmap source, Language language,
                                  ProgressListener listener) throws Exception {
        synchronized (LOCK) {
            Language requested = language == null ? Language.AUTO : language;
            Language active = requested;
            if (active == Language.AUTO) {
                active = autoLanguage != null ? autoLanguage
                        : Language.defaultForLocale(Locale.getDefault());
            }
            ensureSessions(context, active);
            if (listener != null) {
                listener.onProgress(ProgressListener.STAGE_PREPARE, 100, 100);
            }
            if (source == null || source.isRecycled()) throw new IOException("Image is empty");
            int origW = source.getWidth();
            int origH = source.getHeight();
            if (origW <= 0 || origH <= 0) throw new IOException("Image is empty");

            List<Box> rawBoxes = detectImage(source, listener);
            List<Box> boxes = mergeBoxesIntoLines(rawBoxes);
            int totalBoxes = boxes.size();
            if (listener != null) {
                listener.onProgress(ProgressListener.STAGE_RECOGNIZE,
                        0, Math.max(1, totalBoxes));
            }
            List<Line> lines = new ArrayList<>();
            boolean autoPending = requested == Language.AUTO && autoLanguage == null;
            ScriptCounts counts = new ScriptCounts();
            int autoLines = 0;
            for (int boxIndex = 0; boxIndex < totalBoxes; boxIndex++) {
                final int progressDone = boxIndex + 1;
                final int progressTotal = Math.max(1, totalBoxes);
                Box box = boxes.get(boxIndex);
                Bitmap crop = cropBox(source, box);
                if (crop == null || crop.getWidth() < 2 || crop.getHeight() < 2) {
                    if (listener != null) {
                        listener.onProgress(ProgressListener.STAGE_RECOGNIZE,
                                progressDone, progressTotal);
                    }
                    continue;
                }
                try {
                    Recognized recognized = recognizeCrop(crop);
                    if (autoPending && (recognized == null
                            || recognized.score < 0.55f)) {
                        Language bestLanguage = active;
                        Recognized best = recognized;
                        Language[] probes = new Language[]{
                                Language.EN, Language.ZH, Language.RU
                        };
                        for (Language probe : probes) {
                            if (probe == active) continue;
                            if (best != null && best.score >= 0.80f) break;
                            ensureSessions(context, probe);
                            Recognized alternative = recognizeCrop(crop);
                            if (alternative != null && (best == null
                                    || alternative.score > best.score)) {
                                best = alternative;
                                bestLanguage = probe;
                            }
                        }
                        if (bestLanguage != active) {
                            active = bestLanguage;
                            AppLog.log("OCR", "auto probe language -> " + active.code);
                        }
                        // Probing may have left another recognizer loaded.
                        ensureSessions(context, active);
                        recognized = best;
                        if (best != null && best.score >= MIN_TEXT_SCORE) {
                            autoLanguage = active;
                            autoPending = false;
                        } else if (best == null) {
                            autoLanguage = active;
                            autoPending = false;
                        }
                    } else if (autoPending && recognized != null) {
                        String sample = recognized.text.trim();
                        ScriptCounts lineCounts = countScripts(sample);
                        counts.cjk += lineCounts.cjk;
                        counts.cyrillic += lineCounts.cyrillic;
                        counts.latin += lineCounts.latin;
                        Language suggested = chooseAutoLanguage(counts);
                        if (suggested != null && suggested != active) {
                            AppLog.log("OCR", "auto language " + active.code
                                    + " -> " + suggested.code);
                            active = suggested;
                            ensureSessions(context, active);
                            autoLanguage = active;
                            autoPending = false;
                            Recognized retried = recognizeCrop(crop);
                            if (retried != null && retried.score >= MIN_TEXT_SCORE) {
                                recognized = retried;
                            }
                        } else if (suggested != null) {
                            autoLanguage = active;
                            autoPending = false;
                        } else if (autoLines >= 2 && counts.cjk + counts.cyrillic
                                + counts.latin == 0) {
                            autoLanguage = active;
                            autoPending = false;
                        }
                    }
                    if (recognized == null) {
                        autoLines++;
                        continue;
                    }
                    String text = recognized.text.trim();
                    autoLines++;
                    if (text.isEmpty() || recognized.score < MIN_TEXT_SCORE) continue;
                    Point tl = box.corners[0];
                    Point tr = box.corners[1];
                    Point bl = box.corners[3];
                    double lineWidth = distance(tl, tr);
                    double lineHeight = distance(tl, bl);
                    if (lineWidth < 1.0 || lineHeight < 1.0) continue;
                    float angle = (float) Math.toDegrees(
                            Math.atan2(tr.y - tl.y, tr.x - tl.x));
                    float nx = (float) (tl.x / origW);
                    float ny = (float) (tl.y / origH);
                    float nw = (float) (lineWidth / origW);
                    float nh = (float) (lineHeight / origH);
                    nx = Math.max(0f, Math.min(1f, nx));
                    ny = Math.max(0f, Math.min(1f, ny));
                    nw = Math.max(0.002f, Math.min(1f, nw));
                    nh = Math.max(0.002f, Math.min(1f, nh));
                    lines.add(new Line(text, recognized.score, nx, ny, nw, nh, angle));
                } finally {
                    if (!crop.isRecycled()) crop.recycle();
                    if (listener != null) {
                        listener.onProgress(ProgressListener.STAGE_RECOGNIZE,
                                progressDone, progressTotal);
                    }
                }
            }
            AppLog.log("OCR", "recognized lang=" + active.code + " boxes=" + rawBoxes.size()
                    + " lines=" + lines.size());
            return new Result(lines);
        }
    }

    private static ScriptCounts countScripts(String text) {
        ScriptCounts counts = new ScriptCounts();
        if (text == null) return counts;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            i += Character.charCount(cp);
            if (isCyrillic(cp)) {
                counts.cyrillic++;
            } else if (isCjk(cp)) {
                counts.cjk++;
            } else if (Character.isLetter(cp)) {
                counts.latin++;
            }
        }
        return counts;
    }

    private static boolean isCyrillic(int cp) {
        return (cp >= 0x0400 && cp <= 0x052F)
                || (cp >= 0x2DE0 && cp <= 0x2DFF)
                || (cp >= 0xA640 && cp <= 0xA69F);
    }

    private static boolean isCjk(int cp) {
        return (cp >= 0x3040 && cp <= 0x30FF) // Hiragana / Katakana
                || (cp >= 0x3400 && cp <= 0x4DBF)
                || (cp >= 0x4E00 && cp <= 0x9FFF)
                || (cp >= 0xF900 && cp <= 0xFAFF);
    }

    private static Language chooseAutoLanguage(ScriptCounts counts) {
        int total = counts.cjk + counts.cyrillic + counts.latin;
        if (total <= 0) return null;
        if (total == 1 && counts.cjk == 0) return null;
        if (counts.cjk > 0 && counts.cjk >= counts.cyrillic
                && counts.cjk * 2 >= counts.latin) {
            return Language.ZH;
        }
        if (counts.cyrillic > 0) return Language.RU;
        if (counts.latin > 0) return Language.EN;
        return null;
    }

    private static float[] prepareDetectionInput(Bitmap bitmap, int width, int height) {
        int count = width * height;
        int[] pixels = new int[count];
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height);
        float[] data = new float[3 * count];
        for (int i = 0; i < count; i++) {
            int pixel = pixels[i];
            float b = ((pixel & 0xff) / 255f - 0.485f) / 0.229f;
            float g = (((pixel >> 8) & 0xff) / 255f - 0.456f) / 0.224f;
            float r = (((pixel >> 16) & 0xff) / 255f - 0.406f) / 0.225f;
            data[i] = b;
            data[count + i] = g;
            data[2 * count + i] = r;
        }
        return data;
    }

    private static List<Box> detectImage(Bitmap source, ProgressListener listener)
            throws Exception {
        int width = source.getWidth();
        int height = source.getHeight();
        List<int[]> xRanges = axisTiles(width);
        List<int[]> yRanges = axisTiles(height);
        int cols = xRanges.size();
        int rows = yRanges.size();
        List<Tile> tiles = new ArrayList<>(cols * rows);
        for (int r = 0; r < rows; r++) {
            int[] yr = yRanges.get(r);
            for (int c = 0; c < cols; c++) {
                int[] xr = xRanges.get(c);
                tiles.add(new Tile(xr[0], yr[0], xr[1], yr[1]));
            }
        }
        for (int r = 0; r < rows; r++) {
            for (int c = 0; c < cols; c++) {
                int index = r * cols + c;
                Tile tile = tiles.get(index);
                tile.ownLeft = c == 0 ? 0.0
                        : (tile.left + tiles.get(index - 1).right) / 2.0;
                tile.ownRight = c == cols - 1 ? width
                        : (tile.right + tiles.get(index + 1).left) / 2.0;
                tile.ownTop = r == 0 ? 0.0
                        : (tile.top + tiles.get(index - cols).bottom) / 2.0;
                tile.ownBottom = r == rows - 1 ? height
                        : (tile.bottom + tiles.get(index + cols).top) / 2.0;
            }
        }

        if (listener != null) listener.onProgress(ProgressListener.STAGE_DETECT, 0, 100);
        List<Box> boxes = new ArrayList<>();
        int tileIndex = 0;
        for (Tile tile : tiles) {
            tileIndex++;
            if (tile.width() <= 0 || tile.height() <= 0) continue;
            boolean fullImage = tile.left == 0 && tile.top == 0
                    && tile.right == width && tile.bottom == height;
            Bitmap tileBitmap = fullImage ? source : Bitmap.createBitmap(source,
                    tile.left, tile.top, tile.width(), tile.height());
            Bitmap detBitmap = null;
            try {
                int maxSide = Math.max(tile.width(), tile.height());
                float ratio = maxSide > DET_LIMIT_SIDE
                        ? (float) DET_LIMIT_SIDE / (float) maxSide : 1f;
                int scaledH = (int) Math.floor(tile.height() * ratio);
                int scaledW = (int) Math.floor(tile.width() * ratio);
                int detH = Math.max(32, Math.round(scaledH / 32f) * 32);
                int detW = Math.max(32, Math.round(scaledW / 32f) * 32);
                detBitmap = tileBitmap;
                if (tile.width() != detW || tile.height() != detH) {
                    detBitmap = Bitmap.createScaledBitmap(tileBitmap, detW, detH, true);
                }
                float[] input = prepareDetectionInput(detBitmap, detW, detH);
                List<Box> tileBoxes = detect(input, detW, detH, tile.width(), tile.height());
                for (Box box : tileBoxes) {
                    for (int i = 0; i < box.corners.length; i++) {
                        Point p = box.corners[i];
                        box.corners[i] = new Point(p.x + tile.left, p.y + tile.top);
                    }
                    updateBoxMetrics(box);
                    double cx = (box.corners[0].x + box.corners[1].x
                            + box.corners[2].x + box.corners[3].x) / 4.0;
                    double cy = (box.corners[0].y + box.corners[1].y
                            + box.corners[2].y + box.corners[3].y) / 4.0;
                    if (cx < tile.ownLeft || cx > tile.ownRight
                            || cy < tile.ownTop || cy > tile.ownBottom) {
                        continue;
                    }
                    boxes.add(box);
                }
            } finally {
                if (detBitmap != null && detBitmap != tileBitmap
                        && !detBitmap.isRecycled()) {
                    detBitmap.recycle();
                }
                if (tileBitmap != source && !tileBitmap.isRecycled()) {
                    tileBitmap.recycle();
                }
                if (listener != null) {
                    listener.onProgress(ProgressListener.STAGE_DETECT,
                            Math.round(100f * tileIndex / Math.max(1, tiles.size())), 100);
                }
            }
        }
        return boxes;
    }

    private static List<int[]> axisTiles(int total) {
        List<int[]> ranges = new ArrayList<>();
        if (total <= TILE_TARGET) {
            ranges.add(new int[]{0, total});
            return ranges;
        }
        int count = (int) Math.ceil(total / (double) TILE_TARGET);
        int overlap = Math.min(TILE_OVERLAP, Math.max(16, total / 8));
        int tileSize = (int) Math.ceil((total + overlap * (count - 1)) / (double) count);
        tileSize = Math.min(total, Math.max(1, tileSize));
        int step = Math.max(1, tileSize - overlap);
        for (int i = 0; i < count; i++) {
            int start;
            if (i == count - 1) {
                start = Math.max(0, total - tileSize);
            } else {
                start = Math.min(i * step, Math.max(0, total - tileSize));
            }
            int end = Math.min(total, start + tileSize);
            if (end > start) ranges.add(new int[]{start, end});
        }
        if (ranges.isEmpty()) ranges.add(new int[]{0, total});
        return ranges;
    }

    private static List<Box> detect(float[] input, int detW, int detH, int origW, int origH)
            throws Exception {
        float[] probability = new float[detH * detW];
        try (OnnxTensor tensor = OnnxTensor.createTensor(environment,
                FloatBuffer.wrap(input), new long[]{1, 3, detH, detW});
             OrtSession.Result result = detSession.run(Collections.singletonMap("x", tensor))) {
            OnnxTensor output = (OnnxTensor) result.get(0);
            FloatBuffer buffer = output.getFloatBuffer();
            int expected = detH * detW;
            int available = Math.min(expected, buffer.remaining());
            buffer.get(probability, 0, available);
        }

        byte[] mask = new byte[detH * detW];
        for (int i = 0; i < mask.length; i++) {
            mask[i] = probability[i] > DET_THRESHOLD ? (byte) 1 : 0;
        }
        int[] stack = new int[detH * detW];
        int[] rowMin = new int[detH];
        int[] rowMax = new int[detH];
        int[] rowVersion = new int[detH];
        int[] touchedRows = new int[detH];
        int version = 0;
        List<Box> boxes = new ArrayList<>();
        for (int start = 0; start < mask.length; start++) {
            if (mask[start] != 1) continue;
            version++;
            int touchedCount = 0;
            int sp = 0;
            stack[sp++] = start;
            mask[start] = 0;
            double sum = 0.0;
            int count = 0;
            while (sp > 0) {
                int pos = stack[--sp];
                int y = pos / detW;
                int x = pos - y * detW;
                sum += probability[pos];
                count++;
                if (rowVersion[y] != version) {
                    rowVersion[y] = version;
                    rowMin[y] = x;
                    rowMax[y] = x;
                    touchedRows[touchedCount++] = y;
                } else {
                    if (x < rowMin[y]) rowMin[y] = x;
                    if (x > rowMax[y]) rowMax[y] = x;
                }
                for (int dy = -1; dy <= 1; dy++) {
                    int ny = y + dy;
                    if (ny < 0 || ny >= detH) continue;
                    for (int dx = -1; dx <= 1; dx++) {
                        if (dx == 0 && dy == 0) continue;
                        int nx = x + dx;
                        if (nx < 0 || nx >= detW) continue;
                        int next = ny * detW + nx;
                        if (mask[next] == 1) {
                            mask[next] = 0;
                            stack[sp++] = next;
                        }
                    }
                }
            }
            if (count <= 0) continue;
            Point[] points = new Point[touchedCount * 2];
            int pointCount = 0;
            for (int i = 0; i < touchedCount; i++) {
                int y = touchedRows[i];
                int minX = rowMin[y];
                int maxX = rowMax[y];
                points[pointCount++] = new Point(minX, y);
                if (maxX != minX) points[pointCount++] = new Point(maxX, y);
            }
            Point[] hull = convexHull(points, pointCount);
            RotRect rect = minAreaRect(hull);
            if (rect == null) continue;
            double minSide = Math.min(rect.width, rect.height);
            if (minSide < DET_MIN_SIZE) continue;
            float score = (float) (sum / (double) count);
            if (score < BOX_THRESHOLD) continue;
            double perimeter = 2.0 * (rect.width + rect.height);
            if (perimeter <= 0.0) continue;
            double distance = (rect.width * rect.height * UNCLIP_RATIO) / perimeter;
            double expandedW = rect.width + 2.0 * distance;
            double expandedH = rect.height + 2.0 * distance;
            if (Math.min(expandedW, expandedH) < DET_MIN_SIZE + 2) continue;
            Point[] corners = rectCorners(rect, expandedW, expandedH);
            Point[] clipped = new Point[4];
            for (int i = 0; i < 4; i++) {
                double x = clamp(corners[i].x, 0.0, detW - 1.0);
                double y = clamp(corners[i].y, 0.0, detH - 1.0);
                clipped[i] = new Point(
                        clamp(x / detW * origW, 0.0, origW - 1.0),
                        clamp(y / detH * origH, 0.0, origH - 1.0));
            }
            Point[] ordered = orderPointsClockwise(clipped);
            Box box = makeBox(ordered);
            if (box.width <= 3.0 || box.height <= 3.0) continue;
            boxes.add(box);
            if (boxes.size() >= DET_MAX_CANDIDATES) break;
        }
        return boxes;
    }

    private static Box makeBox(Point[] ordered) {
        Point[] corners = ordered;
        double width = distance(corners[0], corners[1]);
        double height = distance(corners[0], corners[3]);
        if (height > width * 1.15) {
            // Make the longer side horizontal for recognition and selection.
            corners = new Point[]{corners[0], corners[3], corners[2], corners[1]};
        }
        Box box = new Box();
        box.corners = corners;
        updateBoxMetrics(box);
        return box;
    }

    private static Box copyBox(Box source) {
        Box copy = new Box();
        copy.corners = new Point[source.corners.length];
        for (int i = 0; i < source.corners.length; i++) {
            copy.corners[i] = new Point(source.corners[i].x, source.corners[i].y);
        }
        updateBoxMetrics(copy);
        return copy;
    }

    private static void updateBoxMetrics(Box box) {
        double minX = box.corners[0].x;
        double maxX = box.corners[0].x;
        double minY = box.corners[0].y;
        double maxY = box.corners[0].y;
        for (int i = 1; i < 4; i++) {
            minX = Math.min(minX, box.corners[i].x);
            maxX = Math.max(maxX, box.corners[i].x);
            minY = Math.min(minY, box.corners[i].y);
            maxY = Math.max(maxY, box.corners[i].y);
        }
        box.left = minX;
        box.top = minY;
        box.right = maxX;
        box.bottom = maxY;
        box.width = distance(box.corners[0], box.corners[1]);
        box.height = distance(box.corners[0], box.corners[3]);
        box.angle = Math.toDegrees(Math.atan2(
                box.corners[1].y - box.corners[0].y,
                box.corners[1].x - box.corners[0].x));
    }

    private static List<Box> mergeBoxesIntoLines(List<Box> input) {
        if (input == null || input.isEmpty()) return new ArrayList<>();
        List<Box> source = new ArrayList<>(input);
        sortBoxes(source);
        List<Box> merged = new ArrayList<>();
        for (Box box : source) {
            Box target = null;
            for (Box candidate : merged) {
                if (canMergeHorizontally(candidate, box)) {
                    target = candidate;
                    break;
                }
            }
            if (target == null) {
                merged.add(copyBox(box));
            } else {
                double left = Math.min(target.left, box.left);
                double top = Math.min(target.top, box.top);
                double right = Math.max(target.right, box.right);
                double bottom = Math.max(target.bottom, box.bottom);
                target.corners = new Point[]{
                        new Point(left, top), new Point(right, top),
                        new Point(right, bottom), new Point(left, bottom)
                };
                updateBoxMetrics(target);
            }
        }
        sortBoxes(merged);
        return merged;
    }

    private static boolean canMergeHorizontally(Box a, Box b) {
        if (Math.abs(a.angle) > 7.0 || Math.abs(b.angle) > 7.0) return false;
        double minHeight = Math.min(a.height, b.height);
        double maxHeight = Math.max(a.height, b.height);
        if (minHeight <= 0.0 || maxHeight <= 0.0) return false;
        if (minHeight / maxHeight < 0.55) return false;
        double overlapY = Math.min(a.bottom, b.bottom) - Math.max(a.top, b.top);
        if (overlapY < minHeight * 0.45) return false;
        double gap = Math.max(0.0,
                Math.max(a.left, b.left) - Math.min(a.right, b.right));
        return gap <= Math.max(6.0, (a.height + b.height) * 0.5);
    }

    private static void sortBoxes(List<Box> boxes) {
        if (boxes.size() <= 1) return;
        Collections.sort(boxes, (left, right) -> Double.compare(left.top, right.top));
        int lineId = 0;
        double previousY = boxes.get(0).top;
        boxes.get(0).lineId = 0;
        for (int i = 1; i < boxes.size(); i++) {
            Box box = boxes.get(i);
            if (box.top - previousY >= 10.0) lineId++;
            box.lineId = lineId;
            previousY = box.top;
        }
        Collections.sort(boxes, (left, right) -> {
            int line = Integer.compare(left.lineId, right.lineId);
            if (line != 0) return line;
            return Double.compare(left.left, right.left);
        });
    }

    private static Point[] convexHull(Point[] points, int count) {
        if (count <= 1) return Arrays.copyOf(points, count);
        Point[] input = Arrays.copyOf(points, count);
        Arrays.sort(input, (a, b) -> {
            int cmp = Double.compare(a.x, b.x);
            return cmp != 0 ? cmp : Double.compare(a.y, b.y);
        });
        Point[] unique = new Point[count];
        int uniqueCount = 0;
        for (Point point : input) {
            if (uniqueCount > 0 && unique[uniqueCount - 1].x == point.x
                    && unique[uniqueCount - 1].y == point.y) {
                continue;
            }
            unique[uniqueCount++] = point;
        }
        if (uniqueCount <= 2) return Arrays.copyOf(unique, uniqueCount);
        Point[] hull = new Point[uniqueCount * 2];
        int k = 0;
        for (int i = 0; i < uniqueCount; i++) {
            Point p = unique[i];
            while (k >= 2 && cross(hull[k - 2], hull[k - 1], p) <= 1e-9) k--;
            hull[k++] = p;
        }
        for (int i = uniqueCount - 2, lower = k + 1; i >= 0; i--) {
            Point p = unique[i];
            while (k >= lower && cross(hull[k - 2], hull[k - 1], p) <= 1e-9) k--;
            hull[k++] = p;
        }
        if (k <= 1) return new Point[0];
        return Arrays.copyOf(hull, k - 1);
    }

    private static double cross(Point o, Point a, Point b) {
        return (a.x - o.x) * (b.y - o.y) - (a.y - o.y) * (b.x - o.x);
    }

    private static RotRect minAreaRect(Point[] hull) {
        if (hull == null || hull.length < 3) return null;
        RotRect best = null;
        double bestArea = Double.MAX_VALUE;
        for (int i = 0; i < hull.length; i++) {
            Point p0 = hull[i];
            Point p1 = hull[(i + 1) % hull.length];
            double dx = p1.x - p0.x;
            double dy = p1.y - p0.y;
            double length = Math.hypot(dx, dy);
            if (length < 1e-9) continue;
            double ux = dx / length;
            double uy = dy / length;
            double vx = -uy;
            double vy = ux;
            double minU = Double.MAX_VALUE;
            double maxU = -Double.MAX_VALUE;
            double minV = Double.MAX_VALUE;
            double maxV = -Double.MAX_VALUE;
            for (Point point : hull) {
                double u = point.x * ux + point.y * uy;
                double v = point.x * vx + point.y * vy;
                if (u < minU) minU = u;
                if (u > maxU) maxU = u;
                if (v < minV) minV = v;
                if (v > maxV) maxV = v;
            }
            double width = maxU - minU;
            double height = maxV - minV;
            double area = width * height;
            if (area < bestArea) {
                bestArea = area;
                RotRect rect = new RotRect();
                rect.ux = ux;
                rect.uy = uy;
                rect.vx = vx;
                rect.vy = vy;
                rect.width = width;
                rect.height = height;
                double centerU = (minU + maxU) / 2.0;
                double centerV = (minV + maxV) / 2.0;
                rect.cx = centerU * ux + centerV * vx;
                rect.cy = centerU * uy + centerV * vy;
                best = rect;
            }
        }
        return best;
    }

    private static Point[] rectCorners(RotRect rect, double width, double height) {
        double hw = width / 2.0;
        double hh = height / 2.0;
        Point[] points = new Point[4];
        points[0] = rectPoint(rect, -hw, -hh);
        points[1] = rectPoint(rect, hw, -hh);
        points[2] = rectPoint(rect, hw, hh);
        points[3] = rectPoint(rect, -hw, hh);
        return points;
    }

    private static Point rectPoint(RotRect rect, double du, double dv) {
        return new Point(rect.cx + rect.ux * du + rect.vx * dv,
                rect.cy + rect.uy * du + rect.vy * dv);
    }

    private static Point[] orderPointsClockwise(Point[] points) {
        Point tl = points[0];
        Point tr = points[0];
        Point br = points[0];
        Point bl = points[0];
        double minSum = Double.MAX_VALUE;
        double maxSum = -Double.MAX_VALUE;
        double minDiff = Double.MAX_VALUE;
        double maxDiff = -Double.MAX_VALUE;
        for (Point point : points) {
            double sum = point.x + point.y;
            double diff = point.x - point.y;
            if (sum < minSum) {
                minSum = sum;
                tl = point;
            }
            if (sum > maxSum) {
                maxSum = sum;
                br = point;
            }
            if (diff > maxDiff) {
                maxDiff = diff;
                tr = point;
            }
            if (diff < minDiff) {
                minDiff = diff;
                bl = point;
            }
        }
        return new Point[]{tl, tr, br, bl};
    }

    private static double distance(Point a, Point b) {
        return Math.hypot(a.x - b.x, a.y - b.y);
    }

    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }

    private static Bitmap cropBox(Bitmap source, Box box) {
        Point[] corners = box.corners;
        double minX = box.left;
        double maxX = box.right;
        double minY = box.top;
        double maxY = box.bottom;
        int left = Math.max(0, (int) Math.floor(minX));
        int top = Math.max(0, (int) Math.floor(minY));
        int right = Math.min(source.getWidth(), (int) Math.ceil(maxX));
        int bottom = Math.min(source.getHeight(), (int) Math.ceil(maxY));
        if (right - left < 1 || bottom - top < 1) return null;
        int cropWidth = right - left;
        int cropHeight = bottom - top;
        Bitmap crop = Bitmap.createBitmap(source, left, top, cropWidth, cropHeight);
        int outW = Math.max(1, (int) Math.round(distance(corners[0], corners[1])));
        int outH = Math.max(1, (int) Math.round(distance(corners[0], corners[3])));
        outW = Math.min(outW, 4096);
        outH = Math.min(outH, 4096);
        int pad = Math.min(32, Math.max(2,
                Math.round(Math.min(outW, outH) * 0.12f)));
        int canvasW = outW + 2 * pad;
        int canvasH = outH + 2 * pad;
        Bitmap output = Bitmap.createBitmap(canvasW, canvasH, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(output);
        canvas.drawColor(estimatePaddingColor(crop));
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        Matrix matrix = new Matrix();
        float[] src = new float[8];
        for (int i = 0; i < 4; i++) {
            src[i * 2] = (float) (corners[i].x - left);
            src[i * 2 + 1] = (float) (corners[i].y - top);
        }
        float[] dst = new float[]{
                pad, pad,
                pad + outW, pad,
                pad + outW, pad + outH,
                pad, pad + outH
        };
        if (matrix.setPolyToPoly(src, 0, dst, 0, 4)) {
            canvas.drawBitmap(crop, matrix, paint);
        } else {
            canvas.drawBitmap(crop, pad, pad, paint);
        }
        if (crop != source && !crop.isRecycled()) crop.recycle();
        return output;
    }

    private static int estimatePaddingColor(Bitmap crop) {
        int width = crop.getWidth();
        int height = crop.getHeight();
        if (width <= 0 || height <= 0) return Color.WHITE;
        long r = 0;
        long g = 0;
        long b = 0;
        int count = 0;
        int step = Math.max(1, Math.max(width, height) / 64);
        for (int x = 0; x < width; x += step) {
            int top = crop.getPixel(x, 0);
            int bottom = crop.getPixel(x, height - 1);
            r += ((top >> 16) & 0xff) + ((bottom >> 16) & 0xff);
            g += ((top >> 8) & 0xff) + ((bottom >> 8) & 0xff);
            b += (top & 0xff) + (bottom & 0xff);
            count += 2;
        }
        for (int y = 0; y < height; y += step) {
            int left = crop.getPixel(0, y);
            int right = crop.getPixel(width - 1, y);
            r += ((left >> 16) & 0xff) + ((right >> 16) & 0xff);
            g += ((left >> 8) & 0xff) + ((right >> 8) & 0xff);
            b += (left & 0xff) + (right & 0xff);
            count += 2;
        }
        if (count <= 0) return Color.WHITE;
        return Color.rgb((int) (r / count), (int) (g / count), (int) (b / count));
    }

    private static Recognized recognizeCrop(Bitmap crop) throws Exception {
        int cropW = crop.getWidth();
        int cropH = crop.getHeight();
        if (cropW < 1 || cropH < 1) return null;
        double ratio = (double) cropW / (double) cropH;
        int inputWidth = (int) Math.max(REC_MIN_WIDTH,
                Math.min(REC_MAX_WIDTH, Math.ceil(REC_HEIGHT * ratio)));
        int resizedWidth = (int) Math.min(inputWidth, Math.ceil(REC_HEIGHT * ratio));
        resizedWidth = Math.max(1, resizedWidth);
        Bitmap resized = Bitmap.createScaledBitmap(crop, resizedWidth, REC_HEIGHT, true);
        int[] pixels;
        int resizedHeight;
        int resizedWidthActual;
        try {
            resizedHeight = resized.getHeight();
            resizedWidthActual = resized.getWidth();
            pixels = new int[resizedWidthActual * resizedHeight];
            resized.getPixels(pixels, 0, resizedWidthActual, 0, 0,
                    resizedWidthActual, resizedHeight);
        } finally {
            if (resized != crop && resized != null && !resized.isRecycled()) {
                resized.recycle();
            }
        }
        int[] histogram = new int[256];
        for (int pixel : pixels) {
            int r = (pixel >> 16) & 0xff;
            int g = (pixel >> 8) & 0xff;
            int b = pixel & 0xff;
            int gray = Math.max(0, Math.min(255,
                    (int) Math.round(r * 0.299 + g * 0.587 + b * 0.114)));
            histogram[gray]++;
        }
        int total = Math.max(1, pixels.length);
        int low = percentile(histogram, total, 0.02);
        int high = percentile(histogram, total, 0.98);
        if (high - low < 16) {
            low = 0;
            high = 255;
        }
        float[] input = new float[3 * REC_HEIGHT * inputWidth];
        Recognized best = runRecognitionVariant(input, pixels, resizedWidthActual,
                resizedHeight, inputWidth, 0, low, high);
        if (best != null && best.score >= 0.82f) return best;
        Recognized candidate = runRecognitionVariant(input, pixels, resizedWidthActual,
                resizedHeight, inputWidth, MODE_INVERT, low, high);
        best = betterRecognized(best, candidate);
        if (best == null || best.score < 0.70f) {
            candidate = runRecognitionVariant(input, pixels, resizedWidthActual,
                    resizedHeight, inputWidth, MODE_CONTRAST, low, high);
            best = betterRecognized(best, candidate);
        }
        if (best == null || best.score < 0.50f) {
            candidate = runRecognitionVariant(input, pixels, resizedWidthActual,
                    resizedHeight, inputWidth, MODE_ROTATE_180, low, high);
            best = betterRecognized(best, candidate);
            if (best == null || best.score < 0.50f) {
                candidate = runRecognitionVariant(input, pixels, resizedWidthActual,
                        resizedHeight, inputWidth, MODE_ROTATE_180 | MODE_INVERT,
                        low, high);
                best = betterRecognized(best, candidate);
            }
        }
        return best;
    }

    private static Recognized betterRecognized(Recognized best, Recognized candidate) {
        if (candidate == null) return best;
        if (best == null || candidate.score > best.score) return candidate;
        return best;
    }

    private static int percentile(int[] histogram, int total, double fraction) {
        int target = (int) Math.floor(total * fraction);
        int sum = 0;
        for (int i = 0; i < histogram.length; i++) {
            sum += histogram[i];
            if (sum >= target) return i;
        }
        return histogram.length - 1;
    }

    private static Recognized runRecognitionVariant(float[] input, int[] pixels,
                                                    int resizedW, int resizedH,
                                                    int inputWidth, int mode,
                                                    int low, int high) throws Exception {
        int plane = REC_HEIGHT * inputWidth;
        for (int y = 0; y < REC_HEIGHT; y++) {
            int srcY = (mode & MODE_ROTATE_180) != 0 ? (resizedH - 1 - y) : y;
            if (srcY < 0) srcY = 0;
            if (srcY >= resizedH) srcY = resizedH - 1;
            int dstRow = y * inputWidth;
            for (int x = 0; x < resizedW; x++) {
                int srcX = (mode & MODE_ROTATE_180) != 0 ? (resizedW - 1 - x) : x;
                int pixel = pixels[srcY * resizedW + srcX];
                int r = (pixel >> 16) & 0xff;
                int g = (pixel >> 8) & 0xff;
                int b = pixel & 0xff;
                if ((mode & MODE_CONTRAST) != 0) {
                    double lum = r * 0.299 + g * 0.587 + b * 0.114;
                    int value = (int) Math.round((lum - low) * 255.0
                            / Math.max(1, high - low));
                    value = Math.max(0, Math.min(255, value));
                    r = value;
                    g = value;
                    b = value;
                }
                if ((mode & MODE_INVERT) != 0) {
                    r = 255 - r;
                    g = 255 - g;
                    b = 255 - b;
                }
                input[dstRow + x] = (b - 127.5f) / 127.5f;
                input[plane + dstRow + x] = (g - 127.5f) / 127.5f;
                input[2 * plane + dstRow + x] = (r - 127.5f) / 127.5f;
            }
        }
        int classes = recCharacters.size() + 2;
        StringBuilder text = new StringBuilder();
        float scoreSum = 0f;
        int scoreCount = 0;
        try (OnnxTensor tensor = OnnxTensor.createTensor(environment,
                FloatBuffer.wrap(input), new long[]{1, 3, REC_HEIGHT, inputWidth});
             OrtSession.Result result = recSession.run(Collections.singletonMap("x", tensor))) {
            OnnxTensor output = (OnnxTensor) result.get(0);
            FloatBuffer buffer = output.getFloatBuffer();
            int totalValues = buffer.remaining();
            int steps = totalValues / classes;
            if (steps <= 0) return null;
            int previous = -1;
            for (int t = 0; t < steps; t++) {
                int base = t * classes;
                int bestClass = 0;
                float bestScore = -Float.MAX_VALUE;
                for (int c = 0; c < classes && base + c < totalValues; c++) {
                    float value = buffer.get(base + c);
                    if (value > bestScore) {
                        bestScore = value;
                        bestClass = c;
                    }
                }
                if (bestClass != 0 && bestClass != previous) {
                    if (bestClass <= recCharacters.size()) {
                        text.append(recCharacters.get(bestClass - 1));
                    } else if (bestClass == recCharacters.size() + 1) {
                        text.append(' ');
                    }
                    scoreSum += bestScore;
                    scoreCount++;
                }
                previous = bestClass;
            }
        }
        String decoded = text.toString();
        if (decoded.trim().isEmpty() || scoreCount == 0) return null;
        return new Recognized(decoded, scoreSum / scoreCount);
    }
}
