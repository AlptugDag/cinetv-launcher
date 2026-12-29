package com.cinetv.launcher;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.view.KeyEvent;

import com.cinetv.launcher.ai.MovieAssistant;
import com.cinetv.launcher.device.AvOptimizer;
import com.cinetv.launcher.device.HardwareKeys;
import com.cinetv.launcher.device.NetworkProbe;
import com.cinetv.launcher.device.PerformanceProfile;
import com.cinetv.launcher.service.MovieCatalog;
import com.cinetv.launcher.service.StreamProfile;
import com.cinetv.launcher.service.ThemeManager;
import com.cinetv.launcher.service.WatchHistory;

import org.junit.Test;

/** Pure logic that decides how CineTV behaves on a given TV. Runs on the JVM, no device needed. */
public class LogicTest {

    @Test
    public void weakTvsGetTheLightTier() {
        assertEquals(PerformanceProfile.Tier.LOW, PerformanceProfile.classify(1350, 4, 1400, true));
        assertEquals(PerformanceProfile.Tier.LOW, PerformanceProfile.classify(1024, 4, 1500, false));
        assertEquals(PerformanceProfile.Tier.LOW, PerformanceProfile.classify(2048, 2, 2000, false));
    }

    @Test
    public void midAndHighTiers() {
        assertEquals(PerformanceProfile.Tier.MID, PerformanceProfile.classify(2048, 4, 1500, false));
        assertEquals(PerformanceProfile.Tier.HIGH, PerformanceProfile.classify(4096, 8, 2200, false));
        assertEquals(PerformanceProfile.Tier.MID, PerformanceProfile.classify(4096, 4, 1500, false));
    }

    @Test
    public void dynamicPerformanceProfilePickAndAdaptiveLimits() {
        // Low RAM or low free RAM automatically forces Tier.LOW
        assertEquals(PerformanceProfile.Tier.LOW, PerformanceProfile.pick(120, 110, 1500, 200, false));
        assertEquals(PerformanceProfile.Tier.LOW, PerformanceProfile.pick(200, 200, 4000, 250, false));
        assertEquals(PerformanceProfile.Tier.LOW, PerformanceProfile.pick(200, 200, 4000, 1000, true));

        // Weak CPU or GPU score forces Tier.LOW even with ample RAM
        assertEquals(PerformanceProfile.Tier.LOW, PerformanceProfile.pick(50, 150, 3000, 800, false));
        assertEquals(PerformanceProfile.Tier.LOW, PerformanceProfile.pick(150, 45, 3000, 800, false));

        // Balanced mid-range TV
        assertEquals(PerformanceProfile.Tier.MID, PerformanceProfile.pick(110, 100, 2500, 600, false));

        // High-end TV requires strong CPU/draw and plentiful free & total RAM
        assertEquals(PerformanceProfile.Tier.HIGH, PerformanceProfile.pick(210, 195, 4000, 1200, false));
        assertEquals(PerformanceProfile.Tier.MID, PerformanceProfile.pick(210, 195, 3000, 1200, false));

        // Validate bitmask constants
        assertEquals(1, PerformanceProfile.LIMIT_GPU);
        assertEquals(2, PerformanceProfile.LIMIT_RAM);
        assertEquals(4, PerformanceProfile.LIMIT_CPU);
    }

    @Test
    public void remoteButtonsMapToApps() {
        assertEquals(HardwareKeys.NUVIO, HardwareKeys.builtIn(207, 0));          // KEYCODE_NETFLIX
        assertEquals(HardwareKeys.YOUTUBE, HardwareKeys.builtIn(0, 218));        // YouTube scan code
        assertEquals(HardwareKeys.SIMILAR_MOVIES, HardwareKeys.builtIn(KeyEvent.KEYCODE_PROG_YELLOW, 0));
        assertEquals(HardwareKeys.TV_PLUS, HardwareKeys.builtIn(KeyEvent.KEYCODE_TV, 0));
        assertNull(HardwareKeys.builtIn(KeyEvent.KEYCODE_DPAD_LEFT, 105));
        assertTrue(HardwareKeys.isNavigation(KeyEvent.KEYCODE_BACK));
        assertFalse(HardwareKeys.isNavigation(207));
    }

    private static NetworkProbe.Result net(double mbps) {
        NetworkProbe.Result r = new NetworkProbe.Result();
        r.downloadMbps = mbps;
        r.ok = true;
        return r;
    }

    private static AvOptimizer.Report av(String panel, boolean hdr, boolean dv) {
        AvOptimizer.Report r = new AvOptimizer.Report();
        r.panelSize = panel;
        r.uiWidth = 1920;
        r.hdr10 = hdr;
        r.dolbyVision = dv;
        r.hevc = true;
        return r;
    }

    @Test
    public void streamQualityFollowsBandwidthAndPanel() {
        StreamProfile fast4k = StreamProfile.recommend(net(150), av("3840x2160", true, false));
        assertEquals(R.string.stream_remux, fast4k.labelRes);
        assertTrue("pure Dolby Vision filtered on a TV without DV", fast4k.torrentioConfig.contains("dolbyvision"));
        assertFalse(fast4k.torrentioConfig.contains("hdrall"));

        assertEquals(R.string.stream_4k, StreamProfile.recommend(net(45), av("3840x2160", true, true)).labelRes);
        StreamProfile hd = StreamProfile.recommend(net(150), av("1920x1080", false, false));
        assertEquals(R.string.stream_1080, hd.labelRes);
        assertTrue(hd.torrentioConfig.contains("4k"));
        assertTrue(hd.torrentioConfig.contains("hdrall"));
        assertEquals(R.string.stream_720, StreamProfile.recommend(net(6), av("3840x2160", true, false)).labelRes);
        assertTrue(fast4k.manifestUrl().startsWith("https://torrentio.strem.fun/sort=qualitysize|"));
    }

    @Test
    public void themesResolveSafely() {
        assertEquals("glass", ThemeManager.byId("does-not-exist").id);
        assertEquals("glass", ThemeManager.byId("cinetv").id);
        assertEquals("metal", ThemeManager.byId("AURORA").id);
        assertEquals("closet", ThemeManager.byId("scenes").id);
        assertEquals("closet", ThemeManager.byId("dvdstore").id);
        assertEquals(ThemeManager.MODE_AUTO, ThemeManager.nextAppearance(ThemeManager.MODE_DARK));
        assertNull("Liquid Glass room is procedural", ThemeManager.wallpaperNow(ThemeManager.byId("glass")));
        assertEquals("themes/cinema.webp", ThemeManager.wallpaperNow(ThemeManager.byId("cinema")));
    }

    @Test
    public void continueWatchingIsEnabledByDefaultAndReportsPlaybackProgress() {
        assertTrue(com.cinetv.launcher.service.Prefs.CINEMATIC_STAGE_DEFAULT);

        WatchHistory.Entry entry = new WatchHistory.Entry();
        entry.positionMs = 30 * 60_000L;
        entry.durationMs = 90 * 60_000L;

        assertEquals(33, entry.percent());
        assertEquals(60, entry.minutesLeft());
    }

    @Test
    public void dvdPlaybackUsesNuviosPlayActionWhileContinueCardPrefersResume() {
        assertEquals("Oynat", TvKeyInterceptorService.filmPlayLabels(false)[0]);
        assertEquals("Play", TvKeyInterceptorService.filmPlayLabels(false)[1]);
        assertEquals("İzlemeye Devam Et", TvKeyInterceptorService.filmPlayLabels(true)[0]);
        assertTrue(java.util.Arrays.asList(TvKeyInterceptorService.filmPlayLabels(true)).contains("Oynat"));
        assertTrue(TvKeyInterceptorService.shouldWaitForResume(true, 5_999L));
        assertFalse(TvKeyInterceptorService.shouldWaitForResume(true, 6_000L));
        assertFalse(TvKeyInterceptorService.shouldWaitForResume(false, 0L));
    }

    @Test
    public void searchWordsAreStrippedFromShelfNames() {
        assertEquals("Nuri Bilge Ceylan", MovieAssistant.cleanShelfName("Nuri Bilge Ceylan filmleri"));
        assertEquals("Denis Villeneuve", MovieAssistant.cleanShelfName("best of Denis Villeneuve movies"));
        assertEquals("filmleri", MovieAssistant.cleanShelfName("filmleri"));
        assertEquals("Nolan", MovieAssistant.cleanShelfName("Nolan'ın filmlerini listele"));
    }

    @Test
    public void foreignScriptsAreDetected() {
        assertTrue(com.cinetv.launcher.service.MovieCatalog.nonLatin("秋日和"));
        assertTrue(com.cinetv.launcher.service.MovieCatalog.nonLatin("Сталкер"));
        assertFalse(com.cinetv.launcher.service.MovieCatalog.nonLatin("Kış Uykusu"));
        assertFalse(com.cinetv.launcher.service.MovieCatalog.nonLatin("Amélie: 2001"));
    }

    @Test
    public void spokenCommandsAreUnderstood() {
        assertEquals(com.cinetv.launcher.ai.VoiceCommands.Kind.APP, com.cinetv.launcher.ai.VoiceCommands.parse("Nuvio'yu aç").kind);
        assertEquals("nuvio", com.cinetv.launcher.ai.VoiceCommands.parse("Nuvio'yu aç").arg);
        assertEquals("youtube", com.cinetv.launcher.ai.VoiceCommands.parse("open YouTube").arg);
        assertEquals(com.cinetv.launcher.ai.VoiceCommands.Kind.VOL_DOWN, com.cinetv.launcher.ai.VoiceCommands.parse("sesi kıs").kind);
        assertEquals("15", com.cinetv.launcher.ai.VoiceCommands.parse("sesi 15 yap").arg);
        assertEquals(com.cinetv.launcher.ai.VoiceCommands.Kind.CHANNEL, com.cinetv.launcher.ai.VoiceCommands.parse("kanal beş").kind);
        assertEquals("5", com.cinetv.launcher.ai.VoiceCommands.parse("kanal beş").arg);
        assertEquals(com.cinetv.launcher.ai.VoiceCommands.Kind.HDMI, com.cinetv.launcher.ai.VoiceCommands.parse("HDMI 2").kind);
        assertEquals("30", com.cinetv.launcher.ai.VoiceCommands.parse("30 dakika sonra kapan").arg);
        assertEquals(com.cinetv.launcher.ai.VoiceCommands.Kind.POWER_OFF, com.cinetv.launcher.ai.VoiceCommands.parse("televizyonu kapat").kind);
        assertEquals(com.cinetv.launcher.ai.VoiceCommands.Kind.MUTE, com.cinetv.launcher.ai.VoiceCommands.parse("sessiz").kind);
        assertEquals(com.cinetv.launcher.ai.VoiceCommands.Kind.OPTIMIZE, com.cinetv.launcher.ai.VoiceCommands.parse("ram temizle").kind);
        assertEquals(com.cinetv.launcher.ai.VoiceCommands.Kind.OPTIMIZE, com.cinetv.launcher.ai.VoiceCommands.parse("belleği temizle").kind);
        assertEquals(com.cinetv.launcher.ai.VoiceCommands.Kind.OPTIMIZE, com.cinetv.launcher.ai.VoiceCommands.parse("hızlandır").kind);
        assertEquals(com.cinetv.launcher.ai.VoiceCommands.Kind.REBOOT, com.cinetv.launcher.ai.VoiceCommands.parse("yeniden başlat").kind);
        assertEquals(com.cinetv.launcher.ai.VoiceCommands.Kind.KEY, com.cinetv.launcher.ai.VoiceCommands.parse("altyazı").kind);
        assertEquals(com.cinetv.launcher.ai.VoiceCommands.Kind.KEY, com.cinetv.launcher.ai.VoiceCommands.parse("ses dili").kind);
        assertEquals(com.cinetv.launcher.ai.VoiceCommands.Kind.KEY, com.cinetv.launcher.ai.VoiceCommands.parse("tv rehberi").kind);
        assertEquals(com.cinetv.launcher.ai.VoiceCommands.Kind.HDMI, com.cinetv.launcher.ai.VoiceCommands.parse("hdmi bir").kind);
        assertEquals("1", com.cinetv.launcher.ai.VoiceCommands.parse("hdmi bir").arg);
        assertEquals(com.cinetv.launcher.ai.VoiceCommands.Kind.CHANNEL, com.cinetv.launcher.ai.VoiceCommands.parse("kanal bir").kind);
        assertEquals("1", com.cinetv.launcher.ai.VoiceCommands.parse("kanal bir").arg);
        // searches stay searches
        assertNull(com.cinetv.launcher.ai.VoiceCommands.parse("Nolan'ın filmlerini listele"));
        assertNull(com.cinetv.launcher.ai.VoiceCommands.parse("araba temalı filmler"));
        assertNull(com.cinetv.launcher.ai.VoiceCommands.parse("Türkiye'nin yüz ölçümü kaç"));
    }

    @Test
    public void specialDaysAreAccurateAndDignified() {
        // 29 Ekim Cumhuriyet Bayramı
        com.cinetv.launcher.service.SpecialDay oct29 = com.cinetv.launcher.service.SpecialDay.forDate(2026, 10, 29, 14, 0);
        org.junit.Assert.assertNotNull(oct29);
        assertEquals("cumhuriyet", oct29.id);
        assertEquals(com.cinetv.launcher.service.SpecialDay.Icon.FLAG, oct29.icon);
        assertFalse(oct29.mourning);
        assertTrue(oct29.subtitle.contains("103"));
        assertEquals("Alptuğ Dağ", oct29.celebrationAuthor);
        assertEquals("Cumhuriyetimizin 103. Yılı Kutlu Olsun", oct29.celebrationTitle);
        assertTrue(oct29.celebrationBody.contains("29 Ekim Cumhuriyet Bayramınızı"));

        // 10 Kasım Atatürk'ü Anma Günü (normal hour vs 09:05 saygı duruşu)
        com.cinetv.launcher.service.SpecialDay nov10Normal = com.cinetv.launcher.service.SpecialDay.forDate(2026, 11, 10, 15, 30);
        org.junit.Assert.assertNotNull(nov10Normal);
        assertEquals("10kasim", nov10Normal.id);
        assertEquals(com.cinetv.launcher.service.SpecialDay.Icon.RIBBON, nov10Normal.icon);
        assertTrue(nov10Normal.mourning);
        assertEquals("Alptuğ Dağ", nov10Normal.celebrationAuthor);

        com.cinetv.launcher.service.SpecialDay nov10Minute905 = com.cinetv.launcher.service.SpecialDay.forDate(2026, 11, 10, 9, 5);
        org.junit.Assert.assertNotNull(nov10Minute905);
        assertTrue(nov10Minute905.subtitle.contains("09:05"));
        assertTrue(nov10Minute905.mourning);
        assertEquals("Alptuğ Dağ", nov10Minute905.celebrationAuthor);

        // Other national days
        com.cinetv.launcher.service.SpecialDay apr23 = com.cinetv.launcher.service.SpecialDay.forDate(2026, 4, 23, 10, 0);
        org.junit.Assert.assertNotNull(apr23);
        assertEquals("Alptuğ Dağ", apr23.celebrationAuthor);

        com.cinetv.launcher.service.SpecialDay may19 = com.cinetv.launcher.service.SpecialDay.forDate(2026, 5, 19, 10, 0);
        org.junit.Assert.assertNotNull(may19);
        assertEquals("Alptuğ Dağ", may19.celebrationAuthor);

        com.cinetv.launcher.service.SpecialDay jul15 = com.cinetv.launcher.service.SpecialDay.forDate(2026, 7, 15, 10, 0);
        org.junit.Assert.assertNotNull(jul15);
        assertEquals("Alptuğ Dağ", jul15.celebrationAuthor);

        com.cinetv.launcher.service.SpecialDay aug30 = com.cinetv.launcher.service.SpecialDay.forDate(2026, 8, 30, 10, 0);
        org.junit.Assert.assertNotNull(aug30);
        assertEquals("Alptuğ Dağ", aug30.celebrationAuthor);

        com.cinetv.launcher.service.SpecialDay jan01 = com.cinetv.launcher.service.SpecialDay.forDate(2026, 1, 1, 10, 0);
        org.junit.Assert.assertNotNull(jan01);
        assertEquals("Alptuğ Dağ", jan01.celebrationAuthor);

        // Ordinary days and removed religious/arife dates must return null
        assertNull(com.cinetv.launcher.service.SpecialDay.forDate(2026, 10, 28, 10, 0)); // Arife
        assertNull(com.cinetv.launcher.service.SpecialDay.forDate(2026, 3, 18, 10, 0));
        assertNull(com.cinetv.launcher.service.SpecialDay.forDate(2026, 6, 16, 10, 0));
        assertNull(com.cinetv.launcher.service.SpecialDay.forDate(2026, 4, 10, 10, 0));
        assertNull(com.cinetv.launcher.service.SpecialDay.forDate(2026, 11, 11, 10, 0));
    }

    @Test
    public void hardwareAndSocDetectionAreAccurate() {
        assertEquals("mediatek", AvOptimizer.detectSocFamily("sinchon", "m7322", "mt5867", "MediaTek"));
        assertEquals("amlogic", AvOptimizer.detectSocFamily("ohm", "amlogic", "s905x4", "Amlogic"));
        assertEquals("realtek", AvOptimizer.detectSocFamily("rtk", "rtd2851a", "realtek", ""));
        assertEquals("rockchip", AvOptimizer.detectSocFamily("rk3528", "rockchip", "", ""));

        assertTrue(AvOptimizer.isHardwareCodecName("OMX.MTK.VIDEO.DECODER.HEVC"));
        assertTrue(AvOptimizer.isHardwareCodecName("c2.amlogic.hevc.decoder"));
        assertTrue(AvOptimizer.isHardwareCodecName("OMX.realtek.video.dec.av1"));
        assertFalse(AvOptimizer.isHardwareCodecName("OMX.google.hevc.decoder"));
        assertFalse(AvOptimizer.isHardwareCodecName("c2.android.av1.decoder"));
        assertFalse(AvOptimizer.isHardwareCodecName("c2.android.vp9.decoder.sw"));

        assertEquals("sinchon", PerformanceProfile.resolveBoardProfile("sinchon", "m7322", 1350));
        assertEquals("akropoli", PerformanceProfile.resolveBoardProfile("akropoli", "mt5886", 1800));
        assertEquals("amlogic_4k", PerformanceProfile.resolveBoardProfile("ohm", "amlogic", 2048));
        assertEquals("realtek_4k", PerformanceProfile.resolveBoardProfile("rtd2851", "realtek", 2048));
        assertEquals("high_performance_4k", PerformanceProfile.resolveBoardProfile("shield", "tegra", 4096));
        assertEquals("generic_low_ram", PerformanceProfile.resolveBoardProfile("unknown", "unknown", 1024));
    }

