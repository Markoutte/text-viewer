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

/** Loads a document and prepares its preview format off the UI thread. */
final class DocumentLoader {

    private final ViewerActivity activity;

    DocumentLoader(ViewerActivity activity) {
        this.activity = activity;
    }

    void loadFile() {
        loadFile(false);
    }

    void loadFile(boolean keepReloadScroll) {
        activity.cancelRestoreScrollAnimation();
        if (!keepReloadScroll) {
            activity.documentSession.pendingReloadPosition = null;
            activity.documentSession.pendingReloadKind = null;
            activity.documentSession.pendingWebAnchorScript = null;
        }
        if ((activity.uri == null && activity.openedLocalFile == null)
                || (activity.uri != null && "file".equalsIgnoreCase(activity.uri.getScheme()))) {
            return;
        }
        activity.clearDocumentWatch();
        final int token = ++activity.documentSession.loadToken;
        activity.pendingToggleWebRatio = -1f;
        activity.pendingToggleWebAnchorJson = null;
        activity.pendingToggleWebGeneration = -1;
        activity.pendingToggleWebApplied = false;
        activity.loadedFallbackCopy = null;
        activity.loading = true;
        activity.imagePreviewController.close();
        if (activity.searchController.isVisible()) {
            activity.searchController.close();
        }
        activity.todoDocumentController.resetForNewDocument();
        activity.todoPillController.updateVisibility();
        activity.updateEditorControls();
        activity.progress.showIndicator();
        activity.showInitialProcessingTasks();
        activity.startProcessingProgressPoller();
        activity.errorBox.setVisibility(View.GONE);
        activity.verticalScroll.setVisibility(View.INVISIBLE);
        if (activity.webView != null) {
            activity.webView.setVisibility(View.GONE);
        }
        activity.editorLayout.setVisibility(View.GONE);
        activity.previewLoaded = false;
        activity.headerScrollController.webDocumentTopFreeSpacePx = 0;
        activity.banner.setVisibility(View.GONE);
        activity.titleView.setText(activity.displayName != null ? activity.displayName : activity.getString(R.string.app_name));
        activity.subtitleView.setText(R.string.loading);
        activity.subtitleView.setVisibility(View.VISIBLE);
        activity.resetHeader();

        AppLog.log("FILE", "open name=" + activity.displayName + " activity.uri=" + activity.uri
                + " local=" + activity.openedLocalFile
                + " uriPersisted=" + activity.currentUriPersisted
                + " relatedHint=" + activity.relatedDirHint
                + " storageAccess=" + StorageAccess.hasAccess(activity));
        final Uri target = activity.uri;
        final File localTarget = activity.openedLocalFile;
        final boolean allowExternalAtLoad = activity.allowExternalResources;
        final android.content.Context appContext = activity.getApplicationContext();
        final String name = activity.displayName;
        if (DocumentSupport.mightUsePreview(name)) {
            activity.contentArea.post(() -> {
                if (!activity.destroyed && activity.webView == null) activity.ensureWebView();
            });
        }
        new Thread(() -> {
            final long loadStartedAt = System.currentTimeMillis();
            Prepared prepared = null;
            Exception failure = null;
            File resolvedPath = localTarget;
            File fallbackCopy = null;
            if (target != null) {
                try {
                    boolean raster = DocumentKind.isRasterImageName(name);
                    boolean pdf = DocumentSupport.isPdfDocument(appContext, name, target);
                    boolean fb2 = DocumentKind.isFb2Name(name);
                    boolean epub = DocumentKind.isEpubName(name);
                    boolean docx = DocumentKind.isDocxName(name);
                    boolean cbz = DocumentKind.isCbzName(name) || DocumentSupport.isCbzMime(appContext, target);
                    if (cbz) {
                        resolvedPath = Util.documentFile(appContext, target);
                        if (!activity.currentUriPersisted) {
                            fallbackCopy = writeRecentCopy(appContext, target, resolvedPath,
                                    name, null);
                            AppLog.log("FILE", "fallback copy path=" + fallbackCopy
                                    + " activity.uri=" + target);
                        }
                        CbzParser.Result parsed = CbzParser.parse(appContext, target, null,
                                activity.darkTheme);
                        activity.epubResourceRoots.add(parsed.resourceRoot);
                        TextLoader.Result result = TextLoader.archiveResult(parsed.archiveSize);
                        prepared = new Prepared(result, Kind.COMIC, parsed.html, false,
                                null, parsed.resourceRoot, parsed.pageCount, parsed.pageFiles);
                    } else {
                        int maxBytes = pdf ? activity.HEX_MAX_BYTES
                                : (raster ? activity.IMAGE_MAX_BYTES
                                : (docx ? activity.DOCX_MAX_BYTES
                                : (epub ? activity.EPUB_MAX_BYTES
                                : (fb2 ? activity.FB2_MAX_BYTES : TextLoader.MAX_BYTES))));
                        AppLog.log("FILE", "load activity.uri target=" + target
                                + " name=" + name + " maxBytes=" + maxBytes
                                + " uriPersisted=" + activity.currentUriPersisted);
                        TextLoader.Result result = TextLoader.load(appContext, target,
                                maxBytes, raster || pdf);
                        AppLog.log("FILE", "activity.loaded activity.uri bytes=" + result.totalSize
                                + " truncated=" + result.truncated
                                + " binary=" + result.isBinary() + " target=" + target);
                        resolvedPath = Util.documentFile(appContext, target);
                        if (!activity.currentUriPersisted) {
                            fallbackCopy = writeRecentCopy(appContext, target, resolvedPath,
                                    name, result);
                            AppLog.log("FILE", "fallback copy path=" + fallbackCopy
                                    + " activity.uri=" + target + " truncated=" + result.truncated);
                        }
                        boolean editable = activity.canEdit(result);
                        if (pdf) {
                            int preferredPage = activity.savedPdfPageForOpen(appContext, target, null);
                            prepared = preparePdf(name, result, target, resolvedPath, editable,
                                    preferredPage);
                        } else {
                            prepared = prepare(name, result, activity.allowMarkdownPreview, editable,
                                    allowExternalAtLoad);
                        }
                    }
                } catch (Throwable e) {
                    AppLog.log("FILE", "load exception target=" + target
                            + " localTarget=" + localTarget + " error=" + e
                            + " at=" + DocumentSupport.firstStackFrame(e instanceof Exception
                            ? (Exception) e : null));
                    failure = e instanceof Exception ? (Exception) e
                            : new RuntimeException(e.toString(), e);
                }
            } else if (localTarget != null) {
                try {
                    boolean raster = DocumentKind.isRasterImageName(localTarget.getName());
                    boolean pdf = DocumentKind.isPdfName(localTarget.getName())
                            || DocumentKind.isPdfName(name);
                    boolean fb2 = DocumentKind.isFb2Name(localTarget.getName())
                            || DocumentKind.isFb2Name(name);
                    boolean epub = DocumentKind.isEpubName(localTarget.getName())
                            || DocumentKind.isEpubName(name);
                    boolean docx = DocumentKind.isDocxName(localTarget.getName())
                            || DocumentKind.isDocxName(name);
                    boolean cbz = DocumentKind.isCbzName(localTarget.getName())
                            || DocumentKind.isCbzName(name);
                    if (cbz) {
                        CbzParser.Result parsed = CbzParser.parse(appContext, null,
                                localTarget, activity.darkTheme);
                        activity.epubResourceRoots.add(parsed.resourceRoot);
                        TextLoader.Result result = TextLoader.archiveResult(parsed.archiveSize);
                        prepared = new Prepared(result, Kind.COMIC, parsed.html, false,
                                null, parsed.resourceRoot, parsed.pageCount, parsed.pageFiles);
                    } else {
                        int maxBytes = pdf ? activity.HEX_MAX_BYTES
                                : (raster ? activity.IMAGE_MAX_BYTES
                                : (docx ? activity.DOCX_MAX_BYTES
                                : (epub ? activity.EPUB_MAX_BYTES
                                : (fb2 ? activity.FB2_MAX_BYTES : TextLoader.MAX_BYTES))));
                        TextLoader.Result result = TextLoader.loadFile(localTarget,
                                maxBytes, raster || pdf);
                        boolean editable = activity.canEdit(result);
                        if (pdf) {
                            int preferredPage = activity.savedPdfPageForOpen(appContext, null, localTarget);
                            prepared = preparePdf(name, result, null, localTarget, editable,
                                    preferredPage);
                        } else {
                            prepared = prepare(name, result, activity.allowMarkdownPreview, editable,
                                    allowExternalAtLoad);
                        }
                    }
                } catch (Throwable e) {
                    AppLog.log("FILE", "load exception localTarget=" + localTarget
                            + " name=" + name + " error=" + e
                            + " at=" + DocumentSupport.firstStackFrame(e instanceof Exception
                            ? (Exception) e : null));
                    failure = e instanceof Exception ? (Exception) e
                            : new RuntimeException(e.toString(), e);
                }
            }
            final Prepared finalPrepared = prepared;
            final File finalResolvedPath = resolvedPath;
            final File finalFallbackCopy = fallbackCopy;
            final String finalRecentHash;
            if (finalPrepared != null) {
                byte[] hashBytes = null;
                if (finalPrepared.kind != Kind.COMIC
                        && finalPrepared.result != null
                        && !finalPrepared.result.truncated) {
                    hashBytes = finalPrepared.result.originalBytes != null
                            ? finalPrepared.result.originalBytes
                            : finalPrepared.result.data;
                }
                finalRecentHash = RecentFiles.computeHash(appContext, target,
                        localTarget != null ? localTarget : finalResolvedPath,
                        finalFallbackCopy, hashBytes);
            } else {
                finalRecentHash = null;
            }
            final SyntaxHighlighter.Language finalLanguage = prepared != null
                    && !prepared.result.isBinary()
                    ? SyntaxHighlighter.detect(name) : SyntaxHighlighter.Language.PLAIN;
            final CharSequence finalHighlighted = prepared != null
                    && !prepared.result.isBinary() && prepared.kind == Kind.TEXT
                    ? makeHighlightedText(finalLanguage, prepared.result.text) : null;
            final Exception finalFailure = failure;
            activity.runOnUiThread(() -> {
                if (activity.destroyed || activity.isFinishing() || token != activity.documentSession.loadToken) {
                    return;
                }
                activity.resolvedDocumentFile = finalResolvedPath;
                activity.loadedFallbackCopy = finalFallbackCopy;
                AppLog.log("FILE", "resolved target=" + target
                        + " localTarget=" + localTarget
                        + " resolvedPath=" + finalResolvedPath
                        + " fallbackCopy=" + finalFallbackCopy
                        + " relatedHint=" + activity.relatedDirHint);
                if (finalPrepared != null) {
                    AppLog.log("FILE", "activity.loaded activity.kind=" + finalPrepared.kind
                            + " bytes=" + (finalPrepared.result == null ? -1
                            : finalPrepared.result.totalSize)
                            + " loadMs=" + (System.currentTimeMillis() - loadStartedAt));
                    activity.bind(finalPrepared.result, finalLanguage, finalHighlighted,
                            finalPrepared.kind, finalPrepared.html, finalPrepared.editable,
                            false, finalPrepared.pdfSession, finalPrepared.resourceRoot,
                            finalPrepared.comicPageCount, 1, finalPrepared.comicPageFiles,
                            finalRecentHash);
                    if (target != null
                            && (finalResolvedPath == null || !finalResolvedPath.isFile())
                            && finalPrepared.kind != Kind.IMAGE
                            && StorageAccess.hasAccess(appContext)) {
                        startDocumentPathSearch(finalPrepared.result, name, target, token);
                    }
                    if (localTarget != null && isRecentFallbackCopy(localTarget)
                            && (activity.relatedDirHint == null || !activity.relatedDirHint.isDirectory())
                            && (finalPrepared.kind == Kind.MARKDOWN
                            || finalPrepared.kind == Kind.HTML)
                            && StorageAccess.hasAccess(appContext)) {
                        startLocalRelatedDirSearch(finalPrepared.result, name, localTarget, token);
                    }
                } else {
                    AppLog.log("FILE", "load failed name=" + name
                            + " target=" + target + " localTarget=" + localTarget
                            + " resolvedPath=" + finalResolvedPath
                            + " fallbackCopy=" + finalFallbackCopy
                            + " error=" + finalFailure
                            + " at=" + DocumentSupport.firstStackFrame(finalFailure));
                    activity.showError(describeFailure(finalFailure));
                }
            });
        }, "text-loader").start();
    }

