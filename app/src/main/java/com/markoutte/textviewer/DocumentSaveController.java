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

/** Saving and draft-conflict handling for the currently opened document. */
final class DocumentSaveController {

    private final ViewerActivity activity;

    DocumentSaveController(ViewerActivity activity) {
        this.activity = activity;
    }

    void save(boolean saveAs) {
        save(saveAs, null);
    }

    void save(boolean saveAs, Runnable onSaved) {
        if (activity.saving || (activity.savedEditorText == null && activity.draftBytes == null)) return;
        if (activity.savedEditorText != null) activity.ensureEditorInitialized();
        File temporaryDocument = saveAs ? null : temporaryNewDocumentFile();
        if (activity.restoredConflict && !saveAs) {
            PillNotifications.makeText(activity, R.string.save_conflict, PillNotifications.LENGTH_LONG).show();
            activity.notifyTodoInteractionFinished();
            return;
        }
        if (saveAs || (!activity.canWriteDocument(activity.uri) && temporaryDocument == null)) {
            activity.pendingSaveAsAction = onSaved;
            Intent create = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            create.addCategory(Intent.CATEGORY_OPENABLE);
            create.setType("application/octet-stream");
            create.putExtra(Intent.EXTRA_TITLE, activity.displayName);
            try {
                activity.startActivityForResult(create, activity.REQUEST_SAVE_AS);
            } catch (android.content.ActivityNotFoundException e) {
                activity.pendingSaveAsAction = null;
                PillNotifications.makeText(activity, R.string.no_file_picker, PillNotifications.LENGTH_LONG).show();
            }
            return;
        }
        if (temporaryDocument != null) {
            writeDocument(null, temporaryDocument, false, onSaved);
        } else {
            writeDocument(activity.uri, null, false, onSaved);
        }
    }

    File temporaryNewDocumentFile() {
        File file = activity.openedLocalFile != null ? activity.openedLocalFile : activity.resolvedDocumentFile;
        return file != null && NewDocument.isTemporaryFile(activity, file) ? file : null;
    }