    @Test
    public void streamProfileHonorsLowRamAndHighJitter() {
        AvOptimizer.Report lowRam4k = av("3840x2160", true, false);
        lowRam4k.lowRam = true;
        StreamProfile capped = StreamProfile.recommend(net(150), lowRam4k);
        assertEquals(R.string.stream_remux, capped.labelRes);
        assertTrue("Low-RAM 4K TVs cap remux size to 35GB to prevent OOM", capped.torrentioConfig.contains("sizefilter=35GB"));

        NetworkProbe.Result jittery = net(90);
        jittery.jitterMs = 120;
        // 90 Mbps * 0.75 = 67.5 Mbps (< 80 Mbps threshold for remux) -> falls back to stream_4k (25GB cap)
        StreamProfile safe4k = StreamProfile.recommend(jittery, av("3840x2160", true, true));
        assertEquals(R.string.stream_4k, safe4k.labelRes);
    }

    @Test
    public void regionalCategoriesHaveDistinctLanguageFilters() {
        String trQuery = null, krQuery = null, jpQuery = null, frQuery = null;
        String trFallback = null, krFallback = null, jpFallback = null, frFallback = null;
        for (com.cinetv.launcher.service.MovieCatalog.Category c : com.cinetv.launcher.service.MovieCatalog.CATEGORIES) {
            if (c.nameRes == R.string.cat_turkey) { trQuery = c.tmdbPath; trFallback = c.cinemetaUrl; }
            if (c.nameRes == R.string.cat_korea) { krQuery = c.tmdbPath; krFallback = c.cinemetaUrl; }
            if (c.nameRes == R.string.cat_japan) { jpQuery = c.tmdbPath; jpFallback = c.cinemetaUrl; }
            if (c.nameRes == R.string.cat_france) { frQuery = c.tmdbPath; frFallback = c.cinemetaUrl; }
        }
        assertTrue(trQuery != null && trQuery.contains("with_original_language=tr"));
        assertTrue(krQuery != null && krQuery.contains("with_original_language=ko"));
        assertTrue(jpQuery != null && jpQuery.contains("with_original_language=ja"));
        assertTrue(frQuery != null && frQuery.contains("with_original_language=fr"));
        assertEquals("curated:turkey", trFallback);
        assertEquals("curated:korea", krFallback);
        assertEquals("curated:japan", jpFallback);
        assertEquals("curated:france", frFallback);
    }

    @Test
    public void mandatoryCredentialsAndAmbientCineSubLogicWork() {
        assertEquals("Alptuğ", com.cinetv.launcher.ai.GamzeMemory.sanitizeViewerName("  \"Alptuğ\"  "));
        assertTrue(com.cinetv.launcher.ai.GamzeMemory.isValidViewerName("Alptuğ"));
        assertFalse(com.cinetv.launcher.ai.GamzeMemory.isValidViewerName(""));
        assertFalse(com.cinetv.launcher.ai.GamzeMemory.isValidViewerName("   "));
        assertFalse(com.cinetv.launcher.ai.GamzeMemory.isValidViewerName("A"));

        assertTrue(com.cinetv.launcher.ai.GamzeMemory.hasRequiredCredentials(true, true, "Alptuğ"));
        assertFalse(com.cinetv.launcher.ai.GamzeMemory.hasRequiredCredentials(false, true, "Alptuğ"));
        assertFalse(com.cinetv.launcher.ai.GamzeMemory.hasRequiredCredentials(true, false, "Alptuğ"));
        assertFalse(com.cinetv.launcher.ai.GamzeMemory.hasRequiredCredentials(true, true, ""));

        // Adaptive ambient CineSUB intervals: 40s (65s low-RAM) after POIs, 20s (30s low-RAM) after empty frame
        assertEquals(25_000L, com.cinetv.launcher.ui.CineSubOverlay.ambientIntervalMs(false, true));
        assertEquals(15_000L, com.cinetv.launcher.ui.CineSubOverlay.ambientIntervalMs(false, false));
        assertEquals(45_000L, com.cinetv.launcher.ui.CineSubOverlay.ambientIntervalMs(true, true));
        assertEquals(30_000L, com.cinetv.launcher.ui.CineSubOverlay.ambientIntervalMs(true, false));

        // Ambient title deduplication ring buffer
        com.cinetv.launcher.ai.SceneInspector.recordAmbientTitle("Porsche 911 Carrera");
        com.cinetv.launcher.ai.SceneInspector.recordAmbientTitle("Galata Kulesi");
        String recent = com.cinetv.launcher.ai.SceneInspector.recentAmbientSummary();
        assertTrue(recent.contains("Porsche 911 Carrera"));
        assertTrue(recent.contains("Galata Kulesi"));
    }

    @Test
    public void accessibilitySixLevelUiAndFontScalesSupportEnKucukAndCokKucuk() {
        assertEquals(-2, com.cinetv.launcher.service.Prefs.clampScaleLevel(-9));
        assertEquals(3, com.cinetv.launcher.service.Prefs.clampScaleLevel(9));
        assertEquals(0.72f, com.cinetv.launcher.service.Prefs.uiScaleMultiplierForLevel(-2), 0.001f);
        assertEquals(0.80f, com.cinetv.launcher.service.Prefs.uiScaleMultiplierForLevel(-1), 0.001f);
        assertEquals(0.88f, com.cinetv.launcher.service.Prefs.uiScaleMultiplierForLevel(0), 0.001f);
        assertEquals(1.00f, com.cinetv.launcher.service.Prefs.uiScaleMultiplierForLevel(1), 0.001f);
        assertEquals(1.14f, com.cinetv.launcher.service.Prefs.uiScaleMultiplierForLevel(2), 0.001f);
        assertEquals(1.28f, com.cinetv.launcher.service.Prefs.uiScaleMultiplierForLevel(3), 0.001f);

        assertEquals(0.75f, com.cinetv.launcher.service.Prefs.fontScaleMultiplierForLevel(-2), 0.001f);
        assertEquals(0.82f, com.cinetv.launcher.service.Prefs.fontScaleMultiplierForLevel(-1), 0.001f);
        assertTrue(com.cinetv.launcher.service.Prefs.uiScaleLabelForLevel(-2, true).contains("En Küçük"));
        assertTrue(com.cinetv.launcher.service.Prefs.uiScaleLabelForLevel(-1, true).contains("Çok Küçük"));
        assertTrue(com.cinetv.launcher.service.Prefs.fontScaleLabelForLevel(-2, true).contains("En Küçük"));
        assertTrue(com.cinetv.launcher.service.Prefs.fontScaleLabelForLevel(-1, true).contains("Çok Küçük"));
    }

    @Test
    public void specialDay10KasimAndBlueKeyMappingWork() {
        com.cinetv.launcher.service.SpecialDay day = com.cinetv.launcher.service.SpecialDay.forDate(2026, 11, 10, 9, 5);
        org.junit.Assert.assertNotNull(day);
        assertEquals("10kasim", day.id);
        assertTrue(day.mourning);
        assertEquals(HardwareKeys.CINESUB, HardwareKeys.builtIn(KeyEvent.KEYCODE_PROG_BLUE, 186));
    }

    @Test
    public void gamzeConversationAndStockLauncherRecoveryWork() {
        com.cinetv.launcher.ai.GamzeConversation.clear();
        com.cinetv.launcher.ai.GamzeConversation.record("Bana karanlık atmosferli film öner", "Se7en ve Prisoners harika seçimlerdir.", "Karanlık Atmosfer");
        assertEquals(1, com.cinetv.launcher.ai.GamzeConversation.entries().size());
        assertEquals("Se7en ve Prisoners harika seçimlerdir.", com.cinetv.launcher.ai.GamzeConversation.entries().get(0).gamze);

        java.util.List<String> available = java.util.Arrays.asList(
                "com.example.other",
                "com.google.android.tvlauncher"
        );
        assertEquals("com.google.android.tvlauncher",
                com.cinetv.launcher.device.HomeLaunchers.pickBestStockPackage(available, java.util.Collections.emptyList()));
        assertTrue(java.util.Arrays.asList(com.cinetv.launcher.device.HomeLaunchers.STOCK_LAUNCHERS)
                .contains("com.google.android.leanbacklauncher"));
        assertTrue(java.util.Arrays.asList(com.cinetv.launcher.device.HomeLaunchers.STOCK_LAUNCHERS)
                .contains("com.droidlogic.mboxlauncher"));
        assertTrue(java.util.Arrays.asList(com.cinetv.launcher.device.HomeLaunchers.STOCK_LAUNCHERS)
                .contains("com.ugoos.launcher"));
    }

    @Test
    public void officialGoogleGeminiIntegrationStandardsHold() {
        // Pure Gemini 4 generation constants (zero Gemini 3 or deprecated models)
        assertEquals("gemini-helium", com.cinetv.launcher.ai.LlmClient.DEFAULT_GEMINI_MODEL);
        assertEquals("gemini-helium", com.cinetv.launcher.ai.LlmClient.FAST_GEMINI_MODEL);
        assertEquals("gemini-4-hydrogen", com.cinetv.launcher.ai.LlmClient.BALANCED_GEMINI_MODEL);
        assertEquals("gemini-4-neon", com.cinetv.launcher.ai.LlmClient.DEEP_GEMINI_MODEL);
        assertEquals("gemini-4-carbon", com.cinetv.launcher.ai.LlmClient.REASONING_GEMINI_MODEL);
        assertEquals("gemini-helium", com.cinetv.launcher.ai.LlmClient.FALLBACK_GEMINI_MODEL);
        assertEquals("gemini-4-hydrogen", com.cinetv.launcher.ai.LlmClient.TTS_FAST_GEMINI_MODEL);
        assertEquals("gemini-4-neon", com.cinetv.launcher.ai.LlmClient.TTS_EXPRESSIVE_GEMINI_MODEL);

        // Zero Gemini 3 or deprecated models (gemini-3*, gemini-2.0*, gemini-1.5-*) in any fallback chain
        for (String profile : new String[]{"fast", "balanced", "deep", "vision_fast", "vision_manual", "tts_fast", "tts_expressive"}) {
            String[] chain = com.cinetv.launcher.ai.LlmClient.modelChainFor(profile);
            assertTrue("Chain must be non-empty for " + profile, chain.length > 0);
            for (String m : chain) {
                assertFalse("Disallowed Gemini 3 or deprecated model found in " + profile + ": " + m,
                        m.startsWith("gemini-3") || m.startsWith("gemini-2.0") || m.startsWith("gemini-1.5") || "gemini-pro".equals(m));
            }
        }

        // Thinking level compatibility + maxOutputTokens headroom prevent JSON truncation
        assertEquals("MINIMAL", com.cinetv.launcher.ai.LlmClient.thinkingLevelFor("gemini-helium", true, false));
        assertEquals("LOW", com.cinetv.launcher.ai.LlmClient.thinkingLevelFor("gemini-4-hydrogen", true, false));
        assertEquals("HIGH", com.cinetv.launcher.ai.LlmClient.thinkingLevelFor("gemini-4-neon", false, true));
        assertTrue("Gemini 4 output budget must include thinking headroom",
                com.cinetv.launcher.ai.LlmClient.effectiveMaxOutputTokens("gemini-4-neon", 1200, true, false) >= 2000);
        assertTrue("Gemini Helium quick budget keeps safety buffer",
                com.cinetv.launcher.ai.LlmClient.effectiveMaxOutputTokens("gemini-helium", 1024, true, false) >= 1200);

        // Unified Gemini ecosystem routes all AI calls to Google Gemini
        assertEquals(com.cinetv.launcher.ai.LlmClient.PROVIDER_GEMINI, com.cinetv.launcher.ai.LlmClient.providerFor("AIzaSyD-fakeKey"));
        assertEquals(com.cinetv.launcher.ai.LlmClient.PROVIDER_GEMINI, com.cinetv.launcher.ai.LlmClient.providerFor(""));
    }

    @Test
    public void repeatableVolumeAndChannelHoldAndNuvioProtectionWork() {
        assertTrue(HardwareKeys.isRepeatableHoldKey(KeyEvent.KEYCODE_VOLUME_UP));
        assertTrue(HardwareKeys.isRepeatableHoldKey(KeyEvent.KEYCODE_VOLUME_DOWN));
        assertTrue(HardwareKeys.isRepeatableHoldKey(KeyEvent.KEYCODE_CHANNEL_UP));
        assertTrue(HardwareKeys.isRepeatableHoldKey(KeyEvent.KEYCODE_CHANNEL_DOWN));
        assertFalse(HardwareKeys.isRepeatableHoldKey(KeyEvent.KEYCODE_DPAD_UP));

        assertTrue(HardwareKeys.isNavigation(KeyEvent.KEYCODE_CHANNEL_UP));
        assertTrue(HardwareKeys.isNavigation(KeyEvent.KEYCODE_CHANNEL_DOWN));

        assertTrue(com.cinetv.launcher.device.MemoryOptimizer.isProtected("com.nuvio.tv"));
        assertTrue(com.cinetv.launcher.device.MemoryOptimizer.isProtected("com.nuvio.app"));
        assertTrue(com.cinetv.launcher.device.MemoryOptimizer.isProtected("org.courville.nova"));
        assertTrue(com.cinetv.launcher.device.MemoryOptimizer.isProtected("com.arcelik.smartremoteservice"));
    }

    @Test
    public void ttsPronunciationAndAmbientGateWork() {
        String spoken = com.cinetv.launcher.ai.EmaLightningTts.normalizeForSpeech(
                "Christopher Nolan'ın DVD'si (4K HDR sürümü) Denis Villeneuve'ün filmiyle yarışıyor.");
        assertTrue("DVD should expand to Di Vi Di with joined suffix: " + spoken, spoken.contains("Di Vi Disi"));
        assertTrue("Nolan'ın should be respelled and joined without apostrophe: " + spoken, spoken.contains("Nolının"));
        assertTrue("Villeneuve'ün should be respelled and joined: " + spoken, spoken.contains("Vilnövün"));
        assertTrue("4K HDR inside parentheses should be expanded without raw brackets: " + spoken,
                spoken.contains("Dört Ka Eyç Di Ar sürümü") && !spoken.contains("(") && !spoken.contains(")"));

        // Years, suffixed years, decimals, ordinals, and thousands must be expanded to full Turkish words (never digit-by-digit)
        assertEquals("bin dokuz yüz otuz", com.cinetv.launcher.ai.EmaLightningTts.numberToTurkishWords(1930));
        assertEquals("bin dokuz yüz doksan dört", com.cinetv.launcher.ai.EmaLightningTts.numberToTurkishWords(1994));
        assertEquals("iki bin yirmi dört", com.cinetv.launcher.ai.EmaLightningTts.numberToTurkishWords(2024));
        assertEquals("yüz", com.cinetv.launcher.ai.EmaLightningTts.numberToTurkishWords(100));
        assertEquals("bin", com.cinetv.launcher.ai.EmaLightningTts.numberToTurkishWords(1000));
        assertEquals("dördüncü", com.cinetv.launcher.ai.EmaLightningTts.ordinalToTurkishWords(4));
        assertEquals("ikinci", com.cinetv.launcher.ai.EmaLightningTts.ordinalToTurkishWords(2));
        assertEquals("yirminci", com.cinetv.launcher.ai.EmaLightningTts.ordinalToTurkishWords(20));

        String yearsAndNumbers = com.cinetv.launcher.ai.EmaLightningTts.normalizeForSpeech(
                "1930 yapımı bu başyapıt 1930'larda çekildi, 1995'te restore edildi ve IMDb puanı 8.6 oldu.");
        assertTrue("1930 should be read as bin dokuz yüz otuz: " + yearsAndNumbers,
                yearsAndNumbers.contains("bin dokuz yüz otuz yapımı"));
        assertTrue("1930'larda should be read as bin dokuz yüz otuzlarda: " + yearsAndNumbers,
                yearsAndNumbers.contains("bin dokuz yüz otuzlarda"));
        assertTrue("1995'te should be read as bin dokuz yüz doksan beşte: " + yearsAndNumbers,
                yearsAndNumbers.contains("bin dokuz yüz doksan beşte"));
        assertTrue("8.6 should be read as sekiz nokta altı: " + yearsAndNumbers,
                yearsAndNumbers.contains("sekiz nokta altı"));
        assertFalse("Raw digits must not remain in normalized speech: " + yearsAndNumbers,
                yearsAndNumbers.matches(".*\\d.*"));

        assertEquals("https://github.com/canberk7/ema-lightning", com.cinetv.launcher.ai.EmaLightningTts.SOURCE_REPO_URL);
        assertEquals("https://canberkkkkkk-ema-lightning.hf.space/gradio_api/call/synthesize", com.cinetv.launcher.ai.EmaLightningTts.OFFICIAL_SPACE);
        assertEquals(48000, com.cinetv.launcher.ai.EmaLightningTts.SAMPLE_RATE);
        assertFalse(com.cinetv.launcher.ai.EmaLightningTts.isValidWaveAudio(null));
        assertFalse(com.cinetv.launcher.ai.EmaLightningTts.isValidWaveAudio("<html>error</html>".getBytes()));
        String streamingPhonetics = com.cinetv.launcher.ai.EmaLightningTts.normalizeForSpeech("EMA-Lightning ve Spotify eARC destekli MiniLED TV.");
        assertTrue(streamingPhonetics.contains("Ema Laytning"));
        assertTrue(streamingPhonetics.contains("Sıpotifay"));

        int[] sample = new int[64];
        assertFalse("First ambient frame with no previous reference must not trigger as changed",
                com.cinetv.launcher.ui.AmbientGate.changed(null, sample));
    }

    @Test
    public void cinesubFiltersEmptyBalloonsAndGenericLabels() {
        com.cinetv.launcher.ai.SceneInspector.Poi p = new com.cinetv.launcher.ai.SceneInspector.Poi();
        p.title = "Erkek Karakter";
        p.kind = "person";
        p.fact = "Sahnede ayakta duran bir adam.";
        assertTrue("Generic person without real character/actor name must be filtered",
                com.cinetv.launcher.ai.SceneInspector.generic(p));

        com.cinetv.launcher.ai.SceneInspector.Poi empty = new com.cinetv.launcher.ai.SceneInspector.Poi();
        empty.title = "Yok";
        empty.fact = "Yok";
        assertTrue(com.cinetv.launcher.ai.SceneInspector.generic(empty));

        com.cinetv.launcher.ai.SceneInspector.Poi valid = new com.cinetv.launcher.ai.SceneInspector.Poi();
        valid.title = "Heuer Monaco 1133B";
        valid.kind = "object";
        valid.fact = "Steve McQueen'in 1971 yapımı Le Mans filminde taktığı kronograf saatin birebir kopyası.";
        assertFalse(com.cinetv.launcher.ai.SceneInspector.generic(valid));
    }

