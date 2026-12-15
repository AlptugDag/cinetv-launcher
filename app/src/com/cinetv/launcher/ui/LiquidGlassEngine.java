package com.cinetv.launcher.ui;

import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.RenderEffect;
import android.graphics.RuntimeShader;
import android.graphics.Shader;
import android.os.Build;
import android.view.View;

/**
 * Optical Liquid Glass physics engine modeled after Kyant0/AndroidLiquidGlass.
 *
 * Implements physically-inspired glass optics across all Android API levels with zero per-frame
 * allocations:
 *  - API 33+ (Android 13+): Real-time AGSL RuntimeShader computing a rounded-rectangle signed
 *    distance field (SDF), bezel normal refraction, RGB chromatic dispersion along curved edges,
 *    luminance-preserving backdrop vibrancy, directional Fresnel specular rim, and inner depth shadow.
 *  - API 31-32 (Android 12): Hardware RenderEffect blur helper + cached multi-layer optical shaders.
 *  - API 23-30 (Android 6-11 & low-RAM TVs): Zero-allocation cached multi-layer optical glass
 *    (vibrancy-enhanced backdrop frost, dual-offset chromatic dispersion prism rim, directional
 *    Fresnel top-left specular arc, and soft inner depth shadow).
 */
public final class LiquidGlassEngine {

    private LiquidGlassEngine() {}

    /**
     * Kyant0/AndroidLiquidGlass-inspired AGSL fragment shader for rounded-rect liquid glass.
     * Inputs:
     *  - backdrop: pre-blurred environment shader already mapped into local view coordinates
     *  - resolution: (width, height) in pixels
     *  - radius: corner radius in pixels
     *  - refractionHeight: bevel thickness from border where lens curvature bends light
     *  - refractionAmount: displacement strength along bezel normal
     *  - dispersion: RGB chromatic aberration split factor along curved rim
     *  - vibrancy: saturation/luminance boost for optical glass clarity
     *  - tintColor: (r, g, b, a) surface tint overlay
     *  - frostAlpha: overall translucency strength of the glass lens
     */
    private static final String LIQUID_GLASS_AGSL =
            "uniform shader backdrop;\n" +
            "uniform float2 resolution;\n" +
            "uniform float radius;\n" +
            "uniform float refractionHeight;\n" +
            "uniform float refractionAmount;\n" +
            "uniform float dispersion;\n" +
            "uniform float vibrancy;\n" +
            "uniform float4 tintColor;\n" +
            "uniform float frostAlpha;\n" +
            "\n" +
            "float sdRoundRect(float2 p, float2 b, float r) {\n" +
            "    float2 q = abs(p) - b + float2(r);\n" +
            "    return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - r;\n" +
            "}\n" +
            "\n" +
            "float2 sdGrad(float2 p, float2 b, float r) {\n" +
            "    const float e = 1.0;\n" +
            "    float dx = sdRoundRect(p + float2(e, 0.0), b, r) - sdRoundRect(p - float2(e, 0.0), b, r);\n" +
            "    float dy = sdRoundRect(p + float2(0.0, e), b, r) - sdRoundRect(p - float2(0.0, e), b, r);\n" +
            "    float2 g = float2(dx, dy);\n" +
            "    float len = max(length(g), 0.0001);\n" +
            "    return g / len;\n" +
            "}\n" +
            "\n" +
            "half3 applyVibrancy(half3 col, float vib) {\n" +
            "    half luma = dot(col, half3(0.2126, 0.7152, 0.0722));\n" +
            "    half3 sat = mix(half3(luma), col, half(vib));\n" +
            "    return clamp(sat * half(1.06) + half3(0.012), half3(0.0), half3(1.0));\n" +
            "}\n" +
            "\n" +
            "half4 main(float2 fragCoord) {\n" +
            "    float2 halfSize = resolution * 0.5;\n" +
            "    float r = clamp(radius, 1.0, min(halfSize.x, halfSize.y));\n" +
            "    float2 p = fragCoord - halfSize;\n" +
            "    float dist = sdRoundRect(p, halfSize, r);\n" +
            "    float aa = 1.0 - smoothstep(-0.75, 0.75, dist);\n" +
            "    if (aa <= 0.001) return half4(0.0);\n" +
            "\n" +
            "    // Inner distance from bezel edge (positive inside)\n" +
            "    float innerDist = max(0.0, -dist);\n" +
            "    float edgeBand = clamp(1.0 - innerDist / max(refractionHeight, 1.0), 0.0, 1.0);\n" +
            "    // Spherical-bevel curvature slope (steepest near border, smooth flat interior)\n" +
            "    float curve = edgeBand * edgeBand * (3.0 - 2.0 * edgeBand);\n" +
            "    float2 normal = sdGrad(p, halfSize, r);\n" +
            "\n" +
            "    // Optical lens refraction with RGB chromatic dispersion\n" +
            "    float2 refractVec = -normal * (curve * refractionAmount);\n" +
            "    float2 dispVec = -normal * (curve * dispersion);\n" +
            "    half4 sampleR = backdrop.eval(fragCoord + refractVec + dispVec);\n" +
            "    half4 sampleG = backdrop.eval(fragCoord + refractVec);\n" +
            "    half4 sampleB = backdrop.eval(fragCoord + refractVec - dispVec);\n" +
            "    half3 glassRgb = half3(sampleR.r, sampleG.g, sampleB.b);\n" +
            "    glassRgb = applyVibrancy(glassRgb, vibrancy);\n" +
            "\n" +
            "    // Subtle optical surface tint + contrast floor for TV legibility\n" +
            "    half3 baseCol = mix(glassRgb, half3(tintColor.rgb), half(tintColor.a));\n" +
            "\n" +
            "    // Directional Fresnel specular highlight (top-left studio key light + subtle bottom-right bounce)\n" +
            "    float2 lightDir = normalize(float2(-0.55, -0.83));\n" +
            "    float rimMask = smoothstep(0.55, 0.98, edgeBand);\n" +
            "    float fresnelTop = pow(max(0.0, dot(normal, lightDir)), 1.6) * rimMask;\n" +
            "    float fresnelBounce = pow(max(0.0, dot(normal, -lightDir)), 2.2) * rimMask * 0.35;\n" +
            "    // Micro chromatic glint along the bevel rim\n" +
            "    half3 specColor = half3(1.0, 0.99, 0.98) * half(fresnelTop * 0.42)\n" +
            "                    + half3(0.72, 0.90, 1.0) * half(fresnelBounce * 0.35);\n" +
            "\n" +
            "    // Inner optical depth shadow near the lower edge\n" +
            "    float bottomShade = smoothstep(0.35, 1.0, (fragCoord.y / max(resolution.y, 1.0))) * 0.14;\n" +
            "    half3 finalRgb = clamp(baseCol * half(1.0 - bottomShade) + specColor, half3(0.0), half3(1.0));\n" +
            "    half outA = half(clamp(frostAlpha, 0.0, 1.0) * aa);\n" +
            "    return half4(finalRgb * outA, outA);\n" +
            "}\n";

