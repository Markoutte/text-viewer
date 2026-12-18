package com.markoutte.textviewer;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.View;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;

/** Full-screen list of all footnotes/comments grouped by document. */
public class AllCommentsActivity extends Activity {

    private LinearLayout list;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        setTheme(ThemeUtil.isNight(this) ? R.style.AppTheme_Dark : R.style.AppTheme_Light);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_all_comments);
        ImageButton back = findViewById(R.id.comments_back);
        back.setOnClickListener(v -> finish());
        list = findViewById(R.id.all_comments_list);
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshComments();
    }

    private void refreshComments() {
        if (list == null) return;
        list.removeAllViews();
        float density = getResources().getDisplayMetrics().density;
        int textPrimary = getResources().getColor(R.color.text_primary);
        int textSecondary = getResources().getColor(R.color.text_secondary);
        List<CommentStore.DocumentComments> documents = CommentStore.loadAll(this);
        if (documents.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText(R.string.no_comments);
            empty.setTextColor(textSecondary);
            empty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
            empty.setGravity(android.view.Gravity.CENTER);
            empty.setPadding(0, Math.round(40 * density), 0, Math.round(40 * density));
            list.addView(empty, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT));
            return;
        }
        for (final CommentStore.DocumentComments document : documents) {
            if (document == null || document.comments == null) continue;
            for (final DocumentComment comment : document.comments) {
                LinearLayout card = new LinearLayout(this);
                card.setOrientation(LinearLayout.VERTICAL);
                card.setPadding(Math.round(12 * density), Math.round(10 * density),
                        Math.round(8 * density), Math.round(10 * density));
                card.setBackgroundResource(R.drawable.dialog_input_background);
                card.setClickable(true);
                card.setOnClickListener(v -> CommentStore.openComment(
                        AllCommentsActivity.this, document.key, comment.id));

                TextView body = new TextView(this);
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
                    TextView quoteView = new TextView(this);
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

                TextView fileView = new TextView(this);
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

                StringBuilder meta = new StringBuilder();
                meta.append(getString(R.string.comment_created,
                        CommentStore.formatTimestamp(this, comment.createdAt)));
                if (comment.updatedAt > comment.createdAt) {
                    meta.append(" · ").append(getString(R.string.comment_updated,
                            CommentStore.formatTimestamp(this, comment.updatedAt)));
                }
                LinearLayout footer = new LinearLayout(this);
                footer.setOrientation(LinearLayout.HORIZONTAL);
                footer.setGravity(android.view.Gravity.CENTER_VERTICAL);
                TextView metaView = new TextView(this);
                metaView.setText(meta);
                metaView.setTextColor(textSecondary);
                metaView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
                metaView.setMaxLines(1);
                metaView.setEllipsize(TextUtils.TruncateAt.END);
                footer.addView(metaView, new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT));

                if (comment.audios != null && !comment.audios.isEmpty()) {
                    ImageView micIcon = new ImageView(this);
                    micIcon.setImageResource(R.drawable.ic_mic);
                    micIcon.setColorFilter(textSecondary);
                    micIcon.setContentDescription(getString(
                            R.string.comment_audio_voice_note));
                    LinearLayout.LayoutParams micParams = new LinearLayout.LayoutParams(
                            Math.round(18 * density), Math.round(18 * density));
                    micParams.leftMargin = Math.round(5 * density);
                    footer.addView(micIcon, micParams);
                }
                footer.addView(new View(this),
                        new LinearLayout.LayoutParams(0, 1, 1f));

                ImageButton deleteButton = new ImageButton(this);
                deleteButton.setImageResource(R.drawable.ic_delete);
                deleteButton.setColorFilter(getResources().getColor(R.color.danger));
                deleteButton.setContentDescription(getString(R.string.delete_comment));
                deleteButton.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
                int deletePadding = Math.round(8 * density);
                deleteButton.setPadding(deletePadding, deletePadding,
                        deletePadding, deletePadding);
                TypedValue rippleValue = new TypedValue();
                if (getTheme().resolveAttribute(android.R.attr.selectableItemBackground,
                        rippleValue, true)) {
                    deleteButton.setBackgroundResource(rippleValue.resourceId);
                }
                deleteButton.setClickable(true);
                deleteButton.setOnClickListener(v -> new AlertDialog.Builder(this)
                        .setMessage(R.string.delete_comment_confirm)
                        .setPositiveButton(R.string.delete_comment, (dialog, which) -> {
                            CommentStore.deleteComment(this, comment.id);
                            refreshComments();
                        })
                        .setNegativeButton(android.R.string.cancel, null)
                        .show());
                int deleteSize = Math.round(36 * density);
                footer.addView(deleteButton, new LinearLayout.LayoutParams(
                        deleteSize, deleteSize));
                LinearLayout.LayoutParams footerParams = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT);
                footerParams.topMargin = Math.round(2 * density);
                card.addView(footer, footerParams);

                LinearLayout.LayoutParams cardParams = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT);
                cardParams.bottomMargin = Math.round(10 * density);
                list.addView(card, cardParams);
            }
        }
    }
}
