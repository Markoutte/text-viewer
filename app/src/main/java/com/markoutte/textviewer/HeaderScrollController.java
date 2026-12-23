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

/** Header visibility, root insets, scroll-collapse and PDF pinch behavior. */
final class HeaderScrollController {

    private final ViewerActivity activity;
    boolean toolbarTapCandidate;
    float toolbarTapDownX;
    float toolbarTapDownY;
    long toolbarTapDownTime;
    volatile Runnable pendingToolbarTapToggle;
    volatile double headerVisibleCssHeight = 64d;
    volatile int toolbarTapGeneration;

    int headerFullHeight;
    boolean headerHidden;
    boolean statusBarHidden;
    int webDocumentTopFreeSpacePx;

    int loggedInsetLeft = Integer.MIN_VALUE;
    int loggedInsetTop = Integer.MIN_VALUE;
    int loggedInsetRight = Integer.MIN_VALUE;
    int loggedInsetBottom = Integer.MIN_VALUE;
    int loggedInsetIme = Integer.MIN_VALUE;
    int insetLeft;
    int insetTop;
    int insetRight;
    int insetBottom;
    int insetIme;
    int appliedPadLeft = -1;
    int appliedPadTop = -1;
    int appliedPadRight = -1;
    int appliedPadBottom = -1;
    boolean loggedStatusVisible;

    boolean suppressHeaderDuringPositionRestore;
    boolean suppressHeaderDuringFontSettings;
    int headerCollapseOffset;
    int baseHeaderPaddingTop;
    int headerTrayInset;
    final List<View> headerIconViews = new ArrayList<>();
    float headerIconAlpha = 1f;
    final Runnable endHeaderRestoreRunnable = () -> {
        suppressHeaderDuringPositionRestore = false;
        lastScrollY = -1;
        scrollDownAmount = 0;
        scrollUpAmount = 0;
    };
    final Runnable endFontSettingsHeaderSuppression = () -> {
        suppressHeaderDuringFontSettings = false;
        lastScrollY = -1;
        scrollDownAmount = 0;
        scrollUpAmount = 0;
    };
    ValueAnimator headerAnimator;
    int lastScrollY = -1;

    int scrollDownAmount;
    int scrollUpAmount;
    boolean pdfPinchActive;
    float pdfZoomHeaderRemainder;
    float pdfPinchLastDistance;
    int pdfPinchPointerId0 = MotionEvent.INVALID_POINTER_ID;
    int pdfPinchPointerId1 = MotionEvent.INVALID_POINTER_ID;

    HeaderScrollController(ViewerActivity activity) {
        this.activity = activity;
    }

    int dp(int value) {
        return activity.dp(value);
    }

    void applyRootInsetsPadding(View root) {
        if (root == null) return;
        int padLeft = insetLeft;
        int padTop = 0;
        int padRight = insetRight;
        int padBottom = Math.max(insetBottom, insetIme);
        if (padLeft != appliedPadLeft || padTop != appliedPadTop
                || padRight != appliedPadRight || padBottom != appliedPadBottom) {
            appliedPadLeft = padLeft;
            appliedPadTop = padTop;
            appliedPadRight = padRight;
            appliedPadBottom = padBottom;
            root.setPadding(padLeft, padTop, padRight, padBottom);
        }
    }

    void updateStatusBarVisibility() {
        int full = headerFullHeight > 0 ? headerFullHeight : measureHeaderFullHeight();
        float progress = full <= 0 ? 1f
                : 1f - headerCollapseOffset / (float) full;
        progress = Math.max(0f, Math.min(1f, progress));
        boolean show = progress >= 0.2f;
        setStatusBarHidden(!show);
    }

    void setStatusBarHidden(boolean hidden) {
        if (statusBarHidden == hidden) return;
        statusBarHidden = hidden;
        applyStatusBarVisibility(hidden);
        AppLog.log("VIEW", "status bar hidden=" + hidden
                + " headerOffset=" + headerCollapseOffset + "/" + headerFullHeight);
    }

