package com.markoutte.textviewer;

import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;

/** Downloads and runs the local Qwen3.5-0.8B GGUF model. */
final class QwenModel {
    interface Listener {
        void onProgress(int percent);
        void onFinished(boolean success);
    }

    private static final String MODEL_DIR = "qwen";
    private static final String FILE_NAME = "Qwen3.5-0.8B-Q4_K_M.gguf";
    private static final String LEGACY_FILE_NAME = "qwen2.5-0.5b-instruct-q4_k_m.gguf";
    private static final String URL =
            "https://huggingface.co/unsloth/Qwen3.5-0.8B-GGUF/resolve/main/"
                    + "Qwen3.5-0.8B-Q4_K_M.gguf";
    static final long EXPECTED_BYTES = 532517120L;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static volatile boolean downloading;
    private static volatile int percent;
    private static volatile int lastNotifiedPercent = -1;

    private QwenModel() {
    }

    static File modelFile(Context context) {
        File dir = new File(new File(context.getApplicationContext().getFilesDir(), "rss"),
                MODEL_DIR);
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

    static String generate(Context context, String prompt, int maxTokens) {
        if (context == null || prompt == null || !isInstalled(context)) return null;
        File model = modelFile(context);
        synchronized (QwenModel.class) {
            long ptr = QwenBridge.nativeInit(model.getAbsolutePath());
            if (ptr == 0L) {
                AppLog.log("QWEN", "qwen init failed path=" + model);
                return null;
            }
            try {
                QwenBridge.nativeSetCancelled(false);
                String result = QwenBridge.nativeGenerate(ptr, prompt, maxTokens, 4);
                AppLog.log("QWEN", "qwen generated chars=" + (result == null ? 0 : result.length()));
                return result;
            } catch (Throwable failure) {
                AppLog.log("QWEN", "qwen generate failed: " + failure);
                return null;
            } finally {
                QwenBridge.nativeFree(ptr);
            }
        }
    }

    static String summarize(Context context, String prompt, int maxTokens) {
        return generate(context, prompt, maxTokens);
    }

    static void cancelGeneration() {
        try {
            QwenBridge.nativeSetCancelled(true);
        } catch (Throwable ignored) {
            // Native library may not be loaded yet.
        }
    }

    static void resetCancellation() {
        try {
            QwenBridge.nativeSetCancelled(false);
        } catch (Throwable ignored) {
            // Native library may not be loaded yet.
        }
    }

    static void startDownload(final Context context, final Listener listener) {
        if (context == null || downloading) return;
        final Context app = context.getApplicationContext();
        if (isInstalled(app)) {
            if (listener != null) MAIN.post(() -> listener.onFinished(true));
            return;
        }
        downloading = true;
        percent = 0;
        lastNotifiedPercent = -1;
        WhisperModels.notifyModelsChanged();
        AppLog.log("RSS", "qwen download start url=" + URL);
        tryStartService(app);
        AppExecutors.io().execute(() -> {
            boolean success = false;
            File target = modelFile(app);
            File temp = new File(target.getParentFile(), FILE_NAME + ".tmp");
            HttpURLConnection connection = null;
            InputStream input = null;
            FileOutputStream output = null;
            try {
                long existing = temp.isFile() ? temp.length() : 0L;
                if (existing > 0 && existing < EXPECTED_BYTES) {
                    connection = openRange(URL, existing);
                    int code = connection.getResponseCode();
                    if (code == 200) existing = 0L;
                    input = connection.getInputStream();
                    output = new FileOutputStream(temp, existing > 0);
                } else {
                    if (temp.isFile()) {
                        //noinspection ResultOfMethodCallIgnored
                        temp.delete();
                    }
                    existing = 0L;
                    connection = RssFetcher.openConnection(URL,
                            "application/octet-stream, */*");
                    input = connection.getInputStream();
                    output = new FileOutputStream(temp, false);
                }
                byte[] buffer = new byte[128 * 1024];
                int read;
                long written = existing;
                int lastPercent = -1;
                while ((read = input.read(buffer)) != -1) {
                    output.write(buffer, 0, read);
                    written += read;
                    int p = (int) Math.max(0, Math.min(99L, written * 100L / EXPECTED_BYTES));
                    if (p != lastPercent) {
                        lastPercent = p;
                        percent = p;
                        final int value = p;
                        if (listener != null) MAIN.post(() -> listener.onProgress(value));
                        if (lastNotifiedPercent < 0 || p >= 100
                                || p - lastNotifiedPercent >= 2) {
                            lastNotifiedPercent = p;
                            WhisperModels.notifyModelsChanged();
                        }
                    }
                }
                output.flush();
                output.close();
                output = null;
                input.close();
                input = null;
                if (written < EXPECTED_BYTES * 95L / 100L) {
                    throw new IOException("Incomplete model");
                }
                if (target.exists() && !target.delete()) {
                    throw new IOException("Could not replace model");
                }
                if (!temp.renameTo(target)) throw new IOException("Could not save model");
                deleteLegacyModel(app);
                percent = 100;
                success = true;
                AppLog.log("RSS", "qwen download complete bytes=" + written);
            } catch (Throwable failure) {
                AppLog.log("RSS", "qwen download failed: " + failure);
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
                downloading = false;
                stopServiceIfIdle(app);
                WhisperModels.notifyModelsChanged();
            }
            final boolean ok = success;
            if (listener != null) MAIN.post(() -> listener.onFinished(ok));
        });
    }

    private static void deleteLegacyModel(Context context) {
        File file = modelFile(context);
        File dir = file.getParentFile();
        if (dir == null) return;
        //noinspection ResultOfMethodCallIgnored
        new File(dir, LEGACY_FILE_NAME).delete();
        //noinspection ResultOfMethodCallIgnored
        new File(dir, LEGACY_FILE_NAME + ".tmp").delete();
    }

    static boolean deleteModel(Context context) {
        if (context == null || downloading) return false;
        File file = modelFile(context);
        //noinspection ResultOfMethodCallIgnored
        file.delete();
        File temp = new File(file.getParentFile(), FILE_NAME + ".tmp");
        //noinspection ResultOfMethodCallIgnored
        temp.delete();
        deleteLegacyModel(context);
        AppLog.log("RSS", "qwen model deleted path=" + file);
        PillNotifications.makeText(context.getApplicationContext(),
                R.string.whisper_models_deleted, PillNotifications.LENGTH_SHORT).show();
        WhisperModels.notifyModelsChanged();
        return true;
    }

    private static HttpURLConnection openRange(String urlText, long rangeStart)
            throws IOException {
        // Download redirects manually and request the remaining byte range.
        java.net.URL current = new java.net.URL(urlText);
        for (int redirect = 0; redirect < 8; redirect++) {
            HttpURLConnection connection = (HttpURLConnection) current.openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(20000);
            connection.setReadTimeout(60000);
            connection.setRequestProperty("User-Agent", "ESPm/1.10 (Android)");
            connection.setRequestProperty("Accept", "*/*");
            connection.setRequestProperty("Range", "bytes=" + rangeStart + "-");
            connection.connect();
            int code = connection.getResponseCode();
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                String location = connection.getHeaderField("Location");
                connection.disconnect();
                if (location == null) throw new IOException("Redirect without location");
                current = new java.net.URL(current, location);
                continue;
            }
            if (code == 206 || code == 200) return connection;
            connection.disconnect();
            throw new IOException("HTTP " + code);
        }
        throw new IOException("Too many redirects");
    }

    private static void tryStartService(Context context) {
        try {
            Intent intent = new Intent(context, WhisperDownloadService.class);
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                context.startForegroundService(intent);
            } else {
                context.startService(intent);
            }
        } catch (Throwable ignored) {
            // Download still runs while the app is alive.
        }
    }

    private static void stopServiceIfIdle(Context context) {
        if (downloading || HyMtModel.isDownloading()) return;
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
