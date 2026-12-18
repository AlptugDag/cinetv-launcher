package com.cinetv.launcher.ui;

import android.animation.ArgbEvaluator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.animation.DecelerateInterpolator;
import android.widget.TextView;

import com.cinetv.launcher.FontManager;

/**
 * Sculpted 3D, deeply shadowed, and glowing showcase title ("vitrin başlığı") floating cleanly
 * above the DVD shelf with no underline rule.
 *
 * <ul>
 *   <li>Typography adapts to every architectural room theme via {@link FontManager}.</li>
 *   <li>Chromatic gradient, 3D extrusion depth, and luminous halo blend smoothly from BOTH the
 *       active showcase category/genre color AND the currently focused movie's poster color.</li>
 *   <li>Uses a pre-baked soft glow sprite and cached shaders so {@link #onDraw} allocates zero
 *       objects per frame on TV hardware.</li>
 * </ul>
 */
public final class ShelfTitleView extends TextView {

    /** Pure palette bundle: [0]=topHighlight, [1]=midChroma, [2]=bottomRich, [3]=extrude3d, [4]=glow. */
    public static final int IDX_TOP = 0;
    public static final int IDX_MID = 1;
    public static final int IDX_BOT = 2;
    public static final int IDX_EXTRUDE = 3;
    public static final int IDX_GLOW = 4;

    private static Bitmap sharedGlowSprite;

    private final ArgbEvaluator argb = new ArgbEvaluator();
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint shadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint extrudePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint facePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF glowDst = new RectF();

    private String themeId = "glass";
    private boolean hasActiveGenre = false;
    private int genreColor = Color.parseColor("#7DD3FC");
    private int movieColor = Color.parseColor("#7DD3FC");
    private int themeBaseColor = Color.parseColor("#7DD3FC");

    private int curTop = Color.WHITE;
    private int curMid = Color.parseColor("#B8E6FF");
    private int curBot = Color.parseColor("#7DD3FC");
    private int curExtrude = Color.parseColor("#16324A");
    private int curGlow = Color.parseColor("#38BDF8");

    private ValueAnimator colorAnimator;
    private LinearGradient faceShader;
    private float cachedShaderW = -1f, cachedShaderH = -1f, cachedShaderX = -1f, cachedShaderY = -1f;
    private int cachedTop, cachedMid, cachedBot;
    private PorterDuffColorFilter cachedGlowFilter;
    private int cachedGlowColor = 0;
    private int cachedGlowAlpha = -1;

    public ShelfTitleView(Context ctx) {
        super(ctx);
        setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        setSingleLine(true);
        setIncludeFontPadding(false);
        setTextSize(TypedValue.COMPLEX_UNIT_PX, UiKit.pxf(24));
        setPadding(UiKit.px(6), UiKit.px(6), UiKit.px(28), UiKit.px(8));
        setTextColor(Color.WHITE);
        setTypeface(FontManager.getThemeShowcaseTitleTypeface(themeId, ctx));
        setLetterSpacing(FontManager.getThemeShowcaseLetterSpacing(themeId));
        setVisibility(VISIBLE);
        setAlpha(1f);
        ensureGlowSprite();
        applyPaletteImmediate();
    }

