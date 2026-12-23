package com.markoutte.textviewer;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.text.Html;
import android.util.Xml;

import org.xmlpull.v1.XmlPullParser;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.GZIPInputStream;

/** Fetches, parses and stores RSS/Atom feeds and favicons. */
final class RssFetcher {
    interface RefreshListener {
        void onProgress(int done, int total);
        void onFinished(int added, int failed);
        void onCancelled();
    }

    private static final AtomicBoolean RUNNING = new AtomicBoolean(false);
    private static final AtomicBoolean CANCELLED = new AtomicBoolean(false);
    private static final ThreadLocal<Boolean> REFRESH_WORKER = ThreadLocal.withInitial(() -> false);
    private static final Set<HttpURLConnection> ACTIVE_REFRESH_CONNECTIONS =
            ConcurrentHashMap.newKeySet();
    private static final Set<Thread> ACTIVE_REFRESH_THREADS =
            ConcurrentHashMap.newKeySet();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final int MAX_FEED_BYTES = 5 * 1024 * 1024;
    private static final int MAX_ICON_BYTES = 600 * 1024;

    private RssFetcher() {
    }

    static void refreshAll(final Context context, final RefreshListener listener) {
        refreshList(context, null, listener);
    }

    static void refreshFeed(final Context context, final long feedId,
                            final RefreshListener listener) {
        RssStore.Feed feed = RssStore.getFeed(context, feedId);
        List<RssStore.Feed> feeds = new ArrayList<>();
        if (feed != null) feeds.add(feed);
        refreshList(context, feeds, listener);
    }

    static void cancelRefresh() {
        CANCELLED.set(true);
        RssSummarizer.cancelAll();
        for (Thread thread : ACTIVE_REFRESH_THREADS) {
            try {
                thread.interrupt();
            } catch (Throwable ignored) {
                // Best effort.
            }
        }
        int disconnected = 0;
        for (HttpURLConnection connection : ACTIVE_REFRESH_CONNECTIONS) {
            try {
                connection.disconnect();
                disconnected++;
            } catch (Throwable ignored) {
                // Best effort.
            }
        }
        ACTIVE_REFRESH_CONNECTIONS.clear();
        AppLog.log("RSS", "refresh cancel requested threads="
                + ACTIVE_REFRESH_THREADS.size() + " connections=" + disconnected);
    }

