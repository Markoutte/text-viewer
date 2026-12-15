package com.markoutte.textviewer;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.Settings;

/** Requests broad storage access once on first launch and remembers the result. */
final class StorageAccess {

    private static final String PREFS = "app_permissions";
    private static final String KEY_REQUESTED = "full_access_requested";
    private static final String KEY_GRANTED = "full_access_granted";
    private static final int REQUEST_STORAGE = 3001;

    private StorageAccess() {
    }

    static boolean hasAccess(Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            return Environment.isExternalStorageManager();
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            return context.checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE)
                    == PackageManager.PERMISSION_GRANTED;
        }
        return context.getPackageManager().checkPermission(
                Manifest.permission.READ_EXTERNAL_STORAGE, context.getPackageName())
                == PackageManager.PERMISSION_GRANTED;
    }

    static void rememberAccess(Context context) {
        if (hasAccess(context)) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .edit().putBoolean(KEY_GRANTED, true).apply();
        }
    }

    /** Called from every entry activity; only the first launch requests access. */
    static void requestOnFirstStart(Activity activity) {
        SharedPreferences prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        boolean granted = hasAccess(activity);
        if (granted) {
            prefs.edit().putBoolean(KEY_GRANTED, true).apply();
        }
        if (prefs.getBoolean(KEY_REQUESTED, false)) {
            return;
        }
        prefs.edit().putBoolean(KEY_REQUESTED, true).apply();
        if (granted) {
            return;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                activity.startActivity(new Intent(
                        Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        Uri.parse("package:" + activity.getPackageName())));
            } catch (Exception e) {
                try {
                    activity.startActivity(new Intent(
                            Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
                } catch (Exception ignored) {
                    // The user can still grant access from system settings manually.
                }
            }
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            activity.requestPermissions(new String[]{Manifest.permission.READ_EXTERNAL_STORAGE},
                    REQUEST_STORAGE);
        }
    }
}
