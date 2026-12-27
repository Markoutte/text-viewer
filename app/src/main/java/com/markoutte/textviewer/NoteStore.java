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

    static final String EXTENSION = ".md";
    static final String LEGACY_EXTENSION = ".note";
    static final String SVG_EXTENSION = ".svg";
    static final String AUDIO_EXTENSION = ".m4a";
    static final String IMAGE_EXTENSION = ".jpg";
    static final String TRANSLATION_EXTENSION = ".xliff";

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
        if (file == null || !file.isFile()) return false;
        String lower = file.getName().toLowerCase(java.util.Locale.US);
        return lower.endsWith(EXTENSION) || lower.endsWith(LEGACY_EXTENSION);
    }

    static void migrateLegacyNoteFiles(Context context) {
        migrateLegacyNotes(root(context));
    }

    private static void migrateLegacyNotes(File dir) {
        if (dir == null || !dir.isDirectory()) return;
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File file : files) {
            if (file.isDirectory()) {
                migrateLegacyNotes(file);
                continue;
            }
            String lower = file.getName().toLowerCase(java.util.Locale.US);
            if (!lower.endsWith(LEGACY_EXTENSION)) continue;
            String baseName = file.getName().substring(0,
                    file.getName().length() - LEGACY_EXTENSION.length());
            File target = new File(dir, baseName + EXTENSION);
            if (target.exists()) target = uniqueFile(dir, baseName, EXTENSION);
            if (file.renameTo(target)) {
                // Migrated to the standard Markdown extension.
            }
        }
    }

    static boolean isCanvasFile(File file) {
        return file != null && file.isFile()
                && file.getName().toLowerCase(java.util.Locale.US).endsWith(SVG_EXTENSION);
    }

    static boolean isAudioFile(File file) {
        return file != null && file.isFile()
                && file.getName().toLowerCase(java.util.Locale.US).endsWith(AUDIO_EXTENSION);
    }

    static boolean isImageFile(File file) {
        return file != null && file.isFile()
                && file.getName().toLowerCase(java.util.Locale.US).endsWith(IMAGE_EXTENSION);
    }

    static boolean isTranslationFile(File file) {
        if (file == null || !file.isFile()) return false;
        String lower = file.getName().toLowerCase(java.util.Locale.US);
        return lower.endsWith(TRANSLATION_EXTENSION) || lower.endsWith(".xlf");
    }

    static boolean isReminderFile(File file) {
        return Reminder.isReminderFile(file);
    }

    static boolean isNoteLikeFile(File file) {
        return isNoteFile(file) || isCanvasFile(file) || isAudioFile(file)
                || isImageFile(file) || isTranslationFile(file) || isReminderFile(file);
    }

    static String displayName(File file) {
        if (file == null) return "";
        if (isReminderFile(file)) {
            Reminder reminder = Reminder.parse(file);
            if (reminder != null) return reminder.text;
        }
        String name = file.getName();
        String lower = name.toLowerCase(java.util.Locale.US);
        boolean legacyNote = lower.endsWith(LEGACY_EXTENSION);
        boolean note = lower.endsWith(EXTENSION) || legacyNote;
        boolean canvas = lower.endsWith(SVG_EXTENSION);
        boolean audio = lower.endsWith(AUDIO_EXTENSION);
        boolean image = lower.endsWith(IMAGE_EXTENSION);
        boolean translation = lower.endsWith(TRANSLATION_EXTENSION)
                || lower.endsWith(".xlf");
        if (note || canvas || audio || image || translation) {
            if (lower.endsWith(EXTENSION)) {
                name = name.substring(0, name.length() - EXTENSION.length());
            } else if (legacyNote) {
                name = name.substring(0, name.length() - LEGACY_EXTENSION.length());
            } else if (canvas) {
                name = name.substring(0, name.length() - SVG_EXTENSION.length());
            } else if (audio) {
                name = name.substring(0, name.length() - AUDIO_EXTENSION.length());
            } else if (translation) {
                int dot = name.lastIndexOf('.');
                if (dot > 0) name = name.substring(0, dot);
            } else {
                name = name.substring(0, name.length() - IMAGE_EXTENSION.length());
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
                boolean leftReminder = !left.isDirectory() && isReminderFile(left);
                boolean rightReminder = !right.isDirectory() && isReminderFile(right);
                if (leftReminder != rightReminder) return leftReminder ? -1 : 1;
                if (leftReminder) {
                    Reminder leftData = Reminder.parse(left);
                    Reminder rightData = Reminder.parse(right);
                    long leftAt = leftData == null ? Long.MAX_VALUE
                            : Reminder.alarmMillis(leftData);
                    long rightAt = rightData == null ? Long.MAX_VALUE
                            : Reminder.alarmMillis(rightData);
                    if (leftAt != rightAt) return Long.compare(leftAt, rightAt);
                }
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
        String lowerName = name.toLowerCase(java.util.Locale.US);
        if (lowerName.endsWith(EXTENSION)) {
            name = name.substring(0, name.length() - EXTENSION.length()).trim();
        } else if (lowerName.endsWith(LEGACY_EXTENSION)) {
            name = name.substring(0, name.length() - LEGACY_EXTENSION.length()).trim();
        }
        if (name.isEmpty()) name = "Note";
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
        if (!file.isDirectory() && isReminderFile(file)) {
            Reminder reminder = Reminder.parse(file);
            if (reminder != null) {
                String raw = rawName == null ? "" : rawName.trim();
                if (raw.toLowerCase(java.util.Locale.US).endsWith(Reminder.EXTENSION)) {
                    raw = raw.substring(0, raw.length() - Reminder.EXTENSION.length()).trim();
                }
                String newText = sanitizeName(raw, reminder.text);
                String base = Reminder.fileBase(newText, reminder.date, reminder.time);
                File target = uniqueFile(parent, base, Reminder.EXTENSION);
                if (target.equals(file)) {
                    write(file, Reminder.content(newText, reminder.date, reminder.time));
                    return file;
                }
                if (!file.renameTo(target)) return null;
                write(target, Reminder.content(newText, reminder.date, reminder.time));
                return target;
            }
        }
        String name = sanitizeName(rawName, file.isDirectory() ? "Folder" : "Note");
        String suffix = null;
        if (file.isDirectory()) {
            if (new File(parent, name).equals(file)) return file;
            if (new File(parent, name).exists()) suffix = null;
        } else {
            String ext = isTranslationFile(file) ? TRANSLATION_EXTENSION
                    : (isCanvasFile(file) ? SVG_EXTENSION
                    : (isAudioFile(file) ? AUDIO_EXTENSION
                    : (isImageFile(file) ? IMAGE_EXTENSION : EXTENSION)));
            String lower = name.toLowerCase(java.util.Locale.US);
            if (lower.endsWith(EXTENSION)) {
                name = name.substring(0, name.length() - EXTENSION.length()).trim();
            } else if (lower.endsWith(LEGACY_EXTENSION)) {
                name = name.substring(0, name.length() - LEGACY_EXTENSION.length()).trim();
            } else if (lower.endsWith(SVG_EXTENSION)) {
                name = name.substring(0, name.length() - SVG_EXTENSION.length()).trim();
            } else if (lower.endsWith(AUDIO_EXTENSION)) {
                name = name.substring(0, name.length() - AUDIO_EXTENSION.length()).trim();
            } else if (lower.endsWith(IMAGE_EXTENSION)) {
                name = name.substring(0, name.length() - IMAGE_EXTENSION.length()).trim();
            } else if (lower.endsWith(TRANSLATION_EXTENSION)) {
                name = name.substring(0, name.length() - TRANSLATION_EXTENSION.length()).trim();
            } else if (lower.endsWith(".xlf")) {
                name = name.substring(0, name.length() - ".xlf".length()).trim();
            }
            if (name.isEmpty()) name = "Note";
            suffix = ext;
            name = timestampedName(name);
        }
        File target = uniqueFile(parent, name, suffix);
        if (target.equals(file)) return file;
        if (!file.renameTo(target)) return null;
        AudioWaveform.renameSidecar(file, target);
        return target;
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
        String name = context.getString(R.string.notes_untitled, stamp);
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

    static File createUntitledAudio(Context context, File parent) {
        File root = root(context);
        File base = parent == null ? root : parent;
        if (!isInside(root, base) || !base.isDirectory()) base = root;
        String stamp = "(" + noteTimestamp() + ")";
        String name = context.getString(R.string.notes_untitled, stamp);
        return uniqueFile(base, name, AUDIO_EXTENSION);
    }

    static File createUntitledTranslation(Context context, File parent,
                                          String sourceLanguage, String targetLanguage) {
        File root = root(context);
        File base = parent == null ? root : parent;
        if (!isInside(root, base) || !base.isDirectory()) base = root;
        String stamp = "(" + noteTimestamp() + ")";
        String name = context.getString(R.string.notes_untitled, stamp);
        File target = uniqueFile(base, name, TRANSLATION_EXTENSION);
        String xml = TranslationNote.serialize(sourceLanguage, targetLanguage, "", "");
        try (FileOutputStream out = new FileOutputStream(target)) {
            out.write(xml.getBytes(StandardCharsets.UTF_8));
            out.flush();
            return target;
        } catch (IOException ignored) {
            if (target.exists()) {
                //noinspection ResultOfMethodCallIgnored
                target.delete();
            }
            return null;
        }
    }

    static File createUntitledPhoto(Context context, File parent) {
        File root = root(context);
        File base = parent == null ? root : parent;
        if (!isInside(root, base) || !base.isDirectory()) base = root;
        String stamp = "(" + noteTimestamp() + ")";
        String name = context.getString(R.string.notes_untitled, stamp);
        return uniqueFile(base, name, IMAGE_EXTENSION);
    }

    static File createReminder(Context context, File parent, String text,
                               String date, String time) {
        File root = root(context);
        File base = parent == null ? root : parent;
        if (!isInside(root, base) || !base.isDirectory()) base = root;
        String fallback = context.getString(R.string.reminder_default_text);
        String cleanText = sanitizeName(text, fallback);
        String bodyText = text == null ? "" : text.trim();
        if (bodyText.isEmpty()) bodyText = fallback;
        String name = Reminder.fileBase(cleanText, date, time);
        File target = uniqueFile(base, name, Reminder.EXTENSION);
        try (FileOutputStream out = new FileOutputStream(target)) {
            out.write(Reminder.content(bodyText, date, time)
                    .getBytes(StandardCharsets.UTF_8));
            out.flush();
            return target;
        } catch (IOException ignored) {
            if (target.exists()) {
                //noinspection ResultOfMethodCallIgnored
                target.delete();
            }
            return null;
        }
    }

    static File trashDir(Context context) {
        File dir = new File(root(context), ".trash");
        if (!dir.isDirectory()) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        }
        return dir;
    }

    static boolean isInTrash(Context context, File file) {
        if (context == null || file == null) return false;
        File trash = new File(root(context), ".trash");
        return isInside(trash, file);
    }

    static File moveToTrash(Context context, File file) {
        if (context == null || file == null || !file.exists()) return null;
        File trash = trashDir(context);
        if (isInside(trash, file)) return file;
        boolean audio = file.isFile() && isAudioFile(file);
        String relative = relativeToRoot(root(context), file);
        String baseName = file.getName();
        String ext = null;
        if (!file.isDirectory()) {
            int dot = baseName.lastIndexOf('.');
            if (dot > 0) {
                ext = baseName.substring(dot);
                baseName = baseName.substring(0, dot);
            }
        }
        File target = uniqueFile(trash, baseName, ext);
        if (!file.renameTo(target)) return null;
        if (audio) AudioWaveform.deleteSidecar(file);
        //noinspection ResultOfMethodCallIgnored
        target.setLastModified(System.currentTimeMillis());
        writeTrashOrigin(target, relative);
        return target;
    }

    static File restoreFromTrash(Context context, File trashFile) {
        if (context == null || trashFile == null || !trashFile.exists()) return null;
        File trash = new File(root(context), ".trash");
        if (!isInside(trash, trashFile)) return null;
        File root = root(context);
        String relative = readTrashOrigin(trashFile);
        File destination = null;
        if (relative != null && !relative.trim().isEmpty()) {
            File candidate = new File(root, relative.trim());
            File parent = candidate.getParentFile();
            if (parent != null && isInside(root, parent) && parent.isDirectory()
                    && !isInside(trash, parent)) {
                destination = uniqueForName(parent, candidate.getName(),
                        trashFile.isDirectory());
            }
        }
        if (destination == null) {
            destination = uniqueForName(root, trashFile.getName(),
                    trashFile.isDirectory());
        }
        if (!trashFile.renameTo(destination)) return null;
        deleteTrashOrigin(trashFile);
        return destination;
    }

    static File moveToFolder(Context context, File source, File targetFolder) {
        if (context == null || source == null || targetFolder == null) return null;
        if (!source.exists() || !targetFolder.isDirectory()) return null;
        File root = root(context);
        if (!isInside(root, targetFolder) || isInTrash(context, targetFolder)
                || isInTrash(context, source)) {
            return null;
        }
        File sourceParent = source.getParentFile();
        if (sourceParent != null && samePath(sourceParent, targetFolder)) return source;
        if (source.isDirectory() && isInside(source, targetFolder)) return null;
        boolean audio = source.isFile() && isAudioFile(source);
        String baseName = source.getName();
        String ext = null;
        if (!source.isDirectory()) {
            int dot = baseName.lastIndexOf('.');
            if (dot > 0) {
                ext = baseName.substring(dot);
                baseName = baseName.substring(0, dot);
            }
        }
        File target = uniqueFile(targetFolder, baseName, ext);
        if (!source.renameTo(target)) return null;
        if (audio) AudioWaveform.renameSidecar(source, target);
        return target;
    }

    static List<File> listTrash(Context context) {
        cleanupTrash(context);
        List<File> result = new ArrayList<>();
        File trash = trashDir(context);
        File[] files = trash.listFiles();
        if (files == null) return result;
        for (File file : files) {
            if (file == null || file.getName().startsWith(".")) continue;
            if (file.isDirectory() || isNoteLikeFile(file)) result.add(file);
        }
        Collections.sort(result, new Comparator<File>() {
            @Override
            public int compare(File left, File right) {
                long leftTime = left.lastModified();
                long rightTime = right.lastModified();
                if (leftTime != rightTime) return Long.compare(rightTime, leftTime);
                return left.getName().compareToIgnoreCase(right.getName());
            }
        });
        return result;
    }

    static void cleanupTrash(Context context) {
        if (context == null) return;
        File trash = new File(root(context), ".trash");
        if (!trash.isDirectory()) return;
        File[] files = trash.listFiles();
        if (files == null) return;
        long cutoff = System.currentTimeMillis() - 30L * 24L * 60L * 60L * 1000L;
        for (File file : files) {
            if (file == null || file.getName().startsWith(".")) continue;
            if (file.lastModified() < cutoff) delete(file);
        }
    }

    private static File trashOriginFile(File trashItem) {
        if (trashItem == null) return null;
        File parent = trashItem.getParentFile();
        if (parent == null) return null;
        return new File(parent, "." + trashItem.getName() + ".origin");
    }

    private static void writeTrashOrigin(File trashItem, String relativePath) {
        File origin = trashOriginFile(trashItem);
        if (origin == null || relativePath == null) return;
        try (FileOutputStream out = new FileOutputStream(origin, false)) {
            out.write(relativePath.getBytes(StandardCharsets.UTF_8));
            out.flush();
        } catch (Exception ignored) {
            // Restoring falls back to the notes root without metadata.
        }
    }

    private static String readTrashOrigin(File trashItem) {
        File origin = trashOriginFile(trashItem);
        if (origin == null || !origin.isFile()) return null;
        try (FileInputStream in = new FileInputStream(origin)) {
            int size = (int) Math.min(origin.length(), 4096L);
            byte[] data = new byte[Math.max(0, size)];
            int read = 0;
            while (read < data.length) {
                int count = in.read(data, read, data.length - read);
                if (count < 0) break;
                read += count;
            }
            return new String(data, 0, read, StandardCharsets.UTF_8).trim();
        } catch (Exception ignored) {
            return null;
        }
    }

    private static void deleteTrashOrigin(File trashItem) {
        File origin = trashOriginFile(trashItem);
        if (origin != null && origin.isFile()) {
            //noinspection ResultOfMethodCallIgnored
            origin.delete();
        }
    }

    private static File uniqueForName(File parent, String name, boolean directory) {
        String baseName = name;
        String ext = null;
        if (!directory) {
            int dot = baseName.lastIndexOf('.');
            if (dot > 0) {
                ext = baseName.substring(dot);
                baseName = baseName.substring(0, dot);
            }
        }
        return uniqueFile(parent, baseName, ext);
    }

    private static String relativeToRoot(File root, File file) {
        try {
            String rootPath = root.getCanonicalPath();
            String path = file.getCanonicalPath();
            if (path.startsWith(rootPath + File.separator)) {
                return path.substring(rootPath.length() + 1);
            }
        } catch (Exception ignored) {
            // Fall back to the file name.
        }
        return file.getName();
    }

    private static boolean samePath(File left, File right) {
        try {
            return left.getCanonicalPath().equals(right.getCanonicalPath());
        } catch (Exception ignored) {
            return left.getAbsolutePath().equals(right.getAbsolutePath());
        }
    }

    static void delete(File file) {
        if (file == null || !file.exists()) return;
        File parent = file.getParentFile();
        if (parent != null && ".trash".equals(parent.getName())) {
            deleteTrashOrigin(file);
        }
        if (file.isFile() && isAudioFile(file)) AudioWaveform.deleteSidecar(file);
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
        name = name.replace('\r', ' ').replace('\n', ' ').replace('\t', ' ')
                .replace('/', ' ').replace('\\', ' ').replace('\0', ' ');
        name = name.replaceAll("\\s+", " ");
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
