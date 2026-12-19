package com.cinetv.launcher.ui;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.cinetv.launcher.device.PerformanceProfile;

/**
 * visionOS-style controls built on {@link Glass}: glass at rest, a white platter with dark content
 * when focused (the tvOS focus language), a gentle lift. Every menu, picker and panel uses these.
 */
public final class Controls {

    private Controls() {}

    /** Ensures immediate row/column containers do not clip focused controls, while preserving ScrollView & modal bounds. */
    private static void ensureParentUnclipped(View v) {
        android.view.ViewParent p = v != null ? v.getParent() : null;
        int depth = 0;
        while (p instanceof ViewGroup && depth < 3) {
            ViewGroup vg = (ViewGroup) p;
            if (vg instanceof android.widget.ScrollView) {
                break;
            }
            vg.setClipChildren(false);
            vg.setClipToPadding(false);
            p = vg.getParent();
            depth++;
        }
    }

    /** A capsule button. */
    public static TextView button(Context ctx, CharSequence text, View.OnClickListener onClick) {
        final TextView b = UiKit.bold(ctx, 19, UiKit.INK);
        b.setText(text);
        b.setGravity(Gravity.CENTER);
        b.setSingleLine(false);
        b.setMaxLines(2);
        b.setEllipsize(android.text.TextUtils.TruncateAt.END);
        b.setPadding(UiKit.px(26), UiKit.px(14), UiKit.px(26), UiKit.px(14));
        b.setFocusable(true);
        b.setClickable(true);
        final Glass g = new Glass(b, UiKit.pxf(28), Glass.Style.CONTROL);
        b.setBackground(g);
        b.setElevation(UiKit.pxf(10));
        b.setShadowLayer(UiKit.pxf(4), 0f, UiKit.pxf(1.5f), Color.argb(145, 0, 0, 0));
        b.setOnFocusChangeListener((v, has) -> {
            ensureParentUnclipped(v);
            if (has) com.cinetv.launcher.device.SystemAudio.tick(ctx);
            g.setStyle(has ? Glass.Style.FOCUSED : Glass.Style.CONTROL);
            b.setTextColor(has ? UiKit.INK_FOCUSED : UiKit.INK);
            b.setShadowLayer(has ? UiKit.pxf(8) : UiKit.pxf(4), 0f, UiKit.pxf(1.5f), Color.argb(has ? 210 : 145, 0, 0, 0));
            UiKit.lift(v, has, 1.065f, PerformanceProfile.animationMs(ctx, 350));
        });
        b.setOnClickListener(v -> {
            com.cinetv.launcher.device.SystemAudio.click(ctx);
            UiKit.pressBounce(v, () -> { if (onClick != null) onClick.onClick(v); });
        });
        return b;
    }

    /**
     * Authentic Apple iOS-style switch:
     * - Pill-shaped track: Theme-matched Accent (Green #34C759 / Gold #F59E0B / Cyan #00E5FF / Ruby #E50914) when active,
     *   iOS Red (#FF3B30 / #E53935) when inactive.
     * - Pure white circular knob with soft elevation shadow.
     */
    public static class IosSwitchView extends View {
        private boolean active;
        private float progress;
        private android.animation.ValueAnimator animator;
        private final android.graphics.Paint trackPaint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Paint thumbPaint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Paint shadowPaint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.RectF trackRect = new android.graphics.RectF();

        public IosSwitchView(Context ctx, boolean active) {
            super(ctx);
            this.active = active;
            this.progress = active ? 1.0f : 0.0f;
            thumbPaint.setColor(android.graphics.Color.WHITE);
            shadowPaint.setColor(android.graphics.Color.argb(60, 0, 0, 0));
        }

        public void setActive(boolean active) {
            setActive(active, true);
        }

