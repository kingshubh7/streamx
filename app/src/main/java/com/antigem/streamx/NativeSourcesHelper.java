package com.antigem.streamx;

import android.content.Context;
import android.content.SharedPreferences;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONObject;

public final class NativeSourcesHelper {
    private static final Pattern ATTR_PATTERN = Pattern.compile("([a-zA-Z0-9_-]+)\\s*=\\s*\"([^\"]*)\"");
    private static final long FREE_TV_TTL_MS = 21600000L;
    private static final String JF_PREFS = "streamx_jellyfin";
    private static final String KEY_JF_DEVICE_ID = "device_id";
    private static final int MAX_JF_RESPONSE_BYTES = 20971520; // 20 MB
    private static final int HTTP_TIMEOUT_MS = 20000;

    private NativeSourcesHelper() {
    }

    private static synchronized String getJellyfinAuthHeader(Context context) {
        SharedPreferences sp = context.getSharedPreferences(JF_PREFS, Context.MODE_PRIVATE);
        String deviceId = sp.getString(KEY_JF_DEVICE_ID, "");
        if (deviceId == null || deviceId.isEmpty()) {
            deviceId = "streamx-" + UUID.randomUUID().toString();
            sp.edit().putString(KEY_JF_DEVICE_ID, deviceId).apply();
        }
        return "MediaBrowser Client=\"StreamX\", Device=\"Android\", DeviceId=\""
                + deviceId + "\", Version=\"1.7\"";
    }

    private static String getUnsealedToken(SharedPreferences sp) {
        String raw = sp.getString("accessToken", "");
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        if (!SecurityStore.isSealed(raw)) {
            sp.edit().putString("accessToken", SecurityStore.seal(raw)).apply();
            return raw;
        }
        return SecurityStore.unseal(raw);
    }

    public static JSONArray getFreeTvCategories() {
        JSONArray arr = new JSONArray();
        addFreeTvCat(arr, "in", "India", "https://iptv-org.github.io/iptv/countries/in.m3u");
        addFreeTvCat(arr, "movies", "Movies", "https://iptv-org.github.io/iptv/categories/movies.m3u");
        addFreeTvCat(arr, "news", "News", "https://iptv-org.github.io/iptv/categories/news.m3u");
        addFreeTvCat(arr, "music", "Music", "https://iptv-org.github.io/iptv/categories/music.m3u");
        addFreeTvCat(arr, "sports", "Sports", "https://iptv-org.github.io/iptv/categories/sports.m3u");
        addFreeTvCat(arr, "entertainment", "Entertainment", "https://iptv-org.github.io/iptv/categories/entertainment.m3u");
        addFreeTvCat(arr, "kids", "Kids", "https://iptv-org.github.io/iptv/categories/kids.m3u");
        addFreeTvCat(arr, "documentary", "Documentary", "https://iptv-org.github.io/iptv/categories/documentary.m3u");
        addFreeTvCat(arr, "all", "Global All", "https://iptv-org.github.io/iptv/index.m3u");
        return arr;
    }

    private static void addFreeTvCat(JSONArray arr, String key, String label, String url) {
        try {
            JSONObject obj = new JSONObject();
            obj.put("key", key);
            obj.put("label", label);
            obj.put("url", url);
            arr.put(obj);
        } catch (Throwable ignored) {
        }
    }

    private static String freeTvUrlForKey(String key) {
        JSONArray cats = getFreeTvCategories();
        for (int i = 0; i < cats.length(); i++) {
            JSONObject obj = cats.optJSONObject(i);
            if (obj != null && obj.optString("key").equalsIgnoreCase(key)) {
                return obj.optString("url");
            }
        }
        return "https://iptv-org.github.io/iptv/countries/in.m3u";
    }

