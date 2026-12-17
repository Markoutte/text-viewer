package com.markoutte.textviewer;

import android.util.Xml;

import org.xmlpull.v1.XmlPullParser;

import java.io.StringReader;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Converts FictionBook 2 XML into a safe, read-only HTML preview. */
final class Fb2Parser {
    private static final Pattern BASE64_PATTERN = Pattern.compile("[A-Za-z0-9+/=]+");

    private Fb2Parser() {
    }

    static String toHtml(String xml, boolean dark) throws Exception {
        Node root = parse(xml);
        Node fictionBook = child(root, "FictionBook");
        if (fictionBook == null) fictionBook = root;
        Map<String, Binary> binaries = new HashMap<>();
        collectBinaries(fictionBook, binaries);
        Renderer renderer = new Renderer(binaries);

        StringBuilder content = new StringBuilder(Math.min(xml.length() * 2, 8 * 1024 * 1024));
        Node description = child(fictionBook, "description");
        Node titleInfo = description == null ? null : child(description, "title-info");
        String bookTitle = titleInfo == null ? "" : cleanText(textOf(child(titleInfo, "book-title")));
        List<String> authors = new ArrayList<>();
        if (titleInfo != null) {
            for (Node node : childNodes(titleInfo, "author")) {
                List<String> parts = new ArrayList<>();
                addTextPart(parts, textOf(child(node, "first-name")));
                addTextPart(parts, textOf(child(node, "middle-name")));
                addTextPart(parts, textOf(child(node, "last-name")));
                addTextPart(parts, textOf(child(node, "nickname")));
                String author = join(parts, " ");
                if (author.isEmpty()) author = cleanText(textOf(node));
                if (!author.isEmpty()) authors.add(author);
            }
        }
        String coverRef = null;
        if (titleInfo != null) {
            Node coverpage = child(titleInfo, "coverpage");
            Node image = coverpage == null ? null : firstDescendant(coverpage, "image");
            if (image != null) coverRef = normalizeRef(attr(image, "href"));
        }
        Node annotation = titleInfo == null ? null : child(titleInfo, "annotation");
        String annotationHtml = "";
        if (annotation != null) {
            StringBuilder annotationOut = new StringBuilder();
            renderer.renderChildren(annotation, 0, false, false, annotationOut);
            annotationHtml = annotationOut.toString().trim();
        }

        content.append("<div id=\"content\" class=\"fb2-content\">");
        if (!bookTitle.isEmpty()) {
            content.append("<div class=\"fb2-book-title\">").append(escape(bookTitle)).append("</div>");
        }
        if (!authors.isEmpty()) {
            content.append("<div class=\"fb2-authors\">")
                    .append(escape(join(authors, ", "))).append("</div>");
        }
        String coverSrc = renderer.imageSrc(coverRef);
        if (coverSrc != null) {
            content.append("<div class=\"fb2-cover\"><img class=\"fb2-cover-image\" alt=\"\" src=\"")
                    .append(escape(coverSrc)).append("\"></div>");
        }
        if (!annotationHtml.isEmpty()) {
            content.append("<div class=\"fb2-annotation\">")
                    .append(annotationHtml).append("</div>");
        }
        List<Node> bodies = childNodes(fictionBook, "body");
        boolean addedDivider = false;
        if (!bodies.isEmpty()) {
            String firstBodyName = attr(bodies.get(0), "name");
            if (!bookTitle.isEmpty() || !authors.isEmpty() || !annotationHtml.isEmpty()
                    || coverSrc != null) {
                if (firstBodyName == null || !isNotesBody(firstBodyName)) {
                    content.append("<hr class=\"fb2-divider\">");
                    addedDivider = true;
                }
            }
            for (Node body : bodies) {
                if (addedDivider && body != bodies.get(0)) {
                    // Divider already separates metadata from the first body.
                }
                renderer.renderNode(body, 0, false, false, content);
            }
        }
        content.append("</div>");
        return PreviewHtml.fb2(content.toString(), dark);
    }

    private static boolean isNotesBody(String name) {
        if (name == null) return false;
        String lower = name.toLowerCase(Locale.ROOT);
        return lower.contains("note") || lower.contains("comment") || lower.contains("footnote");
    }