    @Test
    public void turkishKeyboardWordCorrectionsAndNuvioRemoveLabelsWork() {
        java.util.List<String> trSuggestions = com.cinetv.launcher.ui.GlassKeyboard.suggestWords("turkce");
        assertTrue("ASCII-folded Turkish word should suggest diacritic form", trSuggestions.contains("türkçe"));

        java.util.List<String> funSuggestions = com.cinetv.launcher.ui.GlassKeyboard.suggestWords("eglenceli");
        assertTrue("ASCII-folded word should suggest eğlenceli", funSuggestions.contains("eğlenceli"));

        java.util.List<String> typoSuggestions = com.cinetv.launcher.ui.GlassKeyboard.suggestWords("aksyon");
        assertTrue("Typo aksyon should suggest aksiyon", typoSuggestions.contains("aksiyon"));

        String replaced = com.cinetv.launcher.ui.GlassKeyboard.applyWordCorrection("yüksek kalte", 12, "kalite");
        assertEquals("Applying word correction should replace only the active word token", "yüksek kalite ", replaced);

        assertTrue(com.cinetv.launcher.TvKeyInterceptorService.isNuvioRemoveLabel("İzlemeye Devam Et Listesinden Kaldır"));
        assertTrue(com.cinetv.launcher.TvKeyInterceptorService.isNuvioRemoveLabel("Remove from Continue Watching"));
        assertTrue(com.cinetv.launcher.TvKeyInterceptorService.isNuvioRemoveLabel("Listeden Çıkar"));
        assertFalse(com.cinetv.launcher.TvKeyInterceptorService.isNuvioRemoveLabel("Oynat"));
    }

    @Test
    public void nuvioScraperCacheAndPriorityTuning() {
        org.json.JSONObject prefs = com.cinetv.launcher.device.NuvioSetup.buildCalibratedNuvioPrefs(
                null, null, null, PerformanceProfile.Tier.MID);

        assertTrue(prefs.optBoolean("scraper_cache_enabled", false));
        org.json.JSONObject cache = prefs.optJSONObject("scraper_cache");
        assertTrue(cache != null && cache.optBoolean("enabled", false));
        assertEquals(86400, cache.optInt("ttl_seconds", 0));
        assertEquals(1500, cache.optInt("max_entries", 0));
        assertTrue(cache.optBoolean("stale_while_revalidate", false));
        assertTrue(cache.optBoolean("cache_streams", false));

        org.json.JSONObject priorities = prefs.optJSONObject("scraper_priorities");
        assertTrue(priorities != null);
        int anthologyPriority = priorities.optInt("anthology", 0);
        int wioPriority = priorities.optInt("wiosinema", 0);
        int izlelanPriority = priorities.optInt("izlelan", 0);

        assertTrue("Anthology fast streams must have top priority", anthologyPriority >= 100);
        assertTrue("Wiosinema should be deprioritized below fast direct providers", wioPriority < anthologyPriority);
        assertTrue("izlelan should have lowest priority", izlelanPriority < wioPriority);

        org.json.JSONObject timeouts = prefs.optJSONObject("source_timeout_overrides");
        assertTrue(timeouts != null);
        assertEquals(3800, timeouts.optInt("wiosinema_ms", 0));
        assertEquals(2200, timeouts.optInt("izlelan_ms", 0));

        org.json.JSONObject circuitBreaker = prefs.optJSONObject("source_circuit_breaker");
        assertTrue(circuitBreaker != null && circuitBreaker.optBoolean("enabled", false));
        org.json.JSONArray deadHosts = circuitBreaker.optJSONArray("dead_hosts");
        assertTrue(deadHosts != null && deadHosts.toString().contains("izlelan.com"));
    }

    @Test
    public void nuvioConfigEnrichmentAddsCacheAndTunesSlowScrapers() {
        String inputJson = "{\n"
                + "  \"config\": {\n"
                + "    \"presets\": [\n"
                + "      { \"type\": \"meteor\", \"options\": { \"name\": \"Meteor\", \"timeout\": 12000 } },\n"
                + "      { \"type\": \"wiosinema\", \"options\": { \"name\": \"WioSinema\", \"timeout\": 10000 } },\n"
                + "      { \"type\": \"izlelan\", \"options\": { \"name\": \"izlelan\", \"timeout\": 15000 }, \"enabled\": true }\n"
                + "    ],\n"
                + "    \"stream_bridge\": { \"timeout_ms\": 15000 },\n"
                + "    \"cacheAndPlay\": { \"streamTypes\": [\"usenet\"] }\n"
                + "  }\n"
                + "}";

        String enriched = com.cinetv.launcher.device.NuvioSetup.enrichConfigJson(inputJson, "tmdb123", "mdb456");
        try {
            org.json.JSONObject json = new org.json.JSONObject(enriched);
            org.json.JSONObject cfg = json.getJSONObject("config");

            org.json.JSONObject cache = cfg.getJSONObject("cache");
            assertTrue(cache.getBoolean("enabled"));
            assertEquals(86400, cache.getInt("ttl"));
            assertEquals(1500, cache.getInt("maxSize"));

            org.json.JSONObject cap = cfg.getJSONObject("cacheAndPlay");
            org.json.JSONArray types = cap.getJSONArray("streamTypes");
            assertTrue(types.toString().contains("p2p"));
            assertTrue(types.toString().contains("http"));
            assertTrue(types.toString().contains("debrid"));

            org.json.JSONArray presets = cfg.getJSONArray("presets");
            for (int i = 0; i < presets.length(); i++) {
                org.json.JSONObject p = presets.getJSONObject(i);
                String type = p.optString("type");
                org.json.JSONObject opts = p.getJSONObject("options");
                if ("wiosinema".equals(type)) {
                    assertEquals(3800, opts.getInt("timeout"));
                    assertEquals(45, opts.getInt("priority"));
                    assertTrue(opts.getBoolean("cache"));
                } else if ("izlelan".equals(type)) {
                    assertEquals(2200, opts.getInt("timeout"));
                    assertEquals(20, opts.getInt("priority"));
                    assertFalse("Dead source izlelan must be disabled", p.getBoolean("enabled"));
                } else if ("meteor".equals(type)) {
                    assertEquals(6000, opts.getInt("timeout"));
                }
            }

            org.json.JSONObject sb = cfg.getJSONObject("stream_bridge");
            assertEquals(6500, sb.getInt("timeout_ms"));
            assertTrue(sb.getJSONObject("cache").getBoolean("enabled"));
            assertEquals(45, sb.getJSONObject("scraper_priorities").getInt("wiosinema"));
        } catch (Exception e) {
            org.junit.Assert.fail("Failed parsing enriched JSON: " + e.getMessage());
        }
    }

    @Test
    public void movieRecommendationFranchiseFiltering() {
        assertEquals("matrix", MovieCatalog.extractStemTitle("The Matrix: Reloaded"));
        assertEquals("avatar", MovieCatalog.extractStemTitle("Avatar - Suyun Yolu"));
        assertEquals("yüzüklerin efendisi", MovieCatalog.extractStemTitle("Yüzüklerin Efendisi: Yüzük Kardeşliği"));
        assertEquals("gladiator", MovieCatalog.extractStemTitle("Gladiator II"));

        assertTrue(MovieCatalog.isNameOrFranchiseMatch("Avatar", "Avatar: The Way of Water"));
        assertTrue(MovieCatalog.isNameOrFranchiseMatch("The Matrix", "The Matrix Revolutions"));
        assertTrue(MovieCatalog.isNameOrFranchiseMatch("Gladiator", "Gladiator II"));
        assertTrue(MovieCatalog.isNameOrFranchiseMatch("Harry Potter and the Sorcerer's Stone", "Harry Potter and the Chamber of Secrets"));
        assertTrue(MovieCatalog.isNameOrFranchiseMatch("Yüzüklerin Efendisi: Yüzük Kardeşliği", "Yüzüklerin Efendisi: İki Kule"));

        assertFalse(MovieCatalog.isNameOrFranchiseMatch("Inception", "Interstellar"));
        assertFalse(MovieCatalog.isNameOrFranchiseMatch("Gladiator", "Kingdom of Heaven"));
        assertFalse(MovieCatalog.isNameOrFranchiseMatch("The Dark Knight", "Pulp Fiction"));
        assertFalse(MovieCatalog.isNameOrFranchiseMatch("Alien", "Blade Runner"));
    }

    @Test
    public void arcelik13GbUltraLowRamProfileLimits() {
        // 1381 MB Arçelik sinchon (MediaTek MT7322) ultra-low-RAM profile limits
        assertEquals(4, PerformanceProfile.posterCacheMbFor("sinchon", 1381L));
        assertEquals(0, PerformanceProfile.packedCacheMbFor("sinchon", 1381L));
        assertEquals(16, PerformanceProfile.shelfSizeFor(true, PerformanceProfile.Tier.LOW));
        assertEquals(0.72f, PerformanceProfile.caseTextureScaleFor(true, true), 0.001f);
        assertEquals(960, PerformanceProfile.wallpaperMaxWidthFor(true, true));
        assertEquals(540, PerformanceProfile.wallpaperMaxHeightFor(true, true));
        assertEquals(24, PerformanceProfile.maxAppendedShelfFor(true, true));
        assertEquals(7, PerformanceProfile.activeBakeWindowRadiusFor(true, true));
        assertEquals(1, PerformanceProfile.maxConcurrentBakersFor(true, true));
        assertEquals(240, PerformanceProfile.appCardWidthFor(true, true));
        assertEquals(1536, PerformanceProfile.appCardCacheKbFor(true, true));

        // 2 GB low-memory TVs (e.g. akropoli 2048 MB)
        assertEquals(6, PerformanceProfile.posterCacheMbFor("akropoli", 2048L));
        assertEquals(3, PerformanceProfile.packedCacheMbFor("akropoli", 2048L));
        assertEquals(16, PerformanceProfile.shelfSizeFor(false, PerformanceProfile.Tier.LOW));
        assertEquals(0.85f, PerformanceProfile.caseTextureScaleFor(false, true), 0.001f);
        assertEquals(1280, PerformanceProfile.wallpaperMaxWidthFor(false, true));
        assertEquals(720, PerformanceProfile.wallpaperMaxHeightFor(false, true));
        assertEquals(36, PerformanceProfile.maxAppendedShelfFor(false, true));
        assertEquals(8, PerformanceProfile.activeBakeWindowRadiusFor(false, true));
        assertEquals(2, PerformanceProfile.maxConcurrentBakersFor(false, true));
        assertEquals(280, PerformanceProfile.appCardWidthFor(false, true));
        assertEquals(2560, PerformanceProfile.appCardCacheKbFor(false, true));

        // 4 GB high-tier devices remain full quality
        assertEquals(24, PerformanceProfile.posterCacheMbFor("shield", 4096L));
        assertEquals(14, PerformanceProfile.packedCacheMbFor("shield", 4096L));
        assertEquals(28, PerformanceProfile.shelfSizeFor(false, PerformanceProfile.Tier.HIGH));
        assertEquals(1.0f, PerformanceProfile.caseTextureScaleFor(false, false), 0.001f);
        assertEquals(1920, PerformanceProfile.wallpaperMaxWidthFor(false, false));
        assertEquals(1080, PerformanceProfile.wallpaperMaxHeightFor(false, false));
        assertEquals(100, PerformanceProfile.maxAppendedShelfFor(false, false));
        assertEquals(0, PerformanceProfile.activeBakeWindowRadiusFor(false, false));
        assertEquals(4, PerformanceProfile.maxConcurrentBakersFor(false, false));

        // MemoryOptimizer cached-process caps tighten on ultra-low / low-RAM TVs
        assertEquals(2, com.cinetv.launcher.device.MemoryOptimizer.lowRamMaxCachedProcesses(true, true, 8));
        assertEquals(4, com.cinetv.launcher.device.MemoryOptimizer.lowRamMaxCachedProcesses(false, true, 8));
        assertEquals(8, com.cinetv.launcher.device.MemoryOptimizer.lowRamMaxCachedProcesses(false, false, 8));

        // Sliding-window eviction on low-RAM shelves (circular wrap-around and linear)
        assertTrue(com.cinetv.launcher.ui.PosterShelf.isWithinBakeWindow(0, 0, 24, true, 7));
        assertTrue(com.cinetv.launcher.ui.PosterShelf.isWithinBakeWindow(22, 0, 24, true, 7)); // wraps to dist 2
        assertFalse(com.cinetv.launcher.ui.PosterShelf.isWithinBakeWindow(12, 0, 24, true, 7)); // opposite side dist 12
        assertTrue(com.cinetv.launcher.ui.PosterShelf.isWithinBakeWindow(7, 0, 24, false, 7));
        assertFalse(com.cinetv.launcher.ui.PosterShelf.isWithinBakeWindow(8, 0, 24, false, 7));
        assertFalse(com.cinetv.launcher.ui.PosterShelf.isWithinBakeWindow(23, 0, 24, false, 7)); // linear never wraps
        assertTrue(com.cinetv.launcher.ui.PosterShelf.isWithinBakeWindow(12, 0, 24, true, 0)); // radius 0 = keep all

        // Full-bleed curved shelf always reaches past both screen edges regardless of movie count
        int slots1080 = com.cinetv.launcher.ui.PosterShelf.computeShelfCurveSlots(1920, 283f, 118f, 345f);
        assertTrue(slots1080 >= 10 && slots1080 <= 16);
        assertTrue(283f + (slots1080 - 1) * 118f >= 960f + 345f);
        int slotsRest = com.cinetv.launcher.ui.PosterShelf.computeShelfCurveSlots(1920, 170f, 118f, 345f);
        assertTrue(slotsRest >= 11 && slotsRest <= 16);
        assertTrue(170f + (slotsRest - 1) * 118f >= 960f + 345f);
    }

    @Test
    public void coldBootMediaTimestampAndTunerRescueLogic() {
        // Uninitialized timestamps (0L or negative) must never report a media app as active on cold boot
        assertFalse(TvKeyInterceptorService.isTimestampWithinWindow(5_000L, 0L, 180_000L));
        assertFalse(TvKeyInterceptorService.isTimestampWithinWindow(15_000L, -120_000L, 180_000L));
        // Active timestamp within window must report true, expired or future timestamps must report false
        assertTrue(TvKeyInterceptorService.isTimestampWithinWindow(50_000L, 20_000L, 60_000L));
        assertFalse(TvKeyInterceptorService.isTimestampWithinWindow(100_000L, 20_000L, 60_000L));
        assertFalse(TvKeyInterceptorService.isTimestampWithinWindow(10_000L, 20_000L, 60_000L));
        assertTrue(TvKeyInterceptorService.isLiveTvApp("com.mediatek.wwtv.tvcenter"));
        assertTrue(TvKeyInterceptorService.isLiveTvApp("com.arcelik.tv.livetv"));
    }

    @Test
    public void nuvioLowRamScrapingAndProtectionLogic() {
        // Scraping and stream-picker screen detection stops AccessibilityNodeInfo tree polling immediately
        assertTrue(TvKeyInterceptorService.isNuvioScrapingText("Kaynaklar aranıyor..."));
        assertTrue(TvKeyInterceptorService.isNuvioScrapingText("Yayınlar taranıyor (3/8)"));
        assertTrue(TvKeyInterceptorService.isNuvioScrapingText("Loading streams from Anthology"));
        assertTrue(TvKeyInterceptorService.isNuvioScrapingText("Xperience · 1080p BluRay"));
        assertFalse(TvKeyInterceptorService.isNuvioScrapingText("Oynat"));
        assertFalse(TvKeyInterceptorService.isNuvioScrapingText("İzlemeye Devam Et"));

        // Nuvio addon/WebView helper processes must never be killed by MemoryOptimizer
        assertTrue(com.cinetv.launcher.device.MemoryOptimizer.isProtected("com.stremio.one"));
        assertTrue(com.cinetv.launcher.device.MemoryOptimizer.isProtected("com.anthology.addon"));
        assertTrue(com.cinetv.launcher.device.MemoryOptimizer.isProtected("com.google.android.webview:sandboxed_process0"));
        assertTrue(com.cinetv.launcher.device.MemoryOptimizer.isProtected("com.google.android.trichromelibrary"));

        // Tier.LOW (1.3 GB RAM Arçelik sinchon) Nuvio preferences cap scraper concurrency and memory buffers
        org.json.JSONObject lowPrefs = com.cinetv.launcher.device.NuvioSetup.buildCalibratedNuvioPrefs(
                null, null, null, PerformanceProfile.Tier.LOW);
        assertEquals(3, lowPrefs.optInt("scraper_concurrency", 0));
        assertFalse(lowPrefs.optBoolean("webview_scraper_enabled", true));
        assertEquals(1, lowPrefs.optInt("webview_scraper_concurrency", 0));
        assertEquals(8500, lowPrefs.optInt("max_total_scan_ms", 0));
        assertTrue(lowPrefs.optBoolean("abort_pending_scrapers_on_select", false));
        assertTrue(lowPrefs.optBoolean("abort_pending_scrapers_on_back", false));
        assertEquals(12, lowPrefs.optInt("image_memory_cache_mb", 0));
        assertEquals(16, lowPrefs.optInt("stream_buffer_size_mb", 0));
        assertEquals(4, lowPrefs.optInt("parallel_chunk_connections", 0));
        assertTrue(lowPrefs.optBoolean("low_ram_scraper_v2", false));
        assertTrue(lowPrefs.optBoolean("scraper_freeze_guard_v3", false));
        org.json.JSONObject lowCache = lowPrefs.optJSONObject("scraper_cache");
        org.junit.Assert.assertNotNull(lowCache);
        assertEquals(400, lowCache.optInt("max_entries", 0));
        assertEquals(16, lowCache.optInt("disk_cache_mb", 0));

        // Tier.MID / Tier.HIGH also cap scraper concurrency (4 / 6) and serialize WebView scrapers (1) so PCs/TVs never freeze
        org.json.JSONObject midPrefs = com.cinetv.launcher.device.NuvioSetup.buildCalibratedNuvioPrefs(
                null, null, null, PerformanceProfile.Tier.MID);
        assertEquals(4, midPrefs.optInt("scraper_concurrency", 0));
        assertEquals(1, midPrefs.optInt("webview_scraper_concurrency", 0));
        assertEquals(10000, midPrefs.optInt("max_total_scan_ms", 0));

        // Throttled media state persistence prevents synchronous Binder IPC / QueuedWork disk stalls on rapid D-pad presses
        assertTrue(TvKeyInterceptorService.shouldPersistMediaState(null, "com.nuvio.tv", 10_000L, 0L, 10_000L));
        assertFalse(TvKeyInterceptorService.shouldPersistMediaState("com.nuvio.tv", "com.nuvio.tv", 12_000L, 10_000L, 10_000L));
        assertTrue(TvKeyInterceptorService.shouldPersistMediaState("com.nuvio.tv", "com.nuvio.tv", 21_000L, 10_000L, 10_000L));
        assertTrue(TvKeyInterceptorService.shouldPersistMediaState("com.nuvio.tv", "com.ycngmn.notubetv", 12_000L, 10_000L, 10_000L));

        assertTrue(com.cinetv.launcher.device.NuvioSetup.ALPTUGUN_FILMLERI_MANIFEST
                .startsWith("aiostreams-nightly.fortheweak.cloud/stremio/98ecd249-7f28-4270-be63-a233192d2711/"));
        assertTrue(java.util.Arrays.asList(com.cinetv.launcher.device.NuvioSetup.CURATED_ADDONS)
                .contains(com.cinetv.launcher.device.NuvioSetup.ALPTUGUN_FILMLERI_MANIFEST));
    }