    public static JSONObject queryFreeTv(
            Context context, String key, String query, int offset, int limit, boolean forceRefresh) {
        JSONObject out = new JSONObject();
        try {
            String safeKey = (key == null || key.trim().isEmpty())
                    ? "in"
                    : key.trim().toLowerCase(Locale.US).replaceAll("[^a-z0-9_]", "");
            if (safeKey.isEmpty()) {
                safeKey = "in";
            }
            File dir = new File(context.getCacheDir(), "freetv");
            if (!dir.exists()) {
                dir.mkdirs();
            }
            File cache = new File(dir, safeKey + ".json");
            JSONArray all = null;
            if (!forceRefresh && cache.exists() && (System.currentTimeMillis() - cache.lastModified()) < FREE_TV_TTL_MS) {
                try {
                    all = new JSONArray(readFile(cache));
                } catch (Throwable ignored) {
                }
            }
            if (all == null) {
                all = parseSimpleM3u(IptvHelper.httpGet(freeTvUrlForKey(safeKey), "StreamX/1.7", "", 25000));
                writeFile(cache, all.toString());
            }
            String q = query != null ? query.trim().toLowerCase(Locale.US) : "";
            JSONArray filtered = new JSONArray();
            for (int i = 0; i < all.length(); i++) {
                JSONObject item = all.optJSONObject(i);
                if (item == null) {
                    continue;
                }
                if (!q.isEmpty()) {
                    String hay = (item.optString("name") + " " + item.optString("group")).toLowerCase(Locale.US);
                    if (!hay.contains(q)) {
                        continue;
                    }
                }
                filtered.put(item);
            }
            int start = Math.max(0, offset);
            int pageSize = Math.max(10, Math.min(limit, 120));
            int end = Math.min(filtered.length(), start + pageSize);
            JSONArray page = new JSONArray();
            for (int i = start; i < end; i++) {
                page.put(filtered.optJSONObject(i));
            }
            out.put("ok", true);
            out.put("key", safeKey);
            out.put("total", filtered.length());
            out.put("offset", start);
            out.put("hasMore", end < filtered.length());
            out.put("items", page);
        } catch (Throwable t) {
            try {
                out.put("ok", false);
                out.put("error", String.valueOf(t.getMessage()));
            } catch (Throwable ignored) {
            }
        }
        return out;
    }

    private static JSONArray parseSimpleM3u(String text) {
        JSONArray out = new JSONArray();
        if (text == null || text.isEmpty()) {
            return out;
        }
        String group = "Live TV";
        String name = "";
        String logo = "";
        String ua = "";
        String ref = "";
        for (String rawLine : text.split("\\r?\\n")) {
            String line = rawLine.trim();
            if (line.isEmpty()) {
                continue;
            }
            if (line.startsWith("#EXTINF:")) {
                group = "Live TV";
                logo = "";
                ua = "";
                ref = "";
                Matcher m = ATTR_PATTERN.matcher(line);
                while (m.find()) {
                    String k = m.group(1).toLowerCase(Locale.US);
                    String v = m.group(2).trim();
                    if ("tvg-logo".equals(k)) {
                        logo = v;
                    } else if ("group-title".equals(k) && !v.isEmpty()) {
                        group = v;
                    } else if ("user-agent".equals(k)) {
                        ua = v;
                    }
                }
                int comma = line.lastIndexOf(',');
                name = (comma >= 0 && comma + 1 < line.length()) ? line.substring(comma + 1).trim() : "";
            } else if (line.startsWith("#EXTVLCOPT:")) {
                String opt = line.substring(11).trim();
                String lower = opt.toLowerCase(Locale.US);
                if (lower.startsWith("http-user-agent=")) {
                    ua = opt.substring(16).trim();
                } else if (lower.startsWith("http-referrer=")) {
                    ref = opt.substring(14).trim();
                }
            } else if (!line.startsWith("#")) {
                if (line.startsWith("http://") || line.startsWith("https://")) {
                    try {
                        JSONObject ch = new JSONObject();
                        ch.put("name", name.isEmpty() ? "Live Channel" : name);
                        ch.put("url", line);
                        ch.put("logo", logo);
                        ch.put("group", group);
                        ch.put("userAgent", ua);
                        ch.put("referer", ref);
                        out.put(ch);
                        if (out.length() >= 4000) {
                            break;
                        }
                    } catch (Throwable ignored) {
                    }
                }
                group = "Live TV";
                name = "";
                logo = "";
                ua = "";
                ref = "";
            }
        }
        return out;
    }

