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
    private static final int ART_VERSION = 5;

    static Bitmap render(Context ctx, String scene) {
        if ("closet".equals(scene)) return Closet.render(ctx);
        java.io.File dir = new java.io.File(ctx.getCacheDir(), "themeart");
        java.io.File f = new java.io.File(dir, scene + "_v" + ART_VERSION + "_" + PerformanceProfile.tier(ctx) + ".png");
        if (f.isFile()) {
            Bitmap cached = android.graphics.BitmapFactory.decodeFile(f.getAbsolutePath());
            if (cached != null) return cached;
        }
        Bitmap drawn = draw(ctx, scene);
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

    private static Bitmap draw(Context ctx, String scene) {
        if ("closet".equals(scene)) return Closet.render(ctx);
        try {
            Bitmap b = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(b);
            switch (scene) {
                case "glass": glass(ctx, c); break;
                case "metal": metal(ctx, c); break;
                case "cinema": cinema(ctx, c); break;
                case "neon": neon(ctx, c); break;
                case "redcarpet": redcarpet(ctx, c); break;
                default: glass(ctx, c); break;
            }
            return b;
        } catch (Throwable t) {
            return null;
        }
    }

    private static Paint p() {
        return new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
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
     * 1. Liquid Glass: Optical sapphire-crystal atrium with architectural fluted glass ribs,
     * glacial aurora light caustics, crisp horizon refraction plane, and sculpted peripheral lenses.
     */
    private static void glass(Context ctx, Canvas c) {
        Bitmap base = PosterCache.decodeAsset(ctx, "themes/glass.webp", W, H);
        if (base == null) base = PosterCache.decodeAsset(ctx, "themes/glass.jpg", W, H);
        if (base != null) {
            c.drawBitmap(base, null, new RectF(0, 0, W, H), p());
            Paint tint = p();
            tint.setShader(new LinearGradient(0, 0, W, H,
                    new int[]{Color.argb(148, 4, 12, 28), Color.argb(104, 7, 22, 46), Color.argb(165, 3, 8, 19)},
                    new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, W, H, tint);
        } else {
            Paint bg = p();
            bg.setShader(new LinearGradient(0, 0, W, H,
                    new int[]{Color.parseColor("#040A16"), Color.parseColor("#0B1D3A"), Color.parseColor("#050D1C")},
                    new float[]{0f, 0.52f, 1f}, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, W, H, bg);
        }

        PerformanceProfile.Tier tier = PerformanceProfile.tier(ctx);

        // Glacial aurora light field
        glow(c, W * 0.16f, H * 0.18f, W * 0.44f, Color.argb(74, 56, 189, 248));
        glow(c, W * 0.85f, H * 0.70f, W * 0.48f, Color.argb(56, 129, 140, 248));
        glow(c, W * 0.50f, H * 0.10f, W * 0.36f, Color.argb(48, 224, 242, 254));
        glow(c, W * 0.50f, H * 0.72f, W * 0.42f, Color.argb(34, 125, 211, 252));

        // Architectural beveled crystal panes flanking left & right walls
        drawCrystalSlab(c, -W * 0.04f, H * 0.09f, W * 0.21f, H * 0.82f, -10f);
        drawCrystalSlab(c, W * 0.83f, H * 0.07f, W * 0.22f, H * 0.86f, 10.5f);

        // Subtle vertical optical refraction flutes along outer studio walls
        Paint flute = p();
        float[] xs = {W * 0.04f, W * 0.072f, W * 0.105f, W * 0.895f, W * 0.928f, W * 0.96f};
        for (float fx : xs) {
            flute.setShader(new LinearGradient(fx - 10f, 0, fx + 10f, 0,
                    new int[]{Color.TRANSPARENT, Color.argb(26, 224, 242, 254), Color.argb(12, 165, 180, 252), Color.TRANSPARENT},
                    new float[]{0f, 0.38f, 0.68f, 1f}, Shader.TileMode.CLAMP));
            c.drawRect(fx - 10f, 0, fx + 10f, H, flute);
        }

        // Reflective crystal gallery floor bounce below shelf line
        Paint floor = p();
        floor.setShader(new LinearGradient(0, H * 0.68f, 0, H,
                new int[]{Color.TRANSPARENT, Color.argb(46, 56, 189, 248), Color.argb(165, 3, 7, 16)},
                new float[]{0f, 0.28f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(0, H * 0.68f, W, H, floor);

        // Peripheral refractive glass lenses (kept strictly in outer margins)
        float[][] drops = tier == PerformanceProfile.Tier.LOW
                ? new float[][]{{W * 0.952f, H * 0.50f, H * 0.092f}, {W * 0.036f, H * 0.60f, H * 0.068f}}
                : new float[][]{{W * 0.952f, H * 0.50f, H * 0.095f}, {W * 0.036f, H * 0.60f, H * 0.072f},
                        {W * 0.968f, H * 0.84f, H * 0.048f}, {W * 0.022f, H * 0.90f, H * 0.040f},
                        {W * 0.974f, H * 0.25f, H * 0.032f}};

        for (float[] d : drops) {
            float x = d[0], y = d[1], r = d[2];
            Paint shadow = p();
            shadow.setShader(new RadialGradient(x + r * 0.14f, y + r * 0.20f, r * 1.18f,
                    new int[]{Color.argb(72, 0, 6, 22), Color.argb(22, 0, 8, 28), Color.TRANSPARENT},
                    new float[]{0f, 0.68f, 1f}, Shader.TileMode.CLAMP));
            c.drawCircle(x + r * 0.14f, y + r * 0.20f, r * 1.18f, shadow);

            Paint body = p();
            body.setShader(new RadialGradient(x - r * 0.30f, y - r * 0.34f, r * 1.38f,
                    new int[]{Color.argb(92, 255, 255, 255), Color.argb(26, 186, 230, 253),
                            Color.argb(44, 56, 189, 248), Color.argb(62, 99, 102, 241)},
                    new float[]{0f, 0.44f, 0.82f, 1f}, Shader.TileMode.CLAMP));
            c.drawCircle(x, y, r, body);

            Paint rim = p();
            rim.setStyle(Paint.Style.STROKE);
            rim.setStrokeWidth(Math.max(1.6f, r * 0.024f));
            rim.setShader(new LinearGradient(x - r, y - r, x + r, y + r,
                    new int[]{Color.argb(230, 255, 255, 255), Color.argb(128, 125, 211, 252),
                            Color.argb(92, 165, 180, 252), Color.argb(55, 255, 255, 255)},
                    new float[]{0f, 0.38f, 0.72f, 1f}, Shader.TileMode.CLAMP));
            c.drawCircle(x, y, r, rim);

            Paint spec = p();
            spec.setColor(Color.argb(200, 255, 255, 255));
            c.drawOval(new RectF(x - r * 0.56f, y - r * 0.70f, x - r * 0.18f, y - r * 0.46f), spec);
        }

        vignette(c, 125, 2, 7, 18);
    }

    private static void drawCrystalSlab(Canvas c, float x, float y, float w, float h, float deg) {
        c.save();
        c.rotate(deg, x + w * 0.5f, y + h * 0.5f);
        RectF r = new RectF(x, y, x + w, y + h);
        Paint fill = p();
        fill.setShader(new LinearGradient(x, y, x + w, y + h,
                new int[]{Color.argb(32, 224, 242, 254), Color.argb(10, 56, 189, 248), Color.argb(24, 165, 180, 252)},
                new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
        c.drawRoundRect(r, 44f, 44f, fill);

        Paint edge = p();
        edge.setStyle(Paint.Style.STROKE);
        edge.setStrokeWidth(1.9f);
        edge.setShader(new LinearGradient(x, y, x + w, y + h,
                new int[]{Color.argb(118, 255, 255, 255), Color.argb(56, 125, 211, 252), Color.argb(66, 165, 180, 252)},
                new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
        c.drawRoundRect(r, 44f, 44f, edge);
        c.restore();
    }

    /**
     * 2. Metallic: Leica / Bang & Olufsen anodized gunmetal titanium acoustic studio.
     * Fluted side acoustic slats, precision CNC champagne micro-bevels, warm recessed top gallery slot,
     * and ultra-fine anisotropic horizontal brushing.
     */
    private static void metal(Context ctx, Canvas c) {
        PerformanceProfile.Tier tier = PerformanceProfile.tier(ctx);

        Paint bg = p();
        bg.setShader(new LinearGradient(0, 0, 0, H,
                new int[]{Color.parseColor("#2A2E35"), Color.parseColor("#1C2026"),
                        Color.parseColor("#13161B"), Color.parseColor("#0C0E12")},
                new float[]{0f, 0.36f, 0.72f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, W, H, bg);

        // Dual anisotropic studio sheen bands (warm champagne + cool platinum)
        Paint band1 = p();
        band1.setShader(new LinearGradient(0, 0, W, H * 0.85f,
                new int[]{Color.TRANSPARENT, Color.argb(38, 214, 184, 140), Color.argb(72, 248, 250, 252),
                        Color.argb(30, 203, 213, 225), Color.TRANSPARENT},
                new float[]{0.14f, 0.33f, 0.44f, 0.56f, 0.76f}, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, W, H, band1);

        // Bang & Olufsen style machined vertical acoustic slats flanking left & right edges
        Paint slat = p();
        for (int side = 0; side < 2; side++) {
            float startX = side == 0 ? 0f : W * 0.905f;
            float endX = side == 0 ? W * 0.095f : W;
            for (float sx = startX; sx < endX; sx += 16f) {
                slat.setShader(new LinearGradient(sx, 0, sx + 14f, 0,
                        new int[]{Color.argb(145, 5, 6, 9), Color.argb(52, 214, 184, 140),
                                Color.argb(30, 248, 250, 252), Color.argb(155, 4, 5, 8)},
                        new float[]{0f, 0.28f, 0.62f, 1f}, Shader.TileMode.CLAMP));
                c.drawRect(sx, 0, sx + 14f, H, slat);
            }
            // Inner wall recess shadow separating slats from center titanium monolith
            float seamX = side == 0 ? endX : startX;
            Paint recess = p();
            recess.setShader(new LinearGradient(seamX, 0, side == 0 ? seamX + 42f : seamX - 42f, 0,
                    Color.argb(135, 0, 0, 0), Color.TRANSPARENT, Shader.TileMode.CLAMP));
            c.drawRect(Math.min(seamX, side == 0 ? seamX + 42f : seamX - 42f), 0,
                    Math.max(seamX, side == 0 ? seamX + 42f : seamX - 42f), H, recess);
        }

        // Ultra-fine horizontal brushed titanium grain across central monolith
        int grainCount = tier == PerformanceProfile.Tier.LOW ? 50 : (tier == PerformanceProfile.Tier.MID ? 220 : 420);
        Random r = new Random(29);
        Paint line = new Paint();
        line.setStrokeWidth(1.0f);
        for (int i = 0; i < grainCount; i++) {
            float y = r.nextFloat() * H;
            int a = 4 + r.nextInt(10);
            line.setColor(r.nextBoolean() ? Color.argb(a, 245, 242, 236) : Color.argb(a, 0, 0, 0));
            float x0 = W * 0.095f + r.nextInt(W / 5);
            float x1 = Math.min(W * 0.905f, x0 + W * 0.45f + r.nextInt(W / 3));
            c.drawLine(x0, y, x1, y, line);
        }

        // Recessed studio gallery top light slot & warm champagne floor bounce
        glow(c, W * 0.5f, -H * 0.08f, W * 0.48f, Color.argb(56, 238, 224, 200));
        glow(c, W * 0.5f, H * 0.72f, W * 0.40f, Color.argb(26, 214, 184, 140));

        // Precision CNC architectural panel grooves (champagne chamfer + deep AO shadow)
        Paint grooveDark = p();
        grooveDark.setStrokeWidth(2.0f);
        grooveDark.setColor(Color.argb(185, 4, 5, 8));
        Paint grooveSpec = p();
        grooveSpec.setStrokeWidth(1.25f);
        grooveSpec.setShader(new LinearGradient(W * 0.095f, 0, W * 0.905f, 0,
                new int[]{Color.argb(20, 255, 255, 255), Color.argb(135, 214, 184, 140),
                        Color.argb(165, 248, 250, 252), Color.argb(20, 255, 255, 255)},
                new float[]{0f, 0.34f, 0.66f, 1f}, Shader.TileMode.CLAMP));

        for (float y : new float[]{H * 0.21f, H * 0.77f}) {
            c.drawLine(W * 0.095f, y, W * 0.905f, y, grooveDark);
            c.drawLine(W * 0.095f, y + 2.0f, W * 0.905f, y + 2.0f, grooveSpec);
        }

        vignette(c, 130, 5, 6, 9);
    }

    /**
     * 3. Cinema Hall: Historic proscenium movie palace composited over themes/cinema.webp
     * with warm tungsten projector light cones, floating golden motes, velvet framing & brass floor bounce.
     */
    private static void cinema(Context ctx, Canvas c) {
        PerformanceProfile.Tier tier = PerformanceProfile.tier(ctx);
        Bitmap base = PosterCache.decodeAsset(ctx, "themes/cinema.webp", W, H);
        if (base != null) {
            c.drawBitmap(base, null, new RectF(0, 0, W, H), p());
            // Rich theatrical grading: preserve the historic velvet auditorium while ensuring crisp UI contrast
            Paint grade = p();
            grade.setShader(new LinearGradient(0, 0, 0, H,
                    new int[]{Color.argb(150, 14, 2, 4), Color.argb(88, 22, 4, 7),
                            Color.argb(112, 18, 3, 6), Color.argb(190, 8, 1, 3)},
                    new float[]{0f, 0.34f, 0.68f, 1f}, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, W, H, grade);
        } else {
            Paint bg = p();
            bg.setShader(new LinearGradient(0, 0, 0, H,
                    new int[]{Color.parseColor("#180306"), Color.parseColor("#2A060B"), Color.parseColor("#0D0204")},
                    new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, W, H, bg);
        }

        // Symmetrical warm tungsten auditorium sconce & proscenium light cones
        drawLightBeam(c, W * 0.22f, -H * 0.06f, W * 0.08f, H * 0.85f, W * 0.44f, H * 0.85f,
                Color.argb(44, 245, 198, 108));
        drawLightBeam(c, W * 0.78f, -H * 0.06f, W * 0.56f, H * 0.85f, W * 0.92f, H * 0.85f,
                Color.argb(44, 245, 198, 108));

        // Central warm proscenium stage wash & subtle brass under-shelf reflection
        glow(c, W * 0.50f, H * 0.32f, W * 0.45f, Color.argb(42, 242, 186, 73));
        glow(c, W * 0.50f, H * 0.74f, W * 0.42f, Color.argb(34, 185, 28, 28));

        // Subtle golden airborne dust motes caught in the cinema projector light
        Random r = new Random(1954);
        int motes = tier == PerformanceProfile.Tier.LOW ? 18 : 44;
        Paint moteP = p();
        for (int i = 0; i < motes; i++) {
            float mx = W * 0.14f + r.nextFloat() * W * 0.72f;
            float my = H * 0.08f + r.nextFloat() * H * 0.62f;
            float mr = 1.2f + r.nextFloat() * 2.8f;
            moteP.setColor(Color.argb(38 + r.nextInt(52), 255, 224, 152));
            c.drawCircle(mx, my, mr, moteP);
        }

        // Fine brushed antique-brass proscenium hairline framing top & bottom stage edges
        Paint brassLine = p();
        brassLine.setStrokeWidth(1.5f);
        brassLine.setShader(new LinearGradient(W * 0.10f, 0, W * 0.90f, 0,
                new int[]{Color.TRANSPARENT, Color.argb(72, 242, 186, 73), Color.argb(105, 255, 228, 160),
                        Color.argb(72, 242, 186, 73), Color.TRANSPARENT},
                new float[]{0f, 0.25f, 0.50f, 0.75f, 1f}, Shader.TileMode.CLAMP));
        c.drawLine(W * 0.10f, H * 0.024f, W * 0.90f, H * 0.024f, brassLine);

        if (tier != PerformanceProfile.Tier.LOW) drawFilmGrain(c, r, 14000, 7, 9);
        vignette(c, 165, 10, 1, 3);
    }

    /**
     * 4. Neon Night: Rainy Tokyo-Noir / Blade Runner 2049 wet-glass penthouse atmosphere.
     * Brutalist obsidian towers, rain-beaded architectural window flanks, warm sodium & cyan/rose
     * wet-surface reflections, and soft anamorphic bokeh.
     */
    private static void neon(Context ctx, Canvas c) {
        PerformanceProfile.Tier tier = PerformanceProfile.tier(ctx);
        Random r = new Random(2049);

        Paint sky = p();
        sky.setShader(new LinearGradient(0, 0, 0, H,
                new int[]{Color.parseColor("#040611"), Color.parseColor("#0A0B1E"),
                        Color.parseColor("#120922"), Color.parseColor("#040610")},
                new float[]{0f, 0.42f, 0.70f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, W, H, sky);

        // Volumetric neon atmospheric mist
        glow(c, W * 0.13f, H * 0.34f, W * 0.42f, Color.argb(76, 34, 211, 238));
        glow(c, W * 0.87f, H * 0.30f, W * 0.44f, Color.argb(82, 244, 63, 94));
        glow(c, W * 0.50f, H * 0.67f, W * 0.40f, Color.argb(44, 245, 158, 11));

        // Architectural brutalist skyline silhouettes framing margins
        float horizon = H * 0.68f;
        Paint tower = p();
        Paint win = p();
        int[][] buildings = {
                {0, 195, 140}, {165, 295, 205}, {278, 422, 315},
                {1488, 1652, 285}, {1630, 1785, 185}, {1758, 1920, 125}
        };
        for (int[] b : buildings) {
            float bx0 = b[0], bx1 = b[1], bTop = b[2];
            tower.setShader(new LinearGradient(bx0, bTop, bx1, horizon,
                    Color.argb(220, 8, 11, 24), Color.argb(245, 3, 5, 12), Shader.TileMode.CLAMP));
            c.drawRect(bx0, bTop, bx1, horizon, tower);

            Paint bRim = p();
            bRim.setStrokeWidth(1.6f);
            bRim.setColor(bx0 < W / 2f ? Color.argb(95, 34, 211, 238) : Color.argb(95, 244, 63, 94));
            c.drawLine(bx0 < W / 2f ? bx1 : bx0, bTop, bx0 < W / 2f ? bx1 : bx0, horizon, bRim);

            for (float wy = bTop + 26; wy < horizon - 30; wy += 24) {
                if (r.nextFloat() < 0.45f) continue;
                float wx0 = bx0 + 16 + r.nextInt(Math.max(12, (int) (bx1 - bx0 - 44)));
                float ww = 14 + r.nextInt(26);
                int wc = r.nextFloat() < 0.48f ? Color.argb(90, 253, 224, 150)
                        : (r.nextBoolean() ? Color.argb(102, 34, 211, 238) : Color.argb(102, 244, 63, 94));
                win.setColor(wc);
                c.drawRect(wx0, wy, Math.min(bx1 - 10, wx0 + ww), wy + 4f, win);
            }
        }

        // Wet-obsidian reflective foreground terrace below horizon
        Paint wet = p();
        wet.setShader(new LinearGradient(0, horizon, 0, H,
                new int[]{Color.argb(220, 10, 9, 24), Color.argb(248, 4, 5, 12)},
                new float[]{0f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(0, horizon, W, H, wet);

        // Vertical wet-surface neon reflections
        int streaks = tier == PerformanceProfile.Tier.LOW ? 16 : 36;
        Paint refl = p();
        for (int i = 0; i < streaks; i++) {
            float rx = r.nextFloat() * W;
            float rw = 2f + r.nextFloat() * 7f;
            float rh = 60f + r.nextFloat() * (H - horizon - 36f);
            int col = (rx < W * 0.44f) ? Color.argb(48, 34, 211, 238)
                    : (rx > W * 0.56f ? Color.argb(52, 244, 63, 94) : Color.argb(38, 251, 191, 36));
            refl.setShader(new LinearGradient(rx, horizon, rx, horizon + rh, col, Color.TRANSPARENT, Shader.TileMode.CLAMP));
            c.drawRect(rx, horizon + 4, rx + rw, horizon + rh, refl);
        }

        // Subtle diagonal rain streaks along outer glass edges
        int rainCount = tier == PerformanceProfile.Tier.LOW ? 18 : 48;
        Paint rain = p();
        rain.setStrokeWidth(1.2f);
        for (int i = 0; i < rainCount; i++) {
            float rx = r.nextBoolean() ? (r.nextFloat() * W * 0.24f) : (W * 0.76f + r.nextFloat() * W * 0.24f);
            float ry = r.nextFloat() * H * 0.85f;
            float len = 26f + r.nextFloat() * 64f;
            rain.setColor(rx < W * 0.5f ? Color.argb(32, 165, 243, 252) : Color.argb(32, 253, 164, 175));
            c.drawLine(rx, ry, rx - len * 0.14f, ry + len, rain);
        }

        // Soft out-of-focus cinematic rain-glass bokeh orbs in outer margins
        int bokehCount = tier == PerformanceProfile.Tier.LOW ? 12 : (tier == PerformanceProfile.Tier.MID ? 28 : 44);
        for (int i = 0; i < bokehCount; i++) {
            float bx = r.nextBoolean() ? (r.nextFloat() * W * 0.28f) : (W * 0.72f + r.nextFloat() * W * 0.28f);
            float by = r.nextFloat() * H * 0.90f;
            float br = 12f + r.nextFloat() * 44f;
            int col = i % 3 == 0 ? Color.argb(44, 34, 211, 238)
                    : (i % 3 == 1 ? Color.argb(46, 244, 63, 94) : Color.argb(34, 253, 224, 150));
            glow(c, bx, by, br, col);
        }

        // Anamorphic horizon light seam
        Paint hz = p();
        hz.setShader(new LinearGradient(0, horizon - 3f, 0, horizon + 5f,
                new int[]{Color.TRANSPARENT, Color.argb(128, 244, 63, 94), Color.argb(78, 34, 211, 238), Color.TRANSPARENT},
                new float[]{0f, 0.42f, 0.65f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(0, horizon - 3f, W, horizon + 5f, hz);

        vignette(c, 145, 3, 4, 12);
    }

    /**
     * 5. Red Carpet: Cannes / Academy Awards premiere gala salon composited over themes/redcarpet.webp
     * with crossed champagne gold spotlight beams, subtle flash bokeh & royal crimson floor depth.
     */
    private static void redcarpet(Context ctx, Canvas c) {
        PerformanceProfile.Tier tier = PerformanceProfile.tier(ctx);
        Bitmap base = PosterCache.decodeAsset(ctx, "themes/redcarpet.webp", W, H);
        if (base != null) {
            c.drawBitmap(base, null, new RectF(0, 0, W, H), p());
            Paint grade = p();
            grade.setShader(new LinearGradient(0, 0, 0, H,
                    new int[]{Color.argb(145, 20, 2, 6), Color.argb(92, 34, 4, 10),
                            Color.argb(118, 28, 3, 8), Color.argb(195, 11, 1, 4)},
                    new float[]{0f, 0.36f, 0.70f, 1f}, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, W, H, grade);
        } else {
            Paint bg = p();
            bg.setShader(new LinearGradient(0, 0, 0, H,
                    new int[]{Color.parseColor("#240309"), Color.parseColor("#38050F"), Color.parseColor("#120104")},
                    new float[]{0f, 0.46f, 1f}, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, W, H, bg);
        }

        // Crossed gala champagne-gold spotlight shafts
        drawLightBeam(c, W * 0.10f, -H * 0.08f, W * 0.36f, H * 0.90f, W * 0.68f, H * 0.90f,
                Color.argb(38, 255, 224, 130));
        drawLightBeam(c, W * 0.90f, -H * 0.08f, W * 0.32f, H * 0.90f, W * 0.64f, H * 0.90f,
                Color.argb(38, 255, 224, 130));

        // Royal crimson ambient velvet warmth + champagne upper crown glow
        glow(c, W * 0.50f, H * 0.14f, W * 0.40f, Color.argb(48, 255, 224, 130));
        glow(c, W * 0.50f, H * 0.78f, W * 0.48f, Color.argb(46, 220, 38, 38));

        // Subtle out-of-focus gala camera flash bokeh in upper left & right flanks
        Random r = new Random(1929);
        int flashes = tier == PerformanceProfile.Tier.LOW ? 10 : 24;
        for (int i = 0; i < flashes; i++) {
            float fx = r.nextBoolean() ? (W * 0.02f + r.nextFloat() * W * 0.24f) : (W * 0.74f + r.nextFloat() * W * 0.24f);
            float fy = H * 0.10f + r.nextFloat() * H * 0.56f;
            float fr = 10f + r.nextFloat() * 34f;
            glow(c, fx, fy, fr, i % 2 == 0 ? Color.argb(42, 255, 240, 188) : Color.argb(30, 255, 255, 255));
        }

        // Gilded champagne-gold horizontal gala trim accent near upper cornice
        Paint goldTrim = p();
        goldTrim.setStrokeWidth(1.6f);
        goldTrim.setShader(new LinearGradient(W * 0.08f, 0, W * 0.92f, 0,
                new int[]{Color.TRANSPARENT, Color.argb(85, 255, 224, 130), Color.argb(128, 255, 248, 214),
                        Color.argb(85, 255, 224, 130), Color.TRANSPARENT},
                new float[]{0f, 0.28f, 0.50f, 0.72f, 1f}, Shader.TileMode.CLAMP));
        c.drawLine(W * 0.08f, H * 0.024f, W * 0.92f, H * 0.024f, goldTrim);

        if (tier != PerformanceProfile.Tier.LOW) drawFilmGrain(c, r, 14000, 8, 9);
        vignette(c, 165, 14, 1, 4);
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
