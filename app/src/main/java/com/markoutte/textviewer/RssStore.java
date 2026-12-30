package com.markoutte.textviewer;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.net.Uri;
import android.util.Xml;

import org.xmlpull.v1.XmlPullParser;

import java.io.File;
import java.io.InputStream;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** SQLite-backed storage and OPML import for RSS subscriptions. */
final class RssStore {
    private static RssDatabase database;

    private RssStore() {
    }

    static final class Feed {
        long id;
        String url;
        String title;
        String siteUrl;
        String faviconFile;
        String imageUrl;
        long lastUpdated;
        int unreadCount;
        String summary;
        long summaryUpdated;
    }

    static final class Entry {
        long id;
        long feedId;
        String guid;
        String title;
        String link;
        String summary;
        String content;
        String imageUrl;
        String extractedText;
        long publishedAt;
        long fetchedAt;
        boolean read;
        boolean saved;
        long readAt;
        long savedAt;
        long openedAt;
    }

    private static synchronized SQLiteDatabase db(Context context) {
        if (database == null) database = new RssDatabase(context);
        return database.getWritableDatabase();
    }

    static File faviconDir(Context context) {
        File dir = new File(RssDatabase.rssDir(context), "favicons");
        if (!dir.isDirectory()) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        }
        return dir;
    }

    static File articlesDir(Context context) {
        File dir = new File(RssDatabase.rssDir(context), "articles");
        if (!dir.isDirectory()) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        }
        return dir;
    }

    static File thumbnailsDir(Context context) {
        File dir = new File(RssDatabase.rssDir(context), "thumbnails");
        if (!dir.isDirectory()) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        }
        return dir;
    }

    static File thumbnailFile(Context context, long entryId) {
        return new File(thumbnailsDir(context), "thumb_" + entryId + ".img");
    }

    static File articleDir(Context context, long entryId) {
        File dir = new File(articlesDir(context), String.valueOf(entryId));
        if (!dir.isDirectory()) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        }
        return dir;
    }

    static File articleHtmlFile(Context context, long entryId) {
        return new File(articleDir(context, entryId), "article.html");
    }

    static File prepareArticleDir(Context context, long entryId) {
        File dir = new File(articlesDir(context), String.valueOf(entryId));
        deleteRecursive(dir);
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        return dir;
    }

    static void writeArticleHtml(Context context, long entryId, String html) {
        if (context == null || entryId <= 0 || html == null) return;
        File file = articleHtmlFile(context, entryId);
        try (java.io.FileOutputStream out = new java.io.FileOutputStream(file, false)) {
            out.write(html.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            out.flush();
        } catch (Exception failure) {
            AppLog.log("RSS", "article html save failed id=" + entryId + " error=" + failure);
        }
    }

    private static void deleteRecursive(File file) {
        if (file == null || !file.exists()) return;
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) deleteRecursive(child);
            }
        }
        //noinspection ResultOfMethodCallIgnored
        file.delete();
    }

    static File faviconFile(Context context, String name) {
        if (name == null) return null;
        String trimmed = name.trim();
        if (trimmed.isEmpty() || trimmed.contains("/") || trimmed.contains("\\")
                || trimmed.contains("..") || trimmed.contains("\0")) {
            return null;
        }
        File dir = faviconDir(context);
        File file = new File(dir, trimmed);
        try {
            String dirPath = dir.getCanonicalPath();
            String filePath = file.getCanonicalPath();
            if (!filePath.startsWith(dirPath + File.separator)) return null;
        } catch (Exception ignored) {
            return null;
        }
        return file;
    }

    static String normalizeUrl(String raw) {
        String value = raw == null ? "" : raw.trim();
        if (value.isEmpty()) return "";
        if (value.startsWith("feed://")) value = "http://" + value.substring(7);
        if (!value.matches("(?i)^[a-z][a-z0-9+.-]*://.*")) value = "https://" + value;
        try {
            URI uri = new URI(value);
            String scheme = uri.getScheme();
            if (scheme == null || uri.getHost() == null) return "";
            scheme = scheme.toLowerCase(Locale.US);
            if (!"http".equals(scheme) && !"https".equals(scheme)) return "";
            return uri.toString();
        } catch (Exception ignored) {
            return "";
        }
    }

    static String savedPageSite(String url) {
        if (url == null || url.trim().isEmpty()) return "";
        String value = url.trim();
        try {
            java.net.URI uri = new java.net.URI(value);
            String host = uri.getHost();
            if (host == null || host.trim().isEmpty()) return fallbackTitle(value);
            host = host.trim().toLowerCase(Locale.US);
            if (host.startsWith("www.")) host = host.substring(4);
            return host;
        } catch (Exception ignored) {
            return fallbackTitle(value);
        }
    }

    static String fallbackTitle(String url) {
        try {
            URI uri = new URI(url);
            String host = uri.getHost();
            return host == null ? url : host;
        } catch (Exception ignored) {
            return url == null ? "" : url;
        }
    }

    static synchronized List<Feed> getFeeds(Context context) {
        List<Feed> result = new ArrayList<>();
        SQLiteDatabase sql = db(context);
        String query = "SELECT f.id,f.url,f.title,f.site_url,f.favicon_file,f.image_url,"
                + "f.last_updated,"
                + "(SELECT COUNT(*) FROM entries e WHERE e.feed_id=f.id AND e.is_read=0),"
                + "f.summary,f.summary_updated "
                + "FROM feeds f WHERE COALESCE(f.is_saved_pages,0)=0 "
                + "ORDER BY COALESCE(NULLIF(f.title,''), f.url) COLLATE NOCASE";
        try (Cursor cursor = sql.rawQuery(query, null)) {
            while (cursor.moveToNext()) {
                Feed feed = new Feed();
                feed.id = cursor.getLong(0);
                feed.url = cursor.getString(1);
                feed.title = cursor.getString(2);
                feed.siteUrl = cursor.getString(3);
                feed.faviconFile = cursor.getString(4);
                feed.imageUrl = cursor.getString(5);
                feed.lastUpdated = cursor.getLong(6);
                feed.unreadCount = cursor.getInt(7);
                feed.summary = cursor.getString(8);
                feed.summaryUpdated = cursor.getLong(9);
                result.add(feed);
            }
        } catch (Exception failure) {
            AppLog.log("RSS", "getFeeds failed: " + failure);
        }
        return result;
    }

    static synchronized Feed getFeed(Context context, long feedId) {
        SQLiteDatabase sql = db(context);
        String query = "SELECT f.id,f.url,f.title,f.site_url,f.favicon_file,f.image_url,"
                + "f.last_updated,"
                + "(SELECT COUNT(*) FROM entries e WHERE e.feed_id=f.id AND e.is_read=0),"
                + "f.summary,f.summary_updated "
                + "FROM feeds f WHERE f.id=?";
        try (Cursor cursor = sql.rawQuery(query, new String[]{String.valueOf(feedId)})) {
            if (cursor.moveToFirst()) {
                Feed feed = new Feed();
                feed.id = cursor.getLong(0);
                feed.url = cursor.getString(1);
                feed.title = cursor.getString(2);
                feed.siteUrl = cursor.getString(3);
                feed.faviconFile = cursor.getString(4);
                feed.imageUrl = cursor.getString(5);
                feed.lastUpdated = cursor.getLong(6);
                feed.unreadCount = cursor.getInt(7);
                feed.summary = cursor.getString(8);
                feed.summaryUpdated = cursor.getLong(9);
                return feed;
            }
        } catch (Exception failure) {
            AppLog.log("RSS", "getFeed failed: " + failure);
        }
        return null;
    }

    static synchronized Feed findFeedByUrl(Context context, String normalizedUrl) {
        if (normalizedUrl == null || normalizedUrl.isEmpty()) return null;
        SQLiteDatabase sql = db(context);
        try (Cursor cursor = sql.query("feeds", new String[]{"id"},
                "url=?", new String[]{normalizedUrl}, null, null, null)) {
            if (cursor.moveToFirst()) return getFeed(context, cursor.getLong(0));
        } catch (Exception ignored) {
            // Ignore lookup failure.
        }
        return null;
    }

    static synchronized long addFeed(Context context, String rawUrl, String title) {
        String url = normalizeUrl(rawUrl);
        if (url.isEmpty()) return -1L;
        if (findFeedByUrl(context, url) != null) return -1L;
        ContentValues values = new ContentValues();
        values.put("url", url);
        String cleanTitle = title == null ? "" : title.trim();
        values.put("title", cleanTitle.isEmpty() ? fallbackTitle(url) : cleanTitle);
        values.put("created_at", System.currentTimeMillis());
        try {
            return db(context).insertOrThrow("feeds", null, values);
        } catch (Exception failure) {
            AppLog.log("RSS", "addFeed failed url=" + url + " error=" + failure);
            return -1L;
        }
    }

    static synchronized void updateFeedMetadata(Context context, long feedId, String title,
                                                String siteUrl, String imageUrl, long now) {
        if (feedId <= 0) return;
        ContentValues values = new ContentValues();
        if (title != null && !title.trim().isEmpty()) values.put("title", title.trim());
        if (siteUrl != null && !siteUrl.trim().isEmpty()) values.put("site_url", siteUrl.trim());
        if (imageUrl != null && !imageUrl.trim().isEmpty()) values.put("image_url", imageUrl.trim());
        values.put("last_updated", now);
        try {
            db(context).update("feeds", values, "id=?", new String[]{String.valueOf(feedId)});
        } catch (Exception ignored) {
            // Best effort.
        }
    }

    static synchronized void updateFeedUrl(Context context, long feedId, String rawUrl) {
        String url = normalizeUrl(rawUrl);
        if (feedId <= 0 || url.isEmpty()) return;
        ContentValues values = new ContentValues();
        values.put("url", url);
        try {
            db(context).update("feeds", values, "id=?", new String[]{String.valueOf(feedId)});
        } catch (Exception ignored) {
            // Best effort.
        }
    }

    static synchronized void updateFeedFavicon(Context context, long feedId, String fileName) {
        if (feedId <= 0) return;
        ContentValues values = new ContentValues();
        values.put("favicon_file", fileName == null ? "" : fileName);
        try {
            db(context).update("feeds", values, "id=?", new String[]{String.valueOf(feedId)});
        } catch (Exception ignored) {
            // Best effort.
        }
    }

    static synchronized void updateFeedSummary(Context context, long feedId,
                                               String summary, long timestamp) {
        if (feedId <= 0) return;
        ContentValues values = new ContentValues();
        values.put("summary", summary == null ? "" : summary);
        values.put("summary_updated", timestamp);
        try {
            db(context).update("feeds", values, "id=?", new String[]{String.valueOf(feedId)});
        } catch (Exception ignored) {
            // Best effort.
        }
    }

    /** Returns true if the entry was newly inserted. */
    static synchronized boolean upsertEntry(Context context, long feedId, Entry entry) {
        if (feedId <= 0 || entry == null) return false;
        String guid = entry.guid == null ? "" : entry.guid.trim();
        if (guid.isEmpty()) guid = entry.link == null ? "" : entry.link.trim();
        if (guid.isEmpty()) guid = (entry.title == null ? "" : entry.title) + "|" + entry.publishedAt;
        entry.guid = guid;
        SQLiteDatabase sql = db(context);
        long existingId = -1;
        try (Cursor cursor = sql.query("entries", new String[]{"id"},
                "feed_id=? AND guid=?", new String[]{String.valueOf(feedId), guid},
                null, null, null)) {
            if (cursor.moveToFirst()) existingId = cursor.getLong(0);
        } catch (Exception ignored) {
            // Fall through to insert.
        }
        ContentValues values = new ContentValues();
        values.put("title", entry.title == null ? "" : entry.title);
        values.put("link", entry.link == null ? "" : entry.link);
        values.put("summary", entry.summary == null ? "" : entry.summary);
        values.put("content", entry.content == null ? "" : entry.content);
        values.put("image_url", entry.imageUrl == null ? "" : entry.imageUrl);
        values.put("published_at", entry.publishedAt);
        values.put("fetched_at", entry.fetchedAt);
        try {
            if (existingId >= 0) {
                sql.update("entries", values, "id=?", new String[]{String.valueOf(existingId)});
                entry.id = existingId;
                return false;
            }
            values.put("feed_id", feedId);
            values.put("guid", guid);
            values.put("is_read", 0);
            values.put("is_saved", 0);
            long id = sql.insertOrThrow("entries", null, values);
            entry.id = id;
            AppLog.log("RSS", "entry added feed=" + feedId + " id=" + id
                    + " title=" + entry.title);
            return true;
        } catch (Exception failure) {
            AppLog.log("RSS", "upsertEntry failed feed=" + feedId + " error=" + failure);
            return false;
        }
    }

    static synchronized List<Entry> getEntries(Context context, long feedId) {
        List<Entry> result = new ArrayList<>();
        SQLiteDatabase sql = db(context);
        try (Cursor cursor = sql.query("entries",
                new String[]{"id", "feed_id", "guid", "title", "link", "summary",
                        "content", "extracted_text", "published_at", "fetched_at", "is_read",
                        "is_saved", "image_url", "read_at", "saved_at", "opened_at"},
                "feed_id=?", new String[]{String.valueOf(feedId)}, null, null,
                "published_at DESC, id DESC")) {
            while (cursor.moveToNext()) result.add(readEntry(cursor));
        } catch (Exception failure) {
            AppLog.log("RSS", "getEntries failed: " + failure);
        }
        return result;
    }

    static synchronized Entry getEntry(Context context, long entryId) {
        SQLiteDatabase sql = db(context);
        try (Cursor cursor = sql.query("entries",
                new String[]{"id", "feed_id", "guid", "title", "link", "summary",
                        "content", "extracted_text", "published_at", "fetched_at", "is_read",
                        "is_saved", "image_url", "read_at", "saved_at", "opened_at"},
                "id=?", new String[]{String.valueOf(entryId)}, null, null, null)) {
            if (cursor.moveToFirst()) return readEntry(cursor);
        } catch (Exception failure) {
            AppLog.log("RSS", "getEntry failed: " + failure);
        }
        return null;
    }

    static synchronized List<Entry> getRecentlyOpenedEntries(Context context, int limit) {
        List<Entry> result = new ArrayList<>();
        if (context == null || limit <= 0) return result;
        SQLiteDatabase sql = db(context);
        try (Cursor cursor = sql.query("entries",
                new String[]{"id", "feed_id", "guid", "title", "link", "summary",
                        "content", "extracted_text", "published_at", "fetched_at", "is_read",
                        "is_saved", "image_url", "read_at", "saved_at", "opened_at"},
                "opened_at>0", null, null, null,
                "opened_at DESC, id DESC", String.valueOf(limit))) {
            while (cursor.moveToNext()) result.add(readEntry(cursor));
        } catch (Exception failure) {
            AppLog.log("RSS", "getRecentlyOpenedEntries failed: " + failure);
        }
        return result;
    }

    private static String stripObjectMarkers(String value) {
        if (value == null) return "";
        return value.replace("\uFFFC", " ");
    }

    private static Entry readEntry(Cursor cursor) {
        Entry entry = new Entry();
        entry.id = cursor.getLong(0);
        entry.feedId = cursor.getLong(1);
        entry.guid = cursor.getString(2);
        entry.title = stripObjectMarkers(cursor.getString(3));
        entry.link = cursor.getString(4);
        entry.summary = stripObjectMarkers(cursor.getString(5));
        entry.content = stripObjectMarkers(cursor.getString(6));
        entry.extractedText = stripObjectMarkers(cursor.getString(7));
        entry.publishedAt = cursor.getLong(8);
        entry.fetchedAt = cursor.getLong(9);
        entry.read = cursor.getInt(10) != 0;
        entry.saved = cursor.getInt(11) != 0;
        entry.imageUrl = cursor.getString(12);
        entry.readAt = cursor.getLong(13);
        entry.savedAt = cursor.getLong(14);
        entry.openedAt = cursor.getLong(15);
        return entry;
    }

    private static long entryTime(RssStore.Entry entry) {
        if (entry == null) return 0L;
        return entry.publishedAt > 0 ? entry.publishedAt : entry.fetchedAt;
    }

    static int compareNewOrder(RssStore.Entry left, RssStore.Entry right) {
        int cmp = Long.compare(entryTime(left), entryTime(right));
        if (cmp == 0) cmp = Long.compare(left == null ? 0 : left.id,
                right == null ? 0 : right.id);
        return cmp;
    }

    static int compareReadOrder(RssStore.Entry left, RssStore.Entry right) {
        long lr = left == null ? 0L : left.readAt;
        long rr = right == null ? 0L : right.readAt;
        int cmp = Long.compare(rr, lr);
        if (cmp == 0) cmp = Long.compare(entryTime(right), entryTime(left));
        if (cmp == 0) cmp = Long.compare(right == null ? 0 : right.id,
                left == null ? 0 : left.id);
        return cmp;
    }

    static int compareFavoritesOrder(RssStore.Entry left, RssStore.Entry right) {
        long ls = left == null ? 0L : left.savedAt;
        long rs = right == null ? 0L : right.savedAt;
        int cmp = Long.compare(ls, rs);
        if (cmp == 0) cmp = Long.compare(left == null ? 0 : left.id,
                right == null ? 0 : right.id);
        return cmp;
    }

    static synchronized void setEntrySaved(Context context, long entryId, boolean saved) {
        if (entryId <= 0) return;
        ContentValues values = new ContentValues();
        values.put("is_saved", saved ? 1 : 0);
        values.put("saved_at", saved ? System.currentTimeMillis() : 0L);
        try {
            db(context).update("entries", values, "id=?",
                    new String[]{String.valueOf(entryId)});
        } catch (Exception ignored) {
            // Best effort.
        }
    }

    static synchronized void markEntryOpened(Context context, long entryId) {
        if (entryId <= 0) return;
        ContentValues values = new ContentValues();
        values.put("opened_at", System.currentTimeMillis());
        try {
            db(context).update("entries", values, "id=?",
                    new String[]{String.valueOf(entryId)});
        } catch (Exception ignored) {
            // Best effort.
        }
    }

    static synchronized void markEntryRead(Context context, long entryId) {
        if (entryId <= 0) return;
        ContentValues values = new ContentValues();
        values.put("is_read", 1);
        values.put("read_at", System.currentTimeMillis());
        try {
            db(context).update("entries", values, "id=? AND is_read=0",
                    new String[]{String.valueOf(entryId)});
        } catch (Exception ignored) {
            // Best effort.
        }
    }

    static synchronized void saveExtractedText(Context context, long entryId, String text) {
        if (entryId <= 0) return;
        ContentValues values = new ContentValues();
        values.put("extracted_text", text == null ? "" : text);
        try {
            db(context).update("entries", values, "id=?",
                    new String[]{String.valueOf(entryId)});
        } catch (Exception ignored) {
            // Best effort.
        }
    }

    private static final String SAVED_PAGES_URL = "saved-pages://local";

    private static synchronized long getSavedPagesFeedId(Context context) {
        SQLiteDatabase sql = db(context);
        try (Cursor cursor = sql.query("feeds", new String[]{"id"},
                "is_saved_pages=1", null, null, null, "id ASC", "1")) {
            if (cursor.moveToFirst()) return cursor.getLong(0);
        } catch (Exception ignored) {
            // Fall through to creation.
        }
        ContentValues values = new ContentValues();
        values.put("url", SAVED_PAGES_URL);
        values.put("title", "Saved pages");
        values.put("created_at", System.currentTimeMillis());
        values.put("is_saved_pages", 1);
        try {
            return sql.insertOrThrow("feeds", null, values);
        } catch (Exception failure) {
            AppLog.log("RSS", "saved pages feed create failed: " + failure);
            try (Cursor cursor = sql.query("feeds", new String[]{"id"},
                    "is_saved_pages=1", null, null, null, "id ASC", "1")) {
                if (cursor.moveToFirst()) return cursor.getLong(0);
            } catch (Exception ignored) {
                // Best effort lookup after insert failure.
            }
            return -1L;
        }
    }

    static synchronized boolean isSavedPageFeed(Context context, long feedId) {
        if (context == null || feedId <= 0) return false;
        try (Cursor cursor = db(context).query("feeds",
                new String[]{"is_saved_pages"}, "id=?",
                new String[]{String.valueOf(feedId)}, null, null, null)) {
            return cursor.moveToFirst() && cursor.getInt(0) != 0;
        } catch (Exception ignored) {
            return false;
        }
    }

    static synchronized Entry findSavedPageByUrl(Context context, String normalizedUrl) {
        if (context == null || normalizedUrl == null || normalizedUrl.trim().isEmpty()) return null;
        long feedId = getSavedPagesFeedId(context);
        if (feedId <= 0) return null;
        SQLiteDatabase sql = db(context);
        try (Cursor cursor = sql.query("entries",
                new String[]{"id", "feed_id", "guid", "title", "link", "summary",
                        "content", "extracted_text", "published_at", "fetched_at", "is_read",
                        "is_saved", "image_url", "read_at", "saved_at", "opened_at"},
                "feed_id=? AND link=?", new String[]{String.valueOf(feedId), normalizedUrl.trim()},
                null, null, "id ASC", "1")) {
            if (cursor.moveToFirst()) return readEntry(cursor);
        } catch (Exception failure) {
            AppLog.log("RSS", "findSavedPage failed: " + failure);
        }
        return null;
    }

    static synchronized long addSavedPageEntry(Context context, String normalizedUrl, String title) {
        if (context == null || normalizedUrl == null || normalizedUrl.trim().isEmpty()) return -1L;
        String url = normalizedUrl.trim();
        Entry existing = findSavedPageByUrl(context, url);
        if (existing != null) return existing.id;
        long feedId = getSavedPagesFeedId(context);
        if (feedId <= 0) return -1L;
        long now = System.currentTimeMillis();
        Entry entry = new Entry();
        entry.guid = url;
        entry.link = url;
        entry.title = title == null || title.trim().isEmpty()
                ? fallbackTitle(url) : title.trim();
        entry.summary = "";
        entry.content = "";
        entry.publishedAt = now;
        entry.fetchedAt = now;
        if (!upsertEntry(context, feedId, entry)) return -1L;
        AppLog.log("RSS", "saved page placeholder entry=" + entry.id + " url=" + url);
        return entry.id;
    }

    static synchronized List<Entry> getSavedPageEntries(Context context) {
        if (context == null) return new ArrayList<>();
        long feedId = getSavedPagesFeedId(context);
        if (feedId <= 0) return new ArrayList<>();
        List<Entry> entries = getEntries(context, feedId);
        entries.sort((left, right) -> {
            long lt = left == null ? 0L : left.fetchedAt;
            long rt = right == null ? 0L : right.fetchedAt;
            int cmp = Long.compare(rt, lt);
            if (cmp == 0) cmp = Long.compare(right == null ? 0 : right.id,
                    left == null ? 0 : left.id);
            return cmp;
        });
        return entries;
    }

    static synchronized void updateSavedPageEntry(Context context, long entryId,
                                                  String title, String extractedText) {
        if (entryId <= 0) return;
        ContentValues values = new ContentValues();
        if (title != null && !title.trim().isEmpty()) values.put("title", title.trim());
        values.put("extracted_text", extractedText == null ? "" : extractedText);
        try {
            db(context).update("entries", values, "id=?",
                    new String[]{String.valueOf(entryId)});
        } catch (Exception failure) {
            AppLog.log("RSS", "updateSavedPage failed id=" + entryId + " error=" + failure);
        }
    }

    static synchronized void deleteEntry(Context context, long entryId) {
        if (context == null || entryId <= 0) return;
        try {
            db(context).delete("entries", "id=?", new String[]{String.valueOf(entryId)});
        } catch (Exception failure) {
            AppLog.log("RSS", "deleteEntry failed id=" + entryId + " error=" + failure);
        }
        deleteRecursive(new File(articlesDir(context), String.valueOf(entryId)));
        File thumb = thumbnailFile(context, entryId);
        if (thumb != null && thumb.isFile()) {
            //noinspection ResultOfMethodCallIgnored
            thumb.delete();
        }
    }

    static synchronized void deleteFeed(Context context, long feedId) {
        if (feedId <= 0) return;
        Feed feed = getFeed(context, feedId);
        SQLiteDatabase sql = db(context);
        try {
            sql.delete("entries", "feed_id=?", new String[]{String.valueOf(feedId)});
            sql.delete("feeds", "id=?", new String[]{String.valueOf(feedId)});
            File icon = feed == null ? null : faviconFile(context, feed.faviconFile);
            if (icon != null && icon.isFile()) {
                //noinspection ResultOfMethodCallIgnored
                icon.delete();
            }
            AppLog.log("RSS", "feed deleted id=" + feedId);
        } catch (Exception failure) {
            AppLog.log("RSS", "deleteFeed failed: " + failure);
        }
    }

    static int importOpml(Context context, Uri uri) {
        int added = 0;
        if (context == null || uri == null) return 0;
        try (InputStream input = context.getContentResolver().openInputStream(uri)) {
            if (input == null) return 0;
            XmlPullParser parser = Xml.newPullParser();
            parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false);
            parser.setInput(input, null);
            int event = parser.getEventType();
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG
                        && "outline".equalsIgnoreCase(parser.getName())) {
                    String xmlUrl = attr(parser, "xmlUrl");
                    if (xmlUrl == null) xmlUrl = attr(parser, "xmlurl");
                    if (xmlUrl == null) xmlUrl = attr(parser, "url");
                    if (xmlUrl != null && !xmlUrl.trim().isEmpty()) {
                        String title = attr(parser, "title");
                        if (title == null || title.trim().isEmpty()) {
                            title = attr(parser, "text");
                        }
                        long id = addFeed(context, xmlUrl, title);
                        if (id > 0) added++;
                    }
                }
                event = parser.next();
            }
            AppLog.log("RSS", "OPML imported added=" + added + " uri=" + uri);
        } catch (Exception failure) {
            AppLog.log("RSS", "OPML import failed: " + failure);
        }
        return added;
    }

    private static String attr(XmlPullParser parser, String name) {
        for (int i = 0; i < parser.getAttributeCount(); i++) {
            if (name.equalsIgnoreCase(parser.getAttributeName(i))) {
                return parser.getAttributeValue(i);
            }
        }
        return null;
    }
}