    public static JSONObject searchArchiveMovies(String category, String query, int page) {
        JSONObject out = new JSONObject();
        try {
            String base;
            if ("scifi".equals(category)) {
                base = "collection:SciFi_Horror";
            } else if ("comedy".equals(category)) {
                base = "collection:comedy_films";
            } else if ("animation".equals(category)) {
                base = "collection:animationandcartoons";
            } else if ("documentary".equals(category)) {
                base = "collection:documentaries";
            } else if ("hindi".equals(category)) {
                base = "(hindi OR bollywood OR indian)";
            } else {
                base = "collection:feature_films";
            }
            String q = query != null ? query.trim() : "";
            String fullQuery = q.isEmpty()
                    ? base + " AND mediatype:movies AND format:MPEG4"
                    : "(" + q + ") AND mediatype:movies AND format:MPEG4";
            int safePage = Math.max(1, page);
            String url = "https://archive.org/advancedsearch.php?q=" + URLEncoder.encode(fullQuery, "UTF-8")
                    + "&fl[]=identifier&fl[]=title&fl[]=year&fl[]=description&fl[]=downloads"
                    + "&sort[]=downloads+desc&rows=28&page=" + safePage + "&output=json";
            JSONObject resp = new JSONObject(IptvHelper.httpGet(url, "StreamX/1.7", "", HTTP_TIMEOUT_MS))
                    .optJSONObject("response");
            int total = resp != null ? resp.optInt("numFound", 0) : 0;
            JSONArray docs = resp != null ? resp.optJSONArray("docs") : null;
            JSONArray items = new JSONArray();
            if (docs != null) {
                for (int i = 0; i < docs.length(); i++) {
                    JSONObject doc = docs.optJSONObject(i);
                    if (doc == null) {
                        continue;
                    }
                    String id = doc.optString("identifier", "").trim();
                    if (id.isEmpty()) {
                        continue;
                    }
                    Object descRaw = doc.opt("description");
                    String desc;
                    if (descRaw instanceof JSONArray && ((JSONArray) descRaw).length() > 0) {
                        desc = String.valueOf(((JSONArray) descRaw).opt(0));
                    } else {
                        desc = descRaw != null ? String.valueOf(descRaw) : "";
                    }
                    desc = desc.replaceAll("<[^>]+>", "").trim();
                    if (desc.length() > 160) {
                        desc = desc.substring(0, 157) + "...";
                    }
                    JSONObject item = new JSONObject();
                    item.put("id", id);
                    item.put("title", doc.optString("title", id));
                    item.put("year", doc.optString("year", ""));
                    item.put("description", desc);
                    item.put("downloads", doc.optLong("downloads", 0L));
                    item.put("poster", "https://archive.org/services/img/" + URLEncoder.encode(id, "UTF-8"));
                    items.put(item);
                }
            }
            out.put("ok", true);
            out.put("category", category != null ? category : "classics");
            out.put("page", safePage);
            out.put("total", total);
            out.put("hasMore", safePage * 28 < total);
            out.put("items", items);
        } catch (Throwable t) {
            try {
                out.put("ok", false);
                out.put("error", String.valueOf(t.getMessage()));
            } catch (Throwable ignored) {
            }
        }
        return out;
    }

