package com.markoutte.textviewer;

import android.annotation.TargetApi;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.app.PendingIntent;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.LabeledIntent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Icon;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Process;
import android.os.SystemClock;
import android.os.storage.StorageManager;
import android.os.storage.StorageVolume;
import android.service.chooser.ChooserAction;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.transition.ChangeBounds;
import android.transition.Fade;
import android.transition.Transition;
import android.transition.TransitionManager;
import android.transition.TransitionSet;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsAnimation;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.view.animation.PathInterpolator;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Main screen with four swipeable pages: recent documents, RSS, footnotes and about. */
public class MainActivity extends Activity {

    private static final int REQUEST_OPEN_DOCUMENT = 1001;
    private static final int REQUEST_IMPORT_OPML = 1002;
    private static final String HOME_PREFS = "home_screen";
    private static final String KEY_SELECTED_PAGE = "selected_page";
    private static final String KEY_PAGE_ORDER_V2 = "page_order_v2";
    private static final String KEY_PAGE_ORDER_V3 = "page_order_v3";
    private static final String KEY_PAGE_ORDER_V4 = "page_order_v4";
    private static final String KEY_PAGE_ORDER_V5 = "page_order_v5";
    private static final int PAGE_RECENT = 0;
    private static final int PAGE_RSS = 1;
    private static final int PAGE_COMMENTS = 2;
    private static final int PAGE_ABOUT = 3;
    private static final int PAGE_COUNT = 4;

    private static final class ExportRow {
        final CommentStore.DocumentComments document;
        final DocumentComment comment;

        ExportRow(CommentStore.DocumentComments document, DocumentComment comment) {
            this.document = document;
            this.comment = comment;
        }
    }

    private HomePager pager;
    private PageDotsView pageDots;
    private LinearLayout commentsList;
    private ScrollView commentsScroll;
    private ScrollView recentScroll;
    private ScrollView aboutScroll;
    private View commentsToolbar;
    private View recentToolbar;
    private View aboutToolbar;
    private View recentActionPill;
    private TextView appInfo;
    private View commentsPillOverlay;
    private LinearLayout commentsActionPill;
    private LinearLayout rssList;
    private PullRefreshScrollView rssScroll;
    private View rssToolbar;
    private TextView rssStatus;
    private ImageButton rssAddButton;
    private ImageButton rssAddPageButton;
    private ImageButton rssImportButton;
    private ImageButton rssSummaryButton;
    private boolean rssRefreshing;
    private final RssSummarizer.Listener rssSummaryListener = () -> {
        if (!isFinishing() && !isDestroyed()) refreshRssList();
    };
    private ImageButton commentsSelectButton;
    private ImageButton commentsExportButton;
    private ImageButton commentsSearchButton;
    private ImageButton commentsDeleteButton;
    private EditText commentsSearchInput;
    private boolean commentsSearchActive;
    private boolean commentsSelectMode;
    private boolean updatingCommentsSearchField;
    private boolean commentsSuppressScroll;
    private String commentsQuery = "";
    private final Set<Long> selectedCommentIds = new HashSet<>();
    private int commentsSavedScrollY;
    private float commentsImeLift;
    private boolean commentsExporting;
    private View[] pageHeaders;
    private View[] bottomChromes;
    private ScrollView[] pageScrolls;
    private final int[] headerFullHeights = new int[PAGE_COUNT];
    private final int[] lastScrollY = new int[PAGE_COUNT];
    private final float[] chromeProgress = new float[PAGE_COUNT];
    private final float[] pagerPillDistance = new float[PAGE_COUNT];
    private int currentPage = PAGE_RECENT;
    private int nearestPage = PAGE_RECENT;

    void onBeforePillNotification() {
        showPageChrome(currentPage);
    }

