package com.cinetv.launcher.ui;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.TextView;

import com.cinetv.launcher.FontManager;

/**
 * Layout is designed on a 1920x1080 canvas and uniformly scaled to fit both screen dimensions,
 * preserving its 16:9 composition on 720p, 1080p, 4K, and ultrawide displays.
 */
public final class UiKit {

    /** Text colours: light ink on the dark room, black ink in the light appearance (set by {@link #init}). */
    public static int INK = Color.parseColor("#F6F7FA");
    public static int INK_DIM = Color.argb(176, 232, 238, 248);
    public static int INK_FAINT = Color.argb(108, 224, 232, 244);
    public static final int INK_DARK = Color.parseColor("#0A0E17");
    private static boolean light;

    private static float scale = 1f;
    private static float userFontMultiplier = 1f;

    private UiKit() {}

    public static void init(Context ctx) {
        android.util.DisplayMetrics metrics = ctx.getResources().getDisplayMetrics();
        float uiMultiplier = com.cinetv.launcher.service.Prefs.uiScaleMultiplier(ctx);
        userFontMultiplier = com.cinetv.launcher.service.Prefs.fontScaleMultiplier(ctx);
        float widthScale = metrics.widthPixels / 1920f;
        float heightScale = metrics.heightPixels / 1080f;
        scale = Math.max(0.1f, Math.min(widthScale, heightScale)) * uiMultiplier;
        light = com.cinetv.launcher.service.ThemeManager.isLight(ctx);
        INK = light ? Color.parseColor("#0A0E17") : Color.parseColor("#F6F7FA");
        INK_DIM = light ? Color.argb(175, 18, 22, 34) : Color.argb(176, 232, 238, 248);
        INK_FAINT = light ? Color.argb(115, 18, 22, 34) : Color.argb(108, 224, 232, 244);
        if (com.cinetv.launcher.service.Prefs.highContrast(ctx)) {
            INK = light ? Color.BLACK : Color.WHITE;
            INK_DIM = light ? Color.argb(235, 0, 0, 0) : Color.argb(240, 255, 255, 255);
            INK_FAINT = light ? Color.argb(200, 0, 0, 0) : Color.argb(210, 255, 255, 255);
        }
    }

    public static boolean isLight() {
        return light;
    }

    /** Design pixels (1920-wide canvas) to real pixels. */
    public static int px(float design) {
        return Math.round(design * scale);
    }

    public static float pxf(float design) {
        return design * scale;
    }

