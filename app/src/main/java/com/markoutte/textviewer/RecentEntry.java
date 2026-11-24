package com.markoutte.textviewer;

import org.json.JSONException;
import org.json.JSONObject;

/** One item in the "recently opened" list. */
final class RecentEntry {

    final String id;
    final String uri;
    final String name;
    final long time;
    final String cacheFileName;
    final long size;

    RecentEntry(String id, String uri, String name, long time, String cacheFileName, long size) {
        this.id = id;
        this.uri = uri;
        this.name = name;
        this.time = time;
        this.cacheFileName = cacheFileName;
        this.size = size;
    }

    JSONObject toJson() throws JSONException {
        JSONObject object = new JSONObject();
        object.put("id", id);
        if (uri != null) {
            object.put("uri", uri);
        }
        object.put("name", name);
        object.put("time", time);
        if (cacheFileName != null) {
            object.put("cache", cacheFileName);
        }
        object.put("size", size);
        return object;
    }

    static RecentEntry fromJson(JSONObject object) {
        String uri = object.optString("uri", null);
        String cache = object.optString("cache", null);
        String name = object.optString("name", null);
        if (name == null || name.trim().isEmpty()) {
            return null;
        }
        String id = object.optString("id", null);
        if (id == null || id.isEmpty()) {
            id = uri != null ? uri : "cache:" + cache;
        }
        return new RecentEntry(id, uri, name, object.optLong("time", 0L),
                cache, object.optLong("size", -1L));
    }
}
