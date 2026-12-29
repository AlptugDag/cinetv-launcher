package com.cinetv.launcher.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.os.Handler;
import android.os.Looper;
import android.view.KeyEvent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;

import com.cinetv.launcher.device.PerformanceProfile;
import com.cinetv.launcher.service.MovieCatalog;
import com.cinetv.launcher.service.MovieCatalog.Movie;
import com.cinetv.launcher.service.PosterCache;
import com.cinetv.launcher.service.Prefs;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The film shelf: a row of DVD cases in a cover-flow. The focused case comes forward (1.30x),
 * turns to face the viewer and lights the room in its colour; its neighbours step back
 * (0.94 / 0.80 / 0.68) and turn their spines towards you like a real collection. With Spatial HUD
 * on, the resting shelf bends along a gentle cylinder.
 *
 * The shelf is a single focusable view that handles left/right itself, so moving along it is one
 * animated value rather than a chain of focus changes. Off-screen cases are not drawn.
 */
public class PosterShelf extends FrameLayout {

    public interface Listener {
        void onOpen(Movie movie, DvdCaseView view);
        void onFocusCase(DvdCaseView view, int accent);
        boolean onEdge(int keyCode);

        /** The focus is a few cases from the end of the row: a search may bring more. */
        default void onNearEnd() {
        }
    }

    public interface MotionListener {
        void onMotion(float lean);
    }
    private MotionListener motionListener;
    public void setMotionListener(MotionListener l) { this.motionListener = l; }

