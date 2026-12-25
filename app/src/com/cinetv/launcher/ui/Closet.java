package com.cinetv.launcher.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;

import java.io.File;
import java.io.FileOutputStream;
import java.util.Random;

/**
 * The "Film Closet" room (VERSION 8): a bright, museum-grade off-white ("kirli beyaz") Criterion
 * archival collector's gallery. Warm chalk-plaster & matte alabaster cabinetry, crisp off-white
 * lacquered shelf lips, diffused daylight gallery track spots, archival cloth/linen collector
 * spines with catalog numbering, authentic lens depth-of-field on side walls, and fine 35mm grain.
 */
final class Closet {
    private static final int W = 1920, H = 1080;
    private static final int VERSION = 12;

    private static final String[] TITLES = {
            "Seven Samurai", "8½", "The Seventh Seal", "Persona", "Rashomon", "Tokyo Story", "Wild Strawberries",
            "La Dolce Vita", "Breathless", "The 400 Blows", "Ugetsu", "Ikiru", "Playtime", "Stalker", "Andrei Rublev",
            "Chungking Express", "In the Mood for Love", "Paris, Texas", "Eraserhead", "Harakiri", "Yojimbo",
            "Fanny and Alexander", "L'Avventura", "Pierrot le Fou", "Contempt", "The Rules of the Game",
            "Grand Illusion", "M", "Metropolis", "Solaris", "Uzak", "Kış Uykusu", "Close-Up", "Taste of Cherry",
            "Three Colors: Blue", "The Double Life of Véronique", "Cléo from 5 to 7", "Late Spring", "High and Low",
            "Ran", "Days of Heaven", "Badlands", "Le Samouraï", "Army of Shadows", "Amarcord", "Nights of Cabiria",
            "Bicycle Thieves", "Umberto D.", "The Leopard", "Black Orpheus", "Kes", "Ivan's Childhood", "Mirror",
            "Floating Weeds", "Sansho the Bailiff", "Woman in the Dunes", "Kwaidan", "Onibaba", "Tampopo",
            "Jules and Jim", "Last Year at Marienbad", "Hiroshima mon amour", "Au hasard Balthazar", "Pickpocket",
            "Diary of a Country Priest", "The Battle of Algiers", "Z", "The Conformist", "Brief Encounter",
            "The Third Man", "Black Narcissus", "Kind Hearts and Coronets", "Ordet", "Vampyr", "Autumn Sonata",
            "Cries and Whispers", "Through a Glass Darkly", "Winter Light", "Shoah", "Nashville", "Mikey and Nicky",
            "Night of the Living Dead", "Eyes Without a Face", "Les Diaboliques", "Wages of Fear", "Mon oncle",
            "Monsieur Hulot's Holiday", "Thieves' Highway", "Rififi", "Bob le flambeur", "Masculin féminin",
            "Two or Three Things I Know About Her", "Vivre sa vie", "A Brighter Summer Day", "Yi Yi", "Taipei Story",
            "Fallen Angels", "Happy Together", "Days of Being Wild", "Tokyo Drifter", "Branded to Kill"};

    /** Gallery archival spines: off-white cotton rag, chalk linen, cool slate, charcoal, navy, sage, muted crimson. */
    private static final int[] SPINES = {
            0xFFF1EEE7, 0xFFE6E2D8, 0xFF2B2E33, 0xFF3E424A, 0xFFDBD6CA, 0xFF8C2D36, 0xFF2B4668,
            0xFFC8C2B5, 0xFF365947, 0xFF564463, 0xFFEFECE4, 0xFF6B7B84, 0xFFD5D0C5, 0xFF474B52,
            0xFFA8A399, 0xFF3A4957, 0xFFE8E4DA, 0xFF22252A, 0xFFF5F2EB, 0xFF6F2933
    };

    private Closet() {}

