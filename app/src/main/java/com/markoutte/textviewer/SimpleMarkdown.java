package com.markoutte.textviewer;

import android.os.Build;
import android.text.Html;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Renders lightweight Markdown-like formatting in short RSS summary text. */
final class SimpleMarkdown {
    private static final Pattern HEADING = Pattern.compile("^(#{1,6})\\s+(.+)$");
    private static final Pattern UL_ITEM = Pattern.compile("^[-*+]\\s+(.+)$");
    private static final Pattern OL_ITEM = Pattern.compile("^\\d+[.)]\\s+(.+)$");
    private static final Pattern QUOTE = Pattern.compile("^>\\s?(.*)$");
    private static final Pattern HORIZONTAL_RULE = Pattern.compile("^(?:-{3,}|\\*{3,}|_{3,})$");
    private static final Pattern LINK = Pattern.compile(
            "\\[([^\\]\\n]+)\\]\\(((?:https?://|mailto:)[^)\\s]+)\\)");

    private SimpleMarkdown() {
    }

    static CharSequence format(CharSequence source) {
        if (source == null) return "";
        String text = source.toString().replace("\r\n", "\n").replace('\r', '\n');
        if (text.trim().isEmpty()) return "";
        try {
            String html = toHtml(text);
            if (Build.VERSION.SDK_INT >= 24) {
                return Html.fromHtml(html, Html.FROM_HTML_MODE_LEGACY);
            }
            //noinspection deprecation
            return Html.fromHtml(html);
        } catch (Exception ignored) {
            return source;
        }
    }

    private static String toHtml(String text) {
        String[] lines = text.split("\n", -1);
        StringBuilder out = new StringBuilder(text.length() + 64);
        StringBuilder paragraph = new StringBuilder();
        StringBuilder quote = new StringBuilder();
        StringBuilder code = new StringBuilder();
        char openList = 0;
        boolean inCode = false;
        for (String rawLine : lines) {
            String line = rawLine == null ? "" : rawLine;
            String trimmed = line.trim();
            if (inCode) {
                if (trimmed.startsWith("```")) {
                    appendCodeBlock(out, code);
                    code.setLength(0);
                    inCode = false;
                } else {
                    if (code.length() > 0) code.append('\n');
                    code.append(line);
                }
                continue;
            }
            if (trimmed.startsWith("```")) {
                flushParagraph(out, paragraph);
                flushQuote(out, quote);
                openList = closeList(out, openList);
                inCode = true;
                code.setLength(0);
                continue;
            }
            if (trimmed.isEmpty()) {
                flushParagraph(out, paragraph);
                flushQuote(out, quote);
                openList = closeList(out, openList);
                continue;
            }
            if (HORIZONTAL_RULE.matcher(trimmed).matches()) {
                flushParagraph(out, paragraph);
                flushQuote(out, quote);
                openList = closeList(out, openList);
                out.append("<hr>");
                continue;
            }
            Matcher heading = HEADING.matcher(trimmed);
            if (heading.matches()) {
                flushParagraph(out, paragraph);
                flushQuote(out, quote);
                openList = closeList(out, openList);
                int level = Math.min(6, heading.group(1).length());
                out.append("<h").append(level).append('>')
                        .append(inline(heading.group(2).trim()))
                        .append("</h").append(level).append('>');
                continue;
            }
            Matcher quoteMatcher = QUOTE.matcher(trimmed);
            if (quoteMatcher.matches()) {
                flushParagraph(out, paragraph);
                openList = closeList(out, openList);
                if (quote.length() > 0) quote.append("<br>");
                quote.append(inline(quoteMatcher.group(1).trim()));
                continue;
            }
            Matcher ul = UL_ITEM.matcher(trimmed);
            if (ul.matches()) {
                flushParagraph(out, paragraph);
                flushQuote(out, quote);
                if (openList != 'u') {
                    openList = closeList(out, openList);
                    out.append("<ul>");
                    openList = 'u';
                }
                out.append("<li>").append(inline(ul.group(1).trim())).append("</li>");
                continue;
            }
            Matcher ol = OL_ITEM.matcher(trimmed);
            if (ol.matches()) {
                flushParagraph(out, paragraph);
                flushQuote(out, quote);
                if (openList != 'o') {
                    openList = closeList(out, openList);
                    out.append("<ol>");
                    openList = 'o';
                }
                out.append("<li>").append(inline(ol.group(1).trim())).append("</li>");
                continue;
            }
            flushQuote(out, quote);
            openList = closeList(out, openList);
            if (paragraph.length() > 0) paragraph.append(' ');
            paragraph.append(trimmed);
        }
        if (inCode) appendCodeBlock(out, code);
        flushParagraph(out, paragraph);
        flushQuote(out, quote);
        closeList(out, openList);
        if (out.length() >= 4 && out.subSequence(out.length() - 4, out.length())
                .toString().equals("<br>")) {
            out.setLength(out.length() - 4);
        }
        return out.toString();
    }

