package com.markoutte.textviewer;

import android.content.Context;
import android.util.Base64;
import android.text.Html;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.Charset;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Downloads an HTML article, caches its images and formats headings/paragraphs. */
final class RssTextExtractor {
    static final class Article {
        final String plainText;
        final String html;
        final String title;
        final String finalUrl;

        Article(String plainText, String html, String title, String finalUrl) {
            this.plainText = plainText;
            this.html = html;
            this.title = title == null ? "" : title;
            this.finalUrl = finalUrl == null ? "" : finalUrl;
        }
    }

    private static final int MAX_HTML_BYTES = 3 * 1024 * 1024;
    private static final int MAX_IMAGE_BYTES = 6 * 1024 * 1024;
    private static final int MAX_IMAGE_COUNT = 30;
    private static final Pattern CHARSET_PATTERN = Pattern.compile(
            "(?i)charset\\s*=\\s*[\"']?([a-zA-Z0-9_\\-]+)");
    private static final Pattern ARTICLE_PATTERN = Pattern.compile(
            "(?is)<article\\b[^>]*>(.*?)</article>");
    private static final Pattern MAIN_PATTERN = Pattern.compile(
            "(?is)<main\\b[^>]*>(.*?)</main>");
    private static final Pattern BODY_PATTERN = Pattern.compile(
            "(?is)<body\\b[^>]*>(.*?)</body>");
    private static final Pattern TITLE_PATTERN = Pattern.compile(
            "(?is)<title\\b[^>]*>(.*?)</title>");
    private static final Pattern OG_TITLE_PATTERN = Pattern.compile(
            "(?is)<meta\\b[^>]*property\\s*=\\s*[\"']og:title[\"'][^>]*>");
    private static final Pattern CONTENT_ATTR_PATTERN = Pattern.compile(
            "(?is)\\bcontent\\s*=\\s*[\"']([^\"']*)[\"']");
    private static final Pattern REMOVE_BLOCKS = Pattern.compile(
            "(?is)<!--.*?-->|<(script|style|noscript|svg|canvas|iframe|form|nav|header|"
                    + "footer|aside|button|select|textarea|template|time|address)\\b[^>]*>.*?</\\1>");
    private static final Pattern REMOVE_EXTRA = Pattern.compile(
            "(?is)<(video|audio|object|embed)\\b[^>]*>.*?</\\1>|"
                    + "<(?:source|track)\\b[^>]*>");
    private static final Pattern IMG_PATTERN = Pattern.compile("(?is)<img\\b[^>]*>");
    private static final Pattern PICTURE_PATTERN = Pattern.compile(
            "(?is)<picture\\b[^>]*>(.*?)</picture>");
    private static final Pattern SOURCE_TAG_PATTERN = Pattern.compile("(?is)<source\\b[^>]*>");
    private static final Pattern NOSCRIPT_PATTERN = Pattern.compile(
            "(?is)<noscript\\b[^>]*>(.*?)</noscript>");
    private static final Pattern OBJECT_PATTERN = Pattern.compile(
            "(?is)<object\\b([^>]*)>(.*?)</object>|<object\\b([^>]*)/>");
    private static final Pattern DATA_PATTERN = Pattern.compile(
            "(?is)\\bdata\\s*=\\s*[\"']([^\"']+)[\"']");
    private static final Pattern TYPE_PATTERN = Pattern.compile(
            "(?is)\\btype\\s*=\\s*[\"']([^\"']+)[\"']");
    private static final Pattern PARAM_TAG_PATTERN = Pattern.compile("(?is)<param\\b[^>]*>");
    private static final Pattern NAME_PATTERN = Pattern.compile(
            "(?is)\\bname\\s*=\\s*[\"']([^\"']+)[\"']");
    private static final Pattern VALUE_PATTERN = Pattern.compile(
            "(?is)\\bvalue\\s*=\\s*[\"']([^\"']+)[\"']");
    private static final Pattern NOISE_ATTR = Pattern.compile(
            "(?is)\\b(?:class|id|role|aria-label|data-testid|data-role|data-component)"
                    + "\\s*=\\s*[\"']([^\"']*)[\"']");
    private static final Pattern NOISE_HREF = Pattern.compile(
            "(?is)\\bhref\\s*=\\s*[\"']([^\"']*)[\"']");
    private static final java.util.Set<String> STRONG_NOISE_TOKENS = new java.util.HashSet<>(
            java.util.Arrays.asList("comment", "comments", "share", "sharing", "social",
                    "related", "sidebar", "navbar", "breadcrumb", "breadcrumbs", "nav",
                    "navigation", "menu", "footer", "header", "advert", "advertisement",
                    "ad", "ads", "promo", "subscribe", "newsletter", "toolbar",
                    "recommend", "recommended", "copyright", "cookie", "banner", "popup",
                    "modal", "disqus", "respond", "reply", "sharedaddy", "yarpp",
                    "jp-relatedposts"));
    private static final java.util.Set<String> WEAK_NOISE_TOKENS = new java.util.HashSet<>(
            java.util.Arrays.asList("meta", "metadata", "date", "datetime", "published",
                    "updated", "author", "byline", "widget", "tag", "tags", "reactions",
                    "rating", "actions", "popular", "readmore", "subscription", "likes",
                    "views", "category", "categories", "entry-meta", "post-meta",
                    "article-meta", "published-date"));
    private static final java.util.Set<String> WEAK_NOISE_PREFIXES = new java.util.HashSet<>(
            java.util.Arrays.asList("with", "without", "has", "no", "enable", "disable",
                    "show", "hide", "layout", "template"));
    private static final Pattern MAIN_CONTENT_ATTRS = Pattern.compile(
            "(?is)\\b(?:class|id)\\s*=\\s*[\"'][^\"']*(?:blog1|blog-posts|hfeed|"
                    + "post-body|postbody|post-outer|post-container|entry-content|"
                    + "article-content|article-body|articlebody|post-content|"
                    + "story-body|article__body|itemprop\\s*=\\s*[\"']articleBody)[^\"']*[\"']");
    private static final Pattern WIDGET_BLOG_ATTRS = Pattern.compile(
            "(?is)\\bclass\\s*=\\s*[\"'][^\"']*\\bwidget\\s+blog\\b[^\"']*[\"']");
    private static final Pattern TAG_PATTERN = Pattern.compile(
            "(?is)<\\s*(/?)\\s*([a-zA-Z][a-zA-Z0-9]*)\\b([^>]*)>");
    private static final Pattern HREF_PATTERN = Pattern.compile(
            "(?is)\\bhref\\s*=\\s*[\"']([^\"']+)[\"']");
    private static final Pattern SRC_PATTERN = Pattern.compile(
            "(?is)(?<![\\w-])src\\s*=\\s*[\"']([^\"']+)[\"']");
    private static final Pattern LAZY_SRC_PATTERN = Pattern.compile(
            "(?is)\\b(?:data-src|data-original|data-lazy-src|data-lazy|data-actualsrc|"
                    + "data-url|data-full-url|data-hi-res-src|data-orig-file|data-image)\\s*=\\s*"
                    + "[\"']([^\"']+)[\"']");
    private static final Pattern SRCSET_PATTERN = Pattern.compile(
            "(?is)\\b(?:srcset|data-srcset)\\s*=\\s*[\"']([^\"']+)[\"']");
    private static final Pattern STYLE_ATTR_TAG_PATTERN = Pattern.compile(
            "(?is)<([a-zA-Z][a-zA-Z0-9]*)\\b([^>]*?)\\bstyle\\s*=\\s*([\"'])(.*?)\\3([^>]*)>");
    private static final Pattern BACKGROUND_URL_PATTERN = Pattern.compile(
            "(?is)background(?:-image)?\\s*:[^;]*?url\\(\\s*[\"']?([^)'\"]+)[\"']?\\s*\\)");
    private static final Pattern ALT_PATTERN = Pattern.compile(
            "(?is)(?<![\\w-])alt\\s*=\\s*[\"']([^\"']*)[\"']");
    private static final Pattern BLOCK_BREAK = Pattern.compile(
            "(?i)</?(?:p|div|section|article|main|li|ul|ol|h[1-6]|tr|table|blockquote|pre)"
                    + "\\b[^>]*>|<br\\s*/?>");
    private static final Pattern HTML_COMMENT_PATTERN = Pattern.compile("(?is)<!--.*?-->");
    private static final Pattern ANY_TAG_PATTERN = Pattern.compile("<[^>]+>");
    private static final Pattern HORIZONTAL_SPACE_PATTERN = Pattern.compile("[ \\t]+");
    private static final Pattern WHITESPACE_PATTERN = Pattern.compile("\\s+");
    private static final Pattern TAG_NAME_PATTERN = Pattern.compile(
            "(?is)^<\\s*([a-zA-Z][a-zA-Z0-9]*)");
    private static final Set<String> ALLOWED_SANITIZED_TAGS = new HashSet<>(Arrays.asList(
            "h1", "h2", "h3", "h4", "h5", "h6", "p", "br", "hr", "ul", "ol", "li",
            "blockquote", "pre", "code", "strong", "em", "b", "i", "u", "s", "del",
            "figure", "figcaption", "table", "thead", "tbody", "tr", "th", "td", "div",
            "span", "a", "img", "sup", "sub", "mark", "small"));
    private static final Map<String, Pattern[]> TAG_PATTERN_CACHE = new ConcurrentHashMap<>();

