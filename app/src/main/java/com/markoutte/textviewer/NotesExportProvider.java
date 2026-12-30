package com.markoutte.textviewer;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.util.List;
import java.util.Locale;

/** Read-only content provider for sharing exported notes archives. */
public class NotesExportProvider extends ContentProvider {

    static final String AUTHORITY = BuildConfig.APPLICATION_ID + ".notes_export";
    private static final String EXPORT_DIR = "notes_export";
    private static final String EXPORT_PATH = "exports";

    static Uri uriForFile(File file) {
        return new Uri.Builder()
                .scheme("content")
                .authority(AUTHORITY)
                .appendPath(EXPORT_PATH)
                .appendPath(file.getName())
                .build();
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection,
                        String[] selectionArgs, String sortOrder) {
        File file;
        try {
            file = resolveFile(uri);
        } catch (FileNotFoundException e) {
            return null;
        }
        String[] columns = projection;
        if (columns == null) {
            columns = new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
        }
        MatrixCursor cursor = new MatrixCursor(columns, 1);
        Object[] row = new Object[columns.length];
        for (int i = 0; i < columns.length; i++) {
            if (OpenableColumns.DISPLAY_NAME.equals(columns[i])) {
                row[i] = file.getName();
            } else if (OpenableColumns.SIZE.equals(columns[i])) {
                row[i] = file.length();
            }
        }
        cursor.addRow(row);
        return cursor;
    }

    @Override
    public String getType(Uri uri) {
        try {
            File file = resolveFile(uri);
            String name = file.getName().toLowerCase(Locale.US);
            if (name.endsWith(".md") || name.endsWith(".note")) {
                return "text/markdown";
            }
            if (name.endsWith(".svg")) return "image/svg+xml";
            if (name.endsWith(".m4a")) return "audio/mp4";
            if (name.endsWith(".jpg") || name.endsWith(".jpeg")) return "image/jpeg";
            if (name.endsWith(".txt")) return "text/plain";
            if (name.endsWith(".xliff") || name.endsWith(".xlf")) {
                return "application/xliff+xml";
            }
        } catch (FileNotFoundException ignored) {
            // Fall through to the default MIME type.
        }
        return "application/zip";
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        return null;
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        return 0;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        return 0;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode)
            throws FileNotFoundException {
        if (!"r".equals(mode)) {
            throw new FileNotFoundException("Read-only provider");
        }
        File file = resolveFile(uri);
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    private File resolveFile(Uri uri) throws FileNotFoundException {
        List<String> segments = uri == null ? null : uri.getPathSegments();
        if (segments == null || segments.size() != 2
                || !EXPORT_PATH.equals(segments.get(0))) {
            throw new FileNotFoundException("Invalid export uri");
        }
        String name = segments.get(1);
        if (name == null || name.isEmpty() || name.contains("/")
                || name.contains("\\") || name.contains("..")) {
            throw new FileNotFoundException("Invalid export file");
        }
        Context context = getContext();
        if (context == null) throw new FileNotFoundException("No context");
        File dir = new File(context.getCacheDir(), EXPORT_DIR);
        File file = new File(dir, name);
        try {
            String dirPath = dir.getCanonicalPath();
            String filePath = file.getCanonicalPath();
            if (!filePath.startsWith(dirPath + File.separator)) {
                throw new FileNotFoundException("Invalid export file");
            }
        } catch (IOException e) {
            throw new FileNotFoundException("Invalid export path");
        }
        if (!file.isFile()) throw new FileNotFoundException("Export not found");
        return file;
    }
}