    private static void refreshList(final Context context, final List<RssStore.Feed> provided,
                                    final RefreshListener listener) {
        if (!RUNNING.compareAndSet(false, true)) {
            AppLog.log("RSS", "refresh skipped: another refresh is running");
            if (listener != null) MAIN.post(() -> listener.onFinished(0, 0));
            return;
        }
        CANCELLED.set(false);
        RssSummarizer.resetCancel();
        final Context app = context.getApplicationContext();
        final boolean summarize = RssSummarizer.isEnabled(app);
        new Thread(() -> {
            try {
                List<RssStore.Feed> feeds = provided != null
                        ? provided : RssStore.getFeeds(app);
                int total = feeds.size();
                if (total == 0) {
                    if (listener != null) MAIN.post(() -> listener.onFinished(0, 0));
                    return;
                }
                final AtomicInteger addedCount = new AtomicInteger();
                final AtomicInteger failedCount = new AtomicInteger();
                final AtomicInteger doneCount = new AtomicInteger();
                final java.util.Set<Long> feedsWithNewEntries =
                        ConcurrentHashMap.newKeySet();
                final CountDownLatch latch = new CountDownLatch(total);
                ExecutorService pool = Executors.newFixedThreadPool(
                        Math.min(4, Math.max(1, total)));
                for (final RssStore.Feed feed : feeds) {
                    pool.execute(() -> {
                        REFRESH_WORKER.set(true);
                        Thread currentThread = Thread.currentThread();
                        ACTIVE_REFRESH_THREADS.add(currentThread);
                        try {
                            if (!CANCELLED.get()) {
                                int[] result = fetchFeed(app, feed);
                                if (CANCELLED.get()) {
                                    AppLog.log("RSS", "refresh worker ignored after cancel feed="
                                            + feed.id);
                                } else {
                                    addedCount.addAndGet(result[0]);
                                    if (result[0] > 0) feedsWithNewEntries.add(feed.id);
                                    if (result[1] != 0) failedCount.incrementAndGet();
                                }
                            }
                        } catch (Throwable failure) {
                            if (!CANCELLED.get()) failedCount.incrementAndGet();
                            AppLog.log("RSS", "refresh worker error feed=" + feed.id
                                    + " error=" + failure);
                        } finally {
                            ACTIVE_REFRESH_THREADS.remove(currentThread);
                            REFRESH_WORKER.set(false);
                            int done = doneCount.incrementAndGet();
                            if (listener != null) MAIN.post(() ->
                                    listener.onProgress(done, total));
                            latch.countDown();
                        }
                    });
                }
                pool.shutdown();
                try {
                    latch.await();
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
                pool.shutdownNow();
                if (CANCELLED.get()) {
                    AppLog.log("RSS", "refresh cancelled");
                    if (listener != null) MAIN.post(listener::onCancelled);
                } else {
                    final int added = addedCount.get();
                    final int failed = failedCount.get();
                    AppLog.log("RSS", "refresh finished added=" + added + " failed=" + failed);
                    if (listener != null) MAIN.post(() -> listener.onFinished(added, failed));
                    if (summarize && !feedsWithNewEntries.isEmpty()) {
                        AppLog.log("RSS", "content update start after refresh feeds="
                                + feedsWithNewEntries.size() + " added=" + added);
                        for (final RssStore.Feed feed : feeds) {
                            if (CANCELLED.get()) break;
                            if (!feedsWithNewEntries.contains(feed.id)) continue;
                            try {
                                AppLog.log("RSS", "content update feed=" + feed.id);
                                RssSummarizer.summarizeFeed(app, feed.id);
                            } catch (Throwable failure) {
                                AppLog.log("RSS", "content update failed feed=" + feed.id
                                        + " error=" + failure);
                            }
                        }
                        AppLog.log("RSS", "content update done cancelled=" + CANCELLED.get());
                    } else if (summarize) {
                        AppLog.log("RSS", "content update skipped: no new entries");
                    }
                }
            } catch (Exception failure) {
                AppLog.log("RSS", "refresh failed: " + failure);
                if (CANCELLED.get()) {
                    if (listener != null) MAIN.post(listener::onCancelled);
                } else if (listener != null) {
                    MAIN.post(() -> listener.onFinished(0, 1));
                }
            } finally {
                RUNNING.set(false);
            }
        }, "rss-refresh").start();
    }

    private static int[] fetchFeed(Context context, RssStore.Feed feed) {
        int added = 0;
        try {
            AppLog.log("RSS", "fetch start feed=" + feed.id + " url=" + feed.url);
            byte[] data = download(feed.url, "application/rss+xml, application/atom+xml, "
                    + "application/xml, text/xml, */*", MAX_FEED_BYTES);
            if (CANCELLED.get()) throw new IOException("Cancelled");
            ParsedFeed parsed = parseFeed(data, feed.url);
            if (parsed.entries.isEmpty() && parsed.title.isEmpty()) {
                throw new IOException("Not an RSS/Atom feed");
            }
            long now = System.currentTimeMillis();
            String siteUrl = !parsed.siteUrl.isEmpty() ? parsed.siteUrl : feed.siteUrl;
            String imageUrl = !parsed.imageUrl.isEmpty() ? parsed.imageUrl : feed.imageUrl;
            RssStore.updateFeedMetadata(context, feed.id,
                    parsed.title.isEmpty() ? feed.title : parsed.title,
                    siteUrl, imageUrl, now);
            AppLog.log("RSS", "feed parsed feed=" + feed.id
                    + " title=" + (parsed.title.isEmpty() ? feed.title : parsed.title)
                    + " entries=" + parsed.entries.size());
            for (ParsedEntry item : parsed.entries) {
                RssStore.Entry entry = new RssStore.Entry();
                entry.guid = item.guid;
                entry.title = item.title;
                entry.link = item.link;
                entry.summary = item.summary;
                entry.content = item.content;
                entry.imageUrl = item.imageUrl;
                entry.publishedAt = item.publishedAt;
                entry.fetchedAt = now;
                if (RssStore.upsertEntry(context, feed.id, entry)) added++;
            }
            File existingIcon = RssStore.faviconFile(context, feed.faviconFile);
            if (existingIcon == null || !existingIcon.isFile()) {
                fetchFavicon(context, feed.id, siteUrl, imageUrl);
            }
            AppLog.log("RSS", "fetch ok feed=" + feed.id + " added=" + added
                    + " entries=" + parsed.entries.size());
            return new int[]{added, 0};
        } catch (Exception failure) {
            AppLog.log("RSS", "fetch failed feed=" + feed.id + " url=" + feed.url
                    + " error=" + failure);
            return new int[]{added, 1};
        }
    }

    static HttpURLConnection openConnection(String urlText, String accept) throws IOException {
        return openConnection(urlText, accept, null);
    }

    static HttpURLConnection openConnection(String urlText, String accept, String referer)
            throws IOException {
        URL current = new URL(urlText);
        for (int redirect = 0; redirect < 8; redirect++) {
            if (REFRESH_WORKER.get() && CANCELLED.get()) {
                throw new IOException("Cancelled");
            }
            requireHttpUrl(current);
            HttpURLConnection connection = (HttpURLConnection) current.openConnection();
            if (REFRESH_WORKER.get()) ACTIVE_REFRESH_CONNECTIONS.add(connection);
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(20000);
            connection.setReadTimeout(30000);
            connection.setRequestProperty("User-Agent", "ESPm/1.10 (Android; RSS reader)");
            connection.setRequestProperty("Accept", accept == null ? "*/*" : accept);
            if (referer != null && !referer.trim().isEmpty()) {
                connection.setRequestProperty("Referer", referer.trim());
            }
            connection.setRequestProperty("Connection", "close");
            try {
                connection.connect();
                int code = connection.getResponseCode();
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String location = connection.getHeaderField("Location");
                    if (REFRESH_WORKER.get()) ACTIVE_REFRESH_CONNECTIONS.remove(connection);
                    connection.disconnect();
                    if (location == null || location.trim().isEmpty()) {
                        throw new IOException("Redirect without location");
                    }
                    current = new URL(current, location);
                    continue;
                }
                if (code >= 200 && code < 300) return connection;
                if (REFRESH_WORKER.get()) ACTIVE_REFRESH_CONNECTIONS.remove(connection);
                connection.disconnect();
                throw new IOException("HTTP " + code);
            } catch (Throwable failure) {
                if (REFRESH_WORKER.get()) ACTIVE_REFRESH_CONNECTIONS.remove(connection);
                try {
                    connection.disconnect();
                } catch (Throwable ignored) {
                    // Best effort.
                }
                if (failure instanceof IOException) throw (IOException) failure;
                throw new IOException(failure);
            }
        }
        throw new IOException("Too many redirects");
    }

