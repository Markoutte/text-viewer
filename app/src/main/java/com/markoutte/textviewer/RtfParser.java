package com.markoutte.textviewer;

import java.io.ByteArrayOutputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Converts RTF documents into a safe, read-only HTML fragment. */
final class RtfParser {

    private RtfParser() {
    }

    static String parseContent(byte[] data) {
        if (data == null || data.length == 0) {
            return "<div id=\"content\" class=\"rtf-content\"></div>";
        }
        try {
            return new Parser(data).parse();
        } catch (Throwable ignored) {
            return "<div id=\"content\" class=\"rtf-content\"></div>";
        }
    }

    private static final class CharFormat {
        final boolean bold;
        final boolean italic;
        final boolean underline;
        final boolean strike;
        final boolean superscript;
        final boolean subscript;
        final boolean caps;
        final boolean smallCaps;
        final boolean hidden;
        final int fontSizeHalfPoints;
        final int foreground;
        final int background;

        CharFormat(State state) {
            bold = state.bold;
            italic = state.italic;
            underline = state.underline;
            strike = state.strike;
            superscript = state.superscript;
            subscript = state.subscript;
            caps = state.caps;
            smallCaps = state.smallCaps;
            hidden = state.hidden;
            fontSizeHalfPoints = state.fontSizeHalfPoints;
            foreground = state.foreground;
            background = state.background;
        }

        @Override
        public boolean equals(Object other) {
            if (this == other) return true;
            if (!(other instanceof CharFormat)) return false;
            CharFormat o = (CharFormat) other;
            return bold == o.bold && italic == o.italic && underline == o.underline
                    && strike == o.strike && superscript == o.superscript
                    && subscript == o.subscript && caps == o.caps
                    && smallCaps == o.smallCaps && hidden == o.hidden
                    && fontSizeHalfPoints == o.fontSizeHalfPoints
                    && foreground == o.foreground && background == o.background;
        }

        @Override
        public int hashCode() {
            int result = 1;
            result = result * 31 + (bold ? 1 : 0);
            result = result * 31 + (italic ? 1 : 0);
            result = result * 31 + (underline ? 1 : 0);
            result = result * 31 + (strike ? 1 : 0);
            result = result * 31 + (superscript ? 1 : 0);
            result = result * 31 + (subscript ? 1 : 0);
            result = result * 31 + (caps ? 1 : 0);
            result = result * 31 + (smallCaps ? 1 : 0);
            result = result * 31 + (hidden ? 1 : 0);
            result = result * 31 + fontSizeHalfPoints;
            result = result * 31 + foreground;
            result = result * 31 + background;
            return result;
        }
    }

    private static final class Run {
        String text;
        final CharFormat format;

        Run(String text, CharFormat format) {
            this.text = text;
            this.format = format;
        }
    }

    private static final class State {
        boolean bold;
        boolean italic;
        boolean underline;
        boolean strike;
        boolean superscript;
        boolean subscript;
        boolean caps;
        boolean smallCaps;
        boolean hidden;
        int fontSizeHalfPoints = 24;
        int foreground = -1;
        int background = -1;

        int align;
        int indentLeft;
        int indentRight;
        int indentFirst;
        int spaceBefore;
        int spaceAfter;
        int outlineLevel = -1;
        boolean inTable;

        boolean ignored;
        int ucSkip = 1;

        State copy() {
            State s = new State();
            s.bold = bold;
            s.italic = italic;
            s.underline = underline;
            s.strike = strike;
            s.superscript = superscript;
            s.subscript = subscript;
            s.caps = caps;
            s.smallCaps = smallCaps;
            s.hidden = hidden;
            s.fontSizeHalfPoints = fontSizeHalfPoints;
            s.foreground = foreground;
            s.background = background;
            s.align = align;
            s.indentLeft = indentLeft;
            s.indentRight = indentRight;
            s.indentFirst = indentFirst;
            s.spaceBefore = spaceBefore;
            s.spaceAfter = spaceAfter;
            s.outlineLevel = outlineLevel;
            s.inTable = inTable;
            s.ignored = ignored;
            s.ucSkip = ucSkip;
            return s;
        }

