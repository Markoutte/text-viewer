package com.markoutte.textviewer;

import android.content.ContentResolver;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.util.Base64;
import android.util.Log;
import android.webkit.JavascriptInterface;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Resolves image paths only inside the folder explicitly selected for this document.
 *
 * <p>Two folder sources are supported: a Storage Access Framework tree URI and a
 * direct filesystem directory granted through storage access. The latter is a
 * fallback for devices whose document picker cannot return a usable tree grant
 * (notably some Samsung builds).</p>
 */
public final class RelatedImages {
    private static final String TAG = "RelatedImages";
    private static final int MAX_BYTES = 6 * 1024 * 1024;

    public interface Callback {
        void onImage(String requestId, String dataUrl);
    }

    private final ContentResolver resolver;
    private final Uri tree;
    private volatile File rootDir;
    private final Callback callback;
    private static final int MAX_PENDING_REQUESTS = 64;
    private final Object executorLock = new Object();
    private final AtomicInteger pendingRequests = new AtomicInteger();
    private ExecutorService executor;
    private volatile boolean enabled = true;

    RelatedImages(ContentResolver resolver, Uri tree) {
        this.resolver = resolver;
        this.tree = tree;
        this.rootDir = null;
        this.callback = null;
    }

    RelatedImages(File rootDir) {
        this(rootDir, null);
    }

    RelatedImages(File rootDir, Callback callback) {
        this.resolver = null;
        this.tree = null;
        this.rootDir = rootDir;
        this.callback = callback;
    }

    void setRootDir(File rootDir) {
        this.rootDir = rootDir;
    }

    void disable() {
        enabled = false;
        synchronized (executorLock) {
            if (executor != null) {
                executor.shutdownNow();
                executor = null;
            }
        }
    }

    @JavascriptInterface
    public String image(String path) {
        return loadImage(path);
    }

    @JavascriptInterface
    public void log(String message) {
        AppLog.log("IMAGES/JS", message);
    }

    @JavascriptInterface
    public void loadAsync(final String path, final String requestId) {
        AppLog.log("IMAGES", "loadAsync path=" + path + " id=" + requestId
                + " enabled=" + enabled + " root=" + rootDir
                + " tree=" + tree + " callback=" + (callback != null));
        if (!enabled || callback == null) return;
        if (requestId == null || !requestId.matches("img[0-9]{1,12}")) return;
        if (pendingRequests.incrementAndGet() > MAX_PENDING_REQUESTS) {
            pendingRequests.decrementAndGet();
            return;
        }
        ExecutorService pool;
        synchronized (executorLock) {
            if (!enabled) {
                pendingRequests.decrementAndGet();
                return;
            }
            if (executor == null) {
                executor = Executors.newFixedThreadPool(3);
            }
            pool = executor;
        }
        try {
            pool.execute(() -> {
                try {
                    if (!enabled) return;
                    String data = loadImage(path);
                    if (enabled) callback.onImage(requestId, data);
                } finally {
                    pendingRequests.decrementAndGet();
                }
            });
        } catch (RuntimeException rejected) {
            pendingRequests.decrementAndGet();
            // The document was closed while an image request was being queued.
        }
    }

    private String loadImage(String path) {
        if (!enabled) {
            AppLog.log("IMAGES", "loadImage disabled path=" + path);
            return "";
        }
        try {
            String[] parts = RelativeImagePath.parse(path);
            if (parts == null) {
                AppLog.log("IMAGES", "loadImage badPath path=" + path
                        + " root=" + rootDir + " tree=" + tree);
                return "";
            }
            AppLog.log("IMAGES", "loadImage start path=" + path
                    + " root=" + rootDir
                    + " rootExists=" + (rootDir != null && rootDir.exists())
                    + " rootIsDir=" + (rootDir != null && rootDir.isDirectory())
                    + " rootCanRead=" + (rootDir != null && rootDir.canRead())
                    + " tree=" + tree);
            byte[] data = tree != null ? readFromTree(parts) : readFromDirectory(parts);
            if (data == null || !enabled) {
                AppLog.log("IMAGES", "loadImage failed path=" + path
                        + " root=" + rootDir + " tree=" + tree
                        + " dataNull=" + (data == null));
                return "";
            }
            String mime = DocumentKind.sniffImageMime(data);
            String lower = path.toLowerCase(Locale.US);
            if (mime == null && lower.endsWith(".svg")) {
                mime = "image/svg+xml";
            }
            if (mime == null && lower.endsWith(".ico")) {
                mime = "image/x-icon";
            }
            String result = enabled && mime != null
                    ? "data:" + mime + ";base64," + Base64.encodeToString(data, Base64.NO_WRAP)
                    : "";
            AppLog.log("IMAGES", "loadImage ok path=" + path
                    + " bytes=" + data.length + " mime=" + mime
                    + " resultLength=" + result.length()
                    + " root=" + rootDir);
            return result;
        } catch (IOException | SecurityException | IllegalArgumentException e) {
            Log.w(TAG, "Cannot load related image", e);
            AppLog.log("IMAGES", "loadImage error path=" + path + " root=" + rootDir
                    + " error=" + e);
            return "";
        }
    }

