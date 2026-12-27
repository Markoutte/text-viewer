package com.markoutte.textviewer;

import android.util.Xml;

import org.xmlpull.v1.XmlPullParser;

import java.io.StringReader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** Stores one source/translation pair in XLIFF 1.2. */
final class TranslationNote {
    private static final List<String> LANGUAGE_CODES = Arrays.asList(
            "ru", "en", "zh");

    final String sourceLanguage;
    final String targetLanguage;
    final String sourceText;
    final String targetText;

    TranslationNote(String sourceLanguage, String targetLanguage,
                    String sourceText, String targetText) {
        this.sourceLanguage = normalizeLanguage(sourceLanguage, "en");
        this.targetLanguage = normalizeLanguage(targetLanguage, "ru");
        this.sourceText = sourceText == null ? "" : sourceText;
        this.targetText = targetText == null ? "" : targetText;
    }

    static List<String> languageCodes() {
        return new ArrayList<>(LANGUAGE_CODES);
    }

    static String defaultSourceLanguage() {
        String language = normalizeLanguage(Locale.getDefault().getLanguage(), "en");
        return language.isEmpty() ? "en" : language;
    }

    static String defaultTargetLanguage(String sourceLanguage) {
        String source = normalizeLanguage(sourceLanguage, "en");
        if ("en".equals(source)) return "ru";
        if ("ru".equals(source)) return "en";
        return "en";
    }

    static String normalizeLanguage(String value, String fallback) {
        String raw = value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
        if (raw.equals("ru") || raw.equals("en") || raw.equals("zh")) return raw;
        String safeFallback = fallback == null ? "" : fallback.trim().toLowerCase(Locale.ROOT);
        if (safeFallback.equals("ru") || safeFallback.equals("en")
                || safeFallback.equals("zh")) {
            return safeFallback;
        }
        return "en";
    }

    static String languageName(String code) {
        String normalized = normalizeLanguage(code, "en");
        Locale display = Locale.getDefault();
        String name = Locale.forLanguageTag(normalized).getDisplayLanguage(display);
        if (name == null || name.trim().isEmpty()) {
            return normalized.toUpperCase(Locale.ROOT);
        }
        if (name.length() > 1) {
            name = Character.toUpperCase(name.charAt(0)) + name.substring(1);
        }
        return name;
    }

    static String countryFlag(String code) {
        switch (normalizeLanguage(code, "en")) {
            case "ru":
                return "\uD83C\uDDF7\uD83C\uDDFA";
            case "zh":
                return "\uD83C\uDDE8\uD83C\uDDF3";
            case "en":
            default:
                return "\uD83C\uDDEC\uD83C\uDDE7";
        }
    }

    static String languageLabel(String code) {
        return countryFlag(code) + " " + languageName(code);
    }

    static String modelLanguageName(String code) {
        String normalized = normalizeLanguage(code, "en");
        String name = Locale.forLanguageTag(normalized)
                .getDisplayLanguage(Locale.ENGLISH);
        if (name == null || name.trim().isEmpty()) return normalized;
        if (name.length() > 1) {
            name = Character.toUpperCase(name.charAt(0)) + name.substring(1);
        }
        return name;
    }

