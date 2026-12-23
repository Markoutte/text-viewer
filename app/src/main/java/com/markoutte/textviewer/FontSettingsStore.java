package com.markoutte.textviewer;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.HashMap;
import java.util.Map;

/** Holds and persists per-document reading font preferences. */
final class FontSettingsStore {

    static final String KEY_FONT_SIZE = "font_size";
    static final String KEY_FONT_FAMILY = "font_family";
    static final String KEY_LINE_SPACING = "line_spacing";
    static final String KEY_PAGE_MARGIN = "page_margin";
    static final String KEY_FONT_SETTINGS_VERSION = "font_settings_version";
    static final int FONT_SETTINGS_VERSION = 3;
    static final String FONT_PREFS = "document_font_settings";
    static final String MARKDOWN_FONT_PREFIX = "markdown:";
    static final String DOC_FONT_SIZE = "font_size";
    static final String DOC_FONT_FAMILY = "font_family";
    static final String DOC_LINE_SPACING = "line_spacing";
    static final String DOC_PAGE_MARGIN = "page_margin";
    static final int DEFAULT_FONT_SIZE = 15;
    static final int MIN_FONT_SIZE = 9;
    static final int MAX_FONT_SIZE = 32;
    static final int DEFAULT_LINE_SPACING = 0;
    static final int BASE_LINE_SPACING = 150;
    static final int MIN_LINE_SPACING = 100;
    static final int MAX_LINE_SPACING = 250;
    static final int LINE_SPACING_STEP = 10;
    static final int DEFAULT_PAGE_MARGIN = 0;
    static final int BASE_PAGE_MARGIN = 24;
    static final int MIN_PAGE_MARGIN = 8;
    static final int MAX_PAGE_MARGIN = 64;
    static final int PAGE_MARGIN_STEP = 8;
    static final String FONT_FAMILY_DEFAULT = "default";

    interface Host {
        boolean isEditing();
        boolean isMarkdownDocument();
        String commentKey();
    }

    private final Context context;
    private final Host host;
    private float fontSize = DEFAULT_FONT_SIZE;
    private String fontFamily = FONT_FAMILY_DEFAULT;
    private int lineSpacingPercent = DEFAULT_LINE_SPACING;
    private int pageMarginDp = DEFAULT_PAGE_MARGIN;

    FontSettingsStore(Context context, Host host) {
        this.context = context;
        this.host = host;
    }

    float fontSize() {
        return fontSize;
    }

    String fontFamily() {
        return fontFamily;
    }

    int lineSpacingPercent() {
        return lineSpacingPercent;
    }

    int pageMarginDp() {
        return pageMarginDp;
    }

    void setFontSize(float value) {
        fontSize = value;
    }

    void setFontSizeValue(int value) {
        fontSize = clampFontSizeValue(value);
    }

    void setFontFamily(String value) {
        fontFamily = normalizeFontFamily(value);
    }

    void setLineSpacingValue(int value) {
        lineSpacingPercent = clampLineSpacingValue(value);
    }

    void setPageMarginValue(int value) {
        pageMarginDp = clampPageMarginValue(value);
    }

    void resetDefaults() {
        fontSize = DEFAULT_FONT_SIZE;
        fontFamily = FONT_FAMILY_DEFAULT;
        lineSpacingPercent = DEFAULT_LINE_SPACING;
        pageMarginDp = DEFAULT_PAGE_MARGIN;
    }

    void migrateIfNeeded(SharedPreferences prefs) {
        if (prefs.getInt(KEY_FONT_SETTINGS_VERSION, 1) >= FONT_SETTINGS_VERSION) return;
        SharedPreferences.Editor editor = prefs.edit();
        editor.remove(KEY_FONT_FAMILY).remove(KEY_LINE_SPACING)
                .remove(KEY_PAGE_MARGIN)
                .putInt(KEY_FONT_SETTINGS_VERSION, FONT_SETTINGS_VERSION)
                .apply();
        SharedPreferences docPrefs = context.getSharedPreferences(
                FONT_PREFS, Context.MODE_PRIVATE);
        Map<String, ?> all = new HashMap<>(docPrefs.getAll());
        SharedPreferences.Editor docEditor = null;
        for (String key : all.keySet()) {
            if (key != null && (key.endsWith(":" + DOC_LINE_SPACING)
                    || key.endsWith(":" + DOC_PAGE_MARGIN))) {
                if (docEditor == null) docEditor = docPrefs.edit();
                docEditor.remove(key);
            }
        }
        if (docEditor != null) docEditor.apply();
    }

