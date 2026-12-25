package com.markoutte.textviewer;

import android.view.View;

import java.util.List;

/** Host contract for {@link CommentEditorDialog} shared by documents and RSS entries. */
interface CommentEditorHost {
    int hostDp(int value);

    int hostColor(int res);

    boolean hostDestroyed();

    int hostImeBottomInset();

    void hostCancelPendingToolbarTapToggle();

    CommentAudioPlayer hostAudioPlayer();

    CommentAudioRecorder hostAudioRecorder();

    void hostSetAudioRecorder(CommentAudioRecorder recorder);

    SyntaxHighlighter.Palette hostPalette();

    List<DocumentComment> hostComments();

    DocumentComment hostFindCommentById(long id);

    PendingCommentEditor hostPendingCommentEditorRestore();

    void hostSetPendingCommentEditorRestore(PendingCommentEditor state);

    PendingCommentEditor hostActiveCommentEditor();

    void hostSetActiveCommentEditor(PendingCommentEditor state);

    String hostCommentKey();

    String hostCommentDisplayName();

    void hostUpdateCommentOverlays();

    void hostDeleteCommentAt(int index);

    int hostCommentAudioListLimit(View content, View handle, View header,
                                  int headerTopMargin, int inputMinHeight,
                                  int preferredMax);

    void hostVibrateAudioButton();

    void hostUpdateAnchorContext(DocumentComment comment, int start, int end);

    int hostRecordAudioPermissionCode();
}
