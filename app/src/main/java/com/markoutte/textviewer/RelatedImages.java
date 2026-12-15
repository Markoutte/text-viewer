package com.markoutte.textviewer;

import android.content.ContentResolver;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.util.Base64;
import android.util.Log;
import android.webkit.JavascriptInterface;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Locale;

/** Resolves image paths only inside the folder explicitly selected for this document. */
final class RelatedImages {
    private static final String TAG = "RelatedImages";
    private static final int MAX_BYTES = 6 * 1024 * 1024;
    private final ContentResolver resolver;
    private final Uri tree;
    private volatile boolean enabled = true;

    RelatedImages(ContentResolver resolver, Uri tree) {
        this.resolver = resolver;
        this.tree = tree;
    }

    void disable() {
        enabled = false;
    }

    static boolean containsDocument(ContentResolver resolver, Uri tree, Uri document) {
        if (document == null || !tree.getAuthority().equals(document.getAuthority())) return false;
        try {
            String id = DocumentsContract.getDocumentId(document);
            Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(
                    tree, DocumentsContract.getTreeDocumentId(tree));
            try (Cursor cursor = resolver.query(children,
                    new String[]{DocumentsContract.Document.COLUMN_DOCUMENT_ID},
                    null, null, null)) {
                if (cursor == null) return false;
                while (cursor.moveToNext()) {
                    if (id.equals(cursor.getString(0))) return true;
                }
            }
        } catch (IllegalArgumentException | SecurityException e) {
            Log.w(TAG, "Cannot verify selected folder", e);
        }
        return false;
    }

    @JavascriptInterface
    public String image(String path) {
        if (!enabled) return "";
        try {
            String[] parts = RelativeImagePath.parse(path);
            if (parts == null) return "";
            String id = DocumentsContract.getTreeDocumentId(tree);
            for (int i = 0; i < parts.length; i++) {
                String name = parts[i];
                boolean last = i == parts.length - 1;
                String[] child = findChild(id, name);
                if (child == null || (!last && !DocumentsContract.Document.MIME_TYPE_DIR.equals(child[1]))
                        || (last && DocumentsContract.Document.MIME_TYPE_DIR.equals(child[1]))) return "";
                id = child[0];
            }
            if (!enabled) return "";
            Uri resource = DocumentsContract.buildDocumentUriUsingTree(tree, id);
            byte[] data;
            try (InputStream in = resolver.openInputStream(resource)) {
                if (in == null) return "";
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                int n;
                while ((n = in.read(buffer)) != -1) {
                    if (!enabled || out.size() + n > MAX_BYTES) return "";
                    out.write(buffer, 0, n);
                }
                data = out.toByteArray();
            }
            String mime = DocumentKind.sniffImageMime(data);
            String lower = path.toLowerCase(Locale.US);
            if (mime == null && lower.endsWith(".svg")) mime = "image/svg+xml";
            if (mime == null && lower.endsWith(".ico")) mime = "image/x-icon";
            return enabled && mime != null
                    ? "data:" + mime + ";base64," + Base64.encodeToString(data, Base64.NO_WRAP) : "";
        } catch (IOException | SecurityException | IllegalArgumentException e) {
            Log.w(TAG, "Cannot load related image", e);
            return "";
        }
    }

    private String[] findChild(String parent, String name) {
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parent);
        String[] columns = {DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME};
        try (Cursor cursor = resolver.query(children, columns, null, null, null)) {
            if (cursor == null) return null;
            while (cursor.moveToNext()) {
                if (name.equals(cursor.getString(2))) {
                    return new String[]{cursor.getString(0), cursor.getString(1)};
                }
            }
        }
        return null;
    }
}
