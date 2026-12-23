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

/** Comment list, preview synchronization, selection actions and audio/details UI. */
final class CommentController {

    private final ViewerActivity activity;
    final List<DocumentComment> comments = new ArrayList<>();
    boolean previewCommentsReady;
    boolean previewCommentsScriptReady;
    String previewCommentsScript;
    long pendingCommentId = -1;

    CommentController(ViewerActivity activity) {
        this.activity = activity;
    }

    void persistComments() {
        if (activity.loaded == null || (activity.loaded.isBinary() && activity.kind != Kind.COMIC)
                || activity.kind == Kind.IMAGE) return;
        String key = activity.currentCommentKey();
        if (key == null) return;
        CommentStore.syncAnchors(activity, key, activity.displayName, comments);
    }

    void updateCommentOverlays() {
        if (activity.whitespaceLayout != null) activity.whitespaceLayout.setComments(comments);
        if (activity.editorLayout != null) activity.editorLayout.setComments(comments);
        if (activity.webView != null) {
            activity.webView.setSelectionEditEnabled(canCommentInPreview() && !comments.isEmpty());
        }
        if (previewCommentsReady) refreshPreviewComments();
    }

    boolean canCommentInPreview() {
        if (activity.loaded == null || activity.loading || !activity.isPreviewActive()
                || activity.imagePreviewController.isShowing()) {
            return false;
        }
        if (activity.kind == Kind.PDF || activity.kind == Kind.COMIC || activity.kind == Kind.IMAGE) return true;
        return !activity.loaded.isBinary()
                && (activity.kind == Kind.MARKDOWN || activity.kind == Kind.HTML || activity.kind == Kind.FB2
                || activity.kind == Kind.EPUB || activity.kind == Kind.DOCX || activity.kind == Kind.RTF);
    }

    String loadPreviewCommentsScript() {
        if (previewCommentsScript != null) return previewCommentsScript;
        try (InputStream input = activity.getAssets().open("preview_comments.js")) {
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int read;
            while ((read = input.read(buffer)) != -1) {
                output.write(buffer, 0, read);
            }
            previewCommentsScript = new String(output.toByteArray(), StandardCharsets.UTF_8);
        } catch (IOException ignored) {
            previewCommentsScript = "";
        }
        return previewCommentsScript;
    }

    void putCommentAudioJson(JSONObject item, DocumentComment comment)
            throws Exception {
        JSONArray audios = new JSONArray();
        long totalDuration = 0L;
        if (comment.audios != null) {
            for (CommentAudio audio : comment.audios) {
                if (audio == null || audio.path == null || audio.path.trim().isEmpty()
                        || !new File(audio.path).isFile()) {
                    continue;
                }
                JSONObject entry = new JSONObject();
                entry.put("id", audio.id);
                entry.put("duration", audio.duration);
                entry.put("durationLabel", CommentStore.formatAudioDuration(audio.duration));
                entry.put("waveform", audio.waveform == null ? "" : audio.waveform);
                audios.put(entry);
                totalDuration += Math.max(0L, audio.duration);
            }
        }
        item.put("hasAudio", audios.length() > 0);
        item.put("audios", audios);
        item.put("audioCount", audios.length());
        item.put("audioDuration", totalDuration);
        item.put("audioDurationLabel",
                CommentStore.formatAudioDuration(totalDuration));
        item.put("audioVoiceLabel", activity.getString(R.string.comment_audio_voice_note));
        item.put("audioPlayLabel", activity.getString(R.string.comment_audio_play));
        item.put("audioStopLabel", activity.getString(R.string.comment_audio_stop_playback));
    }

    String buildPreviewCommentsJson() {
        JSONArray array = new JSONArray();
        for (DocumentComment comment : comments) {
            if (comment == null || comment.anchorPage > 0
                    || comment.quote == null || comment.quote.isEmpty()) {
                continue;
            }
            try {
                JSONObject item = new JSONObject();
                item.put("id", comment.id);
                item.put("quote", comment.quote);
                item.put("comment", comment.comment);
                item.put("occurrence", comment.occurrence);
                item.put("anchorBefore", comment.anchorBefore == null ? "" : comment.anchorBefore);
                item.put("anchorAfter", comment.anchorAfter == null ? "" : comment.anchorAfter);
                item.put("anchorRatio", comment.anchorRatio);
                item.put("date", CommentStore.formatTimestamp(activity,
                        comment.createdAt > 0 ? comment.createdAt : comment.updatedAt));
                item.put("bookmark", activity.getString(R.string.comment_bookmark));
                item.put("editLabel", activity.getString(R.string.edit));
                putCommentAudioJson(item, comment);
                array.put(item);
            } catch (Exception ignored) {
                // Skip malformed comment entry.
            }
        }
        return array.toString();
    }

    String buildPdfCommentsJson() {
        JSONArray array = new JSONArray();
        for (DocumentComment comment : comments) {
            if (comment == null || comment.anchorPage <= 0) continue;
            try {
                JSONObject item = new JSONObject();
                item.put("id", comment.id);
                item.put("quote", comment.quote == null ? "" : comment.quote);
                item.put("occurrence", comment.occurrence);
                item.put("anchorBefore", comment.anchorBefore == null ? "" : comment.anchorBefore);
                item.put("anchorAfter", comment.anchorAfter == null ? "" : comment.anchorAfter);
                item.put("anchorRatio", comment.anchorRatio);
                item.put("comment", comment.comment == null ? "" : comment.comment);
                item.put("anchorPage", comment.anchorPage);
                item.put("anchorX", comment.anchorX);
                item.put("anchorY", comment.anchorY);
                item.put("date", CommentStore.formatTimestamp(activity,
                        comment.createdAt > 0 ? comment.createdAt : comment.updatedAt));
                item.put("bookmark", activity.getString(R.string.comment_bookmark));
                item.put("editLabel", activity.getString(R.string.edit));
                putCommentAudioJson(item, comment);
                array.put(item);
            } catch (Exception ignored) {
                // Skip malformed comment entry.
            }
        }
        return array.toString();
    }

