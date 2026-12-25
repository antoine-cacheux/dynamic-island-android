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
import android.widget.Button;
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
 *  - messages : icône de l'appli + nombre de messages, 3 s (ni contenu, ni expéditeur, ni objet) ;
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

    public static class Torch {
        int level, max; // max <= 1 : intensité non réglable
    }

    public static class PhoneBattery {
        int level;
        long remainingMs; // -1 si inconnu
        boolean full, limited;
    }

    /** Informations persistantes, dans l'ordre de la boucle de balayage. */
    enum Kind { MUSIC, HEADSET, DOWNLOAD, TORCH, BATTERY }
    enum Alert { NONE, MESSAGE, CHARGING, HEADSET, BATTERY_LOW, CHARGED }

    private static final long ALERT_MS = 4000;
    private static final long MESSAGE_MS = 3000; // icône de l'appli d'un nouveau message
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
    private final TextView compactRightText, msgBadge;
    private final GradientDrawable msgBadgeBg = new GradientDrawable();
    private final GradientDrawable playBg = new GradientDrawable();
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
    private final ImageView btnPlay, btnPrev, btnNext;
    private boolean seeking;

    private final LinearLayout headsetLayer;
    private final TextView headsetName, headsetLevel;
    private final RingView headsetRing;

    private final LinearLayout torchLayer, batteryLayer;
    private final SeekBar torchSeek;
    private final TextView torchTitle, batteryLevel, batteryInfo;
    private final ImageView torchIcon, btnOutput;
    private final Button torchOff;
    private final GradientDrawable torchOffBg = new GradientDrawable();
    private final RingView batteryRing;

    private final LinearLayout downloadLayer;
    private final ImageView downloadIcon;
    private final TextView downloadApp, downloadPct;
    private final ProgressBar downloadBar;

    private final LinearLayout dots;
    private final GradientDrawable cbg = new GradientDrawable();
    // couleurs de la vue agrandie (Material You si activé, sinon noir et blanc)
    private int cSurface = Color.BLACK, cOutline = 0xFF2C2C2E, cAccent = Color.WHITE,
            cText = Color.WHITE, cTextVar = 0xFF8E8E93, cDotOff = 0xFF48484A, cTrack = 0xFF3A3A3C,
            cOnAccent = Color.BLACK, cError = 0xFFFF453A, cGood = GREEN;

    // ---- couche invisible : un toucher ailleurs replie la vue agrandie
    private final View scrim;
    private final WindowManager.LayoutParams scrimLp;
    private boolean scrimOn, scrimAttached;

    // ---- état
    private Media media;
    private Headset headset;
    private Download download;
    private Torch torch;
    private PhoneBattery phone;          // téléphone branché (null sinon)
    private int alertLevel;              // pourcentage affiché par les alertes batterie
    private boolean alertLimited;
    private String fgPkg;                // appli au premier plan (nom seulement)
    private boolean bypass;              // tests de l'appli : ignore heures calmes et filtres
    private boolean shadeOpen;           // volet de notifications ouvert : l'île se réduit
    private Kind selected;               // info choisie par balayage
    private Alert alert = Alert.NONE;
    private boolean alertPlugged;
    private int alertPct;
    private String msgPkg;       // appli du dernier message (affichée 3 s)
    private Drawable msgIcon;
    private int msgCount;        // messages de cette appli encore dans le volet
    private boolean locked, fullscreen;

    /** Fin d'une alerte : le contenu s'efface d'abord (rétrécit + fondu), puis la pilule revient. */
    private final Runnable endAlert = () -> {
        if (alert == Alert.NONE) return;
        popOut(() -> { alert = Alert.NONE; refresh(true); });
    };
    private final Runnable collapse = this::closeCard;
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            updateProgress();
            if (cardOpen && cardKind == Kind.MUSIC) h.postDelayed(this, 500);
        }
    };
    private final SharedPreferences.OnSharedPreferenceChangeListener prefListener =
            (p, k) -> { if ("island_theme".equals(k) || "white_pill".equals(k)) applyTheme(); computeGeometry(); refresh(false); layoutCard(); };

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
        // nombre de messages : pastille ronde aux couleurs du thème Material You
        msgBadge = text(ctx, 12, Color.BLACK, true);
        msgBadge.setGravity(Gravity.CENTER);
        msgBadge.setIncludeFontPadding(false);
        msgBadge.setFontFeatureSettings("tnum");
        msgBadge.setMinWidth(dp(22));
        msgBadge.setPadding(dp(6), 0, dp(6), 0);
        msgBadgeBg.setCornerRadius(dp(11));
        msgBadge.setBackground(msgBadgeBg);
        msgBadge.setVisibility(GONE);
        compactLayer.addView(msgBadge, new LinearLayout.LayoutParams(-2, dp(22)));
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
            @Override public boolean onDoubleTap(MotionEvent e) {          // double appui : lecture / pause
                if (media != null) transport(1);
                return true;
            }
            @Override public void onLongPress(MotionEvent e) { openCurrentApp(); }
            @Override public boolean onFling(MotionEvent a, MotionEvent b, float vx, float vy) { return onSwipe(vx, vy); }
        });
        setOnTouchListener((v, e) -> pillGd.onTouchEvent(e));
        // Plein écran (vidéo, jeu) : la barre d'état est masquée → on masque l'île
        lp = overlayParams(1, 1);
        lp.setTitle("DynamicIsland");

        // ================= vue agrandie =================
        card = new CardView(ctx);
        cbg.setCornerRadius(dp(28)); // forme « extra-large » de Material 3
        card.setBackground(cbg);
        card.setClipToOutline(true);
        card.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline o) { o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(28)); }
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
        // sortie audio : ouvre le sélecteur d'Android (écouteurs, haut-parleur, enceinte…)
        btnOutput = new ImageView(ctx);
        btnOutput.setScaleType(ImageView.ScaleType.CENTER);
        btnOutput.setOnClickListener(v -> openOutputSwitcher());
        LinearLayout.LayoutParams oplp = new LinearLayout.LayoutParams(dp(40), dp(40));
        oplp.leftMargin = dp(6);
        row.addView(btnOutput, oplp);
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
        btnPrev = button(ctx, new Glyph(Glyph.PREV, dp(26)), v -> transport(0));
        btnPlay = button(ctx, new Glyph(Glyph.PAUSE, dp(16)), v -> transport(1));
        // lecture / pause : bouton rond plein, comme le lecteur multimédia d'Android
        playBg.setShape(GradientDrawable.OVAL);
        btnPlay.setBackground(playBg);
        btnNext = button(ctx, new Glyph(Glyph.NEXT, dp(26)), v -> transport(2));
        ctl.addView(btnPrev, new LinearLayout.LayoutParams(dp(64), dp(48)));
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(dp(42), dp(42));
        plp.leftMargin = plp.rightMargin = dp(18);
        ctl.addView(btnPlay, plp);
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

        // -- lampe torche
        torchLayer = new LinearLayout(ctx);
        torchLayer.setOrientation(LinearLayout.VERTICAL);
        torchLayer.setPadding(dp(20), dp(16), dp(20), dp(12));
        LinearLayout trow = new LinearLayout(ctx);
        trow.setGravity(Gravity.CENTER_VERTICAL);
        torchIcon = new ImageView(ctx);
        trow.addView(torchIcon, new LinearLayout.LayoutParams(dp(36), dp(36)));
        torchTitle = text(ctx, 16, Color.WHITE, true);
        torchTitle.setText("Lampe torche");
        torchTitle.setPadding(dp(12), 0, dp(8), 0);
        trow.addView(torchTitle, new LinearLayout.LayoutParams(0, -2, 1f));
        torchOff = new Button(ctx);
        torchOff.setText("Éteindre");
        torchOff.setAllCaps(false);
        torchOff.setTypeface(Palette.font(500));
        torchOffBg.setCornerRadius(dp(20));
        torchOff.setBackground(torchOffBg);
        torchOff.setPadding(dp(16), 0, dp(16), 0);
        torchOff.setOnClickListener(v -> { if (TorchMonitor.instance != null) TorchMonitor.instance.off(); });
        trow.addView(torchOff, new LinearLayout.LayoutParams(-2, dp(40)));
        torchLayer.addView(trow);
        torchSeek = new SeekBar(ctx);
        torchSeek.setSplitTrack(false);
        torchSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int p, boolean fromUser) {
                if (fromUser && TorchMonitor.instance != null) TorchMonitor.instance.setLevel(p + 1);
            }
            @Override public void onStartTrackingTouch(SeekBar sb) { }
            @Override public void onStopTrackingTouch(SeekBar sb) { }
        });
        LinearLayout.LayoutParams tslp = new LinearLayout.LayoutParams(-1, dp(36));
        tslp.topMargin = dp(10);
        torchLayer.addView(torchSeek, tslp);

        // -- batterie du téléphone (en charge)
        batteryLayer = new LinearLayout(ctx);
        batteryLayer.setOrientation(LinearLayout.HORIZONTAL);
        batteryLayer.setGravity(Gravity.CENTER_VERTICAL);
        batteryLayer.setPadding(dp(20), dp(16), dp(20), dp(12));
        batteryRing = new RingView(ctx);
        batteryLayer.addView(batteryRing, new LinearLayout.LayoutParams(dp(72), dp(72)));
        LinearLayout btxt = new LinearLayout(ctx);
        btxt.setOrientation(LinearLayout.VERTICAL);
        btxt.setPadding(dp(16), 0, dp(8), 0);
        batteryLevel = text(ctx, 28, Color.WHITE, false);
        batteryLevel.setFontFeatureSettings("tnum");
        batteryInfo = text(ctx, 14, 0xFF8E8E93, false);
        btxt.addView(batteryLevel);
        btxt.addView(batteryInfo);
        batteryLayer.addView(btxt, new LinearLayout.LayoutParams(0, -2, 1f));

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
            cOnAccent = p.islandOnAccent; cError = p.islandError; cGood = p.islandAccent;
        } else {
            cSurface = Color.BLACK; cOutline = 0xFF2C2C2E; cAccent = Color.WHITE;
            cText = Color.WHITE; cTextVar = 0xFF8E8E93; cDotOff = 0xFF48484A; cTrack = 0xFF3A3A3C;
            cOnAccent = Color.BLACK; cError = 0xFFFF453A; cGood = GREEN;
        }
        msgBadgeBg.setColor(cAccent);
        msgBadge.setTextColor(cOnAccent);
        playBg.setColor(cAccent);
        btnPrev.setImageDrawable(tinted(new Glyph(Glyph.PREV, dp(22)), cText));
        btnNext.setImageDrawable(tinted(new Glyph(Glyph.NEXT, dp(22)), cText));
        btnOutput.setImageDrawable(new OutputDrawable(cText));
        torchTitle.setTextColor(cText);
        batteryLevel.setTextColor(cText);
        batteryInfo.setTextColor(cTextVar);
        torchOffBg.setColor(cAccent);
        torchOff.setTextColor(cOnAccent);
        torchSeek.setProgressTintList(ColorStateList.valueOf(cAccent));
        torchSeek.setThumbTintList(ColorStateList.valueOf(cAccent));
        torchSeek.setProgressBackgroundTintList(ColorStateList.valueOf(cTrack));
        bg.setColor(prefs.getBoolean("white_pill", false) ? Color.WHITE : Color.BLACK); // pilule blanche : test de position
        bindTorch();
        bindBattery();
        if (media != null) bindMedia();
        else btnPlay.setImageDrawable(tinted(new Glyph(Glyph.PLAY, dp(16)), cOnAccent));
        cbg.setColor(cSurface);
        cbg.setStroke(Math.max(1, dp(1) / 2), cOutline);
        for (TextView t : new TextView[]{mediaTitle, headsetName, downloadApp, downloadPct}) t.setTextColor(cText);
        bindHeadset();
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

    private View[] cardLayers() { return new View[]{mediaLayer, headsetLayer, downloadLayer, torchLayer, batteryLayer}; }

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

    private boolean headsetLow() {
        return headset != null && headset.level <= prefs.getInt("headset_low", 30);
    }

    /** Nouveau message : icône de l'appli à gauche, nombre de messages à droite, 3 s (jamais le contenu). */
    void notifyMessage(String pkg, Drawable icon, int count) {
        if (!prefs.getBoolean("messages", true) || icon == null) return;
        if (!bypass) {
            if (prefs.getStringSet("msg_muted", java.util.Collections.emptySet()).contains(pkg)) return; // appli muette
            if (prefs.getBoolean("skip_fg", true) && pkg.equals(fgPkg)) return; // déjà ouverte : inutile de la signaler
        }
        msgPkg = pkg;
        msgIcon = icon;
        msgCount = Math.max(1, count);
        showAlert(Alert.MESSAGE);
    }

    void setTorch(Torch t) {
        torch = (t != null && prefs.getBoolean("torch", true)) ? t : null;
        bindTorch();
        refresh(true);
    }

    void setPhoneBattery(PhoneBattery b) {
        phone = b;
        bindBattery();
        refresh(false);
    }

    void showBatteryLow(int level) {
        if (!prefs.getBoolean("phone_battery", true)) return;
        alertLevel = level;
        showAlert(Alert.BATTERY_LOW);
    }

    void showCharged(int level, boolean limited) {
        if (!prefs.getBoolean("phone_battery", true)) return;
        alertLevel = level;
        alertLimited = limited;
        showAlert(Alert.CHARGED);
    }

    /** Appli au premier plan (connue par son nom, sans lire l'écran). */
    void setForeground(String pkg) {
        if (pkg == null || pkg.equals(fgPkg)) return;
        boolean wasExcluded = excluded();
        fgPkg = pkg;
        if (excluded() != wasExcluded) refresh(true);
    }

    private boolean excluded() {
        return fgPkg != null && prefs.getStringSet("excluded_apps", java.util.Collections.emptySet()).contains(fgPkg);
    }

    /** Heures calmes : pas d'alerte brève pendant la plage choisie (ex. 23 h – 7 h). */
    private boolean quietNow() {
        if (bypass || !prefs.getBoolean("quiet", false)) return false;
        java.util.Calendar c = java.util.Calendar.getInstance();
        int now = c.get(java.util.Calendar.HOUR_OF_DAY) * 60 + c.get(java.util.Calendar.MINUTE);
        int a = prefs.getInt("quiet_start", 23 * 60), b = prefs.getInt("quiet_end", 7 * 60);
        return a <= b ? (now >= a && now < b) : (now >= a || now < b);
    }

    /** Pour les boutons de test : affiche même pendant les heures calmes ou pour une appli filtrée. */
    void runTest(Runnable r) { bypass = true; try { r.run(); } finally { bypass = false; } }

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
                || excluded() || !prefs.getBoolean("enabled", true);
    }

    /** État lisible pour l'écran de réglages. */
    String stateDebug() {
        if (!attached) return "non affichée : fenêtre non créée";
        List<String> why = new ArrayList<>();
        if (!prefs.getBoolean("enabled", true)) why.add("désactivée");
        if (locked) why.add("téléphone verrouillé");
        if (fullscreen && prefs.getBoolean("hide_fullscreen", true)) why.add("plein écran détecté");
        if (excluded()) why.add("appli exclue ouverte");
        if (getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE) why.add("paysage");
        if (!why.isEmpty()) return "masquée : " + TextUtils.join(", ", why);
        if (shadeOpen) return "réduite (volet ouvert)";
        Kind k = compactKind();
        return "affichée" + (k != null ? " (" + k.name().toLowerCase() + ")" : " (repos)");
    }

    private List<Kind> available() {
        List<Kind> l = new ArrayList<>();
        if (media != null) l.add(Kind.MUSIC);
        if (headset != null) l.add(Kind.HEADSET);
        if (download != null) l.add(Kind.DOWNLOAD);
        if (torch != null) l.add(Kind.TORCH);
        if (phone != null) l.add(Kind.BATTERY);
        return l;
    }

    /**
     * Info affichée dans la pilule : celle choisie par balayage, sinon
     * lampe torche > musique > téléchargement > écouteurs (seulement si leur batterie est faible).
     * La batterie du téléphone en charge n'apparaît qu'en appuyant sur l'île.
     */
    private Kind compactKind() {
        List<Kind> a = available();
        if (selected != null && a.contains(selected)) return selected;
        if (a.contains(Kind.TORCH)) return Kind.TORCH;     // allumée : on le voit tout de suite
        if (a.contains(Kind.MUSIC)) return Kind.MUSIC;
        if (a.contains(Kind.DOWNLOAD)) return Kind.DOWNLOAD;
        if (a.contains(Kind.HEADSET) && headsetLow()) return Kind.HEADSET;
        return null;
    }

    /** Info ouverte par un appui : celle de la pilule, sinon la première disponible (ex. écouteurs). */
    private Kind currentKind() {
        List<Kind> av = available();
        if ((alert == Alert.CHARGING || alert == Alert.CHARGED) && av.contains(Kind.BATTERY)) return Kind.BATTERY;
        if (alert == Alert.HEADSET && av.contains(Kind.HEADSET)) return Kind.HEADSET;
        Kind k = compactKind();
        if (k != null) return k;
        List<Kind> a = available();
        return a.isEmpty() ? null : a.get(0);
    }

    private void showAlert(Alert a) {
        if (quietNow()) { refresh(true); return; }
        alert = a;
        if (a == Alert.MESSAGE) haptic();
        h.removeCallbacks(endAlert);
        h.postDelayed(endAlert, a == Alert.MESSAGE ? MESSAGE_MS : ALERT_MS);
        refresh(true);
        popIn(); // la pilule s'étire, puis l'icône et le nombre apparaissent avec un petit rebond
    }

    private View[] compactParts() { return new View[]{compactLeftImg, compactRightText, msgBadge, compactRing, compactBars}; }

    private void popIn() {
        long delay = 140; // laisse la pilule commencer à s'élargir
        for (View v : compactParts()) {
            v.animate().cancel();
            if (v.getVisibility() != VISIBLE) { v.setScaleX(1f); v.setScaleY(1f); v.setAlpha(1f); continue; }
            v.setScaleX(0.3f);
            v.setScaleY(0.3f);
            v.setAlpha(0f);
            v.animate().scaleX(1f).scaleY(1f).alpha(1f).setStartDelay(delay).setDuration(340)
                    .setInterpolator(new OvershootInterpolator(2f)).withEndAction(null).start();
            delay += 70; // l'icône à gauche, puis le nombre à droite
        }
    }

    private void popOut(Runnable end) {
        boolean any = false;
        for (View v : compactParts()) {
            v.animate().cancel();
            if (v.getVisibility() != VISIBLE || !compactLayer.isShown()) continue;
            any = true;
            v.animate().scaleX(0.4f).scaleY(0.4f).alpha(0f).setStartDelay(0).setDuration(200)
                    .setInterpolator(new DecelerateInterpolator()).withEndAction(null).start();
        }
        h.postDelayed(() -> {
            for (View v : compactParts()) { v.animate().cancel(); v.setScaleX(1f); v.setScaleY(1f); v.setAlpha(1f); }
            end.run();
            if (compactKind() != null && !shadeOpen && !islandOff()) fadeInParts();
        }, any ? 210 : 0);
    }

    /** Contenu qui revient après une alerte (ex. la musique) : fondu doux au lieu d'un changement sec. */
    private void fadeInParts() {
        for (View v : compactParts()) {
            if (v.getVisibility() != VISIBLE) continue;
            v.setAlpha(0f);
            v.animate().alpha(1f).setStartDelay(120).setDuration(220).withEndAction(null).start();
        }
    }

    private void refresh(boolean animate) {
        if (!attached) return;
        boolean hidden = islandOff();
        if (hidden && cardOpen) closeCard();

        Kind k = compactKind();
        boolean showsMessages = alert == Alert.MESSAGE && msgIcon != null;
        boolean alertOn = alert == Alert.CHARGING || showsMessages || alert == Alert.BATTERY_LOW
                || alert == Alert.CHARGED || (alert == Alert.HEADSET && headset != null);
        // volet de notifications ouvert : l'île se réduit autour de la caméra
        boolean idle = shadeOpen || !(alertOn || k != null);

        compactLeftImg.clearColorFilter();
        compactRightText.setVisibility(GONE);
        compactBars.setVisibility(GONE);
        compactRing.setVisibility(GONE);
        msgBadge.setVisibility(GONE);
        if (alert == Alert.CHARGING) {
            compactLeftImg.setImageDrawable(new BoltDrawable(cGood));
            compactRightText.setText(alertPct + " %");
            compactRightText.setTextColor(cGood);
            compactRightText.setVisibility(VISIBLE);
        } else if (alert == Alert.BATTERY_LOW) {
            compactLeftImg.setImageDrawable(new BatteryDrawable(cError, alertLevel));
            compactRightText.setText(alertLevel + " %");
            compactRightText.setTextColor(cError);
            compactRightText.setVisibility(VISIBLE);
        } else if (alert == Alert.CHARGED) {
            compactLeftImg.setImageDrawable(new BoltDrawable(cGood));
            compactRightText.setText(alertLimited ? "Limite " + alertLevel + " %" : "Chargé");
            compactRightText.setTextColor(cGood);
            compactRightText.setVisibility(VISIBLE);
        } else if (alert == Alert.HEADSET && headset != null) {
            showHeadsetCompact();
        } else if (showsMessages) {
            compactLeftImg.setImageDrawable(msgIcon);                 // à gauche de la caméra
            msgBadge.setText(msgCount > 99 ? "99+" : String.valueOf(msgCount));      // à droite, dans un cercle
            msgBadge.setVisibility(VISIBLE);
        } else if (k == Kind.MUSIC) {
            if (media.art != null) compactLeftImg.setImageBitmap(media.art);
            else compactLeftImg.setImageDrawable(new Glyph(Glyph.PLAY, dp(22)));
            compactBars.setVisibility(VISIBLE);
        } else if (k == Kind.HEADSET) {
            showHeadsetCompact();
        } else if (k == Kind.TORCH) {
            compactLeftImg.setImageDrawable(new TorchDrawable(cAccent));
            compactRing.setLevel(torch.max > 1 ? torch.level * 100 / torch.max : 100);
            compactRing.setColors(cTrack, cAccent, null);
            compactRing.setVisibility(VISIBLE);
        } else if (k == Kind.BATTERY) {
            compactLeftImg.setImageDrawable(new BoltDrawable(cGood));
            compactRightText.setText(phone.level + " %");
            compactRightText.setTextColor(cGood);
            compactRightText.setVisibility(VISIBLE);
        } else if (k == Kind.DOWNLOAD) {
            compactLeftImg.setImageDrawable(download.icon);
            compactRightText.setText(download.indeterminate || download.max <= 0 ? "…" : pct(download) + " %");
            compactRightText.setTextColor(cText);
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
        float targetAlpha = invisible ? 0f : 1f;
        if (getAlpha() != targetAlpha) animate().alpha(targetAlpha).setDuration(animate ? 200 : 0).start(); // apparition en fondu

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
        compactRing.setVisibility(VISIBLE); // pas de pourcentage : il s'affiche dans la vue agrandie
    }

    private int levelColor(int level) {
        if (level <= prefs.getInt("headset_low", 30)) return cError; // rôle « error » de Material 3
        return cGood;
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
            if (alert == Alert.CHARGING || alert == Alert.CHARGED || alert == Alert.BATTERY_LOW) {
                startActivity(new Intent(Intent.ACTION_POWER_USAGE_SUMMARY)); return;
            }
            Kind k = cardOpen ? cardKind : alert == Alert.HEADSET ? Kind.HEADSET : currentKind();
            if (alert == Alert.MESSAGE && msgPkg != null) { launch(msgPkg); return; }
            if (k == Kind.MUSIC) {
                if (media.controller != null && media.controller.getSessionActivity() != null) sendPending(media.controller.getSessionActivity());
                else if (media.pkg != null) launch(media.pkg);
            } else if (k == Kind.DOWNLOAD) {
                if (download.content != null) sendPending(download.content); else launch(download.pkg);
            } else if (k == Kind.HEADSET) {
                startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS));
            } else if (k == Kind.TORCH) {
                if (TorchMonitor.instance != null) TorchMonitor.instance.off(); // appui long : éteindre
            } else if (k == Kind.BATTERY) {
                startActivity(new Intent(Intent.ACTION_POWER_USAGE_SUMMARY));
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
                : k == Kind.TORCH ? torchLayer : k == Kind.BATTERY ? batteryLayer : downloadLayer;
        if (k == Kind.MUSIC) { bindMedia(); h.removeCallbacks(tick); h.post(tick); }
        if (k == Kind.HEADSET) bindHeadset();
        if (k == Kind.DOWNLOAD) bindDownload();
        if (k == Kind.TORCH) bindTorch();
        if (k == Kind.BATTERY) bindBattery();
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
        btnPlay.setImageDrawable(tinted(new Glyph(media.playing ? Glyph.PAUSE : Glyph.PLAY, dp(16)), cOnAccent));
        int accent = media.art != null ? accentOf(media.art) : cAccent;
        compactBars.setColor(accent);
        mediaBars.setColor(accent);
        compactBars.setPlaying(media.playing);
        mediaBars.setPlaying(media.playing);
        mediaSeek.setVisibility(media.controller != null && media.duration > 0 ? VISIBLE : GONE);
        updateProgress();
    }

    private void bindTorch() {
        torchIcon.setImageDrawable(new TorchDrawable(cAccent));
        if (torch == null) return;
        boolean dim = torch.max > 1;
        torchSeek.setVisibility(dim ? VISIBLE : GONE);
        if (dim) { torchSeek.setMax(torch.max - 1); torchSeek.setProgress(torch.level - 1); }
    }

    private void bindBattery() {
        if (phone == null) return;
        batteryLevel.setText(phone.level + " %");
        String info;
        if (phone.full) info = "Chargé";
        else if (phone.limited) info = "Limite de charge atteinte";
        else if (phone.remainingMs > 0) {
            long min = Math.round(phone.remainingMs / 60000.0);
            info = "Plein dans " + (min >= 60 ? (min / 60) + " h " + String.format("%02d", min % 60) : min + " min");
        } else info = "En charge";
        batteryInfo.setText(info);
        batteryRing.setLevel(phone.level);
        batteryRing.setColors(cTrack, cGood, new BoltDrawable(cGood));
    }

    /** Sélecteur de sortie audio d'Android (Android 14+), sinon le panneau des réglages. */
    private void openOutputSwitcher() {
        haptic();
        boolean shown = false;
        try {
            if (Build.VERSION.SDK_INT >= 34) shown = android.media.MediaRouter2.getInstance(getContext()).showSystemOutputSwitcher();
        } catch (Exception ignored) { }
        if (!shown) {
            try {
                Intent i = new Intent("com.android.settings.panel.action.MEDIA_OUTPUT");
                if (media != null && media.pkg != null) i.putExtra("com.android.settings.panel.extra.PACKAGE_NAME", media.pkg);
                startActivity(i);
            } catch (Exception e) {
                try { startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS)); } catch (Exception ignored) { }
            }
        }
        closeCard();
    }

    private void bindHeadset() {
        if (headset == null) return;
        headsetName.setText(headset.name == null ? "Écouteurs" : headset.name);
        headsetLevel.setText(headset.level + " %");
        headsetLevel.setTextColor(levelColor(headset.level));
        headsetRing.setLevel(headset.level);
        headsetRing.setColors(cTrack, levelColor(headset.level), headsetDrawable(headset));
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
        t.setTypeface(Palette.font(bold ? 500 : 400)); // Google Sans sur Pixel
        return t;
    }

    private static Drawable tinted(Drawable d, int color) {
        d.setColorFilter(new android.graphics.PorterDuffColorFilter(color, android.graphics.PorterDuff.Mode.SRC_IN));
        return d;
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

    /** Lampe torche. */
    static class TorchDrawable extends Drawable {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        TorchDrawable(int color) { p.setColor(color); }
        @Override public void draw(Canvas c) {
            Rect b = getBounds();
            float s = Math.min(b.width(), b.height()), x = b.left + (b.width() - s) / 2f, y = b.top + (b.height() - s) / 2f;
            android.graphics.Path head = new android.graphics.Path();   // tête évasée
            head.moveTo(x + s * 0.25f, y + s * 0.08f);
            head.lineTo(x + s * 0.75f, y + s * 0.08f);
            head.lineTo(x + s * 0.68f, y + s * 0.36f);
            head.lineTo(x + s * 0.32f, y + s * 0.36f);
            head.close();
            c.drawPath(head, p);
            c.drawRoundRect(x + s * 0.36f, y + s * 0.40f, x + s * 0.64f, y + s * 0.94f, s * 0.06f, s * 0.06f, p); // manche
            Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
            dot.setColor(Color.BLACK);
            c.drawCircle(x + s * 0.5f, y + s * 0.56f, s * 0.05f, dot); // bouton
        }
        @Override public void setAlpha(int a) { p.setAlpha(a); }
        @Override public void setColorFilter(android.graphics.ColorFilter cf) { p.setColorFilter(cf); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
        @Override public int getIntrinsicWidth() { return 64; }
        @Override public int getIntrinsicHeight() { return 64; }
    }

    /** Batterie horizontale avec son niveau. */
    static class BatteryDrawable extends Drawable {
        private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG), fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int level;
        BatteryDrawable(int color, int level) {
            this.level = level;
            stroke.setColor(color); stroke.setStyle(Paint.Style.STROKE);
            fill.setColor(color);
        }
        @Override public void draw(Canvas c) {
            Rect b = getBounds();
            float s = Math.min(b.width(), b.height()), x = b.left + (b.width() - s) / 2f, y = b.top + (b.height() - s) / 2f;
            stroke.setStrokeWidth(s * 0.07f);
            RectF body = new RectF(x + s * 0.06f, y + s * 0.28f, x + s * 0.84f, y + s * 0.72f);
            c.drawRoundRect(body, s * 0.08f, s * 0.08f, stroke);
            c.drawRoundRect(x + s * 0.87f, y + s * 0.42f, x + s * 0.95f, y + s * 0.58f, s * 0.03f, s * 0.03f, fill);
            float in = s * 0.08f;
            float w = (body.width() - 2 * in) * Math.max(0.08f, Math.min(1f, level / 100f));
            c.drawRoundRect(body.left + in, body.top + in, body.left + in + w, body.bottom - in, s * 0.03f, s * 0.03f, fill);
        }
        @Override public void setAlpha(int a) { stroke.setAlpha(a); fill.setAlpha(a); }
        @Override public void setColorFilter(android.graphics.ColorFilter cf) { stroke.setColorFilter(cf); fill.setColorFilter(cf); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
        @Override public int getIntrinsicWidth() { return 64; }
        @Override public int getIntrinsicHeight() { return 64; }
    }

    /** Sortie audio : haut-parleur avec ondes. */
    static class OutputDrawable extends Drawable {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG), w = new Paint(Paint.ANTI_ALIAS_FLAG);
        OutputDrawable(int color) {
            p.setColor(color);
            w.setColor(color); w.setStyle(Paint.Style.STROKE); w.setStrokeCap(Paint.Cap.ROUND);
        }
        @Override public void draw(Canvas c) {
            Rect b = getBounds();
            float s = Math.min(b.width(), b.height()) * 0.55f;
            float x = b.exactCenterX() - s / 2f, y = b.exactCenterY() - s / 2f;
            w.setStrokeWidth(s * 0.09f);
            android.graphics.Path sp = new android.graphics.Path();
            sp.moveTo(x + s * 0.05f, y + s * 0.36f);
            sp.lineTo(x + s * 0.25f, y + s * 0.36f);
            sp.lineTo(x + s * 0.50f, y + s * 0.12f);
            sp.lineTo(x + s * 0.50f, y + s * 0.88f);
            sp.lineTo(x + s * 0.25f, y + s * 0.64f);
            sp.lineTo(x + s * 0.05f, y + s * 0.64f);
            sp.close();
            c.drawPath(sp, p);
            c.drawArc(new RectF(x + s * 0.40f, y + s * 0.28f, x + s * 0.80f, y + s * 0.72f), -50, 100, false, w);
            c.drawArc(new RectF(x + s * 0.40f, y + s * 0.08f, x + s * 1.00f, y + s * 0.92f), -50, 100, false, w);
        }
        @Override public void setAlpha(int a) { p.setAlpha(a); w.setAlpha(a); }
        @Override public void setColorFilter(android.graphics.ColorFilter cf) { p.setColorFilter(cf); w.setColorFilter(cf); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
        @Override public int getIntrinsicWidth() { return 64; }
        @Override public int getIntrinsicHeight() { return 64; }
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
