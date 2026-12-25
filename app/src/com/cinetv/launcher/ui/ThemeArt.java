package com.cinetv.launcher.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;

import com.cinetv.launcher.device.PerformanceProfile;
import com.cinetv.launcher.service.PosterCache;

import java.util.Random;

/**
 * Photorealistic 1920x1080 architectural rooms cached on disk (ART_VERSION 5).
 * Every room is graded as a distinct physical cinema environment:
 *  - glass:     Optical sapphire-crystal atrium with architectural glass ribs & aurora caustics
 *  - metal:     Leica / Bang & Olufsen anodized gunmetal titanium acoustic studio
 *  - cinema:    Historic proscenium cinema hall with volumetric light shafts & warm brass stage bounce
 *  - closet:    Criterion-grade smoked walnut & tungsten archival film vault (delegated to Closet)
 *  - neon:      Rainy Tokyo-Noir wet-glass penthouse skyline with anamorphic reflections
 *  - redcarpet: Cannes premiere gala salon with crossed champagne spotlight beams & royal crimson depth
 */
final class ThemeArt {
    static final int W = 1920, H = 1080;

    private ThemeArt() {}

    /** Bump when a scene's drawing changes, so TVs redraw their cached copy. */
    private static final int ART_VERSION = 9;

    static Bitmap render(Context ctx, String scene) {
        if ("closet".equals(scene)) return Closet.render(ctx);
        boolean ultraLow = PerformanceProfile.ultraLowRam(ctx);
        boolean lowMem = PerformanceProfile.lowMemory(ctx);
        int targetW = PerformanceProfile.wallpaperMaxWidthFor(ultraLow, lowMem);
        int targetH = PerformanceProfile.wallpaperMaxHeightFor(ultraLow, lowMem);
        java.io.File dir = new java.io.File(ctx.getCacheDir(), "themeart");
        java.io.File f = new java.io.File(dir, scene + "_v" + ART_VERSION + "_" + targetW + "x" + targetH + ".png");
        if (f.isFile()) {
            android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
            o.inPreferredConfig = ultraLow ? Bitmap.Config.RGB_565 : Bitmap.Config.ARGB_8888;
            o.inDither = true;
            Bitmap cached = android.graphics.BitmapFactory.decodeFile(f.getAbsolutePath(), o);
            if (cached != null) return cached;
        }
        Bitmap drawn = draw(ctx, scene, targetW, targetH, ultraLow);
        if (drawn != null) {
            final Bitmap keep = drawn;
            new Thread(() -> {
                try {
                    String[] old = dir.list();
                    if (old != null) for (String o : old) if (o.startsWith(scene + "_")) new java.io.File(dir, o).delete();
                    if (!dir.isDirectory()) dir.mkdirs();
                    java.io.File tmp = new java.io.File(dir, f.getName() + ".tmp");
                    try (java.io.FileOutputStream out = new java.io.FileOutputStream(tmp)) {
                        keep.compress(Bitmap.CompressFormat.PNG, 100, out);
                    }
                    tmp.renameTo(f);
                } catch (Throwable ignored) {
                }
            }, "cinetv-themeart").start();
        }
        return drawn;
    }

