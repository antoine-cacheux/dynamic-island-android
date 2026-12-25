package com.antoine.island;

import android.accessibilityservice.AccessibilityService;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.res.Configuration;
import android.graphics.Rect;
import android.os.BatteryManager;
import android.os.Handler;
import android.os.Looper;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityWindowInfo;

import java.util.List;

/**
 * Le service d'accessibilité sert à :
 *  - obtenir une fenêtre TYPE_ACCESSIBILITY_OVERLAY (la seule qui puisse se dessiner autour de la caméra) ;
 *  - ouvrir le volet de notifications sur un balayage vers le bas ;
 *  - connaître le type et la position des fenêtres système (volet ouvert, verrouillage, plein écran).
 * Le contenu des fenêtres (textes, boutons…) n'est jamais lu.
 */
public class IslandService extends AccessibilityService {
    static IslandService instance;
    IslandView island;
    private HeadsetMonitor headset;
    private TorchMonitor torch;
    private BatteryMonitor battery;
    static String foregroundPkg;
    private final Handler h = new Handler(Looper.getMainLooper());
    private boolean sawStatusBar;

    private final BroadcastReceiver powerReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            if (island == null) return;
            BatteryManager bm = (BatteryManager) getSystemService(BATTERY_SERVICE);
            island.showCharging(true, bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY));
        }
    };

    private final Runnable checkWindows = this::checkWindows;

    @Override protected void onServiceConnected() {
        instance = this;
        island = new IslandView(this);
        island.attach();
        registerReceiver(powerReceiver, new IntentFilter(Intent.ACTION_POWER_CONNECTED));
        headset = new HeadsetMonitor(this);
        headset.start();
        torch = new TorchMonitor(this);
        torch.start();
        battery = new BatteryMonitor(this);
        battery.start();
        NotifListener.pushMediaToIsland();
        NotifListener.rescanNow();
        checkWindows();
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) trackForeground(event);
        // on regroupe les évènements : une seule lecture de la liste des fenêtres toutes les 80 ms
        h.removeCallbacks(checkWindows);
        h.postDelayed(checkWindows, 80);
    }

    /**
     * Appli au premier plan : seulement son nom de paquet, et seulement si l'évènement vient d'une
     * fenêtre d'application (pas du clavier ni du volet). Sert aux applis exclues et à ne pas
     * signaler un message de l'appli déjà ouverte.
     */
    private void trackForeground(AccessibilityEvent e) {
        CharSequence pkg = e.getPackageName();
        if (pkg == null || island == null) return;
        try {
            for (AccessibilityWindowInfo w : getWindows()) {
                if (w.getId() == e.getWindowId()) {
                    if (w.getType() == AccessibilityWindowInfo.TYPE_APPLICATION) {
                        foregroundPkg = pkg.toString();
                        island.setForeground(foregroundPkg);
                    }
                    return;
                }
            }
        } catch (Exception ignored) { }
    }

    /** Lit seulement le type et la position des fenêtres (jamais leur contenu). */
    private void checkWindows() {
        if (island == null) return;
        List<AccessibilityWindowInfo> ws;
        try { ws = getWindows(); } catch (Exception e) { return; }
        int sw = getResources().getDisplayMetrics().widthPixels, sh = getResources().getDisplayMetrics().heightPixels;
        boolean statusBar = false, shade = false;
        Rect r = new Rect();
        for (AccessibilityWindowInfo w : ws) {
            if (w.getType() != AccessibilityWindowInfo.TYPE_SYSTEM) continue;
            w.getBoundsInScreen(r);
            if (r.width() < sw * 0.8f || r.top > sh * 0.08f) continue; // barre de navigation, volume…
            if (r.height() > sh * 0.5f) shade = true;                    // volet de notifications (ou verrouillage)
            else if (r.height() < sh * 0.12f) statusBar = true;          // barre d'état
        }
        if (statusBar) sawStatusBar = true;
        // plein écran (vidéo, jeu) = plus de barre d'état ; seulement si on a déjà su la repérer
        boolean fullscreen = sawStatusBar && !statusBar && !shade;
        island.recheck();
        island.setWindowState(shade, fullscreen);
    }

    @Override public void onInterrupt() { }

    @Override public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (island != null) island.onConfigChanged();
    }

    @Override public void onDestroy() {
        h.removeCallbacksAndMessages(null);
        try { unregisterReceiver(powerReceiver); } catch (Exception ignored) { }
        if (headset != null) headset.stop();
        if (torch != null) torch.stop();
        if (battery != null) battery.stop();
        if (island != null) island.detach();
        island = null;
        instance = null;
        super.onDestroy();
    }
}
