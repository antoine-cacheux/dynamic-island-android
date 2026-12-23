package com.antoine.island;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.provider.Settings;
import android.view.View;
import android.widget.TextView;

/** Version Lite : seulement « Afficher par-dessus les autres applis ». */
final class Edition {
    static final boolean FULL = false;
    static final String TITLE = "Dynamic Island Lite";
    static final String NOT_READY = "Autorise d'abord l'affichage par-dessus les autres applis (étape 1)";

    private static TextView overlayStatus, notifStatus;

    static IslandView island() {
        LiteService s = LiteService.instance;
        return s == null ? null : s.island;
    }

    static View[] setupSteps(MainActivity a) {
        return new View[]{
            a.step("1", "Afficher par-dessus les autres applis",
                "Active « Dynamic Island Lite » dans la liste. C'est la seule autorisation spéciale de cette version : elle ne donne accès à aucune donnée.",
                "Ouvrir le réglage", v -> a.startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + a.getPackageName()))), t -> overlayStatus = t),
            a.step("2", "Autoriser la notification de fonctionnement",
                "Android exige une notification permanente pour garder l'île active. Tu pourras la masquer ensuite (appui long sur la notification).",
                "Autoriser", v -> a.requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1), t -> notifStatus = t)
        };
    }

    static void onResume(MainActivity a) {
        boolean overlay = Settings.canDrawOverlays(a);
        boolean notif = a.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED;
        if (overlayStatus != null) a.status(overlayStatus, overlay);
        if (notifStatus != null) a.status(notifStatus, notif);
        if (overlay) LiteService.start(a);
    }

    static String mediaStatus() { return null; }

    static String help() {
        return "Version Lite : pas d'accès aux notifications ni à l'accessibilité. La musique s'affiche sans titre ni pochette "
             + "(commandes lecture / pause / suivant disponibles), pas de notifications ni d'alarmes. "
             + "Une fois la carte ouverte, touche n'importe où ailleurs pour la refermer.";
    }

    private Edition() { }
}
