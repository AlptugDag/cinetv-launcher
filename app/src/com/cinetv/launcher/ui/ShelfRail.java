package com.cinetv.launcher.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;

import com.cinetv.launcher.service.MovieCatalog;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The complete movie-genre rail beneath the DVD shelf. Every movie genre owns a distinct signature
 * color that illuminates its 3D glass capsule on focus and reflects gracefully into the showcase
 * when selected.
 */
public final class ShelfRail extends HorizontalScrollView {

    public interface Listener {
        /** A genre card; the listener always fetches a fresh batch for that genre. */
        void onShelf(String name, MovieCatalog.Category category);

        /** Optional focus-preview callback when hovering a genre card so the showcase/room reacts live. */
        default void onHoverGenre(String name, MovieCatalog.Category category, int genreColor) {}

        void onUp();

        void onDown();
    }

    private final LinearLayout row;
    private final List<Card> cards = new ArrayList<>();
    private Listener listener;
    private String active = "";
    private int themeAccent = Color.parseColor("#7DD3FC");

    public ShelfRail(Context ctx) {
        super(ctx);
        setHorizontalScrollBarEnabled(false);
        setClipChildren(false);
        setClipToPadding(false);
        setFillViewport(false);
        setFocusable(false);
        setDescendantFocusability(FOCUS_AFTER_DESCENDANTS);
        row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setClipChildren(false);
        row.setClipToPadding(false);
        row.setPadding(UiKit.px(56), UiKit.px(4), UiKit.px(64), UiKit.px(8));
        addView(row, new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        for (MovieCatalog.Category c : MovieCatalog.movieGenres()) {
            add(new Card(ctx, c.label(ctx), c));
        }
    }

    private void add(Card c) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.px(44));
        lp.rightMargin = UiKit.px(10);
        row.addView(c, lp);
        cards.add(c);
    }

    public void setListener(Listener l) {
        listener = l;
    }

    /** The shelf now on the DVD row, so its card carries the active luminous genre badge. */
    public void setActive(String shelfName) {
        active = shelfName == null ? "" : shelfName.toUpperCase(Locale.getDefault());
        for (Card c : cards) {
            c.refreshSurface();
            c.invalidate();
        }
    }

    public void setThemeAccent(int accent) {
        themeAccent = accent;
        for (Card c : cards) c.invalidate();
    }

    public void setCentered(boolean centered) {
        row.setPadding(UiKit.px(centered ? 108 : 12), UiKit.px(6), UiKit.px(64), UiKit.px(10));
    }

    private android.animation.ObjectAnimator scrollAnim;

    void glideScrollTo(int targetX) {
        if (scrollAnim != null) {
            scrollAnim.cancel();
            scrollAnim = null;
        }
        int cur = getScrollX();
        if (Math.abs(targetX - cur) <= 2) return;
        int dur = Math.max(MotionChoreographer.reduced(getContext()) ? 90 : 320,
                com.cinetv.launcher.device.PerformanceProfile.animationMs(getContext(), 390));
        scrollAnim = android.animation.ObjectAnimator.ofInt(this, "scrollX", cur, targetX);
        scrollAnim.setDuration(dur);
        scrollAnim.setInterpolator(MotionChoreographer.EASE_SILK);
        scrollAnim.start();
    }

    public void focusFirst() {
        for (Card c : cards) {
            if (c.isActive()) {
                c.requestFocus();
                return;
            }
        }
        if (!cards.isEmpty()) cards.get(0).requestFocus();
    }

    /** Minimum gap between rapid category taps (prevents double-OK focus/load races on TV remotes). */
    public static final long RAPID_TAP_GUARD_MS = 320L;
    /** Minimum gap before re-requesting the exact same category card. */
    public static final long SAME_CATEGORY_GUARD_MS = 650L;

    /**
     * Pure click gate for bottom category cards. Prevents double-pressing OK on a genre capsule
     * from launching overlapping network + shelf bake storms or bouncing focus into an unbaked DVD case.
     */
    public static boolean shouldAcceptCategoryClick(String lastCategoryName, long lastClickMs,
                                                    String nextCategoryName, long nowMs,
                                                    boolean requestInFlight) {
        if (nextCategoryName == null || nextCategoryName.trim().isEmpty()) return false;
        long elapsed = nowMs - lastClickMs;
        if (elapsed >= 0L && elapsed < RAPID_TAP_GUARD_MS) return false;
        boolean same = lastCategoryName != null && lastCategoryName.equalsIgnoreCase(nextCategoryName.trim());
        if (same && (requestInFlight || (elapsed >= 0L && elapsed < SAME_CATEGORY_GUARD_MS))) return false;
        return true;
    }

    /**
     * Pure, deterministic signature color for every TMDB movie genre (and curated showcase shelf).
     * Works seamlessly in both Turkish & English and under plain JVM unit tests.
     */
    public static int genreColor(MovieCatalog.Category category, String label) {
        if (category != null && category.tmdbPath != null) {
            int byId = colorForTmdbPath(category.tmdbPath);
            if (byId != 0) return byId;
        }
        return genreColorByName(label);
    }

    private static int colorForTmdbPath(String path) {
        if (path == null) return 0;
        int idx = path.indexOf("with_genres=");
        if (idx >= 0) {
            int start = idx + "with_genres=".length();
            int end = start;
            while (end < path.length() && Character.isDigit(path.charAt(end))) end++;
            if (end > start) {
                try {
                    int id = Integer.parseInt(path.substring(start, end));
                    int c = colorForTmdbGenreId(id);
                    if (c != 0) return c;
                } catch (NumberFormatException ignored) {}
            }
        }
        if (path.contains("with_origin_country=KR")) return 0xFFFF2E93; // Korea neon magenta
        if (path.contains("with_origin_country=FR")) return 0xFF60A5FA; // French nouvelle vague azure
        if (path.contains("with_origin_country=JP")) return 0xFFF472B6; // Japan sakura pink
        if (path.contains("with_origin_country=TR")) return 0xFFEF4444; // Turkish cinema crimson
        if (path.contains("with_companies=10342")) return 0xFF34D399;   // Studio Ghibli emerald
        if (path.contains("1990-01-01")) return 0xFFF59E0B;             // 90s amber tape
        if (path.contains("1979-12-31")) return 0xFFFBBF24;             // Classics golden celluloid
        return 0;
    }

    /** Canonical signature ARGB color for each of the 19 TMDB movie genre IDs. */
    public static int colorForTmdbGenreId(int genreId) {
        switch (genreId) {
            case 28:    return 0xFFFF3D2E; // Action / Aksiyon — blazing kinetic crimson-orange
            case 12:    return 0xFFFF9100; // Adventure / Macera — expedition solar amber
            case 16:    return 0xFF00E5FF; // Animation / Animasyon — vibrant cel-cyan
            case 35:    return 0xFFFFD600; // Comedy / Komedi — sunlit marquee gold
            case 80:    return 0xFFE11D48; // Crime / Suç — noir ruby crimson
            case 99:    return 0xFF10B981; // Documentary / Belgesel — emerald earth
            case 18:    return 0xFFA855F7; // Drama / Dram — velvet theatrical amethyst
            case 10751: return 0xFF34D399; // Family / Aile — warm mint jade
            case 14:    return 0xFF8B5CF6; // Fantasy / Fantastik — mystic astral violet
            case 36:    return 0xFFD97706; // History / Tarih — antique bronze-gold
            case 27:    return 0xFFDC2626; // Horror / Korku — blood-moon scarlet
            case 10402: return 0xFFEC4899; // Music / Müzik — electric concert magenta
            case 9648:  return 0xFF6366F1; // Mystery / Gizem — midnight indigo
            case 10749: return 0xFFFB7185; // Romance / Romantik — rose petal pink
            case 878:   return 0xFF06B6D4; // Science Fiction / Bilim Kurgu — cyber electric cyan
            case 10770: return 0xFF38BDF8; // TV Movie / TV Filmi — broadcast sky blue
            case 53:    return 0xFFF43F5E; // Thriller / Gerilim — razor neon rose-red
            case 10752: return 0xFFB45309; // War / Savaş — ember tactical bronze
            case 37:    return 0xFFEA580C; // Western / Vahşi Batı — canyon terracotta
            default:    return 0;
        }
    }

    /** Name-based signature color matcher (Turkish + English) for shelves and category cards. */
    public static int genreColorByName(String rawName) {
        if (rawName == null || rawName.trim().isEmpty()) return 0xFF7DD3FC;
        String n = rawName.toLowerCase(new Locale("tr"));
        if (n.contains("aksiyon") || n.contains("action")) return 0xFFFF3D2E;
        if (n.contains("macera") || n.contains("adventure")) return 0xFFFF9100;
        if (n.contains("animasyon") || n.contains("animation") || n.contains("anime")) return 0xFF00E5FF;
        if (n.contains("komedi") || n.contains("comedy")) return 0xFFFFD600;
        if (n.contains("suç") || n.contains("suc") || n.contains("crime") || n.contains("noir") || n.contains("kara")) return 0xFFE11D48;
        if (n.contains("belgesel") || n.contains("documentary")) return 0xFF10B981;
        if (n.contains("dram")) return 0xFFA855F7;
        if (n.contains("aile") || n.contains("family")) return 0xFF34D399;
        if (n.contains("fantastik") || n.contains("fantasy")) return 0xFF8B5CF6;
        if (n.contains("tarih") || n.contains("history")) return 0xFFD97706;
        if (n.contains("korku") || n.contains("horror")) return 0xFFDC2626;
        if (n.contains("müzik") || n.contains("muzik") || n.contains("music")) return 0xFFEC4899;
        if (n.contains("gizem") || n.contains("mystery")) return 0xFF6366F1;
        if (n.contains("romantik") || n.contains("romance") || n.contains("aşk")) return 0xFFFB7185;
        if (n.contains("bilim") || n.contains("sci") || n.contains("uzay")) return 0xFF06B6D4;
        if (n.contains("tv film") || n.contains("tv movie")) return 0xFF38BDF8;
        if (n.contains("gerilim") || n.contains("thriller")) return 0xFFF43F5E;
        if (n.contains("savaş") || n.contains("savas") || n.contains("war")) return 0xFFB45309;
        if (n.contains("vahşi") || n.contains("vahsi") || n.contains("western")) return 0xFFEA580C;
        if (n.contains("kore") || n.contains("korea")) return 0xFFFF2E93;
        if (n.contains("frans") || n.contains("france")) return 0xFF60A5FA;
        if (n.contains("japon") || n.contains("japan")) return 0xFFF472B6;
        if (n.contains("türk") || n.contains("turk") || n.contains("yeşilçam")) return 0xFFEF4444;
        if (n.contains("ghibli")) return 0xFF34D399;
        if (n.contains("90") || n.contains("doksan")) return 0xFFF59E0B;
        if (n.contains("klasik") || n.contains("classic")) return 0xFFFBBF24;
        return 0xFF7DD3FC;
    }

    /** A spatial 3D frosted-glass, D-pad focusable genre capsule infused with its own signature color. */
    private final class Card extends View {
        final String name;
        final MovieCatalog.Category category;
        final int signatureColor;
        private final Glass glass;
        private final Paint pillFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private final RectF pillRect = new RectF();
        private Shader activeBarShader;
        private Shader focusFillShader;
        private int lastBarW = -1;
        private int lastFillW = -1;

        private final int[] focusLoc = new int[2];

        Card(Context ctx, String name, MovieCatalog.Category category) {
            super(ctx);
            this.name = name;
            this.category = category;
            this.signatureColor = genreColor(category, name);
            setFocusable(true);
            setClickable(true);
            setContentDescription(name);
            text.setTypeface(com.cinetv.launcher.FontManager.getBold(ctx));
            rimPaint.setStyle(Paint.Style.STROKE);
            glass = new Glass(this, UiKit.pxf(21), Glass.Style.CONTROL);
            setBackground(null);

            setOnFocusChangeListener((v, has) -> {
                refreshSurface();
                UiKit.lift(v, has, 1.09f, 370);
                if (has) {
                    com.cinetv.launcher.device.SystemAudio.tick(getContext());
                    SpatialEnvironment env = SpatialEnvironment.current();
                    if (env != null) env.focusOn(v, signatureColor);
                    if (listener != null) listener.onHoverGenre(name, category, signatureColor);
                    getLocationOnScreen(focusLoc);
                    int w = ShelfRail.this.getWidth();
                    if (focusLoc[0] < UiKit.px(80) || focusLoc[0] + getWidth() > w - UiKit.px(80)) {
                        int targetScroll = Math.max(0, getLeft() - w / 2 + getWidth() / 2);
                        ShelfRail.this.glideScrollTo(targetScroll);
                    }
                }
                invalidate();
            });
            setOnClickListener(v -> {
                if (listener == null) return;
                com.cinetv.launcher.device.SystemAudio.open(getContext());
                listener.onShelf(name, category);
            });
        }

        void refreshSurface() {
            boolean focused = isFocused();
            boolean on = isActive();
            if (focused) {
                glass.setStyle(Glass.Style.FOCUSED);
                setBackground(glass);
            } else if (on) {
                glass.setStyle(Glass.Style.CONTROL);
                setBackground(glass);
            } else {
                setBackground(null);
            }
        }

        boolean isActive() {
            return !active.isEmpty() && active.endsWith(name.toUpperCase(Locale.getDefault()));
        }

        @Override
        public boolean onKeyDown(int keyCode, KeyEvent e) {
            if (listener != null && keyCode == KeyEvent.KEYCODE_DPAD_UP) {
                listener.onUp();
                return true;
            }
            if (listener != null && keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                listener.onDown();
                return true;
            }
            return super.onKeyDown(keyCode, e);
        }

        @Override
        protected void onMeasure(int wSpec, int hSpec) {
            text.setTextSize(UiKit.pxf(15));
            int w = Math.round(text.measureText(name) + UiKit.pxf(46));
            setMeasuredDimension(w, UiKit.px(42));
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            if (w <= 1f || h <= 1f) return;
            boolean focused = isFocused();
            boolean on = isActive();
            int rC = Color.red(signatureColor), gC = Color.green(signatureColor), bC = Color.blue(signatureColor);
            float rad = h * 0.5f;

            // 1. Genre-colored 3D sculpted translucent surface when focused or selected
            if (focused || on) {
                int wi = Math.round(w);
                if (focusFillShader == null || lastFillW != wi) {
                    lastFillW = wi;
                    focusFillShader = new LinearGradient(0f, 0f, 0f, h,
                            new int[]{
                                    Color.argb(118, Math.min(255, rC + 42), Math.min(255, gC + 42), Math.min(255, bC + 42)),
                                    Color.argb(72, rC, gC, bC),
                                    Color.argb(122, Math.max(0, rC - 36), Math.max(0, gC - 36), Math.max(0, bC - 36))
                            },
                            new float[]{0f, 0.52f, 1f}, Shader.TileMode.CLAMP);
                }
                pillFillPaint.setShader(focusFillShader);
                pillFillPaint.setAlpha(focused ? 245 : 155);
                pillRect.set(UiKit.pxf(1.2f), UiKit.pxf(1.2f), w - UiKit.pxf(1.2f), h - UiKit.pxf(1.2f));
                c.drawRoundRect(pillRect, rad, rad, pillFillPaint);

                // Luminous genre-colored 3D rim with subtle glow shadow
                rimPaint.setStrokeWidth(focused ? UiKit.pxf(2.0f) : UiKit.pxf(1.2f));
                rimPaint.setColor(Color.argb(focused ? 240 : 175,
                        Math.min(255, rC + 55), Math.min(255, gC + 55), Math.min(255, bC + 55)));
                rimPaint.setShadowLayer(focused ? UiKit.pxf(10) : UiKit.pxf(5), 0f, 0f,
                        Color.argb(focused ? 215 : 130, rC, gC, bC));
                c.drawRoundRect(pillRect, rad, rad, rimPaint);
                rimPaint.clearShadowLayer();
            }

            // 2. Signature jewel dot before genre name (subtle at rest, glowing brightly on hover/active)
            float dotR = focused ? UiKit.pxf(4.2f) : on ? UiKit.pxf(3.8f) : UiKit.pxf(2.9f);
            float dotCx = UiKit.pxf(15.5f);
            float dotCy = h * 0.5f;
            dotPaint.setColor(Color.argb(focused ? 255 : on ? 245 : 185,
                    Math.min(255, rC + (focused ? 40 : 15)),
                    Math.min(255, gC + (focused ? 40 : 15)),
                    Math.min(255, bC + (focused ? 40 : 15))));
            if (focused || on) {
                dotPaint.setShadowLayer(UiKit.pxf(focused ? 9 : 6), 0f, 0f, Color.argb(235, rC, gC, bC));
            } else {
                dotPaint.clearShadowLayer();
            }
            c.drawCircle(dotCx, dotCy, dotR, dotPaint);
            dotPaint.clearShadowLayer();

            // 3. Genre label text (bright white + genre-tinted glow when focused/active)
            text.setTextSize(UiKit.pxf(15));
            if (focused) {
                text.setColor(Color.WHITE);
                text.setShadowLayer(UiKit.pxf(10), 0, UiKit.pxf(1.5f), Color.argb(225, rC, gC, bC));
            } else if (on) {
                text.setColor(Color.rgb(Math.min(255, (rC + 510) / 3), Math.min(255, (gC + 510) / 3), Math.min(255, (bC + 510) / 3)));
                text.setShadowLayer(UiKit.pxf(7), 0, UiKit.pxf(1.2f), Color.argb(190, 0, 0, 0));
            } else {
                text.setColor(Color.argb(188, 234, 240, 250));
                text.setShadowLayer(UiKit.pxf(6), 0, UiKit.pxf(1), Color.argb(185, 0, 0, 0));
            }
            float tw = text.measureText(name);
            float tx = dotCx + dotR + UiKit.pxf(7.5f);
            float ty = h * 0.5f - (text.descent() + text.ascent()) * 0.5f;
            c.drawText(name, tx, ty, text);

            // 4. Luminous genre-colored accent rail inside active/focused capsule
            if (on || focused) {
                float barW = Math.min(w - UiKit.pxf(28), tw * (focused ? 0.78f : 0.62f));
                if (barW > 1f) {
                    float bx = tx + (tw - barW) * 0.5f;
                    int bwInt = Math.round(barW);
                    if (bwInt != lastBarW || activeBarShader == null) {
                        lastBarW = bwInt;
                        activeBarShader = new LinearGradient(bx, 0, bx + barW, 0,
                                new int[]{
                                        Color.TRANSPARENT,
                                        Color.argb(245, rC, gC, bC),
                                        Color.argb(255, Math.min(255, rC + 85), Math.min(255, gC + 85), Math.min(255, bC + 85)),
                                        Color.argb(245, rC, gC, bC),
                                        Color.TRANSPARENT
                                },
                                new float[]{0f, 0.22f, 0.5f, 0.78f, 1f}, Shader.TileMode.CLAMP);
                    }
                    barPaint.setShader(activeBarShader);
                    r.set(bx, h - UiKit.pxf(4.2f), bx + barW, h - UiKit.pxf(1.6f));
                    c.drawRoundRect(r, UiKit.pxf(2), UiKit.pxf(2), barPaint);
                }
            }
        }
    }
}
