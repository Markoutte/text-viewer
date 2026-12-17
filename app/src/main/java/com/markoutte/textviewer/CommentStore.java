package com.markoutte.textviewer;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Typeface;
import android.net.Uri;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.ViewGroup;
import android.view.Gravity;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** SQLite-backed storage and UI helpers for per-document comments. */
final class CommentStore {

    private static CommentDatabase database;

    private CommentStore() {
    }

    static final class DocumentComments {
        final String key;
        final String name;
        final List<DocumentComment> comments;

        DocumentComments(String key, String name, List<DocumentComment> comments) {
            this.key = key;
            this.name = name;
            this.comments = comments;
        }
    }

    private static SQLiteDatabase db(Context context) {
        if (database == null) {
            database = new CommentDatabase(context);
        }
        return database.getWritableDatabase();
    }

    private static void ensureDocument(SQLiteDatabase sql, String documentKey,
                                       String name, long timestamp) {
        ContentValues values = new ContentValues();
        values.put("document_key", documentKey);
        values.put("name", name == null ? "" : name);
        values.put("updated_at", timestamp);
        sql.insertWithOnConflict("documents", null, values, SQLiteDatabase.CONFLICT_REPLACE);
    }

    private static void insertHistory(SQLiteDatabase sql, long commentId, long changedAt,
                                      String action, String oldText, String newText,
                                      int oldStart, int oldEnd, int newStart, int newEnd) {
        ContentValues values = new ContentValues();
        values.put("comment_id", commentId);
        values.put("changed_at", changedAt);
        values.put("action", action);
        values.put("old_text", oldText);
        values.put("new_text", newText);
        values.put("old_start", oldStart);
        values.put("old_end", oldEnd);
        values.put("new_start", newStart);
        values.put("new_end", newEnd);
        sql.insert("comment_history", null, values);
    }

    static synchronized List<DocumentComment> load(Context context, String documentKey) {
        List<DocumentComment> result = new ArrayList<>();
        if (documentKey == null) return result;
        SQLiteDatabase sql = db(context);
        try (Cursor cursor = sql.query("comments",
                new String[]{"id", "start_offset", "end_offset", "quote", "comment",
                        "occurrence", "created_at", "updated_at",
                        "anchor_page", "anchor_x", "anchor_y",
                        "anchor_before", "anchor_after", "anchor_ratio"},
                "document_key=?", new String[]{documentKey},
                null, null, "start_offset ASC, id ASC")) {
            while (cursor.moveToNext()) {
                DocumentComment comment = new DocumentComment(
                        cursor.getLong(0), cursor.getInt(1), cursor.getInt(2),
                        cursor.getString(3), cursor.getString(4));
                comment.occurrence = cursor.getInt(5);
                comment.createdAt = cursor.getLong(6);
                comment.updatedAt = cursor.getLong(7);
                comment.anchorPage = cursor.getInt(8);
                comment.anchorX = cursor.getFloat(9);
                comment.anchorY = cursor.getFloat(10);
                comment.anchorBefore = cursor.getString(11);
                comment.anchorAfter = cursor.getString(12);
                comment.anchorRatio = cursor.getFloat(13);
                result.add(comment);
            }
        } catch (Exception ignored) {
            // Return whatever could be read.
        }
        attachAudioForDocument(sql, documentKey, result);
        return result;
    }

    static synchronized DocumentComment addComment(Context context, String documentKey,
                                                   String documentName, int start, int end,
                                                   String quote, String body, int occurrence) {
        return addComment(context, documentKey, documentName, start, end, quote, body,
                occurrence, 0, 0f, 0f);
    }

