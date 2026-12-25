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
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import java.io.File;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Batterie des écouteurs Bluetooth connectés. Nécessite l'autorisation
 * « Appareils à proximité » (BLUETOOTH_CONNECT) ; sans elle, rien n'est affiché.
 *
 * À la connexion, la batterie est annoncée une seule fois (alerte de 4 s) ;
 * ensuite elle reste accessible en appuyant sur l'île.
 */
class HeadsetMonitor {
    static HeadsetMonitor instance;

    private static final String ACTION_BATTERY = "android.bluetooth.device.action.BATTERY_LEVEL_CHANGED";
    private static final String EXTRA_BATTERY = "android.bluetooth.device.extra.BATTERY_LEVEL";

    private final Context ctx;
    private final Map<String, IslandView.Headset> connected = new LinkedHashMap<>();
    /** Appareils tout juste connectés, dont la batterie n'a pas encore été annoncée. */
    private final Set<String> toAnnounce = new HashSet<>();
    private boolean started;

    private final BroadcastReceiver rx = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            BluetoothDevice d = i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice.class);
            if (d == null || !isAudio(d)) return;
            String a = i.getAction();
            if (BluetoothDevice.ACTION_ACL_DISCONNECTED.equals(a)) {
                connected.remove(d.getAddress());
                toAnnounce.remove(d.getAddress());
                push(false);
                return;
            }
            if (BluetoothDevice.ACTION_ACL_CONNECTED.equals(a)) toAnnounce.add(d.getAddress());
            int level = ACTION_BATTERY.equals(a) ? i.getIntExtra(EXTRA_BATTERY, -1) : batteryOf(d);
            update(d, level);
            // l'annonce attend que le niveau de batterie soit connu (souvent quelques secondes après la connexion)
            boolean announce = level >= 0 && toAnnounce.remove(d.getAddress());
            push(announce);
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
        // écouteurs déjà connectés au démarrage : pas d'annonce
        BluetoothManager bm = ctx.getSystemService(BluetoothManager.class);
        BluetoothAdapter ad = bm == null ? null : bm.getAdapter();
        if (ad == null) return;
        for (int profile : new int[]{BluetoothProfile.A2DP, BluetoothProfile.HEADSET}) {
            try {
                ad.getProfileProxy(ctx, new BluetoothProfile.ServiceListener() {
                    @Override public void onServiceConnected(int p, BluetoothProfile proxy) {
                        try {
                            for (BluetoothDevice d : proxy.getConnectedDevices()) if (isAudio(d)) update(d, batteryOf(d));
                            push(false);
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
        if (hs == null) { hs = new IslandView.Headset(); hs.address = d.getAddress(); hs.level = -1; }
        try { hs.name = d.getAlias() != null ? d.getAlias() : d.getName(); } catch (SecurityException ignored) { }
        if (level >= 0) hs.level = level;
        hs.earbuds = isEarbuds(d, hs.name);
        hs.image = loadImage(ctx, hs.address);
        connected.put(d.getAddress(), hs); // le plus récent en dernier
    }

    private void push(boolean announce) {
        IslandView v = Edition.island();
        if (v == null) return;
        IslandView.Headset last = null;
        for (IslandView.Headset hs : connected.values()) if (hs.level >= 0) last = hs;
        v.setHeadset(last, announce && last != null);
    }

    /** Après le choix d'une image dans les réglages. */
    void reloadImages() {
        for (IslandView.Headset hs : connected.values()) hs.image = loadImage(ctx, hs.address);
        push(false);
    }

    // ------------------------------------------------------------ images choisies par l'utilisateur

    static File imageFile(Context c, String address) {
        return new File(c.getFilesDir(), "headset_" + address.replace(":", "") + ".png");
    }

    static Bitmap loadImage(Context c, String address) {
        File f = imageFile(c, address);
        return f.exists() ? BitmapFactory.decodeFile(f.getPath()) : null;
    }

    /** Écouteurs et casques appairés, pour la liste des réglages. */
    static List<BluetoothDevice> bondedAudio(Context c) {
        List<BluetoothDevice> out = new ArrayList<>();
        if (!permitted(c)) return out;
        try {
            BluetoothManager bm = c.getSystemService(BluetoothManager.class);
            BluetoothAdapter ad = bm == null ? null : bm.getAdapter();
            if (ad == null) return out;
            for (BluetoothDevice d : ad.getBondedDevices()) if (isAudio(d)) out.add(d);
        } catch (SecurityException ignored) { }
        return out;
    }

    static String nameOf(BluetoothDevice d) {
        try { return d.getAlias() != null ? d.getAlias() : d.getName(); } catch (SecurityException e) { return d.getAddress(); }
    }

    // ------------------------------------------------------------ détection

    private static boolean isAudio(BluetoothDevice d) {
        try {
            BluetoothClass c = d.getBluetoothClass();
            return c != null && c.getMajorDeviceClass() == BluetoothClass.Device.Major.AUDIO_VIDEO;
        } catch (SecurityException e) { return false; }
    }

    /** Écouteurs intra (WF-1000XM5, Pixel Buds, AirPods, Galaxy Buds…) ou casque (WH-1000XM5…). */
    private static boolean isEarbuds(BluetoothDevice d, String name) {
        String n = name == null ? "" : name.toLowerCase();
        if (n.matches(".*\\b(wh-|headphone|casque|max\\b|qc ?\\d|quietcomfort (35|45)|bose 700).*")) return false;
        if (n.matches(".*(wf-|buds|airpods|pods|earbud|écouteur|ecouteur|tws|linkbuds|freebuds|elite|quietcomfort.*earbuds|nothing ear|ear ?\\().*")) return true;
        try {
            int dc = d.getBluetoothClass().getDeviceClass();
            return dc != BluetoothClass.Device.AUDIO_VIDEO_HEADPHONES;
        } catch (Exception e) { return true; }
    }

    /** Niveau de batterie (API non publique mais stable depuis Android 8 ; -1 si inconnu). */
    private static int batteryOf(BluetoothDevice d) {
        try { return (int) d.getClass().getMethod("getBatteryLevel").invoke(d); }
        catch (Throwable t) { return -1; }
    }
}