    public static JSONObject resolveArchiveMovie(String idRaw) {
        JSONObject out = new JSONObject();
        try {
            if (idRaw == null || idRaw.trim().isEmpty()) {
                throw new Exception("Invalid movie ID");
            }
            String id = idRaw.trim();
            JSONObject root = new JSONObject(IptvHelper.httpGet(
                    "https://archive.org/metadata/" + URLEncoder.encode(id, "UTF-8"),
                    "StreamX/1.7", "", HTTP_TIMEOUT_MS));
            JSONObject meta = root.optJSONObject("metadata");
            JSONArray files = root.optJSONArray("files");
            if (files == null || files.length() == 0) {
                throw new Exception("No playable video files found");
            }
            String bestName = null;
            long bestScore = -1L;
            long bestSize = 0L;
            for (int i = 0; i < files.length(); i++) {
                JSONObject f = files.optJSONObject(i);
                if (f == null) {
                    continue;
                }
                String name = f.optString("name", "");
                String lower = name.toLowerCase(Locale.US);
                String format = f.optString("format", "").toLowerCase(Locale.US);
                if (!lower.endsWith(".mp4") && !lower.endsWith(".mkv") && !lower.endsWith(".webm")) {
                    continue;
                }
                if (lower.contains("512kb") && bestScore > 100L) {
                    continue;
                }
                long size = 0L;
                try {
                    size = Long.parseLong(f.optString("size", "0"));
                } catch (Throwable ignored) {
                }
                long score = lower.endsWith(".mp4") ? 500L : 0L;
                if (format.contains("h.264")) {
                    score += 300L;
                }
                if (format.contains("mpeg4")) {
                    score += 200L;
                }
                if (lower.contains("720") || lower.contains("1080")) {
                    score += 100L;
                }
                if (lower.contains("ia.mp4")) {
                    score += 50L;
                }
                if (size > 5242880L) {
                    score += 120L;
                }
                if (score > bestScore || (score == bestScore && size > bestSize)) {
                    bestScore = score;
                    bestSize = size;
                    bestName = name;
                }
            }
            if (bestName == null) {
                throw new Exception(Lang.tr(
                        "No direct MP4 stream found for this item",
                        "इस आइटम में कोई सीधा MP4 स्ट्रीम नहीं मिला"));
            }
            StringBuilder encodedPath = new StringBuilder();
            String[] parts = bestName.split("/");
            for (int i = 0; i < parts.length; i++) {
                if (i > 0) {
                    encodedPath.append('/');
                }
                encodedPath.append(SecurityStore.encodePathSeg(parts[i]));
            }
            String streamUrl = "https://archive.org/download/"
                    + SecurityStore.encodePathSeg(id) + "/" + encodedPath;
            String title = meta != null ? meta.optString("title", id) : id;
            String year = meta != null ? meta.optString("year", "") : "";
            String lowerBest = bestName.toLowerCase(Locale.US);
            String mime = lowerBest.endsWith(".mkv")
                    ? "video/x-matroska"
                    : (lowerBest.endsWith(".webm") ? "video/webm" : "video/mp4");
            out.put("ok", true);
            out.put("id", id);
            out.put("title", title);
            out.put("subtitle", year.isEmpty() ? "Internet Archive • Free" : year + " • Internet Archive");
            out.put("streamUrl", streamUrl);
            out.put("mimeType", mime);
            out.put("poster", "https://archive.org/services/img/" + URLEncoder.encode(id, "UTF-8"));
        } catch (Throwable t) {
            try {
                out.put("ok", false);
                out.put("error", String.valueOf(t.getMessage()));
            } catch (Throwable ignored) {
            }
        }
        return out;
    }

    public static JSONObject getJellyfinStatus(Context context) {
        SharedPreferences sp = context.getSharedPreferences(JF_PREFS, Context.MODE_PRIVATE);
        JSONObject out = new JSONObject();
        try {
            String serverUrl = sp.getString("serverUrl", "");
            String token = getUnsealedToken(sp);
            String userId = sp.getString("userId", "");
            boolean connected = !serverUrl.isEmpty() && !token.isEmpty() && !userId.isEmpty();
            out.put("connected", connected);
            out.put("serverUrl", serverUrl);
            out.put("userId", userId);
            out.put("username", sp.getString("username", ""));
            out.put("serverName", sp.getString("serverName", ""));
        } catch (Throwable ignored) {
        }
        return out;
    }

    public static void logoutJellyfin(Context context) {
        SharedPreferences sp = context.getSharedPreferences(JF_PREFS, Context.MODE_PRIVATE);
        String deviceId = sp.getString(KEY_JF_DEVICE_ID, "");
        SharedPreferences.Editor ed = sp.edit().clear();
        if (deviceId != null && !deviceId.isEmpty()) {
            ed.putString(KEY_JF_DEVICE_ID, deviceId);
        }
        ed.apply();
    }

    private static String normalizeBaseUrl(String raw) {
        String s = raw == null ? "" : raw.trim();
        while (s.endsWith("/")) {
            s = s.substring(0, s.length() - 1);
        }
        if (s.isEmpty() || s.startsWith("http://") || s.startsWith("https://")) {
            return s;
        }
        return "http://" + s;
    }