    static synchronized DocumentComment addComment(Context context, String documentKey,
                                                   String documentName, int start, int end,
                                                   String quote, String body, int occurrence,
                                                   int anchorPage, float anchorX,
                                                   float anchorY) {
        if (documentKey == null) return null;
        long now = System.currentTimeMillis();
        SQLiteDatabase sql = db(context);
        sql.beginTransaction();
        try {
            ensureDocument(sql, documentKey, documentName, now);
            ContentValues values = new ContentValues();
            values.put("document_key", documentKey);
            values.put("start_offset", start);
            values.put("end_offset", end);
            values.put("quote", quote == null ? "" : quote);
            values.put("comment", body == null ? "" : body);
            values.put("occurrence", occurrence);
            values.put("anchor_page", anchorPage);
            values.put("anchor_x", anchorX);
            values.put("anchor_y", anchorY);
            values.put("created_at", now);
            values.put("updated_at", now);
            long id = sql.insertOrThrow("comments", null, values);
            insertHistory(sql, id, now, "created", null, body,
                    start, end, start, end);
            sql.setTransactionSuccessful();
            DocumentComment comment = new DocumentComment(id, start, end, quote, body);
            comment.occurrence = occurrence;
            comment.anchorPage = anchorPage;
            comment.anchorX = anchorX;
            comment.anchorY = anchorY;
            comment.createdAt = now;
            comment.updatedAt = now;
            return comment;
        } catch (Exception ignored) {
            return null;
        } finally {
            sql.endTransaction();
        }
    }

    static synchronized void updateCommentText(Context context, DocumentComment comment,
                                               String oldText, String newText) {
        if (comment == null || comment.id <= 0) return;
        long now = System.currentTimeMillis();
        SQLiteDatabase sql = db(context);
        sql.beginTransaction();
        try {
            ContentValues values = new ContentValues();
            values.put("comment", newText == null ? "" : newText);
            values.put("updated_at", now);
            sql.update("comments", values, "id=?", new String[]{String.valueOf(comment.id)});
            insertHistory(sql, comment.id, now, "edited", oldText, newText,
                    comment.start, comment.end, comment.start, comment.end);
            sql.setTransactionSuccessful();
            comment.comment = newText == null ? "" : newText;
            comment.updatedAt = now;
        } finally {
            sql.endTransaction();
        }
    }

    static synchronized void updateCommentAnchorContext(Context context,
                                                        DocumentComment comment,
                                                        String before, String after,
                                                        float ratio) {
        if (comment == null || comment.id <= 0) return;
        comment.anchorBefore = before;
        comment.anchorAfter = after;
        comment.anchorRatio = ratio;
        SQLiteDatabase sql = db(context);
        ContentValues values = new ContentValues();
        values.put("anchor_before", before);
        values.put("anchor_after", after);
        values.put("anchor_ratio", ratio);
        sql.update("comments", values, "id=?",
                new String[]{String.valueOf(comment.id)});
    }

    private static void attachAudioForDocument(SQLiteDatabase sql, String documentKey,
                                               List<DocumentComment> comments) {
        if (comments == null || comments.isEmpty()) return;
        Map<Long, DocumentComment> byId = new HashMap<>();
        for (DocumentComment comment : comments) {
            if (comment != null) byId.put(comment.id, comment);
        }
        try (Cursor cursor = sql.rawQuery(
                "SELECT a.id,a.comment_id,a.path,a.duration,a.waveform,a.created_at "
                        + "FROM comment_audio a INNER JOIN comments c ON a.comment_id=c.id "
                        + "WHERE c.document_key=? ORDER BY a.created_at ASC, a.id ASC",
                new String[]{documentKey})) {
            readAudioRows(cursor, byId);
        } catch (Exception ignored) {
            // Return comments without audio if the table cannot be read.
        }
    }

    private static void attachAudioForAll(SQLiteDatabase sql,
                                          Map<String, List<DocumentComment>> grouped) {
        Map<Long, DocumentComment> byId = new HashMap<>();
        for (List<DocumentComment> list : grouped.values()) {
            if (list == null) continue;
            for (DocumentComment comment : list) {
                if (comment != null) byId.put(comment.id, comment);
            }
        }
        if (byId.isEmpty()) return;
        try (Cursor cursor = sql.rawQuery(
                "SELECT id,comment_id,path,duration,waveform,created_at "
                        + "FROM comment_audio ORDER BY created_at ASC, id ASC", null)) {
            readAudioRows(cursor, byId);
        } catch (Exception ignored) {
            // Return comments without audio if the table cannot be read.
        }
    }

    private static void readAudioRows(Cursor cursor, Map<Long, DocumentComment> byId) {
        while (cursor.moveToNext()) {
            long commentId = cursor.getLong(1);
            DocumentComment comment = byId.get(commentId);
            if (comment == null) continue;
            CommentAudio audio = new CommentAudio(
                    cursor.getLong(0), commentId, cursor.getString(2),
                    cursor.getLong(3), cursor.getString(4), cursor.getLong(5));
            comment.audios.add(audio);
        }
    }

