package com.antigem.streamx;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.app.RecoverableSecurityException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.webkit.JavascriptInterface;
import android.webkit.WebBackForwardList;
import android.webkit.WebChromeClient;
import android.webkit.WebHistoryItem;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONArray;
import org.json.JSONObject;

public class MainActivity extends Activity {
    private static final String DEFAULT_SERVER_URL = "http://localhost:3490";
    private static final String HUB_ASSET_URL = "file:///android_asset/hub.html";
    private static final String KEY_SERVER_URL = "server_url";
    private static final String OFFLINE_ASSET_URL = "file:///android_asset/offline.html";
    private static final String PREFS_NAME = "streamx_prefs";
    private static final int REQ_AUDIO_PERM = 2004;
    private static final int REQ_NOTIF_PERM = 2005;
    private static final int REQ_PICK_AUDIO = 4004;
    private static final int REQ_DELETE_MEDIA = 4005;
    private static final int REQ_PICK_M3U = 4002;
    private static final int REQ_PICK_VIDEO = 4003;
    private static final int REQ_STORAGE_PERM = 4001;
    private static final int MAX_M3U_BYTES = 41943040; // 40 MB
    private static final String THUMB_HOST = "local.thumb";

    private final ExecutorService bgExecutor = Executors.newFixedThreadPool(4);
    private Button hubBackPill;
    private FrameLayout rootContainer;
    private WebView web;
    private View customFullscreenView = null;
    private WebChromeClient.CustomViewCallback customViewCallback = null;
    private volatile boolean showingHub = true;
    private volatile boolean showingOffline = false;
    private volatile boolean showingTelegram = false;
    private volatile String pendingDeleteUri = null;
    private volatile String pendingDeleteKind = "video";

