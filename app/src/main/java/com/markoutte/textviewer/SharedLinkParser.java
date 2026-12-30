package com.markoutte.textviewer;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Extracts an http(s) URL from text shared into the app. */
final class SharedLinkParser {

    private static final Pattern URL_PATTERN = Pattern.compile(
            "(?i)https?://[^\\s<>\"']+");

    private SharedLinkParser() {
    }

    static String extractHttpUrl(String text) {
        if (text == null || text.trim().isEmpty()) return "";
        Matcher matcher = URL_PATTERN.matcher(text);
        while (matcher.find()) {
            String candidate = trimTrailingPunctuation(matcher.group());
            String normalized = RssStore.normalizeUrl(candidate);
            if (!normalized.isEmpty()) return normalized;
        }
        return "";
    }

    private static String trimTrailingPunctuation(String value) {
        if (value == null) return "";
        String result = value.trim();
        while (!result.isEmpty()) {
            char last = result.charAt(result.length() - 1);
            if (last == ')' || last == ']' || last == '}') {
                char open = last == ')' ? '(' : last == ']' ? '[' : '{';
                int opens = 0;
                int closes = 0;
                for (int i = 0; i < result.length(); i++) {
                    if (result.charAt(i) == open) opens++;
                    else if (result.charAt(i) == last) closes++;
                }
                if (opens >= closes) break;
            }
            if (last == '.' || last == ',' || last == ';' || last == ':' || last == '!'
                    || last == '?' || last == ')' || last == ']' || last == '}'
                    || last == '"' || last == '\'' || last == '»' || last == '”'
                    || last == '’') {
                result = result.substring(0, result.length() - 1);
            } else {
                break;
            }
        }
        return result;
    }
}
