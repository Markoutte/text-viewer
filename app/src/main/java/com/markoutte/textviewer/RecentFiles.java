package com.markoutte.textviewer;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/** Stores the most recently opened files for the launcher screen. */
final class RecentFiles {

    private static final String PREFS = "recent_files";
    private static final String KEY_ITEMS = "items";
    private static final int MAX_ITEMS = 20;

    static final class Entry {
        String uri;
        String localPath;
        String name;
        String folder;
        String mime;
        long openedAt;
    }

    private RecentFiles() {
    }

    static synchronized List<Entry> load(Context context) {
        List<Entry> result = new ArrayList<>();
        try {
            SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            String raw = prefs.getString(KEY_ITEMS, "[]");
            JSONArray array = new JSONArray(raw);
            for (int i = 0; i < array.length() && result.size() < MAX_ITEMS; i++) {
                JSONObject item = array.optJSONObject(i);
                if (item == null) continue;
                Entry entry = new Entry();
                entry.uri = emptyToNull(item.optString("uri", ""));
                entry.localPath = emptyToNull(item.optString("localPath", ""));
                entry.name = item.optString("name", "");
                entry.folder = item.optString("folder", "");
                entry.mime = item.optString("mime", "");
                entry.openedAt = item.optLong("openedAt", 0L);
                if (entry.uri == null && entry.localPath == null) continue;
                if (entry.folder == null || entry.folder.isEmpty()) {
                    Uri parsedUri = entry.uri == null ? null : Uri.parse(entry.uri);
                    File localFile = entry.localPath == null ? null : new File(entry.localPath);
                    entry.folder = resolveFolder(context, parsedUri, localFile);
                }
                result.add(entry);
            }
        } catch (Exception ignored) {
            // Return whatever could be parsed.
        }
        return result;
    }

    static synchronized void record(Context context, Uri uri, File localFile, String name) {
        String uriText = uri == null ? null : uri.toString();
        String localPath = null;
        if (localFile != null) {
            try {
                localPath = localFile.getCanonicalPath();
            } catch (Exception ignored) {
                localPath = localFile.getAbsolutePath();
            }
        }
        if (uriText == null && localPath == null) return;
        List<Entry> entries = load(context);
        String key = uriText != null ? "uri:" + uriText : "file:" + localPath;
        for (int i = entries.size() - 1; i >= 0; i--) {
            Entry existing = entries.get(i);
            String existingKey = existing.uri != null ? "uri:" + existing.uri
                    : "file:" + existing.localPath;
            if (key.equals(existingKey)) entries.remove(i);
        }
        Entry entry = new Entry();
        entry.uri = uriText;
        entry.localPath = localPath;
        entry.name = name == null || name.trim().isEmpty()
                ? (uri == null ? "?" : Util.queryDisplayName(context, uri)) : name;
        if (entry.name == null || entry.name.trim().isEmpty()) entry.name = "?";
        entry.folder = resolveFolder(context, uri, localFile);
        entry.mime = uri == null ? "" : Util.guessMimeType(context, uri, entry.name);
        entry.openedAt = System.currentTimeMillis();
        entries.add(0, entry);
        while (entries.size() > MAX_ITEMS) entries.remove(entries.size() - 1);
        save(context, entries);
    }

    private static void save(Context context, List<Entry> entries) {
        try {
            JSONArray array = new JSONArray();
            for (Entry entry : entries) {
                JSONObject item = new JSONObject();
                item.put("uri", entry.uri == null ? "" : entry.uri);
                item.put("localPath", entry.localPath == null ? "" : entry.localPath);
                item.put("name", entry.name == null ? "" : entry.name);
                item.put("folder", entry.folder == null ? "" : entry.folder);
                item.put("mime", entry.mime == null ? "" : entry.mime);
                item.put("openedAt", entry.openedAt);
                array.put(item);
            }
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .edit().putString(KEY_ITEMS, array.toString()).apply();
        } catch (Exception ignored) {
            // Ignore persistence failures.
        }
    }

    private static String resolveFolder(Context context, Uri uri, File localFile) {
        File file = localFile;
        if (file == null && uri != null) {
            try {
                file = Util.documentFile(context, uri);
            } catch (Exception ignored) {
                file = null;
            }
        }
        if (file != null) {
            File parent = file.getParentFile();
            if (parent != null) return parent.getAbsolutePath();
        }
        if (uri != null) {
            try {
                String docId = android.provider.DocumentsContract.getDocumentId(uri);
                if (docId != null && !docId.isEmpty()) {
                    int colon = docId.indexOf(':');
                    String path = colon >= 0 ? docId.substring(colon + 1) : docId;
                    int slash = path.lastIndexOf('/');
                    String folder = slash > 0 ? path.substring(0, slash)
                            : (slash == 0 ? "/" : "");
                    if (!folder.isEmpty()) {
                        if (docId.startsWith("primary:")) {
                            return "/storage/emulated/0/" + folder;
                        }
                        return colon >= 0 ? docId.substring(0, colon + 1) + folder : folder;
                    }
                }
            } catch (Exception ignored) {
                // Not a documents-provider URI.
            }
            String last = uri.getLastPathSegment();
            if (last != null) {
                last = Uri.decode(last);
                int slash = last.lastIndexOf('/');
                if (slash >= 0) return last.substring(0, slash);
            }
        }
        return "";
    }

    private static String emptyToNull(String value) {
        return value == null || value.trim().isEmpty() ? null : value;
    }
}
