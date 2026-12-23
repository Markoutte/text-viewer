package com.markoutte.textviewer;

import android.content.Context;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.util.Xml;

import org.xmlpull.v1.XmlPullParser;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** Extracts an EPUB archive and renders its spine into a safe combined HTML preview. */
final class EpubParser {
    private static final int MAX_ENTRY_BYTES = 24 * 1024 * 1024;
    private static final long MAX_TOTAL_BYTES = 64L * 1024 * 1024;
    private static final Pattern ENTITY_PATTERN = Pattern.compile("&([A-Za-z][A-Za-z0-9]+);");
    private static final Pattern DOCTYPE_PATTERN = Pattern.compile("(?is)<!DOCTYPE[^>]*>");
    private static final Pattern URL_PATTERN = Pattern.compile(
            "(?i)url\\(\\s*(['\"]?)([^)'\"\\s]+)\\1\\s*\\)");
    private static final Map<String, String> HTML_ENTITIES = new HashMap<>();

    static {
        HTML_ENTITIES.put("nbsp", "\u00A0");
        HTML_ENTITIES.put("mdash", "\u2014");
        HTML_ENTITIES.put("ndash", "\u2013");
        HTML_ENTITIES.put("hellip", "\u2026");
        HTML_ENTITIES.put("laquo", "\u00AB");
        HTML_ENTITIES.put("raquo", "\u00BB");
        HTML_ENTITIES.put("lsquo", "\u2018");
        HTML_ENTITIES.put("rsquo", "\u2019");
        HTML_ENTITIES.put("ldquo", "\u201C");
        HTML_ENTITIES.put("rdquo", "\u201D");
        HTML_ENTITIES.put("copy", "\u00A9");
        HTML_ENTITIES.put("reg", "\u00AE");
        HTML_ENTITIES.put("trade", "\u2122");
        HTML_ENTITIES.put("times", "\u00D7");
        HTML_ENTITIES.put("middot", "\u00B7");
        HTML_ENTITIES.put("bull", "\u2022");
        HTML_ENTITIES.put("deg", "\u00B0");
        HTML_ENTITIES.put("euro", "\u20AC");
        HTML_ENTITIES.put("pound", "\u00A3");
        HTML_ENTITIES.put("yen", "\u00A5");
        HTML_ENTITIES.put("cent", "\u00A2");
        HTML_ENTITIES.put("sect", "\u00A7");
        HTML_ENTITIES.put("para", "\u00B6");
        HTML_ENTITIES.put("plusmn", "\u00B1");
        HTML_ENTITIES.put("frac12", "\u00BD");
        HTML_ENTITIES.put("frac14", "\u00BC");
        HTML_ENTITIES.put("frac34", "\u00BE");
        HTML_ENTITIES.put("sup2", "\u00B2");
        HTML_ENTITIES.put("sup3", "\u00B3");
        HTML_ENTITIES.put("shy", "\u00AD");
        HTML_ENTITIES.put("thinsp", "\u2009");
        HTML_ENTITIES.put("ensp", "\u2002");
        HTML_ENTITIES.put("emsp", "\u2003");
        HTML_ENTITIES.put("minus", "\u2212");
    }

    private static int sessionCounter;

    private EpubParser() {
    }

    static final class Result {
        final String html;
        final String plainText;
        final File resourceRoot;

        Result(String html, String plainText, File resourceRoot) {
            this.html = html;
            this.plainText = plainText;
            this.resourceRoot = resourceRoot;
        }
    }

