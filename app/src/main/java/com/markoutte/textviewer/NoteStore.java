package com.markoutte.textviewer;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.List;

/** Stores in-app notes as Markdown files with the .note extension. */
final class NoteStore {

    static final String EXTENSION = ".note";
    static final String SVG_EXTENSION = ".svg";

    private NoteStore() {
    }

    static File root(Context context) {
        File dir = new File(context.getFilesDir(), "notes");
        if (!dir.isDirectory()) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        }
        return dir;
    }

    static void cleanupSampleNotes(Context context) {
        SharedPreferences prefs = context.getSharedPreferences("notes", Context.MODE_PRIVATE);
        if (!prefs.getBoolean("sample_notes_seeded_v1", false)) return;
        File sampleDir = new File(root(context), "Тестовые заметки");
        if (sampleDir.exists()) delete(sampleDir);
        prefs.edit().remove("sample_notes_seeded_v1").apply();
    }

    static boolean isNoteFile(File file) {
        return file != null && file.isFile()
                && file.getName().toLowerCase(java.util.Locale.US).endsWith(EXTENSION);
    }

    static boolean isCanvasFile(File file) {
        return file != null && file.isFile()
                && file.getName().toLowerCase(java.util.Locale.US).endsWith(SVG_EXTENSION);
    }

    static boolean isNoteLikeFile(File file) {
        return isNoteFile(file) || isCanvasFile(file);
    }

    static String displayName(File file) {
        if (file == null) return "";
        String name = file.getName();
        String lower = name.toLowerCase(java.util.Locale.US);
        boolean known = lower.endsWith(EXTENSION) || lower.endsWith(SVG_EXTENSION);
        if (known) {
            if (lower.endsWith(EXTENSION)) {
                name = name.substring(0, name.length() - EXTENSION.length());
            } else {
                name = name.substring(0, name.length() - SVG_EXTENSION.length());
            }
            String stripped = name.replaceFirst(
                    "(?: \\(\\d{4}-\\d{2}-\\d{2} \\d{2}-\\d{2}-\\d{2}\\)"
                            + "(?: \\(\\d+\\))?"
                            + "| \\d{4}-\\d{2}-\\d{2} \\d{2}-\\d{2}-\\d{2}"
                            + "(?: \\(\\d+\\))?)$", "");
            if (!stripped.isEmpty()) name = stripped;
        }
        return name;
    }

    private static String noteTimestamp() {
        return new SimpleDateFormat("yyyy-MM-dd HH-mm-ss", java.util.Locale.US)
                .format(new Date());
    }

    private static String timestampedName(String name) {
        return name + " (" + noteTimestamp() + ")";
    }

    static List<File> children(File dir) {
        List<File> result = new ArrayList<>();
        if (dir == null || !dir.isDirectory()) return result;
        File[] files = dir.listFiles();
        if (files == null) return result;
        for (File file : files) {
            if (file.getName().startsWith(".")) continue;
            if (file.isDirectory() || isNoteLikeFile(file)) result.add(file);
        }
        Collections.sort(result, new Comparator<File>() {
            @Override
            public int compare(File left, File right) {
                if (left.isDirectory() != right.isDirectory()) {
                    return left.isDirectory() ? -1 : 1;
                }
                long leftTime = left.lastModified();
                long rightTime = right.lastModified();
                if (leftTime != rightTime) {
                    return Long.compare(rightTime, leftTime);
                }
                return left.getName().compareToIgnoreCase(right.getName());
            }
        });
        return result;
    }

    static File createFolder(Context context, File parent, String rawName) {
        File root = root(context);
        File base = parent == null ? root : parent;
        if (!isInside(root, base) || !base.isDirectory()) base = root;
        String name = sanitizeName(rawName, "Folder");
        File target = uniqueFile(base, name, null);
        if (target.mkdirs()) return target;
        return null;
    }

    static File createNote(Context context, File parent, String rawName) {
        File root = root(context);
        File base = parent == null ? root : parent;
        if (!isInside(root, base) || !base.isDirectory()) base = root;
        String name = sanitizeName(rawName, "Note");
        if (name.toLowerCase(java.util.Locale.US).endsWith(EXTENSION)) {
            name = name.substring(0, name.length() - EXTENSION.length()).trim();
            if (name.isEmpty()) name = "Note";
        }
        File target = uniqueFile(base, timestampedName(name), EXTENSION);
        try (FileOutputStream out = new FileOutputStream(target)) {
            out.write(new byte[0]);
            return target;
        } catch (IOException ignored) {
            return null;
        }
    }

    static boolean rename(File file, String rawName) {
        return renameTo(file, rawName) != null;
    }

    static File renameTo(File file, String rawName) {
        if (file == null || !file.exists()) return null;
        File parent = file.getParentFile();
        if (parent == null) return null;
        String name = sanitizeName(rawName, file.isDirectory() ? "Folder" : "Note");
        String suffix = null;
        if (file.isDirectory()) {
            if (new File(parent, name).equals(file)) return file;
            if (new File(parent, name).exists()) suffix = null;
        } else {
            String ext = isCanvasFile(file) ? SVG_EXTENSION : EXTENSION;
            String lower = name.toLowerCase(java.util.Locale.US);
            if (lower.endsWith(EXTENSION)) {
                name = name.substring(0, name.length() - EXTENSION.length()).trim();
            } else if (lower.endsWith(SVG_EXTENSION)) {
                name = name.substring(0, name.length() - SVG_EXTENSION.length()).trim();
            }
            if (name.isEmpty()) name = "Note";
            suffix = ext;
            name = timestampedName(name);
        }
        File target = uniqueFile(parent, name, suffix);
        if (target.equals(file)) return file;
        return file.renameTo(target) ? target : null;
    }

    static File createUntitledNote(Context context, File parent) {
        File root = root(context);
        File base = parent == null ? root : parent;
        if (!isInside(root, base) || !base.isDirectory()) base = root;
        String stamp = "(" + noteTimestamp() + ")";
        String name = context.getString(R.string.notes_untitled, stamp);
        File target = uniqueFile(base, name, EXTENSION);
        try (FileOutputStream out = new FileOutputStream(target)) {
            out.write(new byte[0]);
            return target;
        } catch (IOException ignored) {
            return null;
        }
    }

    static File createUntitledCanvas(Context context, File parent) {
        File root = root(context);
        File base = parent == null ? root : parent;
        if (!isInside(root, base) || !base.isDirectory()) base = root;
        String stamp = "(" + noteTimestamp() + ")";
        String name = context.getString(R.string.canvas_default_name) + " " + stamp;
        File target = uniqueFile(base, name, SVG_EXTENSION);
        String svg = "<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"512\" height=\"512\""
                + " viewBox=\"0 0 512 512\" data-canvas-background=\"DOTS\"></svg>\n";
        try (FileOutputStream out = new FileOutputStream(target)) {
            out.write(svg.getBytes(StandardCharsets.UTF_8));
            return target;
        } catch (IOException ignored) {
            return null;
        }
    }

    static void delete(File file) {
        if (file == null || !file.exists()) return;
        deleteRecursive(file);
    }

    private static void deleteRecursive(File file) {
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) deleteRecursive(child);
            }
        }
        //noinspection ResultOfMethodCallIgnored
        file.delete();
    }

    static String read(File file) {
        if (file == null || !file.isFile()) return "";
        try (FileInputStream in = new FileInputStream(file)) {
            byte[] data = new byte[(int) Math.min(file.length(), 4L * 1024L * 1024L)];
            int read = 0;
            while (read < data.length) {
                int count = in.read(data, read, data.length - read);
                if (count < 0) break;
                read += count;
            }
            return new String(data, 0, read, StandardCharsets.UTF_8);
        } catch (Exception ignored) {
            return "";
        }
    }

    static boolean write(File file, String text) {
        if (file == null || !file.isFile()) return false;
        try (FileOutputStream out = new FileOutputStream(file, false)) {
            out.write((text == null ? "" : text).getBytes(StandardCharsets.UTF_8));
            out.flush();
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }

    static boolean isInside(File root, File candidate) {
        if (root == null || candidate == null) return false;
        try {
            String rootPath = root.getCanonicalPath();
            String path = candidate.getCanonicalPath();
            return path.equals(rootPath) || path.startsWith(rootPath + File.separator);
        } catch (Exception ignored) {
            return false;
        }
    }

    static String sanitizeName(String raw, String fallback) {
        String name = raw == null ? "" : raw.trim();
        name = name.replace('/', ' ').replace('\\', ' ').replace('\0', ' ');
        while (name.contains("..")) name = name.replace("..", ".");
        name = name.trim();
        if (name.isEmpty() || ".".equals(name)) name = fallback;
        if (name.length() > 80) name = name.substring(0, 80).trim();
        return name;
    }

    private static File uniqueFile(File parent, String baseName, String extension) {
        String suffix = extension == null ? "" : extension;
        File candidate = new File(parent, baseName + suffix);
        int index = 2;
        while (candidate.exists()) {
            candidate = new File(parent, baseName + " (" + index + ")" + suffix);
            index++;
        }
        return candidate;
    }
}
