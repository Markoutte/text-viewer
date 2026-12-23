package com.markoutte.textviewer;

import android.webkit.MimeTypeMap;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.util.Locale;
import java.util.Map;

/** Security policy and MIME/path helpers for local HTML document previews. */
final class HtmlResourcePolicy {

    private HtmlResourcePolicy() {
    }

    static WebResourceResponse blockedResponse() {
        return new WebResourceResponse("text/plain", "utf-8",
                new ByteArrayInputStream(new byte[0]));
    }

    /** Only ordinary page subresources may be loaded from the document folder. */
    static boolean isAllowedRequest(WebResourceRequest request) {
        String destination = requestHeader(request, "Sec-Fetch-Dest");
        if (destination != null && !destination.trim().isEmpty()) {
            switch (destination.trim().toLowerCase(Locale.US)) {
                case "image":
                case "script":
                case "style":
                case "font":
                case "audio":
                case "video":
                case "track":
                    return true;
                default:
                    // Blocks fetch()/XHR ("empty"), documents, frames, workers,
                    // embeds and other ways to read local files as data.
                    return false;
            }
        }
        // XHR requests from WebView carry this header. Older WebViews may not
        // send Sec-Fetch-Dest, so reject them explicitly as well.
        return requestHeader(request, "X-Requested-With") == null;
    }

    static String requestHeader(WebResourceRequest request, String name) {
        try {
            Map<String, String> headers = request.getRequestHeaders();
            if (headers == null) return null;
            for (Map.Entry<String, String> entry : headers.entrySet()) {
                if (name.equalsIgnoreCase(entry.getKey())) {
                    return entry.getValue();
                }
            }
        } catch (Exception ignored) {
            // Fall back to the extension allowlist below.
        }
        return null;
    }

    /** Allowlist of static subresource types that a local HTML page may use. */
    static boolean isAllowedResourceName(String name) {
        if (name == null) return false;
        int dot = name.lastIndexOf('.');
        if (dot < 0 || dot == name.length() - 1) return false;
        String extension = name.substring(dot + 1).toLowerCase(Locale.US);
        switch (extension) {
            case "css":
            case "js":
            case "mjs":
            case "wasm":
            case "png":
            case "jpg":
            case "jpeg":
            case "gif":
            case "webp":
            case "bmp":
            case "svg":
            case "ico":
            case "avif":
            case "woff":
            case "woff2":
            case "ttf":
            case "otf":
            case "eot":
            case "mp4":
            case "webm":
            case "ogg":
            case "oga":
            case "mp3":
            case "wav":
            case "m4a":
            case "vtt":
                return true;
            default:
                return false;
        }
    }

    static String mimeTypeForName(String name) {
        if (name != null) {
            int dot = name.lastIndexOf('.');
            if (dot >= 0 && dot < name.length() - 1) {
                String ext = name.substring(dot + 1).toLowerCase(Locale.US);
                if ("css".equals(ext)) return "text/css";
                if ("js".equals(ext) || "mjs".equals(ext)) return "application/javascript";
                if ("svg".equals(ext)) return "image/svg+xml";
                if ("avif".equals(ext)) return "image/avif";
                if ("json".equals(ext)) return "application/json";
                if ("wasm".equals(ext)) return "application/wasm";
                if ("ttf".equals(ext)) return "font/ttf";
                if ("otf".equals(ext)) return "font/otf";
                if ("woff".equals(ext)) return "font/woff";
                if ("woff2".equals(ext)) return "font/woff2";
                String detected = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
                if (detected != null) return detected;
            }
        }
        return "application/octet-stream";
    }

    static File resolveResource(File root, String path) {
        if (root == null || path == null) return null;
        String relative = path;
        while (relative.startsWith("/")) relative = relative.substring(1);
        if (relative.isEmpty() || relative.indexOf('\0') >= 0) return null;
        try {
            File rootCanonical = root.getCanonicalFile();
            File candidate = new File(rootCanonical, relative);
            String candidateCanonical = candidate.getCanonicalPath();
            if (!candidateCanonical.startsWith(rootCanonical.getPath() + File.separator)) {
                return null;
            }
            return candidate.isFile() ? candidate : null;
        } catch (IOException e) {
            return null;
        }
    }
}