    public static TextView text(Context ctx, float sizeDesignPx, int color, Typeface face) {
        TextView tv = new TextView(ctx);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_PX, pxf(sizeDesignPx) * userFontMultiplier);
        tv.setTextColor(color);
        tv.setTypeface(face);
        tv.setIncludeFontPadding(false);
        return tv;
    }

    public static TextView label(Context ctx, float size, int color) {
        return text(ctx, size, color, FontManager.getMedium(ctx));
    }

    public static TextView bold(Context ctx, float size, int color) {
        return text(ctx, size, color, FontManager.getBold(ctx));
    }

    public static TextView centered(TextView tv) {
        tv.setGravity(Gravity.CENTER);
        return tv;
    }

    /** Remotion-grade easeOutExpo deceleration curve. */
    public static final android.view.animation.Interpolator EASE_IN_OUT = MotionChoreographer.EASE_OUT_EXPO;

    /** Physics-based Remotion spring interpolator for focused cards and tiles. */
    public static final android.view.animation.Interpolator FLOW_SPRING = MotionChoreographer.SPRING_SNAPPY;

    /** Focused foreground ink on luminous spatial frosted crystal. */
    public static final int INK_FOCUSED = Color.WHITE;
    public static final int INK_FOCUSED_DIM = Color.argb(226, 234, 242, 255);

    private static final int[] LIFT_LOC = new int[2];
    private static final float[] LIFT_TILT = new float[2];

    /**
     * Physics-driven spatial focus lift: rises toward the viewer with Z-depth elevation,
     * accent-tinted shadow on API 28+, subtle focus-tracked 3D attitude tilt, and spring settle.
     */
    public static void lift(View v, boolean focused, float scaleTo, int durationMs) {
        if (v == null) return;
        Context ctx = v.getContext();
        v.animate().cancel();
        int d = Math.max(MotionChoreographer.reduced(ctx) ? 90 : 320, MotionChoreographer.scaledDuration(ctx, Math.max(340, durationMs)));
        float targetRotX = 0f, targetRotY = 0f;
        if (focused && !MotionChoreographer.reduced(ctx)) {
            android.util.DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
            v.setCameraDistance(dm.density * 3600f);
            v.getLocationOnScreen(LIFT_LOC);
            float nx = SpatialOptics.normalizeCoord(LIFT_LOC[0] + v.getWidth() * 0.5f, Math.max(1, dm.widthPixels));
            float ny = SpatialOptics.normalizeCoord(LIFT_LOC[1] + v.getHeight() * 0.5f, Math.max(1, dm.heightPixels));
            SpatialOptics.focusTiltDegrees(nx, ny, 3.6f, LIFT_TILT);
            targetRotX = LIFT_TILT[0];
            targetRotY = LIFT_TILT[1];
            if (android.os.Build.VERSION.SDK_INT >= 28) {
                SpatialEnvironment env = SpatialEnvironment.current();
                int accent = env != null ? env.glowColor() : SpatialOptics.focusAccent();
                v.setOutlineSpotShadowColor(SpatialOptics.tintedShadowColor(accent, 248));
                v.setOutlineAmbientShadowColor(SpatialOptics.tintedShadowColor(accent, 200));
            }
        } else if (android.os.Build.VERSION.SDK_INT >= 28) {
            v.setOutlineSpotShadowColor(Color.argb(185, 0, 0, 0));
            v.setOutlineAmbientShadowColor(Color.argb(120, 0, 0, 0));
        }
        v.animate()
                .scaleX(focused ? scaleTo : 1f)
                .scaleY(focused ? scaleTo : 1f)
                .rotationX(targetRotX)
                .rotationY(targetRotY)
                .translationY(focused ? -pxf(4.2f) : 0f)
                .translationZ(focused ? pxf(38) : 0f)
                .setDuration(focused ? d : Math.round(d * 0.92f))
                .setInterpolator(MotionChoreographer.EASE_SILK)
                .start();
    }

    /** Tactile 3D keycap press-sink and spring-rebound animation on activation. */
    public static void pressBounce(final View v, final Runnable onReady) {
        if (v == null) {
            if (onReady != null) onReady.run();
            return;
        }
        v.animate().cancel();
        final float origZ = v.getTranslationZ();
        final float origS = v.getScaleX() > 1.01f ? v.getScaleX() : 1.04f;
        int pressDur = MotionChoreographer.scaledDuration(v.getContext(), 68);
        int launchDur = MotionChoreographer.scaledDuration(v.getContext(), 130);
        v.animate()
                .scaleX(0.935f)
                .scaleY(0.935f)
                .translationZ(Math.max(0f, origZ - pxf(14)))
                .setDuration(pressDur)
                .setInterpolator(MotionChoreographer.EASE_OUT_EXPO)
                .withEndAction(() -> v.animate()
                        .scaleX(origS)
                        .scaleY(origS)
                        .translationZ(origZ)
                        .setDuration(launchDur)
                        .setInterpolator(MotionChoreographer.SPRING_HERO)
                        .withEndAction(() -> {
                            if (onReady != null) onReady.run();
                        })
                        .start())
                .start();
    }

    public static int withAlpha(int color, int alpha) {
        return Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color));
    }

    private static final android.os.Handler TOAST_HANDLER = new android.os.Handler(android.os.Looper.getMainLooper());
    private static View activeToastView;
    private static android.view.ViewGroup activeToastParent;
    private static android.view.WindowManager activeToastWm;
    private static final Runnable DISMISS_TOAST = UiKit::dismissActiveToast;

    public static void toast(Context ctx, int textRes) {
        if (ctx == null) return;
        toast(ctx, ctx.getString(textRes));
    }

    /**
     * System-wide themed notification banner replacing Android's default Toast.
     * Uses the active CineTV theme's glass material, accent color, and Remotion spring choreography.
     */
    public static void toast(final Context ctx, final CharSequence message) {
        if (ctx == null || message == null || message.toString().trim().isEmpty()) return;
        if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) {
            TOAST_HANDLER.post(() -> toast(ctx, message));
            return;
        }
        TOAST_HANDLER.removeCallbacks(DISMISS_TOAST);
        dismissActiveToastImmediate();

        try {
            init(ctx);
            com.cinetv.launcher.service.ThemeManager.Theme theme = com.cinetv.launcher.service.ThemeManager.current(ctx);
            int accent = theme != null ? theme.accent : Color.parseColor("#38BDF8");

            android.widget.LinearLayout box = new android.widget.LinearLayout(ctx);
            box.setOrientation(android.widget.LinearLayout.HORIZONTAL);
            box.setGravity(Gravity.CENTER_VERTICAL);
            box.setPadding(px(18), px(14), px(26), px(14));

            box.setBackground(new Glass(box, pxf(22), Glass.Style.FOCUSED));
            box.setElevation(pxf(34));
            if (android.os.Build.VERSION.SDK_INT >= 28) {
                box.setOutlineSpotShadowColor(SpatialOptics.tintedShadowColor(accent, 220));
                box.setOutlineAmbientShadowColor(SpatialOptics.tintedShadowColor(accent, 160));
            }

            View accentBar = new View(ctx);
            android.graphics.drawable.GradientDrawable barBg = new android.graphics.drawable.GradientDrawable();
            barBg.setCornerRadius(pxf(2));
            barBg.setColor(accent);
            accentBar.setBackground(barBg);
            android.widget.LinearLayout.LayoutParams blp = new android.widget.LinearLayout.LayoutParams(px(3.5f), px(22));
            blp.setMargins(0, 0, px(14), 0);
            box.addView(accentBar, blp);

            TextView tv = text(ctx, 18, INK, FontManager.getMedium(ctx));
            tv.setText(message);
            tv.setMaxWidth(px(960));
            tv.setMaxLines(3);
            tv.setEllipsize(android.text.TextUtils.TruncateAt.END);
            box.addView(tv, new android.widget.LinearLayout.LayoutParams(
                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT));

            com.cinetv.launcher.MainActivity ma = com.cinetv.launcher.MainActivity.instance;
            if (ma != null && !ma.isFinishing() && com.cinetv.launcher.MainActivity.isInFront() && ma.getHome() != null && ma.getHome().root != null) {
                android.widget.FrameLayout.LayoutParams lp = new android.widget.FrameLayout.LayoutParams(
                        android.widget.FrameLayout.LayoutParams.WRAP_CONTENT,
                        android.widget.FrameLayout.LayoutParams.WRAP_CONTENT,
                        Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
                lp.bottomMargin = px(56);
                box.setTranslationZ(pxf(280));
                ma.getHome().root.addView(box, lp);
                activeToastView = box;
                activeToastParent = ma.getHome().root;
            } else {
                Context wmCtx = com.cinetv.launcher.TvKeyInterceptorService.getInstance() != null
                        ? com.cinetv.launcher.TvKeyInterceptorService.getInstance()
                        : ctx.getApplicationContext();
                android.view.WindowManager wm = (android.view.WindowManager) wmCtx.getSystemService(Context.WINDOW_SERVICE);
                if (wm != null) {
                    int type = com.cinetv.launcher.TvKeyInterceptorService.getInstance() != null
                            ? android.view.WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
                            : (android.os.Build.VERSION.SDK_INT >= 26
                                    ? android.view.WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                                    : android.view.WindowManager.LayoutParams.TYPE_PHONE);
                    android.view.WindowManager.LayoutParams wlp = new android.view.WindowManager.LayoutParams(
                            android.view.WindowManager.LayoutParams.WRAP_CONTENT,
                            android.view.WindowManager.LayoutParams.WRAP_CONTENT,
                            type,
                            android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                                    | android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                                    | android.view.WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                            android.graphics.PixelFormat.TRANSLUCENT);
                    wlp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
                    wlp.y = px(56);
                    wm.addView(box, wlp);
                    activeToastView = box;
                    activeToastWm = wm;
                }
            }

            MotionChoreographer.enterRiseScale(box, 0, 320, 22f, 0.94f, MotionChoreographer.SPRING_GENTLE);
            TOAST_HANDLER.postDelayed(DISMISS_TOAST, 3200L);
        } catch (Throwable ignored) {
        }
    }

    private static void dismissActiveToast() {
        final View v = activeToastView;
        if (v == null) return;
        MotionChoreographer.exitFadeScale(v, 200, 0.96f, 14f, UiKit::dismissActiveToastImmediate);
    }

    private static void dismissActiveToastImmediate() {
        View v = activeToastView;
        android.view.ViewGroup p = activeToastParent;
        android.view.WindowManager wm = activeToastWm;
        activeToastView = null;
        activeToastParent = null;
        activeToastWm = null;
        if (v == null) return;
        try {
            v.animate().cancel();
            if (p != null) p.removeView(v);
            else if (wm != null) wm.removeViewImmediate(v);
        } catch (Throwable ignored) {
        }
    }
}
