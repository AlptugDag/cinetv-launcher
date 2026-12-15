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
 * Architectural rooms drawn procedurally at full 1920x1080 studio resolution and cached on disk.
 * Redesigned from an art director's eye in ART_VERSION 4:
 * - cinetv: Obsidian editorial cinema studio with warm ruby & sapphire volumetric key lights
 * - glass:  Kyant0 architectural liquid-crystal refractive glass slabs, caustics & lens droplets
 * - metal:  Leica / Bang & Olufsen anodized brushed titanium monolith with champagne studio seam
 * - neon:   Rainy Tokyo-Noir / Blade Runner 2049 wet-glass skyline bokeh & atmospheric mist
 */
final class ThemeArt {
    static final int W = 1920, H = 1080;

    private ThemeArt() {}

    /** Bump when a scene's drawing changes, so TVs redraw their cached copy. */
    private static final int ART_VERSION = 4;

    static Bitmap render(Context ctx, String scene) {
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
                case "cinetv": cinetv(ctx, c); break;
                case "glass": glass(ctx, c); break;
                case "metal": metal(ctx, c); break;
                case "neon": neon(ctx, c); break;
                default: return null;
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

    /**
     * Alptug Default Studio: deep obsidian editorial room with sculpted sapphire & cinema-ruby
     * studio key lighting and a whisper-thin horizon stage reflection.
     */
    private static void cinetv(Context ctx, Canvas c) {
        Paint bg = p();
        bg.setShader(new LinearGradient(0, 0, W, H,
                new int[]{Color.parseColor("#080912"), Color.parseColor("#0D0A16"), Color.parseColor("#06070C")},
                new float[]{0f, 0.52f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, W, H, bg);

        // Volumetric studio key light pools (restrained & high-contrast so posters pop)
        glow(c, W * 0.20f, H * 0.14f, W * 0.44f, Color.argb(66, 56, 189, 248));
        glow(c, W * 0.84f, H * 0.22f, W * 0.46f, Color.argb(68, 225, 29, 72));
        glow(c, W * 0.50f, H * 0.56f, W * 0.48f, Color.argb(40, 124, 58, 237));

        // Architectural studio ceiling wash
        Paint wash = p();
        wash.setShader(new LinearGradient(0, 0, 0, H * 0.34f,
                Color.argb(38, 226, 232, 240), Color.TRANSPARENT, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, W, H * 0.34f, wash);

        // Subtle cinema floor horizon vignette
        Paint floor = p();
        floor.setShader(new LinearGradient(0, H * 0.68f, 0, H,
                Color.TRANSPARENT, Color.argb(175, 2, 3, 7), Shader.TileMode.CLAMP));
        c.drawRect(0, H * 0.68f, W, H, floor);

        // Micro-anodized horizontal stage shimmer line
        Paint line = p();
        line.setStrokeWidth(1.4f);
        line.setShader(new LinearGradient(W * 0.08f, 0, W * 0.92f, 0,
                new int[]{Color.TRANSPARENT, Color.argb(54, 125, 211, 252), Color.argb(72, 244, 63, 94), Color.TRANSPARENT},
                new float[]{0f, 0.35f, 0.68f, 1f}, Shader.TileMode.CLAMP));
        c.drawLine(W * 0.08f, H * 0.665f, W * 0.92f, H * 0.665f, line);
    }

    /**
     * Liquid Glass: Kyant0 architectural crystal slabs, glacial aurora light field,
     * optical prismatic caustics, and sculpted peripheral liquid lens droplets.
     */
    private static void glass(Context ctx, Canvas c) {
        Bitmap base = PosterCache.decodeAsset(ctx, "themes/glass.webp", W, H);
        if (base == null) base = PosterCache.decodeAsset(ctx, "themes/glass.jpg", W, H);
        if (base != null) {
            c.drawBitmap(base, null, new RectF(0, 0, W, H), p());
            // Deepen photo into controlled glacial gallery exposure so UI glass refracts cleanly
            Paint tint = p();
            tint.setShader(new LinearGradient(0, 0, W, H,
                    new int[]{Color.argb(130, 5, 14, 30), Color.argb(95, 8, 22, 46), Color.argb(150, 4, 9, 20)},
                    new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, W, H, tint);
        } else {
            Paint bg = p();
            bg.setShader(new LinearGradient(0, 0, W, H,
                    new int[]{Color.parseColor("#040A16"), Color.parseColor("#0B1D38"), Color.parseColor("#050D1C")},
                    new float[]{0f, 0.52f, 1f}, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, W, H, bg);
        }

        PerformanceProfile.Tier tier = PerformanceProfile.tier(ctx);

        // Aurora optical light field
        glow(c, W * 0.16f, H * 0.20f, W * 0.42f, Color.argb(72, 56, 189, 248));
        glow(c, W * 0.84f, H * 0.72f, W * 0.46f, Color.argb(58, 167, 139, 250));
        glow(c, W * 0.54f, H * 0.14f, W * 0.32f, Color.argb(46, 224, 242, 254));

        // Architectural beveled crystal panes flanking the margins
        drawCrystalSlab(c, -W * 0.04f, H * 0.12f, W * 0.22f, H * 0.78f, -11f);
        drawCrystalSlab(c, W * 0.82f, H * 0.08f, W * 0.24f, H * 0.84f, 12f);

        // Peripheral refractive droplets (kept in margins, never obstructing HUD or DVD covers)
        float[][] drops = tier == PerformanceProfile.Tier.LOW
                ? new float[][]{{W * 0.952f, H * 0.50f, H * 0.095f}, {W * 0.036f, H * 0.60f, H * 0.072f}}
                : new float[][]{{W * 0.952f, H * 0.50f, H * 0.098f}, {W * 0.036f, H * 0.60f, H * 0.075f},
                        {W * 0.968f, H * 0.84f, H * 0.052f}, {W * 0.022f, H * 0.91f, H * 0.042f},
                        {W * 0.976f, H * 0.26f, H * 0.034f}};

        for (float[] d : drops) {
            float x = d[0], y = d[1], r = d[2];
            // Soft caustic ground shadow
            Paint shadow = p();
            shadow.setShader(new RadialGradient(x + r * 0.14f, y + r * 0.20f, r * 1.18f,
                    new int[]{Color.argb(64, 0, 6, 22), Color.argb(20, 0, 8, 28), Color.TRANSPARENT},
                    new float[]{0f, 0.68f, 1f}, Shader.TileMode.CLAMP));
            c.drawCircle(x + r * 0.14f, y + r * 0.20f, r * 1.18f, shadow);

            // Refractive glass lens body
            Paint body = p();
            body.setShader(new RadialGradient(x - r * 0.30f, y - r * 0.34f, r * 1.38f,
                    new int[]{Color.argb(90, 255, 255, 255), Color.argb(24, 186, 230, 253),
                            Color.argb(46, 56, 189, 248), Color.argb(66, 99, 102, 241)},
                    new float[]{0f, 0.44f, 0.82f, 1f}, Shader.TileMode.CLAMP));
            c.drawCircle(x, y, r, body);

            // Chromatic prism rim (cyan top-left -> violet bottom-right)
            Paint rim = p();
            rim.setStyle(Paint.Style.STROKE);
            rim.setStrokeWidth(Math.max(1.6f, r * 0.025f));
            rim.setShader(new LinearGradient(x - r, y - r, x + r, y + r,
                    new int[]{Color.argb(225, 255, 255, 255), Color.argb(120, 125, 211, 252),
                            Color.argb(95, 196, 181, 253), Color.argb(55, 255, 255, 255)},
                    new float[]{0f, 0.38f, 0.72f, 1f}, Shader.TileMode.CLAMP));
            c.drawCircle(x, y, r, rim);

            // Specular catch-light
            Paint spec = p();
            spec.setColor(Color.argb(195, 255, 255, 255));
            c.drawOval(new RectF(x - r * 0.56f, y - r * 0.70f, x - r * 0.18f, y - r * 0.46f), spec);
        }
    }

    private static void drawCrystalSlab(Canvas c, float x, float y, float w, float h, float deg) {
        c.save();
        c.rotate(deg, x + w * 0.5f, y + h * 0.5f);
        RectF r = new RectF(x, y, x + w, y + h);
        Paint fill = p();
        fill.setShader(new LinearGradient(x, y, x + w, y + h,
                new int[]{Color.argb(34, 224, 242, 254), Color.argb(10, 56, 189, 248), Color.argb(26, 167, 139, 250)},
                new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
        c.drawRoundRect(r, 44f, 44f, fill);

        Paint edge = p();
        edge.setStyle(Paint.Style.STROKE);
        edge.setStrokeWidth(2.0f);
        edge.setShader(new LinearGradient(x, y, x + w, y + h,
                new int[]{Color.argb(115, 255, 255, 255), Color.argb(55, 125, 211, 252), Color.argb(70, 196, 181, 253)},
                new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
        c.drawRoundRect(r, 44f, 44f, edge);
        c.restore();
    }

    /**
     * Metallic: Leica / Bang & Olufsen anodized gunmetal titanium monolith.
     * Replaces crude bolts with precision CNC micro-bevels, warm champagne-silver studio reflection,
     * and ultra-fine anisotropic horizontal brushing.
     */
    private static void metal(Context ctx, Canvas c) {
        PerformanceProfile.Tier tier = PerformanceProfile.tier(ctx);

        Paint bg = p();
        bg.setShader(new LinearGradient(0, 0, 0, H,
                new int[]{Color.parseColor("#2A2E35"), Color.parseColor("#1B1E24"),
                        Color.parseColor("#13151A"), Color.parseColor("#0D0F13")},
                new float[]{0f, 0.38f, 0.74f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, W, H, bg);

        // Warm champagne & cool platinum dual anisotropic sheen bands
        Paint band1 = p();
        band1.setShader(new LinearGradient(0, 0, W, H * 0.85f,
                new int[]{Color.TRANSPARENT, Color.argb(34, 214, 184, 140), Color.argb(66, 248, 250, 252),
                        Color.argb(28, 203, 213, 225), Color.TRANSPARENT},
                new float[]{0.16f, 0.34f, 0.44f, 0.55f, 0.74f}, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, W, H, band1);

        // Ultra-fine horizontal brushed titanium grain
        int grainCount = tier == PerformanceProfile.Tier.LOW ? 40 : (tier == PerformanceProfile.Tier.MID ? 180 : 380);
        Random r = new Random(29);
        Paint line = new Paint();
        line.setStrokeWidth(1.0f);
        for (int i = 0; i < grainCount; i++) {
            float y = r.nextFloat() * H;
            int a = 3 + r.nextInt(10);
            line.setColor(r.nextBoolean() ? Color.argb(a, 245, 242, 236) : Color.argb(a, 0, 0, 0));
            float x0 = r.nextInt(W / 4);
            float x1 = x0 + W * 0.55f + r.nextInt(W / 2);
            c.drawLine(x0, y, Math.min(W, x1), y, line);
        }

        // Recessed studio top-slot light bar (inspired by architectural museum galleries)
        glow(c, W * 0.5f, -H * 0.08f, W * 0.48f, Color.argb(46, 236, 224, 204));

        // Precision CNC architectural panel grooves (champagne chamfer + deep AO slot, zero cartoonish bolts)
        Paint grooveDark = p();
        grooveDark.setStrokeWidth(1.8f);
        grooveDark.setColor(Color.argb(175, 4, 5, 8));
        Paint grooveSpec = p();
        grooveSpec.setStrokeWidth(1.2f);
        grooveSpec.setShader(new LinearGradient(0, 0, W, 0,
                new int[]{Color.argb(20, 255, 255, 255), Color.argb(120, 214, 184, 140),
                        Color.argb(150, 248, 250, 252), Color.argb(20, 255, 255, 255)},
                new float[]{0f, 0.35f, 0.65f, 1f}, Shader.TileMode.CLAMP));

        for (float y : new float[]{H * 0.24f, H * 0.77f}) {
            c.drawLine(0, y, W, y, grooveDark);
            c.drawLine(0, y + 1.8f, W, y + 1.8f, grooveSpec);
        }

        // Subtle vertical structural framing bevels at edges
        Paint vGroove = p();
        vGroove.setStrokeWidth(1.2f);
        vGroove.setColor(Color.argb(50, 0, 0, 0));
        c.drawLine(W * 0.045f, 0, W * 0.045f, H, vGroove);
        c.drawLine(W * 0.955f, 0, W * 0.955f, H, vGroove);
    }

    /**
     * Neon Night: Blade Runner 2049 / Wong Kar-Wai Rainy Tokyo-Noir Atmosphere.
     * Completely replaces cliché 2016 synthwave grid/sun with architectural dark-glass towers,
     * warm sodium & electric cyan window bokeh, atmospheric neon mist, and rain-slick reflections.
     */
    private static void neon(Context ctx, Canvas c) {
        PerformanceProfile.Tier tier = PerformanceProfile.tier(ctx);
        Random r = new Random(2049);

        // Deep rainy midnight indigo sky gradient
        Paint sky = p();
        sky.setShader(new LinearGradient(0, 0, 0, H,
                new int[]{Color.parseColor("#040611"), Color.parseColor("#0B0B1E"),
                        Color.parseColor("#130A24"), Color.parseColor("#050712")},
                new float[]{0f, 0.42f, 0.72f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, W, H, sky);

        // Volumetric neon mist pools (electric cyan left, cinema magenta right, warm sodium horizon)
        glow(c, W * 0.14f, H * 0.34f, W * 0.42f, Color.argb(72, 34, 211, 238));
        glow(c, W * 0.86f, H * 0.30f, W * 0.44f, Color.argb(78, 244, 63, 94));
        glow(c, W * 0.50f, H * 0.68f, W * 0.40f, Color.argb(42, 245, 158, 11));

        // Distant architectural brutalist skyline silhouettes (framing left & right margins cleanly)
        float horizon = H * 0.68f;
        Paint tower = p();
        Paint win = p();
        int[][] buildings = {
                {0, 190, 150}, {165, 290, 210}, {275, 420, 320},
                {1490, 1650, 290}, {1630, 1785, 190}, {1760, 1920, 130}
        };
        for (int[] b : buildings) {
            float bx0 = b[0], bx1 = b[1], bTop = b[2];
            tower.setShader(new LinearGradient(bx0, bTop, bx1, horizon,
                    Color.argb(210, 9, 11, 24), Color.argb(240, 4, 6, 14), Shader.TileMode.CLAMP));
            c.drawRect(bx0, bTop, bx1, horizon, tower);

            // Subtle architectural rim edge catching neon bounce
            Paint bRim = p();
            bRim.setStrokeWidth(1.5f);
            bRim.setColor(bx0 < W / 2f ? Color.argb(85, 34, 211, 238) : Color.argb(85, 244, 63, 94));
            c.drawLine(bx0 < W / 2f ? bx1 : bx0, bTop, bx0 < W / 2f ? bx1 : bx0, horizon, bRim);

            // Lit architectural window slits
            for (float wy = bTop + 26; wy < horizon - 30; wy += 24) {
                if (r.nextFloat() < 0.45f) continue;
                float wx0 = bx0 + 16 + r.nextInt(Math.max(12, (int) (bx1 - bx0 - 44)));
                float ww = 14 + r.nextInt(26);
                int wc = r.nextFloat() < 0.48f ? Color.argb(85, 253, 224, 150)
                        : (r.nextBoolean() ? Color.argb(95, 34, 211, 238) : Color.argb(95, 244, 63, 94));
                win.setColor(wc);
                c.drawRect(wx0, wy, Math.min(bx1 - 10, wx0 + ww), wy + 4f, win);
            }
        }

        // Wet-asphalt reflective foreground plane
        Paint wet = p();
        wet.setShader(new LinearGradient(0, horizon, 0, H,
                new int[]{Color.argb(215, 12, 10, 26), Color.argb(245, 5, 6, 14)},
                new float[]{0f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(0, horizon, W, H, wet);

        // Vertical wet-surface neon reflections below horizon
        int streaks = tier == PerformanceProfile.Tier.LOW ? 14 : 32;
        Paint refl = p();
        for (int i = 0; i < streaks; i++) {
            float rx = r.nextFloat() * W;
            float rw = 2f + r.nextFloat() * 7f;
            float rh = 60f + r.nextFloat() * (H - horizon - 40f);
            int col = (rx < W * 0.45f) ? Color.argb(46, 34, 211, 238)
                    : (rx > W * 0.58f ? Color.argb(48, 244, 63, 94) : Color.argb(36, 251, 191, 36));
            refl.setShader(new LinearGradient(rx, horizon, rx, horizon + rh, col, Color.TRANSPARENT, Shader.TileMode.CLAMP));
            c.drawRect(rx, horizon + 4, rx + rw, horizon + rh, refl);
        }

        // Soft out-of-focus cinematic rain-glass bokeh orbs
        int bokehCount = tier == PerformanceProfile.Tier.LOW ? 12 : (tier == PerformanceProfile.Tier.MID ? 26 : 42);
        for (int i = 0; i < bokehCount; i++) {
            // Favor left/right edges so center remains razor-clean for DVD covers
            float bx = r.nextBoolean() ? (r.nextFloat() * W * 0.30f) : (W * 0.70f + r.nextFloat() * W * 0.30f);
            float by = r.nextFloat() * H * 0.90f;
            float br = 12f + r.nextFloat() * 44f;
            int col = i % 3 == 0 ? Color.argb(42, 34, 211, 238)
                    : (i % 3 == 1 ? Color.argb(44, 244, 63, 94) : Color.argb(34, 253, 224, 150));
            glow(c, bx, by, br, col);
        }

        // Subtle anamorphic horizon light seam
        Paint hz = p();
        hz.setShader(new LinearGradient(0, horizon - 3f, 0, horizon + 5f,
                new int[]{Color.TRANSPARENT, Color.argb(120, 244, 63, 94), Color.argb(70, 34, 211, 238), Color.TRANSPARENT},
                new float[]{0f, 0.42f, 0.65f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(0, horizon - 3f, W, horizon + 5f, hz);
    }
}