    void refreshPreviewComments() {
        if (activity.webView == null || !previewCommentsReady || !activity.isPreviewActive()
                || activity.imagePreviewController.isShowing()) {
            return;
        }
        if (activity.kind == Kind.PDF) {
            String quoted = JSONObject.quote(buildPdfCommentsJson());
            StringBuilder call = new StringBuilder();
            call.append("window.__appApplyPdfComments && window.__appApplyPdfComments(")
                    .append(quoted).append(");");
            long pendingToOpen = -1;
            if (pendingCommentId >= 0 && findCommentById(pendingCommentId) != null) {
                pendingToOpen = pendingCommentId;
                call.append(" window.__appOpenComment && window.__appOpenComment(")
                        .append(pendingCommentId).append(");");
                pendingCommentId = -1;
            }
            final long logId = pendingToOpen;
            AppLog.log("COMMENTS", "refreshPreview activity.kind=PDF pendingOpen=" + logId
                    + " ready=" + previewCommentsReady
                    + " comments=" + comments.size()
                    + " jsonLen=" + quoted.length());
            activity.webView.evaluateJavascript(call.toString(), value -> {
                AppLog.log("COMMENTS", "refreshPreview result activity.kind=PDF value=" + value);
                if (logId >= 0) AppLog.log("COMMENTS", "jsOpen id=" + logId
                        + " result=" + value + " source=refreshPdf");
            });
            return;
        }
        if (activity.kind == Kind.COMIC) {
            String quoted = JSONObject.quote(buildPdfCommentsJson());
            StringBuilder call = new StringBuilder();
            call.append("window.__appApplyComicComments && window.__appApplyComicComments(")
                    .append(quoted).append(");");
            long pendingToOpen = -1;
            if (pendingCommentId >= 0 && findCommentById(pendingCommentId) != null) {
                pendingToOpen = pendingCommentId;
                call.append(" window.__appOpenComment && window.__appOpenComment(")
                        .append(pendingCommentId).append(");");
                pendingCommentId = -1;
            }
            final long logId = pendingToOpen;
            AppLog.log("COMMENTS", "refreshPreview activity.kind=COMIC pendingOpen=" + logId
                    + " ready=" + previewCommentsReady
                    + " comments=" + comments.size()
                    + " jsonLen=" + quoted.length());
            activity.webView.evaluateJavascript(call.toString(), value -> {
                AppLog.log("COMMENTS", "refreshPreview result activity.kind=COMIC value=" + value);
                if (logId >= 0) AppLog.log("COMMENTS", "jsOpen id=" + logId
                        + " result=" + value + " source=refreshComic");
            });
            return;
        }
        if (activity.kind == Kind.IMAGE) {
            String quoted = JSONObject.quote(buildPdfCommentsJson());
            StringBuilder call = new StringBuilder();
            call.append("window.__appApplyImageComments && window.__appApplyImageComments(")
                    .append(quoted).append(");");
            long pendingToOpen = -1;
            if (pendingCommentId >= 0 && findCommentById(pendingCommentId) != null) {
                pendingToOpen = pendingCommentId;
                call.append(" window.__appOpenComment && window.__appOpenComment(")
                        .append(pendingCommentId).append(");");
                pendingCommentId = -1;
            }
            final long logId = pendingToOpen;
            AppLog.log("COMMENTS", "refreshPreview activity.kind=IMAGE pendingOpen=" + logId
                    + " ready=" + previewCommentsReady
                    + " comments=" + comments.size()
                    + " jsonLen=" + quoted.length());
            activity.webView.evaluateJavascript(call.toString(), value -> {
                AppLog.log("COMMENTS", "refreshPreview result activity.kind=IMAGE value=" + value);
                if (logId >= 0) AppLog.log("COMMENTS", "jsOpen id=" + logId
                        + " result=" + value + " source=refreshImage");
            });
            return;
        }
        if (activity.kind != Kind.MARKDOWN && activity.kind != Kind.HTML && activity.kind != Kind.FB2
                && activity.kind != Kind.EPUB && activity.kind != Kind.DOCX && activity.kind != Kind.RTF) return;
        String json = buildPreviewCommentsJson();
        String quoted = JSONObject.quote(json);
        StringBuilder applyCall = new StringBuilder();
        applyCall.append("window.__appApplyComments && window.__appApplyComments(")
                .append(quoted).append(");");
        long pendingToOpen = -1;
        if (pendingCommentId >= 0 && findCommentById(pendingCommentId) != null) {
            pendingToOpen = pendingCommentId;
            applyCall.append(" window.__appOpenComment && window.__appOpenComment(")
                    .append(pendingCommentId).append(");");
            pendingCommentId = -1;
        }
        final long logId = pendingToOpen;
        AppLog.log("COMMENTS", "refreshPreview activity.kind=" + activity.kind
                + " pendingOpen=" + logId
                + " scriptReady=" + previewCommentsScriptReady
                + " comments=" + comments.size()
                + " jsonLen=" + json.length());
        final ObservableWebView previewTarget = activity.webView;
        if (!previewCommentsScriptReady) {
            String script = loadPreviewCommentsScript();
            if (script == null || script.isEmpty()) return;
            previewCommentsScriptReady = true;
            previewTarget.evaluateJavascript(script + "\n;(function(){" + applyCall + "})()",
                    value -> {
                        AppLog.log("COMMENTS", "refreshPreview result activity.kind=" + activity.kind
                                + " value=" + value + " source=refreshScript");
                        if (logId >= 0) AppLog.log("COMMENTS", "jsOpen id=" + logId
                                + " result=" + value + " source=refreshScript");
                        if (activity.kind == Kind.EPUB) {
                            activity.onEpubRestoreLayoutReady(previewTarget);
                            if (activity.documentSession.pendingEpubRestorePosition == null) {
                                previewTarget.postDelayed(activity::refreshEpubPageControlFromView, 80L);
                            }
                        }
                    });
        } else {
            previewTarget.evaluateJavascript(applyCall.toString(), value -> {
                AppLog.log("COMMENTS", "refreshPreview result activity.kind=" + activity.kind
                        + " value=" + value + " source=refresh");
                if (logId >= 0) AppLog.log("COMMENTS", "jsOpen id=" + logId
                        + " result=" + value + " source=refresh");
                if (activity.kind == Kind.EPUB) {
                    activity.onEpubRestoreLayoutReady(previewTarget);
                    if (activity.documentSession.pendingEpubRestorePosition == null) {
                        previewTarget.postDelayed(activity::refreshEpubPageControlFromView, 80L);
                    }
                }
            });
        }
    }

    void notifyAudioPlaybackState(long commentId, boolean playing) {
        if (activity.webView == null) return;
        activity.webView.evaluateJavascript(
                "window.__appAudioState && window.__appAudioState(" + commentId + ","
                        + (playing ? "true" : "false") + ")", null);
    }

    DocumentComment findCommentById(long id) {
        for (DocumentComment comment : comments) {
            if (comment != null && comment.id == id) return comment;
        }
        return null;
    }

    boolean jumpToStoredComment(String documentKey, long commentId) {
        String currentKey = activity.currentCommentKey();
        boolean keyMatch = documentKey != null && documentKey.equals(currentKey);
        AppLog.log("COMMENTS", "jumpToStored id=" + commentId
                + " docKey=" + documentKey + " currentKey=" + currentKey
                + " keyMatch=" + keyMatch + " activity.loaded=" + (activity.loaded != null)
                + " comments=" + comments.size());
        if (activity.loaded == null || !keyMatch) return false;
        DocumentComment target = findCommentById(commentId);
        if (target == null) {
            AppLog.log("COMMENTS", "jumpTarget missing id=" + commentId);
            return false;
        }
        AppLog.log("COMMENTS", "jumpTarget found id=" + target.id
                + " start=" + target.start + " end=" + target.end
                + " active=" + target.active
                + " page=" + target.anchorPage
                + " x=" + target.anchorX + " y=" + target.anchorY
                + " activity.kind=" + activity.kind + " activity.editing=" + activity.showsTextEditor()
                + " previewActive=" + activity.isPreviewActive()
                + " previewReady=" + previewCommentsReady);
        scrollToComment(target);
        return true;
    }

