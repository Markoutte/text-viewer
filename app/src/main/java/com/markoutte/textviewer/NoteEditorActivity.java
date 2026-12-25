package com.markoutte.textviewer;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.Locale;

/** First-draft WYSIWYG Markdown note editor for in-app .note files. */
public class NoteEditorActivity extends Activity {

    static final String EXTRA_NOTE_PATH = "com.markoutte.textviewer.extra.NOTE_PATH";
    static final String EXTRA_NEW_NOTE = "com.markoutte.textviewer.extra.NEW_NOTE";

    private File noteFile;
    private ObservableWebView webView;
    private IconStepSliderView headingControl;
    private ImageButton undoButton;
    private ImageButton redoButton;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private String pendingMarkdown = "";
    private boolean pendingDirty;
    private boolean finishing;
    private boolean destroyed;
    private boolean autoFocusEditor;
    private boolean lastCanUndo;
    private boolean lastCanRedo;

    private final Runnable saveRunnable = new Runnable() {
        @Override
        public void run() {
            savePendingNow();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        AppLog.init(getApplicationContext());
        setTheme(ThemeUtil.isNight(this) ? R.style.AppTheme_Dark : R.style.AppTheme_Light);
        super.onCreate(savedInstanceState);
        String path = getIntent() == null ? null : getIntent().getStringExtra(EXTRA_NOTE_PATH);
        autoFocusEditor = getIntent() != null
                && getIntent().getBooleanExtra(EXTRA_NEW_NOTE, false);
        File root = NoteStore.root(this);
        noteFile = path == null ? null : new File(path);
        if (noteFile == null || !NoteStore.isInside(root, noteFile)
                || !NoteStore.isNoteFile(noteFile)) {
            PillNotifications.makeText(this, R.string.notes_open_failed, PillNotifications.LENGTH_SHORT).show();
            finish();
            return;
        }
        setContentView(R.layout.activity_note_editor);
        ImageButton back = findViewById(R.id.note_back);
        back.setOnClickListener(v -> finishWithSave());
        undoButton = findViewById(R.id.note_undo);
        redoButton = findViewById(R.id.note_redo);
        undoButton.setOnClickListener(v -> runJs(
                "window.noteUndo && window.noteUndo()"));
        redoButton.setOnClickListener(v -> runJs(
                "window.noteRedo && window.noteRedo()"));
        updateHistoryButtons(false, false);
        webView = findViewById(R.id.note_web);
        buildFormatBar(findViewById(R.id.note_format_bar));
        pendingMarkdown = NoteStore.read(noteFile);
        AppLog.log("NOTE", "open path=" + noteFile.getName()
                + " len=" + (pendingMarkdown == null ? 0 : pendingMarkdown.length())
                + " new=" + autoFocusEditor);
        setupWebView();
        String html = PreviewHtml.noteEditor(pendingMarkdown, ThemeUtil.isNight(this),
                getString(R.string.note_placeholder));
        webView.loadDataWithBaseURL("file:///android_asset/", html,
                "text/html", "UTF-8", null);
    }

    private void setupWebView() {
        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(true);
        settings.setAllowContentAccess(false);
        settings.setAllowFileAccessFromFileURLs(false);
        settings.setAllowUniversalAccessFromFileURLs(false);
        settings.setBlockNetworkLoads(true);
        settings.setBlockNetworkImage(true);
        settings.setSupportZoom(false);
        settings.setBuiltInZoomControls(false);
        settings.setMediaPlaybackRequiresUserGesture(true);
        settings.setCacheMode(WebSettings.LOAD_NO_CACHE);
        webView.setBackgroundColor(getColor(R.color.background));
        webView.setVerticalScrollBarEnabled(false);
        webView.setHorizontalScrollBarEnabled(false);
        webView.setOverScrollMode(View.OVER_SCROLL_NEVER);
        webView.setFocusable(true);
        webView.setFocusableInTouchMode(true);
        webView.addJavascriptInterface(new NoteBridge(), "NoteEditor");
        webView.setSelectionTranslationEnabled(true);
        webView.setOnSelectionTranslationListener((view, mode) ->
                requestTranslation(view, mode));
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                if (destroyed || view != webView) return;
                AppLog.log("NOTE", "pageFinished path=" + (noteFile == null ? "" : noteFile.getName()));
                if (autoFocusEditor) focusEditor(view);
            }

            @Override
            public void onReceivedError(WebView view, int errorCode,
                                        String description, String failingUrl) {
                AppLog.log("NOTE", "pageError code=" + errorCode
                        + " description=" + description + " url=" + failingUrl);
            }
        });
    }

    private void requestTranslation(final ObservableWebView view, final android.view.ActionMode mode) {
        if (view == null) {
            if (mode != null) mode.finish();
            return;
        }
        view.evaluateJavascript(
                "window.noteCaptureSelection ? window.noteCaptureSelection() : ''",
                value -> {
                    String selected = decodeJsString(value);
                    if (mode != null) mode.finish();
                    if (destroyed || selected == null || selected.trim().isEmpty()) return;
                    LocalTranslation.start(this, selected, translated -> {
                        if (destroyed || webView == null) return;
                        webView.evaluateJavascript(
                                "window.noteReplaceSelection && window.noteReplaceSelection("
                                        + JSONObject.quote(translated) + ")", null);
                    });
                });
    }

    private void focusEditor(WebView view) {
        view.requestFocus();
        view.evaluateJavascript(
                "window.noteFocus ? window.noteFocus() : "
                        + "(function(){var c=document.getElementById('note-content');"
                        + " if(c) c.focus();})()", null);
        view.postDelayed(() -> {
            if (destroyed || webView == null) return;
            webView.requestFocus();
            InputMethodManager imm = (InputMethodManager) getSystemService(
                    INPUT_METHOD_SERVICE);
            if (imm != null) {
                imm.showSoftInput(webView, InputMethodManager.SHOW_IMPLICIT);
            }
        }, 150L);
    }

    private void buildFormatBar(LinearLayout bar) {
        if (bar == null) return;
        addFormatButton(bar, R.drawable.ic_format_bold, R.string.note_bold, "bold");
        addFormatButton(bar, R.drawable.ic_format_italic, R.string.note_italic, "italic");
        addColorButton(bar, R.drawable.ic_format_text_color, R.string.note_text_color, "color");
        addColorButton(bar, R.drawable.ic_format_background_color,
                R.string.note_background_color, "background-color");
        addHeadingControl(bar);
        addFormatButton(bar, R.drawable.ic_format_bullet_list,
                R.string.note_bullet_list, "ul");
        addFormatButton(bar, R.drawable.ic_format_numbered_list,
                R.string.note_numbered_list, "ol");
        addFormatButton(bar, R.drawable.ic_format_quote, R.string.note_quote, "quote");
        addFormatButton(bar, R.drawable.ic_format_code, R.string.note_code, "code");
        addFormatButton(bar, R.drawable.ic_format_todo, R.string.note_todo, "todo");
        addFormatButton(bar, R.drawable.ic_format_table, R.string.note_table, "table");
        addFormatButton(bar, R.drawable.ic_format_link, R.string.note_link, "link");
    }

    private void addHeadingControl(LinearLayout bar) {
        final IconStepSliderView control = new IconStepSliderView(this);
        control.setRange(0, 6, 1);
        control.setValue(0);
        control.setAcceleratingRepeat(true);
        control.setOnValueChangeListener(level -> {
            updateHeadingControl(level);
            runJs("window.noteSetHeading && window.noteSetHeading(" + level + ")");
        });
        bar.addView(control, new LinearLayout.LayoutParams(dp(54), dp(40)));
        headingControl = control;
        updateHeadingControl(0);
    }

    private void updateHeadingControl(int level) {
        if (headingControl == null) return;
        level = Math.max(0, Math.min(6, level));
        headingControl.setValue(level);
        headingControl.setTextLabel(level == 0 ? "P" : "H" + level);
        headingControl.setContentDescription(level == 0
                ? getString(R.string.note_paragraph)
                : getString(R.string.note_heading_level, level));
    }

    private void addFormatButton(LinearLayout bar, int iconRes, int descriptionRes,
                                 String command) {
        ImageButton button = new ImageButton(this);
        button.setImageResource(iconRes);
        button.setColorFilter(getColor(R.color.text_primary));
        button.setScaleType(ImageView.ScaleType.FIT_CENTER);
        int padding = dp(9);
        button.setPadding(padding, padding, padding, padding);
        button.setContentDescription(getString(descriptionRes));
        TypedValue ripple = new TypedValue();
        if (getTheme().resolveAttribute(android.R.attr.selectableItemBackgroundBorderless,
                ripple, true)) {
            button.setBackgroundResource(ripple.resourceId);
        }
        button.setClickable(true);
        button.setFocusable(true);
        button.setOnClickListener(v -> onFormatClicked(command));
        bar.addView(button, new LinearLayout.LayoutParams(dp(42), dp(40)));
    }

    private void addColorButton(LinearLayout bar, int iconRes, int descriptionRes,
                                String property) {
        ImageButton button = new ImageButton(this);
        button.setImageResource(iconRes);
        button.setColorFilter(getColor(R.color.text_primary));
        button.setScaleType(ImageView.ScaleType.FIT_CENTER);
        int padding = dp(9);
        button.setPadding(padding, padding, padding, padding);
        button.setContentDescription(getString(descriptionRes));
        TypedValue ripple = new TypedValue();
        if (getTheme().resolveAttribute(android.R.attr.selectableItemBackgroundBorderless,
                ripple, true)) {
            button.setBackgroundResource(ripple.resourceId);
        }
        button.setClickable(true);
        button.setFocusable(true);
        button.setOnClickListener(v -> showColorDialog(descriptionRes, property));
        bar.addView(button, new LinearLayout.LayoutParams(dp(42), dp(40)));
    }

    private void showColorDialog(int titleRes, String property) {
        if (webView == null) return;
        ColorPaletteView palette = new ColorPaletteView(this);
        FrameLayout wrapper = new FrameLayout(this);
        int padding = dp(16);
        wrapper.setPadding(padding, padding, padding, padding);
        int size = dp(220);
        wrapper.addView(palette, new FrameLayout.LayoutParams(size, size));
        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(titleRes)
                .setView(wrapper)
                .setNeutralButton(R.string.note_color_default,
                        (ignored, which) -> applyColor(property, null))
                .setNegativeButton(android.R.string.cancel, null)
                .create();
        palette.setOnColorSelectedListener(color -> {
            dialog.dismiss();
            applyColor(property, String.format(Locale.US, "#%06X", color & 0xFFFFFF));
        });
        dialog.show();
    }

    private void applyColor(String property, String color) {
        if (webView == null) return;
        AppLog.log("NOTE", "color apply property=" + property
                + " color=" + (color == null ? "default" : color));
        runJs("window.noteSetColor && window.noteSetColor("
                + JSONObject.quote(property) + ","
                + (color == null ? "null" : JSONObject.quote(color)) + ")");
    }

    private void onFormatClicked(String command) {
        if (webView == null) return;
        AppLog.log("NOTE", "format click command=" + command);
        if ("link".equals(command)) {
            showLinkDialog();
            return;
        }
        runJs("window.noteFormat && window.noteFormat(" + JSONObject.quote(command) + ")");
    }

    private void showLinkDialog() {
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_VARIATION_URI);
        input.setHint("https://");
        FrameLayout wrapper = new FrameLayout(this);
        int pad = dp(20);
        wrapper.setPadding(pad, dp(6), pad, 0);
        wrapper.addView(input, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        new AlertDialog.Builder(this)
                .setTitle(R.string.note_link)
                .setView(wrapper)
                .setPositiveButton(android.R.string.ok, (dialog, which) -> {
                    String url = input.getText() == null ? "" : input.getText().toString().trim();
                    if (!url.isEmpty()) {
                        runJs("window.noteInsertLink && window.noteInsertLink("
                                + JSONObject.quote(url) + ")");
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void runJs(String script) {
        if (webView == null) return;
        webView.requestFocus();
        webView.evaluateJavascript(script, null);
    }

    private void updateHistoryButtons(boolean canUndo, boolean canRedo) {
        if (canUndo != lastCanUndo || canRedo != lastCanRedo) {
            lastCanUndo = canUndo;
            lastCanRedo = canRedo;
            AppLog.log("NOTE", "history canUndo=" + canUndo + " canRedo=" + canRedo);
        }
        if (undoButton != null) {
            undoButton.setEnabled(canUndo);
            undoButton.setAlpha(canUndo ? 1f : 0.35f);
        }
        if (redoButton != null) {
            redoButton.setEnabled(canRedo);
            redoButton.setAlpha(canRedo ? 1f : 0.35f);
        }
    }

    private void scheduleSave() {
        handler.removeCallbacks(saveRunnable);
        handler.postDelayed(saveRunnable, 280L);
    }

    private void savePendingNow() {
        handler.removeCallbacks(saveRunnable);
        if (noteFile == null || !pendingDirty) return;
        persistMarkdown(pendingMarkdown);
    }

    private void persistMarkdown(String markdown) {
        if (noteFile == null) return;
        pendingMarkdown = markdown == null ? "" : markdown;
        AppLog.log("NOTE", "save len=" + pendingMarkdown.length()
                + " path=" + noteFile.getName());
        NoteStore.write(noteFile, pendingMarkdown);
        pendingDirty = false;
    }

    private void finishWithSave() {
        if (finishing) return;
        finishing = true;
        savePendingNow();
        if (webView == null || destroyed) {
            deleteNoteIfEmpty();
            finish();
            return;
        }
        final boolean[] finished = {false};
        Runnable finishNow = () -> {
            if (finished[0]) return;
            finished[0] = true;
            if (!destroyed) finish();
        };
        webView.evaluateJavascript(
                "window.noteGetMarkdown ? window.noteGetMarkdown() : ''",
                value -> {
                    if (finished[0]) return;
                    String markdown = decodeJsString(value);
                    if (markdown != null && noteFile != null) {
                        if (markdown.trim().isEmpty()) {
                            deleteEmptyNote();
                        } else {
                            persistMarkdown(markdown);
                        }
                    } else {
                        deleteNoteIfEmpty();
                    }
                    finishNow.run();
                });
        handler.postDelayed(() -> {
            if (finished[0]) return;
            deleteNoteIfEmpty();
            finishNow.run();
        }, 350L);
    }

    private void deleteNoteIfEmpty() {
        if (noteFile == null) return;
        if (pendingMarkdown != null && pendingMarkdown.trim().isEmpty()) {
            deleteEmptyNote();
        }
    }

    private void deleteEmptyNote() {
        if (noteFile != null) NoteStore.delete(noteFile);
        noteFile = null;
        pendingMarkdown = "";
        pendingDirty = false;
    }

    private static String decodeJsString(String raw) {
        if (raw == null || "null".equals(raw)) return null;
        try {
            JSONArray array = new JSONArray("[" + raw + "]");
            return array.optString(0, "");
        } catch (Exception ignored) {
            return raw;
        }
    }

    @Override
    public void onBackPressed() {
        finishWithSave();
    }

    @Override
    protected void onPause() {
        AppLog.log("NOTE", "onPause dirty=" + pendingDirty);
        if (webView != null) {
            webView.evaluateJavascript("window.noteFlush && window.noteFlush()", null);
        }
        savePendingNow();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        handler.removeCallbacksAndMessages(null);
        if (webView != null) {
            webView.removeJavascriptInterface("NoteEditor");
            if (webView.getParent() instanceof ViewGroup) {
                ((ViewGroup) webView.getParent()).removeView(webView);
            }
            webView.destroy();
            webView = null;
        }
        super.onDestroy();
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private final class NoteBridge {
        @JavascriptInterface
        public void logEvent(final String name, final String detail) {
            AppLog.log("NOTEJS/" + (name == null || name.isEmpty() ? "event" : name),
                    detail == null ? "" : detail);
        }

        @JavascriptInterface
        public void onContentChanged(final String markdown) {
            runOnUiThread(() -> {
                if (destroyed || finishing) return;
                pendingMarkdown = markdown == null ? "" : markdown;
                pendingDirty = true;
                scheduleSave();
            });
        }

        @JavascriptInterface
        public void onHeadingLevelChanged(final int level) {
            runOnUiThread(() -> {
                if (destroyed || finishing) return;
                updateHeadingControl(level);
            });
        }

        @JavascriptInterface
        public void onHistoryChanged(final boolean canUndo, final boolean canRedo) {
            runOnUiThread(() -> {
                if (destroyed) return;
                updateHistoryButtons(canUndo, canRedo);
            });
        }

        @JavascriptInterface
        public void copyText(final String text) {
            runOnUiThread(() -> {
                ClipboardManager clipboard = (ClipboardManager) getSystemService(
                        Context.CLIPBOARD_SERVICE);
                if (clipboard != null) {
                    clipboard.setPrimaryClip(ClipData.newPlainText(
                            getString(R.string.note_copied), text == null ? "" : text));
                    PillNotifications.makeText(NoteEditorActivity.this, R.string.note_copied,
                            PillNotifications.LENGTH_SHORT).show();
                }
            });
        }
    }
}
