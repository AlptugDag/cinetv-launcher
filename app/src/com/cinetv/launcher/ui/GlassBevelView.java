package com.cinetv.launcher.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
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
 * Photorealistic Liquid Glass 3D bevel contour (Kyant0/AndroidLiquidGlass inspired):
 *  - Crisp optical Fresnel specular rim (top-left primary catchlight + cool sapphire bounce)
 *  - Subtle chromatic dispersion micro-prism along the inner edge (cyan/lavender/rose split)
 *  - Clear volumetric focus halo for unmistakable 10-foot TV focus legibility
 *
 * Shaders are quantized & cached across animation frames and animators are cancelled on detach
 * for zero leaks and zero stutter on low-RAM TVs.
 */
public class GlassBevelView extends View {

    private static boolean isChromaticAberrationEnabled = true;
    private static final DecelerateInterpolator DECEL = new DecelerateInterpolator();
    private static final List<WeakReference<GlassBevelView>> activeChromaBorders = new ArrayList<>();

    private final Paint bevelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint prismPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint auraPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF strokeRect = new RectF();
    private final RectF innerPrismRect = new RectF();

    private final float cornerRadius;
    private final boolean isCircle;
    private final boolean lowTier;
    private boolean isFocused = false;
    private float focusProgress = 0.0f;
    private ValueAnimator focusAnimator;

    private int cachedW = -1, cachedH = -1;
    private int cachedFocusBucket = -1;
    private String cachedMaterial = null;
    private Shader cachedBevelShader;
    private Shader cachedPrismShader;
    private int cachedAuraRgb = 0xFFFFFF;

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

        final long dur = PerformanceProfile.animationMs(getContext(), 150);
        if (dur <= 0L) {
            focusProgress = focused ? 1.0f : 0.0f;
            invalidate();
            return;
        }

        final float startVal = focusProgress;
        final float endVal = focused ? 1.0f : 0.0f;

        focusAnimator = ValueAnimator.ofFloat(startVal, endVal);
        focusAnimator.setDuration(dur);
        focusAnimator.setInterpolator(DECEL);
        focusAnimator.addUpdateListener(animation -> {
            focusProgress = (Float) animation.getAnimatedValue();
            invalidate();
        });
        focusAnimator.start();
    }

    @Override
    protected void onDetachedFromWindow() {
        if (focusAnimator != null) {
            focusAnimator.cancel();
            focusAnimator = null;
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

        // Quantize focus into 6 buckets & key on room material so shaders aren't reallocated per frame
        final int bucket = Math.round(focusProgress * 5f);
        final String mat = Glass.material != null ? Glass.material : com.cinetv.launcher.service.ThemeManager.MAT_CLEAR;
        if (w != cachedW || h != cachedH || bucket != cachedFocusBucket || !mat.equals(cachedMaterial) || cachedBevelShader == null) {
            cachedW = w;
            cachedH = h;
            cachedFocusBucket = bucket;
            cachedMaterial = mat;
            float f = bucket / 5f;
            int aTop = (int) (88 + f * 160);
            int aMid = (int) (42 + f * 144);
            int aBot = (int) (50 + f * 150);
            int[] stops = roomBevelColors(mat, aTop, aMid, aBot);
            cachedAuraRgb = roomAuraRgb(mat);
            cachedBevelShader = new LinearGradient(
                    strokeRect.left, strokeRect.top,
                    strokeRect.right, strokeRect.bottom,
                    stops,
                    new float[]{0f, 0.32f, 0.68f, 1f},
                    Shader.TileMode.CLAMP
            );
            cachedPrismShader = LiquidGlassEngine.chromaticDispersionGradient(
                    strokeRect.left, strokeRect.top, strokeRect.right, strokeRect.bottom,
                    (int) (24 + f * 72));
        }

        // 1. Restrained volumetric focus halo tinted to the room's natural specular
        if (focusProgress > 0.02f) {
            final float auraWidth = 3.0f + focusProgress * 2.0f;
            final int auraAlpha = (int) (48 * focusProgress);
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
            prismPaint.setStrokeWidth(0.95f + focusProgress * 0.45f);
            prismPaint.setShader(cachedPrismShader);
            if (isCircle) {
                canvas.drawOval(innerPrismRect, prismPaint);
            } else {
                float ir = Math.max(0f, cornerRadius - 1.6f);
                canvas.drawRoundRect(innerPrismRect, ir, ir, prismPaint);
            }
        }

        // 3. Precision room-harmonized Fresnel specular bevel rim (hairline at rest, crisp on focus)
        final float bevelWidth = 1.05f + focusProgress * 1.15f;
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
                return new int[]{Color.argb(aTop, 248, 240, 226), Color.argb(aMid, 208, 174, 134),
                        Color.argb(aMid - 28, 138, 108, 76), Color.argb(aBot, 232, 210, 180)};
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
            case com.cinetv.launcher.service.ThemeManager.MAT_WOOD: return Color.rgb(240, 222, 196);
            case com.cinetv.launcher.service.ThemeManager.MAT_NEON: return Color.rgb(160, 220, 255);
            case com.cinetv.launcher.service.ThemeManager.MAT_REDCARPET: return Color.rgb(255, 228, 148);
            default: return Color.rgb(224, 244, 255);
        }
    }
}
