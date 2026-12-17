package com.cinetv.launcher.ui;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.Interpolator;
import android.view.animation.PathInterpolator;

import com.cinetv.launcher.device.PerformanceProfile;
import com.cinetv.launcher.service.Prefs;

/**
 * Remotion-inspired motion choreography engine for CineTV (inspired by claude-remotion-skill).
 *
 * Design laws enforced across the launcher:
 * 1. No lonely linear fades: entrances & exits always pair opacity + spatial rise/shift + subtle scale.
 * 2. Physics-driven motion: true damped harmonic spring curves (mass, stiffness, damping) and
 *    exponential deceleration curves (easeOutExpo / easeOutQuint) instead of stiff linear tweens.
 * 3. Rhythmic stagger choreography: sibling groups (settings rows, tiles, modal sections, splash layers)
 *    cascade with tight 3-to-5 frame offsets (~48-75ms) to establish natural visual hierarchy.
 * 4. Respects accessibility (reduceMotion) and LOW-tier TVs automatically with zero per-frame allocations.
 */
public final class MotionChoreographer {

    /** Exponential out deceleration: fast authoritative launch, silky architectural settle. */
    public static final Interpolator EASE_OUT_EXPO = new PathInterpolator(0.16f, 1f, 0.3f, 1f);

    /** Velvety cinema silk deceleration: smooth, unhurried acceleration and gentle floating settle for TV navigation. */
    public static final Interpolator EASE_SILK = new PathInterpolator(0.22f, 0.86f, 0.36f, 1f);

    /** Quintic out deceleration for smooth exits and panel settles. */
    public static final Interpolator EASE_OUT_QUINT = new PathInterpolator(0.22f, 1f, 0.36f, 1f);

    /** Quartic symmetric ease for camera/spatial transitions. */
    public static final Interpolator EASE_IN_OUT_QUART = new PathInterpolator(0.76f, 0f, 0.24f, 1f);

    /** Snappy spring (Remotion stiffness=260, damping=22, mass=1.0) — focus lift, buttons, toggles. */
    public static final Interpolator SPRING_SNAPPY = new SpringInterpolator(260f, 22f, 1.0f);

    /** Cinema spring (Remotion stiffness=155, damping=19, mass=1.0) — modals, DVD cards, splash logo. */
    public static final Interpolator SPRING_CINEMA = new SpringInterpolator(155f, 19f, 1.0f);

    /** Gentle spring (Remotion stiffness=115, damping=20, mass=1.15) — toasts, ambient cards, billboards. */
    public static final Interpolator SPRING_GENTLE = new SpringInterpolator(115f, 20f, 1.15f);

    /** Hero spring with subtle expressive overshoot (stiffness=185, damping=16.5, mass=1.0) — logo & titles. */
    public static final Interpolator SPRING_HERO = new SpringInterpolator(185f, 16.5f, 1.0f);

    private MotionChoreographer() {}

    /**
     * Exact analytical damped harmonic oscillator interpolator matching Remotion's spring() physics.
     * Precomputes constants once at construction so getInterpolation() performs zero allocations.
     */
    public static final class SpringInterpolator implements Interpolator {
        private final float zeta;
        private final float omega0;
        private final float omegaD;
        private final float timeSpan;
        private final float endValue;

        public SpringInterpolator(float stiffness, float damping, float mass) {
            float m = Math.max(0.1f, mass);
            this.omega0 = (float) Math.sqrt(Math.max(1f, stiffness) / m);
            this.zeta = damping / (2f * (float) Math.sqrt(Math.max(1f, stiffness) * m));
            this.omegaD = zeta < 1f ? omega0 * (float) Math.sqrt(1f - zeta * zeta) : 0f;
            // Integrate across ~0.85s virtual spring settle window so t=1 hits equilibrium cleanly
            this.timeSpan = 0.85f;
            this.endValue = raw(1f);
        }

        private float raw(float input) {
            if (input <= 0f) return 0f;
            float t = input * timeSpan;
            if (zeta < 1f) {
                double exp = Math.exp(-zeta * omega0 * t);
                double cos = Math.cos(omegaD * t);
                double sin = Math.sin(omegaD * t);
                double k = zeta / Math.sqrt(1.0 - zeta * zeta);
                return (float) (1.0 - exp * (cos + k * sin));
            } else {
                double exp = Math.exp(-omega0 * t);
                return (float) (1.0 - exp * (1.0 + omega0 * t));
            }
        }

        @Override
        public float getInterpolation(float input) {
            if (input <= 0f) return 0f;
            if (input >= 1f) return 1f;
            float v = raw(input);
            // Smoothly normalize endpoint so it lands precisely on 1.0 with zero snap
            return endValue > 0.001f ? (v / endValue) : v;
        }
    }