    static synchronized void syncCommentAudio(Context context, long commentId,
                                              List<CommentAudio> original,
                                              List<CommentAudio> desired) {
        if (commentId <= 0) return;
        SQLiteDatabase sql = db(context);
        sql.beginTransaction();
        try {
            List<long[]> oldRows = new ArrayList<>();
            List<String> oldPaths = new ArrayList<>();
            try (Cursor cursor = sql.query("comment_audio",
                    new String[]{"id", "path"}, "comment_id=?",
                    new String[]{String.valueOf(commentId)}, null, null, null)) {
                while (cursor.moveToNext()) {
                    oldRows.add(new long[]{cursor.getLong(0)});
                    oldPaths.add(cursor.getString(1));
                }
            } catch (Exception ignored) {
                // Continue with inserts below if existing rows cannot be listed.
            }
            Set<Long> desiredIds = new HashSet<>();
            if (desired != null) {
                for (CommentAudio audio : desired) {
                    if (audio == null || audio.path == null || audio.path.trim().isEmpty()) {
                        continue;
                    }
                    if (audio.id <= 0) {
                        ContentValues values = new ContentValues();
                        values.put("comment_id", commentId);
                        values.put("path", audio.path);
                        values.put("duration", Math.max(0L, audio.duration));
                        values.put("waveform", audio.waveform == null ? "" : audio.waveform);
                        values.put("created_at", audio.createdAt > 0
                                ? audio.createdAt : System.currentTimeMillis());
                        long id = sql.insertOrThrow("comment_audio", null, values);
                        audio.id = id;
                        audio.commentId = commentId;
                        desiredIds.add(id);
                    } else {
                        desiredIds.add(audio.id);
                    }
                }
            }
            for (int i = 0; i < oldRows.size(); i++) {
                long id = oldRows.get(i)[0];
                if (!desiredIds.contains(id)) {
                    sql.delete("comment_audio", "id=?",
                            new String[]{String.valueOf(id)});
                    String path = i < oldPaths.size() ? oldPaths.get(i) : null;
                    deleteAudioFile(context, path);
                }
            }
            sql.setTransactionSuccessful();
        } catch (Exception ignored) {
            // Keep whatever was saved before the failure.
        } finally {
            sql.endTransaction();
        }
    }

    static File newAudioFile(Context context) throws java.io.IOException {
        File dir = new File(context.getFilesDir(), "comment_audio");
        if (!dir.isDirectory() && !dir.mkdirs()) {
            throw new java.io.IOException("Could not create audio directory");
        }
        return new File(dir, "audio-" + System.currentTimeMillis() + "-"
                + System.nanoTime() + ".m4a");
    }

    static void deleteAudioFile(Context context, String audioPath) {
        if (context == null || audioPath == null || audioPath.trim().isEmpty()) return;
        try {
            File dir = new File(context.getFilesDir(), "comment_audio");
            File file = new File(audioPath);
            String dirPath = dir.getCanonicalPath() + File.separator;
            String filePath = file.getCanonicalPath();
            if (filePath.startsWith(dirPath)) {
                //noinspection ResultOfMethodCallIgnored
                file.delete();
            }
        } catch (Exception ignored) {
            // Ignore inaccessible audio paths.
        }
    }

    static synchronized void deleteComment(Context context, long commentId) {
        SQLiteDatabase sql = db(context);
        List<String> audioPaths = new ArrayList<>();
        String[] args = {String.valueOf(commentId)};
        try (Cursor cursor = sql.query("comment_audio", new String[]{"path"},
                "comment_id=?", args, null, null, null)) {
            while (cursor.moveToNext()) {
                String path = cursor.getString(0);
                if (path != null && !path.isEmpty()) audioPaths.add(path);
            }
        } catch (Exception ignored) {
            // Continue and delete the row even if audio cannot be read.
        }
        sql.beginTransaction();
        try {
            sql.delete("comment_audio", "comment_id=?", args);
            sql.delete("comment_history", "comment_id=?", args);
            sql.delete("comments", "id=?", args);
            sql.delete("documents",
                    "document_key NOT IN (SELECT DISTINCT document_key FROM comments)",
                    null);
            sql.setTransactionSuccessful();
        } finally {
            sql.endTransaction();
        }
        for (String path : audioPaths) deleteAudioFile(context, path);
    }