    private RssTextExtractor() {
    }

    static Article fetchArticle(String pageUrl, Context context, long entryId)
            throws IOException {
        if (pageUrl == null || pageUrl.trim().isEmpty()) {
            throw new IOException("Missing page URL");
        }
        AppLog.log("RSS", "article load start entry=" + entryId + " url=" + pageUrl);
        Page page = downloadPage(pageUrl.trim());
        AppLog.log("RSS", "article page downloaded entry=" + entryId
                + " chars=" + page.html.length() + " url=" + page.url);
        AppLog.log("RSS", "article pipeline entry=" + entryId + " step=raw chars="
                + page.html.length());
        String sourceHtml = extractNoscriptImages(page.html, entryId);
        AppLog.log("RSS", "article pipeline entry=" + entryId
                + " step=noscriptImages rawChars=" + page.html.length()
                + " outChars=" + sourceHtml.length());
        String cleaned = REMOVE_BLOCKS.matcher(sourceHtml).replaceAll(" ");
        AppLog.log("RSS", "article pipeline entry=" + entryId
                + " step=removeBlocks chars=" + cleaned.length());
        cleaned = stripNoiseElements(cleaned, entryId);
        AppLog.log("RSS", "article pipeline entry=" + entryId
                + " step=stripNoise chars=" + cleaned.length());
        cleaned = convertPicturesToImages(cleaned, entryId);
        AppLog.log("RSS", "article pipeline entry=" + entryId
                + " step=pictures chars=" + cleaned.length());
        cleaned = convertBackgroundImages(cleaned, entryId);
        AppLog.log("RSS", "article pipeline entry=" + entryId
                + " step=backgroundImages chars=" + cleaned.length());
        cleaned = convertObjectsToImages(cleaned);
        AppLog.log("RSS", "article pipeline entry=" + entryId
                + " step=objects chars=" + cleaned.length());
        cleaned = REMOVE_EXTRA.matcher(cleaned).replaceAll(" ");
        AppLog.log("RSS", "article pipeline entry=" + entryId
                + " step=removeExtra chars=" + cleaned.length());
        String candidate = chooseCandidate(cleaned, entryId);
        String preliminaryPlain = toPlainText(candidate);
        AppLog.log("RSS", "article candidate entry=" + entryId
                + " htmlChars=" + candidate.length()
                + " textChars=" + preliminaryPlain.length());
        if (preliminaryPlain.trim().isEmpty()) {
            AppLog.log("RSS", "article extract failed entry=" + entryId
                    + " reason=no readable text");
            throw new IOException("No readable text found");
        }
        File dir = RssStore.prepareArticleDir(context, entryId);
        String withImages = rewriteImages(candidate, page.url, dir);
        String body = sanitizeHtml(withImages, page.url);
        AppLog.log("RSS", "article sanitized entry=" + entryId
                + " chars=" + body.length());
        String plain = toPlainText(body);
        if (plain.trim().isEmpty()) plain = preliminaryPlain;
        String html = buildDocument(body);
        RssStore.writeArticleHtml(context, entryId, html);
        String title = extractPageTitle(page.html);
        AppLog.log("RSS", "article extracted id=" + entryId
                + " chars=" + plain.length() + " html=" + html.length()
                + " titleChars=" + title.length());
        return new Article(plain, html, title, page.url);
    }

