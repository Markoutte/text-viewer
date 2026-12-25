package com.markoutte.textviewer;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.CheckBox;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Full-screen list of all footnotes/comments grouped by document. */
public class AllCommentsActivity extends Activity {

    static final String EXTRA_DOCUMENT_KEY =
            "com.markoutte.textviewer.extra.COMMENTS_DOCUMENT_KEY";

    interface SelectionListener {
        boolean isSelectionMode();
        boolean isSelected(long commentId);
        void onSelectionChanged(long commentId, boolean selected);
        void onLongPress(long commentId);
    }

    private static final class CommentRow {
        final CommentStore.DocumentComments document;
        final DocumentComment comment;

        CommentRow(CommentStore.DocumentComments document, DocumentComment comment) {
            this.document = document;
            this.comment = comment;
        }
    }

    private LinearLayout list;
    private ImageButton selectButton;
    private ImageButton deleteButton;
    private View actionPill;
    private boolean selectionMode;
    private final Set<Long> selectedCommentIds = new HashSet<>();
    private String filterDocumentKey;
    private final SelectionListener selectionListener = new SelectionListener() {
        @Override
        public boolean isSelectionMode() {
            return selectionMode;
        }

        @Override
        public boolean isSelected(long commentId) {
            return selectedCommentIds.contains(commentId);
        }

        @Override
        public void onSelectionChanged(long commentId, boolean selected) {
            if (selected) selectedCommentIds.add(commentId);
            else selectedCommentIds.remove(commentId);
            updateSelectionUi();
        }

        @Override
        public void onLongPress(long commentId) {
            if (selectionMode) exitSelectionMode();
            else enterSelectionMode(commentId);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        setTheme(ThemeUtil.isNight(this) ? R.style.AppTheme_Dark : R.style.AppTheme_Light);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_all_comments);
        ImageButton back = findViewById(R.id.comments_back);
        back.setOnClickListener(v -> finish());
        list = findViewById(R.id.all_comments_list);
        selectButton = findViewById(R.id.all_comments_select);
        deleteButton = findViewById(R.id.all_comments_delete_selected);
        actionPill = findViewById(R.id.all_comments_action_pill);
        selectButton.setOnClickListener(v -> enterSelectionMode(-1));
        deleteButton.setOnClickListener(v -> confirmDeleteSelected());
        updateSelectionUi();
        if (getIntent() != null) {
            String key = getIntent().getStringExtra(EXTRA_DOCUMENT_KEY);
            if (key != null && !key.trim().isEmpty()) filterDocumentKey = key;
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshComments();
        PillNotifications.registerActionPillUpdater(this, this::updateActionPillForNotification);
    }

    @Override
    protected void onPause() {
        PillNotifications.unregisterActionPillUpdater(this);
        super.onPause();
    }

    private void updateActionPillForNotification() {
        if (actionPill == null) return;
        boolean active = PillNotifications.isNotificationVisible();
        boolean owned = PillNotifications.isPillOwnedByNotification(actionPill);
        if (active && !owned) {
            actionPill.animate().cancel();
            actionPill.setVisibility(View.INVISIBLE);
        } else if (!active) {
            PillNotifications.showActionPillSmoothly(actionPill);
            updateSelectionUi();
        }
    }

    private void refreshComments() {
        refreshComments(this, list, "", selectionListener, filterDocumentKey);
    }

    private void enterSelectionMode(long initialCommentId) {
        if (!selectionMode) {
            selectionMode = true;
            selectedCommentIds.clear();
        }
        if (initialCommentId >= 0) selectedCommentIds.add(initialCommentId);
        refreshComments();
        updateSelectionUi();
    }

    private void exitSelectionMode() {
        if (!selectionMode) return;
        selectionMode = false;
        selectedCommentIds.clear();
        updateSelectionUi();
        animateSelectionOut(list, () -> {
            if (!selectionMode) refreshComments();
        });
    }

    private void updateSelectionUi() {
        if (selectButton == null || deleteButton == null) return;
        selectButton.setVisibility(selectionMode ? View.GONE : View.VISIBLE);
        deleteButton.setVisibility(selectionMode ? View.VISIBLE : View.GONE);
        boolean hasSelection = !selectedCommentIds.isEmpty();
        deleteButton.setEnabled(hasSelection);
        deleteButton.setAlpha(hasSelection ? 1f : 0.35f);
    }

    private void confirmDeleteSelected() {
        if (selectedCommentIds.isEmpty()) return;
        final int count = selectedCommentIds.size();
        new AlertDialog.Builder(this)
                .setTitle(R.string.delete_comment)
                .setMessage(getString(R.string.comments_delete_selected_confirm, count))
                .setPositiveButton(R.string.delete_comment, (dialog, which) -> {
                    List<Long> ids = new ArrayList<>(selectedCommentIds);
                    for (Long id : ids) CommentStore.deleteComment(this, id);
                    selectedCommentIds.clear();
                    selectionMode = false;
                    refreshComments();
                    updateSelectionUi();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    @Override
    public void onBackPressed() {
        if (selectionMode) {
            exitSelectionMode();
            return;
        }
        super.onBackPressed();
    }

    static void refreshComments(final Activity activity, final LinearLayout list) {
        refreshComments(activity, list, "", null);
    }

    static void refreshComments(final Activity activity, final LinearLayout list,
                                String query, final SelectionListener selection) {
        refreshComments(activity, list, query, selection, null);
    }

    static void refreshComments(final Activity activity, final LinearLayout list,
                                String query, final SelectionListener selection,
                                String documentKeyFilter) {
        if (activity == null || list == null) return;
        list.removeAllViews();
        float density = activity.getResources().getDisplayMetrics().density;
        int textPrimary = activity.getColor(R.color.text_primary);
        int textSecondary = activity.getColor(R.color.text_secondary);
        List<CommentStore.DocumentComments> documents = CommentStore.loadAll(activity);
        String lowerQuery = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        boolean filtered = documentKeyFilter != null && !documentKeyFilter.isEmpty();
        List<CommentRow> rows = new ArrayList<>();
        for (final CommentStore.DocumentComments document : documents) {
            if (document == null || document.comments == null) continue;
            if (filtered && !documentKeyFilter.equals(document.key)) continue;
            for (final DocumentComment comment : document.comments) {
                if (comment == null) continue;
                if (!lowerQuery.isEmpty()
                        && !commentMatchesQuery(document, comment, lowerQuery)) {
                    continue;
                }
                rows.add(new CommentRow(document, comment));
            }
        }
        Collections.sort(rows, new Comparator<CommentRow>() {
            @Override
            public int compare(CommentRow left, CommentRow right) {
                long leftTime = Math.max(left.comment.createdAt, left.comment.updatedAt);
                long rightTime = Math.max(right.comment.createdAt, right.comment.updatedAt);
                int result = Long.compare(rightTime, leftTime);
                if (result != 0) return result;
                return Long.compare(right.comment.id, left.comment.id);
            }
        });
        if (rows.isEmpty()) {
            TextView empty = new TextView(activity);
            empty.setText(filtered || documents.isEmpty() || lowerQuery.isEmpty()
                    ? R.string.no_comments : R.string.comments_search_empty);
            empty.setTextColor(textSecondary);
            empty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(0, Math.round(40 * density), 0, Math.round(40 * density));
            list.addView(empty, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT));
            return;
        }
        boolean selecting = selection != null && selection.isSelectionMode();
        int rowIndex = 0;
        for (final CommentRow row : rows) {
            final CommentStore.DocumentComments document = row.document;
            final DocumentComment comment = row.comment;
            LinearLayout itemRow = new LinearLayout(activity);
            itemRow.setOrientation(LinearLayout.HORIZONTAL);
            itemRow.setGravity(Gravity.CENTER_VERTICAL);

            LinearLayout card = new LinearLayout(activity);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setPadding(Math.round(12 * density), Math.round(10 * density),
                    Math.round(8 * density), Math.round(10 * density));
            card.setBackgroundResource(R.drawable.dialog_input_background);
            card.setClickable(true);
            if (selecting) {
                final CheckBox checkBox = new CheckBox(activity);
                checkBox.setChecked(selection.isSelected(comment.id));
                checkBox.setContentDescription(activity.getString(R.string.comments_select));
                checkBox.setOnCheckedChangeListener(
                        (button, checked) -> selection.onSelectionChanged(comment.id, checked));
                card.setOnClickListener(v -> checkBox.setChecked(!checkBox.isChecked()));
                LinearLayout.LayoutParams checkParams = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT);
                checkBox.setLayoutParams(checkParams);
                checkBox.measure(
                        View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                        View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
                final int targetCheckWidth = Math.max(checkBox.getMeasuredWidth(),
                        Math.round(40 * density));
                checkParams.width = 0;
                checkBox.setLayoutParams(checkParams);
                itemRow.addView(checkBox, checkParams);
                checkBox.setAlpha(0f);
                checkBox.setScaleX(0.6f);
                checkBox.setScaleY(0.6f);
                final float startShift = -12 * density;
                checkBox.setTranslationX(startShift);
                long delay = Math.min(180L, rowIndex * 22L);
                final android.animation.ValueAnimator checkAnimator =
                        android.animation.ValueAnimator.ofFloat(0f, 1f);
                checkAnimator.setStartDelay(delay);
                checkAnimator.setDuration(180L);
                checkAnimator.setInterpolator(
                        new android.view.animation.DecelerateInterpolator());
                checkAnimator.addUpdateListener(animation -> {
                    float value = (Float) animation.getAnimatedValue();
                    checkBox.setAlpha(value);
                    checkBox.setScaleX(0.6f + 0.4f * value);
                    checkBox.setScaleY(0.6f + 0.4f * value);
                    checkBox.setTranslationX(startShift * (1f - value));
                    LinearLayout.LayoutParams params =
                            (LinearLayout.LayoutParams) checkBox.getLayoutParams();
                    int width = Math.round(targetCheckWidth * value);
                    if (params.width != width) {
                        params.width = width;
                        checkBox.setLayoutParams(params);
                    }
                });
                checkAnimator.start();
            } else {
                card.setOnClickListener(v -> {
                    AppLog.log("COMMENTS", "cardClick id=" + comment.id
                            + " docKey=" + document.key
                            + " docName=" + document.name
                            + " start=" + comment.start
                            + " end=" + comment.end
                            + " occ=" + comment.occurrence
                            + " page=" + comment.anchorPage
                            + " x=" + comment.anchorX
                            + " y=" + comment.anchorY);
                    CommentStore.openComment(activity, document.key, comment.id);
                });
            }
            if (selection != null) {
                card.setOnLongClickListener(v -> {
                    v.performHapticFeedback(
                            android.view.HapticFeedbackConstants.LONG_PRESS);
                    selection.onLongPress(comment.id);
                    return true;
                });
            }

            TextView body = new TextView(activity);
            String bodyText = comment.comment == null ? "" : comment.comment;
            if (bodyText.isEmpty()) {
                body.setText(R.string.comment_bookmark);
                body.setTextColor(textSecondary);
                body.setTypeface(android.graphics.Typeface.DEFAULT,
                        android.graphics.Typeface.ITALIC);
            } else {
                body.setText(bodyText);
                body.setTextColor(textPrimary);
            }
            body.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
            card.addView(body);

            String quoteText = comment.quote == null ? "" : comment.quote.trim();
            if (!quoteText.isEmpty()) {
                if (quoteText.length() > 160) quoteText = quoteText.substring(0, 160) + "…";
                TextView quoteView = new TextView(activity);
                quoteView.setText("“" + quoteText + "”");
                quoteView.setTextColor(textSecondary);
                quoteView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
                quoteView.setMaxLines(3);
                quoteView.setEllipsize(TextUtils.TruncateAt.END);
                LinearLayout.LayoutParams quoteParams = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT);
                quoteParams.topMargin = Math.round(4 * density);
                card.addView(quoteView, quoteParams);
            }

            TextView fileView = new TextView(activity);
            fileView.setText(document.name);
            fileView.setTextColor(textSecondary);
            fileView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            fileView.setMaxLines(1);
            fileView.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams fileParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            fileParams.topMargin = Math.round(4 * density);
            card.addView(fileView, fileParams);

            if (document.path != null && !document.path.trim().isEmpty()) {
                TextView pathView = new TextView(activity);
                pathView.setText(activity.getString(
                        R.string.comments_file_path, document.path.trim()));
                pathView.setTextColor(textSecondary);
                pathView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
                pathView.setMaxLines(2);
                pathView.setEllipsize(TextUtils.TruncateAt.MIDDLE);
                LinearLayout.LayoutParams pathParams = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT);
                pathParams.topMargin = Math.round(2 * density);
                card.addView(pathView, pathParams);
            }

            StringBuilder meta = new StringBuilder();
            meta.append(activity.getString(R.string.comment_created,
                    CommentStore.formatTimestamp(activity, comment.createdAt)));
            if (comment.updatedAt > comment.createdAt) {
                meta.append(" · ").append(activity.getString(R.string.comment_updated,
                        CommentStore.formatTimestamp(activity, comment.updatedAt)));
            }
            LinearLayout footer = new LinearLayout(activity);
            footer.setOrientation(LinearLayout.HORIZONTAL);
            footer.setGravity(Gravity.CENTER_VERTICAL);
            TextView metaView = new TextView(activity);
            metaView.setText(meta);
            metaView.setTextColor(textSecondary);
            metaView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            metaView.setMaxLines(1);
            metaView.setEllipsize(TextUtils.TruncateAt.END);
            footer.addView(metaView, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT));

            if (comment.audios != null && !comment.audios.isEmpty()) {
                ImageView micIcon = new ImageView(activity);
                micIcon.setImageResource(R.drawable.ic_mic);
                micIcon.setColorFilter(textSecondary);
                micIcon.setContentDescription(activity.getString(
                        R.string.comment_audio_voice_note));
                LinearLayout.LayoutParams micParams = new LinearLayout.LayoutParams(
                        Math.round(18 * density), Math.round(18 * density));
                micParams.leftMargin = Math.round(5 * density);
                footer.addView(micIcon, micParams);
            }
            LinearLayout.LayoutParams footerParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            footerParams.topMargin = Math.round(2 * density);
            card.addView(footer, footerParams);

            LinearLayout.LayoutParams cardParams = new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            itemRow.addView(card, cardParams);

            LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            rowParams.bottomMargin = Math.round(10 * density);
            list.addView(itemRow, rowParams);
            rowIndex++;
        }
    }