    static Bitmap render(Context ctx) {
        boolean ultraLow = com.cinetv.launcher.device.PerformanceProfile.ultraLowRam(ctx);
        boolean lowMem = com.cinetv.launcher.device.PerformanceProfile.lowMemory(ctx);
        int targetW = com.cinetv.launcher.device.PerformanceProfile.wallpaperMaxWidthFor(ultraLow, lowMem);
        int targetH = com.cinetv.launcher.device.PerformanceProfile.wallpaperMaxHeightFor(ultraLow, lowMem);
        Bitmap.Config cfg = ultraLow ? Bitmap.Config.RGB_565 : Bitmap.Config.ARGB_8888;
        File cached = new File(ctx.getCacheDir(), "closet-v" + VERSION + "-" + targetW + "x" + targetH + ".png");
        if (cached.isFile()) {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inPreferredConfig = cfg;
            Bitmap b = BitmapFactory.decodeFile(cached.getPath(), o);
            if (b != null) return b;
        }
        try {
            Bitmap out = Bitmap.createBitmap(targetW, targetH, cfg);
            draw(ctx, out, ultraLow);
            if (!ultraLow) {
                ThemeArt.applyTriangularDither(out);
            }
            try (FileOutputStream f = new FileOutputStream(cached)) {
                out.compress(Bitmap.CompressFormat.PNG, 100, f);
            } catch (Throwable ignored) {
            }
            return out;
        } catch (Throwable t) {
            return null;
        }
    }

    private static Paint p() {
        return new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
    }

    private static final float BL = W * 0.24f, BR = W * 0.76f, BT = H * 0.06f, BB = H * 0.92f;
    private static final float VX = W / 2f, VY = H * 0.47f;
    private static final int LEVELS = 7;

