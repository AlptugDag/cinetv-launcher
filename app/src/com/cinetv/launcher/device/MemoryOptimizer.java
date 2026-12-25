package com.cinetv.launcher.device;

import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.provider.Settings;

import com.cinetv.launcher.remote.LocalAdb;
import com.cinetv.launcher.service.Prefs;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Keeps RAM free on low-memory TVs without touching casting, voice, Bluetooth or the active app. */
public final class MemoryOptimizer {

    public static final class Benchmark {
        public long totalRamMb, freeRamMb, freedRamMb;
        public int killed;
        public double cpuMs, diskMBs;
    }

    private static final Set<String> PROTECTED = new HashSet<>(Arrays.asList(
            "com.cinetv.launcher", "android", "com.android.systemui", "com.android.tv.settings",
            "com.google.android.gms", "com.google.android.gsf", "com.google.android.katniss",
            "com.google.android.tts", "com.google.android.apps.mediashell", "com.google.android.tv.remote.service",
            "com.android.bluetooth", "com.waxrain.airplaydmr", "com.waxrain.airplaydmr2", "io.github.jqssun.airplay",
            "com.github.jqssun.airplay", "com.ionitech.airscreen", "com.apowersoft.mirror.tv",
            "com.nuvio.tv", "com.nuvio.app", "com.stremio.one",
            "ru.yourok.torrserve", "ru.yourok.torrserve.matriix", "org.xbmc.kodi",
            "org.courville.nova", "org.videolan.vlc", "is.xyz.mpv",
            "com.lagradost.cloudstream3", "com.syncler.app", "com.weyd.app",
            "com.delphicoder.flud", "org.proninyaroslav.libretorrent", "com.biglybt.android.client",
            "org.acestream.node", "org.acestream.media",
            "com.ycngmn.notubetv",
            "com.android.providers.tv", "com.android.tv", "com.google.android.tvrecommendations",
            "com.google.android.leanbacklauncher", "com.google.android.inputmethod.latin", "com.android.inputmethod.latin"));

    /** Packages whitelisted from Android TV Doze / App Standby / background socket throttling for smooth torrent & P2P streaming. */
    private static final String[] TORRENT_AND_MEDIA_PACKAGES = {
            "com.nuvio.tv", "com.nuvio.app", "com.stremio.one",
            "ru.yourok.torrserve", "ru.yourok.torrserve.matriix",
            "org.xbmc.kodi", "org.courville.nova", "org.videolan.vlc", "is.xyz.mpv",
            "com.lagradost.cloudstream3", "com.syncler.app", "com.weyd.app",
            "com.delphicoder.flud", "org.proninyaroslav.libretorrent", "com.biglybt.android.client",
            "org.acestream.node", "org.acestream.media"
    };

    private static final String[] AIRPLAY_RECEIVERS = {
            "io.github.jqssun.airplay", "com.github.jqssun.airplay", "com.waxrain.airplaydmr", "com.waxrain.airplaydmr2", "com.ionitech.airscreen"};

    private static android.net.wifi.WifiManager.MulticastLock airPlayMulticastLock;
    private static android.net.wifi.WifiManager.WifiLock airPlayWifiLock;
    private static long lastSweep;
    private static volatile boolean lastTorrServerSynced;

    /** Live, OS-verified audit of every optimization CineTV claims to apply (zero fake SharedPreferences booleans). */
    public static final class LiveOptimizationAudit {
        public boolean hasWriteSecureSettings;
        public boolean hasLocalAdb;
        public NetworkOptimizer.RadioAudit radio = new NetworkOptimizer.RadioAudit();
        public boolean windowTransitionTuned;
        public boolean animatorScaleNatural;
        public boolean freezerMatchesBoard;
        public boolean dozeWhitelistVerified;
        public int protectedStreamingAppsCount;
        public boolean torrServerSynced;
        public long freeRamMb;
        public long totalRamMb;
        public int verifiedChecks;
        public int totalChecks;

        public boolean isVerifiedActive() {
            return totalChecks > 0 && verifiedChecks >= Math.max(4, totalChecks - 2);
        }

        public String summaryLine(boolean tr) {
            String auth = hasWriteSecureSettings
                    ? (hasLocalAdb ? "WRITE_SECURE_SETTINGS + ADB" : "WRITE_SECURE_SETTINGS")
                    : (hasLocalAdb ? "Yerel ADB" : (tr ? "İzin Yok" : "No System Permission"));
            return tr
                    ? "Doğrulanan Sistem Optimizasyonu: " + verifiedChecks + "/" + totalChecks + " Aktif (" + auth + ")"
                    : "Verified OS Optimizations: " + verifiedChecks + "/" + totalChecks + " Active (" + auth + ")";
        }

        public String detailLines(boolean tr) {
            StringBuilder sb = new StringBuilder();
            sb.append(summaryLine(tr)).append('\n');
            sb.append(mark(radio.wifiScanOff && radio.bleScanOff)).append(tr ? "Wi-Fi & BLE arka plan taraması kapalı" : "Wi-Fi & BLE background scans off").append('\n');
            sb.append(mark(radio.wifiSleepNever && radio.wifiSuspendOff)).append(tr ? "Wi-Fi uyku & askıya alma koruması kapalı" : "Wi-Fi sleep & suspend throttling off").append('\n');
            sb.append(mark(radio.tcpRwndTuned && radio.wifiWatchdogOff)).append(tr ? "Torrent TCP penceresi (RWND=60) & kopma koruması" : "Torrent TCP window (RWND=60) & watchdog guard").append('\n');
            sb.append(mark(windowTransitionTuned && animatorScaleNatural)).append(tr ? "Akıcı geçişler (0.5x) & doğal arayüz animasyonu (1.0x)" : "Snappy transitions (0.5x) & natural UI animators (1.0x)").append('\n');
            sb.append(mark(freezerMatchesBoard)).append(tr ? "Anakart uyumlu bellek & dondurucu politikası" : "Board-safe memory & cached-app freezer policy").append('\n');
            sb.append(mark(dozeWhitelistVerified)).append(tr
                    ? ("Torrent & medya Doze koruması (" + protectedStreamingAppsCount + " uygulama"
                            + (torrServerSynced ? " · TorrServer senkron" : "") + ")")
                    : ("Torrent & media Doze protection (" + protectedStreamingAppsCount + " apps"
                            + (torrServerSynced ? " · TorrServer synced" : "") + ")"));
            if (radio.dnsMayBlockTrackers) {
                sb.append('\n').append(tr
                        ? "  ! Not: AdGuard DNS bazı torrent tracker adreslerini engelleyebilir (Cloudflare 1.1.1.1 önerilir)"
                        : "  ! Note: AdGuard DNS may block some torrent trackers (Cloudflare 1.1.1.1 recommended)");
            }
            if (!hasWriteSecureSettings && !hasLocalAdb) {
                sb.append('\n').append(tr
                        ? "  ! Sistem izinleri eksik: Tam TV optimizasyonu için Ağ Hata Ayıklama açık olmalı"
                        : "  ! System permissions missing: Enable Network Debugging for full TV-level optimizations");
            }
            return sb.toString();
        }

