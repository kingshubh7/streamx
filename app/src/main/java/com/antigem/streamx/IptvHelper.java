package com.antigem.streamx;

import android.content.Context;
import java.io.BufferedWriter;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStreamWriter;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONObject;

public final class IptvHelper {
    private static final Pattern ATTR_PATTERN = Pattern.compile("([a-zA-Z0-9_-]+)\\s*=\\s*\"([^\"]*)\"");
    private static final String DEFAULT_UA = "VLC/3.0.18 LibVLC/3.0.18";
    private static final int MAX_RESPONSE_BYTES = 41943040; // 40 MB
    private static final int HTTP_TIMEOUT_MS = 20000;

    private IptvHelper() {
    }

    private static File cacheDir(Context context) {
        File dir = new File(context.getFilesDir(), "iptv_cache");
        if (!dir.exists()) {
            dir.mkdirs();
        }
        return dir;
    }

    private static File rawDir(Context context) {
        File dir = new File(context.getFilesDir(), "iptv_raw");
        if (!dir.exists()) {
            dir.mkdirs();
        }
        return dir;
    }

    private static String safeFileStem(String sourceId) {
        return (sourceId == null ? "src" : sourceId).replaceAll("[^a-zA-Z0-9_-]", "_");
    }

    private static File cacheFile(Context context, String sourceId) {
        return new File(cacheDir(context), safeFileStem(sourceId) + ".json");
    }

    private static File rawFile(Context context, String sourceId) {
        return new File(rawDir(context), safeFileStem(sourceId) + ".m3u");
    }

    public static void deleteSourceFiles(Context context, String sourceId) {
        try {
            cacheFile(context, sourceId).delete();
        } catch (Throwable ignored) {
        }
        try {
            rawFile(context, sourceId).delete();
        } catch (Throwable ignored) {
        }
    }

