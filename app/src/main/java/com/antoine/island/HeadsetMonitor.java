package com.antoine.island;

import android.Manifest;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothClass;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Batterie des écouteurs Bluetooth connectés. Nécessite l'autorisation
 * « Appareils à proximité » (BLUETOOTH_CONNECT) ; sans elle, rien n'est affiché.
 */
class HeadsetMonitor {
    static HeadsetMonitor instance;

    private static final String ACTION_BATTERY = "android.bluetooth.device.action.BATTERY_LEVEL_CHANGED";
    private static final String EXTRA_BATTERY = "android.bluetooth.device.extra.BATTERY_LEVEL";

    private final Context ctx;
    private final Map<String, IslandView.Headset> connected = new LinkedHashMap<>();
    private boolean started;

    private final BroadcastReceiver rx = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            BluetoothDevice d = i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice.class);
            if (d == null || !isAudio(d)) return;
            String a = i.getAction();
            if (BluetoothDevice.ACTION_ACL_DISCONNECTED.equals(a)) connected.remove(d.getAddress());
            else {
                int level = ACTION_BATTERY.equals(a) ? i.getIntExtra(EXTRA_BATTERY, -1) : batteryOf(d);
                update(d, level);
            }
            push();
        }
    };

    HeadsetMonitor(Context ctx) { this.ctx = ctx; instance = this; }

    static boolean permitted(Context c) {
        return c.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED;
    }

    void start() {
        if (started || !permitted(ctx)) return;
        started = true;
        IntentFilter f = new IntentFilter();
        f.addAction(BluetoothDevice.ACTION_ACL_CONNECTED);
        f.addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED);
        f.addAction(ACTION_BATTERY);
        ctx.registerReceiver(rx, f, Context.RECEIVER_EXPORTED);
        // écouteurs déjà connectés au démarrage
        BluetoothManager bm = ctx.getSystemService(BluetoothManager.class);
        BluetoothAdapter ad = bm == null ? null : bm.getAdapter();
        if (ad == null) return;
        for (int profile : new int[]{BluetoothProfile.A2DP, BluetoothProfile.HEADSET}) {
            try {
                ad.getProfileProxy(ctx, new BluetoothProfile.ServiceListener() {
                    @Override public void onServiceConnected(int p, BluetoothProfile proxy) {
                        try {
                            List<BluetoothDevice> list = proxy.getConnectedDevices();
                            for (BluetoothDevice d : list) if (isAudio(d)) update(d, batteryOf(d));
                            push();
                        } catch (SecurityException ignored) { }
                        ad.closeProfileProxy(p, proxy);
                    }
                    @Override public void onServiceDisconnected(int p) { }
                }, profile);
            } catch (Exception ignored) { }
        }
    }

    void stop() {
        if (started) { try { ctx.unregisterReceiver(rx); } catch (Exception ignored) { } }
        started = false;
        if (instance == this) instance = null;
    }

    private void update(BluetoothDevice d, int level) {
        IslandView.Headset hs = connected.remove(d.getAddress());
        if (hs == null) { hs = new IslandView.Headset(); hs.address = d.getAddress(); }
        try { hs.name = d.getAlias() != null ? d.getAlias() : d.getName(); } catch (SecurityException ignored) { }
        if (level >= 0) hs.level = level; else if (hs.level == 0) hs.level = -1;
        connected.put(d.getAddress(), hs); // le plus récent en dernier
    }

    private void push() {
        IslandView v = Edition.island();
        if (v == null) return;
        IslandView.Headset last = null;
        for (IslandView.Headset hs : connected.values()) if (hs.level >= 0) last = hs;
        v.setHeadset(last);
    }

    void pushNow() { push(); }

    private static boolean isAudio(BluetoothDevice d) {
        try {
            BluetoothClass c = d.getBluetoothClass();
            return c != null && c.getMajorDeviceClass() == BluetoothClass.Device.Major.AUDIO_VIDEO;
        } catch (SecurityException e) { return false; }
    }

    /** Niveau de batterie (API non publique mais stable depuis Android 8 ; -1 si inconnu). */
    private static int batteryOf(BluetoothDevice d) {
        try { return (int) d.getClass().getMethod("getBatteryLevel").invoke(d); }
        catch (Throwable t) { return -1; }
    }
}