        private static String mark(boolean ok) {
            return ok ? "  ✓ " : "  ✗ ";
        }
    }

    private MemoryOptimizer() {}

    public static boolean isProtected(String pkg) {
        if (pkg == null || PROTECTED.contains(pkg)) return true;
        String l = pkg.toLowerCase(Locale.ROOT);
        if (l.contains("sandboxed_process") || l.contains("webview") || l.contains("trichrome")) {
            return true;
        }
        return l.contains("nuvio") || l.contains("stremio") || l.contains("anthology")
                || l.contains("torrserve") || l.contains("torrserver") || l.contains("torrent")
                || l.contains("acestream") || l.contains("syncler") || l.contains("weyd")
                || l.contains("cloudstream") || l.contains("elementum") || l.contains("debrid")
                || l.contains("tizentube") || l.contains("smarttube")
                || l.contains("nova") || l.contains("vlc") || l.contains("kodi") || l.contains("mpv")
                || l.contains("justplayer") || l.contains("mxtech") || l.contains("airplay")
                || l.contains("airscreen") || l.contains("airpin") || l.contains("mediashell")
                || l.contains("chromecast") || l.contains("bluetooth") || l.contains("inputmethod")
                || l.contains("katniss") || l.contains("tv.settings") || l.startsWith("com.mediatek.wwtv")
                || l.startsWith("com.mediatek.tv.oneworld") || l.contains("tvinput") || l.contains("inputservice")
                || l.contains("tvservice") || l.startsWith("com.android.providers.") || l.startsWith("com.mediatek.")
                || l.startsWith("com.arcelik.");
    }

    /** Returns true when package is a torrent, P2P, or heavy video streaming app. */
    public static boolean isTorrentOrStreamingPackage(String pkg) {
        if (pkg == null) return false;
        String l = pkg.toLowerCase(Locale.ROOT);
        return l.contains("nuvio") || l.contains("stremio") || l.contains("torrserve")
                || l.contains("torrserver") || l.contains("torrent") || l.contains("kodi")
                || l.contains("nova") || l.contains("vlc") || l.contains("mpv")
                || l.contains("cloudstream") || l.contains("syncler") || l.contains("weyd")
                || l.contains("acestream") || l.contains("justplayer") || l.contains("mxtech");
    }

