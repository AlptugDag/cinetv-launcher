package com.cinetv.launcher.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

import com.cinetv.launcher.device.PerformanceProfile;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * Focus-reactive Liquid Glass 3D bevel contour &amp; specular glint sweep:
 * <ul>
 *   <li>Directional Fresnel specular rim whose light angle shifts dynamically with {@link SpatialOptics}.</li>
 *   <li>Animated diagonal optical glass shine sweep on focus entry.</li>
 *   <li>Subtle chromatic dispersion micro-prism along the inner edge.</li>
 *   <li>Soft volumetric focus aura tinted to the room's natural specular light.</li>
 * </ul>
 */
public class GlassBevelView extends View {

    private static boolean isChromaticAberrationEnabled = true;
    private static final DecelerateInterpolator DECEL = new DecelerateInterpolator(1.6f);
    private static final List<WeakReference<GlassBevelView>> activeChromaBorders = new ArrayList<>();

    private final Paint bevelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint prismPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint auraPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint sweepPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Matrix sweepMatrix = new Matrix();
    private final RectF strokeRect = new RectF();
    private final RectF innerPrismRect = new RectF();

    private final float cornerRadius;
    private final boolean isCircle;
    private final boolean lowTier;
    private boolean isFocused = false;
    private float focusProgress = 0.0f;
    private float sweepProgress = 1.0f;
    private ValueAnimator focusAnimator;
    private ValueAnimator sweepAnimator;

    private int cachedW = -1, cachedH = -1;
    private int cachedFocusBucket = -1;
    private int cachedLightBucket = Integer.MIN_VALUE;
    private String cachedMaterial = null;
    private Shader cachedBevelShader;
    private Shader cachedPrismShader;
    private Shader cachedSweepShader;
    private int cachedAuraRgb = 0xFFFFFF;

    private final Runnable opticsListener = () -> {
        if ((isFocused || focusProgress > 0.02f) && isAttachedToWindow() && getVisibility() == VISIBLE) {
            invalidate();
        }
    };

    public GlassBevelView(Context ctx, float cornerRadius, boolean isCircle) {
        super(ctx);
        this.cornerRadius = cornerRadius;
        this.isCircle = isCircle;
        this.lowTier = PerformanceProfile.tier(ctx) == PerformanceProfile.Tier.LOW;
        setFocusable(false);
        setClickable(false);

        bevelPaint.setStyle(Paint.Style.STROKE);
        bevelPaint.setStrokeCap(Paint.Cap.ROUND);
        bevelPaint.setStrokeJoin(Paint.Join.ROUND);

        prismPaint.setStyle(Paint.Style.STROKE);
        prismPaint.setStrokeCap(Paint.Cap.ROUND);
        prismPaint.setStrokeJoin(Paint.Join.ROUND);

        auraPaint.setStyle(Paint.Style.STROKE);
        auraPaint.setStrokeCap(Paint.Cap.ROUND);
        auraPaint.setStrokeJoin(Paint.Join.ROUND);

        synchronized (activeChromaBorders) {
            activeChromaBorders.add(new WeakReference<>(this));
        }
    }

    public static void setAberrationEnabled(boolean enabled) {
        isChromaticAberrationEnabled = enabled;
        refreshAllBorders();
    }

    public static void refreshAllBorders() {
        synchronized (activeChromaBorders) {
            for (Iterator<WeakReference<GlassBevelView>> it = activeChromaBorders.iterator(); it.hasNext(); ) {
                GlassBevelView v = it.next().get();
                if (v != null) {
                    v.invalidate();
                } else {
                    it.remove();
                }
            }
        }
    }

