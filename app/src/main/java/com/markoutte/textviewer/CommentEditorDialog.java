package com.markoutte.textviewer;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.Layout;
import android.text.Selection;
import android.text.Spannable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.TextWatcher;
import android.text.method.LinkMovementMethod;
import android.text.style.BackgroundColorSpan;
import android.text.style.ClickableSpan;
import android.text.style.DynamicDrawableSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.ImageSpan;
import android.text.style.StyleSpan;
import android.view.ActionMode;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.Menu;
import android.view.MenuItem;
import android.view.MotionEvent;
import android.view.PixelCopy;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewConfiguration;
import android.view.ViewTreeObserver;
import android.view.WindowInsets;
import android.view.WindowInsetsAnimation;
import android.view.WindowInsetsController;
import android.view.VelocityTracker;
import android.view.Window;
import android.view.animation.DecelerateInterpolator;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.webkit.MimeTypeMap;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.webkit.JavascriptInterface;
import android.widget.FrameLayout;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.OverScroller;
import android.widget.PopupMenu;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Calendar;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;

/** Full comment editor dialog with text, audio and transcription controls. */
final class CommentEditorDialog {

    private final ViewerActivity activity;

    CommentEditorDialog(ViewerActivity activity) {
        this.activity = activity;
    }

    private int dp(int value) {
        return activity.dp(value);
    }

    private interface CommentAudioConsumer {
        void accept(CommentAudio audio);
    }