    private static String extractPageTitle(String html) {
        if (html == null || html.isEmpty()) return "";
        String title = "";
        Matcher matcher = TITLE_PATTERN.matcher(html);
        if (matcher.find()) {
            title = RssFetcher.cleanHtml(matcher.group(1));
        }
        if (title.trim().isEmpty()) {
            Matcher og = OG_TITLE_PATTERN.matcher(html);
            if (og.find()) {
                Matcher content = CONTENT_ATTR_PATTERN.matcher(og.group());
                if (content.find()) title = RssFetcher.cleanHtml(content.group(1));
            }
        }
        return title == null ? "" : title.trim();
    }

    private static final class Page {
        final String url;
        final String html;

        Page(String url, String html) {
            this.url = url;
            this.html = html;
        }
    }

    private static Page downloadPage(String pageUrl) throws IOException {
        HttpURLConnection connection = RssFetcher.openConnection(pageUrl,
                "text/html, application/xhtml+xml, */*");
        try {
            String finalUrl = connection.getURL() == null ? pageUrl
                    : connection.getURL().toString();
            byte[] bytes;
            InputStream raw = connection.getInputStream();
            String encoding = connection.getContentEncoding();
            if (encoding != null && encoding.toLowerCase(Locale.US).contains("gzip")) {
                raw = new java.util.zip.GZIPInputStream(raw);
            }
            try (InputStream input = raw) {
                ByteArrayOutputStream output = new ByteArrayOutputStream();
                byte[] buffer = new byte[16384];
                int read;
                int total = 0;
                while ((read = input.read(buffer)) != -1) {
                    total += read;
                    if (total > MAX_HTML_BYTES) throw new IOException("Page too large");
                    output.write(buffer, 0, read);
                }
                bytes = output.toByteArray();
            }
            String html = decodeHtml(bytes, connection.getContentType());
            return new Page(finalUrl, html);
        } finally {
            connection.disconnect();
        }
    }

    private static String decodeHtml(byte[] bytes, String contentType) {
        Charset charset = null;
        if (contentType != null) {
            Matcher matcher = CHARSET_PATTERN.matcher(contentType);
            if (matcher.find()) charset = safeCharset(matcher.group(1));
        }
        if (charset == null) {
            String head = new String(bytes, 0, Math.min(bytes.length, 4096),
                    Charset.forName("ISO-8859-1"));
            Matcher matcher = CHARSET_PATTERN.matcher(head);
            if (matcher.find()) charset = safeCharset(matcher.group(1));
        }
        if (charset == null) charset = Charset.forName("UTF-8");
        return new String(bytes, charset);
    }

    private static Charset safeCharset(String name) {
        if (name == null) return null;
        String clean = name.trim().replace("\"", "").replace("'", "");
        if (clean.isEmpty()) return null;
        try {
            return Charset.forName(clean);
        } catch (Exception ignored) {
            return null;
        }
    }

    private static String chooseCandidate(String html, long entryId) {
        String candidate = null;
        String source = "none";
        Matcher article = ARTICLE_PATTERN.matcher(html);
        StringBuilder articles = new StringBuilder();
        while (article.find()) {
            if (articles.length() > 0) articles.append("\n\n");
            articles.append(article.group(1));
        }
        if (articles.length() > 0) {
            candidate = articles.toString();
            source = "article";
        }
        if (candidate == null || strippedLength(candidate) < 160) {
            Matcher main = MAIN_PATTERN.matcher(html);
            if (main.find()) {
                String mainText = main.group(1);
                if (strippedLength(mainText) > strippedLength(candidate)) {
                    candidate = mainText;
                    source = "main";
                }
            }
        }
        if (candidate == null || strippedLength(candidate) < 160) {
            Matcher body = BODY_PATTERN.matcher(html);
            if (body.find()) {
                String bodyText = body.group(1);
                if (strippedLength(bodyText) > strippedLength(candidate)) {
                    candidate = bodyText;
                    source = "body";
                }
            }
        }
        if (candidate == null) {
            candidate = html;
            source = "fallbackAll";
        }
        AppLog.log("RSS", "article candidate source=" + source + " entry=" + entryId
                + " htmlChars=" + candidate.length()
                + " strippedChars=" + strippedLength(candidate));
        return candidate;
    }

    private static String rewriteImages(String html, String pageUrl, File dir) {
        Matcher matcher = IMG_PATTERN.matcher(html);
        StringBuffer result = new StringBuffer();
        int[] count = {0};
        java.util.Map<String, String> downloaded = new java.util.HashMap<>();
        while (matcher.find()) {
            String tag = matcher.group();
            String src = chooseImageSrc(tag);
            if (src == null || src.trim().isEmpty()) {
                AppLog.log("RSS", "article image skipped reason=no-source tag="
                        + abbreviate(tag, 160));
                matcher.appendReplacement(result, "");
                continue;
            }
            src = src.trim();
            String alt = attr(ALT_PATTERN, tag);
            if (alt == null) alt = "";
            if (src.startsWith("data:")) {
                if (isPlaceholderDataImage(src)) {
                    AppLog.log("RSS", "article image skipped reason=placeholder-data length="
                            + src.length());
                    matcher.appendReplacement(result, "");
                    continue;
                }
                if (count[0] >= MAX_IMAGE_COUNT) {
                    matcher.appendReplacement(result, "");
                    continue;
                }
                try {
                    DataImage dataImage = decodeDataImage(src, dir, count[0] + 1);
                    if (dataImage != null) {
                        count[0]++;
                        String replacement = "<img src=\"" + escapeAttr(dataImage.fileName)
                                + "\" alt=\"" + escapeAttr(alt) + "\">";
                        matcher.appendReplacement(result, Matcher.quoteReplacement(replacement));
                        AppLog.log("RSS", "article data image saved file="
                                + dataImage.fileName + " bytes=" + dataImage.bytes.length);
                        continue;
                    }
                } catch (Exception failure) {
                    AppLog.log("RSS", "article data image failed: " + failure);
                }
                matcher.appendReplacement(result, "");
                continue;
            }
            if (src.startsWith("//")) src = "https:" + src;
            String resolved = RssFetcher.resolveUrl(pageUrl, decodeHtmlEntities(src));
            if (!resolved.startsWith("http://") && !resolved.startsWith("https://")) {
                AppLog.log("RSS", "article image skipped reason=bad-url src=" + src);
                matcher.appendReplacement(result, "");
                continue;
            }
            String existing = downloaded.get(resolved);
            if (existing != null) {
                String replacement = "<img src=\"" + escapeAttr(existing)
                        + "\" alt=\"" + escapeAttr(alt) + "\">";
                matcher.appendReplacement(result, Matcher.quoteReplacement(replacement));
                AppLog.log("RSS", "article image reused url=" + resolved
                        + " file=" + existing);
                continue;
            }
            if (count[0] >= MAX_IMAGE_COUNT) {
                AppLog.log("RSS", "article image skipped reason=max-count url=" + resolved);
                matcher.appendReplacement(result, "");
                continue;
            }
            try {
                Download download = downloadImage(resolved, pageUrl);
                String extension = extensionFor(download.contentType, resolved);
                count[0]++;
                String fileName = "img_" + count[0] + extension;
                File target = new File(dir, fileName);
                try (FileOutputStream out = new FileOutputStream(target)) {
                    out.write(download.bytes);
                }
                downloaded.put(resolved, fileName);
                String replacement = "<img src=\"" + escapeAttr(fileName)
                        + "\" alt=\"" + escapeAttr(alt) + "\">";
                matcher.appendReplacement(result, Matcher.quoteReplacement(replacement));
                AppLog.log("RSS", "article image saved url=" + resolved
                        + " file=" + fileName + " bytes=" + download.bytes.length);
            } catch (Exception failure) {
                AppLog.log("RSS", "article image failed url=" + resolved + " error=" + failure);
                matcher.appendReplacement(result, "");
            }
        }
        matcher.appendTail(result);
        AppLog.log("RSS", "article images saved count=" + count[0]);
        return result.toString();
    }