    byte[] sha256(byte[] input) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(input);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    void writeDocument(Uri target, File localTarget, boolean saveAs, Runnable onSaved) {
        if (activity.saving || activity.loaded == null || activity.loaded.originalBytes == null) return;
        boolean targetIsSource = target != null
                ? target.equals(activity.uri)
                : localTarget != null && activity.openedLocalFile != null
                && localTarget.getAbsolutePath().equals(activity.openedLocalFile.getAbsolutePath());
        if (activity.restoredConflict && targetIsSource) {
            PillNotifications.makeText(activity, R.string.save_conflict, PillNotifications.LENGTH_LONG).show();
            return;
        }
        if (!activity.loaded.isBinary()) activity.ensureEditorInitialized();
        final boolean editableSaved = activity.loadedEditable;
        final String draft = activity.loaded.isBinary() ? null : activity.editor.getText().toString();
        final byte[] binaryDraft = activity.loaded.isBinary() ? activity.draftBytes.clone() : null;
        final int selectionStart = activity.editor.getSelectionStart();
        final int selectionEnd = activity.editor.getSelectionEnd();
        final int editorScrollX = activity.editor.getScrollX();
        final int editorScrollY = activity.editor.getScrollY();
        final TextLoader.Result original = activity.loaded;
        final Uri source = activity.uri;
        final File directTarget;
        if (localTarget != null && NewDocument.isTemporaryFile(activity, localTarget)) {
            directTarget = localTarget;
        } else if (targetIsSource && target != null && StorageAccess.hasWriteAccess(activity)) {
            File candidate = activity.currentDocumentFile();
            directTarget = candidate != null && candidate.isFile() && candidate.canWrite()
                    && Util.isAllowedStorageFile(candidate) ? candidate : null;
        } else {
            directTarget = null;
        }
        activity.saving = true;
        activity.updateEditorControls();
        new Thread(() -> {
            byte[] bytes = null;
            Exception failure = null;
            boolean conflict = false;
            try {
                bytes = original.isBinary() ? binaryDraft
                        : DocumentEncoding.encode(draft, original.charset, original.originalBytes);
                if (original.isBinary() && bytes.length > activity.HEX_MAX_BYTES) {
                    throw new IOException("Binary file exceeds the editing limit");
                }
                if (!original.isBinary() && bytes.length > TextLoader.MAX_BYTES) {
                    throw new IOException("Text file exceeds the editing limit");
                }
                if (targetIsSource) {
                    if (target != null) {
                        try (InputStream input = activity.getContentResolver().openInputStream(source)) {
                            if (input == null || !Util.contentEquals(input, original.originalBytes)) {
                                conflict = true;
                            }
                        } catch (Exception readError) {
                            if (directTarget == null) throw readError;
                        }
                    }
                    if (!conflict && directTarget != null
                            && !Util.fileContentEquals(directTarget, original.originalBytes)) {
                        conflict = true;
                    }
                }
                if (!conflict) {
                    boolean wrote = false;
                    if (target != null && activity.checkUriPermission(target, Process.myPid(), Process.myUid(),
                            Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                            == PackageManager.PERMISSION_GRANTED) {
                        try (OutputStream output = activity.getContentResolver()
                                .openOutputStream(target, "rwt")) {
                            if (output == null) {
                                throw new IOException("Provider did not open the file");
                            }
                            output.write(bytes);
                            wrote = true;
                        } catch (Exception writeError) {
                            if (directTarget == null) throw writeError;
                        }
                    }
                    if (!wrote) {
                        if (directTarget == null) {
                            throw new IOException("Provider did not open the file");
                        }
                        if (!Util.fileContentEquals(directTarget, original.originalBytes)) {
                            conflict = true;
                        } else {
                            try (OutputStream output = new FileOutputStream(directTarget)) {
                                output.write(bytes);
                            }
                        }
                    }
                }
            } catch (Exception e) {
                failure = e;
            }
            final byte[] finalBytes = bytes;
            final Exception finalFailure = failure;
            final boolean finalConflict = conflict;
            activity.runOnUiThread(() -> {
                if (activity.destroyed) return;
                activity.saving = false;
                if (finalConflict) {
                    activity.updateEditorControls();
                    PillNotifications.makeText(activity, R.string.save_conflict, PillNotifications.LENGTH_LONG).show();
                    activity.notifyTodoInteractionFinished();
                } else if (finalFailure != null) {
                    activity.updateEditorControls();
                    PillNotifications.makeText(activity, activity.getString(R.string.save_failed, finalFailure.getMessage()),
                            PillNotifications.LENGTH_LONG).show();
                    activity.notifyTodoInteractionFinished();
                } else {
                    final boolean changedSinceSnapshot = original.isBinary()
                            ? !Arrays.equals(activity.draftBytes, binaryDraft)
                            : activity.editorInitialized && draft != null
                                    && !draft.equals(activity.editor.getText().toString());
                    File replacedTemporary = null;
                    if (saveAs) {
                        replacedTemporary = temporaryNewDocumentFile();
                        activity.uri = target;
                        activity.openedLocalFile = null;
                        activity.resolvedDocumentFile = null;
                        activity.displayName = DocumentSupport.sanitizeDisplayName(Util.queryDisplayName(activity, target));
                        activity.restoredConflict = false;
                        if (!activity.commentController.comments.isEmpty()) activity.persistComments();
                        if (activity.webView != null && activity.kind == Kind.MARKDOWN) {
                            activity.configureRelatedImages(activity.webView);
                        }
                    }
                    final boolean keepPreview = activity.canKeepRenderedPreview();
                    final ScrollState scrollState = keepPreview ? null : activity.captureScrollState();
                    TextLoader.Result saved = TextLoader.fromBytes(finalBytes, original.isBinary());
                    Prepared prepared = activity.prepare(activity.displayName, saved, activity.allowMarkdownPreview,
                            editableSaved, activity.allowExternalResources);
                    SyntaxHighlighter.Language detected = saved.isBinary()
                            ? SyntaxHighlighter.Language.PLAIN : SyntaxHighlighter.detect(activity.displayName);
                    activity.bind(saved, detected, saved.isBinary() ? null
                                    : activity.makeHighlightedText(detected, saved.text),
                            prepared.kind, prepared.html, editableSaved, true,
                            prepared.pdfSession, prepared.resourceRoot,
                            prepared.comicPageCount, 1, prepared.comicPageFiles,
                            saved.originalBytes == null ? null
                                    : RecentFiles.sha256Hex(saved.originalBytes));
                    if (!saved.isBinary() && selectionStart >= 0 && selectionEnd >= 0) {
                        activity.editor.setSelection(Math.min(selectionStart, activity.editor.length()),
                                Math.min(selectionEnd, activity.editor.length()));
                    }
                    if (!keepPreview) {
                        activity.restoreScrollState(scrollState);
                    }
                    if (replacedTemporary != null) {
                        RecentFiles.removeByLocalPath(activity, replacedTemporary);
                        if (replacedTemporary.isFile()) {
                            //noinspection ResultOfMethodCallIgnored
                            replacedTemporary.delete();
                        }
                        AppLog.log("FILE", "temp document deleted after save as path="
                                + replacedTemporary);
                    }
                    if (changedSinceSnapshot) {
                        // A preview action changed the draft while activity save was in
                        // flight. Keep that newer state and persist it next instead of
                        // overwriting it with the completed snapshot.
                        activity.refreshDraftPreview();
                        if (!keepPreview) activity.renderContent(false);
                        activity.updateEditorControls();
                        if ((activity.canWriteDocument(activity.uri) || temporaryNewDocumentFile() != null)
                                && !activity.restoredConflict) {
                            save(false, onSaved);
                            return;
                        }
                        activity.notifyTodoInteractionFinished();
                        return;
                    }
                    activity.updateEditorControls();
                    activity.notifyTodoInteractionFinished();
                    if (onSaved != null) onSaved.run();
                }
            });
        }, "document-save").start();
    }


    void confirmSaveChanges(Runnable action) {
        if (activity.saving || activity.loading) return;
        if (!activity.isDirty()) {
            action.run();
            return;
        }
        if (temporaryNewDocumentFile() != null) {
            save(false, action);
            return;
        }
        new AlertDialog.Builder(activity)
                .setMessage(R.string.save_changes_confirm)
                .setPositiveButton(R.string.save,
                        (d, which) -> save(false, action))
                .setNegativeButton(R.string.discard, (d, which) -> {
                    discardDraftFile();
                    action.run();
                })
                .show();
    }

    void discardDraftFile() {
        if (activity.draftFile == null) return;
        //noinspection ResultOfMethodCallIgnored
        activity.draftFile.delete();
        activity.ACTIVE_DRAFTS.remove(activity.draftFile.getAbsolutePath());
        activity.draftFile = null;
    }

}