        public void setActive(boolean targetActive, boolean animate) {
            if (this.active == targetActive && animator == null) return;
            this.active = targetActive;
            if (animator != null) {
                animator.cancel();
                animator = null;
            }
            if (!animate) {
                progress = targetActive ? 1.0f : 0.0f;
                invalidate();
                return;
            }
            float target = targetActive ? 1.0f : 0.0f;
            animator = android.animation.ValueAnimator.ofFloat(progress, target);
            animator.setDuration(220);
            animator.setInterpolator(new android.view.animation.DecelerateInterpolator());
            animator.addUpdateListener(a -> {
                progress = (float) a.getAnimatedValue();
                invalidate();
            });
            animator.addListener(new android.animation.AnimatorListenerAdapter() {
                @Override
                public void onAnimationEnd(android.animation.Animator animation) {
                    animator = null;
                }
            });
            animator.start();
        }

        public boolean isActive() {
            return active;
        }

        private final android.graphics.Paint rimPaint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);

        {
            rimPaint.setStyle(android.graphics.Paint.Style.STROKE);
            rimPaint.setStrokeWidth(Math.max(1f, UiKit.pxf(1.2f)));
            rimPaint.setColor(android.graphics.Color.argb(65, 255, 255, 255));
        }

        private int getThemeOnColor() {
            try {
                com.cinetv.launcher.service.ThemeManager.Theme cur = com.cinetv.launcher.service.ThemeManager.current(getContext());
                if (cur != null) {
                    if ("glass".equals(cur.id)) return android.graphics.Color.parseColor("#38BDF8");
                    if ("metal".equals(cur.id)) return android.graphics.Color.parseColor("#D8BC92");
                    if ("cinema".equals(cur.id)) return android.graphics.Color.parseColor("#F0BD5E");
                    if ("closet".equals(cur.id)) return android.graphics.Color.parseColor("#DDD8CD");
                    if ("neon".equals(cur.id)) return android.graphics.Color.parseColor("#FB5675");
                    if ("redcarpet".equals(cur.id)) return android.graphics.Color.parseColor("#F7DC88");
                    if (cur.accent != 0) return cur.accent;
                }
            } catch (Throwable ignored) {}
            return android.graphics.Color.parseColor("#38BDF8");
        }

        private static int blend(int c1, int c2, float ratio) {
            float inv = 1.0f - ratio;
            float r = android.graphics.Color.red(c1) * inv + android.graphics.Color.red(c2) * ratio;
            float g = android.graphics.Color.green(c1) * inv + android.graphics.Color.green(c2) * ratio;
            float b = android.graphics.Color.blue(c1) * inv + android.graphics.Color.blue(c2) * ratio;
            float a = android.graphics.Color.alpha(c1) * inv + android.graphics.Color.alpha(c2) * ratio;
            return android.graphics.Color.argb((int) a, (int) r, (int) g, (int) b);
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            setMeasuredDimension(UiKit.px(52), UiKit.px(28));
        }