    // below the render thread: covers fill in between frames instead of competing with them
    private static final ExecutorService baker = Executors.newFixedThreadPool(Math.max(3, Math.min(6, Runtime.getRuntime().availableProcessors())), r -> new Thread(() -> {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND + android.os.Process.THREAD_PRIORITY_MORE_FAVORABLE);
        r.run();
    }, "cinetv-case-bake"));
    /** Limits simultaneous full-bitmap DVD bakes on 1-2 GB TVs so heap spikes never trigger lmkd or GC stalls. */
    private static final java.util.concurrent.Semaphore ULTRA_LOW_BAKE_GATE = new java.util.concurrent.Semaphore(1);
    private static final java.util.concurrent.Semaphore LOW_MEM_BAKE_GATE = new java.util.concurrent.Semaphore(2);
    private static final int VISIBLE_RANGE = 14;
    /** Spine logos come after the shelf, one at a time, at low priority. */
    private static final java.util.concurrent.ExecutorService logos = java.util.concurrent.Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "cinetv-spine-logos");
        t.setPriority(Thread.MIN_PRIORITY);
        return t;
    });
    private static final float SIDE_ANGLE = 62f;
    private static final float PROFILE_ANGLE = -16f;
    /** The focused case comes far forward, as if taken off the shelf (refined per active HomeLayout). */
    private static final float FOCUS_SCALE = 1.54f;
    private static final long SWAY_AFTER_MS = 650L, SWAY_MS = 14000L;
    private float layoutFocusScale = FOCUS_SCALE;
    private float layoutStep1Factor = 1.20f;
    private float layoutStepNMaxFactor = 0.50f;
    private float layoutSpanRatio = 0.48f;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final List<Movie> movies = new ArrayList<>();
    private final List<DvdCaseView> cases = new ArrayList<>();
    private final int caseW;
    private final int glowPad;
    private Listener listener;
    private int index;
    private float focusPos;
    private int targetPos;
    private ValueAnimator anim;
    private long lastStepMs = 0L;
    private int generation;
    private boolean spatial;
    private boolean asCases;
    private boolean circular = true;
    /** Lean of the whole row while moving (degrees), from the shelf's velocity: cases sway like real boxes. */
    private float lean;
    private float lastPos;
    private long lastFrameNs;
    /** Continuous elapsed time (seconds) for the slow, infinite 3-axis oscillation of the focused case. */
    private float sway;
    private long swayStartNs;
    private ValueAnimator swayAnim;
    private boolean lowProfile;
    private final Runnable startSway = this::sway;
    private final Runnable prefetchRunnable = () -> {
        if (index >= 0 && index < movies.size()) {
            final Movie m = movies.get(index);
            final Context app = getContext().getApplicationContext();
            new Thread(() -> {
                try {
                    if (Prefs.trailerMoments(app) && PerformanceProfile.canPreloadTrailer(app)) {
                        MovieCatalog.prefetchTrailer(app, m);
                        if (m.backdropUrl != null && !m.backdropUrl.isEmpty()) {
                            PosterCache.load(app, m.backdropUrl, 800, 450);
                        }
                    }
                    MovieCatalog.details(app, m);
                } catch (Throwable ignored) {
                }
            }, "cinetv-shelf-prefetch").start();
        }
    };

    private int bakeWidth() {
        float scale = PerformanceProfile.caseTextureScale(getContext());
        return Math.max(120, Math.round(caseW * scale));
    }

    private int bakeHeight() {
        return Math.max(170, Math.round(bakeWidth() / DvdCase.ASPECT));
    }

    private java.util.concurrent.Semaphore bakeGateForDevice() {
        Context ctx = getContext();
        int maxConcurrent = PerformanceProfile.maxConcurrentBakersFor(
                PerformanceProfile.ultraLowRam(ctx), PerformanceProfile.lowMemory(ctx));
        if (maxConcurrent <= 1) return ULTRA_LOW_BAKE_GATE;
        if (maxConcurrent == 2) return LOW_MEM_BAKE_GATE;
        return null;
    }

    public PosterShelf(Context ctx) {
        super(ctx);
        caseW = UiKit.px(236);
        glowPad = UiKit.px(46);
        lowProfile = PerformanceProfile.lowProfile(ctx);
        // Spatial HUD does not affect the showcase shelf or the DVD boxes on it
        spatial = false;
        asCases = Prefs.dvdCases(ctx);

        setFocusable(true);
        setClipChildren(false);
        setClipToPadding(false);
        setDescendantFocusability(FOCUS_BLOCK_DESCENDANTS);
    }

    private View setBack, setFront;
    private String scene;
    private android.graphics.ColorFilter currentThemeFilter;
    private boolean shelfEntrancePlayed = true;
    private boolean waitingForReveal = false;
    private long nextCaseRevealUptimeMs = 0L;
    private static final class PosterFetch {
        final String movieKey;
        final String posterUrl;
        final java.util.concurrent.Future<Bitmap> future;

        PosterFetch(String movieKey, String posterUrl, java.util.concurrent.Future<Bitmap> future) {
            this.movieKey = movieKey;
            this.posterUrl = posterUrl;
            this.future = future;
        }
    }

    private static final class PendingReveal {
        final DvdCase dvd;
        final String movieKey;

        PendingReveal(DvdCase dvd, String movieKey) {
            this.dvd = dvd;
            this.movieKey = movieKey;
        }
    }

    private final java.util.Map<DvdCaseView, PendingReveal> pendingRevealCases = new java.util.LinkedHashMap<>();

    private Runnable readyCallback;
    private int readyTargetCount = 0;

    /** Registers a one-shot callback invoked as soon as {@code minVisibleCases} DVD cases are baked and ready. */
    public void notifyWhenReady(int minVisibleCases, Runnable onReady) {
        this.readyTargetCount = Math.max(1, minVisibleCases);
        this.readyCallback = onReady;
        if (waitingForReveal) {
            playStagedEntrance();
        }
        checkReadyCallback();
    }

    /** Counts how many DVD cases currently have baked artwork ready to display. */
    public int loadedCaseCount() {
        int loaded = 0;
        for (DvdCaseView v : cases) {
            if (v.dvdCase() != null) loaded++;
        }
        return loaded;
    }

    private void checkReadyCallback() {
        if (readyCallback == null) return;
        int need = Math.min(readyTargetCount, Math.max(1, cases.size()));
        if (loadedCaseCount() >= need) {
            Runnable cb = readyCallback;
            readyCallback = null;
            cb.run();
        }
    }

    /** True once at least one DVD case on the shelf has finished loading and is visible. */
    public boolean hasAnyLoadedCase() {
        for (DvdCaseView v : cases) {
            if (v.dvdCase() != null && v.getAlpha() > 0.05f) return true;
        }
        return false;
    }

    /** Shelf stays visible immediately from frame 1 (no black splash hold). */
    public void holdEntranceUntilReveal() {
        waitingForReveal = true;
        shelfEntrancePlayed = false;
        if (setBack != null) {
            setBack.setAlpha(1f);
            setBack.setTranslationY(0f);
        }
        if (setFront != null) {
            setFront.setAlpha(1f);
            setFront.setTranslationY(0f);
        }
    }

    /**
     * Ensures the shelf furniture is immediately visible at full opacity, and reveals any queued DVD cases
     * one by one in their shelf positions.
     */
    public void playStagedEntrance() {
        waitingForReveal = false;
        shelfEntrancePlayed = true;
        if (setBack != null) {
            setBack.animate().cancel();
            setBack.setAlpha(1f);
            setBack.setTranslationY(0f);
        }
        if (setFront != null) {
            setFront.animate().cancel();
            setFront.setAlpha(1f);
            setFront.setTranslationY(0f);
        }
        if (!pendingRevealCases.isEmpty()) {
            for (java.util.Map.Entry<DvdCaseView, PendingReveal> e : new ArrayList<>(pendingRevealCases.entrySet())) {
                PendingReveal pr = e.getValue();
                if (pr != null) scheduleCaseReveal(e.getKey(), pr.movieKey, pr.dvd);
            }
            pendingRevealCases.clear();
        }
    }

    private void scheduleCaseReveal(DvdCaseView v, String expectedKey, DvdCase dvd) {
        if (v == null || dvd == null || expectedKey == null || expectedKey.isEmpty()) return;
        int slot = cases.indexOf(v);
        if (slot < 0 || slot >= movies.size()) return;
        Movie m = movies.get(slot);
        if (!expectedKey.equals(v.boundMovieKey()) || !expectedKey.equals(movieKey(m))) return;
        long now = android.os.SystemClock.uptimeMillis();
        long startAt = Math.max(now, nextCaseRevealUptimeMs);
        long delayMs = startAt - now;
        long stepMs = PerformanceProfile.lowProfile(getContext()) ? 85L : 65L;
        nextCaseRevealUptimeMs = startAt + stepMs;
        v.setCase(dvd, delayMs);
        checkReadyCallback();
        layoutCases();
        if (slot == index && hasFocus() && listener != null) {
            listener.onFocusCase(v, dvd.accent);
        }
    }

    /** The theme's furniture around the row (curtains, a wooden shelf) and tailored cinematic lighting grade. */
    public void setTheme(String themeId, String furniture) {
        String targetScene = (furniture != null && !furniture.isEmpty()) ? furniture : (themeId != null ? themeId : "glass");
        if (!targetScene.equals(this.scene)) {
            this.scene = targetScene;
            if (setBack != null) removeView(setBack);
            if (setFront != null) removeView(setFront);
            float caseH = caseW / DvdCase.ASPECT;
            setBack = ShelfSet.back(getContext(), targetScene, caseW, caseH);
            setFront = ShelfSet.front(getContext(), targetScene, caseW, caseH);
            if (setBack instanceof ShelfSet.Layer) {
                ((ShelfSet.Layer) setBack).setSpatial(false);
            }
            if (setBack != null) {
                setBack.setAlpha(1f);
                addView(setBack, 0, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
            }
            if (setFront != null) {
                setFront.setAlpha(1f);
                addView(setFront, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
            }

            // Theme lighting color grade: tint DVD cases to match each room's aesthetic
            android.graphics.ColorMatrix grade = ShelfSet.grade(targetScene);
            currentThemeFilter = grade != null ? new android.graphics.ColorMatrixColorFilter(grade) : null;
            for (DvdCaseView cv : cases) {
                cv.setThemeFilter(currentThemeFilter);
            }
            layoutCases();
        }
        // Hardware layer on a dynamic scrolling shelf causes heavy offscreen texture overhead on TV GPUs;
        // keeping LAYER_TYPE_NONE ensures direct zero-overhead drawing of cases at 60 FPS.
        setLayerType(LAYER_TYPE_NONE, null);
    }

    public void setScene(String scene) {
        setTheme(scene, scene);
    }

    public void setListener(Listener l) {
        listener = l;
    }

    /** The frame budget changed: lay the shelf out again for it. */
    public void qualityChanged() {
        post(this::layoutCases);
    }

    /** Switches between DVD cases and plain posters; the shelf re-bakes its films. */
    public void setCaseMode(boolean cases) {
        asCases = cases;
        setMovies(new ArrayList<>(movies), circular);
    }

    /** Re-bakes visible DVD case exteriors/spines in the newly selected room's physical collector material. */
    public void rebakeForTheme() {
        if (!asCases || movies.isEmpty()) return;
        int keepIndex = index;
        setMovies(new ArrayList<>(movies), circular);
        index = Math.min(keepIndex, Math.max(0, movies.size() - 1));
        targetPos = index;
        focusPos = index;
        layoutCases();
    }

    /** Re-applies the active performance tier in place (shelf length, texture resolution, and active bake window). */
    public void refreshPerformanceProfile() {
        lowProfile = PerformanceProfile.lowProfile(getContext());
        if (movies.isEmpty()) {
            layoutCases();
            return;
        }
        int keepIndex = index;
        setMovies(new ArrayList<>(movies), circular);
        index = Math.min(keepIndex, Math.max(0, movies.size() - 1));
        targetPos = index;
        focusPos = index;
        layoutCases();
    }

    public void setSpatial(boolean on) {
        // Spatial HUD is disabled for the showcase shelf and DVD cases
        spatial = false;
        if (setBack instanceof ShelfSet.Layer) {
            ((ShelfSet.Layer) setBack).setSpatial(false);
        }
        layoutCases();
    }

    /**
     * Applies the active theme's spacious Home layout geometry to the physical DVD shelf with zero
     * extra bitmaps or allocations: adjusts hero prominence, inter-case breathing gap, and shelf span
     * while keeping every DVD case physically seated on the curved shelf deck.
     */
    public void applyLayout(com.cinetv.launcher.service.ThemeManager.HomeLayout layout) {
        if (layout == null) return;
        layoutFocusScale = layout.focusScale;
        layoutStep1Factor = layout.step1Factor;
        layoutStepNMaxFactor = layout.stepNMaxFactor;
        layoutSpanRatio = layout.spanRatio;
        lastFurnW = -1; // force physical shelf deck curve refresh to match new spacing
        layoutCases();
    }

    public int shelfHeight() {
        return Math.round(caseW / DvdCase.ASPECT * 1.46f) + glowPad;
    }

    public Movie focusedMovie() {
        return index < movies.size() ? movies.get(index) : null;
    }

    public int focusedIndex() {
        return index;
    }

    public int count() {
        return movies.size();
    }

    public List<Movie> movies() {
        return new ArrayList<>(movies);
    }

    public DvdCaseView focusedCase() {
        return index < cases.size() ? cases.get(index) : null;
    }

    /**
     * Brings focus smoothly back to the currently focused/center item on the shelf
     * without reloading, re-baking, or recreating any DVD cases.
     */
    public void focusCenter() {
        if (movies.isEmpty()) return;
        if (anim != null && anim.isRunning()) {
            anim.cancel();
            anim = null;
        }
        targetPos = index;
        focusPos = index;
        focusVel = 0f;
        lean = 0f;
        riffleEnv = 0f;
        if (!hasFocus()) {
            requestFocus();
        }
        layoutCases();
        invalidate();
        DvdCaseView v = focusedCase();
        if (v != null && listener != null && v.dvdCase() != null) {
            listener.onFocusCase(v, v.dvdCase().accent);
        }
    }

    /** Replaces the films; posters load and bake in the background, cases fill in as they arrive. */
    public void setMovies(List<Movie> list) {
        setMovies(list, true, false);
    }

    /** Search shelves can start cleanly at index 0; linear shelves never wrap bake/cull indices. */
    public void setMovies(List<Movie> list, boolean circular) {
        setMovies(list, circular, !circular);
    }

    public void setMovies(List<Movie> list, boolean circular, boolean resetFocusToFirst) {
        this.circular = circular;
        final int gen = ++generation;
        if (anim != null) { anim.cancel(); anim = null; }
        if (swayAnim != null) { swayAnim.cancel(); swayAnim = null; }
        if (hoverAnim != null) { hoverAnim.cancel(); hoverAnim = null; }
        main.removeCallbacks(startSway);
        main.removeCallbacks(prefetchRunnable);
        hoveredIndex = -1;
        pendingRevealCases.clear();
        List<Movie> safeList = new ArrayList<>();
        if (list != null) {
            for (Movie m : list) {
                if (m != null) safeList.add(m);
            }
        }
        int max = Math.min(safeList.size(), PerformanceProfile.shelfSize(getContext()));
        movies.clear();
        movies.addAll(safeList.subList(0, max));
        while (cases.size() > max) removeView(cases.remove(cases.size() - 1));
        while (cases.size() < max) {
            DvdCaseView v = new DvdCaseView(getContext(), caseW, glowPad);
            if (currentThemeFilter != null) v.setThemeFilter(currentThemeFilter);
            addView(v, new LayoutParams(v.viewWidth(), v.viewHeight()));
            cases.add(v);
        }
        for (int i = 0; i < max; i++) {
            cases.get(i).setBoundMovieKey(movieKey(movies.get(i)));
        }
        index = resetFocusToFirst ? 0 : Math.min(index, Math.max(0, max - 1));
        targetPos = index;
        focusPos = index;
        focusVel = 0f;
        lean = 0f;
        riffleEnv = 0f;
        nextCaseRevealUptimeMs = android.os.SystemClock.uptimeMillis();
        // Layout empty slots immediately so their shelf coordinates are already set before the first case finishes baking
        layoutCases();
        // Nearest the focus first (center case, then outward on both visible sides):
        // every visible case on screen is baked immediately even on low-spec TVs.
        cancelActiveJobs();
        final Context app = getContext().getApplicationContext();
        final int bw = bakeWidth();
        final int bh = bakeHeight();
        final boolean lowProf = PerformanceProfile.lowProfile(app);
        lowProfile = lowProf;
        final int activeRadius = PerformanceProfile.activeBakeWindowRadius(app);
        final List<Integer> bakeOrder = computeBakeOrder(index, max, circular);
        final List<Integer> activeOrder = new ArrayList<>(bakeOrder.size());
        for (int slot : bakeOrder) {
            if (isWithinBakeWindow(slot, index, max, circular, activeRadius)) {
                activeOrder.add(slot);
            }
        }
        final int immediateCount = lowProf ? Math.min(activeOrder.size(), 9) : activeOrder.size();
        for (int k = 0; k < immediateCount; k++) {
            final int slot = activeOrder.get(k);
            final Movie m = movies.get(slot);
            final DvdCaseView v = cases.get(slot);
            final String mKey = movieKey(m);
            final String url = m.posterUrl;
            if (url != null && !url.isEmpty() && !url.startsWith("asset:")) {
                posterJobs.put(v, new PosterFetch(mKey, url,
                        warmers.submit(() -> gen == generation ? PosterCache.load(app, url, bw, bh) : null)));
            }
        }
        for (int k = 0; k < immediateCount; k++) {
            int slot = activeOrder.get(k);
            bake(cases.get(slot), movies.get(slot), gen);
        }
        if (immediateCount < activeOrder.size()) {
            final List<DvdCaseView> deferredViews = new ArrayList<>(activeOrder.size() - immediateCount);
            final List<Movie> deferredMovies = new ArrayList<>(activeOrder.size() - immediateCount);
            for (int k = immediateCount; k < activeOrder.size(); k++) {
                int slot = activeOrder.get(k);
                deferredViews.add(cases.get(slot));
                deferredMovies.add(movies.get(slot));
            }
            main.postDelayed(() -> {
                if (gen != generation || movies.isEmpty()) return;
                for (int k = 0; k < deferredViews.size(); k++) {
                    final DvdCaseView v = deferredViews.get(k);
                    final Movie m = deferredMovies.get(k);
                    int slot = cases.indexOf(v);
                    if (slot < 0 || slot >= movies.size() || movies.get(slot) != m) continue;
                    final String mKey = movieKey(m);
                    final String url = m.posterUrl;
                    if (url != null && !url.isEmpty() && !url.startsWith("asset:")) {
                        posterJobs.put(v, new PosterFetch(mKey, url,
                                warmers.submit(() -> gen == generation ? PosterCache.load(app, url, bw, bh) : null)));
                    }
                    bake(v, m, gen);
                }
            }, 140L);
        }
        post(this::layoutCases);
        if (!movies.isEmpty() && index < movies.size() && PerformanceProfile.canPreloadTrailer(app)) {
            MovieCatalog.prefetchTrailer(getContext(), movies.get(index));
        }
    }

    /**
     * Pure deterministic slot order expanding outward from {@code focusIndex}.
     * Circular shelves expand symmetrically around the ring; linear shelves stay strictly within {@code [0, count - 1]}
     * so off-screen tail slots never steal the immediate bake budget from visible search results.
     */
    public static List<Integer> computeBakeOrder(int focusIndex, int count, boolean circular) {
        List<Integer> order = new ArrayList<>(Math.max(0, count));
        if (count <= 0) return order;
        int at = Math.max(0, Math.min(focusIndex, count - 1));
        if (circular) {
            boolean[] seen = new boolean[count];
            for (int d = 0; d <= count / 2; d++) {
                int right = Math.floorMod(at + d, count);
                if (!seen[right]) {
                    seen[right] = true;
                    order.add(right);
                }
                int left = Math.floorMod(at - d, count);
                if (!seen[left]) {
                    seen[left] = true;
                    order.add(left);
                }
            }
        } else {
            int maxDist = Math.max(at, count - 1 - at);
            order.add(at);
            for (int d = 1; d <= maxDist; d++) {
                int right = at + d;
                if (right < count) order.add(right);
                int left = at - d;
                if (left >= 0) order.add(left);
            }
        }
        return order;
    }

    /**
     * Pure visibility cull test for a DVD case on the shelf.
     * The {@code absDist > count / 2f + 0.5f} wraparound cull only applies to circular rings; on a linear
     * search shelf it would otherwise hide half of the visible cases when focused near the start.
     */
    public static boolean shouldCullCase(float centerX, float halfWidth, float shelfWidth, float absDist, int count, boolean circular) {
        if (centerX + halfWidth < 0f || centerX - halfWidth > shelfWidth) return true;
        return circular && absDist > count / 2f + 0.5f;
    }

    /**
     * Pure sliding-window check for low-RAM TVs: returns true when {@code slot} is within {@code radius}
     * steps of {@code focusIndex} (accounting for circular wrap-around). {@code radius <= 0} keeps all slots baked.
     */
    public static boolean isWithinBakeWindow(int slot, int focusIndex, int count, boolean circular, int radius) {
        if (count <= 0 || slot < 0 || slot >= count) return false;
        if (radius <= 0) return true;
        int at = Math.max(0, Math.min(focusIndex, count - 1));
        float dist = Math.abs(ShelfPosition.distance(slot, at, count, circular));
        return dist <= radius + 0.01f;
    }

    /** This row's posters, downloading in parallel (keyed by DvdCaseView identity so index shifts never cross-bind). */
    private final java.util.Map<DvdCaseView, PosterFetch> posterJobs = new java.util.concurrent.ConcurrentHashMap<>();
    /** This row's in-flight DVD case baking futures, keyed by DvdCaseView identity and cancelled on shelf replacement. */
    private final java.util.Map<DvdCaseView, java.util.concurrent.Future<?>> bakeJobs = new java.util.concurrent.ConcurrentHashMap<>();

    private void cancelActiveJobs() {
        for (java.util.concurrent.Future<?> prev : bakeJobs.values()) {
            try { prev.cancel(true); } catch (Throwable ignored) {}
        }
        bakeJobs.clear();
        for (PosterFetch prev : posterJobs.values()) {
            if (prev != null && prev.future != null) {
                try { prev.future.cancel(true); } catch (Throwable ignored) {}
            }
        }
        posterJobs.clear();
    }

    private static final ExecutorService warmers = Executors.newFixedThreadPool(
            Math.max(2, Math.min(4, Runtime.getRuntime().availableProcessors())), r -> {
        Thread t = new Thread(r, "cinetv-poster-warm");
        t.setPriority(Thread.NORM_PRIORITY - 1);
        return t;
    });

    /**
     * Blocking, off the main thread: the posters of a new row (the first {@code count}) downloaded and decoded in
     * parallel at exactly the shelf's size, so its cases appear filled instead of one by one. Waits at most waitMs.
     */
    public void warm(List<Movie> list, int count, long waitMs) {
        warm(list, count, waitMs, true);
    }

    public void warm(List<Movie> list, int count, long waitMs, boolean forCircular) {
        if (list == null || list.isEmpty()) return;
        final Context app = getContext().getApplicationContext();
        final int w = bakeWidth(), h = bakeHeight();
        List<java.util.concurrent.Future<?>> jobs = new ArrayList<>();
        // Same outward order as setMovies: search shelves start from index 0, circular shelves from current index.
        int n = Math.min(list.size(), PerformanceProfile.shelfSize(app));
        int at = forCircular ? Math.min(index, Math.max(0, n - 1)) : 0;
        List<Integer> order = computeBakeOrder(at, n, forCircular);
        int limit = Math.min(count, order.size());
        for (int k = 0; k < limit; k++) {
            final String url = list.get(order.get(k)).posterUrl;
            if (url == null || url.isEmpty() || url.startsWith("asset:")) continue;
            jobs.add(warmers.submit(() -> PosterCache.load(app, url, w, h)));
        }
        long end = android.os.SystemClock.uptimeMillis() + waitMs;
        for (java.util.concurrent.Future<?> f : jobs) {
            long left = end - android.os.SystemClock.uptimeMillis();
            if (left <= 0) break;
            try {
                f.get(left, java.util.concurrent.TimeUnit.MILLISECONDS);
            } catch (Throwable ignored) {
            }
        }
    }

    /** Drops every case image (memory is short, Home hidden); setMovies with the same films brings them back. */
    public void releaseImages() {
        generation++; // bakes still running are discarded
        cancelActiveJobs();
        for (DvdCaseView v : cases) v.setCase(null);
    }

    /** More results at the end of the row (or opposite the focused case on a circular ring); the focus stays put. */
    public void appendMovies(List<Movie> more) {
        if (more == null || more.isEmpty()) return;
        final int gen = generation;
        final Context app = getContext().getApplicationContext();
        final int bw = bakeWidth(), bh = bakeHeight();
        final int maxAppended = PerformanceProfile.maxAppendedShelf(app);
        final int activeRadius = PerformanceProfile.activeBakeWindowRadius(app);
        // Keep the focus anchored while new search results are added.
        if (anim == null || !anim.isRunning()) {
            targetPos = index;
            focusPos = index;
        }
        java.util.Set<String> have = new java.util.HashSet<>();
        for (Movie m : movies) have.add(movieKey(m));
        int added = 0;
        List<DvdCaseView> addedViews = new ArrayList<>();
        for (Movie m : more) {
            if (movies.size() >= maxAppended || !have.add(movieKey(m))) continue;
            int insertAt = circular && movies.size() >= 4
                    ? Math.floorMod(index + movies.size() / 2, movies.size())
                    : movies.size();
            DvdCaseView v = new DvdCaseView(getContext(), caseW, glowPad);
            v.setBoundMovieKey(movieKey(m));
            if (currentThemeFilter != null) v.setThemeFilter(currentThemeFilter);
            if (insertAt < movies.size()) {
                movies.add(insertAt, m);
                cases.add(insertAt, v);
                addView(v, new LayoutParams(v.viewWidth(), v.viewHeight()));
                if (insertAt <= index) {
                    index++;
                    focusPos += 1f;
                    targetPos += 1f;
                }
            } else {
                movies.add(m);
                cases.add(v);
                addView(v, new LayoutParams(v.viewWidth(), v.viewHeight()));
            }
            addedViews.add(v);
            added++;
        }
        if (added > 0) {
            for (DvdCaseView v : addedViews) {
                int slot = cases.indexOf(v);
                if (slot < 0 || slot >= movies.size()) continue;
                if (!isWithinBakeWindow(slot, index, movies.size(), circular, activeRadius)) continue;
                final Movie m = movies.get(slot);
                final String mKey = movieKey(m);
                final String url = m.posterUrl;
                if (url != null && !url.isEmpty() && !url.startsWith("asset:")) {
                    posterJobs.put(v, new PosterFetch(mKey, url,
                            warmers.submit(() -> gen == generation ? PosterCache.load(app, url, bw, bh) : null)));
                }
                bake(v, m, gen);
            }
            post(this::layoutCases);
        }
    }

    /** Stable identity key for a film/series used to bind DVD case views to their exact movie. */
    public static String movieKey(Movie m) {
        if (m == null) return "";
        return m.tmdbId > 0 ? "tmdb:" + m.tmdbId : (m.imdbId != null && !m.imdbId.isEmpty() ? m.imdbId : (m.title + "|" + m.year).toLowerCase(java.util.Locale.ROOT));
    }

    /**
     * Pure guard verifying that an asynchronously baked DVD case still belongs to the view's
     * current generation, movie identity key, and resolved poster URL before rendering.
     */
    public static boolean canBindBakedCase(int currentGen, int expectedGen,
                                           String boundKey, String bakedKey,
                                           String currentUrl, String bakedUrl) {
        if (currentGen != expectedGen) return false;
        if (boundKey == null || boundKey.isEmpty() || !boundKey.equals(bakedKey)) return false;
        String cur = currentUrl == null ? "" : currentUrl.trim();
        String bak = bakedUrl == null ? "" : bakedUrl.trim();
        return cur.isEmpty() || bak.isEmpty() || cur.equals(bak);
    }

    private void bake(final DvdCaseView v, final Movie m, final int gen) {
        if (v == null || m == null) return;
        final String expectedKey = movieKey(m);
        v.setBoundMovieKey(expectedKey);
        // the slot stays empty until its own case is ready, then the case is placed on the shelf (no blank shells)
        v.setCase(null);
        final String initialUrl = m.posterUrl == null ? "" : m.posterUrl;
        final PosterFetch fetchEntry = posterJobs.remove(v);
        final java.util.concurrent.Future<Bitmap> fetch =
                (fetchEntry != null && expectedKey.equals(fetchEntry.movieKey) && initialUrl.equals(fetchEntry.posterUrl))
                        ? fetchEntry.future : null;
        final int targetW = bakeWidth();
        final int targetH = bakeHeight();
        final int targetGlow = Math.max(16, Math.round(glowPad * (targetW / (float) Math.max(1, caseW))));
        final java.util.concurrent.Semaphore gate = bakeGateForDevice();
        final int colorSeed = Math.abs(expectedKey.hashCode());
        java.util.concurrent.Future<?> prevBake = bakeJobs.put(v, baker.submit(() -> {
            boolean acquired = false;
            try {
                if (gen != generation) return;
                Bitmap poster = null;
                if (fetch != null) {
                    try {
                        poster = fetch.get(10, java.util.concurrent.TimeUnit.SECONDS); // downloaded in parallel, returned directly
                    } catch (Throwable ignored) {
                    }
                }
                if (gen != generation) return;
                if (gate != null) {
                    gate.acquire();
                    acquired = true;
                }
                if (gen != generation) return;
                if (poster == null || poster.isRecycled()) {
                    poster = loadMoviePoster(m, targetW, targetH);
                }
                if (poster == null && gen == generation) {
                    if (MovieCatalog.ensurePoster(getContext().getApplicationContext(), m)) {
                        poster = loadMoviePoster(m, targetW, targetH);
                    }
                }
                if (gen != generation) return;
                final String bakedUrl = m.posterUrl == null ? "" : m.posterUrl;
                int accent = AppArtwork.sampleDistinctPosterColor(poster, 0, colorSeed);
                final DvdCase dvd = DvdCase.bake(getContext(), poster, m.coverTitle(), m.year, accent, targetW, targetH, targetGlow, asCases);
                final boolean needRetry = !dvd.hasPoster;
                main.post(() -> {
                    int currentSlot = cases.indexOf(v);
                    if (currentSlot < 0 || currentSlot >= movies.size() || movies.get(currentSlot) != m) return;
                    if (!canBindBakedCase(generation, gen, v.boundMovieKey(), expectedKey, m.posterUrl, bakedUrl)) return;
                    int radius = PerformanceProfile.activeBakeWindowRadius(getContext());
                    if (radius > 0 && !isWithinBakeWindow(currentSlot, index, movies.size(), circular, radius + 2)) {
                        return;
                    }
                    if (waitingForReveal) {
                        pendingRevealCases.put(v, new PendingReveal(dvd, expectedKey));
                    } else {
                        scheduleCaseReveal(v, expectedKey, dvd);
                    }
                    if (needRetry) {
                        scheduleMissingPosterRetry(v, m, gen, 1);
                    }
                });
            } catch (OutOfMemoryError oom) {
                PosterCache.trimMemory();
            } catch (Throwable ignored) {
            } finally {
                if (acquired) gate.release();
                bakeJobs.remove(v);
            }
        }));
        if (prevBake != null) {
            try { prevBake.cancel(true); } catch (Throwable ignored) {}
        }
    }

    /**
     * Low-RAM sliding window: evicts decoded DVD bitmaps far off-screen and lazily bakes newly entered
     * slots around {@code index} so even 24-36 item search/genre shelves never hold more than a handful of cases in RAM.
     */
    private void syncBakeWindow() {
        int n = Math.min(movies.size(), cases.size());
        if (n == 0) return;
        int radius = PerformanceProfile.activeBakeWindowRadius(getContext());
        if (radius <= 0) return;
        int evictRadius = radius + 2;
        final int gen = generation;
        for (int i = 0; i < n; i++) {
            if (!isWithinBakeWindow(i, index, n, circular, evictRadius)) {
                DvdCaseView v = cases.get(i);
                if (v.dvdCase() != null) {
                    v.setCase(null);
                }
                pendingRevealCases.remove(v);
                java.util.concurrent.Future<?> b = bakeJobs.remove(v);
                if (b != null) {
                    try { b.cancel(true); } catch (Throwable ignored) {}
                }
                PosterFetch p = posterJobs.remove(v);
                if (p != null && p.future != null) {
                    try { p.future.cancel(true); } catch (Throwable ignored) {}
                }
            }
        }
        List<Integer> order = computeBakeOrder(index, n, circular);
        for (int slot : order) {
            if (!isWithinBakeWindow(slot, index, n, circular, radius)) continue;
            DvdCaseView v = cases.get(slot);
            if (v.dvdCase() == null && !bakeJobs.containsKey(v)) {
                bake(v, movies.get(slot), gen);
            }
        }
    }

    private Bitmap loadMoviePoster(Movie m, int w, int h) {
        if (m == null || m.posterUrl == null || m.posterUrl.isEmpty()) return null;
        return m.posterUrl.startsWith("asset:")
                ? PosterCache.decodeAsset(getContext(), m.posterUrl.substring(6), w, h)
                : PosterCache.load(getContext(), m.posterUrl, w, h);
    }

    private void scheduleMissingPosterRetry(final DvdCaseView v, final Movie m, final int gen, final int attempt) {
        if (v == null || m == null || attempt > 4 || gen != generation) return;
        final String expectedKey = movieKey(m);
        long delayMs = attempt * 3500L;
        main.postDelayed(() -> {
            if (gen != generation) return;
            int currentSlot = cases.indexOf(v);
            if (currentSlot < 0 || currentSlot >= movies.size() || movies.get(currentSlot) != m) return;
            if (!expectedKey.equals(v.boundMovieKey())) return;
            int radius = PerformanceProfile.activeBakeWindowRadius(getContext());
            if (radius > 0 && !isWithinBakeWindow(currentSlot, index, movies.size(), circular, radius)) return;
            if (v.dvdCase() != null && v.dvdCase().hasPoster) return;
            final int targetW = bakeWidth();
            final int targetH = bakeHeight();
            final int targetGlow = Math.max(16, Math.round(glowPad * (targetW / (float) Math.max(1, caseW))));
            final java.util.concurrent.Semaphore gate = bakeGateForDevice();
            final int colorSeed = Math.abs(expectedKey.hashCode());
            baker.execute(() -> {
                boolean acquired = false;
                try {
                    if (gen != generation) return;
                    if (gate != null) {
                        gate.acquire();
                        acquired = true;
                    }
                    if (gen != generation) return;
                    MovieCatalog.ensurePoster(getContext().getApplicationContext(), m);
                    Bitmap poster = loadMoviePoster(m, targetW, targetH);
                    if (gen != generation) return;
                    if (poster == null) {
                        main.post(() -> scheduleMissingPosterRetry(v, m, gen, attempt + 1));
                        return;
                    }
                    final String bakedUrl = m.posterUrl == null ? "" : m.posterUrl;
                    int accent = AppArtwork.sampleDistinctPosterColor(poster, 0, colorSeed);
                    final DvdCase dvd = DvdCase.bake(getContext(), poster, m.coverTitle(), m.year, accent, targetW, targetH, targetGlow, asCases);
                    main.post(() -> {
                        int slotNow = cases.indexOf(v);
                        if (slotNow < 0 || slotNow >= movies.size() || movies.get(slotNow) != m) return;
                        if (!canBindBakedCase(generation, gen, v.boundMovieKey(), expectedKey, m.posterUrl, bakedUrl)) return;
                        v.setCase(dvd, 0L);
                        layoutCases();
                        if (slotNow == index && hasFocus() && listener != null) {
                            listener.onFocusCase(v, dvd.accent);
                        }
                    });
                } catch (OutOfMemoryError oom) {
                    PosterCache.trimMemory();
                } catch (Throwable ignored) {
                } finally {
                    if (acquired) gate.release();
                }
            });
        }, delayMs);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w > 0 && h > 0) layoutCases();
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        super.onLayout(changed, l, t, r, b);
        layoutCases();
    }

    private float focusBlend = 0f;
    private ValueAnimator focusBlendAnim;

    /**
     * Pure progressive aperture Depth-of-Field curve for the DVD shelf:
     * center focused case (absDist == 0) is 100% razor-sharp (0f); neighbors progressively
     * fall into soft near-field defocus and outer edge cases become deeply blurred (1.0f bokeh).
     */
    public static float computeShelfDepthBlur(float absDist, float hover, float focusBlend) {
        if (absDist <= 0.08f) return 0f;
        float fb = Math.max(0f, Math.min(1f, focusBlend));
        float reach = 3.05f - 0.35f * fb;
        float raw = Math.max(0f, Math.min(1f, (absDist - 0.08f) / reach));
        float curved = (float) Math.pow(raw, 1.32f);
        float restScale = absDist >= 3.15f ? 1f : (0.90f + 0.10f * fb);
        return Math.max(0f, Math.min(1f, curved * restScale * (1f - Math.max(0f, Math.min(1f, hover)))));
    }

    @Override
    protected void onFocusChanged(boolean gained, int direction, android.graphics.Rect previous) {
        super.onFocusChanged(gained, direction, previous);
        stopSway();
        if (gained) {
            postDelayed(startSway, SWAY_AFTER_MS);
            if (index >= 0 && index < movies.size() && PerformanceProfile.canPreloadTrailer(getContext())) {
                MovieCatalog.prefetchTrailer(getContext(), movies.get(index));
            }
        }
        float target = gained ? 1f : 0f;
        if (focusBlendAnim != null) focusBlendAnim.cancel();
        long dur = Math.max(MotionChoreographer.reduced(getContext()) ? 90L : 340L,
                PerformanceProfile.animationMs(getContext(), gained ? 460 : 400));
        if (dur <= 20) {
            focusBlend = target;
            layoutCases();
        } else {
            focusBlendAnim = ValueAnimator.ofFloat(focusBlend, target);
            focusBlendAnim.setDuration(dur);
            focusBlendAnim.setInterpolator(MotionChoreographer.EASE_SILK);
            focusBlendAnim.addUpdateListener(a -> {
                focusBlend = Math.max(0f, Math.min(1f, (float) a.getAnimatedValue()));
                layoutCases();
            });
            focusBlendAnim.start();
        }
        DvdCaseView v = focusedCase();
        if (gained && v != null && listener != null && v.dvdCase() != null) listener.onFocusCase(v, v.dvdCase().accent);
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        int n = movies.size();
        if (n == 0) return super.onKeyDown(keyCode, event);
        switch (keyCode) {
            case KeyEvent.KEYCODE_DPAD_LEFT:
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                if (acceptStep(keyCode, event)) {
                    holding = event.getRepeatCount() > 0;
                    step(keyCode == KeyEvent.KEYCODE_DPAD_LEFT ? -1 : 1);
                }
                return true;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
                if (event.getRepeatCount() == 0 && listener != null
                        && index >= 0 && index < movies.size() && index < cases.size()) {
                    com.cinetv.launcher.device.SystemAudio.open(getContext());
                    listener.onOpen(movies.get(index), cases.get(index));
                }
                return true;
            case KeyEvent.KEYCODE_DPAD_UP:
            case KeyEvent.KEYCODE_DPAD_DOWN:
                if (event.getRepeatCount() == 0 && listener != null && listener.onEdge(keyCode)) return true;
                return true;
            default:
                break;
        }
        return super.onKeyDown(keyCode, event);
    }

    private int hoveredIndex = -1;
    private float[] hoverAmounts = new float[0];
    private ValueAnimator hoverAnim;
    private long lastHoverFrameNs;
    private float touchDownX, touchDownY;

    private void ensureHoverArray(int n) {
        if (hoverAmounts.length != n) {
            float[] next = new float[n];
            System.arraycopy(hoverAmounts, 0, next, 0, Math.min(hoverAmounts.length, n));
            hoverAmounts = next;
        }
    }

    private boolean hasAnyActiveHover() {
        if (hoveredIndex >= 0) return true;
        for (float v : hoverAmounts) {
            if (v > 0.002f) return true;
        }
        return false;
    }

    private int findCaseIndexAt(float lx, float ly) {
        int n = cases.size();
        if (n == 0 || movies.isEmpty() || !isShown()) return -1;
        int w = getWidth(), h = getHeight();
        if (lx < 0 || lx > w || ly < 0 || ly > h) return -1;

        float anchor = w * 0.5f;
        float fbClamped = Math.max(0f, Math.min(1f, focusBlend));
        computeShelfSteps(w, n, fbClamped, riffleEnv, tmpSteps);
        float step1 = tmpSteps[0];
        float stepN = tmpSteps[1];
        float caseH = caseW / DvdCase.ASPECT;
        int bestIdx = -1;
        float bestDist = Float.MAX_VALUE;

        for (int i = 0; i < n; i++) {
            DvdCaseView v = cases.get(i);
            if (v.getVisibility() != VISIBLE) continue;
            float d = ShelfPosition.distance(i, focusPos, n, circular);
            float ad = Math.abs(d);
            float near = Math.min(ad, 1f);
            float far = Math.max(0f, ad - 1f);
            float cx = asCases
                    ? anchor + Math.signum(d) * (step1 * near + stepN * far)
                    : anchor + Math.signum(d) * caseW * 0.72f * ad;
            int vh = v.getHeight() > 0 ? v.getHeight() : v.viewHeight();
            float cy = (h - vh) * 0.5f + vh * 0.5f;
            float hyst = (i == hoveredIndex) ? caseW * 0.06f : 0f;
            float halfW = (i == index ? caseW * 0.64f : caseW * 0.44f) + hyst;
            float halfH = caseH * 0.68f + hyst;
            if (Math.abs(lx - cx) <= halfW && Math.abs(ly - cy) <= halfH) {
                float dist = Math.abs(lx - cx) + (i == index ? -caseW * 0.22f : 0f) - hyst * 0.5f;
                if (dist < bestDist) {
                    bestDist = dist;
                    bestIdx = i;
                }
            }
        }
        return bestIdx;
    }

    private void setHoveredIndex(int newIdx) {
        int n = cases.size();
        if (newIdx < -1 || newIdx >= n) newIdx = -1;
        if (newIdx == hoveredIndex) return;
        hoveredIndex = newIdx;
        ensureHoverArray(n);
        if (Prefs.reduceMotion(getContext())) {
            for (int i = 0; i < hoverAmounts.length; i++) {
                hoverAmounts[i] = (i == hoveredIndex) ? 1f : 0f;
            }
            layoutCases();
            return;
        }
        startHoverLoop();
    }

    private void startHoverLoop() {
        if (hoverAnim != null && hoverAnim.isRunning()) return;
        lastHoverFrameNs = System.nanoTime();
        hoverAnim = ValueAnimator.ofFloat(0f, 1f);
        hoverAnim.setDuration(1000L);
        hoverAnim.setRepeatCount(ValueAnimator.INFINITE);
        hoverAnim.addUpdateListener(a -> {
            int n = cases.size();
            ensureHoverArray(n);
            long now = System.nanoTime();
            float dt = Math.max(0.004f, Math.min(0.050f, (now - lastHoverFrameNs) / 1e9f));
            lastHoverFrameNs = now;
            // Smooth spring-damped exponential approach (slide out a bit faster than slide back)
            float alphaIn = 1f - (float) Math.exp(-dt * 15f);
            float alphaOut = 1f - (float) Math.exp(-dt * 11f);
            boolean active = false;
            for (int i = 0; i < n; i++) {
                float target = (i == hoveredIndex) ? 1f : 0f;
                float cur = hoverAmounts[i];
                float diff = target - cur;
                if (Math.abs(diff) > 0.002f) {
                    cur += diff * (target > cur ? alphaIn : alphaOut);
                    hoverAmounts[i] = cur;
                    active = true;
                } else if (cur != target) {
                    hoverAmounts[i] = target;
                }
            }
            layoutCases();
            if (!active) {
                ValueAnimator running = hoverAnim;
                hoverAnim = null;
                if (running != null) running.cancel();
            }
        });
        hoverAnim.start();
    }

    /** Updates hover state from screen coordinates (called by AirMouse as the pointer moves). */
    public void updateAirMouseHover(int screenX, int screenY) {
        if (!isShown() || cases.isEmpty()) {
            setHoveredIndex(-1);
            return;
        }
        int[] loc = new int[2];
        getLocationOnScreen(loc);
        float lx = screenX - loc[0];
        float ly = screenY - loc[1];
        setHoveredIndex(findCaseIndexAt(lx, ly));
    }

    /** Clears any active hover state (e.g. when the pointer hides or an overlay opens). */
    public void clearHover() {
        setHoveredIndex(-1);
    }

    @Override
    public boolean dispatchHoverEvent(android.view.MotionEvent event) {
        onHoverEvent(event);
        return super.dispatchHoverEvent(event);
    }

    @Override
    public boolean onHoverEvent(android.view.MotionEvent event) {
        if (event == null) return false;
        int action = event.getActionMasked();
        if (action == android.view.MotionEvent.ACTION_HOVER_MOVE || action == android.view.MotionEvent.ACTION_HOVER_ENTER) {
            setHoveredIndex(findCaseIndexAt(event.getX(), event.getY()));
            return true;
        } else if (action == android.view.MotionEvent.ACTION_HOVER_EXIT) {
            setHoveredIndex(-1);
            return true;
        }
        return super.onHoverEvent(event);
    }

    @Override
    public boolean onTouchEvent(android.view.MotionEvent event) {
        if (event == null) return false;
        int action = event.getActionMasked();
        if (action == android.view.MotionEvent.ACTION_DOWN) {
            touchDownX = event.getX();
            touchDownY = event.getY();
            setHoveredIndex(findCaseIndexAt(touchDownX, touchDownY));
            return true;
        } else if (action == android.view.MotionEvent.ACTION_MOVE) {
            setHoveredIndex(findCaseIndexAt(event.getX(), event.getY()));
            return true;
        } else if (action == android.view.MotionEvent.ACTION_UP) {
            float dx = Math.abs(event.getX() - touchDownX);
            float dy = Math.abs(event.getY() - touchDownY);
            if (dx <= UiKit.pxf(28) && dy <= UiKit.pxf(28)) {
                int[] loc = new int[2];
                getLocationOnScreen(loc);
                return handleAirMouseClick(Math.round(loc[0] + event.getX()), Math.round(loc[1] + event.getY()));
            }
            return true;
        } else if (action == android.view.MotionEvent.ACTION_CANCEL) {
            setHoveredIndex(-1);
        }
        return super.onTouchEvent(event);
    }

    /** Handles an AirMouse click at screen coordinates (screenX, screenY): opens the center case or glides to a side case. */
    public boolean handleAirMouseClick(int screenX, int screenY) {
        int n = cases.size();
        if (n == 0 || movies.isEmpty() || !isShown()) return false;
        int[] loc = new int[2];
        getLocationOnScreen(loc);
        float lx = screenX - loc[0];
        float ly = screenY - loc[1];
        int bestIdx = findCaseIndexAt(lx, ly);
        if (bestIdx < 0) return false;
        if (!hasFocus()) requestFocus();
        if (bestIdx == index) {
            if (listener != null && index >= 0 && index < movies.size()) {
                com.cinetv.launcher.device.SystemAudio.open(getContext());
                listener.onOpen(movies.get(index), cases.get(index));
            }
            return true;
        }
        int delta = Math.round(ShelfPosition.distance(bestIdx, targetPos, n, circular));
        if (delta != 0) {
            holding = false;
            step(delta);
        }
        return true;
    }

    private int pressKey;
    private long pressAt;
    /** A held arrow: the shelf glides through films at a continuous momentum pace and case details wait for release. */
    private boolean holding;
    private float focusVel;
    private float riffleEnv;
    private final Runnable settleFocus = () -> {
        holding = false;
        syncBakeWindow();
        DvdCaseView v = focusedCase();
        if (v != null && v.dvdCase() != null && listener != null) listener.onFocusCase(v, v.dvdCase().accent);
    };

    @Override
    public boolean onKeyUp(int keyCode, KeyEvent event) {
        if (holding && (keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT)) {
            removeCallbacks(settleFocus);
            settleFocus.run();
        }
        return super.onKeyUp(keyCode, event);
    }

    /**
     * One press is one step. TV remotes send auto-repeats 100-300 ms into an ordinary press (and some
     * send the press twice), which used to skip two films: repeats count once the key has been
     * held deliberately (250 ms), and then feed continuous momentum at ~105 ms cadence.
     */
    private boolean acceptStep(int keyCode, KeyEvent e) {
        long t = e.getEventTime();
        if (e.getRepeatCount() == 0) {
            if (keyCode == pressKey && t - pressAt < 165L) return false; // the IR receiver's echo of one press
            pressKey = keyCode;
            pressAt = t;
            lastStepMs = t;
            return true;
        }
        if (keyCode != pressKey || t - e.getDownTime() < 250L || t - lastStepMs < 105L) return false;
        lastStepMs = t;
        return true;
    }

    /** Moves along the row; category shelves wrap, while growing search results stop at their ends. */
    public void step(int delta) {
        int n = cases.size();
        if (n == 0) return;
        com.cinetv.launcher.device.SystemAudio.shelfTick(getContext());
        stopSway();
        int nextTarget = ShelfPosition.target(targetPos, delta, n, circular);
        if (nextTarget == targetPos) {
            int prefetchThreshold = Math.min(14, Math.max(4, n / 3));
            if (listener != null && n - index <= prefetchThreshold) listener.onNearEnd();
            return;
        }
        targetPos = nextTarget;
        index = ShelfPosition.index(targetPos, n, circular);
        // well before the end, so new cases join the ring off screen instead of replacing the ones in view
        if (listener != null && n - index <= 14) listener.onNearEnd();
        main.removeCallbacks(prefetchRunnable);
        main.postDelayed(prefetchRunnable, lowProfile ? 450 : (holding ? 320 : 150));

        startShelfGlideLoop();

        removeCallbacks(settleFocus);
        if (holding) postDelayed(settleFocus, 340);
        else settleFocus.run();
    }

    /**
     * Continuous frame-synced physics loop: preserves velocity across held key-repeats so hold-scrolling
     * glides like a real physical carousel without start-stop stutter, then settles with critically-damped
     * spring inertia when released.
     */
    private void startShelfGlideLoop() {
        if (anim != null && anim.isRunning()) {
            return;
        }
        lastFrameNs = System.nanoTime();
        anim = ValueAnimator.ofFloat(0f, 1f);
        anim.setDuration(1000L);
        anim.setRepeatCount(ValueAnimator.INFINITE);
        anim.setInterpolator(new android.view.animation.LinearInterpolator());
        anim.addUpdateListener(a -> {
            long now = System.nanoTime();
            float dt = lastFrameNs == 0 ? 0.016f : Math.max(0.004f, Math.min(0.045f, (now - lastFrameNs) / 1e9f));
            lastFrameNs = now;

            float dist = targetPos - focusPos;
            if (holding) {
                // Continuous velocity-preserving riffle tracker: never brakes to 0 between key-repeat ticks
                float dir = Math.signum(dist);
                float cruiseFloor = Math.abs(dist) > 0.06f ? dir * 5.8f : 0f;
                float desiredVel = dist * 7.8f + cruiseFloor * 0.45f;
                desiredVel = Math.max(-11.5f, Math.min(11.5f, desiredVel));
                focusVel += (desiredVel - focusVel) * (1f - (float) Math.exp(-dt * 12f));
                focusPos += focusVel * dt;
                if (dir > 0f && focusPos > targetPos) {
                    focusPos = targetPos;
                } else if (dir < 0f && focusPos < targetPos) {
                    focusPos = targetPos;
                }
                riffleEnv += (1f - riffleEnv) * (1f - (float) Math.exp(-dt * 9.5f));
            } else {
                // Over-critically damped calm cinema spring settle for silky, unhurried D-pad glides
                float animMs = Math.max(580f, (float) PerformanceProfile.animationMs(getContext(), 820));
                float omega = 6.6f * (820f / animMs);
                float accel = (omega * omega) * dist - (2.22f * omega) * focusVel;
                focusVel += accel * dt;
                focusPos += focusVel * dt;
                riffleEnv += (0f - riffleEnv) * (1f - (float) Math.exp(-dt * 7.5f));
            }

            float targetLean = Math.max(-11.5f, Math.min(11.5f, -focusVel * 1.40f));
            lean += (targetLean - lean) * (1f - (float) Math.exp(-dt * 10.5f));
            if (motionListener != null) motionListener.onMotion(lean);

            boolean settled = !holding
                    && Math.abs(targetPos - focusPos) < 0.0015f
                    && Math.abs(focusVel) < 0.015f
                    && Math.abs(lean) < 0.05f
                    && riffleEnv < 0.004f;

            if (settled) {
                focusPos = targetPos;
                focusVel = 0f;
                lean = 0f;
                riffleEnv = 0f;
                if (motionListener != null) motionListener.onMotion(0f);
                layoutCases();
                ValueAnimator running = anim;
                anim = null;
                if (running != null) running.cancel();
                if (hasFocus()) {
                    removeCallbacks(startSway);
                    postDelayed(startSway, SWAY_AFTER_MS);
                }
            } else {
                layoutCases();
            }
        });
        anim.start();
    }

    /**
     * Once the shelf settles, the focused case performs a slow, continuous 3-axis (yaw, pitch/tilt, roll + Z-depth float)
     * gyroscopic oscillation with synchronized optical surface flare for as long as it remains focused.
     */
    private void sway() {
        if (com.cinetv.launcher.service.Prefs.reduceMotion(getContext())) return;
        if (!hasFocus() || cases.isEmpty() || !isShown()) return;
        if (swayAnim != null) swayAnim.cancel();
        swayStartNs = System.nanoTime();
        sway = 0.001f;
        swayAnim = ValueAnimator.ofFloat(0f, 1f);
        swayAnim.setDuration(SWAY_MS);
        swayAnim.setRepeatCount(ValueAnimator.INFINITE);
        swayAnim.setInterpolator(new android.view.animation.LinearInterpolator());
        swayAnim.addUpdateListener(a -> {
            sway = Math.max(0.001f, (System.nanoTime() - swayStartNs) / 1e9f);
            boolean blendSettled = (focusBlendAnim == null || !focusBlendAnim.isRunning())
                    && Math.abs(focusBlend - (hasFocus() ? 1f : 0f)) < 0.002f;
            if (blendSettled && (anim == null || !anim.isRunning()) && !hasAnyActiveHover()
                    && asCases && index >= 0 && index < cases.size()) {
                updateFocusedCaseSwayOnly();
            } else {
                layoutCases();
            }
        });
        swayAnim.start();
    }

    /** Computes the slow, continuous 3-axis (Yaw, Pitch/Tilt, Roll, Scale, X/Y float, Glint) oscillation state. */
    private void compute3dSway(float[] out) {
        // out: [0]=yawTurn, [1]=pitchTilt, [2]=rollBank, [3]=scaleBoost, [4]=shiftX, [5]=liftY, [6]=glint, [7]=drift
        if (swayAnim == null || sway <= 0f) {
            for (int k = 0; k < 8; k++) out[k] = 0f;
            return;
        }
        // Smooth raised-cosine C2 ramp-in over the first 2.2 seconds, then continuous 1.0 envelope while focused
        float ramp = Math.min(1f, sway / 2.2f);
        float env = 0.5f * (1f - (float) Math.cos(Math.PI * ramp));

        // Slow, incommensurable harmonic periods so the 3D motion feels organic, meditative, and never loops mechanically:
        // Yaw period: 13.5s (with 24.0s secondary harmonic)
        // Pitch/Tilt period: 17.5s
        // Roll period: 21.0s
        // Z-depth float period: 15.5s
        float phiYaw = (float) (2.0 * Math.PI * (sway / 13.5f));
        float phiYaw2 = (float) (2.0 * Math.PI * (sway / 24.0f));
        float phiPitch = (float) (2.0 * Math.PI * (sway / 17.5f));
        float phiRoll = (float) (2.0 * Math.PI * (sway / 21.0f));
        float phiDepth = (float) (2.0 * Math.PI * (sway / 15.5f));

        float sYaw = (float) Math.sin(phiYaw);
        float cYaw = (float) Math.cos(phiYaw);
        float sPitch = (float) Math.sin(phiPitch + 0.55f);
        float cPitch = (float) Math.cos(phiPitch + 0.55f);
        float sRoll = (float) Math.sin(phiRoll - 0.45f);

        // 1. Yaw (Y-axis horizontal turn: reveals 3D spine & sweeps front surface flare)
        out[0] = (7.8f * sYaw + 1.35f * (float) Math.sin(phiYaw2 + 0.35f)) * env;
        // 2. Pitch / Tilt (X-axis vertical nod: reveals top/bottom 3D case edges & shifts perspective horizon)
        out[1] = (4.8f * sPitch + 1.15f * cYaw) * env;
        // 3. Roll (Z-axis physical wrist bank in 3D space)
        out[2] = (2.25f * sRoll) * env;
        // 4. Z-depth breathing scale
        out[3] = (0.022f * (float) Math.sin(phiDepth - 0.30f)) * env;
        // 5. Subtle 3D spatial parallax X & levitation Y
        out[4] = UiKit.pxf(3.6f) * sYaw * env;
        out[5] = -UiKit.pxf(5.0f) * sPitch * env;
        // 6. Optical flare & diagonal specular glint locked directly to the 3D surface normal (yaw + pitch + roll)
        float normalLight = 0.5f + 0.35f * (out[0] / 9.15f) - 0.14f * (out[1] / 5.95f) + 0.08f * (out[2] / 2.25f);
        out[6] = Math.max(0f, Math.min(1f, normalLight * env));
        // 7. Cellophane wrap reflection drift coupled to 3D normal angle
        out[7] = (out[0] * 0.095f - out[1] * 0.055f + out[2] * 0.045f);
    }

    private final float[] swayState = new float[8];

    /**
     * Single canonical Y-position formula shared by both {@link #layoutCases()} and
     * {@link #updateFocusedCaseSwayOnly()} so starting or stopping the 3D sway animation
     * never causes a single-pixel vertical jump.
     */
    public static float computeCaseTranslationY(int shelfH, int caseH, float bowPx, float restSeatY,
                                                float lift, float pullArcY, float hoverSlideY, float swayLiftY,
                                                float baseOffsetPx, float liftOffsetPx, float minSwayLiftPx) {
        return (shelfH - caseH) / 2f + (baseOffsetPx - bowPx) + restSeatY
                - liftOffsetPx * lift + pullArcY + hoverSlideY + Math.max(minSwayLiftPx, swayLiftY);
    }

    private void updateFocusedCaseSwayOnly() {
        if (index < 0 || index >= cases.size()) return;
        int w = getWidth(), h = getHeight();
        DvdCaseView v = cases.get(index);
        boolean focused = hasFocus();
        float fb = Math.max(0f, Math.min(1f, focusBlend));
        float focusScale = 0.91f + (layoutFocusScale - 0.91f) * fb;
        float centerYaw = -54f + (PROFILE_ANGLE - (-54f)) * fb;
        float dim = 0.93f + 0.07f * fb;
        float lift = fb;
        float baseTilt = spatial ? (7.0f - 1.2f * lift) : 0f;
        compute3dSway(swayState);
        if (w > 0 && h > 0) {
            int vw = v.getWidth() > 0 ? v.getWidth() : v.viewWidth();
            int vh = v.getHeight() > 0 ? v.getHeight() : v.viewHeight();
            float anchor = w * 0.5f;
            float bow = spatial ? UiKit.pxf(5f) : 0f;
            float restSeatY = UiKit.pxf(2.5f) * (1f - fb);
            v.setTranslationX(anchor + swayState[4] - vw / 2f);
            v.setTranslationY(computeCaseTranslationY(h, vh, bow, restSeatY, lift, 0f, 0f, swayState[5],
                    UiKit.pxf(7f), UiKit.pxf(8f), -UiKit.pxf(3f)));
        }
        v.setGlint(swayState[6]);
        v.setRoll(swayState[2]);
        float totalYaw = centerYaw + swayState[0];
        float extraYaw = lean * 0.5f;
        v.setPose(totalYaw, baseTilt + swayState[1], focusScale + swayState[3], lift, extraYaw, dim, (totalYaw + extraYaw) > 0f, focusPos + swayState[7]);
    }

    private void stopSway() {
        removeCallbacks(startSway);
        if (swayAnim != null) {
            ValueAnimator a = swayAnim;
            swayAnim = null;
            a.cancel();
        }
        swayStartNs = 0L;
        if (sway != 0f) {
            sway = 0f;
            DvdCaseView v = focusedCase();
            if (v != null) {
                v.setGlint(0f);
                v.setRoll(0f);
            }
        }
    }

    public void pause() {
        holding = false;
        stopSway();
        removeCallbacks(settleFocus);
        main.removeCallbacks(prefetchRunnable);
        if (anim != null) {
            anim.cancel();
            anim = null;
        }
        if (hoverAnim != null) {
            hoverAnim.cancel();
            hoverAnim = null;
        }
        if (focusBlendAnim != null) {
            focusBlendAnim.cancel();
            focusBlendAnim = null;
        }
    }

    /**
     * Releases baked DVD case bitmaps while CineTV is hidden in the background behind Nuvio/YouTube on low-RAM TVs,
     * while preserving the movies list and focus index so resume() restores them seamlessly from disk cache.
     */
    public void releaseForBackgroundPlayback() {
        pause();
        pendingRevealCases.clear();
        releaseImages();
    }

    public void resume() {
        if (!movies.isEmpty() && !cases.isEmpty()) {
            int max = Math.min(movies.size(), cases.size());
            int radius = PerformanceProfile.activeBakeWindowRadius(getContext());
            boolean anyMissing = false;
            for (int i = 0; i < max; i++) {
                if (isWithinBakeWindow(i, index, max, circular, radius) && cases.get(i).dvdCase() == null) {
                    anyMissing = true;
                    break;
                }
            }
            if (anyMissing) {
                cancelActiveJobs();
                final int gen = ++generation;
                List<Integer> order = computeBakeOrder(index, max, circular);
                for (int slot : order) {
                    if (!isWithinBakeWindow(slot, index, max, circular, radius)) continue;
                    if (slot < cases.size() && cases.get(slot).dvdCase() == null) {
                        bake(cases.get(slot), movies.get(slot), gen);
                    }
                }
            }
        }
        if (hasFocus() && !cases.isEmpty() && isShown()) {
            removeCallbacks(startSway);
            postDelayed(startSway, SWAY_AFTER_MS);
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        pause();
        hoveredIndex = -1;
        super.onDetachedFromWindow();
    }

    /** Places and poses every case for the current (possibly fractional) focus position. */
    private void layoutCases() {
        int w = getWidth(), h = getHeight();
        int n = cases.size();
        if (w == 0 || h == 0) return;
        if (focusBlendAnim != null && !focusBlendAnim.isRunning()) {
            focusBlend = hasFocus() ? 1f : 0f;
        }
        float fb = Math.max(0f, Math.min(1.06f, focusBlend));
        float fbClamped = Math.max(0f, Math.min(1f, fb));
        int layoutCount = n > 0 ? n : Math.max(16, PerformanceProfile.shelfSize(getContext()));
        computeShelfSteps(w, layoutCount, fbClamped, riffleEnv, tmpSteps);
        float step1 = tmpSteps[0];
        float stepN = tmpSteps[1];
        if (n == 0) {
            updateShelfFurniture(w, h, step1, stepN);
            return;
        }
        ensureHoverArray(n);
        boolean focused = hasFocus() || fbClamped > 0.02f;
        float anchor = w * 0.5f;
        boolean light = PerformanceProfile.gpuLimited(getContext());
        float range = circular ? Math.min(VISIBLE_RANGE, n / 2f) : VISIBLE_RANGE;
        int perSide = circular ? Math.max(1, (n - 1) / 2) : VISIBLE_RANGE;

        compute3dSway(swayState);

        for (int i = 0; i < n; i++) {
            DvdCaseView v = cases.get(i);
            float d = ShelfPosition.distance(i, focusPos, n, circular);
            float ad = Math.abs(d);
            if (!asCases && ad > range + 0.8f) {
                v.setVisibility(INVISIBLE);
                continue;
            }
            int vw = v.getWidth() > 0 ? v.getWidth() : v.viewWidth();
            int vh = v.getHeight() > 0 ? v.getHeight() : v.viewHeight();
            float rawHover = hoverAmounts[i];
            float hv = rawHover * rawHover * (3f - 2f * rawHover);
            if (!asCases) {
                float t = Math.min(ad, 3f);
                float px = anchor + Math.signum(d) * caseW * 0.72f * ad;
                float sRest = interp(t, 0.94f, 0.89f, 0.82f, 0.74f);
                float sFoc = interp(t, 1.30f, 0.94f, 0.80f, 0.68f);
                float pScale = sRest + (sFoc - sRest) * fb + 0.12f * hv;
                float dRest = interp(t, 0.95f, 0.88f, 0.76f, 0.66f);
                float dFoc = interp(t, 1f, 0.90f, 0.76f, 0.64f);
                float pDim = dRest + (dFoc - dRest) * fbClamped;
                pDim += (1f - pDim) * (0.88f * hv);
                float pYaw = spatial ? Math.signum(d) * interp(t, 0f, 18f, 25f, 30f) : 0f;
                float pLift = Math.max(Math.max(0f, 1f - ad) * fbClamped, 0.65f * hv);
                v.setTranslationX(px - vw / 2f);
                v.setTranslationY((h - vh) / 2f - UiKit.pxf(24) * pLift + UiKit.pxf(8) * Math.min(ad, 2f) - UiKit.pxf(12) * hv);
                v.setTranslationZ(100f - ad * 10f + 18f * hv);
                v.setDepthBlur(computeShelfDepthBlur(ad, hv, fbClamped));
                v.setRoll(0f);
                v.setPose(pYaw, spatial ? 5.5f * (1f - pLift) : 0f, pScale, pLift, lean * 0.6f, pDim, false, focusPos);
                continue;
            }
            // Cover Flow with C2 smooth Hermite center transition and physical hold-to-scroll domino wave:
            float near = Math.min(ad, 1f);
            float smoothNear = near * near * (3f - 2f * near);
            float far = Math.max(0f, ad - 1f);
            // Smooth blend between step1 and stepN around |d|=1 so sliding cases never hit a velocity corner
            float offset = step1 * near + stepN * far;
            float hoverOutX = Math.signum(d) * caseW * 0.055f * hv * near;
            float x = anchor + Math.signum(d) * offset + hoverOutX;

            // Smooth spring-interpolated focus prominence between uniform resting shelf (0.91) and active hero (layoutFocusScale)
            float focusedTargetScale = layoutFocusScale - 0.14f * riffleEnv;
            float activeFocusScale = 0.91f + (focusedTargetScale - 0.91f) * fb;
            float waveWidth = 1f + 0.65f * riffleEnv;
            float waveT = Math.min(1f, ad / waveWidth);
            float smoothWave = waveT * waveT * (3f - 2f * waveT);
            float blendNear = smoothNear * (1f - 0.55f * riffleEnv) + smoothWave * (0.55f * riffleEnv);

            float scale = activeFocusScale + (0.86f - activeFocusScale) * blendNear - Math.min(0.08f, 0.012f * far);
            scale += (near < 0.5f ? (0.12f - 0.055f * fbClamped) : 0.135f) * hv;

            float dim = (0.96f + 0.04f * fbClamped) - 0.06f * blendNear - Math.min(0.30f, 0.048f * far);
            dim = Math.min(1f, dim + (1f - dim) * (0.90f * hv));
            float blur = computeShelfDepthBlur(ad, hv, fbClamped);
            float spatialWrap = spatial ? -Math.signum(d) * Math.min(7.5f, far * 1.8f) : 0f;
            float restCenterYaw = 0f + (PROFILE_ANGLE - 0f) * hv;
            float centerYaw = restCenterYaw + (PROFILE_ANGLE - restCenterYaw) * fbClamped;
            // Slightly open the side angle of immediate neighbors during rapid riffling so covers fan open
            float sideYaw = SIDE_ANGLE * (1f - 0.34f * hv - 0.12f * riffleEnv * (1f - Math.min(1f, far * 0.5f)));
            // Continuous signed angle transition across d=0 using d * smooth profile
            float signedBlend = Math.signum(d) * smoothNear;
            float yaw = signedBlend * sideYaw + centerYaw * (1f - smoothNear) + spatialWrap;

            float lift = Math.max((1f - blendNear) * fbClamped, (0.68f - 0.10f * fbClamped) * hv);
            // Physical shelf-pull arc: as a box leaves or enters the center slot (0 < ad < 1), it lifts slightly
            // up and tilts gently back as if fingers are pulling the case clear of the shelf rail
            float pullArc = fbClamped * (float) Math.sin(Math.PI * smoothNear) * (1f - Math.min(1f, far));
            float pullArcY = -UiKit.pxf(4.0f) * pullArc;
            float pullArcTilt = -2.4f * pullArc;
            // Subtle physical shelf-parting reaction: immediate left/right neighbors lean gently away from the pulled-out hero
            float neighborPart = (ad > 0.28f && ad < 1.85f)
                    ? fbClamped * (1f - Math.min(1f, Math.abs(ad - 1f) / 0.85f)) : 0f;
            float neighborPartYaw = Math.signum(d) * 2.6f * neighborPart * (1f - hv);
            float neighborPartX = Math.signum(d) * UiKit.pxf(4.5f) * neighborPart * (1f - hv);

            // Physical 3D domino tilt & roll as the shelf glides
            float dominoFactor = Math.max(0f, 1f - far * 0.28f);
            float dominoTilt = Math.min(4.2f, Math.abs(lean) * 0.28f) * dominoFactor;
            float dominoRoll = lean * 0.15f * dominoFactor;
            float tilt = (spatial ? (7.0f - 1.2f * lift) : 0f) + dominoTilt + pullArcTilt;
            float roll = dominoRoll;

            float turn = 0f, glint = 0.65f * hv + Math.min(0.35f, Math.abs(lean) * 0.025f) * (1f - near * 0.5f);
            float swayShiftX = 0f, swayLiftY = 0f, swayDrift = 0f;
            if (i == index && swayAnim != null) {
                turn = swayState[0];
                tilt += swayState[1];
                roll += swayState[2];
                scale += swayState[3];
                swayShiftX = swayState[4];
                swayLiftY = swayState[5];
                glint = Math.max(glint, swayState[6]);
                swayDrift = swayState[7];
            }

            float norm = Math.min(1f, ad / Math.max(1f, perSide));
            float bow = spatial ? UiKit.pxf(5f) * (1f - norm * norm) : 0f;

            float half = caseW * scale * 0.95f;
            if (shouldCullCase(x, half, w, ad, n, circular)) {
                v.setVisibility(INVISIBLE);
                continue;
            }
            v.setVisibility(VISIBLE);
            v.setTranslationX(x + neighborPartX + swayShiftX - vw / 2f);
            float hoverSlideY = -UiKit.pxf(10f) * hv;
            float restSeatY = UiKit.pxf(2.5f) * (1f - Math.max(fbClamped, hv));
            v.setTranslationY(computeCaseTranslationY(h, vh, bow, restSeatY, lift, pullArcY, hoverSlideY, swayLiftY, UiKit.pxf(7f), UiKit.pxf(8f), -UiKit.pxf(3f)));
            float centerRestBump = 10f * Math.max(0f, 1f - ad) * fbClamped;
            v.setTranslationZ(100f - ad * 10f + centerRestBump + 48f * lift + 25f * hv);
            v.setDepthBlur(blur);
            v.setGlint(glint);
            v.setRoll(roll);
            v.setSleeve(!light || ad < 1.5f || hv > 0.05f);
            float driftVal = (i == index ? focusPos + swayDrift : focusPos) + hv * 0.45f;
            float extraYaw = lean * (0.5f + 0.5f * near);
            float totalYaw = yaw + neighborPartYaw + turn;
            // Flip spine side at exact optical zero-crossing (totalYaw + extraYaw > 0f) so side texture never pops
            v.setPose(totalYaw, tilt, scale, lift, extraYaw, dim, (totalYaw + extraYaw) > 0f, driftVal);
        }
        if (setBack instanceof ShelfSet.Layer) {
            DvdCaseView fc = focusedCase();
            int bounceAccent = (fc != null && fc.dvdCase() != null) ? fc.dvdCase().accent : 0;
            ((ShelfSet.Layer) setBack).setFocusBounce(bounceAccent, focused ? 1f : 0.35f);
        }
        updateShelfFurniture(w, h, step1, stepN);
    }

    private final float[] tmpSteps = new float[2];

    /**
     * Computes center neighbor spacing ({@code out[0] = step1}) and outer row pitch ({@code out[1] = stepN}).
     * When unfocused, the center case sits close beside its neighbors while the resting row stretches
     * smoothly across the full viewport width so outer cases fill both start and end with zero empty gap.
     */
    private void computeShelfSteps(int w, int n, float fbClamped, float riffle, float[] out) {
        int perSide = circular ? Math.max(1, (n - 1) / 2) : VISIBLE_RANGE;
        float focusedStep1 = caseW * (layoutStep1Factor - 0.08f * riffle);
        float focusedStepN = Math.max(caseW * 0.30f, Math.min(caseW * layoutStepNMaxFactor,
                (w * layoutSpanRatio - focusedStep1) / Math.max(1, perSide - 1)));
        // Natural resting clearance around the -54° center case (~0.72*caseW) so it never crowds its ±62° neighbors,
        // while outer cases expand smoothly to fill both left and right screen edges with zero empty gap.
        float restStep1 = Math.max(caseW * 0.72f, Math.min(focusedStep1 * 0.68f, caseW * 0.78f));
        float restSpanRatio = Math.min(0.52f, layoutSpanRatio + 0.04f);
        float restStepN = Math.max(caseW * 0.34f, Math.min(caseW * Math.max(layoutStepNMaxFactor, 0.50f),
                (w * restSpanRatio - restStep1) / Math.max(1, perSide - 1)));
        out[0] = restStep1 + (focusedStep1 - restStep1) * fbClamped;
        out[1] = restStepN + (focusedStepN - restStepN) * fbClamped;
    }

    private final float[] tmpPt = new float[2];
    private final float[] tmpCaseX = new float[36];
    private final float[] tmpCaseY = new float[36];
    private final float[] shelfCurveX = new float[40];
    private final float[] shelfCurveY = new float[40];

    private void computeSlotContact(int w, int h, float d, float step1, float stepN, float perSide, float[] outPt) {
        float anchor = w * 0.5f;
        float caseH = caseW / DvdCase.ASPECT;
        float ad = Math.abs(d);
        float near = Math.min(ad, 1f);
        float far = Math.max(0f, ad - 1f);
        float offset = step1 * near + stepN * far;
        float sign = Math.signum(d);
        float x = anchor + sign * offset;
        float scale = 0.86f - Math.min(0.08f, 0.012f * far);
        float spatialWrap = spatial ? -sign * Math.min(7.5f, far * 1.8f) : 0f;
        float yaw = sign * SIDE_ANGLE * near + spatialWrap;
        float tilt = spatial ? 7.0f : 0f;

        float norm = Math.min(1f, ad / Math.max(1f, perSide));
        float bow = spatial ? UiKit.pxf(5f) * (1f - norm * norm) : 0f;
        float transY = (h - (caseH + glowPad * 2)) / 2f + (UiKit.pxf(5f) - bow);

        float cx = x;
        float cy = transY + (caseH + glowPad * 2) * 0.5f;

        double a = Math.toRadians(yaw);
        double b = Math.toRadians(tilt);
        float ca = (float) Math.cos(a), sa = (float) Math.sin(a);
        float cb = (float) Math.cos(b), sb = (float) Math.sin(b);
        float perspective = caseH * DvdCase.PERSPECTIVE_FACTOR;
        float hw = caseW * 0.5f, hh = caseH * 0.5f;
        float hd = asCases ? caseW * DvdCase.DEPTH * 0.5f : 0f;

        float maxPy = -Float.MAX_VALUE;
        float bestPx = cx;
        for (int k = 0; k < 4; k++) {
            float bx = (k == 0 || k == 3) ? -hw : hw;
            float bz = (k < 2) ? -hd : hd;
            DvdCase.projectPoint(cx, cy, bx, hh, bz, ca, sa, cb, sb, 1f, 0f, perspective, scale, tmpPt);
            if (tmpPt[1] > maxPy) {
                maxPy = tmpPt[1];
                bestPx = tmpPt[0];
            }
        }
        outPt[0] = bestPx;
        outPt[1] = maxPy;
    }

    private int lastFurnW = -1, lastFurnH = -1, lastFurnPerSide = -1;
    private float lastFurnStep1 = -1f, lastFurnStepN = -1f;
    private boolean lastFurnSpatial, lastFurnAsCases;
    private View lastFurnView;

    /**
     * Pure helper: symmetric slot count per side needed so the curved shelf extends smoothly
     * past both left and right viewport edges regardless of how many films are currently loaded.
     */
    public static int computeShelfCurveSlots(int shelfWidth, float step1, float stepN, float bleed) {
        float halfNeed = Math.max(1f, shelfWidth * 0.5f + Math.max(0f, bleed));
        float safeStepN = Math.max(1f, stepN);
        int needed = 1 + (int) Math.ceil(Math.max(0f, halfNeed - step1) / safeStepN);
        return Math.max(6, Math.min(16, needed));
    }

    private void updateShelfFurniture(int w, int h, float step1, float stepN) {
        if (!(setBack instanceof ShelfSet.Layer)) return;
        ShelfSet.Layer shelf = (ShelfSet.Layer) setBack;
        if (w == 0 || h == 0) return;

        float anchor = w * 0.5f;
        float bleed = Math.max(UiKit.pxf(320f), w * 0.18f);
        int maxSlots = computeShelfCurveSlots(w, step1, stepN, bleed);
        if (w == lastFurnW && h == lastFurnH && maxSlots == lastFurnPerSide
                && Math.abs(step1 - lastFurnStep1) <= 0.5f && Math.abs(stepN - lastFurnStepN) <= 0.5f
                && spatial == lastFurnSpatial && asCases == lastFurnAsCases && setBack == lastFurnView) {
            return;
        }
        lastFurnW = w;
        lastFurnH = h;
        lastFurnPerSide = maxSlots;
        lastFurnStep1 = step1;
        lastFurnStepN = stepN;
        lastFurnSpatial = spatial;
        lastFurnAsCases = asCases;
        lastFurnView = setBack;

        int count = 0;

        // Sample full-bleed curved slots symmetrically across the entire screen width (-maxSlots .. -1)
        for (int s = -maxSlots; s <= -1; s++) {
            computeSlotContact(w, h, s, step1, stepN, maxSlots, tmpPt);
            tmpCaseX[count] = tmpPt[0];
            tmpCaseY[count] = tmpPt[1] + UiKit.pxf(3.5f);
            count++;
        }

        // Center apex: continuous parabolic arch peaking smoothly at anchor under hero disc
        float nearY = tmpCaseY[count - 1]; // contact Y of d = -1
        float centerApexY = nearY + UiKit.pxf(2.5f);
        tmpCaseX[count] = anchor;
        tmpCaseY[count] = centerApexY;
        count++;

        // Sample full-bleed curved slots symmetrically across the entire screen width (+1 .. +maxSlots)
        for (int s = 1; s <= maxSlots; s++) {
            computeSlotContact(w, h, s, step1, stepN, maxSlots, tmpPt);
            tmpCaseX[count] = tmpPt[0];
            tmpCaseY[count] = tmpPt[1] + UiKit.pxf(3.5f);
            count++;
        }

        // Guarantee full edge-to-edge bleed past both screen sides so the shelf is never cut off on left or right
        float endPad = Math.max(UiKit.pxf(22f), caseW * 0.44f);
        int outCount = 0;

        // 1. Left full-bleed extension
        float leftEndX = Math.min(tmpCaseX[0] - endPad, -bleed);
        float slopeL = (tmpCaseY[1] - tmpCaseY[0]) / Math.max(1f, tmpCaseX[1] - tmpCaseX[0]);
        float yEdgeL = tmpCaseY[0] + slopeL * (leftEndX - tmpCaseX[0]);
        shelfCurveX[outCount] = leftEndX;
        shelfCurveY[outCount] = yEdgeL;
        outCount++;

        // 2. Interior curved points
        for (int i = 0; i < count; i++) {
            shelfCurveX[outCount] = tmpCaseX[i];
            shelfCurveY[outCount] = tmpCaseY[i];
            outCount++;
        }

        // 3. Right full-bleed extension
        int last = count - 1;
        float rightEndX = Math.max(tmpCaseX[last] + endPad, w + bleed);
        float slopeR = (tmpCaseY[last] - tmpCaseY[last - 1]) / Math.max(1f, tmpCaseX[last] - tmpCaseX[last - 1]);
        float yEdgeR = tmpCaseY[last] + slopeR * (rightEndX - tmpCaseX[last]);
        shelfCurveX[outCount] = rightEndX;
        shelfCurveY[outCount] = yEdgeR;
        outCount++;

        shelf.setCurvePoints(shelfCurveX, shelfCurveY, outCount);
    }

    private static float interp(float t, float a0, float a1, float a2, float a3) {
        if (t <= 1f) return a0 + (a1 - a0) * t;
        if (t <= 2f) return a1 + (a2 - a1) * (t - 1f);
        return a2 + (a3 - a2) * Math.min(1f, t - 2f);
    }
}