    /**
     * Shared text comes from another app and is not a file the user picked.
     * Never auto-load the JavaScript Markdown preview for it: the sender
     * controls both the content and the display name used to detect the
     * activity.language.
     */
    void bindSharedText(TextLoader.Result result) {
        SyntaxHighlighter.Language detected = SyntaxHighlighter.detect(activity.displayName);
        if (detected == SyntaxHighlighter.Language.MARKDOWN) {
            detected = SyntaxHighlighter.Language.PLAIN;
        }
        activity.bind(result, detected, makeHighlightedText(detected, result.text), Kind.TEXT,
                null, activity.canEdit(result), false, null, null, 0, 1, null,
                result.originalBytes == null ? null
                        : RecentFiles.sha256Hex(result.originalBytes));
    }

    File writeRecentCopy(Context context, Uri uri, File sourceFile,
                                        String name, TextLoader.Result result) {
        if (context == null || (activity.uri == null && (sourceFile == null
                || !sourceFile.isFile()))) {
            return null;
        }
        File temp = null;
        try {
            String identity = activity.uri != null ? activity.uri.toString() : sourceFile.getAbsolutePath();
            byte[] digest = activity.sha256((identity + "|" + (name == null ? "" : name))
                    .getBytes(StandardCharsets.UTF_8));
            StringBuilder keyBuilder = new StringBuilder();
            for (int i = 0; i < Math.min(8, digest.length); i++) {
                keyBuilder.append(String.format(Locale.US, "%02x", digest[i] & 0xff));
            }
            File root = new File(context.getFilesDir(), "shared-docs");
            File dir = new File(root, keyBuilder.toString());
            if (!dir.isDirectory() && !dir.mkdirs()) return null;
            String safeName = name == null ? "document" : name;
            safeName = safeName.replace('/', '_').replace('\\', '_').trim();
            if (safeName.isEmpty() || ".".equals(safeName) || "..".equals(safeName)) {
                safeName = "document";
            }
            if (safeName.length() > 140) safeName = safeName.substring(0, 140);
            File target = new File(dir, safeName);
            temp = new File(dir, "." + safeName + ".tmp");
            byte[] bytes = null;
            if (result != null && !result.truncated) {
                bytes = result.originalBytes != null ? result.originalBytes : result.data;
            }
            if (bytes != null && bytes.length > 0) {
                if (bytes.length > activity.RECENT_COPY_MAX_BYTES) {
                    AppLog.log("FILE", "fallback copy too large activity.uri=" + activity.uri
                            + " bytes=" + bytes.length);
                    return null;
                }
                try (FileOutputStream out = new FileOutputStream(temp)) {
                    out.write(bytes);
                    out.flush();
                }
            } else {
                InputStream input = null;
                if (sourceFile != null && sourceFile.isFile()) {
                    input = new FileInputStream(sourceFile);
                } else if (activity.uri != null) {
                    input = context.getContentResolver().openInputStream(activity.uri);
                }
                if (input == null) {
                    AppLog.log("FILE", "fallback copy stream null activity.uri=" + activity.uri
                            + " source=" + sourceFile);
                    return null;
                }
                try (InputStream in = input;
                     FileOutputStream out = new FileOutputStream(temp)) {
                    byte[] buffer = new byte[32 * 1024];
                    long total = 0L;
                    int read;
                    while ((read = in.read(buffer)) != -1) {
                        total += read;
                        if (total > activity.RECENT_COPY_MAX_BYTES) {
                            AppLog.log("FILE", "fallback copy too large activity.uri=" + activity.uri
                                    + " bytes>" + activity.RECENT_COPY_MAX_BYTES);
                            //noinspection ResultOfMethodCallIgnored
                            temp.delete();
                            return null;
                        }
                        out.write(buffer, 0, read);
                    }
                    out.flush();
                }
            }
            if (target.exists()) {
                //noinspection ResultOfMethodCallIgnored
                target.delete();
            }
            if (!temp.renameTo(target)) {
                AppLog.log("FILE", "fallback copy rename failed activity.uri=" + activity.uri
                        + " temp=" + temp + " target=" + target);
                //noinspection ResultOfMethodCallIgnored
                temp.delete();
                return null;
            }
            AppLog.log("FILE", "fallback copy written path=" + target
                    + " bytes=" + target.length() + " activity.uri=" + activity.uri
                    + " source=" + (sourceFile != null && sourceFile.isFile()
                    ? "file" : "activity.uri"));
            return target;
        } catch (Exception e) {
            AppLog.log("FILE", "fallback copy failed activity.uri=" + activity.uri
                    + " name=" + name + " error=" + e);
            if (temp != null) {
                //noinspection ResultOfMethodCallIgnored
                temp.delete();
            }
            return null;
        }
    }

