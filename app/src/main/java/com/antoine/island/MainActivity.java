package com.antoine.island;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Bundle;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;

public class MainActivity extends Activity {
    static final String PREFS = "island";
    private SharedPreferences prefs;
    private LinearLayout root;
    private TextView a11yStatus, notifStatus, mediaStatus, privacyLog;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        getWindow().setStatusBarColor(Color.WHITE);
        getWindow().setNavigationBarColor(Color.WHITE);
        // Icônes de la barre d'état en foncé : on voit la 4G, l'heure… autour de l'île
        getWindow().getDecorView().post(() -> {
            android.view.WindowInsetsController c = getWindow().getInsetsController();
            if (c != null) c.setSystemBarsAppearance(
                    android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                            | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
                    android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                            | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS);
        });

        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(Color.WHITE);
        sv.setFitsSystemWindows(true);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(56), dp(20), dp(40));
        sv.addView(root);
        setContentView(sv);

        TextView title = label("Dynamic Island", 30, Color.BLACK);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        root.addView(title);
        root.addView(label("Une île dynamique autour de la caméra de ton Pixel.", 14, 0xFF6C6C70));

        header("Configuration");
        card(
            step("1", "Autoriser les paramètres restreints",
                "Appli installée hors Play Store : ouvre Infos de l'appli → menu ⋮ en haut à droite → « Autoriser les paramètres restreints ».",
                "Ouvrir les infos de l'appli", v -> startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + getPackageName()))), null),
            step("2", "Activer le service d'accessibilité",
                "Accessibilité → Applis téléchargées → Dynamic Island → activer. Il sert seulement à dessiner au-dessus de la barre d'état.",
                "Ouvrir Accessibilité", v -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)),
                t -> a11yStatus = t),
            step("3", "Autoriser l'accès aux notifications",
                "Pour afficher tes notifications et la musique en cours dans l'île.",
                "Ouvrir l'accès aux notifications", v -> {
                    Intent i = new Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS);
                    i.putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
                            new ComponentName(this, NotifListener.class).flattenToString());
                    try { startActivity(i); }
                    catch (Exception e) { startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)); }
                }, t -> notifStatus = t)
        );

        header("Fonctions");
        card(
            toggle("Île activée", "enabled", true),
            toggle("Toujours visible (sinon seulement lors d'un évènement)", "always", true),
            toggle("Notifications", "notifs", true),
            toggle("Musique en cours", "media", true),
            toggle("Branchement du chargeur", "charging", true),
            toggle("Alarmes de l'Horloge", "timers", true),
            toggle("Indicateur caméra / micro (point vert / orange)", "privacy", true),
            toggle("Alerte quand la caméra ou le micro s'allume", "privacy_alert", true),
            toggle("Retour haptique", "haptics", true)
        );

        header("Ajustement autour de la caméra");
        card(
            slider("Largeur au repos (en plus de la caméra)", "idle_extra", 0, 0, 120, " dp", null),
            slider("Largeur en mode actif (musique, charge)", "active_w", 200, 80, 360, " dp", this::previewActive),
            slider("Marge autour de la caméra", "pad", 5, 0, 16, " dp", null),
            slider("Décalage horizontal", "off_x", 0, -40, 40, " dp", null),
            slider("Décalage vertical", "off_y", 0, -20, 30, " dp", null),
            slider("Durée d'une notification", "notif_secs", 4, 2, 10, " s", null)
        );

        header("Tester");
        LinearLayout tests = new LinearLayout(this);
        tests.setOrientation(LinearLayout.HORIZONTAL);
        tests.addView(button("Notification", v -> {
            IslandService s = IslandService.instance;
            if (s == null || s.island == null) { toastNotReady(); return; }
            s.island.showNotification("Messages", "Test", "Ça marche ! La carte flotte sous l'île 🎉",
                    getDrawable(R.drawable.ic_launcher), null);
        }), new LinearLayout.LayoutParams(0, -2, 1f));
        View gap = new View(this);
        tests.addView(gap, new LinearLayout.LayoutParams(dp(10), 1));
        tests.addView(button("Charge", v -> {
            IslandService s = IslandService.instance;
            if (s == null || s.island == null) { toastNotReady(); return; }
            BatteryManager bm = (BatteryManager) getSystemService(BATTERY_SERVICE);
            s.island.showCharging(true, bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY));
        }), new LinearLayout.LayoutParams(0, -2, 1f));
        root.addView(tests);


        header("Journal caméra / micro");
        privacyLog = label("", 12, 0xFF3A3A3C);
        privacyLog.setTextIsSelectable(true);
        TextView logNote = label("L'appli indiquée est celle qui était au premier plan : Android ne dit pas avec certitude qui utilise la caméra.", 11, 0xFF6C6C70);
        logNote.setPadding(0, dp(8), 0, 0);
        Button clear = button("Effacer le journal", v -> { PrivacyMonitor.clearLog(this); privacyLog.setText(PrivacyMonitor.readLog(this)); });
        LinearLayout.LayoutParams clp2 = new LinearLayout.LayoutParams(-1, -2);
        clp2.topMargin = dp(10);
        clear.setLayoutParams(clp2);
        card(privacyLog, logNote, clear);

        mediaStatus = label("", 13, 0xFF6C6C70);
        mediaStatus.setPadding(0, dp(12), 0, 0);
        root.addView(mediaStatus);

        TextView help = label("\nAstuces : touche l'île pendant la musique pour ouvrir le lecteur, appui long ou glissé vers le bas pour l'agrandir, glissé vers le haut pour la refermer. Touche une notification pour ouvrir l'appli. Une fois la carte ouverte, touche n'importe où ailleurs pour la refermer, ou glisse-la vers le haut. Touche la carte du lecteur pour ouvrir l'appli de musique.", 13, 0xFF6C6C70);
        root.addView(help);

    }

    @Override protected void onResume() {
        super.onResume();
        boolean a11y = IslandService.instance != null || isA11yEnabled();
        boolean notif = isNotifEnabled();
        if (a11yStatus != null) status(a11yStatus, a11y);
        if (notifStatus != null) status(notifStatus, notif);
        // Après une mise à jour, Android oublie souvent de reconnecter l'écoute des notifications
        if (notif && NotifListener.instance == null) {
            android.service.notification.NotificationListenerService.requestRebind(new ComponentName(this, NotifListener.class));
        }
        NotifListener.pushMediaToIsland();
        refreshMediaStatus();
        if (privacyLog != null) privacyLog.setText(PrivacyMonitor.readLog(this));
    }

    private final android.os.Handler ui = new android.os.Handler(android.os.Looper.getMainLooper());
    private void refreshMediaStatus() {
        if (mediaStatus == null) return;
        mediaStatus.setText("Musique détectée : " + NotifListener.mediaDebug);
        ui.removeCallbacksAndMessages(null);
        ui.postDelayed(this::refreshMediaStatus, 1000);
    }

    @Override protected void onPause() {
        super.onPause();
        ui.removeCallbacksAndMessages(null);
    }

    private boolean isA11yEnabled() {
        String s = Settings.Secure.getString(getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        return s != null && s.contains(getPackageName() + "/");
    }

    private boolean isNotifEnabled() {
        String s = Settings.Secure.getString(getContentResolver(), "enabled_notification_listeners");
        return !TextUtils.isEmpty(s) && s.contains(getPackageName() + "/");
    }

    private void previewActive() {
        IslandService s = IslandService.instance;
        if (s == null || s.island == null) return;
        BatteryManager bm = (BatteryManager) getSystemService(BATTERY_SERVICE);
        s.island.previewActive(bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY));
    }

    private void toastNotReady() {
        android.widget.Toast.makeText(this, "Active d'abord le service d'accessibilité (étape 2)", android.widget.Toast.LENGTH_LONG).show();
    }

    // ---------------------------------------------------------------- UI helpers

    private void status(TextView t, boolean ok) {
        t.setText(ok ? "✓ Activé" : "● À faire");
        t.setTextColor(ok ? 0xFF248A3D : 0xFFC93400);
    }

    private interface Sink { void take(TextView t); }

    private View step(String n, String title, String desc, String btn, View.OnClickListener l, Sink statusSink) {
        LinearLayout v = new LinearLayout(this);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setPadding(0, dp(8), 0, dp(12));
        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView t = label(n + ". " + title, 16, Color.BLACK);
        top.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
        if (statusSink != null) { TextView st = label("", 13, 0xFF6C6C70); top.addView(st); statusSink.take(st); }
        v.addView(top);
        v.addView(label(desc, 13, 0xFF6C6C70));
        Button b = button(btn, l);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.topMargin = dp(8);
        v.addView(b, p);
        return v;
    }

    private View toggle(String text, String key, boolean def) {
        Switch s = new Switch(this);
        s.setText(text);
        s.setTextColor(Color.BLACK);
        s.setTextSize(15);
        s.setChecked(prefs.getBoolean(key, def));
        s.setPadding(0, dp(10), 0, dp(10));
        s.setOnCheckedChangeListener((c, on) -> prefs.edit().putBoolean(key, on).apply());
        return s;
    }

    private View slider(String text, String key, int def, int min, int max, String unit, Runnable onChange) {
        LinearLayout v = new LinearLayout(this);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setPadding(0, dp(6), 0, dp(6));
        TextView t = label("", 15, Color.BLACK);
        int cur = prefs.getInt(key, def);
        t.setText(text + " : " + cur + unit);
        SeekBar sb = new SeekBar(this);
        sb.setMax(max - min);
        sb.setProgress(cur - min);
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean u) {
                int val = p + min;
                t.setText(text + " : " + val + unit);
                prefs.edit().putInt(key, val).apply();
                if (u && onChange != null) onChange.run();
            }
            @Override public void onStartTrackingTouch(SeekBar s) { }
            @Override public void onStopTrackingTouch(SeekBar s) { }
        });
        v.addView(t);
        v.addView(sb);
        return v;
    }

    private void header(String s) {
        TextView t = label(s.toUpperCase(), 12, 0xFF6C6C70);
        t.setPadding(dp(4), dp(24), 0, dp(8));
        root.addView(t);
    }

    private void card(View... children) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(16), dp(8), dp(16), dp(8));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFFF2F2F7);
        bg.setCornerRadius(dp(18));
        c.setBackground(bg);
        for (View ch : children) c.addView(ch);
        root.addView(c);
    }

    private Button button(String s, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFF0A84FF);
        bg.setCornerRadius(dp(14));
        b.setBackground(bg);
        b.setOnClickListener(l);
        return b;
    }

    private TextView label(String s, int sp, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        return t;
    }

    private int dp(float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }
}