    void scrollToComment(DocumentComment comment) {
        if (comment == null) {
            AppLog.log("COMMENTS", "scrollTo skipped target=null");
            return;
        }
        activity.clearDocumentUserScrollState();
        boolean preview = activity.isPreviewActive();
        boolean editorMode = activity.showsTextEditor();
        AppLog.log("COMMENTS", "scrollTo id=" + comment.id
                + " start=" + comment.start + " end=" + comment.end
                + " activity.kind=" + activity.kind + " preview=" + preview
                + " activity.editing=" + editorMode
                + " previewReady=" + previewCommentsReady
                + " web=" + (activity.webView != null)
                + " pendingBefore=" + pendingCommentId);
        if ((activity.kind == Kind.MARKDOWN || activity.kind == Kind.HTML || activity.kind == Kind.PDF
                || activity.kind == Kind.IMAGE || activity.kind == Kind.FB2 || activity.kind == Kind.EPUB
                || activity.kind == Kind.DOCX || activity.kind == Kind.RTF || activity.kind == Kind.COMIC)
                && preview) {
            if (previewCommentsReady && activity.webView != null) {
                String script = "window.__appOpenComment && window.__appOpenComment("
                        + comment.id + ")";
                activity.webView.evaluateJavascript(script, value ->
                        AppLog.log("COMMENTS", "jsOpen id=" + comment.id
                                + " result=" + value + " source=scrollTo"));
            } else {
                pendingCommentId = comment.id;
                AppLog.log("COMMENTS", "scrollTo deferred id=" + comment.id
                        + " reason=previewReady:" + previewCommentsReady
                        + " web:" + (activity.webView != null));
            }
            return;
        }
        if (activity.loaded == null || activity.loaded.isBinary()) {
            AppLog.log("COMMENTS", "scrollTo skipped id=" + comment.id
                    + " reason=loadedNullOrBinary loadedNull=" + (activity.loaded == null)
                    + " binary=" + (activity.loaded != null && activity.loaded.isBinary()));
            return;
        }
        if (editorMode) {
            activity.searchController.scrollEditorToMatch(Math.max(0, comment.start));
        } else {
            activity.searchController.scrollTextViewToMatch(Math.max(0, comment.start));
        }
        showCommentDetails(comment);
    }

    void maybeOpenPendingComment() {
        if (pendingCommentId < 0 || activity.loaded == null) return;
        AppLog.log("COMMENTS", "maybeOpenPending id=" + pendingCommentId
                + " activity.kind=" + activity.kind + " preview=" + activity.isPreviewActive()
                + " previewReady=" + previewCommentsReady
                + " activity.editing=" + activity.showsTextEditor());
        if ((activity.kind == Kind.MARKDOWN || activity.kind == Kind.HTML || activity.kind == Kind.PDF
                || activity.kind == Kind.IMAGE || activity.kind == Kind.FB2 || activity.kind == Kind.EPUB
                || activity.kind == Kind.DOCX || activity.kind == Kind.RTF || activity.kind == Kind.COMIC)
                && activity.isPreviewActive()) {
            if (previewCommentsReady) {
                DocumentComment target = findCommentById(pendingCommentId);
                AppLog.log("COMMENTS", "maybeOpenPending target found="
                        + (target != null) + " id=" + pendingCommentId);
                pendingCommentId = -1;
                scrollToComment(target);
            } else {
                AppLog.log("COMMENTS", "maybeOpenPending waiting previewReady=false id="
                        + pendingCommentId);
            }
            return;
        }
        if (!activity.loaded.isBinary()) {
            DocumentComment target = findCommentById(pendingCommentId);
            long pending = pendingCommentId;
            pendingCommentId = -1;
            AppLog.log("COMMENTS", "maybeOpenPending text target found="
                    + (target != null) + " active="
                    + (target != null && target.active) + " id=" + pending);
            if (target != null && target.active) {
                if (activity.showsTextEditor()) activity.searchController.scrollEditorToMatch(target.start);
                else activity.searchController.scrollTextViewToMatch(target.start);
                showCommentDetails(target);
            }
        } else {
            AppLog.log("COMMENTS", "maybeOpenPending skipped binary id=" + pendingCommentId);
        }
    }

    public final class PreviewCommentsBridge {
        @JavascriptInterface
        public void setSmoothScrolling(boolean active) {
            activity.runOnUiThread(() -> {
                if (!activity.destroyed) activity.documentSession.smoothWebRestoreActive = active;
            });
        }

        @JavascriptInterface
        public void setPdfPage(String pageText) {
            activity.runOnUiThread(() -> {
                if (activity.destroyed || !activity.isPageControlKind()) return;
                try {
                    int page = Integer.parseInt(pageText);
                    if (page <= 0) return;
                    if (activity.kind == Kind.PDF) {
                        AppLog.log("PDF", "visible page=" + page);
                        activity.pdfPriorityPage = page;
                        PdfPreview.Session session = activity.pdfSession;
                        if (session != null) session.setPriorityPage(page - 1);
                    } else {
                        AppLog.log("COMIC", "visible page=" + page);
                    }
                    if (!activity.pageControlDragging) {
                        if (activity.pageTotalPages > 0) page = Math.min(page, activity.pageTotalPages);
                        activity.pageCurrentPage = page;
                        activity.updatePageControl();
                        if (activity.kind == Kind.COMIC) {
                            activity.ocrController.enqueuePage(page);
                        }
                    }
                } catch (Exception ignored) {
                    // Ignore malformed page notifications.
                }
            });
        }

        @JavascriptInterface
        public void setPdfSelecting(String active) {
            activity.runOnUiThread(() -> {
                if (activity.destroyed || activity.kind != Kind.PDF) return;
                boolean selecting = "1".equals(active) || "true".equalsIgnoreCase(active);
                AppLog.log("PDF", "selecting=" + selecting);
                activity.pdfTextSelectionActive = selecting;
                PdfPreview.Session session = activity.pdfSession;
                if (session != null) session.setTextExtractionPaused(selecting);
                if (activity.contentArea != null) {
                    activity.contentArea.removeCallbacks(activity.pdfSelectionExtractionResume);
                    if (selecting) {
                        activity.contentArea.postDelayed(activity.pdfSelectionExtractionResume, 60000L);
                    }
                }
                if (!selecting && !activity.pdfTextUiScheduled) {
                    activity.pdfTextUiScheduled = true;
                    if (activity.contentArea != null) {
                        activity.contentArea.post(activity.pdfTextUiRunnable);
                    } else {
                        activity.pdfTextUiRunnable.run();
                    }
                }
            });
        }

        @JavascriptInterface
        public void logEvent(String name, String detail) {
            AppLog.log("JS/" + (name == null || name.isEmpty() ? "event" : name),
                    detail == null ? "" : detail);
        }

        @JavascriptInterface
        public void edit(String idText) {
            activity.cancelPendingToolbarTapToggle();
            activity.runOnUiThread(() -> {
                try {
                    long id = Long.parseLong(idText);
                    AppLog.log("COMMENTS", "jsEdit request id=" + id);
                    for (int i = 0; i < comments.size(); i++) {
                        DocumentComment comment = comments.get(i);
                        if (comment != null && comment.id == id) {
                            showCommentEditorDialog(i, comment.start, comment.end,
                                    comment.quote, comment.occurrence, comment.comment,
                                    comment.anchorPage, comment.anchorX, comment.anchorY);
                            return;
                        }
                    }
                } catch (Exception ignored) {
                    // Invalid comment id from the page.
                }
            });
        }