    private byte[] readFromTree(String[] parts) throws IOException {
        String id = DocumentsContract.getTreeDocumentId(tree);
        for (int i = 0; i < parts.length; i++) {
            String name = parts[i];
            boolean last = i == parts.length - 1;
            String[] child = findChild(id, name);
            if (child == null || (!last && !DocumentsContract.Document.MIME_TYPE_DIR.equals(child[1]))
                    || (last && DocumentsContract.Document.MIME_TYPE_DIR.equals(child[1]))) {
                return null;
            }
            id = child[0];
        }
        if (!enabled) {
            return null;
        }
        Uri resource = DocumentsContract.buildDocumentUriUsingTree(tree, id);
        try (InputStream in = resolver.openInputStream(resource)) {
            return readLimited(in);
        }
    }

    private byte[] readFromDirectory(String[] parts) throws IOException {
        File file = resolveDirectoryFile(rootDir, parts);
        if (file == null && rootDir != null) {
            File parent = rootDir.getParentFile();
            for (int depth = 0; depth < 3 && parent != null && file == null; depth++) {
                file = resolveDirectoryFile(parent, parts);
                if (file != null) {
                    AppLog.log("IMAGES", "readFromDirectory resolved via ancestor="
                            + parent + " path=" + joinParts(parts));
                }
                parent = parent.getParentFile();
            }
        }
        if (file == null && rootDir != null && parts != null && parts.length > 0) {
            String baseName = parts[parts.length - 1];
            file = findInDirectoryTree(rootDir, baseName, 0, new int[]{0});
            if (file != null) {
                AppLog.log("IMAGES", "readFromDirectory resolved by recursive search="
                        + file + " root=" + rootDir + " path=" + joinParts(parts));
            }
        }
        if (!enabled || file == null) {
            return null;
        }
        try (InputStream in = new FileInputStream(file)) {
            return readLimited(in);
        }
    }

    private static File findInDirectoryTree(File dir, String baseName,
                                            int depth, int[] visited) {
        if (dir == null || baseName == null || depth > 4 || visited[0] >= 2000) return null;
        File[] children = dir.listFiles();
        if (children == null) return null;
        for (File child : children) {
            if (child == null) continue;
            if (++visited[0] > 2000) return null;
            if (child.isFile() && child.getName().equalsIgnoreCase(baseName)) {
                return child;
            }
        }
        for (File child : children) {
            if (child == null || !child.isDirectory()) continue;
            String name = child.getName();
            if (name.startsWith(".") || name.equals("node_modules")) continue;
            File found = findInDirectoryTree(child, baseName, depth + 1, visited);
            if (found != null) return found;
        }
        return null;
    }

    private static String joinParts(String[] parts) {
        if (parts == null) return "";
        StringBuilder builder = new StringBuilder();
        for (int i = 0; i < parts.length; i++) {
            if (i > 0) builder.append('/');
            builder.append(parts[i]);
        }
        return builder.toString();
    }

    /** Resolves a validated relative path under a directly accessible folder. */
    static File resolveDirectoryFile(File rootDir, String path) {
        if (rootDir == null || path == null) return null;
        String[] parts = RelativeImagePath.parse(path);
        if (parts == null) return null;
        return resolveDirectoryFile(rootDir, parts);
    }

