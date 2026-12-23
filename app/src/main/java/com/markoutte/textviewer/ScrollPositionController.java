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

/** ScrollPositionController controller. */
final class ScrollPositionController {

    private final ViewerActivity activity;

    ScrollPositionController(ViewerActivity activity) {
        this.activity = activity;
    }

    void requestReload() {
        if (activity.loading || activity.saving) return;
        activity.saveReadingPosition();
        final ScrollState fallback = captureReloadScrollState();
        final ReloadPosition basePosition = captureReloadPosition(fallback, null);
        final boolean captureWebAnchor = fallback != null && fallback.mode == 1
                && activity.webView != null && (activity.isPreviewActive() || activity.isHexEditing());
        final int capturedLoadToken = activity.documentSession.loadToken;
        final String[] capturedAnchor = {null};
        final Runnable proceed = () -> {
            if (activity.destroyed) return;
            final ReloadPosition position = basePosition == null ? null
                    : basePosition.withWebAnchor(capturedAnchor[0]);
            activity.confirmSaveChanges(() -> {
                activity.documentSession.pendingReloadKind = activity.kind;
                activity.documentSession.pendingReloadPosition = position;
                activity.restoredConflict = false;
                activity.loadFile(true);
            });
        };
        if (captureWebAnchor) {
            activity.webView.evaluateJavascript(ReloadAnchorScripts.CAPTURE, value -> {
                if (activity.destroyed || capturedLoadToken != activity.documentSession.loadToken) return;
                capturedAnchor[0] = DocumentSupport.decodeEvaluateString(value);
                proceed.run();
            });
        } else {
            proceed.run();
        }
    }

    ScrollState captureReloadScrollState() {
        if (activity.loaded == null) return null;
        // A standalone image preview uses WebView zoom/pan state that is not
        // preserved across a reload, so restoring pixel offsets is misleading.
        if (activity.kind == Kind.IMAGE && !activity.isHexEditing()) return null;
        ScrollState state = captureScrollState();
        if (state.mode == 2 && !activity.showsTextEditor()) return null;
        if (state.mode == 1 && !(activity.isPreviewActive() || activity.isHexEditing())) return null;
        return state;
    }

    ReloadPosition captureReloadPosition(ScrollState fallback,
                                                 String webAnchorJson) {
        if (fallback == null) return null;
        String snippet = null;
        int oldOffset = 0;
        int oldLength = 0;
        int lineDelta = 0;
        if (fallback.mode == 0 || fallback.mode == 2) {
            TextView view = fallback.mode == 2 ? activity.editor : activity.contentView;
            Layout layout = view.getLayout();
            CharSequence content = view.getText();
            if (layout != null && content != null && content.length() > 0) {
                int textTop = fallback.mode == 2
                        ? view.getTotalPaddingTop()
                        : activity.horizontalScroll.getTop() + activity.contentView.getTop()
                                + activity.contentView.getTotalPaddingTop();
                int layoutY = fallback.y - textTop;
                int layoutHeight = Math.max(1, layout.getHeight());
                int line = layout.getLineForVertical(
                        Math.max(0, Math.min(layoutHeight - 1, layoutY)));
                int lineCount = layout.getLineCount();
                for (int candidateLine = line;
                     candidateLine < Math.min(lineCount, line + 6); candidateLine++) {
                    int start = layout.getLineStart(candidateLine);
                    int end = layout.getLineEnd(candidateLine);
                    if (end <= start) continue;
                    String raw = content.subSequence(start, end).toString();
                    int lead = 0;
                    while (lead < raw.length() && Character.isWhitespace(raw.charAt(lead))) {
                        lead++;
                    }
                    String trimmed = raw.trim();
                    if (trimmed.length() < 2) continue;
                    if (trimmed.length() > 240) trimmed = trimmed.substring(0, 240);
                    snippet = trimmed;
                    oldOffset = start + lead;
                    oldLength = content.length();
                    lineDelta = layoutY - layout.getLineTop(candidateLine);
                    break;
                }
            }
        }
        return new ReloadPosition(fallback, snippet, oldOffset, oldLength,
                lineDelta, webAnchorJson);
    }

    void logEpubDiagnostics(final ObservableWebView target, final String stage,
                                    final int generation) {
        if (target == null || activity.destroyed) return;
        try {
            target.evaluateJavascript(ReloadAnchorScripts.DIAGNOSTICS, value -> {
                if (activity.destroyed) return;
                String data = DocumentSupport.decodeEvaluateString(value);
                if (data == null) data = value;
                AppLog.log("EPUB", "diag " + stage + " kind=" + activity.kind
                        + " gen=" + generation + "/" + activity.documentSession.restoreScrollGeneration
                        + " currentView=" + (activity.webView == target)
                        + " previewReady=" + activity.previewPageReady
                        + " data=" + data);
            });
        } catch (Exception e) {
            AppLog.log("EPUB", "diag " + stage + " error=" + e);
        }
    }

