package com.markoutte.textviewer;

import android.net.Uri;

import java.io.File;

/** Saved navigation state for the in-document back history. */
final class HistoryEntry {
    final Uri uri;
    final File openedLocalFile;
    final File resolvedDocumentFile;
    final String displayName;
    final File relatedDirHint;
    final int scrollX;
    final int scrollY;
    final int mode;

    HistoryEntry(Uri uri, File openedLocalFile, File resolvedDocumentFile,
                 String displayName, File relatedDirHint,
                 int scrollX, int scrollY, int mode) {
        this.uri = uri;
        this.openedLocalFile = openedLocalFile;
        this.resolvedDocumentFile = resolvedDocumentFile;
        this.displayName = displayName;
        this.relatedDirHint = relatedDirHint;
        this.scrollX = scrollX;
        this.scrollY = scrollY;
        this.mode = mode;
    }
}
