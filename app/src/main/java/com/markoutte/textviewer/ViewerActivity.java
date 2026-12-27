package com.markoutte.textviewer;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Process;
import android.os.SystemClock;
import android.provider.DocumentsContract;
import android.content.pm.PackageManager;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.Layout;
import android.text.TextWatcher;
import android.text.method.LinkMovementMethod;
import android.transition.ChangeBounds;
import android.transition.Fade;
import android.transition.Transition;
import android.transition.TransitionManager;
import android.transition.TransitionSet;
import android.view.ActionMode;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewConfiguration;
import android.view.ViewTreeObserver;
import android.view.WindowInsets;
import android.view.VelocityTracker;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.PathInterpolator;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.widget.FrameLayout;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.OverScroller;
import android.widget.PopupMenu;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import org.json.JSONObject;

/** Full screen text reader. Also the entry point for ACTION_VIEW / ACTION_SEND intents. */
public class ViewerActivity extends Activity implements CommentEditorHost {

    private static final String PREFS = "viewer_settings";
    static final String HTML_BASE_URL = "https://document.local/__document.html";
    static final String HTML_DOCUMENT_HOST = "document.local";
    static final String PDF_PREVIEW_BASE_URL = "https://pdf-preview.local/";
    static final String PDF_PREVIEW_HOST = "pdf-preview.local";
    private static final String KEY_WRAP = "wrap";
    private static final String KEY_WHITESPACE = "show_whitespace";
    private static final String KEY_LINE_NUMBERS = "line_numbers";
    private static final String KEY_SYNTAX = "syntax_highlighting";
    private static final String KEY_OCR_LANGUAGE = "ocr_language";
    static final float EDITOR_LINE_SPACING_MULTIPLIER = 1.3f;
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
    static final String EXTRA_FALLBACK_LOCAL_PATH =
            "com.markoutte.textviewer.extra.FALLBACK_LOCAL_PATH";
    static final String EXTRA_RELATED_DIR =
            "com.markoutte.textviewer.extra.RELATED_DIR";
    static final String EXTRA_START_EDITING = "com.markoutte.textviewer.extra.START_EDITING";
    private static final long DRAFT_MAX_AGE_MS = 24 * 60 * 60 * 1000L;
    private static final long LEGACY_GESTURE_WINDOW_MS = 1000L;
    static final Set<String> ACTIVE_DRAFTS = Collections.synchronizedSet(new HashSet<>());

    TextView contentView;
    WhitespaceLayout whitespaceLayout;
    TextView banner;
    TextView errorText;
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
    View retryButton;
    View overflowButton;
    private ImageButton saveButton;
    private ImageButton reloadButton;
    ImageButton headingButton;
    ImageButton externalWarningButton;
    private View bubbleContainer;
    private MaxWidthHorizontalScrollView bubbleScroll;
    private boolean documentPillWanted;
    private float documentPillToolbarLift;
    private ImageButton undoButton;
    private ImageButton redoButton;
    private ImageButton pillFindButton;
    private ImageButton pillDisplaySettingsButton;
    private ImageButton pillOcrButton;
    private ImageButton pillFontSettingsButton;
    private ImageButton pillExternalResourcesButton;
    private ImageButton pillStorageAccessButton;
    private ImageButton pillAllCommentsButton;
    private BubbleIconController bubbleIconController;
    ViewerSearchController searchController;
    FontSettingsPanelController fontSettingsPanelController;
    DisplaySettingsPanelController displaySettingsPanelController;
    private LinearLayout fontSettingsPanelView;
    private LinearLayout displaySettingsPanelView;
    private View bubbleRow;
    boolean searchPillOpen;
    boolean fontSettingsPillOpen;
    boolean displaySettingsPillOpen;
    CommentController commentController;
    EditText editor;
    HeaderScrollController headerScrollController;
    TodoPillController todoPillController;
    TodoDocumentController todoDocumentController;
    WhitespaceLayout editorLayout;
    final List<Object> editorSyntaxSpans = new ArrayList<>();
    int highlightGeneration;
    byte[] draftBytes;
    RelatedImages relatedImages;
    boolean editing;
    MarkdownToolbarController markdownToolbarController;
    private MarkdownHeadingsController markdownHeadingsController;
    ExternalResourcesController externalResourcesController;
    int baseEditorPaddingLeft;
    int baseEditorPaddingRight;
    int baseEditorPaddingBottom;
    boolean saving;
    Runnable pendingSaveAsAction;
    boolean loading;
    boolean settingEditor;
    boolean editorInitialized;
    boolean loadedEditable;
    String savedEditorText;
    String restoredDraft;
    boolean restoredEditing;
    File draftFile;
    File loadedFallbackCopy;
    String currentDocumentHash;
    String documentDataKey;
    String documentDataRawKey;
    File fallbackLocalFile;
    int editorHeaderSyncedOffsetPx;
    boolean suppressEditorHeaderInsetScroll;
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
    float appliedFontSize = FontSettingsStore.DEFAULT_FONT_SIZE;
    FontSettingsStore fontSettings;
    int baseContentPaddingLeft;
    int baseContentPaddingTop;
    int baseContentPaddingRight;
    int baseContentPaddingBottom;
    float baseContentLineSpacingExtra;
    float baseContentLineSpacingMultiplier = 1f;
    Typeface jetBrainsMonoTypeface;
    boolean wrap;
    boolean showWhitespace;
    boolean showLineNumbers;
    boolean syntaxEnabled;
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
    boolean zoomAnchorValid;
    boolean zoomAnchorEditor;
    int zoomAnchorOffset;
    float zoomAnchorBaselineDelta;
    float zoomAnchorCharDeltaX;
    float zoomAnchorFontSize;
    boolean fontTextAnchorValid;
    boolean fontTextAnchorEditor;
    String fontTextAnchorSnippet;
    int fontTextAnchorOldOffset;
    int fontTextAnchorOldLength;
    int fontTextAnchorViewportOffset;
    int fontTextAnchorScrollX;
    int fontTextAnchorOldLayoutHeight;
    int fontTextAnchorOldScrollY;
    float zoomFocusScreenX;
    float zoomFocusScreenY;
    boolean previewAnchorValid;
    float previewAnchorContentY;
    float previewAnchorFocusScreenY;
    float previewAnchorRange;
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

    long lastEpubScrollLogAt;
    int lastEpubScrollLogY = Integer.MIN_VALUE;
    volatile boolean destroyed;
    boolean pendingStartEditing;
    private Runnable pendingRecordAudioAction;
    PendingCommentEditor activeCommentEditor;
    PendingCommentEditor pendingCommentEditorRestore;
    SourceSymbolController sourceSymbolController;
    private int pendingCodeJumpLine;
    private String pendingCodeJumpSymbol;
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
    ValueAnimator restoreScrollAnimator;
    ValueAnimator epubPageScrollAnimator;
    ImageView fontSnapshotView;
    Bitmap fontSnapshotBitmap;
    boolean fontSnapshotCapturing;
    int fontSnapshotToken;
    long lastFontSettingsChangeAt;
    ViewTreeObserver.OnPreDrawListener fontSnapshotPreDrawListener;
    final Runnable fontSnapshotHideRunnable = this::clearFontSnapshot;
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
    PresentationController presentationController;
    DocumentBindingController documentBindingController;
    EditorHistoryController editorHistoryController;
    ScrollPositionController scrollPositionController;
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
    static final int MAX_HISTORY = 100;
    static final int MAX_CACHED_DOCUMENTS = 8;
    final List<TextEdit> textUndoStack = new ArrayList<>();
    final List<TextEdit> textRedoStack = new ArrayList<>();
    final List<HexEdit> hexUndoStack = new ArrayList<>();
    final List<HexEdit> hexRedoStack = new ArrayList<>();
    boolean historyEnabled;
    boolean applyingHistory;
    private int pendingHistoryStart;
    String pendingHistoryBefore;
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
        bubbleRow = findViewById(R.id.viewer_bubble_row);
        bubbleScroll = findViewById(R.id.viewer_bubble_scroll);
        pillFindButton = findViewById(R.id.viewer_pill_find);
        pillDisplaySettingsButton = findViewById(R.id.viewer_pill_display_settings);
        pillOcrButton = findViewById(R.id.viewer_pill_ocr);
        pillFontSettingsButton = findViewById(R.id.viewer_pill_font_settings);
        pillExternalResourcesButton = findViewById(R.id.viewer_pill_external_resources);
        pillStorageAccessButton = findViewById(R.id.viewer_pill_storage_access);
        pillAllCommentsButton = findViewById(R.id.viewer_pill_all_comments);
        bindDocumentPillButton(pillFindButton, R.id.action_find);
        if (pillDisplaySettingsButton != null) {
            pillDisplaySettingsButton.setOnClickListener(v -> toggleDisplaySettingsPanel());
        }
        bindDocumentPillButton(pillOcrButton, R.id.action_ocr);
        bindDocumentPillButton(pillFontSettingsButton, R.id.action_font_settings);
        bindDocumentPillButton(pillExternalResourcesButton, R.id.action_external_resources);
        bindDocumentPillButton(pillStorageAccessButton, R.id.action_storage_access);
        bindDocumentPillButton(pillAllCommentsButton, R.id.action_all_comments);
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
                    updateDocumentPillBounds();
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
        presentationController = new PresentationController(this);
        documentBindingController = new DocumentBindingController(this);
        scrollPositionController = new ScrollPositionController(this);
        editorHistoryController = new EditorHistoryController(this);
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
        baseEditorPaddingLeft = editor.getPaddingLeft();
        baseEditorPaddingRight = editor.getPaddingRight();
        baseEditorPaddingBottom = editor.getPaddingBottom();
        markdownToolbarController.attach();
        View markdownToolbarView = findViewById(R.id.viewer_markdown_toolbar);
        if (markdownToolbarView != null) {
            markdownToolbarView.addOnLayoutChangeListener((view, left, top, right, bottom,
                    oldLeft, oldTop, oldRight, oldBottom) -> {
                if (bottom - top != oldBottom - oldTop) updateEditorToolbarInset();
            });
        }
        markdownHeadingsController = createMarkdownHeadingsController();
        sourceSymbolController = createSourceSymbolController();
        sourceSymbolController.attach();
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
                    if (sourceSymbolController != null) sourceSymbolController.onTextChanged();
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

