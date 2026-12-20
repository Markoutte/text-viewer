package com.markoutte.textviewer;

import android.content.Context;
import android.net.Uri;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

/**
 * Reads a text file into a String.
 *
 * <p>Only the first {@link #MAX_BYTES} are read so that a huge log file cannot freeze the UI.
 * UTF-8 (with or without BOM) is detected first, then UTF-16 BOMs, and finally Windows-1252,
 * which is a safe fallback for legacy single-byte encodings.</p>
 */
final class TextLoader {

    static final int MAX_BYTES = 2 * 1024 * 1024;

    private TextLoader() {
    }

    static final class Result {
        final String text;
        final String charset;
        final int lines;
        final long bytesRead;
        long totalSize;
        final boolean truncated;
        final String note;
        /** Raw bytes; only set for binary files. */
        final byte[] data;
        /** Original bytes for safe editing and external-change detection. */
        byte[] originalBytes;

        Result(String text, String charset, int lines, long bytesRead, boolean truncated, String note) {
            this(text, charset, lines, bytesRead, truncated, note, null);
        }

        private Result(String text, String charset, int lines, long bytesRead,
                       boolean truncated, String note, byte[] data) {
            this.text = text;
            this.charset = charset;
            this.lines = lines;
            this.bytesRead = bytesRead;
            this.totalSize = bytesRead;
            this.truncated = truncated;
            this.note = note;
            this.data = data;
        }

        boolean isBinary() {
            return data != null;
        }
    }

    /**
     * Loads a document. Files that do not look like text (or that are forced to be
     * binary, such as known image formats) are returned as raw bytes instead of failing.
     */
    static Result load(Context context, Uri uri, int maxBytes, boolean forceBinary)
            throws IOException {
        if (uri == null) {
            throw new IOException("No file was supplied.");
        }
        String scheme = uri.getScheme();
        if (!"content".equals(scheme)) {
            // Only provider-backed documents are supported. ViewerActivity rejects
            // external file:// URIs before they reach this method.
            throw new IOException("Unsupported file location: " + uri);
        }
        InputStream in = context.getContentResolver().openInputStream(uri);
        if (in == null) {
            throw new IOException("The file could not be opened.");
        }
        long knownSize = forceBinary ? documentSize(context, uri) : -1;
        try {
            Result result = readStream(in, maxBytes, forceBinary);
            if (forceBinary && knownSize > result.totalSize) result.totalSize = knownSize;
            return result;
        } finally {
            try {
                in.close();
            } catch (IOException ignored) {
                // nothing useful to do
            }
        }
    }

    /** Loads a local file that is only reachable through granted folder access. */
    static Result loadFile(File file, int maxBytes, boolean forceBinary)
            throws IOException {
        if (file == null) {
            throw new IOException("No file was supplied.");
        }
        long fileSize = file.length();
        InputStream in = new FileInputStream(file);
        try {
            Result result = readStream(in, maxBytes, forceBinary);
            if (forceBinary && fileSize > result.totalSize) result.totalSize = fileSize;
            return result;
        } finally {
            try {
                in.close();
            } catch (IOException ignored) {
                // nothing useful to do
            }
        }
    }

    private static long documentSize(Context context, Uri uri) {
        try (android.database.Cursor cursor = context.getContentResolver().query(uri,
                new String[]{android.provider.OpenableColumns.SIZE}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int index = cursor.getColumnIndex(android.provider.OpenableColumns.SIZE);
                if (index >= 0 && !cursor.isNull(index)) {
                    long size = cursor.getLong(index);
                    if (size > 0) return size;
                }
            }
        } catch (Exception ignored) {
            // Fall back to the file descriptor size below.
        }
        try (android.os.ParcelFileDescriptor descriptor =
                     context.getContentResolver().openFileDescriptor(uri, "r")) {
            if (descriptor != null) {
                long size = descriptor.getStatSize();
                if (size > 0) return size;
            }
        } catch (Exception ignored) {
            // Size is unknown; the bytes actually read will be displayed.
        }
        return -1;
    }

    static Result fromSharedText(String text) {
        return fromSharedText(text, "shared text");
    }

    static Result fromSharedText(String text, String note) {
        if (text == null) {
            text = "";
        }

        String normalized = normalizeNewlines(text);
        return new Result(normalized, "UTF-8", countLines(normalized),
                normalized.getBytes(StandardCharsets.UTF_8).length, false, note);
    }

    static Result fromBytes(byte[] data, boolean forceBinary) {
        if (forceBinary) {
            return binary(data, false);
        }
        Result result = decode(data, false, null);
        result.originalBytes = data;
        return result;
    }