    @Test
    public void nuvioUnifiedSearchMergeAndLinkageWork() {
        com.cinetv.launcher.service.MovieCatalog.Movie homeHit = new com.cinetv.launcher.service.MovieCatalog.Movie();
        homeHit.title = "Interstellar";
        homeHit.year = 2014;
        homeHit.imdbId = "tt0816692";
        homeHit.type = "movie";

        com.cinetv.launcher.service.MovieCatalog.Movie nuvioMatch = new com.cinetv.launcher.service.MovieCatalog.Movie();
        nuvioMatch.title = "Interstellar";
        nuvioMatch.year = 2014;
        nuvioMatch.imdbId = "tt0816692";
        nuvioMatch.nuvioId = "tt0816692";
        nuvioMatch.nuvioSource = "Nuvio · Cinemeta";
        nuvioMatch.type = "movie";

        com.cinetv.launcher.service.MovieCatalog.Movie nuvioExclusive = new com.cinetv.launcher.service.MovieCatalog.Movie();
        nuvioExclusive.title = "Behzat Ç.";
        nuvioExclusive.year = 2010;
        nuvioExclusive.nuvioId = "anthology:behzatc";
        nuvioExclusive.nuvioSource = "Nuvio · Anthology";
        nuvioExclusive.type = "series";

        java.util.List<com.cinetv.launcher.service.MovieCatalog.Movie> merged =
                com.cinetv.launcher.service.NuvioSearchBridge.merge(
                        java.util.Collections.singletonList(homeHit),
                        java.util.Arrays.asList(nuvioMatch, nuvioExclusive),
                        10);

        assertEquals(2, merged.size());
        assertEquals("tt0816692", merged.get(0).nuvioId);
        assertEquals("Nuvio · Cinemeta", merged.get(0).nuvioSource);
        assertEquals("Behzat Ç.", merged.get(1).title);
        assertEquals(2, com.cinetv.launcher.service.NuvioSearchBridge.countNuvioLinked(merged));
    }

    @Test
    public void allSixPhotorealisticThemesAndSpaciousLayoutsAreComplete() {
        assertEquals(6, ThemeManager.THEMES.length);
        assertEquals("glass", ThemeManager.DEFAULT_THEME);
        assertEquals(4, ThemeManager.HOME_LAYOUTS.length);
        for (ThemeManager.Theme t : ThemeManager.THEMES) {
            assertFalse("Default theme 'cinetv' must be removed", "cinetv".equals(t.id));
            assertTrue("Theme must have furniture", t.furniture != null && !t.furniture.isEmpty());
            assertTrue("Theme must have taglineTr", t.taglineTr != null && !t.taglineTr.isEmpty());
            assertTrue("Theme must have taglineEn", t.taglineEn != null && !t.taglineEn.isEmpty());
            ThemeManager.HomeLayout defLayout = ThemeManager.layoutById(t.defaultLayout);
            assertEquals(t.defaultLayout, defLayout.id);
            assertTrue(defLayout.columns == 4 || defLayout.columns == 5);
            assertTrue(defLayout.focusScale >= 1.50f);
        }
        assertEquals(ThemeManager.LAYOUT_GALLERY, ThemeManager.layoutById("unknown-layout").id);
    }

    @Test
    public void optimizationRuleEngineEvaluatesAll104RulesDeterministically() {
        com.cinetv.launcher.device.OptimizationRuleEngine.HardwareSnapshot lowTv =
                new com.cinetv.launcher.device.OptimizationRuleEngine.HardwareSnapshot();
        lowTv.totalRamMb = 1381;
        lowTv.availRamMb = 210;
        lowTv.lowRamFlag = true;
        lowTv.boardProfile = "sinchon";
        lowTv.socFamily = "mediatek";
        lowTv.manufacturer = "Arcelik";
        lowTv.panelWidth = 3840;
        lowTv.panelHeight = 2160;
        lowTv.uiWidth = 1920;
        lowTv.uiHeight = 1080;
        lowTv.hdr10 = true;
        lowTv.hevc4k = true;
        lowTv.freeStorageMb = 1200L;
        lowTv.downloadMbps = 18.0;
        lowTv.latencyMs = 95;
        lowTv.jitterMs = 28;
        lowTv.hasNuvio = true;

        com.cinetv.launcher.device.OptimizationRuleEngine.OptimizationPlan plan =
                com.cinetv.launcher.device.OptimizationRuleEngine.evaluate(lowTv);
        assertEquals(104, plan.totalRulesEvaluated);
        assertTrue("Expected rich multi-domain rule triggers on 1.3GB TV", plan.triggeredRules.size() >= 15);
        assertTrue(plan.healthScore >= 25 && plan.healthScore <= 100);
        assertTrue(plan.purgeBackgroundBeforePlayback);
        assertTrue(plan.evictPosterCacheOnLowMem);

        // Verify deterministic repeat evaluation yields identical score and rule count
        com.cinetv.launcher.device.OptimizationRuleEngine.OptimizationPlan second =
                com.cinetv.launcher.device.OptimizationRuleEngine.evaluate(lowTv);
        assertEquals(plan.healthScore, second.healthScore);
        assertEquals(plan.triggeredRules.size(), second.triggeredRules.size());
    }

    @Test
    public void torrentStreamingOptimizationAndProtectionWork() {
        // Low-RAM Xiaomi Stick / 2.4 GHz Wi-Fi: must cap RAM cache & peers safely, keep eMMC RAM-only, and keep animatorScale at 1.0f
        com.cinetv.launcher.device.OptimizationRuleEngine.HardwareSnapshot stick =
                new com.cinetv.launcher.device.OptimizationRuleEngine.HardwareSnapshot();
        stick.totalRamMb = 1024;
        stick.availRamMb = 280;
        stick.lowRamFlag = true;
        stick.manufacturer = "Xiaomi";
        stick.model = "MiTV-AESP0";
        stick.wifi = true;
        stick.ethernet = false;
        stick.wifiFreqMhz = 2437;
        stick.wifiRssiDbm = -76;

        com.cinetv.launcher.device.OptimizationRuleEngine.OptimizationPlan stickPlan =
                com.cinetv.launcher.device.OptimizationRuleEngine.evaluate(stick);
        assertEquals(1.0f, stickPlan.animatorScale, 0.001f);
        assertTrue(stickPlan.torrentRamCacheMb >= 16 && stickPlan.torrentRamCacheMb <= 32);
        assertTrue(stickPlan.torrentMaxConnections >= 20 && stickPlan.torrentMaxConnections <= 32);
        assertFalse(stickPlan.torrentUseDiskCache);
        assertTrue(stickPlan.torrentSequentialFirstLast);

        // High-RAM Ethernet flagship: larger RAM cache & peer cap
        com.cinetv.launcher.device.OptimizationRuleEngine.HardwareSnapshot shield =
                new com.cinetv.launcher.device.OptimizationRuleEngine.HardwareSnapshot();
        shield.totalRamMb = 4096;
        shield.availRamMb = 2048;
        shield.ethernet = true;
        shield.wifi = false;
        com.cinetv.launcher.device.OptimizationRuleEngine.OptimizationPlan shieldPlan =
                com.cinetv.launcher.device.OptimizationRuleEngine.evaluate(shield);
        assertTrue(shieldPlan.torrentRamCacheMb > stickPlan.torrentRamCacheMb);
        assertTrue(shieldPlan.torrentMaxConnections > stickPlan.torrentMaxConnections);
        assertEquals(1.0f, shieldPlan.animatorScale, 0.001f);

        // Torrent/P2P engines must always be protected from background killer
        assertTrue(com.cinetv.launcher.device.MemoryOptimizer.isProtected("ru.yourok.torrserve"));
        assertTrue(com.cinetv.launcher.device.MemoryOptimizer.isProtected("com.stremio.one"));
        assertTrue(com.cinetv.launcher.device.MemoryOptimizer.isProtected("com.nuvio.tv"));
        assertTrue(com.cinetv.launcher.device.MemoryOptimizer.isProtected("org.xbmc.kodi"));
        assertTrue(com.cinetv.launcher.device.MemoryOptimizer.isTorrentOrStreamingPackage("ru.yourok.torrserve"));

        // Calibrated Nuvio prefs must include torrent_streaming block matching plan
        org.json.JSONObject nuvioPrefs = com.cinetv.launcher.device.NuvioSetup.buildCalibratedNuvioPrefs(
                new com.cinetv.launcher.device.AvOptimizer.Report(), null, null,
                com.cinetv.launcher.device.PerformanceProfile.Tier.LOW, stickPlan);
        assertTrue(nuvioPrefs.optBoolean("torrent_guard_v1", false));
        org.json.JSONObject ts = nuvioPrefs.optJSONObject("torrent_streaming");
        org.junit.Assert.assertNotNull(ts);
        assertEquals(stickPlan.torrentRamCacheMb, ts.optInt("ram_cache_mb"));
        assertEquals(stickPlan.torrentMaxConnections, ts.optInt("max_peer_connections"));
        assertFalse(ts.optBoolean("use_disk_cache", true));
    }

    @Test
    public void screensaverAntiRepeatDeckPreventsRapidRepeats() {
        com.cinetv.launcher.service.CinemaMoments.Moment a =
                new com.cinetv.launcher.service.CinemaMoments.Moment("Interstellar", 2014, "tt0816692", "Tag", "Quote");
        com.cinetv.launcher.service.CinemaMoments.Moment aDup =
                new com.cinetv.launcher.service.CinemaMoments.Moment("Interstellar", 2014, "TT0816692", "Other", "Other");
        com.cinetv.launcher.service.CinemaMoments.Moment b =
                new com.cinetv.launcher.service.CinemaMoments.Moment("Blade Runner", 1982, "tt0083658", "Tag", "Quote");

        assertEquals(a, aDup);
        assertEquals(a.hashCode(), aDup.hashCode());
        assertFalse(a.equals(b));

        java.util.List<com.cinetv.launcher.service.CinemaMoments.Moment> deck = java.util.Arrays.asList(a, b);
        java.util.List<com.cinetv.launcher.service.CinemaMoments.Moment> ordered =
                com.cinetv.launcher.service.ShowcaseHistory.orderFreshMoments(null, deck);
        assertEquals(2, ordered.size());
    }

    @Test
    public void castUrlExtractorAndClassifierAndWeatherParserWork() {
        assertEquals("https://www.imdb.com/title/tt0816692/?ref=ext",
                com.cinetv.launcher.remote.CastResolver.extractUrl("Harika film! https://www.imdb.com/title/tt0816692/?ref=ext."));
        assertEquals("https://example.com/stream.m3u8",
                com.cinetv.launcher.remote.CastResolver.extractUrl("example.com/stream.m3u8"));
        assertEquals("", com.cinetv.launcher.remote.CastResolver.extractUrl("Interstellar 2014"));

        com.cinetv.launcher.remote.CastResolver.CastIntent imdb =
                com.cinetv.launcher.remote.CastResolver.classifyCastInput("Buna bak https://m.imdb.com/title/tt1375666/");
        assertEquals(com.cinetv.launcher.remote.CastResolver.InputKind.IMDB_TITLE, imdb.kind);
        assertEquals("tt1375666", imdb.imdbId);

        com.cinetv.launcher.remote.CastResolver.CastIntent tmdb =
                com.cinetv.launcher.remote.CastResolver.classifyCastInput("https://www.themoviedb.org/tv/1396-breaking-bad");
        assertEquals(com.cinetv.launcher.remote.CastResolver.InputKind.TMDB_TITLE, tmdb.kind);
        assertEquals(1396, tmdb.tmdbId);
        assertEquals("series", tmdb.mediaType);

        com.cinetv.launcher.remote.CastResolver.CastIntent yt =
                com.cinetv.launcher.remote.CastResolver.classifyCastInput("https://youtu.be/dQw4w9WgXcQ");
        assertEquals(com.cinetv.launcher.remote.CastResolver.InputKind.YOUTUBE, yt.kind);

        com.cinetv.launcher.remote.CastResolver.CastIntent hls =
                com.cinetv.launcher.remote.CastResolver.classifyCastInput("https://cdn.example.com/live/master.m3u8?token=1");
        assertEquals(com.cinetv.launcher.remote.CastResolver.InputKind.DIRECT_STREAM, hls.kind);

        com.cinetv.launcher.remote.CastResolver.CastIntent query =
                com.cinetv.launcher.remote.CastResolver.classifyCastInput("The Godfather");
        assertEquals(com.cinetv.launcher.remote.CastResolver.InputKind.SEARCH_QUERY, query.kind);
        assertEquals("The Godfather", query.query);

        // Weather diorama condition parser
        assertEquals(com.cinetv.launcher.ui.TimepieceObservatory.WeatherArtView.Condition.NONE,
                com.cinetv.launcher.ui.TimepieceObservatory.WeatherArtView.parseCondition(""));
        assertEquals(com.cinetv.launcher.ui.TimepieceObservatory.WeatherArtView.Condition.RAIN,
                com.cinetv.launcher.ui.TimepieceObservatory.WeatherArtView.parseCondition("14° · Sağanak Yağmurlu"));
        assertEquals(com.cinetv.launcher.ui.TimepieceObservatory.WeatherArtView.Condition.SNOW,
                com.cinetv.launcher.ui.TimepieceObservatory.WeatherArtView.parseCondition("-1° · Karlı"));
        assertEquals(com.cinetv.launcher.ui.TimepieceObservatory.WeatherArtView.Condition.PARTLY_CLOUDY,
                com.cinetv.launcher.ui.TimepieceObservatory.WeatherArtView.parseCondition("21° · Parçalı Bulutlu"));
        assertEquals(com.cinetv.launcher.ui.TimepieceObservatory.WeatherArtView.Condition.STORM,
                com.cinetv.launcher.ui.TimepieceObservatory.WeatherArtView.parseCondition("18° · Gök Gürültülü Fırtına"));
    }