    void loadForCurrentMode() {
        if (host.isEditing()) {
            SharedPreferences prefs = context.getSharedPreferences(
                    "viewer_settings", Context.MODE_PRIVATE);
            fontSize = clampFontSizeValue(prefs.getInt(
                    KEY_FONT_SIZE, DEFAULT_FONT_SIZE));
            fontFamily = FONT_FAMILY_DEFAULT;
            lineSpacingPercent = DEFAULT_LINE_SPACING;
            pageMarginDp = DEFAULT_PAGE_MARGIN;
        } else {
            SharedPreferences prefs = context.getSharedPreferences(
                    FONT_PREFS, Context.MODE_PRIVATE);
            String prefix = host.isMarkdownDocument()
                    ? MARKDOWN_FONT_PREFIX : documentFontKeyPrefix();
            fontSize = clampFontSizeValue(
                    prefs.getInt(prefix + DOC_FONT_SIZE, DEFAULT_FONT_SIZE));
            fontFamily = normalizeFontFamily(defaultFontFamily(prefs, prefix));
            lineSpacingPercent = clampLineSpacingValue(
                    prefs.getInt(prefix + DOC_LINE_SPACING, DEFAULT_LINE_SPACING));
            pageMarginDp = clampPageMarginValue(
                    prefs.getInt(prefix + DOC_PAGE_MARGIN, DEFAULT_PAGE_MARGIN));
        }
    }

    void save() {
        int size = clampFontSizeValue(Math.round(fontSize));
        if (host.isEditing()) {
            context.getSharedPreferences("viewer_settings", Context.MODE_PRIVATE)
                    .edit()
                    .putInt(KEY_FONT_SIZE, size)
                    .apply();
        } else {
            String prefix = host.isMarkdownDocument()
                    ? MARKDOWN_FONT_PREFIX : documentFontKeyPrefix();
            context.getSharedPreferences(FONT_PREFS, Context.MODE_PRIVATE)
                    .edit()
                    .putInt(prefix + DOC_FONT_SIZE, size)
                    .putString(prefix + DOC_FONT_FAMILY, fontFamily)
                    .putInt(prefix + DOC_LINE_SPACING, lineSpacingPercent)
                    .putInt(prefix + DOC_PAGE_MARGIN, pageMarginDp)
                    .apply();
        }
    }

    private String documentFontKeyPrefix() {
        String key = host.commentKey();
        String documentKey = key == null || key.isEmpty() ? "default" : key;
        return "doc:" + documentKey + ":";
    }

    private static String defaultFontFamily(SharedPreferences prefs, String prefix) {
        String value = prefs.getString(prefix + DOC_FONT_FAMILY, FONT_FAMILY_DEFAULT);
        return value == null ? FONT_FAMILY_DEFAULT : value;
    }

    static String normalizeFontFamily(String value) {
        if ("sans".equals(value) || "serif".equals(value)
                || "monospace".equals(value) || FONT_FAMILY_DEFAULT.equals(value)) {
            return value;
        }
        return FONT_FAMILY_DEFAULT;
    }

    static int clampFontSizeValue(int value) {
        return Math.max(MIN_FONT_SIZE, Math.min(MAX_FONT_SIZE, value));
    }

    static int clampLineSpacingValue(int value) {
        if (value <= 0) return 0;
        return Math.max(MIN_LINE_SPACING, Math.min(MAX_LINE_SPACING, value));
    }

    static int clampPageMarginValue(int value) {
        if (value <= 0) return 0;
        return Math.max(MIN_PAGE_MARGIN, Math.min(MAX_PAGE_MARGIN, value));
    }
}
