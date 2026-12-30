package com.markoutte.textviewer;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Stores the most recently opened files for the launcher screen. */
final class RecentFiles {

    private static final String PREFS = "recent_files";
    private static final String KEY_ITEMS = "items";
    private static final int MAX_ITEMS = 20;
    private static final ExecutorService HASH_EXECUTOR = Executors.newSingleThreadExecutor(
            runnable -> {
                Thread thread = new Thread(runnable, "recent-hashes");
                thread.setDaemon(true);
                return thread;
            });

    static final class Entry {
        String uri;
        String localPath;
        String cachePath;
        String name;
        String folder;
        String mime;
        String contentHash;
        long rssEntryId;
        long openedAt;
        boolean pinned;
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
                entry.cachePath = emptyToNull(item.optString("cachePath", ""));
                entry.name = item.optString("name", "");
                entry.folder = item.optString("folder", "");
                entry.mime = item.optString("mime", "");
                entry.contentHash = emptyToNull(item.optString("hash", ""));
                entry.rssEntryId = item.optLong("rssEntryId", 0L);
                entry.openedAt = item.optLong("openedAt", 0L);
                entry.pinned = item.optBoolean("pinned", false);
                if (entry.rssEntryId <= 0 && entry.uri == null
                        && entry.localPath == null && entry.cachePath == null) continue;
                File entryLocalFile = entry.localPath == null
                        ? null : new File(entry.localPath);
                File entryCacheFile = entry.cachePath == null
                        ? null : new File(entry.cachePath);
                if (NewDocument.isTemporaryFile(context, entryLocalFile)
                        || NewDocument.isTemporaryFile(context, entryCacheFile)) {
                    entry.folder = context.getString(R.string.recent_temp_internal);
                } else if (entry.folder == null || entry.folder.isEmpty()
                        || isAppPrivatePath(context, entry.folder)) {
                    Uri parsedUri = entry.uri == null ? null : Uri.parse(entry.uri);
                    entry.folder = resolveFolder(context, parsedUri, entryLocalFile);
                    if (entry.folder.isEmpty() && (entry.cachePath != null
                            || isAppPrivatePath(context, entry.localPath))) {
                        entry.folder = context.getString(R.string.recent_copy_no_path);
                    }
                }
                result.add(entry);
            }
            Collections.sort(result, (left, right) -> {
                int pinned = Boolean.compare(right.pinned, left.pinned);
                if (pinned != 0) return pinned;
                return Long.compare(right.openedAt, left.openedAt);
            });
        } catch (Exception ignored) {
            // Return whatever could be parsed.
        }
        return result;
    }

    static String sha256Hex(byte[] bytes) {
        if (bytes == null) return null;
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(bytes);
            StringBuilder out = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                out.append(String.format(java.util.Locale.US, "%02x", b & 0xff));
            }
            return out.toString();
        } catch (Exception ignored) {
            return null;
        }
    }

    private static String sha256Hex(InputStream input) {
        if (input == null) return null;
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[32 * 1024];
            int read;
            while ((read = input.read(buffer)) != -1) {
                if (read > 0) digest.update(buffer, 0, read);
            }
            byte[] hash = digest.digest();
            StringBuilder out = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                out.append(String.format(java.util.Locale.US, "%02x", b & 0xff));
            }
            return out.toString();
        } catch (Exception ignored) {
            return null;
        }
    }

    private static String sha256Hex(File file) {
        if (file == null || !file.isFile()) return null;
        try (InputStream input = new FileInputStream(file)) {
            return sha256Hex(input);
        } catch (Exception ignored) {
            return null;
        }
    }

    static String computeHash(Context context, Uri uri, File localFile,
                              File cacheFile, byte[] knownBytes) {
        if (knownBytes != null) return sha256Hex(knownBytes);
        String hash = sha256Hex(localFile);
        if (hash != null) return hash;
        hash = sha256Hex(cacheFile);
        if (hash != null) return hash;
        if (context != null && uri != null) {
            try (InputStream input = context.getContentResolver().openInputStream(uri)) {
                hash = sha256Hex(input);
                if (hash != null) return hash;
            } catch (Exception ignored) {
                // The URI may no longer be readable.
            }
        }
        return null;
    }

    private static String hashForEntry(Context context, Entry entry) {
        if (entry == null) return null;
        if (entry.contentHash != null && !entry.contentHash.isEmpty()) {
            return entry.contentHash;
        }
        File localFile = entry.localPath == null ? null : new File(entry.localPath);
        File cacheFile = entry.cachePath == null ? null : new File(entry.cachePath);
        Uri uri = entry.uri == null ? null : Uri.parse(entry.uri);
        entry.contentHash = computeHash(context, uri, localFile, cacheFile, null);
        return entry.contentHash;
    }

    static void ensureHashesAsync(Context context) {
        if (context == null) return;
        final Context app = context.getApplicationContext();
        HASH_EXECUTOR.execute(() -> {
            List<Entry> snapshot;
            synchronized (RecentFiles.class) {
                snapshot = load(app);
            }
            java.util.Map<String, String> computed = new java.util.HashMap<>();
            for (Entry entry : snapshot) {
                if (entry == null || (entry.contentHash != null
                        && !entry.contentHash.isEmpty())) continue;
                String key = keyFor(entry);
                if (key == null) continue;
                String hash = hashForEntry(app, entry);
                if (hash != null && !hash.isEmpty()) computed.put(key, hash);
            }
            if (computed.isEmpty()) return;
            synchronized (RecentFiles.class) {
                List<Entry> entries = load(app);
                boolean changed = false;
                for (Entry entry : entries) {
                    if (entry == null || (entry.contentHash != null
                            && !entry.contentHash.isEmpty())) continue;
                    String key = keyFor(entry);
                    String hash = key == null ? null : computed.get(key);
                    if (hash != null) {
                        entry.contentHash = hash;
                        changed = true;
                    }
                }
                if (dedupeByHash(entries)) changed = true;
                if (changed) save(app, entries);
            }
        });
    }

    private static boolean dedupeByHash(List<Entry> entries) {
        if (entries == null || entries.size() < 2) return false;
        Set<String> seen = new HashSet<>();
        boolean changed = false;
        for (int i = 0; i < entries.size(); ) {
            Entry entry = entries.get(i);
            if (entry == null) {
                entries.remove(i);
                changed = true;
                continue;
            }
            String hash = entry.contentHash;
            if (hash == null || hash.isEmpty()) {
                i++;
                continue;
            }
            if (seen.add(hash)) {
                i++;
                continue;
            }
            entries.remove(i);
            changed = true;
        }
        return changed;
    }

    static synchronized void record(Context context, Uri uri, File localFile, String name) {
        record(context, uri, localFile, null, name, null);
    }

    static synchronized void record(Context context, Uri uri, File localFile,
                                    File cacheFile, String name) {
        record(context, uri, localFile, cacheFile, name, null);
    }

    static synchronized void record(Context context, Uri uri, File localFile,
                                    File cacheFile, String name, String sourceFolder) {
        record(context, uri, localFile, cacheFile, name, sourceFolder, null);
    }

    static synchronized void record(Context context, Uri uri, File localFile,
                                    File cacheFile, String name, String sourceFolder,
                                    String knownHash) {
        String uriText = uri == null ? null : uri.toString();
        String localPath = null;
        if (localFile != null) {
            try {
                localPath = localFile.getCanonicalPath();
            } catch (Exception ignored) {
                localPath = localFile.getAbsolutePath();
            }
        }
        String cachePath = null;
        if (cacheFile != null && cacheFile.isFile()) {
            try {
                cachePath = cacheFile.getCanonicalPath();
            } catch (Exception ignored) {
                cachePath = cacheFile.getAbsolutePath();
            }
        }
        if (uriText == null && localPath == null && cachePath == null) return;
        String contentHash = knownHash;
        if (contentHash == null || contentHash.isEmpty()) {
            contentHash = computeHash(context, uri, localFile, cacheFile, null);
        }
        List<Entry> entries = load(context);
        for (Entry existing : entries) {
            if (existing != null && existing.contentHash == null) {
                hashForEntry(context, existing);
            }
        }
        String key = uriText != null ? "uri:" + uriText
                : localPath != null ? "file:" + localPath
                : "cache:" + cachePath;
        boolean wasPinned = false;
        for (int i = entries.size() - 1; i >= 0; i--) {
            Entry existing = entries.get(i);
            if (existing == null) {
                entries.remove(i);
                continue;
            }
            String existingKey = keyFor(existing);
            boolean sameFile = key.equals(existingKey)
                    || (contentHash != null && !contentHash.isEmpty()
                    && contentHash.equals(existing.contentHash));
            if (sameFile) {
                if (existing.pinned) wasPinned = true;
                entries.remove(i);
            }
        }
        Entry entry = new Entry();
        entry.uri = uriText;
        entry.localPath = localPath;
        entry.cachePath = cachePath;
        entry.name = name == null || name.trim().isEmpty()
                ? (uri == null ? "?" : Util.queryDisplayName(context, uri)) : name;
        if (entry.name == null || entry.name.trim().isEmpty()) entry.name = "?";
        if (sourceFolder != null && !sourceFolder.trim().isEmpty()) {
            entry.folder = sourceFolder.trim();
        } else {
            entry.folder = resolveFolder(context, uri, localFile);
        }
        if (entry.folder == null) entry.folder = "";
        File recordedLocal = localPath == null ? null : new File(localPath);
        File recordedCache = cachePath == null ? null : new File(cachePath);
        if (NewDocument.isTemporaryFile(context, recordedLocal)
                || NewDocument.isTemporaryFile(context, recordedCache)) {
            entry.folder = context.getString(R.string.recent_temp_internal);
        } else if (entry.folder.isEmpty() && (cachePath != null
                || isAppPrivatePath(context, localPath))) {
            entry.folder = context.getString(R.string.recent_copy_no_path);
        }
        entry.mime = uri == null ? "" : Util.guessMimeType(context, uri, entry.name);
        entry.contentHash = contentHash;
        entry.openedAt = System.currentTimeMillis();
        entry.pinned = wasPinned;
        AppLog.log("RECENT", "record name=" + entry.name
                + " uri=" + entry.uri + " local=" + entry.localPath
                + " cache=" + entry.cachePath + " folder=" + entry.folder
                + " mime=" + entry.mime
                + " uriPermission=" + persistedPermissionState(context, uriText)
                + " hash=" + entry.contentHash);
        entries.add(0, entry);
        Collections.sort(entries, (left, right) -> {
            int pinned = Boolean.compare(right.pinned, left.pinned);
            if (pinned != 0) return pinned;
            return Long.compare(right.openedAt, left.openedAt);
        });
        dedupeByHash(entries);
        trimToLimit(entries);
        save(context, entries);
    }

    static synchronized void recordRssEntry(Context context, long entryId,
                                            String name, String sourceFolder,
                                            String knownHash) {
        if (context == null || entryId <= 0) return;
        List<Entry> entries = load(context);
        String key = "rss:" + entryId;
        boolean wasPinned = false;
        for (int i = entries.size() - 1; i >= 0; i--) {
            Entry existing = entries.get(i);
            if (existing == null) {
                entries.remove(i);
                continue;
            }
            if (key.equals(keyFor(existing))) {
                if (existing.pinned) wasPinned = true;
                entries.remove(i);
            }
        }
        Entry entry = new Entry();
        entry.rssEntryId = entryId;
        entry.name = name == null || name.trim().isEmpty()
                ? context.getString(R.string.rss_entry_title) : name.trim();
        entry.folder = sourceFolder == null ? "" : sourceFolder.trim();
        entry.mime = "text/html";
        entry.contentHash = knownHash == null || knownHash.trim().isEmpty()
                ? "rss:" + entryId : knownHash.trim();
        entry.openedAt = System.currentTimeMillis();
        entry.pinned = wasPinned;
        entries.add(0, entry);
        Collections.sort(entries, (left, right) -> {
            int pinned = Boolean.compare(right.pinned, left.pinned);
            if (pinned != 0) return pinned;
            return Long.compare(right.openedAt, left.openedAt);
        });
        dedupeByHash(entries);
        trimToLimit(entries);
        AppLog.log("RECENT", "record rss entry=" + entryId + " name=" + entry.name
                + " folder=" + entry.folder);
        save(context, entries);
    }

    static synchronized void updateUriLocation(Context context, Uri uri, File localFile) {
        if (uri == null || localFile == null) return;
        String uriText = uri.toString();
        String localPath;
        try {
            localPath = localFile.getCanonicalPath();
        } catch (Exception ignored) {
            localPath = localFile.getAbsolutePath();
        }
        File parent = localFile.getParentFile();
        String sourceFolder = parent == null ? null : parent.getAbsolutePath();
        List<Entry> entries = load(context);
        boolean changed = false;
        for (Entry entry : entries) {
            if (entry == null || !uriText.equals(entry.uri)) continue;
            if (localPath != null && !localPath.equals(entry.localPath)) {
                entry.localPath = localPath;
                changed = true;
            }
            if (sourceFolder != null && sourceFolder.equals(entry.folder) == false) {
                entry.folder = sourceFolder;
                changed = true;
            }
        }
        if (changed) save(context, entries);
    }

    static synchronized void updateLocalCopy(Context context, File copyFile,
                                                File originalFile, String sourceFolder) {
        if (copyFile == null || originalFile == null) return;
        String copyPath;
        String originalPath;
        try {
            copyPath = copyFile.getCanonicalPath();
            originalPath = originalFile.getCanonicalPath();
        } catch (Exception ignored) {
            copyPath = copyFile.getAbsolutePath();
            originalPath = originalFile.getAbsolutePath();
        }
        List<Entry> entries = load(context);
        boolean changed = false;
        for (Entry entry : entries) {
            if (entry == null) continue;
            if (copyPath.equals(entry.localPath)) {
                entry.localPath = originalPath;
                changed = true;
            }
            if (copyPath.equals(entry.cachePath)) {
                if (sourceFolder != null && !sourceFolder.trim().isEmpty()) {
                    entry.folder = sourceFolder.trim();
                    changed = true;
                }
            }
        }
        if (changed) save(context, entries);
    }

    private static String keyFor(Entry entry) {
        if (entry == null) return null;
        if (entry.rssEntryId > 0) return "rss:" + entry.rssEntryId;
        if (entry.uri != null) return "uri:" + entry.uri;
        if (entry.localPath != null) return "file:" + entry.localPath;
        if (entry.cachePath != null) return "cache:" + entry.cachePath;
        return null;
    }

    static synchronized void setPinned(Context context, Entry target, boolean pinned) {
        if (context == null || target == null) return;
        String targetKey = keyFor(target);
        if (targetKey == null) return;
        List<Entry> entries = load(context);
        boolean changed = false;
        for (Entry entry : entries) {
            if (entry == null || !targetKey.equals(keyFor(entry))) continue;
            if (entry.pinned != pinned) {
                entry.pinned = pinned;
                changed = true;
            }
            break;
        }
        if (!changed) return;
        Collections.sort(entries, (left, right) -> {
            int pin = Boolean.compare(right.pinned, left.pinned);
            if (pin != 0) return pin;
            return Long.compare(right.openedAt, left.openedAt);
        });
        save(context, entries);
    }

    static synchronized void removeByLocalPath(Context context, File file) {
        if (context == null || file == null) return;
        String path;
        try {
            path = file.getCanonicalPath();
        } catch (Exception ignored) {
            path = file.getAbsolutePath();
        }
        List<Entry> entries = load(context);
        boolean changed = false;
        for (int i = entries.size() - 1; i >= 0; i--) {
            Entry entry = entries.get(i);
            if (entry == null) continue;
            String local = entry.localPath;
            String cache = entry.cachePath;
            try {
                if (local != null) local = new File(local).getCanonicalPath();
                if (cache != null) cache = new File(cache).getCanonicalPath();
            } catch (Exception ignored) {
                // Compare raw paths as a fallback.
            }
            if (path.equals(local) || path.equals(cache)) {
                entries.remove(i);
                changed = true;
            }
        }
        if (changed) {
            AppLog.log("RECENT", "removed temp entry path=" + path);
            save(context, entries);
        }
    }

    static synchronized void remove(Context context, Entry target) {
        if (context == null || target == null) return;
        String targetKey = keyFor(target);
        if (targetKey == null) return;
        List<Entry> entries = load(context);
        boolean changed = false;
        for (int i = entries.size() - 1; i >= 0; i--) {
            Entry entry = entries.get(i);
            if (entry != null && targetKey.equals(keyFor(entry))) {
                entries.remove(i);
                changed = true;
            }
        }
        if (changed) save(context, entries);
    }

    private static void trimToLimit(List<Entry> entries) {
        for (int i = entries.size() - 1; i >= 0 && entries.size() > MAX_ITEMS; i--) {
            if (!entries.get(i).pinned) entries.remove(i);
        }
        while (entries.size() > MAX_ITEMS) entries.remove(entries.size() - 1);
    }

    private static String persistedPermissionState(Context context, String rawUri) {
        if (context == null || rawUri == null || rawUri.isEmpty()) return "noUri";
        try {
            Uri target = Uri.parse(rawUri);
            for (android.content.UriPermission permission
                    : context.getContentResolver().getPersistedUriPermissions()) {
                if (target.equals(permission.getUri())) {
                    return "persisted(read=" + permission.isReadPermission()
                            + ",write=" + permission.isWritePermission() + ")";
                }
            }
            return "notPersisted";
        } catch (Exception e) {
            return "error=" + e;
        }
    }

    private static void save(Context context, List<Entry> entries) {
        try {
            JSONArray array = new JSONArray();
            for (Entry entry : entries) {
                JSONObject item = new JSONObject();
                item.put("uri", entry.uri == null ? "" : entry.uri);
                item.put("localPath", entry.localPath == null ? "" : entry.localPath);
                item.put("cachePath", entry.cachePath == null ? "" : entry.cachePath);
                item.put("name", entry.name == null ? "" : entry.name);
                item.put("folder", entry.folder == null ? "" : entry.folder);
                item.put("mime", entry.mime == null ? "" : entry.mime);
                item.put("hash", entry.contentHash == null ? "" : entry.contentHash);
                item.put("rssEntryId", entry.rssEntryId);
                item.put("openedAt", entry.openedAt);
                item.put("pinned", entry.pinned);
                array.put(item);
            }
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .edit().putString(KEY_ITEMS, array.toString()).apply();
        } catch (Exception e) {
            AppLog.log("RECENT", "save failed error=" + e);
        }
    }

    private static boolean isAppPrivatePath(Context context, String path) {
        if (path == null || path.isEmpty()) return false;
        try {
            File candidate = new File(path);
            String canonical = candidate.getCanonicalPath();
            for (File root : new File[]{context.getFilesDir(), context.getCacheDir()}) {
                if (root == null) continue;
                String rootPath = root.getCanonicalPath();
                if (canonical.equals(rootPath)
                        || canonical.startsWith(rootPath + File.separator)) {
                    return true;
                }
            }
        } catch (Exception ignored) {
            // Not an app-private path.
        }
        return false;
    }

    private static String resolveFolder(Context context, Uri uri, File localFile) {
        File file = localFile;
        if (file != null && isAppPrivatePath(context, file.getAbsolutePath())) {
            file = null;
        }
        if (file == null && uri != null) {
            try {
                file = Util.documentFile(context, uri);
            } catch (Exception ignored) {
                file = null;
            }
        }
        if (file == null && uri != null) {
            try {
                file = Util.documentPathHint(uri);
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
