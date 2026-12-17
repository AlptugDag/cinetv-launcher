package com.cinetv.launcher.device;

import android.app.ActivityManager;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.media.tv.TvInputInfo;
import android.media.tv.TvInputManager;
import android.os.Build;
import android.os.Environment;
import android.os.StatFs;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.WindowManager;

import com.cinetv.launcher.remote.LocalAdb;
import com.cinetv.launcher.service.AppLauncher;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Deep Android TV Hardware & OS Brain Integration Hub (API 23-36 safe).
 *
 * Bridges CineTV directly with the TV's native hardware subsystems:
 * - SoC / OEM chipset identity, live RAM, internal storage, CPU cores & uptime
 * - Display Panel Brain: active resolution, refresh rate, HDR10/HDR10+/Dolby Vision/HLG,
 *   Match Content Frame Rate (AFR) and ALLM (Low-Latency Game Mode)
 * - HDMI-CEC Control: power/wake/standby sync + One-Touch Play via HdmiControl / Settings.Global / LocalAdb
 * - Live Physical TV Inputs: real-time TvInputManager HDMI/Tuner/AV status & instant switching
 * - Audio & eARC Brain: active output route (eARC, ARC, Optical S/PDIF, Bluetooth, TV Speakers) & surround passthrough
 * - Multi-OEM Deep Links to TV Picture, Sound, Bluetooth, Network, Storage & Inputs settings
 */
public final class TvSystemBrain {

    public static final int AFR_NEVER = 0;
    public static final int AFR_SEAMLESS = 1;
    public static final int AFR_ALWAYS = 2;

    public static final int SURROUND_AUTO = 0;
    public static final int SURROUND_NEVER = 1;
    public static final int SURROUND_ALWAYS = 2;
    public static final int SURROUND_MANUAL = 3;

    public static final class HardwareInput {
        public final String id;
        public final String label;
        public final String kind;
        public final boolean connected;
        public final boolean standby;

        public HardwareInput(String id, String label, String kind, boolean connected, boolean standby) {
            this.id = id;
            this.label = label;
            this.kind = kind;
            this.connected = connected;
            this.standby = standby;
        }
    }

    public static final class Snapshot {
        public String manufacturer = "";
        public String model = "";
        public String soc = "";
        public int apiLevel;
        public String androidVersion = "";
        public int cpuCores;
        public long ramTotalMb;
        public long ramAvailMb;
        public boolean lowRamDevice;
        public long storageTotalGb;
        public long storageFreeGb;
        public long uptimeMinutes;

        // Display & Panel
        public int panelWidth;
        public int panelHeight;
        public float refreshHz;
        public List<Integer> supportedRates = new ArrayList<>();
        public List<String> hdrFormats = new ArrayList<>();
        public int matchFrameRateMode = AFR_ALWAYS;
        public boolean seamlessSupported;
        public boolean afrBlocked;
        public boolean afrReadyForNuvio;
        public String afrBlockReason = "";
        public boolean allmEnabled;

        // HDMI-CEC & Inputs
        public boolean cecEnabled = true;
        public boolean cecAutoWake = true;
        public boolean cecAutoStandby = true;
        public List<HardwareInput> inputs = new ArrayList<>();

        // Audio & Surround
        public String activeAudioRoute = "TV Hoparlörü";
        public boolean hasEarc;
        public boolean hasArc;
        public boolean hasBluetoothAudio;
        public boolean hasOptical;
        public int volumePercent;
        public boolean muted;
        public int surroundMode = SURROUND_AUTO;

        public String resolutionBadge() {
            if (panelWidth >= 3800 || panelHeight >= 2100) return "4K UHD";
            if (panelWidth >= 1900 || panelHeight >= 1000) return "1080p FHD";
            if (panelWidth > 0) return panelWidth + "x" + panelHeight;
            return "HD";
        }

        public String hdrSummary() {
            if (hdrFormats.isEmpty()) return "SDR";
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < hdrFormats.size(); i++) {
                if (i > 0) sb.append(" · ");
                sb.append(hdrFormats.get(i));
            }
            return sb.toString();
        }

