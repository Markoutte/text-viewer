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

/** Full screen text reader. Also the entry point for ACTION_VIEW / ACTION_SEND intents. */
public class ViewerActivity extends Activity {

    private static final String PREFS = "viewer_settings";
    private static final String HTML_BASE_URL = "https://document.local/__document.html";
    static final String HTML_DOCUMENT_HOST = "document.local";
    private static final String PDF_PREVIEW_BASE_URL = "https://pdf-preview.local/";
    static final String PDF_PREVIEW_HOST = "pdf-preview.local";
    private static final String KEY_WRAP = "wrap";
    private static final String KEY_WHITESPACE = "show_whitespace";
    private static final String KEY_LINE_NUMBERS = "line_numbers";
    private static final String KEY_SYNTAX = "syntax_highlighting";
    private static final String KEY_OCR_LANGUAGE = "ocr_language";
    private static final float EDITOR_LINE_SPACING_MULTIPLIER = 1.3f;
    // Images and hex dumps are embedded in the page as base64, so they are capped.
    static final int IMAGE_MAX_BYTES = 6 * 1024 * 1024;
    static final int FB2_MAX_BYTES = 16 * 1024 * 1024;
    static final int EPUB_MAX_BYTES = 32 * 1024 * 1024;
    static final int DOCX_MAX_BYTES = 32 * 1024 * 1024;
    static final int HEX_MAX_BYTES = 1024 * 1024;
    static final long RECENT_COPY_MAX_BYTES = 500L * 1024L * 1024L;
    static final int REQUEST_SAVE_AS = 2002;
    static final int REQUEST_RECORD_AUDIO = 2004;
    static final String EXTRA_COMMENT_ID = "com.markoutte.textviewer.extra.COMMENT_ID";
    static final String EXTRA_LOCAL_PATH = "com.markoutte.textviewer.extra.LOCAL_PATH";
    static final String EXTRA_RELATED_DIR =
            "com.markoutte.textviewer.extra.RELATED_DIR";
    static final String EXTRA_START_EDITING = "com.markoutte.textviewer.extra.START_EDITING";
    private static final long DRAFT_MAX_AGE_MS = 24 * 60 * 60 * 1000L;
    private static final long LEGACY_GESTURE_WINDOW_MS = 1000L;
    static final Set<String> ACTIVE_DRAFTS = Collections.synchronizedSet(new HashSet<>());

    TextView contentView;
    WhitespaceLayout whitespaceLayout;
    TextView banner;
    private TextView errorText;
    TextView titleView;
    TextView subtitleView;
    View headerView;
    View headerOverlay;
    ScrollView verticalScroll;
    WrapHorizontalScrollView horizontalScroll;
    WrapHorizontalScrollView editorScroll;
    FrameLayout contentArea;
    View screenRoot;
    private boolean transitionSwallowTouch;
    private ViewerScreenTransition screenTransition;
    ObservableWebView webView;
    ImagePreviewController imagePreviewController;
    ProcessingProgressView progress;
    View errorBox;
    private View retryButton;
    View overflowButton;
    private ImageButton saveButton;
    private ImageButton reloadButton;
    ImageButton headingButton;
    ImageButton externalWarningButton;
    private View bubbleContainer;
    private ImageButton undoButton;
    private ImageButton redoButton;
    private BubbleIconController bubbleIconController;
    ViewerSearchController searchController;
    CommentController commentController;
    EditText editor;
    HeaderScrollController headerScrollController;
    TodoPillController todoPillController;
    TodoDocumentController todoDocumentController;
    WhitespaceLayout editorLayout;
    private final List<Object> editorSyntaxSpans = new ArrayList<>();
    private int highlightGeneration;
    byte[] draftBytes;
    RelatedImages relatedImages;
    boolean editing;
    MarkdownToolbarController markdownToolbarController;
    private MarkdownHeadingsController markdownHeadingsController;
    ExternalResourcesController externalResourcesController;
    private int baseEditorPaddingBottom;
    boolean saving;
    Runnable pendingSaveAsAction;
    boolean loading;
    private boolean settingEditor;
    boolean editorInitialized;
    boolean loadedEditable;
    String savedEditorText;
    String restoredDraft;
    private boolean restoredEditing;
    File draftFile;
    File loadedFallbackCopy;
    String currentDocumentHash;
    boolean currentUriPersisted;
    String previewText;
    byte[] restoredSourceHash;
    boolean restoredConflict;

    String displayName;
    Uri uri;
    File openedLocalFile;
    volatile File resolvedDocumentFile;
    volatile File relatedDirHint;
    TextLoader.Result loaded;
    private float appliedFontSize = FontSettingsStore.DEFAULT_FONT_SIZE;
    FontSettingsStore fontSettings;
    private int baseContentPaddingLeft;
    int baseContentPaddingTop;
    private int baseContentPaddingRight;
    private int baseContentPaddingBottom;
    private float baseContentLineSpacingExtra;
    private float baseContentLineSpacingMultiplier = 1f;
    private Typeface jetBrainsMonoTypeface;
    OverScroller editorFlingScroller;
    VelocityTracker editorVelocityTracker;
    int editorActivePointerId = MotionEvent.INVALID_POINTER_ID;
    float editorDownY;
    boolean editorDragStarted;
    boolean editorFlingActive;
    private boolean wrap;
    private boolean showWhitespace;
    private boolean showLineNumbers;
    private boolean syntaxEnabled;
    // Set to false for content pushed by another app via ACTION_SEND. The
    // JavaScript preview is only auto-loaded for files the user opened.
    boolean allowMarkdownPreview = true;
    boolean darkTheme;
    boolean previewLoaded;
    boolean previewPageReady;
    SyntaxHighlighter.Language language = SyntaxHighlighter.Language.PLAIN;
    Kind kind = Kind.TEXT;
    CharSequence highlightedText;
    String previewHtml;
    SyntaxHighlighter.Palette palette;
    private ScaleGestureDetector scaleDetector;
    boolean pinching;
    private boolean zoomAnchorValid;
    private boolean zoomAnchorEditor;
    private int zoomAnchorOffset;
    private float zoomAnchorBaselineDelta;
    private float zoomAnchorCharDeltaX;
    private float zoomAnchorFontSize;
    private boolean fontTextAnchorValid;
    private boolean fontTextAnchorEditor;
    private String fontTextAnchorSnippet;
    private int fontTextAnchorOldOffset;
    private int fontTextAnchorOldLength;
    private int fontTextAnchorViewportOffset;
    private int fontTextAnchorScrollX;
    private int fontTextAnchorOldLayoutHeight;
    private int fontTextAnchorOldScrollY;
    private float zoomFocusScreenX;
    private float zoomFocusScreenY;
    private boolean previewAnchorValid;
    private float previewAnchorContentY;
    private float previewAnchorFocusScreenY;
    private float previewAnchorRange;
    private float windowOffsetX;
    private float windowOffsetY;
    private boolean suppressChildTouches;
    private boolean nativeDocumentTouchTracking;
    private boolean nativeUserScrollTouching;
    private boolean nativeUserScrollMoved;
    private float nativeUserScrollDownX;
    private float nativeUserScrollDownY;
    private long nativeUserScrollEndAt;
    long lastUserGestureTime;
    private float legacyTouchDownX;
    private float legacyTouchDownY;
    private long legacyTouchDownTime;
    private DocumentWatcher documentWatcher;
    private boolean activityResumed;
    int systemBarBottomInset;
    int imeBottomInset;


