package com.cinetv.launcher.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;
import android.view.View;
import android.view.animation.LinearInterpolator;

/**
 * Photorealistic 60 FPS Hollywood-style 3D cinema studio loader for CineTV startup.
 *
 * Palette is strictly unified with the CineTV logo: pitch obsidian theater darkness (#040406),
 * brushed platinum/tungsten highlights (#F8FAFC / #CBD5E1), and Brand.TV_RED (#FF1E1E) crimson.
 *
 * Visual layers (zero per-frame allocations for buttery 60 FPS on low-RAM Android TVs):
 *  1. Deep cinema soundstage backdrop + breathing crimson rear Fresnel backlight
 *  2. Sweeping overhead Hollywood volumetric studio light cones cutting through dark air haze
 *  3. 3D perspective-projected polished obsidian floor with receding grid lines & live crimson floor reflection
 *  4. True 3D perspective-projected counter-tilted metallic Panavision/cinema gimbal rings with depth-sorted
 *     red laser rim-light arcs, focal calibration ticks, and z-attenuated specular highlights
 *  5. Synchronized Panavision horizontal anamorphic lens flare streak tied to the 3D wordmark sheen
 *  6. 3D depth-of-field projector dust motes (strictly silver-white & crimson ember bokeh)
 *  7. Precision dark-steel cinema reel progress rail with gliding crimson-hot optical beam
 */
public final class CinematicSplashView extends View {

    /** Strict CineTV logo signal red (#FF1E1E). */
    public static final int LOGO_RED = Brand.TV_RED;
    private static final int STUDIO_BG = 0xFF040406;

    /** Pure deterministic snapshot of the continuous looping animation at {@code elapsedSec}. */
    public static final class LoopState {
        public final float outerDeg;
        public final float innerDeg;
        public final float pulse;
        public final float sheenProgress;
        public final float barPhase;

        public LoopState(float outerDeg, float innerDeg, float pulse, float sheenProgress, float barPhase) {
            this.outerDeg = outerDeg;
            this.innerDeg = innerDeg;
            this.pulse = pulse;
            this.sheenProgress = sheenProgress;
            this.barPhase = barPhase;
        }
    }

    /** Computes periodic, continuous motion parameters for any elapsed time in seconds (JVM-testable). */
    public static LoopState computeLoopState(float elapsedSec) {
        float t = Math.max(0f, elapsedSec);
        float outerDeg = (t * 28f) % 360f;
        float innerDeg = 360f - ((t * 42f) % 360f);
        float pulse = 0.5f + 0.5f * (float) Math.sin(t * 1.9f);
        // Cinematic sheen & anamorphic flare sweep every 2.2s (active across [-0.25, 1.25] for 1.15s)
        float sheenCycle = (t % 2.2f) / 1.15f;
        float sheenProgress = sheenCycle <= 1f ? (-0.25f + 1.50f * sheenCycle) : -1f;
        float barPhase = (t * 0.52f) % 1f;
        return new LoopState(outerDeg, innerDeg, pulse, sheenProgress, barPhase);
    }

    /**
     * Pure JVM-testable 3D perspective projection of a ring point on a circle of radius {@code radius},
     * tilted around X by {@code pitchRad}, around Z by {@code rollRad}, and spun by {@code spinRad}.
     * Returns {@code [screenX, screenY, depthZ, perspScale]}.
     */
    public static float[] project3DRingPoint(
            float radius, float thetaRad, float spinRad, float pitchRad, float rollRad,
            float cx, float cy, float focal) {
        double a = thetaRad + spinRad;
        // Local point on XZ-aligned or XY-aligned ring before 3D tilt
        double lx = Math.cos(a) * radius;
        double ly = Math.sin(a) * radius;
        // Pitch around X axis so the ring sweeps deeply in 3D perspective (into and out of the screen)
        double cosP = Math.cos(pitchRad);
        double sinP = Math.sin(pitchRad);
        double y1 = ly * cosP;
        double z1 = ly * sinP;
        // Roll around Z axis for dynamic Hollywood diagonal tilt
        double cosR = Math.cos(rollRad);
        double sinR = Math.sin(rollRad);
        double x2 = lx * cosR - y1 * sinR;
        double y2 = lx * sinR + y1 * cosR;
        double safeDenom = Math.max(focal * 0.25, focal + z1);
        float scale = (float) (focal / safeDenom);
        return new float[]{
                cx + (float) x2 * scale,
                cy + (float) y2 * scale,
                (float) z1,
                scale
        };
    }