    private static String jfHttp(
            Context context, String urlStr, String method, String token, String jsonBody) throws Exception {
        if (!SecurityStore.isHttpOrHttps(urlStr)) {
            throw new Exception("Invalid Jellyfin server URL");
        }
        HttpURLConnection conn = null;
        InputStream in = null;
        try {
            conn = (HttpURLConnection) new URL(urlStr).openConnection();
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(HTTP_TIMEOUT_MS);
            conn.setRequestMethod(method);
            conn.setRequestProperty("Accept", "application/json");
            conn.setRequestProperty("X-Emby-Authorization", getJellyfinAuthHeader(context));
            if (token != null && !token.isEmpty()) {
                conn.setRequestProperty("X-Emby-Token", token);
            }
            if (jsonBody != null) {
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
                byte[] bytes = jsonBody.getBytes(StandardCharsets.UTF_8);
                try (OutputStream os = conn.getOutputStream()) {
                    os.write(bytes);
                    os.flush();
                }
            }
            int code = conn.getResponseCode();
            in = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            if (in != null) {
                byte[] buf = new byte[8192];
                int total = 0;
                int n;
                while ((n = in.read(buf)) != -1) {
                    total += n;
                    if (total > MAX_JF_RESPONSE_BYTES) {
                        throw new Exception("Jellyfin response exceeds 20 MB limit");
                    }
                    bos.write(buf, 0, n);
                }
            }
            String body = new String(bos.toByteArray(), StandardCharsets.UTF_8);
            if (code >= 200 && code < 300) {
                return body;
            }
            String suffix = (body.length() > 0 && body.length() < 120) ? ": " + body : "";
            throw new Exception("Jellyfin HTTP " + code + suffix);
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

    public static JSONObject loginJellyfin(Context context, String rawUrl, String user, String pass) {
        JSONObject out = new JSONObject();
        try {
            String server = normalizeBaseUrl(rawUrl);
            if (server.isEmpty()) {
                throw new Exception(Lang.tr(
                        context,
                        "Please enter a Server URL (e.g. http://192.168.1.5:8096)",
                        "कृपया सर्वर URL दर्ज करें (जैसे http://192.168.1.5:8096)"));
            }
            if (user == null || user.trim().isEmpty()) {
                throw new Exception(Lang.tr(context, "Please enter a username", "कृपया उपयोगकर्ता नाम दर्ज करें"));
            }
            JSONObject payload = new JSONObject();
            payload.put("Username", user.trim());
            payload.put("Pw", pass == null ? "" : pass);
            JSONObject resp = new JSONObject(
                    jfHttp(context, server + "/Users/AuthenticateByName", "POST", "", payload.toString()));
            String token = resp.optString("AccessToken", "");
            JSONObject userObj = resp.optJSONObject("User");
            String userId = userObj != null ? userObj.optString("Id", "") : "";
            String userName = userObj != null ? userObj.optString("Name", user.trim()) : user.trim();
            if (token.isEmpty() || userId.isEmpty()) {
                throw new Exception(Lang.tr(
                        context,
                        "Login failed — missing token or user ID",
                        "लॉगिन विफल — टोकन या उपयोगकर्ता आईडी नहीं मिली"));
            }
            String serverName = "Jellyfin";
            try {
                serverName = new JSONObject(jfHttp(context, server + "/System/Info/Public", "GET", "", null))
                        .optString("ServerName", "Jellyfin");
            } catch (Throwable ignored) {
            }
            context.getSharedPreferences(JF_PREFS, Context.MODE_PRIVATE).edit()
                    .putString("serverUrl", server)
                    .putString("accessToken", SecurityStore.seal(token))
                    .putString("userId", userId)
                    .putString("username", userName)
                    .putString("serverName", serverName)
                    .apply();
            out.put("ok", true);
            out.put("status", getJellyfinStatus(context));
        } catch (Throwable t) {
            try {
                out.put("ok", false);
                out.put("error", String.valueOf(t.getMessage()));
            } catch (Throwable ignored) {
            }
        }
        return out;
    }

    public static JSONObject loadJellyfinViews(Context context) {
        JSONObject out = new JSONObject();
        try {
            SharedPreferences sp = context.getSharedPreferences(JF_PREFS, Context.MODE_PRIVATE);
            String server = sp.getString("serverUrl", "");
            String token = getUnsealedToken(sp);
            String userId = sp.getString("userId", "");
            if (server.isEmpty() || token.isEmpty() || userId.isEmpty()) {
                throw new Exception("Jellyfin not connected");
            }
            String encUid = SecurityStore.encodePathSeg(userId);
            JSONArray items = new JSONObject(
                    jfHttp(context, server + "/Users/" + encUid + "/Views", "GET", token, null))
                    .optJSONArray("Items");
            JSONArray libs = new JSONArray();
            if (items != null) {
                for (int i = 0; i < items.length(); i++) {
                    JSONObject it = items.optJSONObject(i);
                    if (it == null) {
                        continue;
                    }
                    JSONObject lib = new JSONObject();
                    lib.put("id", it.optString("Id"));
                    lib.put("name", it.optString("Name", "Library"));
                    lib.put("type", it.optString("CollectionType", ""));
                    libs.put(lib);
                }
            }
            JSONArray resume = new JSONArray();
            try {
                JSONArray rItems = new JSONObject(jfHttp(
                        context,
                        server + "/Users/" + encUid
                                + "/Items/Resume?Limit=16&MediaTypes=Video&Fields=Overview,ProductionYear,RunTimeTicks,SeriesName",
                        "GET", token, null)).optJSONArray("Items");
                if (rItems != null) {
                    for (int i = 0; i < rItems.length(); i++) {
                        resume.put(mapJellyfinItem(server, token, rItems.optJSONObject(i)));
                    }
                }
            } catch (Throwable ignored) {
            }
            out.put("ok", true);
            out.put("libraries", libs);
            out.put("resume", resume);
        } catch (Throwable t) {
            try {
                out.put("ok", false);
                out.put("error", String.valueOf(t.getMessage()));
            } catch (Throwable ignored) {
            }
        }
        return out;
    }

    public static JSONObject loadJellyfinItems(
            Context context, String parentId, String query, int startIndex) {
        JSONObject out = new JSONObject();
        try {
            SharedPreferences sp = context.getSharedPreferences(JF_PREFS, Context.MODE_PRIVATE);
            String server = sp.getString("serverUrl", "");
            String token = getUnsealedToken(sp);
            String userId = sp.getString("userId", "");
            if (server.isEmpty() || token.isEmpty() || userId.isEmpty()) {
                throw new Exception("Jellyfin not connected");
            }
            StringBuilder url = new StringBuilder(server)
                    .append("/Users/")
                    .append(SecurityStore.encodePathSeg(userId))
                    .append("/Items?Recursive=true&Limit=50&StartIndex=")
                    .append(Math.max(0, startIndex))
                    .append("&Fields=Overview,ProductionYear,RunTimeTicks,CommunityRating,SeriesName,ParentIndexNumber,IndexNumber");
            String q = query != null ? query.trim() : "";
            if (q.isEmpty()) {
                url.append("&IncludeItemTypes=Movie,Series&SortBy=DateCreated,SortName&SortOrder=Descending");
                if (parentId != null && !parentId.trim().isEmpty() && !"__ALL__".equals(parentId)) {
                    url.append("&ParentId=").append(URLEncoder.encode(parentId.trim(), "UTF-8"));
                }
            } else {
                url.append("&IncludeItemTypes=Movie,Series,Episode&SearchTerm=")
                        .append(URLEncoder.encode(q, "UTF-8"));
            }
            JSONObject resp = new JSONObject(jfHttp(context, url.toString(), "GET", token, null));
            JSONArray raw = resp.optJSONArray("Items");
            JSONArray items = new JSONArray();
            if (raw != null) {
                for (int i = 0; i < raw.length(); i++) {
                    JSONObject it = raw.optJSONObject(i);
                    if (it != null) {
                        items.put(mapJellyfinItem(server, token, it));
                    }
                }
            }
            out.put("ok", true);
            out.put("parentId", (parentId == null || parentId.trim().isEmpty()) ? "__ALL__" : parentId.trim());
            out.put("query", q);
            out.put("total", resp.optInt("TotalRecordCount", items.length()));
            out.put("items", items);
        } catch (Throwable t) {
            try {
                out.put("ok", false);
                out.put("error", String.valueOf(t.getMessage()));
            } catch (Throwable ignored) {
            }
        }
        return out;
    }

    public static JSONObject loadJellyfinEpisodes(Context context, String seriesId) {
        JSONObject out = new JSONObject();
        try {
            SharedPreferences sp = context.getSharedPreferences(JF_PREFS, Context.MODE_PRIVATE);
            String server = sp.getString("serverUrl", "");
            String token = getUnsealedToken(sp);
            String userId = sp.getString("userId", "");
            if (server.isEmpty() || token.isEmpty() || userId.isEmpty()) {
                throw new Exception("Jellyfin not connected");
            }
            String url = server + "/Shows/" + SecurityStore.encodePathSeg(seriesId)
                    + "/Episodes?UserId=" + URLEncoder.encode(userId, "UTF-8")
                    + "&Fields=Overview,RunTimeTicks,ParentIndexNumber,IndexNumber,SeriesName";
            JSONArray raw = new JSONObject(jfHttp(context, url, "GET", token, null)).optJSONArray("Items");
            JSONArray eps = new JSONArray();
            if (raw != null) {
                for (int i = 0; i < raw.length(); i++) {
                    JSONObject it = raw.optJSONObject(i);
                    if (it != null) {
                        eps.put(mapJellyfinItem(server, token, it));
                    }
                }
            }
            out.put("ok", true);
            out.put("seriesId", seriesId);
            out.put("episodes", eps);
        } catch (Throwable t) {
            try {
                out.put("ok", false);
                out.put("error", String.valueOf(t.getMessage()));
            } catch (Throwable ignored) {
            }
        }
        return out;
    }

    private static JSONObject mapJellyfinItem(String server, String token, JSONObject item) {
        JSONObject out = new JSONObject();
        if (item == null) {
            return out;
        }
        try {
            String id = item.optString("Id", "");
            String type = item.optString("Type", "Movie");
            String title = item.optString("Name", "Untitled");
            String seriesName = item.optString("SeriesName", "");
            int seasonNum = item.optInt("ParentIndexNumber", 0);
            int epNum = item.optInt("IndexNumber", 0);
            long ticks = item.optLong("RunTimeTicks", 0L);
            long durationMs = ticks > 0 ? ticks / 10000L : 0L;
            String subtitle = item.optString("ProductionYear", "");
            String rating = item.has("CommunityRating")
                    ? String.format(Locale.US, "%.1f", item.optDouble("CommunityRating", 0.0d))
                    : "";
            if ("Episode".equals(type)) {
                String prefix = (seasonNum > 0 && epNum > 0) ? ("S" + seasonNum + "E" + epNum + " • ") : "";
                subtitle = prefix + (seriesName.isEmpty() ? "Episode" : seriesName);
            } else if (!rating.isEmpty() && !"0.0".equals(rating)) {
                subtitle = (subtitle.isEmpty() ? "" : subtitle + " • ") + "★ " + rating;
            }
            String encId = SecurityStore.encodePathSeg(id);
            String encKey = URLEncoder.encode(token, "UTF-8");
            out.put("id", id);
            out.put("type", type);
            out.put("title", title);
            out.put("subtitle", subtitle);
            out.put("durationMs", durationMs);
            out.put("poster", server + "/Items/" + encId + "/Images/Primary?maxHeight=480&quality=82&api_key=" + encKey);
            out.put("streamUrl", server + "/Videos/" + encId + "/stream?Static=true&api_key=" + encKey);
        } catch (Throwable ignored) {
        }
        return out;
    }

    private static String readFile(File file) throws Exception {
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8))) {
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) {
                sb.append(line);
            }
            return sb.toString();
        }
    }

    private static void writeFile(File file, String content) throws Exception {
        try (FileOutputStream fos = new FileOutputStream(file)) {
            fos.write(content.getBytes(StandardCharsets.UTF_8));
            fos.flush();
        }
    }
}
