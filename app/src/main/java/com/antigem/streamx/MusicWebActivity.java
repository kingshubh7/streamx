package com.antigem.streamx;

import android.app.Activity;
import android.app.PictureInPictureParams;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.Rational;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.webkit.CookieManager;
import android.webkit.PermissionRequest;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

public class MusicWebActivity extends Activity {
    private static final String DESKTOP_UA =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36";
    private static final String KEY_WEB_ADBLOCK = "web_adblock_enabled";
    private static final String KEY_WEB_BG = "web_bg_play_always";
    private static final String MOBILE_UA =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36";
    private static final String PREFS_WEB = "streamx_web_prefs";
    private static final String VISIBILITY_OVERRIDE_JS =
            "(function(){try{Object.defineProperty(document,'hidden',{get:function(){return false;},configurable:true});"
                    + "Object.defineProperty(document,'webkitHidden',{get:function(){return false;},configurable:true});"
                    + "Object.defineProperty(document,'visibilityState',{get:function(){return 'visible';},configurable:true});"
                    + "window.addEventListener('visibilitychange',function(e){e.stopImmediatePropagation();},true);"
                    + "document.addEventListener('visibilitychange',function(e){e.stopImmediatePropagation();},true);"
                    + "window.addEventListener('pagehide',function(e){e.stopImmediatePropagation();},true);}catch(e){}})();";

    private TextView adBlockBtn;
    private TextView bgBtn;
    private View customView;
    private WebChromeClient.CustomViewCallback customViewCallback;
    private FrameLayout customViewContainer;
    private TextView desktopBtn;
    private LinearLayout mainColumn;
    private ProgressBar progressBar;
    private FrameLayout rootFrame;
    private TextView titleTv;
    private LinearLayout topBar;
    private WebView webView;
    private String homeUrl = "https://music.youtube.com";
    private String serviceTitle = "StreamX Web";
    private boolean desktopMode = false;
    private volatile boolean adBlockEnabled = true;
    private boolean bgPlayEnabled = true;
    private boolean isInPip = false;
    private boolean isEnteringPip = false;
    private final Handler pipHandler = new Handler(Looper.getMainLooper());
    private final Runnable clearEnteringPipTask = new Runnable() {
        @Override
        public void run() {
            isEnteringPip = false;
        }
    };

    private boolean isCurrentlyInPip() {
        if (isInPip || isEnteringPip) {
            return true;
        }
        try {
            return Build.VERSION.SDK_INT >= 24 && isInPictureInPictureMode();
        } catch (Throwable ignored) {
            return false;
        }
    }

