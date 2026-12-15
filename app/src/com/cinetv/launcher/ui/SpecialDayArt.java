package com.cinetv.launcher.ui;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;

import com.cinetv.launcher.service.SpecialDay;

/**
 * Photorealistic vector artwork for {@link SpecialDay} emblems:
 * a waving satin-silk Turkish flag with drapery lighting over the crescent and star,
 * a folded black grosgrain/satin mourning ribbon with overlap cast shadow and woven edge trim,
 * a brushed-gold crescent & star, a faceted ruby heart, and a frosted ice crystal snowflake.
 *
 * <p>No emoji are used (many TVs lack colour emoji fonts). All shaders and paths inside
 * {@link #drawable(SpecialDay.Icon, int)} are cached per bounds so drawing allocates nothing per frame.
 */
public final class SpecialDayArt {
    private SpecialDayArt() {}

    /** A zero-allocation drawable that paints the photorealistic emblem into its bounds. */
    public static Drawable drawable(final SpecialDay.Icon icon, final int accent) {
        return new EmblemDrawable(icon, accent);
    }

    /** Width : height of the icon, so a view can be sized cleanly to it. */
    public static float aspect(SpecialDay.Icon icon) {
        return icon == SpecialDay.Icon.FLAG ? 1.5f : 1f;
    }

    /** Direct draw helper for custom views; prefers {@link #drawable} when rendering repeatedly. */
    public static void draw(Canvas c, Paint p, SpecialDay.Icon icon, int accent, RectF b) {
        if (b == null || b.width() <= 1f || b.height() <= 1f) return;
        EmblemDrawable d = new EmblemDrawable(icon, accent);
        d.setBounds(Math.round(b.left), Math.round(b.top), Math.round(b.right), Math.round(b.bottom));
        d.draw(c);
    }

    private static final class EmblemDrawable extends Drawable {
        private final SpecialDay.Icon icon;
        private final int accent;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
        private final Paint shadePaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
        private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF boundsF = new RectF();
        private final RectF workRect = new RectF();
        private final Path primaryPath = new Path();
        private final Path secondaryPath = new Path();
        private final Path tertiaryPath = new Path();
        private final Path quaternaryPath = new Path();

        private int cachedW = -1, cachedH = -1;
        private Shader primaryShader, overlayShader, glossShader, rimShader, shadowShader;
        private float cachedL, cachedT, cachedWDraw, cachedHDraw, cachedR;
        private int alpha = 255;

        EmblemDrawable(SpecialDay.Icon icon, int accent) {
            this.icon = icon;
            this.accent = accent;
            strokePaint.setStyle(Paint.Style.STROKE);
            strokePaint.setStrokeCap(Paint.Cap.ROUND);
            strokePaint.setStrokeJoin(Paint.Join.ROUND);
        }

        @Override
        protected void onBoundsChange(Rect bounds) {
            super.onBoundsChange(bounds);
            rebuild(bounds);
        }

        private void rebuild(Rect b) {
            int w = b.width(), h = b.height();
            if (w <= 0 || h <= 0) return;
            cachedW = w;
            cachedH = h;
            boundsF.set(b);
            primaryPath.reset();
            secondaryPath.reset();
            tertiaryPath.reset();
            quaternaryPath.reset();
            primaryShader = overlayShader = glossShader = rimShader = shadowShader = null;

            switch (icon) {
                case FLAG: buildFlag(); break;
                case RIBBON: buildRibbon(); break;
                case CRESCENT: buildCrescent(); break;
                case HEART: buildHeart(); break;
                case SNOW: buildSnow(); break;
                default: break;
            }
        }

