package com.cinetv.launcher.ui;

import android.animation.ArgbEvaluator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.LinearInterpolator;

import com.cinetv.launcher.device.PerformanceProfile;
import com.cinetv.launcher.service.PosterCache;
import com.cinetv.launcher.service.ThemeManager;

/**
 * The room the home screen floats in. Layers, back to front:
 *  1. the theme's picture, or a quiet, neutral dark room (no coloured bands of its own);
 *  2. the signature watermark texture, shifting with the focus (parallax depth);
 *  3. the only colour in the room: a soft neon wash in the colour of whatever is focused, gliding
 *     behind it - a wide glow and a brighter core, like light spilling from a lit sign.
 *
 * It also renders a small blurred copy of itself that {@link Glass} panels sample, so glass shows
 * the environment behind it. Nothing animates at rest; the light runs only while it moves, and
 * nothing allocates per frame.
 */
public class SpatialEnvironment extends View {

    private static SpatialEnvironment current;

    private final ArgbEvaluator argb = new ArgbEvaluator();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint lightPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint patternPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Rect src = new Rect();
    private final RectF dst = new RectF();

    private ThemeManager.Theme theme;
    private boolean light;
    private Bitmap wallpaper;
    private Bitmap pattern;
    private Bitmap blurred;
    private Bitmap lightSprite;
    private LinearGradient roomGradient;
    private Paint toneVeil;
    private int toneVeilHeight;
    private boolean toneVeilLight;

    private float glowX = 960, glowY = 540;
    private int glowColor = Color.parseColor("#38BDF8");
    private int genreWashColor = Color.parseColor("#38BDF8");
    private float genreWashStrength = 0f;
    private ValueAnimator focusAnimator;
    private ValueAnimator genreAnimator;
    private ValueAnimator ambientAnimator;
    private float ambientPhase = 0f;
    private boolean focusLight;
    /** Lower tiers draw the whole environment from one pre-composited bitmap: one textured quad per frame. */
    private boolean composited;
    private Bitmap baseCache;
    private static final float OVERSIZE = 1.06f;

    // Pre-allocated floating bokeh orb parameters (zero per-frame allocation)
    private static final float[] ORB_X = {0.11f, 0.24f, 0.39f, 0.56f, 0.72f, 0.87f, 0.18f, 0.81f};
    private static final float[] ORB_Y = {0.22f, 0.76f, 0.18f, 0.82f, 0.28f, 0.68f, 0.52f, 0.36f};
    private static final float[] ORB_R = {0.065f, 0.088f, 0.052f, 0.094f, 0.070f, 0.082f, 0.048f, 0.062f};
    private static final float[] ORB_SPD = {1.0f, -0.75f, 1.3f, -0.9f, 0.85f, -1.15f, 1.45f, -0.65f};
    private final Runnable voiceReactiveInvalidator = this::invalidate;

    public SpatialEnvironment(Context ctx) {
        super(ctx);
        current = this;
        lite = PerformanceProfile.tier(ctx) == PerformanceProfile.Tier.LOW && PerformanceProfile.gpuLimited(ctx);
        lightSprite = radialSprite(lite ? 128 : 256);
        setWillNotDraw(false);
    }

    public static SpatialEnvironment current() {
        return current;
    }

    /** The blurred environment for glass panels; may be null before the first layout. */
    public Bitmap blurred() {
        return blurred;
    }

    public float glowX() {
        return glowX;
    }

    public float glowY() {
        return glowY;
    }

    public int glowColor() {
        return glowColor;
    }

    public void apply(ThemeManager.Theme theme, boolean light) {
        this.theme = theme;
        this.light = light;
        composited = PerformanceProfile.compositedBackdrop(getContext());
        focusLight = theme.wash && !theme.pureBlack;
        Glass.material = theme.material;
        wallpaper = null;
        pattern = null;
        roomGradient = null;
        if (getWidth() > 0 && getHeight() > 0) {
            rebuild(getWidth(), getHeight());
        }
        invalidate();
    }

