package com.markoutte.textviewer;

import android.content.Context;
import android.net.Uri;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** Imports note archives produced by "Export notes". */
final class NotesImporter {
    private static final int MAX_ARCHIVE_ENTRIES = 5000;
    private static final long MAX_TOTAL_BYTES = 1024L * 1024L * 1024L;
    private static final Set<String> SUPPORTED_EXTENSIONS = new HashSet<>(Arrays.asList(
            NoteStore.EXTENSION, NoteStore.LEGACY_EXTENSION, NoteStore.SVG_EXTENSION,
            NoteStore.AUDIO_EXTENSION, NoteStore.IMAGE_EXTENSION, Reminder.EXTENSION,
            NoteStore.TRANSLATION_EXTENSION, ".xlf"));

    static final class Result {
        final boolean success;
        final int files;
        final int folders;
        final int skipped;

        Result(boolean success, int files, int folders, int skipped) {
            this.success = success;
            this.files = files;
            this.folders = folders;
            this.skipped = skipped;
        }

        int total() {
            return files + folders;
        }

        static Result failed() {
            return new Result(false, 0, 0, 0);
        }
    }

    private static final class Counts {
        int files;
        int folders;
    }

    private NotesImporter() {
    }

    static Result importArchive(Context context, Uri uri) {
        if (context == null || uri == null) return Result.failed();
        File staging = new File(context.getCacheDir(),
                "notes_import_" + System.currentTimeMillis() + "_" + System.nanoTime());
        if (!staging.mkdirs()) {
            AppLog.log("NOTES", "import staging directory failed");
            return Result.failed();
        }
        try {
            int skipped = extractArchive(context, uri, staging);
            Counts counts = new Counts();
            mergeDirectory(staging, NoteStore.root(context), counts);
            return new Result(true, counts.files, counts.folders, skipped);
        } catch (Exception e) {
            AppLog.log("NOTES", "import failed: " + e);
            return Result.failed();
        } finally {
            NoteStore.delete(staging);
        }
    }

