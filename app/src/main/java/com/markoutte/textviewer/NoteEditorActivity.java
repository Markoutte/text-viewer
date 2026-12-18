package com.markoutte.textviewer;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Typeface;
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
import android.widget.HorizontalScrollView;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;

/** First-draft WYSIWYG Markdown note editor for in-app .note files. */
public class NoteEditorActivity extends Activity {

    static final String EXTRA_NOTE_PATH = "com.markoutte.textviewer.extra.NOTE_PATH";
    static final String EXTRA_NEW_NOTE = "com.markoutte.textviewer.extra.NEW_NOTE";

    private File noteFile;
    private WebView webView;
    private IconStepSliderView headingControl;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private String pendingMarkdown = "";
    private boolean pendingDirty;
    private boolean finishing;
    private boolean destroyed;
    private boolean autoNamingEnabled;
    private boolean autoFocusEditor;
    private String lastAutoTitle;

    private final Runnable saveRunnable = new Runnable() {
        @Override
        public void run() {
            savePendingNow();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        setTheme(ThemeUtil.isNight(this) ? R.style.AppTheme_Dark : R.style.AppTheme_Light);
        super.onCreate(savedInstanceState);
        String path = getIntent() == null ? null : getIntent().getStringExtra(EXTRA_NOTE_PATH);
        autoFocusEditor = getIntent() != null
                && getIntent().getBooleanExtra(EXTRA_NEW_NOTE, false);
        File root = NoteStore.root(this);
        noteFile = path == null ? null : new File(path);
        if (noteFile == null || !NoteStore.isInside(root, noteFile)
                || !NoteStore.isNoteFile(noteFile)) {
            Toast.makeText(this, R.string.notes_open_failed, Toast.LENGTH_SHORT).show();
            finish();
            return;
        }
        setContentView(R.layout.activity_note_editor);
        ImageButton back = findViewById(R.id.note_back);
        back.setOnClickListener(v -> finishWithSave());
        webView = findViewById(R.id.note_web);
        buildFormatBar(findViewById(R.id.note_format_bar));
        pendingMarkdown = NoteStore.read(noteFile);
        lastAutoTitle = deriveTitle(pendingMarkdown);
        String currentName = NoteStore.displayName(noteFile);
        autoNamingEnabled = isUntitledDefaultName(currentName)
                || matchesAutoTitle(currentName, lastAutoTitle);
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
        webView.setBackgroundColor(getResources().getColor(R.color.background));
        webView.setVerticalScrollBarEnabled(false);
        webView.setHorizontalScrollBarEnabled(false);
        webView.setOverScrollMode(View.OVER_SCROLL_NEVER);
        webView.setFocusable(true);
        webView.setFocusableInTouchMode(true);
        webView.addJavascriptInterface(new NoteBridge(), "NoteEditor");
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                if (destroyed || view != webView) return;
                if (autoFocusEditor) focusEditor(view);
            }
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
        button.setColorFilter(getResources().getColor(R.color.text_primary));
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

    private void onFormatClicked(String command) {
        if (webView == null) return;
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
        NoteStore.write(noteFile, pendingMarkdown);
        maybeAutoRename(pendingMarkdown);
        pendingDirty = false;
    }

    private void maybeAutoRename(String markdown) {
        if (!autoNamingEnabled) return;
        String derived = deriveTitle(markdown);
        if (derived == null) {
            lastAutoTitle = null;
            return;
        }
        if (lastAutoTitle != null && derived.equals(lastAutoTitle)) return;
        File renamed = NoteStore.renameTo(noteFile, derived);
        if (renamed != null) {
            noteFile = renamed;
            lastAutoTitle = derived;
        }
    }

    private static String deriveTitle(String markdown) {
        if (markdown == null) return null;
        String[] lines = markdown.split("\r?\n");
        String heading = null;
        String firstLine = null;
        for (String line : lines) {
            String trimmed = line == null ? "" : line.trim();
            if (trimmed.isEmpty()) continue;
            if (firstLine == null) firstLine = trimmed;
            int hashes = 0;
            while (hashes < trimmed.length() && trimmed.charAt(hashes) == '#') hashes++;
            if (hashes >= 1 && hashes <= 6 && hashes < trimmed.length()
                    && Character.isWhitespace(trimmed.charAt(hashes))) {
                heading = trimmed.substring(hashes).trim();
                while (heading.endsWith("#")) {
                    heading = heading.substring(0, heading.length() - 1).trim();
                }
                break;
            }
        }
        String source = heading != null && !heading.isEmpty() ? heading : firstLine;
        if (source == null) return null;
        source = source.replaceAll("[*_`~>#]+", " ")
                .replaceAll("\\s+", " ").trim();
        if (source.isEmpty()) return null;
        if (source.length() > 50) source = source.substring(0, 50).trim();
        if (source.isEmpty()) return null;
        return NoteStore.sanitizeName(source, "Note");
    }

    private boolean isUntitledDefaultName(String name) {
        if (name == null) return false;
        String marker = getString(R.string.notes_untitled, 0);
        int digit = marker.lastIndexOf('0');
        String prefix = digit >= 0 ? marker.substring(0, digit) : marker;
        if (!name.startsWith(prefix)) return false;
        String tail = name.substring(prefix.length()).trim();
        if (tail.isEmpty()) return false;
        for (int i = 0; i < tail.length(); i++) {
            if (!Character.isDigit(tail.charAt(i))) return false;
        }
        return true;
    }

    private static boolean matchesAutoTitle(String currentName, String autoTitle) {
        if (currentName == null || autoTitle == null) return false;
        if (currentName.equals(autoTitle)) return true;
        if (!currentName.startsWith(autoTitle + " (") || !currentName.endsWith(")")) {
            return false;
        }
        String suffix = currentName.substring(autoTitle.length() + 2,
                currentName.length() - 1);
        if (suffix.isEmpty()) return false;
        for (int i = 0; i < suffix.length(); i++) {
            if (!Character.isDigit(suffix.charAt(i))) return false;
        }
        return true;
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
    }
}
