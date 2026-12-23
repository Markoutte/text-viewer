package com.markoutte.textviewer;

/** Reading position captured before a document reload or mode switch. */
final class ReloadPosition {
    final ScrollState fallback;
    final String textSnippet;
    final int oldTextOffset;
    final int oldTextLength;
    final int lineDelta;
    final String webAnchorJson;

    ReloadPosition(ScrollState fallback, String textSnippet, int oldTextOffset,
                   int oldTextLength, int lineDelta, String webAnchorJson) {
        this.fallback = fallback;
        this.textSnippet = textSnippet;
        this.oldTextOffset = oldTextOffset;
        this.oldTextLength = oldTextLength;
        this.lineDelta = lineDelta;
        this.webAnchorJson = webAnchorJson;
    }

    ReloadPosition withWebAnchor(String anchorJson) {
        return new ReloadPosition(fallback, textSnippet, oldTextOffset,
                oldTextLength, lineDelta, anchorJson);
    }
}