        void resetChar() {
            bold = false;
            italic = false;
            underline = false;
            strike = false;
            superscript = false;
            subscript = false;
            caps = false;
            smallCaps = false;
            hidden = false;
            fontSizeHalfPoints = 24;
            foreground = -1;
            background = -1;
        }

        void resetParagraph() {
            align = 0;
            indentLeft = 0;
            indentRight = 0;
            indentFirst = 0;
            spaceBefore = 0;
            spaceAfter = 0;
            outlineLevel = -1;
            inTable = false;
        }
    }

    private static final class Parser {
        private static final Pattern RGB_PATTERN = Pattern.compile(
                "\\\\red(\\d+)[^;]*?\\\\green(\\d+)[^;]*?\\\\blue(\\d+)");

        private final byte[] data;
        private final Charset charset;
        private final Deque<State> stack = new ArrayDeque<>();
        private State state = new State();
        private final ByteArrayOutputStream pendingBytes = new ByteArrayOutputStream();
        private final List<String> colors = new ArrayList<>();
        private final List<Run> runs = new ArrayList<>();
        private final StringBuilder out = new StringBuilder();
        private final List<String> rowCells = new ArrayList<>();
        private final StringBuilder currentCell = new StringBuilder();

        private int pos;
        private int skipFallback;
        private boolean paragraphStarted;
        private boolean tableActive;
        private boolean tableOpen;
        private boolean rowHeader;

        Parser(byte[] data) {
            this.data = data;
            this.charset = detectCharset(data);
            parseColorTable();
        }

        String parse() {
            int length = data.length;
            int start = 0;
            if (length >= 3 && (data[0] & 0xFF) == 0xEF
                    && (data[1] & 0xFF) == 0xBB && (data[2] & 0xFF) == 0xBF) {
                start = 3;
            }
            pos = start;
            while (pos < length) {
                int b = data[pos] & 0xFF;
                if (b == '{') {
                    flushPending();
                    pos++;
                    stack.push(state.copy());
                    skipFallback = 0;
                } else if (b == '}') {
                    flushPending();
                    pos++;
                    if (!stack.isEmpty()) state = stack.pop();
                    skipFallback = 0;
                } else if (b == '\\') {
                    if (pos + 1 < length && (data[pos + 1] & 0xFF) == '\'') {
                        pos += 2;
                        parseHexByte();
                    } else {
                        flushPending();
                        pos++;
                        parseControl();
                    }
                } else if (b == '\r' || b == '\n') {
                    pos++;
                } else {
                    pos++;
                    if (skipFallback > 0) {
                        skipFallback--;
                        continue;
                    }
                    if (state.ignored) continue;
                    pendingBytes.write(b);
                }
            }
            flushPending();
            finishParagraph(paragraphStarted);
            flushTable();
            return "<div id=\"content\" class=\"rtf-content\">"
                    + out.toString() + "</div>";
        }

        private void parseHexByte() {
            int value = readHexByte();
            if (value < 0) return;
            if (skipFallback > 0) {
                skipFallback--;
                return;
            }
            if (state.ignored) return;
            pendingBytes.write(value);
        }

        private int readHexByte() {
            if (pos + 1 >= data.length) {
                pos = data.length;
                return -1;
            }
            int hi = hexDigit(data[pos] & 0xFF);
            int lo = hexDigit(data[pos + 1] & 0xFF);
            pos += 2;
            if (hi < 0 || lo < 0) return -1;
            return (hi << 4) | lo;
        }

        private static int hexDigit(int c) {
            if (c >= '0' && c <= '9') return c - '0';
            if (c >= 'a' && c <= 'f') return c - 'a' + 10;
            if (c >= 'A' && c <= 'F') return c - 'A' + 10;
            return -1;
        }

