package com.cinetv.launcher;

import com.cinetv.launcher.device.PerformanceProfile;
import com.cinetv.launcher.ui.AppGrid;
import com.cinetv.launcher.ui.Blur;
import com.cinetv.launcher.ui.DvdCase;
import com.cinetv.launcher.ui.DvdOpeningView;
import com.cinetv.launcher.ui.PosterShelf;
import com.cinetv.launcher.ui.SpatialOptics;

import org.junit.Test;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

/**
 * JVM unit tests for:
 *  - Low-RAM Nuvio/third-party foreground protection (TvKeyInterceptorService)
 *  - Low-spec search showcase baking & culling order (PosterShelf)
 *  - Focus-reactive spatial optical lighting & parallax math (SpatialOptics)
 */
public class SpatialAndGuardTest {

    private static final String SELF = "com.cinetv.launcher";

    // ---- 1. Low-RAM Nuvio / Foreground App Guard ------------------------------------------------

    @Test
    public void isThirdPartyForegroundApp_identifiesNuvioAndExcludesSystemAndLaunchers() {
        assertTrue(TvKeyInterceptorService.isThirdPartyForegroundApp("com.nuvio.tv", SELF));
        assertTrue(TvKeyInterceptorService.isThirdPartyForegroundApp("com.netflix.ninja", SELF));
        assertTrue(TvKeyInterceptorService.isThirdPartyForegroundApp("com.google.android.youtube.tv", SELF));

        assertFalse(TvKeyInterceptorService.isThirdPartyForegroundApp(null, SELF));
        assertFalse(TvKeyInterceptorService.isThirdPartyForegroundApp("", SELF));
        assertFalse(TvKeyInterceptorService.isThirdPartyForegroundApp(SELF, SELF));
        assertFalse(TvKeyInterceptorService.isThirdPartyForegroundApp("com.android.systemui", SELF));
        assertFalse(TvKeyInterceptorService.isThirdPartyForegroundApp("android", SELF));
        assertFalse(TvKeyInterceptorService.isThirdPartyForegroundApp("com.google.android.tvlauncher", SELF));
        assertFalse(TvKeyInterceptorService.isThirdPartyForegroundApp("com.android.tv", SELF));
    }

    @Test
    public void shouldDismissForegroundToHome_neverInterruptsNuvioOrUnknownFgOnLowRamRespawn() {
        // Low-RAM AccessibilityService respawn often yields fg == null while user browses Nuvio
        assertFalse(TvKeyInterceptorService.shouldDismissForegroundToHome(
                false, true, false, false, null, SELF));
        assertFalse(TvKeyInterceptorService.shouldDismissForegroundToHome(
                false, true, false, false, "", SELF));
        // Nuvio / YouTube / any third-party app must NEVER be dismissed
        assertFalse(TvKeyInterceptorService.shouldDismissForegroundToHome(
                false, true, false, false, "com.nuvio.tv", SELF));
        assertFalse(TvKeyInterceptorService.shouldDismissForegroundToHome(
                false, true, true, false, "com.google.android.tvlauncher", SELF));
        assertFalse(TvKeyInterceptorService.shouldDismissForegroundToHome(
                false, true, false, true, "com.android.tv", SELF));
        // Already in front
        assertFalse(TvKeyInterceptorService.shouldDismissForegroundToHome(
                true, true, false, false, "com.google.android.tvlauncher", SELF));
    }

    @Test
    public void shouldDismissForegroundToHome_allowsDismissOnlyForConfirmedStockLauncherOrLiveTv() {
        assertTrue(TvKeyInterceptorService.shouldDismissForegroundToHome(
                false, true, false, false, "com.google.android.tvlauncher", SELF));
        assertTrue(TvKeyInterceptorService.shouldDismissForegroundToHome(
                false, true, false, false, "com.android.tv", SELF));
        assertFalse(TvKeyInterceptorService.shouldDismissForegroundToHome(
                false, false, false, false, "com.android.tv", SELF));
    }

    // ---- 2. Low-Spec Search Showcase Baking & Culling -------------------------------------------

    @Test
    public void computeBakeOrder_linearSearchStartsOutwardWithNoTailWraparound() {
        List<Integer> order = PosterShelf.computeBakeOrder(0, 8, false);
        assertEquals(Arrays.asList(0, 1, 2, 3, 4, 5, 6, 7), order);

        // Focused in the middle of a linear search shelf expands outward without wrapping
        List<Integer> mid = PosterShelf.computeBakeOrder(2, 6, false);
        assertEquals(Arrays.asList(2, 3, 1, 4, 0, 5), mid);
    }

    @Test
    public void computeBakeOrder_circularCoversAllSlotsSymmetricallyWithoutDuplicates() {
        List<Integer> order = PosterShelf.computeBakeOrder(0, 10, true);
        assertEquals(10, order.size());
        assertEquals(Integer.valueOf(0), order.get(0));
        assertEquals(Integer.valueOf(1), order.get(1));
        assertEquals(Integer.valueOf(9), order.get(2));
        Set<Integer> unique = new HashSet<>(order);
        assertEquals(10, unique.size());
    }

