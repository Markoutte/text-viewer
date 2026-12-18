package com.markoutte.textviewer;

import java.io.ByteArrayOutputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.Inflater;

/**
 * Lightweight, dependency-free PDF text extractor used to build a selectable text layer
 * over the rendered PDF page images. It understands the common PDF features used by
 * text PDFs: classic objects, object streams, Flate-compressed streams, page trees,
 * simple and composite fonts, ToUnicode CMaps and the text-showing operators.
 */
final class PdfTextExtractor {

    private static final int MAX_OBJECTS = 200_000;
    private static final int MAX_DECODED_STREAM = 16 * 1024 * 1024;
    private static final int MAX_CONTENT_BYTES = 8 * 1024 * 1024;
    private static final int MAX_GLYPHS_PER_PAGE = 80_000;

    private static final Pattern OBJECT_HEADER = Pattern.compile(
            "(?<![0-9])([0-9]{1,9})[ \\t\\r\\n\\f\\u0000]+([0-9]{1,5})"
                    + "[ \\t\\r\\n\\f\\u0000]+obj\\b");

    static final class PageText {
        final double width;
        final double height;
        final List<Line> lines = new ArrayList<>();

        PageText(double width, double height) {
            this.width = width;
            this.height = height;
        }
    }

    static final class OutlineItem {
        final String title;
        final int page;
        final List<OutlineItem> children = new ArrayList<>();

        OutlineItem(String title, int page) {
            this.title = title;
            this.page = page;
        }
    }

    static final class Extracted {
        final List<PageText> pages;
        final List<OutlineItem> outline;

        Extracted(List<PageText> pages, List<OutlineItem> outline) {
            this.pages = pages;
            this.outline = outline;
        }
    }

    /** A parsed PDF whose pages can be extracted incrementally and in any order. */
    static final class Document {
        private final TreeMap<Integer, Obj> objects;
        private final List<PageDef> pages;

        Document(TreeMap<Integer, Obj> objects, List<PageDef> pages) {
            this.objects = objects;
            this.pages = pages;
        }

        int getPageCount() {
            return pages.size();
        }

        List<OutlineItem> extractOutline() {
            try {
                return PdfTextExtractor.extractOutline(objects, pages);
            } catch (Throwable ignored) {
                return Collections.emptyList();
            }
        }

        PageText extractPage(int index) {
            if (index < 0 || index >= pages.size()) return new PageText(1, 1);
            try {
                return PdfTextExtractor.extractPage(objects, pages.get(index));
            } catch (Throwable ignored) {
                return new PageText(1, 1);
            }
        }
    }

    interface ProgressListener {
        int STAGE_PARSE = 0;
        int STAGE_OBJECT_STREAMS = 1;
        int STAGE_PAGE_TREE = 2;

        void onProgress(int stage, int percent);
    }

    static Document openDocument(byte[] data) throws Exception {
        return openDocument(data, null);
    }

    static Document openDocument(byte[] data, ProgressListener listener) throws Exception {
        if (data == null || data.length == 0) {
            if (listener != null) {
                listener.onProgress(ProgressListener.STAGE_PARSE, 100);
                listener.onProgress(ProgressListener.STAGE_OBJECT_STREAMS, 100);
                listener.onProgress(ProgressListener.STAGE_PAGE_TREE, 100);
            }
            return new Document(new TreeMap<>(), new ArrayList<>());
        }
        if (listener != null) {
            listener.onProgress(ProgressListener.STAGE_PARSE, 0);
            listener.onProgress(ProgressListener.STAGE_OBJECT_STREAMS, 0);
            listener.onProgress(ProgressListener.STAGE_PAGE_TREE, 0);
        }
        Parser parser = new Parser(data);
        TreeMap<Integer, Obj> objects = parser.parseObjects(listener);
        if (listener != null) {
            listener.onProgress(ProgressListener.STAGE_OBJECT_STREAMS, 0);
        }
        expandObjectStreams(objects, listener);
        if (listener != null) {
            listener.onProgress(ProgressListener.STAGE_OBJECT_STREAMS, 100);
            listener.onProgress(ProgressListener.STAGE_PAGE_TREE, 0);
        }
        List<PageDef> pages = collectPages(objects);
        if (listener != null) {
            listener.onProgress(ProgressListener.STAGE_PAGE_TREE, 100);
        }
        return new Document(objects, pages);
    }

    static final class Line {
        final double x;
        final double y;
        final double width;
        final double height;
        final double rotate;
        final String text;

        Line(double x, double y, double width, double height, double rotate, String text) {
            this.x = x;
            this.y = y;
            this.width = width;
            this.height = height;
            this.rotate = rotate;
            this.text = text;
        }
    }

    private PdfTextExtractor() {
    }

    static List<PageText> extract(byte[] data) {
        return extractDocument(data).pages;
    }

    static Extracted extractDocument(byte[] data) {
        if (data == null || data.length == 0) {
            return new Extracted(Collections.emptyList(), Collections.emptyList());
        }
        try {
            Document document = openDocument(data);
            List<PageText> result = new ArrayList<>();
            for (int i = 0; i < document.getPageCount(); i++) {
                result.add(document.extractPage(i));
            }
            return new Extracted(result, document.extractOutline());
        } catch (Throwable ignored) {
            return new Extracted(Collections.emptyList(), Collections.emptyList());
        }
    }

    // ---------------------------------------------------------------------
    // PDF object model and parser
    // ---------------------------------------------------------------------

    private static final class Obj {
        static final int NULL = 0;
        static final int BOOL = 1;
        static final int NUMBER = 2;
        static final int NAME = 3;
        static final int STRING = 4;
        static final int ARRAY = 5;
        static final int DICT = 6;
        static final int REF = 7;

        int type;
        boolean boolValue;
        double number;
        String text;
        List<Obj> array;
        Map<String, Obj> dict;
        int refNum;
        int refGen;
        byte[] stream;

        static Obj ofNull() {
            Obj o = new Obj();
            o.type = NULL;
            return o;
        }

        static Obj ofBool(boolean value) {
            Obj o = new Obj();
            o.type = BOOL;
            o.boolValue = value;
            return o;
        }

        static Obj ofNumber(double value) {
            Obj o = new Obj();
            o.type = NUMBER;
            o.number = value;
            return o;
        }

        static Obj ofName(String value) {
            Obj o = new Obj();
            o.type = NAME;
            o.text = value;
            return o;
        }

        static Obj ofString(String value) {
            Obj o = new Obj();
            o.type = STRING;
            o.text = value == null ? "" : value;
            return o;
        }

        static Obj ofArray(List<Obj> value) {
            Obj o = new Obj();
            o.type = ARRAY;
            o.array = value;
            return o;
        }

        static Obj ofDict(Map<String, Obj> value) {
            Obj o = new Obj();
            o.type = DICT;
            o.dict = value;
            return o;
        }

        static Obj ofRef(int num, int gen) {
            Obj o = new Obj();
            o.type = REF;
            o.refNum = num;
            o.refGen = gen;
            return o;
        }

        boolean isDict() {
            return type == DICT;
        }

        boolean isArray() {
            return type == ARRAY;
        }

        boolean isName() {
            return type == NAME;
        }

        boolean isNumber() {
            return type == NUMBER;
        }

        boolean isString() {
            return type == STRING;
        }
    }

    private static final class Cursor {
        final String s;
        final int len;
        int pos;

        Cursor(String s) {
            this.s = s;
            this.len = s.length();
        }
    }

    private static String bytesToString(byte[] bytes) {
        return new String(bytes, StandardCharsets.ISO_8859_1);
    }

    private static byte[] stringToBytes(String text) {
        if (text == null) return new byte[0];
        byte[] result = new byte[text.length()];
        for (int i = 0; i < text.length(); i++) {
            result[i] = (byte) (text.charAt(i) & 0xff);
        }
        return result;
    }

    private static boolean isPdfWhitespace(char c) {
        return c == '\0' || c == '\t' || c == '\n' || c == '\f' || c == '\r' || c == ' ';
    }

    private static boolean isPdfDelimiter(char c) {
        return c == '(' || c == ')' || c == '<' || c == '>' || c == '['
                || c == ']' || c == '{' || c == '}' || c == '/' || c == '%';
    }

    private static void skipWs(Cursor c) {
        while (c.pos < c.len) {
            char ch = c.s.charAt(c.pos);
            if (isPdfWhitespace(ch)) {
                c.pos++;
            } else if (ch == '%') {
                while (c.pos < c.len && c.s.charAt(c.pos) != '\n'
                        && c.s.charAt(c.pos) != '\r') {
                    c.pos++;
                }
            } else {
                break;
            }
        }
    }

    private static Obj parseValue(Cursor c, int depth) {
        if (depth > 64) return null;
        skipWs(c);
        if (c.pos >= c.len) return null;
        char ch = c.s.charAt(c.pos);
        if (ch == '/') return parseName(c);
        if (ch == '(') return parseLiteralString(c);
        if (ch == '<') {
            if (c.pos + 1 < c.len && c.s.charAt(c.pos + 1) == '<') {
                return parseDict(c, depth);
            }
            return parseHexString(c);
        }
        if (ch == '[') return parseArray(c, depth);
        if (ch == '+' || ch == '-' || ch == '.' || (ch >= '0' && ch <= '9')) {
            return parseNumberOrRef(c);
        }
        if (ch == ']' || ch == '>' || ch == ')' || ch == '}' || ch == '{') {
            return null;
        }
        String word = readBareToken(c);
        if (word.isEmpty()) {
            c.pos++;
            return null;
        }
        if ("true".equals(word)) return Obj.ofBool(true);
        if ("false".equals(word)) return Obj.ofBool(false);
        if ("null".equals(word)) return Obj.ofNull();
        return null;
    }

    private static String readBareToken(Cursor c) {
        int start = c.pos;
        while (c.pos < c.len) {
            char ch = c.s.charAt(c.pos);
            if (isPdfWhitespace(ch) || isPdfDelimiter(ch)) break;
            c.pos++;
        }
        return c.s.substring(start, c.pos);
    }

    private static Obj parseName(Cursor c) {
        c.pos++; // '/'
        StringBuilder sb = new StringBuilder();
        while (c.pos < c.len) {
            char ch = c.s.charAt(c.pos);
            if (isPdfWhitespace(ch) || isPdfDelimiter(ch)) break;
            if (ch == '#' && c.pos + 2 < c.len) {
                int hi = hexValue(c.s.charAt(c.pos + 1));
                int lo = hexValue(c.s.charAt(c.pos + 2));
                if (hi >= 0 && lo >= 0) {
                    sb.append((char) ((hi << 4) | lo));
                    c.pos += 3;
                    continue;
                }
            }
            sb.append(ch);
            c.pos++;
        }
        return Obj.ofName(sb.toString());
    }

    private static Obj parseLiteralString(Cursor c) {
        c.pos++; // '('
        StringBuilder sb = new StringBuilder();
        int depth = 1;
        while (c.pos < c.len) {
            char ch = c.s.charAt(c.pos++);
            if (ch == '(') {
                depth++;
                sb.append(ch);
            } else if (ch == ')') {
                depth--;
                if (depth == 0) break;
                sb.append(ch);
            } else if (ch == '\\') {
                if (c.pos >= c.len) break;
                char esc = c.s.charAt(c.pos++);
                switch (esc) {
                    case 'n':
                        sb.append('\n');
                        break;
                    case 'r':
                        sb.append('\r');
                        break;
                    case 't':
                        sb.append('\t');
                        break;
                    case 'b':
                        sb.append('\b');
                        break;
                    case 'f':
                        sb.append('\f');
                        break;
                    case '(':
                    case ')':
                    case '\\':
                        sb.append(esc);
                        break;
                    case '\r':
                        if (c.pos < c.len && c.s.charAt(c.pos) == '\n') c.pos++;
                        break;
                    case '\n':
                        break;
                    default:
                        if (esc >= '0' && esc <= '7') {
                            int value = esc - '0';
                            for (int i = 0; i < 2 && c.pos < c.len; i++) {
                                char d = c.s.charAt(c.pos);
                                if (d < '0' || d > '7') break;
                                value = (value << 3) | (d - '0');
                                c.pos++;
                            }
                            sb.append((char) (value & 0xff));
                        } else {
                            sb.append(esc);
                        }
                        break;
                }
            } else if (ch == '\r') {
                if (c.pos < c.len && c.s.charAt(c.pos) == '\n') c.pos++;
                sb.append('\n');
            } else {
                sb.append(ch);
            }
        }
        return Obj.ofString(sb.toString());
    }

