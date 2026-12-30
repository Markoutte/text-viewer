package com.markoutte.textviewer;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.ProgressBar;
import android.widget.TextView;

/** Entry point for links shared from browsers and other apps. */
public class ShareLinkActivity extends Activity {

    private View root;
    private ProgressBar progress;
    private TextView status;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        AppLog.init(getApplicationContext());
        setTheme(ThemeUtil.isNight(this) ? R.style.AppTheme_Dark : R.style.AppTheme_Light);
        super.onCreate(savedInstanceState);
        Intent intent = getIntent();
        String text = intent == null ? null : intent.getStringExtra(Intent.EXTRA_TEXT);
        String url = SharedLinkParser.extractHttpUrl(text);
        if (url.isEmpty()) {
            forwardToViewer(intent);
            finish();
            return;
        }
        String subject = intent == null ? null : intent.getStringExtra(Intent.EXTRA_SUBJECT);
        setContentView(R.layout.activity_share_link);
        root = findViewById(R.id.share_link_root);
        progress = findViewById(R.id.share_link_progress);
        status = findViewById(R.id.share_link_status);
        AppLog.log("RSS", "shared link received url=" + url);
        RssSavedPageSaver.saveAsync(this, url, subject,
                (success, entryId, title, error) -> {
                    if (isFinishing() || isDestroyed()) return;
                    if (success && entryId > 0) {
                        Intent open = new Intent(this, RssEntryActivity.class);
                        open.putExtra(RssEntryActivity.EXTRA_ENTRY_ID, entryId);
                        startActivity(open);
                        finish();
                        return;
                    }
                    if (progress != null) progress.setVisibility(View.GONE);
                    if (status != null) status.setText(R.string.rss_page_failed);
                    AppLog.log("RSS", "shared link save failed url=" + url
                            + " error=" + (error == null ? "unknown" : error));
                    new Handler(Looper.getMainLooper()).postDelayed(() -> {
                        if (!isFinishing() && !isDestroyed()) finish();
                    }, 1600L);
                });
    }

    private void forwardToViewer(Intent intent) {
        if (intent == null) return;
        Intent forward = new Intent(intent);
        forward.setClass(this, ViewerActivity.class);
        try {
            startActivity(forward);
        } catch (Exception failure) {
            AppLog.log("RSS", "shared text forward failed: " + failure);
        }
    }
}
