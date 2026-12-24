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
 * Le service d'accessibilité sert uniquement à obtenir une fenêtre TYPE_ACCESSIBILITY_OVERLAY
 * (la seule qui puisse se dessiner autour de la caméra, par-dessus la barre d'état)
 * et à ouvrir le volet de notifications sur un balayage vers le bas. Aucun contenu d'écran n'est lu.
 */
public class IslandService extends AccessibilityService {
    static IslandService instance;
    IslandView island;
    private HeadsetMonitor headset;

    private final BroadcastReceiver powerReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            if (island == null) return;
            BatteryManager bm = (BatteryManager) getSystemService(BATTERY_SERVICE);
            island.showCharging(true, bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY));
        }
    };

    @Override protected void onServiceConnected() {
        instance = this;
        island = new IslandView(this);
        island.attach();
        registerReceiver(powerReceiver, new IntentFilter(Intent.ACTION_POWER_CONNECTED));
        headset = new HeadsetMonitor(this);
        headset.start();
        NotifListener.pushMediaToIsland();
        NotifListener.recountNow();
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) { }
    @Override public void onInterrupt() { }

    @Override public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (island != null) island.onConfigChanged();
    }

    @Override public void onDestroy() {
        try { unregisterReceiver(powerReceiver); } catch (Exception ignored) { }
        if (headset != null) headset.stop();
        if (island != null) island.detach();
        island = null;
        instance = null;
        super.onDestroy();
    }
}