    public static String httpGet(String urlStr, String userAgent, String referer, int timeoutMs) throws Exception {
        String current = urlStr == null ? "" : urlStr.trim();
        for (int hop = 0; hop < 6; hop++) {
            if (!SecurityStore.isHttpOrHttps(current)) {
                throw new Exception("Only HTTP/HTTPS URLs are allowed");
            }
            URL url = new URL(current);
            HttpURLConnection conn = null;
            InputStream in = null;
            try {
                conn = (HttpURLConnection) url.openConnection();
                conn.setInstanceFollowRedirects(false);
                conn.setConnectTimeout(timeoutMs);
                conn.setReadTimeout(timeoutMs);
                conn.setRequestMethod("GET");
                conn.setRequestProperty("User-Agent", (userAgent == null || userAgent.isEmpty()) ? DEFAULT_UA : userAgent);
                conn.setRequestProperty("Accept", "*/*");
                if (referer != null && !referer.isEmpty()) {
                    conn.setRequestProperty("Referer", referer);
                }
                int code = conn.getResponseCode();
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String location = conn.getHeaderField("Location");
                    if (location == null || location.isEmpty()) {
                        throw new Exception("Redirect without Location header");
                    }
                    URL nextUrl = new URL(url, location);
                    String nextScheme = nextUrl.getProtocol();
                    if (!"http".equalsIgnoreCase(nextScheme) && !"https".equalsIgnoreCase(nextScheme)) {
                        throw new Exception("Disallowed redirect protocol: " + nextScheme);
                    }
                    if ("https".equalsIgnoreCase(url.getProtocol()) && "http".equalsIgnoreCase(nextScheme)) {
                        throw new Exception("Blocked insecure HTTPS to HTTP redirect");
                    }
                    current = nextUrl.toString();
                    continue;
                }
                if (code < 200 || code >= 300) {
                    throw new Exception("HTTP " + code);
                }
                in = conn.getInputStream();
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                byte[] buf = new byte[16384];
                int total = 0;
                int n;
                while ((n = in.read(buf)) != -1) {
                    total += n;
                    if (total > MAX_RESPONSE_BYTES) {
                        throw new Exception("Response exceeds 40 MB limit");
                    }
                    bos.write(buf, 0, n);
                }
                return new String(bos.toByteArray(), StandardCharsets.UTF_8);
            } finally {
                if (in != null) {
                    try {
                        in.close();
                    } catch (Throwable ignored) {
                    }
                }
                if (conn != null) {
                    try {
                        conn.disconnect();
                    } catch (Throwable ignored) {
                    }
                }
            }
        }
        throw new Exception("Too many redirects");
    }

    public static JSONObject addOrRefreshM3uUrl(
            Context context, String existingId, String name, String url, String userAgent) throws Exception {
        String text = httpGet(url, userAgent, "", 25000);
        String id = (existingId == null || existingId.isEmpty())
                ? "m3u_" + UUID.randomUUID().toString().substring(0, 8)
                : existingId;
        saveRawM3u(context, id, text);
        JSONObject stats = parseAndSaveM3u(context, id, text);
        JSONObject source = new JSONObject();
        source.put("id", id);
        source.put("type", "m3u_url");
        source.put("name", (name == null || name.trim().isEmpty()) ? "M3U Playlist" : name.trim());
        source.put("url", url.trim());
        source.put("userAgent", userAgent == null ? "" : userAgent.trim());
        source.put("channelCount", stats.optInt("count", 0));
        source.put("groupCount", stats.optInt("groupCount", 0));
        source.put("updatedAt", System.currentTimeMillis());
        PlaybackStore.upsertIptvSource(context, source);
        return source;
    }

    public static JSONObject addM3uFile(Context context, String name, String content) throws Exception {
        String id = "m3u_file_" + UUID.randomUUID().toString().substring(0, 8);
        saveRawM3u(context, id, content);
        JSONObject stats = parseAndSaveM3u(context, id, content);
        JSONObject source = new JSONObject();
        source.put("id", id);
        source.put("type", "m3u_file");
        source.put("name", (name == null || name.trim().isEmpty()) ? "Local Playlist" : name.trim());
        source.put("url", "");
        source.put("userAgent", "");
        source.put("channelCount", stats.optInt("count", 0));
        source.put("groupCount", stats.optInt("groupCount", 0));
        source.put("updatedAt", System.currentTimeMillis());
        PlaybackStore.upsertIptvSource(context, source);
        return source;
    }

    public static JSONObject refreshLocalM3u(Context context, String id) throws Exception {
        JSONObject source = PlaybackStore.getIptvSourceById(context, id);
        if (source == null) {
            throw new Exception("Source not found");
        }
        File file = rawFile(context, id);
        if (!file.exists()) {
            throw new Exception("Cached playlist file missing");
        }
        JSONObject stats = parseAndSaveM3u(context, id, readFileText(file));
        source.put("channelCount", stats.optInt("count", 0));
        source.put("groupCount", stats.optInt("groupCount", 0));
        source.put("updatedAt", System.currentTimeMillis());
        PlaybackStore.upsertIptvSource(context, source);
        return source;
    }

    private static void saveRawM3u(Context context, String id, String content) throws Exception {
        try (BufferedWriter writer = new BufferedWriter(
                new OutputStreamWriter(new FileOutputStream(rawFile(context, id)), StandardCharsets.UTF_8))) {
            writer.write(content);
            writer.flush();
        }
    }

    private static String readFileText(File file) throws Exception {
        try (FileInputStream in = new FileInputStream(file);
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[16384];
            int total = 0;
            int n;
            while ((n = in.read(buf)) != -1) {
                total += n;
                if (total > MAX_RESPONSE_BYTES) {
                    throw new Exception("Cached file exceeds 40 MB limit");
                }
                bos.write(buf, 0, n);
            }
            return new String(bos.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static JSONObject parseAndSaveM3u(Context context, String id, String content) throws Exception {
        JSONArray channels = new JSONArray();
        Map<String, Integer> groupCounts = new LinkedHashMap<>();
        String title = "";
        String logo = "";
        String ua = "";
        String ref = "";
        String group = "General";
        for (String rawLine : content.split("\\r?\\n")) {
            String line = rawLine.trim();
            if (line.isEmpty()) {
                continue;
            }
            if (line.startsWith("#EXTINF")) {
                title = "";
                logo = "";
                group = "General";
                Matcher m = ATTR_PATTERN.matcher(line);
                while (m.find()) {
                    String k = m.group(1).toLowerCase(Locale.US);
                    String v = m.group(2).trim();
                    if ("tvg-logo".equals(k)) {
                        logo = v;
                    } else if ("group-title".equals(k) && !v.isEmpty()) {
                        group = v;
                    } else if ("tvg-name".equals(k) && title.isEmpty()) {
                        title = v;
                    }
                }
                int comma = line.lastIndexOf(',');
                if (comma >= 0 && comma < line.length() - 1) {
                    String tail = line.substring(comma + 1).trim();
                    if (!tail.isEmpty()) {
                        title = tail;
                    }
                }
            } else if (line.startsWith("#EXTGRP:")) {
                String g = line.substring(8).trim();
                if (!g.isEmpty()) {
                    group = g;
                }
            } else if (line.startsWith("#EXTVLCOPT:")) {
                String opt = line.substring(11).trim();
                String lower = opt.toLowerCase(Locale.US);
                if (lower.startsWith("http-user-agent=")) {
                    ua = opt.substring(16).trim();
                } else if (lower.startsWith("http-referrer=")) {
                    ref = opt.substring(14).trim();
                } else if (lower.startsWith("http-referer=")) {
                    ref = opt.substring(13).trim();
                }
            } else if (!line.startsWith("#")) {
                if (line.startsWith("http://")
                        || line.startsWith("https://")
                        || line.startsWith("rtmp://")
                        || line.startsWith("rtsp://")
                        || line.startsWith("udp://")) {
                    if (title.isEmpty()) {
                        title = PlaybackStore.guessTitleFromUrl(line);
                    }
                    if (group.isEmpty()) {
                        group = "General";
                    }
                    JSONObject ch = new JSONObject();
                    ch.put("name", title);
                    ch.put("url", line);
                    ch.put("logo", logo);
                    ch.put("group", group);
                    if (!ua.isEmpty()) {
                        ch.put("userAgent", ua);
                    }
                    if (!ref.isEmpty()) {
                        ch.put("referer", ref);
                    }
                    ch.put("isLive", !looksLikeVodUrl(line));
                    channels.put(ch);
                    Integer prev = groupCounts.get(group);
                    groupCounts.put(group, prev == null ? 1 : prev + 1);
                }
                title = "";
                logo = "";
                ua = "";
                ref = "";
                group = "General";
            }
        }
        List<Map.Entry<String, Integer>> entries = new ArrayList<>(groupCounts.entrySet());
        Collections.sort(entries, new Comparator<Map.Entry<String, Integer>>() {
            @Override
            public int compare(Map.Entry<String, Integer> a, Map.Entry<String, Integer> b) {
                return a.getKey().compareToIgnoreCase(b.getKey());
            }
        });
        JSONArray groups = new JSONArray();
        for (Map.Entry<String, Integer> e : entries) {
            JSONObject gObj = new JSONObject();
            gObj.put("name", e.getKey());
            gObj.put("count", e.getValue());
            groups.put(gObj);
        }
        JSONObject out = new JSONObject();
        out.put("groups", groups);
        out.put("channels", channels);
        try (BufferedWriter writer = new BufferedWriter(
                new OutputStreamWriter(new FileOutputStream(cacheFile(context, id)), StandardCharsets.UTF_8))) {
            writer.write(out.toString());
            writer.flush();
        }
        JSONObject stats = new JSONObject();
        stats.put("count", channels.length());
        stats.put("groupCount", groups.length());
        return stats;
    }

    private static boolean looksLikeVodUrl(String url) {
        String lower = url.toLowerCase(Locale.US);
        int q = lower.indexOf('?');
        if (q > 0) {
            lower = lower.substring(0, q);
        }
        return lower.endsWith(".mp4")
                || lower.endsWith(".mkv")
                || lower.endsWith(".avi")
                || lower.endsWith(".mov")
                || lower.endsWith(".webm");
    }

    public static JSONObject getM3uGroups(Context context, String sourceId) {
        JSONObject res = new JSONObject();
        try {
            File file = cacheFile(context, sourceId);
            if (!file.exists()) {
                res.put("groups", new JSONArray());
                res.put("total", 0);
                return res;
            }
            JSONObject cached = new JSONObject(readFileText(file));
            JSONArray channels = cached.optJSONArray("channels");
            res.put("groups", cached.optJSONArray("groups"));
            res.put("total", channels != null ? channels.length() : 0);
        } catch (Throwable t) {
            try {
                res.put("error", String.valueOf(t.getMessage()));
            } catch (Throwable ignored) {
            }
        }
        return res;
    }

    public static JSONObject queryM3uChannels(
            Context context, String sourceId, String group, String query, int offset, int limit) {
        JSONObject res = new JSONObject();
        JSONArray items = new JSONArray();
        try {
            File file = cacheFile(context, sourceId);
            if (!file.exists()) {
                res.put("items", items);
                res.put("matched", 0);
                return res;
            }
            JSONArray channels = new JSONObject(readFileText(file)).optJSONArray("channels");
            if (channels == null) {
                channels = new JSONArray();
            }
            String g = group != null ? group.trim() : "";
            boolean allGroups = g.isEmpty() || "__ALL__".equals(g);
            String q = query != null ? query.trim().toLowerCase(Locale.US) : "";
            int matched = 0;
            for (int i = 0; i < channels.length(); i++) {
                JSONObject ch = channels.optJSONObject(i);
                if (ch == null) {
                    continue;
                }
                if (!allGroups && !g.equals(ch.optString("group"))) {
                    continue;
                }
                if (!q.isEmpty()) {
                    String n = ch.optString("name", "").toLowerCase(Locale.US);
                    String cg = ch.optString("group", "").toLowerCase(Locale.US);
                    if (!n.contains(q) && !cg.contains(q)) {
                        continue;
                    }
                }
                if (matched >= offset && items.length() < limit) {
                    items.put(ch);
                }
                matched++;
            }
            res.put("items", items);
            res.put("matched", matched);
            res.put("offset", offset);
            res.put("hasMore", offset + items.length() < matched);
        } catch (Throwable t) {
            try {
                res.put("error", String.valueOf(t.getMessage()));
            } catch (Throwable ignored) {
            }
        }
        return res;
    }

    public static String normalizeServer(String raw) {
        String s = raw == null ? "" : raw.trim();
        while (s.endsWith("/")) {
            s = s.substring(0, s.length() - 1);
        }
        if (s.isEmpty() || s.startsWith("http://") || s.startsWith("https://")) {
            return s;
        }
        return "http://" + s;
    }

    public static JSONObject addXtreamSource(
            Context context, String name, String serverUrl, String username, String password) throws Exception {
        String server = normalizeServer(serverUrl);
        if (server.isEmpty()) {
            throw new Exception("Server URL required");
        }
        if (username == null || username.trim().isEmpty()) {
            throw new Exception("Username required");
        }
        if (password == null || password.isEmpty()) {
            throw new Exception("Password required");
        }
        String cleanUser = username.trim();
        String apiUrl = server + "/player_api.php?username=" + URLEncoder.encode(cleanUser, "UTF-8")
                + "&password=" + URLEncoder.encode(password, "UTF-8");
        JSONObject userInfo = new JSONObject(httpGet(apiUrl, DEFAULT_UA, "", 18000)).optJSONObject("user_info");
        if (userInfo == null || userInfo.optInt("auth", 0) != 1) {
            throw new Exception(userInfo != null
                    ? userInfo.optString("status", "Authentication failed")
                    : "Invalid Xtream server response");
        }
        String id = "xt_" + UUID.randomUUID().toString().substring(0, 8);
        JSONObject source = new JSONObject();
        source.put("id", id);
        source.put("type", "xtream");
        source.put("name", (name == null || name.trim().isEmpty()) ? ("Xtream (" + cleanUser + ")") : name.trim());
        source.put("serverUrl", server);
        source.put("username", cleanUser);
        source.put("password", password);
        source.put("status", userInfo.optString("status", "Active"));
        source.put("expDate", userInfo.optString("exp_date", ""));
        source.put("updatedAt", System.currentTimeMillis());
        PlaybackStore.upsertIptvSource(context, source);

        JSONObject sanitized = new JSONObject(source.toString());
        sanitized.remove("password");
        sanitized.put("hasPassword", true);
        return sanitized;
    }

    private static String xtreamApiUrl(JSONObject source, String action, String extraQuery) throws Exception {
        String url = normalizeServer(source.optString("serverUrl", ""))
                + "/player_api.php?username=" + URLEncoder.encode(source.optString("username", ""), "UTF-8")
                + "&password=" + URLEncoder.encode(source.optString("password", ""), "UTF-8")
                + "&action=" + action;
        if (extraQuery != null && !extraQuery.isEmpty()) {
            url += "&" + extraQuery;
        }
        return url;
    }

    public static JSONArray getXtreamCategories(Context context, String sourceId, String mode) throws Exception {
        JSONObject source = PlaybackStore.getIptvSourceById(context, sourceId);
        if (source == null) {
            throw new Exception("Source not found");
        }
        String action;
        if ("vod".equals(mode)) {
            action = "get_vod_categories";
        } else if ("series".equals(mode)) {
            action = "get_series_categories";
        } else {
            action = "get_live_categories";
        }
        return new JSONArray(httpGet(xtreamApiUrl(source, action, ""), DEFAULT_UA, "", HTTP_TIMEOUT_MS));
    }

    public static JSONArray getXtreamStreams(
            Context context, String sourceId, String mode, String categoryId) throws Exception {
        JSONObject source = PlaybackStore.getIptvSourceById(context, sourceId);
        if (source == null) {
            throw new Exception("Source not found");
        }
        String server = normalizeServer(source.optString("serverUrl", ""));
        String encUser = SecurityStore.encodePathSeg(source.optString("username", ""));
        String encPass = SecurityStore.encodePathSeg(source.optString("password", ""));
        String catQuery = (categoryId == null || categoryId.isEmpty() || "__ALL__".equals(categoryId))
                ? ""
                : "category_id=" + URLEncoder.encode(categoryId, "UTF-8");
        String action;
        if ("vod".equals(mode)) {
            action = "get_vod_streams";
        } else if ("series".equals(mode)) {
            action = "get_series";
        } else {
            action = "get_live_streams";
        }
        JSONArray raw = new JSONArray(httpGet(xtreamApiUrl(source, action, catQuery), DEFAULT_UA, "", 25000));
        JSONArray out = new JSONArray();
        for (int i = 0; i < raw.length(); i++) {
            JSONObject item = raw.optJSONObject(i);
            if (item == null) {
                continue;
            }
            JSONObject obj = new JSONObject();
            if ("live".equals(mode)) {
                String streamId = item.optString("stream_id", "");
                String encId = SecurityStore.encodePathSeg(streamId);
                obj.put("id", streamId);
                obj.put("name", item.optString("name", "Channel"));
                obj.put("logo", item.optString("stream_icon", ""));
                obj.put("group", item.optString("category_id", ""));
                obj.put("url", server + "/live/" + encUser + "/" + encPass + "/" + encId + ".m3u8");
                obj.put("fallbackUrl", server + "/" + encUser + "/" + encPass + "/" + encId);
                obj.put("isLive", true);
                obj.put("kind", "live");
            } else if ("vod".equals(mode)) {
                String streamId = item.optString("stream_id", "");
                String ext = item.optString("container_extension", "mp4");
                if (ext.isEmpty()) {
                    ext = "mp4";
                }
                obj.put("id", streamId);
                obj.put("name", item.optString("name", "Movie"));
                obj.put("logo", item.optString("stream_icon", ""));
                obj.put("rating", item.optString("rating", ""));
                obj.put("group", item.optString("category_id", ""));
                obj.put("url", server + "/movie/" + encUser + "/" + encPass + "/"
                        + SecurityStore.encodePathSeg(streamId) + "." + SecurityStore.encodePathSeg(ext));
                obj.put("isLive", false);
                obj.put("kind", "vod");
            } else {
                obj.put("id", item.optString("series_id", ""));
                obj.put("name", item.optString("name", "Series"));
                obj.put("logo", item.optString("cover", ""));
                obj.put("rating", item.optString("rating", ""));
                obj.put("plot", item.optString("plot", ""));
                obj.put("group", item.optString("category_id", ""));
                obj.put("isLive", false);
                obj.put("kind", "series");
            }
            out.put(obj);
        }
        return out;
    }

    public static JSONObject getXtreamSeriesInfo(
            Context context, String sourceId, String seriesId) throws Exception {
        JSONObject source = PlaybackStore.getIptvSourceById(context, sourceId);
        if (source == null) {
            throw new Exception("Source not found");
        }
        String server = normalizeServer(source.optString("serverUrl", ""));
        String encUser = SecurityStore.encodePathSeg(source.optString("username", ""));
        String encPass = SecurityStore.encodePathSeg(source.optString("password", ""));
        JSONObject resp = new JSONObject(httpGet(
                xtreamApiUrl(source, "get_series_info", "series_id=" + URLEncoder.encode(seriesId, "UTF-8")),
                DEFAULT_UA, "", HTTP_TIMEOUT_MS));
        JSONObject episodesMap = resp.optJSONObject("episodes");
        JSONArray seasons = new JSONArray();
        if (episodesMap != null) {
            JSONArray names = episodesMap.names();
            if (names != null) {
                for (int i = 0; i < names.length(); i++) {
                    String seasonKey = names.optString(i);
                    JSONArray epArr = episodesMap.optJSONArray(seasonKey);
                    if (epArr == null) {
                        continue;
                    }
                    JSONArray mappedEps = new JSONArray();
                    for (int j = 0; j < epArr.length(); j++) {
                        JSONObject ep = epArr.optJSONObject(j);
                        if (ep == null) {
                            continue;
                        }
                        String epId = ep.optString("id", "");
                        String ext = ep.optString("container_extension", "mp4");
                        if (ext.isEmpty()) {
                            ext = "mp4";
                        }
                        int epIndex = j + 1;
                        JSONObject m = new JSONObject();
                        m.put("id", epId);
                        m.put("episodeNum", ep.optString("episode_num", String.valueOf(epIndex)));
                        m.put("title", ep.optString("title", "Episode " + epIndex));
                        m.put("url", server + "/series/" + encUser + "/" + encPass + "/"
                                + SecurityStore.encodePathSeg(epId) + "." + SecurityStore.encodePathSeg(ext));
                        mappedEps.put(m);
                    }
                    JSONObject seasonObj = new JSONObject();
                    seasonObj.put("season", seasonKey);
                    seasonObj.put("episodes", mappedEps);
                    seasons.put(seasonObj);
                }
            }
        }
        JSONObject result = new JSONObject();
        result.put("info", resp.optJSONObject("info"));
        result.put("seasons", seasons);
        return result;
    }
}
