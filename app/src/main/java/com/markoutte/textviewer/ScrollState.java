package com.markoutte.textviewer;

/** Saved scroll coordinates and the active content mode. */
final class ScrollState {
    final int mode;
    final int x;
    final int y;

    ScrollState(int mode, int x, int y) {
        this.mode = mode;
        this.x = x;
        this.y = y;
    }
}
