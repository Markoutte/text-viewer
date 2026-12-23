package com.markoutte.textviewer;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Paint;
import android.net.Uri;
import android.util.TypedValue;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Permission persistence and dialog for loading remote images/resources in previews. */
final class ExternalResourcesController {

    private static final String DOCUMENT_PERMISSIONS_PREFS = "document_permissions";
    private static final String KEY_ALLOW_EXTERNAL_RESOURCES = "allowed_external_resources";
    private static final int MAX_LISTED_EXTERNAL_RESOURCES = 200;

    interface Host {
        boolean hasLoaded();
        String previewText();
        String loadedText();
        boolean hasReferences();
        boolean isAllowed();
        void setAllowed(boolean allowed);
        boolean isMarkdownDocument();
        boolean isPreviewActive();
        boolean isLoading();
        boolean isEditing();
        boolean isEditable();
        boolean isDarkTheme();
        Uri documentUri();
        File openedLocalFile();
        void setPreviewHtml(String html);
        void setPreviewLoaded(boolean loaded);
        void updateEditorControls();
        void renderContent(boolean resetScroll);
        void openExternalLink(String url);
        void toast(int resourceId);
        int dp(int value);
        int color(int resourceId);
    }

    private final Activity activity;
    private final Host host;

    ExternalResourcesController(Activity activity, Host host) {
        this.activity = activity;
        this.host = host;
    }

    private String permissionKey() {
        return DocumentSupport.documentPermissionKey(host.documentUri(), host.openedLocalFile());
    }

    boolean isPersisted() {
        String key = permissionKey();
        if (key == null) return false;
        Set<String> allowed = activity.getSharedPreferences(
                DOCUMENT_PERMISSIONS_PREFS, Context.MODE_PRIVATE)
                .getStringSet(KEY_ALLOW_EXTERNAL_RESOURCES, Collections.emptySet());
        return allowed != null && allowed.contains(key);
    }

    private void persistPermission() {
        String key = permissionKey();
        if (key == null) return;
        SharedPreferences preferences = activity.getSharedPreferences(
                DOCUMENT_PERMISSIONS_PREFS, Context.MODE_PRIVATE);
        Set<String> allowed = new HashSet<>(preferences.getStringSet(
                KEY_ALLOW_EXTERNAL_RESOURCES, Collections.emptySet()));
        if (allowed.add(key)) {
            preferences.edit()
                    .putStringSet(KEY_ALLOW_EXTERNAL_RESOURCES, allowed)
                    .apply();
        }
    }

    void showDialog() {
        if (!host.hasLoaded()) return;
        String source = host.previewText() != null ? host.previewText() : host.loadedText();
        final List<String> references = ExternalReferences.extract(source);
        LinearLayout content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(host.dp(20), host.dp(4), host.dp(20), 0);

        TextView help = new TextView(activity);
        help.setText(R.string.allow_external_resources_help);
        help.setTextColor(host.color(R.color.text_primary));
        help.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        content.addView(help);

        final AlertDialog[] dialogHolder = new AlertDialog[1];
        if (!references.isEmpty()) {
            TextView header = new TextView(activity);
            header.setText(R.string.external_resources_list_header);
            header.setTextColor(host.color(R.color.text_secondary));
            header.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
            LinearLayout.LayoutParams headerParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            headerParams.topMargin = host.dp(12);
            headerParams.bottomMargin = host.dp(4);
            content.addView(header, headerParams);

            ScrollView scroll = new ScrollView(activity);
            scroll.setVerticalScrollBarEnabled(true);
            scroll.setFillViewport(false);
            LinearLayout list = new LinearLayout(activity);
            list.setOrientation(LinearLayout.VERTICAL);
            int shown = 0;
            for (final String reference : references) {
                if (shown >= MAX_LISTED_EXTERNAL_RESOURCES) {
                    TextView more = new TextView(activity);
                    more.setText("…");
                    more.setTextColor(host.color(R.color.text_secondary));
                    list.addView(more);
                    break;
                }
                TextView link = new TextView(activity);
                link.setText(reference);
                link.setTextColor(host.color(R.color.accent));
                link.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
                link.setPaintFlags(link.getPaintFlags() | Paint.UNDERLINE_TEXT_FLAG);
                TypedValue ripple = new TypedValue();
                if (activity.getTheme().resolveAttribute(
                        android.R.attr.selectableItemBackground, ripple, true)
                        && ripple.resourceId != 0) {
                    link.setBackgroundResource(ripple.resourceId);
                }
                link.setClickable(true);
                link.setPadding(0, host.dp(10), 0, host.dp(10));
                link.setOnClickListener(v -> {
                    if (dialogHolder[0] != null) dialogHolder[0].dismiss();
                    host.openExternalLink(ExternalReferences.normalizeUrl(reference));
                });
                list.addView(link);
                shown++;
            }
            scroll.addView(list);
            int desired = references.size() * host.dp(42) + host.dp(8);
            int maxHeight = (int) (activity.getResources().getDisplayMetrics().heightPixels
                    * 0.38f);
            maxHeight = Math.max(host.dp(120), Math.min(host.dp(320), maxHeight));
            LinearLayout.LayoutParams scrollParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, Math.min(maxHeight, desired));
            content.addView(scroll, scrollParams);
        }

        AlertDialog.Builder builder = new AlertDialog.Builder(activity)
                .setTitle(R.string.external_resources_title)
                .setView(content)
                .setNegativeButton(android.R.string.cancel, null);
        if (host.isAllowed()) {
            builder.setPositiveButton(android.R.string.ok, null);
        } else {
            builder.setPositiveButton(R.string.allow_once,
                    (dialog, which) -> enable(false));
            builder.setNeutralButton(R.string.allow_always,
                    (dialog, which) -> enable(true));
        }
        AlertDialog dialog = builder.create();
        dialogHolder[0] = dialog;
        dialog.show();
    }

    private void enable(boolean remember) {
        if (!host.hasReferences() || host.isAllowed()) return;
        if (remember) persistPermission();
        host.setAllowed(true);
        if (host.isMarkdownDocument() && host.hasLoaded()) {
            String source = host.previewText() != null
                    ? host.previewText() : host.loadedText();
            host.setPreviewHtml(PreviewHtml.markdown(source, host.isDarkTheme(),
                    host.isEditable(), true));
        }
        host.setPreviewLoaded(false);
        host.updateEditorControls();
        host.renderContent(false);
        host.toast(R.string.external_resources_allowed);
    }
}
