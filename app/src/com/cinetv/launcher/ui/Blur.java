package com.cinetv.launcher.ui;

import android.graphics.Bitmap;

/**
 * Three-pass separable box blur (mathematically close to true Gaussian) for small bitmaps.
 * Uses bounded ThreadLocal scratch buffers to avoid repeated GC churn during theme switches.
 */
public final class Blur {

    private static final int MAX_POOLED_PIXELS = 256 * 256;
    private static final ThreadLocal<int[][]> BUFFERS = new ThreadLocal<>();

    private Blur() {}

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
