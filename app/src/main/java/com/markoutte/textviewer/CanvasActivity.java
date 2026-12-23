package com.markoutte.textviewer;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Infinite drawing notes screen with backgrounds, drawing tools, shapes and text objects. */
public class CanvasActivity extends Activity implements InfiniteCanvasView.Listener {

    static final String EXTRA_CANVAS_PATH =
            "com.markoutte.textviewer.extra.CANVAS_PATH";
    private static final int REQUEST_SAVE_SVG = 6001;

    private InfiniteCanvasView canvas;
    private ImageButton undoButton;
    private ImageButton redoButton;
    private ImageButton finishVectorButton;
    private LinearLayout toolDock;
    private LinearLayout navDock;
    private LinearLayout colorDock;
    private ImageButton toolDockCurrent;
    private boolean toolPickerExpanded;
    private ValueAnimator toolDockAnimator;
    private int[] canvasColors;
    private final List<View> colorDockSwatches = new ArrayList<>();
    private final List<ImageButton> dockItems = new ArrayList<>();
    private final List<Integer> colorDockSwatchColors = new ArrayList<>();
    private final Map<InfiniteCanvasView.Tool, ImageButton> toolButtons = new LinkedHashMap<>();
    private final Map<InfiniteCanvasView.Tool, Integer> toolIconResources = new LinkedHashMap<>();
    private final Map<InfiniteCanvasView.Tool, Integer> toolColors = new LinkedHashMap<>();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private int currentColor;
    private File noteFile;
    private String pendingSvg;

