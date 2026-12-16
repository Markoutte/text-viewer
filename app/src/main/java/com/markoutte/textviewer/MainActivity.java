package com.markoutte.textviewer;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.TextView;

/** Launcher screen: a single "Open file" action. */
public class MainActivity extends Activity {

    private static final int REQUEST_OPEN_DOCUMENT = 1001;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        setTheme(ThemeUtil.isNight(this) ? R.style.AppTheme_Dark : R.style.AppTheme_Light);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        View openButton = findViewById(R.id.open_file_button);
        openButton.setOnClickListener(v -> pickFile());
        View newDocumentButton = findViewById(R.id.new_document_button);
        newDocumentButton.setOnClickListener(v -> NewDocument.startPicker(this));
        View commentsButton = findViewById(R.id.all_comments_button);
        commentsButton.setOnClickListener(v -> CommentStore.showAllCommentsDialog(this));
        TextView appInfo = findViewById(R.id.app_info);
        appInfo.setText(getString(R.string.app_info, BuildConfig.VERSION_NAME,
                BuildConfig.VERSION_CODE, BuildConfig.BUILD_TIME));
    }

    @Override
    protected void onResume() {
        super.onResume();
        StorageAccess.rememberAccess(this);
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
