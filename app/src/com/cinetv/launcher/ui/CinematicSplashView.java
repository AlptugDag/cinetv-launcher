package com.cinetv.launcher.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;
import android.view.View;
import android.view.animation.LinearInterpolator;

import com.cinetv.launcher.device.PerformanceProfile;
import com.cinetv.launcher.service.PosterCache;

/**
 * Quiet-luxury photorealistic cinema studio loader for CineTV startup.
 *
 * Renders a real dark basalt cinema soundstage photograph ({@code assets/splash/studio_stage.webp})
 * with slow 65mm anamorphic camera dolly movement, subtly breathing overhead crimson portal light
 * (strictly {@link Brand#TV_RED} {@code #FF1E1E}) reflected onto the honed stone floor, delicate
 * atmospheric mist drift, and a minimalist hairline loading sweep.
 *
 * Low-RAM safe: decodes the stage photo lazily off the UI thread at tier-appropriate resolution via
 * {@link PosterCache#decodeAsset} and immediately releases the bitmap on {@link #stopLoop()} /
 * {@link #onDetachedFromWindow()} so zero splash memory persists after Home loads.
 */
public final class CinematicSplashView extends View {

    /** Strict CineTV logo signal red (#FF1E1E). */
    public static final int LOGO_RED = Brand.TV_RED;
    private static final int STUDIO_BG = 0xFF040406;
    private static final String STAGE_ASSET = "splash/studio_stage.webp";
    private static final float PHOTO_FADE_SEC = 0.28f;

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
        float pulse = 0.5f + 0.5f * (float) Math.sin(t * 1.15f);
        // Subtle metallic sheen sweep across the 3D wordmark every 3.4s (active across [-0.25, 1.25] for 1.15s)
        float sheenCycle = (t % 3.4f) / 1.15f;
        float sheenProgress = sheenCycle <= 1f ? (-0.25f + 1.50f * sheenCycle) : -1f;
        float barPhase = (t * 0.36f) % 1f;
        return new LoopState(outerDeg, innerDeg, pulse, sheenProgress, barPhase);
    }

    /**
     * Pure JVM-testable 65mm camera dolly transform for the studio photograph:
     * returns {@code [zoomScale, panXFraction, panYFraction]} kept smoothly bounded so edges never show.
     */
    public static float[] computeCameraDolly(float elapsedSec) {
        float t = Math.max(0f, elapsedSec);
        float breath = 0.5f - 0.5f * (float) Math.cos(t * 0.42f);
        float scale = 1.024f + 0.022f * breath;
        float panX = 0.0055f * (float) Math.sin(t * 0.29f);
        float panY = 0.0028f * (float) Math.sin(t * 0.23f + 0.7f);
        return new float[]{scale, panX, panY};
    }

    /**
     * Pure JVM-testable 3D perspective projection helper retained for 3D camera-space math tests.
     * Returns {@code [screenX, screenY, depthZ, perspScale]}.
     */
    public static float[] project3DRingPoint(
            float radius, float thetaRad, float spinRad, float pitchRad, float rollRad,
            float cx, float cy, float focal) {
        double a = thetaRad + spinRad;
        double lx = Math.cos(a) * radius;
        double ly = Math.sin(a) * radius;
        double cosP = Math.cos(pitchRad);
        double sinP = Math.sin(pitchRad);
        double y1 = ly * cosP;
        double z1 = ly * sinP;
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
    private final Paint photoPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint barGlowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final Matrix photoMatrix = new Matrix();
    private final Matrix shaderMatrix = new Matrix();
    private final RectF trackRect = new RectF();
    private final RectF barRect = new RectF();

    private RadialGradient fallbackPortalGrad;
    private RadialGradient portalBreathGrad;
    private RadialGradient hazeDriftGrad;
    private RadialGradient floorReflectGrad;
    private RadialGradient vignetteGrad;
    private LinearGradient barShader;
    private int cachedW = -1, cachedH = -1;

    private volatile Bitmap stageBitmap;
    private volatile boolean loopActive;
    private volatile boolean loadingPhoto;
    private long photoReadyUptimeMs;

    private ValueAnimator ticker;
    private long startUptimeMs;
    private float elapsedSec;
    private SheenListener sheenListener;
    private StageMotionListener stageMotionListener;

    public CinematicSplashView(Context ctx) {
        super(ctx);
        trackPaint.setStyle(Paint.Style.FILL);
        trackPaint.setColor(Color.argb(95, 255, 255, 255));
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
        loopActive = true;
        ensureStageBitmapAsync();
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
                // Restrained 65mm photographic micro-dolly matching the soundstage camera motion
                float scale = 1.0f + 0.008f * (float) Math.sin(elapsedSec * 0.65f);
                float rotY = 0.85f * (float) Math.sin(elapsedSec * 0.45f);
                float ty = UiKit.pxf(1.2f) * (float) Math.sin(elapsedSec * 0.75f);
                stageMotionListener.onStageMotion(scale, rotY, ty);
            }
            invalidate();
        });
        ticker.start();
    }

    public void stopLoop() {
        loopActive = false;
        if (ticker != null) {
            ticker.cancel();
            ticker = null;
        }
        // Release decoded stage photograph immediately once Home takes over (zero retained splash RAM)
        stageBitmap = null;
        photoReadyUptimeMs = 0L;
    }

    @Override
    protected void onDetachedFromWindow() {
        stopLoop();
        super.onDetachedFromWindow();
    }

    private void ensureStageBitmapAsync() {
        if (stageBitmap != null || loadingPhoto) return;
        final Context appCtx = getContext().getApplicationContext();
        loadingPhoto = true;
        Thread t = new Thread(() -> {
            Bitmap decoded = null;
            try {
                boolean ultraLow = PerformanceProfile.ultraLowRam(appCtx);
                boolean lowMem = PerformanceProfile.lowMemory(appCtx);
                int reqW = Math.min(1440, PerformanceProfile.wallpaperMaxWidthFor(ultraLow, lowMem));
                int reqH = Math.min(810, PerformanceProfile.wallpaperMaxHeightFor(ultraLow, lowMem));
                decoded = PosterCache.decodeAsset(appCtx, STAGE_ASSET, reqW, reqH);
            } catch (Throwable ignored) {
            } finally {
                loadingPhoto = false;
            }
            if (decoded != null && loopActive) {
                final Bitmap ready = decoded;
                post(() -> {
                    if (!loopActive) return;
                    stageBitmap = ready;
                    photoReadyUptimeMs = SystemClock.uptimeMillis();
                    invalidate();
                });
            }
        }, "cinetv-splash-stage");
        t.setPriority(Thread.NORM_PRIORITY);
        t.start();
    }

    private void ensureShaders(int w, int h) {
        if (w == cachedW && h == cachedH && vignetteGrad != null) return;
        cachedW = w;
        cachedH = h;
        float cx = w * 0.5f;
        float minDim = Math.min(w, h);

        // Clean obsidian + deep muted crimson fallback visible only during the first 1-2 decode frames
        fallbackPortalGrad = new RadialGradient(cx, h * 0.30f, Math.max(1f, minDim * 0.62f),
                new int[]{
                        Color.argb(64, 170, 18, 22),
                        Color.argb(24, 96, 10, 14),
                        Color.TRANSPARENT
                },
                new float[]{0f, 0.45f, 1f},
                Shader.TileMode.CLAMP);

        // Whisper-soft overhead crimson portal light breath blending directly into the real photograph
        portalBreathGrad = new RadialGradient(cx, h * 0.24f, Math.max(1f, minDim * 0.56f),
                new int[]{
                        Color.argb(44, 255, 30, 30),
                        Color.argb(18, 185, 16, 20),
                        Color.TRANSPARENT
                },
                new float[]{0f, 0.48f, 1f},
                Shader.TileMode.CLAMP);

        // Subtle atmospheric haze caress drifting gently across the dark portal air
        hazeDriftGrad = new RadialGradient(0f, 0f, Math.max(1f, minDim * 0.46f),
                new int[]{
                        Color.argb(22, 235, 225, 228),
                        Color.argb(9, 255, 30, 30),
                        Color.TRANSPARENT
                },
                new float[]{0f, 0.44f, 1f},
                Shader.TileMode.CLAMP);

        // Restrained stone floor reflection warmth synced with overhead portal breath
        floorReflectGrad = new RadialGradient(0f, 0f, Math.max(1f, w * 0.32f),
                new int[]{
                        Color.argb(34, 255, 30, 30),
                        Color.argb(14, 190, 18, 22),
                        Color.TRANSPARENT
                },
                new float[]{0f, 0.48f, 1f},
                Shader.TileMode.CLAMP);

        // 35mm cinema optical lens vignette keeping corners quietly anchored
        vignetteGrad = new RadialGradient(cx, h * 0.48f, Math.max(1f, Math.max(w, h) * 0.72f),
                new int[]{
                        Color.TRANSPARENT,
                        Color.argb(26, 0, 0, 0),
                        Color.argb(165, 0, 0, 0)
                },
                new float[]{0.44f, 0.76f, 1f},
                Shader.TileMode.CLAMP);

        // Minimalist Apple TV+ / Dolby Cinema hairline crimson sweep
        float segW = Math.max(1f, UiKit.pxf(88f));
        barShader = new LinearGradient(0f, 0f, segW, 0f,
                new int[]{
                        Color.argb(0, 255, 30, 30),
                        Color.argb(120, 205, 20, 24),
                        Color.argb(225, 255, 30, 30),
                        Color.argb(120, 205, 20, 24),
                        Color.argb(0, 255, 30, 30)
                },
                new float[]{0f, 0.28f, 0.50f, 0.72f, 1f},
                Shader.TileMode.CLAMP);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        ensureShaders(w, h);

        LoopState st = computeLoopState(elapsedSec);
        float t = elapsedSec;
        float cx = w * 0.5f;

        // 1. Pitch-obsidian theater base + smooth fallback portal tone before photo finishes decoding
        canvas.drawColor(STUDIO_BG);

        Bitmap photo = stageBitmap;
        float photoAlpha01 = 0f;
        if (photo != null && !photo.isRecycled()) {
            float sinceReady = photoReadyUptimeMs > 0L
                    ? Math.max(0f, (SystemClock.uptimeMillis() - photoReadyUptimeMs) / 1000f)
                    : 1f;
            photoAlpha01 = Math.min(1f, sinceReady / PHOTO_FADE_SEC);
        }

        if (photoAlpha01 < 1f) {
            fillPaint.setShader(fallbackPortalGrad);
            fillPaint.setAlpha(Math.round(255f * (1f - photoAlpha01)));
            canvas.drawRect(0f, 0f, w, h, fillPaint);
            fillPaint.setShader(null);
        }

        // 2. Real photorealistic cinema soundstage photograph with slow 65mm camera dolly motion
        if (photo != null && !photo.isRecycled() && photoAlpha01 > 0.005f) {
            float[] dolly = computeCameraDolly(t);
            float baseScale = Math.max((float) w / photo.getWidth(), (float) h / photo.getHeight());
            float totalScale = baseScale * dolly[0];
            float drawW = photo.getWidth() * totalScale;
            float drawH = photo.getHeight() * totalScale;
            float dx = (w - drawW) * 0.5f + dolly[1] * w;
            float dy = (h - drawH) * 0.5f + dolly[2] * h;

            photoMatrix.reset();
            photoMatrix.setScale(totalScale, totalScale);
            photoMatrix.postTranslate(dx, dy);

            photoPaint.setAlpha(Math.round(255f * photoAlpha01));
            canvas.drawBitmap(photo, photoMatrix, photoPaint);
        }

        // 3. Whisper-soft overhead crimson portal light breath (blends organically into the photo)
        float glowScale = 0.96f + 0.07f * st.pulse;
        shaderMatrix.reset();
        shaderMatrix.setScale(glowScale, glowScale * 0.85f, cx, h * 0.24f);
        portalBreathGrad.setLocalMatrix(shaderMatrix);
        fillPaint.setShader(portalBreathGrad);
        fillPaint.setAlpha(Math.round(135f + 90f * st.pulse));
        canvas.drawRect(0f, 0f, w, h, fillPaint);

        // 4. Slow live-action atmospheric mist drift inside the recessed basalt portal
        float mistX = cx + (float) Math.sin(t * 0.38f) * w * 0.085f;
        float mistY = h * 0.42f + (float) Math.cos(t * 0.31f) * h * 0.035f;
        shaderMatrix.reset();
        shaderMatrix.setScale(1.25f, 0.82f, 0f, 0f);
        shaderMatrix.postTranslate(mistX, mistY);
        hazeDriftGrad.setLocalMatrix(shaderMatrix);
        fillPaint.setShader(hazeDriftGrad);
        fillPaint.setAlpha(Math.round(150f + 65f * (0.5f + 0.5f * (float) Math.sin(t * 0.62f))));
        canvas.drawRect(0f, 0f, w, h, fillPaint);

        // 5. Synchronized subtle crimson reflection warmth across the honed stone floor
        float reflX = cx + (float) Math.sin(t * 0.29f) * w * 0.018f;
        float reflY = h * 0.86f;
        shaderMatrix.reset();
        shaderMatrix.setScale(1.12f + 0.06f * st.pulse, 0.28f, 0f, 0f);
        shaderMatrix.postTranslate(reflX, reflY);
        floorReflectGrad.setLocalMatrix(shaderMatrix);
        fillPaint.setShader(floorReflectGrad);
        fillPaint.setAlpha(Math.round(110f + 95f * st.pulse));
        canvas.drawRect(0f, h * 0.66f, w, h, fillPaint);

        // 6. 35mm optical lens vignette
        fillPaint.setShader(vignetteGrad);
        fillPaint.setAlpha(255);
        canvas.drawRect(0f, 0f, w, h, fillPaint);
        fillPaint.setShader(null);

        // 7. Understated hairline loading rail below the centerpiece lockup
        drawMinimalLoadingHairline(canvas, cx, h * 0.775f, st.barPhase);
    }

    private void drawMinimalLoadingHairline(Canvas canvas, float cx, float trackTop, float barPhase) {
        float trackW = UiKit.pxf(172f);
        float trackH = Math.max(1.5f, UiKit.pxf(1.8f));
        float trackLeft = cx - trackW * 0.5f;
        float radius = trackH * 0.5f;

        trackRect.set(trackLeft, trackTop, trackLeft + trackW, trackTop + trackH);
        canvas.drawRoundRect(trackRect, radius, radius, trackPaint);

        // Smooth eased crimson light gliding quietly across the hairline rail
        float eased = barPhase < 0.5f
                ? 2f * barPhase * barPhase
                : 1f - (float) Math.pow(-2f * barPhase + 2f, 2.0) * 0.5f;
        float segW = UiKit.pxf(88f);
        float segLeft = trackLeft - segW + (trackW + segW) * eased;
        float clipLeft = Math.max(trackLeft, segLeft);
        float clipRight = Math.min(trackLeft + trackW, segLeft + segW);
        if (clipRight > clipLeft) {
            shaderMatrix.reset();
            shaderMatrix.setTranslate(segLeft, trackTop);
            barShader.setLocalMatrix(shaderMatrix);

            // Whisper-soft crimson halo (restrained, never neon)
            barGlowPaint.setShader(barShader);
            barGlowPaint.setAlpha(56);
            barRect.set(clipLeft, trackTop - UiKit.pxf(2.0f), clipRight, trackTop + trackH + UiKit.pxf(2.0f));
            canvas.drawRoundRect(barRect, UiKit.pxf(2.8f), UiKit.pxf(2.8f), barGlowPaint);

            // Clean crimson optical hairline core
            barPaint.setShader(barShader);
            barPaint.setAlpha(215);
            barRect.set(clipLeft, trackTop, clipRight, trackTop + trackH);
            canvas.drawRoundRect(barRect, radius, radius, barPaint);
        }
    }
}
