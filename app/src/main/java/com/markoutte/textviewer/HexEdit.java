package com.markoutte.textviewer;

/** Undo/redo record for a single byte edit in the hex editor. */
final class HexEdit {
    final int offset;
    final int oldValue;
    final int newValue;

    HexEdit(int offset, int oldValue, int newValue) {
        this.offset = offset;
        this.oldValue = oldValue;
        this.newValue = newValue;
    }
}
