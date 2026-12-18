package com.markoutte.textviewer;

import android.graphics.Typeface;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * A small, dependency-free syntax highlighter.
 *
 * <p>It tokenizes comments, strings, numbers, keywords and function calls and applies
 * foreground colour spans. Files above {@link #MAX_HIGHLIGHT_CHARS} are left plain so
 * opening a large log cannot stall the UI.</p>
 */
final class SyntaxHighlighter {

    static final int MAX_HIGHLIGHT_CHARS = 250_000;
    private static final int MAX_SPANS = 40_000;

    enum Language {
        PLAIN("Plain text"),
        JAVA("Java"),
        KOTLIN("Kotlin"),
        GROOVY("Groovy"),
        PYTHON("Python"),
        JAVASCRIPT("JavaScript"),
        TYPESCRIPT("TypeScript"),
        C("C"),
        CPP("C++"),
        CSHARP("C#"),
        GO("Go"),
        RUST("Rust"),
        SWIFT("Swift"),
        SHELL("Shell"),
        PHP("PHP"),
        RUBY("Ruby"),
        LUA("Lua"),
        SQL("SQL"),
        JSON("JSON"),
        XML("XML"),
        HTML("HTML"),
        CSS("CSS"),
        YAML("YAML"),
        INI("INI"),
        MARKDOWN("Markdown"),
        MAKE("Makefile");

        final String label;

        Language(String label) {
            this.label = label;
        }
    }

    static final class Palette {
        final int keyword;
        final int string;
        final int comment;
        final int number;
        final int function;
        final int annotation;

        Palette(int keyword, int string, int comment, int number, int function, int annotation) {
            this.keyword = keyword;
            this.string = string;
            this.comment = comment;
            this.number = number;
            this.function = function;
            this.annotation = annotation;
        }
    }

    private static final class Rules {
        final String[] lineComments;
        final String blockStart;
        final String blockEnd;
        final String quotes;
        final boolean tripleQuotes;
        final boolean preprocessor;
        final boolean annotations;
        final boolean caseInsensitiveKeywords;
        final boolean doubledQuoteEscape;
        final boolean hashNeedsSpace;
        final Set<String> keywords;

        Rules(String[] lineComments, String blockStart, String blockEnd, String quotes,
              boolean tripleQuotes, boolean preprocessor, boolean annotations,
              boolean caseInsensitiveKeywords, boolean doubledQuoteEscape,
              boolean hashNeedsSpace, Set<String> keywords) {
            this.lineComments = lineComments;
            this.blockStart = blockStart;
            this.blockEnd = blockEnd;
            this.quotes = quotes;
            this.tripleQuotes = tripleQuotes;
            this.preprocessor = preprocessor;
            this.annotations = annotations;
            this.caseInsensitiveKeywords = caseInsensitiveKeywords;
            this.doubledQuoteEscape = doubledQuoteEscape;
            this.hashNeedsSpace = hashNeedsSpace;
            this.keywords = keywords;
        }

        boolean isQuote(char c) {
            return quotes.indexOf(c) >= 0;
        }
    }

    private static final Set<String> JAVA_KEYWORDS = words(
            "abstract assert boolean break byte case catch char class const continue default do "
                    + "double else enum extends final finally float for goto if implements import "
                    + "instanceof int interface long native new package private protected public "
                    + "return short static strictfp super switch synchronized this throw throws "
                    + "transient try void volatile while var record sealed permits yield "
                    + "true false null");

    private static final Set<String> KOTLIN_KEYWORDS = words(
            "as break class continue do else false for fun if in interface is null object package "
                    + "return super this throw true try typealias typeof val var when while by catch "
                    + "constructor delegate dynamic field file finally get import init param property "
                    + "receiver set setparam where actual abstract annotation companion const "
                    + "crossinline data enum expect external final infix inline inner internal "
                    + "lateinit noinline open operator out override private protected public reified "
                    + "sealed suspend tailrec vararg");

    private static final Set<String> GROOVY_KEYWORDS = words(
            "abstract assert boolean break byte case catch char class const continue def default do "
                    + "double else enum extends final finally float for goto if implements import in "
                    + "instanceof int interface long native new package private protected public "
                    + "return short static strictfp super switch synchronized this throw throws trait "
                    + "transient try void volatile while it true false null");

    private static final Set<String> PYTHON_KEYWORDS = words(
            "False None True and as assert async await break class continue def del elif else except "
                    + "finally for from global if import in is lambda nonlocal not or pass raise "
                    + "return try while with yield match case");

    private static final Set<String> JAVASCRIPT_KEYWORDS = words(
            "await break case catch class const continue debugger default delete do else export "
                    + "extends false finally for function if import in instanceof let new null "
                    + "return static super switch this throw true try typeof undefined var void while "
                    + "with yield async of get set");

    private static final Set<String> TYPESCRIPT_KEYWORDS = words(
            "abstract any as asserts bigint boolean declare enum implements infer interface is keyof "
                    + "module namespace never number object private protected public readonly require "
                    + "string symbol type unique unknown "
                    + "await break case catch class const continue debugger default delete do else "
                    + "export extends false finally for function if import in instanceof let new null "
                    + "return static super switch this throw true try typeof undefined var void while "
                    + "with yield async of get set");

    private static final Set<String> C_KEYWORDS = words(
            "auto break case char const continue default do double else enum extern float for goto "
                    + "if inline int long register restrict return short signed sizeof static struct "
                    + "switch typedef union unsigned void volatile while _Bool _Complex _Imaginary "
                    + "true false NULL");

    private static final Set<String> CPP_KEYWORDS = words(
            "alignas alignof and and_eq asm auto bitand bitor bool break case catch char char16_t "
                    + "char32_t class compl const constexpr const_cast continue decltype default "
                    + "delete do double dynamic_cast else enum explicit export extern false float for "
                    + "friend goto if inline int long mutable namespace new noexcept not not_eq "
                    + "nullptr operator or or_eq private protected public register "
                    + "reinterpret_cast return short signed sizeof static static_assert static_cast "
                    + "struct switch template this thread_local throw true try typedef typeid "
                    + "typename union unsigned using virtual void volatile wchar_t while xor xor_eq "
                    + "concept consteval constinit co_await co_return co_yield requires");

    private static final Set<String> CSHARP_KEYWORDS = words(
            "abstract as base bool break byte case catch char checked class const continue decimal "
                    + "default delegate do double else enum event explicit extern false finally fixed "
                    + "float for foreach goto if implicit in int interface internal is lock long "
                    + "namespace new null object operator out override params private protected public "
                    + "readonly ref return sbyte sealed short sizeof stackalloc static string struct "
                    + "switch this throw true try typeof uint ulong unchecked unsafe ushort using "
                    + "virtual void volatile while var async await record init get set");

    private static final Set<String> GO_KEYWORDS = words(
            "break case chan const continue default defer else fallthrough for func go goto if "
                    + "import interface map package range return select struct switch type var true "
                    + "false nil iota make new len cap append copy delete panic recover");

    private static final Set<String> RUST_KEYWORDS = words(
            "as async await break const continue crate dyn else enum extern false fn for if impl in "
                    + "let loop match mod move mut pub ref return self Self static struct super trait "
                    + "true type unsafe use where while yield Some None Ok Err Box String Vec Option "
                    + "Result");

    private static final Set<String> SWIFT_KEYWORDS = words(
            "associatedtype class deinit enum extension fileprivate func import init inout internal "
                    + "let open operator private protocol public rethrows static struct subscript "
                    + "typealias var break case continue default defer do else fallthrough for guard "
                    + "if in repeat return switch where while as catch false is nil super self Self "
                    + "throw throws true try async await");

    private static final Set<String> SHELL_KEYWORDS = words(
            "if then else elif fi case esac for select while until do done in function time coproc "
                    + "local export readonly declare unset shift return exit break continue source "
                    + "alias echo cd set eval exec trap wait read printf test typeset true false");

    private static final Set<String> PHP_KEYWORDS = words(
            "abstract and array as break callable case catch class clone const continue declare "
                    + "default die do echo else elseif empty enddeclare endfor endforeach endif "
                    + "endswitch endwhile eval exit extends final finally fn for foreach function "
                    + "global goto if implements include include_once instanceof insteadof "
                    + "interface isset list match namespace new or print private protected public "
                    + "readonly require require_once return static switch throw trait try unset use "
                    + "var while xor yield true false null self parent");

    private static final Set<String> RUBY_KEYWORDS = words(
            "alias and begin break case class def defined do else elsif end ensure false for if in "
                    + "module next nil not or redo rescue retry return self super then true undef "
                    + "unless until when while yield require attr_reader attr_writer attr_accessor");

    private static final Set<String> LUA_KEYWORDS = words(
            "and break do else elseif end false for function goto if in local nil not or repeat "
                    + "return then true until while");

    private static final Set<String> SQL_KEYWORDS = words(
            "SELECT FROM WHERE INSERT INTO UPDATE DELETE CREATE TABLE DROP ALTER ADD JOIN LEFT "
                    + "RIGHT INNER OUTER ON AS AND OR NOT NULL IS IN LIKE BETWEEN GROUP BY ORDER "
                    + "HAVING LIMIT OFFSET UNION ALL DISTINCT VALUES SET PRIMARY KEY FOREIGN "
                    + "REFERENCES CASE WHEN THEN ELSE END TRUE FALSE");

    private static final Set<String> JSON_KEYWORDS = words("true false null");

    private static final Set<String> YAML_KEYWORDS = words("true false null yes no on off");

    private static final Set<String> INI_KEYWORDS = words("true false null yes no on off");

    private static final Set<String> CSS_KEYWORDS = words("important from to");

    private static final Set<String> MAKE_KEYWORDS = words(
            "ifeq ifneq ifdef ifndef else endif include define endef export unexport override "
                    + "subst patsubst strip findstring filter sort dir notdir suffix basename "
                    + "addsuffix addprefix join wildcard realpath abspath shell foreach call eval "
                    + "origin flavor value error warning info");

    private static final Map<Language, Rules> RULES = new HashMap<>();
    private static final Map<String, Language> EXTENSIONS = new HashMap<>();

    static {
        RULES.put(Language.JAVA, cStyle(JAVA_KEYWORDS, "\"'", true, false, true));
        RULES.put(Language.KOTLIN, cStyle(KOTLIN_KEYWORDS, "\"'", true, false, true));
        RULES.put(Language.GROOVY, cStyle(GROOVY_KEYWORDS, "\"'", true, false, true));
        RULES.put(Language.PYTHON, hashStyle(PYTHON_KEYWORDS, "\"'", true, true, false));
        RULES.put(Language.JAVASCRIPT, cStyle(JAVASCRIPT_KEYWORDS, "\"'`", false, false, true));
        RULES.put(Language.TYPESCRIPT, cStyle(TYPESCRIPT_KEYWORDS, "\"'`", false, false, true));
        RULES.put(Language.C, cStyle(C_KEYWORDS, "\"'", false, true, false));
        RULES.put(Language.CPP, cStyle(CPP_KEYWORDS, "\"'", false, true, false));
        RULES.put(Language.CSHARP, cStyle(CSHARP_KEYWORDS, "\"'", false, true, false));
        RULES.put(Language.GO, cStyle(GO_KEYWORDS, "\"'`", false, false, false));
        RULES.put(Language.RUST, cStyle(RUST_KEYWORDS, "\"'", false, false, false));
        RULES.put(Language.SWIFT, cStyle(SWIFT_KEYWORDS, "\"", true, false, true));
        RULES.put(Language.SHELL, hashStyle(SHELL_KEYWORDS, "\"'`", false, false, true));
        RULES.put(Language.PHP,
                new Rules(new String[]{"//", "#"}, "/*", "*/", "\"'", false, false, false,
                        false, false, false, PHP_KEYWORDS));
        RULES.put(Language.RUBY, hashStyle(RUBY_KEYWORDS, "\"'`", false, false, false));
        RULES.put(Language.LUA,
                new Rules(new String[]{"--"}, "--[[", "]]", "\"'", false, false, false,
                        false, false, false, LUA_KEYWORDS));
        RULES.put(Language.SQL,
                new Rules(new String[]{"--"}, "/*", "*/", "'", false, false, false,
                        true, true, false, SQL_KEYWORDS));
        RULES.put(Language.JSON,
                new Rules(new String[]{"//"}, "/*", "*/", "\"", false, false, false,
                        false, false, false, JSON_KEYWORDS));
        RULES.put(Language.CSS,
                new Rules(new String[0], "/*", "*/", "\"'", false, false, true,
                        false, false, false, CSS_KEYWORDS));
        RULES.put(Language.YAML, hashStyle(YAML_KEYWORDS, "\"'", false, false, true));
        RULES.put(Language.INI,
                new Rules(new String[]{"#", ";"}, null, null, "\"'", false, false, false,
                        false, false, true, INI_KEYWORDS));
        RULES.put(Language.MAKE,
                new Rules(new String[]{"#"}, null, null, "\"'", false, false, false,
                        false, false, false, MAKE_KEYWORDS));

        EXTENSIONS.put("java", Language.JAVA);
        EXTENSIONS.put("kt", Language.KOTLIN);
        EXTENSIONS.put("kts", Language.KOTLIN);
        EXTENSIONS.put("groovy", Language.GROOVY);
        EXTENSIONS.put("gradle", Language.GROOVY);
        EXTENSIONS.put("py", Language.PYTHON);
        EXTENSIONS.put("pyw", Language.PYTHON);
        EXTENSIONS.put("pyi", Language.PYTHON);
        EXTENSIONS.put("js", Language.JAVASCRIPT);
        EXTENSIONS.put("mjs", Language.JAVASCRIPT);
        EXTENSIONS.put("cjs", Language.JAVASCRIPT);
        EXTENSIONS.put("jsx", Language.JAVASCRIPT);
        EXTENSIONS.put("ts", Language.TYPESCRIPT);
        EXTENSIONS.put("tsx", Language.TYPESCRIPT);
        EXTENSIONS.put("mts", Language.TYPESCRIPT);
        EXTENSIONS.put("cts", Language.TYPESCRIPT);
        EXTENSIONS.put("c", Language.C);
        EXTENSIONS.put("h", Language.C);
        EXTENSIONS.put("cpp", Language.CPP);
        EXTENSIONS.put("cc", Language.CPP);
        EXTENSIONS.put("cxx", Language.CPP);
        EXTENSIONS.put("hpp", Language.CPP);
        EXTENSIONS.put("hh", Language.CPP);
        EXTENSIONS.put("hxx", Language.CPP);
        EXTENSIONS.put("cs", Language.CSHARP);
        EXTENSIONS.put("go", Language.GO);
        EXTENSIONS.put("rs", Language.RUST);
        EXTENSIONS.put("swift", Language.SWIFT);
        EXTENSIONS.put("sh", Language.SHELL);
        EXTENSIONS.put("bash", Language.SHELL);
        EXTENSIONS.put("zsh", Language.SHELL);
        EXTENSIONS.put("ksh", Language.SHELL);
        EXTENSIONS.put("php", Language.PHP);
        EXTENSIONS.put("rb", Language.RUBY);
        EXTENSIONS.put("lua", Language.LUA);
        EXTENSIONS.put("sql", Language.SQL);
        EXTENSIONS.put("json", Language.JSON);
        EXTENSIONS.put("jsonc", Language.JSON);
        EXTENSIONS.put("json5", Language.JSON);
        EXTENSIONS.put("xml", Language.XML);
        EXTENSIONS.put("xhtml", Language.XML);
        EXTENSIONS.put("svg", Language.XML);
        EXTENSIONS.put("plist", Language.XML);
        EXTENSIONS.put("html", Language.HTML);
        EXTENSIONS.put("htm", Language.HTML);
        EXTENSIONS.put("css", Language.CSS);
        EXTENSIONS.put("scss", Language.CSS);
        EXTENSIONS.put("sass", Language.CSS);
        EXTENSIONS.put("less", Language.CSS);
        EXTENSIONS.put("yaml", Language.YAML);
        EXTENSIONS.put("yml", Language.YAML);
        EXTENSIONS.put("toml", Language.INI);
        EXTENSIONS.put("ini", Language.INI);
        EXTENSIONS.put("cfg", Language.INI);
        EXTENSIONS.put("conf", Language.INI);
        EXTENSIONS.put("properties", Language.INI);
        EXTENSIONS.put("md", Language.MARKDOWN);
        EXTENSIONS.put("markdown", Language.MARKDOWN);
        EXTENSIONS.put("mdown", Language.MARKDOWN);
        EXTENSIONS.put("note", Language.MARKDOWN);
        EXTENSIONS.put("mk", Language.MAKE);
    }

    private SyntaxHighlighter() {
    }

    private static Rules cStyle(Set<String> keywords, String quotes, boolean tripleQuotes,
                                boolean preprocessor, boolean annotations) {
        return new Rules(new String[]{"//"}, "/*", "*/", quotes, tripleQuotes, preprocessor,
                annotations, false, false, false, keywords);
    }

    private static Rules hashStyle(Set<String> keywords, String quotes, boolean tripleQuotes,
                                   boolean annotations, boolean hashNeedsSpace) {
        return new Rules(new String[]{"#"}, null, null, quotes, tripleQuotes, false,
                annotations, false, false, hashNeedsSpace, keywords);
    }

    static Language detect(String fileName) {
        if (fileName == null || fileName.isEmpty()) {
            return Language.PLAIN;
        }
        String lower = fileName.toLowerCase(Locale.US);
        int slash = Math.max(lower.lastIndexOf('/'), lower.lastIndexOf('\\'));
        String base = lower.substring(slash + 1);
        if (base.equals("dockerfile") || base.startsWith("dockerfile.")) {
            return Language.SHELL;
        }
        if (base.equals("makefile") || base.equals("gnumakefile")
                || base.equals("cmakelists.txt")) {
            return Language.MAKE;
        }
        if (base.equals(".bashrc") || base.equals(".zshrc") || base.equals(".profile")) {
            return Language.SHELL;
        }
        if (base.equals(".gitignore") || base.equals(".dockerignore") || base.equals(".env")
                || base.startsWith(".env.")) {
            return Language.INI;
        }
        int dot = base.lastIndexOf('.');
        if (dot <= 0 || dot == base.length() - 1) {
            return Language.PLAIN;
        }
        Language language = EXTENSIONS.get(base.substring(dot + 1));
        return language != null ? language : Language.PLAIN;
    }

    static CharSequence highlight(String text, Language language, Palette palette) {
        if (text == null || text.isEmpty() || language == null || language == Language.PLAIN
                || text.length() > MAX_HIGHLIGHT_CHARS) {
            return text;
        }
        if (language == Language.XML || language == Language.HTML) {
            return highlightMarkup(text, palette);
        }
        if (language == Language.MARKDOWN) {
            return highlightMarkdown(text, palette);
        }
        Rules rules = RULES.get(language);
        if (rules == null) {
            return text;
        }
        return highlightCode(text, rules, palette);
    }

    private static CharSequence highlightCode(String text, Rules rules, Palette palette) {
        SpannableString result = new SpannableString(text);
        int length = text.length();
        int index = 0;
        int spans = 0;

        while (index < length && spans < MAX_SPANS) {
            char c = text.charAt(index);
            if (Character.isWhitespace(c)) {
                index++;
                continue;
            }

            if (rules.blockStart != null && text.startsWith(rules.blockStart, index)) {
                int end = text.indexOf(rules.blockEnd, index + rules.blockStart.length());
                end = end < 0 ? length : end + rules.blockEnd.length();
                result.setSpan(new ForegroundColorSpan(palette.comment), index, end,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                spans++;
                index = end;
                continue;
            }

            String lineComment = matchLineComment(text, index, rules);
            if (lineComment != null) {
                int end = text.indexOf('\n', index);
                if (end < 0) {
                    end = length;
                }
                result.setSpan(new ForegroundColorSpan(palette.comment), index, end,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                spans++;
                index = end;
                continue;
            }

            if (rules.preprocessor && c == '#' && isLineStart(text, index)) {
                int end = text.indexOf('\n', index);
                if (end < 0) {
                    end = length;
                }
                result.setSpan(new ForegroundColorSpan(palette.annotation), index, end,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                spans++;
                index = end;
                continue;
            }

            if (rules.tripleQuotes && rules.isQuote(c)
                    && index + 2 < length
                    && text.charAt(index + 1) == c && text.charAt(index + 2) == c) {
                String delimiter = new String(new char[]{c, c, c});
                int end = text.indexOf(delimiter, index + 3);
                end = end < 0 ? length : end + 3;
                result.setSpan(new ForegroundColorSpan(palette.string), index, end,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                spans++;
                index = end;
                continue;
            }

            if (rules.isQuote(c)) {
                int end = scanQuoted(text, index, c, c == '`', rules.doubledQuoteEscape);
                if (end > index) {
                    result.setSpan(new ForegroundColorSpan(palette.string), index, end,
                            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    spans++;
                    index = end;
                    continue;
                }
                if (c == '\'' && index + 1 < length
                        && Character.isJavaIdentifierStart(text.charAt(index + 1))) {
                    // Rust lifetimes such as 'static, and stray apostrophes.
                    index++;
                    while (index < length
                            && Character.isJavaIdentifierPart(text.charAt(index))) {
                        index++;
                    }
                    continue;
                }
                index++;
                continue;
            }

            if (rules.annotations && c == '@' && index + 1 < length
                    && Character.isJavaIdentifierStart(text.charAt(index + 1))) {
                int end = index + 2;
                while (end < length
                        && Character.isJavaIdentifierPart(text.charAt(end))) {
                    end++;
                }
                result.setSpan(new ForegroundColorSpan(palette.annotation), index, end,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                spans++;
                index = end;
                continue;
            }

            if (Character.isDigit(c)
                    || (c == '.' && index + 1 < length
                    && Character.isDigit(text.charAt(index + 1)))) {
                int end = scanNumber(text, index);
                result.setSpan(new ForegroundColorSpan(palette.number), index, end,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                spans++;
                index = end;
                continue;
            }

            if (Character.isJavaIdentifierStart(c)) {
                int end = index + 1;
                while (end < length
                        && Character.isJavaIdentifierPart(text.charAt(end))) {
                    end++;
                }
                String word = text.substring(index, end);
                String lookup = rules.caseInsensitiveKeywords
                        ? word.toUpperCase(Locale.US) : word;
                if (rules.keywords.contains(lookup)) {
                    result.setSpan(new ForegroundColorSpan(palette.keyword), index, end,
                            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    spans++;
                } else {
                    int next = end;
                    while (next < length && Character.isWhitespace(text.charAt(next))) {
                        next++;
                    }
                    if (next < length && text.charAt(next) == '(') {
                        result.setSpan(new ForegroundColorSpan(palette.function), index, end,
                                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                        spans++;
                    }
                }
                index = end;
                continue;
            }

            index++;
        }
        return result;
    }

    private static CharSequence highlightMarkup(String text, Palette palette) {
        SpannableString result = new SpannableString(text);
        int length = text.length();
        int index = 0;
        int[] spans = {0};

        while (index < length && spans[0] < MAX_SPANS) {
            int tagStart = text.indexOf('<', index);
            if (tagStart < 0) {
                break;
            }

            if (text.startsWith("<!--", tagStart)) {
                int end = text.indexOf("-->", tagStart + 4);
                end = end < 0 ? length : end + 3;
                addColor(result, tagStart, end, palette.comment, spans);
                index = end;
                continue;
            }
            if (text.startsWith("<![CDATA[", tagStart)) {
                int end = text.indexOf("]]>", tagStart + 9);
                end = end < 0 ? length : end + 3;
                addColor(result, tagStart, end, palette.string, spans);
                index = end;
                continue;
            }
            if (text.startsWith("<?", tagStart) || text.startsWith("<!", tagStart)) {
                int end = text.indexOf('>', tagStart + 2);
                end = end < 0 ? length : end + 1;
                addColor(result, tagStart, end, palette.annotation, spans);
                index = end;
                continue;
            }

            int cursor = tagStart + 1;
            if (cursor < length && text.charAt(cursor) == '/') {
                cursor++;
            }
            int nameStart = cursor;
            while (cursor < length && isTagNameChar(text.charAt(cursor))) {
                cursor++;
            }
            if (cursor == nameStart) {
                index = tagStart + 1;
                continue;
            }
            addColor(result, nameStart, cursor, palette.keyword, spans);

            while (cursor < length && spans[0] < MAX_SPANS) {
                char c = text.charAt(cursor);
                if (c == '>') {
                    cursor++;
                    break;
                }
                if (c == '/' && cursor + 1 < length && text.charAt(cursor + 1) == '>') {
                    cursor += 2;
                    break;
                }
                if (Character.isWhitespace(c) || c == '=') {
                    cursor++;
                    continue;
                }
                if (c == '"' || c == '\'') {
                    int end = scanQuoted(text, cursor, c, false, false);
                    if (end > cursor) {
                        addColor(result, cursor, end, palette.string, spans);
                        cursor = end;
                    } else {
                        cursor++;
                    }
                    continue;
                }
                if (isTagNameChar(c) || c == '@') {
                    int attrStart = cursor;
                    while (cursor < length && (isTagNameChar(text.charAt(cursor))
                            || text.charAt(cursor) == '@')) {
                        cursor++;
                    }
                    addColor(result, attrStart, cursor, palette.function, spans);
                    continue;
                }
                cursor++;
            }
            index = Math.max(cursor, tagStart + 1);
        }
        return result;
    }

    private static CharSequence highlightMarkdown(String text, Palette palette) {
        SpannableString result = new SpannableString(text);
        int length = text.length();
        int lineStart = 0;
        boolean inFence = false;
        int[] spans = {0};

        while (lineStart < length && spans[0] < MAX_SPANS) {
            int lineEnd = text.indexOf('\n', lineStart);
            if (lineEnd < 0) {
                lineEnd = length;
            }
            String line = text.substring(lineStart, lineEnd);
            String trimmed = line.trim();

            if (trimmed.startsWith("```") || trimmed.startsWith("~~~")) {
                addColor(result, lineStart, lineEnd, palette.comment, spans);
                inFence = !inFence;
            } else if (inFence) {
                // Leave code inside fenced blocks in the normal text colour.
            } else {
                int heading = 0;
                while (heading < line.length() && line.charAt(heading) == '#') {
                    heading++;
                }
                if (heading > 0 && (heading == line.length()
                        || Character.isWhitespace(line.charAt(heading)))) {
                    addColor(result, lineStart, lineEnd, palette.keyword, spans);
                    if (spans[0] < MAX_SPANS) {
                        result.setSpan(new StyleSpan(Typeface.BOLD), lineStart, lineEnd,
                                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                        spans[0]++;
                    }
                } else if (trimmed.startsWith(">")) {
                    int marker = line.indexOf('>');
                    addColor(result, lineStart + marker, lineStart + marker + 1,
                            palette.comment, spans);
                }
                highlightInlineMarkdown(result, text, lineStart, lineEnd, palette, spans);
            }
            lineStart = lineEnd + 1;
        }
        return result;
    }

    private static void highlightInlineMarkdown(SpannableString result, String text,
                                                int start, int end, Palette palette,
                                                int[] spans) {
        int index = start;
        while (index < end && spans[0] < MAX_SPANS) {
            char c = text.charAt(index);
            if (c == '`') {
                int close = text.indexOf('`', index + 1);
                if (close >= 0 && close < end) {
                    addColor(result, index, close + 1, palette.string, spans);
                    index = close + 1;
                    continue;
                }
            } else if (c == '[') {
                int closeBracket = text.indexOf(']', index + 1);
                if (closeBracket >= 0 && closeBracket < end
                        && closeBracket + 1 < end && text.charAt(closeBracket + 1) == '(') {
                    int closeParen = text.indexOf(')', closeBracket + 2);
                    if (closeParen >= 0 && closeParen < end) {
                        addColor(result, index + 1, closeBracket, palette.function, spans);
                        addColor(result, closeBracket + 2, closeParen,
                                palette.annotation, spans);
                        index = closeParen + 1;
                        continue;
                    }
                }
            }
            index++;
        }
    }

    private static void addColor(SpannableString text, int start, int end,
                                 int color, int[] spans) {
        if (start >= end || spans[0] >= MAX_SPANS) {
            return;
        }
        text.setSpan(new ForegroundColorSpan(color), start, end,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        spans[0]++;
    }

    private static String matchLineComment(String text, int index, Rules rules) {
        for (String prefix : rules.lineComments) {
            if (!text.startsWith(prefix, index)) {
                continue;
            }
            if (rules.hashNeedsSpace && (prefix.equals("#") || prefix.equals(";"))
                    && index > 0 && !isCommentBoundary(text.charAt(index - 1))) {
                continue;
            }
            return prefix;
        }
        return null;
    }

    private static boolean isCommentBoundary(char c) {
        return Character.isWhitespace(c) || c == ';' || c == '&' || c == '|'
                || c == '(';
    }

    private static boolean isLineStart(String text, int index) {
        for (int i = index - 1; i >= 0 && text.charAt(i) != '\n'; i--) {
            if (!Character.isWhitespace(text.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    private static int scanQuoted(String text, int start, char quote,
                                  boolean allowNewline, boolean doubledQuoteEscape) {
        int length = text.length();
        int index = start + 1;
        while (index < length) {
            char c = text.charAt(index);
            if (c == '\\') {
                index += 2;
                continue;
            }
            if (c == quote) {
                if (doubledQuoteEscape && index + 1 < length
                        && text.charAt(index + 1) == quote) {
                    index += 2;
                    continue;
                }
                return index + 1;
            }
            if (c == '\n' && !allowNewline) {
                return -1;
            }
            index++;
        }
        return -1;
    }

    private static int scanNumber(String text, int start) {
        int length = text.length();
        int index = start;
        if (text.charAt(index) == '0' && index + 1 < length
                && "xXbBoO".indexOf(text.charAt(index + 1)) >= 0) {
            index += 2;
            while (index < length
                    && (Character.isLetterOrDigit(text.charAt(index))
                    || text.charAt(index) == '_')) {
                index++;
            }
            return index;
        }
        while (index < length && (Character.isDigit(text.charAt(index))
                || text.charAt(index) == '_')) {
            index++;
        }
        if (index < length && text.charAt(index) == '.' && index + 1 < length
                && Character.isDigit(text.charAt(index + 1))) {
            index++;
            while (index < length && (Character.isDigit(text.charAt(index))
                    || text.charAt(index) == '_')) {
                index++;
            }
        }
        if (index < length && (text.charAt(index) == 'e' || text.charAt(index) == 'E')) {
            int exponent = index + 1;
            if (exponent < length
                    && (text.charAt(exponent) == '+' || text.charAt(exponent) == '-')) {
                exponent++;
            }
            if (exponent < length && Character.isDigit(text.charAt(exponent))) {
                index = exponent;
                while (index < length && Character.isDigit(text.charAt(index))) {
                    index++;
                }
            }
        }
        return index;
    }

    private static boolean isTagNameChar(char c) {
        return Character.isLetterOrDigit(c) || c == ':' || c == '-' || c == '_' || c == '.';
    }

    private static Set<String> words(String value) {
        return Collections.unmodifiableSet(new HashSet<>(
                Arrays.asList(value.trim().split("\\s+"))));
    }
}
