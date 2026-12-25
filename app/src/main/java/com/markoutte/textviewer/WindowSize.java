package com.markoutte.textviewer;

import android.app.Activity;
import android.content.Context;
import android.graphics.Rect;
import android.os.Build;
import android.util.DisplayMetrics;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;

/** Current window bounds that stay correct in split-screen, pop-up and DeX windows. */
final class WindowSize {

    private WindowSize() {
    }

    static int width(Context context) {
        return dimension(context, true);
    }

    static int height(Context context) {
        return dimension(context, false);
    }

    static int width(View view, Context fallback) {
        if (view != null) {
            View root = view.getRootView();
            if (root != null && root.getWidth() > 0) return root.getWidth();
            if (view.getWidth() > 0) return view.getWidth();
        }
        return width(fallback);
    }

    static int height(View view, Context fallback) {
        if (view != null) {
            View root = view.getRootView();
            if (root != null && root.getHeight() > 0) return root.getHeight();
            if (view.getHeight() > 0) return view.getHeight();
        }
        return height(fallback);
    }

    private static int dimension(Context context, boolean wantWidth) {
        if (context == null) return 0;
        if (context instanceof Activity) {
            Activity activity = (Activity) context;
            Window window = activity.getWindow();
            View decor = window == null ? null : window.getDecorView();
            if (decor != null) {
                int value = wantWidth ? decor.getWidth() : decor.getHeight();
                if (value > 0) return value;
            }
            try {
                WindowManager manager = activity.getWindowManager();
                if (manager != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    Rect bounds = manager.getCurrentWindowMetrics().getBounds();
                    int value = wantWidth ? bounds.width() : bounds.height();
                    if (value > 0) return value;
                }
            } catch (Throwable ignored) {
                // Fall back to resource metrics.
            }
        }
        try {
            WindowManager manager = (WindowManager) context.getSystemService(
                    Context.WINDOW_SERVICE);
            if (manager != null) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    Rect bounds = manager.getCurrentWindowMetrics().getBounds();
                    int value = wantWidth ? bounds.width() : bounds.height();
                    if (value > 0) return value;
                } else {
                    DisplayMetrics metrics = new DisplayMetrics();
                    //noinspection deprecation
                    manager.getDefaultDisplay().getMetrics(metrics);
                    int value = wantWidth ? metrics.widthPixels : metrics.heightPixels;
                    if (value > 0) return value;
                }
            }
        } catch (Throwable ignored) {
            // Fall back to resource metrics.
        }
        DisplayMetrics metrics = context.getResources().getDisplayMetrics();
        return wantWidth ? metrics.widthPixels : metrics.heightPixels;
    }
}
