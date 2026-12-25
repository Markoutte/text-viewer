package com.markoutte.textviewer;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Downloads and runs the local HY-MT3-1.8B translation GGUF model. */
final class HyMtModel {
    interface Listener {
        void onProgress(int percent);
        void onFinished(boolean success);
    }

    private static final String TAG = "TRANSLATE";
    private static final String MODEL_DIR = "translation";
    private static final String FILE_NAME = "Hy-MT3-1.8B-Q4_K_M.gguf";
    private static final String URL =
            "https://huggingface.co/tencent/Hy-MT3-1.8B-GGUF/resolve/main/"
                    + "Hy-MT3-1.8B-Q4_K_M.gguf";
    static final long EXPECTED_BYTES = 1348432160L;
    private static final int NOTIFICATION_PERMISSION_REQUEST = 8124;
    private static final int MAX_CHUNK_CHARS = 1800;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static volatile boolean downloading;
    private static volatile int percent;
    private static volatile int lastNotifiedPercent = -1;
    private static final java.util.concurrent.atomic.AtomicInteger GENERATION =
            new java.util.concurrent.atomic.AtomicInteger();
    private static volatile int activeGeneration;

    private HyMtModel() {
    }

    static File modelFile(Context context) {
        File dir = new File(context.getApplicationContext().getFilesDir(), MODEL_DIR);
        if (!dir.isDirectory()) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        }
        return new File(dir, FILE_NAME);
    }

    static boolean isInstalled(Context context) {
        if (context == null) return false;
        File file = modelFile(context);
        return file.isFile() && file.length() >= EXPECTED_BYTES * 95L / 100L;
    }

    static boolean isDownloading() {
        return downloading;
    }

    static int getPercent() {
        return downloading ? percent : -1;
    }

    static int beginTranslation() {
        int id = GENERATION.incrementAndGet();
        activeGeneration = id;
        return id;
    }

    static void cancelGeneration(int generation) {
        if (generation == 0 || activeGeneration == generation) {
            activeGeneration = 0;
            try {
                TranslationBridge.nativeSetCancelled(true);
            } catch (Throwable ignored) {
                // Native library may not be loaded yet.
            }
        }
    }

    static String translate(Context context, String text, String targetLanguage,
                            int generation) {
        if (context == null || text == null || text.trim().isEmpty()
                || !isInstalled(context)) {
            return null;
        }
        File model = modelFile(context);
        List<String> chunks = splitChunks(text.trim(), MAX_CHUNK_CHARS);
        if (chunks.isEmpty()) return null;
        int threads = Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors()));
        synchronized (HyMtModel.class) {
            if (generation != activeGeneration) return null;
            long ptr = TranslationBridge.nativeInit(model.getAbsolutePath());
            if (ptr == 0L) {
                AppLog.log(TAG, "init failed path=" + model);
                return null;
            }
            try {
                if (generation != activeGeneration) return null;
                TranslationBridge.nativeSetCancelled(false);
                StringBuilder result = new StringBuilder();
                for (int i = 0; i < chunks.size(); i++) {
                    if (generation != activeGeneration) return null;
                    String prompt = buildPrompt(chunks.get(i), targetLanguage);
                    String part = TranslationBridge.nativeTranslate(ptr, prompt, 1024, threads);
                    if (part == null) return null;
                    if (generation != activeGeneration) return null;
                    part = cleanTranslation(part);
                    if (part.isEmpty()) continue;
                    if (result.length() > 0) result.append("\n\n");
                    result.append(part);
                }
                String translated = result.toString().trim();
                AppLog.log(TAG, "translated chars=" + text.length()
                        + " resultChars=" + translated.length()
                        + " chunks=" + chunks.size()
                        + " target=" + targetLanguage);
                return translated.isEmpty() ? null : translated;
            } catch (Throwable failure) {
                AppLog.log(TAG, "translate failed: " + failure);
                return null;
            } finally {
                TranslationBridge.nativeFree(ptr);
            }
        }
    }

    static String chooseTargetLanguage(Context context, String source) {
        String sourceCode = detectLanguage(source);
        List<String> configured = new ArrayList<>();
        if (context != null) {
            Configuration config = context.getResources().getConfiguration();
            android.os.LocaleList locales = config.getLocales();
            for (int i = 0; i < locales.size(); i++) {
                Locale locale = locales.get(i);
                String language = locale == null ? "" : locale.getLanguage();
                if (("ru".equals(language) || "zh".equals(language) || "en".equals(language))
                        && !configured.contains(language)) {
                    configured.add(language);
                }
            }
        }
        String target = null;
        for (String candidate : configured) {
            if (!candidate.equals(sourceCode)) {
                target = candidate;
                break;
            }
        }
        if (target == null) {
            target = "ru".equals(sourceCode) || "zh".equals(sourceCode) ? "en" : "ru";
        }
        if ("ru".equals(target)) return "Russian";
        if ("zh".equals(target)) return "Chinese";
        return "English";
    }

    private static String detectLanguage(String text) {
        if (text == null) return "en";
        boolean cyrillic = false;
        boolean han = false;
        boolean latin = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c < 0x0400 || c > 0x04FF) continue;
            cyrillic = true;
            break;
        }
        if (!cyrillic) {
            for (int i = 0; i < text.length(); i++) {
                Character.UnicodeScript script = Character.UnicodeScript.of(text.charAt(i));
                if (script == Character.UnicodeScript.HAN) {
                    han = true;
                    break;
                }
                if (script == Character.UnicodeScript.LATIN) latin = true;
            }
        }
        if (cyrillic) return "ru";
        if (han) return "zh";
        if (latin) return "en";
        return "en";
    }

    private static String buildPrompt(String chunk, String targetLanguage) {
        return "<｜hy_begin▁of▁sentence｜><｜hy_User｜>"
                + "Translate the following text into " + targetLanguage
                + ". Note that you should only output the translated result "
                + "without any additional explanation:\n\n"
                + chunk
                + "<｜hy_Assistant｜>";
    }

    private static String cleanTranslation(String raw) {
        if (raw == null) return "";
        String result = raw.replace("<｜hy_place▁holder▁no▁2｜>", "")
                .replace("<｜hy_end▁of▁sentence｜>", "")
                .replace("<｜hy_place▁holder▁no▁8｜>", "")
                .trim();
        return result;
    }

    private static List<String> splitChunks(String text, int maxChars) {
        List<String> chunks = new ArrayList<>();
        int start = 0;
        while (start < text.length()) {
            int end = Math.min(text.length(), start + maxChars);
            if (end < text.length()) {
                int newline = text.lastIndexOf('\n', end);
                int space = text.lastIndexOf(' ', end);
                int boundary = Math.max(newline, space);
                if (boundary > start + maxChars / 2) end = boundary + 1;
            }
            String chunk = text.substring(start, end).trim();
            if (!chunk.isEmpty()) chunks.add(chunk);
            start = Math.max(end, start + 1);
        }
        return chunks;
    }

    static void startDownload(final Context context, final Listener listener) {
        if (context == null || downloading) return;
        final Context app = context.getApplicationContext();
        if (isInstalled(app)) {
            if (listener != null) MAIN.post(() -> listener.onFinished(true));
            return;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && context instanceof Activity) {
            Activity activity = (Activity) context;
            if (activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) {
                try {
                    activity.requestPermissions(new String[]{
                            Manifest.permission.POST_NOTIFICATIONS},
                            NOTIFICATION_PERMISSION_REQUEST);
                } catch (Exception ignored) {
                    // Continue without notification permission.
                }
            }
        }
        downloading = true;
        percent = 0;
        lastNotifiedPercent = -1;
        WhisperModels.notifyModelsChanged();
        AppLog.log(TAG, "download start url=" + URL);
        tryStartService(app);
        AppExecutors.io().execute(() -> {
            boolean success = false;
            File target = modelFile(app);
            File temp = new File(target.getParentFile(), FILE_NAME + ".tmp");
            try {
                File dir = target.getParentFile();
                if (dir != null && !dir.isDirectory() && !dir.mkdirs()) {
                    throw new IOException("Could not create model directory");
                }
                if (dir != null) {
                    long usable = dir.getUsableSpace();
                    if (usable > 0 && usable < EXPECTED_BYTES + 64L * 1024 * 1024) {
                        throw new IOException("Not enough free space");
                    }
                }
                int attempts = 0;
                while (!success && attempts < 16) {
                    boolean retryable = true;
                    HttpURLConnection connection = null;
                    InputStream input = null;
                    FileOutputStream output = null;
                    long written = temp.isFile() ? temp.length() : 0L;
                    if (written > EXPECTED_BYTES) {
                        //noinspection ResultOfMethodCallIgnored
                        temp.delete();
                        written = 0L;
                    }
                    try {
                        connection = openConnection(URL, written);
                        int code = connection.getResponseCode();
                        if (code == 416) {
                            if (written >= EXPECTED_BYTES) {
                                success = true;
                                break;
                            }
                            retryable = false;
                            throw new IOException("HTTP 416");
                        }
                        if (code == 206) {
                            input = connection.getInputStream();
                            output = new FileOutputStream(temp, written > 0);
                        } else if (code == 200) {
                            written = 0L;
                            input = connection.getInputStream();
                            output = new FileOutputStream(temp, false);
                        } else {
                            if (code >= 400 && code < 500 && code != 408 && code != 429) {
                                retryable = false;
                            }
                            throw new IOException("HTTP " + code);
                        }
                        byte[] buffer = new byte[128 * 1024];
                        int read;
                        int lastPercent = -1;
                        long lastNotify = 0L;
                        while ((read = input.read(buffer)) != -1) {
                            output.write(buffer, 0, read);
                            written += read;
                            int p = (int) Math.max(0L, Math.min(99L,
                                    written * 100L / EXPECTED_BYTES));
                            if (p != lastPercent) {
                                lastPercent = p;
                                percent = p;
                                long now = SystemClock.uptimeMillis();
                                if (now - lastNotify >= 150 || p >= 99) {
                                    lastNotify = now;
                                    final int value = p;
                                    if (listener != null) {
                                        MAIN.post(() -> listener.onProgress(value));
                                    }
                                    if (lastNotifiedPercent < 0 || p >= 100
                                            || p - lastNotifiedPercent >= 2) {
                                        lastNotifiedPercent = p;
                                        WhisperModels.notifyModelsChanged();
                                    }
                                }
                            }
                        }
                        output.flush();
                        output.close();
                        output = null;
                        input.close();
                        input = null;
                        if (written < EXPECTED_BYTES * 95L / 100L) {
                            throw new IOException("Incomplete download");
                        }
                        success = true;
                    } catch (Throwable failure) {
                        AppLog.log(TAG, "download attempt failed attempt=" + (attempts + 1)
                                + " written=" + written + " error=" + failure);
                        if (!retryable) break;
                        attempts++;
                        if (attempts >= 16) break;
                        try {
                            Thread.sleep(Math.min(15000L,
                                    1000L * (1L << Math.min(4, Math.max(0, attempts - 1)))));
                        } catch (InterruptedException interrupted) {
                            Thread.currentThread().interrupt();
                            break;
                        }
                    } finally {
                        try {
                            if (output != null) output.close();
                        } catch (Exception ignored) {
                        }
                        try {
                            if (input != null) input.close();
                        } catch (Exception ignored) {
                        }
                        if (connection != null) connection.disconnect();
                    }
                }
                if (!success) throw new IOException("Download failed");
                if (target.exists() && !target.delete()) {
                    throw new IOException("Could not replace model");
                }
                if (!temp.renameTo(target)) throw new IOException("Could not save model");
                percent = 100;
                AppLog.log(TAG, "download complete bytes=" + EXPECTED_BYTES);
            } catch (Throwable failure) {
                AppLog.log(TAG, "download failed: " + failure);
            } finally {
                downloading = false;
                stopServiceIfIdle(app);
                WhisperModels.notifyModelsChanged();
            }
            final boolean ok = success;
            if (listener != null) MAIN.post(() -> listener.onFinished(ok));
        });
    }

    static boolean deleteModel(Context context) {
        if (context == null || downloading) return false;
        File file = modelFile(context);
        //noinspection ResultOfMethodCallIgnored
        file.delete();
        File temp = new File(file.getParentFile(), FILE_NAME + ".tmp");
        //noinspection ResultOfMethodCallIgnored
        temp.delete();
        AppLog.log(TAG, "model deleted path=" + file);
        PillNotifications.makeText(context.getApplicationContext(),
                R.string.whisper_models_deleted, PillNotifications.LENGTH_SHORT).show();
        WhisperModels.notifyModelsChanged();
        return true;
    }

    private static HttpURLConnection openConnection(String urlText, long rangeStart)
            throws IOException {
        URL current = new URL(urlText);
        for (int redirect = 0; redirect < 8; redirect++) {
            HttpURLConnection connection = (HttpURLConnection) current.openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(20000);
            connection.setReadTimeout(60000);
            connection.setRequestProperty("User-Agent", "ESPm/1.13 (Android)");
            connection.setRequestProperty("Accept", "*/*");
            connection.setRequestProperty("Connection", "close");
            if (rangeStart > 0) {
                connection.setRequestProperty("Range", "bytes=" + rangeStart + "-");
            }
            connection.connect();
            int code = connection.getResponseCode();
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                String location = connection.getHeaderField("Location");
                connection.disconnect();
                if (location == null || location.trim().isEmpty()) {
                    throw new IOException("Redirect without location");
                }
                current = new URL(current, location);
                continue;
            }
            if ((code >= 200 && code < 300) || code == 416
                    || (code >= 400 && code < 500 && code != 408 && code != 429)) {
                return connection;
            }
            connection.disconnect();
            throw new IOException("HTTP " + code);
        }
        throw new IOException("Too many redirects");
    }

    private static void tryStartService(Context context) {
        try {
            Intent intent = new Intent(context, WhisperDownloadService.class);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent);
            } else {
                context.startService(intent);
            }
        } catch (Throwable ignored) {
            // Download still runs while the app is alive.
        }
    }

    private static void stopServiceIfIdle(Context context) {
        if (downloading || QwenModel.isDownloading()) return;
        for (WhisperModels.Model model : WhisperModels.MODELS) {
            if (WhisperModels.isDownloading(model)) return;
        }
        try {
            context.stopService(new Intent(context, WhisperDownloadService.class));
        } catch (Throwable ignored) {
            // ignore
        }
    }
}