    void startDocumentPathSearch(final TextLoader.Result result,
                                         final String name, final Uri target,
                                         final int token) {
        final byte[] expected = result.originalBytes;
        if (expected == null) return;
        AppLog.log("FILE", "pathSearch start name=" + name + " target=" + target
                + " bytes=" + expected.length);
        new Thread(() -> {
            File found = Util.searchExternalStorageForDocument(name, expected);
            AppLog.log("FILE", "pathSearch result name=" + name + " found=" + found);
            if (found == null) return;
            activity.runOnUiThread(() -> {
                if (activity.destroyed || token != activity.documentSession.loadToken || activity.uri == null || !activity.uri.equals(target)) {
                    AppLog.log("FILE", "pathSearch ignored token/activity.uri mismatch name=" + name);
                    return;
                }
                if (activity.resolvedDocumentFile != null && activity.resolvedDocumentFile.isFile()) return;
                activity.resolvedDocumentFile = found;
                RecentFiles.updateUriLocation(activity, target, found);
                activity.rebaseDocumentWatchOnResolvedFile(found);
                if (activity.webView == null) return;
                if (activity.kind == Kind.MARKDOWN) {
                    activity.refreshRelatedImages(activity.webView);
                } else if (activity.kind == Kind.HTML) {
                    activity.previewLoaded = false;
                    activity.renderContent(false);
                }
            });
        }, "document-path-search").start();
    }

