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

    private static final LruCache<String, Bitmap> cache = new LruCache<String, Bitmap>(6 * 1024) {
        @Override
        protected int sizeOf(String key, Bitmap value) {
            return value == null ? 0 : Math.max(1, value.getByteCount() / 1024);
        }
    };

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

        // Wide vibrant atmospheric ambient falloff
        Paint halo = new Paint(Paint.ANTI_ALIAS_FLAG);
        halo.setShader(new RadialGradient(w * 0.5f, h * 0.5f, Math.max(w, h) * 0.50f,
                new int[]{Color.argb(112, r, g, b), Color.argb(70, r, g, b), Color.argb(30, r, g, b),
                        Color.argb(8, r, g, b), Color.argb(0, r, g, b)},
                new float[]{0f, 0.34f, 0.64f, 0.88f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, halo);

        // Mid luminous OLED bounce glow
        Paint wide = new Paint(Paint.ANTI_ALIAS_FLAG);
        wide.setColor(Color.argb(124, r, g, b));
        wide.setMaskFilter(new BlurMaskFilter(Math.max(1f, pad * 0.68f), BlurMaskFilter.Blur.NORMAL));
        c.drawRoundRect(inner, corner, corner, wide);

        // Tight bright rim emission behind the card
        Paint near = new Paint(Paint.ANTI_ALIAS_FLAG);
        near.setColor(Color.argb(168, Math.min(255, r + 28), Math.min(255, g + 28), Math.min(255, b + 28)));
        near.setMaskFilter(new BlurMaskFilter(Math.max(1f, pad * 0.28f), BlurMaskFilter.Blur.NORMAL));
        c.drawRoundRect(inner, corner, corner, near);

        cache.put(key, bmp);
        return bmp;
    }

    public static synchronized void clear() {
        cache.evictAll();
    }
}