    public interface SheenListener {
        void onSheenProgress(float progress);
    }

    public interface StageMotionListener {
        void onStageMotion(float scale, float rotYDeg, float translateY);
    }

    // Pre-allocated paints & geometry (zero per-frame allocations)
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
    private final Paint beamPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint floorLinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ringGlowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tickPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint motePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint flarePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint trackRimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint barGlowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final Path beamPath = new Path();
    private final Matrix shaderMatrix = new Matrix();
    private final RectF trackRect = new RectF();
    private final RectF barRect = new RectF();
    private final RectF flareRect = new RectF();

    // Pre-allocated 3D ring projection buffers (72 segments = buttery smooth 3D ellipses)
    private static final int RING_SEGS = 72;
    private final float[] ringX = new float[RING_SEGS + 1];
    private final float[] ringY = new float[RING_SEGS + 1];
    private final float[] ringZ = new float[RING_SEGS + 1];
    private final float[] ringS = new float[RING_SEGS + 1];

    private RadialGradient crimsonCoreGrad;
    private RadialGradient studioRimGrad;
    private RadialGradient vignetteGrad;
    private RadialGradient floorReflectGrad;
    private LinearGradient floorGrad;
    private LinearGradient whiteBeamGrad;
    private LinearGradient crimsonBeamGrad;
    private LinearGradient anamorphicFlareGrad;
    private LinearGradient anamorphicCoreGrad;
    private LinearGradient barShader;
    private int cachedW = -1, cachedH = -1;

    private ValueAnimator ticker;
    private long startUptimeMs;
    private float elapsedSec;
    private SheenListener sheenListener;
    private StageMotionListener stageMotionListener;

    // 18 deterministic 3D projector-air dust motes: {normX, baseY, speed, radiusDp, phase, depth01, isRed}
    // Strictly silver-platinum dust and subtle CineTV crimson embers (zero rainbow colors).
    private static final float[][] MOTES = {
            {0.18f, 0.72f, 0.045f, 1.5f, 0.3f, 0.25f, 0f},
            {0.24f, 0.44f, 0.038f, 2.2f, 1.4f, 0.78f, 1f},
            {0.30f, 0.81f, 0.052f, 1.3f, 2.1f, 0.32f, 0f},
            {0.35f, 0.58f, 0.041f, 2.5f, 3.3f, 0.88f, 1f},
            {0.41f, 0.32f, 0.036f, 1.4f, 4.0f, 0.40f, 0f},
            {0.46f, 0.74f, 0.048f, 1.8f, 0.8f, 0.62f, 1f},
            {0.51f, 0.26f, 0.034f, 1.6f, 2.8f, 0.55f, 0f},
            {0.56f, 0.68f, 0.046f, 2.4f, 1.9f, 0.85f, 1f},
            {0.62f, 0.42f, 0.039f, 1.5f, 5.1f, 0.36f, 0f},
            {0.67f, 0.79f, 0.050f, 2.1f, 3.7f, 0.74f, 1f},
            {0.73f, 0.50f, 0.042f, 1.4f, 0.6f, 0.48f, 0f},
            {0.78f, 0.66f, 0.044f, 2.6f, 2.5f, 0.92f, 1f},
            {0.83f, 0.38f, 0.037f, 1.3f, 4.4f, 0.30f, 0f},
            {0.28f, 0.28f, 0.035f, 1.7f, 5.6f, 0.60f, 0f},
            {0.44f, 0.86f, 0.049f, 1.9f, 1.1f, 0.68f, 1f},
            {0.59f, 0.19f, 0.033f, 1.5f, 3.1f, 0.45f, 0f},
            {0.71f, 0.29f, 0.040f, 2.0f, 4.9f, 0.72f, 1f},
            {0.38f, 0.48f, 0.043f, 1.6f, 2.2f, 0.52f, 0f}
    };

