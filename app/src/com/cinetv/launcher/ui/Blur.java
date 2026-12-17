package com.cinetv.launcher.ui;

import android.graphics.Bitmap;

/**
 * Three-pass separable box blur (mathematically close to true Gaussian) plus linear-light
 * f/1.8 optical bokeh convolution for small/downsampled bitmaps.
 * Uses bounded ThreadLocal scratch buffers to avoid repeated GC churn during UI transitions.
 */
public final class Blur {

    private static final int MAX_POOLED_PIXELS = 256 * 256;
    private static final int MAX_OPT_POOLED_PIXELS = 400 * 240; // covers 384x216 (1/5 of 1080p)
    private static final int MAX_LINEAR_VAL = 255 * 255;

    private static final ThreadLocal<int[][]> BUFFERS = new ThreadLocal<>();
    private static final ThreadLocal<int[][]> OPT_BUFFERS = new ThreadLocal<>();
    private static volatile byte[] sqrtLut;

    private Blur() {}

    private static byte[] sqrtLut() {
        byte[] lut = sqrtLut;
        if (lut == null) {
            synchronized (Blur.class) {
                lut = sqrtLut;
                if (lut == null) {
                    lut = new byte[MAX_LINEAR_VAL + 1];
                    for (int i = 0; i <= MAX_LINEAR_VAL; i++) {
                        lut[i] = (byte) Math.min(255, Math.round(Math.sqrt(i)));
                    }
                    sqrtLut = lut;
                }
            }
        }
        return lut;
    }

    /** Pure sRGB (0..255) -> linear photon energy (0..65025) helper for f/1.8 optical aperture blur. */
    public static int srgbToLinear(int channel) {
        int c = Math.max(0, Math.min(255, channel));
        return c * c;
    }

    /** Pure linear photon energy (0..65025) -> sRGB (0..255) helper. */
    public static int linearToSrgb(int linear) {
        int v = Math.max(0, Math.min(MAX_LINEAR_VAL, linear));
        return (int) Math.min(255L, Math.round(Math.sqrt(v)));
    }

    /** Blurs in place and returns the same bitmap. Intended for bitmaps of a few hundred pixels. */
    public static Bitmap stack(Bitmap bmp, int radius) {
        if (bmp == null || bmp.isRecycled() || radius <= 0) return bmp;
        int w = bmp.getWidth(), h = bmp.getHeight();
        if (w <= 1 || h <= 1) return bmp;
        int len = w * h;
        int[] px;
        int[] tmp;
        if (len <= MAX_POOLED_PIXELS) {
            int[][] pair = BUFFERS.get();
            if (pair == null || pair[0].length < len) {
                pair = new int[][]{new int[len], new int[len]};
                BUFFERS.set(pair);
            }
            px = pair[0];
            tmp = pair[1];
        } else {
            px = new int[len];
            tmp = new int[len];
        }
        bmp.getPixels(px, 0, w, 0, 0, w, h);
        // Three separable box passes closely approximate an optical Gaussian kernel
        for (int pass = 0; pass < 3; pass++) {
            boxH(px, tmp, w, h, radius);
            boxV(tmp, px, w, h, radius);
        }
        bmp.setPixels(px, 0, w, 0, 0, w, h);
        return bmp;
    }

    /**
     * Optical f/1.8 aperture blur in linear photon light (v^2 -> 3-pass Gaussian -> sqrt).
     * Unlike gamma-space box blur, highlights bloom into creamy luminous circles of confusion
     * instead of turning muddy grey, while staying fast enough for the lowest-spec TVs.
     */
    public static Bitmap opticalBokeh(Bitmap bmp, int radius) {
        return opticalBokeh(bmp, radius, 3);
    }

