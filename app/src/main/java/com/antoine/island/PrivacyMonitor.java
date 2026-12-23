package com.antoine.island;

import android.app.KeyguardManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.drawable.Drawable;
import android.hardware.camera2.CameraManager;
import android.media.AudioManager;
import android.media.AudioRecordingConfiguration;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Surveille l'utilisation de la caméra et du micro par n'importe quelle appli.
 * Aucune permission caméra/micro n'est nécessaire : Android signale simplement
 * qu'une caméra est occupée, ou qu'un enregistrement audio est en cours.
 * Android ne dit pas QUELLE appli s'en sert : on note l'appli au premier plan à ce moment-là.
 */
class PrivacyMonitor {
    private static final String LOG_KEY = "privacy_log";
    private static final int LOG_MAX = 50;

    private final IslandService svc;
    private final SharedPreferences prefs;
    private final Handler h = new Handler(Looper.getMainLooper());
    private final CameraManager cm;
    private final AudioManager am;

    private final Set<String> camsInUse = new HashSet<>();
    private boolean cam, mic;
    private long camStart, micStart;
    private String camApp, micApp;
    private String fgPkg;

    private final CameraManager.AvailabilityCallback camCb = new CameraManager.AvailabilityCallback() {
        @Override public void onCameraUnavailable(String id) { camsInUse.add(id); update(); }
        @Override public void onCameraAvailable(String id) { camsInUse.remove(id); update(); }
    };

    private final AudioManager.AudioRecordingCallback micCb = new AudioManager.AudioRecordingCallback() {
        @Override public void onRecordingConfigChanged(List<AudioRecordingConfiguration> configs) {
            micNow = configs != null && !configs.isEmpty();
            update();
        }
    };
    private boolean micNow;

    PrivacyMonitor(IslandService svc) {
        this.svc = svc;
        prefs = svc.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE);
        cm = (CameraManager) svc.getSystemService(Context.CAMERA_SERVICE);
        am = (AudioManager) svc.getSystemService(Context.AUDIO_SERVICE);
    }

    void start() {
        try { cm.registerAvailabilityCallback(camCb, h); } catch (Exception ignored) { }
        try {
            am.registerAudioRecordingCallback(micCb, h);
            List<AudioRecordingConfiguration> now = am.getActiveRecordingConfigurations();
            micNow = now != null && !now.isEmpty();
        } catch (Exception ignored) { }
        update();
    }

    void stop() {
        try { cm.unregisterAvailabilityCallback(camCb); } catch (Exception ignored) { }
        try { am.unregisterAudioRecordingCallback(micCb); } catch (Exception ignored) { }
        h.removeCallbacksAndMessages(null);
    }

    /** Appli au premier plan, d'après les évènements d'accessibilité (changement de fenêtre). */
    void onForeground(CharSequence pkg) {
        if (pkg == null) return;
        String p = pkg.toString();
        if (p.equals(svc.getPackageName()) || p.equals("com.android.systemui")) return;
        fgPkg = p;
    }

    private void update() {
        boolean camNow = !camsInUse.isEmpty();
        long now = System.currentTimeMillis();

        if (camNow && !cam) {
            camStart = now;
            camApp = guess();
            log("Caméra", camApp, now);
            maybeAlert(true, camApp);
        } else if (!camNow && cam) {
            closeLog("Caméra", now - camStart);
        }
        if (micNow && !mic) {
            micStart = now;
            micApp = guess();
            log("Micro", micApp, now);
            if (!camNow) maybeAlert(false, micApp);
        } else if (!micNow && mic) {
            closeLog("Micro", now - micStart);
        }
        cam = camNow;
        mic = micNow;
        push();
    }

    void push() {
        IslandView v = svc.island;
        if (v == null) return;
        String app = cam ? camApp : micApp;
        v.setPrivacy(cam, mic, label(app), icon(app), cam ? camStart : micStart);
    }

    private void maybeAlert(boolean isCam, String pkg) {
        if (!prefs.getBoolean("privacy", true) || !prefs.getBoolean("privacy_alert", true)) return;
        // Pas d'alerte pour le déverrouillage par le visage / l'écran de verrouillage
        KeyguardManager km = (KeyguardManager) svc.getSystemService(Context.KEYGUARD_SERVICE);
        if (km != null && km.isKeyguardLocked()) return;
        IslandView v = svc.island;
        if (v != null) v.showPrivacyAlert(isCam, label(pkg), icon(pkg));
    }

    private String guess() {
        KeyguardManager km = (KeyguardManager) svc.getSystemService(Context.KEYGUARD_SERVICE);
        if (km != null && km.isKeyguardLocked()) return "android:lockscreen";
        return fgPkg;
    }

    private String label(String pkg) {
        if (pkg == null) return "inconnue";
        if (pkg.equals("android:lockscreen")) return "écran de verrouillage";
        try {
            return svc.getPackageManager().getApplicationLabel(svc.getPackageManager().getApplicationInfo(pkg, 0)).toString();
        } catch (Exception e) { return pkg; }
    }

    private Drawable icon(String pkg) {
        if (pkg == null || pkg.startsWith("android:")) return null;
        try { return svc.getPackageManager().getApplicationIcon(pkg); } catch (Exception e) { return null; }
    }

    // ------------------------------------------------------------ journal

    private void log(String type, String pkg, long t) {
        try {
            JSONArray a = new JSONArray(prefs.getString(LOG_KEY, "[]"));
            JSONObject o = new JSONObject();
            o.put("t", t);
            o.put("type", type);
            o.put("app", label(pkg));
            o.put("dur", -1);
            JSONArray b = new JSONArray();
            b.put(o);
            for (int i = 0; i < a.length() && i < LOG_MAX - 1; i++) b.put(a.get(i));
            prefs.edit().putString(LOG_KEY, b.toString()).apply();
        } catch (Exception ignored) { }
    }

    private void closeLog(String type, long dur) {
        try {
            JSONArray a = new JSONArray(prefs.getString(LOG_KEY, "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                if (type.equals(o.optString("type")) && o.optLong("dur") < 0) { o.put("dur", dur); break; }
            }
            prefs.edit().putString(LOG_KEY, a.toString()).apply();
        } catch (Exception ignored) { }
    }

    static String readLog(Context c) {
        SharedPreferences p = c.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE);
        StringBuilder sb = new StringBuilder();
        SimpleDateFormat f = new SimpleDateFormat("dd/MM HH:mm:ss", Locale.getDefault());
        try {
            JSONArray a = new JSONArray(p.getString(LOG_KEY, "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                long d = o.optLong("dur");
                String dur = d < 0 ? "en cours" : formatDur(d);
                sb.append(o.optString("type").equals("Caméra") ? "🟢 " : "🟠 ")
                  .append(f.format(new Date(o.optLong("t")))).append("  ")
                  .append(o.optString("type")).append(" · ").append(o.optString("app"))
                  .append(" · ").append(dur).append('\n');
            }
        } catch (Exception ignored) { }
        return sb.length() == 0 ? "Aucune utilisation enregistrée pour l'instant." : sb.toString().trim();
    }

    static void clearLog(Context c) {
        c.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE).edit().remove(LOG_KEY).apply();
    }

    static String formatDur(long ms) {
        long s = Math.max(0, ms / 1000);
        return s < 60 ? s + " s" : (s / 60) + " min " + String.format(Locale.ROOT, "%02d", s % 60) + " s";
    }
}