        @JavascriptInterface
        public void playAudio(String idText) {
            activity.cancelPendingToolbarTapToggle();
            activity.runOnUiThread(() -> {
                if (activity.destroyed) return;
                try {
                    long id = Long.parseLong(idText);
                    CommentAudio target = null;
                    for (DocumentComment comment : comments) {
                        if (comment == null || comment.audios == null) continue;
                        for (CommentAudio audio : comment.audios) {
                            if (audio != null && audio.id == id && audio.path != null
                                    && new File(audio.path).isFile()) {
                                target = audio;
                                break;
                            }
                        }
                        if (target != null) break;
                    }
                    if (target == null) return;
                    final String path = target.path;
                    final long audioId = target.id;
                    activity.audioPlayer.toggle(path, () -> notifyAudioPlaybackState(
                            audioId, activity.audioPlayer.isPlaying(path)));
                } catch (Exception ignored) {
                    // Invalid audio id from the page.
                }
            });
        }

        @JavascriptInterface
        public void stopAudio() {
            activity.cancelPendingToolbarTapToggle();
            activity.runOnUiThread(() -> activity.audioPlayer.stop());
        }

        @JavascriptInterface
        public void deleteComment(String idText) {
            activity.cancelPendingToolbarTapToggle();
            activity.runOnUiThread(() -> {
                if (activity.destroyed) return;
                try {
                    long id = Long.parseLong(idText);
                    int index = -1;
                    for (int i = 0; i < comments.size(); i++) {
                        DocumentComment comment = comments.get(i);
                        if (comment != null && comment.id == id) {
                            index = i;
                            break;
                        }
                    }
                    if (index < 0) return;
                    deleteCommentAt(index);
                } catch (Exception ignored) {
                    // Invalid comment id from the page.
                }
            });
        }

        @JavascriptInterface
        public void addImage(String xText, String yText) {
            activity.cancelPendingToolbarTapToggle();
            activity.runOnUiThread(() -> {
                if (activity.loaded == null || activity.kind != Kind.IMAGE || !activity.isPreviewActive()
                        || activity.loading || activity.imagePreviewController.isShowing()) {
                    return;
                }
                if (activity.webView != null && activity.webView.shouldSuppressBackgroundClick()) return;
                try {
                    float x = Float.parseFloat(xText);
                    float y = Float.parseFloat(yText);
                    x = Math.max(0f, Math.min(1f, x));
                    y = Math.max(0f, Math.min(1f, y));
                    if (activity.ocrController.blockFootnote(PaddleOcrController.Target.IMAGE, 1)) return;
                    String quote = activity.getString(R.string.image);
                    showCommentEditorDialog(-1, -1, -1, quote, 0, null, 1, x, y);
                } catch (Exception ignored) {
                    // Invalid image annotation coordinates.
                }
            });
        }

        @JavascriptInterface
        public void addPdf(String pageText, String xText, String yText) {
            activity.cancelPendingToolbarTapToggle();
            activity.runOnUiThread(() -> {
                if (activity.loaded == null || activity.kind != Kind.PDF || !activity.isPreviewActive() || activity.loading) return;
                if (activity.webView != null && activity.webView.shouldSuppressBackgroundClick()) return;
                try {
                    int page = Integer.parseInt(pageText);
                    float x = Float.parseFloat(xText);
                    float y = Float.parseFloat(yText);
                    if (page <= 0) return;
                    x = Math.max(0f, Math.min(1f, x));
                    y = Math.max(0f, Math.min(1f, y));
                    String quote = activity.getString(R.string.pdf_page_alt, page);
                    showCommentEditorDialog(-1, -1, -1, quote, 0, null, page, x, y);
                } catch (Exception ignored) {
                    // Invalid PDF annotation coordinates.
                }
            });
        }

        @JavascriptInterface
        public void addComic(String pageText, String xText, String yText) {
            activity.cancelPendingToolbarTapToggle();
            activity.runOnUiThread(() -> {
                if (activity.loaded == null || activity.kind != Kind.COMIC || !activity.isPreviewActive() || activity.loading) {
                    return;
                }
                if (activity.webView != null && activity.webView.shouldSuppressBackgroundClick()) return;
                try {
                    int page = Integer.parseInt(pageText);
                    float x = Float.parseFloat(xText);
                    float y = Float.parseFloat(yText);
                    if (page <= 0) return;
                    x = Math.max(0f, Math.min(1f, x));
                    y = Math.max(0f, Math.min(1f, y));
                    if (activity.ocrController.blockFootnote(PaddleOcrController.Target.COMIC, page)) return;
                    String quote = activity.getString(R.string.pdf_page_alt, page);
                    showCommentEditorDialog(-1, -1, -1, quote, 0, null, page, x, y);
                } catch (Exception ignored) {
                    // Invalid comic annotation coordinates.
                }
            });
        }

    }

    int findCommentIndexForPreviewSelection(String quote, int occurrence) {
        if (quote == null || quote.isEmpty()) return -1;
        int fallback = -1;
        for (int i = 0; i < comments.size(); i++) {
            DocumentComment comment = comments.get(i);
            if (comment == null || comment.quote == null || comment.quote.isEmpty()) continue;
            if (comment.quote.equals(quote)) {
                if (comment.occurrence == occurrence) return i;
                if (fallback < 0) fallback = i;
            }
        }
        if (fallback >= 0) return fallback;
        int best = -1;
        int bestLength = 0;
        for (int i = 0; i < comments.size(); i++) {
            DocumentComment comment = comments.get(i);
            if (comment == null || comment.quote == null || comment.quote.isEmpty()) continue;
            if (comment.quote.contains(quote) || quote.contains(comment.quote)) {
                if (comment.quote.length() > bestLength) {
                    bestLength = comment.quote.length();
                    best = i;
                }
            }
        }
        return best;
    }

    int findCommentIndexForPdfSelection(String quote, int occurrence, int page) {
        if (quote == null || quote.isEmpty()) return -1;
        int fallback = -1;
        for (int i = 0; i < comments.size(); i++) {
            DocumentComment comment = comments.get(i);
            if (comment == null || comment.anchorPage != page
                    || comment.quote == null || comment.quote.isEmpty()) {
                continue;
            }
            if (comment.quote.equals(quote)) {
                if (comment.occurrence == occurrence) return i;
                if (fallback < 0) fallback = i;
            }
        }
        if (fallback >= 0) return fallback;
        int best = -1;
        int bestLength = 0;
        for (int i = 0; i < comments.size(); i++) {
            DocumentComment comment = comments.get(i);
            if (comment == null || comment.anchorPage != page
                    || comment.quote == null || comment.quote.isEmpty()) {
                continue;
            }
            if (comment.quote.contains(quote) || quote.contains(comment.quote)) {
                if (comment.quote.length() > bestLength) {
                    bestLength = comment.quote.length();
                    best = i;
                }
            }
        }
        return best;
    }

