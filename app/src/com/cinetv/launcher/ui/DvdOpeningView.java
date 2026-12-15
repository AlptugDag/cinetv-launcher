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
    private Bitmap inner, disc;
    private RectF from;
    private int accent;
    /** Step 1 clock (ms) and step 2 clock (ms, -1 until the second OK). */
    private long t, play = -1;
    private boolean launched;
    private ValueAnimator anim;
    private Callback callback;
    private float spin;
    private Shader roomGlow, discGlow, sheen, trayShade;
    private float discGlowR;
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
    private float cachedDiscGleamD = -1f;
    private final TextPaint trailerMarkerPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Paint trailerUnderlinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path trailerUnderlinePath = new Path();
    private final RectF spineCapRect = new RectF();
    private final RectF trayScRect = new RectF();
    private float cachedSpineSx = -1f, cachedSpineSw = -1f, cachedSpineOpen = -1f;
    private String cachedSpineTheme = "";
    private Shader cachedSpineAoShader, cachedSpineBodyShader;
    private float cachedTrayL = -1f, cachedTrayW = -1f, cachedTrayOpenQ = -1f;
    private Shader cachedTrayShadowShader;
    private float cachedScL = -1f, cachedScT = -1f, cachedScR = -1f, cachedScB = -1f;
    private Shader cachedScGlassShader;

    public void setTrailerSlot(TrailerSlot s) {
        slot = s;
    }

    /** Hides the shelf's original DvdCaseView while the 3D opening animation is active so there is no double image. */
    public void setSourceView(View v) {
        if (sourceView != null && sourceView != v) {
            sourceView.setAlpha(1f);
        }
        sourceView = v;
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
        trailerMarkerPaint.setShadowLayer(UiKit.pxf(3), 0, UiKit.pxf(1.5f), Color.argb(160, 0, 0, 0));
        trailerUnderlinePaint.setColor(Color.argb(190, 255, 255, 255));
        trailerUnderlinePaint.setStrokeCap(Paint.Cap.ROUND);
        trailerUnderlinePaint.setStyle(Paint.Style.STROKE);
    }

    public boolean isPlaying() {
        return getVisibility() == VISIBLE;
    }

    /** Size of the inner insert texture for the current screen (bake it with {@link #bakeInner}). */
    public int innerWidth() {
        if (caseW > 0) return caseW;
        int w = getWidth() > 0 ? getWidth() : 1920;
        int h = getHeight() > 0 ? getHeight() : 1080;
        if (landscape) {
            float tw = Math.min((w * 0.88f) / 2f, (h * 0.55f) / DvdCase.ASPECT);
            return Math.max(2, Math.round(tw));
        } else {
            float tw = Math.min((w * 0.88f) / 2f, (h * 0.68f) * DvdCase.ASPECT);
            return Math.max(2, Math.round(tw));
        }
    }

    public int innerHeight() {
        if (caseH > 0) return caseH;
        int w = getWidth() > 0 ? getWidth() : 1920;
        int h = getHeight() > 0 ? getHeight() : 1080;
        if (landscape) {
            float tw = Math.min((w * 0.88f) / 2f, (h * 0.55f) / DvdCase.ASPECT);
            return Math.max(2, Math.round(tw * DvdCase.ASPECT));
        } else {
            float tw = Math.min((w * 0.88f) / 2f, (h * 0.68f) * DvdCase.ASPECT);
            return Math.max(2, Math.round(tw / DvdCase.ASPECT));
        }
    }

    /**
     * {@code fromScreen} is the case's rectangle on screen, so the flight starts exactly where it was.
     * With {@code autoPlayAfterMs} > 0 the disc comes out by itself after the case has opened.
     */
    public void play(DvdCase dvd, Movie movie, RectF fromScreen, long autoPlayAfterMs, Callback cb) {
        if (getHeight() == 0) {
            cb.onLaunch();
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
            coverL = Bitmap.createBitmap(dvd.cover, 0, 0, dvd.cover.getWidth(), dvd.cover.getHeight(), rot, true);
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
        inner = bakeInner(getContext(), caseW, caseH, dvd.cover, still, movie, accent);
        int discSize = Math.round(Math.min(caseW, caseH) * 0.88f);
        disc = bakeDisc(getContext(), dvd.cover, movie.coverTitle(), discSize);
        roomGlow = new RadialGradient(w / 2f, h / 2f, h * 0.75f,
                new int[]{UiKit.withAlpha(accent, 90), UiKit.withAlpha(accent, 24), Color.TRANSPARENT},
                new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP);
        discGlowR = discSize * 1.06f * 0.62f;
        discGlow = new RadialGradient(0, 0, discGlowR, new int[]{UiKit.withAlpha(accent, 120), Color.TRANSPARENT}, null, Shader.TileMode.CLAMP);
        // Photorealistic anisotropic diffraction grating: two opposing rainbow wedges (hourglass/bowtie pattern)
        sheen = new SweepGradient(0, 0,
                new int[]{
                        0x00FFFFFF, 0x55FF3B30, 0x60FF9500, 0x60FFCC00, 0x6034C759, 0x60007AFF, 0x55AF52DE, 0x00FFFFFF,
                        0x00FFFFFF, 0x55FF3B30, 0x60FF9500, 0x60FFCC00, 0x6034C759, 0x60007AFF, 0x55AF52DE, 0x00FFFFFF
                },
                new float[]{
                        0f, 0.05f, 0.10f, 0.16f, 0.22f, 0.28f, 0.35f, 0.42f,
                        0.50f, 0.55f, 0.60f, 0.66f, 0.72f, 0.78f, 0.85f, 0.92f
                });
        trayShade = trayShade();
        trayArt = bakeTray(caseW, caseH);
        launched = false;
        t = 0;
        play = -1;
        spin = 0;
        removeCallbacks(autoPlay);
        if (sourceView != null) sourceView.setAlpha(0f);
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
            }
        });
        anim.start();
        if (autoPlayAfterMs > 0) postDelayed(autoPlay, OPEN_END + autoPlayAfterMs);
    }

    /** The synopsis arrived (and maybe a backdrop): the note appears inside the open cover. */
    /** True while this film's case is the one open. */
    public boolean isShowing(Movie m) {
        return m != null && m == movie && getVisibility() == VISIBLE;
    }

    public void setInner(Bitmap baked) {
        if (baked == null || getVisibility() != VISIBLE) return;
        if (caseW > 0 && caseH > 0 && (baked.getWidth() != caseW || baked.getHeight() != caseH) && dvd != null) {
            inner = bakeInner(getContext(), caseW, caseH, dvd.cover, null, movie, accent);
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
        trayShade = trayShade();
        trayArt = bakeTray(caseW, caseH);
        int discSize = Math.round(Math.min(caseW, caseH) * 0.88f);
        disc = bakeDisc(getContext(), dvd.cover, movie != null ? movie.coverTitle() : "", discSize);
        discGlowR = discSize * 1.06f * 0.62f;
        discGlow = new RadialGradient(0, 0, discGlowR, new int[]{UiKit.withAlpha(accent, 120), Color.TRANSPARENT}, null, Shader.TileMode.CLAMP);
        inner = bakeInner(getContext(), caseW, caseH, dvd.cover, null, movie, accent);
        invalidate();
    }

    /** Step 2: the disc lifts, spins up and comes towards the viewer; the film starts. */
    private void startPlay() {
        if (play >= 0 || dvd == null) return;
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
        com.cinetv.launcher.device.SystemAudio.play(getContext(), com.cinetv.launcher.device.SystemAudio.Sfx.POP);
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
        if (slot != null) slot.hide();
        if (anim != null) anim.cancel();
        removeCallbacks(autoPlay);
        if (sourceView != null) {
            sourceView.setAlpha(1f);
            sourceView = null;
        }
        setLayerType(LAYER_TYPE_NONE, null);
        setVisibility(INVISIBLE);
        inner = null;
        disc = null;
        trayArt = null;
        blackout = false;
    }

    private boolean closing;
    private final android.graphics.Path trayClip = new android.graphics.Path();
    private final RectF trayDst = new RectF();
    private final Paint stillPaint = new Paint(Paint.FILTER_BITMAP_FLAG);

    /** Back: the opening played backwards along one continuous quintic curve, then the case is on the shelf again. */
    private void close() {
        if (closing) return;
        if (play >= 0 || launched || t <= 0) {
            dismiss();
            if (callback != null && !launched) callback.onCancelled();
            return;
        }
        closing = true;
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
                dismiss();
                if (callback != null && !launched) callback.onCancelled();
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
        float roomDim = quinticInOut(clamp(t / 680f));
        float rise = play < 0 ? 0f : quinticInOut(clamp(play / 260f));
        float approach = play < 0 ? 0f : quinticInOut(clamp((play - 180) / 950f));

        // Room dims smoothly, and the film's colour glows behind the case (the CineTV bloom, full screen).
        canvas.drawColor(Color.argb((int) (215 * roomDim), 3, 3, 6));
        if (roomDim > 0) {
            fill.setShader(roomGlow);
            fill.setAlpha((int) (255 * roomDim));
            canvas.drawRect(0, 0, w, h, fill);
            fill.setShader(null);
            fill.setAlpha(255);
        }

        float caseH = this.caseH, caseW = this.caseW;
        // Single smooth horizontal trajectory from shelf center to open-centered position
        float tx = w / 2f + caseW / 2f * open;
        float cx = from.centerX() + (w / 2f - from.centerX()) * fly + (tx - w / 2f);
        float arcLiftY = -UiKit.pxf(16) * (float) Math.sin(fly * Math.PI);
        float cy = from.centerY() + (h / 2f - from.centerY()) * fly + arcLiftY;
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
            }
            if (open > 0.004f) {
                float spineW = cw * 0.054f * open;
                // Soft ambient drop shadow under both leaves and central spine of the open case for realistic 3D presence
                caseShadowPaint.setColor(Color.argb((int) (135 * open * (caseAlpha / 255f)), 0, 0, 0));
                caseShadowRect.set(left - spineW - cw * open * 0.96f, top + ch * 0.038f, left + cw + cw * 0.015f, top + ch + ch * 0.055f);
                canvas.drawRoundRect(caseShadowRect, cw * 0.04f, cw * 0.04f, caseShadowPaint);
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
            final RectF screen = trayScreen(left, top, cw, ch);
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
        float ph = UiKit.pxf(54), pw = tw + UiKit.pxf(60);
        r.set(w / 2f - pw / 2f, h - UiKit.pxf(64) + slideY, w / 2f + pw / 2f, h - UiKit.pxf(64) + ph + slideY);
        fill.setColor(Color.argb(Math.round(140 * alpha), 16, 16, 24));
        c.drawRoundRect(r, ph / 2f, ph / 2f, fill);
        fill.setStyle(Paint.Style.STROKE);
        fill.setStrokeWidth(Math.max(1f, UiKit.pxf(1.5f)));
        fill.setColor(Color.argb(Math.round(70 * alpha), 255, 255, 255));
        c.drawRoundRect(r, ph / 2f, ph / 2f, fill);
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

    /** The tray in the room's own colours (walnut in the closet, velvet in the cinema, blue glass, aluminium...). */
    private Shader trayShade() {
        Insert stock = Insert.of(com.cinetv.launcher.service.ThemeManager.current(getContext()).id);
        return new LinearGradient(0, 0, caseW, caseH, stock.trayTop, stock.trayBottom, Shader.TileMode.CLAMP);
    }

    /** The tray of this room, baked once per opening: its lining (felt, velvet, wood, brushed metal, frosted acrylic, neon). */
    private Bitmap trayArt;

    private Bitmap bakeTray(int w, int h) {
        if (w <= 2 || h <= 2) return null;
        Insert stock = Insert.of(com.cinetv.launcher.service.ThemeManager.current(getContext()).id);
        Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        RectF all = new RectF(0, 0, w, h);
        float rad = w * 0.032f;

        // 1. Outer Injection-Molded Polypropylene Case Shell Wall
        p.setColor(stock.shell);
        c.drawRoundRect(all, rad, rad, p);

        // Outer shell 3D top-left bevel catchlight & bottom-right rim shade
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1.5f, w * 0.005f));
        p.setShader(new LinearGradient(0, 0, w, h,
                new int[]{Color.argb(95, 255, 255, 255), Color.argb(25, 255, 255, 255), Color.argb(140, 0, 0, 0)},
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
        p.setColor(Color.argb(175, 0, 0, 0));
        c.drawRoundRect(new RectF(deck.left - 2f, deck.top - 2f, deck.right + 2.5f, deck.bottom + 2.5f), deckRad, deckRad, p);

        // Tray base gradient & theme lining clipped to deck
        p.setShader(new LinearGradient(deck.left, deck.top, deck.right, deck.bottom, stock.trayTop, stock.trayBottom, Shader.TileMode.CLAMP));
        c.drawRoundRect(deck, deckRad, deckRad, p);
        p.setShader(null);
        int keep = c.save();
        android.graphics.Path clip = new android.graphics.Path();
        clip.addRoundRect(deck, deckRad, deckRad, android.graphics.Path.Direction.CW);
        c.clipPath(clip);
        stock.lining(c, w, h);
        c.restoreToCount(keep);

        // Molded dust-seal ridge along top, right, and bottom shell walls
        Paint ridgeP = new Paint(Paint.ANTI_ALIAS_FLAG);
        ridgeP.setStyle(Paint.Style.STROKE);
        ridgeP.setStrokeWidth(Math.max(1f, w * 0.0032f));
        ridgeP.setColor(Color.argb(110, 0, 0, 0));
        c.drawRoundRect(deck, deckRad, deckRad, ridgeP);
        ridgeP.setStrokeWidth(Math.max(1f, w * 0.0022f));
        ridgeP.setColor(Color.argb(55, 255, 255, 255));
        c.drawRoundRect(new RectF(deck.left * 0.5f, deck.top * 0.5f, w - wallR * 0.48f, h - deck.top * 0.5f), rad * 0.85f, rad * 0.85f, ridgeP);

        // Right-edge sculpted thumb-release indent recess & dual snap-lock latch clasps
        bakeOuterEdgeLatches(c, w, h, true);

        if (!landscape) {
            bakePhysicalTray(c, stock, w, h, deck);
        } else {
            bakePhysicalLandscapeTray(c, stock, w, h, deck);
        }
        return out;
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

    private static void bakePhysicalLandscapeTray(Canvas c, Insert stock, int w, int h, RectF deck) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        // 1. Subtle recessed circular DVD tray well & center hub ghost under the widescreen module
        float gcx = deck.centerX(), gcy = deck.centerY();
        float gRad = Math.min(deck.width(), deck.height()) * 0.46f;
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1.5f, w * 0.004f));
        p.setColor(Color.argb(55, 0, 0, 0));
        c.drawCircle(gcx, gcy, gRad, p);
        p.setColor(Color.argb(24, 255, 255, 255));
        c.drawCircle(gcx, gcy, gRad + 1.5f, p);

        // Corner mold relief pockets & ejector pin marks on the tray deck
        bakeCornerMoldPockets(c, deck, w, h);

        RectF sc = trayScreen(0, 0, w, h);
        float corner = w * 0.012f;

        // 2. Multi-stepped chamfered collector's bezel housing around the 16:9 trailer screen
        RectF outerFrame = new RectF(sc.left - w * 0.026f, sc.top - h * 0.036f, sc.right + w * 0.026f, sc.bottom + h * 0.072f);
        RectF bezel = new RectF(sc.left - w * 0.017f, sc.top - h * 0.024f, sc.right + w * 0.017f, sc.bottom + h * 0.058f);

        // Outer recess drop shadow
        p.setStyle(Paint.Style.FILL);
        p.setColor(Color.argb(150, 0, 0, 0));
        c.drawRoundRect(new RectF(outerFrame.left - 2f, outerFrame.top - 1.5f, outerFrame.right + 3f, outerFrame.bottom + 3.5f), corner * 1.9f, corner * 1.9f, p);

        // Outer stepped flange
        p.setShader(new LinearGradient(outerFrame.left, outerFrame.top, outerFrame.right, outerFrame.bottom,
                new int[]{0xFF343642, 0xFF1D1E26, 0xFF101116}, new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
        c.drawRoundRect(outerFrame, corner * 1.8f, corner * 1.8f, p);
        p.setShader(null);

        // Inner sloped bezel
        p.setShader(new LinearGradient(bezel.left, bezel.top, bezel.right, bezel.bottom,
                new int[]{0xFF262832, 0xFF16171E, 0xFF0A0B0F}, new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP));
        c.drawRoundRect(bezel, corner * 1.4f, corner * 1.4f, p);
        p.setShader(null);

        // Mitered 45-degree corner bevel seams joining outerFrame and inner bezel
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1f, w * 0.002f));
        p.setColor(Color.argb(75, 0, 0, 0));
        c.drawLine(outerFrame.left + corner * 0.5f, outerFrame.top + corner * 0.5f, sc.left, sc.top, p);
        c.drawLine(outerFrame.right - corner * 0.5f, outerFrame.top + corner * 0.5f, sc.right, sc.top, p);
        c.drawLine(outerFrame.left + corner * 0.5f, outerFrame.bottom - corner * 0.5f, bezel.left + corner * 0.5f, bezel.bottom - corner * 0.5f, p);
        c.drawLine(outerFrame.right - corner * 0.5f, outerFrame.bottom - corner * 0.5f, bezel.right - corner * 0.5f, bezel.bottom - corner * 0.5f, p);

        // Specular bevel highlights on outer & inner housing
        p.setStrokeWidth(Math.max(1f, w * 0.0026f));
        p.setColor(Color.argb(70, 255, 255, 255));
        c.drawRoundRect(outerFrame, corner * 1.8f, corner * 1.8f, p);
        p.setColor(Color.argb(40, 255, 255, 255));
        c.drawRoundRect(bezel, corner * 1.4f, corner * 1.4f, p);

        // Deep inset optical screen cavity trench
        p.setStyle(Paint.Style.FILL);
        p.setColor(Color.argb(210, 0, 0, 0));
        c.drawRoundRect(new RectF(sc.left - 3.5f, sc.top - 3.5f, sc.right + 3.5f, sc.bottom + 3.5f), corner * 1.1f, corner * 1.1f, p);

        // Screen bed recess
        p.setColor(Color.parseColor("#040406"));
        c.drawRoundRect(sc, corner, corner, p);

        // 3. 4 Precision Torx/Hex recessed fasteners at the outer housing corners
        Paint screwP = new Paint(Paint.ANTI_ALIAS_FLAG);
        float[] screwXs = {outerFrame.left + w * 0.012f, outerFrame.right - w * 0.012f, outerFrame.left + w * 0.012f, outerFrame.right - w * 0.012f};
        float[] screwYs = {outerFrame.top + h * 0.018f, outerFrame.top + h * 0.018f, outerFrame.bottom - h * 0.018f, outerFrame.bottom - h * 0.018f};
        float sRad = Math.max(2.8f, w * 0.0075f);
        for (int i = 0; i < 4; i++) {
            screwP.setStyle(Paint.Style.FILL);
            screwP.setColor(Color.argb(170, 5, 5, 8));
            c.drawCircle(screwXs[i], screwYs[i], sRad, screwP);
            screwP.setShader(new LinearGradient(screwXs[i] - sRad, screwYs[i] - sRad, screwXs[i] + sRad, screwYs[i] + sRad,
                    0xFFB0B8C8, 0xFF282C36, Shader.TileMode.CLAMP));
            c.drawCircle(screwXs[i], screwYs[i], sRad * 0.76f, screwP);
            screwP.setShader(null);
            screwP.setColor(Color.argb(210, 15, 16, 22));
            c.drawCircle(screwXs[i], screwYs[i], sRad * 0.40f, screwP);
        }

        // 4. Sub-bezel acoustic micro-grille & technical specification strip
        RectF specBar = new RectF(sc.left + w * 0.014f, sc.bottom + h * 0.012f, sc.right - w * 0.014f, sc.bottom + h * 0.048f);
        p.setStyle(Paint.Style.FILL);
        p.setColor(Color.argb(205, 8, 9, 13));
        c.drawRoundRect(specBar, corner * 0.6f, corner * 0.6f, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(0.8f, w * 0.0018f));
        p.setColor(Color.argb(42, 255, 255, 255));
        c.drawRoundRect(specBar, corner * 0.6f, corner * 0.6f, p);

        // Micro-perforated acoustic speaker grille on left side of specBar
        p.setStyle(Paint.Style.FILL);
        p.setColor(Color.argb(190, 2, 2, 4));
        float gStartX = specBar.left + w * 0.014f;
        float gStep = Math.max(2.5f, w * 0.0055f);
        for (int gx = 0; gx < 9; gx++) {
            for (int gy = -1; gy <= 1; gy++) {
                c.drawCircle(gStartX + gx * gStep, specBar.centerY() + gy * (specBar.height() * 0.24f), Math.max(0.9f, w * 0.0016f), p);
            }
        }

        // Technical specs typography
        p.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
        p.setTextSize(Math.max(7f, h * 0.021f));
        p.setColor(Color.argb(155, 210, 220, 235));
        p.setLetterSpacing(0.08f);
        Paint.FontMetrics fm = p.getFontMetrics();
        float ty = specBar.centerY() - (fm.ascent + fm.descent) / 2f;
        c.drawText("16:9 ANAMORPHIC WIDESCREEN  ·  MASTER PREVIEW BAY  ·  24 FPS", gStartX + 10 * gStep, ty, p);

        // Optical LED indicator dot with glass lens glint
        float ledX = specBar.right - w * 0.018f;
        float ledY = specBar.centerY();
        p.setColor(Color.argb(90, 56, 189, 248));
        c.drawCircle(ledX, ledY, Math.max(3.4f, w * 0.0095f), p);
        p.setColor(Color.parseColor("#38BDF8"));
        c.drawCircle(ledX, ledY, Math.max(1.9f, w * 0.0052f), p);
        p.setColor(Color.argb(210, 255, 255, 255));
        c.drawCircle(ledX - 0.8f, ledY - 0.8f, Math.max(0.8f, w * 0.002f), p);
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

    private static void bakePhysicalTray(Canvas c, Insert stock, int w, int h, RectF deck) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        float cx = w * 0.5f;
        float cy = h * 0.5f;
        float discRadius = Math.min(w, h) * 0.446f;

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
        p.setColor(Color.argb(40, 255, 255, 255));
        c.drawRoundRect(topChan, chanH * 0.5f, chanH * 0.5f, p);
        c.drawRoundRect(botChan, chanH * 0.5f, chanH * 0.5f, p);

        // 2. Raised Outer Containment Ridge around the 120mm Disc Well (visible outside the seated DVD)
        float outerRidgeR = discRadius + w * 0.018f;
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(2.5f, w * 0.014f));
        p.setShader(new SweepGradient(cx, cy,
                new int[]{0x44FFFFFF, 0x18FFFFFF, 0xAA000000, 0x55000000, 0x58FFFFFF, 0x44FFFFFF},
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

        // 6. Hyper-Realistic 12-Petal Split-Collet "PUSH" Rosette Hub
        // Outer raised clamping platform ring (supports the DVD's polycarbonate clamping zone)
        float platformR = w * 0.122f;
        p.setStyle(Paint.Style.FILL);
        p.setShader(new RadialGradient(cx - platformR * 0.15f, cy - platformR * 0.15f, platformR * 1.2f,
                new int[]{stock.hubTeeth, stock.hubBase, 0xFF09090D},
                new float[]{0f, 0.72f, 1f}, Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, platformR, p);
        p.setShader(null);

        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1.2f, w * 0.0035f));
        p.setColor(Color.argb(140, 0, 0, 0));
        c.drawCircle(cx, cy, platformR, p);
        p.setColor(Color.argb(55, 255, 255, 255));
        c.drawCircle(cx, cy, platformR - w * 0.004f, p);

        // Deep annular spring-flex moat around the 12-petal collet rosette
        float moatOuterR = w * 0.098f;
        float rosetteR = w * 0.086f;
        p.setStyle(Paint.Style.FILL);
        p.setColor(Color.argb(215, 4, 4, 7));
        c.drawCircle(cx, cy, moatOuterR, p);

        // Rosette body with 3D conical lighting
        p.setShader(new RadialGradient(cx - rosetteR * 0.2f, cy - rosetteR * 0.2f, rosetteR * 1.15f,
                new int[]{stock.hubTeeth, stock.hubBase, 0xFF101016},
                new float[]{0f, 0.68f, 1f}, Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, rosetteR, p);
        p.setShader(null);

        // 12 radial expansion slots slicing the collet into 12 spring petals + raised retaining lip teeth
        int petals = 12;
        Paint slotP = new Paint(Paint.ANTI_ALIAS_FLAG);
        slotP.setColor(Color.argb(235, 4, 4, 7));
        slotP.setStrokeWidth(Math.max(1.6f, w * 0.0052f));
        slotP.setStrokeCap(Paint.Cap.BUTT);

        Paint toothP = new Paint(Paint.ANTI_ALIAS_FLAG);
        toothP.setStyle(Paint.Style.FILL);

        for (int i = 0; i < petals; i++) {
            // Radial slot cut between petals
            double slotAng = (Math.PI * 2.0 * i) / petals;
            float scos = (float) Math.cos(slotAng);
            float ssin = (float) Math.sin(slotAng);
            c.drawLine(cx + scos * (w * 0.036f), cy + ssin * (w * 0.036f),
                    cx + scos * (moatOuterR * 0.98f), cy + ssin * (moatOuterR * 0.98f), slotP);

            // Raised retaining tooth on the center of each petal
            double petalAng = slotAng + (Math.PI / petals);
            float pcos = (float) Math.cos(petalAng);
            float psin = (float) Math.sin(petalAng);
            float tx = cx + pcos * (w * 0.068f);
            float ty = cy + psin * (w * 0.068f);
            float tr = Math.max(2f, w * 0.0105f);
            toothP.setColor(Color.argb(160, 0, 0, 0));
            c.drawCircle(tx + 0.6f, ty + 0.8f, tr, toothP);
            toothP.setColor(stock.hubTeeth);
            c.drawCircle(tx, ty, tr * 0.88f, toothP);
            toothP.setColor(Color.argb(120, 255, 255, 255));
            c.drawCircle(tx - 0.5f, ty - 0.5f, tr * 0.42f, toothP);
        }

        // Central recessed "PUSH" button cap with 3D concave thumb dimple
        float pushR = w * 0.042f;
        p.setStyle(Paint.Style.FILL);
        p.setColor(Color.argb(230, 4, 4, 7));
        c.drawCircle(cx, cy, pushR + w * 0.004f, p);

        p.setShader(new RadialGradient(cx + pushR * 0.22f, cy + pushR * 0.22f, pushR * 1.15f,
                new int[]{0xFF383A46, 0xFF1F2028, 0xFF0D0E13},
                new float[]{0f, 0.62f, 1f}, Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, pushR, p);
        p.setShader(null);

        // Specular bevel ring around the PUSH button cap
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1f, w * 0.0028f));
        p.setShader(new LinearGradient(cx - pushR, cy - pushR, cx + pushR, cy + pushR,
                new int[]{Color.argb(125, 255, 255, 255), Color.argb(30, 255, 255, 255), Color.argb(180, 0, 0, 0)},
                new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, pushR, p);
        p.setShader(null);

        // Debossed "PUSH" text stamped into center button with 3D inset shadow
        p.setStyle(Paint.Style.FILL);
        p.setTextSize(Math.max(7.5f, w * 0.0205f));
        p.setTextAlign(Paint.Align.CENTER);
        p.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
        p.setLetterSpacing(0.06f);
        Paint.FontMetrics fm = p.getFontMetrics();
        float textY = cy - (fm.ascent + fm.descent) / 2f;
        p.setColor(Color.argb(200, 0, 0, 0));
        c.drawText("PUSH", cx, textY - 0.7f, p);
        p.setColor(Color.argb(195, 220, 224, 235));
        c.drawText("PUSH", cx, textY + 0.4f, p);
    }

    /** Draws the physical 3D central living-hinge spine gutter connecting the open left cover and right tray. */
    private void drawSpineGutter(Canvas c, float sx, float sy, float sw, float sh, float open) {
        if (sw <= 1f) return;
        String tid = com.cinetv.launcher.service.ThemeManager.current(getContext()).id;
        Insert stock = Insert.of(tid);

        float aoSpread = sw * 0.95f;
        float openQ = Math.round(open * 40f) / 40f;
        if (cachedSpineAoShader == null || Math.abs(sx - cachedSpineSx) > 0.5f || Math.abs(sw - cachedSpineSw) > 0.5f
                || Math.abs(openQ - cachedSpineOpen) > 0.001f || !tid.equals(cachedSpineTheme)) {
            cachedSpineSx = sx;
            cachedSpineSw = sw;
            cachedSpineOpen = openQ;
            cachedSpineTheme = tid;
            cachedSpineAoShader = new LinearGradient(sx - aoSpread, 0, sx + sw + aoSpread, 0,
                    new int[]{Color.TRANSPARENT, Color.argb((int) (135 * openQ), 0, 0, 0), Color.argb((int) (165 * openQ), 0, 0, 0), Color.argb((int) (135 * openQ), 0, 0, 0), Color.TRANSPARENT},
                    new float[]{0f, 0.32f, 0.50f, 0.68f, 1f}, Shader.TileMode.CLAMP);
            cachedSpineBodyShader = new LinearGradient(sx, 0, sx + sw, 0,
                    new int[]{0xFF09090D, stock.shell, stock.trayTop, stock.shell, 0xFF09090D},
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
            fill.setStrokeWidth(Math.max(1f, w * 0.003f));
            fill.setColor(Color.argb(75, 255, 255, 255));
            c.drawRoundRect(trayScRect, w * 0.012f, w * 0.012f, fill);
            fill.setStyle(Paint.Style.FILL);

            // "Fragman" handwritten label in marker font elevated above the trailer housing
            float labelSize = Math.max(17f, w * 0.038f);
            trailerMarkerPaint.setTextSize(labelSize);
            String label = "tr".equals(Locale.getDefault().getLanguage()) ? "Fragman" : "Trailer";
            float tw = trailerMarkerPaint.measureText(label);
            float labelX = trayScRect.left + w * 0.010f;
            float labelY = trayScRect.top - h * 0.068f;
            c.save();
            c.rotate(-1.2f, labelX, labelY);
            c.drawText(label, labelX, labelY, trailerMarkerPaint);
            trailerUnderlinePaint.setStrokeWidth(Math.max(1.5f, w * 0.0028f));
            trailerUnderlinePath.reset();
            trailerUnderlinePath.moveTo(labelX, labelY + UiKit.pxf(4));
            trailerUnderlinePath.quadTo(labelX + tw * 0.5f, labelY + UiKit.pxf(2), labelX + tw * 1.05f, labelY + UiKit.pxf(5));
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

        // Photorealistic Holographic Diffraction Grating:
        // Two opposing rainbow fan wedges that shimmer across the disc tracks
        c.save();
        c.translate(cx, cy);
        c.rotate(spin * 0.35f);
        fill.setShader(sheen);
        fill.setAlpha(play >= 0 ? 190 : 135);
        c.drawCircle(0, 0, dd * 0.485f, fill);
        fill.setShader(null);
        fill.setAlpha(255);

        // High-gloss diagonal specular light gleam across the polycarbonate surface (cached shader)
        if (Math.abs(dd - cachedDiscGleamD) > 1f) {
            cachedDiscGleamD = dd;
            discGleamPaint.setShader(new LinearGradient(-dd * 0.5f, -dd * 0.5f, dd * 0.5f, dd * 0.5f,
                    new int[]{Color.TRANSPARENT, Color.argb(38, 255, 255, 255), Color.argb(88, 255, 255, 255), Color.argb(26, 255, 255, 255), Color.TRANSPARENT},
                    new float[]{0f, 0.44f, 0.50f, 0.56f, 1f}, Shader.TileMode.CLAMP));
        }
        c.drawCircle(0, 0, dd * 0.485f, discGleamPaint);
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

    /**
     * The inside of the front cover: the inner insert (the film's still, printed pale like the back of
     * a real insert) under the clear sleeve, with the story handwritten over it in black felt-tip.
     * Any thread; {@code still} and the movie's overview may be missing.
     */
    public static Bitmap bakeInner(Context ctx, int w, int h, Bitmap cover, Bitmap still, Movie movie, int filmAccent) {
        Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        Insert stock = Insert.of(com.cinetv.launcher.service.ThemeManager.current(ctx).id);
        float shellRad = w * 0.032f;

        // 1. Molded Polypropylene Left Cover Shell Wall
        p.setColor(stock.shell);
        c.drawRoundRect(new RectF(0, 0, w, h), shellRad, shellRad, p);

        // Outer shell 3D top-left bevel catchlight & bottom-right shade
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1.5f, w * 0.005f));
        p.setShader(new LinearGradient(0, 0, w, h,
                new int[]{Color.argb(95, 255, 255, 255), Color.argb(25, 255, 255, 255), Color.argb(140, 0, 0, 0)},
                new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP));
        c.drawRoundRect(new RectF(w * 0.004f, h * 0.003f, w * 0.996f, h * 0.997f), shellRad, shellRad, p);
        p.setShader(null);

        // Left outer opening edge: sculpted thumb-release indent & snap-lock latch slots
        bakeOuterEdgeLatches(c, w, h, false);

        float lip = w * 0.036f;
        RectF well = new RectF(lip * 0.95f, h * 0.024f, w - lip * 0.45f, h - h * 0.024f);
        p.setStyle(Paint.Style.FILL);
        p.setColor(Color.argb(165, 4, 4, 8));
        c.drawRoundRect(well, w * 0.016f, w * 0.016f, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1f, w * 0.0024f));
        p.setColor(Color.argb(50, 255, 255, 255));
        c.drawRoundRect(well, w * 0.016f, w * 0.016f, p);
        p.setStyle(Paint.Style.FILL);

        RectF paper = new RectF(lip * 1.08f, h * 0.032f, w - lip * 1.45f, h - h * 0.032f);

        // 2. Multi-page archival booklet paper stack: stepped sheet edges & deep drop shadow onto the plastic shell
        Paint pageStack = new Paint(Paint.ANTI_ALIAS_FLAG);
        pageStack.setColor(Color.argb(145, 0, 0, 0));
        c.drawRoundRect(new RectF(paper.left - 2f, paper.top + 2.5f, paper.right + 4.5f, paper.bottom + 4.5f), w * 0.01f, w * 0.01f, pageStack);
        pageStack.setColor(Color.argb(215, 215, 208, 196));
        c.drawRoundRect(new RectF(paper.left, paper.top + 1.4f, paper.right + 3.0f, paper.bottom + 2.6f), w * 0.01f, w * 0.01f, pageStack);
        pageStack.setColor(Color.argb(120, 0, 0, 0));
        c.drawRoundRect(new RectF(paper.left, paper.top + 1.0f, paper.right + 2.2f, paper.bottom + 2.0f), w * 0.01f, w * 0.01f, pageStack);
        pageStack.setColor(Color.argb(235, 232, 226, 214));
        c.drawRoundRect(new RectF(paper.left, paper.top + 0.5f, paper.right + 1.2f, paper.bottom + 1.0f), w * 0.01f, w * 0.01f, pageStack);

        // The insert is printed on the room's own stock: parchment by default, kraft in the closet, a gilded
        // programme in the cinema and on the red carpet, frosted acrylic on glass, brushed aluminium on metal,
        // and a dark card with bright ink under neon.
        p.setColor(stock.paper);
        c.drawRoundRect(paper, w * 0.01f, w * 0.01f, p);
        stock.decorate(c, paper, w);

        // Metallic binding staples along booklet spine fold
        Paint stapleP = new Paint(Paint.ANTI_ALIAS_FLAG);
        stapleP.setShader(new LinearGradient(0, 0, 0, h * 0.045f,
                new int[]{0xFFCBD5E1, 0xFF475569, 0xFF94A3B8, 0xFF1E293B},
                new float[]{0f, 0.35f, 0.70f, 1f}, Shader.TileMode.CLAMP));
        float stW = Math.max(2.4f, w * 0.008f);
        float stH = Math.max(12f, h * 0.045f);
        float stX = paper.left + w * 0.016f;
        c.drawRoundRect(new RectF(stX - stW / 2f, h * 0.20f, stX + stW / 2f, h * 0.20f + stH), stW / 2f, stW / 2f, stapleP);
        c.drawRoundRect(new RectF(stX - stW / 2f, h * 0.76f, stX + stW / 2f, h * 0.76f + stH), stW / 2f, stW / 2f, stapleP);
        stapleP.setShader(null);

        // Archival film image overlay: barely visible watermark embedded into paper pulp
        Bitmap watermarkBmp = (still != null) ? still : cover;
        c.save();
        c.clipRect(paper);
        if (watermarkBmp != null && !watermarkBmp.isRecycled()) {
            Matrix wm = new Matrix();
            float bw = watermarkBmp.getWidth(), bh = watermarkBmp.getHeight();
            float scale = Math.max(paper.width() / bw, paper.height() / bh);
            float dx = paper.left + (paper.width() - bw * scale) * 0.5f;
            float dy = paper.top + (paper.height() - bh * scale) * 0.5f;
            wm.setScale(scale, scale);
            wm.postTranslate(dx, dy);

            Paint wp = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
            ColorMatrix cm = new ColorMatrix();
            cm.setSaturation(0.08f);
            float[] mat = cm.getArray();
            mat[4] = 75f;
            mat[9] = 75f;
            mat[14] = 75f;
            wp.setColorFilter(new ColorMatrixColorFilter(cm));
            wp.setAlpha(stock.dark ? 18 : 26); // a watermark in the pulp, barely there
            c.drawBitmap(watermarkBmp, wm, wp);
        }

        // Tactile physical cotton-rag / vergé paper stock texture (always drawn onto the sheet)
        bakePaperFibers(c, paper, stock, w);
        c.restore();

        // Subtle warm accent wash based on the film's glow
        if (filmAccent != 0) {
            p.setColor(UiKit.withAlpha(filmAccent, 12));
            c.drawRoundRect(paper, w * 0.01f, w * 0.01f, p);
        }

        if (movie != null) {
            // letters sized from the cover's narrow side: a wide (sideways) cover gets longer lines, not bigger letters
            float u = Math.min(w, h * DvdCase.ASPECT);
            float pad = u * 0.058f;
            float textW = paper.width() - pad * 2;
            String themeId = "";
            try {
                themeId = com.cinetv.launcher.service.ThemeManager.current(ctx).id;
            } catch (Throwable ignored) {}
            TextPaint ink = new TextPaint(Paint.ANTI_ALIAS_FLAG);
            ink.setTypeface(FontManager.getThemeBookletTitleTypeface(themeId, ctx));
            if (stock.dark) ink.setShadowLayer(w * 0.012f, 0, 0, Color.argb(160, 191, 90, 242)); // neon: the letters glow
            ink.setColor(stock.ink);
            c.save();
            // nothing written ever leaves the paper, whatever the title, the names or the cover's shape
            c.clipRect(paper);
            // handwriting leans a little; less on a wide cover, where the far end would drift off the line
            c.rotate(-1.1f * Math.min(1f, h / (float) w), w / 2f, h / 2f);
            float y = paper.top + pad * 0.78f;

            // Title and signature in the film's own colour (as its glow), deep enough to read on paper.
            int filmInk = stock.dark ? brightInk(filmAccent != 0 ? filmAccent : filmInk(cover))
                    : filmInkFromAccent(filmAccent != 0 ? filmAccent : filmInk(cover));
            int blackInk = ink.getColor();

            // Archival Edition colophon stamp pressed lightly at top-right of the printed sheet
            int editionNum = Math.abs((movie.title != null ? movie.title.hashCode() : 17) ^ (movie.year * 31)) % 899 + 100;
            String colophon = String.format(Locale.US, "EDITION N° %03d  ·  COLLECTOR ARCHIVE", editionNum);
            TextPaint stampP = new TextPaint(Paint.ANTI_ALIAS_FLAG);
            stampP.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
            stampP.setTextSize(Math.max(7.5f, u * 0.023f));
            stampP.setLetterSpacing(0.10f);
            stampP.setTextAlign(Paint.Align.RIGHT);
            stampP.setColor(UiKit.withAlpha(blackInk, stock.dark ? 115 : 92));
            c.drawText(colophon, paper.right - pad, paper.top + pad * 0.44f, stampP);

            ink.setColor(filmInk);
            // the title in the viewer's language, the film's own beside it: "Sonbahar (秋日和)"; two lines at most
            float titleSize = u * 0.100f;
            ink.setTextSize(titleSize);
            StaticLayout title = layout(movie.innerTitle(), ink, (int) textW, 0.98f);
            while (title.getLineCount() > 2 && titleSize > u * 0.065f) {
                titleSize -= u * 0.004f;
                ink.setTextSize(titleSize);
                title = layout(movie.innerTitle(), ink, (int) textW, 0.98f);
            }
            drawInk(c, title, paper.left + pad, y, ink, stock.dark);
            y += title.getHeight();
            Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
            stroke.setColor(filmInk);
            stroke.setStrokeWidth(Math.max(2.4f, u * 0.009f));
            stroke.setStrokeCap(Paint.Cap.ROUND);
            stroke.setStyle(Paint.Style.STROKE);
            Path line = new Path();
            float lw = Math.min(textW, title.getLineWidth(title.getLineCount() - 1) * 1.05f);
            line.moveTo(paper.left + pad, y + u * 0.012f);
            line.quadTo(paper.left + pad + lw * 0.5f, y + u * 0.004f, paper.left + pad + lw, y + u * 0.016f);
            c.drawPath(line, stroke);
            y += u * 0.040f;

            // --- Consistent & Proportional Booklet Hierarchy ---
            String story = punchyOverview(movie.overview);
            int castCount = (movie.cast != null && !movie.cast.isEmpty()) ? Math.min(3, movie.cast.size()) : 0;

            // 1. Signature & ratings data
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
            boolean hasRatings = movie.ratings != null && !movie.ratings.isEmpty();
            boolean hasSig = !by.isEmpty();

            // 2. Uniform, noticeably larger typography across booklet
            float sigSize = u * 0.068f;
            float ratSize = u * 0.058f;
            float metaH = (hasSig ? sigSize * 1.35f : 0f) + (hasRatings ? ratSize * 1.35f : 0f) + u * 0.024f;

            // 3. Allocate Bottom area for Cast (No divider line between plot and cast)
            // Deterministic fixed height allocation so booklet typography NEVER shifts or pops when cast arrives
            int slots = (castCount > 0) ? castCount : 3;
            float colW = textW / slots;
            float castH = u * 0.255f;
            float castTop = paper.bottom - pad * 0.45f - castH;
            float availForStoryAndMeta = castTop - y - u * 0.015f;
            float storyAvailH = Math.max(u * 0.10f, availForStoryAndMeta - metaH);

            // 4. Story Typography matching theme with dynamic truncation to strictly prevent booklet overflow
            if (!story.isEmpty() && storyAvailH > u * 0.04f) {
                float targetSize = Math.min(u * 0.078f, storyAvailH * 0.42f);
                targetSize = Math.max(u * 0.050f, targetSize);
                ink.setColor(blackInk);
                ink.setTypeface(FontManager.getThemeBookletBodyTypeface(themeId, ctx));
                ink.setTextSize(targetSize);
                float spacing = 1.02f;
                StaticLayout body = layout(story, ink, (int) textW, spacing);
                while (body.getHeight() > storyAvailH && targetSize > u * 0.044f) {
                    targetSize -= u * 0.002f;
                    spacing = targetSize < u * 0.050f ? 0.90f : 0.94f;
                    ink.setTextSize(targetSize);
                    body = layout(story, ink, (int) textW, spacing);
                }
                // Truncate cleanly by words with ellipsis if story still exceeds available height
                if (body.getHeight() > storyAvailH) {
                    String trimmed = story;
                    while (body.getHeight() > storyAvailH && trimmed.length() > 20) {
                        int sp = trimmed.lastIndexOf(' ');
                        if (sp > 15) trimmed = trimmed.substring(0, sp);
                        else break;
                        body = layout(trimmed + "…", ink, (int) textW, spacing);
                    }
                }
                // A short premise sits a little lower, so the page reads as composed rather than half empty.
                float block = body.getHeight() + u * 0.024f + metaH;
                float spare = (castTop - u * 0.015f - y) - block;
                if (spare > u * 0.03f) y += spare * 0.38f;
                drawInk(c, body, paper.left + pad, y, ink, stock.dark);
                y += body.getHeight() + u * 0.024f;
            }

            // 5. Künye bilgileri (Director, Year, Runtime, Ratings) DIRECTLY UNDER Plot
            float remainingH = castTop - y - u * 0.010f;
            if (metaH > remainingH && remainingH > u * 0.04f) {
                float shrink = Math.max(0.75f, remainingH / metaH);
                sigSize *= shrink;
                ratSize *= shrink;
            }

            float metaX = paper.left + pad;
            if (hasSig && y + sigSize < castTop) {
                ink.setColor(filmInk);
                String sig = fit(ink, "— " + by, textW, sigSize, u * 0.042f);
                drawInkLine(c, sig, metaX, y + ink.getTextSize() * 0.92f, ink, stock.dark);
                y += ink.getTextSize() * 1.30f;
            }
            if (hasRatings && y + ratSize < castTop) {
                ink.setColor(filmInk);
                String rtStr = movie.ratings;
                while (ink.measureText(rtStr) > textW && rtStr.contains("  ·  ")) {
                    rtStr = rtStr.substring(0, rtStr.lastIndexOf("  ·  "));
                }
                rtStr = fit(ink, rtStr, textW, ratSize, u * 0.038f);
                drawInkLine(c, rtStr, metaX, y + ink.getTextSize() * 0.92f, ink, stock.dark);
                y += ink.getTextSize() * 1.30f;
            }

            // 6. Draw Cast Strip (NO DIVIDER LINE between plot/künye and cast)
            if (castCount > 0) {
                float diam = Math.min(castH * 0.58f, colW * 0.56f);
                float rad = diam / 2f;
                Paint photoPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
                ColorMatrix castCm = new ColorMatrix();
                castCm.setSaturation(0.82f);
                ColorMatrixColorFilter castFilter = new ColorMatrixColorFilter(castCm);
                Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
                ringPaint.setStyle(Paint.Style.STROKE);
                Paint creamPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

                for (int i = 0; i < castCount; i++) {
                    com.cinetv.launcher.service.MovieCatalog.CastMember cm = movie.cast.get(i);
                    float colX = paper.left + pad + i * colW;

                    c.save();
                    c.clipRect(colX, castTop - u * 0.015f, colX + colW, paper.bottom);

                    float cx = colX + colW / 2f;
                    float cy = castTop + rad + u * 0.008f;

                    // 1. Soft grounding drop shadow
                    Paint shadowP = new Paint(Paint.ANTI_ALIAS_FLAG);
                    shadowP.setColor(Color.argb(38, 0, 0, 0));
                    c.drawCircle(cx, cy + u * 0.0025f, rad + u * 0.003f, shadowP);

                    // 2. Circular warm ivory/cream portrait base
                    creamPaint.setColor(Color.parseColor("#F7F2E7"));
                    c.drawCircle(cx, cy, rad + u * 0.003f, creamPaint);

                    // 3. Circular actor portrait photo inside
                    if (cm.photo != null && !cm.photo.isRecycled()) {
                        BitmapShader pbs = new BitmapShader(cm.photo, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
                        float ps = Math.max(diam / cm.photo.getWidth(), diam / cm.photo.getHeight());
                        Matrix pm = new Matrix();
                        pm.setScale(ps, ps);
                        pm.postTranslate(cx - cm.photo.getWidth() * ps / 2f, cy - cm.photo.getHeight() * ps / 2f);
                        pbs.setLocalMatrix(pm);
                        photoPaint.setShader(pbs);
                        photoPaint.setColorFilter(castFilter);
                        c.drawCircle(cx, cy, rad, photoPaint);
                        photoPaint.setShader(null);
                        photoPaint.setColorFilter(null);
                    } else {
                        creamPaint.setColor(UiKit.withAlpha(filmInk, 28));
                        c.drawCircle(cx, cy, rad, creamPaint);
                        creamPaint.setColor(Color.parseColor("#F7F2E7"));
                        String init = initials(cm.name);
                        ink.setColor(filmInk);
                        ink.setTextSize(u * 0.052f);
                        float iw = ink.measureText(init);
                        c.drawText(init, cx - iw / 2f, cy - (ink.ascent() + ink.descent()) / 2f, ink);
                    }

                    // 4. Concentric circular decorative accent rings
                    ringPaint.setStyle(Paint.Style.STROKE);
                    ringPaint.setColor(filmInk);
                    ringPaint.setStrokeWidth(Math.max(1.5f, u * 0.004f));
                    ringPaint.setAlpha(200);
                    c.drawCircle(cx, cy, rad, ringPaint);
                    ringPaint.setStrokeWidth(Math.max(1f, u * 0.002f));
                    ringPaint.setAlpha(75);
                    c.drawCircle(cx, cy, rad + u * 0.0035f, ringPaint);

                    // 5. Postal cancellation marks
                    ringPaint.setAlpha(50);
                    c.drawLine(cx + rad * 0.35f, cy - rad * 1.05f, cx + rad * 1.25f, cy - rad * 0.55f, ringPaint);
                    c.drawLine(cx + rad * 0.35f, cy - rad * 0.80f, cx + rad * 1.25f, cy - rad * 0.30f, ringPaint);

                    // 6. Prominent handwritten actor name centered directly underneath portrait
                    float nameMaxW = colW - u * 0.010f;
                    float nameTop = cy + rad + u * 0.012f;
                    ink.setColor(blackInk);
                    float nameSize = u * 0.052f;
                    ink.setTextSize(nameSize);
                    StaticLayout nameLayout = new StaticLayout(cm.name, ink, (int) Math.max(10, nameMaxW),
                            android.text.Layout.Alignment.ALIGN_CENTER, 0.94f, 0f, false);
                    while (nameLayout.getLineCount() > 2 && nameSize > u * 0.038f) {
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

        // 3D Cylindrical Booklet Page-Curl Shading & Print Varnish Sheen across the paper
        Paint curlP = new Paint(Paint.ANTI_ALIAS_FLAG);
        curlP.setShader(new LinearGradient(paper.left, paper.top, paper.right, paper.top,
                new int[]{
                        Color.argb(stock.dark ? 70 : 38, 0, 0, 0),
                        Color.TRANSPARENT,
                        Color.argb(stock.dark ? 22 : 45, 255, 255, 255),
                        Color.TRANSPARENT,
                        Color.argb(stock.dark ? 95 : 58, 0, 0, 0)
                },
                new float[]{0f, 0.14f, 0.66f, 0.86f, 1f}, Shader.TileMode.CLAMP));
        c.drawRoundRect(paper, w * 0.01f, w * 0.01f, curlP);
        curlP.setShader(null);

        // Crisp paper edge highlight along top/left of booklet
        curlP.setStyle(Paint.Style.STROKE);
        curlP.setStrokeWidth(Math.max(1f, w * 0.002f));
        curlP.setColor(Color.argb(stock.dark ? 45 : 95, 255, 255, 255));
        c.drawRoundRect(paper, w * 0.01f, w * 0.01f, curlP);

        // Diagonal glossy print sheen & the two sculpted 3D cantilever retention clips holding the booklet
        p.setShader(new LinearGradient(0, 0, w, h,
                new int[]{Color.argb(26, 255, 255, 255), Color.TRANSPARENT, Color.argb(18, 255, 255, 255), Color.TRANSPARENT},
                new float[]{0f, 0.35f, 0.55f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, p);
        p.setShader(null);

        float clipW = w * 0.105f, clipH = h * 0.068f;
        stock.holder(c, new RectF(w - clipW - lip * 0.25f, h * 0.11f, w - lip * 0.25f, h * 0.11f + clipH), w);
        stock.holder(c, new RectF(w - clipW - lip * 0.25f, h * 0.82f, w - lip * 0.25f, h * 0.82f + clipH), w);
        return out;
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
        hsv[1] = Math.min(0.75f, Math.max(0.45f, hsv[1]));
        hsv[2] = Math.max(0.92f, hsv[2]);
        return Color.HSVToColor(250, hsv);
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
                case "archival": hubBase = 0xFF4A3A2B; hubTeeth = 0xFFD9BC94; break;
                case "programme": hubBase = 0xFF7D5618; hubTeeth = 0xFFF2BA49; break;
                case "gilded": hubBase = 0xFF9E741E; hubTeeth = 0xFFFFE082; break;
                case "aluminium": hubBase = 0xFF5A626E; hubTeeth = 0xFFD6B88C; break;
                case "acrylic": hubBase = 0xFF1F3E61; hubTeeth = 0xFF7DD3FC; break;
                case "neon": hubBase = 0xFF1B1530; hubTeeth = 0xFF22D3EE; break;
                default: hubBase = 0xFF1F3E61; hubTeeth = 0xFF7DD3FC; break;
            }
        }

        static Insert of(String theme) {
            // Every single room opens into a bespoke physical collector's edition matching its architectural materials.
            switch (theme == null ? "" : theme) {
                case "closet": return new Insert("archival", 0xFFF7F2E7, Color.argb(242, 34, 28, 22), Color.argb(12, 62, 48, 34), false, 0xFF241D17, 0xFF362B22, 0xFF15110D);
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

        /** The tray's lining under the disc or the trailer, in the case's own coordinates. */
        void lining(Canvas c, int w, int h) {
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            java.util.Random rnd = new java.util.Random(kind.hashCode());
            switch (kind) {
                case "programme":
                case "gilded": {
                    // Crushed theater / premiere royal velvet with fine tactile nap & diagonal gold-lit sheen
                    for (int i = 0; i < w * h / 65; i++) {
                        float x = rnd.nextFloat() * w, y = rnd.nextFloat() * h;
                        p.setColor(rnd.nextBoolean() ? Color.argb(22, 255, 110, 115) : Color.argb(28, 0, 0, 0));
                        c.drawPoint(x, y, p);
                    }
                    p.setShader(new LinearGradient(0, 0, w, h,
                            new int[]{Color.TRANSPARENT, Color.argb(36, 255, 198, 120), Color.TRANSPARENT},
                            new float[]{0.20f, 0.48f, 0.76f}, Shader.TileMode.CLAMP));
                    c.drawRect(0, 0, w, h, p);
                    p.setShader(null);
                    p.setStyle(Paint.Style.STROKE);
                    p.setStrokeWidth(Math.max(1.5f, w * 0.004f));
                    p.setColor("gilded".equals(kind) ? Color.argb(128, 255, 224, 130) : Color.argb(105, 242, 186, 73));
                    float in = w * 0.022f;
                    c.drawRoundRect(new RectF(in, in, w - in, h - in), w * 0.02f, w * 0.02f, p);
                    break;
                }
                case "archival": {
                    // Criterion archival smoked-walnut & charcoal museum linen tray with warm tungsten sheen
                    p.setShader(new LinearGradient(0, 0, w, h,
                            new int[]{Color.argb(38, 243, 224, 192), Color.argb(10, 200, 155, 110), Color.argb(32, 0, 0, 0)},
                            new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP));
                    c.drawRect(0, 0, w, h, p);
                    p.setShader(null);
                    p.setStyle(Paint.Style.STROKE);
                    p.setStrokeWidth(Math.max(1f, w * 0.0012f));
                    for (int y = 0; y < h; y += 4) {
                        p.setColor(Color.argb(8 + rnd.nextInt(12), 218, 186, 148));
                        c.drawLine(0, y, w, y, p);
                    }
                    p.setStrokeWidth(Math.max(1.4f, w * 0.0032f));
                    p.setColor(Color.argb(92, 214, 184, 144));
                    float in = w * 0.022f;
                    c.drawRoundRect(new RectF(in, in, w - in, h - in), w * 0.02f, w * 0.02f, p);
                    break;
                }
                case "aluminium": {
                    // Anodized brushed titanium with warm champagne-platinum anisotropic reflection
                    for (int y = 0; y < h; y += 2) {
                        p.setColor(Color.argb(8 + rnd.nextInt(14), rnd.nextBoolean() ? 245 : 0, rnd.nextBoolean() ? 242 : 0, rnd.nextBoolean() ? 236 : 0));
                        c.drawLine(0, y, w, y, p);
                    }
                    p.setShader(new LinearGradient(0, 0, w, h,
                            new int[]{Color.TRANSPARENT, Color.argb(46, 214, 184, 140), Color.argb(54, 248, 250, 252), Color.TRANSPARENT},
                            new float[]{0.18f, 0.42f, 0.56f, 0.80f}, Shader.TileMode.CLAMP));
                    c.drawRect(0, 0, w, h, p);
                    break;
                }
                case "neon": {
                    // Rain-slicked Tokyo-Noir wet-slate architectural tray with subtle diagonal light reflection & dual rose/cyan rim
                    p.setShader(new LinearGradient(0, 0, w, h,
                            new int[]{Color.argb(44, 244, 63, 94), Color.TRANSPARENT, Color.argb(44, 34, 211, 238)},
                            new float[]{0f, 0.50f, 1f}, Shader.TileMode.CLAMP));
                    c.drawRect(0, 0, w, h, p);
                    p.setShader(null);
                    p.setStyle(Paint.Style.STROKE);
                    p.setStrokeWidth(Math.max(1f, w * 0.0014f));
                    for (int i = 0; i < 18; i++) {
                        float rx = rnd.nextFloat() * w;
                        float ry = rnd.nextFloat() * h;
                        float len = h * (0.08f + rnd.nextFloat() * 0.14f);
                        p.setColor(i % 2 == 0 ? Color.argb(26, 34, 211, 238) : Color.argb(26, 244, 63, 94));
                        c.drawLine(rx, ry, rx - len * 0.14f, ry + len, p);
                    }
                    float in = w * 0.022f;
                    p.setStrokeWidth(Math.max(2.2f, w * 0.0055f));
                    p.setShader(new LinearGradient(in, in, w - in, h - in,
                            new int[]{0xDCF43F5E, 0x998B5CF6, 0xDC22D3EE}, null, Shader.TileMode.CLAMP));
                    c.drawRoundRect(new RectF(in, in, w - in, h - in), w * 0.024f, w * 0.024f, p);
                    p.setShader(null);
                    break;
                }
                case "acrylic":
                default: {
                    // Frosted optical sapphire crystal tray with aurora caustic glow & refractive bevel
                    p.setShader(new RadialGradient(w * 0.28f, h * 0.22f, Math.max(w, h) * 0.85f,
                            new int[]{Color.argb(66, 186, 230, 253), Color.argb(26, 165, 180, 252), Color.TRANSPARENT},
                            new float[]{0f, 0.48f, 1f}, Shader.TileMode.CLAMP));
                    c.drawRect(0, 0, w, h, p);
                    p.setShader(null);
                    p.setStyle(Paint.Style.STROKE);
                    p.setStrokeWidth(Math.max(2f, w * 0.0055f));
                    p.setShader(new LinearGradient(0, 0, w, h,
                            new int[]{0xCCFFFFFF, 0xA87DD3FC, 0x90A5B4FC}, null, Shader.TileMode.CLAMP));
                    float in = w * 0.02f;
                    c.drawRoundRect(new RectF(in, in, w - in, h - in), w * 0.025f, w * 0.025f, p);
                    p.setShader(null);
                    break;
                }
            }
        }

        /** One of the two 3D cantilever retention clips that keep the booklet in place. */
        void holder(Canvas c, RectF r, int w) {
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            float rad = r.height() * 0.46f;

            // 1. Injection-mold tool cut-out window in the shell under the root of the clip
            RectF moldSlot = new RectF(r.right - r.width() * 0.34f, r.top - r.height() * 0.14f, r.right + r.width() * 0.04f, r.bottom + r.height() * 0.14f);
            p.setStyle(Paint.Style.FILL);
            p.setColor(Color.argb(185, 3, 3, 6));
            c.drawRoundRect(moldSlot, rad * 0.35f, rad * 0.35f, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(Math.max(1f, w * 0.002f));
            p.setColor(Color.argb(45, 255, 255, 255));
            c.drawRoundRect(moldSlot, rad * 0.35f, rad * 0.35f, p);

            // 2. Soft contact shadow cast onto the booklet underneath the clip arm
            p.setStyle(Paint.Style.FILL);
            p.setShader(new RadialGradient(r.centerX() - r.width() * 0.12f, r.centerY() + r.height() * 0.15f, r.width() * 0.78f,
                    new int[]{Color.argb(135, 0, 0, 0), Color.argb(55, 0, 0, 0), Color.TRANSPARENT},
                    new float[]{0f, 0.58f, 1f}, Shader.TileMode.CLAMP));
            c.drawRoundRect(new RectF(r.left - r.width() * 0.14f, r.top - r.height() * 0.08f, r.right, r.bottom + r.height() * 0.28f), rad, rad, p);
            p.setShader(null);

            switch (kind) {
                case "archival": // warm brushed antique-bronze / satin-brass archival museum clasp
                    p.setShader(new LinearGradient(r.left, r.top, r.right, r.bottom,
                            new int[]{0xFFE8D3B3, 0xFFB08A5E, 0xFF5A422B}, new float[]{0f, 0.52f, 1f}, Shader.TileMode.CLAMP));
                    c.drawRoundRect(r, rad * 0.55f, rad * 0.55f, p);
                    p.setShader(null);
                    p.setStyle(Paint.Style.STROKE);
                    p.setStrokeWidth(Math.max(1f, w * 0.0024f));
                    p.setColor(Color.argb(150, 255, 245, 224));
                    c.drawRoundRect(r, rad * 0.55f, rad * 0.55f, p);
                    p.setStyle(Paint.Style.FILL);
                    float sx = r.left + r.width() * 0.38f, sy = r.centerY(), sr = r.height() * 0.20f;
                    p.setColor(0xFF2D2218);
                    c.drawCircle(sx, sy, sr, p);
                    p.setStyle(Paint.Style.STROKE);
                    p.setStrokeWidth(Math.max(1.2f, w * 0.0024f));
                    p.setColor(Color.argb(150, 255, 240, 210));
                    c.drawLine(sx - sr * 0.65f, sy - sr * 0.35f, sx + sr * 0.65f, sy + sr * 0.35f, p);
                    break;
                case "programme":
                case "gilded": // embossed gold-bullion clasp with inner filigree rule
                    p.setShader(new LinearGradient(r.left, r.top, r.right, r.bottom,
                            new int[]{0xFF9E6E1E, 0xFFF9DE8B, 0xFFC28E32, 0xFF7D5310},
                            new float[]{0f, 0.38f, 0.72f, 1f}, Shader.TileMode.CLAMP));
                    c.drawRoundRect(r, rad, rad, p);
                    p.setShader(null);
                    p.setStyle(Paint.Style.STROKE);
                    p.setStrokeWidth(Math.max(1f, w * 0.0022f));
                    p.setColor(Color.argb(140, 255, 248, 220));
                    c.drawRoundRect(new RectF(r.left + r.width() * 0.08f, r.top + r.height() * 0.16f, r.right - r.width() * 0.08f, r.bottom - r.height() * 0.16f), rad * 0.7f, rad * 0.7f, p);
                    break;
                case "aluminium": // machined billet titanium-champagne clamp with dual hex rivets
                    p.setShader(new LinearGradient(r.left, r.top, r.left, r.bottom,
                            new int[]{0xFFF8FAFC, 0xFFD6B88C, 0xFF475569, 0xFFCBD5E1},
                            new float[]{0f, 0.42f, 0.78f, 1f}, Shader.TileMode.CLAMP));
                    c.drawRoundRect(r, rad * 0.35f, rad * 0.35f, p);
                    p.setShader(null);
                    p.setColor(0xFF1E293B);
                    c.drawCircle(r.left + r.width() * 0.28f, r.centerY(), r.height() * 0.14f, p);
                    c.drawCircle(r.right - r.width() * 0.28f, r.centerY(), r.height() * 0.14f, p);
                    break;
                case "neon": // dark anodized obsidian architectural clip with crisp dual-tone rose/cyan edge rim
                    p.setShader(new LinearGradient(r.left, r.top, r.right, r.bottom,
                            new int[]{0xFF221C3A, 0xFF121024, 0xFF0A1422}, null, Shader.TileMode.CLAMP));
                    c.drawRoundRect(r, rad * 0.65f, rad * 0.65f, p);
                    p.setShader(null);
                    p.setStyle(Paint.Style.STROKE);
                    p.setStrokeWidth(Math.max(1.5f, w * 0.0032f));
                    p.setShader(new LinearGradient(r.left, r.top, r.right, r.bottom, 0xFFF43F5E, 0xFF22D3EE, Shader.TileMode.CLAMP));
                    c.drawRoundRect(r, rad * 0.65f, rad * 0.65f, p);
                    p.setShader(null);
                    break;
                case "acrylic":
                default: // refractive clear crystal polycarbonate tab with polished sapphire bevel
                    p.setShader(new LinearGradient(r.left, r.top, r.right, r.bottom,
                            new int[]{Color.argb(135, 240, 250, 255), Color.argb(62, 148, 210, 252), Color.argb(105, 195, 232, 255)},
                            null, Shader.TileMode.CLAMP));
                    c.drawRoundRect(r, rad, rad, p);
                    p.setShader(null);
                    p.setStyle(Paint.Style.STROKE);
                    p.setStrokeWidth(Math.max(1.5f, w * 0.003f));
                    p.setColor(Color.argb(225, 125, 211, 252));
                    c.drawRoundRect(r, rad, rad, p);
                    break;
            }
        }

        void decorate(Canvas c, RectF paper, int w) {
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            float r = w * 0.01f;
            switch (kind) {
                case "programme":
                case "gilded": {
                    // Gold-foil architectural frame like a theater programme or Cannes gala invitation
                    p.setStyle(Paint.Style.STROKE);
                    float in = w * ("gilded".equals(kind) ? 0.012f : 0.018f);
                    p.setStrokeWidth(Math.max(1.5f, w * 0.0035f));
                    p.setShader(new LinearGradient(paper.left, paper.top, paper.right, paper.bottom,
                            new int[]{0xFFB8862E, 0xFFF5D882, 0xFFA87422, 0xFFE9C46A}, null, Shader.TileMode.CLAMP));
                    c.drawRoundRect(new RectF(paper.left + in, paper.top + in, paper.right - in, paper.bottom - in), r, r, p);
                    p.setStrokeWidth(Math.max(1f, w * 0.0015f));
                    float in2 = in + w * 0.008f;
                    c.drawRoundRect(new RectF(paper.left + in2, paper.top + in2, paper.right - in2, paper.bottom - in2), r, r, p);
                    break;
                }
                case "archival": {
                    // Criterion cotton-rag archival booklet with blind-debossed warm museum framing rule
                    p.setStyle(Paint.Style.STROKE);
                    float in = w * 0.016f;
                    p.setStrokeWidth(Math.max(1.3f, w * 0.0026f));
                    p.setColor(Color.argb(66, 122, 92, 62));
                    c.drawRoundRect(new RectF(paper.left + in, paper.top + in, paper.right - in, paper.bottom - in), r, r, p);
                    p.setStrokeWidth(Math.max(0.8f, w * 0.0012f));
                    p.setColor(Color.argb(36, 122, 92, 62));
                    float in2 = in + w * 0.007f;
                    c.drawRoundRect(new RectF(paper.left + in2, paper.top + in2, paper.right - in2, paper.bottom - in2), r, r, p);
                    break;
                }
                case "aluminium": {
                    // Brushed platinum metallic weave with champagne-silver architectural bevel edge
                    java.util.Random rnd = new java.util.Random(3);
                    p.setStrokeWidth(1f);
                    for (float y = paper.top; y < paper.bottom; y += 2f) {
                        p.setColor(rnd.nextBoolean() ? Color.argb(14 + rnd.nextInt(12), 255, 255, 255) : Color.argb(9 + rnd.nextInt(9), 0, 0, 0));
                        c.drawLine(paper.left, y, paper.right, y, p);
                    }
                    p.setStyle(Paint.Style.STROKE);
                    p.setStrokeWidth(Math.max(1.5f, w * 0.0032f));
                    p.setShader(new LinearGradient(paper.left, paper.top, paper.right, paper.bottom,
                            new int[]{0xD8FFFFFF, 0xB8D6B88C, 0x80334155}, null, Shader.TileMode.CLAMP));
                    c.drawRoundRect(paper, r, r, p);
                    break;
                }
                case "neon": {
                    // Tokyo-Noir matte-obsidian collector folio with soft atmospheric tint & crisp rose/cyan rim (zero retro grid)
                    p.setShader(new LinearGradient(paper.left, paper.top, paper.right, paper.bottom,
                            new int[]{Color.argb(28, 244, 63, 94), Color.TRANSPARENT, Color.argb(28, 34, 211, 238)},
                            new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
                    c.drawRoundRect(paper, r, r, p);
                    p.setShader(null);
                    p.setStyle(Paint.Style.STROKE);
                    float in = w * 0.014f;
                    p.setStrokeWidth(Math.max(1.8f, w * 0.0038f));
                    p.setShader(new LinearGradient(paper.left, paper.top, paper.right, paper.bottom,
                            new int[]{0xE0F43F5E, 0x998B5CF6, 0xE022D3EE}, null, Shader.TileMode.CLAMP));
                    c.drawRoundRect(new RectF(paper.left + in, paper.top + in, paper.right - in, paper.bottom - in), r, r, p);
                    break;
                }
                case "acrylic":
                default: {
                    // Frosted optical acrylic insert: cool specular wash + polished sapphire edge
                    p.setShader(new LinearGradient(paper.left, paper.top, paper.left, paper.top + paper.height() * 0.45f,
                            Color.argb(95, 255, 255, 255), Color.TRANSPARENT, Shader.TileMode.CLAMP));
                    c.drawRoundRect(paper, r, r, p);
                    p.setShader(null);
                    p.setStyle(Paint.Style.STROKE);
                    p.setStrokeWidth(Math.max(1.5f, w * 0.0032f));
                    p.setShader(new LinearGradient(paper.left, paper.top, paper.right, paper.bottom,
                            new int[]{0xC8FFFFFF, 0x997DD3FC, 0x80A5B4FC}, null, Shader.TileMode.CLAMP));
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
        hsv[1] = Math.max(0.65f, hsv[1]);
        hsv[2] = Math.min(hsv[2], 0.48f);
        return Color.HSVToColor(240, hsv);
    }

    /** The poster's standout colour, darkened to a felt-tip shade that stays readable on pale paper. */
    private static int filmInk(Bitmap cover) {
        if (cover == null) return Color.argb(240, 18, 18, 22);
        int c = AppArtwork.sampleDistinctPosterColor(cover, 0, 0);
        float[] hsv = new float[3];
        Color.colorToHSV(c, hsv);
        hsv[1] = Math.max(0.65f, hsv[1]);
        hsv[2] = Math.min(hsv[2], 0.48f);
        return Color.HSVToColor(240, hsv);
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

        // Zone 1 & 2: Silkscreen Printed Art Label (from r * 0.37f to r * 0.965f)
        if (art != null) {
            BitmapShader bs = new BitmapShader(art, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            float s = Math.max(size / (float) art.getWidth(), size / (float) art.getHeight());
            Matrix mm = new Matrix();
            mm.setScale(s, s);
            mm.postTranslate((size - art.getWidth() * s) / 2f, (size - art.getHeight() * s) / 2f);
            bs.setLocalMatrix(mm);
            p.setShader(bs);
            c.drawCircle(r, r, r * 0.965f, p);
            // Radial depth: darkens subtly towards outer rim and inner hub
            p.setShader(new RadialGradient(r, r, r * 0.965f,
                    new int[]{Color.argb(40, 0, 0, 0), Color.TRANSPARENT, Color.argb(140, 0, 0, 0)},
                    new float[]{0.35f, 0.65f, 1f}, Shader.TileMode.CLAMP));
            c.drawCircle(r, r, r * 0.965f, p);
            p.setShader(null);

            // Fine concentric optical micro-groove tracks over silkscreen
            Paint groove = new Paint(Paint.ANTI_ALIAS_FLAG);
            groove.setStyle(Paint.Style.STROKE);
            groove.setStrokeWidth(Math.max(1f, size * 0.0018f));
            for (float gr = r * 0.40f; gr < r * 0.95f; gr += size * 0.024f) {
                groove.setColor(Color.argb(14, 255, 255, 255));
                c.drawCircle(r, r, gr, groove);
                groove.setColor(Color.argb(10, 0, 0, 0));
                c.drawCircle(r, r, gr + size * 0.003f, groove);
            }
        }

        // Title along lower arc
        Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG);
        tp.setTypeface(FontManager.getBold(ctx));
        tp.setColor(Color.WHITE);
        tp.setShadowLayer(size * 0.014f, 0, size * 0.003f, Color.argb(220, 0, 0, 0));
        tp.setTextAlign(Paint.Align.CENTER);
        tp.setLetterSpacing(0.12f);
        tp.setTextSize(size * 0.056f);
        Path arc = new Path();
        float ar = r * 0.79f;
        arc.addArc(new RectF(r - ar, r - ar, r + ar, r + ar), 160, -140);
        String t = title == null ? "" : title.toUpperCase(java.util.Locale.getDefault());
        if (t.length() > 34) t = t.substring(0, 33) + "…";
        c.drawTextOnPath(t, arc, 0, 0, tp);

        // Top arc branding: "CINETV · DVD VIDEO · ALL REGIONS"
        tp.setTextSize(size * 0.034f);
        tp.setColor(Color.argb(220, 255, 255, 255));
        Path top = new Path();
        top.addArc(new RectF(r - ar, r - ar, r + ar, r + ar), 205, 130);
        c.drawTextOnPath("CINETV  ·  DVD VIDEO  ·  ALL REGIONS", top, 0, size * 0.028f, tp);

        // Alptuğ Dağ signature stamp in upper ring
        Bitmap sig = Brand.tinted(ctx, Color.WHITE, Math.round(size * 0.15f));
        Bitmap shade = Brand.tinted(ctx, Color.argb(160, 0, 0, 0), Math.round(size * 0.15f));
        float sx = r - sig.getWidth() / 2f, sy = r - r * 0.54f - sig.getHeight() / 2f;
        c.drawBitmap(shade, sx + size * 0.003f, sy + size * 0.005f, null);
        c.drawBitmap(sig, sx, sy, null);

        // Subtle matte-over-metallic silkscreen print sheen & fine registration ink ring around mirror band
        Paint silkSheen = new Paint(Paint.ANTI_ALIAS_FLAG);
        silkSheen.setShader(new SweepGradient(r, r,
                new int[]{Color.argb(26, 255, 255, 255), Color.TRANSPARENT, Color.argb(34, 255, 255, 255), Color.TRANSPARENT, Color.argb(26, 255, 255, 255)},
                new float[]{0f, 0.25f, 0.50f, 0.75f, 1f}));
        c.drawCircle(r, r, r * 0.962f, silkSheen);

        // Zone 3: Mirror Lead-In Band (from r * 0.32f to r * 0.37f)
        // High-reflectivity metallized mirror track with laser matrix micro-text
        Paint mirror = new Paint(Paint.ANTI_ALIAS_FLAG);
        mirror.setShader(new SweepGradient(r, r,
                new int[]{0xFFE2E8F0, 0xFF94A3B8, 0xFFF8FAFC, 0xFF64748B, 0xFFE2E8F0}, null));
        c.drawCircle(r, r, r * 0.37f, mirror);
        mirror.setShader(null);
        mirror.setStyle(Paint.Style.STROKE);
        mirror.setStrokeWidth(Math.max(1f, size * 0.0032f));
        mirror.setColor(Color.argb(150, 15, 23, 42));
        c.drawCircle(r, r, r * 0.372f, mirror);

        // Laser IFPI matrix barcode code along lead-in track
        Paint matrixP = new Paint(Paint.ANTI_ALIAS_FLAG);
        matrixP.setTypeface(android.graphics.Typeface.MONOSPACE);
        matrixP.setTextSize(size * 0.016f);
        matrixP.setColor(Color.argb(120, 255, 255, 255));
        matrixP.setTextAlign(Paint.Align.CENTER);
        Path matrixArc = new Path();
        float mar = r * 0.345f;
        matrixArc.addArc(new RectF(r - mar, r - mar, r + mar, r + mar), 180, -360);
        c.drawTextOnPath("IFPI L011 · CINETV MASTER DISC · 443706-01 · DVD-9", matrixArc, 0, 0, matrixP);

        // Zone 4: Translucent Polycarbonate Clamping Hub (from r * 0.145f to r * 0.32f)
        // Clear out the center first, then fill 0.145..0.32 with semi-transparent refractive polycarbonate
        // so the tray's 12-petal rosette teeth are visible underneath real clear plastic!
        Paint clearHub = new Paint(Paint.ANTI_ALIAS_FLAG);
        clearHub.setXfermode(new android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.CLEAR));
        c.drawCircle(r, r, r * 0.32f, clearHub);

        Paint polyFill = new Paint(Paint.ANTI_ALIAS_FLAG);
        polyFill.setStyle(Paint.Style.FILL);
        polyFill.setShader(new SweepGradient(r, r,
                new int[]{
                        Color.argb(85, 225, 238, 255),
                        Color.argb(42, 160, 180, 205),
                        Color.argb(95, 245, 250, 255),
                        Color.argb(48, 140, 160, 185),
                        Color.argb(85, 225, 238, 255)
                }, null));
        c.drawCircle(r, r, r * 0.32f, polyFill);
        polyFill.setShader(null);

        // Molded clear plastic concentric clamping rings & stamper groove
        Paint plastic = new Paint(Paint.ANTI_ALIAS_FLAG);
        plastic.setStyle(Paint.Style.STROKE);
        plastic.setStrokeWidth(Math.max(1f, size * 0.0032f));
        plastic.setColor(Color.argb(115, 255, 255, 255));
        c.drawCircle(r, r, r * 0.315f, plastic);
        plastic.setColor(Color.argb(75, 0, 0, 0));
        c.drawCircle(r, r, r * 0.285f, plastic);

        // Raised 3D stacking ring at r * 0.242f (top light catch, bottom shadow)
        plastic.setStrokeWidth(Math.max(1.6f, size * 0.0055f));
        plastic.setColor(Color.argb(135, 255, 255, 255));
        c.drawArc(new RectF(r - r * 0.242f, r - r * 0.242f, r + r * 0.242f, r + r * 0.242f), 190, 160, false, plastic);
        plastic.setColor(Color.argb(95, 0, 0, 0));
        c.drawArc(new RectF(r - r * 0.242f, r - r * 0.242f, r + r * 0.242f, r + r * 0.242f), 10, 160, false, plastic);

        // Inner clamping collar bevel at r * 0.195f
        plastic.setStrokeWidth(Math.max(1f, size * 0.0028f));
        plastic.setColor(Color.argb(95, 255, 255, 255));
        c.drawCircle(r, r, r * 0.195f, plastic);

        // Zone 5: Center Spindle Hole (15mm standard, r * 0.145f) where the tray's PUSH button pokes through
        c.drawCircle(r, r, r * 0.145f, clearHub);

        // High-gloss beveled inner rim catching specular point highlight
        Paint innerBevel = new Paint(Paint.ANTI_ALIAS_FLAG);
        innerBevel.setStyle(Paint.Style.STROKE);
        innerBevel.setStrokeWidth(Math.max(1.6f, size * 0.0045f));
        innerBevel.setShader(new SweepGradient(r, r,
                new int[]{0xFFFFFFFF, 0x45FFFFFF, 0xAA000000, 0x90FFFFFF, 0xFFFFFFFF}, null));
        c.drawCircle(r, r, r * 0.147f, innerBevel);

        // Outer clear polycarbonate rim bevel (r - size * 0.005f)
        Paint outerRim = new Paint(Paint.ANTI_ALIAS_FLAG);
        outerRim.setStyle(Paint.Style.STROKE);
        outerRim.setStrokeWidth(Math.max(1.6f, size * 0.0065f));
        outerRim.setShader(new SweepGradient(r, r,
                new int[]{0xFFF1F5F9, 0xFF64748B, 0xFFFFFFFF, 0xFF334155, 0xFFF1F5F9}, null));
        c.drawCircle(r, r, r - size * 0.004f, outerRim);

        return out;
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