    @Override
    protected void onTextChanged(CharSequence text, int start, int lengthBefore, int lengthAfter) {
        super.onTextChanged(text, start, lengthBefore, lengthAfter);
        faceShader = null;
        cachedShaderW = -1f;
        cachedShaderX = -1f;
        cachedShaderY = -1f;
        invalidate();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec);
        CharSequence cs = getText();
        int mw = getMeasuredWidth();
        int mh = getMeasuredHeight();
        if (cs != null && cs.length() > 0) {
            float tw = getPaint().measureText(cs.toString());
            int minW = Math.round(tw) + getPaddingLeft() + getPaddingRight() + UiKit.px(18);
            mw = Math.max(mw, minW);
        }
        Paint.FontMetrics fm = getPaint().getFontMetrics();
        int minH = Math.max(UiKit.px(42), Math.round(fm.descent - fm.ascent) + getPaddingTop() + getPaddingBottom() + UiKit.px(12));
        mh = Math.max(mh, minH);
        setMeasuredDimension(resolveSize(mw, widthMeasureSpec), resolveSize(mh, heightMeasureSpec));
    }

    private static synchronized Bitmap ensureGlowSprite() {
        if (sharedGlowSprite != null && !sharedGlowSprite.isRecycled()) return sharedGlowSprite;
        int w = 128, h = 64;
        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        int[] px = new int[w * h];
        float cx = (w - 1) * 0.5f, cy = (h - 1) * 0.5f;
        for (int y = 0; y < h; y++) {
            float dy = (y - cy) / cy;
            for (int x = 0; x < w; x++) {
                float dx = (x - cx) / cx;
                float d = (float) Math.hypot(dx, dy);
                float a = d >= 1f ? 0f : (float) Math.pow(1f - d, 2.15f);
                px[y * w + x] = Color.argb(Math.max(0, Math.min(255, Math.round(a * 255f))), 255, 255, 255);
            }
        }
        bmp.setPixels(px, 0, w, 0, 0, w, h);
        sharedGlowSprite = bmp;
        return bmp;
    }

    /** Updates the room theme: swaps showcase font, letter spacing, and harmonizes palette. */
    public void setTheme(String newThemeId, int themeAccent) {
        this.themeId = (newThemeId == null || newThemeId.isEmpty()) ? "glass" : newThemeId;
        this.themeBaseColor = themeAccent != 0 ? themeAccent : Color.parseColor("#7DD3FC");
        Typeface tf = FontManager.getThemeShowcaseTitleTypeface(this.themeId, getContext());
        setTypeface(tf);
        setLetterSpacing(FontManager.getThemeShowcaseLetterSpacing(this.themeId));
        animateToCurrentPalette();
        requestLayout();
    }

    /** Sets the active showcase genre/category color; blends smoothly with the focused movie. */
    public void setGenreColor(int color, boolean active) {
        if (this.hasActiveGenre == active && this.genreColor == color) return;
        this.hasActiveGenre = active;
        this.genreColor = color != 0 ? color : themeBaseColor;
        animateToCurrentPalette();
    }

    /** Sets the currently focused movie's accent color; blends smoothly with active genre. */
    public void setMovieColor(int color) {
        if (color == 0 || this.movieColor == color) return;
        this.movieColor = color;
        animateToCurrentPalette();
    }

    /**
     * Pure deterministic palette computation combining theme, active genre color, and focused movie color.
     * Returns a 5-element ARGB array: [topHighlight, midChroma, bottomRich, extrude3D, outerGlow].
     */
    public static int[] computeTitlePalette(String themeId, int themeAccent, int genreColor, boolean hasGenre, int movieColor) {
        String tid = themeId == null ? "glass" : themeId.toLowerCase(java.util.Locale.ROOT);
        int gCol = boostVivid(hasGenre && genreColor != 0 ? genreColor : (themeAccent != 0 ? themeAccent : 0xFF7DD3FC));
        int mCol = boostVivid(movieColor != 0 ? movieColor : gCol);

        // When a showcase genre is selected, weave 56% genre identity + 44% focused movie radiance;
        // on general/AI shelves, lead with 68% movie radiance + 32% room/shelf accent.
        int primary = hasGenre ? blendRgb(gCol, mCol, 0.44f) : blendRgb(mCol, gCol, 0.32f);
        int secondary = hasGenre ? blendRgb(mCol, gCol, 0.30f) : blendRgb(gCol, mCol, 0.42f);

        int top, mid, bot, extrude, glow;
        if ("closet".equals(tid)) {
            // Off-white ("kirli beyaz") gallery room: crisp archival dark obsidian & walnut ink for museum-grade contrast
            top = blendRgb(0xFF2B2623, primary, 0.16f);
            mid = blendRgb(0xFF1C1A19, primary, 0.14f);
            bot = blendRgb(0xFF111010, secondary, 0.12f);
            extrude = blendRgb(0xFF3A2F28, darkenRgb(primary, 0.35f), 0.35f);
            glow = blendRgb(0xFF8C5A3C, primary, 0.30f);
        } else if ("neon".equals(tid)) {
            top = blendRgb(0xFFFFFFFF, primary, 0.28f);
            mid = primary;
            bot = secondary;
            extrude = darkenRgb(secondary, 0.36f);
            glow = boostVivid(blendRgb(primary, secondary, 0.45f));
        } else if ("cinema".equals(tid) || "redcarpet".equals(tid)) {
            int warmGold = "redcarpet".equals(tid) ? 0xFFFFE599 : 0xFFF5C26B;
            top = blendRgb(0xFFFFFCF0, blendRgb(primary, warmGold, 0.22f), 0.34f);
            mid = blendRgb(primary, warmGold, hasGenre ? 0.16f : 0.26f);
            bot = blendRgb(secondary, darkenRgb(primary, 0.72f), 0.35f);
            extrude = darkenRgb(blendRgb(primary, 0xFF28080D, 0.48f), 0.42f);
            glow = blendRgb(primary, warmGold, 0.18f);
        } else if ("metal".equals(tid)) {
            top = blendRgb(0xFFF8FAFC, primary, 0.22f);
            mid = blendRgb(primary, 0xFFE2E8F0, 0.24f);
            bot = blendRgb(secondary, 0xFF94A3B8, 0.20f);
            extrude = darkenRgb(blendRgb(primary, 0xFF12161E, 0.50f), 0.38f);
            glow = blendRgb(primary, secondary, 0.40f);
        } else {
            // Liquid Glass (default)
            top = blendRgb(0xFFFFFFFF, primary, 0.20f);
            mid = blendRgb(primary, 0xFFFFFFFF, 0.18f);
            bot = secondary;
            extrude = darkenRgb(blendRgb(primary, 0xFF0A1424, 0.42f), 0.40f);
            glow = blendRgb(primary, secondary, 0.38f);
        }
        return new int[]{top, mid, bot, extrude, glow};
    }

    private void applyPaletteImmediate() {
        int[] p = computeTitlePalette(themeId, themeBaseColor, genreColor, hasActiveGenre, movieColor);
        curTop = p[IDX_TOP];
        curMid = p[IDX_MID];
        curBot = p[IDX_BOT];
        curExtrude = p[IDX_EXTRUDE];
        curGlow = p[IDX_GLOW];
        faceShader = null;
        invalidate();
    }

    private void animateToCurrentPalette() {
        final int[] target = computeTitlePalette(themeId, themeBaseColor, genreColor, hasActiveGenre, movieColor);
        if (!isAttachedToWindow()) {
            curTop = target[IDX_TOP];
            curMid = target[IDX_MID];
            curBot = target[IDX_BOT];
            curExtrude = target[IDX_EXTRUDE];
            curGlow = target[IDX_GLOW];
            faceShader = null;
            invalidate();
            return;
        }
        final int sTop = curTop, sMid = curMid, sBot = curBot, sExt = curExtrude, sGlow = curGlow;
        if (colorAnimator != null) colorAnimator.cancel();
        colorAnimator = ValueAnimator.ofFloat(0f, 1f);
        colorAnimator.setDuration(260L);
        colorAnimator.setInterpolator(new DecelerateInterpolator(2f));
        colorAnimator.addUpdateListener(a -> {
            float f = (float) a.getAnimatedValue();
            curTop = (int) argb.evaluate(f, sTop, target[IDX_TOP]);
            curMid = (int) argb.evaluate(f, sMid, target[IDX_MID]);
            curBot = (int) argb.evaluate(f, sBot, target[IDX_BOT]);
            curExtrude = (int) argb.evaluate(f, sExt, target[IDX_EXTRUDE]);
            curGlow = (int) argb.evaluate(f, sGlow, target[IDX_GLOW]);
            faceShader = null;
            invalidate();
        });
        colorAnimator.start();
    }

    private final Runnable voiceInvalidator = this::invalidate;

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        SpatialOptics.registerListener(voiceInvalidator);
    }

    @Override
    protected void onDetachedFromWindow() {
        SpatialOptics.unregisterListener(voiceInvalidator);
        if (colorAnimator != null) {
            colorAnimator.cancel();
            colorAnimator = null;
        }
        super.onDetachedFromWindow();
    }

    @Override
    protected void onDraw(Canvas c) {
        CharSequence cs = getText();
        if (cs == null || cs.length() == 0) return;
        String text = cs.toString();
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;

        // Sync paint metrics from TextView properties (zero allocation)
        Paint base = getPaint();
        syncPaint(shadowPaint, base);
        syncPaint(extrudePaint, base);
        syncPaint(facePaint, base);
        syncPaint(rimPaint, base);

        // Auto-fit long Turkish/English showcase titles so wide headings never clip horizontally
        float availW = Math.max(UiKit.pxf(120), w - getPaddingLeft() - getPaddingRight() - UiKit.pxf(12));
        float tw = facePaint.measureText(text);
        if (tw > availW && tw > 1f) {
            float scale = Math.max(0.58f, availW / tw);
            float fitSize = Math.max(UiKit.pxf(13f), base.getTextSize() * scale);
            float fitSpacing = base.getLetterSpacing() * Math.max(0.55f, scale);
            shadowPaint.setTextSize(fitSize);
            shadowPaint.setLetterSpacing(fitSpacing);
            extrudePaint.setTextSize(fitSize);
            extrudePaint.setLetterSpacing(fitSpacing);
            facePaint.setTextSize(fitSize);
            facePaint.setLetterSpacing(fitSpacing);
            rimPaint.setTextSize(fitSize);
            rimPaint.setLetterSpacing(fitSpacing);
            tw = facePaint.measureText(text);
        }

        // Left-aligned with a theme-distinct architectural accent ornament bar so each room has its own signature heading
        float barW = UiKit.pxf(4.2f);
        float barGap = UiKit.pxf(14f);
        float barX = getPaddingLeft();
        float tx = barX + barW + barGap;
        Paint.FontMetrics fm = facePaint.getFontMetrics();
        float textH = fm.descent - fm.ascent;
        float baseline = (h - textH) * 0.5f - fm.ascent - UiKit.pxf(1.5f);
        float centerY = baseline + (fm.ascent + fm.descent) * 0.5f;

        // Draw theme-unique left accent bar (distinct shape & color language per room)
        float barH = Math.max(UiKit.pxf(20f), textH * 0.88f);
        float barTop = centerY - barH * 0.5f;
        int barCol;
        float barRadius = barW * 0.5f;
        if ("closet".equalsIgnoreCase(themeId)) {
            barCol = Color.parseColor("#8C5A3C"); // archival museum terracotta/walnut rule
            barRadius = UiKit.pxf(1.2f);
        } else if ("cinema".equalsIgnoreCase(themeId)) {
            barCol = Color.parseColor("#EAB308"); // gilded theatre brass bar
            barRadius = UiKit.pxf(1.5f);
        } else if ("redcarpet".equalsIgnoreCase(themeId)) {
            barCol = Color.parseColor("#F59E0B"); // 24k gala gold bar
            barRadius = UiKit.pxf(1.5f);
        } else if ("neon".equalsIgnoreCase(themeId)) {
            barCol = Color.parseColor("#22D3EE"); // cyber cyan-neon tube
            barRadius = barW * 0.5f;
        } else if ("metal".equalsIgnoreCase(themeId)) {
            barCol = Color.parseColor("#CBD5E1"); // machined brushed titanium bar
            barRadius = UiKit.pxf(1.0f);
        } else {
            barCol = curMid; // optical sapphire liquid-glass capsule
        }
        rimPaint.setColor(barCol);
        c.drawRoundRect(barX, barTop, barX + barW, barTop + barH, barRadius, barRadius, rimPaint);

        // 1. Tight, localized optical glow behind the title (pre-baked bitmap, zero HWUI blur cost)
        Bitmap sprite = ensureGlowSprite();
        float voice = SpatialOptics.speechEnergy();
        int gAlpha = Math.min(115, Math.round((hasActiveGenre ? 42f : 28f) + voice * 36f));
        int gr = Color.red(curGlow), gg = Color.green(curGlow), gb = Color.blue(curGlow);
        if (cachedGlowFilter == null || cachedGlowColor != curGlow || cachedGlowAlpha != gAlpha) {
            cachedGlowColor = curGlow;
            cachedGlowAlpha = gAlpha;
            cachedGlowFilter = new PorterDuffColorFilter(Color.argb(gAlpha, gr, gg, gb), PorterDuff.Mode.SRC_IN);
        }
        glowPaint.setColorFilter(cachedGlowFilter);
        float gxPad = UiKit.pxf(24) * (1f + voice * 0.14f);
        float gyRad = Math.max(textH * 0.98f, UiKit.pxf(17)) * (1f + voice * 0.18f);
        glowDst.set(tx - gxPad, centerY - gyRad, tx + tw + gxPad, centerY + gyRad);
        c.drawBitmap(sprite, null, glowDst, glowPaint);

        // 2. Deep grounded drop shadow using pure offset passes (light gallery shadow on closet, cinema depth on dark rooms)
        boolean isCloset = "closet".equalsIgnoreCase(themeId);
        shadowPaint.clearShadowLayer();
        shadowPaint.setColor(Color.argb(isCloset ? 38 : 95, 2, 4, 10));
        c.drawText(text, tx + UiKit.pxf(1.6f), baseline + UiKit.pxf(isCloset ? 3.2f : 6.2f), shadowPaint);
        shadowPaint.setColor(Color.argb(isCloset ? 58 : 165, 4, 6, 12));
        c.drawText(text, tx + UiKit.pxf(0.9f), baseline + UiKit.pxf(isCloset ? 2.0f : 4.4f), shadowPaint);

        // 3. True sculpted 3D stepped extrusion layers (back-to-front physical bevel depth)
        final int steps = 5;
        float maxDx = UiKit.pxf(1.4f);
        float maxDy = UiKit.pxf(3.6f);
        int er = Color.red(curExtrude), eg = Color.green(curExtrude), eb = Color.blue(curExtrude);
        for (int i = steps; i >= 1; i--) {
            float frac = i / (float) steps;
            float shade = 1.0f - frac * 0.42f;
            extrudePaint.setColor(Color.argb(245,
                    Math.max(0, Math.round(er * shade)),
                    Math.max(0, Math.round(eg * shade)),
                    Math.max(0, Math.round(eb * shade))));
            c.drawText(text, tx + maxDx * frac, baseline + maxDy * frac, extrudePaint);
        }

        // 4. Vibrant 3-stop luminous face gradient (never combine Shader + setShadowLayer on HWUI)
        if (faceShader == null || Math.abs(cachedShaderW - tw) > 2f || Math.abs(cachedShaderH - textH) > 2f
                || Math.abs(cachedShaderX - tx) > 2f || Math.abs(cachedShaderY - baseline) > 2f
                || cachedTop != curTop || cachedMid != curMid || cachedBot != curBot) {
            cachedShaderW = tw;
            cachedShaderH = textH;
            cachedShaderX = tx;
            cachedShaderY = baseline;
            cachedTop = curTop;
            cachedMid = curMid;
            cachedBot = curBot;
            float topY = baseline + fm.ascent;
            float botY = baseline + fm.descent;
            faceShader = new LinearGradient(tx, topY, tx + Math.max(1f, tw * 0.25f), botY,
                    new int[]{curTop, curMid, curBot},
                    new float[]{0f, 0.54f, 1f}, Shader.TileMode.CLAMP);
        }
        facePaint.clearShadowLayer();
        facePaint.setColor(Color.WHITE);
        facePaint.setShader(faceShader);
        c.drawText(text, tx, baseline, facePaint);

        // 5. Crisp upper specular rim highlight for machined 3D acrylic/metal gleam (restrained on light gallery room)
        rimPaint.setColor(Color.argb(isCloset ? 42 : 125, 255, 255, 255));
        c.drawText(text, tx - UiKit.pxf(0.4f), baseline - UiKit.pxf(0.85f), rimPaint);
    }

    private void syncPaint(Paint dst, Paint src) {
        dst.setTextSize(src.getTextSize());
        dst.setTypeface(src.getTypeface());
        dst.setLetterSpacing(src.getLetterSpacing());
        dst.setTextScaleX(src.getTextScaleX());
    }

    private static int boostVivid(int c) {
        int r = (c >> 16) & 0xFF, g = (c >> 8) & 0xFF, b = c & 0xFF;
        int max = Math.max(r, Math.max(g, b));
        int min = Math.min(r, Math.min(g, b));
        if (max - min < 22) return 0xFFA5E3FF;
        // Lift brightness and chroma purely with integer math (JVM unit-test safe, no android.graphics.Color.colorToHSV)
        float lift = max < 215 ? (238f / Math.max(1, max)) : 1.04f;
        int nr = Math.min(255, Math.round(r * lift));
        int ng = Math.min(255, Math.round(g * lift));
        int nb = Math.min(255, Math.round(b * lift));
        // Mild saturation push away from gray
        int avg = (nr + ng + nb) / 3;
        nr = clamp(Math.round(avg + (nr - avg) * 1.18f));
        ng = clamp(Math.round(avg + (ng - avg) * 1.18f));
        nb = clamp(Math.round(avg + (nb - avg) * 1.18f));
        return (0xFF << 24) | (nr << 16) | (ng << 8) | nb;
    }

    private static int blendRgb(int a, int b, float t) {
        float inv = 1f - t;
        int r = clamp(Math.round(((a >> 16) & 0xFF) * inv + ((b >> 16) & 0xFF) * t));
        int g = clamp(Math.round(((a >> 8) & 0xFF) * inv + ((b >> 8) & 0xFF) * t));
        int bl = clamp(Math.round((a & 0xFF) * inv + (b & 0xFF) * t));
        return (0xFF << 24) | (r << 16) | (g << 8) | bl;
    }

    private static int darkenRgb(int c, float factor) {
        int r = clamp(Math.round(((c >> 16) & 0xFF) * factor));
        int g = clamp(Math.round(((c >> 8) & 0xFF) * factor));
        int b = clamp(Math.round((c & 0xFF) * factor));
        return (0xFF << 24) | (r << 16) | (g << 8) | b;
    }

    private static int clamp(int v) {
        return Math.max(0, Math.min(255, v));
    }
}