        private void parseControl() {
            if (pos >= data.length) return;
            int first = data[pos] & 0xFF;
            if (!isAsciiLetter(first)) {
                pos++;
                handleSymbol((char) first);
                return;
            }
            StringBuilder name = new StringBuilder(12);
            while (pos < data.length && name.length() < 32) {
                int b = data[pos] & 0xFF;
                if (!isAsciiLetter(b)) break;
                name.append((char) b);
                pos++;
            }
            boolean negative = false;
            if (pos < data.length && (data[pos] & 0xFF) == '-') {
                negative = true;
                pos++;
            }
            boolean hasParam = false;
            int param = 0;
            while (pos < data.length) {
                int b = data[pos] & 0xFF;
                if (b < '0' || b > '9') break;
                hasParam = true;
                if (param < 1_000_000_000) param = param * 10 + (b - '0');
                pos++;
            }
            if (negative) param = -param;
            if (pos < data.length && (data[pos] & 0xFF) == ' ') pos++;
            String word = name.toString().toLowerCase(Locale.ROOT);

            if (state.ignored) {
                if ("bin".equals(word) && hasParam && param > 0) {
                    pos = Math.min(data.length, pos + param);
                } else if ("u".equals(word)) {
                    skipFallback = Math.max(0, state.ucSkip);
                }
                return;
            }
            handleWord(word, hasParam, param);
        }

        private void handleSymbol(char symbol) {
            if (state.ignored) return;
            switch (symbol) {
                case '*':
                    state.ignored = true;
                    break;
                case '\\':
                case '{':
                case '}':
                    appendTextDirect(String.valueOf(symbol));
                    break;
                case '~':
                    appendTextDirect("\u00A0");
                    break;
                case '_':
                    appendTextDirect("\u2011");
                    break;
                case '-':
                case ':':
                case '|':
                    break;
                default:
                    break;
            }
        }

        private void handleWord(String word, boolean hasParam, int param) {
            if (word.isEmpty()) return;
            if (isDestination(word)) {
                state.ignored = true;
                return;
            }
            switch (word) {
                case "bin":
                    if (hasParam && param > 0) {
                        pos = Math.min(data.length, pos + param);
                    }
                    return;
                case "uc":
                    state.ucSkip = hasParam ? Math.max(0, param) : 1;
                    return;
                case "u": {
                    int code = (hasParam ? param : 0) & 0xFFFF;
                    flushPending();
                    appendTextDirect(String.valueOf((char) code));
                    skipFallback = Math.max(0, state.ucSkip);
                    return;
                }
                case "par":
                case "sect":
                    finishParagraph(true);
                    return;
                case "line":
                    appendTextDirect("\n");
                    return;
                case "tab":
                    appendTextDirect("\t");
                    return;
                case "page":
                    finishParagraph(true);
                    flushTable();
                    out.append("<hr class=\"rtf-page-break\">");
                    return;
                case "plain":
                    state.resetChar();
                    return;
                case "pard":
                    state.resetParagraph();
                    return;
                case "ql":
                    state.align = 0;
                    return;
                case "qc":
                    state.align = 1;
                    return;
                case "qr":
                    state.align = 2;
                    return;
                case "qj":
                    state.align = 3;
                    return;
                case "qd":
                    state.align = 0;
                    return;
                case "li":
                    state.indentLeft = param;
                    return;
                case "ri":
                    state.indentRight = param;
                    return;
                case "fi":
                    state.indentFirst = param;
                    return;
                case "sb":
                    state.spaceBefore = param;
                    return;
                case "sa":
                    state.spaceAfter = param;
                    return;
                case "outlinelevel":
                    state.outlineLevel = hasParam ? param : 9;
                    return;
                case "intbl":
                    state.inTable = true;
                    tableActive = true;
                    return;
                case "trowd":
                    tableActive = true;
                    rowHeader = false;
                    return;
                case "trhdr":
                    rowHeader = true;
                    return;
                case "cell":
                    finishCell();
                    return;
                case "row":
                    finishRow();
                    return;
                case "b":
                    state.bold = !hasParam || param != 0;
                    return;
                case "i":
                    state.italic = !hasParam || param != 0;
                    return;
                case "ulnone":
                    state.underline = false;
                    return;
                case "strike":
                case "striked":
                    state.strike = !hasParam || param != 0;
                    return;
                case "super":
                case "superscript":
                    state.superscript = true;
                    state.subscript = false;
                    return;
                case "sub":
                case "subscript":
                    state.subscript = true;
                    state.superscript = false;
                    return;
                case "nosupersub":
                    state.superscript = false;
                    state.subscript = false;
                    return;
                case "caps":
                    state.caps = !hasParam || param != 0;
                    return;
                case "scaps":
                    state.smallCaps = !hasParam || param != 0;
                    return;
                case "v":
                    state.hidden = !hasParam || param != 0;
                    return;
                case "fs":
                    if (hasParam) {
                        state.fontSizeHalfPoints = Math.max(2, Math.min(800, Math.abs(param)));
                    }
                    return;
                case "cf":
                    state.foreground = hasParam ? param : -1;
                    return;
                case "highlight":
                case "cb":
                case "chcbpat":
                    state.background = hasParam ? param : -1;
                    return;
                case "emdash":
                    appendTextDirect("\u2014");
                    return;
                case "endash":
                    appendTextDirect("\u2013");
                    return;
                case "bullet":
                    appendTextDirect("\u2022");
                    return;
                case "lquote":
                    appendTextDirect("\u2018");
                    return;
                case "rquote":
                    appendTextDirect("\u2019");
                    return;
                case "ldblquote":
                    appendTextDirect("\u201C");
                    return;
                case "rdblquote":
                    appendTextDirect("\u201D");
                    return;
                case "emspace":
                case "enspace":
                case "qmspace":
                    appendTextDirect(" ");
                    return;
                default:
                    if (word.startsWith("ul") && !"ulnone".equals(word)) {
                        state.underline = !hasParam || param != 0;
                    } else if ("striked".equals(word)) {
                        state.strike = !hasParam || param != 0;
                    }
                    break;
            }
        }

