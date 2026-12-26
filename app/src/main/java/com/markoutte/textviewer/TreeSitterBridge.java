package com.markoutte.textviewer;

/** JNI bridge to the bundled tree-sitter runtime and grammars. */
final class TreeSitterBridge {
    static final int LANGUAGE_C = 0;
    static final int LANGUAGE_CPP = 1;
    static final int LANGUAGE_JAVA = 2;
    static final int LANGUAGE_KOTLIN = 3;
    static final int LANGUAGE_PYTHON = 4;
    static final int LANGUAGE_JAVASCRIPT = 5;
    static final int LANGUAGE_TYPESCRIPT = 6;
    static final int LANGUAGE_TSX = 7;
    static final int LANGUAGE_CSHARP = 8;
    static final int LANGUAGE_GO = 9;
    static final int LANGUAGE_RUST = 10;
    static final int LANGUAGE_SWIFT = 11;
    static final int LANGUAGE_PHP = 12;
    static final int LANGUAGE_RUBY = 13;
    static final int LANGUAGE_BASH = 14;
    static final int LANGUAGE_LUA = 15;

    private static boolean loadAttempted;
    private static boolean loaded;

    private TreeSitterBridge() {
    }

    private static synchronized boolean ensureLoaded() {
        if (loadAttempted) return loaded;
        loadAttempted = true;
        try {
            System.loadLibrary("c++_shared");
            System.loadLibrary("treesitter");
            loaded = true;
        } catch (Throwable ignored) {
            // Outline support degrades gracefully if the native library is absent.
        }
        return loaded;
    }

    static String outline(String source, int languageId) {
        if (source == null || languageId < 0 || !ensureLoaded()) return "[]";
        try {
            return nativeOutline(source, languageId);
        } catch (Throwable ignored) {
            return "[]";
        }
    }

    static String imports(String source, int languageId) {
        if (source == null || languageId < 0 || !ensureLoaded()) return "[]";
        try {
            return nativeImports(source, languageId);
        } catch (Throwable ignored) {
            return "[]";
        }
    }

    private static native String nativeOutline(String source, int languageId);

    private static native String nativeImports(String source, int languageId);

    static int languageId(SyntaxHighlighter.Language language) {
        if (language == null) return -1;
        switch (language) {
            case C:
                return LANGUAGE_C;
            case CPP:
                return LANGUAGE_CPP;
            case JAVA:
                return LANGUAGE_JAVA;
            case KOTLIN:
                return LANGUAGE_KOTLIN;
            case PYTHON:
                return LANGUAGE_PYTHON;
            case JAVASCRIPT:
                return LANGUAGE_JAVASCRIPT;
            case TYPESCRIPT:
                return LANGUAGE_TYPESCRIPT;
            case CSHARP:
                return LANGUAGE_CSHARP;
            case GO:
                return LANGUAGE_GO;
            case RUST:
                return LANGUAGE_RUST;
            case SWIFT:
                return LANGUAGE_SWIFT;
            case PHP:
                return LANGUAGE_PHP;
            case RUBY:
                return LANGUAGE_RUBY;
            case SHELL:
                return LANGUAGE_BASH;
            case LUA:
                return LANGUAGE_LUA;
            default:
                return -1;
        }
    }

    static boolean supports(SyntaxHighlighter.Language language) {
        return languageId(language) >= 0;
    }
}