    private Bitmap loadWallpaperForCurrentTheme() {
        if (theme == null) return null;
        Context ctx = getContext();
        boolean lowMem = PerformanceProfile.lowMemory(ctx);
        int targetW = lowMem ? Math.min(1280, wallW()) : wallW();
        int targetH = lowMem ? Math.min(720, wallH()) : wallH();
        if (ThemeManager.usesCustomWallpaper(ctx)) {
            java.io.File wpFile = ThemeManager.customWallpaper(ctx);
            try {
                BitmapFactory.Options opts = new BitmapFactory.Options();
                opts.inJustDecodeBounds = false;
                opts.inPreferredConfig = lowMem ? Bitmap.Config.RGB_565 : Bitmap.Config.ARGB_8888;
                opts.inDither = true;
                opts.inScaled = false;
                return BitmapFactory.decodeFile(wpFile.getAbsolutePath(), opts);
            } catch (Throwable t) {
                return PosterCache.decodeFile(wpFile, targetW, targetH);
            }
        } else if (theme.scene != null) {
            return ThemeArt.render(ctx, theme.scene);
        } else {
            String wp = ThemeManager.wallpaperNow(theme);
            return wp == null ? null : PosterCache.decodeAsset(ctx, wp, targetW, targetH);
        }
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        if (theme != null) rebuild(w, h);
    }

    /** Wallpapers are decoded in full pristine native resolution (1080p / 4K). */
    private int wallW() {
        return Math.max(1920, getResources().getDisplayMetrics().widthPixels);
    }

    private int wallH() {
        return Math.max(1080, getResources().getDisplayMetrics().heightPixels);
    }

    private int rebuildGen;
    private volatile boolean rebuilding;
    private static final java.util.concurrent.ExecutorService builder = java.util.concurrent.Executors.newSingleThreadExecutor(r -> new Thread(r, "cinetv-room"));

    /**
     * The room's cached backdrop and its blurred copy, built off the main thread (it held start-up for half a second);
     * until they are ready the same room is drawn live, so nothing on screen changes when they arrive.
     */
    private boolean firstRevealDone = false;

    private void rebuild(final int w, final int h) {
        final int g = ++rebuildGen;
        rebuilding = true;
        final boolean wantPattern = theme.signaturePattern && !theme.pureBlack && pattern == null;
        final boolean comp = composited;
        final boolean customWp = ThemeManager.usesCustomWallpaper(getContext());
        final boolean lowMem = PerformanceProfile.lowMemory(getContext());
        builder.execute(() -> {
            try {
                if (wallpaper == null && !theme.pureBlack) {
                    wallpaper = loadWallpaperForCurrentTheme();
                }
                final Bitmap pat = wantPattern ? buildPattern(w, h) : pattern;
                int down = PerformanceProfile.blurDownscale(getContext());
                Bitmap small = Bitmap.createBitmap(Math.max(8, w / down), Math.max(8, h / down), Bitmap.Config.ARGB_8888);
                Canvas c = new Canvas(small);
                c.scale(small.getWidth() / (float) w, small.getHeight() / (float) h);
                drawBaseThreadSafe(c, w, h);
                final Bitmap blur = Blur.stack(small, 6);
                Bitmap cache = null;
                if (comp && !customWp) {
                    float scale = lowMem ? 1.0f : OVERSIZE;
                    int cw = Math.round(w * scale), ch = Math.round(h * scale);
                    cache = Bitmap.createBitmap(cw, ch, lowMem ? Bitmap.Config.RGB_565 : Bitmap.Config.ARGB_8888);
                    Canvas cc = new Canvas(cache);
                    cc.scale(cw / (float) w, ch / (float) h);
                    drawBaseThreadSafe(cc, w, h);
                    headerShadeThreadSafe(cc, w, h);
                    if (pat != null) {
                        Paint pp = new Paint(Paint.FILTER_BITMAP_FLAG);
                        pp.setAlpha(light ? 18 : 28);
                        cc.drawBitmap(pat, -pxPad(), -pxPad(), pp);
                    }
                }
                final Bitmap done = cache;
                post(() -> {
                    if (g != rebuildGen) return;
                    rebuilding = false;
                    if (wantPattern) pattern = pat;
                    blurred = blur;
                    baseCache = done;
                    firstRevealDone = true;
                    setAlpha(1f);
                    invalidate();
                });
            } catch (OutOfMemoryError oom) {
                PosterCache.trimMemory();
                rebuilding = false;
            }
        });
    }

