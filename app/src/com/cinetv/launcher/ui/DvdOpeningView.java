package com.cinetv.launcher.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.LightingColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.SweepGradient;
import android.graphics.Typeface;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.view.KeyEvent;
import android.view.View;
import android.view.animation.LinearInterpolator;

import com.cinetv.launcher.FontManager;
import com.cinetv.launcher.R;
import com.cinetv.launcher.service.MovieCatalog.Movie;
import com.cinetv.launcher.service.PosterCache;

import java.util.Locale;

/**
 * Taking a film off the shelf, in two steps like a real DVD:
 *
 *   1. OK on a case: it flies off the shelf and opens. The inside of the cover shows the inner insert
 *      with the story written over it in black felt-tip; the disc rests in its tray. The case waits.
 *   2. OK again: the disc lifts from the hub, spins up and comes towards you until it fills the
 *      screen, then the film starts. Back closes the case at any time.
 *
 * Opened from the phone or from search, step 2 follows by itself after a short pause.
 *
 * With trailer moments on (Settings), the case turns sideways as it leaves the shelf and opens wide: the
 * story is written across the inside of the cover and the film's trailer plays in the tray, where the
 * disc would rest (a TrailerSlot lays the player over it). OK then lets the trailer grow over the whole screen and
 * dissolve, and the film opens.
 */
public class DvdOpeningView extends View {

    public interface Callback {
        void onLaunch();
        void onCancelled();

        /** Left or right on an open case: the next film's case opens instead. False when there is no neighbour. */
        default boolean onNeighbor(int delta) {
            return false;
        }
    }

    /** Where the trailer plays: told the tray's screen once the case is open, and when to stop. */
    public interface TrailerSlot {
        /** The case begins to open: start loading the trailer out of sight. */
        default void prepare(Movie movie) {}

        void show(Movie movie, RectF screen, float corner);
        void hide();

        /** Gently translates the overlaid trailer frame in lockstep with the open DVD case's hover float. */
        default void setFloatOffset(float dx, float dy) {}

        /** OK with the trailer playing: its frame grows over the whole screen ({@code grown}), then dissolves ({@code done}). */
        default void fillScreen(Runnable grown, Runnable done) {
            done.run();
        }
    }

    /** The trailer has filled the screen: from here on the view is black until the film is in front. */
    private boolean blackout;

    private static final long FLY_DURATION = 720, OPEN_START = 140, OPEN_END = 1080;
    private static final long PLAY_TOTAL = 1350, PLAY_LAUNCH = 1180;
    private static final float OPEN_ANGLE = 174f;

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint hintPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint hintKeyPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Matrix m = new Matrix();
    private final RectF r = new RectF();
    private final float[] src = new float[8], dst = new float[8];

    private DvdCase dvd;
    private View sourceView;
    private View backgroundStage;
    private View[] backdropLayers;
    private Bitmap blurredStageFallback;
    private int lastAppliedBlurRadius = -1;
    private final Paint blurredStagePaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
    private Shader vignetteShade;
    private int vignetteW = -1, vignetteH = -1;
    private Bitmap inner, disc;
    private RectF from;
    private int accent;
    /** Step 1 clock (ms) and step 2 clock (ms, -1 until the second OK). */
    private long t, play = -1;
    private boolean launched;
    private ValueAnimator anim;
    private ValueAnimator hoverAnim;
    private float hoverPhase;
    private long hoverStartedMs;
    private static Bitmap softShadowBitmap;
    private Callback callback;
    private float spin;
    private Shader roomGlow, anamorphicWideGlow, anamorphicCoreGlow, discGlow, sheen, mirrorSheen, trayShade;
    private float discGlowR;
    private final RectF anamorphicRect = new RectF();
    private int caseW, caseH;
    private final Runnable autoPlay = this::startPlay;
    private boolean landscape, trailerShown;
    private Bitmap coverL;
    private Movie movie;
    private TrailerSlot slot;
    private final Paint caseShadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF caseShadowRect = new RectF();
    // Cached reusable draw objects (zero per-frame allocations in onDraw/drawTray/drawDisc/drawSpineGutter)
    private final Paint discShadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint discGleamPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint discRingPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float cachedDiscGleamD = -1f;
    private final TextPaint trailerMarkerPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Paint trailerUnderlinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path trailerUnderlinePath = new Path();
    private final RectF spineCapRect = new RectF();
    private final RectF trayScRect = new RectF();
    private float cachedSpineSx = -1f, cachedSpineSw = -1f, cachedSpineOpen = -1f;
    private String cachedSpineTheme = "";
    private int cachedSpineAccent = 0;
    private Shader cachedSpineAoShader, cachedSpineBodyShader;
    private float cachedTrayL = -1f, cachedTrayW = -1f, cachedTrayOpenQ = -1f;
    private Shader cachedTrayShadowShader;
    private float cachedScL = -1f, cachedScT = -1f, cachedScR = -1f, cachedScB = -1f;
    private Shader cachedScGlassShader;
    private float cachedHintY = -1f, cachedHintH = -1f;
    private Shader cachedHintGlassShader, cachedHintRimShader;

    public void setTrailerSlot(TrailerSlot s) {
        slot = s;
    }

    /** Links the underlying Home stage view so opening a DVD smoothly blurs, dims, and recedes everything behind it. */
    public void setBackgroundStage(View stage) {
        if (this.backgroundStage != stage) {
            clearBackgroundBlur();
            this.backgroundStage = stage;
        }
    }

    /** Full scene stack (room environment, stage scroll, curtains) captured once into an f/1.8 optical bokeh backdrop. */
    public void setBackdropLayers(View... layers) {
        this.backdropLayers = layers;
    }

    /** Hides the shelf's original DvdCaseView while the 3D opening animation is active so there is no double image. */
    public void setSourceView(View v) {
        if (sourceView != null && sourceView != v) {
            sourceView.setAlpha(1f);
        }
        sourceView = v;
    }

    /**
     * Realistic shallow-DoF backdrop blur preset [downscaleDivisor, opticalBlurRadiusPx]:
     * keeps a natural, photographic ~6-7px optical bokeh spread across all hardware tiers so room
     * architecture, neighboring DVD art, clock, and tiles remain smoothly recognizable without blocky squares.
     */
    public static int[] computeApertureBlurSpec(com.cinetv.launcher.device.PerformanceProfile.Tier tier, boolean gpuLimited) {
        if (tier == com.cinetv.launcher.device.PerformanceProfile.Tier.LOW || gpuLimited) {
            return new int[]{3, 2};
        }
        if (tier == com.cinetv.launcher.device.PerformanceProfile.Tier.MID) {
            return new int[]{2, 3};
        }
        return new int[]{2, 4};
    }

    private void captureOpticalBackdrop() {
        if (blurredStageFallback != null && !blurredStageFallback.isRecycled()) {
            try { blurredStageFallback.recycle(); } catch (Throwable ignored) {}
        }
        blurredStageFallback = null;
        View[] layers = (backdropLayers != null && backdropLayers.length > 0)
                ? backdropLayers
                : (backgroundStage != null ? new View[]{backgroundStage} : null);
        if (layers == null) return;
        int sw = getWidth(), sh = getHeight();
        if (sw <= 16 || sh <= 16) {
            for (View layer : layers) {
                if (layer != null && layer.getWidth() > 16 && layer.getHeight() > 16) {
                    sw = layer.getWidth();
                    sh = layer.getHeight();
                    break;
                }
            }
        }
        if (sw <= 16 || sh <= 16) return;
        try {
            Context ctx = getContext();
            boolean ultraLow = com.cinetv.launcher.device.PerformanceProfile.ultraLowRam(ctx);
            boolean lowMem = ultraLow || com.cinetv.launcher.device.PerformanceProfile.lowMemory(ctx);
            int[] spec = computeApertureBlurSpec(
                    com.cinetv.launcher.device.PerformanceProfile.tier(ctx),
                    com.cinetv.launcher.device.PerformanceProfile.gpuLimited(ctx));
            int div = ultraLow ? 4 : (lowMem ? 3 : Math.min(3, Math.max(2, spec[0])));
            int rad = ultraLow ? Math.min(6, spec[1]) : spec[1];
            int bw = Math.max(96, sw / div);
            int bh = Math.max(54, sh / div);
            Bitmap snap;
            if (!lowMem && div > 2) {
                // Two-step optical downsample (1/2 -> 1/div) eliminates bilinear grid aliasing on sharp UI edges
                int mw = Math.max(bw, sw / 2);
                int mh = Math.max(bh, sh / 2);
                Bitmap half = Bitmap.createBitmap(mw, mh, Bitmap.Config.ARGB_8888);
                snap = null;
                try {
                    Canvas hc = new Canvas(half);
                    hc.drawColor(Color.BLACK);
                    hc.scale(mw / (float) sw, mh / (float) sh);
                    for (View layer : layers) {
                        if (layer == null || layer.getVisibility() != VISIBLE) continue;
                        int save = hc.save();
                        hc.translate(layer.getLeft() - layer.getScrollX(), layer.getTop() - layer.getScrollY());
                        layer.draw(hc);
                        hc.restoreToCount(save);
                    }
                    snap = Bitmap.createScaledBitmap(half, bw, bh, true);
                } finally {
                    if (half != null && half != snap && !half.isRecycled()) half.recycle();
                }
                if (snap != null && (!snap.isMutable() || snap.getConfig() != Bitmap.Config.ARGB_8888)) {
                    Bitmap mut = snap.copy(Bitmap.Config.ARGB_8888, true);
                    if (mut != null) {
                        snap.recycle();
                        snap = mut;
                    }
                }
            } else {
                snap = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
                Canvas sc = new Canvas(snap);
                sc.drawColor(Color.BLACK);
                sc.scale(bw / (float) sw, bh / (float) sh);
                for (View layer : layers) {
                    if (layer == null || layer.getVisibility() != VISIBLE) continue;
                    int save = sc.save();
                    sc.translate(layer.getLeft() - layer.getScrollX(), layer.getTop() - layer.getScrollY());
                    layer.draw(sc);
                    sc.restoreToCount(save);
                }
            }
            Blur.opticalBokeh(snap, rad, ultraLow ? 1 : 2);
            if (!lowMem) {
                ThemeArt.applyTriangularDither(snap);
            }
            blurredStageFallback = snap;
        } catch (Throwable ignored) {
            blurredStageFallback = null;
        }
    }

