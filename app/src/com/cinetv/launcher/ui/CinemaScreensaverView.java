package com.cinetv.launcher.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.PorterDuffXfermode;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.view.View;

import com.cinetv.launcher.FontManager;
import com.cinetv.launcher.device.PerformanceProfile;
import com.cinetv.launcher.service.CinemaMoments;
import com.cinetv.launcher.service.MovieCatalog;
import com.cinetv.launcher.service.PosterCache;

import java.text.DateFormat;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/**
 * The CineTV screensaver, shared by the home screen and the system Dream. Every 14 seconds a new film
 * moment arrives: a still, one of its lines (in the viewer's language), its title in its own logo
 * lettering (TMDB title treatment) and its official tagline. Moments change like frames on a 35 mm
 * strip pulled sideways through the gate - perforations running along the edges, a little gate
 * weave and flicker - and a new frame only moves in once its still has loaded, so the previous film
 * never flashes back. The clock floats at the centre under the signature, over drifting stars.
 */
public class CinemaScreensaverView extends View {

    private static final long MOMENT_MS = 14_000L;
    private static final long ROLL_MS = 1_500L;
    private static final int STARS = 55;

    /** Theme-harmonized screensaver visual grammar (pure testable data for all 6 rooms). */
    public static final class ThemeStyle {
        public final String themeId;
        public final int canvasBg;
        public final int washTop;
        public final int washBottom;
        public final int glowAccent;
        public final int clockColor;
        public final int dateColor;
        public final int particleColor;
        public final int filmStripColor;
        public final int sprocketColor;
        public final int trimLineColor;
        public final boolean brightGallery;

        ThemeStyle(String themeId, int canvasBg, int washTop, int washBottom, int glowAccent,
                   int clockColor, int dateColor, int particleColor, int filmStripColor,
                   int sprocketColor, int trimLineColor, boolean brightGallery) {
            this.themeId = themeId;
            this.canvasBg = canvasBg;
            this.washTop = washTop;
            this.washBottom = washBottom;
            this.glowAccent = glowAccent;
            this.clockColor = clockColor;
            this.dateColor = dateColor;
            this.particleColor = particleColor;
            this.filmStripColor = filmStripColor;
            this.sprocketColor = sprocketColor;
            this.trimLineColor = trimLineColor;
            this.brightGallery = brightGallery;
        }

        public static ThemeStyle forTheme(String themeId) {
            String tid = themeId == null ? "glass" : themeId.toLowerCase(Locale.ROOT);
            switch (tid) {
                case "metal":
                    return new ThemeStyle("metal", 0xFF101319, 0x38202836, 0xEA0C0F14,
                            0xFFE6C99E, 0xFFF8FAFC, 0xFFD6B88C, 0xFFE2E8F0,
                            0xFF161A22, 0xFFD8BC92, 0x9AD8BC92, false);
                case "cinema":
                    return new ThemeStyle("cinema", 0xFF120306, 0x48380812, 0xEC0E0204,
                            0xFFF5C76B, 0xFFFFFDF5, 0xFFF5C76B, 0xFFFFDF96,
                            0xFF1C0508, 0xFFF2BA49, 0xA8F2BA49, false);
                case "closet":
                    // Off-white ("kirli beyaz") luminous gallery museum screensaver
                    return new ThemeStyle("closet", 0xFFDCD7CD, 0x44EAE6DC, 0xC8202226,
                            0xFFF5F2EB, 0xFFFFFFFF, 0xFFF3EFE6, 0xFFFFFFFF,
                            0xFFDDD8CE, 0xFF42454A, 0xCCF5F2EB, true);
                case "neon":
                    return new ThemeStyle("neon", 0xFF060714, 0x4C220B38, 0xEC050712,
                            0xFFFF4D7D, 0xFFFFF0F6, 0xFF38F2FF, 0xFF38F2FF,
                            0xFF0B0A1B, 0xFFFB5675, 0xB838F2FF, false);
                case "redcarpet":
                    return new ThemeStyle("redcarpet", 0xFF180206, 0x4E460714, 0xEE120205,
                            0xFFFFE494, 0xFFFFFFFF, 0xFFFFE494, 0xFFFFE598,
                            0xFF28040A, 0xFFFFE082, 0xBAFFE082, false);
                case "glass":
                default:
                    return new ThemeStyle("glass", 0xFF040B18, 0x400E284C, 0xEA040914,
                            0xFF7DD3FC, 0xFFFFFFFF, 0xFFBAE6FD, 0xFFB8EAFF,
                            0xFF081426, 0xFF8AD8FF, 0xA68AD8FF, false);
            }
        }
    }

