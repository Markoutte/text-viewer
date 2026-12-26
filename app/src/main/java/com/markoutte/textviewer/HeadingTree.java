package com.markoutte.textviewer;

import android.view.View;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.util.ArrayList;
import java.util.List;

/** Parsing and traversal logic for Markdown and PDF heading outlines. */
final class HeadingTree {

    private HeadingTree() {
    }

    static List<HeadingNode> buildPdf(List<PdfTextExtractor.OutlineItem> items) {
        List<HeadingNode> roots = new ArrayList<>();
        addPdfNodes(items, 0, roots);
        return roots;
    }

    private static void addPdfNodes(List<PdfTextExtractor.OutlineItem> items,
                                    int depth, List<HeadingNode> out) {
        if (items == null) return;
        for (PdfTextExtractor.OutlineItem item : items) {
            if (item == null || item.title == null || item.title.trim().isEmpty()
                    || item.page <= 0) {
                continue;
            }
            HeadingNode node = new HeadingNode("", item.title.trim(),
                    Math.min(6, depth + 1));
            node.depth = depth;
            node.pdfPage = item.page;
            node.expanded = depth == 0;
            addPdfNodes(item.children, depth + 1, node.children);
            out.add(node);
        }
    }

    static List<HeadingNode> build(List<String[]> headings) {
        List<HeadingNode> roots = new ArrayList<>();
        List<HeadingNode> stack = new ArrayList<>();
        for (String[] heading : headings) {
            int level = 1;
            try {
                level = Math.max(1, Math.min(6, Integer.parseInt(heading[2])));
            } catch (Exception ignored) {
                level = 1;
            }
            HeadingNode node = new HeadingNode(heading[0], heading[1], level);
            while (!stack.isEmpty()
                    && stack.get(stack.size() - 1).level >= level) {
                stack.remove(stack.size() - 1);
            }
            if (stack.isEmpty()) {
                node.depth = 0;
                roots.add(node);
            } else {
                HeadingNode parent = stack.get(stack.size() - 1);
                node.depth = parent.depth + 1;
                parent.children.add(node);
            }
            stack.add(node);
        }
        for (HeadingNode root : roots) setDefaultExpansion(root);
        return roots;
    }

    static List<HeadingNode> buildSource(List<SourceOutline.Entry> entries) {
        List<HeadingNode> roots = new ArrayList<>();
        List<HeadingNode> stack = new ArrayList<>();
        if (entries == null) return roots;
        for (int i = 0; i < entries.size(); i++) {
            SourceOutline.Entry entry = entries.get(i);
            if (entry == null || entry.name == null || entry.name.isEmpty()) continue;
            int depth = Math.max(0, entry.depth);
            HeadingNode node = new HeadingNode("src:" + entry.line + ":" + i,
                    SourceOutline.displayName(entry),
                    Math.min(6, depth + 1));
            node.sourceLine = entry.line;
            node.sourceKind = entry.kind;
            node.sourceName = entry.name;
            node.sourceParams = entry.params;
            node.depth = depth;
            while (!stack.isEmpty() && stack.get(stack.size() - 1).depth >= depth) {
                stack.remove(stack.size() - 1);
            }
            if (stack.isEmpty()) {
                roots.add(node);
            } else {
                HeadingNode parent = stack.get(stack.size() - 1);
                node.depth = parent.depth + 1;
                parent.children.add(node);
            }
            stack.add(node);
        }
        for (HeadingNode root : roots) setDefaultExpansion(root);
        return roots;
    }

    static HeadingNode findCurrentSourceHeading(List<HeadingNode> roots, int line) {
        List<HeadingNode> flat = new ArrayList<>();
        collect(roots, flat);
        HeadingNode best = null;
        for (HeadingNode node : flat) {
            if (node.sourceLine > 0 && node.sourceLine <= line) best = node;
        }
        if (best == null && !flat.isEmpty()) best = flat.get(0);
        return best;
    }

    private static void setDefaultExpansion(HeadingNode node) {
        node.expanded = node.depth == 0;
        for (HeadingNode child : node.children) setDefaultExpansion(child);
    }

    static HeadingNode findCurrentPdfHeading(List<HeadingNode> roots, int page) {
        List<HeadingNode> flat = new ArrayList<>();
        collect(roots, flat);
        HeadingNode best = null;
        for (HeadingNode node : flat) {
            if (node.pdfPage > 0 && node.pdfPage <= page) best = node;
        }
        if (best == null && !flat.isEmpty()) best = flat.get(0);
        return best;
    }

    private static void collect(List<HeadingNode> nodes, List<HeadingNode> out) {
        if (nodes == null) return;
        for (HeadingNode node : nodes) {
            out.add(node);
            collect(node.children, out);
        }
    }

    static boolean markPath(List<HeadingNode> nodes, String id) {
        if (nodes == null || id == null || id.isEmpty()) return false;
        for (HeadingNode node : nodes) {
            if (id.equals(node.id)) {
                node.current = true;
                return true;
            }
            if (markPath(node.children, id)) {
                node.expanded = true;
                return true;
            }
        }
        return false;
    }

    static boolean markPath(List<HeadingNode> nodes, HeadingNode target) {
        if (nodes == null || target == null) return false;
        for (HeadingNode node : nodes) {
            if (node == target) {
                node.current = true;
                return true;
            }
            if (markPath(node.children, target)) {
                node.expanded = true;
                return true;
            }
        }
        return false;
    }

    static View findCurrentRow(List<HeadingNode> roots) {
        if (roots == null) return null;
        for (HeadingNode node : roots) {
            if (node.current && node.rowView != null) return node.rowView;
            View child = findCurrentRow(node.children);
            if (child != null) return child;
        }
        return null;
    }

    static void updateVisibility(HeadingNode node, boolean visible) {
        if (node.rowView != null) {
            node.rowView.setVisibility(visible ? View.VISIBLE : View.GONE);
        }
        boolean childrenVisible = visible && node.expanded;
        for (HeadingNode child : node.children) {
            updateVisibility(child, childrenVisible);
        }
    }

    static List<String[]> parseMarkdownHeadings(String json) {
        List<String[]> headings = new ArrayList<>();
        if (json == null) return headings;
        try {
            String value = json.trim();
            if (value.startsWith("\"")) {
                Object decoded = new JSONTokener(value).nextValue();
                if (decoded instanceof String) value = ((String) decoded).trim();
            }
            if (!value.startsWith("[")) return headings;
            return parseHeadingArray(new JSONArray(value));
        } catch (Exception ignored) {
            // Invalid heading payload: behave as if the document has no headings.
        }
        return headings;
    }

    static List<String[]> parseHeadingArray(JSONArray array) {
        List<String[]> headings = new ArrayList<>();
        if (array == null) return headings;
        for (int i = 0; i < array.length(); i++) {
            JSONObject item = array.optJSONObject(i);
            if (item == null) continue;
            String id = item.optString("id", "");
            String text = item.optString("text", "").trim();
            if (id == null || id.isEmpty() || text.isEmpty()) continue;
            int level = item.optInt("level", 1);
            headings.add(new String[]{id, text, String.valueOf(level)});
        }
        return headings;
    }
}
