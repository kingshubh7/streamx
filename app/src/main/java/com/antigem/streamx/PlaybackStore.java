package com.antigem.streamx;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.json.JSONArray;
import org.json.JSONObject;

public final class PlaybackStore {
    private static final String KEY_CONTINUE = "continue_watching";
    private static final String KEY_IPTV_FAVS = "iptv_favorites";
    private static final String KEY_IPTV_SOURCES = "iptv_sources";
    private static final String KEY_STREAMS = "stream_items";
    private static final int MAX_CONTINUE = 40;
    private static final int MAX_FAVS = 300;
    private static final int MAX_STREAMS = 120;
    private static final String PREFS = "streamx_store_v1";

    private PlaybackStore() {
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static JSONArray loadArray(Context context, String key) {
        try {
            String raw = prefs(context).getString(key, "[]");
            if (raw != null && !raw.isEmpty()) {
                return new JSONArray(raw);
            }
        } catch (Throwable ignored) {
        }
        return new JSONArray();
    }

    private static void saveArray(Context context, String key, JSONArray arr) {
        prefs(context).edit().putString(key, arr.toString()).apply();
    }

    public static synchronized JSONArray getContinueWatching(Context context) {
        return loadArray(context, KEY_CONTINUE);
    }

    /**
     * Single-pass map of url -> resumable positionMs (eliminates N+1 JSON parsing during MediaStore scan).
     */
    public static synchronized Map<String, Long> getContinueWatchingMap(Context context) {
        Map<String, Long> map = new HashMap<>();
        JSONArray arr = loadArray(context, KEY_CONTINUE);
        for (int i = 0; i < arr.length(); i++) {
            JSONObject obj = arr.optJSONObject(i);
            if (obj == null) {
                continue;
            }
            String url = obj.optString("url", "");
            if (url.isEmpty()) {
                continue;
            }
            long pos = obj.optLong("positionMs", 0L);
            long dur = obj.optLong("durationMs", 0L);
            if (dur > 0 && pos >= (long) (dur * 0.95d)) {
                continue;
            }
            if (pos > 0) {
                map.put(url, pos);
            }
        }
        return map;
    }

    public static synchronized long getSavedPositionMs(Context context, String url) {
        if (url == null || url.isEmpty()) {
            return 0L;
        }
        JSONArray arr = loadArray(context, KEY_CONTINUE);
        for (int i = 0; i < arr.length(); i++) {
            JSONObject obj = arr.optJSONObject(i);
            if (obj != null && url.equals(obj.optString("url"))) {
                long pos = obj.optLong("positionMs", 0L);
                long dur = obj.optLong("durationMs", 0L);
                if (dur > 0 && pos >= (long) (dur * 0.95d)) {
                    return 0L;
                }
                return Math.max(0L, pos);
            }
        }
        return 0L;
    }

    public static synchronized void saveProgress(
            Context context,
            String url,
            String title,
            String subtitle,
            String sourceType,
            String mimeType,
            String userAgent,
            String referer,
            String thumbnail,
            long positionMs,
            long durationMs,
            boolean isLive) {
        if (context == null || url == null || url.isEmpty() || isLive || durationMs <= 0) {
            return;
        }
        JSONArray existing = loadArray(context, KEY_CONTINUE);
        JSONArray updated = new JSONArray();
        boolean finished = positionMs >= (long) (durationMs * 0.95d);
        boolean tooEarly = positionMs < 3000L;
        if (!finished && !tooEarly) {
            try {
                JSONObject obj = new JSONObject();
                obj.put("url", url);
                obj.put("title", (title == null || title.isEmpty()) ? "Video" : title);
                obj.put("subtitle", subtitle != null ? subtitle : "");
                obj.put("sourceType", sourceType != null ? sourceType : "stream");
                obj.put("mimeType", mimeType != null ? mimeType : "video/*");
                obj.put("userAgent", userAgent != null ? userAgent : "");
                obj.put("referer", referer != null ? referer : "");
                obj.put("thumbnail", thumbnail != null ? thumbnail : "");
                obj.put("positionMs", positionMs);
                obj.put("durationMs", durationMs);
                obj.put("updatedAt", System.currentTimeMillis());
                updated.put(obj);
            } catch (Throwable ignored) {
            }
        }
        for (int i = 0; i < existing.length() && updated.length() < MAX_CONTINUE; i++) {
            JSONObject obj = existing.optJSONObject(i);
            if (obj != null && !url.equals(obj.optString("url"))) {
                updated.put(obj);
            }
        }
        saveArray(context, KEY_CONTINUE, updated);
    }

    public static synchronized void removeContinueWatching(Context context, String url) {
        if (url == null || url.isEmpty()) {
            return;
        }
        JSONArray existing = loadArray(context, KEY_CONTINUE);
        JSONArray updated = new JSONArray();
        for (int i = 0; i < existing.length(); i++) {
            JSONObject obj = existing.optJSONObject(i);
            if (obj != null && !url.equals(obj.optString("url"))) {
                updated.put(obj);
            }
        }
        saveArray(context, KEY_CONTINUE, updated);
    }

    public static synchronized JSONArray getStreamItems(Context context) {
        return loadArray(context, KEY_STREAMS);
    }

    public static synchronized JSONObject saveStreamItem(
            Context context,
            String url,
            String title,
            String userAgent,
            String referer,
            boolean favorite,
            boolean markPlayed) {
        String cleanUrl = url == null ? "" : url.trim();
        if (cleanUrl.isEmpty()) {
            return null;
        }
        JSONArray existing = loadArray(context, KEY_STREAMS);
        JSONArray rest = new JSONArray();
        JSONObject found = null;
        for (int i = 0; i < existing.length(); i++) {
            JSONObject obj = existing.optJSONObject(i);
            if (obj != null) {
                if (cleanUrl.equals(obj.optString("url"))) {
                    found = obj;
                } else {
                    rest.put(obj);
                }
            }
        }
        try {
            if (found == null) {
                found = new JSONObject();
            }
            if (!found.has("id") || found.optString("id").isEmpty()) {
                found.put("id", UUID.randomUUID().toString());
            }
            found.put("url", cleanUrl);
            if (title != null && !title.trim().isEmpty()) {
                found.put("title", title.trim());
            } else if (!found.has("title") || found.optString("title").isEmpty()) {
                found.put("title", guessTitleFromUrl(cleanUrl));
            }
            // Only update custom headers when non-empty so replaying from history never wipes saved headers.
            if (userAgent != null && !userAgent.trim().isEmpty()) {
                found.put("userAgent", userAgent.trim());
            } else if (!found.has("userAgent")) {
                found.put("userAgent", "");
            }
            if (referer != null && !referer.trim().isEmpty()) {
                found.put("referer", referer.trim());
            } else if (!found.has("referer")) {
                found.put("referer", "");
            }
            if (favorite) {
                found.put("favorite", true);
            } else if (!found.has("favorite")) {
                found.put("favorite", false);
            }
            long now = System.currentTimeMillis();
            if (!found.has("createdAt")) {
                found.put("createdAt", now);
            }
            if (markPlayed || !found.has("lastPlayedAt")) {
                found.put("lastPlayedAt", now);
            }
            JSONArray updated = new JSONArray();
            updated.put(found);
            for (int i = 0; i < rest.length() && updated.length() < MAX_STREAMS; i++) {
                updated.put(rest.opt(i));
            }
            saveArray(context, KEY_STREAMS, updated);
            return found;
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static synchronized boolean toggleStreamFavorite(Context context, String url) {
        if (url == null || url.isEmpty()) {
            return false;
        }
        boolean next = false;
        JSONArray arr = loadArray(context, KEY_STREAMS);
        for (int i = 0; i < arr.length(); i++) {
            JSONObject obj = arr.optJSONObject(i);
            if (obj != null && url.equals(obj.optString("url"))) {
                next = !obj.optBoolean("favorite", false);
                try {
                    obj.put("favorite", next);
                } catch (Throwable ignored) {
                }
                break;
            }
        }
        saveArray(context, KEY_STREAMS, arr);
        return next;
    }

    public static synchronized void deleteStreamItem(Context context, String url) {
        if (url == null || url.isEmpty()) {
            return;
        }
        JSONArray existing = loadArray(context, KEY_STREAMS);
        JSONArray updated = new JSONArray();
        for (int i = 0; i < existing.length(); i++) {
            JSONObject obj = existing.optJSONObject(i);
            if (obj != null && !url.equals(obj.optString("url"))) {
                updated.put(obj);
            }
        }
        saveArray(context, KEY_STREAMS, updated);
    }

    public static synchronized JSONArray getIptvSources(Context context) {
        JSONArray arr = loadArray(context, KEY_IPTV_SOURCES);
        boolean migrated = false;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject obj = arr.optJSONObject(i);
            if (obj != null && obj.has("password")) {
                String stored = obj.optString("password", "");
                if (!stored.isEmpty() && !SecurityStore.isSealed(stored)) {
                    try {
                        obj.put("password", SecurityStore.seal(stored));
                        migrated = true;
                    } catch (Throwable ignored) {
                    }
                }
            }
        }
        if (migrated) {
            saveArray(context, KEY_IPTV_SOURCES, arr);
        }
        return arr;
    }

    /**
     * Returns IPTV sources with Xtream passwords redacted for WebView UI consumption.
     */
    public static synchronized JSONArray getIptvSourcesSanitized(Context context) {
        JSONArray raw = getIptvSources(context);
        JSONArray out = new JSONArray();
        for (int i = 0; i < raw.length(); i++) {
            JSONObject src = raw.optJSONObject(i);
            if (src == null) {
                continue;
            }
            try {
                JSONObject copy = new JSONObject(src.toString());
                if (copy.has("password")) {
                    copy.remove("password");
                    copy.put("hasPassword", true);
                }
                out.put(copy);
            } catch (Throwable ignored) {
            }
        }
        return out;
    }

    public static synchronized void upsertIptvSource(Context context, JSONObject source) {
        if (source == null) {
            return;
        }
        String id = source.optString("id", "");
        if (id.isEmpty()) {
            return;
        }
        JSONObject toStore;
        try {
            toStore = new JSONObject(source.toString());
            if (toStore.has("password")) {
                String pw = toStore.optString("password", "");
                if (!pw.isEmpty() && !SecurityStore.isSealed(pw)) {
                    toStore.put("password", SecurityStore.seal(pw));
                }
            }
        } catch (Throwable ignored) {
            return;
        }
        JSONArray existing = loadArray(context, KEY_IPTV_SOURCES);
        JSONArray updated = new JSONArray();
        boolean replaced = false;
        for (int i = 0; i < existing.length(); i++) {
            JSONObject obj = existing.optJSONObject(i);
            if (obj != null) {
                if (id.equals(obj.optString("id"))) {
                    updated.put(toStore);
                    replaced = true;
                } else {
                    updated.put(obj);
                }
            }
        }
        if (!replaced) {
            updated.put(toStore);
        }
        saveArray(context, KEY_IPTV_SOURCES, updated);
    }

    public static synchronized JSONObject getIptvSourceById(Context context, String id) {
        if (id == null || id.isEmpty()) {
            return null;
        }
        JSONArray arr = getIptvSources(context);
        for (int i = 0; i < arr.length(); i++) {
            JSONObject obj = arr.optJSONObject(i);
            if (obj != null && id.equals(obj.optString("id"))) {
                try {
                    JSONObject copy = new JSONObject(obj.toString());
                    if (copy.has("password")) {
                        copy.put("password", SecurityStore.unseal(copy.optString("password", "")));
                    }
                    return copy;
                } catch (Throwable ignored) {
                    return null;
                }
            }
        }
        return null;
    }

    public static synchronized void deleteIptvSource(Context context, String id) {
        if (id == null || id.isEmpty()) {
            return;
        }
        JSONArray existing = loadArray(context, KEY_IPTV_SOURCES);
        JSONArray updated = new JSONArray();
        for (int i = 0; i < existing.length(); i++) {
            JSONObject obj = existing.optJSONObject(i);
            if (obj != null && !id.equals(obj.optString("id"))) {
                updated.put(obj);
            }
        }
        saveArray(context, KEY_IPTV_SOURCES, updated);
    }

    public static synchronized JSONArray getIptvFavorites(Context context) {
        return loadArray(context, KEY_IPTV_FAVS);
    }

    public static synchronized boolean toggleIptvFavorite(Context context, JSONObject fav) {
        if (fav == null) {
            return false;
        }
        String url = fav.optString("url", "");
        if (url.isEmpty()) {
            return false;
        }
        JSONArray existing = loadArray(context, KEY_IPTV_FAVS);
        JSONArray rest = new JSONArray();
        boolean removed = false;
        for (int i = 0; i < existing.length(); i++) {
            JSONObject obj = existing.optJSONObject(i);
            if (obj != null) {
                if (url.equals(obj.optString("url"))) {
                    removed = true;
                } else {
                    rest.put(obj);
                }
            }
        }
        if (removed) {
            saveArray(context, KEY_IPTV_FAVS, rest);
            return false;
        }
        try {
            fav.put("savedAt", System.currentTimeMillis());
        } catch (Throwable ignored) {
        }
        JSONArray updated = new JSONArray();
        updated.put(fav);
        for (int i = 0; i < rest.length() && updated.length() < MAX_FAVS; i++) {
            updated.put(rest.opt(i));
        }
        saveArray(context, KEY_IPTV_FAVS, updated);
        return true;
    }

    public static String guessTitleFromUrl(String url) {
        if (url == null) {
            return "Stream Video";
        }
        try {
            String path = url;
            int q = path.indexOf('?');
            if (q > 0) {
                path = path.substring(0, q);
            }
            int hash = path.indexOf('#');
            if (hash > 0) {
                path = path.substring(0, hash);
            }
            int slash = path.lastIndexOf('/');
            if (slash >= 0 && slash < path.length() - 1) {
                String decoded = Uri.decode(path.substring(slash + 1));
                if (!decoded.isEmpty()
                        && !decoded.equalsIgnoreCase("index.m3u8")
                        && !decoded.equalsIgnoreCase("playlist.m3u8")) {
                    return decoded;
                }
            }
            Uri uri = Uri.parse(url);
            if (uri.getHost() != null && !uri.getHost().isEmpty()) {
                return uri.getHost();
            }
        } catch (Throwable ignored) {
        }
        return "Stream Video";
    }
}