    public void setFocusedState(boolean focused) {
        if (this.isFocused == focused) return;
        this.isFocused = focused;

        if (focusAnimator != null && focusAnimator.isRunning()) {
            focusAnimator.cancel();
        }
        if (sweepAnimator != null && sweepAnimator.isRunning()) {
            sweepAnimator.cancel();
        }

        final long dur = PerformanceProfile.animationMs(getContext(), 360);
        if (dur <= 0L) {
            focusProgress = focused ? 1.0f : 0.0f;
            sweepProgress = 1.0f;
            invalidate();
            return;
        }

        final float startVal = focusProgress;
        final float endVal = focused ? 1.0f : 0.0f;

        focusAnimator = ValueAnimator.ofFloat(startVal, endVal);
        focusAnimator.setDuration(dur);
        focusAnimator.setInterpolator(MotionChoreographer.EASE_SILK);
        focusAnimator.addUpdateListener(animation -> {
            focusProgress = (Float) animation.getAnimatedValue();
            invalidate();
        });
        focusAnimator.start();

        if (focused && !lowTier && !MotionChoreographer.reduced(getContext())) {
            sweepProgress = 0f;
            sweepAnimator = ValueAnimator.ofFloat(0f, 1f);
            sweepAnimator.setDuration(PerformanceProfile.animationMs(getContext(), 580));
            sweepAnimator.setInterpolator(MotionChoreographer.EASE_SILK);
            sweepAnimator.addUpdateListener(a -> {
                sweepProgress = (Float) a.getAnimatedValue();
                invalidate();
            });
            sweepAnimator.start();
        } else {
            sweepProgress = 1.0f;
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        SpatialOptics.registerListener(opticsListener);
    }

    @Override
    protected void onDetachedFromWindow() {
        SpatialOptics.unregisterListener(opticsListener);
        if (focusAnimator != null) {
            focusAnimator.cancel();
            focusAnimator = null;
        }
        if (sweepAnimator != null) {
            sweepAnimator.cancel();
            sweepAnimator = null;
        }
        synchronized (activeChromaBorders) {
            for (Iterator<WeakReference<GlassBevelView>> it = activeChromaBorders.iterator(); it.hasNext(); ) {
                GlassBevelView v = it.next().get();
                if (v == null || v == this) it.remove();
            }
        }
        super.onDetachedFromWindow();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        final int w = getWidth();
        final int h = getHeight();
        if (w <= 0 || h <= 0 || !isChromaticAberrationEnabled) return;

        final float pad = 1.2f;
        strokeRect.set(pad, pad, w - pad, h - pad);

        final int bucket = Math.round(focusProgress * 5f);
        final float nx = SpatialOptics.focusNx();
        final float ny = SpatialOptics.focusNy();
        final int lightBucket = SpatialOptics.lightBucket(nx, ny);
        final String mat = Glass.material != null ? Glass.material : com.cinetv.launcher.service.ThemeManager.MAT_CLEAR;

        if (w != cachedW || h != cachedH || bucket != cachedFocusBucket || lightBucket != cachedLightBucket
                || !mat.equals(cachedMaterial) || cachedBevelShader == null) {
            cachedW = w;
            cachedH = h;
            cachedFocusBucket = bucket;
            cachedLightBucket = lightBucket;
            cachedMaterial = mat;
            float f = bucket / 5f;
            int aTop = (int) (112 + f * 138);
            int aMid = (int) (60 + f * 136);
            int aBot = (int) (74 + f * 136);
            int[] stops = roomBevelColors(mat, aTop, aMid, aBot);
            cachedAuraRgb = roomAuraRgb(mat);
            float sx = SpatialOptics.specularShiftX(nx) * w * 0.42f;
            float sy = SpatialOptics.specularShiftY(ny) * h * 0.30f;
            cachedBevelShader = new LinearGradient(
                    strokeRect.left + sx, strokeRect.top + sy,
                    strokeRect.right + sx, strokeRect.bottom + sy,
                    stops,
                    new float[]{0f, 0.32f, 0.68f, 1f},
                    Shader.TileMode.CLAMP
            );
            cachedPrismShader = LiquidGlassEngine.chromaticDispersionGradient(
                    strokeRect.left, strokeRect.top, strokeRect.right, strokeRect.bottom,
                    (int) (26 + f * 78));
            float band = Math.max(UiKit.pxf(60), w * 0.45f);
            cachedSweepShader = new LinearGradient(
                    0, 0, band, h * 0.7f,
                    new int[]{Color.TRANSPARENT, Color.argb(32, 255, 255, 255), Color.argb(82, 255, 255, 255), Color.TRANSPARENT},
                    new float[]{0f, 0.34f, 0.52f, 1f},
                    Shader.TileMode.CLAMP);
            sweepPaint.setShader(cachedSweepShader);
        }

        // 0. Animated diagonal specular glass sheen sweep on focus entry
        if (cachedSweepShader != null && sweepProgress < 0.99f) {
            float travel = (w * 1.9f) * sweepProgress - w * 0.55f;
            sweepMatrix.setTranslate(travel, 0f);
            cachedSweepShader.setLocalMatrix(sweepMatrix);
            sweepPaint.setAlpha(Math.round(230f * (1f - Math.abs(sweepProgress * 2f - 1f) * 0.45f)));
            if (isCircle) {
                canvas.drawOval(strokeRect, sweepPaint);
            } else {
                canvas.drawRoundRect(strokeRect, cornerRadius, cornerRadius, sweepPaint);
            }
        }

        // 1. Volumetric focus halo tinted to the room's natural specular
        if (focusProgress > 0.02f) {
            final float auraWidth = 4.0f + focusProgress * 3.2f;
            final int auraAlpha = (int) (68 * focusProgress);
            auraPaint.setStrokeWidth(auraWidth);
            auraPaint.setColor(Color.argb(auraAlpha, Color.red(cachedAuraRgb), Color.green(cachedAuraRgb), Color.blue(cachedAuraRgb)));
            if (isCircle) {
                canvas.drawOval(strokeRect, auraPaint);
            } else {
                canvas.drawRoundRect(strokeRect, cornerRadius, cornerRadius, auraPaint);
            }
        }

        // 2. Optical inner chromatic dispersion prism contour awakens on focus
        boolean showPrism = !lowTier && focusProgress > 0.05f && w > 12 && h > 12
                && (com.cinetv.launcher.service.ThemeManager.MAT_CLEAR.equals(mat)
                || com.cinetv.launcher.service.ThemeManager.MAT_GLASS.equals(mat)
                || com.cinetv.launcher.service.ThemeManager.MAT_NEON.equals(mat));
        if (showPrism) {
            float innerPad = pad + 1.6f;
            innerPrismRect.set(innerPad, innerPad, w - innerPad, h - innerPad);
            prismPaint.setStrokeWidth(0.95f + focusProgress * 0.5f);
            prismPaint.setShader(cachedPrismShader);
            if (isCircle) {
                canvas.drawOval(innerPrismRect, prismPaint);
            } else {
                float ir = Math.max(0f, cornerRadius - 1.6f);
                canvas.drawRoundRect(innerPrismRect, ir, ir, prismPaint);
            }
        }

        // 3. Precision room-harmonized directional Fresnel specular bevel rim
        final float bevelWidth = 1.35f + focusProgress * 1.15f;
        bevelPaint.setStrokeWidth(bevelWidth);
        bevelPaint.setShader(cachedBevelShader);
        if (isCircle) {
            canvas.drawOval(strokeRect, bevelPaint);
        } else {
            canvas.drawRoundRect(strokeRect, cornerRadius, cornerRadius, bevelPaint);
        }
    }

    private static int[] roomBevelColors(String mat, int aTop, int aMid, int aBot) {
        switch (mat) {
            case com.cinetv.launcher.service.ThemeManager.MAT_METAL:
                return new int[]{Color.argb(aTop, 248, 250, 252), Color.argb(aMid, 214, 184, 140),
                        Color.argb(aMid - 24, 148, 163, 184), Color.argb(aBot, 226, 232, 240)};
            case com.cinetv.launcher.service.ThemeManager.MAT_VELVET:
                return new int[]{Color.argb(aTop, 255, 226, 152), Color.argb(aMid, 242, 186, 73),
                        Color.argb(aMid - 24, 168, 114, 34), Color.argb(aBot, 242, 186, 73)};
            case com.cinetv.launcher.service.ThemeManager.MAT_WOOD:
                return new int[]{Color.argb(aTop, 255, 254, 250), Color.argb(aMid, 224, 220, 212),
                        Color.argb(aMid - 28, 168, 165, 158), Color.argb(aBot, 244, 241, 234)};
            case com.cinetv.launcher.service.ThemeManager.MAT_NEON:
                return new int[]{Color.argb(aTop, 255, 118, 154), Color.argb(aMid, 244, 63, 94),
                        Color.argb(aMid - 18, 139, 92, 246), Color.argb(aBot, 34, 211, 238)};
            case com.cinetv.launcher.service.ThemeManager.MAT_REDCARPET:
                return new int[]{Color.argb(aTop, 255, 248, 214), Color.argb(aMid, 255, 224, 130),
                        Color.argb(aMid - 20, 220, 56, 70), Color.argb(aBot, 255, 224, 130)};
            default:
                return new int[]{Color.argb(aTop, 255, 255, 255), Color.argb(aMid, 186, 230, 253),
                        Color.argb(aMid - 26, 165, 180, 252), Color.argb(aBot, 210, 236, 255)};
        }
    }

    private static int roomAuraRgb(String mat) {
        switch (mat) {
            case com.cinetv.launcher.service.ThemeManager.MAT_METAL: return Color.rgb(226, 214, 194);
            case com.cinetv.launcher.service.ThemeManager.MAT_VELVET: return Color.rgb(245, 200, 108);
            case com.cinetv.launcher.service.ThemeManager.MAT_WOOD: return Color.rgb(245, 242, 235);
            case com.cinetv.launcher.service.ThemeManager.MAT_NEON: return Color.rgb(160, 220, 255);
            case com.cinetv.launcher.service.ThemeManager.MAT_REDCARPET: return Color.rgb(255, 228, 148);
            default: return Color.rgb(224, 244, 255);
        }
    }
}
