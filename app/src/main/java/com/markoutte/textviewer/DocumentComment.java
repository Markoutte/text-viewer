package com.markoutte.textviewer;

/** A comment anchored to a text range inside a document. */
final class DocumentComment {
    long id;
    int start;
    int end;
    String quote;
    String comment;
    int occurrence;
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