    /** Everything one moment shows; built off the main thread, swapped in when complete. */
    private static final class Frame {
        CinemaMoments.Moment moment;
        Bitmap still, logo;
        String tagline;
        StaticLayout quote;
        int quoteWidth;
        float panDirX;
        float panDirY;
        /** When it became the frame on screen (its own slow push-in keeps going while it rolls out). */
        long since;
    }

    private final Paint scene = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint veil = new Paint();
    private final Paint star = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint aura = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mark = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint logoPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint film = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint hole = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint clock = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint date = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint quote = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint title = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint tagline = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Rect src = new Rect();
    private final RectF dst = new RectF();
    private final Random random = new Random();
    private final DateFormat timeFmt;
    private final DateFormat dateFmt;
    private final boolean low;

    private final float[] sx = new float[STARS], sy = new float[STARS], sv = new float[STARS], sr = new float[STARS], sa = new float[STARS];
    private final List<CinemaMoments.Moment> moments = new ArrayList<>();
    private final List<CinemaMoments.Moment> unplayedQueue = new ArrayList<>();
    private final java.util.Set<String> poolKeys = new java.util.HashSet<>();
    private final java.util.Set<String> seenFilmKeys = new java.util.HashSet<>();
    private boolean momentsLoaded = false;
    private int momentIndex;
    private Frame current, previous;
    private volatile Frame incoming;
    private long shownAt, rollStart = -1;
    private boolean loading;
    private boolean running;
    private final Bitmap signature;
    private LinearGradient veilShader;
    private int veilFor;
    private String veilTheme = "";
    private ThemeStyle themeStyle = ThemeStyle.forTheme("glass");
    private final Paint trimLinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bokehPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final RectF bokehDst = new RectF();
    private PorterDuffColorFilter cachedBokehTint;
    private int cachedBokehColor;

