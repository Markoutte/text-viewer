package com.markoutte.textviewer;

import android.app.Activity;
import android.app.AlertDialog;
import android.text.Editable;
import android.text.InputType;
import android.text.Selection;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import java.util.Locale;

/** Markdown formatting toolbar and source-editing operations. */
final class MarkdownToolbarController {

    interface Host {
        boolean canFormat();
        boolean canShowToolbar();
        void ensureEditorInitialized();
        EditText editor();
        int dp(int value);
        int color(int resourceId);
    }

    private final Activity activity;
    private final Host host;
    private View toolbar;
    private IconStepSliderView headingControl;
    private boolean shown;

    MarkdownToolbarController(Activity activity, Host host) {
        this.activity = activity;
        this.host = host;
    }

    void attach() {
        toolbar = activity.findViewById(R.id.viewer_markdown_toolbar);
        buildFormatBar(activity.findViewById(R.id.viewer_markdown_format_bar));
    }

    boolean isShown() {
        return shown;
    }

    void setVisible(boolean visible) {
        if (shown == visible) return;
        shown = visible;
        if (toolbar != null) {
            toolbar.setVisibility(visible ? View.VISIBLE : View.GONE);
        }
        if (visible) syncHeadingFromCursor();
    }

    boolean containsTouchAt(float y) {
        if (toolbar == null || toolbar.getVisibility() != View.VISIBLE) return false;
        float top = toolbar.getTop() + toolbar.getTranslationY();
        return y >= top;
    }

    private void buildFormatBar(LinearLayout bar) {
        if (bar == null) return;
        addFormatButton(bar, R.drawable.ic_format_bold, R.string.note_bold,
                () -> applyInline("**"));
        addFormatButton(bar, R.drawable.ic_format_italic, R.string.note_italic,
                () -> applyInline("*"));
        addFormatButton(bar, R.drawable.ic_format_text_color, R.string.note_text_color,
                () -> showColorDialog(R.string.note_text_color, "color"));
        addFormatButton(bar, R.drawable.ic_format_background_color,
                R.string.note_background_color,
                () -> showColorDialog(R.string.note_background_color, "background-color"));
        addHeadingControl(bar);
        addFormatButton(bar, R.drawable.ic_format_bullet_list,
                R.string.note_bullet_list, () -> applyLineStyle("bullet"));
        addFormatButton(bar, R.drawable.ic_format_numbered_list,
                R.string.note_numbered_list, () -> applyLineStyle("numbered"));
        addFormatButton(bar, R.drawable.ic_format_quote, R.string.note_quote,
                () -> applyLineStyle("quote"));
        addFormatButton(bar, R.drawable.ic_format_code, R.string.note_code,
                this::applyCodeBlock);
        addFormatButton(bar, R.drawable.ic_format_todo, R.string.note_todo,
                () -> applyLineStyle("todo"));
        addFormatButton(bar, R.drawable.ic_format_table, R.string.note_table,
                this::applyTable);
        addFormatButton(bar, R.drawable.ic_format_link, R.string.note_link,
                this::showLinkDialog);
    }

    private void addHeadingControl(LinearLayout bar) {
        IconStepSliderView control = new IconStepSliderView(activity);
        control.setRange(0, 6, 1);
        control.setValue(0);
        control.setAcceleratingRepeat(true);
        control.setOnValueChangeListener(level -> {
            updateHeadingControl(level);
            applyHeading(level);
        });
        bar.addView(control, new LinearLayout.LayoutParams(host.dp(54), host.dp(40)));
        headingControl = control;
        updateHeadingControl(0);
    }

    private void updateHeadingControl(int level) {
        if (headingControl == null) return;
        level = Math.max(0, Math.min(6, level));
        headingControl.setValue(level);
        headingControl.setTextLabel(level == 0 ? "P" : "H" + level);
        headingControl.setContentDescription(level == 0
                ? activity.getString(R.string.note_paragraph)
                : activity.getString(R.string.note_heading_level, level));
    }

    private void addFormatButton(LinearLayout bar, int iconRes,
                                 int descriptionRes, Runnable action) {
        ImageButton button = new ImageButton(activity);
        button.setImageResource(iconRes);
        button.setColorFilter(host.color(R.color.text_primary));
        button.setScaleType(ImageView.ScaleType.FIT_CENTER);
        int padding = host.dp(9);
        button.setPadding(padding, padding, padding, padding);
        button.setContentDescription(activity.getString(descriptionRes));
        TypedValue ripple = new TypedValue();
        if (activity.getTheme().resolveAttribute(
                android.R.attr.selectableItemBackgroundBorderless, ripple, true)) {
            button.setBackgroundResource(ripple.resourceId);
        }
        button.setFocusable(false);
        button.setClickable(true);
        button.setOnClickListener(v -> action.run());
        bar.addView(button, new LinearLayout.LayoutParams(host.dp(42), host.dp(40)));
    }

    private boolean canFormat() {
        return host.canFormat();
    }

    private int[] selection(Editable text) {
        int length = text.length();
        EditText editor = host.editor();
        int start = editor.getSelectionStart();
        int end = editor.getSelectionEnd();
        if (start < 0) start = length;
        if (end < 0) end = length;
        start = Math.max(0, Math.min(length, start));
        end = Math.max(0, Math.min(length, end));
        if (start > end) {
            int swap = start;
            start = end;
            end = swap;
        }
        return new int[]{start, end};
    }

