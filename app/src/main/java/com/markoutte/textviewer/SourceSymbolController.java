package com.markoutte.textviewer;

import android.graphics.Rect;
import android.os.SystemClock;
import android.text.Editable;
import android.text.Layout;
import android.text.Spannable;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.style.BackgroundColorSpan;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.EditText;
import android.widget.TextView;

import java.io.File;
import java.io.FileInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Lightweight symbol navigation for source files: single tap highlights a symbol
 * and its usages, second tap jumps to its definition in this or an imported file.
 */
final class SourceSymbolController {

    interface Host {
        boolean isDestroyed();
        boolean isCodeDocument();
        boolean isEditingMode();
        String codeText();
        int treeSitterLanguageId();
        int currentCodeLine();
        File currentDocumentFile();
        File relatedLocalDir();
        boolean isAllowedLocalFile(File file);
        void jumpToCodeLine(int line);
        void openLinkedLocalDocumentAt(File file, File root, int line, String symbol);
        void toast(int resourceId);
        int color(int resourceId);
        int dp(int value);
    }

    private static final class Definition {
        final String name;
        final int line;
        final File file;
        final boolean currentFile;

        Definition(String name, int line, File file, boolean currentFile) {
            this.name = name;
            this.line = line;
            this.file = file;
            this.currentFile = currentFile;
        }
    }

    private static final class Analysis {
        final long modified;
        final long size;
        final String source;
        final List<SourceOutline.Entry> entries;
        final List<String> imports;

        Analysis(long modified, long size, String source,
                 List<SourceOutline.Entry> entries, List<String> imports) {
            this.modified = modified;
            this.size = size;
            this.source = source;
            this.entries = entries;
            this.imports = imports;
        }
    }

    private static final Map<String, Analysis> CACHE = new ConcurrentHashMap<>();
    private static final int MAX_NEIGHBOR_FILES = 80;
    private static final int MAX_IMPORT_DEPTH = 2;
    private static final int MAX_IMPORT_FILES = 40;
    private static final long MAX_IMPORT_FILE_BYTES = 4L * 1024L * 1024L;
    private static final int ROLE_ANY = 0;
    private static final int ROLE_QUALIFIER = 1;
    private static final int ROLE_MEMBER = 2;

    private final TextView contentView;
    private final EditText editor;
    private final Host host;
    private final int touchSlop;

    private int resolveToken;
    private boolean tracking;
    private View trackedView;
    private float downX;
    private float downY;
    private long downTime;

    private boolean active;
    private String symbolName;
    private final List<int[]> ranges = new ArrayList<>();
    private final List<BackgroundColorSpan> spans = new ArrayList<>();
    private Spannable spanTarget;
    private boolean targetCurrentFile;
    private int targetLine;
    private File targetFile;

    SourceSymbolController(TextView contentView, EditText editor, Host host) {
        this.contentView = contentView;
        this.editor = editor;
        this.host = host;
        this.touchSlop = ViewConfiguration.get(contentView.getContext()).getScaledTouchSlop();
    }

    void attach() {
        if (contentView != null) contentView.setOnTouchListener(this::onTouch);
        if (editor != null) editor.setOnTouchListener(this::onTouch);
    }

    private TextView activeView() {
        return host.isEditingMode() ? editor : contentView;
    }

    void onDocumentChanged() {
        clearHighlightInternal(true);
    }

    void onTextChanged() {
        if (active) clearHighlightInternal(true);
    }

    void clearHighlightInternal(boolean cancelPending) {
        if (cancelPending) resolveToken++;
        if (spanTarget != null) {
            for (BackgroundColorSpan span : spans) {
                try {
                    spanTarget.removeSpan(span);
                } catch (Throwable ignored) {
                    // The text storage may already be gone.
                }
            }
        }
        spans.clear();
        spanTarget = null;
        ranges.clear();
        active = false;
        symbolName = null;
        targetFile = null;
        targetLine = 0;
        targetCurrentFile = false;
        TextView view = activeView();
        if (view != null) view.invalidate();
    }

