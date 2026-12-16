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
        rim.setStrokeWidth(Math.max(1.0f, UiKit.pxf(1.25f)));
        dispersionRim.setStyle(Paint.Style.STROKE);
        dispersionRim.setStrokeWidth(Math.max(0.85f, UiKit.pxf(1.0f)));
        focusedRim.setStyle(Paint.Style.STROKE);
        focusedRim.setStrokeWidth(Math.max(1.4f, UiKit.pxf(1.75f)));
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

        rim.setShader(LiquidGlassEngine.fresnelRimGradient(b.left, b.top, b.right, b.bottom, Color.rgb(198, 226, 248)));
        dispersionRim.setShader(LiquidGlassEngine.chromaticDispersionGradient(b.left, b.top, b.right, b.bottom, 42));

        // Optical top specular gloss + lower internal depth shadow (zero per-frame allocation)
        shade.setShader(new LinearGradient(0, b.top, 0, b.bottom,
                new int[]{
                        Color.argb(26, 255, 255, 255),
                        Color.argb(7, 224, 242, 254),
                        Color.TRANSPARENT,
                        Color.argb(72, 0, 0, 0)
                },
                new float[]{0f, 0.14f, 0.44f, 1f}, Shader.TileMode.CLAMP));

        // Top curved lens catchlight inside the glass pane
        innerTopSheen.setShader(new LinearGradient(b.left, b.top, b.left + w * 0.24f, b.top + Math.max(8f, h * 0.30f),
                new int[]{Color.argb(22, 255, 255, 255), Color.TRANSPARENT},
                null, Shader.TileMode.CLAMP));

        focusedShader = new LinearGradient(0, b.top, 0, b.bottom,
                new int[]{
                        Color.argb(255, 255, 255, 255),
                        Color.argb(252, 247, 250, 255),
                        Color.argb(246, 234, 240, 249)
                },
                new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP);
    }

    private Shader fillShader(String mat, boolean control) {
        String key = mat + (control ? "_c" : "_p");
        if (!key.equals(fillShaderFor) || cachedFillShader == null) {
            fillShaderFor = key;
            switch (mat) {
                case ThemeManager.MAT_METAL:
                    cachedFillShader = new LinearGradient(0, rect.top, 0, rect.bottom,
                            Color.argb(control ? 204 : 186, 54, 59, 68),
                            Color.argb(control ? 224 : 210, 18, 21, 27), Shader.TileMode.CLAMP);
                    break;
                case ThemeManager.MAT_REDCARPET:
                    cachedFillShader = new LinearGradient(0, rect.top, 0, rect.bottom,
                            Color.argb(control ? 192 : 176, 86, 10, 20),
                            Color.argb(control ? 218 : 204, 18, 2, 5), Shader.TileMode.CLAMP);
                    break;
                case ThemeManager.MAT_WOOD:
                    // Criterion smoked walnut & warm gallery charcoal glass
                    cachedFillShader = new LinearGradient(0, rect.top, 0, rect.bottom,
                            Color.argb(control ? 198 : 182, 44, 34, 26),
                            Color.argb(control ? 222 : 206, 18, 14, 11), Shader.TileMode.CLAMP);
                    break;
                case ThemeManager.MAT_VELVET:
                    cachedFillShader = new LinearGradient(0, rect.top, 0, rect.bottom,
                            Color.argb(control ? 190 : 176, 48, 8, 14),
                            Color.argb(control ? 216 : 202, 16, 3, 5), Shader.TileMode.CLAMP);
                    break;
                case ThemeManager.MAT_NEON:
                    cachedFillShader = new LinearGradient(0, rect.top, 0, rect.bottom,
                            Color.argb(control ? 186 : 168, 13, 12, 28),
                            Color.argb(control ? 216 : 200, 6, 7, 16), Shader.TileMode.CLAMP);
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
                    fill.setColor(Color.argb(control ? 118 : 142, 8, 15, 28));
                    canvas.drawRoundRect(rect, radius, radius, fill);
                    fill.setColor(Color.argb(control ? 22 : 14, 210, 236, 255));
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

    private static final int[] RIM_METAL = {0x92F8FAFC, 0x48D8BC92, 0x62CBD5E1};
    private static final int[] RIM_VELVET = {0x8EF0BD5E, 0x44B5862A, 0x5CE0B25A};
    private static final int[] RIM_REDCARPET = {0x9CFFF5C0, 0x58F7DC88, 0x4ED9464E};
    private static final int[] RIM_WOOD = {0x88F3E7D3, 0x4AC99D70, 0x5CDFC49E};
    private static final int[] RIM_NEON = {0x88FB5675, 0x4C945CF6, 0x7A38D9EE};
    private static final int[] RIM_CLEAR = {0x96FFFFFF, 0x448AD8FF, 0x56A5B4FC};
    private static final int[] RIM_BLACK = {0x66FFFFFF, 0x2EFFFFFF, 0x52FFFFFF};

    /** The rim in the material's own light: whisper-crisp architectural hairline at rest. */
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
