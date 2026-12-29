package com.cinetv.launcher.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.text.TextPaint;
import android.text.TextUtils;

import com.cinetv.launcher.FontManager;

import java.util.Locale;

/**
 * Bakes the textures of a physical DVD keep case (Amaray, 135 x 190 x 14 mm) once per film, so that
 * drawing a case every frame is only a few bitmap draws under a perspective matrix.
 *
 * Front: the printed insert under a clear sleeve, the moulded hinge ridges along the spine side and
 * the black plastic lip around the paper. Spine: the insert's spine print in the poster's own colour
 * with the title running top to bottom, as on a real shelf. No outlines or glow are baked in.
 */
public final class DvdCase {

    public static final float ASPECT = 135f / 190f;
    /** 14 mm on a real case; drawn a little thicker so the printed spine reads from the sofa. */
    public static final float DEPTH = 19f / 135f;
    /** Shared camera distance used by both the case projection and the curved shelf contact model. */
    public static final float PERSPECTIVE_FACTOR = 2.2f;

    static void projectPoint(float cx, float cy, float x, float y, float z,
                             float ca, float sa, float cb, float sb, float cr, float sr,
                             float perspective, float scale, float[] out) {
        float x1 = x * ca + z * sa;
        float z1 = -x * sa + z * ca;
        float y2 = y * cb - z1 * sb;
        float z2 = y * sb + z1 * cb;
        float x3 = x1 * cr - y2 * sr;
        float y3 = x1 * sr + y2 * cr;
        float factor = perspective / (perspective + z2) * scale;
        out[0] = cx + x3 * factor;
        out[1] = cy + y3 * factor;
    }

    public final Bitmap cover;
    public final Bitmap spine;
    /** Out-of-focus versions for cases far down the shelf (depth of field). */
    public final Bitmap coverSoft, spineSoft, coverBokeh, spineBokeh;
    public final int accent;
    /**
     * The focus light in the film's colour, built here (off the main thread). For posters it is the
     * neon bloom; for cases a soft back-light halo, like a lamp behind the box, with no hard edge.
     */
    public final Bitmap bloom;
    public final boolean halo;
    public final boolean hasPoster;
    /** The shared empty case shown until the film's own cover is baked. */
    boolean placeholder;

    private DvdCase(Bitmap cover, Bitmap spine, int accent, Bitmap bloom, boolean halo, boolean hasPoster, boolean buildSoft, boolean compactMemory) {
        this.cover = cover;
        this.spine = spine;
        this.accent = accent;
        this.bloom = bloom;
        this.halo = halo;
        this.hasPoster = hasPoster;
        boolean needSoftwareDofMips = buildSoft && (android.os.Build.VERSION.SDK_INT < 31 || compactMemory);
        if (needSoftwareDofMips) {
            Bitmap cs = null, ss = null, cb = null, sb = null;
            try {
                if (compactMemory) {
                    // Low-RAM TVs (e.g. 1.3-2 GB): single compact soft mip cuts DVD RAM by ~72% and bake time by ~75%
                    float compactScale = com.cinetv.launcher.device.PerformanceProfile.dofMipScaleFor(true, false);
                    cs = opticalSoftenScaled(cover, compactScale, 1, 1);
                    cb = cs;
                } else {
                    float softScale = com.cinetv.launcher.device.PerformanceProfile.dofMipScaleFor(false, false);
                    float bokehScale = com.cinetv.launcher.device.PerformanceProfile.dofMipScaleFor(false, true);
                    cs = opticalSoftenScaled(cover, softScale, 1, 1);
                    ss = (spine != null) ? opticalSoftenScaled(spine, softScale, 1, 1) : null;
                    cb = opticalSoftenScaled(cover, bokehScale, 1, 2);
                    sb = (spine != null) ? opticalSoftenScaled(spine, bokehScale, 1, 2) : null;
                }
            } catch (OutOfMemoryError oom) {
                com.cinetv.launcher.service.PosterCache.trimMemory();
                Glow.clear();
            }
            this.coverSoft = cs;
            this.spineSoft = ss;
            this.coverBokeh = cb;
            this.spineBokeh = sb;
        } else {
            this.coverSoft = null;
            this.spineSoft = null;
            this.coverBokeh = null;
            this.spineBokeh = null;
        }
    }

    /** Off the main thread: builds the textures from a poster (any size; cropped to fill). */
    public static DvdCase bake(Context ctx, Bitmap poster, String title, int year, int accent, int w, int h, int glowPad) {
        return bake(ctx, poster, title, year, accent, w, h, glowPad, true);
    }

    /** With {@code asCase} false only a borderless poster is baked (the plain poster shelf). */
    public static DvdCase bake(Context ctx, Bitmap poster, String title, int year, int accent, int w, int h, int glowPad, boolean asCase) {
        return bake(ctx, poster, null, title, year, accent, w, h, glowPad, asCase);
    }

    /** With the film's own title logo, printed down the spine like a studio release. */
    public static DvdCase bake(Context ctx, Bitmap poster, Bitmap logo, String title, int year, int accent, int w, int h, int glowPad, boolean asCase) {
        boolean gotPoster = poster != null && !poster.isRecycled();
        boolean ultraLow = ctx != null && com.cinetv.launcher.device.PerformanceProfile.ultraLowRam(ctx);
        boolean compactMemory = ultraLow || (ctx != null && com.cinetv.launcher.device.PerformanceProfile.lowMemory(ctx));
        // On ultra-low-RAM TVs skip building extra DoF soft mip copies (saves 1-4 extra ARGB_8888 bitmaps + blur CPU per case)
        boolean buildSoft = !ultraLow;
        if (!asCase) {
            return new DvdCase(bakePoster(ctx, poster, title, year, accent, w, h), null, accent,
                    glowPad > 0 ? Glow.bloom(w, h, glowPad, w * 0.085f, accent) : null, false, gotPoster, buildSoft, compactMemory);
        }
        return new DvdCase(bakeCover(ctx, poster, title, year, accent, w, h),
                bakeSpine(ctx, poster, title, logo, year, accent, Math.max(6, Math.round(w * DEPTH)), h), accent,
                glowPad > 0 ? bakeHalo(accent) : null, true, gotPoster, buildSoft, compactMemory);
    }

    /**
     * Optical linear-light DoF mip builder in full 32-bit ARGB_8888 (never 16-bit RGB_565, which
     * creates blocky 8-bit color banding) and high mip resolution so out-of-focus DVD covers stay
     * silky, crisp, and photographic from near neighbors to the shelf edges.
     */
    static Bitmap opticalSoftenScaled(Bitmap src, float scale, int blurRadius, int passes) {
        if (src == null || src.isRecycled()) return null;
        try {
            int minW = Math.min(src.getWidth(), 14);
            int minH = Math.min(src.getHeight(), 24);
            int sw = Math.max(minW, Math.round(src.getWidth() * scale));
            int sh = Math.max(minH, Math.round(src.getHeight() * scale));
            Bitmap small = (sw == src.getWidth() && sh == src.getHeight())
                    ? src.copy(Bitmap.Config.ARGB_8888, true)
                    : Bitmap.createScaledBitmap(src, sw, sh, true);
            if (small == src || !small.isMutable() || small.getConfig() != Bitmap.Config.ARGB_8888) {
                Bitmap mut = small.copy(Bitmap.Config.ARGB_8888, true);
                if (small != src) small.recycle();
                small = mut;
            }
            Blur.opticalBokeh(small, blurRadius, passes);
            return small;
        } catch (OutOfMemoryError oom) {
            return null;
        }
    }