    static String firstImageUrl(String html, String pageUrl) {
        if (html == null || html.isEmpty()) return "";
        Matcher matcher = IMG_PATTERN.matcher(html);
        while (matcher.find()) {
            String tag = matcher.group();
            String src = chooseImageSrc(tag);
            if (src == null) continue;
            src = decodeHtmlEntities(src.trim());
            if (src.isEmpty() || src.startsWith("data:") || isPlaceholderUrl(src)) continue;
            if (src.startsWith("//")) src = "https:" + src;
            String resolved = RssFetcher.resolveUrl(pageUrl, src);
            if (resolved.startsWith("http://") || resolved.startsWith("https://")) {
                return resolved;
            }
        }
        return "";
    }

    private static String chooseImageSrc(String tag) {
        Matcher lazy = LAZY_SRC_PATTERN.matcher(tag);
        while (lazy.find()) {
            String candidate = lazy.group(1);
            if (!isPlaceholderUrl(candidate)) return candidate;
        }
        String srcsetUrl = chooseFromSrcset(attr(SRCSET_PATTERN, tag));
        if (srcsetUrl != null && !isPlaceholderUrl(srcsetUrl)) return srcsetUrl;
        String src = attr(SRC_PATTERN, tag);
        if (src != null && !isPlaceholderUrl(src)) return src;
        if (srcsetUrl != null && !srcsetUrl.trim().isEmpty()) return srcsetUrl;
        return src;
    }

    private static String chooseFromSrcset(String srcset) {
        if (srcset == null || srcset.trim().isEmpty()) return null;
        String bestUrl = null;
        double bestScore = -1d;
        String[] candidates = srcset.split(",");
        for (String candidate : candidates) {
            String part = candidate.trim();
            if (part.isEmpty()) continue;
            if (part.toLowerCase(Locale.US).startsWith("data:")) continue;
            String[] pieces = part.split("\\s+");
            if (pieces.length == 0) continue;
            String url = pieces[0].trim();
            if (url.isEmpty()) continue;
            double score = 0d;
            if (pieces.length > 1) {
                String descriptor = pieces[1].toLowerCase(Locale.US);
                try {
                    if (descriptor.endsWith("w")) {
                        score = Double.parseDouble(descriptor.substring(0,
                                descriptor.length() - 1));
                    } else if (descriptor.endsWith("x")) {
                        score = Double.parseDouble(descriptor.substring(0,
                                descriptor.length() - 1)) * 1000d;
                    }
                } catch (Exception ignored) {
                    score = 0d;
                }
            }
            if (bestUrl == null || score >= bestScore) {
                bestUrl = url;
                bestScore = score;
            }
        }
        return bestUrl == null ? null : decodeHtmlEntities(bestUrl);
    }

    private static boolean isPlaceholderUrl(String value) {
        if (value == null) return true;
        String lower = value.trim().toLowerCase(Locale.US);
        if (lower.isEmpty() || "about:blank".equals(lower) || "#".equals(lower)) return true;
        if (lower.startsWith("data:")) {
            return isPlaceholderDataImage(lower);
        }
        return lower.contains("spacer.gif") || lower.contains("blank.gif")
                || lower.contains("transparent.png") || lower.contains("pixel.gif")
                || lower.contains("1x1.gif") || lower.contains("1x1.png");
    }

    private static boolean isPlaceholderDataImage(String value) {
        if (value == null) return true;
        String lower = value.trim().toLowerCase(Locale.US);
        if (!lower.startsWith("data:")) return false;
        if (lower.startsWith("data:image/svg+xml") && lower.length() < 400) return true;
        return lower.length() < 200;
    }

    private static String extractNoscriptImages(String html, long entryId) {
        Matcher matcher = NOSCRIPT_PATTERN.matcher(html);
        StringBuffer result = new StringBuffer();
        int[] added = {0};
        while (matcher.find()) {
            String inner = matcher.group(1) == null ? "" : matcher.group(1);
            Matcher imgMatcher = IMG_PATTERN.matcher(inner);
            StringBuilder images = new StringBuilder();
            while (imgMatcher.find()) {
                String tag = imgMatcher.group();
                String src = chooseImageSrc(tag);
                if (src == null || isPlaceholderUrl(src)) continue;
                String alt = attr(ALT_PATTERN, tag);
                images.append("<img src=\"").append(escapeAttr(decodeHtmlEntities(src.trim())))
                        .append("\" alt=\"")
                        .append(escapeAttr(alt == null ? "" : alt)).append("\">");
                added[0]++;
            }
            matcher.appendReplacement(result, Matcher.quoteReplacement(images.toString()));
        }
        matcher.appendTail(result);
        if (added[0] > 0 || matcher.hitEnd()) {
            AppLog.log("RSS", "article noscript images extracted entry=" + entryId
                    + " count=" + added[0]);
        }
        return result.toString();
    }