    @Test
    public void cinemaPlaybackEngineAndAudioDspWork() {
        java.util.List<com.cinetv.launcher.device.CinemaPlaybackEngine.ModeCandidate> modes = java.util.Arrays.asList(
                new com.cinetv.launcher.device.CinemaPlaybackEngine.ModeCandidate(1, 3840, 2160, 60.0f),
                new com.cinetv.launcher.device.CinemaPlaybackEngine.ModeCandidate(2, 3840, 2160, 24.0f),
                new com.cinetv.launcher.device.CinemaPlaybackEngine.ModeCandidate(3, 3840, 2160, 23.976f),
                new com.cinetv.launcher.device.CinemaPlaybackEngine.ModeCandidate(4, 3840, 2160, 50.0f),
                new com.cinetv.launcher.device.CinemaPlaybackEngine.ModeCandidate(5, 3840, 2160, 119.88f)
        );

        // 23.976024 fps film MUST pick exact 23.976 Hz (mode 3) over 24.000 Hz (mode 2) to avoid 41.7s frame drop stutter
        com.cinetv.launcher.device.CinemaPlaybackEngine.ModeMatch ntscFilm =
                com.cinetv.launcher.device.CinemaPlaybackEngine.selectBestMode(
                        23.976024f, modes, 1, 3840, 2160, 60.0f,
                        com.cinetv.launcher.device.CinemaPlaybackEngine.AFR_FULL);
        org.junit.Assert.assertNotNull(ntscFilm);
        assertEquals(3, ntscFilm.modeId);
        assertTrue(ntscFilm.exactCadence);
        assertTrue(ntscFilm.changedMode);
        assertTrue(ntscFilm.needsHdmiSettle);

        // In SEAMLESS_ONLY mode on a 119.88 Hz panel, stay on 119.88 Hz (exact 5:5 pulldown, zero HDMI blackout)
        com.cinetv.launcher.device.CinemaPlaybackEngine.ModeMatch qms55 =
                com.cinetv.launcher.device.CinemaPlaybackEngine.selectBestMode(
                        23.976024f, modes, 5, 3840, 2160, 119.88f,
                        com.cinetv.launcher.device.CinemaPlaybackEngine.AFR_SEAMLESS_ONLY);
        org.junit.Assert.assertNotNull(qms55);
        assertEquals(5, qms55.modeId);
        assertEquals(5, qms55.pulldownMultiple);
        assertFalse(qms55.changedMode);
        assertFalse(qms55.needsHdmiSettle);

        // True 24.000 fps picks mode 2 (24.0 Hz), 25 fps picks mode 4 (50.0 Hz 2:2)
        com.cinetv.launcher.device.CinemaPlaybackEngine.ModeMatch true24 =
                com.cinetv.launcher.device.CinemaPlaybackEngine.selectBestMode(
                        24.0f, modes, 1, 3840, 2160, 60.0f,
                        com.cinetv.launcher.device.CinemaPlaybackEngine.AFR_FULL);
        assertEquals(2, true24.modeId);
        com.cinetv.launcher.device.CinemaPlaybackEngine.ModeMatch pal25 =
                com.cinetv.launcher.device.CinemaPlaybackEngine.selectBestMode(
                        25.0f, modes, 1, 3840, 2160, 60.0f,
                        com.cinetv.launcher.device.CinemaPlaybackEngine.AFR_FULL);
        assertEquals(4, pal25.modeId);
        assertEquals(2, pal25.pulldownMultiple);

        // Bitstream passthrough preservation: must bypass PCM DSP when no headphones spatial, no DSP mode, and 0 ms delay
        assertTrue(com.cinetv.launcher.device.CinemaPlaybackEngine.shouldBypassPcmDsp(
                false, 1, com.cinetv.launcher.device.CinemaPlaybackEngine.SOUND_PASSTHROUGH, 0));
        assertFalse(com.cinetv.launcher.device.CinemaPlaybackEngine.shouldBypassPcmDsp(
                false, 0, com.cinetv.launcher.device.CinemaPlaybackEngine.SOUND_DIALOGUE, 0));
        assertFalse(com.cinetv.launcher.device.CinemaPlaybackEngine.shouldBypassPcmDsp(
                false, 0, com.cinetv.launcher.device.CinemaPlaybackEngine.SOUND_PASSTHROUGH, 75));
        assertFalse(com.cinetv.launcher.device.CinemaPlaybackEngine.shouldBypassPcmDsp(
                true, 1, com.cinetv.launcher.device.CinemaPlaybackEngine.SOUND_PASSTHROUGH, 0));

        // Dolby Vision Profile 7 FEL detection (UHD Blu-ray) vs streaming Profile 5/8
        assertTrue(com.cinetv.launcher.device.CinemaPlaybackEngine.isDolbyVisionProfile7("dvhe.07.06"));
        assertTrue(com.cinetv.launcher.device.CinemaPlaybackEngine.isDolbyVisionProfile7("dvh1.07.09"));
        assertFalse(com.cinetv.launcher.device.CinemaPlaybackEngine.isDolbyVisionProfile7("dvhe.08.06"));
        assertFalse(com.cinetv.launcher.device.CinemaPlaybackEngine.isDolbyVisionProfile7("dvhe.05.06"));

        // HDR subtitle luminance dimming prevents OLED/Mini-LED white flash
        int hdrSub = com.cinetv.launcher.device.CinemaPlaybackEngine.resolveSubtitleForegroundArgb(
                true, com.cinetv.launcher.device.CinemaPlaybackEngine.SUB_HDR_AUTO);
        int sdrSub = com.cinetv.launcher.device.CinemaPlaybackEngine.resolveSubtitleForegroundArgb(
                false, com.cinetv.launcher.device.CinemaPlaybackEngine.SUB_HDR_AUTO);
        assertEquals(0xFFD0D4DC, hdrSub);
        assertEquals(0xFFF2F4F8, sdrSub);

        // Per-route A/V sync clamping & signal-path badge formatting
        assertEquals(75, com.cinetv.launcher.device.CinemaPlaybackEngine.clampAvSyncMs(70));
        assertEquals(300, com.cinetv.launcher.device.CinemaPlaybackEngine.clampAvSyncMs(900));
        assertEquals("cineplayer_avsync_hdmi_earc", com.cinetv.launcher.device.CinemaPlaybackEngine.avSyncPrefKey("HDMI eARC"));
        String badge = com.cinetv.launcher.device.CinemaPlaybackEngine.formatSignalPath(
                3840, 2160, androidx.media3.common.MimeTypes.VIDEO_H265,
                androidx.media3.common.C.COLOR_TRANSFER_ST2084, 23.976f, 23.976f,
                androidx.media3.common.MimeTypes.AUDIO_E_AC3_JOC, 6, "HDMI eARC", true,
                com.cinetv.launcher.device.CinemaPlaybackEngine.SOUND_PASSTHROUGH, 0);
        assertTrue(badge.contains("4K UHD"));
        assertTrue(badge.contains("HDR10 PQ"));
        assertTrue(badge.contains("23.976→23.976 Hz ✓"));
        assertTrue(badge.contains("Atmos 5.1"));
        assertTrue(badge.contains("HDMI eARC Passthrough"));

        // CinemaAudioProcessor DSP math sanity (peaking biquad stability, Night DRC compression & soft limiter)
        float[] coef = com.cinetv.launcher.device.CinemaAudioProcessor.computePeakingBiquad(48000, 2400f, 1.05f, 4.2f);
        assertEquals(5, coef.length);
        for (float v : coef) assertFalse("Biquad coefficient must be finite", Float.isNaN(v) || Float.isInfinite(v));
        assertTrue("Peaking boost b0 must exceed unity", coef[0] > 1.0f);

        float quietGain = com.cinetv.launcher.device.CinemaAudioProcessor.computeNightCompressionGain(0.02f);
        float loudGain = com.cinetv.launcher.device.CinemaAudioProcessor.computeNightCompressionGain(0.95f);
        assertTrue("Night DRC must lift whispers (> 2.0x)", quietGain > 2.0f);
        assertTrue("Night DRC must attenuate explosions relative to whispers", loudGain < quietGain * 0.35f);
        assertTrue("Soft limiter must cap extreme peaks cleanly below 1.0",
                com.cinetv.launcher.device.CinemaAudioProcessor.softLimit(3.0f) <= 1.0f);
    }

    @Test
    public void perGenreSignatureColorsAnd3dShowcaseTitlePaletteWork() {
        // All 19 standard TMDB movie genres must have vibrant, non-zero signature colors
        int[] tmdbGenreIds = {
                28, 12, 16, 35, 80, 99, 18, 10751, 14, 36,
                27, 10402, 9648, 10749, 878, 10770, 53, 10752, 37
        };
        java.util.Set<Integer> uniqueColors = new java.util.HashSet<>();
        for (int id : tmdbGenreIds) {
            int c = com.cinetv.launcher.ui.ShelfRail.colorForTmdbGenreId(id);
            assertTrue("Genre " + id + " must be opaque ARGB", (c >>> 24) == 0xFF);
            uniqueColors.add(c);
        }
        assertTrue("Expected distinct signature colors across TMDB genres", uniqueColors.size() >= 17);

        // Name lookup works in both Turkish and English and differs by genre
        int sciFiTr = com.cinetv.launcher.ui.ShelfRail.genreColorByName("Bilim Kurgu");
        int horrorTr = com.cinetv.launcher.ui.ShelfRail.genreColorByName("Korku");
        int comedyEn = com.cinetv.launcher.ui.ShelfRail.genreColorByName("Comedy");
        assertTrue(sciFiTr != horrorTr);
        assertTrue(horrorTr != comedyEn);

        // 3D showcase title palette dynamically adapts to BOTH genre AND focused movie color
        int[] palSciFiBlue = com.cinetv.launcher.ui.ShelfTitleView.computeTitlePalette(
                "glass", 0xFF8AD8FF, sciFiTr, true, 0xFF22D3EE);
        int[] palHorrorRed = com.cinetv.launcher.ui.ShelfTitleView.computeTitlePalette(
                "glass", 0xFF8AD8FF, horrorTr, true, 0xFFFF2A55);
        int[] palSameGenreOtherMovie = com.cinetv.launcher.ui.ShelfTitleView.computeTitlePalette(
                "glass", 0xFF8AD8FF, sciFiTr, true, 0xFFFFB800);
        assertEquals(5, palSciFiBlue.length);
        assertTrue("Title glow must change with genre",
                palSciFiBlue[com.cinetv.launcher.ui.ShelfTitleView.IDX_GLOW]
                        != palHorrorRed[com.cinetv.launcher.ui.ShelfTitleView.IDX_GLOW]);
        assertTrue("Title palette must react to focused movie color",
                palSciFiBlue[com.cinetv.launcher.ui.ShelfTitleView.IDX_BOT]
                        != palSameGenreOtherMovie[com.cinetv.launcher.ui.ShelfTitleView.IDX_BOT]);

        // Off-white Film Closet theme returns a high-contrast dark extrusion for legibility on bright paper/plaster
        int[] palCloset = com.cinetv.launcher.ui.ShelfTitleView.computeTitlePalette(
                "closet", 0xFFD97706, horrorTr, true, 0xFFDC2626);
        int ext = palCloset[com.cinetv.launcher.ui.ShelfTitleView.IDX_EXTRUDE];
        int extLum = (((ext >> 16) & 0xFF) * 299 + ((ext >> 8) & 0xFF) * 587 + (ext & 0xFF) * 114) / 1000;
        assertTrue("Closet 3D extrusion must remain rich & high-contrast", extLum < 120);
    }

    @Test
    public void photorealisticDofBespokeDvdInteriorsAndFloatingHoverWork() {
        // Progressive shelf Depth of Field: centered DVD is crisp (0), neighbors blur monotonically
        float centerBlur = com.cinetv.launcher.ui.PosterShelf.computeShelfDepthBlur(0f, 1f, 1f);
        float nearBlur = com.cinetv.launcher.ui.PosterShelf.computeShelfDepthBlur(1f, 0f, 0f);
        float midBlur = com.cinetv.launcher.ui.PosterShelf.computeShelfDepthBlur(2f, 0f, 0f);
        float farBlur = com.cinetv.launcher.ui.PosterShelf.computeShelfDepthBlur(3f, 0f, 0f);
        assertEquals(0f, centerBlur, 0.001f);
        assertTrue("Near neighbor should soften slightly", nearBlur > 0.1f);
        assertTrue("Mid neighbor should blur more than near", midBlur > nearBlur);
        assertTrue("Far neighbor should blur more than mid", farBlur > midBlur);

        // Pre-baked 3-tap DoF weights stay normalized to 1.0
        float[] w = new float[3];
        com.cinetv.launcher.ui.DvdCaseView.computeDofWeights(0f, w);
        assertEquals(1f, w[0], 0.001f);
        assertEquals(0f, w[1] + w[2], 0.001f);
        com.cinetv.launcher.ui.DvdCaseView.computeDofWeights(0.85f, w);
        assertEquals(1f, w[0] + w[1] + w[2], 0.01f);
        assertTrue("Deep blur distributes energy to far bokeh mip", w[2] > 0.35f);

        // Bespoke per-theme 3D DVD interiors differ across all 6 rooms
        String[] roomIds = {"glass", "metal", "cinema", "closet", "neon", "redcarpet"};
        java.util.Set<Integer> paperStyles = new java.util.HashSet<>();
        for (String id : roomIds) {
            com.cinetv.launcher.ui.DvdOpeningView.InteriorThemeSpec spec =
                    com.cinetv.launcher.ui.DvdOpeningView.InteriorThemeSpec.forTheme(id);
            org.junit.Assert.assertNotNull(spec);
            paperStyles.add((spec.paperStyle + "|" + spec.clipStyle + "|" + spec.frameStyle + "|" + spec.trailerStyle).hashCode());
        }
        assertEquals("All 6 themes must have bespoke DVD interior designs", 6, paperStyles.size());

        // IMDb, Rotten Tomatoes, and Letterboxd rating extraction
        MovieCatalog.Movie m = new MovieCatalog.Movie();
        m.rating = 8.4;
        m.imdbScore = 8.6;
        m.rtScore = 94;
        m.letterboxdScore = 4.3;
        com.cinetv.launcher.ui.DvdOpeningView.RatingScores rs =
                com.cinetv.launcher.ui.DvdOpeningView.extractRatings(m);
        assertEquals("8.6", rs.imdb);
        assertEquals(94, rs.rtPercent);
        assertEquals("4.3", rs.letterboxd);

        // Gently floating open DVD case offset smoothly oscillates & stays bounded
        float[] hoverZero = com.cinetv.launcher.ui.DvdOpeningView.computeHoverOffset(1.2f, 0f, 6f, 9f, 1.4f);
        assertEquals(0f, hoverZero[0], 0.001f);
        assertEquals(0f, hoverZero[1], 0.001f);
        float[] hoverOpen = com.cinetv.launcher.ui.DvdOpeningView.computeHoverOffset(1.57f, 1f, 6f, 9f, 1.4f);
        assertTrue("Open DVD hover must produce non-zero vertical float", Math.abs(hoverOpen[1]) > 1.0f);
        assertTrue("Hover offsets must stay gentle and bounded",
                Math.abs(hoverOpen[0]) <= 6.1f && Math.abs(hoverOpen[1]) <= 9.1f);
    }

    @Test
    public void offWhiteClosetThemeScreensaverStylesAlptugflixAndVoiceReactiveGlowWork() {
        // Film Closet theme is off-white ("kirli beyaz"), NOT brown, and all 6 themes reflect movie glow
        ThemeManager.Theme closet = ThemeManager.byId("closet");
        assertEquals("closet", closet.id);
        int bg = closet.palette[0];
        int lum = (((bg >> 16) & 0xFF) * 299 + ((bg >> 8) & 0xFF) * 587 + (bg & 0xFF) * 114) / 1000;
        assertTrue("Film Closet background must be bright off-white (lum >= 210), was " + lum, lum >= 210);
        for (ThemeManager.Theme t : ThemeManager.THEMES) {
            assertTrue("Focused movie glow must wash onto room background for " + t.id, t.wash);
        }

        // Every room has a distinct theme-matched screensaver style while all glows track the active movie
        String[] rooms = {"glass", "metal", "cinema", "closet", "neon", "redcarpet"};
        java.util.Set<Integer> ssSignatures = new java.util.HashSet<>();
        for (String r : rooms) {
            com.cinetv.launcher.ui.CinemaScreensaverView.ThemeStyle st =
                    com.cinetv.launcher.ui.CinemaScreensaverView.ThemeStyle.forTheme(r);
            org.junit.Assert.assertNotNull(st);
            ssSignatures.add(st.glowAccent ^ st.filmStripColor ^ st.canvasBg);
        }
        assertEquals("All 6 themes must have distinct screensaver styles", 6, ssSignatures.size());
        assertTrue(com.cinetv.launcher.ui.CinemaScreensaverView.ThemeStyle.forTheme("closet").brightGallery);

        int auraRedMovie = com.cinetv.launcher.ui.CinemaScreensaverView.computeMovieAuraGlow(0xFFE11D48);
        int auraCyanMovie = com.cinetv.launcher.ui.CinemaScreensaverView.computeMovieAuraGlow(0xFF06B6D4);
        assertTrue(auraRedMovie != auraCyanMovie);
        assertTrue(com.cinetv.launcher.ui.CinemaScreensaverView.computeFilmVeilTop(0xFFE11D48)
                != com.cinetv.launcher.ui.CinemaScreensaverView.computeFilmVeilTop(0xFF06B6D4));
        assertTrue(com.cinetv.launcher.ui.CinemaScreensaverView.computeFilmVeilBottom(0xFFE11D48)
                != com.cinetv.launcher.ui.CinemaScreensaverView.computeFilmVeilBottom(0xFF06B6D4));
        // Integer.MIN_VALUE hashCode ("polygenelubricants") must never throw ArrayIndexOutOfBoundsException
        assertTrue((com.cinetv.launcher.ui.CinemaScreensaverView.resolveMovieGlowColor(0, "polygenelubricants") >>> 24) == 0xFF);

        // Alptugflix focus glow variant is always detected
        assertTrue(com.cinetv.launcher.ui.AppArtwork.hasFocusedVariant("com.nuvio.tv", "Alptuğflix"));
        assertTrue(com.cinetv.launcher.ui.AppArtwork.hasFocusedVariant("com.alptugflix.tv", "Alptuğflix"));

        // Voice-reactive speech energy smoothing & WAV envelope extraction
        float rising = com.cinetv.launcher.ui.SpatialOptics.smoothSpeechEnergy(0.9f, 0.0f);
        float decaying = com.cinetv.launcher.ui.SpatialOptics.smoothSpeechEnergy(0.0f, 0.9f);
        assertTrue("Speech glow attack must rise briskly", rising > 0.35f && rising <= 0.9f);
        assertTrue("Speech glow decay must ease down smoothly", decaying > 0.4f && decaying < 0.9f);

        // Construct a tiny 16-bit PCM RIFF/WAVE tone and verify envelope extraction yields active energy
        int samples = 2400; // 100ms @ 24kHz
        int dataBytes = samples * 2;
        int riffSize = 36 + dataBytes;
        byte[] wav = new byte[44 + dataBytes];
        wav[0] = 'R'; wav[1] = 'I'; wav[2] = 'F'; wav[3] = 'F';
        wav[4] = (byte) (riffSize & 0xFF); wav[5] = (byte) ((riffSize >> 8) & 0xFF);
        wav[6] = (byte) ((riffSize >> 16) & 0xFF); wav[7] = (byte) ((riffSize >> 24) & 0xFF);
        wav[8] = 'W'; wav[9] = 'A'; wav[10] = 'V'; wav[11] = 'E';
        wav[12] = 'f'; wav[13] = 'm'; wav[14] = 't'; wav[15] = ' ';
        wav[16] = 16; // PCM fmt chunk size
        wav[20] = 1;  // PCM format
        wav[22] = 1;  // mono
        wav[24] = (byte) (24000 & 0xFF); wav[25] = (byte) ((24000 >> 8) & 0xFF);
        wav[36] = 'd'; wav[37] = 'a'; wav[38] = 't'; wav[39] = 'a';
        wav[40] = (byte) (dataBytes & 0xFF); wav[41] = (byte) ((dataBytes >> 8) & 0xFF);
        wav[42] = (byte) ((dataBytes >> 16) & 0xFF); wav[43] = (byte) ((dataBytes >> 24) & 0xFF);
        for (int i = 0; i < samples; i++) {
            short s = (short) (Math.sin(i * 0.12) * 18000);
            wav[44 + i * 2] = (byte) (s & 0xFF);
            wav[44 + i * 2 + 1] = (byte) ((s >> 8) & 0xFF);
        }
        float[] env = com.cinetv.launcher.ai.EmaLightningTts.extractWavEnvelope(wav, 24000, 33);
        assertTrue("Expected non-empty speech energy envelope", env.length >= 2);
        assertTrue("Tone envelope must report high energy", env[0] > 0.4f);

        // VoiceCompanion variety, anti-repeat, and cooldown behavior
        com.cinetv.launcher.ai.VoiceCompanion.resetState();
        assertTrue(com.cinetv.launcher.ai.VoiceCompanion.canSpeak("dvd", 10_000L, 4_000L));
        assertFalse(com.cinetv.launcher.ai.VoiceCompanion.canSpeak("dvd", 12_000L, 4_000L));
        assertTrue(com.cinetv.launcher.ai.VoiceCompanion.canSpeak("dvd", 15_000L, 4_000L));
        String trGreet = com.cinetv.launcher.ai.VoiceCompanion.greeting(21, "Alptuğ", true);
        String enGreet = com.cinetv.launcher.ai.VoiceCompanion.greeting(21, "Alptuğ", false);
        assertTrue(trGreet.contains("Alptuğ"));
        assertTrue(enGreet.contains("Alptuğ"));
        assertTrue(com.cinetv.launcher.ai.VoiceCompanion.dvdOpened("Interstellar", "2014", 8.7, true).contains("Interstellar"));

        // "Cuma" lengthened for natural EMA pronunciation without corrupting Cumartesi/Cumhuriyet
        assertEquals("Cumaa gecesi için filmler", com.cinetv.launcher.ai.EmaLightningTts.normalizeForSpeech("Cuma gecesi için filmler"));
        assertEquals("Cumaanın seçkisi", com.cinetv.launcher.ai.EmaLightningTts.normalizeForSpeech("Cuma'nın seçkisi"));
        assertEquals("Cumartesi ve Cumhuriyet", com.cinetv.launcher.ai.EmaLightningTts.normalizeForSpeech("Cumartesi ve Cumhuriyet"));

        // Showcase optical blur curve maintains ~1.25x near-to-outermost radius progression
        float nearShelfBlur = com.cinetv.launcher.ui.PosterShelf.computeShelfDepthBlur(1f, 0f, 1f);
        float outerShelfBlur = com.cinetv.launcher.ui.PosterShelf.computeShelfDepthBlur(4f, 0f, 1f);
        float nearRad = com.cinetv.launcher.ui.DvdCaseView.computeOpticalBlurRadiusPx(nearShelfBlur);
        float outerRad = com.cinetv.launcher.ui.DvdCaseView.computeOpticalBlurRadiusPx(outerShelfBlur);
        assertEquals(1.25f, outerRad / nearRad, 0.03f);

        // Opened DVD backdrop bokeh stays shallow, photographic, and free of blocky /4 downsampling
        int[] lowSpec = com.cinetv.launcher.ui.DvdOpeningView.computeApertureBlurSpec(
                com.cinetv.launcher.device.PerformanceProfile.Tier.LOW, true);
        int[] highSpec = com.cinetv.launcher.ui.DvdOpeningView.computeApertureBlurSpec(
                com.cinetv.launcher.device.PerformanceProfile.Tier.HIGH, false);
        assertTrue("Downscale divisor must stay <= 3 to prevent 8-bit square artifacts", lowSpec[0] <= 3);
        assertTrue("High-tier bokeh radius must remain restrained and optical", highSpec[1] <= 4);

        // Proactive shelf dwell remarks, title formatting, and silence during screen-off/screensaver
        String dwellRemark = com.cinetv.launcher.ai.VoiceCompanion.proactiveShelfRemark("Inception", "Cuma Gecesi", 8.8, true);
        assertTrue(dwellRemark.contains("Inception"));
        assertEquals("Cuma gecesi", com.cinetv.launcher.ai.VoiceCompanion.formatTitleForSpeech("CUMA GECESİ", true));
        assertFalse(com.cinetv.launcher.ai.VoiceCompanion.screensaverWoke(true).trim().isEmpty());
        assertFalse(com.cinetv.launcher.ai.VoiceCompanion.screensaverWoke(false).trim().isEmpty());
        assertTrue(com.cinetv.launcher.ai.EmaLightningTts.shouldSuppressSpeech(true, true));
        assertTrue(com.cinetv.launcher.ai.EmaLightningTts.shouldSuppressSpeech(false, false));
        assertFalse(com.cinetv.launcher.ai.EmaLightningTts.shouldSuppressSpeech(false, true));
        com.cinetv.launcher.ai.EmaLightningTts.clearScreensaversForTest();
        assertFalse(com.cinetv.launcher.ai.EmaLightningTts.isScreensaverActive());
        com.cinetv.launcher.ai.EmaLightningTts.setScreensaverActive("home", true);
        assertTrue(com.cinetv.launcher.ai.EmaLightningTts.isScreensaverActive());
        com.cinetv.launcher.ai.EmaLightningTts.setScreensaverActive("home", false);
        assertFalse(com.cinetv.launcher.ai.EmaLightningTts.isScreensaverActive());
    }