    boolean isRecentFallbackCopy(File file) {
        if (file == null) return false;
        try {
            File root = new File(activity.getFilesDir(), "shared-docs").getCanonicalFile();
            String path = file.getCanonicalPath();
            return path.startsWith(root.getPath() + File.separator);
        } catch (Exception ignored) {
            return false;
        }
    }

    void startLocalRelatedDirSearch(final TextLoader.Result result,
                                            final String name, final File localFile,
                                            final int token) {
        if (result == null || result.originalBytes == null) return;
        AppLog.log("FILE", "localDirSearch start name=" + name
                + " localCopy=" + localFile + " hint=" + activity.relatedDirHint
                + " bytes=" + result.originalBytes.length);
        new Thread(() -> {
            File found = Util.searchExternalStorageForDocument(name, result.originalBytes);
            AppLog.log("FILE", "localDirSearch result name=" + name + " found=" + found);
            if (found == null) return;
            final File original = found;
            activity.runOnUiThread(() -> {
                if (activity.destroyed || token != activity.documentSession.loadToken) return;
                if (activity.openedLocalFile == null || !activity.openedLocalFile.equals(localFile)) return;
                File parent = original.getParentFile();
                if (parent == null || !parent.isDirectory() || !parent.canRead()) return;
                activity.relatedDirHint = parent;
                AppLog.log("FILE", "localDirSearch applied hint=" + parent);
                RecentFiles.updateLocalCopy(activity, localFile, original,
                        parent.getAbsolutePath());
                if (activity.kind == Kind.MARKDOWN && activity.webView != null) {
                    activity.refreshRelatedImages(activity.webView);
                } else if (activity.kind == Kind.HTML) {
                    activity.previewLoaded = false;
                    activity.renderContent(false);
                }
            });
        }, "local-related-dir-search").start();
    }