    static Bitmap opticalSoften(Bitmap src, int down, int blurRadius, boolean compactRgb565) {
        return opticalSoftenScaled(src, 1f / Math.max(1, down), blurRadius, 2);
    }

    /** Downscales and applies optical blur (compat helper). */
    static Bitmap soften(Bitmap src, int down, int keep) {
        return opticalSoftenScaled(src, 1f / Math.max(1, down), Math.max(1, down - 1), 2);
    }

    private static android.util.LruCache<Integer, Bitmap> HALO_CACHE = buildHaloCache(2 * 1024);

    private static android.util.LruCache<Integer, Bitmap> buildHaloCache(int maxKb) {
        return new android.util.LruCache<Integer, Bitmap>(Math.max(256, maxKb)) {
            @Override
            protected int sizeOf(Integer key, Bitmap value) {
                return value == null ? 0 : Math.max(1, value.getByteCount() / 1024);
            }
        };
    }

    /** Sizes the DVD focus halo cache for the TV's RAM tier (512 KB ultra-low / 1 MB low / 2 MB normal). */
    public static synchronized void configure(Context ctx) {
        if (ctx == null) return;
        boolean ultraLow = com.cinetv.launcher.device.PerformanceProfile.ultraLowRam(ctx);
        boolean lowMem = com.cinetv.launcher.device.PerformanceProfile.lowMemory(ctx);
        int kb = com.cinetv.launcher.device.PerformanceProfile.haloCacheKbFor(ultraLow, lowMem);
        if (HALO_CACHE != null) {
            try { HALO_CACHE.evictAll(); } catch (Throwable ignored) {}
        }
        HALO_CACHE = buildHaloCache(kb);
    }

    /** A soft elliptical light in the film's colour: brightest behind the box, fading to nothing. */
    static synchronized Bitmap bakeHalo(int accent) {
        int key = accent & 0xFFF8F8F8;
        Bitmap cached = HALO_CACHE.get(key);
        if (cached != null && !cached.isRecycled()) return cached;
        int w = 128, h = 128;
        Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        float[] hsv = new float[3];
        Color.colorToHSV(accent, hsv);
        hsv[1] = Math.min(1f, hsv[1] * 1.1f);
        hsv[2] = 1f;
        int c = Color.HSVToColor(hsv);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setShader(new android.graphics.RadialGradient(w / 2f, h / 2f, w / 2f,
                new int[]{UiKit.withAlpha(c, 86), UiKit.withAlpha(c, 34), UiKit.withAlpha(c, 8), UiKit.withAlpha(c, 2), Color.TRANSPARENT},
                new float[]{0f, 0.24f, 0.50f, 0.78f, 1f}, Shader.TileMode.CLAMP));
        new Canvas(out).drawRect(0, 0, w, h, p);
        HALO_CACHE.put(key, out);
        return out;
    }

    /**
     * The case without its paper: the plastic shell under the insert, and everything over it (hinge ridges, the
     * light on the rounded edge, the sleeve's gloss, the lip's hairline). The same for every film, so baked once
     * per size: a film's cover is then just these two and its poster (identical pixels, a fraction of the work).
     */
    private static final java.util.HashMap<String, Bitmap[]> SHELLS = new java.util.HashMap<>();
    private static Bitmap PAPER_GRAIN;

