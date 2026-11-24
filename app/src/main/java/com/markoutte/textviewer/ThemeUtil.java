package com.markoutte.textviewer;

import android.content.Context;
import android.content.res.Configuration;

/** Small theme helpers. The app has no AndroidX dependency, so it picks a framework theme by hand. */
final class ThemeUtil {

    private ThemeUtil() {
    }

    static boolean isNight(Context context) {
        int mode = context.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK;
        return mode == Configuration.UI_MODE_NIGHT_YES;
    }
}
