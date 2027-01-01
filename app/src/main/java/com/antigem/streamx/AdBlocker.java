package com.antigem.streamx;

import android.content.Context;
import android.net.Uri;
import android.webkit.WebResourceResponse;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Lightweight on-device WebView ad blocker used strictly inside MusicWebActivity.
 * Does NOT touch PlayerActivity / LibVLC native playback.
 */
public final class AdBlocker {
    private static final String ASSET_FILE = "adblock_domains.txt";
    private static final byte[] EMPTY_BYTES = new byte[0];
    // 1x1 transparent GIF so blocked ad images collapse cleanly without broken-image icons.
    private static final byte[] TRANSPARENT_GIF = new byte[]{
            0x47, 0x49, 0x46, 0x38, 0x39, 0x61, 0x01, 0x00, 0x01, 0x00,
            (byte) 0x80, 0x00, 0x00, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF,
            0x00, 0x00, 0x00, 0x21, (byte) 0xF9, 0x04, 0x01, 0x00, 0x00,
            0x00, 0x00, 0x2C, 0x00, 0x00, 0x00, 0x00, 0x01, 0x00, 0x01,
            0x00, 0x00, 0x02, 0x02, 0x44, 0x01, 0x00, 0x3B
    };
    private static final Map<String, String> NO_CACHE_HEADERS;

    static {
        Map<String, String> headers = new HashMap<>();
        headers.put("Cache-Control", "no-store");
        headers.put("Access-Control-Allow-Origin", "*");
        NO_CACHE_HEADERS = Collections.unmodifiableMap(headers);
    }

    private static volatile Set<String> blockedDomains = Collections.emptySet();
    private static volatile boolean initialized = false;

    /**
     * Injected into MusicWebActivity pages when AdBlock is ON:
     * 1) Cosmetic CSS hiding ad banners/overlays across YouTube, YT Music, Dailymotion, JioSaavn, etc.
     * 2) Lightweight YouTube / YT Music ad-skip + mute-and-fast-forward handler that restores state after the ad.
     */
    public static final String COSMETIC_AND_YT_JS =
            "(function(){try{"
                    + "window.__sxAdBlockEnabled=true;"
                    + "if(!document.getElementById('sx-adblock-css')){"
                    + "var css=["
                    + "'ytd-ad-slot-renderer','ytd-in-feed-ad-layout-renderer','ytd-banner-promo-renderer',"
                    + "'ytd-promoted-sparkles-web-renderer','ytd-promoted-sparkles-text-search-renderer',"
                    + "'ytd-display-ad-renderer','ytd-companion-slot-renderer','ytd-action-companion-ad-renderer',"
                    + "'ytd-player-legacy-desktop-watch-ads-renderer','ytd-statement-banner-renderer',"
                    + "'ytm-promoted-sparkles-web-renderer','ytm-promoted-video-renderer','ytm-companion-ad-renderer',"
                    + "'ytm-statement-banner-renderer','ytm-ad-slot-renderer',"
                    + "'ytmusic-mealbar-promo-renderer','ytmusic-statement-banner-renderer',"
                    + "'.ytp-ad-overlay-container','.ytp-ad-image-overlay','.ytp-ad-message-container',"
                    + "'.ytp-ad-module .ytp-ad-text-overlay','.companion-ad-container','.video-ads .ytp-ad-player-overlay-instream-info',"
                    + "'#player-ads','#masthead-ad','ins.adsbygoogle','[id^=\"div-gpt-ad\"]',"
                    + "'[class*=\"ad-banner\"]','.ad-container','.dfp-ad','.gpt-ad',"
                    + "'[data-testid=\"ad-container\"]','[data-ad-slot]'"
                    + "].join(',')+'{display:none!important;visibility:hidden!important;height:0!important;min-height:0!important;}';"
                    + "var s=document.createElement('style');s.id='sx-adblock-css';s.type='text/css';"
                    + "s.appendChild(document.createTextNode(css));"
                    + "(document.head||document.documentElement).appendChild(s);"
                    + "}"
                    + "var h=(location.hostname||'').toLowerCase();"
                    + "if((h==='youtube.com'||h.endsWith('.youtube.com'))&&!window.__sxYtAdTimer){"
                    + "var savedState=null;"
                    + "window.__sxYtAdTimer=setInterval(function(){"
                    + "if(window.__sxAdBlockEnabled===false)return;"
                    + "var skipBtns=document.querySelectorAll('.ytp-skip-ad-button,.ytp-ad-skip-button,.ytp-ad-skip-button-modern,button.ytp-skip-ad-button,.ytp-ad-overlay-close-button');"
                    + "for(var i=0;i<skipBtns.length;i++){try{skipBtns[i].click();}catch(e){}}"
                    + "var player=document.querySelector('.html5-video-player');"
                    + "var adActive=!!(player&&(player.classList.contains('ad-showing')||player.classList.contains('ad-interrupting')));"
                    + "var video=player?player.querySelector('video'):document.querySelector('video');"
                    + "if(adActive&&video){"
                    + "if(!savedState){savedState={muted:video.muted,rate:video.playbackRate||1};}"
                    + "try{video.muted=true;}catch(e){}"
                    + "try{video.playbackRate=16;}catch(e){try{video.playbackRate=4;}catch(e2){}}"
                    + "try{if(isFinite(video.duration)&&video.duration>0&&video.currentTime<video.duration-0.25){video.currentTime=Math.max(video.duration-0.1,0);}}catch(e){}"
                    + "}else if(savedState&&video){"
                    + "try{video.muted=savedState.muted;}catch(e){}"
                    + "try{video.playbackRate=savedState.rate;}catch(e){}"
                    + "savedState=null;"
                    + "}"
                    + "},400);"
                    + "}"
                    + "}catch(e){}})();";

