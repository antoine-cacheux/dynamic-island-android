package com.antoine.island;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.content.res.Configuration;
import android.media.AudioManager;
import android.os.BatteryManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.view.WindowManager;

/**
 * Version Lite : un service au premier plan affiche l'île avec une fenêtre
 * TYPE_APPLICATION_OVERLAY (« Afficher par-dessus les autres applis »).
 * Ni accessibilité, ni accès aux notifications.
 */
public class LiteService extends Service {
    static LiteService instance;
    IslandView island;
    private PrivacyMonitor privacy;
    private AudioManager am;
    private final Handler h = new Handler(Looper.getMainLooper());
    private long lastAudio;
    private boolean audioShown;

    static void start(Context c) {
        if (instance != null || !Settings.canDrawOverlays(c)) return;
        try { c.startForegroundService(new Intent(c, LiteService.class)); } catch (Exception ignored) { }
    }

    private final BroadcastReceiver powerReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            if (island == null) return;
            BatteryManager bm = (BatteryManager) getSystemService(BATTERY_SERVICE);
            island.showCharging(Intent.ACTION_POWER_CONNECTED.equals(i.getAction()),
                    bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY));
        }
    };

    /** Lecture audio : on sait seulement qu'un son joue, pas quoi ni quelle appli. */
    private final Runnable audioPoll = new Runnable() {
        @Override public void run() {
            long now = System.currentTimeMillis();
            boolean playing = am.isMusicActive();
            if (playing) lastAudio = now;
            boolean show = playing || now - lastAudio < 30_000; // garde les commandes 30 s après une pause
            if (island != null && (show != audioShown || show)) {
                if (show) {
                    IslandView.Media m = new IslandView.Media();
                    m.title = playing ? "Lecture en cours" : "En pause";
                    m.artist = "Audio";
                    m.playing = playing;
                    island.setMedia(m);
                } else island.setMedia(null);
                audioShown = show;
            }
            h.postDelayed(this, 1500);
        }
    };

    @Override public void onCreate() {
        super.onCreate();
        instance = this;
        startInForeground();
        am = (AudioManager) getSystemService(AUDIO_SERVICE);
        island = new IslandView(this, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY);
        try { island.attach(); } catch (Exception e) { stopSelf(); return; }
        IntentFilter f = new IntentFilter();
        f.addAction(Intent.ACTION_POWER_CONNECTED);
        f.addAction(Intent.ACTION_POWER_DISCONNECTED);
        registerReceiver(powerReceiver, f);
        privacy = new PrivacyMonitor(this);
        privacy.start();
        h.post(audioPoll);
    }

    private void startInForeground() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        NotificationChannel ch = new NotificationChannel("island", "Île dynamique active", NotificationManager.IMPORTANCE_MIN);
        ch.setShowBadge(false);
        nm.createNotificationChannel(ch);
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(this, "island")
                .setSmallIcon(R.drawable.ic_launcher)
                .setContentTitle("Dynamic Island Lite active")
                .setContentText("Appui long pour masquer cette notification")
                .setContentIntent(open)
                .setOngoing(true)
                .build();
        startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) { return START_STICKY; }
    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        if (island != null) island.onConfigChanged();
    }

    @Override public void onDestroy() {
        h.removeCallbacksAndMessages(null);
        try { unregisterReceiver(powerReceiver); } catch (Exception ignored) { }
        if (privacy != null) privacy.stop();
        if (island != null) island.detach();
        island = null;
        instance = null;
        super.onDestroy();
    }
}
