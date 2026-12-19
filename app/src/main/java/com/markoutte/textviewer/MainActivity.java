package com.markoutte.textviewer;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.InputStream;
import java.util.List;

/** Main screen with three swipeable pages: notes, footnotes and recent documents. */
public class MainActivity extends NotesActivity {

    private static final int REQUEST_OPEN_DOCUMENT = 1001;
    private static final String ACTION_NEW_NOTE =
            "com.markoutte.textviewer.action.NEW_NOTE";
    private static final String ACTION_NEW_CANVAS =
            "com.markoutte.textviewer.action.NEW_CANVAS";
    private static final String ACTION_RECORD_AUDIO =
            "com.markoutte.textviewer.action.RECORD_AUDIO";
    private static final String ACTION_TAKE_PHOTO =
            "com.markoutte.textviewer.action.TAKE_PHOTO";
    private static final String HOME_PREFS = "home_screen";
    private static final String KEY_SELECTED_PAGE = "selected_page";
    private static final int PAGE_NOTES = 0;
    private static final int PAGE_COMMENTS = 1;
    private static final int PAGE_RECENT = 2;
    private static final int PAGE_COUNT = 3;
    private static final int SHORTCUT_AUDIO = 1;
    private static final int SHORTCUT_PHOTO = 2;

    private int appInfoTapCount;
    private int pendingShortcut;
    private HomePager pager;
    private PageDotsView pageDots;
    private LinearLayout commentsList;
    private ScrollView commentsScroll;
    private ScrollView recentScroll;
    private View commentsToolbar;
    private View commentsToolbarDivider;
    private View recentToolbar;
    private View recentToolbarDivider;
    private View recentActionPill;
    private TextView appInfo;
    private View[] pageHeaders;
    private View[] pageDividers;
    private View[] bottomChromes;
    private ScrollView[] pageScrolls;
    private final int[] headerFullHeights = new int[PAGE_COUNT];
    private final ValueAnimator[] headerAnimators = new ValueAnimator[PAGE_COUNT];
    private final int[] lastScrollY = new int[PAGE_COUNT];
    private final boolean[] chromeHidden = new boolean[PAGE_COUNT];
    private final float[] bottomHide = new float[PAGE_COUNT];
    private final float[] pagerPillDistance = new float[PAGE_COUNT];
    private final ValueAnimator[] bottomAnimators = new ValueAnimator[PAGE_COUNT];
    private int currentPage = PAGE_NOTES;
    private int nearestPage = PAGE_NOTES;

    @Override
    protected boolean hostManagesLayout() {
        return true;
    }

    @Override
    protected boolean hostHandlesNotesScroll() {
        return true;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        AppLog.init(getApplicationContext());
        AppShortcuts.clearDynamicShortcuts(this);
        AppLog.log("UI", "MainActivity.onCreate");
        super.onCreate(savedInstanceState);
        if (handleShortcut(getIntent())) return;
        setContentView(R.layout.activity_main);
        bindNotesPage();
        setupHome();
        int initialPage = loadSelectedPage();
        if (pendingShortcut != 0) initialPage = PAGE_NOTES;
        pager.setCurrentPage(initialPage, false);
        updatePillPagerOffsets(initialPage);
        if (pendingShortcut != 0) {
            saveSelectedPage(PAGE_NOTES);
            runPendingShortcut();
        }
    }