    void enforceFullscreenStatusBar() {
        statusBarHidden = true;
        applyStatusBarVisibility(true);
        AppLog.log("VIEW", "fullscreen status bar hidden=true");
    }

    void applyStatusBarVisibility(boolean hidden) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return;
        Window window = activity.getWindow();
        if (window == null) return;
        WindowInsetsController controller = window.getInsetsController();
        if (controller == null) {
            AppLog.log("VIEW", "status bar controller=null hidden=" + hidden);
            return;
        }
        controller.setSystemBarsBehavior(
                WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        if (hidden) {
            controller.hide(WindowInsets.Type.statusBars());
        } else {
            controller.show(WindowInsets.Type.statusBars());
        }
    }

    void bindHeaderIconViews(View backButton) {
        headerIconViews.clear();
        if (backButton != null) headerIconViews.add(backButton);
        if (activity.externalWarningButton != null) headerIconViews.add(activity.externalWarningButton);
        if (activity.headingButton != null) headerIconViews.add(activity.headingButton);
        if (activity.overflowButton != null) headerIconViews.add(activity.overflowButton);
    }

    void applyHeaderIconAlpha(float alpha) {
        headerIconAlpha = alpha;
        for (View view : headerIconViews) {
            if (view != null) view.setAlpha(alpha);
        }
    }

    void updateHeaderIconAlphaForOffset() {
        if (headerIconViews.isEmpty()) return;
        int full = headerFullHeight > 0 ? headerFullHeight : ensureHeaderFullHeight();
        float alpha;
        if (full <= 0) {
            alpha = 1f;
        } else {
            float progress = 1f - headerCollapseOffset / (float) full;
            progress = Math.max(0f, Math.min(1f, progress));
            float start = 0.85f;
            float t = (progress - start) / (1f - start);
            alpha = Math.max(0f, Math.min(1f, t));
        }
        applyHeaderIconAlpha(alpha);
        boolean clickable = alpha >= 0.5f;
        for (View view : headerIconViews) {
            if (view != null) view.setClickable(clickable);
        }
    }

    void applyHeaderTrayInset(int inset) {
        if (activity.headerView == null) return;
        inset = Math.max(0, inset);
        if (inset == headerTrayInset) return;
        int oldTray = headerTrayInset;
        int oldFull = headerFullHeight > 0 ? headerFullHeight : measureHeaderFullHeight();
        boolean wasHidden = headerHidden;
        int oldOffset = headerCollapseOffset;
        float progress = oldFull > 0
                ? Math.max(0f, Math.min(1f, oldOffset / (float) oldFull)) : 0f;
        headerTrayInset = inset;
        activity.headerView.setPaddingRelative(activity.headerView.getPaddingStart(),
                baseHeaderPaddingTop + inset, activity.headerView.getPaddingEnd(),
                activity.headerView.getPaddingBottom());
        int newFull;
        if (oldFull > 0) {
            newFull = oldFull + (inset - oldTray);
        } else {
            newFull = measureHeaderFullHeight();
        }
        headerFullHeight = Math.max(1, newFull);
        int newOffset;
        if (wasHidden) {
            newOffset = headerFullHeight;
        } else {
            newOffset = Math.round(headerFullHeight * progress);
        }
        headerCollapseOffset = Math.max(0, Math.min(headerFullHeight, newOffset));
        applyHeaderTranslation(headerCollapseOffset);
        headerHidden = headerCollapseOffset >= headerFullHeight;
        activity.applyTextReadingMetrics();
        applyWebHeaderHeightVariable(true);
    }

    String currentHeaderHeightCssValue() {
        int full = headerFullHeight > 0 ? headerFullHeight : ensureHeaderFullHeight();
        float density = activity.getResources().getDisplayMetrics().density;
        double css = density > 0f ? full / (double) density : 56d;
        return String.format(java.util.Locale.US, "%.2f", css);
    }

    String withWebHeaderHeightStyle(String html) {
        if (html == null) return null;
        int headEnd = html.indexOf("</head>");
        if (headEnd < 0) return html;
        return html.substring(0, headEnd)
                + "<style id=\"app-viewer-header-height\">:root{--viewer-header-height:"
                + currentHeaderHeightCssValue() + "px;}</style>"
                + html.substring(headEnd);
    }