    private static Obj parseHexString(Cursor c) {
        c.pos++; // '<'
        StringBuilder hex = new StringBuilder();
        while (c.pos < c.len) {
            char ch = c.s.charAt(c.pos++);
            if (ch == '>') break;
            if (isPdfWhitespace(ch)) continue;
            if (hexValue(ch) >= 0) hex.append(ch);
        }
        if ((hex.length() & 1) != 0) hex.append('0');
        StringBuilder bytes = new StringBuilder(hex.length() / 2);
        for (int i = 0; i + 1 < hex.length(); i += 2) {
            int hi = hexValue(hex.charAt(i));
            int lo = hexValue(hex.charAt(i + 1));
            if (hi >= 0 && lo >= 0) bytes.append((char) ((hi << 4) | lo));
        }
        return Obj.ofString(bytes.toString());
    }

    private static int hexValue(char ch) {
        if (ch >= '0' && ch <= '9') return ch - '0';
        if (ch >= 'a' && ch <= 'f') return ch - 'a' + 10;
        if (ch >= 'A' && ch <= 'F') return ch - 'A' + 10;
        return -1;
    }

    private static Obj parseArray(Cursor c, int depth) {
        c.pos++; // '['
        List<Obj> items = new ArrayList<>();
        int guard = 0;
        while (c.pos < c.len && guard++ < 500_000) {
            skipWs(c);
            if (c.pos >= c.len) break;
            if (c.s.charAt(c.pos) == ']') {
                c.pos++;
                break;
            }
            int before = c.pos;
            Obj value = parseValue(c, depth + 1);
            if (value == null) {
                if (c.pos == before) c.pos++;
                continue;
            }
            items.add(value);
            if (items.size() > 1_000_000) break;
        }
        return Obj.ofArray(items);
    }

    private static Obj parseDict(Cursor c, int depth) {
        c.pos += 2; // '<<'
        Map<String, Obj> map = new LinkedHashMap<>();
        int guard = 0;
        while (c.pos < c.len && guard++ < 100_000) {
            skipWs(c);
            if (c.pos + 1 < c.len && c.s.charAt(c.pos) == '>' 
                    && c.s.charAt(c.pos + 1) == '>') {
                c.pos += 2;
                break;
            }
            if (c.pos >= c.len) break;
            Obj key = parseValue(c, depth + 1);
            if (key == null) {
                c.pos++;
                continue;
            }
            if (!key.isName()) continue;
            skipWs(c);
            Obj value = parseValue(c, depth + 1);
            if (value == null) value = Obj.ofNull();
            map.put(key.text, value);
        }
        return Obj.ofDict(map);
    }

    private static Obj parseNumberOrRef(Cursor c) {
        int start = c.pos;
        while (c.pos < c.len) {
            char ch = c.s.charAt(c.pos);
            if ((ch >= '0' && ch <= '9') || ch == '+' || ch == '-' || ch == '.') {
                c.pos++;
            } else {
                break;
            }
        }
        String token = c.s.substring(start, c.pos);
        double number;
        try {
            number = Double.parseDouble(token);
        } catch (Exception e) {
            number = 0;
        }
        boolean integerToken = token.matches("[+-]?[0-9]+");
        if (integerToken) {
            int save = c.pos;
            skipWs(c);
            int secondStart = c.pos;
            while (c.pos < c.len) {
                char ch = c.s.charAt(c.pos);
                if (ch >= '0' && ch <= '9') c.pos++;
                else break;
            }
            if (c.pos > secondStart) {
                String genText = c.s.substring(secondStart, c.pos);
                skipWs(c);
                if (c.pos < c.len && c.s.charAt(c.pos) == 'R') {
                    char after = c.pos + 1 < c.len ? c.s.charAt(c.pos + 1) : ' ';
                    if (isPdfWhitespace(after) || isPdfDelimiter(after)) {
                        c.pos++;
                        try {
                            int num = Integer.parseInt(token);
                            int gen = Integer.parseInt(genText);
                            return Obj.ofRef(num, gen);
                        } catch (Exception ignored) {
                            // Fall through to plain number.
                        }
                    }
                }
            }
            c.pos = save;
        }
        return Obj.ofNumber(number);
    }

    private static final class Parser {
        final byte[] source;
        final String s;
        final int len;

        Parser(byte[] data) {
            source = data;
            s = bytesToString(data);
            len = s.length();
        }

        TreeMap<Integer, Obj> parseObjects(ProgressListener listener) {
            TreeMap<Integer, Obj> objects = new TreeMap<>();
            Matcher matcher = OBJECT_HEADER.matcher(s);
            int search = 0;
            int count = 0;
            int lastPercent = -1;
            while (search < len && count < MAX_OBJECTS) {
                matcher.region(search, len);
                if (!matcher.find()) break;
                int objNum;
                try {
                    objNum = Integer.parseInt(matcher.group(1));
                } catch (Exception e) {
                    search = matcher.end();
                    continue;
                }
                Cursor c = new Cursor(s);
                c.pos = matcher.end();
                skipWs(c);
                Obj value = parseValue(c, 0);
                if (value == null) {
                    search = matcher.end();
                    continue;
                }
                skipWs(c);
                int nextSearch = c.pos;
                if (c.pos < len && s.startsWith("stream", c.pos)
                        && (c.pos + 6 >= len || isPdfWhitespace(s.charAt(c.pos + 6))
                        || isPdfDelimiter(s.charAt(c.pos + 6)))) {
                    int streamStart = c.pos + 6;
                    if (streamStart < len && s.charAt(streamStart) == '\r') {
                        streamStart++;
                        if (streamStart < len && s.charAt(streamStart) == '\n') {
                            streamStart++;
                        }
                    } else if (streamStart < len && s.charAt(streamStart) == '\n') {
                        streamStart++;
                    }
                    int length = -1;
                    if (value.isDict()) {
                        Obj lengthObj = resolve(value.dict.get("Length"), objects);
                        if (lengthObj != null && lengthObj.isNumber()) {
                            length = (int) lengthObj.number;
                        }
                    }
                    int endStream = -1;
                    if (length >= 0 && streamStart + length <= len) {
                        int candidate = streamStart + length;
                        while (candidate < len && isPdfWhitespace(s.charAt(candidate))) {
                            candidate++;
                        }
                        if (s.startsWith("endstream", candidate)) endStream = candidate;
                    }
                    if (endStream < 0) {
                        endStream = s.indexOf("endstream", streamStart);
                    }
                    if (endStream < 0) endStream = len;
                    int dataEnd = endStream;
                    if (length >= 0 && streamStart + length <= len
                            && streamStart + length <= dataEnd) {
                        dataEnd = streamStart + length;
                    } else {
                        while (dataEnd > streamStart
                                && (s.charAt(dataEnd - 1) == '\n'
                                || s.charAt(dataEnd - 1) == '\r')) {
                            dataEnd--;
                        }
                    }
                    value.stream = Arrays.copyOfRange(source, streamStart, dataEnd);
                    nextSearch = Math.min(len, endStream + 9);
                    if (value.isDict() && "ObjStm".equals(nameOf(value.dict.get("Type")))) {
                        // Parsed below after the main scan.
                    }
                }
                objects.put(objNum, value);
                search = nextSearch > matcher.end() ? nextSearch : matcher.end();
                count++;
                if (listener != null && len > 0) {
                    int percent = (int) Math.min(100L, (long) search * 100L / len);
                    if (percent != lastPercent) {
                        lastPercent = percent;
                        listener.onProgress(ProgressListener.STAGE_PARSE, percent);
                    }
                }
            }
            if (listener != null) {
                listener.onProgress(ProgressListener.STAGE_PARSE, 100);
            }
            return objects;
        }
    }

    private static Obj resolve(Obj value, Map<Integer, Obj> objects) {
        int guard = 0;
        while (value != null && value.type == Obj.REF && guard++ < 8) {
            value = objects.get(value.refNum);
        }
        return value;
    }

    private static String nameOf(Obj value) {
        Obj resolved = value;
        if (resolved != null && resolved.isName()) return resolved.text;
        return null;
    }

    private static String dictName(Map<String, Obj> dict, String key,
                                   Map<Integer, Obj> objects) {
        if (dict == null) return null;
        Obj value = resolve(dict.get(key), objects);
        return value != null && value.isName() ? value.text : null;
    }

    private static double dictNumber(Map<String, Obj> dict, String key,
                                     Map<Integer, Obj> objects, double fallback) {
        if (dict == null) return fallback;
        Obj value = resolve(dict.get(key), objects);
        return value != null && value.isNumber() ? value.number : fallback;
    }

    private static List<Obj> dictArray(Map<String, Obj> dict, String key,
                                       Map<Integer, Obj> objects) {
        if (dict == null) return null;
        Obj value = resolve(dict.get(key), objects);
        return value != null && value.isArray() ? value.array : null;
    }

    private static Map<String, Obj> dictDict(Map<String, Obj> dict, String key,
                                             Map<Integer, Obj> objects) {
        if (dict == null) return null;
        Obj value = resolve(dict.get(key), objects);
        return value != null && value.isDict() ? value.dict : null;
    }

    // ---------------------------------------------------------------------
    // Stream decoding and object streams
    // ---------------------------------------------------------------------

    private static byte[] decodeStream(Obj streamObj, Map<Integer, Obj> objects) {
        if (streamObj == null || streamObj.stream == null) return null;
        byte[] data = streamObj.stream;
        Obj filterValue = streamObj.isDict()
                ? streamObj.dict.get("Filter") : null;
        Obj decodeParmsValue = streamObj.isDict()
                ? streamObj.dict.get("DecodeParms") : null;
        List<String> filters = new ArrayList<>();
        resolveFilterNames(filterValue, objects, filters, 0);
        if (filters.isEmpty()) return data;
        Obj parmsResolved = resolve(decodeParmsValue, objects);
        List<Obj> parmsList = new ArrayList<>();
        if (parmsResolved != null && parmsResolved.isArray()) {
            for (Obj p : parmsResolved.array) parmsList.add(resolve(p, objects));
        } else if (parmsResolved != null && parmsResolved.isDict()) {
            parmsList.add(parmsResolved);
        }
        for (int i = 0; i < filters.size(); i++) {
            String filter = filters.get(i);
            if (filter == null) continue;
            if ("FlateDecode".equals(filter) || "Fl".equals(filter)) {
                data = inflate(data);
            } else if ("ASCIIHexDecode".equals(filter) || "AHx".equals(filter)) {
                data = decodeAsciiHex(data);
            } else if ("ASCII85Decode".equals(filter) || "A85".equals(filter)) {
                data = decodeAscii85(data);
            } else if ("RunLengthDecode".equals(filter) || "RL".equals(filter)) {
                data = decodeRunLength(data);
            } else if ("Crypt".equals(filter)) {
                // Identity crypt filter, no transformation.
            } else {
                // LZW and image-specific filters are not needed for text extraction.
                return data;
            }
            Obj parms = i < parmsList.size() ? parmsList.get(i) : null;
            if (parms != null && parms.isDict()) {
                data = applyPredictor(data, parms, objects);
            }
            if (data == null) return null;
        }
        return data;
    }

    private static void resolveFilterNames(Obj value, Map<Integer, Obj> objects,
                                           List<String> out, int depth) {
        if (value == null || depth > 8) return;
        Obj resolved = resolve(value, objects);
        if (resolved == null) return;
        if (resolved.isName()) {
            out.add(resolved.text);
        } else if (resolved.isArray()) {
            for (Obj item : resolved.array) {
                resolveFilterNames(item, objects, out, depth + 1);
            }
        }
    }

