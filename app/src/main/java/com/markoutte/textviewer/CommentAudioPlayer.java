package com.markoutte.textviewer;

import android.media.MediaPlayer;

import java.io.File;

/** Plays one comment voice note at a time with pause/resume and seeking. */
final class CommentAudioPlayer {

    private MediaPlayer player;
    private String currentPath;
    private Runnable stateListener;

    boolean toggle(String path, Runnable onStateChanged) {
        return toggle(path, 0L, onStateChanged);
    }

    boolean toggle(String path, long startPositionMs, Runnable onStateChanged) {
        if (path == null || path.isEmpty()) return false;
        if (player != null && path.equals(currentPath)) {
            try {
                if (player.isPlaying()) {
                    player.pause();
                    stateListener = onStateChanged;
                    if (stateListener != null) stateListener.run();
                    return false;
                } else {
                    player.start();
                    stateListener = onStateChanged;
                    if (stateListener != null) stateListener.run();
                    return true;
                }
            } catch (Exception e) {
                stopInternal();
                return false;
            }
        }
        return startPath(path, startPositionMs, onStateChanged);
    }

    boolean playFrom(String path, long positionMs, Runnable onStateChanged) {
        if (path == null || path.isEmpty()) return false;
        return startPath(path, positionMs, onStateChanged);
    }

    private boolean startPath(String path, long startPositionMs, Runnable onStateChanged) {
        stopInternal();
        File file = new File(path);
        if (!file.isFile()) return false;
        MediaPlayer mp = null;
        try {
            mp = new MediaPlayer();
            mp.setDataSource(path);
            final MediaPlayer created = mp;
            mp.setOnCompletionListener(mediaPlayer -> {
                if (player == created) {
                    stopInternal();
                    if (stateListener != null) stateListener.run();
                }
            });
            mp.prepare();
            if (startPositionMs > 0) {
                try {
                    mp.seekTo((int) Math.min(Integer.MAX_VALUE, startPositionMs));
                } catch (Exception ignored) {
                    // Start from the beginning if seeking is unsupported.
                }
            }
            mp.start();
            player = mp;
            currentPath = path;
            stateListener = onStateChanged;
            if (stateListener != null) stateListener.run();
            return true;
        } catch (Exception e) {
            if (mp != null) {
                try {
                    mp.release();
                } catch (Exception ignored) {
                    // Ignore cleanup failures.
                }
            }
            player = null;
            currentPath = null;
            return false;
        }
    }

    boolean isPlaying(String path) {
        if (player == null || path == null || !path.equals(currentPath)) return false;
        try {
            return player.isPlaying();
        } catch (Exception ignored) {
            return false;
        }
    }

    boolean isCurrent(String path) {
        return player != null && path != null && path.equals(currentPath);
    }

    String getPlayingPath() {
        return currentPath;
    }

    long getPosition() {
        if (player == null) return 0L;
        try {
            return Math.max(0L, player.getCurrentPosition());
        } catch (Exception ignored) {
            return 0L;
        }
    }

    long getDuration() {
        if (player == null) return 0L;
        try {
            return Math.max(0L, player.getDuration());
        } catch (Exception ignored) {
            return 0L;
        }
    }

    float getProgress() {
        long duration = getDuration();
        if (duration <= 0) return 0f;
        return Math.max(0f, Math.min(1f, getPosition() / (float) duration));
    }

    void stop() {
        if (player == null) return;
        Runnable listener = stateListener;
        stopInternal();
        if (listener != null) listener.run();
    }

    void release() {
        stopInternal();
        stateListener = null;
    }

    private void stopInternal() {
        if (player != null) {
            try {
                if (player.isPlaying()) player.stop();
            } catch (Exception ignored) {
                // Already stopped or released.
            }
            try {
                player.release();
            } catch (Exception ignored) {
                // Ignore cleanup failures.
            }
            player = null;
        }
        currentPath = null;
    }
}