        private static boolean isDestination(String word) {
            switch (word) {
                case "fonttbl":
                case "colortbl":
                case "stylesheet":
                case "info":
                case "pict":
                case "object":
                case "objdata":
                case "header":
                case "headerl":
                case "headerr":
                case "headerf":
                case "footer":
                case "footerl":
                case "footerr":
                case "footerf":
                case "footnote":
                case "annotation":
                case "generator":
                case "listtable":
                case "listoverridetable":
                case "rsidtbl":
                case "filetbl":
                case "revtbl":
                case "themedata":
                case "colorschememapping":
                case "latentstyles":
                case "datastore":
                case "xmlnstbl":
                case "mmathPr":
                case "fldinst":
                case "nonshppict":
                case "shppict":
                case "bkmkstart":
                case "bkmkend":
                case "wgrffmtfilter":
                case "pgdsctbl":
                case "pntxta":
                case "pntxtb":
                case "pnseclvl":
                case "pn":
                    return true;
                default:
                    return false;
            }
        }

        private void flushPending() {
            if (pendingBytes.size() == 0) return;
            byte[] bytes = pendingBytes.toByteArray();
            pendingBytes.reset();
            if (state.ignored) return;
            String text;
            try {
                text = new String(bytes, charset);
            } catch (Exception ignored) {
                text = new String(bytes, StandardCharsets.ISO_8859_1);
            }
            appendTextDirect(text);
        }

        private void appendTextDirect(String text) {
            if (text == null || text.isEmpty() || state.ignored || state.hidden) return;
            CharFormat format = new CharFormat(state);
            if (!runs.isEmpty() && runs.get(runs.size() - 1).format.equals(format)) {
                runs.get(runs.size() - 1).text += text;
            } else {
                runs.add(new Run(text, format));
            }
            paragraphStarted = true;
        }

        private String renderRuns() {
            if (runs.isEmpty()) return "<br>";
            StringBuilder builder = new StringBuilder();
            for (Run run : runs) {
                if (run.text == null || run.text.isEmpty()) continue;
                String style = runStyle(run.format);
                String escaped = escapeHtml(run.text);
                if (style.isEmpty()) {
                    builder.append(escaped);
                } else {
                    builder.append("<span style=\"").append(style).append("\">")
                            .append(escaped).append("</span>");
                }
            }
            return builder.length() == 0 ? "<br>" : builder.toString();
        }

