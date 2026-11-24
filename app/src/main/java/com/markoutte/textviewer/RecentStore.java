package com.markoutte.textviewer;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;

/** Persists the recent files list and a small cached copy of each file. */
final class RecentStore {

    private static final String PREFS = "recent_files";
    private static final String KEY_ENTRIES = "entries";
    private static final int MAX_ENTRIES = 30;
    private static final long MAX_CACHE_BYTES = 2L * 1024 * 1024;

    private RecentStore() {
    }

    static List<RecentEntry> list(Context context) {
        List<RecentEntry> entries = new ArrayList<>();
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String raw = prefs.getString(KEY_ENTRIES, "[]");
        try {
            JSONArray array = new JSONArray(raw);
            for (int i = 0; i < array.length(); i++) {
                JSONObject object = array.optJSONObject(i);
                if (object == null) {
                    continue;
                }
                RecentEntry entry = RecentEntry.fromJson(object);
                if (entry == null) {
                    continue;
                }
                if (entry.uri == null) {
                    if (entry.cacheFileName == null) {
                        continue;
                    }
                    File cached = new File(TextLoader.cacheDir(context), entry.cacheFileName);
                    if (!cached.isFile()) {
                        continue;
                    }
                }
                entries.add(entry);
            }
        } catch (Exception ignored) {
            // Corrupt list: start clean rather than crash.
        }
        return entries;
    }

    static RecentEntry add(Context context, Uri uri, String name, TextLoader.Result result,
                           String preferredId) {
        if (name == null || name.trim().isEmpty()) {
            name = "Text file";
        }
        List<RecentEntry> entries = list(context);
        String uriString = uri != null ? uri.toString() : null;
        String id;
        if (uriString != null) {
            id = uriString;
        } else if (preferredId != null && !preferredId.isEmpty()) {
            id = preferredId;
        } else {
            id = "text:" + System.currentTimeMillis() + ":"
                    + Integer.toHexString(name.hashCode());
        }
        for (int i = entries.size() - 1; i >= 0; i--) {
            RecentEntry old = entries.get(i);
            if (id.equals(old.id)) {
                deleteCache(context, old);
                entries.remove(i);
            }
        }

        long now = System.currentTimeMillis();
        String cacheFileName = null;
        if (result != null && result.text != null && !result.text.isEmpty()
                && result.bytesRead <= MAX_CACHE_BYTES) {
            try {
                cacheFileName = writeCache(context, id, now, result.text);
            } catch (IOException ignored) {
                // The URI itself may still be readable next time.
            }
        }

        RecentEntry entry = new RecentEntry(id, uriString, name, now, cacheFileName,
                result != null ? result.bytesRead : -1);
        entries.add(0, entry);
        while (entries.size() > MAX_ENTRIES) {
            deleteCache(context, entries.remove(entries.size() - 1));
        }
        save(context, entries);
        return entry;
    }

    static void remove(Context context, RecentEntry entry) {
        List<RecentEntry> entries = list(context);
        for (int i = entries.size() - 1; i >= 0; i--) {
            if (entries.get(i).id.equals(entry.id)) {
                deleteCache(context, entries.remove(i));
            }
        }
        save(context, entries);
    }

    static void clear(Context context) {
        File dir = TextLoader.cacheDir(context);
        File[] files = dir.listFiles();
        if (files != null) {
            for (File file : files) {
                //noinspection ResultOfMethodCallIgnored
                file.delete();
            }
        }
        save(context, new ArrayList<RecentEntry>());
    }

    private static void save(Context context, List<RecentEntry> entries) {
        JSONArray array = new JSONArray();
        for (RecentEntry entry : entries) {
            try {
                array.put(entry.toJson());
            } catch (Exception ignored) {
                // skip an entry that cannot be serialized
            }
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_ENTRIES, array.toString())
                .apply();
    }

    private static String writeCache(Context context, String id, long time, String text)
            throws IOException {
        File dir = TextLoader.cacheDir(context);
        if (!dir.isDirectory() && !dir.mkdirs()) {
            throw new IOException("Could not create the cache directory.");
        }
        String name = sha1(id + "|" + time) + ".txt";
        File target = new File(dir, name);
        File temp = new File(dir, name + ".tmp");
        FileOutputStream out = new FileOutputStream(temp);
        try {
            out.write(text.getBytes(StandardCharsets.UTF_8));
            out.flush();
        } finally {
            out.close();
        }
        if (!temp.renameTo(target)) {
            //noinspection ResultOfMethodCallIgnored
            temp.delete();
            throw new IOException("Could not store the cached copy.");
        }
        return name;
    }

    private static void deleteCache(Context context, RecentEntry entry) {
        if (entry == null || entry.cacheFileName == null) {
            return;
        }
        File file = new File(TextLoader.cacheDir(context), entry.cacheFileName);
        //noinspection ResultOfMethodCallIgnored
        file.delete();
    }

    private static String sha1(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-1");
            byte[] bytes = digest.digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder builder = new StringBuilder(bytes.length * 2);
            for (byte b : bytes) {
                builder.append(Character.forDigit((b >> 4) & 0xF, 16));
                builder.append(Character.forDigit(b & 0xF, 16));
            }
            return builder.toString();
        } catch (Exception e) {
            return Integer.toHexString(value.hashCode());
        }
    }
}
