package com.markoutte.textviewer;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.widget.Toast;

import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;

/** Handles the "Save to phone" action in the system share chooser. */
public class SaveNotesExportActivity extends Activity {

    static final String EXTRA_CLEAR_NOTES =
            "com.markoutte.textviewer.extra.CLEAR_NOTES_AFTER_SAVE";

    private static final int REQUEST_SAVE = 7001;

    private Uri sourceUri;
    private String fileName;
    private boolean clearNotesAfterSave;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        AppLog.init(getApplicationContext());
        Intent intent = getIntent();
        sourceUri = intent == null ? null : intent.getData();
        fileName = intent == null ? null : intent.getStringExtra(Intent.EXTRA_TITLE);
        clearNotesAfterSave = intent != null
                && intent.getBooleanExtra(EXTRA_CLEAR_NOTES, false);
        if (sourceUri == null || !"content".equals(sourceUri.getScheme())
                || !NotesExportProvider.AUTHORITY.equals(sourceUri.getAuthority())) {
            finish();
            return;
        }
        if (fileName == null || fileName.trim().isEmpty()) {
            fileName = sourceUri.getLastPathSegment();
        }
        if (fileName == null || fileName.trim().isEmpty()) fileName = "notes.zip";
        Intent create = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        create.addCategory(Intent.CATEGORY_OPENABLE);
        create.setType("application/zip");
        create.putExtra(Intent.EXTRA_TITLE, fileName);
        create.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        try {
            startActivityForResult(create, REQUEST_SAVE);
        } catch (Exception e) {
            Toast.makeText(this, R.string.notes_export_failed, Toast.LENGTH_SHORT).show();
            finish();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST_SAVE) return;
        if (resultCode != RESULT_OK || data == null || data.getData() == null) {
            finish();
            return;
        }
        final Uri target = data.getData();
        final Uri source = sourceUri;
        new Thread(() -> {
            boolean success = false;
            try (InputStream in = getContentResolver().openInputStream(source);
                 OutputStream out = getContentResolver().openOutputStream(target)) {
                if (in != null && out != null) {
                    byte[] buffer = new byte[16384];
                    int read;
                    while ((read = in.read(buffer)) > 0) {
                        out.write(buffer, 0, read);
                    }
                    out.flush();
                    success = true;
                }
            } catch (Exception e) {
                AppLog.log("NOTES", "save export failed: " + e);
            }
            final boolean ok = success;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (!ok) {
                    Toast.makeText(this, R.string.notes_export_failed,
                            Toast.LENGTH_SHORT).show();
                    finish();
                    return;
                }
                if (!clearNotesAfterSave) {
                    Toast.makeText(this, R.string.notes_export_saved,
                            Toast.LENGTH_SHORT).show();
                    finish();
                    return;
                }
                new AlertDialog.Builder(this)
                        .setTitle(R.string.notes_clear_confirm_title)
                        .setMessage(R.string.notes_clear_confirm_message)
                        .setPositiveButton(R.string.notes_clear_action,
                                (dialog, which) -> {
                                    clearAllNotes();
                                    Toast.makeText(this, R.string.notes_cleared,
                                            Toast.LENGTH_SHORT).show();
                                    finish();
                                })
                        .setNegativeButton(android.R.string.cancel,
                                (dialog, which) -> {
                                    Toast.makeText(this, R.string.notes_export_saved,
                                            Toast.LENGTH_SHORT).show();
                                    finish();
                                })
                        .setOnCancelListener(dialog -> {
                            Toast.makeText(this, R.string.notes_export_saved,
                                    Toast.LENGTH_SHORT).show();
                            finish();
                        })
                        .show();
            });
        }, "notes-export-save").start();
    }

    private void clearAllNotes() {
        File root = NoteStore.root(this);
        File[] children = root.listFiles();
        if (children != null) {
            for (File child : children) {
                if (child != null && !child.getName().startsWith(".")) {
                    NoteStore.delete(child);
                }
            }
        }
        AppLog.log("NOTES", "all notes cleared after export");
    }
}
