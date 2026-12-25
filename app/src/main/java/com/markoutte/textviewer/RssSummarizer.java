package com.markoutte.textviewer;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

/** Lightweight offline summarizer for RSS subscription cards. */
final class RssSummarizer {
    static final int MODE_NONE = 0;
    static final int MODE_SHORT = 1;
    static final int MODE_SMART = 2;
    private static final String PREFS = "rss_prefs";
    private static final String KEY_SUMMARY_ENABLED = "summary_enabled";
    private static final String KEY_SUMMARY_MODE = "summary_mode";
    private static final String ONLY_RESULT_RULES =
            "Пиши только итоговый результат. Не пиши вступления, обещания сейчас всё "
                    + "рассказать, пояснения, комментарии, рассуждения или вопросы. Сразу "
                    + "переходи к содержанию. ";
    interface Listener {
        void onStateChanged();
    }

    private static final Set<String> STOP_WORDS = new HashSet<>();
    private static final Set<Long> SUMMARIZING = ConcurrentHashMap.newKeySet();
    private static final Map<Long, String> PENDING_SUMMARIES = new ConcurrentHashMap<>();
    private static final AtomicBoolean SESSION_ACTIVE = new AtomicBoolean(false);
    private static volatile long SESSION_FEED_ID = -1L;
    private static final AtomicBoolean CANCELLED = new AtomicBoolean(false);
    private static final List<Listener> LISTENERS = new CopyOnWriteArrayList<>();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    static {
        Collections.addAll(STOP_WORDS,
                "и", "в", "во", "не", "что", "он", "на", "я", "с", "со", "как", "а",
                "то", "все", "она", "так", "его", "но", "да", "ты", "к", "у", "же",
                "вы", "за", "бы", "по", "только", "ее", "мне", "было", "вот", "от",
                "меня", "еще", "нет", "о", "из", "ему", "теперь", "когда", "даже",
                "ну", "вдруг", "ли", "если", "уже", "или", "ни", "быть", "был",
                "него", "до", "вас", "нибудь", "опять", "уж", "вам", "ведь", "там",
                "потом", "себя", "ничего", "ей", "может", "они", "тут", "где", "есть",
                "надо", "ней", "для", "мы", "тебя", "их", "чем", "была", "сам", "чтоб",
                "без", "будто", "чего", "раз", "тоже", "себе", "под", "будет", "ж",
                "тогда", "кто", "этот", "того", "потому", "этого", "какой", "совсем",
                "ним", "здесь", "этом", "один", "почти", "мой", "тем", "чтобы", "нее",
                "сейчас", "были", "куда", "зачем", "всех", "никогда", "можно", "при",
                "наконец", "два", "об", "другой", "хоть", "после", "над", "больше",
                "тот", "через", "эти", "нас", "про", "всего", "них", "какая", "много",
                "разве", "три", "эту", "моя", "впрочем", "хорошо", "свою", "этой",
                "перед", "иногда", "лучше", "чуть", "том", "нельзя", "такой", "им",
                "более", "всегда", "конечно", "всю", "между",
                "the", "and", "for", "that", "with", "from", "this", "have", "been",
                "were", "will", "would", "their", "they", "them", "then", "than",
                "when", "where", "which", "while", "into", "about", "after", "before",
                "over", "under", "more", "most", "some", "such", "only", "also", "just",
                "very", "can", "could", "should", "not", "but", "are", "was", "has",
                "had", "you", "your", "our", "its", "his", "her", "she", "he", "it",
                "is", "of", "to", "in", "on", "at", "by", "as", "or", "an", "a");
    }

    private RssSummarizer() {
    }

    static int getMode(Context context) {
        if (context == null) return MODE_NONE;
        SharedPreferences prefs = context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String value = prefs.getString(KEY_SUMMARY_MODE, null);
        if ("short".equals(value)) return MODE_SHORT;
        if ("smart".equals(value)) return MODE_SMART;
        if ("none".equals(value)) return MODE_NONE;
        if (prefs.getBoolean(KEY_SUMMARY_ENABLED, false)) {
            return QwenModel.isInstalled(context) ? MODE_SMART : MODE_SHORT;
        }
        return MODE_NONE;
    }