    private static String convertPicturesToImages(String html, long entryId) {
        Matcher matcher = PICTURE_PATTERN.matcher(html);
        StringBuffer result = new StringBuffer();
        int[] converted = {0};
        while (matcher.find()) {
            String inner = matcher.group(1) == null ? "" : matcher.group(1);
            String chosen = null;
            String alt = "";
            Matcher imgMatcher = IMG_PATTERN.matcher(inner);
            if (imgMatcher.find()) {
                String imgTag = imgMatcher.group();
                chosen = chooseImageSrc(imgTag);
                String imgAlt = attr(ALT_PATTERN, imgTag);
                if (imgAlt != null) alt = imgAlt;
            }
            if (chosen == null || isPlaceholderUrl(chosen)) {
                Matcher sourceMatcher = SOURCE_TAG_PATTERN.matcher(inner);
                while (sourceMatcher.find()) {
                    String sourceUrl = chooseFromSrcset(attr(SRCSET_PATTERN, sourceMatcher.group()));
                    if (sourceUrl != null && !isPlaceholderUrl(sourceUrl)) {
                        chosen = sourceUrl;
                        break;
                    }
                }
            }
            String replacement = " ";
            if (chosen != null && !isPlaceholderUrl(chosen)) {
                replacement = "<img src=\"" + escapeAttr(decodeHtmlEntities(chosen.trim()))
                        + "\" alt=\"" + escapeAttr(alt) + "\">";
                converted[0]++;
            }
            matcher.appendReplacement(result, Matcher.quoteReplacement(replacement));
        }
        matcher.appendTail(result);
        AppLog.log("RSS", "article pictures converted entry=" + entryId
                + " count=" + converted[0]);
        return result.toString();
    }

    private static String convertBackgroundImages(String html, long entryId) {
        Matcher matcher = STYLE_ATTR_TAG_PATTERN.matcher(html);
        StringBuffer result = new StringBuffer();
        int[] converted = {0};
        while (matcher.find()) {
            String tag = matcher.group(1).toLowerCase(Locale.US);
            String style = matcher.group(4) == null ? "" : matcher.group(4);
            Matcher urlMatcher = BACKGROUND_URL_PATTERN.matcher(style);
            if (isVoidImageTag(tag) || !urlMatcher.find()) {
                // Leave non-image tags untouched; style is dropped later by sanitizer.
                matcher.appendReplacement(result, Matcher.quoteReplacement(matcher.group()));
                continue;
            }
            String url = urlMatcher.group(1);
            if (url == null || isPlaceholderUrl(url)) {
                matcher.appendReplacement(result, Matcher.quoteReplacement(matcher.group()));
                continue;
            }
            String attrs = matcher.group(2) + matcher.group(5);
            String replacement = "<img src=\"" + escapeAttr(decodeHtmlEntities(url.trim()))
                    + "\" alt=\"\"><" + tag + attrs + ">";
            matcher.appendReplacement(result, Matcher.quoteReplacement(replacement));
            converted[0]++;
        }
        matcher.appendTail(result);
        AppLog.log("RSS", "article background images converted entry=" + entryId
                + " count=" + converted[0]);
        return result.toString();
    }

    private static boolean isVoidImageTag(String tag) {
        return "img".equals(tag) || "br".equals(tag) || "hr".equals(tag)
                || "input".equals(tag) || "meta".equals(tag) || "link".equals(tag)
                || "source".equals(tag);
    }

    private static String decodeHtmlEntities(String value) {
        if (value == null) return "";
        String decoded = value.replace("&amp;", "&").replace("&#38;", "&")
                .replace("&#x26;", "&").replace("&quot;", "\"");
        if (decoded.contains("&#") || decoded.contains("&lt;") || decoded.contains("&gt;")) {
            try {
                if (android.os.Build.VERSION.SDK_INT >= 24) {
                    decoded = Html.fromHtml(decoded, Html.FROM_HTML_MODE_LEGACY).toString();
                } else {
                    //noinspection deprecation
                    decoded = Html.fromHtml(decoded).toString();
                }
            } catch (Exception ignored) {
                // Keep simple replacements.
            }
        }
        return decoded.trim();
    }

    private static String abbreviate(String value, int max) {
        if (value == null) return "";
        return value.length() <= max ? value : value.substring(0, max);
    }

    private static String stripNoiseElements(String html, long entryId) {
        StringBuilder out = new StringBuilder(html.length());
        int length = html.length();
        int index = 0;
        int removedCount = 0;
        int keptLargeCount = 0;
        StringBuilder removedSample = new StringBuilder();
        StringBuilder keptSample = new StringBuilder();
        while (index < length) {
            int lt = html.indexOf('<', index);
            if (lt < 0) {
                out.append(html, index, length);
                break;
            }
            if (lt > index) out.append(html, index, lt);
            if (html.startsWith("<!--", lt)) {
                int endComment = html.indexOf("-->", lt + 4);
                index = endComment < 0 ? length : endComment + 3;
                continue;
            }
            if (lt + 1 >= length) {
                out.append(html, lt, length);
                break;
            }
            char next = html.charAt(lt + 1);
            if (next == '/' || next == '!' || next == '?') {
                int gt = findTagEnd(html, lt + 1);
                if (gt < 0) {
                    out.append(html, lt, length);
                    break;
                }
                out.append(html, lt, gt + 1);
                index = gt + 1;
                continue;
            }
            int gt = findTagEnd(html, lt + 1);
            if (gt < 0) {
                out.append(html, lt, length);
                break;
            }
            String tagContent = html.substring(lt, gt + 1);
            Matcher nameMatcher = TAG_NAME_PATTERN.matcher(tagContent);
            if (nameMatcher.find()) {
                String tag = nameMatcher.group(1).toLowerCase(Locale.US);
                String attrs = tagContent.substring(nameMatcher.end());
                boolean voidTag = "br".equals(tag) || "hr".equals(tag) || "img".equals(tag)
                        || "input".equals(tag) || "meta".equals(tag) || "link".equals(tag)
                        || "source".equals(tag) || "track".equals(tag)
                        || "embed".equals(tag) || "param".equals(tag);
                int noise = noiseLevel(tag, attrs);
                if (noise > 0) {
                    if (voidTag || attrs.trim().endsWith("/>")) {
                        removedCount++;
                        if (removedSample.length() < 260) {
                            removedSample.append(removedSample.length() == 0 ? "" : " | ")
                                    .append(tagContent.trim());
                        }
                        index = gt + 1;
                        continue;
                    }
                    int end = findMatchingClose(html, gt + 1, tag);
                    if (end > 0) {
                        boolean container = "div".equals(tag) || "section".equals(tag);
                        int textLength = contentTextLength(html, gt + 1, end);
                        boolean protectedContent = isMainContentAttrs(attrs)
                                || containsMainContent(html, gt + 1, end);
                        boolean widgetBlock = isWidgetBlock(attrs);
                        boolean keep = protectedContent
                                || (noise == 1 && container && !widgetBlock
                                        && textLength > 600);
                        if (keep) {
                            keptLargeCount++;
                            if (keptSample.length() < 260) {
                                keptSample.append(keptSample.length() == 0 ? "" : " | ")
                                        .append(tagContent.trim())
                                        .append(" text=").append(textLength);
                            }
                            // Likely a layout wrapper (for example "content with-sidebar"):
                            // keep it and still clean nested noise elements.
                            out.append(tagContent);
                            index = gt + 1;
                            continue;
                        }
                        removedCount++;
                        if (removedSample.length() < 260) {
                            removedSample.append(removedSample.length() == 0 ? "" : " | ")
                                    .append(tagContent.trim())
                                    .append(" text=").append(textLength);
                        }
                        index = end;
                        continue;
                    }
                    removedCount++;
                    if (removedSample.length() < 260) {
                        removedSample.append(removedSample.length() == 0 ? "" : " | ")
                                .append(tagContent.trim()).append(" [noClose]");
                    }
                    index = gt + 1;
                    continue;
                }
            }
            out.append(tagContent);
            index = gt + 1;
        }
        AppLog.log("RSS", "noise strip entry=" + entryId + " before=" + length
                + " after=" + out.length() + " removed=" + removedCount
                + " keptLarge=" + keptLargeCount);
        if (removedSample.length() > 0) {
            AppLog.log("RSS", "noise removed sample entry=" + entryId + " "
                    + removedSample);
        }
        if (keptSample.length() > 0) {
            AppLog.log("RSS", "noise kept large sample entry=" + entryId + " "
                    + keptSample);
        }
        return out.toString();
    }

