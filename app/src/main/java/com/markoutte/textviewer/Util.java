package com.markoutte.textviewer;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.webkit.MimeTypeMap;

import java.io.File;
import java.util.Locale;

/** Formatting and ContentResolver helpers. */
final class Util {

    private Util() {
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
        return "Text file";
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
                String guessed = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension);
                if (guessed != null) {
                    type = guessed;
                }
            }
        }
        if (type == null || type.isEmpty()) {
            type = "text/plain";
        }
        return type;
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
