package com.markoutte.textviewer;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** List of entries for one RSS subscription. */
public class RssFeedActivity extends Activity {
    static final String EXTRA_FEED_ID = "com.markoutte.textviewer.extra.RSS_FEED_ID";

    private static final ExecutorService THUMBNAIL_EXECUTOR = Executors.newFixedThreadPool(2,
            runnable -> {
                Thread thread = new Thread(runnable, "rss-thumbnail");
                thread.setDaemon(true);
                return thread;
            });

    private long feedId;
    private TextView titleView;
    private HomePager pager;
    private LinearLayout favoritesList;
    private LinearLayout newList;
    private LinearLayout readList;
    private LinearLayout searchList;
    private EditText searchInput;
    private String searchQuery = "";
    private PullRefreshScrollView[] refreshScrolls;
    private ImageButton sortButton;
    private ImageButton selectButton;
    private ImageButton markReadButton;
    private ImageButton favoritesModeButton;
    private ImageButton newModeButton;
    private ImageButton readModeButton;
    private ImageButton searchModeButton;
    private boolean selectionMode;
    private final Set<Long> selectedIds = new HashSet<>();
    private boolean sortAscending = true;
    private boolean refreshing;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        setTheme(ThemeUtil.isNight(this) ? R.style.AppTheme_Dark : R.style.AppTheme_Light);
        super.onCreate(savedInstanceState);
        feedId = getIntent() == null ? -1 : getIntent().getLongExtra(EXTRA_FEED_ID, -1);
        if (feedId <= 0) {
            finish();
            return;
        }
        setContentView(R.layout.activity_rss_feed);
        titleView = findViewById(R.id.rss_feed_title);
        ImageButton back = findViewById(R.id.rss_feed_back);
        back.setOnClickListener(v -> finish());
        pager = findViewById(R.id.rss_feed_pager);
        favoritesList = findViewById(R.id.rss_favorites_list);
        newList = findViewById(R.id.rss_new_list);
        readList = findViewById(R.id.rss_read_list);
        searchList = findViewById(R.id.rss_search_list);
        searchInput = findViewById(R.id.rss_search_input);
        refreshScrolls = new PullRefreshScrollView[]{
                findViewById(R.id.rss_favorites_scroll),
                findViewById(R.id.rss_new_scroll),
                findViewById(R.id.rss_read_scroll),
                findViewById(R.id.rss_search_scroll)
        };
        for (PullRefreshScrollView scroll : refreshScrolls) {
            scroll.setOnRefreshListener(this::refreshFeed);
            scroll.setOnRefreshCancelListener(() -> RssFetcher.cancelRefresh());
        }
        sortButton = findViewById(R.id.rss_feed_sort);
        selectButton = findViewById(R.id.rss_feed_select);
        markReadButton = findViewById(R.id.rss_feed_mark_read);
        favoritesModeButton = findViewById(R.id.rss_mode_favorites);
        newModeButton = findViewById(R.id.rss_mode_new);
        readModeButton = findViewById(R.id.rss_mode_read);
        searchModeButton = findViewById(R.id.rss_mode_search);
        favoritesModeButton.setOnClickListener(v -> pager.setCurrentPage(0, true));
        newModeButton.setOnClickListener(v -> pager.setCurrentPage(1, true));
        readModeButton.setOnClickListener(v -> pager.setCurrentPage(2, true));
        searchModeButton.setOnClickListener(v -> pager.setCurrentPage(3, true));
        searchInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                searchQuery = s == null ? "" : s.toString();
                loadSearchResults();
            }
        });
        pager.setOnPageChangeListener(new HomePager.OnPageChangeListener() {
            @Override
            public void onPageSelected(int position) {
                updateModeButtons(position);
                AppLog.log("RSS", "feed page selected feed=" + feedId
                        + " page=" + position);
                if (position == 3) {
                    showSearchKeyboard();
                } else {
                    hideSearchKeyboard();
                }
            }

            @Override
            public void onPageScrolled(float position) {
            }
        });
        pager.setCurrentPage(1, false);
        updateModeButtons(1);
        updateSortButton();
        updateSelectionUi();
        sortButton.setOnClickListener(v -> {
            sortAscending = !sortAscending;
            updateSortButton();
            Toast.makeText(this, sortAscending ? R.string.rss_sort_oldest
                    : R.string.rss_sort_newest, Toast.LENGTH_SHORT).show();
            loadFeed();
        });
        selectButton.setOnClickListener(v -> enterSelectionMode(-1));
        markReadButton.setOnClickListener(v -> markSelectedAsRead());
    }

    @Override
    protected void onResume() {
        super.onResume();
        loadFeed();
    }

    private void enterSelectionMode(long initialId) {
        if (!selectionMode) {
            selectionMode = true;
            selectedIds.clear();
        }
        if (initialId >= 0) selectedIds.add(initialId);
        updateSelectionUi();
        loadFeed();
    }

    private void exitSelectionMode() {
        if (!selectionMode) return;
        selectionMode = false;
        selectedIds.clear();
        updateSelectionUi();
        loadFeed();
    }

    private void showSearchKeyboard() {
        if (searchInput == null) return;
        searchInput.postDelayed(() -> {
            if (isFinishing() || isDestroyed() || pager == null
                    || pager.getCurrentPage() != 3) {
                return;
            }
            searchInput.requestFocus();
            android.view.inputmethod.InputMethodManager imm =
                    (android.view.inputmethod.InputMethodManager) getSystemService(
                            INPUT_METHOD_SERVICE);
            if (imm != null) {
                imm.showSoftInput(searchInput,
                        android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
            }
        }, 60L);
    }

    private void hideSearchKeyboard() {
        if (searchInput == null) return;
        android.view.inputmethod.InputMethodManager imm =
                (android.view.inputmethod.InputMethodManager) getSystemService(
                        INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(searchInput.getWindowToken(), 0);
        searchInput.clearFocus();
    }

    private void updateSelectionUi() {
        if (selectButton == null || markReadButton == null) return;
        selectButton.setVisibility(selectionMode ? android.view.View.GONE
                : android.view.View.VISIBLE);
        markReadButton.setVisibility(selectionMode ? android.view.View.VISIBLE
                : android.view.View.GONE);
        boolean hasSelection = !selectedIds.isEmpty();
        markReadButton.setEnabled(hasSelection);
        markReadButton.setAlpha(hasSelection ? 1f : 0.35f);
    }

    private void onEntrySelectionChanged(long entryId, boolean selected) {
        if (selected) selectedIds.add(entryId);
        else selectedIds.remove(entryId);
        updateSelectionUi();
    }

    private void markSelectedAsRead() {
        if (selectedIds.isEmpty()) return;
        int count = 0;
        for (Long id : new ArrayList<>(selectedIds)) {
            if (id != null) {
                RssStore.markEntryRead(this, id);
                count++;
            }
        }
        selectionMode = false;
        selectedIds.clear();
        updateSelectionUi();
        loadFeed();
        AppLog.log("RSS", "entries marked read count=" + count + " feed=" + feedId);
        Toast.makeText(this, R.string.rss_marked_read, Toast.LENGTH_SHORT).show();
    }

    @Override
    public void onBackPressed() {
        if (selectionMode) {
            exitSelectionMode();
            return;
        }
        super.onBackPressed();
    }

    private void setScrollsRefreshing(boolean value) {
        if (refreshScrolls == null) return;
        for (PullRefreshScrollView scroll : refreshScrolls) {
            if (scroll != null) scroll.setRefreshing(value);
        }
    }

    private void updateModeButtons(int position) {
        if (favoritesModeButton == null) return;
        int selectedColor = color(R.color.accent);
        int normalColor = color(R.color.text_secondary);
        if (position == 0) {
            favoritesModeButton.setImageResource(R.drawable.ic_bookmark_filled);
        } else {
            favoritesModeButton.setImageResource(R.drawable.ic_bookmark_outline);
        }
        ImageButton[] buttons = {favoritesModeButton, newModeButton, readModeButton,
                searchModeButton};
        for (int i = 0; i < buttons.length; i++) {
            boolean selected = i == position;
            ImageButton button = buttons[i];
            button.setColorFilter(selected ? selectedColor : normalColor);
            button.setAlpha(selected ? 1f : 0.45f);
            button.setScaleX(selected ? 1.12f : 1f);
            button.setScaleY(selected ? 1.12f : 1f);
        }
    }

    private void refreshFeed() {
        if (refreshing) return;
        refreshing = true;
        setScrollsRefreshing(true);
        AppLog.log("RSS", "single feed refresh start feed=" + feedId
                + " source=pull");
        Toast.makeText(this, R.string.rss_refreshing, Toast.LENGTH_SHORT).show();
        RssFetcher.refreshFeed(this, feedId, new RssFetcher.RefreshListener() {
            @Override
            public void onProgress(int done, int total) {
            }

            @Override
            public void onCancelled() {
                refreshing = false;
                if (isFinishing() || isDestroyed()) return;
                setScrollsRefreshing(false);
                AppLog.log("RSS", "single feed refresh cancelled feed=" + feedId);
                Toast.makeText(RssFeedActivity.this, R.string.rss_refresh_cancelled,
                        Toast.LENGTH_SHORT).show();
            }

            @Override
            public void onFinished(int added, int failed) {
                refreshing = false;
                if (isFinishing() || isDestroyed()) return;
                setScrollsRefreshing(false);
                AppLog.log("RSS", "single feed refresh finished feed=" + feedId
                        + " added=" + added + " failed=" + failed);
                loadFeed();
                String message = failed > 0
                        ? getString(R.string.rss_refresh_done_failed, added, failed)
                        : getString(R.string.rss_refresh_done, added);
                Toast.makeText(RssFeedActivity.this, message, Toast.LENGTH_SHORT).show();
            }
        });
    }

    private void loadFeed() {
        RssStore.Feed feed = RssStore.getFeed(this, feedId);
        if (feed == null) {
            AppLog.log("RSS", "feed screen missing feed=" + feedId);
            finish();
            return;
        }
        String title = feed.title == null || feed.title.trim().isEmpty()
                ? RssStore.fallbackTitle(feed.url) : feed.title;
        titleView.setText(title);
        List<RssStore.Entry> entries = RssStore.getEntries(this, feedId);
        entries.sort(this::compareEntries);
        List<RssStore.Entry> unread = new ArrayList<>();
        List<RssStore.Entry> favorites = new ArrayList<>();
        List<RssStore.Entry> read = new ArrayList<>();
        for (RssStore.Entry entry : entries) {
            if (entry == null) continue;
            if (entry.saved) favorites.add(entry);
            else if (entry.read) read.add(entry);
            else unread.add(entry);
        }
        AppLog.log("RSS", "feed screen loaded feed=" + feedId + " title=" + title
                + " entries=" + entries.size() + " unread=" + unread.size()
                + " favorites=" + favorites.size() + " read=" + read.size()
                + " sortAscending=" + sortAscending);
        populateList(favoritesList, favorites, R.string.rss_favorites_empty,
                RssEntryActivity.CATEGORY_FAVORITES);
        populateList(newList, unread, R.string.rss_entries_empty,
                RssEntryActivity.CATEGORY_NEW);
        populateList(readList, read, R.string.rss_read_empty,
                RssEntryActivity.CATEGORY_READ);
        loadSearchResults();
    }

    private int compareEntries(RssStore.Entry left, RssStore.Entry right) {
        long lt = left.publishedAt > 0 ? left.publishedAt : left.fetchedAt;
        long rt = right.publishedAt > 0 ? right.publishedAt : right.fetchedAt;
        int cmp = Long.compare(lt, rt);
        if (cmp == 0) cmp = Long.compare(left.id, right.id);
        return sortAscending ? cmp : -cmp;
    }

    private void loadSearchResults() {
        if (searchList == null) return;
        searchList.removeAllViews();
        String query = searchQuery == null ? "" : searchQuery.trim();
        if (query.isEmpty()) {
            addEmptyView(searchList, R.string.rss_search_prompt);
            return;
        }
        String[] tokens = query.toLowerCase(java.util.Locale.ROOT).split("\\s+");
        List<RssStore.Entry> entries = RssStore.getEntries(this, feedId);
        entries.sort(this::compareEntries);
        List<RssStore.Entry> results = new ArrayList<>();
        for (RssStore.Entry entry : entries) {
            if (entry != null && matchesSearch(entry, tokens)) results.add(entry);
        }
        boolean otherFeeds = false;
        java.util.Map<Long, String> feedTitles = new java.util.HashMap<>();
        if (results.isEmpty()) {
            otherFeeds = true;
            List<RssStore.Feed> feeds = RssStore.getFeeds(this);
            for (RssStore.Feed feed : feeds) {
                if (feed == null || feed.id == feedId) continue;
                String feedTitle = feed.title == null || feed.title.trim().isEmpty()
                        ? RssStore.fallbackTitle(feed.url) : feed.title.trim();
                List<RssStore.Entry> feedEntries = RssStore.getEntries(this, feed.id);
                boolean addedFromFeed = false;
                for (RssStore.Entry entry : feedEntries) {
                    if (entry != null && matchesSearch(entry, tokens)) {
                        results.add(entry);
                        addedFromFeed = true;
                    }
                }
                if (addedFromFeed) feedTitles.put(feed.id, feedTitle);
            }
            results.sort(this::compareEntries);
        }
        AppLog.log("RSS", "feed search feed=" + feedId + " query=" + query
                + " results=" + results.size() + " otherFeeds=" + otherFeeds);
        if (results.isEmpty()) {
            addEmptyView(searchList, R.string.rss_search_empty);
            return;
        }
        for (RssStore.Entry entry : results) {
            String sourceLabel = null;
            if (entry.feedId != feedId) {
                String feedTitle = feedTitles.get(entry.feedId);
                if (feedTitle != null) {
                    sourceLabel = getString(R.string.rss_search_source, feedTitle);
                }
            }
            addEntryCard(searchList, entry, inferCategory(entry), sourceLabel);
        }
    }

    private static boolean matchesSearch(RssStore.Entry entry, String[] tokens) {
        String haystack = joinSearchText(entry.title, entry.summary, entry.content,
                entry.extractedText, entry.link).toLowerCase(java.util.Locale.ROOT);
        for (String token : tokens) {
            if (token != null && !token.isEmpty() && !haystack.contains(token)) {
                return false;
            }
        }
        return true;
    }

    private static String joinSearchText(String... values) {
        StringBuilder out = new StringBuilder();
        for (String value : values) {
            if (value == null || value.trim().isEmpty()) continue;
            if (out.length() > 0) out.append(' ');
            out.append(value);
        }
        return out.toString();
    }

    private static String inferCategory(RssStore.Entry entry) {
        if (entry.saved) return RssEntryActivity.CATEGORY_FAVORITES;
        if (entry.read) return RssEntryActivity.CATEGORY_READ;
        return RssEntryActivity.CATEGORY_NEW;
    }

    private void addEmptyView(LinearLayout target, int textRes) {
        TextView empty = new TextView(this);
        empty.setText(textRes);
        empty.setTextColor(color(R.color.text_secondary));
        empty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        empty.setGravity(Gravity.CENTER);
        empty.setPadding(0, dp(40), 0, dp(40));
        target.addView(empty, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private void populateList(LinearLayout target, List<RssStore.Entry> entries,
                              int emptyRes, String category) {
        if (target == null) return;
        target.removeAllViews();
        if (entries.isEmpty()) {
            addEmptyView(target, emptyRes);
            return;
        }
        for (RssStore.Entry entry : entries) addEntryCard(target, entry, category, null);
    }

    private void updateSortButton() {
        if (sortButton == null) return;
        sortButton.setContentDescription(getString(sortAscending
                ? R.string.rss_sort_oldest : R.string.rss_sort_newest));
        sortButton.setRotation(sortAscending ? 0f : 180f);
    }

    private void addEntryCard(LinearLayout target, final RssStore.Entry entry,
                              final String category, String sourceFeedLabel) {
        LinearLayout rowContainer = new LinearLayout(this);
        rowContainer.setOrientation(LinearLayout.HORIZONTAL);
        rowContainer.setGravity(Gravity.CENTER_VERTICAL);
        if (selectionMode) {
            final CheckBox checkBox = new CheckBox(this);
            checkBox.setChecked(selectedIds.contains(entry.id));
            checkBox.setContentDescription(getString(R.string.comments_select));
            checkBox.setOnCheckedChangeListener((button, checked) ->
                    onEntrySelectionChanged(entry.id, checked));
            rowContainer.addView(checkBox, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setClickable(true);
        card.setFocusable(true);
        card.setBackgroundResource(R.drawable.note_card_background);
        card.setPadding(dp(14), dp(12), dp(14), dp(12));

        if (sourceFeedLabel != null && !sourceFeedLabel.trim().isEmpty()) {
            TextView source = new TextView(this);
            source.setText(sourceFeedLabel.trim());
            source.setTextColor(color(R.color.accent));
            source.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            source.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            source.setMaxLines(1);
            source.setEllipsize(android.text.TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams sourceParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            sourceParams.bottomMargin = dp(4);
            card.addView(source, sourceParams);
        }

        TextView title = new TextView(this);
        String titleText = entry.title == null ? "" : entry.title.trim();
        if (titleText.isEmpty()) titleText = entry.link == null ? "" : entry.link;
        title.setText(titleText);
        title.setTextColor(color(R.color.text_primary));
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setMaxLines(2);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        card.addView(title, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        boolean hasThumbnail = (entry.imageUrl != null && !entry.imageUrl.trim().isEmpty())
                || hasLocalArticleImage(entry.id);
        if (hasThumbnail) {
            final ImageView thumb = new ImageView(this);
            thumb.setScaleType(ImageView.ScaleType.FIT_CENTER);
            thumb.setBackgroundColor(color(R.color.surface));
            thumb.setVisibility(View.GONE);
            LinearLayout.LayoutParams thumbParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            thumbParams.topMargin = dp(8);
            thumbParams.gravity = Gravity.CENTER_HORIZONTAL;
            card.addView(thumb, thumbParams);
            final long thumbEntryId = entry.id;
            final RssStore.Entry thumbEntry = entry;
            final android.content.Context appContext = getApplicationContext();
            thumb.setTag(thumbEntryId);
            THUMBNAIL_EXECUTOR.execute(() -> {
                Bitmap bitmap = RssFetcher.loadEntryThumbnail(appContext, thumbEntry);
                if (bitmap == null) return;
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    Object tag = thumb.getTag();
                    if (!(tag instanceof Long) || ((Long) tag) != thumbEntryId) return;
                    if (!thumb.isAttachedToWindow()) return;
                    int cardWidth = card.getWidth()
                            - card.getPaddingLeft() - card.getPaddingRight();
                    if (cardWidth <= 0) {
                        cardWidth = getResources().getDisplayMetrics().widthPixels
                                - dp(32) - dp(28);
                    }
                    int maxHeight = getResources().getDisplayMetrics().heightPixels;
                    int bitmapWidth = Math.max(1, bitmap.getWidth());
                    int bitmapHeight = Math.max(1, bitmap.getHeight());
                    int targetWidth = Math.max(1, cardWidth);
                    int targetHeight = Math.max(1, Math.round(
                            (float) targetWidth * bitmapHeight / bitmapWidth));
                    if (targetHeight > maxHeight) {
                        targetHeight = maxHeight;
                        targetWidth = Math.max(1, Math.round(
                                (float) maxHeight * bitmapWidth / bitmapHeight));
                    }
                    LinearLayout.LayoutParams params =
                            (LinearLayout.LayoutParams) thumb.getLayoutParams();
                    params.width = targetWidth;
                    params.height = targetHeight;
                    params.gravity = Gravity.CENTER_HORIZONTAL;
                    thumb.setLayoutParams(params);
                    thumb.setImageBitmap(bitmap);
                    thumb.setVisibility(View.VISIBLE);
                });
            });
        }

        String snippet = entrySnippet(entry);
        if (!snippet.isEmpty()) {
            TextView body = new TextView(this);
            body.setText(snippet);
            body.setTextColor(color(R.color.text_secondary));
            body.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
            body.setMaxLines(2);
            body.setEllipsize(android.text.TextUtils.TruncateAt.END);
            body.setLineSpacing(0f, 1.12f);
            LinearLayout.LayoutParams bodyParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            bodyParams.topMargin = dp(4);
            card.addView(body, bodyParams);
        }

        TextView date = new TextView(this);
        long time = entry.publishedAt > 0 ? entry.publishedAt : entry.fetchedAt;
        date.setText(CommentStore.formatTimestamp(this, time));
        date.setTextColor(color(R.color.text_secondary));
        date.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        LinearLayout.LayoutParams dateParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dateParams.topMargin = dp(6);
        card.addView(date, dateParams);

        card.setOnClickListener(v -> {
            if (selectionMode) {
                toggleEntrySelection(entry.id, rowContainer);
                return;
            }
            AppLog.log("RSS", "entry click id=" + entry.id + " feed=" + feedId
                    + " read=" + entry.read + " category=" + category
                    + " sortAscending=" + sortAscending);
            Intent intent = new Intent(this, RssEntryActivity.class);
            intent.putExtra(RssEntryActivity.EXTRA_ENTRY_ID, entry.id);
            intent.putExtra(RssEntryActivity.EXTRA_CATEGORY, category);
            intent.putExtra(RssEntryActivity.EXTRA_SORT_ASCENDING, sortAscending);
            startActivity(intent);
        });
        card.setOnLongClickListener(v -> {
            if (selectionMode) {
                toggleEntrySelection(entry.id, rowContainer);
            } else {
                v.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
                enterSelectionMode(entry.id);
            }
            return true;
        });
        LinearLayout.LayoutParams cardParams = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        if (selectionMode) cardParams.leftMargin = dp(4);
        rowContainer.addView(card, cardParams);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        params.bottomMargin = dp(8);
        target.addView(rowContainer, params);
    }

    private void toggleEntrySelection(long entryId, View rowContainer) {
        for (int i = 0; i < ((android.view.ViewGroup) rowContainer).getChildCount(); i++) {
            View child = ((android.view.ViewGroup) rowContainer).getChildAt(i);
            if (child instanceof CheckBox) {
                CheckBox box = (CheckBox) child;
                box.setChecked(!box.isChecked());
                return;
            }
        }
        if (selectedIds.contains(entryId)) selectedIds.remove(entryId);
        else selectedIds.add(entryId);
        updateSelectionUi();
    }

    private boolean hasLocalArticleImage(long entryId) {
        try {
            File dir = new File(RssStore.articlesDir(this), String.valueOf(entryId));
            File[] files = dir.listFiles();
            if (files == null) return false;
            for (File file : files) {
                if (file == null || !file.isFile()) continue;
                String name = file.getName().toLowerCase(java.util.Locale.US);
                if (name.startsWith("img_") && (name.endsWith(".jpg")
                        || name.endsWith(".jpeg") || name.endsWith(".png")
                        || name.endsWith(".gif") || name.endsWith(".webp")
                        || name.endsWith(".bmp"))) {
                    return true;
                }
            }
        } catch (Exception ignored) {
            // Best effort.
        }
        return false;
    }

    private static String entrySnippet(RssStore.Entry entry) {
        // Always prefer the original RSS description/content for list cards,
        // even after the full article text has been extracted.
        String text = firstNonEmpty(entry.content, entry.summary, entry.extractedText);
        if (text == null) return "";
        String clean = RssFetcher.cleanHtml(text).replaceAll("\\s+", " ").trim();
        if (clean.length() > 240) clean = clean.substring(0, 240) + "…";
        return clean;
    }

    private static String firstNonEmpty(String... values) {
        for (String value : values) {
            if (value != null && !value.trim().isEmpty()) return value;
        }
        return null;
    }

    private int color(int res) {
        return getResources().getColor(res);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