    private long lastEpubScrollLogAt;
    private int lastEpubScrollLogY = Integer.MIN_VALUE;
    volatile boolean destroyed;
    private boolean pendingStartEditing;
    private Runnable pendingRecordAudioAction;
    PendingCommentEditor activeCommentEditor;
    PendingCommentEditor pendingCommentEditorRestore;
    CommentAudioRecorder audioRecorder;
    final CommentAudioPlayer audioPlayer = new CommentAudioPlayer();
    boolean modeTogglePending;
    int modeToggleToken;
    int toggleScrollGeneration;
    float pendingToggleWebRatio = -1f;
    float lastPreviewCssViewportHeight;
    String pendingToggleWebAnchorJson;
    int pendingToggleWebGeneration = -1;
    boolean pendingToggleWebApplied;
    long pendingToggleGestureBaseline;
    private ValueAnimator restoreScrollAnimator;
    private ValueAnimator epubPageScrollAnimator;
    private ImageView fontSnapshotView;
    private Bitmap fontSnapshotBitmap;
    private boolean fontSnapshotCapturing;
    private int fontSnapshotToken;
    private long lastFontSettingsChangeAt;
    private ViewTreeObserver.OnPreDrawListener fontSnapshotPreDrawListener;
    private final Runnable fontSnapshotHideRunnable = this::clearFontSnapshot;
    volatile File htmlResourceRoot;
    volatile File epubResourceRoot;
    final Set<File> epubResourceRoots =
            Collections.synchronizedSet(new HashSet<>());
    PdfPreview.Session pdfSession;
    int pdfPriorityPage = 1;
    private View pageControl;
    private IconStepSliderView pageSlider;
    int pageCurrentPage = 1;
    int pageTotalPages;
    boolean pageControlDragging;
    private boolean pageControlLandscape;
    private boolean pageControlLandscapeConfigured;
    private boolean pageActionPdf;
    List<File> comicPageFiles = Collections.emptyList();
    final DocumentSession documentSession = new DocumentSession();
    DocumentLoader documentLoader;
    DocumentSessionController documentSessionController;
    DocumentSaveController documentSaveController;
    EditorModeController editorModeController;
    WebPreviewController webPreviewController;
    PdfProcessingController pdfProcessingController;
    PaddleOcrController ocrController;
    final Runnable pdfSelectionExtractionResume = () -> {
        PdfPreview.Session session = pdfSession;
        if (session != null) session.setTextExtractionPaused(false);
        AppLog.log("PDF", "selection extraction pause timeout");
    };
    final Set<Integer> appliedPdfTextPages = new HashSet<>();
    boolean pdfProgressCompleteLogged;
    boolean pdfTextUiScheduled;
    boolean pdfTextRefreshScheduled;
    volatile boolean pdfTextSelectionActive;
    final Runnable pdfTextUiRunnable = () -> {
        pdfTextUiScheduled = false;
        if (destroyed || kind != Kind.PDF) return;
        updateEditorControls();
        maybeApplyPdfTextLayers();
        updatePdfProcessingTasks();
        maybeFinishPdfProgress();
    };
    final Runnable pdfTextRefreshRunnable = () -> {
        pdfTextRefreshScheduled = false;
        if (destroyed || kind != Kind.PDF || !isPreviewActive()) return;
        if (!commentController.comments.isEmpty()) refreshPreviewComments();
        searchController.refreshIfVisible();
    };
    final Runnable processingProgressPoller = new Runnable() {
        @Override
        public void run() {
            if (destroyed || progress == null || progress.getVisibility() != View.VISIBLE) {
                return;
            }
            if (kind == Kind.PDF && !loading) {
                if (previewPageReady) maybeApplyPdfTextLayers();
                updatePdfProcessingTasks();
                maybeFinishPdfProgress();
            }
            if (!destroyed && progress.getVisibility() == View.VISIBLE
                    && contentArea != null) {
                contentArea.postDelayed(this, 120L);
            }
        }
    };
    volatile boolean htmlPreviewActive;
    private boolean hadStorageAccess;
    boolean hasExternalReferences;
    volatile boolean allowExternalResources;
    private static final int MAX_HISTORY = 100;
    static final int MAX_CACHED_DOCUMENTS = 8;
    private final List<TextEdit> textUndoStack = new ArrayList<>();
    private final List<TextEdit> textRedoStack = new ArrayList<>();
    private final List<HexEdit> hexUndoStack = new ArrayList<>();
    private final List<HexEdit> hexRedoStack = new ArrayList<>();
    private boolean historyEnabled;
    private boolean applyingHistory;
    private int pendingHistoryStart;
    private String pendingHistoryBefore;
    private int pendingSelectionBeforeStart;
    private int pendingSelectionBeforeEnd;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        AppLog.init(getApplicationContext());
        AppLog.log("UI", "ViewerActivity.onCreate");
        setTheme(ThemeUtil.isNight(this) ? R.style.AppTheme_Dark : R.style.AppTheme_Light);
        super.onCreate(savedInstanceState);
        if (getWindow() != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                getWindow().setDecorFitsSystemWindows(false);
            }
            getWindow().addFlags(
                    android.view.WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN);
            android.view.WindowManager.LayoutParams windowParams =
                    getWindow().getAttributes();
            windowParams.layoutInDisplayCutoutMode =
                    android.view.WindowManager.LayoutParams
                            .LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
            getWindow().setAttributes(windowParams);
            getWindow().setStatusBarColor(Color.TRANSPARENT);
            getWindow().setNavigationBarColor(Color.TRANSPARENT);
        }
        setContentView(R.layout.activity_viewer);
        headerScrollController = new HeaderScrollController(this);
        if (getWindow() != null) {
            AppLog.log("VIEW", "fullscreen edge-to-edge windowFlags=0x"
                    + Integer.toHexString(getWindow().getAttributes().flags));
            enforceFullscreenStatusBar();
        }
        ViewGroup contentParent = findViewById(android.R.id.content);
        if (contentParent != null && contentParent.getChildCount() > 0) {
            screenRoot = contentParent.getChildAt(0);
        }
        screenTransition = new ViewerScreenTransition(this, screenRoot, () -> destroyed);
        bubbleIconController = new BubbleIconController(this, new BubbleIconController.Host() {
            @Override public boolean isDestroyed() { return destroyed; }
            @Override public int dp(int value) { return ViewerActivity.this.dp(value); }
        });
        imagePreviewController = createImagePreviewController();
        headerView = findViewById(R.id.viewer_header);
        headerOverlay = headerView != null && headerView.getParent() instanceof View
                ? (View) headerView.getParent() : headerView;
        headerScrollController.baseHeaderPaddingTop = headerView != null ? headerView.getPaddingTop() : 0;
        if (screenRoot != null) {
            screenRoot.post(this::updateStatusBarVisibility);
        }
        if (screenRoot != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            screenRoot.setOnApplyWindowInsetsListener((v, insets) -> {
                Insets cutout = insets.getInsets(WindowInsets.Type.displayCutout());
                Insets navBars = insets.getInsets(WindowInsets.Type.navigationBars());
                Insets statusBars = insets.getInsets(WindowInsets.Type.statusBars());
                Insets stableStatus = insets.getInsetsIgnoringVisibility(
                        WindowInsets.Type.statusBars());
                int imeBottom = insets.getInsets(WindowInsets.Type.ime()).bottom;
                boolean statusVisible = insets.isVisible(WindowInsets.Type.statusBars());
                int trayInset = Math.max(
                        Math.max(statusBars.top, stableStatus.top), cutout.top);
                if (trayInset > headerScrollController.headerTrayInset) {
                    applyHeaderTrayInset(trayInset);
                }
                int previousImeBottom = imeBottomInset;
                systemBarBottomInset = Math.max(cutout.bottom, navBars.bottom);
                imeBottomInset = imeBottom;
                if (previousImeBottom > 0 && imeBottom == 0
                        && todoDocumentController != null
                        && todoDocumentController.isComposerOpen()
                        && kind == Kind.TODO && isPreviewActive() && webView != null) {
                    webView.post(todoDocumentController::closeComposerOnImeHidden);
                }
                headerScrollController.insetLeft = Math.max(cutout.left, navBars.left);
                headerScrollController.insetTop = 0;
                headerScrollController.insetRight = Math.max(cutout.right, navBars.right);
                headerScrollController.insetBottom = Math.max(cutout.bottom, navBars.bottom);
                headerScrollController.insetIme = imeBottom;
                applyRootInsetsPadding(v);
                if (cutout.left != headerScrollController.loggedInsetLeft || cutout.top != headerScrollController.loggedInsetTop
                        || cutout.right != headerScrollController.loggedInsetRight
                        || systemBarBottomInset != headerScrollController.loggedInsetBottom
                        || imeBottom != headerScrollController.loggedInsetIme
                        || statusVisible != headerScrollController.loggedStatusVisible) {
                    headerScrollController.loggedInsetLeft = cutout.left;
                    headerScrollController.loggedInsetTop = cutout.top;
                    headerScrollController.loggedInsetRight = cutout.right;
                    headerScrollController.loggedInsetBottom = systemBarBottomInset;
                    headerScrollController.loggedInsetIme = imeBottom;
                    headerScrollController.loggedStatusVisible = statusVisible;
                    int[] location = new int[2];
                    v.getLocationOnScreen(location);
                    AppLog.log("VIEW", "insets fullscreen cutout="
                            + cutout.left + "," + cutout.top + ","
                            + cutout.right + "," + cutout.bottom
                            + " status=" + statusBars.left + ","
                            + statusBars.top + "," + statusBars.right + ","
                            + statusBars.bottom
                            + " statusStable=" + stableStatus.left + ","
                            + stableStatus.top + "," + stableStatus.right + ","
                            + stableStatus.bottom
                            + " nav=" + navBars.left + "," + navBars.top + ","
                            + navBars.right + "," + navBars.bottom
                            + " ime=" + imeBottom
                            + " pad=" + v.getPaddingLeft() + "," + v.getPaddingTop()
                            + "," + v.getPaddingRight() + "," + v.getPaddingBottom()
                            + " root=" + v.getWidth() + "x" + v.getHeight()
                            + " at=" + location[0] + "," + location[1]
                            + " statusVisible=" + statusVisible);
                }
                return insets;
            });
            screenRoot.requestApplyInsets();
        }

        titleView = findViewById(R.id.viewer_title);
        titleView.setClickable(true);
        titleView.setFocusable(true);
        titleView.setOnClickListener(v -> scrollDocumentToTop());
        subtitleView = findViewById(R.id.viewer_subtitle);
        contentView = findViewById(R.id.viewer_text);
        whitespaceLayout = findViewById(R.id.viewer_text_layout);
        contentView.setSaveEnabled(false);
        banner = findViewById(R.id.viewer_banner);
        errorText = findViewById(R.id.viewer_error_text);
        verticalScroll = findViewById(R.id.viewer_scroll);
        horizontalScroll = findViewById(R.id.viewer_hscroll);
        editorScroll = findViewById(R.id.viewer_editor_hscroll);
        contentArea = findViewById(R.id.viewer_content_area);
        progress = findViewById(R.id.viewer_progress);
        errorBox = findViewById(R.id.viewer_error_box);
        retryButton = findViewById(R.id.viewer_retry);
        retryButton.setOnClickListener(v -> loadFile());
        overflowButton = findViewById(R.id.viewer_more);
        overflowButton.setOnClickListener(this::showViewerMenu);
        headingButton = findViewById(R.id.viewer_headings);
        headingButton.setOnClickListener(v -> markdownHeadingsController.show());
        externalWarningButton = findViewById(R.id.viewer_external_warning);
        externalWarningButton.setOnClickListener(v -> externalResourcesController.showDialog());
        bubbleContainer = findViewById(R.id.viewer_bubble);
        todoDocumentController = createTodoDocumentController();
        todoPillController = createTodoPillController();
        todoPillController.attach();
        pageControl = findViewById(R.id.viewer_page_control);
        pageSlider = findViewById(R.id.viewer_page_slider);
        if (pageSlider != null) {
            pageSlider.setAcceleratingRepeat(true);
            pageSlider.setVerticalActionGestureEnabled(true);
            pageSlider.setRange(1, 1, 1);
            pageSlider.setOnValueChangeListener(value -> {
                if (loading || !isPageControlKind() || pageTotalPages <= 0) {
                    return;
                }
                int page = Math.max(1, Math.min(pageTotalPages, value));
                pageCurrentPage = page;
                updatePageControlLabel(page);
                jumpToPage(page);
                String logTag = kind == Kind.COMIC ? "COMIC"
                        : kind == Kind.EPUB ? "EPUB" : "PDF";
                AppLog.log(logTag, "page control=" + page);
            });
            pageSlider.setOnDragStateListener(dragging -> {
                pageControlDragging = dragging;
                if (!dragging && pageSlider != null) {
                    pageCurrentPage = pageSlider.getValue();
                    updatePageControlLabel(pageCurrentPage);
                    if (kind == Kind.COMIC) {
                        ocrController.enqueuePage(pageCurrentPage);
                    }
                }
            });
            updatePageControlOrientation();
        }
        if (screenRoot != null) {
            screenRoot.addOnLayoutChangeListener((v, left, top, right, bottom,
                                                  oldLeft, oldTop, oldRight, oldBottom) -> {
                if (left != oldLeft || top != oldTop || right != oldRight
                        || bottom != oldBottom) {
                    int[] rootAt = new int[2];
                    v.getLocationOnScreen(rootAt);
                    int[] parentAt = new int[2];
                    View parentView = v.getParent() instanceof View
                            ? (View) v.getParent() : null;
                    if (parentView != null) parentView.getLocationOnScreen(parentAt);
                    int[] contentAt = new int[2];
                    if (contentArea != null) contentArea.getLocationOnScreen(contentAt);
                    int[] decorAt = new int[2];
                    View decorView = getWindow() != null
                            ? getWindow().getDecorView() : null;
                    if (decorView != null) decorView.getLocationOnScreen(decorAt);
                    Rect visibleFrame = new Rect();
                    v.getWindowVisibleDisplayFrame(visibleFrame);
                    WindowInsets rootInsets = v.getRootWindowInsets();
                    boolean statusVisible = rootInsets != null
                            && rootInsets.isVisible(WindowInsets.Type.statusBars());
                    AppLog.log("VIEW", "layout root=" + v.getWidth() + "x" + v.getHeight()
                            + " at=" + rootAt[0] + "," + rootAt[1]
                            + " bounds=" + left + "," + top + "," + right + "," + bottom
                            + " pad=" + v.getPaddingLeft() + "," + v.getPaddingTop()
                            + "," + v.getPaddingRight() + "," + v.getPaddingBottom()
                            + " parent=" + (parentView == null ? "null"
                            : parentView.getWidth() + "x" + parentView.getHeight()
                            + " at=" + parentAt[0] + "," + parentAt[1]
                            + " pad=" + parentView.getPaddingLeft() + ","
                            + parentView.getPaddingTop() + ","
                            + parentView.getPaddingRight() + ","
                            + parentView.getPaddingBottom())
                            + " content=" + (contentArea == null ? "null"
                            : contentArea.getWidth() + "x" + contentArea.getHeight()
                            + " at=" + contentAt[0] + "," + contentAt[1])
                            + " decor=" + (decorView == null ? "null"
                            : decorView.getWidth() + "x" + decorView.getHeight()
                            + " at=" + decorAt[0] + "," + decorAt[1])
                            + " visible=" + visibleFrame.left + "," + visibleFrame.top
                            + "," + visibleFrame.right + "," + visibleFrame.bottom
                            + " statusVisible=" + statusVisible);
                    applyRootInsetsPadding(v);
                    updatePageControlOrientation();
                    todoPillController.onRootLayoutChanged();
                    if (kind == Kind.EPUB && webView != null) {
                        webView.postDelayed(
                                ViewerActivity.this::refreshEpubPageControlFromView, 140L);
                    }
                }
            });
        }
        undoButton = findViewById(R.id.viewer_undo);
        redoButton = findViewById(R.id.viewer_redo);
        undoButton.setOnClickListener(v -> applyTextOrHexHistory(true));
        redoButton.setOnClickListener(v -> applyTextOrHexHistory(false));
        saveButton = findViewById(R.id.viewer_save);
        saveButton.setOnClickListener(v -> save(false, () ->
                bubbleIconController.runAfter(this::showSavedNotification)));
        reloadButton = findViewById(R.id.viewer_reload);
        reloadButton.setOnClickListener(v -> requestReload());
        documentWatcher = createDocumentWatcher();
        commentController = new CommentController(this);
        documentLoader = new DocumentLoader(this);
        documentSessionController = new DocumentSessionController(this);
        documentSaveController = new DocumentSaveController(this);
        editorModeController = new EditorModeController(this);
        webPreviewController = new WebPreviewController(this);
        pdfProcessingController = new PdfProcessingController(this);
        ocrController = createOcrController();
        searchController = createSearchController();
        searchController.attach();
        editor = findViewById(R.id.viewer_editor);
        editorLayout = findViewById(R.id.viewer_editor_layout);
        markdownToolbarController = createMarkdownToolbarController();
        if (editor instanceof MarkdownEditText) {
            ((MarkdownEditText) editor).setOnEnterListener(
                    markdownToolbarController::handleEditorEnter);
        }
        baseEditorPaddingBottom = editor.getPaddingBottom();
        markdownToolbarController.attach();
        markdownHeadingsController = createMarkdownHeadingsController();
        externalResourcesController = createExternalResourcesController();
        baseContentPaddingLeft = contentView.getPaddingLeft();
        baseContentPaddingTop = contentView.getPaddingTop();
        baseContentPaddingRight = contentView.getPaddingRight();
        baseContentPaddingBottom = contentView.getPaddingBottom();
        baseContentLineSpacingExtra = contentView.getLineSpacingExtra();
        baseContentLineSpacingMultiplier = contentView.getLineSpacingMultiplier();
        editor.setLineSpacing(0f, EDITOR_LINE_SPACING_MULTIPLIER);
        whitespaceLayout.setOnCommentClickListener(this::openCommentEditorForComment);
        editorLayout.setOnCommentClickListener(this::openCommentEditorForComment);
        contentView.setCustomSelectionActionModeCallback(
                createCommentActionModeCallback(contentView));
        editor.setCustomSelectionActionModeCallback(
                createCommentActionModeCallback(editor));
        contentArea.setFocusableInTouchMode(true);
        contentArea.requestFocus();
        subtitleView.setMovementMethod(LinkMovementMethod.getInstance());
        subtitleView.setHighlightColor(Color.TRANSPARENT);
        editor.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
                if (applyingHistory || !historyEnabled) {
                    pendingHistoryBefore = null;
                    return;
                }
                pendingHistoryStart = start;
                pendingHistoryBefore = count > 0
                        ? s.subSequence(start, start + count).toString() : "";
                pendingSelectionBeforeStart = editor.getSelectionStart();
                pendingSelectionBeforeEnd = editor.getSelectionEnd();
            }

            public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (!applyingHistory && historyEnabled && pendingHistoryBefore != null) {
                    String afterText = count > 0
                            ? s.subSequence(pendingHistoryStart,
                            pendingHistoryStart + count).toString() : "";
                    TextEdit edit = new TextEdit(pendingHistoryStart,
                            pendingHistoryBefore, afterText,
                            pendingSelectionBeforeStart, pendingSelectionBeforeEnd,
                            editor.getSelectionStart(), editor.getSelectionEnd());
                    if (!edit.before.equals(edit.after)) {
                        textUndoStack.add(edit);
                        if (textUndoStack.size() > MAX_HISTORY) {
                            textUndoStack.remove(0);
                        }
                        textRedoStack.clear();
                    }
                    pendingHistoryBefore = null;
                }
                if (!settingEditor) {
                    if (!applyingHistory && loaded != null && !loaded.isBinary()
                            && !commentController.comments.isEmpty()) {
                        applyCommentEdit(start, before, count, s.toString());
                    }
                    updateEditorControls();
                    scheduleEditorHighlight();
                    if (searchController.isVisible() && showsTextEditor()) {
                        searchController.scheduleRefresh(true);
                    }
                }
            }

            public void afterTextChanged(Editable s) {}
        });
        if (savedInstanceState != null) {
            String path = savedInstanceState.getString("draft_file");
            if (path != null) {
                draftFile = new File(path);
                ACTIVE_DRAFTS.add(draftFile.getAbsolutePath());
                try (InputStream input = new FileInputStream(draftFile)) {
                    restoredDraft = new String(Util.readAll(input, 16 * 1024 * 1024),
                            StandardCharsets.UTF_8);
                    restoredEditing = savedInstanceState.getBoolean("draft_editing");
                    restoredSourceHash = savedInstanceState.getByteArray("draft_source_hash");
                    restoredConflict = savedInstanceState.getBoolean("draft_conflict");
                } catch (IOException e) {
                    PillNotifications.makeText(this, getString(R.string.save_failed, e.getMessage()),
                            PillNotifications.LENGTH_LONG).show();
                }
            }
        }
        if (savedInstanceState != null) {
            pendingCommentEditorRestore = PendingCommentEditorCodec.parse(
                    savedInstanceState.getString("comment_editor_state"));
        }
        cleanupStaleDrafts();
        View backButton = findViewById(R.id.viewer_back);
        backButton.setOnClickListener(v -> onBackPressed());
        bindHeaderIconViews(backButton);

        fontSettings = createFontSettingsStore();
        SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        fontSettings.migrateIfNeeded(prefs);
        fontSettings.loadForCurrentMode();
        wrap = prefs.getBoolean(KEY_WRAP, true);
        showWhitespace = prefs.getBoolean(KEY_WHITESPACE, false);
        showLineNumbers = prefs.getBoolean(KEY_LINE_NUMBERS, false);
        syntaxEnabled = prefs.getBoolean(KEY_SYNTAX, true);
        darkTheme = ThemeUtil.isNight(this);
        palette = new SyntaxHighlighter.Palette(
                color(R.color.syntax_keyword),
                color(R.color.syntax_string),
                color(R.color.syntax_comment),
                color(R.color.syntax_number),
                color(R.color.syntax_function),
                color(R.color.syntax_annotation));
        scaleDetector = new ScaleGestureDetector(this,
                new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                    @Override
                    public boolean onScaleBegin(ScaleGestureDetector detector) {
                        if (loaded == null || !editing) {
                            return false;
                        }
                        pinching = true;
                        float focusScreenX = detector.getFocusX() + windowOffsetX;
                        float focusScreenY = detector.getFocusY() + windowOffsetY;
                        if ((isPreviewActive() || isHexEditing()) && webView != null) {
                            capturePreviewAnchor(focusScreenX, focusScreenY);
                        } else {
                            captureTextZoomAnchor(focusScreenX, focusScreenY);
                        }
                        return true;
                    }

                    @Override
                    public boolean onScale(ScaleGestureDetector detector) {
                        if (loaded == null || !editing) {
                            return false;
                        }
                        float currentSize = fontSettings.fontSize();
                        float next = currentSize * detector.getScaleFactor();
                        next = Math.max(FontSettingsStore.MIN_FONT_SIZE,
                                Math.min(FontSettingsStore.MAX_FONT_SIZE, next));
                        if (Math.abs(next - currentSize) >= 0.1f) {
                            fontSettings.setFontSize(next);
                            applyFontSize();
                        }
                        return true;
                    }

                    @Override
                    public void onScaleEnd(ScaleGestureDetector detector) {
                        pinching = false;
                        fontSettings.save();
                        // Let the final layout pass finish and restore the anchor once
                        // more before forgetting it.
                        contentView.postDelayed(() -> {
                            if (!pinching) {
                                zoomAnchorValid = false;
                            }
                        }, 200L);
                        headerScrollController.lastScrollY = -1;
                        headerScrollController.scrollDownAmount = 0;
                        headerScrollController.scrollUpAmount = 0;
                    }
                });
        applyFontSettings();
        applyWrap();
        applyWhitespace();
        applyLineNumbers();

        headerView.post(() -> {
            headerScrollController.headerFullHeight = headerView.getHeight();
            applyTextReadingMetrics();
            applyWebHeaderHeightVariable(true);
        });
        contentView.addOnLayoutChangeListener((view, left, top, right, bottom,
                                               oldLeft, oldTop, oldRight, oldBottom) -> {
            if (zoomAnchorValid) {
                restoreTextAnchor();
            }
        });
        editor.addOnLayoutChangeListener((view, left, top, right, bottom,
                                          oldLeft, oldTop, oldRight, oldBottom) -> {
            if (zoomAnchorValid && zoomAnchorEditor) restoreTextAnchor();
        });
        verticalScroll.getViewTreeObserver().addOnScrollChangedListener(() -> {
            if (!editing && !isPreviewActive()) {
                handleDocumentScroll(verticalScroll.getScrollY());
            }
        });
        editor.getViewTreeObserver().addOnScrollChangedListener(() -> {
            if (showsTextEditor()) {
                handleDocumentScroll(editor.getScrollY());
            }
        });
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            editor.setOnScrollChangeListener((view, scrollX, scrollY, oldScrollX, oldScrollY) -> {
                if (showsTextEditor()) {
                    handleDocumentScroll(scrollY);
                }
            });
            verticalScroll.setOnScrollChangeListener((view, scrollX, scrollY, oldScrollX, oldScrollY) -> {
                if (!editing && !isPreviewActive()) {
                    handleDocumentScroll(scrollY);
                }
            });
        }
        installEditorFling();

        hadStorageAccess = StorageAccess.hasAccess(this);
        handleIntent(getIntent());
    }

    private void cleanupStaleDrafts() {
        if (draftFile != null) return;
        File[] files = getCacheDir().listFiles();
        if (files == null) return;
        long now = System.currentTimeMillis();
        for (File file : files) {
            if (file.isDirectory() && file.getName().startsWith("epub-")) {
                EpubParser.deleteDirectory(file);
                continue;
            }
            if (!file.isFile() || !file.getName().startsWith("draft-")
                    || !file.getName().endsWith(".txt")
                    || ACTIVE_DRAFTS.contains(file.getAbsolutePath())) {
                continue;
            }
            // Other ViewerActivity instances may own drafts in the same cache
            // directory. Skip active ones and only remove sufficiently old files.
            long modified = file.lastModified();
            if (modified > 0 && now - modified > DRAFT_MAX_AGE_MS) {
                //noinspection ResultOfMethodCallIgnored
                file.delete();
            }
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions,
                                           int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQUEST_RECORD_AUDIO) return;
        Runnable action = pendingRecordAudioAction;
        pendingRecordAudioAction = null;
        boolean granted = grantResults != null && grantResults.length > 0
                && grantResults[0] == PackageManager.PERMISSION_GRANTED;
        if (granted && action != null) {
            action.run();
        } else {
            PillNotifications.makeText(this, R.string.comment_audio_permission_denied,
                    PillNotifications.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        activityResumed = true;
        boolean access = StorageAccess.hasAccess(this);
        StorageAccess.rememberAccess(this);
        if (access && !hadStorageAccess && loaded != null) {
            if (webView != null) {
                if (kind == Kind.MARKDOWN && isPreviewActive()) {
                    refreshRelatedImages(webView);
                } else if (kind == Kind.HTML && isPreviewActive()) {
                    previewLoaded = false;
                    renderContent(false);
                }
            }
            if (uri != null && loaded.originalBytes != null
                    && (resolvedDocumentFile == null || !resolvedDocumentFile.isFile())
                    && kind != Kind.IMAGE) {
                startDocumentPathSearch(loaded, displayName, uri, documentSession.loadToken);
            }
        }
        hadStorageAccess = access;
        reloadCommentsFromStore();
        scheduleDocumentWatch(400L);
        updateStatusBarVisibility();
    }

    private void reloadCommentsFromStore() {
        if (loaded == null || loading || activeCommentEditor != null
                || pendingCommentEditorRestore != null) {
            return;
        }
        if (!(!loaded.isBinary() || kind == Kind.PDF || kind == Kind.IMAGE
                || kind == Kind.COMIC)) return;
        String key = currentCommentKey();
        if (key == null) return;
        List<DocumentComment> fresh = CommentStore.load(this, key);
        commentController.comments.clear();
        commentController.comments.addAll(fresh);
        if (!loaded.isBinary() && kind != Kind.IMAGE) {
            String text = showsTextEditor() ? editor.getText().toString()
                    : (previewText != null ? previewText : loaded.text);
            reconcileComments(text);
        } else {
            updateCommentOverlays();
        }
    }

    @Override
    protected void onPause() {
        activityResumed = false;
        audioPlayer.stop();
        saveReadingPosition();
        saveCurrentDocumentMode();
        persistComments();
        if (documentWatcher != null) documentWatcher.cancelPending();
        super.onPause();
    }

    private void handleIntent(Intent intent) {
        allowExternalResources = false;
        hasExternalReferences = false;
        if (intent == null) {
            showError(getString(R.string.error_no_file));
            return;
        }
        commentController.pendingCommentId = intent.getLongExtra(EXTRA_COMMENT_ID, -1);
        pendingStartEditing = intent.getBooleanExtra(EXTRA_START_EDITING, false);
        String relatedDir = intent.getStringExtra(EXTRA_RELATED_DIR);
        relatedDirHint = relatedDir == null || relatedDir.trim().isEmpty()
                ? null : new File(relatedDir.trim());
        AppLog.log("VIEWER", "intent action=" + intent.getAction()
                + " data=" + intent.getData()
                + " local=" + intent.getStringExtra(EXTRA_LOCAL_PATH)
                + " related=" + relatedDir
                + " type=" + intent.getType()
                + " flags=0x" + Integer.toHexString(intent.getFlags())
                + " clip=" + (intent.getClipData() != null)
                + " uriPermission=" + persistedUriPermissionState(intent.getData())
                + " commentId=" + commentController.pendingCommentId
                + " storageAccess=" + StorageAccess.hasAccess(this));

        String action = intent.getAction();
        if (Intent.ACTION_SEND.equals(action)
                && intent.getType() != null
                && intent.getType().startsWith("text/")) {
            allowMarkdownPreview = false;
            String text = intent.getStringExtra(Intent.EXTRA_TEXT);
            Uri stream = DocumentSupport.getStreamExtra(intent);
            if (text != null) {
                String subject = DocumentSupport.sanitizeDisplayName(intent.getStringExtra(Intent.EXTRA_SUBJECT));
                displayName = subject != null && !subject.trim().isEmpty()
                        ? subject.trim() : getString(R.string.shared_text);
                TextLoader.Result result = TextLoader.fromSharedText(
                        text, getString(R.string.shared_text));
                bindSharedText(result);
                return;
            }
            if (stream != null) {
                uri = stream;
            }
        }

        displayName = null;
        openedLocalFile = null;
        resolvedDocumentFile = null;
        if (uri == null) {
            uri = intent.getData();
        }
        if (uri == null) {
            String localPath = intent.getStringExtra(EXTRA_LOCAL_PATH);
            if (localPath != null) {
                File localFile = new File(localPath);
                boolean appPrivate = isAppPrivateFile(localFile);
                boolean hasStorageAccess = StorageAccess.hasAccess(this);
                boolean exists = localFile.isFile();
                boolean allowed = appPrivate || Util.isAllowedStorageFile(localFile);
                AppLog.log("VIEWER", "local path path=" + localPath
                        + " exists=" + exists + " appPrivate=" + appPrivate
                        + " storageAccess=" + hasStorageAccess
                        + " allowed=" + allowed);
                if ((appPrivate || hasStorageAccess) && exists && allowed) {
                    openedLocalFile = localFile;
                    displayName = localFile.getName();
                    allowExternalResources = externalResourcesController.isPersisted();
                    loadFile();
                    return;
                }
                AppLog.log("VIEWER", "local path rejected path=" + localPath);
            }
            if (intent.hasExtra(Intent.EXTRA_TEXT)) {
                TextLoader.Result result =
                        TextLoader.fromSharedText(intent.getStringExtra(Intent.EXTRA_TEXT),
                                getString(R.string.shared_text));
                displayName = getString(R.string.shared_text);
                bindSharedText(result);
                return;
            }
            showError(getString(R.string.error_no_file));
            return;
        }

        if ("file".equalsIgnoreCase(uri.getScheme())) {
            // A file:// URI from another app can point into this app's sandbox or
            // at any file the app can read. Only provider-backed content://
            // documents are accepted from external intents.
            AppLog.log("VIEWER", "rejected file uri=" + uri);
            uri = null;
            showError(getString(R.string.error_unsupported_location));
            return;
        }
        AppLog.log("VIEWER", "content target uri=" + uri
                + " scheme=" + uri.getScheme()
                + " authority=" + uri.getAuthority()
                + " last=" + uri.getLastPathSegment()
                + " uriPermission=" + persistedUriPermissionState(uri));

        if (displayName == null || displayName.trim().isEmpty()) {
            displayName = DocumentSupport.sanitizeDisplayName(Util.queryDisplayName(this, uri));
        }
        if (displayName == null || displayName.trim().isEmpty()) {
            displayName = getString(R.string.default_file_name);
        }
        currentUriPersisted = persistPermission(uri);
        AppLog.log("VIEWER", "uri permission persisted=" + currentUriPersisted
                + " uri=" + uri + " uriPermission="
                + persistedUriPermissionState(uri));
        allowExternalResources = externalResourcesController.isPersisted();
        loadFile();
    }

    private boolean persistPermission(Uri target) {
        if (target == null || !"content".equals(target.getScheme())) {
            return false;
        }
        try {
            int flags = getIntent().getFlags() & (Intent.FLAG_GRANT_READ_URI_PERMISSION
                    | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            AppLog.log("VIEWER", "persistPermission uri=" + target
                    + " grantFlags=0x" + Integer.toHexString(flags));
            if (flags != 0) {
                try {
                    getContentResolver().takePersistableUriPermission(target, flags);
                    AppLog.log("VIEWER", "takePersistable ok uri=" + target);
                } catch (Exception e) {
                    AppLog.log("VIEWER", "takePersistable failed uri=" + target
                            + " error=" + e + " at=" + DocumentSupport.firstStackFrame(e));
                }
            }
            for (android.content.UriPermission permission
                    : getContentResolver().getPersistedUriPermissions()) {
                if (target.equals(permission.getUri())) {
                    AppLog.log("VIEWER", "persisted permission matched uri=" + target
                            + " read=" + permission.isReadPermission()
                            + " write=" + permission.isWritePermission());
                    if (permission.isReadPermission()) return true;
                }
            }
        } catch (Exception e) {
            AppLog.log("VIEWER", "persistPermission check failed uri=" + target
                    + " error=" + e);
        }
        AppLog.log("VIEWER", "persisted permission not found uri=" + target);
        return false;
    }

    private String persistedUriPermissionState(Uri target) {
        if (target == null) return "noUri";
        try {
            for (android.content.UriPermission permission
                    : getContentResolver().getPersistedUriPermissions()) {
                if (target.equals(permission.getUri())) {
                    return "persisted(read=" + permission.isReadPermission()
                            + ",write=" + permission.isWritePermission() + ")";
                }
            }
            return "notPersisted";
        } catch (Exception e) {
            return "error=" + e;
        }
    }

    private boolean isAppPrivateFile(File file) {
        if (file == null) return false;
        try {
            String canonical = file.getCanonicalPath();
            for (File root : new File[]{getFilesDir(), getCacheDir()}) {
                if (root == null) continue;
                String rootPath = root.getCanonicalPath();
                if (canonical.startsWith(rootPath + File.separator)) return true;
            }
        } catch (Exception ignored) {
            // Not an app-private path.
        }
        return false;
    }

    private MarkdownToolbarController createMarkdownToolbarController() {
        return new MarkdownToolbarController(this, new MarkdownToolbarController.Host() {
            @Override public boolean canFormat() {
                return !destroyed && loaded != null && kind == Kind.MARKDOWN
                        && showsTextEditor() && !saving && !loading;
            }
            @Override public boolean canShowToolbar() {
                return loaded != null && !loading && kind == Kind.MARKDOWN
                        && showsTextEditor();
            }
            @Override public void ensureEditorInitialized() {
                ViewerActivity.this.ensureEditorInitialized();
            }
            @Override public EditText editor() { return editor; }
            @Override public int dp(int value) { return ViewerActivity.this.dp(value); }
            @Override public int color(int resourceId) {
                return ViewerActivity.this.color(resourceId);
            }
        });
    }

    private TodoDocumentController createTodoDocumentController() {
        return new TodoDocumentController(this, new TodoDocumentController.Host() {
            @Override public ObservableWebView webView() { return webView; }
            @Override public boolean isTodoDocument() { return kind == Kind.TODO; }
            @Override public boolean isPreviewActive() { return ViewerActivity.this.isPreviewActive(); }
            @Override public boolean isDestroyed() { return destroyed; }
            @Override public int imeBottomInset() { return ViewerActivity.this.imeBottomInset; }
            @Override public View screenRoot() { return screenRoot; }
            @Override public int dp(int value) { return ViewerActivity.this.dp(value); }
            @Override public void cancelPendingToolbarTapToggle() {
                ViewerActivity.this.cancelPendingToolbarTapToggle();
            }
            @Override public boolean isPillImeTracking() {
                return todoPillController != null && todoPillController.isImeTracking();
            }
            @Override public void onTodoSubpageChanged() {
                if (todoPillController != null) todoPillController.updateVisibility();
            }
        });
    }

    private ImagePreviewController createImagePreviewController() {
        return new ImagePreviewController(this, new ImagePreviewController.Host() {
            @Override public boolean isDestroyed() { return destroyed; }
            @Override public boolean isNetworkAllowed() { return ViewerActivity.this.isNetworkAllowed(); }
            @Override public boolean areExternalResourcesAllowed() { return allowExternalResources; }
            @Override public boolean isDarkTheme() { return darkTheme; }
            @Override public boolean isPreviewActive() { return ViewerActivity.this.isPreviewActive(); }
            @Override public boolean isHexEditing() { return ViewerActivity.this.isHexEditing(); }
            @Override public boolean isPinching() { return pinching; }
            @Override public boolean isBasePreviewKind() {
                return (kind == Kind.IMAGE || kind == Kind.PDF || kind == Kind.COMIC)
                        && ViewerActivity.this.isPreviewActive();
            }
            @Override public boolean isBaseZoomableKind() {
                return (kind == Kind.IMAGE || kind == Kind.COMIC)
                        && ViewerActivity.this.isPreviewActive()
                        && !ViewerActivity.this.isHexEditing();
            }
            @Override public boolean canOpenMarkdownPreview() {
                return loaded != null && !loading && kind == Kind.MARKDOWN
                        && ViewerActivity.this.isPreviewActive();
            }
            @Override public boolean isTouchOnDocumentArea(MotionEvent event) {
                return ViewerActivity.this.isTouchOnDocumentArea(event);
            }
            @Override public ObservableWebView webView() { return webView; }
            @Override public FrameLayout contentArea() { return contentArea; }
            @Override public void cancelWebViewTouch(MotionEvent event) {
                ViewerActivity.this.cancelWebViewTouch(event);
            }
            @Override public WebResourceResponse interceptResource(WebResourceRequest request) {
                return ViewerActivity.this.interceptHtmlResource(request);
            }
            @Override public WebResourceResponse interceptResourceUrl(String url) {
                return ViewerActivity.this.interceptHtmlResource(
                        url == null ? null : Uri.parse(url), null);
            }
            @Override public boolean handlePreImeBack() {
                return todoDocumentController != null && todoDocumentController.handlePreImeBack();
            }
            @Override public void handleDocumentScroll(int scrollY) {
                ViewerActivity.this.handleDocumentScroll(scrollY);
            }
            @Override public void resetHeader() { ViewerActivity.this.resetHeader(); }
            @Override public void updateEditorControls() {
                ViewerActivity.this.updateEditorControls();
            }
            @Override public void cancelPendingToolbarTapToggle() {
                ViewerActivity.this.cancelPendingToolbarTapToggle();
            }
            @Override public void closeSearchIfVisible() {
                if (searchController.isVisible()) searchController.close();
            }
            @Override public int color(int resourceId) {
                return ViewerActivity.this.color(resourceId);
            }
        });
    }

    private MarkdownHeadingsController createMarkdownHeadingsController() {
        return new MarkdownHeadingsController(this, new MarkdownHeadingsController.Host() {
            @Override public boolean isDestroyed() { return destroyed; }
            @Override public boolean isLoading() { return loading; }
            @Override public boolean hasLoaded() { return loaded != null; }
            @Override public boolean isPreviewActive() { return ViewerActivity.this.isPreviewActive(); }
            @Override public boolean isPdfDocument() { return kind == Kind.PDF; }
            @Override public boolean isMarkdownLike() {
                return kind == Kind.MARKDOWN || kind == Kind.FB2 || kind == Kind.EPUB
                        || kind == Kind.DOCX || kind == Kind.RTF;
            }
            @Override public List<PdfTextExtractor.OutlineItem> pdfOutline() {
                return pdfSession == null ? Collections.emptyList() : pdfSession.getOutline();
            }
            @Override public int currentPdfPage() { return pageCurrentPage; }
            @Override public ObservableWebView webView() { return webView; }
            @Override public void jumpToPage(int page) { ViewerActivity.this.jumpToPage(page); }
            @Override public void jumpToMarkdownHeading(String id) {
                ViewerActivity.this.jumpToMarkdownHeading(id);
            }
            @Override public void toast(int resourceId) {
                PillNotifications.makeText(ViewerActivity.this, resourceId,
                        PillNotifications.LENGTH_SHORT).show();
            }
            @Override public int dp(int value) { return ViewerActivity.this.dp(value); }
            @Override public int color(int resourceId) {
                return ViewerActivity.this.color(resourceId);
            }
        });
    }

    private ExternalResourcesController createExternalResourcesController() {
        return new ExternalResourcesController(this, new ExternalResourcesController.Host() {
            @Override public boolean hasLoaded() { return loaded != null; }
            @Override public String previewText() { return previewText; }
            @Override public String loadedText() { return loaded == null ? null : loaded.text; }
            @Override public boolean hasReferences() { return hasExternalReferences; }
            @Override public boolean isAllowed() { return allowExternalResources; }
            @Override public void setAllowed(boolean allowed) { allowExternalResources = allowed; }
            @Override public boolean isMarkdownDocument() { return kind == Kind.MARKDOWN; }
            @Override public boolean isPreviewActive() { return ViewerActivity.this.isPreviewActive(); }
            @Override public boolean isLoading() { return loading; }
            @Override public boolean isEditing() { return editing; }
            @Override public boolean isEditable() { return loadedEditable; }
            @Override public boolean isDarkTheme() { return darkTheme; }
            @Override public Uri documentUri() { return uri; }
            @Override public File openedLocalFile() { return openedLocalFile; }
            @Override public void setPreviewHtml(String html) { previewHtml = html; }
            @Override public void setPreviewLoaded(boolean value) { previewLoaded = value; }
            @Override public void updateEditorControls() {
                ViewerActivity.this.updateEditorControls();
            }
            @Override public void renderContent(boolean resetScroll) {
                ViewerActivity.this.renderContent(resetScroll);
            }
            @Override public void openExternalLink(String url) {
                ViewerActivity.this.openExternalLink(url);
            }
            @Override public void toast(int resourceId) {
                PillNotifications.makeText(ViewerActivity.this, resourceId,
                        PillNotifications.LENGTH_SHORT).show();
            }
            @Override public int dp(int value) { return ViewerActivity.this.dp(value); }
            @Override public int color(int resourceId) {
                return ViewerActivity.this.color(resourceId);
            }
        });
    }

    private FontSettingsStore createFontSettingsStore() {
        return new FontSettingsStore(this, new FontSettingsStore.Host() {
            @Override public boolean isEditing() { return editing; }
            @Override public boolean isMarkdownDocument() { return kind == Kind.MARKDOWN; }
            @Override public String commentKey() { return currentCommentKey(); }
        });
    }

    private void showFontSettingsDialog() {
        if (editing || !supportsFontSettingsKind()) return;
        new FontSettingsDialog(this, fontSettings, new FontSettingsDialog.Host() {
            @Override public boolean isEditing() { return editing; }
            @Override public boolean supportsKind() { return supportsFontSettingsKind(); }
            @Override public boolean isDestroyed() { return destroyed; }
            @Override public boolean isFinishing() { return ViewerActivity.this.isFinishing(); }
            @Override public void hideHeader() { ViewerActivity.this.hideHeader(); }
            @Override public void showHeader() { ViewerActivity.this.showHeader(); }
            @Override public void applyWithAnchor() { applyFontSettingsWithAnchor(); }
            @Override public int dp(int value) { return ViewerActivity.this.dp(value); }
            @Override public int color(int resourceId) {
                return ViewerActivity.this.color(resourceId);
            }
            @Override public Typeface monospaceTypeface() {
                return ViewerActivity.this.monospaceTypeface();
            }
        }).show();
    }

    private TodoPillController createTodoPillController() {
        return new TodoPillController(this, new TodoPillController.Host() {
            @Override public ObservableWebView webView() { return webView; }
            @Override public boolean isTodoDocument() { return kind == Kind.TODO; }
            @Override public boolean isPreviewActive() { return ViewerActivity.this.isPreviewActive(); }
            @Override public boolean isLoading() { return loading; }
            @Override public boolean isEditable() { return loadedEditable; }
            @Override public boolean isSubpageOpen() { return todoDocumentController.isSubpageOpen(); }
            @Override public int imeBottomInset() { return ViewerActivity.this.imeBottomInset; }
            @Override public int systemBarBottomInset() { return ViewerActivity.this.systemBarBottomInset; }
            @Override public View screenRoot() { return screenRoot; }
            @Override public int dp(int value) { return ViewerActivity.this.dp(value); }
            @Override public int color(int resourceId) { return ViewerActivity.this.color(resourceId); }
        });
    }

    private ViewerSearchController createSearchController() {
        return new ViewerSearchController(this, new ViewerSearchController.Host() {
            @Override public boolean hasDocument() { return loaded != null; }
            @Override public boolean isLoading() { return loading; }
            @Override public boolean showsTextEditor() { return showsTextEditor(); }
            @Override public boolean isPreviewActive() { return isPreviewActive(); }
            @Override public boolean isHexEditing() { return isHexEditing(); }
            @Override public EditText editor() { return editor; }
            @Override public TextView contentView() { return contentView; }
            @Override public ObservableWebView webView() { return webView; }
            @Override public WrapHorizontalScrollView horizontalScroll() { return horizontalScroll; }
            @Override public ScrollView verticalScroll() { return verticalScroll; }
            @Override public int color(int resourceId) { return ViewerActivity.this.color(resourceId); }
            @Override public int dp(int value) { return ViewerActivity.this.dp(value); }
            @Override public void clearDocumentUserScrollState() {
                ViewerActivity.this.clearDocumentUserScrollState();
            }
        });
    }

    private PaddleOcrController createOcrController() {
        return new PaddleOcrController(new PaddleOcrController.Host() {
            @Override public Context appContext() { return getApplicationContext(); }
            @Override public boolean isDestroyed() { return destroyed; }
            @Override public boolean isLoading() { return loading; }
            @Override public boolean hasDocument() { return loaded != null; }
            @Override public boolean isPreviewActive() { return isPreviewActive(); }
            @Override public boolean isPreviewReady() { return commentController.previewCommentsReady; }
            @Override public PaddleOcrController.Target currentTarget() {
                if (kind == Kind.IMAGE) return PaddleOcrController.Target.IMAGE;
                if (kind == Kind.COMIC) return PaddleOcrController.Target.COMIC;
                return null;
            }
            @Override public byte[] documentBytes() { return loaded == null ? null : loaded.data; }
            @Override public File documentFile() {
                return resolvedDocumentFile != null ? resolvedDocumentFile : openedLocalFile;
            }
            @Override public int currentComicPage() { return pageCurrentPage; }
            @Override public int totalComicPages() { return pageTotalPages; }
            @Override public List<File> comicPageFiles() { return comicPageFiles; }
            @Override public ObservableWebView webView() { return webView; }
            @Override public void postToUi(Runnable action) { runOnUiThread(action); }
            @Override public String string(int resId) { return getString(resId); }
            @Override public void showProgress(List<ProcessingProgressView.Task> tasks) {
                if (progress == null || destroyed) return;
                if (progress.getVisibility() != View.VISIBLE) progress.showIndicator();
                progress.setTasks(tasks);
            }
            @Override public void hideProgress() {
                if (progress != null) progress.hideIndicator();
            }
            @Override public void toast(int resId) {
                PillNotifications.makeText(ViewerActivity.this, resId,
                        PillNotifications.LENGTH_SHORT).show();
            }
            @Override public PaddleOcr.Language loadLanguage() { return loadOcrLanguage(); }
        });
    }

    private DocumentWatcher createDocumentWatcher() {
        return new DocumentWatcher(new DocumentWatcher.Host() {
            @Override public Context appContext() { return getApplicationContext(); }
            @Override public boolean isDestroyed() { return destroyed; }
            @Override public boolean isActivityResumed() { return activityResumed; }
            @Override public boolean isLoading() { return loading; }
            @Override public boolean isSaving() { return saving; }
            @Override public boolean hasDocument() { return loaded != null; }
            @Override public Uri currentUri() { return uri; }
            @Override public File openedLocalFile() { return openedLocalFile; }
            @Override public File resolvedDocumentFile() { return resolvedDocumentFile; }
            @Override public void onWatchStateChanged() { updateEditorControls(); }
            @Override public void postToUi(Runnable action) { runOnUiThread(action); }
        });
    }

    void clearDocumentWatch() {
        if (documentWatcher != null) documentWatcher.clear();
    }

    private void resetDocumentWatchBaseline() {
        if (documentWatcher == null) return;
        if (loaded == null || (uri == null && openedLocalFile == null)) {
            documentWatcher.clear();
            updateEditorControls();
            return;
        }
        final boolean metadataOnly = kind == Kind.COMIC;
        byte[] snapshotBytes = null;
        if (!metadataOnly && !loaded.truncated) {
            snapshotBytes = loaded.originalBytes;
            if (snapshotBytes == null && loaded.isBinary()) snapshotBytes = loaded.data;
        }
        documentWatcher.resetBaseline(uri,
                openedLocalFile != null ? openedLocalFile : resolvedDocumentFile,
                metadataOnly, snapshotBytes);
    }

    /**
     * Path resolution can switch the watched source from a content URI to a
     * real file. Rebase metadata for that file without forgetting that the
     * document may already have changed while the lookup was running.
     */
    void rebaseDocumentWatchOnResolvedFile(final File resolvedFile) {
        if (documentWatcher == null || loaded == null || resolvedFile == null) return;
        final boolean metadataOnly = kind == Kind.COMIC;
        byte[] snapshotBytes = !metadataOnly && !loaded.truncated
                ? loaded.originalBytes : null;
        documentWatcher.rebase(resolvedFile, metadataOnly, snapshotBytes);
    }

    private void scheduleDocumentWatch(long delayMs) {
        if (documentWatcher != null) documentWatcher.schedule(delayMs);
    }

    private boolean isDocumentChangeDetected() {
        return documentWatcher != null && documentWatcher.isChangeDetected();
    }

    private void openFileLocation() {
        if (loading) return;
        final File document = currentDocumentFile();
        final File folder = document != null ? document.getParentFile() : null;
        Uri folderUri = folder != null && folder.isDirectory()
                ? DocumentSupport.externalStorageDocumentUri(folder) : null;
        if (folderUri == null && uri != null && "content".equals(uri.getScheme())) {
            folderUri = DocumentSupport.parentDocumentUri(uri);
        }
        AppLog.log("VIEWER", "openLocation document=" + document
                + " folder=" + folder + " folderUri=" + folderUri
                + " uri=" + uri);
        if (folderUri != null) {
            Intent viewFolder = new Intent(Intent.ACTION_VIEW);
            viewFolder.setDataAndType(folderUri, "vnd.android.document/directory");
            viewFolder.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            try {
                startActivity(viewFolder);
                AppLog.log("VIEWER", "openLocation started directory uri=" + folderUri);
                return;
            } catch (Exception e) {
                AppLog.log("VIEWER", "openLocation directory failed uri=" + folderUri
                        + " error=" + e);
            }
            Intent genericFolder = new Intent(Intent.ACTION_VIEW, folderUri);
            genericFolder.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            try {
                startActivity(genericFolder);
                AppLog.log("VIEWER", "openLocation started generic uri=" + folderUri);
                return;
            } catch (Exception e) {
                AppLog.log("VIEWER", "openLocation generic failed uri=" + folderUri
                        + " error=" + e);
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                try {
                    Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                    picker.addCategory(Intent.CATEGORY_OPENABLE);
                    picker.setType("*/*");
                    picker.putExtra(DocumentsContract.EXTRA_INITIAL_URI, folderUri);
                    startActivity(picker);
                    AppLog.log("VIEWER", "openLocation started picker uri=" + folderUri);
                    return;
                } catch (Exception e) {
                    AppLog.log("VIEWER", "openLocation picker failed uri=" + folderUri
                            + " error=" + e);
                }
            }
        }
        if (folder != null && folder.isDirectory()) {
            try {
                Intent legacy = new Intent(Intent.ACTION_VIEW);
                legacy.setDataAndType(Uri.fromFile(folder), "resource/folder");
                legacy.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                startActivity(legacy);
                AppLog.log("VIEWER", "openLocation started legacy folder=" + folder);
                return;
            } catch (Exception e) {
                AppLog.log("VIEWER", "openLocation legacy failed folder=" + folder
                        + " error=" + e);
            }
        }
        AppLog.log("VIEWER", "openLocation unavailable document=" + document
                + " folder=" + folder + " folderUri=" + folderUri + " uri=" + uri);
        PillNotifications.makeText(this, R.string.location_unavailable, PillNotifications.LENGTH_SHORT).show();
    }

    private void requestReload() {
        if (loading || saving) return;
        saveReadingPosition();
        final ScrollState fallback = captureReloadScrollState();
        final ReloadPosition basePosition = captureReloadPosition(fallback, null);
        final boolean captureWebAnchor = fallback != null && fallback.mode == 1
                && webView != null && (isPreviewActive() || isHexEditing());
        final int capturedLoadToken = documentSession.loadToken;
        final String[] capturedAnchor = {null};
        final Runnable proceed = () -> {
            if (destroyed) return;
            final ReloadPosition position = basePosition == null ? null
                    : basePosition.withWebAnchor(capturedAnchor[0]);
            confirmSaveChanges(() -> {
                documentSession.pendingReloadKind = kind;
                documentSession.pendingReloadPosition = position;
                restoredConflict = false;
                loadFile(true);
            });
        };
        if (captureWebAnchor) {
            webView.evaluateJavascript(ReloadAnchorScripts.CAPTURE, value -> {
                if (destroyed || capturedLoadToken != documentSession.loadToken) return;
                capturedAnchor[0] = DocumentSupport.decodeEvaluateString(value);
                proceed.run();
            });
        } else {
            proceed.run();
        }
    }

    ScrollState captureReloadScrollState() {
        if (loaded == null) return null;
        // A standalone image preview uses WebView zoom/pan state that is not
        // preserved across a reload, so restoring pixel offsets is misleading.
        if (kind == Kind.IMAGE && !isHexEditing()) return null;
        ScrollState state = captureScrollState();
        if (state.mode == 2 && !showsTextEditor()) return null;
        if (state.mode == 1 && !(isPreviewActive() || isHexEditing())) return null;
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
            TextView view = fallback.mode == 2 ? editor : contentView;
            Layout layout = view.getLayout();
            CharSequence content = view.getText();
            if (layout != null && content != null && content.length() > 0) {
                int textTop = fallback.mode == 2
                        ? view.getTotalPaddingTop()
                        : horizontalScroll.getTop() + contentView.getTop()
                                + contentView.getTotalPaddingTop();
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
        if (target == null || destroyed) return;
        try {
            target.evaluateJavascript(ReloadAnchorScripts.DIAGNOSTICS, value -> {
                if (destroyed) return;
                String data = DocumentSupport.decodeEvaluateString(value);
                if (data == null) data = value;
                AppLog.log("EPUB", "diag " + stage + " kind=" + kind
                        + " gen=" + generation + "/" + documentSession.restoreScrollGeneration
                        + " currentView=" + (webView == target)
                        + " previewReady=" + previewPageReady
                        + " data=" + data);
            });
        } catch (Exception e) {
            AppLog.log("EPUB", "diag " + stage + " error=" + e);
        }
    }

    void logEpubScroll(ObservableWebView view, int scrollY) {
        if (kind != Kind.EPUB || view == null || destroyed) return;
        long now = SystemClock.uptimeMillis();
        if (lastEpubScrollLogAt > 0 && now - lastEpubScrollLogAt < 100L) return;
        if (scrollY == lastEpubScrollLogY && now - lastEpubScrollLogAt < 400L) return;
        lastEpubScrollLogAt = now;
        lastEpubScrollLogY = scrollY;
        AppLog.log("EPUB", "scroll y=" + scrollY
                + " range=" + view.contentScrollRange()
                + " extent=" + view.contentScrollExtent()
                + " offset=" + view.contentScrollOffset()
                + " user=" + view.isUserScrollActive()
                + " restoring=" + headerScrollController.suppressHeaderDuringPositionRestore
                + " pendingAnchor=" + (documentSession.pendingWebAnchorScript != null)
                + " pendingScroll=" + documentSession.pendingWebScroll
                + " smooth=" + documentSession.smoothWebRestoreActive
                + " generation=" + documentSession.restoreScrollGeneration);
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
        final PdfPreview.Session session = pdfSession;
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

    void bind(TextLoader.Result result, SyntaxHighlighter.Language detected,
                      CharSequence highlighted, Kind newKind, String html, boolean editable,
                      boolean preserveState, PdfPreview.Session previewSession,
                      File resourceRoot, int comicPageCount, int comicPage,
                      List<File> comicPageFiles, String contentHash) {
        currentDocumentHash = contentHash != null ? contentHash
                : (result != null && result.originalBytes != null
                ? RecentFiles.sha256Hex(result.originalBytes) : null);
        cancelRestoreScrollAnimation();
        imagePreviewController.resetZoomGesture();
        epubResourceRoot = (newKind == Kind.EPUB || newKind == Kind.COMIC)
                ? resourceRoot : null;
        if (resourceRoot != null) epubResourceRoots.add(resourceRoot);
        boolean preserve = preserveState && loaded != null;
        boolean keepPreview = preserve && canKeepRenderedPreview();
        CachedDocument restoreCache = documentSession.pendingCachedRestore;
        boolean cachedPreview = restoreCache != null && restoreCache.webView != null
                && restoreCache.previewLoaded;
        adoptPdfSession(newKind == Kind.PDF ? previewSession : null);
        if (newKind == Kind.COMIC) {
            pageTotalPages = Math.max(1, comicPageCount);
            pageCurrentPage = Math.max(1, Math.min(pageTotalPages,
                    comicPage > 0 ? comicPage : 1));
            this.comicPageFiles = comicPageFiles == null
                    ? Collections.emptyList() : new ArrayList<>(comicPageFiles);
        } else {
            this.comicPageFiles = Collections.emptyList();
        }
        if (ocrController != null) ocrController.reset();
        loading = false;
        loaded = result;
        loadedEditable = editable;
        language = detected;
        highlightedText = highlighted;
        kind = newKind;
        previewHtml = html;
        previewLoaded = keepPreview || cachedPreview;
        if (restoreCache != null && restoreCache.webView != null) {
            ObservableWebView restoredView = restoreCache.webView;
            if (restoredView.getParent() instanceof ViewGroup) {
                ((ViewGroup) restoredView.getParent()).removeView(restoredView);
            }
            webView = restoredView;
            contentArea.addView(restoredView, 1, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
            relatedImages = restoreCache.relatedImages;
            previewPageReady = restoreCache.previewPageReady;
            commentController.previewCommentsReady = restoreCache.previewCommentsReady;
            commentController.previewCommentsScriptReady = restoreCache.previewCommentsScriptReady;
            if (newKind == Kind.PDF && pdfSession != null
                    && !pdfSession.isTextFinished()) {
                progress.showIndicator();
                updatePdfProcessingTasks();
                startProcessingProgressPoller();
            } else {
                progress.hideIndicator();
            }
        }
        previewText = result.text;
        hasExternalReferences = ExternalReferences.contains(result.text);
        if (!preserve) {
            clearHistory();
            editorInitialized = false;
            historyEnabled = false;
            commentController.comments.clear();
            if (!result.isBinary() || kind == Kind.PDF || kind == Kind.IMAGE
                    || kind == Kind.COMIC) {
                String commentKey = currentCommentKey();
                if (commentKey != null) {
                    commentController.comments.addAll(CommentStore.load(this, commentKey));
                }
            }
        }
        highlightGeneration++;
        boolean startEditing = false;
        boolean hadRestoredDraft = !preserve && restoredDraft != null;
        if (editable) {
            if (restoredDraft != null && restoredSourceHash != null
                    && !Arrays.equals(restoredSourceHash, sha256(result.originalBytes))) {
                restoredConflict = true;
                PillNotifications.makeText(this, R.string.save_conflict, PillNotifications.LENGTH_LONG).show();
            }
            if (result.isBinary()) {
                savedEditorText = null;
                if (preserve && draftBytes != null) {
                    draftBytes = result.data.clone();
                } else if (restoredDraft != null) {
                    try {
                        draftBytes = DocumentEncoding.parseHex(restoredDraft);
                    } catch (IllegalArgumentException damagedDraft) {
                        draftBytes = result.data.clone();
                        restoredDraft = null;
                        restoredSourceHash = null;
                        restoredConflict = false;
                        PillNotifications.makeText(this, R.string.draft_restore_failed,
                                PillNotifications.LENGTH_LONG).show();
                    }
                } else {
                    draftBytes = result.data.clone();
                }
            } else {
                draftBytes = null;
                savedEditorText = result.text;
                if (!preserve && restoredDraft != null) {
                    editorInitialized = true;
                    settingEditor = true;
                    historyEnabled = false;
                    editor.setText(restoredDraft);
                    settingEditor = false;
                    applyEditorHighlight(null);
                } else if (preserve) {
                    historyEnabled = true;
                }
            }
            if (!preserve && restoredDraft != null) {
                editing = restoredEditing;
                restoredDraft = null;
            }
            startEditing = !preserve && pendingStartEditing;
            if (startEditing) {
                pendingStartEditing = false;
                if (!result.isBinary()) editing = true;
            }
            // Non-image binary files have a single hex editing mode: open them
            // directly in it instead of starting in a separate read-only view.
            if (editable && result.isBinary() && newKind == Kind.HEX) {
                editing = true;
            }
            if (!preserve && !startEditing && editable && !result.isBinary()
                    && !hadRestoredDraft) {
                if (documentSession.pendingCachedEditingMode != null) {
                    editing = documentSession.pendingCachedEditingMode;
                } else {
                    int savedMode = CommentStore.loadDocumentMode(
                            this, currentCommentKey());
                    if (savedMode >= 0) editing = savedMode != 0;
                }
            }
            documentSession.pendingCachedEditingMode = null;
            if (!preserve && editorInitialized && isDirty() && !editing
                    && !refreshDraftPreview()) {
                editing = true;
            }
            if (editing && savedEditorText != null) {
                ensureEditorInitialized();
            }
            if (editorInitialized) {
                historyEnabled = !result.isBinary();
                scheduleEditorHighlight();
            }
        } else {
            savedEditorText = null;
            draftBytes = null;
            editing = false;
        }
        errorBox.setVisibility(View.GONE);
        if (result.truncated && kind != Kind.PDF) {
            banner.setText(getString(R.string.large_file_notice,
                    Util.formatBytes(result.bytesRead)));
            banner.setVisibility(View.VISIBLE);
        } else {
            banner.setVisibility(View.GONE);
        }
        fontSettings.loadForCurrentMode();
        applyFontSettings();
        renderContent(!preserve && !cachedPreview);
        if (webView != null && previewLoaded) applyWebInstantScrollFlag();
        if (startEditing && editing && loadedEditable && !result.isBinary()) {
            saveCurrentDocumentMode();
        }
        if (startEditing && editing && showsTextEditor()) {
            if (getWindow() != null) {
                getWindow().setSoftInputMode(
                        android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                                | android.view.WindowManager.LayoutParams
                                .SOFT_INPUT_STATE_VISIBLE);
            }
            editor.post(() -> {
                requestEditorKeyboard();
                editor.postDelayed(() -> {
                    if (!destroyed && showsTextEditor() && !isImeVisible()) {
                        requestEditorKeyboard();
                    }
                }, 180L);
            });
        }
        if (keepPreview && result.isBinary() && isHexEditing() && webView != null) {
            webView.evaluateJavascript(
                    "window.hexCommitData && window.hexCommitData()", null);
        }
        if (!result.isBinary() && kind != Kind.IMAGE) {
            String commentText = editorInitialized
                    ? editor.getText().toString() : result.text;
            reconcileComments(commentText);
        }
        updateCommentOverlays();
        boolean restoreStoredPosition = !preserve && !startEditing
                && commentController.pendingCommentId < 0 && documentSession.pendingRestore == null
                && documentSession.pendingReloadPosition == null;
        if (kind == Kind.EPUB) {
            AppLog.log("EPUB", "bind key=" + currentCommentKey()
                    + " preserve=" + preserve + " cachedPreview=" + cachedPreview
                    + " restoreStored=" + restoreStoredPosition
                    + " documentSession.pendingRestore=" + (documentSession.pendingRestore != null)
                    + " pendingReload=" + (documentSession.pendingReloadPosition != null)
                    + " pendingComment=" + (commentController.pendingCommentId >= 0)
                    + " editing=" + editing + " previewLoaded=" + previewLoaded
                    + " previewPageReady=" + previewPageReady
                    + " web=" + (webView != null)
                    + " resourceRoot=" + epubResourceRoot);
        }
        AppLog.log("COMMENTS", "bind kind=" + kind + " commentController.comments=" + commentController.comments.size()
                + " pendingId=" + commentController.pendingCommentId + " editing=" + editing
                + " previewActive=" + isPreviewActive()
                + " previewReady=" + commentController.previewCommentsReady
                + " web=" + (webView != null));
        maybeOpenPendingComment();
        maybeRestorePendingCommentEditor();
        schedulePendingScrollRestore();
        if (restoreStoredPosition) restoreSavedReadingPosition();
        if (headerScrollController.headerHidden && !headerScrollController.suppressHeaderDuringPositionRestore) {
            resetHeader();
        }
        resetDocumentWatchBaseline();
        if (loaded != null && (uri != null || openedLocalFile != null)) {
            String sourceFolder = null;
            File related = relatedLocalDir();
            if (related != null && Util.isAllowedStorageFile(related)) {
                sourceFolder = related.getAbsolutePath();
            }
            RecentFiles.record(this, uri,
                    openedLocalFile != null ? openedLocalFile : resolvedDocumentFile,
                    loadedFallbackCopy, displayName, sourceFolder, currentDocumentHash);
        }
        AppLog.log("UI", "bind kind=" + kind + " name=" + displayName);
        updatePageControl();
        if (kind == Kind.PDF && pdfSession != null) {
            updatePdfProcessingTasks();
        } else {
            showCompletedInitialTasks();
        }
        maybeApplyPdfTextLayers();
    }

    void ensureEditorInitialized() {
        if (editorInitialized) return;
        editorInitialized = true;
        if (savedEditorText == null) return;
        boolean previousHistory = historyEnabled;
        historyEnabled = false;
        settingEditor = true;
        editor.setText(savedEditorText);
        settingEditor = false;
        historyEnabled = true;
        if (!previousHistory) clearHistory();
        applyEditorHighlight(null);
        scheduleEditorHighlight();
        if (!commentController.comments.isEmpty()) {
            reconcileComments(editor.getText().toString());
        }
    }

    private void clearHistory() {
        textUndoStack.clear();
        textRedoStack.clear();
        hexUndoStack.clear();
        hexRedoStack.clear();
        pendingHistoryBefore = null;
    }

    ScrollState captureScrollState() {
        if (webView != null && webView.getVisibility() == View.VISIBLE
                && (isPreviewActive() || isHexEditing())) {
            return new ScrollState(1, webView.getScrollX(), webView.getScrollY());
        }
        if (editorLayout != null && editorLayout.getVisibility() == View.VISIBLE
                && showsTextEditor()) {
            return new ScrollState(2, editor.getScrollX(), editor.getScrollY());
        }
        return new ScrollState(0, horizontalScroll.getScrollX(), verticalScroll.getScrollY());
    }

    static int restoreScrollDuration(int distance) {
        return Math.min(650, Math.max(360, 320 + Math.abs(distance) / 10));
    }

    void applyRestoreScroll(int mode, int x, int y) {
        if (mode == 1) {
            if (webView != null) webView.scrollTo(x, y);
        } else if (mode == 2) {
            if (editor != null) editor.scrollTo(x, y);
        } else {
            if (horizontalScroll != null) horizontalScroll.scrollTo(x, 0);
            if (verticalScroll != null) verticalScroll.scrollTo(0, y);
        }
    }

    void animateRestoreScroll(final ScrollState target, int duration) {
        if (target == null) return;
        ValueAnimator old = restoreScrollAnimator;
        restoreScrollAnimator = null;
        if (old != null) old.cancel();
        final int mode = target.mode;
        int startX;
        int startY;
        if (mode == 1) {
            if (webView == null || !(isPreviewActive() || isHexEditing())) return;
            startX = webView.getScrollX();
            startY = webView.getScrollY();
        } else if (mode == 2) {
            if (editor == null || !showsTextEditor()) return;
            startX = editor.getScrollX();
            startY = editor.getScrollY();
        } else {
            if (showsTextEditor() || isPreviewActive() || isHexEditing()) return;
            startX = horizontalScroll.getScrollX();
            startY = verticalScroll.getScrollY();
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
                if (restoreScrollAnimator != animator) return;
                restoreScrollAnimator = null;
                applyRestoreScroll(mode, targetX, targetY);
            }
        });
        restoreScrollAnimator = animator;
        animator.start();
    }

    private void cancelEpubPageScrollAnimation() {
        ValueAnimator animator = epubPageScrollAnimator;
        epubPageScrollAnimator = null;
        if (animator != null) animator.cancel();
    }

    void cancelRestoreScrollAnimation() {
        cancelEpubPageScrollAnimation();
        documentSession.restoreScrollGeneration++;
        documentSession.pendingWebScroll = false;
        documentSession.pendingWebScrollSmooth = false;
        documentSession.pendingWebAnchorScript = null;
        documentSession.pendingEpubRestorePosition = null;
        documentSession.pendingEpubRestoreSmooth = false;
        documentSession.pendingEpubRestoreLayoutReady = false;
        ValueAnimator animator = restoreScrollAnimator;
        restoreScrollAnimator = null;
        if (animator != null) animator.cancel();
        if (webView != null && (isPreviewActive() || isHexEditing())) {
            try {
                webView.evaluateJavascript(
                        "(function(){var s=window.__appRestoreScrollState;"
                                + "if(s){s.active=false;if(s.raf)cancelAnimationFrame(s.raf);}"
                                + "window.__appRestoreScrollState=null;})()", null);
            } catch (Exception ignored) {
                // The page may already be gone.
            }
        }
        documentSession.smoothWebRestoreActive = false;
    }

    private void scheduleSmoothRestoreScroll(final ScrollState state, final int attempts,
                                             final int generation) {
        if (state == null || destroyed || generation != documentSession.restoreScrollGeneration) return;
        final int mode = state.mode;
        final View targetView = mode == 2 ? editor : verticalScroll;
        final Runnable start = () -> {
            if (destroyed || loaded == null || generation != documentSession.restoreScrollGeneration) return;
            if (mode == 2 && !showsTextEditor()) return;
            if (mode == 0 && (showsTextEditor() || isPreviewActive() || isHexEditing())) return;
            boolean ready = mode == 2
                    ? editor.getLayout() != null
                    : contentView.getLayout() != null;
            if (!ready && attempts < 12) {
                targetView.postDelayed(
                        () -> scheduleSmoothRestoreScroll(state, attempts + 1, generation), 50L);
                return;
            }
            if (!ready) {
                applyRestoreScroll(mode, state.x, state.y);
                return;
            }
            int startY = mode == 2 ? editor.getScrollY() : verticalScroll.getScrollY();
            int targetY = state.y;
            if (mode == 2 && editor.getLayout() != null) {
                int maxY = Math.max(0, editor.getLayout().getHeight()
                        + editor.getTotalPaddingTop() + editor.getTotalPaddingBottom()
                        - editor.getHeight());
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
        clearDocumentUserScrollState();
        if (state == null) return;
        if (smooth && state.mode != 1) {
            scheduleSmoothRestoreScroll(state, 0, documentSession.restoreScrollGeneration);
            return;
        }
        if (!smooth && isLargeDocument() && state.mode != 1) {
            applyScrollStateInstant(state);
            return;
        }
        if (state.mode == 1) {
            if (webView == null) return;
            documentSession.pendingWebScrollX = state.x;
            documentSession.pendingWebScrollY = state.y;
            documentSession.pendingWebScroll = true;
            documentSession.pendingWebScrollSmooth = smooth;
            if (smooth) {
                documentSession.smoothWebRestoreActive = true;
                final int generation = documentSession.restoreScrollGeneration;
                Runnable applySmooth = () -> {
                    if (generation != documentSession.restoreScrollGeneration) return;
                    applyPendingWebScroll();
                };
                webView.post(applySmooth);
                webView.postDelayed(applySmooth, 80L);
                webView.postDelayed(applySmooth, 250L);
                webView.postDelayed(() -> {
                    if (generation != documentSession.restoreScrollGeneration) return;
                    if (!documentSession.pendingWebScrollSmooth) return;
                    applyPendingWebScroll();
                    if (previewPageReady) {
                        documentSession.pendingWebScroll = false;
                        documentSession.pendingWebScrollSmooth = false;
                    }
                }, 800L);
            } else {
                final int generation = documentSession.restoreScrollGeneration;
                Runnable apply = () -> {
                    if (generation != documentSession.restoreScrollGeneration) return;
                    applyPendingWebScroll();
                };
                webView.post(apply);
                webView.postDelayed(apply, 80L);
                webView.postDelayed(apply, 250L);
                webView.postDelayed(() -> {
                    if (generation != documentSession.restoreScrollGeneration) return;
                    applyPendingWebScroll();
                    documentSession.pendingWebScroll = false;
                    documentSession.pendingWebScrollSmooth = false;
                }, 800L);
            }
        } else if (state.mode == 2) {
            final int generation = documentSession.restoreScrollGeneration;
            Runnable apply = () -> {
                if (generation != documentSession.restoreScrollGeneration) return;
                if (editorLayout != null && editorLayout.getVisibility() == View.VISIBLE) {
                    editor.scrollTo(state.x, state.y);
                }
            };
            editor.post(apply);
            editor.postDelayed(apply, 120L);
        } else {
            final int generation = documentSession.restoreScrollGeneration;
            Runnable apply = () -> {
                if (generation != documentSession.restoreScrollGeneration) return;
                horizontalScroll.scrollTo(state.x, 0);
                verticalScroll.scrollTo(0, state.y);
            };
            verticalScroll.post(apply);
            verticalScroll.postDelayed(apply, 120L);
        }
    }

    boolean isLargeDocument() {
        return loaded != null && loaded.lines > 1000;
    }

    void applyWebInstantScrollFlag() {
        if (webView == null) return;
        try {
            webView.evaluateJavascript(
                    "window.__appInstantScroll="
                            + (isLargeDocument() ? "true" : "false") + ";", null);
        } catch (Exception ignored) {
            // The page may already be gone.
        }
    }

    private void applyScrollStateInstant(final ScrollState state) {
        if (state == null) return;
        final int mode = state.mode;
        if (mode == 1) {
            if (webView != null) webView.scrollTo(state.x, state.y);
            return;
        }
        final int generation = documentSession.restoreScrollGeneration;
        final int[] attempts = {0};
        final View targetView = mode == 2 ? editor : verticalScroll;
        final Runnable[] task = new Runnable[1];
        task[0] = () -> {
            if (destroyed || loaded == null || generation != documentSession.restoreScrollGeneration) return;
            if (mode == 2 && !showsTextEditor()) return;
            if (mode == 0 && (showsTextEditor() || isPreviewActive() || isHexEditing())) return;
            boolean ready = mode == 2
                    ? editor.getLayout() != null
                    : contentView.getLayout() != null;
            if (!ready && attempts[0]++ < 20) {
                targetView.post(task[0]);
                return;
            }
            int targetY = state.y;
            if (mode == 2 && editor.getLayout() != null) {
                int maxY = Math.max(0, editor.getLayout().getHeight()
                        + editor.getTotalPaddingTop() + editor.getTotalPaddingBottom()
                        - editor.getHeight());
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
        final int generation = documentSession.restoreScrollGeneration;
        final int[] attempts = {0};
        final Runnable[] task = new Runnable[1];
        task[0] = () -> {
            if (destroyed || loaded == null || generation != documentSession.restoreScrollGeneration) return;
            if (mode == 2 && !showsTextEditor()) return;
            if (mode == 0 && (showsTextEditor() || isPreviewActive() || isHexEditing())) return;
            if (view.getLayout() == null || view.getText() == null) {
                if (attempts[0]++ < 20) {
                    view.post(task[0]);
                } else {
                    applyRestoreScroll(mode, position.fallback.x, position.fallback.y);
                }
                return;
            }
            int targetY = resolveReloadTextTarget(position, view);
            applyRestoreScroll(mode, position.fallback.x, targetY);
        };
        view.post(task[0]);
    }

    private void scrollDocumentToTop() {
        if (loaded == null || loading) return;
        clearDocumentUserScrollState();
        cancelRestoreScrollAnimation();
        documentSession.pendingWebScroll = false;
        documentSession.pendingWebScrollSmooth = false;
        documentSession.pendingWebAnchorScript = null;
        headerScrollController.suppressHeaderDuringPositionRestore = false;
        if (contentArea != null) contentArea.removeCallbacks(headerScrollController.endHeaderRestoreRunnable);
        if (headerScrollController.headerHidden) showHeader();
        boolean large = isLargeDocument();
        if (webView != null && webView.getVisibility() == View.VISIBLE) {
            if (large) {
                webView.scrollTo(0, 0);
                try {
                    webView.evaluateJavascript(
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
                documentSession.smoothWebRestoreActive = true;
                try {
                    webView.evaluateJavascript(
                            ReloadAnchorScripts.smoothScrollTo(0, 0), null);
                } catch (Exception ignored) {
                    webView.scrollTo(0, 0);
                }
            }
        } else if (showsTextEditor()) {
            if (large) {
                editor.scrollTo(0, 0);
            } else {
                int startY = editor.getScrollY();
                int duration = restoreScrollDuration(startY);
                animateRestoreScroll(new ScrollState(2, 0, 0), duration);
            }
        } else {
            if (large) {
                if (horizontalScroll != null) horizontalScroll.scrollTo(0, 0);
                if (verticalScroll != null) verticalScroll.scrollTo(0, 0);
            } else {
                int startY = verticalScroll != null ? verticalScroll.getScrollY() : 0;
                int duration = restoreScrollDuration(startY);
                animateRestoreScroll(new ScrollState(0, 0, 0), duration);
            }
        }
        headerScrollController.lastScrollY = 0;
        headerScrollController.scrollDownAmount = 0;
        headerScrollController.scrollUpAmount = 0;
    }

    private boolean canUndo() {
        if (loaded == null) return false;
        return loaded.isBinary() ? !hexUndoStack.isEmpty() : !textUndoStack.isEmpty();
    }

    private boolean canRedo() {
        if (loaded == null) return false;
        return loaded.isBinary() ? !hexRedoStack.isEmpty() : !textRedoStack.isEmpty();
    }

    private void applyTextOrHexHistory(boolean undo) {
        if (loaded == null || saving || loading) return;
        if (loaded.isBinary()) {
            applyHexHistory(undo);
        } else {
            applyTextHistory(undo);
        }
    }

    private void applyTextHistory(boolean undo) {
        List<TextEdit> from = undo ? textUndoStack : textRedoStack;
        if (from.isEmpty()) return;
        TextEdit edit = from.remove(from.size() - 1);
        final ScrollState scrollState = captureScrollState();
        applyingHistory = true;
        settingEditor = true;
        try {
            Editable editable = editor.getText();
            int start = Math.max(0, Math.min(edit.start, editable.length()));
            int removeLength = undo ? edit.after.length() : edit.before.length();
            if (start + removeLength > editable.length()) {
                clearHistory();
                return;
            }
            String insert = undo ? edit.before : edit.after;
            editable.replace(start, start + removeLength, insert);
            int selStart = undo ? edit.selectionBeforeStart : edit.selectionAfterStart;
            int selEnd = undo ? edit.selectionBeforeEnd : edit.selectionAfterEnd;
            selStart = Math.max(0, Math.min(selStart, editable.length()));
            selEnd = Math.max(0, Math.min(selEnd, editable.length()));
            editor.setSelection(Math.min(selStart, selEnd), Math.max(selStart, selEnd));
        } finally {
            applyingHistory = false;
            settingEditor = false;
        }
        if (!commentController.comments.isEmpty()) {
            int redoStart = Math.max(0, Math.min(edit.start, editor.length()));
            int redoRemoved = undo ? edit.after.length() : edit.before.length();
            String redoInsert = undo ? edit.before : edit.after;
            applyCommentEdit(redoStart, redoRemoved, redoInsert.length(),
                    editor.getText().toString());
        }
        (undo ? textRedoStack : textUndoStack).add(edit);
        if (textUndoStack.size() > MAX_HISTORY) textUndoStack.remove(0);
        boolean previewReloaded = syncTextHistoryToPreview();
        applyEditorHighlight(null);
        scheduleEditorHighlight();
        updateEditorControls();
        if (scrollState.mode != 1 || previewReloaded) {
            restoreScrollState(scrollState);
        }
        searchController.refreshIfVisible();
    }

    private void applyHexHistory(boolean undo) {
        List<HexEdit> from = undo ? hexUndoStack : hexRedoStack;
        if (from.isEmpty()) return;
        HexEdit edit = from.remove(from.size() - 1);
        final ScrollState scrollState = captureScrollState();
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
            draftBytes = DocumentEncoding.editByte(draftBytes, edit.offset,
                    removeCount, value);
        } catch (IllegalArgumentException ignored) {
            return;
        }
        (undo ? hexRedoStack : hexUndoStack).add(edit);
        if (hexUndoStack.size() > MAX_HISTORY) hexUndoStack.remove(0);
        boolean inPlace = isHexEditing() && previewLoaded && webView != null;
        if (inPlace) {
            webView.evaluateJavascript("window.hexReplaceByte && window.hexReplaceByte("
                    + edit.offset + "," + removeCount + "," + value + ")", null);
        } else {
            previewLoaded = false;
            renderContent(false);
        }
        updateEditorControls();
        if (!inPlace) restoreScrollState(scrollState);
        searchController.refreshIfVisible();
    }

    private boolean syncTextHistoryToPreview() {
        if (loaded == null) return false;
        String previous = previewText;
        String text = editor.getText().toString();
        previewText = text;
        hasExternalReferences = ExternalReferences.contains(text);
        if (editing) return false;
        if (previewHtml != null) {
            boolean keepPreview = canKeepRenderedPreview();
            refreshDraftPreview();
            if (keepPreview && isPreviewActive()) {
                if (kind == Kind.MARKDOWN && previous != null
                        && onlyTaskStatesDiffer(previous, previewText)
                        && applyMarkdownTaskStates(previewText)) {
                    return false;
                }
                if (kind == Kind.TODO && applyTodoSource(previewText)) {
                    return false;
                }
            }
            previewLoaded = false;
            renderContent(false);
            return true;
        }
        highlightedText = makeHighlightedText(language, text);
        renderContent(false);
        return false;
    }

    private void showFileChangedDialog() {
        if (!isDirty()) return;
        new AlertDialog.Builder(this)
                .setMessage(R.string.file_changed)
                .setPositiveButton(R.string.save, (dialog, which) -> save(false))
                .setNegativeButton(R.string.revert, (dialog, which) -> revertChanges())
                .show();
    }

    private void revertChanges() {
        if (loaded == null || saving || loading) return;
        final ScrollState scrollState = captureScrollState();
        final boolean keepPreview = canKeepRenderedPreview();
        clearHistory();
        searchController.refreshIfVisible();
        if (loaded.isBinary()) {
            draftBytes = loaded.data.clone();
            TextLoader.Result draft = TextLoader.fromBytes(draftBytes, true);
            Prepared prepared = prepareBinary(displayName, draft, loadedEditable);
            adoptPdfSession(prepared.kind == Kind.PDF ? prepared.pdfSession : null);
            kind = prepared.kind;
            previewHtml = prepared.html;
            previewText = "";
            if (loadedEditable && kind == Kind.HEX) {
                editing = true;
            }
            if (keepPreview && isHexEditing() && webView != null) {
                webView.evaluateJavascript(
                        "(function(){if(window.hexResetData){window.hexResetData();return true}"
                                + "return false;})()",
                        result -> {
                            if (webView != null && loaded != null && isHexEditing()
                                    && !"true".equals(result)) {
                                previewLoaded = false;
                                renderContent(false);
                                restoreScrollState(scrollState);
                            }
                        });
                updateEditorControls();
                return;
            }
            previewLoaded = false;
            renderContent(false);
            updateEditorControls();
            restoreScrollState(scrollState);
            return;
        }
        final String previousPreview = previewText;
        ensureEditorInitialized();
        historyEnabled = false;
        settingEditor = true;
        editor.setText(savedEditorText != null ? savedEditorText : loaded.text);
        settingEditor = false;
        historyEnabled = true;
        if (!commentController.comments.isEmpty()) {
            reconcileComments(editor.getText().toString());
        }
        previewText = loaded.text;
        hasExternalReferences = ExternalReferences.contains(previewText);
        refreshDraftPreview();
        if (keepPreview && isPreviewActive()) {
            if (kind == Kind.MARKDOWN && previousPreview != null
                    && onlyTaskStatesDiffer(previousPreview, previewText)
                    && applyMarkdownTaskStates(previewText)) {
                updateEditorControls();
                return;
            }
            if (kind == Kind.TODO && applyTodoSource(previewText)) {
                updateEditorControls();
                return;
            }
        }
        previewLoaded = false;
        renderContent(false);
        updateEditorControls();
        restoreScrollState(scrollState);
    }

    void renderContent(boolean resetScroll) {
        if (loaded == null) {
            return;
        }
        if (isToolbarAlwaysVisibleKind() && (headerScrollController.headerHidden || headerScrollController.headerCollapseOffset != 0)) {
            resetHeader();
            resetScroll = false;
        }
        zoomAnchorValid = false;
        previewAnchorValid = false;
        updateEditorControls();
        if (showsTextEditor()) {
            progress.hideIndicator();
            htmlPreviewActive = false;
            htmlResourceRoot = null;
            verticalScroll.setVisibility(View.GONE);
            if (webView != null) webView.setVisibility(View.GONE);
            editorLayout.setVisibility(View.VISIBLE);
            updateCommentOverlays();
            updateHeader();
            todoPillController.updateVisibility();
            return;
        }
        editorLayout.setVisibility(View.GONE);
        boolean preview = isPreviewActive() || isHexEditing();
        if (preview) {
            ensureWebView();
            if (webView != null) {
                webView.setSelectionCommentsEnabled(canCommentInPreview());
                webView.setSelectionEditEnabled(canCommentInPreview() && !commentController.comments.isEmpty());
            }
            WebSettings webSettings = webView.getSettings();
            boolean zoomable = (kind == Kind.IMAGE || kind == Kind.PDF
                    || kind == Kind.COMIC) && !isHexEditing();
            boolean htmlPage = (kind == Kind.HTML || kind == Kind.EPUB
                    || kind == Kind.COMIC) && !isHexEditing();
            htmlPreviewActive = htmlPage;
            if (kind == Kind.EPUB || kind == Kind.COMIC) {
                htmlResourceRoot = epubResourceRoot;
            } else if (htmlPage) {
                htmlResourceRoot = relatedLocalDir();
            } else {
                htmlResourceRoot = null;
            }
            webSettings.setJavaScriptEnabled(true);
            // HTML pages are rendered with a synthetic https origin and scoped
            // resource interception. They must not have direct file:// access.
            webSettings.setAllowFileAccess(!htmlPage);
            webSettings.setAllowContentAccess(false);
            webSettings.setAllowFileAccessFromFileURLs(false);
            webSettings.setAllowUniversalAccessFromFileURLs(false);
            boolean localPdfPreview = isPreviewActive() && kind == Kind.PDF;
            boolean networkAllowed = isNetworkAllowed();
            webSettings.setCacheMode(localPdfPreview
                    ? WebSettings.LOAD_NO_CACHE : WebSettings.LOAD_DEFAULT);
            // The PDF preview is generated locally and only references the local
            // pdf-preview host served by shouldInterceptRequest. Do not let
            // WebSettings block those local image requests.
            webSettings.setBlockNetworkLoads(!(networkAllowed || localPdfPreview));
            webSettings.setBlockNetworkImage(
                    !(htmlPage || networkAllowed || localPdfPreview));
            webSettings.setSupportZoom(zoomable);
            webSettings.setBuiltInZoomControls(zoomable);
            webSettings.setDisplayZoomControls(false);
            boolean comicZoom = kind == Kind.COMIC;
            webSettings.setUseWideViewPort(comicZoom);
            webSettings.setLoadWithOverviewMode(false);
            verticalScroll.setVisibility(View.GONE);
            webView.setVisibility(View.VISIBLE);
            applyWebTextZoom();
            applyWebFontSettings();
            if (previewLoaded) applyWebHeaderHeightVariable(true);
            if (!previewLoaded) {
                previewLoaded = true;
                previewPageReady = false;
                commentController.previewCommentsReady = false;
                commentController.previewCommentsScriptReady = false;
                headerScrollController.webDocumentTopFreeSpacePx = 0;
                webView.removeJavascriptInterface("HexEditor");
                if (isHexEditing()) {
                    webView.addJavascriptInterface(documentSessionController.new HexEditorBridge(), "HexEditor");
                }
                webView.removeJavascriptInterface("MarkdownTasks");
                if (isPreviewActive() && kind == Kind.MARKDOWN) {
                    webView.addJavascriptInterface(editorModeController.new MarkdownTasksBridge(),
                            "MarkdownTasks");
                }
                webView.removeJavascriptInterface("TodoEditor");
                if (isPreviewActive() && kind == Kind.TODO) {
                    webView.addJavascriptInterface(editorModeController.new TodoEditorBridge(), "TodoEditor");
                }
                webView.removeJavascriptInterface("PreviewLinks");
                webView.removeJavascriptInterface("RelatedImages");
                webView.removeJavascriptInterface("PreviewComments");
                discardRelatedImages();
                if (isPreviewActive() && kind == Kind.MARKDOWN) {
                    configureRelatedImages(webView);
                    webView.addJavascriptInterface(editorModeController.new PreviewLinksBridge(), "PreviewLinks");
                }
                if (isPreviewActive() && (kind == Kind.MARKDOWN || kind == Kind.HTML
                        || kind == Kind.PDF || kind == Kind.IMAGE || kind == Kind.FB2
                        || kind == Kind.EPUB || kind == Kind.DOCX || kind == Kind.RTF
                        || kind == Kind.COMIC)) {
                    webView.addJavascriptInterface(commentController.new PreviewCommentsBridge(), "PreviewComments");
                }
                String html;
                String baseUrl;
                if (isHexEditing()) {
                    html = PreviewHtml.hex(draftBytes, draftBytes.length, darkTheme, true);
                    baseUrl = "file:///android_asset/";
                    webView.loadDataWithBaseURL(baseUrl, html, "text/html", "UTF-8", null);
                } else if (htmlPage) {
                    html = previewHtml != null ? previewHtml
                            : (previewText != null ? previewText : loaded.text);
                    if (kind != Kind.HTML) html = withWebHeaderHeightStyle(html);
                    if (kind == Kind.EPUB) {
                        AppLog.log("EPUB", "loadData htmlLen=" + html.length()
                                + " base=" + HTML_BASE_URL + " resetScroll=" + resetScroll);
                    }
                    webView.loadDataWithBaseURL(HTML_BASE_URL, html, "text/html",
                            "UTF-8", null);
                } else {
                    html = withWebHeaderHeightStyle(previewHtml);
                    baseUrl = isPreviewActive() && kind == Kind.PDF
                            ? PDF_PREVIEW_BASE_URL : "file:///android_asset/";
                    webView.loadDataWithBaseURL(baseUrl, html, "text/html", "UTF-8", null);
                }
            }
            if (resetScroll) {
                webView.scrollTo(0, 0);
            }
        } else {
            progress.hideIndicator();
            htmlPreviewActive = false;
            htmlResourceRoot = null;
            if (webView != null) {
                webView.setVisibility(View.GONE);
            }
            verticalScroll.setVisibility(View.VISIBLE);
            if (syntaxEnabled && highlightedText != null) {
                contentView.setText(highlightedText, TextView.BufferType.SPANNABLE);
            } else {
                contentView.setText(previewText != null ? previewText : loaded.text,
                        TextView.BufferType.SPANNABLE);
            }
            contentView.setTextIsSelectable(true);
            if (resetScroll) {
                verticalScroll.scrollTo(0, 0);
                horizontalScroll.scrollTo(0, 0);
            }
            searchController.refreshIfVisible();
        }
        if (resetScroll && headerScrollController.headerHidden) {
            showHeader();
        }
        updateCommentOverlays();
        updateHeader();
        todoPillController.updateVisibility();
    }

    private boolean isNetworkAllowed() {
        return allowExternalResources
                && checkPermission(Manifest.permission.INTERNET,
                Process.myPid(), Process.myUid()) == PackageManager.PERMISSION_GRANTED;
    }

    boolean isPreviewActive() {
        if (editing || previewHtml == null || loaded == null) {
            return false;
        }
        return true;
    }

    boolean isHexEditing() {
        return editing && loaded != null && loaded.isBinary() && draftBytes != null;
    }

    boolean showsTextEditor() {
        return loaded != null && !loaded.isBinary() && savedEditorText != null && editing;
    }

    void vibrateAudioButton() {
        try {
            android.os.Vibrator vibrator;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                android.os.VibratorManager manager =
                        (android.os.VibratorManager) getSystemService(
                                android.content.Context.VIBRATOR_MANAGER_SERVICE);
                vibrator = manager != null ? manager.getDefaultVibrator() : null;
            } else {
                //noinspection deprecation
                vibrator = (android.os.Vibrator) getSystemService(
                        android.content.Context.VIBRATOR_SERVICE);
            }
            if (vibrator == null || !vibrator.hasVibrator()) return;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator.vibrate(android.os.VibrationEffect.createOneShot(
                        40L, android.os.VibrationEffect.DEFAULT_AMPLITUDE));
            } else {
                //noinspection deprecation
                vibrator.vibrate(40L);
            }
        } catch (Throwable ignored) {
            // Vibration is best effort and may be unavailable on this device.
        }
    }

    private void cancelWebViewTouch(MotionEvent event) {
        MotionEvent cancel = MotionEvent.obtain(event);
        cancel.setAction(MotionEvent.ACTION_CANCEL);
        super.dispatchTouchEvent(cancel);
        cancel.recycle();
    }

    private boolean isDotPreview() {
        return kind == Kind.DOT && isPreviewActive();
    }

    private void updateHeader() {
        titleView.setText(displayName != null ? displayName : getString(R.string.app_name));
        if (imagePreviewController.isShowing()) {
            String label = getString(R.string.image_preview);
            if (imagePreviewController.title() != null && !imagePreviewController.title().isEmpty()) {
                label += " · " + imagePreviewController.title();
            }
            subtitleView.setText(label);
            subtitleView.setVisibility(View.VISIBLE);
            return;
        }
        if (loaded != null) {
            subtitleView.setText(buildSubtitle(loaded));
            subtitleView.setVisibility(View.VISIBLE);
        } else {
            subtitleView.setVisibility(View.GONE);
        }
    }

    boolean canToggleMode() {
        if (loaded == null || (uri == null && openedLocalFile == null)) return false;
        if (loaded.isBinary()) {
            return loadedEditable && (kind == Kind.IMAGE || kind == Kind.PDF);
        }
        return previewHtml != null || editing || savedEditorText != null;
    }

    private CharSequence buildSubtitle(TextLoader.Result result) {
        StringBuilder subtitle = new StringBuilder();
        if (result.isBinary()) {
            String binaryLabel = kind == Kind.IMAGE && !isHexEditing()
                    ? getString(R.string.image)
                    : kind == Kind.PDF && !isHexEditing()
                            ? getString(R.string.pdf)
                            : kind == Kind.COMIC && !isHexEditing()
                                    ? getString(R.string.comic) : getString(R.string.binary);
            long shownSize = result.totalSize > 0 ? result.totalSize : result.bytesRead;
            subtitle.append(Util.formatBytes(shownSize)).append(" · ")
                    .append(binaryLabel);
            if (isDirty() && !isPreviewActive()) {
                subtitle.append(" · ").append(getString(R.string.unsaved));
            }
        } else {
            subtitle.append(result.lines).append(' ')
                    .append(getString(result.lines == 1 ? R.string.line : R.string.lines));
            if (result.bytesRead > 0) {
                subtitle.append(" · ").append(Util.formatBytes(result.bytesRead));
            }
            if (result.charset != null) {
                subtitle.append(" · ").append(result.charset);
            }
            if (syntaxEnabled && language != SyntaxHighlighter.Language.PLAIN
                    && (highlightedText != null || kind == Kind.MARKDOWN
                    || kind == Kind.HTML || kind == Kind.DOT)) {
                subtitle.append(" · ").append(language.label);
            }
            if (result.note != null) {
                subtitle.append(" · ").append(result.note);
            }
            if (isDirty() && !isPreviewActive()) {
                subtitle.append(" · ").append(getString(R.string.unsaved));
            }
        }
        if (loading || !canToggleMode()) {
            return subtitle.toString();
        }
        if (subtitle.length() > 0) subtitle.append(" · ");
        int iconStart = subtitle.length();
        subtitle.append("\u00A0");
        SpannableStringBuilder spannable = new SpannableStringBuilder(subtitle.toString());
        Drawable icon = getDrawable(editing
                ? R.drawable.ic_edit : R.drawable.ic_preview);
        if (icon != null) {
            icon = icon.mutate();
            int iconSize = Math.max(1, Math.round(subtitleView.getTextSize() * 1.2f));
            icon.setBounds(0, 0, iconSize, iconSize);
            icon.setTint(color(R.color.accent));
            spannable.setSpan(new ImageSpan(icon, DynamicDrawableSpan.ALIGN_CENTER),
                    iconStart, iconStart + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        spannable.setSpan(new ClickableSpan() {
            @Override
            public void onClick(View widget) {
                toggleEditor();
            }

            @Override
            public void updateDrawState(TextPaint ds) {
                ds.setColor(color(R.color.accent));
                ds.setUnderlineText(false);
            }
        }, iconStart, iconStart + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return spannable;
    }

    void showError(String message) {
        imagePreviewController.close();
        adoptPdfSession(null);
        if (ocrController != null) ocrController.reset();
        pageTotalPages = 0;
        pageCurrentPage = 1;
        clearDocumentWatch();
        documentSession.pendingReloadPosition = null;
        documentSession.pendingReloadKind = null;
        documentSession.pendingWebAnchorScript = null;
        if (searchController.isVisible()) searchController.close();
        todoDocumentController.clearPageFlags();
        loading = false;
        progress.hideIndicator();
        verticalScroll.setVisibility(View.INVISIBLE);
        banner.setVisibility(View.GONE);
        errorBox.setVisibility(View.VISIBLE);
        errorText.setText(message);
        retryButton.setVisibility(uri != null ? View.VISIBLE : View.GONE);
        loaded = null;
        savedEditorText = null;
        draftBytes = null;
        editing = false;
        highlightedText = null;
        previewHtml = null;
        epubResourceRoot = null;
        commentController.comments.clear();
        updateCommentOverlays();
        kind = Kind.TEXT;
        previewLoaded = false;
        previewPageReady = false;
        zoomAnchorValid = false;
        previewAnchorValid = false;
        if (webView != null) {
            webView.setVisibility(View.GONE);
        }
        editorLayout.setVisibility(View.GONE);
        updateEditorControls();
        language = SyntaxHighlighter.Language.PLAIN;
        resetHeader();
        updateHeader();
        todoPillController.updateVisibility();
    }

    private void applyFontSize() {
        float size = fontSettings.fontSize();
        contentView.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, size);
        editor.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, size);
        appliedFontSize = size;
        if (whitespaceLayout != null) whitespaceLayout.refreshLineNumberGutter();
        if (editorLayout != null) editorLayout.refreshLineNumberGutter();
        applyWebTextZoom();
        if (pinching && loaded != null) {
            if (isPreviewActive() || isHexEditing()) schedulePreviewScrollRestore();
            else if (zoomAnchorEditor) editor.post(this::restoreTextAnchor);
        }
    }

    private interface ContentSnapshotCallback {
        void onSnapshot(Bitmap bitmap);
    }

    private ImageView buildFontSnapshotView(Bitmap bitmap) {
        if (bitmap == null) return null;
        ImageView view = new ImageView(this);
        view.setImageBitmap(bitmap);
        view.setScaleType(ImageView.ScaleType.FIT_XY);
        view.setClickable(true);
        view.setFocusable(false);
        return view;
    }

    private Bitmap captureContentBitmapSoftware() {
        if (contentArea == null) return null;
        int width = contentArea.getWidth();
        int height = contentArea.getHeight();
        if (width <= 0 || height <= 0) return null;
        try {
            Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bitmap);
            contentArea.draw(canvas);
            return bitmap;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private void captureContentBitmapAsync(final ContentSnapshotCallback callback) {
        if (contentArea == null) {
            callback.onSnapshot(null);
            return;
        }
        int width = contentArea.getWidth();
        int height = contentArea.getHeight();
        if (width <= 0 || height <= 0) {
            callback.onSnapshot(null);
            return;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            final Bitmap bitmap;
            try {
                bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            } catch (Throwable ignored) {
                callback.onSnapshot(captureContentBitmapSoftware());
                return;
            }
            final int token = ++fontSnapshotToken;
            int[] location = new int[2];
            contentArea.getLocationInWindow(location);
            Rect source = new Rect(location[0], location[1],
                    location[0] + width, location[1] + height);
            try {
                PixelCopy.request(getWindow(), source, bitmap, result -> {
                    if (destroyed || token != fontSnapshotToken) {
                        if (!bitmap.isRecycled()) bitmap.recycle();
                        return;
                    }
                    if (result == PixelCopy.SUCCESS) {
                        callback.onSnapshot(bitmap);
                    } else {
                        if (!bitmap.isRecycled()) bitmap.recycle();
                        callback.onSnapshot(captureContentBitmapSoftware());
                    }
                }, new Handler(Looper.getMainLooper()));
                return;
            } catch (Throwable ignored) {
                if (!bitmap.isRecycled()) bitmap.recycle();
            }
        }
        callback.onSnapshot(captureContentBitmapSoftware());
    }

    private void showFontSnapshot(Bitmap bitmap) {
        if (bitmap == null || contentArea == null) return;
        ImageView view = buildFontSnapshotView(bitmap);
        if (view == null) return;
        fontSnapshotView = view;
        fontSnapshotBitmap = bitmap;
        contentArea.addView(view, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        view.bringToFront();
    }

    private void clearFontSnapshot() {
        if (contentArea != null) {
            contentArea.removeCallbacks(fontSnapshotHideRunnable);
            ViewTreeObserver observer = contentArea.getViewTreeObserver();
            if (fontSnapshotPreDrawListener != null && observer != null && observer.isAlive()) {
                observer.removeOnPreDrawListener(fontSnapshotPreDrawListener);
            }
        }
        fontSnapshotPreDrawListener = null;
        ImageView view = fontSnapshotView;
        fontSnapshotView = null;
        if (view != null) {
            if (view.getParent() instanceof ViewGroup) {
                ((ViewGroup) view.getParent()).removeView(view);
            }
            view.setImageDrawable(null);
        }
        Bitmap bitmap = fontSnapshotBitmap;
        fontSnapshotBitmap = null;
        if (bitmap != null && !bitmap.isRecycled()) {
            bitmap.recycle();
        }
    }

    private void scheduleFontSnapshotReveal() {
        if (fontSnapshotView == null || contentArea == null) return;
        boolean preview = webView != null && webView.getVisibility() == View.VISIBLE
                && (isPreviewActive() || isHexEditing());
        if (preview) {
            contentArea.removeCallbacks(fontSnapshotHideRunnable);
            contentArea.postDelayed(fontSnapshotHideRunnable, 230L);
            return;
        }
        if (contentArea != null) {
            contentArea.removeCallbacks(fontSnapshotHideRunnable);
        }
        if (fontSnapshotPreDrawListener != null) {
            ViewTreeObserver observer = contentArea.getViewTreeObserver();
            if (observer != null && observer.isAlive()) {
                observer.removeOnPreDrawListener(fontSnapshotPreDrawListener);
            }
            fontSnapshotPreDrawListener = null;
        }
        final ViewTreeObserver observer = contentArea.getViewTreeObserver();
        if (observer == null || !observer.isAlive()) {
            clearFontSnapshot();
            return;
        }
        ViewTreeObserver.OnPreDrawListener listener = new ViewTreeObserver.OnPreDrawListener() {
            @Override
            public boolean onPreDraw() {
                ViewTreeObserver current = contentArea == null ? null
                        : contentArea.getViewTreeObserver();
                if (current != null && current.isAlive()) {
                    current.removeOnPreDrawListener(this);
                }
                if (fontSnapshotPreDrawListener == this) {
                    fontSnapshotPreDrawListener = null;
                }
                clearFontSnapshot();
                return true;
            }
        };
        fontSnapshotPreDrawListener = listener;
        observer.addOnPreDrawListener(listener);
    }

    private void applyFontSettingsWithAnchor() {
        long now = SystemClock.uptimeMillis();
        boolean rapid = lastFontSettingsChangeAt > 0
                && now - lastFontSettingsChangeAt < 400L;
        lastFontSettingsChangeAt = now;
        if (rapid) {
            if (fontSnapshotView != null) clearFontSnapshot();
            performFontSettingsWithAnchor();
            return;
        }
        if (fontSnapshotCapturing) return;
        if (fontSnapshotView != null) {
            performFontSettingsWithAnchor();
            scheduleFontSnapshotReveal();
            return;
        }
        if (contentArea == null || contentArea.getWidth() <= 0 || contentArea.getHeight() <= 0) {
            performFontSettingsWithAnchor();
            return;
        }
        fontSnapshotCapturing = true;
        captureContentBitmapAsync(bitmap -> {
            fontSnapshotCapturing = false;
            if (destroyed) {
                if (bitmap != null && !bitmap.isRecycled()) bitmap.recycle();
                return;
            }
            if (bitmap != null && fontSnapshotView == null) {
                showFontSnapshot(bitmap);
            }
            performFontSettingsWithAnchor();
            scheduleFontSnapshotReveal();
        });
    }

    private void performFontSettingsWithAnchor() {
        headerScrollController.suppressHeaderDuringFontSettings = true;
        if (contentArea != null) {
            contentArea.removeCallbacks(headerScrollController.endFontSettingsHeaderSuppression);
            contentArea.postDelayed(headerScrollController.endFontSettingsHeaderSuppression, 900L);
        }
        boolean previewAnchor = false;
        boolean textAnchor = false;
        if (loaded != null && !imagePreviewController.isShowing() && contentArea != null
                && contentArea.getWidth() > 0 && contentArea.getHeight() > 0) {
            int[] location = new int[2];
            contentArea.getLocationOnScreen(location);
            float focusX = location[0] + contentArea.getWidth() / 2f;
            float focusY = location[1] + contentArea.getHeight() / 2f;
            if (webView != null && webView.getVisibility() == View.VISIBLE
                    && (isPreviewActive() || isHexEditing())) {
                capturePreviewAnchor(focusX, focusY);
                previewAnchor = previewAnchorValid;
            } else if (showsTextEditor() || !isPreviewActive()) {
                captureFirstVisibleTextLineAnchor();
                textAnchor = zoomAnchorValid && fontTextAnchorValid;
            }
        }
        applyFontSettings();
        if (previewAnchor && webView != null) {
            schedulePreviewScrollRestore();
            webView.postDelayed(previewScrollRestore, 160L);
            webView.postDelayed(() -> previewAnchorValid = false, 500L);
        } else if (textAnchor) {
            if (zoomAnchorEditor && editor != null) {
                editor.post(this::restoreTextAnchor);
                editor.postDelayed(this::restoreTextAnchor, 120L);
            } else if (contentView != null) {
                contentView.post(this::restoreTextAnchor);
                if (verticalScroll != null) {
                    verticalScroll.post(this::restoreTextAnchor);
                    verticalScroll.postDelayed(this::restoreTextAnchor, 120L);
                }
            }
            if (contentArea != null) {
                contentArea.postDelayed(() -> {
                    zoomAnchorValid = false;
                    fontTextAnchorValid = false;
                }, 700L);
            }
        }
    }

    private Typeface monospaceTypeface() {
        if (jetBrainsMonoTypeface == null) {
            try {
                jetBrainsMonoTypeface = Typeface.createFromAsset(
                        getAssets(), "fonts/JetBrainsMono-Regular.ttf");
            } catch (Exception ignored) {
                jetBrainsMonoTypeface = Typeface.MONOSPACE;
            }
        }
        return jetBrainsMonoTypeface;
    }

    void applyFontSettings() {
        Typeface typeface;
        switch (fontSettings.fontFamily() == null ? FontSettingsStore.FONT_FAMILY_DEFAULT : fontSettings.fontFamily()) {
            case "sans":
                typeface = Typeface.SANS_SERIF;
                break;
            case "serif":
                typeface = Typeface.SERIF;
                break;
            case "monospace":
                typeface = monospaceTypeface();
                break;
            default:
                typeface = monospaceTypeface();
                break;
        }
        if (contentView != null) contentView.setTypeface(typeface);
        if (editor != null) editor.setTypeface(typeface);
        applyTextReadingMetrics();
        applyFontSize();
        applyWebFontSettings();
    }

    void applyTextReadingMetrics() {
        boolean customLineSpacing = fontSettings.lineSpacingPercent() > 0;
        float multiplier = customLineSpacing
                ? Math.max(1.0f, fontSettings.lineSpacingPercent() / 100f) : 1f;
        boolean customMargin = fontSettings.pageMarginDp() > 0;
        int customHorizontal = customMargin ? dp(fontSettings.pageMarginDp()) : 0;
        int header = headerScrollController.headerFullHeight > 0 ? headerScrollController.headerFullHeight
                : (headerView != null ? headerView.getHeight() : 0);
        if (header <= 0) header = dp(56);
        if (contentView != null) {
            if (customLineSpacing) {
                contentView.setLineSpacing(0f, multiplier);
            } else {
                contentView.setLineSpacing(baseContentLineSpacingExtra,
                        baseContentLineSpacingMultiplier);
            }
            contentView.setPadding(
                    customMargin ? customHorizontal : baseContentPaddingLeft,
                    header + baseContentPaddingTop,
                    customMargin ? customHorizontal : baseContentPaddingRight,
                    baseContentPaddingBottom);
        }
        if (editor != null) {
            int editorTop = header + dp(8);
            int editorBottom = baseEditorPaddingBottom
                    + (markdownToolbarController.isShown() ? dp(52) : 0);
            editor.setPaddingRelative(editor.getPaddingStart(), editorTop,
                    editor.getPaddingEnd(), editorBottom);
        }
    }

    private boolean isReadingPreviewKind() {
        return kind == Kind.MARKDOWN || kind == Kind.TODO || kind == Kind.HTML
                || kind == Kind.FB2 || kind == Kind.EPUB || kind == Kind.DOCX
                || kind == Kind.RTF;
    }

    private String cssFontFamily() {
        switch (fontSettings.fontFamily() == null ? FontSettingsStore.FONT_FAMILY_DEFAULT : fontSettings.fontFamily()) {
            case "sans":
                return "-apple-system, BlinkMacSystemFont, \"Segoe UI\", Roboto, \"Helvetica Neue\", Arial, sans-serif";
            case "serif":
                return "Georgia, \"Times New Roman\", Times, serif";
            case "monospace":
                return "\"JetBrains Mono\", ui-monospace, SFMono-Regular, Menlo, \"Roboto Mono\", monospace";
            default:
                return null;
        }
    }

    private String buildWebFontSettingsScript(boolean reading) {
        boolean customFamily = fontSettings.fontFamily() != null
                && !FontSettingsStore.FONT_FAMILY_DEFAULT.equals(fontSettings.fontFamily());
        boolean customLineSpacing = fontSettings.lineSpacingPercent() > 0;
        boolean customMargin = fontSettings.pageMarginDp() > 0;
        String family = customFamily ? cssFontFamily() : null;
        String lineHeight = customLineSpacing
                ? String.format(java.util.Locale.US, "%.2f",
                fontSettings.lineSpacingPercent() / 100f) : null;
        String margin = customMargin ? dp(fontSettings.pageMarginDp()) + "px" : null;
        StringBuilder script = new StringBuilder();
        script.append("(function(){var r=document.documentElement;if(!r)return;");
        if (family == null) {
            script.append("r.style.removeProperty('--app-font-family');");
        } else {
            script.append("r.style.setProperty('--app-font-family',")
                    .append(JSONObject.quote(family)).append(");");
        }
        script.append("r.style.removeProperty('--app-line-height');")
                .append("r.style.removeProperty('--app-page-margin');");
        StringBuilder css = new StringBuilder();
        if (reading) {
            if (customFamily && family != null) {
                css.append("body,body p,body div,body span,body li,body td,"
                        + "body th,body blockquote,body dd,body dt,body h1,"
                        + "body h2,body h3,body h4,body h5,body h6{font-family:")
                        .append(family).append(" !important;}");
            }
            if (customLineSpacing) {
                css.append("body{line-height:").append(lineHeight)
                        .append(" !important;}")
                        .append("body p,body div,body section,body article,"
                                + "body li,body td,body th,body blockquote,")
                        .append("body dd,body dt,body pre{line-height:")
                        .append(lineHeight).append(" !important;}");
            }
            if (customMargin) {
                css.append("body{padding-left:").append(margin)
                        .append(" !important;padding-right:").append(margin)
                        .append(" !important;}");
            }
        }
        script.append("var s=document.getElementById('app-reading-style');");
        if (css.length() == 0) {
            script.append("if(s&&s.parentNode)s.parentNode.removeChild(s);");
        } else {
            script.append("if(!s){s=document.createElement('style');")
                    .append("s.id='app-reading-style';")
                    .append("(document.head||r).appendChild(s);}")
                    .append("s.textContent=")
                    .append(JSONObject.quote(css.toString())).append(";");
        }
        script.append("})()");
        return script.toString();
    }

    void applyWebFontSettings() {
        if (webView == null) return;
        try {
            boolean reading = isReadingPreviewKind();
            String script = buildWebFontSettingsScript(reading);
            webView.evaluateJavascript(script, null);
            if (kind == Kind.EPUB && webView != null) {
                webView.postDelayed(this::refreshEpubPageControlFromView, 180L);
                webView.postDelayed(this::refreshEpubPageControlFromView, 480L);
            }
            if (reading && kind == Kind.MARKDOWN && !editing) {
                for (CachedDocument cached : documentSession.documentCache.values()) {
                    if (cached == null || cached.kind != Kind.MARKDOWN
                            || cached.webView == null || cached.webView == webView
                            || !cached.previewLoaded) {
                        continue;
                    }
                    try {
                        cached.webView.evaluateJavascript(script, null);
                    } catch (Exception ignored) {
                        // A cached page may already be gone.
                    }
                }
            }
        } catch (Exception ignored) {
            // The page may already be gone.
        }
    }

    void applyWebTextZoom() {
        if (webView != null) {
            int zoom = Math.max(40, Math.min(240, Math.round(fontSettings.fontSize() * 100f / 15f)));
            webView.getSettings().setTextZoom(zoom);
        }
    }

    /**
     * Remembers the character under the pinch focus together with the offset
     * from that character's baseline. Layout changes during the gesture then
     * keep that point under the fingers instead of pinning the top of the page.
     */
    private void captureTextZoomAnchor(float focusScreenX, float focusScreenY) {
        zoomAnchorValid = false;
        previewAnchorValid = false;
        fontTextAnchorValid = false;
        zoomAnchorEditor = showsTextEditor();
        if (zoomAnchorEditor) {
            Layout layout = editor.getLayout();
            if (layout == null || editor.length() == 0) return;
            int[] location = new int[2];
            editor.getLocationOnScreen(location);
            float x = focusScreenX - location[0];
            float y = focusScreenY - location[1];
            int offset = editor.getOffsetForPosition(x, y);
            int line = layout.getLineForOffset(offset);
            zoomAnchorOffset = offset;
            zoomAnchorCharDeltaX = x + editor.getScrollX() - editor.getTotalPaddingLeft()
                    - layout.getPrimaryHorizontal(offset);
            zoomAnchorBaselineDelta = y + editor.getScrollY() - editor.getTotalPaddingTop()
                    - layout.getLineBaseline(line);
            zoomAnchorFontSize = appliedFontSize;
            zoomFocusScreenX = focusScreenX;
            zoomFocusScreenY = focusScreenY;
            zoomAnchorValid = true;
            return;
        }
        Layout layout = contentView.getLayout();
        CharSequence text = contentView.getText();
        if (layout == null || text == null || text.length() == 0) {
            return;
        }
        int layoutHeight = layout.getHeight();
        if (layoutHeight <= 0 || verticalScroll.getHeight() <= 0) {
            return;
        }

        int[] scrollLocation = new int[2];
        verticalScroll.getLocationOnScreen(scrollLocation);
        int[] horizontalLocation = new int[2];
        horizontalScroll.getLocationOnScreen(horizontalLocation);

        float focusViewportY = clamp(focusScreenY - scrollLocation[1],
                0f, verticalScroll.getHeight());
        float focusViewportX = clamp(focusScreenX - horizontalLocation[0],
                0f, Math.max(0, horizontalScroll.getWidth()));
        int textTop = horizontalScroll.getTop() + contentView.getTop()
                + contentView.getTotalPaddingTop();
        int textLeft = horizontalScroll.getLeft() + contentView.getLeft()
                + contentView.getTotalPaddingLeft();

        float layoutY = verticalScroll.getScrollY() + focusViewportY - textTop;
        int line = layout.getLineForVertical((int) clamp(layoutY, 0f, layoutHeight - 1f));
        float layoutX = horizontalScroll.getScrollX() + focusViewportX - textLeft;
        // Clamp to the visual line so a pinch in the empty area to the right of
        // a line anchors to that line rather than causing a large jump.
        float anchorX = clamp(layoutX, layout.getLineLeft(line), layout.getLineRight(line));
        int offset = layout.getOffsetForHorizontal(line, anchorX);
        offset = Math.max(0, Math.min(offset, text.length() - 1));
        int anchorLine = layout.getLineForOffset(offset);

        zoomAnchorOffset = offset;
        zoomAnchorBaselineDelta = layoutY - layout.getLineBaseline(anchorLine);
        zoomAnchorCharDeltaX = anchorX - layout.getPrimaryHorizontal(offset);
        zoomAnchorFontSize = appliedFontSize;
        zoomFocusScreenX = horizontalLocation[0] + focusViewportX;
        zoomFocusScreenY = scrollLocation[1] + focusViewportY;
        zoomAnchorValid = true;
    }

    private void captureFirstVisibleTextLineAnchor() {
        zoomAnchorValid = false;
        previewAnchorValid = false;
        fontTextAnchorValid = false;
        zoomAnchorEditor = showsTextEditor();
        boolean editorMode = zoomAnchorEditor;
        TextView view = editorMode ? editor : contentView;
        Layout layout = view == null ? null : view.getLayout();
        CharSequence text = view == null ? null : view.getText();
        if (layout == null || text == null || text.length() == 0
                || layout.getLineCount() <= 0) {
            return;
        }
        int scrollY;
        int scrollX;
        int textTop;
        if (editorMode) {
            scrollY = editor.getScrollY();
            scrollX = editor.getScrollX();
            textTop = editor.getTotalPaddingTop();
        } else {
            scrollY = verticalScroll.getScrollY();
            scrollX = horizontalScroll.getScrollX();
            textTop = horizontalScroll.getTop() + contentView.getTop()
                    + contentView.getTotalPaddingTop();
        }
        int layoutHeight = Math.max(1, layout.getHeight());
        int layoutY = scrollY - textTop;
        int firstLine = layout.getLineForVertical(
                Math.max(0, Math.min(layoutHeight - 1, layoutY)));
        int lineCount = layout.getLineCount();
        int anchorLine = -1;
        String snippet = null;
        int anchorOffset = 0;
        for (int candidate = firstLine;
             candidate < Math.min(lineCount, firstLine + 12); candidate++) {
            int start = layout.getLineStart(candidate);
            int end = layout.getLineEnd(candidate);
            if (end <= start) continue;
            String raw = text.subSequence(start, end).toString();
            int lead = 0;
            while (lead < raw.length() && Character.isWhitespace(raw.charAt(lead))) lead++;
            String trimmed = raw.trim();
            if (trimmed.isEmpty()) continue;
            if (trimmed.length() > 240) trimmed = trimmed.substring(0, 240);
            anchorLine = candidate;
            snippet = trimmed;
            anchorOffset = start + lead;
            break;
        }
        if (anchorLine < 0 || snippet == null) return;
        fontTextAnchorEditor = editorMode;
        fontTextAnchorSnippet = snippet;
        fontTextAnchorOldOffset = anchorOffset;
        fontTextAnchorOldLength = text.length();
        fontTextAnchorViewportOffset = scrollY
                - (textTop + layout.getLineTop(anchorLine));
        fontTextAnchorScrollX = scrollX;
        fontTextAnchorOldLayoutHeight = layoutHeight;
        fontTextAnchorOldScrollY = scrollY;
        fontTextAnchorValid = true;
        zoomAnchorValid = true;
    }

    private void restoreFirstVisibleTextLineAnchor() {
        if (!fontTextAnchorValid || isPreviewActive()) return;
        boolean editorMode = fontTextAnchorEditor;
        if (editorMode && !showsTextEditor()) return;
        if (!editorMode && (showsTextEditor() || isPreviewActive() || isHexEditing())) return;
        TextView view = editorMode ? editor : contentView;
        Layout layout = view == null ? null : view.getLayout();
        CharSequence content = view == null ? null : view.getText();
        if (layout == null || content == null) return;
        int newOffset = fontTextAnchorSnippet == null ? -1
                : ReloadPositionCodec.findReloadTextMatch(content.toString(), fontTextAnchorSnippet,
                fontTextAnchorOldOffset, fontTextAnchorOldLength);
        if (newOffset >= 0) {
            int safeOffset = Math.min(newOffset, Math.max(0, content.length() - 1));
            int line = layout.getLineForOffset(safeOffset);
            if (editorMode) {
                int targetY = editor.getTotalPaddingTop() + layout.getLineTop(line)
                        + fontTextAnchorViewportOffset;
                int maxY = Math.max(0, layout.getHeight() + editor.getTotalPaddingTop()
                        + editor.getTotalPaddingBottom() - editor.getHeight());
                targetY = Math.max(0, Math.min(maxY, targetY));
                editor.scrollTo(fontTextAnchorScrollX, targetY);
            } else {
                int targetY = horizontalScroll.getTop() + contentView.getTop()
                        + contentView.getTotalPaddingTop() + layout.getLineTop(line)
                        + fontTextAnchorViewportOffset;
                horizontalScroll.scrollTo(fontTextAnchorScrollX, 0);
                verticalScroll.scrollTo(0, Math.max(0, targetY));
            }
            return;
        }
        int layoutHeight = Math.max(1, layout.getHeight());
        int fallbackY = Math.round(fontTextAnchorOldScrollY
                * (float) layoutHeight / Math.max(1, fontTextAnchorOldLayoutHeight));
        if (editorMode) {
            int maxY = Math.max(0, layout.getHeight() + editor.getTotalPaddingTop()
                    + editor.getTotalPaddingBottom() - editor.getHeight());
            editor.scrollTo(fontTextAnchorScrollX, Math.max(0, Math.min(maxY, fallbackY)));
        } else {
            horizontalScroll.scrollTo(fontTextAnchorScrollX, 0);
            verticalScroll.scrollTo(0, Math.max(0, fallbackY));
        }
    }

    private void restoreTextAnchor() {
        if (!zoomAnchorValid || isPreviewActive()) {
            return;
        }
        if (fontTextAnchorValid) {
            restoreFirstVisibleTextLineAnchor();
            return;
        }
        if (zoomAnchorEditor) {
            Layout layout = editor.getLayout();
            if (!showsTextEditor() || layout == null || editor.length() == 0) return;
            int offset = Math.max(0, Math.min(zoomAnchorOffset, editor.length()));
            int line = layout.getLineForOffset(offset);
            float scale = zoomAnchorFontSize > 0 ? fontSettings.fontSize() / zoomAnchorFontSize : 1f;
            int[] location = new int[2];
            editor.getLocationOnScreen(location);
            int x = Math.round(editor.getTotalPaddingLeft() + layout.getPrimaryHorizontal(offset)
                    + zoomAnchorCharDeltaX * scale - (zoomFocusScreenX - location[0]));
            int y = Math.round(editor.getTotalPaddingTop() + layout.getLineBaseline(line)
                    + zoomAnchorBaselineDelta * scale - (zoomFocusScreenY - location[1]));
            int maxX = Math.max(0, (int) Math.ceil(layout.getLineRight(line))
                    + editor.getTotalPaddingLeft() + editor.getTotalPaddingRight() - editor.getWidth());
            int maxY = Math.max(0, layout.getHeight() + editor.getTotalPaddingTop()
                    + editor.getTotalPaddingBottom() - editor.getHeight());
            editor.scrollTo(Math.max(0, Math.min(maxX, x)), Math.max(0, Math.min(maxY, y)));
            return;
        }
        Layout layout = contentView.getLayout();
        CharSequence text = contentView.getText();
        if (layout == null || text == null || text.length() == 0) {
            return;
        }
        int offset = Math.max(0, Math.min(zoomAnchorOffset, text.length() - 1));
        int line = layout.getLineForOffset(offset);
        float scale = zoomAnchorFontSize > 0f ? fontSettings.fontSize() / zoomAnchorFontSize : 1f;
        int textTop = horizontalScroll.getTop() + contentView.getTop()
                + contentView.getTotalPaddingTop();
        int textLeft = horizontalScroll.getLeft() + contentView.getLeft()
                + contentView.getTotalPaddingLeft();

        float baseline = layout.getLineBaseline(line);
        int[] vLoc = new int[2];
        verticalScroll.getLocationOnScreen(vLoc);
        int[] hLoc = new int[2];
        horizontalScroll.getLocationOnScreen(hLoc);
        float viewportY = zoomFocusScreenY - vLoc[1];
        float viewportX = zoomFocusScreenX - hLoc[0];
        int targetY = Math.round(textTop + baseline - viewportY
                + zoomAnchorBaselineDelta * scale);
        int maxY = Math.max(0, horizontalScroll.getHeight() - verticalScroll.getHeight());
        verticalScroll.scrollTo(0, Math.max(0, Math.min(maxY, targetY)));

        float charX = layout.getPrimaryHorizontal(offset);
        int targetX = Math.round(textLeft + charX + zoomAnchorCharDeltaX * scale
                - viewportX);
        int maxX = 0;
        if (horizontalScroll.getChildCount() > 0) {
            maxX = Math.max(0, horizontalScroll.getChildAt(0).getWidth()
                    - horizontalScroll.getWidth());
        }
        horizontalScroll.scrollTo(Math.max(0, Math.min(maxX, targetX)), 0);
    }

    /**
     * The preview is HTML, so the closest equivalent of a character anchor is
     * the fractional position of the content under the pinch focus. Scaling that
     * position by the change in content height keeps the focus in place.
     */
    private void capturePreviewAnchor(float focusScreenX, float focusScreenY) {
        zoomAnchorValid = false;
        previewAnchorValid = false;
        fontTextAnchorValid = false;
        if (webView == null || webView.getHeight() <= 0) {
            return;
        }
        int[] location = new int[2];
        webView.getLocationOnScreen(location);
        float focusViewportY = clamp(focusScreenY - location[1], 0f, webView.getHeight());
        int range = webView.contentScrollRange();
        int extent = webView.contentScrollExtent();
        if (range <= extent) {
            return;
        }
        previewAnchorFocusScreenY = location[1] + focusViewportY;
        previewAnchorContentY = webView.contentScrollOffset() + focusViewportY;
        previewAnchorRange = Math.max(1f, range);
        previewAnchorValid = true;
    }

    private void restorePreviewAnchor() {
        if (webView == null || (!isPreviewActive() && !isHexEditing()) || !previewAnchorValid) {
            return;
        }
        int range = webView.contentScrollRange();
        int extent = webView.contentScrollExtent();
        int max = Math.max(0, range - extent);
        if (max == 0) {
            webView.scrollTo(0, 0);
            return;
        }
        int[] location = new int[2];
        webView.getLocationOnScreen(location);
        float focusViewportY = clamp(previewAnchorFocusScreenY - location[1],
                0f, webView.getHeight());
        float scale = range / Math.max(1f, previewAnchorRange);
        int target = Math.round(previewAnchorContentY * scale - focusViewportY);
        webView.scrollTo(0, Math.max(0, Math.min(max, target)));
    }

    private void schedulePreviewScrollRestore() {
        if (webView == null) {
            return;
        }
        webView.removeCallbacks(previewScrollRestore);
        webView.postDelayed(previewScrollRestore, 60L);
    }

    private final Runnable previewScrollRestore = new Runnable() {
        @Override
        public void run() {
            restorePreviewAnchor();
        }
    };

    private static float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
    }

    private void applyWrap() {
        zoomAnchorValid = false;
        previewAnchorValid = false;
        horizontalScroll.setWrapContent(wrap);
        editorScroll.setWrapContent(wrap);
        ViewGroup.LayoutParams params = contentView.getLayoutParams();
        params.width = wrap
                ? ViewGroup.LayoutParams.MATCH_PARENT
                : ViewGroup.LayoutParams.WRAP_CONTENT;
        contentView.setLayoutParams(params);
        ViewGroup.LayoutParams textLayoutParams = whitespaceLayout.getLayoutParams();
        textLayoutParams.width = wrap
                ? ViewGroup.LayoutParams.MATCH_PARENT
                : ViewGroup.LayoutParams.WRAP_CONTENT;
        whitespaceLayout.setLayoutParams(textLayoutParams);
        ViewGroup.LayoutParams editorParams = editor.getLayoutParams();
        editorParams.width = wrap
                ? ViewGroup.LayoutParams.MATCH_PARENT
                : ViewGroup.LayoutParams.WRAP_CONTENT;
        editor.setLayoutParams(editorParams);
        contentView.setHorizontallyScrolling(!wrap);
        horizontalScroll.setHorizontalScrollBarEnabled(!wrap);
        editor.setHorizontallyScrolling(!wrap);
        editor.setHorizontalScrollBarEnabled(!wrap);
        editorScroll.setHorizontalScrollBarEnabled(!wrap);
        contentView.requestLayout();
        editor.requestLayout();
    }

    private void applyWhitespace() {
        whitespaceLayout.setShowWhitespace(showWhitespace);
        editorLayout.setShowWhitespace(showWhitespace);
    }

    private void applyLineNumbers() {
        whitespaceLayout.setShowLineNumbers(showLineNumbers);
        editorLayout.setShowLineNumbers(showLineNumbers);
    }

    private boolean isImeVisible() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || getWindow() == null) {
            return false;
        }
        View decor = getWindow().getDecorView();
        WindowInsets insets = decor == null ? null : decor.getRootWindowInsets();
        return insets != null && insets.isVisible(WindowInsets.Type.ime());
    }

    private void requestEditorKeyboard() {
        if (destroyed || isFinishing() || editor == null || !showsTextEditor()) return;
        editor.requestFocus();
        android.view.inputmethod.InputMethodManager imm =
                (android.view.inputmethod.InputMethodManager)
                        getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.showSoftInput(editor,
                    android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
        }
    }

    boolean isDirty() {
        if (loaded != null && loaded.isBinary()) {
            return draftBytes != null && !Arrays.equals(draftBytes, loaded.data);
        }
        return editorInitialized && savedEditorText != null
                && !savedEditorText.contentEquals(editor.getText());
    }

    void scheduleEditorHighlight() {
        highlightGeneration++;
        editor.removeCallbacks(highlightEditor);
        if (!syntaxEnabled || language == SyntaxHighlighter.Language.PLAIN) {
            applyEditorHighlight(null);
            return;
        }
        editor.postDelayed(highlightEditor, 250L);
    }

    private final Runnable highlightEditor = () -> {
        final int generation = highlightGeneration;
        final String text = editor.getText().toString();
        final SyntaxHighlighter.Language target = language;
        new Thread(() -> {
            CharSequence highlighted = makeHighlightedText(target, text);
            runOnUiThread(() -> {
                if (!destroyed && generation == highlightGeneration && syntaxEnabled) {
                    applyEditorHighlight(highlighted);
                }
            });
        }, "editor-highlighter").start();
    };

    private void applyEditorHighlight(CharSequence highlighted) {
        Editable editable = editor.getText();
        for (Object span : editorSyntaxSpans) editable.removeSpan(span);
        editorSyntaxSpans.clear();
        if (!syntaxEnabled || !(highlighted instanceof Spanned)
                || highlighted.length() != editable.length()) return;
        Spanned source = (Spanned) highlighted;
        for (Object span : source.getSpans(0, source.length(), Object.class)) {
            if (span instanceof ForegroundColorSpan || span instanceof StyleSpan) {
                editable.setSpan(span, source.getSpanStart(span), source.getSpanEnd(span),
                        source.getSpanFlags(span));
                editorSyntaxSpans.add(span);
            }
        }
    }

    String currentCommentKey() {
        String key = DocumentSupport.documentPermissionKey(uri, openedLocalFile);
        if (key != null) return key;
        if (displayName != null && !displayName.isEmpty()) {
            return "shared:" + displayName;
        }
        return null;
    }

    void persistComments() {
        commentController.persistComments();
    }
    void loadFile() {
        documentLoader.loadFile();
    }
    void ensureWebView() {
        webPreviewController.ensureWebView();
    }
    private void adoptPdfSession(PdfPreview.Session next) {
        pdfProcessingController.adoptPdfSession(next);
    }

    void maybeLoadPdfVisibleImages() {
        pdfProcessingController.maybeLoadPdfVisibleImages();
    }

    void maybeApplyPdfTextLayers() {
        pdfProcessingController.maybeApplyPdfTextLayers();
    }

    void startProcessingProgressPoller() {
        pdfProcessingController.startProcessingProgressPoller();
    }

    void showInitialProcessingTasks() {
        pdfProcessingController.showInitialProcessingTasks();
    }

    private void showCompletedInitialTasks() {
        pdfProcessingController.showCompletedInitialTasks();
    }

    void updatePdfProcessingTasks() {
        pdfProcessingController.updatePdfProcessingTasks();
    }

    void maybeFinishPdfProgress() {
        pdfProcessingController.maybeFinishPdfProgress();
    }

    void closeCachedPdfSession(PdfPreview.Session session) {
        pdfProcessingController.closeCachedPdfSession(session);
    }


    private boolean handleWebViewNavigation(String url, boolean hasGesture) {
        return webPreviewController.handleWebViewNavigation(url, hasGesture);
    }

    private WebResourceResponse interceptHtmlResource(WebResourceRequest request) {
        return webPreviewController.interceptHtmlResource(request);
    }

    private WebResourceResponse interceptHtmlResource(Uri uri, WebResourceRequest request) {
        return webPreviewController.interceptHtmlResource(uri, request);
    }

    private void openExternalLink(String url) {
        webPreviewController.openExternalLink(url);
    }

    private void launchExternalLink(Uri target) {
        webPreviewController.launchExternalLink(target);
    }

    void saveCurrentDocumentMode() {
        documentSessionController.saveCurrentDocumentMode();
    }

    byte[] sha256(byte[] input) {
        return documentSaveController.sha256(input);
    }
    void save(boolean saveAs) {
        documentSaveController.save(saveAs);
    }
    private void installEditorFling() {
        editorModeController.installEditorFling();
    }

    private void cancelEditorFling() {
        editorModeController.cancelEditorFling();
    }

    private void toggleEditor() {
        editorModeController.toggleEditor();
    }

    void applyToggleAnchorToWeb(String anchorJson, float ratio) {
        editorModeController.applyToggleAnchorToWeb(anchorJson, ratio);
    }

    void scheduleToggleWebRealign(final String anchorJson, final float ratio,
                                          final int generation, final long baseline,
                                          final long delayMs) {
        editorModeController.scheduleToggleWebRealign(anchorJson, ratio, generation,
                baseline, delayMs);
    }


    void save(boolean saveAs, Runnable onSaved) {
        documentSaveController.save(saveAs, onSaved);
    }

    private File temporaryNewDocumentFile() {
        return documentSaveController.temporaryNewDocumentFile();
    }

    private void writeDocument(Uri target, File localTarget, boolean saveAs, Runnable onSaved) {
        documentSaveController.writeDocument(target, localTarget, saveAs, onSaved);
    }

    private void confirmSaveChanges(Runnable action) {
        documentSaveController.confirmSaveChanges(action);
    }

    private void discardDraftFile() {
        documentSaveController.discardDraftFile();
    }


    private void cacheCurrentDocumentIfClean() {
        documentSessionController.cacheCurrentDocumentIfClean();
    }

    private boolean restoreCachedDocument(HistoryEntry historyEntry,
                                          File localFile, File root) {
        return documentSessionController.restoreCachedDocument(historyEntry, localFile, root);
    }

    private void discardRelatedImages() {
        documentSessionController.discardRelatedImages();
    }

    private void detachActiveWebViewForSwitch() {
        documentSessionController.detachActiveWebViewForSwitch();
    }

    private HistoryEntry captureHistoryEntry() {
        return documentSessionController.captureHistoryEntry();
    }

    private void saveReadingPosition() {
        documentSessionController.saveReadingPosition();
    }

    private void restoreSavedReadingPosition() {
        documentSessionController.restoreSavedReadingPosition();
    }

    private void schedulePendingScrollRestore() {
        documentSessionController.schedulePendingScrollRestore();
    }

    void onEpubRestoreLayoutReady(final ObservableWebView target) {
        documentSessionController.onEpubRestoreLayoutReady(target);
    }

    private int resolveReloadTextTarget(ReloadPosition position, TextView view) {
        return documentSessionController.resolveReloadTextTarget(position, view);
    }

    void applyPendingWebScroll() {
        documentSessionController.applyPendingWebScroll();
    }

    private void navigateBackInHistory() {
        documentSessionController.navigateBackInHistory();
    }

    private void startLocalDocument(File file, File root) {
        documentSessionController.startLocalDocument(file, root);
    }


    void loadFile(boolean keepReloadScroll) {
        documentLoader.loadFile(keepReloadScroll);
    }

    private void bindSharedText(TextLoader.Result result) {
        documentLoader.bindSharedText(result);
    }

    boolean canKeepRenderedPreview() {
        return documentLoader.canKeepRenderedPreview();
    }

    CharSequence makeHighlightedText(SyntaxHighlighter.Language target,
                                             String text) {
        return documentLoader.makeHighlightedText(target, text);
    }

    Prepared prepare(String name, TextLoader.Result result, boolean allowPreview,
                             boolean editable, boolean allowExternalPreview) {
        return documentLoader.prepare(name, result, allowPreview, editable,
                allowExternalPreview);
    }

    private Prepared prepareBinary(String name, TextLoader.Result result, boolean editable) {
        return documentLoader.prepareBinary(name, result, editable);
    }

    private void startDocumentPathSearch(final TextLoader.Result result,
                                         final String name, final Uri target,
                                         final int token) {
        documentLoader.startDocumentPathSearch(result, name, target, token);
    }

    private void startLocalRelatedDirSearch(final TextLoader.Result result,
                                             final String name, final File localTarget,
                                             final int token) {
        documentLoader.startLocalRelatedDirSearch(result, name, localTarget, token);
    }


    void updateCommentOverlays() {
        commentController.updateCommentOverlays();
    }

    DocumentComment findCommentById(long id) {
        return commentController.findCommentById(id);
    }

    int commentAudioListLimit(View content, View handle, View header,
                                      int headerTopMargin, int inputMinHeight,
                                      int preferredMax) {
        return commentController.commentAudioListLimit(content, handle, header,
                headerTopMargin, inputMinHeight, preferredMax);
    }

    void deleteCommentAt(int index) {
        commentController.deleteCommentAt(index);
    }

    void refreshPreviewComments() {
        commentController.refreshPreviewComments();
    }

    private void showCommentEditorDialog(final int editIndex, final int start, final int end,
                                         final String quote, final int occurrence,
                                         final String existing, final int anchorPage,
                                         final float anchorX, final float anchorY) {
        commentController.showCommentEditorDialog(editIndex, start, end, quote, occurrence,
                existing, anchorPage, anchorX, anchorY);
    }

    boolean jumpToStoredComment(String documentKey, long commentId) {
        return commentController.jumpToStoredComment(documentKey, commentId);
    }

    boolean removeCommentById(long commentId) {
        return commentController.removeCommentById(commentId);
    }

    private void openCommentEditorForComment(DocumentComment comment) {
        commentController.openCommentEditorForComment(comment);
    }

    private ActionMode.Callback createCommentActionModeCallback(TextView sourceView) {
        return commentController.createCommentActionModeCallback(sourceView);
    }

    private void applyCommentEdit(int changeStart, int removed, int added, String newText) {
        commentController.applyCommentEdit(changeStart, removed, added, newText);
    }

    private void reconcileComments(String text) {
        commentController.reconcileComments(text);
    }

    private void maybeOpenPendingComment() {
        commentController.maybeOpenPendingComment();
    }

    private void maybeRestorePendingCommentEditor() {
        commentController.maybeRestorePendingCommentEditor();
    }

    private boolean canCommentInPreview() {
        return commentController.canCommentInPreview();
    }

    void requestPreviewComment(ObservableWebView view, ActionMode mode) {
        commentController.requestPreviewComment(view, mode);
    }

    void requestPreviewEditComment(ObservableWebView view, ActionMode mode) {
        commentController.requestPreviewEditComment(view, mode);
    }


    boolean canEdit(TextLoader.Result result) {
        if ((uri == null && openedLocalFile == null)
                || result == null || result.truncated || result.originalBytes == null) {
            return false;
        }
        if (result.isBinary()) return result.data.length <= HEX_MAX_BYTES;
        try {
            return Arrays.equals(result.originalBytes,
                    DocumentEncoding.encode(result.text, result.charset, result.originalBytes));
        } catch (java.nio.charset.CharacterCodingException e) {
            return false;
        }
    }

    private void showSavedNotification() {
        if (destroyed) return;
        PillNotifications.makeText(this, R.string.save_success,
                PillNotifications.LENGTH_SHORT).show();
    }

    void updateEditorControls() {
        boolean dirty = isDirty();
        boolean canUndoNow = canUndo();
        boolean canRedoNow = canRedo();
        boolean showReload = isDocumentChangeDetected() && loaded != null && !loading;
        boolean showMarkdownToolbar = loaded != null && !loading
                && kind == Kind.MARKDOWN && showsTextEditor();
        if (showMarkdownToolbar != markdownToolbarController.isShown()) {
            markdownToolbarController.setVisible(showMarkdownToolbar);
            if (bubbleContainer != null) {
                bubbleContainer.setTranslationY(showMarkdownToolbar ? -dp(49) : 0f);
            }
            applyTextReadingMetrics();
        }
        boolean wasBubbleVisible = bubbleContainer != null
                && bubbleContainer.getVisibility() == View.VISIBLE;
        boolean showBubble = loaded != null && !loading && !isPreviewActive()
                && (dirty || canUndoNow || canRedoNow || showReload);
        boolean animateBubbleIcons = wasBubbleVisible && showBubble && !destroyed
                && bubbleContainer != null && bubbleContainer.isAttachedToWindow();
        if (bubbleContainer != null) {
            bubbleContainer.setVisibility(showBubble ? View.VISIBLE : View.GONE);
        }
        bubbleIconController.update(saveButton, dirty, !saving && !loading, 1f,
                animateBubbleIcons);
        bubbleIconController.update(reloadButton, showReload, showReload && !saving && !loading,
                showReload && !saving && !loading ? 1f : 0.35f, animateBubbleIcons);
        bubbleIconController.update(undoButton, canUndoNow, canUndoNow && !saving && !loading,
                canUndoNow ? 1f : 0.35f, animateBubbleIcons);
        bubbleIconController.update(redoButton, canRedoNow, canRedoNow && !saving && !loading,
                canRedoNow ? 1f : 0.35f, animateBubbleIcons);
        editor.setEnabled(!loading);
        if (webView != null) {
            webView.setSelectionCommentsEnabled(canCommentInPreview());
            webView.setSelectionEditEnabled(canCommentInPreview() && !commentController.comments.isEmpty());
        }
        overflowButton.setEnabled(!loading);
        if (headingButton != null) {
            boolean showHeadings = loaded != null && !loading
                    && (kind == Kind.MARKDOWN || kind == Kind.FB2
                    || kind == Kind.DOCX || kind == Kind.RTF)
                    && isPreviewActive() && !imagePreviewController.isShowing();
            headingButton.setVisibility(showHeadings ? View.VISIBLE : View.GONE);
            headingButton.setEnabled(showHeadings && !saving);
        }
        if (externalWarningButton != null) {
            boolean showWarning = hasExternalReferences && !allowExternalResources
                    && (kind == Kind.MARKDOWN || kind == Kind.HTML)
                    && isPreviewActive();
            externalWarningButton.setVisibility(showWarning ? View.VISIBLE : View.GONE);
            externalWarningButton.setEnabled(!loading && !editing);
        }
        if (loaded != null) updateHeader();
        updatePageControl();
    }

    boolean refreshDraftPreview() {
        if (!isDirty()) {
            Prepared prepared = prepare(displayName, loaded, allowMarkdownPreview,
                    savedEditorText != null, allowExternalResources);
            kind = prepared.kind;
            previewHtml = prepared.html;
            previewText = loaded.text;
            highlightedText = loaded.isBinary() || prepared.html != null ? null
                    : makeHighlightedText(language, loaded.text);
        } else if (loaded.isBinary()) {
            Prepared prepared = prepareBinary(displayName,
                    TextLoader.fromBytes(draftBytes, true), loadedEditable);
            adoptPdfSession(prepared.kind == Kind.PDF ? prepared.pdfSession : null);
            kind = prepared.kind;
            previewHtml = prepared.html;
            previewText = "";
        } else {
            previewText = editor.getText().toString();
            TextLoader.Result draft = TextLoader.fromSharedText(previewText);
            Prepared prepared = prepare(displayName, draft, allowMarkdownPreview,
                    savedEditorText != null, allowExternalResources);
            kind = prepared.kind;
            previewHtml = prepared.html;
            highlightedText = prepared.html != null ? null
                    : makeHighlightedText(language, previewText);
        }
        hasExternalReferences = ExternalReferences.contains(previewText);
        return true;
    }

    private static boolean onlyTaskStatesDiffer(String before, String after) {
        if (before == null || after == null || before.length() != after.length()) {
            return false;
        }
        for (int i = 0; i < before.length(); i++) {
            char oldChar = before.charAt(i);
            char newChar = after.charAt(i);
            if (oldChar == newChar) continue;
            if (!isTaskStateChar(oldChar) || !isTaskStateChar(newChar)) return false;
            if (!MarkdownTasks.isTaskStateOffset(before, i)
                    || !MarkdownTasks.isTaskStateOffset(after, i)) {
                return false;
            }
        }
        return true;
    }

    private static boolean isTaskStateChar(char value) {
        return value == ' ' || value == 'x' || value == 'X';
    }

    private boolean applyMarkdownTaskStates(String text) {
        if (webView == null) return false;
        webView.evaluateJavascript("window.markdownSyncTasks && window.markdownSyncTasks("
                + JSONObject.quote(text) + ")", null);
        return true;
    }

    private boolean applyTodoSource(String text) {
        if (webView == null) return false;
        webView.evaluateJavascript("window.todoApplySource && window.todoApplySource("
                + JSONObject.quote(text) + ")", null);
        return true;
    }

    private void jumpToMarkdownHeading(String id) {
        if (webView == null || id == null) return;
        clearDocumentUserScrollState();
        cancelRestoreScrollAnimation();
        documentSession.pendingWebAnchorScript = null;
        boolean large = isLargeDocument();
        if (!large) documentSession.smoothWebRestoreActive = true;
        webView.evaluateJavascript(
                "(function(){return window.markdownJumpToHeading && window.markdownJumpToHeading("
                        + JSONObject.quote(id) + (large ? ",true" : "") + ");})()", null);
    }

    private float epubPageStepPx(ObservableWebView view) {
        int extent = view == null ? 0 : view.contentScrollExtent();
        if (extent <= 0 && view != null) extent = view.getHeight();
        return Math.max(1f, extent * 0.75f);
    }

    private int epubPageMaxScroll(ObservableWebView view) {
        if (view == null) return 0;
        int range = view.contentScrollRange();
        int extent = view.contentScrollExtent();
        if (extent <= 0) extent = view.getHeight();
        if (range <= 0 || extent <= 0) return 0;
        return Math.max(0, range - extent);
    }

    private int computeEpubPageTotal(ObservableWebView view) {
        if (view == null) return 0;
        int range = view.contentScrollRange();
        int extent = view.contentScrollExtent();
        if (extent <= 0) extent = view.getHeight();
        if (range <= 0 || extent <= 0) return 0;
        int maxScroll = Math.max(0, range - extent);
        if (maxScroll <= 0) return 1;
        float step = Math.max(1f, extent * 0.75f);
        return Math.max(1, (int) Math.ceil(maxScroll / step) + 1);
    }

    private int epubPageTargetY(int page, float step, int maxScroll) {
        if (page <= 1) return 0;
        return Math.min(maxScroll, Math.max(0, Math.round((page - 1) * step)));
    }

    private int epubPageForScroll(int scrollY, int total, ObservableWebView view) {
        if (total <= 1 || view == null) return 1;
        int maxScroll = epubPageMaxScroll(view);
        float step = epubPageStepPx(view);
        if (maxScroll <= 0 || step <= 0f) return 1;
        int previousTarget = epubPageTargetY(total - 1, step, maxScroll);
        if (scrollY >= (previousTarget + maxScroll) / 2f) return total;
        int page = Math.round(scrollY / step) + 1;
        return Math.max(1, Math.min(total - 1, page));
    }

    void refreshEpubPageControlFromView() {
        if (kind != Kind.EPUB || destroyed || webView == null || loading
                || !isPreviewActive()) {
            return;
        }
        int total = computeEpubPageTotal(webView);
        if (total <= 0) return;
        boolean changed = total != pageTotalPages;
        pageTotalPages = total;
        if (!pageControlDragging
                && !(epubPageScrollAnimator != null
                && epubPageScrollAnimator.isRunning())) {
            int page = epubPageForScroll(webView.getScrollY(), total, webView);
            if (page != pageCurrentPage) changed = true;
            pageCurrentPage = page;
        }
        updatePageControl();
        if (changed) {
            AppLog.log("EPUB", "page metrics total=" + pageTotalPages
                    + " current=" + pageCurrentPage
                    + " y=" + webView.getScrollY()
                    + " extent=" + webView.contentScrollExtent()
                    + " range=" + webView.contentScrollRange());
        }
    }

    void updateEpubPageFromScroll(ObservableWebView view, int scrollY) {
        if (kind != Kind.EPUB || destroyed || view == null || view != webView) return;
        int total = computeEpubPageTotal(view);
        if (total <= 0) return;
        boolean changed = total != pageTotalPages;
        pageTotalPages = total;
        if (!pageControlDragging
                && !(epubPageScrollAnimator != null
                && epubPageScrollAnimator.isRunning())) {
            int page = epubPageForScroll(scrollY, total, view);
            if (page != pageCurrentPage) changed = true;
            pageCurrentPage = page;
        }
        if (changed || (pageControl != null && pageControl.getVisibility() != View.VISIBLE)) {
            updatePageControl();
            if (changed) {
                AppLog.log("EPUB", "page metrics total=" + pageTotalPages
                        + " current=" + pageCurrentPage + " y=" + scrollY
                        + " extent=" + view.contentScrollExtent()
                        + " range=" + view.contentScrollRange());
            }
        }
    }

    private void animateEpubToScrollY(final int targetY) {
        if (webView == null || kind != Kind.EPUB || destroyed) return;
        final ObservableWebView targetView = webView;
        cancelEpubPageScrollAnimation();
        int startY = targetView.getScrollY();
        int maxScroll = epubPageMaxScroll(targetView);
        final int clampedTarget = Math.max(0, Math.min(maxScroll, targetY));
        if (Math.abs(clampedTarget - startY) <= 1) {
            targetView.scrollTo(0, clampedTarget);
            return;
        }
        int extent = targetView.contentScrollExtent();
        if (extent <= 0) extent = targetView.getHeight();
        int distance = Math.abs(clampedTarget - startY);
        int duration = Math.min(320, Math.max(180,
                180 + Math.round(distance * 140f / Math.max(1, extent))));
        final ValueAnimator animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(duration);
        animator.setInterpolator(new DecelerateInterpolator());
        animator.addUpdateListener(animation -> {
            if (destroyed || webView != targetView) return;
            float t = (Float) animation.getAnimatedValue();
            targetView.scrollTo(0,
                    Math.round(startY + (clampedTarget - startY) * t));
        });
        animator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                if (epubPageScrollAnimator != animator) return;
                epubPageScrollAnimator = null;
                if (!destroyed && webView == targetView) {
                    targetView.scrollTo(0, clampedTarget);
                    updatePageControlLabel(Math.max(1,
                            Math.min(pageTotalPages, pageCurrentPage)));
                }
            }
        });
        epubPageScrollAnimator = animator;
        animator.start();
    }

    boolean isPageControlKind() {
        return kind == Kind.PDF || kind == Kind.COMIC || kind == Kind.EPUB;
    }

    private boolean isPageControlEligible() {
        if (!isPageControlKind() || loaded == null || loading || !isPreviewActive()
                || webView == null || !previewLoaded || pageTotalPages <= 0) {
            return false;
        }
        if (kind == Kind.PDF) return pdfSession != null && !pdfSession.isClosed();
        if (kind == Kind.EPUB) return previewPageReady;
        return true;
    }

    private void updatePageControlLabel(int page) {
        if (pageSlider == null) return;
        int total = Math.max(1, pageTotalPages);
        page = Math.max(1, Math.min(total, page));
        pageSlider.setTextLabel(String.valueOf(page));
        pageSlider.setContentDescription(
                getString(R.string.pdf_page_control_desc, page, total));
    }

    private void updatePageControlOrientation() {
        if (pageControl == null || pageSlider == null) return;
        boolean landscape;
        if (screenRoot != null && screenRoot.getWidth() > 0
                && screenRoot.getHeight() > 0) {
            landscape = screenRoot.getWidth() > screenRoot.getHeight();
        } else {
            android.util.DisplayMetrics metrics =
                    getResources().getDisplayMetrics();
            landscape = metrics.widthPixels > metrics.heightPixels;
        }
        if (pageControlLandscapeConfigured
                && landscape == pageControlLandscape) {
            return;
        }
        pageControlLandscape = landscape;
        pageControlLandscapeConfigured = true;
        ViewGroup.LayoutParams controlParams = pageControl.getLayoutParams();
        if (controlParams instanceof FrameLayout.LayoutParams) {
            FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) controlParams;
            params.setMargins(0, 0, 0, 0);
            params.setMarginStart(0);
            if (landscape) {
                params.gravity = Gravity.END | Gravity.CENTER_VERTICAL;
                params.setMarginEnd(dp(12));
            } else {
                params.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
                params.bottomMargin = dp(18);
                params.setMarginEnd(0);
            }
            pageControl.setLayoutParams(params);
        }
        ViewGroup.LayoutParams sliderParams = pageSlider.getLayoutParams();
        if (sliderParams != null) {
            if (landscape) {
                sliderParams.width = dp(44);
                sliderParams.height = dp(66);
            } else {
                sliderParams.width = dp(66);
                sliderParams.height = dp(44);
            }
            pageSlider.setLayoutParams(sliderParams);
        }
        pageSlider.setVertical(landscape);
        updatePageControlForHeader();
        if (kind == Kind.EPUB && webView != null) {
            webView.postDelayed(this::refreshEpubPageControlFromView, 120L);
        }
    }

    void updatePageControl() {
        if (pageControl == null || pageSlider == null || destroyed) return;
        if (!isPageControlEligible()) {
            pageControl.setVisibility(View.GONE);
            pageControl.setTranslationY(0f);
            return;
        }
        boolean chaptersActionKind = kind == Kind.PDF || kind == Kind.EPUB;
        if (chaptersActionKind && !pageActionPdf) {
            pageSlider.setVerticalActionIcon(R.drawable.ic_chapters, () -> {
                if ((kind == Kind.PDF || kind == Kind.EPUB)
                        && !destroyed && !isFinishing()) {
                    markdownHeadingsController.show();
                }
            });
            pageActionPdf = true;
        } else if (!chaptersActionKind && pageActionPdf) {
            pageSlider.clearVerticalActionIcon();
            pageActionPdf = false;
        }
        int page = Math.max(1, Math.min(pageTotalPages, pageCurrentPage));
        pageSlider.setRange(1, pageTotalPages, 1);
        if (!pageControlDragging) {
            pageSlider.setValue(page);
            updatePageControlLabel(page);
        }
        updatePageControlForHeader();
    }

    private void updatePageSliderVerticalInset() {
        if (pageSlider == null) return;
        int visibleHeader = 0;
        if (headerOverlay != null) {
            int overlayHeight = headerOverlay.getHeight();
            if (overlayHeight <= 0 && headerView != null) {
                overlayHeight = measureHeaderFullHeight();
            }
            visibleHeader = Math.max(0, overlayHeight - headerScrollController.headerCollapseOffset);
        } else if (headerView != null) {
            int height = headerView.getHeight();
            if (height <= 0) height = measureHeaderFullHeight();
            visibleHeader = Math.max(0, height - headerScrollController.headerCollapseOffset);
        }
        pageSlider.setProgressVerticalTopInset(visibleHeader);
    }

    void updatePageControlForHeader() {
        if (pageControl == null || destroyed) return;
        updatePageSliderVerticalInset();
        if (!isPageControlEligible()) {
            pageControl.setVisibility(View.GONE);
            return;
        }
        if (headerScrollController.headerFullHeight <= 0 && headerView != null) {
            headerScrollController.headerFullHeight = measureHeaderFullHeight();
        }
        int full = headerScrollController.headerFullHeight > 0 ? headerScrollController.headerFullHeight : dp(56);
        float progress = Math.max(0f, Math.min(1f,
                headerScrollController.headerCollapseOffset / (float) Math.max(1, full)));
        float hiddenDistance;
        if (pageControlLandscape) {
            int width = pageControl.getWidth();
            if (width <= 0) width = dp(44);
            hiddenDistance = width + dp(12) + dp(4);
        } else {
            int height = pageControl.getHeight();
            if (height <= 0) height = dp(44);
            hiddenDistance = height + dp(18) + dp(2);
        }
        if (progress >= 0.999f) {
            if (pageControlLandscape) {
                pageControl.setTranslationX(hiddenDistance);
                pageControl.setTranslationY(0f);
            } else {
                pageControl.setTranslationX(0f);
                pageControl.setTranslationY(hiddenDistance);
            }
            pageControl.setVisibility(View.GONE);
        } else {
            pageControl.setVisibility(View.VISIBLE);
            if (pageControlLandscape) {
                pageControl.setTranslationX(hiddenDistance * progress);
                pageControl.setTranslationY(0f);
            } else {
                pageControl.setTranslationX(0f);
                pageControl.setTranslationY(hiddenDistance * progress);
            }
        }
    }

    private void jumpToPage(int page) {
        if (webView == null || page < 1) return;
        clearDocumentUserScrollState();
        cancelRestoreScrollAnimation();
        documentSession.pendingWebAnchorScript = null;
        if (kind == Kind.EPUB) {
            if (pageTotalPages <= 0) return;
            int targetPage = Math.max(1, Math.min(pageTotalPages, page));
            float step = epubPageStepPx(webView);
            int maxScroll = epubPageMaxScroll(webView);
            int targetY = epubPageTargetY(targetPage, step, maxScroll);
            AppLog.log("EPUB", "jump page=" + targetPage + "/" + pageTotalPages
                    + " y=" + targetY + " from=" + webView.getScrollY()
                    + " step=" + Math.round(step) + " max=" + maxScroll);
            animateEpubToScrollY(targetY);
            return;
        }
        if (headerScrollController.headerFullHeight <= 0) headerScrollController.headerFullHeight = measureHeaderFullHeight();
        int visibleHeaderPx = Math.max(0, headerScrollController.headerFullHeight - headerScrollController.headerCollapseOffset);
        float density = getResources().getDisplayMetrics().density;
        float visibleHeaderCss = density > 0f ? visibleHeaderPx / density : 0f;
        String topOffset = String.format(java.util.Locale.US, "%.2f",
                visibleHeaderCss + 8f);
        String selector = kind == Kind.COMIC ? ".comic-page-wrap" : ".pdf-page-wrap";
        String script = "(function(){var el=document.querySelector('" + selector
                + "[data-page=\"" + page + "\"]');if(!el)return;"
                + "var y=el.getBoundingClientRect().top"
                + "+(window.pageYOffset||document.documentElement.scrollTop||0)-"
                + topOffset + ";"
                + "window.scrollTo(0,Math.max(0,y));})()";
        webView.evaluateJavascript(script, null);
    }

    boolean canWriteDocument(Uri target) {
        if (target == null) return false;
        if (checkUriPermission(target, Process.myPid(), Process.myUid(),
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION) == PackageManager.PERMISSION_GRANTED) {
            return true;
        }
        if (target.equals(uri) && StorageAccess.hasWriteAccess(this)) {
            File file = currentDocumentFile();
            return file != null && file.isFile() && file.canWrite()
                    && Util.isAllowedStorageFile(file);
        }
        return false;
    }

    private boolean hasWritePermission() {
        return canWriteDocument(uri);
    }

    void updateTodoText(String text) {
        cancelPendingToolbarTapToggle();
        if (loaded == null || kind != Kind.TODO || savedEditorText == null
                || loading || !isPreviewActive() || text == null) {
            if (!saving) notifyTodoInteractionFinished();
            return;
        }
        ensureEditorInitialized();
        if (text.equals(editor.getText().toString())) {
            previewText = text;
            if (!saving) notifyTodoInteractionFinished();
            return;
        }
        // settingEditor only suppresses the extra highlight/search updates below;
        // the TextWatcher still records this replacement in the undo documentSession.history.
        // Keep the documentSession.history state consistent even if it was disabled earlier.
        if (!historyEnabled) {
            clearHistory();
            historyEnabled = true;
        }
        settingEditor = true;
        editor.setText(text);
        settingEditor = false;
        if (!commentController.comments.isEmpty()) {
            reconcileComments(text);
        }
        previewText = text;
        applyEditorHighlight(makeHighlightedText(language, text));
        updateEditorControls();
        searchController.refreshIfVisible();
        if (hasWritePermission() && !restoredConflict) {
            if (!saving) save(false);
        } else if (!saving) {
            notifyTodoInteractionFinished();
        }
    }

    void notifyTodoInteractionFinished() {
        if (webView != null) {
            webView.evaluateJavascript(
                    "window.todoSaveFinished && window.todoSaveFinished()", null);
        }
    }

    void toggleMarkdownTask(int line, boolean checked) {
        cancelPendingToolbarTapToggle();
        if (loaded == null || kind != Kind.MARKDOWN || savedEditorText == null
                || loading || !isPreviewActive()) {
            return;
        }
        ensureEditorInitialized();
        Editable editable = editor.getText();
        String current = editable.toString();
        int offset = MarkdownTasks.stateOffset(current, line);
        if (offset < 0 || offset >= editable.length()) {
            return;
        }
        boolean alreadyChecked = MarkdownTasks.isChecked(editable, offset);
        if (alreadyChecked == checked) {
            return;
        }
        char replacement = checked ? 'x' : ' ';
        editable.replace(offset, offset + 1, String.valueOf(replacement));
        previewText = editable.toString();
        hasExternalReferences = ExternalReferences.contains(previewText);
        if (previewHtml != null) {
            previewHtml = PreviewHtml.markdown(previewText, darkTheme, loadedEditable,
                    allowExternalResources);
        }
        if (canWriteDocument(uri) && !restoredConflict) {
            if (!saving) save(false);
        } else {
            updateEditorControls();
        }
    }

    void openMarkdownLink(String href) {
        cancelPendingToolbarTapToggle();
        if (href == null) {
            return;
        }
        String value = href.trim();
        if (value.isEmpty() || value.startsWith("#")) {
            return;
        }
        if (value.matches("(?i)^(https?://|mailto:|tel:).*")) {
            openExternalLink(value);
            return;
        }
        if (value.matches("(?i)^[a-z][a-z0-9+.-]*:.*")) {
            return;
        }
        openLocalLink(value);
    }

    private void openLocalLink(String href) {
        String value = href;
        int hash = value.indexOf('#');
        if (hash >= 0) value = value.substring(0, hash);
        int query = value.indexOf('?');
        if (query >= 0) value = value.substring(0, query);
        if (value.isEmpty()) {
            return;
        }
        File root = relatedLocalDir();
        if (root != null) {
            File file = resolveRelativeLinkFile(root, value);
            if (file != null && isAllowedLinkTarget(file)) {
                openLinkedLocalDocument(file, root);
                return;
            }
        }
        PillNotifications.makeText(this, R.string.link_not_available, PillNotifications.LENGTH_SHORT).show();
    }

    static File resolveRelativeLinkFile(File baseDir, String relativePath) {
        if (baseDir == null || relativePath == null) return null;
        String relative = relativePath.trim();
        if (relative.isEmpty() || relative.length() > 4096
                || relative.indexOf('\0') >= 0) {
            return null;
        }
        try {
            if (relative.startsWith("/")) {
                File absolute = new File(relative);
                return absolute.isFile() ? absolute.getCanonicalFile() : null;
            }
            File current = baseDir.getCanonicalFile();
            for (String rawPart : relative.split("/", -1)) {
                String name = URLDecoder.decode(rawPart.replace("+", "%2B"), "UTF-8");
                if (name.isEmpty() || name.equals(".")) continue;
                if (name.indexOf('/') >= 0 || name.indexOf('\\') >= 0
                        || name.indexOf('\0') >= 0) {
                    return null;
                }
                if (name.equals("..")) {
                    File parent = current.getParentFile();
                    if (parent == null) return null;
                    current = parent;
                } else {
                    current = new File(current, name);
                }
            }
            File candidate = current.getCanonicalFile();
            return candidate.isFile() ? candidate : null;
        } catch (Exception ignored) {
            return null;
        }
    }

    boolean isAllowedLinkTarget(File file) {
        if (file == null) return false;
        if (Util.isAllowedStorageFile(file)) return true;
        try {
            String path = file.getCanonicalPath();
            for (File root : new File[]{getFilesDir(), getCacheDir()}) {
                if (root == null) continue;
                String rootPath = root.getCanonicalPath();
                if (path.equals(rootPath)
                        || path.startsWith(rootPath + File.separator)) {
                    return true;
                }
            }
        } catch (IOException ignored) {
            // Fall through to unavailable.
        }
        return false;
    }

    private void runForwardNavigation(final Runnable navigation) {
        screenTransition.runForward(navigation);
    }

    void runBackNavigation(final Runnable navigation) {
        screenTransition.runBack(navigation);
    }

    private void cancelScreenTransition() {
        if (screenTransition != null) screenTransition.cancel();
    }

    boolean isTransitionAnimating() {
        return screenTransition != null && screenTransition.isAnimating();
    }

    void openLinkedLocalDocument(final File file, final File root) {
        if (saving || loading || isTransitionAnimating()) return;
        Runnable navigate = () -> {
            if (saving || loading || isTransitionAnimating()) return;
            runForwardNavigation(() -> {
                String targetKey = documentKeyForFile(file);
                saveReadingPosition();
                cacheCurrentDocumentIfClean();
                saveCurrentDocumentMode();
                if (loaded != null) {
                    documentSession.history.add(captureHistoryEntry());
                }
                detachActiveWebViewForSwitch();
                CachedDocument cached = targetKey == null ? null : documentSession.documentCache.get(targetKey);
                if (cached != null) {
                    restoreCachedDocument(null, file, root);
                    return;
                }
                startLocalDocument(file, root);
            });
        };
        if (isDirty()) {
            confirmSaveChanges(navigate);
        } else {
            navigate.run();
        }
    }

    static String documentKeyForFile(File file) {
        if (file == null) return null;
        try {
            return "file:" + file.getCanonicalPath();
        } catch (Exception ignored) {
            return "file:" + file.getAbsolutePath();
        }
    }

    static String historyEntryKey(HistoryEntry entry) {
        if (entry == null) return null;
        if (entry.uri != null) return "uri:" + entry.uri.toString();
        return documentKeyForFile(entry.openedLocalFile);
    }

    void showByteEditor(int offset, boolean ascii, boolean insert) {
        EditText value = new EditText(this);
        value.setSingleLine(true);
        value.setBackgroundResource(R.drawable.dialog_input_background);
        int inputPadding = dp(12);
        value.setPadding(inputPadding, inputPadding, inputPadding, inputPadding);
        value.setTextColor(color(R.color.text_primary));
        value.setHintTextColor(color(R.color.text_secondary));
        value.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        value.setFilters(new InputFilter[]{new InputFilter.LengthFilter(ascii ? 1 : 2)});
        value.setHint(ascii ? R.string.ascii_byte : R.string.hex_byte);
        if (!insert) {
            int current = draftBytes[offset] & 255;
            if (!ascii) value.setText(String.format(Locale.US, "%02X", current));
            else if (current >= 32 && current <= 126) value.setText(String.valueOf((char) current));
            value.selectAll();
        }
        AlertDialog.Builder builder = new AlertDialog.Builder(this)
                .setTitle(insert ? R.string.insert_byte : R.string.edit_byte)
                .setView(value)
                .setPositiveButton(android.R.string.ok, null)
                .setNegativeButton(android.R.string.cancel, null);
        if (!insert) {
            builder.setNeutralButton(R.string.delete_byte, (dialog, which) ->
                    updateHexByte(offset, 1, -1));
        }
        AlertDialog dialog = builder.create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(v -> {
                    String text = value.getText().toString();
                    int next;
                    if (ascii && text.length() == 1 && text.charAt(0) >= 32
                            && text.charAt(0) <= 126) {
                        next = text.charAt(0);
                    } else if (!ascii && text.matches("[0-9a-fA-F]{2}")) {
                        next = Integer.parseInt(text, 16);
                    } else {
                        value.setError(getString(ascii ? R.string.invalid_ascii : R.string.invalid_hex_byte));
                        return;
                    }
                    if (insert && draftBytes.length >= HEX_MAX_BYTES) {
                        value.setError(getString(R.string.edit_unavailable));
                        return;
                    }
                    updateHexByte(offset, insert ? 0 : 1, next);
                    dialog.dismiss();
                }));
        dialog.show();
    }

    private void updateHexByte(int offset, int removeCount, int value) {
        if (!isHexEditing() || saving || offset < 0 || offset + removeCount > draftBytes.length) {
            return;
        }
        int oldValue = removeCount == 1 && offset < draftBytes.length
                ? draftBytes[offset] & 255 : -1;
        draftBytes = DocumentEncoding.editByte(draftBytes, offset, removeCount, value);
        hexUndoStack.add(new HexEdit(offset, oldValue, value));
        if (hexUndoStack.size() > MAX_HISTORY) hexUndoStack.remove(0);
        hexRedoStack.clear();
        updateEditorControls();
        webView.evaluateJavascript("window.hexReplaceByte(" + offset + "," + removeCount
                + "," + value + ")", null);
    }

    public void onBackPressed() {
        if (isTransitionAnimating()) return;
        if (imagePreviewController.isShowing()) {
            imagePreviewController.close();
            return;
        }
        if (todoPillController != null && todoPillController.isSearchActive()) {
            todoPillController.closeSearch();
            return;
        }
        if (searchController.isVisible()) {
            searchController.close();
            return;
        }
        if (todoDocumentController.handleBackPressed()) {
            return;
        }
        if (!documentSession.history.isEmpty()) {
            confirmSaveChanges(this::navigateBackInHistory);
            return;
        }
        confirmSaveChanges(super::onBackPressed);
    }

    File currentDocumentFile() {
        if (openedLocalFile != null) return openedLocalFile;
        if (resolvedDocumentFile != null) return resolvedDocumentFile;
        if (uri != null) return Util.documentFile(this, uri);
        return null;
    }

    private File relatedLocalDir() {
        boolean access = StorageAccess.hasAccess(this);
        File document = currentDocumentFile();
        File parent = document != null ? document.getParentFile() : null;
        boolean parentUsable = parent != null && parent.isDirectory() && parent.canRead();
        boolean documentPrivate = document != null && isAppPrivateFile(document);
        File hint = relatedDirHint;
        boolean hintUsable = hint != null && hint.isDirectory() && hint.canRead()
                && Util.isAllowedStorageFile(hint);
        File result = null;
        if (access) {
            if (documentPrivate) {
                if (hintUsable) result = hint;
                else if (parentUsable) result = parent;
            } else if (parentUsable) {
                result = parent;
            } else if (hintUsable) {
                result = hint;
            }
        }
        AppLog.log("IMAGES", "relatedLocalDir access=" + access
                + " document=" + document + " parent=" + parent
                + " parentUsable=" + parentUsable
                + " documentPrivate=" + documentPrivate
                + " hint=" + hint + " hintUsable=" + hintUsable
                + " result=" + result);
        return result;
    }

    void refreshRelatedImages(WebView view) {
        if (view == null || kind != Kind.MARKDOWN || !isPreviewActive()) {
            AppLog.log("IMAGES", "refreshRelatedImages skipped view=" + (view != null)
                    + " kind=" + kind + " previewActive=" + isPreviewActive());
            return;
        }
        boolean hadBridge = relatedImages != null;
        AppLog.log("IMAGES", "refreshRelatedImages hadBridge=" + hadBridge);
        configureRelatedImages(view);
        if (hadBridge) {
            // The bridge already exists in the loaded page. Only its folder
            // changed, so ask the page to retry placeholders without reloading
            // the preview (which could disturb the user's scroll position).
            view.evaluateJavascript(
                    "window.retryRelatedImages && window.retryRelatedImages()", null);
        } else {
            // Fallback for a page that was loaded before any bridge existed.
            ScrollState scrollState = captureScrollState();
            previewLoaded = false;
            renderContent(false);
            restoreScrollState(scrollState);
        }
    }

    void configureRelatedImages(WebView view) {
        File local = relatedLocalDir();
        AppLog.log("IMAGES", "configureRelatedImages root=" + local
                + " hadBridge=" + (relatedImages != null));
        if (relatedImages == null) {
            final WebView targetView = view;
            relatedImages = new RelatedImages(local, (id, dataUrl) -> {
                if (destroyed) return;
                runOnUiThread(() -> {
                    if (destroyed || targetView != webView) return;
                    String safeId = JSONObject.quote(id == null ? "" : id);
                    String data = dataUrl == null ? "" : dataUrl;
                    targetView.evaluateJavascript(
                            "window.onRelatedImage && window.onRelatedImage("
                                    + safeId + ",'" + data + "')", null);
                });
            });
            view.addJavascriptInterface(relatedImages, "RelatedImages");
        } else {
            relatedImages.setRootDir(local);
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) {
            if (requestCode == REQUEST_SAVE_AS) pendingSaveAsAction = null;
            return;
        }
        Uri selected = data.getData();
        if (requestCode == REQUEST_SAVE_AS) {
            int flags = data.getFlags() & (Intent.FLAG_GRANT_READ_URI_PERMISSION
                    | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            try {
                getContentResolver().takePersistableUriPermission(selected, flags);
            } catch (SecurityException e) {
                android.util.Log.w("ViewerActivity", "Save-as grant is temporary", e);
            }
            Runnable action = pendingSaveAsAction;
            pendingSaveAsAction = null;
            writeDocument(selected, null, true, action);
        }
    }

    private boolean supportsFontSettingsKind() {
        switch (kind) {
            case TEXT:
            case MARKDOWN:
            case TODO:
            case HTML:
            case FB2:
            case EPUB:
            case DOCX:
            case RTF:
                return true;
            default:
                return false;
        }
    }

    private boolean isOcrSupportedKind() {
        return kind == Kind.IMAGE || kind == Kind.COMIC;
    }

    private PaddleOcr.Language loadOcrLanguage() {
        String saved = getSharedPreferences(PREFS, MODE_PRIVATE)
                .getString(KEY_OCR_LANGUAGE, null);
        if (saved != null) return PaddleOcr.Language.fromCode(saved);
        return PaddleOcr.Language.AUTO;
    }

    private void showOcrLanguageDialog() {
        if (!isOcrSupportedKind() || loaded == null || loading || !isPreviewActive()
                || webView == null) {
            return;
        }
        final PaddleOcr.Language[] languages = new PaddleOcr.Language[]{
                PaddleOcr.Language.AUTO, PaddleOcr.Language.RU,
                PaddleOcr.Language.EN, PaddleOcr.Language.ZH
        };
        String[] labels = new String[]{
                getString(R.string.ocr_language_auto),
                getString(R.string.ocr_language_ru),
                getString(R.string.ocr_language_en),
                getString(R.string.ocr_language_zh)
        };
        PaddleOcr.Language current = loadOcrLanguage();
        int checked = 0;
        for (int i = 0; i < languages.length; i++) {
            if (languages[i] == current) {
                checked = i;
                break;
            }
        }
        List<IconMenu.Item> choices = new ArrayList<>();
        for (int i = 0; i < languages.length; i++) {
            final PaddleOcr.Language chosen = languages[i];
            choices.add(new IconMenu.Item(labels[i],
                    i == 0 ? R.drawable.ic_ai : R.drawable.ic_canvas_text,
                    R.color.text_secondary,
                    () -> {
                        getSharedPreferences(PREFS, MODE_PRIVATE)
                                .edit().putString(KEY_OCR_LANGUAGE, chosen.code).apply();
                        ocrController.start(chosen);
                    }));
        }
        IconMenu.showChoices(this, getString(R.string.ocr_language_title),
                choices, checked);
    }

    private void showViewerMenu(View anchor) {
        boolean previewActive = isPreviewActive() || isHexEditing();
        PopupMenu popup = new PopupMenu(this, anchor);
        popup.setGravity(Gravity.END);
        popup.setForceShowIcon(true);
        popup.getMenuInflater().inflate(R.menu.menu_viewer, popup.getMenu());
        popup.getMenu().findItem(R.id.action_find)
                .setVisible(loaded != null && !loading
                        && ((kind != Kind.IMAGE) || isHexEditing()));
        popup.getMenu().findItem(R.id.action_font_settings)
                .setVisible(!editing && loaded != null && !loading
                        && supportsFontSettingsKind());
        popup.getMenu().findItem(R.id.action_ocr)
                .setVisible(loaded != null && !loading && isPreviewActive()
                        && (kind == Kind.IMAGE || kind == Kind.COMIC))
                .setEnabled(loaded != null && !loading);
        popup.getMenu().findItem(R.id.action_wrap).setChecked(wrap);
        popup.getMenu().findItem(R.id.action_wrap).setVisible(!previewActive);
        popup.getMenu().findItem(R.id.action_whitespace).setChecked(showWhitespace);
        popup.getMenu().findItem(R.id.action_whitespace).setVisible(!previewActive);
        popup.getMenu().findItem(R.id.action_line_numbers).setChecked(showLineNumbers);
        popup.getMenu().findItem(R.id.action_line_numbers).setVisible(!previewActive);
        popup.getMenu().findItem(R.id.action_syntax).setChecked(syntaxEnabled);
        popup.getMenu().findItem(R.id.action_syntax)
                .setVisible(loaded != null && !loaded.isBinary()
                        && language != SyntaxHighlighter.Language.PLAIN && !previewActive);
        popup.getMenu().findItem(R.id.action_reload)
                .setVisible(loaded != null && !loading
                        && (uri != null || openedLocalFile != null))
                .setEnabled(loaded != null && !loading && !saving)
                .setTitle(isDocumentChangeDetected()
                        ? R.string.menu_reload_changed : R.string.menu_reload);
        popup.getMenu().findItem(R.id.action_storage_access)
                .setVisible(loaded != null && (!StorageAccess.hasAccess(this)
                        || (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q
                        && !StorageAccess.hasWriteAccess(this))));
        boolean canSave = (savedEditorText != null || draftBytes != null) && !saving;
        popup.getMenu().findItem(R.id.action_save)
                .setVisible(canSave)
                .setEnabled(canSave && isDirty() && !loading);
        popup.getMenu().findItem(R.id.action_save_as)
                .setVisible(canSave);
        popup.getMenu().findItem(R.id.action_external_resources)
                .setVisible(loaded != null && !loading && hasExternalReferences
                        && (kind == Kind.MARKDOWN || kind == Kind.HTML)
                        && isPreviewActive());
        popup.getMenu().findItem(R.id.action_all_comments)
                .setVisible(true)
                .setEnabled(!loading);
        popup.getMenu().findItem(R.id.action_location)
                .setVisible(loaded != null && !loading
                        && (uri != null || openedLocalFile != null
                                || resolvedDocumentFile != null))
                .setEnabled(loaded != null && !loading);
        popup.getMenu().findItem(R.id.action_share)
                .setVisible(loaded != null && !loaded.isBinary());
        ThemeUtil.tintMenuIcons(this, popup);
        popup.setOnMenuItemClickListener(item -> handleMenuAction(item.getItemId()));
        popup.show();
    }


    private boolean handleMenuAction(int id) {
        if (id == R.id.action_new_document) {
            NewDocument.startNew(this);
            return true;
        }
        if (id == R.id.action_find) {
            searchController.show();
            return true;
        }
        if (id == R.id.action_font_settings) {
            showFontSettingsDialog();
            return true;
        }
        if (id == R.id.action_ocr) {
            showOcrLanguageDialog();
            return true;
        }
        if (id == R.id.action_cached_data) {
            PdfDocumentCache.showManagerDialog(this);
            return true;
        }
        if (id == R.id.action_wrap) {
            wrap = !wrap;
            getSharedPreferences(PREFS, MODE_PRIVATE)
                    .edit().putBoolean(KEY_WRAP, wrap).apply();
            applyWrap();
            return true;
        }
        if (id == R.id.action_whitespace) {
            showWhitespace = !showWhitespace;
            getSharedPreferences(PREFS, MODE_PRIVATE)
                    .edit().putBoolean(KEY_WHITESPACE, showWhitespace).apply();
            applyWhitespace();
            return true;
        }
        if (id == R.id.action_line_numbers) {
            showLineNumbers = !showLineNumbers;
            getSharedPreferences(PREFS, MODE_PRIVATE)
                    .edit().putBoolean(KEY_LINE_NUMBERS, showLineNumbers).apply();
            applyLineNumbers();
            return true;
        }
        if (id == R.id.action_reload) {
            requestReload();
            return true;
        }
        if (id == R.id.action_storage_access) {
            new AlertDialog.Builder(this)
                    .setTitle(R.string.menu_storage_access)
                    .setMessage(R.string.storage_access_help)
                    .setPositiveButton(R.string.storage_access_confirm,
                            (dialog, which) -> StorageAccess.requestAccess(this))
                    .setNegativeButton(android.R.string.cancel, null)
                    .show();
            return true;
        }
        if (id == R.id.action_save) {
            save(false);
            return true;
        }
        if (id == R.id.action_save_as) {
            save(true);
            return true;
        }
        if (id == R.id.action_location) {
            openFileLocation();
            return true;
        }
        if (id == R.id.action_all_comments) {
            CommentStore.showAllCommentsDialog(this, currentCommentKey());
            return true;
        }
        if (id == R.id.action_external_resources) {
            externalResourcesController.showDialog();
            return true;
        }
        if (id == R.id.action_syntax) {
            syntaxEnabled = !syntaxEnabled;
            getSharedPreferences(PREFS, MODE_PRIVATE)
                    .edit().putBoolean(KEY_SYNTAX, syntaxEnabled).apply();
            scheduleEditorHighlight();
            renderContent(false);
            return true;
        }
        if (id == R.id.action_share) {
            shareText();
            return true;
        }
        return false;
    }

    private void shareText() {
        if (loaded == null) {
            return;
        }
        String text = savedEditorText != null && editorInitialized
                ? editor.getText().toString()
                : (previewText != null ? previewText : loaded.text);
        if (text.length() > 100_000) {
            text = text.substring(0, 100_000) + "\n\n[...]";
        }
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("text/plain");
        send.putExtra(Intent.EXTRA_SUBJECT, displayName);
        send.putExtra(Intent.EXTRA_TEXT, text);
        try {
            startActivity(Intent.createChooser(send, getString(R.string.share)));
        } catch (Exception e) {
            PillNotifications.makeText(this, R.string.share_failed, PillNotifications.LENGTH_SHORT).show();
        }
    }

    @SuppressWarnings("deprecation")
    private boolean isTouchOnDocumentArea(MotionEvent event) {
        if (screenRoot == null || event == null) return false;
        if (progress != null && progress.getVisibility() == View.VISIBLE) return false;
        int[] rootLocation = new int[2];
        screenRoot.getLocationOnScreen(rootLocation);
        float x = event.getRawX() - rootLocation[0];
        float y = event.getRawY() - rootLocation[1];
        int width = screenRoot.getWidth();
        int height = screenRoot.getHeight();
        if (x < 0f || y < 0f || x > width || y > height) return false;
        if (pageControl != null && pageControl.getVisibility() == View.VISIBLE) {
            float left = pageControl.getLeft() + pageControl.getTranslationX();
            float top = pageControl.getTop() + pageControl.getTranslationY();
            float right = left + pageControl.getWidth();
            float bottom = top + pageControl.getHeight();
            if (x >= left && x <= right && y >= top && y <= bottom) {
                return false;
            }
        }
        if (bubbleContainer != null && bubbleContainer.getVisibility() == View.VISIBLE) {
            int originX = contentArea != null ? contentArea.getLeft() : 0;
            int originY = contentArea != null ? contentArea.getTop() : 0;
            float left = originX + bubbleContainer.getLeft()
                    + bubbleContainer.getTranslationX();
            float top = originY + bubbleContainer.getTop()
                    + bubbleContainer.getTranslationY();
            float right = left + bubbleContainer.getWidth();
            float bottom = top + bubbleContainer.getHeight();
            if (x >= left && x <= right && y >= top && y <= bottom) {
                return false;
            }
        }
        if (markdownToolbarController != null
                && markdownToolbarController.containsTouchAt(y)) return false;
        if (todoPillController != null
                && todoPillController.containsScreenPoint(x, y, rootLocation)) return false;
        if (headerOverlay != null) {
            float headerBottom = headerOverlay.getTop()
                    + headerOverlay.getHeight() - headerScrollController.headerCollapseOffset;
            if (headerBottom > 0f && y < headerBottom) return false;
        }
        boolean documentVisible = (webView != null && webView.getVisibility() == View.VISIBLE)
                || imagePreviewController.isOverlayVisible()
                || (editorLayout != null && editorLayout.getVisibility() == View.VISIBLE)
                || (verticalScroll != null && verticalScroll.getVisibility() == View.VISIBLE);
        return documentVisible;
    }

    private void trackNativeUserScroll(MotionEvent event) {
        int action = event.getActionMasked();
        int slop = android.view.ViewConfiguration.get(this).getScaledTouchSlop();
        if (action == MotionEvent.ACTION_DOWN) {
            nativeUserScrollTouching = true;
            nativeUserScrollMoved = false;
            nativeUserScrollDownX = event.getX();
            nativeUserScrollDownY = event.getY();
            nativeUserScrollEndAt = 0L;
        } else if (action == MotionEvent.ACTION_MOVE && nativeUserScrollTouching) {
            if (!nativeUserScrollMoved) {
                float dx = Math.abs(event.getX() - nativeUserScrollDownX);
                float dy = Math.abs(event.getY() - nativeUserScrollDownY);
                if (dx > slop || dy > slop) nativeUserScrollMoved = true;
            }
        } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            if (nativeUserScrollMoved) {
                nativeUserScrollEndAt = SystemClock.uptimeMillis();
            }
            nativeUserScrollTouching = false;
            nativeUserScrollMoved = false;
        }
    }

    private boolean isNativeUserScrollActive() {
        if (nativeUserScrollTouching && nativeUserScrollMoved) return true;
        return nativeUserScrollEndAt > 0
                && SystemClock.uptimeMillis() - nativeUserScrollEndAt <= 600L;
    }

    boolean isDocumentUserScrollActive() {
        if (pageControlDragging) return false;
        if (webView != null && webView.getVisibility() == View.VISIBLE
                && webView.isUserScrollActive()) {
            return true;
        }
        if (imagePreviewController.isUserScrollActive()) {
            return true;
        }
        return isNativeUserScrollActive();
    }

    void clearDocumentUserScrollState() {
        if (webView != null) webView.clearUserScrollState();
        imagePreviewController.clearUserScrollState();
        nativeDocumentTouchTracking = false;
        nativeUserScrollTouching = false;
        nativeUserScrollMoved = false;
        nativeUserScrollEndAt = 0L;
    }

    int currentVisibleScrollY() {
        if (webView != null && webView.getVisibility() == View.VISIBLE) {
            return webView.getScrollY();
        }
        if (editorLayout != null && editorLayout.getVisibility() == View.VISIBLE
                && showsTextEditor()) {
            return editor.getScrollY();
        }
        return verticalScroll != null ? verticalScroll.getScrollY() : 0;
    }

    private void applyRootInsetsPadding(View root) {
        headerScrollController.applyRootInsetsPadding(root);
    }

    private void updateStatusBarVisibility() {
        headerScrollController.updateStatusBarVisibility();
    }

    private void enforceFullscreenStatusBar() {
        headerScrollController.enforceFullscreenStatusBar();
    }

    private void bindHeaderIconViews(View backButton) {
        headerScrollController.bindHeaderIconViews(backButton);
    }

    private void applyHeaderTrayInset(int inset) {
        headerScrollController.applyHeaderTrayInset(inset);
    }

    private String withWebHeaderHeightStyle(String html) {
        return headerScrollController.withWebHeaderHeightStyle(html);
    }

    void applyWebHeaderHeightVariable(boolean refreshFreeSpace) {
        headerScrollController.applyWebHeaderHeightVariable(refreshFreeSpace);
    }

    void hideHeaderInstantlyForPositionRestore(int timeoutMs) {
        headerScrollController.hideHeaderInstantlyForPositionRestore(timeoutMs);
    }

    private int ensureHeaderFullHeight() {
        return headerScrollController.ensureHeaderFullHeight();
    }

    private int measureHeaderFullHeight() {
        return headerScrollController.measureHeaderFullHeight();
    }

    void handleDocumentScroll(int scrollY) {
        headerScrollController.handleDocumentScroll(scrollY);
    }

    private void trackPdfPinchGesture(MotionEvent event) {
        headerScrollController.trackPdfPinchGesture(event);
    }

    private void hideHeader() {
        headerScrollController.hideHeader();
    }

    private void showHeader() {
        headerScrollController.showHeader();
    }

    void resetHeader() {
        headerScrollController.resetHeader();
    }

    private boolean isToolbarAlwaysVisibleKind() {
        return headerScrollController.isToolbarAlwaysVisibleKind();
    }

    private boolean canToggleToolbarByTap() {
        return headerScrollController.canToggleToolbarByTap();
    }

    private void updateWebDocumentTopFreeSpace() {
        headerScrollController.updateWebDocumentTopFreeSpace();
    }

    void cancelPendingToolbarTapToggle() {
        headerScrollController.cancelPendingToolbarTapToggle();
    }

    private void scheduleToolbarTapToggle() {
        headerScrollController.scheduleToolbarTapToggle();
    }

    int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        AppLog.log("VIEW", "window focus=" + hasFocus);
        if (hasFocus) updateStatusBarVisibility();
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        resetHeader();
        updatePageControlOrientation();
        if (kind == Kind.EPUB && webView != null) {
            webView.postDelayed(this::refreshEpubPageControlFromView, 160L);
        }
    }

    boolean hasRecentUserGesture() {
        return lastUserGestureTime > 0
                && SystemClock.uptimeMillis() - lastUserGestureTime <= LEGACY_GESTURE_WINDOW_MS;
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent event) {
        int touchAction = event.getActionMasked();
        if (isTransitionAnimating() && touchAction == MotionEvent.ACTION_DOWN) {
            transitionSwallowTouch = true;
        }
        if (transitionSwallowTouch) {
            if (touchAction == MotionEvent.ACTION_DOWN) {
                cancelRestoreScrollAnimation();
                if (headerScrollController.suppressHeaderDuringPositionRestore) {
                    headerScrollController.suppressHeaderDuringPositionRestore = false;
                    if (contentArea != null) contentArea.removeCallbacks(headerScrollController.endHeaderRestoreRunnable);
                }
                if (headerScrollController.suppressHeaderDuringFontSettings) {
                    headerScrollController.suppressHeaderDuringFontSettings = false;
                    if (contentArea != null) {
                        contentArea.removeCallbacks(headerScrollController.endFontSettingsHeaderSuppression);
                    }
                }
                headerScrollController.lastScrollY = currentVisibleScrollY();
                headerScrollController.scrollDownAmount = 0;
                headerScrollController.scrollUpAmount = 0;
            }
            if (touchAction == MotionEvent.ACTION_UP
                    || touchAction == MotionEvent.ACTION_CANCEL) {
                transitionSwallowTouch = false;
            }
            return true;
        }
        if (touchAction == MotionEvent.ACTION_DOWN) {
            cancelPendingToolbarTapToggle();
            headerScrollController.toolbarTapCandidate = event.getPointerCount() == 1
                    && canToggleToolbarByTap()
                    && isTouchOnDocumentArea(event);
            if (headerScrollController.toolbarTapCandidate) {
                headerScrollController.toolbarTapDownX = event.getX();
                headerScrollController.toolbarTapDownY = event.getY();
                headerScrollController.toolbarTapDownTime = SystemClock.uptimeMillis();
            }
        } else if (headerScrollController.toolbarTapCandidate && touchAction == MotionEvent.ACTION_MOVE) {
            int tapSlop = ViewConfiguration.get(this).getScaledTouchSlop();
            if (event.getPointerCount() > 1
                    || Math.abs(event.getX() - headerScrollController.toolbarTapDownX) > tapSlop
                    || Math.abs(event.getY() - headerScrollController.toolbarTapDownY) > tapSlop) {
                headerScrollController.toolbarTapCandidate = false;
            }
        } else if (touchAction == MotionEvent.ACTION_POINTER_DOWN) {
            headerScrollController.toolbarTapCandidate = false;
        }
        if (touchAction == MotionEvent.ACTION_DOWN) {
            nativeDocumentTouchTracking = isTouchOnDocumentArea(event);
        }
        if (nativeDocumentTouchTracking) {
            trackNativeUserScroll(event);
        }
        if (touchAction == MotionEvent.ACTION_UP || touchAction == MotionEvent.ACTION_CANCEL) {
            nativeDocumentTouchTracking = false;
        }
        if (touchAction == MotionEvent.ACTION_DOWN) {
            cancelRestoreScrollAnimation();
            documentSession.pendingWebScroll = false;
            documentSession.pendingWebScrollSmooth = false;
            if (headerScrollController.suppressHeaderDuringPositionRestore) {
                headerScrollController.suppressHeaderDuringPositionRestore = false;
                if (contentArea != null) contentArea.removeCallbacks(headerScrollController.endHeaderRestoreRunnable);
            }
            if (headerScrollController.suppressHeaderDuringFontSettings) {
                headerScrollController.suppressHeaderDuringFontSettings = false;
                if (contentArea != null) {
                    contentArea.removeCallbacks(headerScrollController.endFontSettingsHeaderSuppression);
                }
            }
            headerScrollController.lastScrollY = currentVisibleScrollY();
            headerScrollController.scrollDownAmount = 0;
            headerScrollController.scrollUpAmount = 0;
            documentSession.pendingWebAnchorScript = null;
            legacyTouchDownX = event.getX();
            legacyTouchDownY = event.getY();
            legacyTouchDownTime = SystemClock.uptimeMillis();
        } else if (touchAction == MotionEvent.ACTION_UP && event.getPointerCount() == 1) {
            long now = SystemClock.uptimeMillis();
            int slop = android.view.ViewConfiguration.get(this).getScaledTouchSlop();
            if (now - legacyTouchDownTime <= 800L
                    && Math.abs(event.getX() - legacyTouchDownX) <= slop
                    && Math.abs(event.getY() - legacyTouchDownY) <= slop) {
                // A short stationary tap, as opposed to a scroll/fling or an
                // automatic redirect while the page is idle.
                lastUserGestureTime = now;
            }
            if (headerScrollController.toolbarTapCandidate
                    && now - headerScrollController.toolbarTapDownTime <= 350L
                    && Math.abs(event.getX() - headerScrollController.toolbarTapDownX) <= slop
                    && Math.abs(event.getY() - headerScrollController.toolbarTapDownY) <= slop) {
                scheduleToolbarTapToggle();
            }
            headerScrollController.toolbarTapCandidate = false;
        } else if (touchAction == MotionEvent.ACTION_CANCEL) {
            headerScrollController.toolbarTapCandidate = false;
        }
        if (event.getPointerCount() > 0) {
            // Detector coordinates are window-local; remember the window offset
            // so the focal point can be mapped to screen and viewport space.
            windowOffsetX = event.getRawX() - event.getX();
            windowOffsetY = event.getRawY() - event.getY();
        }
        trackPdfPinchGesture(event);
        if (imagePreviewController.isZoomableImagePreview()) {
            if (imagePreviewController.handleZoomGesture(event)) return true;
            return super.dispatchTouchEvent(event);
        }
        if (imagePreviewController.isImagePreview() || isDotPreview()) {
            // The WebView handles pinch zoom and panning of images/graphs itself.
            return super.dispatchTouchEvent(event);
        }
        if (scaleDetector != null) {
            scaleDetector.onTouchEvent(event);
        }

        // Two-finger gestures belong to the zoom handler. If the ScrollView or
        // the preview WebView also processed them, they would scroll the content
        // (and auto-hide the header) while the zoom is anchoring the focal point.
        // Cancel the child gesture when the second finger arrives and swallow the
        // rest until every finger is up.
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
            suppressChildTouches = false;
        }
        if (event.getPointerCount() >= 2) {
            if (event.getActionMasked() == MotionEvent.ACTION_CANCEL) {
                suppressChildTouches = false;
            } else if (!suppressChildTouches) {
                suppressChildTouches = true;
                MotionEvent cancel = MotionEvent.obtain(event);
                cancel.setAction(MotionEvent.ACTION_CANCEL);
                super.dispatchTouchEvent(cancel);
                cancel.recycle();
            }
            return true;
        }
        if (suppressChildTouches) {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                suppressChildTouches = false;
            }
            return true;
        }
        return super.dispatchTouchEvent(event);
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        String commentEditorJson = PendingCommentEditorCodec.toJson(activeCommentEditor);
        if (commentEditorJson != null) {
            outState.putString("comment_editor_state", commentEditorJson);
        }
        if (!isDirty()) return;
        try {
            File next = File.createTempFile("draft-", ".txt", getCacheDir());
            try (OutputStream out = new FileOutputStream(next)) {
                String draft = loaded.isBinary() ? DocumentEncoding.hex(draftBytes)
                        : editor.getText().toString();
                out.write(draft.getBytes(StandardCharsets.UTF_8));
            }
            if (draftFile != null && !draftFile.equals(next)) {
                //noinspection ResultOfMethodCallIgnored
                draftFile.delete();
                ACTIVE_DRAFTS.remove(draftFile.getAbsolutePath());
            }
            draftFile = next;
            ACTIVE_DRAFTS.add(draftFile.getAbsolutePath());
            outState.putString("draft_file", next.getAbsolutePath());
            outState.putBoolean("draft_editing", editing);
            outState.putByteArray("draft_source_hash", sha256(loaded.originalBytes));
            outState.putBoolean("draft_conflict", restoredConflict);
        } catch (IOException e) {
            PillNotifications.makeText(this, getString(R.string.save_failed, e.getMessage()),
                    PillNotifications.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        if (ocrController != null) ocrController.destroy();
        cancelScreenTransition();
        cancelRestoreScrollAnimation();
        clearFontSnapshot();
        fontSnapshotToken++;
        cancelEditorFling();
        if (contentArea != null) {
            contentArea.removeCallbacks(processingProgressPoller);
            contentArea.removeCallbacks(pdfSelectionExtractionResume);
            contentArea.removeCallbacks(pdfTextUiRunnable);
            contentArea.removeCallbacks(pdfTextRefreshRunnable);
        }
        if (editorVelocityTracker != null) {
            editorVelocityTracker.recycle();
            editorVelocityTracker = null;
        }
        documentSession.pendingWebAnchorScript = null;
        pendingRecordAudioAction = null;
        audioPlayer.release();
        if (audioRecorder != null) {
            audioRecorder.cancel();
            audioRecorder = null;
        }
        if (documentWatcher != null) documentWatcher.destroy();
        bubbleIconController.cancelAll();
        searchController.cancelPending();
        if (relatedImages != null) {
            relatedImages.disable();
            relatedImages = null;
        }
        if (isFinishing() && draftFile != null) {
            //noinspection ResultOfMethodCallIgnored
            draftFile.delete();
            ACTIVE_DRAFTS.remove(draftFile.getAbsolutePath());
        }
        if (headerScrollController.headerAnimator != null) {
            headerScrollController.headerAnimator.cancel();
            headerScrollController.headerAnimator = null;
        }
        if (imagePreviewController != null) imagePreviewController.release();
        ObservableWebView activeWebView = webView;
        if (activeWebView != null) {
            activeWebView.stopLoading();
            if (activeWebView.getParent() instanceof ViewGroup) {
                ((ViewGroup) activeWebView.getParent()).removeView(activeWebView);
            }
            activeWebView.destroy();
            webView = null;
        }
        PdfPreview.Session session = pdfSession;
        pdfSession = null;
        if (session != null) {
            File dir = session.pageDir;
            session.close();
            PdfPreview.deleteDirectory(dir);
        }
        for (CachedDocument cached : documentSession.documentCache.values()) {
            if (cached == null) continue;
            if (cached.pdfSession != null && cached.pdfSession != session) {
                PdfPreview.Session cachedSession = cached.pdfSession;
                File dir = cachedSession.pageDir;
                cachedSession.close();
                PdfPreview.deleteDirectory(dir);
            }
            if (cached.relatedImages != null) {
                cached.relatedImages.disable();
            }
            if (cached.webView != null && cached.webView != activeWebView) {
                cached.webView.stopLoading();
                if (cached.webView.getParent() instanceof ViewGroup) {
                    ((ViewGroup) cached.webView.getParent()).removeView(cached.webView);
                }
                cached.webView.destroy();
            }
        }
        documentSession.documentCache.clear();
        synchronized (epubResourceRoots) {
            for (File root : new ArrayList<>(epubResourceRoots)) {
                EpubParser.deleteDirectory(root);
            }
            epubResourceRoots.clear();
        }
        super.onDestroy();
    }

    @SuppressWarnings("deprecation")
    int color(int resourceId) {
        return getColor(resourceId);
    }
}
