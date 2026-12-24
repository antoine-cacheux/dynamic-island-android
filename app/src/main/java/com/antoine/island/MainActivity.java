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
    private TextView mediaStatus, btStatus;
    Palette pal;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        // Couleurs Material You du téléphone (palette du fond d'écran + mode clair / sombre)
        pal = Palette.forSettings(this);
        getWindow().getDecorView().setBackgroundColor(pal.background);
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(Color.TRANSPARENT);
        getWindow().getDecorView().post(() -> {
            android.view.WindowInsetsController c = getWindow().getInsetsController();
            int light = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                    | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            if (c != null) c.setSystemBarsAppearance(pal.dark ? 0 : light, light);
        });

        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(pal.background);
        sv.setFitsSystemWindows(true);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(56), dp(20), dp(40));
        sv.addView(root);
        setContentView(sv);

        TextView title = label(Edition.TITLE, 30, pal.onSurface);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        root.addView(title);
        root.addView(label("Une île dynamique autour de la caméra de ton Pixel.", 14, pal.onSurfaceVariant));

        header("Configuration");
        java.util.List<View> steps = new java.util.ArrayList<>(java.util.Arrays.asList(Edition.setupSteps(this)));
        steps.add(step(String.valueOf(steps.size() + 1), "Batterie des écouteurs (facultatif)",
                "Autorisation « Appareils à proximité » : sert uniquement à lire le niveau de batterie des écouteurs Bluetooth connectés.",
                "Autoriser", v -> requestPermissions(new String[]{android.Manifest.permission.BLUETOOTH_CONNECT}, 2), t -> btStatus = t));
        card(steps.toArray(new View[0]));

        header("Fonctions");
        java.util.List<View> fx = new java.util.ArrayList<>();
        fx.add(toggle("Île activée", "enabled", true));
        fx.add(toggle("Toujours visible au repos (petit cercle autour de la caméra)", "always", true));
        fx.add(toggle("Musique et vidéo", "media", true));
        fx.add(toggle("Messages non lus (icône + compteur, sans contenu)", "messages", true));
        fx.add(toggle("Téléchargements", "downloads", true));
        fx.add(toggle("Batterie des écouteurs", "headset", true));
        fx.add(toggle("Mise en charge", "charging", true));
        fx.add(toggle("Masquer en plein écran (vidéo, jeu)", "hide_fullscreen", true));
        fx.add(toggle("Couleurs du thème dans la vue agrandie", "island_theme", true));
        fx.add(toggle("Retour haptique", "haptics", true));
        card(fx.toArray(new View[0]));

        header("Ajustement autour de la caméra");
        card(
            slider("Largeur au repos (en plus de la caméra)", "idle_extra", 0, 0, 120, " dp", null),
            slider("Largeur en mode actif", "active_w", 160, 80, 360, " dp", this::previewActive),
            slider("Marge autour de la caméra", "pad", 5, 0, 16, " dp", null),
            slider("Décalage horizontal", "off_x", 0, -40, 40, " dp", null),
            slider("Décalage vertical", "off_y", 0, -20, 30, " dp", null),
            toggle("Fond clair pendant les réglages (mieux voir l'île en mode sombre)", "force_light", false)
        );

        header("Tester");
        LinearLayout tests = new LinearLayout(this);
        tests.setOrientation(LinearLayout.HORIZONTAL);
        tests.addView(button("Message", v -> {
            IslandView island = Edition.island();
            if (island == null) { toastNotReady(); return; }
            // aperçu 4 s : icône + compteur, puis retour à l'état réel
            island.setUnread(getPackageName(), getDrawable(R.drawable.ic_launcher), 2, true);
            root.postDelayed(Edition::refreshUnread, 4200);
        }), new LinearLayout.LayoutParams(0, -2, 1f));
        View gap = new View(this);
        tests.addView(gap, new LinearLayout.LayoutParams(dp(10), 1));
        tests.addView(button("Charge", v -> {
            IslandView island = Edition.island();
            if (island == null) { toastNotReady(); return; }
            BatteryManager bm = (BatteryManager) getSystemService(BATTERY_SERVICE);
            island.showCharging(true, bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY));
        }), new LinearLayout.LayoutParams(0, -2, 1f));
        root.addView(tests);



        mediaStatus = label("", 13, pal.onSurfaceVariant);
        mediaStatus.setPadding(0, dp(12), 0, 0);
        root.addView(mediaStatus);

        TextView help = label("\n" + Edition.help(), 13, pal.onSurfaceVariant);
        root.addView(help);

    }

    @Override protected void onResume() {
        super.onResume();
        Edition.onResume(this);
        if (Edition.island() != null) Edition.island().recheck();
        refreshMediaStatus();
        if (btStatus != null) status(btStatus, HeadsetMonitor.permitted(this));
    }

    private final android.os.Handler ui = new android.os.Handler(android.os.Looper.getMainLooper());
    private void refreshMediaStatus() {
        if (mediaStatus == null) return;
        IslandView isl = Edition.island();
        String ms = "Île : " + (isl == null ? "service d'accessibilité non connecté" : isl.stateDebug())
                + "\n" + Edition.mediaStatus();
        mediaStatus.setVisibility(ms == null ? View.GONE : View.VISIBLE);
        if (ms != null) mediaStatus.setText(ms);
        ui.removeCallbacksAndMessages(null);
        ui.postDelayed(this::refreshMediaStatus, 1000);
    }

    @Override public void onRequestPermissionsResult(int code, String[] perms, int[] res) {
        super.onRequestPermissionsResult(code, perms, res);
        if (HeadsetMonitor.instance != null) HeadsetMonitor.instance.start();
        onResume();
    }

    @Override protected void onPause() {
        super.onPause();
        ui.removeCallbacksAndMessages(null);
    }

    private void previewActive() {
        IslandView island = Edition.island();
        if (island == null) return;
        BatteryManager bm = (BatteryManager) getSystemService(BATTERY_SERVICE);
        island.previewActive(bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY));
    }

    private void toastNotReady() {
        android.widget.Toast.makeText(this, Edition.NOT_READY, android.widget.Toast.LENGTH_LONG).show();
    }

    // ---------------------------------------------------------------- UI helpers

    void status(TextView t, boolean ok) {
        t.setText(ok ? "✓ Activé" : "● À faire");
        t.setTextColor(ok ? pal.good : pal.error);
    }

    interface Sink { void take(TextView t); }

    View step(String n, String title, String desc, String btn, View.OnClickListener l, Sink statusSink) {
        LinearLayout v = new LinearLayout(this);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setPadding(0, dp(8), 0, dp(12));
        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView t = label(n + ". " + title, 16, pal.onSurface);
        top.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
        if (statusSink != null) { TextView st = label("", 13, pal.onSurfaceVariant); top.addView(st); statusSink.take(st); }
        v.addView(top);
        v.addView(label(desc, 13, pal.onSurfaceVariant));
        Button b = button(btn, l);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.topMargin = dp(8);
        v.addView(b, p);
        return v;
    }

    private View toggle(String text, String key, boolean def) {
        Switch s = new Switch(this);
        s.setText(text);
        s.setTextColor(pal.onSurface);
        android.content.res.ColorStateList thumb = new android.content.res.ColorStateList(
                new int[][]{{android.R.attr.state_checked}, {}}, new int[]{pal.onPrimary, pal.outline});
        android.content.res.ColorStateList track = new android.content.res.ColorStateList(
                new int[][]{{android.R.attr.state_checked}, {}}, new int[]{pal.primary, pal.background});
        s.setThumbTintList(thumb);
        s.setTrackTintList(track);
        s.setTextSize(15);
        s.setChecked(prefs.getBoolean(key, def));
        s.setPadding(0, dp(10), 0, dp(10));
        s.setOnCheckedChangeListener((c, on) -> {
            prefs.edit().putBoolean(key, on).apply();
            if (key.equals("force_light")) recreate(); // recolore l'écran
        });
        return s;
    }

    private View slider(String text, String key, int def, int min, int max, String unit, Runnable onChange) {
        LinearLayout v = new LinearLayout(this);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setPadding(0, dp(6), 0, dp(6));
        TextView t = label("", 15, pal.onSurface);
        int cur = prefs.getInt(key, def);
        t.setText(text + " : " + cur + unit);
        SeekBar sb = new SeekBar(this);
        sb.setProgressTintList(android.content.res.ColorStateList.valueOf(pal.primary));
        sb.setThumbTintList(android.content.res.ColorStateList.valueOf(pal.primary));
        sb.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(pal.outline));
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
        TextView t = label(s.toUpperCase(), 12, pal.onSurfaceVariant);
        t.setPadding(dp(4), dp(24), 0, dp(8));
        root.addView(t);
    }

    private void card(View... children) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(16), dp(8), dp(16), dp(8));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(pal.surface);
        bg.setCornerRadius(dp(24));
        c.setBackground(bg);
        for (View ch : children) c.addView(ch);
        root.addView(c);
    }

    Button button(String s, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextColor(pal.onPrimary);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(pal.primary);
        bg.setCornerRadius(dp(24)); // bouton plein Material 3, bords entièrement arrondis
        b.setBackground(bg);
        b.setOnClickListener(l);
        return b;
    }

    TextView label(String s, int sp, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        return t;
    }

    int dp(float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }
}