    public static final String DISABLE_JS =
            "(function(){try{"
                    + "window.__sxAdBlockEnabled=false;"
                    + "var s=document.getElementById('sx-adblock-css');if(s&&s.parentNode){s.parentNode.removeChild(s);}"
                    + "if(window.__sxYtAdTimer){clearInterval(window.__sxYtAdTimer);window.__sxYtAdTimer=null;}"
                    + "}catch(e){}})();";

    private AdBlocker() {
    }

    public static void init(Context context) {
        if (initialized || context == null) {
            return;
        }
        synchronized (AdBlocker.class) {
            if (initialized) {
                return;
            }
            Set<String> set = new HashSet<>(256);
            InputStream is = null;
            BufferedReader reader = null;
            try {
                is = context.getApplicationContext().getAssets().open(ASSET_FILE);
                reader = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8));
                String line;
                while ((line = reader.readLine()) != null) {
                    String trimmed = line.trim().toLowerCase(Locale.US);
                    if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                        continue;
                    }
                    if (trimmed.startsWith("www.")) {
                        trimmed = trimmed.substring(4);
                    }
                    set.add(trimmed);
                }
            } catch (Throwable ignored) {
            } finally {
                try {
                    if (reader != null) {
                        reader.close();
                    }
                } catch (Throwable ignored) {
                }
                try {
                    if (is != null) {
                        is.close();
                    }
                } catch (Throwable ignored) {
                }
            }
            blockedDomains = Collections.unmodifiableSet(set);
            initialized = true;
        }
    }

    public static boolean isBlockedDomain(Uri uri) {
        if (uri == null) {
            return false;
        }
        String scheme = uri.getScheme();
        if (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)) {
            return false;
        }
        String host = uri.getHost();
        if (host == null || host.isEmpty()) {
            return false;
        }
        host = host.toLowerCase(Locale.US);
        if (host.endsWith(".")) {
            host = host.substring(0, host.length() - 1);
        }
        Set<String> domains = blockedDomains;
        if (domains.isEmpty()) {
            return false;
        }
        String cur = host;
        while (true) {
            if (domains.contains(cur)) {
                return true;
            }
            int dot = cur.indexOf('.');
            if (dot < 0 || dot + 1 >= cur.length()) {
                return false;
            }
            cur = cur.substring(dot + 1);
            if (cur.indexOf('.') < 0) {
                // Skip bare TLD lookups like "com" / "net".
                return false;
            }
        }
    }

    public static boolean shouldBlock(Uri uri) {
        if (uri == null) {
            return false;
        }
        if (isBlockedDomain(uri)) {
            return true;
        }
        String scheme = uri.getScheme();
        if (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)) {
            return false;
        }
        String host = uri.getHost();
        String path = uri.getEncodedPath();
        if (host == null || path == null) {
            return false;
        }
        String h = host.toLowerCase(Locale.US);
        String p = path.toLowerCase(Locale.US);
        // YouTube first-party ad beacons/endpoints (core /youtubei/v1/player is NOT blocked).
        if (h.equals("youtube.com") || h.endsWith(".youtube.com") || h.equals("youtube-nocookie.com") || h.endsWith(".youtube-nocookie.com")) {
            return p.startsWith("/pagead/")
                    || p.startsWith("/api/stats/ads")
                    || p.startsWith("/ptracking")
                    || p.startsWith("/get_midroll_info")
                    || p.startsWith("/youtubei/v1/player/ad_break");
        }
        // Dailymotion / generic first-party ad endpoint paths.
        if (h.equals("dailymotion.com") || h.endsWith(".dailymotion.com")) {
            return p.startsWith("/ads/") || p.contains("/pagead/");
        }
        return false;
    }

    public static WebResourceResponse emptyResponse(Uri uri) {
        String path = (uri != null && uri.getPath() != null) ? uri.getPath().toLowerCase(Locale.US) : "";
        if (path.endsWith(".js") || path.endsWith(".mjs")) {
            return new WebResourceResponse("application/javascript", "utf-8", 200, "OK",
                    NO_CACHE_HEADERS, new ByteArrayInputStream(EMPTY_BYTES));
        }
        if (path.endsWith(".css")) {
            return new WebResourceResponse("text/css", "utf-8", 200, "OK",
                    NO_CACHE_HEADERS, new ByteArrayInputStream(EMPTY_BYTES));
        }
        if (path.endsWith(".gif") || path.endsWith(".png") || path.endsWith(".jpg")
                || path.endsWith(".jpeg") || path.endsWith(".webp")) {
            return new WebResourceResponse("image/gif", "binary", 200, "OK",
                    NO_CACHE_HEADERS, new ByteArrayInputStream(TRANSPARENT_GIF));
        }
        return new WebResourceResponse("text/plain", "utf-8", 204, "No Content",
                NO_CACHE_HEADERS, new ByteArrayInputStream(EMPTY_BYTES));
    }

    public static int getLoadedDomainCount() {
        return blockedDomains.size();
    }
}