        @Override
        protected void onDraw(android.graphics.Canvas canvas) {
            int w = getWidth();
            int h = getHeight();
            float r = h / 2f;
            trackRect.set(0.8f, 0.8f, w - 0.8f, h - 0.8f);
            int onColor = getThemeOnColor();
            int offColor = android.graphics.Color.argb(48, 255, 255, 255);
            trackPaint.setColor(blend(offColor, onColor, progress));
            canvas.drawRoundRect(trackRect, r, r, trackPaint);
            rimPaint.setColor(android.graphics.Color.argb((int) (54 + progress * 44), 255, 255, 255));
            canvas.drawRoundRect(trackRect, r, r, rimPaint);

            // Pearl-white tactile thumb with soft elevation shadow
            float thumbR = (h - UiKit.pxf(5.2f)) / 2f;
            float leftCx = thumbR + UiKit.pxf(2.8f);
            float rightCx = w - thumbR - UiKit.pxf(2.8f);
            float cx = leftCx + (rightCx - leftCx) * progress;
            float cy = h / 2f;

            canvas.drawCircle(cx, cy + UiKit.pxf(1.3f), thumbR + UiKit.pxf(0.4f), shadowPaint);
            canvas.drawCircle(cx, cy, thumbR, thumbPaint);
        }
    }

    public interface ToggleCallback {
        void onToggle(boolean newActive, TextView subtitleView, IosSwitchView switchView);
    }

    /**
     * A settings tile for on/off toggle options, featuring an authentic iOS-style switch
     * that glows with the active theme color when ON and Red (#FF3B30) when OFF.
     */
    public static LinearLayout toggleTile(Context ctx, CharSequence title, CharSequence state, boolean active, ToggleCallback onToggle) {
        final LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setFocusable(true);
        box.setClickable(true);
        box.setClipChildren(false);
        box.setClipToPadding(false);
        box.setPadding(UiKit.px(20), UiKit.px(12), UiKit.px(20), UiKit.px(12));
        final Glass g = new Glass(box, UiKit.pxf(18), Glass.Style.CONTROL);
        box.setBackground(g);
        box.setElevation(UiKit.pxf(8));

        LinearLayout top = new LinearLayout(ctx);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setOrientation(LinearLayout.HORIZONTAL);

        final TextView t = UiKit.bold(ctx, 18, UiKit.INK);
        t.setText(title);
        t.setSingleLine(false);
        t.setMaxLines(2);
        t.setLineSpacing(UiKit.pxf(1), 1f);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        top.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final IosSwitchView sw = new IosSwitchView(ctx, active);
        LinearLayout.LayoutParams swLp = new LinearLayout.LayoutParams(UiKit.px(52), UiKit.px(28));
        swLp.setMargins(UiKit.px(14), 0, 0, 0);
        top.addView(sw, swLp);

        box.addView(top);

        final TextView s = UiKit.label(ctx, 14, UiKit.INK_DIM);
        s.setText(state);
        s.setSingleLine(false);
        s.setMaxLines(3);
        s.setLineSpacing(UiKit.pxf(1.5f), 1f);
        s.setEllipsize(android.text.TextUtils.TruncateAt.END);
        s.setPadding(0, UiKit.px(4), 0, 0);
        if (state == null || state.length() == 0) s.setVisibility(View.GONE);
        box.addView(s);

        box.setOnFocusChangeListener((v, has) -> {
            ensureParentUnclipped(v);
            if (has) com.cinetv.launcher.device.SystemAudio.tick(ctx);
            g.setStyle(has ? Glass.Style.FOCUSED : Glass.Style.CONTROL);
            t.setTextColor(has ? UiKit.INK_FOCUSED : UiKit.INK);
            s.setTextColor(has ? UiKit.INK_FOCUSED_DIM : UiKit.INK_DIM);
            UiKit.lift(v, has, 1.036f, PerformanceProfile.animationMs(ctx, 350));
        });
        box.setOnClickListener(v -> {
            boolean next = !sw.isActive();
            if (!"opt_sys_audio".equals(v.getTag())) {
                com.cinetv.launcher.device.SystemAudio.toggle(ctx);
            }
            sw.setActive(next, true);
            UiKit.pressBounce(v, () -> { if (onToggle != null) onToggle.onToggle(next, s, sw); });
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(UiKit.px(4), UiKit.px(4), UiKit.px(4), UiKit.px(10));
        box.setLayoutParams(lp);
        return box;
    }

    public static LinearLayout toggleTile(Context ctx, CharSequence title, CharSequence state, boolean active, View.OnClickListener onClick) {
        return toggleTile(ctx, title, state, active, (newActive, subtitleView, switchView) -> {
            if (onClick != null) onClick.onClick(switchView);
        });
    }

    /** A settings tile: title, state lines, and a sleek vertical accent bar when active. */
    public static LinearLayout tile(Context ctx, CharSequence title, CharSequence state, boolean active, View.OnClickListener onClick) {
        final LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setFocusable(true);
        box.setClickable(true);
        box.setClipChildren(false);
        box.setClipToPadding(false);
        box.setPadding(UiKit.px(20), UiKit.px(13), UiKit.px(20), UiKit.px(13));
        final Glass g = new Glass(box, UiKit.pxf(18), Glass.Style.CONTROL);
        box.setBackground(g);

        LinearLayout top = new LinearLayout(ctx);
        top.setGravity(Gravity.CENTER_VERTICAL);
        final View accentMark = new View(ctx);
        android.graphics.drawable.GradientDrawable markBg = new android.graphics.drawable.GradientDrawable();
        markBg.setCornerRadius(UiKit.pxf(2));
        com.cinetv.launcher.service.ThemeManager.Theme curTheme = com.cinetv.launcher.service.ThemeManager.current(ctx);
        markBg.setColor(curTheme != null ? curTheme.accent : 0xFF8AD8FF);
        accentMark.setBackground(markBg);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(UiKit.px(3.5f), UiKit.px(18));
        dlp.setMargins(0, 0, UiKit.px(11), 0);
        accentMark.setVisibility(active ? View.VISIBLE : View.GONE);
        top.addView(accentMark, dlp);
        final TextView t = UiKit.bold(ctx, 18, UiKit.INK);
        t.setText(title);
        t.setSingleLine(false);
        t.setMaxLines(2);
        t.setLineSpacing(UiKit.pxf(1), 1f);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        top.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        box.addView(top);

        final TextView s = UiKit.label(ctx, 14, UiKit.INK_DIM);
        s.setText(state);
        s.setSingleLine(false);
        s.setMaxLines(3);
        s.setLineSpacing(UiKit.pxf(1.5f), 1f);
        s.setEllipsize(android.text.TextUtils.TruncateAt.END);
        s.setPadding(0, UiKit.px(4), 0, 0);
        if (state == null || state.length() == 0) s.setVisibility(View.GONE);
        box.addView(s);

        box.setOnFocusChangeListener((v, has) -> {
            ensureParentUnclipped(v);
            if (has) com.cinetv.launcher.device.SystemAudio.tick(ctx);
            g.setStyle(has ? Glass.Style.FOCUSED : Glass.Style.CONTROL);
            t.setTextColor(has ? UiKit.INK_FOCUSED : UiKit.INK);
            s.setTextColor(has ? UiKit.INK_FOCUSED_DIM : UiKit.INK_DIM);
            UiKit.lift(v, has, 1.036f, PerformanceProfile.animationMs(ctx, 350));
        });
        box.setOnClickListener(v -> {
            com.cinetv.launcher.device.SystemAudio.click(ctx);
            UiKit.pressBounce(v, () -> { if (onClick != null) onClick.onClick(v); });
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(UiKit.px(4), UiKit.px(4), UiKit.px(4), UiKit.px(10));
        box.setLayoutParams(lp);
        return box;
    }

    /** The red alarm tile at the end of Settings ("Remove CineTV"). */
    public static LinearLayout alarm(Context ctx, CharSequence title, View.OnClickListener onClick) {
        final LinearLayout box = tile(ctx, title, null, false, onClick);
        final LinearLayout top = (LinearLayout) box.getChildAt(0);
        final TextView t = (TextView) top.getChildAt(1);
        t.setTextColor(Brand.TV_RED);
        final View.OnFocusChangeListener inner = box.getOnFocusChangeListener();
        box.setOnFocusChangeListener((v, has) -> {
            inner.onFocusChange(v, has);
            t.setTextColor(has ? Color.parseColor("#FCA5A5") : Brand.TV_RED);
        });
        return box;
    }

    /** A capsule button in alarm red, for irreversible actions. */
    public static TextView alarmButton(Context ctx, CharSequence text, View.OnClickListener onClick) {
        final TextView b = button(ctx, text, onClick);
        b.setTextColor(Brand.TV_RED);
        final View.OnFocusChangeListener inner = b.getOnFocusChangeListener();
        b.setOnFocusChangeListener((v, has) -> {
            inner.onFocusChange(v, has);
            b.setTextColor(has ? Color.parseColor("#FCA5A5") : Brand.TV_RED);
        });
        return b;
    }

    /** A round icon button for the header. */
    public static FrameLayout iconButton(Context ctx, Drawable icon, CharSequence description, View.OnClickListener onClick) {
        return iconButton(ctx, icon, description, Color.argb(100, 56, 189, 248), onClick);
    }

    public static final int REST_ICON_TINT = Color.argb(216, 241, 245, 249);

    public static FrameLayout iconButton(Context ctx, Drawable icon, CharSequence description, int glowColor, View.OnClickListener onClick) {
        final FrameLayout f = new FrameLayout(ctx);
        f.setFocusable(true);
        f.setClickable(true);
        f.setContentDescription(description);
        final Glass g = new Glass(f, UiKit.pxf(30), Glass.Style.CONTROL);
        f.setBackground(g);
        f.setElevation(UiKit.pxf(12));

        // Vibrant inner focus ambient glow tagged so applyTheme can re-tint header buttons live
        final View glowView = new View(ctx);
        final android.graphics.drawable.GradientDrawable glowDrawable = new android.graphics.drawable.GradientDrawable();
        glowDrawable.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        glowDrawable.setColor(glowColor);
        glowView.setBackground(glowDrawable);
        glowView.setTag("hdr_glow");
        glowView.setAlpha(0f);
        f.addView(glowView, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        // 3D sculpted drop-shadow silhouette behind the icon for tactile floating depth
        if (icon != null && icon.getConstantState() != null) {
            final ImageView ivShadow = new ImageView(ctx);
            final Drawable sd = icon.getConstantState().newDrawable(ctx.getResources()).mutate();
            sd.setTint(Color.argb(150, 0, 0, 0));
            ivShadow.setImageDrawable(sd);
            ivShadow.setTranslationY(UiKit.pxf(2.4f));
            f.addView(ivShadow, new FrameLayout.LayoutParams(UiKit.px(24), UiKit.px(24), Gravity.CENTER));
        }

        final ImageView iv = new ImageView(ctx);
        final Drawable d = icon.mutate();
        d.setTint(REST_ICON_TINT);
        iv.setImageDrawable(d);
        iv.setTag("hdr_icon");
        f.addView(iv, new FrameLayout.LayoutParams(UiKit.px(24), UiKit.px(24), Gravity.CENTER));

        final GlassBevelView bevel = new GlassBevelView(ctx, UiKit.pxf(30), true);
        f.addView(bevel, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        f.setOnFocusChangeListener((v, has) -> {
            bevel.setFocusedState(has);
            g.setStyle(has ? Glass.Style.FOCUSED : Glass.Style.CONTROL);
            d.setTint(has ? UiKit.INK_FOCUSED : REST_ICON_TINT);
            int ms = Math.max(MotionChoreographer.reduced(ctx) ? 90 : 330, PerformanceProfile.animationMs(ctx, 370));
            iv.animate().cancel();
            iv.animate().scaleX(has ? 1.12f : 1f).scaleY(has ? 1.12f : 1f).translationY(has ? -UiKit.pxf(1.2f) : 0f)
                    .setDuration(ms).setInterpolator(MotionChoreographer.EASE_SILK).start();
            UiKit.lift(v, has, 1.13f, ms);
            glowView.animate().cancel();
            glowView.animate().alpha(has ? 0.42f : 0f).setDuration(ms).setInterpolator(MotionChoreographer.EASE_SILK).start();
            if (has) com.cinetv.launcher.device.SystemAudio.tick(ctx);
        });

        f.setOnHoverListener((v, event) -> {
            if (event.getAction() == android.view.MotionEvent.ACTION_HOVER_ENTER) {
                v.requestFocus();
            }
            return false;
        });

        f.setOnClickListener(v -> {
            com.cinetv.launcher.device.SystemAudio.click(ctx);
            UiKit.pressBounce(v, () -> { if (onClick != null) onClick.onClick(v); });
        });
        return f;
    }

    public static TextView header(Context ctx, CharSequence text) {
        TextView tv = UiKit.bold(ctx, 13, UiKit.INK_FAINT);
        tv.setText(text.toString().toUpperCase(java.util.Locale.getDefault()));
        tv.setLetterSpacing(0.16f);
        tv.setPadding(UiKit.px(6), 0, 0, UiKit.px(10));
        return tv;
    }
}
