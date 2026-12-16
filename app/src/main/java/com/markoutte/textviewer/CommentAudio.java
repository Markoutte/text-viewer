package com.markoutte.textviewer;

/** One voice recording attached to a comment. */
final class CommentAudio {
    long id;
    long commentId;
    String path;
    long duration;
    String waveform;
    long createdAt;

    CommentAudio(long id, long commentId, String path, long duration,
                 String waveform, long createdAt) {
        this.id = id;
        this.commentId = commentId;
        this.path = path;
        this.duration = duration;
        this.waveform = waveform;
        this.createdAt = createdAt;
    }
}
