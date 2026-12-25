package com.antoine.island;

import android.content.Context;
import android.content.res.Configuration;

/**
 * Couleurs Material You : tirées du thème choisi par l'utilisateur (fond d'écran / palette
 * sélectionnée dans « Fond d'écran et style ») et du mode clair / sombre du téléphone.
 * Les teintes système android.R.color.system_* existent depuis Android 12.
 */
final class Palette {
    final boolean dark;
    final int background, surface, onSurface, onSurfaceVariant, outline;
    final int primary, onPrimary, primaryContainer, onPrimaryContainer;
    final int good, error;
    /** Vue agrandie de l'île : toujours sombre (elle prolonge la pilule noire), teintée par le thème. */
    final int islandSurface, islandOutline, islandAccent, islandOnAccent, islandText, islandTextVariant, islandDotOff, islandError;

    private Palette(Context c, boolean forceLight) {
        dark = !forceLight && (c.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        if (dark) {
            background = col(c, android.R.color.system_neutral1_900);
            surface = col(c, android.R.color.system_neutral2_800);
            onSurface = col(c, android.R.color.system_neutral1_100);
            onSurfaceVariant = col(c, android.R.color.system_neutral2_200);
            outline = col(c, android.R.color.system_neutral2_400);
            primary = col(c, android.R.color.system_accent1_200);
            onPrimary = col(c, android.R.color.system_accent1_800);
            primaryContainer = col(c, android.R.color.system_accent1_700);
            onPrimaryContainer = col(c, android.R.color.system_accent1_100);
            good = 0xFF6DD58C;
            error = 0xFFF2B8B5;
        } else {
            background = col(c, android.R.color.system_neutral1_10);
            surface = col(c, android.R.color.system_neutral2_50);
            onSurface = col(c, android.R.color.system_neutral1_900);
            onSurfaceVariant = col(c, android.R.color.system_neutral2_700);
            outline = col(c, android.R.color.system_neutral2_500);
            primary = col(c, android.R.color.system_accent1_600);
            onPrimary = col(c, android.R.color.system_accent1_0);
            primaryContainer = col(c, android.R.color.system_accent1_100);
            onPrimaryContainer = col(c, android.R.color.system_accent1_900);
            good = 0xFF1E7B3A;
            error = 0xFFB3261E;
        }
        islandSurface = col(c, android.R.color.system_neutral1_900);
        islandOutline = col(c, android.R.color.system_neutral2_700);
        islandAccent = col(c, android.R.color.system_accent1_200);
        islandOnAccent = col(c, android.R.color.system_accent1_800);
        islandError = 0xFFFFB4AB; // rôle « error » de Material 3 (thème sombre)
        islandText = col(c, android.R.color.system_neutral1_50);
        islandTextVariant = col(c, android.R.color.system_neutral2_300);
        islandDotOff = col(c, android.R.color.system_neutral2_600);
    }

    static Palette of(Context c) { return new Palette(c, false); }

    /** Écran de réglages : suit le mode clair / sombre, sauf si « Fond clair » est activé. */
    static Palette forSettings(Context c) {
        return new Palette(c, c.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE).getBoolean("force_light", false));
    }

    private static int col(Context c, int id) { return c.getColor(id); }

    /** Police du système (Google Sans sur Pixel ; police par défaut ailleurs). */
    static android.graphics.Typeface font(int weight) {
        android.graphics.Typeface base = android.graphics.Typeface.create("google-sans-text", android.graphics.Typeface.NORMAL);
        return android.graphics.Typeface.create(base, weight, false);
    }

    static android.graphics.Typeface displayFont() {
        return android.graphics.Typeface.create("google-sans", android.graphics.Typeface.NORMAL);
    }
}
