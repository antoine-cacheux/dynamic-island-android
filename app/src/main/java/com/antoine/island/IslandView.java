package com.antoine.island;

import android.animation.ValueAnimator;
import android.app.ActivityOptions;
import android.app.PendingIntent;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.media.session.MediaController;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.DisplayCutout;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

/**
 * L'île : une petite pilule noire autour de la caméra (cette vue), et une carte
 * flottante séparée, détachée de la pilule, pour le contenu déplié
 * (notification, lecteur, alarme) — comme les cartes "Live Updates" d'Android 16.
 */
public class IslandView extends FrameLayout {

    public static class Media {
        String title, artist;
        Bitmap art;
        boolean playing;
        long duration;
        MediaController controller;
    }

    /** Alarme qui sonne, lue depuis la notification de l'Horloge. */
    public static class Live {
        static class Action { String title; PendingIntent pi; Action(String t, PendingIntent p) { title = t; pi = p; } }
        String key, title, text, shortText, subText;
        long when;
        boolean chrono, countDown;
        Drawable icon;
        PendingIntent content;
        java.util.List<Action> actions = new java.util.ArrayList<>();
    }

    enum Pill { IDLE, MEDIA, CHARGING, ALARM, PRIVACY }
    enum Card { NONE, NOTIF, MEDIA, ALARM }

    private static final int ORANGE = 0xFFFF9F0A;

    private final WindowManager wm;
    private final SharedPreferences prefs;
    private final Handler h = new Handler(Looper.getMainLooper());
    private boolean attached;

    // ---- pilule
    private final WindowManager.LayoutParams lp;
    private final GradientDrawable bg = new GradientDrawable();
    private Pill pill = Pill.IDLE;
    private ValueAnimator anim;
    private float curW, curH, curR;
    private int holeCx, holeTop, holeH, holeW;
    private final LinearLayout compactLayer;
    private final ImageView compactLeftImg;
    private final TextView compactRightText;
    private final BarsView compactBars;

    // ---- carte flottante
    private final FrameLayout card;
    private final WindowManager.LayoutParams cardLp;
    private Card cardMode = Card.NONE;
    private boolean cardAttached;

    private final LinearLayout notifLayer;
    private final ImageView notifIcon;
    private final TextView notifApp, notifTitle, notifText;
    private PendingIntent notifIntent;

    private final LinearLayout mediaLayer;
    private final ImageView mediaArt;
    private final TextView mediaTitle, mediaArtist;
    private final BarsView mediaBars;
    private final ProgressBar mediaProgress;
    private final ImageView btnPlay;

    private final LinearLayout alarmLayer;
    private final ImageView alarmIcon;
    private final TextView alarmTitle, alarmTime;
    private final LinearLayout alarmActions;

    // ---- couche invisible : un toucher n'importe où ferme la carte
    private final View scrim;
    private final WindowManager.LayoutParams scrimLp;
    private boolean scrimOn, scrimAttached;
    private boolean userExpanded;

    private Media media;
    private Live alarm;

    // ---- indicateur caméra / micro
    private static final int GREEN = 0xFF30D158;
    private final View privacyDot;
    private final GradientDrawable dotBg = new GradientDrawable();
    private ValueAnimator dotPulse;
    private boolean privCam, privMic;
    private String privApp;
    private Drawable privIcon;
    private long privSince;