        private void buildFlag() {
            float fh = Math.min(boundsF.height() * 0.92f, boundsF.width() * 0.94f / 1.5f);
            float fw = fh * 1.5f;
            float l = boundsF.centerX() - fw * 0.5f;
            float t = boundsF.centerY() - fh * 0.5f;
            cachedL = l;
            cachedT = t;
            cachedWDraw = fw;
            cachedHDraw = fh;
            cachedR = fh * 0.085f;

            // Gentle waving silk banner silhouette (subtle S-wave along top and bottom hems)
            float amp = fh * 0.038f;
            primaryPath.moveTo(l, t + amp * 0.35f);
            primaryPath.cubicTo(
                    l + fw * 0.30f, t - amp * 1.15f,
                    l + fw * 0.68f, t + amp * 1.35f,
                    l + fw, t - amp * 0.35f);
            primaryPath.lineTo(l + fw, t + fh - amp * 0.35f);
            primaryPath.cubicTo(
                    l + fw * 0.68f, t + fh + amp * 1.35f,
                    l + fw * 0.30f, t + fh - amp * 1.15f,
                    l, t + fh + amp * 0.35f);
            primaryPath.close();

            // Rich satin crimson fabric base gradient
            primaryShader = new LinearGradient(l, t, l + fw, t + fh,
                    new int[]{0xFFDF0B18, 0xFFE81421, 0xFFBD0814, 0xFF8E050D},
                    new float[]{0f, 0.36f, 0.72f, 1f},
                    Shader.TileMode.CLAMP);

            // Official Turkish crescent (outer disc minus offset inner disc, optically shifted with wave)
            float cy = t + fh * 0.50f;
            secondaryPath.addCircle(l + fh * 0.50f, cy - amp * 0.12f, fh * 0.252f, Path.Direction.CW);
            Path cut = new Path();
            cut.addCircle(l + fh * 0.5625f, cy - amp * 0.12f, fh * 0.201f, Path.Direction.CW);
            secondaryPath.op(cut, Path.Op.DIFFERENCE);

            // Five-pointed star aligned to official proportions
            buildStar(tertiaryPath, l + fh * 0.818f, cy + amp * 0.16f, fh * 0.126f, fh * 0.050f);

            // Multi-crest horizontal silk drapery fold lighting composited OVER cloth & emblem
            overlayShader = new LinearGradient(l, t, l + fw, t + fh * 0.18f,
                    new int[]{
                            Color.argb(68, 18, 0, 2),       // hoist seam shadow
                            Color.argb(76, 255, 255, 255),  // first satin wave crest
                            Color.argb(66, 28, 0, 4),       // deep central fabric valley
                            Color.argb(86, 255, 245, 245),  // bright sunlit second wave crest
                            Color.argb(74, 24, 0, 3),       // trailing trough
                            Color.argb(46, 255, 255, 255),  // fly edge catchlight
                            Color.argb(58, 12, 0, 2)        // hem falloff
                    },
                    new float[]{0f, 0.19f, 0.42f, 0.63f, 0.80f, 0.92f, 1f},
                    Shader.TileMode.CLAMP);

            // Subtle top-to-bottom theatrical softbox sheen & hem weight
            glossShader = new LinearGradient(l, t, l, t + fh,
                    new int[]{
                            Color.argb(46, 255, 255, 255),
                            Color.TRANSPARENT,
                            Color.TRANSPARENT,
                            Color.argb(64, 0, 0, 0)
                    },
                    new float[]{0f, 0.22f, 0.72f, 1f},
                    Shader.TileMode.CLAMP);
        }