    CharSequence makeHighlightedText(SyntaxHighlighter.Language target,
                                             String text) {
        if (target == SyntaxHighlighter.Language.PLAIN || activity.palette == null
                || text == null || text.length() > SyntaxHighlighter.MAX_HIGHLIGHT_CHARS) {
            return null;
        }
        try {
            return SyntaxHighlighter.highlight(text, target, activity.palette);
        } catch (Exception ignored) {
            return null;
        }
    }

    /** Picks the preview for a activity.loaded file. Runs on the loader thread. */
    Prepared prepare(String name, TextLoader.Result result, boolean allowPreview,
                             boolean editable, boolean allowExternalPreview) {
        try {
            if (result.isBinary()) {
                if (DocumentKind.isDocxName(name)) {
                    try {
                        return prepareDocx(result);
                    } catch (Exception ignored) {
                        return prepareBinary(name, result, editable);
                    }
                }
                if (DocumentKind.isEpubName(name)) {
                    try {
                        return prepareEpub(result);
                    } catch (Exception ignored) {
                        return prepareBinary(name, result, editable);
                    }
                }
                return prepareBinary(name, result, editable);
            }
            if (DocumentKind.isFb2Name(name) && !result.truncated) {
                try {
                    return new Prepared(result, Kind.FB2,
                            Fb2Parser.toHtml(result.text, activity.darkTheme), false);
                } catch (Exception ignored) {
                    // Fall through to plain text for malformed FB2.
                }
            }
            if (DocumentKind.isRtfName(name) && !result.truncated) {
                try {
                    byte[] raw = result.originalBytes != null
                            ? result.originalBytes
                            : result.text.getBytes(StandardCharsets.ISO_8859_1);
                    String content = RtfParser.parseContent(raw);
                    return new Prepared(result, Kind.RTF,
                            PreviewHtml.rtf(content, activity.darkTheme), false);
                } catch (Exception ignored) {
                    // Fall through to plain text for malformed RTF.
                }
            }
            if (!allowPreview || result.text.length() > SyntaxHighlighter.MAX_HIGHLIGHT_CHARS) {
                return new Prepared(result, Kind.TEXT, null, editable);
            }
            if (DocumentKind.isSvgName(name) && !result.truncated) {
                byte[] svg = result.text.getBytes(java.nio.charset.StandardCharsets.UTF_8);
                return new Prepared(result, Kind.IMAGE,
                        PreviewHtml.image(svg, "image/svg+xml", activity.darkTheme), editable);
            }
            if (DocumentKind.isTodoName(name)) {
                return new Prepared(result, Kind.TODO,
                        PreviewHtml.todo(result.text, activity.darkTheme, editable), editable);
            }
            if (DocumentKind.isHtmlName(name) && !result.truncated) {
                return new Prepared(result, Kind.HTML, result.text, editable);
            }
            if (DocumentKind.isDotName(name) && !result.truncated) {
                return new Prepared(result, Kind.DOT,
                        PreviewHtml.dot(result.text, activity.darkTheme), editable);
            }
            if (DocumentKind.isCsvName(name) && !result.truncated) {
                return new Prepared(result, Kind.CSV,
                        PreviewHtml.csv(result.text, activity.darkTheme,
                                DocumentKind.isTsvName(name)), editable);
            }
            if (SyntaxHighlighter.detect(name) == SyntaxHighlighter.Language.MARKDOWN) {
                return new Prepared(result, Kind.MARKDOWN,
                        PreviewHtml.markdown(result.text, activity.darkTheme, editable,
                                allowExternalPreview), editable);
            }
        } catch (Exception ignored) {
            // Fall back to the plain text view below.
        }
        return new Prepared(result, Kind.TEXT, null, editable);
    }

