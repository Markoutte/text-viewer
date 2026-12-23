package com.markoutte.textviewer;

import java.util.ArrayList;
import java.util.List;

/** Draft state of an open comment editor, saved across configuration changes. */
final class PendingCommentEditor {
    int editIndex;
    int start;
    int end;
    int occurrence;
    int anchorPage;
    float anchorX;
    float anchorY;
    String quote;
    String existing;
    String inputText;
    long commentId;
    boolean keepSaved = true;
    boolean listExpanded;
    List<CommentAudio> originalAudios = new ArrayList<>();
    List<CommentAudio> workingAudios = new ArrayList<>();
}