    private static byte[] inflate(byte[] data) {
        byte[] result = inflate(data, false);
        if (result == null) result = inflate(data, true);
        return result;
    }

    private static byte[] inflate(byte[] data, boolean raw) {
        Inflater inflater = new Inflater(raw);
        try {
            inflater.setInput(data);
            ByteArrayOutputStream out = new ByteArrayOutputStream(
                    Math.min(MAX_DECODED_STREAM, Math.max(256, data.length * 2)));
            byte[] buffer = new byte[8192];
            int idle = 0;
            while (!inflater.finished()) {
                int count = inflater.inflate(buffer);
                if (count > 0) {
                    out.write(buffer, 0, count);
                    idle = 0;
                    if (out.size() > MAX_DECODED_STREAM) break;
                } else {
                    if (inflater.needsInput() || inflater.needsDictionary()) break;
                    if (++idle > 8) break;
                }
            }
            byte[] result = out.toByteArray();
            if (result.length == 0 && data.length > 0) return null;
            return result;
        } catch (Throwable ignored) {
            return null;
        } finally {
            try {
                inflater.end();
            } catch (Throwable ignored) {
                // Ignore.
            }
        }
    }

    private static byte[] decodeAsciiHex(byte[] data) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(data.length / 2);
        int high = -1;
        for (byte b : data) {
            char ch = (char) (b & 0xff);
            if (ch == '>') break;
            if (isPdfWhitespace(ch)) continue;
            int v = hexValue(ch);
            if (v < 0) continue;
            if (high < 0) {
                high = v;
            } else {
                out.write((high << 4) | v);
                high = -1;
            }
        }
        if (high >= 0) out.write(high << 4);
        return out.toByteArray();
    }

    private static byte[] decodeAscii85(byte[] data) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(data.length);
        long tuple = 0;
        int count = 0;
        for (int i = 0; i < data.length; i++) {
            int c = data[i] & 0xff;
            if (isPdfWhitespace((char) c)) continue;
            if (c == '~') break;
            if (c == 'z' && count == 0) {
                out.write(0);
                out.write(0);
                out.write(0);
                out.write(0);
                continue;
            }
            if (c < '!' || c > 'u') continue;
            tuple = tuple * 85 + (c - '!');
            count++;
            if (count == 5) {
                out.write((int) (tuple >> 24));
                out.write((int) (tuple >> 16));
                out.write((int) (tuple >> 8));
                out.write((int) tuple);
                tuple = 0;
                count = 0;
            }
        }
        if (count > 1) {
            for (int i = count; i < 5; i++) tuple = tuple * 85 + 84;
            for (int i = 0; i < count - 1; i++) {
                out.write((int) (tuple >> (24 - i * 8)));
            }
        }
        return out.toByteArray();
    }

    private static byte[] decodeRunLength(byte[] data) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(data.length * 2);
        int i = 0;
        while (i < data.length) {
            int length = data[i++] & 0xff;
            if (length == 128) break;
            if (length < 128) {
                int count = length + 1;
                for (int j = 0; j < count && i < data.length; j++) out.write(data[i++]);
            } else {
                if (i >= data.length) break;
                int value = data[i++] & 0xff;
                for (int j = 0; j < 257 - length; j++) out.write(value);
            }
            if (out.size() > MAX_DECODED_STREAM) break;
        }
        return out.toByteArray();
    }

    private static byte[] applyPredictor(byte[] data, Obj parms, Map<Integer, Obj> objects) {
        if (data == null || parms == null || !parms.isDict()) return data;
        int predictor = (int) dictNumber(parms.dict, "Predictor", objects, 1);
        if (predictor <= 1) return data;
        int colors = Math.max(1, (int) dictNumber(parms.dict, "Colors", objects, 1));
        int bpc = Math.max(1, (int) dictNumber(parms.dict, "BitsPerComponent", objects, 8));
        int columns = Math.max(1, (int) dictNumber(parms.dict, "Columns", objects, 1));
        int rowBytes = (colors * bpc * columns + 7) / 8;
        if (rowBytes <= 0) return data;
        if (predictor == 2) {
            // TIFF predictor (8-bit components, the common case).
            if (bpc != 8) return data;
            ByteArrayOutputStream out = new ByteArrayOutputStream(data.length);
            for (int row = 0; row + rowBytes <= data.length; row += rowBytes) {
                int[] prev = new int[colors];
                for (int col = 0; col < rowBytes; col++) {
                    int idx = col % colors;
                    int value = (data[row + col] & 0xff);
                    value = (value + prev[idx]) & 0xff;
                    prev[idx] = value;
                    out.write(value);
                }
            }
            return out.toByteArray();
        }
        if (predictor < 10) return data;
        int bytesPerPixel = Math.max(1, (colors * bpc + 7) / 8);
        ByteArrayOutputStream out = new ByteArrayOutputStream(data.length);
        byte[] previous = new byte[rowBytes];
        int pos = 0;
        while (pos < data.length) {
            int filter = data[pos++] & 0xff;
            if (pos + rowBytes > data.length) break;
            byte[] row = new byte[rowBytes];
            for (int i = 0; i < rowBytes; i++) {
                int raw = data[pos + i] & 0xff;
                int left = i >= bytesPerPixel ? (row[i - bytesPerPixel] & 0xff) : 0;
                int up = previous[i] & 0xff;
                int upLeft = i >= bytesPerPixel ? (previous[i - bytesPerPixel] & 0xff) : 0;
                int value;
                if (filter == 0) value = raw;
                else if (filter == 1) value = raw + left;
                else if (filter == 2) value = raw + up;
                else if (filter == 3) value = raw + ((left + up) >> 1);
                else if (filter == 4) {
                    int p = left + up - upLeft;
                    int pa = Math.abs(p - left);
                    int pb = Math.abs(p - up);
                    int pc = Math.abs(p - upLeft);
                    int pred = pa <= pb && pa <= pc ? left : (pb <= pc ? up : upLeft);
                    value = raw + pred;
                } else {
                    value = raw;
                }
                row[i] = (byte) value;
            }
            out.write(row, 0, rowBytes);
            previous = row;
            pos += rowBytes;
            if (out.size() > MAX_DECODED_STREAM) break;
        }
        return out.toByteArray();
    }

    private static void expandObjectStreams(TreeMap<Integer, Obj> objects,
                                            ProgressListener listener) {
        List<Map.Entry<Integer, Obj>> snapshot = new ArrayList<>(objects.entrySet());
        List<Map.Entry<Integer, Obj>> streams = new ArrayList<>();
        for (int i = 0; i < snapshot.size(); i++) {
            Map.Entry<Integer, Obj> entry = snapshot.get(i);
            Obj obj = entry.getValue();
            if (obj == null || !obj.isDict()) continue;
            if (!"ObjStm".equals(dictName(obj.dict, "Type", objects))) continue;
            streams.add(entry);
        }
        if (streams.isEmpty()) {
            if (listener != null) {
                listener.onProgress(ProgressListener.STAGE_OBJECT_STREAMS, 100);
            }
            return;
        }
        int threads = Math.min(4, Math.max(1,
                Runtime.getRuntime().availableProcessors() - 1));
        if (streams.size() <= 1 || threads <= 1) {
            int total = snapshot.size();
            int lastPercent = -1;
            for (int index = 0; index < snapshot.size(); index++) {
                if (listener != null && total > 0) {
                    int percent = (int) Math.min(100L, (long) (index + 1) * 100L / total);
                    if (percent != lastPercent) {
                        lastPercent = percent;
                        listener.onProgress(ProgressListener.STAGE_OBJECT_STREAMS, percent);
                    }
                }
                Obj obj = snapshot.get(index).getValue();
                if (obj == null || !obj.isDict()) continue;
                if (!"ObjStm".equals(dictName(obj.dict, "Type", objects))) continue;
                Map<Integer, Obj> decoded = decodeObjectStream(objects, obj);
                for (Map.Entry<Integer, Obj> item : decoded.entrySet()) {
                    if (!objects.containsKey(item.getKey())) {
                        objects.put(item.getKey(), item.getValue());
                    }
                }
            }
            if (listener != null) {
                listener.onProgress(ProgressListener.STAGE_OBJECT_STREAMS, 100);
            }
            return;
        }

        ExecutorService executor = Executors.newFixedThreadPool(threads, runnable -> {
            Thread thread = new Thread(runnable, "pdf-objstm");
            thread.setDaemon(true);
            return thread;
        });
        try {
            List<Future<Map<Integer, Obj>>> futures = new ArrayList<>(streams.size());
            for (int i = 0; i < streams.size(); i++) {
                final Obj obj = streams.get(i).getValue();
                futures.add(executor.submit(() -> {
                    try {
                        android.os.Process.setThreadPriority(
                                android.os.Process.THREAD_PRIORITY_BACKGROUND);
                    } catch (Throwable ignored) {
                        // Continue with the default priority if this fails.
                    }
                    return decodeObjectStream(objects, obj);
                }));
            }
            List<Map<Integer, Obj>> results = new ArrayList<>(streams.size());
            int lastPercent = -1;
            boolean interrupted = false;
            for (int i = 0; i < futures.size(); i++) {
                Map<Integer, Obj> decoded = null;
                while (true) {
                    try {
                        decoded = futures.get(i).get();
                        break;
                    } catch (InterruptedException e) {
                        interrupted = true;
                    } catch (Exception ignored) {
                        // Skip a damaged object stream; the rest remain usable.
                        break;
                    }
                }
                results.add(decoded);
                if (listener != null) {
                    int percent = (int) Math.min(100L,
                            (long) (i + 1) * 100L / futures.size());
                    if (percent != lastPercent) {
                        lastPercent = percent;
                        listener.onProgress(ProgressListener.STAGE_OBJECT_STREAMS, percent);
                    }
                }
            }
            if (interrupted) Thread.currentThread().interrupt();
            for (int i = 0; i < results.size(); i++) {
                Map<Integer, Obj> decoded = results.get(i);
                if (decoded == null) continue;
                for (Map.Entry<Integer, Obj> item : decoded.entrySet()) {
                    if (!objects.containsKey(item.getKey())) {
                        objects.put(item.getKey(), item.getValue());
                    }
                }
            }
        } finally {
            executor.shutdownNow();
        }
        if (listener != null) {
            listener.onProgress(ProgressListener.STAGE_OBJECT_STREAMS, 100);
        }
    }

    private static Map<Integer, Obj> decodeObjectStream(Map<Integer, Obj> objects, Obj obj) {
        Map<Integer, Obj> result = new LinkedHashMap<>();
        byte[] decoded = decodeStream(obj, objects);
        if (decoded == null || decoded.length == 0) return result;
        String streamText = bytesToString(decoded);
        Cursor header = new Cursor(streamText);
        int count = (int) dictNumber(obj.dict, "N", objects, 0);
        int first = (int) dictNumber(obj.dict, "First", objects, 0);
        if (count <= 0 || count > 50_000 || first <= 0 || first > streamText.length()) {
            return result;
        }
        int[] nums = new int[count];
        int[] offsets = new int[count];
        boolean valid = true;
        for (int i = 0; i < count; i++) {
            skipWs(header);
            Integer num = readInteger(header);
            skipWs(header);
            Integer off = readInteger(header);
            if (num == null || off == null) {
                valid = false;
                break;
            }
            nums[i] = num;
            offsets[i] = off;
        }
        if (!valid) return result;
        for (int i = 0; i < count; i++) {
            if (objects.containsKey(nums[i]) || result.containsKey(nums[i])) continue;
            int position = first + offsets[i];
            if (position < 0 || position >= streamText.length()) continue;
            Cursor valueCursor = new Cursor(streamText);
            valueCursor.pos = position;
            Obj value = parseValue(valueCursor, 0);
            if (value != null) result.put(nums[i], value);
        }
        return result;
    }

    private static Integer readInteger(Cursor c) {
        int start = c.pos;
        if (c.pos < c.len && (c.s.charAt(c.pos) == '-' || c.s.charAt(c.pos) == '+')) {
            c.pos++;
        }
        int digitsStart = c.pos;
        while (c.pos < c.len && c.s.charAt(c.pos) >= '0' && c.s.charAt(c.pos) <= '9') {
            c.pos++;
        }
        if (c.pos == digitsStart) {
            c.pos = start;
            return null;
        }
        try {
            return Integer.parseInt(c.s.substring(start, c.pos));
        } catch (Exception e) {
            return null;
        }
    }

    // ---------------------------------------------------------------------
    // Pages
    // ---------------------------------------------------------------------

    private static final class PageDef {
        Map<String, Obj> dict;
        Map<String, Obj> resources;
        double[] box;
        int rotate;
        int objectNumber;
    }

    private static final class Inherited {
        Map<String, Obj> resources;
        double[] mediaBox;
        double[] cropBox;
        int rotate;
    }

    private static List<PageDef> collectPages(TreeMap<Integer, Obj> objects) {
        List<PageDef> pages = new ArrayList<>();
        Obj catalog = null;
        for (Obj candidate : objects.values()) {
            if (candidate != null && candidate.isDict()
                    && "Catalog".equals(dictName(candidate.dict, "Type", objects))) {
                catalog = candidate;
            }
        }
        if (catalog != null) {
            Obj pagesRootRef = catalog.dict.get("Pages");
            int pagesRootNumber = pagesRootRef != null && pagesRootRef.type == Obj.REF
                    ? pagesRootRef.refNum : -1;
            Obj pagesRoot = resolve(pagesRootRef, objects);
            IdentityHashMap<Obj, Boolean> visited = new IdentityHashMap<>();
            Inherited inherited = new Inherited();
            collectPageNode(pagesRoot, objects, inherited, pages, visited, 0,
                    pagesRootNumber);
        }
        if (pages.isEmpty()) {
            for (Map.Entry<Integer, Obj> entry : objects.entrySet()) {
                Obj candidate = entry.getValue();
                if (candidate == null || !candidate.isDict()) continue;
                if (!"Page".equals(dictName(candidate.dict, "Type", objects))) continue;
                PageDef page = buildPage(candidate.dict, objects, new Inherited());
                if (page != null) {
                    page.objectNumber = entry.getKey();
                    pages.add(page);
                }
            }
        }
        return pages;
    }

    private static void collectPageNode(Obj node, Map<Integer, Obj> objects,
                                        Inherited inherited, List<PageDef> out,
                                        IdentityHashMap<Obj, Boolean> visited, int depth,
                                        int objectNumber) {
        if (node == null || !node.isDict() || depth > 64) return;
        if (visited.put(node, Boolean.TRUE) != null) return;
        Map<String, Obj> dict = node.dict;
        Inherited next = new Inherited();
        next.resources = inherited.resources;
        next.mediaBox = inherited.mediaBox;
        next.cropBox = inherited.cropBox;
        next.rotate = inherited.rotate;
        Map<String, Obj> resources = dictDict(dict, "Resources", objects);
        if (resources != null) next.resources = resources;
        double[] mediaBox = readBox(dict, "MediaBox", objects);
        if (mediaBox != null) next.mediaBox = mediaBox;
        double[] cropBox = readBox(dict, "CropBox", objects);
        if (cropBox != null) next.cropBox = cropBox;
        if (dict.containsKey("Rotate")) {
            next.rotate = (int) dictNumber(dict, "Rotate", objects, next.rotate);
        }
        List<Obj> kids = dictArray(dict, "Kids", objects);
        if (kids != null && !kids.isEmpty()) {
            for (Obj kid : kids) {
                int kidNumber = kid != null && kid.type == Obj.REF ? kid.refNum : -1;
                collectPageNode(resolve(kid, objects), objects, next, out, visited,
                        depth + 1, kidNumber);
            }
            return;
        }
        PageDef page = buildPage(dict, objects, next);
        if (page != null) {
            page.objectNumber = objectNumber;
            out.add(page);
        }
    }

    private static PageDef buildPage(Map<String, Obj> dict, Map<Integer, Obj> objects,
                                     Inherited inherited) {
        double[] box = inherited.cropBox != null ? inherited.cropBox : inherited.mediaBox;
        if (box == null) {
            List<Obj> array = dictArray(dict, "MediaBox", objects);
            if (array == null) array = dictArray(dict, "CropBox", objects);
            box = toBox(array, objects);
        }
        if (box == null || box[2] <= box[0] || box[3] <= box[1]) {
            box = new double[]{0, 0, 612, 792};
        }
        PageDef page = new PageDef();
        page.dict = dict;
        page.resources = inherited.resources;
        page.box = box;
        int rotation = inherited.rotate;
        if (dict.containsKey("Rotate")) {
            rotation = (int) dictNumber(dict, "Rotate", objects, rotation);
        }
        rotation = ((rotation % 360) + 360) % 360;
        rotation = (rotation / 90) * 90;
        page.rotate = rotation;
        return page;
    }

    private static double[] readBox(Map<String, Obj> dict, String key,
                                    Map<Integer, Obj> objects) {
        List<Obj> array = dictArray(dict, key, objects);
        return toBox(array, objects);
    }

    private static double[] toBox(List<Obj> array, Map<Integer, Obj> objects) {
        if (array == null || array.size() < 4) return null;
        double[] result = new double[4];
        for (int i = 0; i < 4; i++) {
            Obj value = resolve(array.get(i), objects);
            if (value == null || !value.isNumber()) return null;
            result[i] = value.number;
        }
        if (result[0] > result[2]) {
            double swap = result[0];
            result[0] = result[2];
            result[2] = swap;
        }
        if (result[1] > result[3]) {
            double swap = result[1];
            result[1] = result[3];
            result[3] = swap;
        }
        return result;
    }

    // ---------------------------------------------------------------------
    // Document outline (bookmarks / table of contents)
    // ---------------------------------------------------------------------

    private static Obj findCatalog(Map<Integer, Obj> objects) {
        for (Obj candidate : objects.values()) {
            if (candidate != null && candidate.isDict()
                    && "Catalog".equals(dictName(candidate.dict, "Type", objects))) {
                return candidate;
            }
        }
        return null;
    }

    private static List<OutlineItem> extractOutline(Map<Integer, Obj> objects,
                                                    List<PageDef> pages) {
        if (pages.isEmpty()) return Collections.emptyList();
        Map<Integer, Integer> pageByObjectNumber = new HashMap<>();
        IdentityHashMap<Map<String, Obj>, Integer> pageByDict = new IdentityHashMap<>();
        for (int i = 0; i < pages.size(); i++) {
            PageDef page = pages.get(i);
            if (page.objectNumber > 0) pageByObjectNumber.put(page.objectNumber, i + 1);
            if (page.dict != null) pageByDict.put(page.dict, i + 1);
        }
        Obj catalog = findCatalog(objects);
        if (catalog == null) return Collections.emptyList();
        Map<String, Obj> namedDestinations = new HashMap<>();
        Map<String, Obj> dests = dictDict(catalog.dict, "Dests", objects);
        if (dests != null) {
            for (Map.Entry<String, Obj> entry : dests.entrySet()) {
                if (entry.getKey() != null) {
                    namedDestinations.put(entry.getKey(), resolve(entry.getValue(), objects));
                }
            }
        }
        Map<String, Obj> names = dictDict(catalog.dict, "Names", objects);
        if (names != null) {
            Obj destsTree = resolve(names.get("Dests"), objects);
            if (destsTree != null) {
                collectNameTreeDests(destsTree, objects, namedDestinations,
                        new IdentityHashMap<>(), 0);
            }
        }
        Obj outlines = resolve(catalog.dict.get("Outlines"), objects);
        if (outlines == null || !outlines.isDict()) return Collections.emptyList();
        List<OutlineItem> result = new ArrayList<>();
        collectOutlineItems(resolve(outlines.dict.get("First"), objects), objects,
                pageByObjectNumber, pageByDict, namedDestinations,
                new IdentityHashMap<>(), 0, result);
        return result;
    }

    private static void collectNameTreeDests(Obj node, Map<Integer, Obj> objects,
                                             Map<String, Obj> out,
                                             IdentityHashMap<Obj, Boolean> visited,
                                             int depth) {
        if (node == null || !node.isDict() || depth > 32) return;
        if (visited.put(node, Boolean.TRUE) != null) return;
        List<Obj> names = dictArray(node.dict, "Names", objects);
        if (names != null) {
            for (int i = 0; i + 1 < names.size(); i += 2) {
                Obj key = resolve(names.get(i), objects);
                if (key == null || !key.isString() || key.text == null) continue;
                Obj value = resolve(names.get(i + 1), objects);
                if (value != null) out.put(key.text, value);
            }
        }
        List<Obj> kids = dictArray(node.dict, "Kids", objects);
        if (kids != null) {
            for (Obj kid : kids) {
                collectNameTreeDests(resolve(kid, objects), objects, out, visited,
                        depth + 1);
            }
        }
    }

    private static void collectOutlineItems(Obj first, Map<Integer, Obj> objects,
                                            Map<Integer, Integer> pageByObjectNumber,
                                            IdentityHashMap<Map<String, Obj>, Integer> pageByDict,
                                            Map<String, Obj> namedDestinations,
                                            IdentityHashMap<Obj, Boolean> visited,
                                            int depth, List<OutlineItem> out) {
        if (depth > 32 || out.size() >= 2000) return;
        Obj item = resolve(first, objects);
        int guard = 0;
        while (item != null && item.isDict() && guard++ < 5000 && out.size() < 2000) {
            if (visited.put(item, Boolean.TRUE) != null) break;
            String title = decodePdfText(item.dict.get("Title"), objects).trim();
            int page = outlineItemPage(item.dict, objects, pageByObjectNumber,
                    pageByDict, namedDestinations);
            List<OutlineItem> children = new ArrayList<>();
            Obj childFirst = item.dict.get("First");
            if (childFirst != null) {
                collectOutlineItems(childFirst, objects, pageByObjectNumber,
                        pageByDict, namedDestinations, visited, depth + 1, children);
            }
            if (page > 0 && !title.isEmpty()) {
                OutlineItem node = new OutlineItem(title, page);
                node.children.addAll(children);
                out.add(node);
            } else {
                out.addAll(children);
            }
            Obj next = item.dict.get("Next");
            if (next == null) break;
            item = resolve(next, objects);
        }
    }

    private static int outlineItemPage(Map<String, Obj> dict,
                                       Map<Integer, Obj> objects,
                                       Map<Integer, Integer> pageByObjectNumber,
                                       IdentityHashMap<Map<String, Obj>, Integer> pageByDict,
                                       Map<String, Obj> namedDestinations) {
        if (dict.containsKey("Dest")) {
            int page = resolveDestinationPage(dict.get("Dest"), objects,
                    pageByObjectNumber, pageByDict, namedDestinations, 0);
            if (page > 0) return page;
        }
        Obj action = resolve(dict.get("A"), objects);
        if (action != null && action.isDict()) {
            String type = dictName(action.dict, "S", objects);
            if ("GoTo".equals(type) && action.dict.containsKey("D")) {
                int page = resolveDestinationPage(action.dict.get("D"), objects,
                        pageByObjectNumber, pageByDict, namedDestinations, 0);
                if (page > 0) return page;
            }
        }
        return 0;
    }

    private static int resolveDestinationPage(Obj destination,
                                               Map<Integer, Obj> objects,
                                               Map<Integer, Integer> pageByObjectNumber,
                                               IdentityHashMap<Map<String, Obj>, Integer> pageByDict,
                                               Map<String, Obj> namedDestinations,
                                               int depth) {
        if (destination == null || depth > 8) return 0;
        Obj resolved = resolve(destination, objects);
        if (resolved == null) return 0;
        if (resolved.isString() || resolved.isName()) {
            String key = resolved.text;
            if (key == null) return 0;
            Obj target = namedDestinations.get(key);
            if (target == null || target == resolved) return 0;
            return resolveDestinationPage(target, objects, pageByObjectNumber,
                    pageByDict, namedDestinations, depth + 1);
        }
        if (resolved.isDict()) {
            Obj nested = resolved.dict.get("D");
            if (nested == null) nested = resolved.dict.get("Dest");
            if (nested == null) return 0;
            return resolveDestinationPage(nested, objects, pageByObjectNumber,
                    pageByDict, namedDestinations, depth + 1);
        }
        if (resolved.isArray() && !resolved.array.isEmpty()) {
            Obj first = resolved.array.get(0);
            if (first != null && first.type == Obj.REF) {
                Integer page = pageByObjectNumber.get(first.refNum);
                if (page != null) return page;
            }
            Obj target = resolve(first, objects);
            if (target == null) return 0;
            if (target.isDict()) {
                Integer page = pageByDict.get(target.dict);
                if (page != null) return page;
            }
            if (target.isNumber()) {
                int page = (int) Math.round(target.number);
                if (page > 0) return page;
            }
        }
        return 0;
    }

    private static String decodePdfText(Obj value, Map<Integer, Obj> objects) {
        Obj resolved = resolve(value, objects);
        if (resolved == null || !resolved.isString() || resolved.text == null) return "";
        byte[] bytes = stringToBytes(resolved.text);
        if (bytes.length >= 2 && (bytes[0] & 0xff) == 0xfe
                && (bytes[1] & 0xff) == 0xff) {
            return new String(bytes, 2, bytes.length - 2, StandardCharsets.UTF_16BE);
        }
        if (bytes.length >= 2 && (bytes[0] & 0xff) == 0xff
                && (bytes[1] & 0xff) == 0xfe) {
            return new String(bytes, 2, bytes.length - 2, StandardCharsets.UTF_16LE);
        }
        if (bytes.length >= 3 && (bytes[0] & 0xff) == 0xef
                && (bytes[1] & 0xff) == 0xbb && (bytes[2] & 0xff) == 0xbf) {
            return new String(bytes, 3, bytes.length - 3, StandardCharsets.UTF_8);
        }
        try {
            java.nio.charset.CharsetDecoder decoder = StandardCharsets.UTF_8
                    .newDecoder()
                    .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                    .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT);
            return decoder.decode(java.nio.ByteBuffer.wrap(bytes)).toString();
        } catch (Exception ignored) {
            return new String(bytes, StandardCharsets.ISO_8859_1);
        }
    }

    // ---------------------------------------------------------------------
    // Fonts and encodings
    // ---------------------------------------------------------------------

    private static final class PdfFont {
        boolean composite;
        boolean vertical;
        Map<Integer, String> toUnicode;
        Map<Integer, Double> widths = new HashMap<>();
        double defaultWidth = 0.5;
        double[] widthArray;
        int firstChar;
        Map<Integer, String> differences;
        String baseEncoding = "WinAnsiEncoding";
        Map<Integer, Double> cidWidths;
        double defaultCidWidth = 1.0;
        double type3Scale = 0;

        String unicodeFor(int code) {
            if (toUnicode != null) {
                String mapped = toUnicode.get(code);
                if (mapped != null) return mapped.isEmpty() ? null : mapped;
            }
            if (composite) {
                if (code == 0) return null;
                if (code >= 0x20 && code <= 0x7e) return String.valueOf((char) code);
                if (code >= 0x00a0 && code <= 0xd7ff
                        && !(code >= 0xe000 && code <= 0xf8ff)) {
                    return String.valueOf((char) code);
                }
                return null;
            }
            if (differences != null) {
                String glyphName = differences.get(code);
                if (glyphName != null) {
                    String mapped = glyphNameToUnicode(glyphName);
                    if (mapped != null) return mapped;
                }
            }
            if (code < 0 || code > 255) return null;
            if (code == 32) return " ";
            if (code < 32 || code == 127) return null;
            String decoded = decodeSingleByte(code, baseEncoding);
            if (decoded == null || decoded.isEmpty()) return null;
            if (decoded.charAt(0) == '\ufffd') return null;
            return decoded;
        }

        double widthFor(int code) {
            if (composite) {
                Double width = cidWidths == null ? null : cidWidths.get(code);
                return width != null ? width : defaultCidWidth;
            }
            if (widthArray != null) {
                int index = code - firstChar;
                if (index >= 0 && index < widthArray.length) {
                    double value = widthArray[index];
                    if (type3Scale > 0) return value * type3Scale;
                    return value / 1000.0;
                }
            }
            Double width = widths.get(code);
            if (width != null) return width;
            String uni = unicodeFor(code);
            if (uni == null || uni.isEmpty()) return defaultWidth;
            char ch = uni.charAt(0);
            if (ch == ' ') return 0.25;
            if ("ilI.,:;'|!".indexOf(ch) >= 0) return 0.28;
            if ("mwMW@".indexOf(ch) >= 0) return 0.78;
            if (ch >= 'A' && ch <= 'Z') return 0.65;
            if (ch >= 'a' && ch <= 'z') return 0.5;
            if (ch >= '0' && ch <= '9') return 0.55;
            return defaultWidth;
        }

        boolean isSpaceCode(int code, String unicode) {
            if (composite) return unicode != null && " ".equals(unicode);
            return code == 32;
        }
    }

    private static String[] WIN_ANSI;
    private static String[] MAC_ROMAN;
    private static Map<String, String> GLYPHS;

    private static synchronized String decodeSingleByte(int code, String encoding) {
        if ("MacRomanEncoding".equals(encoding)) {
            if (MAC_ROMAN == null) MAC_ROMAN = buildCharsetTable("x-MacRoman");
            return code >= 0 && code < 256 ? MAC_ROMAN[code] : null;
        }
        if (WIN_ANSI == null) WIN_ANSI = buildCharsetTable("windows-1252");
        return code >= 0 && code < 256 ? WIN_ANSI[code] : null;
    }

    private static String[] buildCharsetTable(String charsetName) {
        String[] table = new String[256];
        try {
            Charset charset = Charset.forName(charsetName);
            byte[] bytes = new byte[1];
            for (int i = 0; i < 256; i++) {
                bytes[0] = (byte) i;
                table[i] = new String(bytes, charset);
            }
        } catch (Throwable ignored) {
            for (int i = 0; i < 256; i++) table[i] = String.valueOf((char) i);
        }
        return table;
    }

    private static synchronized String glyphNameToUnicode(String name) {
        if (name == null || name.isEmpty()) return null;
        if (GLYPHS == null) initGlyphNames();
        String mapped = GLYPHS.get(name);
        if (mapped != null) return mapped;
        if (name.startsWith("uni") && name.length() >= 7) {
            StringBuilder sb = new StringBuilder();
            for (int i = 3; i + 3 < name.length() + 1; i += 4) {
                String part = name.substring(i, Math.min(name.length(), i + 4));
                if (part.length() != 4) break;
                try {
                    sb.append((char) Integer.parseInt(part, 16));
                } catch (Exception e) {
                    break;
                }
            }
            if (sb.length() > 0) return sb.toString();
        }
        if (name.startsWith("u") && name.length() >= 5 && name.length() <= 7) {
            try {
                int codePoint = Integer.parseInt(name.substring(1), 16);
                return new String(Character.toChars(codePoint));
            } catch (Exception ignored) {
                // Not a Unicode glyph name.
            }
        }
        if (name.length() == 1) return name;
        return null;
    }

    private static void addGlyph(String name, int codePoint) {
        GLYPHS.put(name, new String(Character.toChars(codePoint)));
    }

    private static void initGlyphNames() {
        GLYPHS = new HashMap<>();
        String[] names = {
                "space", "exclam", "quotedbl", "numbersign", "dollar", "percent",
                "ampersand", "quotesingle", "parenleft", "parenright", "asterisk",
                "plus", "comma", "hyphen", "period", "slash", "zero", "one", "two",
                "three", "four", "five", "six", "seven", "eight", "nine", "colon",
                "semicolon", "less", "equal", "greater", "question", "at", "A", "B",
                "C", "D", "E", "F", "G", "H", "I", "J", "K", "L", "M", "N", "O", "P",
                "Q", "R", "S", "T", "U", "V", "W", "X", "Y", "Z", "bracketleft",
                "backslash", "bracketright", "asciicircum", "underscore", "grave",
                "a", "b", "c", "d", "e", "f", "g", "h", "i", "j", "k", "l", "m", "n",
                "o", "p", "q", "r", "s", "t", "u", "v", "w", "x", "y", "z", "braceleft",
                "bar", "braceright", "asciitilde"
        };
        for (int i = 0; i < names.length; i++) addGlyph(names[i], 32 + i);
        addGlyph("quoteleft", 0x2018);
        addGlyph("quoteright", 0x2019);
        addGlyph("quotedblleft", 0x201C);
        addGlyph("quotedblright", 0x201D);
        addGlyph("quotesinglbase", 0x201A);
        addGlyph("quotedblbase", 0x201E);
        addGlyph("guilsinglleft", 0x2039);
        addGlyph("guilsinglright", 0x203A);
        addGlyph("endash", 0x2013);
        addGlyph("emdash", 0x2014);
        addGlyph("bullet", 0x2022);
        addGlyph("ellipsis", 0x2026);
        addGlyph("dagger", 0x2020);
        addGlyph("daggerdbl", 0x2021);
        addGlyph("perthousand", 0x2030);
        addGlyph("trademark", 0x2122);
        addGlyph("minus", 0x2212);
        addGlyph("nbspace", 0x00A0);
        addGlyph("nonbreakingspace", 0x00A0);
        addGlyph("fi", 0xFB01);
        addGlyph("fl", 0xFB02);
        addGlyph("ff", 0xFB00);
        addGlyph("ffi", 0xFB03);
        addGlyph("ffl", 0xFB04);
        addGlyph("Euro", 0x20AC);
        addGlyph("euro", 0x20AC);
        addGlyph("copyright", 0x00A9);
        addGlyph("registered", 0x00AE);
        addGlyph("degree", 0x00B0);
        addGlyph("plusminus", 0x00B1);
        addGlyph("multiply", 0x00D7);
        addGlyph("divide", 0x00F7);
        addGlyph("section", 0x00A7);
        addGlyph("paragraph", 0x00B6);
        addGlyph("periodcentered", 0x00B7);
        addGlyph("middot", 0x00B7);
        addGlyph("acute", 0x00B4);
        addGlyph("dieresis", 0x00A8);
        addGlyph("cedilla", 0x00B8);
        addGlyph("macron", 0x00AF);
        addGlyph("breve", 0x02D8);
        addGlyph("caron", 0x02C7);
        addGlyph("circumflex", 0x02C6);
        addGlyph("tilde", 0x02DC);
        addGlyph("germandbls", 0x00DF);
        addGlyph("ae", 0x00E6);
        addGlyph("AE", 0x00C6);
        addGlyph("oe", 0x0153);
        addGlyph("OE", 0x0152);
        addGlyph("oslash", 0x00F8);
        addGlyph("Oslash", 0x00D8);
        addGlyph("lslash", 0x0142);
        addGlyph("Lslash", 0x0141);
        String[] accented = {
                "Aacute", "aacute", "Agrave", "agrave", "Acircumflex", "acircumflex",
                "Atilde", "atilde", "Adieresis", "adieresis", "Aring", "aring",
                "Eacute", "eacute", "Egrave", "egrave", "Ecircumflex", "ecircumflex",
                "Edieresis", "edieresis", "Iacute", "iacute", "Igrave", "igrave",
                "Icircumflex", "icircumflex", "Idieresis", "idieresis",
                "Ntilde", "ntilde", "Oacute", "oacute", "Ograve", "ograve",
                "Ocircumflex", "ocircumflex", "Otilde", "otilde", "Odieresis",
                "odieresis", "Uacute", "uacute", "Ugrave", "ugrave",
                "Ucircumflex", "ucircumflex", "Udieresis", "udieresis",
                "Yacute", "yacute", "Ydieresis", "ydieresis",
                "Ccedilla", "ccedilla", "Scaron", "scaron", "Zcaron", "zcaron"
        };
        int[] codes = {
                0x00C1, 0x00E1, 0x00C0, 0x00E0, 0x00C2, 0x00E2, 0x00C3, 0x00E3,
                0x00C4, 0x00E4, 0x00C5, 0x00E5, 0x00C9, 0x00E9, 0x00C8, 0x00E8,
                0x00CA, 0x00EA, 0x00CB, 0x00EB, 0x00CD, 0x00ED, 0x00CC, 0x00EC,
                0x00CE, 0x00EE, 0x00CF, 0x00EF, 0x00D1, 0x00F1, 0x00D3, 0x00F3,
                0x00D2, 0x00F2, 0x00D4, 0x00F4, 0x00D5, 0x00F5, 0x00D6, 0x00F6,
                0x00DA, 0x00FA, 0x00D9, 0x00F9, 0x00DB, 0x00FB, 0x00DC, 0x00FC,
                0x00DD, 0x00FD, 0x0178, 0x00FF, 0x00C7, 0x00E7, 0x0160, 0x0161,
                0x017D, 0x017E
        };
        for (int i = 0; i < accented.length && i < codes.length; i++) {
            addGlyph(accented[i], codes[i]);
        }
    }

    private static PdfFont parseFont(Obj fontObj, Map<Integer, Obj> objects) {
        if (fontObj == null || !fontObj.isDict()) return null;
        Map<String, Obj> dict = fontObj.dict;
        String subtype = dictName(dict, "Subtype", objects);
        PdfFont font = new PdfFont();
        font.composite = "Type0".equals(subtype);
        if (font.composite) {
            String encoding = dictName(dict, "Encoding", objects);
            font.vertical = encoding != null && encoding.endsWith("-V");
            Obj toUnicodeObj = resolve(dict.get("ToUnicode"), objects);
            if (toUnicodeObj != null) {
                byte[] cmap = decodeStream(toUnicodeObj, objects);
                if (cmap != null) {
                    font.toUnicode = parseToUnicode(cmap);
                }
            }
            List<Obj> descendants = dictArray(dict, "DescendantFonts", objects);
            Obj descendant = null;
            if (descendants != null && !descendants.isEmpty()) {
                descendant = resolve(descendants.get(0), objects);
            }
            if (descendant != null && descendant.isDict()) {
                Map<String, Obj> dd = descendant.dict;
                font.defaultCidWidth = dictNumber(dd, "DW", objects, 1000) / 1000.0;
                parseCidWidths(font, dictArray(dd, "W", objects), objects);
            }
        } else {
            Obj toUnicodeObj = resolve(dict.get("ToUnicode"), objects);
            if (toUnicodeObj != null) {
                byte[] cmap = decodeStream(toUnicodeObj, objects);
                if (cmap != null) {
                    font.toUnicode = parseToUnicode(cmap);
                }
            }
            Obj encodingObj = resolve(dict.get("Encoding"), objects);
            if (encodingObj != null && encodingObj.isName()) {
                font.baseEncoding = encodingObj.text;
            } else if (encodingObj != null && encodingObj.isDict()) {
                String base = dictName(encodingObj.dict, "BaseEncoding", objects);
                if (base != null) font.baseEncoding = base;
                List<Obj> differences = dictArray(encodingObj.dict, "Differences", objects);
                if (differences != null) {
                    font.differences = new HashMap<>();
                    int currentCode = 0;
                    for (Obj item : differences) {
                        Obj resolved = resolve(item, objects);
                        if (resolved == null) continue;
                        if (resolved.isNumber()) {
                            currentCode = (int) resolved.number;
                        } else if (resolved.isName()) {
                            font.differences.put(currentCode, resolved.text);
                            currentCode++;
                        }
                    }
                }
            }
            if ("Type3".equals(subtype)) {
                Obj matrixObj = resolve(dict.get("FontMatrix"), objects);
                if (matrixObj != null && matrixObj.isArray() && matrixObj.array.size() >= 1) {
                    Obj a = resolve(matrixObj.array.get(0), objects);
                    if (a != null && a.isNumber()) font.type3Scale = a.number;
                } else {
                    font.type3Scale = 0.001;
                }
            }
            font.firstChar = (int) dictNumber(dict, "FirstChar", objects, 0);
            List<Obj> widthItems = dictArray(dict, "Widths", objects);
            if (widthItems != null) {
                font.widthArray = new double[widthItems.size()];
                for (int i = 0; i < widthItems.size(); i++) {
                    Obj w = resolve(widthItems.get(i), objects);
                    font.widthArray[i] = w != null && w.isNumber() ? w.number : 0;
                }
            }
            Obj descriptor = resolve(dict.get("FontDescriptor"), objects);
            if (descriptor != null && descriptor.isDict()) {
                double missing = dictNumber(descriptor.dict, "MissingWidth", objects, 0);
                if (missing > 0) font.defaultWidth = missing / 1000.0;
            }
        }
        return font;
    }

    private static void parseCidWidths(PdfFont font, List<Obj> items,
                                       Map<Integer, Obj> objects) {
        if (items == null || items.isEmpty()) return;
        font.cidWidths = new HashMap<>();
        int i = 0;
        while (i + 1 < items.size()) {
            Obj first = resolve(items.get(i++), objects);
            if (first == null || !first.isNumber()) continue;
            int start = (int) first.number;
            Obj next = resolve(items.get(i++), objects);
            if (next == null) break;
            if (next.isArray()) {
                for (int j = 0; j < next.array.size(); j++) {
                    Obj w = resolve(next.array.get(j), objects);
                    if (w != null && w.isNumber()) {
                        font.cidWidths.put(start + j, w.number / 1000.0);
                    }
                }
            } else if (next.isNumber() && i < items.size()) {
                int end = (int) next.number;
                Obj widthObj = resolve(items.get(i++), objects);
                double width = widthObj != null && widthObj.isNumber()
                        ? widthObj.number / 1000.0 : font.defaultCidWidth;
                if (end - start > 65_535) end = start + 65_535;
                for (int code = start; code <= end; code++) {
                    font.cidWidths.put(code, width);
                }
            } else {
                break;
            }
        }
    }

    private static final class CMapToken {
        static final int WORD = 0;
        static final int HEX = 1;
        static final int ARRAY = 2;
        int kind;
        String text;
        List<String> items;
    }

    private static Map<Integer, String> parseToUnicode(byte[] cmapBytes) {
        if (cmapBytes == null || cmapBytes.length == 0) return null;
        Cursor cursor = new Cursor(bytesToString(cmapBytes));
        Map<Integer, String> map = new HashMap<>();
        CMapToken token = nextCMapToken(cursor);
        while (token != null) {
            if (token.kind == CMapToken.WORD && "beginbfchar".equals(token.text)) {
                while (true) {
                    CMapToken src = nextCMapToken(cursor);
                    if (src == null) break;
                    if (src.kind == CMapToken.WORD && "endbfchar".equals(src.text)) break;
                    CMapToken dst = nextCMapToken(cursor);
                    if (dst == null) break;
                    if (src.kind == CMapToken.HEX && dst.kind == CMapToken.HEX) {
                        String value = decodeUtf16Be(dst.text);
                        if (value != null && !value.isEmpty()) {
                            map.put(hexToInt(src.text), value);
                        }
                    }
                }
            } else if (token.kind == CMapToken.WORD && "beginbfrange".equals(token.text)) {
                while (true) {
                    CMapToken startTok = nextCMapToken(cursor);
                    if (startTok == null) break;
                    if (startTok.kind == CMapToken.WORD && "endbfrange".equals(startTok.text)) {
                        break;
                    }
                    CMapToken endTok = nextCMapToken(cursor);
                    CMapToken dstTok = nextCMapToken(cursor);
                    if (endTok == null || dstTok == null) break;
                    if (startTok.kind != CMapToken.HEX || endTok.kind != CMapToken.HEX) {
                        continue;
                    }
                    int start = hexToInt(startTok.text);
                    int end = hexToInt(endTok.text);
                    if (end < start || end - start > 65_535) continue;
                    if (dstTok.kind == CMapToken.HEX) {
                        char[] chars = decodeUtf16Chars(dstTok.text);
                        if (chars == null || chars.length == 0) continue;
                        for (int code = start; code <= end; code++) {
                            String value = new String(chars);
                            if (!value.isEmpty()) map.put(code, value);
                            chars[chars.length - 1] = (char) (chars[chars.length - 1] + 1);
                        }
                    } else if (dstTok.kind == CMapToken.ARRAY) {
                        for (int j = 0; j < dstTok.items.size() && start + j <= end; j++) {
                            String value = decodeUtf16Be(dstTok.items.get(j));
                            if (value != null && !value.isEmpty()) {
                                map.put(start + j, value);
                            }
                        }
                    }
                }
            }
            token = nextCMapToken(cursor);
        }
        return map.isEmpty() ? null : map;
    }

    private static CMapToken nextCMapToken(Cursor c) {
        skipWs(c);
        if (c.pos >= c.len) return null;
        char ch = c.s.charAt(c.pos);
        CMapToken token = new CMapToken();
        if (ch == '<') {
            if (c.pos + 1 < c.len && c.s.charAt(c.pos + 1) == '<') {
                c.pos += 2;
                token.kind = CMapToken.WORD;
                token.text = "<<";
                return token;
            }
            c.pos++;
            StringBuilder hex = new StringBuilder();
            while (c.pos < c.len) {
                char d = c.s.charAt(c.pos++);
                if (d == '>') break;
                if (hexValue(d) >= 0) hex.append(d);
            }
            if ((hex.length() & 1) != 0) hex.append('0');
            StringBuilder bytes = new StringBuilder(hex.length() / 2);
            for (int i = 0; i + 1 < hex.length(); i += 2) {
                int hi = hexValue(hex.charAt(i));
                int lo = hexValue(hex.charAt(i + 1));
                if (hi >= 0 && lo >= 0) bytes.append((char) ((hi << 4) | lo));
            }
            token.kind = CMapToken.HEX;
            token.text = bytes.toString();
            return token;
        }
        if (ch == '[') {
            c.pos++;
            token.kind = CMapToken.ARRAY;
            token.items = new ArrayList<>();
            while (c.pos < c.len) {
                skipWs(c);
                if (c.pos >= c.len) break;
                if (c.s.charAt(c.pos) == ']') {
                    c.pos++;
                    break;
                }
                CMapToken item = nextCMapToken(c);
                if (item == null) break;
                if (item.kind == CMapToken.HEX) {
                    token.items.add(item.text);
                } else if (item.kind == CMapToken.WORD && "]".equals(item.text)) {
                    break;
                }
            }
            return token;
        }
        if (ch == ']') {
            c.pos++;
            token.kind = CMapToken.WORD;
            token.text = "]";
            return token;
        }
        if (ch == '/') {
            c.pos++;
            int start = c.pos;
            while (c.pos < c.len) {
                char d = c.s.charAt(c.pos);
                if (isPdfWhitespace(d) || isPdfDelimiter(d)) break;
                c.pos++;
            }
            token.kind = CMapToken.WORD;
            token.text = c.s.substring(start, c.pos);
            return token;
        }
        if (ch == '(') {
            Obj string = parseLiteralString(c);
            token.kind = CMapToken.HEX;
            token.text = string != null ? string.text : "";
            return token;
        }
        if (ch == '%') {
            while (c.pos < c.len && c.s.charAt(c.pos) != '\n'
                    && c.s.charAt(c.pos) != '\r') {
                c.pos++;
            }
            return nextCMapToken(c);
        }
        int start = c.pos;
        while (c.pos < c.len) {
            char d = c.s.charAt(c.pos);
            if (isPdfWhitespace(d) || isPdfDelimiter(d)) break;
            c.pos++;
        }
        if (c.pos == start) c.pos++;
        token.kind = CMapToken.WORD;
        token.text = c.s.substring(start, c.pos);
        return token;
    }

    private static int hexToInt(String bytes) {
        int value = 0;
        for (int i = 0; i < bytes.length(); i++) {
            value = (value << 8) | (bytes.charAt(i) & 0xff);
        }
        return value;
    }

    private static char[] decodeUtf16Chars(String rawBytes) {
        if (rawBytes == null || rawBytes.isEmpty()) return null;
        String decoded;
        try {
            decoded = new String(stringToBytes(rawBytes), StandardCharsets.UTF_16BE);
        } catch (Throwable ignored) {
            return null;
        }
        return decoded.toCharArray();
    }

    private static String decodeUtf16Be(String rawBytes) {
        char[] chars = decodeUtf16Chars(rawBytes);
        if (chars == null) return null;
        String value = new String(chars);
        int nul = value.indexOf('\u0000');
        if (nul >= 0) value = value.replace("\u0000", "");
        return value;
    }

    // ---------------------------------------------------------------------
    // Content stream interpretation
    // ---------------------------------------------------------------------

    private static final class Matrix {
        final double a;
        final double b;
        final double c;
        final double d;
        final double e;
        final double f;

        Matrix(double a, double b, double c, double d, double e, double f) {
            this.a = a;
            this.b = b;
            this.c = c;
            this.d = d;
            this.e = e;
            this.f = f;
        }

        static Matrix identity() {
            return new Matrix(1, 0, 0, 1, 0, 0);
        }

        static Matrix translate(double tx, double ty) {
            return new Matrix(1, 0, 0, 1, tx, ty);
        }

        double applyX(double x, double y) {
            return a * x + c * y + e;
        }

        double applyY(double x, double y) {
            return b * x + d * y + f;
        }

        double vectorX(double x, double y) {
            return a * x + c * y;
        }

        double vectorY(double x, double y) {
            return b * x + d * y;
        }
    }

    private static Matrix compose(Matrix outer, Matrix inner) {
        // outer(inner(p))
        return new Matrix(
                outer.a * inner.a + outer.c * inner.b,
                outer.b * inner.a + outer.d * inner.b,
                outer.a * inner.c + outer.c * inner.d,
                outer.b * inner.c + outer.d * inner.d,
                outer.a * inner.e + outer.c * inner.f + outer.e,
                outer.b * inner.e + outer.d * inner.f + outer.f);
    }

    private static final class Glyph {
        final String text;
        final double x;
        final double y;
        final double advX;
        final double advY;
        final double upX;
        final double upY;
        final double fontSize;

        Glyph(String text, double x, double y, double advX, double advY,
              double upX, double upY, double fontSize) {
            this.text = text;
            this.x = x;
            this.y = y;
            this.advX = advX;
            this.advY = advY;
            this.upX = upX;
            this.upY = upY;
            this.fontSize = fontSize;
        }
    }

    private static final class TextState {
        Matrix ctm;
        PdfFont font;
        double fontSize;
        double charSpacing;
        double wordSpacing;
        double hScale = 1.0;
        double leading;
        double rise;

        TextState copy() {
            TextState state = new TextState();
            state.ctm = ctm;
            state.font = font;
            state.fontSize = fontSize;
            state.charSpacing = charSpacing;
            state.wordSpacing = wordSpacing;
            state.hScale = hScale;
            state.leading = leading;
            state.rise = rise;
            return state;
        }
    }

    private static final class Interpreter {
        final Map<Integer, Obj> objects;
        final IdentityHashMap<Obj, PdfFont> fontCache = new IdentityHashMap<>();
        final List<Glyph> glyphs = new ArrayList<>();
        TextState state;
        Matrix tm = Matrix.identity();
        Matrix tlm = Matrix.identity();
        int formDepth;

        Interpreter(Map<Integer, Obj> objects) {
            this.objects = objects;
        }

        void process(byte[] content, Map<String, Obj> resources, Matrix initialCtm) {
            if (content == null || content.length == 0 || content.length > MAX_CONTENT_BYTES) {
                return;
            }
            state = new TextState();
            state.ctm = initialCtm;
            tm = Matrix.identity();
            tlm = Matrix.identity();
            processContent(content, resources);
        }

        private void processContent(byte[] content, Map<String, Obj> resources) {
            Cursor c = new Cursor(bytesToString(content));
            List<Obj> operands = new ArrayList<>();
            while (c.pos < c.len && glyphs.size() < MAX_GLYPHS_PER_PAGE) {
                skipWs(c);
                if (c.pos >= c.len) break;
                char ch = c.s.charAt(c.pos);
                if (isPdfWhitespace(ch)) {
                    c.pos++;
                    continue;
                }
                if (ch == '(' || ch == '<' || ch == '[' || ch == '/') {
                    int before = c.pos;
                    Obj value = parseValue(c, 0);
                    if (value == null) {
                        if (c.pos == before) c.pos++;
                    } else {
                        operands.add(value);
                    }
                    if (operands.size() > 64) {
                        operands.remove(0);
                    }
                    continue;
                }
                if (ch == '+' || ch == '-' || ch == '.' || (ch >= '0' && ch <= '9')) {
                    int before = c.pos;
                    Obj value = parseValue(c, 0);
                    if (value == null || c.pos == before) c.pos++;
                    else operands.add(value);
                    if (operands.size() > 64) operands.remove(0);
                    continue;
                }
                if (ch == ']' || ch == ')' || ch == '>' || ch == '}') {
                    c.pos++;
                    continue;
                }
                String op;
                if (ch == '\'' || ch == '"') {
                    op = String.valueOf(ch);
                    c.pos++;
                } else {
                    op = readBareToken(c);
                    if (op.isEmpty()) {
                        c.pos++;
                        continue;
                    }
                }
                if ("BI".equals(op)) {
                    skipInlineImage(c);
                    operands.clear();
                    continue;
                }
                handleOperator(op, operands, resources);
                operands.clear();
            }
        }

        private void skipInlineImage(Cursor c) {
            while (c.pos < c.len) {
                skipWs(c);
                if (c.pos >= c.len) return;
                char ch = c.s.charAt(c.pos);
                if (ch == '(' || ch == '<' || ch == '[' || ch == '/') {
                    int before = c.pos;
                    Obj v = parseValue(c, 0);
                    if (v == null && c.pos == before) c.pos++;
                    continue;
                }
                if (ch == '+' || ch == '-' || ch == '.' || (ch >= '0' && ch <= '9')) {
                    int before = c.pos;
                    Obj v = parseValue(c, 0);
                    if (v == null && c.pos == before) c.pos++;
                    continue;
                }
                String tok = readBareToken(c);
                if (tok.isEmpty()) {
                    c.pos++;
                    continue;
                }
                if ("ID".equals(tok)) {
                    if (c.pos < c.len) c.pos++; // single whitespace
                    int len = c.len;
                    for (int i = c.pos; i + 2 <= len; i++) {
                        if (c.s.charAt(i) == 'E' && c.s.charAt(i + 1) == 'I') {
                            boolean before = i == c.pos
                                    || isPdfWhitespace(c.s.charAt(i - 1))
                                    || isPdfDelimiter(c.s.charAt(i - 1));
                            boolean after = i + 2 >= len
                                    || isPdfWhitespace(c.s.charAt(i + 2))
                                    || isPdfDelimiter(c.s.charAt(i + 2));
                            if (before && after) {
                                c.pos = i + 2;
                                return;
                            }
                        }
                    }
                    c.pos = c.len;
                    return;
                }
            }
        }

        private void handleOperator(String op, List<Obj> operands, Map<String, Obj> resources) {
            try {
                if ("q".equals(op)) {
                    TextState saved = state.copy();
                    stateStack.add(saved);
                } else if ("Q".equals(op)) {
                    if (!stateStack.isEmpty()) {
                        Matrix currentTm = tm;
                        Matrix currentTlm = tlm;
                        state = stateStack.remove(stateStack.size() - 1);
                        tm = currentTm;
                        tlm = currentTlm;
                    }
                } else if ("cm".equals(op)) {
                    if (operands.size() >= 6) {
                        Matrix m = matrixFrom(operands, operands.size() - 6);
                        if (m != null) state.ctm = compose(state.ctm, m);
                    }
                } else if ("BT".equals(op)) {
                    tm = Matrix.identity();
                    tlm = Matrix.identity();
                } else if ("ET".equals(op)) {
                    // End text object.
                } else if ("Tf".equals(op)) {
                    if (operands.size() >= 2) {
                        Obj nameObj = operands.get(operands.size() - 2);
                        double size = numberOf(operands.get(operands.size() - 1), 0);
                        String name = nameObj != null && nameObj.isName() ? nameObj.text : null;
                        state.font = findFont(resources, name);
                        state.fontSize = size;
                    }
                } else if ("Tc".equals(op)) {
                    state.charSpacing = lastNumber(operands, 0);
                } else if ("Tw".equals(op)) {
                    state.wordSpacing = lastNumber(operands, 0);
                } else if ("Tz".equals(op)) {
                    state.hScale = lastNumber(operands, 100) / 100.0;
                } else if ("TL".equals(op)) {
                    state.leading = lastNumber(operands, 0);
                } else if ("Ts".equals(op)) {
                    state.rise = lastNumber(operands, 0);
                } else if ("Td".equals(op)) {
                    double tx = numberOf(operand(operands, 2), 0);
                    double ty = numberOf(operand(operands, 1), 0);
                    tlm = compose(tlm, Matrix.translate(tx, ty));
                    tm = tlm;
                } else if ("TD".equals(op)) {
                    double tx = numberOf(operand(operands, 2), 0);
                    double ty = numberOf(operand(operands, 1), 0);
                    state.leading = -ty;
                    tlm = compose(tlm, Matrix.translate(tx, ty));
                    tm = tlm;
                } else if ("Tm".equals(op)) {
                    if (operands.size() >= 6) {
                        Matrix m = matrixFrom(operands, operands.size() - 6);
                        if (m != null) {
                            tm = m;
                            tlm = m;
                        }
                    }
                } else if ("T*".equals(op)) {
                    tlm = compose(tlm, Matrix.translate(0, -state.leading));
                    tm = tlm;
                } else if ("Tj".equals(op)) {
                    Obj value = operand(operands, 1);
                    if (value != null && value.isString()) showString(value.text);
                } else if ("TJ".equals(op)) {
                    Obj value = operand(operands, 1);
                    if (value != null && value.isArray()) {
                        for (Obj item : value.array) {
                            if (item == null) continue;
                            if (item.isString()) {
                                showString(item.text);
                            } else if (item.isNumber()) {
                                double tx = -item.number / 1000.0 * state.fontSize
                                        * state.hScale;
                                tm = compose(tm, Matrix.translate(tx, 0));
                            }
                        }
                    }
                } else if ("'".equals(op)) {
                    tlm = compose(tlm, Matrix.translate(0, -state.leading));
                    tm = tlm;
                    Obj value = operand(operands, 1);
                    if (value != null && value.isString()) showString(value.text);
                } else if ("\"".equals(op)) {
                    if (operands.size() >= 3) {
                        state.wordSpacing = numberOf(operands.get(operands.size() - 3), 0);
                        state.charSpacing = numberOf(operands.get(operands.size() - 2), 0);
                    }
                    tlm = compose(tlm, Matrix.translate(0, -state.leading));
                    tm = tlm;
                    Obj value = operand(operands, 1);
                    if (value != null && value.isString()) showString(value.text);
                } else if ("Do".equals(op)) {
                    Obj nameObj = operand(operands, 1);
                    if (nameObj != null && nameObj.isName()) doXObject(nameObj.text, resources);
                }
            } catch (Throwable ignored) {
                // Ignore malformed operators and keep extracting other text.
            }
        }

        final List<TextState> stateStack = new ArrayList<>();

        private Obj operand(List<Obj> operands, int fromEnd) {
            int index = operands.size() - fromEnd;
            return index >= 0 && index < operands.size() ? operands.get(index) : null;
        }

        private double lastNumber(List<Obj> operands, double fallback) {
            return numberOf(operand(operands, 1), fallback);
        }

        private double numberOf(Obj value, double fallback) {
            Obj resolved = resolve(value, objects);
            return resolved != null && resolved.isNumber() ? resolved.number : fallback;
        }

        private Matrix matrixFrom(List<Obj> operands, int start) {
            if (start < 0 || start + 6 > operands.size()) return null;
            double[] values = new double[6];
            for (int i = 0; i < 6; i++) {
                Obj value = resolve(operands.get(start + i), objects);
                if (value == null || !value.isNumber()) return null;
                values[i] = value.number;
            }
            return new Matrix(values[0], values[1], values[2],
                    values[3], values[4], values[5]);
        }

        private PdfFont findFont(Map<String, Obj> resources, String name) {
            if (resources == null || name == null) return null;
            Map<String, Obj> fonts = dictDict(resources, "Font", objects);
            if (fonts == null) return null;
            Obj fontObj = resolve(fonts.get(name), objects);
            if (fontObj == null || !fontObj.isDict()) return null;
            PdfFont cached = fontCache.get(fontObj);
            if (cached == null) {
                cached = parseFont(fontObj, objects);
                if (cached != null) fontCache.put(fontObj, cached);
            }
            return cached;
        }

        private void doXObject(String name, Map<String, Obj> resources) {
            if (resources == null || name == null || formDepth > 8) return;
            Map<String, Obj> xobjects = dictDict(resources, "XObject", objects);
            if (xobjects == null) return;
            Obj xobject = resolve(xobjects.get(name), objects);
            if (xobject == null || !xobject.isDict()) return;
            String subtype = dictName(xobject.dict, "Subtype", objects);
            if (!"Form".equals(subtype)) return;
            byte[] content = decodeStream(xobject, objects);
            if (content == null) return;
            Matrix formMatrix = Matrix.identity();
            List<Obj> matrixItems = dictArray(xobject.dict, "Matrix", objects);
            if (matrixItems != null && matrixItems.size() >= 6) {
                double[] values = new double[6];
                boolean ok = true;
                for (int i = 0; i < 6; i++) {
                    Obj v = resolve(matrixItems.get(i), objects);
                    if (v == null || !v.isNumber()) {
                        ok = false;
                        break;
                    }
                    values[i] = v.number;
                }
                if (ok) {
                    formMatrix = new Matrix(values[0], values[1], values[2],
                            values[3], values[4], values[5]);
                }
            }
            Map<String, Obj> formResources = dictDict(xobject.dict, "Resources", objects);
            if (formResources == null) formResources = resources;
            TextState saved = state.copy();
            Matrix savedTm = tm;
            Matrix savedTlm = tlm;
            int savedDepth = formDepth;
            try {
                formDepth++;
                state.ctm = compose(state.ctm, formMatrix);
                processContent(content, formResources);
            } finally {
                state = saved;
                tm = savedTm;
                tlm = savedTlm;
                formDepth = savedDepth;
            }
        }

        private void showString(String raw) {
            PdfFont font = state.font;
            if (font == null || raw == null || raw.isEmpty()) return;
            byte[] bytes = stringToBytes(raw);
            int step = font.composite ? 2 : 1;
            if (font.composite) step = 2;
            for (int offset = 0; offset + step <= bytes.length; offset += step) {
                int code;
                if (step == 2) {
                    code = ((bytes[offset] & 0xff) << 8) | (bytes[offset + 1] & 0xff);
                } else {
                    code = bytes[offset] & 0xff;
                }
                String unicode = font.unicodeFor(code);
                double width = font.widthFor(code);
                boolean space = font.isSpaceCode(code, unicode);
                double tx = (width * state.fontSize + state.charSpacing
                        + (space ? state.wordSpacing : 0)) * state.hScale;
                Matrix base = compose(state.ctm, tm);
                double originX = base.applyX(0, state.rise);
                double originY = base.applyY(0, state.rise);
                double advX = base.vectorX(tx, 0);
                double advY = base.vectorY(tx, 0);
                double upX = base.vectorX(0, state.fontSize);
                double upY = base.vectorY(0, state.fontSize);
                double size = Math.hypot(upX, upY);
                if (unicode != null && !unicode.isEmpty() && size > 0.0001) {
                    String cleaned = cleanText(unicode);
                    if (!cleaned.isEmpty()) {
                        glyphs.add(new Glyph(cleaned, originX, originY,
                                advX, advY, upX, upY, size));
                        if (glyphs.size() >= MAX_GLYPHS_PER_PAGE) return;
                    }
                }
                tm = compose(tm, Matrix.translate(tx, 0));
            }
        }
    }

    private static String cleanText(String text) {
        if (text == null) return "";
        StringBuilder sb = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (ch == '\u0000') continue;
            if (ch == '\r' || ch == '\n' || ch == '\t') {
                sb.append(' ');
            } else if (ch < 32) {
                // Ignore other control characters.
            } else {
                sb.append(ch);
            }
        }
        return sb.toString();
    }

    private static PageText extractPage(Map<Integer, Obj> objects, PageDef page) {
        double[] box = page.box;
        double cropWidth = box[2] - box[0];
        double cropHeight = box[3] - box[1];
        boolean swapped = page.rotate == 90 || page.rotate == 270;
        double displayWidth = swapped ? cropHeight : cropWidth;
        double displayHeight = swapped ? cropWidth : cropHeight;
        PageText result = new PageText(displayWidth, displayHeight);

        byte[] content = collectPageContent(objects, page.dict);
        if (content == null || content.length == 0) return result;

        Interpreter interpreter = new Interpreter(objects);
        interpreter.process(content, page.resources, Matrix.identity());
        if (interpreter.glyphs.isEmpty()) return result;

        List<LineBuilder> lineBuilders = new ArrayList<>();
        LineBuilder current = null;
        for (Glyph glyph : interpreter.glyphs) {
            Point origin = toDisplayPoint(page, glyph.x, glyph.y);
            Point advEnd = toDisplayPoint(page, glyph.x + glyph.advX, glyph.y + glyph.advY);
            Point upEnd = toDisplayPoint(page, glyph.x + glyph.upX, glyph.y + glyph.upY);
            double advX = advEnd.x - origin.x;
            double advY = advEnd.y - origin.y;
            double upX = upEnd.x - origin.x;
            double upY = upEnd.y - origin.y;
            double fontSize = Math.hypot(upX, upY);
            double advLen = Math.hypot(advX, advY);
            if (fontSize < 0.01) continue;
            double angle;
            double axisX;
            double axisY;
            if (advLen > 0.0001) {
                axisX = advX / advLen;
                axisY = advY / advLen;
                angle = Math.atan2(advY, advX);
            } else {
                angle = Math.atan2(-upX, upY);
                axisX = Math.cos(angle);
                axisY = Math.sin(angle);
                advLen = 0;
            }
            double normalX = -axisY;
            double normalY = axisX;
            if (current != null) {
                double angleDiff = Math.abs(normalizeAngle(angle - current.angle));
                double dx = origin.x - current.startX;
                double dy = origin.y - current.startY;
                double perp = dx * normalX + dy * normalY;
                double along = dx * axisX + dy * axisY;
                double gap = along - current.cursor;
                double tolerance = Math.max(current.fontSize, fontSize) * 0.55;
                if (angleDiff > 0.09 || Math.abs(perp) > tolerance
                        || along < current.cursor - fontSize * 1.5
                        || gap > fontSize * 4.0) {
                    current = null;
                }
            }
            if (current == null) {
                current = new LineBuilder(origin.x, origin.y, axisX, axisY,
                        normalX, normalY, angle, fontSize, upX, upY);
                lineBuilders.add(current);
            } else {
                double dx = origin.x - current.startX;
                double dy = origin.y - current.startY;
                double along = dx * current.axisX + dy * current.axisY;
                double gap = along - current.cursor;
                if (gap > current.fontSize * 0.16
                        && current.text.length() > 0
                        && !Character.isWhitespace(
                        current.text.charAt(current.text.length() - 1))
                        && !Character.isWhitespace(glyph.text.charAt(0))) {
                    current.text.append(' ');
                }
            }
            double alongStart = (origin.x - current.startX) * current.axisX
                    + (origin.y - current.startY) * current.axisY;
            double alongAdvance = advX * current.axisX + advY * current.axisY;
            if (alongAdvance < 0) {
                // Text drawn backwards: keep the line width sane.
                alongAdvance = advLen;
            }
            current.text.append(glyph.text);
            current.cursor = Math.max(current.cursor,
                    alongStart + alongAdvance);
            current.maxCursor = Math.max(current.maxCursor, current.cursor);
        }

        for (LineBuilder builder : lineBuilders) {
            String text = cleanLineText(builder.text.toString());
            if (text.isEmpty()) continue;
            // The line box covers the visual glyph area rather than the full em box.
            double x = builder.startX + builder.upX * 0.76;
            double y = builder.startY + builder.upY * 0.76;
            double width = Math.max(builder.maxCursor, builder.fontSize * 0.1);
            result.lines.add(new Line(
                    x, y, width, builder.fontSize,
                    Math.toDegrees(builder.angle), text));
        }
        return result;
    }

    private static String cleanLineText(String text) {
        StringBuilder sb = new StringBuilder(text.length());
        boolean previousSpace = false;
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (ch == ' ') {
                if (!previousSpace && sb.length() > 0) sb.append(' ');
                previousSpace = true;
            } else {
                sb.append(ch);
                previousSpace = false;
            }
        }
        int end = sb.length();
        while (end > 0 && sb.charAt(end - 1) == ' ') end--;
        sb.setLength(end);
        return sb.toString();
    }

    private static double normalizeAngle(double angle) {
        while (angle > Math.PI) angle -= Math.PI * 2;
        while (angle < -Math.PI) angle += Math.PI * 2;
        return angle;
    }

    private static final class LineBuilder {
        final double startX;
        final double startY;
        final double axisX;
        final double axisY;
        final double normalX;
        final double normalY;
        final double angle;
        final double fontSize;
        final double upX;
        final double upY;
        final StringBuilder text = new StringBuilder();
        double cursor;
        double maxCursor;

        LineBuilder(double startX, double startY, double axisX, double axisY,
                    double normalX, double normalY, double angle, double fontSize,
                    double upX, double upY) {
            this.startX = startX;
            this.startY = startY;
            this.axisX = axisX;
            this.axisY = axisY;
            this.normalX = normalX;
            this.normalY = normalY;
            this.angle = angle;
            this.fontSize = fontSize;
            this.upX = upX;
            this.upY = upY;
        }
    }

    private static final class Point {
        final double x;
        final double y;

        Point(double x, double y) {
            this.x = x;
            this.y = y;
        }
    }

    private static Point toDisplayPoint(PageDef page, double x, double y) {
        double[] box = page.box;
        double cropWidth = box[2] - box[0];
        double cropHeight = box[3] - box[1];
        double u = x - box[0];
        double top = cropHeight - (y - box[1]);
        switch (page.rotate) {
            case 90:
                return new Point(cropHeight - top, u);
            case 180:
                return new Point(cropWidth - u, cropHeight - top);
            case 270:
                return new Point(top, cropWidth - u);
            default:
                return new Point(u, top);
        }
    }

    private static byte[] collectPageContent(Map<Integer, Obj> objects, Map<String, Obj> dict) {
        Obj contents = dict.get("Contents");
        List<Obj> parts = new ArrayList<>();
        if (contents != null && contents.isArray()) {
            parts.addAll(contents.array);
        } else if (contents != null) {
            Obj resolved = resolve(contents, objects);
            if (resolved != null && resolved.isArray()) {
                parts.addAll(resolved.array);
            } else {
                parts.add(contents);
            }
        }
        if (parts.isEmpty()) return null;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (Obj part : parts) {
            Obj stream = resolve(part, objects);
            if (stream == null || !stream.isDict() || stream.stream == null) continue;
            byte[] decoded = decodeStream(stream, objects);
            if (decoded == null || decoded.length == 0) continue;
            if (out.size() + decoded.length > MAX_CONTENT_BYTES) break;
            out.write(decoded, 0, decoded.length);
            out.write('\n');
        }
        return out.size() == 0 ? null : out.toByteArray();
    }
}
