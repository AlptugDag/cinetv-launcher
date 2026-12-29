package com.cinetv.launcher;

import android.app.Application;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import com.cinetv.launcher.device.DeviceTweaks;

/**
 * On MediaTek TVs the firmware starts its tuner app over Home right after power-on, showing "please
 * scan channels" until boot finishes (~20 s). Our process starts with Home, long before the key
 * service is bound, so it re-fronts Home a few times during that window. Needs the display-over-apps
 * permission the installer grants; the user pressing an input key cancels it.
 */
public class CineTvApp extends Application {

    private static volatile CineTvApp appInstance;
    private static final long[] BOOT_RESCUES_MS = {300, 900, 1800, 3200, 5000, 7500, 10500, 14000, 18500, 24000, 32000};

    public static CineTvApp get() {
        return appInstance;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        appInstance = this;
        // Letterboxd was removed in 1.0.0.23: its stored settings go too (the diary file in Downloads is the viewer's)
        android.content.SharedPreferences prefs = com.cinetv.launcher.service.Prefs.get(this);
        if (prefs.contains("letterboxd_username") || prefs.contains("letterboxd_enabled") || prefs.contains("letterboxd_auto_record")
                || prefs.contains("letterboxd_history_json")) {
            prefs.edit().remove("letterboxd_username").remove("letterboxd_enabled").remove("letterboxd_auto_record")
                    .remove("letterboxd_history_json").apply();
        }
        com.cinetv.launcher.service.PosterCache.configure(this);
        com.cinetv.launcher.ui.AppArtwork.configure(this);
        com.cinetv.launcher.ui.Glow.configure(this);
        com.cinetv.launcher.ui.DvdCase.configure(this);
        HomeGuard.install(this);
        // The phone remote works whatever is on screen: its server and key bridge live with the process
        // (kept alive by the remote-button service), not with the home screen.
        // An update that changes the remote-button service's capabilities makes Android switch it off:
        // switch it back on (CineTV holds WRITE_SECURE_SETTINGS).
        DeviceTweaks.ensureKeyService(this);
        // Start the lightweight HTTP/HTTPS mobile remote server immediately (tiny footprint, ~200 KB) so phones
        // can always connect even right after boot or when CineTV's process wakes up behind Nuvio/YouTube.
        try {
            com.cinetv.launcher.remote.TvWebRemoteServer.start(this);
        } catch (Throwable ignored) {}
        // The key bridge and sounds wait during cold boot so CPU/IO stay dedicated to fast Home rendering.
        final boolean booting = SystemClock.elapsedRealtime() < 120_000L;
        Handler later = new Handler(Looper.getMainLooper());
        later.postDelayed(() -> {
            DeviceTweaks.ensureKeyService(this);
            com.cinetv.launcher.remote.TvWebRemoteServer.start(this);
            com.cinetv.launcher.remote.RelayHost.ensureRunning(this);
            // If Android restarted CineTV's process in the background while the user is inside Nuvio or YouTube,
            // do NOT spawn heavy daemons (KeyBridge app_process JVM, SoundPool, ADB shell) during stream scraping!
            boolean inMedia = !MainActivity.isInFront()
                    && (TvKeyInterceptorService.wasMediaAppRecentlyActive(this, TvKeyInterceptorService.MEDIA_ACTIVE_WINDOW_MS)
                    || DeviceTweaks.isMediaPlaying(this));
            if (inMedia) {
                return;
            }
            if (!HomeGuard.isDefault(this)) {
                HomeGuard.ensureDefaultHome(this);
            }
            com.cinetv.launcher.device.NightCare.start(this);
            if (!com.cinetv.launcher.device.PerformanceProfile.ultraLowRam(this) || MainActivity.isInFront()) {
                com.cinetv.launcher.device.SystemAudio.warmUp(this);
            }
            new Thread(() -> com.cinetv.launcher.remote.KeyBridge.warmUp(this), "cinetv-keys").start();
        }, booting ? 12_000L : 0L);
        if (SystemClock.elapsedRealtime() > DeviceTweaks.BOOT_GUARD_MS
                || com.cinetv.launcher.device.Uninstaller.isRemoving(this)
                || TvKeyInterceptorService.wasMediaAppRecentlyActive(this, TvKeyInterceptorService.MEDIA_ACTIVE_WINDOW_MS)) {
            return;
        }
        Handler h = new Handler(Looper.getMainLooper());
        for (long delay : BOOT_RESCUES_MS) {
            h.postDelayed(() -> {
                DeviceTweaks.ensureKeyService(this);
                if (!DeviceTweaks.isUnwantedBootTuner() || MainActivity.isInFront()) return;
                if (TvKeyInterceptorService.wasMediaAppRecentlyActive(this, TvKeyInterceptorService.MEDIA_ACTIVE_WINDOW_MS)) return;
                TvKeyInterceptorService svc = TvKeyInterceptorService.getInstance();
                if (svc != null && svc.isInMediaOrThirdPartyApp()) return;
                if (DeviceTweaks.isMediaPlaying(this)) return;
                try {
                    startActivity(new Intent(this, MainActivity.class)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT | Intent.FLAG_ACTIVITY_NO_ANIMATION));
                } catch (Throwable ignored) {
                }
            }, delay);
        }
    }

    /** Home is behind another app, or memory is short: drop unused decoded pictures and background GPU textures. */
    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (!MainActivity.isInFront() && (level >= TRIM_MEMORY_UI_HIDDEN || level >= TRIM_MEMORY_RUNNING_LOW)) {
            if (com.cinetv.launcher.device.PerformanceProfile.lowMemory(this)
                    || com.cinetv.launcher.device.PerformanceProfile.lowProfile(this)
                    || level >= TRIM_MEMORY_RUNNING_CRITICAL
                    || level >= TRIM_MEMORY_BACKGROUND) {
                boolean critical = level == TRIM_MEMORY_RUNNING_CRITICAL || level >= TRIM_MEMORY_COMPLETE;
                MainActivity.releaseBackgroundMemoryStatic(this, critical);
                return;
            }
        }
        if (level >= TRIM_MEMORY_UI_HIDDEN || level >= TRIM_MEMORY_RUNNING_LOW) {
            com.cinetv.launcher.service.PosterCache.trimMemory();
            com.cinetv.launcher.ui.AppArtwork.trimCache();
            com.cinetv.launcher.ui.Glow.clear();
            com.cinetv.launcher.ui.CinemaCurtainsView.trimCache();
            com.cinetv.launcher.service.MovieCatalog.trimMemoryCaches(128);
        }
        if (level == TRIM_MEMORY_RUNNING_CRITICAL || level >= TRIM_MEMORY_COMPLETE) {
            com.cinetv.launcher.service.PosterCache.trimPacked();
            com.cinetv.launcher.remote.CastBrowser.trimMemory();
            com.cinetv.launcher.service.MovieCatalog.trimMemoryCaches(64);
            if (!MainActivity.isInFront()) {
                com.cinetv.launcher.ui.DvdCase.trimCaches();
            }
        }
    }
}
