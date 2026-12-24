package com.markoutte.textviewer;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Pure Markdown source transforms used by the viewer's format toolbar. */
final class MarkdownSourceFormatter {

    static final class Edit {
        final int replaceStart;
        final int replaceEnd;
        final String replacement;
        final int selectionStart;
        final int selectionEnd;

        Edit(int replaceStart, int replaceEnd, String replacement,
             int selectionStart, int selectionEnd) {
            this.replaceStart = replaceStart;
            this.replaceEnd = replaceEnd;
            this.replacement = replacement;
            this.selectionStart = selectionStart;
            this.selectionEnd = selectionEnd;
        }
    }

    private static final class LineChange {
        final String text;
        final int oldPrefixLen;
        final int newPrefixLen;

        LineChange(String text, int oldPrefixLen, int newPrefixLen) {
            this.text = text;
            this.oldPrefixLen = oldPrefixLen;
            this.newPrefixLen = newPrefixLen;
        }
    }

    private interface LineTransform {
        LineChange apply(String line, int index, int lineCount);
    }

    private static final class ParsedPrefix {
        final String indent;
        final String body;
        final int prefixLen;

        ParsedPrefix(String indent, String body, int prefixLen) {
            this.indent = indent;
            this.body = body;
            this.prefixLen = prefixLen;
        }
    }

    private static final Pattern TASK_PREFIX = Pattern.compile(
            "^[-*+]\\s+\\[[ xX]\\](?:\\s+|$)");
    private static final Pattern BULLET_PREFIX = Pattern.compile("^[-*+]\\s+");
    private static final Pattern NUMBERED_PREFIX = Pattern.compile("^\\d+[.)]\\s+");
    private static final Pattern QUOTE_PREFIX = Pattern.compile("^>[ \\t]?");
    private static final Pattern HEADING_PREFIX = Pattern.compile("^#{1,6}(?:[ \\t]+|$)");
    private static final Pattern HEADING_AT_LINE = Pattern.compile(
            "^[ \\t]{0,3}(#{1,6})(?:[ \\t]|$)");
    private static final Pattern STYLE_ATTRIBUTE = Pattern.compile(
            "(?i)\\bstyle\\s*=\\s*\"([^\"]*)\"");
    private static final Pattern EDITOR_TASK_LINE = Pattern.compile(
            "^([ \\t]*(?:>[ \\t]*)*(?:[-+*]|\\d+[.)])[ \\t]+\\[)"
                    + "([ xX])(\\])([ \\t]?)");

    private MarkdownSourceFormatter() {
    }

    static Edit inline(String source, int selectionStart, int selectionEnd,
                       String marker) {
        if (source == null) source = "";
        if (marker == null || marker.isEmpty()) return null;
        int length = source.length();
        int start = clamp(selectionStart, 0, length);
        int end = clamp(selectionEnd, 0, length);
        if (start > end) {
            int swap = start;
            start = end;
            end = swap;
        }
        int markerLength = marker.length();
        char markerChar = marker.charAt(0);
        boolean uniform = true;
        for (int i = 1; i < markerLength; i++) {
            if (marker.charAt(i) != markerChar) {
                uniform = false;
                break;
            }
        }

        if (start >= markerLength && end + markerLength <= length
                && source.regionMatches(start - markerLength, marker, 0, markerLength)
                && source.regionMatches(end, marker, 0, markerLength)
                && (!uniform || (boundaryOk(source, start - markerLength - 1, markerChar)
                && boundaryOk(source, end + markerLength, markerChar)))) {
            int open = start - markerLength;
            String inner = source.substring(start, end);
            int replaceEnd = end + markerLength;
            return new Edit(open, replaceEnd, inner, open, open + inner.length());
        }

        if (end - start >= markerLength * 2
                && source.regionMatches(start, marker, 0, markerLength)
                && source.regionMatches(end - markerLength, marker, 0, markerLength)
                && (!uniform || (boundaryOk(source, start - 1, markerChar)
                && boundaryOk(source, end, markerChar)))) {
            String inner = source.substring(start + markerLength,
                    end - markerLength);
            return new Edit(start, end, inner, start, start + inner.length());
        }

        String selected = source.substring(start, end);
        String replacement = marker + selected + marker;
        int innerStart = start + markerLength;
        return new Edit(start, end, replacement, innerStart, innerStart + selected.length());
    }