    private static void appendCodeBlock(StringBuilder out, StringBuilder code) {
        out.append("<pre><code>").append(escapeHtml(code.toString()))
                .append("</code></pre>");
    }

    private static void flushParagraph(StringBuilder out, StringBuilder paragraph) {
        if (paragraph.length() == 0) return;
        if (out.length() > 0) out.append("<br>");
        out.append(inline(paragraph.toString()));
        paragraph.setLength(0);
    }

    private static void flushQuote(StringBuilder out, StringBuilder quote) {
        if (quote.length() == 0) return;
        if (out.length() > 0) out.append("<br>");
        out.append("<blockquote>").append(quote).append("</blockquote>");
        quote.setLength(0);
    }

    private static char closeList(StringBuilder out, char openList) {
        if (openList == 'u') out.append("</ul>");
        else if (openList == 'o') out.append("</ol>");
        return 0;
    }

    private static String inline(String input) {
        String text = input == null ? "" : input.replace("\u0001", "");
        text = escapeHtml(text);
        List<String> codeSpans = new ArrayList<>();
        Matcher codeMatcher = Pattern.compile("`([^`\\n]+)`").matcher(text);
        StringBuffer protectedCode = new StringBuffer();
        while (codeMatcher.find()) {
            int index = codeSpans.size();
            codeSpans.add(codeMatcher.group(1));
            codeMatcher.appendReplacement(protectedCode,
                    Matcher.quoteReplacement("\u0001" + index + "\u0001"));
        }
        codeMatcher.appendTail(protectedCode);
        text = protectedCode.toString();

        text = replace(text, Pattern.compile("(\\*\\*\\*|___)(.+?)\\1"),
                "<b><i>%s</i></b>", 2);
        text = replace(text, Pattern.compile("(\\*\\*|__)(.+?)\\1"),
                "<b>%s</b>", 2);
        text = replace(text, Pattern.compile("(?<!\\*)\\*([^*\\n]+)\\*(?!\\*)"),
                "<i>%s</i>", 1);
        text = replace(text, Pattern.compile("(?<!\\w)_([^_\\n]+)_(?!\\w)"),
                "<i>%s</i>", 1);
        text = replace(text, Pattern.compile("~~(.+?)~~"), "<s>%s</s>", 1);
        text = replaceLinks(text);

        for (int i = 0; i < codeSpans.size(); i++) {
            text = text.replace("\u0001" + i + "\u0001",
                    "<code>" + codeSpans.get(i) + "</code>");
        }
        return text;
    }

    private static String replace(String input, Pattern pattern, String template, int group) {
        Matcher matcher = pattern.matcher(input);
        StringBuffer out = new StringBuffer();
        while (matcher.find()) {
            String value = matcher.group(group) == null ? "" : matcher.group(group);
            String replacement = template.contains("%s")
                    ? template.replace("%s", value) : template;
            matcher.appendReplacement(out, Matcher.quoteReplacement(replacement));
        }
        matcher.appendTail(out);
        return out.toString();
    }

    private static String replaceLinks(String input) {
        Matcher matcher = LINK.matcher(input);
        StringBuffer out = new StringBuffer();
        while (matcher.find()) {
            String label = matcher.group(1);
            String url = matcher.group(2);
            matcher.appendReplacement(out, Matcher.quoteReplacement(
                    "<a href=\"" + url + "\">" + label + "</a>"));
        }
        matcher.appendTail(out);
        return out.toString();
    }

    private static String escapeHtml(String value) {
        StringBuilder out = new StringBuilder(value.length() + 16);
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '&':
                    out.append("&amp;");
                    break;
                case '<':
                    out.append("&lt;");
                    break;
                case '>':
                    out.append("&gt;");
                    break;
                case '"':
                    out.append("&quot;");
                    break;
                default:
                    out.append(c);
                    break;
            }
        }
        return out.toString();
    }
}
