package com.antoine.island;

import android.animation.ValueAnimator;
import android.app.ActivityOptions;
import android.app.KeyguardManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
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
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;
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
import android.widget.SeekBar;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * L'île : un aperçu bref qui complète Android sans faire doublon.
 *
 * Règles :
 *  - une seule information à la fois ;
 *  - un nouveau message ou la mise en charge remplace le contenu pendant 4 s, puis le précédent revient ;
 *  - hors alertes : musique > téléchargement > batterie des écouteurs ;
 *  - messages : icône de l'appli + compteur uniquement (jamais de contenu, d'expéditeur ni d'objet) ;
 *  - appui = agrandir, appui long = ouvrir l'appli, balayage gauche/droite = info suivante (en boucle),
 *    balayage vers le bas = volet de notifications ; la vue agrandie se replie après 5 s sans interaction ;
 *  - masquée quand le téléphone est verrouillé, en plein écran (vidéo, jeu) et en paysage.
 */
public class IslandView extends FrameLayout {

    public static class Media {
        String title, artist, pkg;
        Bitmap art;
        boolean playing;
        long duration;
        MediaController controller;
    }

    public static class Download {
        String key, pkg, appName;
        Drawable icon;
        int progress, max;
        boolean indeterminate;
        PendingIntent content;
    }

    public static class Headset {
        String address, name;
        int level;       // 0..100
        Bitmap image;    // image choisie par l'utilisateur pour cet appareil (facultatif)
        boolean earbuds; // écouteurs intra (sinon casque)
    }

    /** Alerte météo à venir (averse, orage, rafales, neige). */
    public static class Weather {
        static final int SHOWER = 1, HEAVY_RAIN = 2, SNOW = 3, WIND = 4, STORM = 5;
        int type;
        String title;   // « Averse », « Orage »…
        String detail;  // « dans 15 min », « jusqu'à 75 km/h »…
        String shortText; // pour la pilule : « 15 min »
    }

    /** Informations persistantes, dans l'ordre de la boucle de balayage. */
    enum Kind { MUSIC, HEADSET, DOWNLOAD, WEATHER }
    enum Alert { NONE, MESSAGE, CHARGING, HEADSET, WEATHER }

    private static final long ALERT_MS = 4000;
    private static final long COLLAPSE_MS = 5000;
    private static final int GREEN = 0xFF30D158;

    private final WindowManager wm;
    private final SharedPreferences prefs;
    private final Handler h = new Handler(Looper.getMainLooper());
    private final int windowType;
    private boolean attached;

    // ---- pilule
    private final WindowManager.LayoutParams lp;
    private final GradientDrawable bg = new GradientDrawable();
    private ValueAnimator anim;
    private float curW, curH, curR;
    private int holeCx, holeTop, holeH, holeW;
    private final LinearLayout compactLayer;
    private final ImageView compactLeftImg;
    private final TextView compactRightText, badgeText;
    private final BarsView compactBars;
    private final RingView compactRing;

    // ---- vue agrandie (carte flottante détachée)
    private final CardView card;
    private final WindowManager.LayoutParams cardLp;
    private boolean cardOpen, cardAttached;
    private Kind cardKind;

    private final LinearLayout mediaLayer;
    private final ImageView mediaArt;
    private final TextView mediaTitle, mediaArtist;
    private final BarsView mediaBars;
    private final SeekBar mediaSeek;
    private final ImageView btnPlay;
    private boolean seeking;

    private final LinearLayout headsetLayer;
    private final TextView headsetName, headsetLevel;
    private final RingView headsetRing;

    private final LinearLayout weatherLayer;
    private final ImageView weatherIcon;
    private final TextView weatherTitle, weatherDetail;

    private final LinearLayout downloadLayer;
    private final ImageView downloadIcon;
    private final TextView downloadApp, downloadPct;
    private final ProgressBar downloadBar;

    private final LinearLayout dots;
    private final GradientDrawable cbg = new GradientDrawable();
    // couleurs de la vue agrandie (Material You si activé, sinon noir et blanc)
    private int cSurface = Color.BLACK, cOutline = 0xFF2C2C2E, cAccent = Color.WHITE,
            cText = Color.WHITE, cTextVar = 0xFF8E8E93, cDotOff = 0xFF48484A, cTrack = 0xFF3A3A3C;

    // ---- couche invisible : un toucher ailleurs replie la vue agrandie
    private final View scrim;
    private final WindowManager.LayoutParams scrimLp;
    private boolean scrimOn, scrimAttached;

    // ---- état
    private Media media;
    private Headset headset;
    private Download download;
    private Weather weather;
    private boolean shadeOpen;           // volet de notifications ouvert : l'île se réduit
    private Kind selected;               // info choisie par balayage
    private Alert alert = Alert.NONE;
    private boolean alertPlugged;
    private int alertPct;
    private int unreadTotal;
    private String unreadPkg;
    private Drawable unreadIcon;
    private boolean locked, fullscreen;

