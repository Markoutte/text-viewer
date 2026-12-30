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

/** Read/write content provider for temporary camera photos. */
public class NotesPhotoProvider extends ContentProvider {

    private static final String AUTHORITY = BuildConfig.APPLICATION_ID + ".notes_photo";
    private static final String DIR_NAME = "note_photos";
    private static final String PHOTO_PATH = "photos";

    static Uri uriForFile(File file) {
        return new Uri.Builder()
                .scheme("content")
                .authority(AUTHORITY)
                .appendPath(PHOTO_PATH)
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
            file = resolveFile(uri, false);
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
        return "image/jpeg";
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
        File file = resolveFile(uri, true);
        int pfdMode;
        if ("r".equals(mode)) {
            pfdMode = ParcelFileDescriptor.MODE_READ_ONLY;
        } else if ("w".equals(mode) || "wt".equals(mode)) {
            pfdMode = ParcelFileDescriptor.MODE_WRITE_ONLY
                    | ParcelFileDescriptor.MODE_CREATE
                    | ParcelFileDescriptor.MODE_TRUNCATE;
        } else if ("rw".equals(mode) || "rwt".equals(mode) || "wa".equals(mode)) {
            pfdMode = ParcelFileDescriptor.MODE_READ_WRITE
                    | ParcelFileDescriptor.MODE_CREATE
                    | ParcelFileDescriptor.MODE_TRUNCATE;
        } else {
            pfdMode = ParcelFileDescriptor.MODE_READ_WRITE
                    | ParcelFileDescriptor.MODE_CREATE;
        }
        return ParcelFileDescriptor.open(file, pfdMode);
    }

    private File resolveFile(Uri uri, boolean forWrite) throws FileNotFoundException {
        List<String> segments = uri == null ? null : uri.getPathSegments();
        if (segments == null || segments.size() != 2
                || !PHOTO_PATH.equals(segments.get(0))) {
            throw new FileNotFoundException("Invalid photo uri");
        }
        String name = segments.get(1);
        if (name == null || name.isEmpty() || name.contains("/")
                || name.contains("\\") || name.contains("..")) {
            throw new FileNotFoundException("Invalid photo file");
        }
        Context context = getContext();
        if (context == null) throw new FileNotFoundException("No context");
        File dir = new File(context.getCacheDir(), DIR_NAME);
        if (forWrite && !dir.isDirectory()) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        }
        File file = new File(dir, name);
        try {
            String dirPath = dir.getCanonicalPath();
            String filePath = file.getCanonicalPath();
            if (!filePath.startsWith(dirPath + File.separator)) {
                throw new FileNotFoundException("Invalid photo file");
            }
        } catch (IOException e) {
            throw new FileNotFoundException("Invalid photo path");
        }
        if (!forWrite && !file.isFile()) {
            throw new FileNotFoundException("Photo not found");
        }
        return file;
    }
}