    private void applyFallbackLiveBlur(float roomDim) {
        if (backgroundStage == null) return;
        float d = clamp(roomDim);
        float scale = 1f - 0.025f * d;
        backgroundStage.setScaleX(scale);
        backgroundStage.setScaleY(scale);
        backgroundStage.setAlpha(1f - 0.14f * d);
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            int rad = Math.round(d * 6.5f);
            if (rad != lastAppliedBlurRadius) {
                lastAppliedBlurRadius = rad;
                if (rad <= 1) {
                    backgroundStage.setRenderEffect(null);
                } else {
                    backgroundStage.setRenderEffect(android.graphics.RenderEffect.createBlurEffect(
                            rad, rad, Shader.TileMode.CLAMP));
                }
            }
        }
    }

    private void clearBackgroundBlur() {
        if (backgroundStage != null) {
            backgroundStage.setScaleX(1f);
            backgroundStage.setScaleY(1f);
            backgroundStage.setAlpha(1f);
            if (android.os.Build.VERSION.SDK_INT >= 31) {
                backgroundStage.setRenderEffect(null);
            }
        }
        lastAppliedBlurRadius = -1;
        if (blurredStageFallback != null && !blurredStageFallback.isRecycled()) {
            try { blurredStageFallback.recycle(); } catch (Throwable ignored) {}
        }
        blurredStageFallback = null;
    }

    public DvdOpeningView(Context ctx) {
        super(ctx);
        setFocusable(true);
        // INVISIBLE, not GONE: the view stays laid out so it knows the screen size before it plays.
        setVisibility(INVISIBLE);
        hintPaint.setTypeface(FontManager.getMedium(ctx));
        hintPaint.setTextSize(UiKit.pxf(22));
        hintPaint.setColor(Color.argb(220, 240, 240, 245));
        hintKeyPaint.setTypeface(FontManager.getBold(ctx));
        hintKeyPaint.setTextSize(UiKit.pxf(22));
        hintKeyPaint.setColor(Color.parseColor("#38BDF8"));
        trailerMarkerPaint.setTypeface(FontManager.getMarker(ctx));
        trailerMarkerPaint.setColor(Color.WHITE);
        trailerMarkerPaint.setShadowLayer(UiKit.pxf(4), 0, UiKit.pxf(2f), Color.argb(185, 0, 0, 0));
        trailerUnderlinePaint.setColor(Color.argb(215, 255, 255, 255));
        trailerUnderlinePaint.setStrokeCap(Paint.Cap.ROUND);
        trailerUnderlinePaint.setStyle(Paint.Style.STROKE);
    }

    public boolean isPlaying() {
        return getVisibility() == VISIBLE;
    }

    private int scaledTex(int px) {
        return Math.max(2, Math.round(px * com.cinetv.launcher.device.PerformanceProfile.openingTextureScale(getContext())));
    }

    /** Size of the inner insert texture for the current screen (bake it with {@link #bakeInner}). */
    public int innerWidth() {
        if (caseW > 0) return scaledTex(caseW);
        int w = getWidth() > 0 ? getWidth() : 1920;
        int h = getHeight() > 0 ? getHeight() : 1080;
        if (landscape) {
            float tw = Math.min((w * 0.88f) / 2f, (h * 0.55f) / DvdCase.ASPECT);
            return scaledTex(Math.max(2, Math.round(tw)));
        } else {
            float tw = Math.min((w * 0.88f) / 2f, (h * 0.68f) * DvdCase.ASPECT);
            return scaledTex(Math.max(2, Math.round(tw)));
        }
    }

    public int innerHeight() {
        if (caseH > 0) return scaledTex(caseH);
        int w = getWidth() > 0 ? getWidth() : 1920;
        int h = getHeight() > 0 ? getHeight() : 1080;
        if (landscape) {
            float tw = Math.min((w * 0.88f) / 2f, (h * 0.55f) / DvdCase.ASPECT);
            return scaledTex(Math.max(2, Math.round(tw * DvdCase.ASPECT)));
        } else {
            float tw = Math.min((w * 0.88f) / 2f, (h * 0.68f) * DvdCase.ASPECT);
            return scaledTex(Math.max(2, Math.round(tw / DvdCase.ASPECT)));
        }
    }

    /**
     * {@code fromScreen} is the case's rectangle on screen, so the flight starts exactly where it was.
     * With {@code autoPlayAfterMs} > 0 the disc comes out by itself after the case has opened.
     */
    public void play(DvdCase dvd, Movie movie, RectF fromScreen, long autoPlayAfterMs, Callback cb) {
        if (dvd == null || movie == null || dvd.cover == null || dvd.cover.isRecycled() || getHeight() == 0) {
            if (cb != null) cb.onLaunch();
            return;
        }
        closing = false;
        this.dvd = dvd;
        this.from = fromScreen;
        this.callback = cb;
        this.accent = dvd.accent;
        this.movie = movie;
        // trailer moments: the case lies sideways and opens wide, the trailer in its tray (falls back to vertical disc mode if trailer is missing or country-blocked)
        landscape = slot != null && com.cinetv.launcher.service.Prefs.trailerMoments(getContext())
                && TrailerPlayer.available(getContext())
                && com.cinetv.launcher.service.MovieCatalog.hasPlayableTrailer(getContext(), movie, 0);
        trailerShown = false;
        if (landscape && movie != null) {
            final Context appCtx = getContext().getApplicationContext();
            final Movie targetMovie = movie;
            slot.prepare(movie);
            new Thread(() -> {
                com.cinetv.launcher.service.MovieCatalog.trailerKey(appCtx, targetMovie);
            }, "cinetv-dvd-tr-check").start();
        }
        int w = getWidth(), h = getHeight();
        if (landscape) {
            float maxW = (w * 0.88f) / 2f;
            float maxH = h * 0.70f;
            float targetH = h * 0.55f;
            float targetW = targetH / DvdCase.ASPECT;
            if (targetW > maxW) { targetW = maxW; targetH = targetW * DvdCase.ASPECT; }
            if (targetH > maxH) { targetH = maxH; targetW = targetH / DvdCase.ASPECT; }
            caseH = Math.max(2, Math.round(targetH));
            caseW = Math.max(2, Math.round(targetW));

            Matrix rot = new Matrix();
            rot.postRotate(90);
            try {
                coverL = Bitmap.createBitmap(dvd.cover, 0, 0, dvd.cover.getWidth(), dvd.cover.getHeight(), rot, true);
            } catch (Throwable oom) {
                if (cb != null) cb.onLaunch();
                return;
            }
        } else {
            float maxW = (w * 0.88f) / 2f;
            float maxH = h * 0.74f;
            float targetH = h * 0.68f;
            float targetW = targetH * DvdCase.ASPECT;
            if (targetW > maxW) { targetW = maxW; targetH = targetW / DvdCase.ASPECT; }
            if (targetH > maxH) { targetH = maxH; targetW = targetH * DvdCase.ASPECT; }
            caseH = Math.max(2, Math.round(targetH));
            caseW = Math.max(2, Math.round(targetW));

            coverL = null;
        }
        Bitmap still = null;
        if (movie != null && movie.backdropUrl != null && !movie.backdropUrl.isEmpty()) {
            still = PosterCache.getFast(movie.backdropUrl);
        }
        if (sourceView != null) sourceView.setAlpha(0f);
        captureOpticalBackdrop();
        final int discSize = Math.round(Math.min(caseW, caseH) * 0.88f);
        final int texW = scaledTex(caseW);
        final int texH = scaledTex(caseH);
        try {
            inner = bakeInner(getContext(), texW, texH, dvd.cover, still, movie, accent);
            // In landscape trailer mode no disc is ever drawn unless switchToVerticalDiscMode() runs.
            disc = landscape ? null : bakeDisc(getContext(), dvd.cover, movie.coverTitle(), scaledTex(discSize));
        } catch (Throwable oom) {
            if (sourceView != null) sourceView.setAlpha(1f);
            if (cb != null) cb.onLaunch();
            return;
        }
        int vividGlow = vividFilmAccent(accent);
        int softFilmHalo = SpatialOptics.blendArgb(vividGlow, 0xFF1E293B, 0.45f);
        roomGlow = new RadialGradient(w / 2f, h / 2f, h * 0.68f,
                new int[]{UiKit.withAlpha(softFilmHalo, 44), UiKit.withAlpha(softFilmHalo, 16), Color.TRANSPARENT},
                new float[]{0f, 0.46f, 1f}, Shader.TileMode.CLAMP);
        // Physically restrained optical rim streak harmonized with the film's own color (zero synthetic cyan oval)
        int streakTint = SpatialOptics.blendArgb(vividGlow, Color.WHITE, 0.42f);
        anamorphicWideGlow = new LinearGradient(w * 0.12f, h * 0.5f, w * 0.88f, h * 0.5f,
                new int[]{Color.TRANSPARENT, UiKit.withAlpha(streakTint, 12), UiKit.withAlpha(streakTint, 22), UiKit.withAlpha(streakTint, 12), Color.TRANSPARENT},
                new float[]{0f, 0.28f, 0.50f, 0.72f, 1f}, Shader.TileMode.CLAMP);
        anamorphicCoreGlow = new LinearGradient(w * 0.28f, h * 0.5f, w * 0.72f, h * 0.5f,
                new int[]{Color.TRANSPARENT, UiKit.withAlpha(Color.WHITE, 14), UiKit.withAlpha(Color.WHITE, 26), UiKit.withAlpha(Color.WHITE, 14), Color.TRANSPARENT},
                new float[]{0f, 0.30f, 0.50f, 0.70f, 1f}, Shader.TileMode.CLAMP);
        discGlowR = discSize * 1.06f * 0.62f;
        discGlow = new RadialGradient(0, 0, discGlowR, new int[]{UiKit.withAlpha(vividGlow, 155), Color.TRANSPARENT}, null, Shader.TileMode.CLAMP);
        // Subtle satin metallic under-sheen across the silkscreened disc label (never loud/cartoonish)
        sheen = new SweepGradient(0, 0,
                new int[]{
                        0x00FFFFFF, 0x26E0F2FE, 0x3CFFFFFF, 0x22DDD6FE, 0x00FFFFFF,
                        0x00FFFFFF, 0x26FEF3C7, 0x38FFFFFF, 0x22BAE6FD, 0x00FFFFFF
                },
                new float[]{
                        0f, 0.08f, 0.16f, 0.24f, 0.34f,
                        0.50f, 0.58f, 0.66f, 0.74f, 0.84f
                });
        // High-dispersion prismatic diffraction strictly for exposed metallic mirror lead-in & outer rim
        mirrorSheen = new SweepGradient(0, 0,
                new int[]{
                        0x00FFFFFF, 0x85FF4D6D, 0x88FFB703, 0x8838D9A9, 0x8838BDF8, 0x80A855F7, 0x00FFFFFF,
                        0x00FFFFFF, 0x85FF4D6D, 0x88FFB703, 0x8838D9A9, 0x8838BDF8, 0x80A855F7, 0x00FFFFFF
                },
                new float[]{
                        0f, 0.06f, 0.13f, 0.21f, 0.29f, 0.36f, 0.44f,
                        0.50f, 0.56f, 0.63f, 0.71f, 0.79f, 0.86f, 0.94f
                });
        trayShade = trayShade(accent);
        trayArt = bakeTray(texW, texH, accent);
        launched = false;
        t = 0;
        play = -1;
        spin = 0;
        removeCallbacks(autoPlay);
        setVisibility(VISIBLE);
        requestFocus();
        setLayerType(LAYER_TYPE_HARDWARE, null);
        if (anim != null) anim.cancel();
        anim = ValueAnimator.ofFloat(0, OPEN_END);
        anim.setDuration(OPEN_END);
        anim.setInterpolator(new LinearInterpolator());
        anim.addUpdateListener(a -> {
            t = (long) (float) a.getAnimatedValue();
            invalidate();
        });
        anim.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(android.animation.Animator animation) {
                setLayerType(LAYER_TYPE_NONE, null);
                if (!closing && play < 0 && !launched && getVisibility() == VISIBLE) {
                    startHoverFloat();
                }
            }
        });
        stopHoverFloat();
        anim.start();
        if (autoPlayAfterMs > 0) postDelayed(autoPlay, OPEN_END + autoPlayAfterMs);
    }

    /** Pure harmonic hover math for the gently floating open DVD case (returns [dx, dy, tiltDeg]). */
    public static float[] computeHoverOffset(float phaseRad, float weight, float ampX, float ampY, float ampTiltDeg) {
        float w = Math.max(0f, Math.min(1f, weight));
        float dx = (float) Math.sin(phaseRad * 0.5f) * ampX * w;
        float dy = (float) Math.sin(phaseRad) * ampY * w;
        float tilt = (float) Math.cos(phaseRad + 0.55f) * ampTiltDeg * w;
        return new float[]{dx, dy, tilt};
    }

    /**
     * Computes the exact horizontal offset of the right tray center from screen center ({@code w / 2})
     * so the full open DVD spread (3D perspective-projected left cover + spine gutter + right tray)
     * sits dead-center on screen in both landscape trailer mode and portrait disc mode.
     */
    public static float computeOpenCenterShiftX(float caseW, float caseH, float open, float openAngleDeg) {
        if (caseW <= 0f || caseH <= 0f || open <= 0f) return 0f;
        double a = Math.toRadians(openAngleDeg);
        float d = caseH * 3.4f;
        float spineFull = caseW * 0.054f;
        float fx = (float) Math.cos(a) * caseW;
        float fz = (float) -Math.sin(a) * caseW;
        float f = d / Math.max(1f, d + fz);
        float fullLeftExtent = Math.max(caseW, spineFull - fx * f);
        return (fullLeftExtent * 0.5f) * Math.max(0f, Math.min(1f, open));
    }

    /** Pre-baked feathered Gaussian drop-shadow 9-style sprite for photorealistic soft penumbra on all TV GPUs. */
    private static synchronized Bitmap ensureSoftShadowBitmap() {
        if (softShadowBitmap != null && !softShadowBitmap.isRecycled()) return softShadowBitmap;
        int sw = 160, sh = 120;
        Bitmap bmp = Bitmap.createBitmap(sw, sh, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        // Core shadow body inset 36x32px inside 160x120 so 3-pass radius-10 Gaussian bokeh reaches pure 0 alpha before edges
        p.setColor(Color.argb(230, 1, 2, 5));
        c.drawRoundRect(new RectF(36f, 32f, sw - 36f, sh - 32f), 8f, 8f, p);
        Blur.opticalBokeh(bmp, 10, 3);
        softShadowBitmap = bmp;
        return bmp;
    }

    private void startHoverFloat() {
        stopHoverFloat();
        if (MotionChoreographer.reduced(getContext())) return;
        hoverPhase = 0f;
        hoverStartedMs = android.os.SystemClock.uptimeMillis();
        hoverAnim = ValueAnimator.ofFloat(0f, (float) (Math.PI * 2.0));
        hoverAnim.setDuration(9600L);
        hoverAnim.setRepeatCount(ValueAnimator.INFINITE);
        hoverAnim.setRepeatMode(ValueAnimator.RESTART);
        hoverAnim.setInterpolator(new LinearInterpolator());
        hoverAnim.addUpdateListener(a -> {
            if (getVisibility() != VISIBLE || play >= 0 || closing) {
                stopHoverFloat();
                return;
            }
            hoverPhase = (float) a.getAnimatedValue();
            invalidate();
        });
        hoverAnim.start();
    }

    private void stopHoverFloat() {
        if (hoverAnim != null) {
            hoverAnim.cancel();
            hoverAnim = null;
        }
        hoverPhase = 0f;
        if (slot != null) slot.setFloatOffset(0f, 0f);
    }

    @Override
    protected void onDetachedFromWindow() {
        stopHoverFloat();
        super.onDetachedFromWindow();
    }

    /** The synopsis arrived (and maybe a backdrop): the note appears inside the open cover. */
    /** True while this film's case is the one open. */
    public boolean isShowing(Movie m) {
        return m != null && m == movie && getVisibility() == VISIBLE;
    }

    public void setInner(Bitmap baked) {
        if (baked == null || getVisibility() != VISIBLE) return;
        int expectW = scaledTex(caseW);
        int expectH = scaledTex(caseH);
        if (caseW > 0 && caseH > 0 && (baked.getWidth() != expectW || baked.getHeight() != expectH) && dvd != null) {
            inner = bakeInner(getContext(), expectW, expectH, dvd.cover, null, movie, accent);
        } else {
            inner = baked;
        }
        invalidate();
    }

    /** Switches an open or opening case to vertical disc mode when no playable trailer is available. */
    public void switchToVerticalDiscMode() {
        if (!landscape || dvd == null || getVisibility() != VISIBLE) return;
        if (slot != null) slot.hide();
        landscape = false;
        trailerShown = false;
        coverL = null;
        int w = getWidth() > 0 ? getWidth() : 1920;
        int h = getHeight() > 0 ? getHeight() : 1080;
        float maxW = (w * 0.88f) / 2f;
        float maxH = h * 0.74f;
        float targetH = h * 0.68f;
        float targetW = targetH * DvdCase.ASPECT;
        if (targetW > maxW) { targetW = maxW; targetH = targetW / DvdCase.ASPECT; }
        if (targetH > maxH) { targetH = maxH; targetW = targetH * DvdCase.ASPECT; }
        caseH = Math.max(2, Math.round(targetH));
        caseW = Math.max(2, Math.round(targetW));
        int texW = scaledTex(caseW);
        int texH = scaledTex(caseH);
        trayShade = trayShade(accent);
        trayArt = bakeTray(texW, texH, accent);
        int discSize = Math.round(Math.min(caseW, caseH) * 0.88f);
        disc = bakeDisc(getContext(), dvd.cover, movie != null ? movie.coverTitle() : "", scaledTex(discSize));
        discGlowR = discSize * 1.06f * 0.62f;
        discGlow = new RadialGradient(0, 0, discGlowR, new int[]{UiKit.withAlpha(vividFilmAccent(accent), 155), Color.TRANSPARENT}, null, Shader.TileMode.CLAMP);
        Bitmap still = (movie != null && movie.backdropUrl != null && !movie.backdropUrl.isEmpty())
                ? PosterCache.getFast(movie.backdropUrl) : null;
        inner = bakeInner(getContext(), texW, texH, dvd.cover, still, movie, accent);
        invalidate();
    }

    /** Step 2: the disc lifts, spins up and comes towards the viewer; the film starts. */
    private void startPlay() {
        if (play >= 0 || dvd == null) return;
        stopHoverFloat();
        removeCallbacks(autoPlay);
        if (landscape) {
            // Trailer mode: no disc. The playing trailer grows over the whole screen and dissolves, then the film opens.
            removeCallbacks(autoPlay);
            if (slot != null && trailerShown) {
                play = 0;
                slot.fillScreen(() -> {
                    blackout = true;
                    invalidate();
                }, () -> {
                    if (!launched) launch();
                });
            } else if (!launched) {
                launch();
            }
            return;
        }
        if (slot != null) slot.hide();
        if (anim != null) anim.cancel();
        com.cinetv.launcher.device.SystemAudio.playUi(getContext(), com.cinetv.launcher.device.SystemAudio.Sfx.POP);
        t = OPEN_END;
        play = 0;
        anim = ValueAnimator.ofFloat(0, PLAY_TOTAL);
        anim.setDuration(PLAY_TOTAL);
        anim.setInterpolator(new LinearInterpolator());
        anim.addUpdateListener(a -> {
            play = (long) (float) a.getAnimatedValue();
            float progress = clamp(play / (float) PLAY_TOTAL);
            // Smooth exponential motor spin-up: starts with authentic torque, reaches high-speed blur
            spin = (float) (Math.pow(progress, 2.2) * 2160f);
            if (!launched && play >= PLAY_LAUNCH) launch();
            invalidate();
        });
        anim.start();
    }

    public void dismiss() {
        com.cinetv.launcher.ai.EmaLightningTts.stop();
        stopHoverFloat();
        if (slot != null) slot.hide();
        if (anim != null) anim.cancel();
        removeCallbacks(autoPlay);
        clearBackgroundBlur();
        if (sourceView != null) {
            sourceView.setAlpha(1f);
            sourceView = null;
        }
        setLayerType(LAYER_TYPE_NONE, null);
        setVisibility(INVISIBLE);
        inner = null;
        disc = null;
        trayArt = null;
        coverL = null;
        dvd = null;
        movie = null;
        callback = null;
        blackout = false;
    }

    /** Drops cached shaders and off-screen shadow sprites when Home moves behind another app. */
    public void trimMemory() {
        softShadowBitmap = null;
        if (!isPlaying()) {
            dismiss();
            roomGlow = null;
            anamorphicWideGlow = null;
            anamorphicCoreGlow = null;
            discGlow = null;
            sheen = null;
            mirrorSheen = null;
            trayShade = null;
            vignetteShade = null;
            vignetteW = -1;
            vignetteH = -1;
            cachedSpineAoShader = null;
            cachedSpineBodyShader = null;
            cachedSpineSx = -1f;
            cachedSpineSw = -1f;
            cachedSpineOpen = -1f;
            cachedTrayShadowShader = null;
            cachedTrayL = -1f;
            cachedTrayW = -1f;
            cachedTrayOpenQ = -1f;
            cachedScGlassShader = null;
            cachedScL = -1f;
            cachedScT = -1f;
            cachedScR = -1f;
            cachedScB = -1f;
            cachedHintGlassShader = null;
            cachedHintRimShader = null;
            cachedHintY = -1f;
            cachedHintH = -1f;
            cachedDiscGleamD = -1f;
        }
    }

    private boolean closing;
    private final android.graphics.Path trayClip = new android.graphics.Path();
    private final RectF trayDst = new RectF();
    private final Paint stillPaint = new Paint(Paint.FILTER_BITMAP_FLAG);

    /** Back: the opening played backwards along one continuous quintic curve, then the case is on the shelf again. */
    private void close() {
        if (closing) return;
        if (play >= 0 || launched || t <= 0) {
            Callback cb = callback;
            dismiss();
            if (cb != null && !launched) cb.onCancelled();
            return;
        }
        closing = true;
        stopHoverFloat();
        com.cinetv.launcher.ai.EmaLightningTts.stop();
        if (slot != null) slot.hide();
        trailerShown = true; // the trailer does not come back while the cover closes
        removeCallbacks(autoPlay);
        if (anim != null) anim.cancel();
        setLayerType(LAYER_TYPE_HARDWARE, null);
        final long from = t;
        final long closeDur = Math.max(280L, Math.round(760f * (from / (float) OPEN_END)));
        anim = ValueAnimator.ofFloat(from, 0);
        anim.setDuration(closeDur);
        anim.setInterpolator(new LinearInterpolator());
        anim.addUpdateListener(a -> {
            t = (long) (float) a.getAnimatedValue();
            invalidate();
        });
        anim.addListener(new android.animation.AnimatorListenerAdapter() {
            private boolean cancelled;

            @Override
            public void onAnimationCancel(android.animation.Animator animation) {
                cancelled = true;
            }

            @Override
            public void onAnimationEnd(android.animation.Animator animation) {
                closing = false;
                if (cancelled) return;
                Callback cb = callback;
                dismiss();
                if (cb != null && !launched) cb.onCancelled();
            }
        });
        anim.start();
    }

    private void launch() {
        launched = true;
        com.cinetv.launcher.ai.EmaLightningTts.stop();
        if (callback != null) callback.onLaunch();
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (closing) return true;
        if (keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_ESCAPE) {
            if (event.getRepeatCount() == 0) close();
            return true;
        }
        if ((keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT)
                && event.getRepeatCount() == 0 && play < 0 && !launched && callback != null) {
            Callback cb = callback;
            dismiss();
            if (!cb.onNeighbor(keyCode == KeyEvent.KEYCODE_DPAD_LEFT ? -1 : 1)) cb.onCancelled();
            return true;
        }
        if ((keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER
                || keyCode == KeyEvent.KEYCODE_MEDIA_PLAY || keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
                && event.getRepeatCount() == 0) {
            if (play < 0 && t < OPEN_END) {
                // Still opening: skip to the open case.
                if (anim != null) anim.cancel();
                t = OPEN_END;
                invalidate();
            } else if (play < 0) {
                startPlay();
            } else if (!launched) {
                launch();
            }
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN
                || keyCode == KeyEvent.KEYCODE_VOLUME_MUTE) {
            return false;
        }
        return true;
    }

    /** Handles an AirMouse click when the 3D DVD case is open: clicking the open case starts playback, clicking outside closes it. */
    public boolean handleAirMouseClick(int screenX, int screenY) {
        if (getVisibility() != VISIBLE || dvd == null) return false;
        if (closing) return true;
        int w = getWidth(), h = getHeight();
        float dx = Math.abs(screenX - w * 0.5f);
        float dy = Math.abs(screenY - h * 0.5f);
        boolean insideCase = dx <= caseW * 1.18f && dy <= caseH * 0.62f;
        if (insideCase) {
            if (play < 0 && t < OPEN_END) {
                if (anim != null) anim.cancel();
                t = OPEN_END;
                invalidate();
            } else if (play < 0) {
                startPlay();
            } else if (!launched) {
                launch();
            }
        } else {
            close();
        }
        return true;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (blackout) {
            canvas.drawColor(Color.BLACK);
            return;
        }
        if (dvd == null) return;
        int w = getWidth(), h = getHeight();
        // Overlapping flight and cover swing with C2-continuous quintic easing:
        // the case never stops dead at an intermediate point before swinging open.
        float fly = quinticInOut(clamp(t / (float) FLY_DURATION));
        float open = quinticInOut(clamp((t - OPEN_START) / (float) (OPEN_END - OPEN_START)));
        float roomDim = quinticInOut(clamp(t / 620f));
        float rise = play < 0 ? 0f : quinticInOut(clamp(play / 260f));
        float approach = play < 0 ? 0f : quinticInOut(clamp((play - 180) / 950f));

        // Draw single pre-baked linear-light f/1.8 optical bokeh snapshot with gentle lens focus breathing
        // so the clock, neighboring DVDs, room architecture, and app tiles stay visible in creamy bokeh.
        if (blurredStageFallback != null && !blurredStageFallback.isRecycled()) {
            if (roomDim > 0.005f) {
                float breath = 1f + 0.022f * roomDim;
                float bw = w * breath, bh = h * breath;
                blurredStagePaint.setAlpha(Math.round(255f * roomDim));
                r.set((w - bw) * 0.5f, (h - bh) * 0.5f, (w + bw) * 0.5f, (h + bh) * 0.5f);
                canvas.drawBitmap(blurredStageFallback, null, r, blurredStagePaint);
            }
        } else {
            applyFallbackLiveBlur(roomDim);
        }

        // Restrained optical veil & mild f/1.8 corner vignetting so behind-case elements remain readable & visible
        if (roomDim > 0.01f) {
            String curThemeId = com.cinetv.launcher.service.ThemeManager.current(getContext()).id;
            int veilMax = "closet".equals(curThemeId) ? 34 : 52;
            canvas.drawColor(Color.argb(Math.round(veilMax * roomDim), 3, 5, 10));

            if (vignetteShade == null || vignetteW != w || vignetteH != h) {
                vignetteW = w;
                vignetteH = h;
                vignetteShade = new RadialGradient(w * 0.5f, h * 0.5f, Math.max(w, h) * 0.72f,
                        new int[]{Color.TRANSPARENT, Color.argb(26, 0, 0, 0), Color.argb(88, 0, 0, 0)},
                        new float[]{0f, 0.58f, 1f}, Shader.TileMode.CLAMP);
            }
            fill.setShader(vignetteShade);
            fill.setAlpha(Math.round(255f * roomDim));
            canvas.drawRect(0, 0, w, h, fill);

            // Balanced film-accent cinema aura + blue Hollywood anamorphic lens flare behind the opened case
            fill.setShader(roomGlow);
            fill.setAlpha(Math.round(255f * roomDim));
            canvas.drawRect(0, 0, w, h, fill);

            // Physically grounded room bloom only (no artificial horizontal oval lens-flare bars behind the case)
            fill.setShader(null);
            fill.setAlpha(255);
        }

        float caseH = this.caseH, caseW = this.caseW;
        // Whisper-subtle, barely-perceptible breathing oscillation while open, with smooth C2 ramp-in (zero jump)
        float hoverRamp = hoverStartedMs > 0
                ? clamp((android.os.SystemClock.uptimeMillis() - hoverStartedMs) / 1400f) : 0f;
        float smoothRamp = hoverRamp * hoverRamp * (3f - 2f * hoverRamp);
        float hoverWeight = (play < 0 && !closing && hoverAnim != null && hoverAnim.isRunning())
                ? (open * smoothRamp) : 0f;
        float floatX = (float) Math.sin(hoverPhase) * UiKit.pxf(0.65f) * hoverWeight;
        float floatY = (float) Math.sin(hoverPhase) * UiKit.pxf(1.45f) * hoverWeight;
        float floatTilt = (landscape ? 0f : (float) Math.sin(hoverPhase + 0.65f) * 0.24f * hoverWeight);
        float openShiftX = computeOpenCenterShiftX(caseW, caseH, open, OPEN_ANGLE);
        float tx = w / 2f + openShiftX;
        float cx = from.centerX() + (w / 2f - from.centerX()) * fly + (tx - w / 2f) + floatX;
        float arcLiftY = -UiKit.pxf(16) * (float) Math.sin(fly * Math.PI);
        float cy = from.centerY() + (h / 2f - from.centerY()) * fly + arcLiftY + floatY;
        if (landscape && trailerShown && slot != null && play < 0) {
            slot.setFloatOffset(floatX, floatY);
        }
        // sideways (trailer moments): the case starts as it stood on the shelf and turns as it flies
        float fromW = landscape ? from.height() : from.width(), fromH = landscape ? from.width() : from.height();
        float cw = fromW + (caseW - fromW) * fly;
        float ch = fromH + (caseH - fromH) * fly;
        float left = cx - cw / 2f, top = cy - ch / 2f;

        // The disc lies in the tray, under the front cover, until it is played; then it rises above all.
        float d = Math.min(cw, ch) * 0.88f;
        float dcx = left + cw / 2f, dcy = top + ch / 2f;
        float x = dcx + (w / 2f - dcx) * approach;
        float y = dcy - rise * d * 0.03f + (h / 2f - dcy) * approach;
        float size = d * (1f + 0.06f * rise) * (1f + approach * 2.6f);
        // While the disc comes forward the case falls back into the dark.
        int caseAlpha = (int) (255 * (1f - clamp(approach * 1.6f)));
        if (caseAlpha > 0) {
            int save = caseAlpha < 255 ? canvas.saveLayerAlpha(0, 0, w, h, caseAlpha) : -1;
            int turned = -1;
            if (landscape && fly < 1f) {
                turned = canvas.save();
                canvas.rotate(-90f * (1f - fly), cx, cy);
            } else if (Math.abs(floatTilt) > 0.01f) {
                turned = canvas.save();
                canvas.rotate(floatTilt, w * 0.5f, h * 0.5f);
            }
            if (open > 0.004f) {
                float spineW = cw * 0.054f * open;
                // Photorealistic 2-layer feathered Gaussian drop shadow (wide soft ambient penumbra + tight grounded umbra)
                Bitmap shadowBmp = ensureSoftShadowBitmap();
                float liftNorm = -floatY / Math.max(1f, UiKit.pxf(1.5f));
                float alphaFactor = open * (caseAlpha / 255f);
                float caseL = left - computeOpenCenterShiftX(cw, ch, open, OPEN_ANGLE) * 2f;
                float caseR = left + cw;
                float caseSpanW = Math.max(cw, caseR - caseL);
                caseShadowPaint.setFilterBitmap(true);

                // Layer 1: Wide diffused ambient occlusion penumbra (feathers seamlessly with zero hard border)
                float penPadX = caseSpanW * 0.28f + UiKit.pxf(6f) * Math.max(0f, liftNorm);
                float penPadY = ch * 0.32f + UiKit.pxf(4f) * Math.max(0f, liftNorm);
                caseShadowPaint.setAlpha(Math.max(0, Math.min(255, Math.round((124f - liftNorm * 10f) * alphaFactor))));
                caseShadowRect.set(caseL - penPadX, top - penPadY * 0.65f + ch * 0.065f,
                        caseR + penPadX + caseSpanW * 0.015f, top + ch + penPadY + ch * 0.085f);
                canvas.drawBitmap(shadowBmp, null, caseShadowRect, caseShadowPaint);

                // Layer 2: Grounded directional umbra directly behind both open leaves and spine crease
                float umbPadX = caseSpanW * 0.16f;
                float umbPadY = ch * 0.21f;
                caseShadowPaint.setAlpha(Math.max(0, Math.min(255, Math.round((148f - liftNorm * 12f) * alphaFactor))));
                caseShadowRect.set(caseL - umbPadX, top - umbPadY * 0.72f + ch * 0.028f,
                        caseR + umbPadX + caseSpanW * 0.008f, top + ch + umbPadY * 0.85f + ch * 0.038f);
                canvas.drawBitmap(shadowBmp, null, caseShadowRect, caseShadowPaint);
                caseShadowPaint.setAlpha(255);
                drawTray(canvas, left, top, cw, ch, open);
                if (play < 0 && disc != null && !landscape) drawDisc(canvas, x, y, size, rise);
                drawSpineGutter(canvas, left - spineW, top, spineW, ch, open);
            }
            drawCover(canvas, left, top, cw, ch, open * OPEN_ANGLE, open);
            if (turned >= 0) canvas.restoreToCount(turned);
            if (save >= 0) canvas.restoreToCount(save);
        }
        if (landscape && play < 0 && t >= OPEN_END && !trailerShown && slot != null) {
            trailerShown = true;
            final RectF screen = trayScreen(left - floatX, top - floatY, cw, ch);
            final float corner = cw * 0.012f;
            post(() -> slot.show(movie, screen, corner));
        }
        if (play >= 0 && disc != null) {
            float tilt = (float) Math.sin(clamp(play / 650f) * Math.PI) * -8.5f;
            canvas.save();
            canvas.rotate(tilt, x, y);
            drawDisc(canvas, x, y, size, rise);
            canvas.restore();
        }
        if (play < 0 && t > OPEN_END - 260) {
            float hintAlpha = quinticInOut(clamp((t - (OPEN_END - 260f)) / 260f));
            if (hintAlpha > 0.01f) drawHint(canvas, w, h, hintAlpha);
        }
        if (approach > 0.65f) canvas.drawColor(Color.argb((int) (255 * clamp((approach - 0.65f) / 0.35f)), 0, 0, 0));
    }

    private void drawHint(Canvas c, int w, int h, float alpha) {
        boolean tr = "tr".equals(Locale.getDefault().getLanguage());
        String k1 = "OK";
        String l1 = tr ? "  Filmi oynat    ·    " : "  Play movie    ·    ";
        String k2 = tr ? "Geri" : "Back";
        String l2 = tr ? "  Kutuyu kapat" : "  Close case";

        int keyCol = accent != 0 ? accent : Color.parseColor("#38BDF8");
        hintKeyPaint.setColor(UiKit.withAlpha(keyCol, Math.round(255 * alpha)));
        hintPaint.setColor(Color.argb(Math.round(220 * alpha), 240, 240, 245));
        float wK1 = hintKeyPaint.measureText(k1);
        float wL1 = hintPaint.measureText(l1);
        float wK2 = hintKeyPaint.measureText(k2);
        float wL2 = hintPaint.measureText(l2);
        float tw = wK1 + wL1 + wK2 + wL2;

        float slideY = (1f - alpha) * UiKit.pxf(12);
        float ph = UiKit.pxf(52), pw = tw + UiKit.pxf(62);
        float topY = h - UiKit.pxf(66) + slideY;
        r.set(w / 2f - pw / 2f, topY, w / 2f + pw / 2f, topY + ph);
        if (cachedHintGlassShader == null || Math.abs(topY - cachedHintY) > 0.5f || Math.abs(ph - cachedHintH) > 0.5f) {
            cachedHintY = topY;
            cachedHintH = ph;
            cachedHintGlassShader = new LinearGradient(0, topY, 0, topY + ph,
                    new int[]{Color.argb(195, 28, 32, 46), Color.argb(215, 11, 14, 22)},
                    null, Shader.TileMode.CLAMP);
            cachedHintRimShader = new LinearGradient(0, topY, 0, topY + ph,
                    new int[]{Color.argb(128, 255, 255, 255), Color.argb(28, 255, 255, 255), Color.argb(56, 255, 255, 255)},
                    new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP);
        }
        // Soft elevation shadow under the glass bar
        fill.setStyle(Paint.Style.FILL);
        fill.setShader(null);
        fill.setColor(Color.argb(Math.round(92 * alpha), 0, 0, 0));
        c.drawRoundRect(r.left, r.top + UiKit.pxf(5), r.right, r.bottom + UiKit.pxf(7), ph / 2f, ph / 2f, fill);

        fill.setShader(cachedHintGlassShader);
        fill.setAlpha(Math.round(255 * alpha));
        c.drawRoundRect(r, ph / 2f, ph / 2f, fill);
        fill.setShader(null);
        fill.setAlpha(255);

        fill.setStyle(Paint.Style.STROKE);
        fill.setStrokeWidth(Math.max(1f, UiKit.pxf(1.25f)));
        fill.setShader(cachedHintRimShader);
        fill.setAlpha(Math.round(255 * alpha));
        c.drawRoundRect(r, ph / 2f, ph / 2f, fill);
        fill.setShader(null);
        fill.setAlpha(255);
        fill.setStyle(Paint.Style.FILL);

        float textY = r.centerY() - (hintPaint.ascent() + hintPaint.descent()) / 2f;
        float curX = w / 2f - tw / 2f;
        c.drawText(k1, curX, textY, hintKeyPaint);
        curX += wK1;
        c.drawText(l1, curX, textY, hintPaint);
        curX += wL1;
        c.drawText(k2, curX, textY, hintKeyPaint);
        curX += wK2;
        c.drawText(l2, curX, textY, hintPaint);
    }

    /** The tray in the room's own colours, harmonized 1:1 with the film's palette. */
    private Shader trayShade(int filmAccent) {
        Insert stock = Insert.of(com.cinetv.launcher.service.ThemeManager.current(getContext()).id);
        int top = filmAccent != 0 ? blendRgb(stock.trayTop, filmAccent, 0.22f) : stock.trayTop;
        int bot = filmAccent != 0 ? blendRgb(stock.trayBottom, filmAccent, 0.14f) : stock.trayBottom;
        return new LinearGradient(0, 0, caseW, caseH, top, bot, Shader.TileMode.CLAMP);
    }

    /** The tray of this room, baked once per opening: bespoke per-theme lining + 1:1 film-color harmony. */
    private Bitmap trayArt;

    private Bitmap bakeTray(int w, int h, int filmAccent) {
        if (w <= 2 || h <= 2) return null;
        String tid = com.cinetv.launcher.service.ThemeManager.current(getContext()).id;
        Insert stock = Insert.of(tid);
        int vivid = vividFilmAccent(filmAccent);
        int shellCol = filmAccent != 0 ? blendRgb(stock.shell, filmAccent, 0.20f) : stock.shell;
        int trayTopCol = filmAccent != 0 ? blendRgb(stock.trayTop, filmAccent, 0.26f) : stock.trayTop;
        int trayBotCol = filmAccent != 0 ? blendRgb(stock.trayBottom, filmAccent, 0.16f) : stock.trayBottom;

        Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        RectF all = new RectF(0, 0, w, h);
        float rad = w * 0.032f;

        // 1. Outer Injection-Molded / Theme-Bespoke Case Shell Wall infused with the film's color
        p.setColor(shellCol);
        c.drawRoundRect(all, rad, rad, p);

        // Outer shell 3D top-left bevel catchlight tinted to film highlight & bottom-right rim shade
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1.6f, w * 0.0055f));
        p.setShader(new LinearGradient(0, 0, w, h,
                new int[]{UiKit.withAlpha(blendRgb(0xFFFFFFFF, vivid, 0.35f), 135), UiKit.withAlpha(vivid, 58), Color.argb(165, 0, 0, 0)},
                new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP));
        c.drawRoundRect(new RectF(w * 0.004f, h * 0.003f, w * 0.996f, h * 0.997f), rad, rad, p);
        p.setShader(null);

        // Inner tray deck inset inside the molded outer shell wall
        float wallL = w * 0.016f;
        float wallR = w * 0.036f;
        float wallTB = h * 0.024f;
        RectF deck = new RectF(wallL, wallTB, w - wallR, h - wallTB);
        float deckRad = w * 0.022f;

        // Deep step-down trench shadow around tray deck
        p.setStyle(Paint.Style.FILL);
        p.setColor(Color.argb(185, 0, 0, 0));
        c.drawRoundRect(new RectF(deck.left - 2.5f, deck.top - 2.5f, deck.right + 3f, deck.bottom + 3f), deckRad, deckRad, p);

        // Tray base gradient & theme lining + EDM matte micro-grain + film color studio bounce clipped to deck
        p.setShader(new LinearGradient(deck.left, deck.top, deck.right, deck.bottom, trayTopCol, trayBotCol, Shader.TileMode.CLAMP));
        c.drawRoundRect(deck, deckRad, deckRad, p);
        p.setShader(null);
        int keep = c.save();
        android.graphics.Path clip = new android.graphics.Path();
        clip.addRoundRect(deck, deckRad, deckRad, android.graphics.Path.Direction.CW);
        c.clipPath(clip);
        stock.lining(c, w, h, vivid);
        bakeInjectionMoldGrain(c, deck, w, h, stock.kind.hashCode() ^ 0x13579BDF);
        // Overhead directional studio keylight & film-color bounce across the tray deck
        p.setShader(new RadialGradient(deck.left + deck.width() * 0.26f, deck.top + deck.height() * 0.18f,
                Math.max(deck.width(), deck.height()) * 0.92f,
                new int[]{UiKit.withAlpha(blendRgb(0xFFFFFFFF, vivid, 0.45f), 58), UiKit.withAlpha(vivid, 28), Color.argb(72, 0, 0, 0)},
                new float[]{0f, 0.48f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(deck, p);
        p.setShader(null);
        c.restoreToCount(keep);

        // Inner dust-seal perimeter wall double-bevel (sharp specular ridge vs recessed mold channel)
        Paint ridgeP = new Paint(Paint.ANTI_ALIAS_FLAG);
        ridgeP.setStyle(Paint.Style.STROKE);
        ridgeP.setStrokeWidth(Math.max(1.3f, w * 0.0040f));
        ridgeP.setColor(Color.argb(160, 0, 0, 0));
        c.drawRoundRect(deck, deckRad, deckRad, ridgeP);
        ridgeP.setStrokeWidth(Math.max(1.1f, w * 0.0024f));
        ridgeP.setShader(new LinearGradient(0, 0, w, h,
                new int[]{UiKit.withAlpha(blendRgb(0xFFFFFFFF, vivid, 0.35f), 115), UiKit.withAlpha(vivid, 48), Color.argb(24, 255, 255, 255)},
                new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP));
        c.drawRoundRect(new RectF(deck.left * 0.48f, deck.top * 0.48f, w - wallR * 0.46f, h - deck.top * 0.48f), rad * 0.85f, rad * 0.85f, ridgeP);
        ridgeP.setShader(null);

        // Right-edge sculpted thumb-release indent recess & dual snap-lock latch clasps
        bakeOuterEdgeLatches(c, w, h, true);

        if (!landscape) {
            bakePhysicalTray(c, stock, w, h, deck, vivid);
        } else {
            bakePhysicalLandscapeTray(c, stock, w, h, deck, vivid);
        }
        return out;
    }

    /**
     * Simulates spark-eroded (EDM) matte injection-molded polypropylene micro-pebble grain on
     * physical DVD case shells and decks so matte plastic contrasts cleanly against glossy bevels.
     */
    private static void bakeInjectionMoldGrain(Canvas c, RectF area, int w, int h, int seed) {
        if (area.width() <= 2f || area.height() <= 2f) return;
        Paint gp = new Paint(Paint.ANTI_ALIAS_FLAG);
        java.util.Random rnd = new java.util.Random(seed);
        int count = Math.min(2600, Math.max(600, (int) (area.width() * area.height() / 160f)));
        float dotR = Math.max(0.65f, w * 0.00125f);
        for (int i = 0; i < count; i++) {
            float x = area.left + rnd.nextFloat() * area.width();
            float y = area.top + rnd.nextFloat() * area.height();
            boolean light = (i & 1) == 0;
            gp.setColor(light ? Color.argb(9 + rnd.nextInt(11), 255, 255, 255)
                    : Color.argb(12 + rnd.nextInt(16), 0, 0, 0));
            c.drawCircle(x, y, dotR, gp);
        }
    }

    /** Draws the injection-molded thumb-release recess and upper/lower snap-lock latch clasps on the outer edge of a case leaf. */
    private static void bakeOuterEdgeLatches(Canvas c, int w, int h, boolean rightEdge) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        float edgeW = w * 0.034f;
        float x0 = rightEdge ? (w - edgeW) : 0f;
        float x1 = rightEdge ? w : edgeW;

        // 1. Sculpted ergonomic thumb-pull indent at vertical center (h * 0.41f .. h * 0.59f)
        RectF thumb = new RectF(
                rightEdge ? (x0 + edgeW * 0.12f) : (x0 - edgeW * 0.18f),
                h * 0.415f,
                rightEdge ? (x1 + edgeW * 0.18f) : (x1 - edgeW * 0.12f),
                h * 0.585f);
        p.setStyle(Paint.Style.FILL);
        p.setShader(new LinearGradient(thumb.left, thumb.top, thumb.right, thumb.top,
                rightEdge ? new int[]{0xD0050508, 0x90181820, 0x30FFFFFF}
                          : new int[]{0x30FFFFFF, 0x90181820, 0xD0050508},
                new float[]{0f, 0.65f, 1f}, Shader.TileMode.CLAMP));
        c.drawRoundRect(thumb, edgeW * 0.45f, edgeW * 0.45f, p);
        p.setShader(null);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1f, w * 0.0025f));
        p.setColor(Color.argb(65, 255, 255, 255));
        c.drawRoundRect(thumb, edgeW * 0.45f, edgeW * 0.45f, p);

        // Grip ribs inside thumb indent
        p.setStrokeWidth(Math.max(0.8f, w * 0.0018f));
        for (int i = -3; i <= 3; i++) {
            float gy = h * 0.50f + i * (h * 0.016f);
            p.setColor(Color.argb(110, 0, 0, 0));
            c.drawLine(x0 + edgeW * 0.25f, gy, x1 - edgeW * 0.25f, gy, p);
            p.setColor(Color.argb(45, 255, 255, 255));
            c.drawLine(x0 + edgeW * 0.25f, gy + 1f, x1 - edgeW * 0.25f, gy + 1f, p);
        }

        // 2. Upper & Lower Snap-Lock Latch Clasps (h * 0.19f and h * 0.81f)
        float[] latchCenters = {h * 0.19f, h * 0.81f};
        float latchH = h * 0.058f;
        for (float ly : latchCenters) {
            RectF latchWell = new RectF(x0 + edgeW * 0.12f, ly - latchH * 0.5f, x1 - edgeW * 0.12f, ly + latchH * 0.5f);
            p.setStyle(Paint.Style.FILL);
            p.setColor(Color.argb(175, 4, 4, 7));
            c.drawRoundRect(latchWell, edgeW * 0.2f, edgeW * 0.2f, p);

            // Raised locking tab hook inside the well
            RectF hook = new RectF(latchWell.left + edgeW * 0.14f, ly - latchH * 0.28f, latchWell.right - edgeW * 0.14f, ly + latchH * 0.28f);
            p.setShader(new LinearGradient(hook.left, hook.top, hook.right, hook.bottom,
                    new int[]{0xFF464854, 0xFF282A32, 0xFF14151A}, null, Shader.TileMode.CLAMP));
            c.drawRoundRect(hook, edgeW * 0.12f, edgeW * 0.12f, p);
            p.setShader(null);

            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(Math.max(0.9f, w * 0.002f));
            p.setColor(Color.argb(80, 255, 255, 255));
            c.drawRoundRect(hook, edgeW * 0.12f, edgeW * 0.12f, p);
        }
    }

    /**
     * Bespoke per-theme 3D trailer screen housing: every room frames the 16:9 trailer bay with
     * its own architectural hardware (crystal lens, CNC titanium, velvet proscenium, walnut gallery,
     * cyber-holo brackets, or art-deco gilded gala frame), harmonized 1:1 with {@code filmAccent}.
     */
    private static void bakePhysicalLandscapeTray(Canvas c, Insert stock, int w, int h, RectF deck, int filmAccent) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        int vivid = vividFilmAccent(filmAccent);

        // Subtle recessed circular disc ghost under the widescreen bay
        float gcx = deck.centerX(), gcy = deck.centerY();
        float gRad = Math.min(deck.width(), deck.height()) * 0.46f;
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1.5f, w * 0.004f));
        p.setColor(Color.argb(46, 0, 0, 0));
        c.drawCircle(gcx, gcy, gRad, p);
        p.setColor(UiKit.withAlpha(vivid, 28));
        c.drawCircle(gcx, gcy, gRad + 1.5f, p);

        bakeCornerMoldPockets(c, deck, w, h);

        RectF sc = trayScreen(0, 0, w, h);
        float corner = w * 0.012f;
        RectF outerFrame = new RectF(sc.left - w * 0.028f, sc.top - h * 0.038f, sc.right + w * 0.028f, sc.bottom + h * 0.074f);
        RectF bezel = new RectF(sc.left - w * 0.017f, sc.top - h * 0.024f, sc.right + w * 0.017f, sc.bottom + h * 0.058f);

        // Film-colored backlight halo behind the trailer bay
        p.setStyle(Paint.Style.FILL);
        p.setShader(new RadialGradient(sc.centerX(), sc.centerY(), Math.max(sc.width(), sc.height()) * 0.72f,
                new int[]{UiKit.withAlpha(vivid, 84), UiKit.withAlpha(vivid, 22), Color.TRANSPARENT},
                new float[]{0f, 0.58f, 1f}, Shader.TileMode.CLAMP));
        c.drawRoundRect(new RectF(outerFrame.left - w * 0.03f, outerFrame.top - h * 0.04f,
                outerFrame.right + w * 0.03f, outerFrame.bottom + h * 0.04f), corner * 2.4f, corner * 2.4f, p);
        p.setShader(null);

        // Grounding drop shadow under trailer housing
        p.setColor(Color.argb(170, 0, 0, 0));
        c.drawRoundRect(new RectF(outerFrame.left - 2f, outerFrame.top - 1f, outerFrame.right + 4f, outerFrame.bottom + 5f),
                corner * 2f, corner * 2f, p);

        switch (stock.kind) {
            case "acrylic": {
                // LIQUID GLASS: Floating refractive sapphire crystal lens bezel with glowing prism edges
                p.setShader(new LinearGradient(outerFrame.left, outerFrame.top, outerFrame.right, outerFrame.bottom,
                        new int[]{UiKit.withAlpha(blendRgb(0xFFBAE6FD, vivid, 0.45f), 110),
                                Color.argb(140, 12, 26, 48),
                                UiKit.withAlpha(blendRgb(0xFF38BDF8, vivid, 0.55f), 96)},
                        new float[]{0f, 0.48f, 1f}, Shader.TileMode.CLAMP));
                c.drawRoundRect(outerFrame, corner * 2.4f, corner * 2.4f, p);
                p.setShader(null);
                // Specular top crystal cushion
                p.setShader(new LinearGradient(outerFrame.left, outerFrame.top, outerFrame.left, outerFrame.top + h * 0.05f,
                        Color.argb(95, 255, 255, 255), Color.TRANSPARENT, Shader.TileMode.CLAMP));
                c.drawRoundRect(outerFrame, corner * 2.4f, corner * 2.4f, p);
                p.setShader(null);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(Math.max(1.6f, w * 0.0038f));
                p.setShader(new LinearGradient(outerFrame.left, outerFrame.top, outerFrame.right, outerFrame.bottom,
                        new int[]{0xEEFFFFFF, UiKit.withAlpha(vivid, 220), 0xAA7DD3FC}, null, Shader.TileMode.CLAMP));
                c.drawRoundRect(outerFrame, corner * 2.4f, corner * 2.4f, p);
                p.setShader(null);
                break;
            }
            case "programme": {
                // CINEMA HALL: Grand proscenium velvet side curtains + warm antique brass marquee arch
                p.setShader(new LinearGradient(outerFrame.left, outerFrame.top, outerFrame.right, outerFrame.bottom,
                        new int[]{blendRgb(0xFF5A0D18, vivid, 0.22f), 0xFF28050A, 0xFF140205}, null, Shader.TileMode.CLAMP));
                c.drawRoundRect(outerFrame, corner * 1.4f, corner * 1.4f, p);
                p.setShader(null);
                // Pleated velvet curtain folds flanking the screen left & right
                for (int i = 0; i < 4; i++) {
                    float fOff = i * (w * 0.0055f);
                    p.setColor(i % 2 == 0 ? Color.argb(65, 255, 110, 120) : Color.argb(120, 0, 0, 0));
                    c.drawRect(outerFrame.left + fOff, outerFrame.top + h * 0.01f, outerFrame.left + fOff + w * 0.004f, outerFrame.bottom - h * 0.01f, p);
                    c.drawRect(outerFrame.right - fOff - w * 0.004f, outerFrame.top + h * 0.01f, outerFrame.right - fOff, outerFrame.bottom - h * 0.01f, p);
                }
                // Double antique brass proscenium fillet
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(Math.max(2f, w * 0.0046f));
                p.setShader(new LinearGradient(outerFrame.left, outerFrame.top, outerFrame.right, outerFrame.bottom,
                        new int[]{0xFFFFE598, 0xFFD99B2B, blendRgb(0xFFF5C542, vivid, 0.28f), 0xFF8C5B12}, null, Shader.TileMode.CLAMP));
                c.drawRoundRect(outerFrame, corner * 1.4f, corner * 1.4f, p);
                p.setStrokeWidth(Math.max(1f, w * 0.002f));
                c.drawRoundRect(bezel, corner * 1.1f, corner * 1.1f, p);
                p.setShader(null);
                break;
            }
            case "archival": {
                // FILM CLOSET: Sculpted off-white ("kirli beyaz") alabaster museum gallery frame with chalk mat-board inset
                p.setShader(new LinearGradient(outerFrame.left, outerFrame.top, outerFrame.right, outerFrame.bottom,
                        new int[]{blendRgb(0xFFF6F4EE, vivid, 0.14f), 0xFFE2DDD3, 0xFFC7C1B5}, null, Shader.TileMode.CLAMP));
                c.drawRoundRect(outerFrame, corner * 1.1f, corner * 1.1f, p);
                p.setShader(null);
                // Crisp off-white archival museum mat-board inside the alabaster frame
                p.setColor(blendRgb(0xFFFAF8F3, vivid, 0.07f));
                c.drawRoundRect(bezel, corner * 0.7f, corner * 0.7f, p);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(Math.max(1.4f, w * 0.003f));
                p.setColor(Color.argb(135, 118, 120, 124));
                c.drawRoundRect(outerFrame, corner * 1.1f, corner * 1.1f, p);
                p.setColor(Color.argb(150, 74, 76, 80));
                c.drawRoundRect(bezel, corner * 0.7f, corner * 0.7f, p);
                break;
            }
            case "neon": {
                // NEON NIGHT: Sleek obsidian holo-monitor with luminous neon+film L-shaped corner brackets
                p.setShader(new LinearGradient(outerFrame.left, outerFrame.top, outerFrame.right, outerFrame.bottom,
                        new int[]{0xFF120F26, 0xFF090916, 0xFF071322}, null, Shader.TileMode.CLAMP));
                c.drawRoundRect(outerFrame, corner * 0.9f, corner * 0.9f, p);
                p.setShader(null);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(Math.max(1.4f, w * 0.0032f));
                p.setShader(new LinearGradient(outerFrame.left, outerFrame.top, outerFrame.right, outerFrame.bottom,
                        new int[]{vivid, 0xFFF43F5E, 0xFF22F3FF}, null, Shader.TileMode.CLAMP));
                c.drawRoundRect(outerFrame, corner * 0.9f, corner * 0.9f, p);
                // Bright glowing cyber L-corner brackets around outerFrame
                float brk = w * 0.042f;
                p.setStrokeWidth(Math.max(2.6f, w * 0.006f));
                p.setStrokeCap(Paint.Cap.SQUARE);
                c.drawLine(outerFrame.left, outerFrame.top + brk, outerFrame.left, outerFrame.top, p);
                c.drawLine(outerFrame.left, outerFrame.top, outerFrame.left + brk, outerFrame.top, p);
                c.drawLine(outerFrame.right - brk, outerFrame.top, outerFrame.right, outerFrame.top, p);
                c.drawLine(outerFrame.right, outerFrame.top, outerFrame.right, outerFrame.top + brk, p);
                c.drawLine(outerFrame.left, outerFrame.bottom - brk, outerFrame.left, outerFrame.bottom, p);
                c.drawLine(outerFrame.left, outerFrame.bottom, outerFrame.left + brk, outerFrame.bottom, p);
                c.drawLine(outerFrame.right - brk, outerFrame.bottom, outerFrame.right, outerFrame.bottom, p);
                c.drawLine(outerFrame.right, outerFrame.bottom, outerFrame.right, outerFrame.bottom - brk, p);
                p.setShader(null);
                break;
            }
            case "gilded": {
                // RED CARPET: Art-deco Cannes gala premiere screen with stepped double gold fillets & corner ornaments
                p.setShader(new LinearGradient(outerFrame.left, outerFrame.top, outerFrame.right, outerFrame.bottom,
                        new int[]{blendRgb(0xFF6B0B1B, vivid, 0.22f), 0xFF3A050E, 0xFF1E0207}, null, Shader.TileMode.CLAMP));
                c.drawRoundRect(outerFrame, corner * 1.2f, corner * 1.2f, p);
                p.setShader(null);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(Math.max(2.4f, w * 0.0052f));
                p.setShader(new LinearGradient(outerFrame.left, outerFrame.top, outerFrame.right, outerFrame.bottom,
                        new int[]{0xFFFFF3B0, 0xFFE6B64E, 0xFFFFE58F, 0xFFB58020}, null, Shader.TileMode.CLAMP));
                c.drawRoundRect(outerFrame, corner * 1.2f, corner * 1.2f, p);
                p.setStrokeWidth(Math.max(1.1f, w * 0.0024f));
                c.drawRoundRect(bezel, corner * 0.9f, corner * 0.9f, p);
                // Art-deco gilded diamond corner studs
                p.setStyle(Paint.Style.FILL);
                float dSz = Math.max(3.5f, w * 0.009f);
                float[] cxs = {outerFrame.left + dSz * 1.3f, outerFrame.right - dSz * 1.3f, outerFrame.left + dSz * 1.3f, outerFrame.right - dSz * 1.3f};
                float[] cys = {outerFrame.top + dSz * 1.3f, outerFrame.top + dSz * 1.3f, outerFrame.bottom - dSz * 1.3f, outerFrame.bottom - dSz * 1.3f};
                for (int i = 0; i < 4; i++) {
                    Path dm = new Path();
                    dm.moveTo(cxs[i], cys[i] - dSz);
                    dm.lineTo(cxs[i] + dSz, cys[i]);
                    dm.lineTo(cxs[i], cys[i] + dSz);
                    dm.lineTo(cxs[i] - dSz, cys[i]);
                    dm.close();
                    c.drawPath(dm, p);
                }
                p.setShader(null);
                break;
            }
            case "aluminium":
            default: {
                // METALLIC: Precision CNC machined titanium bezel with mitered seams & 4 Torx fasteners
                p.setShader(new LinearGradient(outerFrame.left, outerFrame.top, outerFrame.right, outerFrame.bottom,
                        new int[]{0xFF474E5E, 0xFF282D38, 0xFF14171E}, new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
                c.drawRoundRect(outerFrame, corner * 1.5f, corner * 1.5f, p);
                p.setShader(new LinearGradient(bezel.left, bezel.top, bezel.right, bezel.bottom,
                        new int[]{0xFF2E3340, 0xFF1A1D26, 0xFF0E1016}, new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP));
                c.drawRoundRect(bezel, corner * 1.2f, corner * 1.2f, p);
                p.setShader(null);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(Math.max(1f, w * 0.0024f));
                p.setColor(Color.argb(115, 244, 210, 155));
                c.drawRoundRect(outerFrame, corner * 1.5f, corner * 1.5f, p);
                // 4 Precision Torx fasteners
                Paint screwP = new Paint(Paint.ANTI_ALIAS_FLAG);
                float[] screwXs = {outerFrame.left + w * 0.012f, outerFrame.right - w * 0.012f, outerFrame.left + w * 0.012f, outerFrame.right - w * 0.012f};
                float[] screwYs = {outerFrame.top + h * 0.018f, outerFrame.top + h * 0.018f, outerFrame.bottom - h * 0.018f, outerFrame.bottom - h * 0.018f};
                float sRad = Math.max(2.8f, w * 0.0075f);
                for (int i = 0; i < 4; i++) {
                    screwP.setStyle(Paint.Style.FILL);
                    screwP.setColor(Color.argb(180, 5, 5, 8));
                    c.drawCircle(screwXs[i], screwYs[i], sRad, screwP);
                    screwP.setShader(new LinearGradient(screwXs[i] - sRad, screwYs[i] - sRad, screwXs[i] + sRad, screwYs[i] + sRad,
                            0xFFE2E8F0, 0xFF282C36, Shader.TileMode.CLAMP));
                    c.drawCircle(screwXs[i], screwYs[i], sRad * 0.76f, screwP);
                    screwP.setShader(null);
                    screwP.setColor(Color.argb(215, 15, 16, 22));
                    c.drawCircle(screwXs[i], screwYs[i], sRad * 0.38f, screwP);
                }
                break;
            }
        }

        // Deep inset optical screen cavity trench
        p.setStyle(Paint.Style.FILL);
        p.setColor(Color.argb(220, 0, 0, 0));
        c.drawRoundRect(new RectF(sc.left - 3.5f, sc.top - 3.5f, sc.right + 3.5f, sc.bottom + 3.5f), corner * 1.1f, corner * 1.1f, p);
        p.setColor(Color.parseColor("#040406"));
        c.drawRoundRect(sc, corner, corner, p);

        // Theme-tailored sub-bezel plaque / technical strip with film-color optical LED
        RectF specBar = new RectF(sc.left + w * 0.014f, sc.bottom + h * 0.012f, sc.right - w * 0.014f, sc.bottom + h * 0.048f);
        p.setStyle(Paint.Style.FILL);
        p.setColor("archival".equals(stock.kind) ? Color.argb(225, 42, 31, 22)
                : ("gilded".equals(stock.kind) || "programme".equals(stock.kind)) ? Color.argb(215, 36, 6, 12)
                : Color.argb(205, 8, 9, 15));
        c.drawRoundRect(specBar, corner * 0.65f, corner * 0.65f, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(0.9f, w * 0.002f));
        p.setColor(UiKit.withAlpha(vivid, 115));
        c.drawRoundRect(specBar, corner * 0.65f, corner * 0.65f, p);

        // Theme-specific sub-bezel caption
        p.setStyle(Paint.Style.FILL);
        p.setTypeface(Typeface.create("programme".equals(stock.kind) || "gilded".equals(stock.kind) ? Typeface.SERIF : Typeface.MONOSPACE, Typeface.BOLD));
        p.setTextSize(Math.max(7.2f, h * 0.021f));
        p.setColor(blendRgb(0xFFEAF2FF, vivid, 0.35f));
        p.setLetterSpacing(0.08f);
        Paint.FontMetrics fm = p.getFontMetrics();
        float ty = specBar.centerY() - (fm.ascent + fm.descent) / 2f;
        String caption;
        switch (stock.kind) {
            case "programme": caption = "CINEMASCOPE 2.39:1  ·  GRAND PROSCENIUM  ·  24 FPS"; break;
            case "gilded": caption = "PREMIERE GALA EDITION  ·  4K MASTER SCREENING"; break;
            case "archival": caption = "ARCHIVAL COLLECTION  ·  RESTORED 35MM TRANSFER"; break;
            case "neon": caption = "HOLO-BAY // 4K HDR  ·  NEON OPTICAL LINK"; break;
            case "acrylic": caption = "OPTICAL GLASS VIEWPORT  ·  4K DOLBY VISION"; break;
            default: caption = "TITANIUM MASTER BAY  ·  16:9 ANAMORPHIC  ·  24 FPS"; break;
        }
        c.drawText(caption, specBar.left + w * 0.022f, ty, p);

        // Film-colored luminous LED indicator dot with glass glint
        float ledX = specBar.right - w * 0.018f;
        float ledY = specBar.centerY();
        p.setColor(UiKit.withAlpha(vivid, 125));
        c.drawCircle(ledX, ledY, Math.max(4.0f, w * 0.0105f), p);
        p.setColor(vivid);
        c.drawCircle(ledX, ledY, Math.max(2.1f, w * 0.0055f), p);
        p.setColor(Color.argb(230, 255, 255, 255));
        c.drawCircle(ledX - 0.8f, ledY - 0.8f, Math.max(0.9f, w * 0.0022f), p);
    }

    /** Sculpts the 4 corner mold-relief pockets & circular ejector-pin marks found on real injection-molded Amaray trays. */
    private static void bakeCornerMoldPockets(Canvas c, RectF deck, int w, int h) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        float pw = deck.width() * 0.14f;
        float ph = deck.height() * 0.11f;
        float padX = deck.width() * 0.028f;
        float padY = deck.height() * 0.025f;
        float r = w * 0.014f;
        RectF[] pockets = {
                new RectF(deck.left + padX, deck.top + padY, deck.left + padX + pw, deck.top + padY + ph),
                new RectF(deck.right - padX - pw, deck.top + padY, deck.right - padX, deck.top + padY + ph),
                new RectF(deck.left + padX, deck.bottom - padY - ph, deck.left + padX + pw, deck.bottom - padY),
                new RectF(deck.right - padX - pw, deck.bottom - padY - ph, deck.right - padX, deck.bottom - padY)
        };
        for (int i = 0; i < 4; i++) {
            RectF pk = pockets[i];
            p.setStyle(Paint.Style.FILL);
            p.setColor(Color.argb(72, 0, 0, 0));
            c.drawRoundRect(pk, r, r, p);

            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(Math.max(1f, w * 0.0025f));
            p.setShader(new LinearGradient(pk.left, pk.top, pk.right, pk.bottom,
                    new int[]{Color.argb(120, 0, 0, 0), Color.argb(42, 255, 255, 255)}, null, Shader.TileMode.CLAMP));
            c.drawRoundRect(pk, r, r, p);
            p.setShader(null);

            // Circular mold ejector pin ring & cavity number inside corner pocket
            float pinX = i % 2 == 0 ? (pk.left + pk.width() * 0.36f) : (pk.right - pk.width() * 0.36f);
            float pinY = i < 2 ? (pk.top + pk.height() * 0.42f) : (pk.bottom - pk.height() * 0.42f);
            float pinR = Math.max(2.5f, w * 0.013f);
            p.setStrokeWidth(Math.max(0.8f, w * 0.0018f));
            p.setColor(Color.argb(65, 0, 0, 0));
            c.drawCircle(pinX, pinY, pinR, p);
            p.setColor(Color.argb(32, 255, 255, 255));
            c.drawCircle(pinX + 0.6f, pinY + 0.6f, pinR, p);
        }
    }

    private static void bakePhysicalTray(Canvas c, Insert stock, int w, int h, RectF deck, int filmAccent) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        float cx = w * 0.5f;
        float cy = h * 0.5f;
        float discRadius = Math.min(w, h) * 0.446f;
        int vivid = vividFilmAccent(filmAccent);

        // 1. Sculpted corner mold-relief pockets & manufacturing ejector pin marks in the 4 corners outside the disc well
        bakeCornerMoldPockets(c, deck, w, h);

        // Top & bottom molded structural channels outside the disc well
        p.setStyle(Paint.Style.FILL);
        float chanW = w * 0.34f, chanH = h * 0.022f;
        RectF topChan = new RectF(cx - chanW * 0.5f, deck.top + h * 0.016f, cx + chanW * 0.5f, deck.top + h * 0.016f + chanH);
        RectF botChan = new RectF(cx - chanW * 0.5f, deck.bottom - h * 0.016f - chanH, cx + chanW * 0.5f, deck.bottom - h * 0.016f);
        p.setColor(Color.argb(85, 0, 0, 0));
        c.drawRoundRect(topChan, chanH * 0.5f, chanH * 0.5f, p);
        c.drawRoundRect(botChan, chanH * 0.5f, chanH * 0.5f, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1f, w * 0.0022f));
        p.setColor(UiKit.withAlpha(vivid, 82));
        c.drawRoundRect(topChan, chanH * 0.5f, chanH * 0.5f, p);
        c.drawRoundRect(botChan, chanH * 0.5f, chanH * 0.5f, p);

        // 2. Raised Outer Containment Ridge around the 120mm Disc Well catching film-color specular rim
        float outerRidgeR = discRadius + w * 0.018f;
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(2.5f, w * 0.014f));
        p.setShader(new SweepGradient(cx, cy,
                new int[]{UiKit.withAlpha(vivid, 115), 0x22FFFFFF, 0xAA000000, 0x55000000, 0x68FFFFFF, UiKit.withAlpha(vivid, 115)},
                new float[]{0f, 0.22f, 0.50f, 0.72f, 0.88f, 1f}));
        c.drawCircle(cx, cy, outerRidgeR, p);
        p.setShader(null);

        // 3. Deep Circular Disc Recess Bed (the stepped molded well seating the 120mm DVD)
        p.setStyle(Paint.Style.FILL);
        p.setColor(Color.argb(165, 3, 3, 6));
        c.drawCircle(cx, cy, discRadius, p);

        // Stepped inner wall shadow (stronger on top-left where overhead light is blocked by the vertical step wall)
        p.setShader(new RadialGradient(cx - discRadius * 0.05f, cy - discRadius * 0.05f, discRadius * 1.05f,
                new int[]{Color.argb(25, 255, 255, 255), Color.TRANSPARENT, Color.argb(95, 0, 0, 0), Color.argb(220, 0, 0, 0)},
                new float[]{0f, 0.58f, 0.88f, 1.0f}, Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, discRadius, p);
        p.setShader(null);

        // Crisp bevel catchlight on bottom-right lip of the circular disc well
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1.4f, w * 0.0038f));
        p.setShader(new LinearGradient(cx - discRadius, cy - discRadius, cx + discRadius, cy + discRadius,
                new int[]{Color.argb(210, 0, 0, 0), Color.argb(40, 0, 0, 0), Color.argb(90, 255, 255, 255)},
                new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, discRadius, p);
        p.setShader(null);

        // 4. Deep Sculpted Ergonomic Finger-Release Wells at 9 o'clock (left) and 3 o'clock (right)
        // Extending clearly outside the disc perimeter (out to discRadius + w*0.042f) so they are visible flanking the seated DVD
        float wellOuterX = w * 0.044f;
        float wellInnerX = w * 0.072f;
        float wellHalfH = h * 0.088f;
        RectF leftWell = new RectF(cx - discRadius - wellOuterX, cy - wellHalfH, cx - discRadius + wellInnerX, cy + wellHalfH);
        RectF rightWell = new RectF(cx + discRadius - wellInnerX, cy - wellHalfH, cx + discRadius + wellOuterX, cy + wellHalfH);
        RectF[] wells = {leftWell, rightWell};
        for (int i = 0; i < 2; i++) {
            RectF wf = wells[i];
            float wr = wf.width() * 0.48f;
            // Deep sloped floor gradient
            p.setStyle(Paint.Style.FILL);
            p.setShader(new RadialGradient(wf.centerX(), wf.centerY(), Math.max(wf.width(), wf.height()) * 0.72f,
                    new int[]{0xEE040407, 0xCC0A0B10, 0x99161822},
                    new float[]{0f, 0.65f, 1f}, Shader.TileMode.CLAMP));
            c.drawRoundRect(wf, wr, wr, p);
            p.setShader(null);

            // Inner step contour ring inside finger well
            RectF innerWf = new RectF(wf.left + wf.width() * 0.14f, wf.top + wf.height() * 0.12f,
                    wf.right - wf.width() * 0.14f, wf.bottom - wf.height() * 0.12f);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(Math.max(1f, w * 0.0024f));
            p.setColor(Color.argb(90, 0, 0, 0));
            c.drawRoundRect(innerWf, wr * 0.72f, wr * 0.72f, p);

            // 3D chamfered rim highlight around the finger well
            p.setStrokeWidth(Math.max(1.3f, w * 0.0034f));
            p.setShader(new LinearGradient(wf.left, wf.top, wf.right, wf.bottom,
                    new int[]{Color.argb(190, 0, 0, 0), Color.argb(30, 255, 255, 255), Color.argb(85, 255, 255, 255)},
                    new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
            c.drawRoundRect(wf, wr, wr, p);
            p.setShader(null);
        }

        // 5. Injection-molded structural stiffening ribs & concentric web rings in the floor of the disc well
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1f, w * 0.0032f));
        float[] ringRadii = {discRadius * 0.36f, discRadius * 0.64f, discRadius * 0.88f};
        for (float rr : ringRadii) {
            p.setColor(Color.argb(55, 0, 0, 0));
            c.drawCircle(cx, cy, rr, p);
            p.setColor(Color.argb(24, 255, 255, 255));
            c.drawCircle(cx, cy, rr + 1f, p);
        }
        for (int i = 0; i < 12; i++) {
            double angle = (Math.PI / 6.0) * i;
            float cos = (float) Math.cos(angle);
            float sin = (float) Math.sin(angle);
            float rInner = w * 0.125f;
            float rOuter = discRadius * 0.92f;
            p.setColor(Color.argb(50, 0, 0, 0));
            c.drawLine(cx + cos * rInner, cy + sin * rInner, cx + cos * rOuter, cy + sin * rOuter, p);
            p.setColor(Color.argb(26, 255, 255, 255));
            c.drawLine(cx + cos * rInner + 0.9f, cy + sin * rInner + 0.9f, cx + cos * rOuter + 0.9f, cy + sin * rOuter + 0.9f, p);
        }

        // 6. Photorealistic 12-Petal Split-Collet "PUSH" Rosette Hub
        // Raised clamping platform ring supporting the disc's polycarbonate inner zone
        float platformR = w * 0.128f;
        p.setStyle(Paint.Style.FILL);
        p.setColor(Color.argb(150, 0, 0, 0));
        c.drawCircle(cx + w * 0.004f, cy + h * 0.004f, platformR + w * 0.004f, p);
        p.setShader(new RadialGradient(cx - platformR * 0.22f, cy - platformR * 0.22f, platformR * 1.25f,
                new int[]{stock.hubTeeth, stock.hubBase, 0xFF0A0B0F},
                new float[]{0f, 0.70f, 1f}, Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, platformR, p);
        p.setShader(null);

        // Glossy chamfered rim highlight around platform ring
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1.3f, w * 0.0036f));
        p.setShader(new LinearGradient(cx - platformR, cy - platformR, cx + platformR, cy + platformR,
                new int[]{Color.argb(135, 255, 255, 255), Color.argb(24, 255, 255, 255), Color.argb(175, 0, 0, 0)},
                new float[]{0f, 0.48f, 1f}, Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, platformR - w * 0.002f, p);
        p.setShader(null);

        // Deep annular flex-clearance moat around the 12 cantilever spring petals
        float moatOuterR = w * 0.102f;
        float rosetteR = w * 0.090f;
        p.setStyle(Paint.Style.FILL);
        p.setColor(Color.argb(230, 3, 3, 6));
        c.drawCircle(cx, cy, moatOuterR, p);

        // Sculpt 12 individual tapered radial spring-collet petals with directional bevels
        int petals = 12;
        Paint petalFill = new Paint(Paint.ANTI_ALIAS_FLAG);
        petalFill.setStyle(Paint.Style.FILL);
        Paint petalEdge = new Paint(Paint.ANTI_ALIAS_FLAG);
        petalEdge.setStyle(Paint.Style.STROKE);
        petalEdge.setStrokeWidth(Math.max(0.9f, w * 0.0022f));
        Path petalPath = new Path();
        float innerColletR = w * 0.044f;
        float outerLipR = rosetteR * 0.99f;
        float halfSpan = (float) (Math.PI / petals) * 0.72f;

        for (int i = 0; i < petals; i++) {
            float midAng = computeHubPetalAngleRad(i, petals);
            float a0 = midAng - halfSpan;
            float a1 = midAng + halfSpan;
            float a0Outer = midAng - halfSpan * 0.88f;
            float a1Outer = midAng + halfSpan * 0.88f;

            petalPath.reset();
            petalPath.moveTo(cx + (float) Math.cos(a0) * innerColletR, cy + (float) Math.sin(a0) * innerColletR);
            petalPath.lineTo(cx + (float) Math.cos(a0Outer) * outerLipR, cy + (float) Math.sin(a0Outer) * outerLipR);
            petalPath.lineTo(cx + (float) Math.cos(a1Outer) * outerLipR, cy + (float) Math.sin(a1Outer) * outerLipR);
            petalPath.lineTo(cx + (float) Math.cos(a1) * innerColletR, cy + (float) Math.sin(a1) * innerColletR);
            petalPath.close();

            // Directional studio lighting per petal (top-left facets catch bright specular, bottom-right fall to shadow)
            float lit = 0.5f + 0.5f * (float) Math.cos(midAng + Math.PI * 0.75);
            int topTone = blendRgb(stock.hubBase, stock.hubTeeth, 0.35f + lit * 0.65f);
            int botTone = blendRgb(0xFF0A0B10, stock.hubBase, 0.35f + lit * 0.45f);
            float pCos = (float) Math.cos(midAng), pSin = (float) Math.sin(midAng);
            petalFill.setShader(new LinearGradient(
                    cx + pCos * innerColletR, cy + pSin * innerColletR,
                    cx + pCos * outerLipR, cy + pSin * outerLipR,
                    botTone, topTone, Shader.TileMode.CLAMP));
            c.drawPath(petalPath, petalFill);
            petalFill.setShader(null);

            // Crisp top specular ridge on the raised retaining lip hook of each petal
            float lipR = outerLipR * 0.84f;
            petalEdge.setColor(Color.argb(Math.round(55 + lit * 115), 255, 255, 255));
            c.drawLine(
                    cx + (float) Math.cos(a0Outer) * lipR, cy + (float) Math.sin(a0Outer) * lipR,
                    cx + (float) Math.cos(a1Outer) * lipR, cy + (float) Math.sin(a1Outer) * lipR,
                    petalEdge);
        }

        // Central recessed concave "PUSH" release dome button
        float pushR = w * 0.044f;
        p.setStyle(Paint.Style.FILL);
        p.setColor(Color.argb(235, 3, 3, 6));
        c.drawCircle(cx, cy, pushR + w * 0.0045f, p);

        p.setShader(new RadialGradient(cx + pushR * 0.28f, cy + pushR * 0.28f, pushR * 1.22f,
                new int[]{0xFF3E4250, 0xFF21242D, 0xFF0C0D12},
                new float[]{0f, 0.58f, 1f}, Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, pushR, p);
        p.setShader(null);

        // Subtle concentric tactile thumb rings inside the PUSH cap
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(0.8f, w * 0.0018f));
        p.setColor(Color.argb(36, 255, 255, 255));
        c.drawCircle(cx, cy, pushR * 0.74f, p);
        p.setStrokeWidth(Math.max(1.1f, w * 0.0028f));
        p.setShader(new LinearGradient(cx - pushR, cy - pushR, cx + pushR, cy + pushR,
                new int[]{Color.argb(145, 255, 255, 255), Color.argb(25, 255, 255, 255), Color.argb(195, 0, 0, 0)},
                new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, pushR, p);
        p.setShader(null);

        // Micro-debossed "PUSH" stamp in the concave thumb button
        p.setStyle(Paint.Style.FILL);
        p.setTextSize(Math.max(7.2f, w * 0.0195f));
        p.setTextAlign(Paint.Align.CENTER);
        p.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
        p.setLetterSpacing(0.08f);
        Paint.FontMetrics fm = p.getFontMetrics();
        float textY = cy - (fm.ascent + fm.descent) / 2f;
        p.setColor(Color.argb(215, 0, 0, 0));
        c.drawText("PUSH", cx, textY - 0.75f, p);
        p.setColor(Color.argb(185, 224, 228, 238));
        c.drawText("PUSH", cx, textY + 0.45f, p);

        // Subtle molded recycling & patent stamp embossed in bottom-right tray corner
        Paint moldMark = new Paint(Paint.ANTI_ALIAS_FLAG);
        moldMark.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
        moldMark.setTextSize(Math.max(6.5f, w * 0.0165f));
        moldMark.setTextAlign(Paint.Align.RIGHT);
        moldMark.setLetterSpacing(0.08f);
        float mmX = deck.right - deck.width() * 0.045f;
        float mmY = deck.bottom - deck.height() * 0.032f;
        moldMark.setColor(Color.argb(110, 0, 0, 0));
        c.drawText("PP-05  ·  PAT. CTV-14", mmX, mmY - 0.6f, moldMark);
        moldMark.setColor(Color.argb(38, 255, 255, 255));
        c.drawText("PP-05  ·  PAT. CTV-14", mmX, mmY + 0.5f, moldMark);
    }

    /** Draws the physical 3D central living-hinge spine gutter connecting the open left cover and right tray. */
    private void drawSpineGutter(Canvas c, float sx, float sy, float sw, float sh, float open) {
        if (sw <= 1f) return;
        String tid = com.cinetv.launcher.service.ThemeManager.current(getContext()).id;
        Insert stock = Insert.of(tid);

        float aoSpread = sw * 0.95f;
        float openQ = Math.round(open * 40f) / 40f;
        if (cachedSpineAoShader == null || Math.abs(sx - cachedSpineSx) > 0.5f || Math.abs(sw - cachedSpineSw) > 0.5f
                || Math.abs(openQ - cachedSpineOpen) > 0.001f || !tid.equals(cachedSpineTheme) || accent != cachedSpineAccent) {
            cachedSpineSx = sx;
            cachedSpineSw = sw;
            cachedSpineOpen = openQ;
            cachedSpineTheme = tid;
            cachedSpineAccent = accent;
            int spShell = accent != 0 ? blendRgb(stock.shell, accent, 0.22f) : stock.shell;
            int spTop = accent != 0 ? blendRgb(stock.trayTop, accent, 0.28f) : stock.trayTop;
            cachedSpineAoShader = new LinearGradient(sx - aoSpread, 0, sx + sw + aoSpread, 0,
                    new int[]{Color.TRANSPARENT, Color.argb((int) (145 * openQ), 0, 0, 0), Color.argb((int) (178 * openQ), 0, 0, 0), Color.argb((int) (145 * openQ), 0, 0, 0), Color.TRANSPARENT},
                    new float[]{0f, 0.32f, 0.50f, 0.68f, 1f}, Shader.TileMode.CLAMP);
            cachedSpineBodyShader = new LinearGradient(sx, 0, sx + sw, 0,
                    new int[]{0xFF09090D, spShell, spTop, spShell, 0xFF09090D},
                    new float[]{0f, 0.18f, 0.50f, 0.82f, 1f}, Shader.TileMode.CLAMP);
        }

        // 1. Ambient occlusion book-fold shadow cast onto both leaves adjacent to the spine gutter
        fill.setStyle(Paint.Style.FILL);
        fill.setShader(cachedSpineAoShader);
        c.drawRect(sx - aoSpread, sy + sh * 0.015f, sx + sw + aoSpread, sy + sh * 0.985f, fill);

        // 2. Molded polypropylene spine channel body
        r.set(sx, sy + sh * 0.006f, sx + sw, sy + sh * 0.994f);
        fill.setShader(cachedSpineBodyShader);
        c.drawRoundRect(r, sw * 0.22f, sw * 0.22f, fill);
        fill.setShader(null);

        // 3. Left & Right polypropylene living-hinge V-grooves + central spine stiffener rib
        fill.setStyle(Paint.Style.STROKE);
        fill.setStrokeWidth(Math.max(1f, sw * 0.08f));
        fill.setColor(Color.argb((int) (190 * open), 0, 0, 0));
        c.drawLine(sx + sw * 0.14f, sy + sh * 0.02f, sx + sw * 0.14f, sy + sh * 0.98f, fill);
        c.drawLine(sx + sw * 0.86f, sy + sh * 0.02f, sx + sw * 0.86f, sy + sh * 0.98f, fill);

        fill.setColor(Color.argb((int) (58 * open), 255, 255, 255));
        c.drawLine(sx + sw * 0.19f, sy + sh * 0.02f, sx + sw * 0.19f, sy + sh * 0.98f, fill);
        c.drawLine(sx + sw * 0.50f, sy + sh * 0.03f, sx + sw * 0.50f, sy + sh * 0.97f, fill);
        c.drawLine(sx + sw * 0.81f, sy + sh * 0.02f, sx + sw * 0.81f, sy + sh * 0.98f, fill);

        // 4. Top and bottom molded spine hinge end-blocks
        fill.setStyle(Paint.Style.FILL);
        fill.setColor(Color.argb((int) (160 * open), 8, 8, 12));
        float capH = sh * 0.026f;
        spineCapRect.set(sx + sw * 0.08f, sy + sh * 0.006f, sx + sw * 0.92f, sy + sh * 0.006f + capH);
        c.drawRoundRect(spineCapRect, sw * 0.15f, sw * 0.15f, fill);
        spineCapRect.set(sx + sw * 0.08f, sy + sh * 0.994f - capH, sx + sw * 0.92f, sy + sh * 0.994f);
        c.drawRoundRect(spineCapRect, sw * 0.15f, sw * 0.15f, fill);
    }

    private void drawTray(Canvas c, float l, float t, float w, float h, float open) {
        c.save();
        c.translate(l, t);
        c.scale(w / Math.max(1f, caseW), h / Math.max(1f, caseH));
        r.set(0, 0, caseW, caseH);
        if (trayArt != null && !trayArt.isRecycled()) {
            c.drawBitmap(trayArt, null, r, stillPaint);
        } else {
            fill.setShader(trayShade);
            c.drawRoundRect(r, caseW * 0.03f, caseW * 0.03f, fill);
            fill.setShader(null);
        }
        c.restore();

        // Dynamic shadow cast across the tray by the swinging front cover while opening/closing (open < 0.78f)
        if (open < 0.78f) {
            float openQ = Math.round(open * 32f) / 32f;
            if (cachedTrayShadowShader == null || Math.abs(l - cachedTrayL) > 0.5f || Math.abs(w - cachedTrayW) > 0.5f
                    || Math.abs(openQ - cachedTrayOpenQ) > 0.001f) {
                cachedTrayL = l;
                cachedTrayW = w;
                cachedTrayOpenQ = openQ;
                float coverShadowAlpha = Math.max(0f, 1f - openQ / 0.78f);
                float shadowW = w * (1f - openQ * 0.85f);
                cachedTrayShadowShader = new LinearGradient(l, 0, l + Math.max(10f, shadowW), 0,
                        new int[]{Color.argb((int) (185 * coverShadowAlpha), 0, 0, 0), Color.argb((int) (95 * coverShadowAlpha), 0, 0, 0), Color.TRANSPARENT},
                        new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP);
            }
            fill.setStyle(Paint.Style.FILL);
            fill.setShader(cachedTrayShadowShader);
            r.set(l, t, l + w, t + h);
            c.drawRoundRect(r, w * 0.03f, w * 0.03f, fill);
            fill.setShader(null);
        }

        if (landscape) {
            // the tray's screen, where the trailer plays: a dark recess with a lit rim
            trayScreenInto(l, t, w, h, trayScRect);
            fill.setStyle(Paint.Style.FILL);
            fill.setColor(Color.parseColor("#050507"));
            c.drawRoundRect(trayScRect, w * 0.012f, w * 0.012f, fill);
            // the film's still fills the screen before the trailer starts and after it stops: never a black window
            Bitmap shot = movie == null ? null : movie.backdropUrl != null && !movie.backdropUrl.isEmpty()
                    ? PosterCache.getFast(movie.backdropUrl) : null;
            if (shot == null && dvd != null) shot = dvd.cover;
            if (shot != null) {
                int keep = c.save();
                trayClip.reset();
                trayClip.addRoundRect(trayScRect, w * 0.012f, w * 0.012f, android.graphics.Path.Direction.CW);
                c.clipPath(trayClip);
                float sk = Math.max(trayScRect.width() / shot.getWidth(), trayScRect.height() / shot.getHeight());
                float dw = shot.getWidth() * sk, dh = shot.getHeight() * sk;
                trayDst.set(trayScRect.centerX() - dw / 2f, trayScRect.centerY() - dh / 2f, trayScRect.centerX() + dw / 2f, trayScRect.centerY() + dh / 2f);
                c.drawBitmap(shot, null, trayDst, stillPaint);
                // Optical glass reflection sweep over the preview frame before live video takes over
                if (cachedScGlassShader == null || Math.abs(trayScRect.left - cachedScL) > 0.5f || Math.abs(trayScRect.top - cachedScT) > 0.5f
                        || Math.abs(trayScRect.right - cachedScR) > 0.5f || Math.abs(trayScRect.bottom - cachedScB) > 0.5f) {
                    cachedScL = trayScRect.left; cachedScT = trayScRect.top; cachedScR = trayScRect.right; cachedScB = trayScRect.bottom;
                    cachedScGlassShader = new LinearGradient(cachedScL, cachedScT, cachedScR, cachedScB,
                            new int[]{Color.argb(36, 255, 255, 255), Color.TRANSPARENT, Color.argb(24, 255, 255, 255), Color.TRANSPARENT},
                            new float[]{0f, 0.38f, 0.52f, 1f}, Shader.TileMode.CLAMP);
                }
                fill.setShader(cachedScGlassShader);
                c.drawRoundRect(trayScRect, w * 0.012f, w * 0.012f, fill);
                fill.setShader(null);
                c.restoreToCount(keep);
            }
            fill.setStyle(Paint.Style.STROKE);
            fill.setStrokeWidth(Math.max(1.2f, w * 0.0034f));
            fill.setColor(UiKit.withAlpha(blendRgb(0xFFFFFFFF, vividFilmAccent(accent), 0.55f), 145));
            c.drawRoundRect(trayScRect, w * 0.012f, w * 0.012f, fill);
            fill.setStyle(Paint.Style.FILL);

            // Theme-matched trailer header label & film-color accent underline above the trailer housing
            String tid = com.cinetv.launcher.service.ThemeManager.current(getContext()).id;
            float labelSize = Math.max(17f, w * 0.036f);
            trailerMarkerPaint.setTypeface(FontManager.getThemeTrailerLabelTypeface(tid, getContext()));
            trailerMarkerPaint.setTextSize(labelSize);
            trailerMarkerPaint.setColor(blendRgb(0xFFFFFFFF, vividFilmAccent(accent), 0.25f));
            String label = "tr".equals(Locale.getDefault().getLanguage()) ? "Fragman" : "Trailer";
            if ("metal".equals(tid) || "neon".equals(tid)) label = label.toUpperCase(Locale.getDefault());
            float tw = trailerMarkerPaint.measureText(label);
            float labelX = trayScRect.left + w * 0.010f;
            float labelY = trayScRect.top - h * 0.064f;
            c.save();
            if ("closet".equals(tid)) c.rotate(-1.2f, labelX, labelY);
            c.drawText(label, labelX, labelY, trailerMarkerPaint);
            trailerUnderlinePaint.setColor(UiKit.withAlpha(vividFilmAccent(accent), 225));
            trailerUnderlinePaint.setStrokeWidth(Math.max(1.8f, w * 0.0032f));
            trailerUnderlinePath.reset();
            trailerUnderlinePath.moveTo(labelX, labelY + UiKit.pxf(5));
            if ("closet".equals(tid)) {
                trailerUnderlinePath.quadTo(labelX + tw * 0.5f, labelY + UiKit.pxf(2.5f), labelX + tw * 1.06f, labelY + UiKit.pxf(6));
            } else {
                trailerUnderlinePath.lineTo(labelX + tw * 1.08f, labelY + UiKit.pxf(5));
            }
            c.drawPath(trailerUnderlinePath, trailerUnderlinePaint);
            c.restore();
        }
    }

    /** The 16:9 screen inside the sideways tray. */
    private static RectF trayScreen(float l, float t, float w, float h) {
        RectF out = new RectF();
        trayScreenInto(l, t, w, h, out);
        return out;
    }

    private static void trayScreenInto(float l, float t, float w, float h, RectF out) {
        float sw = w * 0.90f, sh = sw * 9f / 16f;
        if (sh > h * 0.82f) {
            sh = h * 0.82f;
            sw = sh * 16f / 9f;
        }
        float cx = l + w / 2f;
        float cy = t + h * 0.52f;
        out.set(cx - sw / 2f, cy - sh / 2f, cx + sw / 2f, cy + sh / 2f);
    }

    private void drawDisc(Canvas c, float cx, float cy, float dd, float rise) {
        if (rise <= 0.001f) {
            // Contact shadow directly under the seated disc's outer rim and inner hub ring so it sits in the well
            fill.setStyle(Paint.Style.STROKE);
            fill.setStrokeWidth(Math.max(2f, dd * 0.018f));
            fill.setColor(Color.argb(145, 0, 0, 0));
            c.drawCircle(cx + dd * 0.005f, cy + dd * 0.008f, dd * 0.478f, fill);
            fill.setStrokeWidth(Math.max(1.5f, dd * 0.010f));
            fill.setColor(Color.argb(105, 0, 0, 0));
            c.drawCircle(cx + dd * 0.003f, cy + dd * 0.005f, dd * 0.155f, fill);
            fill.setStyle(Paint.Style.FILL);
        } else {
            float g = dd / (Math.min(caseW, caseH) * 0.88f);
            c.save();
            c.translate(cx, cy);
            c.scale(g, g);
            fill.setShader(discGlow);
            fill.setAlpha((int) (255 * rise));
            c.drawCircle(0, 0, discGlowR, fill);
            fill.setShader(null);
            fill.setAlpha(255);
            c.restore();

            // Grounding drop shadow behind the spinning disc as it lifts off the tray hub
            discShadowPaint.setColor(Color.argb((int) (115 * rise), 0, 0, 0));
            float sOff = rise * dd * 0.035f;
            c.drawCircle(cx + sOff * 0.6f, cy + sOff, dd * 0.475f, discShadowPaint);
        }

        // Disc Artwork rotated by spin angle
        c.save();
        c.translate(cx, cy);
        c.rotate(spin);
        r.set(-dd / 2f, -dd / 2f, dd / 2f, dd / 2f);
        p.setAlpha(255);
        c.drawBitmap(disc, null, r, p);
        c.restore();

        // Physically accurate optical reflection layers (zero cartoon rainbow over silkscreen ink):
        // 1. Subtle satin varnish reflection across the printed silkscreen artwork
        c.save();
        c.translate(cx, cy);
        c.rotate(spin * 0.25f);
        fill.setStyle(Paint.Style.FILL);
        fill.setShader(sheen);
        fill.setAlpha(computeDiscDiffractionAlpha(play >= 0, false));
        c.drawCircle(0, 0, dd * 0.482f, fill);
        fill.setShader(null);
        fill.setAlpha(255);

        // 2. High-dispersion prismatic diffraction strictly on the exposed metallic mirror lead-in ring & outer polycarbonate rim
        c.rotate(spin * 0.45f + 22f);
        discRingPaint.setStyle(Paint.Style.STROKE);
        discRingPaint.setShader(mirrorSheen);
        discRingPaint.setAlpha(computeDiscDiffractionAlpha(play >= 0, true));
        discRingPaint.setStrokeWidth(Math.max(2f, dd * 0.032f));
        c.drawCircle(0, 0, dd * 0.172f, discRingPaint);
        discRingPaint.setStrokeWidth(Math.max(1.5f, dd * 0.012f));
        c.drawCircle(0, 0, dd * 0.482f, discRingPaint);
        discRingPaint.setShader(null);
        discRingPaint.setAlpha(255);
        c.restore();

        // 3. Soft directional studio softbox sheen across the disc face (fixed to room lighting, never spinning with the disc)
        c.save();
        c.translate(cx, cy);
        if (Math.abs(dd - cachedDiscGleamD) > 1f) {
            cachedDiscGleamD = dd;
            discGleamPaint.setShader(new LinearGradient(-dd * 0.48f, -dd * 0.48f, dd * 0.48f, dd * 0.48f,
                    new int[]{Color.argb(26, 255, 255, 255), Color.TRANSPARENT, Color.argb(38, 255, 255, 255), Color.argb(66, 255, 255, 255), Color.argb(22, 255, 255, 255), Color.TRANSPARENT},
                    new float[]{0f, 0.28f, 0.43f, 0.49f, 0.56f, 1f}, Shader.TileMode.CLAMP));
        }
        c.drawCircle(0, 0, dd * 0.482f, discGleamPaint);
        c.restore();
    }

    /** The front cover hinged on the left edge of the central spine gutter; past 90 degrees we see its inside. */
    private void drawCover(Canvas c, float l, float t, float w, float h, float angle, float open) {
        double a = Math.toRadians(angle);
        float d = h * 3.4f;
        float spineW = w * 0.054f * open;
        float hingeX = l - spineW, cy = t + h / 2f;
        float fx = (float) Math.cos(a) * w;
        float fz = (float) -Math.sin(a) * w;
        float f = d / (d + fz);
        float freeX = hingeX + fx * f;
        float freeTop = cy - h / 2f * f, freeBottom = cy + h / 2f * f;
        boolean front = angle < 90f;
        Bitmap tex = front ? (landscape && coverL != null ? coverL : dvd.cover) : inner;
        if (tex == null) return;
        float spanX = freeX - hingeX;
        if (Math.abs(spanX) >= 1.5f) {
            src[0] = 0; src[1] = 0; src[2] = tex.getWidth(); src[3] = 0;
            src[4] = tex.getWidth(); src[5] = tex.getHeight(); src[6] = 0; src[7] = tex.getHeight();
            if (front) {
                dst[0] = hingeX; dst[1] = t; dst[2] = freeX; dst[3] = freeTop;
                dst[4] = freeX; dst[5] = freeBottom; dst[6] = hingeX; dst[7] = t + h;
            } else {
                dst[0] = freeX; dst[1] = freeTop; dst[2] = hingeX; dst[3] = t;
                dst[4] = hingeX; dst[5] = t + h; dst[6] = freeX; dst[7] = freeBottom;
            }
            m.setPolyToPoly(src, 0, dst, 0, 4);
            float shade = front ? 1f - (float) Math.sin(a) * 0.28f : 0.84f + 0.16f * (float) -Math.cos(a);
            int l8 = (int) (255 * Math.max(0.38f, Math.min(1f, shade)));
            p.setColorFilter(l8 >= 250 ? null : new LightingColorFilter(Color.rgb(l8, l8, l8), 0));
            c.drawBitmap(tex, m, p);
            p.setColorFilter(null);
        }
        // 3D cover edge rim thickness when passing near 90 degrees so the polypropylene leaf has real depth
        float edgeVis = (float) Math.sin(a);
        if (edgeVis > 0.12f) {
            float rimW = Math.max(UiKit.pxf(2.5f), w * 0.015f * edgeVis);
            fill.setColor(Color.argb(Math.round(195 * edgeVis), 26, 28, 36));
            r.set(freeX - rimW * 0.5f, Math.min(t, freeTop), freeX + rimW * 0.5f, Math.max(t + h, freeBottom));
            c.drawRoundRect(r, rimW * 0.5f, rimW * 0.5f, fill);
        }
    }

    public static Bitmap bakeInner(Context ctx, int w, int h, Bitmap cover, Bitmap still, Movie movie) {
        return bakeInner(ctx, w, h, cover, still, movie, 0);
    }

    /** Pure testable descriptor of each theme's bespoke 3D DVD interior craft. */
    public static final class InteriorThemeSpec {
        public final String themeId;
        public final String paperStyle;
        public final String trailerStyle;
        public final String frameStyle;
        public final String clipStyle;
        public final String effect3dStyle;
        public final String fontStyle;
        public final String colophonTag;

        private InteriorThemeSpec(String themeId, String paperStyle, String trailerStyle, String frameStyle,
                                  String clipStyle, String effect3dStyle, String fontStyle, String colophonTag) {
            this.themeId = themeId;
            this.paperStyle = paperStyle;
            this.trailerStyle = trailerStyle;
            this.frameStyle = frameStyle;
            this.clipStyle = clipStyle;
            this.effect3dStyle = effect3dStyle;
            this.fontStyle = fontStyle;
            this.colophonTag = colophonTag;
        }

        public static InteriorThemeSpec forTheme(String id) {
            switch (id == null ? "" : id) {
                case "metal":
                    return new InteriorThemeSpec("metal", "brushed_aluminium_plate", "cnc_titanium_torx",
                            "riveted_titanium_square", "bolted_steel_clamp", "anisotropic_machined_bevel",
                            "industrial_condensed", "PRECISION EDITION");
                case "cinema":
                    return new InteriorThemeSpec("cinema", "ivory_theatre_programme", "velvet_brass_proscenium",
                            "antique_gold_oval", "scalloped_brass_clasp", "warm_spotlight_vignette",
                            "editorial_serif", "GRAND PREMIERE");
                case "closet":
                    return new InteriorThemeSpec("closet", "cotton_rag_archival", "alabaster_gallery_mat",
                            "matted_gallery_print", "alabaster_silver_tab", "deep_letterpress_deboss",
                            "archival_serif", "CRITERION GALLERY");
                case "neon":
                    return new InteriorThemeSpec("neon", "obsidian_cyber_folio", "holo_laser_brackets",
                            "chamfered_neon_octagon", "led_cyber_blade", "holographic_rim_bloom",
                            "futuristic_mono_sans", "NIGHT ARCHIVE");
                case "redcarpet":
                    return new InteriorThemeSpec("redcarpet", "champagne_gala_folio", "art_deco_gilded_stage",
                            "gilded_velvet_medallion", "crimson_gold_gala_clasp", "gilded_foil_caustic",
                            "luxury_display_serif", "FESTIVAL GALA");
                case "glass":
                default:
                    return new InteriorThemeSpec("glass", "frosted_sapphire_vellum", "optical_crystal_lens",
                            "frosted_glass_squircle", "faceted_crystal_prism", "refractive_glass_caustic",
                            "modern_geometric_sans", "CRYSTAL ARCHIVE");
            }
        }
    }

    /** Structured multi-provider scores rendered with authentic Canvas vector logos inside the DVD booklet. */
    public static final class RatingScores {
        public final String imdb;       // e.g. "8.4"
        public final int rtPercent;     // 0..100, or -1 if absent
        public final String letterboxd; // e.g. "4.2"

        public RatingScores(String imdb, int rtPercent, String letterboxd) {
            this.imdb = imdb == null ? "" : imdb.trim();
            this.rtPercent = rtPercent;
            this.letterboxd = letterboxd == null ? "" : letterboxd.trim();
        }

        public boolean isEmpty() {
            return imdb.isEmpty() && rtPercent < 0 && letterboxd.isEmpty();
        }
    }

    /** Extracts IMDb, Rotten Tomatoes (%), and Letterboxd scores cleanly from a Movie without fabricating values. */
    public static RatingScores extractRatings(Movie movie) {
        if (movie == null) return new RatingScores("", -1, "");
        String imdb = movie.imdbScore > 0 ? String.format(Locale.US, "%.1f", movie.imdbScore) : "";
        int rt = movie.rtScore > 0 ? movie.rtScore : -1;
        String lb = movie.letterboxdScore > 0 ? String.format(Locale.US, "%.1f", movie.letterboxdScore) : "";

        if (movie.ratings != null && !movie.ratings.isEmpty()) {
            String raw = movie.ratings;
            if (imdb.isEmpty()) {
                java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?i)IMDb\\s*([0-9]+(?:\\.[0-9])?)").matcher(raw);
                if (m.find()) imdb = m.group(1);
            }
            if (rt < 0) {
                java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?i)(?:RT|Rotten\\s*Tomatoes)\\s*([0-9]{1,3})%").matcher(raw);
                if (m.find()) {
                    try { rt = Integer.parseInt(m.group(1)); } catch (NumberFormatException ignored) {}
                }
            }
            if (lb.isEmpty()) {
                java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?i)(?:Letterboxd|LB)\\s*([0-9]+(?:\\.[0-9])?)").matcher(raw);
                if (m.find()) lb = m.group(1);
            }
        }
        if (imdb.isEmpty() && movie.rating > 0f) {
            imdb = String.format(Locale.US, "%.1f", movie.rating);
        }
        return new RatingScores(imdb, rt, lb);
    }

    /** Lifts any film accent into a vivid, luminous tone for 1:1 color harmony inside the case. */
    private static int vividFilmAccent(int accent) {
        if (accent == 0) return 0xFF5EEBFF;
        float[] hsv = new float[3];
        Color.colorToHSV(accent, hsv);
        hsv[1] = Math.max(0.70f, Math.min(0.96f, hsv[1] * 1.24f));
        hsv[2] = Math.max(0.92f, Math.min(0.99f, hsv[2] * 1.18f));
        return Color.HSVToColor(255, hsv);
    }

    /**
     * The inside of the front cover: a bespoke per-theme physical collector's booklet harmonized 1:1 with the
     * movie's own palette, with a tasteful film-artwork overlay, per-theme typography, cast portrait frames,
     * authentic IMDb/RT/Letterboxd vector logos, and bespoke paper retainer clips.
     */
    public static Bitmap bakeInner(Context ctx, int w, int h, Bitmap cover, Bitmap still, Movie movie, int filmAccent) {
        Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        String themeId = "glass";
        try {
            themeId = com.cinetv.launcher.service.ThemeManager.current(ctx).id;
        } catch (Throwable ignored) {}
        Insert stock = Insert.of(themeId);
        InteriorThemeSpec spec = InteriorThemeSpec.forTheme(themeId);
        int rawAccent = filmAccent != 0 ? filmAccent : (cover != null ? AppArtwork.sampleDistinctPosterColor(cover, 0, 0) : 0);
        int vivid = vividFilmAccent(rawAccent);
        float shellRad = w * 0.032f;

        // 1. Molded Left Cover Shell Wall harmonized 1:1 with the film's exact palette + EDM pebble grain
        int tintedShell = rawAccent != 0 ? blendRgb(stock.shell, rawAccent, 0.24f) : stock.shell;
        p.setColor(tintedShell);
        c.drawRoundRect(new RectF(0, 0, w, h), shellRad, shellRad, p);
        {
            int shSave = c.save();
            Path shClip = new Path();
            shClip.addRoundRect(new RectF(0, 0, w, h), shellRad, shellRad, Path.Direction.CW);
            c.clipPath(shClip);
            // Rich directional film-color interior light bounce on the case shell
            Paint shBounce = new Paint(Paint.ANTI_ALIAS_FLAG);
            shBounce.setShader(new RadialGradient(w * 0.18f, h * 0.14f, Math.max(w, h) * 0.95f,
                    new int[]{UiKit.withAlpha(vivid, 68), UiKit.withAlpha(vivid, 18), Color.TRANSPARENT},
                    new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, w, h, shBounce);
            bakeInjectionMoldGrain(c, new RectF(0, 0, w, h), w, h, stock.kind.hashCode() ^ 0x2468ACE1);
            c.restoreToCount(shSave);
        }

        // Outer shell 3D top-left bevel catchlight tinted by the film's glow & bottom-right shade
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1.8f, w * 0.0055f));
        p.setShader(new LinearGradient(0, 0, w, h,
                new int[]{UiKit.withAlpha(blendRgb(Color.WHITE, vivid, 0.35f), 145), UiKit.withAlpha(vivid, 65), Color.argb(175, 0, 0, 0)},
                new float[]{0f, 0.48f, 1f}, Shader.TileMode.CLAMP));
        c.drawRoundRect(new RectF(w * 0.004f, h * 0.003f, w * 0.996f, h * 0.997f), shellRad, shellRad, p);
        p.setShader(null);

        // Left outer opening edge: sculpted thumb-release indent & snap-lock latch slots
        bakeOuterEdgeLatches(c, w, h, false);

        float lip = w * 0.036f;
        RectF well = new RectF(lip * 0.95f, h * 0.024f, w - lip * 0.45f, h - h * 0.024f);
        p.setStyle(Paint.Style.FILL);
        p.setColor(Color.argb(188, 4, 4, 8));
        c.drawRoundRect(well, w * 0.016f, w * 0.016f, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1.1f, w * 0.0026f));
        p.setColor(UiKit.withAlpha(vivid, 78));
        c.drawRoundRect(well, w * 0.016f, w * 0.016f, p);
        p.setStyle(Paint.Style.FILL);

        RectF paper = new RectF(lip * 1.08f, h * 0.032f, w - lip * 1.45f, h - h * 0.032f);
        float paperRad = "aluminium".equals(stock.kind) ? w * 0.006f
                : ("neon".equals(stock.kind) ? w * 0.014f : w * 0.01f);

        // 2. Multi-page archival booklet paper stack: stepped 4-sheet edges & deep 3D contact shadow
        int tintedPaper = rawAccent != 0
                ? blendRgb(stock.paper, vivid, stock.dark ? 0.16f : 0.10f)
                : stock.paper;
        int edgeSheetLight = blendRgb(tintedPaper, Color.WHITE, stock.dark ? 0.14f : 0.20f);
        int edgeSheetMid = blendRgb(tintedPaper, Color.BLACK, stock.dark ? 0.25f : 0.14f);
        Paint pageStack = new Paint(Paint.ANTI_ALIAS_FLAG);
        pageStack.setColor(Color.argb(185, 0, 0, 0));
        c.drawRoundRect(new RectF(paper.left - 3.2f, paper.top + 3.6f, paper.right + 6.2f, paper.bottom + 6.0f), paperRad, paperRad, pageStack);
        pageStack.setColor(UiKit.withAlpha(edgeSheetMid, 220));
        c.drawRoundRect(new RectF(paper.left - 0.5f, paper.top + 2.2f, paper.right + 4.2f, paper.bottom + 3.8f), paperRad, paperRad, pageStack);
        pageStack.setColor(Color.argb(135, 0, 0, 0));
        c.drawRoundRect(new RectF(paper.left - 0.3f, paper.top + 1.5f, paper.right + 2.8f, paper.bottom + 2.4f), paperRad, paperRad, pageStack);
        pageStack.setColor(UiKit.withAlpha(edgeSheetLight, 238));
        c.drawRoundRect(new RectF(paper.left, paper.top + 0.8f, paper.right + 1.6f, paper.bottom + 1.3f), paperRad, paperRad, pageStack);

        // Base paper stock tinted 1:1 with the film's color
        p.setColor(tintedPaper);
        c.drawRoundRect(paper, paperRad, paperRad, p);

        // 3. Tasteful Movie Artwork Overlay printed directly into the booklet sheet (aspect-fitted + soft contrast veil)
        Bitmap artBmp = (still != null && !still.isRecycled()) ? still : cover;
        c.save();
        Path paperClip = new Path();
        paperClip.addRoundRect(paper, paperRad, paperRad, Path.Direction.CW);
        c.clipPath(paperClip);

        if (artBmp != null && !artBmp.isRecycled()) {
            // Top & full-bleed atmospheric film still gently integrated into the paper surface
            Matrix wm = new Matrix();
            float bw = artBmp.getWidth(), bh = artBmp.getHeight();
            float scale = Math.max(paper.width() / bw, paper.height() / bh);
            float dx = paper.left + (paper.width() - bw * scale) * 0.5f;
            float dy = paper.top + (paper.height() - bh * scale) * 0.28f;
            wm.setScale(scale, scale);
            wm.postTranslate(dx, dy);

            Paint wp = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
            ColorMatrix cm = new ColorMatrix();
            // Natural film color preserved (0.64 saturation) so the movie art visibly enriches the booklet
            cm.setSaturation(stock.dark ? 0.82f : 0.62f);
            float[] mat = cm.getArray();
            if (!stock.dark) {
                mat[4] = 36f; mat[9] = 36f; mat[14] = 36f;
            }
            wp.setColorFilter(new ColorMatrixColorFilter(cm));
            wp.setAlpha(stock.dark ? 78 : 66);
            c.drawBitmap(artBmp, wm, wp);

            // Feathered reading-clarity scrim: keeps artwork vivid at top/bottom margins while ensuring crisp text contrast in the middle
            Paint veil = new Paint(Paint.ANTI_ALIAS_FLAG);
            veil.setShader(new LinearGradient(paper.left, paper.top, paper.left, paper.bottom,
                    new int[]{
                            UiKit.withAlpha(tintedPaper, stock.dark ? 115 : 135),
                            UiKit.withAlpha(tintedPaper, stock.dark ? 185 : 210),
                            UiKit.withAlpha(tintedPaper, stock.dark ? 195 : 216),
                            UiKit.withAlpha(tintedPaper, stock.dark ? 140 : 162)
                    },
                    new float[]{0f, 0.26f, 0.72f, 1f}, Shader.TileMode.CLAMP));
            c.drawRect(paper, veil);
        }

        // 1:1 Film-color harmonic radial glow across the booklet sheet
        Paint filmWash = new Paint(Paint.ANTI_ALIAS_FLAG);
        filmWash.setShader(new RadialGradient(paper.left + paper.width() * 0.22f, paper.top + paper.height() * 0.16f,
                Math.max(paper.width(), paper.height()) * 0.88f,
                new int[]{UiKit.withAlpha(vivid, stock.dark ? 54 : 36), UiKit.withAlpha(vivid, stock.dark ? 18 : 12), Color.TRANSPARENT},
                new float[]{0f, 0.50f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(paper, filmWash);

        // Tactile physical cotton-rag / vergé / brushed paper stock texture
        bakePaperFibers(c, paper, stock, w);
        c.restore();

        // Bespoke per-theme decorative border, corner motifs & 3D paper effects harmonized with film color
        stock.decorate(c, paper, w, vivid);

        // Theme-matched binding hardware along the right spine-fold margin of the booklet
        bakeThemeBindingStaples(c, paper, stock, w, h, vivid);

        if (movie != null) {
            float u = Math.min(w, h * DvdCase.ASPECT);
            float pad = u * 0.060f;
            float textW = paper.width() - pad * 2;
            TextPaint ink = new TextPaint(Paint.ANTI_ALIAS_FLAG);
            ink.setTypeface(FontManager.getThemeBookletTitleTypeface(themeId, ctx));
            if (stock.dark) ink.setShadowLayer(w * 0.014f, 0, 0, UiKit.withAlpha(vivid, 185));
            ink.setColor(stock.ink);
            c.save();
            c.clipRect(paper);
            float y = paper.top + pad * 0.94f;

            // Title & signature strictly harmonized 1:1 with the movie's own palette
            int filmInk = stock.dark ? brightInk(rawAccent != 0 ? rawAccent : filmInk(cover))
                    : filmInkFromAccent(rawAccent != 0 ? rawAccent : filmInk(cover));
            int bodyInk = stock.dark ? Color.argb(246, 244, 248, 255) : blendRgb(stock.ink, filmInk, 0.16f);

            // Theme-specific archival edition colophon header + hairline rule
            int editionNum = computeEditionNumber(movie.title, movie.year);
            String colophon = String.format(Locale.US, "%s  ·  N° %03d", spec.colophonTag, editionNum);
            TextPaint stampP = new TextPaint(Paint.ANTI_ALIAS_FLAG);
            stampP.setTypeface(FontManager.getThemeBookletLabelTypeface(themeId, ctx));
            stampP.setTextSize(Math.max(7.4f, u * 0.022f));
            stampP.setLetterSpacing("neon".equals(themeId) || "metal".equals(themeId) ? 0.14f : 0.10f);
            stampP.setTextAlign(Paint.Align.LEFT);
            stampP.setColor(UiKit.withAlpha(filmInk, stock.dark ? 195 : 155));
            c.drawText(colophon, paper.left + pad, paper.top + pad * 0.50f, stampP);
            stampP.setTextAlign(Paint.Align.RIGHT);
            stampP.setColor(UiKit.withAlpha(bodyInk, stock.dark ? 145 : 118));
            c.drawText("4K MASTER · ALL", paper.right - pad, paper.top + pad * 0.50f, stampP);

            Paint ruleP = new Paint(Paint.ANTI_ALIAS_FLAG);
            ruleP.setStyle(Paint.Style.STROKE);
            ruleP.setStrokeWidth(Math.max(1.0f, u * 0.0024f));
            ruleP.setColor(UiKit.withAlpha(filmInk, stock.dark ? 92 : 68));
            float topRuleY = paper.top + pad * 0.66f;
            c.drawLine(paper.left + pad, topRuleY, paper.right - pad, topRuleY, ruleP);

            ink.setColor(filmInk);
            float titleSize = u * 0.098f;
            ink.setTextSize(titleSize);
            StaticLayout title = layout(movie.innerTitle(), ink, (int) textW, 0.98f);
            while (title.getLineCount() > 2 && titleSize > u * 0.062f) {
                titleSize -= u * 0.004f;
                ink.setTextSize(titleSize);
                title = layout(movie.innerTitle(), ink, (int) textW, 0.98f);
            }
            drawInk(c, title, paper.left + pad, y, ink, stock.dark);
            y += title.getHeight() + u * 0.014f;

            // Theme-distinct rule under title colored with the film's exact hue
            Paint accentRule = new Paint(Paint.ANTI_ALIAS_FLAG);
            accentRule.setStyle(Paint.Style.STROKE);
            accentRule.setColor(UiKit.withAlpha(filmInk, stock.dark ? 220 : 195));
            accentRule.setStrokeWidth(Math.max(1.8f, u * 0.0048f));
            float lw = Math.min(textW, Math.max(textW * 0.44f, title.getLineWidth(title.getLineCount() - 1) * 1.02f));
            c.drawLine(paper.left + pad, y, paper.left + pad + lw, y, accentRule);
            accentRule.setStrokeWidth(Math.max(0.8f, u * 0.0018f));
            accentRule.setColor(UiKit.withAlpha(bodyInk, stock.dark ? 72 : 54));
            c.drawLine(paper.left + pad, y + u * 0.009f, paper.right - pad, y + u * 0.009f, accentRule);
            y += u * 0.032f;

            // --- Proportional Booklet Hierarchy ---
            String story = punchyOverview(movie.overview);
            int castCount = (movie.cast != null && !movie.cast.isEmpty()) ? Math.min(3, movie.cast.size()) : 0;

            String runtime = movie.formattedRuntime();
            StringBuilder byBuilder = new StringBuilder();
            if (movie.director != null && !movie.director.isEmpty()) byBuilder.append(movie.director);
            if (movie.year > 1900) {
                if (byBuilder.length() > 0) byBuilder.append(", ");
                byBuilder.append(movie.year);
            }
            if (!runtime.isEmpty()) {
                if (byBuilder.length() > 0) byBuilder.append("  ·  ");
                byBuilder.append(runtime);
            }
            String by = byBuilder.toString();
            RatingScores scores = extractRatings(movie);
            boolean hasRatings = !scores.isEmpty();
            boolean hasSig = !by.isEmpty();

            float sigSize = u * 0.064f;
            float ratRowH = u * 0.088f;
            float metaH = (hasSig ? sigSize * 1.32f : 0f) + (hasRatings ? ratRowH + u * 0.016f : 0f) + u * 0.020f;

            int slots = (castCount > 0) ? castCount : 3;
            float colW = textW / slots;
            float castH = u * 0.260f;
            float castTop = paper.bottom - pad * 0.42f - castH;
            float availForStoryAndMeta = castTop - y - u * 0.014f;
            float storyAvailH = Math.max(u * 0.10f, availForStoryAndMeta - metaH);

            if (!story.isEmpty() && storyAvailH > u * 0.04f) {
                float targetSize = Math.min(u * 0.076f, storyAvailH * 0.42f);
                targetSize = Math.max(u * 0.048f, targetSize);
                ink.setColor(bodyInk);
                ink.setTypeface(FontManager.getThemeBookletBodyTypeface(themeId, ctx));
                ink.setTextSize(targetSize);
                float spacing = 1.02f;
                StaticLayout body = layout(story, ink, (int) textW, spacing);
                while (body.getHeight() > storyAvailH && targetSize > u * 0.042f) {
                    targetSize -= u * 0.002f;
                    spacing = targetSize < u * 0.048f ? 0.90f : 0.94f;
                    ink.setTextSize(targetSize);
                    body = layout(story, ink, (int) textW, spacing);
                }
                if (body.getHeight() > storyAvailH) {
                    String trimmed = story;
                    while (body.getHeight() > storyAvailH && trimmed.length() > 20) {
                        int sp = trimmed.lastIndexOf(' ');
                        if (sp > 15) trimmed = trimmed.substring(0, sp);
                        else break;
                        body = layout(trimmed + "…", ink, (int) textW, spacing);
                    }
                }
                float block = body.getHeight() + u * 0.020f + metaH;
                float spare = (castTop - u * 0.014f - y) - block;
                if (spare > u * 0.03f) y += spare * 0.34f;
                drawInk(c, body, paper.left + pad, y, ink, stock.dark);
                y += body.getHeight() + u * 0.022f;
            }

            // Director / Year / Runtime signature
            float remainingH = castTop - y - u * 0.010f;
            if (metaH > remainingH && remainingH > u * 0.04f) {
                float shrink = Math.max(0.74f, remainingH / metaH);
                sigSize *= shrink;
                ratRowH *= shrink;
            }

            float metaX = paper.left + pad;
            if (hasSig && y + sigSize < castTop) {
                ink.setTypeface(FontManager.getThemeBookletBodyTypeface(themeId, ctx));
                ink.setColor(filmInk);
                String sig = fit(ink, "— " + by, textW, sigSize, u * 0.040f);
                drawInkLine(c, sig, metaX, y + ink.getTextSize() * 0.90f, ink, stock.dark);
                y += ink.getTextSize() * 1.28f;
            }

            // Authentic Canvas Vector Logos for IMDb, Rotten Tomatoes & Letterboxd (replacing plain text!)
            if (hasRatings && y + ratRowH * 0.72f < castTop) {
                drawRatingLogosStrip(c, scores, metaX, y + u * 0.004f, textW, ratRowH, bodyInk, filmInk, stock.dark, themeId, ctx);
                y += ratRowH + u * 0.012f;
            }

            // 6. Bespoke Per-Theme Cast Portrait Picture Frames
            if (castCount > 0) {
                float diam = Math.min(castH * 0.58f, colW * 0.56f);
                float rad = diam / 2f;
                Paint photoPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
                ColorMatrix castCm = new ColorMatrix();
                castCm.setSaturation("archival".equals(stock.kind) ? 0.72f : 0.92f);
                ColorMatrixColorFilter castFilter = new ColorMatrixColorFilter(castCm);

                for (int i = 0; i < castCount; i++) {
                    com.cinetv.launcher.service.MovieCatalog.CastMember cm = movie.cast.get(i);
                    float colX = paper.left + pad + i * colW;
                    c.save();
                    c.clipRect(colX, castTop - u * 0.018f, colX + colW, paper.bottom);

                    float cx = colX + colW / 2f;
                    float cy = castTop + rad + u * 0.010f;

                    drawThemedCastFrame(c, stock.kind, cx, cy, rad, u, cm, photoPaint, castFilter, ink, filmInk, vivid, bodyInk, stock.dark);

                    // Crisp actor name centered underneath portrait in theme body typeface
                    float nameMaxW = colW - u * 0.010f;
                    float nameTop = cy + rad + u * 0.018f;
                    ink.setTypeface(FontManager.getThemeBookletBodyTypeface(themeId, ctx));
                    ink.setColor(bodyInk);
                    float nameSize = u * 0.046f;
                    ink.setTextSize(nameSize);
                    StaticLayout nameLayout = new StaticLayout(cm.name, ink, (int) Math.max(10, nameMaxW),
                            android.text.Layout.Alignment.ALIGN_CENTER, 0.94f, 0f, false);
                    while (nameLayout.getLineCount() > 2 && nameSize > u * 0.034f) {
                        nameSize -= u * 0.002f;
                        ink.setTextSize(nameSize);
                        nameLayout = new StaticLayout(cm.name, ink, (int) Math.max(10, nameMaxW),
                                android.text.Layout.Alignment.ALIGN_CENTER, 0.94f, 0f, false);
                    }
                    drawInk(c, nameLayout, colX + (colW - nameLayout.getWidth()) / 2f, nameTop, ink, stock.dark);
                    c.restore();
                }
            }
            c.restore();
        }

        // Ambient occlusion cast by the molded left-case walls onto the recessed paper sheet edges
        Paint wallAo = new Paint(Paint.ANTI_ALIAS_FLAG);
        wallAo.setShader(new LinearGradient(paper.left, paper.top, paper.left + w * 0.065f, paper.top,
                Color.argb(stock.dark ? 96 : 58, 0, 0, 0), Color.TRANSPARENT, Shader.TileMode.CLAMP));
        c.drawRoundRect(paper, paperRad, paperRad, wallAo);
        wallAo.setShader(new LinearGradient(paper.left, paper.top, paper.left, paper.top + h * 0.05f,
                Color.argb(stock.dark ? 84 : 50, 0, 0, 0), Color.TRANSPARENT, Shader.TileMode.CLAMP));
        c.drawRoundRect(paper, paperRad, paperRad, wallAo);
        wallAo.setShader(null);

        // 3D Cylindrical Booklet Page-Curl Shading & Specular Sheen
        Paint curlP = new Paint(Paint.ANTI_ALIAS_FLAG);
        curlP.setShader(new LinearGradient(paper.left, paper.top, paper.right, paper.top,
                new int[]{
                        Color.argb(stock.dark ? 72 : 34, 0, 0, 0),
                        Color.TRANSPARENT,
                        Color.argb(stock.dark ? 28 : 56, 255, 255, 255),
                        Color.TRANSPARENT,
                        Color.argb(stock.dark ? 115 : 68, 0, 0, 0)
                },
                new float[]{0f, 0.14f, 0.62f, 0.85f, 1f}, Shader.TileMode.CLAMP));
        c.drawRoundRect(paper, paperRad, paperRad, curlP);
        curlP.setShader(null);

        // Crisp paper cut-edge highlight catching film color along top/left of booklet
        curlP.setStyle(Paint.Style.STROKE);
        curlP.setStrokeWidth(Math.max(1.1f, w * 0.0022f));
        curlP.setColor(UiKit.withAlpha(blendRgb(Color.WHITE, vivid, 0.28f), stock.dark ? 78 : 115));
        c.drawRoundRect(paper, paperRad, paperRad, curlP);

        // Subtle overhead softbox specular sheen across the molded left leaf
        p.setShader(new LinearGradient(0, 0, w, h,
                new int[]{Color.argb(28, 255, 255, 255), Color.TRANSPARENT, UiKit.withAlpha(vivid, 22), Color.TRANSPARENT},
                new float[]{0f, 0.34f, 0.56f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, p);
        p.setShader(null);

        // 6 bespoke per-theme 3D paper retainer clips harmonized with film glow
        float clipW = w * 0.116f, clipH = h * 0.064f;
        stock.holder(c, new RectF(w - clipW - lip * 0.20f, h * 0.115f, w - lip * 0.20f, h * 0.115f + clipH), w, vivid);
        stock.holder(c, new RectF(w - clipW - lip * 0.20f, h * 0.820f, w - lip * 0.20f, h * 0.820f + clipH), w, vivid);
        return out;
    }

    /** Theme-matched binding hardware along the booklet spine edge. */
    private static void bakeThemeBindingStaples(Canvas c, RectF paper, Insert stock, int w, int h, int vivid) {
        Paint sp = new Paint(Paint.ANTI_ALIAS_FLAG);
        float stW = Math.max(2.4f, w * 0.0074f);
        float stH = Math.max(12f, h * 0.044f);
        float stX = paper.right - w * 0.015f;
        int[] cols;
        switch (stock.kind) {
            case "programme":
            case "gilded":
                cols = new int[]{0xFF6B4812, 0xFFFFE7A0, 0xFFC8922E, 0xFF4F3208};
                break;
            case "archival":
                cols = new int[]{0xFF4A3623, 0xFFD9BC94, 0xFF8C6743, 0xFF2D2014};
                break;
            case "neon":
                cols = new int[]{0xFF0F172A, vivid, 0xFF22D3EE, 0xFF0F172A};
                break;
            case "acrylic":
                cols = new int[]{0xFF7DD3FC, 0xFFFFFFFF, blendRgb(0xFF93C5FD, vivid, 0.4f), 0xFF3B82F6};
                break;
            case "aluminium":
            default:
                cols = new int[]{0xFF475569, 0xFFF8FAFC, 0xFF94A3B8, 0xFF1E293B};
                break;
        }
        sp.setColor(Color.argb(105, 0, 0, 0));
        c.drawRoundRect(new RectF(stX - stW * 0.5f - 1.0f, h * 0.23f + 0.9f, stX + stW * 0.5f - 1.0f, h * 0.23f + stH + 0.9f), stW / 2f, stW / 2f, sp);
        c.drawRoundRect(new RectF(stX - stW * 0.5f - 1.0f, h * 0.73f + 0.9f, stX + stW * 0.5f - 1.0f, h * 0.73f + stH + 0.9f), stW / 2f, stW / 2f, sp);
        sp.setShader(new LinearGradient(stX - stW, 0, stX + stW, 0, cols, new float[]{0f, 0.35f, 0.70f, 1f}, Shader.TileMode.CLAMP));
        c.drawRoundRect(new RectF(stX - stW / 2f, h * 0.23f, stX + stW / 2f, h * 0.23f + stH), stW / 2f, stW / 2f, sp);
        c.drawRoundRect(new RectF(stX - stW / 2f, h * 0.73f, stX + stW / 2f, h * 0.73f + stH), stW / 2f, stW / 2f, sp);
        sp.setShader(null);
    }

    /**
     * Draws authentic Canvas vector logos for IMDb, Rotten Tomatoes (Fresh tomato / Rotten splat),
     * and Letterboxd (3 colored overlapping circles) cleanly side-by-side with their numeric scores.
     */
    private static void drawRatingLogosStrip(Canvas c, RatingScores scores, float x, float y, float maxW, float rowH,
                                             int textInk, int filmInk, boolean darkStock, String themeId, Context ctx) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        TextPaint scoreP = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        scoreP.setTypeface(FontManager.getThemeBookletLabelTypeface(themeId, ctx));
        float textSz = Math.max(10f, rowH * 0.54f);
        scoreP.setTextSize(textSz);
        scoreP.setColor(darkStock ? Color.argb(248, 246, 250, 255) : textInk);

        float badgeH = rowH * 0.68f;
        float cy = y + rowH * 0.50f;
        float curX = x;
        float gap = rowH * 0.34f;
        float innerGap = rowH * 0.16f;
        float baselineOffset = -(scoreP.ascent() + scoreP.descent()) * 0.5f;

        // 1. IMDb authentic yellow 3D-beveled logo badge + score
        if (!scores.imdb.isEmpty()) {
            float badgeW = badgeH * 1.92f;
            float scoreW = scoreP.measureText(scores.imdb);
            if (curX + badgeW + innerGap + scoreW <= x + maxW + 4f) {
                RectF r = new RectF(curX, cy - badgeH * 0.5f, curX + badgeW, cy + badgeH * 0.5f);
                float rad = badgeH * 0.22f;
                // Ground shadow
                p.setStyle(Paint.Style.FILL);
                p.setColor(Color.argb(darkStock ? 145 : 70, 0, 0, 0));
                c.drawRoundRect(new RectF(r.left, r.top + 1.5f, r.right, r.bottom + 2.0f), rad, rad, p);
                // Yellow beveled body
                p.setShader(new LinearGradient(r.left, r.top, r.left, r.bottom,
                        new int[]{0xFFFFDA44, 0xFFF5C518, 0xFFD9A306}, new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
                c.drawRoundRect(r, rad, rad, p);
                p.setShader(null);
                // Top specular catchlight
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(Math.max(0.8f, badgeH * 0.055f));
                p.setColor(Color.argb(140, 255, 255, 255));
                c.drawRoundRect(new RectF(r.left + 0.6f, r.top + 0.6f, r.right - 0.6f, r.bottom - 0.6f), rad, rad, p);
                // Bold condensed black "IMDb" mark
                TextPaint imdbTxt = new TextPaint(Paint.ANTI_ALIAS_FLAG);
                imdbTxt.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
                imdbTxt.setTextScaleX(0.82f);
                imdbTxt.setTextSize(badgeH * 0.68f);
                imdbTxt.setColor(0xFF0A0A0A);
                imdbTxt.setTextAlign(Paint.Align.CENTER);
                float imBase = cy - (imdbTxt.ascent() + imdbTxt.descent()) * 0.5f;
                c.drawText("IMDb", r.centerX(), imBase, imdbTxt);

                curX = r.right + innerGap;
                drawInkLine(c, scores.imdb, curX, cy + baselineOffset, scoreP, darkStock);
                curX += scoreW + gap;
            }
        }

        // 2. Rotten Tomatoes authentic vector tomato (Fresh >= 60%) or green splat (< 60%) + score
        if (scores.rtPercent >= 0) {
            float iconD = badgeH * 0.96f;
            String rtStr = scores.rtPercent + "%";
            float scoreW = scoreP.measureText(rtStr);
            if (curX + iconD + innerGap + scoreW <= x + maxW + 4f) {
                float icx = curX + iconD * 0.5f;
                float icy = cy;
                boolean fresh = scores.rtPercent >= 60;
                if (fresh) {
                    // Plump glossy red tomato
                    float tr = iconD * 0.44f;
                    p.setStyle(Paint.Style.FILL);
                    p.setColor(Color.argb(darkStock ? 140 : 65, 0, 0, 0));
                    c.drawOval(new RectF(icx - tr, icy - tr * 0.72f + 1.8f, icx + tr, icy + tr * 0.96f + 1.8f), p);
                    p.setShader(new RadialGradient(icx - tr * 0.30f, icy - tr * 0.20f, tr * 1.35f,
                            new int[]{0xFFFF7A52, 0xFFFA320A, 0xFFB81600}, new float[]{0f, 0.52f, 1f}, Shader.TileMode.CLAMP));
                    c.drawOval(new RectF(icx - tr, icy - tr * 0.72f, icx + tr, icy + tr * 0.96f), p);
                    p.setShader(null);
                    // Specular gloss dot on tomato cheek
                    p.setColor(Color.argb(165, 255, 255, 255));
                    c.drawOval(new RectF(icx - tr * 0.56f, icy - tr * 0.42f, icx - tr * 0.16f, icy - tr * 0.08f), p);
                    // 5-leaf vivid green calyx stem crown
                    Path calyx = new Path();
                    float sy = icy - tr * 0.62f;
                    calyx.moveTo(icx, sy - tr * 0.36f);
                    calyx.lineTo(icx + tr * 0.16f, sy - tr * 0.06f);
                    calyx.lineTo(icx + tr * 0.54f, sy - tr * 0.14f);
                    calyx.lineTo(icx + tr * 0.22f, sy + tr * 0.14f);
                    calyx.lineTo(icx + tr * 0.32f, sy + tr * 0.34f);
                    calyx.lineTo(icx, sy + tr * 0.14f);
                    calyx.lineTo(icx - tr * 0.32f, sy + tr * 0.34f);
                    calyx.lineTo(icx - tr * 0.22f, sy + tr * 0.14f);
                    calyx.lineTo(icx - tr * 0.54f, sy - tr * 0.14f);
                    calyx.lineTo(icx - tr * 0.16f, sy - tr * 0.06f);
                    calyx.close();
                    p.setColor(0xFF28B93D);
                    c.drawPath(calyx, p);
                } else {
                    // Iconic green Rotten splat star
                    float sr = iconD * 0.48f;
                    Path splat = new Path();
                    int pts = 12;
                    for (int i = 0; i < pts; i++) {
                        double a = (Math.PI * 2.0 * i) / pts - Math.PI / 2.0;
                        float rr = (i % 2 == 0) ? sr * (i % 4 == 0 ? 1.0f : 0.86f) : sr * 0.46f;
                        float px = icx + (float) Math.cos(a) * rr;
                        float py = icy + (float) Math.sin(a) * rr;
                        if (i == 0) splat.moveTo(px, py); else splat.lineTo(px, py);
                    }
                    splat.close();
                    p.setStyle(Paint.Style.FILL);
                    p.setColor(0xFF74C936);
                    c.drawPath(splat, p);
                    p.setStyle(Paint.Style.STROKE);
                    p.setStrokeWidth(Math.max(0.8f, iconD * 0.055f));
                    p.setColor(0xFF2B6B12);
                    c.drawPath(splat, p);
                }

                curX += iconD + innerGap;
                drawInkLine(c, rtStr, curX, cy + baselineOffset, scoreP, darkStock);
                curX += scoreW + gap;
            }
        }

        // 3. Letterboxd authentic dark rounded emblem with the iconic 3 overlapping colored circles + score
        if (!scores.letterboxd.isEmpty()) {
            float badgeW = badgeH * 1.98f;
            float scoreW = scoreP.measureText(scores.letterboxd);
            if (curX + badgeW + innerGap + scoreW <= x + maxW + 8f) {
                RectF r = new RectF(curX, cy - badgeH * 0.5f, curX + badgeW, cy + badgeH * 0.5f);
                float rad = badgeH * 0.30f;
                p.setStyle(Paint.Style.FILL);
                p.setColor(Color.argb(darkStock ? 155 : 72, 0, 0, 0));
                c.drawRoundRect(new RectF(r.left, r.top + 1.5f, r.right, r.bottom + 2.0f), rad, rad, p);
                p.setShader(new LinearGradient(r.left, r.top, r.left, r.bottom,
                        new int[]{0xFF232A33, 0xFF14181C, 0xFF0B0E11}, new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
                c.drawRoundRect(r, rad, rad, p);
                p.setShader(null);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(Math.max(0.8f, badgeH * 0.05f));
                p.setColor(UiKit.withAlpha(filmInk, 125));
                c.drawRoundRect(r, rad, rad, p);

                // Three iconic Letterboxd overlapping discs: Orange (#FF8000), Green (#00E054), Blue (#40BCF4)
                p.setStyle(Paint.Style.FILL);
                float dr = badgeH * 0.285f;
                float step = dr * 1.48f;
                float midX = r.centerX();
                p.setColor(0xFFFF8000);
                c.drawCircle(midX - step, cy, dr, p);
                p.setColor(0xFF00E054);
                c.drawCircle(midX, cy, dr, p);
                p.setColor(0xFF40BCF4);
                c.drawCircle(midX + step, cy, dr, p);
                // Crisp subtle overlapping light accents where circles intersect
                p.setColor(Color.argb(140, 255, 255, 255));
                c.drawCircle(midX - step * 0.5f, cy, dr * 0.28f, p);
                c.drawCircle(midX + step * 0.5f, cy, dr * 0.28f, p);

                curX = r.right + innerGap;
                drawInkLine(c, scores.letterboxd, curX, cy + baselineOffset, scoreP, darkStock);
            }
        }
    }

    /** Draws 6 distinct physical cast portrait picture frames matching each theme's architectural craft + film color. */
    private static void drawThemedCastFrame(Canvas c, String kind, float cx, float cy, float rad, float u,
                                            com.cinetv.launcher.service.MovieCatalog.CastMember cm,
                                            Paint photoPaint, ColorMatrixColorFilter castFilter, TextPaint ink,
                                            int filmInk, int vivid, int bodyInk, boolean darkStock) {
        Paint fp = new Paint(Paint.ANTI_ALIAS_FLAG);
        float diam = rad * 2f;
        Path clipShape = new Path();
        RectF bounds = new RectF(cx - rad, cy - rad, cx + rad, cy + rad);

        // Build bespoke per-theme frame silhouette
        switch (kind) {
            case "aluminium": {
                // Chamfered square CNC titanium plate
                float cr = rad * 0.24f;
                clipShape.addRoundRect(bounds, cr, cr, Path.Direction.CW);
                break;
            }
            case "archival": {
                // Museum matted archival gallery print (slightly tall portrait rectangle inside ivory mat)
                RectF inner = new RectF(cx - rad * 0.84f, cy - rad * 0.90f, cx + rad * 0.84f, cy + rad * 0.82f);
                clipShape.addRect(inner, Path.Direction.CW);
                break;
            }
            case "neon": {
                // Cut-corner cyber octagon
                float cut = rad * 0.34f;
                clipShape.moveTo(bounds.left + cut, bounds.top);
                clipShape.lineTo(bounds.right - cut, bounds.top);
                clipShape.lineTo(bounds.right, bounds.top + cut);
                clipShape.lineTo(bounds.right, bounds.bottom - cut);
                clipShape.lineTo(bounds.right - cut, bounds.bottom);
                clipShape.lineTo(bounds.left + cut, bounds.bottom);
                clipShape.lineTo(bounds.left, bounds.bottom - cut);
                clipShape.lineTo(bounds.left, bounds.top + cut);
                clipShape.close();
                break;
            }
            case "acrylic": {
                // Rounded-squircle optical glass lens tile
                float sqR = rad * 0.46f;
                clipShape.addRoundRect(bounds, sqR, sqR, Path.Direction.CW);
                break;
            }
            case "programme": {
                // Classic theater oval medallion
                clipShape.addOval(new RectF(cx - rad * 0.88f, cy - rad, cx + rad * 0.88f, cy + rad), Path.Direction.CW);
                break;
            }
            case "gilded":
            default: {
                // Circular gala premiere medallion
                clipShape.addCircle(cx, cy, rad, Path.Direction.CW);
                break;
            }
        }

        // 1. 3D grounding drop shadow & outer mat/mount
        fp.setStyle(Paint.Style.FILL);
        if ("archival".equals(kind)) {
            RectF mat = new RectF(cx - rad * 1.04f, cy - rad * 1.04f, cx + rad * 1.04f, cy + rad * 1.04f);
            fp.setColor(Color.argb(64, 0, 0, 0));
            c.drawRect(new RectF(mat.left + 1.5f, mat.top + 2.5f, mat.right + 2.0f, mat.bottom + 3.2f), fp);
            fp.setColor(0xFFFAF5EA);
            c.drawRect(mat, fp);
            fp.setStyle(Paint.Style.STROKE);
            fp.setStrokeWidth(Math.max(1f, u * 0.0022f));
            fp.setColor(UiKit.withAlpha(filmInk, 125));
            c.drawRect(mat, fp);
            fp.setStyle(Paint.Style.FILL);
        } else {
            c.save();
            c.translate(0, u * 0.0045f);
            fp.setColor(Color.argb(darkStock ? 145 : 68, 0, 0, 0));
            c.drawPath(clipShape, fp);
            c.restore();
            if ("neon".equals(kind) || "acrylic".equals(kind)) {
                fp.setShader(new RadialGradient(cx, cy, rad * 1.28f,
                        new int[]{UiKit.withAlpha(vivid, darkStock ? 115 : 70), Color.TRANSPARENT}, null, Shader.TileMode.CLAMP));
                c.drawCircle(cx, cy, rad * 1.28f, fp);
                fp.setShader(null);
            }
        }

        // 2. Portrait photo (or crisp film-colored monogram initials) clipped to the theme frame silhouette
        c.save();
        c.clipPath(clipShape);
        fp.setColor(darkStock ? 0xFF151828 : 0xFFF7F2E7);
        c.drawRect(bounds, fp);
        if (cm.photo != null && !cm.photo.isRecycled()) {
            BitmapShader pbs = new BitmapShader(cm.photo, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            float ps = Math.max(diam / cm.photo.getWidth(), diam / cm.photo.getHeight());
            Matrix pm = new Matrix();
            pm.setScale(ps, ps);
            pm.postTranslate(cx - cm.photo.getWidth() * ps / 2f, cy - cm.photo.getHeight() * ps / 2f);
            pbs.setLocalMatrix(pm);
            photoPaint.setShader(pbs);
            photoPaint.setColorFilter(castFilter);
            c.drawRect(bounds, photoPaint);
            photoPaint.setShader(null);
            photoPaint.setColorFilter(null);
        } else {
            fp.setColor(UiKit.withAlpha(filmInk, darkStock ? 58 : 34));
            c.drawRect(bounds, fp);
            String init = initials(cm.name);
            ink.setColor(filmInk);
            ink.setTextSize(u * 0.050f);
            float iw = ink.measureText(init);
            c.drawText(init, cx - iw / 2f, cy - (ink.ascent() + ink.descent()) / 2f, ink);
        }
        // Subtle 3D glass/gloss top catchlight on acrylic, aluminium, gilded
        if ("acrylic".equals(kind) || "aluminium".equals(kind) || "gilded".equals(kind)) {
            fp.setShader(new LinearGradient(bounds.left, bounds.top, bounds.right, bounds.bottom,
                    new int[]{Color.argb(66, 255, 255, 255), Color.TRANSPARENT, Color.argb(42, 0, 0, 0)},
                    new float[]{0f, 0.42f, 1f}, Shader.TileMode.CLAMP));
            c.drawRect(bounds, fp);
            fp.setShader(null);
        }
        c.restore();

        // 3. Bespoke 3D physical rim & ornaments per theme
        Paint rim = new Paint(Paint.ANTI_ALIAS_FLAG);
        rim.setStyle(Paint.Style.STROKE);
        switch (kind) {
            case "aluminium": {
                rim.setStrokeWidth(Math.max(2.0f, u * 0.0052f));
                rim.setShader(new LinearGradient(bounds.left, bounds.top, bounds.right, bounds.bottom,
                        new int[]{0xFFFFFFFF, blendRgb(0xFF94A3B8, vivid, 0.35f), 0xFF334155}, null, Shader.TileMode.CLAMP));
                c.drawPath(clipShape, rim);
                rim.setShader(null);
                // 4 CNC micro rivets on frame corners
                rim.setStyle(Paint.Style.FILL);
                float rv = Math.max(1.4f, rad * 0.075f);
                float ro = rad * 0.80f;
                for (float sx : new float[]{-ro, ro}) {
                    for (float sy : new float[]{-ro, ro}) {
                        rim.setColor(0xFF334155);
                        c.drawCircle(cx + sx, cy + sy, rv * 1.25f, rim);
                        rim.setColor(0xFFF1F5F9);
                        c.drawCircle(cx + sx - 0.3f, cy + sy - 0.3f, rv * 0.72f, rim);
                    }
                }
                break;
            }
            case "programme": {
                rim.setStrokeWidth(Math.max(2.2f, u * 0.0055f));
                rim.setShader(new LinearGradient(bounds.left, bounds.top, bounds.right, bounds.bottom,
                        new int[]{0xFFFFE594, blendRgb(0xFFC28E32, vivid, 0.25f), 0xFF7D5310}, null, Shader.TileMode.CLAMP));
                c.drawPath(clipShape, rim);
                rim.setShader(null);
                rim.setStrokeWidth(Math.max(0.9f, u * 0.0020f));
                rim.setColor(UiKit.withAlpha(filmInk, 145));
                c.drawOval(new RectF(cx - rad * 0.96f, cy - rad * 1.07f, cx + rad * 0.96f, cy + rad * 1.07f), rim);
                break;
            }
            case "archival": {
                // Off-white gallery inner mat bevel + charcoal/film-accent museum photo corner mounts
                rim.setStrokeWidth(Math.max(1.1f, u * 0.0024f));
                rim.setColor(Color.argb(128, 86, 90, 96));
                c.drawPath(clipShape, rim);
                rim.setStyle(Paint.Style.FILL);
                rim.setColor(blendRgb(0xFF34383E, filmInk, 0.38f));
                float cmSz = rad * 0.24f;
                float ml = cx - rad * 0.96f, mt = cy - rad * 0.98f, mr = cx + rad * 0.96f, mb = cy + rad * 0.90f;
                Path tl = new Path(); tl.moveTo(ml, mt); tl.lineTo(ml + cmSz, mt); tl.lineTo(ml, mt + cmSz); tl.close();
                Path br = new Path(); br.moveTo(mr, mb); br.lineTo(mr - cmSz, mb); br.lineTo(mr, mb - cmSz); br.close();
                c.drawPath(tl, rim);
                c.drawPath(br, rim);
                break;
            }
            case "neon": {
                rim.setStrokeWidth(Math.max(1.9f, u * 0.0046f));
                rim.setShader(new LinearGradient(bounds.left, bounds.top, bounds.right, bounds.bottom,
                        new int[]{vivid, 0xFF22D3EE, 0xFFF43F5E}, null, Shader.TileMode.CLAMP));
                c.drawPath(clipShape, rim);
                rim.setShader(null);
                break;
            }
            case "gilded": {
                // Double champagne-gold gala ring with velvet inner band & 4 diamond glints
                rim.setStrokeWidth(Math.max(2.6f, u * 0.0062f));
                rim.setShader(new SweepGradient(cx, cy,
                        new int[]{0xFFFFF3C4, 0xFFB8862E, 0xFFFFE082, blendRgb(0xFF8C1424, vivid, 0.35f), 0xFFFFF3C4}, null));
                c.drawCircle(cx, cy, rad + u * 0.003f, rim);
                rim.setShader(null);
                rim.setStrokeWidth(Math.max(1.0f, u * 0.0022f));
                rim.setColor(UiKit.withAlpha(vivid, 190));
                c.drawCircle(cx, cy, rad - u * 0.004f, rim);
                // Top diamond glint
                rim.setStyle(Paint.Style.FILL);
                rim.setColor(0xFFFFF8DC);
                float dr = Math.max(1.8f, rad * 0.095f);
                Path d = new Path();
                d.moveTo(cx, cy - rad - dr); d.lineTo(cx + dr * 0.7f, cy - rad);
                d.lineTo(cx, cy - rad + dr); d.lineTo(cx - dr * 0.7f, cy - rad); d.close();
                c.drawPath(d, rim);
                break;
            }
            case "acrylic":
            default: {
                rim.setStrokeWidth(Math.max(2.0f, u * 0.0050f));
                rim.setShader(new LinearGradient(bounds.left, bounds.top, bounds.right, bounds.bottom,
                        new int[]{Color.argb(235, 255, 255, 255), UiKit.withAlpha(vivid, 210), Color.argb(170, 125, 211, 252)},
                        null, Shader.TileMode.CLAMP));
                c.drawPath(clipShape, rim);
                rim.setShader(null);
                break;
            }
        }
    }

    /** Sets the paint's size so the text fits {@code maxW} (down to {@code minSize}); trims it with "…" if even that is too wide. */
    private static String fit(TextPaint ink, String text, float maxW, float size, float minSize) {
        ink.setTextSize(size);
        while (ink.measureText(text) > maxW && size > minSize) {
            size -= minSize * 0.06f;
            ink.setTextSize(size);
        }
        if (ink.measureText(text) <= maxW) return text;
        String t = text;
        while (t.length() > 2 && ink.measureText(t + "…") > maxW) t = t.substring(0, t.length() - 1);
        return t.trim() + "…";
    }

    /** On a dark insert the film's colour is lifted, not darkened, so it glows instead of sinking. */
    private static int brightInk(int accent) {
        float[] hsv = new float[3];
        Color.colorToHSV(accent == 0 ? 0xFFBF5AF2 : accent, hsv);
        hsv[1] = Math.min(0.84f, Math.max(0.55f, hsv[1]));
        hsv[2] = Math.max(0.95f, hsv[2]);
        return Color.HSVToColor(252, hsv);
    }

    /** The printed insert's stock for each theme. */
    private static final class Insert {
        final int paper, ink, grain;
        final boolean dark;
        final String kind;

        /** The case's plastic shell and the tray's gradient for this room. */
        final int shell, trayTop, trayBottom;

        private Insert(String kind, int paper, int ink, int grain, boolean dark, int shell, int trayTop, int trayBottom) {
            this.shell = shell;
            this.trayTop = trayTop;
            this.trayBottom = trayBottom;
            this.kind = kind;
            this.paper = paper;
            this.ink = ink;
            this.grain = grain;
            this.dark = dark;
            switch (kind) {
                case "archival": hubBase = 0xFFD4CFC4; hubTeeth = 0xFFFAF8F3; break;
                case "programme": hubBase = 0xFF7D5618; hubTeeth = 0xFFF2BA49; break;
                case "gilded": hubBase = 0xFF9E741E; hubTeeth = 0xFFFFE082; break;
                case "aluminium": hubBase = 0xFF5A626E; hubTeeth = 0xFFD6B88C; break;
                case "acrylic": hubBase = 0xFF1F3E61; hubTeeth = 0xFF7DD3FC; break;
                case "neon": hubBase = 0xFF1B1530; hubTeeth = 0xFF22D3EE; break;
                default: hubBase = 0xFF1F3E61; hubTeeth = 0xFF7DD3FC; break;
            }
        }

        static Insert of(String theme) {
            switch (theme == null ? "" : theme) {
                case "closet": return new Insert("archival", 0xFFF5F3ED, Color.argb(242, 28, 31, 36), Color.argb(10, 82, 84, 88), false, 0xFFE3DFD6, 0xFFEEEAE2, 0xFFC8C3B7);
                case "cinema": return new Insert("programme", 0xFFFFFBF0, Color.argb(242, 54, 8, 14), Color.argb(8, 65, 42, 22), false, 0xFF33080E, 0xFF591018, 0xFF1D0408);
                case "redcarpet": return new Insert("gilded", 0xFFFCF4E3, Color.argb(242, 98, 12, 22), Color.argb(7, 74, 32, 32), false, 0xFF440710, 0xFF7E101E, 0xFF240308);
                case "metal": return new Insert("aluminium", 0xFFEDF0F5, Color.argb(242, 24, 30, 40), Color.argb(14, 255, 255, 255), false, 0xFF2E333D, 0xFF4A5260, 0xFF1A1E24);
                case "neon": return new Insert("neon", 0xFF100E1D, Color.argb(244, 242, 248, 255), Color.argb(10, 34, 211, 238), true, 0xFF0A0918, 0xFF1A1432, 0xFF060611);
                case "glass":
                default: return new Insert("acrylic", 0xFFEAF5FF, Color.argb(242, 12, 34, 62), Color.argb(6, 20, 62, 114), false, 0xFF13253E, 0xFF234268, 0xFF0A1424);
            }
        }

        /** The disc hub's plastic or metal for this room. */
        int hubBase, hubTeeth;

        void lining(Canvas c, int w, int h) {
            lining(c, w, h, 0);
        }

        /** The tray's bespoke per-theme lining harmonized 1:1 with the film's vivid color. */
        void lining(Canvas c, int w, int h, int vivid) {
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            java.util.Random rnd = new java.util.Random(kind.hashCode());
            int v = vivid != 0 ? vivid : 0xFF5EEBFF;
            switch (kind) {
                case "programme":
                case "gilded": {
                    for (int i = 0; i < w * h / 65; i++) {
                        float x = rnd.nextFloat() * w, y = rnd.nextFloat() * h;
                        p.setColor(rnd.nextBoolean() ? UiKit.withAlpha(blendRgb(0xFFFF6E73, v, 0.35f), 26) : Color.argb(28, 0, 0, 0));
                        c.drawPoint(x, y, p);
                    }
                    p.setShader(new LinearGradient(0, 0, w, h,
                            new int[]{Color.TRANSPARENT, UiKit.withAlpha(blendRgb(0xFFFFC678, v, 0.38f), 46), Color.TRANSPARENT},
                            new float[]{0.18f, 0.48f, 0.78f}, Shader.TileMode.CLAMP));
                    c.drawRect(0, 0, w, h, p);
                    p.setShader(null);
                    p.setStyle(Paint.Style.STROKE);
                    p.setStrokeWidth(Math.max(1.6f, w * 0.0044f));
                    p.setColor("gilded".equals(kind) ? blendRgb(0xFFFFE082, v, 0.28f) : blendRgb(0xFFF2BA49, v, 0.30f));
                    float in = w * 0.022f;
                    c.drawRoundRect(new RectF(in, in, w - in, h - in), w * 0.02f, w * 0.02f, p);
                    break;
                }
                case "archival": {
                    p.setShader(new LinearGradient(0, 0, w, h,
                            new int[]{UiKit.withAlpha(blendRgb(0xFFFFFFFF, v, 0.24f), 64), UiKit.withAlpha(v, 24), Color.argb(24, 34, 36, 40)},
                            new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP));
                    c.drawRect(0, 0, w, h, p);
                    p.setShader(null);
                    p.setStyle(Paint.Style.STROKE);
                    p.setStrokeWidth(Math.max(1f, w * 0.0012f));
                    for (int y = 0; y < h; y += 4) {
                        p.setColor(Color.argb(10 + rnd.nextInt(12), 255, 254, 250));
                        c.drawLine(0, y, w, y, p);
                    }
                    p.setStrokeWidth(Math.max(1.5f, w * 0.0034f));
                    p.setColor(UiKit.withAlpha(blendRgb(0xFF9EA2A8, v, 0.40f), 125));
                    float in = w * 0.022f;
                    c.drawRoundRect(new RectF(in, in, w - in, h - in), w * 0.02f, w * 0.02f, p);
                    break;
                }
                case "aluminium": {
                    for (int y = 0; y < h; y += 2) {
                        p.setColor(Color.argb(8 + rnd.nextInt(14), rnd.nextBoolean() ? 245 : 0, rnd.nextBoolean() ? 242 : 0, rnd.nextBoolean() ? 236 : 0));
                        c.drawLine(0, y, w, y, p);
                    }
                    p.setShader(new LinearGradient(0, 0, w, h,
                            new int[]{Color.TRANSPARENT, UiKit.withAlpha(blendRgb(0xFFD6B88C, v, 0.42f), 58), Color.argb(56, 248, 250, 252), Color.TRANSPARENT},
                            new float[]{0.18f, 0.42f, 0.56f, 0.80f}, Shader.TileMode.CLAMP));
                    c.drawRect(0, 0, w, h, p);
                    break;
                }
                case "neon": {
                    p.setShader(new LinearGradient(0, 0, w, h,
                            new int[]{UiKit.withAlpha(v, 72), Color.TRANSPARENT, Color.argb(56, 34, 211, 238)},
                            new float[]{0f, 0.50f, 1f}, Shader.TileMode.CLAMP));
                    c.drawRect(0, 0, w, h, p);
                    p.setShader(null);
                    p.setStyle(Paint.Style.STROKE);
                    p.setStrokeWidth(Math.max(1f, w * 0.0014f));
                    for (int i = 0; i < 18; i++) {
                        float rx = rnd.nextFloat() * w;
                        float ry = rnd.nextFloat() * h;
                        float len = h * (0.08f + rnd.nextFloat() * 0.14f);
                        p.setColor(i % 2 == 0 ? UiKit.withAlpha(v, 44) : Color.argb(34, 34, 211, 238));
                        c.drawLine(rx, ry, rx - len * 0.14f, ry + len, p);
                    }
                    float in = w * 0.022f;
                    p.setStrokeWidth(Math.max(2.4f, w * 0.0058f));
                    p.setShader(new LinearGradient(in, in, w - in, h - in,
                            new int[]{UiKit.withAlpha(v, 235), 0xB88B5CF6, 0xE622D3EE}, null, Shader.TileMode.CLAMP));
                    c.drawRoundRect(new RectF(in, in, w - in, h - in), w * 0.024f, w * 0.024f, p);
                    p.setShader(null);
                    break;
                }
                case "acrylic":
                default: {
                    p.setShader(new RadialGradient(w * 0.28f, h * 0.22f, Math.max(w, h) * 0.85f,
                            new int[]{UiKit.withAlpha(blendRgb(0xFFBAE6FD, v, 0.45f), 84), UiKit.withAlpha(v, 36), Color.TRANSPARENT},
                            new float[]{0f, 0.48f, 1f}, Shader.TileMode.CLAMP));
                    c.drawRect(0, 0, w, h, p);
                    p.setShader(null);
                    p.setStyle(Paint.Style.STROKE);
                    p.setStrokeWidth(Math.max(2.1f, w * 0.0056f));
                    p.setShader(new LinearGradient(0, 0, w, h,
                            new int[]{0xD8FFFFFF, UiKit.withAlpha(v, 200), 0xA8A5B4FC}, null, Shader.TileMode.CLAMP));
                    float in = w * 0.02f;
                    c.drawRoundRect(new RectF(in, in, w - in, h - in), w * 0.025f, w * 0.025f, p);
                    p.setShader(null);
                    break;
                }
            }
        }

        /** 6 bespoke per-theme physical paper retainer clips (unique silhouette + material + film-color glow). */
        void holder(Canvas c, RectF r, int w, int vivid) {
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            int v = vivid != 0 ? vivid : 0xFF5EEBFF;
            float rad = r.height() * 0.44f;

            // Injection-mold cutout slot in shell
            RectF moldSlot = new RectF(r.right - r.width() * 0.36f, r.top - r.height() * 0.18f, r.right + r.width() * 0.05f, r.bottom + r.height() * 0.18f);
            p.setStyle(Paint.Style.FILL);
            p.setColor(Color.argb(210, 3, 3, 6));
            c.drawRoundRect(moldSlot, rad * 0.32f, rad * 0.32f, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(Math.max(1f, w * 0.002f));
            p.setColor(UiKit.withAlpha(v, 72));
            c.drawRoundRect(moldSlot, rad * 0.32f, rad * 0.32f, p);

            // Build bespoke per-theme clip geometry
            Path arm = new Path();
            float tipCY = r.centerY();
            switch (kind) {
                case "aluminium": {
                    // Heavy CNC machined rectangular clamp plate with chamfered nose
                    float ch = r.height() * 0.26f;
                    arm.moveTo(r.right, r.top + r.height() * 0.06f);
                    arm.lineTo(r.left + ch, r.top + r.height() * 0.10f);
                    arm.lineTo(r.left, r.top + r.height() * 0.28f);
                    arm.lineTo(r.left, r.bottom - r.height() * 0.28f);
                    arm.lineTo(r.left + ch, r.bottom - r.height() * 0.10f);
                    arm.lineTo(r.right, r.bottom - r.height() * 0.06f);
                    arm.close();
                    break;
                }
                case "neon": {
                    // Angular cyber-obsidian retainer blade with sharp faceted bevel
                    float cut = r.height() * 0.42f;
                    arm.moveTo(r.right, r.top);
                    arm.lineTo(r.left + cut, r.top + r.height() * 0.12f);
                    arm.lineTo(r.left, tipCY);
                    arm.lineTo(r.left + cut, r.bottom - r.height() * 0.12f);
                    arm.lineTo(r.right, r.bottom);
                    arm.close();
                    break;
                }
                case "programme":
                case "gilded": {
                    // Scalloped antique theater / premiere clasp with flared ornate medallion nose
                    float noseR = r.height() * 0.38f;
                    arm.moveTo(r.right, r.top + r.height() * 0.08f);
                    arm.quadTo(r.centerX(), r.top + r.height() * 0.28f, r.left + noseR * 1.15f, tipCY - noseR);
                    arm.arcTo(new RectF(r.left, tipCY - noseR, r.left + noseR * 2f, tipCY + noseR), -90f, -180f, false);
                    arm.quadTo(r.centerX(), r.bottom - r.height() * 0.28f, r.right, r.bottom - r.height() * 0.08f);
                    arm.close();
                    break;
                }
                case "archival": {
                    // Hand-carved smoked-walnut rounded library tongue
                    arm.addRoundRect(new RectF(r.left, r.top + r.height() * 0.12f, r.right, r.bottom - r.height() * 0.12f),
                            r.height() * 0.38f, r.height() * 0.38f, Path.Direction.CW);
                    break;
                }
                case "acrylic":
                default: {
                    // Faceted crystal prism cantilever arm
                    float tipR = r.height() * 0.32f;
                    arm.moveTo(r.right, r.top);
                    arm.cubicTo(r.left + r.width() * 0.48f, r.top + r.height() * 0.04f,
                            r.left + r.width() * 0.18f, tipCY - tipR, r.left + tipR, tipCY - tipR);
                    arm.arcTo(new RectF(r.left, tipCY - tipR, r.left + tipR * 2f, tipCY + tipR), -90f, -180f, false);
                    arm.cubicTo(r.left + r.width() * 0.18f, tipCY + tipR,
                            r.left + r.width() * 0.48f, r.bottom - r.height() * 0.04f, r.right, r.bottom);
                    arm.close();
                    break;
                }
            }

            // Deep drop shadow & paper-pinch dimple
            p.setStyle(Paint.Style.FILL);
            c.save();
            c.translate(-r.width() * 0.045f, r.height() * 0.22f);
            p.setColor(Color.argb(128, 0, 0, 0));
            c.drawPath(arm, p);
            c.restore();

            // Theme-matched physical material + film-color rim reflection
            switch (kind) {
                case "archival": {
                    // Sculpted off-white ("kirli beyaz") ceramic-alabaster gallery tongue with silver pin
                    p.setShader(new LinearGradient(r.left, r.top, r.right, r.bottom,
                            new int[]{0xFFFAF8F3, 0xFFE5E0D6, 0xFFC5BFB3}, new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
                    c.drawPath(arm, p);
                    p.setShader(null);
                    p.setStyle(Paint.Style.STROKE);
                    p.setStrokeWidth(Math.max(1.1f, w * 0.0024f));
                    p.setColor(blendRgb(0xFF9EA2A8, v, 0.32f));
                    c.drawPath(arm, p);
                    // Brushed pewter/silver rivet pin at tip
                    p.setStyle(Paint.Style.FILL);
                    p.setColor(blendRgb(0xFFDCE2EA, v, 0.25f));
                    c.drawCircle(r.left + r.height() * 0.42f, tipCY, r.height() * 0.14f, p);
                    break;
                }
                case "programme": {
                    p.setShader(new LinearGradient(r.left, r.top, r.right, r.bottom,
                            new int[]{0xFF8F5E14, 0xFFF9DE8B, 0xFFC28E32, 0xFF6B430C},
                            new float[]{0f, 0.38f, 0.72f, 1f}, Shader.TileMode.CLAMP));
                    c.drawPath(arm, p);
                    p.setShader(null);
                    p.setStyle(Paint.Style.STROKE);
                    p.setStrokeWidth(Math.max(1.1f, w * 0.0024f));
                    p.setColor(Color.argb(185, 255, 248, 220));
                    c.drawPath(arm, p);
                    break;
                }
                case "gilded": {
                    // Crimson velvet lacquer & gilded gold gala clasp with diamond stud
                    p.setShader(new LinearGradient(r.left, r.top, r.right, r.bottom,
                            new int[]{blendRgb(0xFF9E1226, v, 0.35f), 0xFF6B0A18, 0xFF3E040C}, null, Shader.TileMode.CLAMP));
                    c.drawPath(arm, p);
                    p.setShader(null);
                    p.setStyle(Paint.Style.STROKE);
                    p.setStrokeWidth(Math.max(1.6f, w * 0.0036f));
                    p.setShader(new LinearGradient(r.left, r.top, r.right, r.bottom, 0xFFFFF3C4, 0xFFC28E32, Shader.TileMode.CLAMP));
                    c.drawPath(arm, p);
                    p.setShader(null);
                    p.setStyle(Paint.Style.FILL);
                    p.setColor(0xFFFFF8DC);
                    float dSz = r.height() * 0.17f;
                    float dx = r.left + r.height() * 0.38f;
                    Path dm = new Path();
                    dm.moveTo(dx, tipCY - dSz); dm.lineTo(dx + dSz * 0.8f, tipCY);
                    dm.lineTo(dx, tipCY + dSz); dm.lineTo(dx - dSz * 0.8f, tipCY); dm.close();
                    c.drawPath(dm, p);
                    break;
                }
                case "aluminium": {
                    p.setShader(new LinearGradient(r.left, r.top, r.left, r.bottom,
                            new int[]{0xFFF8FAFC, 0xFFCBD5E1, 0xFF475569, 0xFFE2E8F0},
                            new float[]{0f, 0.38f, 0.76f, 1f}, Shader.TileMode.CLAMP));
                    c.drawPath(arm, p);
                    p.setShader(null);
                    p.setStyle(Paint.Style.STROKE);
                    p.setStrokeWidth(Math.max(1.1f, w * 0.0024f));
                    p.setColor(blendRgb(Color.WHITE, v, 0.25f));
                    c.drawPath(arm, p);
                    // Two countersunk Torx bolts
                    p.setStyle(Paint.Style.FILL);
                    for (float bx : new float[]{r.left + r.width() * 0.28f, r.left + r.width() * 0.64f}) {
                        p.setColor(0xFF1E293B);
                        c.drawCircle(bx, tipCY, r.height() * 0.13f, p);
                        p.setColor(0xFF94A3B8);
                        c.drawCircle(bx, tipCY, r.height() * 0.06f, p);
                    }
                    break;
                }
                case "neon": {
                    p.setShader(new LinearGradient(r.left, r.top, r.right, r.bottom,
                            new int[]{0xFF1F1836, 0xFF0E0C22, 0xFF091424}, null, Shader.TileMode.CLAMP));
                    c.drawPath(arm, p);
                    p.setShader(null);
                    p.setStyle(Paint.Style.STROKE);
                    p.setStrokeWidth(Math.max(1.7f, w * 0.0036f));
                    p.setShader(new LinearGradient(r.left, r.top, r.right, r.bottom, v, 0xFF22D3EE, Shader.TileMode.CLAMP));
                    c.drawPath(arm, p);
                    p.setShader(null);
                    // Glowing LED pulse line down center
                    p.setStrokeCap(Paint.Cap.ROUND);
                    p.setStrokeWidth(Math.max(1.4f, r.height() * 0.10f));
                    p.setColor(UiKit.withAlpha(v, 225));
                    c.drawLine(r.left + r.width() * 0.22f, tipCY, r.right - r.width() * 0.18f, tipCY, p);
                    break;
                }
                case "acrylic":
                default: {
                    p.setShader(new LinearGradient(r.left, r.top, r.right, r.bottom,
                            new int[]{Color.argb(175, 244, 252, 255), UiKit.withAlpha(v, 96), Color.argb(135, 195, 232, 255)},
                            null, Shader.TileMode.CLAMP));
                    c.drawPath(arm, p);
                    p.setShader(null);
                    p.setStyle(Paint.Style.STROKE);
                    p.setStrokeWidth(Math.max(1.5f, w * 0.0030f));
                    p.setColor(UiKit.withAlpha(blendRgb(0xFF93DEFF, v, 0.45f), 225));
                    c.drawPath(arm, p);
                    // Refractive prism center highlight rib
                    p.setStrokeCap(Paint.Cap.ROUND);
                    p.setStrokeWidth(Math.max(1.1f, r.height() * 0.08f));
                    p.setColor(Color.argb(155, 255, 255, 255));
                    c.drawLine(r.left + r.height() * 0.36f, tipCY - 0.5f, r.right - r.width() * 0.16f, tipCY - 0.5f, p);
                    break;
                }
            }
        }

        /** Bespoke per-theme paper borders, corner reliefs & 3D tactile interior effects harmonized with film color. */
        void decorate(Canvas c, RectF paper, int w, int vivid) {
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            int v = vivid != 0 ? vivid : 0xFF5EEBFF;
            float r = w * 0.01f;
            switch (kind) {
                case "programme": {
                    // Warm gold-foil theater double border + decorative corner brackets
                    p.setStyle(Paint.Style.STROKE);
                    float in = w * 0.018f;
                    p.setStrokeWidth(Math.max(1.6f, w * 0.0036f));
                    p.setShader(new LinearGradient(paper.left, paper.top, paper.right, paper.bottom,
                            new int[]{0xFFB8862E, blendRgb(0xFFF5D882, v, 0.25f), 0xFFA87422, 0xFFE9C46A}, null, Shader.TileMode.CLAMP));
                    c.drawRoundRect(new RectF(paper.left + in, paper.top + in, paper.right - in, paper.bottom - in), r, r, p);
                    p.setStrokeWidth(Math.max(1f, w * 0.0016f));
                    float in2 = in + w * 0.008f;
                    c.drawRoundRect(new RectF(paper.left + in2, paper.top + in2, paper.right - in2, paper.bottom - in2), r, r, p);
                    break;
                }
                case "gilded": {
                    // Art-Deco Cannes gala stepped gold border + 4 gilded corner diamond medallions
                    p.setStyle(Paint.Style.STROKE);
                    float in = w * 0.012f;
                    p.setStrokeWidth(Math.max(2.0f, w * 0.0044f));
                    p.setShader(new LinearGradient(paper.left, paper.top, paper.right, paper.bottom,
                            new int[]{0xFFFFE594, blendRgb(0xFFD9A33A, v, 0.32f), 0xFF9E6E1E, 0xFFFFF3C4}, null, Shader.TileMode.CLAMP));
                    c.drawRoundRect(new RectF(paper.left + in, paper.top + in, paper.right - in, paper.bottom - in), r, r, p);
                    float in2 = in + w * 0.010f;
                    p.setStrokeWidth(Math.max(1.0f, w * 0.0018f));
                    c.drawRoundRect(new RectF(paper.left + in2, paper.top + in2, paper.right - in2, paper.bottom - in2), r, r, p);
                    p.setShader(null);
                    p.setStyle(Paint.Style.FILL);
                    p.setColor(blendRgb(0xFFE5B84B, v, 0.25f));
                    float ds = w * 0.014f;
                    float[][] pts = {
                            {paper.left + in2, paper.top + in2},
                            {paper.right - in2, paper.top + in2},
                            {paper.left + in2, paper.bottom - in2},
                            {paper.right - in2, paper.bottom - in2}
                    };
                    for (float[] pt : pts) {
                        Path dm = new Path();
                        dm.moveTo(pt[0], pt[1] - ds); dm.lineTo(pt[0] + ds, pt[1]);
                        dm.lineTo(pt[0], pt[1] + ds); dm.lineTo(pt[0] - ds, pt[1]); dm.close();
                        c.drawPath(dm, p);
                    }
                    break;
                }
                case "archival": {
                    // Deep blind-debossed museum letterpress plate impression around the off-white cotton-rag booklet
                    p.setStyle(Paint.Style.STROKE);
                    float in = w * 0.016f;
                    p.setStrokeWidth(Math.max(1.5f, w * 0.0030f));
                    p.setColor(Color.argb(66, 74, 78, 84));
                    c.drawRoundRect(new RectF(paper.left + in, paper.top + in, paper.right - in, paper.bottom - in), r * 0.5f, r * 0.5f, p);
                    p.setColor(Color.argb(155, 255, 255, 252));
                    c.drawRoundRect(new RectF(paper.left + in + 1.2f, paper.top + in + 1.2f, paper.right - in + 1.2f, paper.bottom - in + 1.2f), r * 0.5f, r * 0.5f, p);
                    break;
                }
                case "aluminium": {
                    // Brushed metallic anisotropic sheen + machined registration crosshairs + chamfered silver rim
                    java.util.Random rnd = new java.util.Random(3);
                    p.setStrokeWidth(1f);
                    for (float y = paper.top; y < paper.bottom; y += 3f) {
                        p.setColor(rnd.nextBoolean() ? Color.argb(14 + rnd.nextInt(10), 255, 255, 255) : Color.argb(9 + rnd.nextInt(8), 0, 0, 0));
                        c.drawLine(paper.left, y, paper.right, y, p);
                    }
                    p.setStyle(Paint.Style.STROKE);
                    p.setStrokeWidth(Math.max(1.8f, w * 0.0038f));
                    p.setShader(new LinearGradient(paper.left, paper.top, paper.right, paper.bottom,
                            new int[]{0xE0FFFFFF, UiKit.withAlpha(blendRgb(0xFFD6B88C, v, 0.35f), 205), 0x88334155}, null, Shader.TileMode.CLAMP));
                    c.drawRoundRect(paper, w * 0.006f, w * 0.006f, p);
                    break;
                }
                case "neon": {
                    // Holographic film-color + cyan corner L-brackets & luminous inner rim
                    p.setShader(new LinearGradient(paper.left, paper.top, paper.right, paper.bottom,
                            new int[]{UiKit.withAlpha(v, 42), Color.TRANSPARENT, Color.argb(38, 34, 211, 238)},
                            new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
                    c.drawRoundRect(paper, w * 0.014f, w * 0.014f, p);
                    p.setShader(null);
                    p.setStyle(Paint.Style.STROKE);
                    float in = w * 0.014f;
                    p.setStrokeWidth(Math.max(2.0f, w * 0.0042f));
                    p.setShader(new LinearGradient(paper.left, paper.top, paper.right, paper.bottom,
                            new int[]{UiKit.withAlpha(v, 235), 0xB88B5CF6, 0xE622D3EE}, null, Shader.TileMode.CLAMP));
                    c.drawRoundRect(new RectF(paper.left + in, paper.top + in, paper.right - in, paper.bottom - in), w * 0.012f, w * 0.012f, p);
                    break;
                }
                case "acrylic":
                default: {
                    // Frosted crystal refractive top-glare dome + film-color prismatic glass rim
                    p.setShader(new LinearGradient(paper.left, paper.top, paper.left, paper.top + paper.height() * 0.42f,
                            Color.argb(115, 255, 255, 255), Color.TRANSPARENT, Shader.TileMode.CLAMP));
                    c.drawRoundRect(paper, r, r, p);
                    p.setShader(null);
                    p.setStyle(Paint.Style.STROKE);
                    p.setStrokeWidth(Math.max(1.8f, w * 0.0038f));
                    p.setShader(new LinearGradient(paper.left, paper.top, paper.right, paper.bottom,
                            new int[]{0xDCFFFFFF, UiKit.withAlpha(v, 210), 0x997DD3FC}, null, Shader.TileMode.CLAMP));
                    c.drawRoundRect(paper, r, r, p);
                    break;
                }
            }
        }
    }

    private static int filmInkFromAccent(int accent) {
        if (accent == 0) return Color.argb(240, 18, 18, 22);
        float[] hsv = new float[3];
        Color.colorToHSV(accent, hsv);
        hsv[1] = Math.max(0.68f, hsv[1]);
        hsv[2] = Math.min(hsv[2], 0.48f);
        return Color.HSVToColor(242, hsv);
    }

    /** The poster's standout colour, darkened to a felt-tip shade that stays readable on pale paper. */
    private static int filmInk(Bitmap cover) {
        if (cover == null) return Color.argb(240, 18, 18, 22);
        int c = AppArtwork.sampleDistinctPosterColor(cover, 0, 0);
        float[] hsv = new float[3];
        Color.colorToHSV(c, hsv);
        hsv[1] = Math.max(0.68f, hsv[1]);
        hsv[2] = Math.min(hsv[2], 0.48f);
        return Color.HSVToColor(242, hsv);
    }

    @SuppressWarnings("deprecation")
    private static StaticLayout layout(String text, TextPaint paint, int width, float spacing) {
        String clean = text == null ? "" : java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFC);
        return new StaticLayout(clean, paint, Math.max(1, width), Layout.Alignment.ALIGN_NORMAL, spacing, 0f, false);
    }

    private static String initials(String name) {
        if (name == null || name.trim().isEmpty()) return "?";
        String clean = java.text.Normalizer.normalize(name.trim(), java.text.Normalizer.Form.NFC);
        String[] parts = clean.split("\\s+");
        Locale tr = new Locale("tr");
        if (parts.length == 1) {
            return parts[0].substring(0, Math.min(2, parts[0].length())).toUpperCase(tr);
        }
        return ("" + parts[0].charAt(0) + parts[parts.length - 1].charAt(0)).toUpperCase(tr);
    }

    /**
     * Multi-scale physical cotton-rag / vergé paper texture baked once onto the inner booklet:
     * organic pulp speckles, interlaced short cotton fibers, horizontal laid lines, vertical chain
     * lines, and gentle perimeter page-edge aging so the sheet feels genuinely printed & tactile.
     */
    private static void bakePaperFibers(Canvas c, RectF paper, Insert stock, int w) {
        Paint fp = new Paint(Paint.ANTI_ALIAS_FLAG);
        // 1. Archival vergé horizontal laid lines + faint vertical chain lines
        fp.setColor(stock.grain);
        fp.setStrokeWidth(Math.max(0.8f, UiKit.pxf(0.75f)));
        float lineStep = Math.max(4f, paper.height() / 115f);
        for (float ly = paper.top + lineStep; ly < paper.bottom; ly += lineStep) {
            c.drawLine(paper.left, ly, paper.right, ly, fp);
        }
        fp.setAlpha(Math.max(4, Color.alpha(stock.grain) / 2));
        float chainStep = paper.width() / 7f;
        for (float lx = paper.left + chainStep; lx < paper.right; lx += chainStep) {
            c.drawLine(lx, paper.top, lx, paper.bottom, fp);
        }

        // 2. Interlaced organic cotton/linen micro-fibers & mineral pulp flecks
        java.util.Random rnd = new java.util.Random(stock.kind.hashCode() ^ 0x51A7BEEF);
        int fiberCount = Math.min(340, Math.max(140, (int) (paper.width() * paper.height() / 1600f)));
        fp.setStrokeCap(Paint.Cap.ROUND);
        for (int i = 0; i < fiberCount; i++) {
            float fx = paper.left + rnd.nextFloat() * paper.width();
            float fy = paper.top + rnd.nextFloat() * paper.height();
            float len = Math.max(2f, w * (0.005f + rnd.nextFloat() * 0.011f));
            double ang = rnd.nextDouble() * Math.PI;
            float dx = (float) Math.cos(ang) * len;
            float dy = (float) Math.sin(ang) * len;
            fp.setStrokeWidth(Math.max(0.6f, w * 0.0014f));
            if (stock.dark) {
                fp.setColor(rnd.nextBoolean() ? Color.argb(14, 180, 210, 255) : Color.argb(18, 0, 0, 0));
            } else {
                fp.setColor(rnd.nextBoolean() ? Color.argb(18, 128, 104, 78) : Color.argb(26, 255, 252, 245));
            }
            c.drawLine(fx, fy, fx + dx, fy + dy, fp);
        }

        // 3. Soft warm paper perimeter deckle/aging tone
        fp.setStyle(Paint.Style.FILL);
        fp.setShader(new RadialGradient(paper.centerX(), paper.centerY(),
                Math.max(paper.width(), paper.height()) * 0.72f,
                new int[]{Color.TRANSPARENT, Color.TRANSPARENT,
                        stock.dark ? Color.argb(46, 0, 0, 0) : Color.argb(28, 92, 68, 42)},
                new float[]{0f, 0.68f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(paper, fp);
        fp.setShader(null);
    }

    /** Physical ink-on-paper rendering: letterpress valley catchlight + capillary bleed + matte offset ink. */
    private static void drawInk(Canvas c, StaticLayout l, float x, float y, TextPaint ink, boolean darkStock) {
        int origColor = ink.getColor();
        int origAlpha = ink.getAlpha();
        float shift = Math.max(0.65f, ink.getTextSize() * 0.018f);
        if (!darkStock) {
            // Subtle letterpress deboss highlight along the bottom-right rim of the pressed paper valley
            ink.setColor(Color.argb(72, 255, 252, 244));
            c.save();
            c.translate(x + shift * 0.7f, y + shift * 1.05f);
            l.draw(c);
            c.restore();
        }
        // Soft ink capillary absorption bleed into the fibers
        ink.setColor(origColor);
        ink.setAlpha(Math.min(origAlpha, 48));
        c.save();
        c.translate(x + shift, y + shift * 0.75f);
        l.draw(c);
        c.restore();

        // Main offset-printed ink body (slightly under 100% opacity so underlying paper tooth breathes through)
        ink.setAlpha(Math.min(origAlpha, darkStock ? 244 : 234));
        c.save();
        c.translate(x, y);
        l.draw(c);
        c.restore();
        ink.setColor(origColor);
        ink.setAlpha(origAlpha);
    }

    private static void drawInkLine(Canvas c, String text, float x, float y, TextPaint ink, boolean darkStock) {
        int origColor = ink.getColor();
        int origAlpha = ink.getAlpha();
        float shift = Math.max(0.6f, ink.getTextSize() * 0.018f);
        if (!darkStock) {
            ink.setColor(Color.argb(68, 255, 252, 244));
            c.drawText(text, x + shift * 0.7f, y + shift, ink);
        }
        ink.setColor(origColor);
        ink.setAlpha(Math.min(origAlpha, 46));
        c.drawText(text, x + shift, y + shift * 0.7f, ink);
        ink.setAlpha(Math.min(origAlpha, darkStock ? 244 : 234));
        c.drawText(text, x, y, ink);
        ink.setColor(origColor);
        ink.setAlpha(origAlpha);
    }

    public static String punchyOverview(String text) {
        if (text == null || text.trim().isEmpty()) return "";
        String clean = java.text.Normalizer.normalize(text.trim(), java.text.Normalizer.Form.NFC);

        // Remove any encyclopedic intro phrases like "Bu film ... anlatıyor"
        clean = clean.replaceAll("^(?i)(film[i]?[,]?|bu yapım[,]?)(\\s+)(anlatıyor|konu alıyor|işliyor)[:.]?\\s*", "");

        // Complete, grammatically closed premise sentences (1 or 2 sentences max, never cut mid-thought)
        int end1 = findSentenceEnd(clean, 0);
        if (end1 > 0) {
            String s1 = clean.substring(0, end1).trim();
            if (end1 >= 80 && end1 <= 280) {
                return s1;
            }
            if (end1 < 80) {
                int end2 = findSentenceEnd(clean, end1 + 1);
                if (end2 > end1 && end2 <= 280) {
                    return clean.substring(0, end2).trim();
                }
            }
            if (end1 <= 320) {
                return s1;
            }
        }

        // Clause break with semicolon or dash
        int clause = clean.indexOf("; ");
        if (clause > 50 && clause <= 260) {
            return clean.substring(0, clause).trim() + ".";
        }

        int firstSentence = end1 > 0 ? end1 : clean.length();
        if (firstSentence <= 280) {
            return clean.substring(0, firstSentence).trim();
        }

        for (int i = Math.min(clean.length() - 1, 260); i >= 60; i--) {
            char c = clean.charAt(i);
            if ((c == '.' || c == '!' || c == '?') && (i == clean.length() - 1 || Character.isWhitespace(clean.charAt(i + 1)))) {
                return clean.substring(0, i + 1).trim();
            }
        }
        // No sentence end within reach: stop at the last whole word, and say so.
        int cut = clean.lastIndexOf(' ', Math.min(clean.length() - 1, 240));
        return clean.substring(0, cut > 80 ? cut : Math.min(clean.length(), 240)).replaceAll("[,;:\\-–—\\s]+$", "") + "…";
    }

    /** End of the sentence starting at {@code from}; abbreviations ("Dr.", "M.Ö.", "J.", "1.") don't end one. */
    private static int findSentenceEnd(String s, int from) {
        for (int i = from; i < s.length(); i++) {
            char c = s.charAt(i);
            boolean last = i == s.length() - 1;
            if ((c == '.' || c == '!' || c == '?' || c == '…') && (last || Character.isWhitespace(s.charAt(i + 1)))) {
                if (last) return i + 1;
                if (c == '.' && isAbbreviation(s, i)) continue;
                return i + 1;
            }
        }
        return -1;
    }

    private static final java.util.Set<String> ABBREVIATIONS = new java.util.HashSet<>(java.util.Arrays.asList(
            "dr", "mr", "mrs", "ms", "st", "prof", "jr", "sr", "vs", "vb", "bkz", "yy", "örn", "no", "av", "op", "doç", "sn", "bay", "ltd"));

    private static boolean isAbbreviation(String s, int dot) {
        int start = dot;
        while (start > 0 && !Character.isWhitespace(s.charAt(start - 1))) start--;
        String word = s.substring(start, dot);
        if (word.isEmpty()) return false;
        if (word.length() == 1 && Character.isLetterOrDigit(word.charAt(0))) return true; // "J." or "2."
        if (word.contains(".")) return true;                                            // "M.Ö."
        if (word.matches("\\d+")) return true;                     // "19."
        // The next word starting lowercase means the sentence goes on.
        int n = dot + 1;
        while (n < s.length() && Character.isWhitespace(s.charAt(n))) n++;
        if (n < s.length() && Character.isLowerCase(s.charAt(n))) return true;
        return ABBREVIATIONS.contains(word.toLowerCase(new java.util.Locale("tr")));
    }

    static Bitmap bakeDisc(Context ctx, Bitmap art, String title, int size) {
        Bitmap out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);
        float r = size / 2f;
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);

        // Zone 0: Unprinted Exposed Outer Metallic Aluminum Rim (r * 0.960f .. r * 0.990f)
        Paint outerMetal = new Paint(Paint.ANTI_ALIAS_FLAG);
        outerMetal.setShader(new SweepGradient(r, r,
                new int[]{0xFFD8E0EA, 0xFF7B8798, 0xFFF8FAFC, 0xFF526074, 0xFFE2E8F0, 0xFF8A96A8, 0xFFD8E0EA}, null));
        c.drawCircle(r, r, r * 0.988f, outerMetal);

        // Zone 1 & 2: Matte-Satin UV Silkscreen Printed Label (from r * 0.378f to r * 0.962f)
        if (art != null) {
            BitmapShader bs = new BitmapShader(art, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            float s = Math.max(size / (float) art.getWidth(), size / (float) art.getHeight());
            Matrix mm = new Matrix();
            mm.setScale(s, s);
            mm.postTranslate((size - art.getWidth() * s) / 2f, (size - art.getHeight() * s) / 2f);
            bs.setLocalMatrix(mm);
            p.setShader(bs);
            c.drawCircle(r, r, r * 0.962f, p);
            // Subtle silkscreen ink tonal vignette (outer label edge & inner metallic step)
            p.setShader(new RadialGradient(r, r, r * 0.962f,
                    new int[]{Color.argb(52, 0, 0, 0), Color.TRANSPARENT, Color.argb(30, 0, 0, 0), Color.argb(145, 0, 0, 0)},
                    new float[]{0.36f, 0.56f, 0.86f, 1f}, Shader.TileMode.CLAMP));
            c.drawCircle(r, r, r * 0.962f, p);
            p.setShader(null);

            // Micro-screen halftone matte UV-ink grain over the printed label
            Paint inkGrain = new Paint(Paint.ANTI_ALIAS_FLAG);
            java.util.Random grnd = new java.util.Random(title != null ? title.hashCode() : 42);
            int speckles = Math.min(900, Math.max(260, size * 2));
            for (int i = 0; i < speckles; i++) {
                double ang = grnd.nextDouble() * Math.PI * 2.0;
                float rad = r * (0.40f + grnd.nextFloat() * 0.54f);
                inkGrain.setColor((i & 1) == 0 ? Color.argb(14, 255, 255, 255) : Color.argb(16, 0, 0, 0));
                c.drawCircle(r + (float) Math.cos(ang) * rad, r + (float) Math.sin(ang) * rad, Math.max(0.6f, size * 0.0014f), inkGrain);
            }
        }

        // Crisp thin silver metallic registration hairlines framing the silkscreen art
        Paint regLine = new Paint(Paint.ANTI_ALIAS_FLAG);
        regLine.setStyle(Paint.Style.STROKE);
        regLine.setStrokeWidth(Math.max(1f, size * 0.0026f));
        regLine.setColor(Color.argb(165, 236, 242, 250));
        c.drawCircle(r, r, r * 0.960f, regLine);
        c.drawCircle(r, r, r * 0.382f, regLine);

        // Perimeter copyright & legal micro-typography ring (authentic boutique Blu-ray/DVD pressing cue)
        Paint legalP = new Paint(Paint.ANTI_ALIAS_FLAG);
        legalP.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL));
        legalP.setTextSize(Math.max(5.8f, size * 0.0175f));
        legalP.setLetterSpacing(0.14f);
        legalP.setColor(Color.argb(175, 242, 246, 252));
        legalP.setTextAlign(Paint.Align.CENTER);
        Path legalArc = new Path();
        float legalR = r * 0.916f;
        legalArc.addArc(new RectF(r - legalR, r - legalR, r + legalR, r + legalR), 185, 350);
        c.drawTextOnPath("CINETV ARCHIVE EDITION  ·  ALL RIGHTS RESERVED  ·  4K MASTER DISC  ·  DOLBY AUDIO  ·  REGION ALL", legalArc, 0, 0, legalP);

        // Title along lower arc (clean crisp silkscreen ink with restrained shadow for legibility)
        Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG);
        tp.setTypeface(FontManager.getBold(ctx));
        tp.setColor(Color.argb(246, 252, 253, 255));
        tp.setShadowLayer(size * 0.009f, 0, size * 0.0025f, Color.argb(195, 0, 0, 0));
        tp.setTextAlign(Paint.Align.CENTER);
        tp.setLetterSpacing(0.13f);
        tp.setTextSize(size * 0.052f);
        Path arc = new Path();
        float ar = r * 0.78f;
        arc.addArc(new RectF(r - ar, r - ar, r + ar, r + ar), 158, -136);
        String t = title == null ? "" : title.toUpperCase(java.util.Locale.getDefault());
        if (t.length() > 32) t = t.substring(0, 31) + "…";
        c.drawTextOnPath(t, arc, 0, 0, tp);

        // Top arc branding: "CINETV · DVD VIDEO · ALL REGIONS"
        tp.setTextSize(size * 0.030f);
        tp.setColor(Color.argb(215, 248, 250, 255));
        Path top = new Path();
        top.addArc(new RectF(r - ar, r - ar, r + ar, r + ar), 208, 124);
        c.drawTextOnPath("CINETV  ·  DVD VIDEO  ·  COLLECTOR DISC", top, 0, size * 0.024f, tp);

        // Alptuğ Dağ signature stamp in upper ring
        Bitmap sig = Brand.tinted(ctx, Color.WHITE, Math.round(size * 0.145f));
        Bitmap shade = Brand.tinted(ctx, Color.argb(150, 0, 0, 0), Math.round(size * 0.145f));
        float sx = r - sig.getWidth() / 2f, sy = r - r * 0.54f - sig.getHeight() / 2f;
        c.drawBitmap(shade, sx + size * 0.0025f, sy + size * 0.004f, null);
        c.drawBitmap(sig, sx, sy, null);

        // Subtle matte-satin radial varnish sheen across the silkscreened face
        Paint silkSheen = new Paint(Paint.ANTI_ALIAS_FLAG);
        silkSheen.setShader(new SweepGradient(r, r,
                new int[]{Color.argb(22, 255, 255, 255), Color.TRANSPARENT, Color.argb(28, 255, 255, 255), Color.TRANSPARENT, Color.argb(22, 255, 255, 255)},
                new float[]{0f, 0.25f, 0.50f, 0.75f, 1f}));
        c.drawCircle(r, r, r * 0.960f, silkSheen);

        // Zone 3: Exposed Metallized Aluminum Mirror Lead-In Band (r * 0.318f .. r * 0.378f)
        Paint mirror = new Paint(Paint.ANTI_ALIAS_FLAG);
        mirror.setShader(new SweepGradient(r, r,
                new int[]{0xFFE6ECF4, 0xFF7E8C9E, 0xFFFFFFFF, 0xFF56657A, 0xFFDCE4EE, 0xFF8A97A8, 0xFFE6ECF4}, null));
        c.drawCircle(r, r, r * 0.378f, mirror);
        mirror.setShader(null);
        mirror.setStyle(Paint.Style.STROKE);
        mirror.setStrokeWidth(Math.max(1f, size * 0.0030f));
        mirror.setColor(Color.argb(160, 15, 23, 42));
        c.drawCircle(r, r, r * 0.378f, mirror);

        // Fine optical BCA laser barcode radial ticks etched into the metallic lead-in mirror band
        Paint bca = new Paint(Paint.ANTI_ALIAS_FLAG);
        bca.setStyle(Paint.Style.STROKE);
        bca.setStrokeWidth(Math.max(0.8f, size * 0.0022f));
        java.util.Random bcaRnd = new java.util.Random(0xC1AE70);
        for (int i = 0; i < 42; i++) {
            double ang = (Math.PI * 2.0 * i) / 42.0;
            if (bcaRnd.nextInt(3) == 0) continue;
            bca.setColor(bcaRnd.nextBoolean() ? Color.argb(95, 15, 23, 42) : Color.argb(85, 255, 255, 255));
            c.drawLine(
                    r + (float) Math.cos(ang) * (r * 0.328f), r + (float) Math.sin(ang) * (r * 0.328f),
                    r + (float) Math.cos(ang) * (r * 0.366f), r + (float) Math.sin(ang) * (r * 0.366f),
                    bca);
        }

        // Laser IFPI matrix code etched along lead-in mirror track
        Paint matrixP = new Paint(Paint.ANTI_ALIAS_FLAG);
        matrixP.setTypeface(android.graphics.Typeface.MONOSPACE);
        matrixP.setTextSize(Math.max(5.5f, size * 0.0155f));
        matrixP.setColor(Color.argb(145, 255, 255, 255));
        matrixP.setTextAlign(Paint.Align.CENTER);
        Path matrixArc = new Path();
        float mar = r * 0.348f;
        matrixArc.addArc(new RectF(r - mar, r - mar, r + mar, r + mar), 180, -360);
        c.drawTextOnPath("IFPI L011 · CINETV MASTER DISC · 443706-01 · DVD-9", matrixArc, 0, 0, matrixP);

        // Zone 4: Translucent Refractive Polycarbonate Clamping Hub (from r * 0.145f to r * 0.318f)
        // Clear out center first so the tray's 12-petal rosette peeks naturally through clear polycarbonate
        Paint clearHub = new Paint(Paint.ANTI_ALIAS_FLAG);
        clearHub.setXfermode(new android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.CLEAR));
        c.drawCircle(r, r, r * 0.318f, clearHub);

        Paint polyFill = new Paint(Paint.ANTI_ALIAS_FLAG);
        polyFill.setStyle(Paint.Style.FILL);
        polyFill.setShader(new SweepGradient(r, r,
                new int[]{
                        Color.argb(82, 228, 240, 255),
                        Color.argb(38, 152, 174, 200),
                        Color.argb(102, 248, 252, 255),
                        Color.argb(44, 134, 156, 182),
                        Color.argb(82, 228, 240, 255)
                }, null));
        c.drawCircle(r, r, r * 0.318f, polyFill);
        polyFill.setShader(null);

        // Molded clear plastic concentric clamping rings & stamper groove
        Paint plastic = new Paint(Paint.ANTI_ALIAS_FLAG);
        plastic.setStyle(Paint.Style.STROKE);
        plastic.setStrokeWidth(Math.max(1f, size * 0.0032f));
        plastic.setColor(Color.argb(128, 255, 255, 255));
        c.drawCircle(r, r, r * 0.314f, plastic);
        plastic.setColor(Color.argb(85, 0, 0, 0));
        c.drawCircle(r, r, r * 0.285f, plastic);

        // Raised 3D molded stacking ring at r * 0.242f (top specular catchlight, bottom shadow)
        plastic.setStrokeWidth(Math.max(1.6f, size * 0.0055f));
        plastic.setColor(Color.argb(150, 255, 255, 255));
        c.drawArc(new RectF(r - r * 0.242f, r - r * 0.242f, r + r * 0.242f, r + r * 0.242f), 190, 160, false, plastic);
        plastic.setColor(Color.argb(105, 0, 0, 0));
        c.drawArc(new RectF(r - r * 0.242f, r - r * 0.242f, r + r * 0.242f, r + r * 0.242f), 10, 160, false, plastic);

        // Inner clamping collar bevel at r * 0.195f
        plastic.setStrokeWidth(Math.max(1f, size * 0.0028f));
        plastic.setColor(Color.argb(105, 255, 255, 255));
        c.drawCircle(r, r, r * 0.195f, plastic);

        // Zone 5: Center Spindle Hole (15mm standard, r * 0.145f) where the tray's PUSH rosette pokes through
        c.drawCircle(r, r, r * 0.145f, clearHub);

        // High-gloss beveled inner spindle rim catching directional point specular highlight
        Paint innerBevel = new Paint(Paint.ANTI_ALIAS_FLAG);
        innerBevel.setStyle(Paint.Style.STROKE);
        innerBevel.setStrokeWidth(Math.max(1.6f, size * 0.0048f));
        innerBevel.setShader(new SweepGradient(r, r,
                new int[]{0xFFFFFFFF, 0x45FFFFFF, 0xB8000000, 0x98FFFFFF, 0xFFFFFFFF}, null));
        c.drawCircle(r, r, r * 0.147f, innerBevel);

        // Outer 1.2mm clear polycarbonate beveled edge refraction rim
        Paint outerRim = new Paint(Paint.ANTI_ALIAS_FLAG);
        outerRim.setStyle(Paint.Style.STROKE);
        outerRim.setStrokeWidth(Math.max(1.8f, size * 0.0070f));
        outerRim.setShader(new SweepGradient(r, r,
                new int[]{0xFFF8FAFC, 0xFF64748B, 0xFFFFFFFF, 0xFF334155, 0xFFF8FAFC}, null));
        c.drawCircle(r, r, r - size * 0.004f, outerRim);

        return out;
    }

    /** Deterministic 3-digit collector edition number (100..998) for the printed archival booklet. */
    public static int computeEditionNumber(String title, int year) {
        int h = (title != null ? title.hashCode() : 17) ^ (year * 31);
        return Math.floorMod(h, 899) + 100;
    }

    /**
     * Physically calibrated opacity for optical disc specular layers:
     * printed silkscreen top labels stay subtle/matte-satin, while exposed metallic mirror rings
     * exhibit vivid prismatic diffraction.
     */
    public static int computeDiscDiffractionAlpha(boolean spinning, boolean mirrorRing) {
        if (mirrorRing) return spinning ? 215 : 155;
        return spinning ? 72 : 42;
    }

    /** Angle (radians) of the i-th radial cantilever petal around the 12-petal PUSH hub rosette. */
    public static float computeHubPetalAngleRad(int index, int totalPetals) {
        int count = Math.max(1, totalPetals);
        return (float) (((Math.PI * 2.0 * index) + Math.PI) / count);
    }

    private static int blendRgb(int c1, int c2, float t) {
        float k = clamp(t);
        int r1 = (c1 >> 16) & 0xFF, g1 = (c1 >> 8) & 0xFF, b1 = c1 & 0xFF;
        int r2 = (c2 >> 16) & 0xFF, g2 = (c2 >> 8) & 0xFF, b2 = c2 & 0xFF;
        int rr = Math.round(r1 + (r2 - r1) * k);
        int gg = Math.round(g1 + (g2 - g1) * k);
        int bb = Math.round(b1 + (b2 - b1) * k);
        return Color.argb(255, rr, gg, bb);
    }

    private static float clamp(float v) {
        return v < 0 ? 0 : (v > 1 ? 1 : v);
    }

    private static float ease(float x) {
        return 1f - (1f - x) * (1f - x) * (1f - x);
    }

    private static float easeIn(float x) {
        return x * x * x;
    }

    private static float easeInOut(float x) {
        return x < 0.5f ? 4 * x * x * x : 1 - (float) Math.pow(-2 * x + 2, 3) / 2;
    }

    /** C2-continuous quintic smoothstep: zero velocity and zero acceleration at both endpoints. */
    private static float quinticInOut(float x) {
        return x * x * x * (x * (x * 6f - 15f) + 10f);
    }
}
