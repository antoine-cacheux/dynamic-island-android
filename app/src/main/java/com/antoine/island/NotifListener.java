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
        rescanLive();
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

    // ------------------------------------------------------------ minuteurs / alarmes

    /** Appli Horloge d'Android (Google Clock sur Pixel). */
    private static boolean isClockApp(String pkg) {
        return pkg.contains("deskclock") || pkg.equals("com.google.android.clock");
    }

    /** Texte court qu'Android 16 affiche dans la puce de la barre d'état (Live Updates). */
    private static final String EXTRA_SHORT_CRITICAL_TEXT = "android.shortCriticalText";

    /** Alarme (ou fin de minuteur) de l'Horloge en train de sonner. */
    private static boolean isRinging(StatusBarNotification sbn) {
        if (!isClockApp(sbn.getPackageName())) return false;
        Notification n = sbn.getNotification();
        return n.fullScreenIntent != null && (n.flags & Notification.FLAG_GROUP_SUMMARY) == 0;
    }

    private IslandView.Live toLive(StatusBarNotification sbn) {
        Notification n = sbn.getNotification();
        Bundle ex = n.extras;
        IslandView.Live l = new IslandView.Live();
        l.key = sbn.getKey();
        CharSequence t = ex.getCharSequence(Notification.EXTRA_TITLE);
        CharSequence x = ex.getCharSequence(Notification.EXTRA_TEXT);
        l.title = t == null ? null : t.toString();
        l.text = x == null ? null : x.toString();
        if (l.title == null) l.title = appName(sbn.getPackageName());
        l.chrono = ex.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER);
        l.countDown = ex.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN);
        l.when = n.when;
        CharSequence sc = ex.getCharSequence(EXTRA_SHORT_CRITICAL_TEXT);
        if (sc != null) l.shortText = sc.toString();
        CharSequence sub = ex.getCharSequence(Notification.EXTRA_SUB_TEXT);
        if (sub != null) l.subText = sub.toString();
        // Pas de chrono déclaré mais une heure de fin dans le futur : c'est un compte à rebours
        if (!l.chrono && n.when > System.currentTimeMillis() + 1000) { l.chrono = true; l.countDown = true; }
        l.content = n.contentIntent;
        try { if (n.getSmallIcon() != null) l.icon = n.getSmallIcon().loadDrawable(createPackageContext(sbn.getPackageName(), 0)); }
        catch (Exception e) { try { l.icon = n.getSmallIcon().loadDrawable(this); } catch (Exception ignored) { } }
        if (n.actions != null) for (Notification.Action a : n.actions) {
            if (a.title != null && a.actionIntent != null) l.actions.add(new IslandView.Live.Action(a.title.toString(), a.actionIntent));
        }
        return l;
    }

    private String appName(String pkg) {
        try { return getPackageManager().getApplicationLabel(getPackageManager().getApplicationInfo(pkg, 0)).toString(); }
        catch (Exception e) { return pkg; }
    }

    /** Relit toutes les notifications pour retrouver minuteur et alarme en cours. */
    static void rescanLive() {
        NotifListener l = instance;
        IslandService s = IslandService.instance;
        if (l == null || s == null || s.island == null) return;
        StatusBarNotification[] all;
        try { all = l.getActiveNotifications(); } catch (Exception e) { return; }
        if (all == null) return;
        StatusBarNotification ring = null;
        for (StatusBarNotification sbn : all) {
            if (ring == null && isRinging(sbn)) ring = sbn;
        }
        if (ring != null) s.island.showAlarm(l.toLive(ring)); else s.island.clearAlarm(null);
    }

    @Override public void onNotificationPosted(StatusBarNotification sbn) {
        if (adoptMediaNotification(sbn)) { refresh(); return; }
        IslandService s = IslandService.instance;
        if (s == null || s.island == null) return;
        if (sbn.getPackageName().equals(getPackageName())) return;
        if (isRinging(sbn)) { s.island.showAlarm(toLive(sbn)); return; }
        // Minuteurs et chronos de l'Horloge : déjà affichés nativement par Android 16, on les ignore
        if (isClockApp(sbn.getPackageName()) && sbn.isOngoing()) return;
        Notification n = sbn.getNotification();
        if ((n.flags & Notification.FLAG_GROUP_SUMMARY) != 0) return;
        if (sbn.isOngoing()) return;
        Bundle ex = n.extras;
        if (Notification.CATEGORY_TRANSPORT.equals(n.category)) return;

        Ranking r = new Ranking();
        if (getCurrentRanking().getRanking(sbn.getKey(), r)) {
            if (r.getImportance() < NotificationManager.IMPORTANCE_DEFAULT) return;
            if (r.isSuspended()) return;
            // Respecte le mode "Ne pas déranger"
            if (!r.matchesInterruptionFilter()) return;
        }

        CharSequence title = ex.getCharSequence(Notification.EXTRA_TITLE);
        CharSequence text = ex.getCharSequence(Notification.EXTRA_BIG_TEXT);
        if (text == null) text = ex.getCharSequence(Notification.EXTRA_TEXT);
        if (title == null && text == null) return;

        String sig = title + "\u0000" + text;
        if (sig.equals(lastShown.get(sbn.getKey()))) return;
        lastShown.put(sbn.getKey(), sig);
        if (lastShown.size() > 200) lastShown.clear();

        Drawable icon = null;
        try {
            Icon large = n.getLargeIcon();
            if (large != null) icon = large.loadDrawable(this);
            if (icon == null) icon = getPackageManager().getApplicationIcon(sbn.getPackageName());
        } catch (Exception ignored) { }

        String app;
        try {
            app = getPackageManager().getApplicationLabel(
                    getPackageManager().getApplicationInfo(sbn.getPackageName(), 0)).toString();
        } catch (Exception e) { app = sbn.getPackageName(); }

        s.island.showNotification(app, title == null ? app : title.toString(),
                text == null ? "" : text.toString(), icon, n.contentIntent);
    }

    @Override public void onNotificationRemoved(StatusBarNotification sbn) {
        lastShown.remove(sbn.getKey());
        IslandService s = IslandService.instance;
        if (s != null && s.island != null
                && sbn.getKey().equals(s.island.alarmKey())) {
            s.island.clearAlarm(sbn.getKey());
            rescanLive();
        }
    }
}
