package com.cinetv.launcher.ui;

import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.view.View;

import com.cinetv.launcher.device.PerformanceProfile;
import com.cinetv.launcher.service.ThemeManager;

/**
 * Photorealistic Liquid Glass material rebuilt around Kyant0/AndroidLiquidGlass optical physics:
 *  - API 33+ (Medium/High tier): Real-time AGSL RuntimeShader with rounded-rect SDF lens refraction,
 *    RGB chromatic dispersion along the bezel normal, backdrop vibrancy boost, directional Fresnel
 *    rim specular, and inner depth shadow.
 *  - API 23-32 (and legacy/low-RAM TVs): Zero-allocation cached multi-layer optical glass sampling
 *    the pre-blurred environment with vibrancy boost, subtle RGB chromatic dispersion rim, directional
 *    Fresnel top specular arc, and recessed inner shadow.
 */
public final class Glass extends Drawable {

    public enum Style {
        /** Panels, cards and the search field. */
        PANEL,
        /** Buttons and pills: brighter, rounder. */
        CONTROL,
        /** A focused control: crisp photorealistic luminous platter with specular rim. */
        FOCUSED
    }

    /** The current theme's material (ThemeManager.MAT_*), set when the room changes. */
    static volatile String material = ThemeManager.MAT_CLEAR;

    /** How strongly the blurred room covers what is behind a glass panel (0-255). */
    private static final int FROST_ALPHA = 178;

    private final View host;
    private final Paint accentRim = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dispersionRim = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint innerTopSheen = new Paint(Paint.ANTI_ALIAS_FLAG);
    private String rimFor;
    private String fillShaderFor;
    private Shader cachedFillShader;
    private int lastLocX = Integer.MIN_VALUE, lastLocY = Integer.MIN_VALUE;
    private float lastScaleX = -1f, lastScaleY = -1f;
    private final float radius;
    private Style style;
    private final boolean frosted;
    private final boolean lowTier;
    private final LiquidGlassEngine.Lens agslLens;

    private final Paint blurPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rim = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shade = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint focusedRim = new Paint(Paint.ANTI_ALIAS_FLAG);
    private Shader focusedShader;
    private final Matrix matrix = new Matrix();
    private final RectF rect = new RectF();
    private final RectF innerRect = new RectF();
    private final int[] loc = new int[2];
    private Bitmap shaderSource;
    private BitmapShader shader;

    public Glass(View host, float radiusPx, Style style) {
        this.host = host;
        this.radius = radiusPx;
        this.style = style;
        this.frosted = PerformanceProfile.frostedGlass(host.getContext());
        this.lowTier = PerformanceProfile.tier(host.getContext()) == PerformanceProfile.Tier.LOW;
        this.agslLens = (!lowTier && frosted && LiquidGlassEngine.supportsAgsl()) ? new LiquidGlassEngine.Lens() : null;

        blurPaint.setColorFilter(LiquidGlassEngine.vibrancyFilter());
        rim.setStyle(Paint.Style.STROKE);
        rim.setStrokeWidth(Math.max(1.25f, UiKit.pxf(1.85f)));
        dispersionRim.setStyle(Paint.Style.STROKE);
        dispersionRim.setStrokeWidth(Math.max(1.0f, UiKit.pxf(1.25f)));
        focusedRim.setStyle(Paint.Style.STROKE);
        focusedRim.setStrokeWidth(Math.max(1.75f, UiKit.pxf(2.4f)));
        focusedRim.setColor(Color.WHITE);
    }

    public static Glass panel(View host, float radiusDesignPx) {
        return new Glass(host, UiKit.pxf(radiusDesignPx), Style.PANEL);
    }

    public void setStyle(Style s) {
        if (style != s) {
            style = s;
            invalidateSelf();
        }
    }

