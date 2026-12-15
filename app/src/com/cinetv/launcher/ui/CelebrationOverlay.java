package com.cinetv.launcher.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.cinetv.launcher.FontManager;
import com.cinetv.launcher.TvKeyInterceptorService;
import com.cinetv.launcher.service.SpecialDay;

/**
 * Universal Holiday & Memorial Day Celebration modal overlay that appears on top of ANY active app
 * across the TV, or inside the CineTV Home screen.
 *
 * <p>Features depth-of-field 3D teardrop balloons (or solemn memorial embers on 10 Kasım),
 * a museum-grade photorealistic ceremonial plaque (obsidian marble for mourning, imperial crimson
 * velvet with mitered champagne-gold double bevels for national & festive days), an illuminated
 * glass medallion pedestal for the emblem, foil-lit editorial typography, and Alptuğ Dağ's signature.
 */
public final class CelebrationOverlay {
    private static final String TAG = "CineTvCelebration";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private static volatile View activeView;
    private static volatile WindowManager activeWindowManager;
    private static Bitmap sharedGrainTile;

    private CelebrationOverlay() {}

    /** Returns true if the universal celebration modal is currently displayed on screen. */
    public static boolean isShowing() {
        return activeView != null;
    }

    /** Shows the celebration modal over any currently running application using accessibility overlay. */
    public static void show(final Context ctx, final SpecialDay day) {
        if (day == null) return;
        MAIN.post(() -> showInternal(ctx, day));
    }

    /** Dismisses the celebration overlay smoothly. */
    public static void dismiss() {
        MAIN.post(() -> {
            if (activeView == null) return;
            final View v = activeView;
            final WindowManager wm = activeWindowManager;
            activeView = null;
            activeWindowManager = null;
            v.animate()
                    .alpha(0f)
                    .scaleX(0.96f)
                    .scaleY(0.96f)
                    .setDuration(260)
                    .withEndAction(() -> {
                        try {
                            if (wm != null) wm.removeView(v);
                        } catch (Throwable ignored) {}
                    })
                    .start();
        });
    }

