package com.antigem.streamx;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.PictureInPictureParams;
import android.app.RemoteAction;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.database.Cursor;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.ClipDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.Icon;
import android.graphics.drawable.LayerDrawable;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.audiofx.Equalizer;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.text.TextUtils;
import android.util.Rational;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.ArrayAdapter;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONObject;
import org.videolan.libvlc.LibVLC;
import org.videolan.libvlc.Media;
import org.videolan.libvlc.MediaPlayer;
import org.videolan.libvlc.RendererDiscoverer;
import org.videolan.libvlc.RendererItem;
import org.videolan.libvlc.interfaces.IMedia;
import org.videolan.libvlc.util.VLCVideoLayout;

public class PlayerActivity extends Activity {
    private static final String ACTION_PIP_BG = MediaPlaybackService.ACTION_PIP_BG;
    private static final String ACTION_PIP_NEXT = MediaPlaybackService.ACTION_PIP_NEXT;
    private static final String ACTION_PIP_TOGGLE = MediaPlaybackService.ACTION_PIP_TOGGLE;
    private static final int GESTURE_BRIGHTNESS = 2;
    private static final int GESTURE_NONE = 0;
    private static final int GESTURE_SEEK = 1;
    private static final int GESTURE_VOLUME = 3;
    private static final String KEY_AUTO_NEXT = "auto_next";
    private static final String KEY_BG_PLAY = "bg_play_always";
    private static final String KEY_SW_DECODE = "sw_decode";
    private static final String KEY_NOTIF_ASKED = "notif_perm_asked";
    private static final float MAX_ZOOM = 3.0f;
    private static final float MIN_ZOOM = 1.0f;
    private static final int MAX_SUBTITLE_BYTES = 10485760; // 10 MB
    private static final String PREFS_PLAYER = "streamx_player_prefs";
    private static final int REQ_NOTIF_PERM = 3003;
    private static final int REQ_PICK_AUDIO = 3001;
    private static final int REQ_PICK_SUBTITLE = 3002;
    private static final int UP_NEXT_SECONDS = 5;
    private static final long MEDIA_SESSION_ACTIONS =
            PlaybackState.ACTION_STOP
                    | PlaybackState.ACTION_PAUSE
                    | PlaybackState.ACTION_PLAY
                    | PlaybackState.ACTION_SKIP_TO_PREVIOUS
                    | PlaybackState.ACTION_SKIP_TO_NEXT
                    | PlaybackState.ACTION_SEEK_TO
                    | PlaybackState.ACTION_PLAY_PAUSE;

    private static final float[] SPEEDS = {1.0f, 1.25f, 1.5f, 2.0f, 2.5f, 0.5f, 0.75f};

    private AudioManager audioManager;
    private TextView autoNextBtn;
    private TextView bgPlayBtn;
    private TextView bufferingLabel;
    private TextView castBtn;
    private AlertDialog castDialog;
    private ArrayAdapter<String> castDialogAdapter;
    private RendererItem currentRenderer;
    private TextView currentTimeTv;
    private TextView decodeBtn;
    private TextView dtLeftBadge;
    private TextView dtRightBadge;
    private Equalizer equalizer;
    private TextView fwdCenterBtn;
    private TextView hudBadge;
    private ProgressBar hudBar;
    private LinearLayout hudContainer;
    private LibVLC libVlc;
    private TextView liveBadge;
    private LinearLayout loadingBox;
    private MediaPlayer mediaPlayer;
    private MediaSession mediaSession;
    private WifiManager.MulticastLock multicastLock;
    private TextView muteBtn;
    private TextView nextBtn;
    private View overlayContainer;
    private TextView playPauseBtn;
    private TextView prevBtn;
    private TextView queueBtn;
    private TextView queuePill;
    private RendererDiscoverer rendererDiscoverer;
    private TextView rewCenterBtn;
    private ScaleGestureDetector scaleDetector;
    private SeekBar seekBar;
    private TextView speedBtn;
    private TextView subTv;
    private TextView titleTv;
    private TextView totalTimeTv;
    private TextView unlockFloatingBtn;
    private LinearLayout upNextCard;
    private TextView upNextLabel;
    private TextView upNextTitle;
    private VLCVideoLayout videoLayout;