            public void afterTextChanged(Editable s) {
                if (presentationController != null) {
                    presentationController.ensureEditorTopInsetSpan();
                }
            }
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
        fontSettingsPanelView = findViewById(R.id.viewer_font_settings_panel);
        fontSettingsPanelController = new FontSettingsPanelController(this, fontSettings,
                new FontSettingsPanelController.Host() {
                    @Override public boolean supportsKind() { return supportsFontSettingsKind(); }
                    @Override public void applyWithAnchor() { applyFontSettingsWithAnchor(); }
                    @Override public int dp(int value) { return ViewerActivity.this.dp(value); }
                    @Override public int color(int resourceId) {
                        return ViewerActivity.this.color(resourceId);
                    }
                    @Override public Typeface monospaceTypeface() {
                        return ViewerActivity.this.monospaceTypeface();
                    }
                }, fontSettingsPanelView);
        fontSettingsPanelController.attach();
        displaySettingsPanelView = findViewById(R.id.viewer_display_settings_panel);
        displaySettingsPanelController = new DisplaySettingsPanelController(this,
                new DisplaySettingsPanelController.Host() {
                    @Override public boolean isOptionVisible(int actionId) {
                        return viewerActionVisible(actionId);
                    }
                    @Override public boolean isOptionChecked(int actionId) {
                        switch (actionId) {
                            case R.id.action_wrap: return wrap;
                            case R.id.action_whitespace: return showWhitespace;
                            case R.id.action_line_numbers: return showLineNumbers;
                            case R.id.action_syntax: return syntaxEnabled;
                            default: return false;
                        }
                    }
                    @Override public void toggleOption(int actionId) {
                        ViewerActivity.this.handleMenuAction(actionId);
                        ViewerActivity.this.updateEditorControls();
                    }
                    @Override public int dp(int value) { return ViewerActivity.this.dp(value); }
                    @Override public int color(int resourceId) {
                        return ViewerActivity.this.color(resourceId);
                    }
                }, displaySettingsPanelView);
        displaySettingsPanelController.attach();
        if (bubbleRow != null) {
            bubbleRow.addOnLayoutChangeListener((v, left, top, right, bottom,
                                                 oldLeft, oldTop, oldRight, oldBottom) -> {
                if (right - left != oldRight - oldLeft) {
                    updateOpenPillPanelWidth();
                }
            });
        }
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
        applyFontSettings();
        applyWrap();
        applyWhitespace();
        applyLineNumbers();

