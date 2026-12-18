package com.cinetv.launcher.ui;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * Shared focus-reactive spatial lighting &amp; optical parallax state for CineTV's entire UI.
 *
 * <p>Whenever D-pad focus moves anywhere on screen (header, clock, search bar, DVD showcase,
 * genre rail, app dock, Control Center, or modals), {@link #updateFocus} updates the global
 * normalized focus coordinates {@code (nx, ny)} in {@code [-1, 1]} and the active accent color.
 * All spatial glass surfaces ({@link Glass}, {@link GlassBevelView}, {@link ShelfRail},
 * {@link TimepieceObservatory.PlateDrawable}) derive their directional specular shine angle,
 * volumetric glow offset, Fresnel rim bias, and 3D parallax attitude from this single source of truth.
 *
 * <p>All math helpers are pure and Android-free so they can be verified directly by JVM unit tests.
 */
public final class SpatialOptics {

    private static volatile float focusNx = 0f;
    private static volatile float focusNy = 0f;
    private static volatile float lastDirX = 0f;
    private static volatile float lastDirY = 0f;
    private static volatile int focusAccent = 0xFF7DD3FC;
    private static volatile float speechEnergy = 0f;

    private static final List<WeakReference<Runnable>> listeners = new ArrayList<>();

    private SpatialOptics() {}

    /**
     * Physical per-room 3D lighting rig shared across DVD cases, shelf shadows, reflections,
     * and room-native glass/chrome materials so every UI element inhabits the same architectural space.
     */
    public static final class RoomLight {
        public final float lx, ly, lz;
        public final int bounceRgb;
        public final int bounceAlpha;
        public final int rimRgb;
        public final int rimAlpha;
        public final int shadowRgb;
        public final int floorTintRgb;
        public final int floorTintAlpha;

        RoomLight(float lx, float ly, float lz, int bounceRgb, int bounceAlpha,
                  int rimRgb, int rimAlpha, int shadowRgb, int floorTintRgb, int floorTintAlpha) {
            float len = (float) Math.sqrt(lx * lx + ly * ly + lz * lz);
            if (len < 1e-4f) len = 1f;
            this.lx = lx / len;
            this.ly = ly / len;
            this.lz = lz / len;
            this.bounceRgb = bounceRgb & 0x00FFFFFF;
            this.bounceAlpha = bounceAlpha;
            this.rimRgb = rimRgb & 0x00FFFFFF;
            this.rimAlpha = rimAlpha;
            this.shadowRgb = shadowRgb & 0x00FFFFFF;
            this.floorTintRgb = floorTintRgb & 0x00FFFFFF;
            this.floorTintAlpha = floorTintAlpha;
        }

        private static final RoomLight GLASS = new RoomLight(
                -0.16f, -0.76f, -0.63f, 0x38BDF8, 42, 0x7DD3FC, 54, 0x030C20, 0x06162E, 44);
        private static final RoomLight METAL = new RoomLight(
                -0.46f, -0.58f, -0.67f, 0xCBD5E1, 34, 0xE6D8BE, 48, 0x07090D, 0x0F131A, 48);
        private static final RoomLight CINEMA = new RoomLight(
                -0.22f, -0.76f, -0.61f, 0xD97706, 46, 0xF5C26B, 56, 0x120305, 0x1E050A, 58);
        private static final RoomLight CLOSET = new RoomLight(
                -0.18f, -0.74f, -0.65f, 0xF5F0E6, 40, 0xFFFDF8, 44, 0x262422, 0xDFD9CE, 36);
        private static final RoomLight NEON = new RoomLight(
                -0.58f, -0.34f, -0.74f, 0xF43F5E, 52, 0x22D3EE, 64, 0x0A061A, 0x0B081E, 56);
        private static final RoomLight REDCARPET = new RoomLight(
                -0.34f, -0.72f, -0.60f, 0xBE123C, 48, 0xFDE68A, 58, 0x180207, 0x24030A, 58);

        public static RoomLight forTheme(String themeId) {
            if (themeId == null) return GLASS;
            switch (themeId) {
                case "metal": return METAL;
                case "cinema": return CINEMA;
                case "closet": return CLOSET;
                case "neon": return NEON;
                case "redcarpet": return REDCARPET;
                default: return GLASS;
            }
        }
    }


    /** Pure clamp to {@code [min, max]}. */
    public static float clamp(float value, float min, float max) {
        if (Float.isNaN(value)) return min;
        return Math.max(min, Math.min(max, value));
    }

    /** Pure normalization of a screen coordinate into {@code [-1, 1]} around the screen center. */
    public static float normalizeCoord(float pos, float size) {
        if (size <= 1f) return 0f;
        return clamp((pos / size - 0.5f) * 2f, -1f, 1f);
    }

    /**
     * Pure directional specular highlight shift in {@code [-0.42, 0.42]} based on the current
     * focus light vector, so glass sheen and Fresnel catchlights glide naturally with focus.
     */
    public static float specularShiftX(float nx) {
        return clamp(nx * 0.38f, -0.42f, 0.42f);
    }

    public static float specularShiftY(float ny) {
        return clamp(ny * 0.28f, -0.32f, 0.32f);
    }

    /**
     * Pure multi-plane counter-parallax offset in pixels for a UI depth plane.
     * Foreground planes use larger {@code depthPx} than midground planes.
     */
    public static void parallaxOffset(float nx, float ny, float depthPx, float[] outXY) {
        if (outXY == null || outXY.length < 2) return;
        float cx = clamp(nx, -1f, 1f);
        float cy = clamp(ny, -1f, 1f);
        outXY[0] = -cx * depthPx;
        outXY[1] = -cy * (depthPx * 0.65f);
    }

    /**
     * Pure 3D spatial attitude tilt in degrees ({@code outRotXY[0] = rotationX},
     * {@code outRotXY[1] = rotationY}) gently facing the viewer from the focus position.
     */
    public static void focusTiltDegrees(float nx, float ny, float maxDeg, float[] outRotXY) {
        if (outRotXY == null || outRotXY.length < 2) return;
        float cx = clamp(nx, -1f, 1f);
        float cy = clamp(ny, -1f, 1f);
        outRotXY[0] = -cy * (maxDeg * 0.72f);
        outRotXY[1] = cx * maxDeg;
    }

    /** Pure ARGB color blend without Android framework dependency. */
    public static int blendArgb(int c1, int c2, float ratio) {
        float t = clamp(ratio, 0f, 1f);
        float inv = 1f - t;
        int a1 = (c1 >>> 24) & 0xFF, r1 = (c1 >>> 16) & 0xFF, g1 = (c1 >>> 8) & 0xFF, b1 = c1 & 0xFF;
        int a2 = (c2 >>> 24) & 0xFF, r2 = (c2 >>> 16) & 0xFF, g2 = (c2 >>> 8) & 0xFF, b2 = c2 & 0xFF;
        int a = Math.round(a1 * inv + a2 * t);
        int r = Math.round(r1 * inv + r2 * t);
        int g = Math.round(g1 * inv + g2 * t);
        int b = Math.round(b1 * inv + b2 * t);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    /** Deep obsidian shadow subtly infused with the active accent color for spatial elevation depth. */
    public static int tintedShadowColor(int accent, int alpha) {
        int a = Math.max(0, Math.min(255, alpha));
        int r = ((accent >>> 16) & 0xFF) / 5;
        int g = ((accent >>> 8) & 0xFF) / 5;
        int b = (accent & 0xFF) / 5;
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    /** Quantized light bucket {@code [0..8]} used to cache optical shaders without per-frame allocation. */
    public static int lightBucket(float nx, float ny) {
        int bx = Math.round((clamp(nx, -1f, 1f) + 1f) * 2f); // 0..4
        int by = Math.round((clamp(ny, -1f, 1f) + 1f) * 1f); // 0..2
        return bx * 3 + by;
    }

    public static float focusNx() {
        return focusNx;
    }

    public static float focusNy() {
        return focusNy;
    }

    public static float lastDirX() {
        return lastDirX;
    }

    public static float lastDirY() {
        return lastDirY;
    }

    public static int focusAccent() {
        return focusAccent;
    }

    /** Current real-time TTS voice energy in {@code [0, 1]} driving glow/bokeh/halo reactivity. */
    public static float speechEnergy() {
        return speechEnergy;
    }

    /**
     * Pure attack/release envelope smoother for voice-reactive visuals: fast punchy attack (0.48)
     * so glows bloom right on each spoken syllable, smooth warm release (0.18) between words.
     */
    public static float smoothSpeechEnergy(float targetRms, float current) {
        float t = clamp(targetRms, 0f, 1f);
        float c = clamp(current, 0f, 1f);
        float alpha = t > c ? 0.48f : 0.18f;
        float next = c + (t - c) * alpha;
        return next < 0.004f ? 0f : clamp(next, 0f, 1f);
    }

    /** Updates global TTS voice energy and wakes visual listeners when it changes perceptibly. */
    public static void setSpeechEnergy(float energy) {
        float next = clamp(energy, 0f, 1f);
        if (next < 0.004f) next = 0f;
        float prev = speechEnergy;
        if (Math.abs(next - prev) < 0.012f && (next > 0f || prev == 0f)) return;
        speechEnergy = next;
        notifyListeners();
    }

    public static void updateFocus(float x, float y, float width, float height, int accent) {
        float nextNx = normalizeCoord(x, width);
        float nextNy = normalizeCoord(y, height);
        int nextAccent = accent != 0 ? accent : focusAccent;
        float dx = nextNx - focusNx;
        float dy = nextNy - focusNy;
        boolean moved = Math.abs(dx) >= 0.035f || Math.abs(dy) >= 0.035f;
        boolean accentChanged = nextAccent != focusAccent;
        if (moved) {
            lastDirX = clamp(dx * 2.5f, -1f, 1f);
            lastDirY = clamp(dy * 2.5f, -1f, 1f);
        }
        focusNx = nextNx;
        focusNy = nextNy;
        focusAccent = nextAccent;
        if (moved || accentChanged) {
            notifyListeners();
        }
    }

    public static void registerListener(Runnable onLightChanged) {
        if (onLightChanged == null) return;
        synchronized (listeners) {
            for (Iterator<WeakReference<Runnable>> it = listeners.iterator(); it.hasNext(); ) {
                Runnable r = it.next().get();
                if (r == null) it.remove();
                else if (r == onLightChanged) return;
            }
            listeners.add(new WeakReference<>(onLightChanged));
        }
    }

    public static void unregisterListener(Runnable onLightChanged) {
        if (onLightChanged == null) return;
        synchronized (listeners) {
            for (Iterator<WeakReference<Runnable>> it = listeners.iterator(); it.hasNext(); ) {
                Runnable r = it.next().get();
                if (r == null || r == onLightChanged) it.remove();
            }
        }
    }

    private static void notifyListeners() {
        List<Runnable> snapshot;
        synchronized (listeners) {
            snapshot = new ArrayList<>(listeners.size());
            for (Iterator<WeakReference<Runnable>> it = listeners.iterator(); it.hasNext(); ) {
                Runnable r = it.next().get();
                if (r == null) it.remove();
                else snapshot.add(r);
            }
        }
        for (Runnable r : snapshot) {
            try {
                r.run();
            } catch (Throwable ignored) {
            }
        }
    }
}