    private final Runnable hideCardRunnable = this::hideCard;
    private final Runnable pillBack = this::goBasePill;
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            updateProgress();
            if (cardMode == Card.MEDIA) h.postDelayed(this, 500);
        }
    };
    private final SharedPreferences.OnSharedPreferenceChangeListener prefListener =
            (p, k) -> {
                if ("privacy_log".equals(k)) return; // le journal ne change pas l'affichage
                computeGeometry(); applyPill(false); layoutCard();
            };

    /** Type de fenêtre : overlay d'accessibilité (complète) ou overlay d'appli (Lite). */
    private final int windowType;

    public IslandView(Context ctx) { this(ctx, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY); }

    public IslandView(Context ctx, int windowType) {
        super(ctx);
        this.windowType = windowType;
        wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
        prefs = ctx.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE);

        // ================= pilule =================
        bg.setColor(Color.BLACK);
        setBackground(bg);
        setClipToOutline(true);
        setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline o) { o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), curR); }
        });
        compactLayer = new LinearLayout(ctx);
        compactLayer.setOrientation(LinearLayout.HORIZONTAL);
        compactLayer.setGravity(Gravity.CENTER_VERTICAL);
        compactLayer.setPadding(dp(8), 0, dp(12), 0);
        compactLeftImg = roundImage(ctx, dp(6));
        compactLayer.addView(compactLeftImg, new LinearLayout.LayoutParams(dp(22), dp(22)));
        compactLayer.addView(new View(ctx), new LinearLayout.LayoutParams(0, 1, 1f));
        compactRightText = text(ctx, 13, Color.WHITE, true);
        compactRightText.setFontFeatureSettings("tnum");
        compactLayer.addView(compactRightText);
        compactBars = new BarsView(ctx);
        compactLayer.addView(compactBars, new LinearLayout.LayoutParams(dp(20), dp(16)));
        compactLayer.setAlpha(0f);
        compactLayer.setVisibility(GONE);
        addView(compactLayer, new LayoutParams(-1, -1));

        // point vert (caméra) / orange (micro), à droite de la pilule, comme sur iPhone
        privacyDot = new View(ctx);
        dotBg.setShape(GradientDrawable.OVAL);
        dotBg.setColor(GREEN);
        privacyDot.setBackground(dotBg);
        privacyDot.setVisibility(GONE);
        LayoutParams dlp = new LayoutParams(dp(8), dp(8), Gravity.END | Gravity.CENTER_VERTICAL);
        dlp.rightMargin = dp(10);
        addView(privacyDot, dlp);

        GestureDetector pillGd = new GestureDetector(ctx, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(MotionEvent e) { return true; }
            @Override public boolean onSingleTapConfirmed(MotionEvent e) { onPillTap(); return true; }
            @Override public void onLongPress(MotionEvent e) { Card c = expandable(); if (c != Card.NONE) showCard(c, true); }
            @Override public boolean onFling(MotionEvent a, MotionEvent b, float vx, float vy) {
                if (vy < -300) { hideCard(); return true; }
                if (vy > 300) { Card c = expandable(); if (c != Card.NONE) { showCard(c, true); return true; } }
                return false;
            }
        });
        setOnTouchListener((v, e) -> pillGd.onTouchEvent(e));

        lp = overlayParams(1, 1);
        lp.setTitle("DynamicIsland");

        // ================= carte flottante =================
        card = new FrameLayout(ctx);
        GradientDrawable cbg = new GradientDrawable();
        cbg.setColor(Color.BLACK);
        cbg.setCornerRadius(dp(30));
        cbg.setStroke(Math.max(1, dp(1) / 2), 0xFF2C2C2E);
        card.setBackground(cbg);
        card.setClipToOutline(true);
        card.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline o) { o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(30)); }
        });
        card.setVisibility(GONE);

        // -- notification
        notifLayer = new LinearLayout(ctx);
        notifLayer.setOrientation(LinearLayout.HORIZONTAL);
        notifLayer.setGravity(Gravity.CENTER_VERTICAL);
        notifLayer.setPadding(dp(16), dp(14), dp(18), dp(14));
        notifIcon = roundImage(ctx, dp(12));
        notifLayer.addView(notifIcon, new LinearLayout.LayoutParams(dp(44), dp(44)));
        LinearLayout nt = new LinearLayout(ctx);
        nt.setOrientation(LinearLayout.VERTICAL);
        nt.setPadding(dp(12), 0, 0, 0);
        notifApp = text(ctx, 11, 0xFF8E8E93, false);
        notifTitle = text(ctx, 15, Color.WHITE, true);
        notifText = text(ctx, 13, 0xFFD1D1D6, false);
        notifText.setSingleLine(false);
        notifText.setMaxLines(2);
        nt.addView(notifApp); nt.addView(notifTitle); nt.addView(notifText);
        notifLayer.addView(nt, new LinearLayout.LayoutParams(0, -2, 1f));

        // -- lecteur
        mediaLayer = new LinearLayout(ctx);
        mediaLayer.setOrientation(LinearLayout.VERTICAL);
        mediaLayer.setPadding(dp(18), dp(16), dp(18), dp(8));
        LinearLayout row = new LinearLayout(ctx);
        row.setGravity(Gravity.CENTER_VERTICAL);
        mediaArt = new ImageView(ctx);
        mediaArt.setScaleType(ImageView.ScaleType.FIT_CENTER); // pochette entière, carrée, sans recadrage
        row.addView(mediaArt, new LinearLayout.LayoutParams(dp(64), dp(64)));
        LinearLayout tt = new LinearLayout(ctx);
        tt.setOrientation(LinearLayout.VERTICAL);
        tt.setPadding(dp(12), 0, dp(8), 0);
        mediaTitle = text(ctx, 15, Color.WHITE, true);
        mediaArtist = text(ctx, 13, 0xFF8E8E93, false);
        tt.addView(mediaTitle); tt.addView(mediaArtist);
        row.addView(tt, new LinearLayout.LayoutParams(0, -2, 1f));
        mediaBars = new BarsView(ctx);
        row.addView(mediaBars, new LinearLayout.LayoutParams(dp(26), dp(22)));
        mediaLayer.addView(row);
        mediaProgress = new ProgressBar(ctx, null, android.R.attr.progressBarStyleHorizontal);
        mediaProgress.setMax(1000);
        mediaProgress.setProgressTintList(ColorStateList.valueOf(Color.WHITE));
        mediaProgress.setProgressBackgroundTintList(ColorStateList.valueOf(0xFF3A3A3C));
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(-1, dp(4));
        plp.topMargin = dp(14);
        mediaLayer.addView(mediaProgress, plp);
        LinearLayout ctl = new LinearLayout(ctx);
        ctl.setGravity(Gravity.CENTER);
        ImageView btnPrev = button(ctx, new Glyph(Glyph.PREV, dp(26)), v -> transport(0));
        btnPlay = button(ctx, new Glyph(Glyph.PAUSE, dp(34)), v -> transport(1));
        ImageView btnNext = button(ctx, new Glyph(Glyph.NEXT, dp(26)), v -> transport(2));
        ctl.addView(btnPrev, new LinearLayout.LayoutParams(dp(64), dp(48)));
        ctl.addView(btnPlay, new LinearLayout.LayoutParams(dp(80), dp(48)));
        ctl.addView(btnNext, new LinearLayout.LayoutParams(dp(64), dp(48)));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-1, -2);
        clp.topMargin = dp(4);
        mediaLayer.addView(ctl, clp);

        // -- alarme
        alarmLayer = new LinearLayout(ctx);
        alarmLayer.setOrientation(LinearLayout.VERTICAL);
        alarmLayer.setPadding(dp(20), dp(14), dp(20), dp(14));
        LinearLayout arow = new LinearLayout(ctx);
        arow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout acol = new LinearLayout(ctx);
        acol.setOrientation(LinearLayout.VERTICAL);
        alarmTitle = text(ctx, 14, 0xFF8E8E93, false);
        alarmTime = text(ctx, 38, ORANGE, false);
        alarmTime.setTypeface(android.graphics.Typeface.create("sans-serif-light", android.graphics.Typeface.NORMAL));
        acol.addView(alarmTitle); acol.addView(alarmTime);
        arow.addView(acol, new LinearLayout.LayoutParams(0, -2, 1f));
        alarmIcon = new ImageView(ctx);
        alarmIcon.setColorFilter(ORANGE);
        arow.addView(alarmIcon, new LinearLayout.LayoutParams(dp(34), dp(34)));
        alarmLayer.addView(arow);
        alarmActions = new LinearLayout(ctx);
        LinearLayout.LayoutParams aalp = new LinearLayout.LayoutParams(-1, dp(42));
        aalp.topMargin = dp(10);
        alarmLayer.addView(alarmActions, aalp);

        for (View v : cardLayers()) { v.setVisibility(GONE); card.addView(v, new FrameLayout.LayoutParams(-1, -2)); }

        GestureDetector cardGd = new GestureDetector(ctx, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(MotionEvent e) { return true; }
            @Override public boolean onSingleTapConfirmed(MotionEvent e) { onCardTap(); return true; }
            @Override public boolean onFling(MotionEvent a, MotionEvent b, float vx, float vy) {
                if (vy < -300 || Math.abs(vx) > 600) { hideCard(); return true; }
                return false;
            }
        });
        card.setOnTouchListener((v, e) -> cardGd.onTouchEvent(e));

        cardLp = overlayParams(1, WindowManager.LayoutParams.WRAP_CONTENT);
        cardLp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        cardLp.setTitle("DynamicIslandCard");

        // ================= couche plein écran =================
        scrim = new View(ctx);
        scrim.setOnTouchListener((v, e) -> {
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) hideCard();
            return true; // consommé : pas de clic accidentel en dessous
        });
        scrimLp = overlayParams(1, 1);
        scrimLp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        scrimLp.setTitle("DynamicIslandScrim");
    }

    private WindowManager.LayoutParams overlayParams(int w, int hgt) {
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(w, hgt,
                windowType,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                        | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.TOP | Gravity.LEFT;
        p.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        p.setFitInsetsTypes(0);
        p.windowAnimations = 0;
        return p;
    }

    private View[] cardLayers() { return new View[]{notifLayer, mediaLayer, alarmLayer}; }

    // ------------------------------------------------------------ cycle de vie

    void attach() {
        computeGeometry();
        float[] t = target(Pill.IDLE);
        curW = t[0]; curH = t[1]; curR = t[2];
        pushLayout();
        layoutCard();
        // ordre d'empilement : couche plein écran < pilule < carte
        try { wm.addView(scrim, scrimLp); scrimAttached = true; } catch (Exception ignored) { }
        wm.addView(this, lp);
        attached = true;
        try { wm.addView(card, cardLp); cardAttached = true; } catch (Exception ignored) { }
        prefs.registerOnSharedPreferenceChangeListener(prefListener);
        applyPill(false);
    }

    void detach() {
        prefs.unregisterOnSharedPreferenceChangeListener(prefListener);
        h.removeCallbacksAndMessages(null);
        if (anim != null) anim.cancel();
        if (dotPulse != null) { dotPulse.cancel(); dotPulse = null; }
        for (View v : new View[]{card, this, scrim}) { try { wm.removeView(v); } catch (Exception ignored) { } }
        attached = cardAttached = scrimAttached = false;
    }

    void onConfigChanged() {
        computeGeometry();
        if (isLandscape()) hideCard();
        applyPill(false);
        layoutCard();
    }

    // ------------------------------------------------------------ API publique

    void showNotification(String app, String title, String text, Drawable icon, PendingIntent pi) {
        if (!prefs.getBoolean("notifs", true)) return;
        if (cardMode == Card.ALARM) return; // une alarme qui sonne reste prioritaire
        notifApp.setText(app);
        notifTitle.setText(title);
        notifText.setText(text);
        notifText.setVisibility(TextUtils.isEmpty(text) ? GONE : VISIBLE);
        if (icon != null) notifIcon.setImageDrawable(icon); else notifIcon.setImageResource(android.R.drawable.ic_dialog_info);
        notifIntent = pi;
        showCard(Card.NOTIF, false);
        h.removeCallbacks(hideCardRunnable);
        h.postDelayed(hideCardRunnable, prefs.getInt("notif_secs", 4) * 1000L);
    }

    /** Aperçu du mode actif pendant le réglage de sa largeur. */
    void previewActive(int pct) {
        bindCharging(true, pct);
        setPill(Pill.CHARGING);
        h.removeCallbacks(pillBack);
        h.postDelayed(pillBack, 2500);
    }

    void showCharging(boolean plugged, int pct) {
        if (!prefs.getBoolean("charging", true)) return;
        if (pill == Pill.ALARM) return;
        bindCharging(plugged, pct);
        setPill(Pill.CHARGING);
        h.removeCallbacks(pillBack);
        h.postDelayed(pillBack, 3000);
    }

    void setMedia(Media m) {
        media = (m != null && prefs.getBoolean("media", true)) ? m : null;
        bindMedia();
        if (media == null && cardMode == Card.MEDIA) hideCard();
        if (pill == Pill.IDLE || pill == Pill.MEDIA) goBasePill();
    }

    void showAlarm(Live a) {
        if (!prefs.getBoolean("timers", true)) return;
        boolean isNew = alarm == null || !alarm.key.equals(a.key);
        alarm = a;
        bindAlarm();
        goBasePill();
        if (isNew) showCard(Card.ALARM, false);
    }

    void clearAlarm(String key) {
        if (alarm == null || (key != null && !alarm.key.equals(key))) return;
        alarm = null;
        if (cardMode == Card.ALARM) hideCard();
        goBasePill();
    }

    String alarmKey() { return alarm == null ? null : alarm.key; }

    private boolean privacyOn() { return (privCam || privMic) && prefs.getBoolean("privacy", true); }

    void setPrivacy(boolean cam, boolean mic, String app, Drawable icon, long since) {
        boolean was = privacyOn();
        privCam = cam; privMic = mic; privApp = app; privIcon = icon; privSince = since;
        if (privacyOn() != was || pill == Pill.PRIVACY || pill == Pill.IDLE) goBasePill();
        else applyPill(true);
    }

    /** Alerte brève quand la caméra ou le micro s'allume. */
    void showPrivacyAlert(boolean isCam, String app, Drawable icon) {
        if (cardMode == Card.ALARM || cardMode == Card.MEDIA) return;
        boolean unknown = app == null || app.equals("inconnue");
        bindPrivacyCard(isCam, app, icon, isCam ? "Caméra activée" : "Micro activé",
                unknown ? (isCam ? "Une appli utilise la caméra" : "Une appli utilise le micro")
                        : "Appli au premier plan : " + app);
        showCard(Card.NOTIF, false);
        h.removeCallbacks(hideCardRunnable);
        h.postDelayed(hideCardRunnable, 3000);
    }

    private void showPrivacyDetails() {
        boolean isCam = privCam;
        String since = PrivacyMonitor.formatDur(System.currentTimeMillis() - privSince);
        String what = privCam && privMic ? "Caméra et micro actifs" : privCam ? "Caméra active" : "Micro actif";
        boolean unknown = privApp == null || privApp.equals("inconnue");
        bindPrivacyCard(isCam, privApp, privIcon, what,
                "Depuis " + since + (unknown ? "" : " · appli au premier plan au démarrage : " + privApp)
                        + ". Android ne permet pas de savoir avec certitude quelle appli s'en sert.");
        showCard(Card.NOTIF, true);
    }

    private void bindPrivacyCard(boolean isCam, String app, Drawable icon, String title, String text) {
        notifApp.setText("Confidentialité");
        notifTitle.setText(title);
        notifText.setText(text);
        notifText.setVisibility(VISIBLE);
        if (icon != null) notifIcon.setImageDrawable(icon);
        else {
            GradientDrawable d = new GradientDrawable();
            d.setShape(GradientDrawable.OVAL);
            d.setColor(isCam ? GREEN : ORANGE);
            d.setSize(dp(44), dp(44));
            notifIcon.setImageDrawable(d);
        }
        notifIntent = null;
    }

    // ------------------------------------------------------------ pilule

    private void goBasePill() {
        h.removeCallbacks(pillBack);
        setPill(alarm != null ? Pill.ALARM : media != null ? Pill.MEDIA : privacyOn() ? Pill.PRIVACY : Pill.IDLE);
    }

    private void setPill(Pill p) {
        pill = p;
        applyPill(true);
    }

    private Card expandable() {
        if (alarm != null) return Card.ALARM;
        if (media != null) return Card.MEDIA;
        return Card.NONE;
    }

    private void onPillTap() {
        if (cardMode != Card.NONE) { hideCard(); return; }
        Card c = expandable();
        if (pill == Pill.CHARGING) { goBasePill(); return; }
        if (c != Card.NONE) showCard(c, true);
        else if (privacyOn()) showPrivacyDetails();
        else animateTo(curW + dp(16), curH + dp(4), (curH + dp(4)) / 2f, 160, () -> applyPill(true)); // petit rebond
    }

    private boolean isLandscape() {
        return getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
    }

    private boolean islandOff() { return isLandscape() || !prefs.getBoolean("enabled", true); }

    /** largeur, hauteur, rayon de la pilule */
    private float[] target(Pill p) {
        float pillH = holeH + 2 * dp(prefs.getInt("pad", 5));
        // Au repos : un simple cercle autour de la caméra (+ largeur réglable en option)
        float idleW = Math.max(holeW + 2 * dp(prefs.getInt("pad", 5)), pillH) + dp(prefs.getInt("idle_extra", 0));
        if (p == Pill.IDLE) return new float[]{idleW, pillH, pillH / 2f};
        if (p == Pill.PRIVACY) return new float[]{idleW + dp(40), pillH, pillH / 2f};
        float activeW = Math.max(idleW, dp(prefs.getInt("active_w", 200)));
        return new float[]{activeW, pillH, pillH / 2f};
    }

    private void applyPill(boolean animate) {
        if (!attached) return;
        boolean hideIdle = !prefs.getBoolean("always", true) && pill == Pill.IDLE;
        boolean hidden = islandOff() || hideIdle;

        compactLeftImg.clearColorFilter();
        boolean showCompact = true;
        switch (pill) {
            case MEDIA:
                if (media != null && media.art != null) compactLeftImg.setImageBitmap(media.art);
                else compactLeftImg.setImageResource(android.R.drawable.ic_media_play);
                compactRightText.setVisibility(GONE);
                compactBars.setVisibility(VISIBLE);
                break;
            case CHARGING:
                compactRightText.setVisibility(VISIBLE);
                compactBars.setVisibility(GONE);
                break;
            case ALARM:
                if (alarm != null && alarm.icon != null) compactLeftImg.setImageDrawable(alarm.icon);
                else compactLeftImg.setImageResource(android.R.drawable.ic_lock_idle_alarm);
                compactLeftImg.setColorFilter(ORANGE);
                compactRightText.setText(alarm == null ? "" : alarmValue(alarm));
                compactRightText.setTextColor(ORANGE);
                compactRightText.setVisibility(VISIBLE);
                compactBars.setVisibility(GONE);
                break;
            default: showCompact = false;
        }
        // point caméra / micro
        boolean dot = privacyOn();
        dotBg.setColor(privCam ? GREEN : ORANGE);
        privacyDot.setVisibility(dot ? VISIBLE : GONE);
        compactLayer.setPadding(dp(8), 0, dot ? dp(26) : dp(12), 0);
        if (dot && dotPulse == null) {
            dotPulse = ValueAnimator.ofFloat(1f, 0.45f);
            dotPulse.setDuration(900);
            dotPulse.setRepeatMode(ValueAnimator.REVERSE);
            dotPulse.setRepeatCount(ValueAnimator.INFINITE);
            dotPulse.addUpdateListener(a -> privacyDot.setAlpha((float) a.getAnimatedValue()));
            dotPulse.start();
        } else if (!dot && dotPulse != null) { dotPulse.cancel(); dotPulse = null; }
        if (showCompact) {
            compactLayer.setVisibility(VISIBLE);
            compactLayer.animate().alpha(1f).setStartDelay(animate ? 120 : 0).setDuration(animate ? 180 : 0).start();
        } else if (compactLayer.getVisibility() == VISIBLE) {
            compactLayer.animate().alpha(0f).setStartDelay(0).setDuration(animate ? 90 : 0)
                    .withEndAction(() -> { if (compactLayer.getAlpha() == 0f) compactLayer.setVisibility(GONE); }).start();
        }

        if (hidden) lp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        else lp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        setAlpha(hidden ? 0f : 1f);

        float[] t = target(pill);
        if (animate) animateTo(t[0], t[1], t[2], 420, null);
        else { if (anim != null) anim.cancel(); curW = t[0]; curH = t[1]; curR = t[2]; pushLayout(); }
        compactBars.setPlaying(media != null && media.playing);
    }

    private void animateTo(float w, float hgt, float r, long dur, Runnable end) {
        if (anim != null) anim.cancel();
        final float w0 = curW, h0 = curH, r0 = curR;
        anim = ValueAnimator.ofFloat(0f, 1f);
        anim.setDuration(dur);
        anim.setInterpolator(new OvershootInterpolator(1.15f));
        anim.addUpdateListener(a -> {
            float f = (float) a.getAnimatedValue();
            curW = w0 + (w - w0) * f;
            curH = Math.max(dp(10), h0 + (hgt - h0) * f);
            curR = Math.max(0, r0 + (r - r0) * Math.min(1f, f));
            pushLayout();
        });
        if (end != null) anim.addListener(new android.animation.AnimatorListenerAdapter() {
            boolean cancelled;
            @Override public void onAnimationCancel(android.animation.Animator a) { cancelled = true; }
            @Override public void onAnimationEnd(android.animation.Animator a) { if (!cancelled) end.run(); }
        });
        anim.start();
    }

    private int pillY() { return Math.max(0, holeTop + dp(prefs.getInt("off_y", 0))); }
    private int pillCx() { return holeCx + dp(prefs.getInt("off_x", 0)); }

    private void pushLayout() {
        lp.width = Math.round(curW);
        lp.height = Math.round(curH);
        lp.x = Math.round(pillCx() - curW / 2f);
        lp.y = pillY();
        bg.setCornerRadius(Math.min(curR, curH / 2f));
        invalidateOutline();
        if (attached) { try { wm.updateViewLayout(this, lp); } catch (Exception ignored) { } }
    }

    private void computeGeometry() {
        int screenW = getResources().getDisplayMetrics().widthPixels;
        int pad = dp(prefs.getInt("pad", 5));
        Rect hole = null;
        try {
            WindowInsets in = wm.getMaximumWindowMetrics().getWindowInsets();
            DisplayCutout dc = in.getDisplayCutout();
            if (dc != null && !dc.getBoundingRectTop().isEmpty()) hole = dc.getBoundingRectTop();
        } catch (Exception ignored) { }
        if (hole != null) {
            holeCx = hole.centerX();
            holeH = hole.height();
            holeW = hole.width();
            holeTop = Math.max(0, hole.top - pad);
            if (holeH > dp(44)) holeH = dp(30);
            if (holeW > dp(60)) holeW = holeH; // découpe déclarée trop large : on reste sur le trou
        } else {
            holeCx = screenW / 2;
            holeH = dp(26);
            holeW = dp(26);
            holeTop = dp(6);
        }
    }

    // ------------------------------------------------------------ carte flottante

    private void layoutCard() {
        int screenW = getResources().getDisplayMetrics().widthPixels;
        float pillH = target(Pill.IDLE)[1];
        cardLp.width = screenW - 2 * dp(10);
        cardLp.x = (screenW - cardLp.width) / 2;
        cardLp.y = Math.round(pillY() + pillH + dp(8)); // détachée de la pilule
        if (cardAttached) { try { wm.updateViewLayout(card, cardLp); } catch (Exception ignored) { } }
    }

    private void showCard(Card c, boolean byUser) {
        if (c == Card.NONE || islandOff() || !cardAttached) return;
        if (c == Card.NOTIF || byUser) haptic();
        boolean wasHidden = cardMode == Card.NONE;
        cardMode = c;
        userExpanded = byUser;
        View show = c == Card.NOTIF ? notifLayer : c == Card.MEDIA ? mediaLayer : alarmLayer;
        if (c == Card.MEDIA) { bindMedia(); h.removeCallbacks(tick); h.post(tick); }
        if (c == Card.ALARM) bindAlarm();
        for (View v : cardLayers()) {
            if (v == show) { v.setVisibility(VISIBLE); v.setAlpha(0f); v.animate().alpha(1f).setStartDelay(wasHidden ? 80 : 0).setDuration(200).start(); }
            else v.setVisibility(GONE);
        }
        h.removeCallbacks(hideCardRunnable);
        if (c == Card.MEDIA || (c == Card.ALARM && byUser)) h.postDelayed(hideCardRunnable, 15000);
        else if (c == Card.NOTIF && byUser) h.postDelayed(hideCardRunnable, 8000);

        cardLp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        layoutCard();
        card.animate().cancel();
        if (wasHidden) {
            // la carte "sort" de la pilule : départ réduit, centré sous la caméra
            card.setVisibility(VISIBLE);
            card.setPivotX(pillCx() - cardLp.x);
            card.setPivotY(0);
            card.setScaleX(0.35f);
            card.setScaleY(0.2f);
            card.setTranslationY(-dp(14));
            card.setAlpha(0f);
            card.animate().scaleX(1f).scaleY(1f).translationY(0).alpha(1f)
                    .setStartDelay(0).setDuration(420).setInterpolator(new OvershootInterpolator(1.05f)).withEndAction(null).start();
            // petite pulsation de la pilule
            float[] t = target(pill);
            animateTo(t[0] + dp(10), t[1] + dp(2), (t[1] + dp(2)) / 2f, 140, () -> applyPill(true));
        }
        updateScrim();
    }

    private void hideCard() {
        h.removeCallbacks(hideCardRunnable);
        h.removeCallbacks(tick);
        if (cardMode == Card.NONE) return;
        cardMode = Card.NONE;
        userExpanded = false;
        updateScrim();
        cardLp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        if (cardAttached) { try { wm.updateViewLayout(card, cardLp); } catch (Exception ignored) { } }
        card.animate().cancel();
        card.setPivotX(pillCx() - cardLp.x);
        card.animate().scaleX(0.5f).scaleY(0.3f).translationY(-dp(14)).alpha(0f)
                .setStartDelay(0).setDuration(220).setInterpolator(new DecelerateInterpolator())
                .withEndAction(() -> { if (cardMode == Card.NONE) card.setVisibility(GONE); }).start();
    }

    private void onCardTap() {
        switch (cardMode) {
            case NOTIF:
                if (notifIntent != null) sendPending(notifIntent);
                hideCard();
                break;
            case MEDIA: // ouvre l'appli de musique
                if (media != null && media.controller != null && media.controller.getSessionActivity() != null)
                    sendPending(media.controller.getSessionActivity());
                hideCard();
                break;
            default: break;
        }
    }

    private void updateScrim() {
        boolean want = userExpanded && cardMode != Card.NONE && !islandOff();
        if (want == scrimOn || !scrimAttached) return;
        scrimOn = want;
        if (want) {
            scrimLp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            scrimLp.width = WindowManager.LayoutParams.MATCH_PARENT;
            scrimLp.height = WindowManager.LayoutParams.MATCH_PARENT;
        } else {
            scrimLp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            scrimLp.width = 1;
            scrimLp.height = 1;
        }
        try { wm.updateViewLayout(scrim, scrimLp); } catch (Exception ignored) { }
    }

    // ------------------------------------------------------------ contenus

    private void bindCharging(boolean plugged, int pct) {
        compactLeftImg.setImageDrawable(new BoltDrawable(plugged ? 0xFF30D158 : 0xFF8E8E93));
        compactRightText.setText(pct + " %");
        compactRightText.setTextColor(plugged ? 0xFF30D158 : (pct <= 20 ? 0xFFFF453A : Color.WHITE));
    }

    private void bindMedia() {
        if (media == null) return;
        mediaTitle.setText(media.title);
        mediaArtist.setText(media.artist == null ? "" : media.artist);
        if (media.art != null) { mediaArt.setImageBitmap(media.art); if (pill == Pill.MEDIA) compactLeftImg.setImageBitmap(media.art); }
        else mediaArt.setImageResource(android.R.drawable.ic_media_play);
        btnPlay.setImageDrawable(new Glyph(media.playing ? Glyph.PAUSE : Glyph.PLAY, dp(34)));
        int accent = accentOf(media.art);
        compactBars.setColor(accent);
        mediaBars.setColor(accent);
        compactBars.setPlaying(media.playing);
        mediaBars.setPlaying(media.playing);
        updateProgress();
    }

    private void bindAlarm() {
        Live l = alarm;
        if (l == null) return;
        alarmTitle.setText(l.title == null ? "Alarme" : l.title);
        alarmTime.setText(alarmValue(l));
        if (l.icon != null) alarmIcon.setImageDrawable(l.icon);
        else alarmIcon.setImageResource(android.R.drawable.ic_lock_idle_alarm);
        alarmActions.removeAllViews();
        int n = Math.min(3, l.actions.size());
        for (int i = 0; i < n; i++) {
            Live.Action a = l.actions.get(i);
            TextView b = text(getContext(), 14, i == 0 ? Color.BLACK : Color.WHITE, true);
            b.setText(a.title);
            b.setGravity(Gravity.CENTER);
            GradientDrawable pillBg = new GradientDrawable();
            pillBg.setCornerRadius(dp(21));
            pillBg.setColor(i == 0 ? ORANGE : 0xFF2C2C2E);
            b.setBackground(pillBg);
            b.setOnClickListener(v -> { haptic(); if (a.pi != null) sendPending(a.pi); else clearAlarm(null); });
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, -1, 1f);
            if (i > 0) blp.leftMargin = dp(8);
            alarmActions.addView(b, blp);
        }
        alarmActions.setVisibility(n == 0 ? GONE : VISIBLE);
    }

    private static final java.util.regex.Pattern TIME = java.util.regex.Pattern.compile("\\d{1,2}(:\\d{2}){1,2}");

    private static String alarmValue(Live l) {
        for (String s : new String[]{l.shortText, l.text, l.title, l.subText}) {
            if (s == null) continue;
            java.util.regex.Matcher m = TIME.matcher(s);
            if (m.find()) return m.group();
        }
        return new java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(new java.util.Date());
    }

    private void updateProgress() {
        if (media == null || media.controller == null || media.duration <= 0) { mediaProgress.setProgress(0); return; }
        PlaybackState ps = media.controller.getPlaybackState();
        if (ps == null) return;
        long pos = ps.getPosition();
        if (ps.getState() == PlaybackState.STATE_PLAYING) {
            pos += (long) ((SystemClock.elapsedRealtime() - ps.getLastPositionUpdateTime()) * ps.getPlaybackSpeed());
        }
        mediaProgress.setProgress((int) Math.max(0, Math.min(1000, pos * 1000 / media.duration)));
    }

    private void transport(int which) {
        if (media == null) return;
        haptic();
        if (media.controller == null) { // version Lite : touches multimédia envoyées à l'appli audio active
            int code = which == 0 ? android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS
                     : which == 2 ? android.view.KeyEvent.KEYCODE_MEDIA_NEXT
                     : android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE;
            android.media.AudioManager am = (android.media.AudioManager) getContext().getSystemService(Context.AUDIO_SERVICE);
            am.dispatchMediaKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, code));
            am.dispatchMediaKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, code));
            if (which == 1) { media.playing = !media.playing; bindMedia(); }
            h.removeCallbacks(hideCardRunnable);
            h.postDelayed(hideCardRunnable, 15000);
            return;
        }
        MediaController.TransportControls tc = media.controller.getTransportControls();
        if (which == 0) tc.skipToPrevious();
        else if (which == 2) tc.skipToNext();
        else if (media.playing) tc.pause(); else tc.play();
        h.removeCallbacks(hideCardRunnable);
        h.postDelayed(hideCardRunnable, 15000);
    }

    private void sendPending(PendingIntent pi) {
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                ActivityOptions o = ActivityOptions.makeBasic();
                o.setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED);
                pi.send(getContext(), 0, null, null, null, null, o.toBundle());
            } else pi.send();
        } catch (Exception ignored) { }
    }

    private static int accentOf(Bitmap b) {
        if (b == null) return Color.WHITE;
        try {
            int c = Bitmap.createScaledBitmap(b, 1, 1, true).getPixel(0, 0);
            float[] hsv = new float[3];
            Color.colorToHSV(c, hsv);
            hsv[1] = Math.min(1f, hsv[1] * 1.3f);
            hsv[2] = Math.max(0.75f, hsv[2]);
            return Color.HSVToColor(hsv);
        } catch (Exception e) { return Color.WHITE; }
    }

    // ------------------------------------------------------------ utilitaires

    private void haptic() {
        if (prefs.getBoolean("haptics", true)) performHapticFeedback(HapticFeedbackConstants.CONFIRM);
    }

    private int dp(float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }

    private static TextView text(Context c, int sp, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        if (bold) t.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        return t;
    }

    private static ImageView roundImage(Context c, float radius) {
        ImageView iv = new ImageView(c);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        iv.setClipToOutline(true);
        iv.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline o) { o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), radius); }
        });
        return iv;
    }

    private ImageView button(Context c, Drawable d, OnClickListener l) {
        ImageView b = new ImageView(c);
        b.setImageDrawable(d);
        b.setScaleType(ImageView.ScaleType.CENTER);
        b.setOnClickListener(l);
        return b;
    }

    /** Petites barres d'égaliseur animées. */
    static class BarsView extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private boolean playing;
        private final RectF r = new RectF();
        BarsView(Context c) { super(c); p.setColor(Color.WHITE); }
        void setColor(int c) { p.setColor(c); invalidate(); }
        void setPlaying(boolean pl) { playing = pl; invalidate(); }
        @Override protected void onDraw(Canvas c) {
            int n = 4;
            float w = getWidth(), hh = getHeight();
            float bw = w / (n * 2 - 1);
            double t = SystemClock.uptimeMillis() / 1000.0;
            for (int i = 0; i < n; i++) {
                float f = playing ? (float) (0.35 + 0.65 * Math.abs(Math.sin(t * (3.1 + i * 1.7) + i * 1.3))) : 0.2f;
                float bh = Math.max(bw, hh * f);
                float x = i * bw * 2;
                r.set(x, (hh - bh) / 2f, x + bw, (hh + bh) / 2f);
                c.drawRoundRect(r, bw / 2, bw / 2, p);
            }
            if (playing && isShown()) postInvalidateOnAnimation();
        }
    }

    /** Icônes de lecture pleines, blanches, sans contour. */
    static class Glyph extends Drawable {
        static final int PLAY = 0, PAUSE = 1, PREV = 2, NEXT = 3;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int type, size;
        Glyph(int type, int size) {
            this.type = type; this.size = size;
            p.setColor(Color.WHITE);
            p.setStyle(Paint.Style.FILL);
            p.setPathEffect(new android.graphics.CornerPathEffect(size * 0.08f));
        }
        @Override public void draw(Canvas c) {
            Rect b = getBounds();
            float s = Math.min(b.width(), b.height()), x = b.left + (b.width() - s) / 2f, y = b.top + (b.height() - s) / 2f;
            android.graphics.Path path = new android.graphics.Path();
            switch (type) {
                case PLAY:
                    path.moveTo(x + s * 0.22f, y + s * 0.10f);
                    path.lineTo(x + s * 0.90f, y + s * 0.50f);
                    path.lineTo(x + s * 0.22f, y + s * 0.90f);
                    path.close();
                    c.drawPath(path, p);
                    break;
                case PAUSE: {
                    float r = s * 0.06f;
                    c.drawRoundRect(x + s * 0.20f, y + s * 0.12f, x + s * 0.40f, y + s * 0.88f, r, r, p);
                    c.drawRoundRect(x + s * 0.60f, y + s * 0.12f, x + s * 0.80f, y + s * 0.88f, r, r, p);
                    break;
                }
                default: { // deux triangles accolés, vers la gauche (PREV) ou la droite (NEXT)
                    boolean next = type == NEXT;
                    float[][] tris = {{0.04f, 0.50f}, {0.48f, 0.94f}};
                    for (float[] t : tris) {
                        float a = t[0], bb = t[1];
                        android.graphics.Path tp = new android.graphics.Path();
                        if (next) {
                            tp.moveTo(x + s * a, y + s * 0.18f);
                            tp.lineTo(x + s * bb, y + s * 0.50f);
                            tp.lineTo(x + s * a, y + s * 0.82f);
                        } else {
                            tp.moveTo(x + s * (1 - a), y + s * 0.18f);
                            tp.lineTo(x + s * (1 - bb), y + s * 0.50f);
                            tp.lineTo(x + s * (1 - a), y + s * 0.82f);
                        }
                        tp.close();
                        c.drawPath(tp, p);
                    }
                }
            }
        }
        @Override public void setAlpha(int a) { p.setAlpha(a); }
        @Override public void setColorFilter(android.graphics.ColorFilter cf) { p.setColorFilter(cf); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
        @Override public int getIntrinsicWidth() { return size; }
        @Override public int getIntrinsicHeight() { return size; }
    }

    /** Éclair de charge. */
    static class BoltDrawable extends Drawable {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        BoltDrawable(int color) { p.setColor(color); }
        @Override public void draw(Canvas c) {
            Rect b = getBounds();
            float w = b.width(), hh = b.height();
            android.graphics.Path path = new android.graphics.Path();
            path.moveTo(b.left + w * 0.58f, b.top);
            path.lineTo(b.left + w * 0.18f, b.top + hh * 0.58f);
            path.lineTo(b.left + w * 0.47f, b.top + hh * 0.58f);
            path.lineTo(b.left + w * 0.38f, b.bottom);
            path.lineTo(b.left + w * 0.82f, b.top + hh * 0.40f);
            path.lineTo(b.left + w * 0.52f, b.top + hh * 0.40f);
            path.close();
            c.drawPath(path, p);
        }
        @Override public void setAlpha(int a) { p.setAlpha(a); }
        @Override public void setColorFilter(android.graphics.ColorFilter cf) { p.setColorFilter(cf); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
        @Override public int getIntrinsicWidth() { return 64; }
        @Override public int getIntrinsicHeight() { return 64; }
    }
}
