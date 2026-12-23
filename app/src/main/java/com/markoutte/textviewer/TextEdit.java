package com.markoutte.textviewer;

/** Undo/redo record for a text editor replacement. */
final class TextEdit {
    final int start;
    final String before;
    final String after;
    final int selectionBeforeStart;
    final int selectionBeforeEnd;
    final int selectionAfterStart;
    final int selectionAfterEnd;

    TextEdit(int start, String before, String after,
             int selectionBeforeStart, int selectionBeforeEnd,
             int selectionAfterStart, int selectionAfterEnd) {
        this.start = start;
        this.before = before;
        this.after = after;
        this.selectionBeforeStart = selectionBeforeStart;
        this.selectionBeforeEnd = selectionBeforeEnd;
        this.selectionAfterStart = selectionAfterStart;
        this.selectionAfterEnd = selectionAfterEnd;
    }
}