    private static void requireHttpUrl(URL url) throws IOException {
        String protocol = url == null ? null : url.getProtocol();
        if (!"http".equalsIgnoreCase(protocol) && !"https".equalsIgnoreCase(protocol)) {
            throw new IOException("Unsupported URL scheme");
        }
    }

    static byte[] download(String url, String accept, int maxBytes) throws IOException {
        HttpURLConnection connection = openConnection(url, accept);
        try {
            InputStream raw = connection.getInputStream();
            String encoding = connection.getContentEncoding();
            if (encoding != null && encoding.toLowerCase(Locale.US).contains("gzip")) {
                raw = new GZIPInputStream(raw);
            }
            try (InputStream input = raw) {
                ByteArrayOutputStream output = new ByteArrayOutputStream();
                byte[] buffer = new byte[16384];
                int read;
                int total = 0;
                while ((read = input.read(buffer)) != -1) {
                    if (REFRESH_WORKER.get() && CANCELLED.get()) {
                        throw new IOException("Cancelled");
                    }
                    total += read;
                    if (total > maxBytes) throw new IOException("Response too large");
                    output.write(buffer, 0, read);
                }
                return output.toByteArray();
            }
        } finally {
            if (REFRESH_WORKER.get()) ACTIVE_REFRESH_CONNECTIONS.remove(connection);
            connection.disconnect();
        }
    }

    private static final class ParsedFeed {
        String baseUrl = "";
        String title = "";
        String siteUrl = "";
        String imageUrl = "";
        final List<ParsedEntry> entries = new ArrayList<>();
    }

    private static final class ParsedEntry {
        String guid = "";
        String title = "";
        String link = "";
        String summary = "";
        String content = "";
        String imageUrl = "";
        long publishedAt = 0L;
    }