        private void buildRibbon() {
            float s = Math.min(boundsF.width(), boundsF.height()) * 0.92f;
            float cx = boundsF.centerX();
            float top = boundsF.centerY() - s * 0.50f;
            cachedL = cx - s * 0.5f;
            cachedT = top;
            cachedWDraw = s;
            cachedHDraw = s;
            float w = s * 0.165f;
            cachedR = w;

            // Back diagonal tail (top-right down to bottom-left)
            primaryPath.moveTo(cx + s * 0.13f, top + s * 0.43f);
            primaryPath.lineTo(cx - s * 0.29f, top + s * 0.96f);
            primaryPath.lineTo(cx - s * 0.12f, top + s * 0.89f);
            primaryPath.lineTo(cx + s * 0.25f, top + s * 0.49f);
            primaryPath.close();

            // Upper curved satin loop (sculpted lapel ribbon fold)
            secondaryPath.moveTo(cx - s * 0.04f, top + s * 0.56f);
            secondaryPath.cubicTo(
                    cx - s * 0.45f, top + s * 0.10f,
                    cx - s * 0.21f, top - s * 0.02f,
                    cx, top + s * 0.08f);
            secondaryPath.cubicTo(
                    cx + s * 0.21f, top - s * 0.02f,
                    cx + s * 0.45f, top + s * 0.10f,
                    cx + s * 0.05f, top + s * 0.55f);

            // Front crossing tail (top-left down to bottom-right, crossing OVER the back tail)
            tertiaryPath.moveTo(cx - s * 0.13f, top + s * 0.43f);
            tertiaryPath.lineTo(cx + s * 0.29f, top + s * 0.96f);
            tertiaryPath.lineTo(cx + s * 0.12f, top + s * 0.89f);
            tertiaryPath.lineTo(cx - s * 0.24f, top + s * 0.50f);
            tertiaryPath.close();

            // Back tail dark matte grosgrain shader
            primaryShader = new LinearGradient(cx - s * 0.30f, top + s * 0.95f, cx + s * 0.24f, top + s * 0.42f,
                    new int[]{0xFF0A0B0E, 0xFF1F232B, 0xFF08090C},
                    new float[]{0f, 0.54f, 1f},
                    Shader.TileMode.CLAMP);

            // Upper loop curved satin sheen (specular roll across the top arch)
            overlayShader = new LinearGradient(cx - s * 0.34f, top, cx + s * 0.34f, top + s * 0.54f,
                    new int[]{0xFF0D0F13, 0xFF343A46, 0xFF161920, 0xFF474E5D, 0xFF0C0E12},
                    new float[]{0f, 0.24f, 0.48f, 0.72f, 1f},
                    Shader.TileMode.CLAMP);

            // Front tail silk specular gradient
            glossShader = new LinearGradient(cx - s * 0.22f, top + s * 0.44f, cx + s * 0.28f, top + s * 0.96f,
                    new int[]{0xFF282D36, 0xFF3E4552, 0xFF15181E, 0xFF0B0C10},
                    new float[]{0f, 0.28f, 0.68f, 1f},
                    Shader.TileMode.CLAMP);

            // Crossing cast shadow under front tail
            shadowShader = new RadialGradient(cx, top + s * 0.58f, s * 0.22f,
                    new int[]{Color.argb(185, 0, 0, 0), Color.TRANSPARENT},
                    new float[]{0f, 1f},
                    Shader.TileMode.CLAMP);
        }

        private void buildCrescent() {
            float s = Math.min(boundsF.width(), boundsF.height()) * 0.46f;
            float cx = boundsF.centerX(), cy = boundsF.centerY();
            cachedL = cx;
            cachedT = cy;
            cachedR = s;

            primaryPath.addCircle(cx - s * 0.08f, cy, s * 0.84f, Path.Direction.CW);
            Path cut = new Path();
            cut.addCircle(cx + s * 0.23f, cy - s * 0.12f, s * 0.71f, Path.Direction.CW);
            primaryPath.op(cut, Path.Op.DIFFERENCE);

            buildStar(secondaryPath, cx + s * 0.48f, cy - s * 0.30f, s * 0.22f, s * 0.088f);

            int bright = Color.rgb(
                    Math.min(255, Color.red(accent) + 75),
                    Math.min(255, Color.green(accent) + 65),
                    Math.min(255, Color.blue(accent) + 55));
            int deep = Color.rgb(
                    Math.round(Color.red(accent) * 0.48f),
                    Math.round(Color.green(accent) * 0.44f),
                    Math.round(Color.blue(accent) * 0.38f));

            shadowShader = new RadialGradient(cx, cy, s * 1.08f,
                    new int[]{
                            Color.argb(82, Color.red(accent), Color.green(accent), Color.blue(accent)),
                            Color.argb(24, Color.red(accent), Color.green(accent), Color.blue(accent)),
                            Color.TRANSPARENT
                    },
                    new float[]{0f, 0.55f, 1f},
                    Shader.TileMode.CLAMP);

            primaryShader = new LinearGradient(cx - s * 0.85f, cy - s * 0.85f, cx + s * 0.65f, cy + s * 0.85f,
                    new int[]{0xFFFFF8DC, bright, accent, deep},
                    new float[]{0f, 0.28f, 0.66f, 1f},
                    Shader.TileMode.CLAMP);
        }