    private static boolean boundaryOk(String source, int markerEdge, char markerChar) {
        if (markerEdge < 0 || markerEdge >= source.length()) return true;
        return source.charAt(markerEdge) != markerChar;
    }

    static Edit heading(String source, int selectionStart, int selectionEnd, int level) {
        if (source == null) source = "";
        level = Math.max(0, Math.min(6, level));
        final int targetLevel = level;
        return applyLineTransform(source, selectionStart, selectionEnd,
                (line, index, count) -> {
                    boolean empty = line.trim().isEmpty();
                    if (targetLevel == 0) {
                        int indentEnd = indentEnd(line);
                        ParsedPrefix prefix = splitHeadingOnly(line, indentEnd);
                        if (prefix == null) {
                            return new LineChange(line, 0, 0);
                        }
                        String replacement = line.substring(0, indentEnd)
                                + prefix.body;
                        return new LineChange(replacement, prefix.prefixLen,
                                indentEnd);
                    }
                    ParsedPrefix parsed = splitBlockPrefixes(line);
                    String hashes = repeat('#', targetLevel);
                    String replacement = parsed.indent + hashes + " "
                            + (empty ? "" : parsed.body);
                    int newPrefixLen = parsed.indent.length() + hashes.length() + 1;
                    return new LineChange(replacement, parsed.prefixLen, newPrefixLen);
                });
    }

    static Edit lineStyle(String source, int selectionStart, int selectionEnd,
                          String kind) {
        if (source == null) source = "";
        int length = source.length();
        int start = clamp(selectionStart, 0, length);
        int end = clamp(selectionEnd, 0, length);
        if (start > end) {
            int swap = start;
            start = end;
            end = swap;
        }
        int[] range = blockRange(source, start, end);
        String[] lines = source.substring(range[0], range[1]).split("\n", -1);
        boolean anyNonEmpty = false;
        boolean allHave = true;
        for (String line : lines) {
            if (line.trim().isEmpty()) continue;
            anyNonEmpty = true;
            if (!hasLinePrefix(line, kind)) {
                allHave = false;
                break;
            }
        }
        final boolean removing = anyNonEmpty && allHave;
        final int[] counter = {1};
        final boolean skipBlankLines = lines.length > 1 && anyNonEmpty;
        return applyLineTransform(source, selectionStart, selectionEnd,
                (line, index, count) -> {
                    if (removing) {
                        if (!hasLinePrefix(line, kind)) {
                            return new LineChange(line, 0, 0);
                        }
                        int indent = indentEnd(line);
                        String body = line.substring(indent);
                        Pattern pattern = prefixPattern(kind);
                        Matcher matcher = pattern == null ? null : pattern.matcher(body);
                        if (matcher == null || !matcher.find()) {
                            return new LineChange(line, 0, 0);
                        }
                        int removed = matcher.end();
                        String replacement = line.substring(0, indent)
                                + body.substring(removed);
                        return new LineChange(replacement, indent + removed, indent);
                    }
                    if (skipBlankLines && line.trim().isEmpty()) {
                        return new LineChange(line, 0, 0);
                    }
                    ParsedPrefix parsed = splitBlockPrefixes(line);
                    String marker;
                    if ("numbered".equals(kind)) {
                        marker = (counter[0]++) + ". ";
                    } else if ("todo".equals(kind)) {
                        marker = "- [ ] ";
                    } else if ("quote".equals(kind)) {
                        marker = "> ";
                    } else {
                        marker = "- ";
                    }
                    String replacement = parsed.indent + marker + parsed.body;
                    int newPrefixLen = parsed.indent.length() + marker.length();
                    return new LineChange(replacement, parsed.prefixLen, newPrefixLen);
                });
    }

    static Edit codeBlock(String source, int selectionStart, int selectionEnd) {
        if (source == null) source = "";
        int length = source.length();
        int start = clamp(selectionStart, 0, length);
        int end = clamp(selectionEnd, 0, length);
        if (start > end) {
            int swap = start;
            start = end;
            end = swap;
        }
        String selected = source.substring(start, end);
        String before = start > 0 && source.charAt(start - 1) != '\n' ? "\n" : "";
        String after = end < length && source.charAt(end) != '\n' ? "\n" : "";
        String prefix = before + "```\n";
        String suffix;
        if (selected.isEmpty()) {
            suffix = "\n```" + after;
        } else {
            suffix = (selected.endsWith("\n") ? "" : "\n") + "```" + after;
        }
        String replacement = prefix + selected + suffix;
        int innerStart = start + before.length() + 4;
        int innerEnd = selected.isEmpty() ? innerStart : innerStart + selected.length();
        return new Edit(start, end, replacement, innerStart, innerEnd);
    }