    void applyWebHeaderHeightVariable(boolean refreshFreeSpace) {
        if (activity.webView == null) return;
        String value = currentHeaderHeightCssValue() + "px";
        String script = "(function(){var r=document.documentElement;if(!r)return;"
                + "r.style.setProperty('--viewer-header-height',"
                + JSONObject.quote(value) + ");})()";
        activity.webView.evaluateJavascript(script, ignored -> {
            if (refreshFreeSpace && !activity.destroyed && activity.webView != null) {
                updateWebDocumentTopFreeSpace();
            }
        });
    }

    void updateHeaderVisibleCssHeight() {
        int full = headerFullHeight > 0 ? headerFullHeight : measureHeaderFullHeight();
        int visiblePx = Math.max(0, full - headerCollapseOffset);
        float density = activity.getResources().getDisplayMetrics().density;
        headerVisibleCssHeight = density > 0f ? visiblePx / (double) density : 0d;
    }

    void applyHeaderTranslation(int offset) {
        if (activity.headerView == null) return;
        if (headerFullHeight <= 0) headerFullHeight = measureHeaderFullHeight();
        if (headerFullHeight <= 0) return;
        int limit = headerCollapseLimit();
        headerCollapseOffset = Math.max(0, Math.min(limit, offset));
        View overlay = activity.headerOverlay != null ? activity.headerOverlay : activity.headerView;
        overlay.setTranslationY(-headerCollapseOffset);
        if (overlay != activity.headerView) activity.headerView.setTranslationY(0f);
        activity.headerView.setAlpha(1f);
        activity.headerView.setVisibility(View.VISIBLE);
        updateHeaderIconAlphaForOffset();
        updateHeaderVisibleCssHeight();
        updateStatusBarVisibility();
        activity.updatePageControlForHeader();
    }

    void setHeaderCollapseOffset(int offset) {
        if (activity.headerView == null) return;
        if (headerFullHeight <= 0) headerFullHeight = measureHeaderFullHeight();
        if (headerFullHeight <= 0) return;
        applyHeaderTranslation(offset);
        boolean wasHidden = headerHidden;
        headerHidden = headerCollapseOffset >= headerFullHeight;
        if (wasHidden != headerHidden) {
            AppLog.log("VIEW", "header hidden=" + headerHidden
                    + " offset=" + headerCollapseOffset + "/" + headerFullHeight);
        }
        updateStatusBarVisibility();
    }

    void handleDocumentScroll(int scrollY) {
        if (activity.destroyed || activity.loaded == null || activity.pinching || pdfPinchActive) {
            return;
        }
        if (isToolbarAlwaysVisibleKind()) {
            if (headerHidden || headerCollapseOffset != 0 || headerAnimator != null) {
                resetHeader();
            }
            lastScrollY = scrollY;
            scrollDownAmount = 0;
            scrollUpAmount = 0;
            return;
        }
        if (activity.kind == Kind.IMAGE || activity.imagePreviewController.isShowing()) {
            if (headerHidden || headerCollapseOffset != 0 || headerAnimator != null) {
                resetHeader();
            }
            lastScrollY = scrollY;
            return;
        }
        if (suppressHeaderDuringPositionRestore || suppressHeaderDuringFontSettings) {
            lastScrollY = scrollY;
            return;
        }
        if (!activity.isDocumentUserScrollActive()) {
            lastScrollY = scrollY;
            scrollDownAmount = 0;
            scrollUpAmount = 0;
            return;
        }
        if (headerAnimator != null) {
            lastScrollY = scrollY;
            return;
        }
        if (lastScrollY < 0) {
            lastScrollY = scrollY;
            return;
        }
        int delta = scrollY - lastScrollY;
        lastScrollY = scrollY;
        if (delta == 0) return;
        pdfZoomHeaderRemainder = 0f;
        if (headerFullHeight <= 0) headerFullHeight = measureHeaderFullHeight();
        if (headerFullHeight <= 0) return;
        if (headerHidden && headerCollapseOffset < headerFullHeight) {
            headerCollapseOffset = headerFullHeight;
        }
        if (scrollY <= dp(2)) {
            setHeaderCollapseOffset(0);
            return;
        }
        setHeaderCollapseOffset(headerCollapseOffset + delta);
    }