    private ValueAnimator animateViewHeight(final View view,
                                            final ViewGroup.LayoutParams params,
                                            int from, int to, long duration,
                                            final Runnable endAction) {
        if (view == null || params == null) return null;
        ValueAnimator animator = ValueAnimator.ofInt(from, to);
        animator.setDuration(duration);
        animator.setInterpolator(new DecelerateInterpolator());
        animator.addUpdateListener(animation -> {
            params.height = (Integer) animation.getAnimatedValue();
            view.setLayoutParams(params);
            view.requestLayout();
        });
        animator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                if (endAction != null) endAction.run();
            }
        });
        animator.start();
        return animator;
    }

    void show(final int editIndex, final int start, final int end,
                                         final String quote, final int occurrence,
                                         final String existing, final int anchorPage,
                                         final float anchorX, final float anchorY) {
        activity.cancelPendingToolbarTapToggle();
        activity.audioPlayer.stop();
        final DocumentComment editingComment =
                editIndex >= 0 && editIndex < activity.commentController.comments.size() ? activity.commentController.comments.get(editIndex) : null;
        final List<CommentAudio> originalAudios = new ArrayList<>();
        if (editingComment != null && editingComment.audios != null) {
            for (CommentAudio audio : editingComment.audios) {
                if (audio != null) {
                    originalAudios.add(new CommentAudio(audio.id, audio.commentId,
                            audio.path, audio.duration, audio.waveform, audio.createdAt));
                }
            }
        }
        final List<CommentAudio> workingAudios = new ArrayList<>();
        for (CommentAudio audio : originalAudios) {
            workingAudios.add(new CommentAudio(audio.id, audio.commentId, audio.path,
                    audio.duration, audio.waveform, audio.createdAt));
        }
        PendingCommentEditor restoreState = activity.pendingCommentEditorRestore;
        boolean useRestore = restoreState != null
                && restoreState.editIndex == editIndex
                && restoreState.start == start
                && restoreState.end == end
                && (restoreState.quote == null ? quote == null
                : restoreState.quote.equals(quote == null ? "" : quote));
        if (useRestore) {
            activity.pendingCommentEditorRestore = null;
            workingAudios.clear();
            workingAudios.addAll(restoreState.workingAudios);
        } else if (restoreState != null) {
            activity.pendingCommentEditorRestore = null;
        }
        final String initialText = useRestore ? restoreState.inputText : existing;
        final boolean restoreExpanded = useRestore && restoreState.listExpanded;
        final PendingCommentEditor editorState = new PendingCommentEditor();
        editorState.editIndex = editIndex;
        editorState.start = start;
        editorState.end = end;
        editorState.occurrence = occurrence;
        editorState.anchorPage = anchorPage;
        editorState.anchorX = anchorX;
        editorState.anchorY = anchorY;
        editorState.quote = quote;
        editorState.existing = existing;
        editorState.inputText = initialText == null ? "" : initialText;
        editorState.originalAudios = originalAudios;
        editorState.workingAudios = workingAudios;
        if (editingComment != null) {
            editorState.commentId = editingComment.id;
        } else if (useRestore && restoreState != null) {
            editorState.commentId = restoreState.commentId;
            editorState.keepSaved = restoreState.keepSaved;
        } else {
            editorState.keepSaved = true;
        }
        activity.activeCommentEditor = editorState;

        final DocumentComment[] targetComment = {editingComment};
        if (targetComment[0] == null && editorState.commentId > 0) {
            targetComment[0] = activity.findCommentById(editorState.commentId);
        }
        if (targetComment[0] == null) {
            String initialBody = initialText == null ? "" : initialText;
            String key = activity.currentCommentKey();
            DocumentComment created = CommentStore.addComment(activity, key,
                    activity.displayName, start, end, quote, initialBody, occurrence,
                    anchorPage, anchorX, anchorY);
            if (created == null) {
                created = new DocumentComment(System.nanoTime(),
                        start, end, quote, initialBody);
                created.occurrence = occurrence;
                created.anchorPage = anchorPage;
                created.anchorX = anchorX;
                created.anchorY = anchorY;
                created.createdAt = System.currentTimeMillis();
                created.updatedAt = created.createdAt;
            }
            activity.commentController.comments.add(created);
            Collections.sort(activity.commentController.comments, (left, right) ->
                    Integer.compare(left.start, right.start));
            targetComment[0] = created;
            editorState.commentId = created.id;
            activity.commentController.updateCommentAnchorContextFromText(created, start, end);
            if (created.id > 0 && !workingAudios.isEmpty()) {
                CommentStore.syncCommentAudio(activity, created.id, null, workingAudios);
            }
            created.audios = new ArrayList<>(workingAudios);
        }
        final boolean[] suppressDismissSave = {false};
        final Runnable[] hideEditorRef = new Runnable[1];

        SwipeDownDismissLayout content = new SwipeDownDismissLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(20), dp(6), dp(20), dp(16));
        content.setClipChildren(true);
        content.setClipToPadding(true);
        content.setBackgroundResource(R.drawable.dialog_background);
        content.setElevation(dp(10));
        content.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        final Dialog dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        FrameLayout handleArea = new FrameLayout(activity);
        View handleLine = new View(activity);
        handleLine.setBackgroundResource(R.drawable.comment_drag_handle);
        FrameLayout.LayoutParams handleLineParams = new FrameLayout.LayoutParams(
                dp(36), dp(4), android.view.Gravity.CENTER_HORIZONTAL
                | android.view.Gravity.CENTER_VERTICAL);
        handleArea.addView(handleLine, handleLineParams);
        content.addView(handleArea, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(28)));

        final EditText input = new EditText(activity);
        String hintQuote = quote == null ? "" : quote.replaceAll("\\s+", " ").trim();
        if (hintQuote.length() > 120) {
            hintQuote = hintQuote.substring(0, 120).trim() + "…";
        }
        if (hintQuote.isEmpty()) {
            input.setHint(R.string.comment_hint);
        } else {
            input.setHint(activity.getString(R.string.comment_hint_quote, hintQuote));
        }
        input.setSingleLine(false);
        input.setHorizontallyScrolling(false);
        input.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        input.setBackground(null);
        int inputPadding = dp(12);
        input.setPadding(inputPadding, inputPadding, inputPadding, inputPadding);
        input.setTextColor(activity.color(R.color.text_primary));
        input.setHintTextColor(activity.color(R.color.text_secondary));
        input.setGravity(android.view.Gravity.TOP | android.view.Gravity.START);
        input.setTypeface(android.graphics.Typeface.SANS_SERIF);
        input.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 17f);
        input.setBackgroundResource(R.drawable.dialog_input_background);
        final Handler textSaveHandler = new Handler(Looper.getMainLooper());
        final Runnable saveTextNow = () -> {
            DocumentComment target = targetComment[0];
            if (target == null || target.id <= 0) return;
            String body = input.getText() == null ? "" : input.getText().toString();
            if (body.equals(target.comment)) return;
            CommentStore.updateCommentText(activity, target, target.comment, body);
            activity.updateCommentOverlays();
        };
        final java.util.List<Object> commentSpans = new java.util.ArrayList<>();
        final boolean[] highlightingComment = {false};
        final Runnable applyMarkdownHighlight = () -> {
            if (highlightingComment[0] || activity.palette == null) return;
            Editable editable = input.getText();
            if (editable == null) return;
            highlightingComment[0] = true;
            try {
                for (Object span : commentSpans) {
                    editable.removeSpan(span);
                }
                commentSpans.clear();
                CharSequence highlighted = SyntaxHighlighter.highlight(
                        editable.toString(), SyntaxHighlighter.Language.MARKDOWN, activity.palette);
                if (highlighted instanceof Spanned
                        && highlighted.length() == editable.length()) {
                    Spanned source = (Spanned) highlighted;
                    for (Object span : source.getSpans(0, source.length(), Object.class)) {
                        if (span instanceof ForegroundColorSpan || span instanceof StyleSpan) {
                            editable.setSpan(span, source.getSpanStart(span),
                                    source.getSpanEnd(span), source.getSpanFlags(span));
                            commentSpans.add(span);
                        }
                    }
                }
            } catch (Exception ignored) {
                // Leave the comment as plain text if highlighting fails.
            } finally {
                highlightingComment[0] = false;
            }
        };
        input.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                if (activity.activeCommentEditor == editorState) {
                    editorState.inputText = s == null ? "" : s.toString();
                }
                applyMarkdownHighlight.run();
                textSaveHandler.removeCallbacks(saveTextNow);
                textSaveHandler.postDelayed(saveTextNow, 350L);
            }
        });
        if (initialText != null) {
            input.setText(initialText);
            input.setSelection(input.getText().length());
        }
        applyMarkdownHighlight.run();
        final int inputMinHeight = dp(96);
        input.setMinimumHeight(inputMinHeight);
        content.addView(input, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, inputMinHeight, 1f));

        final Handler audioHandler = new Handler(Looper.getMainLooper());

        // Centered floating dictaphone button with an expand/collapse chevron
        // pinned to the right edge; the recordings panel slides out below.
        FrameLayout audioHeaderRow = new FrameLayout(activity);
        int headerHeight = dp(68);
        audioHeaderRow.setClipChildren(false);
        audioHeaderRow.setClipToPadding(false);
        audioHeaderRow.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, headerHeight));

        final ImageButton recordButton = new ImageButton(activity);
        recordButton.setImageResource(R.drawable.ic_mic);
        recordButton.setContentDescription(activity.getString(R.string.comment_audio_record));
        recordButton.setBackgroundResource(R.drawable.mic_button_background);
        int micPadding = dp(16);
        recordButton.setPadding(micPadding, micPadding, micPadding, micPadding);
        recordButton.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        recordButton.setClickable(true);
        recordButton.setElevation(dp(3));
        int micSize = dp(64);
        FrameLayout.LayoutParams micParams = new FrameLayout.LayoutParams(
                micSize, micSize, android.view.Gravity.CENTER);
        audioHeaderRow.addView(recordButton, micParams);

        final boolean[] keepSaved = {editorState.keepSaved};
        final ImageButton deleteButton = new ImageButton(activity);
        deleteButton.setImageResource(R.drawable.ic_delete);
        deleteButton.setColorFilter(activity.color(R.color.danger));
        deleteButton.setContentDescription(activity.getString(R.string.delete_comment));
        android.util.TypedValue deleteRipple = new android.util.TypedValue();
        if (activity.getTheme().resolveAttribute(
                android.R.attr.selectableItemBackgroundBorderless, deleteRipple, true)
                && deleteRipple.resourceId != 0) {
            deleteButton.setBackgroundResource(deleteRipple.resourceId);
        }
        deleteButton.setPadding(dp(10), dp(10), dp(10), dp(10));
        deleteButton.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        deleteButton.setClickable(true);
        deleteButton.setOnClickListener(v -> {
            keepSaved[0] = false;
            editorState.keepSaved = false;
            if (hideEditorRef[0] != null) hideEditorRef[0].run();
        });
        FrameLayout.LayoutParams deleteParams = new FrameLayout.LayoutParams(
                dp(48), dp(48), android.view.Gravity.START
                | android.view.Gravity.CENTER_VERTICAL);
        audioHeaderRow.addView(deleteButton, deleteParams);

        final ImageButton expandButton = new ImageButton(activity);
        expandButton.setImageResource(R.drawable.ic_chevron_up);
        expandButton.setContentDescription(activity.getString(R.string.comment_audio_empty));
        expandButton.setColorFilter(activity.color(R.color.accent));
        android.util.TypedValue expandRipple = new android.util.TypedValue();
        if (activity.getTheme().resolveAttribute(
                android.R.attr.selectableItemBackgroundBorderless, expandRipple, true)
                && expandRipple.resourceId != 0) {
            expandButton.setBackgroundResource(expandRipple.resourceId);
        }
        expandButton.setPadding(dp(10), dp(10), dp(10), dp(10));
        expandButton.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        expandButton.setClickable(true);
        int expandSize = dp(44);
        FrameLayout.LayoutParams expandParams = new FrameLayout.LayoutParams(
                expandSize, expandSize,
                android.view.Gravity.END | android.view.Gravity.CENTER_VERTICAL);
        audioHeaderRow.addView(expandButton, expandParams);
        LinearLayout.LayoutParams audioHeaderParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, headerHeight);
        audioHeaderParams.topMargin = dp(16);
        content.addView(audioHeaderRow, audioHeaderParams);

        final ScrollView audioScroll = new ScrollView(activity);
        audioScroll.setVisibility(View.GONE);
        audioScroll.setVerticalScrollBarEnabled(true);
        audioScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        audioScroll.setClipChildren(true);
        audioScroll.setClipToPadding(true);
        audioScroll.setBackgroundColor(activity.color(R.color.surface));
        final LinearLayout audioList = new LinearLayout(activity);
        audioList.setOrientation(LinearLayout.VERTICAL);
        audioList.setBackgroundColor(activity.color(R.color.surface));
        audioList.setPadding(0, dp(4), 0, dp(4));
        audioScroll.addView(audioList, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        audioScroll.setOnTouchListener((v, event) -> {
            int action = event.getActionMasked();
            if (action == android.view.MotionEvent.ACTION_DOWN) {
                if (v.getParent() != null) {
                    v.getParent().requestDisallowInterceptTouchEvent(true);
                }
                AppLog.log("COMMENT_EDITOR", "audio touch down rawY="
                        + Math.round(event.getRawY()) + " scrollY="
                        + audioScroll.getScrollY() + " contentTy="
                        + Math.round(content.getTranslationY()));
            } else if (action == android.view.MotionEvent.ACTION_UP
                    || action == android.view.MotionEvent.ACTION_CANCEL) {
                AppLog.log("COMMENT_EDITOR", "audio touch "
                        + (action == android.view.MotionEvent.ACTION_UP ? "up" : "cancel")
                        + " rawY=" + Math.round(event.getRawY()) + " scrollY="
                        + audioScroll.getScrollY() + " contentTy="
                        + Math.round(content.getTranslationY()));
            }
            return false;
        });
        final LinearLayout.LayoutParams audioScrollParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0);
        content.addView(audioScroll, audioScrollParams);

        final java.util.Map<CommentAudio, AudioNoteView> audioViews =
                new java.util.IdentityHashMap<>();
        final java.util.Set<CommentAudio> transcribingAudios =
                java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        final boolean[] listExpanded = {false};
        final ValueAnimator[] listAnimator = {null};
        final int[] listCurrentHeight = {0};
        final int cardHeight = dp(42);
        final int cardGap = dp(8);
        final int maxListHeight = Math.max(dp(88),
                Math.min(dp(220), Math.round(
                        activity.getResources().getDisplayMetrics().heightPixels * 0.28f)));

        final Runnable[] refreshPlaybackRef = new Runnable[1];
        final Runnable[] playbackTickerRef = new Runnable[1];
        final Runnable[] startPlaybackTickerRef = new Runnable[1];
        final Runnable[] rebuildListRef = new Runnable[1];
        final Runnable[] updateHeaderRef = new Runnable[1];
        final Runnable[] updateListHeightRef = new Runnable[1];
        final CommentAudioConsumer[] deleteAudioRef = new CommentAudioConsumer[1];

        refreshPlaybackRef[0] = () -> {
            for (java.util.Map.Entry<CommentAudio, AudioNoteView> entry
                    : audioViews.entrySet()) {
                CommentAudio audio = entry.getKey();
                AudioNoteView view = entry.getValue();
                boolean current = activity.audioPlayer.isCurrent(audio.path);
                boolean playing = current && activity.audioPlayer.isPlaying(audio.path);
                float progress = current ? activity.audioPlayer.getProgress() : 0f;
                view.setPlaybackState(playing, progress);
            }
        };
        playbackTickerRef[0] = () -> {
            if (activity.destroyed || !dialog.isShowing()) return;
            refreshPlaybackRef[0].run();
            if (activity.audioPlayer.getPlayingPath() != null) {
                audioHandler.postDelayed(playbackTickerRef[0], 80L);
            }
        };
        startPlaybackTickerRef[0] = () -> {
            audioHandler.removeCallbacks(playbackTickerRef[0]);
            audioHandler.post(playbackTickerRef[0]);
        };

        final AudioNoteView.Listener[] noteListenerRef = new AudioNoteView.Listener[1];
        noteListenerRef[0] = new AudioNoteView.Listener() {
            @Override
            public void onTogglePlay(CommentAudio audio, AudioNoteView view) {
                if (audio == null || audio.path == null
                        || !new File(audio.path).isFile()) {
                    return;
                }
                activity.audioPlayer.toggle(audio.path, () -> refreshPlaybackRef[0].run());
                startPlaybackTickerRef[0].run();
                refreshPlaybackRef[0].run();
            }

            @Override
            public void onSeek(CommentAudio audio, float fraction, AudioNoteView view) {
                if (audio == null || audio.path == null
                        || !new File(audio.path).isFile()) {
                    return;
                }
                long duration = Math.max(0L, audio.duration);
                long position = Math.round(duration * Math.max(0f,
                        Math.min(1f, fraction)));
                activity.audioPlayer.playFrom(audio.path, position,
                        () -> refreshPlaybackRef[0].run());
                startPlaybackTickerRef[0].run();
                refreshPlaybackRef[0].run();
            }

            @Override
            public void onSwipeDelete(CommentAudio audio, AudioNoteView view) {
                if (deleteAudioRef[0] != null) deleteAudioRef[0].accept(audio);
            }

            @Override
            public void onTranscribeLongPress(final CommentAudio audio,
                                              final AudioNoteView view) {
                if (audio == null || audio.path == null) return;
                WhisperModels.showManagerDialog(activity, () -> {
                    if (activity.destroyed || !dialog.isShowing()
                            || activity.activeCommentEditor != editorState) {
                        return;
                    }
                    if (!workingAudios.contains(audio)) return;
                    AudioNoteView current = audioViews.get(audio);
                    if (noteListenerRef[0] != null) {
                        noteListenerRef[0].onTranscribe(audio,
                                current != null ? current : view);
                    }
                });
            }

            @Override
            public void onTranscribe(final CommentAudio audio, final AudioNoteView view) {
                if (audio == null || audio.path == null
                        || !new File(audio.path).isFile()) {
                    return;
                }
                if (!WhisperModels.hasSeenFirstUse(activity)) {
                    WhisperModels.promptFirstUse(activity, () -> {
                        if (activity.destroyed || !dialog.isShowing()
                                || activity.activeCommentEditor != editorState) {
                            return;
                        }
                        if (!workingAudios.contains(audio)) return;
                        AudioNoteView current = audioViews.get(audio);
                        if (noteListenerRef[0] != null) {
                            noteListenerRef[0].onTranscribe(audio,
                                    current != null ? current : view);
                        }
                    });
                    return;
                }
                if (view == null || !transcribingAudios.add(audio)) return;
                view.setTranscribing(true);
                PillNotifications.makeText(activity,
                        R.string.comment_audio_transcribing,
                        PillNotifications.LENGTH_SHORT).show();
                LocalWhisper.transcribeAsync(activity, audio.path,
                        new LocalWhisper.Callback() {
                            @Override
                            public void onResult(String text) {
                                if (activity.destroyed) return;
                                transcribingAudios.remove(audio);
                                AudioNoteView currentView = audioViews.get(audio);
                                if (currentView != null) currentView.setTranscribing(false);
                                if (!workingAudios.contains(audio)) return;
                                if (!dialog.isShowing()
                                        || activity.activeCommentEditor != editorState) {
                                    return;
                                }
                                String transcript = text == null ? "" : text.trim();
                                if (transcript.isEmpty()) {
                                    PillNotifications.makeText(activity,
                                            R.string.comment_audio_transcribe_empty,
                                            PillNotifications.LENGTH_SHORT).show();
                                    return;
                                }
                                Editable editable = input.getText();
                                if (editable.length() > 0
                                        && !Character.isWhitespace(
                                        editable.charAt(editable.length() - 1))) {
                                    editable.append('\n');
                                }
                                editable.append(transcript);
                                input.setSelection(editable.length());
                            }

                            @Override
                            public void onError(String message) {
                                if (activity.destroyed) return;
                                transcribingAudios.remove(audio);
                                AudioNoteView currentView = audioViews.get(audio);
                                if (currentView != null) currentView.setTranscribing(false);
                                if (!workingAudios.contains(audio)) return;
                                String error = activity.getString(
                                        R.string.comment_audio_transcribe_failed);
                                if (message != null && !message.trim().isEmpty()) {
                                    error += ": " + message;
                                }
                                PillNotifications.makeText(activity, error,
                                        PillNotifications.LENGTH_LONG).show();
                            }
                        });
            }
        };

        updateHeaderRef[0] = () -> {
            expandButton.setImageResource(listExpanded[0]
                    ? R.drawable.ic_chevron_down : R.drawable.ic_chevron_up);
        };
        final Runnable syncAudios = () -> {
            DocumentComment target = targetComment[0];
            if (target == null || target.id <= 0) return;
            CommentStore.syncCommentAudio(activity, target.id, null, workingAudios);
            target.audios = new ArrayList<>(workingAudios);
            activity.updateCommentOverlays();
        };
        rebuildListRef[0] = () -> {
            audioViews.clear();
            audioList.removeAllViews();
            if (workingAudios.isEmpty()) {
                TextView empty = new TextView(activity);
                empty.setText(R.string.comment_audio_empty);
                empty.setTextColor(activity.color(R.color.text_secondary));
                empty.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 14f);
                empty.setGravity(android.view.Gravity.CENTER);
                empty.setPadding(0, dp(12), 0, dp(12));
                audioList.addView(empty, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT));
            } else {
                for (CommentAudio audio : workingAudios) {
                    final AudioNoteView noteView = new AudioNoteView(activity, audio, noteListenerRef[0]);
                    noteView.setTranscribing(transcribingAudios.contains(audio));
                    LinearLayout.LayoutParams cardParams = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, cardHeight);
                    cardParams.bottomMargin = cardGap;
                    audioList.addView(noteView, cardParams);
                    audioViews.put(audio, noteView);
                    if (audio.waveform == null || audio.waveform.trim().isEmpty()) {
                        final CommentAudio targetAudio = audio;
                        AudioWaveform.resolveAsync(new File(audio.path), waveform -> {
                            if (waveform == null || waveform.isEmpty()) return;
                            targetAudio.waveform = waveform;
                            if (noteView.getParent() != null) noteView.setWaveform(waveform);
                        });
                    }
                }
            }
            refreshPlaybackRef[0].run();
        };
        updateListHeightRef[0] = () -> {
            if (!listExpanded[0]) return;
            int preferred = workingAudios.isEmpty() ? dp(56)
                    : Math.min(maxListHeight,
                    workingAudios.size() * (cardHeight + cardGap) + dp(8));
            int limit = activity.commentAudioListLimit(content, handleArea, audioHeaderRow,
                    audioHeaderParams.topMargin, inputMinHeight, maxListHeight);
            int desired = Math.min(preferred, limit);
            AppLog.log("COMMENT_EDITOR", "list height update items="
                    + workingAudios.size() + " desired=" + desired
                    + " preferred=" + preferred + " limit=" + limit
                    + " current=" + audioScrollParams.height
                    + " input=" + input.getWidth() + "x" + input.getHeight()
                    + " content=" + content.getWidth() + "x" + content.getHeight());
            if (listAnimator[0] != null) listAnimator[0].cancel();
            listAnimator[0] = animateViewHeight(audioScroll, audioScrollParams,
                    audioScrollParams.height, desired, 200L, null);
        };
        deleteAudioRef[0] = audio -> {
            if (audio == null) return;
            transcribingAudios.remove(audio);
            if (activity.audioPlayer.isCurrent(audio.path)) activity.audioPlayer.stop();
            if (audio.id <= 0) {
                CommentStore.deleteAudioFile(activity, audio.path);
            }
            workingAudios.remove(audio);
            audioViews.remove(audio);
            syncAudios.run();
            updateHeaderRef[0].run();
            if (listExpanded[0]) {
                rebuildListRef[0].run();
                updateListHeightRef[0].run();
            }
        };

        expandButton.setOnClickListener(v -> {
            AppLog.log("COMMENT_EDITOR", "expand click expanded=" + !listExpanded[0]
                    + " items=" + workingAudios.size()
                    + " input=" + input.getWidth() + "x" + input.getHeight()
                    + " content=" + content.getWidth() + "x" + content.getHeight()
                    + " maxList=" + maxListHeight + " ime=" + activity.imeBottomInset);
            if (listExpanded[0]) {
                listExpanded[0] = false;
                editorState.listExpanded = false;
                updateHeaderRef[0].run();
                if (listAnimator[0] != null) listAnimator[0].cancel();
                listAnimator[0] = animateViewHeight(audioScroll, audioScrollParams,
                        audioScrollParams.height, 0, 200L,
                        () -> {
                            if (!listExpanded[0]) audioScroll.setVisibility(View.GONE);
                        });
            } else {
                listExpanded[0] = true;
                editorState.listExpanded = true;
                updateHeaderRef[0].run();
                rebuildListRef[0].run();
                int preferred = workingAudios.isEmpty() ? dp(56)
                        : Math.min(maxListHeight,
                        workingAudios.size() * (cardHeight + cardGap) + dp(8));
                int limit = activity.commentAudioListLimit(content, handleArea, audioHeaderRow,
                        audioHeaderParams.topMargin, inputMinHeight, maxListHeight);
                int desired = Math.min(preferred, limit);
                AppLog.log("COMMENT_EDITOR", "expand desired=" + desired
                        + " preferred=" + preferred + " limit=" + limit
                        + " content=" + content.getHeight()
                        + " handle=" + handleArea.getHeight()
                        + " header=" + audioHeaderRow.getHeight()
                        + " headerMargin=" + audioHeaderParams.topMargin
                        + " inputMin=" + inputMinHeight);
                audioScrollParams.height = 0;
                audioScroll.setVisibility(View.VISIBLE);
                audioScroll.setLayoutParams(audioScrollParams);
                audioScroll.requestLayout();
                if (listAnimator[0] != null) listAnimator[0].cancel();
                listAnimator[0] = animateViewHeight(audioScroll, audioScrollParams,
                        0, desired, 200L, null);
            }
        });

        final List<Integer> recordingSamples = new ArrayList<>();
        final boolean[] recordDragging = {false};
        final float[] recordDownRawX = {0f};
        final float[] recordDownRawY = {0f};
        final float[] recordScaleTarget = {1.2f};
        final AudioPulseDrawable[] recordPulse = {null};
        final ValueAnimator[] recordScaleAnimator = {null};
        final Runnable[] samplerRef = new Runnable[1];
        samplerRef[0] = () -> {
            if (activity.audioRecorder != null && activity.audioRecorder.isRecording()) {
                int amplitude = activity.audioRecorder.getMaxAmplitude();
                recordingSamples.add(amplitude);
                if (recordDragging[0] && recordPulse[0] != null) {
                    float normalized = Math.max(0f, Math.min(1f, amplitude / 32767f));
                    float level = (float) Math.sqrt(normalized);
                    float target = 1.2f + 0.8f * level;
                    target = Math.max(1.2f, Math.min(2f, target));
                    if (Math.abs(target - recordScaleTarget[0]) >= 0.02f) {
                        recordScaleTarget[0] = target;
                        if (recordScaleAnimator[0] != null) {
                            recordScaleAnimator[0].cancel();
                            recordScaleAnimator[0] = null;
                        }
                        float from = recordPulse[0].getScale();
                        ValueAnimator animator = ValueAnimator.ofFloat(from, target);
                        animator.setDuration(150L);
                        animator.setInterpolator(
                                new android.view.animation.DecelerateInterpolator());
                        animator.addUpdateListener(animation -> {
                            if (recordPulse[0] != null) {
                                recordPulse[0].setScale((Float) animation.getAnimatedValue());
                            }
                        });
                        recordScaleAnimator[0] = animator;
                        animator.start();
                    }
                }
                audioHandler.postDelayed(samplerRef[0], 70L);
            }
        };

        final Runnable startRecording = () -> {
            if (activity.destroyed || !dialog.isShowing()) return;
            if (activity.audioRecorder != null && activity.audioRecorder.isRecording()) return;
            activity.audioPlayer.stop();
            refreshPlaybackRef[0].run();
            try {
                File file = CommentStore.newAudioFile(activity);
                CommentAudioRecorder recorder = new CommentAudioRecorder();
                if (recorder.start(file)) {
                    activity.audioRecorder = recorder;
                    recordingSamples.clear();
                    audioHandler.postDelayed(samplerRef[0], 70L);
                    AppLog.log("COMMENT_EDITOR", "record start items="
                            + workingAudios.size() + " expanded=" + listExpanded[0]
                            + " input=" + input.getWidth() + "x" + input.getHeight()
                            + " content=" + content.getWidth() + "x" + content.getHeight()
                            + " ime=" + activity.imeBottomInset);
                } else {
                    PillNotifications.makeText(activity,
                            R.string.comment_audio_recording_failed,
                            PillNotifications.LENGTH_SHORT).show();
                }
            } catch (Exception e) {
                PillNotifications.makeText(activity,
                        R.string.comment_audio_recording_failed,
                        PillNotifications.LENGTH_SHORT).show();
            }
        };

        final Runnable stopRecordingAndAppend = () -> {
            if (activity.audioRecorder == null || !activity.audioRecorder.isRecording()) return;
            audioHandler.removeCallbacks(samplerRef[0]);
            File recordedFile = activity.audioRecorder.getOutputFile();
            long duration = activity.audioRecorder.stop();
            activity.audioRecorder = null;
            recordButton.setAlpha(1f);
            if (duration >= 0 && recordedFile != null && recordedFile.isFile()) {
                String waveform = AudioWaveform.fromSamples(recordingSamples);
                CommentAudio audio = new CommentAudio(0, 0,
                        recordedFile.getAbsolutePath(), duration, waveform,
                        System.currentTimeMillis());
                workingAudios.add(audio);
                syncAudios.run();
                updateHeaderRef[0].run();
                AppLog.log("COMMENT_EDITOR", "record stop items="
                        + workingAudios.size() + " expanded=" + listExpanded[0]
                        + " input=" + input.getWidth() + "x" + input.getHeight()
                        + " content=" + content.getWidth() + "x" + content.getHeight()
                        + " ime=" + activity.imeBottomInset);
                if (listExpanded[0]) {
                    rebuildListRef[0].run();
                    updateListHeightRef[0].run();
                } else {
                    expandButton.performClick();
                }
            } else {
                PillNotifications.makeText(activity,
                        R.string.comment_audio_recording_failed,
                        PillNotifications.LENGTH_SHORT).show();
            }
        };

        recordButton.setOnTouchListener((v, event) -> {
            int action = event.getActionMasked();
            if (action == android.view.MotionEvent.ACTION_DOWN) {
                v.setPressed(true);
                activity.vibrateAudioButton();
                if (v.getParent() != null) {
                    v.getParent().requestDisallowInterceptTouchEvent(true);
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M
                        && activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                        != PackageManager.PERMISSION_GRANTED) {
                    activity.requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO},
                            ViewerActivity.REQUEST_RECORD_AUDIO);
                    return true;
                }
                startRecording.run();
                if (activity.audioRecorder != null && activity.audioRecorder.isRecording()) {
                    recordDragging[0] = true;
                    recordDownRawX[0] = event.getRawX();
                    recordDownRawY[0] = event.getRawY();
                    if (recordScaleAnimator[0] != null) {
                        recordScaleAnimator[0].cancel();
                        recordScaleAnimator[0] = null;
                    }
                    AudioPulseDrawable pulse = new AudioPulseDrawable(activity.color(R.color.danger));
                    pulse.setScale(1.2f);
                    recordPulse[0] = pulse;
                    recordScaleTarget[0] = 1.2f;
                    recordButton.setBackground(pulse);
                    recordButton.setColorFilter(Color.WHITE);
                    recordButton.setAlpha(1f);
                    recordButton.setElevation(dp(12));
                    recordButton.setTranslationX(0f);
                    recordButton.setTranslationY(0f);
                    recordButton.setScaleX(1f);
                    recordButton.setScaleY(1f);
                }
                return true;
            }
            if (action == android.view.MotionEvent.ACTION_MOVE) {
                if (recordDragging[0]) {
                    v.setTranslationX(event.getRawX() - recordDownRawX[0]);
                    v.setTranslationY(event.getRawY() - recordDownRawY[0]);
                }
                return true;
            }
            if (action == android.view.MotionEvent.ACTION_UP
                    || action == android.view.MotionEvent.ACTION_CANCEL) {
                v.setPressed(false);
                activity.vibrateAudioButton();
                if (v.getParent() != null) {
                    v.getParent().requestDisallowInterceptTouchEvent(false);
                }
                stopRecordingAndAppend.run();
                if (recordScaleAnimator[0] != null) {
                    recordScaleAnimator[0].cancel();
                    recordScaleAnimator[0] = null;
                }
                recordPulse[0] = null;
                recordScaleTarget[0] = 1.2f;
                recordDragging[0] = false;
                recordButton.setTranslationX(0f);
                recordButton.setTranslationY(0f);
                recordButton.setScaleX(1f);
                recordButton.setScaleY(1f);
                recordButton.setElevation(dp(3));
                recordButton.setBackgroundResource(R.drawable.mic_button_background);
                recordButton.clearColorFilter();
                recordButton.setAlpha(1f);
                return true;
            }
            return true;
        });
        updateHeaderRef[0].run();

        final Runnable logAudioOverlap = () -> {
            int[] scrollLoc = new int[2];
            int[] headerLoc = new int[2];
            audioScroll.getLocationOnScreen(scrollLoc);
            audioHeaderRow.getLocationOnScreen(headerLoc);
            int sw = audioScroll.getWidth();
            int sh = audioScroll.getHeight();
            int hw = audioHeaderRow.getWidth();
            int hh = audioHeaderRow.getHeight();
            android.graphics.Rect scrollRect = new android.graphics.Rect(
                    scrollLoc[0], scrollLoc[1], scrollLoc[0] + sw, scrollLoc[1] + sh);
            android.graphics.Rect headerRect = new android.graphics.Rect(
                    headerLoc[0], headerLoc[1], headerLoc[0] + hw, headerLoc[1] + hh);
            boolean overlap = android.graphics.Rect.intersects(scrollRect, headerRect);
            int overlapHeight = Math.max(0,
                    Math.min(scrollRect.bottom, headerRect.bottom)
                            - Math.max(scrollRect.top, headerRect.top));
            int scrollRange = Math.max(0, audioList.getHeight() - sh);
            AppLog.log("COMMENT_EDITOR", "audio overlap scrollY="
                    + audioScroll.getScrollY() + " range=" + scrollRange
                    + " scroll=" + scrollLoc[0] + "," + scrollLoc[1]
                    + " " + sw + "x" + sh
                    + " header=" + headerLoc[0] + "," + headerLoc[1]
                    + " " + hw + "x" + hh
                    + " overlap=" + overlap + " overlapH=" + overlapHeight
                    + " vis=" + audioScroll.getVisibility()
                    + " expanded=" + listExpanded[0]
                    + " contentY=" + Math.round(content.getY()) + " contentTy="
                    + Math.round(content.getTranslationY())
                    + " contentH=" + content.getHeight()
                    + " inputH=" + input.getHeight()
                    + " ime=" + activity.imeBottomInset);
        };

        final Runnable logEditorMetrics = () -> {
            View decor = dialog.getWindow() == null ? null
                    : dialog.getWindow().getDecorView();
            AppLog.log("COMMENT_EDITOR", "metrics showing=" + dialog.isShowing()
                    + " content=" + content.getWidth() + "x" + content.getHeight()
                    + " input=" + input.getWidth() + "x" + input.getHeight()
                    + " inputMeasured=" + input.getMeasuredWidth() + "x"
                    + input.getMeasuredHeight() + " inputMin=" + inputMinHeight
                    + " header=" + audioHeaderRow.getWidth() + "x"
                    + audioHeaderRow.getHeight()
                    + " audioScroll=" + audioScroll.getWidth() + "x"
                    + audioScroll.getHeight() + " vis=" + audioScroll.getVisibility()
                    + " expanded=" + listExpanded[0]
                    + " items=" + workingAudios.size()
                    + " scrollParams=" + audioScrollParams.width + "x"
                    + audioScrollParams.height
                    + " list=" + audioList.getWidth() + "x" + audioList.getHeight()
                    + " decor=" + (decor == null ? "null"
                    : decor.getWidth() + "x" + decor.getHeight())
                    + " ime=" + activity.imeBottomInset);
        };
        content.addOnLayoutChangeListener((v, left, top, right, bottom,
                                           oldLeft, oldTop, oldRight, oldBottom) -> {
            int newHeight = bottom - top;
            int oldHeight = oldBottom - oldTop;
            AppLog.log("COMMENT_EDITOR", "content layout "
                    + (right - left) + "x" + newHeight
                    + " old=" + (oldRight - oldLeft) + "x"
                    + oldHeight + " ime=" + activity.imeBottomInset);
            if (newHeight != oldHeight && listExpanded[0]
                    && audioScroll.getVisibility() == View.VISIBLE) {
                int limit = activity.commentAudioListLimit(content, handleArea, audioHeaderRow,
                        audioHeaderParams.topMargin, inputMinHeight, maxListHeight);
                if (audioScrollParams.height > limit) {
                    if (listAnimator[0] != null) {
                        listAnimator[0].cancel();
                        listAnimator[0] = null;
                    }
                    audioScrollParams.height = limit;
                    audioScroll.setLayoutParams(audioScrollParams);
                }
                input.post(updateListHeightRef[0]);
            }
        });
        input.addOnLayoutChangeListener((v, left, top, right, bottom,
                                         oldLeft, oldTop, oldRight, oldBottom) -> {
            AppLog.log("COMMENT_EDITOR", "input layout "
                    + (right - left) + "x" + (bottom - top)
                    + " old=" + (oldRight - oldLeft) + "x"
                    + (oldBottom - oldTop) + " measured="
                    + input.getMeasuredWidth() + "x" + input.getMeasuredHeight()
                    + " content=" + content.getHeight() + " ime=" + activity.imeBottomInset);
        });
        audioScroll.addOnLayoutChangeListener((v, left, top, right, bottom,
                                               oldLeft, oldTop, oldRight, oldBottom) -> {
            AppLog.log("COMMENT_EDITOR", "audio layout "
                    + (right - left) + "x" + (bottom - top)
                    + " old=" + (oldRight - oldLeft) + "x"
                    + (oldBottom - oldTop) + " vis=" + audioScroll.getVisibility()
                    + " expanded=" + listExpanded[0]
                    + " input=" + input.getHeight()
                    + " content=" + content.getHeight()
                    + " list=" + audioList.getWidth() + "x" + audioList.getHeight()
                    + " ime=" + activity.imeBottomInset);
            logAudioOverlap.run();
        });
        audioHeaderRow.addOnLayoutChangeListener((v, left, top, right, bottom,
                                                 oldLeft, oldTop, oldRight, oldBottom) -> {
            AppLog.log("COMMENT_EDITOR", "header layout "
                    + (right - left) + "x" + (bottom - top)
                    + " old=" + (oldRight - oldLeft) + "x"
                    + (oldBottom - oldTop) + " alpha="
                    + String.format(java.util.Locale.US, "%.2f", audioHeaderRow.getAlpha())
                    + " contentTy=" + Math.round(content.getTranslationY()));
            logAudioOverlap.run();
        });
        audioScroll.setOnScrollChangeListener((v, scrollX, scrollY,
                                               oldScrollX, oldScrollY) -> {
            AppLog.log("COMMENT_EDITOR", "audio scroll y=" + oldScrollY
                    + "->" + scrollY + " range="
                    + Math.max(0, audioList.getHeight() - audioScroll.getHeight())
                    + " input=" + input.getHeight() + " content="
                    + content.getHeight() + " ime=" + activity.imeBottomInset);
            logAudioOverlap.run();
        });

        dialog.setOnDismissListener(d -> {
            textSaveHandler.removeCallbacks(saveTextNow);
            if (!suppressDismissSave[0] && targetComment[0] != null
                    && !activity.isChangingConfigurations()) {
                saveTextNow.run();
            }
            audioHandler.removeCallbacksAndMessages(null);
            if (recordScaleAnimator[0] != null) {
                recordScaleAnimator[0].cancel();
                recordScaleAnimator[0] = null;
            }
            if (activity.audioRecorder != null) {
                activity.audioRecorder.cancel();
                activity.audioRecorder = null;
            }
            activity.audioPlayer.stop();
            if (listAnimator[0] != null) listAnimator[0].cancel();
            if (activity.activeCommentEditor == editorState) activity.activeCommentEditor = null;
            if (!activity.isChangingConfigurations()) {
                for (CommentAudio audio : workingAudios) {
                    if (audio != null && audio.id <= 0) {
                        CommentStore.deleteAudioFile(activity, audio.path);
                    }
                }
                activity.updateCommentOverlays();
            }
        });
        hideEditorRef[0] = () -> {
            textSaveHandler.removeCallbacks(saveTextNow);
            activity.audioPlayer.stop();
            if (!keepSaved[0]) {
                suppressDismissSave[0] = true;
                DocumentComment target = targetComment[0];
                targetComment[0] = null;
                if (target != null) {
                    int index = activity.commentController.comments.indexOf(target);
                    if (index >= 0) activity.deleteCommentAt(index);
                }
            } else if (targetComment[0] != null) {
                saveTextNow.run();
            }
            dialog.dismiss();
        };
        content.setOnDismissListener(() -> {
            if (hideEditorRef[0] != null) hideEditorRef[0].run();
        });
        dialog.setCanceledOnTouchOutside(false);
        dialog.setOnKeyListener((d, keyCode, event) -> {
            if (keyCode == KeyEvent.KEYCODE_BACK && event != null
                    && event.getAction() == KeyEvent.ACTION_UP) {
                if (hideEditorRef[0] != null) hideEditorRef[0].run();
                return true;
            }
            return false;
        });

        FrameLayout dialogRoot = new FrameLayout(activity);
        dialogRoot.setClipChildren(false);
        dialogRoot.setClipToPadding(false);
        int margin = dp(16);
        dialogRoot.setPadding(margin, margin, margin, margin);
        dialogRoot.addView(content, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        content.setAlpha(1f);
        content.setTranslationY(activity.getResources().getDisplayMetrics().heightPixels);
        dialog.setContentView(dialogRoot, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        dialog.show();
        ButtonHints.install(dialog);
        CommentDialogSupport.prepareAppear(activity, () -> activity.destroyed, dialog, dialogRoot, content);
        logEditorMetrics.run();
        logAudioOverlap.run();
        content.post(logEditorMetrics);
        input.postDelayed(logEditorMetrics, 250L);
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(
                    Color.TRANSPARENT));
            window.addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            window.setDimAmount(0.3f);
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT);
            window.setGravity(Gravity.CENTER);
            window.setSoftInputMode(
                    android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                            | android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        }
        input.requestFocus();
        input.post(() -> {
            if (activity.destroyed || !dialog.isShowing()) return;
            InputMethodManager imm = (InputMethodManager) activity.getSystemService(
                    Context.INPUT_METHOD_SERVICE);
            if (imm != null) {
                imm.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT);
            }
        });
        updateHeaderRef[0].run();
        if (restoreExpanded) {
            expandButton.post(() -> {
                if (!activity.destroyed && dialog.isShowing()) expandButton.performClick();
            });
        }
    }

}
