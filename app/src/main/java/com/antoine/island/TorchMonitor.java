package com.antoine.island;

import android.content.Context;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

/**
 * Lampe torche : suit son état (allumée / éteinte, intensité) et permet de l'éteindre ou
 * de régler l'intensité depuis l'île. Aucune autorisation nécessaire.
 */
class TorchMonitor {
    static TorchMonitor instance;

    private final Context ctx;
    private final CameraManager cm;
    private final Handler h = new Handler(Looper.getMainLooper());
    private String camId;
    private int max = 1, level = 1;
    private boolean on;

    private final CameraManager.TorchCallback cb = new CameraManager.TorchCallback() {
        @Override public void onTorchModeChanged(String id, boolean enabled) {
            if (!id.equals(camId)) return;
            on = enabled;
            if (enabled && max > 1 && Build.VERSION.SDK_INT >= 33) {
                try { level = cm.getTorchStrengthLevel(id); } catch (Exception ignored) { }
            }
            push();
        }
        @Override public void onTorchStrengthLevelChanged(String id, int newLevel) {
            if (!id.equals(camId)) return;
            level = newLevel;
            push();
        }
    };

    TorchMonitor(Context ctx) {
        this.ctx = ctx;
        cm = ctx.getSystemService(CameraManager.class);
        instance = this;
    }

    void start() {
        if (cm == null) return;
        try {
            for (String id : cm.getCameraIdList()) {
                CameraCharacteristics c = cm.getCameraCharacteristics(id);
                Boolean flash = c.get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
                Integer facing = c.get(CameraCharacteristics.LENS_FACING);
                if (Boolean.TRUE.equals(flash) && facing != null && facing == CameraCharacteristics.LENS_FACING_BACK) {
                    camId = id;
                    if (Build.VERSION.SDK_INT >= 33) {
                        Integer m = c.get(CameraCharacteristics.FLASH_INFO_STRENGTH_MAXIMUM_LEVEL);
                        max = m == null ? 1 : m;
                    }
                    break;
                }
            }
            if (camId != null) cm.registerTorchCallback(cb, h);
        } catch (Exception ignored) { }
    }

    void stop() {
        try { if (cm != null) cm.unregisterTorchCallback(cb); } catch (Exception ignored) { }
        if (instance == this) instance = null;
    }

    boolean available() { return camId != null; }

    void off() { try { cm.setTorchMode(camId, false); } catch (Exception ignored) { } }

    void toggle() {
        if (camId == null) return;
        try { cm.setTorchMode(camId, !on); } catch (Exception ignored) { }
    }

    /** Intensité de 1 à max (si le téléphone le permet). */
    void setLevel(int l) {
        if (camId == null) return;
        try {
            if (max > 1 && Build.VERSION.SDK_INT >= 33) cm.turnOnTorchWithStrengthLevel(camId, Math.max(1, Math.min(max, l)));
            else cm.setTorchMode(camId, true);
        } catch (Exception ignored) { }
    }

    private void push() {
        IslandView v = Edition.island();
        if (v == null) return;
        if (!on) { v.setTorch(null); return; }
        IslandView.Torch t = new IslandView.Torch();
        t.level = level;
        t.max = max;
        v.setTorch(t);
    }
}
