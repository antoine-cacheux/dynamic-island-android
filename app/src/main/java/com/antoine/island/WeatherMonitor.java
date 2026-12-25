package com.antoine.island;

import android.Manifest;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationManager;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Alertes météo : averse, forte pluie, neige, orage, rafales dans l'heure qui vient.
 *
 * Source : Open-Meteo (gratuit, sans compte ni clé). Seule la position approximative
 * (arrondie à ~5 km) est envoyée ; rien d'autre ne quitte le téléphone.
 * Vérification toutes les 15 min, seulement quand l'écran est allumé.
 */
class WeatherMonitor {
    static WeatherMonitor instance;
    static String status = "pas encore vérifiée";

    private static final long PERIOD = 15 * 60_000L;
    private static final long REPEAT_AFTER = 2 * 3600_000L; // même alerte : pas plus d'une fois toutes les 2 h

    private final Context ctx;
    private final SharedPreferences prefs;
    private final Handler h = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private long lastFetch;
    private int lastAlertType;
    private long lastAlertAt;
    private IslandView.Weather current;

    private final Runnable poll = new Runnable() {
        @Override public void run() {
            PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
            if (pm == null || pm.isInteractive()) fetch();
            h.postDelayed(this, PERIOD);
        }
    };

    WeatherMonitor(Context ctx) {
        this.ctx = ctx;
        prefs = ctx.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE);
        instance = this;
    }

    void start() { h.post(poll); }

    void stop() {
        h.removeCallbacksAndMessages(null);
        io.shutdownNow();
        if (instance == this) instance = null;
    }

    /** Écran rallumé : on revérifie si la dernière vérification date de plus de 15 min. */
    void onScreenOn() { if (System.currentTimeMillis() - lastFetch > PERIOD) fetch(); }

    /** Réaffiche l'état réel (après un test). */
    void redeliver() {
        IslandView v = Edition.island();
        if (v != null) v.setWeather(current, false);
    }

    void fetch() {
        if (!prefs.getBoolean("weather", true)) { deliver(null); return; }
        refreshLocation(ctx);
        if (!prefs.contains("wx_lat")) { status = "position inconnue (autorise la position dans l'appli)"; return; }
        double lat = prefs.getFloat("wx_lat", 0), lon = prefs.getFloat("wx_lon", 0);
        lastFetch = System.currentTimeMillis();
        io.execute(() -> {
            try {
                IslandView.Weather w = parse(download(lat, lon));
                h.post(() -> {
                    status = "vérifiée à " + String.format(Locale.FRANCE, "%tR", System.currentTimeMillis())
                            + (w == null ? " · rien à signaler" : " · " + w.title + " " + w.detail);
                    deliver(w);
                });
            } catch (Exception e) {
                h.post(() -> status = "erreur réseau (" + e.getClass().getSimpleName() + ")");
            }
        });
    }

    private void deliver(IslandView.Weather w) {
        current = w;
        long now = System.currentTimeMillis();
        boolean isNew = w != null && (w.type != lastAlertType || now - lastAlertAt > REPEAT_AFTER);
        if (isNew) { lastAlertType = w.type; lastAlertAt = now; }
        if (w == null) lastAlertType = 0;
        IslandView v = Edition.island();
        if (v != null) v.setWeather(w, isNew);
    }

    // ------------------------------------------------------------ position

    static boolean permitted(Context c) {
        return c.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    /** Dernière position connue du téléphone (aucune recherche GPS), arrondie à ~5 km. */
    static void refreshLocation(Context c) {
        if (!permitted(c)) return;
        try {
            LocationManager lm = c.getSystemService(LocationManager.class);
            Location best = null;
            for (String prov : new String[]{LocationManager.FUSED_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER}) {
                Location l = lm.getLastKnownLocation(prov);
                if (l != null && (best == null || l.getTime() > best.getTime())) best = l;
            }
            if (best != null) store(c, best);
        } catch (Exception ignored) { }
    }

    /** Demande une position fraîche (écran de l'appli ouvert). */
    static void requestFreshLocation(Context c, Runnable done) {
        if (!permitted(c)) return;
        try {
            LocationManager lm = c.getSystemService(LocationManager.class);
            String prov = lm.hasProvider(LocationManager.FUSED_PROVIDER) ? LocationManager.FUSED_PROVIDER : LocationManager.NETWORK_PROVIDER;
            lm.getCurrentLocation(prov, null, c.getMainExecutor(), l -> {
                if (l != null) store(c, l);
                if (done != null) done.run();
            });
        } catch (Exception ignored) { }
    }

    private static void store(Context c, Location l) {
        c.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE).edit()
                .putFloat("wx_lat", (float) (Math.round(l.getLatitude() * 20) / 20.0))
                .putFloat("wx_lon", (float) (Math.round(l.getLongitude() * 20) / 20.0))
                .apply();
    }

    // ------------------------------------------------------------ prévision

    private static String download(double lat, double lon) throws Exception {
        String vars = "precipitation,weather_code,wind_gusts_10m";
        URL url = new URL(String.format(Locale.US,
                "https://api.open-meteo.com/v1/forecast?latitude=%.2f&longitude=%.2f"
                        + "&minutely_15=%s&forecast_minutely_15=6&past_minutely_15=1"
                        + "&hourly=%s&forecast_hours=2&timezone=GMT",
                lat, lon, vars, vars));
        HttpURLConnection c = (HttpURLConnection) url.openConnection();
        c.setConnectTimeout(10_000);
        c.setReadTimeout(10_000);
        try (BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream()))) {
            StringBuilder sb = new StringBuilder();
            for (String line; (line = r.readLine()) != null; ) sb.append(line);
            return sb.toString();
        } finally { c.disconnect(); }
    }

    /** Cherche l'intempérie la plus sévère dans l'heure qui vient (null = rien). */
    static IslandView.Weather parse(String json) throws Exception {
        JSONObject o = new JSONObject(json);
        IslandView.Weather w = scan(o.optJSONObject("minutely_15"), 15);
        return w != null ? w : scan(o.optJSONObject("hourly"), 60);
    }

    private static IslandView.Weather scan(JSONObject block, int slotMin) {
        if (block == null) return null;
        JSONArray time = block.optJSONArray("time");
        JSONArray rain = block.optJSONArray("precipitation");
        JSONArray code = block.optJSONArray("weather_code");
        JSONArray gust = block.optJSONArray("wind_gusts_10m");
        if (time == null) return null;
        long now = System.currentTimeMillis() / 1000;
        int bestSev = 0; long bestAt = 0; double bestGust = 0; int bestType = 0;
        for (int i = 0; i < time.length(); i++) {
            long start = LocalDateTime.parse(time.optString(i)).toEpochSecond(ZoneOffset.UTC);
            long end = start + slotMin * 60L;
            if (end <= now || start > now + 3600) continue; // on regarde l'heure qui vient
            double mm = rain == null || rain.isNull(i) ? 0 : rain.optDouble(i, 0) * (15.0 / slotMin); // mm par 15 min
            int wc = code == null || code.isNull(i) ? 0 : code.optInt(i, 0);
            double g = gust == null || gust.isNull(i) ? 0 : gust.optDouble(i, 0);
            int type = 0, sev = 0;
            if (wc >= 95) { type = IslandView.Weather.STORM; sev = 5; }
            else if (g >= 70) { type = IslandView.Weather.WIND; sev = 4; }
            else if (((wc >= 71 && wc <= 77) || wc == 85 || wc == 86) && mm > 0) { type = IslandView.Weather.SNOW; sev = 3; }
            else if (wc == 82 || wc == 65 || mm >= 2) { type = IslandView.Weather.HEAVY_RAIN; sev = 2; }
            else if (((wc >= 80 && wc <= 81) && mm > 0.1) || mm >= 0.5) { type = IslandView.Weather.SHOWER; sev = 1; }
            if (sev > bestSev) { bestSev = sev; bestType = type; bestAt = start; bestGust = g; }
        }
        if (bestSev == 0) return null;
        IslandView.Weather w = new IslandView.Weather();
        w.type = bestType;
        long mins = Math.max(0, (bestAt - now) / 60);
        String when = mins <= 2 ? "maintenant" : "dans " + (mins < 60 ? mins + " min" : "1 h");
        w.shortText = mins <= 2 ? "Maint." : mins < 60 ? mins + " min" : "1 h";
        switch (bestType) {
            case IslandView.Weather.STORM: w.title = "Orage"; w.detail = when; break;
            case IslandView.Weather.WIND:
                w.title = "Rafales";
                w.detail = "jusqu'à " + Math.round(bestGust) + " km/h · " + when;
                w.shortText = Math.round(bestGust) + " km/h";
                break;
            case IslandView.Weather.SNOW: w.title = "Neige"; w.detail = when; break;
            case IslandView.Weather.HEAVY_RAIN: w.title = "Forte pluie"; w.detail = when; break;
            default: w.title = "Averse"; w.detail = when;
        }
        return w;
    }
}