    private static File resolveDirectoryFile(File rootDir, String[] parts) {
        if (rootDir == null || parts == null) {
            AppLog.log("IMAGES", "resolve invalid args root=" + rootDir
                    + " parts=" + (parts == null ? "null" : joinParts(parts)));
            return null;
        }
        try {
            File root = rootDir.getCanonicalFile();
            if (!root.isDirectory()) {
                AppLog.log("IMAGES", "resolve root not dir root=" + root
                        + " exists=" + root.exists());
                return null;
            }
            File current = root;
            for (int i = 0; i < parts.length; i++) {
                String name = parts[i];
                if (name.equals(".") || name.equals("..") || name.indexOf('/') >= 0
                        || name.indexOf('\\') >= 0 || name.indexOf('\0') >= 0) {
                    AppLog.log("IMAGES", "resolve bad part root=" + root
                            + " path=" + joinParts(parts) + " step=" + i
                            + " name=" + name);
                    return null;
                }
                File next = new File(current, name);
                if (!next.exists()) {
                    File[] children = current.listFiles();
                    if (children != null) {
                        for (File child : children) {
                            if (child != null && child.getName().equalsIgnoreCase(name)) {
                                AppLog.log("IMAGES", "resolve case-insensitive root=" + root
                                        + " path=" + joinParts(parts) + " step=" + i
                                        + " requested=" + name + " actual=" + child.getName());
                                next = child;
                                break;
                            }
                        }
                    }
                }
                String canonical = next.getCanonicalPath();
                if (!canonical.equals(root.getPath())
                        && !canonical.startsWith(root.getPath() + File.separator)) {
                    AppLog.log("IMAGES", "resolve escapes root root=" + root
                            + " path=" + joinParts(parts) + " step=" + i
                            + " next=" + next + " canonical=" + canonical);
                    return null;
                }
                boolean last = i == parts.length - 1;
                if (last ? !next.isFile() : !next.isDirectory()) {
                    StringBuilder listing = new StringBuilder();
                    File[] children = current.listFiles();
                    if (children != null) {
                        int count = 0;
                        for (File child : children) {
                            if (child == null) continue;
                            if (count > 0) listing.append(", ");
                            listing.append(child.getName());
                            if (++count >= 30) {
                                listing.append(", ...");
                                break;
                            }
                        }
                    }
                    AppLog.log("IMAGES", "resolve missing root=" + root
                            + " path=" + joinParts(parts) + " step=" + i
                            + " name=" + name + " next=" + next
                            + " exists=" + next.exists()
                            + " isFile=" + next.isFile()
                            + " isDir=" + next.isDirectory()
                            + " current=" + current
                            + " currentCanRead=" + current.canRead()
                            + " listNull=" + (children == null)
                            + " children=[" + listing + "]");
                    return null;
                }
                current = next;
            }
            return current.isFile() ? current : null;
        } catch (IOException e) {
            AppLog.log("IMAGES", "resolve IO error root=" + rootDir
                    + " path=" + joinParts(parts) + " error=" + e);
            return null;
        }
    }

    /** Resolves a relative path to a document URI in the granted tree, if available. */
    Uri resolveDocument(String path) {
        if (!enabled || tree == null) return null;
        try {
            String[] parts = RelativeImagePath.parse(path);
            if (parts == null) return null;
            String id = DocumentsContract.getTreeDocumentId(tree);
            for (int i = 0; i < parts.length; i++) {
                String name = parts[i];
                boolean last = i == parts.length - 1;
                String[] child = findChild(id, name);
                if (child == null
                        || (!last && !DocumentsContract.Document.MIME_TYPE_DIR.equals(child[1]))
                        || (last && DocumentsContract.Document.MIME_TYPE_DIR.equals(child[1]))) {
                    return null;
                }
                id = child[0];
            }
            return enabled ? DocumentsContract.buildDocumentUriUsingTree(tree, id) : null;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private byte[] readLimited(InputStream input) throws IOException {
        if (input == null) {
            return null;
        }
        try (InputStream in = input) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int n;
            while ((n = in.read(buffer)) != -1) {
                if (!enabled || out.size() + n > MAX_BYTES) {
                    return null;
                }
                out.write(buffer, 0, n);
            }
            return out.toByteArray();
        }
    }

    private String[] findChild(String parent, String name) {
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parent);
        String[] columns = {DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME};
        try (Cursor cursor = resolver.query(children, columns, null, null, null)) {
            if (cursor == null) {
                return null;
            }
            while (cursor.moveToNext()) {
                if (name.equals(cursor.getString(2))) {
                    return new String[]{cursor.getString(0), cursor.getString(1)};
                }
            }
        }
        return null;
    }
}
