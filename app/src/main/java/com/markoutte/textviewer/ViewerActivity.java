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
    private static final String HTML_DOCUMENT_HOST = "document.local";
    private static final String PDF_PREVIEW_BASE_URL = "https://pdf-preview.local/";
    private static final String PDF_PREVIEW_HOST = "pdf-preview.local";
    private static final String KEY_WRAP = "wrap";
    private static final String KEY_WHITESPACE = "show_whitespace";
    private static final String KEY_LINE_NUMBERS = "line_numbers";
    private static final String KEY_SYNTAX = "syntax_highlighting";
    private static final String KEY_OCR_LANGUAGE = "ocr_language";
    private static final float EDITOR_LINE_SPACING_MULTIPLIER = 1.3f;
    // Images and hex dumps are embedded in the page as base64, so they are capped.
    private static final int IMAGE_MAX_BYTES = 6 * 1024 * 1024;
    private static final int FB2_MAX_BYTES = 16 * 1024 * 1024;
    private static final int EPUB_MAX_BYTES = 32 * 1024 * 1024;
    private static final int DOCX_MAX_BYTES = 32 * 1024 * 1024;
    private static final int HEX_MAX_BYTES = 1024 * 1024;
    private static final long RECENT_COPY_MAX_BYTES = 500L * 1024L * 1024L;
    private static final int REQUEST_SAVE_AS = 2002;
    static final int REQUEST_RECORD_AUDIO = 2004;
    static final String EXTRA_COMMENT_ID = "com.markoutte.textviewer.extra.COMMENT_ID";
    static final String EXTRA_LOCAL_PATH = "com.markoutte.textviewer.extra.LOCAL_PATH";
    static final String EXTRA_RELATED_DIR =
            "com.markoutte.textviewer.extra.RELATED_DIR";
    static final String EXTRA_START_EDITING = "com.markoutte.textviewer.extra.START_EDITING";
    private static final long DRAFT_MAX_AGE_MS = 24 * 60 * 60 * 1000L;
    private static final long LEGACY_GESTURE_WINDOW_MS = 1000L;
    private static final Set<String> ACTIVE_DRAFTS = Collections.synchronizedSet(new HashSet<>());

    private TextView contentView;
    private WhitespaceLayout whitespaceLayout;
    private TextView banner;
    private TextView errorText;
    private TextView titleView;
    private TextView subtitleView;
    private View headerView;
    private View headerOverlay;
    private ScrollView verticalScroll;
    private WrapHorizontalScrollView horizontalScroll;
    private WrapHorizontalScrollView editorScroll;
    private FrameLayout contentArea;
    private View screenRoot;
    private boolean transitionSwallowTouch;
    private ViewerScreenTransition screenTransition;
    private ObservableWebView webView;
    private ImagePreviewController imagePreviewController;
    private ProcessingProgressView progress;
    private View errorBox;
    private View retryButton;
    private View overflowButton;
    private ImageButton saveButton;
    private ImageButton reloadButton;
    private ImageButton headingButton;
    private ImageButton externalWarningButton;
    private View bubbleContainer;
    private ImageButton undoButton;
    private ImageButton redoButton;
    private BubbleIconController bubbleIconController;
    private ViewerSearchController searchController;
    private EditText editor;
    private TodoPillController todoPillController;
    private TodoDocumentController todoDocumentController;
    private WhitespaceLayout editorLayout;
    private final List<Object> editorSyntaxSpans = new ArrayList<>();
    private int highlightGeneration;
    private byte[] draftBytes;
    private RelatedImages relatedImages;
    private boolean editing;
    private MarkdownToolbarController markdownToolbarController;
    private MarkdownHeadingsController markdownHeadingsController;
    private ExternalResourcesController externalResourcesController;
    private int baseEditorPaddingBottom;
    private boolean saving;
    private Runnable pendingSaveAsAction;
    private boolean loading;
    private boolean settingEditor;
    private boolean editorInitialized;
    private boolean loadedEditable;
    private String savedEditorText;
    private String restoredDraft;
    private boolean restoredEditing;
    private File draftFile;
    private File loadedFallbackCopy;
    private String currentDocumentHash;
    private boolean currentUriPersisted;
    private String previewText;
    private byte[] restoredSourceHash;
    private boolean restoredConflict;

    String displayName;
    private Uri uri;
    private File openedLocalFile;
    private volatile File resolvedDocumentFile;
    private volatile File relatedDirHint;
    private TextLoader.Result loaded;
    private float appliedFontSize = FontSettingsStore.DEFAULT_FONT_SIZE;
    private FontSettingsStore fontSettings;
    private int baseContentPaddingLeft;
    private int baseContentPaddingTop;
    private int baseContentPaddingRight;
    private int baseContentPaddingBottom;
    private float baseContentLineSpacingExtra;
    private float baseContentLineSpacingMultiplier = 1f;
    private Typeface jetBrainsMonoTypeface;
    private OverScroller editorFlingScroller;
    private VelocityTracker editorVelocityTracker;
    private int editorActivePointerId = MotionEvent.INVALID_POINTER_ID;
    private float editorDownY;
    private boolean editorDragStarted;
    private boolean editorFlingActive;
    private boolean wrap;
    private boolean showWhitespace;
    private boolean showLineNumbers;
    private boolean syntaxEnabled;
    // Set to false for content pushed by another app via ACTION_SEND. The
    // JavaScript preview is only auto-loaded for files the user opened.
    private boolean allowMarkdownPreview = true;
    private boolean darkTheme;
    private boolean previewLoaded;
    private boolean previewPageReady;
    private SyntaxHighlighter.Language language = SyntaxHighlighter.Language.PLAIN;
    private Kind kind = Kind.TEXT;
    private CharSequence highlightedText;
    private String previewHtml;
    SyntaxHighlighter.Palette palette;
    private ScaleGestureDetector scaleDetector;
    private boolean pinching;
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
    private long lastUserGestureTime;
    private float legacyTouchDownX;
    private float legacyTouchDownY;
    private long legacyTouchDownTime;
    private boolean toolbarTapCandidate;
    private float toolbarTapDownX;
    private float toolbarTapDownY;
    private long toolbarTapDownTime;
    private volatile Runnable pendingToolbarTapToggle;
    private volatile double headerVisibleCssHeight = 64d;
    private volatile int toolbarTapGeneration;
    private DocumentWatcher documentWatcher;
    private boolean activityResumed;
    private int headerFullHeight;
    private boolean headerHidden;
    private boolean statusBarHidden;
    private int webDocumentTopFreeSpacePx;
    private int systemBarBottomInset;
    int imeBottomInset;
    private int loggedInsetLeft = Integer.MIN_VALUE;
    private int loggedInsetTop = Integer.MIN_VALUE;
    private int loggedInsetRight = Integer.MIN_VALUE;
    private int loggedInsetBottom = Integer.MIN_VALUE;
    private int loggedInsetIme = Integer.MIN_VALUE;
    private int insetLeft;
    private int insetTop;
    private int insetRight;
    private int insetBottom;
    private int insetIme;
    private int appliedPadLeft = -1;
    private int appliedPadTop = -1;
    private int appliedPadRight = -1;
    private int appliedPadBottom = -1;
    private boolean loggedStatusVisible;


    private boolean suppressHeaderDuringPositionRestore;
    private boolean suppressHeaderDuringFontSettings;
    private int headerCollapseOffset;
    private int baseHeaderPaddingTop;
    private int headerTrayInset;
    private final List<View> headerIconViews = new ArrayList<>();
    private float headerIconAlpha = 1f;
    private final Runnable endHeaderRestoreRunnable = () -> {
        suppressHeaderDuringPositionRestore = false;
        lastScrollY = -1;
        scrollDownAmount = 0;
        scrollUpAmount = 0;
    };
    private final Runnable endFontSettingsHeaderSuppression = () -> {
        suppressHeaderDuringFontSettings = false;
        lastScrollY = -1;
        scrollDownAmount = 0;
        scrollUpAmount = 0;
    };
    private ValueAnimator headerAnimator;
    private int lastScrollY = -1;
    private long lastEpubScrollLogAt;
    private int lastEpubScrollLogY = Integer.MIN_VALUE;
    private int scrollDownAmount;
    private int scrollUpAmount;
    private boolean pdfPinchActive;
    private float pdfZoomHeaderRemainder;
    private float pdfPinchLastDistance;
    private int pdfPinchPointerId0 = MotionEvent.INVALID_POINTER_ID;
    private int pdfPinchPointerId1 = MotionEvent.INVALID_POINTER_ID;
    volatile boolean destroyed;
    private int loadToken;
    private final List<HistoryEntry> history = new ArrayList<>();
    final List<DocumentComment> comments = new ArrayList<>();
    private boolean previewCommentsReady;
    private boolean previewCommentsScriptReady;
    private String previewCommentsScript;
    private long pendingCommentId = -1;
    private boolean pendingStartEditing;
    private Runnable pendingRecordAudioAction;
    PendingCommentEditor activeCommentEditor;
    PendingCommentEditor pendingCommentEditorRestore;
    CommentAudioRecorder audioRecorder;
    final CommentAudioPlayer audioPlayer = new CommentAudioPlayer();
    private final Map<String, CachedDocument> documentCache = new HashMap<>();
    private CachedDocument pendingCachedRestore;
    private Boolean pendingCachedEditingMode;
    private HistoryEntry pendingRestore;
    private ReloadPosition pendingReloadPosition;
    private Kind pendingReloadKind;
    private int pendingWebScrollX;
    private int pendingWebScrollY;
    private boolean pendingWebScroll;
    private boolean pendingWebScrollSmooth;
    private boolean smoothWebRestoreActive;
    private boolean modeTogglePending;
    private int modeToggleToken;
    private int toggleScrollGeneration;
    private float pendingToggleWebRatio = -1f;
    private float lastPreviewCssViewportHeight;
    private String pendingToggleWebAnchorJson;
    private int pendingToggleWebGeneration = -1;
    private boolean pendingToggleWebApplied;
    private long pendingToggleGestureBaseline;
    private int restoreScrollGeneration;
    private ValueAnimator restoreScrollAnimator;
    private ValueAnimator epubPageScrollAnimator;
    private ImageView fontSnapshotView;
    private Bitmap fontSnapshotBitmap;
    private boolean fontSnapshotCapturing;
    private int fontSnapshotToken;
    private long lastFontSettingsChangeAt;
    private ViewTreeObserver.OnPreDrawListener fontSnapshotPreDrawListener;
    private final Runnable fontSnapshotHideRunnable = this::clearFontSnapshot;
    private String pendingWebAnchorScript;
    private ReloadPosition pendingEpubRestorePosition;
    private boolean pendingEpubRestoreSmooth;
    private boolean pendingEpubRestoreLayoutReady;
    private volatile File htmlResourceRoot;
    private volatile File epubResourceRoot;
    private final Set<File> epubResourceRoots =
            Collections.synchronizedSet(new HashSet<>());
    private volatile PdfPreview.Session pdfSession;
    private volatile int pdfPriorityPage = 1;
    private View pageControl;
    private IconStepSliderView pageSlider;
    private int pageCurrentPage = 1;
    private int pageTotalPages;
    private boolean pageControlDragging;
    private boolean pageControlLandscape;
    private boolean pageControlLandscapeConfigured;
    private boolean pageActionPdf;
    private List<File> comicPageFiles = Collections.emptyList();
    private PaddleOcrController ocrController;
    private final Runnable pdfSelectionExtractionResume = () -> {
        PdfPreview.Session session = pdfSession;
        if (session != null) session.setTextExtractionPaused(false);
        AppLog.log("PDF", "selection extraction pause timeout");
    };
    private final Set<Integer> appliedPdfTextPages = new HashSet<>();
    private boolean pdfProgressCompleteLogged;
    private boolean pdfTextUiScheduled;
    private boolean pdfTextRefreshScheduled;
    private volatile boolean pdfTextSelectionActive;
    private final Runnable pdfTextUiRunnable = () -> {
        pdfTextUiScheduled = false;
        if (destroyed || kind != Kind.PDF) return;
        updateEditorControls();
        maybeApplyPdfTextLayers();
        updatePdfProcessingTasks();
        maybeFinishPdfProgress();
    };
    private final Runnable pdfTextRefreshRunnable = () -> {
        pdfTextRefreshScheduled = false;
        if (destroyed || kind != Kind.PDF || !isPreviewActive()) return;
        if (!comments.isEmpty()) refreshPreviewComments();
        searchController.refreshIfVisible();
    };
    private final Runnable processingProgressPoller = new Runnable() {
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
    private volatile boolean htmlPreviewActive;
    private boolean hadStorageAccess;
    private boolean hasExternalReferences;
    private volatile boolean allowExternalResources;
    private static final int MAX_HISTORY = 100;
    private static final int MAX_CACHED_DOCUMENTS = 8;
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
        baseHeaderPaddingTop = headerView != null ? headerView.getPaddingTop() : 0;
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
                if (trayInset > headerTrayInset) {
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
                insetLeft = Math.max(cutout.left, navBars.left);
                insetTop = 0;
                insetRight = Math.max(cutout.right, navBars.right);
                insetBottom = Math.max(cutout.bottom, navBars.bottom);
                insetIme = imeBottom;
                applyRootInsetsPadding(v);
                if (cutout.left != loggedInsetLeft || cutout.top != loggedInsetTop
                        || cutout.right != loggedInsetRight
                        || systemBarBottomInset != loggedInsetBottom
                        || imeBottom != loggedInsetIme
                        || statusVisible != loggedStatusVisible) {
                    loggedInsetLeft = cutout.left;
                    loggedInsetTop = cutout.top;
                    loggedInsetRight = cutout.right;
                    loggedInsetBottom = systemBarBottomInset;
                    loggedInsetIme = imeBottom;
                    loggedStatusVisible = statusVisible;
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
                            && !comments.isEmpty()) {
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
                        lastScrollY = -1;
                        scrollDownAmount = 0;
                        scrollUpAmount = 0;
                    }
                });
        applyFontSettings();
        applyWrap();
        applyWhitespace();
        applyLineNumbers();

        headerView.post(() -> {
            headerFullHeight = headerView.getHeight();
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
                startDocumentPathSearch(loaded, displayName, uri, loadToken);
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
        comments.clear();
        comments.addAll(fresh);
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
        pendingCommentId = intent.getLongExtra(EXTRA_COMMENT_ID, -1);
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
                + " commentId=" + pendingCommentId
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
            @Override public boolean isPreviewReady() { return previewCommentsReady; }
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

    private void clearDocumentWatch() {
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
    private void rebaseDocumentWatchOnResolvedFile(final File resolvedFile) {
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
        final int capturedLoadToken = loadToken;
        final String[] capturedAnchor = {null};
        final Runnable proceed = () -> {
            if (destroyed) return;
            final ReloadPosition position = basePosition == null ? null
                    : basePosition.withWebAnchor(capturedAnchor[0]);
            confirmSaveChanges(() -> {
                pendingReloadKind = kind;
                pendingReloadPosition = position;
                restoredConflict = false;
                loadFile(true);
            });
        };
        if (captureWebAnchor) {
            webView.evaluateJavascript(ReloadAnchorScripts.CAPTURE, value -> {
                if (destroyed || capturedLoadToken != loadToken) return;
                capturedAnchor[0] = DocumentSupport.decodeEvaluateString(value);
                proceed.run();
            });
        } else {
            proceed.run();
        }
    }

    private ScrollState captureReloadScrollState() {
        if (loaded == null) return null;
        // A standalone image preview uses WebView zoom/pan state that is not
        // preserved across a reload, so restoring pixel offsets is misleading.
        if (kind == Kind.IMAGE && !isHexEditing()) return null;
        ScrollState state = captureScrollState();
        if (state.mode == 2 && !showsTextEditor()) return null;
        if (state.mode == 1 && !(isPreviewActive() || isHexEditing())) return null;
        return state;
    }

    private ReloadPosition captureReloadPosition(ScrollState fallback,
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

    private void logEpubDiagnostics(final ObservableWebView target, final String stage,
                                    final int generation) {
        if (target == null || destroyed) return;
        try {
            target.evaluateJavascript(ReloadAnchorScripts.DIAGNOSTICS, value -> {
                if (destroyed) return;
                String data = DocumentSupport.decodeEvaluateString(value);
                if (data == null) data = value;
                AppLog.log("EPUB", "diag " + stage + " kind=" + kind
                        + " gen=" + generation + "/" + restoreScrollGeneration
                        + " currentView=" + (webView == target)
                        + " previewReady=" + previewPageReady
                        + " data=" + data);
            });
        } catch (Exception e) {
            AppLog.log("EPUB", "diag " + stage + " error=" + e);
        }
    }

    private void logEpubScroll(ObservableWebView view, int scrollY) {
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
                + " restoring=" + suppressHeaderDuringPositionRestore
                + " pendingAnchor=" + (pendingWebAnchorScript != null)
                + " pendingScroll=" + pendingWebScroll
                + " smooth=" + smoothWebRestoreActive
                + " generation=" + restoreScrollGeneration);
    }

    private static int savedPdfPageForOpen(Context context, Uri target, File localFile) {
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

    private void prewarmPdfPage(int page) {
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

    private void loadFile() {
        loadFile(false);
    }

    private void loadFile(boolean keepReloadScroll) {
        cancelRestoreScrollAnimation();
        if (!keepReloadScroll) {
            pendingReloadPosition = null;
            pendingReloadKind = null;
            pendingWebAnchorScript = null;
        }
        if ((uri == null && openedLocalFile == null)
                || (uri != null && "file".equalsIgnoreCase(uri.getScheme()))) {
            return;
        }
        clearDocumentWatch();
        final int token = ++loadToken;
        pendingToggleWebRatio = -1f;
        pendingToggleWebAnchorJson = null;
        pendingToggleWebGeneration = -1;
        pendingToggleWebApplied = false;
        loadedFallbackCopy = null;
        loading = true;
        imagePreviewController.close();
        if (searchController.isVisible()) {
            searchController.close();
        }
        todoDocumentController.resetForNewDocument();
        todoPillController.updateVisibility();
        updateEditorControls();
        progress.showIndicator();
        showInitialProcessingTasks();
        startProcessingProgressPoller();
        errorBox.setVisibility(View.GONE);
        verticalScroll.setVisibility(View.INVISIBLE);
        if (webView != null) {
            webView.setVisibility(View.GONE);
        }
        editorLayout.setVisibility(View.GONE);
        previewLoaded = false;
        webDocumentTopFreeSpacePx = 0;
        banner.setVisibility(View.GONE);
        titleView.setText(displayName != null ? displayName : getString(R.string.app_name));
        subtitleView.setText(R.string.loading);
        subtitleView.setVisibility(View.VISIBLE);
        resetHeader();

        AppLog.log("FILE", "open name=" + displayName + " uri=" + uri
                + " local=" + openedLocalFile
                + " uriPersisted=" + currentUriPersisted
                + " relatedHint=" + relatedDirHint
                + " storageAccess=" + StorageAccess.hasAccess(this));
        final Uri target = uri;
        final File localTarget = openedLocalFile;
        final boolean allowExternalAtLoad = allowExternalResources;
        final android.content.Context appContext = getApplicationContext();
        final String name = displayName;
        if (DocumentSupport.mightUsePreview(name)) {
            contentArea.post(() -> {
                if (!destroyed && webView == null) ensureWebView();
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
                        if (!currentUriPersisted) {
                            fallbackCopy = writeRecentCopy(appContext, target, resolvedPath,
                                    name, null);
                            AppLog.log("FILE", "fallback copy path=" + fallbackCopy
                                    + " uri=" + target);
                        }
                        CbzParser.Result parsed = CbzParser.parse(appContext, target, null,
                                darkTheme);
                        epubResourceRoots.add(parsed.resourceRoot);
                        TextLoader.Result result = TextLoader.archiveResult(parsed.archiveSize);
                        prepared = new Prepared(result, Kind.COMIC, parsed.html, false,
                                null, parsed.resourceRoot, parsed.pageCount, parsed.pageFiles);
                    } else {
                        int maxBytes = pdf ? HEX_MAX_BYTES
                                : (raster ? IMAGE_MAX_BYTES
                                : (docx ? DOCX_MAX_BYTES
                                : (epub ? EPUB_MAX_BYTES
                                : (fb2 ? FB2_MAX_BYTES : TextLoader.MAX_BYTES))));
                        AppLog.log("FILE", "load uri target=" + target
                                + " name=" + name + " maxBytes=" + maxBytes
                                + " uriPersisted=" + currentUriPersisted);
                        TextLoader.Result result = TextLoader.load(appContext, target,
                                maxBytes, raster || pdf);
                        AppLog.log("FILE", "loaded uri bytes=" + result.totalSize
                                + " truncated=" + result.truncated
                                + " binary=" + result.isBinary() + " target=" + target);
                        resolvedPath = Util.documentFile(appContext, target);
                        if (!currentUriPersisted) {
                            fallbackCopy = writeRecentCopy(appContext, target, resolvedPath,
                                    name, result);
                            AppLog.log("FILE", "fallback copy path=" + fallbackCopy
                                    + " uri=" + target + " truncated=" + result.truncated);
                        }
                        boolean editable = canEdit(result);
                        if (pdf) {
                            int preferredPage = savedPdfPageForOpen(appContext, target, null);
                            prepared = preparePdf(name, result, target, resolvedPath, editable,
                                    preferredPage);
                        } else {
                            prepared = prepare(name, result, allowMarkdownPreview, editable,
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
                                localTarget, darkTheme);
                        epubResourceRoots.add(parsed.resourceRoot);
                        TextLoader.Result result = TextLoader.archiveResult(parsed.archiveSize);
                        prepared = new Prepared(result, Kind.COMIC, parsed.html, false,
                                null, parsed.resourceRoot, parsed.pageCount, parsed.pageFiles);
                    } else {
                        int maxBytes = pdf ? HEX_MAX_BYTES
                                : (raster ? IMAGE_MAX_BYTES
                                : (docx ? DOCX_MAX_BYTES
                                : (epub ? EPUB_MAX_BYTES
                                : (fb2 ? FB2_MAX_BYTES : TextLoader.MAX_BYTES))));
                        TextLoader.Result result = TextLoader.loadFile(localTarget,
                                maxBytes, raster || pdf);
                        boolean editable = canEdit(result);
                        if (pdf) {
                            int preferredPage = savedPdfPageForOpen(appContext, null, localTarget);
                            prepared = preparePdf(name, result, null, localTarget, editable,
                                    preferredPage);
                        } else {
                            prepared = prepare(name, result, allowMarkdownPreview, editable,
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
            runOnUiThread(() -> {
                if (destroyed || isFinishing() || token != loadToken) {
                    return;
                }
                resolvedDocumentFile = finalResolvedPath;
                loadedFallbackCopy = finalFallbackCopy;
                AppLog.log("FILE", "resolved target=" + target
                        + " localTarget=" + localTarget
                        + " resolvedPath=" + finalResolvedPath
                        + " fallbackCopy=" + finalFallbackCopy
                        + " relatedHint=" + relatedDirHint);
                if (finalPrepared != null) {
                    AppLog.log("FILE", "loaded kind=" + finalPrepared.kind
                            + " bytes=" + (finalPrepared.result == null ? -1
                            : finalPrepared.result.totalSize)
                            + " loadMs=" + (System.currentTimeMillis() - loadStartedAt));
                    bind(finalPrepared.result, finalLanguage, finalHighlighted,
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
                            && (relatedDirHint == null || !relatedDirHint.isDirectory())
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
                    showError(describeFailure(finalFailure));
                }
            });
        }, "text-loader").start();
    }

    /**
     * Shared text comes from another app and is not a file the user picked.
     * Never auto-load the JavaScript Markdown preview for it: the sender
     * controls both the content and the display name used to detect the
     * language.
     */
    private void bindSharedText(TextLoader.Result result) {
        SyntaxHighlighter.Language detected = SyntaxHighlighter.detect(displayName);
        if (detected == SyntaxHighlighter.Language.MARKDOWN) {
            detected = SyntaxHighlighter.Language.PLAIN;
        }
        bind(result, detected, makeHighlightedText(detected, result.text), Kind.TEXT,
                null, canEdit(result), false, null, null, 0, 1, null,
                result.originalBytes == null ? null
                        : RecentFiles.sha256Hex(result.originalBytes));
    }

    private static File writeRecentCopy(Context context, Uri uri, File sourceFile,
                                        String name, TextLoader.Result result) {
        if (context == null || (uri == null && (sourceFile == null
                || !sourceFile.isFile()))) {
            return null;
        }
        File temp = null;
        try {
            String identity = uri != null ? uri.toString() : sourceFile.getAbsolutePath();
            byte[] digest = sha256((identity + "|" + (name == null ? "" : name))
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
                if (bytes.length > RECENT_COPY_MAX_BYTES) {
                    AppLog.log("FILE", "fallback copy too large uri=" + uri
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
                } else if (uri != null) {
                    input = context.getContentResolver().openInputStream(uri);
                }
                if (input == null) {
                    AppLog.log("FILE", "fallback copy stream null uri=" + uri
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
                        if (total > RECENT_COPY_MAX_BYTES) {
                            AppLog.log("FILE", "fallback copy too large uri=" + uri
                                    + " bytes>" + RECENT_COPY_MAX_BYTES);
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
                AppLog.log("FILE", "fallback copy rename failed uri=" + uri
                        + " temp=" + temp + " target=" + target);
                //noinspection ResultOfMethodCallIgnored
                temp.delete();
                return null;
            }
            AppLog.log("FILE", "fallback copy written path=" + target
                    + " bytes=" + target.length() + " uri=" + uri
                    + " source=" + (sourceFile != null && sourceFile.isFile()
                    ? "file" : "uri"));
            return target;
        } catch (Exception e) {
            AppLog.log("FILE", "fallback copy failed uri=" + uri
                    + " name=" + name + " error=" + e);
            if (temp != null) {
                //noinspection ResultOfMethodCallIgnored
                temp.delete();
            }
            return null;
        }
    }

    private void startDocumentPathSearch(final TextLoader.Result result,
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
            runOnUiThread(() -> {
                if (destroyed || token != loadToken || uri == null || !uri.equals(target)) {
                    AppLog.log("FILE", "pathSearch ignored token/uri mismatch name=" + name);
                    return;
                }
                if (resolvedDocumentFile != null && resolvedDocumentFile.isFile()) return;
                resolvedDocumentFile = found;
                RecentFiles.updateUriLocation(this, target, found);
                rebaseDocumentWatchOnResolvedFile(found);
                if (webView == null) return;
                if (kind == Kind.MARKDOWN) {
                    refreshRelatedImages(webView);
                } else if (kind == Kind.HTML) {
                    previewLoaded = false;
                    renderContent(false);
                }
            });
        }, "document-path-search").start();
    }

    private boolean isRecentFallbackCopy(File file) {
        if (file == null) return false;
        try {
            File root = new File(getFilesDir(), "shared-docs").getCanonicalFile();
            String path = file.getCanonicalPath();
            return path.startsWith(root.getPath() + File.separator);
        } catch (Exception ignored) {
            return false;
        }
    }

    private void startLocalRelatedDirSearch(final TextLoader.Result result,
                                            final String name, final File localFile,
                                            final int token) {
        if (result == null || result.originalBytes == null) return;
        AppLog.log("FILE", "localDirSearch start name=" + name
                + " localCopy=" + localFile + " hint=" + relatedDirHint
                + " bytes=" + result.originalBytes.length);
        new Thread(() -> {
            File found = Util.searchExternalStorageForDocument(name, result.originalBytes);
            AppLog.log("FILE", "localDirSearch result name=" + name + " found=" + found);
            if (found == null) return;
            final File original = found;
            runOnUiThread(() -> {
                if (destroyed || token != loadToken) return;
                if (openedLocalFile == null || !openedLocalFile.equals(localFile)) return;
                File parent = original.getParentFile();
                if (parent == null || !parent.isDirectory() || !parent.canRead()) return;
                relatedDirHint = parent;
                AppLog.log("FILE", "localDirSearch applied hint=" + parent);
                RecentFiles.updateLocalCopy(ViewerActivity.this, localFile, original,
                        parent.getAbsolutePath());
                if (kind == Kind.MARKDOWN && webView != null) {
                    refreshRelatedImages(webView);
                } else if (kind == Kind.HTML) {
                    previewLoaded = false;
                    renderContent(false);
                }
            });
        }, "local-related-dir-search").start();
    }

    private CharSequence makeHighlightedText(SyntaxHighlighter.Language target,
                                             String text) {
        if (target == SyntaxHighlighter.Language.PLAIN || palette == null
                || text == null || text.length() > SyntaxHighlighter.MAX_HIGHLIGHT_CHARS) {
            return null;
        }
        try {
            return SyntaxHighlighter.highlight(text, target, palette);
        } catch (Exception ignored) {
            return null;
        }
    }

    /** Picks the preview for a loaded file. Runs on the loader thread. */
    private Prepared prepare(String name, TextLoader.Result result, boolean allowPreview,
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
                            Fb2Parser.toHtml(result.text, darkTheme), false);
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
                            PreviewHtml.rtf(content, darkTheme), false);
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
                        PreviewHtml.image(svg, "image/svg+xml", darkTheme), editable);
            }
            if (DocumentKind.isTodoName(name)) {
                return new Prepared(result, Kind.TODO,
                        PreviewHtml.todo(result.text, darkTheme, editable), editable);
            }
            if (DocumentKind.isHtmlName(name) && !result.truncated) {
                return new Prepared(result, Kind.HTML, result.text, editable);
            }
            if (DocumentKind.isDotName(name) && !result.truncated) {
                return new Prepared(result, Kind.DOT,
                        PreviewHtml.dot(result.text, darkTheme), editable);
            }
            if (DocumentKind.isCsvName(name) && !result.truncated) {
                return new Prepared(result, Kind.CSV,
                        PreviewHtml.csv(result.text, darkTheme,
                                DocumentKind.isTsvName(name)), editable);
            }
            if (SyntaxHighlighter.detect(name) == SyntaxHighlighter.Language.MARKDOWN) {
                return new Prepared(result, Kind.MARKDOWN,
                        PreviewHtml.markdown(result.text, darkTheme, editable,
                                allowExternalPreview), editable);
            }
        } catch (Exception ignored) {
            // Fall back to the plain text view below.
        }
        return new Prepared(result, Kind.TEXT, null, editable);
    }

    private Prepared preparePdf(String name, TextLoader.Result result, Uri sourceUri,
                                File sourceFile, boolean editable, int preferredPage) {
        try {
            byte[] data = null;
            if (!result.truncated && result.data != null
                    && result.data.length <= HEX_MAX_BYTES) {
                data = result.data;
            }
            String cacheKey = DocumentSupport.documentKeyForOpen(sourceUri, sourceFile);
            String cacheFingerprint = DocumentSupport.pdfSourceFingerprint(result, sourceFile);
            PdfPreview.Result rendered = PdfPreview.renderHtml(
                    getApplicationContext(), data, sourceUri, sourceFile, darkTheme,
                    preferredPage, cacheKey, name, cacheFingerprint);
            return new Prepared(result, Kind.PDF, rendered.html, editable,
                    rendered.session);
        } catch (Throwable failure) {
            String message = getApplicationContext().getString(R.string.pdf_render_failed);
            String detail = failure.getMessage();
            if ((detail == null || detail.trim().isEmpty())
                    && failure instanceof OutOfMemoryError) {
                detail = "out of memory";
            }
            if (detail != null && !detail.trim().isEmpty()) {
                message += ": " + detail;
            }
            return new Prepared(result, Kind.PDF,
                    PreviewHtml.pdfError(message, darkTheme), editable);
        }
    }

    private Prepared prepareDocx(TextLoader.Result result) throws Exception {
        if (result.data == null || result.truncated) {
            throw new IOException("DOCX is incomplete");
        }
        DocxParser.Result parsed = DocxParser.parse(result.data, darkTheme);
        TextLoader.Result decoded = TextLoader.fromSharedText(parsed.plainText, null);
        return new Prepared(decoded, Kind.DOCX, parsed.html, false);
    }

    private Prepared prepareEpub(TextLoader.Result result) throws Exception {
        if (result.data == null || result.truncated) {
            throw new IOException("EPUB is incomplete");
        }
        AppLog.log("EPUB", "prepare start bytes=" + result.data.length);
        long startedAt = SystemClock.uptimeMillis();
        EpubParser.Result parsed;
        try {
            parsed = EpubParser.parse(
                    getApplicationContext(), result.data, darkTheme);
        } catch (Exception e) {
            AppLog.log("EPUB", "prepare failed ms="
                    + (SystemClock.uptimeMillis() - startedAt) + " error=" + e);
            throw e;
        }
        epubResourceRoots.add(parsed.resourceRoot);
        TextLoader.Result decoded = TextLoader.fromSharedText(parsed.plainText, null);
        AppLog.log("EPUB", "prepare done ms="
                + (SystemClock.uptimeMillis() - startedAt)
                + " htmlLen=" + (parsed.html == null ? -1 : parsed.html.length())
                + " plainLen=" + (parsed.plainText == null ? -1 : parsed.plainText.length())
                + " resourceRoot=" + parsed.resourceRoot);
        return new Prepared(decoded, Kind.EPUB, parsed.html, false, null,
                parsed.resourceRoot);
    }

    private Prepared prepareBinary(String name, TextLoader.Result result, boolean editable) {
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
                        PreviewHtml.image(data, mime, darkTheme), editable);
            }
        }
        boolean truncated = result.truncated || data.length > HEX_MAX_BYTES;
        if (data.length > HEX_MAX_BYTES) {
            data = java.util.Arrays.copyOf(data, HEX_MAX_BYTES);
        }
        TextLoader.Result capped = TextLoader.binaryResult(data, truncated);
        return new Prepared(capped, Kind.HEX, PreviewHtml.hex(data, data.length, darkTheme),
                editable);
    }

    private String describeFailure(Exception failure) {
        String message = failure != null ? failure.getMessage() : null;
        if (failure instanceof SecurityException) {
            return (message != null && !message.trim().isEmpty()
                    ? message : getString(R.string.error_read_failed))
                    + "\n\n" + getString(R.string.error_permission);
        }
        if (message == null || message.trim().isEmpty()) {
            return getString(R.string.error_read_failed);
        }
        if (message.startsWith("Unsupported file location")) {
            return getString(R.string.error_unsupported_location);
        }
        if (message.startsWith("No file was supplied")) {
            return getString(R.string.error_no_file);
        }
        if (message.startsWith("The file could not be opened")
                || message.startsWith("The file could not be read")) {
            return getString(R.string.error_read_failed);
        }
        return message;
    }

    private boolean canKeepRenderedPreview() {
        return previewLoaded && webView != null
                && webView.getVisibility() == View.VISIBLE
                && (isPreviewActive() || isHexEditing());
    }

    private void adoptPdfSession(PdfPreview.Session next) {
        if (pdfSession != null && pdfSession != next) {
            PdfPreview.Session old = pdfSession;
            pdfSession = null;
            if (!isPdfSessionCached(old)) {
                old.close();
                PdfPreview.deleteDirectory(old.pageDir);
            }
        }
        pdfSession = next;
        pageTotalPages = next == null ? 0 : next.getPageCount();
        if (next != null && pageTotalPages > 0) {
            pageCurrentPage = Math.max(1,
                    Math.min(pageTotalPages, next.getPriorityPage() + 1));
        } else {
            pageCurrentPage = 1;
        }
        pageControlDragging = false;
        pdfPriorityPage = pageCurrentPage;
        appliedPdfTextPages.clear();
        pdfProgressCompleteLogged = false;
        pdfTextUiScheduled = false;
        pdfTextRefreshScheduled = false;
        pdfTextSelectionActive = false;
        if (contentArea != null) {
            contentArea.removeCallbacks(pdfSelectionExtractionResume);
            contentArea.removeCallbacks(pdfTextUiRunnable);
            contentArea.removeCallbacks(pdfTextRefreshRunnable);
        }
        if (next != null) {
            next.setTextListener(session -> runOnUiThread(() -> {
                if (destroyed || pdfSession != session || kind != Kind.PDF) return;
                if (!pdfTextUiScheduled) {
                    pdfTextUiScheduled = true;
                    if (contentArea != null) {
                        contentArea.postDelayed(pdfTextUiRunnable, 120L);
                    } else {
                        pdfTextUiRunnable.run();
                    }
                }
            }));
        }
    }

    private void maybeLoadPdfVisibleImages() {
        if (kind != Kind.PDF || webView == null || !isPreviewActive()
                || !previewPageReady) {
            return;
        }
        final ObservableWebView target = webView;
        boolean restoring = pendingWebScroll || pendingWebAnchorScript != null;
        long delay = restoring ? 140L : 40L;
        target.postDelayed(() -> {
            if (destroyed || webView != target || kind != Kind.PDF
                    || !isPreviewActive()) {
                return;
            }
            try {
                target.evaluateJavascript(
                        "window.__appPdfLoadVisibleImages && window.__appPdfLoadVisibleImages()",
                        null);
            } catch (Exception ignored) {
                // Page may already be gone.
            }
        }, delay);
    }

    private void schedulePdfTextRefresh(PdfPreview.Session session) {
        if (destroyed || pdfSession != session) return;
        if (pdfTextRefreshScheduled) return;
        pdfTextRefreshScheduled = true;
        if (contentArea != null) {
            contentArea.postDelayed(pdfTextRefreshRunnable, 280L);
        } else {
            pdfTextRefreshRunnable.run();
        }
    }

    private void maybeApplyPdfTextLayers() {
        if (kind != Kind.PDF || pdfSession == null || webView == null
                || !isPreviewActive() || !previewPageReady
                || pdfTextSelectionActive) {
            return;
        }
        final PdfPreview.Session session = pdfSession;
        List<PdfTextExtractor.PageText> pages = session.getPageTexts();
        if (pages == null || pages.isEmpty() || webView == null) return;
        try {
            final int maxLayers = 6;
            List<JSONObject> layers = new ArrayList<>();
            int total = pages.size();
            int priorityPage = pdfPriorityPage;
            if (priorityPage > 0) {
                int center = priorityPage - 1;
                int start = Math.max(0, center - 3);
                int end = Math.min(total, center + 4);
                collectPdfTextLayers(pages, start, end, maxLayers, layers);
            }
            if (layers.size() < maxLayers) {
                collectPdfTextLayers(pages, 0, total, maxLayers, layers);
            }
            boolean more = hasUnappliedPdfTextPages(pages);
            if (layers.isEmpty()) {
                if (more) scheduleNextPdfTextBatch();
                return;
            }
            JSONArray chunk = new JSONArray();
            for (int i = 0; i < layers.size(); i++) chunk.put(layers.get(i));
            webView.evaluateJavascript(
                    "window.__appSetPdfTextLayers && window.__appSetPdfTextLayers("
                            + chunk.toString() + ")", null);
            if (more) {
                scheduleNextPdfTextBatch();
            } else {
                schedulePdfTextRefresh(session);
            }
        } catch (Exception ignored) {
            // Text layer injection is an enhancement.
        }
    }

    private void collectPdfTextLayers(List<PdfTextExtractor.PageText> pages,
                                      int start, int end, int maxLayers,
                                      List<JSONObject> layers) throws Exception {
        for (int i = start; i < end && layers.size() < maxLayers; i++) {
            PdfTextExtractor.PageText pageText = pages.get(i);
            if (pageText == null) continue;
            int pageNumber = i + 1;
            if (appliedPdfTextPages.contains(pageNumber)) continue;
            appliedPdfTextPages.add(pageNumber);
            String layerHtml = PreviewHtml.pdfTextLayerHtml(pageText);
            if (layerHtml == null || layerHtml.isEmpty()) continue;
            JSONObject item = new JSONObject();
            item.put("page", pageNumber);
            item.put("html", layerHtml);
            layers.add(item);
        }
    }

    private boolean hasUnappliedPdfTextPages(List<PdfTextExtractor.PageText> pages) {
        for (int i = 0; i < pages.size(); i++) {
            if (pages.get(i) != null && !appliedPdfTextPages.contains(i + 1)) {
                return true;
            }
        }
        return false;
    }

    private void scheduleNextPdfTextBatch() {
        if (destroyed || pdfTextUiScheduled) return;
        pdfTextUiScheduled = true;
        if (contentArea != null) {
            contentArea.postDelayed(pdfTextUiRunnable, 35L);
        } else {
            pdfTextUiRunnable.run();
        }
    }

    private void startProcessingProgressPoller() {
        if (contentArea == null) return;
        contentArea.removeCallbacks(processingProgressPoller);
        contentArea.postDelayed(processingProgressPoller, 120L);
    }

    private void showInitialProcessingTasks() {
        List<ProcessingProgressView.Task> tasks = new ArrayList<>(1);
        tasks.add(new ProcessingProgressView.Task(
                getString(R.string.processing_task_read), 0, 1));
        progress.setTasks(tasks);
    }

    private void showCompletedInitialTasks() {
        List<ProcessingProgressView.Task> tasks = new ArrayList<>(1);
        tasks.add(new ProcessingProgressView.Task(
                getString(R.string.processing_task_read), 1, 1));
        progress.setTasks(tasks);
    }

    private void updatePdfProcessingTasks() {
        if (destroyed || loading || kind != Kind.PDF) return;
        PdfPreview.Session session = pdfSession;
        if (session == null || session.isClosed()) return;
        int total = Math.max(0, session.getPageCount());
        int extracted = Math.min(total, session.getExtractedPageCount());
        int applied = Math.min(total, appliedPdfTextPages.size());
        int outline = session.isOutlineReady() ? 1 : 0;
        List<ProcessingProgressView.Task> tasks = new ArrayList<>(7);
        tasks.add(new ProcessingProgressView.Task(
                getString(R.string.processing_task_read), 1, 1));
        tasks.add(new ProcessingProgressView.Task(
                getString(R.string.processing_task_parse),
                session.getParseProgress(), 100));
        tasks.add(new ProcessingProgressView.Task(
                getString(R.string.processing_task_streams),
                session.getStreamProgress(), 100));
        tasks.add(new ProcessingProgressView.Task(
                getString(R.string.processing_task_pages),
                session.getPageTreeProgress(), 100));
        tasks.add(new ProcessingProgressView.Task(
                getString(R.string.processing_task_outline), outline, 1));
        tasks.add(new ProcessingProgressView.Task(
                getString(R.string.processing_task_text), extracted, total));
        tasks.add(new ProcessingProgressView.Task(
                getString(R.string.processing_task_layers), applied, total));
        tasks.add(new ProcessingProgressView.Task(
                getString(R.string.processing_task_cache), session.getCacheProgress(), 100));
        progress.setTasks(tasks);
    }

    private void maybeFinishPdfProgress() {
        if (destroyed || loading || !previewPageReady || kind != Kind.PDF) return;
        final PdfPreview.Session session = pdfSession;
        if (session == null || session.isClosed()) {
            progress.hideIndicator();
            return;
        }
        if (!session.isTextFinished() || !session.isOutlineReady()
                || !session.isCacheFinished()
                || pdfTextUiScheduled || pdfTextSelectionActive) {
            return;
        }
        List<PdfTextExtractor.PageText> pages = session.getPageTexts();
        if (pages == null) return;
        for (int i = 0; i < pages.size(); i++) {
            if (pages.get(i) != null && !appliedPdfTextPages.contains(i + 1)) {
                return;
            }
        }
        if (!pdfProgressCompleteLogged) {
            pdfProgressCompleteLogged = true;
            AppLog.log("PDF", "progress complete pages=" + pages.size()
                    + " textFinished=" + session.isTextFinished());
        }
        progress.hideIndicator();
    }

    private boolean isPdfSessionCached(PdfPreview.Session session) {
        if (session == null) return false;
        for (CachedDocument cached : documentCache.values()) {
            if (cached != null && cached.pdfSession == session) return true;
        }
        return false;
    }

    private void closeCachedPdfSession(PdfPreview.Session session) {
        if (session == null || session == pdfSession || isPdfSessionCached(session)) return;
        PdfPreview.Session old = session;
        old.close();
        PdfPreview.deleteDirectory(old.pageDir);
    }

    private void bind(TextLoader.Result result, SyntaxHighlighter.Language detected,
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
        CachedDocument restoreCache = pendingCachedRestore;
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
            previewCommentsReady = restoreCache.previewCommentsReady;
            previewCommentsScriptReady = restoreCache.previewCommentsScriptReady;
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
            comments.clear();
            if (!result.isBinary() || kind == Kind.PDF || kind == Kind.IMAGE
                    || kind == Kind.COMIC) {
                String commentKey = currentCommentKey();
                if (commentKey != null) {
                    comments.addAll(CommentStore.load(this, commentKey));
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
                if (pendingCachedEditingMode != null) {
                    editing = pendingCachedEditingMode;
                } else {
                    int savedMode = CommentStore.loadDocumentMode(
                            this, currentCommentKey());
                    if (savedMode >= 0) editing = savedMode != 0;
                }
            }
            pendingCachedEditingMode = null;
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
                && pendingCommentId < 0 && pendingRestore == null
                && pendingReloadPosition == null;
        if (kind == Kind.EPUB) {
            AppLog.log("EPUB", "bind key=" + currentCommentKey()
                    + " preserve=" + preserve + " cachedPreview=" + cachedPreview
                    + " restoreStored=" + restoreStoredPosition
                    + " pendingRestore=" + (pendingRestore != null)
                    + " pendingReload=" + (pendingReloadPosition != null)
                    + " pendingComment=" + (pendingCommentId >= 0)
                    + " editing=" + editing + " previewLoaded=" + previewLoaded
                    + " previewPageReady=" + previewPageReady
                    + " web=" + (webView != null)
                    + " resourceRoot=" + epubResourceRoot);
        }
        AppLog.log("COMMENTS", "bind kind=" + kind + " comments=" + comments.size()
                + " pendingId=" + pendingCommentId + " editing=" + editing
                + " previewActive=" + isPreviewActive()
                + " previewReady=" + previewCommentsReady
                + " web=" + (webView != null));
        maybeOpenPendingComment();
        maybeRestorePendingCommentEditor();
        schedulePendingScrollRestore();
        if (restoreStoredPosition) restoreSavedReadingPosition();
        if (headerHidden && !suppressHeaderDuringPositionRestore) {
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

    private void ensureEditorInitialized() {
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
        if (!comments.isEmpty()) {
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

    private ScrollState captureScrollState() {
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

    private static int restoreScrollDuration(int distance) {
        return Math.min(650, Math.max(360, 320 + Math.abs(distance) / 10));
    }

    private void applyRestoreScroll(int mode, int x, int y) {
        if (mode == 1) {
            if (webView != null) webView.scrollTo(x, y);
        } else if (mode == 2) {
            if (editor != null) editor.scrollTo(x, y);
        } else {
            if (horizontalScroll != null) horizontalScroll.scrollTo(x, 0);
            if (verticalScroll != null) verticalScroll.scrollTo(0, y);
        }
    }

    private void animateRestoreScroll(final ScrollState target, int duration) {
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

    private void cancelRestoreScrollAnimation() {
        cancelEpubPageScrollAnimation();
        restoreScrollGeneration++;
        pendingWebScroll = false;
        pendingWebScrollSmooth = false;
        pendingWebAnchorScript = null;
        pendingEpubRestorePosition = null;
        pendingEpubRestoreSmooth = false;
        pendingEpubRestoreLayoutReady = false;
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
        smoothWebRestoreActive = false;
    }

    private void scheduleSmoothRestoreScroll(final ScrollState state, final int attempts,
                                             final int generation) {
        if (state == null || destroyed || generation != restoreScrollGeneration) return;
        final int mode = state.mode;
        final View targetView = mode == 2 ? editor : verticalScroll;
        final Runnable start = () -> {
            if (destroyed || loaded == null || generation != restoreScrollGeneration) return;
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

    private void restoreScrollState(final ScrollState state) {
        restoreScrollState(state, false);
    }

    private void restoreScrollState(final ScrollState state, final boolean smooth) {
        clearDocumentUserScrollState();
        if (state == null) return;
        if (smooth && state.mode != 1) {
            scheduleSmoothRestoreScroll(state, 0, restoreScrollGeneration);
            return;
        }
        if (!smooth && isLargeDocument() && state.mode != 1) {
            applyScrollStateInstant(state);
            return;
        }
        if (state.mode == 1) {
            if (webView == null) return;
            pendingWebScrollX = state.x;
            pendingWebScrollY = state.y;
            pendingWebScroll = true;
            pendingWebScrollSmooth = smooth;
            if (smooth) {
                smoothWebRestoreActive = true;
                final int generation = restoreScrollGeneration;
                Runnable applySmooth = () -> {
                    if (generation != restoreScrollGeneration) return;
                    applyPendingWebScroll();
                };
                webView.post(applySmooth);
                webView.postDelayed(applySmooth, 80L);
                webView.postDelayed(applySmooth, 250L);
                webView.postDelayed(() -> {
                    if (generation != restoreScrollGeneration) return;
                    if (!pendingWebScrollSmooth) return;
                    applyPendingWebScroll();
                    if (previewPageReady) {
                        pendingWebScroll = false;
                        pendingWebScrollSmooth = false;
                    }
                }, 800L);
            } else {
                final int generation = restoreScrollGeneration;
                Runnable apply = () -> {
                    if (generation != restoreScrollGeneration) return;
                    applyPendingWebScroll();
                };
                webView.post(apply);
                webView.postDelayed(apply, 80L);
                webView.postDelayed(apply, 250L);
                webView.postDelayed(() -> {
                    if (generation != restoreScrollGeneration) return;
                    applyPendingWebScroll();
                    pendingWebScroll = false;
                    pendingWebScrollSmooth = false;
                }, 800L);
            }
        } else if (state.mode == 2) {
            final int generation = restoreScrollGeneration;
            Runnable apply = () -> {
                if (generation != restoreScrollGeneration) return;
                if (editorLayout != null && editorLayout.getVisibility() == View.VISIBLE) {
                    editor.scrollTo(state.x, state.y);
                }
            };
            editor.post(apply);
            editor.postDelayed(apply, 120L);
        } else {
            final int generation = restoreScrollGeneration;
            Runnable apply = () -> {
                if (generation != restoreScrollGeneration) return;
                horizontalScroll.scrollTo(state.x, 0);
                verticalScroll.scrollTo(0, state.y);
            };
            verticalScroll.post(apply);
            verticalScroll.postDelayed(apply, 120L);
        }
    }

    private boolean isLargeDocument() {
        return loaded != null && loaded.lines > 1000;
    }

    private void applyWebInstantScrollFlag() {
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
        final int generation = restoreScrollGeneration;
        final int[] attempts = {0};
        final View targetView = mode == 2 ? editor : verticalScroll;
        final Runnable[] task = new Runnable[1];
        task[0] = () -> {
            if (destroyed || loaded == null || generation != restoreScrollGeneration) return;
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

    private void applyReloadTextAnchorInstant(final ReloadPosition position,
                                              final TextView view) {
        if (position == null || position.fallback == null) return;
        final int mode = position.fallback.mode;
        final int generation = restoreScrollGeneration;
        final int[] attempts = {0};
        final Runnable[] task = new Runnable[1];
        task[0] = () -> {
            if (destroyed || loaded == null || generation != restoreScrollGeneration) return;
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
        pendingWebScroll = false;
        pendingWebScrollSmooth = false;
        pendingWebAnchorScript = null;
        suppressHeaderDuringPositionRestore = false;
        if (contentArea != null) contentArea.removeCallbacks(endHeaderRestoreRunnable);
        if (headerHidden) showHeader();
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
                smoothWebRestoreActive = true;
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
        lastScrollY = 0;
        scrollDownAmount = 0;
        scrollUpAmount = 0;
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
        if (!comments.isEmpty()) {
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
        if (!comments.isEmpty()) {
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

    private void renderContent(boolean resetScroll) {
        if (loaded == null) {
            return;
        }
        if (isToolbarAlwaysVisibleKind() && (headerHidden || headerCollapseOffset != 0)) {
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
                webView.setSelectionEditEnabled(canCommentInPreview() && !comments.isEmpty());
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
                previewCommentsReady = false;
                previewCommentsScriptReady = false;
                webDocumentTopFreeSpacePx = 0;
                webView.removeJavascriptInterface("HexEditor");
                if (isHexEditing()) {
                    webView.addJavascriptInterface(new HexEditorBridge(), "HexEditor");
                }
                webView.removeJavascriptInterface("MarkdownTasks");
                if (isPreviewActive() && kind == Kind.MARKDOWN) {
                    webView.addJavascriptInterface(new MarkdownTasksBridge(),
                            "MarkdownTasks");
                }
                webView.removeJavascriptInterface("TodoEditor");
                if (isPreviewActive() && kind == Kind.TODO) {
                    webView.addJavascriptInterface(new TodoEditorBridge(), "TodoEditor");
                }
                webView.removeJavascriptInterface("PreviewLinks");
                webView.removeJavascriptInterface("RelatedImages");
                webView.removeJavascriptInterface("PreviewComments");
                discardRelatedImages();
                if (isPreviewActive() && kind == Kind.MARKDOWN) {
                    configureRelatedImages(webView);
                    webView.addJavascriptInterface(new PreviewLinksBridge(), "PreviewLinks");
                }
                if (isPreviewActive() && (kind == Kind.MARKDOWN || kind == Kind.HTML
                        || kind == Kind.PDF || kind == Kind.IMAGE || kind == Kind.FB2
                        || kind == Kind.EPUB || kind == Kind.DOCX || kind == Kind.RTF
                        || kind == Kind.COMIC)) {
                    webView.addJavascriptInterface(new PreviewCommentsBridge(), "PreviewComments");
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
        if (resetScroll && headerHidden) {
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

    private boolean isPreviewActive() {
        if (editing || previewHtml == null || loaded == null) {
            return false;
        }
        return true;
    }

    private boolean isHexEditing() {
        return editing && loaded != null && loaded.isBinary() && draftBytes != null;
    }

    private boolean showsTextEditor() {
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

    private boolean canToggleMode() {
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

    private void showError(String message) {
        imagePreviewController.close();
        adoptPdfSession(null);
        if (ocrController != null) ocrController.reset();
        pageTotalPages = 0;
        pageCurrentPage = 1;
        clearDocumentWatch();
        pendingReloadPosition = null;
        pendingReloadKind = null;
        pendingWebAnchorScript = null;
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
        comments.clear();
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
        suppressHeaderDuringFontSettings = true;
        if (contentArea != null) {
            contentArea.removeCallbacks(endFontSettingsHeaderSuppression);
            contentArea.postDelayed(endFontSettingsHeaderSuppression, 900L);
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

    private void applyFontSettings() {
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

    private void applyTextReadingMetrics() {
        boolean customLineSpacing = fontSettings.lineSpacingPercent() > 0;
        float multiplier = customLineSpacing
                ? Math.max(1.0f, fontSettings.lineSpacingPercent() / 100f) : 1f;
        boolean customMargin = fontSettings.pageMarginDp() > 0;
        int customHorizontal = customMargin ? dp(fontSettings.pageMarginDp()) : 0;
        int header = headerFullHeight > 0 ? headerFullHeight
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

    private void applyWebFontSettings() {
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
                for (CachedDocument cached : documentCache.values()) {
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

    private void applyWebTextZoom() {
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

    private boolean isDirty() {
        if (loaded != null && loaded.isBinary()) {
            return draftBytes != null && !Arrays.equals(draftBytes, loaded.data);
        }
        return editorInitialized && savedEditorText != null
                && !savedEditorText.contentEquals(editor.getText());
    }

    private void scheduleEditorHighlight() {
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

    private void persistComments() {
        if (loaded == null || (loaded.isBinary() && kind != Kind.COMIC)
                || kind == Kind.IMAGE) return;
        String key = currentCommentKey();
        if (key == null) return;
        CommentStore.syncAnchors(this, key, displayName, comments);
    }

    void updateCommentOverlays() {
        if (whitespaceLayout != null) whitespaceLayout.setComments(comments);
        if (editorLayout != null) editorLayout.setComments(comments);
        if (webView != null) {
            webView.setSelectionEditEnabled(canCommentInPreview() && !comments.isEmpty());
        }
        if (previewCommentsReady) refreshPreviewComments();
    }

    private boolean canCommentInPreview() {
        if (loaded == null || loading || !isPreviewActive()
                || imagePreviewController.isShowing()) {
            return false;
        }
        if (kind == Kind.PDF || kind == Kind.COMIC || kind == Kind.IMAGE) return true;
        return !loaded.isBinary()
                && (kind == Kind.MARKDOWN || kind == Kind.HTML || kind == Kind.FB2
                || kind == Kind.EPUB || kind == Kind.DOCX || kind == Kind.RTF);
    }

    private String loadPreviewCommentsScript() {
        if (previewCommentsScript != null) return previewCommentsScript;
        try (InputStream input = getAssets().open("preview_comments.js")) {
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

    private void putCommentAudioJson(JSONObject item, DocumentComment comment)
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
        item.put("audioVoiceLabel", getString(R.string.comment_audio_voice_note));
        item.put("audioPlayLabel", getString(R.string.comment_audio_play));
        item.put("audioStopLabel", getString(R.string.comment_audio_stop_playback));
    }

    private String buildPreviewCommentsJson() {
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
                item.put("date", CommentStore.formatTimestamp(this,
                        comment.createdAt > 0 ? comment.createdAt : comment.updatedAt));
                item.put("bookmark", getString(R.string.comment_bookmark));
                item.put("editLabel", getString(R.string.edit));
                putCommentAudioJson(item, comment);
                array.put(item);
            } catch (Exception ignored) {
                // Skip malformed comment entry.
            }
        }
        return array.toString();
    }

    private String buildPdfCommentsJson() {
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
                item.put("date", CommentStore.formatTimestamp(this,
                        comment.createdAt > 0 ? comment.createdAt : comment.updatedAt));
                item.put("bookmark", getString(R.string.comment_bookmark));
                item.put("editLabel", getString(R.string.edit));
                putCommentAudioJson(item, comment);
                array.put(item);
            } catch (Exception ignored) {
                // Skip malformed comment entry.
            }
        }
        return array.toString();
    }

    private void refreshPreviewComments() {
        if (webView == null || !previewCommentsReady || !isPreviewActive()
                || imagePreviewController.isShowing()) {
            return;
        }
        if (kind == Kind.PDF) {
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
            AppLog.log("COMMENTS", "refreshPreview kind=PDF pendingOpen=" + logId
                    + " ready=" + previewCommentsReady
                    + " comments=" + comments.size()
                    + " jsonLen=" + quoted.length());
            webView.evaluateJavascript(call.toString(), value -> {
                AppLog.log("COMMENTS", "refreshPreview result kind=PDF value=" + value);
                if (logId >= 0) AppLog.log("COMMENTS", "jsOpen id=" + logId
                        + " result=" + value + " source=refreshPdf");
            });
            return;
        }
        if (kind == Kind.COMIC) {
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
            AppLog.log("COMMENTS", "refreshPreview kind=COMIC pendingOpen=" + logId
                    + " ready=" + previewCommentsReady
                    + " comments=" + comments.size()
                    + " jsonLen=" + quoted.length());
            webView.evaluateJavascript(call.toString(), value -> {
                AppLog.log("COMMENTS", "refreshPreview result kind=COMIC value=" + value);
                if (logId >= 0) AppLog.log("COMMENTS", "jsOpen id=" + logId
                        + " result=" + value + " source=refreshComic");
            });
            return;
        }
        if (kind == Kind.IMAGE) {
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
            AppLog.log("COMMENTS", "refreshPreview kind=IMAGE pendingOpen=" + logId
                    + " ready=" + previewCommentsReady
                    + " comments=" + comments.size()
                    + " jsonLen=" + quoted.length());
            webView.evaluateJavascript(call.toString(), value -> {
                AppLog.log("COMMENTS", "refreshPreview result kind=IMAGE value=" + value);
                if (logId >= 0) AppLog.log("COMMENTS", "jsOpen id=" + logId
                        + " result=" + value + " source=refreshImage");
            });
            return;
        }
        if (kind != Kind.MARKDOWN && kind != Kind.HTML && kind != Kind.FB2
                && kind != Kind.EPUB && kind != Kind.DOCX && kind != Kind.RTF) return;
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
        AppLog.log("COMMENTS", "refreshPreview kind=" + kind
                + " pendingOpen=" + logId
                + " scriptReady=" + previewCommentsScriptReady
                + " comments=" + comments.size()
                + " jsonLen=" + json.length());
        final ObservableWebView previewTarget = webView;
        if (!previewCommentsScriptReady) {
            String script = loadPreviewCommentsScript();
            if (script == null || script.isEmpty()) return;
            previewCommentsScriptReady = true;
            previewTarget.evaluateJavascript(script + "\n;(function(){" + applyCall + "})()",
                    value -> {
                        AppLog.log("COMMENTS", "refreshPreview result kind=" + kind
                                + " value=" + value + " source=refreshScript");
                        if (logId >= 0) AppLog.log("COMMENTS", "jsOpen id=" + logId
                                + " result=" + value + " source=refreshScript");
                        if (kind == Kind.EPUB) {
                            onEpubRestoreLayoutReady(previewTarget);
                            if (pendingEpubRestorePosition == null) {
                                previewTarget.postDelayed(ViewerActivity.this
                                        ::refreshEpubPageControlFromView, 80L);
                            }
                        }
                    });
        } else {
            previewTarget.evaluateJavascript(applyCall.toString(), value -> {
                AppLog.log("COMMENTS", "refreshPreview result kind=" + kind
                        + " value=" + value + " source=refresh");
                if (logId >= 0) AppLog.log("COMMENTS", "jsOpen id=" + logId
                        + " result=" + value + " source=refresh");
                if (kind == Kind.EPUB) {
                    onEpubRestoreLayoutReady(previewTarget);
                    if (pendingEpubRestorePosition == null) {
                        previewTarget.postDelayed(ViewerActivity.this
                                ::refreshEpubPageControlFromView, 80L);
                    }
                }
            });
        }
    }

    private void notifyAudioPlaybackState(long commentId, boolean playing) {
        if (webView == null) return;
        webView.evaluateJavascript(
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
        String currentKey = currentCommentKey();
        boolean keyMatch = documentKey != null && documentKey.equals(currentKey);
        AppLog.log("COMMENTS", "jumpToStored id=" + commentId
                + " docKey=" + documentKey + " currentKey=" + currentKey
                + " keyMatch=" + keyMatch + " loaded=" + (loaded != null)
                + " comments=" + comments.size());
        if (loaded == null || !keyMatch) return false;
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
                + " kind=" + kind + " editing=" + showsTextEditor()
                + " previewActive=" + isPreviewActive()
                + " previewReady=" + previewCommentsReady);
        scrollToComment(target);
        return true;
    }

    private void scrollToComment(DocumentComment comment) {
        if (comment == null) {
            AppLog.log("COMMENTS", "scrollTo skipped target=null");
            return;
        }
        clearDocumentUserScrollState();
        boolean preview = isPreviewActive();
        boolean editorMode = showsTextEditor();
        AppLog.log("COMMENTS", "scrollTo id=" + comment.id
                + " start=" + comment.start + " end=" + comment.end
                + " kind=" + kind + " preview=" + preview
                + " editing=" + editorMode
                + " previewReady=" + previewCommentsReady
                + " web=" + (webView != null)
                + " pendingBefore=" + pendingCommentId);
        if ((kind == Kind.MARKDOWN || kind == Kind.HTML || kind == Kind.PDF
                || kind == Kind.IMAGE || kind == Kind.FB2 || kind == Kind.EPUB
                || kind == Kind.DOCX || kind == Kind.RTF || kind == Kind.COMIC)
                && preview) {
            if (previewCommentsReady && webView != null) {
                String script = "window.__appOpenComment && window.__appOpenComment("
                        + comment.id + ")";
                webView.evaluateJavascript(script, value ->
                        AppLog.log("COMMENTS", "jsOpen id=" + comment.id
                                + " result=" + value + " source=scrollTo"));
            } else {
                pendingCommentId = comment.id;
                AppLog.log("COMMENTS", "scrollTo deferred id=" + comment.id
                        + " reason=previewReady:" + previewCommentsReady
                        + " web:" + (webView != null));
            }
            return;
        }
        if (loaded == null || loaded.isBinary()) {
            AppLog.log("COMMENTS", "scrollTo skipped id=" + comment.id
                    + " reason=loadedNullOrBinary loadedNull=" + (loaded == null)
                    + " binary=" + (loaded != null && loaded.isBinary()));
            return;
        }
        if (editorMode) {
            searchController.scrollEditorToMatch(Math.max(0, comment.start));
        } else {
            searchController.scrollTextViewToMatch(Math.max(0, comment.start));
        }
        showCommentDetails(comment);
    }

    private void maybeOpenPendingComment() {
        if (pendingCommentId < 0 || loaded == null) return;
        AppLog.log("COMMENTS", "maybeOpenPending id=" + pendingCommentId
                + " kind=" + kind + " preview=" + isPreviewActive()
                + " previewReady=" + previewCommentsReady
                + " editing=" + showsTextEditor());
        if ((kind == Kind.MARKDOWN || kind == Kind.HTML || kind == Kind.PDF
                || kind == Kind.IMAGE || kind == Kind.FB2 || kind == Kind.EPUB
                || kind == Kind.DOCX || kind == Kind.RTF || kind == Kind.COMIC)
                && isPreviewActive()) {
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
        if (!loaded.isBinary()) {
            DocumentComment target = findCommentById(pendingCommentId);
            long pending = pendingCommentId;
            pendingCommentId = -1;
            AppLog.log("COMMENTS", "maybeOpenPending text target found="
                    + (target != null) + " active="
                    + (target != null && target.active) + " id=" + pending);
            if (target != null && target.active) {
                if (showsTextEditor()) searchController.scrollEditorToMatch(target.start);
                else searchController.scrollTextViewToMatch(target.start);
                showCommentDetails(target);
            }
        } else {
            AppLog.log("COMMENTS", "maybeOpenPending skipped binary id=" + pendingCommentId);
        }
    }

    public final class PreviewCommentsBridge {
        @JavascriptInterface
        public void setSmoothScrolling(boolean active) {
            runOnUiThread(() -> {
                if (!destroyed) smoothWebRestoreActive = active;
            });
        }

        @JavascriptInterface
        public void setPdfPage(String pageText) {
            runOnUiThread(() -> {
                if (destroyed || !isPageControlKind()) return;
                try {
                    int page = Integer.parseInt(pageText);
                    if (page <= 0) return;
                    if (kind == Kind.PDF) {
                        AppLog.log("PDF", "visible page=" + page);
                        pdfPriorityPage = page;
                        PdfPreview.Session session = pdfSession;
                        if (session != null) session.setPriorityPage(page - 1);
                    } else {
                        AppLog.log("COMIC", "visible page=" + page);
                    }
                    if (!pageControlDragging) {
                        if (pageTotalPages > 0) page = Math.min(page, pageTotalPages);
                        pageCurrentPage = page;
                        updatePageControl();
                        if (kind == Kind.COMIC) {
                            ocrController.enqueuePage(page);
                        }
                    }
                } catch (Exception ignored) {
                    // Ignore malformed page notifications.
                }
            });
        }

        @JavascriptInterface
        public void setPdfSelecting(String active) {
            runOnUiThread(() -> {
                if (destroyed || kind != Kind.PDF) return;
                boolean selecting = "1".equals(active) || "true".equalsIgnoreCase(active);
                AppLog.log("PDF", "selecting=" + selecting);
                pdfTextSelectionActive = selecting;
                PdfPreview.Session session = pdfSession;
                if (session != null) session.setTextExtractionPaused(selecting);
                if (contentArea != null) {
                    contentArea.removeCallbacks(pdfSelectionExtractionResume);
                    if (selecting) {
                        contentArea.postDelayed(pdfSelectionExtractionResume, 60000L);
                    }
                }
                if (!selecting && !pdfTextUiScheduled) {
                    pdfTextUiScheduled = true;
                    if (contentArea != null) {
                        contentArea.post(pdfTextUiRunnable);
                    } else {
                        pdfTextUiRunnable.run();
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
            cancelPendingToolbarTapToggle();
            runOnUiThread(() -> {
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
            cancelPendingToolbarTapToggle();
            runOnUiThread(() -> {
                if (destroyed) return;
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
                    audioPlayer.toggle(path, () -> notifyAudioPlaybackState(
                            audioId, audioPlayer.isPlaying(path)));
                } catch (Exception ignored) {
                    // Invalid audio id from the page.
                }
            });
        }

        @JavascriptInterface
        public void stopAudio() {
            cancelPendingToolbarTapToggle();
            runOnUiThread(() -> audioPlayer.stop());
        }

        @JavascriptInterface
        public void deleteComment(String idText) {
            cancelPendingToolbarTapToggle();
            runOnUiThread(() -> {
                if (destroyed) return;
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
            cancelPendingToolbarTapToggle();
            runOnUiThread(() -> {
                if (loaded == null || kind != Kind.IMAGE || !isPreviewActive()
                        || loading || imagePreviewController.isShowing()) {
                    return;
                }
                if (webView != null && webView.shouldSuppressBackgroundClick()) return;
                try {
                    float x = Float.parseFloat(xText);
                    float y = Float.parseFloat(yText);
                    x = Math.max(0f, Math.min(1f, x));
                    y = Math.max(0f, Math.min(1f, y));
                    if (ocrController.blockFootnote(PaddleOcrController.Target.IMAGE, 1)) return;
                    String quote = getString(R.string.image);
                    showCommentEditorDialog(-1, -1, -1, quote, 0, null, 1, x, y);
                } catch (Exception ignored) {
                    // Invalid image annotation coordinates.
                }
            });
        }

        @JavascriptInterface
        public void addPdf(String pageText, String xText, String yText) {
            cancelPendingToolbarTapToggle();
            runOnUiThread(() -> {
                if (loaded == null || kind != Kind.PDF || !isPreviewActive() || loading) return;
                if (webView != null && webView.shouldSuppressBackgroundClick()) return;
                try {
                    int page = Integer.parseInt(pageText);
                    float x = Float.parseFloat(xText);
                    float y = Float.parseFloat(yText);
                    if (page <= 0) return;
                    x = Math.max(0f, Math.min(1f, x));
                    y = Math.max(0f, Math.min(1f, y));
                    String quote = getString(R.string.pdf_page_alt, page);
                    showCommentEditorDialog(-1, -1, -1, quote, 0, null, page, x, y);
                } catch (Exception ignored) {
                    // Invalid PDF annotation coordinates.
                }
            });
        }

        @JavascriptInterface
        public void addComic(String pageText, String xText, String yText) {
            cancelPendingToolbarTapToggle();
            runOnUiThread(() -> {
                if (loaded == null || kind != Kind.COMIC || !isPreviewActive() || loading) {
                    return;
                }
                if (webView != null && webView.shouldSuppressBackgroundClick()) return;
                try {
                    int page = Integer.parseInt(pageText);
                    float x = Float.parseFloat(xText);
                    float y = Float.parseFloat(yText);
                    if (page <= 0) return;
                    x = Math.max(0f, Math.min(1f, x));
                    y = Math.max(0f, Math.min(1f, y));
                    if (ocrController.blockFootnote(PaddleOcrController.Target.COMIC, page)) return;
                    String quote = getString(R.string.pdf_page_alt, page);
                    showCommentEditorDialog(-1, -1, -1, quote, 0, null, page, x, y);
                } catch (Exception ignored) {
                    // Invalid comic annotation coordinates.
                }
            });
        }

    }

    private int findCommentIndexForPreviewSelection(String quote, int occurrence) {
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

    private int findCommentIndexForPdfSelection(String quote, int occurrence, int page) {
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

    private void clearPreviewSelectionAfterComment() {
        if (webView == null) return;
        AppLog.log("COMMENTS", "clearPreviewSelection");
        try {
            webView.evaluateJavascript(
                    "(function(){try{var s=window.getSelection?window.getSelection():null;"
                            + "if(s&&s.removeAllRanges)s.removeAllRanges();}catch(e){}"
                            + "return true;})()", null);
        } catch (Exception ignored) {
            // The page may already be gone.
        }
    }

    private void requestPreviewEditComment(final ObservableWebView view, final ActionMode mode) {
        if (!canCommentInPreview() || view == null) {
            if (mode != null) mode.finish();
            return;
        }
        AppLog.log("COMMENTS", "selection edit request kind=" + kind
                + " comments=" + comments.size());
        view.evaluateJavascript(
                "(function(){return window.__appCaptureSelection ? "
                        + "window.__appCaptureSelection() : '';})()",
                value -> {
                    String decoded = DocumentSupport.decodeEvaluateString(value);
                    if (mode != null) mode.finish();
                    if (destroyed || decoded == null || decoded.isEmpty()) return;
                    try {
                        JSONObject selection = new JSONObject(decoded);
                        String quote = selection.optString("quote", "").trim();
                        int occurrence = selection.optInt("occurrence", 0);
                        int page = selection.optInt("page", 0);
                        boolean pageAnchored = kind == Kind.PDF
                                || ((kind == Kind.COMIC || kind == Kind.IMAGE)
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

    private void requestPreviewComment(final ObservableWebView view, final ActionMode mode) {
        if (!canCommentInPreview() || view == null) {
            if (mode != null) mode.finish();
            return;
        }
        AppLog.log("COMMENTS", "selection add request kind=" + kind
                + " previewReady=" + previewCommentsReady
                + " scriptReady=" + previewCommentsScriptReady
                + " comments=" + comments.size()
                + " web=" + (webView != null));
        view.evaluateJavascript(
                "(function(){return window.__appCaptureSelection ? "
                        + "window.__appCaptureSelection() : '';})()",
                value -> {
                    String decoded = DocumentSupport.decodeEvaluateString(value);
                    if (mode != null) mode.finish();
                    AppLog.log("COMMENTS", "selection captured kind=" + kind
                            + " decodedLen=" + (decoded == null ? -1 : decoded.length())
                            + " raw=" + (decoded == null ? "null"
                            : CommentDialogSupport.quoteForLog(decoded)));
                    if (destroyed || decoded == null || decoded.isEmpty()) return;
                    try {
                        JSONObject selection = new JSONObject(decoded);
                        String quote = selection.optString("quote", "").trim();
                        int occurrence = selection.optInt("occurrence", 0);
                        double selectionRatio = selection.optDouble("ratio", -1d);
                        String domAnchorBefore = selection.optString("anchorBefore", "");
                        String domAnchorAfter = selection.optString("anchorAfter", "");
                        if (quote.isEmpty()) return;
                        boolean pageAnchored = kind == Kind.PDF
                                || ((kind == Kind.COMIC || kind == Kind.IMAGE)
                                && selection.optBoolean("ocr", false));
                        if (pageAnchored) {
                            int page = selection.optInt("page",
                                    kind == Kind.IMAGE ? 1 : 0);
                            if (page <= 0) return;
                            float x = (float) Math.max(0.0, Math.min(1.0,
                                    selection.optDouble("x", 0.0)));
                            float y = (float) Math.max(0.0, Math.min(1.0,
                                    selection.optDouble("y", 0.0)));
                            DocumentComment created = createCommentWithoutDialog(-1, -1,
                                    quote, occurrence, page, x, y);
                            AppLog.log("COMMENTS", "selection add pageAnchored kind=" + kind
                                    + " page=" + page + " x=" + x + " y=" + y
                                    + " created=" + (created == null ? "null"
                                    : created.id));
                            clearPreviewSelectionAfterComment();
                            return;
                        }
                        int start = -1;
                        int end = -1;
                        String source = previewText != null
                                ? previewText : (loaded != null ? loaded.text : null);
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
                            CommentStore.updateCommentAnchorContext(this, created,
                                    domAnchorBefore, domAnchorAfter, domRatio);
                            AppLog.log("COMMENTS", "selection anchors updated id="
                                    + created.id + " ratio=" + domRatio
                                    + " beforeLen=" + domAnchorBefore.length()
                                    + " afterLen=" + domAnchorAfter.length());
                        }
                        AppLog.log("COMMENTS", "selection add text kind=" + kind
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

    private void reconcileComments(String text) {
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

    private static int countOccurrencesBefore(String text, String quote, int position) {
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

    private static int commonPrefixLength(String left, String right) {
        int max = Math.min(left.length(), right.length());
        int i = 0;
        while (i < max && left.charAt(i) == right.charAt(i)) i++;
        return i;
    }

    private static int commonSuffixLength(String left, String right) {
        int max = Math.min(left.length(), right.length());
        int i = 0;
        while (i < max && left.charAt(left.length() - 1 - i)
                == right.charAt(right.length() - 1 - i)) i++;
        return i;
    }

    private int findBestCommentOccurrence(String text, DocumentComment comment) {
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

    private String commentAnchorSourceText() {
        if (editorInitialized && editor != null && editor.getText() != null) {
            return editor.getText().toString();
        }
        if (previewText != null && !previewText.isEmpty()) return previewText;
        if (contentView != null && contentView.getText() != null) {
            return contentView.getText().toString();
        }
        if (loaded != null && !loaded.isBinary() && loaded.text != null) return loaded.text;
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
        CommentStore.updateCommentAnchorContext(this, comment, before, after, ratio);
    }

    private void applyCommentEdit(int changeStart, int removed, int added, String newText) {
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
                // Edit is after this comment.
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

    private ActionMode.Callback createCommentActionModeCallback(final TextView sourceView) {
        return new ActionMode.Callback() {
            @Override
            public boolean onCreateActionMode(ActionMode mode, Menu menu) {
                Util.ensureActionAfterFirst(menu, R.id.action_add_comment,
                        getString(R.string.menu_footnote));
                return true;
            }

            @Override
            public boolean onPrepareActionMode(ActionMode mode, Menu menu) {
                MenuItem add = Util.ensureActionAfterFirst(menu,
                        R.id.action_add_comment, getString(R.string.menu_footnote));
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

    private int findCommentIndexForSelection(TextView sourceView) {
        if (sourceView == null || loaded == null || loaded.isBinary()) return -1;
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

    private boolean canAddCommentFrom(TextView sourceView) {
        if (sourceView == null || loaded == null || loaded.isBinary() || loading) return false;
        if (currentCommentKey() == null) return false;
        int start = sourceView.getSelectionStart();
        int end = sourceView.getSelectionEnd();
        return start >= 0 && end > start && end <= sourceView.length();
    }

    private void addCommentFromSelection(TextView sourceView) {
        if (sourceView == null || loaded == null || loaded.isBinary()) return;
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

    private TextView createCommentDialogButton(int textRes, int textColor) {
        TextView button = new TextView(this);
        button.setText(textRes);
        button.setTextColor(textColor);
        button.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 15f);
        button.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        button.setGravity(android.view.Gravity.CENTER);
        button.setPadding(dp(12), dp(12), dp(12), dp(12));
        android.util.TypedValue ripple = new android.util.TypedValue();
        if (getTheme().resolveAttribute(
                android.R.attr.selectableItemBackgroundBorderless, ripple, true)
                && ripple.resourceId != 0) {
            button.setBackgroundResource(ripple.resourceId);
        }
        button.setClickable(true);
        return button;
    }

    private void maybeRestorePendingCommentEditor() {
        PendingCommentEditor state = pendingCommentEditorRestore;
        if (state == null || loaded == null || loading) return;
        if (state.editIndex >= 0 && state.editIndex >= comments.size()) {
            pendingCommentEditorRestore = null;
            return;
        }
        showCommentEditorDialog(state.editIndex, state.start, state.end,
                state.quote, state.occurrence, state.existing,
                state.anchorPage, state.anchorX, state.anchorY);
    }

    private DocumentComment createCommentWithoutDialog(final int start, final int end,
                                                       final String quote,
                                                       final int occurrence,
                                                       final int anchorPage,
                                                       final float anchorX,
                                                       final float anchorY) {
        if (loaded == null || quote == null || quote.trim().isEmpty()) return null;
        String key = currentCommentKey();
        if (key == null) return null;
        AppLog.log("COMMENTS", "create begin kind=" + kind + " key=" + key
                + " start=" + start + " end=" + end
                + " occurrence=" + occurrence + " anchorPage=" + anchorPage
                + " anchorX=" + anchorX + " anchorY=" + anchorY
                + " quoteLen=" + quote.length()
                + " quote=\"" + CommentDialogSupport.quoteForLog(quote) + "\""
                + " beforeComments=" + comments.size()
                + " previewReady=" + previewCommentsReady
                + " scriptReady=" + previewCommentsScriptReady);
        DocumentComment created = CommentStore.addComment(this, key,
                displayName, start, end, quote, "", occurrence,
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

    private void showCommentEditorDialog(final int editIndex, final int start, final int end,
                                         final String quote, final int occurrence,
                                         final String existing, final int anchorPage,
                                         final float anchorX, final float anchorY) {
        new CommentEditorDialog(this).show(editIndex, start, end, quote, occurrence,
                existing, anchorPage, anchorX, anchorY);
    }

    private void openCommentEditorForComment(final DocumentComment comment) {
        cancelPendingToolbarTapToggle();
        if (comment == null) return;
        int index = comments.indexOf(comment);
        if (index < 0) return;
        showCommentEditorDialog(index, comment.start, comment.end,
                comment.quote, comment.occurrence, comment.comment,
                comment.anchorPage, comment.anchorX, comment.anchorY);
    }

    private void showCommentDetails(final DocumentComment comment) {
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
                ? getString(R.string.comment_bookmark) : body);

        StringBuilder timeText = new StringBuilder();
        if (comment.createdAt > 0) {
            timeText.append(getString(R.string.comment_created,
                    CommentStore.formatTimestamp(this, comment.createdAt)));
        }
        if (comment.updatedAt > comment.createdAt) {
            if (timeText.length() > 0) timeText.append('\n');
            timeText.append(getString(R.string.comment_updated,
                    CommentStore.formatTimestamp(this, comment.updatedAt)));
        }

        StringBuilder historyText = new StringBuilder();
        java.util.List<CommentHistory> history = CommentStore.loadHistory(this, comment.id);
        if (!history.isEmpty()) {
            historyText.append(getString(R.string.comment_history_label)).append(":\n");
            for (CommentHistory item : history) {
                historyText.append("\u2022 ")
                        .append(CommentStore.formatTimestamp(this, item.changedAt))
                        .append(" \u2014 ")
                        .append(CommentStore.historyActionLabel(this, item.action));
                if ("edited".equals(item.action) && item.oldText != null
                        && item.newText != null) {
                    String oldValue = item.oldText.isEmpty()
                            ? getString(R.string.comment_bookmark) : item.oldText;
                    String newValue = item.newText.isEmpty()
                            ? getString(R.string.comment_bookmark) : item.newText;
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

        LinearLayout details = new LinearLayout(this);
        details.setOrientation(LinearLayout.VERTICAL);
        details.setPadding(dp(20), dp(8), dp(20), 0);

        LinearLayout contentColumn = new LinearLayout(this);
        contentColumn.setOrientation(LinearLayout.VERTICAL);

        TextView messageView = new TextView(this);
        messageView.setText(contentText.toString().trim());
        messageView.setTextColor(color(R.color.text_primary));
        messageView.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 15f);
        contentColumn.addView(messageView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        final AlertDialog[] dialogRef = new AlertDialog[1];
        {
            LinearLayout timeRow = new LinearLayout(this);
            timeRow.setOrientation(LinearLayout.HORIZONTAL);
            timeRow.setGravity(android.view.Gravity.CENTER_VERTICAL);
            TextView timeView = new TextView(this);
            timeView.setText(timeText);
            timeView.setTextColor(color(R.color.text_secondary));
            timeView.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 12f);
            timeRow.addView(timeView, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            ImageButton editButton = new ImageButton(this);
            editButton.setImageResource(R.drawable.ic_edit);
            editButton.setContentDescription(getString(R.string.edit_comment));
            editButton.setColorFilter(color(R.color.accent));
            android.util.TypedValue ripple = new android.util.TypedValue();
            if (getTheme().resolveAttribute(
                    android.R.attr.selectableItemBackgroundBorderless, ripple, true)
                    && ripple.resourceId != 0) {
                editButton.setBackgroundResource(ripple.resourceId);
            }
            editButton.setPadding(dp(8), dp(8), dp(8), dp(8));
            editButton.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
            editButton.setClickable(true);
            editButton.setOnClickListener(v -> {
                if (dialogRef[0] != null) dialogRef[0].dismiss();
                showCommentEditorDialog(index, comment.start, comment.end,
                        comment.quote, comment.occurrence, comment.comment,
                        comment.anchorPage, comment.anchorX, comment.anchorY);
            });
            timeRow.addView(editButton, new LinearLayout.LayoutParams(
                    dp(36), dp(36)));
            LinearLayout.LayoutParams timeParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            timeParams.topMargin = dp(10);
            contentColumn.addView(timeRow, timeParams);
        }

        if (historyText.length() > 0) {
            TextView historyView = new TextView(this);
            historyView.setText(historyText.toString().trim());
            historyView.setTextColor(color(R.color.text_secondary));
            historyView.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 12f);
            LinearLayout.LayoutParams historyParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            historyParams.topMargin = dp(10);
            contentColumn.addView(historyView, historyParams);
        }

        ScrollView scroll = new ScrollView(this);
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
        final String stopText = getString(R.string.comment_audio_stop_playback);
        for (final CommentAudio audio : playable) {
            final String playText = getString(R.string.comment_audio_voice_note) + " · "
                    + CommentStore.formatAudioDuration(audio.duration) + " · "
                    + getString(R.string.comment_audio_play);
            final TextView audioButton = createCommentDialogButton(
                    R.string.comment_audio_play, color(R.color.accent));
            Runnable updater = () -> audioButton.setText(
                    audioPlayer.isPlaying(audio.path) ? stopText : playText);
            updaters.add(updater);
            audioButton.setOnClickListener(v -> {
                audioPlayer.toggle(audio.path, refreshButtons);
                refreshButtons.run();
            });
            LinearLayout.LayoutParams audioParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            audioParams.topMargin = dp(4);
            details.addView(audioButton, audioParams);
        }
        refreshButtons.run();

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.comment_label)
                .setView(details)
                .setPositiveButton(android.R.string.ok, null)
                .setNegativeButton(R.string.delete_comment, (d, which) ->
                        deleteCommentAt(index))
                .create();
        dialogRef[0] = dialog;
        dialog.setOnDismissListener(d -> {
            for (CommentAudio audio : playable) {
                if (audioPlayer.isCurrent(audio.path)) {
                    audioPlayer.stop();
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
                    if (audio != null && audioPlayer.isCurrent(audio.path)) {
                        audioPlayer.stop();
                        break;
                    }
                }
            }
            CommentStore.deleteComment(this, removed.id);
        }
        updateCommentOverlays();
    }

    private boolean canEdit(TextLoader.Result result) {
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

    private void updateEditorControls() {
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
            webView.setSelectionEditEnabled(canCommentInPreview() && !comments.isEmpty());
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

    private boolean refreshDraftPreview() {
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
        pendingWebAnchorScript = null;
        boolean large = isLargeDocument();
        if (!large) smoothWebRestoreActive = true;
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

    private void refreshEpubPageControlFromView() {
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

    private void updateEpubPageFromScroll(ObservableWebView view, int scrollY) {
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

    private boolean isPageControlKind() {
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

    private void updatePageControl() {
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
            visibleHeader = Math.max(0, overlayHeight - headerCollapseOffset);
        } else if (headerView != null) {
            int height = headerView.getHeight();
            if (height <= 0) height = measureHeaderFullHeight();
            visibleHeader = Math.max(0, height - headerCollapseOffset);
        }
        pageSlider.setProgressVerticalTopInset(visibleHeader);
    }

    private void updatePageControlForHeader() {
        if (pageControl == null || destroyed) return;
        updatePageSliderVerticalInset();
        if (!isPageControlEligible()) {
            pageControl.setVisibility(View.GONE);
            return;
        }
        if (headerFullHeight <= 0 && headerView != null) {
            headerFullHeight = measureHeaderFullHeight();
        }
        int full = headerFullHeight > 0 ? headerFullHeight : dp(56);
        float progress = Math.max(0f, Math.min(1f,
                headerCollapseOffset / (float) Math.max(1, full)));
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
        pendingWebAnchorScript = null;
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
        if (headerFullHeight <= 0) headerFullHeight = measureHeaderFullHeight();
        int visibleHeaderPx = Math.max(0, headerFullHeight - headerCollapseOffset);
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

    private void installEditorFling() {
        final int touchSlop = ViewConfiguration.get(this).getScaledTouchSlop();
        final int minFling = ViewConfiguration.get(this).getScaledMinimumFlingVelocity();
        final int maxFling = ViewConfiguration.get(this).getScaledMaximumFlingVelocity();
        editor.setOnTouchListener((v, event) -> {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                cancelEditorFling();
                if (editorVelocityTracker != null) editorVelocityTracker.recycle();
                editorVelocityTracker = VelocityTracker.obtain();
                editorVelocityTracker.addMovement(event);
                editorActivePointerId = event.getPointerId(0);
                editorDownY = event.getY();
                editorDragStarted = false;
                return false;
            }
            if (action == MotionEvent.ACTION_MOVE) {
                if (editorVelocityTracker != null) {
                    editorVelocityTracker.addMovement(event);
                    int index = event.findPointerIndex(editorActivePointerId);
                    if (index >= 0
                            && Math.abs(event.getY(index) - editorDownY) > touchSlop) {
                        editorDragStarted = true;
                    }
                }
                return false;
            }
            if (action == MotionEvent.ACTION_UP) {
                if (editorVelocityTracker != null) {
                    editorVelocityTracker.addMovement(event);
                    if (editorDragStarted) {
                        editorVelocityTracker.computeCurrentVelocity(1000, maxFling);
                        float velocityY = editorVelocityTracker.getYVelocity(
                                editorActivePointerId);
                        if (Math.abs(velocityY) >= minFling) {
                            startEditorFling(velocityY);
                        }
                    }
                    editorVelocityTracker.recycle();
                    editorVelocityTracker = null;
                }
                editorActivePointerId = MotionEvent.INVALID_POINTER_ID;
                editorDragStarted = false;
                if (markdownToolbarController.isShown()) {
                    v.post(markdownToolbarController::syncHeadingFromCursor);
                }
                return false;
            }
            if (action == MotionEvent.ACTION_CANCEL) {
                if (editorVelocityTracker != null) {
                    editorVelocityTracker.recycle();
                    editorVelocityTracker = null;
                }
                editorActivePointerId = MotionEvent.INVALID_POINTER_ID;
                editorDragStarted = false;
            }
            return false;
        });
    }

    private final Runnable editorFlingRunnable = new Runnable() {
        @Override
        public void run() {
            if (!editorFlingActive || editorFlingScroller == null || editor == null) return;
            if (!editorFlingScroller.computeScrollOffset()) {
                editorFlingActive = false;
                return;
            }
            int x = editorFlingScroller.getCurrX();
            int y = editorFlingScroller.getCurrY();
            if (editor.getScrollX() != x || editor.getScrollY() != y) {
                editor.scrollTo(x, y);
                if (editorLayout != null) editorLayout.invalidate();
            }
            editor.postOnAnimation(this);
        }
    };

    private void startEditorFling(float velocityY) {
        if (editor == null) return;
        Layout layout = editor.getLayout();
        if (layout == null) return;
        int padding = editor.getTotalPaddingTop() + editor.getTotalPaddingBottom();
        int maxY = Math.max(0, layout.getHeight() - (editor.getHeight() - padding));
        if (maxY <= 0 || editor.getLayout() == null) return;
        if (editorFlingScroller == null) {
            editorFlingScroller = new OverScroller(this);
        } else {
            editorFlingScroller.abortAnimation();
        }
        int startY = Math.max(0, Math.min(maxY, editor.getScrollY()));
        editorFlingScroller.fling(editor.getScrollX(), startY, 0,
                -Math.round(velocityY), 0, 0, 0, maxY);
        editorFlingActive = true;
        editor.removeCallbacks(editorFlingRunnable);
        editor.postOnAnimation(editorFlingRunnable);
    }

    private void cancelEditorFling() {
        if (!editorFlingActive && editorFlingScroller == null) return;
        editorFlingActive = false;
        if (editorFlingScroller != null) editorFlingScroller.abortAnimation();
        if (editor != null) editor.removeCallbacks(editorFlingRunnable);
    }

    private static final class ToggleScrollAnchor {
        final String webAnchorJson;
        final String editorAnchorJson;
        final float ratio;

        ToggleScrollAnchor(String webAnchorJson, String editorAnchorJson, float ratio) {
            this.webAnchorJson = webAnchorJson;
            this.editorAnchorJson = editorAnchorJson;
            this.ratio = clampRatio(ratio);
        }
    }

    private interface ToggleAnchorCallback {
        void onAnchor(ToggleScrollAnchor anchor);
    }

    private void toggleEditor() {
        AppLog.log("VIEW", "toggleEditor start editing=" + editing
                + " kind=" + kind + " loaded=" + (loaded != null)
                + " saving=" + saving + " pending=" + modeTogglePending
                + " webVisible=" + (webView != null
                && webView.getVisibility() == View.VISIBLE));
        if (loaded == null || saving || modeTogglePending) return;
        imagePreviewController.close();
        if (!canToggleMode()) {
            AppLog.log("VIEW", "toggleEditor cannot toggle mode");
            return;
        }
        if (!editing && !loadedEditable) {
            PillNotifications.makeText(this, R.string.edit_unavailable, PillNotifications.LENGTH_LONG).show();
            return;
        }
        if (!editing) ensureEditorInitialized();
        if (editing && !refreshDraftPreview()) {
            AppLog.log("VIEW", "toggleEditor refreshDraftPreview failed");
            return;
        }
        if (webView != null && webView.getVisibility() == View.VISIBLE
                && (isPreviewActive() || isHexEditing())) {
            AppLog.log("VIEW", "toggleEditor source=web preview=" + isPreviewActive()
                    + " hex=" + isHexEditing() + " scrollY=" + webView.getScrollY()
                    + " viewport=" + webView.getHeight());
            captureWebToggleAnchor(this::performToggleEditor);
            return;
        }
        String editorAnchor = buildEditorAnchorJson();
        float ratio = captureCurrentScrollRatio();
        AppLog.log("VIEW", "toggleEditor source=editor editorScrollY="
                + (editor != null ? editor.getScrollY() : -1)
                + " editorViewport=" + (editor != null ? editor.getHeight() : -1)
                + " editorAnchor=" + (editorAnchor == null ? "null"
                : truncateForLog(editorAnchor, 700)) + " ratio=" + ratio);
        performToggleEditor(new ToggleScrollAnchor(null, editorAnchor, ratio));
    }

    private float captureCurrentScrollRatio() {
        if (editorLayout != null && editorLayout.getVisibility() == View.VISIBLE
                && showsTextEditor() && editor != null && editor.getLayout() != null) {
            int max = Math.max(0, editor.getLayout().getHeight()
                    + editor.getTotalPaddingTop() + editor.getTotalPaddingBottom()
                    - editor.getHeight());
            return max > 0 ? clampRatio(editor.getScrollY() / (float) max) : 0f;
        }
        if (verticalScroll != null && verticalScroll.getChildCount() > 0) {
            View child = verticalScroll.getChildAt(0);
            int max = Math.max(0, child.getHeight() - verticalScroll.getHeight());
            return max > 0 ? clampRatio(verticalScroll.getScrollY() / (float) max) : 0f;
        }
        return 0f;
    }

    private static float clampRatio(float value) {
        if (Float.isNaN(value)) return 0f;
        return Math.max(0f, Math.min(1f, value));
    }

    private float estimateWebScrollRatio() {
        if (webView == null) return 0f;
        try {
            int contentHeight = webView.getContentHeight();
            if (contentHeight <= 0) return 0f;
            float scale = webView.getScale();
            int contentPx = Math.round(contentHeight * Math.max(0.01f, scale));
            int max = Math.max(0, contentPx - webView.getHeight());
            if (max <= 0) return 0f;
            return clampRatio(webView.getScrollY() / (float) max);
        } catch (Exception ignored) {
            return 0f;
        }
    }

    private void rememberPreviewViewport(String anchorJson) {
        if (anchorJson == null) return;
        try {
            JSONObject saved = new JSONObject(anchorJson);
            double viewport = saved.optDouble("viewportHeight", 0);
            if (viewport > 0) lastPreviewCssViewportHeight = (float) viewport;
        } catch (Exception ignored) {
            // Keep the previous viewport value.
        }
    }

    private float previewCssScale() {
        if (lastPreviewCssViewportHeight > 0f && webView != null
                && webView.getHeight() > 0) {
            return webView.getHeight() / lastPreviewCssViewportHeight;
        }
        return Math.max(0.01f, getResources().getDisplayMetrics().density);
    }

    private static float parseAnchorRatio(String anchorJson, float fallback) {
        if (anchorJson == null) return fallback;
        try {
            JSONObject saved = new JSONObject(anchorJson);
            double ratio = saved.optDouble("ratio", Double.NaN);
            if (Double.isNaN(ratio)) return fallback;
            return clampRatio((float) ratio);
        } catch (Exception ignored) {
            return fallback;
        }
    }

    private static String truncateForLog(String value, int max) {
        if (value == null) return "null";
        return value.length() <= max ? value : value.substring(0, max) + "…";
    }

    private void captureWebToggleAnchor(final ToggleAnchorCallback callback) {
        if (webView == null) {
            AppLog.log("VIEW", "webAnchor no webView");
            callback.onAnchor(new ToggleScrollAnchor(null, null,
                    captureCurrentScrollRatio()));
            return;
        }
        modeTogglePending = true;
        final int token = ++modeToggleToken;
        final boolean[] handled = {false};
        final Runnable fallback = () -> {
            if (handled[0] || !modeTogglePending || token != modeToggleToken) return;
            handled[0] = true;
            modeTogglePending = false;
            float ratio = estimateWebScrollRatio();
            AppLog.log("VIEW", "webAnchor timeout fallback ratio=" + ratio);
            callback.onAnchor(new ToggleScrollAnchor(null, null, ratio));
        };
        webView.postDelayed(fallback, 600L);
        try {
            AppLog.log("VIEW", "webAnchor capture request");
            webView.evaluateJavascript(ReloadAnchorScripts.CAPTURE, value -> {
                if (handled[0] || !modeTogglePending || token != modeToggleToken) {
                    AppLog.log("VIEW", "webAnchor callback ignored");
                    return;
                }
                handled[0] = true;
                modeTogglePending = false;
                String anchorJson = DocumentSupport.decodeEvaluateString(value);
                rememberPreviewViewport(anchorJson);
                float ratio = parseAnchorRatio(anchorJson, estimateWebScrollRatio());
                AppLog.log("VIEW", "webAnchor captured ratio=" + ratio
                        + " json=" + truncateForLog(anchorJson, 900));
                callback.onAnchor(new ToggleScrollAnchor(anchorJson, null, ratio));
            });
        } catch (Exception e) {
            AppLog.log("VIEW", "webAnchor capture error=" + e);
            fallback.run();
        }
    }

    private static String cleanAnchorText(String line) {
        if (line == null) return "";
        String cleaned = line.trim();
        while (cleaned.startsWith(">")) cleaned = cleaned.substring(1).trim();
        cleaned = cleaned.replaceFirst("^#{1,6}\\s*", "");
        cleaned = cleaned.replaceFirst("^(?:[-*+]|\\d+\\.)\\s+", "");
        cleaned = cleaned.replaceFirst("^\\[[ xX]\\]\\s*", "");
        cleaned = cleaned.replaceAll("\\$\\$[^$]*\\$\\$", " ");
        cleaned = cleaned.replaceAll("\\$[^$]*\\$", " ");
        cleaned = cleaned.replaceAll("\\\\\\(.*?\\\\\\)", " ");
        cleaned = cleaned.replaceAll("\\\\\\[.*?\\\\\\]", " ");
        cleaned = cleaned.replaceAll("!\\[([^\\]]*)\\]\\([^)]*\\)", "$1");
        cleaned = cleaned.replaceAll("\\[([^\\]]+)\\]\\([^)]*\\)", "$1");
        cleaned = cleaned.replaceAll("`([^`]*)`", "$1");
        cleaned = cleaned.replaceAll("(\\*\\*|__)(.*?)\\1", "$2");
        cleaned = cleaned.replaceAll("(\\*|_)(.*?)\\1", "$2");
        cleaned = cleaned.replaceAll("~~(.*?)~~", "$1");
        cleaned = cleaned.replaceAll("<[^>]+>", "");
        cleaned = cleaned.replace("&nbsp;", " ");
        return cleaned.replaceAll("\\s+", " ").trim();
    }

    private String buildEditorAnchorJson() {
        if (editor == null || !showsTextEditor() || editor.getLayout() == null) return null;
        try {
            Layout layout = editor.getLayout();
            CharSequence content = editor.getText();
            if (layout == null || content == null) return null;
            int scrollY = editor.getScrollY();
            int paddingTop = editor.getTotalPaddingTop();
            int paddingBottom = editor.getTotalPaddingBottom();
            int height = editor.getHeight();
            int layoutHeight = Math.max(0, layout.getHeight());
            int max = Math.max(0, layoutHeight + paddingTop + paddingBottom - height);
            int firstLine = layout.getLineForVertical(Math.max(0,
                    Math.min(Math.max(0, layoutHeight - 1), scrollY - paddingTop)));
            JSONArray anchors = new JSONArray();
            int lineCount = layout.getLineCount();
            for (int line = firstLine; line < lineCount && anchors.length() < 8; line++) {
                int start = layout.getLineStart(line);
                int end = layout.getLineEnd(line);
                if (end <= start) continue;
                String raw = content.subSequence(start, end).toString();
                String cleaned = cleanAnchorText(raw);
                if (cleaned.length() < 2) continue;
                int top = paddingTop + layout.getLineTop(line) - scrollY;
                if (anchors.length() > 0 && top > height + 120) break;
                JSONObject item = new JSONObject();
                String trimmedRaw = raw.trim();
                String kind = trimmedRaw.matches("^#{1,6}\\s+.*") ? "heading" : "block";
                item.put("kind", kind);
                item.put("index", -1);
                item.put("id", "");
                item.put("text", cleaned);
                item.put("alt", "");
                float scale = previewCssScale();
                item.put("top", top / Math.max(0.01f, scale));
                anchors.put(item);
            }
            if (anchors.length() == 0) return null;
            JSONObject saved = new JSONObject();
            float scale = previewCssScale();
            saved.put("scrollX", 0);
            saved.put("scrollY", scrollY / Math.max(0.01f, scale));
            saved.put("ratio", captureCurrentScrollRatio());
            saved.put("docHeight", (layoutHeight + paddingTop + paddingBottom)
                    / Math.max(0.01f, scale));
            saved.put("viewportHeight", height / Math.max(0.01f, scale));
            saved.put("anchors", anchors);
            String result = saved.toString();
            AppLog.log("VIEW", "editorAnchor built count=" + anchors.length()
                    + " scrollY=" + scrollY + " layoutHeight=" + layoutHeight
                    + " viewport=" + height + " json=" + truncateForLog(result, 900));
            return result;
        } catch (Exception e) {
            AppLog.log("VIEW", "editorAnchor error=" + e);
            return null;
        }
    }

    private static String normalizeAnchorForMatch(String text) {
        if (text == null) return "";
        StringBuilder builder = new StringBuilder(text.length());
        boolean lastSpace = true;
        for (int i = 0; i < text.length(); i++) {
            char c = Character.toLowerCase(text.charAt(i));
            if (Character.isLetterOrDigit(c)) {
                builder.append(c);
                lastSpace = false;
            } else if (!lastSpace) {
                builder.append(' ');
                lastSpace = true;
            }
        }
        int length = builder.length();
        while (length > 0 && builder.charAt(length - 1) == ' ') length--;
        builder.setLength(length);
        return builder.toString();
    }

    private static int findAnchorOffsetInSource(String source, String anchorText) {
        if (source == null || source.isEmpty() || anchorText == null) return -1;
        String needle = normalizeAnchorForMatch(anchorText);
        if (needle.isEmpty()) return -1;
        StringBuilder normalized = new StringBuilder(source.length());
        java.util.ArrayList<Integer> offsets = new java.util.ArrayList<>();
        boolean lastSpace = true;
        int length = source.length();
        for (int i = 0; i < length; i++) {
            char c = source.charAt(i);
            if (c == '\\' && i + 1 < length) {
                char next = source.charAt(i + 1);
                if ("\\`*_{}[]()#+-.!~|<>".indexOf(next) >= 0) {
                    i++;
                    c = next;
                }
            }
            if (c == '$') {
                if (i + 1 < length && source.charAt(i + 1) == '$') {
                    int close = source.indexOf("$$", i + 2);
                    if (close > i) {
                        i = close + 1;
                        continue;
                    }
                }
                int close = source.indexOf('$', i + 1);
                if (close > i) {
                    i = close;
                    continue;
                }
            }
            if (c == '\\' && i + 1 < length
                    && (source.charAt(i + 1) == '(' || source.charAt(i + 1) == '[')) {
                String closeToken = source.charAt(i + 1) == '(' ? "\\)" : "\\]";
                int close = source.indexOf(closeToken, i + 2);
                if (close > i) {
                    i = close + 1;
                    continue;
                }
            }
            if (c == '<' && i + 1 < length) {
                char next = source.charAt(i + 1);
                if (Character.isLetter(next) || next == '/' || next == '!') {
                    int close = source.indexOf('>', i + 1);
                    if (close > i) {
                        i = close;
                        continue;
                    }
                }
            }
            if (c == ']' && i + 1 < length && source.charAt(i + 1) == '(') {
                int depth = 1;
                int j = i + 2;
                while (j < length && depth > 0) {
                    char ch = source.charAt(j);
                    if (ch == '(') depth++;
                    else if (ch == ')') depth--;
                    j++;
                }
                i = j - 1;
                continue;
            }
            if (c == '!' && i + 1 < length && source.charAt(i + 1) == '[') {
                continue;
            }
            char lower = Character.toLowerCase(c);
            if (Character.isLetterOrDigit(lower)) {
                normalized.append(lower);
                offsets.add(i);
                lastSpace = false;
            } else if ("*_~`#[]!>|".indexOf(c) < 0 && !lastSpace) {
                normalized.append(' ');
                offsets.add(i);
                lastSpace = true;
            }
        }
        String haystack = normalized.toString();
        int index = haystack.indexOf(needle);
        if (index < 0 && needle.length() > 90) {
            String shorter = needle.substring(0, 90);
            int cut = shorter.lastIndexOf(' ');
            if (cut > 20) shorter = shorter.substring(0, cut);
            index = haystack.indexOf(shorter);
        }
        if (index < 0) return -1;
        return offsets.get(index);
    }

    private int resolveEditorAnchorFromWebJson(String anchorJson, Layout layout) {
        if (anchorJson == null || layout == null || editor == null) return -1;
        CharSequence content = editor.getText();
        if (content == null) return -1;
        String source = content.toString();
        int paddingTop = editor.getTotalPaddingTop();
        int max = Math.max(0, layout.getHeight() + paddingTop
                + editor.getTotalPaddingBottom() - editor.getHeight());
        try {
            JSONObject saved = new JSONObject(anchorJson);
            JSONArray anchors = saved.optJSONArray("anchors");
            if (anchors == null) {
                AppLog.log("VIEW", "anchorToEditor no anchors json");
                return -1;
            }
            double viewportCss = saved.optDouble("viewportHeight", 0);
            if (viewportCss > 0) lastPreviewCssViewportHeight = (float) viewportCss;
            float cssScale = viewportCss > 0
                    ? editor.getHeight() / (float) viewportCss
                    : getResources().getDisplayMetrics().density;
            if (cssScale <= 0.01f) cssScale = getResources().getDisplayMetrics().density;
            for (int i = 0; i < anchors.length(); i++) {
                JSONObject anchor = anchors.optJSONObject(i);
                if (anchor == null) continue;
                String text = anchor.optString("text", "");
                if (text == null || text.trim().isEmpty()) continue;
                int offset = findAnchorOffsetInSource(source, text);
                int topCss = anchor.optInt("top", 0);
                int top = Math.round(topCss * cssScale);
                if (offset < 0) {
                    AppLog.log("VIEW", "anchorToEditor try index=" + i
                            + " kind=" + anchor.optString("kind", "")
                            + " top=" + topCss + " topPx=" + top
                            + " text=" + truncateForLog(text, 80)
                            + " offset=-1");
                    continue;
                }
                offset = Math.max(0, Math.min(source.length(), offset));
                int line = layout.getLineForOffset(offset);
                int target = paddingTop + layout.getLineTop(line) - top;
                int clamped = Math.max(0, Math.min(max, target));
                AppLog.log("VIEW", "anchorToEditor match index=" + i
                        + " kind=" + anchor.optString("kind", "")
                        + " top=" + topCss + " topPx=" + top
                        + " scale=" + cssScale
                        + " text=" + truncateForLog(text, 80)
                        + " offset=" + offset + " line=" + line
                        + " lineTop=" + layout.getLineTop(line)
                        + " target=" + clamped);
                return clamped;
            }
            AppLog.log("VIEW", "anchorToEditor no matching anchor in editor");
        } catch (Exception e) {
            AppLog.log("VIEW", "anchorToEditor error=" + e);
            return -1;
        }
        return -1;
    }

    private void performToggleEditor(ToggleScrollAnchor anchor) {
        if (loaded == null || saving) return;
        AppLog.log("VIEW", "performToggle anchorWebLen="
                + (anchor.webAnchorJson == null ? 0 : anchor.webAnchorJson.length())
                + " anchorEditorLen="
                + (anchor.editorAnchorJson == null ? 0 : anchor.editorAnchorJson.length())
                + " ratio=" + anchor.ratio + " editingBefore=" + editing);
        cancelEditorFling();
        cancelRestoreScrollAnimation();
        pendingToggleWebRatio = -1f;
        pendingToggleWebAnchorJson = null;
        pendingToggleWebGeneration = -1;
        pendingToggleWebApplied = false;
        final int generation = ++toggleScrollGeneration;
        editing = !editing;
        saveCurrentDocumentMode();
        fontSettings.loadForCurrentMode();
        applyFontSettings();
        previewLoaded = false;
        if (!editing) {
            ((android.view.inputmethod.InputMethodManager)
                    getSystemService(Context.INPUT_METHOD_SERVICE))
                    .hideSoftInputFromWindow(editor.getWindowToken(), 0);
        }
        resetHeader();
        renderContent(true);
        AppLog.log("VIEW", "performToggle afterRender editing=" + editing
                + " showsTextEditor=" + showsTextEditor()
                + " previewActive=" + isPreviewActive()
                + " hexEditing=" + isHexEditing()
                + " webVisible=" + (webView != null
                && webView.getVisibility() == View.VISIBLE));
        if (showsTextEditor()) {
            applyToggleAnchorToEditor(anchor, generation);
        } else if (webView != null && webView.getVisibility() == View.VISIBLE) {
            pendingToggleWebRatio = clampRatio(anchor.ratio);
            pendingToggleWebAnchorJson = anchor.editorAnchorJson;
            pendingToggleWebGeneration = generation;
            pendingToggleWebApplied = false;
            pendingToggleGestureBaseline = SystemClock.uptimeMillis();
            waitAndApplyWebToggle(anchor.ratio, anchor.editorAnchorJson, generation, 0);
        } else {
            applyPlainScrollRatio(anchor.ratio, generation, 0);
        }
        searchController.refreshIfVisible();
    }

    private void applyToggleAnchorToEditor(final ToggleScrollAnchor anchor,
                                           final int generation) {
        if (editor == null) return;
        final int[] attempts = {0};
        final Runnable[] apply = new Runnable[1];
        apply[0] = () -> {
            if (destroyed || generation != toggleScrollGeneration || !showsTextEditor()) {
                return;
            }
            Layout layout = editor.getLayout();
            if (layout == null || editor.getHeight() <= 0 || layout.getHeight() <= 0) {
                if (attempts[0]++ < 30) editor.postDelayed(apply[0], 30L);
                return;
            }
            int target = -1;
            if (anchor.webAnchorJson != null) {
                target = resolveEditorAnchorFromWebJson(anchor.webAnchorJson, layout);
            }
            int max = Math.max(0, layout.getHeight()
                    + editor.getTotalPaddingTop() + editor.getTotalPaddingBottom()
                    - editor.getHeight());
            if (target < 0) {
                target = Math.round(max * clampRatio(anchor.ratio));
                AppLog.log("VIEW", "editorScroll using ratio fallback target=" + target
                        + " max=" + max + " ratio=" + anchor.ratio);
            }
            int finalTarget = Math.max(0, Math.min(max, target));
            int before = editor.getScrollY();
            editor.scrollTo(0, finalTarget);
            AppLog.log("VIEW", "editorScroll before=" + before + " after="
                    + editor.getScrollY() + " target=" + finalTarget
                    + " max=" + max + " layoutHeight=" + layout.getHeight()
                    + " viewport=" + editor.getHeight());
        };
        Layout layout = editor.getLayout();
        if (generation == toggleScrollGeneration && showsTextEditor()
                && layout != null && editor.getHeight() > 0 && layout.getHeight() > 0) {
            apply[0].run();
        } else {
            editor.post(apply[0]);
        }
    }

    private void waitAndApplyWebToggle(final float ratio, final String anchorJson,
                                       final int generation, final int attempts) {
        if (destroyed || generation != toggleScrollGeneration || webView == null) {
            return;
        }
        if (!(isPreviewActive() || isHexEditing())) return;
        if (!previewPageReady) {
            if (attempts == 0) {
                AppLog.log("VIEW", "webToggle waiting pageReady ratio=" + ratio
                        + " anchorLen=" + (anchorJson == null ? 0 : anchorJson.length()));
            }
            if (attempts < 80) {
                webView.postDelayed(() -> waitAndApplyWebToggle(ratio, anchorJson,
                        generation, attempts + 1), 50L);
            } else {
                AppLog.log("VIEW", "webToggle pageReady timeout attempts=" + attempts);
            }
            return;
        }
        if (pendingToggleWebGeneration == generation && pendingToggleWebApplied) {
            AppLog.log("VIEW", "webToggle already applied generation=" + generation);
            return;
        }
        if (pendingToggleWebGeneration == generation) {
            pendingToggleWebApplied = true;
        }
        AppLog.log("VIEW", "webToggle applying attempts=" + attempts
                + " ratio=" + ratio + " anchorLen="
                + (anchorJson == null ? 0 : anchorJson.length()));
        applyToggleAnchorToWeb(anchorJson, ratio);
    }

    private void applyToggleAnchorToWeb(String anchorJson, float ratio) {
        if (webView == null) return;
        if (anchorJson != null && !anchorJson.isEmpty()) {
            try {
                AppLog.log("VIEW", "webAnchor apply json="
                        + truncateForLog(anchorJson, 900) + " scrollYBefore="
                        + webView.getScrollY());
                webView.evaluateJavascript(ReloadAnchorScripts.apply(anchorJson), value -> {
                    AppLog.log("VIEW", "webAnchor apply result=" + value
                            + " scrollYAfter=" + (webView != null
                            ? webView.getScrollY() : -1));
                    if (destroyed) return;
                    if ("false".equals(value) && webView != null
                            && (isPreviewActive() || isHexEditing())) {
                        AppLog.log("VIEW", "webAnchor apply failed -> ratio fallback="
                                + ratio);
                        applyWebScrollRatioScript(ratio);
                    }
                });
                return;
            } catch (Exception e) {
                AppLog.log("VIEW", "webAnchor apply error=" + e);
            }
        }
        AppLog.log("VIEW", "webScroll applying ratio=" + ratio);
        applyWebScrollRatioScript(ratio);
    }

    private void scheduleToggleWebRealign(final String anchorJson, final float ratio,
                                          final int generation, final long gestureBaseline,
                                          final long delayMs) {
        if (webView == null) return;
        webView.postDelayed(() -> {
            if (destroyed || generation != toggleScrollGeneration || webView == null) return;
            if (!(isPreviewActive() || isHexEditing())) return;
            if (lastUserGestureTime > gestureBaseline) return;
            AppLog.log("VIEW", "webAnchor realign delay=" + delayMs
                    + " scrollY=" + webView.getScrollY());
            applyToggleAnchorToWeb(anchorJson, ratio);
        }, delayMs);
    }

    private void applyWebScrollRatioScript(float ratio) {
        if (webView == null) return;
        String value = String.format(Locale.US, "%.6f", clampRatio(ratio));
        String script = "(function(){var d=document.documentElement,b=document.body;"
                + "var h=Math.max(d?d.scrollHeight:0,b?b.scrollHeight:0);"
                + "var v=window.innerHeight||(d?d.clientHeight:0)||0;"
                + "var m=Math.max(0,h-v);var y=Math.round(m*" + value + ");"
                + "var s=window.__appRestoreScrollState;"
                + "if(s){s.active=false;if(s.raf)cancelAnimationFrame(s.raf);}"
                + "window.__appRestoreScrollState=null;"
                + "window.scrollTo(0,y);if(d)d.scrollTop=y;if(b)b.scrollTop=y;"
                + "return y;})()";
        try {
            webView.evaluateJavascript(script, callbackValue ->
                    AppLog.log("VIEW", "webScroll ratio=" + ratio
                            + " result=" + callbackValue + " scrollY="
                            + (webView != null ? webView.getScrollY() : -1)));
        } catch (Exception e) {
            AppLog.log("VIEW", "webScroll error=" + e);
        }
    }

    private void applyPlainScrollRatio(final float ratio, final int generation,
                                       final int attempts) {
        if (destroyed || generation != toggleScrollGeneration || verticalScroll == null) return;
        View child = verticalScroll.getChildCount() > 0
                ? verticalScroll.getChildAt(0) : contentView;
        if (child == null || child.getHeight() <= verticalScroll.getHeight()) {
            if (attempts < 30) {
                verticalScroll.postDelayed(
                        () -> applyPlainScrollRatio(ratio, generation, attempts + 1), 30L);
            }
            return;
        }
        int max = Math.max(0, child.getHeight() - verticalScroll.getHeight());
        verticalScroll.scrollTo(0, Math.round(max * clampRatio(ratio)));
    }

    public final class PreviewLinksBridge {
        @JavascriptInterface
        public void openLink(String href) {
            cancelPendingToolbarTapToggle();
            runOnUiThread(() -> openMarkdownLink(href));
        }

        @JavascriptInterface
        public void open(String href) {
            cancelPendingToolbarTapToggle();
            runOnUiThread(() -> openMarkdownLink(href));
        }

        @JavascriptInterface
        public void openImage(String src, String title) {
            cancelPendingToolbarTapToggle();
            runOnUiThread(() -> imagePreviewController.openMarkdownImage(src, title));
        }
    }

    public final class MarkdownTasksBridge {
        @JavascriptInterface
        public void toggle(int line, boolean checked) {
            cancelPendingToolbarTapToggle();
            runOnUiThread(() -> toggleMarkdownTask(line, checked));
        }
    }

    public final class TodoEditorBridge {
        @JavascriptInterface
        public double headerHeightCss() {
            return headerVisibleCssHeight;
        }

        @JavascriptInterface
        public void update(String text) {
            cancelPendingToolbarTapToggle();
            runOnUiThread(() -> updateTodoText(text));
        }

        @JavascriptInterface
        public void page(boolean open) {
            cancelPendingToolbarTapToggle();
            runOnUiThread(() -> todoDocumentController.setSubpageOpen(open));
        }

        @JavascriptInterface
        public void composer(boolean open) {
            runOnUiThread(() -> todoDocumentController.setComposerOpen(open));
        }

        @JavascriptInterface
        public void log(String message) {
            if (message != null) AppLog.log("TODO", message);
        }

        @JavascriptInterface
        public void cardMenu(int line, boolean completed, String dueDate) {
            cancelPendingToolbarTapToggle();
            runOnUiThread(() -> todoDocumentController.showCardMenu(line, completed, dueDate));
        }

        @JavascriptInterface
        public void pickDate(String key, String current) {
            cancelPendingToolbarTapToggle();
            runOnUiThread(() -> todoDocumentController.showDatePicker(key, current));
        }

        @JavascriptInterface
        public void focusInput() {
            cancelPendingToolbarTapToggle();
            AppLog.log("TODO", "composer focusInput bridge");
            runOnUiThread(todoDocumentController::focusInput);
        }

        @JavascriptInterface
        public void hideInput() {
            AppLog.log("TODO", "composer hideInput bridge");
            runOnUiThread(() -> {
                if (destroyed || webView == null) return;
                todoDocumentController.hideKeyboard();
            });
        }
    }

    private boolean canWriteDocument(Uri target) {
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

    private void updateTodoText(String text) {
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
        // the TextWatcher still records this replacement in the undo history.
        // Keep the history state consistent even if it was disabled earlier.
        if (!historyEnabled) {
            clearHistory();
            historyEnabled = true;
        }
        settingEditor = true;
        editor.setText(text);
        settingEditor = false;
        if (!comments.isEmpty()) {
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

    private void notifyTodoInteractionFinished() {
        if (webView != null) {
            webView.evaluateJavascript(
                    "window.todoSaveFinished && window.todoSaveFinished()", null);
        }
    }

    private void toggleMarkdownTask(int line, boolean checked) {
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

    private void openMarkdownLink(String href) {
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

    private static File resolveRelativeLinkFile(File baseDir, String relativePath) {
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

    private boolean isAllowedLinkTarget(File file) {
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

    private void runBackNavigation(final Runnable navigation) {
        screenTransition.runBack(navigation);
    }

    private void cancelScreenTransition() {
        if (screenTransition != null) screenTransition.cancel();
    }

    private boolean isTransitionAnimating() {
        return screenTransition != null && screenTransition.isAnimating();
    }

    private void openLinkedLocalDocument(final File file, final File root) {
        if (saving || loading || isTransitionAnimating()) return;
        Runnable navigate = () -> {
            if (saving || loading || isTransitionAnimating()) return;
            runForwardNavigation(() -> {
                String targetKey = documentKeyForFile(file);
                saveReadingPosition();
                cacheCurrentDocumentIfClean();
                saveCurrentDocumentMode();
                if (loaded != null) {
                    history.add(captureHistoryEntry());
                }
                detachActiveWebViewForSwitch();
                CachedDocument cached = targetKey == null ? null : documentCache.get(targetKey);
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

    private static String documentKeyForFile(File file) {
        if (file == null) return null;
        try {
            return "file:" + file.getCanonicalPath();
        } catch (Exception ignored) {
            return "file:" + file.getAbsolutePath();
        }
    }

    private static String historyEntryKey(HistoryEntry entry) {
        if (entry == null) return null;
        if (entry.uri != null) return "uri:" + entry.uri.toString();
        return documentKeyForFile(entry.openedLocalFile);
    }

    private void saveCurrentDocumentMode() {
        if (loaded == null || !loadedEditable || loaded.isBinary()) return;
        String key = currentCommentKey();
        if (key == null || key.startsWith("shared:")) return;
        CommentStore.saveDocumentMode(this, key, editing);
    }

    private void cacheCurrentDocumentIfClean() {
        if (loaded == null || loading || isDirty()) return;
        String key = currentCommentKey();
        if (key == null || key.startsWith("shared:")) return;
        CachedDocument cached = new CachedDocument();
        cached.result = loaded;
        cached.language = language;
        cached.highlighted = highlightedText;
        cached.kind = kind;
        cached.html = previewHtml;
        cached.editable = loadedEditable;
        cached.editing = editing;
        cached.pdfSession = pdfSession;
        cached.resourceRoot = epubResourceRoot;
        cached.comicPageCount = kind == Kind.COMIC ? pageTotalPages : 0;
        cached.comicPage = kind == Kind.COMIC ? pageCurrentPage : 1;
        cached.contentHash = currentDocumentHash;
        cached.comicPageFiles = kind == Kind.COMIC
                ? new ArrayList<>(comicPageFiles) : null;
        boolean usesWebView = isPreviewActive() || isHexEditing();
        if (usesWebView && webView != null && previewLoaded && previewPageReady) {
            cached.webView = webView;
            cached.previewLoaded = true;
            cached.previewPageReady = true;
            cached.previewCommentsReady = previewCommentsReady;
            cached.previewCommentsScriptReady = previewCommentsScriptReady;
            cached.webTopFreeSpacePx = webDocumentTopFreeSpacePx;
            cached.relatedImages = relatedImages;
        }
        CachedDocument old = documentCache.put(key, cached);
        disposeCachedDocument(old, webView, pdfSession, relatedImages);
        trimDocumentCache(key);
    }

    private void disposeCachedDocument(CachedDocument cached, ObservableWebView activeView,
                                       PdfPreview.Session activeSession,
                                       RelatedImages activeRelated) {
        if (cached == null) return;
        if (cached.pdfSession != null && cached.pdfSession != activeSession
                && cached.pdfSession != pdfSession) {
            closeCachedPdfSession(cached.pdfSession);
        }
        if (cached.relatedImages != null && cached.relatedImages != activeRelated
                && cached.relatedImages != relatedImages) {
            cached.relatedImages.disable();
        }
        if (cached.webView != null && cached.webView != activeView && cached.webView != webView) {
            ObservableWebView view = cached.webView;
            cached.webView = null;
            view.stopLoading();
            if (view.getParent() instanceof ViewGroup) {
                ((ViewGroup) view.getParent()).removeView(view);
            }
            view.destroy();
        }
    }

    private void trimDocumentCache(String currentKey) {
        while (documentCache.size() > MAX_CACHED_DOCUMENTS) {
            String removeKey = null;
            for (String key : new ArrayList<>(documentCache.keySet())) {
                if (!key.equals(currentKey)) {
                    removeKey = key;
                    break;
                }
            }
            if (removeKey == null) break;
            CachedDocument removed = documentCache.remove(removeKey);
            disposeCachedDocument(removed, webView, pdfSession, relatedImages);
        }
    }

    private boolean isWebViewCached(ObservableWebView view) {
        if (view == null) return false;
        for (CachedDocument cached : documentCache.values()) {
            if (cached != null && cached.webView == view) return true;
        }
        return false;
    }

    private boolean isRelatedImagesCached(RelatedImages bridge) {
        if (bridge == null) return false;
        for (CachedDocument cached : documentCache.values()) {
            if (cached != null && cached.relatedImages == bridge) return true;
        }
        return false;
    }

    private void discardRelatedImages() {
        if (relatedImages == null) return;
        if (!isRelatedImagesCached(relatedImages)) {
            relatedImages.disable();
        }
        relatedImages = null;
    }

    private void detachActiveWebViewForSwitch() {
        cancelRestoreScrollAnimation();
        pendingWebScroll = false;
        pendingWebScrollSmooth = false;
        pendingWebAnchorScript = null;
        discardRelatedImages();
        if (webView == null) return;
        ObservableWebView old = webView;
        webView = null;
        previewLoaded = false;
        previewPageReady = false;
        previewCommentsReady = false;
        previewCommentsScriptReady = false;
        if (old.getParent() instanceof ViewGroup) {
            ((ViewGroup) old.getParent()).removeView(old);
        }
        if (!isWebViewCached(old)) {
            old.stopLoading();
            old.destroy();
        }
    }

    private boolean restoreCachedDocument(HistoryEntry historyEntry,
                                          File localFile, File root) {
        String key = historyEntry != null ? historyEntryKey(historyEntry)
                : documentKeyForFile(localFile);
        CachedDocument cached = key == null ? null : documentCache.get(key);
        if (cached == null || cached.result == null) return false;
        loadToken++;
        loading = false;
        clearDocumentWatch();
        imagePreviewController.close();
        if (searchController.isVisible()) searchController.close();
        todoDocumentController.clearPageFlags();
        if (historyEntry != null) {
            pendingRestore = historyEntry;
            uri = historyEntry.uri;
            openedLocalFile = historyEntry.openedLocalFile;
            resolvedDocumentFile = historyEntry.resolvedDocumentFile;
            displayName = historyEntry.displayName;
            relatedDirHint = historyEntry.relatedDirHint;
        } else {
            pendingRestore = null;
            uri = null;
            openedLocalFile = localFile;
            resolvedDocumentFile = null;
            displayName = localFile == null ? getString(R.string.default_file_name)
                    : localFile.getName();
            relatedDirHint = null;
            allowMarkdownPreview = true;
        }
        restoredDraft = null;
        restoredSourceHash = null;
        restoredConflict = false;
        loadedFallbackCopy = null;
        allowExternalResources = externalResourcesController.isPersisted();
        pendingCachedRestore = cached;
        pendingCachedEditingMode = cached.editing;
        webDocumentTopFreeSpacePx = cached.webTopFreeSpacePx;
        resetHeader();
        bind(cached.result, cached.language, cached.highlighted, cached.kind,
                cached.html, cached.editable, false, cached.pdfSession,
                cached.resourceRoot, cached.comicPageCount, cached.comicPage,
                cached.comicPageFiles, cached.contentHash);
        pendingCachedRestore = null;
        pendingCachedEditingMode = null;
        return true;
    }

    private HistoryEntry captureHistoryEntry() {
        int mode = 0;
        int scrollX = 0;
        int scrollY = 0;
        if (webView != null && webView.getVisibility() == View.VISIBLE
                && (isPreviewActive() || isHexEditing())) {
            mode = 1;
            scrollX = webView.getScrollX();
            scrollY = webView.getScrollY();
        } else if (editorLayout.getVisibility() == View.VISIBLE && showsTextEditor()) {
            mode = 2;
            scrollX = editor.getScrollX();
            scrollY = editor.getScrollY();
        } else {
            scrollX = horizontalScroll.getScrollX();
            scrollY = verticalScroll.getScrollY();
        }
        return new HistoryEntry(uri, openedLocalFile, resolvedDocumentFile, displayName,
                relatedDirHint, scrollX, scrollY, mode);
    }

    private void saveReadingPosition() {
        if (loaded == null || loading || destroyed) return;
        String key = currentCommentKey();
        if (key == null) return;
        if (kind == Kind.EPUB && pendingEpubRestorePosition != null) {
            AppLog.log("EPUB", "save skipped key=" + key
                    + " reason=pendingRestoreFinalize generation="
                    + restoreScrollGeneration);
            return;
        }
        ScrollState fallback = captureReloadScrollState();
        if (fallback == null) {
            if (kind == Kind.EPUB) {
                AppLog.log("EPUB", "save skipped key=" + key + " reason=noScrollState");
            }
            return;
        }
        ReloadPosition position = captureReloadPosition(fallback, null);
        if (position == null) return;
        String data = ReloadPositionCodec.serialize(position);
        if (data != null) CommentStore.saveDocumentPosition(this, key, data);
        if (kind == Kind.EPUB) {
            AppLog.log("EPUB", "save fallback key=" + key
                    + " mode=" + fallback.mode + " x=" + fallback.x + " y=" + fallback.y
                    + " saved=" + (data != null)
                    + " web=" + (webView != null)
                    + " previewLoaded=" + previewLoaded
                    + " previewPageReady=" + previewPageReady
                    + " pendingAnchor=" + (pendingWebAnchorScript != null)
                    + " pendingFinalize=" + (pendingEpubRestorePosition != null)
                    + " smooth=" + smoothWebRestoreActive
                    + " generation=" + restoreScrollGeneration);
        }
        if (fallback.mode == 1 && webView != null) {
            final String savedKey = key;
            final ReloadPosition base = position;
            final int saveToken = loadToken;
            final boolean epubSave = kind == Kind.EPUB;
            final ObservableWebView saveView = webView;
            try {
                saveView.evaluateJavascript(ReloadAnchorScripts.CAPTURE, value -> {
                    String anchor = DocumentSupport.decodeEvaluateString(value);
                    if (epubSave) {
                        AppLog.log("EPUB", "save anchor capture token=" + saveToken
                                + "/" + loadToken + " kindNow=" + kind
                                + " currentView=" + (webView == saveView)
                                + " key=" + savedKey
                                + " savedKeyNow=" + currentCommentKey()
                                + " anchor=" + DocumentSupport.summarizeWebAnchor(anchor));
                    }
                    if (anchor == null) return;
                    String updated = ReloadPositionCodec.serialize(base.withWebAnchor(anchor));
                    if (updated != null) {
                        CommentStore.saveDocumentPosition(
                                getApplicationContext(), savedKey, updated);
                        if (epubSave) {
                            AppLog.log("EPUB", "save anchor written key=" + savedKey
                                    + " anchor=" + DocumentSupport.summarizeWebAnchor(anchor));
                        }
                    }
                });
            } catch (Exception e) {
                if (epubSave) {
                    AppLog.log("EPUB", "save anchor capture error=" + e);
                }
                // The page may already be destroyed; the simple scroll offset is enough.
            }
        }
    }

    private void restoreSavedReadingPosition() {
        String key = currentCommentKey();
        if (key == null) return;
        String rawSaved = CommentStore.loadDocumentPosition(this, key);
        ReloadPosition saved = ReloadPositionCodec.parse(rawSaved);
        boolean epub = kind == Kind.EPUB;
        if (epub) {
            AppLog.log("EPUB", "restore lookup key=" + key
                    + " found=" + (rawSaved != null && !rawSaved.isEmpty())
                    + " rawLen=" + (rawSaved == null ? 0 : rawSaved.length())
                    + " parsed=" + (saved != null && saved.fallback != null)
                    + " rawHead=" + (rawSaved == null ? ""
                    : rawSaved.substring(0, Math.min(180, rawSaved.length()))));
        }
        if (saved == null || saved.fallback == null) return;
        int currentMode = showsTextEditor() ? 2
                : (webView != null && webView.getVisibility() == View.VISIBLE
                && (isPreviewActive() || isHexEditing())) ? 1 : 0;
        ScrollState state = saved.fallback;
        if (state.mode != currentMode) {
            if ((state.mode == 0 || state.mode == 2)
                    && (currentMode == 0 || currentMode == 2)) {
                state = new ScrollState(currentMode, state.x, state.y);
                saved = new ReloadPosition(state, saved.textSnippet,
                        saved.oldTextOffset, saved.oldTextLength,
                        saved.lineDelta, saved.webAnchorJson);
                if (epub) {
                    AppLog.log("EPUB", "restore mode remap from=" + state.mode
                            + " to=" + currentMode);
                }
            } else {
                if (epub) {
                    AppLog.log("EPUB", "restore skipped modeMismatch savedMode="
                            + state.mode + " currentMode=" + currentMode);
                }
                return;
            }
        }
        if (kind == Kind.PDF && currentMode == 1) {
            int targetPage = DocumentSupport.pdfPageFromWebAnchor(saved.webAnchorJson);
            if (targetPage > 0) prewarmPdfPage(targetPage);
        }
        if (state.y > dp(2)) {
            hideHeaderInstantlyForPositionRestore(
                    currentMode == 1 && saved.webAnchorJson != null ? 2200 : 1200);
        }
        boolean smooth = pendingCachedRestore == null && !isLargeDocument()
                && kind != Kind.PDF;
        if (epub) {
            AppLog.log("EPUB", "restore apply currentMode=" + currentMode
                    + " x=" + state.x + " y=" + state.y + " smooth=" + smooth
                    + " cached=" + (pendingCachedRestore != null)
                    + " large=" + isLargeDocument()
                    + " previewLoaded=" + previewLoaded
                    + " previewPageReady=" + previewPageReady
                    + " web=" + (webView != null)
                    + " anchor=" + DocumentSupport.summarizeWebAnchor(saved.webAnchorJson));
        }
        if (currentMode == 1) {
            if (saved.webAnchorJson != null && !saved.webAnchorJson.isEmpty()) {
                applyReloadWebAnchor(saved, smooth);
            } else {
                restoreScrollState(state, smooth);
            }
        } else if (saved.textSnippet != null && !saved.textSnippet.isEmpty()) {
            applyReloadTextAnchor(saved, smooth);
        } else {
            restoreScrollState(state, smooth);
        }
    }

    private void schedulePendingScrollRestore() {
        final int generation = restoreScrollGeneration;
        if (kind == Kind.EPUB) {
            AppLog.log("EPUB", "schedulePendingRestore hasHistory=" + (pendingRestore != null)
                    + " historyY=" + (pendingRestore == null ? -1 : pendingRestore.scrollY)
                    + " hasReload=" + (pendingReloadPosition != null)
                    + " reloadY=" + (pendingReloadPosition == null
                    || pendingReloadPosition.fallback == null ? -1
                    : pendingReloadPosition.fallback.y)
                    + " previewLoaded=" + previewLoaded
                    + " previewPageReady=" + previewPageReady);
        }
        final HistoryEntry restore = pendingRestore;
        if (restore != null) {
            pendingRestore = null;
            if (restore.scrollY > 0) {
                hideHeaderInstantlyForPositionRestore(1200);
            }
            if (restore.mode == 1 && webView != null) {
                pendingWebScrollX = restore.scrollX;
                pendingWebScrollY = restore.scrollY;
                pendingWebScroll = true;
                pendingWebScrollSmooth = false;
                Runnable apply = () -> {
                    if (generation != restoreScrollGeneration) return;
                    applyPendingWebScroll();
                };
                webView.postDelayed(apply, 120L);
                webView.postDelayed(apply, 450L);
                webView.postDelayed(() -> {
                    if (generation != restoreScrollGeneration) return;
                    applyPendingWebScroll();
                    pendingWebScroll = false;
                }, 900L);
            } else if (restore.mode == 2) {
                Runnable apply = () -> {
                    if (generation != restoreScrollGeneration) return;
                    editor.scrollTo(restore.scrollX, restore.scrollY);
                };
                editor.post(apply);
                editor.postDelayed(apply, 120L);
            } else {
                Runnable apply = () -> {
                    if (generation != restoreScrollGeneration) return;
                    horizontalScroll.scrollTo(restore.scrollX, 0);
                    verticalScroll.scrollTo(0, restore.scrollY);
                };
                verticalScroll.post(apply);
                verticalScroll.postDelayed(apply, 120L);
            }
        }
        final ReloadPosition reloadPosition = pendingReloadPosition;
        final Kind reloadKind = pendingReloadKind;
        pendingReloadPosition = null;
        pendingReloadKind = null;
        if (reloadPosition != null && reloadKind == kind
                && isReloadScrollStateApplicable(reloadPosition.fallback)) {
            boolean meaningful = reloadPosition.fallback.y > dp(2);
            if (meaningful) {
                hideHeaderInstantlyForPositionRestore(
                        reloadPosition.fallback.mode == 1
                                && reloadPosition.webAnchorJson != null ? 2200 : 1200);
            }
            if (reloadPosition.fallback.mode == 1) {
                if (reloadPosition.webAnchorJson != null) {
                    applyReloadWebAnchor(reloadPosition);
                } else {
                    restoreScrollState(reloadPosition.fallback);
                }
            } else if (reloadPosition.textSnippet != null) {
                applyReloadTextAnchor(reloadPosition);
            } else {
                restoreScrollState(reloadPosition.fallback);
            }
        }
    }

    private boolean isReloadScrollStateApplicable(ScrollState state) {
        if (state == null) return false;
        if (state.mode == 1) {
            return previewLoaded && webView != null
                    && webView.getVisibility() == View.VISIBLE
                    && (isPreviewActive() || isHexEditing());
        }
        if (state.mode == 2) {
            return editorLayout != null && editorLayout.getVisibility() == View.VISIBLE
                    && showsTextEditor();
        }
        return !showsTextEditor() && !isPreviewActive() && !isHexEditing();
    }

    private void scheduleEpubRestoreFinalize(final ObservableWebView target,
                                             final int generation) {
        final ReloadPosition position = pendingEpubRestorePosition;
        if (kind != Kind.EPUB || target == null || position == null
                || position.webAnchorJson == null) {
            return;
        }
        final boolean smooth = pendingEpubRestoreSmooth;
        final String script = smooth
                ? ReloadAnchorScripts.applySmooth(position.webAnchorJson)
                : ReloadAnchorScripts.apply(position.webAnchorJson);
        final long[] delays = {0L, 250L, 700L, 1400L};
        for (final long delay : delays) {
            target.postDelayed(() -> {
                if (destroyed || kind != Kind.EPUB || webView != target
                        || generation != restoreScrollGeneration
                        || pendingEpubRestorePosition != position) {
                    return;
                }
                if (isDocumentUserScrollActive()) {
                    AppLog.log("EPUB", "restore finalize cancelled by user delay="
                            + delay + " gen=" + generation);
                    pendingEpubRestorePosition = null;
                    pendingEpubRestoreSmooth = false;
                    pendingEpubRestoreLayoutReady = false;
                    return;
                }
                AppLog.log("EPUB", "restore finalize apply delay=" + delay
                        + " gen=" + generation + " smooth=" + smooth
                        + " viewY=" + target.getScrollY()
                        + " viewRange=" + target.contentScrollRange());
                target.evaluateJavascript(script, value -> {
                    if (destroyed) return;
                    AppLog.log("EPUB", "restore finalize result delay=" + delay
                            + " value=" + value + " gen=" + generation
                            + "/" + restoreScrollGeneration
                            + " pending=" + (pendingEpubRestorePosition == position));
                    logEpubDiagnostics(target, "finalize+" + delay, generation);
                    refreshEpubPageControlFromView();
                });
            }, delay);
        }
        target.postDelayed(() -> {
            if (destroyed || kind != Kind.EPUB
                    || pendingEpubRestorePosition != position) {
                return;
            }
            pendingEpubRestorePosition = null;
            pendingEpubRestoreSmooth = false;
            pendingEpubRestoreLayoutReady = false;
            AppLog.log("EPUB", "restore finalize complete gen=" + generation
                    + " viewY=" + target.getScrollY()
                    + " viewRange=" + target.contentScrollRange());
            refreshEpubPageControlFromView();
        }, 2000L);
    }

    private void onEpubRestoreLayoutReady(final ObservableWebView target) {
        if (kind != Kind.EPUB || target == null
                || pendingEpubRestorePosition == null
                || pendingEpubRestoreLayoutReady) {
            return;
        }
        if (webView != target || destroyed) return;
        pendingEpubRestoreLayoutReady = true;
        final int generation = restoreScrollGeneration;
        AppLog.log("EPUB", "restore layout ready gen=" + generation
                + " smooth=" + pendingEpubRestoreSmooth
                + " viewY=" + target.getScrollY()
                + " viewRange=" + target.contentScrollRange());
        scheduleEpubRestoreFinalize(target, generation);
    }

    private void applyReloadWebAnchor(final ReloadPosition position) {
        applyReloadWebAnchor(position, false);
    }

    private void applyReloadWebAnchor(final ReloadPosition position, final boolean smooth) {
        if (webView == null || position == null || position.webAnchorJson == null) {
            if (kind == Kind.EPUB) {
                AppLog.log("EPUB", "anchor skipped web=" + (webView != null)
                        + " position=" + (position != null)
                        + " anchor=" + (position == null ? "none"
                        : DocumentSupport.summarizeWebAnchor(position.webAnchorJson)));
            }
            if (position != null) restoreScrollState(position.fallback, smooth);
            return;
        }
        final int generation = restoreScrollGeneration;
        if (kind == Kind.EPUB) {
            pendingEpubRestorePosition = position;
            pendingEpubRestoreSmooth = smooth;
            pendingEpubRestoreLayoutReady = false;
            pendingWebAnchorScript = null;
            AppLog.log("EPUB", "anchor deferred gen=" + generation
                    + " smooth=" + smooth + " fallbackY=" + position.fallback.y
                    + " previewLoaded=" + previewLoaded
                    + " previewPageReady=" + previewPageReady
                    + " commentsReady=" + previewCommentsReady
                    + " commentsScriptReady=" + previewCommentsScriptReady
                    + " anchor=" + DocumentSupport.summarizeWebAnchor(position.webAnchorJson));
            if (previewLoaded && previewPageReady && previewCommentsReady
                    && previewCommentsScriptReady) {
                final ObservableWebView target = webView;
                webView.post(() -> onEpubRestoreLayoutReady(target));
            }
            return;
        }
        final String script = smooth
                ? ReloadAnchorScripts.applySmooth(position.webAnchorJson)
                : ReloadAnchorScripts.apply(position.webAnchorJson);
        pendingWebAnchorScript = script;
        if (smooth) smoothWebRestoreActive = true;
        final boolean pdfAnchor = kind == Kind.PDF;
        final Runnable apply = () -> {
            if (generation != restoreScrollGeneration) {
                if (kind == Kind.EPUB) {
                    AppLog.log("EPUB", "anchor apply skipped generation=" + generation
                            + "/" + restoreScrollGeneration);
                }
                return;
            }
            if (destroyed || webView == null || pendingWebAnchorScript != script) {
                if (kind == Kind.EPUB) {
                    AppLog.log("EPUB", "anchor apply skipped destroyed=" + destroyed
                            + " web=" + (webView != null)
                            + " pending=" + (pendingWebAnchorScript == script));
                }
                return;
            }
            if (!(isPreviewActive() || isHexEditing())) {
                if (kind == Kind.EPUB) {
                    AppLog.log("EPUB", "anchor apply skipped previewInactive");
                }
                return;
            }
            final ObservableWebView target = webView;
            if (kind == Kind.EPUB) {
                AppLog.log("EPUB", "anchor apply gen=" + generation
                        + " ready=" + previewPageReady
                        + " viewY=" + target.getScrollY()
                        + " viewRange=" + target.contentScrollRange());
            }
            target.evaluateJavascript(script, value -> {
                if (kind == Kind.EPUB) {
                    AppLog.log("EPUB", "anchor result value=" + value
                            + " gen=" + generation + "/" + restoreScrollGeneration
                            + " pending=" + (pendingWebAnchorScript == script)
                            + " currentView=" + (webView == target));
                    logEpubDiagnostics(target, "anchorResult", generation);
                }
                if (pdfAnchor && value != null && "true".equals(value.trim())
                        && generation == restoreScrollGeneration
                        && pendingWebAnchorScript == script) {
                    pendingWebAnchorScript = null;
                }
            });
        };
        webView.post(apply);
        webView.postDelayed(apply, 120L);
        webView.postDelayed(apply, 350L);
        webView.postDelayed(apply, 700L);
        webView.postDelayed(apply, 1200L);
        webView.postDelayed(() -> {
            if (generation != restoreScrollGeneration) return;
            if (pendingWebAnchorScript == script) {
                if (kind == Kind.EPUB) {
                    AppLog.log("EPUB", "anchor final apply gen=" + generation);
                }
                apply.run();
                pendingWebAnchorScript = null;
            }
        }, 1800L);
    }

    private void applyReloadTextAnchor(final ReloadPosition position) {
        applyReloadTextAnchor(position, false);
    }

    private void applyReloadTextAnchor(final ReloadPosition position, final boolean smooth) {
        if (position == null || position.fallback == null) return;
        final int mode = position.fallback.mode;
        final TextView view = mode == 2 ? editor : contentView;
        if (!smooth && isLargeDocument()) {
            applyReloadTextAnchorInstant(position, view);
            return;
        }
        if (smooth) {
            final int[] attempts = {0};
            final int generation = restoreScrollGeneration;
            final Runnable[] task = new Runnable[1];
            task[0] = () -> {
                if (destroyed || loaded == null || generation != restoreScrollGeneration) return;
                if (mode == 2 && !showsTextEditor()) return;
                if (mode == 0 && (showsTextEditor() || isPreviewActive() || isHexEditing())) return;
                if (view.getLayout() == null || view.getText() == null) {
                    if (++attempts[0] < 12) {
                        view.postDelayed(task[0], 50L);
                    } else {
                        applyReloadTextAnchorNow(position, view);
                    }
                    return;
                }
                int targetY = resolveReloadTextTarget(position, view);
                int startY = mode == 2 ? editor.getScrollY() : verticalScroll.getScrollY();
                animateRestoreScroll(new ScrollState(mode, position.fallback.x, targetY),
                        restoreScrollDuration(targetY - startY));
            };
            view.postDelayed(task[0], 60L);
            return;
        }
        final int generation = restoreScrollGeneration;
        final Runnable apply = () -> {
            if (generation != restoreScrollGeneration) return;
            applyReloadTextAnchorNow(position, view);
        };
        view.post(apply);
        view.postDelayed(apply, 120L);
        view.postDelayed(apply, 350L);
    }

    private int resolveReloadTextTarget(ReloadPosition position, TextView view) {
        final int mode = position.fallback.mode;
        Layout layout = view.getLayout();
        CharSequence content = view.getText();
        if (layout == null || content == null) return position.fallback.y;
        int targetY = -1;
        if (position.textSnippet != null && !position.textSnippet.isEmpty()) {
            int newOffset = ReloadPositionCodec.findReloadTextMatch(content.toString(), position.textSnippet,
                    position.oldTextOffset, position.oldTextLength);
            if (newOffset >= 0) {
                int safeOffset = Math.min(newOffset, Math.max(0, content.length() - 1));
                int line = layout.getLineForOffset(safeOffset);
                int textTop = mode == 2
                        ? view.getTotalPaddingTop()
                        : horizontalScroll.getTop() + contentView.getTop()
                                + contentView.getTotalPaddingTop();
                targetY = layout.getLineTop(line) + position.lineDelta + textTop;
            }
        }
        if (targetY < 0) targetY = position.fallback.y;
        if (mode == 2) {
            int maxY = Math.max(0, layout.getHeight() + view.getTotalPaddingTop()
                    + view.getTotalPaddingBottom() - view.getHeight());
            targetY = Math.max(0, Math.min(maxY, targetY));
        }
        return targetY;
    }

    private void applyReloadTextAnchorNow(ReloadPosition position, TextView view) {
        if (destroyed || loaded == null) return;
        final int mode = position.fallback.mode;
        if (mode == 2 && !showsTextEditor()) return;
        if (mode == 0 && (showsTextEditor() || isPreviewActive() || isHexEditing())) return;
        Layout layout = view.getLayout();
        CharSequence content = view.getText();
        if (layout == null || content == null) return;
        int targetY = resolveReloadTextTarget(position, view);
        applyRestoreScroll(mode, position.fallback.x, targetY);
    }

    private void applyPendingWebScroll() {
        if (!pendingWebScroll || webView == null || loaded == null) return;
        if (kind == Kind.EPUB) {
            AppLog.log("EPUB", "pendingWebScroll apply x=" + pendingWebScrollX
                    + " y=" + pendingWebScrollY + " smooth=" + pendingWebScrollSmooth
                    + " previewReady=" + previewPageReady
                    + " viewY=" + webView.getScrollY()
                    + " viewRange=" + webView.contentScrollRange());
        }
        clearDocumentUserScrollState();
        if (pendingWebScrollSmooth) {
            if (!(isPreviewActive() || isHexEditing())) return;
            if (!previewPageReady) return;
            try {
                webView.evaluateJavascript(ReloadAnchorScripts.smoothScrollTo(
                        pendingWebScrollX, pendingWebScrollY), null);
            } catch (Exception ignored) {
                // Fall back to absolute scroll below if the page is unavailable.
                webView.scrollTo(pendingWebScrollX, pendingWebScrollY);
            }
            return;
        }
        webView.scrollTo(pendingWebScrollX, pendingWebScrollY);
    }

    private void navigateBackInHistory() {
        if (history.isEmpty() || isTransitionAnimating()) return;
        HistoryEntry entry = history.remove(history.size() - 1);
        String targetKey = historyEntryKey(entry);
        saveReadingPosition();
        cacheCurrentDocumentIfClean();
        saveCurrentDocumentMode();
        runBackNavigation(() -> {
            detachActiveWebViewForSwitch();
            CachedDocument cached = targetKey == null ? null : documentCache.get(targetKey);
            if (cached != null && restoreCachedDocument(entry, null, null)) {
                return;
            }
            hasExternalReferences = false;
            pendingRestore = entry;
            uri = entry.uri;
            openedLocalFile = entry.openedLocalFile;
            resolvedDocumentFile = entry.resolvedDocumentFile;
            displayName = entry.displayName;
            relatedDirHint = entry.relatedDirHint;
            restoredDraft = null;
            restoredSourceHash = null;
            restoredConflict = false;
            editing = false;
            allowExternalResources = externalResourcesController.isPersisted();
            resetHeader();
            loadFile();
        });
    }

    private void startLocalDocument(File file, File root) {
        hasExternalReferences = false;
        openedLocalFile = file;
        resolvedDocumentFile = null;
        relatedDirHint = null;
        uri = null;
        restoredDraft = null;
        restoredSourceHash = null;
        restoredConflict = false;
        displayName = file.getName();
        allowMarkdownPreview = true;
        allowExternalResources = externalResourcesController.isPersisted();
        resetHeader();
        loadFile();
    }

    public final class HexEditorBridge {
        @JavascriptInterface
        public void request(int offset, boolean ascii, boolean insert) {
            runOnUiThread(() -> {
                if (!isHexEditing() || saving || offset < 0
                        || offset > draftBytes.length || (!insert && offset == draftBytes.length)) {
                    return;
                }
                showByteEditor(offset, ascii, insert);
            });
        }
    }

    private void showByteEditor(int offset, boolean ascii, boolean insert) {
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

    private void confirmSaveChanges(Runnable action) {
        if (saving || loading) return;
        if (!isDirty()) {
            action.run();
            return;
        }
        if (temporaryNewDocumentFile() != null) {
            save(false, action);
            return;
        }
        new AlertDialog.Builder(this)
                .setMessage(R.string.save_changes_confirm)
                .setPositiveButton(R.string.save,
                        (d, which) -> save(false, action))
                .setNegativeButton(R.string.discard, (d, which) -> {
                    discardDraftFile();
                    action.run();
                })
                .show();
    }

    private void discardDraftFile() {
        if (draftFile == null) return;
        //noinspection ResultOfMethodCallIgnored
        draftFile.delete();
        ACTIVE_DRAFTS.remove(draftFile.getAbsolutePath());
        draftFile = null;
    }

    @Override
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
        if (!history.isEmpty()) {
            confirmSaveChanges(this::navigateBackInHistory);
            return;
        }
        confirmSaveChanges(super::onBackPressed);
    }

    private void save(boolean saveAs) {
        save(saveAs, null);
    }

    private void save(boolean saveAs, Runnable onSaved) {
        if (saving || (savedEditorText == null && draftBytes == null)) return;
        if (savedEditorText != null) ensureEditorInitialized();
        File temporaryDocument = saveAs ? null : temporaryNewDocumentFile();
        if (restoredConflict && !saveAs) {
            PillNotifications.makeText(this, R.string.save_conflict, PillNotifications.LENGTH_LONG).show();
            notifyTodoInteractionFinished();
            return;
        }
        if (saveAs || (!canWriteDocument(uri) && temporaryDocument == null)) {
            pendingSaveAsAction = onSaved;
            Intent create = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            create.addCategory(Intent.CATEGORY_OPENABLE);
            create.setType("application/octet-stream");
            create.putExtra(Intent.EXTRA_TITLE, displayName);
            try {
                startActivityForResult(create, REQUEST_SAVE_AS);
            } catch (android.content.ActivityNotFoundException e) {
                pendingSaveAsAction = null;
                PillNotifications.makeText(this, R.string.no_file_picker, PillNotifications.LENGTH_LONG).show();
            }
            return;
        }
        if (temporaryDocument != null) {
            writeDocument(null, temporaryDocument, false, onSaved);
        } else {
            writeDocument(uri, null, false, onSaved);
        }
    }

    private File temporaryNewDocumentFile() {
        File file = openedLocalFile != null ? openedLocalFile : resolvedDocumentFile;
        return file != null && NewDocument.isTemporaryFile(this, file) ? file : null;
    }

    private static byte[] sha256(byte[] input) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(input);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private void writeDocument(Uri target, File localTarget, boolean saveAs, Runnable onSaved) {
        if (saving || loaded == null || loaded.originalBytes == null) return;
        boolean targetIsSource = target != null
                ? target.equals(uri)
                : localTarget != null && openedLocalFile != null
                && localTarget.getAbsolutePath().equals(openedLocalFile.getAbsolutePath());
        if (restoredConflict && targetIsSource) {
            PillNotifications.makeText(this, R.string.save_conflict, PillNotifications.LENGTH_LONG).show();
            return;
        }
        if (!loaded.isBinary()) ensureEditorInitialized();
        final boolean editableSaved = loadedEditable;
        final String draft = loaded.isBinary() ? null : editor.getText().toString();
        final byte[] binaryDraft = loaded.isBinary() ? draftBytes.clone() : null;
        final int selectionStart = editor.getSelectionStart();
        final int selectionEnd = editor.getSelectionEnd();
        final int editorScrollX = editor.getScrollX();
        final int editorScrollY = editor.getScrollY();
        final TextLoader.Result original = loaded;
        final Uri source = uri;
        final File directTarget;
        if (localTarget != null && NewDocument.isTemporaryFile(this, localTarget)) {
            directTarget = localTarget;
        } else if (targetIsSource && target != null && StorageAccess.hasWriteAccess(this)) {
            File candidate = currentDocumentFile();
            directTarget = candidate != null && candidate.isFile() && candidate.canWrite()
                    && Util.isAllowedStorageFile(candidate) ? candidate : null;
        } else {
            directTarget = null;
        }
        saving = true;
        updateEditorControls();
        new Thread(() -> {
            byte[] bytes = null;
            Exception failure = null;
            boolean conflict = false;
            try {
                bytes = original.isBinary() ? binaryDraft
                        : DocumentEncoding.encode(draft, original.charset, original.originalBytes);
                if (original.isBinary() && bytes.length > HEX_MAX_BYTES) {
                    throw new IOException("Binary file exceeds the editing limit");
                }
                if (!original.isBinary() && bytes.length > TextLoader.MAX_BYTES) {
                    throw new IOException("Text file exceeds the editing limit");
                }
                if (targetIsSource) {
                    if (target != null) {
                        try (InputStream input = getContentResolver().openInputStream(source)) {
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
                    if (target != null && checkUriPermission(target, Process.myPid(), Process.myUid(),
                            Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                            == PackageManager.PERMISSION_GRANTED) {
                        try (OutputStream output = getContentResolver()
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
            runOnUiThread(() -> {
                if (destroyed) return;
                saving = false;
                if (finalConflict) {
                    updateEditorControls();
                    PillNotifications.makeText(this, R.string.save_conflict, PillNotifications.LENGTH_LONG).show();
                    notifyTodoInteractionFinished();
                } else if (finalFailure != null) {
                    updateEditorControls();
                    PillNotifications.makeText(this, getString(R.string.save_failed, finalFailure.getMessage()),
                            PillNotifications.LENGTH_LONG).show();
                    notifyTodoInteractionFinished();
                } else {
                    final boolean changedSinceSnapshot = original.isBinary()
                            ? !Arrays.equals(draftBytes, binaryDraft)
                            : editorInitialized && draft != null
                                    && !draft.equals(editor.getText().toString());
                    File replacedTemporary = null;
                    if (saveAs) {
                        replacedTemporary = temporaryNewDocumentFile();
                        uri = target;
                        openedLocalFile = null;
                        resolvedDocumentFile = null;
                        displayName = DocumentSupport.sanitizeDisplayName(Util.queryDisplayName(this, target));
                        restoredConflict = false;
                        if (!comments.isEmpty()) persistComments();
                        if (webView != null && kind == Kind.MARKDOWN) {
                            configureRelatedImages(webView);
                        }
                    }
                    final boolean keepPreview = canKeepRenderedPreview();
                    final ScrollState scrollState = keepPreview ? null : captureScrollState();
                    TextLoader.Result saved = TextLoader.fromBytes(finalBytes, original.isBinary());
                    Prepared prepared = prepare(displayName, saved, allowMarkdownPreview,
                            editableSaved, allowExternalResources);
                    SyntaxHighlighter.Language detected = saved.isBinary()
                            ? SyntaxHighlighter.Language.PLAIN : SyntaxHighlighter.detect(displayName);
                    bind(saved, detected, saved.isBinary() ? null
                                    : makeHighlightedText(detected, saved.text),
                            prepared.kind, prepared.html, editableSaved, true,
                            prepared.pdfSession, prepared.resourceRoot,
                            prepared.comicPageCount, 1, prepared.comicPageFiles,
                            saved.originalBytes == null ? null
                                    : RecentFiles.sha256Hex(saved.originalBytes));
                    if (!saved.isBinary() && selectionStart >= 0 && selectionEnd >= 0) {
                        editor.setSelection(Math.min(selectionStart, editor.length()),
                                Math.min(selectionEnd, editor.length()));
                    }
                    if (!keepPreview) {
                        restoreScrollState(scrollState);
                    }
                    if (replacedTemporary != null) {
                        RecentFiles.removeByLocalPath(this, replacedTemporary);
                        if (replacedTemporary.isFile()) {
                            //noinspection ResultOfMethodCallIgnored
                            replacedTemporary.delete();
                        }
                        AppLog.log("FILE", "temp document deleted after save as path="
                                + replacedTemporary);
                    }
                    if (changedSinceSnapshot) {
                        // A preview action changed the draft while this save was in
                        // flight. Keep that newer state and persist it next instead of
                        // overwriting it with the completed snapshot.
                        refreshDraftPreview();
                        if (!keepPreview) renderContent(false);
                        updateEditorControls();
                        if ((canWriteDocument(uri) || temporaryNewDocumentFile() != null)
                                && !restoredConflict) {
                            save(false, onSaved);
                            return;
                        }
                        notifyTodoInteractionFinished();
                        return;
                    }
                    updateEditorControls();
                    notifyTodoInteractionFinished();
                    if (onSaved != null) onSaved.run();
                }
            });
        }, "document-save").start();
    }

    private File currentDocumentFile() {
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

    private void refreshRelatedImages(WebView view) {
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

    private void configureRelatedImages(WebView view) {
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
    private void ensureWebView() {
        if (webView != null) {
            return;
        }
        ObservableWebView view = new ObservableWebView(this);
        view.setBackgroundColor(color(R.color.viewer_background));
        WebSettings settings = view.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setAllowFileAccess(true);
        settings.setAllowContentAccess(false);
        // The preview page is local and its scripts come from assets. Raw Markdown
        // HTML is escaped and sanitized before it reaches the page. Do not let
        // JavaScript on the file:// page read other file:// URLs.
        settings.setAllowFileAccessFromFileURLs(false);
        settings.setAllowUniversalAccessFromFileURLs(false);
        settings.setBlockNetworkLoads(true);
        settings.setBlockNetworkImage(true);
        // Network loads are blocked above; only embedded data: images can render.
        settings.setLoadsImagesAutomatically(true);
        settings.setSupportZoom(false);
        settings.setBuiltInZoomControls(false);
        settings.setDisplayZoomControls(false);
        settings.setUseWideViewPort(true);
        settings.setLoadWithOverviewMode(false);
        settings.setJavaScriptCanOpenWindowsAutomatically(false);
        settings.setMediaPlaybackRequiresUserGesture(true);
        settings.setCacheMode(WebSettings.LOAD_DEFAULT);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            settings.setAlgorithmicDarkeningAllowed(false);
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            settings.setForceDark(WebSettings.FORCE_DARK_OFF);
        }
        view.setVerticalScrollBarEnabled(false);
        view.setHorizontalScrollBarEnabled(false);
        view.setOverScrollMode(View.OVER_SCROLL_NEVER);
        view.setVisibility(View.GONE);
        view.setOnScrollListener(scrollY -> {
            if (webView == view && isPreviewActive() && !imagePreviewController.isDragging()
                    && !pinching) {
                logEpubScroll(view, scrollY);
                updateEpubPageFromScroll(view, scrollY);
                handleDocumentScroll(scrollY);
            }
        });
        view.setOnSelectionCommentListener(new ObservableWebView.OnSelectionCommentListener() {
            @Override
            public void onAddComment(ObservableWebView observableWebView, ActionMode mode) {
                requestPreviewComment(observableWebView, mode);
            }

            @Override
            public void onEditComment(ObservableWebView observableWebView, ActionMode mode) {
                requestPreviewEditComment(observableWebView, mode);
            }
        });
        view.setFindListener((activeMatchOrdinal, numberOfMatches, isDoneCounting) ->
                searchController.onFindResult(isDoneCounting, activeMatchOrdinal,
                        numberOfMatches));
        view.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView webView, String url) {
                // On API < 24 this legacy callback has no gesture flag. Do not
                // treat automatic redirects (meta refresh, location.href) as a
                // user-initiated navigation.
                return handleWebViewNavigation(url, hasRecentUserGesture());
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView webView,
                                                    WebResourceRequest request) {
                return handleWebViewNavigation(request.getUrl().toString(),
                        request.hasGesture());
            }

            @Override
            public WebResourceResponse shouldInterceptRequest(WebView webView,
                                                              WebResourceRequest request) {
                return interceptHtmlResource(request);
            }

            @Override
            public WebResourceResponse shouldInterceptRequest(WebView webView,
                                                              String url) {
                return interceptHtmlResource(url == null ? null : Uri.parse(url), null);
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                if (webView != view) return;
                AppLog.log("WEB", "onPageFinished kind=" + kind);
                previewPageReady = true;
                if (kind == Kind.TODO) {
                    todoPillController.applyStateToWeb();
                    todoPillController.updateVisibility();
                }
                if (kind == Kind.EPUB && view instanceof ObservableWebView) {
                    final ObservableWebView target = (ObservableWebView) view;
                    final int epubGeneration = restoreScrollGeneration;
                    AppLog.log("EPUB", "pageFinished url=" + url
                            + " pendingScroll=" + pendingWebScroll
                            + " pendingScrollY=" + (pendingWebScroll ? pendingWebScrollY : -1)
                            + " pendingAnchor=" + (pendingWebAnchorScript != null)
                            + " pendingFinalize=" + (pendingEpubRestorePosition != null)
                            + " viewY=" + target.getScrollY());
                    if (pendingEpubRestorePosition != null
                            && !pendingEpubRestoreLayoutReady) {
                        target.postDelayed(() -> {
                            if (!destroyed && kind == Kind.EPUB && webView == target
                                    && pendingEpubRestorePosition != null
                                    && !pendingEpubRestoreLayoutReady
                                    && epubGeneration == restoreScrollGeneration) {
                                AppLog.log("EPUB", "restore layout fallback after pageFinished");
                                onEpubRestoreLayoutReady(target);
                            }
                        }, 1200L);
                    }
                    target.postDelayed(() -> logEpubDiagnostics(
                            target, "pageFinished+120", epubGeneration), 120L);
                    target.postDelayed(() -> logEpubDiagnostics(
                            target, "pageFinished+600", epubGeneration), 600L);
                    target.postDelayed(() -> logEpubDiagnostics(
                            target, "pageFinished+1600", epubGeneration), 1600L);
                    target.postDelayed(ViewerActivity.this::refreshEpubPageControlFromView, 180L);
                    target.postDelayed(ViewerActivity.this::refreshEpubPageControlFromView, 700L);
                }
                if (pendingToggleWebRatio >= 0f
                        && pendingToggleWebGeneration == toggleScrollGeneration
                        && !pendingToggleWebApplied) {
                    pendingToggleWebApplied = true;
                    AppLog.log("VIEW", "onPageFinished applying pending toggle ratio="
                            + pendingToggleWebRatio + " anchorLen="
                            + (pendingToggleWebAnchorJson == null ? 0
                            : pendingToggleWebAnchorJson.length()));
                    applyToggleAnchorToWeb(pendingToggleWebAnchorJson,
                            pendingToggleWebRatio);
                    int generation = pendingToggleWebGeneration;
                    long baseline = pendingToggleGestureBaseline;
                    String anchorJson = pendingToggleWebAnchorJson;
                    float ratio = pendingToggleWebRatio;
                    for (long delay : new long[]{100L, 250L, 550L, 1000L}) {
                        scheduleToggleWebRealign(anchorJson, ratio, generation,
                                baseline, delay);
                    }
                }
                applyWebInstantScrollFlag();
                applyWebFontSettings();
                applyWebHeaderHeightVariable(true);
                if (kind != Kind.PDF) progress.hideIndicator();
                if (isPreviewActive() && (kind == Kind.MARKDOWN || kind == Kind.HTML
                        || kind == Kind.PDF || kind == Kind.IMAGE || kind == Kind.FB2
                        || kind == Kind.EPUB || kind == Kind.DOCX || kind == Kind.RTF
                        || kind == Kind.COMIC)
                        && !imagePreviewController.isShowing()) {
                    previewCommentsReady = true;
                    previewCommentsScriptReady = false;
                    view.postDelayed(ViewerActivity.this::refreshPreviewComments, 80L);
                    if (kind == Kind.IMAGE || kind == Kind.COMIC) {
                        view.postDelayed(() -> { if (ocrController != null) ocrController.reapplyIfReady(); }, 220L);
                    }
                }
                if (kind == Kind.PDF) {
                    appliedPdfTextPages.clear();
                    pdfProgressCompleteLogged = false;
                    pdfTextSelectionActive = false;
                }
                maybeApplyPdfTextLayers();
                if (kind == Kind.PDF) updatePdfProcessingTasks();
                maybeFinishPdfProgress();
                maybeLoadPdfVisibleImages();
                if (pendingWebScroll) {
                    if (pendingWebScrollSmooth) {
                        view.postDelayed(() -> {
                            applyPendingWebScroll();
                            pendingWebScroll = false;
                            pendingWebScrollSmooth = false;
                        }, 60L);
                    } else {
                        view.postDelayed(() -> applyPendingWebScroll(), 60L);
                    }
                }
                final String anchorScript = pendingWebAnchorScript;
                if (anchorScript != null) {
                    Runnable applyAnchor = () -> {
                        if (webView != null && pendingWebAnchorScript == anchorScript) {
                            webView.evaluateJavascript(anchorScript, null);
                        }
                    };
                    view.postDelayed(applyAnchor, 80L);
                    view.postDelayed(applyAnchor, 350L);
                }
                searchController.onPageFinished(view);
            }
        });
        webView = view;
        contentArea.addView(view, 1, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        applyWebTextZoom();
    }

    private boolean handleWebViewNavigation(String url, boolean hasGesture) {
        if (url == null) {
            return true;
        }
        Uri target;
        try {
            target = Uri.parse(url);
        } catch (Exception ignored) {
            return true;
        }
        String scheme = target.getScheme();
        if (scheme == null) return true;
        if (("https".equalsIgnoreCase(scheme) || "http".equalsIgnoreCase(scheme))
                && HTML_DOCUMENT_HOST.equalsIgnoreCase(target.getHost())) {
            if (!htmlPreviewActive || !"https".equalsIgnoreCase(scheme)
                    || !hasGesture) {
                return true;
            }
            File root = htmlResourceRoot;
            if (root == null) return true;
            String path = target.getPath();
            if (path == null || path.isEmpty() || path.equals("/")
                    || path.equals("/__document.html")) {
                return true;
            }
            File file = HtmlResourcePolicy.resolveResource(root, path);
            if (file == null) {
                File linked = resolveRelativeLinkFile(root, path);
                if (linked != null && isAllowedLinkTarget(linked)) file = linked;
            }
            if (file != null) {
                openLinkedLocalDocument(file, root);
            }
            return true;
        }
        if ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme)
                || "mailto".equalsIgnoreCase(scheme) || "tel".equalsIgnoreCase(scheme)) {
            if (!hasGesture) return true;
            openExternalLink(url);
        }
        return true;
    }

    private WebResourceResponse interceptHtmlResource(WebResourceRequest request) {
        if (request == null) return null;
        return interceptHtmlResource(request.getUrl(), request);
    }

    private WebResourceResponse interceptPdfPreviewResource(Uri uri,
                                                            WebResourceRequest request) {
        if (request != null && request.isForMainFrame()) {
            return HtmlResourcePolicy.blockedResponse();
        }
        String path = uri.getPath();
        if (path == null) return HtmlResourcePolicy.blockedResponse();
        if ("/preview.css".equals(path) || "/i18n.js".equals(path)
                || "/preview_comments.js".equals(path)
                || "/fonts/JetBrainsMono-Regular.ttf".equals(path)) {
            String asset = path.substring(1);
            try {
                String mime = HtmlResourcePolicy.mimeTypeForName(asset);
                String encoding = "preview.css".equals(asset) ? "utf-8" : "UTF-8";
                java.util.Map<String, String> headers = new java.util.HashMap<>();
                headers.put("Cache-Control", "no-store");
                return new WebResourceResponse(mime, encoding, 200, "OK", headers,
                        getAssets().open(asset));
            } catch (Exception e) {
                return HtmlResourcePolicy.blockedResponse();
            }
        }
        if (path.startsWith("/pages/") || path.startsWith("/thumbs/")) {
            PdfPreview.Session session = pdfSession;
            if (session == null) return HtmlResourcePolicy.blockedResponse();
            boolean preview = path.startsWith("/thumbs/");
            String prefix = preview ? "/thumbs/" : "/pages/";
            String name = path.substring(prefix.length());
            if (!name.matches("page-[0-9]{1,7}")) {
                return HtmlResourcePolicy.blockedResponse();
            }
            int pageNumber;
            try {
                pageNumber = Integer.parseInt(name.substring("page-".length()));
            } catch (Exception e) {
                return HtmlResourcePolicy.blockedResponse();
            }
            File file = preview
                    ? session.previewPageFile(pageNumber)
                    : session.pageFile(pageNumber);
            if (file == null || !file.isFile()) return HtmlResourcePolicy.blockedResponse();
            try {
                String mime = file.getName().endsWith(".png")
                        ? "image/png" : "image/jpeg";
                java.util.Map<String, String> headers = new java.util.HashMap<>();
                headers.put("Content-Length", String.valueOf(file.length()));
                headers.put("Cache-Control", "no-store, no-cache");
                return new WebResourceResponse(mime, null, 200, "OK", headers,
                        new FileInputStream(file));
            } catch (Exception e) {
                return HtmlResourcePolicy.blockedResponse();
            }
        }
        return HtmlResourcePolicy.blockedResponse();
    }

    private WebResourceResponse interceptHtmlResource(Uri uri, WebResourceRequest request) {
        if (uri == null) return null;
        String scheme = uri.getScheme();
        if (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)) {
            return null;
        }
        if ("https".equalsIgnoreCase(scheme)
                && PDF_PREVIEW_HOST.equalsIgnoreCase(uri.getHost())) {
            return interceptPdfPreviewResource(uri, request);
        }
        boolean localDocument = htmlPreviewActive && "https".equalsIgnoreCase(scheme)
                && HTML_DOCUMENT_HOST.equalsIgnoreCase(uri.getHost());
        if (!localDocument) {
            if (allowExternalResources) return null;
            return HtmlResourcePolicy.blockedResponse();
        }
        if (request != null) {
            if (request.isForMainFrame() || !HtmlResourcePolicy.isAllowedRequest(request)) {
                return HtmlResourcePolicy.blockedResponse();
            }
        }
        String path = uri.getPath();
        File root = htmlResourceRoot;
        if (root != null) {
            File file = HtmlResourcePolicy.resolveResource(root, path);
            if (file != null && HtmlResourcePolicy.isAllowedResourceName(file.getName())) {
                try {
                    return new WebResourceResponse(HtmlResourcePolicy.mimeTypeForName(file.getName()),
                            "UTF-8", new FileInputStream(file));
                } catch (Exception e) {
                    return HtmlResourcePolicy.blockedResponse();
                }
            }
        }
        WebResourceResponse asset = previewAssetResponse(path);
        if (asset != null) return asset;
        return HtmlResourcePolicy.blockedResponse();
    }

    /** Serves the bundled preview stylesheet/scripts for HTML/EPUB preview pages. */
    private WebResourceResponse previewAssetResponse(String path) {
        if (path == null) return null;
        String asset;
        if ("/preview.css".equals(path) || "/i18n.js".equals(path)
                || "/fb2.js".equals(path) || "/preview_comments.js".equals(path)
                || "/fonts/JetBrainsMono-Regular.ttf".equals(path)) {
            asset = path.substring(1);
        } else {
            return null;
        }
        try {
            String mime = HtmlResourcePolicy.mimeTypeForName(asset);
            String encoding = "preview.css".equals(asset) ? "utf-8" : "UTF-8";
            return new WebResourceResponse(mime, encoding, getAssets().open(asset));
        } catch (Exception e) {
            return null;
        }
    }

    private void openExternalLink(String url) {
        if (url == null) {
            return;
        }
        Uri target;
        try {
            target = Uri.parse(url);
        } catch (Exception ignored) {
            return;
        }
        String scheme = target.getScheme();
        if (scheme == null) {
            return;
        }
        if (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)
                && !"mailto".equalsIgnoreCase(scheme) && !"tel".equalsIgnoreCase(scheme)) {
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.open_link_title)
                .setMessage(getString(R.string.open_link_external_message, url))
                .setPositiveButton(R.string.open_link_confirm,
                        (dialog, which) -> launchExternalLink(target))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void launchExternalLink(Uri target) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, target));
        } catch (Exception ignored) {
            // No browser or mail app available.
        }
    }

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
                    + headerOverlay.getHeight() - headerCollapseOffset;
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

    private boolean isDocumentUserScrollActive() {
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

    private void clearDocumentUserScrollState() {
        if (webView != null) webView.clearUserScrollState();
        imagePreviewController.clearUserScrollState();
        nativeDocumentTouchTracking = false;
        nativeUserScrollTouching = false;
        nativeUserScrollMoved = false;
        nativeUserScrollEndAt = 0L;
    }

    private int currentVisibleScrollY() {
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

    private void updateStatusBarVisibility() {
        int full = headerFullHeight > 0 ? headerFullHeight : measureHeaderFullHeight();
        float progress = full <= 0 ? 1f
                : 1f - headerCollapseOffset / (float) full;
        progress = Math.max(0f, Math.min(1f, progress));
        boolean show = progress >= 0.2f;
        setStatusBarHidden(!show);
    }

    private void setStatusBarHidden(boolean hidden) {
        if (statusBarHidden == hidden) return;
        statusBarHidden = hidden;
        applyStatusBarVisibility(hidden);
        AppLog.log("VIEW", "status bar hidden=" + hidden
                + " headerOffset=" + headerCollapseOffset + "/" + headerFullHeight);
    }

    private void enforceFullscreenStatusBar() {
        statusBarHidden = true;
        applyStatusBarVisibility(true);
        AppLog.log("VIEW", "fullscreen status bar hidden=true");
    }

    private void applyStatusBarVisibility(boolean hidden) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return;
        Window window = getWindow();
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

    private void bindHeaderIconViews(View backButton) {
        headerIconViews.clear();
        if (backButton != null) headerIconViews.add(backButton);
        if (externalWarningButton != null) headerIconViews.add(externalWarningButton);
        if (headingButton != null) headerIconViews.add(headingButton);
        if (overflowButton != null) headerIconViews.add(overflowButton);
    }

    private void applyHeaderIconAlpha(float alpha) {
        headerIconAlpha = alpha;
        for (View view : headerIconViews) {
            if (view != null) view.setAlpha(alpha);
        }
    }

    private void updateHeaderIconAlphaForOffset() {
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

    private void applyHeaderTrayInset(int inset) {
        if (headerView == null) return;
        inset = Math.max(0, inset);
        if (inset == headerTrayInset) return;
        int oldTray = headerTrayInset;
        int oldFull = headerFullHeight > 0 ? headerFullHeight : measureHeaderFullHeight();
        boolean wasHidden = headerHidden;
        int oldOffset = headerCollapseOffset;
        float progress = oldFull > 0
                ? Math.max(0f, Math.min(1f, oldOffset / (float) oldFull)) : 0f;
        headerTrayInset = inset;
        headerView.setPaddingRelative(headerView.getPaddingStart(),
                baseHeaderPaddingTop + inset, headerView.getPaddingEnd(),
                headerView.getPaddingBottom());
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
        applyTextReadingMetrics();
        applyWebHeaderHeightVariable(true);
    }

    private String currentHeaderHeightCssValue() {
        int full = headerFullHeight > 0 ? headerFullHeight : ensureHeaderFullHeight();
        float density = getResources().getDisplayMetrics().density;
        double css = density > 0f ? full / (double) density : 56d;
        return String.format(java.util.Locale.US, "%.2f", css);
    }

    private String withWebHeaderHeightStyle(String html) {
        if (html == null) return null;
        int headEnd = html.indexOf("</head>");
        if (headEnd < 0) return html;
        return html.substring(0, headEnd)
                + "<style id=\"app-viewer-header-height\">:root{--viewer-header-height:"
                + currentHeaderHeightCssValue() + "px;}</style>"
                + html.substring(headEnd);
    }

    private void applyWebHeaderHeightVariable(boolean refreshFreeSpace) {
        if (webView == null) return;
        String value = currentHeaderHeightCssValue() + "px";
        String script = "(function(){var r=document.documentElement;if(!r)return;"
                + "r.style.setProperty('--viewer-header-height',"
                + JSONObject.quote(value) + ");})()";
        webView.evaluateJavascript(script, ignored -> {
            if (refreshFreeSpace && !destroyed && webView != null) {
                updateWebDocumentTopFreeSpace();
            }
        });
    }

    private void updateHeaderVisibleCssHeight() {
        int full = headerFullHeight > 0 ? headerFullHeight : measureHeaderFullHeight();
        int visiblePx = Math.max(0, full - headerCollapseOffset);
        float density = getResources().getDisplayMetrics().density;
        headerVisibleCssHeight = density > 0f ? visiblePx / (double) density : 0d;
    }

    private void applyHeaderTranslation(int offset) {
        if (headerView == null) return;
        if (headerFullHeight <= 0) headerFullHeight = measureHeaderFullHeight();
        if (headerFullHeight <= 0) return;
        int limit = headerCollapseLimit();
        headerCollapseOffset = Math.max(0, Math.min(limit, offset));
        View overlay = headerOverlay != null ? headerOverlay : headerView;
        overlay.setTranslationY(-headerCollapseOffset);
        if (overlay != headerView) headerView.setTranslationY(0f);
        headerView.setAlpha(1f);
        headerView.setVisibility(View.VISIBLE);
        updateHeaderIconAlphaForOffset();
        updateHeaderVisibleCssHeight();
        updateStatusBarVisibility();
        updatePageControlForHeader();
    }

    private void setHeaderCollapseOffset(int offset) {
        if (headerView == null) return;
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

    private void handleDocumentScroll(int scrollY) {
        if (destroyed || loaded == null || pinching || pdfPinchActive) {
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
        if (kind == Kind.IMAGE || imagePreviewController.isShowing()) {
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
        if (!isDocumentUserScrollActive()) {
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

    private void hideHeaderInstantlyForPositionRestore(int timeoutMs) {
        if (kind == Kind.IMAGE || imagePreviewController.isShowing()) {
            resetHeader();
            suppressHeaderDuringPositionRestore = false;
            if (contentArea != null) contentArea.removeCallbacks(endHeaderRestoreRunnable);
            return;
        }
        if (isToolbarAlwaysVisibleKind()) {
            resetHeader();
            suppressHeaderDuringPositionRestore = false;
            if (contentArea != null) contentArea.removeCallbacks(endHeaderRestoreRunnable);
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
        if (contentArea != null) {
            contentArea.removeCallbacks(endHeaderRestoreRunnable);
            contentArea.postDelayed(endHeaderRestoreRunnable, timeoutMs);
        }
    }

    private int ensureHeaderFullHeight() {
        if (headerFullHeight <= 0) headerFullHeight = measureHeaderFullHeight();
        if (headerFullHeight <= 0) headerFullHeight = dp(56);
        return headerFullHeight;
    }

    private int measureHeaderFullHeight() {
        if (headerView == null) return 0;
        int height = headerView.getHeight();
        if (height > 0) return height;
        ViewGroup.LayoutParams params = headerView.getLayoutParams();
        int oldHeight = params.height;
        try {
            params.height = ViewGroup.LayoutParams.WRAP_CONTENT;
            headerView.setLayoutParams(params);
            int width = headerView.getWidth();
            if (width <= 0 && contentArea != null) width = contentArea.getWidth();
            if (width <= 0) width = getResources().getDisplayMetrics().widthPixels;
            headerView.measure(
                    View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            return headerView.getMeasuredHeight();
        } finally {
            params.height = oldHeight;
            headerView.setLayoutParams(params);
        }
    }

    private static float pdfPointerDistance(MotionEvent event, int id0, int id1) {
        int index0 = event.findPointerIndex(id0);
        int index1 = event.findPointerIndex(id1);
        if (index0 < 0 || index1 < 0) return 0f;
        float dx = event.getX(index0) - event.getX(index1);
        float dy = event.getY(index0) - event.getY(index1);
        return (float) Math.sqrt(dx * dx + dy * dy);
    }

    private void applyPdfPinchHeaderRatio(float ratio) {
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

    private void trackPdfPinchGesture(MotionEvent event) {
        if (!(kind == Kind.PDF && isPreviewActive() && !imagePreviewController.isShowing())) {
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
                lastScrollY = currentVisibleScrollY();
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
                lastScrollY = currentVisibleScrollY();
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
                lastScrollY = currentVisibleScrollY();
            }
        }
    }

    private void hideHeader() {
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

    private void showHeader() {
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

    private void animateHeaderOffset(final int targetOffset) {
        if (headerView == null) return;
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
                lastScrollY = currentVisibleScrollY();
                scrollDownAmount = 0;
                scrollUpAmount = 0;
            }
        });
        headerAnimator = animator;
        animator.start();
    }

    private void resetHeader() {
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
        if (headerView != null) {
            ViewGroup.LayoutParams params = headerView.getLayoutParams();
            params.height = ViewGroup.LayoutParams.WRAP_CONTENT;
            headerView.setLayoutParams(params);
            headerView.setTranslationY(0f);
            headerView.setAlpha(1f);
            headerView.setVisibility(View.VISIBLE);
        }
        if (headerOverlay != null) headerOverlay.setTranslationY(0f);
        for (View view : headerIconViews) {
            if (view != null) view.setClickable(true);
        }
        applyHeaderIconAlpha(1f);
        applyRootInsetsPadding(screenRoot);
        updateHeaderVisibleCssHeight();
        AppLog.log("VIEW", "header reset");
        updateStatusBarVisibility();
        updatePageControlForHeader();
        lastScrollY = -1;
        scrollDownAmount = 0;
        scrollUpAmount = 0;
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

    private boolean hasRecentUserGesture() {
        return lastUserGestureTime > 0
                && SystemClock.uptimeMillis() - lastUserGestureTime <= LEGACY_GESTURE_WINDOW_MS;
    }

    private boolean isToolbarAlwaysVisibleKind() {
        return kind == Kind.TODO || kind == Kind.HEX;
    }

    private boolean isContinuousPreviewScrollKind() {
        if (loaded == null || loading || editing || isHexEditing()
                || imagePreviewController.isShowing()) {
            return false;
        }
        switch (kind) {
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
                return isPreviewActive();
            default:
                return false;
        }
    }

    private int currentDocumentTopFreeSpacePx() {
        if (kind == Kind.TEXT) {
            int scrollY = verticalScroll != null ? verticalScroll.getScrollY() : 0;
            int contentTop = contentView != null
                    ? contentView.getPaddingTop() : baseContentPaddingTop;
            return Math.max(0, contentTop - scrollY);
        }
        if (webView != null && webView.getVisibility() == View.VISIBLE) {
            return Math.max(0, webDocumentTopFreeSpacePx - webView.getScrollY());
        }
        return 0;
    }

    private int headerCollapseLimit() {
        int full = headerFullHeight > 0 ? headerFullHeight : ensureHeaderFullHeight();
        if (full <= 0) return 0;
        if (!isContinuousPreviewScrollKind()) return full;
        if (currentVisibleScrollY() <= dp(2)) return 0;
        int freeSpace = currentDocumentTopFreeSpacePx();
        return Math.max(0, Math.min(full, full - freeSpace));
    }

    private void updateWebDocumentTopFreeSpace() {
        if (webView == null) return;
        String script = "(function(){try{var b=document.body;if(!b)return '0';"
                + "var cs=getComputedStyle(b);var pt=parseFloat(cs.paddingTop)||0;"
                + "var dpr=window.devicePixelRatio||1;return String(pt*dpr);}"
                + "catch(e){return '0';}})()";
        webView.evaluateJavascript(script, value -> {
            if (destroyed || webView == null) return;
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
            AppLog.log("VIEW", "web top free space px=" + px + " kind=" + kind);
        });
    }

    private boolean canToggleToolbarByTap() {
        return loaded != null && !loading && !saving
                && !isToolbarAlwaysVisibleKind()
                && !showsTextEditor() && !isHexEditing();
    }

    void cancelPendingToolbarTapToggle() {
        final Runnable pending = pendingToolbarTapToggle;
        pendingToolbarTapToggle = null;
        toolbarTapGeneration++;
        if (pending == null) return;
        if (Looper.myLooper() == Looper.getMainLooper()) {
            if (contentArea != null) contentArea.removeCallbacks(pending);
            if (screenRoot != null) screenRoot.removeCallbacks(pending);
        } else {
            runOnUiThread(() -> {
                if (contentArea != null) contentArea.removeCallbacks(pending);
                if (screenRoot != null) screenRoot.removeCallbacks(pending);
            });
        }
    }

    private void scheduleToolbarTapToggle() {
        cancelPendingToolbarTapToggle();
        final int generation = toolbarTapGeneration;
        Runnable action = () -> {
            if (generation != toolbarTapGeneration) return;
            pendingToolbarTapToggle = null;
            if (destroyed || isFinishing() || !canToggleToolbarByTap()) return;
            if (webView != null && webView.shouldSuppressBackgroundClick()) return;
            if (imagePreviewController.shouldSuppressBackgroundClick()) return;
            if (pdfTextSelectionActive) return;
            if (activeCommentEditor != null) return;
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
        View target = contentArea != null ? contentArea : screenRoot;
        if (target != null) target.postDelayed(action, 180L);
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
                if (suppressHeaderDuringPositionRestore) {
                    suppressHeaderDuringPositionRestore = false;
                    if (contentArea != null) contentArea.removeCallbacks(endHeaderRestoreRunnable);
                }
                if (suppressHeaderDuringFontSettings) {
                    suppressHeaderDuringFontSettings = false;
                    if (contentArea != null) {
                        contentArea.removeCallbacks(endFontSettingsHeaderSuppression);
                    }
                }
                lastScrollY = currentVisibleScrollY();
                scrollDownAmount = 0;
                scrollUpAmount = 0;
            }
            if (touchAction == MotionEvent.ACTION_UP
                    || touchAction == MotionEvent.ACTION_CANCEL) {
                transitionSwallowTouch = false;
            }
            return true;
        }
        if (touchAction == MotionEvent.ACTION_DOWN) {
            cancelPendingToolbarTapToggle();
            toolbarTapCandidate = event.getPointerCount() == 1
                    && canToggleToolbarByTap()
                    && isTouchOnDocumentArea(event);
            if (toolbarTapCandidate) {
                toolbarTapDownX = event.getX();
                toolbarTapDownY = event.getY();
                toolbarTapDownTime = SystemClock.uptimeMillis();
            }
        } else if (toolbarTapCandidate && touchAction == MotionEvent.ACTION_MOVE) {
            int tapSlop = ViewConfiguration.get(this).getScaledTouchSlop();
            if (event.getPointerCount() > 1
                    || Math.abs(event.getX() - toolbarTapDownX) > tapSlop
                    || Math.abs(event.getY() - toolbarTapDownY) > tapSlop) {
                toolbarTapCandidate = false;
            }
        } else if (touchAction == MotionEvent.ACTION_POINTER_DOWN) {
            toolbarTapCandidate = false;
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
            pendingWebScroll = false;
            pendingWebScrollSmooth = false;
            if (suppressHeaderDuringPositionRestore) {
                suppressHeaderDuringPositionRestore = false;
                if (contentArea != null) contentArea.removeCallbacks(endHeaderRestoreRunnable);
            }
            if (suppressHeaderDuringFontSettings) {
                suppressHeaderDuringFontSettings = false;
                if (contentArea != null) {
                    contentArea.removeCallbacks(endFontSettingsHeaderSuppression);
                }
            }
            lastScrollY = currentVisibleScrollY();
            scrollDownAmount = 0;
            scrollUpAmount = 0;
            pendingWebAnchorScript = null;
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
            if (toolbarTapCandidate
                    && now - toolbarTapDownTime <= 350L
                    && Math.abs(event.getX() - toolbarTapDownX) <= slop
                    && Math.abs(event.getY() - toolbarTapDownY) <= slop) {
                scheduleToolbarTapToggle();
            }
            toolbarTapCandidate = false;
        } else if (touchAction == MotionEvent.ACTION_CANCEL) {
            toolbarTapCandidate = false;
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
        pendingWebAnchorScript = null;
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
        if (headerAnimator != null) {
            headerAnimator.cancel();
            headerAnimator = null;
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
        for (CachedDocument cached : documentCache.values()) {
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
        documentCache.clear();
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
