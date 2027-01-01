package com.antigem.streamx;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.media.session.MediaSession;
import android.os.Build;
import android.os.IBinder;

public class MediaPlaybackService extends Service {
    public static final String CHANNEL_ID = "streamx_media";
    public static final int NOTIF_ID = 7401;
    public static final String ACTION_UPDATE = "com.antigem.streamx.MEDIA_SVC_UPDATE";
    public static final String ACTION_STOP = "com.antigem.streamx.MEDIA_SVC_STOP";
    public static final String ACTION_PIP_BG = "com.antigem.streamx.PIP_BG";
    public static final String ACTION_PIP_NEXT = "com.antigem.streamx.PIP_NEXT";
    public static final String ACTION_PIP_TOGGLE = "com.antigem.streamx.PIP_TOGGLE";

    private static final String EXTRA_TITLE = "title";
    private static final String EXTRA_SUBTITLE = "subtitle";
    private static final String EXTRA_PLAYING = "playing";

    private static volatile MediaSession.Token activeSessionToken = null;

    public static void setSessionToken(MediaSession.Token token) {
        activeSessionToken = token;
    }

    public static void startOrUpdate(Context context, String title, String subtitle, boolean playing) {
        if (context == null) {
            return;
        }
        try {
            Intent intent = new Intent(context, MediaPlaybackService.class);
            intent.setAction(ACTION_UPDATE);
            intent.putExtra(EXTRA_TITLE, title != null ? title : "StreamX");
            intent.putExtra(EXTRA_SUBTITLE, subtitle != null ? subtitle : "");
            intent.putExtra(EXTRA_PLAYING, playing);
            if (Build.VERSION.SDK_INT >= 26) {
                context.startForegroundService(intent);
            } else {
                context.startService(intent);
            }
        } catch (Throwable ignored) {
        }
    }

    public static void stopServiceSafe(Context context) {
        if (context == null) {
            return;
        }
        try {
            context.stopService(new Intent(context, MediaPlaybackService.class));
        } catch (Throwable ignored) {
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            stopForegroundCompat();
            stopSelf();
            return START_NOT_STICKY;
        }
        String title = intent != null ? intent.getStringExtra(EXTRA_TITLE) : "StreamX";
        String subtitle = intent != null ? intent.getStringExtra(EXTRA_SUBTITLE) : "";
        boolean playing = intent != null && intent.getBooleanExtra(EXTRA_PLAYING, true);
        Notification notif = buildNotification(this, title, subtitle, playing, activeSessionToken);
        try {
            ensureChannel(this);
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
            } else {
                startForeground(NOTIF_ID, notif);
            }
        } catch (Throwable ignored) {
            stopSelf();
            return START_NOT_STICKY;
        }
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        stopForegroundCompat();
        super.onDestroy();
    }

    private void stopForegroundCompat() {
        try {
            stopForeground(true);
        } catch (Throwable ignored) {
        }
    }

    public static void ensureChannel(Context context) {
        if (Build.VERSION.SDK_INT < 26) {
            return;
        }
        try {
            NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) {
                return;
            }
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID,
                    Lang.tr(context, "StreamX Playback", "StreamX प्लेबैक"),
                    NotificationManager.IMPORTANCE_LOW);
            ch.setDescription(Lang.tr(context,
                    "StreamX media controls & background playback",
                    "StreamX मीडिया नियंत्रण और बैकग्राउंड प्लेबैक"));
            ch.setShowBadge(false);
            nm.createNotificationChannel(ch);
        } catch (Throwable ignored) {
        }
    }

    public static Notification buildNotification(
            Context context,
            String title,
            String subtitle,
            boolean playing,
            MediaSession.Token token) {
        ensureChannel(context);
        Intent contentIntent = new Intent(context, PlayerActivity.class);
        contentIntent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        int piFlags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        PendingIntent contentPi = PendingIntent.getActivity(context, 100, contentIntent, piFlags);
        PendingIntent bgPi = PendingIntent.getBroadcast(
                context, 201, new Intent(ACTION_PIP_BG).setPackage(context.getPackageName()), piFlags);
        PendingIntent togglePi = PendingIntent.getBroadcast(
                context, 202, new Intent(ACTION_PIP_TOGGLE).setPackage(context.getPackageName()), piFlags);
        PendingIntent nextPi = PendingIntent.getBroadcast(
                context, 203, new Intent(ACTION_PIP_NEXT).setPackage(context.getPackageName()), piFlags);

        String safeTitle = (title == null || title.isEmpty()) ? "StreamX" : title;
        String safeSub = (subtitle == null || subtitle.isEmpty())
                ? (playing ? Lang.tr(context, "Playing", "चल रहा है") : Lang.tr(context, "Paused", "रुका हुआ"))
                : subtitle;

        Notification.MediaStyle style = new Notification.MediaStyle().setShowActionsInCompactView(0, 1, 2);
        if (token != null) {
            style.setMediaSession(token);
        }

        Notification.Builder builder = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(context, CHANNEL_ID)
                : new Notification.Builder(context);

        int playPauseIcon = playing ? R.drawable.ic_pip_pause : R.drawable.ic_pip_play;
        String playPauseLabel = playing ? Lang.tr(context, "Pause", "रोकें") : Lang.tr(context, "Play", "चलाएँ");

        builder.setSmallIcon(R.drawable.ic_pip_play)
                .setContentTitle(safeTitle)
                .setContentText(safeSub)
                .setContentIntent(contentPi)
                .setOngoing(playing)
                .setOnlyAlertOnce(true)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setStyle(style);

        if (Build.VERSION.SDK_INT >= 23) {
            builder.addAction(new Notification.Action.Builder(
                    Icon.createWithResource(context, R.drawable.ic_pip_bg), Lang.tr(context, "BG", "बैकग्राउंड"), bgPi).build());
            builder.addAction(new Notification.Action.Builder(
                    Icon.createWithResource(context, playPauseIcon), playPauseLabel, togglePi).build());
            builder.addAction(new Notification.Action.Builder(
                    Icon.createWithResource(context, R.drawable.ic_pip_next), Lang.tr(context, "Next", "अगला"), nextPi).build());
        }
        return builder.build();
    }
}
