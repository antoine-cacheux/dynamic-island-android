package com.antoine.island;

import android.app.Notification;
import android.app.NotificationManager;
import android.content.ComponentName;
import android.graphics.Bitmap;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.Icon;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSession;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

import java.util.ArrayList;
import java.util.HashMap;
import com.antoine.island.IslandView.Download;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class NotifListener extends NotificationListenerService {
    static NotifListener instance;
    /** Dernier état connu, affiché dans l'appli pour diagnostiquer. */
    static String mediaDebug = "aucun lecteur détecté";

    private MediaSessionManager msm;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Map<String, String> lastShown = new HashMap<>();

    /** Tous les lecteurs surveillés (via le gestionnaire de sessions ET les notifications média). */
    private final Map<MediaSession.Token, Tracked> tracked = new LinkedHashMap<>();
    private MediaController current;

    private class Tracked extends MediaController.Callback {
        final MediaController c;
        long lastPlaying; // horodatage de la dernière lecture
        Tracked(MediaController c) { this.c = c; if (isActive(c.getPlaybackState())) lastPlaying = SystemClock.elapsedRealtime(); }
        @Override public void onPlaybackStateChanged(PlaybackState st) {
            if (isActive(st)) lastPlaying = SystemClock.elapsedRealtime();
            refresh();
        }
        @Override public void onMetadataChanged(MediaMetadata md) { refresh(); }
        @Override public void onSessionDestroyed() { untrack(c.getSessionToken()); refresh(); }
    }

    private final MediaSessionManager.OnActiveSessionsChangedListener sessionsListener = list -> {
        if (list != null) for (MediaController c : list) track(c);
        refresh();
    };

    /** En lecture, ou en train de charger / se connecter (Spotify passe par ces états). */
    static boolean isActive(PlaybackState s) {
        if (s == null) return false;
        switch (s.getState()) {
            case PlaybackState.STATE_PLAYING:
            case PlaybackState.STATE_BUFFERING:
            case PlaybackState.STATE_CONNECTING:
            case PlaybackState.STATE_FAST_FORWARDING:
            case PlaybackState.STATE_REWINDING:
            case PlaybackState.STATE_SKIPPING_TO_NEXT:
            case PlaybackState.STATE_SKIPPING_TO_PREVIOUS:
            case PlaybackState.STATE_SKIPPING_TO_QUEUE_ITEM:
                return true;
            default: return false;
        }
    }

    @Override public void onListenerConnected() {
        instance = this;
        msm = (MediaSessionManager) getSystemService(MEDIA_SESSION_SERVICE);
        ComponentName me = new ComponentName(this, NotifListener.class);
        try {
            msm.addOnActiveSessionsChangedListener(sessionsListener, me, main);
            for (MediaController c : msm.getActiveSessions(me)) track(c);
        } catch (Exception e) { mediaDebug = "erreur sessions : " + e.getMessage(); }
        // Filet de sécurité : les notifications média déjà affichées (Spotify en a toujours une)
        try { for (StatusBarNotification sbn : getActiveNotifications()) adoptMediaNotification(sbn); }
        catch (Exception ignored) { }
        refresh();
        rescan();
    }

    @Override public void onListenerDisconnected() {
        if (msm != null) msm.removeOnActiveSessionsChangedListener(sessionsListener);
        for (MediaSession.Token t : new ArrayList<>(tracked.keySet())) untrack(t);
        current = null;
        instance = null;
    }

    private void track(MediaController c) {
        if (c == null || tracked.containsKey(c.getSessionToken())) return;
        Tracked t = new Tracked(c);
        tracked.put(c.getSessionToken(), t);
        c.registerCallback(t, main);
    }

    private void untrack(MediaSession.Token tok) {
        Tracked t = tracked.remove(tok);
        if (t != null) { try { t.c.unregisterCallback(t); } catch (Exception ignored) { } }
        if (current != null && current.getSessionToken().equals(tok)) current = null;
    }

    /** Récupère la session média attachée à une notification (Spotify, YouTube Music, Deezer…). */
    private boolean adoptMediaNotification(StatusBarNotification sbn) {
        Bundle ex = sbn.getNotification().extras;
        if (!ex.containsKey(Notification.EXTRA_MEDIA_SESSION)) return false;
        try {
            MediaSession.Token tok = ex.getParcelable(Notification.EXTRA_MEDIA_SESSION, MediaSession.Token.class);
            if (tok != null) track(new MediaController(this, tok));
        } catch (Exception ignored) { }
        return true;
    }

    /** Choisit le lecteur à afficher : celui qui joue, sinon le dernier à avoir joué (en pause). */
    private void refresh() {
        MediaController best = null;
        long bestTime = -1;
        for (Tracked t : tracked.values()) {
            PlaybackState st = t.c.getPlaybackState();
            boolean active = isActive(st);
            long score = active ? Long.MAX_VALUE - 1 : (st != null && st.getState() == PlaybackState.STATE_PAUSED ? t.lastPlaying : -1);
            if (score > bestTime) { bestTime = score; best = t.c; }
        }
        current = best;
        pushMediaToIsland();
    }

    static MediaController controller() { return instance == null ? null : instance.current; }

    static void pushMediaToIsland() {
        MediaController c = controller();
        IslandView.Media m = null;
        if (c != null) {
            MediaMetadata md = c.getMetadata();
            PlaybackState ps = c.getPlaybackState();
            m = new IslandView.Media();
            m.controller = c;
            m.pkg = c.getPackageName();
            m.playing = isActive(ps);
            if (md != null) {
                m.title = md.getString(MediaMetadata.METADATA_KEY_TITLE);
                if (m.title == null) m.title = md.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE);
                m.artist = md.getString(MediaMetadata.METADATA_KEY_ARTIST);
                if (m.artist == null) m.artist = md.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE);
                m.duration = md.getLong(MediaMetadata.METADATA_KEY_DURATION);
                Bitmap art = md.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
                if (art == null) art = md.getBitmap(MediaMetadata.METADATA_KEY_ART);
                if (art == null) art = md.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON);
                m.art = art;
            }
            int state = ps == null ? -1 : ps.getState();
            mediaDebug = c.getPackageName() + " – état " + state + " – « " + (m.title == null ? "?" : m.title) + " »";
            if (m.title == null) m.title = appLabel(c.getPackageName());
            boolean paused = state == PlaybackState.STATE_PAUSED;
            if (!m.playing && !paused) m = null;
        } else {
            mediaDebug = instance == null ? "accès aux notifications non connecté" : "aucun lecteur détecté";
        }
        IslandService s = IslandService.instance;
        if (s != null && s.island != null) s.island.setMedia(m);
    }

    private static String appLabel(String pkg) {
        try {
            NotifListener l = instance;
            return l.getPackageManager().getApplicationLabel(l.getPackageManager().getApplicationInfo(pkg, 0)).toString();
        } catch (Exception e) { return pkg; }
    }

    // ------------------------------------------------------------ messages

    /** Applis de messagerie / SMS / e-mail reconnues même sans catégorie. */
    private static final java.util.Set<String> MESSAGING = new java.util.HashSet<>(java.util.Arrays.asList(
            "com.whatsapp", "com.whatsapp.w4b", "com.facebook.orca", "com.facebook.mlite", "com.instagram.android",
            "org.thoughtcrime.securesms", "org.telegram.messenger", "org.telegram.plus", "com.discord",
            "com.snapchat.android", "com.google.android.apps.messaging", "com.android.mms", "com.samsung.android.messaging",
            "com.google.android.gm", "com.microsoft.office.outlook", "ch.protonmail.android", "com.yahoo.mobile.client.android.mail",
            "com.skype.raider", "com.viber.voip", "com.microsoft.teams", "com.Slack", "jp.naver.line.android"));

    private static boolean isMessage(StatusBarNotification sbn) {
        Notification n = sbn.getNotification();
        if (sbn.isOngoing()) return false;
        if (Notification.CATEGORY_CALL.equals(n.category) || Notification.CATEGORY_EVENT.equals(n.category)
                || Notification.CATEGORY_REMINDER.equals(n.category) || Notification.CATEGORY_ALARM.equals(n.category)) return false;
        if (Notification.CATEGORY_MESSAGE.equals(n.category) || Notification.CATEGORY_EMAIL.equals(n.category)) return true;
        String tpl = n.extras.getString(Notification.EXTRA_TEMPLATE);
        if ("android.app.Notification$MessagingStyle".equals(tpl)) return true;
        return MESSAGING.contains(sbn.getPackageName());
    }

    /** Nombre de messages portés par une notification (sert seulement à repérer une mise à jour = nouveau message). */
    private static int countOf(StatusBarNotification sbn) {
        Notification n = sbn.getNotification();
        if (n.number > 0) return n.number;
        android.os.Parcelable[] msgs = n.extras.getParcelableArray(Notification.EXTRA_MESSAGES, android.os.Parcelable.class);
        if (msgs != null && msgs.length > 0) return msgs.length;
        return 1;
    }

    /** Notifications de messages déjà vues (clé → nombre de messages), pour ne signaler que les nouveaux. */
    private final java.util.Map<String, Integer> seen = new java.util.HashMap<>();

    /** Nouveau message ? Nouvelle notification, ou notification existante qui gagne un message. */
    private boolean isNewMessage(StatusBarNotification sbn) {
        if (!isMessage(sbn) || sbn.getPackageName().equals(getPackageName())) return false;
        if ((sbn.getNotification().flags & Notification.FLAG_GROUP_SUMMARY) != 0) return false;
        int c = countOf(sbn);
        Integer prev = seen.put(sbn.getKey(), c);
        return prev == null || c > prev;
    }

    /** Nombre de messages d'une appli encore présents dans le volet (sans lire leur contenu). */
    private int countFor(String pkg) {
        StatusBarNotification[] all;
        try { all = getActiveNotifications(); } catch (Exception e) { return 1; }
        if (all == null) return 1;
        int items = 0, summary = 0;
        for (StatusBarNotification sbn : all) {
            if (!sbn.getPackageName().equals(pkg) || !isMessage(sbn)) continue;
            if ((sbn.getNotification().flags & Notification.FLAG_GROUP_SUMMARY) != 0) summary += countOf(sbn);
            else items += countOf(sbn);
        }
        return Math.max(1, items > 0 ? items : summary);
    }

    /** Relit les notifications présentes : mémorise les messages (sans alerte) et cherche un téléchargement. */
    private void rescan() {
        StatusBarNotification[] all;
        try { all = getActiveNotifications(); } catch (Exception e) { return; }
        if (all == null) return;
        Download dl = null;
        long dlTime = -1;
        for (StatusBarNotification sbn : all) {
            if (sbn.getPackageName().equals(getPackageName())) continue;
            if (isMessage(sbn)) seen.put(sbn.getKey(), countOf(sbn));
            else if (isDownload(sbn) && sbn.getPostTime() > dlTime) { dlTime = sbn.getPostTime(); dl = toDownload(sbn); }
        }
        IslandService s = IslandService.instance;
        if (s != null && s.island != null) s.island.setDownload(dl);
    }

    // ------------------------------------------------------------ téléchargements

    private static final java.util.Set<String> DOWNLOADERS = new java.util.HashSet<>(java.util.Arrays.asList(
            "com.android.providers.downloads", "com.android.vending", "com.android.chrome", "com.brave.browser",
            "org.mozilla.firefox", "com.google.android.apps.nbu.files", "com.microsoft.emmx", "com.opera.browser",
            "com.sec.android.app.sbrowser", "com.google.android.apps.photos"));

    /** Téléchargement en cours : notification permanente avec une barre de progression,
     *  hors activités en direct gérées par Android (ProgressStyle / mises à jour promues). */
    private static boolean isDownload(StatusBarNotification sbn) {
        Notification n = sbn.getNotification();
        if (!sbn.isOngoing()) return false;
        if ("android.app.Notification$ProgressStyle".equals(n.extras.getString(Notification.EXTRA_TEMPLATE))) return false;
        if ((n.flags & 0x00040000) != 0) return false; // FLAG_PROMOTED_ONGOING (Live Updates d'Android 16+)
        boolean hasBar = n.extras.getInt(Notification.EXTRA_PROGRESS_MAX, 0) > 0
                || n.extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE);
        if (!hasBar) return false;
        return DOWNLOADERS.contains(sbn.getPackageName()) || Notification.CATEGORY_PROGRESS.equals(n.category);
    }

    private Download toDownload(StatusBarNotification sbn) {
        Notification n = sbn.getNotification();
        Download d = new Download();
        d.key = sbn.getKey();
        d.pkg = sbn.getPackageName();
        d.appName = appName(d.pkg);
        d.progress = n.extras.getInt(Notification.EXTRA_PROGRESS, 0);
        d.max = n.extras.getInt(Notification.EXTRA_PROGRESS_MAX, 0);
        d.indeterminate = n.extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE);
        d.content = n.contentIntent;
        try { d.icon = getPackageManager().getApplicationIcon(d.pkg); } catch (Exception ignored) { }
        return d;
    }

    private String appName(String pkg) {
        try { return getPackageManager().getApplicationLabel(getPackageManager().getApplicationInfo(pkg, 0)).toString(); }
        catch (Exception e) { return pkg; }
    }

    /** Appelé quand l'île démarre après l'écoute des notifications. */
    static void rescanNow() { if (instance != null) instance.rescan(); }

    // ------------------------------------------------------------ notifications (lecture seule)
    // Les notifications des autres applis ne sont jamais modifiées ni masquées.

    @Override public void onNotificationPosted(StatusBarNotification sbn) {
        if (adoptMediaNotification(sbn)) { refresh(); return; }
        if (isNewMessage(sbn)) {
            IslandService s = IslandService.instance;
            Drawable icon = null;
            try { icon = getPackageManager().getApplicationIcon(sbn.getPackageName()); } catch (Exception ignored) { }
            if (s != null && s.island != null) s.island.notifyMessage(sbn.getPackageName(), icon, countFor(sbn.getPackageName()));
        }
        rescan();
    }

    @Override public void onNotificationRemoved(StatusBarNotification sbn) {
        seen.remove(sbn.getKey());
        rescan();
    }
}
