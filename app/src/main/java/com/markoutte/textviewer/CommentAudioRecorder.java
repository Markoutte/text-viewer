package com.markoutte.textviewer;

import android.media.MediaRecorder;
import android.os.SystemClock;

import java.io.File;

/** Records one voice note for a comment into an app-private file. */
final class CommentAudioRecorder {

    private MediaRecorder recorder;
    private File outputFile;
    private long startedAt;
    private boolean recording;

    boolean start(File file) {
        stopQuietly();
        if (file == null) return false;
        File parent = file.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) return false;
        MediaRecorder mr = null;
        try {
            mr = new MediaRecorder();
            mr.setAudioSource(MediaRecorder.AudioSource.MIC);
            mr.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
            mr.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
            mr.setAudioEncodingBitRate(64000);
            mr.setAudioSamplingRate(44100);
            mr.setOutputFile(file.getAbsolutePath());
            mr.prepare();
            mr.start();
            recorder = mr;
            outputFile = file;
            startedAt = SystemClock.elapsedRealtime();
            recording = true;
            return true;
        } catch (Exception e) {
            if (mr != null) {
                try {
                    mr.reset();
                } catch (Exception ignored) {
                    // Ignore cleanup failures.
                }
                try {
                    mr.release();
                } catch (Exception ignored) {
                    // Ignore cleanup failures.
                }
            }
            //noinspection ResultOfMethodCallIgnored
            file.delete();
            recorder = null;
            outputFile = null;
            recording = false;
            return false;
        }
    }

    /** Stops recording and returns its duration in milliseconds, or -1 on failure. */
    long stop() {
        if (!recording || recorder == null) return -1;
        long duration = Math.max(0L, SystemClock.elapsedRealtime() - startedAt);
        File file = outputFile;
        boolean ok = true;
        try {
            recorder.stop();
        } catch (Exception e) {
            ok = false;
        } finally {
            releaseRecorder();
        }
        recording = false;
        if (!ok || file == null || !file.isFile() || file.length() == 0) {
            if (file != null) {
                //noinspection ResultOfMethodCallIgnored
                file.delete();
            }
            return -1;
        }
        return duration;
    }

    void cancel() {
        stopQuietly();
    }

    boolean isRecording() {
        return recording;
    }

    File getOutputFile() {
        return outputFile;
    }

    int getMaxAmplitude() {
        if (!recording || recorder == null) return 0;
        try {
            return recorder.getMaxAmplitude();
        } catch (Exception ignored) {
            return 0;
        }
    }

    long elapsedMs() {
        return recording ? Math.max(0L, SystemClock.elapsedRealtime() - startedAt) : 0L;
    }

    private void stopQuietly() {
        File file = outputFile;
        if (recorder != null) {
            if (recording) {
                try {
                    recorder.stop();
                } catch (Exception ignored) {
                    // Recording was too short or already broken.
                }
            }
            releaseRecorder();
        }
        if (file != null) {
            //noinspection ResultOfMethodCallIgnored
            file.delete();
        }
        outputFile = null;
        recording = false;
    }

    private void releaseRecorder() {
        if (recorder != null) {
            try {
                recorder.reset();
            } catch (Exception ignored) {
                // Ignore cleanup failures.
            }
            try {
                recorder.release();
            } catch (Exception ignored) {
                // Ignore cleanup failures.
            }
            recorder = null;
        }
        outputFile = null;
    }
}