    static Edit table(String source, int selectionStart, int selectionEnd) {
        if (source == null) source = "";
        int length = source.length();
        int start = clamp(selectionStart, 0, length);
        int end = clamp(selectionEnd, 0, length);
        if (start > end) {
            int swap = start;
            start = end;
            end = swap;
        }
        String before = start > 0 && source.charAt(start - 1) != '\n' ? "\n" : "";
        String after = end < length && source.charAt(end) != '\n' ? "\n" : "";
        String table = "|  |  |  |\n| --- | --- | --- |\n|  |  |  |\n|  |  |  |";
        String replacement = before + table + after;
        int caret = start + before.length() + 2;
        return new Edit(start, end, replacement, caret, caret);
    }

    static Edit link(String source, int selectionStart, int selectionEnd, String url) {
        if (source == null) source = "";
        String cleanUrl = url == null ? "" : url.trim();
        if (cleanUrl.isEmpty()) return null;
        int length = source.length();
        int start = clamp(selectionStart, 0, length);
        int end = clamp(selectionEnd, 0, length);
        if (start > end) {
            int swap = start;
            start = end;
            end = swap;
        }
        String label = source.substring(start, end).trim();
        if (label.isEmpty()) label = cleanUrl;
        String replacement = "[" + label + "](" + cleanUrl + ")";
        int caret = start + replacement.length();
        return new Edit(start, end, replacement, caret, caret);
    }

    static Edit inlineStyle(String source, int selectionStart, int selectionEnd,
                            String property, String color) {
        if (source == null) source = "";
        if (!"color".equals(property) && !"background-color".equals(property)) return null;
        String cssColor = color == null ? null : color.trim();
        if (cssColor != null && cssColor.isEmpty()) cssColor = null;
        if (cssColor != null && !cssColor.matches("#[0-9A-Fa-f]{6}")) return null;
        int length = source.length();
        int start = clamp(selectionStart, 0, length);
        int end = clamp(selectionEnd, 0, length);
        if (start > end) {
            int swap = start;
            start = end;
            end = swap;
        }
        int openStart = -1;
        int closeEnd = -1;
        if (start > 0 && end < length) {
            int candidate = source.lastIndexOf("<span", start - 1);
            if (candidate >= 0) {
                int tagEnd = source.indexOf('>', candidate);
                if (tagEnd == start - 1) {
                    String tag = source.substring(candidate, start);
                    String lower = tag.toLowerCase(Locale.ROOT);
                    if (lower.startsWith("<span") && (lower.length() == 5
                            || Character.isWhitespace(lower.charAt(5)))) {
                        if (source.regionMatches(true, end, "</span>", 0, 7)) {
                            openStart = candidate;
                            closeEnd = end + 7;
                        }
                    }
                }
            }
        }
        if (openStart >= 0) {
            String open = source.substring(openStart, start);
            String inner = source.substring(start, end);
            Matcher styleMatcher = STYLE_ATTRIBUTE.matcher(open);
            boolean hasStyle = styleMatcher.find();
            String style = hasStyle ? styleMatcher.group(1) : "";
            String updated = updateStyle(style, property, cssColor);
            if (updated.isEmpty()) {
                return new Edit(openStart, closeEnd, inner,
                        openStart, openStart + inner.length());
            }
            String newOpen;
            if (hasStyle) {
                newOpen = open.substring(0, styleMatcher.start(1)) + updated
                        + open.substring(styleMatcher.end(1));
            } else {
                int insertAt = open.length() - 1;
                newOpen = open.substring(0, insertAt) + " style=\"" + updated + "\""
                        + open.substring(insertAt);
            }
            if (newOpen.equals(open)) {
                return new Edit(openStart, closeEnd, source.substring(openStart, closeEnd),
                        start, end);
            }
            String replacement = newOpen + inner + "</span>";
            int innerStart = openStart + newOpen.length();
            return new Edit(openStart, closeEnd, replacement,
                    innerStart, innerStart + inner.length());
        }
        if (cssColor == null) return null;
        String open = "<span style=\"" + property + ":" + cssColor + "\">";
        String selected = source.substring(start, end);
        String replacement = open + selected + "</span>";
        int innerStart = start + open.length();
        return new Edit(start, end, replacement, innerStart, innerStart + selected.length());
    }