    Prepared preparePdf(String name, TextLoader.Result result, Uri sourceUri,
                                File sourceFile, boolean editable, int preferredPage) {
        try {
            byte[] data = null;
            if (!result.truncated && result.data != null
                    && result.data.length <= activity.HEX_MAX_BYTES) {
                data = result.data;
            }
            String cacheKey = DocumentSupport.documentKeyForOpen(sourceUri, sourceFile);
            String cacheFingerprint = DocumentSupport.pdfSourceFingerprint(result, sourceFile);
            PdfPreview.Result rendered = PdfPreview.renderHtml(
                    activity.getApplicationContext(), data, sourceUri, sourceFile, activity.darkTheme,
                    preferredPage, cacheKey, name, cacheFingerprint);
            return new Prepared(result, Kind.PDF, rendered.html, editable,
                    rendered.session);
        } catch (Throwable failure) {
            String message = activity.getApplicationContext().getString(R.string.pdf_render_failed);
            String detail = failure.getMessage();
            if ((detail == null || detail.trim().isEmpty())
                    && failure instanceof OutOfMemoryError) {
                detail = "out of memory";
            }
            if (detail != null && !detail.trim().isEmpty()) {
                message += ": " + detail;
            }
            return new Prepared(result, Kind.PDF,
                    PreviewHtml.pdfError(message, activity.darkTheme), editable);
        }
    }