    @Test
    public void shouldCullCase_linearSearchDoesNotDropVisibleTailCases() {
        // 6 search results on a 1920px shelf: slot 5 is absDist = 5 > count/2 + 0.5 (3.5)
        // Must NOT be culled on a linear shelf if still inside viewport!
        assertFalse(PosterShelf.shouldCullCase(1600f, 150f, 1920f, 5f, 6, false));
        // Still culls when genuinely off-screen
        assertTrue(PosterShelf.shouldCullCase(2400f, 150f, 1920f, 5f, 6, false));
        // Circular shelf DOES cull the back half of the ring beyond count/2 + 0.5
        assertTrue(PosterShelf.shouldCullCase(1600f, 150f, 1920f, 4f, 6, true));
    }

    // ---- 3. Focus-Reactive Spatial Optics Math --------------------------------------------------

    @Test
    public void spatialOptics_normalizesSpecularParallaxAndTiltDeterministically() {
        assertEquals(-1f, SpatialOptics.normalizeCoord(0f, 1920f), 1e-4f);
        assertEquals(0f, SpatialOptics.normalizeCoord(960f, 1920f), 1e-4f);
        assertEquals(1f, SpatialOptics.normalizeCoord(1920f, 1920f), 1e-4f);

        assertTrue(SpatialOptics.specularShiftX(1f) > 0.3f);
        assertTrue(SpatialOptics.specularShiftX(-1f) < -0.3f);
        assertEquals(0f, SpatialOptics.specularShiftY(0f), 1e-4f);

        float[] pxy = new float[2];
        SpatialOptics.parallaxOffset(1f, -1f, 20f, pxy);
        assertEquals(-20f, pxy[0], 1e-4f);
        assertEquals(13f, pxy[1], 1e-4f);

        float[] rot = new float[2];
        SpatialOptics.focusTiltDegrees(1f, -1f, 5f, rot);
        assertTrue(rot[0] > 0f);
        assertEquals(5f, rot[1], 1e-4f);

        int blended = SpatialOptics.blendArgb(0xFF000000, 0xFFFFFFFF, 0.5f);
        assertEquals(0xFF808080, blended);

        int shadow = SpatialOptics.tintedShadowColor(0xFF7DD3FC, 180);
        assertEquals(180, (shadow >>> 24) & 0xFF);
        assertTrue(((shadow) & 0xFF) > ((shadow >>> 16) & 0xFF));

        int bLeft = SpatialOptics.lightBucket(-1f, -1f);
        int bRight = SpatialOptics.lightBucket(1f, 1f);
        assertNotEquals(bLeft, bRight);
    }

    @Test
    public void spatialOptics_notifiesRegisteredListenersOnFocusChange() {
        AtomicInteger calls = new AtomicInteger();
        Runnable listener = calls::incrementAndGet;
        SpatialOptics.registerListener(listener);
        try {
            SpatialOptics.updateFocus(100f, 100f, 1920f, 1080f, 0xFF38BDF8);
            SpatialOptics.updateFocus(1800f, 900f, 1920f, 1080f, 0xFFA855F7);
            assertTrue("Expected focus updates to notify spatial optics listeners", calls.get() >= 2);
            assertEquals(0xFFA855F7, SpatialOptics.focusAccent());
        } finally {
            SpatialOptics.unregisterListener(listener);
        }
    }

    // ---- 4. Photorealistic DVD Case Interior Math -----------------------------------------------

    @Test
    public void dvdInterior_editionNumberIsDeterministicAndThreeDigit() {
        int a = DvdOpeningView.computeEditionNumber("Interstellar", 2014);
        int b = DvdOpeningView.computeEditionNumber("Interstellar", 2014);
        int c = DvdOpeningView.computeEditionNumber("The Godfather", 1972);
        assertEquals(a, b);
        assertTrue(a >= 100 && a <= 998);
        assertTrue(c >= 100 && c <= 998);
        assertNotEquals(a, c);
        int nul = DvdOpeningView.computeEditionNumber(null, 0);
        assertTrue(nul >= 100 && nul <= 998);
    }

    @Test
    public void dvdInterior_discDiffractionKeepsSilkscreenSubtleAndMirrorRingVivid() {
        int silkIdle = DvdOpeningView.computeDiscDiffractionAlpha(false, false);
        int silkSpin = DvdOpeningView.computeDiscDiffractionAlpha(true, false);
        int mirrorIdle = DvdOpeningView.computeDiscDiffractionAlpha(false, true);
        int mirrorSpin = DvdOpeningView.computeDiscDiffractionAlpha(true, true);

        assertTrue(silkIdle < silkSpin);
        assertTrue(mirrorIdle < mirrorSpin);
        assertTrue("Printed silkscreen label must be much more subtle than exposed metallic mirror ring",
                silkSpin < mirrorIdle);
    }