    private static String updateStyle(String style, String property, String color) {
        List<String> kept = new ArrayList<>();
        boolean replaced = false;
        if (style != null) {
            for (String part : style.split(";")) {
                String trimmed = part.trim();
                if (trimmed.isEmpty()) continue;
                int colon = trimmed.indexOf(':');
                String name = colon >= 0
                        ? trimmed.substring(0, colon).trim().toLowerCase(Locale.ROOT) : "";
                if (property.equals(name)) {
                    if (color != null && !replaced) {
                        kept.add(property + ":" + color);
                        replaced = true;
                    }
                    continue;
                }
                kept.add(trimmed);
            }
        }
        if (color != null && !replaced) kept.add(property + ":" + color);
        return String.join(";", kept);
    }

    /** Handles Enter inside a Markdown task-list item in the source editor. */
    static Edit enterTaskLine(String source, int cursor) {
        if (source == null) return null;
        int length = source.length();
        int position = clamp(cursor, 0, length);
        int lineStart = position == 0 ? 0
                : source.lastIndexOf('\n', position - 1) + 1;
        int lineEnd = source.indexOf('\n', position);
        if (lineEnd < 0) lineEnd = length;
        String line = source.substring(lineStart, lineEnd);
        Matcher matcher = EDITOR_TASK_LINE.matcher(line);
        if (!matcher.find()) return null;
        String content = line.substring(matcher.end());
        if (content.trim().isEmpty()) {
            return new Edit(lineStart, lineEnd, "", lineStart, lineStart);
        }
        String newMarker = matcher.group(1) + " " + matcher.group(3) + " ";
        int markerEnd = lineStart + matcher.end();
        int insertPosition = Math.min(lineEnd, Math.max(position, markerEnd));
        String insertion = "\n" + newMarker;
        int newCursor = insertPosition + insertion.length();
        return new Edit(insertPosition, insertPosition, insertion, newCursor, newCursor);
    }

    static int headingLevelAt(String source, int offset) {
        if (source == null || source.isEmpty()) return 0;
        int position = clamp(offset, 0, source.length());
        int lineStart = source.lastIndexOf('\n', Math.max(0, position - 1)) + 1;
        if (position == 0) lineStart = 0;
        int lineEnd = source.indexOf('\n', position);
        if (lineEnd < 0) lineEnd = source.length();
        String line = source.substring(lineStart, lineEnd);
        Matcher matcher = HEADING_AT_LINE.matcher(line);
        return matcher.find() ? matcher.group(1).length() : 0;
    }

    private static Edit applyLineTransform(String source, int selectionStart,
                                           int selectionEnd, LineTransform transform) {
        int length = source.length();
        int start = clamp(selectionStart, 0, length);
        int end = clamp(selectionEnd, 0, length);
        if (start > end) {
            int swap = start;
            start = end;
            end = swap;
        }
        int[] range = blockRange(source, start, end);
        int blockStart = range[0];
        int blockEnd = range[1];
        String[] lines = source.substring(blockStart, blockEnd).split("\n", -1);
        int count = lines.length;
        int[] oldStarts = new int[count];
        int[] oldEnds = new int[count];
        int[] newStarts = new int[count];
        int[] newEnds = new int[count];
        int[] oldPrefixLens = new int[count];
        int[] newPrefixLens = new int[count];
        StringBuilder builder = new StringBuilder(blockEnd - blockStart + 32);
        int oldOffset = 0;
        for (int i = 0; i < count; i++) {
            String line = lines[i];
            oldStarts[i] = blockStart + oldOffset;
            oldEnds[i] = oldStarts[i] + line.length();
            oldOffset += line.length() + (i < count - 1 ? 1 : 0);
            LineChange change = transform.apply(line, i, count);
            newStarts[i] = blockStart + builder.length();
            builder.append(change.text);
            newEnds[i] = blockStart + builder.length();
            oldPrefixLens[i] = change.oldPrefixLen;
            newPrefixLens[i] = change.newPrefixLen;
            if (i < count - 1) builder.append('\n');
        }
        String replacement = builder.toString();
        int newBlockEnd = blockStart + replacement.length();
        int mappedStart = mapOffset(start, blockStart, blockEnd, newBlockEnd,
                oldStarts, oldEnds, newStarts, newPrefixLens, oldPrefixLens);
        int mappedEnd = mapOffset(end, blockStart, blockEnd, newBlockEnd,
                oldStarts, oldEnds, newStarts, newPrefixLens, oldPrefixLens);
        return new Edit(blockStart, blockEnd, replacement, mappedStart, mappedEnd);
    }