    void updateActionPillForNotification() {
        boolean active = PillNotifications.isNotificationVisible();
        if (!active) applyBottomTranslation(currentPage);
        if (bottomChromes == null) return;
        for (View bottom : bottomChromes) {
            if (bottom == null) continue;
            boolean owned = PillNotifications.isPillOwnedByNotification(bottom);
            if (active) {
                if (!owned) {
                    bottom.animate().cancel();
                    bottom.setVisibility(View.INVISIBLE);
                    bottom.setAlpha(1f);
                }
            } else {
                PillNotifications.showActionPillSmoothly(bottom);
            }
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        AppLog.init(getApplicationContext());
        RecentFiles.ensureHashesAsync(getApplicationContext());
        AppShortcuts.clearDynamicShortcuts(this);
        AppLog.log("UI", "MainActivity.onCreate");
        setTheme(ThemeUtil.isNight(this) ? R.style.AppTheme_Dark : R.style.AppTheme_Light);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        setupHome();
        setupHomeImeInsets();
        pager.setCurrentPage(PAGE_RECENT, false);
        updatePillPagerOffsets(PAGE_RECENT);
    }

    @Override
    public void onConfigurationChanged(android.content.res.Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (pager != null) pager.requestLayout();
        resetScrollTracking(currentPage);
        if (bottomChromes != null) {
            for (int i = 0; i < bottomChromes.length; i++) {
                applyBottomTranslation(i);
            }
        }
        View rootView = findViewById(R.id.home_root);
        if (rootView != null) rootView.requestApplyInsets();
    }

    private void setupHome() {
        pager = findViewById(R.id.home_pager);
        pageDots = findViewById(R.id.home_page_dots);
        commentsList = findViewById(R.id.all_comments_list);
        commentsScroll = findViewById(R.id.comments_scroll);
        rssList = findViewById(R.id.rss_list);
        rssScroll = findViewById(R.id.rss_scroll);
        rssToolbar = findViewById(R.id.rss_toolbar_container);
        rssStatus = findViewById(R.id.rss_status);
        rssAddButton = findViewById(R.id.rss_add);
        rssAddPageButton = findViewById(R.id.rss_add_page);
        rssImportButton = findViewById(R.id.rss_import);
        rssSummaryButton = findViewById(R.id.rss_summary);
        updateRssSummaryButton();
        rssSummaryButton.setOnClickListener(v -> showRssSummaryDialog());
        rssAddButton.setOnClickListener(v -> showAddSubscriptionDialog());
        if (rssAddPageButton != null) {
            rssAddPageButton.setOnClickListener(v -> showAddPageDialog());
        }
        rssImportButton.setOnClickListener(v -> pickOpmlFile());
        rssScroll.setOnRefreshListener(this::refreshRssFeeds);
        rssScroll.setOnRefreshCancelListener(() -> RssFetcher.cancelRefresh());
        recentScroll = findViewById(R.id.recent_files_scroll);
        aboutScroll = findViewById(R.id.about_scroll);
        commentsToolbar = findViewById(R.id.comments_toolbar_container);
        recentToolbar = findViewById(R.id.recent_toolbar_container);
        aboutToolbar = findViewById(R.id.about_toolbar_container);
        recentActionPill = findViewById(R.id.recent_action_pill);
        appInfo = findViewById(R.id.app_info);
        commentsPillOverlay = findViewById(R.id.comments_pill_overlay);
        commentsActionPill = findViewById(R.id.comments_action_pill);
        commentsSelectButton = findViewById(R.id.comments_select);
        commentsExportButton = findViewById(R.id.comments_export);
        commentsSearchButton = findViewById(R.id.comments_search);
        commentsDeleteButton = findViewById(R.id.comments_delete_selected);
        commentsSearchInput = findViewById(R.id.comments_search_input);
        commentsSearchButton.setOnClickListener(v -> {
            if (commentsSearchActive) closeCommentsSearch();
            else openCommentsSearch();
        });
        commentsSelectButton.setOnClickListener(v -> enterCommentsSelectMode());
        commentsExportButton.setOnClickListener(v -> exportComments());
        commentsDeleteButton.setOnClickListener(v -> confirmDeleteSelectedComments());
        commentsSearchInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                if (updatingCommentsSearchField) return;
                commentsQuery = s == null ? "" : s.toString().trim();
                refreshCommentsList();
                if (commentsScroll != null) commentsScroll.scrollTo(0, 0);
                lastScrollY[PAGE_COMMENTS] = 0;
            }
        });
        updateCommentsDeleteButton();
        buildAboutOptions();
        View openFolder = findViewById(R.id.recent_open_folder);
        openFolder.setOnClickListener(v -> pickFile());
        View newDocument = findViewById(R.id.recent_new_document);
        newDocument.setOnClickListener(v -> NewDocument.startNew(this));
        View openRss = findViewById(R.id.recent_open_rss);
        if (openRss != null) openRss.setOnClickListener(v -> showMainPage(PAGE_RSS));
        View openComments = findViewById(R.id.recent_open_comments);
        if (openComments != null) openComments.setOnClickListener(v -> showMainPage(PAGE_COMMENTS));
        View openAbout = findViewById(R.id.recent_open_about);
        if (openAbout != null) openAbout.setOnClickListener(v -> showMainPage(PAGE_ABOUT));
        View rssBack = findViewById(R.id.rss_back);
        if (rssBack != null) rssBack.setOnClickListener(v -> showMainPage(PAGE_RECENT));
        View commentsBack = findViewById(R.id.comments_page_back);
        if (commentsBack != null) commentsBack.setOnClickListener(v -> showMainPage(PAGE_RECENT));
        View aboutBack = findViewById(R.id.about_back);
        if (aboutBack != null) aboutBack.setOnClickListener(v -> showMainPage(PAGE_RECENT));
        pager.setPagingEnabled(false);
        appInfo.setText(getString(R.string.app_info, BuildConfig.VERSION_NAME,
                BuildConfig.VERSION_CODE, BuildConfig.BUILD_TIME));
        pageHeaders = new View[]{recentToolbar, rssToolbar,
                commentsToolbar, aboutToolbar};
        bottomChromes = new View[]{recentActionPill,
                null, commentsActionPill, null};
        pageScrolls = new ScrollView[]{recentScroll,
                rssScroll, commentsScroll, aboutScroll};
        if (pageDots != null) pageDots.setPageCount(PAGE_COUNT);
        for (int i = 0; i < PAGE_COUNT; i++) {
            final int page = i;
            ScrollView scrollView = pageScrolls[page];
            if (scrollView != null) {
                scrollView.getViewTreeObserver().addOnScrollChangedListener(
                        () -> onPageListScrolled(page));
            }
        }
        pager.setOnPageChangeListener(new HomePager.OnPageChangeListener() {
            @Override
            public void onPageSelected(int position) {
                onHomePageSelected(position);
            }

            @Override
            public void onPageScrolled(float position) {
                onHomePageScrolled(position);
            }
        });
    }

    private void showMainPage(int page) {
        if (pager == null || page == currentPage) return;
        pager.setCurrentPagePush(page);
    }

    private int loadSelectedPage() {
        SharedPreferences prefs = getSharedPreferences(HOME_PREFS, Context.MODE_PRIVATE);
        if (!prefs.getBoolean(KEY_PAGE_ORDER_V2, false)) {
            if (prefs.contains(KEY_SELECTED_PAGE)) {
                int old = Math.max(0, Math.min(PAGE_COUNT - 1,
                        prefs.getInt(KEY_SELECTED_PAGE, 0)));
                int mapped = old == 0 ? 1
                        : (old == 1 ? 2
                        : (old == 2 ? 0 : 3));
                prefs.edit().putInt(KEY_SELECTED_PAGE, mapped)
                        .putBoolean(KEY_PAGE_ORDER_V2, true).apply();
            } else {
                prefs.edit().putBoolean(KEY_PAGE_ORDER_V2, true).apply();
            }
        }
        if (!prefs.getBoolean(KEY_PAGE_ORDER_V3, false)) {
            int old = prefs.getInt(KEY_SELECTED_PAGE, PAGE_RECENT);
            int mapped = old == 0 ? 0
                    : (old == 1 ? 1
                    : (old == 2 ? 2 : 4));
            prefs.edit().putInt(KEY_SELECTED_PAGE, mapped)
                    .putBoolean(KEY_PAGE_ORDER_V3, true).apply();
        }
        if (!prefs.getBoolean(KEY_PAGE_ORDER_V4, false)) {
            int old = prefs.getInt(KEY_SELECTED_PAGE, 0);
            int mapped = old == 0 ? 0
                    : (old == 1 ? 1
                    : (old == 2 ? 3
                    : (old == 3 ? 2 : 4)));
            prefs.edit().putInt(KEY_SELECTED_PAGE, mapped)
                    .putBoolean(KEY_PAGE_ORDER_V4, true).apply();
        }
        if (!prefs.getBoolean(KEY_PAGE_ORDER_V5, false)) {
            int old = prefs.getInt(KEY_SELECTED_PAGE, PAGE_RECENT);
            int mapped = old <= 1 ? PAGE_RECENT
                    : (old == 2 ? PAGE_RSS
                    : (old == 3 ? PAGE_COMMENTS : PAGE_ABOUT));
            prefs.edit().putInt(KEY_SELECTED_PAGE, mapped)
                    .putBoolean(KEY_PAGE_ORDER_V5, true).apply();
        }
        int page = prefs.getInt(KEY_SELECTED_PAGE, PAGE_RECENT);
        return Math.max(0, Math.min(PAGE_COUNT - 1, page));
    }

    private void saveSelectedPage(int page) {
        getSharedPreferences(HOME_PREFS, Context.MODE_PRIVATE)
                .edit().putInt(KEY_SELECTED_PAGE, page).apply();
    }

    private void onHomePageSelected(int position) {
        int page = Math.max(0, Math.min(PAGE_COUNT - 1, position));
        currentPage = page;
        nearestPage = page;
        if (page != PAGE_COMMENTS && commentsSelectMode) {
            commentsSelectMode = false;
            selectedCommentIds.clear();
            applyCommentsPillMode();
        }
        if (pageDots != null) pageDots.setSelectedPage(page);
        saveSelectedPage(page);
        showPageChrome(page);
        resetScrollTracking(page);
        if (page == PAGE_COMMENTS) {
            refreshCommentsList();
            resetScrollTracking(page);
        } else if (page == PAGE_RECENT) {
            refreshRecentFiles();
            resetScrollTracking(page);
        } else if (page == PAGE_RSS) {
            refreshRssList();
            resetScrollTracking(page);
        }
        applyBottomTranslation(PAGE_COMMENTS);
        applyBottomTranslation(PAGE_RECENT);
        applyBottomTranslation(PAGE_RSS);
        applyBottomTranslation(PAGE_ABOUT);
    }

    private void onHomePageScrolled(float position) {
        updatePillPagerOffsets(position);
        int nearest = Math.max(0, Math.min(PAGE_COUNT - 1, Math.round(position)));
        if (nearest != nearestPage) {
            nearestPage = nearest;
            showPageChrome(nearest);
            resetScrollTracking(nearest);
        }
    }

    private void updatePillPagerOffsets(float position) {
        pagerPillDistance[PAGE_COMMENTS] = Math.max(0f,
                Math.min(1f, Math.abs(position - PAGE_COMMENTS)));
        pagerPillDistance[PAGE_RECENT] = Math.max(0f,
                Math.min(1f, Math.abs(position - PAGE_RECENT)));
        pagerPillDistance[PAGE_RSS] = Math.max(0f,
                Math.min(1f, Math.abs(position - PAGE_RSS)));
        pagerPillDistance[PAGE_ABOUT] = Math.max(0f,
                Math.min(1f, Math.abs(position - PAGE_ABOUT)));
        applyBottomTranslation(PAGE_COMMENTS);
        applyBottomTranslation(PAGE_RECENT);
        applyBottomTranslation(PAGE_RSS);
        applyBottomTranslation(PAGE_ABOUT);
    }

    private void onPageListScrolled(int page) {
        ScrollView scrollView = pageScrolls == null ? null : pageScrolls[page];
        if (scrollView == null) return;
        int y = scrollView.getScrollY();
        int dy = y - lastScrollY[page];
        lastScrollY[page] = y;
        if (page != currentPage) return;
        if (page == PAGE_COMMENTS
                && (commentsSearchActive || commentsSelectMode || commentsSuppressScroll)) {
            return;
        }
        if (y <= 0) {
            setChromeProgress(page, 0f);
            return;
        }
        if (dy == 0) return;
        float travel = chromeHideTravel(page);
        if (travel <= 0f) travel = Math.max(1, dp(56));
        setChromeProgress(page, chromeProgress[page] + dy / travel);
    }

    private void resetScrollTracking(int page) {
        ScrollView scrollView = pageScrolls == null ? null : pageScrolls[page];
        lastScrollY[page] = scrollView == null ? 0 : scrollView.getScrollY();
    }

    private void showPageChrome(int page) {
        setChromeProgress(page, 0f);
        applyBottomTranslation(page);
    }

    private void setChromeProgress(int page, float progress) {
        float clamped = Math.max(0f, Math.min(1f, progress));
        if (Math.abs(chromeProgress[page] - clamped) < 0.0001f) return;
        chromeProgress[page] = clamped;
        applyChrome(page);
    }

    private void applyChrome(int page) {
        View header = pageHeaders == null ? null : pageHeaders[page];
        if (header != null) {
            float progress = chromeProgress[page];
            header.setVisibility(View.VISIBLE);
            header.setTranslationY(-progress * headerFullHeight(page));
        }
        applyBottomTranslation(page);
    }

    private int headerFullHeight(int page) {
        View header = pageHeaders == null ? null : pageHeaders[page];
        if (headerFullHeights[page] <= 0 && header != null) {
            int height = header.getHeight();
            if (height > 0) headerFullHeights[page] = height;
        }
        if (headerFullHeights[page] > 0) return headerFullHeights[page];
        return dp(52);
    }

    private float chromeHideTravel(int page) {
        if (bottomChromes != null && bottomChromes[page] != null) {
            return bottomSlideDistance(page);
        }
        return headerFullHeight(page);
    }

    private void applyBottomTranslation(int page) {
        View bottom = bottomChromes == null ? null : bottomChromes[page];
        if (bottom == null || PillNotifications.isForegroundHiddenPill(bottom)) return;
        float distance = Math.max(chromeProgress[page], pagerPillDistance[page]);
        float slide = bottomSlideDistance(page);
        if (page == PAGE_COMMENTS) {
            bottom.setTranslationY(distance * slide + commentsImeLift);
        } else {
            bottom.setTranslationY(distance * slide);
        }
    }

    private float bottomSlideDistance(int page) {
        View bottom = bottomChromes == null ? null : bottomChromes[page];
        int height = bottom != null && bottom.getHeight() > 0
                ? bottom.getHeight() : dp(56);
        return height + dp(40);
    }

    @TargetApi(Build.VERSION_CODES.R)
    private void setupHomeImeInsets() {
        Window window = getWindow();
        if (window != null) {
            window.setDecorFitsSystemWindows(false);
            window.addFlags(WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN);
            WindowManager.LayoutParams params = window.getAttributes();
            params.layoutInDisplayCutoutMode = WindowManager.LayoutParams
                    .LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
            window.setAttributes(params);
            window.setStatusBarColor(Color.TRANSPARENT);
            window.setNavigationBarColor(Color.TRANSPARENT);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                window.setNavigationBarContrastEnforced(false);
            }
            WindowInsetsController controller = window.getInsetsController();
            if (controller != null) {
                int mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                        | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                controller.setSystemBarsAppearance(ThemeUtil.isNight(this) ? 0 : mask, mask);
            }
        }
        View rootView = findViewById(R.id.home_root);
        if (rootView == null) return;
        if (rootView instanceof ViewGroup) {
            ViewGroup rootGroup = (ViewGroup) rootView;
            rootGroup.setClipChildren(false);
            rootGroup.setClipToPadding(false);
        }
        rootView.setOnApplyWindowInsetsListener((v, insets) -> {
            Insets bars = insets.getInsets(WindowInsets.Type.systemBars()
                    | WindowInsets.Type.displayCutout());
            v.setPadding(0, 0, 0, 0);
            if (pager != null) {
                pager.setPageInsets(bars.left, bars.top, bars.right, bars.bottom);
                pager.setScrimInsets(bars.left, bars.top, bars.right, bars.bottom);
            }
            updateCommentsImeLift(insets.getInsets(WindowInsets.Type.ime()).bottom,
                    bars.bottom);
            return insets;
        });
        rootView.setWindowInsetsAnimationCallback(
                new WindowInsetsAnimation.Callback(
                        WindowInsetsAnimation.Callback.DISPATCH_MODE_STOP) {
                    @Override
                    public WindowInsets onProgress(WindowInsets insets,
                                                   List<WindowInsetsAnimation> runningAnimations) {
                        Insets bars = insets.getInsets(WindowInsets.Type.systemBars()
                                | WindowInsets.Type.displayCutout());
                        updateCommentsImeLift(
                                insets.getInsets(WindowInsets.Type.ime()).bottom,
                                bars.bottom);
                        return insets;
                    }
                });
        rootView.requestApplyInsets();
    }

    private void updateCommentsImeLift(int imeBottom, int systemBarBottom) {
        commentsImeLift = -Math.max(0, imeBottom - systemBarBottom);
        applyBottomTranslation(PAGE_COMMENTS);
    }

    private void updatePagingEnabled() {
        if (pager != null) pager.setPagingEnabled(false);
    }

    private void refreshCommentsList() {
        if (commentsList == null) return;
        AllCommentsActivity.refreshComments(this, commentsList, commentsQuery,
                new AllCommentsActivity.SelectionListener() {
                    @Override
                    public boolean isSelectionMode() {
                        return commentsSelectMode;
                    }

                    @Override
                    public boolean isSelected(long commentId) {
                        return selectedCommentIds.contains(commentId);
                    }

                    @Override
                    public void onSelectionChanged(long commentId, boolean selected) {
                        if (selected) selectedCommentIds.add(commentId);
                        else selectedCommentIds.remove(commentId);
                        updateCommentsDeleteButton();
                    }

                    @Override
                    public void onLongPress(long commentId) {
                        if (commentsSelectMode) exitCommentsSelectMode();
                        else enterCommentsSelectMode(commentId);
                    }
                });
    }

    private void updateCommentsDeleteButton() {
        if (commentsDeleteButton == null) return;
        boolean hasSelection = !selectedCommentIds.isEmpty();
        commentsDeleteButton.setEnabled(hasSelection);
        commentsDeleteButton.setAlpha(hasSelection ? 1f : 0.35f);
    }

    private void enterCommentsSelectMode() {
        enterCommentsSelectMode(-1);
    }

    private void enterCommentsSelectMode(long initialCommentId) {
        if (!commentsSelectMode) {
            commentsSelectMode = true;
            selectedCommentIds.clear();
            showPageChrome(PAGE_COMMENTS);
            applyCommentsPillMode();
        }
        if (initialCommentId >= 0) selectedCommentIds.add(initialCommentId);
        refreshCommentsList();
        resetScrollTracking(PAGE_COMMENTS);
        updateCommentsDeleteButton();
    }

    private void exitCommentsSelectMode() {
        if (!commentsSelectMode) return;
        commentsSelectMode = false;
        selectedCommentIds.clear();
        applyCommentsPillMode();
        updateCommentsDeleteButton();
        AllCommentsActivity.animateSelectionOut(commentsList, () -> {
            if (!commentsSelectMode) refreshCommentsList();
        });
    }

    private void confirmDeleteSelectedComments() {
        if (selectedCommentIds.isEmpty()) return;
        final int count = selectedCommentIds.size();
        new AlertDialog.Builder(this)
                .setTitle(R.string.delete_comment)
                .setMessage(getString(R.string.comments_delete_selected_confirm, count))
                .setPositiveButton(R.string.delete_comment, (dialog, which) -> {
                    List<Long> ids = new ArrayList<>(selectedCommentIds);
                    for (Long id : ids) CommentStore.deleteComment(this, id);
                    selectedCommentIds.clear();
                    commentsSelectMode = false;
                    applyCommentsPillMode();
                    refreshCommentsList();
                    updateCommentsDeleteButton();
                    resetScrollTracking(PAGE_COMMENTS);
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void exportComments() {
        if (commentsExporting) return;
        commentsExporting = true;
        final Context appContext = getApplicationContext();
        AppExecutors.io().execute(() -> {
            File file = null;
            boolean empty = false;
            try {
                List<CommentStore.DocumentComments> documents =
                        CommentStore.loadAll(appContext);
                String markdown = buildCommentsMarkdown(appContext, documents);
                if (markdown == null) {
                    empty = true;
                } else {
                    file = writeCommentsMarkdown(appContext, markdown);
                }
            } catch (Exception e) {
                AppLog.log("COMMENTS", "export failed: " + e);
            }
            final File result = file;
            final boolean isEmpty = empty;
            runOnUiThread(() -> {
                commentsExporting = false;
                if (isFinishing() || isDestroyed()) return;
                if (isEmpty) {
                    PillNotifications.makeText(this, R.string.comments_export_empty,
                            PillNotifications.LENGTH_SHORT).show();
                    return;
                }
                if (result == null || !result.isFile()) {
                    PillNotifications.makeText(this, R.string.comments_export_failed,
                            PillNotifications.LENGTH_SHORT).show();
                    return;
                }
                shareCommentsMarkdown(result);
            });
        });
    }

    private String buildCommentsMarkdown(Context context,
                                         List<CommentStore.DocumentComments> documents) {
        if (context == null || documents == null) return null;
        List<ExportRow> rows = new ArrayList<>();
        for (CommentStore.DocumentComments document : documents) {
            if (document == null || document.comments == null) continue;
            for (DocumentComment comment : document.comments) {
                if (comment == null || comment.comment == null
                        || comment.comment.trim().isEmpty()) {
                    continue;
                }
                rows.add(new ExportRow(document, comment));
            }
        }
        if (rows.isEmpty()) return null;
        Collections.sort(rows, new Comparator<ExportRow>() {
            @Override
            public int compare(ExportRow left, ExportRow right) {
                long leftTime = Math.max(left.comment.createdAt, left.comment.updatedAt);
                long rightTime = Math.max(right.comment.createdAt, right.comment.updatedAt);
                int result = Long.compare(rightTime, leftTime);
                if (result != 0) return result;
                return Long.compare(right.comment.id, left.comment.id);
            }
        });
        Map<String, CommentStore.DocumentComments> documentsByKey = new LinkedHashMap<>();
        Map<String, List<DocumentComment>> grouped = new LinkedHashMap<>();
        for (ExportRow row : rows) {
            String key = row.document.key == null ? row.document.name : row.document.key;
            if (!grouped.containsKey(key)) {
                documentsByKey.put(key, row.document);
                grouped.put(key, new ArrayList<>());
            }
            grouped.get(key).add(row.comment);
        }
        StringBuilder out = new StringBuilder();
        out.append("# ").append(context.getString(R.string.comments_export_title)).append("\n");
        for (Map.Entry<String, List<DocumentComment>> entry : grouped.entrySet()) {
            CommentStore.DocumentComments document = documentsByKey.get(entry.getKey());
            String documentName = document == null || document.name == null
                    ? "" : document.name.trim();
            if (documentName.isEmpty() && document != null) documentName = document.key;
            out.append("\n## ").append(documentName == null ? "" : documentName).append("\n");
            if (document != null && document.path != null
                    && !document.path.trim().isEmpty()) {
                out.append("\n").append(context.getString(
                        R.string.comments_file_path, document.path.trim())).append("\n");
            }
            for (DocumentComment comment : entry.getValue()) {
                long time = Math.max(comment.createdAt, comment.updatedAt);
                if (time > 0) {
                    out.append("\n_").append(CommentStore.formatTimestamp(context, time))
                            .append("_\n");
                }
                String quote = comment.quote == null ? "" : comment.quote.trim();
                if (!quote.isEmpty()) {
                    out.append("\n");
                    String[] lines = quote.split("\\r?\\n");
                    for (String line : lines) {
                        out.append("> ").append(line).append("\n");
                    }
                }
                out.append("\n").append(comment.comment.trim()).append("\n");
            }
        }
        return out.toString();
    }

    private File writeCommentsMarkdown(Context context, String markdown) {
        try {
            File exportDir = new File(context.getCacheDir(), "notes_export");
            if (!exportDir.isDirectory() && !exportDir.mkdirs()) return null;
            String stamp = new SimpleDateFormat("yyyy-MM-dd HH-mm-ss", Locale.US)
                    .format(new Date());
            File file = new File(exportDir,
                    context.getString(R.string.comments_export_title)
                            + " (" + stamp + ").md");
            try (OutputStreamWriter out = new OutputStreamWriter(
                    new FileOutputStream(file), StandardCharsets.UTF_8)) {
                out.write(markdown);
                out.flush();
            }
            return file.isFile() ? file : null;
        } catch (Exception e) {
            AppLog.log("COMMENTS", "export write failed: " + e);
            return null;
        }
    }

    private void shareCommentsMarkdown(File file) {
        Uri uri = NotesExportProvider.uriForFile(file);
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("text/markdown");
        send.putExtra(Intent.EXTRA_STREAM, uri);
        send.putExtra(Intent.EXTRA_SUBJECT, file.getName());
        send.putExtra(Intent.EXTRA_TITLE, file.getName());
        send.setClipData(ClipData.newUri(getContentResolver(), file.getName(), uri));
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        Intent save = new Intent(this, SaveNotesExportActivity.class);
        save.setData(uri);
        save.putExtra(Intent.EXTRA_TITLE, file.getName());
        save.putExtra(SaveNotesExportActivity.EXTRA_MIME_TYPE, "text/markdown");
        save.putExtra(SaveNotesExportActivity.EXTRA_SAVED_MESSAGE_RES,
                R.string.comments_export_saved);
        save.putExtra(SaveNotesExportActivity.EXTRA_FAILED_MESSAGE_RES,
                R.string.comments_export_failed);
        try {
            Intent chooser = Intent.createChooser(send,
                    getString(R.string.comments_export_chooser));
            if (Build.VERSION.SDK_INT >= 34) {
                addSaveChooserAction(chooser, save, R.string.notes_export_save,
                        R.drawable.ic_save, 7003);
            } else {
                LabeledIntent labeledSave = new LabeledIntent(save, getPackageName(),
                        R.string.notes_export_save, R.drawable.ic_save);
                chooser.putExtra(Intent.EXTRA_INITIAL_INTENTS,
                        new Intent[]{labeledSave});
            }
            startActivity(chooser);
        } catch (Exception e) {
            PillNotifications.makeText(this, R.string.comments_export_failed,
                    PillNotifications.LENGTH_SHORT).show();
        }
    }

    @TargetApi(34)
    private void addSaveChooserAction(Intent chooser, Intent save,
                                      int labelRes, int iconRes, int requestCode) {
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        PendingIntent pending = PendingIntent.getActivity(this, requestCode, save, flags);
        ChooserAction action = new ChooserAction.Builder(
                Icon.createWithResource(this, iconRes),
                getString(labelRes),
                pending).build();
        android.os.Parcelable[] existing = chooser.getParcelableArrayExtra(
                Intent.EXTRA_CHOOSER_CUSTOM_ACTIONS);
        ChooserAction[] actions;
        if (existing == null) {
            actions = new ChooserAction[1];
        } else {
            actions = new ChooserAction[existing.length + 1];
            for (int i = 0; i < existing.length; i++) {
                actions[i] = (ChooserAction) existing[i];
            }
        }
        actions[actions.length - 1] = action;
        chooser.putExtra(Intent.EXTRA_CHOOSER_CUSTOM_ACTIONS, actions);
    }

    private void applyCommentsPillMode() {
        if (commentsActionPill == null || commentsSelectButton == null
                || commentsExportButton == null || commentsSearchButton == null
                || commentsDeleteButton == null || commentsSearchInput == null) {
            return;
        }
        if (commentsSelectMode) {
            commentsSelectButton.setVisibility(View.GONE);
            commentsSelectButton.setAlpha(1f);
            commentsExportButton.setVisibility(View.VISIBLE);
            commentsSearchButton.setVisibility(View.VISIBLE);
            commentsSearchButton.setImageResource(R.drawable.ic_search);
            commentsSearchButton.setContentDescription(
                    getString(R.string.comments_search_hint));
            commentsSearchInput.setVisibility(View.GONE);
            commentsDeleteButton.setVisibility(View.VISIBLE);
            setCommentsPillExpanded(false);
            updateCommentsDeleteButton();
        } else if (commentsSearchActive) {
            commentsSelectButton.setVisibility(View.GONE);
            commentsExportButton.setVisibility(View.GONE);
            commentsDeleteButton.setVisibility(View.GONE);
            commentsSearchInput.setVisibility(View.VISIBLE);
            commentsSearchButton.setVisibility(View.VISIBLE);
            commentsSearchButton.setImageResource(R.drawable.ic_close);
            commentsSearchButton.setContentDescription(getString(R.string.search_close));
            setCommentsPillExpanded(true);
        } else {
            commentsSelectButton.setVisibility(View.VISIBLE);
            commentsSelectButton.setAlpha(1f);
            commentsExportButton.setVisibility(View.VISIBLE);
            commentsSearchButton.setVisibility(View.VISIBLE);
            commentsDeleteButton.setVisibility(View.GONE);
            commentsSearchInput.setVisibility(View.GONE);
            commentsSearchButton.setImageResource(R.drawable.ic_search);
            commentsSearchButton.setContentDescription(
                    getString(R.string.comments_search_hint));
            setCommentsPillExpanded(false);
        }
    }

    private void setCommentsPillExpanded(boolean expanded) {
        if (commentsActionPill == null || commentsSearchButton == null) return;
        FrameLayout.LayoutParams params =
                (FrameLayout.LayoutParams) commentsActionPill.getLayoutParams();
        params.width = expanded ? ViewGroup.LayoutParams.MATCH_PARENT
                : ViewGroup.LayoutParams.WRAP_CONTENT;
        params.leftMargin = expanded ? dp(8) : 0;
        params.rightMargin = expanded ? dp(8) : 0;
        commentsActionPill.setLayoutParams(params);
        commentsActionPill.setPadding(dp(6), dp(6), dp(6), dp(6));
        commentsSearchButton.setPadding(dp(12), dp(12), dp(12), dp(12));
    }

    private void animateCommentsPillChange(boolean opening, Runnable onStart, Runnable onEnd) {
        if (commentsActionPill == null
                || !(commentsActionPill.getParent() instanceof ViewGroup)) {
            if (onStart != null) onStart.run();
            if (onEnd != null) onEnd.run();
            return;
        }
        PathInterpolator interpolator = opening
                ? new PathInterpolator(0.2f, 0.2f, 0f, 1f)
                : new PathInterpolator(0.3f, 0f, 0.1f, 1f);
        TransitionSet transition = new TransitionSet()
                .setOrdering(TransitionSet.ORDERING_TOGETHER)
                .setDuration(300L)
                .setInterpolator(interpolator);
        transition.addTransition(new Fade(Fade.OUT));
        transition.addTransition(new ChangeBounds());
        transition.addTransition(new Fade(Fade.IN));
        if (onStart != null || onEnd != null) {
            transition.addListener(new Transition.TransitionListener() {
                @Override
                public void onTransitionStart(Transition t) {
                    if (onStart != null) onStart.run();
                }

                @Override
                public void onTransitionEnd(Transition t) {
                    if (onEnd != null) onEnd.run();
                }

                @Override
                public void onTransitionCancel(Transition t) {
                }

                @Override
                public void onTransitionPause(Transition t) {
                }

                @Override
                public void onTransitionResume(Transition t) {
                }
            });
        }
        TransitionManager.beginDelayedTransition((ViewGroup) commentsActionPill.getParent(),
                transition);
    }

    private void openCommentsSearch() {
        if (commentsSearchActive) return;
        if (commentsSelectMode) exitCommentsSelectMode();
        commentsSearchActive = true;
        updatePagingEnabled();
        commentsSavedScrollY = commentsScroll == null ? 0 : commentsScroll.getScrollY();
        commentsQuery = "";
        updatingCommentsSearchField = true;
        commentsSearchInput.setText("");
        updatingCommentsSearchField = false;
        showPageChrome(PAGE_COMMENTS);
        animateCommentsPillChange(true, () -> {
            if (!commentsSearchActive) return;
            commentsSearchInput.requestFocus();
            InputMethodManager imm = (InputMethodManager) getSystemService(
                    INPUT_METHOD_SERVICE);
            if (imm != null) {
                imm.showSoftInput(commentsSearchInput, InputMethodManager.SHOW_IMPLICIT);
            }
        }, null);
        applyCommentsPillMode();
        refreshCommentsList();
        resetScrollTracking(PAGE_COMMENTS);
    }

    private void closeCommentsSearch() {
        if (!commentsSearchActive) return;
        commentsSearchActive = false;
        commentsQuery = "";
        updatingCommentsSearchField = true;
        commentsSearchInput.setText("");
        updatingCommentsSearchField = false;
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.hideSoftInputFromWindow(commentsSearchInput.getWindowToken(), 0);
        }
        commentsSearchInput.clearFocus();
        commentsSuppressScroll = true;
        refreshCommentsList();
        animateCommentsPillChange(false, null, () -> {
            if (commentsScroll != null) {
                commentsScroll.scrollTo(0, commentsSavedScrollY);
                lastScrollY[PAGE_COMMENTS] = commentsSavedScrollY;
                commentsScroll.post(() -> {
                    commentsSuppressScroll = false;
                    lastScrollY[PAGE_COMMENTS] = commentsScroll.getScrollY();
                });
            } else {
                commentsSuppressScroll = false;
            }
        });
        applyCommentsPillMode();
        updatePagingEnabled();
    }

    @Override
    public void onBackPressed() {
        if (commentsSelectMode) {
            exitCommentsSelectMode();
            return;
        }
        if (commentsSearchActive) {
            closeCommentsSearch();
            return;
        }
        if (currentPage != PAGE_RECENT) {
            showMainPage(PAGE_RECENT);
            return;
        }
        super.onBackPressed();
    }

    private void buildAboutOptions() {
        LinearLayout list = findViewById(R.id.about_options);
        if (list == null) return;
        list.removeAllViews();
        addAboutOption(list, R.drawable.ic_palette, R.string.open_palette,
                this::showColorPickerDialog);
        addAboutOption(list, R.drawable.ic_event_log, R.string.event_log_title,
                () -> AppLog.showDialog(this));
        addAboutOption(list, R.drawable.ic_ai, R.string.whisper_models_title,
                () -> WhisperModels.showManagerDialog(this, null));
        addAboutOption(list, R.drawable.ic_download, R.string.menu_cached_data,
                () -> PdfDocumentCache.showManagerDialog(this));
    }

    private void addAboutOption(LinearLayout container, int iconRes, int titleRes,
                                Runnable action) {
        if (container.getChildCount() > 0) {
            View divider = new View(this);
            divider.setBackgroundColor(color(R.color.divider));
            LinearLayout.LayoutParams dividerParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1)));
            dividerParams.leftMargin = dp(14);
            dividerParams.rightMargin = dp(14);
            container.addView(divider, dividerParams);
        }

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(52));
        row.setPadding(dp(16), 0, dp(16), 0);
        row.setClickable(true);
        row.setFocusable(true);
        TypedValue ripple = new TypedValue();
        if (getTheme().resolveAttribute(android.R.attr.selectableItemBackground, ripple, true)
                && ripple.resourceId != 0) {
            row.setBackgroundResource(ripple.resourceId);
        }

        ImageView icon = new ImageView(this);
        icon.setImageResource(iconRes);
        icon.setColorFilter(color(R.color.accent));
        row.addView(icon, new LinearLayout.LayoutParams(dp(22), dp(22)));

        TextView title = new TextView(this);
        title.setText(titleRes);
        title.setTextColor(color(R.color.text_primary));
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        titleParams.leftMargin = dp(14);
        row.addView(title, titleParams);

        row.setOnClickListener(v -> action.run());
        container.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private void showColorPickerDialog() {
        int size = Math.min(WindowSize.width(this) - dp(48),
                WindowSize.height(this) - dp(160));
        size = Math.max(dp(160), size);
        final Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        ColorPaletteView palette = new ColorPaletteView(this);
        palette.setOnColorSelectedListener(color -> {
            dialog.dismiss();
            Intent intent = new Intent(this, ColorScreenActivity.class);
            intent.putExtra(ColorScreenActivity.EXTRA_COLOR, color);
            startActivity(intent);
            overridePendingTransition(0, 0);
        });
        dialog.setContentView(palette, new ViewGroup.LayoutParams(size, size));
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.setGravity(Gravity.CENTER);
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            window.setDimAmount(0.35f);
        }
        dialog.setCanceledOnTouchOutside(true);
        dialog.show();
        if (window != null) {
            window.setLayout(size, size);
            window.setGravity(Gravity.CENTER);
        }
    }

    private int color(int resId) {
        return getColor(resId);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void refreshRecentFiles() {
        LinearLayout list = findViewById(R.id.recent_files_list);
        if (list == null) return;
        list.removeAllViews();
        List<RecentFiles.Entry> entries = RecentFiles.load(this);
        float density = getResources().getDisplayMetrics().density;
        int primary = getColor(R.color.text_primary);
        int secondary = getColor(R.color.text_secondary);
        int ripple = 0;
        TypedValue rippleValue = new TypedValue();
        if (getTheme().resolveAttribute(android.R.attr.selectableItemBackground,
                rippleValue, true)) {
            ripple = rippleValue.resourceId;
        }
        if (entries.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText(R.string.no_recent_files);
            empty.setTextColor(secondary);
            empty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(0, Math.round(28 * density), 0, Math.round(28 * density));
            list.addView(empty, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT));
            return;
        }
        boolean hasPinned = entries.get(0).pinned;
        boolean separatorAdded = false;
        for (final RecentFiles.Entry entry : entries) {
            if (hasPinned && !entry.pinned && !separatorAdded) {
                WaveLineView wave = new WaveLineView(this, secondary);
                LinearLayout.LayoutParams waveParams = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, Math.round(22 * density));
                waveParams.leftMargin = Math.round(12 * density);
                waveParams.rightMargin = Math.round(12 * density);
                waveParams.topMargin = Math.round(2 * density);
                waveParams.bottomMargin = Math.round(2 * density);
                list.addView(wave, waveParams);
                separatorAdded = true;
            }
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(Math.round(10 * density), Math.round(9 * density),
                    Math.round(10 * density), Math.round(9 * density));
            if (ripple != 0) row.setBackgroundResource(ripple);
            row.setClickable(true);
            row.setOnClickListener(v -> openRecent(entry));
            row.setOnLongClickListener(v -> {
                showRecentItemMenu(v, entry);
                return true;
            });

            LinearLayout content = new LinearLayout(this);
            content.setOrientation(LinearLayout.VERTICAL);
            row.addView(content, new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            TextView nameView = new TextView(this);
            nameView.setText(entry.name == null || entry.name.isEmpty()
                    ? getString(R.string.default_file_name) : entry.name);
            nameView.setTextColor(primary);
            nameView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
            nameView.setTypeface(Typeface.DEFAULT, Typeface.NORMAL);
            nameView.setMaxLines(1);
            nameView.setEllipsize(TextUtils.TruncateAt.MIDDLE);
            content.addView(nameView, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT));

            if (entry.folder != null && !entry.folder.isEmpty()) {
                TextView folderView = new TextView(this);
                String folderLabel = formatRecentFolder(entry.folder);
                if (entry.folder.equals(getString(R.string.recent_copy_no_path))) {
                    long copySize = recentCopySize(entry);
                    if (copySize >= 0) {
                        folderLabel = folderLabel + " · " + Util.formatBytes(copySize);
                    }
                }
                folderView.setText(folderLabel);
                folderView.setTextColor(secondary);
                folderView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
                folderView.setMaxLines(1);
                folderView.setEllipsize(TextUtils.TruncateAt.START);
                content.addView(folderView, new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT));
            }

            if (entry.openedAt > 0) {
                TextView meta = new TextView(this);
                meta.setText(CommentStore.formatTimestamp(this, entry.openedAt));
                meta.setTextColor(secondary);
                meta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
                meta.setMaxLines(1);
                meta.setEllipsize(TextUtils.TruncateAt.END);
                content.addView(meta, new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT));
            }


            LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            rowParams.bottomMargin = Math.round(2 * density);
            list.addView(row, rowParams);
        }
    }

    private void showRecentItemMenu(View anchor, RecentFiles.Entry entry) {
        if (anchor == null || entry == null) return;
        PopupMenu popup = new PopupMenu(this, anchor);
        popup.setForceShowIcon(true);
        popup.getMenu().add(0, 1, 0,
                getString(entry.pinned ? R.string.recent_unpin : R.string.recent_pin))
                .setIcon(entry.pinned ? R.drawable.ic_pin_off : R.drawable.ic_pin);
        popup.getMenu().add(0, 2, 1, getString(R.string.recent_remove))
                .setIcon(R.drawable.ic_close);
        ThemeUtil.tintMenuIcons(this, popup);
        popup.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == 1) {
                RecentFiles.setPinned(this, entry, !entry.pinned);
                refreshRecentFiles();
                return true;
            }
            if (item.getItemId() == 2) {
                deleteRecentCopyFiles(entry);
                RecentFiles.remove(this, entry);
                refreshRecentFiles();
                return true;
            }
            return false;
        });
        popup.show();
    }


    private void deleteRecentCopyFiles(RecentFiles.Entry entry) {
        if (entry == null) return;
        for (String path : new String[]{entry.localPath, entry.cachePath}) {
            if (path == null || path.trim().isEmpty()) continue;
            File file = new File(path);
            if (!file.isFile()) continue;
            boolean temporary = NewDocument.isTemporaryFile(this, file);
            boolean sharedCopy = isSharedDocumentCopy(file);
            if (!temporary && !sharedCopy) continue;
            boolean deleted = file.delete();
            AppLog.log("RECENT", "remove copy file path=" + path
                    + " temporary=" + temporary + " sharedCopy=" + sharedCopy
                    + " deleted=" + deleted);
            if (deleted && sharedCopy) deleteEmptyCopyDirectory(file.getParentFile());
        }
    }

    private boolean isSharedDocumentCopy(File file) {
        if (file == null) return false;
        try {
            File root = new File(getFilesDir(), "shared-docs").getCanonicalFile();
            String path = file.getCanonicalPath();
            return path.startsWith(root.getPath() + File.separator);
        } catch (Exception ignored) {
            return false;
        }
    }

    private void deleteEmptyCopyDirectory(File dir) {
        if (dir == null) return;
        try {
            File root = new File(getFilesDir(), "shared-docs").getCanonicalFile();
            File current = dir.getCanonicalFile();
            while (!current.equals(root)
                    && current.getPath().startsWith(root.getPath() + File.separator)) {
                String[] children = current.list();
                if (children != null && children.length > 0) break;
                if (!current.delete()) break;
                current = current.getParentFile();
                if (current == null) break;
                current = current.getCanonicalFile();
            }
        } catch (Exception ignored) {
            // Empty directory cleanup is best effort.
        }
    }

    private String formatRecentFolder(String folder) {
        if (folder == null) return "";
        String path = folder.trim();
        if (path.isEmpty()) return "";

        String phoneRoot = "/storage/emulated/0";
        String formatted = replacePathPrefix(path, phoneRoot, getString(R.string.storage_phone));
        if (formatted != null) return formatted;

        String emulatedRoot = "/storage/emulated/";
        if (path.startsWith(emulatedRoot)) {
            int slash = path.indexOf('/', emulatedRoot.length());
            String userId = slash < 0 ? path.substring(emulatedRoot.length())
                    : path.substring(emulatedRoot.length(), slash);
            if (userId.matches("\\d+")) {
                String label = "0".equals(userId)
                        ? getString(R.string.storage_phone)
                        : getString(R.string.storage_phone_profile,
                        Integer.parseInt(userId));
                return slash < 0 ? label : label + path.substring(slash);
            }
        }

        for (String alias : new String[]{"/sdcard", "/mnt/sdcard",
                "/storage/self/primary", "/mnt/shell/emulated/0",
                "/data/media/0"}) {
            formatted = replacePathPrefix(path, alias, getString(R.string.storage_phone));
            if (formatted != null) return formatted;
        }

        for (String prefix : new String[]{"/mnt/shell/emulated/",
                "/data/media/", "/mnt/user/"}) {
            if (!path.startsWith(prefix)) continue;
            int slash = path.indexOf('/', prefix.length());
            String tail = slash < 0 ? path.substring(prefix.length())
                    : path.substring(prefix.length(), slash);
            if (!tail.matches("\\d+")) continue;
            // For /mnt/user/<id>/... keep the remainder after user id if present.
            String label = "0".equals(tail)
                    ? getString(R.string.storage_phone)
                    : getString(R.string.storage_phone_profile, Integer.parseInt(tail));
            if (prefix.equals("/mnt/user/")) {
                int next = path.indexOf('/', prefix.length() + tail.length() + 1);
                if (next < 0) return label;
                String rest = path.substring(next);
                return label + rest;
            }
            return slash < 0 ? label : label + path.substring(slash);
        }

        // System FUSE aliases: /mnt/runtime/<mode>/emulated/<user>/...
        // and /mnt/pass_through/<user>/emulated/<user>/...
        if (path.startsWith("/mnt/runtime/") || path.startsWith("/mnt/pass_through/")) {
            int emulated = path.indexOf("/emulated/");
            if (emulated >= 0) {
                String after = path.substring(emulated + "/emulated/".length());
                int slash = after.indexOf('/');
                String userId = slash < 0 ? after : after.substring(0, slash);
                if (userId.matches("\\d+")) {
                    String label = "0".equals(userId)
                            ? getString(R.string.storage_phone)
                            : getString(R.string.storage_phone_profile,
                            Integer.parseInt(userId));
                    return slash < 0 ? label : label + after.substring(slash);
                }
            }
        }

        // Samsung legacy presentation of primary storage.
        if (path.startsWith("/device_storage/")) {
            String after = path.substring("/device_storage/".length());
            int slash = after.indexOf('/');
            String userId = slash < 0 ? after : after.substring(0, slash);
            if (userId.matches("\\d+")) {
                String label = "0".equals(userId)
                        ? getString(R.string.storage_phone)
                        : getString(R.string.storage_phone_profile,
                        Integer.parseInt(userId));
                return slash < 0 ? label : label + after.substring(slash);
            }
        }

        // Removable volumes: /storage/<UUID>/..., /mnt/media_rw/<UUID>/...,
        // /mnt/expand/<UUID>/...
        for (String prefix : new String[]{"/storage/", "/mnt/media_rw/",
                "/mnt/expand/"}) {
            if (!path.startsWith(prefix)) continue;
            int slash = path.indexOf('/', prefix.length());
            String volume = slash < 0 ? path.substring(prefix.length())
                    : path.substring(prefix.length(), slash);
            if (!volume.matches("[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}")) continue;
            String label = removableVolumeName(volume);
            return slash < 0 ? label : label + path.substring(slash);
        }

        for (String alias : new String[]{"/mnt/extSdCard", "/storage/extSdCard",
                "/storage/sdcard1"}) {
            formatted = replacePathPrefix(path, alias,
                    getString(R.string.storage_sd_card));
            if (formatted != null) return formatted;
        }
        for (String alias : new String[]{"/storage/usbdisk", "/storage/usbotg",
                "/mnt/usbdisk", "/mnt/usbotg"}) {
            formatted = replacePathPrefix(path, alias,
                    getString(R.string.storage_usb));
            if (formatted != null) return formatted;
        }
        return path;
    }

    private static String replacePathPrefix(String path, String prefix, String label) {
        if (!path.equals(prefix) && !path.startsWith(prefix + "/")) return null;
        if (path.length() == prefix.length()) return label;
        String rest = path.substring(prefix.length());
        if ("/".equals(rest)) return label;
        return label + rest;
    }

    private String removableVolumeName(String uuid) {
        try {
            StorageManager manager = (StorageManager) getSystemService(
                    Context.STORAGE_SERVICE);
            if (manager != null) {
                for (StorageVolume volume : manager.getStorageVolumes()) {
                    if (volume == null) continue;
                    String volumeUuid = volume.getUuid();
                    if (volumeUuid != null && volumeUuid.equalsIgnoreCase(uuid)) {
                        String description = volume.getDescription(this);
                        if (description != null && !description.trim().isEmpty()) {
                            return description.trim();
                        }
                    }
                }
            }
        } catch (Exception ignored) {
            // Fall back to a generic removable-storage label.
        }
        return getString(R.string.storage_removable);
    }

    private long recentCopySize(RecentFiles.Entry entry) {
        if (entry == null) return -1L;
        if (entry.cachePath != null) {
            File cache = new File(entry.cachePath);
            if (cache.isFile()) return cache.length();
        }
        if (entry.localPath != null) {
            File local = new File(entry.localPath);
            if (local.isFile() && (NewDocument.isTemporaryFile(this, local)
                    || isSharedDocumentCopy(local))) {
                return local.length();
            }
        }
        return -1L;
    }

    private void openRecent(RecentFiles.Entry entry) {
        if (entry == null) return;
        String branch = "none";
        String relatedDir = null;
        boolean localExists = entry.localPath != null && new File(entry.localPath).isFile();
        boolean cacheExists = entry.cachePath != null && new File(entry.cachePath).isFile();
        AppLog.log("RECENT", "open click name=" + entry.name
                + " uri=" + entry.uri + " local=" + entry.localPath
                + " localExists=" + localExists
                + " cache=" + entry.cachePath + " cacheExists=" + cacheExists
                + " folder=" + entry.folder + " mime=" + entry.mime
                + " hash=" + entry.contentHash
                + " uriPermission=" + recentUriPermissionSummary(entry.uri)
                + " storageAccess=" + StorageAccess.hasAccess(this));
        if (entry.rssEntryId > 0) {
            if (RssStore.getEntry(this, entry.rssEntryId) == null) {
                RecentFiles.remove(this, entry);
                refreshRecentFiles();
                PillNotifications.makeText(this, R.string.location_unavailable,
                        PillNotifications.LENGTH_SHORT).show();
                return;
            }
            Intent rssIntent = new Intent(this, RssEntryActivity.class);
            rssIntent.putExtra(RssEntryActivity.EXTRA_ENTRY_ID, entry.rssEntryId);
            startActivity(rssIntent);
            AppLog.log("RECENT", "open started branch=rss name=" + entry.name
                    + " entry=" + entry.rssEntryId);
            return;
        }
        try {
            Intent intent = new Intent(this, ViewerActivity.class);
            intent.setAction(Intent.ACTION_VIEW);
            relatedDir = recentRelatedDir(entry);
            if (relatedDir != null) {
                intent.putExtra(ViewerActivity.EXTRA_RELATED_DIR, relatedDir);
            }
            if (entry.uri != null && canOpenRecentUri(Uri.parse(entry.uri))) {
                Uri uri = Uri.parse(entry.uri);
                String name = entry.name;
                String mime = entry.mime != null && !entry.mime.isEmpty()
                        ? entry.mime : Util.guessMimeType(this, uri, name);
                intent.setDataAndType(uri, mime);
                addOwnedUriPermissionFlags(intent, uri);
                String fallback = localExists ? entry.localPath
                        : (cacheExists ? entry.cachePath : null);
                if (fallback != null) {
                    intent.putExtra(ViewerActivity.EXTRA_FALLBACK_LOCAL_PATH, fallback);
                }
                branch = "uri";
            } else if (localExists) {
                intent.putExtra(ViewerActivity.EXTRA_LOCAL_PATH, entry.localPath);
                branch = "localPath";
            } else if (cacheExists) {
                intent.putExtra(ViewerActivity.EXTRA_LOCAL_PATH, entry.cachePath);
                branch = "cachePath";
            } else if (entry.uri != null) {
                Uri uri = Uri.parse(entry.uri);
                String name = entry.name;
                String mime = entry.mime != null && !entry.mime.isEmpty()
                        ? entry.mime : Util.guessMimeType(this, uri, name);
                intent.setDataAndType(uri, mime);
                addOwnedUriPermissionFlags(intent, uri);
                branch = "uriFallback";
            } else {
                branch = "none";
            }
            AppLog.log("RECENT", "open branch=" + branch + " name=" + entry.name
                    + " uri=" + entry.uri + " local=" + entry.localPath
                    + " cache=" + entry.cachePath + " folder=" + entry.folder
                    + " related=" + relatedDir
                    + " intentUri=" + intent.getData()
                    + " intentLocal=" + intent.getStringExtra(
                    ViewerActivity.EXTRA_LOCAL_PATH)
                    + " intentType=" + intent.getType()
                    + " flags=0x" + Integer.toHexString(intent.getFlags()));
            if ("none".equals(branch)) {
                AppLog.log("RECENT", "open skipped branch=none name=" + entry.name);
                return;
            }
            startActivity(intent);
            AppLog.log("RECENT", "open started branch=" + branch
                    + " name=" + entry.name);
        } catch (Exception e) {
            AppLog.log("RECENT", "open failed branch=" + branch
                    + " name=" + entry.name + " uri=" + entry.uri
                    + " local=" + entry.localPath + " cache=" + entry.cachePath
                    + " error=" + e + " at=" + firstStackFrame(e));
            String fallback = localExists ? entry.localPath
                    : (cacheExists ? entry.cachePath : null);
            if (("uri".equals(branch) || "uriFallback".equals(branch)) && fallback != null) {
                try {
                    Intent fallbackIntent = new Intent(this, ViewerActivity.class);
                    fallbackIntent.setAction(Intent.ACTION_VIEW);
                    if (relatedDir != null) {
                        fallbackIntent.putExtra(ViewerActivity.EXTRA_RELATED_DIR, relatedDir);
                    }
                    fallbackIntent.putExtra(ViewerActivity.EXTRA_LOCAL_PATH, fallback);
                    startActivity(fallbackIntent);
                    AppLog.log("RECENT", "open fallback local started branch=" + branch
                            + " name=" + entry.name + " fallback=" + fallback);
                    return;
                } catch (Exception fallbackError) {
                    AppLog.log("RECENT", "open fallback local failed branch=" + branch
                            + " name=" + entry.name + " fallback=" + fallback
                            + " error=" + fallbackError
                            + " at=" + firstStackFrame(fallbackError));
                }
            }
            PillNotifications.makeText(this, R.string.location_unavailable, PillNotifications.LENGTH_SHORT).show();
        }
    }

    private void addOwnedUriPermissionFlags(Intent intent, Uri uri) {
        if (intent == null || uri == null) return;
        int flags = 0;
        if (checkUriPermission(uri, Process.myPid(), Process.myUid(),
                Intent.FLAG_GRANT_READ_URI_PERMISSION) == PackageManager.PERMISSION_GRANTED) {
            flags |= Intent.FLAG_GRANT_READ_URI_PERMISSION;
        }
        if (checkUriPermission(uri, Process.myPid(), Process.myUid(),
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION) == PackageManager.PERMISSION_GRANTED) {
            flags |= Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
        }
        if (flags != 0) intent.addFlags(flags);
    }

    private String recentUriPermissionSummary(String rawUri) {
        if (rawUri == null || rawUri.isEmpty()) return "noUri";
        try {
            Uri target = Uri.parse(rawUri);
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

    private static String firstStackFrame(Exception failure) {
        if (failure == null) return "none";
        StackTraceElement[] trace = failure.getStackTrace();
        return trace == null || trace.length == 0 ? "none" : String.valueOf(trace[0]);
    }

    private String recentRelatedDir(RecentFiles.Entry entry) {
        if (entry == null) return null;
        if (entry.localPath != null) {
            File parent = new File(entry.localPath).getParentFile();
            if (parent != null && parent.isDirectory() && parent.canRead()
                    && Util.isAllowedStorageFile(parent)) {
                return parent.getAbsolutePath();
            }
        }
        if (entry.folder != null && !entry.folder.trim().isEmpty()) {
            File folder = new File(entry.folder);
            if (folder.isDirectory() && folder.canRead()
                    && Util.isAllowedStorageFile(folder)) {
                return folder.getAbsolutePath();
            }
        }
        return null;
    }

    private boolean canOpenRecentUri(Uri uri) {
        if (uri == null) {
            AppLog.log("RECENT", "uri probe uri=null result=false");
            return false;
        }
        try (InputStream input = getContentResolver().openInputStream(uri)) {
            boolean result = input != null;
            AppLog.log("RECENT", "uri probe uri=" + uri + " result=" + result
                    + " stream=" + (input == null ? "null" : input.getClass().getName()));
            return result;
        } catch (Exception e) {
            AppLog.log("RECENT", "uri probe uri=" + uri + " result=false error=" + e
                    + " at=" + firstStackFrame(e));
            return false;
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        StorageAccess.rememberAccess(this);
        refreshRecentFiles();
        refreshCommentsList();
        RssSummarizer.registerListener(rssSummaryListener);
        refreshRssList();
        if (pager != null) {
            showPageChrome(currentPage);
            resetScrollTracking(currentPage);
            updatePillPagerOffsets(pager.getCurrentPosition());
        }
        PillNotifications.registerActionPillUpdater(this,
                this::updateActionPillForNotification);
    }

    private void refreshRssList() {
        if (rssList == null) return;
        updateRssSummaryButton();
        rssList.removeAllViews();
        List<RssStore.Entry> recentOpened = RssStore.getRecentlyOpenedEntries(this, 3);
        if (!recentOpened.isEmpty()) {
            rssList.addView(buildRecentOpenedRssLinks(recentOpened), rssCardParams());
        }
        List<RssStore.Feed> feeds = RssStore.getFeeds(this);
        AppLog.log("RSS", "feed list refreshed count=" + feeds.size());
        if (feeds.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText(R.string.rss_empty);
            empty.setTextColor(color(R.color.text_secondary));
            empty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(0, dp(40), 0, dp(40));
            rssList.addView(empty, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
        } else {
            for (final RssStore.Feed feed : feeds) {
                rssList.addView(buildRssFeedCard(feed), rssCardParams());
            }
        }
        List<RssStore.Entry> savedPages = RssStore.getSavedPageEntries(this);
        if (!savedPages.isEmpty()) {
            WaveLineView wave = new WaveLineView(this, color(R.color.text_secondary));
            LinearLayout.LayoutParams waveParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(22));
            waveParams.leftMargin = dp(12);
            waveParams.rightMargin = dp(12);
            waveParams.topMargin = dp(8);
            waveParams.bottomMargin = dp(4);
            rssList.addView(wave, waveParams);
            java.util.Map<String, List<RssStore.Entry>> bySite = new LinkedHashMap<>();
            for (RssStore.Entry entry : savedPages) {
                if (entry == null) continue;
                String site = RssStore.savedPageSite(entry.link);
                if (site == null || site.trim().isEmpty()) {
                    site = getString(R.string.rss_entry_title);
                }
                List<RssStore.Entry> group = bySite.get(site);
                if (group == null) {
                    group = new ArrayList<>();
                    bySite.put(site, group);
                }
                group.add(entry);
            }
            for (java.util.Map.Entry<String, List<RssStore.Entry>> group : bySite.entrySet()) {
                rssList.addView(buildSavedPageGroupCard(group.getKey(), group.getValue()),
                        rssCardParams());
            }
        }
    }

    private View buildSavedPageGroupCard(final String site,
                                         final List<RssStore.Entry> entries) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.note_card_background);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(12), dp(10), dp(12), dp(8));
        ImageView icon = new ImageView(this);
        icon.setImageResource(R.drawable.ic_globe);
        icon.setColorFilter(color(R.color.accent));
        header.addView(icon, new LinearLayout.LayoutParams(dp(22), dp(22)));
        TextView siteView = new TextView(this);
        siteView.setText(site);
        siteView.setTextColor(color(R.color.text_primary));
        siteView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        siteView.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        siteView.setMaxLines(1);
        siteView.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams siteParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        siteParams.leftMargin = dp(10);
        header.addView(siteView, siteParams);
        TextView countView = new TextView(this);
        countView.setText(getString(R.string.rss_saved_page_count, entries.size()));
        countView.setTextColor(color(R.color.text_secondary));
        countView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        header.addView(countView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        card.addView(header, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        View divider = new View(this);
        divider.setBackgroundColor(color(R.color.divider));
        card.addView(divider, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));

        for (int i = 0; i < entries.size(); i++) {
            final RssStore.Entry entry = entries.get(i);
            if (entry == null) continue;
            String link = entry.link == null ? "" : entry.link.trim();
            String rawTitle = entry.title == null ? "" : entry.title.trim();
            if (rawTitle.isEmpty()) rawTitle = RssStore.fallbackTitle(link);
            final String title = rawTitle;
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setClickable(true);
            row.setFocusable(true);
            row.setPadding(dp(14), dp(10), dp(12), dp(10));
            TypedValue rowRipple = new TypedValue();
            if (getTheme().resolveAttribute(android.R.attr.selectableItemBackground,
                    rowRipple, true) && rowRipple.resourceId != 0) {
                row.setBackgroundResource(rowRipple.resourceId);
            }
            TextView titleView = new TextView(this);
            titleView.setText(title);
            titleView.setTextColor(color(R.color.text_primary));
            titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
            titleView.setMaxLines(2);
            titleView.setEllipsize(TextUtils.TruncateAt.END);
            row.addView(titleView, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            if (!link.isEmpty()) {
                TextView linkView = new TextView(this);
                linkView.setText(link);
                linkView.setTextColor(color(R.color.text_secondary));
                linkView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
                linkView.setMaxLines(1);
                linkView.setEllipsize(TextUtils.TruncateAt.MIDDLE);
                LinearLayout.LayoutParams linkParams = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                linkParams.topMargin = dp(2);
                row.addView(linkView, linkParams);
            }
            row.setOnClickListener(v -> {
                String category = entry.saved ? RssEntryActivity.CATEGORY_FAVORITES
                        : entry.read ? RssEntryActivity.CATEGORY_READ
                        : RssEntryActivity.CATEGORY_NEW;
                AppLog.log("RSS", "saved page click id=" + entry.id + " title=" + title
                        + " link=" + link);
                Intent intent = new Intent(this, RssEntryActivity.class);
                intent.putExtra(RssEntryActivity.EXTRA_ENTRY_ID, entry.id);
                intent.putExtra(RssEntryActivity.EXTRA_CATEGORY, category);
                startActivity(intent);
            });
            row.setOnLongClickListener(v -> {
                List<IconMenu.Item> actions = new ArrayList<>();
                actions.add(new IconMenu.Item(getString(R.string.rss_page_delete),
                        R.drawable.ic_delete, R.color.danger,
                        () -> confirmDeleteSavedPage(entry, title)));
                IconMenu.showActionsWithCancel(this, title, actions);
                return true;
            });
            card.addView(row, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            if (i + 1 < entries.size()) {
                View rowDivider = new View(this);
                rowDivider.setBackgroundColor(color(R.color.divider));
                LinearLayout.LayoutParams dividerParams = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, dp(1));
                dividerParams.leftMargin = dp(14);
                dividerParams.rightMargin = dp(14);
                card.addView(rowDivider, dividerParams);
            }
        }
        return card;
    }

    private void confirmDeleteSavedPage(final RssStore.Entry entry, String title) {
        if (entry == null) return;
        new AlertDialog.Builder(this)
                .setTitle(R.string.rss_page_delete)
                .setMessage(getString(R.string.rss_page_delete_confirm, title))
                .setPositiveButton(R.string.rss_delete, (dialog, which) -> {
                    RssStore.deleteEntry(this, entry.id);
                    refreshRssList();
                    PillNotifications.makeText(this, R.string.rss_page_deleted,
                            PillNotifications.LENGTH_SHORT).show();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private LinearLayout.LayoutParams rssCardParams() {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.bottomMargin = dp(8);
        return params;
    }

    private View buildRecentOpenedRssLinks(final List<RssStore.Entry> entries) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.dialog_input_background);
        int padH = dp(14);
        card.setPadding(padH, dp(2), padH, dp(2));
        for (int i = 0; i < entries.size(); i++) {
            final RssStore.Entry entry = entries.get(i);
            if (entry == null) continue;
            String titleValue = entry.title == null ? "" : entry.title.trim();
            if (titleValue.isEmpty() && entry.link != null) titleValue = entry.link.trim();
            if (titleValue.isEmpty()) titleValue = getString(R.string.rss_entry_title);
            final String title = titleValue;
            TextView link = new TextView(this);
            link.setText(title);
            link.setTextColor(color(R.color.accent));
            link.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
            link.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            link.setMaxLines(1);
            link.setEllipsize(TextUtils.TruncateAt.END);
            link.setPadding(0, dp(10), 0, dp(10));
            link.setClickable(true);
            link.setFocusable(true);
            link.setContentDescription(getString(R.string.rss_entry_title) + ": " + title);
            TypedValue ripple = new TypedValue();
            if (getTheme().resolveAttribute(android.R.attr.selectableItemBackgroundBorderless,
                    ripple, true) && ripple.resourceId != 0) {
                link.setBackgroundResource(ripple.resourceId);
            }
            link.setOnClickListener(v -> {
                String category = entry.saved ? RssEntryActivity.CATEGORY_FAVORITES
                        : entry.read ? RssEntryActivity.CATEGORY_READ
                        : RssEntryActivity.CATEGORY_NEW;
                AppLog.log("RSS", "recent entry click id=" + entry.id
                        + " feed=" + entry.feedId + " title=" + title + " category=" + category);
                Intent intent = new Intent(this, RssEntryActivity.class);
                intent.putExtra(RssEntryActivity.EXTRA_ENTRY_ID, entry.id);
                intent.putExtra(RssEntryActivity.EXTRA_CATEGORY, category);
                startActivity(intent);
            });
            card.addView(link, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            if (i + 1 < entries.size()) {
                View divider = new View(this);
                divider.setBackgroundColor(color(R.color.divider));
                LinearLayout.LayoutParams dividerParams = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, dp(1));
                card.addView(divider, dividerParams);
            }
        }
        return card;
    }

    private View buildRssFeedCard(final RssStore.Feed feed) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.TOP);
        card.setClickable(true);
        card.setFocusable(true);
        card.setBackgroundResource(R.drawable.note_card_background);
        card.setPadding(dp(12), dp(12), dp(12), dp(12));

        FrameLayout iconBox = new FrameLayout(this);
        Bitmap icon = null;
        File iconFile = RssStore.faviconFile(this, feed.faviconFile);
        if (iconFile != null && iconFile.isFile()) {
            icon = BitmapFactory.decodeFile(iconFile.getAbsolutePath());
        }
        if (icon != null) {
            ImageView image = new ImageView(this);
            image.setImageBitmap(icon);
            image.setScaleType(ImageView.ScaleType.FIT_CENTER);
            image.setPadding(dp(2), dp(2), dp(2), dp(2));
            iconBox.addView(image, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
        } else {
            TextView letter = new TextView(this);
            String title = feed.title == null ? "" : feed.title.trim();
            if (title.isEmpty()) title = RssStore.fallbackTitle(feed.url);
            letter.setText(title.isEmpty() ? "?" : title.substring(0, 1).toUpperCase(Locale.getDefault()));
            letter.setTextColor(Color.WHITE);
            letter.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f);
            letter.setTypeface(Typeface.DEFAULT_BOLD);
            letter.setGravity(Gravity.CENTER);
            GradientDrawable circle = new GradientDrawable();
            circle.setShape(GradientDrawable.OVAL);
            circle.setColor(color(R.color.accent));
            letter.setBackground(circle);
            iconBox.addView(letter, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
        }
        card.addView(iconBox, new LinearLayout.LayoutParams(dp(44), dp(44)));

        LinearLayout textBox = new LinearLayout(this);
        textBox.setOrientation(LinearLayout.VERTICAL);
        TextView titleView = new TextView(this);
        String title = feed.title == null || feed.title.trim().isEmpty()
                ? RssStore.fallbackTitle(feed.url) : feed.title.trim();
        titleView.setText(title);
        titleView.setTextColor(color(R.color.text_primary));
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
        titleView.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        titleView.setMaxLines(2);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        textBox.addView(titleView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView unreadView = new TextView(this);
        unreadView.setText(getString(R.string.rss_unread_count, feed.unreadCount));
        unreadView.setTextColor(color(feed.unreadCount > 0
                ? R.color.accent : R.color.text_secondary));
        unreadView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        LinearLayout.LayoutParams unreadParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        unreadParams.topMargin = dp(3);
        textBox.addView(unreadView, unreadParams);
        if (RssSummarizer.isEnabled(this)) {
            String pendingSummary = RssSummarizer.getPendingSummary(feed.id);
            boolean updating = pendingSummary == null || pendingSummary.trim().isEmpty();
            if (RssSummarizer.isSummarizing(feed.id)
                    || (updating && RssSummarizer.isFeedInUpdateSession(feed.id))) {
                ShimmerTextView processingView = new ShimmerTextView(this);
                processingView.setText(R.string.rss_summary_processing);
                processingView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
                LinearLayout.LayoutParams processingParams = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
                processingParams.topMargin = dp(4);
                textBox.addView(processingView, processingParams);
            } else {
                String shownSummary = pendingSummary != null && !pendingSummary.trim().isEmpty()
                        ? pendingSummary.trim()
                        : (feed.summary == null ? "" : feed.summary.trim());
                if (!shownSummary.isEmpty()) {
                    TextView summaryView = new TextView(this);
                    summaryView.setText(SimpleMarkdown.format(shownSummary));
                    summaryView.setTextColor(color(R.color.text_secondary));
                    summaryView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
                    LinearLayout.LayoutParams summaryParams = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT);
                    summaryParams.topMargin = dp(4);
                    textBox.addView(summaryView, summaryParams);
                }
            }
        }
        LinearLayout.LayoutParams textParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        textParams.leftMargin = dp(12);
        card.addView(textBox, textParams);

        card.setOnClickListener(v -> {
            AppLog.log("RSS", "feed card click id=" + feed.id + " title=" + title
                    + " unread=" + feed.unreadCount);
            Intent intent = new Intent(this, RssFeedActivity.class);
            intent.putExtra(RssFeedActivity.EXTRA_FEED_ID, feed.id);
            startActivity(intent);
        });
        card.setOnLongClickListener(v -> {
            List<IconMenu.Item> actions = new ArrayList<>();
            actions.add(new IconMenu.Item(getString(R.string.rss_refresh),
                    R.drawable.ic_reload, R.color.text_secondary, () -> {
                        AppLog.log("RSS", "single feed refresh from card feed="
                                + feed.id + " title=" + title);
                        startRssRefresh(feed.id);
                    }));
            actions.add(new IconMenu.Item(getString(R.string.rss_update_summary),
                    R.drawable.ic_summary, R.color.text_secondary,
                    () -> updateSingleRssSummary(feed)));
            actions.add(new IconMenu.Item(getString(R.string.rss_delete),
                    R.drawable.ic_delete, R.color.danger,
                    () -> confirmDeleteRssFeed(feed, title)));
            IconMenu.showActionsWithCancel(this, title, actions);
            return true;
        });
        return card;
    }

    private void confirmDeleteRssFeed(final RssStore.Feed feed, String title) {
        new AlertDialog.Builder(this)
                .setTitle(R.string.rss_delete)
                .setMessage(getString(R.string.rss_delete_confirm, title))
                .setPositiveButton(R.string.rss_delete, (dialog, which) -> {
                    RssStore.deleteFeed(this, feed.id);
                    refreshRssList();
                    PillNotifications.makeText(this, R.string.rss_deleted,
                            PillNotifications.LENGTH_SHORT).show();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void updateSingleRssSummary(final RssStore.Feed feed) {
        if (feed == null) return;
        int mode = RssSummarizer.getMode(this);
        if (mode == RssSummarizer.MODE_NONE) {
            PillNotifications.makeText(this, R.string.rss_summary_disabled,
                    PillNotifications.LENGTH_SHORT).show();
            return;
        }
        if (mode == RssSummarizer.MODE_SMART && !QwenModel.isInstalled(this)) {
            showQwenDownloadDialog();
            return;
        }
        RssSummarizer.cancelAll();
        RssSummarizer.resetCancel();
        AppLog.log("RSS", "single summary update start feed=" + feed.id
                + " mode=" + mode);
        if (rssStatus != null) {
            rssStatus.setVisibility(View.VISIBLE);
            rssStatus.setText(R.string.rss_summary_updating);
        }
        final Context app = getApplicationContext();
        AppExecutors.io().execute(() -> {
            String result = null;
            Throwable failure = null;
            try {
                result = RssSummarizer.summarizeFeed(app, feed.id);
            } catch (Throwable error) {
                failure = error;
                AppLog.log("RSS", "single summary update failed feed=" + feed.id
                        + " error=" + error);
            }
            final String summary = result;
            final Throwable error = failure;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                refreshRssList();
                if (rssStatus != null && !rssRefreshing
                        && !RssSummarizer.isAnySummarizing()) {
                    rssStatus.setVisibility(View.GONE);
                }
                boolean ok = error == null && summary != null
                        && !summary.trim().isEmpty();
                PillNotifications.makeText(this, ok ? R.string.rss_summary_updated
                                : R.string.rss_summary_update_failed,
                        PillNotifications.LENGTH_SHORT).show();
                AppLog.log("RSS", "single summary update done feed=" + feed.id
                        + " ok=" + ok + " chars="
                        + (summary == null ? 0 : summary.length()));
            });
        });
    }

    private void updateRssSummaryButton() {
        if (rssSummaryButton != null) {
            int mode = RssSummarizer.getMode(this);
            boolean enabled = mode != RssSummarizer.MODE_NONE;
            rssSummaryButton.setColorFilter(color(enabled
                    ? R.color.accent : R.color.text_secondary));
            rssSummaryButton.setAlpha(enabled ? 1f : 0.65f);
            String desc = getString(R.string.rss_summary_option);
            if (mode == RssSummarizer.MODE_SHORT) {
                desc += ": " + getString(R.string.rss_summary_short);
            } else if (mode == RssSummarizer.MODE_SMART) {
                desc += ": " + getString(R.string.rss_summary_smart);
            } else {
                desc += ": " + getString(R.string.rss_summary_none);
            }
            rssSummaryButton.setContentDescription(desc);
        }
    }

    private void showRssSummaryDialog() {
        String[] items = {
                getString(R.string.rss_summary_none),
                getString(R.string.rss_summary_short),
                getString(R.string.rss_summary_smart)
        };
        int currentMode = RssSummarizer.getMode(this);
        if (currentMode < RssSummarizer.MODE_NONE || currentMode > RssSummarizer.MODE_SMART) {
            currentMode = RssSummarizer.MODE_NONE;
        }
        List<IconMenu.Item> choices = new ArrayList<>();
        choices.add(new IconMenu.Item(items[0], R.drawable.ic_close,
                R.color.text_secondary,
                () -> applyRssSummaryMode(RssSummarizer.MODE_NONE)));
        choices.add(new IconMenu.Item(items[1], R.drawable.ic_note,
                R.color.text_secondary,
                () -> applyRssSummaryMode(RssSummarizer.MODE_SHORT)));
        choices.add(new IconMenu.Item(items[2], R.drawable.ic_ai,
                R.color.accent,
                () -> applyRssSummaryMode(RssSummarizer.MODE_SMART)));
        IconMenu.showChoices(this, getString(R.string.rss_summary_option),
                choices, currentMode);
    }

    private void applyRssSummaryMode(int mode) {
        if (mode == RssSummarizer.MODE_SMART && !QwenModel.isInstalled(this)) {
            showQwenDownloadDialog();
            return;
        }
        RssSummarizer.cancelAll();
        RssSummarizer.setMode(this, mode);
        updateRssSummaryButton();
        AppLog.log("RSS", "summary mode=" + mode);
        refreshRssList();
        if (mode == RssSummarizer.MODE_NONE) {
            if (rssStatus != null) rssStatus.setVisibility(View.GONE);
            return;
        }
        PillNotifications.makeText(this,
                mode == RssSummarizer.MODE_SMART
                        ? R.string.rss_summary_smart : R.string.rss_summary_short,
                PillNotifications.LENGTH_SHORT).show();
        startRssSummarizing();
    }

    private void startRssSummarizing() {
        if (rssStatus != null) {
            rssStatus.setVisibility(View.VISIBLE);
            rssStatus.setText(R.string.rss_summary_updating);
        }
        final Context app = getApplicationContext();
        AppExecutors.io().execute(() -> {
            try {
                RssSummarizer.summarizeAll(app);
            } catch (Throwable failure) {
                AppLog.log("RSS", "summarizeAll failed: " + failure);
            }
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                updateRssSummaryButton();
                refreshRssList();
                if (rssStatus != null && !rssRefreshing
                        && !RssSummarizer.isAnySummarizing()) {
                    rssStatus.setVisibility(View.GONE);
                }
            });
        });
    }

    private void showQwenDownloadDialog() {
        if (QwenModel.isDownloading()) {
            PillNotifications.makeText(this, getString(R.string.rss_qwen_downloading,
                    Math.max(0, QwenModel.getPercent())), PillNotifications.LENGTH_SHORT).show();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.rss_qwen_download_title)
                .setMessage(R.string.rss_qwen_download_message)
                .setPositiveButton(R.string.rss_qwen_download_action,
                        (dialog, which) -> downloadQwenModel())
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void downloadQwenModel() {
        if (rssStatus != null) {
            rssStatus.setVisibility(View.VISIBLE);
            rssStatus.setText(getString(R.string.rss_qwen_downloading, 0));
        }
        QwenModel.startDownload(this, new QwenModel.Listener() {
            @Override
            public void onProgress(int percent) {
                if (isFinishing() || isDestroyed() || rssStatus == null) return;
                rssStatus.setVisibility(View.VISIBLE);
                rssStatus.setText(getString(R.string.rss_qwen_downloading, percent));
            }

            @Override
            public void onFinished(boolean success) {
                if (isFinishing() || isDestroyed()) return;
                if (success) {
                    PillNotifications.makeText(MainActivity.this, R.string.rss_qwen_downloaded,
                            PillNotifications.LENGTH_SHORT).show();
                    applyRssSummaryMode(RssSummarizer.MODE_SMART);
                } else {
                    if (rssStatus != null) rssStatus.setVisibility(View.GONE);
                    PillNotifications.makeText(MainActivity.this, R.string.rss_qwen_download_failed,
                            PillNotifications.LENGTH_LONG).show();
                }
            }
        });
    }

    private void showAddSubscriptionDialog() {
        final EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_VARIATION_URI);
        input.setHint(R.string.rss_url_hint);
        FrameLayout wrapper = new FrameLayout(this);
        int pad = dp(20);
        wrapper.setPadding(pad, dp(6), pad, 0);
        wrapper.addView(input, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.rss_add_title)
                .setView(wrapper)
                .setPositiveButton(android.R.string.ok, null)
                .setNegativeButton(android.R.string.cancel, null)
                .create();
        dialog.setOnShowListener(d -> dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE)
                .setOnClickListener(v -> {
                    String raw = input.getText() == null ? "" : input.getText().toString();
                    String url = RssStore.normalizeUrl(raw);
                    AppLog.log("RSS", "add subscription input=" + raw + " normalized=" + url);
                    if (url.isEmpty()) {
                        PillNotifications.makeText(this, R.string.rss_add_invalid,
                                PillNotifications.LENGTH_SHORT).show();
                        return;
                    }
                    if (RssStore.findFeedByUrl(this, url) != null) {
                        PillNotifications.makeText(this, R.string.rss_add_exists,
                                PillNotifications.LENGTH_SHORT).show();
                        return;
                    }
                    long id = RssStore.addFeed(this, url, RssStore.fallbackTitle(url));
                    if (id <= 0) {
                        PillNotifications.makeText(this, R.string.rss_add_failed,
                                PillNotifications.LENGTH_SHORT).show();
                        return;
                    }
                    AppLog.log("RSS", "subscription added feed=" + id + " url=" + url);
                    dialog.dismiss();
                    PillNotifications.makeText(this, R.string.rss_added, PillNotifications.LENGTH_SHORT).show();
                    refreshRssList();
                    startRssRefresh(id);
                }));
        dialog.show();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setSoftInputMode(
                    WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        }
        input.requestFocus();
    }

    private void showAddPageDialog() {
        final EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_VARIATION_URI);
        input.setHint(R.string.rss_page_url_hint);
        FrameLayout wrapper = new FrameLayout(this);
        int pad = dp(20);
        wrapper.setPadding(pad, dp(6), pad, 0);
        wrapper.addView(input, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.rss_add_page_title)
                .setView(wrapper)
                .setPositiveButton(android.R.string.ok, null)
                .setNegativeButton(android.R.string.cancel, null)
                .create();
        dialog.setOnShowListener(d -> dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE)
                .setOnClickListener(v -> {
                    String raw = input.getText() == null ? "" : input.getText().toString();
                    String url = RssStore.normalizeUrl(raw);
                    AppLog.log("RSS", "add saved page input=" + raw + " normalized=" + url);
                    if (url.isEmpty()) {
                        PillNotifications.makeText(this, R.string.rss_add_invalid,
                                PillNotifications.LENGTH_SHORT).show();
                        return;
                    }
                    if (RssStore.findSavedPageByUrl(this, url) != null) {
                        PillNotifications.makeText(this, R.string.rss_page_exists,
                                PillNotifications.LENGTH_SHORT).show();
                        return;
                    }
                    long entryId = RssStore.addSavedPageEntry(this, url,
                            RssStore.fallbackTitle(url));
                    if (entryId <= 0) {
                        PillNotifications.makeText(this, R.string.rss_page_failed,
                                PillNotifications.LENGTH_SHORT).show();
                        return;
                    }
                    dialog.dismiss();
                    if (rssStatus != null) {
                        rssStatus.setVisibility(View.VISIBLE);
                        rssStatus.setText(R.string.rss_page_saving);
                    }
                    if (rssAddPageButton != null) rssAddPageButton.setEnabled(false);
                    savePageAsync(entryId, url);
                }));
        dialog.show();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setSoftInputMode(
                    WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        }
        input.requestFocus();
    }

    private void savePageAsync(final long entryId, final String url) {
        AppLog.log("RSS", "saved page fetch start entry=" + entryId + " url=" + url);
        final Context app = getApplicationContext();
        AppExecutors.io().execute(() -> {
            RssTextExtractor.Article article = null;
            String failure = null;
            try {
                article = RssTextExtractor.fetchArticle(url, app, entryId);
                String title = article.title == null ? "" : article.title.trim();
                if (title.isEmpty()) title = RssStore.fallbackTitle(url);
                RssStore.updateSavedPageEntry(app, entryId, title, article.plainText);
            } catch (Exception error) {
                failure = error.getMessage() == null ? error.toString() : error.getMessage();
                AppLog.log("RSS", "saved page fetch failed entry=" + entryId
                        + " url=" + url + " error=" + failure);
                RssStore.deleteEntry(app, entryId);
            }
            final boolean ok = article != null;
            final String finalFailure = failure;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (rssAddPageButton != null) rssAddPageButton.setEnabled(true);
                if (rssStatus != null && !rssRefreshing) rssStatus.setVisibility(View.GONE);
                refreshRssList();
                PillNotifications.makeText(this, ok ? R.string.rss_page_added
                                : R.string.rss_page_failed,
                        ok ? PillNotifications.LENGTH_SHORT : PillNotifications.LENGTH_LONG).show();
                AppLog.log("RSS", "saved page done entry=" + entryId + " ok=" + ok
                        + (finalFailure == null ? "" : " error=" + finalFailure));
            });
        });
    }

    private void refreshRssFeeds() {
        startRssRefresh(-1);
    }

    private void startRssRefresh(long feedId) {
        if (rssRefreshing) {
            AppLog.log("RSS", "refresh click ignored: already refreshing");
            return;
        }
        AppLog.log("RSS", "refresh start feedId=" + feedId
                + (feedId > 0 ? " single" : " all"));
        rssRefreshing = true;
        if (rssScroll != null) rssScroll.setRefreshing(true);
        if (rssStatus != null) {
            rssStatus.setVisibility(View.VISIBLE);
            rssStatus.setText(R.string.rss_refreshing);
        }
        RssFetcher.RefreshListener listener = new RssFetcher.RefreshListener() {
            @Override
            public void onProgress(int done, int total) {
                if (isFinishing() || isDestroyed() || rssStatus == null) return;
                AppLog.log("RSS", "refresh progress " + done + "/" + total);
                rssStatus.setVisibility(View.VISIBLE);
                rssStatus.setText(getString(R.string.rss_refreshing_progress, done, total));
            }

            @Override
            public void onCancelled() {
                rssRefreshing = false;
                if (isFinishing() || isDestroyed()) return;
                if (rssScroll != null) rssScroll.setRefreshing(false);
                refreshRssList();
                if (rssStatus != null) rssStatus.setVisibility(View.GONE);
                PillNotifications.makeText(MainActivity.this, R.string.rss_refresh_cancelled,
                        PillNotifications.LENGTH_SHORT).show();
                AppLog.log("RSS", "refresh cancelled (UI)");
            }

            @Override
            public void onFinished(int added, int failed) {
                rssRefreshing = false;
                if (isFinishing() || isDestroyed()) return;
                if (rssScroll != null) rssScroll.setRefreshing(false);
                refreshRssList();
                if (rssStatus != null) {
                    rssStatus.setVisibility(View.VISIBLE);
                    String text = failed > 0
                            ? getString(R.string.rss_refresh_done_failed, added, failed)
                            : getString(R.string.rss_refresh_done, added);
                    rssStatus.setText(text);
                    rssStatus.postDelayed(() -> {
                        if (rssStatus != null && !rssRefreshing) {
                            rssStatus.setVisibility(View.GONE);
                        }
                    }, 3000L);
                }
                AppLog.log("RSS", "refresh finished added=" + added + " failed=" + failed);
            }
        };
        if (feedId > 0) RssFetcher.refreshFeed(this, feedId, listener);
        else RssFetcher.refreshAll(this, listener);
    }

    private void pickOpmlFile() {
        AppLog.log("RSS", "OPML picker opened");
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                "text/xml", "application/xml", "text/x-opml",
                "application/x-opml", "application/octet-stream"
        });
        try {
            startActivityForResult(intent, REQUEST_IMPORT_OPML);
        } catch (Exception e) {
            PillNotifications.makeText(this, R.string.rss_import_failed, PillNotifications.LENGTH_SHORT).show();
        }
    }

    private void importOpmlSubscriptions(final Uri uri) {
        AppLog.log("RSS", "OPML import start uri=" + uri);
        try {
            getContentResolver().takePersistableUriPermission(uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (Exception ignored) {
            // Temporary read grant is enough for this import.
        }
        final Context app = getApplicationContext();
        AppExecutors.io().execute(() -> {
            int added = -1;
            try {
                added = RssStore.importOpml(app, uri);
            } catch (Exception failure) {
                AppLog.log("RSS", "OPML import failed: " + failure);
            }
            final int result = added;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                AppLog.log("RSS", "OPML import result added=" + result + " uri=" + uri);
                if (result < 0) {
                    PillNotifications.makeText(this, R.string.rss_import_failed,
                            PillNotifications.LENGTH_SHORT).show();
                } else {
                    PillNotifications.makeText(this, getString(R.string.rss_import_done, result),
                            PillNotifications.LENGTH_SHORT).show();
                    refreshRssList();
                }
            });
        });
    }

    @Override
    protected void onPause() {
        PillNotifications.unregisterActionPillUpdater(this);
        getSharedPreferences(HOME_PREFS, Context.MODE_PRIVATE).edit()
                .putInt(KEY_SELECTED_PAGE, currentPage).commit();
        RssSummarizer.unregisterListener(rssSummaryListener);
        super.onPause();
    }

    private void pickFile() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                "text/*",
                "image/*",
                "application/json",
                "application/xml",
                "application/javascript",
                "application/x-sh",
                "application/x-shellscript",
                "application/x-yaml",
                "application/x-markdown",
                "application/rtf",
                "application/x-rtf",
                "text/rtf",
                "text/richtext",
                "text/vnd.graphviz",
                "application/pdf",
                "application/epub+zip",
                "application/vnd.comicbook+zip",
                "application/x-cbz",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                "application/x-fictionbook+xml",
                "application/fb2+xml",
                "application/x-java-source",
                "application/x-httpd-php",
                "application/x-php",
                "application/x-python",
                "application/x-ruby",
                "application/x-perl",
                "application/x-lua",
                "application/sql",
                "application/toml",
                "application/graphql",
                "application/x-properties",
                "application/x-tex",
                "application/octet-stream"
        });
        try {
            startActivityForResult(intent, REQUEST_OPEN_DOCUMENT);
        } catch (Exception e) {
            new AlertDialog.Builder(this)
                    .setMessage(R.string.no_file_picker)
                    .setPositiveButton(android.R.string.ok, null)
                    .show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null) {
            return;
        }
        if (requestCode == REQUEST_IMPORT_OPML) {
            Uri uri = data.getData();
            if (uri != null) importOpmlSubscriptions(uri);
            return;
        }
        if (requestCode != REQUEST_OPEN_DOCUMENT) {
            return;
        }
        Uri uri = data.getData();
        if (uri == null) {
            return;
        }
        int flags = data.getFlags() & (Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        if (flags != 0) {
            try {
                getContentResolver().takePersistableUriPermission(uri, flags);
            } catch (Exception ignored) {
                // Not every document provider supports persistable grants.
            }
        }
        String name = Util.queryDisplayName(this, uri);
        Intent intent = new Intent(this, ViewerActivity.class);
        intent.setAction(Intent.ACTION_VIEW);
        intent.setDataAndType(uri, Util.guessMimeType(this, uri, name));
        intent.addFlags(flags);
        startActivity(intent);
    }
}