    void logEpubScroll(ObservableWebView view, int scrollY) {
        if (activity.kind != Kind.EPUB || view == null || activity.destroyed) return;
        long now = SystemClock.uptimeMillis();
        if (activity.lastEpubScrollLogAt > 0 && now - activity.lastEpubScrollLogAt < 100L) return;
        if (scrollY == activity.lastEpubScrollLogY && now - activity.lastEpubScrollLogAt < 400L) return;
        activity.lastEpubScrollLogAt = now;
        activity.lastEpubScrollLogY = scrollY;
        AppLog.log("EPUB", "scroll y=" + scrollY
                + " range=" + view.contentScrollRange()
                + " extent=" + view.contentScrollExtent()
                + " offset=" + view.contentScrollOffset()
                + " user=" + view.isUserScrollActive()
                + " restoring=" + activity.headerScrollController.suppressHeaderDuringPositionRestore
                + " pendingAnchor=" + (activity.documentSession.pendingWebAnchorScript != null)
                + " pendingScroll=" + activity.documentSession.pendingWebScroll
                + " smooth=" + activity.documentSession.smoothWebRestoreActive
                + " generation=" + activity.documentSession.restoreScrollGeneration);
    }

    static int savedPdfPageForOpen(Context context, Uri target, File localFile) {
        String key = DocumentSupport.documentKeyForOpen(target, localFile);
        if (key == null) return 0;
        try {
            ReloadPosition saved = ReloadPositionCodec.parse(
                    CommentStore.loadDocumentPosition(context, key));
            return saved == null ? 0 : DocumentSupport.pdfPageFromWebAnchor(saved.webAnchorJson);
        } catch (Exception ignored) {
            return 0;
        }
    }

    void prewarmPdfPage(int page) {
        final PdfPreview.Session session = activity.pdfSession;
        if (session == null || page <= 0) return;
        session.setPriorityPage(page - 1);
        new Thread(() -> {
            try {
                session.pageFile(page);
            } catch (Throwable ignored) {
                // The WebView request will retry rendering if needed.
            }
        }, "pdf-page-prewarm").start();
    }

    void ensureEditorInitialized() {
        if (activity.editorInitialized) return;
        activity.editorInitialized = true;
        if (activity.savedEditorText == null) return;
        boolean previousHistory = activity.historyEnabled;
        activity.historyEnabled = false;
        activity.settingEditor = true;
        activity.editor.setText(activity.savedEditorText);
        activity.settingEditor = false;
        activity.historyEnabled = true;
        if (!previousHistory) clearHistory();
        activity.applyEditorHighlight(null);
        activity.scheduleEditorHighlight();
        if (!activity.commentController.comments.isEmpty()) {
            activity.reconcileComments(activity.editor.getText().toString());
        }
    }

    void clearHistory() {
        activity.textUndoStack.clear();
        activity.textRedoStack.clear();
        activity.hexUndoStack.clear();
        activity.hexRedoStack.clear();
        activity.pendingHistoryBefore = null;
    }

    ScrollState captureScrollState() {
        if (activity.webView != null && activity.webView.getVisibility() == View.VISIBLE
                && (activity.isPreviewActive() || activity.isHexEditing())) {
            return new ScrollState(1, activity.webView.getScrollX(), activity.webView.getScrollY());
        }
        if (activity.editorLayout != null && activity.editorLayout.getVisibility() == View.VISIBLE
                && activity.showsTextEditor()) {
            return new ScrollState(2, activity.editor.getScrollX(), activity.editor.getScrollY());
        }
        return new ScrollState(0, activity.horizontalScroll.getScrollX(), activity.verticalScroll.getScrollY());
    }

    static int restoreScrollDuration(int distance) {
        return Math.min(650, Math.max(360, 320 + Math.abs(distance) / 10));
    }

    void applyRestoreScroll(int mode, int x, int y) {
        if (mode == 1) {
            if (activity.webView != null) activity.webView.scrollTo(x, y);
        } else if (mode == 2) {
            if (activity.editor != null) activity.editor.scrollTo(x, y);
        } else {
            if (activity.horizontalScroll != null) activity.horizontalScroll.scrollTo(x, 0);
            if (activity.verticalScroll != null) activity.verticalScroll.scrollTo(0, y);
        }
    }

