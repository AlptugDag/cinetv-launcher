package com.cinetv.launcher.ui;

import android.animation.ValueAnimator;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

import com.cinetv.launcher.device.PerformanceProfile;
import com.cinetv.launcher.service.ThemeManager;

/**
 * Spatial optical glass material driven by live focus lighting ({@link SpatialOptics}):
 * <ul>
 *   <li>Real frosted backdrop blur on every surface — including focused surfaces and low-spec TVs
 *       (sampling the pre-blurred environment via a single cached {@link BitmapShader} quad, with
 *       AGSL lens refraction on API 33+ medium/high devices).</li>
 *   <li>Multi-stop smoked-crystal &amp; accent-infused gradients (never flat opaque HUD boxes).</li>
 *   <li>Directional specular shine sweep + focus-tracked Fresnel catchlight + volumetric inner glow.</li>
 *   <li>Multi-layered internal &amp; rim depth shading for floating spatial separation.</li>
 * </ul>
 */
public final class Glass extends Drawable {

    public enum Style {
        /** Panels, cards and floating sheets. */
        PANEL,
        /** Interactive controls and capsules at rest. */
        CONTROL,
        /** Focused spatial frosted crystal: translucent blur + luminous degrade + specular sweep + glow rim. */
        FOCUSED,
        /** High-contrast crisp optical backing plate strictly for scannable QR codes. */
        QR_PLATE
    }

    /** The current theme's material (ThemeManager.MAT_*), set when the room changes. */
    static volatile String material = ThemeManager.MAT_CLEAR;

    /** How strongly the blurred room shines through a glass panel (0-255). */
    private static final int FROST_ALPHA = 188;
    private static final DecelerateInterpolator SWEEP_INTERP = new DecelerateInterpolator(1.7f);

    private final View host;
    private final Paint accentRim = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dispersionRim = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint innerTopSheen = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint focusGlowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint focusAuraRim = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint focusSweepPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint catchlightLine = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint extrudeLipPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint domeGlossPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private String rimFor;
    private String fillShaderFor;
    private Shader cachedFillShader;
    private int cachedLightBucket = Integer.MIN_VALUE;
    private int cachedFocusAccent = 0;
    private String cachedFocusMaterial = "";
    private Shader focusedBodyShader;
    private Shader focusedGlowShader;
    private Shader focusedRimShader;
    private Shader qrPlateShader;
    private Shader sweepShader;

    private int lastLocX = Integer.MIN_VALUE, lastLocY = Integer.MIN_VALUE;
    private float lastScaleX = -1f, lastScaleY = -1f;
    private final float radius;
    private Style style;
    private final boolean frosted;
    private final boolean lowTier;
    private final LiquidGlassEngine.Lens agslLens;

    private final Paint blurPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
    private final Paint rim = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shade = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
    private final Paint focusedRim = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Matrix matrix = new Matrix();
    private final Matrix sweepMatrix = new Matrix();
    private final RectF rect = new RectF();
    private final RectF innerRect = new RectF();
    private final RectF faceRect = new RectF();
    private final RectF domeRect = new RectF();
    private final int[] loc = new int[2];
    private Bitmap shaderSource;
    private BitmapShader shader;

    private float sweepProgress = 1f;
    private ValueAnimator sweepAnimator;
    private final Runnable opticsObserver;

