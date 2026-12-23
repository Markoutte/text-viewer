package com.markoutte.textviewer;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.security.MessageDigest;
import java.util.Arrays;

/**
 * Watches the currently opened document for external changes without keeping
 * file metadata or hashing logic inside the activity.
 */
final class DocumentWatcher {

    private static final long WATCH_INTERVAL_MS = 2500L;
    private static final long MAX_HASH_BYTES = TextLoader.MAX_BYTES;

    interface Host {
        Context appContext();
        boolean isDestroyed();
        boolean isActivityResumed();
        boolean isLoading();
        boolean isSaving();
        boolean hasDocument();
        Uri currentUri();
        File openedLocalFile();
        File resolvedDocumentFile();
        void onWatchStateChanged();
        void postToUi(Runnable action);
    }

    /** Lightweight snapshot of a document's on-disk/provider state. */
    static final class State {
        final boolean exists;
        final long lastModified;
        final long size;
        final byte[] contentHash;

        State(boolean exists, long lastModified, long size, byte[] contentHash) {
            this.exists = exists;
            this.lastModified = lastModified;
            this.size = size;
            this.contentHash = contentHash;
        }

        boolean hasMetadata() {
            return exists && (lastModified >= 0 || size >= 0);
        }
    }

    private final Host host;
    private Handler handler;
    private boolean checkRunning;
    private int generation;
    private State baseline;
    private boolean changeDetected;
    private final Runnable watchRunnable = this::checkDocumentForChanges;

    DocumentWatcher(Host host) {
        this.host = host;
        this.handler = new Handler(Looper.getMainLooper());
    }

    boolean isChangeDetected() {
        return changeDetected;
    }

    void clear() {
        generation++;
        baseline = null;
        changeDetected = false;
        checkRunning = false;
        if (handler != null) handler.removeCallbacks(watchRunnable);
    }

    void cancelPending() {
        if (handler != null) handler.removeCallbacks(watchRunnable);
    }

    void destroy() {
        clear();
        handler = null;
    }

    void resetBaseline(Uri sourceUri, File sourceFile, boolean metadataOnly,
                       byte[] sourceBytes) {
        final int nextGeneration = ++generation;
        baseline = null;
        changeDetected = false;
        checkRunning = false;
        if (handler != null) handler.removeCallbacks(watchRunnable);

        byte[] snapshot = sourceBytes;
        if (snapshot != null && snapshot.length > MAX_HASH_BYTES) snapshot = null;
        final byte[] snapshotBytes = snapshot;
        final Context appContext = host.appContext();
        new Thread(() -> {
            final byte[] snapshotHash = snapshotBytes == null ? null : sha256(snapshotBytes);
            State state = captureDocumentState(
                    appContext, sourceUri, sourceFile,
                    !metadataOnly && snapshotHash == null);
            if (state != null && state.exists && snapshotHash != null) {
                state = new State(true, state.lastModified, state.size, snapshotHash);
            }
            final State result = state;
            host.postToUi(() -> {
                if (host.isDestroyed() || nextGeneration != generation) return;
                baseline = result;
                host.onWatchStateChanged();
                schedule(WATCH_INTERVAL_MS);
            });
        }, "document-watch-baseline").start();
    }

    /**
     * Path resolution can switch the watched source from a content URI to a
     * real file. Rebase metadata for that file without forgetting that the
     * document may already have changed while the lookup was running.
     */
    void rebase(File resolvedFile, boolean metadataOnly, byte[] sourceBytes) {
        final int nextGeneration = ++generation;
        checkRunning = false;
        if (handler != null) handler.removeCallbacks(watchRunnable);

        byte[] snapshot = sourceBytes;
        if (snapshot != null && snapshot.length > MAX_HASH_BYTES) snapshot = null;
        final byte[] snapshotBytes = snapshot;
        final State oldBaseline = baseline;
        final boolean alreadyDetected = changeDetected;
        final Context appContext = host.appContext();
        new Thread(() -> {
            final byte[] snapshotHash = snapshotBytes == null ? null : sha256(snapshotBytes);
            State current = captureDocumentState(appContext, null, resolvedFile,
                    !metadataOnly);
            boolean changed = alreadyDetected;
            if (!changed && current != null && current.exists) {
                if (snapshotHash != null) {
                    changed = current.contentHash == null
                            || !Arrays.equals(snapshotHash, current.contentHash);
                } else if (oldBaseline != null) {
                    changed = stateChanged(oldBaseline, current);
                }
            }
            State resultBaseline = current;
            if (resultBaseline != null && resultBaseline.exists && snapshotHash != null) {
                resultBaseline = new State(true, resultBaseline.lastModified,
                        resultBaseline.size, snapshotHash);
            }
            final State finalBaseline = resultBaseline;
            final boolean finalChanged = changed;
            host.postToUi(() -> {
                if (host.isDestroyed() || nextGeneration != generation) return;
                baseline = finalBaseline;
                changeDetected = finalChanged;
                host.onWatchStateChanged();
                if (!finalChanged) schedule(WATCH_INTERVAL_MS);
            });
        }, "document-watch-rebase").start();
    }