    @Override
    protected void onBoundsChange(Rect b) {
        rect.set(b);
        rimFor = null;
        fillShaderFor = null;
        cachedFillShader = null;
        float w = Math.max(1, b.width());
        float h = Math.max(1, b.height());

        rim.setShader(LiquidGlassEngine.fresnelRimGradient(b.left, b.top, b.right, b.bottom, Color.rgb(186, 230, 253)));
        dispersionRim.setShader(LiquidGlassEngine.chromaticDispersionGradient(b.left, b.top, b.right, b.bottom, 76));

        // Optical top specular gloss + lower internal depth shadow (zero per-frame allocation)
        shade.setShader(new LinearGradient(0, b.top, 0, b.bottom,
                new int[]{
                        Color.argb(38, 255, 255, 255),
                        Color.argb(10, 224, 242, 254),
                        Color.TRANSPARENT,
                        Color.argb(66, 0, 0, 0)
                },
                new float[]{0f, 0.14f, 0.44f, 1f}, Shader.TileMode.CLAMP));

        // Top curved lens catchlight inside the glass pane
        innerTopSheen.setShader(new LinearGradient(b.left, b.top, b.left + w * 0.25f, b.top + Math.max(8f, h * 0.34f),
                new int[]{Color.argb(34, 255, 255, 255), Color.TRANSPARENT},
                null, Shader.TileMode.CLAMP));

        focusedShader = new LinearGradient(0, b.top, 0, b.bottom,
                new int[]{
                        Color.argb(254, 255, 255, 255),
                        Color.argb(248, 244, 248, 255),
                        Color.argb(240, 226, 234, 246)
                },
                new float[]{0f, 0.52f, 1f}, Shader.TileMode.CLAMP);
    }