    static String formatAudioDuration(long millis) {
        long totalSeconds = Math.max(0L, millis) / 1000L;
        return String.format(Locale.US, "%d:%02d", totalSeconds / 60L, totalSeconds % 60L);
    }

    static synchronized void syncAnchors(Context context, String documentKey,
                                         String documentName,
                                         List<DocumentComment> comments) {
        if (documentKey == null || comments == null) return;
        SQLiteDatabase sql = db(context);
        sql.beginTransaction();
        try {
            long now = System.currentTimeMillis();
            ensureDocument(sql, documentKey, documentName, now);
            Map<Long, Object[]> previous = new HashMap<>();
            try (Cursor cursor = sql.query("comments",
                    new String[]{"id", "start_offset", "end_offset", "quote", "occurrence"},
                    "document_key=?", new String[]{documentKey}, null, null, null)) {
                while (cursor.moveToNext()) {
                    previous.put(cursor.getLong(0), new Object[]{
                            cursor.getInt(1), cursor.getInt(2),
                            cursor.getString(3), cursor.getInt(4)});
                }
            }
            for (DocumentComment comment : comments) {
                if (comment == null || comment.id <= 0) continue;
                Object[] old = previous.get(comment.id);
                if (old == null) continue;
                int oldStart = (Integer) old[0];
                int oldEnd = (Integer) old[1];
                String oldQuote = (String) old[2];
                int oldOccurrence = (Integer) old[3];
                boolean quoteChanged = !Objects.equals(oldQuote, comment.quote);
                boolean moved = oldStart != comment.start || oldEnd != comment.end
                        || oldOccurrence != comment.occurrence;
                if (!quoteChanged && !moved) continue;
                ContentValues values = new ContentValues();
                values.put("start_offset", comment.start);
                values.put("end_offset", comment.end);
                values.put("quote", comment.quote == null ? "" : comment.quote);
                values.put("occurrence", comment.occurrence);
                sql.update("comments", values, "id=?",
                        new String[]{String.valueOf(comment.id)});
                insertHistory(sql, comment.id, now, "moved", null, null,
                        oldStart, oldEnd, comment.start, comment.end);
            }
            sql.setTransactionSuccessful();
        } finally {
            sql.endTransaction();
        }
    }

    static synchronized List<CommentHistory> loadHistory(Context context, long commentId) {
        List<CommentHistory> result = new ArrayList<>();
        SQLiteDatabase sql = db(context);
        try (Cursor cursor = sql.query("comment_history",
                new String[]{"id", "comment_id", "changed_at", "action", "old_text",
                        "new_text", "old_start", "old_end", "new_start", "new_end"},
                "comment_id=?", new String[]{String.valueOf(commentId)},
                null, null, "changed_at ASC, id ASC")) {
            while (cursor.moveToNext()) {
                CommentHistory history = new CommentHistory();
                history.id = cursor.getLong(0);
                history.commentId = cursor.getLong(1);
                history.changedAt = cursor.getLong(2);
                history.action = cursor.getString(3);
                history.oldText = cursor.getString(4);
                history.newText = cursor.getString(5);
                history.oldStart = cursor.getInt(6);
                history.oldEnd = cursor.getInt(7);
                history.newStart = cursor.getInt(8);
                history.newEnd = cursor.getInt(9);
                result.add(history);
            }
        } catch (Exception ignored) {
            // Return partial history if the row is damaged.
        }
        return result;
    }