    public CinemaScreensaverView(Context ctx) {
        super(ctx);
        low = PerformanceProfile.tier(ctx) == PerformanceProfile.Tier.LOW;
        signature = Brand.mark(ctx);
        timeFmt = android.text.format.DateFormat.getTimeFormat(ctx);
        dateFmt = new SimpleDateFormat(android.text.format.DateFormat.getBestDateTimePattern(Locale.getDefault(), "EEEEdMMMM"), Locale.getDefault());

        clock.setTypeface(FontManager.getBlack(ctx));
        clock.setColor(Color.WHITE);
        clock.setTextAlign(Paint.Align.CENTER);
        clock.setLetterSpacing(0.04f);
        date.setTypeface(FontManager.getMedium(ctx));
        date.setColor(Color.argb(200, 226, 232, 240));
        date.setTextAlign(Paint.Align.CENTER);
        date.setLetterSpacing(0.12f);
        quote.setTypeface(FontManager.getBold(ctx));
        quote.setColor(Color.WHITE);
        title.setTypeface(FontManager.getBold(ctx));
        title.setTextAlign(Paint.Align.CENTER);
        title.setLetterSpacing(0.10f);
        tagline.setTypeface(FontManager.getMedium(ctx));
        tagline.setTextAlign(Paint.Align.CENTER);
        tagline.setTextSkewX(-0.12f);
        mark.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.SCREEN));
        film.setColor(Color.parseColor("#0A0907"));
        hole.setColor(Color.parseColor("#E9E2D0"));

        for (int i = 0; i < STARS; i++) {
            sx[i] = random.nextFloat();
            sy[i] = random.nextFloat();
            sv[i] = 0.00015f + random.nextFloat() * 0.0004f;
            sr[i] = 0.8f + random.nextFloat() * 2.2f;
            sa[i] = 0.25f + random.nextFloat() * 0.6f;
        }
    }

    private synchronized void ensureMomentsLoaded() {
        if (momentsLoaded) return;
        momentsLoaded = true;
        List<CinemaMoments.Moment> fresh = CinemaMoments.load(getContext());
        for (CinemaMoments.Moment m : fresh) {
            if (m != null && poolKeys.add(m.canonicalKey())) {
                moments.add(m);
                unplayedQueue.add(m);
            }
        }
    }

    /** A frame loaded ahead of time so the screensaver opens with its picture already there. */
    private static volatile Frame warm;
    private static volatile boolean warming;

    /** Loads the freshest unseen frame ahead of time on ALL devices (compact 960x540 on low-RAM TVs). */
    public static void warmUp(final Context context) {
        if (warm != null || warming || context == null) return;
        warming = true;
        final Context ctx = context.getApplicationContext();
        new Thread(() -> {
            try {
                List<CinemaMoments.Moment> list = CinemaMoments.load(ctx);
                if (!list.isEmpty()) {
                    Random r = new Random();
                    // Pick the freshest unseen moment from the top of the anti-repeat deck
                    Frame f = build(ctx, list.get(0), r);
                    warm = f.still != null ? f : null;
                }
            } catch (Throwable ignored) {
            } finally {
                warming = false;
            }
        }, "cinetv-saver-warm").start();
    }

    /**
     * Instantly seeds frame #1 from the already-loaded focused movie on Home so the very first
     * frame appears in 0ms with zero loading wait when the screensaver opens.
     */
    public void seedInstantFrame(Context ctx, MovieCatalog.Movie movie, Bitmap still) {
        if (movie == null || still == null || still.isRecycled()) return;
        if (warm != null && warm.still != null && !warm.still.isRecycled()) return;
        if (current != null && current.still != null && !current.still.isRecycled()) return;
        Frame f = new Frame();
        String quoteText = (movie.overview != null && !movie.overview.trim().isEmpty())
                ? movie.overview.trim() : movie.coverTitle();
        if (quoteText.length() > 110) {
            int dot = quoteText.indexOf('.');
            if (dot > 18 && dot <= 115) quoteText = quoteText.substring(0, dot + 1);
            else quoteText = quoteText.substring(0, 106).trim() + "…";
        }
        int yr = movie.year;
        f.moment = new CinemaMoments.Moment(movie.coverTitle(), yr, movie.imdbId != null ? movie.imdbId : "", "", quoteText);
        f.still = still;
        f.panDirX = 0.65f;
        f.panDirY = -0.35f;
        f.since = SystemClock.uptimeMillis();
        incoming = f;
        // Hydrate optional official title logo + tagline silently in background without blocking frame #1
        if (ctx != null && movie.imdbId != null && !movie.imdbId.isEmpty()) {
            final Context app = ctx.getApplicationContext();
            final Frame target = f;
            new Thread(() -> {
                try {
                    int tmdb = MovieCatalog.tmdbIdFromImdb(app, movie.imdbId);
                    if (tmdb > 0) {
                        String tag = MovieCatalog.taglineFor(app, tmdb);
                        if (tag != null && !tag.isEmpty()) target.tagline = tag;
                        String logoUrl = MovieCatalog.logoFor(app, tmdb);
                        if (logoUrl != null) target.logo = PosterCache.load(app, logoUrl, 720, 280);
                        postInvalidate();
                    }
                } catch (Throwable ignored) {}
            }, "cinetv-saver-seed").start();
        }
    }

    private static Frame build(Context ctx, CinemaMoments.Moment m, Random random) {
        Frame f = new Frame();
        f.moment = m;
        f.panDirX = (random.nextBoolean() ? 1f : -1f) * (0.4f + random.nextFloat() * 0.6f);
        f.panDirY = (random.nextBoolean() ? 1f : -1f) * (0.25f + random.nextFloat() * 0.45f);
        boolean lowMem = PerformanceProfile.lowMemory(ctx);
        int stillW = lowMem ? 960 : 1280;
        int stillH = lowMem ? 540 : 720;
        try {
            int tmdb = MovieCatalog.tmdbIdFromImdb(ctx, m.imdbId);
            String tag = MovieCatalog.taglineFor(ctx, tmdb);
            if (tag == null && "en".equals(Locale.getDefault().getLanguage()) && !m.fallbackTagline.isEmpty()) tag = m.fallbackTagline;
            f.tagline = tag;
            String logoUrl = MovieCatalog.logoFor(ctx, tmdb);
            if (logoUrl != null) f.logo = PosterCache.load(ctx, logoUrl, lowMem ? 640 : 900, lowMem ? 260 : 360);
            f.still = PosterCache.load(ctx, MovieCatalog.backdropFor(ctx, m.imdbId, tmdb, random.nextInt(6)), stillW, stillH);
        } catch (Throwable ignored) {
        }
        return f;
    }

    private synchronized void appendDynamicMoments(List<CinemaMoments.Moment> dyn) {
        if (dyn == null || dyn.isEmpty()) return;
        int inserted = 0;
        for (CinemaMoments.Moment m : dyn) {
            if (m == null) continue;
            String k = m.canonicalKey();
            if (!seenFilmKeys.contains(k) && poolKeys.add(k)) {
                moments.add(m);
                // Weave fresh dynamic discoveries near the front of the upcoming queue (after the next 2 items)
                int pos = Math.min(unplayedQueue.size(), 2 + inserted * 2);
                unplayedQueue.add(pos, m);
                inserted++;
            }
        }
    }

    private synchronized CinemaMoments.Moment nextMoment() {
        ensureMomentsLoaded();
        if (moments.isEmpty()) return null;
        if (unplayedQueue.isEmpty()) {
            List<CinemaMoments.Moment> pool = com.cinetv.launcher.service.ShowcaseHistory.orderFreshMoments(getContext(), new ArrayList<>(moments));
            for (CinemaMoments.Moment m : pool) {
                if (!seenFilmKeys.contains(m.canonicalKey())) {
                    unplayedQueue.add(m);
                }
            }
            if (unplayedQueue.isEmpty()) {
                seenFilmKeys.clear();
                unplayedQueue.addAll(pool);
            }
        }
        CinemaMoments.Moment chosen = unplayedQueue.remove(0);
        seenFilmKeys.add(chosen.canonicalKey());
        if (unplayedQueue.size() < 12) {
            CinemaMoments.fetchDynamicMoments(getContext(), dyn -> {
                if (dyn != null && !dyn.isEmpty()) {
                    post(() -> appendDynamicMoments(dyn));
                }
            });
        }
        return chosen;
    }

    public void start() {
        running = true;
        current = previous = null;
        rollStart = -1;
        com.cinetv.launcher.service.ThemeManager.Theme curTheme = com.cinetv.launcher.service.ThemeManager.current(getContext());
        themeStyle = ThemeStyle.forTheme(curTheme != null ? curTheme.id : "glass");
        cachedThemeAccent = themeStyle.glowAccent;
        cachedAuraShader = null;
        veilShader = null;
        film.setColor(themeStyle.filmStripColor);
        hole.setColor(themeStyle.sprocketColor);
        clock.setColor(themeStyle.clockColor);
        date.setColor(themeStyle.dateColor);
        trimLinePaint.setColor(themeStyle.trimLineColor);
        trimLinePaint.setStrokeWidth(Math.max(1.5f, UiKit.pxf(2.0f)));
        Frame w = warm;
        if (w != null && w.still != null && !w.still.isRecycled()) {
            warm = null;
            if (w.moment != null) {
                seenFilmKeys.add(w.moment.canonicalKey());
                unplayedQueue.remove(w.moment);
            }
            incoming = w;
        } else {
            warm = null;
            if (moments.isEmpty()) {
                final Context app = getContext().getApplicationContext();
                new Thread(() -> {
                    List<CinemaMoments.Moment> list = CinemaMoments.load(app);
                    post(() -> {
                        synchronized (CinemaScreensaverView.this) {
                            momentsLoaded = true;
                            for (CinemaMoments.Moment m : list) {
                                if (m != null && poolKeys.add(m.canonicalKey())) {
                                    moments.add(m);
                                    unplayedQueue.add(m);
                                }
                            }
                        }
                        if (incoming == null && current == null) prepare(nextMoment());
                    });
                }, "cinetv-saver-list").start();
            } else if (incoming == null) {
                prepare(nextMoment());
            }
        }
        CinemaMoments.fetchDynamicMoments(getContext(), dyn -> {
            if (dyn != null && !dyn.isEmpty()) {
                post(() -> appendDynamicMoments(dyn));
            }
        });
        warmUp(getContext());
        invalidate();
    }

    public void stop() {
        running = false;
    }

    /** Loads still, logo and tagline for a moment in the background; it rolls in once all are ready. */
    private void prepare(final CinemaMoments.Moment m) {
        if (m == null || loading) return;
        loading = true;
        final Context ctx = getContext();
        new Thread(() -> {
            Frame f = build(ctx, m, random);
            loading = false;
            if (f.still == null) {
                if (running) postDelayed(() -> prepare(nextMoment()), 4_000);
                return;
            }
            incoming = f;
            postInvalidate();
        }, "cinetv-saver").start();
    }

    private void prepare(final int index) {
        if (moments.isEmpty() || index < 0 || index >= moments.size()) return;
        prepare(moments.get(index));
    }

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth(), h = getHeight();
        c.drawColor(themeStyle.canvasBg);
        if (moments.isEmpty() && incoming == null && current == null) {
            drawClock(c, w, h, SystemClock.uptimeMillis());
            if (running) postInvalidateDelayed(120);
            return;
        }
        long now = SystemClock.uptimeMillis();

        // A loaded frame waits until the current one has had its time, then the strip moves.
        Frame next = incoming;
        if (next != null && rollStart < 0 && (current == null || now - shownAt >= MOMENT_MS)) {
            incoming = null;
            previous = current;
            current = next;
            current.since = now;
            shownAt = now;
            rollStart = previous == null ? -1 : now;
            if (current.moment != null) {
                com.cinetv.launcher.service.ShowcaseHistory.recordMomentShown(getContext(), current.moment.canonicalKey());
            }
        }
        if (current != null && incoming == null && !loading && now - shownAt >= MOMENT_MS - 5_000L) {
            prepare(nextMoment());
        }
        if (current == null && !loading && incoming == null) {
            prepare(nextMoment());
        }

        float roll = rollStart < 0 ? 1f : Math.min(1f, (now - rollStart) / (float) ROLL_MS);
        if (roll >= 1f) {
            rollStart = -1;
            previous = null;
        }
        float t = easeInOut(roll);

        if (previous != null && roll < 1f) {
            // The strip: both frames shrink a little into the film, slide one frame-width left.
            float gap = h * 0.06f;
            float pull = (w + gap) * t;
            float shrink = 1f - 0.10f * (float) Math.sin(Math.PI * roll);
            float weave = (float) Math.sin(now * 0.05) * h * 0.002f;
            c.save();
            c.translate(w / 2f, h / 2f + weave);
            c.scale(shrink, shrink);
            c.translate(-w / 2f, -h / 2f);
            drawFrame(c, previous, -pull, w, h, 1f);
            drawFrame(c, current, w + gap - pull, w, h, 1f);
            // Frame line between the two pictures.
            c.drawRect(w - pull, -h, w + gap - pull, h * 2, film);
            c.restore();
            drawPerforations(c, w, h, pull * shrink, (float) Math.sin(Math.PI * roll));
            // Projector flicker.
            int flicker = (int) (18 * Math.sin(Math.PI * roll) * (0.6 + 0.4 * random.nextFloat()));
            c.drawColor(Color.argb(flicker, 255, 246, 225));
        } else if (current != null) {
            float fadeIn = shownAt > 0 && previous == null && now - shownAt < 900 ? (now - shownAt) / 900f : 1f;
            drawFrame(c, current, 0, w, h, fadeIn);
        }

        if (!low) drawStars(c, w, h, now);
        drawClock(c, w, h, now);

        if (running) {
            if (low && roll >= 1f) postInvalidateDelayed(100);
            else postInvalidateOnAnimation();
        }
    }

    /** One moment, drawn as a full-screen frame shifted by {@code dx}. */
    private void drawFrame(Canvas c, Frame f, float dx, int w, int h, float alpha) {
        if (f == null) return;
        c.save();
        c.translate(dx, 0);
        Bitmap b = f.still;
        long age = SystemClock.uptimeMillis() - f.since;
        if (b != null) {
            // Serene Apple TV Aerial Ken Burns slow drift + gentle zoom (zero allocations)
            float prog = Math.min(1f, age / (float) MOMENT_MS);
            float zoom = 1.05f + 0.045f * prog;
            float s = Math.max(w / (float) b.getWidth(), h / (float) b.getHeight()) * zoom;
            float bw = b.getWidth() * s, bh = b.getHeight() * s;
            float maxPanX = Math.max(0f, (bw - w) * 0.35f);
            float maxPanY = Math.max(0f, (bh - h) * 0.30f);
            float panX = (prog - 0.5f) * maxPanX * f.panDirX;
            float panY = (prog - 0.5f) * maxPanY * f.panDirY;
            src.set(0, 0, b.getWidth(), b.getHeight());
            dst.set((w - bw) / 2f + panX, (h - bh) / 2f + panY, (w + bw) / 2f + panX, (h + bh) / 2f + panY);
            scene.setAlpha((int) (alpha * 168));
            c.drawBitmap(b, src, dst, scene);
        }
        if (veilShader == null || veilFor != h || !themeStyle.themeId.equals(veilTheme)) {
            veilShader = new LinearGradient(0, 0, 0, h,
                    new int[]{themeStyle.washTop, Color.TRANSPARENT, themeStyle.washBottom},
                    new float[]{0f, 0.36f, 1f}, Shader.TileMode.CLAMP);
            veilFor = h;
            veilTheme = themeStyle.themeId;
        }
        veil.setShader(veilShader);
        c.drawRect(0, 0, w, h, veil);

        // Theme-matched architectural top & bottom framing accent hairline
        float inset = h * 0.022f;
        trimLinePaint.setAlpha((int) (alpha * 155));
        c.drawLine(w * 0.10f, inset, w * 0.90f, inset, trimLinePaint);
        c.drawLine(w * 0.16f, h - inset, w * 0.84f, h - inset, trimLinePaint);

        int a = (int) (alpha * 245);
        int qw = (int) (w * 0.78f);
        if (f.quote == null || f.quoteWidth != qw) {
            quote.setTextSize(h * 0.040f);
            quote.setShadowLayer(22f, 0, 4f, Color.argb(240, 0, 0, 0));
            String rawQ = (f.moment != null && f.moment.quote != null) ? f.moment.quote.trim() : "";
            if (rawQ.isEmpty() && f.tagline != null) rawQ = f.tagline.trim();
            if (rawQ.isEmpty() && f.moment != null) rawQ = f.moment.film;
            String q = rawQ.isEmpty() ? "" : (rawQ.startsWith("“") ? rawQ : "“" + rawQ + "”");
            f.quote = StaticLayout.Builder.obtain(q, 0, q.length(), quote, qw)
                    .setAlignment(Layout.Alignment.ALIGN_CENTER).setLineSpacing(h * 0.006f, 1f).setMaxLines(3).build();
            f.quoteWidth = qw;
        }
        float cx = w / 2f, bottom = h * 0.90f;
        float tagH = f.tagline != null ? h * 0.045f : 0f;
        float titleH = f.logo != null ? h * 0.085f : h * 0.035f;
        float qTop = bottom - tagH - titleH - h * 0.03f - f.quote.getHeight();
        quote.setAlpha(a);
        c.save();
        c.translate(w * 0.11f, qTop);
        f.quote.draw(c);
        c.restore();

        float titleTop = qTop + f.quote.getHeight() + h * 0.022f;
        if (f.logo != null) {
            // The film's own title lettering.
            float lh = titleH, lw = lh * f.logo.getWidth() / (float) f.logo.getHeight();
            if (lw > w * 0.34f) {
                lw = w * 0.34f;
                lh = lw * f.logo.getHeight() / (float) f.logo.getWidth();
            }
            dst.set(cx - lw / 2f, titleTop + (titleH - lh) / 2f, cx + lw / 2f, titleTop + (titleH + lh) / 2f);
            logoPaint.setAlpha(a);
            c.drawBitmap(f.logo, null, dst, logoPaint);
        } else {
            title.setTextSize(h * 0.021f);
            int tr = Math.min(255, Math.round(Color.red(cachedThemeAccent) * 0.58f + 245 * 0.42f));
            int tg = Math.min(255, Math.round(Color.green(cachedThemeAccent) * 0.58f + 245 * 0.42f));
            int tb = Math.min(255, Math.round(Color.blue(cachedThemeAccent) * 0.58f + 250 * 0.42f));
            title.setColor(Color.argb(a * 225 / 245, tr, tg, tb));
            title.setShadowLayer(18f, 0, 3f, Color.argb(238, 0, 0, 0));
            c.drawText(f.moment.film.toUpperCase(Locale.getDefault()) + "  ·  " + f.moment.year, cx, titleTop + titleH * 0.75f, title);
        }
        if (f.tagline != null) {
            tagline.setTextSize(h * 0.022f);
            tagline.setColor(Color.argb(a * 200 / 245, 226, 232, 240));
            tagline.setShadowLayer(14f, 0, 2f, Color.argb(230, 0, 0, 0));
            c.drawText(f.tagline, cx, titleTop + titleH + h * 0.034f, tagline);
        }
        c.restore();
    }

    /** Film edges with sprocket holes, running with the strip; they appear only while it moves. */
    private void drawPerforations(Canvas c, int w, int h, float travel, float presence) {
        if (presence <= 0.01f) return;
        float band = h * 0.075f * presence;
        film.setAlpha(255);
        c.drawRect(0, 0, w, band, film);
        c.drawRect(0, h - band, w, h, film);
        float holeW = h * 0.022f, holeH = band * 0.46f, pitch = h * 0.045f;
        float start = -((travel % pitch) + pitch);
        hole.setAlpha((int) (200 * presence));
        for (float x = start; x < w + pitch; x += pitch) {
            float top = (band - holeH) / 2f;
            dst.set(x, top, x + holeW, top + holeH);
            c.drawRoundRect(dst, holeW * 0.22f, holeW * 0.22f, hole);
            dst.set(x, h - band + top, x + holeW, h - band + top + holeH);
            c.drawRoundRect(dst, holeW * 0.22f, holeW * 0.22f, hole);
        }
    }

    private void drawStars(Canvas c, int w, int h, long now) {
        int pr = Color.red(themeStyle.particleColor);
        int pg = Color.green(themeStyle.particleColor);
        int pb = Color.blue(themeStyle.particleColor);
        if (cachedBokehTint == null || cachedBokehColor != themeStyle.particleColor) {
            cachedBokehColor = themeStyle.particleColor;
            cachedBokehTint = new PorterDuffColorFilter(Color.rgb(pr, pg, pb), PorterDuff.Mode.SRC_IN);
        }
        Bitmap orb = SpatialEnvironment.bokehOrbSprite();
        for (int i = 0; i < STARS; i++) {
            sy[i] -= sv[i];
            if (sy[i] < 0) {
                sy[i] = 1f;
                sx[i] = random.nextFloat();
            }
            float tw = (float) (Math.sin(now * 0.002 + i) * 0.32 + 0.68);
            float px = sx[i] * w;
            float py = sy[i] * h;
            if (orb != null && i < 10) {
                float rad = sr[i] * 14f;
                bokehPaint.setAlpha((int) (sa[i] * tw * 105));
                bokehPaint.setColorFilter(cachedBokehTint);
                bokehDst.set(px - rad, py - rad, px + rad, py + rad);
                c.drawBitmap(orb, null, bokehDst, bokehPaint);
            } else {
                star.setColor(Color.argb((int) (sa[i] * tw * 235), pr, pg, pb));
                c.drawCircle(px, py, sr[i], star);
            }
        }
    }

    private void drawClock(Canvas c, int w, int h, long now) {
        float cx = w / 2f, cy = h * 0.29f;
        float logoSize = Math.min(w, h) * 0.14f;
        // Serene Apple TV Aerial moonlit glow harmonized with active room accent (never rainbow RGB cycling)
        if (cachedAuraShader == null || cachedAuraW != w || cachedAuraH != h) {
            cachedAuraW = w;
            cachedAuraH = h;
            int moonGlow = Color.rgb(
                    Math.round(255 * 0.64f + Color.red(cachedThemeAccent) * 0.36f),
                    Math.round(255 * 0.64f + Color.green(cachedThemeAccent) * 0.36f),
                    Math.round(255 * 0.64f + Color.blue(cachedThemeAccent) * 0.36f));
            cachedAuraShader = new RadialGradient(cx, cy, logoSize * 1.55f,
                    new int[]{UiKit.withAlpha(moonGlow, 0x26), UiKit.withAlpha(moonGlow, 0x0C), Color.TRANSPARENT},
                    new float[]{0f, 0.58f, 1f}, Shader.TileMode.CLAMP);
            aura.setShader(cachedAuraShader);
        }
        c.drawCircle(cx, cy, logoSize * 1.55f, aura);
        mark.setAlpha((int) ((Math.sin(now * 0.0008) * 0.05 + 0.58) * 255));
        dst.set(cx - logoSize / 2f, cy - logoSize / 2f, cx + logoSize / 2f, cy + logoSize / 2f);
        c.drawBitmap(signature, null, dst, mark);

        long wallSec = System.currentTimeMillis() / 1000L;
        if (wallSec != cachedWallSec || cachedTimeStr == null || cachedDateStr == null) {
            cachedWallSec = wallSec;
            clockDate.setTime(wallSec * 1000L);
            cachedTimeStr = timeFmt.format(clockDate);
            cachedDateStr = dateFmt.format(clockDate).toUpperCase(Locale.getDefault());
        }
        clock.setTextSize(h * 0.078f);
        clock.setShadowLayer(28f, 0, 5f, Color.argb(175, 0, 0, 0));
        float clockY = cy + logoSize / 2f + h * 0.088f;
        c.drawText(cachedTimeStr, cx, clockY, clock);
        date.setTextSize(h * 0.0185f);
        c.drawText(cachedDateStr, cx, clockY + h * 0.042f, date);

        if (now - specialAt > 10_000L) {
            specialAt = now;
            special = com.cinetv.launcher.service.SpecialDay.today(getContext());
        }
        com.cinetv.launcher.service.SpecialDay sDay = special;
        if (sDay != null) {
            specialText.set(date);
            specialText.setTextSize(h * 0.021f);
            specialText.setColor(sDay.mourning ? 0xFFCBD5E1 : 0xFFFCA5A5);
            specialText.setTextAlign(Paint.Align.LEFT);
            float tw = specialText.measureText(sDay.title);
            float ih = h * 0.026f, iw = ih * SpecialDayArt.aspect(sDay.icon), gap = h * 0.012f;
            float x0 = cx - (iw + gap + tw) / 2f, base = clockY + h * 0.082f;
            specialBox.set(x0, base - ih * 0.85f, x0 + iw, base + ih * 0.15f);
            SpecialDayArt.draw(c, specialIcon, sDay.icon, sDay.accent, specialBox);
            c.drawText(sDay.title, x0 + iw + gap, base, specialText);
        }
    }

    private final Date clockDate = new Date();
    private int cachedAuraW = -1, cachedAuraH = -1, cachedThemeAccent = 0xFF7DD3FC;
    private RadialGradient cachedAuraShader;
    private long cachedWallSec = -1L;
    private String cachedTimeStr, cachedDateStr;
    private final Paint specialText = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint specialIcon = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF specialBox = new RectF();
    private com.cinetv.launcher.service.SpecialDay special;
    private long specialAt = -1_000_000L;

    private static float easeInOut(float x) {
        return x < 0.5f ? 4 * x * x * x : 1 - (float) Math.pow(-2 * x + 2, 3) / 2;
    }
}