    private static int noiseLevel(String tag, String attrs) {
        if ("body".equals(tag) || "html".equals(tag) || "head".equals(tag)
                || "article".equals(tag) || "main".equals(tag)) return 0;
        if (isMainContentAttrs(attrs)) return 0;
        if ("time".equals(tag) || "address".equals(tag)) return 2;
        int level = 0;
        java.util.regex.Matcher attrMatcher = NOISE_ATTR.matcher(attrs);
        while (attrMatcher.find()) {
            String value = attrMatcher.group(1) == null ? ""
                    : attrMatcher.group(1).toLowerCase(Locale.US);
            String[] tokens = value.split("[\\s_\\-]+");
            for (int i = 0; i < tokens.length; i++) {
                String token = tokens[i];
                if (token.isEmpty()) continue;
                if (i > 0 && WEAK_NOISE_PREFIXES.contains(tokens[i - 1])) continue;
                if (STRONG_NOISE_TOKENS.contains(token)
                        || token.startsWith("comment") || token.startsWith("share")
                        || token.startsWith("related") || token.startsWith("sidebar")
                        || token.startsWith("breadcrumb")
                        || token.startsWith("advert") || token.startsWith("subscribe")
                        || token.startsWith("newsletter") || token.startsWith("social")
                        || token.startsWith("disqus")) {
                    return 2;
                }
                if (WEAK_NOISE_TOKENS.contains(token) || token.startsWith("meta")
                        || token.startsWith("date") || token.startsWith("author")
                        || token.startsWith("published")) {
                    level = Math.max(level, 1);
                }
            }
        }
        if ("a".equals(tag)) {
            java.util.regex.Matcher hrefMatcher = NOISE_HREF.matcher(attrs);
            if (hrefMatcher.find()) {
                String href = hrefMatcher.group(1) == null ? ""
                        : hrefMatcher.group(1).toLowerCase(Locale.US);
                if (href.contains("#comment") || href.contains("/comment")
                        || href.contains("respond") || href.contains("share")
                        || href.contains("/author/") || href.contains("/tag/")) {
                    return 2;
                }
            }
        }
        return level;
    }

    private static boolean isMainContentAttrs(String attrs) {
        if (attrs == null || attrs.isEmpty()) return false;
        if (WIDGET_BLOG_ATTRS.matcher(attrs).find()) return true;
        return MAIN_CONTENT_ATTRS.matcher(attrs).find();
    }

    private static boolean isWidgetBlock(String attrs) {
        if (attrs == null) return false;
        java.util.regex.Matcher attrMatcher = NOISE_ATTR.matcher(attrs);
        while (attrMatcher.find()) {
            String value = attrMatcher.group(1) == null ? ""
                    : attrMatcher.group(1).toLowerCase(Locale.US);
            String[] tokens = value.split("[\\s_\\-]+");
            for (String token : tokens) {
                if ("widget".equals(token)) return true;
            }
        }
        return false;
    }

    private static boolean containsMainContent(String html, int start, int end) {
        if (start >= end || end > html.length()) return false;
        java.util.regex.Matcher matcher = MAIN_CONTENT_ATTRS.matcher(html);
        matcher.region(start, end);
        if (matcher.find()) return true;
        matcher = WIDGET_BLOG_ATTRS.matcher(html);
        matcher.region(start, end);
        return matcher.find();
    }

    private static int contentTextLength(String html, int start, int end) {
        int count = 0;
        boolean inTag = false;
        for (int i = start; i < end && i < html.length(); i++) {
            char ch = html.charAt(i);
            if (ch == '<') {
                inTag = true;
            } else if (ch == '>') {
                inTag = false;
            } else if (!inTag) {
                if (!Character.isWhitespace(ch)) count++;
                if (count > 2000) return count;
            }
        }
        return count;
    }

    private static int findTagEnd(String html, int start) {
        char quote = 0;
        for (int i = start; i < html.length(); i++) {
            char ch = html.charAt(i);
            if (quote != 0) {
                if (ch == quote) quote = 0;
            } else if (ch == '"' || ch == '\'') {
                quote = ch;
            } else if (ch == '>') {
                return i;
            }
        }
        return -1;
    }

    private static Pattern[] tagPatterns(String tag) {
        return TAG_PATTERN_CACHE.computeIfAbsent(tag, key -> new Pattern[]{
                Pattern.compile("(?is)<" + Pattern.quote(key) + "\\b"),
                Pattern.compile("(?is)</" + Pattern.quote(key) + "\\s*>")
        });
    }

