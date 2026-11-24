package com.markoutte.textviewer;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.widget.AdapterView;
import android.widget.Button;
import android.widget.ListView;

import java.util.ArrayList;
import java.util.List;

/** Launcher screen: a list of recently opened text files. */
public class MainActivity extends Activity {

    private static final int REQUEST_OPEN_DOCUMENT = 1001;

    private final List<RecentEntry> entries = new ArrayList<>();
    private ListView list;
    private RecentAdapter adapter;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        setTheme(ThemeUtil.isNight(this) ? R.style.AppTheme_Dark : R.style.AppTheme_Light);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        if (getActionBar() != null) {
            getActionBar().setSubtitle(R.string.recent_files);
        }

        View empty = findViewById(R.id.empty_view);
        Button openButton = empty.findViewById(R.id.empty_open_button);
        openButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                pickFile();
            }
        });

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
        if (adapter == null) {
            adapter = new RecentAdapter(this, entries);
            list.setAdapter(adapter);
        } else {
            adapter.notifyDataSetChanged();
        }
    }

    private void showEntryOptions(final RecentEntry entry) {
        new AlertDialog.Builder(this)
                .setTitle(entry.name)
                .setItems(new String[]{getString(R.string.open), getString(R.string.remove_from_list)},
                        (dialog, which) -> {
                            if (which == 0) {
                                openEntry(entry);
                            } else {
                                RecentStore.remove(MainActivity.this, entry);
                                refresh();
                            }
                        })
                .show();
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

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.menu_main, menu);
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        int id = item.getItemId();
        if (id == R.id.action_open) {
            pickFile();
            return true;
        }
        if (id == R.id.action_clear_recents) {
            if (!entries.isEmpty()) {
                new AlertDialog.Builder(this)
                        .setMessage(R.string.clear_recents_confirm)
                        .setNegativeButton(android.R.string.cancel, null)
                        .setPositiveButton(R.string.clear, (dialog, which) -> {
                            RecentStore.clear(MainActivity.this);
                            refresh();
                        })
                        .show();
            }
            return true;
        }
        return super.onOptionsItemSelected(item);
    }
}
