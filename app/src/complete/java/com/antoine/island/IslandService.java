package com.antoine.island;

import android.accessibilityservice.AccessibilityService;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.res.Configuration;
import android.os.BatteryManager;
import android.view.accessibility.AccessibilityEvent;

/**
 * Le service d'accessibilité ne sert qu'à obtenir une fenêtre TYPE_ACCESSIBILITY_OVERLAY,
 * la seule qui puisse se dessiner par-dessus la barre d'état, autour de la caméra.
 */
public class IslandService extends AccessibilityService {
    static IslandService instance;
    IslandView island;
    private PrivacyMonitor privacy;

    private final BroadcastReceiver powerReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            if (island == null) return;
            BatteryManager bm = (BatteryManager) getSystemService(BATTERY_SERVICE);
            int pct = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
            island.showCharging(Intent.ACTION_POWER_CONNECTED.equals(i.getAction()), pct);
        }
    };

    @Override protected void onServiceConnected() {
        instance = this;
        island = new IslandView(this);
        island.attach();
        IntentFilter f = new IntentFilter();
        f.addAction(Intent.ACTION_POWER_CONNECTED);
        f.addAction(Intent.ACTION_POWER_DISCONNECTED);
        registerReceiver(powerReceiver, f);
        NotifListener.pushMediaToIsland();
        NotifListener.rescanLive();
        privacy = new PrivacyMonitor(this);
        privacy.start();
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) {
        // seul le nom de l'appli au premier plan est utilisé (aucun contenu d'écran)
        if (privacy != null && event.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)
            privacy.onForeground(event.getPackageName());
    }
    @Override public void onInterrupt() { }

    @Override public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (island != null) island.onConfigChanged();
    }

    @Override public void onDestroy() {
        try { unregisterReceiver(powerReceiver); } catch (Exception ignored) { }
        if (privacy != null) privacy.stop();
        if (island != null) island.detach();
        island = null;
        instance = null;
        super.onDestroy();
    }
}