    private static Bitmap draw(Context ctx, String scene, int targetW, int targetH, boolean ultraLow) {
        if ("closet".equals(scene)) return Closet.render(ctx);
        try {
            Bitmap b = Bitmap.createBitmap(targetW, targetH, ultraLow ? Bitmap.Config.RGB_565 : Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(b);
            if (targetW != W || targetH != H) {
                c.scale(targetW / (float) W, targetH / (float) H);
            }
            switch (scene) {
                case "glass": glass(ctx, c); break;
                case "metal": metal(ctx, c); break;
                case "cinema": cinema(ctx, c); break;
                case "neon": neon(ctx, c); break;
                case "redcarpet": redcarpet(ctx, c); break;
                default: glass(ctx, c); break;
            }
            if (!ultraLow) {
                applyTriangularDither(b);
            }
            return b;
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * Breaks up 8-bit dark-gradient contour banding on 1080p/4K TV panels using fast deterministic
     * interleaved-gradient-noise triangular-PDF dithering (+/- 1 LSB per channel, row-buffered for low GC).
     */
    static void applyTriangularDither(Bitmap b) {
        if (b == null || b.isRecycled() || !b.isMutable() || b.getConfig() != Bitmap.Config.ARGB_8888) return;
        int w = b.getWidth(), h = b.getHeight();
        if (w <= 0 || h <= 0) return;
        int[] row = new int[w];
        for (int y = 0; y < h; y++) {
            b.getPixels(row, 0, w, 0, y, w, 1);
            int ySeed = y * 374761393;
            for (int x = 0; x < w; x++) {
                int c = row[x];
                int h1 = (x * 668265263 ^ ySeed) * 1274126177;
                h1 ^= (h1 >>> 16);
                // Two independent uniform 2-bit draws -> triangular PDF in [-1, +1] LSB (zero mean)
                int d = ((h1 & 1) + ((h1 >>> 1) & 1)) - (((h1 >>> 2) & 1) + ((h1 >>> 3) & 1));
                if (d == 0) continue;
                int a = c & 0xFF000000;
                int r = ((c >>> 16) & 0xFF) + d;
                int g = ((c >>> 8) & 0xFF) + d;
                int bl = (c & 0xFF) + d;
                if (r < 0) r = 0; else if (r > 255) r = 255;
                if (g < 0) g = 0; else if (g > 255) g = 255;
                if (bl < 0) bl = 0; else if (bl > 255) bl = 255;
                row[x] = a | (r << 16) | (g << 8) | bl;
            }
            b.setPixels(row, 0, w, 0, y, w, 1);
        }
    }

    private static Paint p() {
        return new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
    }

    private static void glow(Canvas c, float x, float y, float r, int color) {
        Paint g = p();
        g.setShader(new RadialGradient(x, y, Math.max(1f, r), color, Color.TRANSPARENT, Shader.TileMode.CLAMP));
        c.drawCircle(x, y, r, g);
    }

    private static void vignette(Canvas c, int edgeAlpha, int tintR, int tintG, int tintB) {
        Paint vig = p();
        vig.setShader(new RadialGradient(W * 0.5f, H * 0.48f, W * 0.72f,
                new int[]{Color.TRANSPARENT, Color.argb(edgeAlpha / 3, tintR, tintG, tintB), Color.argb(edgeAlpha, tintR, tintG, tintB)},
                new float[]{0f, 0.58f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, W, H, vig);
    }

    private static void drawFilmGrain(Canvas c, Random r, int count, int whiteAlpha, int darkAlpha) {
        Paint grain = new Paint();
        for (int i = 0; i < count; i++) {
            grain.setColor(r.nextBoolean() ? Color.argb(whiteAlpha, 255, 255, 255) : Color.argb(darkAlpha, 0, 0, 0));
            c.drawPoint(r.nextInt(W), r.nextInt(H), grain);
        }
    }

    /**
     * 1. Liquid Glass: Architectural sapphire-crystal conservatory atrium with 1-point perspective
     * skylight coffer ribs, brushed aluminum mullion bays, clear etched rear curtain wall, crisp
     * H*0.67 horizon plinth, and perspective terrazzo-crystal floor joints.
     */
    private static void glass(Context ctx, Canvas c) {
        Bitmap base = PosterCache.decodeAsset(ctx, "themes/glass.webp", W, H);
        if (base == null) base = PosterCache.decodeAsset(ctx, "themes/glass.jpg", W, H);
        if (base != null) {
            c.drawBitmap(base, null, new RectF(0, 0, W, H), p());
            Paint tint = p();
            tint.setShader(new LinearGradient(0, 0, W, H,
                    new int[]{Color.argb(46, 3, 10, 24), Color.argb(28, 6, 18, 38), Color.argb(56, 2, 7, 16)},
                    new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, W, H, tint);
        } else {
            Paint bg = p();
            bg.setShader(new LinearGradient(0, 0, 0, H,
                    new int[]{Color.parseColor("#040E21"), Color.parseColor("#0B2142"), Color.parseColor("#071832"), Color.parseColor("#030B18")},
                    new float[]{0f, 0.36f, 0.68f, 1f}, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, W, H, bg);
        }

        PerformanceProfile.Tier tier = PerformanceProfile.tier(ctx);
        float hz = H * 0.67f;
        float vx = W * 0.5f, vy = H * 0.44f;

        // Restrained architectural sky/atrium light sources (zero hazy center wash)
        glow(c, W * 0.16f, H * 0.12f, W * 0.28f, Color.argb(42, 56, 189, 248));
        glow(c, W * 0.84f, H * 0.16f, W * 0.26f, Color.argb(34, 129, 140, 248));
        glow(c, W * 0.50f, H * 0.03f, W * 0.24f, Color.argb(32, 224, 242, 254));

        // 1-point perspective skylight atrium ceiling (0..H*0.11)
        Paint ceil = p();
        ceil.setShader(new LinearGradient(0, 0, 0, H * 0.11f,
                Color.argb(128, 6, 20, 44), Color.argb(48, 12, 34, 68), Shader.TileMode.CLAMP));
        Path ceilP = new Path();
        ceilP.moveTo(0, 0); ceilP.lineTo(W, 0); ceilP.lineTo(W * 0.80f, H * 0.105f); ceilP.lineTo(W * 0.20f, H * 0.105f); ceilP.close();
        c.drawPath(ceilP, ceil);

        // Perspective ceiling structural ribs & recessed glass soffit edge
        Paint mullion = p();
        mullion.setStyle(Paint.Style.STROKE);
        mullion.setStrokeWidth(2.0f);
        mullion.setColor(Color.argb(82, 186, 230, 253));
        for (float rx : new float[]{W * 0.08f, W * 0.24f, W * 0.76f, W * 0.92f}) {
            float tx = W * 0.20f + (rx / W) * (W * 0.60f);
            c.drawLine(rx, 0, tx, H * 0.105f, mullion);
        }
        c.drawLine(W * 0.20f, H * 0.105f, W * 0.80f, H * 0.105f, mullion);

        // Flanking architectural glass atrium wall mullions & pilasters
        Paint sideWall = p();
        sideWall.setShader(new LinearGradient(0, 0, W * 0.20f, 0,
                Color.argb(92, 4, 14, 34), Color.TRANSPARENT, Shader.TileMode.CLAMP));
        Path lw = new Path();
        lw.moveTo(0, 0); lw.lineTo(W * 0.20f, H * 0.105f); lw.lineTo(W * 0.20f, hz); lw.lineTo(0, H * 0.86f); lw.close();
        c.drawPath(lw, sideWall);
        sideWall.setShader(new LinearGradient(W, 0, W * 0.80f, 0,
                Color.argb(92, 4, 14, 34), Color.TRANSPARENT, Shader.TileMode.CLAMP));
        Path rw = new Path();
        rw.moveTo(W, 0); rw.lineTo(W * 0.80f, H * 0.105f); rw.lineTo(W * 0.80f, hz); rw.lineTo(W, H * 0.86f); rw.close();
        c.drawPath(rw, sideWall);

        // Brushed sapphire-aluminum vertical atrium pilasters
        Paint pilaster = p();
        for (float px : new float[]{W * 0.10f, W * 0.20f, W * 0.80f, W * 0.90f}) {
            pilaster.setShader(new LinearGradient(px - 6f, 0, px + 6f, 0,
                    new int[]{Color.argb(72, 2, 8, 22), Color.argb(96, 186, 230, 253), Color.argb(54, 2, 8, 22)},
                    new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP));
            c.drawRect(px - 6f, H * 0.06f, px + 6f, hz, pilaster);
        }

        // Clean frosted-glass architectural rear wall reveal at showcase horizon (H*0.67)
        Paint horizonWall = p();
        horizonWall.setStrokeWidth(1.8f);
        horizonWall.setShader(new LinearGradient(0, hz, W, hz,
                new int[]{Color.argb(36, 125, 211, 252), Color.argb(115, 224, 242, 254), Color.argb(36, 125, 211, 252)},
                new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
        c.drawLine(0, hz, W, hz, horizonWall);

        // Reflective architectural terrazzo-crystal gallery floor with perspective seams
        Paint floor = p();
        floor.setShader(new LinearGradient(0, hz, 0, H,
                new int[]{Color.argb(96, 8, 24, 52), Color.argb(164, 3, 10, 24), Color.argb(205, 2, 6, 14)},
                new float[]{0f, 0.34f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(0, hz, W, H, floor);

        Paint floorLine = p();
        floorLine.setStrokeWidth(1.4f);
        floorLine.setColor(Color.argb(48, 186, 230, 253));
        for (float fx : new float[]{0f, W * 0.16f, W * 0.34f, W * 0.50f, W * 0.66f, W * 0.84f, W}) {
            float topX = vx + (fx - vx) * 0.58f;
            c.drawLine(topX, hz, fx, H, floorLine);
        }
        floorLine.setColor(Color.argb(32, 186, 230, 253));
        c.drawLine(0, H * 0.78f, W, H * 0.78f, floorLine);
        c.drawLine(0, H * 0.90f, W, H * 0.90f, floorLine);

        // Architectural beveled glass bay panels on outer walls
        drawCrystalSlab(c, W * 0.015f, H * 0.12f, W * 0.165f, H * 0.52f, -3f);
        drawCrystalSlab(c, W * 0.820f, H * 0.12f, W * 0.165f, H * 0.52f, 3f);

        vignette(c, 74, 2, 6, 15);
    }

    private static void drawCrystalSlab(Canvas c, float x, float y, float w, float h, float deg) {
        c.save();
        c.rotate(deg, x + w * 0.5f, y + h * 0.5f);
        RectF r = new RectF(x, y, x + w, y + h);
        Paint fill = p();
        fill.setShader(new LinearGradient(x, y, x + w, y + h,
                new int[]{Color.argb(20, 224, 242, 254), Color.argb(6, 56, 189, 248), Color.argb(14, 165, 180, 252)},
                new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
        c.drawRoundRect(r, 20f, 20f, fill);

        Paint edge = p();
        edge.setStyle(Paint.Style.STROKE);
        edge.setStrokeWidth(1.4f);
        edge.setShader(new LinearGradient(x, y, x + w, y + h,
                new int[]{Color.argb(72, 255, 255, 255), Color.argb(32, 125, 211, 252), Color.argb(42, 165, 180, 252)},
                new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
        c.drawRoundRect(r, 20f, 20f, edge);
        c.restore();
    }

    /**
     * 2. Metallic: Leica / Bang & Olufsen anodized gunmetal titanium acoustic chamber.
     * Overhead linear champagne ceiling cove soffit, architectural chamfered pilasters framing the
     * central brushed monolith bay, acoustic side timber/titanium slats, crisp dado reveal behind
     * the H*0.67 shelf plane, and honed perspective basalt floor slabs.
     */
    private static void metal(Context ctx, Canvas c) {
        PerformanceProfile.Tier tier = PerformanceProfile.tier(ctx);
        float hz = H * 0.67f;
        float vx = W * 0.5f;

        Paint bg = p();
        bg.setShader(new LinearGradient(0, 0, 0, H,
                new int[]{Color.parseColor("#2A303A"), Color.parseColor("#1E232D"),
                        Color.parseColor("#151921"), Color.parseColor("#0B0E13")},
                new float[]{0f, 0.36f, 0.67f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, W, H, bg);

        // Anisotropic directional sheen across central monolith wall
        Paint band1 = p();
        band1.setShader(new LinearGradient(W * 0.14f, 0, W * 0.86f, hz,
                new int[]{Color.TRANSPARENT, Color.argb(30, 216, 188, 146), Color.argb(56, 248, 250, 252),
                        Color.argb(28, 203, 213, 225), Color.TRANSPARENT},
                new float[]{0.12f, 0.34f, 0.46f, 0.58f, 0.84f}, Shader.TileMode.CLAMP));
        c.drawRect(W * 0.14f, 0, W * 0.86f, hz, band1);

        // Bang & Olufsen fluted acoustic slats flanking left & right gallery wings
        Paint slat = p();
        for (int side = 0; side < 2; side++) {
            float startX = side == 0 ? 0f : W * 0.885f;
            float endX = side == 0 ? W * 0.115f : W;
            for (float sx = startX; sx < endX; sx += 18f) {
                slat.setShader(new LinearGradient(sx, 0, sx + 15f, 0,
                        new int[]{Color.argb(145, 4, 5, 8), Color.argb(58, 216, 188, 146),
                                Color.argb(38, 248, 250, 252), Color.argb(150, 3, 4, 7)},
                        new float[]{0f, 0.28f, 0.62f, 1f}, Shader.TileMode.CLAMP));
                c.drawRect(sx, 0, sx + 15f, hz, slat);
            }
            // Architectural vertical reveal column separating slats from center wall
            float colX = side == 0 ? endX : startX;
            Paint pil = p();
            pil.setShader(new LinearGradient(colX - 10f, 0, colX + 10f, 0,
                    new int[]{Color.argb(175, 4, 5, 8), Color.argb(86, 216, 188, 146), Color.argb(175, 4, 5, 8)},
                    new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
            c.drawRect(colX - 10f, 0, colX + 10f, hz, pil);
        }

        // Ultra-fine horizontal brushed titanium grain across central monolith
        int grainCount = tier == PerformanceProfile.Tier.LOW ? 50 : (tier == PerformanceProfile.Tier.MID ? 200 : 380);
        Random r = new Random(29);
        Paint line = new Paint();
        line.setStrokeWidth(1.0f);
        for (int i = 0; i < grainCount; i++) {
            float y = H * 0.08f + r.nextFloat() * (hz - H * 0.08f);
            int a = 5 + r.nextInt(10);
            line.setColor(r.nextBoolean() ? Color.argb(a, 245, 242, 236) : Color.argb(a, 0, 0, 0));
            float x0 = W * 0.12f + r.nextInt(W / 6);
            float x1 = Math.min(W * 0.88f, x0 + W * 0.38f + r.nextInt(W / 3));
            c.drawLine(x0, y, x1, y, line);
        }

        // Overhead architectural ceiling soffit & warm champagne recessed gallery cove strip
        Paint soffit = p();
        soffit.setShader(new LinearGradient(0, 0, 0, H * 0.095f,
                Color.parseColor("#101319"), Color.parseColor("#1F242E"), Shader.TileMode.CLAMP));
        c.drawRect(0, 0, W, H * 0.095f, soffit);
        Paint cove = p();
        cove.setStrokeWidth(2.4f);
        cove.setShader(new LinearGradient(W * 0.14f, 0, W * 0.86f, 0,
                new int[]{Color.TRANSPARENT, Color.argb(120, 238, 224, 200), Color.argb(175, 255, 248, 232),
                        Color.argb(120, 238, 224, 200), Color.TRANSPARENT},
                new float[]{0f, 0.25f, 0.50f, 0.75f, 1f}, Shader.TileMode.CLAMP));
        c.drawLine(W * 0.14f, H * 0.095f, W * 0.86f, H * 0.095f, cove);
        glow(c, W * 0.5f, H * 0.095f, W * 0.26f, Color.argb(34, 238, 224, 200));

        // Precision CNC architectural panel grooves (framing wall bays & H*0.67 dado reveal)
        Paint grooveDark = p();
        grooveDark.setStrokeWidth(2.0f);
        grooveDark.setColor(Color.argb(190, 4, 5, 8));
        Paint grooveSpec = p();
        grooveSpec.setStrokeWidth(1.2f);
        grooveSpec.setShader(new LinearGradient(W * 0.115f, 0, W * 0.885f, 0,
                new int[]{Color.argb(28, 255, 255, 255), Color.argb(135, 216, 188, 146),
                        Color.argb(165, 248, 250, 252), Color.argb(28, 255, 255, 255)},
                new float[]{0f, 0.34f, 0.66f, 1f}, Shader.TileMode.CLAMP));
        for (float y : new float[]{H * 0.23f, hz - 3f}) {
            c.drawLine(W * 0.115f, y, W * 0.885f, y, grooveDark);
            c.drawLine(W * 0.115f, y + 2.0f, W * 0.885f, y + 2.0f, grooveSpec);
        }

        // Honed basalt studio floor below H*0.67 with perspective architectural joint lines
        Paint floor = p();
        floor.setShader(new LinearGradient(0, hz, 0, H,
                Color.parseColor("#181C24"), Color.parseColor("#0A0D12"), Shader.TileMode.CLAMP));
        c.drawRect(0, hz, W, H, floor);
        Paint floorJoint = p();
        floorJoint.setStrokeWidth(1.4f);
        floorJoint.setColor(Color.argb(72, 203, 213, 225));
        for (float fx : new float[]{0f, W * 0.18f, W * 0.36f, W * 0.50f, W * 0.64f, W * 0.82f, W}) {
            float topX = vx + (fx - vx) * 0.58f;
            c.drawLine(topX, hz, fx, H, floorJoint);
        }
        c.drawLine(0, H * 0.82f, W, H * 0.82f, floorJoint);

        vignette(c, 78, 4, 5, 8);
    }

    /**
     * 3. Cinema Hall: Historic proscenium movie palace over crisp themes/cinema.webp architecture,
     * golden ceiling cornice trim, warm wall sconces, clear H*0.675 stage apron datum, and soft projection rays.
     */
    private static void cinema(Context ctx, Canvas c) {
        PerformanceProfile.Tier tier = PerformanceProfile.tier(ctx);
        float hz = H * 0.675f;
        Bitmap base = PosterCache.decodeAsset(ctx, "themes/cinema.webp", W, H);
        if (base != null) {
            c.drawBitmap(base, null, new RectF(0, 0, W, H), p());
            // Light unifying theatrical warmth while keeping auditorium balconies/drapes crystal clear
            Paint grade = p();
            grade.setShader(new LinearGradient(0, 0, 0, H,
                    new int[]{Color.argb(46, 12, 2, 4), Color.argb(14, 20, 4, 7),
                            Color.argb(30, 16, 3, 5), Color.argb(72, 7, 1, 2)},
                    new float[]{0f, 0.34f, 0.68f, 1f}, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, W, H, grade);
        } else {
            Paint bg = p();
            bg.setShader(new LinearGradient(0, 0, 0, H,
                    new int[]{Color.parseColor("#1C0407"), Color.parseColor("#340810"), Color.parseColor("#110205")},
                    new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, W, H, bg);
        }

        // Architectural flanking proscenium stage pilasters & warm brass auditorium sconces
        for (float sx : new float[]{W * 0.065f, W * 0.935f}) {
            glow(c, sx, H * 0.34f, W * 0.14f, Color.argb(44, 245, 198, 108));
            Paint sconce = p();
            sconce.setColor(Color.argb(180, 240, 189, 94));
            c.drawRoundRect(new RectF(sx - 5f, H * 0.32f, sx + 5f, H * 0.365f), 4f, 4f, sconce);
        }

        // Focused warm tungsten projector cones framing the center stage without washing walls
        drawLightBeam(c, W * 0.24f, -H * 0.04f, W * 0.16f, hz + 40f, W * 0.44f, hz + 40f,
                Color.argb(26, 245, 198, 108));
        drawLightBeam(c, W * 0.76f, -H * 0.04f, W * 0.56f, hz + 40f, W * 0.84f, hz + 40f,
                Color.argb(26, 245, 198, 108));

        // Architectural brass stage wainscot datum aligning cleanly under showcase shelf (H*0.675)
        Paint apron = p();
        apron.setShader(new LinearGradient(0, hz, 0, H,
                new int[]{Color.argb(95, 18, 3, 5), Color.argb(145, 9, 1, 2)},
                new float[]{0f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(0, hz, W, H, apron);

        Paint brassLine = p();
        brassLine.setStrokeWidth(1.5f);
        brassLine.setShader(new LinearGradient(W * 0.08f, 0, W * 0.92f, 0,
                new int[]{Color.TRANSPARENT, Color.argb(88, 240, 189, 94), Color.argb(128, 255, 228, 160),
                        Color.argb(88, 240, 189, 94), Color.TRANSPARENT},
                new float[]{0f, 0.25f, 0.50f, 0.75f, 1f}, Shader.TileMode.CLAMP));
        c.drawLine(W * 0.08f, H * 0.028f, W * 0.92f, H * 0.028f, brassLine);
        c.drawLine(W * 0.10f, hz, W * 0.90f, hz, brassLine);

        // Subtle golden dust specks in air
        Random r = new Random(1954);
        int motes = tier == PerformanceProfile.Tier.LOW ? 10 : 22;
        Paint moteP = p();
        for (int i = 0; i < motes; i++) {
            float mx = W * 0.16f + r.nextFloat() * W * 0.68f;
            float my = H * 0.08f + r.nextFloat() * H * 0.56f;
            float mr = 1.0f + r.nextFloat() * 1.8f;
            moteP.setColor(Color.argb(26 + r.nextInt(32), 255, 224, 152));
            c.drawCircle(mx, my, mr, moteP);
        }

        if (tier != PerformanceProfile.Tier.LOW) drawFilmGrain(c, r, 7000, 5, 7);
        vignette(c, 84, 9, 1, 3);
    }

    /**
     * 4. Neon Night: Rainy Tokyo-Noir glass penthouse lounge overlooking glowing skyline towers.
     * Concrete ceiling beam, matte obsidian architectural steel window mullions dividing the panoramic
     * skyline bay, exterior skyscrapers + lit signs, H*0.675 terrace parapet sill, and perspective wet slate floor.
     */
    private static void neon(Context ctx, Canvas c) {
        PerformanceProfile.Tier tier = PerformanceProfile.tier(ctx);
        Random r = new Random(2049);
        float horizon = H * 0.675f;
        float vx = W * 0.5f;

        Paint sky = p();
        sky.setShader(new LinearGradient(0, 0, 0, H,
                new int[]{Color.parseColor("#080D20"), Color.parseColor("#131638"),
                        Color.parseColor("#21113C"), Color.parseColor("#070A18")},
                new float[]{0f, 0.40f, 0.68f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, W, H, sky);

        // Peripheral skyline atmospheric glow (cyan left tower bay, rose right tower bay)
        glow(c, W * 0.14f, H * 0.34f, W * 0.26f, Color.argb(46, 56, 217, 238));
        glow(c, W * 0.86f, H * 0.30f, W * 0.28f, Color.argb(48, 251, 86, 117));
        glow(c, W * 0.50f, horizon, W * 0.26f, Color.argb(26, 245, 158, 11));

        // Architectural brutalist skyline silhouettes visible across panoramic glass bay
        Paint tower = p();
        Paint win = p();
        int[][] buildings = {
                {0, 190, 130}, {165, 295, 210}, {275, 415, 315}, {440, 560, 410},
                {1355, 1475, 395}, {1505, 1655, 285}, {1635, 1790, 190}, {1765, 1920, 125}
        };
        for (int[] b : buildings) {
            float bx0 = b[0], bx1 = b[1], bTop = b[2];
            tower.setShader(new LinearGradient(bx0, bTop, bx1, horizon,
                    Color.argb(232, 9, 13, 28), Color.argb(246, 4, 6, 14), Shader.TileMode.CLAMP));
            c.drawRect(bx0, bTop, bx1, horizon, tower);

            Paint bRim = p();
            bRim.setStrokeWidth(1.6f);
            bRim.setColor(bx0 < W / 2f ? Color.argb(96, 56, 217, 238) : Color.argb(96, 251, 86, 117));
            c.drawLine(bx0 < W / 2f ? bx1 : bx0, bTop, bx0 < W / 2f ? bx1 : bx0, horizon, bRim);

            for (float wy = bTop + 24; wy < horizon - 26; wy += 24) {
                if (r.nextFloat() < 0.46f) continue;
                float wx0 = bx0 + 14 + r.nextInt(Math.max(12, (int) (bx1 - bx0 - 40)));
                float ww = 12 + r.nextInt(22);
                int wc = r.nextFloat() < 0.50f ? Color.argb(102, 253, 224, 150)
                        : (r.nextBoolean() ? Color.argb(108, 56, 217, 238) : Color.argb(108, 251, 86, 117));
                win.setColor(wc);
                c.drawRect(wx0, wy, Math.min(bx1 - 10, wx0 + ww), wy + 3.5f, win);
            }
        }

        // Architectural penthouse brutalist concrete ceiling soffit + steel window mullions
        Paint beam = p();
        beam.setShader(new LinearGradient(0, 0, 0, H * 0.09f,
                Color.parseColor("#080A14"), Color.parseColor("#111424"), Shader.TileMode.CLAMP));
        c.drawRect(0, 0, W, H * 0.09f, beam);

        Paint mullion = p();
        for (float mx : new float[]{W * 0.215f, W * 0.785f}) {
            mullion.setShader(new LinearGradient(mx - 9f, 0, mx + 9f, 0,
                    new int[]{Color.argb(230, 5, 7, 14), Color.argb(190, 26, 30, 48), Color.argb(235, 4, 5, 11)},
                    new float[]{0f, 0.42f, 1f}, Shader.TileMode.CLAMP));
            c.drawRect(mx - 9f, H * 0.09f, mx + 9f, horizon, mullion);
            Paint rimEdge = p();
            rimEdge.setStrokeWidth(1.2f);
            rimEdge.setColor(mx < vx ? Color.argb(72, 56, 217, 238) : Color.argb(72, 251, 86, 117));
            c.drawLine(mx < vx ? mx + 9f : mx - 9f, H * 0.09f, mx < vx ? mx + 9f : mx - 9f, horizon, rimEdge);
        }

        // Wet obsidian interior lounge floor below H*0.675 with perspective architectural slate seams
        Paint wet = p();
        wet.setShader(new LinearGradient(0, horizon, 0, H,
                new int[]{Color.argb(226, 10, 11, 26), Color.argb(246, 4, 6, 14)},
                new float[]{0f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(0, horizon, W, H, wet);

        // Vertical wet-surface neon reflections across lounge slate floor
        int streaks = tier == PerformanceProfile.Tier.LOW ? 14 : 28;
        Paint refl = p();
        for (int i = 0; i < streaks; i++) {
            float rx = r.nextFloat() * W;
            float rw = 2f + r.nextFloat() * 5f;
            float rh = 54f + r.nextFloat() * (H - horizon - 32f);
            int col = (rx < W * 0.44f) ? Color.argb(54, 56, 217, 238)
                    : (rx > W * 0.56f ? Color.argb(56, 251, 86, 117) : Color.argb(38, 251, 191, 36));
            refl.setShader(new LinearGradient(rx, horizon, rx, horizon + rh, col, Color.TRANSPARENT, Shader.TileMode.CLAMP));
            c.drawRect(rx, horizon + 4, rx + rw, horizon + rh, refl);
        }

        Paint floorJoint = p();
        floorJoint.setStrokeWidth(1.3f);
        floorJoint.setColor(Color.argb(46, 148, 163, 184));
        for (float fx : new float[]{0f, W * 0.215f, W * 0.50f, W * 0.785f, W}) {
            float topX = vx + (fx - vx) * 0.58f;
            c.drawLine(topX, horizon, fx, H, floorJoint);
        }

        // Rain streaks on outer panoramic window panes
        int rainCount = tier == PerformanceProfile.Tier.LOW ? 14 : 34;
        Paint rain = p();
        rain.setStrokeWidth(1.0f);
        for (int i = 0; i < rainCount; i++) {
            float rx = r.nextBoolean() ? (r.nextFloat() * W * 0.21f) : (W * 0.79f + r.nextFloat() * W * 0.21f);
            float ry = H * 0.10f + r.nextFloat() * (horizon - H * 0.14f);
            float len = 24f + r.nextFloat() * 52f;
            rain.setColor(rx < W * 0.5f ? Color.argb(36, 165, 243, 252) : Color.argb(36, 253, 164, 175));
            c.drawLine(rx, ry, rx - len * 0.14f, ry + len, rain);
        }

        // Window sill parapet / horizon trim line aligning with shelf horizon
        Paint hz = p();
        hz.setShader(new LinearGradient(0, horizon - 2f, 0, horizon + 4f,
                new int[]{Color.TRANSPARENT, Color.argb(122, 251, 86, 117), Color.argb(78, 56, 217, 238), Color.TRANSPARENT},
                new float[]{0f, 0.42f, 0.65f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(0, horizon - 2f, W, horizon + 4f, hz);

        vignette(c, 76, 3, 4, 11);
    }

    /**
     * 5. Red Carpet: Cannes / Academy Awards premiere gala salon over clear themes/redcarpet.webp
     * architecture with gilded ceiling molding, stage plinth at H*0.675, champagne spotlights, & subtle flashes.
     */
    private static void redcarpet(Context ctx, Canvas c) {
        PerformanceProfile.Tier tier = PerformanceProfile.tier(ctx);
        float hz = H * 0.675f;
        Bitmap base = PosterCache.decodeAsset(ctx, "themes/redcarpet.webp", W, H);
        if (base != null) {
            c.drawBitmap(base, null, new RectF(0, 0, W, H), p());
            Paint grade = p();
            grade.setShader(new LinearGradient(0, 0, 0, H,
                    new int[]{Color.argb(44, 18, 2, 5), Color.argb(16, 30, 4, 9),
                            Color.argb(32, 24, 3, 7), Color.argb(74, 10, 1, 3)},
                    new float[]{0f, 0.36f, 0.70f, 1f}, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, W, H, grade);
        } else {
            Paint bg = p();
            bg.setShader(new LinearGradient(0, 0, 0, H,
                    new int[]{Color.parseColor("#28030A"), Color.parseColor("#420612"), Color.parseColor("#160205")},
                    new float[]{0f, 0.46f, 1f}, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, W, H, bg);
        }

        // Crossed gala champagne-gold spotlight shafts (tighter, less foggy)
        drawLightBeam(c, W * 0.14f, -H * 0.06f, W * 0.34f, hz + 60f, W * 0.62f, hz + 60f,
                Color.argb(26, 247, 220, 136));
        drawLightBeam(c, W * 0.86f, -H * 0.06f, W * 0.38f, hz + 60f, W * 0.66f, hz + 60f,
                Color.argb(26, 247, 220, 136));

        // Flanking architectural gala sconces & gentle lower crimson carpet bounce
        glow(c, W * 0.07f, H * 0.36f, W * 0.14f, Color.argb(36, 247, 220, 136));
        glow(c, W * 0.93f, H * 0.36f, W * 0.14f, Color.argb(36, 247, 220, 136));
        glow(c, W * 0.50f, H * 0.80f, W * 0.34f, Color.argb(32, 200, 30, 46));

        // Out-of-focus gala camera flash bokeh strictly in outer flanks
        Random r = new Random(1929);
        int flashes = tier == PerformanceProfile.Tier.LOW ? 6 : 14;
        for (int i = 0; i < flashes; i++) {
            float fx = r.nextBoolean() ? (W * 0.02f + r.nextFloat() * W * 0.16f) : (W * 0.82f + r.nextFloat() * W * 0.16f);
            float fy = H * 0.14f + r.nextFloat() * H * 0.48f;
            float fr = 8f + r.nextFloat() * 20f;
            glow(c, fx, fy, fr, i % 2 == 0 ? Color.argb(34, 255, 240, 188) : Color.argb(22, 255, 255, 255));
        }

        // Gilded champagne-gold architectural cornice & showcase horizon trim (H*0.675)
        Paint goldTrim = p();
        goldTrim.setStrokeWidth(1.5f);
        goldTrim.setShader(new LinearGradient(W * 0.08f, 0, W * 0.92f, 0,
                new int[]{Color.TRANSPARENT, Color.argb(92, 247, 220, 136), Color.argb(134, 255, 248, 214),
                        Color.argb(92, 247, 220, 136), Color.TRANSPARENT},
                new float[]{0f, 0.28f, 0.50f, 0.72f, 1f}, Shader.TileMode.CLAMP));
        c.drawLine(W * 0.08f, H * 0.028f, W * 0.92f, H * 0.028f, goldTrim);
        c.drawLine(W * 0.10f, hz, W * 0.90f, hz, goldTrim);

        if (tier != PerformanceProfile.Tier.LOW) drawFilmGrain(c, r, 7000, 5, 7);
        vignette(c, 84, 12, 1, 3);
    }

    private static void drawLightBeam(Canvas c, float ox, float oy, float x1, float y1, float x2, float y2, int color) {
        Path beam = new Path();
        beam.moveTo(ox, oy);
        beam.lineTo(x1, y1);
        beam.lineTo(x2, y2);
        beam.close();
        Paint bp = p();
        bp.setShader(new LinearGradient(ox, oy, (x1 + x2) * 0.5f, (y1 + y2) * 0.5f,
                new int[]{color, Color.argb(Color.alpha(color) / 3, Color.red(color), Color.green(color), Color.blue(color)), Color.TRANSPARENT},
                new float[]{0f, 0.48f, 1f}, Shader.TileMode.CLAMP));
        c.drawPath(beam, bp);
    }
}
