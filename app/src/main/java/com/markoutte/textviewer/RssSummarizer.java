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
    interface Listener {
        void onStateChanged();
    }

    private static final Set<String> STOP_WORDS = new HashSet<>();
    private static final Set<Long> SUMMARIZING = ConcurrentHashMap.newKeySet();
    private static final Map<Long, String> PENDING_SUMMARIES = new ConcurrentHashMap<>();
    private static final AtomicBoolean SESSION_ACTIVE = new AtomicBoolean(false);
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

    static String getPendingSummary(long feedId) {
        return PENDING_SUMMARIES.get(feedId);
    }

    static void beginSession(Context context) {
        if (context == null || !isEnabled(context)) return;
        PENDING_SUMMARIES.clear();
        SESSION_ACTIVE.set(true);
        notifyStateChanged();
        AppLog.log("RSS", "summary session begin mode=" + getMode(context));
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
                    + "Используй только текст статьи, не привлекай внешние знания и не "
                    + "додумывай факты. Не добавляй собственных рассуждений, анализа, "
                    + "комментариев, пояснений, оценок, вступлений вроде «Вот краткое "
                    + "содержание» или «Конечно». Не используй markdown, списки, кавычки "
                    + "и заголовки. Выведи только готовый текст описания.<|im_end|>\n"
                    + "<|im_start|>user\n"
                    + (cleanTitle.isEmpty() ? "" : "Заголовок: " + cleanTitle + "\n")
                    + "Полный текст статьи:\n" + cleanText
                    + "\n<|im_end|>\n<|im_start|>assistant\n";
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
        if (startedHere) beginSession(context);
        setSummarizing(feedId, true);
        try {
        List<RssStore.Entry> entries = RssStore.getEntries(context, feedId);
        if (CANCELLED.get()) return "";
        int mode = getMode(context);
        String summary = null;
        if (mode == MODE_SMART && !entries.isEmpty() && QwenModel.isInstalled(context)) {
            RssStore.Feed feed = RssStore.getFeed(context, feedId);
            String feedTitle = feed == null || feed.title == null ? "" : feed.title;
            String prompt = buildQwenPrompt(entries, feedTitle);
            if (!prompt.isEmpty()) {
                try {
                    long started = System.currentTimeMillis();
                    String generated = QwenModel.summarize(context, prompt, 96);
                    if (CANCELLED.get()) return "";
                    summary = cleanGenerated(generated, 2);
                    AppLog.log("RSS", "summary qwen feed=" + feedId
                            + " ms=" + (System.currentTimeMillis() - started)
                            + " ok=" + (summary != null && !summary.isEmpty()));
                } catch (Throwable failure) {
                    AppLog.log("RSS", "summary qwen failed feed=" + feedId
                            + " error=" + failure);
                }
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

    private static String buildQwenPrompt(List<RssStore.Entry> entries, String feedTitle) {
        StringBuilder user = new StringBuilder();
        if (feedTitle != null && !feedTitle.trim().isEmpty()) {
            user.append("Blog: ").append(clean(feedTitle)).append("\n");
        }
        user.append("Loaded articles:\n");
        int count = 0;
        for (RssStore.Entry entry : entries) {
            if (entry == null || count >= 8) continue;
            String title = clean(entry.title);
            String body = clean(firstNonEmpty(entry.extractedText, entry.content, entry.summary));
            if (title.isEmpty() && body.isEmpty()) continue;
            count++;
            user.append(count).append(". ");
            if (!title.isEmpty()) user.append(title).append("\n");
            if (!body.isEmpty()) {
                if (body.length() > 650) body = body.substring(0, 650) + "…";
                user.append("Text: ").append(body).append("\n");
            }
        }
        if (user.length() == 0) return "";
        return "<|im_start|>system\n"
                + "Ты — составитель описания блога. На основе ТОЛЬКО предоставленных "
                + "загруженных статей опиши, о чём этот блог в целом: его основные темы, "
                + "направленность и содержание. Не используй внешние знания, не добавляй "
                + "факты, которых нет в загруженных статьях, и не додумывай содержание. "
                + "Напиши не более двух коротких предложений на том же языке, что и статьи. "
                + "Не добавляй собственных рассуждений, анализа, комментариев, пояснений "
                + "или вступлений вроде «Вот описание блога» или «Конечно». Не используй "
                + "markdown, списки, кавычки и заголовки. Выведи только готовое описание "
                + "блога.<|im_end|>\n"
                + "<|im_start|>user\n" + user
                + "<|im_end|>\n<|im_start|>assistant\n";
    }

    private static String cleanGenerated(String raw, int maxSentences) {
        if (raw == null) return "";
        String value = raw.replace("<|im_end|>", " ").replace("\u00a0", " ");
        value = value.replaceAll("(?i)^(?:вот|конечно|хорошо|итак|краткое описание|"
                + "описание|анализ|рассуждение|комментарий|примечание|пояснение|"
                + "summary|here is|analysis|reasoning|note)[^:：\n]{0,80}[:：]\\s*", "");
        value = value.replaceAll("(?i)(?:примечание|комментарий|анализ|пояснение|"
                + "reasoning|commentary|note)\\s*[:：].*$", " ");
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
        if (value.length() > 420) value = value.substring(0, 420).trim();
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