    static void setMode(Context context, int mode) {
        if (context == null) return;
        String value = mode == MODE_SMART ? "smart"
                : (mode == MODE_SHORT ? "short" : "none");
        context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY_SUMMARY_MODE, value)
                .putBoolean(KEY_SUMMARY_ENABLED, mode != MODE_NONE).apply();
    }

    static boolean isEnabled(Context context) {
        return getMode(context) != MODE_NONE;
    }

    static boolean isAnySummarizing() {
        return !SUMMARIZING.isEmpty();
    }

    static boolean isUpdateSessionActive() {
        return SESSION_ACTIVE.get();
    }

    static boolean isFeedInUpdateSession(long feedId) {
        if (!SESSION_ACTIVE.get()) return false;
        long onlyFeed = SESSION_FEED_ID;
        return onlyFeed < 0 || onlyFeed == feedId;
    }

    static String getPendingSummary(long feedId) {
        return PENDING_SUMMARIES.get(feedId);
    }

    static void beginSession(Context context) {
        beginSessionFor(context, -1L);
    }

    private static void beginFeedSession(Context context, long feedId) {
        beginSessionFor(context, feedId);
    }

    private static void beginSessionFor(Context context, long onlyFeedId) {
        if (context == null || !isEnabled(context)) return;
        PENDING_SUMMARIES.clear();
        SESSION_FEED_ID = onlyFeedId;
        SESSION_ACTIVE.set(true);
        notifyStateChanged();
        AppLog.log("RSS", "summary session begin mode=" + getMode(context)
                + " feed=" + onlyFeedId);
    }

    static void commitSession(Context context) {
        if (context == null) return;
        long now = System.currentTimeMillis();
        for (Map.Entry<Long, String> entry : PENDING_SUMMARIES.entrySet()) {
            String summary = entry.getValue();
            if (summary != null && !summary.trim().isEmpty()) {
                RssStore.updateFeedSummary(context, entry.getKey(), summary, now);
                AppLog.log("RSS", "summary committed feed=" + entry.getKey()
                        + " text=" + summary);
            }
        }
        PENDING_SUMMARIES.clear();
        SESSION_ACTIVE.set(false);
        SESSION_FEED_ID = -1L;
        notifyStateChanged();
    }

    static void resetCancel() {
        CANCELLED.set(false);
        QwenModel.resetCancellation();
    }

    static void cancelAll() {
        CANCELLED.set(true);
        QwenModel.cancelGeneration();
        boolean changed = !SUMMARIZING.isEmpty() || SESSION_ACTIVE.get()
                || !PENDING_SUMMARIES.isEmpty();
        SUMMARIZING.clear();
        PENDING_SUMMARIES.clear();
        SESSION_ACTIVE.set(false);
        SESSION_FEED_ID = -1L;
        if (changed) notifyStateChanged();
        AppLog.log("RSS", "summarization cancelled by user");
    }

    private static void notifyStateChanged() {
        MAIN.post(() -> {
            for (Listener listener : LISTENERS) {
                try {
                    listener.onStateChanged();
                } catch (Exception ignored) {
                    // A dismissed screen must not break summarization.
                }
            }
        });
    }

    static void registerListener(Listener listener) {
        if (listener != null && !LISTENERS.contains(listener)) LISTENERS.add(listener);
    }

    static void unregisterListener(Listener listener) {
        if (listener != null) LISTENERS.remove(listener);
    }

    static boolean isSummarizing(long feedId) {
        return SUMMARIZING.contains(feedId);
    }

    private static void setSummarizing(long feedId, boolean active) {
        boolean changed = active ? SUMMARIZING.add(feedId) : SUMMARIZING.remove(feedId);
        if (!changed) return;
        notifyStateChanged();
    }

    static void summarizeAll(Context context) {
        if (context == null) return;
        resetCancel();
        beginSession(context);
        List<RssStore.Feed> feeds = RssStore.getFeeds(context);
        for (RssStore.Feed feed : feeds) {
            if (CANCELLED.get()) break;
            summarizeFeed(context, feed.id);
        }
        if (CANCELLED.get()) {
            PENDING_SUMMARIES.clear();
            SESSION_ACTIVE.set(false);
            SESSION_FEED_ID = -1L;
            notifyStateChanged();
        } else {
            commitSession(context);
        }
    }

    static String summarizeArticle(Context context, String title, String text) {
        if (context == null) return "";
        String cleanText = text == null ? "" : text.trim();
        if (cleanText.isEmpty()) return "";
        if (cleanText.length() > 9000) cleanText = cleanText.substring(0, 9000);
        String cleanTitle = title == null ? "" : title.trim();
        if (QwenModel.isInstalled(context)) {
            String prompt = "<|im_start|>system\n"
                    + "Ты — помощник для содержательного краткого описания статей. "
                    + "Прочитай ВЕСЬ переданный полный текст статьи и напиши ТОЛЬКО "
                    + "готовое краткое содержание в двух-трёх предложениях на языке "
                    + "статьи. Охвати максимум важной информации из полного текста: "
                    + "главную тему, ключевые тезисы, важные детали, аргументы и выводы. "
                    + "Опирайся только на текст статьи. " + ONLY_RESULT_RULES
                    + "Можно использовать простое форматирование жирным, курсивом и кодом; "
                    + "не используй списки, заголовки, таблицы, HTML и сложные конструкции. "
                    + "Пиши одним связным текстом без отдельных блоков и подзаголовков. Не "
                    + "упоминай название сайта или ресурса, если оно не является частью "
                    + "содержания статьи. Выведи только готовый текст описания.<|im_end|>\n"
                    + "<|im_start|>user\n"
                    + (cleanTitle.isEmpty() ? "" : "Заголовок: " + cleanTitle + "\n")
                    + "Полный текст статьи:\n" + cleanText
                    + "\n<|im_end|>\n<|im_start|>assistant\n<think>\n\n</think>\n\n";
            try {
                String generated = QwenModel.summarize(context, prompt, 160);
                String cleaned = cleanGenerated(generated, 3);
                if (!cleaned.isEmpty()) return cleaned;
            } catch (Throwable failure) {
                AppLog.log("RSS", "article qwen summary failed: " + failure);
            }
        }
        RssStore.Entry temp = new RssStore.Entry();
        temp.title = cleanTitle;
        temp.extractedText = cleanText;
        java.util.List<RssStore.Entry> list = new java.util.ArrayList<>();
        list.add(temp);
        return summarizeEntries(list);
    }

    static String summarizeFeed(Context context, long feedId) {
        if (context == null || feedId <= 0) return "";
        if (CANCELLED.get()) return "";
        boolean startedHere = !SESSION_ACTIVE.get();
        if (startedHere) beginFeedSession(context, feedId);
        setSummarizing(feedId, true);
        try {
        List<RssStore.Entry> entries = RssStore.getEntries(context, feedId);
        if (CANCELLED.get()) return "";
        int mode = getMode(context);
        String summary = null;
        if (mode == MODE_SMART && !entries.isEmpty() && QwenModel.isInstalled(context)) {
            try {
                long started = System.currentTimeMillis();
                List<String> candidates = extractCandidateTopics(entries);
                String language = detectLanguage(entries);
                BlogTopics selected = selectBlogTopics(context, entries,
                        candidates, language);
                if (CANCELLED.get()) return "";
                summary = buildTemplateBlogSummary(selected, language);
                AppLog.log("RSS", "summary hybrid feed=" + feedId
                        + " ms=" + (System.currentTimeMillis() - started)
                        + " entries=" + entries.size()
                        + " language=" + language
                        + " category=" + selected.category
                        + " topics=" + selected.topics
                        + " ok=" + (summary != null && !summary.isEmpty()));
            } catch (Throwable failure) {
                AppLog.log("RSS", "summary hybrid failed feed=" + feedId
                        + " error=" + failure);
            }
        }
        if (CANCELLED.get()) return "";
        if (summary == null || summary.isEmpty()) {
            summary = summarizeEntries(entries);
        }
        if (!summary.isEmpty() && !CANCELLED.get()) {
            PENDING_SUMMARIES.put(feedId, summary);
            AppLog.log("RSS", "summary prepared feed=" + feedId + " text=" + summary);
        }
        return summary;
        } finally {
            setSummarizing(feedId, false);
            if (startedHere && !CANCELLED.get()) commitSession(context);
        }
    }

    private static final class BlogTopics {
        String category = "";
        final List<String> topics = new ArrayList<>();
    }

    private static List<String> extractCandidateTopics(List<RssStore.Entry> entries) {
        String language = detectLanguage(entries);
        Map<String, Integer> counts = new HashMap<>();
        Map<String, String> display = new HashMap<>();
        for (RssStore.Entry entry : entries) {
            if (entry == null) continue;
            addTopicPhrases(counts, display, clean(entry.title), 3, language);
            String body = clean(firstNonEmpty(entry.extractedText, entry.content,
                    entry.summary));
            if (body.length() > 2400) body = body.substring(0, 2400);
            addTopicPhrases(counts, display, body, 1, language);
        }
        List<Map.Entry<String, Double>> scored = new ArrayList<>();
        for (Map.Entry<String, Integer> item : counts.entrySet()) {
            String key = item.getKey();
            int words = key.trim().split("\\s+").length;
            double score = item.getValue() * (words >= 2 ? 2.4 : 1.0);
            scored.add(new java.util.AbstractMap.SimpleEntry<>(key, score));
        }
        scored.sort((left, right) -> {
            int cmp = Double.compare(right.getValue(), left.getValue());
            if (cmp != 0) return cmp;
            return left.getKey().compareTo(right.getKey());
        });
        List<String> result = new ArrayList<>();
        for (Map.Entry<String, Double> item : scored) {
            if (result.size() >= 10) break;
            String candidate = item.getKey();
            if (isRedundantTopic(candidate, result)) continue;
            String shown = display.get(candidate);
            result.add(shown == null || shown.trim().isEmpty() ? candidate : shown);
        }
        return result;
    }

    private static void addTopicPhrases(Map<String, Integer> counts,
                                        Map<String, String> display,
                                        String text, int weight, String language) {
        if (text == null || text.isEmpty()) return;
        if ("zh".equals(language)) {
            StringBuilder han = new StringBuilder();
            for (int i = 0; i < text.length(); i++) {
                char c = text.charAt(i);
                if (Character.UnicodeScript.of(c) == Character.UnicodeScript.HAN) {
                    han.append(c);
                } else {
                    addHanPhrases(counts, display, han.toString(), weight);
                    han.setLength(0);
                }
            }
            addHanPhrases(counts, display, han.toString(), weight);
            return;
        }
        String[] clauses = text.split("[.!?…。！？,;:\\n\\r\\t—–()\\[\\]{}«»\"/]+");
        for (String clause : clauses) {
            if (clause == null) continue;
            List<String> words = new ArrayList<>();
            String lower = clause.toLowerCase(Locale.ROOT);
            String[] rawTokens = lower.split("[^\\p{L}\\p{N}]+");
            for (String token : rawTokens) {
                if (token == null || token.length() < 3) continue;
                if (STOP_WORDS.contains(token)) continue;
                boolean hasLetter = false;
                for (int i = 0; i < token.length(); i++) {
                    if (Character.isLetter(token.charAt(i))) {
                        hasLetter = true;
                        break;
                    }
                }
                if (!hasLetter) continue;
                words.add(token);
            }
            for (String word : words) {
                addTopicCount(counts, display, word, word, weight);
            }
            for (int i = 0; i + 1 < words.size(); i++) {
                String phrase = words.get(i) + " " + words.get(i + 1);
                addTopicCount(counts, display, phrase, phrase, weight);
            }
        }
    }

    private static void addHanPhrases(Map<String, Integer> counts,
                                      Map<String, String> display,
                                      String han, int weight) {
        if (han == null || han.length() < 2) return;
        for (int size = 2; size <= 4; size++) {
            for (int i = 0; i + size <= han.length(); i++) {
                String phrase = han.substring(i, i + size);
                addTopicCount(counts, display, phrase, phrase,
                        weight * (size == 2 ? 1 : 2));
            }
        }
    }

    private static void addTopicCount(Map<String, Integer> counts,
                                      Map<String, String> display,
                                      String key, String shown, int weight) {
        if (key == null || key.isEmpty()) return;
        counts.put(key, counts.getOrDefault(key, 0) + Math.max(1, weight));
        if (!display.containsKey(key) || shown.length() < display.get(key).length()) {
            display.put(key, shown);
        }
    }

    private static boolean isRedundantTopic(String candidate, List<String> chosen) {
        String norm = candidate.toLowerCase(Locale.ROOT).trim();
        if (norm.isEmpty()) return true;
        String[] words = norm.split("\\s+");
        for (String existing : chosen) {
            String prev = existing.toLowerCase(Locale.ROOT).trim();
            if (prev.isEmpty()) continue;
            if (prev.equals(norm)) return true;
            if (prev.contains(norm) || norm.contains(prev)) return true;
            String[] prevWords = prev.split("\\s+");
            if (words.length == 1 && prevWords.length > 1
                    && prev.contains(norm)) return true;
        }
        return false;
    }

    private static String detectLanguage(List<RssStore.Entry> entries) {
        int cyr = 0;
        int han = 0;
        int latin = 0;
        for (RssStore.Entry entry : entries) {
            if (entry == null) continue;
            String sample = clean(entry.title) + " " + clean(firstNonEmpty(
                    entry.summary, entry.content, entry.extractedText));
            int limit = Math.min(sample.length(), 1200);
            for (int i = 0; i < limit; i++) {
                char c = sample.charAt(i);
                if (!Character.isLetter(c)) continue;
                Character.UnicodeScript script = Character.UnicodeScript.of(c);
                if (script == Character.UnicodeScript.CYRILLIC) cyr++;
                else if (script == Character.UnicodeScript.HAN) han++;
                else if (script == Character.UnicodeScript.LATIN) latin++;
            }
        }
        if (han > cyr && han > latin) return "zh";
        if (cyr >= latin && cyr > 0) return "ru";
        return "en";
    }

    private static BlogTopics selectBlogTopics(Context context,
                                               List<RssStore.Entry> entries,
                                               List<String> candidates,
                                               String language) {
        BlogTopics result = new BlogTopics();
        List<String> chosen = new ArrayList<>();
        String category = "";
        if (QwenModel.isInstalled(context) && !candidates.isEmpty()) {
            String prompt = buildTopicPrompt(entries, candidates, language);
            if (!prompt.isEmpty()) {
                try {
                    String raw = QwenModel.summarize(context, prompt, 80);
                    if (CANCELLED.get()) return result;
                    BlogTopics parsed = parseTopicResponse(raw);
                    category = parsed.category;
                    for (String topic : parsed.topics) {
                        if (chosen.size() >= 5) break;
                        if (!isDuplicateTopic(topic, chosen)) chosen.add(topic);
                    }
                } catch (Throwable failure) {
                    AppLog.log("RSS", "topic qwen failed: " + failure);
                }
            }
        }
        for (String candidate : candidates) {
            if (chosen.size() >= 5) break;
            String topic = cleanTopic(candidate);
            if (topic.isEmpty()) continue;
            if (!isDuplicateTopic(topic, chosen)) chosen.add(topic);
        }
        if (chosen.size() > 5) chosen = new ArrayList<>(chosen.subList(0, 5));
        if (category == null || category.trim().isEmpty()) {
            if (!chosen.isEmpty()) category = chosen.get(0);
        }
        result.category = cleanTopic(category == null ? "" : category);
        result.topics.addAll(chosen);
        return result;
    }

    private static String buildTopicPrompt(List<RssStore.Entry> entries,
                                           List<String> candidates,
                                           String language) {
        StringBuilder user = new StringBuilder();
        user.append("Статьи:\n");
        int count = 0;
        int total = 0;
        for (RssStore.Entry entry : entries) {
            if (entry == null) continue;
            String title = clean(entry.title);
            if (title.isEmpty()) continue;
            if (title.length() > 120) title = title.substring(0, 120) + "…";
            if (total + title.length() > 3200) continue;
            total += title.length() + 4;
            count++;
            user.append(count).append(". ").append(title).append("\n");
        }
        if (!candidates.isEmpty()) {
            user.append("Ключевые слова: ");
            for (int i = 0; i < Math.min(12, candidates.size()); i++) {
                if (i > 0) user.append(", ");
                user.append(candidates.get(i));
            }
            user.append("\n");
        }
        if (count == 0 && candidates.isEmpty()) return "";
        return "<|im_start|>system\n"
                + "Ты выбираешь направление и темы сайта по статьям. Выбери одно "
                + "короткое направление и 3–5 коротких тем на языке статей. Темы "
                + "должны быть короткими назывными словосочетаниями, без предложений "
                + "и пояснений. Ответь строго двумя строками:\n"
                + "КАТЕГОРИЯ: <направление>\n"
                + "ТЕМЫ: <тема 1>, <тема 2>, <тема 3>\n"
                + "Только эти две строки, без markdown, комментариев и других слов."
                + "<|im_end|>\n"
                + "<|im_start|>user\n" + user
                + "<|im_end|>\n<|im_start|>assistant\n<think>\n\n</think>\n\n";
    }

    private static BlogTopics parseTopicResponse(String raw) {
        BlogTopics result = new BlogTopics();
        if (raw == null) return result;
        String value = raw.replace("<|im_end|>", "\n").replace("\r\n", "\n")
                .replace('\r', '\n');
        String categoryLine = null;
        String topicsLine = null;
        for (String line : value.split("\n", -1)) {
            String trimmed = line == null ? "" : line.trim();
            if (trimmed.isEmpty()) continue;
            if (trimmed.matches("(?iu)^(?:категория|направление|category)\\s*[:：].*$")) {
                categoryLine = trimmed.replaceFirst(
                        "(?iu)^(?:категория|направление|category)\\s*[:：]\\s*", "");
            } else if (trimmed.matches("(?iu)^(?:темы|topics?)\\s*[:：].*$")) {
                topicsLine = trimmed.replaceFirst(
                        "(?iu)^(?:темы|topics?)\\s*[:：]\\s*", "");
            }
        }
        if (categoryLine == null) {
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("(?iu)(?:категория|направление|category)\\s*[:：]\\s*([^\\n]+)")
                    .matcher(value);
            if (m.find()) categoryLine = m.group(1);
        }
        if (topicsLine == null) {
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("(?iu)(?:темы|topics?)\\s*[:：]\\s*([^\\n]+)")
                    .matcher(value);
            if (m.find()) topicsLine = m.group(1);
        }
        result.category = cleanTopic(categoryLine == null ? "" : categoryLine);
        if (topicsLine != null) {
            String[] parts = topicsLine.split("[,;，、]");
            for (String part : parts) {
                String topic = cleanTopic(part);
                if (!topic.isEmpty() && result.topics.size() < 5) {
                    result.topics.add(topic);
                }
            }
        }
        return result;
    }

    private static String cleanTopic(String value) {
        if (value == null) return "";
        String result = value.replace("<|im_end|>", " ").replace('\u00a0', ' ').trim();
        result = result.replaceAll("(?i)^(?:[-*•]+|\\d+[.)])\\s*", "");
        result = result.replaceAll("^[\"'«»“”]+|[\"'«»“”]+$", "").trim();
        result = result.replaceAll("[.!?…;:：]+$", "").trim();
        if (result.length() > 80) result = result.substring(0, 80).trim();
        if (result.contains("<") || result.contains(">")) return "";
        if (result.matches("(?iu)^(?:конечно|вот|ниже|категория|направление|"
                + "темы?|topics?|category|тема\\s*\\d+|topic\\s*\\d+)$")) {
            return "";
        }
        return result;
    }

    private static boolean isDuplicateTopic(String topic, List<String> topics) {
        if (topic == null || topic.trim().isEmpty()) return true;
        String norm = topic.toLowerCase(Locale.ROOT).trim();
        for (String existing : topics) {
            String other = existing.toLowerCase(Locale.ROOT).trim();
            if (other.equals(norm) || other.contains(norm) || norm.contains(other)) {
                return true;
            }
        }
        return false;
    }

    private static String buildTemplateBlogSummary(BlogTopics selected, String language) {
        if (selected == null || selected.topics.isEmpty()) return "";
        List<String> topics = new ArrayList<>();
        for (String topic : selected.topics) {
            String clean = cleanTopic(topic);
            if (!clean.isEmpty() && !isDuplicateTopic(clean, topics)) topics.add(clean);
        }
        if (topics.isEmpty()) return "";
        String category = cleanTopic(selected.category == null ? "" : selected.category);
        if (category.isEmpty() && !topics.isEmpty()) category = topics.get(0);
        List<String> first = topics.subList(0, Math.min(3, topics.size()));
        List<String> extra = topics.size() > 3
                ? topics.subList(3, Math.min(5, topics.size())) : new ArrayList<>();
        if ("zh".equals(language)) {
            StringBuilder out = new StringBuilder();
            out.append("主要介绍“").append(joinTopicsZh(first)).append("”等主题。");
            if (!extra.isEmpty()) {
                out.append("还涉及“").append(joinTopicsZh(extra)).append("”。");
            }
            if (!category.isEmpty()) {
                out.append("主要方向是").append(category).append("。");
            }
            return out.toString();
        }
        if ("ru".equals(language)) {
            StringBuilder out = new StringBuilder();
            out.append("Рассказывает о темах «").append(joinTopicsRu(first)).append("».");
            if (!extra.isEmpty()) {
                out.append(" Часто затрагивает темы «").append(joinTopicsRu(extra)).append("».");
            }
            if (!category.isEmpty()) {
                out.append(" Основная направленность — ").append(category).append(".");
            }
            return out.toString();
        }
        StringBuilder out = new StringBuilder();
        out.append("Covers topics such as \"").append(joinTopicsEn(first)).append("\".");
        if (!extra.isEmpty()) {
            out.append(" It also touches on \"").append(joinTopicsEn(extra)).append("\".");
        }
        if (!category.isEmpty()) {
            out.append(" The main focus is ").append(category).append(".");
        }
        return out.toString();
    }

    private static String joinTopicsRu(List<String> values) {
        return joinTopics(values, " и ");
    }

    private static String joinTopicsZh(List<String> values) {
        return joinTopics(values, "、");
    }

    private static String joinTopicsEn(List<String> values) {
        if (values.size() <= 1) return values.isEmpty() ? "" : values.get(0);
        if (values.size() == 2) return values.get(0) + "\" and \"" + values.get(1);
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < values.size(); i++) {
            if (i > 0) out.append(i == values.size() - 1 ? "\" and \"" : "\", \"");
            out.append(values.get(i));
        }
        return out.toString();
    }

    private static String joinTopics(List<String> values, String lastJoin) {
        if (values.isEmpty()) return "";
        if (values.size() == 1) return values.get(0);
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < values.size(); i++) {
            if (i > 0) out.append(i == values.size() - 1 ? lastJoin : ", ");
            out.append(values.get(i));
        }
        return out.toString();
    }

    private static final java.util.regex.Pattern BLOG_META_SENTENCE =
            java.util.regex.Pattern.compile("(?iu)(?:загруженн\\w*\\s+стат|"
                    + "электронн\\w*\\s+верси|внешн\\w*\\s+знани|"
                    + "не\\s+использую|я\\s+использую|"
                    + "для\\s+чтения\\s+онлайн|доступн\\w*\\s+стат|"
                    + "содержит\\s+\\d+\\s+(?:загруженн\\w*\\s+)?стат|"
                    + "конечно|сейчас\\s+расскажу|как\\s+это\\s+может\\s+быть|"
                    + "выведи\\s+только|готовый\\s+текст|"
                    + "материалы\\s+ниже|на\\s+основе\\s+предоставленных)");

    private static String cleanGeneratedBlog(String raw, int maxSentences, int maxChars) {
        if (raw == null) return "";
        String value = stripChatter(raw);
        value = value.replaceAll("\\s+", " ").trim();
        while (value.startsWith("\"") || value.startsWith("«")) {
            value = value.substring(1).trim();
        }
        while (value.endsWith("\"") || value.endsWith("»")) {
            value = value.substring(0, value.length() - 1).trim();
        }
        java.util.regex.Matcher sentenceMatcher = java.util.regex.Pattern
                .compile("[^.!?…。！？]+[.!?…。！？]?").matcher(value);
        StringBuilder limited = new StringBuilder();
        int count = 0;
        while (sentenceMatcher.find() && count < Math.max(1, maxSentences)) {
            String sentence = sentenceMatcher.group().trim();
            if (sentence.isEmpty()) continue;
            if (BLOG_META_SENTENCE.matcher(sentence).find()) continue;
            if (limited.length() > 0) limited.append(' ');
            limited.append(sentence);
            count++;
        }
        value = limited.length() > 0 ? limited.toString().trim() : "";
        if (value.length() > maxChars) value = value.substring(0, maxChars).trim();
        value = capitalizeFirst(value);
        return value.isEmpty() ? "" : ensureSentence(value);
    }

    private static String stripChatter(String raw) {
        if (raw == null) return "";
        String value = raw;
        int thinkEnd = value.lastIndexOf("</think>");
        if (thinkEnd >= 0) value = value.substring(thinkEnd + "</think>".length());
        value = value.replace("<think>", " ")
                .replace("</think>", " ")
                .replace("<|im_end|>", " ").replace("\u00a0", " ");
        value = value.replaceAll("(?is)^\\s*(?:конечно(?:\\s+же)?|разумеется|хорошо|"
                + "итак|sure|of course|ok|okay)[\\s,!.:：-]+(?:сейчас\\s+)?"
                + "(?:расскажу|опишу|подготовлю|подготовил|покажу|изложу|дам|вот)"
                + "[^.!?…\\n]{0,140}[.!?…]?\\s*", "");
        value = value.replaceAll("(?is)^\\s*(?:вот|ниже)\\s+(?:краткое\\s+)?"
                + "(?:описание|анализ|результат|ответ|итог)[^:：\\n]{0,80}"
                + "[:：\\n]\\s*", "");
        value = value.replaceAll("(?is)^\\s*(?:вот|ниже|here is|here's|sure|"
                + "of course)[^:：\\n]{0,120}[:：\\n]\\s*", "");
        value = value.replaceAll("(?i)^(?:вот|конечно|хорошо|итак|краткое описание|"
                + "описание|анализ|рассуждение|комментарий|примечание|пояснение|"
                + "summary|here is|analysis|reasoning|note)[^:：\\n]{0,80}"
                + "[:：]\\s*", "");
        value = value.replaceAll("(?i)(?:примечание|комментарий|анализ|пояснение|"
                + "reasoning|commentary|note)\\s*[:：].*$", " ");
        value = value.replaceAll("(?iu)(^|[.!?…]\\s+|\\n)\\s*"
                + "(?:в\\s+целом|в\\s+общем|основные\\s+(?:идеи|направления|темы)|"
                + "главные\\s+(?:идеи|темы|направления)|ключевые\\s+(?:идеи|темы)|"
                + "категория|тематика|направление|темы|идеи)"
                + "\\s*[:：—-]\\s*", "$1");
        value = value.replaceAll("(?iu)(^|[.!?…]\\s+|\\n)\\s*"
                + "(?:в\\s+целом|в\\s+общем)\\s*[,:—-]\\s*", "$1");
        return value;
    }

    private static String cleanGenerated(String raw, int maxSentences) {
        return cleanGenerated(raw, maxSentences, 420);
    }

    private static String cleanGenerated(String raw, int maxSentences, int maxChars) {
        if (raw == null) return "";
        String value = stripChatter(raw);
        value = value.replaceAll("\\s+", " ").trim();
        while (value.startsWith("\"") || value.startsWith("'")
                || value.startsWith("«")) {
            value = value.substring(1).trim();
        }
        while (value.endsWith("\"") || value.endsWith("'")
                || value.endsWith("»")) {
            value = value.substring(0, value.length() - 1).trim();
        }
        java.util.regex.Matcher sentenceMatcher = java.util.regex.Pattern
                .compile("[^.!?…。！？]+[.!?…。！？]?").matcher(value);
        StringBuilder limited = new StringBuilder();
        int count = 0;
        while (sentenceMatcher.find() && count < Math.max(1, maxSentences)) {
            String sentence = sentenceMatcher.group().trim();
            if (sentence.isEmpty()) continue;
            if (limited.length() > 0) limited.append(' ');
            limited.append(sentence);
            count++;
        }
        value = limited.length() > 0 ? limited.toString().trim() : value;
        if (value.length() > maxChars) value = value.substring(0, maxChars).trim();
        value = capitalizeFirst(value);
        return value.isEmpty() ? "" : ensureSentence(value);
    }

    private static String cleanGeneratedBlocks(String raw, int maxChars) {
        if (raw == null) return "";
        String value = stripChatter(raw).replace("\r\n", "\n").replace('\r', '\n');
        StringBuilder out = new StringBuilder();
        String[] lines = value.split("\n", -1);
        boolean lastBlank = true;
        for (String rawLine : lines) {
            String line = rawLine == null ? "" : rawLine;
            String trimmed = line.trim();
            if (trimmed.isEmpty()) {
                if (!lastBlank && out.length() > 0) out.append('\n');
                lastBlank = true;
                continue;
            }
            if (out.length() > 0 && out.charAt(out.length() - 1) != '\n') out.append('\n');
            out.append(trimmed);
            lastBlank = false;
        }
        value = out.toString().trim();
        while (value.startsWith("\"") || value.startsWith("«")) {
            value = value.substring(1).trim();
        }
        while (value.endsWith("\"") || value.endsWith("»")) {
            value = value.substring(0, value.length() - 1).trim();
        }
        if (value.length() > maxChars) value = value.substring(0, maxChars).trim();
        return value.isEmpty() ? "" : ensureSentence(value);
    }

    static String summarizeEntries(List<RssStore.Entry> entries) {
        if (entries == null || entries.isEmpty()) return "";
        List<String> sentences = new ArrayList<>();
        List<String> fallbackTitles = new ArrayList<>();
        int taken = 0;
        for (RssStore.Entry entry : entries) {
            if (entry == null || taken >= 12) continue;
            taken++;
            String title = clean(entry.title);
            if (!title.isEmpty() && fallbackTitles.size() < 3) fallbackTitles.add(title);
            String body = firstNonEmpty(entry.extractedText, entry.content, entry.summary);
            if (body == null) continue;
            String[] parts = clean(body).split("(?<=[.!?…。！？])\\s+|\\n+");
            int added = 0;
            for (String part : parts) {
                String sentence = clean(part);
                if (sentence.length() < 35 || sentence.length() > 260) continue;
                if (!sentences.contains(sentence)) sentences.add(sentence);
                added++;
                if (added >= 3) break;
            }
        }
        if (sentences.isEmpty()) {
            if (fallbackTitles.isEmpty()) return "";
            StringBuilder out = new StringBuilder();
            for (int i = 0; i < Math.min(2, fallbackTitles.size()); i++) {
                if (out.length() > 0) out.append(". ");
                out.append(fallbackTitles.get(i));
            }
            return ensureSentence(out.toString());
        }
        Map<String, Integer> frequencies = new HashMap<>();
        List<List<String>> tokensList = new ArrayList<>();
        for (String sentence : sentences) {
            List<String> tokens = tokens(sentence);
            tokensList.add(tokens);
            for (String token : tokens) {
                frequencies.put(token, frequencies.getOrDefault(token, 0) + 1);
            }
        }
        final Map<String, Double> scores = new HashMap<>();
        for (int i = 0; i < sentences.size(); i++) {
            List<String> tokens = tokensList.get(i);
            double score = 0.0;
            for (String token : tokens) score += frequencies.getOrDefault(token, 0);
            score = score / Math.sqrt(Math.max(1, tokens.size()));
            if (i < 3) score *= 1.12;
            scores.put(sentences.get(i), score);
        }
        List<String> ranked = new ArrayList<>(sentences);
        Collections.sort(ranked, new Comparator<String>() {
            @Override
            public int compare(String left, String right) {
                return Double.compare(scores.getOrDefault(right, 0.0),
                        scores.getOrDefault(left, 0.0));
            }
        });
        List<String> chosen = new ArrayList<>();
        int totalLength = 0;
        for (String sentence : ranked) {
            if (chosen.size() >= 2 || totalLength >= 320) break;
            if (sentence.length() > 220 && chosen.size() >= 1) continue;
            chosen.add(sentence);
            totalLength += sentence.length();
        }
        Collections.sort(chosen, new Comparator<String>() {
            @Override
            public int compare(String left, String right) {
                return Integer.compare(sentences.indexOf(left), sentences.indexOf(right));
            }
        });
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < chosen.size(); i++) {
            if (i > 0) out.append(' ');
            out.append(chosen.get(i));
        }
        return ensureSentence(out.toString());
    }

    private static String firstNonEmpty(String... values) {
        for (String value : values) {
            if (value != null && !value.trim().isEmpty()) return value;
        }
        return null;
    }

    private static String clean(String value) {
        if (value == null) return "";
        return RssFetcher.cleanHtml(value).replaceAll("\\s+", " ").trim();
    }

    private static List<String> tokens(String sentence) {
        List<String> result = new ArrayList<>();
        String lower = sentence.toLowerCase(Locale.ROOT);
        String[] parts = lower.split("[^\\p{L}\\p{N}]+");
        for (String part : parts) {
            if (part.length() < 3) continue;
            if (STOP_WORDS.contains(part)) continue;
            result.add(part);
        }
        return result;
    }

    private static String capitalizeFirst(String value) {
        if (value == null || value.isEmpty()) return value == null ? "" : value;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (Character.isLetter(c)) {
                if (Character.isLowerCase(c)) {
                    return value.substring(0, i) + Character.toUpperCase(c)
                            + value.substring(i + 1);
                }
                return value;
            }
        }
        return value;
    }

    private static String ensureSentence(String text) {
        String value = text.trim();
        if (value.isEmpty()) return "";
        char last = value.charAt(value.length() - 1);
        if (last != '.' && last != '!' && last != '?' && last != '…'
                && last != '。' && last != '！' && last != '？') {
            value += ".";
        }
        return value;
    }
}