    boolean onTouch(View view, MotionEvent event) {
        if (view == null || event == null || !host.isCodeDocument()) {
            tracking = false;
            return false;
        }
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            if (event.getPointerCount() != 1) {
                tracking = false;
                return false;
            }
            tracking = true;
            trackedView = view;
            downX = event.getX();
            downY = event.getY();
            downTime = SystemClock.uptimeMillis();
            return false;
        }
        if (action == MotionEvent.ACTION_MOVE) {
            if (tracking && (Math.abs(event.getX() - downX) > touchSlop
                    || Math.abs(event.getY() - downY) > touchSlop)) {
                tracking = false;
            }
            return false;
        }
        if (action == MotionEvent.ACTION_UP) {
            boolean tap = tracking && trackedView == view
                    && SystemClock.uptimeMillis() - downTime <= 450L
                    && Math.abs(event.getX() - downX) <= touchSlop
                    && Math.abs(event.getY() - downY) <= touchSlop;
            tracking = false;
            trackedView = null;
            if (tap && view instanceof TextView) {
                handleTap((TextView) view, event.getX(), event.getY());
            }
            return false;
        }
        if (action == MotionEvent.ACTION_CANCEL) {
            tracking = false;
            trackedView = null;
        }
        return false;
    }

    private int offsetAt(TextView view, float x, float y) {
        Layout layout = view.getLayout();
        if (layout == null) return -1;
        float contentY = y + view.getScrollY() - view.getTotalPaddingTop();
        if (contentY < 0 || contentY > layout.getHeight()) return -1;
        int line = layout.getLineForVertical(
                Math.max(0, Math.min(layout.getHeight() - 1, Math.round(contentY))));
        float contentX = x + view.getScrollX() - view.getTotalPaddingLeft();
        int offset = layout.getOffsetForHorizontal(line, contentX);
        return Math.max(0, Math.min(offset, view.length()));
    }

    private boolean isIdentifierChar(char c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == '$';
    }

    private int[] wordAt(CharSequence text, int offset) {
        if (text == null || text.length() == 0) return null;
        int index = Math.max(0, Math.min(offset, text.length() - 1));
        if (!isIdentifierChar(text.charAt(index))) {
            if (index > 0 && isIdentifierChar(text.charAt(index - 1))) index--;
            else return null;
        }
        int start = index;
        while (start > 0 && isIdentifierChar(text.charAt(start - 1))) start--;
        int end = index + 1;
        while (end < text.length() && isIdentifierChar(text.charAt(end))) end++;
        if (end <= start) return null;
        return new int[]{start, end};
    }

    private boolean tapMatchesWord(TextView view, float x, int start, int end) {
        Layout layout = view.getLayout();
        if (layout == null || start < 0 || end <= start) return false;
        int line = layout.getLineForOffset(start);
        float left = layout.getPrimaryHorizontal(start);
        float right = layout.getPrimaryHorizontal(end);
        if (right < left) {
            float tmp = left;
            left = right;
            right = tmp;
        }
        float contentX = x + view.getScrollX() - view.getTotalPaddingLeft();
        float margin = host.dp(8);
        return contentX >= left - margin && contentX <= right + margin
                && line >= 0;
    }

    private void handleTap(TextView view, float x, float y) {
        CharSequence text = view.getText();
        if (text == null || text.length() == 0) {
            if (active) clearHighlightInternal(true);
            return;
        }
        int offset = offsetAt(view, x, y);
        if (offset < 0) {
            if (active) clearHighlightInternal(true);
            return;
        }
        int[] word = wordAt(text, offset);
        if (word == null || !tapMatchesWord(view, x, word[0], word[1])) {
            if (active) clearHighlightInternal(true);
            return;
        }
        if (active && isHighlighted(word[0], word[1])) {
            navigateToDefinition();
            return;
        }
        String symbol = text.subSequence(word[0], word[1]).toString();
        if (symbol.isEmpty()) return;
        String source = text.toString();
        int languageId = host.treeSitterLanguageId();
        if (languageId < 0) return;
        if (active) clearHighlightInternal(false);
        int clickLine = lineForOffset(view, word[0]);
        int role = symbolRole(source, word[0], word[1], languageId);
        final int token = ++resolveToken;
        final File currentFile = host.currentDocumentFile();
        final File relatedDir = host.relatedLocalDir();
        AppExecutors.io().execute(() -> {
            List<int[]> occurrences = findOccurrences(source, symbol);
            if (view != null) {
                view.post(() -> {
                    if (token != resolveToken || host.isDestroyed()
                            || !host.isCodeDocument()) {
                        return;
                    }
                    String current = host.codeText();
                    if (current == null || !current.equals(source)) return;
                    if (occurrences.isEmpty()) {
                        clearHighlightInternal(false);
                        return;
                    }
                    // Local variables are not part of the outline, but their
                    // usages can still be highlighted in the current file.
                    applyHighlight(occurrences, symbol, null);
                });
            }
            Definition definition = resolveDefinition(source, languageId, symbol,
                    clickLine, role, currentFile, relatedDir);
            if (definition != null && view != null) {
                view.post(() -> {
                    if (token != resolveToken || host.isDestroyed()
                            || !host.isCodeDocument()) {
                        return;
                    }
                    String current = host.codeText();
                    if (current == null || !current.equals(source)) return;
                    if (!active || !symbol.equals(symbolName)) return;
                    targetCurrentFile = definition.currentFile;
                    targetLine = definition.line;
                    targetFile = definition.file;
                });
            }
        });
    }

    private int lineForOffset(TextView view, int offset) {
        Layout layout = view.getLayout();
        if (layout == null) return 1;
        return Math.max(1, Math.min(layout.getLineCount(),
                layout.getLineForOffset(offset) + 1));
    }

    private boolean isHighlighted(int start, int end) {
        for (int[] range : ranges) {
            if (range[0] == start && range[1] == end) return true;
            if (start < range[1] && end > range[0]) return true;
        }
        return false;
    }

    private void applyHighlight(List<int[]> occurrences, String symbol,
                                Definition definition) {
        TextView view = activeView();
        if (view == null) return;
        CharSequence content = view.getText();
        if (!(content instanceof Spannable)) return;
        Spannable spannable = (Spannable) content;
        clearHighlightInternal(false);
        int base = host.color(R.color.accent);
        int highlightColor = (base & 0x00FFFFFF) | 0x33000000;
        for (int[] range : occurrences) {
            if (range == null || range[1] <= range[0]) continue;
            BackgroundColorSpan span = new BackgroundColorSpan(highlightColor);
            spannable.setSpan(span, range[0], range[1], Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            spans.add(span);
            ranges.add(range);
        }
        spanTarget = spannable;
        active = !ranges.isEmpty();
        symbolName = symbol;
        if (definition != null) {
            targetCurrentFile = definition.currentFile;
            targetLine = definition.line;
            targetFile = definition.file;
        } else {
            targetCurrentFile = false;
            targetLine = 0;
            targetFile = null;
        }
        view.invalidate();
    }

    private void navigateToDefinition() {
        if (!active || targetLine <= 0) return;
        File current = host.currentDocumentFile();
        boolean sameFile = targetCurrentFile || targetFile == null
                || (current != null && sameCanonicalFile(targetFile, current));
        if (sameFile) {
            host.jumpToCodeLine(targetLine);
            return;
        }
        if (!host.isAllowedLocalFile(targetFile)) {
            host.toast(R.string.symbol_cannot_open);
            return;
        }
        File root = host.relatedLocalDir();
        if (root == null && current != null) root = current.getParentFile();
        host.openLinkedLocalDocumentAt(targetFile, root, targetLine, symbolName);
    }

    private static boolean sameCanonicalFile(File left, File right) {
        if (left == null || right == null) return false;
        try {
            return left.getCanonicalFile().equals(right.getCanonicalFile());
        } catch (Exception ignored) {
            return left.getAbsoluteFile().equals(right.getAbsoluteFile());
        }
    }

    void selectSymbolInCurrentDocument(String symbol, int definitionLine) {
        if (symbol == null || symbol.isEmpty() || host.isDestroyed()) return;
        String source = host.codeText();
        if (source == null || source.isEmpty() || !host.isCodeDocument()) return;
        Definition definition = new Definition(symbol, Math.max(1, definitionLine),
                host.currentDocumentFile(), true);
        applyHighlight(findOccurrences(source, symbol), symbol, definition);
    }

    private static List<int[]> findOccurrences(String text, String symbol) {
        List<int[]> result = new ArrayList<>();
        if (text == null || symbol == null || symbol.isEmpty()) return result;
        int from = 0;
        int length = text.length();
        while (from < length && result.size() < 5000) {
            int index = text.indexOf(symbol, from);
            if (index < 0) break;
            int end = index + symbol.length();
            boolean leftOk = index == 0 || !isIdentifierCharAt(text, index - 1);
            boolean rightOk = end >= length || !isIdentifierCharAt(text, end);
            if (leftOk && rightOk) result.add(new int[]{index, end});
            from = index + Math.max(1, symbol.length());
        }
        return result;
    }

    private static boolean isIdentifierCharAt(String text, int index) {
        if (index < 0 || index >= text.length()) return false;
        char c = text.charAt(index);
        return Character.isLetterOrDigit(c) || c == '_' || c == '$';
    }

    private static int symbolRole(String source, int start, int end, int languageId) {
        if (source == null) return ROLE_ANY;
        boolean backslashSeparator = languageId == TreeSitterBridge.LANGUAGE_PHP;
        int next = end;
        while (next < source.length() && Character.isWhitespace(source.charAt(next))) next++;
        if (next < source.length()) {
            char c = source.charAt(next);
            if (c == '.' || (c == '\\' && backslashSeparator)) return ROLE_QUALIFIER;
            if (c == ':' && next + 1 < source.length()
                    && source.charAt(next + 1) == ':') {
                return ROLE_QUALIFIER;
            }
            if (c == '-' && next + 1 < source.length()
                    && source.charAt(next + 1) == '>') {
                return ROLE_QUALIFIER;
            }
        }
        int prev = start - 1;
        while (prev >= 0 && Character.isWhitespace(source.charAt(prev))) prev--;
        if (prev >= 0) {
            char c = source.charAt(prev);
            if (c == '.' || (c == '\\' && backslashSeparator)) return ROLE_MEMBER;
            if (c == ':' && prev - 1 >= 0 && source.charAt(prev - 1) == ':') {
                return ROLE_MEMBER;
            }
            if (c == '>' && prev - 1 >= 0 && source.charAt(prev - 1) == '-') {
                return ROLE_MEMBER;
            }
        }
        return ROLE_ANY;
    }

    private static int kindRank(String kind, int role) {
        boolean typeLike = "type".equals(kind) || "namespace".equals(kind);
        if (role == ROLE_QUALIFIER) {
            return typeLike ? 0 : 10;
        }
        if (role == ROLE_MEMBER) {
            if ("method".equals(kind) || "field".equals(kind)) return 0;
            if (typeLike) return 5;
            return 10;
        }
        return 0;
    }

    private static boolean kindMatchesRole(String kind, int role) {
        if (role == ROLE_ANY) return true;
        if (role == ROLE_QUALIFIER) {
            return "type".equals(kind) || "namespace".equals(kind);
        }
        return "method".equals(kind) || "field".equals(kind)
                || "type".equals(kind) || "namespace".equals(kind);
    }

    private Definition resolveDefinition(String source, int languageId, String symbol,
                                         int clickLine, int role, File currentFile,
                                         File relatedDir) {
        List<SourceOutline.Entry> currentEntries = SourceOutline.parse(source, languageId);
        SourceOutline.Entry local = findEntry(currentEntries, symbol, clickLine, role);
        boolean localPreferred = local != null && kindMatchesRole(local.kind, role);
        if (localPreferred) {
            return new Definition(symbol, local.line, currentFile, true);
        }
        if (currentFile == null && relatedDir == null) {
            return local == null ? null
                    : new Definition(symbol, local.line, currentFile, true);
        }
        File baseDir = relatedDir;
        if (baseDir == null && currentFile != null) baseDir = currentFile.getParentFile();
        if (baseDir == null) {
            return local == null ? null
                    : new Definition(symbol, local.line, currentFile, true);
        }
        Set<String> visited = new HashSet<>();
        if (currentFile != null) visited.add(canonicalKey(currentFile));
        List<File> directImports = resolveImports(source, languageId, baseDir, baseDir,
                currentFile, visited);
        Definition found = searchFiles(directImports, symbol, clickLine, role,
                languageId, baseDir, visited, 0);
        if (found != null) return found;
        List<File> siblings = siblingFiles(baseDir, currentFile, languageId);
        for (File file : siblings) {
            if (file == null || !host.isAllowedLocalFile(file)) continue;
            String key = canonicalKey(file);
            if (key == null || !visited.add(key)) continue;
            int fileLanguage = languageForFile(file, languageId);
            Analysis analysis = loadAnalysis(file, fileLanguage);
            if (analysis == null) continue;
            SourceOutline.Entry entry = findEntry(analysis.entries, symbol, clickLine, role);
            if (entry != null) {
                found = new Definition(symbol, entry.line, file, false);
                break;
            }
        }
        if (found != null) return found;
        if (local != null) {
            return new Definition(symbol, local.line, currentFile, true);
        }
        return null;
    }

    private Definition searchFiles(List<File> initial, String symbol, int clickLine,
                                   int role, int parentLanguage, File root,
                                   Set<String> visited, int depth) {
        if (initial == null || initial.isEmpty()) return null;
        ArrayDeque<FileDepth> queue = new ArrayDeque<>();
        for (File file : initial) queue.add(new FileDepth(file, 0));
        int processed = 0;
        while (!queue.isEmpty() && processed < MAX_IMPORT_FILES) {
            FileDepth item = queue.poll();
            File file = item.file;
            if (file == null || item.depth > MAX_IMPORT_DEPTH) continue;
            if (!host.isAllowedLocalFile(file)) continue;
            String key = canonicalKey(file);
            if (key == null || !visited.add(key)) continue;
            processed++;
            int fileLanguage = languageForFile(file, parentLanguage);
            Analysis analysis = loadAnalysis(file, fileLanguage);
            if (analysis == null) continue;
            SourceOutline.Entry entry = findEntry(analysis.entries, symbol, clickLine, role);
            if (entry != null) {
                return new Definition(symbol, entry.line, file, false);
            }
            if (item.depth < MAX_IMPORT_DEPTH) {
                File baseDir = file.getParentFile();
                if (baseDir == null) baseDir = root;
                List<File> nested = resolveImports(analysisSource(file, analysis),
                        fileLanguage, baseDir, root, file, visited);
                for (File next : nested) {
                    if (next != null) queue.add(new FileDepth(next, item.depth + 1));
                }
            }
        }
        return null;
    }

    private static final class FileDepth {
        final File file;
        final int depth;

        FileDepth(File file, int depth) {
            this.file = file;
            this.depth = depth;
        }
    }

    private String analysisSource(File file, Analysis analysis) {
        return analysis == null ? null : analysis.source;
    }

    private SourceOutline.Entry findEntry(List<SourceOutline.Entry> entries,
                                          String symbol, int clickLine, int role) {
        if (entries == null || entries.isEmpty()) return null;
        SourceOutline.Entry best = null;
        int bestRank = Integer.MAX_VALUE;
        int bestDistance = Integer.MAX_VALUE;
        boolean bestBefore = false;
        SourceOutline.Entry first = null;
        for (SourceOutline.Entry entry : entries) {
            if (entry == null || entry.name == null || !entry.name.equals(symbol)) continue;
            int rank = kindRank(entry.kind, role);
            if (rank > bestRank) continue;
            if (rank < bestRank) {
                best = entry;
                bestRank = rank;
                bestDistance = Math.abs(entry.line - clickLine);
                bestBefore = entry.line <= clickLine;
                continue;
            }
            if (first == null) first = entry;
            boolean before = entry.line <= clickLine;
            int distance = Math.abs(entry.line - clickLine);
            if (before && !bestBefore) {
                best = entry;
                bestDistance = distance;
                bestBefore = true;
            } else if (before == bestBefore && distance < bestDistance) {
                best = entry;
                bestDistance = distance;
                bestBefore = before;
            }
        }
        if (best != null) return best;
        return first;
    }

    private List<File> resolveImports(String source, int languageId, File baseDir,
                                      File rootDir, File importingFile, Set<String> visited) {
        List<File> result = new ArrayList<>();
        if (source == null || baseDir == null) return result;
        List<String> imports = SourceOutline.parseImports(source, languageId);
        if (imports.isEmpty()) return result;
        List<String> extensions = extensionsFor(languageId);
        for (String rawImport : imports) {
            if (rawImport == null) continue;
            String value = rawImport.trim();
            if (value.isEmpty()) continue;
            List<String> candidates = new ArrayList<>();
            if (languageId == TreeSitterBridge.LANGUAGE_C
                    || languageId == TreeSitterBridge.LANGUAGE_CPP) {
                candidates.add(value);
            } else if (languageId == TreeSitterBridge.LANGUAGE_JAVASCRIPT
                    || languageId == TreeSitterBridge.LANGUAGE_TYPESCRIPT
                    || languageId == TreeSitterBridge.LANGUAGE_TSX) {
                String clean = stripQuery(value);
                if (clean.startsWith(".") || clean.startsWith("/")) {
                    candidates.add(clean);
                    addWithExtensions(candidates, clean, extensions);
                    for (String ext : extensions) {
                        candidates.add(clean + "/index" + ext);
                    }
                }
            } else if (languageId == TreeSitterBridge.LANGUAGE_PYTHON) {
                int dots = 0;
                while (dots < value.length() && value.charAt(dots) == '.') dots++;
                File pyBase = baseDir;
                for (int i = 0; i < Math.max(0, dots - 1); i++) {
                    pyBase = pyBase == null ? null : pyBase.getParentFile();
                }
                if (pyBase != null) {
                    String rest = value.substring(dots).replace('.', '/');
                    List<String> pyCandidates = new ArrayList<>();
                    if (!rest.isEmpty()) {
                        pyCandidates.add(rest + ".py");
                        pyCandidates.add(rest + "/__init__.py");
                    }
                    for (String candidate : pyCandidates) {
                        File file = resolveFile(pyBase, candidate);
                        if (file == null || !file.isFile()) continue;
                        if (host.isAllowedLocalFile(file)) {
                            File canonical = canonicalFile(file);
                            if (canonical != null && !canonical.equals(importingFile)) {
                                result.add(canonical);
                            }
                            break;
                        }
                    }
                }
                continue;
            } else if (languageId == TreeSitterBridge.LANGUAGE_PHP) {
                String clean = value;
                if (clean.startsWith("/")) {
                    candidates.add(clean.substring(1));
                }
                candidates.add(clean);
                if (!hasExtension(clean)) candidates.add(clean + ".php");
            } else if (languageId == TreeSitterBridge.LANGUAGE_RUBY) {
                candidates.add(value);
                if (!hasExtension(value)) candidates.add(value + ".rb");
            } else if (languageId == TreeSitterBridge.LANGUAGE_RUST) {
                candidates.add(value + ".rs");
                candidates.add(value + "/mod.rs");
            } else {
                candidates.add(value);
                addWithExtensions(candidates, value, extensions);
            }
            for (String candidate : candidates) {
                if (candidate == null || candidate.isEmpty()) continue;
                File file = resolveFile(baseDir, candidate);
                if (file == null || !file.isFile()) continue;
                if (host.isAllowedLocalFile(file)) {
                    File canonical = canonicalFile(file);
                    if (canonical != null && !canonical.equals(importingFile)) {
                        result.add(canonical);
                    }
                    break;
                }
            }
        }
        return result;
    }

    private void addWithExtensions(List<String> candidates, String base, List<String> extensions) {
        for (String ext : extensions) {
            candidates.add(base + ext);
        }
    }

    private static String stripQuery(String value) {
        int query = value.indexOf('?');
        if (query >= 0) value = value.substring(0, query);
        int hash = value.indexOf('#');
        if (hash >= 0) value = value.substring(0, hash);
        return value;
    }

    private static boolean hasExtension(String value) {
        int slash = Math.max(value.lastIndexOf('/'), value.lastIndexOf('\\'));
        int dot = value.lastIndexOf('.');
        return dot > slash;
    }

    private File resolveFile(File baseDir, String relativePath) {
        File file = ViewerActivity.resolveRelativeLinkFile(baseDir, relativePath);
        if (file != null) return file;
        return null;
    }

    private File canonicalFile(File file) {
        if (file == null) return null;
        try {
            return file.getCanonicalFile();
        } catch (Exception ignored) {
            return file.getAbsoluteFile();
        }
    }

    private String canonicalKey(File file) {
        File canonical = canonicalFile(file);
        return canonical == null ? null : canonical.getPath();
    }

    private int languageForFile(File file, int fallback) {
        SyntaxHighlighter.Language language = SyntaxHighlighter.detect(file.getName());
        int id = TreeSitterBridge.languageId(language);
        if (id == TreeSitterBridge.LANGUAGE_C && fallback == TreeSitterBridge.LANGUAGE_CPP) {
            return TreeSitterBridge.LANGUAGE_CPP;
        }
        return id >= 0 ? id : fallback;
    }

    private List<File> siblingFiles(File baseDir, File currentFile, int languageId) {
        List<File> result = new ArrayList<>();
        if (baseDir == null || !baseDir.isDirectory()) return result;
        File[] files = baseDir.listFiles();
        if (files == null) return result;
        List<String> extensions = extensionsFor(languageId);
        File currentCanonical = canonicalFile(currentFile);
        for (File file : files) {
            if (file == null || !file.isFile()) continue;
            String name = file.getName();
            int dot = name.lastIndexOf('.');
            if (dot <= 0) continue;
            String ext = name.substring(dot + 1).toLowerCase(Locale.US);
            if (!extensions.contains("." + ext)) continue;
            File canonical = canonicalFile(file);
            if (canonical == null || canonical.equals(currentCanonical)) continue;
            result.add(canonical);
            if (result.size() >= MAX_NEIGHBOR_FILES) break;
        }
        return result;
    }

    private static List<String> extensionsFor(int languageId) {
        switch (languageId) {
            case TreeSitterBridge.LANGUAGE_C:
                return java.util.Arrays.asList(".c", ".h");
            case TreeSitterBridge.LANGUAGE_CPP:
                return java.util.Arrays.asList(".cpp", ".cc", ".cxx", ".hpp", ".hh", ".hxx", ".h", ".c");
            case TreeSitterBridge.LANGUAGE_JAVA:
                return Collections.singletonList(".java");
            case TreeSitterBridge.LANGUAGE_KOTLIN:
                return java.util.Arrays.asList(".kt", ".kts");
            case TreeSitterBridge.LANGUAGE_PYTHON:
                return Collections.singletonList(".py");
            case TreeSitterBridge.LANGUAGE_JAVASCRIPT:
                return java.util.Arrays.asList(".js", ".mjs", ".cjs", ".jsx");
            case TreeSitterBridge.LANGUAGE_TYPESCRIPT:
            case TreeSitterBridge.LANGUAGE_TSX:
                return java.util.Arrays.asList(".ts", ".tsx", ".mts", ".cts", ".js", ".jsx");
            case TreeSitterBridge.LANGUAGE_CSHARP:
                return Collections.singletonList(".cs");
            case TreeSitterBridge.LANGUAGE_GO:
                return Collections.singletonList(".go");
            case TreeSitterBridge.LANGUAGE_RUST:
                return Collections.singletonList(".rs");
            case TreeSitterBridge.LANGUAGE_SWIFT:
                return Collections.singletonList(".swift");
            case TreeSitterBridge.LANGUAGE_PHP:
                return Collections.singletonList(".php");
            case TreeSitterBridge.LANGUAGE_RUBY:
                return Collections.singletonList(".rb");
            case TreeSitterBridge.LANGUAGE_BASH:
                return java.util.Arrays.asList(".sh", ".bash");
            case TreeSitterBridge.LANGUAGE_LUA:
                return Collections.singletonList(".lua");
            default:
                return Collections.emptyList();
        }
    }

    private Analysis loadAnalysis(File file, int languageId) {
        if (file == null || languageId < 0) return null;
        String key = canonicalKey(file);
        if (key == null) return null;
        long modified = file.lastModified();
        long size = file.length();
        Analysis cached = CACHE.get(key);
        if (cached != null && cached.modified == modified && cached.size == size) {
            return cached;
        }
        String source = readFile(file);
        if (source == null) return null;
        List<SourceOutline.Entry> entries = SourceOutline.parse(source, languageId);
        List<String> imports = SourceOutline.parseImports(source, languageId);
        Analysis fresh = new Analysis(modified, size, source, entries, imports);
        CACHE.put(key, fresh);
        return fresh;
    }

    private String readFile(File file) {
        if (file == null || !file.isFile() || file.length() > MAX_IMPORT_FILE_BYTES) return null;
        try (FileInputStream in = new FileInputStream(file)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } catch (Exception ignored) {
            return null;
        }
    }
}