        private String runStyle(CharFormat format) {
            StringBuilder style = new StringBuilder();
            if (format.bold) style.append("font-weight:700;");
            if (format.italic) style.append("font-style:italic;");
            if (format.underline || format.strike) {
                style.append("text-decoration:");
                if (format.underline) style.append("underline");
                if (format.underline && format.strike) style.append(' ');
                if (format.strike) style.append("line-through");
                style.append(';');
            }
            if (format.superscript) style.append("vertical-align:super;font-size:70%;");
            else if (format.subscript) style.append("vertical-align:sub;font-size:70%;");
            else if (format.fontSizeHalfPoints != 24) {
                style.append("font-size:")
                        .append(formatCssNumber(format.fontSizeHalfPoints / 2.0))
                        .append("pt;");
            }
            if (format.caps) style.append("text-transform:uppercase;");
            if (format.smallCaps) style.append("font-variant:small-caps;");
            String fg = colorAt(format.foreground);
            if (fg != null) style.append("color:").append(fg).append(';');
            String bg = colorAt(format.background);
            if (bg != null) style.append("background-color:").append(bg).append(';');
            return style.toString();
        }

        private String buildParagraph(State para) {
            String tag = para.outlineLevel >= 0 && para.outlineLevel < 6
                    ? "h" + (para.outlineLevel + 1) : "p";
            StringBuilder style = new StringBuilder();
            if (para.align == 1) style.append("text-align:center;");
            else if (para.align == 2) style.append("text-align:right;");
            else if (para.align == 3) style.append("text-align:justify;");
            if (para.indentLeft != 0) {
                style.append("margin-left:")
                        .append(formatCssNumber(para.indentLeft / 20.0)).append("pt;");
            }
            if (para.indentRight != 0) {
                style.append("margin-right:")
                        .append(formatCssNumber(para.indentRight / 20.0)).append("pt;");
            }
            if (para.indentFirst != 0) {
                style.append("text-indent:")
                        .append(formatCssNumber(para.indentFirst / 20.0)).append("pt;");
            }
            if (para.spaceBefore != 0) {
                style.append("margin-top:")
                        .append(formatCssNumber(Math.max(0, para.spaceBefore) / 20.0)).append("pt;");
            }
            if (para.spaceAfter != 0) {
                style.append("margin-bottom:")
                        .append(formatCssNumber(Math.max(0, para.spaceAfter) / 20.0)).append("pt;");
            }
            String body = renderRuns();
            if (style.length() == 0) {
                return "<" + tag + ">" + body + "</" + tag + ">";
            }
            return "<" + tag + " style=\"" + style + "\">" + body + "</" + tag + ">";
        }

        private void finishParagraph(boolean force) {
            if (!paragraphStarted && !force) {
                runs.clear();
                return;
            }
            State para = state;
            String html = buildParagraph(para);
            if (para.inTable || tableActive && para.inTable) {
                currentCell.append(html);
            } else {
                flushTable();
                out.append(html);
            }
            runs.clear();
            paragraphStarted = false;
        }

        private void finishCell() {
            if (paragraphStarted || !runs.isEmpty() || currentCell.length() > 0) {
                finishParagraph(true);
            }
            rowCells.add(currentCell.toString());
            currentCell.setLength(0);
            runs.clear();
            paragraphStarted = false;
        }

        private void finishRow() {
            if (paragraphStarted || currentCell.length() > 0) {
                finishCell();
            }
            if (rowCells.isEmpty()) return;
            if (!tableOpen) {
                out.append("<table class=\"rtf-table\">");
                tableOpen = true;
            }
            out.append("<tr>");
            for (String cell : rowCells) {
                out.append(rowHeader ? "<th>" : "<td>").append(cell)
                        .append(rowHeader ? "</th>" : "</td>");
            }
            out.append("</tr>");
            rowCells.clear();
            rowHeader = false;
            tableActive = true;
        }

        private void flushTable() {
            if (tableOpen) {
                out.append("</table>");
            }
            tableOpen = false;
            tableActive = false;
            rowCells.clear();
            currentCell.setLength(0);
            rowHeader = false;
        }

        private void parseColorTable() {
            String raw = new String(data, StandardCharsets.ISO_8859_1);
            Matcher table = Pattern.compile("\\{\\\\colortbl([^}]*)\\}").matcher(raw);
            if (!table.find()) return;
            String body = table.group(1);
            String[] entries = body.split(";", -1);
            for (String entry : entries) {
                Matcher rgb = RGB_PATTERN.matcher(entry);
                if (!rgb.find()) {
                    colors.add(null);
                    continue;
                }
                try {
                    int red = clampColor(Integer.parseInt(rgb.group(1)));
                    int green = clampColor(Integer.parseInt(rgb.group(2)));
                    int blue = clampColor(Integer.parseInt(rgb.group(3)));
                    colors.add(String.format(Locale.US, "#%02x%02x%02x",
                            red, green, blue));
                } catch (Exception ignored) {
                    colors.add(null);
                }
            }
        }