    void clearPreviewSelectionAfterComment() {
        if (activity.webView == null) return;
        AppLog.log("COMMENTS", "clearPreviewSelection");
        try {
            activity.webView.evaluateJavascript(
                    "(function(){try{var s=window.getSelection?window.getSelection():null;"
                            + "if(s&&s.removeAllRanges)s.removeAllRanges();}catch(e){}"
                            + "return true;})()", null);
        } catch (Exception ignored) {
            // The page may already be gone.
        }
    }

    void requestPreviewEditComment(final ObservableWebView view, final ActionMode mode) {
        if (!canCommentInPreview() || view == null) {
            if (mode != null) mode.finish();
            return;
        }
        AppLog.log("COMMENTS", "selection edit request activity.kind=" + activity.kind
                + " comments=" + comments.size());
        view.evaluateJavascript(
                "(function(){return window.__appCaptureSelection ? "
                        + "window.__appCaptureSelection() : '';})()",
                value -> {
                    String decoded = DocumentSupport.decodeEvaluateString(value);
                    if (mode != null) mode.finish();
                    if (activity.destroyed || decoded == null || decoded.isEmpty()) return;
                    try {
                        JSONObject selection = new JSONObject(decoded);
                        String quote = selection.optString("quote", "").trim();
                        int occurrence = selection.optInt("occurrence", 0);
                        int page = selection.optInt("page", 0);
                        boolean pageAnchored = activity.kind == Kind.PDF
                                || ((activity.kind == Kind.COMIC || activity.kind == Kind.IMAGE)
                                && selection.optBoolean("ocr", false));
                        int index = pageAnchored
                                ? findCommentIndexForPdfSelection(quote, occurrence, page)
                                : findCommentIndexForPreviewSelection(quote, occurrence);
                        if (index >= 0 && index < comments.size()) {
                            DocumentComment comment = comments.get(index);
                            showCommentEditorDialog(index, comment.start, comment.end,
                                    comment.quote, comment.occurrence, comment.comment,
                                    comment.anchorPage, comment.anchorX, comment.anchorY);
                        }
                    } catch (Exception ignored) {
                        // Invalid selection payload.
                    }
                });
    }

    void requestPreviewComment(final ObservableWebView view, final ActionMode mode) {
        if (!canCommentInPreview() || view == null) {
            if (mode != null) mode.finish();
            return;
        }
        AppLog.log("COMMENTS", "selection add request activity.kind=" + activity.kind
                + " previewReady=" + previewCommentsReady
                + " scriptReady=" + previewCommentsScriptReady
                + " comments=" + comments.size()
                + " web=" + (activity.webView != null));
        view.evaluateJavascript(
                "(function(){return window.__appCaptureSelection ? "
                        + "window.__appCaptureSelection() : '';})()",
                value -> {
                    String decoded = DocumentSupport.decodeEvaluateString(value);
                    if (mode != null) mode.finish();
                    AppLog.log("COMMENTS", "selection captured activity.kind=" + activity.kind
                            + " decodedLen=" + (decoded == null ? -1 : decoded.length())
                            + " raw=" + (decoded == null ? "null"
                            : CommentDialogSupport.quoteForLog(decoded)));
                    if (activity.destroyed || decoded == null || decoded.isEmpty()) return;
                    try {
                        JSONObject selection = new JSONObject(decoded);
                        String quote = selection.optString("quote", "").trim();
                        int occurrence = selection.optInt("occurrence", 0);
                        double selectionRatio = selection.optDouble("ratio", -1d);
                        String domAnchorBefore = selection.optString("anchorBefore", "");
                        String domAnchorAfter = selection.optString("anchorAfter", "");
                        if (quote.isEmpty()) return;
                        boolean pageAnchored = activity.kind == Kind.PDF
                                || ((activity.kind == Kind.COMIC || activity.kind == Kind.IMAGE)
                                && selection.optBoolean("ocr", false));
                        if (pageAnchored) {
                            int page = selection.optInt("page",
                                    activity.kind == Kind.IMAGE ? 1 : 0);
                            if (page <= 0) return;
                            float x = (float) Math.max(0.0, Math.min(1.0,
                                    selection.optDouble("x", 0.0)));
                            float y = (float) Math.max(0.0, Math.min(1.0,
                                    selection.optDouble("y", 0.0)));
                            DocumentComment created = createCommentWithoutDialog(-1, -1,
                                    quote, occurrence, page, x, y);
                            AppLog.log("COMMENTS", "selection add pageAnchored activity.kind=" + activity.kind
                                    + " page=" + page + " x=" + x + " y=" + y
                                    + " created=" + (created == null ? "null"
                                    : created.id));
                            clearPreviewSelectionAfterComment();
                            return;
                        }
                        int start = -1;
                        int end = -1;
                        String source = activity.previewText != null
                                ? activity.previewText : (activity.loaded != null ? activity.loaded.text : null);
                        if (source != null) {
                            int found = ReloadPositionCodec.findSelectionStartOffset(
                                    source, quote, occurrence, selectionRatio);
                            if (found >= 0) {
                                start = found;
                                end = found + quote.length();
                            }
                        }
                        DocumentComment created = createCommentWithoutDialog(start, end,
                                quote, occurrence, 0, 0f, 0f);
                        if (created != null && (!domAnchorBefore.isEmpty()
                                || !domAnchorAfter.isEmpty())) {
                            float domRatio = selectionRatio >= 0d && selectionRatio <= 1d
                                    ? (float) selectionRatio : created.anchorRatio;
                            CommentStore.updateCommentAnchorContext(activity, created,
                                    domAnchorBefore, domAnchorAfter, domRatio);
                            AppLog.log("COMMENTS", "selection anchors updated id="
                                    + created.id + " ratio=" + domRatio
                                    + " beforeLen=" + domAnchorBefore.length()
                                    + " afterLen=" + domAnchorAfter.length());
                        }
                        AppLog.log("COMMENTS", "selection add text activity.kind=" + activity.kind
                                + " occurrence=" + occurrence
                                + " selectionRatio=" + selectionRatio
                                + " start=" + start + " end=" + end
                                + " sourceLen=" + (source == null ? -1 : source.length())
                                + " quote=\"" + CommentDialogSupport.quoteForLog(quote) + "\""
                                + " created=" + (created == null ? "null"
                                : created.id));
                        clearPreviewSelectionAfterComment();
                    } catch (Exception ignored) {
                        // Invalid selection payload.
                    }
                });
    }

    void reconcileComments(String text) {
        if (text == null) return;
        boolean changed = false;
        for (DocumentComment comment : comments) {
            comment.active = false;
            if (comment.quote == null || comment.quote.isEmpty()) continue;
            if (comment.start >= 0 && comment.end <= text.length()
                    && comment.end - comment.start == comment.quote.length()
                    && text.regionMatches(comment.start, comment.quote, 0,
                    comment.quote.length())) {
                comment.active = true;
                continue;
            }
            int found = findBestCommentOccurrence(text, comment);
            if (found >= 0) {
                comment.start = found;
                comment.end = found + comment.quote.length();
                comment.occurrence = countOccurrencesBefore(text, comment.quote, found);
                comment.active = true;
            } else {
                comment.start = -1;
                comment.end = -1;
            }
            changed = true;
        }
        if (changed && !comments.isEmpty()) persistComments();
        updateCommentOverlays();
    }