    public CinematicSplashView(Context ctx) {
        super(ctx);
        ringPaint.setStyle(Paint.Style.STROKE);
        ringPaint.setStrokeCap(Paint.Cap.ROUND);
        ringGlowPaint.setStyle(Paint.Style.STROKE);
        ringGlowPaint.setStrokeCap(Paint.Cap.ROUND);
        tickPaint.setStyle(Paint.Style.STROKE);
        tickPaint.setStrokeCap(Paint.Cap.ROUND);
        floorLinePaint.setStyle(Paint.Style.STROKE);
        trackPaint.setStyle(Paint.Style.FILL);
        trackPaint.setColor(Color.argb(155, 18, 19, 24));
        trackRimPaint.setStyle(Paint.Style.STROKE);
        trackRimPaint.setColor(Color.argb(46, 255, 255, 255));
        barPaint.setStyle(Paint.Style.FILL);
        barGlowPaint.setStyle(Paint.Style.FILL);
    }

    public void setSheenListener(SheenListener listener) {
        this.sheenListener = listener;
    }

    public void setStageMotionListener(StageMotionListener listener) {
        this.stageMotionListener = listener;
    }

    public void startLoop() {
        if (ticker != null && ticker.isRunning()) return;
        startUptimeMs = SystemClock.uptimeMillis();
        elapsedSec = 0f;
        ticker = ValueAnimator.ofFloat(0f, 1f);
        ticker.setDuration(1000L);
        ticker.setRepeatCount(ValueAnimator.INFINITE);
        ticker.setInterpolator(new LinearInterpolator());
        ticker.addUpdateListener(anim -> {
            elapsedSec = (SystemClock.uptimeMillis() - startUptimeMs) / 1000f;
            LoopState st = computeLoopState(elapsedSec);
            if (sheenListener != null) {
                sheenListener.onSheenProgress(st.sheenProgress);
            }
            if (stageMotionListener != null) {
                // Subtle Hollywood 3D camera dolly breath + gentle perspective yaw
                float scale = 1.0f + 0.016f * (float) Math.sin(elapsedSec * 0.95f);
                float rotY = 2.1f * (float) Math.sin(elapsedSec * 0.68f);
                float ty = UiKit.pxf(2.2f) * (float) Math.sin(elapsedSec * 1.15f);
                stageMotionListener.onStageMotion(scale, rotY, ty);
            }
            invalidate();
        });
        ticker.start();
    }

