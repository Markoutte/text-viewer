package com.markoutte.textviewer;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;

import java.io.File;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Locale;

/** Creates a temporary in-app text document that can later be saved elsewhere. */
final class NewDocument {

    private static final String TEMP_DIR = "new-documents";

    private NewDocument() {
    }

    static File temporaryDirectory(Context context) {
        return new File(context.getFilesDir(), TEMP_DIR);
    }

    static boolean isTemporaryFile(Context context, File file) {
        if (context == null || file == null) return false;
        try {
            File root = temporaryDirectory(context).getCanonicalFile();
            String path = file.getCanonicalPath();
            return path.startsWith(root.getPath() + File.separator);
        } catch (Exception ignored) {
            return false;
        }
    }

    static void startNew(Activity activity) {
        if (activity == null) return;
        File file;
        try {
            file = createTemporaryFile(activity);
        } catch (Exception e) {
            AppLog.log("FILE", "new document create failed: " + e);
            PillNotifications.makeText(activity, R.string.new_document_create_failed,
                    PillNotifications.LENGTH_SHORT).show();
            return;
        }
        AppLog.log("FILE", "new document created path=" + file.getAbsolutePath());
        Intent intent = new Intent(activity, ViewerActivity.class);
        intent.setAction(Intent.ACTION_VIEW);
        intent.putExtra(ViewerActivity.EXTRA_LOCAL_PATH, file.getAbsolutePath());
        intent.putExtra(ViewerActivity.EXTRA_START_EDITING, true);
        try {
            activity.startActivity(intent);
        } catch (Exception e) {
            AppLog.log("FILE", "new document open failed: " + e);
            //noinspection ResultOfMethodCallIgnored
            file.delete();
            PillNotifications.makeText(activity, R.string.new_document_create_failed,
                    PillNotifications.LENGTH_SHORT).show();
        }
    }

    private static File createTemporaryFile(Context context) throws IOException {
        File dir = temporaryDirectory(context);
        if (!dir.isDirectory() && !dir.mkdirs()) {
            throw new IOException("Could not create temporary documents directory");
        }
        String name = context.getString(R.string.new_document_default_name);
        if (name == null || name.trim().isEmpty()) name = "New document.txt";
        name = name.trim();
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        String ext = dot > 0 ? name.substring(dot) : "";
        File target = new File(dir, name);
        if (target.createNewFile()) return target;
        Calendar calendar = Calendar.getInstance();
        SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd HH-mm-ss", Locale.US);
        for (int attempt = 0; attempt < 10000; attempt++) {
            String stamp = format.format(calendar.getTime());
            target = new File(dir, base + " (" + stamp + ")" + ext);
            if (target.createNewFile()) return target;
            calendar.add(Calendar.SECOND, 1);
        }
        throw new IOException("Could not create a unique temporary document");
    }
}