    static TranslationNote parse(String xml, String fallbackSource, String fallbackTarget) {
        String sourceLanguage = fallbackSource;
        String targetLanguage = fallbackTarget;
        StringBuilder source = new StringBuilder();
        StringBuilder target = new StringBuilder();
        try {
            XmlPullParser parser = Xml.newPullParser();
            parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false);
            parser.setInput(new StringReader(xml == null ? "" : xml));
            int event = parser.getEventType();
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG) {
                    String name = parser.getName();
                    if ("file".equals(name)) {
                        String sourceAttr = parser.getAttributeValue(null, "source-language");
                        if (sourceAttr == null) sourceAttr = parser.getAttributeValue(null, "srcLang");
                        if (sourceAttr != null && !sourceAttr.trim().isEmpty()) {
                            sourceLanguage = sourceAttr;
                        }
                        String targetAttr = parser.getAttributeValue(null, "target-language");
                        if (targetAttr == null) targetAttr = parser.getAttributeValue(null, "trgLang");
                        if (targetAttr != null && !targetAttr.trim().isEmpty()) {
                            targetLanguage = targetAttr;
                        }
                    } else if ("source".equals(name)) {
                        appendUnitPart(source, readElementText(parser));
                        event = parser.getEventType();
                        continue;
                    } else if ("target".equals(name)) {
                        appendUnitPart(target, readElementText(parser));
                        event = parser.getEventType();
                        continue;
                    }
                }
                event = parser.next();
            }
        } catch (Throwable ignored) {
            // Malformed XLIFF falls back to an empty pair with default languages.
        }
        return new TranslationNote(sourceLanguage, targetLanguage,
                source.toString(), target.toString());
    }

    private static void appendUnitPart(StringBuilder out, String value) {
        if (out.length() > 0) out.append('\n');
        out.append(value == null ? "" : value);
    }

    private static String readElementText(XmlPullParser parser) throws Exception {
        StringBuilder text = new StringBuilder();
        int depth = 1;
        while (depth > 0) {
            int event = parser.next();
            if (event == XmlPullParser.END_DOCUMENT) break;
            if (event == XmlPullParser.START_TAG) {
                depth++;
            } else if (event == XmlPullParser.END_TAG) {
                depth--;
            } else if (event == XmlPullParser.TEXT || event == XmlPullParser.CDSECT
                    || event == XmlPullParser.ENTITY_REF) {
                text.append(parser.getText());
            }
        }
        return text.toString();
    }

    static String serialize(String sourceLanguage, String targetLanguage,
                            String sourceText, String targetText) {
        String source = normalizeLanguage(sourceLanguage, "en");
        String target = normalizeLanguage(targetLanguage, "ru");
        StringBuilder xml = new StringBuilder(512);
        xml.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        xml.append("<xliff version=\"1.2\" xmlns=\"urn:oasis:names:tc:xliff:document:1.2\">\n");
        xml.append("  <file original=\"translation\" source-language=\"")
                .append(escapeAttribute(source))
                .append("\" target-language=\"")
                .append(escapeAttribute(target))
                .append("\" datatype=\"plaintext\">\n");
        xml.append("    <body>\n");
        xml.append("      <trans-unit id=\"1\" xml:space=\"preserve\">\n");
        xml.append("        <source>")
                .append(escapeText(sourceText))
                .append("</source>\n");
        xml.append("        <target>")
                .append(escapeText(targetText))
                .append("</target>\n");
        xml.append("      </trans-unit>\n");
        xml.append("    </body>\n");
        xml.append("  </file>\n");
        xml.append("</xliff>\n");
        return xml.toString();
    }

    private static String escapeText(String value) {
        if (value == null || value.isEmpty()) return "";
        StringBuilder out = new StringBuilder(value.length() + 32);
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '&') out.append("&amp;");
            else if (c == '<') out.append("&lt;");
            else if (c == '>') out.append("&gt;");
            else if (isValidXmlChar(c)) out.append(c);
        }
        return out.toString();
    }

    private static String escapeAttribute(String value) {
        if (value == null || value.isEmpty()) return "";
        StringBuilder out = new StringBuilder(value.length() + 16);
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '&') out.append("&amp;");
            else if (c == '<') out.append("&lt;");
            else if (c == '>') out.append("&gt;");
            else if (c == '"') out.append("&quot;");
            else if (c == '\'') out.append("&apos;");
            else if (isValidXmlChar(c)) out.append(c);
        }
        return out.toString();
    }

    private static boolean isValidXmlChar(char c) {
        return c == '\t' || c == '\n' || c == '\r' || c >= 0x20;
    }
}
