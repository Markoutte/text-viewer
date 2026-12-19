package com.markoutte.textviewer;

import android.os.Handler;
import android.os.Looper;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Builds and caches waveform bars from the actual recorded audio signal. */
final class AudioWaveform {
    private static final int MAX_BARS = 120;
    private static final Map<String, String> CACHE = new ConcurrentHashMap<>();
    private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "audio-waveform");
        thread.setDaemon(true);
        return thread;
    });
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    interface Callback {
        void onWaveform(String waveform);
    }

    private AudioWaveform() {
    }

    /** Converts amplitude samples captured while recording into compact percentages. */
    static String fromSamples(List<Integer> samples) {
        if (samples == null || samples.isEmpty()) return "";
        int max = 0;
        for (Integer sample : samples) {
            if (sample != null && sample > max) max = sample;
        }
        if (max <= 0) max = 1;
        int targetCount = Math.min(samples.size(), MAX_BARS);
        StringBuilder result = new StringBuilder();
        for (int i = 0; i < targetCount; i++) {
            int start = (int) ((long) i * samples.size() / targetCount);
            int end = Math.max(start + 1,
                    (int) ((long) (i + 1) * samples.size() / targetCount));
            int peak = 0;
            for (int j = start; j < end && j < samples.size(); j++) {
                Integer sample = samples.get(j);
                if (sample != null && sample > peak) peak = sample;
            }
            int value = Math.max(8, Math.min(100, Math.round(peak * 100f / max)));
            if (i > 0) result.append(',');
            result.append(value);
        }
        return result.toString();
    }

    /** Computes waveform bars from decoded PCM samples of the saved recording. */
    static String fromPcm(float[] samples) {
        if (samples == null || samples.length == 0) return "";
        int bars = Math.min(MAX_BARS, Math.max(4, samples.length / 8));
        if (bars <= 0) return "";
        double[] rms = new double[bars];
        double maxRms = 0.0;
        for (int i = 0; i < bars; i++) {
            int start = (int) ((long) i * samples.length / bars);
            int end = Math.max(start + 1,
                    (int) ((long) (i + 1) * samples.length / bars));
            double sum = 0.0;
            int count = 0;
            for (int j = start; j < end && j < samples.length; j++) {
                double value = samples[j];
                sum += value * value;
                count++;
            }
            double value = count > 0 ? Math.sqrt(sum / count) : 0.0;
            rms[i] = value;
            if (value > maxRms) maxRms = value;
        }
        if (maxRms <= 1e-6) {
            StringBuilder silence = new StringBuilder();
            for (int i = 0; i < bars; i++) {
                if (i > 0) silence.append(',');
                silence.append(8);
            }
            return silence.toString();
        }
        StringBuilder result = new StringBuilder();
        for (int i = 0; i < bars; i++) {
            double normalized = Math.sqrt(Math.max(0.0, rms[i] / maxRms));
            int value = (int) Math.round(8.0 + 92.0 * normalized);
            value = Math.max(8, Math.min(100, value));
            if (i > 0) result.append(',');
            result.append(value);
        }
        return result.toString();
    }

    static File sidecarFor(File audioFile) {
        if (audioFile == null) return null;
        File parent = audioFile.getParentFile();
        if (parent == null) return null;
        return new File(parent, "." + audioFile.getName() + ".wave");
    }

    static String readSidecar(File audioFile) {
        File sidecar = sidecarFor(audioFile);
        if (sidecar == null || !sidecar.isFile()) return "";
        try (FileInputStream in = new FileInputStream(sidecar)) {
            int size = (int) Math.min(sidecar.length(), 8192L);
            byte[] data = new byte[Math.max(0, size)];
            int read = 0;
            while (read < data.length) {
                int count = in.read(data, read, data.length - read);
                if (count < 0) break;
                read += count;
            }
            String text = new String(data, 0, read, StandardCharsets.UTF_8).trim();
            return hasEnoughValues(text) ? text : "";
        } catch (Exception ignored) {
            return "";
        }
    }

    static void writeSidecar(File audioFile, String waveform) {
        if (audioFile == null || waveform == null || waveform.trim().isEmpty()) return;
        File sidecar = sidecarFor(audioFile);
        if (sidecar == null) return;
        try (FileOutputStream out = new FileOutputStream(sidecar, false)) {
            out.write(waveform.getBytes(StandardCharsets.UTF_8));
            out.flush();
        } catch (Exception ignored) {
            // Sidecar is only a cache; waveform can be recomputed from audio.
        }
    }

    static void deleteSidecar(File audioFile) {
        File sidecar = sidecarFor(audioFile);
        if (sidecar != null && sidecar.isFile()) {
            //noinspection ResultOfMethodCallIgnored
            sidecar.delete();
        }
    }

    static void renameSidecar(File from, File to) {
        File source = sidecarFor(from);
        File target = sidecarFor(to);
        if (source == null || target == null || !source.isFile()) return;
        //noinspection ResultOfMethodCallIgnored
        target.delete();
        //noinspection ResultOfMethodCallIgnored
        source.renameTo(target);
    }

    /** Returns a cached waveform string if it is available without decoding. */
    static String resolveCached(File audioFile) {
        if (audioFile == null || !audioFile.isFile()) return "";
        String sidecar = readSidecar(audioFile);
        if (!sidecar.isEmpty()) {
            CACHE.put(cacheKey(audioFile), sidecar);
            return sidecar;
        }
        String cached = CACHE.get(cacheKey(audioFile));
        return cached == null ? "" : cached;
    }

    /**
     * Decodes the audio file off the UI thread and posts the resulting waveform
     * back on the main thread.
     */
    static void resolveAsync(final File audioFile, final Callback callback) {
        if (callback == null) return;
        if (audioFile == null || !audioFile.isFile()) {
            MAIN.post(() -> callback.onWaveform(""));
            return;
        }
        final String key = cacheKey(audioFile);
        String cached = resolveCached(audioFile);
        if (!cached.isEmpty()) {
            MAIN.post(() -> callback.onWaveform(cached));
            return;
        }
        EXECUTOR.execute(() -> {
            String waveform = "";
            try {
                float[] pcm = AudioPcmDecoder.decodeToFloat16k(audioFile.getAbsolutePath());
                waveform = fromPcm(pcm);
                if (!waveform.isEmpty()) {
                    CACHE.put(key, waveform);
                    writeSidecar(audioFile, waveform);
                }
            } catch (Throwable failure) {
                AppLog.log("WHISPER", "waveform decode failed path=" + audioFile
                        + " error=" + failure);
            }
            final String result = waveform;
            MAIN.post(() -> callback.onWaveform(result));
        });
    }

    private static String cacheKey(File file) {
        return file.getAbsolutePath() + ":" + file.length() + ":" + file.lastModified();
    }

    private static boolean hasEnoughValues(String raw) {
        if (raw == null || raw.trim().isEmpty()) return false;
        int count = 1;
        for (int i = 0; i < raw.length(); i++) {
            if (raw.charAt(i) == ',') count++;
        }
        return count >= 4;
    }
}