    private static volatile boolean agslSupported = Build.VERSION.SDK_INT >= 33;

    /** True when Android 13+ AGSL RuntimeShader liquid glass is available and verified. */
    public static boolean supportsAgsl() {
        return agslSupported && Build.VERSION.SDK_INT >= 33;
    }

    /** Optional hardware RenderEffect blur for floating views on Android 12+ (API 31+). */
    public static void applyBlurEffect(View view, float radiusPx) {
        if (view == null || Build.VERSION.SDK_INT < 31) return;
        try {
            if (radiusPx <= 0.5f) {
                view.setRenderEffect(null);
            } else {
                view.setRenderEffect(RenderEffect.createBlurEffect(radiusPx, radiusPx, Shader.TileMode.CLAMP));
            }
        } catch (Throwable ignored) {
        }
    }

    /** Shared optical vibrancy color filter (1.22x saturation, +4% lift) for legacy API 23-32 glass panes. */
    private static ColorMatrixColorFilter vibrancyFilter;

    public static ColorMatrixColorFilter vibrancyFilter() {
        if (vibrancyFilter == null) {
            ColorMatrix sat = new ColorMatrix();
            sat.setSaturation(1.24f);
            ColorMatrix lift = new ColorMatrix(new float[]{
                    1.05f, 0f, 0f, 0f, 5f,
                    0f, 1.05f, 0f, 0f, 6f,
                    0f, 0f, 1.07f, 0f, 8f,
                    0f, 0f, 0f, 1f, 0f
            });
            sat.postConcat(lift);
            vibrancyFilter = new ColorMatrixColorFilter(sat);
        }
        return vibrancyFilter;
    }

    /**
     * Per-drawable AGSL lens holder. Allocated once per Glass drawable on API 33+, updated with
     * zero allocations on draw when bounds or backdrop matrix change.
     */
    public static final class Lens {
        private Object runtimeShader; // android.graphics.RuntimeShader on API 33+
        private final Paint shaderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float lastW = -1f, lastH = -1f, lastRadius = -1f;
        private boolean failed = false;

