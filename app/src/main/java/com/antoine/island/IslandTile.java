package com.antoine.island;

import android.content.Context;
import android.content.SharedPreferences;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

/** Tuile Réglages rapides : active ou désactive l'île d'un geste. */
public class IslandTile extends TileService {
    private SharedPreferences prefs() { return getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE); }

    @Override public void onStartListening() { update(); }

    @Override public void onClick() {
        boolean on = !prefs().getBoolean("enabled", true);
        prefs().edit().putBoolean("enabled", on).apply();
        update();
    }

    private void update() {
        Tile t = getQsTile();
        if (t == null) return;
        boolean on = prefs().getBoolean("enabled", true);
        t.setState(on ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        t.setSubtitle(on ? "Activée" : "Désactivée");
        t.updateTile();
    }
}
