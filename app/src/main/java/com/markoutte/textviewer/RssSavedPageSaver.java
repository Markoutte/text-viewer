package com.markoutte.textviewer;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

/** Saves an arbitrary web page into the RSS saved-pages collection. */
final class RssSavedPageSaver {

    interface Callback {
        void onFinished(boolean success, long entryId, String title, String error);
    }

    private RssSavedPageSaver() {
    }

    static void saveAsync(final Context context, final String rawUrl,
                          final String preferredTitle, final Callback callback) {
        final Context app = context.getApplicationContext();
        final Handler main = new Handler(Looper.getMainLooper());
        String normalized = RssStore.normalizeUrl(rawUrl);
        if (normalized.isEmpty()) {
            main.post(() -> callback.onFinished(false, -1L, "", "Invalid URL"));
            return;
        }
        final String url = normalized;
        final RssStore.Entry existing = RssStore.findSavedPageByUrl(app, url);
        if (existing != null) {
            main.post(() -> callback.onFinished(true, existing.id,
                    existing.title == null ? "" : existing.title, null));
            return;
        }
        String preferred = preferredTitle == null ? "" : preferredTitle.trim();
        if (preferred.isEmpty()) preferred = RssStore.fallbackTitle(url);
        final String initialTitle = preferred;
        final long entryId = RssStore.addSavedPageEntry(app, url, initialTitle);
        if (entryId <= 0) {
            main.post(() -> callback.onFinished(false, -1L, "", "Could not create entry"));
            return;
        }
        AppLog.log("RSS", "saved page fetch start entry=" + entryId + " url=" + url);
        AppExecutors.io().execute(() -> {
            RssTextExtractor.Article article = null;
            String error = null;
            String resolvedTitle = initialTitle;
            try {
                article = RssTextExtractor.fetchArticle(url, app, entryId);
                String pageTitle = article.title == null ? "" : article.title.trim();
                if (!pageTitle.isEmpty()) resolvedTitle = pageTitle;
                RssStore.updateSavedPageEntry(app, entryId, resolvedTitle, article.plainText);
            } catch (Exception failure) {
                error = failure.getMessage() == null ? failure.toString() : failure.getMessage();
                AppLog.log("RSS", "saved page fetch failed entry=" + entryId
                        + " url=" + url + " error=" + error);
                RssStore.deleteEntry(app, entryId);
            }
            final boolean ok = article != null;
            final long resultId = ok ? entryId : -1L;
            final String resultTitle = resolvedTitle;
            final String resultError = error;
            main.post(() -> callback.onFinished(ok, resultId, resultTitle, resultError));
        });
    }
}
