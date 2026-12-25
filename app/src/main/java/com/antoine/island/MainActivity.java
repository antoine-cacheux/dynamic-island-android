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
    private TextView mediaStatus, btStatus, wxStatus;
    private LinearLayout headsetList;
    private String pickingFor; // adresse de l'appareil dont on choisit l'image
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
        steps.add(step(String.valueOf(steps.size() + 1), "Alertes météo (facultatif)",
                "Position approximative (à ~5 km près) envoyée au service gratuit Open-Meteo pour prévoir averses, orages, rafales et neige dans l'heure. Rien d'autre ne quitte le téléphone.",
                "Autoriser la position", v -> requestPermissions(new String[]{android.Manifest.permission.ACCESS_COARSE_LOCATION}, 3), t -> wxStatus = t));
        card(steps.toArray(new View[0]));

        header("Fonctions");
        java.util.List<View> fx = new java.util.ArrayList<>();
        fx.add(toggle("Île activée", "enabled", true));
        fx.add(toggle("Toujours visible au repos (petit cercle autour de la caméra)", "always", true));
        fx.add(toggle("Musique et vidéo", "media", true));
        fx.add(toggle("Messages non lus (icône + compteur, sans contenu)", "messages", true));
        fx.add(toggle("Téléchargements", "downloads", true));
        fx.add(toggle("Batterie des écouteurs", "headset", true));
        fx.add(toggle("Alertes météo (averse, orage, rafales, neige)", "weather", true));
        fx.add(toggle("Mise en charge", "charging", true));
        fx.add(toggle("Masquer en plein écran (vidéo, jeu)", "hide_fullscreen", true));
        fx.add(toggle("Réduire l'île quand le volet de notifications est ouvert", "shrink_shade", true));
        fx.add(toggle("Couleurs du thème dans la vue agrandie", "island_theme", true));
        fx.add(toggle("Retour haptique", "haptics", true));
        card(fx.toArray(new View[0]));

        header("Écouteurs");
        headsetList = new LinearLayout(this);
        headsetList.setOrientation(LinearLayout.VERTICAL);
        card(
            label("La batterie s'affiche une fois à la connexion, puis en appuyant sur l'île. "
                    + "Elle reste dans la pilule seulement quand elle est faible.", 13, pal.onSurfaceVariant),
            slider("Batterie faible à partir de", "headset_low", 30, 10, 50, " %", null),
            label("\nImage de tes écouteurs (photo ou capture de l'image affichée par Android à la connexion) :", 13, pal.onSurfaceVariant),
            headsetList
        );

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
        LinearLayout tests2 = new LinearLayout(this);
        tests2.setOrientation(LinearLayout.HORIZONTAL);
        tests2.setPadding(0, dp(10), 0, 0);
        tests2.addView(button("Écouteurs", v -> {
            IslandView island = Edition.island();
            if (island == null) { toastNotReady(); return; }
            IslandView.Headset hs = new IslandView.Headset();
            java.util.List<android.bluetooth.BluetoothDevice> bonded = HeadsetMonitor.bondedAudio(this);
            hs.name = bonded.isEmpty() ? "Écouteurs" : HeadsetMonitor.nameOf(bonded.get(0));
            hs.address = bonded.isEmpty() ? "00:00:00:00:00:00" : bonded.get(0).getAddress();
            hs.image = HeadsetMonitor.loadImage(this, hs.address);
            hs.earbuds = true;
            hs.level = 72;
            island.setHeadset(hs, true);
            root.postDelayed(() -> { if (HeadsetMonitor.instance != null) HeadsetMonitor.instance.reloadImages(); else island.setHeadset(null, false); }, 4200);
        }), new LinearLayout.LayoutParams(0, -2, 1f));
        tests2.addView(new View(this), new LinearLayout.LayoutParams(dp(10), 1));
        tests2.addView(button("Météo", v -> {
            IslandView island = Edition.island();
            if (island == null) { toastNotReady(); return; }
            IslandView.Weather w = new IslandView.Weather();
            w.type = IslandView.Weather.SHOWER; w.title = "Averse"; w.detail = "dans 15 min"; w.shortText = "15 min";
            island.setWeather(w, true);
            root.postDelayed(() -> { if (WeatherMonitor.instance != null) WeatherMonitor.instance.redeliver(); else island.setWeather(null, false); }, 4200);
        }), new LinearLayout.LayoutParams(0, -2, 1f));
        root.addView(tests2);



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
        if (wxStatus != null) status(wxStatus, WeatherMonitor.permitted(this));
        if (WeatherMonitor.permitted(this)) WeatherMonitor.requestFreshLocation(this, () -> {
            if (WeatherMonitor.instance != null) WeatherMonitor.instance.fetch();
        });
        buildHeadsetList();
    }

    /** Liste des écouteurs appairés, avec le choix d'une image pour chacun. */
    private void buildHeadsetList() {
        if (headsetList == null) return;
        headsetList.removeAllViews();
        java.util.List<android.bluetooth.BluetoothDevice> devs = HeadsetMonitor.bondedAudio(this);
        if (devs.isEmpty()) {
            headsetList.addView(label(HeadsetMonitor.permitted(this)
                    ? "Aucun écouteur appairé." : "Autorise d'abord « Appareils à proximité » (Configuration).", 13, pal.onSurfaceVariant));
            return;
        }
        for (android.bluetooth.BluetoothDevice d : devs) {
            String addr = d.getAddress();
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(8), 0, dp(4));
            android.widget.ImageView img = new android.widget.ImageView(this);
            android.graphics.Bitmap bm = HeadsetMonitor.loadImage(this, addr);
            if (bm != null) img.setImageBitmap(bm);
            else img.setImageDrawable(new IslandView.HeadphonesDrawable(pal.onSurfaceVariant));
            row.addView(img, new LinearLayout.LayoutParams(dp(40), dp(40)));
            TextView n = label(HeadsetMonitor.nameOf(d), 15, pal.onSurface);
            n.setPadding(dp(12), 0, dp(8), 0);
            row.addView(n, new LinearLayout.LayoutParams(0, -2, 1f));
            if (bm != null) {
                Button rm = button("Retirer", v -> {
                    HeadsetMonitor.imageFile(this, addr).delete();
                    if (HeadsetMonitor.instance != null) HeadsetMonitor.instance.reloadImages();
                    buildHeadsetList();
                });
                row.addView(rm);
                row.addView(new View(this), new LinearLayout.LayoutParams(dp(6), 1));
            }
            row.addView(button(bm == null ? "Choisir une image" : "Changer", v -> {
                pickingFor = addr;
                // sélecteur de photos d'Android : aucune autorisation d'accès aux fichiers nécessaire
                Intent i = new Intent(android.provider.MediaStore.ACTION_PICK_IMAGES);
                i.setType("image/*");
                try { startActivityForResult(i, 10); }
                catch (Exception e) { startActivityForResult(new Intent(Intent.ACTION_GET_CONTENT).setType("image/*"), 10); }
            }));
            headsetList.addView(row);
        }
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != 10 || res != RESULT_OK || data == null || data.getData() == null || pickingFor == null) return;
        try {
            android.graphics.Bitmap src = android.graphics.ImageDecoder.decodeBitmap(
                    android.graphics.ImageDecoder.createSource(getContentResolver(), data.getData()),
                    (dec, info, s) -> {
                        int w = info.getSize().getWidth(), hgt = info.getSize().getHeight();
                        float k = Math.min(1f, 256f / Math.max(w, hgt));
                        dec.setTargetSize(Math.max(1, Math.round(w * k)), Math.max(1, Math.round(hgt * k)));
                        dec.setAllocator(android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE);
                    });
            // recadrage carré centré
            int side = Math.min(src.getWidth(), src.getHeight());
            android.graphics.Bitmap sq = android.graphics.Bitmap.createBitmap(src,
                    (src.getWidth() - side) / 2, (src.getHeight() - side) / 2, side, side);
            try (java.io.FileOutputStream out = new java.io.FileOutputStream(HeadsetMonitor.imageFile(this, pickingFor))) {
                sq.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out);
            }
            if (HeadsetMonitor.instance != null) HeadsetMonitor.instance.reloadImages();
        } catch (Exception e) {
            android.widget.Toast.makeText(this, "Image illisible", android.widget.Toast.LENGTH_SHORT).show();
        }
        pickingFor = null;
        buildHeadsetList();
    }

    private final android.os.Handler ui = new android.os.Handler(android.os.Looper.getMainLooper());
    private void refreshMediaStatus() {
        if (mediaStatus == null) return;
        IslandView isl = Edition.island();
        String ms = "Île : " + (isl == null ? "service d'accessibilité non connecté" : isl.stateDebug())
                + "\n" + Edition.mediaStatus()
                + "\nMétéo : " + (prefs.getBoolean("weather", true) ? WeatherMonitor.status : "désactivée");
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
