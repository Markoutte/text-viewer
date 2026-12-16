package com.markoutte.textviewer;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;

/** Shared helper for creating a new text document through the system picker. */
final class NewDocument {

    static final int REQUEST_CODE = 4001;

    private NewDocument() {
    }

    static void startPicker(Activity activity) {
        Intent create = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        create.addCategory(Intent.CATEGORY_OPENABLE);
        // Wildcard MIME prevents the system picker from forcing a .txt suffix
        // when the user chooses another extension such as .md.
        create.setType("*/*");
        create.putExtra(Intent.EXTRA_TITLE,
                activity.getString(R.string.new_document_default_name));
        create.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try {
            activity.startActivityForResult(create, REQUEST_CODE);
        } catch (Exception e) {
            new AlertDialog.Builder(activity)
                    .setMessage(R.string.no_file_picker)
                    .setPositiveButton(android.R.string.ok, null)
                    .show();
        }
    }

    static void openCreated(Activity activity, Intent data) {
        if (data == null) return;
        Uri uri = data.getData();
        if (uri == null) return;
        int flags = data.getFlags() & (Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        if (flags != 0) {
            try {
                activity.getContentResolver().takePersistableUriPermission(uri, flags);
            } catch (Exception ignored) {
                // Not every provider grants persistable permissions; the temporary grant still works.
            }
        }
        String name = Util.queryDisplayName(activity, uri);
        Intent intent = new Intent(activity, ViewerActivity.class);
        intent.setAction(Intent.ACTION_VIEW);
        intent.setDataAndType(uri, Util.guessMimeType(activity, uri, name));
        intent.addFlags(flags);
        intent.putExtra(ViewerActivity.EXTRA_START_EDITING, true);
        activity.startActivity(intent);
    }
}
