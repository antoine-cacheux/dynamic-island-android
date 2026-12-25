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
        title.setTypeface(Palette.displayFont());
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
        fx.add(toggle("Nouveaux messages (icône + nombre 3 s, sans contenu)", "messages", true));
        fx.add(toggle("Téléchargements", "downloads", true));
        fx.add(toggle("Batterie des écouteurs", "headset", true));
        fx.add(toggle("Mise en charge", "charging", true));
        fx.add(toggle("Batterie du téléphone (faible à 20 % / 10 %, chargé)", "phone_battery", true));
        fx.add(toggle("Lampe torche allumée", "torch", true));
        fx.add(toggle("Masquer en plein écran (vidéo, jeu)", "hide_fullscreen", true));
        fx.add(toggle("Réduire l'île quand le volet de notifications est ouvert", "shrink_shade", true));
        fx.add(toggle("Couleurs du thème dans la vue agrandie", "island_theme", true));
        fx.add(toggle("Retour haptique", "haptics", true));
        card(fx.toArray(new View[0]));

        header("Discrétion et confort");
        java.util.List<View> dz = new java.util.ArrayList<>();
        dz.add(toggle("Pas d'alerte pour l'appli déjà ouverte", "skip_fg", true));
        dz.add(row2("Applis exclues (île masquée quand elles sont ouvertes) : " + appCount("excluded_apps"),
                "Choisir", v -> pickApps("excluded_apps", "Masquer l'île dans…")));
        dz.add(row2("Applis sans alerte de message : " + appCount("msg_muted"),
                "Choisir", v -> pickApps("msg_muted", "Pas d'alerte de message pour…")));
        dz.add(toggle("Heures calmes (aucune alerte brève)", "quiet", false));
        dz.add(row2("De " + hhmm(prefs.getInt("quiet_start", 23 * 60)) + " à " + hhmm(prefs.getInt("quiet_end", 7 * 60)),
                "Début", v -> pickTime("quiet_start", 23 * 60), "Fin", v -> pickTime("quiet_end", 7 * 60)));
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            dz.add(row2("Tuile « Dynamic Island » dans les réglages rapides", "Ajouter", v -> {
                android.app.StatusBarManager sbm = getSystemService(android.app.StatusBarManager.class);
                sbm.requestAddTileService(new ComponentName(this, IslandTile.class), getString(R.string.app_name),
                        android.graphics.drawable.Icon.createWithResource(this, R.drawable.ic_tile), getMainExecutor(), r -> { });
            }));
        }
        card(dz.toArray(new View[0]));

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
            toggle("Fond clair pendant les réglages (mieux voir l'île en mode sombre)", "force_light", false),
            whitePillToggle()
        );

        header("Tester chaque affichage");
        root.addView(label("Chaque bouton montre l'affichage sur la vraie île, même pendant les heures calmes.", 13, pal.onSurfaceVariant));
        testGrid(
            "Message", (Runnable) () -> island().notifyMessage(getPackageName(), getDrawable(R.drawable.ic_launcher), 3),
            "Mise en charge", (Runnable) () -> island().showCharging(true, batteryPct()),
            "Chargé", (Runnable) () -> island().showCharged(100, false),
            "Limite de charge", (Runnable) () -> island().showCharged(80, true),
            "Batterie 20 %", (Runnable) () -> island().showBatteryLow(20),
            "Batterie 10 %", (Runnable) () -> island().showBatteryLow(10),
            "Écouteurs connectés", (Runnable) () -> testHeadset(72, true),
            "Écouteurs faibles", (Runnable) () -> testHeadset(15, false),
            "Lampe torche", (Runnable) () -> { if (TorchMonitor.instance != null) TorchMonitor.instance.toggle(); },
            "Téléchargement", (Runnable) this::testDownload,
            "Musique", (Runnable) this::testMusic,
            "Charge (vue agrandie)", (Runnable) this::testBatteryCard
        );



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
        // la pilule blanche ne sert qu'au réglage : elle redevient noire en quittant l'appli
        prefs.edit().putBoolean("white_pill", false).apply();
        if (whiteSwitch != null) whiteSwitch.setChecked(false);
    }

    // ---------------------------------------------------------------- tests

    private IslandView island() { return Edition.island(); }

    private int batteryPct() {
        return ((BatteryManager) getSystemService(BATTERY_SERVICE)).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
    }

    /** Grille de boutons de test, deux par ligne. Arguments : libellé, action, libellé, action… */
    private void testGrid(Object... items) {
        for (int k = 0; k < items.length; k += 4) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setPadding(0, dp(10), 0, 0);
            for (int m = k; m < Math.min(items.length, k + 4); m += 2) {
                String name = (String) items[m];
                Runnable r = (Runnable) items[m + 1];
                if (m > k) row.addView(new View(this), new LinearLayout.LayoutParams(dp(10), 1));
                row.addView(button(name, v -> {
                    IslandView isl = island();
                    if (isl == null) { toastNotReady(); return; }
                    isl.runTest(r);
                }), new LinearLayout.LayoutParams(0, -2, 1f));
            }
            root.addView(row);
        }
    }

    private void testHeadset(int level, boolean announce) {
        IslandView.Headset hs = new IslandView.Headset();
        java.util.List<android.bluetooth.BluetoothDevice> bonded = HeadsetMonitor.bondedAudio(this);
        hs.name = bonded.isEmpty() ? "Écouteurs" : HeadsetMonitor.nameOf(bonded.get(0));
        hs.address = bonded.isEmpty() ? "00:00:00:00:00:00" : bonded.get(0).getAddress();
        hs.image = HeadsetMonitor.loadImage(this, hs.address);
        hs.earbuds = true;
        hs.level = level;
        island().setHeadset(hs, announce);
        root.postDelayed(() -> {
            if (HeadsetMonitor.instance != null) HeadsetMonitor.instance.reloadImages();
            else if (island() != null) island().setHeadset(null, false);
        }, 6000);
    }

    private void testDownload() {
        IslandView.Download d = new IslandView.Download();
        d.pkg = getPackageName();
        d.appName = "Test";
        d.icon = getDrawable(R.drawable.ic_launcher);
        d.progress = 42;
        d.max = 100;
        island().setDownload(d);
        root.postDelayed(NotifListener::rescanNow, 6000);
    }

    private void testMusic() {
        IslandView.Media m = new IslandView.Media();
        m.title = "Titre de test";
        m.artist = "Artiste";
        m.playing = true;
        m.pkg = getPackageName();
        island().setMedia(m);
        root.postDelayed(() -> {
            if (NotifListener.instance != null) NotifListener.pushMediaToIsland();
            else if (island() != null) island().setMedia(null);
        }, 8000);
    }

    private void testBatteryCard() {
        IslandView.PhoneBattery b = new IslandView.PhoneBattery();
        b.level = batteryPct();
        b.remainingMs = 65 * 60_000L;
        island().setPhoneBattery(b);
        island().showCharging(true, b.level);
        root.postDelayed(() -> { if (BatteryMonitor.instance != null) BatteryMonitor.instance.push(); }, 8000);
    }

    // ---------------------------------------------------------------- discrétion

    /** Liste des applis (avec icône d'accueil), cases à cocher, enregistrée dans un ensemble de préférences. */
    private void pickApps(String key, String title) {
        android.content.pm.PackageManager pm = getPackageManager();
        Intent main = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        java.util.List<android.content.pm.ResolveInfo> ris = pm.queryIntentActivities(main, 0);
        java.util.TreeMap<String, String> apps = new java.util.TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (android.content.pm.ResolveInfo ri : ris) {
            String pkg = ri.activityInfo.packageName;
            if (pkg.equals(getPackageName())) continue;
            apps.put(ri.loadLabel(pm).toString() + "\u0000" + pkg, pkg);
        }
        String[] labels = new String[apps.size()];
        String[] pkgs = new String[apps.size()];
        int n = 0;
        for (java.util.Map.Entry<String, String> e : apps.entrySet()) {
            labels[n] = e.getKey().substring(0, e.getKey().indexOf('\u0000'));
            pkgs[n++] = e.getValue();
        }
        java.util.Set<String> cur = new java.util.HashSet<>(prefs.getStringSet(key, java.util.Collections.emptySet()));
        boolean[] checked = new boolean[pkgs.length];
        for (int k = 0; k < pkgs.length; k++) checked[k] = cur.contains(pkgs[k]);
        new android.app.AlertDialog.Builder(this)
                .setTitle(title)
                .setMultiChoiceItems(labels, checked, (d, w, on) -> { if (on) cur.add(pkgs[w]); else cur.remove(pkgs[w]); })
                .setPositiveButton("OK", (d, w) -> { prefs.edit().putStringSet(key, cur).apply(); recreate(); })
                .setNegativeButton("Annuler", null)
                .show();
    }

    private String appCount(String key) {
        int c = prefs.getStringSet(key, java.util.Collections.emptySet()).size();
        return c == 0 ? "aucune" : c + " appli" + (c > 1 ? "s" : "");
    }

    private static String hhmm(int minutes) { return String.format(java.util.Locale.FRANCE, "%02d:%02d", minutes / 60, minutes % 60); }

    private void pickTime(String key, int def) {
        int cur = prefs.getInt(key, def);
        new android.app.TimePickerDialog(this, (tp, hh, mm) -> { prefs.edit().putInt(key, hh * 60 + mm).apply(); recreate(); },
                cur / 60, cur % 60, true).show();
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

    private Switch whiteSwitch;

    /** Pilule blanche le temps du réglage, pour bien la voir autour de la caméra. */
    private View whitePillToggle() {
        prefs.edit().putBoolean("white_pill", false).apply();
        whiteSwitch = (Switch) toggle("Pilule blanche (tester la position autour de la caméra)", "white_pill", false);
        return whiteSwitch;
    }

    /** Ligne : texte + un ou deux boutons. */
    private View row2(String text, String b1, View.OnClickListener l1) { return row2(text, b1, l1, null, null); }

    private View row2(String text, String b1, View.OnClickListener l1, String b2, View.OnClickListener l2) {
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, dp(8), 0, dp(8));
        r.addView(label(text, 15, pal.onSurface), new LinearLayout.LayoutParams(0, -2, 1f));
        r.addView(button(b1, l1));
        if (b2 != null) {
            r.addView(new View(this), new LinearLayout.LayoutParams(dp(6), 1));
            r.addView(button(b2, l2));
        }
        return r;
    }

    private View toggle(String text, String key, boolean def) {
        Switch s = new Switch(this);
        s.setText(text);
        s.setTextColor(pal.onSurface);
        s.setTypeface(Palette.font(400));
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
        // titre de section Material 3 : couleur primaire, casse normale
        TextView t = label(s, 14, pal.primary);
        t.setTypeface(Palette.font(500));
        t.setPadding(dp(16), dp(28), 0, dp(10));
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
        b.setTypeface(Palette.font(500));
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
        t.setTypeface(Palette.font(400));
        return t;
    }

    int dp(float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }
}