    private boolean pipReceiverRegistered = false;
    private final BroadcastReceiver pipActionReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null || intent.getAction() == null) {
                return;
            }
            String action = intent.getAction();
            if (ACTION_PIP_TOGGLE.equals(action)) {
                togglePlayPause();
                updatePipParams();
                updateMediaNotification();
            } else if (ACTION_PIP_NEXT.equals(action)) {
                if (PlaybackQueue.hasNext()) {
                    playNextInQueue(false);
                } else {
                    seekBy(10000L);
                }
                updatePipParams();
                updateMediaNotification();
            } else if (ACTION_PIP_BG.equals(action)) {
                if (!bgPlayEnabled) {
                    bgPlayEnabled = true;
                    getSharedPreferences(PREFS_PLAYER, MODE_PRIVATE).edit().putBoolean(KEY_BG_PLAY, true).apply();
                    updateBgPlayUi();
                }
                updateMediaNotification();
                Toast.makeText(PlayerActivity.this, Lang.tr(PlayerActivity.this, "🎧 Background Audio ON", "🎧 बैकग्राउंड ऑडियो चालू"), Toast.LENGTH_SHORT).show();
                try {
                    moveTaskToBack(true);
                } catch (Throwable ignored) {
                }
            }
        }
    };

    private final ArrayList<RendererItem> renderers = new ArrayList<>();
    private final ArrayList<RendererItem> castDialogItems = new ArrayList<>();
    private String streamUrl = "";
    private String videoTitle = "StreamX Video";
    private String videoSubtitle = "";
    private String mimeType = "video/mp4";
    private String tgChatId = "me";
    private String serverBaseUrl = "http://localhost:3490";
    private String authToken = "";
    private String userAgent = "";
    private String referer = "";
    private String sourceType = "telegram";
    private String thumbnailUrl = "";
    private boolean isLiveStream = false;
    private boolean isInPip = false;
    private boolean isEnteringPip = false;
    private boolean shouldResumeAfterPipEnter = false;
    private boolean wasPlayingBeforePause = false;
    private boolean autoPlayNext = true;
    private boolean showRemainingTime = false;
    private boolean hasEnded = false;
    private long lastSaveTimeMs = 0;
    private ParcelFileDescriptor localPfd = null;
    private int speedIndex = 0;
    private boolean controlsVisible = true;
    private boolean isLocked = false;
    private boolean isSeekingByUser = false;
    private long totalLengthMs = 0;
    private long currentTimeMs = 0;
    private long resumeTimeMs = 0;
    private boolean isMuted = false;
    private boolean bgPlayEnabled = true;
    private boolean useSwDecode = false;
    private float userZoom = MIN_ZOOM;
    private float panX = 0f;
    private float panY = 0f;
    private float lastFocusX = 0f;
    private float lastFocusY = 0f;
    private boolean wasScaling = false;
    private int dtLeftTotalSec = 0;
    private int dtRightTotalSec = 0;
    private int upNextCountdown = 0;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private int touchSlop = 24;
    private int activeGesture = GESTURE_NONE;
    private float downX = 0f;
    private float downY = 0f;
    private float startBrightness = 0.5f;
    private int startVolume = 0;
    private int maxVolume = 15;
    private long seekStartMs = 0;
    private long pendingSeekTargetMs = -1;
    private long lastTapTime = 0;
    private float lastTapX = 0f;

    private final Runnable singleTapTask = new Runnable() {
        @Override
        public void run() {
            if (isLocked) {
                toggleUnlockButton();
            } else {
                setControlsVisible(!controlsVisible);
            }
        }
    };

    private final Runnable autoHideTask = new Runnable() {
        @Override
        public void run() {
            if (mediaPlayer == null || !mediaPlayer.isPlaying()
                    || !controlsVisible || isSeekingByUser || hasEnded) {
                return;
            }
            setControlsVisible(false);
        }
    };

    private final Runnable hideHudTask = new Runnable() {
        @Override
        public void run() {
            if (hudContainer != null) {
                hudContainer.animate().alpha(0f).setDuration(180L)
                        .setListener(new AnimatorListenerAdapter() {
                            @Override
                            public void onAnimationEnd(Animator animation) {
                                if (hudContainer != null && hudContainer.getAlpha() == 0f) {
                                    hudContainer.setVisibility(View.GONE);
                                }
                            }
                        }).start();
            }
        }
    };

    private final Runnable hideDtLeftTask = new Runnable() {
        @Override
        public void run() {
            dtLeftTotalSec = 0;
            if (dtLeftBadge != null) {
                dtLeftBadge.animate().alpha(0f).setDuration(180L).withEndAction(new Runnable() {
                    @Override
                    public void run() {
                        if (dtLeftBadge != null) {
                            dtLeftBadge.setVisibility(View.GONE);
                        }
                    }
                }).start();
            }
        }
    };

    private final Runnable hideDtRightTask = new Runnable() {
        @Override
        public void run() {
            dtRightTotalSec = 0;
            if (dtRightBadge != null) {
                dtRightBadge.animate().alpha(0f).setDuration(180L).withEndAction(new Runnable() {
                    @Override
                    public void run() {
                        if (dtRightBadge != null) {
                            dtRightBadge.setVisibility(View.GONE);
                        }
                    }
                }).start();
            }
        }
    };

    private final Runnable hideUnlockTask = new Runnable() {
        @Override
        public void run() {
            if (unlockFloatingBtn != null && isLocked) {
                unlockFloatingBtn.animate().alpha(0f).setDuration(180L).withEndAction(new Runnable() {
                    @Override
                    public void run() {
                        if (isLocked && unlockFloatingBtn != null) {
                            unlockFloatingBtn.setVisibility(View.GONE);
                        }
                    }
                }).start();
            }
        }
    };

    private final Runnable upNextTickTask = new Runnable() {
        @Override
        public void run() {
            if (!isAlive() || !PlaybackQueue.hasNext()
                    || upNextCard == null || upNextCard.getVisibility() != View.VISIBLE) {
                return;
            }
            if (upNextCountdown <= 1) {
                hideUpNextCard();
                playNextInQueue(true);
                return;
            }
            upNextCountdown--;
            if (upNextLabel != null) {
                upNextLabel.setText("UP NEXT IN " + upNextCountdown + "s");
            }
            handler.postDelayed(this, 1000L);
        }
    };

    private final Runnable updateSurfaceTask = new Runnable() {
        @Override
        public void run() {
            if (!isAlive() || mediaPlayer == null || videoLayout == null) {
                return;
            }
            try {
                if (videoLayout.getWidth() > 0 && videoLayout.getHeight() > 0) {
                    videoLayout.setPivotX(videoLayout.getWidth() * 0.5f);
                    videoLayout.setPivotY(videoLayout.getHeight() * 0.5f);
                }
                mediaPlayer.setUseOrientationFromBounds(Boolean.TRUE);
                mediaPlayer.setVideoScale(MediaPlayer.ScaleType.SURFACE_BEST_FIT);
                forceCenterChildren(videoLayout);
            } catch (Throwable ignored) {
            }
        }
    };

    private final Runnable clearEnteringPipTask = new Runnable() {
        @Override
        public void run() {
            isEnteringPip = false;
        }
    };

    private boolean isAlive() {
        return !isFinishing() && !isDestroyed();
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Lang.init(this);
        SharedPreferences sp = getSharedPreferences(PREFS_PLAYER, MODE_PRIVATE);
        autoPlayNext = sp.getBoolean(KEY_AUTO_NEXT, true);
        bgPlayEnabled = sp.getBoolean(KEY_BG_PLAY, true);
        useSwDecode = sp.getBoolean(KEY_SW_DECODE, false);

        loadFromIntent(getIntent());
        if (streamUrl == null || streamUrl.isEmpty() || !SecurityStore.isAllowedMediaScheme(streamUrl)) {
            Toast.makeText(this, Lang.tr(this, "Unsupported or empty stream URL", "असमर्थित या खाली स्ट्रीम URL"), Toast.LENGTH_SHORT).show();
            finish();
            return;
        }

        audioManager = (AudioManager) getSystemService(AUDIO_SERVICE);
        touchSlop = ViewConfiguration.get(this).getScaledTouchSlop();
        applyImmersiveUi();
        buildPlayerUi();
        refreshMetadataAndQueueUi();
        initScaleDetector();
        registerPipReceiverAndSession();
        maybeRequestNotificationPermissionOnce();
        initLibVlcAndPlay();
        updateBgPlayUi();
        updateAutoNextButtonStyle();
        updateDecodeButtonStyle();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent != null && intent.getStringExtra("url") != null && !intent.getStringExtra("url").isEmpty()) {
            savePlaybackProgress();
            loadFromIntent(intent);
            if (!SecurityStore.isAllowedMediaScheme(streamUrl)) {
                return;
            }
            hasEnded = false;
            currentTimeMs = 0L;
            totalLengthMs = 0L;
            lastSaveTimeMs = 0L;
            refreshMetadataAndQueueUi();
            if (mediaPlayer != null) {
                try {
                    mediaPlayer.stop();
                } catch (Throwable ignored) {
                }
                playCurrentMedia();
            }
        }
    }

    private void loadFromIntent(Intent intent) {
        PlaybackQueue.QueueItem current = intent.getBooleanExtra("useQueue", false)
                ? PlaybackQueue.getCurrent()
                : null;
        if (current != null) {
            applyQueueItemFields(current);
            return;
        }
        streamUrl = intent.getStringExtra("url");
        if (streamUrl == null) {
            streamUrl = "";
        }
        String title = intent.getStringExtra("title");
        if (title != null && !title.isEmpty()) {
            videoTitle = title;
        }
        String sub = intent.getStringExtra("subtitle");
        if (sub != null) {
            videoSubtitle = sub;
        }
        String mime = intent.getStringExtra("mimeType");
        if (mime != null && !mime.isEmpty()) {
            mimeType = mime;
        }
        String chat = intent.getStringExtra("chatId");
        if (chat != null && !chat.isEmpty()) {
            tgChatId = chat;
        }
        String srv = intent.getStringExtra("serverBaseUrl");
        if (srv != null && !srv.isEmpty()) {
            serverBaseUrl = srv;
        }
        String tok = intent.getStringExtra("authToken");
        if (tok != null) {
            authToken = tok;
        }
        String ua = intent.getStringExtra("userAgent");
        if (ua != null) {
            userAgent = ua.trim();
        }
        String ref = intent.getStringExtra("referer");
        if (ref != null) {
            referer = ref.trim();
        }
        String srcType = intent.getStringExtra("sourceType");
        if (srcType != null && !srcType.isEmpty()) {
            sourceType = srcType;
        }
        String thumb = intent.getStringExtra("thumbnail");
        if (thumb != null) {
            thumbnailUrl = thumb;
        }
        isLiveStream = intent.getBooleanExtra("isLive", false);
        long passedResume = intent.getLongExtra("resumeMs", 0L);
        resumeTimeMs = isLiveStream ? 0L : (passedResume > 0L ? passedResume : PlaybackStore.getSavedPositionMs(this, streamUrl));
        PlaybackQueue.setSingle(new PlaybackQueue.QueueItem(
                streamUrl, videoTitle, videoSubtitle, mimeType, sourceType,
                userAgent, referer, thumbnailUrl, isLiveStream, resumeTimeMs,
                tgChatId, serverBaseUrl, authToken));
    }

    private void maybeRequestNotificationPermissionOnce() {
        if (Build.VERSION.SDK_INT < 33) {
            return;
        }
        try {
            if (checkSelfPermission("android.permission.POST_NOTIFICATIONS") == 0) {
                return;
            }
            SharedPreferences sp = getSharedPreferences(PREFS_PLAYER, MODE_PRIVATE);
            if (!sp.getBoolean(KEY_NOTIF_ASKED, false)) {
                sp.edit().putBoolean(KEY_NOTIF_ASKED, true).apply();
                requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, REQ_NOTIF_PERM);
            }
        } catch (Throwable ignored) {
        }
    }

    private void applyQueueItemFields(PlaybackQueue.QueueItem item) {
        streamUrl = item.url;
        videoTitle = item.title;
        videoSubtitle = item.subtitle;
        mimeType = item.mimeType;
        tgChatId = item.chatId;
        serverBaseUrl = item.serverBaseUrl;
        authToken = item.authToken;
        userAgent = item.userAgent;
        referer = item.referer;
        sourceType = item.sourceType;
        thumbnailUrl = item.thumbnail;
        isLiveStream = item.isLive;
        if (isLiveStream) {
            resumeTimeMs = 0L;
        } else {
            long saved = PlaybackStore.getSavedPositionMs(this, streamUrl);
            resumeTimeMs = item.resumeMs > 0 ? item.resumeMs : saved;
        }
    }

    private void applyImmersiveUi() {
        try {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            if (Build.VERSION.SDK_INT >= 28) {
                WindowManager.LayoutParams lp = getWindow().getAttributes();
                lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
                getWindow().setAttributes(lp);
            }
        } catch (Throwable ignored) {
        }
        hideSystemBarsImmersive();
    }

    private void hideSystemBarsImmersive() {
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
        getWindow().getDecorView().setSystemUiVisibility(5894);
    }

    private int dp(int value) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, getResources().getDisplayMetrics()));
    }

    private AlertDialog.Builder darkDialog() {
        return new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert);
    }

    private void addPressEffect(View view) {
        view.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View v, MotionEvent event) {
                if (!v.isEnabled()) {
                    return false;
                }
                int action = event.getActionMasked();
                if (action == MotionEvent.ACTION_DOWN) {
                    v.animate().scaleX(0.92f).scaleY(0.92f).setDuration(80L).start();
                } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                    v.animate().scaleX(1f).scaleY(1f).setDuration(110L).start();
                }
                return false;
            }
        });
    }

    private TextView makePill(String text, int fillColor, int strokeColor, int textSp) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(-1);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, textSp);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setGravity(Gravity.CENTER);
        tv.setSingleLine(true);
        tv.setPadding(dp(12), dp(7), dp(12), dp(7));
        tv.setClickable(true);
        tv.setFocusable(true);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(fillColor);
        bg.setCornerRadius(dp(999));
        if (strokeColor != 0) {
            bg.setStroke(dp(1), strokeColor);
        }
        tv.setBackground(bg);
        addPressEffect(tv);
        return tv;
    }

    private TextView makeCircleBtn(String text, int sizeDp, int fillColor, int strokeColor, int textSp) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(-1);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, textSp);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setGravity(Gravity.CENTER);
        tv.setClickable(true);
        tv.setFocusable(true);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(fillColor);
        if (strokeColor != 0) {
            bg.setStroke(dp(1), strokeColor);
        }
        tv.setBackground(bg);
        tv.setLayoutParams(new LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp)));
        addPressEffect(tv);
        return tv;
    }

    private TextView makePlayPauseHeroBtn() {
        TextView tv = new TextView(this);
        tv.setText("❚❚");
        tv.setTextColor(-1);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setGravity(Gravity.CENTER);
        tv.setClickable(true);
        tv.setFocusable(true);
        GradientDrawable bg = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR, new int[]{-8626945, -16337196});
        bg.setShape(GradientDrawable.OVAL);
        bg.setStroke(dp(2), 1728053247);
        tv.setBackground(bg);
        tv.setElevation(dp(8));
        addPressEffect(tv);
        return tv;
    }

    private Drawable buildSeekTrackDrawable() {
        GradientDrawable base = new GradientDrawable();
        base.setColor(1157627903);
        base.setCornerRadius(dp(99));
        GradientDrawable prog = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT, new int[]{-8626945, -14494738});
        prog.setCornerRadius(dp(99));
        ClipDrawable progClip = new ClipDrawable(prog, Gravity.START, ClipDrawable.HORIZONTAL);
        GradientDrawable sec = new GradientDrawable();
        sec.setColor(1728053247);
        sec.setCornerRadius(dp(99));
        LayerDrawable layer = new LayerDrawable(new Drawable[]{
                base, new ClipDrawable(sec, Gravity.START, ClipDrawable.HORIZONTAL), progClip
        });
        layer.setId(0, android.R.id.background);
        layer.setId(1, android.R.id.secondaryProgress);
        layer.setId(2, android.R.id.progress);
        return layer;
    }

    private Drawable buildSeekThumbDrawable() {
        GradientDrawable thumb = new GradientDrawable();
        thumb.setShape(GradientDrawable.OVAL);
        thumb.setSize(dp(16), dp(16));
        thumb.setColor(-14494738);
        thumb.setStroke(dp(2), -1);
        return thumb;
    }

    private void buildPlayerUi() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF000000);

        videoLayout = new VLCVideoLayout(this);
        FrameLayout.LayoutParams vlp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        vlp.gravity = Gravity.CENTER;
        root.addView(videoLayout, vlp);

        root.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override
            public void onLayoutChange(View v, int l, int t, int r, int b, int ol, int ot, int or, int ob) {
                int w = r - l;
                int h = b - t;
                if (w <= 0 || h <= 0 || (w == or - ol && h == ob - ot)) {
                    return;
                }
                if (videoLayout != null) {
                    videoLayout.setPivotX(w * 0.5f);
                    videoLayout.setPivotY(h * 0.5f);
                }
                if (userZoom > 1.01f) {
                    clampPan();
                    applyZoom();
                }
                scheduleSurfaceUpdate();
            }
        });

        View touchLayer = new View(this);
        touchLayer.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View v, MotionEvent event) {
                return handlePlayerTouch(v, event);
            }
        });
        root.addView(touchLayer, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        dtLeftBadge = makeDoubleTapBadge("« -10s");
        FrameLayout.LayoutParams dtLeftLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dtLeftLp.gravity = Gravity.START | Gravity.CENTER_VERTICAL;
        dtLeftLp.setMargins(dp(34), 0, 0, 0);
        root.addView(dtLeftBadge, dtLeftLp);

        dtRightBadge = makeDoubleTapBadge("+10s »");
        FrameLayout.LayoutParams dtRightLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dtRightLp.gravity = Gravity.END | Gravity.CENTER_VERTICAL;
        dtRightLp.setMargins(0, 0, dp(34), 0);
        root.addView(dtRightBadge, dtRightLp);

        hudContainer = new LinearLayout(this);
        hudContainer.setOrientation(LinearLayout.VERTICAL);
        hudContainer.setGravity(Gravity.CENTER);
        hudContainer.setPadding(dp(20), dp(12), dp(20), dp(12));
        GradientDrawable hudBg = new GradientDrawable();
        hudBg.setColor(-586477536);
        hudBg.setCornerRadius(dp(16));
        hudBg.setStroke(dp(1), 1428345838);
        hudContainer.setBackground(hudBg);
        hudContainer.setVisibility(View.GONE);
        hudContainer.setAlpha(0f);

        hudBadge = new TextView(this);
        hudBadge.setTextColor(-1);
        hudBadge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        hudBadge.setTypeface(Typeface.DEFAULT_BOLD);
        hudBadge.setGravity(Gravity.CENTER);
        hudContainer.addView(hudBadge);

        hudBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        hudBar.setMax(100);
        hudBar.setProgressDrawable(buildSeekTrackDrawable());
        LinearLayout.LayoutParams hbLp = new LinearLayout.LayoutParams(dp(150), dp(6));
        hbLp.setMargins(0, dp(8), 0, 0);
        hudBar.setVisibility(View.GONE);
        hudContainer.addView(hudBar, hbLp);

        FrameLayout.LayoutParams hudLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hudLp.gravity = Gravity.CENTER;
        root.addView(hudContainer, hudLp);

        loadingBox = new LinearLayout(this);
        loadingBox.setOrientation(LinearLayout.VERTICAL);
        loadingBox.setGravity(Gravity.CENTER);
        loadingBox.setPadding(dp(20), dp(14), dp(20), dp(14));
        GradientDrawable loadBg = new GradientDrawable();
        loadBg.setColor(-871822056);
        loadBg.setCornerRadius(dp(16));
        loadBg.setStroke(dp(1), 654311423);
        loadingBox.setBackground(loadBg);
        loadingBox.addView(new ProgressBar(this), new LinearLayout.LayoutParams(dp(40), dp(40)));
        bufferingLabel = new TextView(this);
        bufferingLabel.setText("Connecting...");
        bufferingLabel.setTextColor(-1906448);
        bufferingLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        bufferingLabel.setTypeface(Typeface.DEFAULT_BOLD);
        bufferingLabel.setPadding(0, dp(8), 0, 0);
        loadingBox.addView(bufferingLabel);
        FrameLayout.LayoutParams loadLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        loadLp.gravity = Gravity.CENTER;
        root.addView(loadingBox, loadLp);

        unlockFloatingBtn = makePill("🔓 Unlock Screen", -293839617, 1728053247, 12);
        unlockFloatingBtn.setPadding(dp(16), dp(9), dp(16), dp(9));
        unlockFloatingBtn.setVisibility(View.GONE);
        unlockFloatingBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                setLocked(false);
            }
        });
        FrameLayout.LayoutParams ulLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ulLp.gravity = Gravity.TOP | Gravity.START;
        ulLp.setMargins(dp(18), dp(20), 0, 0);
        root.addView(unlockFloatingBtn, ulLp);

        FrameLayout overlay = new FrameLayout(this);
        overlayContainer = overlay;

        // Top Bar
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(dp(14), dp(14), dp(14), dp(26));
        topBar.setBackground(new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM, new int[]{-435812335, -1727657967, 395281}));

        TextView backBtn = makeCircleBtn("←", 40, -1726604500, 872415231, 18);
        backBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });
        topBar.addView(backBtn);

        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tcLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tcLp.setMargins(dp(12), 0, dp(10), 0);
        titleCol.setLayoutParams(tcLp);

        titleTv = new TextView(this);
        titleTv.setText(videoTitle);
        titleTv.setTextColor(-1);
        titleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        titleTv.setTypeface(Typeface.DEFAULT_BOLD);
        titleTv.setMaxLines(1);
        titleTv.setEllipsize(TextUtils.TruncateAt.END);
        titleCol.addView(titleTv);

        LinearLayout metaRow = new LinearLayout(this);
        metaRow.setOrientation(LinearLayout.HORIZONTAL);
        metaRow.setGravity(Gravity.CENTER_VERTICAL);
        metaRow.setPadding(0, dp(2), 0, 0);

        liveBadge = new TextView(this);
        liveBadge.setText("● LIVE");
        liveBadge.setTextColor(-219739);
        liveBadge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f);
        liveBadge.setTypeface(Typeface.DEFAULT_BOLD);
        liveBadge.setPadding(dp(7), dp(2), dp(7), dp(2));
        GradientDrawable liveBg = new GradientDrawable();
        liveBg.setColor(1441743940);
        liveBg.setCornerRadius(dp(99));
        liveBg.setStroke(dp(1), -1997585340);
        liveBadge.setBackground(liveBg);
        LinearLayout.LayoutParams pillMargin = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pillMargin.setMargins(0, 0, dp(6), 0);
        metaRow.addView(liveBadge, pillMargin);

        queuePill = new TextView(this);
        queuePill.setTextColor(-9967367);
        queuePill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f);
        queuePill.setTypeface(Typeface.DEFAULT_BOLD);
        queuePill.setPadding(dp(7), dp(2), dp(7), dp(2));
        GradientDrawable qpBg = new GradientDrawable();
        qpBg.setColor(857920494);
        qpBg.setCornerRadius(dp(99));
        qpBg.setStroke(dp(1), 1428345838);
        queuePill.setBackground(qpBg);
        metaRow.addView(queuePill, pillMargin);

        subTv = new TextView(this);
        subTv.setTextColor(-3418655);
        subTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        subTv.setMaxLines(1);
        subTv.setEllipsize(TextUtils.TruncateAt.END);
        metaRow.addView(subTv);
        titleCol.addView(metaRow);
        topBar.addView(titleCol);

        HorizontalScrollView topActionsScroll = new HorizontalScrollView(this);
        topActionsScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout topActions = new LinearLayout(this);
        topActions.setOrientation(LinearLayout.HORIZONTAL);
        topActions.setGravity(Gravity.CENTER_VERTICAL);

        queueBtn = makePill("☰ Queue", -1726604500, 872415231, 11);
        queueBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openQueueDialog();
            }
        });
        topActions.addView(queueBtn, pillMargin);

        TextView lockBtn = makePill("🔒", -1726604500, 872415231, 12);
        lockBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                setLocked(true);
            }
        });
        topActions.addView(lockBtn, pillMargin);

        if (Build.VERSION.SDK_INT >= 26) {
            TextView pipBtn = makePill("⧉ PiP", -1726604500, 872415231, 11);
            pipBtn.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    enterPipMode();
                }
            });
            topActions.addView(pipBtn, pillMargin);
        }

        castBtn = makePill("📡 Cast", -1726604500, 872415231, 11);
        castBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showCastDialog();
                scheduleAutoHide();
            }
        });
        topActions.addView(castBtn);
        topActionsScroll.addView(topActions);
        topBar.addView(topActionsScroll);

        FrameLayout.LayoutParams topLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        topLp.gravity = Gravity.TOP;
        overlay.addView(topBar, topLp);

        // Transport Controls (moved down into bottomBar right above the timeline/timing bar)
        LinearLayout centerRow = new LinearLayout(this);
        centerRow.setOrientation(LinearLayout.HORIZONTAL);
        centerRow.setGravity(Gravity.CENTER);

        prevBtn = makeCircleBtn("⏮", 40, -1441786588, 1157627903, 15);
        prevBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                playPreviousInQueue();
            }
        });

        rewCenterBtn = makeCircleBtn("↺10", 40, -1726999260, 872415231, 11);
        rewCenterBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                seekBy(-10000L);
                showDtBadge(true, 10);
                scheduleAutoHide();
            }
        });

        playPauseBtn = makePlayPauseHeroBtn();
        playPauseBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                togglePlayPause();
                scheduleAutoHide();
            }
        });

        fwdCenterBtn = makeCircleBtn("10↻", 40, -1726999260, 872415231, 11);
        fwdCenterBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                seekBy(10000L);
                showDtBadge(false, 10);
                scheduleAutoHide();
            }
        });

        nextBtn = makeCircleBtn("⏭", 40, -1441786588, 1157627903, 15);
        nextBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                playNextInQueue(false);
            }
        });

        LinearLayout.LayoutParams cSmallLp = new LinearLayout.LayoutParams(dp(40), dp(40));
        cSmallLp.setMargins(dp(7), 0, dp(7), 0);
        LinearLayout.LayoutParams cHeroLp = new LinearLayout.LayoutParams(dp(52), dp(52));
        cHeroLp.setMargins(dp(10), 0, dp(10), 0);
        centerRow.addView(prevBtn, cSmallLp);
        centerRow.addView(rewCenterBtn, cSmallLp);
        centerRow.addView(playPauseBtn, cHeroLp);
        centerRow.addView(fwdCenterBtn, cSmallLp);
        centerRow.addView(nextBtn, cSmallLp);

        // Bottom Bar
        LinearLayout bottomBar = new LinearLayout(this);
        bottomBar.setOrientation(LinearLayout.VERTICAL);
        bottomBar.setPadding(dp(14), dp(22), dp(14), dp(14));
        bottomBar.setBackground(new GradientDrawable(
                GradientDrawable.Orientation.BOTTOM_TOP, new int[]{-335149039, -1475999727, 395281}));

        LinearLayout.LayoutParams transportLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        transportLp.setMargins(0, 0, 0, dp(8));
        bottomBar.addView(centerRow, transportLp);

        LinearLayout seekRow = new LinearLayout(this);
        seekRow.setOrientation(LinearLayout.HORIZONTAL);
        seekRow.setGravity(Gravity.CENTER_VERTICAL);

        currentTimeTv = new TextView(this);
        currentTimeTv.setText("0:00");
        currentTimeTv.setTextColor(-1);
        currentTimeTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        currentTimeTv.setTypeface(Typeface.DEFAULT_BOLD);
        currentTimeTv.setMinWidth(dp(40));
        seekRow.addView(currentTimeTv);

        seekBar = new SeekBar(this);
        seekBar.setMax(1000);
        seekBar.setProgressDrawable(buildSeekTrackDrawable());
        seekBar.setThumb(buildSeekThumbDrawable());
        seekBar.setSplitTrack(false);
        seekBar.setPadding(dp(10), dp(6), dp(10), dp(6));
        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                if (!fromUser || totalLengthMs <= 0) {
                    return;
                }
                long target = (long) ((progress / 1000.0d) * totalLengthMs);
                currentTimeTv.setText(formatMs(target));
                if (showRemainingTime) {
                    totalTimeTv.setText("-" + formatMs(Math.max(0L, totalLengthMs - target)));
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar sb) {
                isSeekingByUser = true;
                handler.removeCallbacks(autoHideTask);
            }

            @Override
            public void onStopTrackingTouch(SeekBar sb) {
                isSeekingByUser = false;
                if (mediaPlayer != null && totalLengthMs > 0) {
                    long target = (long) ((sb.getProgress() / 1000.0d) * totalLengthMs);
                    hasEnded = false;
                    hideUpNextCard();
                    showLoading(Lang.tr(PlayerActivity.this, "Seeking...", "आगे-पीछे किया जा रहा है..."));
                    mediaPlayer.setTime(target, true);
                }
                scheduleAutoHide();
            }
        });
        LinearLayout.LayoutParams sbLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        sbLp.setMargins(dp(4), 0, dp(4), 0);
        seekRow.addView(seekBar, sbLp);

        totalTimeTv = new TextView(this);
        totalTimeTv.setText("0:00");
        totalTimeTv.setTextColor(-3418655);
        totalTimeTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        totalTimeTv.setTypeface(Typeface.DEFAULT_BOLD);
        totalTimeTv.setGravity(Gravity.END);
        totalTimeTv.setMinWidth(dp(44));
        totalTimeTv.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (isLiveStream || totalLengthMs <= 0) {
                    return;
                }
                showRemainingTime = !showRemainingTime;
                updateTimeLabels();
                scheduleAutoHide();
            }
        });
        seekRow.addView(totalTimeTv);
        bottomBar.addView(seekRow);

        HorizontalScrollView bottomActionsScroll = new HorizontalScrollView(this);
        bottomActionsScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout bottomActions = new LinearLayout(this);
        bottomActions.setOrientation(LinearLayout.HORIZONTAL);
        bottomActions.setGravity(Gravity.CENTER_VERTICAL);
        bottomActions.setPadding(0, dp(10), 0, 0);

        LinearLayout.LayoutParams bmLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bmLp.setMargins(0, 0, dp(7), 0);

        TextView audioBtn = makePill("🎵", -1726604500, 872415231, 13);
        audioBtn.setContentDescription("Audio");
        audioBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openAudioMenu();
            }
        });
        bottomActions.addView(audioBtn, bmLp);

        TextView subBtn = makePill("💬", -1726604500, 872415231, 13);
        subBtn.setContentDescription("Subtitles");
        subBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openSubtitleMenu();
            }
        });
        bottomActions.addView(subBtn, bmLp);

        muteBtn = makePill("🔊", -1726604500, 872415231, 13);
        muteBtn.setContentDescription("Mute");
        muteBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleMute();
                scheduleAutoHide();
            }
        });
        bottomActions.addView(muteBtn, bmLp);

        speedBtn = makePill("1.0×", -1726604500, 872415231, 12);
        speedBtn.setContentDescription("Speed");
        speedBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                cycleSpeed();
                scheduleAutoHide();
            }
        });
        bottomActions.addView(speedBtn, bmLp);

        decodeBtn = makePill("HW", -1726604500, 872415231, 12);
        decodeBtn.setContentDescription("Decoder mode (HW/SW)");
        decodeBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleDecodeMode();
                scheduleAutoHide();
            }
        });
        bottomActions.addView(decodeBtn, bmLp);

        TextView rotBtn = makePill("⟳", -1726604500, 872415231, 14);
        rotBtn.setContentDescription("Rotate");
        rotBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleOrientation();
                scheduleAutoHide();
            }
        });
        bottomActions.addView(rotBtn, bmLp);

        TextView eqBtn = makePill("🎚", -1726604500, 872415231, 13);
        eqBtn.setContentDescription("Equalizer");
        eqBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openEqualizerDialog();
            }
        });
        bottomActions.addView(eqBtn, bmLp);

        bgPlayBtn = makePill("🎧", bgPlayEnabled ? -1441378717 : -1726604500, bgPlayEnabled ? -2010983442 : 872415231, 13);
        bgPlayBtn.setContentDescription("Background play");
        bgPlayBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleBackgroundPlay();
                scheduleAutoHide();
            }
        });
        bottomActions.addView(bgPlayBtn, bmLp);

        autoNextBtn = makePill(autoPlayNext ? "⏭✓" : "⏭", autoPlayNext ? -1726853543 : -1726604500, autoPlayNext ? -2010983442 : 872415231, 13);
        autoNextBtn.setContentDescription("Auto next");
        autoNextBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleAutoNext();
                scheduleAutoHide();
            }
        });
        bottomActions.addView(autoNextBtn, bmLp);

        TextView extBtn = makePill("↗", -1151113487, 1442840575, 14);
        extBtn.setContentDescription("Open in VLC app");
        extBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openInExternalPlayer();
            }
        });
        bottomActions.addView(extBtn);

        bottomActionsScroll.addView(bottomActions);
        bottomBar.addView(bottomActionsScroll);

        FrameLayout.LayoutParams botLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        botLp.gravity = Gravity.BOTTOM;
        overlay.addView(bottomBar, botLp);

        root.addView(overlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Up Next Card
        upNextCard = new LinearLayout(this);
        upNextCard.setOrientation(LinearLayout.VERTICAL);
        upNextCard.setPadding(dp(14), dp(12), dp(14), dp(12));
        GradientDrawable unBg = new GradientDrawable();
        unBg.setColor(-300935898);
        unBg.setCornerRadius(dp(16));
        unBg.setStroke(dp(1), -2005115649);
        upNextCard.setBackground(unBg);
        upNextCard.setVisibility(View.GONE);
        upNextCard.setElevation(dp(10));

        upNextLabel = new TextView(this);
        upNextLabel.setText("UP NEXT IN 5s");
        upNextLabel.setTextColor(-14494738);
        upNextLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f);
        upNextLabel.setTypeface(Typeface.DEFAULT_BOLD);
        upNextCard.addView(upNextLabel);

        upNextTitle = new TextView(this);
        upNextTitle.setTextColor(-1);
        upNextTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        upNextTitle.setTypeface(Typeface.DEFAULT_BOLD);
        upNextTitle.setMaxLines(2);
        upNextTitle.setEllipsize(TextUtils.TruncateAt.END);
        upNextTitle.setPadding(0, dp(3), 0, dp(10));
        upNextCard.addView(upNextTitle);

        LinearLayout unBtns = new LinearLayout(this);
        unBtns.setOrientation(LinearLayout.HORIZONTAL);
        unBtns.setGravity(Gravity.CENTER_VERTICAL);
        TextView playNow = makePill("▶ Play Now", -293839617, 1442840575, 11);
        playNow.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                hideUpNextCard();
                playNextInQueue(true);
            }
        });
        LinearLayout.LayoutParams pnLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pnLp.setMargins(0, 0, dp(8), 0);
        unBtns.addView(playNow, pnLp);
        TextView cancelBtn = makePill("Cancel", -1440863941, 872415231, 11);
        cancelBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                hideUpNextCard();
                showHud("Auto-Next Cancelled");
            }
        });
        unBtns.addView(cancelBtn);
        upNextCard.addView(unBtns);

        FrameLayout.LayoutParams unLp = new FrameLayout.LayoutParams(dp(250), ViewGroup.LayoutParams.WRAP_CONTENT);
        unLp.gravity = Gravity.BOTTOM | Gravity.END;
        unLp.setMargins(dp(16), dp(16), dp(16), dp(108));
        root.addView(upNextCard, unLp);

        setContentView(root);
    }

    private TextView makeDoubleTapBadge(String label) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextColor(-1);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setPadding(dp(16), dp(10), dp(16), dp(10));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(-1442049502);
        bg.setCornerRadius(dp(999));
        bg.setStroke(dp(1), 1428345838);
        tv.setBackground(bg);
        tv.setVisibility(View.GONE);
        tv.setAlpha(0f);
        return tv;
    }

    private void showDtBadge(boolean isLeft, int seconds) {
        if (isLeft) {
            dtLeftTotalSec += seconds;
            dtLeftBadge.setText("« -" + dtLeftTotalSec + "s");
            dtLeftBadge.setVisibility(View.VISIBLE);
            dtLeftBadge.animate().cancel();
            dtLeftBadge.animate().alpha(1f).setDuration(90L).start();
            handler.removeCallbacks(hideDtLeftTask);
            handler.postDelayed(hideDtLeftTask, 700L);
        } else {
            dtRightTotalSec += seconds;
            dtRightBadge.setText("+" + dtRightTotalSec + "s »");
            dtRightBadge.setVisibility(View.VISIBLE);
            dtRightBadge.animate().cancel();
            dtRightBadge.animate().alpha(1f).setDuration(90L).start();
            handler.removeCallbacks(hideDtRightTask);
            handler.postDelayed(hideDtRightTask, 700L);
        }
    }

    private void refreshMetadataAndQueueUi() {
        int size = PlaybackQueue.size();
        int idx = PlaybackQueue.getCurrentIndex();
        boolean multi = size > 1;
        boolean hasPrev = PlaybackQueue.hasPrev();
        boolean hasNext = PlaybackQueue.hasNext();
        if (titleTv != null) {
            titleTv.setText(videoTitle);
        }
        if (subTv != null) {
            subTv.setText(videoSubtitle);
            subTv.setVisibility((videoSubtitle == null || videoSubtitle.isEmpty()) ? View.GONE : View.VISIBLE);
        }
        if (liveBadge != null) {
            liveBadge.setVisibility(isLiveStream ? View.VISIBLE : View.GONE);
        }
        if (queuePill != null) {
            if (multi && idx >= 0) {
                queuePill.setText((idx + 1) + " / " + size);
                queuePill.setVisibility(View.VISIBLE);
            } else {
                queuePill.setVisibility(View.GONE);
            }
        }
        if (queueBtn != null) {
            queueBtn.setVisibility(multi ? View.VISIBLE : View.GONE);
            if (multi) {
                queueBtn.setText("☰ " + (idx + 1) + "/" + size);
            }
        }
        if (prevBtn != null) {
            prevBtn.setEnabled(hasPrev);
            prevBtn.setAlpha(hasPrev ? 1f : 0.3f);
        }
        if (nextBtn != null) {
            nextBtn.setEnabled(hasNext);
            nextBtn.setAlpha(hasNext ? 1f : 0.3f);
        }
        if (rewCenterBtn != null) {
            rewCenterBtn.setEnabled(!isLiveStream);
            rewCenterBtn.setAlpha(isLiveStream ? 0.3f : 1f);
        }
        if (fwdCenterBtn != null) {
            fwdCenterBtn.setEnabled(!isLiveStream);
            fwdCenterBtn.setAlpha(isLiveStream ? 0.3f : 1f);
        }
        if (seekBar != null) {
            seekBar.setEnabled(!isLiveStream);
            seekBar.setAlpha(isLiveStream ? 0.32f : 1f);
            seekBar.setProgress(0);
            seekBar.setSecondaryProgress(0);
        }
        if (currentTimeTv != null && totalTimeTv != null) {
            if (isLiveStream) {
                currentTimeTv.setText("● LIVE");
                currentTimeTv.setTextColor(-1096636);
                totalTimeTv.setText("STREAM");
                totalTimeTv.setTextColor(-219739);
            } else {
                currentTimeTv.setText("0:00");
                currentTimeTv.setTextColor(-1);
                totalTimeTv.setText(totalLengthMs > 0 ? formatMs(totalLengthMs) : "0:00");
                totalTimeTv.setTextColor(-3418655);
            }
        }
        if (autoNextBtn != null) {
            autoNextBtn.setVisibility((!multi || isLiveStream) ? View.GONE : View.VISIBLE);
            updateAutoNextButtonStyle();
        }
    }

    private void updateAutoNextButtonStyle() {
        if (autoNextBtn == null) {
            return;
        }
        autoNextBtn.setText(autoPlayNext ? "⏭✓" : "⏭");
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(999));
        bg.setColor(autoPlayNext ? -1441378717 : -1726604500);
        bg.setStroke(dp(1), autoPlayNext ? -1725770770 : 872415231);
        autoNextBtn.setBackground(bg);
    }

    private void toggleAutoNext() {
        autoPlayNext = !autoPlayNext;
        getSharedPreferences(PREFS_PLAYER, MODE_PRIVATE).edit().putBoolean(KEY_AUTO_NEXT, autoPlayNext).apply();
        updateAutoNextButtonStyle();
        showHud(autoPlayNext ? "Auto-Next: ON" : "Auto-Next: OFF");
    }

    private void updateDecodeButtonStyle() {
        if (decodeBtn == null) {
            return;
        }
        decodeBtn.setText(useSwDecode ? "SW" : "HW");
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(999));
        bg.setColor(useSwDecode ? -1441378717 : -1726604500);
        bg.setStroke(dp(1), useSwDecode ? -1725770770 : 872415231);
        decodeBtn.setBackground(bg);
    }

    private void toggleDecodeMode() {
        if (mediaPlayer == null) {
            return;
        }
        useSwDecode = !useSwDecode;
        getSharedPreferences(PREFS_PLAYER, MODE_PRIVATE).edit().putBoolean(KEY_SW_DECODE, useSwDecode).apply();
        updateDecodeButtonStyle();
        if (!isLiveStream) {
            long pos = 0L;
            try {
                pos = mediaPlayer.getTime();
            } catch (Throwable ignored) {
            }
            if (pos <= 0L && currentTimeMs > 0L) {
                pos = currentTimeMs;
            }
            if (pos > 0L) {
                resumeTimeMs = pos;
            }
        }
        showLoading(useSwDecode
                ? Lang.tr(this, "Switching to SW decode...", "SW डिकोडिंग चालू हो रही है...")
                : Lang.tr(this, "Switching to HW decode...", "HW डिकोडिंग चालू हो रही है..."));
        try {
            mediaPlayer.stop();
        } catch (Throwable ignored) {
        }
        playCurrentMedia();
        showHud(useSwDecode
                ? Lang.tr(this, "Decoder: SW (Software)", "डिकोडर: SW (सॉफ़्टवेयर)")
                : Lang.tr(this, "Decoder: HW (Hardware)", "डिकोडर: HW (हार्डवेयर)"));
    }

    private void updateTimeLabels() {
        if (isLiveStream || currentTimeTv == null || totalTimeTv == null) {
            return;
        }
        currentTimeTv.setText(formatMs(currentTimeMs));
        if (totalLengthMs > 0) {
            totalTimeTv.setText(showRemainingTime
                    ? ("-" + formatMs(Math.max(0L, totalLengthMs - currentTimeMs)))
                    : formatMs(totalLengthMs));
        }
    }

    private void playPreviousInQueue() {
        if (!PlaybackQueue.hasPrev()) {
            showHud(Lang.tr(this, "First item in queue", "प्लेलिस्ट का पहला आइटम"));
            return;
        }
        savePlaybackProgress();
        PlaybackQueue.QueueItem item = PlaybackQueue.movePrev();
        if (item != null) {
            switchToQueueItem(item, Lang.tr(this, "⏮ Previous", "⏮ पिछला"));
        }
    }

    private void playNextInQueue(boolean fromAutoNext) {
        if (!PlaybackQueue.hasNext()) {
            showHud(Lang.tr(this, "End of playlist", "प्लेलिस्ट समाप्त"));
            return;
        }
        if (!fromAutoNext) {
            savePlaybackProgress();
        }
        PlaybackQueue.QueueItem item = PlaybackQueue.moveNext();
        if (item != null) {
            switchToQueueItem(item, fromAutoNext ? Lang.tr(this, "▶ Up Next", "▶ अगला आ रहा है") : Lang.tr(this, "⏭ Next", "⏭ अगला"));
        }
    }

    private void jumpToQueueIndex(int index) {
        if (index == PlaybackQueue.getCurrentIndex()) {
            return;
        }
        savePlaybackProgress();
        PlaybackQueue.QueueItem item = PlaybackQueue.moveTo(index);
        if (item != null) {
            switchToQueueItem(item, Lang.tr(this, "▶ Playing", "▶ चल रहा है"));
        }
    }

    private void switchToQueueItem(PlaybackQueue.QueueItem item, String toastLabel) {
        hideUpNextCard();
        hasEnded = false;
        currentTimeMs = 0L;
        totalLengthMs = 0L;
        lastSaveTimeMs = 0L;
        isSeekingByUser = false;
        applyQueueItemFields(item);
        refreshMetadataAndQueueUi();
        showHud(toastLabel + "  (" + (PlaybackQueue.getCurrentIndex() + 1) + "/" + PlaybackQueue.size() + ")");
        showLoading(isLiveStream ? Lang.tr(this, "Tuning channel...", "चैनल ट्यून हो रहा है...") : Lang.tr(this, "Loading video...", "वीडियो लोड हो रहा है..."));
        if (mediaPlayer != null) {
            try {
                mediaPlayer.stop();
            } catch (Throwable ignored) {
            }
            playCurrentMedia();
        } else {
            initLibVlcAndPlay();
        }
        setControlsVisible(true);
    }

    private void showUpNextCard() {
        if (!PlaybackQueue.hasNext() || isLiveStream || isInPip) {
            return;
        }
        int nextIdx = PlaybackQueue.getCurrentIndex() + 1;
        List<PlaybackQueue.QueueItem> snapshot = PlaybackQueue.getItemsSnapshot();
        if (nextIdx < 0 || nextIdx >= snapshot.size()) {
            return;
        }
        upNextTitle.setText(snapshot.get(nextIdx).title);
        upNextCard.setVisibility(View.VISIBLE);
        upNextCard.setAlpha(0f);
        upNextCard.animate().alpha(1f).setDuration(220L).start();
        handler.removeCallbacks(upNextTickTask);
        if (autoPlayNext) {
            upNextCountdown = UP_NEXT_SECONDS;
            upNextLabel.setText("UP NEXT IN " + upNextCountdown + "s");
            handler.postDelayed(upNextTickTask, 1000L);
        } else {
            upNextLabel.setText("UP NEXT");
        }
    }

    private void hideUpNextCard() {
        handler.removeCallbacks(upNextTickTask);
        if (upNextCard != null) {
            upNextCard.setVisibility(View.GONE);
        }
    }

    private void openQueueDialog() {
        List<PlaybackQueue.QueueItem> items = PlaybackQueue.getItemsSnapshot();
        if (items.isEmpty() || !isAlive()) {
            return;
        }
        handler.removeCallbacks(autoHideTask);
        int cur = PlaybackQueue.getCurrentIndex();
        String[] labels = new String[items.size()];
        for (int i = 0; i < items.size(); i++) {
            PlaybackQueue.QueueItem it = items.get(i);
            labels[i] = (i == cur ? "▶ " : (i + 1) + ". ") + it.title + (it.isLive ? " [LIVE]" : "");
        }
        darkDialog()
                .setTitle(Lang.tr(this, "Playlist Queue", "प्लेलिस्ट कतार") + " (" + (cur + 1) + " / " + items.size() + ")")
                .setItems(labels, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        jumpToQueueIndex(which);
                        scheduleAutoHide();
                    }
                })
                .setNegativeButton(Lang.tr(this, "Close", "बंद करें"), new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        scheduleAutoHide();
                    }
                })
                .setOnCancelListener(new DialogInterface.OnCancelListener() {
                    @Override
                    public void onCancel(DialogInterface dialog) {
                        scheduleAutoHide();
                    }
                })
                .show();
    }

    private void initLibVlcAndPlay() {
        showLoading(isLiveStream
                ? Lang.tr(this, "Tuning channel...", "चैनल ट्यून हो रहा है...")
                : Lang.tr(this, "Buffering stream...", "स्ट्रीम बफ़र हो रही है..."));
        ArrayList<String> opts = new ArrayList<>();
        opts.add(isLiveStream ? "--network-caching=2000" : "--network-caching=4000");
        opts.add("--file-caching=1500");
        opts.add("--http-reconnect");
        opts.add("--no-drop-late-frames");
        opts.add("--no-skip-frames");
        opts.add("--sub-margin=36");
        opts.add("--freetype-rel-fontsize=18");
        // Force OpenGL ES2 output (matches VLC for Android's "OpenGL ES2: Force on") to avoid
        // MediaCodec/android_display half-screen or top-left crop bugs on AV1/HEVC/10-bit/HyperOS.
        opts.add("--vout=gles2,none");
        if (!userAgent.isEmpty()) {
            opts.add("--http-user-agent=" + userAgent);
        }
        libVlc = new LibVLC(this, opts);
        mediaPlayer = new MediaPlayer(libVlc);
        try {
            mediaPlayer.setUseOrientationFromBounds(Boolean.TRUE);
        } catch (Throwable ignored) {
        }
        // Always render on SurfaceView centered at the video's original aspect ratio (no aspect cycling).
        mediaPlayer.attachViews(videoLayout, null, true, false);
        try {
            mediaPlayer.setAspectRatio(null);
            mediaPlayer.setScale(0f);
        } catch (Throwable ignored) {
        }
        mediaPlayer.setVideoScale(MediaPlayer.ScaleType.SURFACE_BEST_FIT);
        scheduleSurfaceUpdate();

        mediaPlayer.setEventListener(new MediaPlayer.EventListener() {
            @Override
            public void onEvent(MediaPlayer.Event event) {
                if (!isAlive() || mediaPlayer == null) {
                    return;
                }
                int type = event.type;
                if (type == MediaPlayer.Event.LengthChanged) {
                    totalLengthMs = event.getLengthChanged();
                    updateTimeLabels();
                    return;
                }
                switch (type) {
                    case MediaPlayer.Event.Opening:
                        hasEnded = false;
                        showLoading(isLiveStream
                                ? Lang.tr(PlayerActivity.this, "Connecting live...", "लाइव कनेक्ट हो रहा है...")
                                : Lang.tr(PlayerActivity.this, "Opening stream...", "स्ट्रीम खुल रही है..."));
                        break;
                    case MediaPlayer.Event.Buffering:
                        float buf = event.getBuffering();
                        if (seekBar != null && !isLiveStream) {
                            seekBar.setSecondaryProgress(Math.round(buf * 10f));
                        }
                        if (buf < 99.5f) {
                            showLoading(String.format(Locale.US, Lang.tr(PlayerActivity.this, "Buffering %.0f%%", "बफ़रिंग %.0f%%"), buf));
                        } else {
                            hideLoading();
                        }
                        break;
                    case MediaPlayer.Event.Playing:
                        hasEnded = false;
                        hideLoading();
                        playPauseBtn.setText("❚❚");
                        updatePipParams();
                        updateMediaNotification();
                        scheduleSurfaceUpdate();
                        totalLengthMs = mediaPlayer.getLength();
                        updateTimeLabels();
                        if (resumeTimeMs > 0 && !isLiveStream) {
                            long target = resumeTimeMs;
                            resumeTimeMs = 0L;
                            mediaPlayer.setTime(target, true);
                        }
                        if (speedIndex != 0) {
                            try {
                                mediaPlayer.setRate(SPEEDS[speedIndex]);
                            } catch (Throwable ignored) {
                            }
                        }
                        scheduleAutoHide();
                        break;
                    case MediaPlayer.Event.Paused:
                        playPauseBtn.setText("▶");
                        updatePipParams();
                        updateMediaNotification();
                        break;
                    case MediaPlayer.Event.EndReached:
                        hasEnded = true;
                        hideLoading();
                        if (!isLiveStream && totalLengthMs > 0) {
                            PlaybackStore.saveProgress(
                                    PlayerActivity.this, streamUrl, videoTitle, videoSubtitle,
                                    sourceType, mimeType, userAgent, referer, thumbnailUrl,
                                    totalLengthMs, totalLengthMs, false);
                        }
                        playPauseBtn.setText("↻");
                        setControlsVisible(true);
                        updateMediaNotification();
                        if (!isLiveStream && PlaybackQueue.hasNext()) {
                            showUpNextCard();
                        }
                        break;
                    case MediaPlayer.Event.EncounteredError:
                        hideLoading();
                        showStreamErrorDialog();
                        break;
                    case MediaPlayer.Event.Vout:
                        scheduleSurfaceUpdate();
                        break;
                    case MediaPlayer.Event.TimeChanged:
                        currentTimeMs = event.getTimeChanged();
                        if (!isLiveStream && !isSeekingByUser && totalLengthMs > 0) {
                            updateTimeLabels();
                            seekBar.setProgress((int) Math.max(0L, Math.min(1000L, (currentTimeMs * 1000L) / totalLengthMs)));
                        }
                        if (!isLiveStream && totalLengthMs > 0
                                && (System.currentTimeMillis() - lastSaveTimeMs) > 8000L) {
                            lastSaveTimeMs = System.currentTimeMillis();
                            savePlaybackProgress();
                        }
                        break;
                    default:
                        break;
                }
            }
        });
        startRendererDiscovery();
        playCurrentMedia();
    }

    private void closeLocalPfd() {
        if (localPfd != null) {
            try {
                localPfd.close();
            } catch (Throwable ignored) {
            }
            localPfd = null;
        }
    }

    private void savePlaybackProgress() {
        if (isLiveStream || mediaPlayer == null) {
            return;
        }
        long pos = mediaPlayer.getTime();
        long len = totalLengthMs > 0 ? totalLengthMs : mediaPlayer.getLength();
        if (pos <= 0 || len <= 0) {
            return;
        }
        PlaybackStore.saveProgress(
                this, streamUrl, videoTitle, videoSubtitle, sourceType, mimeType,
                userAgent, referer, thumbnailUrl, pos, len, false);
    }

    private void playCurrentMedia() {
        if (mediaPlayer == null || libVlc == null) {
            return;
        }
        if (!SecurityStore.isAllowedMediaScheme(streamUrl)) {
            Toast.makeText(this, Lang.tr(this, "Blocked unsupported stream URL", "असमर्थित स्ट्रीम URL ब्लॉक किया गया"), Toast.LENGTH_SHORT).show();
            return;
        }
        closeLocalPfd();
        Uri uri = Uri.parse(streamUrl);
        Media media = null;
        if ("content".equalsIgnoreCase(uri.getScheme())) {
            try {
                localPfd = getContentResolver().openFileDescriptor(uri, "r");
                if (localPfd != null && localPfd.getFileDescriptor() != null) {
                    media = new Media(libVlc, localPfd.getFileDescriptor());
                }
            } catch (Throwable ignored) {
            }
        }
        if (media == null) {
            media = new Media(libVlc, uri);
        }
        if (currentRenderer == null) {
            media.setHWDecoderEnabled(!useSwDecode, false);
        }
        media.addOption(isLiveStream ? ":network-caching=2000" : ":network-caching=4000");
        media.addOption(":http-reconnect");
        if (!userAgent.isEmpty()) {
            media.addOption(":http-user-agent=" + userAgent);
        }
        if (!referer.isEmpty()) {
            media.addOption(":http-referrer=" + referer);
        }
        mediaPlayer.setMedia(media);
        media.release();
        mediaPlayer.play();
    }

    private void showLoading(String label) {
        if (loadingBox != null) {
            bufferingLabel.setText(label);
            loadingBox.setVisibility(View.VISIBLE);
        }
    }

    private void hideLoading() {
        if (loadingBox != null) {
            loadingBox.setVisibility(View.GONE);
        }
    }

    private void showHud(String text) {
        showHudWithBar(text, -1);
    }

    private void showHudWithBar(String text, int progress) {
        if (hudContainer == null || hudBadge == null) {
            return;
        }
        hudBadge.setText(text);
        if (hudBar != null) {
            if (progress >= 0) {
                hudBar.setVisibility(View.VISIBLE);
                hudBar.setProgress(Math.max(0, Math.min(100, progress)));
            } else {
                hudBar.setVisibility(View.GONE);
            }
        }
        hudContainer.animate().cancel();
        hudContainer.setVisibility(View.VISIBLE);
        hudContainer.animate().alpha(1f).setDuration(100L).setListener(null).start();
        handler.removeCallbacks(hideHudTask);
        handler.postDelayed(hideHudTask, 1100L);
    }

    private void setLocked(boolean locked) {
        isLocked = locked;
        if (locked) {
            setControlsVisible(false);
            unlockFloatingBtn.setVisibility(View.VISIBLE);
            unlockFloatingBtn.setAlpha(1f);
            handler.removeCallbacks(hideUnlockTask);
            handler.postDelayed(hideUnlockTask, 2200L);
            showHud("🔒 Screen Locked");
        } else {
            unlockFloatingBtn.setVisibility(View.GONE);
            setControlsVisible(true);
            showHud("🔓 Screen Unlocked");
        }
        updatePipParams();
    }

    private void toggleUnlockButton() {
        if (unlockFloatingBtn.getVisibility() != View.VISIBLE) {
            unlockFloatingBtn.setVisibility(View.VISIBLE);
            unlockFloatingBtn.animate().alpha(1f).setDuration(120L).start();
            handler.removeCallbacks(hideUnlockTask);
            handler.postDelayed(hideUnlockTask, 2400L);
            return;
        }
        handler.removeCallbacks(hideUnlockTask);
        unlockFloatingBtn.animate().alpha(0f).setDuration(150L).withEndAction(new Runnable() {
            @Override
            public void run() {
                if (isLocked && unlockFloatingBtn != null) {
                    unlockFloatingBtn.setVisibility(View.GONE);
                }
            }
        }).start();
    }

    private boolean handlePlayerTouch(View view, MotionEvent event) {
        int width = Math.max(1, view.getWidth());
        int height = Math.max(1, view.getHeight());
        if (scaleDetector != null) {
            scaleDetector.onTouchEvent(event);
            if (scaleDetector.isInProgress()) {
                wasScaling = true;
                handler.removeCallbacks(singleTapTask);
                activeGesture = GESTURE_NONE;
                pendingSeekTargetMs = -1L;
                return true;
            }
        }
        if (wasScaling) {
            if (event.getActionMasked() == MotionEvent.ACTION_UP
                    || event.getActionMasked() == MotionEvent.ACTION_CANCEL) {
                wasScaling = false;
                activeGesture = GESTURE_NONE;
                pendingSeekTargetMs = -1L;
            }
            return true;
        }
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            downX = event.getX();
            downY = event.getY();
            activeGesture = GESTURE_NONE;
            pendingSeekTargetMs = -1L;
            WindowManager.LayoutParams lp = getWindow().getAttributes();
            startBrightness = lp.screenBrightness >= 0f ? lp.screenBrightness : 0.5f;
            if (audioManager != null) {
                maxVolume = Math.max(1, audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
                startVolume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC);
            }
            seekStartMs = currentTimeMs;
            return true;
        }
        if (action == MotionEvent.ACTION_MOVE) {
            if (isLocked || event.getPointerCount() > 1) {
                return true;
            }
            float dx = event.getX() - downX;
            float dy = event.getY() - downY;
            if (activeGesture == GESTURE_NONE) {
                if (Math.abs(dx) > touchSlop && Math.abs(dx) > Math.abs(dy) * 1.25f) {
                    if (!isLiveStream && totalLengthMs > 0) {
                        activeGesture = GESTURE_SEEK;
                        handler.removeCallbacks(singleTapTask);
                    }
                } else if (Math.abs(dy) > touchSlop && Math.abs(dy) > Math.abs(dx) * 1.25f) {
                    activeGesture = downX < width * 0.5f ? GESTURE_BRIGHTNESS : GESTURE_VOLUME;
                    handler.removeCallbacks(singleTapTask);
                }
            }
            if (activeGesture == GESTURE_SEEK && totalLengthMs > 0) {
                long target = Math.max(0L, Math.min(totalLengthMs, seekStartMs + (long) ((dx / width) * 120000f)));
                pendingSeekTargetMs = target;
                long delta = target - seekStartMs;
                String sign = delta >= 0 ? "+" : "-";
                showHudWithBar(
                        formatMs(target) + "  (" + sign + formatMs(Math.abs(delta)) + ")",
                        (int) Math.max(0L, Math.min(100L, (target * 100L) / totalLengthMs)));
            } else if (activeGesture == GESTURE_BRIGHTNESS) {
                float nextB = Math.max(0.01f, Math.min(1f, startBrightness + (-dy / (height * 0.65f))));
                WindowManager.LayoutParams lp = getWindow().getAttributes();
                lp.screenBrightness = nextB;
                getWindow().setAttributes(lp);
                int pct = Math.round(nextB * 100f);
                showHudWithBar(String.format(Locale.US, "☀ Brightness %d%%", pct), pct);
            } else if (activeGesture == GESTURE_VOLUME && audioManager != null) {
                float frac = -dy / (height * 0.65f);
                int vol = Math.max(0, Math.min(maxVolume, Math.round(startVolume + frac * maxVolume)));
                audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, vol, 0);
                int pct = Math.round((vol / (float) maxVolume) * 100f);
                showHudWithBar(String.format(Locale.US, "🔊 Volume %d%%", pct), pct);
            }
            return true;
        }
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            if (activeGesture == GESTURE_SEEK && pendingSeekTargetMs >= 0 && mediaPlayer != null) {
                hasEnded = false;
                hideUpNextCard();
                showLoading(Lang.tr(this, "Seeking...", "आगे-पीछे किया जा रहा है..."));
                mediaPlayer.setTime(pendingSeekTargetMs, true);
                pendingSeekTargetMs = -1L;
                activeGesture = GESTURE_NONE;
                return true;
            }
            if (activeGesture != GESTURE_NONE) {
                activeGesture = GESTURE_NONE;
                return true;
            }
            long now = System.currentTimeMillis();
            if (isLocked || (now - lastTapTime) >= 280L) {
                lastTapTime = now;
                lastTapX = event.getX();
                handler.removeCallbacks(singleTapTask);
                handler.postDelayed(singleTapTask, 260L);
            } else {
                float zone = width * 0.35f;
                if (Math.abs(event.getX() - lastTapX) < zone) {
                    handler.removeCallbacks(singleTapTask);
                    lastTapTime = 0L;
                    if (!isLiveStream && event.getX() < zone) {
                        seekBy(-10000L);
                        showDtBadge(true, 10);
                    } else if (!isLiveStream && event.getX() > width * 0.65f) {
                        seekBy(10000L);
                        showDtBadge(false, 10);
                    } else {
                        boolean nowPlaying = togglePlayPause();
                        showHud(nowPlaying ? "▶ Playing" : "❚❚ Paused");
                    }
                } else {
                    lastTapTime = now;
                    lastTapX = event.getX();
                    handler.removeCallbacks(singleTapTask);
                    handler.postDelayed(singleTapTask, 260L);
                }
            }
            return true;
        }
        return false;
    }

    private void openAudioMenu() {
        if (mediaPlayer == null || !isAlive()) {
            return;
        }
        handler.removeCallbacks(autoHideTask);
        MediaPlayer.TrackDescription[] tracks = mediaPlayer.getAudioTracks();
        int currentTrack = mediaPlayer.getAudioTrack();
        ArrayList<String> labels = new ArrayList<>();
        final ArrayList<Runnable> actions = new ArrayList<>();
        if (tracks != null) {
            for (final MediaPlayer.TrackDescription td : tracks) {
                labels.add((td.id == currentTrack ? "✓ " : "   ") + td.name);
                actions.add(new Runnable() {
                    @Override
                    public void run() {
                        if (mediaPlayer != null) {
                            mediaPlayer.setAudioTrack(td.id);
                            showHud("Audio: " + td.name);
                        }
                    }
                });
            }
        }
        labels.add("📁 Choose Audio File (Phone Storage)");
        actions.add(new Runnable() {
            @Override
            public void run() {
                pickLocalFile(REQ_PICK_AUDIO, "audio/*");
            }
        });
        if ("telegram".equals(sourceType)) {
            labels.add("✈ Choose Audio from Telegram Chat");
            actions.add(new Runnable() {
                @Override
                public void run() {
                    openTelegramExtrasPicker("audio");
                }
            });
        }
        long delayMs = mediaPlayer.getAudioDelay() / 1000L;
        labels.add("⏱ Audio Delay: -50ms (Now " + delayMs + "ms)");
        actions.add(new Runnable() {
            @Override
            public void run() {
                if (mediaPlayer != null) {
                    long next = mediaPlayer.getAudioDelay() - 50000L;
                    mediaPlayer.setAudioDelay(next);
                    showHud("Audio Delay: " + (next / 1000L) + "ms");
                }
            }
        });
        labels.add("⏱ Audio Delay: +50ms (Now " + delayMs + "ms)");
        actions.add(new Runnable() {
            @Override
            public void run() {
                if (mediaPlayer != null) {
                    long next = mediaPlayer.getAudioDelay() + 50000L;
                    mediaPlayer.setAudioDelay(next);
                    showHud("Audio Delay: " + (next / 1000L) + "ms");
                }
            }
        });
        if (delayMs != 0L) {
            labels.add("↺ Reset Audio Delay (0ms)");
            actions.add(new Runnable() {
                @Override
                public void run() {
                    if (mediaPlayer != null) {
                        mediaPlayer.setAudioDelay(0L);
                        showHud("Audio Delay: 0ms");
                    }
                }
            });
        }
        darkDialog()
                .setTitle(Lang.tr(this, "Audio Track & Options", "ऑडियो ट्रैक और विकल्प"))
                .setItems(labels.toArray(new String[0]), new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        actions.get(which).run();
                        scheduleAutoHide();
                    }
                })
                .setNegativeButton(Lang.tr(this, "Close", "बंद करें"), new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        scheduleAutoHide();
                    }
                })
                .setOnCancelListener(new DialogInterface.OnCancelListener() {
                    @Override
                    public void onCancel(DialogInterface dialog) {
                        scheduleAutoHide();
                    }
                })
                .show();
    }

    private void openSubtitleMenu() {
        if (mediaPlayer == null || !isAlive()) {
            return;
        }
        handler.removeCallbacks(autoHideTask);
        MediaPlayer.TrackDescription[] tracks = mediaPlayer.getSpuTracks();
        int currentTrack = mediaPlayer.getSpuTrack();
        ArrayList<String> labels = new ArrayList<>();
        final ArrayList<Runnable> actions = new ArrayList<>();
        boolean hasDisable = false;
        if (tracks != null) {
            for (final MediaPlayer.TrackDescription td : tracks) {
                if (td.id == -1) {
                    hasDisable = true;
                }
                labels.add((td.id == currentTrack ? "✓ " : "   ") + td.name);
                actions.add(new Runnable() {
                    @Override
                    public void run() {
                        if (mediaPlayer != null) {
                            mediaPlayer.setSpuTrack(td.id);
                            showHud("Subtitle: " + td.name);
                        }
                    }
                });
            }
        }
        if (!hasDisable) {
            labels.add(0, (currentTrack == -1 ? "✓ " : "   ") + "Disable Subtitles");
            actions.add(0, new Runnable() {
                @Override
                public void run() {
                    if (mediaPlayer != null) {
                        mediaPlayer.setSpuTrack(-1);
                        showHud("Subtitles Off");
                    }
                }
            });
        }
        labels.add("📁 Choose Caption File (.srt / .ass / .vtt)");
        actions.add(new Runnable() {
            @Override
            public void run() {
                pickLocalFile(REQ_PICK_SUBTITLE, "*/*");
            }
        });
        if ("telegram".equals(sourceType)) {
            labels.add("✈ Choose Caption from Telegram Chat");
            actions.add(new Runnable() {
                @Override
                public void run() {
                    openTelegramExtrasPicker("subtitle");
                }
            });
        }
        long delayMs = mediaPlayer.getSpuDelay() / 1000L;
        labels.add("⏱ Subtitle Delay: -100ms (Now " + delayMs + "ms)");
        actions.add(new Runnable() {
            @Override
            public void run() {
                if (mediaPlayer != null) {
                    long next = mediaPlayer.getSpuDelay() - 100000L;
                    mediaPlayer.setSpuDelay(next);
                    showHud("Sub Delay: " + (next / 1000L) + "ms");
                }
            }
        });
        labels.add("⏱ Subtitle Delay: +100ms (Now " + delayMs + "ms)");
        actions.add(new Runnable() {
            @Override
            public void run() {
                if (mediaPlayer != null) {
                    long next = mediaPlayer.getSpuDelay() + 100000L;
                    mediaPlayer.setSpuDelay(next);
                    showHud("Sub Delay: " + (next / 1000L) + "ms");
                }
            }
        });
        if (delayMs != 0L) {
            labels.add("↺ Reset Subtitle Delay (0ms)");
            actions.add(new Runnable() {
                @Override
                public void run() {
                    if (mediaPlayer != null) {
                        mediaPlayer.setSpuDelay(0L);
                        showHud("Sub Delay: 0ms");
                    }
                }
            });
        }
        darkDialog()
                .setTitle(Lang.tr(this, "Subtitles / Captions", "सबटाइटल / कैप्शन"))
                .setItems(labels.toArray(new String[0]), new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        actions.get(which).run();
                        scheduleAutoHide();
                    }
                })
                .setNegativeButton(Lang.tr(this, "Close", "बंद करें"), new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        scheduleAutoHide();
                    }
                })
                .setOnCancelListener(new DialogInterface.OnCancelListener() {
                    @Override
                    public void onCancel(DialogInterface dialog) {
                        scheduleAutoHide();
                    }
                })
                .show();
    }

    private void pickLocalFile(int requestCode, String mime) {
        try {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType(mime);
            startActivityForResult(intent, requestCode);
        } catch (Throwable ignored) {
            Toast.makeText(this, Lang.tr(this, "Cannot open file picker", "फ़ाइल पिकर नहीं खुल सका"), Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null || mediaPlayer == null) {
            return;
        }
        final Uri uri = data.getData();
        final boolean isSub = requestCode == REQ_PICK_SUBTITLE;
        boolean isAudio = requestCode == REQ_PICK_AUDIO;
        if (!isSub && !isAudio) {
            return;
        }
        showHud(isSub ? Lang.tr(this, "Loading caption...", "कैप्शन लोड हो रहा है...") : Lang.tr(this, "Loading audio...", "ऑडियो लोड हो रहा है..."));
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    String name = queryFileName(uri);
                    if (name == null || name.isEmpty()) {
                        name = isSub ? "external_sub.srt" : "external_audio.mp3";
                    }
                    final String finalName = name;
                    final Uri localUri = Uri.fromFile(copyContentUriToTemp(uri, finalName));
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (!isAlive() || mediaPlayer == null) {
                                return;
                            }
                            int type = isSub ? IMedia.Slave.Type.Subtitle : IMedia.Slave.Type.Audio;
                            boolean ok = mediaPlayer.addSlave(type, localUri, true);
                            if (ok) {
                                showHud((isSub ? Lang.tr(PlayerActivity.this, "Caption: ", "कैप्शन: ") : Lang.tr(PlayerActivity.this, "Audio: ", "ऑडियो: ")) + finalName);
                            } else {
                                Toast.makeText(PlayerActivity.this,
                                        Lang.tr(PlayerActivity.this, "Could not attach file: ", "फ़ाइल जोड़ी नहीं जा सकी: ") + finalName, Toast.LENGTH_SHORT).show();
                            }
                        }
                    });
                } catch (final Exception e) {
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (isAlive()) {
                                Toast.makeText(PlayerActivity.this,
                                        Lang.tr(PlayerActivity.this, "File load failed: ", "फ़ाइल लोड विफल: ") + e.getMessage(), Toast.LENGTH_LONG).show();
                            }
                        }
                    });
                }
            }
        }).start();
    }

    private String queryFileName(Uri uri) {
        Cursor cursor = null;
        try {
            cursor = getContentResolver().query(uri, null, null, null, null);
            if (cursor != null && cursor.moveToFirst()) {
                int idx = cursor.getColumnIndex("_display_name");
                if (idx >= 0) {
                    String name = cursor.getString(idx);
                    if (name != null) {
                        return name;
                    }
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (cursor != null) {
                try {
                    cursor.close();
                } catch (Throwable ignored) {
                }
            }
        }
        return uri.getLastPathSegment();
    }

    private File copyContentUriToTemp(Uri uri, String rawName) throws Exception {
        File dir = new File(getCacheDir(), "vlc_extras");
        if (!dir.exists()) {
            dir.mkdirs();
        }
        File out = new File(dir, System.currentTimeMillis() + "_" + rawName.replaceAll("[^a-zA-Z0-9._-]", "_"));
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            if (in == null) {
                throw new Exception("Cannot read selected file");
            }
            try (FileOutputStream fos = new FileOutputStream(out)) {
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0) {
                    fos.write(buf, 0, n);
                }
            }
        }
        return out;
    }

    private void openTelegramExtrasPicker(final String kind) {
        Toast.makeText(this,
                Lang.tr(this,
                        "Checking Telegram chat for " + kind + " files...",
                        "Telegram चैट में " + ("subtitle".equals(kind) ? "सबटाइटल" : "ऑडियो") + " फ़ाइलें खोजी जा रही हैं..."),
                Toast.LENGTH_SHORT).show();
        new Thread(new Runnable() {
            @Override
            public void run() {
                HttpURLConnection conn = null;
                BufferedReader reader = null;
                try {
                    String urlStr = serverBaseUrl + "/api/user/extras?chatId="
                            + URLEncoder.encode(tgChatId, "UTF-8") + "&kind="
                            + URLEncoder.encode(kind, "UTF-8");
                    if (!SecurityStore.isHttpOrHttps(urlStr)) {
                        throw new Exception("Invalid Telegram server URL");
                    }
                    conn = (HttpURLConnection) new URL(urlStr).openConnection();
                    conn.setConnectTimeout(10000);
                    conn.setReadTimeout(15000);
                    if (authToken != null && !authToken.isEmpty()) {
                        conn.setRequestProperty("x-access-token", authToken);
                    }
                    int code = conn.getResponseCode();
                    InputStream stream = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
                    StringBuilder sb = new StringBuilder();
                    if (stream != null) {
                        reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8));
                        String line;
                        while ((line = reader.readLine()) != null) {
                            sb.append(line);
                        }
                    }
                    String body = sb.toString();
                    if (code >= 400) {
                        String msg = "HTTP " + code;
                        if (!body.isEmpty()) {
                            try {
                                msg = new JSONObject(body).optString("error", msg);
                            } catch (Throwable ignored) {
                            }
                        }
                        throw new Exception(msg);
                    }
                    final JSONArray items = new JSONObject(body).optJSONArray("items");
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (!isAlive()) {
                                return;
                            }
                            if (items == null || items.length() == 0) {
                                Toast.makeText(PlayerActivity.this,
                                        Lang.tr(PlayerActivity.this,
                                                "No " + kind + " files found in this chat.",
                                                "इस चैट में कोई " + ("subtitle".equals(kind) ? "सबटाइटल" : "ऑडियो") + " फ़ाइल नहीं मिली।"),
                                        Toast.LENGTH_LONG).show();
                                return;
                            }
                            showTelegramExtrasList(kind, items);
                        }
                    });
                } catch (final Exception e) {
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (isAlive()) {
                                Toast.makeText(PlayerActivity.this,
                                        "Error: " + e.getMessage(), Toast.LENGTH_LONG).show();
                            }
                        }
                    });
                } finally {
                    if (reader != null) {
                        try {
                            reader.close();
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
        }).start();
    }

    private void showTelegramExtrasList(final String kind, final JSONArray items) {
        if (!isAlive()) {
            return;
        }
        String[] labels = new String[items.length()];
        for (int i = 0; i < items.length(); i++) {
            JSONObject it = items.optJSONObject(i);
            if (it == null) {
                labels[i] = "File";
                continue;
            }
            labels[i] = it.optString("fileName", "File") + " (" + it.optString("sizeFormatted", "") + ")";
        }
        darkDialog()
                .setTitle(Lang.tr(this,
                        "Select Telegram " + ("subtitle".equals(kind) ? "Caption" : "Audio"),
                        "Telegram " + ("subtitle".equals(kind) ? "कैप्शन" : "ऑडियो") + " चुनें"))
                .setItems(labels, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        JSONObject it = items.optJSONObject(which);
                        if (it == null || mediaPlayer == null) {
                            return;
                        }
                        String url = it.optString("streamUrl", "");
                        String name = it.optString("fileName", "extra");
                        if (url.isEmpty() || !SecurityStore.isHttpOrHttps(url)) {
                            return;
                        }
                        if ("audio".equals(kind)) {
                            boolean ok = mediaPlayer.addSlave(IMedia.Slave.Type.Audio, Uri.parse(url), true);
                            showHud(ok ? (Lang.tr(PlayerActivity.this, "Audio: ", "ऑडियो: ") + name) : Lang.tr(PlayerActivity.this, "Audio attach failed", "ऑडियो जोड़ा नहीं जा सका"));
                        } else {
                            downloadAndAttachTelegramSubtitle(url, name);
                        }
                    }
                })
                .setNegativeButton(Lang.tr(this, "Cancel", "रद्द करें"), new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        scheduleAutoHide();
                    }
                })
                .setOnCancelListener(new DialogInterface.OnCancelListener() {
                    @Override
                    public void onCancel(DialogInterface dialog) {
                        scheduleAutoHide();
                    }
                })
                .show();
    }

    private void downloadAndAttachTelegramSubtitle(final String urlStr, final String fileName) {
        showHud("Loading caption...");
        new Thread(new Runnable() {
            @Override
            public void run() {
                HttpURLConnection conn = null;
                InputStream in = null;
                File outFile = null;
                try {
                    if (!SecurityStore.isHttpOrHttps(urlStr)) {
                        throw new Exception("Invalid caption URL");
                    }
                    File dir = new File(getCacheDir(), "vlc_extras");
                    if (!dir.exists()) {
                        dir.mkdirs();
                    }
                    outFile = new File(dir, System.currentTimeMillis() + "_"
                            + fileName.replaceAll("[^a-zA-Z0-9._-]", "_"));
                    conn = (HttpURLConnection) new URL(urlStr).openConnection();
                    conn.setConnectTimeout(10000);
                    conn.setReadTimeout(15000);
                    if (authToken != null && !authToken.isEmpty()) {
                        conn.setRequestProperty("x-access-token", authToken);
                    }
                    int code = conn.getResponseCode();
                    if (code < 200 || code >= 300) {
                        throw new Exception("Caption HTTP " + code);
                    }
                    in = conn.getInputStream();
                    try (FileOutputStream fos = new FileOutputStream(outFile)) {
                        byte[] buf = new byte[16384];
                        int total = 0;
                        int n;
                        while ((n = in.read(buf)) > 0) {
                            total += n;
                            if (total > MAX_SUBTITLE_BYTES) {
                                throw new Exception("Caption file exceeds 10 MB limit");
                            }
                            fos.write(buf, 0, n);
                        }
                    }
                    final File readyFile = outFile;
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (!isAlive() || mediaPlayer == null) {
                                return;
                            }
                            boolean ok = mediaPlayer.addSlave(
                                    IMedia.Slave.Type.Subtitle, Uri.fromFile(readyFile), true);
                            showHud(ok ? ("Caption: " + fileName) : "Caption attach failed");
                        }
                    });
                } catch (final Exception e) {
                    if (outFile != null) {
                        try {
                            outFile.delete();
                        } catch (Throwable ignored) {
                        }
                    }
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (isAlive()) {
                                Toast.makeText(PlayerActivity.this,
                                        Lang.tr(PlayerActivity.this, "Caption download failed: ", "कैप्शन डाउनलोड विफल: ") + e.getMessage(), Toast.LENGTH_LONG).show();
                            }
                        }
                    });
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
        }).start();
    }

    /**
     * Toggles play/pause and returns the deterministic intended playing state.
     */
    private boolean togglePlayPause() {
        if (mediaPlayer == null) {
            return false;
        }
        if (hasEnded) {
            hasEnded = false;
            hideUpNextCard();
            playCurrentMedia();
            playPauseBtn.setText("❚❚");
            return true;
        }
        if (mediaPlayer.isPlaying()) {
            mediaPlayer.pause();
            playPauseBtn.setText("▶");
            return false;
        }
        mediaPlayer.play();
        playPauseBtn.setText("❚❚");
        return true;
    }

    private void seekBy(long deltaMs) {
        if (mediaPlayer == null || isLiveStream || totalLengthMs <= 0) {
            return;
        }
        long target = Math.max(0L, Math.min(totalLengthMs, currentTimeMs + deltaMs));
        hasEnded = false;
        hideUpNextCard();
        showLoading(Lang.tr(this, "Seeking...", "आगे-पीछे किया जा रहा है..."));
        mediaPlayer.setTime(target, true);
    }

    private void cycleSpeed() {
        if (mediaPlayer == null) {
            return;
        }
        speedIndex = (speedIndex + 1) % SPEEDS.length;
        float speed = SPEEDS[speedIndex];
        mediaPlayer.setRate(speed);
        String label = (speed == Math.floor(speed))
                ? String.format(Locale.US, "%.1f×", speed)
                : (speed + "×");
        if (speedBtn != null) {
            speedBtn.setText(label);
        }
        showHud("Speed: " + label);
    }

    private void toggleOrientation() {
        if (getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE) {
            setRequestedOrientation(1);
        } else {
            setRequestedOrientation(6);
        }
    }

    private void initScaleDetector() {
        scaleDetector = new ScaleGestureDetector(this, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScaleBegin(ScaleGestureDetector detector) {
                if (isLocked) {
                    return false;
                }
                wasScaling = true;
                lastFocusX = detector.getFocusX();
                lastFocusY = detector.getFocusY();
                handler.removeCallbacks(singleTapTask);
                return true;
            }

            @Override
            public boolean onScale(ScaleGestureDetector detector) {
                if (isLocked) {
                    return false;
                }
                float factor = detector.getScaleFactor();
                float next = userZoom * factor;
                if (next < 1.03f && factor < 1f) {
                    next = 1f;
                }
                userZoom = Math.max(MIN_ZOOM, Math.min(MAX_ZOOM, next));
                float fx = detector.getFocusX();
                float fy = detector.getFocusY();
                if (userZoom <= 1.001f) {
                    userZoom = MIN_ZOOM;
                    panX = 0f;
                    panY = 0f;
                } else {
                    panX += (fx - lastFocusX);
                    panY += (fy - lastFocusY);
                    clampPan();
                }
                lastFocusX = fx;
                lastFocusY = fy;
                applyZoom();
                int pct = Math.round(((userZoom - 1f) / 2f) * 100f);
                showHudWithBar("Zoom " + Math.round(userZoom * 100f) + "%", pct);
                return true;
            }

            @Override
            public void onScaleEnd(ScaleGestureDetector detector) {
                if (!isLocked) {
                    int pct = Math.round(((userZoom - 1f) / 2f) * 100f);
                    showHudWithBar("Zoom " + Math.round(userZoom * 100f) + "%", pct);
                }
            }
        });
    }

    private void clampPan() {
        if (videoLayout == null) {
            return;
        }
        float maxX = Math.max(0f, videoLayout.getWidth() * (userZoom - 1f) * 0.5f);
        float maxY = Math.max(0f, videoLayout.getHeight() * (userZoom - 1f) * 0.5f);
        panX = Math.max(-maxX, Math.min(maxX, panX));
        panY = Math.max(-maxY, Math.min(maxY, panY));
    }

    private void resetZoom(boolean showFeedback) {
        userZoom = MIN_ZOOM;
        panX = 0f;
        panY = 0f;
        if (videoLayout != null && videoLayout.getWidth() > 0 && videoLayout.getHeight() > 0) {
            videoLayout.setPivotX(videoLayout.getWidth() * 0.5f);
            videoLayout.setPivotY(videoLayout.getHeight() * 0.5f);
        }
        applyZoom();
        if (showFeedback) {
            showHud("Zoom 100%");
        }
    }

    private void applyZoom() {
        if (videoLayout == null) {
            return;
        }
        if (videoLayout.getWidth() > 0 && videoLayout.getHeight() > 0) {
            videoLayout.setPivotX(videoLayout.getWidth() * 0.5f);
            videoLayout.setPivotY(videoLayout.getHeight() * 0.5f);
        }
        videoLayout.setScaleX(userZoom);
        videoLayout.setScaleY(userZoom);
        videoLayout.setTranslationX(panX);
        videoLayout.setTranslationY(panY);
    }

    private void toggleMute() {
        isMuted = !isMuted;
        if (mediaPlayer != null) {
            try {
                mediaPlayer.setVolume(isMuted ? 0 : 100);
            } catch (Throwable ignored) {
            }
        }
        if (muteBtn != null) {
            muteBtn.setText(isMuted ? "🔇" : "🔊");
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp(999));
            bg.setColor(isMuted ? -1434510051 : -1726604500);
            bg.setStroke(dp(1), isMuted ? -1997585340 : 872415231);
            muteBtn.setBackground(bg);
        }
        showHud(isMuted ? "🔇 Muted" : "🔊 Sound On");
    }

    private void toggleBackgroundPlay() {
        bgPlayEnabled = !bgPlayEnabled;
        getSharedPreferences(PREFS_PLAYER, MODE_PRIVATE).edit().putBoolean(KEY_BG_PLAY, bgPlayEnabled).apply();
        updateBgPlayUi();
        updatePipParams();
        updateMediaNotification();
        showHud(bgPlayEnabled
                ? Lang.tr(this, "🎧 Background Play: ON", "🎧 बैकग्राउंड प्ले: चालू")
                : Lang.tr(this, "🎧 Background Play: OFF", "🎧 बैकग्राउंड प्ले: बंद"));
        if (bgPlayEnabled) {
            Toast.makeText(this,
                    Lang.tr(this, "Background play ON: audio keeps playing when you leave the app", "बैकग्राउंड प्ले चालू: ऐप बंद करने पर भी ऑडियो चलता रहेगा"),
                    Toast.LENGTH_SHORT).show();
        } else if (!isCurrentlyInPip()) {
            MediaPlaybackService.stopServiceSafe(this);
        }
    }

    private void updateBgPlayUi() {
        if (bgPlayBtn == null) {
            return;
        }
        bgPlayBtn.setText("🎧");
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(999));
        bg.setColor(bgPlayEnabled ? -1441378717 : -1726604500);
        bg.setStroke(dp(1), bgPlayEnabled ? -1725770770 : 872415231);
        bgPlayBtn.setBackground(bg);
    }

    private void openEqualizerDialog() {
        if (!isAlive()) {
            return;
        }
        handler.removeCallbacks(autoHideTask);
        try {
            final Equalizer eq = getOrCreateEqualizer();
            if (eq == null) {
                Toast.makeText(this, Lang.tr(this, "Equalizer is not available on this device", "इस डिवाइस पर इक्वलाइज़र उपलब्ध नहीं है"), Toast.LENGTH_SHORT).show();
                return;
            }
            final short numBands = eq.getNumberOfBands();
            final short minLevel = eq.getBandLevelRange()[0];
            final short maxLevel = eq.getBandLevelRange()[1];
            short numPresets = eq.getNumberOfPresets();

            LinearLayout container = new LinearLayout(this);
            container.setOrientation(LinearLayout.VERTICAL);
            container.setPadding(dp(16), dp(10), dp(16), dp(6));
            container.setBackgroundColor(-15723482);

            TextView hint = new TextView(this);
            hint.setText(Lang.tr(this, "Choose a preset or adjust the bands", "प्रीसेट चुनें या बैंड समायोजित करें"));
            hint.setTextColor(-3418655);
            hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            container.addView(hint);

            final TextView presetTv = new TextView(this);
            presetTv.setTextColor(-1);
            presetTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
            presetTv.setTypeface(Typeface.DEFAULT_BOLD);
            presetTv.setPadding(0, dp(10), 0, dp(6));
            container.addView(presetTv);

            final LinearLayout presetRow = new LinearLayout(this);
            presetRow.setOrientation(LinearLayout.HORIZONTAL);
            HorizontalScrollView presetScroll = new HorizontalScrollView(this);
            presetScroll.setHorizontalScrollBarEnabled(false);
            presetScroll.addView(presetRow);
            container.addView(presetScroll);

            final LinearLayout bandsCol = new LinearLayout(this);
            bandsCol.setOrientation(LinearLayout.VERTICAL);
            bandsCol.setPadding(0, dp(10), 0, 0);
            container.addView(bandsCol);

            final Runnable rebuildBands = new Runnable() {
                @Override
                public void run() {
                    bandsCol.removeAllViews();
                    for (short b = 0; b < numBands; b++) {
                        final short band = b;
                        LinearLayout row = new LinearLayout(PlayerActivity.this);
                        row.setOrientation(LinearLayout.VERTICAL);
                        row.setPadding(0, dp(6), 0, dp(6));
                        int hz = eq.getCenterFreq(band) / 1000;
                        final String freqLabel = hz >= 1000
                                ? String.format(Locale.US, "%.1f kHz", hz / 1000f)
                                : (hz + " Hz");
                        final TextView labelTv = new TextView(PlayerActivity.this);
                        labelTv.setTextColor(-1906448);
                        labelTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
                        row.addView(labelTv);
                        SeekBar sb = new SeekBar(PlayerActivity.this);
                        sb.setMax(maxLevel - minLevel);
                        sb.setProgress(eq.getBandLevel(band) - minLevel);
                        final Runnable refreshLabel = new Runnable() {
                            @Override
                            public void run() {
                                int db = eq.getBandLevel(band) / 100;
                                labelTv.setText(freqLabel + "   " + (db >= 0 ? "+" : "") + db + " dB");
                            }
                        };
                        refreshLabel.run();
                        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                            @Override
                            public void onStartTrackingTouch(SeekBar s) {
                            }

                            @Override
                            public void onStopTrackingTouch(SeekBar s) {
                            }

                            @Override
                            public void onProgressChanged(SeekBar s, int progress, boolean fromUser) {
                                if (fromUser) {
                                    try {
                                        eq.setBandLevel(band, (short) (minLevel + progress));
                                        refreshLabel.run();
                                    } catch (Throwable ignored) {
                                    }
                                }
                            }
                        });
                        row.addView(sb);
                        bandsCol.addView(row);
                    }
                    try {
                        presetTv.setText("Preset: " + eq.getPresetName(eq.getCurrentPreset()));
                    } catch (Throwable ignored) {
                        presetTv.setText("Preset: Custom");
                    }
                }
            };

            for (short p = 0; p < numPresets; p++) {
                final short preset = p;
                String pName;
                try {
                    pName = eq.getPresetName(preset);
                } catch (Throwable ignored) {
                    pName = "Preset " + preset;
                }
                TextView pill = makePill(pName, -1441128395, 872415231, 11);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.setMargins(0, 0, dp(8), 0);
                pill.setLayoutParams(lp);
                pill.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        try {
                            eq.usePreset(preset);
                            rebuildBands.run();
                            stylePresetRow(presetRow, preset);
                        } catch (Throwable ignored) {
                        }
                    }
                });
                presetRow.addView(pill);
            }
            stylePresetRow(presetRow, eq.getCurrentPreset());
            rebuildBands.run();

            ScrollView sv = new ScrollView(this);
            sv.addView(container);
            darkDialog()
                    .setTitle(Lang.tr(this, "🎚 Equalizer", "🎚 इक्वलाइज़र"))
                    .setView(sv)
                    .setPositiveButton(Lang.tr(this, "Done", "पूर्ण"), new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface dialog, int which) {
                            scheduleAutoHide();
                        }
                    })
                    .setNeutralButton(Lang.tr(this, "Reset Flat", "रीसेट करें"), new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface dialog, int which) {
                            for (short b = 0; b < numBands; b++) {
                                try {
                                    eq.setBandLevel(b, (short) 0);
                                } catch (Throwable ignored) {
                                }
                            }
                            scheduleAutoHide();
                        }
                    })
                    .setOnCancelListener(new DialogInterface.OnCancelListener() {
                        @Override
                        public void onCancel(DialogInterface dialog) {
                            scheduleAutoHide();
                        }
                    })
                    .show();
        } catch (Throwable t) {
            Toast.makeText(this, Lang.tr(this, "Equalizer error: ", "इक्वलाइज़र त्रुटि: ") + t.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void stylePresetRow(LinearLayout row, short activePreset) {
        for (int i = 0; i < row.getChildCount(); i++) {
            boolean active = i == activePreset;
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp(999));
            bg.setColor(active ? -293839617 : -1441128395);
            bg.setStroke(dp(1), active ? -1440558098 : 872415231);
            row.getChildAt(i).setBackground(bg);
        }
    }

    private Equalizer getOrCreateEqualizer() {
        try {
            if (equalizer != null) {
                return equalizer;
            }
            equalizer = new Equalizer(0, 0);
            equalizer.setEnabled(true);
            return equalizer;
        } catch (Throwable ignored) {
            equalizer = null;
            return null;
        }
    }

    private void releaseEqualizer() {
        try {
            if (equalizer != null) {
                equalizer.release();
            }
        } catch (Throwable ignored) {
        }
        equalizer = null;
    }

    private void setControlsVisible(boolean visible) {
        controlsVisible = visible;
        overlayContainer.animate().cancel();
        if (visible) {
            overlayContainer.setVisibility(View.VISIBLE);
            overlayContainer.animate().alpha(1f).setDuration(180L).setListener(null).start();
            scheduleAutoHide();
        } else {
            handler.removeCallbacks(autoHideTask);
            overlayContainer.animate().alpha(0f).setDuration(200L)
                    .setListener(new AnimatorListenerAdapter() {
                        @Override
                        public void onAnimationEnd(Animator animation) {
                            if (!controlsVisible && overlayContainer != null) {
                                overlayContainer.setVisibility(View.GONE);
                            }
                        }
                    }).start();
        }
    }

    private void scheduleAutoHide() {
        handler.removeCallbacks(autoHideTask);
        handler.postDelayed(autoHideTask, 3800L);
    }

    private void showStreamErrorDialog() {
        if (!isAlive()) {
            return;
        }
        if (currentRenderer != null) {
            final String name = currentRenderer.displayName != null ? currentRenderer.displayName : "Chromecast";
            darkDialog()
                    .setTitle(Lang.tr(this, "Cast Stream Error", "कास्ट स्ट्रीम त्रुटि"))
                    .setMessage(Lang.tr(this,
                            "Could not play stream on " + name + ". Phone and TV must be on the same Wi-Fi. Play back on this phone or retry?",
                            name + " पर स्ट्रीम नहीं चल सकी। फ़ोन और टीवी एक ही Wi-Fi पर होने चाहिए। फ़ोन पर वापस चलाएँ या पुनः प्रयास करें?"))
                    .setPositiveButton(Lang.tr(this, "Play on Phone", "फ़ोन पर चलाएँ"), new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface dialog, int which) {
                            castTo(null);
                        }
                    })
                    .setNeutralButton(Lang.tr(this, "Retry Cast", "पुनः कास्ट करें"), new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface dialog, int which) {
                            if (mediaPlayer != null && libVlc != null) {
                                showLoading(Lang.tr(PlayerActivity.this, "Connecting to ", "कनेक्ट हो रहा है: ") + name + "...");
                                playCurrentMedia();
                            }
                        }
                    })
                    .setNegativeButton(Lang.tr(this, "Close", "बंद करें"), new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface dialog, int which) {
                            finish();
                        }
                    })
                    .show();
            return;
        }
        AlertDialog.Builder b = darkDialog()
                .setTitle(Lang.tr(this, "Stream Interrupted", "स्ट्रीम बाधित हुई"))
                .setMessage(Lang.tr(this,
                        "Could not load the video stream. Retry or open in an external VLC app?",
                        "वीडियो स्ट्रीम लोड नहीं हो सकी। पुनः प्रयास करें या बाहरी VLC ऐप में खोलें?"))
                .setPositiveButton(Lang.tr(this, "Retry", "पुनः प्रयास"), new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        if (mediaPlayer != null && libVlc != null) {
                            playCurrentMedia();
                        }
                    }
                })
                .setNegativeButton(Lang.tr(this, "Close", "बंद करें"), new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        finish();
                    }
                });
        if (PlaybackQueue.hasNext()) {
            b.setNeutralButton(Lang.tr(this, "Skip to Next", "अगले पर जाएँ"), new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface dialog, int which) {
                    playNextInQueue(false);
                }
            });
        } else {
            b.setNeutralButton(Lang.tr(this, "Open External VLC", "बाहरी VLC खोलें"), new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface dialog, int which) {
                    openInExternalPlayer();
                }
            });
        }
        b.show();
    }

    private void openInExternalPlayer() {
        if (!SecurityStore.isAllowedMediaScheme(streamUrl)) {
            Toast.makeText(this, Lang.tr(this, "Unsupported stream URL", "असमर्थित स्ट्रीम URL"), Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            if (mediaPlayer != null && mediaPlayer.isPlaying()) {
                mediaPlayer.pause();
            }
            String safeMime = (mimeType != null && (mimeType.startsWith("video/") || mimeType.startsWith("audio/")))
                    ? mimeType
                    : "video/*";
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(Uri.parse(streamUrl), safeMime);
            intent.putExtra("title", videoTitle);
            startActivity(Intent.createChooser(intent, Lang.tr(this, "Stream with External Player", "बाहरी प्लेयर में चलाएँ")));
        } catch (Exception ignored) {
            Toast.makeText(this, Lang.tr(this, "No external video player found", "कोई बाहरी वीडियो प्लेयर नहीं मिला"), Toast.LENGTH_LONG).show();
        }
    }

    private String formatMs(long ms) {
        long sec = Math.max(0L, ms / 1000L);
        long h = sec / 3600L;
        long m = (sec % 3600L) / 60L;
        long s = sec % 60L;
        if (h > 0) {
            return String.format(Locale.US, "%d:%02d:%02d", h, m, s);
        }
        return String.format(Locale.US, "%d:%02d", m, s);
    }

    private void forceCenterChildren(ViewGroup vg) {
        if (vg == null) {
            return;
        }
        for (int i = 0; i < vg.getChildCount(); i++) {
            View child = vg.getChildAt(i);
            if (child == null) {
                continue;
            }
            ViewGroup.LayoutParams lp = child.getLayoutParams();
            if (lp instanceof FrameLayout.LayoutParams) {
                FrameLayout.LayoutParams flp = (FrameLayout.LayoutParams) lp;
                if (flp.gravity != Gravity.CENTER) {
                    flp.gravity = Gravity.CENTER;
                    child.setLayoutParams(flp);
                }
            }
            if (child instanceof ViewGroup) {
                forceCenterChildren((ViewGroup) child);
            }
        }
    }

    private void scheduleSurfaceUpdate() {
        if (videoLayout == null) {
            return;
        }
        handler.removeCallbacks(updateSurfaceTask);
        videoLayout.post(updateSurfaceTask);
        handler.postDelayed(updateSurfaceTask, 220L);
        handler.postDelayed(updateSurfaceTask, 500L);
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        applyImmersiveUi();
        if (userZoom > 1.01f) {
            resetZoom(false);
        }
        scheduleSurfaceUpdate();
    }

    private Rational computePipAspectRatio() {
        try {
            if (mediaPlayer != null) {
                IMedia.VideoTrack vt = mediaPlayer.getCurrentVideoTrack();
                if (vt != null && vt.width > 0 && vt.height > 0) {
                    float w = vt.width;
                    float h = vt.height;
                    if (vt.sarNum > 0 && vt.sarDen > 0) {
                        w *= vt.sarNum / (float) vt.sarDen;
                    }
                    float ratio = w / h;
                    if (ratio < 0.45f) {
                        return new Rational(9, 20);
                    }
                    if (ratio > 2.35f) {
                        return new Rational(21, 9);
                    }
                    return new Rational(Math.max(1, Math.round(ratio * 100f)), 100);
                }
            }
        } catch (Throwable ignored) {
        }
        return new Rational(16, 9);
    }

    private PictureInPictureParams buildPipParams(boolean playing) {
        PictureInPictureParams.Builder builder =
                new PictureInPictureParams.Builder().setAspectRatio(computePipAspectRatio());
        try {
            if (videoLayout != null && videoLayout.getWidth() > 0 && videoLayout.getHeight() > 0) {
                Rect rect = new Rect();
                if (videoLayout.getGlobalVisibleRect(rect) && !rect.isEmpty()) {
                    builder.setSourceRectHint(rect);
                }
            }
        } catch (Throwable ignored) {
        }
        if (Build.VERSION.SDK_INT >= 26) {
            try {
                int piFlags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
                ArrayList<RemoteAction> actions = new ArrayList<>();
                actions.add(new RemoteAction(
                        Icon.createWithResource(this, R.drawable.ic_pip_bg),
                        "Audio BG", "Background audio",
                        PendingIntent.getBroadcast(this, 101, new Intent(ACTION_PIP_BG).setPackage(getPackageName()), piFlags)));
                int ppIcon = playing ? R.drawable.ic_pip_pause : R.drawable.ic_pip_play;
                String ppLabel = playing ? "Pause" : "Play";
                actions.add(new RemoteAction(
                        Icon.createWithResource(this, ppIcon),
                        ppLabel, ppLabel,
                        PendingIntent.getBroadcast(this, 102, new Intent(ACTION_PIP_TOGGLE).setPackage(getPackageName()), piFlags)));
                actions.add(new RemoteAction(
                        Icon.createWithResource(this, R.drawable.ic_pip_next),
                        "Next", "Next",
                        PendingIntent.getBroadcast(this, 103, new Intent(ACTION_PIP_NEXT).setPackage(getPackageName()), piFlags)));
                builder.setActions(actions);
            } catch (Throwable ignored) {
            }
        }
        if (Build.VERSION.SDK_INT >= 31) {
            try {
                builder.setAutoEnterEnabled(playing && !isLocked && currentRenderer == null);
                builder.setSeamlessResizeEnabled(true);
            } catch (Throwable ignored) {
            }
        }
        return builder.build();
    }

    private void registerPipReceiverAndSession() {
        try {
            if (!pipReceiverRegistered) {
                IntentFilter filter = new IntentFilter();
                filter.addAction(ACTION_PIP_TOGGLE);
                filter.addAction(ACTION_PIP_NEXT);
                filter.addAction(ACTION_PIP_BG);
                if (Build.VERSION.SDK_INT >= 33) {
                    registerReceiver(pipActionReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
                } else {
                    registerReceiver(pipActionReceiver, filter);
                }
                pipReceiverRegistered = true;
            }
        } catch (Throwable ignored) {
        }
        try {
            if (mediaSession == null) {
                mediaSession = new MediaSession(this, "StreamXMedia");
                mediaSession.setCallback(new MediaSession.Callback() {
                    @Override
                    public void onPlay() {
                        if (mediaPlayer != null && !mediaPlayer.isPlaying()) {
                            togglePlayPause();
                        }
                        updateMediaNotification();
                    }

                    @Override
                    public void onPause() {
                        if (mediaPlayer != null && mediaPlayer.isPlaying()) {
                            togglePlayPause();
                        }
                        updateMediaNotification();
                    }

                    @Override
                    public void onSkipToNext() {
                        if (PlaybackQueue.hasNext()) {
                            playNextInQueue(false);
                        }
                        updateMediaNotification();
                    }

                    @Override
                    public void onSkipToPrevious() {
                        if (PlaybackQueue.hasPrev()) {
                            playPreviousInQueue();
                        }
                        updateMediaNotification();
                    }

                    @Override
                    public void onSeekTo(long pos) {
                        if (mediaPlayer != null && !isLiveStream && totalLengthMs > 0) {
                            mediaPlayer.setTime(Math.max(0L, Math.min(totalLengthMs, pos)), true);
                        }
                        updateMediaNotification();
                    }

                    @Override
                    public void onStop() {
                        savePlaybackProgress();
                        if (mediaPlayer != null && mediaPlayer.isPlaying()) {
                            mediaPlayer.pause();
                        }
                        MediaPlaybackService.stopServiceSafe(PlayerActivity.this);
                        updateMediaNotification();
                    }
                });
                mediaSession.setActive(true);
                MediaPlaybackService.setSessionToken(mediaSession.getSessionToken());
            }
        } catch (Throwable ignored) {
        }
        MediaPlaybackService.ensureChannel(this);
    }

    private void updateMediaNotification() {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm == null || !isAlive()) {
                return;
            }
            boolean playing = mediaPlayer != null && mediaPlayer.isPlaying();
            if (mediaSession != null) {
                mediaSession.setPlaybackState(new PlaybackState.Builder()
                        .setActions(MEDIA_SESSION_ACTIONS)
                        .setState(
                                playing ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED,
                                Math.max(0L, currentTimeMs),
                                playing ? 1f : 0f)
                        .build());
                mediaSession.setMetadata(new MediaMetadata.Builder()
                        .putString(MediaMetadata.METADATA_KEY_TITLE, videoTitle != null ? videoTitle : "StreamX")
                        .putString(MediaMetadata.METADATA_KEY_ARTIST,
                                (videoSubtitle == null || videoSubtitle.isEmpty()) ? "StreamX Player" : videoSubtitle)
                        .putLong(MediaMetadata.METADATA_KEY_DURATION, Math.max(0L, totalLengthMs))
                        .build());
                MediaPlaybackService.setSessionToken(mediaSession.getSessionToken());
            }
            if ((bgPlayEnabled || isCurrentlyInPip()) && playing) {
                MediaPlaybackService.startOrUpdate(this, videoTitle, videoSubtitle, true);
                return;
            }
            if (Build.VERSION.SDK_INT < 26) {
                return;
            }
            nm.notify(
                    MediaPlaybackService.NOTIF_ID,
                    MediaPlaybackService.buildNotification(
                            this, videoTitle, videoSubtitle, playing,
                            mediaSession != null ? mediaSession.getSessionToken() : null));
        } catch (Throwable ignored) {
        }
    }

    private void cancelMediaNotification() {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) {
                nm.cancel(MediaPlaybackService.NOTIF_ID);
            }
        } catch (Throwable ignored) {
        }
    }

    private void updatePipParams() {
        if (Build.VERSION.SDK_INT < 26 || !isAlive()) {
            return;
        }
        try {
            setPictureInPictureParams(buildPipParams(mediaPlayer != null && mediaPlayer.isPlaying()));
        } catch (Throwable ignored) {
        }
    }

    private void enterPipMode() {
        if (Build.VERSION.SDK_INT < 26) {
            return;
        }
        try {
            shouldResumeAfterPipEnter = mediaPlayer != null && mediaPlayer.isPlaying();
            isEnteringPip = true;
            handler.removeCallbacks(clearEnteringPipTask);
            handler.postDelayed(clearEnteringPipTask, 1500L);
            if (userZoom > 1.01f) {
                resetZoom(false);
            }
            setControlsVisible(false);
            hideUpNextCard();
            if (hudContainer != null) {
                hudContainer.setVisibility(View.GONE);
            }
            if (!enterPictureInPictureMode(buildPipParams(shouldResumeAfterPipEnter))) {
                isEnteringPip = false;
                shouldResumeAfterPipEnter = false;
                handler.removeCallbacks(clearEnteringPipTask);
            }
        } catch (Throwable ignored) {
            isEnteringPip = false;
            shouldResumeAfterPipEnter = false;
            handler.removeCallbacks(clearEnteringPipTask);
            Toast.makeText(this, Lang.tr(this, "PiP mode unavailable on this device", "इस डिवाइस पर PiP मोड उपलब्ध नहीं है"), Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    public void onPictureInPictureModeChanged(boolean isInPictureInPictureMode, Configuration newConfig) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig);
        isInPip = isInPictureInPictureMode;
        isEnteringPip = false;
        handler.removeCallbacks(clearEnteringPipTask);
        if (isInPictureInPictureMode) {
            setControlsVisible(false);
            hideUpNextCard();
            if (unlockFloatingBtn != null) {
                unlockFloatingBtn.setVisibility(View.GONE);
            }
            if (hudContainer != null) {
                hudContainer.setVisibility(View.GONE);
            }
            handler.removeCallbacks(autoHideTask);
            if ((shouldResumeAfterPipEnter || wasPlayingBeforePause)
                    && mediaPlayer != null && !mediaPlayer.isPlaying()) {
                try {
                    mediaPlayer.play();
                } catch (Throwable ignored) {
                }
            }
            if (mediaPlayer != null && mediaPlayer.isPlaying()) {
                MediaPlaybackService.startOrUpdate(this, videoTitle, videoSubtitle, true);
            }
            shouldResumeAfterPipEnter = false;
            wasPlayingBeforePause = false;
        } else {
            shouldResumeAfterPipEnter = false;
            wasPlayingBeforePause = false;
            applyImmersiveUi();
            setControlsVisible(true);
            scheduleAutoHide();
            updatePipParams();
        }
        if (userZoom > 1.01f) {
            resetZoom(false);
        }
        scheduleSurfaceUpdate();
    }

    @Override
    protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        if (Build.VERSION.SDK_INT < 31 && Build.VERSION.SDK_INT >= 26
                && !isInPip && !isEnteringPip && mediaPlayer != null && mediaPlayer.isPlaying()
                && !isLocked && currentRenderer == null) {
            enterPipMode();
        }
    }

    private boolean isCurrentlyInPip() {
        if (isInPip || isEnteringPip) {
            return true;
        }
        try {
            return isInPictureInPictureMode();
        } catch (Throwable ignored) {
            return false;
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        savePlaybackProgress();
        handler.removeCallbacks(autoHideTask);
        boolean playing = mediaPlayer != null && mediaPlayer.isPlaying();
        wasPlayingBeforePause = playing;
        if ((bgPlayEnabled || isCurrentlyInPip()) && playing) {
            MediaPlaybackService.startOrUpdate(this, videoTitle, videoSubtitle, true);
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (isCurrentlyInPip() || bgPlayEnabled || currentRenderer != null
                || mediaPlayer == null || !mediaPlayer.isPlaying()) {
            return;
        }
        long pos = mediaPlayer.getTime();
        if (pos > 0) {
            resumeTimeMs = pos;
        }
        mediaPlayer.pause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (isCurrentlyInPip()) {
            return;
        }
        applyImmersiveUi();
        updatePipParams();
    }

    @Override
    protected void onDestroy() {
        savePlaybackProgress();
        handler.removeCallbacksAndMessages(null);
        dismissCastDialog();
        MediaPlaybackService.setSessionToken(null);
        MediaPlaybackService.stopServiceSafe(this);
        cancelMediaNotification();
        try {
            if (pipReceiverRegistered) {
                unregisterReceiver(pipActionReceiver);
                pipReceiverRegistered = false;
            }
        } catch (Throwable ignored) {
        }
        try {
            if (mediaSession != null) {
                mediaSession.setActive(false);
                mediaSession.release();
                mediaSession = null;
            }
        } catch (Throwable ignored) {
        }
        releaseEqualizer();
        if (mediaPlayer != null) {
            try {
                mediaPlayer.stop();
            } catch (Throwable ignored) {
            }
            try {
                mediaPlayer.setRenderer(null);
            } catch (Throwable ignored) {
            }
            mediaPlayer.detachViews();
            mediaPlayer.release();
            mediaPlayer = null;
        }
        closeLocalPfd();
        stopRendererDiscovery(true);
        if (libVlc != null) {
            libVlc.release();
            libVlc = null;
        }
        cleanupTempExtras();
        super.onDestroy();
    }

    private void startRendererDiscovery() {
        if (libVlc == null) {
            return;
        }
        try {
            if (multicastLock == null) {
                WifiManager wm = (WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
                if (wm != null) {
                    multicastLock = wm.createMulticastLock("streamx-mdns");
                    multicastLock.setReferenceCounted(false);
                }
            }
            if (multicastLock != null && !multicastLock.isHeld()) {
                multicastLock.acquire();
            }
        } catch (Exception ignored) {
        }
        if (rendererDiscoverer != null) {
            return;
        }
        try {
            RendererDiscoverer.Description[] list = RendererDiscoverer.list(libVlc);
            if (list == null || list.length == 0) {
                return;
            }
            String chosen = list[0].name;
            for (RendererDiscoverer.Description d : list) {
                if ("microdns_renderer".equals(d.name)) {
                    chosen = d.name;
                    break;
                }
            }
            rendererDiscoverer = new RendererDiscoverer(libVlc, chosen);
            rendererDiscoverer.setEventListener(new RendererDiscoverer.EventListener() {
                @Override
                public void onEvent(RendererDiscoverer.Event event) {
                    final RendererItem item = event.getItem();
                    if (item == null || item.name == null) {
                        return;
                    }
                    if (event.type == RendererDiscoverer.Event.ItemAdded) {
                        item.retain();
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                try {
                                    if (!isAlive()) {
                                        item.release();
                                        return;
                                    }
                                    for (RendererItem existing : renderers) {
                                        if (item.name.equals(existing.name)) {
                                            item.release();
                                            return;
                                        }
                                    }
                                    renderers.add(item);
                                    refreshCastDialog();
                                } catch (Throwable ignored) {
                                }
                            }
                        });
                    } else if (event.type == RendererDiscoverer.Event.ItemDeleted) {
                        final String name = item.name;
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                for (int i = 0; i < renderers.size(); i++) {
                                    RendererItem r = renderers.get(i);
                                    if (name.equals(r.name)) {
                                        boolean wasCurrent = (r == currentRenderer);
                                        renderers.remove(i);
                                        if (wasCurrent) {
                                            currentRenderer = null;
                                            updateCastButton();
                                            if (mediaPlayer != null) {
                                                long pos = mediaPlayer.getTime();
                                                if (pos > 0) {
                                                    resumeTimeMs = pos;
                                                }
                                                try {
                                                    mediaPlayer.stop();
                                                    mediaPlayer.setRenderer(null);
                                                    mediaPlayer.updateVideoSurfaces();
                                                    playCurrentMedia();
                                                } catch (Throwable ignored) {
                                                }
                                            }
                                            if (isAlive()) {
                                                Toast.makeText(PlayerActivity.this,
                                                        Lang.tr(PlayerActivity.this,
                                                                "Cast device disconnected — resuming on phone",
                                                                "कास्ट डिवाइस डिस्कनेक्ट हो गया — फ़ोन पर वापस चल रहा है"),
                                                        Toast.LENGTH_SHORT).show();
                                            }
                                        }
                                        try {
                                            r.release();
                                        } catch (Throwable ignored) {
                                        }
                                        refreshCastDialog();
                                        return;
                                    }
                                }
                            }
                        });
                    }
                }
            });
            rendererDiscoverer.start();
        } catch (Throwable ignored) {
            rendererDiscoverer = null;
        }
    }

    private void restartRendererDiscovery() {
        stopRendererDiscovery(false);
        startRendererDiscovery();
        refreshCastDialog();
        Toast.makeText(this,
                Lang.tr(this, "Scanning for Chromecast devices...", "Chromecast डिवाइस खोजे जा रहे हैं..."),
                Toast.LENGTH_SHORT).show();
    }

    private void stopRendererDiscovery(boolean releaseAll) {
        try {
            if (rendererDiscoverer != null) {
                rendererDiscoverer.stop();
                rendererDiscoverer.setEventListener(null);
                rendererDiscoverer.release();
                rendererDiscoverer = null;
            }
        } catch (Throwable ignored) {
        }
        if (releaseAll) {
            for (RendererItem r : renderers) {
                try {
                    r.release();
                } catch (Throwable ignored) {
                }
            }
            renderers.clear();
            currentRenderer = null;
            try {
                if (multicastLock != null && multicastLock.isHeld()) {
                    multicastLock.release();
                }
            } catch (Throwable ignored) {
            }
        } else {
            for (int i = renderers.size() - 1; i >= 0; i--) {
                RendererItem r = renderers.get(i);
                if (r != currentRenderer) {
                    renderers.remove(i);
                    try {
                        r.release();
                    } catch (Throwable ignored) {
                    }
                }
            }
        }
    }

    private void dismissCastDialog() {
        if (castDialog != null) {
            try {
                if (castDialog.isShowing()) {
                    castDialog.dismiss();
                }
            } catch (Throwable ignored) {
            }
            castDialog = null;
            castDialogAdapter = null;
            castDialogItems.clear();
        }
    }

    private void refreshCastDialog() {
        if (castDialog == null || !castDialog.isShowing() || castDialogAdapter == null) {
            return;
        }
        castDialogItems.clear();
        castDialogAdapter.clear();
        castDialogAdapter.add(Lang.tr(this, "📱 This phone", "📱 यह फ़ोन") + (currentRenderer == null ? "   ✓" : ""));
        for (RendererItem r : renderers) {
            castDialogItems.add(r);
            String label = (r.displayName == null || r.displayName.isEmpty()) ? r.name : r.displayName;
            castDialogAdapter.add("📺 " + label + (r == currentRenderer ? "   ✓" : ""));
        }
        castDialog.setTitle(castDialogItems.isEmpty()
                ? Lang.tr(this, "Searching for Chromecast... (same Wi-Fi)", "Chromecast खोज रहे हैं... (एक ही Wi-Fi)")
                : Lang.tr(this, "Cast to", "कास्ट करें"));
        castDialogAdapter.notifyDataSetChanged();
    }

    private void showCastDialog() {
        if (!isAlive()) {
            return;
        }
        dismissCastDialog();
        startRendererDiscovery();
        castDialogAdapter = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, new ArrayList<String>());
        castDialog = darkDialog()
                .setTitle(renderers.isEmpty()
                        ? Lang.tr(this, "Searching for Chromecast... (same Wi-Fi)", "Chromecast खोज रहे हैं... (एक ही Wi-Fi)")
                        : Lang.tr(this, "Cast to", "कास्ट करें"))
                .setAdapter(castDialogAdapter, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        if (which == 0) {
                            castTo(null);
                            return;
                        }
                        int idx = which - 1;
                        if (idx >= 0 && idx < castDialogItems.size()) {
                            castTo(castDialogItems.get(idx));
                        }
                    }
                })
                .setNeutralButton(Lang.tr(this, "Refresh", "रीफ़्रेश"), new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        restartRendererDiscovery();
                        showCastDialog();
                    }
                })
                .setNegativeButton(Lang.tr(this, "Close", "बंद करें"), new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        scheduleAutoHide();
                    }
                })
                .setOnCancelListener(new DialogInterface.OnCancelListener() {
                    @Override
                    public void onCancel(DialogInterface dialog) {
                        scheduleAutoHide();
                    }
                })
                .setOnDismissListener(new DialogInterface.OnDismissListener() {
                    @Override
                    public void onDismiss(DialogInterface dialog) {
                        castDialog = null;
                        castDialogAdapter = null;
                        castDialogItems.clear();
                    }
                })
                .create();
        castDialog.show();
        refreshCastDialog();
    }

    private void castTo(RendererItem item) {
        if (mediaPlayer == null || libVlc == null || item == currentRenderer) {
            return;
        }
        long pos = mediaPlayer.getTime();
        if (pos > 0) {
            resumeTimeMs = pos;
        }
        String label = (item == null || item.displayName == null) ? "Chromecast" : item.displayName;
        showLoading(item == null
                ? Lang.tr(this, "Returning to phone...", "फ़ोन पर वापस लौट रहे हैं...")
                : (Lang.tr(this, "Connecting to ", "कनेक्ट हो रहा है: ") + label + "..."));
        try {
            mediaPlayer.stop();
            mediaPlayer.setRenderer(item);
            currentRenderer = item;
            updateCastButton();
            if (item == null) {
                mediaPlayer.updateVideoSurfaces();
            }
            playCurrentMedia();
        } catch (Throwable ignored) {
            currentRenderer = null;
            updateCastButton();
            try {
                mediaPlayer.setRenderer(null);
                mediaPlayer.updateVideoSurfaces();
                playCurrentMedia();
            } catch (Throwable ignored2) {
            }
            Toast.makeText(this,
                    Lang.tr(this, "Cast failed — resuming on phone", "कास्ट विफल — फ़ोन पर वापस चल रहा है"),
                    Toast.LENGTH_SHORT).show();
        }
    }

    private void updateCastButton() {
        if (castBtn == null) {
            return;
        }
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(999));
        if (currentRenderer == null) {
            bg.setColor(-1726604500);
            bg.setStroke(dp(1), 872415231);
            castBtn.setText("📡 Cast");
        } else {
            bg.setColor(-299707410);
            bg.setStroke(dp(1), -1996488705);
            String label = currentRenderer.displayName != null ? currentRenderer.displayName : "TV";
            if (label.length() > 10) {
                label = label.substring(0, 10) + "…";
            }
            castBtn.setText("📡 " + label);
        }
        castBtn.setBackground(bg);
    }

    private void cleanupTempExtras() {
        try {
            File dir = new File(getCacheDir(), "vlc_extras");
            if (dir.exists() && dir.isDirectory()) {
                File[] files = dir.listFiles();
                if (files != null) {
                    for (File f : files) {
                        f.delete();
                    }
                }
            }
        } catch (Exception ignored) {
        }
    }
}