    static ParsedFeed parseFeed(byte[] data, String baseUrl) throws Exception {
        XmlPullParser parser = Xml.newPullParser();
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false);
        parser.setInput(new ByteArrayInputStream(data), null);
        ParsedFeed feed = new ParsedFeed();
        feed.baseUrl = baseUrl == null ? "" : baseUrl;
        ParsedEntry current = null;
        boolean inEntry = false;
        boolean inImage = false;
        boolean inChannel = false;
        String currentTag = null;
        StringBuilder text = new StringBuilder();
        int event = parser.getEventType();
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG) {
                String tag = cleanTag(parser.getName());
                if ("channel".equals(tag) || "feed".equals(tag)) {
                    inChannel = true;
                } else if ("item".equals(tag) || "entry".equals(tag)) {
                    current = new ParsedEntry();
                    inEntry = true;
                } else if ("image".equals(tag) && !inEntry) {
                    inImage = true;
                } else if ("link".equals(tag)) {
                    String href = attr(parser, "href");
                    String rel = attr(parser, "rel");
                    if (href != null && (rel == null || rel.isEmpty()
                            || "alternate".equalsIgnoreCase(rel))) {
                        if (inEntry && current != null && current.link.isEmpty()) {
                            current.link = resolveUrl(feed.siteUrl.isEmpty()
                                    ? feed.baseUrl : feed.siteUrl, href.trim());
                        } else if (!inEntry && feed.siteUrl.isEmpty()) {
                            feed.siteUrl = resolveUrl(feed.baseUrl, href.trim());
                        }
                    }
                    if (inEntry && current != null && current.imageUrl.isEmpty()
                            && href != null && !href.trim().isEmpty()) {
                        String type = attr(parser, "type");
                        boolean enclosure = rel != null && ("enclosure".equalsIgnoreCase(rel)
                                || "image".equalsIgnoreCase(rel));
                        if ((enclosure || isImageReference(href, type, null))
                                && isImageReference(href, type, null)) {
                            current.imageUrl = resolveUrl(entryBaseUrl(feed, current),
                                    href.trim());
                        }
                    }
                }
                if (inEntry && current != null && current.imageUrl.isEmpty()
                        && "img".equals(tag)) {
                    String src = attr(parser, "src");
                    if (src == null || src.trim().isEmpty()) src = attr(parser, "data-src");
                    if (src == null || src.trim().isEmpty()) src = attr(parser, "data-original");
                    if (src != null && !src.trim().isEmpty()
                            && !src.trim().toLowerCase(Locale.US).startsWith("data:")) {
                        current.imageUrl = resolveUrl(entryBaseUrl(feed, current), src.trim());
                    }
                }
                if (inEntry && current != null && current.imageUrl.isEmpty()) {
                    if ("enclosure".equals(tag) || "content".equals(tag)
                            || "thumbnail".equals(tag) || "image".equals(tag)) {
                        String url = attr(parser, "url");
                        if (url == null || url.trim().isEmpty()) url = attr(parser, "href");
                        String type = attr(parser, "type");
                        String medium = attr(parser, "medium");
                        if (url != null && isImageReference(url, type, medium)) {
                            current.imageUrl = resolveUrl(entryBaseUrl(feed, current),
                                    url.trim());
                        }
                    }
                }
                currentTag = tag;
                text.setLength(0);
            } else if (event == XmlPullParser.TEXT || event == XmlPullParser.CDSECT
                    || event == XmlPullParser.ENTITY_REF) {
                if (currentTag != null && parser.getText() != null) {
                    text.append(parser.getText());
                }
            } else if (event == XmlPullParser.END_TAG) {
                String tag = cleanTag(parser.getName());
                String value = text.toString().trim();
                if (inEntry && current != null) {
                    switch (tag) {
                        case "title":
                            if (current.title.isEmpty()) current.title = cleanHtml(value);
                            break;
                        case "link":
                            if (current.link.isEmpty() && !value.isEmpty()) {
                                current.link = resolveUrl(feed.siteUrl.isEmpty()
                                        ? feed.baseUrl : feed.siteUrl, value);
                            }
                            break;
                        case "guid":
                        case "id":
                            if (current.guid.isEmpty()) current.guid = value;
                            break;
                        case "description":
                        case "summary":
                            if (current.imageUrl.isEmpty()) {
                                String img = RssTextExtractor.firstImageUrl(value,
                                        entryBaseUrl(feed, current));
                                if (!img.isEmpty()) current.imageUrl = img;
                            }
                            if (current.summary.isEmpty()) current.summary = cleanHtml(value);
                            break;
                        case "encoded":
                        case "content":
                            if (current.imageUrl.isEmpty()) {
                                String img = RssTextExtractor.firstImageUrl(value,
                                        entryBaseUrl(feed, current));
                                if (!img.isEmpty()) current.imageUrl = img;
                            }
                            if (current.content.isEmpty()) current.content = cleanHtml(value);
                            break;
                        case "pubdate":
                        case "published":
                        case "updated":
                        case "date":
                            if (current.publishedAt <= 0) {
                                current.publishedAt = parseDate(value);
                            }
                            break;
                        default:
                            break;
                    }
                } else {
                    switch (tag) {
                        case "title":
                            if (!inImage && feed.title.isEmpty()) {
                                feed.title = cleanHtml(value);
                            }
                            break;
                        case "link":
                            if (feed.siteUrl.isEmpty() && !value.isEmpty()) {
                                feed.siteUrl = resolveUrl(feed.baseUrl, value);
                            }
                            break;
                        case "url":
                            if (inImage && feed.imageUrl.isEmpty()) {
                                feed.imageUrl = resolveUrl(feed.siteUrl.isEmpty()
                                        ? feed.baseUrl : feed.siteUrl, value);
                            }
                            break;
                        case "icon":
                        case "logo":
                            if (feed.imageUrl.isEmpty() && !value.isEmpty()) {
                                feed.imageUrl = resolveUrl(feed.siteUrl.isEmpty()
                                        ? feed.baseUrl : feed.siteUrl, value);
                            }
                            break;
                        default:
                            break;
                    }
                }
                if (tag.equals(currentTag)) currentTag = null;
                text.setLength(0);
                if ("item".equals(tag) || "entry".equals(tag)) {
                    if (current != null) {
                        if (current.title.isEmpty() && !current.link.isEmpty()) {
                            current.title = current.link;
                        }
                        if (current.guid.isEmpty()) {
                            current.guid = !current.link.isEmpty() ? current.link
                                    : current.title + "|" + current.publishedAt;
                        }
                        if (current.publishedAt <= 0) current.publishedAt = 0L;
                        feed.entries.add(current);
                    }
                    current = null;
                    inEntry = false;
                } else if ("image".equals(tag)) {
                    inImage = false;
                } else if ("channel".equals(tag)) {
                    inChannel = false;
                }
            }
            event = parser.next();
        }
        if (!inChannel && feed.title.isEmpty() && feed.entries.isEmpty()) {
            // Still return parsed feed; caller treats empty result as invalid.
        }
        return feed;
    }

    private static String cleanTag(String name) {
        if (name == null) return "";
        String lower = name.toLowerCase(Locale.US);
        int colon = lower.indexOf(':');
        return colon >= 0 ? lower.substring(colon + 1) : lower;
    }

    private static String attr(XmlPullParser parser, String name) {
        for (int i = 0; i < parser.getAttributeCount(); i++) {
            if (name.equalsIgnoreCase(parser.getAttributeName(i))) {
                return parser.getAttributeValue(i);
            }
        }
        return null;
    }

    static String resolveUrl(String base, String href) {
        if (href == null) return "";
        String value = href.trim();
        if (value.isEmpty()) return "";
        try {
            if (base == null || base.trim().isEmpty()) return new URL(value).toString();
            return new URL(new URL(base), value).toString();
        } catch (Exception ignored) {
            return value;
        }
    }

    static String cleanHtml(String html) {
        if (html == null) return "";
        String value = html.trim();
        if (value.isEmpty()) return "";
        try {
            CharSequence stripped;
            if (android.os.Build.VERSION.SDK_INT >= 24) {
                stripped = Html.fromHtml(value, Html.FROM_HTML_MODE_LEGACY);
            } else {
                //noinspection deprecation
                stripped = Html.fromHtml(value);
            }
            return stripped.toString().replace('\uFFFC', ' ')
                    .replace('\u00a0', ' ').replaceAll(" {2,}", " ").trim();
        } catch (Exception ignored) {
            return value.replaceAll("<[^>]+>", " ").replaceAll("\\s+", " ").trim();
        }
    }

    private static String entryBaseUrl(ParsedFeed feed, ParsedEntry current) {
        if (current != null && current.link != null && !current.link.trim().isEmpty()) {
            return current.link.trim();
        }
        if (feed.siteUrl != null && !feed.siteUrl.trim().isEmpty()) return feed.siteUrl.trim();
        return feed.baseUrl == null ? "" : feed.baseUrl;
    }

    private static boolean isImageReference(String url, String type, String medium) {
        if (url == null || url.trim().isEmpty()) return false;
        String value = url.trim().toLowerCase(Locale.US);
        if (value.startsWith("data:image/")) return true;
        String mime = type == null ? "" : type.trim().toLowerCase(Locale.US);
        String mediaMedium = medium == null ? "" : medium.trim().toLowerCase(Locale.US);
        if (mime.startsWith("image/") || "image".equals(mediaMedium)) return true;
        int query = value.indexOf('?');
        if (query >= 0) value = value.substring(0, query);
        int hash = value.indexOf('#');
        if (hash >= 0) value = value.substring(0, hash);
        return value.endsWith(".jpg") || value.endsWith(".jpeg") || value.endsWith(".png")
                || value.endsWith(".gif") || value.endsWith(".webp")
                || value.endsWith(".bmp") || value.endsWith(".svg")
                || value.endsWith(".avif");
    }

    static Bitmap loadEntryThumbnail(Context context, RssStore.Entry entry) {
        if (context == null || entry == null || entry.id <= 0) return null;
        File cached = RssStore.thumbnailFile(context, entry.id);
        if (cached.isFile()) {
            Bitmap bitmap = decodeSampledImage(cached);
            if (bitmap != null) return bitmap;
            //noinspection ResultOfMethodCallIgnored
            cached.delete();
        }
        String url = entry.imageUrl == null ? "" : entry.imageUrl.trim();
        if (url.isEmpty()) {
            return loadLocalArticleThumbnail(context, entry.id);
        }
        try {
            byte[] data = download(url, "image/*, */*", 5 * 1024 * 1024);
            Bitmap bitmap = decodeSampledImage(data);
            if (bitmap == null) {
                AppLog.log("RSS", "thumbnail invalid entry=" + entry.id
                        + " bytes=" + data.length + " url=" + url);
                return null;
            }
            try (FileOutputStream out = new FileOutputStream(cached)) {
                out.write(data);
            }
            AppLog.log("RSS", "thumbnail loaded entry=" + entry.id
                    + " bytes=" + data.length + " url=" + url);
            return bitmap;
        } catch (Exception failure) {
            AppLog.log("RSS", "thumbnail failed entry=" + entry.id
                    + " url=" + url + " error=" + failure);
            return null;
        }
    }

    private static Bitmap loadLocalArticleThumbnail(Context context, long entryId) {
        try {
            File dir = new File(RssStore.articlesDir(context), String.valueOf(entryId));
            File[] files = dir.listFiles();
            if (files == null) return null;
            java.util.Arrays.sort(files, (left, right) ->
                    left.getName().compareToIgnoreCase(right.getName()));
            for (File file : files) {
                if (file == null || !file.isFile()) continue;
                String name = file.getName().toLowerCase(Locale.US);
                if (!name.startsWith("img_")) continue;
                if (!(name.endsWith(".jpg") || name.endsWith(".jpeg")
                        || name.endsWith(".png") || name.endsWith(".gif")
                        || name.endsWith(".webp") || name.endsWith(".bmp"))) {
                    continue;
                }
                Bitmap bitmap = decodeSampledImage(file);
                if (bitmap != null) {
                    AppLog.log("RSS", "thumbnail local article entry=" + entryId
                            + " file=" + file.getName());
                    return bitmap;
                }
            }
        } catch (Exception ignored) {
            // Best effort.
        }
        return null;
    }

    private static Bitmap decodeSampledImage(File file) {
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(file.getAbsolutePath(), bounds);
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight);
            return BitmapFactory.decodeFile(file.getAbsolutePath(), options);
        } catch (Exception ignored) {
            return null;
        }
    }

    private static Bitmap decodeSampledImage(byte[] data) {
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(data, 0, data.length, bounds);
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight);
            return BitmapFactory.decodeByteArray(data, 0, data.length, options);
        } catch (Exception ignored) {
            return null;
        }
    }

    private static int sampleSize(int width, int height) {
        int max = Math.max(width, height);
        int sample = 1;
        while (max / sample > 1200) sample *= 2;
        return sample;
    }

    private static long parseDate(String raw) {
        if (raw == null || raw.trim().isEmpty()) return 0L;
        String value = raw.trim().replaceAll("\\s+", " ");
        String[] patterns = {
                "EEE, dd MMM yyyy HH:mm:ss Z",
                "EEE, dd MMM yyyy HH:mm:ss zzz",
                "EEE, dd MMM yyyy HH:mm Z",
                "EEE, dd MMM yyyy HH:mm zzz",
                "dd MMM yyyy HH:mm:ss Z",
                "dd MMM yyyy HH:mm Z",
                "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
                "yyyy-MM-dd'T'HH:mm:ssXXX",
                "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
                "yyyy-MM-dd'T'HH:mm:ss'Z'",
                "yyyy-MM-dd'T'HH:mm:ss.SSS",
                "yyyy-MM-dd'T'HH:mm:ss",
                "yyyy-MM-dd HH:mm:ss"
        };
        for (String pattern : patterns) {
            try {
                SimpleDateFormat format = new SimpleDateFormat(pattern, Locale.US);
                format.setLenient(true);
                Date date = format.parse(value);
                if (date != null) return date.getTime();
            } catch (Exception ignored) {
                // Try next pattern.
            }
        }
        return 0L;
    }

    private static final Pattern LINK_ICON_PATTERN = Pattern.compile(
            "(?is)<link\\b([^>]*?)\\brel\\s*=\\s*[\"'][^\"']*icon[^\"']*[\"']([^>]*)>");
    private static final Pattern HREF_PATTERN = Pattern.compile(
            "(?is)\\bhref\\s*=\\s*[\"']([^\"']+)[\"']");

    private static void fetchFavicon(Context context, long feedId, String siteUrl,
                                     String imageUrl) {
        List<String> candidates = new ArrayList<>();
        if (imageUrl != null && !imageUrl.trim().isEmpty()) {
            candidates.add(imageUrl.trim());
        }
        if (siteUrl != null && !siteUrl.trim().isEmpty()) {
            try {
                URI uri = new URI(siteUrl);
                String scheme = uri.getScheme();
                String host = uri.getHost();
                if (scheme != null && host != null) {
                    candidates.add(scheme + "://" + host + "/favicon.ico");
                    if (siteUrl.startsWith("http")) {
                        String html = fetchSiteIconLinks(siteUrl);
                        if (html != null) {
                            for (String iconUrl : html.split("\n")) {
                                if (!iconUrl.trim().isEmpty()) candidates.add(iconUrl.trim());
                            }
                        }
                    }
                }
            } catch (Exception ignored) {
                // Ignore malformed site URL.
            }
        }
        AppLog.log("RSS", "favicon fetch feed=" + feedId + " candidates=" + candidates.size());
        boolean saved = false;
        for (String candidate : candidates) {
            try {
                byte[] bytes = download(candidate, "image/*, */*", MAX_ICON_BYTES);
                Bitmap bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
                if (bitmap == null) continue;
                File dir = RssStore.faviconDir(context);
                String fileName = "feed_" + feedId + ".png";
                File target = new File(dir, fileName);
                try (FileOutputStream out = new FileOutputStream(target)) {
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, out);
                }
                bitmap.recycle();
                RssStore.updateFeedFavicon(context, feedId, fileName);
                AppLog.log("RSS", "favicon saved feed=" + feedId + " url=" + candidate);
                saved = true;
                return;
            } catch (Exception failure) {
                AppLog.log("RSS", "favicon candidate failed feed=" + feedId
                        + " url=" + candidate + " error=" + failure);
            }
        }
        if (!saved) AppLog.log("RSS", "favicon not found feed=" + feedId);
    }

    private static String fetchSiteIconLinks(String siteUrl) {
        try {
            byte[] bytes = download(siteUrl, "text/html, */*", 220 * 1024);
            String html = new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
            StringBuilder result = new StringBuilder();
            Matcher matcher = LINK_ICON_PATTERN.matcher(html);
            int count = 0;
            while (matcher.find() && count < 4) {
                String attrs = matcher.group(1) + " " + matcher.group(2);
                Matcher hrefMatcher = HREF_PATTERN.matcher(attrs);
                if (hrefMatcher.find()) {
                    String resolved = resolveUrl(siteUrl, hrefMatcher.group(1));
                    if (!resolved.isEmpty()) {
                        if (result.length() > 0) result.append('\n');
                        result.append(resolved);
                        count++;
                    }
                }
            }
            return result.length() == 0 ? null : result.toString();
        } catch (Exception ignored) {
            return null;
        }
    }
}
