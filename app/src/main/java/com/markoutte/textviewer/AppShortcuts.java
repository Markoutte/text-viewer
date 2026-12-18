package com.markoutte.textviewer;

import android.annotation.TargetApi;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.graphics.drawable.Icon;
import android.net.Uri;
import android.os.Build;

import java.io.File;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Publishes recent files as launcher app shortcuts. */
final class AppShortcuts {

    private static final int MAX_RECENT = 3;

    private AppShortcuts() {
    }

    static void updateRecentFiles(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N_MR1) return;
        updateRecentFilesApi25(context.getApplicationContext());
    }

    @TargetApi(Build.VERSION_CODES.N_MR1)
    private static void updateRecentFilesApi25(Context context) {
        ShortcutManager manager;
        try {
            manager = context.getSystemService(ShortcutManager.class);
        } catch (Exception ignored) {
            return;
        }
        if (manager == null) return;
        int maxShortcuts = manager.getMaxShortcutCountPerActivity();
        int limit = Math.min(MAX_RECENT, Math.max(0, maxShortcuts - 1));
        List<ShortcutInfo> shortcuts = new ArrayList<>();
        List<RecentFiles.Entry> entries = RecentFiles.load(context);
        for (int i = 0; i < entries.size() && shortcuts.size() < limit; i++) {
            RecentFiles.Entry entry = entries.get(i);
            Intent intent = buildIntent(context, entry);
            if (intent == null) continue;
            String label = entry.name == null ? "" : entry.name.trim();
            if (label.isEmpty()) label = context.getString(R.string.default_file_name);
            label = label.replace('\n', ' ').replace('\r', ' ');
            ShortcutInfo shortcut = new ShortcutInfo.Builder(
                    context, "recent_file_" + shortcuts.size())
                    .setShortLabel(label)
                    .setLongLabel(label)
                    .setIcon(Icon.createWithResource(
                            context, shortcutIconFor(entry)))
                    .setIntent(intent)
                    .build();
            shortcuts.add(shortcut);
        }
        try {
            if (shortcuts.isEmpty()) {
                manager.removeAllDynamicShortcuts();
            } else {
                manager.setDynamicShortcuts(shortcuts);
            }
        } catch (Exception ignored) {
            // Shortcut publishing is best-effort and may be restricted by the launcher.
        }
    }

    private static int shortcutIconFor(RecentFiles.Entry entry) {
        String name = entry.name == null ? "" : entry.name.toLowerCase(Locale.US);
        String mime = entry.mime == null ? "" : entry.mime.toLowerCase(Locale.US);
        int dot = name.lastIndexOf('.');
        String ext = dot >= 0 ? name.substring(dot + 1) : "";
        if (ext.equals("md") || ext.equals("markdown") || ext.equals("mdown")
                || ext.equals("mkd") || ext.equals("note") || mime.contains("markdown")) {
            return R.drawable.ic_shortcut_md;
        }
        if (ext.equals("pdf") || mime.equals("application/pdf")) {
            return R.drawable.ic_shortcut_pdf;
        }
        if (ext.equals("epub") || ext.equals("fb2") || ext.equals("mobi")
                || ext.equals("azw3") || mime.contains("epub") || mime.contains("fb2")) {
            return R.drawable.ic_shortcut_book;
        }
        if (ext.equals("doc") || ext.equals("docx") || ext.equals("odt")
                || ext.equals("rtf") || mime.contains("wordprocessingml")
                || mime.equals("application/msword") || mime.equals("application/rtf")) {
            return R.drawable.ic_shortcut_doc;
        }
        if (ext.equals("html") || ext.equals("htm") || ext.equals("xhtml")
                || mime.equals("text/html") || mime.equals("application/xhtml+xml")) {
            return R.drawable.ic_shortcut_web;
        }
        if (isImageExt(ext) || mime.startsWith("image/")) {
            return R.drawable.ic_shortcut_image;
        }
        if (ext.equals("csv") || ext.equals("tsv") || ext.equals("tab")
                || ext.equals("xls") || ext.equals("xlsx") || ext.equals("ods")
                || mime.contains("csv") || mime.contains("spreadsheet")) {
            return R.drawable.ic_shortcut_table;
        }
        if (ext.equals("todo") || ext.equals("todotxt")) {
            return R.drawable.ic_shortcut_todo;
        }
        if (ext.equals("txt") || ext.equals("text") || ext.equals("log")
                || mime.equals("text/plain")) {
            return R.drawable.ic_shortcut_txt;
        }
        if (isCodeExt(ext) || isCodeMime(mime)) {
            return R.drawable.ic_shortcut_code;
        }
        return R.drawable.ic_shortcut_file;
    }

    private static boolean isImageExt(String ext) {
        return ext.equals("png") || ext.equals("jpg") || ext.equals("jpeg")
                || ext.equals("gif") || ext.equals("webp") || ext.equals("bmp")
                || ext.equals("ico") || ext.equals("svg");
    }

    private static boolean isCodeExt(String ext) {
        String[] values = {"java", "kt", "kts", "groovy", "gradle", "scala",
                "py", "pyw", "pyi", "rb", "php", "lua", "pl", "pm", "js", "mjs",
                "cjs", "jsx", "ts", "mts", "cts", "tsx", "vue", "svelte", "dart",
                "c", "h", "cpp", "cc", "cxx", "hpp", "hh", "hxx", "m", "mm",
                "cs", "fs", "fsx", "vb", "go", "rs", "swift", "sh", "bash", "zsh",
                "ksh", "fish", "ps1", "bat", "cmd", "sql", "toml", "json",
                "jsonc", "json5", "ndjson", "xml", "yaml", "yml", "ini", "cfg",
                "conf", "properties", "tex", "latex", "graphql", "dot", "gv"};
        for (String value : values) {
            if (ext.equals(value)) return true;
        }
        return false;
    }

    private static boolean isCodeMime(String mime) {
        return mime.contains("json") || mime.contains("xml")
                || mime.contains("javascript") || mime.contains("x-sh")
                || mime.contains("shellscript") || mime.contains("yaml")
                || mime.contains("graphviz") || mime.contains("x-java")
                || mime.contains("x-php") || mime.contains("x-python")
                || mime.contains("x-ruby") || mime.contains("x-perl")
                || mime.contains("x-lua") || mime.contains("sql")
                || mime.contains("toml") || mime.contains("graphql")
                || mime.contains("properties") || mime.contains("x-tex")
                || mime.contains("x-latex") || mime.contains("x-groovy")
                || mime.contains("x-c++") || mime.contains("x-csharp")
                || mime.contains("x-rust") || mime.contains("x-httpd-php");
    }

    private static Intent buildIntent(Context context, RecentFiles.Entry entry) {
        Intent intent = new Intent(context, ViewerActivity.class);
        intent.setAction(Intent.ACTION_VIEW);
        if (entry.uri != null) {
            Uri uri = Uri.parse(entry.uri);
            if (canOpenUri(context, uri)) {
                String mime = entry.mime != null && !entry.mime.isEmpty()
                        ? entry.mime : Util.guessMimeType(context, uri, entry.name);
                intent.setDataAndType(uri, mime);
                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                        | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                return intent;
            }
        }
        if (entry.cachePath != null && new File(entry.cachePath).isFile()) {
            intent.putExtra(ViewerActivity.EXTRA_LOCAL_PATH, entry.cachePath);
            return intent;
        }
        if (entry.localPath != null && new File(entry.localPath).isFile()) {
            intent.putExtra(ViewerActivity.EXTRA_LOCAL_PATH, entry.localPath);
            return intent;
        }
        return null;
    }

    private static boolean canOpenUri(Context context, Uri uri) {
        try (InputStream input = context.getContentResolver().openInputStream(uri)) {
            return input != null;
        } catch (Exception ignored) {
            return false;
        }
    }
}
