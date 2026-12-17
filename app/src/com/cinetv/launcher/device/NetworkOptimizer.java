package com.cinetv.launcher.device;

import android.content.ContentResolver;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.provider.Settings;
import android.util.Log;

import com.cinetv.launcher.remote.LocalAdb;
import com.cinetv.launcher.service.Prefs;

import org.json.JSONObject;

/**
 * Network detection and radio/DNS/torrent tuning:
 *  - Detects physical link type (Ethernet vs Wi-Fi 6 / 5 GHz vs 2.4 GHz), link speed, and signal strength;
 *  - Switches off background Wi-Fi/BLE scanning and Wi-Fi suspend/watchdog throttling that cause periodic
 *    latency spikes or socket stalls during 4K/P2P torrent streaming, and boosts Android's initial TCP RWND;
 *  - Holds a low-latency / high-performance Wi-Fi lock only during active streaming/torrent playback;
 *  - Configures encrypted DNS (DNS over TLS) and verifies every setting by reading live OS state back.
 */
public final class NetworkOptimizer {

    public static final String DNS_ADGUARD = "adguard";
    public static final String DNS_CLOUDFLARE = "cloudflare";
    public static final String DNS_OFF = "off";

    private static final String KEY_DNS = "dns_choice";
    private static final String KEY_DNS_EXPLICIT = "dns_user_explicit";
    private static final String KEY_DNS_CF_MIGRATED = "dns_cf_auto_v3";
    private static final String KEY_NET_SNAPSHOT = "net_original_v2";
    private static final String KEY_NET_SNAPSHOT_LEGACY = "net_original_v1";
    private static final String TAG = "CineTvNet";

    /** Keys snapshotted before CineTV tunes radio/TCP/DNS so restore() puts every one back cleanly. */
    private static final String[] SNAPSHOT_KEYS = {
            "wifi_scan_always_enabled",
            "ble_scan_always_enabled",
            "wifi_sleep_policy",
            "wifi_suspend_optimizations_enabled",
            "tcp_default_init_rwnd",
            "wifi_watchdog_on",
            "network_avoid_bad_wifi",
            "private_dns_mode",
            "private_dns_specifier"
    };

    private static WifiManager.WifiLock streamingWifiLock;

    public static final class LinkReport {
        public boolean ethernet;
        public boolean wifi;
        public int frequencyMhz;
        public int linkSpeedMbps;
        public int rssiDbm;
        public boolean privateDnsActive;
        public String privateDnsServer = "";

        public boolean is5GhzOrHigher() {
            return frequencyMhz >= 4900;
        }

        public String summary(boolean tr) {
            if (ethernet) {
                return tr ? "Kablolu Ethernet (Düşük Gecikme)" : "Wired Ethernet (Low Latency)";
            }
            if (wifi) {
                String band = frequencyMhz >= 5900 ? "Wi-Fi 6E (6 GHz)"
                        : (frequencyMhz >= 4900 ? "Wi-Fi 5 GHz" : (frequencyMhz > 0 ? "Wi-Fi 2.4 GHz" : "Wi-Fi"));
                String spd = linkSpeedMbps > 0 ? " · " + linkSpeedMbps + " Mbps" : "";
                return band + spd;
            }
            return tr ? "Aktif Ağ Bağlantısı" : "Active Network";
        }
    }

    /** Live read-back audit of actual Android OS radio, TCP, and DNS settings (never trusts cached prefs). */
    public static final class RadioAudit {
        public boolean wifiScanOff;
        public boolean bleScanOff;
        public boolean wifiSleepNever;
        public boolean wifiSuspendOff;
        public boolean tcpRwndTuned;
        public boolean wifiWatchdogOff;
        public boolean streamingWifiLockHeld;
        public boolean privateDnsActive;
        public String privateDnsHost = "";
        public boolean dnsMayBlockTrackers;
        public int verifiedCount;
        public int totalChecks = 6;