    void animateRestoreScroll(final ScrollState target, int duration) {
        if (target == null) return;
        ValueAnimator old = activity.restoreScrollAnimator;
        activity.restoreScrollAnimator = null;
        if (old != null) old.cancel();
        final int mode = target.mode;
        int startX;
        int startY;
        if (mode == 1) {
            if (activity.webView == null || !(activity.isPreviewActive() || activity.isHexEditing())) return;
            startX = activity.webView.getScrollX();
            startY = activity.webView.getScrollY();
        } else if (mode == 2) {
            if (activity.editor == null || !activity.showsTextEditor()) return;
            startX = activity.editor.getScrollX();
            startY = activity.editor.getScrollY();
        } else {
            if (activity.showsTextEditor() || activity.isPreviewActive() || activity.isHexEditing()) return;
            startX = activity.horizontalScroll.getScrollX();
            startY = activity.verticalScroll.getScrollY();
        }
        final int targetX = target.x;
        final int targetY = target.y;
        if (Math.abs(targetX - startX) <= 1 && Math.abs(targetY - startY) <= 1) {
            applyRestoreScroll(mode, targetX, targetY);
            return;
        }
        final ValueAnimator animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(Math.max(120, duration));
        animator.setInterpolator(new DecelerateInterpolator());
        animator.addUpdateListener(animation -> {
            float t = (Float) animation.getAnimatedValue();
            applyRestoreScroll(mode,
                    Math.round(startX + (targetX - startX) * t),
                    Math.round(startY + (targetY - startY) * t));
        });
        animator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                if (activity.restoreScrollAnimator != animator) return;
                activity.restoreScrollAnimator = null;
                applyRestoreScroll(mode, targetX, targetY);
            }
        });
        activity.restoreScrollAnimator = animator;
        animator.start();
    }

    void cancelEpubPageScrollAnimation() {
        ValueAnimator animator = activity.epubPageScrollAnimator;
        activity.epubPageScrollAnimator = null;
        if (animator != null) animator.cancel();
    }

    void cancelRestoreScrollAnimation() {
        cancelEpubPageScrollAnimation();
        activity.documentSession.restoreScrollGeneration++;
        activity.documentSession.pendingWebScroll = false;
        activity.documentSession.pendingWebScrollSmooth = false;
        activity.documentSession.pendingWebAnchorScript = null;
        activity.documentSession.pendingEpubRestorePosition = null;
        activity.documentSession.pendingEpubRestoreSmooth = false;
        activity.documentSession.pendingEpubRestoreLayoutReady = false;
        ValueAnimator animator = activity.restoreScrollAnimator;
        activity.restoreScrollAnimator = null;
        if (animator != null) animator.cancel();
        if (activity.webView != null && (activity.isPreviewActive() || activity.isHexEditing())) {
            try {
                activity.webView.evaluateJavascript(
                        "(function(){var s=window.__appRestoreScrollState;"
                                + "if(s){s.active=false;if(s.raf)cancelAnimationFrame(s.raf);}"
                                + "window.__appRestoreScrollState=null;})()", null);
            } catch (Exception ignored) {
                // The page may already be gone.
            }
        }
        activity.documentSession.smoothWebRestoreActive = false;
    }

    void scheduleSmoothRestoreScroll(final ScrollState state, final int attempts,
                                             final int generation) {
        if (state == null || activity.destroyed || generation != activity.documentSession.restoreScrollGeneration) return;
        final int mode = state.mode;
        final View targetView = mode == 2 ? activity.editor : activity.verticalScroll;
        final Runnable start = () -> {
            if (activity.destroyed || activity.loaded == null || generation != activity.documentSession.restoreScrollGeneration) return;
            if (mode == 2 && !activity.showsTextEditor()) return;
            if (mode == 0 && (activity.showsTextEditor() || activity.isPreviewActive() || activity.isHexEditing())) return;
            boolean ready = mode == 2
                    ? activity.editor.getLayout() != null
                    : activity.contentView.getLayout() != null;
            if (!ready && attempts < 12) {
                targetView.postDelayed(
                        () -> scheduleSmoothRestoreScroll(state, attempts + 1, generation), 50L);
                return;
            }
            if (!ready) {
                applyRestoreScroll(mode, state.x, state.y);
                return;
            }
            int startY = mode == 2 ? activity.editor.getScrollY() : activity.verticalScroll.getScrollY();
            int targetY = state.y;
            if (mode == 2 && activity.editor.getLayout() != null) {
                int maxY = Math.max(0, activity.editor.getLayout().getHeight()
                        + activity.editor.getTotalPaddingTop() + activity.editor.getTotalPaddingBottom()
                        - activity.editor.getHeight());
                targetY = Math.max(0, Math.min(maxY, targetY));
            }
            animateRestoreScroll(new ScrollState(mode, state.x, targetY),
                    restoreScrollDuration(targetY - startY));
        };
        targetView.postDelayed(start, 60L);
    }

    void restoreScrollState(final ScrollState state) {
        restoreScrollState(state, false);
    }

    void restoreScrollState(final ScrollState state, final boolean smooth) {
        activity.clearDocumentUserScrollState();
        if (state == null) return;
        if (smooth && state.mode != 1) {
            scheduleSmoothRestoreScroll(state, 0, activity.documentSession.restoreScrollGeneration);
            return;
        }
        if (!smooth && isLargeDocument() && state.mode != 1) {
            applyScrollStateInstant(state);
            return;
        }
        if (state.mode == 1) {
            if (activity.webView == null) return;
            activity.documentSession.pendingWebScrollX = state.x;
            activity.documentSession.pendingWebScrollY = state.y;
            activity.documentSession.pendingWebScroll = true;
            activity.documentSession.pendingWebScrollSmooth = smooth;
            if (smooth) {
                activity.documentSession.smoothWebRestoreActive = true;
                final int generation = activity.documentSession.restoreScrollGeneration;
                Runnable applySmooth = () -> {
                    if (generation != activity.documentSession.restoreScrollGeneration) return;
                    activity.applyPendingWebScroll();
                };
                activity.webView.post(applySmooth);
                activity.webView.postDelayed(applySmooth, 80L);
                activity.webView.postDelayed(applySmooth, 250L);
                activity.webView.postDelayed(() -> {
                    if (generation != activity.documentSession.restoreScrollGeneration) return;
                    if (!activity.documentSession.pendingWebScrollSmooth) return;
                    activity.applyPendingWebScroll();
                    if (activity.previewPageReady) {
                        activity.documentSession.pendingWebScroll = false;
                        activity.documentSession.pendingWebScrollSmooth = false;
                    }
                }, 800L);
            } else {
                final int generation = activity.documentSession.restoreScrollGeneration;
                Runnable apply = () -> {
                    if (generation != activity.documentSession.restoreScrollGeneration) return;
                    activity.applyPendingWebScroll();
                };
                activity.webView.post(apply);
                activity.webView.postDelayed(apply, 80L);
                activity.webView.postDelayed(apply, 250L);
                activity.webView.postDelayed(() -> {
                    if (generation != activity.documentSession.restoreScrollGeneration) return;
                    activity.applyPendingWebScroll();
                    activity.documentSession.pendingWebScroll = false;
                    activity.documentSession.pendingWebScrollSmooth = false;
                }, 800L);
            }
        } else if (state.mode == 2) {
            final int generation = activity.documentSession.restoreScrollGeneration;
            Runnable apply = () -> {
                if (generation != activity.documentSession.restoreScrollGeneration) return;
                if (activity.editorLayout != null && activity.editorLayout.getVisibility() == View.VISIBLE) {
                    activity.editor.scrollTo(state.x, state.y);
                }
            };
            activity.editor.post(apply);
            activity.editor.postDelayed(apply, 120L);
        } else {
            final int generation = activity.documentSession.restoreScrollGeneration;
            Runnable apply = () -> {
                if (generation != activity.documentSession.restoreScrollGeneration) return;
                activity.horizontalScroll.scrollTo(state.x, 0);
                activity.verticalScroll.scrollTo(0, state.y);
            };
            activity.verticalScroll.post(apply);
            activity.verticalScroll.postDelayed(apply, 120L);
        }
    }

    boolean isLargeDocument() {
        return activity.loaded != null && activity.loaded.lines > 1000;
    }

    void applyWebInstantScrollFlag() {
        if (activity.webView == null) return;
        try {
            activity.webView.evaluateJavascript(
                    "window.__appInstantScroll="
                            + (isLargeDocument() ? "true" : "false") + ";", null);
        } catch (Exception ignored) {
            // The page may already be gone.
        }
    }

    void applyScrollStateInstant(final ScrollState state) {
        if (state == null) return;
        final int mode = state.mode;
        if (mode == 1) {
            if (activity.webView != null) activity.webView.scrollTo(state.x, state.y);
            return;
        }
        final int generation = activity.documentSession.restoreScrollGeneration;
        final int[] attempts = {0};
        final View targetView = mode == 2 ? activity.editor : activity.verticalScroll;
        final Runnable[] task = new Runnable[1];
        task[0] = () -> {
            if (activity.destroyed || activity.loaded == null || generation != activity.documentSession.restoreScrollGeneration) return;
            if (mode == 2 && !activity.showsTextEditor()) return;
            if (mode == 0 && (activity.showsTextEditor() || activity.isPreviewActive() || activity.isHexEditing())) return;
            boolean ready = mode == 2
                    ? activity.editor.getLayout() != null
                    : activity.contentView.getLayout() != null;
            if (!ready && attempts[0]++ < 20) {
                targetView.post(task[0]);
                return;
            }
            int targetY = state.y;
            if (mode == 2 && activity.editor.getLayout() != null) {
                int maxY = Math.max(0, activity.editor.getLayout().getHeight()
                        + activity.editor.getTotalPaddingTop() + activity.editor.getTotalPaddingBottom()
                        - activity.editor.getHeight());
                targetY = Math.max(0, Math.min(maxY, targetY));
            }
            applyRestoreScroll(mode, state.x, targetY);
        };
        targetView.post(task[0]);
    }

    void applyReloadTextAnchorInstant(final ReloadPosition position,
                                              final TextView view) {
        if (position == null || position.fallback == null) return;
        final int mode = position.fallback.mode;
        final int generation = activity.documentSession.restoreScrollGeneration;
        final int[] attempts = {0};
        final Runnable[] task = new Runnable[1];
        task[0] = () -> {
            if (activity.destroyed || activity.loaded == null || generation != activity.documentSession.restoreScrollGeneration) return;
            if (mode == 2 && !activity.showsTextEditor()) return;
            if (mode == 0 && (activity.showsTextEditor() || activity.isPreviewActive() || activity.isHexEditing())) return;
            if (view.getLayout() == null || view.getText() == null) {
                if (attempts[0]++ < 20) {
                    view.post(task[0]);
                } else {
                    applyRestoreScroll(mode, position.fallback.x, position.fallback.y);
                }
                return;
            }
            int targetY = activity.resolveReloadTextTarget(position, view);
            applyRestoreScroll(mode, position.fallback.x, targetY);
        };
        view.post(task[0]);
    }

    void scrollDocumentToTop() {
        if (activity.loaded == null || activity.loading) return;
        activity.clearDocumentUserScrollState();
        cancelRestoreScrollAnimation();
        activity.documentSession.pendingWebScroll = false;
        activity.documentSession.pendingWebScrollSmooth = false;
        activity.documentSession.pendingWebAnchorScript = null;
        activity.headerScrollController.suppressHeaderDuringPositionRestore = false;
        if (activity.contentArea != null) activity.contentArea.removeCallbacks(activity.headerScrollController.endHeaderRestoreRunnable);
        if (activity.headerScrollController.headerHidden) activity.showHeader();
        boolean large = isLargeDocument();
        if (activity.webView != null && activity.webView.getVisibility() == View.VISIBLE) {
            if (large) {
                activity.webView.scrollTo(0, 0);
                try {
                    activity.webView.evaluateJavascript(
                            "(function(){var s=window.__appRestoreScrollState;"
                                    + "if(s){s.active=false;if(s.raf)cancelAnimationFrame(s.raf);}"
                                    + "window.__appRestoreScrollState=null;window.scrollTo(0,0);"
                                    + "if(document.documentElement)document.documentElement.scrollTop=0;"
                                    + "if(document.body)document.body.scrollTop=0;"
                                    + "return true;})()", null);
                } catch (Exception ignored) {
                    // The page may already be gone.
                }
            } else {
                activity.documentSession.smoothWebRestoreActive = true;
                try {
                    activity.webView.evaluateJavascript(
                            ReloadAnchorScripts.smoothScrollTo(0, 0), null);
                } catch (Exception ignored) {
                    activity.webView.scrollTo(0, 0);
                }
            }
        } else if (activity.showsTextEditor()) {
            if (large) {
                activity.editor.scrollTo(0, 0);
            } else {
                int startY = activity.editor.getScrollY();
                int duration = restoreScrollDuration(startY);
                animateRestoreScroll(new ScrollState(2, 0, 0), duration);
            }
        } else {
            if (large) {
                if (activity.horizontalScroll != null) activity.horizontalScroll.scrollTo(0, 0);
                if (activity.verticalScroll != null) activity.verticalScroll.scrollTo(0, 0);
            } else {
                int startY = activity.verticalScroll != null ? activity.verticalScroll.getScrollY() : 0;
                int duration = restoreScrollDuration(startY);
                animateRestoreScroll(new ScrollState(0, 0, 0), duration);
            }
        }
        activity.headerScrollController.lastScrollY = 0;
        activity.headerScrollController.scrollDownAmount = 0;
        activity.headerScrollController.scrollUpAmount = 0;
    }

}
