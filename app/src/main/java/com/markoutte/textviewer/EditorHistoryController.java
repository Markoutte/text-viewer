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

/** EditorHistoryController controller. */
final class EditorHistoryController {

    private final ViewerActivity activity;

    EditorHistoryController(ViewerActivity activity) {
        this.activity = activity;
    }

    boolean canUndo() {
        if (activity.loaded == null) return false;
        return activity.loaded.isBinary() ? !activity.hexUndoStack.isEmpty() : !activity.textUndoStack.isEmpty();
    }

    boolean canRedo() {
        if (activity.loaded == null) return false;
        return activity.loaded.isBinary() ? !activity.hexRedoStack.isEmpty() : !activity.textRedoStack.isEmpty();
    }

    void applyTextOrHexHistory(boolean undo) {
        if (activity.loaded == null || activity.saving || activity.loading) return;
        if (activity.loaded.isBinary()) {
            applyHexHistory(undo);
        } else {
            applyTextHistory(undo);
        }
    }

    void applyTextHistory(boolean undo) {
        List<TextEdit> from = undo ? activity.textUndoStack : activity.textRedoStack;
        if (from.isEmpty()) return;
        TextEdit edit = from.remove(from.size() - 1);
        final ScrollState scrollState = activity.captureScrollState();
        activity.applyingHistory = true;
        activity.settingEditor = true;
        try {
            Editable editable = activity.editor.getText();
            int start = Math.max(0, Math.min(edit.start, editable.length()));
            int removeLength = undo ? edit.after.length() : edit.before.length();
            if (start + removeLength > editable.length()) {
                activity.clearHistory();
                return;
            }
            String insert = undo ? edit.before : edit.after;
            editable.replace(start, start + removeLength, insert);
            int selStart = undo ? edit.selectionBeforeStart : edit.selectionAfterStart;
            int selEnd = undo ? edit.selectionBeforeEnd : edit.selectionAfterEnd;
            selStart = Math.max(0, Math.min(selStart, editable.length()));
            selEnd = Math.max(0, Math.min(selEnd, editable.length()));
            activity.editor.setSelection(Math.min(selStart, selEnd), Math.max(selStart, selEnd));
        } finally {
            activity.applyingHistory = false;
            activity.settingEditor = false;
        }
        if (!activity.commentController.comments.isEmpty()) {
            int redoStart = Math.max(0, Math.min(edit.start, activity.editor.length()));
            int redoRemoved = undo ? edit.after.length() : edit.before.length();
            String redoInsert = undo ? edit.before : edit.after;
            activity.applyCommentEdit(redoStart, redoRemoved, redoInsert.length(),
                    activity.editor.getText().toString());
        }
        (undo ? activity.textRedoStack : activity.textUndoStack).add(edit);
        if (activity.textUndoStack.size() > activity.MAX_HISTORY) activity.textUndoStack.remove(0);
        boolean previewReloaded = syncTextHistoryToPreview();
        activity.applyEditorHighlight(null);
        activity.scheduleEditorHighlight();
        activity.updateEditorControls();
        if (scrollState.mode != 1 || previewReloaded) {
            activity.restoreScrollState(scrollState);
        }
        activity.searchController.refreshIfVisible();
    }

    void applyHexHistory(boolean undo) {
        List<HexEdit> from = undo ? activity.hexUndoStack : activity.hexRedoStack;
        if (from.isEmpty()) return;
        HexEdit edit = from.remove(from.size() - 1);
        final ScrollState scrollState = activity.captureScrollState();
        final int removeCount;
        final int value;
        if (undo) {
            if (edit.newValue >= 0) {
                removeCount = 1;
                value = edit.oldValue >= 0 ? edit.oldValue : -1;
            } else {
                removeCount = 0;
                value = edit.oldValue;
            }
        } else if (edit.newValue >= 0) {
            removeCount = edit.oldValue >= 0 ? 1 : 0;
            value = edit.newValue;
        } else {
            removeCount = 1;
            value = -1;
        }
        try {
            activity.draftBytes = DocumentEncoding.editByte(activity.draftBytes, edit.offset,
                    removeCount, value);
        } catch (IllegalArgumentException ignored) {
            return;
        }
        (undo ? activity.hexRedoStack : activity.hexUndoStack).add(edit);
        if (activity.hexUndoStack.size() > activity.MAX_HISTORY) activity.hexUndoStack.remove(0);
        boolean inPlace = activity.isHexEditing() && activity.previewLoaded && activity.webView != null;
        if (inPlace) {
            activity.webView.evaluateJavascript("window.hexReplaceByte && window.hexReplaceByte("
                    + edit.offset + "," + removeCount + "," + value + ")", null);
        } else {
            activity.previewLoaded = false;
            activity.renderContent(false);
        }
        activity.updateEditorControls();
        if (!inPlace) activity.restoreScrollState(scrollState);
        activity.searchController.refreshIfVisible();
    }