        public boolean isCoreActive() {
            return wifiScanOff && bleScanOff && wifiSleepNever && (wifiSuspendOff || tcpRwndTuned);
        }
    }

    private NetworkOptimizer() {}

    public static String choice(Context ctx) {
        SharedPreferences p = Prefs.get(ctx);
        if (!p.getBoolean(KEY_DNS_EXPLICIT, false)) {
            return p.getString(KEY_DNS, DNS_CLOUDFLARE);
        }
        return p.getString(KEY_DNS, DNS_CLOUDFLARE);
    }

    public static String next(String c) {
        if (DNS_OFF.equals(c)) return DNS_CLOUDFLARE;
        if (DNS_CLOUDFLARE.equals(c)) return DNS_ADGUARD;
        return DNS_OFF;
    }

    public static String host(String c) {
        if (DNS_ADGUARD.equals(c)) return "dns.adguard-dns.com";
        if (DNS_CLOUDFLARE.equals(c)) return "one.one.one.one";
        return null;
    }

    /**
     * Acquires a low-latency (API 29+) or high-performance Wi-Fi lock during active streaming / torrent playback
     * so the TV's Wi-Fi chip stays out of power-save PS-Poll sleep during high-peer P2P bursts.
     */
    public static synchronized void acquireStreamingWifiLock(Context ctx) {
        if (ctx == null) return;
        try {
            WifiManager wm = (WifiManager) ctx.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wm == null) return;
            if (streamingWifiLock == null) {
                int mode = Build.VERSION.SDK_INT >= 29
                        ? WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                        : WifiManager.WIFI_MODE_FULL_HIGH_PERF;
                streamingWifiLock = wm.createWifiLock(mode, "cinetv-torrent-stream-wifi");
                streamingWifiLock.setReferenceCounted(false);
            }
            if (!streamingWifiLock.isHeld()) {
                streamingWifiLock.acquire();
            }
        } catch (Throwable ignored) {
        }
    }

    /** Releases the active streaming/torrent Wi-Fi lock when the viewer returns to Home. */
    public static synchronized void releaseStreamingWifiLock() {
        try {
            if (streamingWifiLock != null && streamingWifiLock.isHeld()) {
                streamingWifiLock.release();
            }
        } catch (Throwable ignored) {
        }
    }

    public static synchronized boolean isStreamingWifiLockHeld() {
        try {
            return streamingWifiLock != null && streamingWifiLock.isHeld();
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * Ensures fast, unfiltered DNS resolution (Cloudflare 1.1.1.1) for Nuvio scrapers & torrent trackers.
     * Turkish ISP default DNS (opportunistic) applies DNS poisoning to streaming/tracker domains causing 10-15s timeouts,
     * while AdGuard DNS blocks video host/tracker domains and rate-limits parallel scrapers.
     * Validates Cloudflare DoT on a background thread and automatically reverts to opportunistic if port 853 is blocked.
     */
    public static void revertAutoInterferenceIfNeeded(Context ctx) {
        if (ctx == null) return;
        try {
            final Context app = ctx.getApplicationContext();
            SharedPreferences p = Prefs.get(app);
            if (p.getBoolean(KEY_DNS_EXPLICIT, false)) return;
            if (p.getBoolean(KEY_DNS_CF_MIGRATED, false)) return;
            p.edit().putBoolean(KEY_DNS_CF_MIGRATED, true).putString(KEY_DNS, DNS_CLOUDFLARE).apply();
            if (!DeviceTweaks.canWriteSecureSettings(app) && !LocalAdb.isAvailable()) return;
            snapshotIfNeeded(app);
            new Thread(() -> {
                try {
                    ContentResolver cr = app.getContentResolver();
                    String prevMode = Settings.Global.getString(cr, "private_dns_mode");
                    String prevHost = Settings.Global.getString(cr, "private_dns_specifier");
                    String cfHost = host(DNS_CLOUDFLARE);
                    writeGlobalSetting(app, "private_dns_specifier", cfHost);
                    writeGlobalSetting(app, "private_dns_mode", "hostname");
                    for (int i = 0; i < 14; i++) {
                        if (privateDnsActive(app, cfHost)) {
                            Log.i(TAG, "Cloudflare Private DNS active for fast scraper & tracker resolution");
                            return;
                        }
                        Thread.sleep(250);
                    }
                    // Port 853 blocked on this network: fall back cleanly to opportunistic
                    writeGlobalSetting(app, "private_dns_mode", "opportunistic");
                    if (prevHost != null && !"dns.adguard-dns.com".equalsIgnoreCase(prevHost)) {
                        writeGlobalSetting(app, "private_dns_specifier", prevHost);
                    }
                    p.edit().putString(KEY_DNS, DNS_OFF).apply();
                } catch (Throwable ignored) {}
            }, "cinetv-dns-cf").start();
        } catch (Throwable ignored) {
        }
    }

    /** Inspects the TV's physical network transport (Ethernet vs 5 GHz / 2.4 GHz Wi-Fi) and Private DNS status. */
    public static LinkReport inspect(Context ctx) {
        LinkReport r = new LinkReport();
        if (ctx == null) return r;
        try {
            ConnectivityManager cm = (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm != null && Build.VERSION.SDK_INT >= 23) {
                Network n = cm.getActiveNetwork();
                NetworkCapabilities caps = n == null ? null : cm.getNetworkCapabilities(n);
                if (caps != null) {
                    r.ethernet = caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET);
                    r.wifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI);
                }
                if (Build.VERSION.SDK_INT >= 28 && n != null) {
                    LinkProperties lp = cm.getLinkProperties(n);
                    if (lp != null) {
                        r.privateDnsActive = lp.isPrivateDnsActive();
                        if (lp.getPrivateDnsServerName() != null) {
                            r.privateDnsServer = lp.getPrivateDnsServerName();
                        }
                    }
                }
            }
            if (r.wifi) {
                WifiManager wm = (WifiManager) ctx.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
                WifiInfo info = wm != null ? wm.getConnectionInfo() : null;
                if (info != null) {
                    r.frequencyMhz = info.getFrequency();
                    r.linkSpeedMbps = Math.max(0, info.getLinkSpeed());
                    r.rssiDbm = info.getRssi();
                }
            }
        } catch (Throwable ignored) {
        }
        return r;
    }

    /**
     * Reads ACTUAL live Android OS network settings from Settings.Global and LinkProperties
     * so CineTV reports genuine active optimizations rather than cached flags.
     */
    public static RadioAudit verifyRadioState(Context ctx) {
        RadioAudit a = new RadioAudit();
        if (ctx == null) return a;
        try {
            ContentResolver cr = ctx.getContentResolver();
            a.wifiScanOff = Settings.Global.getInt(cr, "wifi_scan_always_enabled", 1) == 0;
            a.bleScanOff = Settings.Global.getInt(cr, "ble_scan_always_enabled", 1) == 0;
            a.wifiSleepNever = Settings.Global.getInt(cr, "wifi_sleep_policy", 0) == 2;
            a.wifiSuspendOff = Settings.Global.getInt(cr, "wifi_suspend_optimizations_enabled", 1) == 0;
            a.tcpRwndTuned = Settings.Global.getInt(cr, "tcp_default_init_rwnd", 0) >= 60;
            a.wifiWatchdogOff = Settings.Global.getInt(cr, "wifi_watchdog_on", 1) == 0;
        } catch (Throwable ignored) {
        }
        a.streamingWifiLockHeld = isStreamingWifiLockHeld();
        LinkReport link = inspect(ctx);
        a.privateDnsActive = link.privateDnsActive;
        a.privateDnsHost = link.privateDnsServer != null ? link.privateDnsServer : "";
        a.dnsMayBlockTrackers = a.privateDnsHost.toLowerCase(java.util.Locale.US).contains("adguard");

        int ok = 0;
        if (a.wifiScanOff) ok++;
        if (a.bleScanOff) ok++;
        if (a.wifiSleepNever) ok++;
        if (a.wifiSuspendOff) ok++;
        if (a.tcpRwndTuned) ok++;
        if (a.wifiWatchdogOff) ok++;
        a.verifiedCount = ok;
        a.totalChecks = 6;
        return a;
    }

    /**
     * Applies low-jitter radio, Wi-Fi suspend/watchdog protection, and TCP initial RWND=60 tuning
     * for 4K & P2P torrent streaming. Uses ContentResolver directly when WRITE_SECURE_SETTINGS is
     * granted, and falls back to LocalAdb when missing, then verifies live OS read-back.
     */
    public static void optimizeRadio(Context ctx) {
        if (ctx == null) return;
        final Context app = ctx.getApplicationContext();
        revertAutoInterferenceIfNeeded(app);
        snapshotIfNeeded(app);

        boolean wroteDirect = false;
        if (DeviceTweaks.canWriteSecureSettings(app)) {
            ContentResolver cr = app.getContentResolver();
            try {
                Settings.Global.putInt(cr, "wifi_scan_always_enabled", 0);
                Settings.Global.putInt(cr, "ble_scan_always_enabled", 0);
                Settings.Global.putInt(cr, "wifi_sleep_policy", 2); // never sleep
                Settings.Global.putInt(cr, "wifi_suspend_optimizations_enabled", 0);
                Settings.Global.putInt(cr, "tcp_default_init_rwnd", 60);
                Settings.Global.putInt(cr, "wifi_watchdog_on", 0);
                Settings.Global.putInt(cr, "network_avoid_bad_wifi", 0);
                wroteDirect = true;
            } catch (Throwable ignored) {
            }
        }

        // Verify live read-back; if direct write was unavailable or partial, apply via LocalAdb fallback
        RadioAudit audit = verifyRadioState(app);
        if (!wroteDirect || audit.verifiedCount < audit.totalChecks) {
            final String cmd = "settings put global wifi_scan_always_enabled 0 2>/dev/null; "
                    + "settings put global ble_scan_always_enabled 0 2>/dev/null; "
                    + "settings put global wifi_sleep_policy 2 2>/dev/null; "
                    + "settings put global wifi_suspend_optimizations_enabled 0 2>/dev/null; "
                    + "settings put global tcp_default_init_rwnd 60 2>/dev/null; "
                    + "settings put global wifi_watchdog_on 0 2>/dev/null; "
                    + "settings put global network_avoid_bad_wifi 0 2>/dev/null";
            if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
                new Thread(() -> LocalAdb.shell(app, cmd, 2500), "cinetv-net-radio").start();
            } else {
                LocalAdb.shell(app, cmd, 2500);
            }
        }
    }

    private static boolean writeGlobalSetting(Context app, String key, String val) {
        if (DeviceTweaks.canWriteSecureSettings(app)) {
            try {
                Settings.Global.putString(app.getContentResolver(), key, val);
                return true;
            } catch (Throwable ignored) {
            }
        }
        if (val == null) {
            return LocalAdb.shell(app, "settings delete global " + key + " 2>/dev/null", 2000);
        }
        String safe = val.replace("'", "'\\''");
        return LocalAdb.shell(app, "settings put global " + key + " '" + safe + "' 2>/dev/null", 2000);
    }

    /** Blocking (waits up to ~4 s for DNS-over-TLS validation). Returns true when the choice is active. */
    public static boolean apply(Context ctx, String choice) {
        if (ctx == null) return false;
        Context app = ctx.getApplicationContext();
        if (!DeviceTweaks.canWriteSecureSettings(app) && !LocalAdb.isAvailable()) return false;
        optimizeRadio(app);
        ContentResolver cr = app.getContentResolver();
        String prevMode = Settings.Global.getString(cr, "private_dns_mode");
        String prevHost = Settings.Global.getString(cr, "private_dns_specifier");
        String host = host(choice);
        boolean wrote;
        if (host == null) {
            wrote = writeGlobalSetting(app, "private_dns_mode", "opportunistic");
        } else {
            wrote = writeGlobalSetting(app, "private_dns_specifier", host)
                    && writeGlobalSetting(app, "private_dns_mode", "hostname");
        }
        if (!wrote) return false;
        Prefs.get(app).edit()
                .putString(KEY_DNS, choice)
                .putBoolean(KEY_DNS_EXPLICIT, true)
                .putBoolean(KEY_DNS_CF_MIGRATED, true)
                .apply();
        if (host == null) return true;
        for (int i = 0; i < 16; i++) {
            if (privateDnsActive(app, host)) {
                Log.i(TAG, "DNS over TLS active via " + host);
                return true;
            }
            try {
                Thread.sleep(250);
            } catch (InterruptedException e) {
                break;
            }
        }
        Log.w(TAG, host + " did not validate; restoring the previous DNS setting");
        writeGlobalSetting(app, "private_dns_mode", prevMode == null ? "opportunistic" : prevMode);
        if (prevHost != null) writeGlobalSetting(app, "private_dns_specifier", prevHost);
        return false;
    }

    private static void snapshotIfNeeded(Context ctx) {
        SharedPreferences p = Prefs.get(ctx);
        if (p.contains(KEY_NET_SNAPSHOT)) return;
        try {
            ContentResolver cr = ctx.getContentResolver();
            JSONObject o = new JSONObject();
            String legacy = p.getString(KEY_NET_SNAPSHOT_LEGACY, null);
            if (legacy != null) {
                try {
                    JSONObject prev = new JSONObject(legacy);
                    for (java.util.Iterator<String> it = prev.keys(); it.hasNext(); ) {
                        String k = it.next();
                        o.put(k, prev.getString(k));
                    }
                } catch (Throwable ignored) {
                }
            }
            for (String k : SNAPSHOT_KEYS) {
                if (o.has(k)) continue;
                String v = Settings.Global.getString(cr, k);
                o.put(k, v == null ? JSONObject.NULL : v);
            }
            p.edit().putString(KEY_NET_SNAPSHOT, o.toString()).apply();
        } catch (Throwable ignored) {
        }
    }

    public static void restore(Context ctx) {
        releaseStreamingWifiLock();
        if (ctx == null) return;
        Context app = ctx.getApplicationContext();
        SharedPreferences p = Prefs.get(app);
        String json = p.getString(KEY_NET_SNAPSHOT, p.getString(KEY_NET_SNAPSHOT_LEGACY, null));
        if (json == null) return;
        try {
            JSONObject o = new JSONObject(json);
            for (java.util.Iterator<String> it = o.keys(); it.hasNext(); ) {
                String k = it.next();
                String v = o.isNull(k) ? null : o.optString(k, null);
                writeGlobalSetting(app, k, v);
            }
            p.edit().remove(KEY_NET_SNAPSHOT).remove(KEY_NET_SNAPSHOT_LEGACY).apply();
        } catch (Throwable ignored) {
        }
    }

    public static boolean privateDnsActive(Context ctx, String host) {
        if (Build.VERSION.SDK_INT < 28) return false; // Private DNS arrived in Android 9
        try {
            ConnectivityManager cm = (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
            Network n = cm.getActiveNetwork();
            LinkProperties lp = n == null ? null : cm.getLinkProperties(n);
            return lp != null && lp.isPrivateDnsActive() && host.equalsIgnoreCase(lp.getPrivateDnsServerName());
        } catch (Throwable t) {
            return false;
        }
    }
}