        public String compactStatusLine(boolean tr) {
            StringBuilder sb = new StringBuilder();
            sb.append(resolutionBadge());
            if (refreshHz > 0) sb.append(" · ").append(Math.round(refreshHz)).append("Hz");
            if (!hdrFormats.isEmpty()) sb.append(" · ").append(hdrFormats.get(0));
            if (ramAvailMb > 0) {
                sb.append(" · ").append(ramAvailMb).append(" MB ").append(tr ? "Boş RAM" : "Free RAM");
            }
            return sb.toString();
        }
    }

    private static final ExecutorService SYS_EXEC = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "cinetv-sys-brain");
        t.setDaemon(true);
        return t;
    });
    private static final long SNAPSHOT_TTL_MS = 2500L;
    private static volatile Snapshot cachedSnapshot;
    private static volatile long cachedAt;

    private TvSystemBrain() {}

    /** Fast cached hardware snapshot (2.5s TTL) for instant Settings tab/UI rendering; auto-invalidated on writes. */
    public static Snapshot inspectCached(Context ctx) {
        long now = SystemClock.elapsedRealtime();
        Snapshot snap = cachedSnapshot;
        if (snap != null && (now - cachedAt) < SNAPSHOT_TTL_MS) {
            return snap;
        }
        Snapshot fresh = inspect(ctx);
        cachedSnapshot = fresh;
        cachedAt = now;
        return fresh;
    }

    public static void invalidateCache() {
        cachedSnapshot = null;
        cachedAt = 0L;
    }

    /** Reads a complete live hardware & OS snapshot from the TV's native subsystems. */
    public static Snapshot inspect(Context ctx) {
        Snapshot s = new Snapshot();
        if (ctx == null) return s;
        boolean tr = "tr".equals(Locale.getDefault().getLanguage());

        s.manufacturer = safeCap(Build.MANUFACTURER);
        s.model = Build.MODEL != null ? Build.MODEL.trim() : "Android TV";
        s.soc = detectSoc();
        s.apiLevel = Build.VERSION.SDK_INT;
        s.androidVersion = Build.VERSION.RELEASE != null ? Build.VERSION.RELEASE : String.valueOf(Build.VERSION.SDK_INT);
        s.cpuCores = Math.max(1, Runtime.getRuntime().availableProcessors());
        s.uptimeMinutes = Math.max(0L, SystemClock.elapsedRealtime() / 60_000L);

        // Memory
        try {
            ActivityManager am = (ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
            if (am != null) {
                ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
                am.getMemoryInfo(mi);
                s.ramTotalMb = mi.totalMem / (1024L * 1024L);
                s.ramAvailMb = mi.availMem / (1024L * 1024L);
                s.lowRamDevice = am.isLowRamDevice() || s.ramTotalMb <= 2100;
            }
        } catch (Throwable ignored) {}

        // Internal storage
        try {
            StatFs sf = new StatFs(Environment.getDataDirectory().getAbsolutePath());
            s.storageTotalGb = Math.max(1L, sf.getTotalBytes() / (1024L * 1024L * 1024L));
            s.storageFreeGb = Math.max(0L, sf.getAvailableBytes() / (1024L * 1024L * 1024L));
        } catch (Throwable ignored) {}

        // Display, Refresh Rate & HDR capabilities
        try {
            WindowManager wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
            Display d = wm != null ? wm.getDefaultDisplay() : null;
            if (d != null) {
                s.refreshHz = d.getRefreshRate();
                if (Build.VERSION.SDK_INT >= 23) {
                    Display.Mode mode = d.getMode();
                    if (mode != null) {
                        s.panelWidth = mode.getPhysicalWidth();
                        s.panelHeight = mode.getPhysicalHeight();
                        s.refreshHz = mode.getRefreshRate();
                    }
                    Display.Mode[] modes = d.getSupportedModes();
                    if (modes != null) {
                        Set<Integer> hzSet = new LinkedHashSet<>();
                        for (Display.Mode m : modes) {
                            if (m.getPhysicalWidth() > s.panelWidth) {
                                s.panelWidth = m.getPhysicalWidth();
                                s.panelHeight = m.getPhysicalHeight();
                            }
                            hzSet.add(Math.round(m.getRefreshRate()));
                        }
                        s.supportedRates.addAll(hzSet);
                        Collections.sort(s.supportedRates);
                    }
                    if (mode != null && Build.VERSION.SDK_INT >= 31) {
                        try {
                            Object alts = mode.getClass().getMethod("getAlternativeRefreshRates").invoke(mode);
                            if (alts instanceof float[] && ((float[]) alts).length > 0) {
                                s.seamlessSupported = true;
                            }
                        } catch (Throwable ignored) {}
                    }
                }
                if (s.panelWidth <= 0) {
                    DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
                    s.panelWidth = Math.max(dm.widthPixels, dm.heightPixels);
                    s.panelHeight = Math.min(dm.widthPixels, dm.heightPixels);
                }
                if (Build.VERSION.SDK_INT >= 24) {
                    Display.HdrCapabilities hdr = d.getHdrCapabilities();
                    if (hdr != null && hdr.getSupportedHdrTypes() != null) {
                        for (int t : hdr.getSupportedHdrTypes()) {
                            switch (t) {
                                case Display.HdrCapabilities.HDR_TYPE_DOLBY_VISION:
                                    if (!s.hdrFormats.contains("Dolby Vision")) s.hdrFormats.add("Dolby Vision");
                                    break;
                                case Display.HdrCapabilities.HDR_TYPE_HDR10_PLUS:
                                    if (!s.hdrFormats.contains("HDR10+")) s.hdrFormats.add("HDR10+");
                                    break;
                                case Display.HdrCapabilities.HDR_TYPE_HDR10:
                                    if (!s.hdrFormats.contains("HDR10")) s.hdrFormats.add("HDR10");
                                    break;
                                case Display.HdrCapabilities.HDR_TYPE_HLG:
                                    if (!s.hdrFormats.contains("HLG")) s.hdrFormats.add("HLG");
                                    break;
                                default:
                                    break;
                            }
                        }
                    }
                }
            }
        } catch (Throwable ignored) {}

        // System settings: HDMI-CEC, AFR (Android 12+ DisplayManager / Settings.Secure + Global fallback), ALLM, Surround
        ContentResolver cr = ctx.getContentResolver();
        s.cecEnabled = readGlobalInt(cr, "hdmi_control_enabled", 1) == 1;
        s.cecAutoWake = readGlobalInt(cr, "hdmi_control_auto_wakeup_enabled", 1) == 1;
        s.cecAutoStandby = readGlobalInt(cr, "hdmi_control_auto_device_off_enabled", 1) == 1;
        s.matchFrameRateMode = readMatchFrameRateMode(ctx);
        inspectAfrReadiness(ctx, s, tr);
        s.allmEnabled = readGlobalInt(cr, "minimal_post_processing_allowed", 0) == 1;
        s.surroundMode = readGlobalInt(cr, "encoded_surround_output", SURROUND_AUTO);

        // Live Audio Routing & Volume
        s.activeAudioRoute = tr ? "TV Hoparlörü" : "TV Speakers";
        try {
            AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
            if (am != null) {
                int max = Math.max(1, am.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
                int cur = am.getStreamVolume(AudioManager.STREAM_MUSIC);
                s.volumePercent = Math.round((cur * 100f) / max);
                if (Build.VERSION.SDK_INT >= 23) {
                    s.muted = am.isStreamMute(AudioManager.STREAM_MUSIC);
                    AudioDeviceInfo[] devs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS);
                    if (devs != null) {
                        for (AudioDeviceInfo dev : devs) {
                            int type = dev.getType();
                            if (type == 29 /* TYPE_HDMI_EARC (API 31) */) {
                                s.hasEarc = true;
                                s.activeAudioRoute = "HDMI eARC";
                            } else if (type == AudioDeviceInfo.TYPE_HDMI_ARC) {
                                s.hasArc = true;
                                if (!s.hasEarc) s.activeAudioRoute = "HDMI ARC";
                            } else if (type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP) {
                                s.hasBluetoothAudio = true;
                                CharSequence pn = dev.getProductName();
                                if (!s.hasEarc && !s.hasArc) {
                                    s.activeAudioRoute = (pn != null && pn.length() > 0) ? ("BT · " + pn) : "Bluetooth Audio";
                                }
                            } else if (type == AudioDeviceInfo.TYPE_LINE_DIGITAL || type == AudioDeviceInfo.TYPE_HDMI) {
                                s.hasOptical = true;
                                if (!s.hasEarc && !s.hasArc && !s.hasBluetoothAudio) {
                                    s.activeAudioRoute = type == AudioDeviceInfo.TYPE_HDMI ? "HDMI Ses" : "Optik S/PDIF";
                                }
                            }
                        }
                    }
                }
            }
        } catch (Throwable ignored) {}

        // Live Physical TV Inputs (HDMI, Tuner, AV)
        try {
            TvInputManager tim = (TvInputManager) ctx.getSystemService(Context.TV_INPUT_SERVICE);
            if (tim != null) {
                List<TvInputInfo> list = tim.getTvInputList();
                if (list != null) {
                    for (TvInputInfo info : list) {
                        int type = info.getType();
                        if (type != TvInputInfo.TYPE_HDMI && type != TvInputInfo.TYPE_TUNER
                                && type != TvInputInfo.TYPE_COMPONENT && type != TvInputInfo.TYPE_COMPOSITE) {
                            continue;
                        }
                        CharSequence lbl = info.loadLabel(ctx);
                        String name = lbl != null && lbl.length() > 0 ? lbl.toString() : info.getId();
                        String kind = type == TvInputInfo.TYPE_HDMI ? "HDMI"
                                : (type == TvInputInfo.TYPE_TUNER ? "Tuner" : "AV");
                        int st = TvInputManager.INPUT_STATE_DISCONNECTED;
                        try {
                            st = tim.getInputState(info.getId());
                        } catch (Throwable ignored) {}
                        boolean conn = st == TvInputManager.INPUT_STATE_CONNECTED;
                        boolean stdby = st == TvInputManager.INPUT_STATE_CONNECTED_STANDBY;
                        s.inputs.add(new HardwareInput(info.getId(), name, kind, conn, stdby));
                    }
                }
            }
        } catch (Throwable ignored) {}

        return s;
    }

    // ---- Native Hardware Controls -----------------------------------------------------------------

    public static boolean setHdmiCecEnabled(Context ctx, boolean on) {
        return putGlobalSetting(ctx, "hdmi_control_enabled", on ? "1" : "0");
    }

    public static boolean setHdmiAutoWake(Context ctx, boolean on) {
        return putGlobalSetting(ctx, "hdmi_control_auto_wakeup_enabled", on ? "1" : "0");
    }

    public static boolean setHdmiAutoStandby(Context ctx, boolean on) {
        return putGlobalSetting(ctx, "hdmi_control_auto_device_off_enabled", on ? "1" : "0");
    }

    public static boolean setMatchFrameRate(Context ctx, int mode) {
        return repairAdaptiveFrameRate(ctx, mode);
    }

    /**
     * Reads the live OS Match Content Frame Rate preference:
     * 1) DisplayManager.getMatchContentFrameRateUserPreference() on Android 12+ (API 31+)
     * 2) Settings.Secure.match_content_frame_rate (canonical Android 12+ storage)
     * 3) Settings.Global.match_content_frame_rate (legacy / OEM fallback)
     */
    public static int readMatchFrameRateMode(Context ctx) {
        if (ctx == null) return AFR_ALWAYS;
        if (Build.VERSION.SDK_INT >= 31) {
            try {
                Object dm = ctx.getSystemService(Context.DISPLAY_SERVICE);
                if (dm != null) {
                    Object res = dm.getClass().getMethod("getMatchContentFrameRateUserPreference").invoke(dm);
                    if (res instanceof Integer) {
                        int val = (Integer) res;
                        if (val >= AFR_NEVER && val <= AFR_ALWAYS) return val;
                    }
                }
            } catch (Throwable ignored) {}
        }
        ContentResolver cr = ctx.getContentResolver();
        int sec = readSecureInt(cr, "match_content_frame_rate", -1);
        if (sec >= AFR_NEVER && sec <= AFR_ALWAYS) return sec;
        int glob = readGlobalInt(cr, "match_content_frame_rate", -1);
        if (glob >= AFR_NEVER && glob <= AFR_ALWAYS) return glob;
        // Android 8/9/10/11 (Mi Box S, Xiaomi TV Stick HD/4K) has no QMS-only gate:
        // apps switch refresh rate directly via preferredDisplayModeId unless system-locked.
        return Build.VERSION.SDK_INT >= 31 ? AFR_SEAMLESS : AFR_ALWAYS;
    }

    /**
     * Repairs OS-level Adaptive Frame Rate (AFR) blockers that prevent Android TV's Match Content Frame Rate
     * from turning on or being detected/triggered by Nuvio & ExoPlayer:
     * - Clears fixed refresh-rate pin locks (min_refresh_rate, peak_refresh_rate, user_refresh_rate,
     *   preferred_refresh_rate, disable_refresh_rate_switching) that cause DisplayModeDirector to lock 60Hz
     * - Writes match_content_frame_rate to BOTH Settings.Secure (Android 12+) and Settings.Global (OEM fallback)
     * - Commits live into DisplayManagerService via `cmd display set-match-content-frame-rate-pref <mode>`
     *   so Nuvio immediately detects the updated preference without requiring a TV reboot.
     */
    public static boolean repairAdaptiveFrameRate(Context ctx, int mode) {
        if (ctx == null) return false;
        int clamped = Math.max(AFR_NEVER, Math.min(AFR_ALWAYS, mode));
        invalidateCache();
        boolean ok = false;
        ContentResolver cr = ctx.getContentResolver();
        try {
            if (clamped != AFR_NEVER) {
                try { Settings.System.putString(cr, "min_refresh_rate", null); } catch (Throwable ignored) {}
                try { Settings.System.putString(cr, "peak_refresh_rate", null); } catch (Throwable ignored) {}
                try { Settings.System.putString(cr, "user_refresh_rate", null); } catch (Throwable ignored) {}
                try { Settings.Secure.putString(cr, "user_refresh_rate", null); } catch (Throwable ignored) {}
                try { Settings.Global.putInt(cr, "disable_refresh_rate_switching", 0); } catch (Throwable ignored) {}
            }
            boolean secOk = false;
            try { secOk = Settings.Secure.putInt(cr, "match_content_frame_rate", clamped); } catch (Throwable ignored) {}
            boolean globOk = false;
            try { globOk = Settings.Global.putInt(cr, "match_content_frame_rate", clamped); } catch (Throwable ignored) {}
            ok = secOk || globOk;
        } catch (Throwable ignored) {}

        final Context app = ctx.getApplicationContext();
        final StringBuilder cmd = new StringBuilder();
        if (clamped != AFR_NEVER) {
            cmd.append("settings delete system min_refresh_rate 2>/dev/null; ")
               .append("settings delete system peak_refresh_rate 2>/dev/null; ")
               .append("settings delete system user_refresh_rate 2>/dev/null; ")
               .append("settings delete secure user_refresh_rate 2>/dev/null; ")
               .append("settings delete global preferred_refresh_rate 2>/dev/null; ")
               .append("settings put global disable_refresh_rate_switching 0 2>/dev/null; ");
            if (Build.VERSION.SDK_INT >= 31) {
                cmd.append("device_config put display_manager enable_seamless_refresh_rate_switching true 2>/dev/null; ");
            }
        }
        cmd.append("settings put secure match_content_frame_rate ").append(clamped).append(" 2>/dev/null; ")
           .append("settings put global match_content_frame_rate ").append(clamped).append(" 2>/dev/null; ")
           .append("settings put global match_content_frame_rate_mode ").append(clamped).append(" 2>/dev/null; ");
        if (Build.VERSION.SDK_INT >= 31) {
            cmd.append("cmd display set-match-content-frame-rate-pref ").append(clamped).append(" 2>/dev/null || true");
        } else {
            cmd.append("true");
        }
        final String shellCmd = cmd.toString();
        SYS_EXEC.execute(() -> {
            LocalAdb.shell(app, shellCmd, 3500);
            invalidateCache();
        });
        return ok;
    }

    /** Convenience one-tap AFR repair targeting AFR_ALWAYS (non-seamless + seamless) for Nuvio 24p/25p/50p detection. */
    public static boolean repairAdaptiveFrameRateForNuvio(Context ctx) {
        return repairAdaptiveFrameRate(ctx, AFR_ALWAYS);
    }

    public static int cycleMatchFrameRate(Context ctx) {
        int cur = readMatchFrameRateMode(ctx);
        int next = (cur == AFR_ALWAYS) ? AFR_SEAMLESS : (cur == AFR_SEAMLESS ? AFR_NEVER : AFR_ALWAYS);
        repairAdaptiveFrameRate(ctx, next);
        return next;
    }

    public static String matchFrameRateLabel(int mode, boolean tr) {
        if (mode == AFR_NEVER) return tr ? "Kapalı (Sabit Hz)" : "Never (Fixed Hz)";
        if (mode == AFR_ALWAYS) return tr ? "Her Zaman Eşle (Nuvio 24p Uyumlu · Önerilen)" : "Always Match (Nuvio 24p Ready · Recommended)";
        return tr ? "Sadece Kesintisiz (Seamless / QMS)" : "Seamless Only (QMS)";
    }

    private static void inspectAfrReadiness(Context ctx, Snapshot s, boolean tr) {
        ContentResolver cr = ctx.getContentResolver();
        List<String> blockers = new ArrayList<>();
        try {
            float minHz = readSystemFloat(cr, "min_refresh_rate", 0f);
            float peakHz = readSystemFloat(cr, "peak_refresh_rate", 0f);
            if (minHz > 0f && peakHz > 0f && Math.abs(minHz - peakHz) < 1.0f) {
                blockers.add(tr ? ("Sabit " + Math.round(peakHz) + "Hz sistem kilidi") : ("Fixed " + Math.round(peakHz) + "Hz system lock"));
            } else if (minHz >= 50f) {
                blockers.add(tr ? ("min_refresh_rate=" + Math.round(minHz) + "Hz engeli") : ("min_refresh_rate=" + Math.round(minHz) + "Hz lock"));
            }
        } catch (Throwable ignored) {}
        if (readGlobalInt(cr, "disable_refresh_rate_switching", 0) == 1) {
            blockers.add(tr ? "disable_refresh_rate_switching açık" : "disable_refresh_rate_switching enabled");
        }
        int secVal = readSecureInt(cr, "match_content_frame_rate", -1);
        int globVal = readGlobalInt(cr, "match_content_frame_rate", -1);
        if (Build.VERSION.SDK_INT >= 31 && secVal != s.matchFrameRateMode) {
            blockers.add(tr ? "DisplayManager / Secure ayar uyumsuzluğu" : "DisplayManager / Secure setting mismatch");
        } else if (secVal >= 0 && globVal >= 0 && secVal != globVal) {
            blockers.add(tr ? "Secure / Global AFR ayarı uyumsuz" : "Secure / Global AFR mismatch");
        }
        if (s.supportedRates.size() > 1 && s.matchFrameRateMode == AFR_NEVER) {
            blockers.add(tr ? "Sistem AFR kapalı (Nuvio geçemez)" : "System AFR off (blocked for Nuvio)");
        } else if (Build.VERSION.SDK_INT >= 31 && s.supportedRates.size() > 1
                && s.matchFrameRateMode == AFR_SEAMLESS && !s.seamlessSupported) {
            blockers.add(tr ? "Yalnızca QMS/Seamless seçili · TV QMS desteklemediği için Nuvio 24p'ye geçemez" : "Seamless-only active on non-QMS panel · blocks Nuvio 24p");
        }
        s.afrBlocked = !blockers.isEmpty();
        s.afrReadyForNuvio = s.supportedRates.size() > 1 && !s.afrBlocked && s.matchFrameRateMode != AFR_NEVER;
        if (!blockers.isEmpty()) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < blockers.size(); i++) {
                if (i > 0) sb.append(" · ");
                sb.append(blockers.get(i));
            }
            s.afrBlockReason = sb.toString();
        } else {
            s.afrBlockReason = "";
        }
    }

    public static boolean setAllmGameMode(Context ctx, boolean on) {
        return putGlobalSetting(ctx, "minimal_post_processing_allowed", on ? "1" : "0");
    }

    public static boolean setSurroundMode(Context ctx, int mode) {
        int clamped = Math.max(SURROUND_AUTO, Math.min(SURROUND_MANUAL, mode));
        return putGlobalSetting(ctx, "encoded_surround_output", String.valueOf(clamped));
    }

    public static int cycleSurroundMode(Context ctx) {
        int cur = readGlobalInt(ctx.getContentResolver(), "encoded_surround_output", SURROUND_AUTO);
        int next = (cur == SURROUND_AUTO) ? SURROUND_ALWAYS : (cur == SURROUND_ALWAYS ? SURROUND_NEVER : SURROUND_AUTO);
        setSurroundMode(ctx, next);
        return next;
    }

    public static String surroundModeLabel(int mode, boolean tr) {
        if (mode == SURROUND_NEVER) return tr ? "Kapalı (PCM Stereo)" : "Never (PCM Stereo)";
        if (mode == SURROUND_ALWAYS) return tr ? "Her Zaman (Dolby/DTS Passthrough)" : "Always (Dolby/DTS Passthrough)";
        return tr ? "Otomatik (TV / eARC Karar Verir)" : "Auto (TV / eARC Decides)";
    }

    /** Sends an HDMI-CEC One-Touch-Play wake pulse to connected AVR/Soundbar/TV hardware. */
    public static void sendCecWakePulse(Context ctx) {
        final Context app = ctx.getApplicationContext();
        SYS_EXEC.execute(() -> LocalAdb.shell(app, "cmd hdmi_control onetouchplay 2>/dev/null || true", 2000));
    }

    // ---- Multi-OEM Native TV Settings Deep Links --------------------------------------------------

    public static void openPictureSettings(Context ctx) {
        AppLauncher.openSystemPage(ctx, Settings.ACTION_DISPLAY_SETTINGS,
                ".device.display.DisplayActivity",
                ".device.displaysound.DisplaySoundActivity",
                ".system.DisplayActivity",
                ".display.DisplayActivity");
    }

    public static void openSoundSettings(Context ctx) {
        AppLauncher.openSystemPage(ctx, Settings.ACTION_SOUND_SETTINGS,
                ".device.sound.SoundActivity",
                ".device.displaysound.DisplaySoundActivity",
                ".system.SoundActivity",
                ".sound.SoundActivity");
    }

    public static void openBluetoothSettings(Context ctx) {
        AppLauncher.openSystemPage(ctx, Settings.ACTION_BLUETOOTH_SETTINGS,
                ".accessories.AddAccessoryActivity",
                ".accessories.AccessoriesActivity",
                ".connectivity.BluetoothActivity");
    }

    public static void openStorageSettings(Context ctx) {
        AppLauncher.openSystemPage(ctx, Settings.ACTION_INTERNAL_STORAGE_SETTINGS,
                ".device.storage.StorageActivity",
                ".system.StorageActivity");
    }

    public static void openNetworkSettings(Context ctx) {
        AppLauncher.openWifiSettings(ctx);
    }

    public static void openInputsSettings(Context ctx) {
        AppLauncher.openTvInputs(ctx);
    }

    // ---- JSON Serialization (for Mobile Remote & Diagnostics) -------------------------------------

    public static JSONObject snapshotJson(Context ctx) {
        Snapshot s = inspect(ctx);
        JSONObject o = new JSONObject();
        try {
            o.put("manufacturer", s.manufacturer);
            o.put("model", s.model);
            o.put("soc", s.soc);
            o.put("apiLevel", s.apiLevel);
            o.put("androidVersion", s.androidVersion);
            o.put("cpuCores", s.cpuCores);
            o.put("ramTotalMb", s.ramTotalMb);
            o.put("ramAvailMb", s.ramAvailMb);
            o.put("lowRam", s.lowRamDevice);
            o.put("storageTotalGb", s.storageTotalGb);
            o.put("storageFreeGb", s.storageFreeGb);
            o.put("uptimeMinutes", s.uptimeMinutes);

            o.put("panelWidth", s.panelWidth);
            o.put("panelHeight", s.panelHeight);
            o.put("resolution", s.resolutionBadge());
            o.put("refreshHz", Math.round(s.refreshHz));
            o.put("supportedRates", new JSONArray(s.supportedRates));
            o.put("hdr", new JSONArray(s.hdrFormats));
            o.put("matchFrameRate", s.matchFrameRateMode);
            o.put("seamlessSupported", s.seamlessSupported);
            o.put("afrBlocked", s.afrBlocked);
            o.put("afrReadyForNuvio", s.afrReadyForNuvio);
            o.put("afrBlockReason", s.afrBlockReason);
            o.put("allm", s.allmEnabled);

            o.put("cecEnabled", s.cecEnabled);
            o.put("cecAutoWake", s.cecAutoWake);
            o.put("cecAutoStandby", s.cecAutoStandby);

            o.put("audioRoute", s.activeAudioRoute);
            o.put("hasEarc", s.hasEarc);
            o.put("hasArc", s.hasArc);
            o.put("hasBluetoothAudio", s.hasBluetoothAudio);
            o.put("volumePercent", s.volumePercent);
            o.put("muted", s.muted);
            o.put("surroundMode", s.surroundMode);

            JSONArray inArr = new JSONArray();
            for (HardwareInput hi : s.inputs) {
                inArr.put(new JSONObject()
                        .put("id", hi.id)
                        .put("label", hi.label)
                        .put("kind", hi.kind)
                        .put("connected", hi.connected)
                        .put("standby", hi.standby));
            }
            o.put("inputs", inArr);
            OptimizationRuleEngine.OptimizationPlan opt = OptimizationRuleEngine.lastPlan();
            if (opt != null) {
                o.put("optimization", opt.toJson());
            }
        } catch (Throwable ignored) {}
        return o;
    }

    // ---- Internal helpers -------------------------------------------------------------------------

    private static boolean putGlobalSetting(Context ctx, String key, String value) {
        if (ctx == null || key == null) return false;
        invalidateCache();
        boolean ok = false;
        try {
            ok = Settings.Global.putString(ctx.getContentResolver(), key, value);
        } catch (Throwable ignored) {}
        final Context app = ctx.getApplicationContext();
        final String safeKey = key.replaceAll("[^a-zA-Z0-9_]", "");
        final String safeVal = value.replaceAll("[^a-zA-Z0-9_.-]", "");
        SYS_EXEC.execute(() -> LocalAdb.shell(app, "settings put global " + safeKey + " " + safeVal, 2000));
        return ok;
    }

    private static int readGlobalInt(ContentResolver cr, String key, int def) {
        try {
            return Settings.Global.getInt(cr, key, def);
        } catch (Throwable ignored) {
            return def;
        }
    }

    private static int readSecureInt(ContentResolver cr, String key, int def) {
        try {
            return Settings.Secure.getInt(cr, key, def);
        } catch (Throwable ignored) {
            return def;
        }
    }

    private static float readSystemFloat(ContentResolver cr, String key, float def) {
        try {
            return Settings.System.getFloat(cr, key, def);
        } catch (Throwable ignored) {
            return def;
        }
    }

    private static String detectSoc() {
        String raw = getProp("ro.board.platform");
        if (raw.isEmpty()) raw = Build.HARDWARE;
        if (raw == null || raw.isEmpty()) raw = Build.BOARD;
        String combined = (raw + " " + (Build.BOARD != null ? Build.BOARD : "") + " "
                + (Build.HARDWARE != null ? Build.HARDWARE : "") + " "
                + (Build.DEVICE != null ? Build.DEVICE : "")).toLowerCase(Locale.ROOT);
        if (combined.contains("mt") || combined.contains("mediatek") || combined.contains("m73") || combined.contains("m56")) {
            return "MediaTek (" + raw.toUpperCase(Locale.ROOT) + ")";
        }
        if (combined.contains("amlogic") || combined.contains("meson") || combined.contains("gxl") || combined.contains("gxm")
                || combined.contains("g12") || combined.contains("sm1") || combined.contains("sc2")
                || combined.contains("s805") || combined.contains("s905") || combined.contains("s4")
                || combined.contains("t9") || combined.contains("aquaman") || combined.contains("euclid")
                || combined.contains("once") || combined.contains("crocea")) {
            return "Amlogic (" + raw.toUpperCase(Locale.ROOT) + ")";
        }
        if (combined.contains("rtd") || combined.contains("realtek")) {
            return "Realtek (" + raw.toUpperCase(Locale.ROOT) + ")";
        }
        if (combined.contains("qcom") || combined.contains("msm") || combined.contains("sdm")) {
            return "Qualcomm (" + raw.toUpperCase(Locale.ROOT) + ")";
        }
        return raw.toUpperCase(Locale.ROOT);
    }

    private static String getProp(String key) {
        try {
            Class<?> sp = Class.forName("android.os.SystemProperties");
            Object v = sp.getMethod("get", String.class, String.class).invoke(null, key, "");
            return v != null ? v.toString().trim() : "";
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static String safeCap(String s) {
        if (s == null || s.trim().isEmpty()) return "TV";
        String t = s.trim();
        return Character.toUpperCase(t.charAt(0)) + t.substring(1);
    }
}
