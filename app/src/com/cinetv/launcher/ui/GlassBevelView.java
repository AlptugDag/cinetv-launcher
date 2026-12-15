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
    private Shader cachedBevelShader;
    private Shader cachedPrismShader;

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

        final float pad = 1.6f;
        strokeRect.set(pad, pad, w - pad, h - pad);

        // 1. Volumetric focus halo for unmistakable 10-foot TV focus visibility
        if (focusProgress > 0.02f) {
            final float auraWidth = 4.5f + focusProgress * 2.5f;
            final int auraAlpha = (int) (78 * focusProgress);
            auraPaint.setStrokeWidth(auraWidth);
            auraPaint.setColor(Color.argb(auraAlpha, 255, 255, 255));
            if (isCircle) {
                canvas.drawOval(strokeRect, auraPaint);
            } else {
                canvas.drawRoundRect(strokeRect, cornerRadius, cornerRadius, auraPaint);
            }
        }

        // Quantize focus into 6 buckets so gradient shaders aren't reallocated every animation frame
        final int bucket = Math.round(focusProgress * 5f);
        if (w != cachedW || h != cachedH || bucket != cachedFocusBucket || cachedBevelShader == null) {
            cachedW = w;
            cachedH = h;
            cachedFocusBucket = bucket;
            float f = bucket / 5f;
            int alphaTop = (int) (212 + f * 43);
            int alphaMid = (int) (136 + f * 96);
            int alphaBot = (int) (145 + f * 95);
            cachedBevelShader = new LinearGradient(
                    strokeRect.left, strokeRect.top,
                    strokeRect.right, strokeRect.bottom,
                    new int[]{
                            Color.argb(alphaTop, 255, 255, 255),
                            Color.argb(alphaMid, 218, 240, 255),
                            Color.argb(alphaMid - 28, 176, 206, 240),
                            Color.argb(alphaBot, 210, 236, 255)
                    },
                    new float[]{0f, 0.30f, 0.68f, 1f},
                    Shader.TileMode.CLAMP
            );
            cachedPrismShader = LiquidGlassEngine.chromaticDispersionGradient(
                    strokeRect.left, strokeRect.top, strokeRect.right, strokeRect.bottom,
                    (int) (68 + f * 72));
        }

        // 2. Optical inner chromatic dispersion prism contour (Kyant0 refraction edge split)
        if (!lowTier && w > 12 && h > 12) {
            float innerPad = pad + 1.8f;
            innerPrismRect.set(innerPad, innerPad, w - innerPad, h - innerPad);
            prismPaint.setStrokeWidth(1.25f + focusProgress * 0.55f);
            prismPaint.setShader(cachedPrismShader);
            if (isCircle) {
                canvas.drawOval(innerPrismRect, prismPaint);
            } else {
                float ir = Math.max(0f, cornerRadius - 1.8f);
                canvas.drawRoundRect(innerPrismRect, ir, ir, prismPaint);
            }
        }

        // 3. Solid, continuous Fresnel specular crystal bevel rim
        final float bevelWidth = 2.2f + focusProgress * 1.25f;
        bevelPaint.setStrokeWidth(bevelWidth);
        bevelPaint.setShader(cachedBevelShader);
        if (isCircle) {
            canvas.drawOval(strokeRect, bevelPaint);
        } else {
            canvas.drawRoundRect(strokeRect, cornerRadius, cornerRadius, bevelPaint);
        }
    }
}
