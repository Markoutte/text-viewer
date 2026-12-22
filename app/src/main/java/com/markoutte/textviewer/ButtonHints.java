package com.markoutte.textviewer;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.ContextWrapper;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.ActionMode;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.Menu;
import android.view.MenuItem;
import android.view.MotionEvent;
import android.view.SearchEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.Window;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.KeyboardShortcutGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.WeakHashMap;

/** Shows a control's accessibility description in a centered overlay when it is long-pressed. */
final class ButtonHints {

    private static final Set<View> HOOKED_VIEWS =
            Collections.newSetFromMap(new WeakHashMap<>());
    private static final Set<ViewGroup> HOOKED_GROUPS =
            Collections.newSetFromMap(new WeakHashMap<>());

    private static Dialog activeDialog;

    private static final View.OnLongClickListener SHOW_DESCRIPTION = view -> {
        if (!view.isEnabled() || !view.isClickable()) return false;
        String description = descriptionFor(view);
        if (description == null) return false;
        Activity activity = findActivity(view.getContext());
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) {
            PillNotifications.makeText(view.getContext(), description, PillNotifications.LENGTH_SHORT).show();
            return true;
        }
        showOverlay(activity, view, description);
        return true;
    };

    private ButtonHints() {
    }

    static void install(Activity activity) {
        if (activity == null) return;
        Window window = activity.getWindow();
        if (window == null) return;
        wrapWindowCallback(window);
        install(window.getDecorView());
    }

    static void install(Dialog dialog) {
        if (dialog == null) return;
        Window window = dialog.getWindow();
        if (window == null) return;
        wrapWindowCallback(window);
        install(window.getDecorView());
    }

    static void install(View root) {
        if (root == null) return;
        installRecursive(root);
    }

    static void dismissHint() {
        Dialog dialog = activeDialog;
        activeDialog = null;
        if (dialog != null) {
            try {
                if (dialog.isShowing()) dialog.dismiss();
            } catch (Exception ignored) {
                // The owning activity may already be gone.
            }
        }
    }

    private static boolean isHintVisible() {
        return activeDialog != null && activeDialog.isShowing();
    }

    private static void wrapWindowCallback(Window window) {
        if (window == null) return;
        Window.Callback callback = window.getCallback();
        if (callback == null || callback instanceof TouchBlockingCallback) return;
        window.setCallback(new TouchBlockingCallback(callback));
    }

    private static final class TouchBlockingCallback implements Window.Callback {
        private final Window.Callback delegate;
        private boolean swallowingTouch;

        TouchBlockingCallback(Window.Callback delegate) {
            this.delegate = delegate;
        }

        @Override
        public boolean dispatchTouchEvent(MotionEvent event) {
            if (isHintVisible()) {
                int action = event.getActionMasked();
                if (!swallowingTouch) {
                    swallowingTouch = true;
                    if (action != MotionEvent.ACTION_DOWN) {
                        MotionEvent cancel = MotionEvent.obtain(event);
                        cancel.setAction(MotionEvent.ACTION_CANCEL);
                        delegate.dispatchTouchEvent(cancel);
                        cancel.recycle();
                    }
                }
                if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                    swallowingTouch = false;
                    dismissHint();
                }
                return true;
            }
            if (swallowingTouch) swallowingTouch = false;
            return delegate.dispatchTouchEvent(event);
        }

        @Override
        public boolean dispatchKeyEvent(KeyEvent event) {
            return delegate.dispatchKeyEvent(event);
        }

        @Override
        public boolean dispatchKeyShortcutEvent(KeyEvent event) {
            return delegate.dispatchKeyShortcutEvent(event);
        }

        @Override
        public boolean dispatchTrackballEvent(MotionEvent event) {
            return delegate.dispatchTrackballEvent(event);
        }

        @Override
        public boolean dispatchGenericMotionEvent(MotionEvent event) {
            return delegate.dispatchGenericMotionEvent(event);
        }

        @Override
        public boolean dispatchPopulateAccessibilityEvent(AccessibilityEvent event) {
            return delegate.dispatchPopulateAccessibilityEvent(event);
        }

        @Override
        public View onCreatePanelView(int featureId) {
            return delegate.onCreatePanelView(featureId);
        }

        @Override
        public boolean onCreatePanelMenu(int featureId, Menu menu) {
            return delegate.onCreatePanelMenu(featureId, menu);
        }

        @Override
        public boolean onPreparePanel(int featureId, View view, Menu menu) {
            return delegate.onPreparePanel(featureId, view, menu);
        }

        @Override
        public boolean onMenuOpened(int featureId, Menu menu) {
            return delegate.onMenuOpened(featureId, menu);
        }

        @Override
        public boolean onMenuItemSelected(int featureId, MenuItem item) {
            return delegate.onMenuItemSelected(featureId, item);
        }

        @Override
        public void onWindowAttributesChanged(WindowManager.LayoutParams attrs) {
            delegate.onWindowAttributesChanged(attrs);
        }

        @Override
        public void onContentChanged() {
            delegate.onContentChanged();
        }

        @Override
        public void onWindowFocusChanged(boolean hasFocus) {
            delegate.onWindowFocusChanged(hasFocus);
        }

        @Override
        public void onAttachedToWindow() {
            delegate.onAttachedToWindow();
        }

        @Override
        public void onDetachedFromWindow() {
            delegate.onDetachedFromWindow();
        }

        @Override
        public void onPanelClosed(int featureId, Menu menu) {
            delegate.onPanelClosed(featureId, menu);
        }

        @Override
        public boolean onSearchRequested() {
            return delegate.onSearchRequested();
        }

        @Override
        public boolean onSearchRequested(SearchEvent searchEvent) {
            return delegate.onSearchRequested(searchEvent);
        }

        @Override
        public ActionMode onWindowStartingActionMode(ActionMode.Callback callback) {
            return delegate.onWindowStartingActionMode(callback);
        }

        @Override
        public ActionMode onWindowStartingActionMode(ActionMode.Callback callback, int type) {
            return delegate.onWindowStartingActionMode(callback, type);
        }

        @Override
        public void onActionModeStarted(ActionMode mode) {
            delegate.onActionModeStarted(mode);
        }

        @Override
        public void onActionModeFinished(ActionMode mode) {
            delegate.onActionModeFinished(mode);
        }

        @Override
        public void onProvideKeyboardShortcuts(List<KeyboardShortcutGroup> data,
                                                Menu menu, int deviceId) {
            delegate.onProvideKeyboardShortcuts(data, menu, deviceId);
        }

        @Override
        public void onPointerCaptureChanged(boolean hasCapture) {
            delegate.onPointerCaptureChanged(hasCapture);
        }
    }

    private static void installRecursive(View view) {
        if (view == null) return;
        if (isHintTarget(view) && HOOKED_VIEWS.add(view)) {
            view.setOnLongClickListener(SHOW_DESCRIPTION);
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            if (HOOKED_GROUPS.add(group)) {
                group.setOnHierarchyChangeListener(new ViewGroup.OnHierarchyChangeListener() {
                    @Override
                    public void onChildViewAdded(View parent, View child) {
                        installRecursive(child);
                    }

                    @Override
                    public void onChildViewRemoved(View parent, View child) {
                    }
                });
            }
            for (int i = 0; i < group.getChildCount(); i++) {
                installRecursive(group.getChildAt(i));
            }
        }
    }

    private static boolean isHintTarget(View view) {
        if (view instanceof Button || view instanceof ImageButton) return true;
        if (view instanceof ViewGroup || view instanceof EditText) return false;
        return view.isClickable() && hasText(view.getContentDescription());
    }

    private static boolean hasText(CharSequence value) {
        return value != null && value.toString().trim().length() > 0;
    }

    private static String descriptionFor(View view) {
        CharSequence description = view.getContentDescription();
        if (hasText(description)) return description.toString().trim();
        if (view instanceof TextView) {
            CharSequence text = ((TextView) view).getText();
            if (hasText(text)) return text.toString().trim();
        }
        return null;
    }

    private static Activity findActivity(Context context) {
        Context current = context;
        while (current instanceof ContextWrapper) {
            if (current instanceof Activity) return (Activity) current;
            Context base = ((ContextWrapper) current).getBaseContext();
            if (base == null || base == current) break;
            current = base;
        }
        return current instanceof Activity ? (Activity) current : null;
    }

    private static void showOverlay(Activity activity, View source, String description) {
        dismissHint();
        Bitmap captured = captureButton(source);
        boolean dark = ThemeUtil.isNight(activity);

        FrameLayout root = new FrameLayout(activity);

        LinearLayout group = new LinearLayout(activity);
        group.setOrientation(LinearLayout.VERTICAL);
        group.setGravity(Gravity.CENTER_HORIZONTAL);
        group.setClipChildren(false);
        group.setClipToPadding(false);

        int circleSize = dp(activity, 96);
        FrameLayout circle = new FrameLayout(activity);
        GradientDrawable circleBackground = new GradientDrawable();
        circleBackground.setShape(GradientDrawable.OVAL);
        circleBackground.setColor(activity.getResources().getColor(R.color.surface));
        circleBackground.setStroke(dp(activity, 1),
                dark ? 0x33FFFFFF : 0x1F000000);
        circle.setBackground(circleBackground);
        circle.setElevation(dp(activity, 8));
        circle.setClipToOutline(true);
        circle.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setOval(0, 0, view.getWidth(), view.getHeight());
            }
        });

        if (captured != null) {
            ImageView icon = new ImageView(activity);
            icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
            icon.setImageBitmap(captured);
            circle.addView(icon, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
        } else {
            TextView letter = new TextView(activity);
            letter.setText(description.substring(0, 1).toUpperCase());
            letter.setTextColor(activity.getResources().getColor(R.color.text_primary));
            letter.setTextSize(TypedValue.COMPLEX_UNIT_SP, 32f);
            letter.setGravity(Gravity.CENTER);
            circle.addView(letter, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
        }
        group.addView(circle, new LinearLayout.LayoutParams(circleSize, circleSize));

        TextView pill = new TextView(activity);
        pill.setText(description);
        pill.setTextColor(activity.getResources().getColor(R.color.text_primary));
        pill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        pill.setGravity(Gravity.CENTER);
        pill.setMaxLines(3);
        pill.setEllipsize(TextUtils.TruncateAt.END);
        pill.setPadding(dp(activity, 20), dp(activity, 10),
                dp(activity, 20), dp(activity, 10));
        GradientDrawable pillBackground = new GradientDrawable();
        pillBackground.setColor(withAlpha(
                activity.getResources().getColor(R.color.surface), 0xF2));
        pillBackground.setCornerRadius(dp(activity, 24));
        pillBackground.setStroke(dp(activity, 1),
                activity.getResources().getColor(R.color.divider));
        pill.setBackground(pillBackground);
        pill.setElevation(dp(activity, 6));
        int maxWidth = (int) (activity.getResources().getDisplayMetrics().widthPixels * 0.8f);
        pill.setMaxWidth(Math.max(dp(activity, 180), maxWidth));
        LinearLayout.LayoutParams pillParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        pillParams.topMargin = dp(activity, 16);
        group.addView(pill, pillParams);

        root.addView(group, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER));

        Dialog dialog = new Dialog(activity,
                android.R.style.Theme_Translucent_NoTitleBar_Fullscreen);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(root, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        dialog.setCancelable(true);
        dialog.setCanceledOnTouchOutside(false);
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND
                    | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                    | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                    | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL);
            WindowManager.LayoutParams params = window.getAttributes();
            params.width = WindowManager.LayoutParams.MATCH_PARENT;
            params.height = WindowManager.LayoutParams.MATCH_PARENT;
            params.gravity = Gravity.CENTER;
            params.dimAmount = 0.62f;
            window.setAttributes(params);
            window.setLayout(WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT);
        }
        dialog.setOnDismissListener(d -> {
            if (activeDialog == d) activeDialog = null;
        });
        activeDialog = dialog;
        dialog.show();
        if (window != null) {
            window.setLayout(WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT);
        }
        group.setAlpha(0f);
        group.setScaleX(0.92f);
        group.setScaleY(0.92f);
        group.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(130L).start();
    }

    private static Bitmap captureButton(View view) {
        int width = view.getWidth();
        int height = view.getHeight();
        if (width <= 0 || height <= 0) return null;
        try {
            float scale = 2f;
            int bitmapWidth = Math.max(1, Math.round(width * scale));
            int bitmapHeight = Math.max(1, Math.round(height * scale));
            Bitmap bitmap = Bitmap.createBitmap(bitmapWidth, bitmapHeight,
                    Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bitmap);
            canvas.scale(scale, scale);
            view.draw(canvas);
            return bitmap;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | ((alpha & 0xFF) << 24);
    }

    private static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
