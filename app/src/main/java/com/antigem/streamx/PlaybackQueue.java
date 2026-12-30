package com.antigem.streamx;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

public final class PlaybackQueue {
    private static final List<QueueItem> ITEMS = new ArrayList<>();
    private static int currentIndex = -1;

    public static final class QueueItem {
        public final String authToken;
        public final String chatId;
        public final boolean isLive;
        public final String mimeType;
        public final String referer;
        public final long resumeMs;
        public final String serverBaseUrl;
        public final String sourceType;
        public final String subtitle;
        public final String thumbnail;
        public final String title;
        public final String url;
        public final String userAgent;

        public QueueItem(
                String url,
                String title,
                String subtitle,
                String mimeType,
                String sourceType,
                String userAgent,
                String referer,
                String thumbnail,
                boolean isLive,
                long resumeMs,
                String chatId,
                String serverBaseUrl,
                String authToken) {
            this.url = url == null ? "" : url;
            this.title = (title == null || title.isEmpty()) ? "StreamX Video" : title;
            this.subtitle = subtitle == null ? "" : subtitle;
            this.mimeType = (mimeType == null || mimeType.isEmpty()) ? "video/*" : mimeType;
            this.sourceType = (sourceType == null || sourceType.isEmpty()) ? "stream" : sourceType;
            this.userAgent = userAgent == null ? "" : userAgent.trim();
            this.referer = referer == null ? "" : referer.trim();
            this.thumbnail = thumbnail == null ? "" : thumbnail;
            this.isLive = isLive;
            this.resumeMs = Math.max(0L, resumeMs);
            this.chatId = (chatId == null || chatId.isEmpty()) ? "me" : chatId;
            this.serverBaseUrl = (serverBaseUrl == null || serverBaseUrl.isEmpty())
                    ? "http://localhost:3490"
                    : serverBaseUrl;
            this.authToken = authToken == null ? "" : authToken;
        }
    }

    private PlaybackQueue() {
    }

    public static synchronized void setSingle(QueueItem item) {
        ITEMS.clear();
        if (item != null && !item.url.isEmpty()) {
            ITEMS.add(item);
            currentIndex = 0;
        } else {
            currentIndex = -1;
        }
    }

    public static synchronized void setQueue(List<QueueItem> list, int index) {
        ITEMS.clear();
        if (list != null) {
            for (QueueItem item : list) {
                if (item != null && !item.url.isEmpty()) {
                    ITEMS.add(item);
                }
            }
        }
        if (ITEMS.isEmpty()) {
            currentIndex = -1;
        } else {
            currentIndex = Math.max(0, Math.min(index, ITEMS.size() - 1));
        }
    }

    public static synchronized void setQueueFromJson(
            String json,
            int startIndex,
            String defaultChatId,
            String defaultServerBaseUrl,
            String defaultAuthToken) {
        List<QueueItem> items = new ArrayList<>();
        if (json != null && !json.trim().isEmpty()) {
            try {
                JSONArray arr = new JSONArray(json);
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject obj = arr.optJSONObject(i);
                    if (obj == null) {
                        continue;
                    }
                    String url = obj.optString("url", "");
                    if (url.isEmpty()) {
                        url = obj.optString("streamUrl", "");
                    }
                    if (url.isEmpty()) {
                        url = obj.optString("uri", "");
                    }
                    if (url.isEmpty() || !SecurityStore.isAllowedMediaScheme(url)) {
                        continue;
                    }
                    String title = obj.optString("title", "");
                    if (title.isEmpty()) {
                        title = obj.optString("name", "");
                    }
                    if (title.isEmpty()) {
                        title = obj.optString("fileName", "Video");
                    }
                    String subtitle = obj.optString("subtitle", "");
                    if (subtitle.isEmpty()) {
                        subtitle = obj.optString("group", "");
                    }
                    String thumb = obj.optString("thumbnail", "");
                    if (thumb.isEmpty()) {
                        thumb = obj.optString("thumbUrl", "");
                    }
                    if (thumb.isEmpty()) {
                        thumb = obj.optString("logo", "");
                    }
                    items.add(new QueueItem(
                            url,
                            title,
                            subtitle,
                            obj.optString("mimeType", "video/*"),
                            obj.optString("sourceType", "stream"),
                            obj.optString("userAgent", ""),
                            obj.optString("referer", ""),
                            thumb,
                            obj.optBoolean("isLive", false),
                            obj.optLong("resumeMs", 0L),
                            obj.optString("chatId", defaultChatId),
                            obj.optString("serverBaseUrl", defaultServerBaseUrl),
                            obj.optString("authToken", defaultAuthToken)));
                }
            } catch (Throwable ignored) {
            }
        }
        setQueue(items, startIndex);
    }

    public static synchronized int size() {
        return ITEMS.size();
    }

    public static synchronized int getCurrentIndex() {
        return currentIndex;
    }

    public static synchronized boolean hasPrev() {
        return currentIndex > 0 && currentIndex < ITEMS.size();
    }

    public static synchronized boolean hasNext() {
        return currentIndex >= 0 && currentIndex + 1 < ITEMS.size();
    }

    public static synchronized QueueItem getCurrent() {
        if (currentIndex >= 0 && currentIndex < ITEMS.size()) {
            return ITEMS.get(currentIndex);
        }
        return null;
    }

    public static synchronized QueueItem movePrev() {
        if (!hasPrev()) {
            return null;
        }
        currentIndex--;
        return ITEMS.get(currentIndex);
    }

    public static synchronized QueueItem moveNext() {
        if (!hasNext()) {
            return null;
        }
        currentIndex++;
        return ITEMS.get(currentIndex);
    }

    public static synchronized QueueItem moveTo(int index) {
        if (index >= 0 && index < ITEMS.size()) {
            currentIndex = index;
            return ITEMS.get(index);
        }
        return null;
    }

    public static synchronized List<QueueItem> getItemsSnapshot() {
        if (ITEMS.isEmpty()) {
            return Collections.emptyList();
        }
        return new ArrayList<>(ITEMS);
    }

    public static synchronized void clear() {
        ITEMS.clear();
        currentIndex = -1;
    }
}