    private static int mapOffset(int offset, int blockStart, int blockEnd,
                                 int newBlockEnd, int[] oldStarts, int[] oldEnds,
                                 int[] newStarts, int[] newPrefixLens,
                                 int[] oldPrefixLens) {
        for (int i = 0; i < oldStarts.length; i++) {
            if (offset >= oldStarts[i] && offset <= oldEnds[i]) {
                int within = offset - oldStarts[i];
                int newWithin;
                if (within < oldPrefixLens[i]) {
                    newWithin = Math.min(within, newPrefixLens[i]);
                } else {
                    newWithin = within - oldPrefixLens[i] + newPrefixLens[i];
                }
                return newStarts[i] + newWithin;
            }
        }
        if (offset < blockStart) return offset;
        return newBlockEnd + (offset - blockEnd);
    }

    private static int[] blockRange(String source, int selectionStart, int selectionEnd) {
        int length = source.length();
        int blockStart = selectionStart;
        while (blockStart > 0 && source.charAt(blockStart - 1) != '\n') {
            blockStart--;
        }
        int blockEnd = selectionEnd;
        if (blockEnd > blockStart && blockEnd <= length
                && source.charAt(blockEnd - 1) == '\n') {
            blockEnd--;
        }
        while (blockEnd < length && source.charAt(blockEnd) != '\n') {
            blockEnd++;
        }
        return new int[]{blockStart, blockEnd};
    }

    private static ParsedPrefix splitBlockPrefixes(String line) {
        int indent = indentEnd(line);
        String rest = line.substring(indent);
        int removed = 0;
        while (true) {
            Matcher matcher = TASK_PREFIX.matcher(rest);
            if (!matcher.find()) {
                matcher = HEADING_PREFIX.matcher(rest);
                if (!matcher.find()) {
                    matcher = QUOTE_PREFIX.matcher(rest);
                    if (!matcher.find()) {
                        matcher = BULLET_PREFIX.matcher(rest);
                        if (!matcher.find()) {
                            matcher = NUMBERED_PREFIX.matcher(rest);
                            if (!matcher.find()) break;
                        }
                    }
                }
            }
            int matched = matcher.end();
            if (matched <= 0) break;
            removed += matched;
            rest = rest.substring(matched);
        }
        return new ParsedPrefix(line.substring(0, indent), rest, indent + removed);
    }

    private static ParsedPrefix splitHeadingOnly(String line, int indent) {
        String rest = line.substring(indent);
        Matcher matcher = HEADING_PREFIX.matcher(rest);
        if (!matcher.find()) return null;
        int removed = matcher.end();
        return new ParsedPrefix(line.substring(0, indent), rest.substring(removed),
                indent + removed);
    }

    private static int indentEnd(String line) {
        int index = 0;
        while (index < line.length()) {
            char c = line.charAt(index);
            if (c != ' ' && c != '\t') break;
            index++;
        }
        return index;
    }

    private static boolean hasLinePrefix(String line, String kind) {
        int indent = indentEnd(line);
        String body = line.substring(indent);
        if ("todo".equals(kind)) return TASK_PREFIX.matcher(body).find();
        if ("bullet".equals(kind)) {
            if (!BULLET_PREFIX.matcher(body).find()) return false;
            return !TASK_PREFIX.matcher(body).find();
        }
        if ("numbered".equals(kind)) return NUMBERED_PREFIX.matcher(body).find();
        if ("quote".equals(kind)) return QUOTE_PREFIX.matcher(body).find();
        return false;
    }

    private static Pattern prefixPattern(String kind) {
        if ("todo".equals(kind)) return TASK_PREFIX;
        if ("bullet".equals(kind)) return BULLET_PREFIX;
        if ("numbered".equals(kind)) return NUMBERED_PREFIX;
        if ("quote".equals(kind)) return QUOTE_PREFIX;
        return null;
    }

    private static String repeat(char c, int count) {
        StringBuilder builder = new StringBuilder(count);
        for (int i = 0; i < count; i++) builder.append(c);
        return builder.toString();
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}
