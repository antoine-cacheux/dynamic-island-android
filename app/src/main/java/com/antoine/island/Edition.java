package com.antoine.island;

import android.content.ComponentName;
import android.content.Intent;
import android.net.Uri;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.View;
import android.widget.TextView;

/** Étapes d'installation et liens avec les services (accessibilité + accès aux notifications). */
final class Edition {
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
                "Accessibilité → Applis téléchargées → Dynamic Island → activer. Il sert à dessiner autour de la caméra et à savoir si le volet, l'écran de verrouillage ou une appli en plein écran est affiché (position des fenêtres seulement, jamais leur contenu).",
                "Ouvrir Accessibilité", v -> a.startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)),
                t -> a11yStatus = t),
            a.step("3", "Autoriser l'accès aux notifications",
                "Pour la musique en cours, les téléchargements et le compteur de messages non lus (icône de l'appli + nombre, jamais le contenu). Tes notifications restent inchangées.",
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

    /** Balayage vers le bas : ouvre le volet de notifications comme d'habitude. */
    static void openShade(android.content.Context c) {
        IslandService s = IslandService.instance;
        if (s != null) s.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS);
    }

    /** Recompte réel des messages non lus (après un test). */
    static void refreshUnread() { NotifListener.recountNow(); }

    static String mediaStatus() { return "Musique détectée : " + NotifListener.mediaDebug; }

    static String help() {
        return "Gestes : appui = agrandir (et régler la progression d'une musique ou d'une vidéo) · appui long = ouvrir l'appli · "
             + "balayage gauche / droite = info suivante (musique, écouteurs, téléchargement, météo) · balayage vers le bas = volet de notifications. "
             + "La vue agrandie se replie seule après 5 s. L'île se réduit quand le volet est ouvert, et se masque quand le téléphone "
             + "est verrouillé ou en plein écran.";
    }

    private Edition() { }
}