    Prepared prepareDocx(TextLoader.Result result) throws Exception {
        if (result.data == null || result.truncated) {
            throw new IOException("DOCX is incomplete");
        }
        DocxParser.Result parsed = DocxParser.parse(result.data, activity.darkTheme);
        TextLoader.Result decoded = TextLoader.fromSharedText(parsed.plainText, null);
        return new Prepared(decoded, Kind.DOCX, parsed.html, false);
    }

    Prepared prepareEpub(TextLoader.Result result) throws Exception {
        if (result.data == null || result.truncated) {
            throw new IOException("EPUB is incomplete");
        }
        AppLog.log("EPUB", "prepare start bytes=" + result.data.length);
        long startedAt = SystemClock.uptimeMillis();
        EpubParser.Result parsed;
        try {
            parsed = EpubParser.parse(
                    activity.getApplicationContext(), result.data, activity.darkTheme);
        } catch (Exception e) {
            AppLog.log("EPUB", "prepare failed ms="
                    + (SystemClock.uptimeMillis() - startedAt) + " error=" + e);
            throw e;
        }
        activity.epubResourceRoots.add(parsed.resourceRoot);
        TextLoader.Result decoded = TextLoader.fromSharedText(parsed.plainText, null);
        AppLog.log("EPUB", "prepare done ms="
                + (SystemClock.uptimeMillis() - startedAt)
                + " htmlLen=" + (parsed.html == null ? -1 : parsed.html.length())
                + " plainLen=" + (parsed.plainText == null ? -1 : parsed.plainText.length())
                + " resourceRoot=" + parsed.resourceRoot);
        return new Prepared(decoded, Kind.EPUB, parsed.html, false, null,
                parsed.resourceRoot);
    }

    Prepared prepareBinary(String name, TextLoader.Result result, boolean editable) {
        if (DocumentKind.isPdfName(name)) {
            return preparePdf(name, result, null, null, editable, 0);
        }
        byte[] data = result.data;
        if (!result.truncated) {
            String mime = DocumentKind.sniffImageMime(data);
            if (mime == null && name != null && name.toLowerCase(java.util.Locale.US)
                    .endsWith(".ico")) {
                mime = "image/x-icon";
            }
            if (mime != null) {
                return new Prepared(result, Kind.IMAGE,
                        PreviewHtml.image(data, mime, activity.darkTheme), editable);
            }
        }
        boolean truncated = result.truncated || data.length > activity.HEX_MAX_BYTES;
        if (data.length > activity.HEX_MAX_BYTES) {
            data = java.util.Arrays.copyOf(data, activity.HEX_MAX_BYTES);
        }
        TextLoader.Result capped = TextLoader.binaryResult(data, truncated);
        return new Prepared(capped, Kind.HEX, PreviewHtml.hex(data, data.length, activity.darkTheme),
                editable);
    }

    String describeFailure(Exception failure) {
        String message = failure != null ? failure.getMessage() : null;
        if (failure instanceof SecurityException) {
            return (message != null && !message.trim().isEmpty()
                    ? message : activity.getString(R.string.error_read_failed))
                    + "\n\n" + activity.getString(R.string.error_permission);
        }
        if (message == null || message.trim().isEmpty()) {
            return activity.getString(R.string.error_read_failed);
        }
        if (message.startsWith("Unsupported file location")) {
            return activity.getString(R.string.error_unsupported_location);
        }
        if (message.startsWith("No file was supplied")) {
            return activity.getString(R.string.error_no_file);
        }
        if (message.startsWith("The file could not be opened")
                || message.startsWith("The file could not be read")) {
            return activity.getString(R.string.error_read_failed);
        }
        return message;
    }

    boolean canKeepRenderedPreview() {
        return activity.previewLoaded && activity.webView != null
                && activity.webView.getVisibility() == View.VISIBLE
                && (activity.isPreviewActive() || activity.isHexEditing());
    }

}