    boolean syncTextHistoryToPreview() {
        if (activity.loaded == null) return false;
        String previous = activity.previewText;
        String text = activity.editor.getText().toString();
        activity.previewText = text;
        activity.hasExternalReferences = ExternalReferences.contains(text);
        if (activity.editing) return false;
        if (activity.previewHtml != null) {
            boolean keepPreview = activity.canKeepRenderedPreview();
            activity.refreshDraftPreview();
            if (keepPreview && activity.isPreviewActive()) {
                if (activity.kind == Kind.MARKDOWN && previous != null
                        && activity.onlyTaskStatesDiffer(previous, activity.previewText)
                        && activity.applyMarkdownTaskStates(activity.previewText)) {
                    return false;
                }
                if (activity.kind == Kind.TODO && activity.applyTodoSource(activity.previewText)) {
                    return false;
                }
            }
            activity.previewLoaded = false;
            activity.renderContent(false);
            return true;
        }
        activity.highlightedText = activity.makeHighlightedText(activity.language, text);
        activity.renderContent(false);
        return false;
    }

    void showFileChangedDialog() {
        if (!activity.isDirty()) return;
        new AlertDialog.Builder(activity)
                .setMessage(R.string.file_changed)
                .setPositiveButton(R.string.save, (dialog, which) -> activity.save(false))
                .setNegativeButton(R.string.revert, (dialog, which) -> revertChanges())
                .show();
    }

    void revertChanges() {
        if (activity.loaded == null || activity.saving || activity.loading) return;
        final ScrollState scrollState = activity.captureScrollState();
        final boolean keepPreview = activity.canKeepRenderedPreview();
        activity.clearHistory();
        activity.searchController.refreshIfVisible();
        if (activity.loaded.isBinary()) {
            activity.draftBytes = activity.loaded.data.clone();
            TextLoader.Result draft = TextLoader.fromBytes(activity.draftBytes, true);
            Prepared prepared = activity.prepareBinary(activity.displayName, draft, activity.loadedEditable);
            activity.adoptPdfSession(prepared.kind == Kind.PDF ? prepared.pdfSession : null);
            activity.kind = prepared.kind;
            activity.previewHtml = prepared.html;
            activity.previewText = "";
            if (activity.loadedEditable && activity.kind == Kind.HEX) {
                activity.editing = true;
            }
            if (keepPreview && activity.isHexEditing() && activity.webView != null) {
                activity.webView.evaluateJavascript(
                        "(function(){if(window.hexResetData){window.hexResetData();return true}"
                                + "return false;})()",
                        result -> {
                            if (activity.webView != null && activity.loaded != null && activity.isHexEditing()
                                    && !"true".equals(result)) {
                                activity.previewLoaded = false;
                                activity.renderContent(false);
                                activity.restoreScrollState(scrollState);
                            }
                        });
                activity.updateEditorControls();
                return;
            }
            activity.previewLoaded = false;
            activity.renderContent(false);
            activity.updateEditorControls();
            activity.restoreScrollState(scrollState);
            return;
        }
        final String previousPreview = activity.previewText;
        activity.ensureEditorInitialized();
        activity.historyEnabled = false;
        activity.settingEditor = true;
        activity.editor.setText(activity.savedEditorText != null ? activity.savedEditorText : activity.loaded.text);
        activity.settingEditor = false;
        activity.historyEnabled = true;
        if (!activity.commentController.comments.isEmpty()) {
            activity.reconcileComments(activity.editor.getText().toString());
        }
        activity.previewText = activity.loaded.text;
        activity.hasExternalReferences = ExternalReferences.contains(activity.previewText);
        activity.refreshDraftPreview();
        if (keepPreview && activity.isPreviewActive()) {
            if (activity.kind == Kind.MARKDOWN && previousPreview != null
                    && activity.onlyTaskStatesDiffer(previousPreview, activity.previewText)
                    && activity.applyMarkdownTaskStates(activity.previewText)) {
                activity.updateEditorControls();
                return;
            }
            if (activity.kind == Kind.TODO && activity.applyTodoSource(activity.previewText)) {
                activity.updateEditorControls();
                return;
            }
        }
        activity.previewLoaded = false;
        activity.renderContent(false);
        activity.updateEditorControls();
        activity.restoreScrollState(scrollState);
    }

}
