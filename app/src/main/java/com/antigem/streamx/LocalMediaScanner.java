package com.antigem.streamx;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.Context;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Build;
import android.provider.MediaStore;
import android.util.Size;
import java.io.File;
import java.io.FileOutputStream;
import java.util.HashMap;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;

public final class LocalMediaScanner {
    private LocalMediaScanner() {
    }

    public static JSONObject scanVideos(Context context) {
        JSONObject result = new JSONObject();
        JSONArray videos = new JSONArray();
        Map<String, Integer> folderCounts = new HashMap<>();
        // Load resume map once instead of re-parsing SharedPreferences JSON per video (fixes N+1).
        Map<String, Long> resumeMap = PlaybackStore.getContinueWatchingMap(context);
        Uri baseUri = MediaStore.Video.Media.EXTERNAL_CONTENT_URI;
        String[] projection = {
                "_id",
                "_display_name",
                "title",
                "duration",
                "_size",
                "date_modified",
                "bucket_display_name",
                "mime_type",
                "width",
                "height"
        };
        Cursor cursor = null;
        try {
            cursor = context.getContentResolver().query(baseUri, projection, null, null, "date_modified DESC");
            if (cursor != null) {
                int idIdx = cursor.getColumnIndexOrThrow("_id");
                int nameIdx = cursor.getColumnIndexOrThrow("_display_name");
                int titleIdx = cursor.getColumnIndexOrThrow("title");
                int durIdx = cursor.getColumnIndexOrThrow("duration");
                int sizeIdx = cursor.getColumnIndexOrThrow("_size");
                int modIdx = cursor.getColumnIndexOrThrow("date_modified");
                int bucketIdx = cursor.getColumnIndex("bucket_display_name");
                int mimeIdx = cursor.getColumnIndex("mime_type");
                int widthIdx = cursor.getColumnIndex("width");
                int heightIdx = cursor.getColumnIndex("height");
                while (cursor.moveToNext()) {
                    long size = cursor.getLong(sizeIdx);
                    if (size <= 0) {
                        continue;
                    }
                    long id = cursor.getLong(idIdx);
                    String displayName = cursor.getString(nameIdx);
                    String rawTitle = cursor.getString(titleIdx);
                    String title;
                    if (displayName != null && !displayName.isEmpty()) {
                        title = displayName;
                    } else if (rawTitle != null && !rawTitle.isEmpty()) {
                        title = rawTitle;
                    } else {
                        title = "Video";
                    }
                    long durationMs = cursor.getLong(durIdx);
                    long dateMod = cursor.getLong(modIdx);
                    String folder = bucketIdx >= 0 ? cursor.getString(bucketIdx) : "Videos";
                    if (folder == null || folder.trim().isEmpty()) {
                        folder = "Internal Storage";
                    }
                    String mime = mimeIdx >= 0 ? cursor.getString(mimeIdx) : "video/mp4";
                    if (mime == null || mime.isEmpty()) {
                        mime = "video/mp4";
                    }
                    int width = widthIdx >= 0 ? cursor.getInt(widthIdx) : 0;
                    int height = heightIdx >= 0 ? cursor.getInt(heightIdx) : 0;
                    String contentUri = ContentUris.withAppendedId(baseUri, id).toString();
                    Long resumeMs = resumeMap.get(contentUri);

                    JSONObject obj = new JSONObject();
                    obj.put("id", id);
                    obj.put("uri", contentUri);
                    obj.put("title", title);
                    obj.put("folder", folder);
                    obj.put("durationMs", durationMs);
                    obj.put("size", size);
                    obj.put("dateModified", dateMod * 1000L);
                    obj.put("mimeType", mime);
                    obj.put("width", width);
                    obj.put("height", height);
                    obj.put("thumbUrl", "https://local.thumb/" + id + ".jpg");
                    obj.put("resumeMs", resumeMs != null ? resumeMs : 0L);
                    videos.put(obj);

                    Integer prev = folderCounts.get(folder);
                    folderCounts.put(folder, prev == null ? 1 : prev + 1);
                }
            }
        } catch (Throwable t) {
            try {
                result.put("error", String.valueOf(t.getMessage()));
            } catch (Throwable ignored) {
            }
        } finally {
            if (cursor != null) {
                try {
                    cursor.close();
                } catch (Throwable ignored) {
                }
            }
        }
        try {
            JSONArray folders = new JSONArray();
            for (Map.Entry<String, Integer> e : folderCounts.entrySet()) {
                JSONObject f = new JSONObject();
                f.put("name", e.getKey());
                f.put("count", e.getValue());
                folders.put(f);
            }
            result.put("videos", videos);
            result.put("folders", folders);
            result.put("total", videos.length());
        } catch (Throwable ignored) {
        }
        return result;
    }

