package com.markoutte.textviewer;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.drawable.Drawable;
import android.view.Menu;
import android.view.MenuItem;
import android.widget.PopupMenu;

/** Small theme helpers. The app has no AndroidX dependency, so it picks a framework theme by hand. */
final class ThemeUtil {

    private ThemeUtil() {
    }

    static boolean isNight(Context context) {
        int mode = context.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK;
        return mode == Configuration.UI_MODE_NIGHT_YES;
    }

    static void tintMenuIcons(Context context, PopupMenu popup) {
        if (context == null || popup == null) return;
        int tint = context.getColor(R.color.text_primary);
        Menu menu = popup.getMenu();
        for (int i = 0; i < menu.size(); i++) {
            MenuItem item = menu.getItem(i);
            Drawable icon = item.getIcon();
            if (icon != null) {
                icon = icon.mutate();
                icon.setTint(tint);
                item.setIcon(icon);
            }
        }
    }
}
