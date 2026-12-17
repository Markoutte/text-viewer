package com.markoutte.textviewer;

import android.util.Base64;
import android.util.Xml;

import org.xmlpull.v1.XmlPullParser;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** Converts a DOCX (Office Open XML) archive into a safe HTML preview and plain text. */
final class DocxParser {

    private static final int MAX_ENTRY_BYTES = 24 * 1024 * 1024;
    private static final long MAX_TOTAL_BYTES = 64L * 1024 * 1024;
    private static final int MAX_IMAGE_BYTES = 6 * 1024 * 1024;
    private static final long MAX_TOTAL_IMAGE_BYTES = 24L * 1024 * 1024;
    private static final int MAX_HEADING_LEVEL = 6;
    private static final Pattern HEX_COLOR = Pattern.compile("[0-9A-Fa-f]{6}");
    private static final Pattern DOCTYPE_PATTERN = Pattern.compile("(?is)<!DOCTYPE[^>]*>");

    private DocxParser() {
    }

    static final class Result {
        final String html;
        final String plainText;

        Result(String html, String plainText) {
            this.html = html;
            this.plainText = plainText;
        }
    }

    static Result parse(byte[] zipBytes, boolean dark) throws Exception {
        if (zipBytes == null || zipBytes.length == 0) throw new IOException("Empty DOCX");
        Map<String, byte[]> files = readZip(zipBytes);
        if (files.isEmpty()) throw new IOException("Empty DOCX archive");

        String documentPath = findDocumentPath(files);
        if (documentPath == null) throw new IOException("DOCX document not found");
        byte[] documentBytes = files.get(documentPath);
        if (documentBytes == null) throw new IOException("DOCX document missing");
        String documentDir = directoryOf(documentPath);

        Map<String, StyleDef> styles = Collections.emptyMap();
        byte[] stylesBytes = findEntry(files, "word/styles.xml");
        if (stylesBytes != null) {
            try {
                styles = parseStyles(stylesBytes);
            } catch (Exception ignored) {
                styles = Collections.emptyMap();
            }
        }
        Numbering numbering = new Numbering();
        byte[] numberingBytes = findEntry(files, "word/numbering.xml");
        if (numberingBytes != null) {
            try {
                numbering = parseNumbering(numberingBytes);
            } catch (Exception ignored) {
                numbering = new Numbering();
            }
        }
        Map<String, Relation> relations = Collections.emptyMap();
        byte[] relsBytes = findEntry(files,
                directoryOf(documentPath) + "_rels/" + fileNameOf(documentPath) + ".rels");
        if (relsBytes != null) {
            try {
                relations = parseRelationships(relsBytes);
            } catch (Exception ignored) {
                relations = Collections.emptyMap();
            }
        }

        Node document = parseXml(new String(decodeXml(documentBytes),
                java.nio.charset.StandardCharsets.UTF_8));
        Node body = firstDescendant(document, "body");
        if (body == null) body = document;

        Renderer renderer = new Renderer(styles, numbering, relations, files, documentDir);
        renderer.renderBlocks(body);
        String content = renderer.out.toString();
        String html = PreviewHtml.docx(content, dark);
        return new Result(html, renderer.plain.toString().trim());
    }

    // ---------------------------------------------------------------------
    // ZIP and XML helpers
    // ---------------------------------------------------------------------

