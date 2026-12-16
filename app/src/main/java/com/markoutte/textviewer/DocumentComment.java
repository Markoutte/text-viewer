package com.markoutte.textviewer;

/** A comment anchored to a text range inside a document. */
final class DocumentComment {
    long id;
    int start;
    int end;
    String quote;
    String comment;
    int occurrence;
    String anchorBefore;
    String anchorAfter;
    float anchorRatio;
    int anchorPage;
    float anchorX;
    float anchorY;
    java.util.List<CommentAudio> audios = new java.util.ArrayList<>();
    long createdAt;
    long updatedAt;
    boolean active = true;

    DocumentComment(long id, int start, int end, String quote, String comment) {
        this.id = id;
        this.start = start;
        this.end = end;
        this.quote = quote;
        this.comment = comment;
    }
}