    public static JSONObject scanAudio(Context context) {
        JSONObject result = new JSONObject();
        JSONArray tracks = new JSONArray();
        Map<String, Integer> folderCounts = new HashMap<>();
        Uri baseUri = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI;
        boolean useScopedCols = Build.VERSION.SDK_INT >= 29;
        String[] projection = useScopedCols
                ? new String[]{
                        "_id", "_display_name", "title", "artist", "album",
                        "duration", "_size", "date_modified", "mime_type",
                        "bucket_display_name", "relative_path"
                }
                : new String[]{
                        "_id", "_display_name", "title", "artist", "album",
                        "duration", "_size", "date_modified", "mime_type", "_data"
                };
        ContentResolver cr = context.getContentResolver();
        Cursor cursor = null;
        try {
            cursor = cr.query(baseUri, projection, "is_music!=0", null, "date_modified DESC");
            if (cursor != null && cursor.getCount() == 0) {
                cursor.close();
                cursor = cr.query(baseUri, projection, null, null, "date_modified DESC");
            }
            if (cursor != null) {
                int idIdx = cursor.getColumnIndexOrThrow("_id");
                int nameIdx = cursor.getColumnIndex("_display_name");
                int titleIdx = cursor.getColumnIndex("title");
                int artistIdx = cursor.getColumnIndex("artist");
                int albumIdx = cursor.getColumnIndex("album");
                int durIdx = cursor.getColumnIndex("duration");
                int sizeIdx = cursor.getColumnIndex("_size");
                int modIdx = cursor.getColumnIndex("date_modified");
                int mimeIdx = cursor.getColumnIndex("mime_type");
                int bucketIdx = useScopedCols ? cursor.getColumnIndex("bucket_display_name") : -1;
                int relIdx = useScopedCols ? cursor.getColumnIndex("relative_path") : -1;
                int dataIdx = !useScopedCols ? cursor.getColumnIndex("_data") : -1;

                while (cursor.moveToNext()) {
                    long size = sizeIdx >= 0 ? cursor.getLong(sizeIdx) : 0L;
                    long durationMs = durIdx >= 0 ? cursor.getLong(durIdx) : 0L;
                    if (size <= 0 || (durationMs > 0 && durationMs < 2000L)) {
                        continue;
                    }
                    long id = cursor.getLong(idIdx);
                    String displayName = nameIdx >= 0 ? cursor.getString(nameIdx) : null;
                    String rawTitle = titleIdx >= 0 ? cursor.getString(titleIdx) : null;
                    String artist = artistIdx >= 0 ? cursor.getString(artistIdx) : "";
                    String album = albumIdx >= 0 ? cursor.getString(albumIdx) : "";
                    long dateMod = modIdx >= 0 ? cursor.getLong(modIdx) : 0L;
                    String mime = mimeIdx >= 0 ? cursor.getString(mimeIdx) : "audio/mpeg";
                    if (mime == null || mime.isEmpty()) {
                        mime = "audio/mpeg";
                    }
                    if (artist == null || artist.trim().isEmpty() || "<unknown>".equalsIgnoreCase(artist.trim())) {
                        artist = "Unknown Artist";
                    }
                    if (album == null || "<unknown>".equalsIgnoreCase(album.trim())) {
                        album = "";
                    }
                    String folder = "Music";
                    if (useScopedCols) {
                        String bucket = bucketIdx >= 0 ? cursor.getString(bucketIdx) : null;
                        if (bucket != null && !bucket.trim().isEmpty()) {
                            folder = bucket.trim();
                        } else if (relIdx >= 0) {
                            String rel = cursor.getString(relIdx);
                            if (rel != null && !rel.trim().isEmpty()) {
                                String clean = rel.trim();
                                while (clean.endsWith("/")) {
                                    clean = clean.substring(0, clean.length() - 1);
                                }
                                int slash = clean.lastIndexOf('/');
                                folder = slash >= 0 ? clean.substring(slash + 1) : clean;
                                if (folder.isEmpty()) {
                                    folder = "Music";
                                }
                            }
                        }
                    } else if (dataIdx >= 0) {
                        String data = cursor.getString(dataIdx);
                        if (data != null && !data.isEmpty()) {
                            File parent = new File(data).getParentFile();
                            if (parent != null && parent.getName() != null && !parent.getName().isEmpty()) {
                                folder = parent.getName();
                            }
                        }
                    }
                    String title;
                    if (rawTitle != null && !rawTitle.trim().isEmpty()) {
                        title = rawTitle.trim();
                    } else if (displayName != null && !displayName.trim().isEmpty()) {
                        title = displayName.trim();
                    } else {
                        title = "Audio Track";
                    }

                    JSONObject obj = new JSONObject();
                    obj.put("id", id);
                    obj.put("uri", ContentUris.withAppendedId(baseUri, id).toString());
                    obj.put("title", title);
                    obj.put("artist", artist.trim());
                    obj.put("album", album.trim());
                    obj.put("folder", folder);
                    obj.put("durationMs", durationMs);
                    obj.put("size", size);
                    obj.put("dateModified", dateMod * 1000L);
                    obj.put("mimeType", mime);
                    tracks.put(obj);

                    Integer prev = folderCounts.get(folder);
                    folderCounts.put(folder, prev == null ? 1 : prev + 1);
                }
            }
        } catch (Throwable t) {
            try {
                result.put("error", String.valueOf(t.getMessage()));
            } catch (Throwable ignored) {
            }
        } finally {
            if (cursor != null) {
                try {
                    cursor.close();
                } catch (Throwable ignored) {
                }
            }
        }
        try {
            JSONArray folders = new JSONArray();
            for (Map.Entry<String, Integer> e : folderCounts.entrySet()) {
                JSONObject f = new JSONObject();
                f.put("name", e.getKey());
                f.put("count", e.getValue());
                folders.put(f);
            }
            result.put("tracks", tracks);
            result.put("folders", folders);
            result.put("total", tracks.length());
        } catch (Throwable ignored) {
        }
        return result;
    }

    public static File getOrCreateThumbnail(Context context, long videoId) {
        try {
            File dir = new File(context.getCacheDir(), "thumbs");
            if (!dir.exists()) {
                dir.mkdirs();
            }
            File out = new File(dir, videoId + ".jpg");
            if (out.exists() && out.length() > 100) {
                return out;
            }
            ContentResolver cr = context.getContentResolver();
            Uri uri = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, videoId);
            Bitmap bmp = null;
            if (Build.VERSION.SDK_INT >= 29) {
                try {
                    bmp = cr.loadThumbnail(uri, new Size(360, 204), null);
                } catch (Throwable ignored) {
                }
            }
            if (bmp == null) {
                try {
                    bmp = MediaStore.Video.Thumbnails.getThumbnail(cr, videoId, 1, null);
                } catch (Throwable ignored) {
                }
            }
            if (bmp != null) {
                try (FileOutputStream fos = new FileOutputStream(out)) {
                    bmp.compress(Bitmap.CompressFormat.JPEG, 80, fos);
                    fos.flush();
                } finally {
                    bmp.recycle();
                }
                return out;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }
}