    static synchronized List<DocumentComments> loadAll(Context context) {
        SQLiteDatabase sql = db(context);
        Map<String, String> names = new HashMap<>();
        try (Cursor cursor = sql.query("documents",
                new String[]{"document_key", "name"}, null, null, null, null, null)) {
            while (cursor.moveToNext()) {
                names.put(cursor.getString(0), cursor.getString(1));
            }
        } catch (Exception ignored) {
            // Fall back to document keys as names.
        }
        Map<String, List<DocumentComment>> grouped = new LinkedHashMap<>();
        try (Cursor cursor = sql.query("comments",
                new String[]{"id", "document_key", "start_offset", "end_offset",
                        "quote", "comment", "occurrence", "created_at", "updated_at",
                        "anchor_page", "anchor_x", "anchor_y",
                        "anchor_before", "anchor_after", "anchor_ratio"},
                null, null, null, null, "id ASC")) {
            while (cursor.moveToNext()) {
                String documentKey = cursor.getString(1);
                DocumentComment comment = new DocumentComment(
                        cursor.getLong(0), cursor.getInt(2), cursor.getInt(3),
                        cursor.getString(4), cursor.getString(5));
                comment.occurrence = cursor.getInt(6);
                comment.createdAt = cursor.getLong(7);
                comment.updatedAt = cursor.getLong(8);
                comment.anchorPage = cursor.getInt(9);
                comment.anchorX = cursor.getFloat(10);
                comment.anchorY = cursor.getFloat(11);
                comment.anchorBefore = cursor.getString(12);
                comment.anchorAfter = cursor.getString(13);
                comment.anchorRatio = cursor.getFloat(14);
                List<DocumentComment> list = grouped.get(documentKey);
                if (list == null) {
                    list = new ArrayList<>();
                    grouped.put(documentKey, list);
                }
                list.add(comment);
            }
        } catch (Exception ignored) {
            // Return whatever was grouped so far.
        }
        attachAudioForAll(sql, grouped);
        List<DocumentComments> documents = new ArrayList<>();
        for (Map.Entry<String, List<DocumentComment>> entry : grouped.entrySet()) {
            String key = entry.getKey();
            String name = names.get(key);
            if (name == null || name.isEmpty()) name = key;
            documents.add(new DocumentComments(key, name, entry.getValue()));
        }
        Collections.sort(documents, new Comparator<DocumentComments>() {
            @Override
            public int compare(DocumentComments left, DocumentComments right) {
                return left.name.compareToIgnoreCase(right.name);
            }
        });
        return documents;
    }

    static String formatTimestamp(Context context, long timestamp) {
        if (timestamp <= 0) return "";
        DateFormat format = DateFormat.getDateTimeInstance(
                DateFormat.MEDIUM, DateFormat.SHORT, Locale.getDefault());
        return format.format(new Date(timestamp));
    }

    static String historyActionLabel(Context context, String action) {
        if ("created".equals(action)) return context.getString(R.string.comment_history_created);
        if ("edited".equals(action)) return context.getString(R.string.comment_history_edited);
        if ("moved".equals(action)) return context.getString(R.string.comment_history_moved);
        return action == null ? "" : action;
    }

    private static int selectableBackground(Activity activity) {
        TypedValue value = new TypedValue();
        if (activity.getTheme().resolveAttribute(
                android.R.attr.selectableItemBackground, value, true)) {
            return value.resourceId;
        }
        return 0;
    }