    private static void collectBinaries(Node node, Map<String, Binary> out) {
        if (node == null) return;
        if ("binary".equalsIgnoreCase(node.name)) {
            String id = normalizeRef(attr(node, "id"));
            String raw = rawText(node);
            String data = raw == null ? "" : raw.replaceAll("\\s+", "");
            if (!id.isEmpty() && !data.isEmpty() && data.length() < 16 * 1024 * 1024
                    && BASE64_PATTERN.matcher(data).matches()) {
                String type = attr(node, "content-type");
                type = sanitizeImageMime(type, id);
                if (type != null) out.put(id, new Binary(type, data));
            }
            return;
        }
        for (Object child : node.children) {
            if (child instanceof Node) collectBinaries((Node) child, out);
        }
    }

    private static String sanitizeImageMime(String value, String id) {
        String mime = value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
        if (mime.matches("image/[a-z0-9.+-]+")) return mime;
        String lower = id == null ? "" : id.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".png")) return "image/png";
        if (lower.endsWith(".gif")) return "image/gif";
        if (lower.endsWith(".webp")) return "image/webp";
        if (lower.endsWith(".svg")) return "image/svg+xml";
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) return "image/jpeg";
        return "image/jpeg";
    }

    private static Node parse(String xml) throws Exception {
        XmlPullParser parser = Xml.newPullParser();
        try {
            parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false);
        } catch (Exception ignored) {
            // Namespace processing is optional for FB2.
        }
        parser.setInput(new StringReader(xml));
        Node root = new Node("#document");
        Deque<Node> stack = new ArrayDeque<>();
        stack.push(root);
        int event = parser.getEventType();
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG) {
                Node node = new Node(localName(parser.getName()));
                int count = parser.getAttributeCount();
                for (int i = 0; i < count; i++) {
                    String name = localName(parser.getAttributeName(i));
                    String value = parser.getAttributeValue(i);
                    if (name != null && value != null) node.attributes.put(name, value);
                }
                stack.peek().children.add(node);
                stack.push(node);
            } else if (event == XmlPullParser.TEXT || event == XmlPullParser.CDSECT
                    || event == XmlPullParser.ENTITY_REF) {
                String text = parser.getText();
                if (text != null && !text.isEmpty()) addText(stack.peek(), text);
            } else if (event == XmlPullParser.END_TAG) {
                if (stack.size() > 1) stack.pop();
            }
            event = parser.next();
        }
        return root;
    }

    private static String localName(String name) {
        if (name == null) return "";
        int colon = name.indexOf(':');
        return colon >= 0 ? name.substring(colon + 1) : name;
    }

    private static void addText(Node parent, String text) {
        if (!parent.children.isEmpty()
                && parent.children.get(parent.children.size() - 1) instanceof TextPart) {
            ((TextPart) parent.children.get(parent.children.size() - 1)).value.append(text);
        } else {
            TextPart part = new TextPart();
            part.value.append(text);
            parent.children.add(part);
        }
    }

    private static Node child(Node parent, String name) {
        if (parent == null) return null;
        for (Object item : parent.children) {
            if (item instanceof Node && ((Node) item).name.equalsIgnoreCase(name)) {
                return (Node) item;
            }
        }
        return null;
    }

    private static List<Node> childNodes(Node parent, String name) {
        List<Node> result = new ArrayList<>();
        if (parent == null) return result;
        for (Object item : parent.children) {
            if (item instanceof Node && ((Node) item).name.equalsIgnoreCase(name)) {
                result.add((Node) item);
            }
        }
        return result;
    }

    private static Node firstDescendant(Node parent, String name) {
        if (parent == null) return null;
        for (Object item : parent.children) {
            if (!(item instanceof Node)) continue;
            Node node = (Node) item;
            if (node.name.equalsIgnoreCase(name)) return node;
            Node found = firstDescendant(node, name);
            if (found != null) return found;
        }
        return null;
    }

    private static String attr(Node node, String name) {
        if (node == null || name == null) return null;
        String value = node.attributes.get(name);
        if (value != null) return value;
        for (Map.Entry<String, String> entry : node.attributes.entrySet()) {
            if (entry.getKey().equalsIgnoreCase(name)) return entry.getValue();
        }
        return null;
    }

    private static String rawText(Node node) {
        if (node == null) return "";
        StringBuilder out = new StringBuilder();
        for (Object item : node.children) {
            if (item instanceof TextPart) out.append(((TextPart) item).value);
            else if (item instanceof Node) out.append(rawText((Node) item));
        }
        return out.toString();
    }

    private static String textOf(Node node) {
        return node == null ? "" : rawText(node);
    }

    private static String normalizeRef(String value) {
        if (value == null) return "";
        String result = value.trim();
        while (result.startsWith("#")) result = result.substring(1);
        return result;
    }

    private static void addTextPart(List<String> parts, String value) {
        String cleaned = cleanText(value);
        if (!cleaned.isEmpty()) parts.add(cleaned);
    }

    private static String cleanText(String value) {
        if (value == null) return "";
        return value.replaceAll("\\s+", " ").trim();
    }

    private static String join(List<String> values, String separator) {
        StringBuilder out = new StringBuilder();
        for (String value : values) {
            if (value == null || value.isEmpty()) continue;
            if (out.length() > 0) out.append(separator);
            out.append(value);
        }
        return out.toString();
    }

    private static String escape(String value) {
        if (value == null) return "";
        StringBuilder out = new StringBuilder(value.length() + 16);
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '&': out.append("&amp;"); break;
                case '<': out.append("&lt;"); break;
                case '>': out.append("&gt;"); break;
                case '"': out.append("&quot;"); break;
                case '\'': out.append("&#39;"); break;
                default: out.append(c); break;
            }
        }
        return out.toString();
    }

    private static void appendText(StringBuilder out, CharSequence raw) {
        if (raw == null) return;
        boolean pendingSpace = false;
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (Character.isWhitespace(c)) {
                pendingSpace = out.length() > 0;
            } else {
                if (pendingSpace) {
                    if (out.charAt(out.length() - 1) != ' ') out.append(' ');
                    pendingSpace = false;
                }
                out.append(c);
            }
        }
        if (pendingSpace && out.length() > 0
                && out.charAt(out.length() - 1) != ' ') {
            out.append(' ');
        }
    }

    private static final class Node {
        final String name;
        final Map<String, String> attributes = new HashMap<>();
        final List<Object> children = new ArrayList<>();

        Node(String name) {
            this.name = name;
        }
    }

    private static final class TextPart {
        final StringBuilder value = new StringBuilder();
    }

    private static final class Binary {
        final String dataUrl;

        Binary(String mime, String base64) {
            dataUrl = "data:" + mime + ";base64," + base64;
        }
    }

    private static final class Renderer {
        private final Map<String, Binary> binaries;
        private final Set<String> usedIds = new HashSet<>();
        private int headingCounter;
        private int sectionCounter;

        Renderer(Map<String, Binary> binaries) {
            this.binaries = binaries;
        }

        String imageSrc(String ref) {
            if (ref == null || ref.isEmpty()) return null;
            Binary binary = binaries.get(normalizeRef(ref));
            return binary == null ? null : binary.dataUrl;
        }

        private String uniqueId(String preferred) {
            String base = preferred == null ? "" : preferred.trim();
            if (base.isEmpty()) base = "fb2-section-" + (++sectionCounter);
            String candidate = base;
            int suffix = 1;
            while (!usedIds.add(candidate)) {
                candidate = base + "-" + (++suffix);
            }
            return candidate;
        }

        private String nextHeadingId() {
            return uniqueId("fb2-heading-" + (++headingCounter));
        }

        void renderChildren(Node node, int sectionDepth, boolean poem, boolean epigraph,
                            StringBuilder out) {
            if (node == null) return;
            for (Object item : node.children) {
                if (item instanceof TextPart) appendText(out, ((TextPart) item).value);
                else if (item instanceof Node) {
                    renderNode((Node) item, sectionDepth, poem, epigraph, out);
                }
            }
        }

        private void renderTitle(Node node, int sectionDepth, boolean poem, boolean epigraph,
                                 StringBuilder out) {
            if (poem) {
                out.append("<p class=\"fb2-poem-title\">");
                renderTitleChildren(node, out);
                out.append("</p>");
                return;
            }
            if (epigraph) {
                out.append("<p class=\"fb2-epigraph-title\">");
                renderTitleChildren(node, out);
                out.append("</p>");
                return;
            }
            int level = Math.max(1, Math.min(6, sectionDepth <= 0 ? 1 : sectionDepth));
            out.append("<h").append(level).append(" class=\"fb2-heading\" id=\"")
                    .append(escape(nextHeadingId())).append("\">");
            renderTitleChildren(node, out);
            out.append("</h").append(level).append('>');
        }

        private void renderTitleChildren(Node node, StringBuilder out) {
            boolean firstPart = true;
            for (Object item : node.children) {
                if (item instanceof TextPart) {
                    appendText(out, ((TextPart) item).value);
                } else if (item instanceof Node) {
                    Node child = (Node) item;
                    if ("p".equalsIgnoreCase(child.name)) {
                        if (!firstPart) out.append(' ');
                        firstPart = false;
                        renderInlineChildren(child, out);
                    } else {
                        renderInlineElement(child, out);
                    }
                }
            }
        }

        private void renderInlineChildren(Node node, StringBuilder out) {
            if (node == null) return;
            for (Object item : node.children) {
                if (item instanceof TextPart) appendText(out, ((TextPart) item).value);
                else if (item instanceof Node) renderInlineElement((Node) item, out);
            }
        }

        private void renderInlineElement(Node node, StringBuilder out) {
            String name = node.name.toLowerCase(Locale.ROOT);
            switch (name) {
                case "emphasis":
                    wrapInline(node, out, "em", null);
                    break;
                case "strong":
                    wrapInline(node, out, "strong", null);
                    break;
                case "strikethrough":
                    wrapInline(node, out, "s", null);
                    break;
                case "sub":
                    wrapInline(node, out, "sub", null);
                    break;
                case "sup":
                    wrapInline(node, out, "sup", null);
                    break;
                case "code":
                    wrapInline(node, out, "code", null);
                    break;
                case "style":
                    wrapInline(node, out, "span", "fb2-style");
                    break;
                case "a":
                    renderLink(node, out);
                    break;
                case "image":
                    appendImage(node, out);
                    break;
                default:
                    renderInlineChildren(node, out);
                    break;
            }
        }

        private void wrapInline(Node node, StringBuilder out, String tag, String className) {
            out.append('<').append(tag);
            if (className != null) out.append(" class=\"").append(className).append('"');
            out.append('>');
            renderInlineChildren(node, out);
            out.append("</").append(tag).append('>');
        }

        private void renderLink(Node node, StringBuilder out) {
            String href = attr(node, "href");
            if (href == null) href = "";
            href = href.trim();
            String lower = href.toLowerCase(Locale.ROOT);
            boolean allowed = href.startsWith("#")
                    || lower.startsWith("http://") || lower.startsWith("https://")
                    || lower.startsWith("mailto:") || lower.startsWith("tel:");
            if (!allowed || href.isEmpty()) {
                renderInlineChildren(node, out);
                return;
            }
            out.append("<a href=\"").append(escape(href)).append('"');
            String type = attr(node, "type");
            if (type != null && type.toLowerCase(Locale.ROOT).contains("note")) {
                out.append(" class=\"fb2-note-link\"");
            }
            out.append('>');
            renderInlineChildren(node, out);
            out.append("</a>");
        }

        private void appendImage(Node node, StringBuilder out) {
            String ref = normalizeRef(attr(node, "href"));
            Binary binary = binaries.get(ref);
            if (binary == null) return;
            String alt = attr(node, "alt");
            out.append("<img class=\"fb2-image\" alt=\"")
                    .append(escape(alt == null ? "" : alt))
                    .append("\" src=\"").append(escape(binary.dataUrl)).append("\">");
        }

        private void renderTablePart(Node node, StringBuilder out, String tag) {
            out.append('<').append(tag);
            appendDimension(node, out, "colspan", "colspan");
            appendDimension(node, out, "rowspan", "rowspan");
            String align = attr(node, "align");
            if (align != null) {
                String value = align.trim().toLowerCase(Locale.ROOT);
                if ("left".equals(value) || "center".equals(value) || "right".equals(value)) {
                    out.append(" align=\"").append(value).append('"');
                }
            }
            out.append('>');
            renderChildren(node, 0, false, false, out);
            out.append("</").append(tag).append('>');
        }

        private void appendDimension(Node node, StringBuilder out, String attr, String name) {
            String value = attr(node, attr);
            if (value == null || !value.trim().matches("[0-9]{1,3}")) return;
            out.append(' ').append(name).append("=\"").append(value.trim()).append('"');
        }

        void renderNode(Node node, int sectionDepth, boolean poem, boolean epigraph,
                        StringBuilder out) {
            String name = node.name.toLowerCase(Locale.ROOT);
            switch (name) {
                case "body": {
                    String bodyName = attr(node, "name");
                    out.append("<div class=\"fb2-body");
                    if (isNotesBody(bodyName)) out.append(" fb2-notes-body");
                    out.append("\">");
                    for (Object item : node.children) {
                        if (item instanceof TextPart) appendText(out, ((TextPart) item).value);
                        else if (item instanceof Node) renderNode((Node) item, 0, false, false, out);
                    }
                    out.append("</div>");
                    break;
                }
                case "section": {
                    String id = uniqueId(attr(node, "id"));
                    out.append("<section class=\"fb2-section\" id=\"")
                            .append(escape(id)).append("\">");
                    for (Object item : node.children) {
                        if (item instanceof TextPart) appendText(out, ((TextPart) item).value);
                        else if (item instanceof Node) {
                            renderNode((Node) item, sectionDepth + 1, poem, epigraph, out);
                        }
                    }
                    out.append("</section>");
                    break;
                }
                case "title":
                    renderTitle(node, sectionDepth, poem, epigraph, out);
                    break;
                case "p":
                    out.append("<p>");
                    renderInlineChildren(node, out);
                    out.append("</p>");
                    break;
                case "subtitle":
                    out.append("<p class=\"fb2-subtitle\">");
                    renderInlineChildren(node, out);
                    out.append("</p>");
                    break;
                case "epigraph":
                    out.append("<blockquote class=\"fb2-epigraph\">");
                    for (Object item : node.children) {
                        if (item instanceof TextPart) appendText(out, ((TextPart) item).value);
                        else if (item instanceof Node) renderNode((Node) item, sectionDepth, false, true, out);
                    }
                    out.append("</blockquote>");
                    break;
                case "cite":
                    out.append("<blockquote class=\"fb2-cite\">");
                    renderChildren(node, sectionDepth, false, false, out);
                    out.append("</blockquote>");
                    break;
                case "poem":
                    out.append("<div class=\"fb2-poem\">");
                    for (Object item : node.children) {
                        if (item instanceof TextPart) appendText(out, ((TextPart) item).value);
                        else if (item instanceof Node) renderNode((Node) item, sectionDepth, true, false, out);
                    }
                    out.append("</div>");
                    break;
                case "stanza":
                    out.append("<div class=\"fb2-stanza\">");
                    renderChildren(node, sectionDepth, true, false, out);
                    out.append("</div>");
                    break;
                case "v":
                    out.append("<div class=\"fb2-verse\">");
                    renderInlineChildren(node, out);
                    out.append("</div>");
                    break;
                case "text-author":
                    out.append("<p class=\"fb2-text-author\">");
                    renderInlineChildren(node, out);
                    out.append("</p>");
                    break;
                case "date":
                    out.append("<p class=\"fb2-date\">");
                    renderInlineChildren(node, out);
                    out.append("</p>");
                    break;
                case "empty-line":
                    out.append("<div class=\"fb2-empty-line\"></div>");
                    break;
                case "list": {
                    String type = attr(node, "type");
                    boolean ordered = type != null && type.toLowerCase(Locale.ROOT).contains("ordered");
                    String tag = ordered ? "ol" : "ul";
                    out.append('<').append(tag).append(" class=\"fb2-list\">");
                    renderChildren(node, sectionDepth, false, false, out);
                    out.append("</").append(tag).append('>');
                    break;
                }
                case "li":
                    out.append("<li>");
                    renderChildren(node, sectionDepth, false, false, out);
                    out.append("</li>");
                    break;
                case "table":
                    out.append("<table class=\"fb2-table\">");
                    renderChildren(node, 0, false, false, out);
                    out.append("</table>");
                    break;
                case "tr":
                    out.append("<tr>");
                    renderChildren(node, 0, false, false, out);
                    out.append("</tr>");
                    break;
                case "th":
                    renderTablePart(node, out, "th");
                    break;
                case "td":
                    renderTablePart(node, out, "td");
                    break;
                case "image":
                    appendImage(node, out);
                    break;
                case "a":
                    renderLink(node, out);
                    break;
                case "annotation":
                    out.append("<div class=\"fb2-annotation\">");
                    renderChildren(node, sectionDepth, false, false, out);
                    out.append("</div>");
                    break;
                case "binary":
                case "description":
                    break;
                default:
                    renderChildren(node, sectionDepth, poem, epigraph, out);
                    break;
            }
        }
    }
}
