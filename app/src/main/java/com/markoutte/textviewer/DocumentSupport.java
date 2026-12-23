package com.markoutte.textviewer;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Environment;
import android.provider.DocumentsContract;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;

/** Stateless URI, display-name and document-fingerprint helpers. */
final class DocumentSupport {

    private DocumentSupport() {
    }

    static String sanitizeDisplayName(String value) {
        if (value == null) return null;
        StringBuilder cleaned = new StringBuilder(Math.min(value.length(), 256));
        for (int i = 0; i < value.length() && cleaned.length() < 255; i++) {
            char c = value.charAt(i);
            cleaned.append(c < 0x20 || c == 0x7f ? ' ' : c);
        }
        return cleaned.toString().trim();
    }

    @SuppressWarnings("deprecation")
    static Uri getStreamExtra(Intent intent) {
        Object extra = intent.getParcelableExtra(Intent.EXTRA_STREAM);
        return extra instanceof Uri ? (Uri) extra : null;
    }

    static String firstStackFrame(Exception failure) {
        if (failure == null) return "none";
        StackTraceElement[] trace = failure.getStackTrace();
        return trace == null || trace.length == 0 ? "none" : String.valueOf(trace[0]);
    }

    static Uri parentDocumentUri(Uri documentUri) {
        try {
            String authority = documentUri.getAuthority();
            String documentId = DocumentsContract.getDocumentId(documentUri);
            if (authority == null || documentId == null || documentId.isEmpty()) {
                return null;
            }
            String parentId = null;
            int colon = documentId.indexOf(':');
            if (colon >= 0) {
                String prefix = documentId.substring(0, colon + 1);
                String path = documentId.substring(colon + 1);
                int slash = path.lastIndexOf('/');
                parentId = slash >= 0
                        ? prefix + path.substring(0, slash) : prefix;
            } else {
                int slash = documentId.lastIndexOf('/');
                if (slash > 0) {
                    parentId = documentId.substring(0, slash);
                } else if (documentId.startsWith("/")) {
                    File parent = new File(documentId).getParentFile();
                    if (parent != null) parentId = parent.getAbsolutePath();
                }
            }
            if (parentId == null || parentId.isEmpty()) return null;
            return DocumentsContract.buildDocumentUri(authority, parentId);
        } catch (Exception ignored) {
            return null;
        }
    }

    static Uri externalStorageDocumentUri(File directory) {
        try {
            File canonical = directory.getCanonicalFile();
            String path = canonical.getPath();
            String primaryRoot = Environment.getExternalStorageDirectory().getCanonicalPath();
            String documentId = null;
            if (path.equals(primaryRoot)) {
                documentId = "primary:";
            } else if (path.startsWith(primaryRoot + File.separator)) {
                documentId = "primary:" + path.substring(primaryRoot.length() + 1);
            } else {
                File storage = new File("/storage");
                File[] volumes = storage.listFiles();
                if (volumes != null) {
                    for (File volume : volumes) {
                        if (!volume.isDirectory()) continue;
                        String name = volume.getName();
                        if (!name.matches("[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}")
                                && !name.matches("\\d+")) {
                            continue;
                        }
                        String volumePath = volume.getCanonicalPath();
                        if (path.equals(volumePath)) {
                            documentId = name + ":";
                            break;
                        }
                        if (path.startsWith(volumePath + File.separator)) {
                            documentId = name + ":" + path.substring(volumePath.length() + 1);
                            break;
                        }
                    }
                }
            }
            if (documentId == null || documentId.isEmpty()) return null;
            return DocumentsContract.buildDocumentUri(
                    "com.android.externalstorage.documents", documentId);
        } catch (Exception ignored) {
            return null;
        }
    }

    static String decodeEvaluateString(String value) {
        if (value == null) return null;
        String trimmed = value.trim();
        if (trimmed.isEmpty() || "null".equals(trimmed)) return null;
        try {
            if (trimmed.startsWith("\"")) {
                Object decoded = new JSONTokener(trimmed).nextValue();
                if (decoded instanceof String) {
                    String text = ((String) decoded).trim();
                    return text.isEmpty() || "null".equals(text) ? null : text;
                }
            }
            if (trimmed.startsWith("{")) return trimmed;
        } catch (Exception ignored) {
            // Not a usable JavaScript anchor payload.
        }
        return null;
    }

    static String summarizeWebAnchor(String anchorJson) {
        if (anchorJson == null || anchorJson.isEmpty()) return "none";
        try {
            JSONObject object = new JSONObject(anchorJson);
            JSONArray anchors = object.optJSONArray("anchors");
            StringBuilder out = new StringBuilder();
            out.append("len=").append(anchorJson.length())
                    .append(" x=").append(object.optInt("scrollX", 0))
                    .append(" y=").append(object.optInt("scrollY", 0))
                    .append(" ratio=").append(Math.round(
                            object.optDouble("ratio", 0d) * 10000d) / 10000d)
                    .append(" docH=").append(object.optInt("docHeight", 0))
                    .append(" vh=").append(object.optInt("viewportHeight", 0))
                    .append(" anchors=").append(anchors == null ? 0 : anchors.length());
            if (anchors != null) {
                int limit = Math.min(4, anchors.length());
                for (int i = 0; i < limit; i++) {
                    JSONObject anchor = anchors.optJSONObject(i);
                    if (anchor == null) continue;
                    String text = anchor.optString("text", "");
                    if (text.length() > 60) text = text.substring(0, 60);
                    out.append(" [").append(i).append(" kind=")
                            .append(anchor.optString("kind", ""))
                            .append(" idx=").append(anchor.optInt("index", -1))
                            .append(" top=").append(anchor.optInt("top", 0))
                            .append(" text=").append(text).append("] ");
                }
            }
            return out.toString();
        } catch (Exception e) {
            return "len=" + anchorJson.length() + " parseError=" + e;
        }
    }