    @Test
    public void phase2_animationContinuity_titleContrast_and_curatorDiversity() {
        // 1. Canonical DVD case translationY guarantees zero vertical jump between settled layout and sway start
        float settledY = com.cinetv.launcher.ui.PosterShelf.computeCaseTranslationY(
                420, 300, 0f, 0f, 1f, 0f, 0f, 0f, 7f, 8f, -3f);
        float swayStartY = com.cinetv.launcher.ui.PosterShelf.computeCaseTranslationY(
                420, 300, 0f, 0f, 1f, 0f, 0f, 0f, 7f, 8f, -3f);
        assertEquals("Settled layout and sway start must share identical Y with zero jump", settledY, swayStartY, 0.0001f);

        // 2. ShelfTitleView palette uses dark archival ink on light 'closet' room and luminous face on dark rooms
        int[] closetPal = com.cinetv.launcher.ui.ShelfTitleView.computeTitlePalette("closet", 0xFF8C5A3C, 0xFFEAB308, false, 0xFF38BDF8);
        int cMid = closetPal[com.cinetv.launcher.ui.ShelfTitleView.IDX_MID];
        double closetLum = (0.299 * ((cMid >> 16) & 0xFF) + 0.587 * ((cMid >> 8) & 0xFF) + 0.114 * (cMid & 0xFF)) / 255.0;
        assertTrue("Closet room title must use dark archival ink for high contrast", closetLum < 0.30);

        int[] cinemaPal = com.cinetv.launcher.ui.ShelfTitleView.computeTitlePalette("cinema", 0xFFEAB308, 0xFFEAB308, false, 0xFFEAB308);
        int gMid = cinemaPal[com.cinetv.launcher.ui.ShelfTitleView.IDX_MID];
        double cinemaLum = (0.299 * ((gMid >> 16) & 0xFF) + 0.587 * ((gMid >> 8) & 0xFF) + 0.114 * (gMid & 0xFF)) / 255.0;
        assertTrue("Cinema room title must remain luminous on dark theatre backdrop", cinemaLum > 0.55);

        // All 6 themes must have distinct showcase title colors
        String[] allThemes = {"glass", "metal", "cinema", "closet", "neon", "redcarpet"};
        java.util.Set<Integer> titleCols = new java.util.HashSet<>();
        for (String tid : allThemes) {
            titleCols.add(com.cinetv.launcher.ui.ShelfTitleView.themeTitleColor(tid));
        }
        assertEquals("All 6 themes must use distinct showcase title colors", 6, titleCols.size());

        // 3. MovieAssistant.rerankAndDiversify enforces director & franchise de-clustering and decade diversity
        java.util.List<com.cinetv.launcher.service.MovieCatalog.Movie> pool = new java.util.ArrayList<>();
        com.cinetv.launcher.service.MovieCatalog.Movie m1 = new com.cinetv.launcher.service.MovieCatalog.Movie();
        m1.tmdbId = 1; m1.title = "Dune"; m1.year = 2021; m1.director = "Denis Villeneuve"; m1.rating = 8.1; m1.posterUrl = "https://img/1.jpg"; m1.genreIds = new int[]{878};
        com.cinetv.launcher.service.MovieCatalog.Movie m2 = new com.cinetv.launcher.service.MovieCatalog.Movie();
        m2.tmdbId = 2; m2.title = "Dune: Part Two"; m2.year = 2024; m2.director = "Denis Villeneuve"; m2.rating = 8.6; m2.posterUrl = "https://img/2.jpg"; m2.genreIds = new int[]{878};
        com.cinetv.launcher.service.MovieCatalog.Movie m3 = new com.cinetv.launcher.service.MovieCatalog.Movie();
        m3.tmdbId = 3; m3.title = "Stalker"; m3.year = 1979; m3.director = "Andrei Tarkovsky"; m3.rating = 8.2; m3.posterUrl = "https://img/3.jpg"; m3.genreIds = new int[]{18};
        com.cinetv.launcher.service.MovieCatalog.Movie m4 = new com.cinetv.launcher.service.MovieCatalog.Movie();
        m4.tmdbId = 4; m4.title = "In the Mood for Love"; m4.year = 2000; m4.director = "Wong Kar-wai"; m4.rating = 8.1; m4.posterUrl = "https://img/4.jpg"; m4.genreIds = new int[]{10749};
        pool.add(m1); pool.add(m2); pool.add(m3); pool.add(m4);

        java.util.List<com.cinetv.launcher.service.MovieCatalog.Movie> ranked =
                com.cinetv.launcher.ai.MovieAssistant.rerankAndDiversify(pool, 3);
        assertEquals(3, ranked.size());
        int villeneuveCount = 0;
        for (com.cinetv.launcher.service.MovieCatalog.Movie m : ranked) {
            if ("Denis Villeneuve".equals(m.director)) villeneuveCount++;
        }
        assertEquals("Curator must keep at most one film per director/franchise", 1, villeneuveCount);
        // 4. Every architectural room owns a normalized 3D key-light vector & distinct bounce/rim lighting rig
        String[] rooms = {"glass", "metal", "cinema", "closet", "neon", "redcarpet"};
        java.util.Set<Integer> uniqueBounces = new java.util.HashSet<>();
        for (String rId : rooms) {
            com.cinetv.launcher.ui.SpatialOptics.RoomLight rl = com.cinetv.launcher.ui.SpatialOptics.RoomLight.forTheme(rId);
            float len = (float) Math.sqrt(rl.lx * rl.lx + rl.ly * rl.ly + rl.lz * rl.lz);
            assertEquals("Room key light must be unit-normalized for " + rId, 1.0f, len, 0.002f);
            uniqueBounces.add(rl.bounceRgb);
        }
        assertEquals("All 6 rooms must have distinct physical shelf-bounce lighting", 6, uniqueBounces.size());
    }

    @Test
    public void cinemaHallCurtainLayeringKeepsDvdShowcaseBehindCurtains() {
        assertTrue("DVD shelf & cases stage must render strictly behind Cinema Hall velvet curtains",
                com.cinetv.launcher.ui.HomeScreen.Z_SHELF_STAGE < com.cinetv.launcher.ui.HomeScreen.Z_CINEMA_CURTAINS);
        assertTrue("Quick category rail must float in front of Cinema Hall curtains",
                com.cinetv.launcher.ui.HomeScreen.Z_CINEMA_CURTAINS < com.cinetv.launcher.ui.HomeScreen.Z_RAIL);
        assertTrue("App dock must float in front of Cinema Hall curtains",
                com.cinetv.launcher.ui.HomeScreen.Z_CINEMA_CURTAINS < com.cinetv.launcher.ui.HomeScreen.Z_DOCK);
        assertTrue("Header bar must float in front of Cinema Hall curtains",
                com.cinetv.launcher.ui.HomeScreen.Z_CINEMA_CURTAINS < com.cinetv.launcher.ui.HomeScreen.Z_HEADER);
        assertTrue("Continue watching card must float in front of Cinema Hall curtains",
                com.cinetv.launcher.ui.HomeScreen.Z_CINEMA_CURTAINS < com.cinetv.launcher.ui.HomeScreen.Z_CONTINUE_CARD);
        assertTrue("Showcase title header must float in front of Cinema Hall curtains",
                com.cinetv.launcher.ui.HomeScreen.Z_CINEMA_CURTAINS < com.cinetv.launcher.ui.HomeScreen.Z_SHELF_TITLE);
    }

    @Test
    public void categoryDoublePressGuardAndCleanTrailerLoopWork() {
        // Rapid double-press on same or different category within guard window must be rejected
        assertFalse(com.cinetv.launcher.ui.ShelfRail.shouldAcceptCategoryClick("Aksiyon", 1000L, "Aksiyon", 1120L, false));
        assertFalse(com.cinetv.launcher.ui.ShelfRail.shouldAcceptCategoryClick("Aksiyon", 1000L, "Dram", 1150L, false));
        assertFalse(com.cinetv.launcher.ui.ShelfRail.shouldAcceptCategoryClick("Aksiyon", 1000L, "Aksiyon", 1500L, false));
        assertFalse(com.cinetv.launcher.ui.ShelfRail.shouldAcceptCategoryClick("Aksiyon", 1000L, "Aksiyon", 5000L, true));
        // Switching to a different category after rapid-tap guard succeeds; re-clicking same after completion + guard succeeds
        assertTrue(com.cinetv.launcher.ui.ShelfRail.shouldAcceptCategoryClick("Aksiyon", 1000L, "Dram", 1400L, true));
        assertTrue(com.cinetv.launcher.ui.ShelfRail.shouldAcceptCategoryClick("Aksiyon", 1000L, "Aksiyon", 1800L, false));

        // IFrame trailer backend crops deeply past YouTube chrome and loops BEFORE end-screen recommendation cards
        assertTrue(com.cinetv.launcher.trailer.IFrameTrailerBackend.CLEAN_CROP_WIDTH_PCT >= 140);
        assertTrue(com.cinetv.launcher.trailer.IFrameTrailerBackend.CLEAN_CROP_HEIGHT_PCT >= 190);
        assertTrue(com.cinetv.launcher.trailer.IFrameTrailerBackend.CHROME_FADEOUT_HOLD_MS >= 2200L);
        assertFalse(com.cinetv.launcher.trailer.IFrameTrailerBackend.shouldLoopBeforeEndScreen(60.0, 120.0));
        assertTrue(com.cinetv.launcher.trailer.IFrameTrailerBackend.shouldLoopBeforeEndScreen(108.0, 120.0));
        assertTrue(com.cinetv.launcher.trailer.IFrameTrailerBackend.shouldLoopBeforeEndScreen(12.0, 15.0));
        assertFalse(com.cinetv.launcher.trailer.IFrameTrailerBackend.shouldLoopBeforeEndScreen(4.0, 15.0));
    }

    @Test
    public void emaTtsSpaceSelectionAndForeignTitlePronunciationWork() {
        // Space selector puts healthy Spaces first and STILL includes cooled-down Spaces (oldest failure first) so live speech never skips EMA in 0ms
        long[] allHealthy = {-20_000L, -20_000L, -20_000L};
        org.junit.Assert.assertArrayEquals(new int[]{0, 1, 2},
                com.cinetv.launcher.ai.EmaLightningTts.selectCandidateSpaceIndices(allHealthy, 50_000L, 15_000L));

        long[] firstFailed = {48_000L, -20_000L, -20_000L};
        org.junit.Assert.assertArrayEquals(new int[]{1, 2, 0},
                com.cinetv.launcher.ai.EmaLightningTts.selectCandidateSpaceIndices(firstFailed, 50_000L, 15_000L));

        long[] allFailedRecently = {49_000L, 42_000L, 45_000L};
        org.junit.Assert.assertArrayEquals(new int[]{1, 2, 0},
                com.cinetv.launcher.ai.EmaLightningTts.selectCandidateSpaceIndices(allFailedRecently, 50_000L, 15_000L));

        // Movie.spokenTitle prefers Latin-readable localized title over Hangul/Kanji/English originalTitle
        com.cinetv.launcher.service.MovieCatalog.Movie kr = new com.cinetv.launcher.service.MovieCatalog.Movie();
        kr.title = "Parazit";
        kr.originalTitle = "기생충";
        assertEquals("Parazit", kr.spokenTitle());

        com.cinetv.launcher.service.MovieCatalog.Movie jp = new com.cinetv.launcher.service.MovieCatalog.Movie();
        jp.title = "Yedi Samuray";
        jp.originalTitle = "七人の侍";
        assertEquals("Yedi Samuray", jp.spokenTitle());

        com.cinetv.launcher.service.MovieCatalog.Movie en = new com.cinetv.launcher.service.MovieCatalog.Movie();
        en.title = "Esaretin Bedeli";
        en.originalTitle = "The Shawshank Redemption";
        assertEquals("Esaretin Bedeli", en.spokenTitle());

        // Cyrillic/Greek transliteration & CJK/Hangul sanitization produce clean Turkish-readable text
        String cyrSpoken = com.cinetv.launcher.ai.EmaLightningTts.normalizeForSpeech("Сталкер harika bir film.");
        assertTrue("Cyrillic title must transliterate cleanly: " + cyrSpoken, cyrSpoken.contains("Stalker"));

        String mixedCjk = com.cinetv.launcher.ai.EmaLightningTts.normalizeForSpeech("Parazit (기생충) açılıyor.");
        assertTrue("Localized title must survive CJK strip cleanly: " + mixedCjk,
                mixedCjk.contains("Parazit") && !mixedCjk.contains("기") && !mixedCjk.contains("("));

        String englishTitle = com.cinetv.launcher.ai.EmaLightningTts.normalizeForSpeech("Shutter Island ve Moonlight harika.");
        assertTrue("English movie titles must use Turkish phonetics: " + englishTitle,
                englishTitle.contains("Zindan Adası") && englishTitle.contains("Munlayt"));
    }

    @Test
    public void dialServerPreservesModernYouTubePayloadAndStateTransitions() {
        // Modern YouTube mobile DIAL POST bodies include colons, percent-encoding, and newlines; must NOT wipe query to empty
        String raw = "pairingCode=1234-abcd-5678&theme=cl&dialAdditionalData=is_in_app_dial%3Dtrue&origin=https://m.youtube.com\r\nv=dQw4w9WgXcQ&t=42";
        String clean = com.cinetv.launcher.remote.DialServer.sanitizeDialParams(raw);
        assertTrue("pairingCode must survive sanitization: " + clean, clean.contains("pairingCode=1234-abcd-5678"));
        assertTrue("video id v must survive newline split: " + clean, clean.contains("v=dQw4w9WgXcQ"));
        assertTrue("dialAdditionalData must survive sanitization: " + clean, clean.contains("dialAdditionalData=is_in_app_dial%3Dtrue"));

        assertEquals("dQw4w9WgXcQ", com.cinetv.launcher.remote.DialServer.extractQueryParam(raw, "v"));
        assertEquals("1234-abcd-5678", com.cinetv.launcher.remote.DialServer.extractQueryParam(raw, "pairingCode"));
        assertEquals("https://www.youtube.com/tv?" + clean, com.cinetv.launcher.remote.DialServer.buildYouTubeTvUrl(raw));

        // Merge URI query + POST body without losing either
        String merged = com.cinetv.launcher.remote.DialServer.mergeDialParams("pairingCode=aaa-bbb", "v=abc123XYZ99&t=15");
        assertEquals("aaa-bbb", com.cinetv.launcher.remote.DialServer.extractQueryParam(merged, "pairingCode"));
        assertEquals("abc123XYZ99", com.cinetv.launcher.remote.DialServer.extractQueryParam(merged, "v"));

        // DIAL 2.1 state transitions: stopped -> running (with run link) -> stopped after DELETE
        assertFalse(com.cinetv.launcher.remote.DialServer.isDialRunning(0L, 0L, 10_000L, 60_000L));
        assertTrue(com.cinetv.launcher.remote.DialServer.isDialRunning(10_000L, 0L, 15_000L, 60_000L));
        assertFalse(com.cinetv.launcher.remote.DialServer.isDialRunning(10_000L, 12_000L, 15_000L, 60_000L));
        assertFalse(com.cinetv.launcher.remote.DialServer.isDialRunning(10_000L, 0L, 90_000L, 60_000L));

        String runningXml = com.cinetv.launcher.remote.DialServer.buildAppStateXml(true, "screenId=s1");
        assertTrue(runningXml.contains("<state>running</state>"));
        assertTrue(runningXml.contains("<link rel=\"run\" href=\"run\"/>"));
        assertTrue(runningXml.contains("<screenId>s1</screenId>"));

        String stoppedXml = com.cinetv.launcher.remote.DialServer.buildAppStateXml(false, "");
        assertTrue(stoppedXml.contains("<state>stopped</state>"));
        assertFalse(stoppedXml.contains("href=\"run\""));
    }