    private void applyEdit(MarkdownSourceFormatter.Edit edit) {
        if (edit == null || !canFormat()) return;
        host.ensureEditorInitialized();
        EditText editor = host.editor();
        Editable text = editor.getText();
        int length = text.length();
        int replaceStart = Math.max(0, Math.min(length, edit.replaceStart));
        int replaceEnd = Math.max(replaceStart, Math.min(length, edit.replaceEnd));
        text.replace(replaceStart, replaceEnd, edit.replacement);
        int newLength = text.length();
        int selectionStart = Math.max(0, Math.min(newLength, edit.selectionStart));
        int selectionEnd = Math.max(0, Math.min(newLength, edit.selectionEnd));
        Selection.setSelection(text, selectionStart, selectionEnd);
        if (!editor.hasFocus()) editor.requestFocus();
        syncHeadingFromCursor();
    }

    private void applyInline(String marker) {
        if (!canFormat()) return;
        Editable text = host.editor().getText();
        int[] selection = selection(text);
        applyEdit(MarkdownSourceFormatter.inline(
                text.toString(), selection[0], selection[1], marker));
    }

    boolean handleEditorEnter() {
        EditText editor = host.editor();
        if (!canFormat() || editor == null) return false;
        Editable text = editor.getText();
        if (text == null) return false;
        int start = editor.getSelectionStart();
        int end = editor.getSelectionEnd();
        if (start < 0 || end < 0 || start != end) return false;
        MarkdownSourceFormatter.Edit edit =
                MarkdownSourceFormatter.enterTaskLine(text.toString(), start);
        if (edit == null) return false;
        applyEdit(edit);
        return true;
    }

    private void applyHeading(int level) {
        if (!canFormat()) return;
        Editable text = host.editor().getText();
        int[] selection = selection(text);
        applyEdit(MarkdownSourceFormatter.heading(
                text.toString(), selection[0], selection[1], level));
    }

    private void applyLineStyle(String kind) {
        if (!canFormat()) return;
        Editable text = host.editor().getText();
        int[] selection = selection(text);
        applyEdit(MarkdownSourceFormatter.lineStyle(
                text.toString(), selection[0], selection[1], kind));
    }

    private void applyCodeBlock() {
        if (!canFormat()) return;
        Editable text = host.editor().getText();
        int[] selection = selection(text);
        applyEdit(MarkdownSourceFormatter.codeBlock(
                text.toString(), selection[0], selection[1]));
    }

    private void applyTable() {
        if (!canFormat()) return;
        Editable text = host.editor().getText();
        int[] selection = selection(text);
        applyEdit(MarkdownSourceFormatter.table(
                text.toString(), selection[0], selection[1]));
    }

    private void showColorDialog(int titleRes, String property) {
        if (!canFormat()) return;
        final int[] savedSelection = selection(host.editor().getText());
        ColorPaletteView palette = new ColorPaletteView(activity);
        FrameLayout wrapper = new FrameLayout(activity);
        int padding = host.dp(16);
        wrapper.setPadding(padding, padding, padding, padding);
        int size = host.dp(220);
        wrapper.addView(palette, new FrameLayout.LayoutParams(size, size));
        final AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle(titleRes)
                .setView(wrapper)
                .setNeutralButton(R.string.note_color_default,
                        (ignored, which) -> applyColor(savedSelection, property, null))
                .setNegativeButton(android.R.string.cancel, null)
                .create();
        palette.setOnColorSelectedListener(color -> {
            dialog.dismiss();
            applyColor(savedSelection, property, cssColor(color));
        });
        dialog.show();
    }

    private void applyColor(int[] savedSelection, String property, String color) {
        if (!canFormat()) return;
        Editable text = host.editor().getText();
        applyEdit(MarkdownSourceFormatter.inlineStyle(
                text.toString(), savedSelection[0], savedSelection[1], property, color));
    }

    private static String cssColor(int color) {
        return String.format(Locale.US, "#%06X", color & 0xFFFFFF);
    }

    private void showLinkDialog() {
        if (!canFormat()) return;
        Editable text = host.editor().getText();
        final int[] selection = selection(text);
        final EditText input = new EditText(activity);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_VARIATION_URI);
        input.setHint("https://");
        FrameLayout wrapper = new FrameLayout(activity);
        int pad = host.dp(20);
        wrapper.setPadding(pad, host.dp(6), pad, 0);
        wrapper.addView(input, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        new AlertDialog.Builder(activity)
                .setTitle(R.string.note_link)
                .setView(wrapper)
                .setPositiveButton(android.R.string.ok, (dialog, which) -> {
                    String url = input.getText() == null
                            ? "" : input.getText().toString().trim();
                    if (url.isEmpty() || !canFormat()) return;
                    Editable current = host.editor().getText();
                    applyEdit(MarkdownSourceFormatter.link(
                            current.toString(), selection[0], selection[1], url));
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    void syncHeadingFromCursor() {
        EditText editor = host.editor();
        if (!shown || headingControl == null || editor == null
                || editor.getText() == null) {
            return;
        }
        int offset = editor.getSelectionStart();
        if (offset < 0) offset = 0;
        int level = MarkdownSourceFormatter.headingLevelAt(
                editor.getText().toString(), offset);
        updateHeadingControl(level);
    }
}
