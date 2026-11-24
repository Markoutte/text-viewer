package com.markoutte.textviewer;

import android.app.ActionBar;
import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.HorizontalScrollView;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/** Full screen text reader. Also the entry point for ACTION_VIEW / ACTION_SEND intents. */
public class ViewerActivity extends Activity {

    public static final String EXTRA_NAME = "com.markoutte.textviewer.extra.NAME";
    public static final String EXTRA_CACHE = "com.markoutte.textviewer.extra.CACHE";
    public static final String EXTRA_ID = "com.markoutte.textviewer.extra.ID";

    private static final String PREFS = "viewer_settings";
    private static final String KEY_FONT_SIZE = "font_size";
    private static final String KEY_WRAP = "wrap";
    private static final String KEY_SYNTAX = "syntax_highlighting";
    private static final int DEFAULT_FONT_SIZE = 14;
    private static final int MIN_FONT_SIZE = 9;
    private static final int MAX_FONT_SIZE = 32;

    private TextView contentView;
    private TextView banner;
    private TextView errorText;
    private ScrollView verticalScroll;
    private HorizontalScrollView horizontalScroll;
    private ProgressBar progress;
    private View errorBox;
    private Button retryButton;

    private String displayName;
    private String cacheFileName;
    private String entryId;
    private Uri uri;
    private TextLoader.Result loaded;
    private int fontSize;
    private boolean wrap;
    private boolean syntaxEnabled;
    private SyntaxHighlighter.Language language = SyntaxHighlighter.Language.PLAIN;
    private CharSequence highlightedText;
    private SyntaxHighlighter.Palette palette;
    private volatile boolean destroyed;
    private int loadToken;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        setTheme(ThemeUtil.isNight(this) ? R.style.AppTheme_Dark : R.style.AppTheme_Light);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_viewer);

        ActionBar actionBar = getActionBar();
        if (actionBar != null) {
            actionBar.setDisplayHomeAsUpEnabled(true);
            actionBar.setTitle(R.string.app_name);
        }

        contentView = findViewById(R.id.viewer_text);
        contentView.setSaveEnabled(false);
        banner = findViewById(R.id.viewer_banner);
        errorText = findViewById(R.id.viewer_error_text);
        verticalScroll = findViewById(R.id.viewer_scroll);
        horizontalScroll = findViewById(R.id.viewer_hscroll);
        progress = findViewById(R.id.viewer_progress);
        errorBox = findViewById(R.id.viewer_error_box);
        retryButton = findViewById(R.id.viewer_retry);
        retryButton.setOnClickListener(v -> loadFile());

        SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        fontSize = prefs.getInt(KEY_FONT_SIZE, DEFAULT_FONT_SIZE);
        wrap = prefs.getBoolean(KEY_WRAP, true);
        syntaxEnabled = prefs.getBoolean(KEY_SYNTAX, true);
        palette = new SyntaxHighlighter.Palette(
                color(R.color.syntax_keyword),
                color(R.color.syntax_string),
                color(R.color.syntax_comment),
                color(R.color.syntax_number),
                color(R.color.syntax_function),
                color(R.color.syntax_annotation));
        applyFontSize();
        applyWrap();

        handleIntent(getIntent());
    }

    private void handleIntent(Intent intent) {
        if (intent == null) {
            showError(getString(R.string.error_no_file));
            return;
        }

        String action = intent.getAction();
        if (Intent.ACTION_SEND.equals(action)
                && intent.getType() != null
                && intent.getType().startsWith("text/")) {
            String text = intent.getStringExtra(Intent.EXTRA_TEXT);
            Uri stream = getStreamExtra(intent);
            if (text != null) {
                String subject = intent.getStringExtra(Intent.EXTRA_SUBJECT);
                displayName = subject != null && !subject.trim().isEmpty()
                        ? subject.trim() : getString(R.string.shared_text);
                TextLoader.Result result = TextLoader.fromSharedText(text);
                bindWithHighlighting(result);
                try {
                    RecentStore.add(this, null, displayName, result, null);
                } catch (Exception ignored) {
                    // recents are best effort
                }
                return;
            }
            if (stream != null) {
                uri = stream;
            }
        }

        displayName = intent.getStringExtra(EXTRA_NAME);
        cacheFileName = intent.getStringExtra(EXTRA_CACHE);
        entryId = intent.getStringExtra(EXTRA_ID);
        if (uri == null) {
            uri = intent.getData();
        }
        if (uri == null) {
            if (cacheFileName != null) {
                loadFile();
                return;
            }
            if (intent.hasExtra(Intent.EXTRA_TEXT)) {
                TextLoader.Result result =
                        TextLoader.fromSharedText(intent.getStringExtra(Intent.EXTRA_TEXT));
                displayName = getString(R.string.shared_text);
                bindWithHighlighting(result);
                return;
            }
            showError(getString(R.string.error_no_file));
            return;
        }

        if (displayName == null || displayName.trim().isEmpty()) {
            displayName = Util.queryDisplayName(this, uri);
        }
        persistPermission(uri);
        loadFile();
    }

    @SuppressWarnings("deprecation")
    private static Uri getStreamExtra(Intent intent) {
        Object extra = intent.getParcelableExtra(Intent.EXTRA_STREAM);
        return extra instanceof Uri ? (Uri) extra : null;
    }

    private void persistPermission(Uri target) {
        if (target == null || !"content".equals(target.getScheme())) {
            return;
        }
        try {
            getContentResolver().takePersistableUriPermission(
                    target, Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (Exception ignored) {
            // The provider may only offer a one-shot grant; the cached copy is the fallback.
        }
    }

    private void loadFile() {
        if (uri == null && cacheFileName == null) {
            return;
        }
        final int token = ++loadToken;
        progress.setVisibility(View.VISIBLE);
        errorBox.setVisibility(View.GONE);
        verticalScroll.setVisibility(View.INVISIBLE);
        banner.setVisibility(View.GONE);

        final Uri target = uri;
        final String fallbackCache = cacheFileName;
        final String preferredId = entryId;
        final android.content.Context appContext = getApplicationContext();
        new Thread(() -> {
            TextLoader.Result result = null;
            Exception failure = null;
            if (target != null) {
                try {
                    result = TextLoader.load(appContext, target);
                } catch (Exception e) {
                    failure = e;
                }
            }
            if (result == null && fallbackCache != null) {
                try {
                    result = TextLoader.loadCached(appContext, fallbackCache);
                } catch (Exception ignored) {
                    // keep the original failure
                }
            }
            if (result != null) {
                try {
                    RecentStore.add(appContext, target, displayName, result, preferredId);
                } catch (Exception ignored) {
                    // recents are best effort
                }
            }
            final TextLoader.Result finalResult = result;
            final SyntaxHighlighter.Language finalLanguage = result != null
                    ? SyntaxHighlighter.detect(displayName) : SyntaxHighlighter.Language.PLAIN;
            final CharSequence finalHighlighted = result != null
                    ? makeHighlightedText(finalLanguage, result.text) : null;
            final Exception finalFailure = failure;
            runOnUiThread(() -> {
                if (destroyed || isFinishing() || token != loadToken) {
                    return;
                }
                if (finalResult != null) {
                    bind(finalResult, finalLanguage, finalHighlighted);
                } else {
                    showError(describeFailure(finalFailure));
                }
            });
        }, "text-loader").start();
    }

    private void bindWithHighlighting(TextLoader.Result result) {
        SyntaxHighlighter.Language detected = SyntaxHighlighter.detect(displayName);
        bind(result, detected, makeHighlightedText(detected, result.text));
    }

    private CharSequence makeHighlightedText(SyntaxHighlighter.Language target,
                                             String text) {
        if (target == SyntaxHighlighter.Language.PLAIN || palette == null
                || text == null || text.length() > SyntaxHighlighter.MAX_HIGHLIGHT_CHARS) {
            return null;
        }
        return SyntaxHighlighter.highlight(text, target, palette);
    }

    private String describeFailure(Exception failure) {
        String message = failure != null && failure.getMessage() != null
                ? failure.getMessage() : getString(R.string.error_read_failed);
        if (failure instanceof SecurityException) {
            return message + "\n\n" + getString(R.string.error_permission);
        }
        return message;
    }

    private void bind(TextLoader.Result result, SyntaxHighlighter.Language detected,
                      CharSequence highlighted) {
        loaded = result;
        language = detected;
        highlightedText = highlighted;
        progress.setVisibility(View.GONE);
        errorBox.setVisibility(View.GONE);
        verticalScroll.setVisibility(View.VISIBLE);

        ActionBar actionBar = getActionBar();
        if (actionBar != null) {
            actionBar.setTitle(displayName != null ? displayName : getString(R.string.app_name));
        }
        if (result.truncated) {
            banner.setText(getString(R.string.large_file_notice,
                    Util.formatBytes(TextLoader.MAX_BYTES)));
            banner.setVisibility(View.VISIBLE);
        } else {
            banner.setVisibility(View.GONE);
        }
        renderContent(true);
        invalidateOptionsMenu();
    }

    private void renderContent(boolean resetScroll) {
        if (loaded == null) {
            return;
        }
        if (syntaxEnabled && highlightedText != null) {
            contentView.setText(highlightedText);
        } else {
            contentView.setText(loaded.text);
        }
        if (resetScroll) {
            verticalScroll.scrollTo(0, 0);
            horizontalScroll.scrollTo(0, 0);
        }
        ActionBar actionBar = getActionBar();
        if (actionBar != null) {
            actionBar.setSubtitle(buildSubtitle(loaded));
        }
    }

    private String buildSubtitle(TextLoader.Result result) {
        StringBuilder subtitle = new StringBuilder();
        subtitle.append(result.lines).append(' ')
                .append(getString(result.lines == 1 ? R.string.line : R.string.lines));
        if (result.bytesRead > 0) {
            subtitle.append("  ·  ").append(Util.formatBytes(result.bytesRead));
        }
        if (result.charset != null) {
            subtitle.append("  ·  ").append(result.charset);
        }
        if (syntaxEnabled && highlightedText != null
                && language != SyntaxHighlighter.Language.PLAIN) {
            subtitle.append("  ·  ").append(language.label);
        }
        if (result.note != null) {
            subtitle.append("  ·  ").append(result.note);
        }
        return subtitle.toString();
    }

    private void showError(String message) {
        progress.setVisibility(View.GONE);
        verticalScroll.setVisibility(View.INVISIBLE);
        banner.setVisibility(View.GONE);
        errorBox.setVisibility(View.VISIBLE);
        errorText.setText(message);
        retryButton.setVisibility(uri != null || cacheFileName != null ? View.VISIBLE : View.GONE);
        loaded = null;
        highlightedText = null;
        language = SyntaxHighlighter.Language.PLAIN;
        invalidateOptionsMenu();
    }

    private void applyFontSize() {
        contentView.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, fontSize);
    }

    private void applyWrap() {
        ViewGroup.LayoutParams params = contentView.getLayoutParams();
        params.width = wrap
                ? ViewGroup.LayoutParams.MATCH_PARENT
                : ViewGroup.LayoutParams.WRAP_CONTENT;
        contentView.setLayoutParams(params);
        contentView.setHorizontallyScrolling(!wrap);
        horizontalScroll.setHorizontalScrollBarEnabled(!wrap);
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.menu_viewer, menu);
        return true;
    }

    @Override
    public boolean onPrepareOptionsMenu(Menu menu) {
        MenuItem wrapItem = menu.findItem(R.id.action_wrap);
        if (wrapItem != null) {
            wrapItem.setChecked(wrap);
        }
        MenuItem reloadItem = menu.findItem(R.id.action_reload);
        if (reloadItem != null) {
            reloadItem.setVisible(uri != null);
        }
        MenuItem shareItem = menu.findItem(R.id.action_share);
        if (shareItem != null) {
            shareItem.setVisible(loaded != null);
        }
        MenuItem syntaxItem = menu.findItem(R.id.action_syntax);
        if (syntaxItem != null) {
            syntaxItem.setVisible(highlightedText != null);
            syntaxItem.setChecked(syntaxEnabled);
        }
        return super.onPrepareOptionsMenu(menu);
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        int id = item.getItemId();
        if (id == android.R.id.home) {
            finish();
            return true;
        }
        if (id == R.id.action_wrap) {
            wrap = !wrap;
            getSharedPreferences(PREFS, MODE_PRIVATE)
                    .edit().putBoolean(KEY_WRAP, wrap).apply();
            applyWrap();
            invalidateOptionsMenu();
            return true;
        }
        if (id == R.id.action_font_increase || id == R.id.action_font_decrease) {
            int delta = id == R.id.action_font_increase ? 1 : -1;
            int next = Math.max(MIN_FONT_SIZE, Math.min(MAX_FONT_SIZE, fontSize + delta));
            if (next != fontSize) {
                fontSize = next;
                getSharedPreferences(PREFS, MODE_PRIVATE)
                        .edit().putInt(KEY_FONT_SIZE, fontSize).apply();
                applyFontSize();
            }
            return true;
        }
        if (id == R.id.action_reload) {
            loadFile();
            return true;
        }
        if (id == R.id.action_syntax) {
            syntaxEnabled = !syntaxEnabled;
            getSharedPreferences(PREFS, MODE_PRIVATE)
                    .edit().putBoolean(KEY_SYNTAX, syntaxEnabled).apply();
            renderContent(false);
            invalidateOptionsMenu();
            return true;
        }
        if (id == R.id.action_share) {
            shareText();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    private void shareText() {
        if (loaded == null) {
            return;
        }
        String text = loaded.text;
        if (text.length() > 100_000) {
            text = text.substring(0, 100_000) + "\n\n[...]";
        }
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("text/plain");
        send.putExtra(Intent.EXTRA_SUBJECT, displayName);
        send.putExtra(Intent.EXTRA_TEXT, text);
        try {
            startActivity(Intent.createChooser(send, getString(R.string.share)));
        } catch (Exception e) {
            Toast.makeText(this, R.string.share_failed, Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        super.onDestroy();
    }

    @SuppressWarnings("deprecation")
    private int color(int resourceId) {
        return getResources().getColor(resourceId);
    }
}
