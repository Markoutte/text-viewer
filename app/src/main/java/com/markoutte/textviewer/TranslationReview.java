package com.markoutte.textviewer;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Prompting, parsing and diffing for local proofreading of a translation note. */
final class TranslationReview {

    static final class Suggestion {
        int start;
        int end;
        final String oldText;
        final String newText;
        final String reason;
        int displayStart;
        int displayEnd;

        Suggestion(int start, int end, String oldText, String newText, String reason) {
            this.start = start;
            this.end = end;
            this.oldText = oldText == null ? "" : oldText;
            this.newText = newText == null ? "" : newText;
            this.reason = reason == null ? "" : reason;
        }
    }

    private static final Pattern TOKEN_PATTERN = Pattern.compile(
            "\\s+|[\\p{L}\\p{N}_]+|[^\\s\\p{L}\\p{N}_]");

    private TranslationReview() {
    }

    static String buildPrompt(String sourceLanguage, String targetLanguage,
                              String sourceText, String targetText) {
        return buildPrompt(sourceLanguage, targetLanguage, sourceText, targetText, null);
    }

    static String buildPrompt(String sourceLanguage, String targetLanguage,
                              String sourceText, String targetText, String referenceText) {
        String sourceName = TranslationNote.modelLanguageName(sourceLanguage);
        String targetName = TranslationNote.modelLanguageName(targetLanguage);
        String source = truncate(sourceText, 4000);
        String target = truncate(targetText, 4000);
        String reference = truncate(referenceText, 4000);
        String referenceBlock = reference.trim().isEmpty() ? ""
                : "REFERENCE (" + targetName + "):\n" + reference + "\n\n";
        return "<|im_start|>system\n"
                + "You are checking a translation from " + sourceName + " to "
                + targetName + ". ORIGINAL is in " + sourceName + ". "
                + "TRANSLATION is in " + targetName + ". "
                + "Check that TRANSLATION correctly conveys ORIGINAL and is natural "
                + targetName + ". Every new value, every reason and the full corrected "
                + "text MUST be in " + targetName + ". NEVER translate back to "
                + sourceName + " and NEVER replace TRANSLATION with ORIGINAL. "
                + "Find real mistakes: wrong meaning, omissions, extra words, grammar, "
                + "spelling, punctuation, wrong terms or unnatural phrases. "
                + "Produce minimal edits: old is an exact substring of TRANSLATION, "
                + "new is its replacement in " + targetName + ". "
                + "If REFERENCE is provided, use it as an example of a careful "
                + "translation in " + targetName + ", but judge mistakes against "
                + "ORIGINAL and natural " + targetName + ". "
                + "Also put the full corrected TRANSLATION (in " + targetName
                + ") into corrected. "
                + "Return ONLY one-line valid JSON without markdown or explanation: "
                + "{\"edits\":[{\"old\":\"...\",\"new\":\"...\",\"reason\":\"...\"}],"
                + "\"corrected\":\"...\"}. "
                + "If TRANSLATION is already correct, return "
                + "{\"edits\":[],\"corrected\":\"<exact TRANSLATION>\"}."
                + "<|im_end|>\n"
                + "<|im_start|>user\n"
                + "ORIGINAL (" + sourceName + "):\n" + source + "\n\n"
                + "TRANSLATION (" + targetName + "):\n" + target + "\n\n"
                + referenceBlock
                + "<|im_end|>\n<|im_start|>assistant\n<think>\n\n</think>\n\n";
    }

    private static String truncate(String value, int max) {
        if (value == null) return "";
        if (value.length() <= max) return value;
        return value.substring(0, max);
    }