    private final OnBackInvokedCallback backInvokedCallback = Build.VERSION.SDK_INT >= 33
            ? new OnBackInvokedCallback() {
                @Override
                public void onBackInvoked() {
                    if (!handleBackPressed()) {
                        finish();
                    }
                }
            }
            : null;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Lang.init(this);
        showCrashReportIfAny();
        applySystemBarColors();
        if (Build.VERSION.SDK_INT >= 33 && backInvokedCallback != null) {
            try {
                getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                        OnBackInvokedDispatcher.PRIORITY_OVERLAY, backInvokedCallback);
            } catch (Throwable ignored) {
            }
        }

        rootContainer = new FrameLayout(this);
        rootContainer.setBackgroundColor(-16184817);

        web = new WebView(this);
        WebSettings settings = web.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setAllowFileAccessFromFileURLs(false);
        settings.setAllowUniversalAccessFromFileURLs(false);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
        settings.setUseWideViewPort(true);
        settings.setLoadWithOverviewMode(false);
        settings.setSupportZoom(false);
        settings.setBuiltInZoomControls(false);
        settings.setTextZoom(100);
        web.setBackgroundColor(-16184817);
        web.addJavascriptInterface(new AndroidBridge(), "AndroidBridge");

        web.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                if (request != null && request.getUrl() != null
                        && THUMB_HOST.equalsIgnoreCase(request.getUrl().getHost())) {
                    try {
                        String seg = request.getUrl().getLastPathSegment();
                        if (seg != null) {
                            long id = Long.parseLong(seg.replace(".jpg", "").trim());
                            File thumb = LocalMediaScanner.getOrCreateThumbnail(MainActivity.this, id);
                            if (thumb != null && thumb.exists()) {
                                return new WebResourceResponse("image/jpeg", "binary", new FileInputStream(thumb));
                            }
                        }
                    } catch (Throwable ignored) {
                    }
                    return new WebResourceResponse("image/jpeg", "binary", 404, "Not Found", null, null);
                }
                return super.shouldInterceptRequest(view, request);
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                super.onReceivedError(view, request, error);
                if (request == null || !request.isForMainFrame() || !showingTelegram || showingOffline) {
                    return;
                }
                showingOffline = true;
                showingTelegram = false;
                showingHub = false;
                updateHubPill();
                view.loadUrl(OFFLINE_ASSET_URL);
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                if (request != null && request.getUrl() != null) {
                    String target = request.getUrl().toString();
                    boolean isAsset = target.startsWith("file:///android_asset/");
                    boolean isServer = SecurityStore.isSameOrigin(target, getSavedServerUrl());
                    if (!isAsset && !isServer) {
                        openInExternalBrowser(target);
                        return true;
                    }
                }
                return false;
            }

            @Override
            public void onPageStarted(WebView view, String url, Bitmap favicon) {
                super.onPageStarted(view, url, favicon);
                syncPageState(url, true);
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                syncPageState(url, false);
            }

            @Override
            public void doUpdateVisitedHistory(WebView view, String url, boolean isReload) {
                super.doUpdateVisitedHistory(view, url, isReload);
                syncPageState(url, !isReload);
            }
        });

        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onShowCustomView(View view, CustomViewCallback callback) {
                if (customFullscreenView != null) {
                    callback.onCustomViewHidden();
                    return;
                }
                customFullscreenView = view;
                customViewCallback = callback;
                web.setVisibility(View.GONE);
                if (hubBackPill != null) {
                    hubBackPill.setVisibility(View.GONE);
                }
                rootContainer.addView(view, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                setRequestedOrientation(6);
                hideSystemBars();
            }

            @Override
            public void onHideCustomView() {
                exitCustomFullscreen();
            }
        });

        rootContainer.addView(web, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        hubBackPill = new Button(this);
        hubBackPill.setText(Lang.tr(this, "⌂ Hub", "⌂ होम"));
        hubBackPill.setAllCaps(false);
        hubBackPill.setTextColor(-1);
        hubBackPill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        hubBackPill.setTypeface(Typeface.DEFAULT_BOLD);
        hubBackPill.setPadding(dp(12), dp(6), dp(12), dp(6));
        hubBackPill.setMinHeight(0);
        hubBackPill.setMinimumHeight(0);
        hubBackPill.setMinWidth(0);
        hubBackPill.setMinimumWidth(0);
        GradientDrawable pillBg = new GradientDrawable();
        pillBg.setColor(-428057345);
        pillBg.setCornerRadius(dp(18));
        pillBg.setStroke(dp(1), 1157627903);
        hubBackPill.setBackground(pillBg);
        hubBackPill.setVisibility(View.GONE);
        hubBackPill.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                loadHub();
            }
        });
        FrameLayout.LayoutParams pillLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pillLp.gravity = 8388693;
        pillLp.setMargins(0, 0, dp(16), dp(22));
        rootContainer.addView(hubBackPill, pillLp);

        setContentView(rootContainer);
        loadHub();
        handleExternalIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        handleExternalIntent(intent);
    }

    private void handleExternalIntent(Intent intent) {
        if (intent == null || !Intent.ACTION_VIEW.equals(intent.getAction()) || intent.getData() == null) {
            return;
        }
        Uri data = intent.getData();
        String urlStr = data.toString();
        if (!SecurityStore.isAllowedMediaScheme(urlStr)) {
            return;
        }
        String type = intent.getType();
        String name = queryDisplayName(data);
        boolean isAudio = type != null && type.startsWith("audio/");
        if (name == null || name.isEmpty()) {
            name = isAudio ? "Local Audio" : "Local Video";
        }
        if (type == null || type.isEmpty()) {
            type = isAudio ? "audio/*" : "video/*";
        }
        launchPlayer(
                urlStr,
                name,
                isAudio ? "Opened audio" : "Opened from device",
                type,
                isAudio ? "local_audio" : "local",
                "", "", "", false, 0L, "me", getSavedServerUrl(), "");
    }

    private int dp(int value) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, getResources().getDisplayMetrics()));
    }

    private boolean isAlive() {
        return !isFinishing() && !isDestroyed();
    }

    private boolean isTrustedHubContext() {
        return showingHub && !showingTelegram && !showingOffline;
    }

    private boolean isOfflineOrHubContext() {
        return (showingHub || showingOffline) && !showingTelegram;
    }

    private void submitBg(final Runnable task) {
        if (bgExecutor.isShutdown()) {
            return;
        }
        try {
            bgExecutor.execute(new Runnable() {
                @Override
                public void run() {
                    if (!isAlive()) {
                        return;
                    }
                    task.run();
                }
            });
        } catch (Throwable ignored) {
        }
    }

    private String getAppVersionName() {
        try {
            PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            if (pi != null && pi.versionName != null && !pi.versionName.isEmpty()) {
                return pi.versionName;
            }
        } catch (Throwable ignored) {
        }
        return "1.7";
    }

    private void updateHubPill() {
        if (hubBackPill != null) {
            hubBackPill.setVisibility(showingTelegram ? View.VISIBLE : View.GONE);
        }
    }

    private void exitCustomFullscreen() {
        if (customFullscreenView == null) {
            return;
        }
        rootContainer.removeView(customFullscreenView);
        customFullscreenView = null;
        if (customViewCallback != null) {
            try {
                customViewCallback.onCustomViewHidden();
            } catch (Throwable ignored) {
            }
            customViewCallback = null;
        }
        web.setVisibility(View.VISIBLE);
        updateHubPill();
        setRequestedOrientation(-1);
        showSystemBars();
    }

    private void showCrashReportIfAny() {
        try {
            android.content.SharedPreferences sp = getSharedPreferences("streamx_crash", MODE_PRIVATE);
            String last = sp.getString("last", "");
            if (last != null && !last.isEmpty()) {
                sp.edit().remove("last").apply();
                ScrollView sv = new ScrollView(this);
                TextView tv = new TextView(this);
                tv.setTextIsSelectable(true);
                tv.setTextColor(-1);
                tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f);
                tv.setText(last);
                sv.addView(tv);
                new AlertDialog.Builder(this)
                        .setTitle(Lang.tr(this, "StreamX crash report", "StreamX क्रैश रिपोर्ट"))
                        .setView(sv)
                        .setPositiveButton(Lang.tr(this, "OK", "ठीक है"), null)
                        .show();
            }
        } catch (Throwable ignored) {
        }
    }

    private void applySystemBarColors() {
        if (Build.VERSION.SDK_INT >= 35) {
            return;
        }
        getWindow().setStatusBarColor(-16184817);
        getWindow().setNavigationBarColor(-16184817);
    }

    private void hideSystemBars() {
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                WindowInsetsController c = getWindow().getInsetsController();
                if (c != null) {
                    getWindow().setDecorFitsSystemWindows(false);
                    c.hide(WindowInsets.Type.systemBars());
                    c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                    return;
                }
            } catch (Throwable ignored) {
            }
        }
        getWindow().getDecorView().setSystemUiVisibility(4102);
    }

    private void showSystemBars() {
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                WindowInsetsController c = getWindow().getInsetsController();
                if (c != null) {
                    getWindow().setDecorFitsSystemWindows(true);
                    c.show(WindowInsets.Type.systemBars());
                    return;
                }
            } catch (Throwable ignored) {
            }
        }
        getWindow().getDecorView().setSystemUiVisibility(0);
    }

    private String getSavedServerUrl() {
        return getSharedPreferences(PREFS_NAME, MODE_PRIVATE).getString(KEY_SERVER_URL, DEFAULT_SERVER_URL);
    }

    private String normalizeUrl(String raw) {
        String s = raw == null ? "" : raw.trim();
        while (s.endsWith("/")) {
            s = s.substring(0, s.length() - 1);
        }
        if (s.isEmpty()) {
            return DEFAULT_SERVER_URL;
        }
        if (s.startsWith("http://") || s.startsWith("https://")) {
            return SecurityStore.isHttpOrHttps(s) ? s : DEFAULT_SERVER_URL;
        }
        String candidate;
        if (s.startsWith("localhost")
                || s.startsWith("127.")
                || s.startsWith("192.168.")
                || s.startsWith("10.")) {
            candidate = "http://" + s;
        } else {
            candidate = "https://" + s;
        }
        return SecurityStore.isHttpOrHttps(candidate) ? candidate : DEFAULT_SERVER_URL;
    }

    private void syncPageState(String url, boolean allowOverrideOffline) {
        if (url == null || url.isEmpty()) {
            return;
        }
        if (url.startsWith(HUB_ASSET_URL)) {
            showingHub = true;
            showingOffline = false;
            showingTelegram = false;
        } else if (url.startsWith(OFFLINE_ASSET_URL)) {
            showingHub = false;
            showingOffline = true;
            showingTelegram = false;
        } else if (SecurityStore.isSameOrigin(url, getSavedServerUrl())) {
            if (!allowOverrideOffline && showingOffline) {
                return;
            }
            showingHub = false;
            showingOffline = false;
            showingTelegram = true;
        } else {
            if (!allowOverrideOffline && showingOffline) {
                return;
            }
            showingHub = false;
            showingOffline = false;
            showingTelegram = false;
        }
        updateHubPill();
    }

    private void loadHub() {
        if (web != null) {
            syncPageState(HUB_ASSET_URL, true);
            web.loadUrl(HUB_ASSET_URL);
        }
    }

    private void loadConfiguredServer() {
        if (web != null) {
            String url = getSavedServerUrl();
            if (!SecurityStore.isHttpOrHttps(url)) {
                url = DEFAULT_SERVER_URL;
            }
            syncPageState(url, true);
            web.loadUrl(url);
        }
    }

    private void emitToJs(final String event, final String jsonPayload) {
        if (!isAlive()) {
            return;
        }
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (web == null || !isAlive()) {
                    return;
                }
                String payload = (jsonPayload == null || jsonPayload.isEmpty()) ? "null" : jsonPayload;
                web.evaluateJavascript(
                        "window.__onNativeEvent && window.__onNativeEvent("
                                + JSONObject.quote(event) + ", " + payload + ");",
                        null);
            }
        });
    }

    private boolean hasAudioPermission() {
        if (Build.VERSION.SDK_INT >= 33) {
            return checkSelfPermission("android.permission.READ_MEDIA_AUDIO") == 0;
        }
        return checkSelfPermission("android.permission.READ_EXTERNAL_STORAGE") == 0;
    }

    private void requestAudioPermission() {
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(new String[]{"android.permission.READ_MEDIA_AUDIO"}, REQ_AUDIO_PERM);
        } else {
            requestPermissions(new String[]{"android.permission.READ_EXTERNAL_STORAGE"}, REQ_AUDIO_PERM);
        }
    }

    private boolean hasVideoPermission() {
        if (Build.VERSION.SDK_INT >= 34) {
            return checkSelfPermission("android.permission.READ_MEDIA_VIDEO") == 0
                    || checkSelfPermission("android.permission.READ_MEDIA_VISUAL_USER_SELECTED") == 0;
        }
        if (Build.VERSION.SDK_INT >= 33) {
            return checkSelfPermission("android.permission.READ_MEDIA_VIDEO") == 0;
        }
        return checkSelfPermission("android.permission.READ_EXTERNAL_STORAGE") == 0;
    }

    private void requestVideoPermission() {
        if (Build.VERSION.SDK_INT >= 34) {
            requestPermissions(
                    new String[]{
                            "android.permission.READ_MEDIA_VIDEO",
                            "android.permission.READ_MEDIA_VISUAL_USER_SELECTED"
                    },
                    REQ_STORAGE_PERM);
        } else if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(new String[]{"android.permission.READ_MEDIA_VIDEO"}, REQ_STORAGE_PERM);
        } else {
            requestPermissions(new String[]{"android.permission.READ_EXTERNAL_STORAGE"}, REQ_STORAGE_PERM);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        try {
            if (requestCode == REQ_STORAGE_PERM) {
                JSONObject obj = new JSONObject();
                obj.put("granted", hasVideoPermission());
                emitToJs("storagePermission", obj.toString());
            } else if (requestCode == REQ_AUDIO_PERM) {
                JSONObject obj = new JSONObject();
                obj.put("granted", hasAudioPermission());
                emitToJs("audioPermission", obj.toString());
            } else if (requestCode == REQ_NOTIF_PERM) {
                boolean granted = grantResults != null && grantResults.length > 0 && grantResults[0] == 0;
                JSONObject obj = new JSONObject();
                obj.put("granted", granted);
                emitToJs("notificationPermission", obj.toString());
            }
        } catch (Throwable ignored) {
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_DELETE_MEDIA) {
            final String delUri = pendingDeleteUri;
            final String delKind = pendingDeleteKind;
            pendingDeleteUri = null;
            if (resultCode == RESULT_OK && delUri != null && !delUri.isEmpty()) {
                PlaybackStore.removeContinueWatching(MainActivity.this, delUri);
                Toast.makeText(MainActivity.this, Lang.tr(MainActivity.this, "File deleted", "फ़ाइल हटा दी गई"), Toast.LENGTH_SHORT).show();
                notifyMediaDeleted(true, delUri, delKind, "");
            } else {
                notifyMediaDeleted(false, delUri != null ? delUri : "", delKind, "cancelled");
            }
            return;
        }
        if (resultCode != RESULT_OK || data == null || data.getData() == null) {
            return;
        }
        final Uri uri = data.getData();
        if (requestCode == REQ_PICK_M3U) {
            final String displayName = queryDisplayName(uri);
            submitBg(new Runnable() {
                @Override
                public void run() {
                    JSONObject eventObj = new JSONObject();
                    try {
                        String content;
                        try (InputStream in = getContentResolver().openInputStream(uri)) {
                            if (in == null) {
                                throw new Exception("Cannot read playlist file");
                            }
                            ByteArrayOutputStream bos = new ByteArrayOutputStream();
                            byte[] buf = new byte[16384];
                            int total = 0;
                            int n;
                            while ((n = in.read(buf)) != -1) {
                                total += n;
                                if (total > MAX_M3U_BYTES) {
                                    throw new Exception("Playlist exceeds 40 MB limit");
                                }
                                bos.write(buf, 0, n);
                            }
                            content = new String(bos.toByteArray(), StandardCharsets.UTF_8);
                        }
                        String name = (displayName != null && !displayName.isEmpty())
                                ? displayName.replaceAll("\\.(m3u8?|txt)$", "")
                                : "Local Playlist";
                        JSONObject source = IptvHelper.addM3uFile(MainActivity.this, name, content);
                        eventObj.put("ok", true);
                        eventObj.put("source", source);
                    } catch (Throwable t) {
                        try {
                            eventObj.put("ok", false);
                            eventObj.put("error", String.valueOf(t.getMessage()));
                        } catch (Throwable ignored) {
                        }
                    }
                    emitToJs("iptvSourceAdded", eventObj.toString());
                }
            });
        } else if (requestCode == REQ_PICK_VIDEO) {
            String name = queryDisplayName(uri);
            if (name == null || name.isEmpty()) {
                name = "Local Video";
            }
            launchPlayer(uri.toString(), name, "Local File", "video/*", "local",
                    "", "", "", false, 0L, "me", getSavedServerUrl(), "");
        } else if (requestCode == REQ_PICK_AUDIO) {
            String name = queryDisplayName(uri);
            if (name == null || name.isEmpty()) {
                name = "Local Audio";
            }
            launchPlayer(uri.toString(), name, "Local Audio", "audio/*", "local_audio",
                    "", "", "", false, 0L, "me", getSavedServerUrl(), "");
        }
    }

    private String queryDisplayName(Uri uri) {
        Cursor cursor = null;
        try {
            cursor = getContentResolver().query(uri, new String[]{"_display_name"}, null, null, null);
            if (cursor != null && cursor.moveToFirst()) {
                String name = cursor.getString(0);
                if (name != null && !name.isEmpty()) {
                    return name;
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (cursor != null) {
                try {
                    cursor.close();
                } catch (Throwable ignored) {
                }
            }
        }
        String last = uri.getLastPathSegment();
        return last != null ? last : "";
    }

    private void notifyMediaDeleted(boolean ok, String uriStr, String kind, String error) {
        try {
            JSONObject obj = new JSONObject();
            obj.put("ok", ok);
            obj.put("uri", uriStr != null ? uriStr : "");
            obj.put("kind", kind != null ? kind : "video");
            if (error != null && !error.isEmpty()) {
                obj.put("error", error);
            }
            emitToJs("mediaDeleted", obj.toString());
        } catch (Throwable ignored) {
        }
    }

    private void launchPlayer(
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
        launchPlayerInternal(
                url, title, subtitle, mimeType, sourceType,
                userAgent, referer, thumbnail, isLive, resumeMs,
                chatId, serverBaseUrl, authToken, false);
    }

    private void launchPlayerInternal(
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
            String authToken,
            boolean useExistingQueue) {
        if (!SecurityStore.isAllowedMediaScheme(url)) {
            Toast.makeText(this, Lang.tr(this, "Unsupported stream URL scheme", "असमर्थित स्ट्रीम URL स्कीम"), Toast.LENGTH_SHORT).show();
            return;
        }
        String baseUrl = (serverBaseUrl == null || serverBaseUrl.isEmpty()) ? getSavedServerUrl() : serverBaseUrl;
        String safeChat = chatId != null ? chatId : "me";
        String safeToken = authToken != null ? authToken : "";
        if (!useExistingQueue) {
            PlaybackQueue.setSingle(new PlaybackQueue.QueueItem(
                    url, title, subtitle, mimeType, sourceType,
                    userAgent, referer, thumbnail, isLive, resumeMs,
                    safeChat, baseUrl, safeToken));
        }
        Intent intent = new Intent(this, PlayerActivity.class);
        intent.putExtra("url", url);
        intent.putExtra("title", title != null ? title : "StreamX Video");
        intent.putExtra("subtitle", subtitle != null ? subtitle : "");
        intent.putExtra("mimeType", mimeType != null ? mimeType : "video/*");
        intent.putExtra("sourceType", sourceType != null ? sourceType : "stream");
        intent.putExtra("userAgent", userAgent != null ? userAgent : "");
        intent.putExtra("referer", referer != null ? referer : "");
        intent.putExtra("thumbnail", thumbnail != null ? thumbnail : "");
        intent.putExtra("isLive", isLive);
        intent.putExtra("resumeMs", resumeMs);
        intent.putExtra("chatId", safeChat);
        intent.putExtra("serverBaseUrl", baseUrl);
        intent.putExtra("authToken", safeToken);
        intent.putExtra("useQueue", true);
        startActivity(intent);
    }

    private void openInExternalBrowser(String url) {
        if (!SecurityStore.isHttpOrHttps(url)) {
            Toast.makeText(this, Lang.tr(this, "Blocked unsupported URL", "असमर्थित URL ब्लॉक किया गया"), Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url.trim())));
        } catch (Exception ignored) {
            Toast.makeText(this, Lang.tr(this, "Cannot open URL: ", "URL नहीं खुल सका: ") + url, Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (showingHub && web != null) {
            web.evaluateJavascript("window.__onHubResume && window.__onHubResume();", null);
        }
    }

    @Override
    @Deprecated
    public void onBackPressed() {
        if (!handleBackPressed()) {
            super.onBackPressed();
        }
    }

    private boolean handleBackPressed() {
        if (customFullscreenView != null) {
            exitCustomFullscreen();
            return true;
        }
        if (showingTelegram) {
            if (web != null && web.canGoBack()) {
                String prevUrl = null;
                try {
                    WebBackForwardList list = web.copyBackForwardList();
                    int idx = list != null ? list.getCurrentIndex() : -1;
                    WebHistoryItem prevItem = idx > 0 ? list.getItemAtIndex(idx - 1) : null;
                    if (prevItem != null) {
                        prevUrl = prevItem.getUrl();
                    }
                } catch (Throwable ignored) {
                }
                web.goBack();
                if (prevUrl != null) {
                    syncPageState(prevUrl, true);
                }
            } else {
                loadHub();
            }
            return true;
        }
        if (showingOffline) {
            loadHub();
            return true;
        }
        if (web != null && showingHub) {
            web.evaluateJavascript("window.__onBackPressed && window.__onBackPressed();", null);
            return true;
        }
        return false;
    }

    @Override
    protected void onDestroy() {
        bgExecutor.shutdownNow();
        if (Build.VERSION.SDK_INT >= 33 && backInvokedCallback != null) {
            try {
                getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(backInvokedCallback);
            } catch (Throwable ignored) {
            }
        }
        if (web != null) {
            try {
                web.stopLoading();
                ViewParent parent = web.getParent();
                if (parent instanceof ViewGroup) {
                    ((ViewGroup) parent).removeView(web);
                }
                web.destroy();
            } catch (Throwable ignored) {
            }
            web = null;
        }
        super.onDestroy();
    }

    public class AndroidBridge {
        @JavascriptInterface
        public boolean isAndroidApp() {
            return true;
        }

        @JavascriptInterface
        public String getAppVersion() {
            return getAppVersionName();
        }

        @JavascriptInterface
        public String getServerUrl() {
            return getSavedServerUrl();
        }

        @JavascriptInterface
        public void setServerUrl(String rawUrl) {
            if (!isOfflineOrHubContext()) {
                return;
            }
            final String normalized = normalizeUrl(rawUrl);
            getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit().putString(KEY_SERVER_URL, normalized).apply();
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    Toast.makeText(MainActivity.this, Lang.tr(MainActivity.this, "Saved server: ", "सर्वर सहेजा गया: ") + normalized, Toast.LENGTH_SHORT).show();
                    if (showingTelegram || showingOffline) {
                        loadConfiguredServer();
                    }
                }
            });
        }

        @JavascriptInterface
        public void retryConnection() {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    loadConfiguredServer();
                }
            });
        }

        @JavascriptInterface
        public void openHub() {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    loadHub();
                }
            });
        }

        @JavascriptInterface
        public void openTelegramServer() {
            if (!isTrustedHubContext()) {
                return;
            }
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    loadConfiguredServer();
                }
            });
        }

        @JavascriptInterface
        public void checkServerStatus() {
            if (!isTrustedHubContext()) {
                return;
            }
            submitBg(new Runnable() {
                @Override
                public void run() {
                    JSONObject obj = new JSONObject();
                    String baseUrl = getSavedServerUrl();
                    try {
                        obj.put("url", baseUrl);
                        int code = probeUrl(baseUrl + "/api/health");
                        if (code < 0) {
                            code = probeUrl(baseUrl);
                        }
                        obj.put("online", code >= 200 && code < 500);
                        if (code >= 0) {
                            obj.put("code", code);
                        }
                    } catch (Throwable ignored) {
                        try {
                            obj.put("online", false);
                        } catch (Throwable ignored2) {
                        }
                    }
                    emitToJs("serverStatus", obj.toString());
                }
            });
        }

        private int probeUrl(String urlStr) {
            if (!SecurityStore.isHttpOrHttps(urlStr)) {
                return -1;
            }
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL(urlStr).openConnection();
                conn.setConnectTimeout(2500);
                conn.setReadTimeout(2500);
                conn.setRequestMethod("GET");
                return conn.getResponseCode();
            } catch (Throwable ignored) {
                return -1;
            } finally {
                if (conn != null) {
                    try {
                        conn.disconnect();
                    } catch (Throwable ignored) {
                    }
                }
            }
        }

        @JavascriptInterface
        public void exitApp() {
            if (!isTrustedHubContext()) {
                return;
            }
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    finish();
                }
            });
        }

        @JavascriptInterface
        public void playNative(String url, String title, String subtitle, String mimeType) {
            playNativeWithContext(url, title, subtitle, mimeType, "me", getSavedServerUrl(), "");
        }

        @JavascriptInterface
        public void playNativeWithContext(
                final String url,
                final String title,
                final String subtitle,
                final String mimeType,
                final String chatId,
                final String serverBaseUrl,
                final String authToken) {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    launchPlayer(url, title, subtitle, mimeType, "telegram",
                            "", "", "", false, 0L, chatId, serverBaseUrl, authToken);
                }
            });
        }

        @JavascriptInterface
        public void playNativeQueue(
                final String queueJson,
                final int index,
                final String chatId,
                final String serverBaseUrl,
                final String authToken) {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    try {
                        String base = (serverBaseUrl == null || serverBaseUrl.isEmpty())
                                ? getSavedServerUrl()
                                : serverBaseUrl;
                        String chat = (chatId == null || chatId.isEmpty()) ? "me" : chatId;
                        String tok = authToken == null ? "" : authToken;
                        PlaybackQueue.setQueueFromJson(queueJson, index, chat, base, tok);
                        PlaybackQueue.QueueItem cur = PlaybackQueue.getCurrent();
                        if (cur == null) {
                            return;
                        }
                        launchPlayerInternal(
                                cur.url, cur.title, cur.subtitle, cur.mimeType, cur.sourceType,
                                cur.userAgent, cur.referer, cur.thumbnail, cur.isLive, cur.resumeMs,
                                cur.chatId, cur.serverBaseUrl, cur.authToken, true);
                    } catch (Throwable t) {
                        Toast.makeText(MainActivity.this, Lang.tr(MainActivity.this, "Cannot play queue: ", "प्लेलिस्ट नहीं चल सकी: ") + t.getMessage(), Toast.LENGTH_SHORT).show();
                    }
                }
            });
        }

        @JavascriptInterface
        public void playMediaQueue(final String fallbackJson, final String queueJson, final int index) {
            if (!isTrustedHubContext()) {
                return;
            }
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    try {
                        PlaybackQueue.setQueueFromJson(queueJson, index, "me", getSavedServerUrl(), "");
                        PlaybackQueue.QueueItem cur = PlaybackQueue.getCurrent();
                        if (cur == null) {
                            playMedia(fallbackJson);
                            return;
                        }
                        if ("stream".equals(cur.sourceType)) {
                            PlaybackStore.saveStreamItem(
                                    MainActivity.this, cur.url, cur.title, cur.userAgent, cur.referer, false, true);
                        }
                        launchPlayerInternal(
                                cur.url, cur.title, cur.subtitle, cur.mimeType, cur.sourceType,
                                cur.userAgent, cur.referer, cur.thumbnail, cur.isLive, cur.resumeMs,
                                cur.chatId, cur.serverBaseUrl, cur.authToken, true);
                    } catch (Throwable t) {
                        Toast.makeText(MainActivity.this, Lang.tr(MainActivity.this, "Cannot play media: ", "मीडिया नहीं चल सका: ") + t.getMessage(), Toast.LENGTH_SHORT).show();
                    }
                }
            });
        }

        @JavascriptInterface
        public void playMedia(final String mediaJson) {
            if (!isTrustedHubContext()) {
                return;
            }
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    try {
                        JSONObject obj = new JSONObject(mediaJson);
                        String url = obj.optString("url", "");
                        if (url.isEmpty()) {
                            return;
                        }
                        String title = obj.optString("title", "Video");
                        String subtitle = obj.optString("subtitle", "");
                        String mime = obj.optString("mimeType", "video/*");
                        String sourceType = obj.optString("sourceType", "stream");
                        String ua = obj.optString("userAgent", "");
                        String ref = obj.optString("referer", "");
                        String thumb = obj.optString("thumbnail", "");
                        boolean isLive = obj.optBoolean("isLive", false);
                        long resumeMs = obj.optLong("resumeMs", 0L);
                        if ("stream".equals(sourceType)) {
                            PlaybackStore.saveStreamItem(MainActivity.this, url, title, ua, ref, false, true);
                        }
                        launchPlayer(url, title, subtitle, mime, sourceType, ua, ref, thumb, isLive, resumeMs,
                                "me", getSavedServerUrl(), "");
                    } catch (Throwable t) {
                        Toast.makeText(MainActivity.this, Lang.tr(MainActivity.this, "Cannot play media: ", "मीडिया नहीं चल सका: ") + t.getMessage(), Toast.LENGTH_SHORT).show();
                    }
                }
            });
        }

        @JavascriptInterface
        public void playExternal(final String url, final String title, final String mimeType) {
            if (!isTrustedHubContext()) {
                return;
            }
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    if (!SecurityStore.isAllowedMediaScheme(url)) {
                        Toast.makeText(MainActivity.this, Lang.tr(MainActivity.this, "Unsupported stream URL", "असमर्थित स्ट्रीम URL"), Toast.LENGTH_SHORT).show();
                        return;
                    }
                    try {
                        String safeMime = (mimeType != null && (mimeType.startsWith("video/") || mimeType.startsWith("audio/")))
                                ? mimeType
                                : "video/*";
                        Intent intent = new Intent(Intent.ACTION_VIEW);
                        intent.setDataAndType(Uri.parse(url), safeMime);
                        if (title != null) {
                            intent.putExtra("title", title);
                        }
                        startActivity(Intent.createChooser(intent, Lang.tr(MainActivity.this, "Stream with External Player (VLC / MX)", "बाहरी प्लेयर में चलाएँ (VLC / MX)")));
                    } catch (Exception ignored) {
                        Toast.makeText(MainActivity.this,
                                Lang.tr(MainActivity.this, "No external video player found (install VLC or MX Player)", "कोई बाहरी वीडियो प्लेयर नहीं मिला (VLC या MX Player इंस्टॉल करें)"),
                                Toast.LENGTH_LONG).show();
                    }
                }
            });
        }

        @JavascriptInterface
        public void openExternalUrl(final String url) {
            if (!isTrustedHubContext()) {
                return;
            }
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    openInExternalBrowser(url);
                }
            });
        }

        @JavascriptInterface
        public void copyText(String text) {
            if (!isTrustedHubContext()) {
                return;
            }
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("StreamX", text != null ? text : ""));
            }
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    Toast.makeText(MainActivity.this, Lang.tr(MainActivity.this, "Copied!", "कॉपी हो गया!"), Toast.LENGTH_SHORT).show();
                }
            });
        }

        @JavascriptInterface
        public String getLanguage() {
            if (!isOfflineOrHubContext()) {
                return "en";
            }
            return Lang.get(MainActivity.this);
        }

        @JavascriptInterface
        public void setLanguage(final String code) {
            if (!isTrustedHubContext()) {
                return;
            }
            Lang.set(MainActivity.this, code);
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    if (hubBackPill != null) {
                        hubBackPill.setText(Lang.tr(MainActivity.this, "⌂ Hub", "⌂ होम"));
                    }
                }
            });
        }

        @JavascriptInterface
        public String getHubSnapshot() {
            if (!isTrustedHubContext()) {
                return "{}";
            }
            try {
                JSONObject out = new JSONObject();
                out.put("continueWatching", PlaybackStore.getContinueWatching(MainActivity.this));
                out.put("streams", PlaybackStore.getStreamItems(MainActivity.this));
                out.put("iptvSources", PlaybackStore.getIptvSourcesSanitized(MainActivity.this));
                out.put("iptvFavorites", PlaybackStore.getIptvFavorites(MainActivity.this));
                out.put("serverUrl", getSavedServerUrl());
                out.put("hasStoragePerm", hasVideoPermission());
                out.put("version", getAppVersionName());
                out.put("appLang", Lang.get(MainActivity.this));
                return out.toString();
            } catch (Throwable ignored) {
                return "{}";
            }
        }

        @JavascriptInterface
        public void removeContinueWatching(String url) {
            if (!isTrustedHubContext()) {
                return;
            }
            PlaybackStore.removeContinueWatching(MainActivity.this, url);
        }

        @JavascriptInterface
        public String saveStreamLink(String json) {
            if (!isTrustedHubContext()) {
                return "null";
            }
            try {
                JSONObject obj = new JSONObject(json);
                JSONObject saved = PlaybackStore.saveStreamItem(
                        MainActivity.this,
                        obj.optString("url", ""),
                        obj.optString("title", ""),
                        obj.optString("userAgent", ""),
                        obj.optString("referer", ""),
                        obj.optBoolean("favorite", false),
                        obj.optBoolean("markPlayed", false));
                return saved != null ? saved.toString() : "null";
            } catch (Throwable ignored) {
                return "null";
            }
        }

        @JavascriptInterface
        public boolean toggleStreamFavorite(String url) {
            return isTrustedHubContext() && PlaybackStore.toggleStreamFavorite(MainActivity.this, url);
        }

        @JavascriptInterface
        public void deleteStreamLink(String url) {
            if (!isTrustedHubContext()) {
                return;
            }
            PlaybackStore.deleteStreamItem(MainActivity.this, url);
        }

        @JavascriptInterface
        public boolean hasStoragePermission() {
            return isTrustedHubContext() && hasVideoPermission();
        }

        @JavascriptInterface
        public void requestStoragePermission() {
            if (!isTrustedHubContext()) {
                return;
            }
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    requestVideoPermission();
                }
            });
        }

        @JavascriptInterface
        public boolean hasAudioPermission() {
            return isTrustedHubContext() && MainActivity.this.hasAudioPermission();
        }

        @JavascriptInterface
        public void requestAudioPermission() {
            if (!isTrustedHubContext()) {
                return;
            }
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    MainActivity.this.requestAudioPermission();
                }
            });
        }

        @JavascriptInterface
        public void requestNotificationPermission() {
            if (!isTrustedHubContext() || Build.VERSION.SDK_INT < 33) {
                return;
            }
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    if (checkSelfPermission("android.permission.POST_NOTIFICATIONS") != 0) {
                        requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, REQ_NOTIF_PERM);
                    }
                }
            });
        }

        @JavascriptInterface
        public void scanLocalAudio() {
            if (!isTrustedHubContext()) {
                return;
            }
            submitBg(new Runnable() {
                @Override
                public void run() {
                    if (!MainActivity.this.hasAudioPermission()) {
                        try {
                            JSONObject out = new JSONObject();
                            out.put("permissionRequired", true);
                            out.put("tracks", new JSONArray());
                            out.put("folders", new JSONArray());
                            emitToJs("localAudio", out.toString());
                        } catch (Throwable ignored) {
                        }
                        return;
                    }
                    emitToJs("localAudio", LocalMediaScanner.scanAudio(MainActivity.this).toString());
                }
            });
        }

        @JavascriptInterface
        public void openMusicWeb(final String url, final String title) {
            if (!isTrustedHubContext()) {
                return;
            }
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    String target = (url == null || url.trim().isEmpty()) ? "https://music.youtube.com" : url.trim();
                    if (!SecurityStore.isHttpOrHttps(target)) {
                        Toast.makeText(MainActivity.this, Lang.tr(MainActivity.this, "Blocked unsupported URL", "असमर्थित URL ब्लॉक किया गया"), Toast.LENGTH_SHORT).show();
                        return;
                    }
                    try {
                        Intent intent = new Intent(MainActivity.this, MusicWebActivity.class);
                        intent.putExtra("url", target);
                        intent.putExtra("title", title == null ? "StreamX Web" : title);
                        intent.putExtra(
                                "desktop",
                                target.contains("spotify.com")
                                        || target.contains("audible.in")
                                        || target.contains("netflix.com")
                                        || target.contains("primevideo.com"));
                        startActivity(intent);
                    } catch (Throwable ignored) {
                        Toast.makeText(MainActivity.this, Lang.tr(MainActivity.this, "Cannot open in-app player", "इन-ऐप प्लेयर नहीं खुल सका"), Toast.LENGTH_SHORT).show();
                    }
                }
            });
        }

        @JavascriptInterface
        public void launchOttApp(final String pkg, final String fallbackUrl, final String appName) {
            if (!isTrustedHubContext()) {
                return;
            }
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    try {
                        Intent launch = getPackageManager().getLaunchIntentForPackage(pkg);
                        if (launch != null) {
                            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                            startActivity(launch);
                            return;
                        }
                    } catch (Throwable ignored) {
                    }
                    String label = appName == null ? "App" : appName;
                    Toast.makeText(MainActivity.this,
                            Lang.tr(MainActivity.this,
                                    label + " is not installed — opening in-app web",
                                    label + " इंस्टॉल नहीं है — इन-ऐप वेब खुल रहा है"),
                            Toast.LENGTH_SHORT).show();
                    openMusicWeb(fallbackUrl, label);
                }
            });
        }

        @JavascriptInterface
        public void scanLocalVideos() {
            if (!isTrustedHubContext()) {
                return;
            }
            submitBg(new Runnable() {
                @Override
                public void run() {
                    if (!hasVideoPermission()) {
                        try {
                            JSONObject out = new JSONObject();
                            out.put("permissionRequired", true);
                            out.put("videos", new JSONArray());
                            out.put("folders", new JSONArray());
                            emitToJs("localVideos", out.toString());
                        } catch (Throwable ignored) {
                        }
                        return;
                    }
                    emitToJs("localVideos", LocalMediaScanner.scanVideos(MainActivity.this).toString());
                }
            });
        }

        @JavascriptInterface
        public void pickLocalVideoFile() {
            if (!isTrustedHubContext()) {
                return;
            }
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    try {
                        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                        intent.addCategory(Intent.CATEGORY_OPENABLE);
                        intent.setType("video/*");
                        startActivityForResult(intent, REQ_PICK_VIDEO);
                    } catch (Throwable ignored) {
                        Toast.makeText(MainActivity.this, Lang.tr(MainActivity.this, "Cannot open file picker", "फ़ाइल पिकर नहीं खुल सका"), Toast.LENGTH_SHORT).show();
                    }
                }
            });
        }

        @JavascriptInterface
        public void pickLocalAudioFile() {
            if (!isTrustedHubContext()) {
                return;
            }
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    try {
                        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                        intent.addCategory(Intent.CATEGORY_OPENABLE);
                        intent.setType("audio/*");
                        startActivityForResult(intent, REQ_PICK_AUDIO);
                    } catch (Throwable ignored) {
                        Toast.makeText(MainActivity.this, Lang.tr(MainActivity.this, "Cannot open audio picker", "ऑडियो पिकर नहीं खुल सका"), Toast.LENGTH_SHORT).show();
                    }
                }
            });
        }

        @JavascriptInterface
        public String getIptvSources() {
            if (!isTrustedHubContext()) {
                return "[]";
            }
            return PlaybackStore.getIptvSourcesSanitized(MainActivity.this).toString();
        }

        @JavascriptInterface
        public String getIptvFavorites() {
            if (!isTrustedHubContext()) {
                return "[]";
            }
            return PlaybackStore.getIptvFavorites(MainActivity.this).toString();
        }

        @JavascriptInterface
        public boolean toggleIptvFavorite(String json) {
            if (!isTrustedHubContext()) {
                return false;
            }
            try {
                return PlaybackStore.toggleIptvFavorite(MainActivity.this, new JSONObject(json));
            } catch (Throwable ignored) {
                return false;
            }
        }

        @JavascriptInterface
        public void pickM3uFile() {
            if (!isTrustedHubContext()) {
                return;
            }
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    try {
                        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                        intent.addCategory(Intent.CATEGORY_OPENABLE);
                        intent.setType("*/*");
                        startActivityForResult(intent, REQ_PICK_M3U);
                    } catch (Throwable ignored) {
                        Toast.makeText(MainActivity.this, Lang.tr(MainActivity.this, "Cannot open file picker", "फ़ाइल पिकर नहीं खुल सका"), Toast.LENGTH_SHORT).show();
                    }
                }
            });
        }

        @JavascriptInterface
        public void addM3uUrl(final String name, final String url, final String userAgent) {
            if (!isTrustedHubContext()) {
                return;
            }
            submitBg(new Runnable() {
                @Override
                public void run() {
                    JSONObject out = new JSONObject();
                    try {
                        JSONObject source = IptvHelper.addOrRefreshM3uUrl(MainActivity.this, null, name, url, userAgent);
                        out.put("ok", true);
                        out.put("source", source);
                    } catch (Throwable t) {
                        try {
                            out.put("ok", false);
                            out.put("error", String.valueOf(t.getMessage()));
                        } catch (Throwable ignored) {
                        }
                    }
                    emitToJs("iptvSourceAdded", out.toString());
                }
            });
        }

        @JavascriptInterface
        public void refreshIptvSource(final String sourceId) {
            if (!isTrustedHubContext()) {
                return;
            }
            submitBg(new Runnable() {
                @Override
                public void run() {
                    JSONObject out = new JSONObject();
                    try {
                        JSONObject src = PlaybackStore.getIptvSourceById(MainActivity.this, sourceId);
                        if (src == null) {
                            throw new Exception("Source not found");
                        }
                        String type = src.optString("type", "");
                        if ("m3u_url".equals(type)) {
                            src = IptvHelper.addOrRefreshM3uUrl(
                                    MainActivity.this, sourceId, src.optString("name"),
                                    src.optString("url"), src.optString("userAgent"));
                        } else if ("m3u_file".equals(type)) {
                            src = IptvHelper.refreshLocalM3u(MainActivity.this, sourceId);
                        }
                        out.put("ok", true);
                        out.put("source", src);
                    } catch (Throwable t) {
                        try {
                            out.put("ok", false);
                            out.put("error", String.valueOf(t.getMessage()));
                        } catch (Throwable ignored) {
                        }
                    }
                    emitToJs("iptvSourceRefreshed", out.toString());
                }
            });
        }

        @JavascriptInterface
        public void deleteIptvSource(String sourceId) {
            if (!isTrustedHubContext()) {
                return;
            }
            PlaybackStore.deleteIptvSource(MainActivity.this, sourceId);
            IptvHelper.deleteSourceFiles(MainActivity.this, sourceId);
        }

        @JavascriptInterface
        public void loadIptvGroups(final String sourceId) {
            if (!isTrustedHubContext()) {
                return;
            }
            submitBg(new Runnable() {
                @Override
                public void run() {
                    JSONObject out = IptvHelper.getM3uGroups(MainActivity.this, sourceId);
                    try {
                        out.put("sourceId", sourceId);
                    } catch (Throwable ignored) {
                    }
                    emitToJs("iptvGroups", out.toString());
                }
            });
        }

        @JavascriptInterface
        public void queryIptvChannels(
                final String sourceId, final String group, final String query, final int offset, final int limit) {
            if (!isTrustedHubContext()) {
                return;
            }
            submitBg(new Runnable() {
                @Override
                public void run() {
                    JSONObject out = IptvHelper.queryM3uChannels(MainActivity.this, sourceId, group, query, offset, limit);
                    try {
                        out.put("sourceId", sourceId);
                    } catch (Throwable ignored) {
                    }
                    emitToJs("iptvChannels", out.toString());
                }
            });
        }

        @JavascriptInterface
        public void addXtreamSource(
                final String name, final String server, final String user, final String pass) {
            if (!isTrustedHubContext()) {
                return;
            }
            submitBg(new Runnable() {
                @Override
                public void run() {
                    JSONObject out = new JSONObject();
                    try {
                        JSONObject source = IptvHelper.addXtreamSource(MainActivity.this, name, server, user, pass);
                        out.put("ok", true);
                        out.put("source", source);
                    } catch (Throwable t) {
                        try {
                            out.put("ok", false);
                            out.put("error", String.valueOf(t.getMessage()));
                        } catch (Throwable ignored) {
                        }
                    }
                    emitToJs("iptvSourceAdded", out.toString());
                }
            });
        }

        @JavascriptInterface
        public void loadXtreamCategories(final String sourceId, final String mode) {
            if (!isTrustedHubContext()) {
                return;
            }
            submitBg(new Runnable() {
                @Override
                public void run() {
                    JSONObject out = new JSONObject();
                    try {
                        JSONArray cats = IptvHelper.getXtreamCategories(MainActivity.this, sourceId, mode);
                        out.put("ok", true);
                        out.put("sourceId", sourceId);
                        out.put("mode", mode);
                        out.put("categories", cats);
                    } catch (Throwable t) {
                        try {
                            out.put("ok", false);
                            out.put("error", String.valueOf(t.getMessage()));
                        } catch (Throwable ignored) {
                        }
                    }
                    emitToJs("xtreamCategories", out.toString());
                }
            });
        }

        @JavascriptInterface
        public void loadXtreamStreams(final String sourceId, final String mode, final String categoryId) {
            if (!isTrustedHubContext()) {
                return;
            }
            submitBg(new Runnable() {
                @Override
                public void run() {
                    JSONObject out = new JSONObject();
                    try {
                        JSONArray items = IptvHelper.getXtreamStreams(MainActivity.this, sourceId, mode, categoryId);
                        out.put("ok", true);
                        out.put("sourceId", sourceId);
                        out.put("mode", mode);
                        out.put("categoryId", categoryId);
                        out.put("items", items);
                    } catch (Throwable t) {
                        try {
                            out.put("ok", false);
                            out.put("error", String.valueOf(t.getMessage()));
                        } catch (Throwable ignored) {
                        }
                    }
                    emitToJs("xtreamStreams", out.toString());
                }
            });
        }

        @JavascriptInterface
        public void loadXtreamSeriesInfo(final String sourceId, final String seriesId) {
            if (!isTrustedHubContext()) {
                return;
            }
            submitBg(new Runnable() {
                @Override
                public void run() {
                    JSONObject out = new JSONObject();
                    try {
                        JSONObject data = IptvHelper.getXtreamSeriesInfo(MainActivity.this, sourceId, seriesId);
                        out.put("ok", true);
                        out.put("sourceId", sourceId);
                        out.put("seriesId", seriesId);
                        out.put("data", data);
                    } catch (Throwable t) {
                        try {
                            out.put("ok", false);
                            out.put("error", String.valueOf(t.getMessage()));
                        } catch (Throwable ignored) {
                        }
                    }
                    emitToJs("xtreamSeriesInfo", out.toString());
                }
            });
        }

        @JavascriptInterface
        public String getFreeTvCategories() {
            if (!isTrustedHubContext()) {
                return "[]";
            }
            return NativeSourcesHelper.getFreeTvCategories().toString();
        }

        @JavascriptInterface
        public void queryFreeTv(
                final String key, final String query, final int offset, final int limit, final boolean forceRefresh) {
            if (!isTrustedHubContext()) {
                return;
            }
            submitBg(new Runnable() {
                @Override
                public void run() {
                    emitToJs("freeTvData",
                            NativeSourcesHelper.queryFreeTv(MainActivity.this, key, query, offset, limit, forceRefresh).toString());
                }
            });
        }

        @JavascriptInterface
        public void searchArchiveMovies(final String category, final String query, final int page) {
            if (!isTrustedHubContext()) {
                return;
            }
            submitBg(new Runnable() {
                @Override
                public void run() {
                    emitToJs("archiveMovies", NativeSourcesHelper.searchArchiveMovies(category, query, page).toString());
                }
            });
        }

        @JavascriptInterface
        public void resolveArchiveMovie(final String id) {
            if (!isTrustedHubContext()) {
                return;
            }
            submitBg(new Runnable() {
                @Override
                public void run() {
                    emitToJs("archiveResolved", NativeSourcesHelper.resolveArchiveMovie(id).toString());
                }
            });
        }

        @JavascriptInterface
        public String getJellyfinStatus() {
            if (!isTrustedHubContext()) {
                return "{}";
            }
            return NativeSourcesHelper.getJellyfinStatus(MainActivity.this).toString();
        }

        @JavascriptInterface
        public void loginJellyfin(final String url, final String user, final String pass) {
            if (!isTrustedHubContext()) {
                return;
            }
            submitBg(new Runnable() {
                @Override
                public void run() {
                    emitToJs("jellyfinAuth", NativeSourcesHelper.loginJellyfin(MainActivity.this, url, user, pass).toString());
                }
            });
        }

        @JavascriptInterface
        public void logoutJellyfin() {
            if (!isTrustedHubContext()) {
                return;
            }
            NativeSourcesHelper.logoutJellyfin(MainActivity.this);
        }

        @JavascriptInterface
        public void loadJellyfinViews() {
            if (!isTrustedHubContext()) {
                return;
            }
            submitBg(new Runnable() {
                @Override
                public void run() {
                    emitToJs("jellyfinViews", NativeSourcesHelper.loadJellyfinViews(MainActivity.this).toString());
                }
            });
        }

        @JavascriptInterface
        public void loadJellyfinItems(final String parentId, final String query, final int startIndex) {
            if (!isTrustedHubContext()) {
                return;
            }
            submitBg(new Runnable() {
                @Override
                public void run() {
                    emitToJs("jellyfinItems",
                            NativeSourcesHelper.loadJellyfinItems(MainActivity.this, parentId, query, startIndex).toString());
                }
            });
        }

        @JavascriptInterface
        public void loadJellyfinEpisodes(final String seriesId) {
            if (!isTrustedHubContext()) {
                return;
            }
            submitBg(new Runnable() {
                @Override
                public void run() {
                    emitToJs("jellyfinEpisodes",
                            NativeSourcesHelper.loadJellyfinEpisodes(MainActivity.this, seriesId).toString());
                }
            });
        }

        @JavascriptInterface
        public void shareLocalMedia(final String uriStr, final String mimeType, final String title) {
            if (!isTrustedHubContext() || uriStr == null || uriStr.trim().isEmpty()) {
                return;
            }
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    try {
                        Uri uri = Uri.parse(uriStr.trim());
                        if (!"content".equalsIgnoreCase(uri.getScheme())) {
                            Toast.makeText(MainActivity.this,
                                    Lang.tr(MainActivity.this, "Cannot share this item", "यह फ़ाइल शेयर नहीं की जा सकी"),
                                    Toast.LENGTH_SHORT).show();
                            return;
                        }
                        Intent share = new Intent(Intent.ACTION_SEND);
                        String mime = (mimeType != null && !mimeType.trim().isEmpty()) ? mimeType.trim() : "*/*";
                        share.setType(mime);
                        share.putExtra(Intent.EXTRA_STREAM, uri);
                        if (title != null && !title.trim().isEmpty()) {
                            share.putExtra(Intent.EXTRA_SUBJECT, title.trim());
                        }
                        share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        Intent chooser = Intent.createChooser(
                                share, Lang.tr(MainActivity.this, "Share media", "मीडिया शेयर करें"));
                        startActivity(chooser);
                    } catch (Throwable t) {
                        Toast.makeText(MainActivity.this,
                                Lang.tr(MainActivity.this, "Share failed: ", "शेयर नहीं हो सका: ") + t.getMessage(),
                                Toast.LENGTH_SHORT).show();
                    }
                }
            });
        }

        @JavascriptInterface
        public void deleteLocalMedia(final String uriStr, final String kind) {
            if (!isTrustedHubContext() || uriStr == null || uriStr.trim().isEmpty()) {
                return;
            }
            final String safeKind = "audio".equalsIgnoreCase(kind) ? "audio" : "video";
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    Uri target = Uri.parse(uriStr.trim());
                    if (!"content".equalsIgnoreCase(target.getScheme())) {
                        notifyMediaDeleted(false, uriStr, safeKind, "unsupported_uri");
                        return;
                    }
                    pendingDeleteUri = uriStr.trim();
                    pendingDeleteKind = safeKind;
                    try {
                        if (Build.VERSION.SDK_INT >= 30) {
                            PendingIntent pi = MediaStore.createDeleteRequest(
                                    getContentResolver(), Collections.singletonList(target));
                            startIntentSenderForResult(pi.getIntentSender(), REQ_DELETE_MEDIA, null, 0, 0, 0);
                            return;
                        }
                        int rows = getContentResolver().delete(target, null, null);
                        pendingDeleteUri = null;
                        if (rows > 0) {
                            PlaybackStore.removeContinueWatching(MainActivity.this, uriStr.trim());
                            Toast.makeText(MainActivity.this,
                                    Lang.tr(MainActivity.this, "File deleted", "फ़ाइल हटा दी गई"),
                                    Toast.LENGTH_SHORT).show();
                            notifyMediaDeleted(true, uriStr.trim(), safeKind, "");
                        } else {
                            notifyMediaDeleted(false, uriStr.trim(), safeKind, "not_deleted");
                        }
                    } catch (SecurityException se) {
                        if (Build.VERSION.SDK_INT >= 29 && se instanceof RecoverableSecurityException) {
                            try {
                                RecoverableSecurityException rse = (RecoverableSecurityException) se;
                                startIntentSenderForResult(
                                        rse.getUserAction().getActionIntent().getIntentSender(),
                                        REQ_DELETE_MEDIA, null, 0, 0, 0);
                                return;
                            } catch (Throwable t) {
                                pendingDeleteUri = null;
                                notifyMediaDeleted(false, uriStr.trim(), safeKind, String.valueOf(t.getMessage()));
                                return;
                            }
                        }
                        pendingDeleteUri = null;
                        Toast.makeText(MainActivity.this,
                                Lang.tr(MainActivity.this, "Permission denied to delete", "डिलीट करने की अनुमति नहीं मिली"),
                                Toast.LENGTH_SHORT).show();
                        notifyMediaDeleted(false, uriStr.trim(), safeKind, "permission_denied");
                    } catch (Throwable t) {
                        pendingDeleteUri = null;
                        Toast.makeText(MainActivity.this,
                                Lang.tr(MainActivity.this, "Delete failed: ", "डिलीट नहीं हो सका: ") + t.getMessage(),
                                Toast.LENGTH_SHORT).show();
                        notifyMediaDeleted(false, uriStr.trim(), safeKind, String.valueOf(t.getMessage()));
                    }
                }
            });
        }
    }
}