    int countOccurrencesBefore(String text, String quote, int position) {
        if (text == null || quote == null || quote.isEmpty() || position <= 0) return 0;
        int count = 0;
        int from = 0;
        while (from < position) {
            int index = text.indexOf(quote, from);
            if (index < 0 || index >= position) break;
            count++;
            from = index + Math.max(1, quote.length());
        }
        return count;
    }

    int commonPrefixLength(String left, String right) {
        int max = Math.min(left.length(), right.length());
        int i = 0;
        while (i < max && left.charAt(i) == right.charAt(i)) i++;
        return i;
    }

    int commonSuffixLength(String left, String right) {
        int max = Math.min(left.length(), right.length());
        int i = 0;
        while (i < max && left.charAt(left.length() - 1 - i)
                == right.charAt(right.length() - 1 - i)) i++;
        return i;
    }

    int findBestCommentOccurrence(String text, DocumentComment comment) {
        String quote = comment.quote;
        if (text == null || quote == null || quote.isEmpty()) return -1;
        java.util.List<Integer> matches = new ArrayList<>();
        int from = 0;
        while (matches.size() < 1000) {
            int index = text.indexOf(quote, from);
            if (index < 0) break;
            matches.add(index);
            from = index + Math.max(1, quote.length());
        }
        if (matches.isEmpty()) return -1;
        int chosenOccurrence = Math.max(0, comment.occurrence);
        if (chosenOccurrence >= matches.size()) chosenOccurrence = matches.size() - 1;
        String before = comment.anchorBefore;
        String after = comment.anchorAfter;
        boolean hasBefore = before != null && !before.isEmpty();
        boolean hasAfter = after != null && !after.isEmpty();
        if (!hasBefore && !hasAfter && comment.anchorRatio <= 0f) {
            return matches.get(chosenOccurrence);
        }
        if (matches.size() == 1) return matches.get(0);
        int best = matches.get(0);
        double bestScore = -Double.MAX_VALUE;
        for (int i = 0; i < matches.size(); i++) {
            int pos = matches.get(i);
            double score = i == chosenOccurrence ? 3.0 : 0.0;
            if (hasBefore) {
                int take = Math.min(before.length(), pos);
                if (take > 0) {
                    String actual = text.substring(pos - take, pos);
                    score += 70.0 * commonSuffixLength(actual, before) / before.length();
                }
            }
            if (hasAfter) {
                int start = pos + quote.length();
                int take = Math.min(after.length(), text.length() - start);
                if (take > 0) {
                    String actual = text.substring(start, start + take);
                    score += 70.0 * commonPrefixLength(actual, after) / after.length();
                }
            }
            if (comment.anchorRatio > 0f && text.length() > 0) {
                double expected = comment.anchorRatio * text.length();
                double distance = Math.abs(pos - expected) / text.length();
                score += 25.0 * Math.max(0.0, 1.0 - Math.min(1.0, distance / 0.25));
            }
            if (score > bestScore) {
                bestScore = score;
                best = pos;
            }
        }
        return best;
    }

    String commentAnchorSourceText() {
        if (activity.editorInitialized && activity.editor != null && activity.editor.getText() != null) {
            return activity.editor.getText().toString();
        }
        if (activity.previewText != null && !activity.previewText.isEmpty()) return activity.previewText;
        if (activity.contentView != null && activity.contentView.getText() != null) {
            return activity.contentView.getText().toString();
        }
        if (activity.loaded != null && !activity.loaded.isBinary() && activity.loaded.text != null) return activity.loaded.text;
        return null;
    }

    void updateCommentAnchorContextFromText(DocumentComment comment,
                                                    int start, int end) {
        if (comment == null || comment.quote == null || comment.quote.isEmpty()
                || start < 0 || end < start) {
            return;
        }
        String source = commentAnchorSourceText();
        if (source == null || end > source.length()
                || !source.regionMatches(start, comment.quote, 0,
                Math.min(comment.quote.length(), end - start))) {
            return;
        }
        int beforeStart = Math.max(0, start - 96);
        int afterEnd = Math.min(source.length(), end + 96);
        String before = source.substring(beforeStart, start);
        String after = source.substring(end, afterEnd);
        float ratio = source.isEmpty() ? 0f : (float) start / source.length();
        CommentStore.updateCommentAnchorContext(activity, comment, before, after, ratio);
    }

    void applyCommentEdit(int changeStart, int removed, int added, String newText) {
        if (newText == null) return;
        int delta = added - removed;
        int changeEnd = changeStart + removed;
        boolean changed = false;
        for (DocumentComment comment : comments) {
            if (!comment.active || comment.start < 0 || comment.end <= comment.start) {
                continue;
            }
            int newStart = comment.start;
            int newEnd = comment.end;
            if (changeEnd <= comment.start) {
                newStart += delta;
                newEnd += delta;
            } else if (changeStart >= comment.end) {
                // Edit is after activity comment.
            } else if (changeStart >= comment.start && changeEnd <= comment.end) {
                newEnd += delta;
            } else if (changeStart <= comment.start && changeEnd >= comment.end) {
                newStart = changeStart;
                newEnd = changeStart + added;
            } else if (changeStart <= comment.start) {
                newStart = changeStart;
                newEnd = comment.end + delta;
            } else {
                newStart = comment.start;
                newEnd = changeEnd + delta;
            }
            newStart = Math.max(0, Math.min(newStart, newText.length()));
            newEnd = Math.max(newStart, Math.min(newEnd, newText.length()));
            comment.start = newStart;
            comment.end = newEnd;
            if (newEnd > newStart) {
                comment.quote = newText.substring(newStart, newEnd);
                comment.active = true;
            } else {
                comment.active = false;
            }
            changed = true;
        }
        if (changed) updateCommentOverlays();
    }

    ActionMode.Callback createCommentActionModeCallback(final TextView sourceView) {
        return new ActionMode.Callback() {
            @Override
            public boolean onCreateActionMode(ActionMode mode, Menu menu) {
                Util.ensureActionAfterFirst(menu, R.id.action_add_comment,
                        activity.getString(R.string.menu_footnote));
                return true;
            }

            @Override
            public boolean onPrepareActionMode(ActionMode mode, Menu menu) {
                MenuItem add = Util.ensureActionAfterFirst(menu,
                        R.id.action_add_comment, activity.getString(R.string.menu_footnote));
                if (add != null) add.setVisible(canAddCommentFrom(sourceView));
                return true;
            }

            @Override
            public boolean onActionItemClicked(ActionMode mode, MenuItem item) {
                if (item.getItemId() == R.id.action_add_comment) {
                    addCommentFromSelection(sourceView);
                    mode.finish();
                    return true;
                }
                return false;
            }

            @Override
            public void onDestroyActionMode(ActionMode mode) {
            }
        };
    }

