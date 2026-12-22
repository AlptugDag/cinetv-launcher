package com.cinetv.launcher.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.SweepGradient;
import android.os.SystemClock;
import android.view.View;
import android.view.animation.LinearInterpolator;

/**
 * Single, silky 60 FPS native looping cinematic loader for CineTV startup:
 * - Multi-chromatic flowing prism aurora orbs (crimson, electric cyan, amber gold, ultraviolet)
 * - Counter-rotating optical cinema aperture light rings (pre-allocated SweepGradients + Matrix)
 * - Drifting luminous cinema dust motes inside the projector beam
 * - Continuous multi-color liquid loading wave beneath the brand lockup
 *
 * Designed with zero per-frame allocations so low-RAM Android TVs stay buttery smooth.
 */
public final class CinematicSplashView extends View {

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
        float outerDeg = (t * 42f) % 360f;
        float innerDeg = 360f - ((t * 62f) % 360f);
        float pulse = 0.5f + 0.5f * (float) Math.sin(t * 2.4f);
        // Smooth sheen sweep every 2.2s: active sweep across [-0.25, 1.25] during the first 1.15s, resting in between
        float sheenCycle = (t % 2.2f) / 1.15f;
        float sheenProgress = sheenCycle <= 1f ? (-0.25f + 1.50f * sheenCycle) : -1f;
        float barPhase = (t * 0.62f) % 1f;
        return new LoopState(outerDeg, innerDeg, pulse, sheenProgress, barPhase);
    }

    public interface SheenListener {
        void onSheenProgress(float progress);
    }

    private final Paint orbPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
    private final Paint outerRingPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint innerRingPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glowRingPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint motePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint barGlowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final Matrix outerMatrix = new Matrix();
    private final Matrix innerMatrix = new Matrix();
    private final Matrix orbMatrix = new Matrix();
    private final Matrix barMatrix = new Matrix();
    private final RectF trackRect = new RectF();
    private final RectF barRect = new RectF();

    private RadialGradient[] orbShaders;
    private SweepGradient outerSweep;
    private SweepGradient innerSweep;
    private LinearGradient barShader;
    private int cachedW = -1, cachedH = -1;

    private ValueAnimator ticker;
    private long startUptimeMs;
    private float elapsedSec;
    private SheenListener sheenListener;

    // Deterministic cinema prism motes: {normX, baseY, speed, radiusDp, phase, color}
    private static final float[][] MOTES = {
            {0.26f, 0.78f, 0.09f, 2.2f, 0.2f, 0xFFFF3860},
            {0.34f, 0.62f, 0.07f, 1.8f, 1.1f, 0xFF38BDF8},
            {0.42f, 0.84f, 0.11f, 2.5f, 2.3f, 0xFFF59E0B},
            {0.49f, 0.70f, 0.08f, 1.7f, 3.0f, 0xFFA78BFA},
            {0.57f, 0.88f, 0.10f, 2.1f, 0.9f, 0xFF38BDF8},
            {0.64f, 0.65f, 0.075f, 2.3f, 4.1f, 0xFFFF244C},
            {0.73f, 0.76f, 0.095f, 1.9f, 2.7f, 0xFFFBBF24},
            {0.31f, 0.44f, 0.065f, 1.6f, 5.2f, 0xFF818CF8},
            {0.68f, 0.48f, 0.085f, 2.0f, 1.7f, 0xFF22D3EE},
            {0.52f, 0.36f, 0.07f, 1.5f, 3.8f, 0xFFF8FAFC},
            {0.39f, 0.52f, 0.09f, 1.9f, 4.6f, 0xFFFB7185},
            {0.61f, 0.54f, 0.08f, 1.7f, 0.5f, 0xFF60A5FA}
    };

    public CinematicSplashView(Context ctx) {
        super(ctx);
        outerRingPaint.setStyle(Paint.Style.STROKE);
        outerRingPaint.setStrokeCap(Paint.Cap.ROUND);
        innerRingPaint.setStyle(Paint.Style.STROKE);
        innerRingPaint.setStrokeCap(Paint.Cap.ROUND);
        glowRingPaint.setStyle(Paint.Style.STROKE);
        trackPaint.setStyle(Paint.Style.FILL);
        trackPaint.setColor(Color.argb(46, 255, 255, 255));
        barPaint.setStyle(Paint.Style.FILL);
        barGlowPaint.setStyle(Paint.Style.FILL);
    }

    public void setSheenListener(SheenListener listener) {
        this.sheenListener = listener;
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
            if (sheenListener != null) {
                sheenListener.onSheenProgress(computeLoopState(elapsedSec).sheenProgress);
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
        if (w == cachedW && h == cachedH && orbShaders != null) return;
        cachedW = w;
        cachedH = h;
        float minDim = Math.min(w, h);
        float cx = w * 0.5f;
        float cy = h * 0.5f;

        float orbR = Math.max(1f, minDim * 0.44f);
        orbShaders = new RadialGradient[]{
                new RadialGradient(0f, 0f, orbR,
                        new int[]{Color.argb(115, 255, 31, 75), Color.argb(38, 255, 31, 75), Color.TRANSPARENT},
                        new float[]{0f, 0.48f, 1f}, Shader.TileMode.CLAMP),
                new RadialGradient(0f, 0f, orbR * 0.96f,
                        new int[]{Color.argb(102, 56, 189, 248), Color.argb(34, 14, 165, 233), Color.TRANSPARENT},
                        new float[]{0f, 0.48f, 1f}, Shader.TileMode.CLAMP),
                new RadialGradient(0f, 0f, orbR * 0.90f,
                        new int[]{Color.argb(92, 245, 158, 11), Color.argb(28, 251, 146, 60), Color.TRANSPARENT},
                        new float[]{0f, 0.48f, 1f}, Shader.TileMode.CLAMP),
                new RadialGradient(0f, 0f, orbR * 0.94f,
                        new int[]{Color.argb(96, 139, 92, 246), Color.argb(30, 99, 102, 241), Color.TRANSPARENT},
                        new float[]{0f, 0.48f, 1f}, Shader.TileMode.CLAMP)
        };

        outerSweep = new SweepGradient(cx, cy,
                new int[]{
                        Color.TRANSPARENT,
                        Color.argb(215, 255, 31, 75),
                        Color.argb(225, 245, 158, 11),
                        Color.argb(225, 56, 189, 248),
                        Color.argb(195, 139, 92, 246),
                        Color.TRANSPARENT,
                        Color.TRANSPARENT
                },
                new float[]{0f, 0.14f, 0.30f, 0.48f, 0.64f, 0.78f, 1f});

        innerSweep = new SweepGradient(cx, cy,
                new int[]{
                        Color.TRANSPARENT,
                        Color.argb(170, 56, 189, 248),
                        Color.argb(210, 248, 250, 252),
                        Color.argb(165, 255, 56, 96),
                        Color.TRANSPARENT,
                        Color.TRANSPARENT
                },
                new float[]{0f, 0.18f, 0.34f, 0.50f, 0.68f, 1f});

        outerRingPaint.setStrokeWidth(Math.max(2f, UiKit.pxf(3.2f)));
        innerRingPaint.setStrokeWidth(Math.max(1.5f, UiKit.pxf(1.8f)));
        glowRingPaint.setStrokeWidth(Math.max(6f, UiKit.pxf(12f)));

        float barW = Math.max(1f, UiKit.pxf(236f));
        barShader = new LinearGradient(0f, 0f, barW, 0f,
                new int[]{
                        Color.argb(0, 255, 31, 75),
                        Color.argb(255, 255, 31, 75),
                        Color.argb(255, 251, 191, 36),
                        Color.argb(255, 56, 189, 248),
                        Color.argb(255, 167, 139, 250),
                        Color.argb(0, 167, 139, 250)
                },
                new float[]{0f, 0.18f, 0.42f, 0.66f, 0.86f, 1f},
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
        float cy = h * 0.5f;
        float minDim = Math.min(w, h);

        // 1. Flowing multi-chromatic cinema aurora orbs
        float orbR = minDim * 0.44f;
        float[] ox = {
                cx + (float) Math.cos(t * 0.72f) * w * 0.20f,
                cx + (float) Math.sin(t * 0.64f + 1.4f) * w * 0.22f,
                cx + (float) Math.cos(t * 0.56f + 3.1f) * w * 0.18f,
                cx + (float) Math.sin(t * 0.68f + 4.7f) * w * 0.19f
        };
        float[] oy = {
                cy + (float) Math.sin(t * 0.60f) * h * 0.16f,
                cy + (float) Math.cos(t * 0.54f + 0.8f) * h * 0.17f,
                cy + (float) Math.sin(t * 0.70f + 2.2f) * h * 0.14f,
                cy + (float) Math.cos(t * 0.62f + 3.9f) * h * 0.16f
        };
        for (int i = 0; i < orbShaders.length; i++) {
            orbMatrix.reset();
            orbMatrix.setTranslate(ox[i], oy[i]);
            orbShaders[i].setLocalMatrix(orbMatrix);
            orbPaint.setShader(orbShaders[i]);
            canvas.drawCircle(ox[i], oy[i], orbR, orbPaint);
        }

        // 2. Counter-rotating colorful cinema aperture orbital rings
        float outerR = minDim * (0.31f + 0.012f * st.pulse);
        float innerR = minDim * (0.268f - 0.008f * st.pulse);

        outerMatrix.reset();
        outerMatrix.setRotate(st.outerDeg, cx, cy);
        outerSweep.setLocalMatrix(outerMatrix);

        glowRingPaint.setShader(outerSweep);
        glowRingPaint.setAlpha(42);
        canvas.drawCircle(cx, cy, outerR, glowRingPaint);

        outerRingPaint.setShader(outerSweep);
        outerRingPaint.setAlpha(210);
        canvas.drawCircle(cx, cy, outerR, outerRingPaint);

        innerMatrix.reset();
        innerMatrix.setRotate(st.innerDeg, cx, cy);
        innerSweep.setLocalMatrix(innerMatrix);
        innerRingPaint.setShader(innerSweep);
        innerRingPaint.setAlpha(155);
        canvas.drawCircle(cx, cy, innerR, innerRingPaint);

        // 3. Drifting luminous cinema dust motes
        for (float[] m : MOTES) {
            float progress = (m[1] - t * m[2]) % 1f;
            if (progress < 0f) progress += 1f;
            float px = (m[0] + (float) Math.sin(t * 0.9f + m[4]) * 0.025f) * w;
            float py = (0.16f + progress * 0.68f) * h;
            float twinkle = 0.35f + 0.65f * (0.5f + 0.5f * (float) Math.sin(t * 2.6f + m[4]));
            float edgeFade = Math.min(1f, Math.min(progress * 4f, (1f - progress) * 4f));
            int alpha = Math.round(185f * twinkle * edgeFade);
            if (alpha > 6) {
                int rgb = (int) m[5];
                motePaint.setColor((alpha << 24) | (rgb & 0x00FFFFFF));
                canvas.drawCircle(px, py, UiKit.pxf(m[3]), motePaint);
            }
        }

        // 4. Modern looping multi-color liquid progress wave beneath the centerpiece lockup
        float trackW = UiKit.pxf(236f);
        float trackH = Math.max(3f, UiKit.pxf(4f));
        float trackLeft = cx - trackW * 0.5f;
        float trackTop = cy + UiKit.pxf(126f);
        float radius = trackH * 0.5f;
        trackRect.set(trackLeft, trackTop, trackLeft + trackW, trackTop + trackH);
        canvas.drawRoundRect(trackRect, radius, radius, trackPaint);

        // Gliding chromatic light segment across the track
        float segW = trackW * 0.52f;
        float travel = trackW + segW;
        float segLeft = trackLeft - segW + travel * st.barPhase;
        float clipLeft = Math.max(trackLeft, segLeft);
        float clipRight = Math.min(trackLeft + trackW, segLeft + segW);
        if (clipRight > clipLeft) {
            barMatrix.reset();
            barMatrix.setTranslate(segLeft, trackTop);
            barShader.setLocalMatrix(barMatrix);

            // Soft bloom halo behind the wave
            barGlowPaint.setShader(barShader);
            barGlowPaint.setAlpha(95);
            barRect.set(clipLeft, trackTop - UiKit.pxf(3f), clipRight, trackTop + trackH + UiKit.pxf(3f));
            canvas.drawRoundRect(barRect, UiKit.pxf(5f), UiKit.pxf(5f), barGlowPaint);

            // Crisp core ribbon
            barPaint.setShader(barShader);
            barPaint.setAlpha(245);
            barRect.set(clipLeft, trackTop, clipRight, trackTop + trackH);
            canvas.drawRoundRect(barRect, radius, radius, barPaint);
        }
    }
}