    public void stopLoop() {
        if (ticker != null) {
            ticker.cancel();
            ticker = null;
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        stopLoop();
        super.onDetachedFromWindow();
    }

    private void ensureShaders(int w, int h) {
        if (w == cachedW && h == cachedH && crimsonCoreGrad != null) return;
        cachedW = w;
        cachedH = h;
        float cx = w * 0.5f;
        float cy = h * 0.485f;
        float minDim = Math.min(w, h);
        float horizonY = h * 0.665f;

        // 1. Deep crimson studio rear backlight (strictly Brand.TV_RED #FF1E1E)
        crimsonCoreGrad = new RadialGradient(cx, cy, Math.max(1f, minDim * 0.58f),
                new int[]{
                        Color.argb(96, 255, 30, 30),
                        Color.argb(46, 178, 12, 18),
                        Color.argb(14, 72, 6, 10),
                        Color.TRANSPARENT
                },
                new float[]{0f, 0.34f, 0.68f, 1f},
                Shader.TileMode.CLAMP);

        // Subtle overhead tungsten studio rim light
        studioRimGrad = new RadialGradient(cx, h * 0.06f, Math.max(1f, w * 0.55f),
                new int[]{
                        Color.argb(34, 248, 250, 252),
                        Color.argb(10, 203, 213, 225),
                        Color.TRANSPARENT
                },
                new float[]{0f, 0.45f, 1f},
                Shader.TileMode.CLAMP);

        // 35mm cinema lens corner vignette
        vignetteGrad = new RadialGradient(cx, h * 0.5f, Math.max(1f, Math.max(w, h) * 0.72f),
                new int[]{
                        Color.TRANSPARENT,
                        Color.argb(38, 0, 0, 0),
                        Color.argb(185, 0, 0, 0)
                },
                new float[]{0.38f, 0.74f, 1f},
                Shader.TileMode.CLAMP);

        // Polished dark obsidian soundstage floor gradient
        floorGrad = new LinearGradient(0f, horizonY, 0f, h,
                new int[]{
                        Color.argb(0, 12, 10, 12),
                        Color.argb(215, 16, 12, 14),
                        Color.argb(245, 7, 6, 8),
                        Color.argb(255, 3, 3, 5)
                },
                new float[]{0f, 0.14f, 0.52f, 1f},
                Shader.TileMode.CLAMP);

        // Specular red-white reflection pool on the polished obsidian studio floor
        floorReflectGrad = new RadialGradient(0f, 0f, Math.max(1f, w * 0.34f),
                new int[]{
                        Color.argb(86, 255, 30, 30),
                        Color.argb(34, 220, 24, 28),
                        Color.argb(10, 248, 250, 252),
                        Color.TRANSPARENT
                },
                new float[]{0f, 0.36f, 0.68f, 1f},
                Shader.TileMode.CLAMP);

        // Volumetric Hollywood overhead projector beams (tungsten white & logo crimson)
        whiteBeamGrad = new LinearGradient(0f, 0f, 0f, h * 0.92f,
                new int[]{
                        Color.argb(40, 248, 250, 252),
                        Color.argb(18, 226, 232, 240),
                        Color.argb(4, 226, 232, 240),
                        Color.TRANSPARENT
                },
                new float[]{0f, 0.36f, 0.72f, 1f},
                Shader.TileMode.CLAMP);

        crimsonBeamGrad = new LinearGradient(0f, 0f, 0f, h * 0.92f,
                new int[]{
                        Color.argb(58, 255, 30, 30),
                        Color.argb(26, 200, 16, 20),
                        Color.argb(6, 130, 10, 14),
                        Color.TRANSPARENT
                },
                new float[]{0f, 0.38f, 0.74f, 1f},
                Shader.TileMode.CLAMP);

        // Panavision horizontal anamorphic lens flare (crimson outer aura + hot platinum-white filament core)
        anamorphicFlareGrad = new LinearGradient(w * 0.08f, cy, w * 0.92f, cy,
                new int[]{
                        Color.TRANSPARENT,
                        Color.argb(35, 255, 30, 30),
                        Color.argb(165, 255, 30, 30),
                        Color.argb(215, 255, 110, 110),
                        Color.argb(165, 255, 30, 30),
                        Color.argb(35, 255, 30, 30),
                        Color.TRANSPARENT
                },
                new float[]{0f, 0.20f, 0.42f, 0.50f, 0.58f, 0.80f, 1f},
                Shader.TileMode.CLAMP);

        anamorphicCoreGrad = new LinearGradient(w * 0.18f, cy, w * 0.82f, cy,
                new int[]{
                        Color.TRANSPARENT,
                        Color.argb(60, 255, 210, 210),
                        Color.argb(235, 255, 255, 255),
                        Color.argb(60, 255, 210, 210),
                        Color.TRANSPARENT
                },
                new float[]{0f, 0.35f, 0.50f, 0.65f, 1f},
                Shader.TileMode.CLAMP);

        // Precision machined cinema progress bar laser beam (crimson + incandescent white tip)
        float segW = Math.max(1f, UiKit.pxf(124f));
        barShader = new LinearGradient(0f, 0f, segW, 0f,
                new int[]{
                        Color.argb(0, 255, 30, 30),
                        Color.argb(135, 185, 14, 18),
                        Color.argb(255, 255, 30, 30),
                        Color.argb(255, 255, 232, 232),
                        Color.argb(0, 255, 30, 30)
                },
                new float[]{0f, 0.30f, 0.72f, 0.90f, 1f},
                Shader.TileMode.CLAMP);

        trackRimPaint.setStrokeWidth(Math.max(1f, UiKit.pxf(0.8f)));
        floorLinePaint.setStrokeWidth(Math.max(1f, UiKit.pxf(1.0f)));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        ensureShaders(w, h);

        LoopState st = computeLoopState(elapsedSec);
        float t = elapsedSec;
        float cx = w * 0.5f;
        float cy = h * 0.485f;
        float minDim = Math.min(w, h);
        float focal = minDim * 1.45f;
        float horizonY = h * 0.665f;

        // 1. Pitch-obsidian Hollywood soundstage background & rear crimson Fresnel glow
        canvas.drawColor(STUDIO_BG);

        fillPaint.setShader(studioRimGrad);
        fillPaint.setAlpha(255);
        canvas.drawRect(0f, 0f, w, h, fillPaint);

        // Breathing backlit crimson aura behind the 3D CineTV logo
        float glowScale = 0.94f + 0.10f * st.pulse;
        shaderMatrix.reset();
        shaderMatrix.setScale(glowScale, glowScale * 0.78f, cx, cy);
        crimsonCoreGrad.setLocalMatrix(shaderMatrix);
        fillPaint.setShader(crimsonCoreGrad);
        fillPaint.setAlpha(Math.round(195f + 50f * st.pulse));
        canvas.drawRect(0f, 0f, w, h, fillPaint);
        fillPaint.setShader(null);
        fillPaint.setAlpha(255);

        // 2. Sweeping overhead Hollywood volumetric studio searchlights (back layer)
        drawVolumetricBeam(canvas, w, h,
                w * 0.16f, -h * 0.10f,
                cx + (float) Math.sin(t * 0.58f) * w * 0.24f,
                h * 1.05f,
                w * 0.045f, w * 0.26f,
                whiteBeamGrad, 0.82f);

        drawVolumetricBeam(canvas, w, h,
                w * 0.84f, -h * 0.10f,
                cx + (float) Math.cos(t * 0.50f + 0.6f) * w * 0.22f,
                h * 1.05f,
                w * 0.042f, w * 0.25f,
                crimsonBeamGrad, 0.88f + 0.12f * st.pulse);

        // 3. 3D Perspective Polished Obsidian Studio Floor + Specular Crimson Reflection
        drawStudioFloor(canvas, w, h, cx, horizonY, t, st.pulse);

        // 4. True 3D Perspective-Projected Cinema Aperture Gimbal Rings (Back Half -> Behind Logo)
        float outerR = minDim * 0.405f;
        float innerR = minDim * 0.345f;
        float pitchOuter = (float) Math.toRadians(68.0 + 3.5 * Math.sin(t * 0.75));
        float rollOuter = (float) Math.toRadians(-11.5 + 2.2 * Math.cos(t * 0.55));
        float spinOuter = (float) Math.toRadians(st.outerDeg);

        float pitchInner = (float) Math.toRadians(73.0 + 3.0 * Math.cos(t * 0.65));
        float rollInner = (float) Math.toRadians(14.0 + 2.0 * Math.sin(t * 0.60));
        float spinInner = (float) Math.toRadians(st.innerDeg);

        draw3DGimbalRing(canvas, outerR, spinOuter, pitchOuter, rollOuter, cx, cy, focal, true, true, t);
        draw3DGimbalRing(canvas, innerR, spinInner, pitchInner, rollInner, cx, cy, focal, false, true, t);

        // 5. Synchronized Panavision Horizontal Anamorphic Flare (peaks when sheen crosses CineTV)
        float flareStrength = 0.16f + 0.12f * st.pulse;
        if (st.sheenProgress >= -0.15f && st.sheenProgress <= 1.15f) {
            float centered = 1f - Math.min(1f, Math.abs(st.sheenProgress - 0.52f) / 0.52f);
            flareStrength += centered * centered * 0.72f;
        }
        drawAnamorphicFlare(canvas, w, cy, flareStrength);

        // 6. Front Half of 3D Cinema Gimbal Rings (Sweeping in front with bright crimson specular depth)
        draw3DGimbalRing(canvas, innerR, spinInner, pitchInner, rollInner, cx, cy, focal, false, false, t);
        draw3DGimbalRing(canvas, outerR, spinOuter, pitchOuter, rollOuter, cx, cy, focal, true, false, t);

        // 7. 3D Depth-of-Field Cinema Air Dust Motes (Silver-White & Crimson Ember only)
        drawStudioDustMotes(canvas, w, h, t);

        // 8. 35mm Cinema Vignette
        fillPaint.setShader(vignetteGrad);
        fillPaint.setAlpha(255);
        canvas.drawRect(0f, 0f, w, h, fillPaint);
        fillPaint.setShader(null);

        // 9. Precision Dark-Steel & Signal-Red Cinema Progress Rail below the lockup
        drawCinemaProgressRail(canvas, cx, h * 0.755f, st.barPhase);
    }

    private void drawVolumetricBeam(Canvas canvas, int w, int h,
                                    float srcX, float srcY, float dstX, float dstY,
                                    float topHalfW, float botHalfW, Shader grad, float intensity) {
        // Two nested soft passes (wide atmospheric haze + tighter core cone) for photographic feathering
        for (int pass = 0; pass < 2; pass++) {
            float spread = pass == 0 ? 1.55f : 0.85f;
            int alpha = Math.round((pass == 0 ? 105f : 165f) * intensity);
            beamPath.reset();
            beamPath.moveTo(srcX - topHalfW * spread, srcY);
            beamPath.lineTo(srcX + topHalfW * spread, srcY);
            beamPath.lineTo(dstX + botHalfW * spread, dstY);
            beamPath.lineTo(dstX - botHalfW * spread, dstY);
            beamPath.close();
            beamPaint.setShader(grad);
            beamPaint.setAlpha(alpha);
            canvas.drawPath(beamPath, beamPaint);
        }
        beamPaint.setShader(null);
        beamPaint.setAlpha(255);
    }

    private void drawStudioFloor(Canvas canvas, int w, int h, float cx, float horizonY, float t, float pulse) {
        // Polished obsidian floor plane
        fillPaint.setShader(floorGrad);
        fillPaint.setAlpha(255);
        canvas.drawRect(0f, horizonY, w, h, fillPaint);

        // Subtle horizon hairline reflection where wall meets dark studio floor
        floorLinePaint.setColor(Color.argb(38, 255, 30, 30));
        canvas.drawLine(w * 0.14f, horizonY, w * 0.86f, horizonY, floorLinePaint);
        floorLinePaint.setColor(Color.argb(22, 255, 255, 255));
        canvas.drawLine(w * 0.24f, horizonY, w * 0.76f, horizonY, floorLinePaint);

        // Receding 3D perspective studio floor lines (subtle cinema stage depth cues)
        float floorH = Math.max(1f, h - horizonY);
        for (int i = -5; i <= 5; i++) {
            float topX = cx + i * (w * 0.065f);
            float botX = cx + i * (w * 0.23f);
            float fade = 1f - Math.abs(i) / 6.2f;
            floorLinePaint.setColor(Color.argb(Math.round(22f * fade), 255, 255, 255));
            canvas.drawLine(topX, horizonY, botX, h, floorLinePaint);
        }
        // Horizontal perspective depth bands on floor
        for (int row = 1; row <= 4; row++) {
            float frac = (row * row) / 18f;
            float y = horizonY + floorH * frac;
            floorLinePaint.setColor(Color.argb(Math.round(18f * (1f - frac * 0.5f)), 255, 255, 255));
            canvas.drawLine(w * 0.04f, y, w * 0.96f, y, floorLinePaint);
        }

        // Shimmering crimson + platinum reflection pool cast onto the obsidian floor beneath CineTV
        float reflX = cx + (float) Math.sin(t * 0.62f) * w * 0.032f;
        float reflY = horizonY + floorH * 0.26f;
        shaderMatrix.reset();
        shaderMatrix.setScale(1.18f + 0.08f * pulse, 0.23f, 0f, 0f);
        shaderMatrix.postTranslate(reflX, reflY);
        floorReflectGrad.setLocalMatrix(shaderMatrix);
        fillPaint.setShader(floorReflectGrad);
        fillPaint.setAlpha(Math.round(168f + 46f * pulse));
        canvas.drawRect(0f, horizonY, w, h, fillPaint);
        fillPaint.setShader(null);
        fillPaint.setAlpha(255);
    }

    /**
     * Renders either the far half ({@code backHalf == true}, z >= 0) or near half ({@code backHalf == false}, z < 0)
     * of a 3D perspective-projected machined titanium & signal-red cinema aperture ring.
     */
    private void draw3DGimbalRing(Canvas canvas, float radius, float spinRad, float pitchRad, float rollRad,
                                  float cx, float cy, float focal, boolean isOuter, boolean backHalf, float t) {
        double step = (Math.PI * 2.0) / RING_SEGS;
        for (int i = 0; i <= RING_SEGS; i++) {
            float[] pt = project3DRingPoint(radius, (float) (i * step), spinRad, pitchRad, rollRad, cx, cy, focal);
            ringX[i] = pt[0];
            ringY[i] = pt[1];
            ringZ[i] = pt[2];
            ringS[i] = pt[3];
        }

        float baseStroke = UiKit.pxf(isOuter ? 2.6f : 1.55f);
        float glowStroke = UiKit.pxf(isOuter ? 11.5f : 7.0f);
        // Traveling red optical highlight hotspot angle along the 3D ring
        double hotAngle1 = (t * (isOuter ? 1.25 : -1.55)) % (Math.PI * 2.0);
        double hotAngle2 = hotAngle1 + Math.PI;

        for (int i = 0; i < RING_SEGS; i++) {
            float zMid = (ringZ[i] + ringZ[i + 1]) * 0.5f;
            if (backHalf ? (zMid < 0f) : (zMid >= 0f)) continue;

            float sMid = (ringS[i] + ringS[i + 1]) * 0.5f;
            // Atmospheric depth cue: closer segments are brighter & thicker, rear segments recede cleanly
            float depthVis = Math.max(0.18f, Math.min(1f, 0.58f - (zMid / Math.max(1f, radius)) * 0.42f));

            double segAngle = i * step;
            float redArc1 = (float) Math.pow(Math.max(0.0, Math.cos(segAngle - hotAngle1)), isOuter ? 4.0 : 5.0);
            float redArc2 = (float) Math.pow(Math.max(0.0, Math.cos(segAngle - hotAngle2)), 6.0);
            float redEnergy = Math.min(1f, redArc1 + redArc2 * 0.55f);

            // Base machined gunmetal / titanium cinema ring body
            int metalAlpha = Math.round((isOuter ? 92f : 64f) * depthVis);
            int metalLum = Math.round(140f + 95f * depthVis);
            ringPaint.setStrokeWidth(Math.max(1f, baseStroke * sMid));
            ringPaint.setColor(Color.argb(metalAlpha, metalLum, metalLum + 2, Math.min(255, metalLum + 8)));
            canvas.drawLine(ringX[i], ringY[i], ringX[i + 1], ringY[i + 1], ringPaint);

            // Signal-red optical laser rim traveling along the machined 3D bezel
            if (redEnergy > 0.04f) {
                int glowAlpha = Math.round((isOuter ? 98f : 74f) * redEnergy * depthVis);
                if (glowAlpha > 4) {
                    ringGlowPaint.setStrokeWidth(Math.max(2f, glowStroke * sMid));
                    ringGlowPaint.setColor(Color.argb(glowAlpha, 255, 30, 30));
                    canvas.drawLine(ringX[i], ringY[i], ringX[i + 1], ringY[i + 1], ringGlowPaint);
                }
                int coreAlpha = Math.round((isOuter ? 235f : 195f) * redEnergy * depthVis);
                // Specular white-hot peak right at the center of the crimson arc
                int gB = Math.round(30f + 185f * redEnergy * redEnergy * (isOuter ? 0.85f : 0.55f));
                ringPaint.setStrokeWidth(Math.max(1.2f, baseStroke * 1.15f * sMid));
                ringPaint.setColor(Color.argb(coreAlpha, 255, gB, gB));
                canvas.drawLine(ringX[i], ringY[i], ringX[i + 1], ringY[i + 1], ringPaint);
            }

            // Cinema lens focal-length calibration ticks every 6 segments on the outer machined ring
            if (isOuter && (i % 6 == 0)) {
                float tickLen = UiKit.pxf((i % 18 == 0) ? 9.5f : 5.0f) * sMid;
                float dx = ringX[i] - cx;
                float dy = ringY[i] - cy;
                float inv = 1f / Math.max(1f, (float) Math.hypot(dx, dy));
                int tAlpha = Math.round(((i % 18 == 0) ? 145f : 78f) * depthVis);
                tickPaint.setStrokeWidth(Math.max(1f, UiKit.pxf(1.2f) * sMid));
                if (redEnergy > 0.45f) {
                    tickPaint.setColor(Color.argb(tAlpha, 255, 70, 70));
                } else {
                    tickPaint.setColor(Color.argb(tAlpha, 226, 232, 240));
                }
                canvas.drawLine(ringX[i], ringY[i], ringX[i] + dx * inv * tickLen, ringY[i] + dy * inv * tickLen, tickPaint);
            }
        }
    }

    private void drawAnamorphicFlare(Canvas canvas, int w, float cy, float strength) {
        if (strength <= 0.02f) return;
        float clamped = Math.min(1f, strength);
        // Wide soft crimson horizontal streak
        float outerH = UiKit.pxf(10f) * (0.75f + 0.55f * clamped);
        flareRect.set(w * 0.08f, cy - outerH, w * 0.92f, cy + outerH);
        flarePaint.setShader(anamorphicFlareGrad);
        flarePaint.setAlpha(Math.round(165f * clamped));
        canvas.drawRect(flareRect, flarePaint);

        // Razor-thin hot white-crimson optical core filament
        float coreH = Math.max(1.2f, UiKit.pxf(1.8f) * (0.7f + 0.45f * clamped));
        flareRect.set(w * 0.18f, cy - coreH, w * 0.82f, cy + coreH);
        flarePaint.setShader(anamorphicCoreGrad);
        flarePaint.setAlpha(Math.round(210f * clamped));
        canvas.drawRect(flareRect, flarePaint);

        flarePaint.setShader(null);
        flarePaint.setAlpha(255);
    }

    private void drawStudioDustMotes(Canvas canvas, int w, int h, float t) {
        for (float[] m : MOTES) {
            float depth = m[5]; // 0.25 = distant fine grain, 0.92 = near soft bokeh
            float progress = (m[1] - t * m[2]) % 1f;
            if (progress < 0f) progress += 1f;
            float driftX = (float) Math.sin(t * 0.55f + m[4]) * 0.018f * (0.5f + depth);
            float px = (m[0] + driftX) * w;
            float py = (0.14f + progress * 0.64f) * h;
            float twinkle = 0.40f + 0.60f * (0.5f + 0.5f * (float) Math.sin(t * 1.9f + m[4]));
            float edgeFade = Math.min(1f, Math.min(progress * 4f, (1f - progress) * 4f));
            boolean isRed = m[6] > 0.5f;
            float rCore = UiKit.pxf(m[3]) * (0.7f + 0.55f * depth);
            int baseA = Math.round((isRed ? 145f : 115f) * twinkle * edgeFade * (0.45f + 0.55f * depth));
            if (baseA <= 6) continue;

            // Soft optical bokeh halo for nearer particles
            if (depth > 0.6f) {
                int haloA = Math.round(baseA * 0.26f);
                motePaint.setColor(isRed ? Color.argb(haloA, 255, 30, 30) : Color.argb(haloA, 248, 250, 252));
                canvas.drawCircle(px, py, rCore * 2.5f, motePaint);
            }
            motePaint.setColor(isRed ? Color.argb(baseA, 255, 58, 58) : Color.argb(baseA, 244, 246, 250));
            canvas.drawCircle(px, py, rCore, motePaint);
        }
    }

    private void drawCinemaProgressRail(Canvas canvas, float cx, float trackTop, float barPhase) {
        float trackW = UiKit.pxf(248f);
        float trackH = Math.max(2.5f, UiKit.pxf(3.0f));
        float trackLeft = cx - trackW * 0.5f;
        float radius = trackH * 0.5f;

        trackRect.set(trackLeft, trackTop, trackLeft + trackW, trackTop + trackH);
        canvas.drawRoundRect(trackRect, radius, radius, trackPaint);
        canvas.drawRoundRect(trackRect, radius, radius, trackRimPaint);

        // Smooth eased crimson optical beam sweeping across the dark titanium rail
        float segW = UiKit.pxf(124f);
        float travel = trackW + segW;
        float segLeft = trackLeft - segW + travel * barPhase;
        float clipLeft = Math.max(trackLeft, segLeft);
        float clipRight = Math.min(trackLeft + trackW, segLeft + segW);
        if (clipRight > clipLeft) {
            shaderMatrix.reset();
            shaderMatrix.setTranslate(segLeft, trackTop);
            barShader.setLocalMatrix(shaderMatrix);

            // Soft red cinema bloom beneath the beam
            barGlowPaint.setShader(barShader);
            barGlowPaint.setAlpha(115);
            barRect.set(clipLeft, trackTop - UiKit.pxf(3.2f), clipRight, trackTop + trackH + UiKit.pxf(3.2f));
            canvas.drawRoundRect(barRect, UiKit.pxf(4.5f), UiKit.pxf(4.5f), barGlowPaint);

            // Razor-sharp crimson-white laser core
            barPaint.setShader(barShader);
            barPaint.setAlpha(250);
            barRect.set(clipLeft, trackTop, clipRight, trackTop + trackH);
            canvas.drawRoundRect(barRect, radius, radius, barPaint);
        }
    }
}
