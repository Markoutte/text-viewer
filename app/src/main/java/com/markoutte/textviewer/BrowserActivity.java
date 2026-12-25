package com.markoutte.textviewer;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.ImageButton;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.util.Locale;

/** Minimal in-app browser used for links opened from RSS articles. */
public class BrowserActivity extends Activity {
    static final String EXTRA_URL = "com.markoutte.textviewer.extra.BROWSER_URL";

    private ObservableWebView webView;
    private TextView titleView;
    private ProgressBar progress;
    private boolean destroyed;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        setTheme(ThemeUtil.isNight(this) ? R.style.AppTheme_Dark : R.style.AppTheme_Light);
        super.onCreate(savedInstanceState);
        String url = getIntent() == null || getIntent().getStringExtra(EXTRA_URL) == null
                ? "" : getIntent().getStringExtra(EXTRA_URL).trim();
        if (!isWebUrl(url)) {
            AppLog.log("RSS", "internal browser rejected url=" + url);
            finish();
            return;
        }
        setContentView(R.layout.activity_browser);
        ImageButton back = findViewById(R.id.browser_back);
        titleView = findViewById(R.id.browser_title);
        progress = findViewById(R.id.browser_progress);
        webView = findViewById(R.id.browser_web);
        webView.setSelectionTranslationEnabled(true);
        webView.setOnSelectionTranslationListener((view, mode) ->
                requestTranslation(view, mode));
        back.setOnClickListener(v -> {
            if (webView != null && webView.canGoBack()) {
                webView.goBack();
            } else {
                finish();
            }
        });
        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setLoadsImagesAutomatically(true);
        settings.setSupportZoom(true);
        settings.setBuiltInZoomControls(true);
        settings.setDisplayZoomControls(false);
        settings.setUseWideViewPort(true);
        settings.setLoadWithOverviewMode(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setBlockNetworkLoads(false);
        try {
            settings.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
        } catch (Throwable ignored) {
            // Best effort on older WebView versions.
        }
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                String target = request == null || request.getUrl() == null
                        ? null : request.getUrl().toString();
                return handleUrl(target);
            }

            @Override
            @SuppressWarnings("deprecation")
            public boolean shouldOverrideUrlLoading(WebView view, String target) {
                return handleUrl(target);
            }

            @Override
            public void onPageStarted(WebView view, String target, android.graphics.Bitmap favicon) {
                if (progress != null) {
                    progress.setVisibility(View.VISIBLE);
                    progress.setProgress(0);
                }
            }

            @Override
            public void onPageFinished(WebView view, String target) {
                if (progress != null) progress.setVisibility(View.GONE);
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request,
                                        WebResourceError error) {
                AppLog.log("RSS", "internal browser resource error url="
                        + (request == null ? null : request.getUrl())
                        + " desc=" + (error == null ? null : error.getDescription()));
            }
        });
        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView view, int newProgress) {
                if (progress == null) return;
                if (newProgress >= 100) {
                    progress.setVisibility(View.GONE);
                } else {
                    progress.setVisibility(View.VISIBLE);
                    progress.setProgress(newProgress);
                }
            }

            @Override
            public void onReceivedTitle(WebView view, String title) {
                if (titleView != null && title != null && !title.trim().isEmpty()) {
                    titleView.setText(title.trim());
                }
            }
        });
        titleView.setText(R.string.browser_title);
        AppLog.log("RSS", "internal browser open url=" + url);
        webView.loadUrl(url);
    }

    private void requestTranslation(final ObservableWebView view,
                                    final android.view.ActionMode mode) {
        if (view == null) {
            if (mode != null) mode.finish();
            return;
        }
        view.evaluateJavascript(
                "(function(){try{var s=window.getSelection?window.getSelection():null;"
                        + "return s&&!s.isCollapsed?s.toString():'';}catch(e){return '';}})()",
                value -> {
                    String selected = DocumentSupport.decodeEvaluateString(value);
                    if (mode != null) mode.finish();
                    if (destroyed || selected == null || selected.trim().isEmpty()) return;
                    LocalTranslation.start(this, selected, null);
                });
    }

    private static boolean isWebUrl(String value) {
        if (value == null) return false;
        String lower = value.trim().toLowerCase(Locale.US);
        return lower.startsWith("http://") || lower.startsWith("https://");
    }

    private boolean handleUrl(String target) {
        if (target == null || target.trim().isEmpty()) return true;
        String value = target.trim();
        String lower = value.toLowerCase(Locale.US);
        if (lower.startsWith("http://") || lower.startsWith("https://")) {
            return false;
        }
        if (lower.startsWith("mailto:") || lower.startsWith("tel:")) {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(value)));
            } catch (Exception ignored) {
                // No handler available.
            }
        }
        return true;
    }

    @Override
    public void onBackPressed() {
        if (webView != null && webView.canGoBack()) {
            webView.goBack();
            return;
        }
        super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        if (webView != null) {
            webView.stopLoading();
            webView.destroy();
            webView = null;
        }
        super.onDestroy();
    }
}