    /** Returns null when the model response is not valid JSON. */
    static List<Suggestion> parse(String response, String targetText,
                                  String targetLanguage, String sourceText) {
        if (response == null || targetText == null) return null;
        String cleaned = response.replaceAll("(?is)<think>.*?</think>", "")
                .replaceAll("(?is)<think>.*$", "")
                .replace("```json", "")
                .replace("```", "")
                .trim();
        int objectStart = cleaned.indexOf('{');
        int arrayStart = cleaned.indexOf('[');
        int start;
        char open;
        if (objectStart >= 0 && (arrayStart < 0 || objectStart < arrayStart)) {
            start = objectStart;
            open = '{';
        } else if (arrayStart >= 0) {
            start = arrayStart;
            open = '[';
        } else {
            return null;
        }
        int end = cleaned.lastIndexOf(open == '{' ? '}' : ']');
        if (end <= start) return null;
        String json = cleaned.substring(start, end + 1);
        JSONArray array = null;
        JSONObject root = null;
        String corrected = null;
        String rootReason = "";
        try {
            if (open == '[') {
                array = new JSONArray(json);
            } else {
                root = new JSONObject(json);
                array = root.optJSONArray("edits");
                if (array == null) array = root.optJSONArray("suggestions");
                if (array == null && root.has("old")) {
                    array = new JSONArray();
                    array.put(root);
                }
                corrected = firstNonEmpty(root, "corrected", "translation",
                        "revised", "corrected_translation", "text");
                rootReason = firstNonEmpty(root, "reason", "summary", "comment", "explanation");
            }
        } catch (Throwable ignored) {
            return null;
        }
        List<Suggestion> result = new ArrayList<>();
        boolean hadEditObjects = false;
        if (array != null) {
            for (int i = 0; i < array.length() && result.size() < 40; i++) {
                JSONObject item = array.optJSONObject(i);
                if (item == null) continue;
                hadEditObjects = true;
                String old = item.optString("old", "");
                if (old.isEmpty()) continue;
                String replacement = item.has("new")
                        ? item.optString("new", "")
                        : item.optString("replacement", "");
                if (old.equals(replacement)) continue;
                String reason = item.optString("reason", "").trim();
                if (reason.isEmpty()) reason = rootReason;
                int index = findOccurrence(targetText, old, result);
                String matchedOld = old;
                if (index < 0) {
                    String trimmed = old.trim();
                    if (!trimmed.isEmpty() && !trimmed.equals(old)) {
                        index = findOccurrence(targetText, trimmed, result);
                        if (index >= 0) matchedOld = trimmed;
                    }
                }
                if (index < 0) continue;
                result.add(new Suggestion(index, index + matchedOld.length(),
                        matchedOld, replacement, reason));
            }
        }
        if (result.isEmpty() && corrected != null) {
            String fixed = corrected.trim();
            if (!fixed.isEmpty() && !fixed.equals(targetText.trim())
                    && !fixed.equals(targetText)) {
                result.addAll(diffSuggestions(targetText, corrected, rootReason));
            }
        }
        if (result.isEmpty() && hadEditObjects) {
            // The model did suggest edits, but none could be matched to the text.
            return null;
        }
        if (!result.isEmpty()) {
            List<Suggestion> filtered = new ArrayList<>();
            for (Suggestion suggestion : result) {
                if (matchesTargetLanguage(suggestion.newText, targetLanguage, sourceText)) {
                    filtered.add(suggestion);
                }
            }
            if (filtered.isEmpty()) return null;
            result = filtered;
        }
        Collections.sort(result, Comparator.comparingInt(left -> left.start));
        return result;
    }

    static List<Suggestion> diffAgainstReference(String targetText, String referenceText,
                                                 String reason, String targetLanguage,
                                                 String sourceText) {
        List<Suggestion> suggestions = diffSuggestions(targetText, referenceText, reason);
        if (suggestions.isEmpty()) return suggestions;
        List<Suggestion> filtered = new ArrayList<>();
        for (Suggestion suggestion : suggestions) {
            if (matchesTargetLanguage(suggestion.newText, targetLanguage, sourceText)) {
                filtered.add(suggestion);
            }
        }
        return filtered;
    }