    @Test
    public void dvdInterior_hubRosettePetalsAreEvenlySpacedAcrossFullCircle() {
        int total = 12;
        float step = (float) (Math.PI * 2.0 / total);
        for (int i = 1; i < total; i++) {
            float prev = DvdOpeningView.computeHubPetalAngleRad(i - 1, total);
            float curr = DvdOpeningView.computeHubPetalAngleRad(i, total);
            assertEquals(step, curr - prev, 1e-4f);
        }
    }

    @Test
    public void dvdSpine_catalogNumberIsDeterministicAndWithinRange() {
        int a = DvdCase.computeSpineCatalogNumber("In the Mood for Love", 2000);
        int b = DvdCase.computeSpineCatalogNumber("in the mood for love", 2000);
        int c = DvdCase.computeSpineCatalogNumber("Oldboy", 2003);
        int empty = DvdCase.computeSpineCatalogNumber(null, 0);
        assertEquals(a, b);
        assertTrue(a >= 1 && a <= 999);
        assertTrue(c >= 1 && c <= 999);
        assertTrue(empty >= 1 && empty <= 999);
        assertNotEquals(a, c);
    }

    // ---- 5. Linear-Light Optical Bokeh & f/1.8 Aperture Specs -----------------------------------

    @Test
    public void blur_linearLightPreservesSpecularHighlightsAndRoundTrips() {
        assertEquals(0, Blur.linearToSrgb(Blur.srgbToLinear(0)));
        assertEquals(128, Blur.linearToSrgb(Blur.srgbToLinear(128)));
        assertEquals(255, Blur.linearToSrgb(Blur.srgbToLinear(255)));

        // Equal mix of pitch black (0) and specular highlight (255) in linear photon energy (~180 vs flat 127)
        int mixed = Blur.linearToSrgb((Blur.srgbToLinear(0) + Blur.srgbToLinear(255)) / 2);
        assertTrue("Linear-light optical blur must preserve luminous bokeh highlights", mixed >= 175 && mixed <= 185);
    }

    @Test
    public void apertureDoF_outerEdgesReachDeepBokehWhileCenterRemainsSharp() {
        assertEquals(0f, PosterShelf.computeShelfDepthBlur(0f, 0f, 0f), 1e-4f);
        assertEquals(0f, PosterShelf.computeShelfDepthBlur(0f, 0f, 1f), 1e-4f);
        assertEquals(1f, PosterShelf.computeShelfDepthBlur(4f, 0f, 0f), 1e-4f);
        assertEquals(1f, PosterShelf.computeShelfDepthBlur(3.2f, 0f, 1f), 1e-4f);

        int[] low = DvdOpeningView.computeApertureBlurSpec(PerformanceProfile.Tier.LOW, false);
        int[] mid = DvdOpeningView.computeApertureBlurSpec(PerformanceProfile.Tier.MID, false);
        int[] high = DvdOpeningView.computeApertureBlurSpec(PerformanceProfile.Tier.HIGH, false);
        assertArrayEquals(new int[]{3, 2}, low);
        assertArrayEquals(new int[]{2, 3}, mid);
        assertArrayEquals(new int[]{2, 4}, high);
        assertTrue(low[0] >= mid[0] && mid[0] >= high[0]);
        assertTrue("Shallow photographic optical bokeh spread should stay natural (~6-8px) across tiers",
                low[0] * low[1] >= 6 && low[0] * low[1] <= 10
                        && mid[0] * mid[1] >= 6 && mid[0] * mid[1] <= 10
                        && high[0] * high[1] >= 6 && high[0] * high[1] <= 10);
    }

    @Test
    public void appGrid_neighborShiftKeepsFocusedTileCenteredAndPartsAdjacentTilesEvenly() {
        float shift = 22f;
        assertEquals(0f, AppGrid.computeTileShiftX(2, 2, shift), 1e-4f);
        assertEquals(-shift, AppGrid.computeTileShiftX(0, 2, shift), 1e-4f);
        assertEquals(-shift, AppGrid.computeTileShiftX(1, 2, shift), 1e-4f);
        assertEquals(shift, AppGrid.computeTileShiftX(3, 2, shift), 1e-4f);
        assertEquals(shift, AppGrid.computeTileShiftX(4, 2, shift), 1e-4f);

        // Moving left/right to another tile leaves zero residual shift on the newly focused tile
        assertEquals(0f, AppGrid.computeTileShiftX(3, 3, shift), 1e-4f);
        assertEquals(-shift, AppGrid.computeTileShiftX(2, 3, shift), 1e-4f);
        assertEquals(0f, AppGrid.computeTileShiftX(2, -1, shift), 1e-4f);
    }
}