        private void buildHeart() {
            float s = Math.min(boundsF.width(), boundsF.height()) * 0.44f;
            float cx = boundsF.centerX(), cy = boundsF.centerY();
            cachedL = cx;
            cachedT = cy;
            cachedR = s;

            primaryPath.moveTo(cx, cy + s * 0.88f);
            primaryPath.cubicTo(cx - s * 1.32f, cy + s * 0.06f, cx - s * 0.76f, cy - s * 1.06f, cx, cy - s * 0.42f);
            primaryPath.cubicTo(cx + s * 0.76f, cy - s * 1.06f, cx + s * 1.32f, cy + s * 0.06f, cx, cy + s * 0.88f);
            primaryPath.close();

            // Specular highlight arc on upper-left lobe
            secondaryPath.moveTo(cx - s * 0.58f, cy - s * 0.26f);
            secondaryPath.cubicTo(cx - s * 0.54f, cy - s * 0.52f, cx - s * 0.28f, cy - s * 0.58f, cx - s * 0.16f, cy - s * 0.40f);

            int hi = Color.rgb(
                    Math.min(255, Color.red(accent) + 88),
                    Math.min(255, Color.green(accent) + 72),
                    Math.min(255, Color.blue(accent) + 78));
            int deep = Color.rgb(
                    Math.round(Color.red(accent) * 0.42f),
                    Math.round(Color.green(accent) * 0.22f),
                    Math.round(Color.blue(accent) * 0.30f));

            shadowShader = new RadialGradient(cx, cy + s * 0.08f, s * 1.12f,
                    new int[]{Color.argb(72, Color.red(accent), Color.green(accent), Color.blue(accent)), Color.TRANSPARENT},
                    new float[]{0f, 1f},
                    Shader.TileMode.CLAMP);

            primaryShader = new RadialGradient(cx - s * 0.32f, cy - s * 0.34f, s * 1.35f,
                    new int[]{hi, accent, deep},
                    new float[]{0f, 0.48f, 1f},
                    Shader.TileMode.CLAMP);
        }

        private void buildSnow() {
            float s = Math.min(boundsF.width(), boundsF.height()) * 0.45f;
            float cx = boundsF.centerX(), cy = boundsF.centerY();
            cachedL = cx;
            cachedT = cy;
            cachedR = s;

            // Central hexagonal ice core
            for (int i = 0; i < 6; i++) {
                double a = Math.toRadians(i * 60.0 - 90.0);
                float hx = cx + (float) Math.cos(a) * s * 0.26f;
                float hy = cy + (float) Math.sin(a) * s * 0.26f;
                if (i == 0) secondaryPath.moveTo(hx, hy); else secondaryPath.lineTo(hx, hy);
            }
            secondaryPath.close();

            shadowShader = new RadialGradient(cx, cy, s * 1.12f,
                    new int[]{
                            Color.argb(78, Color.red(accent), Color.green(accent), Color.blue(accent)),
                            Color.TRANSPARENT
                    },
                    new float[]{0f, 1f},
                    Shader.TileMode.CLAMP);

            primaryShader = new LinearGradient(cx - s, cy - s, cx + s, cy + s,
                    new int[]{0xFFFFFFFF, accent, 0xFF7DD3FC, 0xFFFFFFFF},
                    new float[]{0f, 0.35f, 0.72f, 1f},
                    Shader.TileMode.CLAMP);
        }

        private static void buildStar(Path out, float cx, float cy, float outer, float inner) {
            out.reset();
            for (int i = 0; i < 10; i++) {
                double a = Math.toRadians(i * 36.0);
                float rad = (i % 2 == 0) ? outer : inner;
                float x = cx + (float) Math.cos(a) * rad;
                float y = cy + (float) Math.sin(a) * rad;
                if (i == 0) out.moveTo(x, y); else out.lineTo(x, y);
            }
            out.close();
        }

        @Override
        public void draw(Canvas c) {
            Rect b = getBounds();
            if (b.width() <= 0 || b.height() <= 0) return;
            if (b.width() != cachedW || b.height() != cachedH) rebuild(b);

            switch (icon) {
                case FLAG: drawFlag(c); break;
                case RIBBON: drawRibbon(c); break;
                case CRESCENT: drawCrescent(c); break;
                case HEART: drawHeart(c); break;
                case SNOW: drawSnow(c); break;
                default: break;
            }
        }