    private final Runnable saveRunnable = this::saveNote;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        setTheme(ThemeUtil.isNight(this) ? R.style.AppTheme_Dark : R.style.AppTheme_Light);
        super.onCreate(savedInstanceState);
        Window window = getWindow();
        if (window != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                window.setDecorFitsSystemWindows(false);
            }
            window.addFlags(WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN);
            WindowManager.LayoutParams windowParams = window.getAttributes();
            windowParams.layoutInDisplayCutoutMode = WindowManager.LayoutParams
                    .LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
            window.setAttributes(windowParams);
            window.setStatusBarColor(Color.TRANSPARENT);
            window.setNavigationBarColor(Color.TRANSPARENT);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                window.setNavigationBarContrastEnforced(false);
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                WindowInsetsController controller = window.getInsetsController();
                if (controller != null) {
                    int mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                            | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                    controller.setSystemBarsAppearance(
                            ThemeUtil.isNight(this) ? 0 : mask, mask);
                }
            }
        }
        String path = getIntent() == null ? null
                : getIntent().getStringExtra(EXTRA_CANVAS_PATH);
        File notesRoot = NoteStore.root(this);
        noteFile = path == null ? null : new File(path);
        if (noteFile == null || !NoteStore.isInside(notesRoot, noteFile)
                || !NoteStore.isCanvasFile(noteFile)) {
            PillNotifications.makeText(this, R.string.notes_open_failed, PillNotifications.LENGTH_SHORT).show();
            finish();
            return;
        }
        int defaultInk = color(R.color.text_primary);
        for (InfiniteCanvasView.Tool value : InfiniteCanvasView.Tool.values()) {
            toolColors.put(value, value == InfiniteCanvasView.Tool.HIGHLIGHTER
                    ? 0xFFFFEB3B : defaultInk);
        }
        currentColor = toolColors.get(InfiniteCanvasView.Tool.PEN);
        canvasColors = new int[]{
                defaultInk,
                0xFFE53935,
                0xFF1E88E5,
                0xFF43A047,
                0xFFFFEB3B,
                0xFFFB8C00,
                0xFF8E24AA
        };

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(getResources().getColor(R.color.background));

        canvas = new InfiniteCanvasView(this);
        canvas.setListener(this);
        canvas.setColor(currentColor);
        root.addView(canvas, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        navDock = new LinearLayout(this);
        navDock.setOrientation(LinearLayout.HORIZONTAL);
        navDock.setGravity(Gravity.CENTER_VERTICAL);
        navDock.setClipChildren(true);
        navDock.setClipToPadding(false);
        navDock.setElevation(dp(4));
        GradientDrawable navBackground = new GradientDrawable();
        navBackground.setShape(GradientDrawable.RECTANGLE);
        navBackground.setCornerRadius(dp(22));
        navBackground.setColor(color(R.color.code_bg));
        navDock.setBackground(navBackground);
        ImageButton backButton = makeButton(R.drawable.ic_arrow_back, R.string.back,
                v -> finish());
        backButton.setColorFilter(color(R.color.text_primary));
        navDock.addView(backButton, new LinearLayout.LayoutParams(dp(44), dp(44)));
        undoButton = makeButton(R.drawable.ic_undo, R.string.undo, v -> canvas.undo());
        navDock.addView(undoButton, new LinearLayout.LayoutParams(dp(44), dp(44)));
        redoButton = makeButton(R.drawable.ic_redo, R.string.redo, v -> canvas.redo());
        navDock.addView(redoButton, new LinearLayout.LayoutParams(dp(44), dp(44)));
        finishVectorButton = makeButton(R.drawable.ic_canvas_done,
                R.string.canvas_finish, v -> {
                    canvas.finishVectorShape();
                    updateVectorFinish();
                });
        finishVectorButton.setColorFilter(color(R.color.accent));
        finishVectorButton.setVisibility(View.GONE);
        navDock.addView(finishVectorButton, new LinearLayout.LayoutParams(dp(44), dp(44)));
        FrameLayout.LayoutParams navParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(44),
                Gravity.BOTTOM | Gravity.START);
        navParams.leftMargin = dp(16);
        navParams.bottomMargin = dp(16);
        root.addView(navDock, navParams);

        toolDock = new LinearLayout(this);
        toolDock.setOrientation(LinearLayout.HORIZONTAL);
        toolDock.setGravity(Gravity.CENTER_VERTICAL);
        toolDock.setClipChildren(true);
        toolDock.setClipToPadding(false);
        toolDock.setElevation(dp(4));
        GradientDrawable dockBackground = new GradientDrawable();
        dockBackground.setShape(GradientDrawable.RECTANGLE);
        dockBackground.setCornerRadius(dp(22));
        dockBackground.setColor(color(R.color.code_bg));
        toolDock.setBackground(dockBackground);
        addToolButton(toolDock, InfiniteCanvasView.Tool.PAN, R.drawable.ic_canvas_pan,
                R.string.canvas_pan);
        addToolButton(toolDock, InfiniteCanvasView.Tool.PEN, R.drawable.ic_canvas_pen,
                R.string.canvas_pen);
        addToolButton(toolDock, InfiniteCanvasView.Tool.PENCIL, R.drawable.ic_edit,
                R.string.canvas_pencil);
        addToolButton(toolDock, InfiniteCanvasView.Tool.HIGHLIGHTER,
                R.drawable.ic_canvas_highlighter, R.string.canvas_highlighter);
        addToolButton(toolDock, InfiniteCanvasView.Tool.ERASER,
                R.drawable.ic_canvas_eraser, R.string.canvas_eraser);
        addToolButton(toolDock, InfiniteCanvasView.Tool.SHAPE, R.drawable.ic_canvas_shapes,
                R.string.canvas_shapes);
        addToolButton(toolDock, InfiniteCanvasView.Tool.VECTOR, R.drawable.ic_canvas_vector,
                R.string.canvas_vector);
        addToolButton(toolDock, InfiniteCanvasView.Tool.TEXT, R.drawable.ic_canvas_text,
                R.string.canvas_text);
        ImageButton backgroundDockButton = makeButton(R.drawable.ic_canvas_background,
                R.string.canvas_background, v -> showBackgroundDialog());
        backgroundDockButton.setColorFilter(color(R.color.text_secondary));
        toolDock.addView(backgroundDockButton, new LinearLayout.LayoutParams(dp(44), dp(44)));
        dockItems.add(backgroundDockButton);
        toolDockCurrent = makeButton(R.drawable.ic_canvas_pen, R.string.canvas_pen,
                v -> onCurrentToolClicked());
        toolDockCurrent.setPadding(dp(10), dp(10), dp(10), dp(10));
        toolDock.addView(toolDockCurrent, new LinearLayout.LayoutParams(dp(44), dp(44)));
        FrameLayout.LayoutParams dockParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(44),
                Gravity.BOTTOM | Gravity.END);
        dockParams.rightMargin = dp(16);
        dockParams.bottomMargin = dp(16);

        colorDock = new LinearLayout(this);
        colorDock.setOrientation(LinearLayout.VERTICAL);
        colorDock.setGravity(Gravity.CENTER_HORIZONTAL);
        colorDock.setElevation(dp(4));
        GradientDrawable colorDockBackground = new GradientDrawable();
        colorDockBackground.setShape(GradientDrawable.RECTANGLE);
        colorDockBackground.setCornerRadius(dp(22));
        colorDockBackground.setColor(color(R.color.code_bg));
        colorDock.setBackground(colorDockBackground);
        for (int swatchColor : canvasColors) {
            View swatch = new View(this);
            swatch.setClickable(true);
            swatch.setOnClickListener(v -> selectDockColor(swatchColor));
            LinearLayout.LayoutParams swatchParams = new LinearLayout.LayoutParams(
                    dp(32), dp(32));
            swatchParams.topMargin = dp(4);
            swatchParams.bottomMargin = dp(4);
            colorDock.addView(swatch, swatchParams);
            colorDockSwatches.add(swatch);
            colorDockSwatchColors.add(swatchColor);
        }
        FrameLayout.LayoutParams colorDockParams = new FrameLayout.LayoutParams(
                dp(44), ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.END);
        colorDockParams.rightMargin = dp(16);
        colorDockParams.bottomMargin = dp(16 + 44 + 8);
        colorDock.setVisibility(View.GONE);
        colorDock.setAlpha(0f);
        colorDock.setTranslationY(dp(12));
        root.addView(colorDock, colorDockParams);
        root.addView(toolDock, dockParams);

        final int dockMargin = dp(16);
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            Insets bars = insets.getInsets(WindowInsets.Type.systemBars()
                    | WindowInsets.Type.displayCutout());
            FrameLayout.LayoutParams navParamsNow =
                    (FrameLayout.LayoutParams) navDock.getLayoutParams();
            int navLeft = dockMargin + bars.left;
            int navBottom = dockMargin + bars.bottom;
            if (navParamsNow.leftMargin != navLeft
                    || navParamsNow.bottomMargin != navBottom) {
                navParamsNow.leftMargin = navLeft;
                navParamsNow.bottomMargin = navBottom;
                navDock.setLayoutParams(navParamsNow);
            }
            FrameLayout.LayoutParams toolParamsNow =
                    (FrameLayout.LayoutParams) toolDock.getLayoutParams();
            int toolRight = dockMargin + bars.right;
            if (toolParamsNow.rightMargin != toolRight
                    || toolParamsNow.bottomMargin != navBottom) {
                toolParamsNow.rightMargin = toolRight;
                toolParamsNow.bottomMargin = navBottom;
                toolDock.setLayoutParams(toolParamsNow);
            }
            FrameLayout.LayoutParams colorParamsNow =
                    (FrameLayout.LayoutParams) colorDock.getLayoutParams();
            int colorBottom = dockMargin + dp(44) + dp(8) + bars.bottom;
            if (colorParamsNow.rightMargin != toolRight
                    || colorParamsNow.bottomMargin != colorBottom) {
                colorParamsNow.rightMargin = toolRight;
                colorParamsNow.bottomMargin = colorBottom;
                colorDock.setLayoutParams(colorParamsNow);
            }
            return insets;
        });

        setContentView(root);
        loadNote();
        selectTool(InfiniteCanvasView.Tool.PEN);
        applyCollapsedToolDock();
        updateUndoRedo();
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private int color(int resourceId) {
        return getResources().getColor(resourceId);
    }

    private ImageButton makeButton(int iconRes, int descriptionRes,
                                   View.OnClickListener listener) {
        ImageButton button = new ImageButton(this);
        button.setImageResource(iconRes);
        button.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        button.setPadding(dp(10), dp(10), dp(10), dp(10));
        button.setContentDescription(getString(descriptionRes));
        TypedValue ripple = new TypedValue();
        if (getTheme().resolveAttribute(
                android.R.attr.selectableItemBackgroundBorderless, ripple, true)
                && ripple.resourceId != 0) {
            button.setBackgroundResource(ripple.resourceId);
        }
        button.setOnClickListener(listener);
        return button;
    }

    private void addToolButton(LinearLayout dock, final InfiniteCanvasView.Tool tool,
                               int iconRes, int descriptionRes) {
        ImageButton button = makeButton(iconRes, descriptionRes,
                v -> onToolButtonClicked(tool));
        toolButtons.put(tool, button);
        toolIconResources.put(tool, iconRes);
        dockItems.add(button);
        dock.addView(button, new LinearLayout.LayoutParams(dp(44), dp(44)));
    }

    private void onCurrentToolClicked() {
        if (toolPickerExpanded) {
            collapseToolDock();
        } else {
            expandToolDock();
        }
    }

    private void onToolButtonClicked(InfiniteCanvasView.Tool tool) {
        if (!toolPickerExpanded) return;
        if (tool == InfiniteCanvasView.Tool.SHAPE) {
            showShapeDialog();
            return;
        }
        selectTool(tool);
        collapseToolDock();
    }

    private void selectTool(InfiniteCanvasView.Tool tool) {
        InfiniteCanvasView.Tool previous = canvas.getTool();
        if (previous != null) {
            toolColors.put(previous, currentColor);
        }
        canvas.setTool(tool);
        Integer saved = toolColors.get(tool);
        if (saved != null) currentColor = saved;
        canvas.setColor(currentColor);
        updateToolButtonAppearance();
        updateVectorFinish();
    }

    private void setNavDockVisible(boolean visible, boolean animate) {
        if (navDock == null) return;
        navDock.animate().cancel();
        if (!animate) {
            navDock.setVisibility(visible ? View.VISIBLE : View.GONE);
            navDock.setAlpha(1f);
            navDock.setTranslationY(0f);
            return;
        }
        if (visible) {
            if (navDock.getVisibility() != View.VISIBLE) {
                navDock.setVisibility(View.VISIBLE);
                navDock.setAlpha(0f);
                navDock.setTranslationY(dp(12));
            }
            navDock.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setDuration(180L)
                    .setInterpolator(new DecelerateInterpolator())
                    .start();
        } else {
            navDock.animate()
                    .alpha(0f)
                    .translationY(dp(12))
                    .setDuration(150L)
                    .setInterpolator(new DecelerateInterpolator())
                    .withEndAction(() -> {
                        if (toolPickerExpanded && navDock != null) {
                            navDock.setVisibility(View.GONE);
                        }
                    })
                    .start();
        }
    }

    private boolean toolSupportsColor(InfiniteCanvasView.Tool tool) {
        return tool != null && tool != InfiniteCanvasView.Tool.PAN
                && tool != InfiniteCanvasView.Tool.ERASER;
    }

    private void selectDockColor(int swatchColor) {
        InfiniteCanvasView.Tool active = canvas == null ? null : canvas.getTool();
        if (active != null) toolColors.put(active, swatchColor);
        currentColor = swatchColor;
        canvas.setColor(swatchColor);
        updateToolButtonAppearance();
        updateColorDockSelection();
    }

    private void updateColorDockSelection() {
        if (colorDockSwatches.isEmpty()) return;
        Integer activeColor = canvas == null ? null : toolColors.get(canvas.getTool());
        for (int i = 0; i < colorDockSwatches.size(); i++) {
            int swatchColor = colorDockSwatchColors.get(i);
            boolean selected = activeColor != null && activeColor == swatchColor;
            GradientDrawable shape = new GradientDrawable();
            shape.setShape(GradientDrawable.OVAL);
            shape.setColor(swatchColor);
            shape.setStroke(dp(selected ? 2 : 1),
                    color(selected ? R.color.accent : R.color.divider));
            colorDockSwatches.get(i).setBackground(shape);
        }
    }

    private void showColorDock() {
        if (colorDock == null) return;
        if (canvas == null || !toolSupportsColor(canvas.getTool())) {
            hideColorDockImmediate();
            return;
        }
        updateColorDockSelection();
        colorDock.animate().cancel();
        colorDock.setVisibility(View.VISIBLE);
        colorDock.setAlpha(0f);
        colorDock.setTranslationY(dp(12));
        colorDock.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(180L)
                .setInterpolator(new DecelerateInterpolator())
                .start();
    }

    private void hideColorDock() {
        if (colorDock == null || colorDock.getVisibility() != View.VISIBLE) return;
        colorDock.animate().cancel();
        colorDock.animate()
                .alpha(0f)
                .translationY(dp(12))
                .setDuration(150L)
                .setInterpolator(new DecelerateInterpolator())
                .withEndAction(() -> {
                    if (!toolPickerExpanded && colorDock != null) {
                        colorDock.setVisibility(View.GONE);
                    }
                })
                .start();
    }

    private void hideColorDockImmediate() {
        if (colorDock == null) return;
        colorDock.animate().cancel();
        colorDock.setVisibility(View.GONE);
        colorDock.setAlpha(0f);
        colorDock.setTranslationY(dp(12));
    }

    private void updateToolButtonAppearance() {
        InfiniteCanvasView.Tool active = canvas == null ? null : canvas.getTool();
        int fallback = color(R.color.text_primary);
        for (Map.Entry<InfiniteCanvasView.Tool, ImageButton> entry : toolButtons.entrySet()) {
            ImageButton button = entry.getValue();
            Integer toolColor = toolColors.get(entry.getKey());
            button.setColorFilter(toolColor != null ? toolColor : fallback);
        }
        if (toolDockCurrent != null && active != null) {
            Integer activeColor = toolColors.get(active);
            toolDockCurrent.setColorFilter(activeColor != null ? activeColor : fallback);
            Integer iconRes = toolIconResources.get(active);
            if (iconRes != null) toolDockCurrent.setImageResource(iconRes);
            ImageButton activeButton = toolButtons.get(active);
            if (activeButton != null && activeButton.getContentDescription() != null) {
                toolDockCurrent.setContentDescription(activeButton.getContentDescription());
            }
        }
    }

    private void setCurrentToolDockBackground(boolean expanded) {
        if (toolDockCurrent == null) return;
        if (!expanded) {
            toolDockCurrent.setBackground(null);
            return;
        }
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(color(R.color.canvas_dock_circle));
        toolDockCurrent.setBackground(circle);
    }

    private void applyCollapsedToolDock() {
        cancelToolDockAnimator();
        toolPickerExpanded = false;
        hideColorDockImmediate();
        setNavDockVisible(true, false);
        setCurrentToolDockBackground(false);
        if (toolDockCurrent != null) {
            toolDockCurrent.setVisibility(View.VISIBLE);
            toolDockCurrent.setAlpha(1f);
            toolDockCurrent.getLayoutParams().width = dp(44);
            toolDockCurrent.setLayoutParams(toolDockCurrent.getLayoutParams());
        }
        int full = dp(44);
        for (ImageButton button : dockItems) {
            ViewGroup.LayoutParams params = button.getLayoutParams();
            button.setVisibility(View.GONE);
            button.setAlpha(0f);
            params.width = 0;
            button.setLayoutParams(params);
        }
    }

    private void expandToolDock() {
        if (toolDock == null || toolPickerExpanded) return;
        cancelToolDockAnimator();
        toolPickerExpanded = true;
        setCurrentToolDockBackground(true);
        setNavDockVisible(false, true);
        showColorDock();
        final int full = dp(44);
        final List<ImageButton> tools = new ArrayList<>(dockItems);
        for (ImageButton button : tools) {
            ViewGroup.LayoutParams params = button.getLayoutParams();
            button.setVisibility(View.VISIBLE);
            button.setAlpha(0f);
            params.width = 0;
            button.setLayoutParams(params);
        }
        final ValueAnimator animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(180L);
        animator.setInterpolator(new DecelerateInterpolator());
        animator.addUpdateListener(animation -> {
            float fraction = (Float) animation.getAnimatedValue();
            int width = Math.round(full * fraction);
            for (ImageButton button : tools) {
                ViewGroup.LayoutParams params = button.getLayoutParams();
                if (params.width != width) {
                    params.width = width;
                    button.setLayoutParams(params);
                }
                button.setAlpha(fraction);
            }
        });
        animator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                if (toolDockAnimator != animator) return;
                toolDockAnimator = null;
                if (!toolPickerExpanded) return;
                for (ImageButton button : tools) {
                    ViewGroup.LayoutParams params = button.getLayoutParams();
                    params.width = full;
                    button.setLayoutParams(params);
                    button.setAlpha(1f);
                }
            }
        });
        toolDockAnimator = animator;
        animator.start();
    }

    private void collapseToolDock() {
        if (toolDock == null || !toolPickerExpanded) return;
        cancelToolDockAnimator();
        toolPickerExpanded = false;
        setCurrentToolDockBackground(false);
        setNavDockVisible(true, true);
        hideColorDock();
        final List<ImageButton> shrinking = new ArrayList<>();
        final List<Integer> startWidths = new ArrayList<>();
        final List<Float> startAlphas = new ArrayList<>();
        for (ImageButton button : dockItems) {
            ViewGroup.LayoutParams params = button.getLayoutParams();
            if (button.getVisibility() != View.VISIBLE || params.width <= 0) continue;
            shrinking.add(button);
            startWidths.add(params.width);
            startAlphas.add(button.getAlpha());
        }
        if (shrinking.isEmpty()) {
            applyCollapsedToolDock();
            return;
        }
        final ValueAnimator animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(170L);
        animator.setInterpolator(new DecelerateInterpolator());
        animator.addUpdateListener(animation -> {
            float fraction = (Float) animation.getAnimatedValue();
            float remaining = 1f - fraction;
            for (int i = 0; i < shrinking.size(); i++) {
                ImageButton button = shrinking.get(i);
                ViewGroup.LayoutParams params = button.getLayoutParams();
                int width = Math.round(startWidths.get(i) * remaining);
                if (params.width != width) {
                    params.width = width;
                    button.setLayoutParams(params);
                }
                button.setAlpha(startAlphas.get(i) * remaining);
            }
        });
        animator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                if (toolDockAnimator != animator) return;
                toolDockAnimator = null;
                for (ImageButton button : shrinking) {
                    ViewGroup.LayoutParams params = button.getLayoutParams();
                    params.width = 0;
                    button.setLayoutParams(params);
                    button.setAlpha(0f);
                    button.setVisibility(View.GONE);
                }
                for (ImageButton button : dockItems) {
                    if (button.getVisibility() != View.GONE) {
                        button.setVisibility(View.GONE);
                        button.setAlpha(0f);
                        ViewGroup.LayoutParams params = button.getLayoutParams();
                        params.width = 0;
                        button.setLayoutParams(params);
                    }
                }
            }
        });
        toolDockAnimator = animator;
        animator.start();
    }

    private void cancelToolDockAnimator() {
        if (toolDockAnimator != null) {
            ValueAnimator animator = toolDockAnimator;
            toolDockAnimator = null;
            animator.cancel();
        }
    }

    private void updateVectorFinish() {
        if (finishVectorButton == null) return;
        boolean vector = canvas.getTool() == InfiniteCanvasView.Tool.VECTOR;
        boolean enabled = vector && canvas.hasVectorDraft();
        finishVectorButton.setVisibility(vector ? View.VISIBLE : View.GONE);
        finishVectorButton.setEnabled(enabled);
        finishVectorButton.setAlpha(enabled ? 1f : 0.35f);
    }

    private void updateUndoRedo() {
        boolean canUndo = canvas.canUndo();
        boolean canRedo = canvas.canRedo();
        undoButton.setEnabled(canUndo);
        undoButton.setAlpha(canUndo ? 1f : 0.35f);
        undoButton.setColorFilter(color(R.color.text_primary));
        redoButton.setEnabled(canRedo);
        redoButton.setAlpha(canRedo ? 1f : 0.35f);
        redoButton.setColorFilter(color(R.color.text_primary));
    }

    @Override
    public void onTextRequested(float worldX, float worldY) {
        final EditText input = new EditText(this);
        input.setHint(R.string.canvas_text_hint);
        input.setTextColor(color(R.color.text_primary));
        input.setHintTextColor(color(R.color.text_secondary));
        input.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        input.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        input.setBackgroundResource(R.drawable.dialog_input_background);
        input.setPadding(dp(12), dp(10), dp(12), dp(10));
        FrameLayout wrapper = new FrameLayout(this);
        wrapper.setPadding(dp(20), dp(8), dp(20), 0);
        wrapper.addView(input, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.canvas_text)
                .setView(wrapper)
                .setPositiveButton(android.R.string.ok, (d, which) -> {
                    String text = input.getText() == null ? ""
                            : input.getText().toString();
                    if (!text.trim().isEmpty()) {
                        canvas.addText(worldX, worldY, text);
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .create();
        dialog.show();
        input.requestFocus();
    }

    @Override
    public void onDocumentChanged() {
        updateUndoRedo();
        updateVectorFinish();
        scheduleSave();
    }

    private void showBackgroundDialog() {
        final InfiniteCanvasView.Background[] values = {
                InfiniteCanvasView.Background.DOTS,
                InfiniteCanvasView.Background.LINES,
                InfiniteCanvasView.Background.GRID
        };
        String[] labels = {
                getString(R.string.canvas_background_dots),
                getString(R.string.canvas_background_lines),
                getString(R.string.canvas_background_grid)
        };
        int selected = 0;
        for (int i = 0; i < values.length; i++) {
            if (values[i] == canvas.getBackgroundType()) selected = i;
        }
        int[] icons = {
                R.drawable.ic_circle_outline,
                R.drawable.ic_format_bullet_list,
                R.drawable.ic_format_table
        };
        List<IconMenu.Item> choices = new ArrayList<>();
        for (int i = 0; i < values.length; i++) {
            final InfiniteCanvasView.Background chosen = values[i];
            choices.add(new IconMenu.Item(labels[i], icons[i],
                    R.color.text_secondary, () -> {
                        canvas.setBackground(chosen);
                        if (toolPickerExpanded) collapseToolDock();
                    }));
        }
        IconMenu.showChoices(this, getString(R.string.canvas_background),
                choices, selected);
    }

    private void showShapeDialog() {
        final InfiniteCanvasView.ShapeKind[] values = {
                InfiniteCanvasView.ShapeKind.LINE,
                InfiniteCanvasView.ShapeKind.RECTANGLE,
                InfiniteCanvasView.ShapeKind.ELLIPSE,
                InfiniteCanvasView.ShapeKind.ARROW
        };
        String[] labels = {
                getString(R.string.canvas_shape_line),
                getString(R.string.canvas_shape_rectangle),
                getString(R.string.canvas_shape_ellipse),
                getString(R.string.canvas_shape_arrow)
        };
        int selected = 0;
        for (int i = 0; i < values.length; i++) {
            if (values[i] == canvas.getShapeKind()) selected = i;
        }
        int[] icons = {
                R.drawable.ic_shape_line,
                R.drawable.ic_shape_rectangle,
                R.drawable.ic_shape_ellipse,
                R.drawable.ic_shape_arrow
        };
        List<IconMenu.Item> choices = new ArrayList<>();
        for (int i = 0; i < values.length; i++) {
            final InfiniteCanvasView.ShapeKind chosen = values[i];
            choices.add(new IconMenu.Item(labels[i], icons[i],
                    R.color.text_secondary, () -> {
                        canvas.setShapeKind(chosen);
                        selectTool(InfiniteCanvasView.Tool.SHAPE);
                        if (toolPickerExpanded) collapseToolDock();
                    }));
        }
        IconMenu.showChoices(this, getString(R.string.canvas_shapes),
                choices, selected);
    }

    private void exportSvg() {
        String svg = canvas.buildSvg();
        if (svg == null || svg.isEmpty()) {
            PillNotifications.makeText(this, R.string.canvas_save_svg_failed, PillNotifications.LENGTH_SHORT).show();
            return;
        }
        pendingSvg = svg;
        Intent create = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        create.addCategory(Intent.CATEGORY_OPENABLE);
        create.setType("image/svg+xml");
        create.putExtra(Intent.EXTRA_TITLE, getString(R.string.canvas_export_name));
        create.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try {
            startActivityForResult(create, REQUEST_SAVE_SVG);
        } catch (Exception e) {
            pendingSvg = null;
            PillNotifications.makeText(this, R.string.canvas_save_svg_failed, PillNotifications.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST_SAVE_SVG) return;
        String svg = pendingSvg;
        pendingSvg = null;
        if (resultCode != RESULT_OK || data == null || data.getData() == null || svg == null) {
            return;
        }
        Uri uri = data.getData();
        boolean success = false;
        try (OutputStream out = getContentResolver().openOutputStream(uri)) {
            if (out != null) {
                out.write(svg.getBytes(StandardCharsets.UTF_8));
                out.flush();
                success = true;
            }
        } catch (Exception ignored) {
            // Report below.
        }
        PillNotifications.makeText(this, success ? R.string.canvas_save_svg_success
                : R.string.canvas_save_svg_failed, PillNotifications.LENGTH_SHORT).show();
    }

    private void scheduleSave() {
        handler.removeCallbacks(saveRunnable);
        handler.postDelayed(saveRunnable, 400L);
    }

    private void loadNote() {
        if (noteFile == null || !noteFile.isFile()) return;
        String content = NoteStore.read(noteFile);
        if (content.trim().startsWith("{")) {
            canvas.restoreState(content);
        } else {
            canvas.restoreFromSvg(content);
        }
    }

    private void saveNote() {
        handler.removeCallbacks(saveRunnable);
        if (noteFile == null) return;
        String svg = canvas.buildSvg();
        if (svg == null) return;
        try (FileOutputStream output = new FileOutputStream(noteFile)) {
            output.write(svg.getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) {
            // Autosave failures should not interrupt drawing.
        }
    }

    @Override
    protected void onPause() {
        saveNote();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        cancelToolDockAnimator();
        if (navDock != null) navDock.animate().cancel();
        handler.removeCallbacks(saveRunnable);
        super.onDestroy();
    }
}