    void schedule(long delayMs) {
        if (handler == null) return;
        handler.removeCallbacks(watchRunnable);
        if (!host.isActivityResumed() || host.isDestroyed() || !host.hasDocument()
                || host.isLoading() || host.isSaving() || changeDetected || baseline == null
                || (host.currentUri() == null && host.openedLocalFile() == null)) {
            return;
        }
        handler.postDelayed(watchRunnable, Math.max(0L, delayMs));
    }

    private void checkDocumentForChanges() {
        Uri uri = host.currentUri();
        File openedLocal = host.openedLocalFile();
        if (!host.isActivityResumed() || host.isDestroyed() || !host.hasDocument()
                || host.isLoading() || host.isSaving() || changeDetected || baseline == null
                || checkRunning || (uri == null && openedLocal == null)) {
            return;
        }
        final int checkGeneration = generation;
        final Uri sourceUri = uri;
        final File sourceFile = openedLocal != null ? openedLocal : host.resolvedDocumentFile();
        final State currentBaseline = baseline;
        final Context appContext = host.appContext();
        checkRunning = true;
        new Thread(() -> {
            State current = captureDocumentState(
                    appContext, sourceUri, sourceFile, currentBaseline.contentHash != null);
            boolean changed = stateChanged(currentBaseline, current);
            host.postToUi(() -> {
                if (host.isDestroyed() || checkGeneration != generation) return;
                checkRunning = false;
                if (changed && !host.isLoading() && !host.isSaving()
                        && host.hasDocument()) {
                    if (!changeDetected) {
                        changeDetected = true;
                        host.onWatchStateChanged();
                    }
                } else if (!changeDetected) {
                    schedule(WATCH_INTERVAL_MS);
                }
            });
        }, "document-watch-check").start();
    }

    private State captureDocumentState(Context appContext, Uri sourceUri,
                                       File localFile, boolean includeHash) {
        File file = localFile;
        if (file != null && !file.exists() && sourceUri != null) {
            file = null;
        }
        if (file == null && sourceUri != null) {
            try {
                file = Util.documentFile(appContext, sourceUri);
            } catch (Exception ignored) {
                file = null;
            }
        }
        if (file != null) {
            if (!file.exists()) {
                return new State(false, -1, -1, null);
            }
            byte[] hash = includeHash
                    ? hashDocumentContent(appContext, null, file) : null;
            return new State(true, file.lastModified(), file.length(), hash);
        }
        if (sourceUri == null) {
            return new State(false, -1, -1, null);
        }
        long modified = -1;
        long size = -1;
        try (Cursor cursor = appContext.getContentResolver().query(sourceUri,
                new String[]{DocumentsContract.Document.COLUMN_LAST_MODIFIED,
                        OpenableColumns.SIZE}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                if (!cursor.isNull(0)) modified = cursor.getLong(0);
                if (!cursor.isNull(1)) size = cursor.getLong(1);
            }
        } catch (Exception ignored) {
            modified = queryDocumentLong(appContext, sourceUri,
                    DocumentsContract.Document.COLUMN_LAST_MODIFIED);
            size = queryDocumentLong(appContext, sourceUri, OpenableColumns.SIZE);
        }
        if (modified >= 0 || size >= 0) {
            byte[] metadataHash = (includeHash || modified < 0)
                    ? hashDocumentContent(appContext, sourceUri, null) : null;
            return new State(true, modified, size, metadataHash);
        }
        byte[] hash = hashDocumentContent(appContext, sourceUri, null);
        if (hash != null) {
            return new State(true, -1, -1, hash);
        }
        try (InputStream probe = appContext.getContentResolver().openInputStream(sourceUri)) {
            return new State(probe != null, -1, -1, null);
        } catch (Exception ignored) {
            return null;
        }
    }

    private static long queryDocumentLong(Context context, Uri uri, String column) {
        try (Cursor cursor = context.getContentResolver().query(
                uri, new String[]{column}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst() && !cursor.isNull(0)) {
                return cursor.getLong(0);
            }
        } catch (Exception ignored) {
            // Provider does not expose this metadata column.
        }
        return -1;
    }

    private static byte[] hashDocumentContent(Context context, Uri uri, File file) {
        try (InputStream input = file != null
                ? new FileInputStream(file)
                : context.getContentResolver().openInputStream(uri)) {
            if (input == null) return null;
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[16 * 1024];
            long total = 0;
            int read;
            while ((read = input.read(buffer)) != -1) {
                long remaining = MAX_HASH_BYTES - total;
                if (remaining <= 0) break;
                int take = (int) Math.min(read, remaining);
                digest.update(buffer, 0, take);
                total += take;
            }
            return digest.digest();
        } catch (Exception ignored) {
            return null;
        }
    }

    private static boolean stateChanged(State baseline, State current) {
        if (baseline == null || current == null) return false;
        if (baseline.exists != current.exists) return true;
        if (!baseline.exists) return false;
        if (baseline.lastModified >= 0 && current.lastModified >= 0
                && baseline.lastModified != current.lastModified) {
            return true;
        }
        if (baseline.size >= 0 && current.size >= 0
                && baseline.size != current.size) {
            return true;
        }
        if (baseline.contentHash != null && current.contentHash != null
                && !Arrays.equals(baseline.contentHash, current.contentHash)) {
            return true;
        }
        return false;
    }

    private static byte[] sha256(byte[] input) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(input);
        } catch (Exception e) {
            return new byte[0];
        }
    }
}