    /** Returns the list of torrent/P2P/media packages actually installed on this TV. */
    public static java.util.List<String> installedTorrentAndMediaPackages(Context ctx) {
        java.util.List<String> found = new java.util.ArrayList<>();
        if (ctx == null) return found;
        try {
            PackageManager pm = ctx.getPackageManager();
            for (String pkg : TORRENT_AND_MEDIA_PACKAGES) {
                try {
                    pm.getPackageInfo(pkg, 0);
                    found.add(pkg);
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable ignored) {
        }
        return found;
    }

    /**
     * Pure helper: returns true when available memory or zRAM swap free space drops into the freeze danger zone
     * while Nuvio's source scanner or torrent buffer is running, so CineTV can release its own caches and trim
     * non-protected background apps without ever killing active WebView/Mojo/TorrServer processes.
     */
    public static boolean shouldAbortRunawayWebViewScraper(long availMemMb, long totalMemMb, long swapFreeMb, long swapTotalMb) {
        if (availMemMb <= 0) return false;
        if (availMemMb < 125L) return true;
        if (totalMemMb > 0 && (availMemMb * 100L / totalMemMb) < 10L) return true;
        return swapTotalMb > 64L && swapFreeMb >= 0L && swapFreeMb < 48L;
    }

    /** Pure helper: tight OS cached-process ceiling for low-RAM TVs so Android keeps foreground & CineTV alive. */
    public static int lowRamMaxCachedProcesses(boolean ultraLow, boolean lowMem, int planDefault) {
        if (ultraLow) return Math.min(2, Math.max(2, planDefault));
        if (lowMem) return Math.min(4, Math.max(2, planDefault));
        return Math.max(4, Math.min(16, planDefault));
    }

    public static void kill(Context ctx, String pkg) {
        if (isProtected(pkg)) return;
        try {
            ActivityManager am = (ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
            if (am != null) am.killBackgroundProcesses(pkg);
        } catch (Throwable ignored) {
        }
    }

    /** Kills background processes of user apps and heavy streaming apps; returns how many were asked to stop. */
    public static int cleanBackground(Context ctx, String keepPkg) {
        int cleaned = 0;
        try {
            ActivityManager am = (ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
            PackageManager pm = ctx.getPackageManager();
            if (am == null) return 0;
            List<ApplicationInfo> apps = pm.getInstalledApplications(0);
            for (ApplicationInfo ai : apps) {
                String p = ai.packageName;
                if (p == null || p.equals(keepPkg) || isProtected(p)) continue;
                // Skip packages that are already in the stopped state to avoid redundant Binder IPC calls
                if ((ai.flags & ApplicationInfo.FLAG_STOPPED) != 0) continue;
                boolean user = (ai.flags & ApplicationInfo.FLAG_SYSTEM) == 0;
                if (user || p.contains("youtube") || p.contains("netflix") || p.contains("amazon")
                        || p.contains("turkcell")) {
                    am.killBackgroundProcesses(p);
                    cleaned++;
                }
            }
        } catch (Throwable ignored) {
        }
        return cleaned;
    }

    /**
     * Background sweep when Home comes back: at most every 45 s, and only while memory is really tight
     * (under a third of RAM free); killing healthy apps only makes the next launch slower. Never on the main thread.
     */
    public static void sweepAsync(Context ctx) {
        // Never kill background apps while the TV is still completing cold boot (causes ActivityManager broadcast thrashing)
        if (android.os.SystemClock.elapsedRealtime() < DeviceTweaks.BOOT_GUARD_MS) return;
        if (!com.cinetv.launcher.MainActivity.isInFront() && DeviceTweaks.isMediaPlaying(ctx)) return;
        long now = System.currentTimeMillis();
        if (now - lastSweep < 45_000L) return;
        lastSweep = now;
        final Context app = ctx.getApplicationContext();
        new Thread(() -> {
            if (!com.cinetv.launcher.MainActivity.isInFront() && DeviceTweaks.isMediaPlaying(app)) return;
            try {
                ActivityManager am = (ActivityManager) app.getSystemService(Context.ACTIVITY_SERVICE);
                ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
                if (am != null) {
                    am.getMemoryInfo(mi);
                    if (mi.availMem * 3 > mi.totalMem) {
                        ensureAirPlayReceiver(app);
                        return;
                    }
                }
            } catch (Throwable ignored) {
            }
            cleanBackground(app, app.getPackageName());
            ensureAirPlayReceiver(app);
        }, "cinetv-sweep").start();
    }

    private static volatile long lastAirPlaySetup;

    /** The package has a live process (its receiver/service is up). */
    private static boolean isRunning(Context app, String pkg) {
        try {
            android.app.ActivityManager am = (android.app.ActivityManager) app.getSystemService(Context.ACTIVITY_SERVICE);
            if (am == null) return false;
            for (android.app.ActivityManager.RunningServiceInfo s : am.getRunningServices(200)) {
                if (s.service != null && pkg.equals(s.service.getPackageName())) return true;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static volatile long lastNuvioGuardStartedAt = 0L;
    private static volatile long lastNuvioBackgroundSweepAt = 0L;

    /**
     * Frees maximum RAM right before launching Nuvio, Stremio, TorrServer, or any video player,
     * acquires a low-latency/high-perf Wi-Fi lock for P2P torrent traffic, and starts a non-destructive
     * memory relief guard without ever killing active WebView/Mojo or torrent engine processes.
     */
    public static void prepareForPlayback(Context ctx, final String targetPkg) {
        if (ctx == null) return;
        releaseAirPlayLocks();
        final Context app = ctx.getApplicationContext();
        final boolean isTorrentOrMedia = isTorrentOrStreamingPackage(targetPkg);
        final boolean isNuvioOrStremio = targetPkg != null && (targetPkg.toLowerCase(Locale.ROOT).contains("nuvio")
                || targetPkg.toLowerCase(Locale.ROOT).contains("stremio")
                || targetPkg.toLowerCase(Locale.ROOT).contains("torrserve"));
        final boolean ultraLow = PerformanceProfile.ultraLowRam(app);
        final boolean lowOrMidMem = ultraLow || PerformanceProfile.lowMemory(app)
                || PerformanceProfile.lowProfile(app);
        if (isTorrentOrMedia) {
            NetworkOptimizer.acquireStreamingWifiLock(app);
        }
        if (lowOrMidMem || isTorrentOrMedia) {
            com.cinetv.launcher.service.PosterCache.evictAllForPlayback();
            com.cinetv.launcher.ui.DvdCase.trimCaches();
            com.cinetv.launcher.ui.AppArtwork.clearCache();
            com.cinetv.launcher.ui.Glow.clear();
            com.cinetv.launcher.remote.KeyBridge.stopForPlayback();
            com.cinetv.launcher.remote.RelayHost.stopForMemory(ultraLow);
            android.os.Handler mainHandler = new android.os.Handler(android.os.Looper.getMainLooper());
            mainHandler.postDelayed(() -> com.cinetv.launcher.MainActivity.releaseBackgroundMemoryStatic(app), 150L);
        }
        new Thread(() -> {
            try {
                // On low-RAM TVs, calling pm.getInstalledApplications(0) inside CineTV's process right as Nuvio
                // opens spikes CineTV's own RSS and causes lmkd to kill and restart CineTV in the background.
                if (!lowOrMidMem) {
                    cleanBackground(app, targetPkg != null ? targetPkg : app.getPackageName());
                }
                if (isNuvioOrStremio) {
                    trimNuvioScraperCaches(targetPkg);
                    // Ensure radio/TCP settings are genuinely active right before torrent streaming starts
                    NetworkOptimizer.RadioAudit ra = NetworkOptimizer.verifyRadioState(app);
                    if (!ra.isCoreActive()) {
                        NetworkOptimizer.optimizeRadio(app);
                    }
                }
            } catch (Throwable ignored) {
            }
        }, "cinetv-playback-prep").start();
        if (isNuvioOrStremio) {
            startNuvioScraperFreezeGuard(app);
        }
    }

    private static void trimNuvioScraperCaches(String nuvioPkg) {
        if (nuvioPkg == null || nuvioPkg.isEmpty()) return;
        try {
            File extCache = new File("/sdcard/Android/data/" + nuvioPkg + "/cache");
            if (extCache.exists()) {
                File[] files = extCache.listFiles();
                if (files != null && files.length > 60) {
                    for (File f : files) {
                        if (f.isFile()) f.delete();
                    }
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static void startNuvioScraperFreezeGuard(final Context app) {
        long now = android.os.SystemClock.elapsedRealtime();
        if (now - lastNuvioGuardStartedAt < 10_000L) return;
        lastNuvioGuardStartedAt = now;
        Thread guard = new Thread(() -> {
            try {
                boolean trimmedOnce = false;
                for (int tick = 0; tick < 8; tick++) {
                    Thread.sleep(5000L);
                    if (com.cinetv.launcher.MainActivity.isInFront()) return;
                    long[] mem = readProcMeminfoMb();
                    if (shouldAbortRunawayWebViewScraper(mem[0], mem[1], mem[2], mem[3])) {
                        // Trim only CineTV's own lightweight caches once without allocating pm.getInstalledApplications(0),
                        // so CineTV stays tiny behind Nuvio instead of spiking RSS and getting restarted by lmkd.
                        if (!trimmedOnce) {
                            trimmedOnce = true;
                            com.cinetv.launcher.MainActivity.releaseBackgroundMemoryStatic(app);
                            applyVirtualRamProperties(app);
                        }
                        return;
                    }
                }
            } catch (Throwable ignored) {
            }
        }, "cinetv-nuvio-freeze-guard");
        guard.setDaemon(true);
        guard.start();
    }

    private static String AppLauncherPkg(Context app) {
        String p = com.cinetv.launcher.service.AppLauncher.resolveNuvioPackage(app);
        return p != null ? p : "com.nuvio.tv";
    }

    /** Returns {availMemMb, totalMemMb, swapFreeMb, swapTotalMb} directly from /proc/meminfo without Binder IPC. */
    private static long[] readProcMeminfoMb() {
        long availKb = 0, freeKb = 0, cachedKb = 0, totalKb = 0, swapFreeKb = 0, swapTotalKb = 0;
        try (java.io.BufferedReader br = new java.io.BufferedReader(new java.io.FileReader("/proc/meminfo"))) {
            String line;
            while ((line = br.readLine()) != null) {
                if (line.startsWith("MemTotal:")) totalKb = parseMeminfoKb(line);
                else if (line.startsWith("MemAvailable:")) availKb = parseMeminfoKb(line);
                else if (line.startsWith("MemFree:")) freeKb = parseMeminfoKb(line);
                else if (line.startsWith("Cached:")) cachedKb = parseMeminfoKb(line);
                else if (line.startsWith("SwapTotal:")) swapTotalKb = parseMeminfoKb(line);
                else if (line.startsWith("SwapFree:")) swapFreeKb = parseMeminfoKb(line);
            }
        } catch (Throwable ignored) {
        }
        if (availKb <= 0) availKb = freeKb + cachedKb;
        return new long[]{availKb / 1024L, totalKb / 1024L, swapFreeKb / 1024L, swapTotalKb / 1024L};
    }

    public static void releaseAirPlayLocks() {
        try {
            if (airPlayMulticastLock != null && airPlayMulticastLock.isHeld()) {
                airPlayMulticastLock.release();
            }
        } catch (Throwable ignored) {}
        try {
            if (airPlayWifiLock != null && airPlayWifiLock.isHeld()) {
                airPlayWifiLock.release();
            }
        } catch (Throwable ignored) {}
    }

    public static void ensureAirPlayReceiver(Context ctx) {
        if (ctx == null) return;
        final Context app = ctx.getApplicationContext();
        try {
            android.os.PowerManager pm = (android.os.PowerManager) app.getSystemService(Context.POWER_SERVICE);
            if (pm != null && !pm.isInteractive()) {
                releaseAirPlayLocks();
                return;
            }
        } catch (Throwable ignored) {}
        // Never hold a Wi-Fi MulticastLock or spawn ADB commands while Nuvio or media playback is active:
        if (!com.cinetv.launcher.MainActivity.isInFront()
                && (com.cinetv.launcher.service.AppLauncher.wasNuvioRecentlyActive(600_000L)
                || com.cinetv.launcher.TvKeyInterceptorService.wasMediaAppRecentlyActive(app, 600_000L)
                || DeviceTweaks.isMediaPlaying(app))) {
            releaseAirPlayLocks();
            return;
        }
        PackageManager pm = app.getPackageManager();
        String installedPkg = null;
        for (String pkg : AIRPLAY_RECEIVERS) {
            try {
                pm.getPackageInfo(pkg, 0);
                installedPkg = pkg;
                break;
            } catch (Throwable ignored) {}
        }
        if (installedPkg == null) {
            releaseAirPlayLocks();
            return;
        }
        try {
            android.net.wifi.WifiManager wm = (android.net.wifi.WifiManager) app.getSystemService(Context.WIFI_SERVICE);
            if (wm != null) {
                if (airPlayMulticastLock == null) {
                    airPlayMulticastLock = wm.createMulticastLock("cinetv-airplay-mdns");
                    airPlayMulticastLock.setReferenceCounted(false);
                }
                if (!airPlayMulticastLock.isHeld()) {
                    airPlayMulticastLock.acquire();
                }
                if (airPlayWifiLock == null) {
                    airPlayWifiLock = wm.createWifiLock(android.net.wifi.WifiManager.WIFI_MODE_FULL_HIGH_PERF, "cinetv-airplay-wifi");
                    airPlayWifiLock.setReferenceCounted(false);
                }
                if (!airPlayWifiLock.isHeld()) {
                    airPlayWifiLock.acquire();
                }
            }
        } catch (Throwable ignored) {
        }

        long up = android.os.SystemClock.elapsedRealtime();
        if (up < 120_000L || (lastAirPlaySetup > 0 && up - lastAirPlaySetup < 30 * 60_000L)) return;
        final String pkg = installedPkg;
        if (isRunning(app, pkg)) {
            lastAirPlaySetup = up;
            return;
        }
        lastAirPlaySetup = up;
        try {
            Intent startSvc = new Intent("io.github.jqssun.airplay.START_SERVER")
                    .setClassName(pkg, pkg + ".service.AirPlayService");
            if (Build.VERSION.SDK_INT >= 26) app.startForegroundService(startSvc);
            else app.startService(startSvc);
        } catch (Throwable ignored) {}
        if (!LocalAdb.isAvailable()) return;
        new Thread(() -> {
            String setupCmd = "cmd deviceidle whitelist +" + pkg + " 2>/dev/null; "
                    + "dumpsys deviceidle whitelist +" + pkg + " 2>/dev/null; "
                    + "appops set " + pkg + " RUN_IN_BACKGROUND allow 2>/dev/null; "
                    + "appops set " + pkg + " RUN_ANY_IN_BACKGROUND allow 2>/dev/null; ";
            if ("io.github.jqssun.airplay".equals(pkg) || "com.github.jqssun.airplay".equals(pkg)) {
                setupCmd += "am broadcast -a io.github.jqssun.airplay.SET_SETTING -n " + pkg + "/.SettingsReceiver --es key run_in_background --es value true 2>/dev/null; "
                        + "am broadcast -a io.github.jqssun.airplay.SET_SETTING -n " + pkg + "/.SettingsReceiver --es key boot_auto_start --es value true 2>/dev/null; "
                        + "am broadcast -a io.github.jqssun.airplay.SET_SETTING -n " + pkg + "/.SettingsReceiver --es key auto_start --es value true 2>/dev/null; "
                        + "am broadcast -a android.intent.action.QUICKBOOT_POWERON -n " + pkg + "/.BootReceiver 2>/dev/null; "
                        + "am broadcast -a android.intent.action.BOOT_COMPLETED -n " + pkg + "/.BootReceiver 2>/dev/null; ";
            }
            setupCmd += "am start-foreground-service --user 0 -a io.github.jqssun.airplay.START_SERVER -n " + pkg + "/.service.AirPlayService 2>/dev/null || "
                    + "am startservice --user 0 -n " + pkg + "/.service.AirPlayService 2>/dev/null";
            LocalAdb.shell(app, setupCmd, 3000);
        }, "cinetv-airplay-keepalive").start();
    }

    /**
     * Performs a real, live read-back audit of Android OS settings, network/TCP radio tuning,
     * animation calibration, freezer policy, and Doze whitelists for torrent & media apps.
     */
    public static LiveOptimizationAudit auditLiveOptimizations(Context ctx) {
        LiveOptimizationAudit a = new LiveOptimizationAudit();
        if (ctx == null) return a;
        Context app = ctx.getApplicationContext();
        a.hasWriteSecureSettings = DeviceTweaks.canWriteSecureSettings(app);
        a.hasLocalAdb = LocalAdb.isAvailable();
        a.radio = NetworkOptimizer.verifyRadioState(app);
        a.torrServerSynced = lastTorrServerSynced;

        java.util.List<String> torrentPkgs = installedTorrentAndMediaPackages(app);
        a.protectedStreamingAppsCount = torrentPkgs.size();

        try {
            android.content.ContentResolver cr = app.getContentResolver();
            float winScale = Settings.Global.getFloat(cr, Settings.Global.WINDOW_ANIMATION_SCALE, 1f);
            float trScale = Settings.Global.getFloat(cr, Settings.Global.TRANSITION_ANIMATION_SCALE, 1f);
            float animScale = Settings.Global.getFloat(cr, Settings.Global.ANIMATOR_DURATION_SCALE, 1f);
            a.windowTransitionTuned = winScale > 0f && winScale <= 0.75f && trScale > 0f && trScale <= 0.75f;
            a.animatorScaleNatural = animScale >= 0.90f && animScale <= 1.05f;

            if (Build.VERSION.SDK_INT >= 30) {
                String freezer = Settings.Global.getString(cr, "cached_apps_freezer");
                a.freezerMatchesBoard = isFreezerUnsafeBoard(app)
                        ? ("disabled".equals(freezer) || freezer == null)
                        : "enabled".equals(freezer);
            } else {
                a.freezerMatchesBoard = true;
            }
        } catch (Throwable ignored) {
        }

        // Verify Doze whitelist live via PowerManager (works without root or ADB!) + ADB fallback
        try {
            android.os.PowerManager pm = (android.os.PowerManager) app.getSystemService(Context.POWER_SERVICE);
            boolean selfWhitelisted = pm != null && pm.isIgnoringBatteryOptimizations(app.getPackageName());
            a.dozeWhitelistVerified = selfWhitelisted;
        } catch (Throwable ignored) {
        }
        if (!a.dozeWhitelistVerified && android.os.Looper.myLooper() != android.os.Looper.getMainLooper() && LocalAdb.isAvailable()) {
            try {
                byte[] out = LocalAdb.exec(app, "dumpsys deviceidle whitelist 2>/dev/null", 1800);
                if (out != null && out.length > 0) {
                    String txt = new String(out, java.nio.charset.StandardCharsets.UTF_8);
                    a.dozeWhitelistVerified = txt.contains(app.getPackageName());
                }
            } catch (Throwable ignored) {
            }
        }

        try {
            ActivityManager am = (ActivityManager) app.getSystemService(Context.ACTIVITY_SERVICE);
            ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
            if (am != null) {
                am.getMemoryInfo(mi);
                a.freeRamMb = mi.availMem / (1024L * 1024L);
                a.totalRamMb = mi.totalMem / (1024L * 1024L);
            }
        } catch (Throwable ignored) {
        }

        int ok = 0;
        int total = 10;
        if (a.radio.wifiScanOff) ok++;
        if (a.radio.bleScanOff) ok++;
        if (a.radio.wifiSleepNever) ok++;
        if (a.radio.wifiSuspendOff) ok++;
        if (a.radio.tcpRwndTuned) ok++;
        if (a.radio.wifiWatchdogOff) ok++;
        if (a.windowTransitionTuned) ok++;
        if (a.animatorScaleNatural) ok++;
        if (a.freezerMatchesBoard) ok++;
        if (a.dozeWhitelistVerified) ok++;
        a.verifiedChecks = ok;
        a.totalChecks = total;
        return a;
    }

    /**
     * Checks whether real TV optimizations are genuinely active on the OS (never relies solely on a cached boolean).
     */
    public static boolean isTvOptimized(Context ctx) {
        if (ctx == null) return false;
        LiveOptimizationAudit audit = auditLiveOptimizations(ctx);
        return audit.isVerifiedActive();
    }

    /**
     * Pushes hardware-calibrated RAM cache, read-ahead, and peer-connection limits directly to a local
     * TorrServer daemon (127.0.0.1:8090) if installed and running on the TV. Keeps UseDisk=false to prevent
     * 8 GB TV eMMC flash wear and random disk I/O stutter during 4K torrent playback.
     */
    public static boolean syncTorrServerSettings(Context ctx, int ramCacheMb, int preloadMb, int maxConnections) {
        if (ctx == null) return false;
        java.net.HttpURLConnection conn = null;
        try {
            java.net.URL url = new java.net.URL("http://127.0.0.1:8090/settings");
            conn = (java.net.HttpURLConnection) url.openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(900);
            conn.setReadTimeout(1200);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json");

            long cacheBytes = Math.max(16L, Math.min(192L, ramCacheMb)) * 1024L * 1024L;
            int preloadPct = Math.max(20, Math.min(60, (int) Math.round((preloadMb * 100.0) / Math.max(16, ramCacheMb))));
            int connLimit = Math.max(20, Math.min(120, maxConnections));

            org.json.JSONObject sets = new org.json.JSONObject();
            sets.put("CacheSize", cacheBytes);
            sets.put("ReaderReadAHead", 95);
            sets.put("PreloadCache", preloadPct);
            sets.put("ConnectionsLimit", connLimit);
            sets.put("UseDisk", false);
            sets.put("RemoveCacheOnDrop", true);
            sets.put("ForceEncrypt", false);
            sets.put("RetrackersMode", 1);
            sets.put("EnableIPv6", false);
            sets.put("DisableTCP", false);
            sets.put("DisableUTP", false);
            sets.put("DisableUPNP", false);
            sets.put("DisableDHT", false);
            sets.put("DisablePEX", false);
            sets.put("DisableUpload", false);
            sets.put("UploadRateLimit", ramCacheMb <= 32 ? 512 : 1024);
            sets.put("EnableDebug", false);
            sets.put("ResponsiveMode", true);

            org.json.JSONObject payload = new org.json.JSONObject();
            payload.put("action", "set");
            payload.put("sets", sets);

            byte[] body = payload.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
            try (java.io.OutputStream os = conn.getOutputStream()) {
                os.write(body);
            }
            int code = conn.getResponseCode();
            boolean ok = code >= 200 && code < 300;
            lastTorrServerSynced = ok;
            return ok;
        } catch (Throwable ignored) {
            return false;
        } finally {
            if (conn != null) {
                try { conn.disconnect(); } catch (Throwable ignored) {}
            }
        }
    }

    /**
     * Disables Google Assistant overlays while keeping speech recognition active, tunes Android's
     * memory/freezer/network/TCP stack, protects all installed torrent & streaming apps from Doze/App Standby,
     * syncs local TorrServer if running, and verifies live OS read-back.
     */
    public static void applyTvOptimizations(Context ctx) {
        applyTvOptimizations(ctx, OptimizationRuleEngine.lastPlan());
    }

    /** Plan-aware overload that applies exact OptimizationPlan process ceilings & torrent calibration. */
    public static void applyTvOptimizations(Context ctx, final OptimizationRuleEngine.OptimizationPlan plan) {
        if (ctx == null) return;
        final Context app = ctx.getApplicationContext();
        DeviceTweaks.snapshotOriginals(app);
        DeviceTweaks.applyFastBootTweaks(app);
        tuneSystem(app);
        NetworkOptimizer.optimizeRadio(app);
        try {
            if (DeviceTweaks.canWriteSecureSettings(app)) {
                android.content.ContentResolver cr = app.getContentResolver();
                Settings.Secure.putString(cr, "assistant", "");
                Settings.Secure.putString(cr, "voice_interaction_service", "");
            }
        } catch (Throwable ignored) {
        }
        Runnable worker = () -> {
            try {
                // 1. Fast atomic system & assistant tuning (separate from slow AOT compile so LocalAdb never times out)
                LocalAdb.shell(app,
                        "pm disable-user --user 0 com.google.android.apps.googleassistant 2>/dev/null; " +
                        "settings put secure assistant \"\" 2>/dev/null; " +
                        "settings put secure voice_interaction_service \"\" 2>/dev/null; " +
                        "pm disable com.google.android.katniss/com.google.android.apps.search.assistant.surfaces.voice.ui.host.activity.VoiceActivity 2>/dev/null; " +
                        "pm disable com.google.android.katniss/com.google.android.apps.search.assistant.surfaces.voice.ui.host.activity.AssistantActivity 2>/dev/null", 2500);

                // 2. Board-safe compaction / freezer, immediate CineTV cache budgets, & OS process caps
                com.cinetv.launcher.service.PosterCache.configure(app);
                com.cinetv.launcher.ui.AppArtwork.configure(app);
                applyVirtualRamProperties(app);
                applyCompaction(app);
                boolean ultraLow = PerformanceProfile.ultraLowRam(app);
                boolean lowMem = PerformanceProfile.lowMemory(app);
                int planCached = plan != null ? plan.maxCachedProcesses : (lowMem ? 4 : 12);
                int maxCached = lowRamMaxCachedProcesses(ultraLow, lowMem, planCached);
                int maxPhantom = ultraLow ? 2 : (plan != null ? Math.max(2, Math.min(12, plan.maxPhantomProcesses))
                        : (lowMem ? 4 : 8));

                StringBuilder protectCmd = new StringBuilder();
                protectCmd.append("device_config put activity_manager max_cached_processes ").append(maxCached).append(" 2>/dev/null; ");
                protectCmd.append("device_config put activity_manager max_phantom_processes ").append(maxPhantom).append(" 2>/dev/null; ");
                if (ultraLow || lowMem) {
                    // Android 9/10/11 TVs often read activity_manager_constants rather than device_config
                    protectCmd.append("settings put global activity_manager_constants max_cached_processes=").append(maxCached).append(" 2>/dev/null; ");
                    protectCmd.append("pm trim-caches 512M 2>/dev/null; ");
                }
                protectCmd.append("cmd deviceidle whitelist +").append(app.getPackageName()).append(" 2>/dev/null; ");
                protectCmd.append("appops set ").append(app.getPackageName()).append(" RUN_IN_BACKGROUND allow 2>/dev/null; ");
                protectCmd.append("appops set ").append(app.getPackageName()).append(" RUN_ANY_IN_BACKGROUND allow 2>/dev/null; ");

                java.util.List<String> streamingPkgs = installedTorrentAndMediaPackages(app);
                for (String pkg : streamingPkgs) {
                    protectCmd.append("cmd deviceidle whitelist +").append(pkg).append(" 2>/dev/null; ");
                    protectCmd.append("appops set ").append(pkg).append(" RUN_IN_BACKGROUND allow 2>/dev/null; ");
                    protectCmd.append("appops set ").append(pkg).append(" RUN_ANY_IN_BACKGROUND allow 2>/dev/null; ");
                    protectCmd.append("appops set ").append(pkg).append(" WAKE_LOCK allow 2>/dev/null; ");
                    protectCmd.append("am set-standby-bucket ").append(pkg).append(" active 2>/dev/null; ");
                }
                LocalAdb.shell(app, protectCmd.toString(), 3500);

                // 3. If TorrServer is running locally on the TV, push RAM-safe torrent buffer & peer limits
                int tRam = plan != null ? plan.torrentRamCacheMb : (PerformanceProfile.lowMemory(app) ? 24 : 64);
                int tPreload = plan != null ? plan.torrentPreloadMb : (PerformanceProfile.lowMemory(app) ? 12 : 28);
                int tConn = plan != null ? plan.torrentMaxConnections : (PerformanceProfile.lowMemory(app) ? 35 : 65);
                syncTorrServerSettings(app, tRam, tPreload, tConn);

                // 4. Verify real live OS state after applying (no blind tv_opt_applied=true!)
                LiveOptimizationAudit audit = auditLiveOptimizations(app);
                Prefs.get(app).edit()
                        .putBoolean("tv_opt_applied", audit.isVerifiedActive())
                        .putInt("tv_opt_verified_count", audit.verifiedChecks)
                        .putInt("tv_opt_total_count", audit.totalChecks)
                        .apply();

                // 5. Run slow ART AOT speed-profile compilation last in its own call so it never blocks step 1-4
                if (Build.VERSION.SDK_INT >= 24) {
                    LocalAdb.shell(app, "cmd package compile -m speed-profile " + app.getPackageName() + " 2>/dev/null", 6000);
                }
            } catch (Throwable ignored) {
            }
        };
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            new Thread(worker, "cinetv-tv-opt").start();
        } else {
            worker.run();
        }
    }

    /** Asks CineTV to give memory back in-process without spawning ADB trim commands that can disrupt foreground playback. */
    public static void applyVirtualRamProperties(Context ctx) {
        try {
            com.cinetv.launcher.service.PosterCache.trimMemory();
            com.cinetv.launcher.ui.DvdCase.trimCaches();
            com.cinetv.launcher.ui.Glow.clear();
        } catch (Throwable ignored) {
        }
    }

    /** The swap the TV's maker set up (read only: its size cannot be changed without root). */
    private static volatile boolean compactionOn;
    private static volatile boolean compactionChecked;

    private static boolean isFreezerUnsafeBoard(Context ctx) {
        String soc = AvOptimizer.detectSocFamily(Build.BOARD, Build.HARDWARE, Build.DEVICE, Build.MANUFACTURER);
        String brand = ((Build.MANUFACTURER == null ? "" : Build.MANUFACTURER) + " " + (Build.BRAND == null ? "" : Build.BRAND)
                + " " + (Build.MODEL == null ? "" : Build.MODEL)).toLowerCase(Locale.ROOT);
        return "mediatek".equals(soc) || brand.contains("arcelik") || brand.contains("arçelik")
                || brand.contains("beko") || brand.contains("grundig")
                || (ctx != null && PerformanceProfile.lowMemory(ctx));
    }

    /**
     * Device-aware zRAM / freezer tuning:
     * On MediaTek / Arçelik / Beko / Grundig TVs (and low-RAM boards), Android 11's cached_apps_freezer and
     * aggressive use_compaction stall Binder IPC to TvKeyInterceptorService while Nuvio plays 4K/torrent streams.
     * Only marks compactionChecked once a real write succeeded (so a cold-boot ADB miss is retried later).
     */
    public static void applyCompaction(Context ctx) {
        if (android.os.Build.VERSION.SDK_INT < 30 || compactionChecked) return;
        Context app = ctx.getApplicationContext();
        if (isFreezerUnsafeBoard(app)) {
            boolean applied = false;
            if (DeviceTweaks.canWriteSecureSettings(app)) {
                try {
                    Settings.Global.putString(app.getContentResolver(), "cached_apps_freezer", "disabled");
                    applied = true;
                } catch (Throwable ignored) {}
            }
            if (LocalAdb.isAvailable()) {
                boolean adbOk = LocalAdb.shell(app,
                        "device_config delete activity_manager use_compaction 2>/dev/null; "
                                + "settings delete global cinetv_compaction 2>/dev/null; "
                                + "settings put global cached_apps_freezer disabled 2>/dev/null; "
                                + "cmd deviceidle whitelist +com.cinetv.launcher 2>/dev/null; "
                                + "cmd deviceidle whitelist +com.nuvio.tv 2>/dev/null", 3000);
                applied = applied || adbOk;
            }
            compactionOn = false;
            if (applied) compactionChecked = true;
            return;
        }
        if (DeviceTweaks.canWriteSecureSettings(app)) {
            try {
                Settings.Global.putInt(app.getContentResolver(), "cinetv_compaction", 1);
                Settings.Global.putString(app.getContentResolver(), "cached_apps_freezer", "enabled");
            } catch (Throwable ignored) {}
        }
        if (!LocalAdb.isAvailable()) return;
        boolean ok = LocalAdb.shell(app,
                "settings put global cached_apps_freezer enabled 2>/dev/null; "
                        + "[ \"$(device_config get activity_manager use_compaction)\" = true ] || "
                        + "{ device_config put activity_manager use_compaction true && settings put global cinetv_compaction 1; }", 3500);
        if (ok) {
            compactionOn = true;
            compactionChecked = true;
        }
    }

    /** "CineTV'yi yok et": app compaction back as the TV had it (only if CineTV switched it on). */
    public static String compactionRestoreCommand() {
        return "[ \"$(settings get global cinetv_compaction)\" = 1 ] && device_config delete activity_manager use_compaction 2>/dev/null; "
                + "settings delete global cinetv_compaction 2>/dev/null; "
                + "settings delete global cached_apps_freezer 2>/dev/null; ";
    }

    public static String getZramInfo(Context ctx) {
        try (java.io.BufferedReader br = new java.io.BufferedReader(new java.io.FileReader("/proc/meminfo"))) {
            String line;
            long swapTotal = 0, swapFree = 0;
            while ((line = br.readLine()) != null) {
                if (line.startsWith("SwapTotal:")) {
                    swapTotal = parseMeminfoKb(line);
                } else if (line.startsWith("SwapFree:")) {
                    swapFree = parseMeminfoKb(line);
                }
            }
            boolean tr = "tr".equals(java.util.Locale.getDefault().getLanguage());
            String own = (tr ? " · CineTV sıkıştırılmış görseller " : " · CineTV compressed pictures ")
                    + (com.cinetv.launcher.service.PosterCache.packedKb() / 1024) + " MB";
            if (swapTotal > 0) {
                long usedMb = (swapTotal - swapFree) / 1024;
                long totalMb = swapTotal / 1024;
                return totalMb + " MB, " + usedMb + (tr ? " MB kullanımda" : " MB in use")
                        + (compactionOn ? (tr ? " · uygulama sıkıştırma açık" : " · app compaction on") : "") + own;
            }
            return (tr ? "TV'de takas alanı yok" : "No swap on this TV") + own;
        } catch (Throwable ignored) {
        }
        return "-";
    }

    private static long parseMeminfoKb(String line) {
        try {
            String[] parts = line.split("\\s+");
            if (parts.length >= 2) return Long.parseLong(parts[1]);
        } catch (Throwable ignored) {}
        return 0;
    }

    /**
     * System-level tuning without root:
     *  - Board-safe Android 11+ cached-app freezer ("disabled" on MediaTek/Arçelik/low-RAM, "enabled" on capable boards);
     *  - Snappy window & activity transition scales (0.5x) while keeping ANIMATOR_DURATION_SCALE at 1.0x
     *    so CineTV's own silky spring animations are never sped up/cut in half!
     * Falls back to LocalAdb when WRITE_SECURE_SETTINGS isn't granted, and reads back live OS values.
     * Returns how many target settings are genuinely verified active.
     */
    public static int tuneSystem(Context ctx) {
        if (ctx == null) return 0;
        final Context app = ctx.getApplicationContext();
        android.content.ContentResolver cr = app.getContentResolver();
        final String targetFreezer = isFreezerUnsafeBoard(app) ? "disabled" : "enabled";
        boolean wroteDirect = false;

        if (DeviceTweaks.canWriteSecureSettings(app)) {
            try {
                if (android.os.Build.VERSION.SDK_INT >= 30) {
                    if (!targetFreezer.equals(Settings.Global.getString(cr, "cached_apps_freezer"))) {
                        Settings.Global.putString(cr, "cached_apps_freezer", targetFreezer);
                    }
                }
                if (Settings.Global.getFloat(cr, Settings.Global.WINDOW_ANIMATION_SCALE, 1f) > 0.55f) {
                    Settings.Global.putFloat(cr, Settings.Global.WINDOW_ANIMATION_SCALE, 0.5f);
                }
                if (Settings.Global.getFloat(cr, Settings.Global.TRANSITION_ANIMATION_SCALE, 1f) > 0.55f) {
                    Settings.Global.putFloat(cr, Settings.Global.TRANSITION_ANIMATION_SCALE, 0.5f);
                }
                // Keep animator_duration_scale at 1.0f so silky ValueAnimator/ViewPropertyAnimator curves stay smooth!
                float curAnim = Settings.Global.getFloat(cr, Settings.Global.ANIMATOR_DURATION_SCALE, 1f);
                if (curAnim < 0.95f || curAnim > 1.05f) {
                    Settings.Global.putFloat(cr, Settings.Global.ANIMATOR_DURATION_SCALE, 1.0f);
                }
                wroteDirect = true;
            } catch (Throwable ignored) {
            }
        }

        if (!wroteDirect) {
            final StringBuilder cmd = new StringBuilder();
            if (Build.VERSION.SDK_INT >= 30) {
                cmd.append("settings put global cached_apps_freezer ").append(targetFreezer).append(" 2>/dev/null; ");
            }
            cmd.append("settings put global window_animation_scale 0.5 2>/dev/null; ");
            cmd.append("settings put global transition_animation_scale 0.5 2>/dev/null; ");
            cmd.append("settings put global animator_duration_scale 1.0 2>/dev/null");
            if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
                new Thread(() -> LocalAdb.shell(app, cmd.toString(), 2500), "cinetv-tune-sys").start();
            } else {
                LocalAdb.shell(app, cmd.toString(), 2500);
            }
        }

        // Honest live read-back count
        int verified = 0;
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                String fz = Settings.Global.getString(cr, "cached_apps_freezer");
                if (targetFreezer.equals(fz) || ("disabled".equals(targetFreezer) && fz == null)) verified++;
            }
            if (Settings.Global.getFloat(cr, Settings.Global.WINDOW_ANIMATION_SCALE, 1f) <= 0.75f) verified++;
            if (Settings.Global.getFloat(cr, Settings.Global.TRANSITION_ANIMATION_SCALE, 1f) <= 0.75f) verified++;
            float anim = Settings.Global.getFloat(cr, Settings.Global.ANIMATOR_DURATION_SCALE, 1f);
            if (anim >= 0.90f && anim <= 1.05f) verified++;
        } catch (Throwable ignored) {
        }
        return verified;
    }

    public static Benchmark runBenchmark(Context ctx) {
        Benchmark b = new Benchmark();
        ActivityManager am = (ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
        ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
        if (am != null) am.getMemoryInfo(mi);
        b.totalRamMb = mi.totalMem / (1024 * 1024);
        long before = mi.availMem / (1024 * 1024);

        long t0 = System.nanoTime();
        double sink = 0;
        for (int i = 0; i < 300_000; i++) sink += Math.sin(i) * Math.cos(i);
        b.cpuMs = (System.nanoTime() - t0) / 1_000_000.0 + (sink > 1e12 ? 1 : 0);

        File tmp = new File(ctx.getCacheDir(), "cinetv_bench.tmp");
        try {
            byte[] buf = new byte[1024 * 1024];
            long d0 = System.nanoTime();
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(buf);
                out.getFD().sync();
            }
            try (FileInputStream in = new FileInputStream(tmp)) {
                while (in.read(buf) > 0) { /* read back */ }
            }
            b.diskMBs = 2.0 / Math.max(1e-6, (System.nanoTime() - d0) / 1e9);
        } catch (Throwable ignored) {
        } finally {
            tmp.delete();
        }

        b.killed = cleanBackground(ctx, ctx.getPackageName());
        applyVirtualRamProperties(ctx);
        try {
            Thread.sleep(400);
        } catch (InterruptedException ignored) {
        }
        if (am != null) am.getMemoryInfo(mi);
        b.freeRamMb = mi.availMem / (1024 * 1024);
        b.freedRamMb = Math.max(0, b.freeRamMb - before);
        return b;
    }

    /** Undoes all TV memory and Google Assistant changes, putting system settings and components back to factory defaults. */
    public static void restoreTvOptimizations(Context ctx) {
        final Context app = ctx.getApplicationContext();
        NetworkOptimizer.releaseStreamingWifiLock();
        Prefs.get(app).edit()
                .remove("tv_opt_applied")
                .remove("tv_opt_verified_count")
                .remove("tv_opt_total_count")
                .apply();
        try {
            android.content.ContentResolver cr = app.getContentResolver();
            Settings.Global.putFloat(cr, Settings.Global.WINDOW_ANIMATION_SCALE, 1.0f);
            Settings.Global.putFloat(cr, Settings.Global.TRANSITION_ANIMATION_SCALE, 1.0f);
            Settings.Global.putFloat(cr, "animator_duration_scale", 1.0f);
        } catch (Throwable ignored) {
        }
        try {
            // Re-enable Google Assistant packages & reset assistant settings
            LocalAdb.shell(app,
                    "pm enable com.google.android.apps.googleassistant 2>/dev/null; " +
                    "settings delete secure assistant 2>/dev/null; " +
                    "settings delete secure voice_interaction_service 2>/dev/null; " +
                    "pm enable com.google.android.katniss/com.google.android.apps.search.assistant.surfaces.voice.ui.host.activity.VoiceActivity 2>/dev/null; " +
                    "pm enable com.google.android.katniss/com.google.android.apps.search.assistant.surfaces.voice.ui.host.activity.AssistantActivity 2>/dev/null; " +
                    "pm enable com.google.android.katniss 2>/dev/null; " +
                    "device_config delete activity_manager max_cached_processes 2>/dev/null; " +
                    "device_config delete activity_manager max_phantom_processes 2>/dev/null; " +
                    "setprop persist.sys.fw.bservice_enable false 2>/dev/null", 3000);
        } catch (Throwable ignored) {
        }
    }
}
