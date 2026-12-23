package com.antoine.island;

import android.content.ComponentName;
import android.content.Intent;
import android.net.Uri;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.View;
import android.widget.TextView;

/** Version complète : accessibilité + accès aux notifications. */
final class Edition {
    static final boolean FULL = true;
    static final String TITLE = "Dynamic Island";
    static final String NOT_READY = "Active d'abord le service d'accessibilité (étape 2)";

    private static TextView a11yStatus, notifStatus;

    static IslandView island() {
        IslandService s = IslandService.instance;
        return s == null ? null : s.island;
    }

    static View[] setupSteps(MainActivity a) {
        return new View[]{
            a.step("1", "Autoriser les paramètres restreints",
                "Appli installée hors Play Store : ouvre Infos de l'appli → menu ⋮ en haut à droite → « Autoriser les paramètres restreints ».",
                "Ouvrir les infos de l'appli", v -> a.startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + a.getPackageName()))), null),
            a.step("2", "Activer le service d'accessibilité",
                "Accessibilité → Applis téléchargées → Dynamic Island → activer. Il sert seulement à dessiner au-dessus de la barre d'état.",
                "Ouvrir Accessibilité", v -> a.startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)),
                t -> a11yStatus = t),
            a.step("3", "Autoriser l'accès aux notifications",
                "Pour afficher tes notifications et la musique en cours dans l'île.",
                "Ouvrir l'accès aux notifications", v -> {
                    Intent i = new Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS);
                    i.putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
                            new ComponentName(a, NotifListener.class).flattenToString());
                    try { a.startActivity(i); }
                    catch (Exception e) { a.startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)); }
                }, t -> notifStatus = t)
        };
    }

    static void onResume(MainActivity a) {
        String s = Settings.Secure.getString(a.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        boolean a11y = IslandService.instance != null || (s != null && s.contains(a.getPackageName() + "/"));
        String n = Settings.Secure.getString(a.getContentResolver(), "enabled_notification_listeners");
        boolean notif = !TextUtils.isEmpty(n) && n.contains(a.getPackageName() + "/");
        if (a11yStatus != null) a.status(a11yStatus, a11y);
        if (notifStatus != null) a.status(notifStatus, notif);
        // Après une mise à jour, Android oublie souvent de reconnecter l'écoute des notifications
        if (notif && NotifListener.instance == null) {
            android.service.notification.NotificationListenerService.requestRebind(new ComponentName(a, NotifListener.class));
        }
        NotifListener.pushMediaToIsland();
    }

    static String mediaStatus() { return "Musique détectée : " + NotifListener.mediaDebug; }

    static String help() {
        return "Astuces : touche l'île pendant la musique pour ouvrir le lecteur, appui long ou glissé vers le bas pour l'agrandir. "
             + "Touche une notification pour ouvrir l'appli. Une fois la carte ouverte, touche n'importe où ailleurs pour la refermer, "
             + "ou glisse-la vers le haut. Touche la carte du lecteur pour ouvrir l'appli de musique.";
    }

    private Edition() { }
}