    void hideHeaderInstantlyForPositionRestore(int timeoutMs) {
        if (activity.kind == Kind.IMAGE || activity.imagePreviewController.isShowing()) {
            resetHeader();
            suppressHeaderDuringPositionRestore = false;
            if (activity.contentArea != null) activity.contentArea.removeCallbacks(endHeaderRestoreRunnable);
            return;
        }
        if (isToolbarAlwaysVisibleKind()) {
            resetHeader();
            suppressHeaderDuringPositionRestore = false;
            if (activity.contentArea != null) activity.contentArea.removeCallbacks(endHeaderRestoreRunnable);
            return;
        }
        if (headerAnimator != null) {
            headerAnimator.cancel();
            headerAnimator = null;
        }
        ensureHeaderFullHeight();
        applyHeaderTranslation(headerFullHeight);
        headerHidden = headerCollapseOffset >= headerFullHeight;
        updateStatusBarVisibility();
        suppressHeaderDuringPositionRestore = true;
        lastScrollY = -1;
        scrollDownAmount = 0;
        scrollUpAmount = 0;
        if (activity.contentArea != null) {
            activity.contentArea.removeCallbacks(endHeaderRestoreRunnable);
            activity.contentArea.postDelayed(endHeaderRestoreRunnable, timeoutMs);
        }
    }

    int ensureHeaderFullHeight() {
        if (headerFullHeight <= 0) headerFullHeight = measureHeaderFullHeight();
        if (headerFullHeight <= 0) headerFullHeight = dp(56);
        return headerFullHeight;
    }