    /**
     * 64x64 seamless satin offset-print paper micro-grain tile (170gsm art stock).
     * Baked once (~16 KB) and tiled over covers & spines so printed artwork feels like real paper
     * under clear polypropylene rather than a flat digital bitmap.
     */
    private static synchronized Bitmap paperGrainTile() {
        if (PAPER_GRAIN != null && !PAPER_GRAIN.isRecycled()) return PAPER_GRAIN;
        int s = 64;
        Bitmap tile = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888);
        int[] px = new int[s * s];
        java.util.Random rng = new java.util.Random(42199L);
        for (int i = 0; i < px.length; i++) {
            int n = rng.nextInt(100);
            if (n < 16) {
                // Fine microscopic cotton/wood fiber fleck (subtle light tooth)
                px[i] = Color.argb(11 + rng.nextInt(10), 255, 252, 244);
            } else if (n < 32) {
                // Micro-valley ink absorption tooth
                px[i] = Color.argb(12 + rng.nextInt(11), 12, 10, 14);
            } else {
                px[i] = Color.TRANSPARENT;
            }
        }
        tile.setPixels(px, 0, s, 0, 0, s, s);
        PAPER_GRAIN = tile;
        return tile;
    }

    private static String themeKey(Context ctx) {
        try {
            if (ctx != null) return com.cinetv.launcher.service.ThemeManager.current(ctx).id;
        } catch (Throwable ignored) {}
        return com.cinetv.launcher.service.ThemeManager.DEFAULT_THEME;
    }

    private static synchronized Bitmap[] shell(String themeId, int w, int h) {
        String tid = themeId == null ? com.cinetv.launcher.service.ThemeManager.DEFAULT_THEME : themeId;
        String key = tid + "_" + w + "x" + h;
        Bitmap[] cached = SHELLS.get(key);
        if (cached != null && !cached[0].isRecycled() && !cached[1].isRecycled()) return cached;
        float corner = w * 0.03f, lip = w * 0.016f;
        RectF insert = insert(w, h);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);

        // Bespoke physical collector's case shell material per room:
        int[] shellGrad;
        int[] bevelGrad;
        int shoulderTint;
        int foilTint = 0xFFF1F5F9;
        int insertFoilStroke = 0;
        switch (tid) {
            case "metal":
                // Anodized brushed-titanium SteelBook shell with warm champagne chamfer
                shellGrad = new int[]{0xFF3E4450, 0xFF232831, 0xFF12151B};
                bevelGrad = new int[]{0xD8F8FAFC, 0x8CD6B88C, 0xA0000000};
                shoulderTint = Color.argb(56, 226, 214, 194);
                foilTint = 0xFFE8DCC8;
                insertFoilStroke = Color.argb(108, 214, 184, 140);
                break;
            case "cinema":
                // Grand theater mahogany-burgundy collector slipcase with antique brass hairline
                shellGrad = new int[]{0xFF3A0B12, 0xFF210509, 0xFF0E0204};
                bevelGrad = new int[]{0xD2F2BA49, 0x6EB5862A, 0xB0000000};
                shoulderTint = Color.argb(46, 242, 186, 73);
                foilTint = 0xFFF7D783;
                insertFoilStroke = Color.argb(125, 242, 186, 73);
                break;
            case "closet":
                // Criterion Closet dark archival smoked-obsidian Scanavo shell with warm walnut-pewter bevel (no white halo)
                shellGrad = new int[]{0xFF282420, 0xFF181513, 0xFF0C0A09};
                bevelGrad = new int[]{0x98D6C7B2, 0x548E7E6C, 0x9C000000};
                shoulderTint = Color.argb(38, 214, 199, 178);
                foilTint = 0xFFE8DEC8;
                insertFoilStroke = Color.argb(82, 184, 166, 140);
                break;
            case "neon":
                // Rain-slicked Tokyo-Noir cyber-polycarbonate shell with dual rose/cyan edge catch
                shellGrad = new int[]{0xFF150E26, 0xFF0B0A1B, 0xFF05050F};
                bevelGrad = new int[]{0xD8F43F5E, 0x8C8B5CF6, 0xD422D3EE};
                shoulderTint = Color.argb(52, 34, 211, 238);
                foilTint = 0xFFE2F5FF;
                insertFoilStroke = Color.argb(98, 244, 63, 94);
                break;
            case "redcarpet":
                // Cannes gala crimson satin-lacquer collector box with gilded champagne bevel
                shellGrad = new int[]{0xFF520813, 0xFF31040B, 0xFF160205};
                bevelGrad = new int[]{0xE6FFF4C2, 0xA8FFE082, 0xB8000000};
                shoulderTint = Color.argb(58, 255, 224, 130);
                foilTint = 0xFFFFE598;
                insertFoilStroke = Color.argb(148, 255, 224, 130);
                break;
            default:
                // Liquid Glass: translucent sapphire-crystal acrylic keep case with glacial ice bevel
                shellGrad = new int[]{0xFF172D4B, 0xFF0D1D34, 0xFF060E1D};
                bevelGrad = new int[]{0xE0FFFFFF, 0x8C7DD3FC, 0x98050D1A};
                shoulderTint = Color.argb(66, 186, 230, 253);
                foilTint = 0xFFE0F2FE;
                insertFoilStroke = Color.argb(115, 125, 211, 252);
                break;
        }

        Bitmap under = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(under);
        p.setShader(new LinearGradient(0, 0, w, h, shellGrad, new float[]{0f, 0.44f, 1f}, Shader.TileMode.CLAMP));
        c.drawRoundRect(new RectF(0, 0, w, h), corner, corner, p);
        p.setShader(null);

        // Brushed horizontal grain on metallic SteelBook lip
        if ("metal".equals(tid)) {
            Paint grain = new Paint();
            grain.setStrokeWidth(1f);
            for (int y = 2; y < h; y += 3) {
                grain.setColor((y % 6 == 0) ? Color.argb(16, 255, 255, 255) : Color.argb(14, 0, 0, 0));
                c.drawLine(0, y, w, y, grain);
            }
        }

        // Outer Fresnel chamfer highlight along the molded case perimeter
        Paint outerBevel = new Paint(Paint.ANTI_ALIAS_FLAG);
        outerBevel.setStyle(Paint.Style.STROKE);
        outerBevel.setStrokeWidth(Math.max(1.3f, w * 0.0052f));
        outerBevel.setShader(new LinearGradient(0, 0, w, h, bevelGrad, new float[]{0f, 0.48f, 1f}, Shader.TileMode.CLAMP));
        c.drawRoundRect(new RectF(0.8f, 0.8f, w - 0.8f, h - 0.8f), corner, corner, outerBevel);

        // Moulded latch tabs & opening thumb-catch notch on right edge
        Paint latchP = new Paint(Paint.ANTI_ALIAS_FLAG);
        float notchY0 = h * 0.44f, notchY1 = h * 0.56f;
        latchP.setColor(Color.argb(155, 0, 0, 0));
        c.drawRoundRect(new RectF(w - lip * 1.65f, notchY0, w - lip * 0.2f, notchY1), lip * 0.4f, lip * 0.4f, latchP);
        latchP.setColor(Color.argb(72, Color.red(foilTint), Color.green(foilTint), Color.blue(foilTint)));
        c.drawLine(w - lip * 1.65f, notchY0, w - lip * 0.2f, notchY0, latchP);
        latchP.setColor(Color.argb(115, 0, 0, 0));
        c.drawRect(w - lip * 1.15f, h * 0.20f, w - lip * 0.35f, h * 0.23f, latchP);
        c.drawRect(w - lip * 1.15f, h * 0.77f, w - lip * 0.35f, h * 0.80f, latchP);

        Bitmap over = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        c = new Canvas(over);
        // Hinge ridges along the spine side
        float hinge = w * 0.060f;
        p.setShader(new LinearGradient(0, 0, hinge, 0,
                new int[]{Color.argb(148, 0, 0, 0), Color.argb(54, 0, 0, 0), Color.argb(84, 0, 0, 0), Color.TRANSPARENT},
                new float[]{0f, 0.55f, 0.88f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(insert.left, insert.top, insert.left + hinge, insert.bottom, p);
        p.setShader(null);
        float[] ridges = {0.34f, 0.68f, 0.96f};
        for (float r : ridges) {
            float x = insert.left + hinge * r;
            p.setColor(Color.argb(80, Color.red(foilTint), Color.green(foilTint), Color.blue(foilTint)));
            c.drawRect(x, insert.top, x + Math.max(1f, w * 0.0042f), insert.bottom, p);
            p.setColor(Color.argb(105, 0, 0, 0));
            c.drawRect(x + Math.max(1f, w * 0.0042f), insert.top, x + Math.max(2.2f, w * 0.0095f), insert.bottom, p);
        }

        // Rounded shoulder Fresnel specular strip tinted to the room's key light
        p.setShader(new LinearGradient(0, 0, w * 0.042f, 0,
                new int[]{Color.argb(112, 255, 255, 255), shoulderTint, Color.TRANSPARENT},
                new float[]{0f, 0.36f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w * 0.042f, h, p);
        p.setShader(null);

        // Clear polypropylene sleeve studio softbox glare (matte-calibrated for Film Closet)
        int glossPeak = "closet".equals(tid) ? 14 : ("glass".equals(tid) ? 34 : 24);
        p.setShader(new LinearGradient(0, 0, w * 0.92f, h * 0.68f,
                new int[]{Color.TRANSPARENT, Color.argb(glossPeak, 255, 255, 255),
                        Color.argb(glossPeak / 2, Color.red(foilTint), Color.green(foilTint), Color.blue(foilTint)),
                        Color.TRANSPARENT},
                new float[]{0.20f, 0.38f, 0.50f, 0.64f}, Shader.TileMode.CLAMP));
        c.drawRoundRect(insert, corner * 0.4f, corner * 0.4f, p);
        p.setShader(new LinearGradient(0, 0, 0, h * 0.30f, Color.argb(glossPeak - 4, 255, 255, 255), Color.TRANSPARENT, Shader.TileMode.CLAMP));
        c.drawRoundRect(insert, corner * 0.4f, corner * 0.4f, p);
        p.setShader(new LinearGradient(0, h * 0.78f, 0, h, Color.TRANSPARENT, Color.argb(52, 0, 0, 0), Shader.TileMode.CLAMP));
        c.drawRoundRect(insert, corner * 0.4f, corner * 0.4f, p);

        // Subtle polypropylene heat-pull tension ripples beside the hinge crease
        float waveX0 = insert.left + hinge * 1.05f;
        float waveX1 = insert.left + hinge * 2.55f;
        p.setShader(new LinearGradient(waveX0, 0, waveX1, 0,
                new int[]{Color.TRANSPARENT, Color.argb(Math.max(8, glossPeak / 2), 255, 255, 255),
                        Color.argb(12, 0, 0, 0), Color.argb(Math.max(6, glossPeak / 3), 255, 255, 255), Color.TRANSPARENT},
                new float[]{0f, 0.28f, 0.52f, 0.74f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(waveX0, insert.top, waveX1, insert.bottom, p);

        // Recessed sleeve-to-paper edge ambient occlusion along right & top/bottom margins
        p.setShader(new LinearGradient(insert.right - w * 0.032f, 0, insert.right, 0,
                Color.TRANSPARENT, Color.argb(54, 0, 0, 0), Shader.TileMode.CLAMP));
        c.drawRect(insert.right - w * 0.032f, insert.top, insert.right, insert.bottom, p);
        p.setShader(new LinearGradient(0, insert.top, 0, insert.top + h * 0.022f,
                Color.argb(46, 0, 0, 0), Color.TRANSPARENT, Shader.TileMode.CLAMP));
        c.drawRect(insert.left, insert.top, insert.right, insert.top + h * 0.022f, p);

        // Micro specular pin-highlights on the molded upper-left & upper-right plastic corners
        p.setShader(new android.graphics.RadialGradient(corner * 1.1f, corner * 1.1f, corner * 2.2f,
                new int[]{Color.argb(125, 255, 255, 255), Color.TRANSPARENT}, null, Shader.TileMode.CLAMP));
        c.drawCircle(corner * 1.1f, corner * 1.1f, corner * 2.2f, p);
        p.setShader(new android.graphics.RadialGradient(w - corner * 1.1f, corner * 1.1f, corner * 1.8f,
                new int[]{Color.argb(85, Color.red(foilTint), Color.green(foilTint), Color.blue(foilTint)), Color.TRANSPARENT}, null, Shader.TileMode.CLAMP));
        c.drawCircle(w - corner * 1.1f, corner * 1.1f, corner * 1.8f, p);
        p.setShader(null);

        // Ultrasonic heat-welded Mylar seams along top and bottom edges of clear sleeve
        float seamTop = insert.top - lip * 0.28f;
        float seamBot = insert.bottom + lip * 0.28f;
        Paint seamP = new Paint(Paint.ANTI_ALIAS_FLAG);
        seamP.setStrokeWidth(Math.max(1f, w * 0.003f));
        seamP.setColor(Color.argb(76, Color.red(foilTint), Color.green(foilTint), Color.blue(foilTint)));
        c.drawLine(insert.left, seamTop, insert.right, seamTop, seamP);
        c.drawLine(insert.left, seamBot, insert.right, seamBot, seamP);
        seamP.setColor(Color.argb(88, 0, 0, 0));
        c.drawLine(insert.left, seamTop + 1.2f, insert.right, seamTop + 1.2f, seamP);
        c.drawLine(insert.left, seamBot + 1.2f, insert.right, seamBot + 1.2f, seamP);

        // Embossed metallic "DVD VIDEO" emblem in the plastic header
        float logoScale = w / 260f;
        drawDvdVideoLogo(c, w - insert.right * 0.14f - 24f * logoScale, insert.top * 0.52f, logoScale * 0.65f, 215, foilTint);

        // Recessed insert depth hairline
        Paint inner = new Paint(Paint.ANTI_ALIAS_FLAG);
        inner.setStyle(Paint.Style.STROKE);
        inner.setStrokeWidth(Math.max(1.2f, w * 0.0065f));
        inner.setColor(Color.argb(96, 0, 0, 0));
        c.drawRoundRect(insert, corner * 0.4f, corner * 0.4f, inner);

        // Room-matched collector's hairline rim around the insert edge
        Paint paperCut = new Paint(Paint.ANTI_ALIAS_FLAG);
        paperCut.setStyle(Paint.Style.STROKE);
        paperCut.setStrokeWidth(Math.max(0.95f, w * 0.0032f));
        paperCut.setColor(insertFoilStroke != 0 ? insertFoilStroke : Color.argb(68, 255, 255, 255));
        c.drawRoundRect(insert, corner * 0.4f, corner * 0.4f, paperCut);

        // Keep only the active theme's shell pair in RAM so switching themes never accumulates old shell bitmaps
        if (SHELLS.size() >= 2) {
            SHELLS.clear();
        }
        cached = new Bitmap[]{under, over};
        SHELLS.put(key, cached);
        return cached;
    }

    private static RectF insert(int w, int h) {
        float lip = w * 0.016f;
        return new RectF(lip * 0.6f, lip, w - lip, h - lip);
    }

    static Bitmap bakeCover(Context ctx, Bitmap poster, String title, int year, int accent, int w, int h) {
        Bitmap[] shell = shell(themeKey(ctx), w, h);
        boolean rgb565 = ctx != null && (com.cinetv.launcher.device.PerformanceProfile.ultraLowRam(ctx)
                || com.cinetv.launcher.device.PerformanceProfile.lowMemory(ctx));
        Bitmap out;
        Canvas c;
        if (rgb565) {
            out = Bitmap.createBitmap(w, h, Bitmap.Config.RGB_565);
            c = new Canvas(out);
            Paint sp = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
            c.drawBitmap(shell[0], 0, 0, sp);
        } else {
            try {
                out = shell[0].copy(Bitmap.Config.ARGB_8888, true);
            } catch (OutOfMemoryError oom) {
                com.cinetv.launcher.service.PosterCache.trimMemory();
                out = Bitmap.createBitmap(w, h, Bitmap.Config.RGB_565);
            }
            c = new Canvas(out);
            if (out.getConfig() == Bitmap.Config.RGB_565) {
                Paint sp = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
                c.drawBitmap(shell[0], 0, 0, sp);
            }
        }
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
        float corner = w * 0.03f;
        RectF insert = insert(w, h);
        if (poster != null && !poster.isRecycled()) {
            BitmapShader bs = new BitmapShader(poster, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            float s = Math.max(insert.width() / poster.getWidth(), insert.height() / poster.getHeight());
            Matrix m = new Matrix();
            m.setScale(s, s);
            m.postTranslate(insert.left + (insert.width() - poster.getWidth() * s) / 2f,
                    insert.top + (insert.height() - poster.getHeight() * s) / 2f);
            bs.setLocalMatrix(m);
            p.setShader(bs);
            c.drawRoundRect(insert, corner * 0.4f, corner * 0.4f, p);
            p.setShader(null);
        } else if (title != null && !title.isEmpty()) {
            drawFallbackInsert(ctx, c, insert, corner * 0.4f, title, year, accent);
        }
        // Offset-printed satin 170gsm paper micro-fiber grain & soft trimmed paper-edge thickness
        Bitmap grain = paperGrainTile();
        if (grain != null && !grain.isRecycled()) {
            Paint gp = new Paint(Paint.FILTER_BITMAP_FLAG);
            gp.setShader(new BitmapShader(grain, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT));
            c.drawRoundRect(insert, corner * 0.4f, corner * 0.4f, gp);
        }
        // Crisp 1px trimmed white paper stock cut-edge catching ambient room light along right & bottom of insert
        Paint cutEdge = new Paint(Paint.ANTI_ALIAS_FLAG);
        cutEdge.setStrokeWidth(Math.max(0.8f, w * 0.0022f));
        cutEdge.setColor(Color.argb(64, 248, 244, 236));
        c.drawLine(insert.right - 0.6f, insert.top + corner, insert.right - 0.6f, insert.bottom - corner, cutEdge);
        c.drawLine(insert.left + corner, insert.bottom - 0.6f, insert.right - corner, insert.bottom - 0.6f, cutEdge);

        c.drawBitmap(shell[1], 0, 0, null);
        return out;
    }

    private static void drawFallbackInsert(Context ctx, Canvas c, RectF insert, float radius, String title, int year, int accent) {
        float[] hsv = new float[3];
        Color.colorToHSV(accent, hsv);
        hsv[1] = Math.min(0.65f, Math.max(0.28f, hsv[1]));
        hsv[2] = 0.28f;
        int topColor = Color.HSVToColor(hsv);
        hsv[2] = 0.10f;
        int botColor = Color.HSVToColor(hsv);

        Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
        bg.setShader(new LinearGradient(insert.left, insert.top, insert.right, insert.bottom,
                topColor, botColor, Shader.TileMode.CLAMP));
        c.drawRoundRect(insert, radius, radius, bg);

        if (ctx != null && title != null && !title.isEmpty()) {
            TextPaint tp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
            tp.setTypeface(FontManager.getBold(ctx));
            tp.setColor(Color.argb(230, 255, 255, 255));
            tp.setTextSize(insert.width() * 0.105f);
            float padX = insert.width() * 0.12f;
            int availW = Math.max(40, Math.round(insert.width() - padX * 2f));
            String upperTitle = title.toUpperCase(Locale.getDefault());
            android.text.StaticLayout sl = android.text.StaticLayout.Builder
                    .obtain(upperTitle, 0, upperTitle.length(), tp, availW)
                    .setAlignment(android.text.Layout.Alignment.ALIGN_CENTER)
                    .setLineSpacing(0f, 1.08f)
                    .setIncludePad(false)
                    .build();
            c.save();
            float textY = insert.centerY() - sl.getHeight() / 2f;
            c.translate(insert.left + padX, Math.max(insert.top + padX, textY));
            sl.draw(c);
            c.restore();

            if (year > 1900) {
                tp.setTypeface(FontManager.getMedium(ctx));
                tp.setTextSize(insert.width() * 0.068f);
                tp.setColor(Color.argb(150, 255, 255, 255));
                String yStr = String.valueOf(year);
                float yW = tp.measureText(yStr);
                c.drawText(yStr, insert.centerX() - yW / 2f, insert.bottom - insert.height() * 0.09f, tp);
            }
        }
    }

    /**
     * The empty case every slot shows the moment the row is laid out (shell, blank spine, shadow), so the whole
     * shelf stands at once and each cover only slides into its sleeve. One per size, shared by every slot.
     */
    private static final java.util.HashMap<String, DvdCase> BLANKS = new java.util.HashMap<>();

    public static synchronized DvdCase blank(Context ctx, int w, int h) {
        String key = themeKey(ctx) + "_" + w + "x" + h;
        DvdCase d = BLANKS.get(key);
        if (d == null || d.cover == null || d.cover.isRecycled()) {
            int grey = Color.parseColor("#2A2A30");
            d = new DvdCase(bakeCover(ctx, null, "", 0, grey, w, h),
                    bakeSpine(ctx, "", null, 0, grey, Math.max(6, Math.round(w * DEPTH)), h), grey, null, true, false, false, false);
            d.placeholder = true;
            BLANKS.put(key, d);
        }
        return d;
    }

    /** A plain poster with rounded corners and no outline. */
    static Bitmap bakePoster(Context ctx, Bitmap poster, String title, int year, int accent, int w, int h) {
        Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);
        if (poster == null || poster.isRecycled()) {
            drawFallbackInsert(ctx, c, new RectF(0, 0, w, h), w * 0.085f, title, year, accent);
            return out;
        }
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        BitmapShader bs = new BitmapShader(poster, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        float s = Math.max(w / (float) poster.getWidth(), h / (float) poster.getHeight());
        Matrix m = new Matrix();
        m.setScale(s, s);
        m.postTranslate((w - poster.getWidth() * s) / 2f, (h - poster.getHeight() * s) / 2f);
        bs.setLocalMatrix(m);
        p.setShader(bs);
        c.drawRoundRect(new RectF(0, 0, w, h), w * 0.085f, w * 0.085f, p);
        return out;
    }

    public static synchronized void trimCaches() {
        HALO_CACHE.evictAll();
        SHELLS.clear();
        BLANKS.clear();
        THEME_EDGES.clear();
    }

    /** Deterministic 3-digit collector spine catalog number (001..999) derived from film title & year. */
    public static int computeSpineCatalogNumber(String title, int year) {
        int h = year * 31 + 17;
        if (title != null) {
            for (int i = 0; i < title.length(); i++) {
                h = h * 31 + Character.toLowerCase(title.charAt(i));
            }
        }
        return ((h & 0x7fffffff) % 999) + 1;
    }

    static Bitmap bakeSpine(Context ctx, String title, Bitmap logo, int year, int accent, int w, int h) {
        return bakeSpine(ctx, null, title, logo, year, accent, w, h);
    }

    static Bitmap bakeSpine(Context ctx, Bitmap poster, String title, Bitmap logo, int year, int accent, int w, int h) {
        boolean lowMem = ctx != null && com.cinetv.launcher.device.PerformanceProfile.lowMemory(ctx);
        Bitmap out = Bitmap.createBitmap(w, h, lowMem ? Bitmap.Config.RGB_565 : Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);
        String currentTheme = themeKey(ctx);
        boolean lightCloset = "closet".equals(currentTheme);

        // Rich, film-authentic matte-satin spine paper stock derived from the poster's dominant hue
        float[] hsv = new float[3];
        Color.colorToHSV(accent, hsv);
        float sat = lightCloset ? Math.min(0.32f, hsv[1] * 0.65f) : ("metal".equals(currentTheme) ? Math.min(0.28f, hsv[1] * 0.60f) : Math.max(0.14f, Math.min(0.58f, hsv[1] * 0.82f)));
        hsv[1] = sat;
        hsv[2] = lightCloset ? 0.24f : 0.16f;
        int topTone = Color.HSVToColor(hsv);
        hsv[2] = lightCloset ? 0.30f : 0.23f;
        int midTone = Color.HSVToColor(hsv);
        hsv[2] = lightCloset ? 0.17f : 0.10f;
        int deepTone = Color.HSVToColor(hsv);

        // Refined warm-neutral paper ink and subtle accent hairline
        int inkColor = lightCloset ? 0xFFF7F5F0 : 0xFFF4F6FA;
        int dimInkColor = lightCloset ? 0xCCD8D4CC : 0xB8CBD5E1;
        int plasticCap = lightCloset ? 0xFF2B2D30 : ("metal".equals(currentTheme) ? 0xFF14171D : 0xFF0A0C10);

        float[] ahsv = new float[3];
        Color.colorToHSV(accent, ahsv);
        ahsv[1] = Math.max(0.32f, Math.min(0.82f, ahsv[1]));
        ahsv[2] = 0.88f;
        int accentTint = Color.HSVToColor(ahsv);

        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        // 1. Base editorial spine stock gradient
        p.setShader(new LinearGradient(0, 0, 0, h,
                new int[]{topTone, midTone, topTone, deepTone},
                new float[]{0f, 0.36f, 0.72f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, p);
        p.setShader(null);

        float lip = Math.max(2f, h * 0.015f);

        // 2. Continuous physical wraparound bleed from the actual poster's left spine-edge strip
        if (poster != null && !poster.isRecycled() && poster.getWidth() > 16 && poster.getHeight() > 16) {
            int stripW = Math.max(8, Math.round(poster.getWidth() * 0.11f));
            android.graphics.Rect pSrc = new android.graphics.Rect(0, 0, stripW, poster.getHeight());
            RectF pDst = new RectF(0, lip, w, h - lip);
            p.setAlpha(118);
            c.drawBitmap(poster, pSrc, pDst, p);
            p.setAlpha(255);
            // Smooth editorial dark scrim over poster bleed so typography stays crisp and legible
            p.setShader(new LinearGradient(0, lip, 0, h - lip,
                    new int[]{Color.argb(185, Color.red(deepTone), Color.green(deepTone), Color.blue(deepTone)),
                            Color.argb(148, Color.red(topTone), Color.green(topTone), Color.blue(topTone)),
                            Color.argb(162, Color.red(topTone), Color.green(topTone), Color.blue(topTone)),
                            Color.argb(218, Color.red(deepTone), Color.green(deepTone), Color.blue(deepTone))},
                    new float[]{0f, 0.24f, 0.74f, 1f}, Shader.TileMode.CLAMP));
            c.drawRect(0, lip, w, h - lip, p);
            p.setShader(null);
        }

        // Subtle brushed titanium sheen on metal theme
        if ("metal".equals(currentTheme)) {
            Paint metalLine = new Paint();
            metalLine.setStrokeWidth(1f);
            for (float y = lip; y < h - lip; y += 3f) {
                metalLine.setColor(((int) y % 6 == 0) ? Color.argb(10, 255, 255, 255) : Color.argb(10, 0, 0, 0));
                c.drawLine(0, y, w, y, metalLine);
            }
        }

        // 3. Modern minimalist top edition mark (sleek Criterion/4K UHD collector header, zero clutter)
        float headerY = lip + w * 0.62f;
        TextPaint microTp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        microTp.setTypeface(FontManager.getBold(ctx));
        microTp.setTextAlign(Paint.Align.CENTER);
        microTp.setTextSize(Math.max(5.5f, w * 0.21f));
        microTp.setLetterSpacing(0.16f);
        microTp.setColor(dimInkColor);
        c.drawText("4K", w * 0.5f, headerY, microTp);

        // Razor-clean 1.2px film-accent top rule
        float topRuleY = headerY + w * 0.26f;
        p.setColor(Color.argb(185, Color.red(accentTint), Color.green(accentTint), Color.blue(accentTint)));
        c.drawRect(w * 0.22f, topRuleY, w * 0.78f, topRuleY + Math.max(1.2f, h * 0.0022f), p);

        // 4. Hero Title Field (~70% of spine height): crisp official logo or clean modern editorial typography
        float titleStartY = topRuleY + w * 0.42f;
        float footerTopY = h * 0.855f;
        float titleEndY = footerTopY - w * 0.36f;
        float available = Math.max(24f, titleEndY - titleStartY);

        if (logo != null && !logo.isRecycled() && logo.getWidth() > 4 && logo.getHeight() > 4) {
            float logoRatio = logo.getWidth() / (float) logo.getHeight();
            float targetThick = w * 0.64f;
            float drawW = Math.min(available * 0.90f, targetThick * logoRatio);
            float drawH = Math.min(targetThick, drawW / Math.max(0.25f, logoRatio));
            c.save();
            c.translate(w * 0.5f, titleStartY + available * 0.5f);
            c.rotate(90);
            RectF dst = new RectF(-drawW * 0.5f, -drawH * 0.5f, drawW * 0.5f, drawH * 0.5f);
            c.drawBitmap(logo, null, dst, p);
            c.restore();
        } else {
            String rawTitle = title == null ? "" : title.trim().toUpperCase(Locale.getDefault());
            TextPaint tp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
            tp.setTypeface(FontManager.getThemeSpineTypeface(currentTheme, ctx));
            float sizeMul = rawTitle.length() > 26 ? 0.36f : (rawTitle.length() > 17 ? 0.41f : 0.46f);
            tp.setTextSize(w * sizeMul);
            tp.setLetterSpacing(0.11f);
            String text = TextUtils.ellipsize(rawTitle, tp, available, TextUtils.TruncateAt.END).toString();
            float measuredW = tp.measureText(text);
            float centerOffsetY = titleStartY + Math.max(0f, (available - measuredW) * 0.46f);

            c.save();
            c.translate(w * 0.5f, centerOffsetY);
            c.rotate(90);
            Paint.FontMetrics fm = tp.getFontMetrics();
            float baseline = -(fm.ascent + fm.descent) / 2f;
            // Subtle crisp print drop-shadow for readability over poster bleed
            tp.setColor(Color.argb(145, 0, 0, 0));
            c.drawText(text, 0.7f, baseline + 0.9f, tp);
            // Crisp clean matte-white ink
            tp.setColor(inkColor);
            tp.setAlpha(246);
            c.drawText(text, 0, baseline, tp);
            c.restore();
        }

        // 5. Minimalist studio collector footer: clean release year + subtle catalog number
        int catNo = computeSpineCatalogNumber(title, year);
        float footRuleY = footerTopY;
        p.setColor(Color.argb(72, Color.red(inkColor), Color.green(inkColor), Color.blue(inkColor)));
        c.drawRect(w * 0.26f, footRuleY, w * 0.74f, footRuleY + Math.max(1f, h * 0.0016f), p);

        float specY = footRuleY + w * 0.44f;
        if (year > 1900) {
            microTp.setTextSize(Math.max(5.5f, w * 0.21f));
            microTp.setLetterSpacing(0.08f);
            microTp.setColor(Color.argb(220, Color.red(inkColor), Color.green(inkColor), Color.blue(inkColor)));
            c.drawText(String.valueOf(year), w * 0.5f, specY, microTp);
            specY += w * 0.36f;
        }
        microTp.setTextSize(Math.max(4.8f, w * 0.165f));
        microTp.setLetterSpacing(0.12f);
        microTp.setColor(Color.argb(135, Color.red(inkColor), Color.green(inkColor), Color.blue(inkColor)));
        c.drawText(String.format(Locale.US, "%03d", catNo), w * 0.5f, Math.min(h - lip - w * 0.20f, specY), microTp);

        // 6. Subtle paper micro-fiber texture under the clear sleeve
        Bitmap grain = paperGrainTile();
        if (grain != null && !grain.isRecycled()) {
            Paint gp = new Paint(Paint.FILTER_BITMAP_FLAG);
            gp.setAlpha(155);
            gp.setShader(new BitmapShader(grain, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT));
            c.drawRect(0, lip, w, h - lip, gp);
        }

        // 7. Physical rounded spine curvature + clear polypropylene sleeve highlight
        p.setShader(new LinearGradient(0, 0, w, 0,
                new int[]{
                        Color.argb(122, 0, 0, 0),
                        Color.argb(34, 0, 0, 0),
                        Color.argb(10, 255, 255, 255),
                        Color.argb(58, 255, 255, 255),
                        Color.argb(14, 255, 255, 255),
                        Color.argb(32, 0, 0, 0),
                        Color.argb(126, 0, 0, 0)
                },
                new float[]{0f, 0.13f, 0.26f, 0.36f, 0.50f, 0.86f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, p);
        p.setShader(null);

        // 8. Subtle injection-moulded outer polypropylene hinge grooves (realistic, never chunky)
        float creaseX = Math.max(1.2f, w * 0.045f);
        p.setColor(Color.argb(82, 0, 0, 0));
        c.drawRect(0, 0, creaseX, h, p);
        c.drawRect(w - creaseX, 0, w, h, p);
        p.setColor(Color.argb(40, 255, 255, 255));
        c.drawRect(creaseX, lip, creaseX + Math.max(0.8f, w * 0.022f), h - lip, p);
        c.drawRect(w - creaseX - Math.max(0.8f, w * 0.022f), lip, w - creaseX, h - lip, p);

        // 9. Molded matte polypropylene top & bottom keep-case end-caps with fine bevel catchlight
        p.setColor(plasticCap);
        c.drawRect(0, 0, w, lip, p);
        c.drawRect(0, h - lip, w, h, p);
        p.setColor(Color.argb(64, 255, 255, 255));
        c.drawRect(0, lip, w, lip + Math.max(1f, h * 0.0018f), p);
        c.drawRect(0, h - lip - Math.max(1f, h * 0.0018f), w, h - lip, p);
        return out;
    }

    /**
     * Draws the iconic embossed metallic "DVD VIDEO" emblem with its optical disc oval.
     */
    static void drawDvdVideoLogo(Canvas c, float cx, float cy, float scale, int alpha) {
        drawDvdVideoLogo(c, cx, cy, scale, alpha, 0xFFF1F5F9);
    }

    static void drawDvdVideoLogo(Canvas c, float cx, float cy, float scale, int alpha, int foilTint) {
        if (alpha <= 0) return;
        int r = Color.red(foilTint), g = Color.green(foilTint), b = Color.blue(foilTint);
        int mid = Color.rgb(Math.round(r * 0.68f), Math.round(g * 0.68f), Math.round(b * 0.68f));
        int dark = Color.rgb(Math.round(r * 0.44f), Math.round(g * 0.44f), Math.round(b * 0.44f));
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setShader(new LinearGradient(cx - 30 * scale, cy - 20 * scale, cx + 30 * scale, cy + 20 * scale,
                new int[]{foilTint, mid, 0xFFFFFFFF, dark}, null, Shader.TileMode.CLAMP));
        p.setAlpha(alpha);

        TextPaint tp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        tp.setTypeface(android.graphics.Typeface.create(android.graphics.Typeface.SANS_SERIF, android.graphics.Typeface.BOLD));
        tp.setTextSize(18f * scale);
        tp.setTextAlign(Paint.Align.CENTER);
        tp.setLetterSpacing(0.04f);
        tp.setShader(p.getShader());
        tp.setAlpha(alpha);

        Paint shadow = new Paint(Paint.ANTI_ALIAS_FLAG);
        shadow.setColor(Color.argb(Math.round(alpha * 0.6f), 0, 0, 0));
        shadow.setStyle(Paint.Style.STROKE);
        shadow.setStrokeWidth(1.2f * scale);

        RectF discOval = new RectF(cx - 24f * scale, cy + 1f * scale, cx + 24f * scale, cy + 8f * scale);
        Paint discP = new Paint(Paint.ANTI_ALIAS_FLAG);
        discP.setStyle(Paint.Style.STROKE);
        discP.setStrokeWidth(1.8f * scale);
        discP.setShader(p.getShader());
        discP.setAlpha(alpha);

        c.drawOval(new RectF(discOval.left, discOval.top + 0.8f * scale, discOval.right, discOval.bottom + 0.8f * scale), shadow);
        c.drawOval(discOval, discP);

        RectF holeOval = new RectF(cx - 6f * scale, cy + 3.2f * scale, cx + 6f * scale, cy + 5.8f * scale);
        c.drawOval(holeOval, discP);

        c.drawText("DVD", cx + 0.5f * scale, cy + 0.5f * scale, shadow);
        c.drawText("DVD", cx, cy, tp);

        TextPaint vp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        vp.setTypeface(android.graphics.Typeface.create(android.graphics.Typeface.SANS_SERIF, android.graphics.Typeface.BOLD));
        vp.setTextSize(6.5f * scale);
        vp.setTextAlign(Paint.Align.CENTER);
        vp.setLetterSpacing(0.24f);
        vp.setShader(p.getShader());
        vp.setAlpha(alpha);
        c.drawText("VIDEO", cx, cy + 15f * scale, vp);
    }

    static void drawSpineSpecs(Canvas c, float w, float h, int year) {
        drawSpineSpecs(c, w, h, year, 101, 0xFFF1F5F9, 0xFF38BDF8, 0xFF0E1F38);
    }

    static void drawSpineSpecs(Canvas c, float w, float h, int year, int catalogNo, int foilColor, int stripColor, int capColor) {
        float y0 = h * 0.778f;
        float bW = w * 0.76f;
        float bLeft = (w - bW) * 0.5f;

        TextPaint tp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        tp.setTypeface(android.graphics.Typeface.create(android.graphics.Typeface.SANS_SERIF, android.graphics.Typeface.BOLD));
        tp.setTextAlign(Paint.Align.CENTER);

        // 1. Collector Archive Catalog Badge (#XXX) accented in film hue
        float badgeH = w * 0.36f;
        Paint chipBg = new Paint(Paint.ANTI_ALIAS_FLAG);
        chipBg.setColor(Color.argb(170, Color.red(capColor), Color.green(capColor), Color.blue(capColor)));
        RectF badgeRect = new RectF(bLeft, y0, bLeft + bW, y0 + badgeH);
        c.drawRoundRect(badgeRect, w * 0.06f, w * 0.06f, chipBg);

        Paint rimP = new Paint(Paint.ANTI_ALIAS_FLAG);
        rimP.setStyle(Paint.Style.STROKE);
        rimP.setStrokeWidth(Math.max(1f, w * 0.028f));
        rimP.setColor(Color.argb(190, Color.red(stripColor), Color.green(stripColor), Color.blue(stripColor)));
        c.drawRoundRect(badgeRect, w * 0.06f, w * 0.06f, rimP);

        tp.setTextSize(w * 0.21f);
        tp.setLetterSpacing(0.06f);
        tp.setColor(Color.argb(242, Color.red(foilColor), Color.green(foilColor), Color.blue(foilColor)));
        String catStr = String.format(Locale.US, "#%03d", catalogNo);
        c.drawText(catStr, w * 0.5f, y0 + badgeH * 0.72f, tp);

        // 2. Bold tracked release year (clean editorial placement)
        float specY = y0 + badgeH + w * 0.30f;
        if (year > 1900) {
            tp.setTextSize(w * 0.22f);
            tp.setLetterSpacing(0.10f);
            tp.setColor(Color.argb(215, Color.red(foilColor), Color.green(foilColor), Color.blue(foilColor)));
            c.drawText(String.valueOf(year), w * 0.5f, specY, tp);
            specY += w * 0.26f;
        }

        // 3. Sleek technical edition micro-stamp (HD / DTS)
        tp.setTextSize(w * 0.145f);
        tp.setLetterSpacing(0.12f);
        tp.setColor(Color.argb(168, Color.red(foilColor), Color.green(foilColor), Color.blue(foilColor)));
        c.drawText("UHD · DTS", w * 0.5f, specY, tp);

        // 4. Crisp metallic UPC barcode plate cleanly seated above bottom cap
        float barTop = specY + w * 0.18f;
        float barH = Math.min(h * 0.032f, (h - h * 0.025f) - barTop);
        if (barH > 4f) {
            Paint plateP = new Paint(Paint.ANTI_ALIAS_FLAG);
            plateP.setColor(Color.argb(38, Color.red(foilColor), Color.green(foilColor), Color.blue(foilColor)));
            c.drawRoundRect(new RectF(bLeft, barTop - 2f, bLeft + bW, barTop + barH + 2f), 2f, 2f, plateP);

            Paint barP = new Paint(Paint.ANTI_ALIAS_FLAG);
            barP.setColor(Color.argb(180, Color.red(foilColor), Color.green(foilColor), Color.blue(foilColor)));
            float bx = bLeft + w * 0.05f;
            float bw = bW - w * 0.10f;
            float[] widths = {1f, 2f, 1f, 3f, 1f, 2f, 1f, 1f, 3f, 2f, 1f, 2f, 3f, 1f};
            float curX = bx;
            for (int i = 0; i < widths.length && curX < bx + bw; i++) {
                float sw = Math.max(1f, w * 0.022f * widths[i]);
                if (i % 2 == 0) {
                    c.drawRect(curX, barTop, Math.min(bx + bw, curX + sw), barTop + barH, barP);
                }
                curX += sw + w * 0.015f;
            }
        }
    }

    private static final java.util.HashMap<String, Bitmap> THEME_EDGES = new java.util.HashMap<>();
    private static Bitmap wrap;

    /** Backward-compatible overload delegating to the default crystal case edge. */
    public static synchronized Bitmap edge(boolean light) {
        return edge(com.cinetv.launcher.service.ThemeManager.DEFAULT_THEME);
    }

    /** Physical top, bottom, and opening edge material matched 1:1 to each room's collector's case. */
    public static synchronized Bitmap edge(String themeId) {
        String tid = themeId == null ? com.cinetv.launcher.service.ThemeManager.DEFAULT_THEME : themeId;
        Bitmap cached = THEME_EDGES.get(tid);
        if (cached != null && !cached.isRecycled()) return cached;
        int[] cols;
        switch (tid) {
            case "metal":
                cols = new int[]{0xFF282D36, 0xFF6B7382, 0xFF1D2129};
                break;
            case "cinema":
                cols = new int[]{0xFF2A060B, 0xFF6E261E, 0xFF1A0306};
                break;
            case "closet":
                cols = new int[]{0xFF221E1A, 0xFF473F37, 0xFF14110F};
                break;
            case "neon":
                cols = new int[]{0xFF100C22, 0xFF3E1F4E, 0xFF0A1B2E};
                break;
            case "redcarpet":
                cols = new int[]{0xFF3D060E, 0xFF8C2426, 0xFF240308};
                break;
            default:
                cols = new int[]{0xFF10223B, 0xFF366294, 0xFF0A1629};
                break;
        }
        Bitmap b = Bitmap.createBitmap(16, 64, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint p = new Paint();
        p.setShader(new LinearGradient(0, 0, 16, 0, cols, new float[]{0f, 0.46f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, 16, 64, p);
        // Subtle seam groove down the center of the opening edge where front & back shells meet
        p.setShader(null);
        p.setColor(Color.argb(120, 0, 0, 0));
        c.drawRect(7f, 0, 9f, 64, p);
        THEME_EDGES.put(tid, b);
        return b;
    }

    /**
     * Shrink-wrap reflections, three faces wide; each case shows a window of it that slides with its
     * angle and the shelf's motion: one broad soft band, a few thin bright streaks and faint creases.
     */
    public static synchronized Bitmap wrap() {
        if (wrap == null) {
            int w = 384, h = 256;
            wrap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(wrap);
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            c.save();
            c.skew(-0.35f, 0);
            p.setShader(new LinearGradient(w * 0.42f, 0, w * 0.62f, 0,
                    new int[]{Color.TRANSPARENT, Color.argb(46, 255, 255, 255), Color.TRANSPARENT}, null, Shader.TileMode.CLAMP));
            c.drawRect(w * 0.42f, 0, w * 0.62f + h, h, p);
            p.setShader(null);
            java.util.Random r = new java.util.Random(7);
            for (int i = 0; i < 7; i++) {
                // Soft-edged streaks, like light running along stretched film, never hard lines.
                float x = r.nextFloat() * (w + h * 0.35f);
                float sw = 6f + r.nextFloat() * 14f;
                int alpha = 10 + r.nextInt(18);
                p.setShader(new LinearGradient(x, 0, x + sw, 0,
                        new int[]{Color.TRANSPARENT, Color.argb(alpha, 255, 255, 255), Color.TRANSPARENT}, null, Shader.TileMode.CLAMP));
                c.drawRect(x, 0, x + sw, h, p);
            }
            p.setShader(null);

            // Prismatic thin-film interference: subtle iridescent cellophane rainbow fringes (cyan, rose, gold)
            int[] rainbowColors = new int[]{
                    Color.argb(0, 0, 229, 255),
                    Color.argb(12, 0, 229, 255),
                    Color.argb(14, 255, 64, 129),
                    Color.argb(12, 255, 213, 79),
                    Color.argb(0, 255, 213, 79)
            };
            float[] rainbowStops = new float[]{0f, 0.28f, 0.52f, 0.78f, 1f};
            for (int i = 0; i < 3; i++) {
                float rx = w * (0.24f + i * 0.23f);
                float rw = 24f;
                p.setShader(new LinearGradient(rx, 0, rx + rw, 0, rainbowColors, rainbowStops, Shader.TileMode.CLAMP));
                c.drawRect(rx, 0, rx + rw, h, p);
            }
            p.setShader(null);

            c.restore();
            for (int i = 0; i < 6; i++) {
                float y = r.nextFloat() * h;
                p.setShader(new LinearGradient(0, y, w, y + 6,
                        new int[]{Color.TRANSPARENT, Color.argb(14, 255, 255, 255), Color.TRANSPARENT}, null, Shader.TileMode.CLAMP));
                c.drawRect(0, y, w, y + 1.5f, p);
            }
        }
        return wrap;
    }

    /** Soft contact shadow, shared by every case. */
    private static Bitmap shadow;

    public static synchronized Bitmap shadow() {
        if (shadow == null) {
            // The box's footprint on the floor, blurred: mapped under each case in perspective so the
            // shadow always runs parallel to the case's bottom edge, whatever its angle.
            int w = 128, h = 128;
            shadow = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setColor(Color.argb(235, 0, 0, 0));
            p.setMaskFilter(new BlurMaskFilter(18, BlurMaskFilter.Blur.NORMAL));
            new Canvas(shadow).drawRoundRect(new RectF(26, 26, w - 26, h - 26), 14, 14, p);
        }
        return shadow;
    }
}
