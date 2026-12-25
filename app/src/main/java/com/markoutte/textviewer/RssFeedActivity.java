package com.markoutte.textviewer;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.transition.ChangeBounds;
import android.transition.TransitionManager;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.AccelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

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
    private CheckBox selectAllCheckBox;
    private ImageButton markReadButton;
    private ImageButton backButton;
    private View modeGroup;
    private View pillView;
    private boolean animateSelectionEntryCheckBoxes;
    private ValueAnimator selectionCheckBoxAnimator;
    private ImageButton favoritesModeButton;
    private ImageButton newModeButton;
    private ImageButton readModeButton;
    private ImageButton searchModeButton;
    private boolean selectionMode;
    private boolean updatingSelectionCheckBoxes;
    private final Set<Long> selectedIds = new HashSet<>();
    private final Set<Long> selectableFeedEntryIds = new HashSet<>();
    private final Set<Long> searchResultIds = new HashSet<>();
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
        backButton = findViewById(R.id.rss_feed_back);
        backButton.setOnClickListener(v -> {
            if (selectionMode) exitSelectionMode();
            else finish();
        });
        pager = findViewById(R.id.rss_feed_pager);
        favoritesList = findViewById(R.id.rss_favorites_list);
        newList = findViewById(R.id.rss_new_list);
        readList = findViewById(R.id.rss_read_list);
        searchList = findViewById(R.id.rss_search_list);
        for (LinearLayout list : new LinearLayout[]{favoritesList, newList,
                readList, searchList}) {
            if (list != null) {
                list.setClipChildren(false);
                list.setClipToPadding(false);
            }
        }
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
        selectAllCheckBox = findViewById(R.id.rss_feed_select_all);
        markReadButton = findViewById(R.id.rss_feed_mark_read);
        modeGroup = findViewById(R.id.rss_feed_mode_group);
        pillView = findViewById(R.id.rss_feed_pill);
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
        updateSelectionUi();
        if (selectAllCheckBox != null) {
            selectAllCheckBox.setOnCheckedChangeListener((button, checked) -> {
                if (updatingSelectionCheckBoxes || !selectionMode) return;
                setAllEntriesSelected(checked);
            });
        }
        markReadButton.setOnClickListener(v -> markSelectedAsRead());
    }

    @Override
    public void onConfigurationChanged(android.content.res.Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (pager != null) pager.requestLayout();
    }

    @Override
    protected void onResume() {
        super.onResume();
        loadFeed();
        PillNotifications.registerActionPillUpdater(this, this::updateActionPillForNotification);
    }

    @Override
    protected void onPause() {
        PillNotifications.unregisterActionPillUpdater(this);
        super.onPause();
    }

    private void updateActionPillForNotification() {
        if (pillView == null) return;
        boolean active = PillNotifications.isNotificationVisible();
        boolean owned = PillNotifications.isPillOwnedByNotification(pillView);
        if (active && !owned) {
            pillView.animate().cancel();
            pillView.setVisibility(View.INVISIBLE);
        } else if (!active) {
            PillNotifications.showActionPillSmoothly(pillView);
            updateSelectionUi();
        }
    }

    private void enterSelectionMode(long initialId) {
        boolean entering = !selectionMode;
        AppLog.log("RSS", "selection enter request feed=" + feedId
                + " entering=" + entering + " initialId=" + initialId
                + " newRows=" + (newList == null ? -1 : newList.getChildCount())
                + " favRows=" + (favoritesList == null ? -1 : favoritesList.getChildCount())
                + " readRows=" + (readList == null ? -1 : readList.getChildCount())
                + " searchRows=" + (searchList == null ? -1 : searchList.getChildCount()));
        if (entering) {
            selectionMode = true;
            selectedIds.clear();
            cancelSelectionCheckBoxAnimation();
        }
        if (initialId >= 0) selectedIds.add(initialId);
        updateSelectionUi();
        if (entering) {
            addSelectionCheckBoxesToExistingRows(true);
        }
    }

    private void exitSelectionMode() {
        if (!selectionMode) return;
        selectionMode = false;
        selectedIds.clear();
        updateSelectionUi();
        animateSelectionCheckBoxesOut(this::removeSelectionCheckBoxes);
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
        if (markReadButton == null) return;
        int desiredBack = selectionMode ? android.view.View.GONE
                : android.view.View.VISIBLE;
        int desiredModes = selectionMode ? android.view.View.GONE
                : android.view.View.VISIBLE;
        int desiredMarkRead = selectionMode ? android.view.View.VISIBLE
                : android.view.View.GONE;
        int desiredSelectAll = selectionMode ? android.view.View.VISIBLE
                : android.view.View.GONE;
        boolean visibilityChanged =
                (backButton != null && backButton.getVisibility() != desiredBack)
                || (modeGroup != null && modeGroup.getVisibility() != desiredModes)
                || markReadButton.getVisibility() != desiredMarkRead
                || (selectAllCheckBox != null
                && selectAllCheckBox.getVisibility() != desiredSelectAll);
        if (visibilityChanged && pillView != null
                && pillView.getParent() instanceof ViewGroup) {
            ChangeBounds transition = new ChangeBounds();
            transition.setDuration(220L);
            transition.setInterpolator(new DecelerateInterpolator());
            TransitionManager.beginDelayedTransition((ViewGroup) pillView.getParent(),
                    transition);
        }
        if (backButton != null) backButton.setVisibility(desiredBack);
        if (modeGroup != null) modeGroup.setVisibility(desiredModes);
        markReadButton.setVisibility(desiredMarkRead);
        boolean hasSelection = !selectedIds.isEmpty();
        markReadButton.setEnabled(hasSelection);
        markReadButton.setAlpha(hasSelection ? 1f : 0.35f);
        if (selectAllCheckBox != null) {
            selectAllCheckBox.setVisibility(desiredSelectAll);
            Set<Long> all = collectSelectableIds();
            boolean allSelected = !all.isEmpty() && selectedIds.containsAll(all);
            updatingSelectionCheckBoxes = true;
            if (selectAllCheckBox.isChecked() != allSelected) {
                selectAllCheckBox.setChecked(allSelected);
            }
            selectAllCheckBox.setEnabled(selectionMode && !all.isEmpty());
            selectAllCheckBox.setAlpha(selectionMode && !all.isEmpty() ? 1f : 0.35f);
            updatingSelectionCheckBoxes = false;
        }
    }

    private Set<Long> collectSelectableIds() {
        Set<Long> all = new HashSet<>(selectableFeedEntryIds);
        all.addAll(searchResultIds);
        return all;
    }

    private void setAllEntriesSelected(boolean selected) {
        Set<Long> all = collectSelectableIds();
        if (selected) {
            selectedIds.addAll(all);
        } else {
            selectedIds.clear();
        }
        updatingSelectionCheckBoxes = true;
        refreshEntryCheckBoxes();
        updatingSelectionCheckBoxes = false;
        updateSelectionUi();
    }

    private void refreshEntryCheckBoxes() {
        LinearLayout[] lists = {favoritesList, newList, readList, searchList};
        for (LinearLayout list : lists) {
            if (list == null) continue;
            for (int i = 0; i < list.getChildCount(); i++) {
                View row = list.getChildAt(i);
                if (!(row instanceof ViewGroup)) continue;
                ViewGroup group = (ViewGroup) row;
                for (int j = 0; j < group.getChildCount(); j++) {
                    View child = group.getChildAt(j);
                    if (!(child instanceof CheckBox)) continue;
                    CheckBox box = (CheckBox) child;
                    Object tag = box.getTag();
                    if (tag instanceof Long) {
                        box.setChecked(selectedIds.contains((Long) tag));
                    }
                }
            }
        }
    }

    private void onEntrySelectionChanged(long entryId, boolean selected) {
        if (selected) selectedIds.add(entryId);
        else selectedIds.remove(entryId);
        updateSelectionUi();
    }

    private CheckBox createEntryCheckBox(final long entryId) {
        final CheckBox checkBox = new CheckBox(this);
        checkBox.setTag(entryId);
        checkBox.setChecked(selectedIds.contains(entryId));
        checkBox.setContentDescription(getString(R.string.comments_select));
        checkBox.setGravity(Gravity.CENTER);
        checkBox.setPadding(0, 0, 0, 0);
        checkBox.setOnCheckedChangeListener((button, checked) -> {
            if (updatingSelectionCheckBoxes) return;
            onEntrySelectionChanged(entryId, checked);
        });
        return checkBox;
    }

    private void addSelectionCheckBoxesToExistingRows(boolean animate) {
        LinearLayout[] lists = {favoritesList, newList, readList, searchList};
        int added = 0;
        int rowsSeen = 0;
        for (LinearLayout list : lists) {
            if (list == null) continue;
            for (int i = 0; i < list.getChildCount(); i++) {
                View row = list.getChildAt(i);
                if (!(row instanceof ViewGroup)) continue;
                ViewGroup group = (ViewGroup) row;
                Object tag = row.getTag();
                if (!(tag instanceof Long)) continue;
                rowsSeen++;
                boolean hasCheckBox = false;
                View card = null;
                for (int j = 0; j < group.getChildCount(); j++) {
                    View child = group.getChildAt(j);
                    if (child instanceof CheckBox) {
                        hasCheckBox = true;
                        break;
                    }
                    if (child instanceof ViewGroup && card == null) card = child;
                }
                if (hasCheckBox) continue;
                final CheckBox checkBox = createEntryCheckBox((Long) tag);
                final View cardView = card;
                if (animate) {
                    checkBox.setTranslationX(selectionCheckBoxRestX() - dp(44));
                    if (cardView != null) cardView.setTranslationX(0f);
                } else {
                    checkBox.setTranslationX(selectionCheckBoxRestX());
                    if (cardView != null) cardView.setTranslationX(selectionCardShift());
                }
                FrameLayout.LayoutParams checkParams = new FrameLayout.LayoutParams(
                        dp(44), dp(44), Gravity.START | Gravity.CENTER_VERTICAL);
                group.addView(checkBox, checkParams);
                checkBox.bringToFront();
                added++;
                if (animate && cardView != null) {
                    row.post(() -> animateSelectionCheckBoxIn(checkBox, cardView));
                }
            }
        }
        AppLog.log("RSS", "selection rows attached checkboxes feed=" + feedId
                + " rowsSeen=" + rowsSeen + " added=" + added + " animate=" + animate);
    }

    private void cancelSelectionCheckBoxAnimation() {
        ValueAnimator animator = selectionCheckBoxAnimator;
        selectionCheckBoxAnimator = null;
        if (animator != null) animator.cancel();
    }

    private float selectionCheckBoxRestX() {
        return -dp(2);
    }

    private float selectionCardShift() {
        return dp(44);
    }

    private void animateSelectionCheckBoxIn(final CheckBox box, final View card) {
        if (box == null || card == null) return;
        Object entryTag = box.getTag();
        AppLog.log("RSS", "checkbox in start entry=" + entryTag + " feed=" + feedId
                + " cardW=" + card.getWidth() + " cardH=" + card.getHeight()
                + " rowW=" + (card.getParent() instanceof View ? ((View) card.getParent()).getWidth() : -1));
        final float finalBoxX = selectionCheckBoxRestX();
        final float cardShift = selectionCardShift();
        final float startBoxX = finalBoxX - dp(44);
        box.setTranslationX(startBoxX);
        card.setTranslationX(0f);
        ValueAnimator animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(240L);
        animator.setInterpolator(new DecelerateInterpolator());
        animator.addUpdateListener(animation -> {
            if (box.getParent() == null || card.getParent() == null) {
                animation.cancel();
                return;
            }
            float t = (Float) animation.getAnimatedValue();
            box.setTranslationX(startBoxX + (finalBoxX - startBoxX) * t);
            card.setTranslationX(cardShift * t);
        });
        animator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                AppLog.log("RSS", "checkbox in end entry=" + entryTag + " feed=" + feedId
                        + " boxX=" + box.getTranslationX()
                        + " cardX=" + card.getTranslationX());
            }
        });
        animator.start();
    }

    private void animateSelectionCheckBoxesOut(final Runnable endAction) {
        animateSelectionCheckBoxesOut(java.util.Collections.emptySet(), endAction);
    }

    private void animateSelectionCheckBoxesOut(final Set<View> skipRows,
                                               final Runnable endAction) {
        final List<CheckBox> boxes = new ArrayList<>();
        final List<View> cards = new ArrayList<>();
        LinearLayout[] lists = {favoritesList, newList, readList, searchList};
        for (LinearLayout list : lists) {
            if (list == null) continue;
            for (int i = 0; i < list.getChildCount(); i++) {
                View row = list.getChildAt(i);
                if (skipRows != null && skipRows.contains(row)) continue;
                if (!(row instanceof ViewGroup)) continue;
                ViewGroup group = (ViewGroup) row;
                for (int j = 0; j < group.getChildCount(); j++) {
                    View child = group.getChildAt(j);
                    if (!(child instanceof CheckBox)) continue;
                    boxes.add((CheckBox) child);
                    View card = null;
                    for (int k = 0; k < group.getChildCount(); k++) {
                        View sibling = group.getChildAt(k);
                        if (sibling != child && sibling instanceof ViewGroup) {
                            card = sibling;
                            break;
                        }
                    }
                    cards.add(card);
                }
            }
        }
        AppLog.log("RSS", "checkbox out collect feed=" + feedId
                + " boxes=" + boxes.size() + " cards=" + cards.size()
                + " skipRows=" + (skipRows == null ? 0 : skipRows.size()));
        if (boxes.isEmpty()) {
            if (endAction != null) endAction.run();
            return;
        }
        cancelSelectionCheckBoxAnimation();
        final float finalBoxX = selectionCheckBoxRestX();
        final float endBoxX = finalBoxX - dp(44);
        final float cardShift = selectionCardShift();
        final ValueAnimator animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(180L);
        animator.setInterpolator(new DecelerateInterpolator());
        animator.addUpdateListener(animation -> {
            float t = (Float) animation.getAnimatedValue();
            for (int i = 0; i < boxes.size(); i++) {
                CheckBox box = boxes.get(i);
                if (box.getParent() != null) {
                    box.setTranslationX(finalBoxX + (endBoxX - finalBoxX) * t);
                }
                View card = cards.get(i);
                if (card != null && card.getParent() != null) {
                    card.setTranslationX(cardShift * (1f - t));
                }
            }
        });
        animator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                AppLog.log("RSS", "checkbox out end feed=" + feedId
                        + " boxes=" + boxes.size());
                if (selectionCheckBoxAnimator != animator) return;
                selectionCheckBoxAnimator = null;
                if (endAction != null) endAction.run();
            }
        });
        selectionCheckBoxAnimator = animator;
        animator.start();
    }

    private void removeSelectionCheckBoxes() {
        LinearLayout[] lists = {favoritesList, newList, readList, searchList};
        int removed = 0;
        for (LinearLayout list : lists) {
            if (list == null) continue;
            for (int i = 0; i < list.getChildCount(); i++) {
                View row = list.getChildAt(i);
                if (!(row instanceof ViewGroup)) continue;
                ViewGroup group = (ViewGroup) row;
                for (int j = group.getChildCount() - 1; j >= 0; j--) {
                    View child = group.getChildAt(j);
                    if (child instanceof CheckBox) {
                        group.removeViewAt(j);
                        removed++;
                    } else if (child instanceof ViewGroup) {
                        child.setTranslationX(0f);
                    }
                }
            }
        }
        AppLog.log("RSS", "selection checkboxes removed feed=" + feedId + " count=" + removed);
    }

    private void markSelectedAsRead() {
        if (selectedIds.isEmpty()) return;
        final List<Long> ids = new ArrayList<>(selectedIds);
        AppLog.log("RSS", "mark read start feed=" + feedId + " selected=" + ids.size()
                + " selectionMode=" + selectionMode
                + " newRows=" + (newList == null ? -1 : newList.getChildCount())
                + " newH=" + (newList == null ? -1 : newList.getHeight())
                + " newScroll=" + (newList == null || !(newList.getParent() instanceof ScrollView)
                ? -1 : ((ScrollView) newList.getParent()).getScrollY()));
        final List<Long> movingIds = new ArrayList<>();
        for (Long id : ids) {
            if (id == null) continue;
            RssStore.Entry entry = RssStore.getEntry(this, id);
            if (entry != null && entry.feedId == feedId && !entry.saved && !entry.read) {
                movingIds.add(id);
            }
        }
        final List<View> flyingRows = new ArrayList<>();
        if (newList != null) {
            for (int i = 0; i < newList.getChildCount(); i++) {
                View row = newList.getChildAt(i);
                Object tag = row.getTag();
                if (tag instanceof Long && selectedIds.contains((Long) tag)) {
                    flyingRows.add(row);
                }
            }
        }
        int count = 0;
        for (Long id : ids) {
            if (id != null) {
                RssStore.markEntryRead(this, id);
                count++;
            }
        }
        final int markedCount = count;
        AppLog.log("RSS", "mark read prepared feed=" + feedId + " marked=" + markedCount
                + " moving=" + movingIds.size() + " flyingRows=" + flyingRows.size());
        for (View row : flyingRows) {
            Object tag = row.getTag();
            AppLog.log("RSS", "flying row feed=" + feedId + " entry=" + tag
                    + " left=" + row.getLeft() + " top=" + row.getTop()
                    + " w=" + row.getWidth() + " h=" + row.getHeight()
                    + " tx=" + row.getTranslationX()
                    + " parentH=" + (row.getParent() instanceof View
                    ? ((View) row.getParent()).getHeight() : -1));
        }
        selectionMode = false;
        selectedIds.clear();
        updateSelectionUi();
        if (flyingRows.isEmpty()) {
            AppLog.log("RSS", "mark read no flying rows, plain collapse feed=" + feedId);
            animateSelectionCheckBoxesOut(this::removeSelectionCheckBoxes);
            finishMarkedRead(markedCount, movingIds);
            return;
        }
        final Set<View> skip = new HashSet<>(flyingRows);
        animateSelectionCheckBoxesOut(skip, null);
        final float distance = WindowSize.width(this) + dp(32);
        AppLog.log("RSS", "fly out start feed=" + feedId + " rows=" + flyingRows.size()
                + " distance=" + distance + " duration=220");
        final ValueAnimator flyAnimator = ValueAnimator.ofFloat(0f, 1f);
        flyAnimator.setDuration(220L);
        flyAnimator.setInterpolator(new AccelerateInterpolator());
        flyAnimator.addUpdateListener(animation -> {
            float t = (Float) animation.getAnimatedValue();
            for (View row : flyingRows) {
                row.setTranslationX(distance * t);
            }
            if (t >= 0.5f && t < 0.6f) {
                AppLog.log("RSS", "fly out mid feed=" + feedId + " t=" + t
                        + " tx=" + (flyingRows.isEmpty() ? 0f
                        : flyingRows.get(0).getTranslationX()));
            }
        });
        flyAnimator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                AppLog.log("RSS", "fly out end feed=" + feedId + " rows=" + flyingRows.size());
                finishMarkedReadRemoval(flyingRows, movingIds, markedCount);
            }
        });
        flyAnimator.start();
    }

    private void finishMarkedReadRemoval(final List<View> flyingRows,
                                         final List<Long> movingIds, final int count) {
        if (isFinishing() || isDestroyed()) return;
        AppLog.log("RSS", "finish removal start feed=" + feedId
                + " flying=" + flyingRows.size() + " moving=" + movingIds.size()
                + " newRows=" + (newList == null ? -1 : newList.getChildCount())
                + " newH=" + (newList == null ? -1 : newList.getHeight()));
        if (newList != null) {
            Set<View> flyingSet = new HashSet<>(flyingRows);
            final java.util.Map<View, Integer> oldTops = new java.util.IdentityHashMap<>();
            for (int i = 0; i < newList.getChildCount(); i++) {
                View child = newList.getChildAt(i);
                if (!flyingSet.contains(child)) oldTops.put(child, child.getTop());
            }
            final int oldHeight = newList.getHeight();
            int minRemovedTop = Integer.MAX_VALUE;
            for (View row : flyingRows) {
                if (row.getParent() == newList) {
                    minRemovedTop = Math.min(minRemovedTop, row.getTop());
                }
            }
            boolean hasRowBelowRemoved = false;
            for (Integer oldTop : oldTops.values()) {
                if (oldTop > minRemovedTop) {
                    hasRowBelowRemoved = true;
                    break;
                }
            }
            int removed = 0;
            for (View row : flyingRows) {
                if (row.getParent() == newList) {
                    newList.removeView(row);
                    removed++;
                }
            }
            AppLog.log("RSS", "finish removal rows detached feed=" + feedId
                    + " removed=" + removed
                    + " remainingRows=" + newList.getChildCount()
                    + " oldRows=" + oldTops.size()
                    + " oldH=" + oldHeight
                    + " newH=" + newList.getHeight()
                    + " below=" + hasRowBelowRemoved);
            boolean hasRows = false;
            for (int i = 0; i < newList.getChildCount(); i++) {
                if (newList.getChildAt(i).getTag() instanceof Long) {
                    hasRows = true;
                    break;
                }
            }
            if (!hasRows) {
                newList.removeAllViews();
                addEmptyView(newList, R.string.rss_entries_empty);
                AppLog.log("RSS", "finish removal newList empty placeholder feed=" + feedId);
            } else if (!hasRowBelowRemoved) {
                AppLog.log("RSS", "row move skipped feed=" + feedId
                        + " no rows below removed");
            } else {
                newList.getViewTreeObserver().addOnPreDrawListener(
                        new android.view.ViewTreeObserver.OnPreDrawListener() {
                            int frames = 0;

                            private boolean rowsMoved() {
                                for (java.util.Map.Entry<View, Integer> item
                                        : oldTops.entrySet()) {
                                    View child = item.getKey();
                                    if (child.getParent() != newList) continue;
                                    if (child.getTop() != item.getValue()) return true;
                                }
                                return false;
                            }

                            @Override
                            public boolean onPreDraw() {
                                if (isFinishing() || isDestroyed()
                                        || !newList.getViewTreeObserver().isAlive()) {
                                    return true;
                                }
                                frames++;
                                boolean moved = rowsMoved();
                                boolean heightChanged = newList.getHeight() != oldHeight;
                                if (!moved && !heightChanged && frames < 8) {
                                    AppLog.log("RSS", "row move waiting layout feed=" + feedId
                                            + " frames=" + frames
                                            + " h=" + newList.getHeight()
                                            + " oldH=" + oldHeight);
                                    return true;
                                }
                                newList.getViewTreeObserver().removeOnPreDrawListener(this);
                                int animated = 0;
                                for (java.util.Map.Entry<View, Integer> item : oldTops.entrySet()) {
                                    View child = item.getKey();
                                    if (child.getParent() != newList) continue;
                                    int oldTop = item.getValue();
                                    int newTop = child.getTop();
                                    int delta = oldTop - newTop;
                                    if (delta <= 0) continue;
                                    child.setTranslationY(delta);
                                    child.animate()
                                            .translationY(0f)
                                            .setDuration(220L)
                                            .setInterpolator(new DecelerateInterpolator())
                                            .withEndAction(() -> AppLog.log("RSS",
                                                    "row move end feed=" + feedId
                                                    + " entry=" + child.getTag()
                                                    + " top=" + child.getTop()
                                                    + " ty=" + child.getTranslationY()))
                                            .start();
                                    animated++;
                                    AppLog.log("RSS", "row move start feed=" + feedId
                                            + " entry=" + child.getTag()
                                            + " oldTop=" + oldTop + " newTop=" + newTop
                                            + " delta=" + delta);
                                }
                                AppLog.log("RSS", "row move batch feed=" + feedId
                                        + " animated=" + animated
                                        + " frames=" + frames
                                        + " moved=" + moved
                                        + " newH=" + newList.getHeight());
                                return true;
                            }
                        });
            }
            newList.postDelayed(() -> AppLog.log("RSS", "newList layout after animation feed="
                    + feedId + " rows=" + newList.getChildCount()
                    + " h=" + newList.getHeight()
                    + " top=" + newList.getTop()
                    + " scrollY=" + (newList.getParent() instanceof ScrollView
                    ? ((ScrollView) newList.getParent()).getScrollY() : -1)), 360L);
        }
        removeSelectionCheckBoxes();
        if (readList != null && !movingIds.isEmpty()) {
            List<RssStore.Entry> moved = new ArrayList<>();
            for (Long id : movingIds) {
                if (id == null) continue;
                RssStore.Entry entry = RssStore.getEntry(this, id);
                if (entry != null) moved.add(entry);
            }
            moved.sort(RssStore::compareReadOrder);
            if (!moved.isEmpty()) {
                for (int i = readList.getChildCount() - 1; i >= 0; i--) {
                    if (!(readList.getChildAt(i).getTag() instanceof Long)) {
                        readList.removeViewAt(i);
                    }
                }
                for (int i = moved.size() - 1; i >= 0; i--) {
                    addEntryCard(readList, moved.get(i), RssEntryActivity.CATEGORY_READ, null);
                    int last = readList.getChildCount() - 1;
                    if (last >= 0) {
                        View child = readList.getChildAt(last);
                        readList.removeViewAt(last);
                        readList.addView(child, 0);
                    }
                }
                AppLog.log("RSS", "finish removal readList updated feed=" + feedId
                        + " added=" + moved.size() + " rows=" + readList.getChildCount());
            }
        }
        finishMarkedRead(count, movingIds);
    }

    private void finishMarkedRead(final int count, final List<Long> movingIds) {
        AppLog.log("RSS", "entries marked read count=" + count + " feed=" + feedId
                + " moved=" + movingIds.size()
                + " newRows=" + (newList == null ? -1 : newList.getChildCount())
                + " readRows=" + (readList == null ? -1 : readList.getChildCount()));
        PillNotifications.makeText(this, R.string.rss_marked_read, PillNotifications.LENGTH_SHORT).show();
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
        PillNotifications.makeText(this, R.string.rss_refreshing, PillNotifications.LENGTH_SHORT).show();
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
                PillNotifications.makeText(RssFeedActivity.this, R.string.rss_refresh_cancelled,
                        PillNotifications.LENGTH_SHORT).show();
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
                PillNotifications.makeText(RssFeedActivity.this, message, PillNotifications.LENGTH_SHORT).show();
            }
        });
    }

    private void loadFeed() {
        if (selectionCheckBoxAnimator != null) {
            selectionCheckBoxAnimator = null;
            selectionCheckBoxAnimator.cancel();
        }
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
        selectableFeedEntryIds.clear();
        for (RssStore.Entry entry : entries) {
            if (entry != null) selectableFeedEntryIds.add(entry.id);
        }
        List<RssStore.Entry> unread = new ArrayList<>();
        List<RssStore.Entry> favorites = new ArrayList<>();
        List<RssStore.Entry> read = new ArrayList<>();
        for (RssStore.Entry entry : entries) {
            if (entry == null) continue;
            if (entry.saved) favorites.add(entry);
            else if (entry.read) read.add(entry);
            else unread.add(entry);
        }
        favorites.sort(RssStore::compareFavoritesOrder);
        unread.sort(RssStore::compareNewOrder);
        read.sort(RssStore::compareReadOrder);
        AppLog.log("RSS", "feed screen loaded feed=" + feedId + " title=" + title
                + " entries=" + entries.size() + " unread=" + unread.size()
                + " favorites=" + favorites.size() + " read=" + read.size());
        populateList(favoritesList, favorites, R.string.rss_favorites_empty,
                RssEntryActivity.CATEGORY_FAVORITES);
        populateList(newList, unread, R.string.rss_entries_empty,
                RssEntryActivity.CATEGORY_NEW);
        populateList(readList, read, R.string.rss_read_empty,
                RssEntryActivity.CATEGORY_READ);
        loadSearchResults();
        updateSelectionUi();
    }

    private void loadSearchResults() {
        if (searchList == null) return;
        searchList.removeAllViews();
        searchResultIds.clear();
        String query = searchQuery == null ? "" : searchQuery.trim();
        if (query.isEmpty()) {
            addEmptyView(searchList, R.string.rss_search_prompt);
            if (selectionMode) updateSelectionUi();
            return;
        }
        String[] tokens = query.toLowerCase(java.util.Locale.ROOT).split("\\s+");
        List<RssStore.Entry> entries = RssStore.getEntries(this, feedId);
        entries.sort(RssStore::compareNewOrder);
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
            results.sort(RssStore::compareNewOrder);
        }
        AppLog.log("RSS", "feed search feed=" + feedId + " query=" + query
                + " results=" + results.size() + " otherFeeds=" + otherFeeds);
        if (results.isEmpty()) {
            addEmptyView(searchList, R.string.rss_search_empty);
            if (selectionMode) updateSelectionUi();
            return;
        }
        for (RssStore.Entry entry : results) {
            searchResultIds.add(entry.id);
            String sourceLabel = null;
            if (entry.feedId != feedId) {
                String feedTitle = feedTitles.get(entry.feedId);
                if (feedTitle != null) {
                    sourceLabel = getString(R.string.rss_search_source, feedTitle);
                }
            }
            addEntryCard(searchList, entry, inferCategory(entry), sourceLabel);
        }
        if (selectionMode) updateSelectionUi();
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

    private void addEntryCard(LinearLayout target, final RssStore.Entry entry,
                              final String category, String sourceFeedLabel) {
        FrameLayout rowContainer = new FrameLayout(this);
        rowContainer.setClipChildren(false);
        rowContainer.setClipToPadding(false);
        rowContainer.setTag(entry.id);
        final CheckBox[] entryCheckBoxRef = new CheckBox[1];
        if (selectionMode) {
            final CheckBox checkBox = createEntryCheckBox(entry.id);
            if (animateSelectionEntryCheckBoxes) {
                checkBox.setTranslationX(selectionCheckBoxRestX() - dp(44));
            } else {
                checkBox.setTranslationX(selectionCheckBoxRestX());
            }
            entryCheckBoxRef[0] = checkBox;
        }
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setClickable(true);
        card.setFocusable(true);
        card.setBackgroundResource(R.drawable.note_card_background);
        card.setPadding(0, 0, 0, 0);
        LinearLayout contentColumn = new LinearLayout(this);
        contentColumn.setOrientation(LinearLayout.VERTICAL);
        contentColumn.setPadding(dp(14), dp(12), dp(14), dp(12));
        card.addView(contentColumn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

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
            contentColumn.addView(source, sourceParams);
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
        contentColumn.addView(title, new LinearLayout.LayoutParams(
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
            contentColumn.addView(thumb, thumbParams);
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
                        cardWidth = WindowSize.width(this) - dp(32) - dp(28);
                    }
                    int maxHeight = WindowSize.height(this);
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
            contentColumn.addView(body, bodyParams);
        }

        TextView date = new TextView(this);
        long time = entry.publishedAt > 0 ? entry.publishedAt : entry.fetchedAt;
        date.setText(CommentStore.formatTimestamp(this, time));
        date.setTextColor(color(R.color.text_secondary));
        date.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        LinearLayout.LayoutParams dateParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dateParams.topMargin = dp(6);
        contentColumn.addView(date, dateParams);

        card.setOnClickListener(v -> {
            if (selectionMode) {
                toggleEntrySelection(entry.id, rowContainer);
                return;
            }
            AppLog.log("RSS", "entry click id=" + entry.id + " feed=" + feedId
                    + " read=" + entry.read + " category=" + category);
            Intent intent = new Intent(this, RssEntryActivity.class);
            intent.putExtra(RssEntryActivity.EXTRA_ENTRY_ID, entry.id);
            intent.putExtra(RssEntryActivity.EXTRA_CATEGORY, category);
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
        FrameLayout.LayoutParams cardParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        if (selectionMode) {
            card.setTranslationX(animateSelectionEntryCheckBoxes
                    ? 0f : selectionCardShift());
        }
        rowContainer.addView(card, cardParams);
        if (entryCheckBoxRef[0] != null) {
            FrameLayout.LayoutParams checkParams = new FrameLayout.LayoutParams(
                    dp(44), dp(44), Gravity.START | Gravity.CENTER_VERTICAL);
            rowContainer.addView(entryCheckBoxRef[0], checkParams);
            entryCheckBoxRef[0].bringToFront();
        }
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        params.bottomMargin = dp(8);
        target.addView(rowContainer, params);
        if (entryCheckBoxRef[0] != null && animateSelectionEntryCheckBoxes) {
            final CheckBox checkBoxToAnimate = entryCheckBoxRef[0];
            rowContainer.post(() -> animateSelectionCheckBoxIn(
                    checkBoxToAnimate, card));
        }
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
        return getColor(res);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