    private static int findMatchingClose(String html, int from, String tag) {
        Pattern[] patterns = tagPatterns(tag);
        Pattern open = patterns[0];
        Pattern close = patterns[1];
        int depth = 1;
        int pos = from;
        int length = html.length();
        while (pos < length) {
            Matcher openMatcher = open.matcher(html);
            openMatcher.region(pos, length);
            boolean hasOpen = openMatcher.find();
            Matcher closeMatcher = close.matcher(html);
            closeMatcher.region(pos, length);
            boolean hasClose = closeMatcher.find();
            if (!hasClose) return -1;
            if (hasOpen && openMatcher.start() < closeMatcher.start()) {
                depth++;
                pos = openMatcher.end();
            } else {
                depth--;
                pos = closeMatcher.end();
                if (depth == 0) return pos;
            }
        }
        return -1;
    }

    private static String convertObjectsToImages(String html) {
        Matcher matcher = OBJECT_PATTERN.matcher(html);
        StringBuffer result = new StringBuffer();
        while (matcher.find()) {
            String attrs = matcher.group(1) != null ? matcher.group(1) : matcher.group(3);
            String inner = matcher.group(2) != null ? matcher.group(2) : "";
            String data = attr(DATA_PATTERN, attrs == null ? "" : attrs);
            if (data == null || data.trim().isEmpty()) {
                Matcher paramMatcher = PARAM_TAG_PATTERN.matcher(inner);
                while (paramMatcher.find()) {
                    String paramTag = paramMatcher.group();
                    String name = attr(NAME_PATTERN, paramTag);
                    if (name != null && (name.equalsIgnoreCase("src")
                            || name.equalsIgnoreCase("movie")
                            || name.equalsIgnoreCase("data"))) {
                        String value = attr(VALUE_PATTERN, paramTag);
                        if (value != null && !value.trim().isEmpty()) {
                            data = value;
                            break;
                        }
                    }
                }
            }
            String type = attr(TYPE_PATTERN, attrs == null ? "" : attrs);
            String replacement = " ";
            if (data != null && !data.trim().isEmpty()) {
                String lowerType = type == null ? "" : type.toLowerCase(Locale.US);
                boolean blocked = lowerType.contains("html")
                        || lowerType.contains("shockwave");
                String lowerData = data.trim().toLowerCase(Locale.US);
                boolean looksImage = lowerType.contains("image")
                        || lowerData.startsWith("data:image/")
                        || lowerData.matches(".*\\.(png|jpe?g|gif|webp|bmp|svg)(\\?.*)?$");
                if (!blocked && (looksImage || lowerType.isEmpty())) {
                    replacement = "<img src=\"" + escapeAttr(data.trim()) + "\" alt=\"\">";
                }
            }
            matcher.appendReplacement(result, Matcher.quoteReplacement(replacement));
        }
        matcher.appendTail(result);
        return result.toString();
    }

    private static final class DataImage {
        final String fileName;
        final byte[] bytes;

        DataImage(String fileName, byte[] bytes) {
            this.fileName = fileName;
            this.bytes = bytes;
        }
    }

    private static DataImage decodeDataImage(String src, File dir, int index) throws Exception {
        int comma = src.indexOf(',');
        if (comma < 0) return null;
        String header = src.substring(5, comma);
        String payload = src.substring(comma + 1);
        byte[] bytes;
        if (header.toLowerCase(Locale.US).contains(";base64")) {
            bytes = Base64.decode(payload, Base64.DEFAULT);
        } else {
            bytes = java.net.URLDecoder.decode(payload, "UTF-8")
                    .getBytes(java.nio.charset.StandardCharsets.UTF_8);
        }
        if (bytes == null || bytes.length == 0) return null;
        String extension = ".jpg";
        String lowerHeader = header.toLowerCase(Locale.US);
        if (lowerHeader.contains("image/png")) extension = ".png";
        else if (lowerHeader.contains("image/gif")) extension = ".gif";
        else if (lowerHeader.contains("image/webp")) extension = ".webp";
        else if (lowerHeader.contains("image/svg")) extension = ".svg";
        else if (lowerHeader.contains("image/jpeg") || lowerHeader.contains("image/jpg")) {
            extension = ".jpg";
        }
        String fileName = "img_" + index + extension;
        try (FileOutputStream out = new FileOutputStream(new File(dir, fileName))) {
            out.write(bytes);
        }
        return new DataImage(fileName, bytes);
    }

    private static final class Download {
        final byte[] bytes;
        final String contentType;

        Download(byte[] bytes, String contentType) {
            this.bytes = bytes;
            this.contentType = contentType;
        }
    }

    private static Download downloadImage(String url, String referer) throws IOException {
        HttpURLConnection connection = RssFetcher.openConnection(url, "image/*, */*", referer);
        try {
            InputStream raw = connection.getInputStream();
            String encoding = connection.getContentEncoding();
            if (encoding != null && encoding.toLowerCase(Locale.US).contains("gzip")) {
                raw = new java.util.zip.GZIPInputStream(raw);
            }
            try (InputStream input = raw) {
                ByteArrayOutputStream output = new ByteArrayOutputStream();
                byte[] buffer = new byte[16384];
                int read;
                int total = 0;
                while ((read = input.read(buffer)) != -1) {
                    total += read;
                    if (total > MAX_IMAGE_BYTES) throw new IOException("Image too large");
                    output.write(buffer, 0, read);
                }
                return new Download(output.toByteArray(), connection.getContentType());
            }
        } finally {
            connection.disconnect();
        }
    }

    private static String extensionFor(String contentType, String url) {
        String type = contentType == null ? "" : contentType.toLowerCase(Locale.US);
        if (type.contains("image/jpeg") || type.contains("image/jpg")) return ".jpg";
        if (type.contains("image/png")) return ".png";
        if (type.contains("image/gif")) return ".gif";
        if (type.contains("image/webp")) return ".webp";
        if (type.contains("image/svg")) return ".svg";
        try {
            String path = new URI(url).getPath();
            if (path != null) {
                String lower = path.toLowerCase(Locale.US);
                for (String ext : new String[]{".jpg", ".jpeg", ".png", ".gif", ".webp", ".svg"}) {
                    if (lower.endsWith(ext)) return ext.equals(".jpeg") ? ".jpg" : ext;
                }
            }
        } catch (Exception ignored) {
            // Use default extension.
        }
        return ".jpg";
    }

