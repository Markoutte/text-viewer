package com.markoutte.textviewer;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Environment;
import android.provider.Settings;

/** Requests broad storage access once on first launch and remembers the result. */
final class StorageAccess {

    private static final String PREFS = "app_permissions";
    private static final String KEY_GRANTED = "full_access_granted";

    private StorageAccess() {
    }

    static boolean hasAccess(Context context) {
        return Environment.isExternalStorageManager();
    }

    /** True when the app can also write shared-storage files directly. */
    static boolean hasWriteAccess(Context context) {
        return Environment.isExternalStorageManager();
    }

    static void rememberAccess(Context context) {
        if (hasAccess(context)) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .edit().putBoolean(KEY_GRANTED, true).apply();
        }
    }

    /**
     * Explicit user action only. The caller must have already explained that the
     * permission grants broad storage access.
     */
    static void requestAccess(Activity activity) {
        rememberAccess(activity);
        if (hasAccess(activity)) return;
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
    }
}
