package com.markoutte.textviewer;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import java.io.File;
import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Runs local whisper.cpp transcription from a background thread. */
final class LocalWhisper {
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
                File model = WhisperModels.getActiveModelFile(appContext);
                if (model == null || !model.isFile()) {
                    throw new IOException("Speech recognition model is not available");
                }
                long whisperContext = WhisperBridge.init(model.getAbsolutePath());
                if (whisperContext == 0L) throw new IOException("Failed to load model");
                String text;
                try {
                    int threads = Math.max(1, Math.min(4,
                            Runtime.getRuntime().availableProcessors()));
                    text = WhisperBridge.transcribe(whisperContext, samples, threads,
                            WhisperModels.getWhisperLanguageCode(appContext));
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
}