        private static int clampColor(int value) {
            return Math.max(0, Math.min(255, value));
        }

        private String colorAt(int index) {
            if (index < 0 || index >= colors.size()) return null;
            return colors.get(index);
        }
    }

    private static boolean isAsciiLetter(int c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');
    }

    private static Charset detectCharset(byte[] data) {
        int cp = -1;
        int fontCharset = -1;
        for (int i = 0; i + 8 < data.length; i++) {
            if (data[i] != '\\') continue;
            if (cp < 0 && matchesAscii(data, i + 1, "ansicpg")) {
                int value = readInt(data, i + 8);
                if (value > 0) cp = value;
            }
            if (fontCharset < 0 && matchesAscii(data, i + 1, "fcharset")) {
                int value = readInt(data, i + 9);
                if (value >= 0) fontCharset = value;
            }
            if (cp >= 0 && fontCharset >= 0) break;
        }
        if (cp < 0) cp = codepageForFontCharset(fontCharset);
        return charsetForCodepage(cp);
    }

    private static boolean matchesAscii(byte[] data, int start, String text) {
        if (start < 0 || start + text.length() > data.length) return false;
        for (int i = 0; i < text.length(); i++) {
            int b = data[start + i] & 0xFF;
            if (b == ' ' || b == '\r' || b == '\n' || b == '\t') return false;
            if (Character.toLowerCase((char) b) != text.charAt(i)) return false;
        }
        return true;
    }

    private static int readInt(byte[] data, int start) {
        int pos = start;
        if (pos >= data.length) return -1;
        boolean negative = data[pos] == '-';
        if (negative) pos++;
        int value = 0;
        boolean any = false;
        while (pos < data.length) {
            int b = data[pos] & 0xFF;
            if (b < '0' || b > '9') break;
            any = true;
            if (value < 1_000_000) value = value * 10 + (b - '0');
            pos++;
        }
        if (!any) return -1;
        return negative ? -value : value;
    }

    private static int codepageForFontCharset(int charset) {
        switch (charset) {
            case 204: return 1251;
            case 238: return 1250;
            case 161: return 1253;
            case 162: return 1254;
            case 177: return 1255;
            case 178: return 1256;
            case 186: return 1257;
            case 163: return 1258;
            case 222: return 874;
            case 134: return 936;
            case 136: return 950;
            case 128: return 932;
            case 129: return 949;
            default: return 1252;
        }
    }

    private static Charset charsetForCodepage(int codepage) {
        String name;
        switch (codepage) {
            case 1250: name = "windows-1250"; break;
            case 1251: name = "windows-1251"; break;
            case 1252: name = "windows-1252"; break;
            case 1253: name = "windows-1253"; break;
            case 1254: name = "windows-1254"; break;
            case 1255: name = "windows-1255"; break;
            case 1256: name = "windows-1256"; break;
            case 1257: name = "windows-1257"; break;
            case 1258: name = "windows-1258"; break;
            case 65001: name = "UTF-8"; break;
            case 936: name = "GBK"; break;
            case 950: name = "Big5"; break;
            case 932: name = "Shift_JIS"; break;
            case 949: name = "EUC-KR"; break;
            case 874: name = "windows-874"; break;
            default: name = "windows-1252"; break;
        }
        try {
            return Charset.forName(name);
        } catch (Exception ignored) {
            return Charset.forName("windows-1252");
        }
    }

    private static String formatCssNumber(double value) {
        if (Math.abs(value - Math.rint(value)) < 0.001) {
            return String.valueOf((long) Math.rint(value));
        }
        return String.format(Locale.US, "%.2f", value);
    }

    private static String escapeHtml(String text) {
        if (text == null) return "";
        StringBuilder builder = new StringBuilder(text.length() + 16);
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '&': builder.append("&amp;"); break;
                case '<': builder.append("&lt;"); break;
                case '>': builder.append("&gt;"); break;
                case '"': builder.append("&quot;"); break;
                default: builder.append(c); break;
            }
        }
        return builder.toString();
    }
}