    private void drawBaseThreadSafe(Canvas canvas, int w, int h) {
        Paint localPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
        if (theme.pureBlack && !light) {
            canvas.drawColor(Color.BLACK);
            return;
        } else if (light && wallpaper == null) {
            canvas.drawColor(Color.parseColor("#E8ECF2"));
        } else if (wallpaper != null && !wallpaper.isRecycled()) {
            float s = Math.max(w / (float) wallpaper.getWidth(), h / (float) wallpaper.getHeight()) * 1.06f;
            float dw = wallpaper.getWidth() * s, dh = wallpaper.getHeight() * s;
            Rect lSrc = new Rect(0, 0, wallpaper.getWidth(), wallpaper.getHeight());
            RectF lDst = new RectF((w - dw) / 2f, (h - dh) / 2f, (w + dw) / 2f, (h + dh) / 2f);
            canvas.drawBitmap(wallpaper, lSrc, lDst, localPaint);
            Paint veil = new Paint();
            veil.setShader(light
                    ? new LinearGradient(0, 0, 0, h, Color.argb(150, 240, 243, 248), Color.argb(190, 240, 243, 248), Shader.TileMode.CLAMP)
                    : new LinearGradient(0, 0, 0, h, Color.argb(70, 0, 0, 0), Color.argb(150, 0, 0, 0), Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, w, h, veil);
        } else {
            localPaint.setShader(new LinearGradient(0, 0, 0, h,
                    new int[]{Color.parseColor("#0C0C10"), Color.parseColor("#07070A"), Color.parseColor("#030304")},
                    new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, w, h, localPaint);
        }
    }

    private void headerShadeThreadSafe(Canvas c, int w, int h) {
        float sh = h * 0.36f;
        Paint sp = new Paint();
        sp.setShader(new LinearGradient(0, 0, 0, sh, new int[]{Color.argb(165, 2, 4, 9), Color.argb(74, 2, 4, 9), Color.TRANSPARENT},
                new float[]{0f, 0.52f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, sh, sp);
    }

    // ---- focus light & parallax -----------------------------------------------------------------

    public interface ParallaxListener {
        void onFocusParallax(float focusX, float focusY);
    }

    private ParallaxListener parallaxListener;
    private final int[] focusLoc = new int[2];

    public void setParallaxListener(ParallaxListener l) {
        this.parallaxListener = l;
    }

    /** Glides the light field behind the focused view, in the view's colour, and updates global SpatialOptics. */
    public void focusOn(View v, int rawColor) {
        if (v == null) return;
        v.getLocationOnScreen(focusLoc);
        final float tx = focusLoc[0] + v.getWidth() * v.getScaleX() * 0.5f;
        final float ty = focusLoc[1] + v.getHeight() * v.getScaleY() * 0.5f;
        final int color = neon(rawColor);
        SpatialOptics.updateFocus(tx, ty,
                getWidth() > 0 ? getWidth() : getResources().getDisplayMetrics().widthPixels,
                getHeight() > 0 ? getHeight() : getResources().getDisplayMetrics().heightPixels,
                color);
        if (parallaxListener != null) {
            parallaxListener.onFocusParallax(tx, ty);
        }
        if (!focusLight) {
            glowX = tx;
            glowY = ty;
            glowColor = color;
            invalidate();
            return;
        }
        final float sx = glowX, sy = glowY;
        final int sc = glowColor;
        if (focusAnimator != null) focusAnimator.cancel();
        focusAnimator = ValueAnimator.ofFloat(0f, 1f);
        focusAnimator.setDuration(PerformanceProfile.animationMs(getContext(), 240));
        focusAnimator.setInterpolator(new DecelerateInterpolator(2f));
        focusAnimator.addUpdateListener(a -> {
            float f = (float) a.getAnimatedValue();
            glowX = sx + (tx - sx) * f;
            glowY = sy + (ty - sy) * f;
            glowColor = (int) argb.evaluate(f, sc, color);
            invalidate();
        });
        focusAnimator.start();
    }

    /**
     * Smoothly reflects the selected showcase genre's signature color onto the shelf backdrop
     * without overpowering the focused movie's own poster radiance.
     */
    public void setGenreColor(int rawColor, boolean active) {
        final int targetColor = rawColor != 0 ? neon(rawColor) : glowColor;
        final float targetStrength = active ? 1f : 0f;
        if (genreAnimator != null) genreAnimator.cancel();
        if (!isAttachedToWindow()) {
            genreWashColor = targetColor;
            genreWashStrength = targetStrength;
            invalidate();
            return;
        }
        final int startColor = genreWashStrength > 0.02f ? genreWashColor : targetColor;
        final float startStrength = genreWashStrength;
        genreAnimator = ValueAnimator.ofFloat(0f, 1f);
        genreAnimator.setDuration(PerformanceProfile.animationMs(getContext(), 360));
        genreAnimator.setInterpolator(new DecelerateInterpolator(2f));
        genreAnimator.addUpdateListener(a -> {
            float f = (float) a.getAnimatedValue();
            genreWashColor = (int) argb.evaluate(f, startColor, targetColor);
            genreWashStrength = startStrength + (targetStrength - startStrength) * f;
            invalidate();
        });
        genreAnimator.start();
    }

    public void pause() {
        if (focusAnimator != null) focusAnimator.cancel();
        if (genreAnimator != null) genreAnimator.cancel();
        stopAmbientMotion();
    }

    public void resume() {
        if (theme == null) return;
        boolean missingBackdrop = (composited && (baseCache == null || baseCache.isRecycled()))
                || (!theme.pureBlack && (wallpaper == null || wallpaper.isRecycled()))
                || (theme.signaturePattern && !theme.pureBlack && (pattern == null || pattern.isRecycled()));
        if (missingBackdrop && !rebuilding && getWidth() > 0 && getHeight() > 0) {
            rebuild(getWidth(), getHeight());
        }
        startAmbientMotion();
    }

    private void startAmbientMotion() {
        if (lite || (theme != null && theme.pureBlack)) return;
        if (ambientAnimator != null && ambientAnimator.isRunning()) return;
        ambientAnimator = ValueAnimator.ofFloat(0f, (float) (Math.PI * 2.0));
        ambientAnimator.setDuration(18_000L);
        ambientAnimator.setRepeatCount(ValueAnimator.INFINITE);
        ambientAnimator.setInterpolator(new LinearInterpolator());
        ambientAnimator.addUpdateListener(a -> {
            ambientPhase = (float) a.getAnimatedValue();
            invalidate();
        });
        ambientAnimator.start();
    }

    private void stopAmbientMotion() {
        if (ambientAnimator != null) {
            ambientAnimator.cancel();
            ambientAnimator = null;
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        SpatialOptics.registerListener(voiceReactiveInvalidator);
        startAmbientMotion();
    }

    @Override
    protected void onDetachedFromWindow() {
        SpatialOptics.unregisterListener(voiceReactiveInvalidator);
        if (focusAnimator != null) {
            focusAnimator.cancel();
            focusAnimator = null;
        }
        if (genreAnimator != null) {
            genreAnimator.cancel();
            genreAnimator = null;
        }
        stopAmbientMotion();
        super.onDetachedFromWindow();
    }

    /** Frees heavy backdrop bitmaps (~20-25 MB) when CineTV is hidden behind Nuvio or a video player on low-RAM TVs. */
    public void trimMemory() {
        if (focusAnimator != null) focusAnimator.cancel();
        if (PerformanceProfile.ultraLowRam(getContext()) || PerformanceProfile.lowMemory(getContext())) {
            wallpaper = null;
            if (pattern != null && !pattern.isRecycled()) {
                try { pattern.recycle(); } catch (Throwable ignored) {}
            }
            pattern = null;
            if (baseCache != null && !baseCache.isRecycled()) {
                try { baseCache.recycle(); } catch (Throwable ignored) {}
            }
            baseCache = null;
            if (blurred != null && !blurred.isRecycled()) {
                try { blurred.recycle(); } catch (Throwable ignored) {}
            }
            blurred = null;
        }
    }

    // ---- drawing ----------------------------------------------------------------------------------

    @Override
    protected void onDraw(Canvas canvas) {
        if (theme == null) return;
        int w = getWidth(), h = getHeight();
        boolean customWp = ThemeManager.usesCustomWallpaper(getContext());
        if (composited && baseCache != null && !baseCache.isRecycled() && !customWp) {
            float px = (glowX - w / 2f) * -0.048f, py = (glowY - h / 2f) * -0.034f;
            float ow = w * OVERSIZE, oh = h * OVERSIZE;
            dst.set((w - ow) / 2f + px, (h - oh) / 2f + py, (w + ow) / 2f + px, (h + oh) / 2f + py);
            paint.setShader(null);
            paint.setAlpha(255);
            paint.setFilterBitmap(true);
            paint.setDither(true);
            canvas.drawBitmap(baseCache, null, dst, paint);
            if (pattern != null && !pattern.isRecycled()) {
                patternPaint.setAlpha(light ? 18 : 30);
                canvas.drawBitmap(pattern, px * 1.35f - pxPad(), py * 1.35f - pxPad(), patternPaint);
            }
        } else {
            drawBase(canvas, w, h, true);
            headerShade(canvas, w, h);
        }
        float voice = SpatialOptics.speechEnergy();
        if (focusLight) {
            int r = Color.red(glowColor), g = Color.green(glowColor), b = Color.blue(glowColor);
            // 1. Wide vivid cinema wall bounce — pulses expansively with Gamze's voice
            float voiceExpand = 1f + voice * 0.28f;
            float rx = Math.max(w, h) * 0.68f * voiceExpand, ry = rx * 0.80f;
            int bounceAlpha = Math.min(185, Math.round((light ? 42 : 84) + voice * 54f));
            lightPaint.setColorFilter(filter(Color.argb(bounceAlpha, r, g, b)));
            dst.set(glowX - rx, glowY - ry, glowX + rx, glowY + ry);
            canvas.drawBitmap(lightSprite, null, dst, lightPaint);

            // 2. Luminous core directly behind the focused DVD / tile
            float core = Math.max(w, h) * 0.25f * (1f + voice * 0.22f);
            if (lite) {
                int liteAlpha = Math.min(180, Math.round((light ? 36 : 62) + voice * 52f));
                lightPaint.setColorFilter(filter(Color.argb(liteAlpha, r, g, b)));
                dst.set(glowX - core, glowY - core * 0.85f, glowX + core, glowY + core * 0.85f);
                canvas.drawBitmap(lightSprite, null, dst, lightPaint);
                if (voice > 0.02f) drawVoiceAura(canvas, w, h, r, g, b, voice);
                if (com.cinetv.launcher.device.NightCare.isVisualActive(getContext())) canvas.drawColor(Color.argb(26, 255, 140, 20), PorterDuff.Mode.SRC_OVER);
                return;
            }
            int coreAlpha = Math.min(200, Math.round((light ? 48 : 92) + voice * 58f));
            lightPaint.setColorFilter(filter(Color.argb(coreAlpha, r, g, b)));
            dst.set(glowX - core * 1.32f, glowY - core, glowX + core * 1.32f, glowY + core);
            canvas.drawBitmap(lightSprite, null, dst, lightPaint);

            // 3. Vibrant optical anamorphic lens bloom following focus
            float streakW = w * 0.44f * (1f + voice * 0.34f), streakH = h * 0.060f * (1f + voice * 0.28f);
            int streakAlpha = Math.min(165, Math.round((light ? 24 : 46) + voice * 46f));
            lightPaint.setColorFilter(filter(Color.argb(streakAlpha,
                    Math.min(255, r + 48), Math.min(255, g + 48), Math.min(255, b + 48))));
            dst.set(glowX - streakW, glowY - streakH, glowX + streakW, glowY + streakH);
            canvas.drawBitmap(lightSprite, null, dst, lightPaint);

            // 4. Moving animated multi-stop room aurora sweep (accent + complementary tint)
            float auroraX = w * (0.50f + 0.28f * (float) Math.sin(ambientPhase));
            float auroraY = h * (0.28f + 0.14f * (float) Math.cos(ambientPhase * 1.2f));
            float arx = w * 0.56f * (1f + voice * 0.18f), ary = h * 0.30f * (1f + voice * 0.22f);
            int auroraAlpha = Math.min(130, Math.round((light ? 18 : 34) + voice * 42f));
            int ar = Math.min(255, (r * 3 + 120) / 4);
            int ag = Math.min(255, (g * 3 + 160) / 4);
            int ab = Math.min(255, (b * 3 + 220) / 4);
            lightPaint.setColorFilter(filter(Color.argb(auroraAlpha, ar, ag, ab)));
            dst.set(auroraX - arx, auroraY - ary, auroraX + arx, auroraY + ary);
            canvas.drawBitmap(lightSprite, null, dst, lightPaint);

            // 5. Floating luminous ambient bokeh orbs drifting smoothly & pulsing with voice
            float minDim = Math.min(w, h);
            for (int i = 0; i < ORB_X.length; i++) {
                float p = ambientPhase * ORB_SPD[i] + i * 0.9f;
                float ox = w * ORB_X[i] + (float) Math.sin(p) * w * 0.036f;
                float oy = h * ORB_Y[i] + (float) Math.cos(p * 0.85f) * h * 0.042f;
                float rad = minDim * ORB_R[i] * (0.88f + 0.14f * (float) Math.sin(p * 1.6f) + voice * 0.34f);
                int oa = Math.min(120, Math.round((light ? 16 : 28) + 10f * (float) Math.sin(p * 1.3f) + voice * 40f));
                int or_ = (i & 1) == 0 ? Math.min(255, r + 55) : Math.min(255, (r + 225) / 2);
                int og_ = (i & 1) == 0 ? Math.min(255, g + 55) : Math.min(255, (g + 235) / 2);
                int ob_ = (i & 1) == 0 ? Math.min(255, b + 55) : Math.min(255, (b + 255) / 2);
                lightPaint.setColorFilter(filter(Color.argb(Math.max(6, oa), or_, og_, ob_)));
                dst.set(ox - rad, oy - rad, ox + rad, oy + rad);
                canvas.drawBitmap(lightSprite, null, dst, lightPaint);
            }

            // 6. Selected genre's graceful chromatic reflection across the showcase stage
            if (genreWashStrength > 0.015f) {
                drawGenreShowcaseWash(canvas, w, h, voice);
            }

            // 7. Voice-reactive floor/horizon cinema aura when Gamze speaks
            if (voice > 0.015f) {
                drawVoiceAura(canvas, w, h, r, g, b, voice);
            }
        } else if (voice > 0.015f) {
            int r = Color.red(glowColor), g = Color.green(glowColor), b = Color.blue(glowColor);
            drawVoiceAura(canvas, w, h, r, g, b, voice);
        }
        if (com.cinetv.launcher.device.NightCare.isVisualActive(getContext())) {
            // Gentle warm amber/sepia eye-care tone for late night movie viewing
            canvas.drawColor(Color.argb(26, 255, 140, 20), PorterDuff.Mode.SRC_OVER);
        }
    }

    /** Radiant voice-synced bottom horizon light that swells smoothly with Gamze's syllables. */
    private void drawVoiceAura(Canvas canvas, int w, int h, int r, int g, int b, float voice) {
        float vx = w * 0.5f + (glowX - w * 0.5f) * 0.25f;
        float vy = h * 1.02f;
        float vrx = w * (0.46f + 0.24f * voice);
        float vry = h * (0.16f + 0.22f * voice);
        int va = Math.min(185, Math.round(135f * voice));
        lightPaint.setColorFilter(filter(Color.argb(va,
                Math.min(255, r + 40), Math.min(255, g + 40), Math.min(255, b + 40))));
        dst.set(vx - vrx, vy - vry, vx + vrx, vy + vry);
        canvas.drawBitmap(lightSprite, null, dst, lightPaint);
        // Tight white-hot vocal core right on the bottom rim
        float crx = w * (0.20f + 0.16f * voice);
        float cry = h * (0.06f + 0.10f * voice);
        lightPaint.setColorFilter(filter(Color.argb(Math.min(165, Math.round(115f * voice)), 255, 255, 255)));
        dst.set(vx - crx, vy - cry, vx + crx, vy + cry);
        canvas.drawBitmap(lightSprite, null, dst, lightPaint);
    }

    /** Elegant wide shelf-stage reflection bathed in the selected category/genre's signature color. */
    private void drawGenreShowcaseWash(Canvas canvas, int w, int h, float voice) {
        int gr = Color.red(genreWashColor), gg = Color.green(genreWashColor), gb = Color.blue(genreWashColor);
        float strength = genreWashStrength * (1f + voice * 0.24f);
        // Upper-stage showcase wash centered behind the title & shelf deck
        float sx = w * 0.50f;
        float sy = h * 0.34f;
        float srx = w * 0.62f;
        float sry = h * 0.28f;
        int topAlpha = Math.min(135, Math.round((light ? 26f : 52f) * strength));
        lightPaint.setColorFilter(filter(Color.argb(topAlpha, gr, gg, gb)));
        dst.set(sx - srx, sy - sry, sx + srx, sy + sry);
        canvas.drawBitmap(lightSprite, null, dst, lightPaint);

        // Delicate lower shelf-rail rim reflection tying the active genre chip to the showcase
        float ry = h * 0.66f;
        float rrx = w * 0.56f;
        float rry = h * 0.11f;
        int railAlpha = Math.min(125, Math.round((light ? 22f : 44f) * strength));
        lightPaint.setColorFilter(filter(Color.argb(railAlpha,
                Math.min(255, gr + 32), Math.min(255, gg + 32), Math.min(255, gb + 32))));
        dst.set(sx - rrx, ry - rry, sx + rrx, ry + rry);
        canvas.drawBitmap(lightSprite, null, dst, lightPaint);
    }

    /**
     * A soft shade under the header so the clock, date and shelf title read on every photographic theme.
     * Baked into the cached backdrop: it costs nothing per frame.
     */
    private LinearGradient headerShadeShader;
    private int headerShadeHeight = -1;

    private void headerShade(Canvas c, int w, int h) {
        float sh = h * 0.36f;
        if (headerShadeShader == null || headerShadeHeight != h) {
            headerShadeHeight = h;
            headerShadeShader = new LinearGradient(0, 0, 0, sh,
                    new int[]{Color.argb(165, 2, 4, 9), Color.argb(74, 2, 4, 9), Color.TRANSPARENT},
                    new float[]{0f, 0.52f, 1f}, Shader.TileMode.CLAMP);
        }
        shadePaint.setShader(headerShadeShader);
        c.drawRect(0, 0, w, sh, shadePaint);
        shadePaint.setShader(null);
    }

    private final Paint shadePaint = new Paint();
    /** Weak GPUs / low-RAM TVs: one light layer instead of three. */
    private final boolean lite;

    private void drawBase(Canvas canvas, int w, int h, boolean withParallax) {
        float px = withParallax ? (glowX - w / 2f) * -0.035f : 0f;
        float py = withParallax ? (glowY - h / 2f) * -0.025f : 0f;
        if (theme.pureBlack && !light) {
            canvas.drawColor(Color.BLACK);
            return;
        } else if (light && wallpaper == null) {
            canvas.drawColor(Color.parseColor("#E8ECF2"));
        } else if (wallpaper != null) {
            // Cover-fit, slightly oversized so the parallax shift never shows an edge.
            float s = Math.max(w / (float) wallpaper.getWidth(), h / (float) wallpaper.getHeight()) * 1.06f;
            float dw = wallpaper.getWidth() * s, dh = wallpaper.getHeight() * s;
            src.set(0, 0, wallpaper.getWidth(), wallpaper.getHeight());
            dst.set((w - dw) / 2f + px * 0.6f, (h - dh) / 2f + py * 0.6f, (w + dw) / 2f + px * 0.6f, (h + dh) / 2f + py * 0.6f);
            paint.setShader(null);
            paint.setAlpha(255);
            paint.setFilterBitmap(true);
            paint.setDither(true);
            canvas.drawBitmap(wallpaper, src, dst, paint);
            if (toneVeil == null || toneVeilHeight != h || toneVeilLight != light) {
                toneVeilLight = light;
                toneVeil = new Paint();
                // Dark ink needs a pale veil over the picture, light ink a dark one.
                toneVeil.setShader(light
                        ? new LinearGradient(0, 0, 0, h, Color.argb(150, 240, 243, 248), Color.argb(190, 240, 243, 248), Shader.TileMode.CLAMP)
                        : new LinearGradient(0, 0, 0, h, Color.argb(70, 0, 0, 0), Color.argb(150, 0, 0, 0), Shader.TileMode.CLAMP));
                toneVeilHeight = h;
            }
            canvas.drawRect(0, 0, w, h, toneVeil);
        } else {
            // A dark, neutral room: a hint of ceiling light, deeper towards the floor. No colour of its own.
            if (roomGradient == null) {
                roomGradient = new LinearGradient(0, 0, 0, h,
                        new int[]{Color.parseColor("#0C0C10"), Color.parseColor("#07070A"), Color.parseColor("#030304")},
                        new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP);
            }
            paint.setShader(roomGradient);
            canvas.drawRect(0, 0, w, h, paint);
            paint.setShader(null);
        }

        if (pattern != null && !composited) {
            patternPaint.setAlpha(light ? 18 : 28);
            canvas.drawBitmap(pattern, px - pxPad(), py - pxPad(), patternPaint);
        }
    }

    private final java.util.HashMap<Integer, PorterDuffColorFilter> filters = new java.util.HashMap<>();

    /** Colour filters are reused; the light colours only change between a handful of values. */
    private PorterDuffColorFilter filter(int color) {
        PorterDuffColorFilter f = filters.get(color);
        if (f == null) {
            if (filters.size() > 64) filters.clear();
            f = new PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN);
            filters.put(color, f);
        }
        return f;
    }

    /** Any colour as a light: vibrant, lively cinema neon radiance. */
    static int neon(int color) {
        float[] hsv = new float[3];
        Color.colorToHSV(color, hsv);
        if (hsv[1] < 0.12f) return Color.rgb(218, 228, 248);
        hsv[1] = Math.min(0.92f, Math.max(0.68f, hsv[1] * 1.15f));
        hsv[2] = 1.0f;
        return Color.HSVToColor(hsv);
    }

    private static float pxPad() {
        return UiKit.pxf(80);
    }

    /** Stamps the CineTV watermark directly onto an existing canvas without allocating a full-screen 10 MB intermediate bitmap. */
    private void drawPatternOnto(Canvas c, int w, int h, int alpha) {
        try {
            Bitmap mark = Brand.mark(getContext());
            if (mark == null) return;
            int pad = (int) pxPad();
            int tile = UiKit.px(114);
            Bitmap tileBmp = Bitmap.createScaledBitmap(mark, tile, tile, true);
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
            p.setAlpha(alpha);
            int totalW = w + pad * 2, totalH = h + pad * 2;
            int stepX = UiKit.px(168), stepY = UiKit.px(146);
            c.save();
            c.translate(-pad, -pad);
            for (int row = -1; row < totalH / stepY + 2; row++) {
                float xo = (row % 2 != 0) ? stepX * 0.5f : 0f;
                for (int col = -1; col < totalW / stepX + 2; col++) {
                    int seed = (row * 374761393) ^ (col * 668265263);
                    seed = (seed ^ (seed >> 13)) * 1274126177;
                    c.save();
                    c.translate(col * stepX + xo, row * stepY);
                    c.rotate(((seed % 360) + 360) % 360);
                    c.drawBitmap(tileBmp, -tile / 2f, -tile / 2f, p);
                    c.restore();
                }
            }
            c.restore();
            if (tileBmp != mark && !tileBmp.isRecycled()) tileBmp.recycle();
        } catch (OutOfMemoryError ignored) {
        }
    }

    /** The original CineTV watermark: the mark scattered at varied angles, cached once. */
    private Bitmap buildPattern(int w, int h) {
        int pad = (int) pxPad();
        try {
            Bitmap out = Bitmap.createBitmap(w + pad * 2, h + pad * 2, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(out);
            c.translate(pad, pad);
            drawPatternOnto(c, w, h, 255);
            return out;
        } catch (OutOfMemoryError e) {
            return null;
        }
    }

    private static Bitmap sharedBokehSprite;

    /** Shared soft radial bokeh orb sprite used by the screensaver without per-frame allocations. */
    public static synchronized Bitmap bokehOrbSprite() {
        if (sharedBokehSprite == null || sharedBokehSprite.isRecycled()) {
            sharedBokehSprite = radialSprite(96);
        }
        return sharedBokehSprite;
    }

    /** The light's falloff, with a fine random dither so the wide, faint glow never shows steps. */
    private static Bitmap radialSprite(int size) {
        Bitmap b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        int[] px = new int[size * size];
        java.util.Random rnd = new java.util.Random(3);
        float c = (size - 1) / 2f;
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                float d = (float) Math.hypot(x - c, y - c) / c;
                float a = d >= 1f ? 0f : (float) Math.pow(1f - d, 1.8f);
                int alpha = Math.max(0, Math.min(255, Math.round(a * 255f + (rnd.nextFloat() - 0.5f) * 3f)));
                px[y * size + x] = Color.argb(alpha, 255, 255, 255);
            }
        }
        b.setPixels(px, 0, size, 0, 0, size, size);
        return b;
    }
}
