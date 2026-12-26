package com.markoutte.textviewer;

import android.content.Context;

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

        Entry(String name, String kind, int line, int depth) {
            this.name = name;
            this.kind = kind == null ? "field" : kind;
            this.line = line;
            this.depth = Math.max(0, depth);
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
                if (line <= 0) continue;
                result.add(new Entry(name, kind, line, depth));
            }
            return result;
        } catch (Throwable ignored) {
            return Collections.emptyList();
        }
    }

    static String displayName(Context context, Entry entry) {
        if (entry == null) return "";
        int labelRes;
        switch (entry.kind) {
            case "type":
                labelRes = R.string.outline_kind_type;
                break;
            case "namespace":
                labelRes = R.string.outline_kind_namespace;
                break;
            case "method":
                labelRes = R.string.outline_kind_method;
                break;
            case "impl":
                labelRes = R.string.outline_kind_impl;
                break;
            default:
                labelRes = R.string.outline_kind_field;
                break;
        }
        String label = context.getString(labelRes);
        String name = entry.name;
        if ("method".equals(entry.kind) && !name.endsWith(")")) {
            name += "()";
        }
        return label + " " + name;
    }
}