    private static boolean matchesTargetLanguage(String text, String targetLanguage,
                                                 String sourceText) {
        if (text == null || text.trim().isEmpty()) return true;
        if (sourceText != null && !sourceText.trim().isEmpty()
                && text.trim().equalsIgnoreCase(sourceText.trim())) {
            return false;
        }
        String target = TranslationNote.normalizeLanguage(targetLanguage, "en");
        int cyrillic = 0;
        int han = 0;
        int latin = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (!Character.isLetter(c)) continue;
            Character.UnicodeScript script = Character.UnicodeScript.of(c);
            if (script == Character.UnicodeScript.CYRILLIC) cyrillic++;
            else if (script == Character.UnicodeScript.HAN) han++;
            else if (script == Character.UnicodeScript.LATIN) latin++;
        }
        int letters = cyrillic + han + latin;
        if (letters == 0) return true;
        if ("ru".equals(target)) {
            return cyrillic > 0 && cyrillic >= latin && cyrillic >= han;
        }
        if ("zh".equals(target)) {
            return han > 0 && cyrillic == 0;
        }
        return latin > 0 && latin >= cyrillic && latin >= han;
    }

    private static String firstNonEmpty(JSONObject object, String... keys) {
        for (String key : keys) {
            String value = object.optString(key, "");
            if (value != null && !value.trim().isEmpty()) return value;
        }
        return "";
    }

    private static int findOccurrence(String target, String old,
                                      List<Suggestion> existing) {
        int from = 0;
        while (from <= target.length()) {
            int index = target.indexOf(old, from);
            if (index < 0) return -1;
            int end = index + old.length();
            boolean overlap = false;
            for (Suggestion suggestion : existing) {
                if (index < suggestion.end && end > suggestion.start) {
                    overlap = true;
                    break;
                }
            }
            if (!overlap) return index;
            from = index + 1;
        }
        return -1;
    }

    private static List<Suggestion> diffSuggestions(String target, String corrected,
                                                    String reason) {
        List<Suggestion> result = new ArrayList<>();
        if (target == null || corrected == null || target.equals(corrected)) return result;
        List<Token> targetTokens = tokenize(target);
        List<Token> correctedTokens = tokenize(corrected);
        if (targetTokens.isEmpty() || correctedTokens.isEmpty()
                || targetTokens.size() > 650 || correctedTokens.size() > 650) {
            result.add(new Suggestion(0, target.length(), target, corrected, reason));
            return result;
        }
        int n = targetTokens.size();
        int m = correctedTokens.size();
        int[][] lcs = new int[n + 1][m + 1];
        for (int i = n - 1; i >= 0; i--) {
            for (int j = m - 1; j >= 0; j--) {
                if (targetTokens.get(i).text.equals(correctedTokens.get(j).text)) {
                    lcs[i][j] = 1 + lcs[i + 1][j + 1];
                } else {
                    lcs[i][j] = Math.max(lcs[i + 1][j], lcs[i][j + 1]);
                }
            }
        }
        List<int[]> matches = new ArrayList<>();
        int i = 0;
        int j = 0;
        while (i < n && j < m) {
            if (targetTokens.get(i).text.equals(correctedTokens.get(j).text)) {
                matches.add(new int[]{i, j});
                i++;
                j++;
            } else if (lcs[i + 1][j] >= lcs[i][j + 1]) {
                i++;
            } else {
                j++;
            }
        }
        matches.add(new int[]{n, m});
        int prevI = -1;
        int prevJ = -1;
        for (int[] match : matches) {
            int mi = match[0];
            int mj = match[1];
            int oldStartIdx = prevI + 1;
            int oldEndIdx = mi - 1;
            int newStartIdx = prevJ + 1;
            int newEndIdx = mj - 1;
            boolean hasOld = oldEndIdx >= oldStartIdx;
            boolean hasNew = newEndIdx >= newStartIdx;
            if (hasOld || hasNew) {
                int oldStart;
                int oldEnd;
                int newStart;
                int newEnd;
                if (hasOld) {
                    oldStart = targetTokens.get(oldStartIdx).start;
                    oldEnd = targetTokens.get(oldEndIdx).end;
                } else {
                    Token anchor = prevI >= 0 ? targetTokens.get(prevI)
                            : (mi < n ? targetTokens.get(mi) : null);
                    if (anchor == null) {
                        oldStart = target.length();
                        oldEnd = target.length();
                    } else {
                        oldStart = anchor.start;
                        oldEnd = anchor.end;
                    }
                }
                if (hasNew) {
                    newStart = correctedTokens.get(newStartIdx).start;
                    newEnd = correctedTokens.get(newEndIdx).end;
                } else {
                    newStart = correctedTokens.size() > 0 ? corrected.length() : 0;
                    newEnd = newStart;
                }
                String oldText;
                String newText;
                if (hasOld) {
                    oldText = target.substring(oldStart, oldEnd);
                    if (hasNew) {
                        newText = corrected.substring(newStart, newEnd);
                    } else {
                        newText = "";
                    }
                } else {
                    String inserted = hasNew
                            ? corrected.substring(newStart, newEnd) : "";
                    String anchorText = oldEnd > oldStart
                            ? target.substring(oldStart, oldEnd) : "";
                    if (prevI >= 0) {
                        oldText = anchorText;
                        newText = anchorText + inserted;
                    } else {
                        oldText = anchorText;
                        newText = inserted + anchorText;
                    }
                }
                if (!(oldText.trim().isEmpty() && newText.trim().isEmpty())
                        && !oldText.equals(newText) && oldEnd > oldStart) {
                    result.add(new Suggestion(oldStart, oldEnd, oldText,
                            newText, reason));
                }
            }
            prevI = mi;
            prevJ = mj;
        }
        return result;
    }

    private static final class Token {
        final String text;
        final int start;
        final int end;

        Token(String text, int start, int end) {
            this.text = text;
            this.start = start;
            this.end = end;
        }
    }

    private static List<Token> tokenize(String value) {
        List<Token> tokens = new ArrayList<>();
        Matcher matcher = TOKEN_PATTERN.matcher(value);
        while (matcher.find()) {
            tokens.add(new Token(matcher.group(), matcher.start(), matcher.end()));
        }
        return tokens;
    }
}
