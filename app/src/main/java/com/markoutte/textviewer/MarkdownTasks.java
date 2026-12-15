package com.markoutte.textviewer;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Finds and toggles GFM task-list markers in Markdown source text. */
final class MarkdownTasks {

    private static final Pattern TASK = Pattern.compile(
            "^(\\s*(?:>\\s*)*(?:[-+*]|\\d+[.)])\\s+\\[)([ xX])(\\])");

    private MarkdownTasks() {
    }

    /**
     * Returns the absolute offset of the space/x character inside brackets on the
     * requested zero-based line, or -1 when that line is not a task-list item.
     */
    static int stateOffset(String text, int lineIndex) {
        if (text == null || lineIndex < 0) return -1;
        int start = 0;
        int currentLine = 0;
        while (currentLine < lineIndex) {
            int newline = text.indexOf('\n', start);
            if (newline < 0) return -1;
            start = newline + 1;
            currentLine++;
        }
        int end = text.indexOf('\n', start);
        if (end < 0) end = text.length();
        if (start >= end) return -1;
        String line = text.substring(start, end);
        Matcher matcher = TASK.matcher(line);
        if (!matcher.find()) return -1;
        return start + matcher.start(2);
    }

    /** True when the offset points at the space/x marker of a task item. */
    static boolean isTaskStateOffset(String text, int offset) {
        if (text == null || offset < 0 || offset >= text.length()) return false;
        int lineStart = text.lastIndexOf('\n', offset - 1) + 1;
        int lineEnd = text.indexOf('\n', offset);
        if (lineEnd < 0) lineEnd = text.length();
        if (lineStart >= lineEnd) return false;
        Matcher matcher = TASK.matcher(text.substring(lineStart, lineEnd));
        return matcher.find() && lineStart + matcher.start(2) == offset;
    }

    static boolean isChecked(CharSequence text, int offset) {
        if (text == null || offset < 0 || offset >= text.length()) return false;
        char c = text.charAt(offset);
        return c == 'x' || c == 'X';
    }
}