    static String documentPermissionKey(Uri uri, File openedLocalFile) {
        if (uri != null) return "uri:" + uri.toString();
        if (openedLocalFile != null) {
            try {
                return "file:" + openedLocalFile.getCanonicalPath();
            } catch (IOException ignored) {
                return "file:" + openedLocalFile.getAbsolutePath();
            }
        }
        return null;
    }

    static String documentKeyForOpen(Uri target, File localFile) {
        if (target != null) return "uri:" + target.toString();
        if (localFile != null) {
            try {
                return "file:" + localFile.getCanonicalPath();
            } catch (IOException ignored) {
                return "file:" + localFile.getAbsolutePath();
            }
        }
        return null;
    }

    static String pdfSourceFingerprint(TextLoader.Result result, File sourceFile) {
        if (result == null) return null;
        long size = result.totalSize > 0 ? result.totalSize : result.bytesRead;
        long modified = sourceFile != null ? sourceFile.lastModified() : 0L;
        StringBuilder builder = new StringBuilder();
        builder.append(size).append(':').append(modified);
        byte[] data = result.data;
        if (data != null && data.length > 0) {
            try {
                MessageDigest digest = MessageDigest.getInstance("SHA-256");
                int sample = Math.min(65536, data.length);
                digest.update(data, 0, sample);
                if (data.length > sample) {
                    digest.update(data, data.length - sample, sample);
                }
                digest.update(Long.toString(size).getBytes(StandardCharsets.UTF_8));
                byte[] hash = digest.digest();
                builder.append(':');
                for (int i = 0; i < Math.min(16, hash.length); i++) {
                    builder.append(String.format(Locale.US, "%02x", hash[i] & 0xff));
                }
            } catch (Exception ignored) {
                // Fall back to size and modification time.
            }
        }
        return builder.toString();
    }

    static int pdfPageFromWebAnchor(String anchorJson) {
        if (anchorJson == null || anchorJson.isEmpty()) return 0;
        try {
            JSONObject saved = new JSONObject(anchorJson);
            JSONArray anchors = saved.optJSONArray("anchors");
            if (anchors == null) return 0;
            int bestPage = 0;
            int bestAbsTop = Integer.MAX_VALUE;
            for (int i = 0; i < anchors.length(); i++) {
                JSONObject anchor = anchors.optJSONObject(i);
                if (anchor == null || !"image".equals(anchor.optString("kind"))) {
                    continue;
                }
                int index = anchor.optInt("index", -1);
                if (index < 0) continue;
                int absTop = Math.abs(anchor.optInt("top", 0));
                if (bestPage == 0 || absTop < bestAbsTop) {
                    bestPage = index + 1;
                    bestAbsTop = absTop;
                }
            }
            return bestPage;
        } catch (Exception ignored) {
            return 0;
        }
    }

    static boolean mightUsePreview(String name) {
        if (name == null) return false;
        String lower = name.toLowerCase(Locale.US);
        return lower.endsWith(".md") || lower.endsWith(".markdown")
                || lower.endsWith(".mdown") || lower.endsWith(".note")
                || lower.endsWith(".html")
                || lower.endsWith(".htm") || lower.endsWith(".xhtml")
                || lower.endsWith(".dot") || lower.endsWith(".gv")
                || lower.endsWith(".csv") || lower.endsWith(".tsv")
                || lower.endsWith(".tab")
                || lower.endsWith(".svg") || lower.equals("todo.txt")
                || lower.equals("done.txt") || lower.endsWith(".todotxt")
                || lower.endsWith(".todo") || lower.endsWith(".fb2")
                || lower.endsWith(".epub") || lower.endsWith(".docx")
                || lower.endsWith(".rtf")
                || lower.endsWith(".cbz")
                || DocumentKind.isRasterImageName(name)
                || DocumentKind.isPdfName(name);
    }

    static boolean isPdfDocument(Context context, String name, Uri target) {
        if (DocumentKind.isPdfName(name)) return true;
        if (target == null) return false;
        try {
            return "application/pdf".equalsIgnoreCase(
                    context.getContentResolver().getType(target));
        } catch (Exception ignored) {
            return false;
        }
    }

    static boolean isCbzMime(Context context, Uri target) {
        if (context == null || target == null) return false;
        try {
            String type = context.getContentResolver().getType(target);
            if (type == null) return false;
            String lower = type.toLowerCase(Locale.US);
            return "application/vnd.comicbook+zip".equals(lower)
                    || "application/x-cbz".equals(lower);
        } catch (Exception ignored) {
            return false;
        }
    }
}