    private static Result readStream(InputStream in, int maxBytes, boolean forceBinary)
            throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(16 * 1024);
        byte[] buffer = new byte[32 * 1024];
        boolean truncated = false;
        int total = 0;
        while (true) {
            int read = in.read(buffer);
            if (read == -1) {
                break;
            }
            if (total + read > maxBytes) {
                out.write(buffer, 0, maxBytes - total);
                total = maxBytes;
                truncated = true;
                break;
            }
            out.write(buffer, 0, read);
            total += read;
        }
        byte[] data = out.toByteArray();
        if (forceBinary) {
            return binary(data, truncated);
        }
        if (truncated && data.length > 3) {
            // Do not end on a partial multi-byte sequence.
            data = java.util.Arrays.copyOf(data, data.length - 3);
        }
        Result result = decode(data, truncated, null);
        if (!truncated) {
            result.originalBytes = data;
        }
        return result;
    }

    static Result binaryResult(byte[] data, boolean truncated) {
        return binary(data, truncated);
    }

    static Result archiveResult(long totalSize) {
        Result result = new Result("", null, 0, totalSize, false, null, new byte[0]);
        result.totalSize = totalSize;
        return result;
    }

    private static Result binary(byte[] data, boolean truncated) {
        Result result = new Result("", null, 0, data.length, truncated, null, data);
        if (!truncated) {
            result.originalBytes = data;
        }
        return result;
    }

    private static Result decode(byte[] data, boolean truncated, String note) {
        if (data.length == 0) {
            return new Result("", "UTF-8", 0, 0, truncated, note);
        }

        int offset = 0;
        String charsetName = null;

        if (data.length >= 3 && (data[0] & 0xFF) == 0xEF
                && (data[1] & 0xFF) == 0xBB && (data[2] & 0xFF) == 0xBF) {
            charsetName = "UTF-8";
            offset = 3;
        } else if (data.length >= 2 && (data[0] & 0xFF) == 0xFE && (data[1] & 0xFF) == 0xFF) {
            charsetName = "UTF-16BE";
            offset = 2;
        } else if (data.length >= 2 && (data[0] & 0xFF) == 0xFF && (data[1] & 0xFF) == 0xFE) {
            charsetName = "UTF-16LE";
            offset = 2;
        }

        if (charsetName == null) {
            String xmlEncoding = detectXmlEncoding(data);
            if (xmlEncoding != null) {
                try {
                    charsetName = Charset.forName(xmlEncoding).name();
                } catch (Exception ignored) {
                    // Fall back to byte-level detection below.
                }
            }
        }

        if (charsetName == null) {
            if (looksBinary(data)) {
                return binary(data, truncated);
            }
            charsetName = isValidUtf8(data) ? "UTF-8" : "Windows-1252";
        }

        Charset charset = Charset.forName(charsetName);
        String text = new String(data, offset, data.length - offset, charset);
        text = normalizeNewlines(text);
        return new Result(text, charsetName, countLines(text), data.length, truncated, note);
    }

    private static String detectXmlEncoding(byte[] data) {
        int length = Math.min(data.length, 512);
        if (length < 12) return null;
        String head = new String(data, 0, length, StandardCharsets.ISO_8859_1);
        if (head.charAt(0) == '\uFEFF') head = head.substring(1);
        if (!head.startsWith("<?xml")) return null;
        int end = head.indexOf("?>");
        if (end < 0) end = head.length();
        head = head.substring(0, end);
        int index = head.toLowerCase(java.util.Locale.ROOT).indexOf("encoding");
        while (index >= 0) {
            int equals = head.indexOf('=', index + 8);
            if (equals < 0) return null;
            int i = equals + 1;
            while (i < head.length() && Character.isWhitespace(head.charAt(i))) i++;
            if (i >= head.length()) return null;
            char quote = head.charAt(i);
            if (quote != '\'' && quote != '"') {
                index = head.toLowerCase(java.util.Locale.ROOT).indexOf("encoding", i);
                continue;
            }
            int close = head.indexOf(quote, i + 1);
            if (close < 0) return null;
            String value = head.substring(i + 1, close).trim();
            return value.isEmpty() ? null : value;
        }
        return null;
    }

    private static boolean looksBinary(byte[] data) {
        int sample = Math.min(data.length, 8192);
        int suspicious = 0;
        for (int i = 0; i < sample; i++) {
            int b = data[i] & 0xFF;
            if (b == 0) {
                return true;
            }
            if (b < 0x09 || (b > 0x0D && b < 0x20)) {
                suspicious++;
            }
        }
        return suspicious > 0 && suspicious > sample / 20;
    }

    private static boolean isValidUtf8(byte[] data) {
        int i = 0;
        int length = data.length;
        while (i < length) {
            int b = data[i] & 0xFF;
            if (b < 0x80) {
                i++;
            } else if ((b & 0xE0) == 0xC0) {
                if (i + 1 >= length || (data[i + 1] & 0xC0) != 0x80) {
                    return false;
                }
                i += 2;
            } else if ((b & 0xF0) == 0xE0) {
                if (i + 2 >= length || (data[i + 1] & 0xC0) != 0x80
                        || (data[i + 2] & 0xC0) != 0x80) {
                    return false;
                }
                i += 3;
            } else if ((b & 0xF8) == 0xF0) {
                if (i + 3 >= length || (data[i + 1] & 0xC0) != 0x80
                        || (data[i + 2] & 0xC0) != 0x80
                        || (data[i + 3] & 0xC0) != 0x80) {
                    return false;
                }
                i += 4;
            } else {
                return false;
            }
        }
        return true;
    }

    private static String normalizeNewlines(String text) {
        if (text.indexOf('\r') < 0) {
            return text;
        }
        return text.replace("\r\n", "\n").replace('\r', '\n');
    }

    private static int countLines(String text) {
        if (text.isEmpty()) {
            return 0;
        }
        int lines = 0;
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) == '\n') {
                lines++;
            }
        }
        if (text.charAt(text.length() - 1) != '\n') {
            lines++;
        }
        return lines;
    }
}
