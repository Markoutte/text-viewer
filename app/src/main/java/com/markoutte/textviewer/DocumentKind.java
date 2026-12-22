package com.markoutte.textviewer;

import java.util.Locale;

/** Decides which preview a file gets from its name and its first bytes. */
final class DocumentKind {

    private DocumentKind() {
    }

    /** Raster formats the WebView can decode; SVG is text and is handled separately. */
    static boolean isRasterImageName(String name) {
        return rasterMimeForName(name) != null;
    }

    static boolean isSvgName(String name) {
        return name != null && name.toLowerCase(Locale.US).endsWith(".svg");
    }

    static String rasterMimeForName(String name) {
        if (name == null) {
            return null;
        }
        String lower = name.toLowerCase(Locale.US);
        if (lower.endsWith(".png")) {
            return "image/png";
        }
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) {
            return "image/jpeg";
        }
        if (lower.endsWith(".gif")) {
            return "image/gif";
        }
        if (lower.endsWith(".webp")) {
            return "image/webp";
        }
        if (lower.endsWith(".bmp")) {
            return "image/bmp";
        }
        if (lower.endsWith(".ico")) {
            return "image/x-icon";
        }
        return null;
    }

    /** Detects a raster image from its signature, or returns null. */
    static String sniffImageMime(byte[] d) {
        if (d == null || d.length < 12) {
            return null;
        }
        if ((d[0] & 0xFF) == 0x89 && d[1] == 'P' && d[2] == 'N' && d[3] == 'G') {
            return "image/png";
        }
        if ((d[0] & 0xFF) == 0xFF && (d[1] & 0xFF) == 0xD8 && (d[2] & 0xFF) == 0xFF) {
            return "image/jpeg";
        }
        if (d[0] == 'G' && d[1] == 'I' && d[2] == 'F' && d[3] == '8') {
            return "image/gif";
        }
        if (d[0] == 'R' && d[1] == 'I' && d[2] == 'F' && d[3] == 'F'
                && d[8] == 'W' && d[9] == 'E' && d[10] == 'B' && d[11] == 'P') {
            return "image/webp";
        }
        if (d[0] == 'B' && d[1] == 'M') {
            return "image/bmp";
        }
        return null;
    }

    /** PDF documents open in the built-in page-image preview. */
    static boolean isPdfName(String name) {
        return name != null && name.toLowerCase(Locale.US).endsWith(".pdf");
    }

    /** Delimited spreadsheet files open in the interactive table/chart preview. */
    static boolean isCsvName(String name) {
        if (name == null) {
            return false;
        }
        String lower = name.toLowerCase(Locale.US);
        return lower.endsWith(".csv") || lower.endsWith(".tsv")
                || lower.endsWith(".tab");
    }

    static boolean isTsvName(String name) {
        if (name == null) return false;
        String lower = name.toLowerCase(Locale.US);
        return lower.endsWith(".tsv") || lower.endsWith(".tab");
    }

    /** Graphviz DOT graph sources open in the interactive Vis.js preview. */
    static boolean isDotName(String name) {
        if (name == null) {
            return false;
        }
        String lower = name.toLowerCase(Locale.US);
        return lower.endsWith(".dot") || lower.endsWith(".gv");
    }

    /** FictionBook 2 files are converted into an HTML reading preview. */
    static boolean isFb2Name(String name) {
        return name != null && name.toLowerCase(Locale.US).endsWith(".fb2");
    }

    /** EPUB books are extracted and rendered as an HTML reading preview. */
    static boolean isEpubName(String name) {
        return name != null && name.toLowerCase(Locale.US).endsWith(".epub");
    }

    /** CBZ comic archives are extracted into a vertical page preview. */
    static boolean isCbzName(String name) {
        return name != null && name.toLowerCase(Locale.US).endsWith(".cbz");
    }

    /** DOCX documents are converted into an HTML reading preview. */
    static boolean isDocxName(String name) {
        return name != null && name.toLowerCase(Locale.US).endsWith(".docx");
    }

    /** HTML documents open in the WebView preview. */
    static boolean isHtmlName(String name) {
        if (name == null) {
            return false;
        }
        String lower = name.toLowerCase(Locale.US);
        return lower.endsWith(".html") || lower.endsWith(".htm")
                || lower.endsWith(".xhtml");
    }

    /** Rich Text Format documents are converted into an HTML reading preview. */
    static boolean isRtfName(String name) {
        return name != null && name.toLowerCase(Locale.US).endsWith(".rtf");
    }

    /** In-app notes use the .note extension but contain Markdown. */
    static boolean isNoteName(String name) {
        return name != null && name.toLowerCase(Locale.US).endsWith(".note");
    }

    /** todo.txt, done.txt, *.todo.txt, *.todotxt and *.todo open as task lists. */
    static boolean isTodoName(String name) {
        if (name == null) {
            return false;
        }
        String lower = name.toLowerCase(Locale.US);
        return lower.equals("todo.txt") || lower.equals("done.txt")
                || lower.endsWith(".todo.txt") || lower.endsWith(".todotxt")
                || lower.endsWith(".todo");
    }
}
