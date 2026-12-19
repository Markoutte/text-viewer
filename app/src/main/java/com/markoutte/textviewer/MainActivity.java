package com.markoutte.textviewer;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Intent;
import android.graphics.Color;
import java.io.File;
import java.io.InputStream;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;

/** Launcher screen with recent files and primary file actions. */
public class MainActivity extends Activity {

    private static final int REQUEST_OPEN_DOCUMENT = 1001;
    private static final String ACTION_NEW_NOTE =
            "com.markoutte.textviewer.action.NEW_NOTE";
    private static final String ACTION_NEW_CANVAS =
            "com.markoutte.textviewer.action.NEW_CANVAS";
    private static final String ACTION_RECORD_AUDIO =
            "com.markoutte.textviewer.action.RECORD_AUDIO";
    private static final String ACTION_TAKE_PHOTO =
            "com.markoutte.textviewer.action.TAKE_PHOTO";
    private int appInfoTapCount;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        AppLog.init(getApplicationContext());
        AppShortcuts.clearDynamicShortcuts(this);
        AppLog.log("UI", "MainActivity.onCreate");
        setTheme(ThemeUtil.isNight(this) ? R.style.AppTheme_Dark : R.style.AppTheme_Light);
        super.onCreate(savedInstanceState);
        if (handleShortcut(getIntent())) return;
        setContentView(R.layout.activity_main);

        View openButton = findViewById(R.id.open_file_button);
        openButton.setOnClickListener(v -> pickFile());
        View newDocumentButton = findViewById(R.id.new_document_button);
        newDocumentButton.setOnClickListener(v -> NewDocument.startPicker(this));
        View commentsButton = findViewById(R.id.all_comments_button);
        commentsButton.setOnClickListener(v -> CommentStore.showAllCommentsDialog(this));
        View colorScreenButton = findViewById(R.id.color_screen_button);
        colorScreenButton.setOnClickListener(v -> showColorPickerDialog());
        View notebookButton = findViewById(R.id.notebook_button);
        notebookButton.setOnClickListener(v -> startActivity(
                new Intent(this, NotesActivity.class)));
        TextView appInfo = findViewById(R.id.app_info);
        appInfo.setText(getString(R.string.app_info, BuildConfig.VERSION_NAME,
                BuildConfig.VERSION_CODE, BuildConfig.BUILD_TIME));
        appInfo.setOnClickListener(v -> {
            appInfoTapCount++;
            if (appInfoTapCount >= 5) {
                appInfoTapCount = 0;
                AppLog.showDialog(this);
            }
        });
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleShortcut(intent);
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
            Intent notes = new Intent(this, NotesActivity.class);
            notes.putExtra(NotesActivity.EXTRA_START_AUDIO, true);
            startActivity(notes);
            finish();
            return true;
        }
        Intent notes = new Intent(this, NotesActivity.class);
        notes.putExtra(NotesActivity.EXTRA_TAKE_PHOTO, true);
        startActivity(notes);
        finish();
        return true;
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
            window.setGravity(android.view.Gravity.CENTER);
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            window.setDimAmount(0.35f);
        }
        dialog.setCanceledOnTouchOutside(true);
        dialog.show();
        if (window != null) {
            window.setLayout(size, size);
            window.setGravity(android.view.Gravity.CENTER);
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
            empty.setGravity(android.view.Gravity.CENTER);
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