    private Shader fillShader(String mat, boolean control) {
        String key = mat + (control ? "_c" : "_p");
        if (!key.equals(fillShaderFor) || cachedFillShader == null) {
            fillShaderFor = key;
            switch (mat) {
                case ThemeManager.MAT_METAL:
                    cachedFillShader = new LinearGradient(0, rect.top, 0, rect.bottom,
                            Color.argb(control ? 214 : 186, 76, 82, 92),
                            Color.argb(control ? 228 : 208, 26, 29, 36), Shader.TileMode.CLAMP);
                    break;
                case ThemeManager.MAT_REDCARPET:
                    cachedFillShader = new LinearGradient(0, rect.top, 0, rect.bottom,
                            Color.argb(control ? 196 : 172, 118, 12, 24),
                            Color.argb(control ? 216 : 196, 22, 2, 6), Shader.TileMode.CLAMP);
                    break;
                case ThemeManager.MAT_WOOD:
                    // Criterion smoked walnut & warm gallery charcoal glass
                    cachedFillShader = new LinearGradient(0, rect.top, 0, rect.bottom,
                            Color.argb(control ? 206 : 184, 54, 42, 31),
                            Color.argb(control ? 222 : 202, 24, 18, 14), Shader.TileMode.CLAMP);
                    break;
                case ThemeManager.MAT_VELVET:
                    cachedFillShader = new LinearGradient(0, rect.top, 0, rect.bottom,
                            Color.argb(control ? 196 : 174, 62, 10, 16),
                            Color.argb(control ? 214 : 194, 22, 4, 7), Shader.TileMode.CLAMP);
                    break;
                case ThemeManager.MAT_NEON:
                    cachedFillShader = new LinearGradient(0, rect.top, 0, rect.bottom,
                            Color.argb(control ? 188 : 164, 16, 12, 34),
                            Color.argb(control ? 212 : 192, 7, 8, 19), Shader.TileMode.CLAMP);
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
        if (style == Style.FOCUSED) {
            fill.setShader(focusedShader);
            fill.setColor(Color.WHITE);
            canvas.drawRoundRect(rect, radius, radius, fill);
            fill.setShader(null);
            float fi = focusedRim.getStrokeWidth() * 0.5f;
            canvas.drawRoundRect(rect.left + fi, rect.top + fi, rect.right - fi, rect.bottom - fi, radius, radius, focusedRim);
            return;
        }

        String mat = material;
        boolean control = style == Style.CONTROL;
        SpatialEnvironment env = SpatialEnvironment.current();
        boolean allowBlur = env != null && frosted && !lowTier;
        Bitmap blurred = allowBlur ? env.blurred() : null;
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

            // Use real Kyant0 AGSL Liquid Glass lens refraction + RGB chromatic dispersion on API 33+
            // for standard glass & clear materials (non-opaque themes).
            boolean glassSurface = ThemeManager.MAT_GLASS.equals(mat) || ThemeManager.MAT_CLEAR.equals(mat);
            if (agslLens != null && glassSurface && shader != null) {
                boolean clear = ThemeManager.MAT_CLEAR.equals(mat);
                float tR = clear ? 0.86f : 0.14f;
                float tG = clear ? 0.94f : 0.16f;
                float tB = clear ? 1.00f : 0.22f;
                float tA = clear ? (control ? 0.18f : 0.10f) : (control ? 0.24f : 0.34f);
                float frost = clear ? (control ? 0.74f : 0.64f) : (control ? 0.86f : 0.82f);
                renderedAgsl = agslLens.draw(canvas, rect, radius, shader, control, frost, tR, tG, tB, tA);
            }

            if (!renderedAgsl) {
                blurPaint.setAlpha(ThemeManager.MAT_CLEAR.equals(mat) ? 148 : FROST_ALPHA);
                canvas.drawRoundRect(rect, radius, radius, blurPaint);
            }
        }

        float inset = rim.getStrokeWidth() * 0.5f;
        if (!renderedAgsl) {
            int tint = control ? 44 : 28;
            switch (mat) {
                case ThemeManager.MAT_CLEAR:
                    fill.setColor(Color.argb(control ? 36 : 20, 220, 240, 255));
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
                    fill.setColor(Color.rgb(16, 16, 20));
                    canvas.drawRoundRect(rect, radius, radius, fill);
                    break;
                default:
                    fill.setColor(blurred != null
                            ? Color.argb(tint, 255, 255, 255)
                            : Color.argb(control ? 84 : 162, 24, 28, 38));
                    canvas.drawRoundRect(rect, radius, radius, fill);
                    if (blurred != null) {
                        fill.setColor(Color.argb(control ? 44 : 64, 6, 10, 18));
                        canvas.drawRoundRect(rect, radius, radius, fill);
                    }
                    break;
            }
            // Curved optical lens top sheen + internal depth shadow
            canvas.drawRoundRect(rect, radius, radius, shade);
            if (!ThemeManager.MAT_BLACK.equals(mat)) {
                canvas.drawRoundRect(rect, radius, radius, innerTopSheen);
            }
        }

        // Optical chromatic dispersion micro-rim on non-black glass materials (zero allocations)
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

    private static final int[] RIM_METAL = {0xF2F8FAFC, 0x84D6B88C, 0xCCCBD5E1};
    private static final int[] RIM_VELVET = {0xE8F2BA49, 0x84B5862A, 0xD2E0B25A};
    private static final int[] RIM_REDCARPET = {0xFAFFF5C0, 0xE8FFE082, 0xC8D9464E};
    private static final int[] RIM_WOOD = {0xE2F3E7D3, 0x8AC89B6E, 0xC4DFC49E};
    private static final int[] RIM_NEON = {0xECF43F5E, 0xB8945CF6, 0xEC22D3EE};
    private static final int[] RIM_CLEAR = {0xEEFFFFFF, 0x807DD3FC, 0xCCA5B4FC};
    private static final int[] RIM_BLACK = {0x96FFFFFF, 0x52FFFFFF, 0x96FFFFFF};

    /** The rim in the material's own light: chrome, gold braid, brass, neon tube, or optical Fresnel glass. */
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
        accentRim.setStrokeWidth(Math.max(1.5f, UiKit.pxf(rimWidth(mat))));
        accentRim.setShader(new LinearGradient(rect.left, rect.top, rect.right, rect.bottom, colors, null, Shader.TileMode.CLAMP));
        return accentRim;
    }

    private static float rimWidth(String mat) {
        if (ThemeManager.MAT_NEON.equals(mat)) return 2.6f;
        if (ThemeManager.MAT_REDCARPET.equals(mat)) return 2.2f;
        return 1.85f;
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
