package com.cinetv.launcher.ui;

import android.graphics.Bitmap;
import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.util.LruCache;

/**
 * Photorealistic OLED hover bloom: light radiating from behind a focused poster or app tile in its
 * own colour, spreading softly onto the scene. Cached by quantized size and colour with recycled
 * bitmap guards and bounded memory footprint.
 */
public final class Glow {

    private static LruCache<String, Bitmap> cache = buildCache(4 * 1024);

    private static LruCache<String, Bitmap> buildCache(int maxKb) {
        return new LruCache<String, Bitmap>(Math.max(512, maxKb)) {
            @Override
            protected int sizeOf(String key, Bitmap value) {
                return value == null ? 0 : Math.max(1, value.getByteCount() / 1024);
            }
        };
    }

    /** Configures bloom cache RAM ceiling based on device memory class (1 MB ultra-low / 2 MB low / 4 MB normal). */
    public static synchronized void configure(android.content.Context ctx) {
        if (ctx == null) return;
        boolean ultraLow = com.cinetv.launcher.device.PerformanceProfile.ultraLowRam(ctx);
        boolean lowMem = com.cinetv.launcher.device.PerformanceProfile.lowMemory(ctx);
        int kb = com.cinetv.launcher.device.PerformanceProfile.glowCacheKbFor(ultraLow, lowMem);
        if (cache != null) {
            try { cache.evictAll(); } catch (Throwable ignored) {}
        }
        cache = buildCache(kb);
    }

    private Glow() {}

    /** Horizontal padding is 1.55x the vertical one, as in the original design. */
    public static int padH(int pad) {
        return (int) (pad * 1.55f);
    }

    public static synchronized Bitmap bloom(int innerW, int innerH, int pad, float corner, int color) {
        if (innerW <= 0 || innerH <= 0 || pad <= 0) return null;
        String key = innerW + "x" + innerH + "/" + pad + "/" + (color & 0xFFF0F0F0);
        Bitmap hit = cache.get(key);
        if (hit != null && !hit.isRecycled()) return hit;
        int padH = padH(pad);
        int w = innerW + padH * 2, h = innerH + pad * 2;
        Bitmap bmp;
        try {
            bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        } catch (OutOfMemoryError oom) {
            cache.evictAll();
            return null;
        }
        Canvas c = new Canvas(bmp);
        int r = Color.red(color), g = Color.green(color), b = Color.blue(color);
        RectF inner = new RectF(padH, pad, padH + innerW, pad + innerH);

        // Rich ambient falloff radiating behind the card
        Paint halo = new Paint(Paint.ANTI_ALIAS_FLAG);
        halo.setShader(new RadialGradient(w * 0.5f, h * 0.5f, Math.max(w, h) * 0.50f,
                new int[]{Color.argb(92, r, g, b), Color.argb(38, r, g, b), Color.argb(10, r, g, b),
                        Color.argb(0, r, g, b)},
                new float[]{0f, 0.34f, 0.68f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, halo);

        // Luminous near-field bounce glow
        Paint wide = new Paint(Paint.ANTI_ALIAS_FLAG);
        wide.setColor(Color.argb(118, r, g, b));
        wide.setMaskFilter(new BlurMaskFilter(Math.max(1f, pad * 0.42f), BlurMaskFilter.Blur.NORMAL));
        c.drawRoundRect(inner, corner, corner, wide);

        // Crisp rim emission right behind the card edge
        Paint near = new Paint(Paint.ANTI_ALIAS_FLAG);
        near.setColor(Color.argb(168, Math.min(255, r + 38), Math.min(255, g + 38), Math.min(255, b + 38)));
        near.setMaskFilter(new BlurMaskFilter(Math.max(1f, pad * 0.18f), BlurMaskFilter.Blur.NORMAL));
        c.drawRoundRect(inner, corner, corner, near);

        cache.put(key, bmp);
        return bmp;
    }

    public static synchronized void clear() {
        cache.evictAll();
    }
}
