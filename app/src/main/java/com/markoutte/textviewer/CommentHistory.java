package com.markoutte.textviewer;

/** One historical change of a comment or its anchor position. */
final class CommentHistory {
    long id;
    long commentId;
    long changedAt;
    String action;
    String oldText;
    String newText;
    int oldStart;
    int oldEnd;
    int newStart;
    int newEnd;
}
