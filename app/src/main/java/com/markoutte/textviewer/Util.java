package com.markoutte.textviewer;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Environment;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;
import android.view.Menu;
import android.view.MenuItem;
import android.webkit.MimeTypeMap;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Formatting and ContentResolver helpers. */
final class Util {

    private Util() {
    }

    /** Adds or repositions an action mode item right after the first existing action. */
    static MenuItem ensureActionAfterFirst(Menu menu, int itemId, CharSequence title) {
        if (menu == null) return null;
        MenuItem existing = menu.findItem(itemId);
        int existingIndex = -1;
        for (int i = 0; i < menu.size(); i++) {
            if (menu.getItem(i).getItemId() == itemId) {
                existingIndex = i;
                break;
            }
        }
        if (existing != null && existingIndex == 1) return existing;
        int order = Menu.NONE;
        for (int i = 0; i < menu.size(); i++) {
            MenuItem item = menu.getItem(i);
            if (item.getItemId() == itemId) continue;
            order = item.getOrder();
            break;
        }
        if (existing != null) menu.removeItem(itemId);
        MenuItem item = menu.add(Menu.NONE, itemId, order, title);
        item.setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS
                | MenuItem.SHOW_AS_ACTION_WITH_TEXT);
        return item;
    }

    /** Adds or moves an action mode item to the start of the selection menu. */
    static MenuItem ensureActionFirst(Menu menu, int itemId, CharSequence title,
                                      int... ignoredItemIds) {
        if (menu == null) return null;
        MenuItem existing = menu.findItem(itemId);
        int existingIndex = -1;
        MenuItem firstOther = null;
        for (int i = 0; i < menu.size(); i++) {
            MenuItem item = menu.getItem(i);
            if (item.getItemId() == itemId) {
                existingIndex = i;
                continue;
            }
            if (isIgnoredAction(item.getItemId(), ignoredItemIds)) continue;
            if (firstOther == null) firstOther = item;
        }
        if (existing != null && existingIndex == 0) return existing;
        if (existing != null) menu.removeItem(itemId);
        int order = Menu.NONE;
        if (firstOther != null) {
            int raw = firstOther.getOrder();
            int category = raw & 0xFFFF0000;
            int low = raw & 0xFFFF;
            order = low > 0 ? (category | (low - 1)) : raw;
        }
        MenuItem item = menu.add(Menu.NONE, itemId, order, title);
        item.setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS
                | MenuItem.SHOW_AS_ACTION_WITH_TEXT);
        return item;
    }

    /**
     * Adds or moves an action mode item so it appears after the Nth other action.
     * Items in {@code ignoredItemIds} do not count toward the position.
     */
    static MenuItem ensureActionAfterNth(Menu menu, int itemId, CharSequence title,
                                        int nth, int... ignoredItemIds) {
        if (menu == null) return null;
        MenuItem existing = menu.findItem(itemId);
        int existingIndex = -1;
        int othersBeforeExisting = 0;
        int totalOthers = 0;
        MenuItem anchor = null;
        for (int i = 0; i < menu.size(); i++) {
            MenuItem item = menu.getItem(i);
            if (item.getItemId() == itemId) {
                existingIndex = i;
                othersBeforeExisting = totalOthers;
                continue;
            }
            if (isIgnoredAction(item.getItemId(), ignoredItemIds)) continue;
            totalOthers++;
            if (totalOthers == nth) anchor = item;
        }
        if (anchor == null && totalOthers > 0) {
            for (int i = menu.size() - 1; i >= 0; i--) {
                MenuItem item = menu.getItem(i);
                if (item.getItemId() == itemId
                        || isIgnoredAction(item.getItemId(), ignoredItemIds)) {
                    continue;
                }
                anchor = item;
                break;
            }
        }
        int anchorCount = Math.min(nth, totalOthers);
        if (existing != null && existingIndex >= 0
                && othersBeforeExisting == anchorCount) {
            return existing;
        }
        int order = anchor != null ? anchor.getOrder() : Menu.NONE;
        if (existing != null) menu.removeItem(itemId);
        MenuItem item = menu.add(Menu.NONE, itemId, order, title);
        item.setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS
                | MenuItem.SHOW_AS_ACTION_WITH_TEXT);
        return item;
    }

    private static boolean isIgnoredAction(int itemId, int... ignoredItemIds) {
        if (ignoredItemIds == null) return false;
        for (int ignored : ignoredItemIds) {
            if (itemId == ignored) return true;
        }
        return false;
    }

    /** Adds or moves an action mode item to the end of the selection menu. */
    static MenuItem ensureActionAtEnd(Menu menu, int itemId, CharSequence title) {
        if (menu == null) return null;
        MenuItem existing = menu.findItem(itemId);
        int existingIndex = -1;
        int maxOrder = Integer.MIN_VALUE;
        boolean hasOther = false;
        for (int i = 0; i < menu.size(); i++) {
            MenuItem item = menu.getItem(i);
            if (item.getItemId() == itemId) {
                existingIndex = i;
                continue;
            }
            hasOther = true;
            maxOrder = Math.max(maxOrder, item.getOrder());
        }
        if (existing != null && existingIndex == menu.size() - 1) return existing;
        if (existing != null) menu.removeItem(itemId);
        int order = Menu.NONE;
        if (hasOther) {
            order = maxOrder == Integer.MAX_VALUE ? maxOrder : maxOrder + 1;
        }
        MenuItem item = menu.add(Menu.NONE, itemId, order, title);
        item.setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS
                | MenuItem.SHOW_AS_ACTION_WITH_TEXT);
        return item;
    }

    static String queryDisplayName(Context context, Uri uri) {
        if (uri == null) {
            return null;
        }
        if ("file".equals(uri.getScheme())) {
            String path = uri.getPath();
            if (path != null && !path.isEmpty()) {
                return new File(path).getName();
            }
        }
        Cursor cursor = null;
        try {
            cursor = context.getContentResolver().query(
                    uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null);
            if (cursor != null && cursor.moveToFirst() && !cursor.isNull(0)) {
                String name = cursor.getString(0);
                if (name != null && !name.trim().isEmpty()) {
                    return name;
                }
            }
        } catch (Exception ignored) {
            // Some providers do not implement queries; fall through to the path.
        } finally {
            if (cursor != null) {
                cursor.close();
            }
        }
        String last = uri.getLastPathSegment();
        if (last != null && !last.trim().isEmpty()) {
            return Uri.decode(last);
        }
        return context.getString(R.string.default_file_name);
    }

    static String guessMimeType(Context context, Uri uri, String name) {
        String type = null;
        try {
            type = context.getContentResolver().getType(uri);
        } catch (Exception ignored) {
            // fall through
        }
        if (type == null || type.isEmpty() || "*/*".equals(type)
                || "application/octet-stream".equals(type)) {
            String extension = null;
            if (name != null) {
                int dot = name.lastIndexOf('.');
                if (dot >= 0 && dot < name.length() - 1) {
                    extension = name.substring(dot + 1).toLowerCase(Locale.US);
                }
            }
            if (extension == null && uri != null && uri.getLastPathSegment() != null) {
                extension = MimeTypeMap.getFileExtensionFromUrl(uri.getLastPathSegment());
            }
            if (extension != null && !extension.isEmpty()) {
                if ("cbz".equals(extension)) {
                    type = "application/vnd.comicbook+zip";
                } else {
                    String guessed = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension);
                    if (guessed != null) {
                        type = guessed;
                    }
                }
            }
        }
        if (type == null || type.isEmpty()) {
            type = "text/plain";
        }
        return type;
    }

    /**
     * Best-effort mapping of an opened document URI to a real filesystem path.
     * Used only as a convenience when the user grants direct storage access; a
     * null result falls back to asking for the folder manually.
     */
    static File documentFile(Context context, Uri uri) {
        if (uri == null) return null;
        String path = uri.getPath();
        if (path != null) {
            File fromPath = fileFromUriPath(Uri.decode(path));
            if (fromPath != null && fromPath.isFile() && isAllowedStorageFile(fromPath)) {
                return fromPath;
            }
        }
        String docId = null;
        try {
            docId = DocumentsContract.getDocumentId(uri);
        } catch (Exception ignored) {
            // Not every provider is a DocumentsProvider or exposes a document id.
        }
        if (docId == null) {
            try (Cursor cursor = context.getContentResolver().query(uri,
                    new String[]{DocumentsContract.Document.COLUMN_DOCUMENT_ID},
                    null, null, null)) {
                if (cursor != null && cursor.moveToFirst() && !cursor.isNull(0)) {
                    docId = cursor.getString(0);
                }
            } catch (Exception ignored) {
                // Fall through to inspecting the URI path.
            }
        }
        File fromId = pathFromDocumentId(docId);
        if (fromId != null && fromId.isFile() && isAllowedStorageFile(fromId)) {
            return fromId;
        }
        return null;
    }

    /** Best-effort local filesystem path derived from a document URI, even if unreadable. */
    static File documentPathHint(Uri uri) {
        if (uri == null) return null;
        try {
            String path = uri.getPath();
            if (path != null) {
                File fromPath = fileFromUriPath(Uri.decode(path));
                if (fromPath != null) return fromPath;
            }
        } catch (Exception ignored) {
            // Fall through to document id parsing.
        }
        try {
            String docId = DocumentsContract.getDocumentId(uri);
            File fromId = pathFromDocumentId(docId);
            if (fromId != null) return fromId;
        } catch (Exception ignored) {
            // Not a DocumentsProvider URI.
        }
        try {
            String decoded = Uri.decode(uri.toString());
            int document = decoded.indexOf("/document/");
            if (document >= 0) {
                String docId = decoded.substring(document + "/document/".length());
                int query = docId.indexOf('?');
                if (query >= 0) docId = docId.substring(0, query);
                int slash = docId.indexOf('/');
                if (slash >= 0 && docId.substring(0, slash).contains(":")) {
                    // Some providers put the tree id before the actual document id.
                    String candidate = docId.substring(slash + 1);
                    File fromId = pathFromDocumentId(candidate);
                    if (fromId != null) return fromId;
                }
                File fromId = pathFromDocumentId(docId);
                if (fromId != null) return fromId;
            }
        } catch (Exception ignored) {
            // No usable path hint.
        }
        return null;
    }

    static boolean isAllowedStorageFile(File file) {
        if (file == null) return false;
        String canonical = canonicalPath(file);
        if (canonical == null) return false;
        for (File root : storageRoots()) {
            String rootPath = canonicalPath(root);
            if (rootPath != null && (canonical.equals(rootPath)
                    || canonical.startsWith(rootPath + File.separator))) {
                return true;
            }
        }
        return false;
    }

    private static File fileFromUriPath(String decoded) {
        if (decoded == null) return null;
        int deviceStorage = decoded.indexOf("/device_storage/");
        if (deviceStorage < 0) {
            deviceStorage = decoded.indexOf("/external_storage/");
            if (deviceStorage >= 0) {
                return fromSamsungStoragePath(
                        decoded.substring(deviceStorage + "/external_storage/".length()));
            }
        } else {
            return fromSamsungStoragePath(
                    decoded.substring(deviceStorage + "/device_storage/".length()));
        }
        int storage = decoded.indexOf("/storage/");
        if (storage >= 0) {
            String candidate = decoded.substring(storage);
            int document = candidate.indexOf("/document/");
            if (document > 0) {
                candidate = candidate.substring(0, document);
            }
            return new File(candidate);
        }
        int sdcard = decoded.indexOf("/sdcard/");
        if (sdcard >= 0) {
            return new File("/storage/emulated/0/" + decoded.substring(sdcard + 8));
        }
        return null;
    }

    private static File fromSamsungStoragePath(String relative) {
        String value = relative;
        if (value.startsWith("/")) value = value.substring(1);
        if (value.startsWith("storage/")) return new File("/" + value);
        if (value.startsWith("emulated/")) return new File("/storage/" + value);
        if (value.equals("0")) value = "";
        else if (value.startsWith("0/")) value = value.substring(2);
        int slash = value.indexOf('/');
        if (slash > 0) {
            String volume = value.substring(0, slash);
            if (volume.matches("[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}")) {
                return new File("/storage/" + value);
            }
        }
        return new File(Environment.getExternalStorageDirectory(), value);
    }

    /**
     * Finds a shared-storage document by its display name and size when a
     * vendor provider (for example Samsung My Files) uses a URI that does not
     * expose a real filesystem path. Runs on a loader thread.
     */
    static File searchExternalStorageForDocument(String displayName,
                                                 byte[] expectedContent) {
        if (displayName == null || displayName.isEmpty() || expectedContent == null) {
            return null;
        }
        List<File> roots = storageRoots();
        if (roots.isEmpty()) return null;
        ArrayDeque<File> queue = new ArrayDeque<>();
        Set<String> visited = new HashSet<>();
        for (File root : roots) {
            String canonical = canonicalPath(root);
            if (canonical != null && visited.add(canonical)) queue.add(root);
        }
        int visitedDirs = 0;
        long deadline = System.currentTimeMillis() + 4000L;
        while (!queue.isEmpty() && visitedDirs < 20000
                && System.currentTimeMillis() < deadline) {
            File dir = queue.removeFirst();
            visitedDirs++;
            File[] children = dir.listFiles();
            if (children == null) continue;
            for (File child : children) {
                String name = child.getName();
                if (child.isDirectory()) {
                    if (shouldSkipSearchDirectory(name)) continue;
                    if (visitedDirs < 20000) {
                        String canonical = canonicalPath(child);
                        if (canonical != null && visited.add(canonical)) {
                            queue.addLast(child);
                        }
                    }
                } else if (child.isFile() && (displayName.equals(name)
                        || displayName.equalsIgnoreCase(name))
                        && fileContentEquals(child, expectedContent)) {
                    return child;
                }
            }
        }
        return null;
    }

    static byte[] readAll(InputStream input, int limit) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int read;
        while ((read = input.read(buffer)) != -1) {
            if (out.size() + read > limit) {
                throw new IOException("File exceeds the size limit");
            }
            out.write(buffer, 0, read);
        }
        return out.toByteArray();
    }

    static boolean contentEquals(InputStream input, byte[] expected) throws IOException {
        if (input == null || expected == null) return false;
        byte[] buffer = new byte[8192];
        int offset = 0;
        int read;
        while ((read = input.read(buffer)) != -1) {
            if (read > expected.length - offset) return false;
            for (int i = 0; i < read; i++) {
                if (buffer[i] != expected[offset + i]) return false;
            }
            offset += read;
        }
        return offset == expected.length;
    }

    static boolean fileContentEquals(File file, byte[] expected) {
        if (file == null || expected == null || file.length() != expected.length) return false;
        try (InputStream input = new FileInputStream(file)) {
            return contentEquals(input, expected);
        } catch (IOException e) {
            return false;
        }
    }

    private static List<File> storageRoots() {
        List<File> roots = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        addRoot(roots, seen, Environment.getExternalStorageDirectory());
        File storage = new File("/storage");
        File[] volumes = storage.listFiles();
        if (volumes != null) {
            for (File volume : volumes) {
                String name = volume.getName();
                if (volume.isDirectory() && volume.canRead()
                        && (name.matches("[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}")
                        || name.matches("\\d+"))) {
                    addRoot(roots, seen, volume);
                }
            }
        }
        File emulated = new File("/storage/emulated");
        File[] users = emulated.listFiles();
        if (users != null) {
            for (File user : users) {
                if (user.isDirectory() && user.canRead() && user.getName().matches("\\d+")) {
                    addRoot(roots, seen, user);
                }
            }
        }
        return roots;
    }

    private static void addRoot(List<File> roots, Set<String> seen, File root) {
        if (root == null || !root.isDirectory() || !root.canRead()) return;
        String canonical = canonicalPath(root);
        String key = canonical != null ? canonical : root.getAbsolutePath();
        if (seen.add(key)) roots.add(root);
    }

    private static String canonicalPath(File file) {
        try {
            return file.getCanonicalPath();
        } catch (IOException e) {
            return null;
        }
    }

    private static boolean shouldSkipSearchDirectory(String name) {
        return name.equals("Android") || name.equals(".thumbnails")
                || name.equals(".trash") || name.equals(".cache")
                || name.equals(".android_secure") || name.equals(".git")
                || name.equals("LOST.DIR") || name.equals("$RECYCLE.BIN")
                || name.equals("node_modules");
    }

    static File pathFromDocumentId(String id) {
        if (id == null || id.isEmpty()) {
            return null;
        }
        String value = id;
        if (value.startsWith("raw:")) {
            value = value.substring(4);
        }
        if (value.startsWith("/")) {
            File absolute = new File(value);
            return isAllowedStorageFile(absolute) ? absolute : null;
        }
        int colon = value.indexOf(':');
        if (colon <= 0 || colon == value.length() - 1) {
            return null;
        }
        String volume = value.substring(0, colon);
        String relative = value.substring(colon + 1);
        File base;
        if ("primary".equalsIgnoreCase(volume)) {
            base = Environment.getExternalStorageDirectory();
        } else if ("home".equalsIgnoreCase(volume)) {
            base = new File(Environment.getExternalStorageDirectory(), "Documents");
        } else if (volume.matches("[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}")) {
            base = new File("/storage", volume);
        } else {
            return null;
        }
        if (relative.startsWith("/")) {
            relative = relative.substring(1);
        }
        try {
            File file = new File(base, relative);
            String root = base.getCanonicalPath();
            String path = file.getCanonicalPath();
            if (!path.equals(root) && !path.startsWith(root + File.separator)) {
                return null;
            }
            return isAllowedStorageFile(file) ? file : null;
        } catch (IOException e) {
            return null;
        }
    }

    static String formatBytes(long bytes) {
        if (bytes < 0) {
            return "";
        }
        if (bytes < 1024) {
            return bytes + " B";
        }
        double kb = bytes / 1024.0;
        if (kb < 1024.0) {
            return String.format(Locale.US, "%.1f KB", kb);
        }
        return String.format(Locale.US, "%.1f MB", kb / 1024.0);
    }
}