    private void setupHome() {
        pager = findViewById(R.id.home_pager);
        pageDots = findViewById(R.id.home_page_dots);
        commentsList = findViewById(R.id.all_comments_list);
        commentsScroll = findViewById(R.id.comments_scroll);
        recentScroll = findViewById(R.id.recent_files_scroll);
        commentsToolbar = findViewById(R.id.comments_toolbar);
        commentsToolbarDivider = findViewById(R.id.comments_toolbar_divider);
        recentToolbar = findViewById(R.id.recent_toolbar);
        recentToolbarDivider = findViewById(R.id.recent_toolbar_divider);
        recentActionPill = findViewById(R.id.recent_action_pill);
        appInfo = findViewById(R.id.app_info);
        View notesBack = findViewById(R.id.notes_back);
        if (notesBack != null) notesBack.setVisibility(View.GONE);
        View openFolder = findViewById(R.id.recent_open_folder);
        openFolder.setOnClickListener(v -> pickFile());
        View newDocument = findViewById(R.id.recent_new_document);
        newDocument.setOnClickListener(v -> NewDocument.startPicker(this));
        appInfo.setText(getString(R.string.app_info, BuildConfig.VERSION_NAME,
                BuildConfig.VERSION_CODE, BuildConfig.BUILD_TIME));
        appInfo.setOnClickListener(v -> {
            appInfoTapCount++;
            if (appInfoTapCount >= 5) {
                appInfoTapCount = 0;
                AppLog.showDialog(this);
            }
        });
        pageHeaders = new View[]{notesToolbar, commentsToolbar, recentToolbar};
        pageDividers = new View[]{notesToolbarDivider, commentsToolbarDivider,
                recentToolbarDivider};
        bottomChromes = new View[]{actionPill, appInfo, recentActionPill};
        pageScrolls = new ScrollView[]{scroll, commentsScroll, recentScroll};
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

    private int loadSelectedPage() {
        SharedPreferences prefs = getSharedPreferences(HOME_PREFS, Context.MODE_PRIVATE);
        int page = prefs.getInt(KEY_SELECTED_PAGE, PAGE_NOTES);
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
        if (pageDots != null) pageDots.setSelectedPage(page);
        saveSelectedPage(page);
        showPageChrome(page);
        resetScrollTracking(page);
        if (page == PAGE_COMMENTS) {
            AllCommentsActivity.refreshComments(this, commentsList);
            resetScrollTracking(page);
        } else if (page == PAGE_RECENT) {
            refreshRecentFiles();
            resetScrollTracking(page);
        }
        applyBottomTranslation(PAGE_NOTES);
        applyBottomTranslation(PAGE_COMMENTS);
        applyBottomTranslation(PAGE_RECENT);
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
        pagerPillDistance[PAGE_NOTES] = Math.max(0f,
                Math.min(1f, Math.abs(position - PAGE_NOTES)));
        pagerPillDistance[PAGE_RECENT] = Math.max(0f,
                Math.min(1f, Math.abs(position - PAGE_RECENT)));
        applyBottomTranslation(PAGE_NOTES);
        applyBottomTranslation(PAGE_RECENT);
    }

    private void onPageListScrolled(int page) {
        ScrollView scrollView = pageScrolls == null ? null : pageScrolls[page];
        if (scrollView == null) return;
        int y = scrollView.getScrollY();
        int dy = y - lastScrollY[page];
        lastScrollY[page] = y;
        if (page != currentPage) return;
        if (page == PAGE_NOTES && (searchActive || suppressChromeScroll)) return;
        if (y <= dp(4)) {
            setChromeHidden(page, false);
            return;
        }
        int threshold = dp(6);
        if (dy > threshold) setChromeHidden(page, true);
        else if (dy < -threshold) setChromeHidden(page, false);
    }

    private void resetScrollTracking(int page) {
        ScrollView scrollView = pageScrolls == null ? null : pageScrolls[page];
        lastScrollY[page] = scrollView == null ? 0 : scrollView.getScrollY();
    }

    private void showPageChrome(int page) {
        setChromeHidden(page, false);
    }

    private void setChromeHidden(int page, boolean hidden) {
        if (chromeHidden[page] == hidden) return;
        chromeHidden[page] = hidden;
        animateHeader(page, hidden);
        animateBottom(page, hidden);
    }

    private void animateHeader(final int page, boolean hidden) {
        View header = pageHeaders == null ? null : pageHeaders[page];
        if (header == null) return;
        ValueAnimator old = headerAnimators[page];
        headerAnimators[page] = null;
        if (old != null) old.cancel();
        if (headerFullHeights[page] <= 0 && header.getHeight() > 0) {
            headerFullHeights[page] = header.getHeight();
        }
        int full = headerFullHeights[page] > 0 ? headerFullHeights[page] : dp(52);
        ViewGroup.LayoutParams params = header.getLayoutParams();
        int start = params.height >= 0 ? params.height
                : (hidden ? header.getHeight() : 0);
        if (!hidden) header.setVisibility(View.VISIBLE);
        View divider = pageDividers == null ? null : pageDividers[page];
        if (divider != null) {
            divider.setVisibility(hidden ? View.GONE : View.VISIBLE);
        }
        final int target = hidden ? 0 : full;
        final ValueAnimator animator = ValueAnimator.ofInt(start, target);
        animator.setDuration(180L);
        animator.addUpdateListener(animation -> {
            ViewGroup.LayoutParams lp = header.getLayoutParams();
            lp.height = (Integer) animation.getAnimatedValue();
            header.setLayoutParams(lp);
        });
        animator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                if (headerAnimators[page] != animator) return;
                if (!chromeHidden[page]) {
                    ViewGroup.LayoutParams lp = header.getLayoutParams();
                    lp.height = headerFullHeights[page] > 0
                            ? headerFullHeights[page] : ViewGroup.LayoutParams.WRAP_CONTENT;
                    header.setLayoutParams(lp);
                    header.setVisibility(View.VISIBLE);
                } else {
                    header.setVisibility(View.GONE);
                }
            }
        });
        headerAnimators[page] = animator;
        animator.start();
    }

    private void animateBottom(final int page, boolean hidden) {
        View bottom = bottomChromes == null ? null : bottomChromes[page];
        if (bottom == null) return;
        ValueAnimator old = bottomAnimators[page];
        bottomAnimators[page] = null;
        if (old != null) old.cancel();
        final float from = bottomHide[page];
        final float to = hidden ? 1f : 0f;
        if (from == to) {
            applyBottomTranslation(page);
            return;
        }
        ValueAnimator animator = ValueAnimator.ofFloat(from, to);
        animator.setDuration(hidden ? 140L : 180L);
        animator.addUpdateListener(animation -> {
            bottomHide[page] = (Float) animation.getAnimatedValue();
            applyBottomTranslation(page);
        });
        bottomAnimators[page] = animator;
        animator.start();
    }

    private void applyBottomTranslation(int page) {
        View bottom = bottomChromes == null ? null : bottomChromes[page];
        if (bottom == null) return;
        float distance;
        if (page == PAGE_COMMENTS) {
            distance = bottomHide[page];
        } else {
            distance = Math.max(bottomHide[page], pagerPillDistance[page]);
        }
        float slide = bottomSlideDistance(page);
        if (page == PAGE_NOTES) {
            setNotesPillSlide(distance * slide);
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

    @Override
    protected void onSearchActiveChanged(boolean active) {
        if (pager != null) pager.setPagingEnabled(!active);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        boolean handled = handleShortcut(intent);
        if (!handled && pendingShortcut != 0) {
            if (pager != null) pager.setCurrentPage(PAGE_NOTES, true);
            runPendingShortcut();
        }
    }

    private boolean handleShortcut(Intent intent) {
        if (intent == null) return false;
        String action = intent.getAction();
        if (!ACTION_NEW_NOTE.equals(action)
                && !ACTION_NEW_CANVAS.equals(action)
                && !ACTION_RECORD_AUDIO.equals(action)
                && !ACTION_TAKE_PHOTO.equals(action)) {
            return false;
        }
        intent.setAction(null);
        if (ACTION_NEW_NOTE.equals(action)) {
            File created = NoteStore.createUntitledNote(this, NoteStore.root(this));
            if (created == null) {
                Toast.makeText(this, R.string.notes_create_failed,
                        Toast.LENGTH_SHORT).show();
                return false;
            }
            Intent editor = new Intent(this, NoteEditorActivity.class);
            editor.putExtra(NoteEditorActivity.EXTRA_NOTE_PATH, created.getAbsolutePath());
            editor.putExtra(NoteEditorActivity.EXTRA_NEW_NOTE, true);
            startActivity(editor);
            finish();
            return true;
        }
        if (ACTION_NEW_CANVAS.equals(action)) {
            File created = NoteStore.createUntitledCanvas(this, NoteStore.root(this));
            if (created == null) {
                Toast.makeText(this, R.string.notes_create_failed,
                        Toast.LENGTH_SHORT).show();
                return false;
            }
            Intent canvas = new Intent(this, CanvasActivity.class);
            canvas.putExtra(CanvasActivity.EXTRA_CANVAS_PATH, created.getAbsolutePath());
            startActivity(canvas);
            finish();
            return true;
        }
        if (ACTION_RECORD_AUDIO.equals(action)) {
            pendingShortcut = SHORTCUT_AUDIO;
            return false;
        }
        pendingShortcut = SHORTCUT_PHOTO;
        return false;
    }

    private void runPendingShortcut() {
        if (pendingShortcut == 0) return;
        int action = pendingShortcut;
        pendingShortcut = 0;
        if (action == SHORTCUT_AUDIO) {
            requestAudioShortcut();
        } else if (action == SHORTCUT_PHOTO) {
            requestPhotoShortcut();
        }
    }

    private void showColorPickerDialog() {
        DisplayMetrics metrics = getResources().getDisplayMetrics();
        int size = Math.min(metrics.widthPixels - dp(48),
                metrics.heightPixels - dp(160));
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

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void refreshRecentFiles() {
        LinearLayout list = findViewById(R.id.recent_files_list);
        if (list == null) return;
        list.removeAllViews();
        List<RecentFiles.Entry> entries = RecentFiles.load(this);
        float density = getResources().getDisplayMetrics().density;
        int primary = getResources().getColor(R.color.text_primary);
        int secondary = getResources().getColor(R.color.text_secondary);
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
        for (final RecentFiles.Entry entry : entries) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(Math.round(10 * density), Math.round(9 * density),
                    Math.round(10 * density), Math.round(9 * density));
            if (ripple != 0) row.setBackgroundResource(ripple);
            row.setClickable(true);
            row.setOnClickListener(v -> openRecent(entry));

            TextView nameView = new TextView(this);
            nameView.setText(entry.name == null || entry.name.isEmpty()
                    ? getString(R.string.default_file_name) : entry.name);
            nameView.setTextColor(primary);
            nameView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
            nameView.setTypeface(Typeface.DEFAULT, Typeface.NORMAL);
            nameView.setMaxLines(1);
            nameView.setEllipsize(TextUtils.TruncateAt.MIDDLE);
            row.addView(nameView, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT));

            if (entry.folder != null && !entry.folder.isEmpty()) {
                TextView folderView = new TextView(this);
                folderView.setText(entry.folder);
                folderView.setTextColor(secondary);
                folderView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
                folderView.setMaxLines(1);
                folderView.setEllipsize(TextUtils.TruncateAt.START);
                row.addView(folderView, new LinearLayout.LayoutParams(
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
                row.addView(meta, new LinearLayout.LayoutParams(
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

    private void openRecent(RecentFiles.Entry entry) {
        if (entry == null) return;
        try {
            Intent intent = new Intent(this, ViewerActivity.class);
            intent.setAction(Intent.ACTION_VIEW);
            if (entry.uri != null && canOpenRecentUri(Uri.parse(entry.uri))) {
                Uri uri = Uri.parse(entry.uri);
                String name = entry.name;
                String mime = entry.mime != null && !entry.mime.isEmpty()
                        ? entry.mime : Util.guessMimeType(this, uri, name);
                intent.setDataAndType(uri, mime);
                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                        | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            } else if (entry.cachePath != null && new File(entry.cachePath).isFile()) {
                intent.putExtra(ViewerActivity.EXTRA_LOCAL_PATH, entry.cachePath);
            } else if (entry.localPath != null && new File(entry.localPath).isFile()) {
                intent.putExtra(ViewerActivity.EXTRA_LOCAL_PATH, entry.localPath);
            } else if (entry.uri != null) {
                Uri uri = Uri.parse(entry.uri);
                String name = entry.name;
                String mime = entry.mime != null && !entry.mime.isEmpty()
                        ? entry.mime : Util.guessMimeType(this, uri, name);
                intent.setDataAndType(uri, mime);
                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                        | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            } else {
                return;
            }
            startActivity(intent);
        } catch (Exception e) {
            Toast.makeText(this, R.string.location_unavailable, Toast.LENGTH_SHORT).show();
        }
    }

    private boolean canOpenRecentUri(Uri uri) {
        if (uri == null) return false;
        try (InputStream input = getContentResolver().openInputStream(uri)) {
            return input != null;
        } catch (Exception ignored) {
            return false;
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        StorageAccess.rememberAccess(this);
        refreshRecentFiles();
        AllCommentsActivity.refreshComments(this, commentsList);
        if (pager != null) {
            showPageChrome(currentPage);
            resetScrollTracking(currentPage);
            updatePillPagerOffsets(pager.getCurrentPosition());
        }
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
                "text/vnd.graphviz",
                "application/pdf",
                "application/epub+zip",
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
        if (requestCode == NewDocument.REQUEST_CODE) {
            NewDocument.openCreated(this, data);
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
