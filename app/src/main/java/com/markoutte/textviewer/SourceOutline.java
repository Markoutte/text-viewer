package com.markoutte.textviewer;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Parses tree-sitter source symbols for the outline dialog. */
final class SourceOutline {

    static final class Entry {
        final String name;
        final String kind;
        final int line;
        final int depth;
        final String params;

        Entry(String name, String kind, int line, int depth, String params) {
            this.name = name;
            this.kind = kind == null ? "field" : kind;
            this.line = line;
            this.depth = Math.max(0, depth);
            this.params = params == null ? "" : params;
        }
    }

    private SourceOutline() {
    }

    static List<Entry> parse(String source, int languageId) {
        if (source == null || source.isEmpty() || languageId < 0) {
            return Collections.emptyList();
        }
        try {
            String json = TreeSitterBridge.outline(source, languageId);
            if (json == null || json.isEmpty()) return Collections.emptyList();
            JSONArray array = new JSONArray(json);
            List<Entry> result = new ArrayList<>(array.length());
            for (int i = 0; i < array.length(); i++) {
                JSONObject item = array.optJSONObject(i);
                if (item == null) continue;
                String name = item.optString("name", "").replaceAll("\\s+", " ").trim();
                if (name.isEmpty()) continue;
                String kind = item.optString("kind", "field");
                int line = item.optInt("line", 0);
                int depth = item.optInt("depth", 0);
                String params = item.optString("params", "").replaceAll("\\s+", " ").trim();
                if (line <= 0) continue;
                result.add(new Entry(name, kind, line, depth, params));
            }
            return result;
        } catch (Throwable ignored) {
            return Collections.emptyList();
        }
    }

    static List<String> parseImports(String source, int languageId) {
        if (source == null || source.isEmpty() || languageId < 0) {
            return Collections.emptyList();
        }
        try {
            String json = TreeSitterBridge.imports(source, languageId);
            if (json == null || json.isEmpty()) return Collections.emptyList();
            JSONArray array = new JSONArray(json);
            List<String> result = new ArrayList<>(array.length());
            for (int i = 0; i < array.length(); i++) {
                String value = array.optString(i, "").trim();
                if (!value.isEmpty()) result.add(value);
            }
            return result;
        } catch (Throwable ignored) {
            return Collections.emptyList();
        }
    }

    static String displayName(Entry entry) {
        if (entry == null) return "";
        String name = entry.name;
        if ("method".equals(entry.kind)) {
            return name + "(" + entry.params + ")";
        }
        return name;
    }
}