        public boolean draw(Canvas canvas, RectF rect, float radius,
                            BitmapShader backdropShader,
                            boolean control, float frostAlpha,
                            float tintR, float tintG, float tintB, float tintA) {
            if (failed || !supportsAgsl() || backdropShader == null || Build.VERSION.SDK_INT < 33) {
                return false;
            }
            try {
                RuntimeShader rs = (RuntimeShader) runtimeShader;
                if (rs == null) {
                    rs = new RuntimeShader(LIQUID_GLASS_AGSL);
                    runtimeShader = rs;
                    shaderPaint.setShader(rs);
                }
                float w = Math.max(1f, rect.width());
                float h = Math.max(1f, rect.height());
                if (w != lastW || h != lastH || radius != lastRadius) {
                    lastW = w;
                    lastH = h;
                    lastRadius = radius;
                    rs.setFloatUniform("resolution", w, h);
                    rs.setFloatUniform("radius", radius);
                    float refH = Math.min(Math.min(w, h) * 0.28f, control ? 22f : 32f);
                    rs.setFloatUniform("refractionHeight", Math.max(8f, refH));
                    rs.setFloatUniform("refractionAmount", control ? 10.5f : 14.0f);
                    rs.setFloatUniform("dispersion", control ? 2.4f : 3.2f);
                    rs.setFloatUniform("vibrancy", control ? 1.32f : 1.24f);
                }
                rs.setInputShader("backdrop", backdropShader);
                rs.setFloatUniform("tintColor", tintR, tintG, tintB, tintA);
                rs.setFloatUniform("frostAlpha", frostAlpha);

                if (rect.left != 0f || rect.top != 0f) {
                    canvas.save();
                    canvas.translate(rect.left, rect.top);
                    canvas.drawRect(0f, 0f, w, h, shaderPaint);
                    canvas.restore();
                } else {
                    canvas.drawRect(0f, 0f, w, h, shaderPaint);
                }
                return true;
            } catch (Throwable t) {
                failed = true;
                agslSupported = false;
                return false;
            }
        }
    }

    /**
     * Builds the Kyant0-inspired optical Fresnel specular rim gradient for API 23-36 fallback and
     * bevel overlays: bright top-left studio light, cool sapphire refraction midtone, subtle bottom bounce.
     */
    public static LinearGradient fresnelRimGradient(float left, float top, float right, float bottom, int accentColor) {
        int ar = Color.red(accentColor), ag = Color.green(accentColor), ab = Color.blue(accentColor);
        return new LinearGradient(
                left, top,
                left + (right - left) * 0.42f, bottom,
                new int[]{
                        Color.argb(228, 255, 255, 255),
                        Color.argb(105, Math.min(255, (218 + ar) / 2), Math.min(255, (238 + ag) / 2), Math.min(255, (255 + ab) / 2)),
                        Color.argb(32, 148, 163, 184),
                        Color.argb(118, Math.min(255, (195 + ar) / 2), Math.min(255, (226 + ag) / 2), Math.min(255, (255 + ab) / 2))
                },
                new float[]{0f, 0.24f, 0.66f, 1f},
                Shader.TileMode.CLAMP);
    }

    /**
     * Builds a subtle RGB chromatic dispersion prism gradient along the glass contour:
     * cool cyan-sapphire top-left edge transitioning to soft rose-amber bottom-right refraction.
     */
    public static LinearGradient chromaticDispersionGradient(float left, float top, float right, float bottom, int alpha) {
        int a = Math.max(0, Math.min(255, alpha));
        return new LinearGradient(
                left, top, right, bottom,
                new int[]{
                        Color.argb(a, 125, 224, 255),
                        Color.argb(Math.round(a * 0.35f), 255, 255, 255),
                        Color.argb(Math.round(a * 0.55f), 196, 181, 253),
                        Color.argb(Math.round(a * 0.85f), 255, 196, 224)
                },
                new float[]{0f, 0.34f, 0.68f, 1f},
                Shader.TileMode.CLAMP);
    }

    /**
     * Helper to update a BitmapShader matrix mapping the full-screen blurred SpatialEnvironment
     * into a host view's local coordinate space.
     */
    public static void mapBackdropMatrix(Matrix out, SpatialEnvironment env, Bitmap blurred,
                                         int locX, int locY, float scaleX, float scaleY) {
        float sx = env.getWidth() / (float) Math.max(1, blurred.getWidth());
        float sy = env.getHeight() / (float) Math.max(1, blurred.getHeight());
        out.setScale(sx / scaleX, sy / scaleY);
        out.postTranslate(-locX / scaleX, -locY / scaleY);
    }
}