    public static boolean reduced(Context ctx) {
        return ctx != null && Prefs.reduceMotion(ctx);
    }

    public static int scaledDuration(Context ctx, int baseMs) {
        if (ctx == null) return baseMs;
        if (Prefs.reduceMotion(ctx)) return Math.min(90, baseMs / 3);
        return PerformanceProfile.animationMs(ctx, baseMs);
    }

    /**
     * Remotion composite entrance: opacity + upward rise + scale settle (never a lonely fade).
     */
    public static void enterRiseScale(View v, int delayMs, int durationMs, float riseDesignPx, float fromScale, Interpolator interp) {
        if (v == null) return;
        Context ctx = v.getContext();
        v.animate().cancel();
        if (reduced(ctx)) {
            v.setAlpha(1f);
            v.setTranslationY(0f);
            v.setScaleX(1f);
            v.setScaleY(1f);
            return;
        }
        int dur = scaledDuration(ctx, durationMs);
        int del = PerformanceProfile.lowProfile(ctx) ? Math.min(delayMs, 60) : delayMs;
        v.setAlpha(0f);
        v.setTranslationY(UiKit.pxf(riseDesignPx));
        v.setScaleX(fromScale);
        v.setScaleY(fromScale);
        v.animate()
                .alpha(1f)
                .translationY(0f)
                .scaleX(1f)
                .scaleY(1f)
                .setStartDelay(del)
                .setDuration(dur)
                .setInterpolator(interp != null ? interp : SPRING_CINEMA)
                .start();
    }

    /** Convenience overload with standard cinema spring and 20dp rise + 0.95 scale. */
    public static void enterRiseScale(View v, int delayMs, int durationMs) {
        enterRiseScale(v, delayMs, durationMs, 20f, 0.95f, SPRING_CINEMA);
    }

    /**
     * Remotion composite exit: opacity + gentle vertical shift + subtle scale dissolve.
     */
    public static void exitFadeScale(View v, int durationMs, float toScale, float shiftDesignPx, Runnable onEnd) {
        if (v == null) {
            if (onEnd != null) onEnd.run();
            return;
        }
        Context ctx = v.getContext();
        v.animate().cancel();
        int dur = scaledDuration(ctx, durationMs);
        v.animate()
                .alpha(0f)
                .scaleX(toScale)
                .scaleY(toScale)
                .translationY(UiKit.pxf(shiftDesignPx))
                .setDuration(dur)
                .setInterpolator(EASE_OUT_QUINT)
                .withEndAction(() -> {
                    v.setTranslationY(0f);
                    v.setScaleX(1f);
                    v.setScaleY(1f);
                    if (onEnd != null) onEnd.run();
                })
                .start();
    }

    /**
     * Staggers direct visible children of a ViewGroup with Remotion-style 3-to-5 frame offsets (~50ms).
     * Caps animated children on low-RAM TVs so large lists never cause layout jank.
     */
    public static void staggerChildren(ViewGroup parent, int stepMs, int baseDelayMs, int maxAnimated) {
        if (parent == null || parent.getChildCount() == 0) return;
        Context ctx = parent.getContext();
        if (reduced(ctx)) return;
        boolean low = PerformanceProfile.lowProfile(ctx);
        int limit = low ? Math.min(maxAnimated, 5) : maxAnimated;
        int step = low ? Math.min(stepMs, 35) : stepMs;
        int idx = 0;
        for (int i = 0; i < parent.getChildCount(); i++) {
            View child = parent.getChildAt(i);
            if (child.getVisibility() != View.VISIBLE) continue;
            if (idx < limit) {
                enterRiseScale(child, baseDelayMs + idx * step, 340, 16f, 0.965f, SPRING_CINEMA);
                idx++;
            }
        }
    }

    /**
     * Horizontal focus-card micro-choreography for left-to-right rail / tab switches.
     */
    public static void enterSlideHorizontal(View v, float fromDesignX, int durationMs) {
        if (v == null) return;
        Context ctx = v.getContext();
        v.animate().cancel();
        if (reduced(ctx)) {
            v.setAlpha(1f);
            v.setTranslationX(0f);
            v.setScaleX(1f);
            v.setScaleY(1f);
            return;
        }
        v.setAlpha(0f);
        v.setTranslationX(UiKit.pxf(fromDesignX));
        v.setScaleX(0.985f);
        v.setScaleY(0.985f);
        v.animate()
                .alpha(1f)
                .translationX(0f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(scaledDuration(ctx, durationMs))
                .setInterpolator(EASE_OUT_EXPO)
                .start();
    }
}
