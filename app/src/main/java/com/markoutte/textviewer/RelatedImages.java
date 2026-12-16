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
    public void loadAsync(final String path, final String requestId) {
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
            return "";
        }
        try {
            String[] parts = RelativeImagePath.parse(path);
            if (parts == null) {
                return "";
            }
            byte[] data = tree != null ? readFromTree(parts) : readFromDirectory(parts);
            if (data == null || !enabled) {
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
            return enabled && mime != null
                    ? "data:" + mime + ";base64," + Base64.encodeToString(data, Base64.NO_WRAP)
                    : "";
        } catch (IOException | SecurityException | IllegalArgumentException e) {
            Log.w(TAG, "Cannot load related image", e);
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
        if (!enabled || file == null) {
            return null;
        }
        try (InputStream in = new FileInputStream(file)) {
            return readLimited(in);
        }
    }

    /** Resolves a validated relative path under a directly accessible folder. */
    static File resolveDirectoryFile(File rootDir, String path) {
        if (rootDir == null || path == null) return null;
        String[] parts = RelativeImagePath.parse(path);
        if (parts == null) return null;
        return resolveDirectoryFile(rootDir, parts);
    }

    private static File resolveDirectoryFile(File rootDir, String[] parts) {
        if (rootDir == null || parts == null) return null;
        try {
            File root = rootDir.getCanonicalFile();
            File current = root;
            for (int i = 0; i < parts.length; i++) {
                String name = parts[i];
                if (name.equals(".") || name.equals("..") || name.indexOf('/') >= 0
                        || name.indexOf('\\') >= 0 || name.indexOf('\0') >= 0) {
                    return null;
                }
                File next = new File(current, name);
                String canonical = next.getCanonicalPath();
                if (!canonical.equals(root.getPath())
                        && !canonical.startsWith(root.getPath() + File.separator)) {
                    return null;
                }
                boolean last = i == parts.length - 1;
                if (last ? !next.isFile() : !next.isDirectory()) {
                    return null;
                }
                current = next;
            }
            return current.isFile() ? current : null;
        } catch (IOException e) {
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