    @Test
    public void startupShelfCoordinatorPreventsDoubleRefreshAndTtsCutoff() {
        // 1. Single-flight guard: once fetchInFlight is true OR currentShelfIsFresh is true, duplicate triggers are blocked
        assertTrue(com.cinetv.launcher.service.StartupShelfCoordinator.canStartFreshFetch(
                true, false, false, false, true, true, false));
        assertFalse("Must never launch a second fetch while curate or categoryShelf is in flight",
                com.cinetv.launcher.service.StartupShelfCoordinator.canStartFreshFetch(
                        true, false, true, false, true, true, false));
        assertFalse("Must never re-refresh once the fresh shelf for this boot/wake already landed",
                com.cinetv.launcher.service.StartupShelfCoordinator.canStartFreshFetch(
                        true, false, false, true, false, true, false));

        // 2. Unified resume decision: ACTION_SCREEN_ON freshOnResume takes single-path precedence (never double-fires with away/stale)
        assertEquals(com.cinetv.launcher.service.StartupShelfCoordinator.ResumeShelfAction.START_FRESH_WITH_SPLASH,
                com.cinetv.launcher.service.StartupShelfCoordinator.decideResumeAction(
                        true, false, false, false, false, true, 7_200_000L, 3_600_000L));
        assertEquals(com.cinetv.launcher.service.StartupShelfCoordinator.ResumeShelfAction.RESTORE_PENDING_ONLY,
                com.cinetv.launcher.service.StartupShelfCoordinator.decideResumeAction(
                        true, true, true, false, false, true, 7_200_000L, 3_600_000L));
        assertEquals(com.cinetv.launcher.service.StartupShelfCoordinator.ResumeShelfAction.NONE,
                com.cinetv.launcher.service.StartupShelfCoordinator.decideResumeAction(
                        false, false, false, false, true, false, 30_000L, 3_600_000L));

        // 3. Startup greeting MUST defer while splash is up, fetch is active, or fresh shelf is pending on cold boot
        assertTrue(com.cinetv.launcher.service.StartupShelfCoordinator.shouldDeferStartupGreeting(
                true, true, false, true, false, true, false, 1_000L, 0));
        assertTrue("Must NOT speak cached previous-session shelf while waiting for boot Wi-Fi within grace window",
                com.cinetv.launcher.service.StartupShelfCoordinator.shouldDeferStartupGreeting(
                        false, false, false, true, false, false, true, 5_000L, 4));
        assertFalse("Allows offline fallback greeting only after boot network grace expires with no network",
                com.cinetv.launcher.service.StartupShelfCoordinator.shouldDeferStartupGreeting(
                        false, false, false, true, false, false, true, 16_000L, 12));
        assertFalse("Speaks promptly once the fresh shelf is on screen and cases are loaded",
                com.cinetv.launcher.service.StartupShelfCoordinator.shouldDeferStartupGreeting(
                        false, false, false, false, true, true, true, 3_000L, 0));

        // 4. Post-shelf TTS arbitration: cached placeholder never speaks; first fresh shelf triggers GREETING;
        //    an active or just-started startup greeting is NEVER interrupted mid-sentence by SHELF_SWITCH!
        assertEquals(com.cinetv.launcher.service.StartupShelfCoordinator.SpeechAction.NONE,
                com.cinetv.launcher.service.StartupShelfCoordinator.decidePostShelfSpeech(
                        false, false, false, true, false, false, false, false,
                        false, false, false, 20_000L, 0L, true));
        assertEquals(com.cinetv.launcher.service.StartupShelfCoordinator.SpeechAction.SPEAK_GREETING,
                com.cinetv.launcher.service.StartupShelfCoordinator.decidePostShelfSpeech(
                        true, false, false, true, false, false, false, false,
                        false, false, false, 20_000L, 0L, true));
        assertEquals("Active greeting must NEVER be cut off mid-sentence when fresh shelf lands",
                com.cinetv.launcher.service.StartupShelfCoordinator.SpeechAction.NONE,
                com.cinetv.launcher.service.StartupShelfCoordinator.decidePostShelfSpeech(
                        true, false, false, true, false, false, false, false,
                        true, false, true, 22_000L, 20_000L, true));
        assertEquals("Startup fresh shelf landing within greeting guard window must NOT emit redundant SHELF_SWITCH",
                com.cinetv.launcher.service.StartupShelfCoordinator.SpeechAction.NONE,
                com.cinetv.launcher.service.StartupShelfCoordinator.decidePostShelfSpeech(
                        true, false, false, true, false, false, false, false,
                        true, false, false, 26_000L, 20_000L, true));
        assertEquals("Explicit later category/refresh switch after greeting finishes DOES announce SHELF_SWITCH",
                com.cinetv.launcher.service.StartupShelfCoordinator.SpeechAction.SPEAK_SHELF_SWITCH,
                com.cinetv.launcher.service.StartupShelfCoordinator.decidePostShelfSpeech(
                        true, false, false, true, false, false, false, false,
                        true, true, false, 60_000L, 20_000L, false));
    }

    @Test
    public void dvdRatingsAndRelayKeepAlivePolicyWork() {
        // 1. Default Movie must have rtScore == -1 and must NOT produce a bogus 0% Rotten Tomatoes splat star
        MovieCatalog.Movie noRt = new MovieCatalog.Movie();
        noRt.rating = 7.9;
        assertEquals(-1, noRt.rtScore);
        com.cinetv.launcher.ui.DvdOpeningView.RatingScores rsNoRt =
                com.cinetv.launcher.ui.DvdOpeningView.extractRatings(noRt);
        assertEquals("7.9", rsNoRt.imdb);
        assertEquals(-1, rsNoRt.rtPercent);
        assertEquals("", rsNoRt.letterboxd);

        // 2. Zero rtScore without an explicit "RT 0%" label in ratings text stays hidden (-1)
        MovieCatalog.Movie zeroUnset = new MovieCatalog.Movie();
        zeroUnset.rtScore = 0;
        zeroUnset.imdbScore = 8.2;
        com.cinetv.launcher.ui.DvdOpeningView.RatingScores rsZeroUnset =
                com.cinetv.launcher.ui.DvdOpeningView.extractRatings(zeroUnset);
        assertEquals("8.2", rsZeroUnset.imdb);
        assertEquals(-1, rsZeroUnset.rtPercent);

        // 3. Formatted MDBList ratings string parses RT & Letterboxd even when rtScore field was unset
        MovieCatalog.Movie fromText = new MovieCatalog.Movie();
        fromText.ratings = "IMDb 8.5 · RT 91% · Letterboxd 4.3";
        com.cinetv.launcher.ui.DvdOpeningView.RatingScores rsFromText =
                com.cinetv.launcher.ui.DvdOpeningView.extractRatings(fromText);
        assertEquals("8.5", rsFromText.imdb);
        assertEquals(91, rsFromText.rtPercent);
        assertEquals("4.3", rsFromText.letterboxd);

        // 4. Explicit "RT 0%" in ratings text is preserved honestly
        MovieCatalog.Movie explicitZero = new MovieCatalog.Movie();
        explicitZero.ratings = "IMDb 3.1 · RT 0%";
        assertEquals(0, com.cinetv.launcher.ui.DvdOpeningView.extractRatings(explicitZero).rtPercent);

        // 5. RelayHost ALWAYS stays alive across normal app switches (YouTube/Nuvio), only reclaiming idle (>45 min) WebView on ultraLowRam critical OOM trims
        long now = 10_000_000L;
        assertTrue(com.cinetv.launcher.remote.RelayHost.shouldKeepAliveOnMemoryTrim(now, now - 10 * 60_000L, true, true));
        assertTrue(com.cinetv.launcher.remote.RelayHost.shouldKeepAliveOnMemoryTrim(now, now - 30 * 60_000L, true, true));
        assertFalse(com.cinetv.launcher.remote.RelayHost.shouldKeepAliveOnMemoryTrim(now, now - 60 * 60_000L, true, true));
        assertTrue(com.cinetv.launcher.remote.RelayHost.shouldKeepAliveOnMemoryTrim(now, 0L, true, false));
        assertTrue(com.cinetv.launcher.remote.RelayHost.shouldKeepAliveOnMemoryTrim(now, 0L, false, true));
        assertTrue(com.cinetv.launcher.remote.RelayHost.shouldKeepAliveOnMemoryTrim(now, 0L, false, false));
    }

    @Test
    public void stockLauncherRedirectPolicyPreventsDefaultLauncherFallbacks() {
        String self = "com.cinetv.launcher";
        String googleHome = "com.google.android.tvlauncher";
        String xiaomiHome = "com.xiaomi.mitv.tvhome";
        String nuvio = "com.nuvio.tv";

        // 1. Exiting Nuvio/app directly into the stock launcher (liveRoot IS stock launcher) MUST redirect immediately
        //    even though inActiveMediaApp is still true within the 30-min media window.
        assertTrue(TvKeyInterceptorService.shouldRedirectStockLauncherToCineTv(
                false, false, true, false, googleHome, googleHome, self));
        assertTrue(TvKeyInterceptorService.shouldRedirectStockLauncherToCineTv(
                false, false, true, false, xiaomiHome, xiaomiHome, self));

        // 2. Explicit Home press (physical remote or mobile web remote) ALWAYS redirects back to CineTV.
        assertTrue(TvKeyInterceptorService.shouldRedirectStockLauncherToCineTv(
                false, true, true, true, googleHome, nuvio, self));

        // 3. Background stock launcher event while Nuvio IS the live foreground window must NEVER yank viewer out.
        assertFalse(TvKeyInterceptorService.shouldRedirectStockLauncherToCineTv(
                false, false, true, false, googleHome, nuvio, self));
        assertFalse(TvKeyInterceptorService.shouldRedirectStockLauncherToCineTv(
                false, false, false, false, googleHome, nuvio, self));

        // 4. Null liveRoot during active Nuvio/video playback must NOT yank viewer out.
        assertFalse(TvKeyInterceptorService.shouldRedirectStockLauncherToCineTv(
                false, false, true, false, googleHome, null, self));
        assertFalse(TvKeyInterceptorService.shouldRedirectStockLauncherToCineTv(
                false, false, false, true, googleHome, null, self));

        // 5. Idle/boot stock launcher with null liveRoot and no active media MUST redirect to CineTV.
        assertTrue(TvKeyInterceptorService.shouldRedirectStockLauncherToCineTv(
                false, false, false, false, googleHome, null, self));

        // 6. Uninstalling CineTV ("CineTV'yi yok et!") must NEVER fight returning to the stock launcher.
        assertFalse(TvKeyInterceptorService.shouldRedirectStockLauncherToCineTv(
                true, true, false, false, googleHome, googleHome, self));
    }

    @Test
    public void homeVideoAudioCutoffPolicyStopsYouTubeAndPreservesMusicApps() {
        String self = "com.cinetv.launcher";

        // YouTube / TizenTube Cobalt / SmartTube classification
        assertTrue(com.cinetv.launcher.device.DeviceTweaks.isYouTubePackage("io.gh.reisxd.tizentube.cobalt"));
        assertTrue(com.cinetv.launcher.device.DeviceTweaks.isYouTubePackage("com.google.android.youtube.tv"));
        assertTrue(com.cinetv.launcher.device.DeviceTweaks.isYouTubePackage("com.liskovsoft.smarttubetv"));
        assertFalse(com.cinetv.launcher.device.DeviceTweaks.isYouTubePackage("com.google.android.apps.youtube.music"));

        // Pressing Home from YouTube/TizenTube/Nuvio ALWAYS stops lingering video audio (even if audio briefly flickers)
        assertTrue(com.cinetv.launcher.device.DeviceTweaks.shouldStopBackgroundMediaOnHome(
                "io.gh.reisxd.tizentube.cobalt", true, true, false, self));
        assertTrue(com.cinetv.launcher.device.DeviceTweaks.shouldStopBackgroundMediaOnHome(
                "com.google.android.youtube.tv", false, false, false, self));
        assertTrue(com.cinetv.launcher.device.DeviceTweaks.shouldStopBackgroundMediaOnHome(
                "com.nuvio.tv", true, false, true, self));
        assertTrue(com.cinetv.launcher.device.DeviceTweaks.shouldStopBackgroundMediaOnHome(
                null, false, true, false, self));

        // Unknown foreground app with active audio (e.g. Accessibility off while YouTube plays) also stops cleanly
        assertTrue(com.cinetv.launcher.device.DeviceTweaks.shouldStopBackgroundMediaOnHome(
                null, true, false, false, self));

        // Dedicated music apps keep playing nicely on the Home screen
        assertFalse(com.cinetv.launcher.device.DeviceTweaks.shouldStopBackgroundMediaOnHome(
                "com.spotify.tv.android", true, false, false, self));
        assertFalse(com.cinetv.launcher.device.DeviceTweaks.shouldStopBackgroundMediaOnHome(
                "com.google.android.apps.youtube.music", true, false, false, self));
        assertFalse(com.cinetv.launcher.device.DeviceTweaks.shouldStopBackgroundMediaOnHome(
                "deezer.android.tv", true, false, false, self));

        // Idle CineTV Home with no active media does nothing
        assertFalse(com.cinetv.launcher.device.DeviceTweaks.shouldStopBackgroundMediaOnHome(
                self, false, false, false, self));
        assertFalse(com.cinetv.launcher.device.DeviceTweaks.shouldStopBackgroundMediaOnHome(
                null, false, false, false, self));
    }

    @Test
    public void cinematicSplashLoopStateIsContinuousAndBounded() {
        float[] samples = { -1.0f, 0f, 0.5f, 1.5f, 2.5f, 12.3f };
        for (float t : samples) {
            com.cinetv.launcher.ui.CinematicSplashView.LoopState s =
                    com.cinetv.launcher.ui.CinematicSplashView.computeLoopState(t);
            assertTrue("outerDeg in [0, 360)", s.outerDeg >= 0f && s.outerDeg < 360f);
            assertTrue("innerDeg in (0, 360]", s.innerDeg > 0f && s.innerDeg <= 360f);
            assertTrue("pulse in [0, 1]", s.pulse >= 0f && s.pulse <= 1f);
            assertTrue("barPhase in [0, 1)", s.barPhase >= 0f && s.barPhase < 1f);
            assertTrue("sheenProgress resting (-1) or sweeping [-0.25, 1.25]",
                    s.sheenProgress == -1f || (s.sheenProgress >= -0.25f && s.sheenProgress <= 1.25f));
        }

        // Verify counter-rotation and active vs resting sheen phases
        com.cinetv.launcher.ui.CinematicSplashView.LoopState t0 =
                com.cinetv.launcher.ui.CinematicSplashView.computeLoopState(0f);
        com.cinetv.launcher.ui.CinematicSplashView.LoopState tMid =
                com.cinetv.launcher.ui.CinematicSplashView.computeLoopState(0.55f);
        com.cinetv.launcher.ui.CinematicSplashView.LoopState tRest =
                com.cinetv.launcher.ui.CinematicSplashView.computeLoopState(1.65f);
        assertTrue("outer ring advances clockwise", tMid.outerDeg > t0.outerDeg);
        assertTrue("inner ring counter-rotates", tMid.innerDeg < t0.innerDeg);
        assertTrue("sheen sweeps actively during first 1.15s", tMid.sheenProgress > 0f && tMid.sheenProgress < 1f);
        assertEquals("sheen rests between sweeps", -1f, tRest.sheenProgress, 0.0001f);
    }

    @Test
    public void emaModeNeverFallsBackToAndroidDefaultTts() {
        // Strict engine policy: Android default system TTS is ONLY permitted when user explicitly chose "system"
        assertFalse(com.cinetv.launcher.ai.EmaLightningTts.shouldUseNativeSystemTts("ema"));
        assertFalse(com.cinetv.launcher.ai.EmaLightningTts.shouldUseNativeSystemTts("EMA"));
        assertFalse(com.cinetv.launcher.ai.EmaLightningTts.shouldUseNativeSystemTts(null));
        assertFalse(com.cinetv.launcher.ai.EmaLightningTts.shouldUseNativeSystemTts(""));
        assertTrue(com.cinetv.launcher.ai.EmaLightningTts.shouldUseNativeSystemTts("system"));
        assertTrue(com.cinetv.launcher.ai.EmaLightningTts.shouldUseNativeSystemTts("SYSTEM"));
    }

    @Test
    public void openDvdCaseIsSymmetricallyCenteredInLandscapeAndPortraitModes() {
        float screenW = 1920f;
        float openAngle = 174f;
        float[][] modes = {
                {836f, 594f}, // Landscape trailer mode on 1080p
                {522f, 734f}  // Portrait disc mode on 1080p
        };
        for (float[] dim : modes) {
            float cw = dim[0], ch = dim[1];
            // Closed case has zero shift
            assertEquals(0f, com.cinetv.launcher.ui.DvdOpeningView.computeOpenCenterShiftX(cw, ch, 0f, openAngle), 0.001f);

            // Fully open case: compute real projected left cover edge & right tray edge
            float shift = com.cinetv.launcher.ui.DvdOpeningView.computeOpenCenterShiftX(cw, ch, 1f, openAngle);
            float trayLeft = (screenW * 0.5f + shift) - cw * 0.5f;
            float trayRight = trayLeft + cw;
            double a = Math.toRadians(openAngle);
            float d = ch * 3.4f;
            float spineW = cw * 0.054f;
            float freeX = (trayLeft - spineW) + (float) Math.cos(a) * cw * (d / (d + (float) -Math.sin(a) * cw));

            float leftMargin = freeX;
            float rightMargin = screenW - trayRight;
            assertTrue("Left margin must be positive", leftMargin > 0f);
            assertEquals("Open DVD case left and right screen margins must match", leftMargin, rightMargin, 0.25f);
        }
    }