    static void animateSelectionOut(final LinearLayout list, final Runnable onEnd) {
        if (list == null) {
            if (onEnd != null) onEnd.run();
            return;
        }
        final List<CheckBox> boxes = new ArrayList<>();
        for (int i = 0; i < list.getChildCount(); i++) {
            View child = list.getChildAt(i);
            if (!(child instanceof android.view.ViewGroup)) continue;
            android.view.ViewGroup row = (android.view.ViewGroup) child;
            for (int c = 0; c < row.getChildCount(); c++) {
                View rowChild = row.getChildAt(c);
                if (rowChild instanceof CheckBox) boxes.add((CheckBox) rowChild);
            }
        }
        if (boxes.isEmpty()) {
            if (onEnd != null) onEnd.run();
            return;
        }
        final float density = list.getResources().getDisplayMetrics().density;
        final int total = boxes.size();
        final int[] finished = {0};
        final boolean[] ended = {false};
        for (int index = 0; index < total; index++) {
            final CheckBox checkBox = boxes.get(index);
            final int startWidth = checkBox.getWidth() > 0
                    ? checkBox.getWidth() : Math.round(40 * density);
            final float startAlpha = checkBox.getAlpha();
            final float startScale = checkBox.getScaleX();
            final float startTranslation = checkBox.getTranslationX();
            final float endShift = -12 * density;
            final android.animation.ValueAnimator animator =
                    android.animation.ValueAnimator.ofFloat(1f, 0f);
            animator.setStartDelay(Math.min(140L, index * 18L));
            animator.setDuration(170L);
            animator.setInterpolator(
                    new android.view.animation.DecelerateInterpolator());
            animator.addUpdateListener(animation -> {
                float value = (Float) animation.getAnimatedValue();
                checkBox.setAlpha(startAlpha * value);
                float scale = 0.6f + Math.max(0f, startScale - 0.6f) * value;
                checkBox.setScaleX(scale);
                checkBox.setScaleY(scale);
                checkBox.setTranslationX(endShift
                        + (startTranslation - endShift) * value);
                LinearLayout.LayoutParams params =
                        (LinearLayout.LayoutParams) checkBox.getLayoutParams();
                int width = Math.round(startWidth * value);
                if (params.width != width) {
                    params.width = width;
                    checkBox.setLayoutParams(params);
                }
            });
            animator.addListener(new android.animation.AnimatorListenerAdapter() {
                @Override
                public void onAnimationEnd(android.animation.Animator animation) {
                    if (ended[0]) return;
                    finished[0]++;
                    if (finished[0] >= total) {
                        ended[0] = true;
                        if (onEnd != null) onEnd.run();
                    }
                }
            });
            animator.start();
        }
    }

    private static boolean commentMatchesQuery(CommentStore.DocumentComments document,
                                               DocumentComment comment, String lowerQuery) {
        if (document.name != null
                && document.name.toLowerCase(Locale.ROOT).contains(lowerQuery)) {
            return true;
        }
        if (document.path != null
                && document.path.toLowerCase(Locale.ROOT).contains(lowerQuery)) {
            return true;
        }
        if (comment.comment != null
                && comment.comment.toLowerCase(Locale.ROOT).contains(lowerQuery)) {
            return true;
        }
        return comment.quote != null
                && comment.quote.toLowerCase(Locale.ROOT).contains(lowerQuery);
    }
}
