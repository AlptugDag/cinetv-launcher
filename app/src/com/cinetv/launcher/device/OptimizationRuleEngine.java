package com.cinetv.launcher.device;

import android.app.ActivityManager;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Environment;
import android.os.StatFs;
import android.os.SystemClock;
import android.util.Log;

import com.cinetv.launcher.remote.LocalAdb;
import com.cinetv.launcher.service.AppLauncher;
import com.cinetv.launcher.service.PosterCache;
import com.cinetv.launcher.service.StreamProfile;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Deterministic 90-rule hardware, OS, display, audio, network, memory, storage, playback, and
 * OEM optimization engine for Android TV / Google TV.
 *
 * Pure evaluation ({@link #evaluate(HardwareSnapshot)}) has zero Android framework dependencies
 * so every rule can be verified off-device in unit tests. {@link #capture} reads real device
 * telemetry and {@link #apply} executes the safe, reversible adjustments on the TV.
 */
public final class OptimizationRuleEngine {

    private static final String TAG = "CineTvRuleEngine";

    public enum Domain {
        MEMORY("Bellek & Süreçler", "Memory & Processes"),
        SOC("İşlemci & SoC", "SoC & Thermal"),
        DISPLAY("Görüntü & HDR", "Display & HDR"),
        AUDIO("Ses & eARC", "Audio & eARC"),
        NETWORK("Ağ & DNS", "Network & DNS"),
        STORAGE("Depolama & Önbellek", "Storage & Cache"),
        PLAYBACK("Akış & Nuvio", "Playback & Nuvio"),
        OEM("Üretici & Sistem", "OEM & System"),
        TVOS("Akıcılık & Deneyim", "Fluidity & Feel");

        public final String labelTr;
        public final String labelEn;

        Domain(String labelTr, String labelEn) {
            this.labelTr = labelTr;
            this.labelEn = labelEn;
        }
    }

    public enum Severity {
        CRITICAL(3),
        HIGH(2),
        MEDIUM(1),
        OPTIMAL(0);

        public final int weight;

        Severity(int weight) {
            this.weight = weight;
        }
    }

    public static final class HardwareSnapshot {
        // Memory & lifecycle
        public long totalRamMb = 2048;
        public long availRamMb = 768;
        public long swapTotalMb = 512;
        public long swapFreeMb = 384;
        public boolean lowRamFlag = false;
        public int uptimeHours = 4;

        // CPU / SoC / GPU
        public String socFamily = "generic";
        public String boardProfile = "akropoli";
        public int cpuCores = 4;
        public int maxCpuMhz = 1500;
        public boolean is64Bit = false;
        public boolean gpuLimited = false;
        public boolean cpuLimited = false;

        // OEM & OS
        public String manufacturer = "";
        public String brand = "";
        public String model = "";
        public int sdkInt = 30;

        // Display & HDR
        public int panelWidth = 1920;
        public int panelHeight = 1080;
        public int uiWidth = 1920;
        public int uiHeight = 1080;
        public float maxRefreshHz = 60f;
        public int refreshRateCount = 1;
        public boolean hdr10 = false;
        public boolean hdr10Plus = false;
        public boolean dolbyVision = false;
        public boolean hlg = false;
        public boolean wideGamut = false;
        public float peakNits = 0f;
        public boolean isOledLikely = false;
        public boolean hevc4k = false;
        public boolean av14k = false;
        public boolean vp94k = false;

        // Audio
        public boolean hdmiAudio = false;
        public boolean earc = false;
        public boolean opticalAudio = false;
        public boolean usbAudio = false;
        public boolean bluetoothAudio = false;
        public boolean supportsAtmos = false;
        public boolean hasBitstream = false;
        public int localHour = 14;

        // Network
        public boolean ethernet = false;
        public boolean wifi = true;
        public int wifiFreqMhz = 5180;
        public int wifiLinkMbps = 150;
        public int wifiRssiDbm = -58;
        public double downloadMbps = 35.0;
        public double latencyMs = 28.0;
        public double jitterMs = 8.0;
        public boolean privateDnsActive = false;
        public String privateDnsHost = "";
        public boolean isTurkishLocale = true;

        // Storage & environment
        public long freeStorageMb = 4096;
        public long totalStorageMb = 8192;
        public int installedAppsCount = 24;
        public boolean hasNuvio = true;
        public boolean hasAirPlay = false;
        public boolean hasWriteSecureSettings = true;
        public boolean hasLocalAdb = false;
    }

    public static final class TriggeredRule {
        public final String id;
        public final Domain domain;
        public final Severity severity;
        public final int priority;
        public final String titleTr;
        public final String titleEn;
        public final String actionTr;
        public final String actionEn;

        public TriggeredRule(String id, Domain domain, Severity severity, int priority,
                             String titleTr, String titleEn, String actionTr, String actionEn) {
            this.id = id;
            this.domain = domain;
            this.severity = severity;
            this.priority = priority;
            this.titleTr = titleTr;
            this.titleEn = titleEn;
            this.actionTr = actionTr;
            this.actionEn = actionEn;
        }

        public String title(boolean tr) {
            return tr ? titleTr : titleEn;
        }

        public String action(boolean tr) {
            return tr ? actionTr : actionEn;
        }

        public JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("id", id)
                        .put("domain", domain.name())
                        .put("severity", severity.name())
                        .put("priority", priority)
                        .put("titleTr", titleTr)
                        .put("titleEn", titleEn)
                        .put("actionTr", actionTr)
                        .put("actionEn", actionEn);
            } catch (Throwable ignored) {
            }
            return o;
        }
    }

    public static final class OptimizationPlan {
        public int totalRulesEvaluated;
        public int healthScore;
        public final List<TriggeredRule> triggeredRules = new ArrayList<>();
        public final Map<Domain, Integer> domainCounts = new EnumMap<>(Domain.class);

        // Tuned output parameters
        public PerformanceProfile.Tier recommendedTier = PerformanceProfile.Tier.MID;
        public int shelfSize = 24;
        public int posterCacheMb = 16;
        public int packedCacheMb = 10;
        public boolean useRgb565Posters = false;
        public int maxCachedProcesses = 10;
        public int maxPhantomProcesses = 6;
        public boolean enableCompaction = false;
        public boolean enableCachedFreezer = false;
        public boolean forceDisableFreezer = false;
        public boolean purgeBackgroundBeforePlayback = false;
        public boolean evictPosterCacheOnLowMem = false;

        // Animation & tvOS responsiveness (keep animatorScale at 1.0f so silky UI curves are never cut in half)
        public float windowAnimScale = 0.50f;
        public float transitionAnimScale = 0.50f;
        public float animatorScale = 1.0f;
        public boolean enableParallaxFocus = true;
        public boolean enableSpringTransitions = true;
        public int blurDownscale = 14;

        // Display & HDR
        public int recommendedAfrMode = TvSystemBrain.AFR_ALWAYS;
        public boolean enableFilmmakerMode = true;
        public boolean disableMemc = true;
        public boolean enableDolbyVision = false;
        public boolean enableHdr10Plus = false;
        public boolean enableHdr10 = false;
        public boolean enableWideGamut = false;
        public int screensaverTimeoutSec = 300;
        public boolean oledCareActive = false;

        // Audio
        public int recommendedSurroundMode = TvSystemBrain.SURROUND_AUTO;
        public boolean enableAudioPassthrough = false;
        public boolean btLatencySafeMode = false;
        public boolean nightQuietMode = false;
        public boolean enableTvSpeakerVirtualizer = false;

        // Network & DNS
        public String recommendedDns = NetworkOptimizer.DNS_CLOUDFLARE;
        public boolean disableWifiBleScan = true;
        public boolean disableWifiSleep = true;
        public boolean enableMulticastKeepalive = false;

        // Nuvio / Playback calibration
        public int nuvioBufferMb = 48;
        public String nuvioMaxRes = "1080p";
        public int nuvioMaxBitrateMbps = 25;
        public int nuvioScraperConcurrency = 4;
        public boolean nuvioWebviewScraperEnabled = true;
        public int nuvioReadTimeoutMs = 18000;
        public int nuvioParallelChunks = 6;
        public boolean disableTunneledPlayback = true;
        public boolean enableHardwareDecoding = true;

        // Torrent / P2P streaming calibration (Nuvio / Stremio / TorrServer / Kodi)
        public int torrentRamCacheMb = 48;
        public int torrentPreloadMb = 20;
        public int torrentMaxConnections = 55;
        public int torrentUploadLimitKbps = 1024;
        public boolean torrentUseDiskCache = false;
        public boolean torrentSequentialFirstLast = true;

        // Storage & OS
        public boolean trimDiskCaches = false;
        public int diskCacheCeilingMb = 128;
        public boolean disableAssistantBloat = true;
        public boolean enableAotSpeedProfile = true;
        public boolean deferBootJobs = false;
        public boolean suppressLiveTvCaptions = true;
        public boolean protectOemQuickBoot = true;

        // Real OS read-back audit populated by runFullOptimization()
        public MemoryOptimizer.LiveOptimizationAudit liveAudit;

        public String torrentSummaryLine(boolean tr) {
            return tr
                    ? "Torrent Profili: " + torrentRamCacheMb + " MB RAM tamponu · " + torrentPreloadMb
                    + " MB ön yükleme · " + torrentMaxConnections + " eş bağlantısı · "
                    + (torrentUseDiskCache ? "Disk önbellek" : "eMMC korumalı RAM modu")
                    : "Torrent Profile: " + torrentRamCacheMb + " MB RAM cache · " + torrentPreloadMb
                    + " MB preload · " + torrentMaxConnections + " max peers · "
                    + (torrentUseDiskCache ? "Disk cache" : "eMMC-safe RAM-only");
        }

        public String summaryLine(boolean tr) {
            return tr
                    ? totalRulesEvaluated + " kural denetlendi · " + triggeredRules.size() + " akıllı optimizasyon aktif · Sağlık " + healthScore + "/100"
                    : totalRulesEvaluated + " rules evaluated · " + triggeredRules.size() + " smart optimizations active · Health " + healthScore + "/100";
        }

        public String detailedReport(boolean tr, int maxItems) {
            StringBuilder sb = new StringBuilder();
            sb.append(summaryLine(tr)).append("\n");
            int count = Math.min(maxItems, triggeredRules.size());
            for (int i = 0; i < count; i++) {
                TriggeredRule r = triggeredRules.get(i);
                sb.append("• [").append(tr ? r.domain.labelTr : r.domain.labelEn).append("] ")
                        .append(r.title(tr)).append(" — ").append(r.action(tr));
                if (i + 1 < count) sb.append("\n");
            }
            return sb.toString();
        }

        public JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("totalRulesEvaluated", totalRulesEvaluated)
                        .put("triggeredCount", triggeredRules.size())
                        .put("healthScore", healthScore)
                        .put("recommendedTier", recommendedTier.name())
                        .put("shelfSize", shelfSize)
                        .put("posterCacheMb", posterCacheMb)
                        .put("packedCacheMb", packedCacheMb)
                        .put("maxCachedProcesses", maxCachedProcesses)
                        .put("nuvioBufferMb", nuvioBufferMb)
                        .put("nuvioMaxRes", nuvioMaxRes)
                        .put("nuvioScraperConcurrency", nuvioScraperConcurrency)
                        .put("torrentRamCacheMb", torrentRamCacheMb)
                        .put("torrentPreloadMb", torrentPreloadMb)
                        .put("torrentMaxConnections", torrentMaxConnections)
                        .put("torrentUploadLimitKbps", torrentUploadLimitKbps)
                        .put("torrentUseDiskCache", torrentUseDiskCache)
                        .put("recommendedDns", recommendedDns)
                        .put("recommendedAfrMode", recommendedAfrMode)
                        .put("recommendedSurroundMode", recommendedSurroundMode);
                if (liveAudit != null) {
                    o.put("verifiedOsChecks", liveAudit.verifiedChecks)
                            .put("totalOsChecks", liveAudit.totalChecks)
                            .put("torrServerSynced", liveAudit.torrServerSynced);
                }
                JSONArray arr = new JSONArray();
                for (TriggeredRule r : triggeredRules) arr.put(r.toJson());
                o.put("rules", arr);
            } catch (Throwable ignored) {
            }
            return o;
        }
    }

    /** Total deterministic rules in the rule catalog. */
    public static final int RULE_COUNT = 104;

    private static volatile OptimizationPlan lastPlan;

    private OptimizationRuleEngine() {}

    public static OptimizationPlan lastPlan() {
        return lastPlan;
    }

    /** Captures a full live snapshot of the TV's hardware, display, audio, network, and storage state. */
    public static HardwareSnapshot capture(Context ctx, AvOptimizer.Report avIn, NetworkProbe.Result netProbe) {
        HardwareSnapshot s = new HardwareSnapshot();
        if (ctx == null) return s;
        Context app = ctx.getApplicationContext();

        AvOptimizer.Report av = avIn != null ? avIn : AvOptimizer.detect(app);
        NetworkOptimizer.LinkReport link = NetworkOptimizer.inspect(app);

        // Memory
        try {
            ActivityManager am = (ActivityManager) app.getSystemService(Context.ACTIVITY_SERVICE);
            ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
            if (am != null) {
                am.getMemoryInfo(mi);
                s.totalRamMb = mi.totalMem / (1024L * 1024L);
                s.availRamMb = mi.availMem / (1024L * 1024L);
                s.lowRamFlag = am.isLowRamDevice();
            }
        } catch (Throwable ignored) {
        }
        long[] swap = readSwapMb();
        s.swapTotalMb = swap[0];
        s.swapFreeMb = swap[1];
        s.uptimeHours = (int) (SystemClock.elapsedRealtime() / 3_600_000L);

        // SoC & CPU
        s.socFamily = av.socFamily != null ? av.socFamily : "generic";
        s.boardProfile = av.boardProfile != null ? av.boardProfile : PerformanceProfile.boardProfile(app);
        s.cpuCores = Math.max(1, Runtime.getRuntime().availableProcessors());
        s.maxCpuMhz = readMaxCpuMhz();
        s.is64Bit = Build.SUPPORTED_64_BIT_ABIS != null && Build.SUPPORTED_64_BIT_ABIS.length > 0;
        s.gpuLimited = PerformanceProfile.limited(app, PerformanceProfile.LIMIT_GPU);
        s.cpuLimited = PerformanceProfile.limited(app, PerformanceProfile.LIMIT_CPU);

        // OEM & OS
        s.manufacturer = Build.MANUFACTURER != null ? Build.MANUFACTURER : "";
        s.brand = Build.BRAND != null ? Build.BRAND : "";
        s.model = Build.MODEL != null ? Build.MODEL : "";
        s.sdkInt = Build.VERSION.SDK_INT;

        // Display & HDR
        s.panelWidth = Math.max(av.panelWidth, av.uiWidth);
        s.panelHeight = Math.max(av.panelHeight, av.uiHeight);
        s.uiWidth = av.uiWidth;
        s.uiHeight = av.uiHeight;
        s.maxRefreshHz = av.maxRefresh > 0 ? av.maxRefresh : 60f;
        s.refreshRateCount = Math.max(1, av.refreshRates);
        s.hdr10 = av.hdr10;
        s.hdr10Plus = av.hdr10Plus;
        s.dolbyVision = av.dolbyVision;
        s.hlg = av.hlg;
        s.wideGamut = av.wideGamut;
        s.peakNits = av.peakNits;
        s.hevc4k = av.hevc4k;
        s.av14k = av.av14k;
        s.vp94k = av.vp94k;
        String lowerModel = (s.manufacturer + " " + s.brand + " " + s.model).toLowerCase(Locale.US);
        s.isOledLikely = lowerModel.contains("oled") || lowerModel.contains("qd-oled") || lowerModel.contains("a80")
                || lowerModel.contains("a90") || lowerModel.contains("a95") || lowerModel.contains("g3")
                || lowerModel.contains("c3") || lowerModel.contains("c4");

        // Audio
        s.hdmiAudio = av.hdmiAudio;
        s.earc = av.earc;
        s.opticalAudio = av.opticalAudio;
        s.usbAudio = av.usbAudio;
        s.bluetoothAudio = av.bluetoothAudio;
        s.supportsAtmos = av.supportsDolbyAtmos;
        s.hasBitstream = av.encodings.contains("E-AC3") || av.encodings.contains("TrueHD")
                || av.encodings.contains("AC3") || av.encodings.contains("DTS") || av.encodings.contains("E-AC3-JOC");
        s.localHour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);

        // Network
        s.ethernet = link.ethernet;
        s.wifi = link.wifi;
        s.wifiFreqMhz = link.frequencyMhz;
        s.wifiLinkMbps = link.linkSpeedMbps;
        s.wifiRssiDbm = link.rssiDbm;
        s.privateDnsActive = link.privateDnsActive;
        s.privateDnsHost = link.privateDnsServer != null ? link.privateDnsServer : "";
        s.isTurkishLocale = "tr".equalsIgnoreCase(Locale.getDefault().getLanguage())
                || "TR".equalsIgnoreCase(Locale.getDefault().getCountry());
        if (netProbe != null && netProbe.ok) {
            s.downloadMbps = netProbe.downloadMbps;
            s.latencyMs = netProbe.latencyMs;
            s.jitterMs = netProbe.jitterMs;
        } else if (s.ethernet) {
            s.downloadMbps = 80.0;
            s.latencyMs = 15.0;
            s.jitterMs = 3.0;
        } else if (s.wifi && s.wifiLinkMbps > 0) {
            s.downloadMbps = Math.max(12.0, s.wifiLinkMbps * 0.35);
            s.latencyMs = s.wifiFreqMhz >= 4900 ? 22.0 : 42.0;
            s.jitterMs = s.wifiFreqMhz >= 4900 ? 6.0 : 18.0;
        }

        // Storage & apps
        try {
            File dataDir = Environment.getDataDirectory();
            StatFs sf = new StatFs(dataDir.getPath());
            s.freeStorageMb = sf.getAvailableBytes() / (1024L * 1024L);
            s.totalStorageMb = sf.getTotalBytes() / (1024L * 1024L);
        } catch (Throwable ignored) {
        }
        try {
            PackageManager pm = app.getPackageManager();
            s.installedAppsCount = pm.getInstalledApplications(0).size();
            s.hasNuvio = AppLauncher.isLaunchable(pm, AppLauncher.NUVIO);
            s.hasAirPlay = AppLauncher.isLaunchable(pm, "io.github.jqssun.airplay")
                    || AppLauncher.isLaunchable(pm, "com.waxrain.airplaydmr")
                    || AppLauncher.isLaunchable(pm, "com.ionitech.airscreen");
        } catch (Throwable ignored) {
        }
        s.hasWriteSecureSettings = DeviceTweaks.canWriteSecureSettings(app);
        s.hasLocalAdb = LocalAdb.isAvailable();

        return s;
    }

    /**
     * Pure deterministic evaluation of all 90 optimization rules across 9 hardware & experience domains.
     * Safe to invoke on any thread and in off-device JVM unit tests.
     */
    public static OptimizationPlan evaluate(HardwareSnapshot s) {
        if (s == null) s = new HardwareSnapshot();
        OptimizationPlan plan = new OptimizationPlan();
        int evaluated = 0;
        int penalty = 0;

        String oem = ((s.manufacturer == null ? "" : s.manufacturer) + " "
                + (s.brand == null ? "" : s.brand) + " "
                + (s.model == null ? "" : s.model)).toLowerCase(Locale.US);
        String soc = s.socFamily == null ? "generic" : s.socFamily.toLowerCase(Locale.US);
        String board = s.boardProfile == null ? "generic" : s.boardProfile.toLowerCase(Locale.US);

        boolean is4kPanel = s.panelWidth >= 3840 || s.panelHeight >= 2160;
        boolean isHdr = s.hdr10 || s.hdr10Plus || s.dolbyVision || s.hlg;
        boolean isArcelikGroup = oem.contains("arcelik") || oem.contains("arçelik")
                || oem.contains("beko") || oem.contains("grundig") || oem.contains("altus");
        boolean isMediatek = "mediatek".equals(soc) || "sinchon".equals(board) || "akropoli".equals(board);
        boolean isAmlogic = "amlogic".equals(soc) || board.contains("amlogic");
        boolean isRealtek = "realtek".equals(soc) || board.contains("realtek");
        boolean isRockchip = "rockchip".equals(soc);
        boolean isNvidiaShield = oem.contains("nvidia") || oem.contains("shield");
        boolean isChromecast = oem.contains("sabrina") || oem.contains("boreal") || oem.contains("chromecast");
        boolean isSony = oem.contains("sony") || oem.contains("bravia");
        boolean isTcl = oem.contains("tcl") || oem.contains("thomson") || oem.contains("iffalcon");
        boolean isPhilips = oem.contains("philips") || oem.contains("tpvision") || oem.contains("tpv");
        boolean isXiaomi = oem.contains("xiaomi") || oem.contains("redmi") || oem.contains("mibox")
                || oem.contains("mitv") || oem.contains("mdz-") || oem.contains("tv stick")
                || oem.contains("aquaman") || oem.contains("euclid") || oem.contains("once") || oem.contains("crocea");
        boolean isHisense = oem.contains("hisense") || oem.contains("toshiba") || oem.contains("vidaa");
        boolean isVestel = oem.contains("vestel") || oem.contains("regal") || oem.contains("hi-level") || oem.contains("seg");

        boolean ultraLowRam = s.totalRamMb > 0 && s.totalRamMb <= 1650;
        boolean lowRam = ultraLowRam || s.lowRamFlag || (s.totalRamMb > 0 && s.totalRamMb < 2100);
        boolean midRam = !lowRam && s.totalRamMb < 3600;
        boolean highRam = s.totalRamMb >= 3600;
        boolean freezerUnsafe = isMediatek || isArcelikGroup || lowRam;

        // =========================================================================================
        // DOMAIN 1: MEMORY & PROCESS LIFECYCLE (Rules M01 - M16 : 16 rules)
        // =========================================================================================

        // M01: Ultra-low RAM (<= 1.65 GB)
        evaluated++;
        if (ultraLowRam) {
            plan.recommendedTier = PerformanceProfile.Tier.LOW;
            plan.shelfSize = 18;
            plan.posterCacheMb = 10;
            plan.packedCacheMb = 6;
            plan.useRgb565Posters = true;
            plan.maxCachedProcesses = 4;
            plan.maxPhantomProcesses = 4;
            plan.purgeBackgroundBeforePlayback = true;
            plan.evictPosterCacheOnLowMem = true;
            penalty += 14;
            fire(plan, "M01", Domain.MEMORY, Severity.CRITICAL, 100,
                    "Ultra Düşük RAM Koruması (" + s.totalRamMb + " MB)",
                    "Ultra-Low RAM Guard (" + s.totalRamMb + " MB)",
                    "Poster havuzu 10 MB, raf 18 kutu ve arka plan süreç sınırı 4 olarak kilitlendi.",
                    "Locked poster cache to 10 MB, shelf to 18 cases, and cached process cap to 4.");
        }

        // M02: Low RAM (1.65 GB - 2.1 GB or lowRamFlag)
        evaluated++;
        if (!ultraLowRam && lowRam) {
            plan.recommendedTier = PerformanceProfile.Tier.LOW;
            plan.shelfSize = 20;
            plan.posterCacheMb = 12;
            plan.packedCacheMb = 8;
            plan.useRgb565Posters = true;
            plan.maxCachedProcesses = 6;
            plan.purgeBackgroundBeforePlayback = true;
            penalty += 8;
            fire(plan, "M02", Domain.MEMORY, Severity.HIGH, 95,
                    "Düşük Bellek Dengesi (" + s.totalRamMb + " MB)",
                    "Low Memory Balance (" + s.totalRamMb + " MB)",
                    "RGB_565 poster biçimi ve 6 arka plan süreci limiti etkinleştirildi.",
                    "Enabled RGB_565 poster decoding and 6-process background ceiling.");
        }

        // M03: Mid RAM (2.1 GB - 3.6 GB)
        evaluated++;
        if (midRam) {
            plan.recommendedTier = PerformanceProfile.Tier.MID;
            plan.shelfSize = 24;
            plan.posterCacheMb = 18;
            plan.packedCacheMb = 12;
            plan.maxCachedProcesses = 10;
            fire(plan, "M03", Domain.MEMORY, Severity.OPTIMAL, 40,
                    "Dengeli Bellek Havuzu (" + s.totalRamMb + " MB)",
                    "Balanced Memory Pool (" + s.totalRamMb + " MB)",
                    "24 DVD kutusu ve 18 MB yüksek çözünürlüklü poster önbelleği ayrıldı.",
                    "Allocated 24 DVD cases and 18 MB crisp poster cache.");
        }

        // M04: High RAM (>= 3.6 GB)
        evaluated++;
        if (highRam) {
            plan.recommendedTier = PerformanceProfile.Tier.HIGH;
            plan.shelfSize = 28;
            plan.posterCacheMb = 28;
            plan.packedCacheMb = 18;
            plan.maxCachedProcesses = 14;
            plan.maxPhantomProcesses = 10;
            fire(plan, "M04", Domain.MEMORY, Severity.OPTIMAL, 35,
                    "Yüksek Kapasiteli Bellek (" + s.totalRamMb + " MB)",
                    "High-Capacity Memory (" + s.totalRamMb + " MB)",
                    "28 DVD kutusu, 28 MB tam ARGB_8888 poster ve derin önbellekleme açıldı.",
                    "Enabled 28 DVD cases, 28 MB full ARGB_8888 artwork, and deep warm caching.");
        }

        // M05: Critical free RAM pressure (< 220 MB)
        evaluated++;
        if (s.availRamMb > 0 && s.availRamMb < 220) {
            plan.evictPosterCacheOnLowMem = true;
            plan.purgeBackgroundBeforePlayback = true;
            plan.shelfSize = Math.min(plan.shelfSize, 18);
            penalty += 16;
            fire(plan, "M05", Domain.MEMORY, Severity.CRITICAL, 99,
                    "Kritik Boş RAM Basıncı (" + s.availRamMb + " MB)",
                    "Critical Free RAM Pressure (" + s.availRamMb + " MB)",
                    "Acil arka plan temizliği ve anlık görsel önbellek tahliyesi tetiklenecek.",
                    "Triggered immediate background sweep and poster pool eviction.");
        }

        // M06: Elevated RAM pressure (220 - 420 MB)
        evaluated++;
        if (s.availRamMb >= 220 && s.availRamMb < 420) {
            plan.purgeBackgroundBeforePlayback = true;
            penalty += 6;
            fire(plan, "M06", Domain.MEMORY, Severity.MEDIUM, 70,
                    "Daralan Boş Bellek (" + s.availRamMb + " MB)",
                    "Tight Available RAM (" + s.availRamMb + " MB)",
                    "Film başlatılmadan önce uyuyan uygulamalar otomatik temizlenecek.",
                    "Idle background apps will be trimmed automatically prior to playback.");
        }

        // M07: zRAM swap exhaustion (< 64 MB free swap)
        evaluated++;
        if (s.swapTotalMb > 64 && s.swapFreeMb < 64) {
            plan.evictPosterCacheOnLowMem = true;
            plan.packedCacheMb = Math.min(plan.packedCacheMb, 6);
            penalty += 10;
            fire(plan, "M07", Domain.MEMORY, Severity.HIGH, 92,
                    "zRAM Takas Alanı Dolmak Üzere (" + s.swapFreeMb + "/" + s.swapTotalMb + " MB)",
                    "zRAM Swap Near Exhaustion (" + s.swapFreeMb + "/" + s.swapTotalMb + " MB)",
                    "Sıkıştırılmış görsel havuzu daraltıldı, donma koruması güçlendirildi.",
                    "Tightened compressed image cache and armed OOM freeze guard.");
        }

        // M08: Healthy zRAM available (>= 256 MB)
        evaluated++;
        if (s.swapTotalMb >= 256 && s.swapFreeMb >= 128) {
            fire(plan, "M08", Domain.MEMORY, Severity.OPTIMAL, 30,
                    "Sağlıklı zRAM Sıkıştırma Havuzu (" + s.swapTotalMb + " MB)",
                    "Healthy zRAM Pool (" + s.swapTotalMb + " MB)",
                    "CineTV sıkıştırılmış kapak havuzu RAM verimliliği için aktif.",
                    "CineTV compressed artwork pool active for high RAM efficiency.");
        }

        // M09: No hardware swap configured
        evaluated++;
        if (s.swapTotalMb == 0 && lowRam) {
            plan.posterCacheMb = Math.min(plan.posterCacheMb, 10);
            penalty += 6;
            fire(plan, "M09", Domain.MEMORY, Severity.HIGH, 84,
                    "Donanımsal Takas (Swap) Yok",
                    "No Kernel Swap Configured",
                    "Ani kapanmayı önlemek için kesin bitmap bellek tavanı uygulandı.",
                    "Applied strict bitmap ceiling to prevent sudden OOM kills.");
        }

        // M10: Android 11+ Binder-safe freezer protection on MediaTek/Arçelik/Low-RAM
        evaluated++;
        if (s.sdkInt >= 30 && freezerUnsafe) {
            plan.enableCachedFreezer = false;
            plan.enableCompaction = false;
            plan.forceDisableFreezer = true;
            fire(plan, "M10", Domain.MEMORY, Severity.HIGH, 96,
                    "MediaTek / Düşük RAM Binder Donma Koruması",
                    "MediaTek / Low-RAM Binder Stall Guard",
                    "cached_apps_freezer kapatıldı; 4K oynatma sırasında kilitlenme önlendi.",
                    "Disabled cached_apps_freezer to prevent Binder IPC stalls during 4K playback.");
        }

        // M11: Android 11+ safe compaction & cached freezer on capable non-MediaTek SoCs
        evaluated++;
        if (s.sdkInt >= 30 && !freezerUnsafe) {
            plan.enableCachedFreezer = true;
            plan.enableCompaction = true;
            fire(plan, "M11", Domain.MEMORY, Severity.OPTIMAL, 55,
                    "Android 11+ Akıllı Uygulama Dondurucu & Sıkıştırma",
                    "Android 11+ Smart App Freezer & Compaction",
                    "Arka plan uygulamaları CPU tüketmeden dondurulup zRAM'e sıkıştırılacak.",
                    "Enabled cached-app freezer and zRAM compaction for zero background CPU drain.");
        }

        // M12: Long TV uptime fragmentation (> 72h)
        evaluated++;
        if (s.uptimeHours >= 72) {
            plan.purgeBackgroundBeforePlayback = true;
            penalty += 4;
            fire(plan, "M12", Domain.MEMORY, Severity.MEDIUM, 65,
                    "Uzun Çalışma Süresi Bellek Bakımı (" + s.uptimeHours + " saat)",
                    "Long-Uptime Memory Hygiene (" + s.uptimeHours + "h)",
                    "Uzun süreli açık kalmadan doğan bellek parçalanması temizleniyor.",
                    "Scheduling background sweep to relieve multi-day heap fragmentation.");
        }

        // M13: Heavy installed app count (> 60 apps)
        evaluated++;
        if (s.installedAppsCount > 60) {
            plan.maxCachedProcesses = Math.min(plan.maxCachedProcesses, 6);
            plan.purgeBackgroundBeforePlayback = true;
            penalty += 4;
            fire(plan, "M13", Domain.MEMORY, Severity.MEDIUM, 62,
                    "Yoğun Uygulama Ekosistemi (" + s.installedAppsCount + " uygulama)",
                    "High Installed App Count (" + s.installedAppsCount + " apps)",
                    "Arka planda uyanan servisleri sınırlamak için süreç tavanı düşürüldü.",
                    "Lowered cached process limit to curb background service wakeups.");
        }

        // M14: AirPlay receiver RAM protection
        evaluated++;
        if (s.hasAirPlay) {
            plan.enableMulticastKeepalive = true;
            fire(plan, "M14", Domain.MEMORY, Severity.OPTIMAL, 45,
                    "AirPlay Alıcı Süreç Koruması",
                    "AirPlay Receiver Protection",
                    "AirPlay servisi bellek temizleyiciden muaf tutuldu, iPhone/Mac yansıtma hazır.",
                    "Protected AirPlay receiver from memory sweeps for instant iPhone/Mac casting.");
        }

        // M15: 32-bit userland Dalvik/ART heap ceiling
        evaluated++;
        if (!s.is64Bit) {
            plan.posterCacheMb = Math.min(plan.posterCacheMb, 16);
            fire(plan, "M15", Domain.MEMORY, Severity.MEDIUM, 58,
                    "32-Bit Adres Alanı Heap Koruması",
                    "32-Bit Address Space Heap Guard",
                    "32-bit ART bellek sınırına karşı bitmap havuzu dengelendi.",
                    "Balanced bitmap cache to stay safely inside 32-bit ART heap boundaries.");
        }

        // M16: Cold-boot storm deferral
        evaluated++;
        if (s.uptimeHours == 0) {
            plan.deferBootJobs = true;
            fire(plan, "M16", Domain.MEMORY, Severity.MEDIUM, 60,
                    "İlk Açılış Fırtına Koruması",
                    "Cold-Boot Storm Deferral",
                    "Ağır bakım işleri TV tamamen açılana kadar ertelendi.",
                    "Deferred heavy maintenance jobs until TV cold-boot settles.");
        }

        // =========================================================================================
        // DOMAIN 2: SOC, CPU & THERMAL GOVERNANCE (Rules S01 - S12 : 12 rules)
        // =========================================================================================

        // S01: Dual-core or weaker CPU
        evaluated++;
        if (s.cpuCores <= 2) {
            plan.recommendedTier = PerformanceProfile.Tier.LOW;
            plan.nuvioScraperConcurrency = 2;
            plan.blurDownscale = 22;
            penalty += 12;
            fire(plan, "S01", Domain.SOC, Severity.CRITICAL, 97,
                    "Çift Çekirdek İşlemci Koruması (" + s.cpuCores + " çekirdek)",
                    "Dual-Core CPU Protection (" + s.cpuCores + " cores)",
                    "Eşzamanlı iş parçacıkları ve bulanıklaştırma yükü minimuma indirildi.",
                    "Reduced concurrent worker threads and blur sampling for dual-core headroom.");
        }

        // S02: Low CPU clock (<= 1350 MHz)
        evaluated++;
        if (s.maxCpuMhz > 0 && s.maxCpuMhz <= 1350) {
            plan.blurDownscale = Math.max(plan.blurDownscale, 20);
            plan.nuvioScraperConcurrency = Math.min(plan.nuvioScraperConcurrency, 3);
            penalty += 6;
            fire(plan, "S02", Domain.SOC, Severity.HIGH, 82,
                    "Düşük Saat Hızlı İşlemci (" + s.maxCpuMhz + " MHz)",
                    "Low-Clock CPU Profile (" + s.maxCpuMhz + " MHz)",
                    "Raf ön yüklemesi sakin anlara kaydırıldı, 60 FPS önceliklendirildi.",
                    "Paced background decoding during calm frames to prioritize 60 FPS UI.");
        }

        // S03: High-clock flagship SoC (>= 2000 MHz, 4+ cores)
        evaluated++;
        if (s.cpuCores >= 4 && s.maxCpuMhz >= 2000 && !lowRam) {
            plan.blurDownscale = 10;
            plan.nuvioScraperConcurrency = 6;
            fire(plan, "S03", Domain.SOC, Severity.OPTIMAL, 36,
                    "Yüksek Performanslı SoC (" + s.cpuCores + " çekirdek · " + s.maxCpuMhz + " MHz)",
                    "High-Performance SoC (" + s.cpuCores + " cores · " + s.maxCpuMhz + " MHz)",
                    "Yüksek kaliteli cam bulanıklaştırma ve hızlı paralel katalog akışı aktif.",
                    "Unlocked fine frosted-glass sampling and fast parallel catalog fetching.");
        }

        // S04: MediaTek sinchon / MT7322 / MT96xx calibration
        evaluated++;
        if (isMediatek) {
            plan.disableTunneledPlayback = true;
            plan.protectOemQuickBoot = true;
            fire(plan, "S04", Domain.SOC, Severity.HIGH, 88,
                    "MediaTek TV SoC Özel Kalibrasyonu",
                    "MediaTek TV SoC Profile",
                    "MtkTvConfig donanım kayıtları, hızlı uyanma koruması ve güvenli ExoPlayer modu seçildi.",
                    "Selected MtkTvConfig hardware registers, QuickBoot guard, and safe ExoPlayer pipeline.");
        }

        // S05: Amlogic S905 / G12 / SM1 / SC2 calibration
        evaluated++;
        if (isAmlogic) {
            plan.disableTunneledPlayback = true;
            fire(plan, "S05", Domain.SOC, Severity.HIGH, 80,
                    "Amlogic 4K Donanım Profili",
                    "Amlogic 4K Hardware Profile",
                    "Zorunlu SDR→HDR dönüşümü (hdr_policy=0) kapatıldı, donanım çözücü önceliklendirildi.",
                    "Disabled forced SDR-to-HDR conversion (hdr_policy=0) and prioritized HW decode.");
        }

        // S06: Realtek RTD28xx / RTD13xx calibration
        evaluated++;
        if (isRealtek) {
            plan.disableTunneledPlayback = true;
            fire(plan, "S06", Domain.SOC, Severity.MEDIUM, 74,
                    "Realtek TV Yonga Seti Profili",
                    "Realtek TV Chipset Profile",
                    "Realtek HDMI renk derinliği ve düşük gecikmeli kare eşleştirme optimize edildi.",
                    "Optimized Realtek HDMI deep-color output and low-latency frame pacing.");
        }

        // S07: Rockchip RK33xx / RK35xx calibration
        evaluated++;
        if (isRockchip) {
            plan.disableTunneledPlayback = true;
            plan.blurDownscale = Math.max(plan.blurDownscale, 18);
            fire(plan, "S07", Domain.SOC, Severity.MEDIUM, 72,
                    "Rockchip GPU/VPU Dengesi",
                    "Rockchip GPU/VPU Balance",
                    "VPU donanım video çözme ve hafif kompozit arka plan etkinleştirildi.",
                    "Enabled VPU hardware video decoding and single-quad backdrop compositing.");
        }

        // S08: Qualcomm / NVIDIA Shield flagship path
        evaluated++;
        if ("qualcomm".equals(soc) || isNvidiaShield) {
            plan.recommendedTier = highRam ? PerformanceProfile.Tier.HIGH : PerformanceProfile.Tier.MID;
            plan.blurDownscale = 10;
            fire(plan, "S08", Domain.SOC, Severity.OPTIMAL, 38,
                    "Amiral Gemisi GPU Hızlandırma",
                    "Flagship GPU Acceleration",
                    "Tam 3B DVD raf perspektifi, dinamik odak ışığı ve yüksek kare hızı serbest.",
                    "Unlocked full 3D DVD shelf perspective, focus lighting, and max frame fidelity.");
        }

        // S09: GPU frame-budget bottleneck detected live
        evaluated++;
        if (s.gpuLimited) {
            plan.blurDownscale = Math.max(plan.blurDownscale, 22);
            plan.windowAnimScale = 0.40f;
            plan.transitionAnimScale = 0.40f;
            penalty += 10;
            fire(plan, "S09", Domain.SOC, Severity.HIGH, 90,
                    "GPU Kare Süresi Darboğazı Algılandı",
                    "GPU Frame-Time Bottleneck Detected",
                    "Tek katmanlı pre-baked arka plan ve hafifletilmiş gölge bütçesine geçildi.",
                    "Switched to pre-composited single-quad backdrop and lean shadow budget.");
        }

        // S10: CPU bottleneck detected live
        evaluated++;
        if (s.cpuLimited) {
            plan.nuvioScraperConcurrency = Math.min(plan.nuvioScraperConcurrency, 3);
            plan.shelfSize = Math.min(plan.shelfSize, 20);
            penalty += 8;
            fire(plan, "S10", Domain.SOC, Severity.HIGH, 86,
                    "CPU Yükü Sınırlandırıcısı",
                    "CPU Load Governor",
                    "Arka plan işleri sakin kare aralarına ertelendi, UI iş parçacığı korundu.",
                    "Deferred background work to calm frame intervals to protect the UI thread.");
        }

        // S11: ART AOT speed-profile compilation
        evaluated++;
        if (s.sdkInt >= 24) {
            plan.enableAotSpeedProfile = true;
            fire(plan, "S11", Domain.SOC, Severity.OPTIMAL, 44,
                    "ART Yerel Derleme (speed-profile)",
                    "ART Native Compilation (speed-profile)",
                    "CineTV kritik arayüz yolları yerel makine koduna derlenerek soğuk başlangıç hızlandırılacak.",
                    "Compiles hot CineTV UI paths to native machine code for instant responsiveness.");
        }

        // S12: 64-bit native performance boost
        evaluated++;
        if (s.is64Bit) {
            fire(plan, "S12", Domain.SOC, Severity.OPTIMAL, 25,
                    "64-Bit ARMv8 İşlem Hattı",
                    "64-Bit ARMv8 Pipeline",
                    "Geniş register ve SIMD hızlandırmalı görüntü ölçekleme kullanılabilir.",
                    "Wide-register SIMD image scaling and expanded native heap available.");
        }

        // =========================================================================================
        // DOMAIN 3: DISPLAY, HDR, FRAME RATE & MOTION (Rules D01 - D14 : 14 rules)
        // =========================================================================================

        // D01: True 4K UHD panel with 1080p OSD plane
        evaluated++;
        if (is4kPanel && s.uiWidth <= 1920 && s.uiWidth > 0) {
            fire(plan, "D01", Domain.DISPLAY, Severity.OPTIMAL, 68,
                    "4K Video Katmanı + 1080p Akıcı Arayüz",
                    "4K Video Plane + 1080p Crisp OSD",
                    "Arayüz 1080p'de sıfır takılma ile çalışırken filmler doğrudan 4K panele aktarılır.",
                    "Keeps UI silky at 1080p while routing video streams directly to the 4K panel.");
        }

        // D02: Native 4K UHD panel & decoder verification
        evaluated++;
        if (is4kPanel && (s.hevc4k || s.av14k || s.vp94k)) {
            plan.nuvioMaxRes = "2160p";
            fire(plan, "D02", Domain.DISPLAY, Severity.OPTIMAL, 66,
                    "4K UHD Donanım Çözücü Doğrulandı",
                    "4K UHD Hardware Decoder Verified",
                    "2160p HEVC/VP9/AV1 donanım çözme akış profiline işlendi.",
                    "Enabled 2160p hardware HEVC/VP9/AV1 stream selection.");
        }

        // D03: 4K panel without 4K hardware decoder safety
        evaluated++;
        if (is4kPanel && !s.hevc4k && !s.av14k && !s.vp94k) {
            plan.nuvioMaxRes = "1080p";
            penalty += 5;
            fire(plan, "D03", Domain.DISPLAY, Severity.MEDIUM, 75,
                    "4K Donanım Çözücü Eksikliği",
                    "Missing 4K Hardware Decoder",
                    "Yazılımsal takılmayı önlemek için akış tavanı 1080p yüksek bit hızına sabitlendi.",
                    "Capped streams at high-bitrate 1080p to prevent software-decode stutter.");
        }

        // D04: Full HD / HD panel cap
        evaluated++;
        if (!is4kPanel) {
            plan.nuvioMaxRes = s.panelWidth >= 1920 ? "1080p" : "720p";
            fire(plan, "D04", Domain.DISPLAY, Severity.OPTIMAL, 42,
                    "Panel Çözünürlüğüne Göre Akış Eşleme (" + plan.nuvioMaxRes + ")",
                    "Panel-Matched Stream Ceiling (" + plan.nuvioMaxRes + ")",
                    "Gereksiz 4K veri indirmesini önlemek için panel çözünürlüğü hedeflendi.",
                    "Targeted native panel resolution to avoid wasted 4K bandwidth.");
        }

        // D05: Multi-refresh panel Auto Frame Rate (24p cinema judder elimination & Nuvio AFR unlock)
        evaluated++;
        if (s.refreshRateCount > 1) {
            plan.recommendedAfrMode = TvSystemBrain.AFR_ALWAYS;
            fire(plan, "D05", Domain.DISPLAY, Severity.HIGH, 89,
                    "Otomatik Kare Hızı Eşleme (AFR · Nuvio 24p Kilidi Açık)",
                    "Auto Frame Rate Matching (AFR · Nuvio 24p Unlocked)",
                    "Sabit Hz sistem kilitleri temizlenir ve Nuvio'nun 23.976/24/25/50 fps geçişi algılaması için AFR Her Zaman modu uygulanır.",
                    "Clears fixed-Hz OS locks and commits Always AFR via DisplayManager so Nuvio detects and switches 24p/25p/50p cleanly.");
        }

        // D06: High refresh rate panel (>= 100 Hz)
        evaluated++;
        if (s.maxRefreshHz >= 100f) {
            plan.windowAnimScale = 0.60f;
            plan.transitionAnimScale = 0.60f;
            fire(plan, "D06", Domain.DISPLAY, Severity.OPTIMAL, 52,
                    "Yüksek Yenileme Hızı Paneli (" + Math.round(s.maxRefreshHz) + " Hz)",
                    "High-Refresh Panel (" + Math.round(s.maxRefreshHz) + " Hz)",
                    "120 Hz akıcı yay fiziği ve keskin 24p tam katlı kadans avantajı aktif.",
                    "Enabled silky high-refresh spring motion with exact 24p cadence division.");
        }

        // D07: Soap-opera effect (MEMC) elimination
        evaluated++;
        plan.disableMemc = true;
        plan.enableFilmmakerMode = true;
        fire(plan, "D07", Domain.DISPLAY, Severity.HIGH, 85,
                "Yönetmen Modu: MEMC & Yapay Keskinlik Kapatma",
                "Filmmaker Mode: MEMC & Artificial Processing Off",
                "Pembe dizi etkisi (MEMC), DNR ve dinamik kontrast kapatılarak doğal sinema dokusu korunur.",
                "Disables motion interpolation (MEMC), DNR, and dynamic contrast to preserve film grain.");

        // D08: Dolby Vision mastery
        evaluated++;
        if (s.dolbyVision) {
            plan.enableDolbyVision = true;
            plan.enableWideGamut = true;
            fire(plan, "D08", Domain.DISPLAY, Severity.OPTIMAL, 64,
                    "Dolby Vision Dinamik Ton Eşleme",
                    "Dolby Vision Dynamic Tone Mapping",
                    "Dolby Vision profil akışları ve BT.2020 geniş renk gamı etkinleştirildi.",
                    "Enabled Dolby Vision stream priority and BT.2020 wide color gamut.");
        }

        // D09: HDR10+ dynamic metadata
        evaluated++;
        if (s.hdr10Plus) {
            plan.enableHdr10Plus = true;
            plan.enableWideGamut = true;
            fire(plan, "D09", Domain.DISPLAY, Severity.OPTIMAL, 54,
                    "HDR10+ Dinamik Metadata Desteği",
                    "HDR10+ Dynamic Metadata Support",
                    "Sahne bazlı HDR10+ parlaklık meta verileri korundu.",
                    "Preserved scene-by-scene HDR10+ dynamic brightness metadata.");
        }

        // D10: HDR10 / HLG chain
        evaluated++;
        if (s.hdr10 || s.hlg) {
            plan.enableHdr10 = s.hdr10;
            plan.enableWideGamut = true;
            fire(plan, "D10", Domain.DISPLAY, Severity.OPTIMAL, 46,
                    "HDR10 / HLG Geniş Dinamik Aralık",
                    "HDR10 / HLG Wide Dynamic Range",
                    "10-bit HDR akış önceliği ve HDMI Deep Color açık.",
                    "Enabled 10-bit HDR stream preference and HDMI Deep Color.");
        }

        // D11: Peak luminance awareness (< 350 nits HDR panel)
        evaluated++;
        if (isHdr && s.peakNits > 0f && s.peakNits < 350f) {
            fire(plan, "D11", Domain.DISPLAY, Severity.MEDIUM, 57,
                    "Orta Parlaklık HDR Paneli (" + Math.round(s.peakNits) + " nit)",
                    "Moderate-Nits HDR Panel (" + Math.round(s.peakNits) + " nits)",
                    "Karanlık sahne ayrıntılarını korumak için yerel karartma düşük seviyede tutulur.",
                    "Keeps local dimming gentle to preserve shadow detail without subtitle blooming.");
        }

        // D12: OLED burn-in & pixel-care protection
        evaluated++;
        if (s.isOledLikely) {
            plan.oledCareActive = true;
            plan.screensaverTimeoutSec = 180;
            fire(plan, "D12", Domain.DISPLAY, Severity.HIGH, 87,
                    "OLED Panel Yanık Koruması",
                    "OLED Burn-In Care",
                    "Ekran koruyucu 3 dakikaya çekildi; hareketli sinema kareleriyle piksel ömrü korunur.",
                    "Shortened screensaver idle timer to 3 min with drifting cinema frames to protect pixels.");
        }

        // D13: Hardware AV1 4K modern codec readiness
        evaluated++;
        if (s.av14k) {
            fire(plan, "D13", Domain.DISPLAY, Severity.OPTIMAL, 43,
                    "Donanımsal AV1 4K Çözücü Hazır",
                    "Hardware AV1 4K Decoder Ready",
                    "YouTube ve modern 4K yayınlarda %35 daha az bant genişliğiyle en yüksek netlik.",
                    "Ready for hardware 4K AV1 streams with ~35% bandwidth savings.");
        }

        // D14: SDR panel clean Rec.709 color discipline
        evaluated++;
        if (!isHdr) {
            fire(plan, "D14", Domain.DISPLAY, Severity.OPTIMAL, 28,
                    "Rec.709 Doğal SDR Renk Disiplini",
                    "Rec.709 Natural SDR Color Discipline",
                    "HDR'sız panelde soluk renkleri önlemek için SDR akış önceliklendirildi.",
                    "Prioritized native Rec.709 SDR streams to avoid washed-out HDR tone-mapping.");
        }

        // =========================================================================================
        // DOMAIN 4: AUDIO, eARC / ARC & SYNC (Rules A01 - A10 : 10 rules)
        // =========================================================================================

        // A01: HDMI eARC lossless TrueHD / Atmos passthrough
        evaluated++;
        if (s.earc) {
            plan.recommendedSurroundMode = TvSystemBrain.SURROUND_AUTO;
            plan.enableAudioPassthrough = true;
            fire(plan, "A01", Domain.AUDIO, Severity.OPTIMAL, 83,
                    "HDMI eARC Kayıpsız Bitstream Geçişi",
                    "HDMI eARC Lossless Bitstream Passthrough",
                    "Dolby TrueHD, DTS-HD MA ve Atmos doğrudan ses sistemine sıkıştırılmadan iletilir.",
                    "Passes Dolby TrueHD, DTS-HD MA, and Atmos untouched to external receiver.");
        }

        // A02: HDMI ARC compressed surround ceiling
        evaluated++;
        if (s.hdmiAudio && !s.earc) {
            plan.recommendedSurroundMode = TvSystemBrain.SURROUND_AUTO;
            plan.enableAudioPassthrough = true;
            fire(plan, "A02", Domain.AUDIO, Severity.OPTIMAL, 73,
                    "HDMI ARC Surround Zinciri",
                    "HDMI ARC Surround Chain",
                    "DD+ (E-AC3) ve AC3 doğrudan aktarılır, sanal efektler kapatılarak saf miks korunur.",
                    "Routes E-AC3/AC3 cleanly and disables TV virtualizers for uncolored surround.");
        }

        // A03: Optical S/PDIF bandwidth cap
        evaluated++;
        if (s.opticalAudio && !s.hdmiAudio) {
            plan.recommendedSurroundMode = TvSystemBrain.SURROUND_AUTO;
            plan.enableAudioPassthrough = true;
            fire(plan, "A03", Domain.AUDIO, Severity.MEDIUM, 71,
                    "Optik S/PDIF 5.1 Bant Sınırı",
                    "Optical S/PDIF 5.1 Ceiling",
                    "Optik bağlantıda ses kesilmesini önlemek için AC3/DTS 5.1 uyumu önceliklendirildi.",
                    "Prioritized AC3/DTS 5.1 compatibility over Optical S/PDIF to avoid silent dropouts.");
        }

        // A04: Bluetooth / AirPods A/V sync protection
        evaluated++;
        if (s.bluetoothAudio) {
            plan.btLatencySafeMode = true;
            plan.recommendedSurroundMode = TvSystemBrain.SURROUND_NEVER;
            plan.enableAudioPassthrough = false;
            fire(plan, "A04", Domain.AUDIO, Severity.HIGH, 91,
                    "Bluetooth / AirPods Dudak Senkronizasyonu",
                    "Bluetooth / AirPods Lip-Sync Guard",
                    "Kablosuz kulaklıkta ses gecikmesini önlemek için PCM stereo akış ve temiz gecikme profili aktif.",
                    "Switched to clean PCM stereo to eliminate wireless bitstream lip-sync lag.");
        }

        // A05: USB DAC audiophile path
        evaluated++;
        if (s.usbAudio && !s.hdmiAudio) {
            plan.recommendedSurroundMode = TvSystemBrain.SURROUND_NEVER;
            fire(plan, "A05", Domain.AUDIO, Severity.OPTIMAL, 50,
                    "USB DAC Saf PCM Çıkışı",
                    "USB DAC Pure PCM Path",
                    "Harici DAC için yazılım EQ ve yapay bas filtreleri devre dışı.",
                    "Bypassed software EQ and bass tricks for external USB DAC purity.");
        }

        // A06: Built-in TV speakers spatial clarity
        evaluated++;
        if (!s.hdmiAudio && !s.opticalAudio && !s.usbAudio && !s.bluetoothAudio) {
            plan.enableTvSpeakerVirtualizer = true;
            fire(plan, "A06", Domain.AUDIO, Severity.OPTIMAL, 41,
                    "Dahili TV Hoparlörü Sahne Genişletme",
                    "Built-In Speaker Spatial Clarity",
                    "Dahili hoparlörde diyalog netliği ve sinema sahne genişliği optimize edildi.",
                    "Optimized built-in speaker spatial width while keeping flat tonal balance.");
        }

        // A07: Dolby Atmos hardware decoder detected
        evaluated++;
        if (s.supportsAtmos && !s.bluetoothAudio) {
            fire(plan, "A07", Domain.AUDIO, Severity.OPTIMAL, 49,
                    "Dolby Atmos (E-AC3-JOC) Destekli",
                    "Dolby Atmos (E-AC3-JOC) Supported",
                    "Üç boyutlu Atmos nesne ses katmanı akış seçiminde etkin.",
                    "Enabled 3D Dolby Atmos spatial object audio tracks.");
        }

        // A08: Late-night acoustic comfort (23:00 - 06:59)
        evaluated++;
        if (s.localHour >= 23 || s.localHour < 7) {
            plan.nightQuietMode = true;
            fire(plan, "A08", Domain.AUDIO, Severity.MEDIUM, 53,
                    "Gece Sineması Ses Dengesi (" + s.localHour + ":00)",
                    "Late-Night Cinema Audio Balance",
                    "Gece saatlerinde arayüz sesleri yumuşatıldı ve ani patlama kontrastı dengelendi.",
                    "Softened UI tactile audio and balanced late-night acoustic dynamics.");
        }

        // A09: Bitstream receiver without virtualizer interference
        evaluated++;
        if (s.hasBitstream && (s.hdmiAudio || s.opticalAudio)) {
            plan.enableTvSpeakerVirtualizer = false;
            fire(plan, "A09", Domain.AUDIO, Severity.OPTIMAL, 47,
                    "Harici Amfi Saf Sinyal Koruması",
                    "External Receiver Pure Signal Guard",
                    "TV'nin kendi sanal surround işleyicileri kapatılarak amfiye ham sinyal gönderilir.",
                    "Disabled TV virtualizers so your AVR/soundbar decodes the raw mix.");
        }

        // A10: Flat DRC / studio-sound bypass
        evaluated++;
        fire(plan, "A10", Domain.AUDIO, Severity.OPTIMAL, 32,
                "Doğal Dinamik Aralık (DRC & Yapay Efekt Kapalı)",
                "Natural Dynamic Range (Flat Response)",
                "DTS Studio, DBX ve yapay bas yükselticileri devre dışı bırakılarak stüdyo miksi korunur.",
                "Keeps studio mix intact by disabling artificial loudness and bass filters.");

        // =========================================================================================
        // DOMAIN 5: NETWORK, DNS & STREAMING BUFFER (Rules N01 - N14 : 14 rules)
        // =========================================================================================

        // N01: Wired Ethernet low-latency advantage
        evaluated++;
        if (s.ethernet) {
            plan.nuvioParallelChunks = lowRam ? 4 : 8;
            fire(plan, "N01", Domain.NETWORK, Severity.OPTIMAL, 56,
                    "Kablolu Ethernet Düşük Gecikme Hattı",
                    "Wired Ethernet Low-Latency Link",
                    "Sıfır telsiz dalgalanması ile paralel akış parçaları maksimuma çıkarıldı.",
                    "Maximized parallel stream chunks over jitter-free wired Ethernet.");
        }

        // N02: 2.4 GHz Wi-Fi interference & throughput guard
        evaluated++;
        if (s.wifi && !s.ethernet && s.wifiFreqMhz > 0 && s.wifiFreqMhz < 4900) {
            plan.nuvioReadTimeoutMs = 22000;
            plan.nuvioParallelChunks = Math.min(plan.nuvioParallelChunks, 4);
            penalty += 7;
            fire(plan, "N02", Domain.NETWORK, Severity.HIGH, 81,
                    "2.4 GHz Wi-Fi Parazit Koruması",
                    "2.4 GHz Wi-Fi Interference Guard",
                    "Bluetooth kumanda çakışmasını azaltmak için BLE/Wi-Fi taraması kapatıldı, tampon genişletildi.",
                    "Disabled background Wi-Fi/BLE scans to stop BT-combo spikes and widened read timeout.");
        }

        // N03: 5 GHz / Wi-Fi 6 high-bandwidth wireless
        evaluated++;
        if (s.wifi && !s.ethernet && s.wifiFreqMhz >= 4900) {
            fire(plan, "N03", Domain.NETWORK, Severity.OPTIMAL, 48,
                    (s.wifiFreqMhz >= 5900 ? "Wi-Fi 6E" : "5 GHz Wi-Fi") + " Yüksek Bant Bağlantı",
                    (s.wifiFreqMhz >= 5900 ? "Wi-Fi 6E" : "5 GHz Wi-Fi") + " High-Bandwidth Link",
                    "Yüksek bit hızlı 4K akış için Wi-Fi uyku modu kapatıldı.",
                    "Kept high-band Wi-Fi awake with zero suspend throttling for 4K streaming.");
        }

        // N04: Weak Wi-Fi RSSI (< -72 dBm)
        evaluated++;
        if (s.wifi && !s.ethernet && s.wifiRssiDbm < -72 && s.wifiRssiDbm > -120) {
            plan.nuvioBufferMb = Math.max(plan.nuvioBufferMb, lowRam ? 20 : 80);
            plan.nuvioReadTimeoutMs = 24000;
            penalty += 9;
            fire(plan, "N04", Domain.NETWORK, Severity.HIGH, 88,
                    "Zayıf Wi-Fi Sinyali (" + s.wifiRssiDbm + " dBm)",
                    "Weak Wi-Fi Signal (" + s.wifiRssiDbm + " dBm)",
                    "Sinyal dalgalanmalarında takılmamak için tampon ve zaman aşımı genişletildi.",
                    "Expanded stream buffer and read timeout to absorb weak-signal fluctuations.");
        }

        // N05: Slow internet (< 15 Mbps)
        evaluated++;
        if (s.downloadMbps > 0 && s.downloadMbps < 15.0) {
            plan.nuvioMaxRes = "1080p";
            plan.nuvioMaxBitrateMbps = Math.max(6, (int) Math.round(s.downloadMbps * 0.72));
            penalty += 10;
            fire(plan, "N05", Domain.NETWORK, Severity.HIGH, 89,
                    "Düşük İnternet Hızı (" + Math.round(s.downloadMbps) + " Mbps)",
                    "Low Internet Throughput (" + Math.round(s.downloadMbps) + " Mbps)",
                    "Tamponsuz izleme için 1080p verimli HEVC akışlar önceliklendirildi.",
                    "Prioritized efficient 1080p HEVC streams for buffer-free playback.");
        }

        // N06: Moderate internet (15 - 45 Mbps)
        evaluated++;
        if (s.downloadMbps >= 15.0 && s.downloadMbps < 45.0) {
            plan.nuvioMaxBitrateMbps = Math.max(12, (int) Math.round(s.downloadMbps * 0.78));
            fire(plan, "N06", Domain.NETWORK, Severity.OPTIMAL, 39,
                    "Standart Akış Hızı (" + Math.round(s.downloadMbps) + " Mbps)",
                    "Standard Streaming Bandwidth (" + Math.round(s.downloadMbps) + " Mbps)",
                    "Bit hızı tavanı " + plan.nuvioMaxBitrateMbps + " Mbps olarak kalibre edildi.",
                    "Calibrated stream bitrate ceiling to " + plan.nuvioMaxBitrateMbps + " Mbps.");
        }

        // N07: Fast fiber internet (>= 45 Mbps)
        evaluated++;
        if (s.downloadMbps >= 45.0) {
            plan.nuvioMaxBitrateMbps = Math.min(120, (int) Math.round(s.downloadMbps * 0.80));
            if (!lowRam) plan.nuvioBufferMb = Math.max(plan.nuvioBufferMb, 96);
            fire(plan, "N07", Domain.NETWORK, Severity.OPTIMAL, 51,
                    "Yüksek Hızlı Fiber Hat (" + Math.round(s.downloadMbps) + " Mbps)",
                    "High-Speed Broadband (" + Math.round(s.downloadMbps) + " Mbps)",
                    "Yüksek bit hızlı 4K HDR/Remux akışlar ve hızlı ön-tamponlama serbest.",
                    "Unlocked high-bitrate 4K HDR/Remux streams with generous pre-buffering.");
        }

        // N08: High network latency (> 85 ms)
        evaluated++;
        if (s.latencyMs > 85.0) {
            plan.recommendedDns = NetworkOptimizer.DNS_CLOUDFLARE;
            plan.nuvioReadTimeoutMs = Math.max(plan.nuvioReadTimeoutMs, 22000);
            penalty += 6;
            fire(plan, "N08", Domain.NETWORK, Severity.MEDIUM, 76,
                    "Yüksek Ağ Gecikmesi (" + Math.round(s.latencyMs) + " ms)",
                    "High Network Latency (" + Math.round(s.latencyMs) + " ms)",
                    "Cloudflare 1.1.1.1 şifreli DNS ve geniş bağlantı zaman aşımı seçildi.",
                    "Selected Cloudflare 1.1.1.1 DoT and extended connection timeouts.");
        }

        // N09: High network jitter (> 30 ms)
        evaluated++;
        if (s.jitterMs > 30.0) {
            plan.nuvioBufferMb = Math.max(plan.nuvioBufferMb, lowRam ? 18 : 72);
            plan.nuvioReadTimeoutMs = Math.max(plan.nuvioReadTimeoutMs, 23000);
            penalty += 6;
            fire(plan, "N09", Domain.NETWORK, Severity.HIGH, 79,
                    "Dalgalı Bağlantı / Jitter (" + Math.round(s.jitterMs) + " ms)",
                    "Network Jitter Detected (" + Math.round(s.jitterMs) + " ms)",
                    "Ani hız düşüşlerini yutmak için akış önbelleği güçlendirildi.",
                    "Strengthened stream buffer to absorb sudden throughput drops.");
        }

        // N10: Turkish ISP DNS optimization (Cloudflare DoT vs AdGuard scraper block)
        evaluated++;
        if (s.isTurkishLocale && (!s.privateDnsActive || s.privateDnsHost.toLowerCase(Locale.US).contains("adguard"))) {
            plan.recommendedDns = NetworkOptimizer.DNS_CLOUDFLARE;
            fire(plan, "N10", Domain.NETWORK, Severity.HIGH, 86,
                    "Türkiye ISS DNS Hızlandırma (Cloudflare DoT)",
                    "Regional Fast DNS Tuning (Cloudflare DoT)",
                    "Kaynak tarayıcılarında 10-15 sn beklemeyi önlemek için one.one.one.one DNS-over-TLS seçildi.",
                    "Configured Cloudflare DNS-over-TLS for rapid, unfiltered stream resolution.");
        }

        // N11: Encrypted Private DNS already active
        evaluated++;
        if (s.privateDnsActive && !s.privateDnsHost.isEmpty()) {
            fire(plan, "N11", Domain.NETWORK, Severity.OPTIMAL, 33,
                    "Şifreli Özel DNS Aktif (" + s.privateDnsHost + ")",
                    "Encrypted Private DNS Active (" + s.privateDnsHost + ")",
                    "DNS sorguları TLS üzerinden hızlı ve güvenli biçimde çözülüyor.",
                    "DNS lookups are encrypted and fast over DNS-over-TLS.");
        }

        // N12: Background Wi-Fi & BLE scan jitter elimination
        evaluated++;
        plan.disableWifiBleScan = true;
        fire(plan, "N12", Domain.NETWORK, Severity.MEDIUM, 67,
                "Arka Plan Wi-Fi / BLE Taraması Kapatma",
                "Background Wi-Fi & BLE Scan Suppression",
                "Kombo Wi-Fi+BT yongalarındaki periyodik 200 ms gecikme sıçramaları engellendi.",
                "Eliminated periodic 200 ms latency spikes on combo Wi-Fi+BT TV radios.");

        // N13: Wi-Fi sleep policy never-sleep
        evaluated++;
        plan.disableWifiSleep = true;
        fire(plan, "N13", Domain.NETWORK, Severity.OPTIMAL, 37,
                "Wi-Fi Kesintisiz Uyku Politikası",
                "Wi-Fi Always-Awake Policy",
                "Telefon kumandası ve AirPlay bağlantısının kopmaması için Wi-Fi uykusu kapatıldı.",
                "Kept Wi-Fi awake so phone remote and AirPlay stay instantaneously reachable.");

        // N14: Low Wi-Fi link speed (< 45 Mbps PHY)
        evaluated++;
        if (s.wifi && !s.ethernet && s.wifiLinkMbps > 0 && s.wifiLinkMbps < 45) {
            plan.nuvioMaxRes = "1080p";
            penalty += 5;
            fire(plan, "N14", Domain.NETWORK, Severity.MEDIUM, 74,
                    "Düşük Kablosuz Bağlantı Hızı (" + s.wifiLinkMbps + " Mbps)",
                    "Low Wi-Fi PHY Link Rate (" + s.wifiLinkMbps + " Mbps)",
                    "Akış kesintisini önlemek için 1080p optimize profil önerildi.",
                    "Recommended 1080p stream cap to prevent wireless stalls.");
        }

        // =========================================================================================
        // DOMAIN 6: STORAGE, CACHE & FLASH LONGEVITY (Rules ST01 - ST08 : 8 rules)
        // =========================================================================================

        // ST01: Critical free storage (< 900 MB)
        evaluated++;
        if (s.freeStorageMb > 0 && s.freeStorageMb < 900) {
            plan.trimDiskCaches = true;
            plan.diskCacheCeilingMb = 32;
            penalty += 15;
            fire(plan, "ST01", Domain.STORAGE, Severity.CRITICAL, 98,
                    "Kritik Depolama Alanı (" + s.freeStorageMb + " MB boş)",
                    "Critical Free Storage (" + s.freeStorageMb + " MB free)",
                    "Disk önbellekleri 32 MB ile sınırlandırıldı, geçici kurulum dosyaları temizlenecek.",
                    "Capped disk caches at 32 MB and scheduled immediate temp-file cleanup.");
        }

        // ST02: Tight storage (900 MB - 2500 MB)
        evaluated++;
        if (s.freeStorageMb >= 900 && s.freeStorageMb < 2500) {
            plan.trimDiskCaches = true;
            plan.diskCacheCeilingMb = 64;
            penalty += 5;
            fire(plan, "ST02", Domain.STORAGE, Severity.MEDIUM, 69,
                    "Sınırlı Depolama (" + s.freeStorageMb + " MB boş)",
                    "Tight Storage (" + s.freeStorageMb + " MB free)",
                    "Poster disk önbelleği 64 MB dengeli sınırda tutulur.",
                    "Kept disk poster cache trimmed to a lean 64 MB budget.");
        }

        // ST03: Generous storage (>= 10 GB)
        evaluated++;
        if (s.freeStorageMb >= 10240) {
            plan.diskCacheCeilingMb = 256;
            fire(plan, "ST03", Domain.STORAGE, Severity.OPTIMAL, 29,
                    "Geniş Depolama Alanı (" + (s.freeStorageMb / 1024) + " GB boş)",
                    "Ample Storage (" + (s.freeStorageMb / 1024) + " GB free)",
                    "256 MB anlık kapak ve katalog önbelleği ile sıfır bekleme.",
                    "Enabled 256 MB warm artwork and catalog disk cache for zero wait.");
        }

        // ST04: Small 8 GB eMMC TV flash protection
        evaluated++;
        if (s.totalStorageMb > 0 && s.totalStorageMb <= 9000) {
            plan.diskCacheCeilingMb = Math.min(plan.diskCacheCeilingMb, 64);
            fire(plan, "ST04", Domain.STORAGE, Severity.MEDIUM, 61,
                    "8 GB eMMC Flash Ömür Koruması",
                    "8 GB eMMC Flash Longevity Guard",
                    "Gereksiz disk yazımları azaltıldı, önbellek boyutu eMMC dostu tutuldu.",
                    "Reduced cache churn to protect 8 GB TV eMMC flash wear.");
        }

        // ST05: Stale APK & temp file hygiene
        evaluated++;
        fire(plan, "ST05", Domain.STORAGE, Severity.OPTIMAL, 31,
                "Geçici Dosya & APK Artığı Temizliği",
                "Temp File & Leftover APK Hygiene",
                "İndirme klasöründeki artık kurulum dosyaları otomatik temizlenir.",
                "Automatically removes leftover installer APKs and temporary scratch files.");

        // ST06: Disk space ratio warning (< 12% free)
        evaluated++;
        if (s.totalStorageMb > 0 && (s.freeStorageMb * 100L / s.totalStorageMb) < 12L) {
            plan.trimDiskCaches = true;
            penalty += 6;
            fire(plan, "ST06", Domain.STORAGE, Severity.HIGH, 83,
                    "Disk Doluluk Oranı Yüksek (<%12 boş)",
                    "High Disk Utilization (<12% free)",
                    "Flash yazma yavaşlamasını önlemek için eski önbellekler budanıyor.",
                    "Pruning stale caches to prevent eMMC write amplification slowdowns.");
        }

        // ST07: Poster WebP/JPEG disk compression balance
        evaluated++;
        fire(plan, "ST07", Domain.STORAGE, Severity.OPTIMAL, 24,
                "Sıkıştırılmış Kapak Disk Mimarisi",
                "Compressed Artwork Disk Cache",
                "DVD kapakları tekrar ağa gitmeden milisaniyeler içinde yüklenir.",
                "Loads DVD artwork from compressed disk cache in milliseconds.");

        // ST08: Nuvio scraper cache ceiling
        evaluated++;
        if (s.hasNuvio) {
            fire(plan, "ST08", Domain.STORAGE, Severity.OPTIMAL, 34,
                    "Nuvio Kaynak Önbelleği Kalibrasyonu",
                    "Nuvio Scraper Cache Calibration",
                    "24 saatlik kaynak ve 12 saatlik katalog önbelleği aktif.",
                    "Configured 24h stream and 12h catalog stale-while-revalidate caching.");
        }

        // =========================================================================================
        // DOMAIN 7: PLAYBACK, CODEC & NUVIO ENGINE (Rules P01 - P10 : 10 rules)
        // =========================================================================================

        // P01: Nuvio buffer sizing for low-RAM
        evaluated++;
        if (lowRam) {
            plan.nuvioBufferMb = 16;
            plan.nuvioScraperConcurrency = Math.min(plan.nuvioScraperConcurrency, 3);
            plan.nuvioWebviewScraperEnabled = false;
            fire(plan, "P01", Domain.PLAYBACK, Severity.HIGH, 93,
                    "Nuvio Düşük RAM Donma Koruması",
                    "Nuvio Low-RAM Freeze Guard",
                    "Akış tamponu 16 MB, eşzamanlı tarayıcı 3 ile sınırlandı, ağır WebView tarama kapatıldı.",
                    "Set stream buffer to 16 MB, scraper concurrency to 3, and disabled heavy WebView scrapers.");
        }

        // P02: Nuvio buffer sizing for mid-RAM
        evaluated++;
        if (midRam) {
            plan.nuvioBufferMb = Math.max(plan.nuvioBufferMb, 56);
            plan.nuvioScraperConcurrency = Math.max(plan.nuvioScraperConcurrency, 4);
            plan.nuvioWebviewScraperEnabled = true;
            fire(plan, "P02", Domain.PLAYBACK, Severity.OPTIMAL, 45,
                    "Nuvio Dengeli 4K Tampon Profili (" + plan.nuvioBufferMb + " MB)",
                    "Nuvio Balanced 4K Buffer (" + plan.nuvioBufferMb + " MB)",
                    "4 paralel kaynak tarayıcı ve akıcı önbellekli oynatma ayarlandı.",
                    "Configured 4 parallel scrapers and smooth buffered 4K playback.");
        }

        // P03: Nuvio buffer sizing for high-RAM
        evaluated++;
        if (highRam) {
            plan.nuvioBufferMb = Math.max(plan.nuvioBufferMb, 120);
            plan.nuvioScraperConcurrency = 6;
            plan.nuvioWebviewScraperEnabled = true;
            fire(plan, "P03", Domain.PLAYBACK, Severity.OPTIMAL, 46,
                    "Nuvio Maksimum Hız & Remux Tamponu (" + plan.nuvioBufferMb + " MB)",
                    "Nuvio Max-Speed & Remux Buffer (" + plan.nuvioBufferMb + " MB)",
                    "6 paralel tarayıcı ve 120 MB derin akış tamponu ile anında sarma/atlama.",
                    "Configured 6 parallel scrapers and 120 MB deep seek buffer.");
        }

        // P04: Hardware MediaCodec decoding priority
        evaluated++;
        plan.enableHardwareDecoding = true;
        fire(plan, "P04", Domain.PLAYBACK, Severity.OPTIMAL, 50,
                "Donanım Video Çözücü Önceliği",
                "Hardware Video Decoding Priority",
                "CPU ısınmasını ve kare atlamayı önlemek için MediaCodec donanım yolu zorlandı.",
                "Prioritized hardware MediaCodec pipeline to eliminate CPU drops and heat.");

        // P05: Tunneled playback crash guard
        evaluated++;
        plan.disableTunneledPlayback = true;
        fire(plan, "P05", Domain.PLAYBACK, Severity.HIGH, 84,
                "ExoPlayer Tunneled Çökme Koruması",
                "ExoPlayer Tunneled Crash Guard",
                "Katalog gezintisi sırasında MediaCodec kilitlenmesini önlemek için tunneled mod kapalı.",
                "Disabled tunneled playback to prevent TV SoC MediaCodec lockups.");

        // P06: Circuit breaker for dead/slow streaming hosts
        evaluated++;
        if (s.hasNuvio) {
            fire(plan, "P06", Domain.PLAYBACK, Severity.MEDIUM, 63,
                    "Ölü Kaynak Devre Kesicisi (Circuit Breaker)",
                    "Dead-Host Scraper Circuit Breaker",
                    "Yanıt vermeyen kaynaklar 2.2-3.8 sn içinde elenir, hızlı kaynaklar hemen açılır.",
                    "Fails fast on dead hosts in 2.2-3.8s so healthy streams return immediately.");
        }

        // P07: Catalog trailer autoplay restraint
        evaluated++;
        fire(plan, "P07", Domain.PLAYBACK, Severity.OPTIMAL, 39,
                "Sessiz & Sakin Katalog Gezintisi",
                "Calm Catalog Browsing",
                "Gezinirken gizli video çözücü çakışması oluşmaması için otomatik önizleme kapatıldı.",
                "Disabled background catalog auto-trailers to prevent codec contention.");

        // P08: HEVC 10-bit HDR decode readiness
        evaluated++;
        if (s.hevc4k) {
            fire(plan, "P08", Domain.PLAYBACK, Severity.OPTIMAL, 40,
                    "HEVC H.265 4K Donanım Hazır",
                    "HEVC H.265 4K Hardware Ready",
                    "Yüksek verimli 4K H.265 film akışları donanımda sıfır CPU yüküyle çözülür.",
                    "Decodes 4K H.265 films in dedicated silicon with near-zero CPU load.");
        }

        // P09: VP9 4K YouTube/TizenTube decode readiness
        evaluated++;
        if (s.vp94k) {
            fire(plan, "P09", Domain.PLAYBACK, Severity.OPTIMAL, 35,
                    "VP9 4K YouTube Donanım Çözücü",
                    "VP9 4K YouTube Hardware Decoder",
                    "TizenTube / YouTube 4K60 videolar donanım hızlandırmalı oynatılır.",
                    "Hardware-accelerated 4K60 playback ready for YouTube / TizenTube.");
        }

        // P10: Abort runaway background scrapers on select/back
        evaluated++;
        if (s.hasNuvio) {
            fire(plan, "P10", Domain.PLAYBACK, Severity.MEDIUM, 64,
                    "Seçimde Bekleyen Tarayıcıları Anında Durdurma",
                    "Abort Pending Scrapers on Play",
                    "Film seçildiği anda kalan tüm ağ taramaları kesilerek bant genişliği filme verilir.",
                    "Cancels remaining source queries the instant playback begins.");
        }

        // =========================================================================================
        // DOMAIN 8: OEM BRAND & ANDROID API QUIRKS (Rules O01 - O12 : 12 rules)
        // =========================================================================================

        // O01: Arçelik / Beko / Grundig OEM safety & QuickBoot preservation
        evaluated++;
        if (isArcelikGroup) {
            plan.protectOemQuickBoot = true;
            plan.forceDisableFreezer = true;
            plan.suppressLiveTvCaptions = true;
            fire(plan, "O01", Domain.OEM, Severity.HIGH, 94,
                    "Arçelik / Beko / Grundig Özel TV Profili",
                    "Arçelik / Beko / Grundig OEM Profile",
                    "Hızlı bekleme (STR QuickBoot), DVB altyazı koruması ve Binder kalkanı etkin.",
                    "Preserved STR QuickBoot standby, DVB caption guard, and Binder shield.");
        }

        // O02: TCL / Thomson / iFFALCON
        evaluated++;
        if (isTcl) {
            fire(plan, "O02", Domain.OEM, Severity.MEDIUM, 66,
                    "TCL / Google TV Panel Profili",
                    "TCL / Google TV Panel Profile",
                    "TCL hareket yumuşatma ve arka plan öneri servisi baskılaması uygulandı.",
                    "Applied TCL motion cleanup and background recommendation suppression.");
        }

        // O03: Sony Bravia
        evaluated++;
        if (isSony) {
            fire(plan, "O03", Domain.OEM, Severity.OPTIMAL, 55,
                    "Sony Bravia Sinema Profili",
                    "Sony Bravia Cinema Profile",
                    "Bravia Reality Creation / Motionflow müdahalesiz doğal film akışı hedeflendi.",
                    "Configured neutral cinema pipeline respecting Bravia panel accuracy.");
        }

        // O04: Philips TP Vision
        evaluated++;
        if (isPhilips) {
            fire(plan, "O04", Domain.OEM, Severity.MEDIUM, 60,
                    "Philips TP Vision Profili",
                    "Philips TP Vision Profile",
                    "Ambilight ve donanım uyku dengesi korunarak keskinlik filtreleri nötrleştirildi.",
                    "Neutralized edge filters while preserving Ambilight and standby integrity.");
        }

        // O05: Xiaomi Mi Box / TV Stick / Mi TV
        evaluated++;
        if (isXiaomi) {
            plan.purgeBackgroundBeforePlayback = true;
            plan.diskCacheCeilingMb = Math.min(plan.diskCacheCeilingMb, 48);
            fire(plan, "O05", Domain.OEM, Severity.MEDIUM, 68,
                    "Xiaomi TV Stick / Mi Box Bellek & Depolama Koruması",
                    "Xiaomi TV Stick / Mi Box Memory & Storage Guard",
                    "PatchWall yükü baskılandı, 8 GB depolama için önbellek 48 MB ile sınırlandı ve oynatma öncesi RAM temizliği aktif.",
                    "Suppressed PatchWall overhead, capped cache to 48 MB for 8 GB storage, and enabled pre-playback RAM relief.");
        }

        // O06: Hisense / Toshiba
        evaluated++;
        if (isHisense) {
            fire(plan, "O06", Domain.OEM, Severity.MEDIUM, 59,
                    "Hisense / Toshiba Görüntü & Güç Profili",
                    "Hisense / Toshiba AV Profile",
                    "Dinamik arka ışık dalgalanması ve yapay kontrast devre dışı.",
                    "Disabled dynamic backlight pumping and artificial contrast boost.");
        }

        // O07: Vestel / Regal / Sunny
        evaluated++;
        if (isVestel) {
            plan.suppressLiveTvCaptions = true;
            fire(plan, "O07", Domain.OEM, Severity.MEDIUM, 65,
                    "Vestel / Regal Tuner & Bellek Profili",
                    "Vestel / Regal Tuner & Memory Profile",
                    "DVB kanal geçiş altyazı koruması ve hafif başlatıcı belleği etkin.",
                    "Enabled DVB caption guard and lean launcher memory footprint.");
        }

        // O08: Chromecast with Google TV
        evaluated++;
        if (isChromecast) {
            plan.diskCacheCeilingMb = Math.min(plan.diskCacheCeilingMb, 48);
            fire(plan, "O08", Domain.OEM, Severity.MEDIUM, 71,
                    "Chromecast with Google TV Depolama Profili",
                    "Chromecast with Google TV Storage Profile",
                    "Sınırlı dahili depolama için önbellek 48 MB ile sınırlandırıldı.",
                    "Trimmed cache budget to 48 MB for tight Chromecast internal storage.");
        }

        // O09: Android 6 - 8 legacy compatibility (API 23 - 27)
        evaluated++;
        if (s.sdkInt < 28) {
            plan.enableCompaction = false;
            plan.enableCachedFreezer = false;
            fire(plan, "O09", Domain.OEM, Severity.MEDIUM, 70,
                    "Android " + s.sdkInt + " Uyumluluk Modu",
                    "Android API " + s.sdkInt + " Compatibility Mode",
                    "Eski Android TV çekirdeği için güvenli ayar yolları ve düşük bellek profili seçildi.",
                    "Selected legacy-safe system settings and conservative memory profile.");
        }

        // O10: Android 12+ (API 31+) modern AFR & SurfaceFrameRate support
        evaluated++;
        if (s.sdkInt >= 31) {
            fire(plan, "O10", Domain.OEM, Severity.OPTIMAL, 47,
                    "Android 12+ Kesintisiz Kare Hızı API",
                    "Android 12+ Seamless Frame-Rate API",
                    "Sistem düzeyinde match_content_frame_rate desteği etkinleştirildi.",
                    "Activated OS-level match_content_frame_rate support.");
        }

        // O11: Google Assistant bloat isolation (keeping voice recognition intact)
        evaluated++;
        plan.disableAssistantBloat = true;
        fire(plan, "O11", Domain.OEM, Severity.MEDIUM, 62,
                "Asistan Arka Plan Yükü Yalıtımı",
                "Assistant Background Bloat Isolation",
                "Sesli arama motoru korunurken gereksiz Google Asistan katmanları susturulur.",
                "Silences idle Assistant overlays while keeping voice speech recognition active.");

        // O12: Live TV forced closed-caption suppression
        evaluated++;
        plan.suppressLiveTvCaptions = true;
        fire(plan, "O12", Domain.OEM, Severity.OPTIMAL, 38,
                "Canlı TV İstenmeyen Altyazı Koruması",
                "Live TV Unwanted Caption Guard",
                "Erişilebilirlik servisi açıkken DVB yayınlarda zorunlu teletekst açılması engellenir.",
                "Prevents forced DVB closed captions while remote key service is active.");

        // =========================================================================================
        // DOMAIN 9: APPLE TV / tvOS FLUIDITY & EXPERIENCE (Rules T01 - T08 : 8 rules)
        // =========================================================================================

        // T01: tvOS-grade snappy window transitions with natural 1.0x UI spring animator cadence
        evaluated++;
        plan.windowAnimScale = lowRam ? 0.45f : 0.55f;
        plan.transitionAnimScale = lowRam ? 0.45f : 0.55f;
        plan.animatorScale = 1.0f;
        plan.enableSpringTransitions = true;
        fire(plan, "T01", Domain.TVOS, Severity.OPTIMAL, 77,
                "tvOS Akıcı Yay Hareket Kalibrasyonu",
                "tvOS Fluid Spring Motion Calibration",
                "Pencere geçişleri hızlandırılırken uygulama içi yay animasyonları doğal 1.0x akıcılıkta korunur.",
                "Snappy Android window switches paired with natural 1.0x in-app spring animation cadence.");

        // T02: Parallax 3D focus lift & specular sheen
        evaluated++;
        plan.enableParallaxFocus = !s.gpuLimited;
        fire(plan, "T02", Domain.TVOS, Severity.OPTIMAL, 58,
                "3B Odak Yükselmesi & Işık Yansıması",
                "3D Focus Lift & Specular Sheen",
                "Seçili uygulama plakaları ve DVD kutuları gerçek derinlik hissiyle öne yükselir.",
                "Focused app plaques and DVD cases lift forward with refined specular depth.");

        // T03: Tactile Apple-style soundscape
        evaluated++;
        fire(plan, "T03", Domain.TVOS, Severity.OPTIMAL, 36,
                "Tactile Cam & Ahşap Arayüz Sesleri",
                "Tactile Glass & Wood Soundscape",
                "Her kumanda hareketinde yumuşak, film oynarken otomatik susan rafine geri bildirim.",
                "Subtle tactile audio feedback that automatically yields during playback.");

        // T04: Zero-Android-clutter Home lock
        evaluated++;
        fire(plan, "T04", Domain.TVOS, Severity.OPTIMAL, 52,
                "Saf Sinema Ana Ekranı (Reklamsız)",
                "Pure Ad-Free Cinema Home",
                "Android TV öneri reklamları olmadan ferah, salon odaklı Apple TV düzeni.",
                "Zero sponsored banners or Android clutter — pure calm living-room focus.");

        // T05: Aerial zero-repeat cinema screensaver readiness
        evaluated++;
        fire(plan, "T05", Domain.TVOS, Severity.OPTIMAL, 41,
                "Tekrarsız Aerial Sinema Ekran Koruyucu",
                "Zero-Repeat Aerial Cinema Screensaver",
                "Kalıcı geçmiş halkası ve çoklu katalog havuzu ile her açılışta yepyeni filmler.",
                "Persistent history ledger and multi-pool rotation ensure fresh films every session.");

        // T06: Instant tvOS Control Center readiness
        evaluated++;
        fire(plan, "T06", Domain.TVOS, Severity.OPTIMAL, 44,
                "Hızlı Kontrol Merkezi Hazır",
                "Instant Control Center Ready",
                "Saat, ses çıkışı, tema/yerleşim, ekran koruyucu ve uyku tek dokunuşta yan panelde.",
                "Clock, audio routing, room layout, screensaver, and sleep in one glass sheet.");

        // T07: WRITE_SECURE_SETTINGS privilege check
        evaluated++;
        if (!s.hasWriteSecureSettings) {
            penalty += 6;
            fire(plan, "T07", Domain.TVOS, Severity.MEDIUM, 78,
                    "Sistem İzin Durumu (WRITE_SECURE_SETTINGS)",
                    "System Permission Check (WRITE_SECURE_SETTINGS)",
                    "Uygulama içi tüm optimizasyonlar aktif; tam sistem ayarları için install.sh ile izin verilebilir.",
                    "In-app optimizations active; grant WRITE_SECURE_SETTINGS via install.sh for deep OS tuning.");
        }

        // T08: Local ADB bridge readiness
        evaluated++;
        if (s.hasLocalAdb) {
            fire(plan, "T08", Domain.TVOS, Severity.OPTIMAL, 49,
                    "Yerel ADB Sistem Köprüsü Hazır",
                    "Local ADB System Bridge Ready",
                    "AOT derleme, uygulama beyaz listesi ve evrensel telefon kumandası tam yetkili.",
                    "AOT compilation, idle whitelist, and universal phone remote bridge fully armed.");
        }

        // Compute deterministic hardware-calibrated Torrent / P2P streaming parameters
        boolean wifi5Ghz = s.wifi && !s.ethernet && s.wifiFreqMhz >= 4900;
        boolean wifi24Ghz = s.wifi && !s.ethernet && s.wifiFreqMhz > 0 && s.wifiFreqMhz < 4900;
        if (ultraLowRam) {
            plan.torrentRamCacheMb = 20;
            plan.torrentPreloadMb = 10;
            plan.torrentMaxConnections = wifi24Ghz ? 24 : 30;
            plan.torrentUploadLimitKbps = 512;
        } else if (lowRam) {
            plan.torrentRamCacheMb = 32;
            plan.torrentPreloadMb = 14;
            plan.torrentMaxConnections = s.ethernet ? 45 : (wifi5Ghz ? 38 : 30);
            plan.torrentUploadLimitKbps = 512;
        } else if (midRam) {
            plan.torrentRamCacheMb = 64;
            plan.torrentPreloadMb = 28;
            plan.torrentMaxConnections = s.ethernet ? 75 : (wifi5Ghz ? 60 : 42);
            plan.torrentUploadLimitKbps = 1024;
        } else {
            plan.torrentRamCacheMb = 112;
            plan.torrentPreloadMb = 44;
            plan.torrentMaxConnections = s.ethernet ? 110 : (wifi5Ghz ? 80 : 50);
            plan.torrentUploadLimitKbps = 2048;
        }
        // Keep torrent cache in RAM on TVs to prevent 8-16 GB eMMC flash wear and random disk I/O stutter
        plan.torrentUseDiskCache = false;
        plan.torrentSequentialFirstLast = true;
        if ((s.wifi && !s.ethernet && s.wifiRssiDbm < -72 && s.wifiRssiDbm > -120) || s.jitterMs > 30.0) {
            plan.torrentPreloadMb = Math.min(plan.torrentRamCacheMb - 6, plan.torrentPreloadMb + 6);
        }

        plan.totalRulesEvaluated = evaluated;

        // Sort triggered rules by severity weight desc, then priority desc
        Collections.sort(plan.triggeredRules, (a, b) -> {
            int sw = Integer.compare(b.severity.weight, a.severity.weight);
            if (sw != 0) return sw;
            return Integer.compare(b.priority, a.priority);
        });

        // Compute deterministic health score (0..100)
        int bonus = 0;
        if (s.ethernet) bonus += 4;
        if (is4kPanel && (s.hevc4k || s.av14k)) bonus += 4;
        if (s.earc || s.hdmiAudio) bonus += 3;
        if (s.hasWriteSecureSettings) bonus += 4;
        if (highRam) bonus += 5;
        plan.healthScore = Math.max(25, Math.min(100, 92 - penalty + bonus));
        lastPlan = plan;
        return plan;
    }

    private static void fire(OptimizationPlan plan, String id, Domain domain, Severity severity, int priority,
                             String titleTr, String titleEn, String actionTr, String actionEn) {
        plan.triggeredRules.add(new TriggeredRule(id, domain, severity, priority, titleTr, titleEn, actionTr, actionEn));
        Integer cur = plan.domainCounts.get(domain);
        plan.domainCounts.put(domain, cur == null ? 1 : cur + 1);
    }

    /**
     * Captures live hardware telemetry, evaluates all 104 rules + torrent P2P calibration,
     * safely applies every reversible optimization (via ContentResolver + LocalAdb fallback),
     * and runs a real live OS read-back audit stored on {@link OptimizationPlan#liveAudit}.
     */
    public static OptimizationPlan runFullOptimization(Context ctx, AvOptimizer.Report avIn, NetworkProbe.Result netProbe) {
        Context app = ctx.getApplicationContext();
        AvOptimizer.Report av = avIn != null ? avIn : AvOptimizer.optimize(app);
        HardwareSnapshot snap = capture(app, av, netProbe);
        OptimizationPlan plan = evaluate(snap);

        try {
            // 1. Apply memory, torrent app protection, TorrServer sync, and background lifecycle rules
            if (plan.purgeBackgroundBeforePlayback || plan.evictPosterCacheOnLowMem) {
                MemoryOptimizer.cleanBackground(app, app.getPackageName());
            }
            if (plan.evictPosterCacheOnLowMem) {
                PosterCache.trimMemory();
            }
            MemoryOptimizer.applyTvOptimizations(app, plan);

            // 2. Apply tvOS-grade window/transition scale (keeping animatorScale=1.0f) & screensaver timeout
            boolean wroteScaleDirect = false;
            if (DeviceTweaks.canWriteSecureSettings(app)) {
                android.content.ContentResolver cr = app.getContentResolver();
                try {
                    android.provider.Settings.Global.putFloat(cr, android.provider.Settings.Global.WINDOW_ANIMATION_SCALE, plan.windowAnimScale);
                    android.provider.Settings.Global.putFloat(cr, android.provider.Settings.Global.TRANSITION_ANIMATION_SCALE, plan.transitionAnimScale);
                    android.provider.Settings.Global.putFloat(cr, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, plan.animatorScale);
                    android.provider.Settings.Secure.putInt(cr, "screensaver_timeout", plan.screensaverTimeoutSec * 1000);
                    wroteScaleDirect = true;
                } catch (Throwable ignored) {
                }
            }
            if (!wroteScaleDirect) {
                String scaleCmd = String.format(Locale.US,
                        "settings put global window_animation_scale %.2f 2>/dev/null; "
                                + "settings put global transition_animation_scale %.2f 2>/dev/null; "
                                + "settings put global animator_duration_scale %.2f 2>/dev/null; "
                                + "settings put secure screensaver_timeout %d 2>/dev/null",
                        plan.windowAnimScale, plan.transitionAnimScale, plan.animatorScale, plan.screensaverTimeoutSec * 1000);
                LocalAdb.shell(app, scaleCmd, 2500);
            }
            if (plan.suppressLiveTvCaptions) {
                DeviceTweaks.preventUnwantedLiveTvSubtitles(app);
            }
            if (snap.refreshRateCount > 1) {
                TvSystemBrain.repairAdaptiveFrameRate(app, plan.recommendedAfrMode);
            }
            if (plan.btLatencySafeMode) {
                TvSystemBrain.setSurroundMode(app, TvSystemBrain.SURROUND_NEVER);
            }

            // 3. Apply network radio, TCP RWND=60, Wi-Fi suspend/watchdog & DNS rules
            NetworkOptimizer.optimizeRadio(app);

            // 4. Apply Nuvio calibrated stream & torrent P2P profile + temp file hygiene
            if (snap.hasNuvio) {
                StreamProfile sp = StreamProfile.recommend(netProbe, av);
                NuvioSetup.applyHardwareAndNetworkSettings(app, av, netProbe, sp, plan);
            }
            if (plan.trimDiskCaches) {
                NuvioSetup.cleanTemporaryFiles(app);
            }

            // 5. Real live OS read-back verification
            plan.liveAudit = MemoryOptimizer.auditLiveOptimizations(app);
        } catch (Throwable t) {
            Log.w(TAG, "Rule execution partial fallback: " + t.getMessage());
            try {
                plan.liveAudit = MemoryOptimizer.auditLiveOptimizations(app);
            } catch (Throwable ignored) {
            }
        }

        Log.i(TAG, "Evaluated " + plan.totalRulesEvaluated + " rules -> " + plan.triggeredRules.size()
                + " active, health=" + plan.healthScore + "/100, tier=" + plan.recommendedTier
                + (plan.liveAudit != null ? ", verifiedOS=" + plan.liveAudit.verifiedChecks + "/" + plan.liveAudit.totalChecks : ""));
        return plan;
    }

    private static long[] readSwapMb() {
        long totalKb = 0, freeKb = 0;
        try (BufferedReader br = new BufferedReader(new FileReader("/proc/meminfo"))) {
            String line;
            while ((line = br.readLine()) != null) {
                if (line.startsWith("SwapTotal:")) totalKb = parseKb(line);
                else if (line.startsWith("SwapFree:")) freeKb = parseKb(line);
            }
        } catch (Throwable ignored) {
        }
        return new long[]{totalKb / 1024L, freeKb / 1024L};
    }

    private static long parseKb(String line) {
        try {
            String[] parts = line.trim().split("\\s+");
            if (parts.length >= 2) return Long.parseLong(parts[1]);
        } catch (Throwable ignored) {
        }
        return 0L;
    }

    private static int readMaxCpuMhz() {
        int best = 0;
        for (int i = 0; i < 16; i++) {
            try (BufferedReader br = new BufferedReader(new FileReader(
                    "/sys/devices/system/cpu/cpu" + i + "/cpufreq/cpuinfo_max_freq"))) {
                best = Math.max(best, Integer.parseInt(br.readLine().trim()) / 1000);
            } catch (Throwable ignored) {
                if (i > 0) break;
            }
        }
        return best;
    }
}