    private static Map<String, byte[]> readZip(byte[] data) throws IOException {
        Map<String, byte[]> files = new LinkedHashMap<>();
        long total = 0;
        byte[] buffer = new byte[32 * 1024];
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(data))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (entry.isDirectory()) continue;
                String name = entry.getName();
                if (name == null) continue;
                name = name.replace('\\', '/');
                while (name.startsWith("/")) name = name.substring(1);
                if (name.isEmpty() || name.contains("\0")) continue;
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                int read;
                long entryTotal = 0;
                while ((read = zip.read(buffer)) != -1) {
                    entryTotal += read;
                    total += read;
                    if (entryTotal > MAX_ENTRY_BYTES || total > MAX_TOTAL_BYTES) {
                        throw new IOException("DOCX is too large");
                    }
                    out.write(buffer, 0, read);
                }
                files.put(name, out.toByteArray());
            }
        }
        return files;
    }

    private static String findDocumentPath(Map<String, byte[]> files) {
        byte[] rootRels = findEntry(files, "_rels/.rels");
        if (rootRels != null) {
            try {
                Node root = parseXml(stripDoctype(new String(decodeXml(rootRels),
                        java.nio.charset.StandardCharsets.UTF_8)));
                for (Node rel : descendants(root, "Relationship")) {
                    String type = attr(rel, "Type");
                    if (type != null && type.toLowerCase(Locale.ROOT)
                            .endsWith("/officedocument")) {
                        String target = attr(rel, "Target");
                        String path = resolvePath("", target);
                        if (path != null && findEntry(files, path) != null) return path;
                    }
                }
            } catch (Exception ignored) {
                // Fall back to the conventional path below.
            }
        }
        if (findEntry(files, "word/document.xml") != null) return "word/document.xml";
        for (String path : files.keySet()) {
            String lower = path.toLowerCase(Locale.ROOT);
            if (lower.endsWith("/document.xml") || lower.endsWith(".docx/document.xml")) {
                return path;
            }
        }
        return null;
    }

    private static byte[] findEntry(Map<String, byte[]> files, String path) {
        if (path == null) return null;
        byte[] exact = files.get(path);
        if (exact != null) return exact;
        for (Map.Entry<String, byte[]> entry : files.entrySet()) {
            if (entry.getKey().equalsIgnoreCase(path)) return entry.getValue();
        }
        return null;
    }

    private static String findEntryName(Map<String, byte[]> files, String path) {
        if (path == null) return null;
        if (files.containsKey(path)) return path;
        for (String key : files.keySet()) {
            if (key.equalsIgnoreCase(path)) return key;
        }
        return null;
    }

    private static byte[] decodeXml(byte[] bytes) {
        if (bytes == null) return new byte[0];
        int offset = 0;
        if (bytes.length >= 3 && (bytes[0] & 0xff) == 0xef
                && (bytes[1] & 0xff) == 0xbb && (bytes[2] & 0xff) == 0xbf) {
            offset = 3;
        }
        if (offset == 0) return bytes;
        byte[] result = new byte[bytes.length - offset];
        System.arraycopy(bytes, offset, result, 0, result.length);
        return result;
    }

    private static String stripDoctype(String xml) {
        if (xml == null) return "";
        return DOCTYPE_PATTERN.matcher(xml).replaceAll("");
    }

    private static Node parseXml(String xml) throws Exception {
        XmlPullParser parser = Xml.newPullParser();
        try {
            parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false);
        } catch (Exception ignored) {
            // Namespace processing is optional.
        }
        parser.setInput(new StringReader(xml == null ? "" : xml));
        Node root = new Node("#document");
        java.util.ArrayDeque<Node> stack = new java.util.ArrayDeque<>();
        stack.push(root);
        int event = parser.getEventType();
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG) {
                Node node = new Node(localName(parser.getName()));
                int count = parser.getAttributeCount();
                for (int i = 0; i < count; i++) {
                    String fullName = parser.getAttributeName(i);
                    if (fullName != null && fullName.startsWith("xmlns")) continue;
                    String name = localName(fullName);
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

    private static String localName(String name) {
        if (name == null) return "";
        int colon = name.indexOf(':');
        return colon >= 0 ? name.substring(colon + 1) : name;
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
        List<Node> list = descendants(parent, name);
        return list.isEmpty() ? null : list.get(0);
    }

    private static List<Node> descendants(Node parent, String name) {
        List<Node> result = new ArrayList<>();
        collectDescendants(parent, name, result);
        return result;
    }

    private static void collectDescendants(Node parent, String name, List<Node> result) {
        if (parent == null) return;
        for (Object item : parent.children) {
            if (!(item instanceof Node)) continue;
            Node node = (Node) item;
            if (node.name.equalsIgnoreCase(name)) result.add(node);
            collectDescendants(node, name, result);
        }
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

    private static String directoryOf(String path) {
        if (path == null) return "";
        int slash = path.lastIndexOf('/');
        return slash >= 0 ? path.substring(0, slash + 1) : "";
    }

    private static String fileNameOf(String path) {
        if (path == null) return "";
        int slash = path.lastIndexOf('/');
        return slash >= 0 ? path.substring(slash + 1) : path;
    }

    private static String resolvePath(String baseDir, String target) {
        if (target == null) return null;
        String value = target.trim();
        if (value.isEmpty()) return null;
        int hash = value.indexOf('#');
        if (hash >= 0) {
            if (hash == 0) return value;
            value = value.substring(0, hash);
        }
        int query = value.indexOf('?');
        if (query >= 0) value = value.substring(0, query);
        value = value.replace('\\', '/');
        String combined = value.startsWith("/") ? value.substring(1)
                : (baseDir == null ? "" : baseDir) + value;
        List<String> parts = new ArrayList<>();
        for (String part : combined.split("/")) {
            if (part.isEmpty() || ".".equals(part)) continue;
            if ("..".equals(part)) {
                if (parts.isEmpty()) return null;
                parts.remove(parts.size() - 1);
            } else {
                parts.add(part);
            }
        }
        if (parts.isEmpty()) return null;
        StringBuilder out = new StringBuilder();
        for (String part : parts) {
            if (out.length() > 0) out.append('/');
            out.append(part);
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

    // ---------------------------------------------------------------------
    // Styles and numbering
    // ---------------------------------------------------------------------

    private static final class StyleDef {
        String id;
        String name;
        String basedOn;
        Integer outlineLvl;
        String numId;
        String ilvl;
        String jc;
        Boolean bold;
        Boolean italic;
        Boolean underline;
        Boolean strike;
        String color;
        String vertAlign;
    }

    private static Map<String, StyleDef> parseStyles(byte[] bytes) throws Exception {
        Node root = parseXml(stripDoctype(new String(decodeXml(bytes),
                java.nio.charset.StandardCharsets.UTF_8)));
        Map<String, StyleDef> result = new HashMap<>();
        for (Node style : descendants(root, "style")) {
            String id = attr(style, "styleId");
            if (id == null || id.isEmpty()) continue;
            StyleDef def = new StyleDef();
            def.id = id;
            def.name = attr(child(style, "name"), "val");
            def.basedOn = attr(child(style, "basedOn"), "val");
            parseParagraphProps(child(style, "pPr"), def);
            parseRunProps(child(style, "rPr"), def);
            result.put(id, def);
        }
        return result;
    }

    private static StyleDef resolveStyle(Map<String, StyleDef> styles, String id) {
        return resolveStyle(styles, id, new HashSet<>());
    }

    private static StyleDef resolveStyle(Map<String, StyleDef> styles, String id,
                                         Set<String> seen) {
        if (styles == null || id == null || id.isEmpty() || !seen.add(id)) return null;
        StyleDef raw = styles.get(id);
        if (raw == null) return null;
        StyleDef base = raw.basedOn == null ? null
                : resolveStyle(styles, raw.basedOn, seen);
        StyleDef out = new StyleDef();
        if (base != null) copyStyle(base, out);
        out.id = raw.id;
        if (raw.name != null) out.name = raw.name;
        if (raw.basedOn != null) out.basedOn = raw.basedOn;
        mergeStyle(raw, out);
        return out;
    }

    private static void copyStyle(StyleDef from, StyleDef to) {
        to.id = from.id;
        to.name = from.name;
        to.basedOn = from.basedOn;
        to.outlineLvl = from.outlineLvl;
        to.numId = from.numId;
        to.ilvl = from.ilvl;
        to.jc = from.jc;
        to.bold = from.bold;
        to.italic = from.italic;
        to.underline = from.underline;
        to.strike = from.strike;
        to.color = from.color;
        to.vertAlign = from.vertAlign;
    }

    private static void mergeStyle(StyleDef from, StyleDef to) {
        if (from.outlineLvl != null) to.outlineLvl = from.outlineLvl;
        if (from.numId != null) to.numId = from.numId;
        if (from.ilvl != null) to.ilvl = from.ilvl;
        if (from.jc != null) to.jc = from.jc;
        if (from.bold != null) to.bold = from.bold;
        if (from.italic != null) to.italic = from.italic;
        if (from.underline != null) to.underline = from.underline;
        if (from.strike != null) to.strike = from.strike;
        if (from.color != null) to.color = from.color;
        if (from.vertAlign != null) to.vertAlign = from.vertAlign;
    }

    private static void parseParagraphProps(Node pPr, StyleDef def) {
        if (pPr == null) return;
        Node outline = child(pPr, "outlineLvl");
        if (outline != null) {
            try {
                def.outlineLvl = Integer.parseInt(attr(outline, "val"));
            } catch (Exception ignored) {
                // Ignore malformed outline level.
            }
        }
        Node numPr = child(pPr, "numPr");
        if (numPr != null) {
            String numId = attr(child(numPr, "numId"), "val");
            String ilvl = attr(child(numPr, "ilvl"), "val");
            if (numId != null) def.numId = numId;
            if (ilvl != null) def.ilvl = ilvl;
        }
        Node jc = child(pPr, "jc");
        String jcVal = attr(jc, "val");
        if (jcVal != null) def.jc = jcVal;
    }

    private static void parseRunProps(Node rPr, StyleDef def) {
        if (rPr == null) return;
        Boolean bold = toggleVal(child(rPr, "b"));
        if (bold != null) def.bold = bold;
        Boolean italic = toggleVal(child(rPr, "i"));
        if (italic != null) def.italic = italic;
        Node u = child(rPr, "u");
        if (u != null) {
            String val = attr(u, "val");
            def.underline = val == null || (!"none".equalsIgnoreCase(val)
                    && !"0".equals(val));
        }
        Boolean strike = toggleVal(child(rPr, "strike"));
        if (strike != null) def.strike = strike;
        Node color = child(rPr, "color");
        String colorVal = attr(color, "val");
        if (colorVal != null && HEX_COLOR.matcher(colorVal).matches()) {
            def.color = colorVal;
        }
        Node vert = child(rPr, "vertAlign");
        String vertVal = attr(vert, "val");
        if (vertVal != null) def.vertAlign = vertVal;
    }

    private static Boolean toggleVal(Node node) {
        if (node == null) return null;
        String val = attr(node, "val");
        if (val == null) return Boolean.TRUE;
        if ("0".equals(val) || "false".equalsIgnoreCase(val)
                || "off".equalsIgnoreCase(val)) {
            return Boolean.FALSE;
        }
        return Boolean.TRUE;
    }

    private static final class Numbering {
        final Map<String, String> numToAbstract = new HashMap<>();
        final Map<String, Map<Integer, LevelDef>> levels = new HashMap<>();
    }

    private static final class LevelDef {
        String numFmt = "decimal";
        String lvlText = "";
        int start = 1;
    }

    private static Numbering parseNumbering(byte[] bytes) throws Exception {
        Node root = parseXml(stripDoctype(new String(decodeXml(bytes),
                java.nio.charset.StandardCharsets.UTF_8)));
        Numbering numbering = new Numbering();
        for (Node abstractNum : descendants(root, "abstractNum")) {
            String id = attr(abstractNum, "abstractNumId");
            if (id == null) continue;
            Map<Integer, LevelDef> map = new HashMap<>();
            for (Node lvl : childNodes(abstractNum, "lvl")) {
                int ilvl = parseInt(attr(lvl, "ilvl"), 0);
                LevelDef def = new LevelDef();
                Node fmt = child(lvl, "numFmt");
                String fmtVal = attr(fmt, "val");
                if (fmtVal != null) def.numFmt = fmtVal;
                Node text = child(lvl, "lvlText");
                String textVal = attr(text, "val");
                if (textVal != null) def.lvlText = textVal;
                Node start = child(lvl, "start");
                if (start != null) def.start = parseInt(attr(start, "val"), 1);
                map.put(ilvl, def);
            }
            numbering.levels.put(id, map);
        }
        for (Node num : descendants(root, "num")) {
            String numId = attr(num, "numId");
            String abstractId = attr(child(num, "abstractNumId"), "val");
            if (numId != null && abstractId != null) {
                numbering.numToAbstract.put(numId, abstractId);
            }
        }
        return numbering;
    }

    private static int parseInt(String value, int fallback) {
        if (value == null) return fallback;
        try {
            return Integer.parseInt(value.trim());
        } catch (Exception ignored) {
            return fallback;
        }
    }

    // ---------------------------------------------------------------------
    // Relationships
    // ---------------------------------------------------------------------

    private static final class Relation {
        final String id;
        final String target;
        final String type;
        final boolean external;

        Relation(String id, String target, String type, boolean external) {
            this.id = id;
            this.target = target;
            this.type = type;
            this.external = external;
        }
    }

    private static Map<String, Relation> parseRelationships(byte[] bytes) throws Exception {
        Node root = parseXml(stripDoctype(new String(decodeXml(bytes),
                java.nio.charset.StandardCharsets.UTF_8)));
        Map<String, Relation> result = new HashMap<>();
        for (Node rel : descendants(root, "Relationship")) {
            String id = attr(rel, "Id");
            String target = attr(rel, "Target");
            String type = attr(rel, "Type");
            String mode = attr(rel, "TargetMode");
            if (id == null || target == null) continue;
            result.put(id, new Relation(id, target, type,
                    "External".equalsIgnoreCase(mode)));
        }
        return result;
    }

    // ---------------------------------------------------------------------
    // Rendering
    // ---------------------------------------------------------------------

    private static final class RunFormat {
        boolean bold;
        boolean italic;
        boolean underline;
        boolean strike;
        String color;
        String vertAlign;

        void apply(StyleDef style) {
            if (style == null) return;
            if (style.bold != null) bold = style.bold;
            if (style.italic != null) italic = style.italic;
            if (style.underline != null) underline = style.underline;
            if (style.strike != null) strike = style.strike;
            if (style.color != null) color = style.color;
            if (style.vertAlign != null) vertAlign = style.vertAlign;
        }

        RunFormat copy() {
            RunFormat result = new RunFormat();
            result.bold = bold;
            result.italic = italic;
            result.underline = underline;
            result.strike = strike;
            result.color = color;
            result.vertAlign = vertAlign;
            return result;
        }
    }

    private static final class Renderer {
        final Map<String, StyleDef> styles;
        final Numbering numbering;
        final Map<String, Relation> relations;
        final Map<String, byte[]> files;
        final String documentDir;
        final StringBuilder out = new StringBuilder();
        final StringBuilder plain = new StringBuilder();
        final Map<String, Integer> listCounters = new HashMap<>();
        long imageBytesUsed;
        int headingCounter;
        Renderer(Map<String, StyleDef> styles, Numbering numbering,
                 Map<String, Relation> relations, Map<String, byte[]> files,
                 String documentDir) {
            this.styles = styles;
            this.numbering = numbering;
            this.relations = relations;
            this.files = files;
            this.documentDir = documentDir;
        }

        void renderBlocks(Node container) {
            if (container == null) return;
            for (Object item : container.children) {
                if (!(item instanceof Node)) continue;
                Node node = (Node) item;
                String name = node.name.toLowerCase(Locale.ROOT);
                if ("p".equals(name)) {
                    renderParagraph(node);
                } else if ("tbl".equals(name)) {
                    renderTable(node);
                } else if ("sdt".equals(name)) {
                    Node content = child(node, "sdtContent");
                    if (content != null) renderBlocks(content);
                    else renderBlocks(node);
                } else if ("sdtContent".equals(name) || "customXml".equals(name)) {
                    renderBlocks(node);
                } else if ("sectPr".equals(name) || "altChunk".equals(name)) {
                    // Page setup / embedded chunks are not rendered here.
                } else {
                    Node content = child(node, "sdtContent");
                    if (content != null) renderBlocks(content);
                }
            }
        }

        void renderParagraph(Node paragraph) {
            Node pPr = child(paragraph, "pPr");
            StyleDef paragraphStyle = null;
            String styleId = attr(child(pPr, "pStyle"), "val");
            if (styleId != null && !styleId.isEmpty()) {
                paragraphStyle = resolveStyle(styles, styleId);
            }
            int heading = headingLevel(pPr, paragraphStyle, styleId);
            String alignment = attr(child(pPr, "jc"), "val");
            if (alignment == null && paragraphStyle != null) alignment = paragraphStyle.jc;
            String listNumId = attr(child(child(pPr, "numPr"), "numId"), "val");
            String listIlvlText = attr(child(child(pPr, "numPr"), "ilvl"), "val");
            if ((listNumId == null || listNumId.isEmpty() || "0".equals(listNumId))
                    && paragraphStyle != null) {
                listNumId = paragraphStyle.numId;
                if (listIlvlText == null) listIlvlText = paragraphStyle.ilvl;
            }
            int listLevel = parseInt(listIlvlText, 0);
            boolean list = listNumId != null && !listNumId.isEmpty()
                    && !"0".equals(listNumId);

            StringBuilder inline = new StringBuilder();
            StringBuilder inlinePlain = new StringBuilder();
            RunFormat base = new RunFormat();
            renderInlineChildren(paragraph, inline, inlinePlain, base);

            if (heading > 0) {
                headingCounter++;
                String tag = "h" + heading;
                out.append('<').append(tag).append(" id=\"docx-heading-")
                        .append(headingCounter).append("\"");
                appendAlignment(out, alignment);
                out.append('>').append(inline).append("</").append(tag).append(">\n");
                plain.append(inlinePlain).append('\n');
                return;
            }
            if (list) {
                String marker = listMarker(listNumId, listLevel);
                out.append("<p class=\"docx-list-item\" style=\"margin-left:")
                        .append(String.format(Locale.US, "%.1f",
                                Math.max(0, listLevel) * 1.5f))
                        .append("em;");
                appendAlignmentStyle(out, alignment);
                out.append("\"><span class=\"docx-list-marker\">")
                        .append(escape(marker))
                        .append("</span>").append(inline).append("</p>\n");
                plain.append(inlinePlain).append('\n');
                return;
            }
            if (inline.length() == 0) {
                out.append("<p class=\"docx-empty\">&nbsp;</p>\n");
                plain.append('\n');
                return;
            }
            out.append("<p");
            appendAlignment(out, alignment);
            out.append('>').append(inline).append("</p>\n");
            plain.append(inlinePlain).append('\n');
        }

        private void appendAlignment(StringBuilder html, String alignment) {
            String style = alignmentStyle(alignment);
            if (style != null) html.append(" style=\"").append(style).append('"');
        }

        private void appendAlignmentStyle(StringBuilder html, String alignment) {
            String style = alignmentStyle(alignment);
            if (style != null) html.append(style);
        }

        private static String alignmentStyle(String alignment) {
            if (alignment == null) return null;
            String lower = alignment.toLowerCase(Locale.ROOT);
            if ("center".equals(lower)) return "text-align:center;";
            if ("right".equals(lower) || "end".equals(lower)) return "text-align:right;";
            if ("both".equals(lower) || "justify".equals(lower)) return "text-align:justify;";
            return null;
        }

        private int headingLevel(Node pPr, StyleDef style, String styleId) {
            Node outline = child(pPr, "outlineLvl");
            if (outline != null) {
                int val = parseInt(attr(outline, "val"), -1);
                if (val >= 0 && val < MAX_HEADING_LEVEL) return val + 1;
            }
            if (style != null) {
                if (style.outlineLvl != null && style.outlineLvl >= 0
                        && style.outlineLvl < MAX_HEADING_LEVEL) {
                    return style.outlineLvl + 1;
                }
                int fromName = headingFromText(style.name);
                if (fromName > 0) return fromName;
            }
            return headingFromText(styleId);
        }

        private static int headingFromText(String text) {
            if (text == null) return 0;
            String lower = text.toLowerCase(Locale.ROOT);
            if (lower.contains("subtitle")) return 0;
            boolean heading = lower.contains("heading") || lower.contains("заголовок")
                    || lower.contains("titre") || lower.contains("título")
                    || lower.contains("titulo") || lower.contains("überschrift");
            if (!heading && lower.contains("title") && !lower.contains("subtitle")) {
                return 1;
            }
            if (!heading && !(lower.length() <= 2 && lower.matches("[1-6]"))) return 0;
            for (int i = 0; i < lower.length(); i++) {
                char c = lower.charAt(i);
                if (c >= '1' && c <= '6') return c - '0';
            }
            return heading ? 1 : 0;
        }

        private String listMarker(String numId, int level) {
            String abstractId = numbering.numToAbstract.get(numId);
            LevelDef def = null;
            if (abstractId != null) {
                Map<Integer, LevelDef> map = numbering.levels.get(abstractId);
                if (map != null) {
                    def = map.get(level);
                    if (def == null) def = map.get(0);
                }
            }
            String fmt = def == null ? "decimal" : def.numFmt;
            if (fmt == null) fmt = "decimal";
            if ("bullet".equalsIgnoreCase(fmt)) {
                if (level == 0) return "\u2022";
                if (level == 1) return "\u25E6";
                return "\u25AA";
            }
            if ("none".equalsIgnoreCase(fmt)) return "";
            String key = numId + ":" + level;
            int start = def == null ? 1 : Math.max(0, def.start);
            int current = listCounters.getOrDefault(key, start - 1) + 1;
            listCounters.put(key, current);
            String number;
            if ("lowerLetter".equalsIgnoreCase(fmt)) number = letters(current, true);
            else if ("upperLetter".equalsIgnoreCase(fmt)) number = letters(current, false);
            else if ("lowerRoman".equalsIgnoreCase(fmt)) number = roman(current, true);
            else if ("upperRoman".equalsIgnoreCase(fmt)) number = roman(current, false);
            else number = String.valueOf(current);
            return number + ".";
        }

        private static String letters(int number, boolean lower) {
            int n = Math.max(1, number);
            StringBuilder out = new StringBuilder();
            while (n > 0) {
                n--;
                char c = (char) ((lower ? 'a' : 'A') + (n % 26));
                out.insert(0, c);
                n /= 26;
            }
            return out.toString();
        }

        private static String roman(int number, boolean lower) {
            int n = Math.max(1, Math.min(3999, number));
            int[] values = {1000, 900, 500, 400, 100, 90, 50, 40, 10, 9, 5, 4, 1};
            String[] symbols = {"M", "CM", "D", "CD", "C", "XC", "L", "XL",
                    "X", "IX", "V", "IV", "I"};
            StringBuilder out = new StringBuilder();
            for (int i = 0; i < values.length; i++) {
                while (n >= values[i]) {
                    out.append(symbols[i]);
                    n -= values[i];
                }
            }
            String value = out.toString();
            return lower ? value.toLowerCase(Locale.ROOT) : value;
        }

        private void renderTable(Node table) {
            out.append("<table class=\"docx-table\">\n");
            for (Node row : childNodes(table, "tr")) {
                out.append("<tr>");
                for (Node cell : childNodes(row, "tc")) {
                    out.append("<td");
                    Node tcPr = child(cell, "tcPr");
                    Node gridSpan = child(tcPr, "gridSpan");
                    int span = parseInt(attr(gridSpan, "val"), 1);
                    if (span > 1 && span <= 64) {
                        out.append(" colspan=\"").append(span).append('"');
                    }
                    out.append('>');
                    renderBlocks(cell);
                    out.append("</td>");
                    plain.append('\t');
                }
                out.append("</tr>\n");
                plain.append('\n');
            }
            out.append("</table>\n");
        }

        private void renderInlineChildren(Node container, StringBuilder html,
                                          StringBuilder plainText, RunFormat format) {
            if (container == null) return;
            for (Object item : container.children) {
                if (item instanceof TextPart) {
                    String value = ((TextPart) item).value.toString();
                    html.append(escape(value));
                    plainText.append(value);
                } else if (item instanceof Node) {
                    renderInlineNode((Node) item, html, plainText, format);
                }
            }
        }

        private void renderInlineNode(Node node, StringBuilder html,
                                      StringBuilder plainText, RunFormat format) {
            String name = node.name.toLowerCase(Locale.ROOT);
            switch (name) {
                case "r":
                    renderRun(node, html, plainText, format);
                    return;
                case "hyperlink": {
                    String rid = attr(node, "id");
                    Relation relation = rid == null ? null : relations.get(rid);
                    if (relation != null && relation.external
                            && isSafeLink(relation.target)) {
                        html.append("<a href=\"").append(escape(relation.target))
                                .append("\" target=\"_blank\" rel=\"noopener\">");
                        renderInlineChildren(node, html, plainText, format);
                        html.append("</a>");
                    } else {
                        renderInlineChildren(node, html, plainText, format);
                    }
                    return;
                }
                case "ins":
                case "moveTo":
                case "smartTag":
                case "customXml":
                case "sdtContent":
                case "fldSimple": {
                    Node content = child(node, "sdtContent");
                    renderInlineChildren(content != null ? content : node, html,
                            plainText, format);
                    return;
                }
                case "alternateContent": {
                    Node selected = child(node, "choice");
                    if (selected == null) selected = child(node, "fallback");
                    if (selected != null) {
                        renderInlineChildren(selected, html, plainText, format);
                    }
                    return;
                }
                case "sdt": {
                    Node content = child(node, "sdtContent");
                    if (content != null) {
                        renderInlineChildren(content, html, plainText, format);
                    }
                    return;
                }
                case "del":
                case "moveFrom":
                case "pPr":
                case "rPr":
                case "instrText":
                case "delInstrText":
                case "bookmarkStart":
                case "bookmarkEnd":
                case "proofErr":
                case "commentRangeStart":
                case "commentRangeEnd":
                case "commentReference":
                case "footnoteReference":
                case "endnoteReference":
                case "fldChar":
                case "delText":
                    return;
                case "tab":
                    html.append("&emsp;");
                    plainText.append('\t');
                    return;
                case "br": {
                    String type = attr(node, "type");
                    if ("page".equalsIgnoreCase(type)) {
                        html.append("<hr class=\"docx-page-break\">");
                    } else {
                        html.append("<br>");
                    }
                    plainText.append('\n');
                    return;
                }
                case "cr":
                    html.append("<br>");
                    plainText.append('\n');
                    return;
                case "noBreakHyphen":
                    html.append("\u2011");
                    plainText.append('\u2011');
                    return;
                case "softHyphen":
                    html.append("\u00AD");
                    plainText.append('\u00AD');
                    return;
                case "drawing":
                case "pict":
                case "object":
                    renderImage(node, html);
                    return;
                default:
                    renderInlineChildren(node, html, plainText, format);
            }
        }

        private void renderRun(Node run, StringBuilder html, StringBuilder plainText,
                               RunFormat base) {
            Node rPr = child(run, "rPr");
            RunFormat format = base.copy();
            String runStyleId = attr(child(rPr, "rStyle"), "val");
            if (runStyleId != null && !runStyleId.isEmpty()) {
                format.apply(resolveStyle(styles, runStyleId));
            }
            StyleDef direct = new StyleDef();
            parseRunProps(rPr, direct);
            format.apply(direct);

            StringBuilder open = new StringBuilder();
            StringBuilder close = new StringBuilder();
            if (format.bold) {
                open.append("<strong>");
                close.insert(0, "</strong>");
            }
            if (format.italic) {
                open.append("<em>");
                close.insert(0, "</em>");
            }
            if (format.underline) {
                open.append("<u>");
                close.insert(0, "</u>");
            }
            if (format.strike) {
                open.append("<s>");
                close.insert(0, "</s>");
            }
            if ("superscript".equalsIgnoreCase(format.vertAlign)) {
                open.append("<sup>");
                close.insert(0, "</sup>");
            } else if ("subscript".equalsIgnoreCase(format.vertAlign)) {
                open.append("<sub>");
                close.insert(0, "</sub>");
            }
            if (format.color != null && HEX_COLOR.matcher(format.color).matches()) {
                open.append("<span style=\"color:#").append(format.color).append("\">");
                close.insert(0, "</span>");
            }
            html.append(open);
            for (Object item : run.children) {
                if (item instanceof TextPart) {
                    String value = ((TextPart) item).value.toString();
                    html.append(escape(value));
                    plainText.append(value);
                } else if (item instanceof Node) {
                    Node child = (Node) item;
                    String name = child.name.toLowerCase(Locale.ROOT);
                    if ("t".equals(name)) {
                        String value = rawText(child);
                        html.append(escape(value));
                        plainText.append(value);
                    } else if ("rPr".equals(name) || "instrText".equals(name)
                            || "delInstrText".equals(name) || "fldChar".equals(name)) {
                        // Not visible content.
                    } else {
                        renderInlineNode(child, html, plainText, format);
                    }
                }
            }
            html.append(close);
        }

        private static boolean isSafeLink(String url) {
            if (url == null) return false;
            String value = url.trim().toLowerCase(Locale.ROOT);
            return value.startsWith("http://") || value.startsWith("https://")
                    || value.startsWith("mailto:") || value.startsWith("tel:");
        }

        private void renderImage(Node node, StringBuilder html) {
            Node blip = firstDescendant(node, "blip");
            if (blip == null) blip = firstDescendant(node, "imagedata");
            if (blip == null) return;
            String rid = attr(blip, "embed");
            if (rid == null) rid = attr(blip, "link");
            if (rid == null) rid = attr(blip, "id");
            if (rid == null) return;
            Relation relation = relations.get(rid);
            if (relation == null || relation.external) return;
            String path = resolvePath(documentDir, relation.target);
            String entryName = findEntryName(files, path);
            if (entryName == null && path != null) {
                try {
                    entryName = findEntryName(files, android.net.Uri.decode(path));
                } catch (Exception ignored) {
                    entryName = null;
                }
            }
            if (entryName == null) return;
            byte[] bytes = files.get(entryName);
            if (bytes == null || bytes.length == 0 || bytes.length > MAX_IMAGE_BYTES) return;
            if (imageBytesUsed + bytes.length > MAX_TOTAL_IMAGE_BYTES) return;
            String mime = imageMime(bytes);
            if (mime == null) return;
            imageBytesUsed += bytes.length;
            String base64 = Base64.encodeToString(bytes, Base64.NO_WRAP);
            html.append("<img class=\"docx-image\" alt=\"\" src=\"data:").append(mime)
                    .append(";base64,").append(base64).append("\">");
        }

        private static String imageMime(byte[] data) {
            if (data == null || data.length < 4) return null;
            int b0 = data[0] & 0xff;
            int b1 = data[1] & 0xff;
            int b2 = data[2] & 0xff;
            int b3 = data[3] & 0xff;
            if (b0 == 0x89 && b1 == 0x50 && b2 == 0x4E && b3 == 0x47) return "image/png";
            if (b0 == 0xFF && b1 == 0xD8 && b2 == 0xFF) return "image/jpeg";
            if (b0 == 'G' && b1 == 'I' && b2 == 'F' && b3 == '8') return "image/gif";
            if (b0 == 'B' && b1 == 'M') return "image/bmp";
            if (data.length >= 12 && b0 == 'R' && b1 == 'I' && b2 == 'F' && b3 == 'F'
                    && data[8] == 'W' && data[9] == 'E' && data[10] == 'B' && data[11] == 'P') {
                return "image/webp";
            }
            return null;
        }
    }
}