        private void drawFlag(Canvas c) {
            // Soft cast shadow beneath waving flag
            c.save();
            c.translate(0f, cachedHDraw * 0.045f);
            p.setShader(null);
            p.setStyle(Paint.Style.FILL);
            p.setColor(Color.argb(Math.round(92 * (alpha / 255f)), 0, 0, 0));
            c.drawPath(primaryPath, p);
            c.restore();

            c.save();
            c.clipPath(primaryPath);

            // 1. Satin crimson silk field
            p.setStyle(Paint.Style.FILL);
            p.setShader(primaryShader);
            p.setAlpha(alpha);
            c.drawPath(primaryPath, p);

            // 2. Pure white Turkish crescent & star
            p.setShader(null);
            p.setColor(Color.argb(alpha, 252, 252, 254));
            c.drawPath(secondaryPath, p);
            c.drawPath(tertiaryPath, p);

            // 3. Multi-crest silk drapery fold lighting OVER the flag AND crescent/star
            shadePaint.setStyle(Paint.Style.FILL);
            shadePaint.setShader(overlayShader);
            shadePaint.setAlpha(alpha);
            c.drawRect(cachedL - 2f, cachedT - cachedHDraw * 0.1f,
                    cachedL + cachedWDraw + 2f, cachedT + cachedHDraw * 1.1f, shadePaint);

            // 4. Overhead specular sheen & hem weight
            shadePaint.setShader(glossShader);
            c.drawRect(cachedL - 2f, cachedT - cachedHDraw * 0.1f,
                    cachedL + cachedWDraw + 2f, cachedT + cachedHDraw * 1.1f, shadePaint);

            c.restore();

            // 5. Crisp woven satin hem catchlight
            strokePaint.setShader(null);
            strokePaint.setStrokeWidth(Math.max(1f, cachedHDraw * 0.018f));
            strokePaint.setColor(Color.argb(Math.round(88 * (alpha / 255f)), 255, 224, 224));
            c.drawPath(primaryPath, strokePaint);
        }

        private void drawRibbon(Canvas c) {
            float s = cachedWDraw;
            float strokeW = Math.max(2f, cachedR);

            // 1. Soft ground shadow behind ribbon
            c.save();
            c.translate(0f, s * 0.03f);
            p.setShader(null);
            p.setStyle(Paint.Style.FILL);
            p.setColor(Color.argb(Math.round(85 * (alpha / 255f)), 0, 0, 0));
            c.drawPath(primaryPath, p);
            c.drawPath(tertiaryPath, p);
            c.restore();

            // 2. Back tail (matte charcoal satin)
            p.setStyle(Paint.Style.FILL);
            p.setShader(primaryShader);
            p.setAlpha(alpha);
            c.drawPath(primaryPath, p);

            // Woven silver-grey selvedge trim on back tail
            strokePaint.setShader(null);
            strokePaint.setStrokeWidth(Math.max(1f, s * 0.018f));
            strokePaint.setColor(Color.argb(Math.round(105 * (alpha / 255f)), 205, 212, 222));
            c.drawPath(primaryPath, strokePaint);

            // 3. Sculpted upper satin loop with curved specular sheen
            strokePaint.setShader(overlayShader);
            strokePaint.setStrokeWidth(strokeW);
            strokePaint.setAlpha(alpha);
            c.drawPath(secondaryPath, strokePaint);

            // Thin silk highlight crest along the loop arch
            strokePaint.setShader(null);
            strokePaint.setStrokeWidth(Math.max(1f, s * 0.022f));
            strokePaint.setColor(Color.argb(Math.round(135 * (alpha / 255f)), 228, 232, 240));
            c.drawPath(secondaryPath, strokePaint);

            // 4. Occlusion cast shadow where the front tail crosses over the back tail
            p.setShader(shadowShader);
            p.setAlpha(alpha);
            c.drawCircle(boundsF.centerX(), cachedT + s * 0.58f, s * 0.21f, p);

            // 5. Front crossing tail with bright satin fold sheen
            p.setShader(glossShader);
            p.setAlpha(alpha);
            c.drawPath(tertiaryPath, p);

            // Subtle woven stitched silver-pewter edge on front tail
            strokePaint.setShader(null);
            strokePaint.setStrokeWidth(Math.max(1f, s * 0.020f));
            strokePaint.setColor(Color.argb(Math.round(150 * (alpha / 255f)), 226, 232, 240));
            c.drawPath(tertiaryPath, strokePaint);

            // Tiny metallic lapel pin specular glint at the knot
            p.setShader(null);
            p.setColor(Color.argb(Math.round(120 * (alpha / 255f)), 241, 245, 249));
            c.drawCircle(boundsF.centerX() - s * 0.01f, cachedT + s * 0.53f, Math.max(1.2f, s * 0.024f), p);
        }

