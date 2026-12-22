package com.markoutte.textviewer;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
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
    private ImageButton colorButton;
    private final Map<InfiniteCanvasView.Tool, ImageButton> toolButtons = new LinkedHashMap<>();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private int currentColor;
    private File noteFile;
    private String pendingSvg;

    private final Runnable saveRunnable = this::saveNote;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        setTheme(ThemeUtil.isNight(this) ? R.style.AppTheme_Dark : R.style.AppTheme_Light);
        super.onCreate(savedInstanceState);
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
        currentColor = getResources().getColor(R.color.text_primary);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(getResources().getColor(R.color.background));

        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(dp(4), dp(2), dp(4), dp(2));
        topBar.setBackgroundColor(getResources().getColor(R.color.background));

        ImageButton backButton = makeButton(R.drawable.ic_arrow_back, R.string.back,
                v -> finish());
        backButton.setColorFilter(color(R.color.text_primary));
        topBar.addView(backButton, new LinearLayout.LayoutParams(dp(44), dp(44)));
        undoButton = makeButton(R.drawable.ic_undo, R.string.undo, v -> canvas.undo());
        topBar.addView(undoButton, new LinearLayout.LayoutParams(dp(44), dp(44)));
        redoButton = makeButton(R.drawable.ic_redo, R.string.redo, v -> canvas.redo());
        topBar.addView(redoButton, new LinearLayout.LayoutParams(dp(44), dp(44)));
        finishVectorButton = makeButton(R.drawable.ic_canvas_done,
                R.string.canvas_finish, v -> {
                    canvas.finishVectorShape();
                    updateVectorFinish();
                });
        finishVectorButton.setColorFilter(color(R.color.accent));
        finishVectorButton.setVisibility(View.GONE);
        topBar.addView(finishVectorButton, new LinearLayout.LayoutParams(dp(44), dp(44)));
        View spacer = new View(this);
        topBar.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));
        ImageButton backgroundButton = makeButton(R.drawable.ic_canvas_background,
                R.string.canvas_background, v -> showBackgroundDialog());
        backgroundButton.setColorFilter(color(R.color.text_secondary));
        topBar.addView(backgroundButton, new LinearLayout.LayoutParams(dp(44), dp(44)));
        colorButton = makeButton(R.drawable.ic_palette, R.string.canvas_color,
                v -> showColorDialog());
        colorButton.setColorFilter(currentColor);
        topBar.addView(colorButton, new LinearLayout.LayoutParams(dp(44), dp(44)));
        ImageButton exportButton = makeButton(R.drawable.ic_export, R.string.canvas_save_svg,
                v -> exportSvg());
        exportButton.setColorFilter(color(R.color.text_secondary));
        topBar.addView(exportButton, new LinearLayout.LayoutParams(dp(44), dp(44)));
        root.addView(topBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(48)));

        View topDivider = new View(this);
        topDivider.setBackgroundColor(color(R.color.divider));
        root.addView(topDivider, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 1));

        canvas = new InfiniteCanvasView(this);
        canvas.setListener(this);
        canvas.setColor(currentColor);
        root.addView(canvas, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        View bottomDivider = new View(this);
        bottomDivider.setBackgroundColor(color(R.color.divider));
        root.addView(bottomDivider, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 1));

        LinearLayout bottomBar = new LinearLayout(this);
        bottomBar.setOrientation(LinearLayout.HORIZONTAL);
        bottomBar.setGravity(Gravity.CENTER_VERTICAL);
        bottomBar.setBackgroundColor(getResources().getColor(R.color.background));
        addToolButton(bottomBar, InfiniteCanvasView.Tool.PAN, R.drawable.ic_canvas_pan,
                R.string.canvas_pan, v -> selectTool(InfiniteCanvasView.Tool.PAN));
        addToolButton(bottomBar, InfiniteCanvasView.Tool.PEN, R.drawable.ic_canvas_pen,
                R.string.canvas_pen, v -> selectTool(InfiniteCanvasView.Tool.PEN));
        addToolButton(bottomBar, InfiniteCanvasView.Tool.PENCIL, R.drawable.ic_edit,
                R.string.canvas_pencil, v -> selectTool(InfiniteCanvasView.Tool.PENCIL));
        addToolButton(bottomBar, InfiniteCanvasView.Tool.HIGHLIGHTER,
                R.drawable.ic_canvas_highlighter, R.string.canvas_highlighter,
                v -> selectTool(InfiniteCanvasView.Tool.HIGHLIGHTER));
        addToolButton(bottomBar, InfiniteCanvasView.Tool.ERASER,
                R.drawable.ic_canvas_eraser, R.string.canvas_eraser,
                v -> selectTool(InfiniteCanvasView.Tool.ERASER));
        addToolButton(bottomBar, InfiniteCanvasView.Tool.SHAPE, R.drawable.ic_canvas_shapes,
                R.string.canvas_shapes, v -> showShapeDialog());
        addToolButton(bottomBar, InfiniteCanvasView.Tool.VECTOR, R.drawable.ic_canvas_vector,
                R.string.canvas_vector, v -> selectTool(InfiniteCanvasView.Tool.VECTOR));
        addToolButton(bottomBar, InfiniteCanvasView.Tool.TEXT, R.drawable.ic_canvas_text,
                R.string.canvas_text, v -> selectTool(InfiniteCanvasView.Tool.TEXT));
        root.addView(bottomBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(56)));

        setContentView(root);
        loadNote();
        selectTool(InfiniteCanvasView.Tool.PEN);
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

    private void addToolButton(LinearLayout bar, InfiniteCanvasView.Tool tool,
                               int iconRes, int descriptionRes,
                               View.OnClickListener listener) {
        ImageButton button = makeButton(iconRes, descriptionRes, listener);
        toolButtons.put(tool, button);
        bar.addView(button, new LinearLayout.LayoutParams(0, dp(52), 1f));
    }

    private void selectTool(InfiniteCanvasView.Tool tool) {
        canvas.setTool(tool);
        for (Map.Entry<InfiniteCanvasView.Tool, ImageButton> entry : toolButtons.entrySet()) {
            boolean active = entry.getKey() == tool;
            entry.getValue().setColorFilter(color(active
                    ? R.color.accent : R.color.text_secondary));
            entry.getValue().setAlpha(active ? 1f : 0.8f);
        }
        updateVectorFinish();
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
                    R.color.text_secondary, () -> canvas.setBackground(chosen)));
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
                    }));
        }
        IconMenu.showChoices(this, getString(R.string.canvas_shapes),
                choices, selected);
    }

    private void showColorDialog() {
        final int[] colors = {
                color(R.color.text_primary),
                0xFFE53935,
                0xFF1E88E5,
                0xFF43A047,
                0xFFFB8C00,
                0xFF8E24AA
        };
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER);
        row.setPadding(dp(16), dp(18), dp(16), dp(18));
        final AlertDialog[] holder = new AlertDialog[1];
        for (final int swatchColor : colors) {
            View swatch = new View(this);
            GradientDrawable shape = new GradientDrawable();
            shape.setShape(GradientDrawable.OVAL);
            shape.setColor(swatchColor);
            shape.setStroke(dp(1), color(R.color.divider));
            swatch.setBackground(shape);
            swatch.setClickable(true);
            swatch.setOnClickListener(v -> {
                currentColor = swatchColor;
                canvas.setColor(swatchColor);
                colorButton.setColorFilter(swatchColor);
                if (holder[0] != null) holder[0].dismiss();
            });
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(40), dp(40));
            params.leftMargin = dp(4);
            params.rightMargin = dp(4);
            row.addView(swatch, params);
        }
        holder[0] = new AlertDialog.Builder(this)
                .setTitle(R.string.canvas_color)
                .setView(row)
                .setNegativeButton(android.R.string.cancel, null)
                .show();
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
        handler.removeCallbacks(saveRunnable);
        super.onDestroy();
    }
}