    private int dp(int value) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, getResources().getDisplayMetrics()));
    }

    private TextView makeTopBtn(String label, int bgColor, int textSp) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextColor(-1);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, textSp);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setGravity(17);
        tv.setPadding(dp(7), dp(6), dp(7), dp(6));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(bgColor);
        bg.setCornerRadius(dp(11));
        bg.setStroke(dp(1), 654311423);
        tv.setBackground(bg);
        tv.setClickable(true);
        tv.setFocusable(true);
        return tv;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Lang.init(this);
        AdBlocker.init(this);
        bgPlayEnabled = getSharedPreferences(PREFS_WEB, MODE_PRIVATE).getBoolean(KEY_WEB_BG, true);
        adBlockEnabled = getSharedPreferences(PREFS_WEB, MODE_PRIVATE).getBoolean(KEY_WEB_ADBLOCK, true);
        Intent intent = getIntent();
        String urlExtra = intent.getStringExtra("url");
        if (urlExtra != null && !urlExtra.trim().isEmpty()) {
            String candidate = urlExtra.trim();
            if (!SecurityStore.isHttpOrHttps(candidate)) {
                Toast.makeText(this, Lang.tr(this, "Blocked unsupported URL scheme", "असमर्थित URL स्कीम ब्लॉक की गई"), Toast.LENGTH_SHORT).show();
                finish();
                return;
            }
            homeUrl = candidate;
        }
        String titleExtra = intent.getStringExtra("title");
        if (titleExtra != null && !titleExtra.trim().isEmpty()) {
            serviceTitle = titleExtra.trim();
        }
        desktopMode = intent.getBooleanExtra(
                "desktop",
                homeUrl.contains("spotify.com")
                        || homeUrl.contains("audible.in")
                        || homeUrl.contains("netflix.com")
                        || homeUrl.contains("primevideo.com"));

        rootFrame = new FrameLayout(this);
        rootFrame.setBackgroundColor(-16447990);
        mainColumn = new LinearLayout(this);
        mainColumn.setOrientation(LinearLayout.VERTICAL);
        mainColumn.setBackgroundColor(-16447990);

        topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(16);
        topBar.setBackgroundColor(-16118504);
        topBar.setPadding(dp(10), dp(10), dp(10), dp(10));

        TextView backBtn = makeTopBtn("←", -15262674, 15);
        backBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });
        topBar.addView(backBtn);

        titleTv = new TextView(this);
        titleTv.setText(serviceTitle);
        titleTv.setTextColor(-1);
        titleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        titleTv.setTypeface(Typeface.DEFAULT_BOLD);
        titleTv.setSingleLine(true);
        titleTv.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        titleLp.setMargins(dp(10), 0, dp(6), 0);
        topBar.addView(titleTv, titleLp);

        LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        btnLp.setMargins(0, 0, dp(4), 0);

        adBlockBtn = makeTopBtn("🛡", adBlockEnabled ? -15577511 : -15262674, 12);
        adBlockBtn.setContentDescription("AdBlock");
        adBlockBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                adBlockEnabled = !adBlockEnabled;
                getSharedPreferences(PREFS_WEB, MODE_PRIVATE).edit().putBoolean(KEY_WEB_ADBLOCK, adBlockEnabled).apply();
                updateAdBlockBtn();
                if (webView != null) {
                    try {
                        webView.getSettings().setJavaScriptCanOpenWindowsAutomatically(!adBlockEnabled);
                        webView.evaluateJavascript(
                                adBlockEnabled ? AdBlocker.COSMETIC_AND_YT_JS : AdBlocker.DISABLE_JS, null);
                    } catch (Throwable ignored) {
                    }
                    webView.reload();
                }
                Toast.makeText(
                        MusicWebActivity.this,
                        adBlockEnabled
                                ? Lang.tr(MusicWebActivity.this, "AdBlock ON — reloading", "ऐड ब्लॉक चालू — रीलोड हो रहा है")
                                : Lang.tr(MusicWebActivity.this, "AdBlock OFF — reloading", "ऐड ब्लॉक बंद — रीलोड हो रहा है"),
                        Toast.LENGTH_SHORT).show();
            }
        });
        topBar.addView(adBlockBtn, btnLp);

        bgBtn = makeTopBtn("🎧", bgPlayEnabled ? -15577511 : -15262674, 12);
        bgBtn.setContentDescription("Background play");
        bgBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                bgPlayEnabled = !bgPlayEnabled;
                getSharedPreferences(PREFS_WEB, MODE_PRIVATE).edit().putBoolean(KEY_WEB_BG, bgPlayEnabled).apply();
                updateBgBtn();
                updatePipParams();
                if (bgPlayEnabled && webView != null) {
                    try {
                        webView.evaluateJavascript(VISIBILITY_OVERRIDE_JS, null);
                    } catch (Throwable ignored) {
                    }
                }
                Toast.makeText(
                        MusicWebActivity.this,
                        bgPlayEnabled
                                ? Lang.tr(MusicWebActivity.this, "Background Audio ON", "बैकग्राउंड ऑडियो चालू")
                                : Lang.tr(MusicWebActivity.this, "Background Audio OFF (PiP mode)", "बैकग्राउंड ऑडियो बंद (PiP मोड)"),
                        Toast.LENGTH_SHORT).show();
            }
        });
        topBar.addView(bgBtn, btnLp);

        if (Build.VERSION.SDK_INT >= 26) {
            TextView pipBtn = makeTopBtn("⧉", -15262674, 13);
            pipBtn.setContentDescription("Picture in Picture");
            pipBtn.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    enterWebPip();
                }
            });
            topBar.addView(pipBtn, btnLp);
        }

        desktopBtn = makeTopBtn(desktopMode ? "PC" : "Mob", desktopMode ? -13950374 : -15262674, 10);
        desktopBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                desktopMode = !desktopMode;
                applyUserAgent();
                updateDesktopBtn();
                if (webView != null) {
                    webView.reload();
                }
            }
        });
        topBar.addView(desktopBtn, btnLp);

        TextView refreshBtn = makeTopBtn("↻", -15262674, 14);
        refreshBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (webView != null) {
                    webView.reload();
                }
            }
        });
        topBar.addView(refreshBtn);

        mainColumn.addView(topBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(100);
        progressBar.setVisibility(View.GONE);
        mainColumn.addView(progressBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(3)));

        FrameLayout webHolder = new FrameLayout(this);
        webView = new WebView(this) {
            @Override
            protected void onWindowVisibilityChanged(int visibility) {
                if (visibility != View.VISIBLE && (bgPlayEnabled || isCurrentlyInPip())) {
                    super.onWindowVisibilityChanged(View.VISIBLE);
                } else {
                    super.onWindowVisibilityChanged(visibility);
                }
            }
        };
        webView.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        webHolder.addView(webView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        mainColumn.addView(webHolder, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        rootFrame.addView(mainColumn, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        customViewContainer = new FrameLayout(this);
        customViewContainer.setBackgroundColor(0xFF000000);
        customViewContainer.setVisibility(View.GONE);
        rootFrame.addView(customViewContainer, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        setContentView(rootFrame);
        configureWebView();
        updateAdBlockBtn();
        updateBgBtn();
        updatePipParams();
        webView.loadUrl(homeUrl);
    }

    private void updateAdBlockBtn() {
        if (adBlockBtn == null) {
            return;
        }
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(adBlockEnabled ? -15577511 : -15262674);
        bg.setCornerRadius(dp(11));
        bg.setStroke(dp(1), adBlockEnabled ? -1440558098 : 654311423);
        adBlockBtn.setBackground(bg);
    }

    private void updateBgBtn() {
        if (bgBtn == null) {
            return;
        }
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(bgPlayEnabled ? -15577511 : -15262674);
        bg.setCornerRadius(dp(11));
        bg.setStroke(dp(1), bgPlayEnabled ? -1440558098 : 654311423);
        bgBtn.setBackground(bg);
    }

    private void updateDesktopBtn() {
        if (desktopBtn == null) {
            return;
        }
        desktopBtn.setText(desktopMode ? "PC" : "Mob");
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(desktopMode ? -13950374 : -15262674);
        bg.setCornerRadius(dp(11));
        bg.setStroke(dp(1), desktopMode ? -1434690305 : 654311423);
        desktopBtn.setBackground(bg);
    }

    private PictureInPictureParams buildPipParams() {
        PictureInPictureParams.Builder builder =
                new PictureInPictureParams.Builder().setAspectRatio(new Rational(16, 9));
        if (Build.VERSION.SDK_INT >= 31) {
            try {
                builder.setAutoEnterEnabled(!bgPlayEnabled);
                builder.setSeamlessResizeEnabled(true);
            } catch (Throwable ignored) {
            }
        }
        return builder.build();
    }

    private void updatePipParams() {
        if (Build.VERSION.SDK_INT < 26 || isFinishing() || isDestroyed()) {
            return;
        }
        try {
            setPictureInPictureParams(buildPipParams());
        } catch (Throwable ignored) {
        }
    }

    private void enterWebPip() {
        if (Build.VERSION.SDK_INT < 26) {
            return;
        }
        try {
            isEnteringPip = true;
            pipHandler.removeCallbacks(clearEnteringPipTask);
            pipHandler.postDelayed(clearEnteringPipTask, 1500L);
            if (topBar != null) {
                topBar.setVisibility(View.GONE);
            }
            if (progressBar != null) {
                progressBar.setVisibility(View.GONE);
            }
            if (!enterPictureInPictureMode(buildPipParams())) {
                isEnteringPip = false;
                pipHandler.removeCallbacks(clearEnteringPipTask);
                if (topBar != null) {
                    topBar.setVisibility(View.VISIBLE);
                }
            }
        } catch (Throwable ignored) {
            isEnteringPip = false;
            pipHandler.removeCallbacks(clearEnteringPipTask);
            if (topBar != null) {
                topBar.setVisibility(View.VISIBLE);
            }
            Toast.makeText(this, Lang.tr(this, "PiP unavailable on this device", "इस डिवाइस पर PiP उपलब्ध नहीं है"), Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    public void onPictureInPictureModeChanged(boolean isInPictureInPictureMode, Configuration newConfig) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig);
        isInPip = isInPictureInPictureMode;
        isEnteringPip = false;
        pipHandler.removeCallbacks(clearEnteringPipTask);
        if (topBar != null) {
            topBar.setVisibility(isInPictureInPictureMode ? View.GONE : View.VISIBLE);
        }
        if (isInPictureInPictureMode && progressBar != null) {
            progressBar.setVisibility(View.GONE);
        }
        if (!isInPictureInPictureMode) {
            updatePipParams();
        }
    }

    @Override
    protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        if (!bgPlayEnabled && Build.VERSION.SDK_INT < 31 && Build.VERSION.SDK_INT >= 26 && !isInPip) {
            enterWebPip();
        }
    }

    private void applyUserAgent() {
        if (webView == null) {
            return;
        }
        WebSettings settings = webView.getSettings();
        settings.setUserAgentString(desktopMode ? DESKTOP_UA : MOBILE_UA);
        settings.setUseWideViewPort(desktopMode);
        settings.setLoadWithOverviewMode(desktopMode);
    }

    private void setFullscreenBars(boolean hide) {
        try {
            if (hide) {
                getWindow().addFlags(128);
                if (Build.VERSION.SDK_INT >= 30) {
                    WindowInsetsController controller = getWindow().getInsetsController();
                    if (controller != null) {
                        controller.hide(WindowInsets.Type.systemBars());
                        controller.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                        return;
                    }
                }
                getWindow().getDecorView().setSystemUiVisibility(4102);
            } else {
                getWindow().clearFlags(128);
                if (Build.VERSION.SDK_INT >= 30) {
                    WindowInsetsController controller = getWindow().getInsetsController();
                    if (controller != null) {
                        controller.show(WindowInsets.Type.systemBars());
                        return;
                    }
                }
                getWindow().getDecorView().setSystemUiVisibility(0);
            }
        } catch (Throwable ignored) {
        }
    }

    private void configureWebView() {
        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setBuiltInZoomControls(true);
        settings.setDisplayZoomControls(false);
        settings.setSupportZoom(true);
        settings.setCacheMode(WebSettings.LOAD_DEFAULT);
        settings.setJavaScriptCanOpenWindowsAutomatically(!adBlockEnabled);
        settings.setSupportMultipleWindows(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
        applyUserAgent();

        CookieManager cookies = CookieManager.getInstance();
        cookies.setAcceptCookie(true);
        cookies.setAcceptThirdPartyCookies(webView, true);

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                if (adBlockEnabled && request != null && request.getUrl() != null
                        && AdBlocker.shouldBlock(request.getUrl())) {
                    return AdBlocker.emptyResponse(request.getUrl());
                }
                return super.shouldInterceptRequest(view, request);
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return handleUri(view, request != null ? request.getUrl() : null);
            }

            @Override
            @Deprecated
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                return handleUri(view, url != null ? Uri.parse(url) : null);
            }

            private boolean handleUri(WebView view, Uri uri) {
                if (uri == null) {
                    return true;
                }
                String scheme = uri.getScheme();
                if ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme)) {
                    if (adBlockEnabled && AdBlocker.isBlockedDomain(uri)) {
                        return true;
                    }
                    return false;
                }
                if ("intent".equalsIgnoreCase(scheme)) {
                    String fallback = uri.getQueryParameter("browser_fallback_url");
                    if (SecurityStore.isHttpOrHttps(fallback)
                            && !(adBlockEnabled && AdBlocker.isBlockedDomain(Uri.parse(fallback)))) {
                        view.loadUrl(fallback);
                    }
                }
                return true;
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                try {
                    CookieManager.getInstance().flush();
                } catch (Throwable ignored) {
                }
                if (adBlockEnabled) {
                    try {
                        view.evaluateJavascript(AdBlocker.COSMETIC_AND_YT_JS, null);
                    } catch (Throwable ignored) {
                    }
                }
                // Only override page visibility when Background Audio is explicitly enabled.
                if (bgPlayEnabled) {
                    try {
                        view.evaluateJavascript(VISIBILITY_OVERRIDE_JS, null);
                    } catch (Throwable ignored) {
                    }
                }
                String title = view.getTitle();
                if (titleTv != null && title != null && !title.trim().isEmpty()) {
                    titleTv.setText(title.trim());
                }
            }
        });

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView view, int newProgress) {
                if (progressBar == null || isInPip) {
                    return;
                }
                if (newProgress >= 100) {
                    progressBar.setVisibility(View.GONE);
                } else {
                    progressBar.setVisibility(View.VISIBLE);
                    progressBar.setProgress(newProgress);
                }
            }

            @Override
            public void onPermissionRequest(final PermissionRequest request) {
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            Uri origin = request.getOrigin();
                            boolean isHttps = origin != null && "https".equalsIgnoreCase(origin.getScheme());
                            if (isHttps) {
                                for (String res : request.getResources()) {
                                    if (PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID.equals(res)) {
                                        request.grant(new String[]{PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID});
                                        return;
                                    }
                                }
                            }
                            request.deny();
                        } catch (Throwable ignored) {
                            try {
                                request.deny();
                            } catch (Throwable ignored2) {
                            }
                        }
                    }
                });
            }

            @Override
            public void onShowCustomView(View view, CustomViewCallback callback) {
                if (customView != null) {
                    callback.onCustomViewHidden();
                    return;
                }
                customView = view;
                customViewCallback = callback;
                customViewContainer.addView(view, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                customViewContainer.setVisibility(View.VISIBLE);
                mainColumn.setVisibility(View.GONE);
                if (!isInPip) {
                    setRequestedOrientation(6);
                    setFullscreenBars(true);
                }
            }

            @Override
            public void onHideCustomView() {
                exitCustomFullscreen();
            }
        });
    }

    private void exitCustomFullscreen() {
        if (customView == null) {
            return;
        }
        customViewContainer.setVisibility(View.GONE);
        customViewContainer.removeView(customView);
        customView = null;
        if (customViewCallback != null) {
            try {
                customViewCallback.onCustomViewHidden();
            } catch (Throwable ignored) {
            }
            customViewCallback = null;
        }
        mainColumn.setVisibility(View.VISIBLE);
        setRequestedOrientation(-1);
        setFullscreenBars(false);
    }

    @Override
    @Deprecated
    public void onBackPressed() {
        if (customView != null) {
            exitCustomFullscreen();
            return;
        }
        if (webView != null && webView.canGoBack()) {
            webView.goBack();
        } else {
            super.onBackPressed();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        try {
            if (webView != null) {
                if (bgPlayEnabled) {
                    webView.evaluateJavascript(VISIBILITY_OVERRIDE_JS, null);
                } else if (!isCurrentlyInPip()) {
                    webView.onPause();
                }
            }
            CookieManager.getInstance().flush();
        } catch (Throwable ignored) {
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (webView != null) {
            try {
                webView.onResume();
            } catch (Throwable ignored) {
            }
        }
    }

    @Override
    protected void onDestroy() {
        pipHandler.removeCallbacksAndMessages(null);
        exitCustomFullscreen();
        if (webView != null) {
            try {
                webView.stopLoading();
                webView.loadUrl("about:blank");
                ViewParent parent = webView.getParent();
                if (parent instanceof ViewGroup) {
                    ((ViewGroup) parent).removeView(webView);
                }
                webView.destroy();
            } catch (Throwable ignored) {
            }
            webView = null;
        }
        super.onDestroy();
    }
}
