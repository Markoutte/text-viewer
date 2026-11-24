package com.markoutte.textviewer;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.provider.DocumentsContract;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ListView;
import android.widget.PopupMenu;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/** Launcher screen: a list of recently opened text files. */
public class MainActivity extends Activity {

    private static final int REQUEST_OPEN_DOCUMENT = 1001;

    private final List<RecentEntry> entries = new ArrayList<>();
    private ListView list;
    private RecentAdapter adapter;
    private View moreButton;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        setTheme(ThemeUtil.isNight(this) ? R.style.AppTheme_Dark : R.style.AppTheme_Light);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        View empty = findViewById(R.id.empty_view);
        View emptyOpen = empty.findViewById(R.id.empty_open_button);
        emptyOpen.setOnClickListener(v -> pickFile());
        findViewById(R.id.header_open).setOnClickListener(v -> pickFile());
        moreButton = findViewById(R.id.header_more);
        moreButton.setOnClickListener(this::showOverflowMenu);

        list = findViewById(R.id.recent_list);
        list.setEmptyView(empty);
        list.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                openEntry(entries.get(position));
            }
        });
        list.setOnItemLongClickListener(new AdapterView.OnItemLongClickListener() {
            @Override
            public boolean onItemLongClick(AdapterView<?> parent, View view, int position, long id) {
                showEntryOptions(entries.get(position));
                return true;
            }
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    private void refresh() {
        entries.clear();
        entries.addAll(RecentStore.list(this));
        moreButton.setVisibility(entries.isEmpty() ? View.GONE : View.VISIBLE);
        if (adapter == null) {
            adapter = new RecentAdapter(this, entries, this::revealInFileManager);
            list.setAdapter(adapter);
        } else {
            adapter.notifyDataSetChanged();
        }
    }

    private void showEntryOptions(final RecentEntry entry) {
        final boolean canReveal = entry.uri != null;
        final String[] options = canReveal
                ? new String[]{getString(R.string.open),
                        getString(R.string.show_in_file_manager),
                        getString(R.string.remove_from_list)}
                : new String[]{getString(R.string.open), getString(R.string.remove_from_list)};
        new AlertDialog.Builder(this)
                .setTitle(entry.name)
                .setItems(options, (dialog, which) -> {
                    if (which == 0) {
                        openEntry(entry);
                    } else if (canReveal && which == 1) {
                        revealInFileManager(entry);
                    } else {
                        RecentStore.remove(MainActivity.this, entry);
                        refresh();
                    }
                })
                .show();
    }

    private void revealInFileManager(RecentEntry entry) {
        if (entry.uri == null) {
            return;
        }
        Uri uri;
        try {
            uri = Uri.parse(entry.uri);
        } catch (Exception e) {
            toastRevealFailed();
            return;
        }

        Uri location = null;
        String mimeType = null;
        if ("content".equals(uri.getScheme())) {
            location = parentDocumentUri(uri);
            mimeType = DocumentsContract.Document.MIME_TYPE_DIR;
        } else if ("file".equals(uri.getScheme()) && uri.getPath() != null) {
            File parent = new File(uri.getPath()).getParentFile();
            if (parent != null) {
                location = Uri.fromFile(parent);
                mimeType = "resource/folder";
            }
        }
        if (location == null) {
            toastRevealFailed();
            return;
        }

        String[] candidateTypes = {mimeType, "resource/folder", null};
        for (String type : candidateTypes) {
            Intent intent = new Intent(Intent.ACTION_VIEW);
            if (type == null) {
                intent.setData(location);
            } else {
                intent.setDataAndType(location, type);
            }
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            try {
                startActivity(intent);
                return;
            } catch (Exception ignored) {
                // Try the next MIME type before giving up.
            }
        }
        toastRevealFailed();
    }

    private Uri parentDocumentUri(Uri uri) {
        try {
            String authority = uri.getAuthority();
            if (authority == null) {
                return null;
            }
            String documentId = DocumentsContract.getDocumentId(uri);
            if (documentId == null) {
                return null;
            }
            String parentId = null;
            int slash = documentId.lastIndexOf('/');
            if (slash > 0) {
                parentId = documentId.substring(0, slash);
            } else if ("com.android.providers.downloads.documents".equals(authority)) {
                parentId = "downloads";
            } else {
                int colon = documentId.indexOf(':');
                if (colon >= 0) {
                    parentId = documentId.substring(0, colon + 1);
                }
            }
            if (parentId == null || parentId.equals(documentId)) {
                return null;
            }
            return DocumentsContract.buildDocumentUri(authority, parentId);
        } catch (Exception ignored) {
            return null;
        }
    }

    private void toastRevealFailed() {
        Toast.makeText(this, R.string.reveal_unavailable, Toast.LENGTH_SHORT).show();
    }

    private void openEntry(RecentEntry entry) {
        Uri uri = entry.uri != null ? Uri.parse(entry.uri) : null;
        if (uri == null && entry.cacheFileName == null) {
            return;
        }
        Intent intent = new Intent(this, ViewerActivity.class);
        intent.setAction(Intent.ACTION_VIEW);
        if (uri != null) {
            intent.setDataAndType(uri, Util.guessMimeType(this, uri, entry.name));
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        }
        intent.putExtra(ViewerActivity.EXTRA_NAME, entry.name);
        intent.putExtra(ViewerActivity.EXTRA_CACHE, entry.cacheFileName);
        intent.putExtra(ViewerActivity.EXTRA_ID, entry.id);
        startActivity(intent);
    }

    private void pickFile() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                "text/*",
                "application/json",
                "application/xml",
                "application/javascript",
                "application/x-sh",
                "application/x-yaml",
                "application/x-markdown",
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
        if (requestCode != REQUEST_OPEN_DOCUMENT || resultCode != RESULT_OK || data == null) {
            return;
        }
        Uri uri = data.getData();
        if (uri == null) {
            return;
        }
        int flags = data.getFlags() & Intent.FLAG_GRANT_READ_URI_PERMISSION;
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
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        intent.putExtra(ViewerActivity.EXTRA_NAME, name);
        startActivity(intent);
    }

    private void showOverflowMenu(View anchor) {
        PopupMenu popup = new PopupMenu(this, anchor);
        popup.getMenuInflater().inflate(R.menu.menu_main, popup.getMenu());
        popup.getMenu().findItem(R.id.action_clear_recents).setEnabled(!entries.isEmpty());
        popup.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == R.id.action_clear_recents) {
                confirmClearRecents();
                return true;
            }
            return false;
        });
        popup.show();
    }

    private void confirmClearRecents() {
        if (entries.isEmpty()) {
            return;
        }
        new AlertDialog.Builder(this)
                .setMessage(R.string.clear_recents_confirm)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.clear, (dialog, which) -> {
                    RecentStore.clear(MainActivity.this);
                    refresh();
                })
                .show();
    }
}