    private static int extractArchive(Context context, Uri uri, File staging)
            throws IOException {
        int entries = 0;
        int skipped = 0;
        long totalBytes = 0L;
        InputStream raw = context.getContentResolver().openInputStream(uri);
        if (raw == null) throw new IOException("No input stream");
        try (InputStream input = new BufferedInputStream(raw);
             ZipInputStream zip = new ZipInputStream(input)) {
            byte[] buffer = new byte[16384];
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                entries++;
                if (entries > MAX_ARCHIVE_ENTRIES) {
                    throw new IOException("Too many archive entries");
                }
                String rawName = entry.getName();
                boolean directory = entry.isDirectory()
                        || (rawName != null && rawName.endsWith("/"));
                String[] parts = parsePath(rawName);
                if (parts == null) {
                    skipped++;
                    zip.closeEntry();
                    continue;
                }
                if (directory) {
                    File dir = staging;
                    for (String part : parts) {
                        dir = ensureStagingDirectory(dir, part);
                    }
                    zip.closeEntry();
                    continue;
                }
                String fileName = parts[parts.length - 1];
                int dot = fileName.lastIndexOf('.');
                String ext = dot > 0
                        ? "." + fileName.substring(dot + 1).toLowerCase(Locale.US) : "";
                if (!SUPPORTED_EXTENSIONS.contains(ext)) {
                    skipped++;
                    zip.closeEntry();
                    continue;
                }
                String base = NoteStore.sanitizeName(
                        dot > 0 ? fileName.substring(0, dot) : fileName, "Imported");
                File parent = staging;
                for (int i = 0; i < parts.length - 1; i++) {
                    parent = ensureStagingDirectory(parent, parts[i]);
                }
                File target = uniqueFile(parent, base, ext);
                try (FileOutputStream out = new FileOutputStream(target)) {
                    int read;
                    while ((read = zip.read(buffer)) > 0) {
                        totalBytes += read;
                        if (totalBytes > MAX_TOTAL_BYTES) {
                            throw new IOException("Archive is too large");
                        }
                        out.write(buffer, 0, read);
                    }
                    out.flush();
                }
                if (Reminder.EXTENSION.equals(ext) && Reminder.parse(target) == null) {
                    //noinspection ResultOfMethodCallIgnored
                    target.delete();
                    skipped++;
                }
                zip.closeEntry();
            }
        }
        return skipped;
    }

    private static String[] parsePath(String rawName) {
        if (rawName == null) return null;
        String normalized = rawName.replace('\\', '/');
        String[] rawParts = normalized.split("/", -1);
        List<String> parts = new ArrayList<>();
        for (String part : rawParts) {
            if (part == null || part.isEmpty() || ".".equals(part)) continue;
            if ("..".equals(part)) return null;
            if (part.startsWith(".")) return null;
            if ("__MACOSX".equalsIgnoreCase(part)) return null;
            for (int i = 0; i < part.length(); i++) {
                char c = part.charAt(i);
                if (c < 32 || c == 127) return null;
            }
            parts.add(part);
        }
        if (parts.isEmpty() || parts.size() > 64) return null;
        return parts.toArray(new String[0]);
    }

    private static File ensureStagingDirectory(File parent, String rawName)
            throws IOException {
        String name = NoteStore.sanitizeName(rawName, "Folder");
        File candidate = new File(parent, name);
        if (candidate.isDirectory()) return candidate;
        if (!candidate.exists()) {
            if (candidate.mkdirs() || candidate.isDirectory()) return candidate;
            throw new IOException("Could not create directory: " + candidate);
        }
        int index = 2;
        while (index < 100000) {
            candidate = new File(parent, name + " (" + index + ")");
            if (candidate.isDirectory()) return candidate;
            if (!candidate.exists()) {
                if (candidate.mkdirs() || candidate.isDirectory()) return candidate;
                throw new IOException("Could not create directory: " + candidate);
            }
            index++;
        }
        throw new IOException("Could not create unique directory for: " + name);
    }

    private static void mergeDirectory(File source, File target, Counts counts)
            throws IOException {
        File[] children = source.listFiles();
        if (children == null) return;
        Arrays.sort(children, (left, right) ->
                left.getName().compareToIgnoreCase(right.getName()));
        for (File child : children) {
            if (child.getName().startsWith(".")) continue;
            if (child.isDirectory()) {
                String name = NoteStore.sanitizeName(child.getName(), "Folder");
                File destination = new File(target, name);
                if (destination.isDirectory()) {
                    // Merge into an existing folder with the same name.
                } else if (destination.exists()) {
                    destination = uniqueFile(target, name, null);
                    if (!destination.mkdirs() && !destination.isDirectory()) {
                        throw new IOException("Could not create directory: " + destination);
                    }
                } else if (!destination.mkdirs() && !destination.isDirectory()) {
                    throw new IOException("Could not create directory: " + destination);
                }
                counts.folders++;
                mergeDirectory(child, destination, counts);
            } else if (isSupportedFile(child)) {
                String fileName = child.getName();
                int dot = fileName.lastIndexOf('.');
                String baseName = dot > 0 ? fileName.substring(0, dot) : fileName;
                String ext = dot > 0 ? fileName.substring(dot) : "";
                File destination = new File(target, fileName);
                if (destination.exists()) {
                    destination = uniqueFile(target, baseName, ext);
                }
                if (!moveFile(child, destination)) {
                    throw new IOException("Could not move imported file: " + child);
                }
                counts.files++;
            }
        }
    }

    private static boolean isSupportedFile(File file) {
        if (file == null || !file.isFile()) return false;
        String name = file.getName();
        int dot = name.lastIndexOf('.');
        if (dot <= 0) return false;
        return SUPPORTED_EXTENSIONS.contains(name.substring(dot).toLowerCase(Locale.US));
    }

    private static boolean moveFile(File source, File target) {
        if (source.renameTo(target)) return true;
        try (InputStream in = new FileInputStream(source);
             OutputStream out = new FileOutputStream(target)) {
            byte[] buffer = new byte[16384];
            int read;
            while ((read = in.read(buffer)) > 0) {
                out.write(buffer, 0, read);
            }
            out.flush();
        } catch (Exception e) {
            //noinspection ResultOfMethodCallIgnored
            target.delete();
            return false;
        }
        //noinspection ResultOfMethodCallIgnored
        source.delete();
        return true;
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