    private static void draw(Context ctx, Bitmap out, boolean ultraLow) {
        Canvas c = new Canvas(out);
        int ow = out.getWidth(), oh = out.getHeight();
        c.scale(ow / (float) W, oh / (float) H);
        Bitmap photo = com.cinetv.launcher.service.PosterCache.decodeAsset(ctx, "themes/closet.webp", ow, oh);
        if (photo != null && !photo.isRecycled()) {
            c.drawBitmap(photo, null, new RectF(0, 0, W, H), p());
            // Subtle architectural depth veil so foreground 3D DVD cases & UI stand out cleanly in front of the Criterion Closet
            Paint veil = p();
            veil.setShader(new LinearGradient(0, 0, 0, H,
                    new int[]{Color.argb(72, 6, 7, 10), Color.argb(28, 8, 9, 12), Color.argb(96, 5, 6, 9)},
                    new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, W, H, veil);
            return;
        }
        Random r = new Random(1937);

        c.drawColor(Color.parseColor("#DCD7CD"));

        // Luminous off-white ("kirli beyaz") architectural plaster ceiling
        Paint ceil = p();
        ceil.setShader(new LinearGradient(0, 0, 0, BT,
                Color.parseColor("#CFCAC0"), Color.parseColor("#EDEAE2"), Shader.TileMode.CLAMP));
        Path cp = new Path();
        cp.moveTo(0, 0); cp.lineTo(W, 0); cp.lineTo(BR, BT); cp.lineTo(BL, BT); cp.close();
        c.drawPath(cp, ceil);

        // Pale honed travertine / limestone gallery floor (zero brown)
        Paint floor = p();
        floor.setShader(new LinearGradient(0, BB, 0, H,
                Color.parseColor("#D8D3C8"), Color.parseColor("#B8B2A6"), Shader.TileMode.CLAMP));
        Path fp = new Path();
        fp.moveTo(BL, BB); fp.lineTo(BR, BB); fp.lineTo(W, H); fp.lineTo(0, H); fp.close();
        c.drawPath(fp, floor);

        // Recessed off-white ("kirli beyaz") matte gallery cabinet back wall
        float gap = (BB - BT) / LEVELS;
        Paint back = p();
        back.setShader(new LinearGradient(0, BT, 0, BB,
                Color.parseColor("#E5E1D8"), Color.parseColor("#CFCAC0"), Shader.TileMode.CLAMP));
        c.drawRect(BL, BT, BR, BB, back);

        for (int lv = 0; lv < LEVELS; lv++) {
            float top = BT + lv * gap + 10, bottom = BT + (lv + 1) * gap - 6;
            row(c, r, BL + 10, BR - 10, top, bottom);
            board(c, BL, BR, bottom, 13);
        }

        // Side walls in perspective with matte off-white cabinetry & archival spines
        for (int side = 0; side < 2; side++) wall(c, r, side == 0);

        // Three recessed daylight gallery track spots in the off-white ceiling
        float[] spotXs = {VX - W * 0.14f, VX, VX + W * 0.14f};
        for (float sx : spotXs) {
            Paint cone = p();
            cone.setShader(new RadialGradient(sx, BT * 0.52f, W * 0.36f,
                    new int[]{Color.argb(88, 255, 254, 248), Color.argb(34, 248, 245, 238), Color.TRANSPARENT},
                    new float[]{0f, 0.48f, 1f}, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, W, H, cone);

            // Recessed brushed-pewter fixture & crisp gallery daylight core
            Paint housing = p();
            housing.setColor(Color.parseColor("#8A8780"));
            c.drawOval(new RectF(sx - 24f, BT * 0.34f, sx + 24f, BT * 0.56f), housing);
            Paint bulb = p();
            bulb.setColor(Color.parseColor("#FFFFFF"));
            c.drawOval(new RectF(sx - 14f, BT * 0.38f, sx + 14f, BT * 0.51f), bulb);
        }

        // Architectural gallery cornice molding & brushed pewter horizon datum line behind main showcase shelf
        Paint cornice = p();
        cornice.setShader(new LinearGradient(0, BT - 5f, 0, BT + 8f,
                new int[]{Color.argb(115, 255, 255, 252), Color.argb(85, 168, 162, 150), Color.TRANSPARENT},
                new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(BL, BT - 5f, BR, BT + 8f, cornice);

        float datumY = H * 0.675f;
        Paint datum = p();
        datum.setStrokeWidth(1.5f);
        datum.setColor(Color.argb(86, 154, 148, 138));
        c.drawLine(BL, datumY, BR, datumY, datum);

        // Gentle architectural top/bottom contrast scrim preserving crisp kirli beyaz visibility
        Paint fall = p();
        fall.setShader(new LinearGradient(0, 0, 0, H,
                new int[]{Color.argb(36, 26, 28, 32), Color.TRANSPARENT, Color.TRANSPARENT, Color.argb(52, 24, 26, 30)},
                new float[]{0f, 0.18f, 0.78f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, W, H, fall);

        if (!ultraLow) {
            depthOfField(out, c);
        }

        // Fine 35mm gallery chalk/plaster grain (scaled per performance tier)
        Paint grain = new Paint();
        int grainIters = com.cinetv.launcher.device.PerformanceProfile.tier(ctx) == com.cinetv.launcher.device.PerformanceProfile.Tier.LOW ? 10000
                : (com.cinetv.launcher.device.PerformanceProfile.tier(ctx) == com.cinetv.launcher.device.PerformanceProfile.Tier.MID ? 26000 : 48000);
        for (int i = 0; i < grainIters; i++) {
            grain.setColor(r.nextBoolean() ? Color.argb(10, 255, 255, 252) : Color.argb(8, 40, 42, 46));
            c.drawPoint(r.nextInt(W), r.nextInt(H), grain);
        }

        // Subtle neutral architectural gallery vignette (keeps kirli beyaz bright and legible)
        Paint vig = p();
        vig.setShader(new RadialGradient(VX, VY, W * 0.76f,
                new int[]{Color.TRANSPARENT, Color.argb(12, 46, 48, 52), Color.argb(46, 30, 32, 36)},
                new float[]{0f, 0.66f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, W, H, vig);
    }

    private static void row(Canvas c, Random r, float x0, float x1, float top, float bottom) {
        Paint spine = p(), txt = p(), edge = p();
        txt.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
        float x = x0;
        while (x < x1) {
            float w = 9 + r.nextInt(8) + (r.nextInt(9) == 0 ? 11 : 0);
            float h = (bottom - top) * (0.83f + r.nextFloat() * 0.11f);
            int col = SPINES[r.nextInt(SPINES.length)];
            RectF s = new RectF(x, bottom - h, Math.min(x1, x + w), bottom);
            spine.setColor(col);
            c.drawRect(s, spine);

            // Tactile rounded linen/cardboard spine shading under gallery daylight
            edge.setShader(new LinearGradient(s.left, 0, s.right, 0,
                    new int[]{Color.argb(62, 24, 26, 30), Color.argb(48, 255, 255, 252), Color.argb(68, 24, 26, 30)},
                    new float[]{0f, 0.34f, 1f}, Shader.TileMode.CLAMP));
            c.drawRect(s, edge);

            boolean dark = Color.red(col) + Color.green(col) + Color.blue(col) < 340;
            txt.setColor(dark ? Color.argb(215, 246, 244, 238) : Color.argb(215, 34, 36, 40));
            txt.setTextSize(Math.min(w * 0.60f, 9.2f));
            c.save();
            c.translate(s.centerX() + txt.getTextSize() * 0.36f, s.bottom - 16);
            c.rotate(-90);
            String t = TITLES[r.nextInt(TITLES.length)].toUpperCase(java.util.Locale.ROOT);
            float maxLen = h - 34;
            while (txt.measureText(t) > maxLen && t.length() > 3) t = t.substring(0, t.length() - 1);
            c.drawText(t, 0, 0, txt);
            c.restore();

            txt.setTextSize(Math.min(w * 0.48f, 7.2f));
            String num = String.valueOf(100 + r.nextInt(1150));
            c.drawText(num, s.centerX() - txt.measureText(num) / 2f, s.top + 10, txt);
            x += w + (r.nextInt(5) == 0 ? 1 : 0);
        }
        // Soft architectural cast shadow from the off-white shelf above
        Paint shade = p();
        shade.setShader(new LinearGradient(0, top - 10, 0, top + (bottom - top) * 0.46f,
                Color.argb(105, 32, 34, 38), Color.TRANSPARENT, Shader.TileMode.CLAMP));
        c.drawRect(x0 - 10, top - 10, x1 + 10, top + (bottom - top) * 0.46f, shade);
    }

    /** Crisp matte off-white ("kirli beyaz") lacquered gallery shelf board with bright top lip & soft shadow. */
    private static void board(Canvas c, float x0, float x1, float y, float thick) {
        Paint b = p();
        b.setShader(new LinearGradient(0, y, 0, y + thick,
                new int[]{Color.parseColor("#F7F5EE"), Color.parseColor("#E3DFD5"), Color.parseColor("#BDB7AA")},
                new float[]{0f, 0.38f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(x0, y, x1, y + thick, b);

        // Crisp alabaster upper chamfer highlight
        Paint spec = p();
        spec.setColor(Color.argb(200, 255, 255, 252));
        c.drawRect(x0, y, x1, y + 1.6f, spec);

        Paint sh = p();
        sh.setShader(new LinearGradient(0, y + thick, 0, y + thick + 18,
                Color.argb(95, 28, 30, 34), Color.TRANSPARENT, Shader.TileMode.CLAMP));
        c.drawRect(x0, y + thick, x1, y + thick + 18, sh);
    }

    private static void wall(Canvas c, Random r, boolean left) {
        float bx = left ? BL : BR, ex = left ? 0 : W;
        float gap = (BB - BT) / LEVELS;
        Paint wallP = p();
        wallP.setShader(new LinearGradient(ex, 0, bx, 0,
                Color.parseColor("#C8C3B8"), Color.parseColor("#E4E0D6"), Shader.TileMode.CLAMP));
        Path wp = new Path();
        wp.moveTo(ex, 0); wp.lineTo(bx, BT); wp.lineTo(bx, BB); wp.lineTo(ex, H); wp.close();
        c.drawPath(wp, wallP);

        Paint spine = p(), shade = p();
        for (int lv = 0; lv < LEVELS; lv++) {
            float yTopB = BT + lv * gap + 10, yBotB = BT + (lv + 1) * gap - 6;
            float k = 2.25f;
            float yTopE = VY + (yTopB - VY) * k, yBotE = VY + (yBotB - VY) * k;
            float t = 0f;
            while (t < 1f) {
                float dt = (0.010f + r.nextFloat() * 0.008f) * (1.25f - t * 0.7f);
                float t1 = Math.min(1f, t + dt);
                float hFrac = 0.83f + r.nextFloat() * 0.11f;
                float xa = ex + (bx - ex) * t, xb = ex + (bx - ex) * t1;
                float botA = yBotE + (yBotB - yBotE) * t, botB = yBotE + (yBotB - yBotE) * t1;
                float topA = botA - (botA - (yTopE + (yTopB - yTopE) * t)) * hFrac;
                float topB = botB - (botB - (yTopE + (yTopB - yTopE) * t1)) * hFrac;
                Path s = new Path();
                s.moveTo(xa, topA); s.lineTo(xb, topB); s.lineTo(xb, botB); s.lineTo(xa, botA); s.close();
                int col = SPINES[r.nextInt(SPINES.length)];
                spine.setColor(col);
                c.drawPath(s, spine);

                shade.setColor(Color.argb((int) (72 * (1f - t)) + 16, 36, 38, 42));
                c.drawPath(s, shade);
                shade.setColor(Color.argb(38, 30, 32, 36));
                c.drawLine(xb, topB, xb, botB, shade);
                t = t1 + 0.0015f;
            }
            float yb0 = yBotE, yb1 = yBotB;
            Paint board = p();
            board.setShader(new LinearGradient(0, Math.min(yb0, yb1), 0, Math.max(yb0, yb1) + 30,
                    Color.parseColor("#ECE8DF"), Color.parseColor("#C2BCB0"), Shader.TileMode.CLAMP));
            Path bp = new Path();
            bp.moveTo(ex, yb0); bp.lineTo(bx, yb1); bp.lineTo(bx, yb1 + 13); bp.lineTo(ex, yb0 + 13 * 2.25f); bp.close();
            c.drawPath(bp, board);

            float ya0 = VY + (BT + lv * gap - VY) * k, ya1 = BT + lv * gap;
            Paint top = p();
            top.setColor(Color.argb(66, 34, 36, 40));
            Path tp = new Path();
            tp.moveTo(ex, ya0); tp.lineTo(bx, ya1); tp.lineTo(bx, ya1 + gap * 0.32f); tp.lineTo(ex, ya0 + gap * 0.32f * k); tp.close();
            c.drawPath(tp, top);
        }
    }

    /** The lens focuses on the back wall: the side walls soften towards the door. */
    private static void depthOfField(Bitmap out, Canvas c) {
        try {
            int ow = out.getWidth(), oh = out.getHeight();
            Bitmap small = Bitmap.createScaledBitmap(out, Math.max(1, ow / 4), Math.max(1, oh / 4), true);
            Bitmap soft = Blur.stack(small, 5);
            Bitmap layer = Bitmap.createBitmap(ow, oh, Bitmap.Config.ARGB_8888);
            Canvas lc = new Canvas(layer);
            lc.drawBitmap(soft, null, new RectF(0, 0, ow, oh), p());
            Paint mask = new Paint();
            mask.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
            mask.setShader(new LinearGradient(0, 0, ow, 0,
                    new int[]{Color.argb(255, 0, 0, 0), Color.argb(0, 0, 0, 0), Color.argb(0, 0, 0, 0), Color.argb(255, 0, 0, 0)},
                    new float[]{0f, BL / W, BR / W, 1f}, Shader.TileMode.CLAMP));
            lc.drawRect(0, 0, ow, oh, mask);
            c.drawBitmap(layer, null, new RectF(0, 0, W, H), null);
            small.recycle();
            layer.recycle();
        } catch (Throwable ignored) {
        }
    }
}
