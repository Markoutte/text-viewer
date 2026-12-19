package com.markoutte.textviewer;

import android.annotation.TargetApi;
import android.content.Context;
import android.content.pm.ShortcutManager;
import android.os.Build;

/** Clears legacy dynamic launcher shortcuts; static shortcuts live in res/xml/shortcuts.xml. */
final class AppShortcuts {

    private AppShortcuts() {
    }

    static void clearDynamicShortcuts(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N_MR1) return;
        clearDynamicShortcutsApi25(context.getApplicationContext());
    }

    @TargetApi(Build.VERSION_CODES.N_MR1)
    private static void clearDynamicShortcutsApi25(Context context) {
        try {
            ShortcutManager manager = context.getSystemService(ShortcutManager.class);
            if (manager != null) manager.removeAllDynamicShortcuts();
        } catch (Exception ignored) {
            // Launcher shortcuts are best-effort.
        }
    }
}
