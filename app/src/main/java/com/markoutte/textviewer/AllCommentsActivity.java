package com.markoutte.textviewer;

import android.app.Activity;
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
import java.util.List;
import java.util.Locale;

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
    private String filterDocumentKey;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        setTheme(ThemeUtil.isNight(this) ? R.style.AppTheme_Dark : R.style.AppTheme_Light);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_all_comments);
        ImageButton back = findViewById(R.id.comments_back);
        back.setOnClickListener(v -> finish());
        list = findViewById(R.id.all_comments_list);
        if (getIntent() != null) {
            String key = getIntent().getStringExtra(EXTRA_DOCUMENT_KEY);
            if (key != null && !key.trim().isEmpty()) filterDocumentKey = key;
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshComments();
    }

    private void refreshComments() {
        refreshComments(this, list, "", null, filterDocumentKey);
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
        int textPrimary = activity.getResources().getColor(R.color.text_primary);
        int textSecondary = activity.getResources().getColor(R.color.text_secondary);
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
                itemRow.addView(checkBox, new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT));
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
            if (selecting) cardParams.leftMargin = Math.round(2 * density);
            itemRow.addView(card, cardParams);

            LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            rowParams.bottomMargin = Math.round(10 * density);
            list.addView(itemRow, rowParams);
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