    /** Deterministic 64x64 micro-grain texture shared across ceremonial plaques (tiny 16 KB footprint). */
    private static Bitmap grainTile() {
        if (sharedGrainTile != null && !sharedGrainTile.isRecycled()) return sharedGrainTile;
        int sz = 64;
        Bitmap bmp = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888);
        int[] px = new int[sz * sz];
        int seed = 0x51A7F3;
        for (int i = 0; i < px.length; i++) {
            seed = seed * 1664525 + 1013904223;
            int n = (seed >>> 24) & 0xFF;
            int a = (n & 1) == 0 ? 7 : 4;
            int v = n > 128 ? 255 : 0;
            px[i] = Color.argb(a, v, v, v);
        }
        bmp.setPixels(px, 0, sz, 0, 0, sz, sz);
        sharedGrainTile = bmp;
        return bmp;
    }

    /**
     * Builds the museum-grade photorealistic ceremonial celebration plaque, shared between the
     * universal accessibility overlay and the in-app Home celebration container.
     */
    public static View buildCard(Context targetContext, SpecialDay day) {
        UiKit.init(targetContext);

        // Outer architectural container with photorealistic marble/velvet plaque + mitered metallic bevels
        FrameLayout outerFrame = new FrameLayout(targetContext);
        outerFrame.setBackground(new CeremonialPlaqueDrawable(day.mourning, day.accent));
        outerFrame.setElevation(UiKit.pxf(28));

        LinearLayout box = new LinearLayout(targetContext);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        int padH = UiKit.px(70), padV = UiKit.px(44);
        box.setPadding(padH, padV, padH, padV);

        // Top engraved eyebrow label
        TextView eyebrow = new TextView(targetContext);
        eyebrow.setText((day.mourning ? "SAYGI VE MİNNETLE  ·  " : "ÖZEL GÜN MESAJI  ·  ")
                + day.title.toUpperCase(java.util.Locale.getDefault()));
        eyebrow.setTextSize(TypedValue.COMPLEX_UNIT_PX, UiKit.px(12));
        eyebrow.setTextColor(day.mourning ? Color.parseColor("#CBD5E1") : Color.parseColor("#F5D08A"));
        eyebrow.setTypeface(FontManager.bold(targetContext));
        eyebrow.setLetterSpacing(0.18f);
        eyebrow.setGravity(Gravity.CENTER);
        eyebrow.setShadowLayer(UiKit.pxf(6), 0, UiKit.pxf(1), Color.argb(180, 0, 0, 0));
        LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        elp.bottomMargin = UiKit.px(20);
        box.addView(eyebrow, elp);

        // Illuminated museum medallion pedestal for the photorealistic emblem
        FrameLayout badge = new FrameLayout(targetContext);
        badge.setPadding(UiKit.px(28), UiKit.px(18), UiKit.px(28), UiKit.px(18));
        badge.setBackground(new EmblemPedestalDrawable(day.mourning, day.accent));

        ImageView iconView = new ImageView(targetContext);
        iconView.setImageDrawable(SpecialDayArt.drawable(day.icon, day.accent));
        int iconW = UiKit.px(Math.round(92 * SpecialDayArt.aspect(day.icon)));
        int iconH = UiKit.px(92);
        badge.addView(iconView, new FrameLayout.LayoutParams(iconW, iconH, Gravity.CENTER));

        LinearLayout.LayoutParams blpIcon = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blpIcon.bottomMargin = UiKit.px(24);
        box.addView(badge, blpIcon);

        // Editorial foil-lit title
        TextView titleTv = new TextView(targetContext);
        titleTv.setText(day.celebrationTitle);
        titleTv.setTextSize(TypedValue.COMPLEX_UNIT_PX, UiKit.px(28));
        titleTv.setTextColor(day.mourning ? Color.parseColor("#F8FAFC") : Color.parseColor("#FFFDF7"));
        titleTv.setTypeface(FontManager.bold(targetContext));
        titleTv.setGravity(Gravity.CENTER);
        titleTv.setLineSpacing(UiKit.pxf(5), 1.12f);
        titleTv.setShadowLayer(UiKit.pxf(14), 0, UiKit.pxf(3), Color.argb(210, 0, 0, 0));
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                UiKit.px(790), ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.bottomMargin = UiKit.px(16);
        box.addView(titleTv, tlp);

        // Eloquent commemoration prose
        if (day.celebrationBody != null && !day.celebrationBody.isEmpty()) {
            TextView bodyTv = new TextView(targetContext);
            bodyTv.setText(day.celebrationBody);
            bodyTv.setTextSize(TypedValue.COMPLEX_UNIT_PX, UiKit.px(17));
            bodyTv.setTextColor(Color.parseColor(day.mourning ? "#CBD5E1" : "#EFE8DC"));
            bodyTv.setTypeface(FontManager.regular(targetContext));
            bodyTv.setGravity(Gravity.CENTER);
            bodyTv.setLineSpacing(UiKit.pxf(6), 1.20f);
            bodyTv.setShadowLayer(UiKit.pxf(6), 0, UiKit.pxf(1), Color.argb(170, 0, 0, 0));
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                    UiKit.px(760), ViewGroup.LayoutParams.WRAP_CONTENT);
            blp.bottomMargin = UiKit.px(24);
            box.addView(bodyTv, blp);
        }

        // Engraved center-diamond metallic divider
        View div = new View(targetContext);
        div.setBackground(new EngravedRuleDrawable(day.mourning));
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(UiKit.px(460), UiKit.px(10));
        dlp.bottomMargin = UiKit.px(16);
        box.addView(div, dlp);

        // Creator Signature & Handle Row
        LinearLayout authorRow = new LinearLayout(targetContext);
        authorRow.setOrientation(LinearLayout.HORIZONTAL);
        authorRow.setGravity(Gravity.CENTER);

        ImageView mark = new ImageView(targetContext);
        mark.setImageBitmap(Brand.mark(targetContext));
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(UiKit.px(28), UiKit.px(28));
        mlp.rightMargin = UiKit.px(10);
        authorRow.addView(mark, mlp);

        TextView authorTv = new TextView(targetContext);
        authorTv.setText("Alptuğ Dağ  ·  CineTV Yaratıcısı & Yönetmen  ·  Instagram @alptugdag");
        authorTv.setTextSize(TypedValue.COMPLEX_UNIT_PX, UiKit.px(14));
        authorTv.setTextColor(day.mourning ? Color.parseColor("#E2E8F0") : Color.parseColor("#F5D08A"));
        authorTv.setTypeface(FontManager.bold(targetContext));
        authorTv.setShadowLayer(UiKit.pxf(6), 0, UiKit.pxf(1), Color.argb(180, 0, 0, 0));
        authorRow.addView(authorTv);

        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        alp.bottomMargin = UiKit.px(24);
        box.addView(authorRow, alp);

        // Optical frosted-glass dismiss capsule
        TextView hintTv = new TextView(targetContext);
        hintTv.setText("[ OK ]  Kapatmak için kumandadan herhangi bir tuşa basın");
        hintTv.setTextSize(TypedValue.COMPLEX_UNIT_PX, UiKit.px(13));
        hintTv.setTextColor(Color.parseColor("#E2E8F0"));
        hintTv.setTypeface(FontManager.bold(targetContext));
        hintTv.setPadding(UiKit.px(28), UiKit.px(10), UiKit.px(28), UiKit.px(10));
        GradientDrawable hintBg = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{Color.argb(46, 255, 255, 255), Color.argb(20, 255, 255, 255)});
        hintBg.setCornerRadius(UiKit.pxf(999));
        hintBg.setStroke(Math.max(1, UiKit.px(1)), day.mourning
                ? Color.argb(90, 203, 213, 225)
                : Color.argb(105, 245, 208, 138));
        hintTv.setBackground(hintBg);
        box.addView(hintTv);

        outerFrame.addView(box);
        return outerFrame;
    }

    private static void showInternal(Context ctx, SpecialDay day) {
        if (activeView != null) return;

        try {
            TvKeyInterceptorService a11y = TvKeyInterceptorService.getInstance();
            Context targetContext = (a11y != null) ? a11y : ctx.getApplicationContext();
            WindowManager wm = (WindowManager) targetContext.getSystemService(Context.WINDOW_SERVICE);
            if (wm == null) return;

            UiKit.init(targetContext);

            final FrameLayout root = new FrameLayout(targetContext);
            root.setBackground(new StageBackdropDrawable(day.mourning, day.accent));
            root.setAlpha(0f);
            root.setClickable(true);
            root.setFocusable(true);

            // 1. Floating 3D teardrop balloons (or solemn memorial embers on 10 Kasım)
            FloatingBalloonsView balloons = new FloatingBalloonsView(targetContext, day.mourning);
            root.addView(balloons, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));

            // 2. Centered museum-grade ceremonial plaque
            View card = buildCard(targetContext, day);
            card.setScaleX(0.94f);
            card.setScaleY(0.94f);
            FrameLayout.LayoutParams boxLp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.CENTER);
            root.addView(card, boxLp);

            root.setOnClickListener(v -> dismiss());

            int windowType = (a11y != null)
                    ? WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
                    : (ctx instanceof android.app.Activity
                            ? WindowManager.LayoutParams.TYPE_APPLICATION_PANEL
                            : (android.os.Build.VERSION.SDK_INT >= 26 ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                            : WindowManager.LayoutParams.TYPE_PHONE));

            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT,
                    windowType,
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT);

            wm.addView(root, lp);
            activeView = root;
            activeWindowManager = wm;

            root.animate().alpha(1f).setDuration(420).start();
            card.animate().scaleX(1f).scaleY(1f).setDuration(480)
                    .setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
            Log.i(TAG, "Universal celebration overlay presented successfully");
        } catch (Throwable t) {
            Log.e(TAG, "Failed to show celebration overlay: " + t.getMessage(), t);
        }
    }

    /** Theatrical radial vignette & subtle overhead gallery wash behind the celebration overlay. */
    private static final class StageBackdropDrawable extends Drawable {
        private final boolean mourning;
        private final int accent;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
        private int lastW = -1, lastH = -1;
        private Shader radialWash;

        StageBackdropDrawable(boolean mourning, int accent) {
            this.mourning = mourning;
            this.accent = accent;
        }

        @Override
        public void draw(Canvas c) {
            Rect b = getBounds();
            int w = b.width(), h = b.height();
            if (w <= 0 || h <= 0) return;
            if (w != lastW || h != lastH) {
                lastW = w;
                lastH = h;
                int topTint = mourning
                        ? Color.argb(176, 18, 22, 30)
                        : Color.argb(172,
                                Math.min(48, Color.red(accent) / 4 + 14),
                                Math.min(28, Color.green(accent) / 6 + 8),
                                Math.min(34, Color.blue(accent) / 5 + 14));
                radialWash = new RadialGradient(w * 0.5f, h * 0.24f, Math.max(w, h) * 0.78f,
                        new int[]{topTint, Color.argb(214, 5, 6, 10), Color.argb(236, 2, 3, 6)},
                        new float[]{0f, 0.58f, 1f},
                        Shader.TileMode.CLAMP);
            }
            paint.setShader(radialWash);
            c.drawRect(b, paint);
        }

        @Override public void setAlpha(int a) { paint.setAlpha(a); }
        @Override public void setColorFilter(ColorFilter cf) { paint.setColorFilter(cf); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    /**
     * Photorealistic ceremonial architectural plaque:
     * honed obsidian marble (10 Kasım) or imperial deep crimson velvet (holidays),
     * overhead museum softbox spotlight, deterministic woven/stone micro-grain,
     * brushed champagne-gold / platinum mitered outer frame, inner hairline inlay, and corner filigree accents.
     */
    private static final class CeremonialPlaqueDrawable extends Drawable {
        private final boolean mourning;
        private final int accent;
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
        private final Paint grain = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF outer = new RectF();
        private final RectF inner = new RectF();
        private final RectF inlay = new RectF();
        private int lastW = -1, lastH = -1;
        private Shader baseShader, spotShader, frameShader, topSheenShader;

        CeremonialPlaqueDrawable(boolean mourning, int accent) {
            this.mourning = mourning;
            this.accent = accent;
            stroke.setStyle(Paint.Style.STROKE);
            grain.setShader(new BitmapShader(grainTile(), Shader.TileMode.REPEAT, Shader.TileMode.REPEAT));
        }

        private void rebuild(Rect b) {
            int w = b.width(), h = b.height();
            lastW = w;
            lastH = h;
            float ins = UiKit.pxf(2.5f);
            outer.set(b.left + 1f, b.top + 1f, b.right - 1f, b.bottom - 1f);
            inner.set(b.left + ins, b.top + ins, b.right - ins, b.bottom - ins);
            float inlayIns = UiKit.pxf(12f);
            inlay.set(b.left + inlayIns, b.top + inlayIns, b.right - inlayIns, b.bottom - inlayIns);

            baseShader = new LinearGradient(0, b.top, 0, b.bottom,
                    mourning
                            ? new int[]{0xFA171B24, 0xFC0E1118, 0xFE080A0F}
                            : new int[]{0xFA260D17, 0xFC140910, 0xFE0A090E},
                    new float[]{0f, 0.50f, 1f},
                    Shader.TileMode.CLAMP);

            int glowColor = mourning
                    ? Color.argb(46, 203, 213, 225)
                    : Color.argb(60,
                            Math.min(255, Color.red(accent) + 40),
                            Math.min(255, Color.green(accent) + 35),
                            Math.min(255, Color.blue(accent) + 15));
            spotShader = new RadialGradient(b.exactCenterX(), b.top + h * 0.16f, Math.max(w, h) * 0.62f,
                    new int[]{glowColor, Color.argb(18, 255, 245, 225), Color.TRANSPARENT},
                    new float[]{0f, 0.45f, 1f},
                    Shader.TileMode.CLAMP);

            frameShader = new LinearGradient(b.left, b.top, b.right, b.bottom,
                    mourning
                            ? new int[]{0xFFE2E8F0, 0xFF64748B, 0xFFCBD5E1, 0xFF475569, 0xFFE2E8F0}
                            : new int[]{0xFFFFF1C2, 0xFFD49B42, 0xFFF5C26B, 0xFF8C212A, 0xFFF5D08A},
                    new float[]{0f, 0.28f, 0.52f, 0.78f, 1f},
                    Shader.TileMode.CLAMP);

            topSheenShader = new LinearGradient(b.left, b.top, b.left, b.top + h * 0.28f,
                    new int[]{Color.argb(34, 255, 255, 255), Color.TRANSPARENT},
                    new float[]{0f, 1f},
                    Shader.TileMode.CLAMP);
        }

        @Override
        public void draw(Canvas c) {
            Rect b = getBounds();
            if (b.width() <= 0 || b.height() <= 0) return;
            if (b.width() != lastW || b.height() != lastH) rebuild(b);

            float rOut = UiKit.pxf(30);
            float rIn = UiKit.pxf(28);
            float rInlay = UiKit.pxf(20);

            // 1. Brushed metallic outer chamfer frame
            fill.setShader(frameShader);
            c.drawRoundRect(outer, rOut, rOut, fill);

            // 2. Obsidian marble / imperial crimson velvet body
            fill.setShader(baseShader);
            c.drawRoundRect(inner, rIn, rIn, fill);

            // 3. Overhead museum spotlight bloom
            fill.setShader(spotShader);
            c.drawRoundRect(inner, rIn, rIn, fill);

            // 4. Subtle upper glass specular wash
            fill.setShader(topSheenShader);
            c.drawRoundRect(inner, rIn, rIn, fill);

            // 5. Micro-grain material texture
            c.drawRoundRect(inner, rIn, rIn, grain);

            // 6. Recessed inner architectural hairline inlay
            stroke.setShader(null);
            stroke.setStrokeWidth(Math.max(1f, UiKit.pxf(1f)));
            stroke.setColor(mourning ? Color.argb(58, 203, 213, 225) : Color.argb(66, 245, 208, 138));
            c.drawRoundRect(inlay, rInlay, rInlay, stroke);

            // 7. Crisp top edge Fresnel catchlight
            stroke.setStrokeWidth(Math.max(1f, UiKit.pxf(1.2f)));
            stroke.setColor(Color.argb(72, 255, 255, 255));
            c.drawRoundRect(inner, rIn, rIn, stroke);
        }

        @Override public void setAlpha(int a) { fill.setAlpha(a); }
        @Override public void setColorFilter(ColorFilter cf) { fill.setColorFilter(cf); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    /** Illuminated recessed glass medallion pedestal framing the national/holiday emblem. */
    private static final class EmblemPedestalDrawable extends Drawable {
        private final boolean mourning;
        private final int accent;
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
        private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private int lastW = -1, lastH = -1;
        private Shader dishShader, haloShader, rimShader;

        EmblemPedestalDrawable(boolean mourning, int accent) {
            this.mourning = mourning;
            this.accent = accent;
            stroke.setStyle(Paint.Style.STROKE);
        }

        private void rebuild(Rect b) {
            lastW = b.width();
            lastH = b.height();
            float p = UiKit.pxf(1.5f);
            rect.set(b.left + p, b.top + p, b.right - p, b.bottom - p);

            dishShader = new LinearGradient(b.left, b.top, b.left, b.bottom,
                    new int[]{Color.argb(56, 255, 255, 255), Color.argb(18, 255, 255, 255), Color.argb(40, 0, 0, 0)},
                    new float[]{0f, 0.55f, 1f},
                    Shader.TileMode.CLAMP);

            int glow = mourning
                    ? Color.argb(62, 203, 213, 225)
                    : Color.argb(80, Color.red(accent), Color.green(accent), Color.blue(accent));
            haloShader = new RadialGradient(b.exactCenterX(), b.exactCenterY(), Math.max(b.width(), b.height()) * 0.62f,
                    new int[]{glow, Color.TRANSPARENT},
                    new float[]{0f, 1f},
                    Shader.TileMode.CLAMP);

            rimShader = new LinearGradient(b.left, b.top, b.right, b.bottom,
                    mourning
                            ? new int[]{0xFFE2E8F0, 0xFF64748B, 0xFFCBD5E1}
                            : new int[]{0xFFFFF3C4, 0xFFD99B3D, 0xFFF5D08A},
                    new float[]{0f, 0.52f, 1f},
                    Shader.TileMode.CLAMP);
        }

        @Override
        public void draw(Canvas c) {
            Rect b = getBounds();
            if (b.width() <= 0 || b.height() <= 0) return;
            if (b.width() != lastW || b.height() != lastH) rebuild(b);

            float r = UiKit.pxf(22);
            fill.setShader(haloShader);
            c.drawRoundRect(rect, r, r, fill);
            fill.setShader(dishShader);
            c.drawRoundRect(rect, r, r, fill);

            stroke.setShader(rimShader);
            stroke.setStrokeWidth(Math.max(1f, UiKit.pxf(1.5f)));
            c.drawRoundRect(rect, r, r, stroke);
        }

        @Override public void setAlpha(int a) { fill.setAlpha(a); }
        @Override public void setColorFilter(ColorFilter cf) { fill.setColorFilter(cf); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    /** Tapered engraved metallic hairline rule with a subtle center diamond finial. */
    private static final class EngravedRuleDrawable extends Drawable {
        private final boolean mourning;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private int lastW = -1;
        private Shader lineShader;

        EngravedRuleDrawable(boolean mourning) {
            this.mourning = mourning;
        }

        @Override
        public void draw(Canvas c) {
            Rect b = getBounds();
            int w = b.width(), h = b.height();
            if (w <= 0 || h <= 0) return;
            int col = mourning ? Color.argb(140, 203, 213, 225) : Color.argb(165, 245, 208, 138);
            if (w != lastW) {
                lastW = w;
                lineShader = new LinearGradient(b.left, 0, b.right, 0,
                        new int[]{Color.TRANSPARENT, col, Color.WHITE, col, Color.TRANSPARENT},
                        new float[]{0f, 0.30f, 0.50f, 0.70f, 1f},
                        Shader.TileMode.CLAMP);
            }
            float cy = b.exactCenterY();
            float cx = b.exactCenterX();
            paint.setShader(lineShader);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(1f, UiKit.pxf(1.2f)));
            c.drawLine(b.left, cy, b.right, cy, paint);

            // Tiny center diamond finial
            float d = UiKit.pxf(3.6f);
            paint.setShader(null);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(col);
            c.save();
            c.translate(cx, cy);
            c.rotate(45f);
            c.drawRect(-d, -d, d, d, paint);
            c.restore();
        }

        @Override public void setAlpha(int a) { paint.setAlpha(a); }
        @Override public void setColorFilter(ColorFilter cf) { paint.setColorFilter(cf); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