        private void drawCrescent(Canvas c) {
            p.setStyle(Paint.Style.FILL);
            p.setShader(shadowShader);
            p.setAlpha(alpha);
            c.drawCircle(cachedL, cachedT, cachedR * 1.08f, p);

            p.setShader(primaryShader);
            p.setAlpha(alpha);
            c.drawPath(primaryPath, p);
            c.drawPath(secondaryPath, p);

            strokePaint.setShader(null);
            strokePaint.setStrokeWidth(Math.max(1f, cachedR * 0.035f));
            strokePaint.setColor(Color.argb(Math.round(145 * (alpha / 255f)), 255, 250, 224));
            c.drawPath(primaryPath, strokePaint);
        }

        private void drawHeart(Canvas c) {
            p.setStyle(Paint.Style.FILL);
            p.setShader(shadowShader);
            p.setAlpha(alpha);
            c.drawCircle(cachedL, cachedT + cachedR * 0.08f, cachedR * 1.10f, p);

            p.setShader(primaryShader);
            p.setAlpha(alpha);
            c.drawPath(primaryPath, p);

            // Specular crystal rim + curved upper-left highlight lens
            strokePaint.setShader(null);
            strokePaint.setStrokeWidth(Math.max(1.2f, cachedR * 0.042f));
            strokePaint.setColor(Color.argb(Math.round(135 * (alpha / 255f)), 255, 235, 240));
            c.drawPath(primaryPath, strokePaint);

            strokePaint.setStrokeWidth(Math.max(1.8f, cachedR * 0.11f));
            strokePaint.setColor(Color.argb(Math.round(160 * (alpha / 255f)), 255, 255, 255));
            c.drawPath(secondaryPath, strokePaint);
        }

        private void drawSnow(Canvas c) {
            float cx = cachedL, cy = cachedT, s = cachedR;
            p.setStyle(Paint.Style.FILL);
            p.setShader(shadowShader);
            p.setAlpha(alpha);
            c.drawCircle(cx, cy, s * 1.12f, p);

            // Ice crystal arms with brushed gradient
            strokePaint.setShader(primaryShader);
            strokePaint.setAlpha(alpha);
            strokePaint.setStrokeWidth(Math.max(1.6f, s * 0.15f));
            for (int i = 0; i < 6; i++) {
                double a = Math.toRadians(i * 60.0 - 90.0);
                float cos = (float) Math.cos(a), sin = (float) Math.sin(a);
                c.drawLine(cx, cy, cx + cos * s, cy + sin * s, strokePaint);
                float mx = cx + cos * s * 0.60f, my = cy + sin * s * 0.60f;
                for (int k = -1; k <= 1; k += 2) {
                    double b2 = a + Math.toRadians(42.0 * k);
                    c.drawLine(mx, my,
                            mx + (float) Math.cos(b2) * s * 0.30f,
                            my + (float) Math.sin(b2) * s * 0.30f, strokePaint);
                }
            }

            // Frosted central hexagon facet + inner white crystalline ridge
            p.setShader(null);
            p.setColor(Color.argb(Math.round(190 * (alpha / 255f)), 235, 248, 255));
            c.drawPath(secondaryPath, p);

            strokePaint.setShader(null);
            strokePaint.setStrokeWidth(Math.max(0.8f, s * 0.045f));
            strokePaint.setColor(Color.argb(Math.round(210 * (alpha / 255f)), 255, 255, 255));
            c.drawPath(secondaryPath, strokePaint);
        }

        @Override
        public void setAlpha(int a) {
            this.alpha = a;
            invalidateSelf();
        }

        @Override
        public void setColorFilter(ColorFilter f) {
            p.setColorFilter(f);
            shadePaint.setColorFilter(f);
            strokePaint.setColorFilter(f);
            invalidateSelf();
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }
}
