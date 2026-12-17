package com.markoutte.textviewer;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Runs local whisper.cpp transcription from a background thread. */
final class LocalWhisper {
    private static final String MODEL_DIR = "whisper";
    private static final String MODEL_NAME = "ggml-tiny-q5_1.bin";
    private static final String MODEL_ASSET = "models/" + MODEL_NAME;
    private static final Object MODEL_LOCK = new Object();
    private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor();

    interface Callback {
        void onResult(String text);
        void onError(String message);
    }

    private LocalWhisper() {
    }

    static void transcribeAsync(Context context, String audioPath, Callback callback) {
        final Context appContext = context.getApplicationContext();
        final Handler mainHandler = new Handler(Looper.getMainLooper());
        EXECUTOR.execute(() -> {
            try {
                float[] samples = AudioPcmDecoder.decodeToFloat16k(audioPath);
                if (samples.length == 0) throw new IOException("Empty audio");
                File model = ensureModel(appContext);
                long whisperContext = WhisperBridge.init(model.getAbsolutePath());
                if (whisperContext == 0L) throw new IOException("Failed to load model");
                String text;
                try {
                    int threads = Math.max(1, Math.min(4,
                            Runtime.getRuntime().availableProcessors()));
                    text = WhisperBridge.transcribe(whisperContext, samples, threads, "auto");
                } finally {
                    WhisperBridge.free(whisperContext);
                }
                if (text == null) throw new IOException("Failed to run whisper");
                final String result = text.trim();
                mainHandler.post(() -> callback.onResult(result));
            } catch (Throwable failure) {
                String message = failure.getMessage();
                if (message == null || message.trim().isEmpty()) {
                    message = failure.getClass().getSimpleName();
                }
                final String error = message;
                mainHandler.post(() -> callback.onError(error));
            }
        });
    }

    private static File ensureModel(Context context) throws IOException {
        synchronized (MODEL_LOCK) {
            File dir = new File(context.getFilesDir(), MODEL_DIR);
            if (!dir.isDirectory() && !dir.mkdirs()) {
                throw new IOException("Could not create model directory");
            }
            File model = new File(dir, MODEL_NAME);
            File marker = new File(dir, MODEL_NAME + ".ready");
            if (model.isFile() && marker.isFile() && model.length() > 0) {
                return model;
            }
            File temp = new File(dir, MODEL_NAME + ".tmp");
            try (InputStream input = context.getAssets().open(MODEL_ASSET);
                 OutputStream output = new FileOutputStream(temp)) {
                byte[] buffer = new byte[64 * 1024];
                int read;
                while ((read = input.read(buffer)) != -1) {
                    output.write(buffer, 0, read);
                }
            }
            if (model.exists() && !model.delete()) {
                //noinspection ResultOfMethodCallIgnored
                temp.delete();
                throw new IOException("Could not replace model");
            }
            if (!temp.renameTo(model)) {
                //noinspection ResultOfMethodCallIgnored
                temp.delete();
                throw new IOException("Could not install model");
            }
            try (FileOutputStream markerOut = new FileOutputStream(marker)) {
                markerOut.write(String.valueOf(model.length())
                        .getBytes(StandardCharsets.UTF_8));
            }
            return model;
        }
    }
}
