package com.markoutte.textviewer;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Finds remote resources referenced by HTML, Markdown and CSS content. */
final class ExternalReferences {

    private static final Pattern RESOURCE_SRC_PATTERN = Pattern.compile(
            "(?is)<\\s*[a-z][a-z0-9:-]*\\b[^>]*?\\bsrc\\s*=\\s*"
                    + "(?:\"([^\"]*)\"|'([^']*)'|([^\\s>]+))");
    private static final Pattern RESOURCE_LINK_HREF_PATTERN = Pattern.compile(
            "(?is)<\\s*link\\b[^>]*?\\bhref\\s*=\\s*"
                    + "(?:\"([^\"]*)\"|'([^']*)'|([^\\s>]+))");
    private static final Pattern RESOURCE_SRCSET_PATTERN = Pattern.compile(
            "(?is)<\\s*[a-z][a-z0-9:-]*\\b[^>]*?\\bsrcset\\s*=\\s*"
                    + "(?:\"([^\"]*)\"|'([^']*)')");
    private static final Pattern RESOURCE_POSTER_DATA_PATTERN = Pattern.compile(
            "(?is)<\\s*(?:video|object)\\b[^>]*?\\b(?:poster|data)\\s*=\\s*"
                    + "(?:\"([^\"]*)\"|'([^']*)'|([^\\s>]+))");
    private static final Pattern SRCSET_URL_PATTERN = Pattern.compile(
            "(?i)(?:https?:)?//[^\\s,'\"]+");
    private static final Pattern MARKDOWN_IMAGE_PATTERN = Pattern.compile(
            "!\\[[^\\]]*\\]\\(\\s*<?\\s*((?:https?:)?//[^\\s)>'\"`]+)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern MARKDOWN_REF_DEFINITION_PATTERN = Pattern.compile(
            "(?im)^\\s*\\[([^\\]\\r\\n]+)\\]:\\s*<?\\s*((?:https?:)?//[^\\s>]+)");
    private static final Pattern MARKDOWN_IMAGE_REF_PATTERN = Pattern.compile(
            "(?i)!\\[[^\\]]*\\]\\[([^\\]]*)\\]");
    private static final Pattern CSS_URL_PATTERN = Pattern.compile(
            "(?i)url\\(\\s*['\"]?\\s*((?:https?:)?//[^\\s)'\"`]+)");
    private static final Pattern CSS_IMPORT_STRING_PATTERN = Pattern.compile(
            "(?i)@import\\s+(?:\"((?:https?:)?//[^\"\\s]+)\""
                    + "|'((?:https?:)?//[^'\\s]+)')");

    private ExternalReferences() {
    }

    static boolean contains(String text) {
        return !extract(text).isEmpty();
    }

    static String normalizeUrl(String reference) {
        if (reference.startsWith("//")) return "https:" + reference;
        return reference;
    }

    static List<String> extract(String text) {
        List<String> references = new ArrayList<>();
        if (text == null || text.isEmpty()) return references;
        String lower = text.toLowerCase(Locale.US);
        if (!lower.contains("http://") && !lower.contains("https://")
                && !text.contains("//")) {
            return references;
        }
        Set<String> seen = new HashSet<>();
        Matcher matcher = RESOURCE_SRC_PATTERN.matcher(text);
        while (matcher.find()) {
            add(references, seen, firstMatchedGroup(matcher));
        }
        matcher = RESOURCE_LINK_HREF_PATTERN.matcher(text);
        while (matcher.find()) {
            add(references, seen, firstMatchedGroup(matcher));
        }
        matcher = RESOURCE_POSTER_DATA_PATTERN.matcher(text);
        while (matcher.find()) {
            add(references, seen, firstMatchedGroup(matcher));
        }
        matcher = RESOURCE_SRCSET_PATTERN.matcher(text);
        while (matcher.find()) {
            String srcset = firstMatchedGroup(matcher);
            if (srcset == null) continue;
            Matcher urlMatcher = SRCSET_URL_PATTERN.matcher(srcset);
            while (urlMatcher.find()) {
                add(references, seen, urlMatcher.group());
            }
        }
        matcher = MARKDOWN_IMAGE_PATTERN.matcher(text);
        while (matcher.find()) {
            add(references, seen, matcher.group(1));
        }
        matcher = CSS_URL_PATTERN.matcher(text);
        while (matcher.find()) {
            add(references, seen, matcher.group(1));
        }
        matcher = CSS_IMPORT_STRING_PATTERN.matcher(text);
        while (matcher.find()) {
            add(references, seen, firstMatchedGroup(matcher));
        }
        Map<String, String> definitions = new HashMap<>();
        matcher = MARKDOWN_REF_DEFINITION_PATTERN.matcher(text);
        while (matcher.find()) {
            definitions.put(matcher.group(1).trim().toLowerCase(Locale.US),
                    matcher.group(2));
        }
        if (!definitions.isEmpty()) {
            matcher = MARKDOWN_IMAGE_REF_PATTERN.matcher(text);
            while (matcher.find()) {
                String id = matcher.group(1) == null
                        ? "" : matcher.group(1).trim().toLowerCase(Locale.US);
                if (!id.isEmpty()) {
                    add(references, seen, definitions.get(id));
                }
            }
        }
        return references;
    }

    private static void add(List<String> references, Set<String> seen, String rawValue) {
        if (rawValue == null) return;
        String value = rawValue.trim();
        String lower = value.toLowerCase(Locale.US);
        if (!lower.startsWith("http://") && !lower.startsWith("https://")
                && !value.startsWith("//")) {
            return;
        }
        while (value.endsWith(".") || value.endsWith(",") || value.endsWith(";")) {
            value = value.substring(0, value.length() - 1);
        }
        if (!value.isEmpty() && seen.add(value)) {
            references.add(value);
        }
    }

    private static String firstMatchedGroup(Matcher matcher) {
        for (int i = 1; i <= matcher.groupCount(); i++) {
            String value = matcher.group(i);
            if (value != null && !value.trim().isEmpty()) return value;
        }
        return null;
    }
}