    int findCommentIndexForSelection(TextView sourceView) {
        if (sourceView == null || activity.loaded == null || activity.loaded.isBinary()) return -1;
        int selectionStart = sourceView.getSelectionStart();
        int selectionEnd = sourceView.getSelectionEnd();
        if (selectionStart < 0 || selectionEnd <= selectionStart) return -1;
        if (selectionStart > selectionEnd) {
            int swap = selectionStart;
            selectionStart = selectionEnd;
            selectionEnd = swap;
        }
        int bestIndex = -1;
        int bestOverlap = 0;
        for (int i = 0; i < comments.size(); i++) {
            DocumentComment comment = comments.get(i);
            if (comment == null || !comment.active || comment.start < 0
                    || comment.end <= comment.start) {
                continue;
            }
            int overlap = Math.min(selectionEnd, comment.end)
                    - Math.max(selectionStart, comment.start);
            if (overlap > bestOverlap) {
                bestOverlap = overlap;
                bestIndex = i;
            }
        }
        return bestIndex;
    }

    boolean canAddCommentFrom(TextView sourceView) {
        if (sourceView == null || activity.loaded == null || activity.loaded.isBinary() || activity.loading) return false;
        if (activity.currentCommentKey() == null) return false;
        int start = sourceView.getSelectionStart();
        int end = sourceView.getSelectionEnd();
        return start >= 0 && end > start && end <= sourceView.length();
    }

    void addCommentFromSelection(TextView sourceView) {
        if (sourceView == null || activity.loaded == null || activity.loaded.isBinary()) return;
        CharSequence content = sourceView.getText();
        if (content == null || content.length() == 0) return;
        int start = Math.max(0, Math.min(sourceView.getSelectionStart(), content.length()));
        int end = Math.max(0, Math.min(sourceView.getSelectionEnd(), content.length()));
        if (start > end) {
            int swap = start;
            start = end;
            end = swap;
        }
        if (start >= end) return;
        String quote = content.subSequence(start, end).toString();
        if (quote.trim().isEmpty()) return;
        AppLog.log("COMMENTS", "native selection start=" + start + " end=" + end
                + " contentLen=" + content.length()
                + " source=" + sourceView.getClass().getSimpleName()
                + " quote=\"" + CommentDialogSupport.quoteForLog(quote) + "\"");
        DocumentComment created = createCommentWithoutDialog(
                start, end, quote, 0, 0, 0f, 0f);
        AppLog.log("COMMENTS", "native selection created="
                + (created == null ? "null" : created.id));
        if (sourceView instanceof EditText) {
            ((EditText) sourceView).setSelection(Math.min(end, content.length()));
        }
    }