    private final Runnable endAlert = () -> { alert = Alert.NONE; refresh(true); };
    private final Runnable collapse = this::closeCard;
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            updateProgress();
            if (cardOpen && cardKind == Kind.MUSIC) h.postDelayed(this, 500);
        }
    };
    private final SharedPreferences.OnSharedPreferenceChangeListener prefListener =
            (p, k) -> { if ("island_theme".equals(k)) applyTheme(); computeGeometry(); refresh(false); layoutCard(); };

    /**
     * Verrouillage : masquée dès l'extinction de l'écran, et elle ne revient qu'une fois le
     * téléphone réellement déverrouillé (USER_PRESENT, ou écran de verrouillage disparu).
     * À l'allumage, l'écran de verrouillage n'est pas toujours déjà signalé : on revérifie ensuite.
     */
    private final BroadcastReceiver screenReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            String a = i.getAction();
            if (Intent.ACTION_USER_PRESENT.equals(a)) { setLocked(false); return; }
            setLocked(true);
            if (Intent.ACTION_SCREEN_ON.equals(a)) {
                for (long d : new long[]{400, 1200, 3000}) h.postDelayed(IslandView.this::checkUnlocked, d);
            }
        }
    };

    private boolean keyguardShown() {
        KeyguardManager km = (KeyguardManager) getContext().getSystemService(Context.KEYGUARD_SERVICE);
        PowerManager pm = (PowerManager) getContext().getSystemService(Context.POWER_SERVICE);
        return (km != null && km.isKeyguardLocked()) || (pm != null && !pm.isInteractive());
    }

    private void checkUnlocked() { setLocked(keyguardShown()); }

    private void setLocked(boolean l) {
        if (l == locked) return;
        locked = l;
        refresh(true);
    }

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
        compactLayer.setPadding(dp(8), 0, dp(10), 0);
        compactLeftImg = roundImage(ctx, dp(6));
        compactLayer.addView(compactLeftImg, new LinearLayout.LayoutParams(dp(22), dp(22)));
        compactLayer.addView(new View(ctx), new LinearLayout.LayoutParams(0, 1, 1f));
        compactRightText = text(ctx, 13, Color.WHITE, true);
        compactRightText.setFontFeatureSettings("tnum");
        compactLayer.addView(compactRightText);
        badgeText = text(ctx, 12, Color.WHITE, true);
        badgeText.setGravity(Gravity.CENTER);
        badgeText.setMinWidth(dp(20));
        badgeText.setPadding(dp(6), 0, dp(6), 0);
        GradientDrawable bb = new GradientDrawable();
        bb.setColor(0xFFFF3B30);
        bb.setCornerRadius(dp(10));
        badgeText.setBackground(bb);
        compactLayer.addView(badgeText, new LinearLayout.LayoutParams(-2, dp(20)));
        compactBars = new BarsView(ctx);
        compactLayer.addView(compactBars, new LinearLayout.LayoutParams(dp(20), dp(16)));
        compactRing = new RingView(ctx);
        LinearLayout.LayoutParams crlp = new LinearLayout.LayoutParams(dp(20), dp(20));
        crlp.leftMargin = dp(6);
        compactLayer.addView(compactRing, crlp);
        compactLayer.setAlpha(0f);
        compactLayer.setVisibility(GONE);
        addView(compactLayer, new LayoutParams(-1, -1));

        GestureDetector pillGd = new GestureDetector(ctx, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(MotionEvent e) { return true; }
            @Override public boolean onSingleTapConfirmed(MotionEvent e) { onPillTap(); return true; }
            @Override public void onLongPress(MotionEvent e) { openCurrentApp(); }
            @Override public boolean onFling(MotionEvent a, MotionEvent b, float vx, float vy) { return onSwipe(vx, vy); }
        });
        setOnTouchListener((v, e) -> pillGd.onTouchEvent(e));
        // Plein écran (vidéo, jeu) : la barre d'état est masquée → on masque l'île
        lp = overlayParams(1, 1);
        lp.setTitle("DynamicIsland");

        // ================= vue agrandie =================
        card = new CardView(ctx);
        cbg.setCornerRadius(dp(30));
        card.setBackground(cbg);
        card.setClipToOutline(true);
        card.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline o) { o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(30)); }
        });
        card.setVisibility(GONE);
        LinearLayout cardCol = new LinearLayout(ctx);
        cardCol.setOrientation(LinearLayout.VERTICAL);
        card.addView(cardCol, new FrameLayout.LayoutParams(-1, -2));
        FrameLayout content = new FrameLayout(ctx);
        cardCol.addView(content, new LinearLayout.LayoutParams(-1, -2));

        // -- musique / vidéo
        mediaLayer = new LinearLayout(ctx);
        mediaLayer.setOrientation(LinearLayout.VERTICAL);
        mediaLayer.setPadding(dp(18), dp(16), dp(18), dp(4));
        LinearLayout row = new LinearLayout(ctx);
        row.setGravity(Gravity.CENTER_VERTICAL);
        mediaArt = new ImageView(ctx);
        mediaArt.setScaleType(ImageView.ScaleType.FIT_CENTER);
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
        mediaSeek = new SeekBar(ctx);
        mediaSeek.setMax(1000);
        mediaSeek.setProgressTintList(ColorStateList.valueOf(Color.WHITE));
        mediaSeek.setProgressBackgroundTintList(ColorStateList.valueOf(0xFF3A3A3C));
        mediaSeek.setThumbTintList(ColorStateList.valueOf(Color.WHITE));
        mediaSeek.setSplitTrack(false);
        mediaSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean fromUser) { if (fromUser) scheduleCollapse(); }
            @Override public void onStartTrackingTouch(SeekBar s) { seeking = true; }
            @Override public void onStopTrackingTouch(SeekBar s) {
                seeking = false;
                if (media != null && media.controller != null && media.duration > 0)
                    media.controller.getTransportControls().seekTo(media.duration * s.getProgress() / 1000);
            }
        });
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, dp(32));
        slp.topMargin = dp(8);
        mediaLayer.addView(mediaSeek, slp);
        LinearLayout ctl = new LinearLayout(ctx);
        ctl.setGravity(Gravity.CENTER);
        ImageView btnPrev = button(ctx, new Glyph(Glyph.PREV, dp(26)), v -> transport(0));
        btnPlay = button(ctx, new Glyph(Glyph.PAUSE, dp(34)), v -> transport(1));
        ImageView btnNext = button(ctx, new Glyph(Glyph.NEXT, dp(26)), v -> transport(2));
        ctl.addView(btnPrev, new LinearLayout.LayoutParams(dp(64), dp(48)));
        ctl.addView(btnPlay, new LinearLayout.LayoutParams(dp(80), dp(48)));
        ctl.addView(btnNext, new LinearLayout.LayoutParams(dp(64), dp(48)));
        mediaLayer.addView(ctl, new LinearLayout.LayoutParams(-1, -2));

        // -- écouteurs : bague de batterie façon widget iOS, en style Material
        headsetLayer = new LinearLayout(ctx);
        headsetLayer.setOrientation(LinearLayout.HORIZONTAL);
        headsetLayer.setGravity(Gravity.CENTER_VERTICAL);
        headsetLayer.setPadding(dp(20), dp(16), dp(20), dp(12));
        headsetRing = new RingView(ctx);
        headsetLayer.addView(headsetRing, new LinearLayout.LayoutParams(dp(72), dp(72)));
        LinearLayout htxt = new LinearLayout(ctx);
        htxt.setOrientation(LinearLayout.VERTICAL);
        htxt.setPadding(dp(16), 0, dp(8), 0);
        headsetName = text(ctx, 15, Color.WHITE, true);
        headsetLevel = text(ctx, 28, GREEN, false);
        headsetLevel.setFontFeatureSettings("tnum");
        htxt.addView(headsetName);
        htxt.addView(headsetLevel);
        headsetLayer.addView(htxt, new LinearLayout.LayoutParams(0, -2, 1f));

        // -- météo
        weatherLayer = new LinearLayout(ctx);
        weatherLayer.setOrientation(LinearLayout.HORIZONTAL);
        weatherLayer.setGravity(Gravity.CENTER_VERTICAL);
        weatherLayer.setPadding(dp(20), dp(16), dp(20), dp(12));
        weatherIcon = new ImageView(ctx);
        weatherLayer.addView(weatherIcon, new LinearLayout.LayoutParams(dp(56), dp(56)));
        LinearLayout wtxt = new LinearLayout(ctx);
        wtxt.setOrientation(LinearLayout.VERTICAL);
        wtxt.setPadding(dp(16), 0, dp(8), 0);
        weatherTitle = text(ctx, 20, Color.WHITE, true);
        weatherDetail = text(ctx, 14, 0xFF8E8E93, false);
        wtxt.addView(weatherTitle);
        wtxt.addView(weatherDetail);
        weatherLayer.addView(wtxt, new LinearLayout.LayoutParams(0, -2, 1f));

        // -- téléchargement (aucun nom de fichier affiché)
        downloadLayer = new LinearLayout(ctx);
        downloadLayer.setOrientation(LinearLayout.VERTICAL);
        downloadLayer.setPadding(dp(20), dp(16), dp(20), dp(8));
        LinearLayout drow = new LinearLayout(ctx);
        drow.setGravity(Gravity.CENTER_VERTICAL);
        downloadIcon = roundImage(ctx, dp(8));
        drow.addView(downloadIcon, new LinearLayout.LayoutParams(dp(36), dp(36)));
        downloadApp = text(ctx, 15, Color.WHITE, true);
        downloadApp.setPadding(dp(12), 0, dp(8), 0);
        drow.addView(downloadApp, new LinearLayout.LayoutParams(0, -2, 1f));
        downloadPct = text(ctx, 22, Color.WHITE, false);
        downloadPct.setFontFeatureSettings("tnum");
        drow.addView(downloadPct);
        downloadLayer.addView(drow);
        downloadBar = hbar(ctx);
        LinearLayout.LayoutParams dblp = new LinearLayout.LayoutParams(-1, dp(6));
        dblp.topMargin = dp(14);
        downloadLayer.addView(downloadBar, dblp);

        for (View v : cardLayers()) { v.setVisibility(GONE); content.addView(v, new FrameLayout.LayoutParams(-1, -2)); }

        // -- repère de boucle
        dots = new LinearLayout(ctx);
        dots.setGravity(Gravity.CENTER);
        dots.setPadding(0, dp(2), 0, dp(12));
        cardCol.addView(dots, new LinearLayout.LayoutParams(-1, -2));

        cardLp = overlayParams(1, WindowManager.LayoutParams.WRAP_CONTENT);
        cardLp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        cardLp.setTitle("DynamicIslandCard");

        // ================= couche plein écran =================
        scrim = new View(ctx);
        scrim.setOnTouchListener((v, e) -> {
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) closeCard();
            return true; // consommé : pas de clic accidentel en dessous
        });
        scrimLp = overlayParams(1, 1);
        scrimLp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        scrimLp.setTitle("DynamicIslandScrim");
        applyTheme();
    }

    /** Couleurs de la vue agrandie : thème Material You du téléphone (relu à chaque ouverture). */
    private void applyTheme() {
        if (prefs.getBoolean("island_theme", true)) {
            Palette p = Palette.of(getContext());
            cSurface = p.islandSurface; cOutline = p.islandOutline; cAccent = p.islandAccent;
            cText = p.islandText; cTextVar = p.islandTextVariant; cDotOff = p.islandDotOff; cTrack = p.islandOutline;
        } else {
            cSurface = Color.BLACK; cOutline = 0xFF2C2C2E; cAccent = Color.WHITE;
            cText = Color.WHITE; cTextVar = 0xFF8E8E93; cDotOff = 0xFF48484A; cTrack = 0xFF3A3A3C;
        }
        cbg.setColor(cSurface);
        cbg.setStroke(Math.max(1, dp(1) / 2), cOutline);
        for (TextView t : new TextView[]{mediaTitle, headsetName, downloadApp, downloadPct, weatherTitle}) t.setTextColor(cText);
        weatherDetail.setTextColor(cTextVar);
        bindHeadset();
        bindWeather();
        mediaArtist.setTextColor(cTextVar);
        mediaSeek.setProgressTintList(ColorStateList.valueOf(cAccent));
        mediaSeek.setThumbTintList(ColorStateList.valueOf(cAccent));
        mediaSeek.setProgressBackgroundTintList(ColorStateList.valueOf(cTrack));
        downloadBar.setProgressBackgroundTintList(ColorStateList.valueOf(cTrack));
        downloadBar.setProgressTintList(ColorStateList.valueOf(cAccent));
        downloadBar.setIndeterminateTintList(ColorStateList.valueOf(cAccent));
        bindDots();
    }

    /** Carte qui relance le repli de 5 s à chaque interaction et gère les balayages, même sur ses boutons. */
    private class CardView extends FrameLayout {
        private final GestureDetector gd;
        private boolean downOnSeek;
        CardView(Context c) {
            super(c);
            gd = new GestureDetector(c, new GestureDetector.SimpleOnGestureListener() {
                @Override public void onLongPress(MotionEvent e) { openCurrentApp(); }
                @Override public boolean onFling(MotionEvent a, MotionEvent b, float vx, float vy) { return onSwipe(vx, vy); }
            });
        }
        @Override public boolean dispatchTouchEvent(MotionEvent e) {
            scheduleCollapse();
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
                Rect r = new Rect();
                mediaSeek.getGlobalVisibleRect(r);
                downOnSeek = mediaSeek.isShown() && r.contains((int) e.getRawX(), (int) e.getRawY());
            }
            if (!downOnSeek) gd.onTouchEvent(e);
            super.dispatchTouchEvent(e);
            return true;
        }
    }

    private WindowManager.LayoutParams overlayParams(int w, int hgt) {
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(w, hgt, windowType,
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

    private View[] cardLayers() { return new View[]{mediaLayer, headsetLayer, downloadLayer, weatherLayer}; }

    // ------------------------------------------------------------ cycle de vie

    void attach() {
        computeGeometry();
        float[] t = target(false);
        curW = t[0]; curH = t[1]; curR = t[2];
        pushLayout();
        layoutCard();
        // ordre d'empilement : couche plein écran < pilule < carte
        try { wm.addView(scrim, scrimLp); scrimAttached = true; } catch (Exception ignored) { }
        wm.addView(this, lp);
        attached = true;
        try { wm.addView(card, cardLp); cardAttached = true; } catch (Exception ignored) { }
        prefs.registerOnSharedPreferenceChangeListener(prefListener);
        IntentFilter f = new IntentFilter();
        f.addAction(Intent.ACTION_SCREEN_OFF);
        f.addAction(Intent.ACTION_SCREEN_ON);
        f.addAction(Intent.ACTION_USER_PRESENT);
        getContext().registerReceiver(screenReceiver, f);
        updateLocked();
    }

    void detach() {
        prefs.unregisterOnSharedPreferenceChangeListener(prefListener);
        try { getContext().unregisterReceiver(screenReceiver); } catch (Exception ignored) { }
        h.removeCallbacksAndMessages(null);
        if (anim != null) anim.cancel();
        for (View v : new View[]{card, this, scrim}) { try { wm.removeView(v); } catch (Exception ignored) { } }
        attached = cardAttached = scrimAttached = false;
    }

    void onConfigChanged() {
        applyTheme();
        computeGeometry();
        refresh(false);
        layoutCard();
    }

    private void updateLocked() {
        locked = keyguardShown();
        refresh(false);
    }

    /** Relit l'état du verrouillage (ouverture des réglages, changement de fenêtre). */
    void recheck() { checkUnlocked(); }

    /**
     * État des fenêtres système, transmis par le service d'accessibilité :
     * volet de notifications ouvert → l'île se réduit ; barre d'état masquée → plein écran.
     */
    void setWindowState(boolean shade, boolean fs) {
        if (!prefs.getBoolean("shrink_shade", true)) shade = false;
        boolean changed = shade != shadeOpen || fs != fullscreen;
        shadeOpen = shade;
        fullscreen = fs;
        if (shade && cardOpen) closeCard();
        if (changed) refresh(true);
    }

    // ------------------------------------------------------------ API publique

    void setMedia(Media m) {
        media = (m != null && prefs.getBoolean("media", true)) ? m : null;
        bindMedia();
        refresh(true);
    }

    void setDownload(Download d) {
        download = (d != null && prefs.getBoolean("downloads", true)) ? d : null;
        bindDownload();
        refresh(true);
    }

    /** announce = connexion : la batterie s'affiche une fois (4 s), ensuite seulement en appuyant sur l'île. */
    void setHeadset(Headset hs, boolean announce) {
        headset = (hs != null && prefs.getBoolean("headset", true)) ? hs : null;
        bindHeadset();
        if (announce && headset != null) showAlert(Alert.HEADSET);
        else { if (headset == null && alert == Alert.HEADSET) endAlert.run(); refresh(true); }
    }

    /** Météo : une averse ou une intempérie arrive (null = rien à signaler). */
    void setWeather(Weather w, boolean isNew) {
        weather = (w != null && prefs.getBoolean("weather", true)) ? w : null;
        bindWeather();
        if (isNew && weather != null) showAlert(Alert.WEATHER);
        else { if (weather == null && alert == Alert.WEATHER) endAlert.run(); refresh(true); }
    }

    private boolean headsetLow() {
        return headset != null && headset.level <= prefs.getInt("headset_low", 30);
    }

    /** Messages non lus : seulement l'icône de la dernière appli et le total. */
    void setUnread(String pkg, Drawable icon, int total, boolean isNew) {
        if (!prefs.getBoolean("messages", true)) total = 0;
        unreadTotal = total;
        unreadPkg = pkg;
        unreadIcon = icon;
        if (total <= 0 && alert == Alert.MESSAGE) { h.removeCallbacks(endAlert); alert = Alert.NONE; }
        if (isNew && total > 0) showAlert(Alert.MESSAGE);
        else refresh(true);
    }

    void showCharging(boolean plugged, int pct) {
        if (!prefs.getBoolean("charging", true) || !plugged) return;
        alertPlugged = true;
        alertPct = pct;
        showAlert(Alert.CHARGING);
    }

    /** Aperçu du mode actif pendant le réglage de sa largeur. */
    void previewActive(int pct) {
        alertPlugged = true;
        alertPct = pct;
        showAlert(Alert.CHARGING);
    }

    // ------------------------------------------------------------ logique d'affichage

    private boolean islandOff() {
        boolean landscape = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        return landscape || locked || (fullscreen && prefs.getBoolean("hide_fullscreen", true))
                || !prefs.getBoolean("enabled", true);
    }

    /** État lisible pour l'écran de réglages. */
    String stateDebug() {
        if (!attached) return "non affichée : fenêtre non créée";
        List<String> why = new ArrayList<>();
        if (!prefs.getBoolean("enabled", true)) why.add("désactivée");
        if (locked) why.add("téléphone verrouillé");
        if (fullscreen && prefs.getBoolean("hide_fullscreen", true)) why.add("plein écran détecté");
        if (getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE) why.add("paysage");
        if (!why.isEmpty()) return "masquée : " + TextUtils.join(", ", why);
        if (shadeOpen) return "réduite (volet ouvert)";
        Kind k = compactKind();
        return "affichée" + (k != null ? " (" + k.name().toLowerCase() + ")" : unreadTotal > 0 ? " (messages)" : " (repos)");
    }

    private List<Kind> available() {
        List<Kind> l = new ArrayList<>();
        if (media != null) l.add(Kind.MUSIC);
        if (headset != null) l.add(Kind.HEADSET);
        if (download != null) l.add(Kind.DOWNLOAD);
        if (weather != null) l.add(Kind.WEATHER);
        return l;
    }

    /**
     * Info affichée dans la pilule : celle choisie par balayage, sinon
     * musique > téléchargement > météo > écouteurs (seulement si leur batterie est faible).
     */
    private Kind compactKind() {
        List<Kind> a = available();
        if (selected != null && a.contains(selected)) return selected;
        if (a.contains(Kind.MUSIC)) return Kind.MUSIC;
        if (a.contains(Kind.DOWNLOAD)) return Kind.DOWNLOAD;
        if (a.contains(Kind.WEATHER)) return Kind.WEATHER;
        if (a.contains(Kind.HEADSET) && headsetLow()) return Kind.HEADSET;
        return null;
    }

    /** Info ouverte par un appui : celle de la pilule, sinon la première disponible (ex. écouteurs). */
    private Kind currentKind() {
        Kind k = compactKind();
        if (k != null) return k;
        List<Kind> a = available();
        return a.isEmpty() ? null : a.get(0);
    }

    private void showAlert(Alert a) {
        alert = a;
        if (a == Alert.MESSAGE || a == Alert.WEATHER) haptic();
        h.removeCallbacks(endAlert);
        h.postDelayed(endAlert, ALERT_MS);
        refresh(true);
    }

    private void refresh(boolean animate) {
        if (!attached) return;
        boolean hidden = islandOff();
        if (hidden && cardOpen) closeCard();

        Kind k = compactKind();
        boolean showsMessages = alert == Alert.MESSAGE && unreadTotal > 0;
        boolean alertOn = alert == Alert.CHARGING || showsMessages
                || (alert == Alert.HEADSET && headset != null) || (alert == Alert.WEATHER && weather != null);
        // volet de notifications ouvert : l'île se réduit autour de la caméra
        boolean idle = shadeOpen || !(alertOn || k != null || unreadTotal > 0);

        compactLeftImg.clearColorFilter();
        compactRightText.setVisibility(GONE);
        badgeText.setVisibility(GONE);
        compactBars.setVisibility(GONE);
        compactRing.setVisibility(GONE);
        if (alert == Alert.CHARGING) {
            compactLeftImg.setImageDrawable(new BoltDrawable(GREEN));
            compactRightText.setText(alertPct + " %");
            compactRightText.setTextColor(GREEN);
            compactRightText.setVisibility(VISIBLE);
        } else if (alert == Alert.HEADSET && headset != null) {
            showHeadsetCompact();
        } else if (alert == Alert.WEATHER && weather != null) {
            showWeatherCompact();
        } else if (showsMessages || (k == null && unreadTotal > 0)) {
            compactLeftImg.setImageDrawable(unreadIcon);
            badgeText.setText(unreadTotal > 99 ? "99+" : String.valueOf(unreadTotal));
            badgeText.setVisibility(VISIBLE);
        } else if (k == Kind.MUSIC) {
            if (media.art != null) compactLeftImg.setImageBitmap(media.art);
            else compactLeftImg.setImageDrawable(new Glyph(Glyph.PLAY, dp(22)));
            compactBars.setVisibility(VISIBLE);
        } else if (k == Kind.HEADSET) {
            showHeadsetCompact();
        } else if (k == Kind.WEATHER) {
            showWeatherCompact();
        } else if (k == Kind.DOWNLOAD) {
            compactLeftImg.setImageDrawable(download.icon);
            compactRightText.setText(download.indeterminate || download.max <= 0 ? "…" : pct(download) + " %");
            compactRightText.setTextColor(Color.WHITE);
            compactRightText.setVisibility(VISIBLE);
        }

        if (!idle) {
            compactLayer.setVisibility(VISIBLE);
            compactLayer.animate().alpha(1f).setStartDelay(animate ? 120 : 0).setDuration(animate ? 180 : 0).start();
        } else if (compactLayer.getVisibility() == VISIBLE) {
            compactLayer.animate().alpha(0f).setStartDelay(0).setDuration(animate ? 90 : 0)
                    .withEndAction(() -> { if (compactLayer.getAlpha() == 0f) compactLayer.setVisibility(GONE); }).start();
        }

        boolean invisible = hidden || (idle && !prefs.getBoolean("always", true));
        if (invisible) lp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        else lp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        setAlpha(invisible ? 0f : 1f);

        float[] t = target(!idle);
        if (animate) animateTo(t[0], t[1], t[2], 420, null);
        else { if (anim != null) anim.cancel(); curW = t[0]; curH = t[1]; curR = t[2]; pushLayout(); }
        compactBars.setPlaying(media != null && media.playing);

        // la vue agrandie suit l'info choisie ; elle se ferme si plus rien n'est disponible
        if (cardOpen) {
            List<Kind> a = available();
            if (a.isEmpty() || shadeOpen) closeCard();
            else if (!a.contains(cardKind)) bindCard(currentKind(), true);
            else if (selected != null && a.contains(selected) && selected != cardKind) bindCard(selected, true);
            else bindDots();
        }
    }

    private void showHeadsetCompact() {
        compactLeftImg.setImageDrawable(headsetDrawable(headset));
        compactRing.setLevel(headset.level);
        compactRing.setColors(cTrack, levelColor(headset.level), null);
        compactRing.setVisibility(VISIBLE);
        compactRightText.setText(headset.level + " %");
        compactRightText.setTextColor(levelColor(headset.level));
        compactRightText.setVisibility(VISIBLE);
    }

    private void showWeatherCompact() {
        compactLeftImg.setImageDrawable(new WeatherDrawable(weather.type, weatherColor(weather.type)));
        compactRightText.setText(weather.shortText);
        compactRightText.setTextColor(Color.WHITE);
        compactRightText.setVisibility(VISIBLE);
    }

    private int levelColor(int level) {
        if (level <= prefs.getInt("headset_low", 30)) return level <= 15 ? 0xFFFF453A : 0xFFFFB340;
        return GREEN;
    }

    private static int weatherColor(int type) {
        switch (type) {
            case Weather.STORM: return 0xFFFFD60A;
            case Weather.WIND: return 0xFFB0E0FF;
            case Weather.SNOW: return Color.WHITE;
            default: return 0xFF64B5F6;
        }
    }

    private Drawable headsetDrawable(Headset hs) {
        if (hs.image != null) return new android.graphics.drawable.BitmapDrawable(getResources(), hs.image);
        return hs.earbuds ? new EarbudsDrawable(Color.WHITE) : new HeadphonesDrawable(Color.WHITE);
    }

    // ------------------------------------------------------------ gestes

    private void onPillTap() {
        if (cardOpen) { closeCard(); return; }
        if (!shadeOpen && currentKind() != null) openCard();
        else animateTo(curW + dp(12), curH + dp(3), (curH + dp(3)) / 2f, 160, () -> refresh(true)); // petit rebond
    }

    private boolean onSwipe(float vx, float vy) {
        if (Math.abs(vx) > Math.abs(vy) && Math.abs(vx) > 500) {
            cycle(vx < 0 ? 1 : -1);
            return true;
        }
        if (vy > 400 && Math.abs(vy) > Math.abs(vx)) {      // vers le bas : volet de notifications
            closeCard();
            Edition.openShade(getContext());
            return true;
        }
        if (vy < -400 && cardOpen) { closeCard(); return true; }
        return false;
    }

    /** Passe à l'info suivante / précédente, en boucle. Rien s'il n'y a qu'une seule info. */
    private void cycle(int dir) {
        List<Kind> a = available();
        if (a.size() < 2) return;
        Kind cur = cardOpen ? cardKind : currentKind();
        int i = Math.max(0, a.indexOf(cur));
        selected = a.get((i + dir + a.size()) % a.size());
        h.removeCallbacks(endAlert);
        alert = Alert.NONE;
        haptic();
        refresh(true);
        if (cardOpen) scheduleCollapse();
    }

    /** Appui long : ouvre l'application concernée. */
    private void openCurrentApp() {
        haptic();
        Context c = getContext();
        try {
            if (alert == Alert.CHARGING) { startActivity(new Intent(Intent.ACTION_POWER_USAGE_SUMMARY)); return; }
            Kind k = cardOpen ? cardKind : alert == Alert.HEADSET ? Kind.HEADSET : alert == Alert.WEATHER ? Kind.WEATHER : currentKind();
            if ((alert == Alert.MESSAGE || k == null) && unreadPkg != null) { launch(unreadPkg); return; }
            if (k == Kind.MUSIC) {
                if (media.controller != null && media.controller.getSessionActivity() != null) sendPending(media.controller.getSessionActivity());
                else if (media.pkg != null) launch(media.pkg);
            } else if (k == Kind.DOWNLOAD) {
                if (download.content != null) sendPending(download.content); else launch(download.pkg);
            } else if (k == Kind.HEADSET) {
                startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS));
            } else if (k == Kind.WEATHER) {
                Intent wi = getContext().getPackageManager().getLaunchIntentForPackage("com.google.android.apps.weather");
                if (wi != null) startActivity(wi);
                else startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://www.google.com/search?q=m%C3%A9t%C3%A9o")));
            }
        } catch (Exception ignored) { }
        closeCard();
    }

    private void launch(String pkg) {
        Intent i = getContext().getPackageManager().getLaunchIntentForPackage(pkg);
        if (i != null) startActivity(i);
    }

    private void startActivity(Intent i) {
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        getContext().startActivity(i);
    }

    // ------------------------------------------------------------ vue agrandie

    private void openCard() {
        Kind k = currentKind();
        if (k == null || islandOff() || !cardAttached) return;
        haptic();
        h.removeCallbacks(endAlert);
        alert = Alert.NONE;
        cardOpen = true;
        applyTheme();
        bindCard(k, false);
        cardLp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        layoutCard();
        card.animate().cancel();
        card.setVisibility(VISIBLE);
        card.setPivotX(pillCx() - cardLp.x);
        card.setPivotY(0);
        card.setScaleX(0.35f);
        card.setScaleY(0.2f);
        card.setTranslationY(-dp(14));
        card.setAlpha(0f);
        card.animate().scaleX(1f).scaleY(1f).translationY(0).alpha(1f)
                .setStartDelay(0).setDuration(420).setInterpolator(new OvershootInterpolator(1.05f)).withEndAction(null).start();
        float[] t = target(true);
        animateTo(t[0] + dp(10), t[1] + dp(2), (t[1] + dp(2)) / 2f, 140, () -> refresh(true));
        updateScrim();
        scheduleCollapse();
    }

    private void scheduleCollapse() {
        h.removeCallbacks(collapse);
        if (cardOpen) h.postDelayed(collapse, COLLAPSE_MS);
    }

    private void bindCard(Kind k, boolean crossfade) {
        cardKind = k;
        View show = k == Kind.MUSIC ? mediaLayer : k == Kind.HEADSET ? headsetLayer
                : k == Kind.WEATHER ? weatherLayer : downloadLayer;
        if (k == Kind.MUSIC) { bindMedia(); h.removeCallbacks(tick); h.post(tick); }
        if (k == Kind.HEADSET) bindHeadset();
        if (k == Kind.DOWNLOAD) bindDownload();
        if (k == Kind.WEATHER) bindWeather();
        for (View v : cardLayers()) {
            if (v == show) {
                v.setVisibility(VISIBLE);
                if (crossfade) { v.setAlpha(0f); v.setTranslationX(dp(24)); v.animate().alpha(1f).translationX(0).setDuration(220).start(); }
                else { v.setAlpha(0f); v.animate().alpha(1f).setStartDelay(80).setDuration(200).start(); }
            } else v.setVisibility(GONE);
        }
        bindDots();
    }

    private void bindDots() {
        List<Kind> a = available();
        dots.removeAllViews();
        dots.setVisibility(a.size() > 1 ? VISIBLE : GONE);
        if (a.size() < 2) return;
        for (Kind k : a) {
            View d = new View(getContext());
            GradientDrawable g = new GradientDrawable();
            g.setShape(GradientDrawable.OVAL);
            g.setColor(k == cardKind ? cAccent : cDotOff);
            d.setBackground(g);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(6), dp(6));
            p.leftMargin = p.rightMargin = dp(3);
            dots.addView(d, p);
        }
    }

    private void closeCard() {
        h.removeCallbacks(collapse);
        h.removeCallbacks(tick);
        if (!cardOpen) return;
        cardOpen = false;
        updateScrim();
        cardLp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        if (cardAttached) { try { wm.updateViewLayout(card, cardLp); } catch (Exception ignored) { } }
        card.animate().cancel();
        card.setPivotX(pillCx() - cardLp.x);
        card.animate().scaleX(0.5f).scaleY(0.3f).translationY(-dp(14)).alpha(0f)
                .setStartDelay(0).setDuration(220).setInterpolator(new DecelerateInterpolator())
                .withEndAction(() -> { if (!cardOpen) card.setVisibility(GONE); }).start();
    }

    private void layoutCard() {
        int screenW = getResources().getDisplayMetrics().widthPixels;
        float pillH = target(false)[1];
        cardLp.width = screenW - 2 * dp(10);
        cardLp.x = (screenW - cardLp.width) / 2;
        cardLp.y = Math.round(pillY() + pillH + dp(8)); // détachée de la pilule
        if (cardAttached) { try { wm.updateViewLayout(card, cardLp); } catch (Exception ignored) { } }
    }

    private void updateScrim() {
        boolean want = cardOpen && !islandOff();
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

    // ------------------------------------------------------------ pilule : géométrie

    /** largeur, hauteur, rayon : repliée au maximum autour de la caméra au repos */
    private float[] target(boolean active) {
        float pillH = holeH + 2 * dp(prefs.getInt("pad", 5));
        float idleW = Math.max(holeW + 2 * dp(prefs.getInt("pad", 5)), pillH) + dp(prefs.getInt("idle_extra", 0));
        if (!active) return new float[]{idleW, pillH, pillH / 2f};
        float activeW = Math.max(idleW, dp(prefs.getInt("active_w", 160)));
        return new float[]{activeW, pillH, pillH / 2f};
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
            if (holeW > dp(60)) holeW = holeH;
        } else {
            holeCx = screenW / 2;
            holeH = dp(26);
            holeW = dp(26);
            holeTop = dp(6);
        }
    }

    // ------------------------------------------------------------ contenus

    private void bindMedia() {
        if (media == null) return;
        mediaTitle.setText(media.title);
        mediaArtist.setText(media.artist == null ? "" : media.artist);
        if (media.art != null) mediaArt.setImageBitmap(media.art);
        else mediaArt.setImageDrawable(new Glyph(Glyph.PLAY, dp(40)));
        btnPlay.setImageDrawable(new Glyph(media.playing ? Glyph.PAUSE : Glyph.PLAY, dp(34)));
        int accent = media.art != null ? accentOf(media.art) : cAccent;
        compactBars.setColor(accent);
        mediaBars.setColor(accent);
        compactBars.setPlaying(media.playing);
        mediaBars.setPlaying(media.playing);
        mediaSeek.setVisibility(media.controller != null && media.duration > 0 ? VISIBLE : GONE);
        updateProgress();
    }

    private void bindHeadset() {
        if (headset == null) return;
        headsetName.setText(headset.name == null ? "Écouteurs" : headset.name);
        headsetLevel.setText(headset.level + " %");
        headsetLevel.setTextColor(levelColor(headset.level));
        headsetRing.setLevel(headset.level);
        headsetRing.setColors(cTrack, levelColor(headset.level), headsetDrawable(headset));
    }

    private void bindWeather() {
        if (weather == null) return;
        weatherIcon.setImageDrawable(new WeatherDrawable(weather.type, weatherColor(weather.type)));
        weatherTitle.setText(weather.title);
        weatherDetail.setText(weather.detail);
    }

    private void bindDownload() {
        if (download == null) return;
        downloadIcon.setImageDrawable(download.icon);
        downloadApp.setText("Téléchargement · " + download.appName);
        boolean ind = download.indeterminate || download.max <= 0;
        downloadBar.setIndeterminate(ind);
        downloadPct.setText(ind ? "" : pct(download) + " %");
        if (!ind) downloadBar.setProgress(pct(download) * 10);
    }

    private static int pct(Download d) { return d.max <= 0 ? 0 : Math.max(0, Math.min(100, d.progress * 100 / d.max)); }

    private void updateProgress() {
        if (seeking || media == null || media.controller == null || media.duration <= 0) return;
        PlaybackState ps = media.controller.getPlaybackState();
        if (ps == null) return;
        long pos = ps.getPosition();
        if (ps.getState() == PlaybackState.STATE_PLAYING) {
            pos += (long) ((SystemClock.elapsedRealtime() - ps.getLastPositionUpdateTime()) * ps.getPlaybackSpeed());
        }
        mediaSeek.setProgress((int) Math.max(0, Math.min(1000, pos * 1000 / media.duration)));
    }

    private void transport(int which) {
        if (media == null) return;
        haptic();
        scheduleCollapse();
        if (media.controller == null) { // sans session exploitable : touches multimédia envoyées à l'appli audio active
            int code = which == 0 ? android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS
                     : which == 2 ? android.view.KeyEvent.KEYCODE_MEDIA_NEXT
                     : android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE;
            android.media.AudioManager am = (android.media.AudioManager) getContext().getSystemService(Context.AUDIO_SERVICE);
            am.dispatchMediaKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, code));
            am.dispatchMediaKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, code));
            if (which == 1) { media.playing = !media.playing; bindMedia(); }
            return;
        }
        MediaController.TransportControls tc = media.controller.getTransportControls();
        if (which == 0) tc.skipToPrevious();
        else if (which == 2) tc.skipToNext();
        else if (media.playing) tc.pause(); else tc.play();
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

    private ProgressBar hbar(Context c) {
        ProgressBar b = new ProgressBar(c, null, android.R.attr.progressBarStyleHorizontal);
        b.setMax(1000);
        b.setProgressTintList(ColorStateList.valueOf(Color.WHITE));
        b.setProgressBackgroundTintList(ColorStateList.valueOf(0xFF3A3A3C));
        b.setIndeterminateTintList(ColorStateList.valueOf(Color.WHITE));
        return b;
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
            switch (type) {
                case PLAY: {
                    android.graphics.Path path = new android.graphics.Path();
                    path.moveTo(x + s * 0.22f, y + s * 0.10f);
                    path.lineTo(x + s * 0.90f, y + s * 0.50f);
                    path.lineTo(x + s * 0.22f, y + s * 0.90f);
                    path.close();
                    c.drawPath(path, p);
                    break;
                }
                case PAUSE: {
                    float r = s * 0.06f;
                    c.drawRoundRect(x + s * 0.20f, y + s * 0.12f, x + s * 0.40f, y + s * 0.88f, r, r, p);
                    c.drawRoundRect(x + s * 0.60f, y + s * 0.12f, x + s * 0.80f, y + s * 0.88f, r, r, p);
                    break;
                }
                default: {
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

    /** Casque / écouteurs. */
    static class HeadphonesDrawable extends Drawable {
        private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG), fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        HeadphonesDrawable(int color) {
            stroke.setColor(color); stroke.setStyle(Paint.Style.STROKE); stroke.setStrokeCap(Paint.Cap.ROUND);
            fill.setColor(color);
        }
        @Override public void draw(Canvas c) {
            Rect b = getBounds();
            float s = Math.min(b.width(), b.height()), x = b.left + (b.width() - s) / 2f, y = b.top + (b.height() - s) / 2f;
            stroke.setStrokeWidth(s * 0.10f);
            c.drawArc(new RectF(x + s * 0.12f, y + s * 0.12f, x + s * 0.88f, y + s * 0.88f), 180, 180, false, stroke);
            float r = s * 0.08f;
            c.drawRoundRect(x + s * 0.08f, y + s * 0.50f, x + s * 0.32f, y + s * 0.90f, r, r, fill);
            c.drawRoundRect(x + s * 0.68f, y + s * 0.50f, x + s * 0.92f, y + s * 0.90f, r, r, fill);
        }
        @Override public void setAlpha(int a) { stroke.setAlpha(a); fill.setAlpha(a); }
        @Override public void setColorFilter(android.graphics.ColorFilter cf) { stroke.setColorFilter(cf); fill.setColorFilter(cf); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
        @Override public int getIntrinsicWidth() { return 64; }
        @Override public int getIntrinsicHeight() { return 64; }
    }

    /**
     * Bague de batterie (comme le widget Batteries d'iOS) au style Material 3 :
     * extrémités arrondies et petit espace entre l'indicateur et la piste.
     */
    static class RingView extends View {
        private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG), ind = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private int level;
        private Drawable center;
        RingView(Context c) {
            super(c);
            for (Paint p : new Paint[]{track, ind}) { p.setStyle(Paint.Style.STROKE); p.setStrokeCap(Paint.Cap.ROUND); }
            track.setColor(0xFF3A3A3C);
            ind.setColor(0xFF30D158);
        }
        void setLevel(int l) { level = Math.max(0, Math.min(100, l)); invalidate(); }
        void setColors(int trackColor, int indicator, Drawable centerDrawable) {
            track.setColor(trackColor); ind.setColor(indicator); center = centerDrawable; invalidate();
        }
        @Override protected void onDraw(Canvas c) {
            float s = Math.min(getWidth(), getHeight());
            float sw = s * 0.11f;
            float x = (getWidth() - s) / 2f + sw / 2f, y = (getHeight() - s) / 2f + sw / 2f;
            r.set(x, y, x + s - sw, y + s - sw);
            track.setStrokeWidth(sw); ind.setStrokeWidth(sw);
            float sweep = 360f * level / 100f;
            // l'arrondi des extrémités déborde : on laisse un espace égal à l'épaisseur + 4°
            float gap = (float) Math.toDegrees(sw / (r.width() / 2f)) + 4f;
            if (level <= 0) c.drawArc(r, 0, 360, false, track);
            else if (level >= 100) c.drawArc(r, -90, 360, false, ind);
            else {
                float is = Math.max(0.1f, sweep - gap / 2f);
                c.drawArc(r, -90 + gap / 4f, is, false, ind);
                float ts = 360f - sweep - gap;
                if (ts > 0) c.drawArc(r, -90 + sweep + gap / 2f, ts, false, track);
            }
            if (center != null) {
                int in = Math.round(sw * 1.9f);
                int left = Math.round(r.left - sw / 2f) + in, top = Math.round(r.top - sw / 2f) + in;
                int size = Math.round(s) - 2 * in;
                center.setBounds(left, top, left + size, top + size);
                c.save();
                android.graphics.Path clip = new android.graphics.Path();
                clip.addCircle(left + size / 2f, top + size / 2f, size / 2f, android.graphics.Path.Direction.CW);
                c.clipPath(clip);
                center.draw(c);
                c.restore();
            }
        }
    }

    /** Écouteurs intra-auriculaires (deux oreillettes). */
    static class EarbudsDrawable extends Drawable {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        EarbudsDrawable(int color) { p.setColor(color); }
        @Override public void draw(Canvas c) {
            Rect b = getBounds();
            float s = Math.min(b.width(), b.height()), x = b.left + (b.width() - s) / 2f, y = b.top + (b.height() - s) / 2f;
            for (int side = 0; side < 2; side++) {
                float cx = x + s * (side == 0 ? 0.30f : 0.70f);
                c.drawCircle(cx, y + s * 0.38f, s * 0.17f, p);
                float sx = cx + (side == 0 ? s * 0.02f : -s * 0.10f);
                c.drawRoundRect(sx, y + s * 0.40f, sx + s * 0.08f, y + s * 0.86f, s * 0.04f, s * 0.04f, p);
            }
        }
        @Override public void setAlpha(int a) { p.setAlpha(a); }
        @Override public void setColorFilter(android.graphics.ColorFilter cf) { p.setColorFilter(cf); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
        @Override public int getIntrinsicWidth() { return 64; }
        @Override public int getIntrinsicHeight() { return 64; }
    }

    /** Pictogrammes météo : nuage + pluie / neige / éclair, ou vent. */
    static class WeatherDrawable extends Drawable {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG), stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int type;
        WeatherDrawable(int type, int color) {
            this.type = type;
            p.setColor(Color.WHITE);
            stroke.setColor(color);
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeCap(Paint.Cap.ROUND);
        }
        @Override public void draw(Canvas c) {
            Rect b = getBounds();
            float s = Math.min(b.width(), b.height()), x = b.left + (b.width() - s) / 2f, y = b.top + (b.height() - s) / 2f;
            stroke.setStrokeWidth(s * 0.08f);
            if (type == Weather.WIND) {
                android.graphics.Path w = new android.graphics.Path();
                w.moveTo(x + s * 0.10f, y + s * 0.35f); w.lineTo(x + s * 0.65f, y + s * 0.35f);
                w.quadTo(x + s * 0.85f, y + s * 0.35f, x + s * 0.82f, y + s * 0.20f);
                w.moveTo(x + s * 0.10f, y + s * 0.55f); w.lineTo(x + s * 0.80f, y + s * 0.55f);
                w.moveTo(x + s * 0.10f, y + s * 0.75f); w.lineTo(x + s * 0.55f, y + s * 0.75f);
                w.quadTo(x + s * 0.75f, y + s * 0.75f, x + s * 0.72f, y + s * 0.90f);
                stroke.setStyle(Paint.Style.STROKE);
                c.drawPath(w, stroke);
                return;
            }
            // nuage
            c.drawCircle(x + s * 0.35f, y + s * 0.40f, s * 0.17f, p);
            c.drawCircle(x + s * 0.58f, y + s * 0.33f, s * 0.22f, p);
            c.drawRoundRect(x + s * 0.14f, y + s * 0.38f, x + s * 0.86f, y + s * 0.58f, s * 0.10f, s * 0.10f, p);
            if (type == Weather.STORM) {
                Paint f = new Paint(Paint.ANTI_ALIAS_FLAG);
                f.setColor(stroke.getColor());
                android.graphics.Path bolt = new android.graphics.Path();
                bolt.moveTo(x + s * 0.55f, y + s * 0.58f);
                bolt.lineTo(x + s * 0.38f, y + s * 0.80f);
                bolt.lineTo(x + s * 0.50f, y + s * 0.80f);
                bolt.lineTo(x + s * 0.42f, y + s * 0.98f);
                bolt.lineTo(x + s * 0.66f, y + s * 0.72f);
                bolt.lineTo(x + s * 0.54f, y + s * 0.72f);
                bolt.close();
                c.drawPath(bolt, f);
            } else if (type == Weather.SNOW) {
                Paint f = new Paint(Paint.ANTI_ALIAS_FLAG);
                f.setColor(stroke.getColor());
                for (float fx : new float[]{0.30f, 0.50f, 0.70f}) {
                    c.drawCircle(x + s * fx, y + s * 0.72f, s * 0.045f, f);
                    c.drawCircle(x + s * (fx - 0.08f), y + s * 0.88f, s * 0.045f, f);
                }
            } else {
                int n = type == Weather.HEAVY_RAIN ? 4 : 3;
                for (int i = 0; i < n; i++) {
                    float dx = x + s * (0.28f + i * (0.48f / (n - 1)));
                    c.drawLine(dx, y + s * 0.68f, dx - s * 0.07f, y + s * 0.90f, stroke);
                }
            }
        }
        @Override public void setAlpha(int a) { p.setAlpha(a); stroke.setAlpha(a); }
        @Override public void setColorFilter(android.graphics.ColorFilter cf) { p.setColorFilter(cf); stroke.setColorFilter(cf); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
        @Override public int getIntrinsicWidth() { return 64; }
        @Override public int getIntrinsicHeight() { return 64; }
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
