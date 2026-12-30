package com.markoutte.textviewer;

import android.app.Activity;

/** Resolves the launcher activity for the current app variant. */
final class AppEntry {

    private AppEntry() {
    }

    static Class<? extends Activity> mainActivity() {
        return BuildConfig.NOTES_APP ? NotesActivity.class : MainActivity.class;
    }
}