    TextView createCommentDialogButton(int textRes, int textColor) {
        TextView button = new TextView(activity);
        button.setText(textRes);
        button.setTextColor(textColor);
        button.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 15f);
        button.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        button.setGravity(android.view.Gravity.CENTER);
        button.setPadding(activity.dp(12), activity.dp(12), activity.dp(12), activity.dp(12));
        android.util.TypedValue ripple = new android.util.TypedValue();
        if (activity.getTheme().resolveAttribute(
                android.R.attr.selectableItemBackgroundBorderless, ripple, true)
                && ripple.resourceId != 0) {
            button.setBackgroundResource(ripple.resourceId);
        }
        button.setClickable(true);
        return button;
    }

    void maybeRestorePendingCommentEditor() {
        PendingCommentEditor state = activity.pendingCommentEditorRestore;
        if (state == null || activity.loaded == null || activity.loading) return;
        if (state.editIndex >= 0 && state.editIndex >= comments.size()) {
            activity.pendingCommentEditorRestore = null;
            return;
        }
        showCommentEditorDialog(state.editIndex, state.start, state.end,
                state.quote, state.occurrence, state.existing,
                state.anchorPage, state.anchorX, state.anchorY);
    }

    DocumentComment createCommentWithoutDialog(final int start, final int end,
                                                       final String quote,
                                                       final int occurrence,
                                                       final int anchorPage,
                                                       final float anchorX,
                                                       final float anchorY) {
        if (activity.loaded == null || quote == null || quote.trim().isEmpty()) return null;
        String key = activity.currentCommentKey();
        if (key == null) return null;
        AppLog.log("COMMENTS", "create begin activity.kind=" + activity.kind + " key=" + key
                + " start=" + start + " end=" + end
                + " occurrence=" + occurrence + " anchorPage=" + anchorPage
                + " anchorX=" + anchorX + " anchorY=" + anchorY
                + " quoteLen=" + quote.length()
                + " quote=\"" + CommentDialogSupport.quoteForLog(quote) + "\""
                + " beforeComments=" + comments.size()
                + " previewReady=" + previewCommentsReady
                + " scriptReady=" + previewCommentsScriptReady);
        DocumentComment created = CommentStore.addComment(activity, key,
                activity.displayName, start, end, quote, "", occurrence,
                anchorPage, anchorX, anchorY);
        boolean dbCreated = created != null;
        if (created == null) {
            created = new DocumentComment(System.nanoTime(),
                    start, end, quote, "");
            created.occurrence = occurrence;
            created.anchorPage = anchorPage;
            created.anchorX = anchorX;
            created.anchorY = anchorY;
            created.createdAt = System.currentTimeMillis();
            created.updatedAt = created.createdAt;
        }
        comments.add(created);
        Collections.sort(comments, (left, right) ->
                Integer.compare(left.start, right.start));
        updateCommentAnchorContextFromText(created, start, end);
        persistComments();
        updateCommentOverlays();
        AppLog.log("COMMENTS", "create done id=" + created.id
                + " dbCreated=" + dbCreated + " active=" + created.active
                + " page=" + anchorPage + " start=" + start + " end=" + end
                + " quoteLen=" + quote.length()
                + " anchorBeforeLen=" + (created.anchorBefore == null ? -1
                : created.anchorBefore.length())
                + " anchorAfterLen=" + (created.anchorAfter == null ? -1
                : created.anchorAfter.length())
                + " anchorRatio=" + created.anchorRatio
                + " commentsNow=" + comments.size());
        return created;
    }

    int commentAudioListLimit(View content, View handle, View header,
                                      int headerTopMargin, int inputMinHeight,
                                      int preferredMax) {
        if (content == null || content.getHeight() <= 0) return preferredMax;
        int fixed = content.getPaddingTop() + content.getPaddingBottom()
                + handle.getHeight() + header.getHeight() + headerTopMargin
                + inputMinHeight;
        int available = content.getHeight() - fixed;
        return Math.max(0, Math.min(preferredMax, available));
    }

    void showCommentEditorDialog(final int editIndex, final int start, final int end,
                                 final String quote, final int occurrence,
                                 final String existing, final int anchorPage,
                                 final float anchorX, final float anchorY) {
        new CommentEditorDialog(activity).show(editIndex, start, end, quote, occurrence,
                existing, anchorPage, anchorX, anchorY);
    }

    void openCommentEditorForComment(final DocumentComment comment) {
        activity.cancelPendingToolbarTapToggle();
        if (comment == null) return;
        int index = comments.indexOf(comment);
        if (index < 0) return;
        showCommentEditorDialog(index, comment.start, comment.end,
                comment.quote, comment.occurrence, comment.comment,
                comment.anchorPage, comment.anchorX, comment.anchorY);
    }

    void showCommentDetails(final DocumentComment comment) {
        if (comment == null) return;
        final int index = comments.indexOf(comment);
        if (index < 0) return;

        StringBuilder contentText = new StringBuilder();
        String quote = comment.quote == null ? "" : comment.quote;
        if (!quote.isEmpty()) {
            contentText.append("\u201C").append(quote).append("\u201D\n\n");
        }
        String body = comment.comment == null ? "" : comment.comment;
        contentText.append(body.isEmpty()
                ? activity.getString(R.string.comment_bookmark) : body);

        StringBuilder timeText = new StringBuilder();
        if (comment.createdAt > 0) {
            timeText.append(activity.getString(R.string.comment_created,
                    CommentStore.formatTimestamp(activity, comment.createdAt)));
        }
        if (comment.updatedAt > comment.createdAt) {
            if (timeText.length() > 0) timeText.append('\n');
            timeText.append(activity.getString(R.string.comment_updated,
                    CommentStore.formatTimestamp(activity, comment.updatedAt)));
        }

        StringBuilder historyText = new StringBuilder();
        java.util.List<CommentHistory> history = CommentStore.loadHistory(activity, comment.id);
        if (!history.isEmpty()) {
            historyText.append(activity.getString(R.string.comment_history_label)).append(":\n");
            for (CommentHistory item : history) {
                historyText.append("\u2022 ")
                        .append(CommentStore.formatTimestamp(activity, item.changedAt))
                        .append(" \u2014 ")
                        .append(CommentStore.historyActionLabel(activity, item.action));
                if ("edited".equals(item.action) && item.oldText != null
                        && item.newText != null) {
                    String oldValue = item.oldText.isEmpty()
                            ? activity.getString(R.string.comment_bookmark) : item.oldText;
                    String newValue = item.newText.isEmpty()
                            ? activity.getString(R.string.comment_bookmark) : item.newText;
                    historyText.append(": ").append(oldValue)
                            .append(" \u2192 ").append(newValue);
                }
                historyText.append('\n');
            }
        }

        final java.util.List<CommentAudio> playable = new java.util.ArrayList<>();
        if (comment.audios != null) {
            for (CommentAudio audio : comment.audios) {
                if (audio != null && audio.path != null
                        && new File(audio.path).isFile()) {
                    playable.add(audio);
                }
            }
        }

        LinearLayout details = new LinearLayout(activity);
        details.setOrientation(LinearLayout.VERTICAL);
        details.setPadding(activity.dp(20), activity.dp(8), activity.dp(20), 0);

        LinearLayout contentColumn = new LinearLayout(activity);
        contentColumn.setOrientation(LinearLayout.VERTICAL);

        TextView messageView = new TextView(activity);
        messageView.setText(contentText.toString().trim());
        messageView.setTextColor(activity.color(R.color.text_primary));
        messageView.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 15f);
        contentColumn.addView(messageView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        final AlertDialog[] dialogRef = new AlertDialog[1];
        {
            LinearLayout timeRow = new LinearLayout(activity);
            timeRow.setOrientation(LinearLayout.HORIZONTAL);
            timeRow.setGravity(android.view.Gravity.CENTER_VERTICAL);
            TextView timeView = new TextView(activity);
            timeView.setText(timeText);
            timeView.setTextColor(activity.color(R.color.text_secondary));
            timeView.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 12f);
            timeRow.addView(timeView, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            ImageButton editButton = new ImageButton(activity);
            editButton.setImageResource(R.drawable.ic_edit);
            editButton.setContentDescription(activity.getString(R.string.edit_comment));
            editButton.setColorFilter(activity.color(R.color.accent));
            android.util.TypedValue ripple = new android.util.TypedValue();
            if (activity.getTheme().resolveAttribute(
                    android.R.attr.selectableItemBackgroundBorderless, ripple, true)
                    && ripple.resourceId != 0) {
                editButton.setBackgroundResource(ripple.resourceId);
            }
            editButton.setPadding(activity.dp(8), activity.dp(8), activity.dp(8), activity.dp(8));
            editButton.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
            editButton.setClickable(true);
            editButton.setOnClickListener(v -> {
                if (dialogRef[0] != null) dialogRef[0].dismiss();
                showCommentEditorDialog(index, comment.start, comment.end,
                        comment.quote, comment.occurrence, comment.comment,
                        comment.anchorPage, comment.anchorX, comment.anchorY);
            });
            timeRow.addView(editButton, new LinearLayout.LayoutParams(
                    activity.dp(36), activity.dp(36)));
            LinearLayout.LayoutParams timeParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            timeParams.topMargin = activity.dp(10);
            contentColumn.addView(timeRow, timeParams);
        }

        if (historyText.length() > 0) {
            TextView historyView = new TextView(activity);
            historyView.setText(historyText.toString().trim());
            historyView.setTextColor(activity.color(R.color.text_secondary));
            historyView.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 12f);
            LinearLayout.LayoutParams historyParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            historyParams.topMargin = activity.dp(10);
            contentColumn.addView(historyView, historyParams);
        }

        ScrollView scroll = new ScrollView(activity);
        scroll.addView(contentColumn, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        details.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        final java.util.List<Runnable> updaters = new java.util.ArrayList<>();
        final Runnable refreshButtons = () -> {
            for (Runnable updater : updaters) updater.run();
        };
        final String stopText = activity.getString(R.string.comment_audio_stop_playback);
        for (final CommentAudio audio : playable) {
            final String playText = activity.getString(R.string.comment_audio_voice_note) + " · "
                    + CommentStore.formatAudioDuration(audio.duration) + " · "
                    + activity.getString(R.string.comment_audio_play);
            final TextView audioButton = createCommentDialogButton(
                    R.string.comment_audio_play, activity.color(R.color.accent));
            Runnable updater = () -> audioButton.setText(
                    activity.audioPlayer.isPlaying(audio.path) ? stopText : playText);
            updaters.add(updater);
            audioButton.setOnClickListener(v -> {
                activity.audioPlayer.toggle(audio.path, refreshButtons);
                refreshButtons.run();
            });
            LinearLayout.LayoutParams audioParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            audioParams.topMargin = activity.dp(4);
            details.addView(audioButton, audioParams);
        }
        refreshButtons.run();

        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle(R.string.comment_label)
                .setView(details)
                .setPositiveButton(android.R.string.ok, null)
                .setNegativeButton(R.string.delete_comment, (d, which) ->
                        deleteCommentAt(index))
                .create();
        dialogRef[0] = dialog;
        dialog.setOnDismissListener(d -> {
            for (CommentAudio audio : playable) {
                if (activity.audioPlayer.isCurrent(audio.path)) {
                    activity.audioPlayer.stop();
                    break;
                }
            }
        });
        dialog.show();
        ButtonHints.install(dialog);
    }

    boolean removeCommentById(long commentId) {
        for (int i = 0; i < comments.size(); i++) {
            DocumentComment comment = comments.get(i);
            if (comment != null && comment.id == commentId) {
                deleteCommentAt(i);
                return true;
            }
        }
        return false;
    }

    void deleteCommentAt(int index) {
        if (index < 0 || index >= comments.size()) return;
        DocumentComment removed = comments.remove(index);
        if (removed != null) {
            if (removed.audios != null) {
                for (CommentAudio audio : removed.audios) {
                    if (audio != null && activity.audioPlayer.isCurrent(audio.path)) {
                        activity.audioPlayer.stop();
                        break;
                    }
                }
            }
            CommentStore.deleteComment(activity, removed.id);
        }
        updateCommentOverlays();
    }

}