        headerView.post(() -> {
            if (headerView.getHeight() > 0) {
                headerScrollController.headerFullHeight = headerView.getHeight();
            }
            applyTextReadingMetrics();
            applyWebHeaderHeightVariable(true);
        });
        headerView.addOnLayoutChangeListener((view, left, top, right, bottom,
                                              oldLeft, oldTop, oldRight, oldBottom) -> {
            int height = bottom - top;
            if (height > 0 && height != headerScrollController.headerFullHeight) {
                AppLog.log("VIEW", "header layout height=" + height
                        + " previousFull=" + headerScrollController.headerFullHeight
                        + " tray=" + headerScrollController.headerTrayInset
                        + " editing=" + editing + " showsEditor=" + showsTextEditor());
                headerScrollController.headerFullHeight = height;
                applyTextReadingMetrics();
                applyWebHeaderHeightVariable(true);
            }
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
            if (showsTextEditor() && !editorScrollCallbacksSuppressed()) {
                handleDocumentScroll(editorVisualScrollY());
            }
        });
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            editor.setOnScrollChangeListener((view, scrollX, scrollY, oldScrollX, oldScrollY) -> {
                if (showsTextEditor() && !editorScrollCallbacksSuppressed()) {
                    handleDocumentScroll(editorVisualScrollY());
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
        PillNotifications.registerActionPillUpdater(this,
                this::updateActionPillsForNotification);
    }

    private void updateActionPillsForNotification() {
        updateEditorControls();
        if (todoPillController != null) todoPillController.updateVisibility();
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
        PillNotifications.unregisterActionPillUpdater(this);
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
        fallbackLocalFile = null;
        String fallbackPath = intent.getStringExtra(EXTRA_FALLBACK_LOCAL_PATH);
        if (fallbackPath != null && !fallbackPath.trim().isEmpty()) {
            File fallback = new File(fallbackPath.trim());
            if (fallback.isFile()) fallbackLocalFile = fallback;
        }
        AppLog.log("VIEWER", "intent action=" + intent.getAction()
                + " data=" + intent.getData()
                + " local=" + intent.getStringExtra(EXTRA_LOCAL_PATH)
                + " fallbackLocal=" + fallbackPath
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

    boolean retryWithFallbackLocalFile() {
        File fallback = fallbackLocalFile;
        fallbackLocalFile = null;
        if (fallback == null || !fallback.isFile()) return false;
        boolean appPrivate = isAppPrivateFile(fallback);
        if (!appPrivate && (!StorageAccess.hasAccess(this)
                || !Util.isAllowedStorageFile(fallback))) {
            AppLog.log("VIEWER", "fallback local rejected path=" + fallback);
            return false;
        }
        AppLog.log("VIEWER", "fallback local open path=" + fallback
                + " appPrivate=" + appPrivate
                + " previousUri=" + uri + " previousTarget=" + resolvedDocumentFile);
        uri = null;
        resolvedDocumentFile = null;
        openedLocalFile = fallback;
        displayName = fallback.getName();
        allowExternalResources = externalResourcesController.isPersisted();
        loadFile();
        return true;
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

    private SourceSymbolController createSourceSymbolController() {
        return new SourceSymbolController(contentView, editor, new SourceSymbolController.Host() {
            @Override public boolean isDestroyed() { return destroyed; }
            @Override public boolean isCodeDocument() { return ViewerActivity.this.isCodeDocument(); }
            @Override public boolean isEditingMode() { return showsTextEditor(); }
            @Override public String codeText() { return ViewerActivity.this.codeText(); }
            @Override public int treeSitterLanguageId() {
                return ViewerActivity.this.treeSitterLanguageId();
            }
            @Override public int currentCodeLine() { return ViewerActivity.this.currentCodeLine(); }
            @Override public File currentDocumentFile() {
                return ViewerActivity.this.currentDocumentFile();
            }
            @Override public File relatedLocalDir() { return ViewerActivity.this.relatedLocalDir(); }
            @Override public boolean isAllowedLocalFile(File file) {
                return ViewerActivity.this.isAllowedLinkTarget(file);
            }
            @Override public void jumpToCodeLine(int line) {
                ViewerActivity.this.jumpToCodeLine(line);
            }
            @Override public void openLinkedLocalDocumentAt(File file, File root,
                                                            int line, String symbol) {
                ViewerActivity.this.openLinkedLocalDocumentAt(file, root, line, symbol);
            }
            @Override public void toast(int resourceId) {
                PillNotifications.makeText(ViewerActivity.this, resourceId,
                        PillNotifications.LENGTH_SHORT).show();
            }
            @Override public int color(int resourceId) {
                return ViewerActivity.this.color(resourceId);
            }
            @Override public int dp(int value) { return ViewerActivity.this.dp(value); }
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
            @Override public boolean isCodeDocument() {
                return ViewerActivity.this.isCodeDocument();
            }
            @Override public String codeText() {
                return ViewerActivity.this.codeText();
            }
            @Override public int treeSitterLanguageId() {
                return ViewerActivity.this.treeSitterLanguageId();
            }
            @Override public int currentCodeLine() {
                return ViewerActivity.this.currentCodeLine();
            }
            @Override public void jumpToCodeLine(int line) {
                ViewerActivity.this.jumpToCodeLine(line);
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
            @Override public boolean isMarkdownDocument() { return kind == Kind.MARKDOWN; }
            @Override public String commentKey() { return currentCommentKey(); }
        });
    }

    private void updatePillPanelWidth(View panelView) {
        if (panelView == null) return;
        int minimum = 0;
        if (panelView == fontSettingsPanelView && fontSettingsPanelController != null) {
            minimum = fontSettingsPanelController.minimumWidth();
        } else if (panelView == displaySettingsPanelView && displaySettingsPanelController != null) {
            minimum = displaySettingsPanelController.minimumWidth();
        }
        int rowWidth = 0;
        if (bubbleRow != null) {
            rowWidth = Math.max(bubbleRow.getWidth(), bubbleRow.getMeasuredWidth());
        }
        int target = Math.max(rowWidth, minimum);
        ViewGroup.LayoutParams params = panelView.getLayoutParams();
        if (params != null && params.width != target) {
            params.width = target;
            panelView.setLayoutParams(params);
        }
    }

    private void updateOpenPillPanelWidth() {
        if (fontSettingsPillOpen && fontSettingsPanelController != null
                && fontSettingsPanelController.isOpen()) {
            updatePillPanelWidth(fontSettingsPanelView);
        }
        if (displaySettingsPillOpen && displaySettingsPanelController != null
                && displaySettingsPanelController.isOpen()) {
            updatePillPanelWidth(displaySettingsPanelView);
        }
    }

    private void animatePillPanelChange(boolean opening, View panelView,
                                        Runnable show, Runnable hide, Runnable onClosed) {
        if (panelView == null || (opening ? show == null : hide == null)) return;
        if (opening) updatePillPanelWidth(panelView);
        if (bubbleContainer == null || !(bubbleContainer.getParent() instanceof ViewGroup)) {
            if (opening) show.run();
            else {
                hide.run();
                if (onClosed != null) onClosed.run();
            }
            return;
        }
        PathInterpolator interpolator = opening
                ? new PathInterpolator(0.2f, 0.2f, 0f, 1f)
                : new PathInterpolator(0.3f, 0f, 0.1f, 1f);
        TransitionSet transition = new TransitionSet()
                .setOrdering(TransitionSet.ORDERING_TOGETHER)
                .setDuration(300L)
                .setInterpolator(interpolator);
        ChangeBounds bounds = new ChangeBounds();
        bounds.excludeTarget(panelView, true);
        for (int i = 0; i < ((ViewGroup) panelView).getChildCount(); i++) {
            bounds.excludeTarget(((ViewGroup) panelView).getChildAt(i), true);
        }
        transition.addTransition(new Fade(Fade.OUT));
        transition.addTransition(bounds);
        transition.addTransition(new Fade(Fade.IN));
        if (!opening && onClosed != null) {
            transition.addListener(new Transition.TransitionListener() {
                private boolean ended;
                private void finish(Transition t) {
                    if (ended) return;
                    ended = true;
                    onClosed.run();
                }
                @Override public void onTransitionStart(Transition t) {}
                @Override public void onTransitionEnd(Transition t) { finish(t); }
                @Override public void onTransitionCancel(Transition t) { finish(t); }
                @Override public void onTransitionPause(Transition t) {}
                @Override public void onTransitionResume(Transition t) {}
            });
        }
        TransitionManager.beginDelayedTransition((ViewGroup) bubbleContainer.getParent(),
                transition);
        if (opening) {
            show.run();
            if (bubbleRow != null) {
                bubbleRow.post(() -> {
                    if (panelView.getVisibility() == View.VISIBLE) {
                        updatePillPanelWidth(panelView);
                    }
                });
            }
        } else {
            hide.run();
        }
    }

    private void toggleFontSettingsPanel() {
        if (fontSettingsPanelController == null || !supportsFontSettingsKind()
                || loaded == null || loading) {
            return;
        }
        if (fontSettingsPillOpen) {
            hideFontSettingsPanel();
            return;
        }
        if (displaySettingsPanelController != null && displaySettingsPanelController.isOpen()) {
            displaySettingsPanelController.hide();
            displaySettingsPillOpen = false;
        }
        if (searchController != null && searchController.isVisible()) {
            searchController.close();
        }
        fontSettings.loadForCurrentMode();
        fontSettingsPillOpen = true;
        resetHeader();
        updateEditorControls();
        if (todoPillController != null) todoPillController.updateVisibility();
        animatePillPanelChange(true, fontSettingsPanelView,
                fontSettingsPanelController::show,
                fontSettingsPanelController::hide,
                this::finishFontSettingsPillClose);
    }

    private void hideFontSettingsPanel() {
        if (fontSettingsPanelController == null || !fontSettingsPanelController.isOpen()) {
            return;
        }
        animatePillPanelChange(false, fontSettingsPanelView,
                null, fontSettingsPanelController::hide,
                this::finishFontSettingsPillClose);
    }

    private void finishFontSettingsPillClose() {
        if (destroyed) return;
        fontSettingsPillOpen = false;
        updateEditorControls();
        if (todoPillController != null) todoPillController.updateVisibility();
    }

    private boolean displaySettingsVisible() {
        if (loaded == null || loading) return false;
        if (isPreviewActive() || isHexEditing()) return false;
        return viewerActionVisible(R.id.action_wrap)
                || viewerActionVisible(R.id.action_whitespace)
                || viewerActionVisible(R.id.action_line_numbers)
                || viewerActionVisible(R.id.action_syntax);
    }

    private void toggleDisplaySettingsPanel() {
        if (displaySettingsPanelController == null || !displaySettingsVisible()) return;
        if (displaySettingsPillOpen) {
            hideDisplaySettingsPanel();
            return;
        }
        if (fontSettingsPanelController != null && fontSettingsPanelController.isOpen()) {
            fontSettingsPanelController.hide();
            fontSettingsPillOpen = false;
        }
        if (searchController != null && searchController.isVisible()) {
            searchController.close();
        }
        displaySettingsPillOpen = true;
        resetHeader();
        updateEditorControls();
        if (todoPillController != null) todoPillController.updateVisibility();
        animatePillPanelChange(true, displaySettingsPanelView,
                displaySettingsPanelController::show,
                displaySettingsPanelController::hide,
                this::finishDisplaySettingsPillClose);
    }

    private void hideDisplaySettingsPanel() {
        if (displaySettingsPanelController == null
                || !displaySettingsPanelController.isOpen()) {
            return;
        }
        animatePillPanelChange(false, displaySettingsPanelView,
                null, displaySettingsPanelController::hide,
                this::finishDisplaySettingsPillClose);
    }

    private void finishDisplaySettingsPillClose() {
        if (destroyed) return;
        displaySettingsPillOpen = false;
        updateEditorControls();
        if (todoPillController != null) todoPillController.updateVisibility();
    }

    private TodoPillController createTodoPillController() {
        return new TodoPillController(this, new TodoPillController.Host() {
            @Override public ObservableWebView webView() { return webView; }
            @Override public boolean isTodoDocument() { return kind == Kind.TODO; }
            @Override public boolean isPreviewActive() { return ViewerActivity.this.isPreviewActive(); }
            @Override public boolean isLoading() { return loading; }
            @Override public boolean isEditable() { return loadedEditable; }
            @Override public boolean isSubpageOpen() { return todoDocumentController.isSubpageOpen(); }
            @Override public boolean isSearchPillOpen() { return searchPillOpen; }
            @Override public boolean isFontSettingsPillOpen() { return fontSettingsPillOpen; }
            @Override public boolean isDisplaySettingsPillOpen() { return displaySettingsPillOpen; }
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
            @Override public boolean showsTextEditor() { return ViewerActivity.this.showsTextEditor(); }
            @Override public boolean isPreviewActive() { return ViewerActivity.this.isPreviewActive(); }
            @Override public boolean isHexEditing() { return ViewerActivity.this.isHexEditing(); }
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
            @Override public void onSearchPillOpening() {
                if (fontSettingsPanelController != null) {
                    fontSettingsPanelController.hide();
                    fontSettingsPillOpen = false;
                }
                if (displaySettingsPanelController != null) {
                    displaySettingsPanelController.hide();
                    displaySettingsPillOpen = false;
                }
                searchPillOpen = true;
                AppLog.logSync("SEARCH", "pill opening kind=" + kind + " editing=" + editing
                        + " preview=" + isPreviewActive() + " hex=" + isHexEditing()
                        + " pageControlBefore=" + (pageControl != null
                        ? pageControl.getVisibility() : -1)
                        + " bubbleBefore=" + (bubbleContainer != null
                        ? bubbleContainer.getVisibility() : -1));
                resetHeader();
                updateEditorControls();
                if (todoPillController != null) todoPillController.updateVisibility();
                AppLog.logSync("SEARCH", "pill opening applied pageControl=" + (pageControl != null
                        ? pageControl.getVisibility() : -1)
                        + " bubble=" + (bubbleContainer != null
                        ? bubbleContainer.getVisibility() : -1)
                        + " bubbleW=" + (bubbleContainer != null
                        ? bubbleContainer.getWidth() : -1)
                        + " translationY=" + (bubbleContainer != null
                        ? Math.round(bubbleContainer.getTranslationY()) : 0));
            }
            @Override public void onSearchPillClosed() {
                searchPillOpen = false;
                AppLog.logSync("SEARCH", "pill closed kind=" + kind + " editing=" + editing
                        + " preview=" + isPreviewActive() + " hex=" + isHexEditing());
                updateEditorControls();
                if (todoPillController != null) todoPillController.updateVisibility();
                AppLog.logSync("SEARCH", "pill closed applied pageControl=" + (pageControl != null
                        ? pageControl.getVisibility() : -1)
                        + " bubble=" + (bubbleContainer != null
                        ? bubbleContainer.getVisibility() : -1)
                        + " bubbleW=" + (bubbleContainer != null
                        ? bubbleContainer.getWidth() : -1));
            }
        });
    }

    private PaddleOcrController createOcrController() {
        return new PaddleOcrController(new PaddleOcrController.Host() {
            @Override public Context appContext() { return getApplicationContext(); }
            @Override public boolean isDestroyed() { return destroyed; }
            @Override public boolean isLoading() { return loading; }
            @Override public boolean hasDocument() { return loaded != null; }
            @Override public boolean isPreviewActive() { return ViewerActivity.this.isPreviewActive(); }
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

    void resetDocumentWatchBaseline() {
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

    int editorVisualScrollY() {
        return editor == null ? 0 : editor.getScrollY();
    }

    int editorVisualPaddingTop() {
        return editor == null ? 0 : editor.getTotalPaddingTop();
    }

    int editorVisualMaxScrollY() {
        if (editor == null || editor.getLayout() == null) return 0;
        return Math.max(0, editor.getLayout().getHeight() + editorVisualPaddingTop()
                + editor.getTotalPaddingBottom() - editor.getHeight());
    }

    void setEditorVisualScrollY(int x, int visualY) {
        if (editor == null) return;
        int raw = Math.max(0, visualY);
        if (editor.getScrollX() == x && editor.getScrollY() == raw) return;
        boolean previousSuppress = suppressEditorHeaderInsetScroll;
        suppressEditorHeaderInsetScroll = true;
        try {
            editor.scrollTo(x, raw);
        } finally {
            suppressEditorHeaderInsetScroll = previousSuppress;
        }
    }

    void resetEditorHeaderInsetState() {
        if (editorHeaderSyncedOffsetPx != 0) {
            AppLog.log("VIEW", "editor header inset reset syncedOffset="
                    + editorHeaderSyncedOffsetPx);
        }
        editorHeaderSyncedOffsetPx = 0;
    }

    void syncEditorHeaderInset(boolean compensateScroll) {
        if (editor == null || presentationController == null) return;
        if (!showsTextEditor()) {
            editorHeaderSyncedOffsetPx = 0;
            presentationController.applyEditorPadding();
            return;
        }
        int header = headerScrollController.ensureHeaderFullHeight();
        int desired = Math.max(0, Math.min(header,
                headerScrollController.headerCollapseOffset));
        int oldOffset = editorHeaderSyncedOffsetPx;
        editorHeaderSyncedOffsetPx = desired;
        presentationController.applyEditorPadding();
        if (compensateScroll || desired == oldOffset) return;
        Editable editable = editor.getText();
        if (editable == null || editable.length() == 0) return;
        int delta = desired - oldOffset;
        int oldRaw = editor.getScrollY();
        int newRaw = Math.max(0, Math.min(editorVisualMaxScrollY(), oldRaw + delta));
        if (newRaw == oldRaw) return;
        if (oldOffset == 0 || desired == 0
                || oldOffset == header || desired == header) {
            AppLog.log("VIEW", "editor scroll follow header " + oldOffset + "->" + desired
                    + " scrollY=" + oldRaw + "->" + newRaw
                    + " headerOffset=" + headerScrollController.headerCollapseOffset
                    + " headerFull=" + header);
        }
        boolean previousSuppress = suppressEditorHeaderInsetScroll;
        suppressEditorHeaderInsetScroll = true;
        try {
            editor.scrollTo(editor.getScrollX(), newRaw);
        } finally {
            suppressEditorHeaderInsetScroll = previousSuppress;
        }
        headerScrollController.lastScrollY = editorVisualScrollY();
    }

    boolean editorScrollCallbacksSuppressed() {
        return suppressEditorHeaderInsetScroll;
    }

    private void updateEditorToolbarInset() {
        if (editorLayout == null || markdownToolbarController == null) return;
        int margin = 0;
        if (markdownToolbarController.isShown()) {
            View toolbarView = findViewById(R.id.viewer_markdown_toolbar);
            margin = toolbarView != null ? toolbarView.getHeight() : 0;
            if (margin <= 0) margin = dp(49);
        }
        ViewGroup.LayoutParams params = editorLayout.getLayoutParams();
        if (params instanceof ViewGroup.MarginLayoutParams) {
            ViewGroup.MarginLayoutParams margins = (ViewGroup.MarginLayoutParams) params;
            if (margins.bottomMargin != margin) {
                margins.bottomMargin = margin;
                editorLayout.setLayoutParams(margins);
            }
        }
    }

    String currentCommentKey() {
        String key = DocumentSupport.documentPermissionKey(uri, openedLocalFile);
        if (key == null) {
            if (displayName == null || displayName.isEmpty()) return null;
            return "shared:" + displayName;
        }
        if (documentDataKey != null && !documentDataKey.isEmpty()
                && key.equals(documentDataRawKey)) {
            return documentDataKey;
        }
        return key;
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
    void adoptPdfSession(PdfPreview.Session next) {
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

    void showCompletedInitialTasks() {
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


    void toggleEditor() {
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

    void confirmSaveChanges(Runnable action) {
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

    void discardRelatedImages() {
        documentSessionController.discardRelatedImages();
    }

    private void detachActiveWebViewForSwitch() {
        documentSessionController.detachActiveWebViewForSwitch();
    }

    private HistoryEntry captureHistoryEntry() {
        return documentSessionController.captureHistoryEntry();
    }

    void saveReadingPosition() {
        documentSessionController.saveReadingPosition();
    }

    void restoreSavedReadingPosition() {
        documentSessionController.restoreSavedReadingPosition();
    }

    void schedulePendingScrollRestore() {
        documentSessionController.schedulePendingScrollRestore();
    }

    void onEpubRestoreLayoutReady(final ObservableWebView target) {
        documentSessionController.onEpubRestoreLayoutReady(target);
    }

    int resolveReloadTextTarget(ReloadPosition position, TextView view) {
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

    Prepared prepareBinary(String name, TextLoader.Result result, boolean editable) {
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

    @Override
    public int hostDp(int value) {
        return dp(value);
    }

    @Override
    public int hostColor(int res) {
        return color(res);
    }

    @Override
    public boolean hostDestroyed() {
        return destroyed;
    }

    @Override
    public int hostImeBottomInset() {
        return imeBottomInset;
    }

    @Override
    public void hostCancelPendingToolbarTapToggle() {
        cancelPendingToolbarTapToggle();
    }

    @Override
    public CommentAudioPlayer hostAudioPlayer() {
        return audioPlayer;
    }

    @Override
    public CommentAudioRecorder hostAudioRecorder() {
        return audioRecorder;
    }

    @Override
    public void hostSetAudioRecorder(CommentAudioRecorder recorder) {
        audioRecorder = recorder;
    }

    @Override
    public SyntaxHighlighter.Palette hostPalette() {
        return palette;
    }

    @Override
    public List<DocumentComment> hostComments() {
        return commentController.comments;
    }

    @Override
    public DocumentComment hostFindCommentById(long id) {
        return findCommentById(id);
    }

    @Override
    public PendingCommentEditor hostPendingCommentEditorRestore() {
        return pendingCommentEditorRestore;
    }

    @Override
    public void hostSetPendingCommentEditorRestore(PendingCommentEditor state) {
        pendingCommentEditorRestore = state;
    }

    @Override
    public PendingCommentEditor hostActiveCommentEditor() {
        return activeCommentEditor;
    }

    @Override
    public void hostSetActiveCommentEditor(PendingCommentEditor state) {
        activeCommentEditor = state;
    }

    @Override
    public String hostCommentKey() {
        return currentCommentKey();
    }

    @Override
    public String hostCommentDisplayName() {
        return displayName;
    }

    @Override
    public void hostUpdateCommentOverlays() {
        updateCommentOverlays();
    }

    @Override
    public void hostDeleteCommentAt(int index) {
        deleteCommentAt(index);
    }

    @Override
    public int hostCommentAudioListLimit(View content, View handle, View header,
                                        int headerTopMargin, int inputMinHeight,
                                        int preferredMax) {
        return commentAudioListLimit(content, handle, header, headerTopMargin,
                inputMinHeight, preferredMax);
    }

    @Override
    public void hostVibrateAudioButton() {
        vibrateAudioButton();
    }

    @Override
    public void hostUpdateAnchorContext(DocumentComment comment, int start, int end) {
        commentController.updateCommentAnchorContextFromText(comment, start, end);
    }

    @Override
    public int hostRecordAudioPermissionCode() {
        return REQUEST_RECORD_AUDIO;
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

    void applyCommentEdit(int changeStart, int removed, int added, String newText) {
        commentController.applyCommentEdit(changeStart, removed, added, newText);
    }

    void reconcileComments(String text) {
        commentController.reconcileComments(text);
    }

    void maybeOpenPendingComment() {
        commentController.maybeOpenPendingComment();
    }

    void maybeRestorePendingCommentEditor() {
        commentController.maybeRestorePendingCommentEditor();
    }

    boolean canCommentInPreview() {
        return commentController.canCommentInPreview();
    }

    void requestPreviewComment(ObservableWebView view, ActionMode mode) {
        commentController.requestPreviewComment(view, mode);
    }

    void requestPreviewEditComment(ObservableWebView view, ActionMode mode) {
        commentController.requestPreviewEditComment(view, mode);
    }

    void requestPreviewTranslation(final ObservableWebView view, final ActionMode mode) {
        if (view == null) {
            if (mode != null) mode.finish();
            return;
        }
        view.evaluateJavascript(
                "(function(){try{var s=window.getSelection?window.getSelection():null;"
                        + "return s&&!s.isCollapsed?s.toString():'';}catch(e){return '';}})()",
                value -> {
                    String selected = DocumentSupport.decodeEvaluateString(value);
                    if (mode != null) mode.finish();
                    if (destroyed || selected == null || selected.trim().isEmpty()) return;
                    LocalTranslation.start(this, selected, null);
                });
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

    private boolean usesDocumentPill() {
        if (searchPillOpen || fontSettingsPillOpen || displaySettingsPillOpen) return true;
        if (isPageControlKind()) return false;
        // The TODO preview has its own dedicated bottom pill.
        return !(kind == Kind.TODO && isPreviewActive());
    }

    private void bindDocumentPillButton(ImageButton button, int actionId) {
        if (button == null) return;
        button.setOnClickListener(v -> {
            handleMenuAction(actionId);
            if (actionId != R.id.action_font_settings) updateEditorControls();
        });
    }

    private boolean viewerActionVisible(int actionId) {
        boolean previewActive = isPreviewActive() || isHexEditing();
        if (actionId == R.id.action_find) {
            return loaded != null && !loading
                    && ((kind != Kind.IMAGE) || isHexEditing());
        }
        if (actionId == R.id.action_wrap || actionId == R.id.action_whitespace
                || actionId == R.id.action_line_numbers) {
            return !previewActive;
        }
        if (actionId == R.id.action_syntax) {
            return loaded != null && !loading && !loaded.isBinary()
                    && language != SyntaxHighlighter.Language.PLAIN && !previewActive;
        }
        if (actionId == R.id.action_ocr) {
            return loaded != null && !loading && isPreviewActive()
                    && (kind == Kind.IMAGE || kind == Kind.COMIC);
        }
        if (actionId == R.id.action_font_settings) {
            return loaded != null && !loading
                    && supportsFontSettingsKind();
        }
        if (actionId == R.id.action_external_resources) {
            return loaded != null && !loading && hasExternalReferences
                    && (kind == Kind.MARKDOWN || kind == Kind.HTML)
                    && isPreviewActive();
        }
        if (actionId == R.id.action_storage_access) {
            return loaded != null && (!StorageAccess.hasAccess(this)
                    || (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q
                    && !StorageAccess.hasWriteAccess(this)));
        }
        return actionId == R.id.action_all_comments;
    }

    private void updateDocumentPillAction(ImageButton button, int actionId,
                                          boolean animate, boolean active) {
        if (button == null) return;
        boolean visible = usesDocumentPill() && viewerActionVisible(actionId);
        boolean enabled = visible && loaded != null && !loading && !saving;
        button.setColorFilter(color(active ? R.color.accent : R.color.icon_inactive));
        bubbleIconController.update(button, visible, enabled,
                enabled ? 1f : 0.35f, animate);
    }

    private void updateDocumentPillBounds() {
        if (bubbleScroll == null) return;
        int available = contentArea != null && contentArea.getWidth() > 0
                ? contentArea.getWidth() : WindowSize.width(this);
        bubbleScroll.setMaxWidth(Math.max(dp(120), available - dp(24)));
    }

    private float documentPillHeaderProgress() {
        int full = headerScrollController != null
                ? headerScrollController.headerFullHeight : 0;
        if (full <= 0 && headerView != null) full = measureHeaderFullHeight();
        if (full <= 0) full = dp(56);
        int offset = headerScrollController != null
                ? headerScrollController.headerCollapseOffset : 0;
        return Math.max(0f, Math.min(1f, offset / (float) Math.max(1, full)));
    }

    private float documentPillTranslation(float progress) {
        float height = bubbleContainer != null && bubbleContainer.getHeight() > 0
                ? bubbleContainer.getHeight() : dp(52);
        float lift = documentPillToolbarLift;
        float hiddenDistance = height + dp(18) + dp(2) + Math.abs(lift);
        return lift + hiddenDistance * progress;
    }

    void updateDocumentPillForHeader() {
        if (bubbleContainer == null || destroyed) return;
        if (PillNotifications.isPillOwnedByNotification(bubbleContainer)) return;
        applyDocumentPillPosition();
    }

    private void applyDocumentPillPosition() {
        if (bubbleContainer == null || destroyed) return;
        if (PillNotifications.isPillOwnedByNotification(bubbleContainer)) return;
        if (!documentPillWanted || PillNotifications.isNotificationVisible()) {
            if (bubbleContainer.getVisibility() != View.GONE) {
                bubbleContainer.animate().cancel();
                bubbleContainer.setVisibility(View.GONE);
            }
            return;
        }
        float progress = documentPillHeaderProgress();
        float translation = documentPillTranslation(progress);
        bubbleContainer.setTranslationY(translation);
        if (progress >= 0.999f) {
            bubbleContainer.animate().cancel();
            bubbleContainer.setVisibility(View.GONE);
        } else if (bubbleContainer.getVisibility() != View.VISIBLE) {
            bubbleContainer.setVisibility(View.VISIBLE);
        }
    }

    void updateEditorControls() {
        if (fontSettingsPanelController != null && fontSettingsPanelController.isOpen()
                && (!supportsFontSettingsKind() || loaded == null || loading)) {
            fontSettingsPanelController.hide();
            fontSettingsPillOpen = false;
        }
        if (displaySettingsPanelController != null && displaySettingsPanelController.isOpen()
                && !displaySettingsVisible()) {
            displaySettingsPanelController.hide();
            displaySettingsPillOpen = false;
        }
        boolean dirty = isDirty();
        boolean canUndoNow = canUndo();
        boolean canRedoNow = canRedo();
        boolean showReload = isDocumentChangeDetected() && loaded != null && !loading;
        boolean showMarkdownToolbar = loaded != null && !loading
                && kind == Kind.MARKDOWN && showsTextEditor();
        if (showMarkdownToolbar != markdownToolbarController.isShown()) {
            markdownToolbarController.setVisible(showMarkdownToolbar);
            updateEditorToolbarInset();
            documentPillToolbarLift = showMarkdownToolbar ? -dp(49) : 0f;
            applyTextReadingMetrics();
        }
        updateDocumentPillBounds();
        boolean documentPill = usesDocumentPill();
        boolean wasBubbleVisible = bubbleContainer != null
                && bubbleContainer.getVisibility() == View.VISIBLE;
        boolean bubbleOwned = PillNotifications.isPillOwnedByNotification(bubbleContainer);
        boolean showBubble = documentPill && loaded != null && !loading
                && !bubbleOwned && !PillNotifications.isNotificationVisible();
        documentPillWanted = showBubble;
        float headerProgress = documentPillHeaderProgress();
        boolean pillHiddenByHeader = headerProgress >= 0.999f;
        boolean animateBubbleIcons = wasBubbleVisible && showBubble && !destroyed
                && bubbleContainer != null && bubbleContainer.isAttachedToWindow();
        boolean revealingBubble = false;
        if (bubbleContainer != null && !bubbleOwned) {
            if (showBubble) {
                if (!wasBubbleVisible && !pillHiddenByHeader) {
                    bubbleContainer.setTranslationY(documentPillTranslation(headerProgress));
                    PillNotifications.showActionPillSmoothly(bubbleContainer);
                    revealingBubble = true;
                }
            } else {
                bubbleContainer.animate().cancel();
                bubbleContainer.setVisibility(View.GONE);
            }
        }
        bubbleIconController.update(saveButton, documentPill && dirty,
                !saving && !loading, 1f, animateBubbleIcons);
        bubbleIconController.update(reloadButton, documentPill && showReload,
                showReload && !saving && !loading,
                showReload && !saving && !loading ? 1f : 0.35f, animateBubbleIcons);
        bubbleIconController.update(undoButton, documentPill && canUndoNow,
                canUndoNow && !saving && !loading,
                canUndoNow ? 1f : 0.35f, animateBubbleIcons);
        bubbleIconController.update(redoButton, documentPill && canRedoNow,
                canRedoNow && !saving && !loading,
                canRedoNow ? 1f : 0.35f, animateBubbleIcons);
        updateDocumentPillAction(pillFindButton, R.id.action_find,
                animateBubbleIcons, true);
        if (pillDisplaySettingsButton != null) {
            boolean displayVisible = documentPill && displaySettingsVisible();
            boolean displayEnabled = displayVisible && loaded != null && !loading && !saving;
            pillDisplaySettingsButton.setColorFilter(color(displaySettingsPillOpen
                    ? R.color.accent : R.color.icon_inactive));
            bubbleIconController.update(pillDisplaySettingsButton, displayVisible,
                    displayEnabled, displayEnabled ? 1f : 0.35f, animateBubbleIcons);
        }
        updateDocumentPillAction(pillOcrButton, R.id.action_ocr,
                animateBubbleIcons, true);
        updateDocumentPillAction(pillFontSettingsButton, R.id.action_font_settings,
                animateBubbleIcons, fontSettingsPillOpen);
        if (displaySettingsPanelController != null) {
            displaySettingsPanelController.updateControls();
        }
        if (headingButton != null) {
            boolean previewOutline = (kind == Kind.MARKDOWN || kind == Kind.FB2
                    || kind == Kind.DOCX || kind == Kind.RTF) && isPreviewActive();
            boolean showHeadings = documentPill && loaded != null && !loading
                    && (previewOutline || isCodeDocument())
                    && !imagePreviewController.isShowing();
            headingButton.setColorFilter(color(R.color.accent));
            bubbleIconController.update(headingButton, showHeadings,
                    showHeadings && !saving, 1f, animateBubbleIcons);
        }
        updateDocumentPillAction(pillExternalResourcesButton,
                R.id.action_external_resources, animateBubbleIcons, true);
        updateDocumentPillAction(pillStorageAccessButton,
                R.id.action_storage_access, animateBubbleIcons, true);
        updateDocumentPillAction(pillAllCommentsButton,
                R.id.action_all_comments, animateBubbleIcons, true);
        if (!revealingBubble) applyDocumentPillPosition();
        editor.setEnabled(!loading);
        if (webView != null) {
            webView.setSelectionCommentsEnabled(canCommentInPreview());
            webView.setSelectionEditEnabled(canCommentInPreview() && !commentController.comments.isEmpty());
        }
        overflowButton.setEnabled(!loading);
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

    static boolean onlyTaskStatesDiffer(String before, String after) {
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

    boolean applyMarkdownTaskStates(String text) {
        if (webView == null) return false;
        webView.evaluateJavascript("window.markdownSyncTasks && window.markdownSyncTasks("
                + JSONObject.quote(text) + ")", null);
        return true;
    }

    boolean applyTodoSource(String text) {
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

    private boolean isCodeDocument() {
        if (kind != Kind.TEXT || loaded == null || loaded.isBinary()
                || imagePreviewController.isShowing()) {
            return false;
        }
        return TreeSitterBridge.supports(language);
    }

    private String codeText() {
        if (showsTextEditor() && editor != null && editor.getText() != null) {
            return editor.getText().toString();
        }
        if (contentView != null && contentView.getText() != null) {
            return contentView.getText().toString();
        }
        if (previewText != null) return previewText;
        return loaded == null ? null : loaded.text;
    }

    private int treeSitterLanguageId() {
        int id = TreeSitterBridge.languageId(language);
        if (language == SyntaxHighlighter.Language.TYPESCRIPT && displayName != null
                && displayName.toLowerCase(Locale.US).endsWith(".tsx")) {
            return TreeSitterBridge.LANGUAGE_TSX;
        }
        return id;
    }

    private int currentCodeLine() {
        boolean editingMode = showsTextEditor();
        TextView view = editingMode ? editor : contentView;
        if (view == null) return 1;
        Layout layout = view.getLayout();
        if (layout == null) return 1;
        int scrollY = editingMode ? editorVisualScrollY()
                : (verticalScroll == null ? 0 : verticalScroll.getScrollY());
        int textTop = editingMode ? editorVisualPaddingTop()
                : (horizontalScroll == null ? 0 : horizontalScroll.getTop())
                + contentView.getTop() + contentView.getTotalPaddingTop();
        int line = layout.getLineForVertical(
                Math.max(0, scrollY - textTop + dp(8)));
        return Math.max(1, Math.min(layout.getLineCount(), line + 1));
    }

    private void jumpToCodeLine(int line) {
        if (loaded == null || line <= 0) return;
        boolean editingMode = showsTextEditor();
        TextView view = editingMode ? editor : contentView;
        if (view == null) return;
        Layout layout = view.getLayout();
        if (layout == null) return;
        int lineIndex = Math.max(0, Math.min(layout.getLineCount() - 1, line - 1));
        clearDocumentUserScrollState();
        cancelRestoreScrollAnimation();
        if (editingMode) {
            int targetY = editorVisualPaddingTop() + layout.getLineTop(lineIndex) - dp(8);
            targetY = Math.max(0, Math.min(editorVisualMaxScrollY(), targetY));
            setEditorVisualScrollY(editor.getScrollX(), targetY);
        } else if (verticalScroll != null) {
            int textTop = (horizontalScroll == null ? 0 : horizontalScroll.getTop())
                    + contentView.getTop() + contentView.getTotalPaddingTop();
            int targetY = Math.max(0, textTop + layout.getLineTop(lineIndex) - dp(8));
            verticalScroll.scrollTo(0, targetY);
        }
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
        if (searchPillOpen || fontSettingsPillOpen || displaySettingsPillOpen) return false;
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
            landscape = WindowSize.width(this) > WindowSize.height(this);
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
        openLinkedLocalDocument(file, root, 0, null);
    }

    void openLinkedLocalDocumentAt(final File file, final File root,
                                   final int line, final String symbol) {
        openLinkedLocalDocument(file, root, line, symbol);
    }

    private void openLinkedLocalDocument(final File file, final File root,
                                         final int line, final String symbol) {
        if (saving || loading || isTransitionAnimating()) return;
        Runnable navigate = () -> {
            if (saving || loading || isTransitionAnimating()) return;
            pendingCodeJumpLine = line;
            pendingCodeJumpSymbol = symbol;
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

    void schedulePendingCodeJump() {
        if (pendingCodeJumpLine <= 0) return;
        final int line = pendingCodeJumpLine;
        final String symbol = pendingCodeJumpSymbol;
        pendingCodeJumpLine = 0;
        pendingCodeJumpSymbol = null;
        if (contentView != null) {
            contentView.post(() -> applyPendingCodeJump(line, symbol, 0));
        }
    }

    private void applyPendingCodeJump(final int line, final String symbol, final int attempt) {
        if (destroyed || loaded == null) return;
        TextView target = showsTextEditor() ? editor : contentView;
        if (target == null || target.getLayout() == null) {
            if (attempt < 12 && contentView != null) {
                contentView.postDelayed(
                        () -> applyPendingCodeJump(line, symbol, attempt + 1), 50L);
            }
            return;
        }
        jumpToCodeLine(line);
        if (sourceSymbolController != null && symbol != null && !symbol.isEmpty()) {
            sourceSymbolController.selectSymbolInCurrentDocument(symbol, line);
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

    File relatedLocalDir() {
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
        PopupMenu popup = new PopupMenu(this, anchor);
        popup.setGravity(Gravity.END);
        popup.setForceShowIcon(true);
        popup.getMenuInflater().inflate(R.menu.menu_viewer, popup.getMenu());
        boolean showOtherActions = !usesDocumentPill();
        popup.getMenu().findItem(R.id.action_find)
                .setVisible(showOtherActions
                        && viewerActionVisible(R.id.action_find));
        popup.getMenu().findItem(R.id.action_font_settings)
                .setVisible(showOtherActions
                        && viewerActionVisible(R.id.action_font_settings));
        popup.getMenu().findItem(R.id.action_ocr)
                .setVisible(showOtherActions
                        && viewerActionVisible(R.id.action_ocr))
                .setEnabled(loaded != null && !loading);
        popup.getMenu().findItem(R.id.action_wrap).setChecked(wrap);
        popup.getMenu().findItem(R.id.action_wrap)
                .setVisible(showOtherActions && viewerActionVisible(R.id.action_wrap));
        popup.getMenu().findItem(R.id.action_whitespace).setChecked(showWhitespace);
        popup.getMenu().findItem(R.id.action_whitespace)
                .setVisible(showOtherActions
                        && viewerActionVisible(R.id.action_whitespace));
        popup.getMenu().findItem(R.id.action_line_numbers).setChecked(showLineNumbers);
        popup.getMenu().findItem(R.id.action_line_numbers)
                .setVisible(showOtherActions
                        && viewerActionVisible(R.id.action_line_numbers));
        popup.getMenu().findItem(R.id.action_syntax).setChecked(syntaxEnabled);
        popup.getMenu().findItem(R.id.action_syntax)
                .setVisible(showOtherActions
                        && viewerActionVisible(R.id.action_syntax));
        popup.getMenu().findItem(R.id.action_reload)
                .setVisible(loaded != null && !loading
                        && (uri != null || openedLocalFile != null))
                .setEnabled(loaded != null && !loading && !saving)
                .setTitle(isDocumentChangeDetected()
                        ? R.string.menu_reload_changed : R.string.menu_reload);
        popup.getMenu().findItem(R.id.action_storage_access)
                .setVisible(showOtherActions
                        && viewerActionVisible(R.id.action_storage_access));
        boolean canSave = (savedEditorText != null || draftBytes != null) && !saving;
        popup.getMenu().findItem(R.id.action_save)
                .setVisible(canSave)
                .setEnabled(canSave && isDirty() && !loading);
        popup.getMenu().findItem(R.id.action_save_as)
                .setVisible(canSave);
        popup.getMenu().findItem(R.id.action_external_resources)
                .setVisible(showOtherActions
                        && viewerActionVisible(R.id.action_external_resources));
        popup.getMenu().findItem(R.id.action_all_comments)
                .setVisible(showOtherActions)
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
            toggleFontSettingsPanel();
            return true;
        }
        if (id == R.id.action_ocr) {
            showOcrLanguageDialog();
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
            return editorVisualScrollY();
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

    String withWebHeaderHeightStyle(String html) {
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

    void showHeader() {
        headerScrollController.showHeader();
    }

    void resetHeader() {
        headerScrollController.resetHeader();
    }

    boolean isToolbarAlwaysVisibleKind() {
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
        updateDocumentPillBounds();
        updatePageControlOrientation();
        if (screenRoot != null) screenRoot.requestApplyInsets();
        if (kind == Kind.EPUB && webView != null) {
            webView.postDelayed(this::refreshEpubPageControlFromView, 160L);
        }
    }

    @Override
    public void onMultiWindowModeChanged(boolean isInMultiWindowMode,
                                         Configuration newConfig) {
        super.onMultiWindowModeChanged(isInMultiWindowMode, newConfig);
        resetHeader();
        updateDocumentPillBounds();
        updatePageControlOrientation();
        if (screenRoot != null) screenRoot.requestApplyInsets();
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
        if (searchController != null && searchController.isVisible()
                && (touchAction == MotionEvent.ACTION_DOWN
                || touchAction == MotionEvent.ACTION_UP
                || touchAction == MotionEvent.ACTION_CANCEL)) {
            searchController.logSearchTouch(event, touchAction);
        }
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
            boolean toolbarTapCandidate = event.getPointerCount() == 1
                    && canToggleToolbarByTap()
                    && isTouchOnDocumentArea(event);
            headerScrollController.beginToolbarTapCandidate(toolbarTapCandidate,
                    SystemClock.uptimeMillis(), event.getX(), event.getY());
        } else if (headerScrollController.toolbarTapCandidate && touchAction == MotionEvent.ACTION_MOVE) {
            int tapSlop = ViewConfiguration.get(this).getScaledTouchSlop();
            if (event.getPointerCount() > 1
                    || Math.abs(event.getX() - headerScrollController.toolbarTapDownX) > tapSlop
                    || Math.abs(event.getY() - headerScrollController.toolbarTapDownY) > tapSlop) {
                headerScrollController.cancelToolbarTapCandidate();
            }
        } else if (touchAction == MotionEvent.ACTION_POINTER_DOWN) {
            headerScrollController.cancelToolbarTapCandidate();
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
            if (headerScrollController.toolbarTapCandidate) {
                boolean validTap = now - headerScrollController.toolbarTapDownTime <= 350L
                        && Math.abs(event.getX() - headerScrollController.toolbarTapDownX) <= slop
                        && Math.abs(event.getY() - headerScrollController.toolbarTapDownY) <= slop;
                if (validTap) {
                    if (headerScrollController.registerToolbarTapUp(
                            now, event.getX(), event.getY())) {
                        scheduleToolbarTapToggle();
                    }
                } else {
                    headerScrollController.cancelToolbarTapCandidate();
                }
            }
            headerScrollController.toolbarTapCandidate = false;
        } else if (touchAction == MotionEvent.ACTION_CANCEL) {
            headerScrollController.cancelToolbarTapCandidate();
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

    void applyFontSize() {
        presentationController.applyFontSize();
    }
    ImageView buildFontSnapshotView(Bitmap bitmap) {
        return presentationController.buildFontSnapshotView(bitmap);
    }
    Bitmap captureContentBitmapSoftware() {
        return presentationController.captureContentBitmapSoftware();
    }
    void captureContentBitmapAsync(final PresentationController.ContentSnapshotCallback callback) {
        presentationController.captureContentBitmapAsync(callback);
    }
    void showFontSnapshot(Bitmap bitmap) {
        presentationController.showFontSnapshot(bitmap);
    }
    void clearFontSnapshot() {
        presentationController.clearFontSnapshot();
    }
    void scheduleFontSnapshotReveal() {
        presentationController.scheduleFontSnapshotReveal();
    }
    void applyFontSettingsWithAnchor() {
        presentationController.applyFontSettingsWithAnchor();
    }
    void performFontSettingsWithAnchor() {
        presentationController.performFontSettingsWithAnchor();
    }
    Typeface monospaceTypeface() {
        return presentationController.monospaceTypeface();
    }
    void applyFontSettings() {
        presentationController.applyFontSettings();
    }
    void applyTextReadingMetrics() {
        presentationController.applyTextReadingMetrics();
    }
    boolean isReadingPreviewKind() {
        return presentationController.isReadingPreviewKind();
    }
    String cssFontFamily() {
        return presentationController.cssFontFamily();
    }
    String buildWebFontSettingsScript(boolean reading) {
        return presentationController.buildWebFontSettingsScript(reading);
    }
    void applyWebFontSettings() {
        presentationController.applyWebFontSettings();
    }
    void applyWebTextZoom() {
        presentationController.applyWebTextZoom();
    }
    void captureFirstVisibleTextLineAnchor() {
        presentationController.captureFirstVisibleTextLineAnchor();
    }
    void restoreFirstVisibleTextLineAnchor() {
        presentationController.restoreFirstVisibleTextLineAnchor();
    }
    void restoreTextAnchor() {
        presentationController.restoreTextAnchor();
    }
    void capturePreviewAnchor(float focusScreenX, float focusScreenY) {
        presentationController.capturePreviewAnchor(focusScreenX, focusScreenY);
    }
    void restorePreviewAnchor() {
        presentationController.restorePreviewAnchor();
    }
    void schedulePreviewScrollRestore() {
        presentationController.schedulePreviewScrollRestore();
    }
    static float clamp(float value, float min, float max) {
        return PresentationController.clamp(value, min, max);
    }
    void applyWrap() {
        presentationController.applyWrap();
    }
    void applyWhitespace() {
        presentationController.applyWhitespace();
    }
    void applyLineNumbers() {
        presentationController.applyLineNumbers();
    }
    boolean isImeVisible() {
        return presentationController.isImeVisible();
    }
    void requestEditorKeyboard() {
        presentationController.requestEditorKeyboard();
    }
    boolean isDirty() {
        return presentationController.isDirty();
    }
    void scheduleEditorHighlight() {
        presentationController.scheduleEditorHighlight();
    }
    void applyEditorHighlight(CharSequence highlighted) {
        presentationController.applyEditorHighlight(highlighted);
    }

    void bind(TextLoader.Result result, SyntaxHighlighter.Language detected, CharSequence highlighted, Kind newKind, String html, boolean editable, boolean preserveState, PdfPreview.Session previewSession, File resourceRoot, int comicPageCount, int comicPage, List<File> comicPageFiles, String contentHash, String resolvedDocumentKey) {
        documentBindingController.bind(result, detected, highlighted, newKind, html, editable, preserveState, previewSession, resourceRoot, comicPageCount, comicPage, comicPageFiles, contentHash, resolvedDocumentKey);
    }
    void renderContent(boolean resetScroll) {
        documentBindingController.renderContent(resetScroll);
    }
    boolean isNetworkAllowed() {
        return documentBindingController.isNetworkAllowed();
    }
    boolean isPreviewActive() {
        return documentBindingController.isPreviewActive();
    }
    boolean isHexEditing() {
        return documentBindingController.isHexEditing();
    }
    boolean showsTextEditor() {
        return documentBindingController.showsTextEditor();
    }
    void vibrateAudioButton() {
        documentBindingController.vibrateAudioButton();
    }
    void cancelWebViewTouch(MotionEvent event) {
        MotionEvent cancel = MotionEvent.obtain(event);
        cancel.setAction(MotionEvent.ACTION_CANCEL);
        super.dispatchTouchEvent(cancel);
        cancel.recycle();
    }
    boolean isDotPreview() {
        return documentBindingController.isDotPreview();
    }
    void updateHeader() {
        documentBindingController.updateHeader();
    }
    boolean canToggleMode() {
        return documentBindingController.canToggleMode();
    }
    CharSequence buildSubtitle(TextLoader.Result result) {
        return documentBindingController.buildSubtitle(result);
    }
    void showError(String message) {
        pendingCodeJumpLine = 0;
        pendingCodeJumpSymbol = null;
        documentBindingController.showError(message);
    }

    void requestReload() {
        scrollPositionController.requestReload();
    }
    ScrollState captureReloadScrollState() {
        return scrollPositionController.captureReloadScrollState();
    }
    ReloadPosition captureReloadPosition(ScrollState fallback, String webAnchorJson) {
        return scrollPositionController.captureReloadPosition(fallback, webAnchorJson);
    }
    void logEpubDiagnostics(final ObservableWebView target, final String stage, final int generation) {
        scrollPositionController.logEpubDiagnostics(target, stage, generation);
    }
    void logEpubScroll(ObservableWebView view, int scrollY) {
        scrollPositionController.logEpubScroll(view, scrollY);
    }
    static int savedPdfPageForOpen(Context context, Uri target, File localFile) {
        return ScrollPositionController.savedPdfPageForOpen(context, target, localFile);
    }
    void prewarmPdfPage(int page) {
        scrollPositionController.prewarmPdfPage(page);
    }
    void ensureEditorInitialized() {
        scrollPositionController.ensureEditorInitialized();
    }
    void clearHistory() {
        scrollPositionController.clearHistory();
    }
    ScrollState captureScrollState() {
        return scrollPositionController.captureScrollState();
    }
    static int restoreScrollDuration(int distance) {
        return ScrollPositionController.restoreScrollDuration(distance);
    }
    void applyRestoreScroll(int mode, int x, int y) {
        scrollPositionController.applyRestoreScroll(mode, x, y);
    }
    void animateRestoreScroll(final ScrollState target, int duration) {
        scrollPositionController.animateRestoreScroll(target, duration);
    }
    void cancelEpubPageScrollAnimation() {
        scrollPositionController.cancelEpubPageScrollAnimation();
    }
    void cancelRestoreScrollAnimation() {
        scrollPositionController.cancelRestoreScrollAnimation();
    }
    void scheduleSmoothRestoreScroll(final ScrollState state, final int attempts, final int generation) {
        scrollPositionController.scheduleSmoothRestoreScroll(state, attempts, generation);
    }
    void restoreScrollState(final ScrollState state) {
        scrollPositionController.restoreScrollState(state);
    }
    void restoreScrollState(final ScrollState state, final boolean smooth) {
        scrollPositionController.restoreScrollState(state, smooth);
    }
    boolean isLargeDocument() {
        return scrollPositionController.isLargeDocument();
    }
    void applyWebInstantScrollFlag() {
        scrollPositionController.applyWebInstantScrollFlag();
    }
    void applyScrollStateInstant(final ScrollState state) {
        scrollPositionController.applyScrollStateInstant(state);
    }
    void applyReloadTextAnchorInstant(final ReloadPosition position, final TextView view) {
        scrollPositionController.applyReloadTextAnchorInstant(position, view);
    }
    void scrollDocumentToTop() {
        scrollPositionController.scrollDocumentToTop();
    }

    boolean canUndo() {
        return editorHistoryController.canUndo();
    }
    boolean canRedo() {
        return editorHistoryController.canRedo();
    }
    void applyTextOrHexHistory(boolean undo) {
        editorHistoryController.applyTextOrHexHistory(undo);
    }
    void applyTextHistory(boolean undo) {
        editorHistoryController.applyTextHistory(undo);
    }
    void applyHexHistory(boolean undo) {
        editorHistoryController.applyHexHistory(undo);
    }
    boolean syncTextHistoryToPreview() {
        return editorHistoryController.syncTextHistoryToPreview();
    }
    void showFileChangedDialog() {
        editorHistoryController.showFileChangedDialog();
    }
    void revertChanges() {
        editorHistoryController.revertChanges();
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        if (ocrController != null) ocrController.destroy();
        cancelScreenTransition();
        cancelRestoreScrollAnimation();
        clearFontSnapshot();
        fontSnapshotToken++;
        if (editorModeController != null) editorModeController.cancelEditorFling();
        if (contentArea != null) {
            contentArea.removeCallbacks(processingProgressPoller);
            contentArea.removeCallbacks(pdfSelectionExtractionResume);
            contentArea.removeCallbacks(pdfTextUiRunnable);
            contentArea.removeCallbacks(pdfTextRefreshRunnable);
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
