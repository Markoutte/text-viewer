package com.markoutte.textviewer;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * Lightweight comic panel detector. It downscales a page with Canvas and recursively
 * splits it along uniform background gutters (XY-cut).
 */
final class ComicPanelDetector {
    private static final int MAX_ANALYSIS_DIM = 700;
    private static final int MAX_PANELS = 32;
    private static final int COLOR_DIFF_THRESHOLD = 58;
    private static final int GUTTER_NOISE_PIXELS = 1;

    private ComicPanelDetector() {
    }

    /** Returns normalized panels [x, y, width, height] in reading order. */
    static List<float[]> detect(File file) {
        List<float[]> panels = new ArrayList<>();
        if (file == null || !file.isFile()) return panels;
        Bitmap source = null;
        Bitmap analysis = null;
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(file.getAbsolutePath(), bounds);
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return panels;
            BitmapFactory.Options decode = new BitmapFactory.Options();
            decode.inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight);
            source = BitmapFactory.decodeFile(file.getAbsolutePath(), decode);
            if (source == null) return panels;
            int width = bounds.outWidth;
            int height = bounds.outHeight;
            float scale = 1f;
            int largest = Math.max(width, height);
            if (largest > MAX_ANALYSIS_DIM) {
                scale = (float) MAX_ANALYSIS_DIM / largest;
            }
            int w = Math.max(1, Math.round(width * scale));
            int h = Math.max(1, Math.round(height * scale));
            analysis = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(analysis);
            Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
            canvas.drawBitmap(source, null, new Rect(0, 0, w, h), paint);
            int[] pixels = new int[w * h];
            analysis.getPixels(pixels, 0, w, 0, 0, w, h);

            int[] background = estimateBackground(pixels, w, h);
            int bgLuma = luma(background[0], background[1], background[2]);
            boolean[] content = new boolean[w * h];
            boolean hasContent = false;
            for (int i = 0; i < pixels.length; i++) {
                int color = pixels[i];
                int r = (color >> 16) & 0xFF;
                int g = (color >> 8) & 0xFF;
                int b = color & 0xFF;
                int diff = Math.abs(r - background[0])
                        + Math.abs(g - background[1])
                        + Math.abs(b - background[2]);
                int l = luma(r, g, b);
                boolean ink = diff > COLOR_DIFF_THRESHOLD
                        || Math.abs(l - bgLuma) > 46;
                if (ink) {
                    content[i] = true;
                    hasContent = true;
                }
            }
            if (!hasContent) {
                panels.add(new float[]{0f, 0f, 1f, 1f});
                return panels;
            }

            int left = 0;
            while (left < w && columnCount(content, w, h, left) <= GUTTER_NOISE_PIXELS) left++;
            int right = w - 1;
            while (right > left && columnCount(content, w, h, right) <= GUTTER_NOISE_PIXELS) right--;
            int top = 0;
            while (top < h && rowCount(content, w, top, left, right + 1)
                    <= GUTTER_NOISE_PIXELS) top++;
            int bottom = h - 1;
            while (bottom > top && rowCount(content, w, bottom, left, right + 1)
                    <= GUTTER_NOISE_PIXELS) bottom--;
            if (left >= right || top >= bottom) {
                panels.add(new float[]{0f, 0f, 1f, 1f});
                return panels;
            }

