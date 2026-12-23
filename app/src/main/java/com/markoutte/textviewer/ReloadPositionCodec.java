package com.markoutte.textviewer;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Serialization and text-anchor matching for saved reload positions. */
final class ReloadPositionCodec {

    private ReloadPositionCodec() {
    }

    static String serialize(ReloadPosition position) {
        if (position == null || position.fallback == null) return null;
        try {
            JSONObject object = new JSONObject();
            object.put("mode", position.fallback.mode);
            object.put("x", position.fallback.x);
            object.put("y", position.fallback.y);
            object.put("snippet", position.textSnippet == null ? "" : position.textSnippet);
            object.put("oldOffset", position.oldTextOffset);
            object.put("oldLength", position.oldTextLength);
            object.put("lineDelta", position.lineDelta);
            object.put("webAnchor", position.webAnchorJson == null ? "" : position.webAnchorJson);
            return object.toString();
        } catch (Exception ignored) {
            return null;
        }
    }

    static ReloadPosition parse(String json) {
        if (json == null || json.isEmpty()) return null;
        try {
            JSONObject object = new JSONObject(json);
            ScrollState state = new ScrollState(object.optInt("mode", 0),
                    object.optInt("x", 0), object.optInt("y", 0));
            String snippet = object.optString("snippet", "");
            String webAnchor = object.optString("webAnchor", "");
            return new ReloadPosition(state,
                    snippet.isEmpty() ? null : snippet,
                    object.optInt("oldOffset", 0),
                    object.optInt("oldLength", 0),
                    object.optInt("lineDelta", 0),
                    webAnchor.isEmpty() ? null : webAnchor);
        } catch (Exception ignored) {
            return null;
        }
    }

    static int findReloadTextMatch(String newText, String snippet,
                                   int oldOffset, int oldLength) {
        if (newText == null || snippet == null || snippet.isEmpty()) return -1;
        double expected = oldLength > 0
                ? oldOffset * (double) newText.length() / oldLength : oldOffset;
        int found = findTextOccurrence(newText, snippet, expected);
        if (found >= 0) return found;
        String lowerNew = newText.toLowerCase(Locale.ROOT);
        String lowerNeedle = snippet.toLowerCase(Locale.ROOT);
        if (lowerNew.length() == newText.length()
                && lowerNeedle.length() == snippet.length()) {
            found = findTextOccurrence(lowerNew, lowerNeedle, expected);
            if (found >= 0) return found;
        }
        if (snippet.length() > 16) {
            String prefix = snippet.substring(0, Math.min(48, snippet.length()));
            found = findTextOccurrence(newText, prefix, expected);
            if (found >= 0) return found;
        }
        return -1;
    }

    static int findSelectionStartOffset(String source, String quote,
                                        int occurrence, double ratio) {
        if (source == null || quote == null || quote.isEmpty()) return -1;
        List<Integer> matches = new ArrayList<>();
        int from = 0;
        while (matches.size() < 5000) {
            int index = source.indexOf(quote, from);
            if (index < 0) break;
            matches.add(index);
            from = index + Math.max(1, quote.length());
        }
        if (matches.isEmpty()) return -1;
        int chosen = Math.max(0, Math.min(matches.size() - 1, occurrence));
        if (ratio >= 0d && ratio <= 1d) {
            double expected = ratio * source.length();
            int chosenPosition = matches.get(chosen);
            double tolerance = Math.max(256d, source.length() * 0.15d);
            if (Math.abs(chosenPosition - expected) > tolerance) {
                double bestDistance = Double.MAX_VALUE;
                for (int i = 0; i < matches.size(); i++) {
                    double distance = Math.abs(matches.get(i) - expected);
                    if (distance < bestDistance) {
                        bestDistance = distance;
                        chosen = i;
                    }
                }
            }
        }
        return matches.get(chosen);
    }

    static int findTextOccurrence(String text, String needle, double expected) {
        int best = -1;
        double bestDistance = Double.MAX_VALUE;
        int from = 0;
        int matches = 0;
        while (from <= text.length() - needle.length()) {
            int index = text.indexOf(needle, from);
            if (index < 0) break;
            double distance = Math.abs(index - expected);
            if (distance < bestDistance) {
                bestDistance = distance;
                best = index;
            }
            from = index + Math.max(1, needle.length());
            if (++matches >= 100) break;
        }
        return best;
    }
}