    static void showAllCommentsDialog(final Activity activity) {
        final List<DocumentComments> documents = loadAll(activity);
        if (documents.isEmpty()) {
            new AlertDialog.Builder(activity)
                    .setTitle(R.string.all_comments_title)
                    .setMessage(R.string.no_comments)
                    .setPositiveButton(android.R.string.ok, null)
                    .show();
            return;
        }
        final AlertDialog[] dialogHolder = new AlertDialog[1];
        float density = activity.getResources().getDisplayMetrics().density;
        LinearLayout content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(Math.round(16 * density), Math.round(12 * density),
                Math.round(16 * density), 0);

        ScrollView scroll = new ScrollView(activity);
        LinearLayout list = new LinearLayout(activity);
        list.setOrientation(LinearLayout.VERTICAL);
        int textPrimary = activity.getResources().getColor(R.color.text_primary);
        int textSecondary = activity.getResources().getColor(R.color.text_secondary);
        int rowBackground = selectableBackground(activity);

        for (final DocumentComments document : documents) {
            for (final DocumentComment comment : document.comments) {
                LinearLayout card = new LinearLayout(activity);
                card.setOrientation(LinearLayout.VERTICAL);
                card.setPadding(Math.round(12 * density), Math.round(10 * density),
                        Math.round(8 * density), Math.round(10 * density));
                card.setBackgroundResource(R.drawable.dialog_input_background);
                card.setClickable(true);
                card.setOnClickListener(v -> {
                    if (dialogHolder[0] != null) dialogHolder[0].dismiss();
                    openComment(activity, document.key, comment.id);
                });

                TextView body = new TextView(activity);
                String bodyText = comment.comment == null ? "" : comment.comment;
                if (bodyText.isEmpty()) {
                    body.setText(activity.getString(R.string.comment_bookmark));
                    body.setTextColor(textSecondary);
                    body.setTypeface(Typeface.DEFAULT, Typeface.ITALIC);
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
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT);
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
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
                fileParams.topMargin = Math.round(4 * density);
                card.addView(fileView, fileParams);

                StringBuilder meta = new StringBuilder();
                meta.append(activity.getString(R.string.comment_created,
                        formatTimestamp(activity, comment.createdAt)));
                if (comment.updatedAt > comment.createdAt) {
                    meta.append(" · ").append(activity.getString(R.string.comment_updated,
                            formatTimestamp(activity, comment.updatedAt)));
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
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT));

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
                footer.addView(new android.view.View(activity),
                        new LinearLayout.LayoutParams(0, 1, 1f));

                ImageButton deleteButton = new ImageButton(activity);
                deleteButton.setImageResource(R.drawable.ic_delete);
                deleteButton.setContentDescription(activity.getString(R.string.delete_comment));
                deleteButton.setScaleType(android.widget.ImageView.ScaleType.CENTER_INSIDE);
                int deletePadding = Math.round(8 * density);
                deleteButton.setPadding(deletePadding, deletePadding,
                        deletePadding, deletePadding);
                if (rowBackground != 0) deleteButton.setBackgroundResource(rowBackground);
                deleteButton.setClickable(true);
                deleteButton.setOnClickListener(v -> new AlertDialog.Builder(activity)
                        .setMessage(R.string.delete_comment_confirm)
                        .setPositiveButton(R.string.delete_comment, (dialog, which) -> {
                            deleteCommentFromDialog(activity, comment.id);
                            if (dialogHolder[0] != null) dialogHolder[0].dismiss();
                            showAllCommentsDialog(activity);
                        })
                        .setNegativeButton(android.R.string.cancel, null)
                        .show());
                int deleteSize = Math.round(36 * density);
                footer.addView(deleteButton, new LinearLayout.LayoutParams(
                        deleteSize, deleteSize));
                LinearLayout.LayoutParams footerParams = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
                footerParams.topMargin = Math.round(2 * density);
                card.addView(footer, footerParams);

                LinearLayout.LayoutParams cardParams = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
                cardParams.bottomMargin = Math.round(10 * density);
                list.addView(card, cardParams);
            }
        }
        scroll.addView(list);
        int maxHeight = Math.round(activity.getResources().getDisplayMetrics().heightPixels * 0.6f);
        content.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, maxHeight));
        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setView(content)
                .setNegativeButton(android.R.string.cancel, null)
                .create();
        dialogHolder[0] = dialog;
        dialog.show();
    }

    private static void deleteCommentFromDialog(Activity activity, long commentId) {
        if (activity instanceof ViewerActivity
                && ((ViewerActivity) activity).removeCommentById(commentId)) {
            return;
        }
        deleteComment(activity, commentId);
    }

    private static void openComment(Activity activity, String documentKey, long commentId) {
        if (activity instanceof ViewerActivity
                && ((ViewerActivity) activity).jumpToStoredComment(documentKey, commentId)) {
            return;
        }
        Intent intent = new Intent(activity, ViewerActivity.class);
        intent.setAction(Intent.ACTION_VIEW);
        if (documentKey != null && documentKey.startsWith("uri:")) {
            Uri uri = Uri.parse(documentKey.substring("uri:".length()));
            intent.setData(uri);
            intent.putExtra(ViewerActivity.EXTRA_COMMENT_ID, commentId);
        } else if (documentKey != null && documentKey.startsWith("file:")) {
            intent.putExtra(ViewerActivity.EXTRA_LOCAL_PATH,
                    documentKey.substring("file:".length()));
            intent.putExtra(ViewerActivity.EXTRA_COMMENT_ID, commentId);
        } else {
            Toast.makeText(activity, R.string.location_unavailable, Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            activity.startActivity(intent);
        } catch (Exception ignored) {
            Toast.makeText(activity, R.string.location_unavailable, Toast.LENGTH_SHORT).show();
        }
    }
}