            List<int[]> rects = new ArrayList<>();
            splitRegion(content, w, h, left, top, right + 1, bottom + 1, rects, 0);
            if (rects.isEmpty()) {
                panels.add(new float[]{0f, 0f, 1f, 1f});
                return panels;
            }
            for (int[] r : rects) {
                float x = r[0] / (float) w;
                float y = r[1] / (float) h;
                float rw = (r[2] - r[0]) / (float) w;
                float rh = (r[3] - r[1]) / (float) h;
                panels.add(new float[]{x, y, rw, rh});
            }
        } catch (Throwable failure) {
            AppLog.log("FILE", "cbz panel detection failed file=" + file
                    + " error=" + failure);
        } finally {
            if (analysis != null) analysis.recycle();
            if (source != null) source.recycle();
        }
        return panels;
    }

    private static void splitRegion(boolean[] content, int w, int h,
                                    int x0, int y0, int x1, int y1,
                                    List<int[]> out, int depth) {
        if (out.size() >= MAX_PANELS || depth > 16) {
            if (x1 > x0 && y1 > y0) out.add(new int[]{x0, y0, x1, y1});
            return;
        }
        int rw = x1 - x0;
        int rh = y1 - y0;
        if (rw < 10 || rh < 10) {
            out.add(new int[]{x0, y0, x1, y1});
            return;
        }
        int minGap = Math.max(2, Math.min(w, h) / 150);
        int minPanel = Math.max(14, Math.min(w, h) / 24);

        int bestHStart = -1;
        int bestHLen = 0;
        int y = y0;
        while (y < y1) {
            if (isRowGutter(content, w, y, x0, x1)) {
                int start = y;
                while (y < y1 && isRowGutter(content, w, y, x0, x1)) y++;
                int len = y - start;
                if (start > y0 && y < y1 && len >= minGap
                        && start - y0 >= minPanel && y1 - y >= minPanel
                        && len > bestHLen) {
                    bestHStart = start;
                    bestHLen = len;
                }
            } else {
                y++;
            }
        }

        int bestVStart = -1;
        int bestVLen = 0;
        int x = x0;
        while (x < x1) {
            if (isColumnGutter(content, w, h, x, y0, y1)) {
                int start = x;
                while (x < x1 && isColumnGutter(content, w, h, x, y0, y1)) x++;
                int len = x - start;
                if (start > x0 && x < x1 && len >= minGap
                        && start - x0 >= minPanel && x1 - x >= minPanel
                        && len > bestVLen) {
                    bestVStart = start;
                    bestVLen = len;
                }
            } else {
                x++;
            }
        }

        boolean splitHorizontal = bestHStart >= 0 && (bestVStart < 0
                || (float) bestHLen / rh >= (float) bestVLen / rw);
        if (splitHorizontal) {
            int split = bestHStart + bestHLen / 2;
            splitRegion(content, w, h, x0, y0, x1, split, out, depth + 1);
            splitRegion(content, w, h, x0, split, x1, y1, out, depth + 1);
            return;
        }
        if (bestVStart >= 0) {
            int split = bestVStart + bestVLen / 2;
            splitRegion(content, w, h, x0, y0, split, y1, out, depth + 1);
            splitRegion(content, w, h, split, y0, x1, y1, out, depth + 1);
            return;
        }
        if (hasContent(content, w, x0, y0, x1, y1)) {
            out.add(new int[]{x0, y0, x1, y1});
        }
    }

    private static boolean isRowGutter(boolean[] content, int w, int y,
                                       int x0, int x1) {
        return rowCount(content, w, y, x0, x1) <= GUTTER_NOISE_PIXELS;
    }

    private static boolean isColumnGutter(boolean[] content, int w, int h, int x,
                                          int y0, int y1) {
        return columnCount(content, w, h, x, y0, y1) <= GUTTER_NOISE_PIXELS;
    }

    private static int rowCount(boolean[] content, int w, int y, int x0, int x1) {
        int count = 0;
        int base = y * w;
        for (int x = x0; x < x1; x++) {
            if (content[base + x] && ++count > GUTTER_NOISE_PIXELS) {
                return count;
            }
        }
        return count;
    }

    private static int columnCount(boolean[] content, int w, int h, int x) {
        int count = 0;
        for (int y = 0; y < h; y++) {
            if (content[y * w + x] && ++count > GUTTER_NOISE_PIXELS) {
                return count;
            }
        }
        return count;
    }

    private static int columnCount(boolean[] content, int w, int h, int x,
                                   int y0, int y1) {
        int count = 0;
        for (int y = y0; y < y1; y++) {
            if (content[y * w + x] && ++count > GUTTER_NOISE_PIXELS) {
                return count;
            }
        }
        return count;
    }

    private static boolean hasContent(boolean[] content, int w,
                                      int x0, int y0, int x1, int y1) {
        int count = 0;
        for (int y = y0; y < y1; y++) {
            int base = y * w;
            for (int x = x0; x < x1; x++) {
                if (content[base + x] && ++count >= 4) return true;
            }
        }
        return false;
    }

    private static int[] estimateBackground(int[] pixels, int w, int h) {
        int[] buckets = new int[32768];
        int borderY = Math.max(1, h / 24);
        int borderX = Math.max(1, w / 24);
        for (int y = 0; y < borderY; y++) {
            for (int x = 0; x < w; x++) {
                buckets[quantize(pixels[y * w + x])]++;
            }
        }
        for (int y = Math.max(0, h - borderY); y < h; y++) {
            for (int x = 0; x < w; x++) {
                buckets[quantize(pixels[y * w + x])]++;
            }
        }
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < borderX; x++) {
                buckets[quantize(pixels[y * w + x])]++;
            }
            for (int x = Math.max(0, w - borderX); x < w; x++) {
                buckets[quantize(pixels[y * w + x])]++;
            }
        }
        int bestBucket = 0;
        int bestCount = -1;
        for (int i = 0; i < buckets.length; i++) {
            if (buckets[i] > bestCount) {
                bestCount = buckets[i];
                bestBucket = i;
            }
        }
        long rSum = 0, gSum = 0, bSum = 0;
        int count = 0;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int color = pixels[y * w + x];
                if (quantize(color) == bestBucket) {
                    rSum += (color >> 16) & 0xFF;
                    gSum += (color >> 8) & 0xFF;
                    bSum += color & 0xFF;
                    count++;
                }
            }
        }
        if (count > 0) {
            return new int[]{(int) (rSum / count), (int) (gSum / count),
                    (int) (bSum / count)};
        }
        int color = bestBucket << 3;
        return new int[]{(color >> 10) & 0xF8, (color >> 5) & 0xF8, color & 0xF8};
    }

    private static int quantize(int color) {
        int r = ((color >> 16) & 0xFF) >> 3;
        int g = ((color >> 8) & 0xFF) >> 3;
        int b = (color & 0xFF) >> 3;
        return (r << 10) | (g << 5) | b;
    }

    private static int luma(int r, int g, int b) {
        return (r * 299 + g * 587 + b * 114) / 1000;
    }

    private static int sampleSize(int width, int height) {
        int max = Math.max(width, height);
        int sample = 1;
        while (max / sample > MAX_ANALYSIS_DIM * 2) sample *= 2;
        return sample;
    }
}