    public Glass(View host, float radiusPx, Style style) {
        this.host = host;
        this.radius = radiusPx;
        this.style = style;
        this.frosted = PerformanceProfile.frostedGlass(host.getContext());
        this.lowTier = PerformanceProfile.tier(host.getContext()) == PerformanceProfile.Tier.LOW;
        this.agslLens = (!lowTier && frosted && LiquidGlassEngine.supportsAgsl()) ? new LiquidGlassEngine.Lens() : null;
        this.opticsObserver = () -> {
            if (!this.host.isAttachedToWindow() || this.host.getVisibility() != View.VISIBLE) return;
            // Only repaint actively focused surfaces (or visible panels when specular bucket actually shifts),
            // avoiding mass full-screen invalidation storms across dozens of unfocused buttons on every D-pad move.
            if (this.style == Style.FOCUSED) {
                invalidateSelf();
            } else if (this.style == Style.PANEL && !this.lowTier) {
                int bucket = SpatialOptics.lightBucket(SpatialOptics.focusNx(), SpatialOptics.focusNy());
                if (bucket != cachedLightBucket) {
                    invalidateSelf();
                }
            }
        };

        blurPaint.setColorFilter(LiquidGlassEngine.vibrancyFilter());
        rim.setStyle(Paint.Style.STROKE);
        rim.setStrokeWidth(Math.max(1.0f, UiKit.pxf(1.25f)));
        dispersionRim.setStyle(Paint.Style.STROKE);
        dispersionRim.setStrokeWidth(Math.max(0.85f, UiKit.pxf(1.0f)));
        focusedRim.setStyle(Paint.Style.STROKE);
        focusedRim.setStrokeWidth(Math.max(1.5f, UiKit.pxf(1.85f)));
        focusAuraRim.setStyle(Paint.Style.STROKE);
        focusAuraRim.setStrokeWidth(Math.max(3.0f, UiKit.pxf(4.6f)));
        catchlightLine.setStyle(Paint.Style.STROKE);
        catchlightLine.setStrokeCap(Paint.Cap.ROUND);
        catchlightLine.setStrokeWidth(Math.max(1.0f, UiKit.pxf(1.25f)));

        host.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override
            public void onViewAttachedToWindow(View v) {
                SpatialOptics.registerListener(opticsObserver);
            }

            @Override
            public void onViewDetachedFromWindow(View v) {
                SpatialOptics.unregisterListener(opticsObserver);
                cancelSweep();
            }
        });
        if (host.isAttachedToWindow()) {
            SpatialOptics.registerListener(opticsObserver);
        }
    }

    public static Glass panel(View host, float radiusDesignPx) {
        return new Glass(host, UiKit.pxf(radiusDesignPx), Style.PANEL);
    }

    public void setStyle(Style s) {
        if (style != s) {
            style = s;
            if (s == Style.FOCUSED) {
                triggerSpecularSweep();
            } else {
                cancelSweep();
                sweepProgress = 1f;
            }
            invalidateSelf();
        }
    }

    private void cancelSweep() {
        if (sweepAnimator != null) {
            sweepAnimator.cancel();
            sweepAnimator = null;
        }
    }

    private void triggerSpecularSweep() {
        cancelSweep();
        if (lowTier || MotionChoreographer.reduced(host.getContext())) {
            sweepProgress = 1f;
            return;
        }
        int dur = PerformanceProfile.animationMs(host.getContext(), 480);
        if (dur <= 60) {
            sweepProgress = 1f;
            return;
        }
        sweepProgress = 0f;
        sweepAnimator = ValueAnimator.ofFloat(0f, 1f);
        sweepAnimator.setDuration(dur);
        sweepAnimator.setInterpolator(MotionChoreographer.EASE_SILK);
        sweepAnimator.addUpdateListener(a -> {
            sweepProgress = (Float) a.getAnimatedValue();
            invalidateSelf();
        });
        sweepAnimator.start();
    }

    @Override
    protected void onBoundsChange(Rect b) {
        rect.set(b);
        rimFor = null;
        fillShaderFor = null;
        cachedFillShader = null;
        cachedLightBucket = Integer.MIN_VALUE;
        focusedBodyShader = null;
        focusedGlowShader = null;
        focusedRimShader = null;
        float w = Math.max(1, b.width());
        float h = Math.max(1, b.height());

        rim.setShader(LiquidGlassEngine.fresnelRimGradient(b.left, b.top, b.right, b.bottom, Color.rgb(198, 226, 248)));
        dispersionRim.setShader(LiquidGlassEngine.chromaticDispersionGradient(b.left, b.top, b.right, b.bottom, 48));

        // Optical top specular gloss + soft internal depth shadow (zero per-frame allocation)
        shade.setShader(new LinearGradient(0, b.top, 0, b.bottom,
                new int[]{
                        Color.argb(36, 255, 255, 255),
                        Color.argb(12, 224, 242, 254),
                        Color.TRANSPARENT,
                        Color.argb(82, 0, 0, 0)
                },
                new float[]{0f, 0.16f, 0.46f, 1f}, Shader.TileMode.CLAMP));

        // High-contrast pearl white backing strictly for QR plates
        qrPlateShader = new LinearGradient(0, b.top, 0, b.bottom,
                new int[]{0xFFFFFFFF, 0xFFFAFCFF, 0xFFF1F5F9},
                new float[]{0f, 0.6f, 1f}, Shader.TileMode.CLAMP);

        // 3D extruded bottom bevel lip & convex upper glass dome (pre-baked on bounds change)
        float lipH = Math.max(UiKit.pxf(3.0f), Math.min(UiKit.pxf(6.5f), h * 0.14f));
        extrudeLipPaint.setShader(new LinearGradient(0, b.bottom - lipH * 1.6f, 0, b.bottom,
                new int[]{Color.TRANSPARENT, Color.argb(120, 0, 0, 0), Color.argb(195, 0, 0, 0)},
                new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP));
        domeGlossPaint.setShader(new LinearGradient(0, b.top, 0, b.top + h * 0.50f,
                new int[]{Color.argb(72, 255, 255, 255), Color.argb(24, 232, 246, 255), Color.TRANSPARENT},
                new float[]{0f, 0.36f, 1f}, Shader.TileMode.CLAMP));

        // Diagonal specular glint sweep ribbon (translated via sweepMatrix during focus animation)
        float band = Math.max(UiKit.pxf(80), w * 0.48f);
        sweepShader = new LinearGradient(0, 0, band, h * 0.65f,
                new int[]{
                        Color.TRANSPARENT,
                        Color.argb(38, 255, 255, 255),
                        Color.argb(108, 255, 255, 255),
                        Color.argb(34, 210, 238, 255),
                        Color.TRANSPARENT
                },
                new float[]{0f, 0.30f, 0.50f, 0.70f, 1f}, Shader.TileMode.CLAMP);
        focusSweepPaint.setShader(sweepShader);
    }

    private void ensureDirectionalShaders() {
        float nx = SpatialOptics.focusNx();
        float ny = SpatialOptics.focusNy();
        int bucket = SpatialOptics.lightBucket(nx, ny);
        int accent = SpatialOptics.focusAccent();
        String curMat = material != null ? material : ThemeManager.MAT_CLEAR;
        if (bucket == cachedLightBucket && accent == cachedFocusAccent
                && curMat.equals(cachedFocusMaterial) && focusedBodyShader != null) {
            return;
        }
        cachedLightBucket = bucket;
        cachedFocusAccent = accent;
        cachedFocusMaterial = curMat;

        float w = Math.max(1f, rect.width());
        float h = Math.max(1f, rect.height());
        float sx = SpatialOptics.specularShiftX(nx);
        float sy = SpatialOptics.specularShiftY(ny);

        // Light-reactive top curved lens catchlight for resting panels/controls
        float sheenX0 = rect.left + w * (0.18f + sx * 0.45f);
        float sheenX1 = rect.left + w * (0.62f + sx * 0.45f);
        innerTopSheen.setShader(new LinearGradient(
                sheenX0, rect.top, sheenX1, rect.top + Math.max(10f, h * 0.52f),
                new int[]{Color.argb(30, 255, 255, 255), Color.argb(8, Color.red(accent), Color.green(accent), Color.blue(accent)), Color.TRANSPARENT},
                new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP));

        int ar = Color.red(accent), ag = Color.green(accent), ab = Color.blue(accent);

        // Focused spatial smoked-crystal luminous gradient: lets blurred backdrop breathe through
        // while delivering unmistakable depth, specular brilliance, and WCAG AAA contrast for white ink.
        float gx0 = rect.left + w * (0.15f + sx * 0.5f);
        float gy0 = rect.top;
        float gx1 = rect.right - w * (0.15f - sx * 0.5f);
        float gy1 = rect.bottom;
        int baseTopR = 34, baseTopG = 46, baseTopB = 68;
        int baseMidR = 16, baseMidG = 24, baseMidB = 38;
        int baseBotR = 7, baseBotG = 12, baseBotB = 22;
        if (ThemeManager.MAT_WOOD.equals(curMat)) {
            // Off-white archival gallery: deep warm espresso-walnut focus plaque with crisp white ink legibility
            baseTopR = 64; baseTopG = 56; baseTopB = 49;
            baseMidR = 40; baseMidG = 35; baseMidB = 31;
            baseBotR = 24; baseBotG = 21; baseBotB = 19;
        } else if (ThemeManager.MAT_VELVET.equals(curMat)) {
            // Proscenium cinema hall: deep theatre burgundy & gilded tungsten focus plaque
            baseTopR = 74; baseTopG = 20; baseTopB = 26;
            baseMidR = 42; baseMidG = 10; baseMidB = 15;
            baseBotR = 20; baseBotG = 5; baseBotB = 8;
        } else if (ThemeManager.MAT_REDCARPET.equals(curMat)) {
            // Premiere gala salon: royal crimson velvet & champagne warmth
            baseTopR = 96; baseTopG = 18; baseTopB = 32;
            baseMidR = 54; baseMidG = 9; baseMidB = 18;
            baseBotR = 24; baseBotG = 4; baseBotB = 9;
        } else if (ThemeManager.MAT_METAL.equals(curMat)) {
            // Anodized gunmetal studio: brushed titanium with subtle warm platinum sheen
            baseTopR = 58; baseTopG = 62; baseTopB = 72;
            baseMidR = 32; baseMidG = 36; baseMidB = 44;
            baseBotR = 16; baseBotG = 18; baseBotB = 24;
        } else if (ThemeManager.MAT_NEON.equals(curMat)) {
            // Tokyo-Noir wet glass: deep indigo-obsidian infused with electric accent
            baseTopR = 30; baseTopG = 22; baseTopB = 58;
            baseMidR = 16; baseMidG = 14; baseMidB = 34;
            baseBotR = 8; baseBotG = 8; baseBotB = 20;
        }
        int topTint = Color.argb(176,
                Math.min(255, baseTopR + ar / 5),
                Math.min(255, baseTopG + ag / 5),
                Math.min(255, baseTopB + ab / 5));
        int midTint = Color.argb(188,
                Math.min(255, baseMidR + ar / 8),
                Math.min(255, baseMidG + ag / 8),
                Math.min(255, baseMidB + ab / 8));
        int botTint = Color.argb(214, baseBotR, baseBotG, baseBotB);
        focusedBodyShader = new LinearGradient(gx0, gy0, gx1, gy1,
                new int[]{topTint, midTint, botTint},
                new float[]{0f, 0.48f, 1f}, Shader.TileMode.CLAMP);

        // Volumetric inner radial light bloom anchored toward focus light direction
        float bloomCx = rect.left + w * (0.5f + sx * 0.65f);
        float bloomCy = rect.top + h * (0.22f + sy * 0.35f);
        float bloomR = Math.max(w, h) * 0.90f;
        focusedGlowShader = new RadialGradient(bloomCx, bloomCy, Math.max(12f, bloomR),
                new int[]{
                        Color.argb(136, Math.min(255, ar + 65), Math.min(255, ag + 65), Math.min(255, ab + 65)),
                        Color.argb(62, ar, ag, ab),
                        Color.TRANSPARENT
                },
                new float[]{0f, 0.48f, 1f}, Shader.TileMode.CLAMP);
        focusGlowPaint.setShader(focusedGlowShader);

        // Luminous directional Fresnel specular rim around focused glass
        int rimBright = Color.argb(252, 255, 255, 255);
        int rimAccent = Color.argb(232, Math.min(255, ar + 55), Math.min(255, ag + 55), Math.min(255, ab + 55));
        int rimSoft = Color.argb(148, Math.min(255, ar + 35), Math.min(255, ag + 35), Math.min(255, ab + 35));
        int rimBounce = Color.argb(215, 238, 248, 255);
        focusedRimShader = new LinearGradient(
                rect.left + w * (0.12f + sx * 0.4f), rect.top,
                rect.right - w * (0.12f - sx * 0.4f), rect.bottom,
                new int[]{rimBright, rimAccent, rimSoft, rimBounce},
                new float[]{0f, 0.30f, 0.68f, 1f}, Shader.TileMode.CLAMP);
        focusedRim.setShader(focusedRimShader);
        focusAuraRim.setColor(Color.argb(108, ar, ag, ab));
    }

    private Shader fillShader(String mat, boolean control) {
        String key = mat + (control ? "_c" : "_p");
        if (!key.equals(fillShaderFor) || cachedFillShader == null) {
            fillShaderFor = key;
            switch (mat) {
                case ThemeManager.MAT_METAL:
                    cachedFillShader = new LinearGradient(0, rect.top, 0, rect.bottom,
                            Color.argb(control ? 168 : 154, 52, 58, 70),
                            Color.argb(control ? 198 : 184, 16, 19, 26), Shader.TileMode.CLAMP);
                    break;
                case ThemeManager.MAT_REDCARPET:
                    cachedFillShader = new LinearGradient(0, rect.top, 0, rect.bottom,
                            Color.argb(control ? 162 : 148, 88, 13, 25),
                            Color.argb(control ? 194 : 180, 18, 3, 7), Shader.TileMode.CLAMP);
                    break;
                case ThemeManager.MAT_WOOD:
                    // Off-white gallery: warm smoked-walnut architectural glass that blends with alabaster walls
                    cachedFillShader = new LinearGradient(0, rect.top, 0, rect.bottom,
                            Color.argb(control ? 174 : 160, 68, 62, 56),
                            Color.argb(control ? 202 : 188, 32, 29, 27), Shader.TileMode.CLAMP);
                    break;
                case ThemeManager.MAT_VELVET:
                    cachedFillShader = new LinearGradient(0, rect.top, 0, rect.bottom,
                            Color.argb(control ? 164 : 150, 54, 10, 17),
                            Color.argb(control ? 196 : 182, 16, 3, 6), Shader.TileMode.CLAMP);
                    break;
                case ThemeManager.MAT_NEON:
                    cachedFillShader = new LinearGradient(0, rect.top, 0, rect.bottom,
                            Color.argb(control ? 156 : 144, 18, 15, 38),
                            Color.argb(control ? 190 : 178, 6, 8, 18), Shader.TileMode.CLAMP);
                    break;
                default:
                    cachedFillShader = null;
                    break;
            }
        }
        return cachedFillShader;
    }

    @Override
    public void draw(Canvas canvas) {
        if (rect.isEmpty()) return;

        if (style == Style.QR_PLATE) {
            fill.setShader(qrPlateShader);
            fill.setColor(Color.WHITE);
            canvas.drawRoundRect(rect, radius, radius, fill);
            fill.setShader(null);
            return;
        }

        ensureDirectionalShaders();

        String mat = material;
        boolean focused = style == Style.FOCUSED;
        boolean control = style == Style.CONTROL;
        SpatialEnvironment env = SpatialEnvironment.current();
        // Always allow pre-blurred backdrop sampling (single cached BitmapShader quad, GPU-safe on low-tier TVs too)
        Bitmap blurred = (env != null && frosted) ? env.blurred() : null;
        if (blurred != null && blurred.isRecycled()) blurred = null;

        boolean renderedAgsl = false;
        if (blurred != null) {
            boolean rebuildMatrix = false;
            if (blurred != shaderSource) {
                shaderSource = blurred;
                shader = new BitmapShader(blurred, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
                blurPaint.setShader(shader);
                rebuildMatrix = true;
            }
            host.getLocationOnScreen(loc);
            float scaleX = Math.max(0.01f, host.getScaleX());
            float scaleY = Math.max(0.01f, host.getScaleY());
            if (rebuildMatrix || loc[0] != lastLocX || loc[1] != lastLocY || scaleX != lastScaleX || scaleY != lastScaleY) {
                lastLocX = loc[0];
                lastLocY = loc[1];
                lastScaleX = scaleX;
                lastScaleY = scaleY;
                LiquidGlassEngine.mapBackdropMatrix(matrix, env, blurred, loc[0], loc[1], scaleX, scaleY);
                shader.setLocalMatrix(matrix);
            }

            boolean glassSurface = ThemeManager.MAT_GLASS.equals(mat) || ThemeManager.MAT_CLEAR.equals(mat);
            if (!focused && agslLens != null && glassSurface && shader != null) {
                boolean clear = ThemeManager.MAT_CLEAR.equals(mat);
                float tR = clear ? 0.86f : 0.14f;
                float tG = clear ? 0.94f : 0.16f;
                float tB = clear ? 1.00f : 0.22f;
                float tA = clear ? (control ? 0.18f : 0.10f) : (control ? 0.24f : 0.34f);
                float frost = clear ? (control ? 0.74f : 0.64f) : (control ? 0.86f : 0.82f);
                renderedAgsl = agslLens.draw(canvas, rect, radius, shader, control, frost, tR, tG, tB, tA);
            }

            if (!renderedAgsl) {
                blurPaint.setAlpha(focused ? 216 : (ThemeManager.MAT_CLEAR.equals(mat) ? 162 : FROST_ALPHA));
                canvas.drawRoundRect(rect, radius, radius, blurPaint);
            }
        }

        if (focused) {
            // 1. Spatial smoked-crystal luminous gradient (lets live blur breathe through)
            fill.setShader(focusedBodyShader);
            canvas.drawRoundRect(rect, radius, radius, fill);
            fill.setShader(null);

            // 2. Focus-tracked volumetric inner light bloom
            canvas.drawRoundRect(rect, radius, radius, focusGlowPaint);

            // 3. 3D extruded lower bevel wall + convex glossy glass dome + internal depth shade
            canvas.drawRoundRect(rect, radius, radius, shade);
            canvas.drawRoundRect(rect, radius, radius, extrudeLipPaint);
            float domeInset = UiKit.pxf(2.0f);
            domeRect.set(rect.left + domeInset, rect.top + domeInset, rect.right - domeInset,
                    rect.top + Math.max(domeInset + 2f, rect.height() * 0.50f));
            if (domeRect.width() > 6f && domeRect.height() > 4f) {
                canvas.drawRoundRect(domeRect, Math.max(0f, radius - domeInset), Math.max(0f, radius - domeInset), domeGlossPaint);
            }
            canvas.drawRoundRect(rect, radius, radius, innerTopSheen);

            // 4. Animated diagonal specular shine sweep on focus entry
            if (sweepShader != null && sweepProgress < 0.99f) {
                float w = rect.width();
                float travel = (w * 1.9f) * sweepProgress - w * 0.55f;
                sweepMatrix.setTranslate(rect.left + travel, rect.top);
                sweepShader.setLocalMatrix(sweepMatrix);
                focusSweepPaint.setAlpha(Math.round(255f * (1f - Math.abs(sweepProgress * 2f - 1f) * 0.45f)));
                canvas.drawRoundRect(rect, radius, radius, focusSweepPaint);
            }

            // 5. Soft accent outer aura + crisp luminous directional Fresnel specular rim
            float auraInset = focusAuraRim.getStrokeWidth() * 0.42f;
            canvas.drawRoundRect(rect.left + auraInset, rect.top + auraInset,
                    rect.right - auraInset, rect.bottom - auraInset, radius, radius, focusAuraRim);

            if (!lowTier) {
                float dInset = UiKit.pxf(2.1f);
                innerRect.set(rect.left + dInset, rect.top + dInset, rect.right - dInset, rect.bottom - dInset);
                if (innerRect.width() > 6f && innerRect.height() > 6f) {
                    canvas.drawRoundRect(innerRect, Math.max(0f, radius - dInset), Math.max(0f, radius - dInset), dispersionRim);
                }
            }

            float fi = focusedRim.getStrokeWidth() * 0.5f;
            canvas.drawRoundRect(rect.left + fi, rect.top + fi, rect.right - fi, rect.bottom - fi, radius, radius, focusedRim);

            // 6. Crisp top-edge Fresnel catchlight bar shifting slightly with focus light
            float w = rect.width();
            float insetX = Math.min(w * 0.28f, Math.max(radius * 0.85f, UiKit.pxf(14)));
            float shift = SpatialOptics.specularShiftX(SpatialOptics.focusNx()) * Math.min(w * 0.14f, UiKit.pxf(22));
            float x0 = Math.max(rect.left + insetX * 0.5f, rect.left + insetX + shift);
            float x1 = Math.min(rect.right - insetX * 0.5f, rect.right - insetX + shift);
            if (x1 > x0 + UiKit.pxf(8)) {
                catchlightLine.setColor(Color.argb(175, 255, 255, 255));
                canvas.drawLine(x0, rect.top + UiKit.pxf(1.4f), x1, rect.top + UiKit.pxf(1.4f), catchlightLine);
            }
            return;
        }

        float inset = rim.getStrokeWidth() * 0.5f;
        if (!renderedAgsl) {
            int tint = control ? 42 : 28;
            switch (mat) {
                case ThemeManager.MAT_CLEAR:
                    fill.setColor(Color.argb(control ? 114 : 138, 8, 15, 28));
                    canvas.drawRoundRect(rect, radius, radius, fill);
                    fill.setColor(Color.argb(control ? 24 : 16, 210, 236, 255));
                    canvas.drawRoundRect(rect, radius, radius, fill);
                    break;
                case ThemeManager.MAT_METAL:
                case ThemeManager.MAT_REDCARPET:
                case ThemeManager.MAT_WOOD:
                case ThemeManager.MAT_VELVET:
                case ThemeManager.MAT_NEON:
                    fill.setShader(fillShader(mat, control));
                    canvas.drawRoundRect(rect, radius, radius, fill);
                    fill.setShader(null);
                    break;
                case ThemeManager.MAT_BLACK:
                    fill.setColor(Color.argb(232, 14, 15, 20));
                    canvas.drawRoundRect(rect, radius, radius, fill);
                    break;
                default:
                    fill.setColor(blurred != null
                            ? Color.argb(tint, 255, 255, 255)
                            : Color.argb(control ? 94 : 168, 22, 27, 38));
                    canvas.drawRoundRect(rect, radius, radius, fill);
                    if (blurred != null) {
                        fill.setColor(Color.argb(control ? 46 : 68, 6, 10, 18));
                        canvas.drawRoundRect(rect, radius, radius, fill);
                    }
                    break;
            }
            canvas.drawRoundRect(rect, radius, radius, shade);
            if (control) {
                canvas.drawRoundRect(rect, radius, radius, extrudeLipPaint);
                float dIn = UiKit.pxf(2.0f);
                faceRect.set(rect.left + dIn, rect.top + dIn, rect.right - dIn,
                        rect.top + Math.max(dIn + 2f, rect.height() * 0.46f));
                if (faceRect.width() > 6f && faceRect.height() > 4f) {
                    domeGlossPaint.setAlpha(150);
                    canvas.drawRoundRect(faceRect, Math.max(0f, radius - dIn), Math.max(0f, radius - dIn), domeGlossPaint);
                    domeGlossPaint.setAlpha(255);
                }
            }
            if (!ThemeManager.MAT_BLACK.equals(mat)) {
                canvas.drawRoundRect(rect, radius, radius, innerTopSheen);
            }
        }

        // Optical chromatic dispersion micro-rim on glass materials
        if (!lowTier && (ThemeManager.MAT_GLASS.equals(mat) || ThemeManager.MAT_CLEAR.equals(mat))) {
            float dInset = inset + UiKit.pxf(1.2f);
            innerRect.set(rect.left + dInset, rect.top + dInset, rect.right - dInset, rect.bottom - dInset);
            if (innerRect.width() > 4f && innerRect.height() > 4f) {
                float ir = Math.max(0f, radius - UiKit.pxf(1.2f));
                canvas.drawRoundRect(innerRect, ir, ir, dispersionRim);
            }
        }

        Paint edge = edgeFor(mat);
        canvas.drawRoundRect(rect.left + inset, rect.top + inset, rect.right - inset, rect.bottom - inset, radius, radius, edge);
    }

    private static final int[] RIM_METAL = {0xB4F8FAFC, 0x6AD8BC92, 0x82CBD5E1};
    private static final int[] RIM_VELVET = {0xB0F0BD5E, 0x64B5862A, 0x80E0B25A};
    private static final int[] RIM_REDCARPET = {0xBAFFF5C0, 0x76F7DC88, 0x72D9464E};
    private static final int[] RIM_WOOD = {0xC8FAF8F3, 0x7EDCD7CC, 0x98ECE8DF};
    private static final int[] RIM_NEON = {0xB4FB5675, 0x74945CF6, 0xA238D9EE};
    private static final int[] RIM_CLEAR = {0xBCFFFFFF, 0x6C8AD8FF, 0x7EA5B4FC};
    private static final int[] RIM_BLACK = {0x84FFFFFF, 0x46FFFFFF, 0x6AFFFFFF};

    private Paint edgeFor(String mat) {
        if (ThemeManager.MAT_GLASS.equals(mat)) return rim;
        if (mat.equals(rimFor)) return accentRim;
        int[] colors;
        switch (mat) {
            case ThemeManager.MAT_METAL: colors = RIM_METAL; break;
            case ThemeManager.MAT_VELVET: colors = RIM_VELVET; break;
            case ThemeManager.MAT_REDCARPET: colors = RIM_REDCARPET; break;
            case ThemeManager.MAT_WOOD: colors = RIM_WOOD; break;
            case ThemeManager.MAT_NEON: colors = RIM_NEON; break;
            case ThemeManager.MAT_CLEAR: colors = RIM_CLEAR; break;
            case ThemeManager.MAT_BLACK: colors = RIM_BLACK; break;
            default: return rim;
        }
        rimFor = mat;
        accentRim.setStyle(Paint.Style.STROKE);
        accentRim.setStrokeWidth(Math.max(1.0f, UiKit.pxf(rimWidth(mat))));
        accentRim.setShader(new LinearGradient(rect.left, rect.top, rect.right, rect.bottom, colors, null, Shader.TileMode.CLAMP));
        return accentRim;
    }

    private static float rimWidth(String mat) {
        if (ThemeManager.MAT_NEON.equals(mat)) return 1.35f;
        if (ThemeManager.MAT_REDCARPET.equals(mat)) return 1.30f;
        return 1.15f;
    }

    @Override
    public void setAlpha(int alpha) {
    }

    @Override
    public void setColorFilter(ColorFilter cf) {
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