    /**
     * Configurable-pass linear-light optical aperture blur ({@code passes} separable box convolutions).
     */
    public static Bitmap opticalBokeh(Bitmap bmp, int radius, int passes) {
        if (bmp == null || bmp.isRecycled() || radius <= 0 || passes <= 0) return bmp;
        int w = bmp.getWidth(), h = bmp.getHeight();
        if (w <= 1 || h <= 1) return bmp;
        int len = w * h;
        boolean doAlpha = bmp.hasAlpha();
        int planes = doAlpha ? 9 : 7; // px + r0,g0,b0,r1,g1,b1 (+ a0,a1)
        int[][] pool;
        if (len <= MAX_OPT_POOLED_PIXELS) {
            pool = OPT_BUFFERS.get();
            if (pool == null || pool.length < planes || pool[0].length < len) {
                pool = new int[planes][];
                for (int i = 0; i < planes; i++) pool[i] = new int[len];
                OPT_BUFFERS.set(pool);
            }
        } else {
            pool = new int[planes][];
            for (int i = 0; i < planes; i++) pool[i] = new int[len];
        }
        int[] px = pool[0];
        int[] r0 = pool[1], g0 = pool[2], b0 = pool[3];
        int[] r1 = pool[4], g1 = pool[5], b1 = pool[6];
        int[] a0 = doAlpha ? pool[7] : null;
        int[] a1 = doAlpha ? pool[8] : null;

        bmp.getPixels(px, 0, w, 0, 0, w, h);
        for (int i = 0; i < len; i++) {
            int c = px[i];
            int cr = (c >> 16) & 255;
            int cg = (c >> 8) & 255;
            int cb = c & 255;
            r0[i] = cr * cr;
            g0[i] = cg * cg;
            b0[i] = cb * cb;
            if (doAlpha) a0[i] = c >>> 24;
        }

        for (int pass = 0; pass < passes; pass++) {
            boxHChan(r0, r1, w, h, radius);
            boxVChan(r1, r0, w, h, radius);
            boxHChan(g0, g1, w, h, radius);
            boxVChan(g1, g0, w, h, radius);
            boxHChan(b0, b1, w, h, radius);
            boxVChan(b1, b0, w, h, radius);
            if (doAlpha) {
                boxHChan(a0, a1, w, h, radius);
                boxVChan(a1, a0, w, h, radius);
            }
        }

        byte[] lut = sqrtLut();
        for (int i = 0; i < len; i++) {
            int rv = r0[i]; if (rv < 0) rv = 0; else if (rv > MAX_LINEAR_VAL) rv = MAX_LINEAR_VAL;
            int gv = g0[i]; if (gv < 0) gv = 0; else if (gv > MAX_LINEAR_VAL) gv = MAX_LINEAR_VAL;
            int bv = b0[i]; if (bv < 0) bv = 0; else if (bv > MAX_LINEAR_VAL) bv = MAX_LINEAR_VAL;
            int a = doAlpha ? Math.max(0, Math.min(255, a0[i])) : 255;
            px[i] = (a << 24)
                    | ((lut[rv] & 255) << 16)
                    | ((lut[gv] & 255) << 8)
                    | (lut[bv] & 255);
        }
        bmp.setPixels(px, 0, w, 0, 0, w, h);
        return bmp;
    }

    private static void boxHChan(int[] in, int[] out, int w, int h, int r) {
        int div = r * 2 + 1;
        int half = div >> 1;
        for (int y = 0; y < h; y++) {
            int row = y * w;
            int sum = 0;
            for (int i = -r; i <= r; i++) {
                sum += in[row + clamp(i, w)];
            }
            for (int x = 0; x < w; x++) {
                out[row + x] = (sum + half) / div;
                sum += in[row + clamp(x + r + 1, w)] - in[row + clamp(x - r, w)];
            }
        }
    }

    private static void boxVChan(int[] in, int[] out, int w, int h, int r) {
        int div = r * 2 + 1;
        int half = div >> 1;
        for (int x = 0; x < w; x++) {
            int sum = 0;
            for (int i = -r; i <= r; i++) {
                sum += in[clamp(i, h) * w + x];
            }
            for (int y = 0; y < h; y++) {
                out[y * w + x] = (sum + half) / div;
                sum += in[clamp(y + r + 1, h) * w + x] - in[clamp(y - r, h) * w + x];
            }
        }
    }

    private static void boxH(int[] in, int[] out, int w, int h, int r) {
        int div = r * 2 + 1;
        for (int y = 0; y < h; y++) {
            int row = y * w;
            int a = 0, rr = 0, g = 0, b = 0;
            for (int i = -r; i <= r; i++) {
                int c = in[row + clamp(i, w)];
                a += c >>> 24;
                rr += (c >> 16) & 255;
                g += (c >> 8) & 255;
                b += c & 255;
            }
            for (int x = 0; x < w; x++) {
                out[row + x] = ((a / div) << 24) | ((rr / div) << 16) | ((g / div) << 8) | (b / div);
                int add = in[row + clamp(x + r + 1, w)];
                int sub = in[row + clamp(x - r, w)];
                a += (add >>> 24) - (sub >>> 24);
                rr += ((add >> 16) & 255) - ((sub >> 16) & 255);
                g += ((add >> 8) & 255) - ((sub >> 8) & 255);
                b += (add & 255) - (sub & 255);
            }
        }
    }

    private static void boxV(int[] in, int[] out, int w, int h, int r) {
        int div = r * 2 + 1;
        for (int x = 0; x < w; x++) {
            int a = 0, rr = 0, g = 0, b = 0;
            for (int i = -r; i <= r; i++) {
                int c = in[clamp(i, h) * w + x];
                a += c >>> 24;
                rr += (c >> 16) & 255;
                g += (c >> 8) & 255;
                b += c & 255;
            }
            for (int y = 0; y < h; y++) {
                out[y * w + x] = ((a / div) << 24) | ((rr / div) << 16) | ((g / div) << 8) | (b / div);
                int add = in[clamp(y + r + 1, h) * w + x];
                int sub = in[clamp(y - r, h) * w + x];
                a += (add >>> 24) - (sub >>> 24);
                rr += ((add >> 16) & 255) - ((sub >> 16) & 255);
                g += ((add >> 8) & 255) - ((sub >> 8) & 255);
                b += (add & 255) - (sub & 255);
            }
        }
    }

    private static int clamp(int v, int max) {
        return v < 0 ? 0 : (v >= max ? max - 1 : v);
    }
}