    int measureHeaderFullHeight() {
        if (activity.headerView == null) return 0;
        int height = activity.headerView.getHeight();
        if (height > 0) return height;
        ViewGroup.LayoutParams params = activity.headerView.getLayoutParams();
        int oldHeight = params.height;
        try {
            params.height = ViewGroup.LayoutParams.WRAP_CONTENT;
            activity.headerView.setLayoutParams(params);
            int width = activity.headerView.getWidth();
            if (width <= 0 && activity.contentArea != null) width = activity.contentArea.getWidth();
            if (width <= 0) width = activity.getResources().getDisplayMetrics().widthPixels;
            activity.headerView.measure(
                    View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            return activity.headerView.getMeasuredHeight();
        } finally {
            params.height = oldHeight;
            activity.headerView.setLayoutParams(params);
        }
    }

    static float pdfPointerDistance(MotionEvent event, int id0, int id1) {
        int index0 = event.findPointerIndex(id0);
        int index1 = event.findPointerIndex(id1);
        if (index0 < 0 || index1 < 0) return 0f;
        float dx = event.getX(index0) - event.getX(index1);
        float dy = event.getY(index0) - event.getY(index1);
        return (float) Math.sqrt(dx * dx + dy * dy);
    }

    void applyPdfPinchHeaderRatio(float ratio) {
        if (!(ratio > 0f) || Math.abs(ratio - 1f) < 0.0001f) return;
        if (suppressHeaderDuringPositionRestore || suppressHeaderDuringFontSettings) return;
        if (headerFullHeight <= 0) headerFullHeight = measureHeaderFullHeight();
        if (headerFullHeight <= 0) return;
        if (headerAnimator != null) {
            headerAnimator.cancel();
            headerAnimator = null;
        }
        float delta = (float) (Math.log(ratio) * headerFullHeight * 4.0);
        float current = headerCollapseOffset + pdfZoomHeaderRemainder + delta;
        if (current < 0f) current = 0f;
        if (current > headerFullHeight) current = headerFullHeight;
        int next = Math.round(current);
        if (next <= 0 || next >= headerFullHeight) {
            pdfZoomHeaderRemainder = 0f;
        } else {
            pdfZoomHeaderRemainder = current - next;
        }
        setHeaderCollapseOffset(next);
        scrollDownAmount = 0;
        scrollUpAmount = 0;
    }

    void trackPdfPinchGesture(MotionEvent event) {
        if (!(activity.kind == Kind.PDF && activity.isPreviewActive() && !activity.imagePreviewController.isShowing())) {
            return;
        }
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_POINTER_DOWN) {
            if (!pdfPinchActive) {
                pdfPinchActive = true;
                AppLog.log("PDF", "pinch start");
                pdfZoomHeaderRemainder = 0f;
                if (headerAnimator != null) {
                    headerAnimator.cancel();
                    headerAnimator = null;
                }
                lastScrollY = activity.currentVisibleScrollY();
                scrollDownAmount = 0;
                scrollUpAmount = 0;
                if (event.getPointerCount() >= 2) {
                    pdfPinchPointerId0 = event.getPointerId(0);
                    pdfPinchPointerId1 = event.getPointerId(1);
                    pdfPinchLastDistance = pdfPointerDistance(
                            event, pdfPinchPointerId0, pdfPinchPointerId1);
                }
            }
        } else if (action == MotionEvent.ACTION_MOVE && pdfPinchActive) {
            if (event.getPointerCount() >= 2) {
                float distance = pdfPointerDistance(
                        event, pdfPinchPointerId0, pdfPinchPointerId1);
                if (!(distance > 0f)) {
                    pdfPinchPointerId0 = event.getPointerId(0);
                    pdfPinchPointerId1 = event.getPointerId(1);
                    pdfPinchLastDistance = pdfPointerDistance(
                            event, pdfPinchPointerId0, pdfPinchPointerId1);
                } else if (pdfPinchLastDistance > 0f) {
                    float ratio = distance / pdfPinchLastDistance;
                    applyPdfPinchHeaderRatio(ratio);
                    pdfPinchLastDistance = distance;
                }
            }
        } else if (action == MotionEvent.ACTION_POINTER_UP) {
            int liftedId = event.getPointerId(event.getActionIndex());
            if (event.getPointerCount() <= 2) {
                pdfPinchActive = false;
                pdfZoomHeaderRemainder = 0f;
                pdfPinchLastDistance = 0f;
                pdfPinchPointerId0 = MotionEvent.INVALID_POINTER_ID;
                pdfPinchPointerId1 = MotionEvent.INVALID_POINTER_ID;
                lastScrollY = activity.currentVisibleScrollY();
                AppLog.log("PDF", "pinch end");
            } else if (liftedId == pdfPinchPointerId0 || liftedId == pdfPinchPointerId1) {
                pdfPinchPointerId0 = MotionEvent.INVALID_POINTER_ID;
                pdfPinchPointerId1 = MotionEvent.INVALID_POINTER_ID;
                pdfPinchLastDistance = 0f;
            }
        } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            if (pdfPinchActive) {
                pdfPinchActive = false;
                pdfZoomHeaderRemainder = 0f;
                pdfPinchLastDistance = 0f;
                pdfPinchPointerId0 = MotionEvent.INVALID_POINTER_ID;
                pdfPinchPointerId1 = MotionEvent.INVALID_POINTER_ID;
                lastScrollY = activity.currentVisibleScrollY();
            }
        }
    }

    void hideHeader() {
        if (isToolbarAlwaysVisibleKind()) {
            if (headerHidden || headerCollapseOffset != 0 || headerAnimator != null) {
                resetHeader();
            }
            return;
        }
        if (headerHidden && headerCollapseOffset >= ensureHeaderFullHeight()) {
            return;
        }
        int full = ensureHeaderFullHeight();
        int limit = Math.min(full, headerCollapseLimit());
        if (limit <= headerCollapseOffset) {
            if (!headerHidden) AppLog.log("VIEW", "header hide limited offset="
                    + headerCollapseOffset + " limit=" + limit
                    + " free=" + currentDocumentTopFreeSpacePx());
            return;
        }
        boolean wasHidden = headerHidden;
        headerHidden = true;
        if (!wasHidden) AppLog.log("VIEW", "header hide request offset=" + full
                + (limit < full ? " limited=" + limit
                + " free=" + currentDocumentTopFreeSpacePx() : ""));
        updateStatusBarVisibility();
        animateHeaderOffset(full);
    }

    void showHeader() {
        if (!headerHidden && headerCollapseOffset <= 0) {
            return;
        }
        ensureHeaderFullHeight();
        boolean wasHidden = headerHidden;
        headerHidden = false;
        if (wasHidden) AppLog.log("VIEW", "header show request offset="
                + headerCollapseOffset);
        updateStatusBarVisibility();
        animateHeaderOffset(0);
    }

    void animateHeaderOffset(final int targetOffset) {
        if (activity.headerView == null) return;
        int full = ensureHeaderFullHeight();
        int limit = Math.min(full, headerCollapseLimit());
        final int target = Math.max(0, Math.min(limit, targetOffset));
        if (headerAnimator != null) {
            headerAnimator.cancel();
            headerAnimator = null;
        }
        if (headerCollapseOffset == target) {
            applyHeaderTranslation(target);
            headerHidden = target >= full;
            return;
        }
        final ValueAnimator animator = ValueAnimator.ofInt(headerCollapseOffset, target);
        animator.setDuration(180L);
        animator.setInterpolator(new DecelerateInterpolator());
        animator.addUpdateListener(animation ->
                applyHeaderTranslation((Integer) animation.getAnimatedValue()));
        animator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                if (headerAnimator != animator) return;
                headerAnimator = null;
                applyHeaderTranslation(target);
                headerHidden = target >= full;
                updateStatusBarVisibility();
                lastScrollY = activity.currentVisibleScrollY();
                scrollDownAmount = 0;
                scrollUpAmount = 0;
            }
        });
        headerAnimator = animator;
        animator.start();
    }

    void resetHeader() {
        if (headerAnimator != null) {
            headerAnimator.cancel();
            headerAnimator = null;
        }
        headerHidden = false;
        headerCollapseOffset = 0;
        pdfZoomHeaderRemainder = 0f;
        pdfPinchLastDistance = 0f;
        pdfPinchPointerId0 = MotionEvent.INVALID_POINTER_ID;
        pdfPinchPointerId1 = MotionEvent.INVALID_POINTER_ID;
        pdfPinchActive = false;
        if (activity.headerView != null) {
            ViewGroup.LayoutParams params = activity.headerView.getLayoutParams();
            params.height = ViewGroup.LayoutParams.WRAP_CONTENT;
            activity.headerView.setLayoutParams(params);
            activity.headerView.setTranslationY(0f);
            activity.headerView.setAlpha(1f);
            activity.headerView.setVisibility(View.VISIBLE);
        }
        if (activity.headerOverlay != null) activity.headerOverlay.setTranslationY(0f);
        for (View view : headerIconViews) {
            if (view != null) view.setClickable(true);
        }
        applyHeaderIconAlpha(1f);
        applyRootInsetsPadding(activity.screenRoot);
        updateHeaderVisibleCssHeight();
        AppLog.log("VIEW", "header reset");
        updateStatusBarVisibility();
        activity.updatePageControlForHeader();
        lastScrollY = -1;
        scrollDownAmount = 0;
        scrollUpAmount = 0;
    }


    boolean isToolbarAlwaysVisibleKind() {
        return activity.kind == Kind.TODO || activity.kind == Kind.HEX;
    }

    boolean isContinuousPreviewScrollKind() {
        if (activity.loaded == null || activity.loading || activity.editing || activity.isHexEditing()
                || activity.imagePreviewController.isShowing()) {
            return false;
        }
        switch (activity.kind) {
            case TEXT:
                return true;
            case MARKDOWN:
            case HTML:
            case PDF:
            case FB2:
            case EPUB:
            case DOCX:
            case RTF:
            case CSV:
            case COMIC:
                return activity.isPreviewActive();
            default:
                return false;
        }
    }

    int currentDocumentTopFreeSpacePx() {
        if (activity.kind == Kind.TEXT) {
            int scrollY = activity.verticalScroll != null ? activity.verticalScroll.getScrollY() : 0;
            int contentTop = activity.contentView != null
                    ? activity.contentView.getPaddingTop() : activity.baseContentPaddingTop;
            return Math.max(0, contentTop - scrollY);
        }
        if (activity.webView != null && activity.webView.getVisibility() == View.VISIBLE) {
            return Math.max(0, webDocumentTopFreeSpacePx - activity.webView.getScrollY());
        }
        return 0;
    }

    int headerCollapseLimit() {
        int full = headerFullHeight > 0 ? headerFullHeight : ensureHeaderFullHeight();
        if (full <= 0) return 0;
        if (!isContinuousPreviewScrollKind()) return full;
        if (activity.currentVisibleScrollY() <= dp(2)) return 0;
        int freeSpace = currentDocumentTopFreeSpacePx();
        return Math.max(0, Math.min(full, full - freeSpace));
    }

    void updateWebDocumentTopFreeSpace() {
        if (activity.webView == null) return;
        String script = "(function(){try{var b=document.body;if(!b)return '0';"
                + "var cs=getComputedStyle(b);var pt=parseFloat(cs.paddingTop)||0;"
                + "var dpr=window.devicePixelRatio||1;return String(pt*dpr);}"
                + "catch(e){return '0';}})()";
        activity.webView.evaluateJavascript(script, value -> {
            if (activity.destroyed || activity.webView == null) return;
            String decoded = DocumentSupport.decodeEvaluateString(value);
            if (decoded == null && value != null) {
                decoded = value.replace("\"", "").trim();
            }
            int px = 0;
            try {
                if (decoded != null) px = Math.max(0, Math.round(Float.parseFloat(decoded)));
            } catch (Exception ignored) {
                px = 0;
            }
            webDocumentTopFreeSpacePx = px;
            AppLog.log("VIEW", "web top free space px=" + px + " activity.kind=" + activity.kind);
        });
    }

    boolean canToggleToolbarByTap() {
        return activity.loaded != null && !activity.loading && !activity.saving
                && !isToolbarAlwaysVisibleKind()
                && !activity.showsTextEditor() && !activity.isHexEditing();
    }

    void cancelPendingToolbarTapToggle() {
        final Runnable pending = pendingToolbarTapToggle;
        pendingToolbarTapToggle = null;
        toolbarTapGeneration++;
        if (pending == null) return;
        if (Looper.myLooper() == Looper.getMainLooper()) {
            if (activity.contentArea != null) activity.contentArea.removeCallbacks(pending);
            if (activity.screenRoot != null) activity.screenRoot.removeCallbacks(pending);
        } else {
            activity.runOnUiThread(() -> {
                if (activity.contentArea != null) activity.contentArea.removeCallbacks(pending);
                if (activity.screenRoot != null) activity.screenRoot.removeCallbacks(pending);
            });
        }
    }

    void scheduleToolbarTapToggle() {
        cancelPendingToolbarTapToggle();
        final int generation = toolbarTapGeneration;
        Runnable action = () -> {
            if (generation != toolbarTapGeneration) return;
            pendingToolbarTapToggle = null;
            if (activity.destroyed || activity.isFinishing() || !canToggleToolbarByTap()) return;
            if (activity.webView != null && activity.webView.shouldSuppressBackgroundClick()) return;
            if (activity.imagePreviewController.shouldSuppressBackgroundClick()) return;
            if (activity.pdfTextSelectionActive) return;
            if (activity.activeCommentEditor != null) return;
            int full = headerFullHeight > 0
                    ? headerFullHeight : ensureHeaderFullHeight();
            if (full <= 0) return;
            int limit = Math.min(full, headerCollapseLimit());
            if (headerCollapseOffset <= 0) {
                hideHeader();
            } else if (headerCollapseOffset >= full || limit <= headerCollapseOffset) {
                showHeader();
            } else {
                float visibleFraction = 1f - headerCollapseOffset / (float) full;
                if (visibleFraction >= (1f / 10f)) hideHeader();
                else showHeader();
            }
        };
        pendingToolbarTapToggle = action;
        View target = activity.contentArea != null ? activity.contentArea : activity.screenRoot;
        if (target != null) target.postDelayed(action, 180L);
    }

}