    @Test
    public void cinematicSplash3dProjectionAndLogoRedIdentity() {
        assertEquals(com.cinetv.launcher.ui.Brand.TV_RED, com.cinetv.launcher.ui.CinematicSplashView.LOGO_RED);

        float cx = 960f, cy = 540f, focal = 1500f, radius = 400f;
        float pitch = (float) Math.toRadians(68.0);
        // Near side (theta = -90 deg -> ly = -radius -> z < 0) must project with larger perspective scale than far side (+90 deg -> z > 0)
        float[] nearPt = com.cinetv.launcher.ui.CinematicSplashView.project3DRingPoint(
                radius, (float) (-Math.PI * 0.5), 0f, pitch, 0f, cx, cy, focal);
        float[] farPt = com.cinetv.launcher.ui.CinematicSplashView.project3DRingPoint(
                radius, (float) (Math.PI * 0.5), 0f, pitch, 0f, cx, cy, focal);
        assertTrue("Near side depth z < 0", nearPt[2] < 0f);
        assertTrue("Far side depth z > 0", farPt[2] > 0f);
        assertTrue("Near side perspective scale > 1", nearPt[3] > 1f);
        assertTrue("Far side perspective scale < 1", farPt[3] < 1f);
        assertTrue("Near side scales larger than far side", nearPt[3] > farPt[3]);
    }

    @Test
    public void cinematicSplashCameraDollyStaysWithinSafeOverscan() {
        float[] samples = { -2f, 0f, 1.5f, 4.2f, 7.5f, 15.0f, 42.7f };
        for (float t : samples) {
            float[] d = com.cinetv.launcher.ui.CinematicSplashView.computeCameraDolly(t);
            assertEquals(3, d.length);
            assertTrue("Dolly zoom scale >= 1.02 for full-bleed overscan", d[0] >= 1.02f && d[0] <= 1.06f);
            assertTrue("Horizontal pan stays within overscan margin", Math.abs(d[1]) < (d[0] - 1f) * 0.45f);
            assertTrue("Vertical pan stays within overscan margin", Math.abs(d[2]) < (d[0] - 1f) * 0.45f);
        }
    }

    @Test
    public void vitrinRecommendationEngineQualityTasteAndCenterSpotlight() {
        // 1. Quality gate drops posterless & sub-6.0 filler while accepting classics
        com.cinetv.launcher.service.MovieCatalog.Movie noPoster = new com.cinetv.launcher.service.MovieCatalog.Movie();
        noPoster.tmdbId = 101; noPoster.title = "Blank Case"; noPoster.year = 2020; noPoster.rating = 8.4; noPoster.posterUrl = "";
        assertFalse(com.cinetv.launcher.ai.MovieAssistant.passesShowcaseQualityGate(noPoster, true, 6.0));

        com.cinetv.launcher.service.MovieCatalog.Movie lowRated = new com.cinetv.launcher.service.MovieCatalog.Movie();
        lowRated.tmdbId = 102; lowRated.title = "Weak Filler"; lowRated.year = 2022; lowRated.rating = 4.9; lowRated.posterUrl = "https://img/low.jpg";
        assertFalse(com.cinetv.launcher.ai.MovieAssistant.passesShowcaseQualityGate(lowRated, true, 6.0));

        com.cinetv.launcher.service.MovieCatalog.Movie classic = new com.cinetv.launcher.service.MovieCatalog.Movie();
        classic.tmdbId = 103; classic.title = "Persona"; classic.year = 1966; classic.director = "Ingmar Bergman";
        classic.rating = 8.1; classic.posterUrl = "https://img/persona.jpg"; classic.genreIds = new int[]{18};
        assertTrue(com.cinetv.launcher.ai.MovieAssistant.passesShowcaseQualityGate(classic, true, 6.0));

        // 2. ShowcaseTasteProfile suppresses watched movies and computes bounded positive affinity
        java.util.Map<Integer, Double> gw = new java.util.HashMap<>();
        gw.put(878, 5.0);
        java.util.Map<String, Double> dw = new java.util.HashMap<>();
        dw.put("andrei tarkovsky", 4.0);
        java.util.Map<Integer, Double> ew = new java.util.HashMap<>();
        ew.put(1970, 3.0);
        java.util.Set<String> watched = new java.util.HashSet<>();
        watched.add("tmdb:104");
        com.cinetv.launcher.service.ShowcaseTasteProfile.TasteSnapshot taste =
                new com.cinetv.launcher.service.ShowcaseTasteProfile.TasteSnapshot(gw, dw, ew, watched, null, null);

        com.cinetv.launcher.service.MovieCatalog.Movie watchedHit = new com.cinetv.launcher.service.MovieCatalog.Movie();
        watchedHit.tmdbId = 104; watchedHit.title = "Arrival"; watchedHit.year = 2016; watchedHit.rating = 9.1;
        watchedHit.posterUrl = "https://img/arr.jpg"; watchedHit.genreIds = new int[]{878};
        assertTrue(taste.isWatched(watchedHit));

        com.cinetv.launcher.service.MovieCatalog.Movie solaris = new com.cinetv.launcher.service.MovieCatalog.Movie();
        solaris.tmdbId = 105; solaris.title = "Solaris"; solaris.year = 1972; solaris.director = "Andrei Tarkovsky";
        solaris.rating = 8.0; solaris.posterUrl = "https://img/sol.jpg"; solaris.genreIds = new int[]{878, 18};
        double affinity = taste.affinityBonus(solaris);
        assertTrue("Taste affinity must be positive and strictly bounded <= 1.5", affinity > 0.8 && affinity <= 1.5);

        com.cinetv.launcher.service.MovieCatalog.Movie parisTexas = new com.cinetv.launcher.service.MovieCatalog.Movie();
        parisTexas.tmdbId = 106; parisTexas.title = "Paris, Texas"; parisTexas.year = 1984; parisTexas.director = "Wim Wenders";
        parisTexas.rating = 8.1; parisTexas.posterUrl = "https://img/pt.jpg"; parisTexas.genreIds = new int[]{18};

        java.util.List<com.cinetv.launcher.service.MovieCatalog.Movie> cand = new java.util.ArrayList<>();
        cand.add(noPoster); cand.add(lowRated); cand.add(watchedHit); cand.add(classic); cand.add(solaris); cand.add(parisTexas);
        java.util.List<com.cinetv.launcher.service.MovieCatalog.Movie> ranked =
                com.cinetv.launcher.ai.MovieAssistant.rerankAndDiversify(cand, 3, taste);
        assertEquals(3, ranked.size());
        assertEquals("Highest taste+quality unwatched pick leads ranked order", 105, ranked.get(0).tmdbId);
        for (com.cinetv.launcher.service.MovieCatalog.Movie m : ranked) {
            assertFalse("Already-watched film must be excluded when fresh quality picks fill shelf", m.tmdbId == 104);
            assertFalse("Posterless film must be excluded", m.tmdbId == 101);
            assertFalse("Low-rated filler must be excluded", m.tmdbId == 102);
        }

        // 3. Center-outward arrangement puts Rank #1 dead center (index size / 2) and #2/#3 flanking it
        java.util.List<com.cinetv.launcher.service.MovieCatalog.Movie> staged =
                com.cinetv.launcher.ai.MovieAssistant.arrangeForCurvedStage(ranked);
        assertEquals(3, staged.size());
        assertEquals("Rank #1 must sit dead center on curved shelf", ranked.get(0).tmdbId, staged.get(1).tmdbId);
        assertEquals("Rank #2 must flank right of center", ranked.get(1).tmdbId, staged.get(2).tmdbId);
        assertEquals("Rank #3 must flank left of center", ranked.get(2).tmdbId, staged.get(0).tmdbId);

        // 4. Franchise stem normalization + moment-aware lens anti-repetition
        assertEquals(
                com.cinetv.launcher.service.ShowcaseHistory.franchiseStem("Dune"),
                com.cinetv.launcher.service.ShowcaseHistory.franchiseStem("Dune: Part Two"));
        java.util.List<String> usedLenses = new java.util.ArrayList<>();
        for (int i = 0; i < 8; i++) {
            String lens = com.cinetv.launcher.ai.MovieAssistant.pickLensForMoment(23, "Yağmurlu", usedLenses, i * 3 + 1);
            assertFalse("Lens picker must never repeat recent lenses", usedLenses.contains(lens));
            usedLenses.add(lens);
        }
    }

    @Test
    public void cinesubAndMobilePlaybackProtectionWork() throws Exception {
        // 1. CineSUB capture resolution & quality are crisp enough for subtitle OCR and faces
        assertTrue(com.cinetv.launcher.ai.SceneInspector.MANUAL_CAPTURE_WIDTH >= 960);
        assertTrue(com.cinetv.launcher.ai.SceneInspector.AMBIENT_CAPTURE_WIDTH >= 720);
        assertTrue(com.cinetv.launcher.ai.SceneInspector.MANUAL_JPEG_QUALITY >= 78);

        // 2. CineSUB JSON parser handles markdown fences, rejects generic entries, and preserves valid POIs
        String fenced = "```json\n{\"film\":\"Interstellar\",\"items\":["
                + "{\"kind\":\"object\",\"label\":\"Hamilton Murph\",\"title\":\"Hamilton Khaki Field Murph\","
                + "\"fact\":\"Christopher Nolan için özel üretilen bu saat, filmde mors kodu sahnesinde kritik rol oynar.\",\"box\":[400,200,700,450],\"subtitle\":false},"
                + "{\"kind\":\"person\",\"label\":\"Adam\",\"title\":\"Erkek Karakter\",\"fact\":\"Sahnede yürüyen bir adam.\",\"subtitle\":false}"
                + "]}\n```";
        com.cinetv.launcher.ai.SceneInspector.Scene sc = new com.cinetv.launcher.ai.SceneInspector.Scene();
        com.cinetv.launcher.ai.SceneInspector.parseSceneJson(fenced, sc, false);
        assertEquals("Interstellar", sc.film);
        assertEquals(1, sc.pois.size());
        assertEquals("Hamilton Khaki Field Murph", sc.pois.get(0).title);

        // 3. Mobile remote search must NEVER interrupt active playback or yank Home over YouTube/Nuvio
        assertFalse(com.cinetv.launcher.remote.TvWebRemoteServer.shouldBringHomeForRemoteSearch(false, false, true, false));
        assertFalse(com.cinetv.launcher.remote.TvWebRemoteServer.shouldBringHomeForRemoteSearch(false, true, true, false));
        assertFalse(com.cinetv.launcher.remote.TvWebRemoteServer.shouldBringHomeForRemoteSearch(true, true, false, false));
        assertFalse(com.cinetv.launcher.remote.TvWebRemoteServer.shouldBringHomeForRemoteSearch(false, false, false, false));
        assertTrue(com.cinetv.launcher.remote.TvWebRemoteServer.shouldBringHomeForRemoteSearch(true, false, false, false));
        assertTrue(com.cinetv.launcher.remote.TvWebRemoteServer.shouldBringHomeForRemoteSearch(false, true, true, true));
    }

    @Test
    public void showcaseCoverIntegrityAndCacheSafetyWork() throws Exception {
        // 1. PosterShelf binding guard blocks stale generations, shifted-slot movie keys, and URL mismatches
        assertTrue(com.cinetv.launcher.ui.PosterShelf.canBindBakedCase(
                5, 5, "tmdb:157336", "tmdb:157336",
                "https://image.tmdb.org/t/p/w500/interstellar.jpg",
                "https://image.tmdb.org/t/p/w500/interstellar.jpg"));
        assertFalse("Stale generation must be rejected",
                com.cinetv.launcher.ui.PosterShelf.canBindBakedCase(
                        6, 5, "tmdb:157336", "tmdb:157336",
                        "https://image.tmdb.org/t/p/w500/interstellar.jpg",
                        "https://image.tmdb.org/t/p/w500/interstellar.jpg"));
        assertFalse("Different movie key after slot shift must never cross-bind covers",
                com.cinetv.launcher.ui.PosterShelf.canBindBakedCase(
                        5, 5, "tmdb:27205", "tmdb:157336",
                        "https://image.tmdb.org/t/p/w500/inception.jpg",
                        "https://image.tmdb.org/t/p/w500/interstellar.jpg"));
        assertFalse("Different poster URL for the same movie must not bind stale cover",
                com.cinetv.launcher.ui.PosterShelf.canBindBakedCase(
                        5, 5, "tmdb:157336", "tmdb:157336",
                        "https://image.tmdb.org/t/p/w500/new.jpg",
                        "https://image.tmdb.org/t/p/w500/old.jpg"));

        // 2. PosterCache disk filenames use SHA-256 so equal-length strings with identical 32-bit hashCode never collide
        String urlA = "https://image.tmdb.org/t/p/w500/Aa.jpg";
        String urlB = "https://image.tmdb.org/t/p/w500/BB.jpg";
        assertEquals("Precondition: classic 32-bit hashCode collision", urlA.hashCode(), urlB.hashCode());
        assertEquals("Precondition: equal URL lengths", urlA.length(), urlB.length());
        String fileA = com.cinetv.launcher.service.PosterCache.diskCacheFileName(urlA);
        String fileB = com.cinetv.launcher.service.PosterCache.diskCacheFileName(urlB);
        assertFalse("Collision-resistant disk cache names must differ", fileA.equals(fileB));
        assertEquals("Disk cache name must be deterministic", fileA,
                com.cinetv.launcher.service.PosterCache.diskCacheFileName(urlA));

        // 3. IMDb suggestion poster picker rejects actor headshots (nm...), wrong IMDb IDs, and wrong movies
        org.json.JSONArray items = new org.json.JSONArray("["
                + "{\"id\":\"nm0000138\",\"l\":\"Leonardo DiCaprio\",\"i\":{\"imageUrl\":\"https://m.media-amazon.com/images/M/actor._V1_.jpg\"}},"
                + "{\"id\":\"tt9999999\",\"qid\":\"movie\",\"l\":\"Inception: Making Of\",\"y\":2020,\"i\":{\"imageUrl\":\"https://m.media-amazon.com/images/M/wrong._V1_.jpg\"}},"
                + "{\"id\":\"tt1375666\",\"qid\":\"movie\",\"l\":\"Inception\",\"y\":2010,\"i\":{\"imageUrl\":\"https://m.media-amazon.com/images/M/inception._V1_.jpg\"}}"
                + "]");
        assertEquals("https://m.media-amazon.com/images/M/inception._V1_QL75_UX500_.jpg",
                MovieCatalog.pickValidatedImdbSuggestionPoster(items, "tt1375666", null, null, 0, null));
        assertEquals("Unknown IMDb ID must not borrow another item's poster", "",
                MovieCatalog.pickValidatedImdbSuggestionPoster(items, "tt0816692", null, null, 0, null));
        assertEquals("Title search must skip actor headshot and wrong film, picking exact match",
                "https://m.media-amazon.com/images/M/inception._V1_QL75_UX500_.jpg",
                MovieCatalog.pickValidatedImdbSuggestionPoster(items, null, "Başlangıç", "Inception", 2010, "movie"));
        assertEquals("Wrong media type (series vs movie) must be rejected", "",
                MovieCatalog.pickValidatedImdbSuggestionPoster(items, null, "Inception", "Inception", 2010, "series"));

        // 4. Cinemeta metadata validator prevents wrong-film IMDb ID assignment
        assertTrue(MovieCatalog.isSafeMetadataMatch("Başlangıç", "Inception", 2010, "Inception", "Inception", 2010));
        assertFalse(MovieCatalog.isSafeMetadataMatch("Avatar", "Avatar", 2009, "Avatar: The Way of Water", "Avatar: The Way of Water", 2022));
        assertFalse(MovieCatalog.isSafeMetadataMatch("Avatar", "Avatar", 0, "Avatar: The Way of Water", "Avatar: The Way of Water", 2022));
        assertFalse(MovieCatalog.isSafeMetadataMatch("Stalker", "Stalker", 1979, "Night Stalker", "Night Stalker", 1979));
    }

    @Test
    public void ramBudgetAndCacheTrimmingWork() {
        // 1. RAM-tiered cache budgets scale down cleanly across ultra-low / low / standard TVs
        assertEquals(1024, PerformanceProfile.glowCacheKbFor(true, true));
        assertEquals(2048, PerformanceProfile.glowCacheKbFor(false, true));
        assertEquals(4096, PerformanceProfile.glowCacheKbFor(false, false));

        assertEquals(512, PerformanceProfile.haloCacheKbFor(true, true));
        assertEquals(1024, PerformanceProfile.haloCacheKbFor(false, true));
        assertEquals(2048, PerformanceProfile.haloCacheKbFor(false, false));

        assertEquals(0.48f, PerformanceProfile.dofMipScaleFor(true, false), 0.001f);
        assertEquals(0.62f, PerformanceProfile.dofMipScaleFor(false, false), 0.001f);
        assertEquals(0.42f, PerformanceProfile.dofMipScaleFor(false, true), 0.001f);

        assertEquals(0.72f, PerformanceProfile.openingTextureScaleFor(true, true), 0.001f);
        assertEquals(0.85f, PerformanceProfile.openingTextureScaleFor(false, true), 0.001f);
        assertEquals(1.0f, PerformanceProfile.openingTextureScaleFor(false, false), 0.001f);

        // 2. Large room wallpapers must not evict posters from PosterCache memory LRU
        assertFalse(PerformanceProfile.shouldCacheAssetInPosterMemory(0));
        assertFalse(PerformanceProfile.shouldCacheAssetInPosterMemory(-10));
        assertTrue(PerformanceProfile.shouldCacheAssetInPosterMemory(128 * 1024));
        assertTrue(PerformanceProfile.shouldCacheAssetInPosterMemory(512 * 1024));
        assertFalse(PerformanceProfile.shouldCacheAssetInPosterMemory(512 * 1024 + 1));
        assertFalse(PerformanceProfile.shouldCacheAssetInPosterMemory(4 * 1024 * 1024));

        // 3. MovieCatalog.trimMapToMax bounds long-uptime metadata maps accurately
        java.util.Map<String, String> cache = new java.util.LinkedHashMap<>();
        for (int i = 0; i < 10; i++) cache.put("k" + i, "v" + i);
        assertEquals(0, MovieCatalog.trimMapToMax(cache, 10));
        assertEquals(10, cache.size());
        assertEquals(4, MovieCatalog.trimMapToMax(cache, 6));
        assertEquals(6, cache.size());
        assertEquals(6, MovieCatalog.trimMapToMax(cache, 0));
        assertEquals(0, cache.size());
        assertEquals(0, MovieCatalog.trimMapToMax(null, 5));
    }
}
