package com.antoine.island;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;

/**
 * Batterie du téléphone : alertes brèves à 20 % et 10 % (sur batterie), et infos de charge
 * (temps restant) pour la vue agrandie.
 * Aucune autorisation nécessaire.
 */
class BatteryMonitor {
    static BatteryMonitor instance;

    private final Context ctx;
    private boolean first = true, alerted20, alerted10;
    private Intent last;

    private final BroadcastReceiver rx = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { handle(i, true); }
    };

    BatteryMonitor(Context ctx) { this.ctx = ctx; instance = this; }

    void start() { ctx.registerReceiver(rx, new IntentFilter(Intent.ACTION_BATTERY_CHANGED)); }

    void stop() {
        try { ctx.unregisterReceiver(rx); } catch (Exception ignored) { }
        if (instance == this) instance = null;
    }

    /** Réaffiche l'état réel (après un test). */
    void push() { if (last != null) handle(last, false); }

    private void handle(Intent i, boolean alerts) {
        last = i;
        IslandView v = Edition.island();
        int lvl = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1), scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
        if (lvl < 0 || scale <= 0) return;
        int level = Math.round(lvl * 100f / scale);
        int status = i.getIntExtra(BatteryManager.EXTRA_STATUS, 0);
        boolean plugged = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0;
        boolean quiet = first || !alerts; // pas d'alerte au démarrage du service
        first = false;
        if (!plugged) {
            if (level > 22) alerted20 = false;
            if (level > 12) alerted10 = false;
            if (v != null) v.setPhoneBattery(null);
            if (level <= 10 && !alerted10) { alerted10 = alerted20 = true; if (!quiet && v != null) v.showBatteryLow(level); }
            else if (level <= 20 && !alerted20) { alerted20 = true; if (!quiet && v != null) v.showBatteryLow(level); }
            return;
        }
        boolean full = status == BatteryManager.BATTERY_STATUS_FULL || level >= 100;
        IslandView.PhoneBattery pb = new IslandView.PhoneBattery();
        pb.level = level;
        pb.full = full;
        try { pb.remainingMs = ctx.getSystemService(BatteryManager.class).computeChargeTimeRemaining(); }
        catch (Exception e) { pb.remainingMs = -1; }
        if (v != null) v.setPhoneBattery(pb);
    }
}