    static void deleteDirectory(File file) {
        if (file == null) return;
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) deleteDirectory(child);
            }
        }
        //noinspection ResultOfMethodCallIgnored
        file.delete();
    }

    static Result parse(Context context, byte[] zipBytes, boolean dark) throws Exception {
        if (zipBytes == null || zipBytes.length == 0) throw new IOException("Empty EPUB");
        int session;
        synchronized (EpubParser.class) {
            session = ++sessionCounter;
        }
        File root = new File(context.getCacheDir(),
                "epub-" + System.currentTimeMillis() + "-" + session);
        if (!root.mkdirs()) throw new IOException("Could not create EPUB cache");
        try {
            Map<String, File> files = new LinkedHashMap<>();
            extractZip(zipBytes, root, files);
            rewriteExternalCss(files);
            String containerXml = readTextFile(files.get("META-INF/container.xml"));
            String opfPath = findOpfPath(containerXml, files);
            if (opfPath == null) throw new IOException("EPUB package not found");
            File opfFile = files.get(opfPath);
            if (opfFile == null) throw new IOException("EPUB package missing");
            String opfXml = readTextFile(opfFile);
            Node opfDocument = parseXml(sanitizeEntities(stripDoctype(opfXml)));
            Node opf = child(opfDocument, "package");
            if (opf == null) opf = opfDocument;
            String opfDirectory = directoryOf(opfPath);
            Node manifest = child(opf, "manifest");
            Node spine = child(opf, "spine");
            Map<String, ManifestItem> items = new HashMap<>();
            ManifestItem cover = null;
            if (manifest != null) {
                for (Node itemNode : childNodes(manifest, "item")) {
                    String id = attr(itemNode, "id");
                    String href = attr(itemNode, "href");
                    String path = resolvePath(opfDirectory, href);
                    String mediaType = attr(itemNode, "media-type");
                    String properties = attr(itemNode, "properties");
                    if (id == null || path == null || !files.containsKey(path)) continue;
                    ManifestItem item = new ManifestItem(id, path, mediaType, properties);
                    items.put(id, item);
                    if (properties != null && properties.contains("cover-image")) {
                        cover = item;
                    }
                }
            }
            Node metadata = child(opf, "metadata");
            String bookTitle = "";
            List<String> authors = new ArrayList<>();
            if (metadata != null) {
                for (Node node : childNodes(metadata, "title")) {
                    String text = collapse(textOf(node));
                    if (!text.isEmpty() && bookTitle.isEmpty()) bookTitle = text;
                }
                Set<String> seenAuthors = new HashSet<>();
                for (Node node : childNodes(metadata, "creator")) {
                    String text = collapse(textOf(node));
                    if (!text.isEmpty() && seenAuthors.add(text)) authors.add(text);
                }
                for (Node node : childNodes(metadata, "meta")) {
                    if (cover == null && "cover".equalsIgnoreCase(attr(node, "name"))) {
                        String coverId = attr(node, "content");
                        if (coverId != null) cover = items.get(coverId);
                    }
                }
            }
            List<String> spinePaths = new ArrayList<>();
            if (spine != null) {
                for (Node itemref : childNodes(spine, "itemref")) {
                    if ("no".equalsIgnoreCase(attr(itemref, "linear"))) continue;
                    String idref = attr(itemref, "idref");
                    ManifestItem item = idref == null ? null : items.get(idref);
                    if (item != null && files.containsKey(item.path)) {
                        spinePaths.add(item.path);
                    }
                }
            }
            if (spinePaths.isEmpty()) {
                for (ManifestItem item : items.values()) {
                    String lower = item.path.toLowerCase(Locale.ROOT);
                    if (lower.endsWith(".xhtml") || lower.endsWith(".html")
                            || lower.endsWith(".htm")) {
                        spinePaths.add(item.path);
                    }
                }
            }
            Map<String, Integer> spineIndex = new HashMap<>();
            for (int i = 0; i < spinePaths.size(); i++) spineIndex.put(spinePaths.get(i), i);

            List<String> cssLinks = new ArrayList<>();
            Set<String> cssSeen = new HashSet<>();
            Map<String, int[]> imageSizes = new HashMap<>();
            StringBuilder content = new StringBuilder();
            TrackedStringBuilder plain = new TrackedStringBuilder();
            content.append("<div id=\"content\" class=\"epub-content\">");
            if (!bookTitle.isEmpty()) {
                content.append("<div class=\"epub-book-title\">").append(escape(bookTitle))
                        .append("</div>");
            }
            if (!authors.isEmpty()) {
                content.append("<div class=\"epub-authors\">")
                        .append(escape(join(authors, ", "))).append("</div>");
            }
            if (cover != null && isImagePath(cover.path) && files.containsKey(cover.path)) {
                content.append("<div class=\"epub-cover\"><img alt=\"\" src=\"/")
                        .append(encodePath(cover.path)).append("\"");
                int[] coverSize = imageDimensions(files.get(cover.path), imageSizes);
                if (coverSize != null) {
                    content.append(" width=\"").append(coverSize[0])
                            .append("\" height=\"").append(coverSize[1]).append("\"");
                }
                content.append(" loading=\"lazy\" decoding=\"async\"></div>");
            }
            int chapters = 0;
            for (int i = 0; i < spinePaths.size(); i++) {
                String path = spinePaths.get(i);
                File file = files.get(path);
                if (file == null) continue;
                String xhtml;
                try {
                    xhtml = readTextFile(file);
                } catch (Exception ignored) {
                    continue;
                }
                Node document;
                try {
                    document = parseXml(sanitizeEntities(stripDoctype(xhtml)));
                } catch (Exception ignored) {
                    continue;
                }
                collectChapterCss(document, path, files, cssLinks, cssSeen);
                Node body = firstDescendant(document, "body");
                if (body == null) body = document;
                Renderer renderer = new Renderer(path, i, spineIndex, files,
                        content, plain, imageSizes);
                content.append("<section class=\"epub-chapter\" id=\"epub-chapter-")
                        .append(i).append("\">");
                renderer.renderChildren(body);
                content.append("</section>");
                chapters++;
            }
            if (chapters == 0) {
                throw new IOException("EPUB has no readable chapters");
            }
            content.append("</div>");
            String html = PreviewHtml.epub(content.toString(), cssLinks, dark);
            return new Result(html, plain.toString().trim(), root);
        } catch (Exception failure) {
            deleteDirectory(root);
            throw failure;
        }
    }

    private static void rewriteExternalCss(Map<String, File> files) {
        for (Map.Entry<String, File> entry : new ArrayList<>(files.entrySet())) {
            String path = entry.getKey();
            if (path == null || !path.toLowerCase(Locale.ROOT).endsWith(".css")) continue;
            File file = entry.getValue();
            if (file == null || !file.isFile()) continue;
            try {
                String css = readTextFile(file);
                if (css == null) continue;
                String rewritten = rewriteCssUrls(css, directoryOf(path), files)
                        .replaceAll("(?i)(expression|javascript|behavior)\\s*[:(]", "");
                try (OutputStream out = new FileOutputStream(file)) {
                    out.write(rewritten.getBytes(StandardCharsets.UTF_8));
                }
            } catch (Exception ignored) {
                // Keep the original stylesheet if it cannot be rewritten.
            }
        }
    }

    private static void collectChapterCss(Node document, String chapterPath,
                                          Map<String, File> files,
                                          List<String> cssLinks, Set<String> seen) {
        String dir = directoryOf(chapterPath);
        for (Node link : descendants(document, "link")) {
            String rel = attr(link, "rel");
            if (rel == null || !rel.toLowerCase(Locale.ROOT).contains("stylesheet")) continue;
            String href = attr(link, "href");
            String path = resolvePath(dir, href);
            if (path == null || !files.containsKey(path)) continue;
            if (!path.toLowerCase(Locale.ROOT).endsWith(".css")) continue;
            if (seen.add(path)) cssLinks.add("/" + encodePath(path));
        }
        for (Node style : descendants(document, "style")) {
            String raw = rawText(style);
            if (raw == null || raw.trim().isEmpty()) continue;
            String css = rewriteCssUrls(raw, dir, files);
            css = css.replace("</style", "<\\/style");
            cssLinks.add("inline:" + css);
        }
    }

    private static void extractZip(byte[] data, File root, Map<String, File> files)
            throws IOException {
        String rootPath = root.getCanonicalPath();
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
                File output = new File(root, name);
                String outputPath = output.getCanonicalPath();
                if (!outputPath.startsWith(rootPath + File.separator)) continue;
                File parent = output.getParentFile();
                if (parent != null && !parent.isDirectory() && !parent.mkdirs()) continue;
                try (OutputStream out = new FileOutputStream(output)) {
                    int read;
                    long entryTotal = 0;
                    while ((read = zip.read(buffer)) != -1) {
                        entryTotal += read;
                        total += read;
                        if (entryTotal > MAX_ENTRY_BYTES || total > MAX_TOTAL_BYTES) {
                            throw new IOException("EPUB is too large");
                        }
                        out.write(buffer, 0, read);
                    }
                }
                files.put(name, output);
            }
        }
    }

    private static String findOpfPath(String containerXml, Map<String, File> files) {
        if (containerXml != null) {
            try {
                Node container = parseXml(sanitizeEntities(stripDoctype(containerXml)));
                for (Node rootfile : descendants(container, "rootfile")) {
                    String fullPath = attr(rootfile, "full-path");
                    if (fullPath != null) {
                        String path = resolvePath("", fullPath);
                        if (path != null && files.containsKey(path)) return path;
                    }
                }
            } catch (Exception ignored) {
                // Fall through to extension search.
            }
        }
        for (String path : files.keySet()) {
            if (path.toLowerCase(Locale.ROOT).endsWith(".opf")) return path;
        }
        return null;
    }

    private static final class ManifestItem {
        final String id;
        final String path;
        final String mediaType;
        final String properties;

        ManifestItem(String id, String path, String mediaType, String properties) {
            this.id = id;
            this.path = path;
            this.mediaType = mediaType;
            this.properties = properties;
        }
    }

    private static String readTextFile(File file) throws IOException {
        if (file == null || !file.isFile()) return null;
        TextLoader.Result result = TextLoader.loadFile(file, 8 * 1024 * 1024, false);
        if (!result.isBinary()) return result.text;
        try (InputStream input = new FileInputStream(file)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[16 * 1024];
            int read;
            while ((read = input.read(buffer)) != -1) out.write(buffer, 0, read);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static String stripDoctype(String xml) {
        if (xml == null) return "";
        return DOCTYPE_PATTERN.matcher(xml).replaceAll("");
    }

    private static String sanitizeEntities(String xml) {
        if (xml == null) return "";
        Matcher matcher = ENTITY_PATTERN.matcher(xml);
        StringBuffer out = new StringBuffer(xml.length());
        while (matcher.find()) {
            String name = matcher.group(1);
            String lower = name.toLowerCase(Locale.ROOT);
            String replacement;
            if ("amp".equals(lower) || "lt".equals(lower) || "gt".equals(lower)
                    || "quot".equals(lower) || "apos".equals(lower)) {
                replacement = matcher.group(0);
            } else {
                replacement = HTML_ENTITIES.get(lower);
                if (replacement == null) replacement = "";
            }
            matcher.appendReplacement(out, Matcher.quoteReplacement(replacement));
        }
        matcher.appendTail(out);
        return out.toString();
    }

    private static String directoryOf(String path) {
        if (path == null) return "";
        int slash = path.lastIndexOf('/');
        return slash >= 0 ? path.substring(0, slash + 1) : "";
    }

    private static String resolvePath(String baseDir, String href) {
        if (href == null) return null;
        String value = href.trim();
        int hash = value.indexOf('#');
        if (hash >= 0) value = value.substring(0, hash);
        int query = value.indexOf('?');
        if (query >= 0) value = value.substring(0, query);
        if (value.isEmpty()) return null;
        try {
            value = Uri.decode(value);
        } catch (Exception ignored) {
            // Keep the original spelling if percent-decoding fails.
        }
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
        return join(parts, "/");
    }

    private static String encodePath(String path) {
        return Uri.encode(path, "/");
    }

    private static boolean isImagePath(String path) {
        if (path == null) return false;
        String lower = path.toLowerCase(Locale.ROOT);
        return lower.endsWith(".png") || lower.endsWith(".jpg")
                || lower.endsWith(".jpeg") || lower.endsWith(".gif")
                || lower.endsWith(".webp") || lower.endsWith(".bmp")
                || lower.endsWith(".svg") || lower.endsWith(".avif");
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

    private static Node parseXml(String xml) throws Exception {
        XmlPullParser parser = Xml.newPullParser();
        try {
            parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false);
        } catch (Exception ignored) {
            // Namespace processing is optional.
        }
        parser.setInput(new StringReader(xml));
        Node root = new Node("#document");
        java.util.ArrayDeque<Node> stack = new java.util.ArrayDeque<>();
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
        if (parent == null) return result;
        collectDescendants(parent, name, result);
        return result;
    }

    private static void collectDescendants(Node parent, String name, List<Node> result) {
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

    private static String textOf(Node node) {
        return node == null ? "" : rawText(node);
    }

    private static String collapse(String value) {
        return value == null ? "" : value.replaceAll("\\s+", " ").trim();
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

    private static String rewriteCssUrls(String css, String baseDir, Map<String, File> files) {
        if (css == null || css.isEmpty()) return "";
        Matcher matcher = URL_PATTERN.matcher(css);
        StringBuffer out = new StringBuffer(css.length());
        while (matcher.find()) {
            String value = matcher.group(2);
            String replacement = value;
            String lower = value.toLowerCase(Locale.ROOT);
            if (!lower.startsWith("data:") && !lower.startsWith("http:")
                    && !lower.startsWith("https:") && !lower.startsWith("#")
                    && !lower.startsWith("blob:")) {
                String path = resolvePath(baseDir, value);
                if (path != null && files.containsKey(path)) {
                    replacement = "/" + encodePath(path);
                }
            }
            matcher.appendReplacement(out, Matcher.quoteReplacement(
                    "url(\"" + replacement + "\")"));
        }
        matcher.appendTail(out);
        return out.toString();
    }

    private static final class TrackedStringBuilder {
        private final StringBuilder value = new StringBuilder();

        void append(CharSequence text) {
            value.append(text);
        }

        void newline() {
            if (value.length() > 0 && value.charAt(value.length() - 1) != '\n') {
                value.append('\n');
            }
        }

        @Override
        public String toString() {
            return value.toString();
        }
    }

    private static int positiveDimension(String value) {
        if (value == null) return 0;
        String trimmed = value.trim();
        if (!trimmed.matches("[0-9]{1,5}")) return 0;
        try {
            int parsed = Integer.parseInt(trimmed);
            return parsed > 0 ? Math.min(parsed, 100000) : 0;
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }

    private static int[] imageDimensions(File file, Map<String, int[]> cache) {
        if (file == null || !file.isFile()) return null;
        String key;
        try {
            key = file.getCanonicalPath();
        } catch (Exception ignored) {
            key = file.getAbsolutePath();
        }
        if (cache.containsKey(key)) return cache.get(key);
        int[] result = null;
        String lower = file.getName().toLowerCase(Locale.ROOT);
        if (lower.endsWith(".svg")) {
            result = svgImageDimensions(file);
        } else {
            try {
                BitmapFactory.Options options = new BitmapFactory.Options();
                options.inJustDecodeBounds = true;
                BitmapFactory.decodeFile(file.getAbsolutePath(), options);
                if (options.outWidth > 0 && options.outHeight > 0) {
                    result = new int[]{options.outWidth, options.outHeight};
                }
            } catch (Throwable ignored) {
                result = null;
            }
        }
        cache.put(key, result);
        return result;
    }

    private static int[] svgImageDimensions(File file) {
        try {
            String text = readTextFile(file);
            if (text == null) return null;
            String head = text.substring(0, Math.min(text.length(), 4096));
            Matcher viewBox = Pattern.compile(
                    "(?i)viewBox\\s*=\\s*[\"']\\s*[-+0-9.eE]+\\s+[-+0-9.eE]+"
                            + "\\s+([0-9.]+)\\s+([0-9.]+)").matcher(head);
            double width = 0d;
            double height = 0d;
            if (viewBox.find()) {
                width = Double.parseDouble(viewBox.group(1));
                height = Double.parseDouble(viewBox.group(2));
            } else {
                Matcher w = Pattern.compile(
                        "(?i)\\bwidth\\s*=\\s*[\"']\\s*([0-9.]+)(?:px)?\\s*[\"']")
                        .matcher(head);
                Matcher h = Pattern.compile(
                        "(?i)\\bheight\\s*=\\s*[\"']\\s*([0-9.]+)(?:px)?\\s*[\"']")
                        .matcher(head);
                if (w.find()) width = Double.parseDouble(w.group(1));
                if (h.find()) height = Double.parseDouble(h.group(1));
            }
            if (width > 0d && height > 0d) {
                return new int[]{
                        Math.max(1, Math.min(100000, (int) Math.round(width))),
                        Math.max(1, Math.min(100000, (int) Math.round(height)))
                };
            }
        } catch (Throwable ignored) {
            // Missing or malformed SVG dimensions are optional.
        }
        return null;
    }

    private static final class Renderer {
        private final String chapterPath;
        private final String chapterDir;
        private final int chapterIndex;
        private final String idPrefix;
        private final Map<String, Integer> spineIndex;
        private final Map<String, File> files;
        private final StringBuilder out;
        private final TrackedStringBuilder plain;
        private final Map<String, int[]> imageSizes;

        Renderer(String chapterPath, int chapterIndex, Map<String, Integer> spineIndex,
                 Map<String, File> files, StringBuilder out, TrackedStringBuilder plain,
                 Map<String, int[]> imageSizes) {
            this.chapterPath = chapterPath;
            this.chapterDir = directoryOf(chapterPath);
            this.chapterIndex = chapterIndex;
            this.idPrefix = "epub-ch-" + chapterIndex + "-";
            this.spineIndex = spineIndex;
            this.files = files;
            this.out = out;
            this.plain = plain;
            this.imageSizes = imageSizes;
        }

        void renderChildren(Node node) {
            if (node == null) return;
            for (Object item : node.children) {
                if (item instanceof TextPart) appendText(((TextPart) item).value);
                else if (item instanceof Node) renderNode((Node) item);
            }
        }

        private void appendText(CharSequence raw) {
            if (raw == null) return;
            String text = raw.toString();
            out.append(escape(text));
            plain.append(text);
        }

        private void renderNode(Node node) {
            String name = node.name.toLowerCase(Locale.ROOT);
            switch (name) {
                case "script":
                case "style":
                case "head":
                case "title":
                case "meta":
                case "link":
                case "base":
                case "noscript":
                case "iframe":
                case "object":
                case "embed":
                case "form":
                case "input":
                case "button":
                case "select":
                case "textarea":
                case "canvas":
                case "template":
                case "svg":
                case "math":
                    return;
                case "br":
                    out.append("<br>");
                    plain.newline();
                    return;
                case "hr":
                    out.append("<hr>");
                    plain.newline();
                    return;
                case "img":
                    renderImage(node);
                    return;
                case "a":
                    renderLink(node);
                    return;
                case "body":
                    renderChildren(node);
                    return;
                case "p":
                case "div":
                case "section":
                case "article":
                case "aside":
                case "header":
                case "footer":
                case "main":
                case "figure":
                case "figcaption":
                case "blockquote":
                case "pre":
                case "ul":
                case "ol":
                case "li":
                case "dl":
                case "dt":
                case "dd":
                case "table":
                case "thead":
                case "tbody":
                case "tfoot":
                case "tr":
                case "th":
                case "td":
                case "caption": {
                    plain.newline();
                    out.append('<').append(name);
                    appendCommonAttributes(node, name);
                    out.append('>');
                    renderChildren(node);
                    out.append("</").append(name).append('>');
                    plain.newline();
                    return;
                }
                case "h1":
                case "h2":
                case "h3":
                case "h4":
                case "h5":
                case "h6": {
                    plain.newline();
                    out.append('<').append(name);
                    appendCommonAttributes(node, name);
                    out.append('>');
                    renderChildren(node);
                    out.append("</").append(name).append('>');
                    plain.newline();
                    return;
                }
                default:
                    if (isInlineTag(name)) {
                        out.append('<').append(name);
                        appendCommonAttributes(node, name);
                        out.append('>');
                        renderChildren(node);
                        out.append("</").append(name).append('>');
                    } else {
                        renderChildren(node);
                    }
                    return;
            }
        }

        private boolean isInlineTag(String name) {
            switch (name) {
                case "span":
                case "em":
                case "strong":
                case "b":
                case "i":
                case "u":
                case "s":
                case "strike":
                case "del":
                case "ins":
                case "sub":
                case "sup":
                case "small":
                case "big":
                case "code":
                case "kbd":
                case "samp":
                case "var":
                case "cite":
                case "q":
                case "abbr":
                case "mark":
                case "ruby":
                case "rt":
                case "rp":
                case "time":
                case "wbr":
                    return true;
                default:
                    return false;
            }
        }

        private void appendCommonAttributes(Node node, String tag) {
            String id = attr(node, "id");
            if (id != null && !id.isEmpty()) {
                out.append(" id=\"").append(escape(idPrefix + id)).append('"');
            }
            String cls = attr(node, "class");
            if (cls != null && !cls.isEmpty()) {
                out.append(" class=\"").append(escape(cls)).append('"');
            }
            String style = attr(node, "style");
            if (style != null && !style.trim().isEmpty()) {
                String sanitized = rewriteCssUrls(style, chapterDir, files)
                        .replaceAll("(?i)(expression|javascript|behavior)\\s*[:(]", "");
                out.append(" style=\"").append(escape(sanitized)).append('"');
            }
            if ("ol".equals(tag)) {
                String start = attr(node, "start");
                if (start != null && start.trim().matches("-?[0-9]{1,4}")) {
                    out.append(" start=\"").append(start.trim()).append('"');
                }
            }
            if ("th".equals(tag) || "td".equals(tag)) {
                appendDimension(node, "colspan");
                appendDimension(node, "rowspan");
                String align = attr(node, "align");
                if (align != null) {
                    String value = align.trim().toLowerCase(Locale.ROOT);
                    if ("left".equals(value) || "center".equals(value)
                            || "right".equals(value)) {
                        out.append(" align=\"").append(value).append('"');
                    }
                }
            }
            if ("img".equals(tag)) {
                appendDimension(node, "width");
                appendDimension(node, "height");
            }
        }

        private void appendDimension(Node node, String name) {
            String value = attr(node, name);
            if (value == null) return;
            String trimmed = value.trim();
            if (trimmed.matches("[0-9]{1,4}")) {
                out.append(' ').append(name).append("=\"").append(trimmed).append('"');
            }
        }

        private void renderImage(Node node) {
            String src = attr(node, "src");
            String resolved = resolveResourceUrl(src);
            if (resolved == null) return;
            out.append("<img class=\"epub-image");
            String cls = attr(node, "class");
            if (cls != null && !cls.isEmpty()) {
                out.append(' ').append(escape(cls));
            }
            out.append("\" src=\"").append(escape(resolved)).append("\" alt=\"")
                    .append(escape(attr(node, "alt") == null ? "" : attr(node, "alt")))
                    .append("\"");
            String style = attr(node, "style");
            if (style != null && !style.trim().isEmpty()) {
                String sanitized = rewriteCssUrls(style, chapterDir, files)
                        .replaceAll("(?i)(expression|javascript|behavior)\\s*[:(]", "");
                out.append(" style=\"").append(escape(sanitized)).append('\"');
            }
            int width = positiveDimension(attr(node, "width"));
            int height = positiveDimension(attr(node, "height"));
            String localPath = resolveLocalResourcePath(src);
            File imageFile = localPath == null ? null : files.get(localPath);
            int[] dimensions = imageDimensions(imageFile, imageSizes);
            if (dimensions != null) {
                if (width <= 0) width = dimensions[0];
                if (height <= 0) height = dimensions[1];
            }
            if (width > 0) {
                out.append(" width=\"").append(width).append('\"');
            }
            if (height > 0) {
                out.append(" height=\"").append(height).append('\"');
            }
            out.append(" loading=\"lazy\" decoding=\"async\">");
        }

        private void renderLink(Node node) {
            String href = attr(node, "href");
            String resolved = resolveLinkUrl(href);
            String anchorId = attr(node, "id");
            if (anchorId == null || anchorId.isEmpty()) anchorId = attr(node, "name");
            if (resolved == null) {
                if (anchorId != null && !anchorId.isEmpty()) {
                    out.append("<a id=\"").append(escape(idPrefix + anchorId)).append("\">");
                    renderChildren(node);
                    out.append("</a>");
                } else {
                    renderChildren(node);
                }
                return;
            }
            out.append("<a href=\"").append(escape(resolved)).append('"');
            if (anchorId != null && !anchorId.isEmpty()) {
                out.append(" id=\"").append(escape(idPrefix + anchorId)).append('"');
            }
            String cls = attr(node, "class");
            if (cls != null && !cls.isEmpty()) {
                out.append(" class=\"").append(escape(cls)).append('"');
            }
            String title = attr(node, "title");
            if (title != null && !title.isEmpty()) {
                out.append(" title=\"").append(escape(title)).append('"');
            }
            out.append('>');
            renderChildren(node);
            out.append("</a>");
        }

        private String resolveLocalResourcePath(String raw) {
            if (raw == null) return null;
            String value = raw.trim();
            if (value.isEmpty() || value.startsWith("#")) return null;
            String lower = value.toLowerCase(Locale.ROOT);
            if (lower.startsWith("data:") || lower.startsWith("http:")
                    || lower.startsWith("https:") || lower.startsWith("//")) {
                return null;
            }
            return resolvePath(chapterDir, value);
        }

        private String resolveResourceUrl(String raw) {
            if (raw == null) return null;
            String value = raw.trim();
            if (value.isEmpty()) return null;
            String lower = value.toLowerCase(Locale.ROOT);
            if (lower.startsWith("data:") || lower.startsWith("http:")
                    || lower.startsWith("https:") || lower.startsWith("//")) {
                return value;
            }
            if (value.startsWith("#")) return value;
            String path = resolvePath(chapterDir, value);
            if (path == null || !files.containsKey(path)) return null;
            return "/" + encodePath(path);
        }

        private String resolveLinkUrl(String raw) {
            if (raw == null) return null;
            String value = raw.trim();
            if (value.isEmpty()) return null;
            String lower = value.toLowerCase(Locale.ROOT);
            if (lower.startsWith("http:") || lower.startsWith("https:")
                    || lower.startsWith("mailto:") || lower.startsWith("tel:")) {
                return value;
            }
            int hash = value.indexOf('#');
            String base = hash >= 0 ? value.substring(0, hash) : value;
            String fragment = hash >= 0 ? value.substring(hash + 1) : "";
            if (base.isEmpty()) {
                return "#" + idPrefix + Uri.decode(fragment);
            }
            int query = base.indexOf('?');
            if (query >= 0) base = base.substring(0, query);
            String path = resolvePath(chapterDir, base);
            if (path == null) return null;
            Integer targetIndex = spineIndex.get(path);
            if (targetIndex != null) {
                if (!fragment.isEmpty()) {
                    return "#epub-ch-" + targetIndex + "-" + Uri.decode(fragment);
                }
                return "#epub-chapter-" + targetIndex;
            }
            if (files.containsKey(path)) {
                return "/" + encodePath(path);
            }
            return null;
        }
    }
}
