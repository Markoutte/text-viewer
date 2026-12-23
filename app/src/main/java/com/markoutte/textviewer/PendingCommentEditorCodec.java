package com.markoutte.textviewer;

import org.json.JSONArray;
import org.json.JSONObject;

/** JSON codec for {@link PendingCommentEditor} saved in instance state. */
final class PendingCommentEditorCodec {

    private PendingCommentEditorCodec() {
    }

    static String toJson(PendingCommentEditor state) {
        if (state == null) return null;
        try {
            JSONObject object = new JSONObject();
            object.put("editIndex", state.editIndex);
            object.put("start", state.start);
            object.put("end", state.end);
            object.put("occurrence", state.occurrence);
            object.put("anchorPage", state.anchorPage);
            object.put("anchorX", state.anchorX);
            object.put("anchorY", state.anchorY);
            object.put("quote", state.quote == null ? "" : state.quote);
            object.put("existing", state.existing == null ? "" : state.existing);
            object.put("inputText", state.inputText == null ? "" : state.inputText);
            object.put("commentId", state.commentId);
            object.put("keepSaved", state.keepSaved);
            object.put("listExpanded", state.listExpanded);
            JSONArray audios = new JSONArray();
            for (CommentAudio audio : state.workingAudios) {
                if (audio == null) continue;
                JSONObject entry = new JSONObject();
                entry.put("id", audio.id);
                entry.put("commentId", audio.commentId);
                entry.put("path", audio.path == null ? "" : audio.path);
                entry.put("duration", audio.duration);
                entry.put("waveform", audio.waveform == null ? "" : audio.waveform);
                entry.put("createdAt", audio.createdAt);
                audios.put(entry);
            }
            object.put("audios", audios);
            return object.toString();
        } catch (Exception ignored) {
            // Ignore state serialization failures.
            return null;
        }
    }

    static PendingCommentEditor parse(String json) {
        if (json == null || json.isEmpty()) return null;
        try {
            JSONObject object = new JSONObject(json);
            PendingCommentEditor state = new PendingCommentEditor();
            state.editIndex = object.optInt("editIndex", -1);
            state.start = object.optInt("start", -1);
            state.end = object.optInt("end", -1);
            state.occurrence = object.optInt("occurrence", 0);
            state.anchorPage = object.optInt("anchorPage", 0);
            state.anchorX = (float) object.optDouble("anchorX", 0.0);
            state.anchorY = (float) object.optDouble("anchorY", 0.0);
            state.quote = object.optString("quote", "");
            state.existing = object.optString("existing", "");
            state.inputText = object.optString("inputText", "");
            state.commentId = object.optLong("commentId", 0);
            state.keepSaved = object.optBoolean("keepSaved", true);
            state.listExpanded = object.optBoolean("listExpanded", false);
            JSONArray audios = object.optJSONArray("audios");
            if (audios != null) {
                for (int i = 0; i < audios.length(); i++) {
                    JSONObject entry = audios.optJSONObject(i);
                    if (entry == null) continue;
                    state.workingAudios.add(new CommentAudio(
                            entry.optLong("id", 0),
                            entry.optLong("commentId", 0),
                            entry.optString("path", ""),
                            entry.optLong("duration", 0),
                            entry.optString("waveform", ""),
                            entry.optLong("createdAt", 0)));
                }
            }
            return state;
        } catch (Exception ignored) {
            return null;
        }
    }
}