    private static String sanitizeHtml(String html, String pageUrl) {
        String withoutComments = HTML_COMMENT_PATTERN.matcher(html).replaceAll(" ");
        Matcher matcher = TAG_PATTERN.matcher(withoutComments);
        StringBuffer result = new StringBuffer();
        while (matcher.find()) {
            boolean closing = !matcher.group(1).isEmpty();
            String tag = matcher.group(2).toLowerCase(Locale.US);
            String attrs = matcher.group(3) == null ? "" : matcher.group(3);
            String replacement = "";
            if (ALLOWED_SANITIZED_TAGS.contains(tag)) {
                if (closing) {
                    if (!"br".equals(tag) && !"hr".equals(tag) && !"img".equals(tag)) {
                        replacement = "</" + tag + ">";
                    }
                } else if ("img".equals(tag)) {
                    String src = attr(SRC_PATTERN, attrs);
                    if (src != null && !src.trim().isEmpty()) {
                        String alt = attr(ALT_PATTERN, attrs);
                        replacement = "<img src=\"" + escapeAttr(src.trim())
                                + "\" alt=\"" + escapeAttr(alt == null ? "" : alt) + "\">";
                    }
                } else if ("a".equals(tag)) {
                    String href = attr(HREF_PATTERN, attrs);
                    if (href != null && !href.trim().isEmpty()) {
                        String resolved = RssFetcher.resolveUrl(pageUrl, href.trim());
                        if (resolved.toLowerCase(Locale.US).startsWith("javascript:")) {
                            replacement = "";
                        } else {
                            replacement = "<a href=\"" + escapeAttr(resolved) + "\" rel=\"noopener\">";
                        }
                    }
                } else if ("br".equals(tag) || "hr".equals(tag)) {
                    replacement = "<" + tag + ">";
                } else {
                    replacement = "<" + tag + ">";
                }
            }
            matcher.appendReplacement(result, Matcher.quoteReplacement(replacement));
        }
        matcher.appendTail(result);
        return result.toString();
    }

    private static String toPlainText(String html) {
        String withBreaks = BLOCK_BREAK.matcher(html).replaceAll("\n");
        String plain = ANY_TAG_PATTERN.matcher(withBreaks).replaceAll(" ");
        try {
            CharSequence decoded;
            if (android.os.Build.VERSION.SDK_INT >= 24) {
                decoded = Html.fromHtml(plain, Html.FROM_HTML_MODE_LEGACY);
            } else {
                //noinspection deprecation
                decoded = Html.fromHtml(plain);
            }
            plain = decoded.toString();
        } catch (Exception ignored) {
            // Keep the stripped text.
        }
        plain = plain.replace('\u00a0', ' ').replace("\r\n", "\n").replace('\r', '\n');
        StringBuilder result = new StringBuilder();
        String[] lines = plain.split("\n");
        boolean lastBlank = true;
        for (String rawLine : lines) {
            String line = HORIZONTAL_SPACE_PATTERN.matcher(rawLine.trim()).replaceAll(" ");
            if (line.isEmpty()) {
                if (!lastBlank && result.length() > 0) {
                    result.append("\n\n");
                    lastBlank = true;
                }
            } else {
                if (!lastBlank && result.length() > 0) result.append(' ');
                result.append(line);
                lastBlank = false;
            }
        }
        String text = result.toString().trim();
        if (text.length() > 200000) text = text.substring(0, 200000);
        return text;
    }

    private static String buildDocument(String body) {
        return "<!DOCTYPE html><html><head><meta charset=\"utf-8\">"
                + "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">"
                + "<style>"
                + "html{background:transparent;}body{margin:0;padding:14px 16px 88px;"
                + "font-family:-apple-system,Roboto,sans-serif;font-size:16px;line-height:1.55;"
                + "color:#1c1c1e;background:transparent;word-wrap:break-word;}"
                + "h1,h2,h3,h4,h5,h6{color:#1c1c1e;line-height:1.25;margin:1.1em 0 0.5em;}"
                + "h1{font-size:1.5em;}h2{font-size:1.3em;}h3{font-size:1.15em;}"
                + "p{margin:0 0 0.9em;}img{width:100%;max-width:100%;height:auto;display:block;"
                + "margin:12px auto;border-radius:8px;cursor:pointer;}"
                + "figure img{width:100%;max-width:100%;}"
                + "figure{margin:12px 0;}figcaption{font-size:0.85em;opacity:0.65;"
                + "text-align:center;margin-top:4px;}"
                + "blockquote{margin:0.8em 0;padding:0.2em 0 0.2em 0.9em;"
                + "border-left:3px solid #2f6feb;opacity:0.85;}"
                + "pre{overflow-x:auto;padding:10px;border-radius:8px;background:#f3f3f0;}"
                + "code{font-family:monospace;}table{border-collapse:collapse;width:100%;}"
                + "th,td{border:1px solid #d0d0d4;padding:6px;text-align:left;}"
                + "a{color:#2f6feb;}ul,ol{padding-left:1.3em;margin:0.5em 0 0.9em;}"
                + "html[data-theme=\"dark\"] body,html[data-theme=\"dark\"] h1,"
                + "html[data-theme=\"dark\"] h2,html[data-theme=\"dark\"] h3,"
                + "html[data-theme=\"dark\"] h4,html[data-theme=\"dark\"] h5,"
                + "html[data-theme=\"dark\"] h6{color:#e8e8ea;background:transparent;}"
                + "html[data-theme=\"dark\"] pre{background:#1e1e20;}"
                + "html[data-theme=\"dark\"] th,html[data-theme=\"dark\"] td{"
                + "border-color:#3a3a3c;}html[data-theme=\"dark\"] a{color:#7aa7ff;}"
                + "</style></head><body><article>" + body + "</article></body></html>";
    }

    private static String attr(Pattern pattern, String tag) {
        Matcher matcher = pattern.matcher(tag);
        return matcher.find() ? matcher.group(1) : null;
    }

    private static String escapeAttr(String value) {
        return value == null ? "" : value.replace("&", "&amp;")
                .replace("\"", "&quot;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private static int strippedLength(String value) {
        if (value == null) return 0;
        String withoutTags = ANY_TAG_PATTERN.matcher(value).replaceAll(" ");
        return WHITESPACE_PATTERN.matcher(withoutTags).replaceAll(" ").trim().length();
    }
}
