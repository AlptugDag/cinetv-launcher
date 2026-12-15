package com.cinetv.launcher.ui;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.view.FocusFinder;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.cinetv.launcher.FontManager;
import com.cinetv.launcher.device.DeviceTweaks;
import com.cinetv.launcher.device.NightCare;
import com.cinetv.launcher.device.OptimizationRuleEngine;
import com.cinetv.launcher.device.PerformanceProfile;
import com.cinetv.launcher.device.SystemAudio;
import com.cinetv.launcher.device.TvSystemBrain;
import com.cinetv.launcher.service.ThemeManager;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Apple TV (tvOS 18) right-hand frosted glass Control Center.
 * Slides smoothly from the right edge while the Home stage gently recedes behind it.
 * Provides instant access to Aerial Cinema screensaver, Sleep TV, Night Mode, Volume & Mute,
 * Audio Output / AirPods routing, live 6-Room & 4-Layout switching, and the 104-rule TV Optimizer.
 */
public class TvControlCenter extends FrameLayout {

    public interface Actions {
        void onStartScreensaver();
        void onToggleNightMode();
        void onSelectTheme(String themeId);
        void onSelectLayout(String layoutId);
        void onQuickOptimize();
        void onOpenSettings();
    }

    private final Context ctx;
    private Actions actions;
    private View backgroundStage;
    private View returnFocus;
    private LinearLayout drawer;
    private TextView clockView;
    private TextView metaView;
    private TextView weatherLine;
    private String weatherText = "";

    public TvControlCenter(Context ctx) {
        super(ctx);
        this.ctx = ctx;
        setVisibility(GONE);
        setClickable(true);
        setClipChildren(false);
        setClipToPadding(false);
        setBackgroundColor(Color.argb(136, 4, 6, 12));
    }

    public void setActions(Actions actions) {
        this.actions = actions;
    }

    public void setBackgroundStage(View stage) {
        this.backgroundStage = stage;
    }

    public void setWeatherSummary(String summary) {
        this.weatherText = summary != null ? summary.trim() : "";
        if (weatherLine != null && isShowing()) {
            weatherLine.setText(buildRoomWeatherLine());
        }
    }

    public boolean isShowing() {
        return getVisibility() == VISIBLE;
    }

    public void open() {
        if (isShowing()) {
            rebuildContent();
            return;
        }
        android.view.ViewParent p = getParent();
        View f = p instanceof ViewGroup ? ((ViewGroup) p).findFocus() : null;
        returnFocus = f != null && !isInside(f) ? f : null;

        SystemAudio.open(ctx);
        animate().cancel();
        setAlpha(0f);
        setVisibility(VISIBLE);
        GlideScrollView.frozen = true;

        rebuildContent();

        recedeBackground(true);
        animate().alpha(1f)
                .setDuration(MotionChoreographer.scaledDuration(ctx, 220))
                .setInterpolator(MotionChoreographer.EASE_OUT_EXPO)
                .start();

        if (drawer != null) {
            float slideX = UiKit.pxf(120);
            if (MotionChoreographer.reduced(ctx)) {
                drawer.setTranslationX(0f);
                drawer.setAlpha(1f);
            } else {
                drawer.setTranslationX(slideX);
                drawer.setAlpha(0f);
                drawer.animate()
                        .translationX(0f)
                        .alpha(1f)
                        .setDuration(MotionChoreographer.scaledDuration(ctx, 320))
                        .setInterpolator(MotionChoreographer.SPRING_CINEMA)
                        .start();
            }
            post(() -> {
                View first = firstFocusable(drawer);
                if (first != null) first.requestFocus();
            });
        }
    }

    public void close() {
        if (!isShowing()) return;
        SystemAudio.back(ctx);
        animate().cancel();
        recedeBackground(false);
        int dur = MotionChoreographer.scaledDuration(ctx, 200);
        if (drawer != null && !MotionChoreographer.reduced(ctx)) {
            drawer.animate()
                    .translationX(UiKit.pxf(96))
                    .alpha(0f)
                    .setDuration(dur)
                    .setInterpolator(MotionChoreographer.EASE_OUT_QUINT)
                    .start();
        }
        animate().alpha(0f)
                .setDuration(dur)
                .setInterpolator(MotionChoreographer.EASE_OUT_QUINT)
                .withEndAction(() -> {
                    setVisibility(GONE);
                    removeAllViews();
                    drawer = null;
                    GlideScrollView.frozen = false;
                    restoreFocus();
                }).start();
    }

    public void closeImmediate() {
        animate().cancel();
        recedeBackground(false);
        setVisibility(GONE);
        removeAllViews();
        drawer = null;
        GlideScrollView.frozen = false;
        restoreFocus();
    }

    private void recedeBackground(boolean recede) {
        if (backgroundStage == null) return;
        backgroundStage.animate().cancel();
        int dur = MotionChoreographer.scaledDuration(ctx, recede ? 260 : 220);
        if (MotionChoreographer.reduced(ctx) || PerformanceProfile.lowProfile(ctx)) {
            backgroundStage.animate()
                    .alpha(recede ? 0.72f : 1f)
                    .setDuration(dur)
                    .start();
            return;
        }
        backgroundStage.setPivotX(backgroundStage.getWidth() * 0.42f);
        backgroundStage.setPivotY(backgroundStage.getHeight() * 0.5f);
        backgroundStage.animate()
                .scaleX(recede ? 0.962f : 1f)
                .scaleY(recede ? 0.962f : 1f)
                .translationX(recede ? -UiKit.pxf(28) : 0f)
                .alpha(recede ? 0.72f : 1f)
                .setDuration(dur)
                .setInterpolator(recede ? MotionChoreographer.EASE_OUT_EXPO : MotionChoreographer.SPRING_SNAPPY)
                .start();
    }

    private void restoreFocus() {
        final View f = returnFocus;
        returnFocus = null;
        if (f == null) return;
        Runnable r = () -> {
            if (f.isAttachedToWindow() && f.isShown() && f.isFocusable()) f.requestFocus();
        };
        r.run();
        post(r);
    }

    private void rebuildContent() {
        removeAllViews();
        final boolean tr = "tr".equals(Locale.getDefault().getLanguage());
        final ThemeManager.Theme theme = ThemeManager.current(ctx);
        final ThemeManager.HomeLayout layout = ThemeManager.layoutForTheme(ctx, theme.id);
        final TvSystemBrain.Snapshot snap = TvSystemBrain.inspectCached(ctx);
        final OptimizationRuleEngine.OptimizationPlan plan = OptimizationRuleEngine.lastPlan();

        drawer = new LinearLayout(ctx);
        drawer.setOrientation(LinearLayout.VERTICAL);
        drawer.setPadding(UiKit.px(28), UiKit.px(28), UiKit.px(28), UiKit.px(24));
        drawer.setBackground(Glass.panel(drawer, 36));
        drawer.setClipChildren(false);
        drawer.setClipToPadding(false);

        ScrollView scroll = new ScrollView(ctx);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroll.setClipChildren(false);
        scroll.setClipToPadding(false);

        LinearLayout body = new LinearLayout(ctx);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setClipChildren(false);
        body.setClipToPadding(false);

        // ---- 1. Hero Clock & Room Header (tvOS Control Center signature) ----
        LinearLayout topRow = new LinearLayout(ctx);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout clockCol = new LinearLayout(ctx);
        clockCol.setOrientation(LinearLayout.VERTICAL);

        Date now = new Date();
        clockView = UiKit.text(ctx, 50, UiKit.INK, FontManager.getBlack(ctx));
        clockView.setText(new SimpleDateFormat("HH:mm", Locale.getDefault()).format(now));
        clockCol.addView(clockView);

        metaView = UiKit.label(ctx, 16, UiKit.INK_DIM);
        metaView.setText(new SimpleDateFormat("EEEE, d MMMM", Locale.getDefault()).format(now));
        clockCol.addView(metaView);

        weatherLine = UiKit.bold(ctx, 14, tintAccentReadable(theme.accent));
        weatherLine.setText(buildRoomWeatherLine());
        LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        wlp.topMargin = UiKit.px(4);
        clockCol.addView(weatherLine, wlp);

        topRow.addView(clockCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        // Compact hardware badge (4K · 60Hz)
        TextView resBadge = UiKit.bold(ctx, 13, UiKit.INK);
        resBadge.setText(snap.resolutionBadge() + " · " + Math.round(snap.refreshHz > 0 ? snap.refreshHz : 60f) + "Hz");
        resBadge.setPadding(UiKit.px(12), UiKit.px(6), UiKit.px(12), UiKit.px(6));
        resBadge.setBackground(new Glass(resBadge, UiKit.pxf(14), Glass.Style.CONTROL));
        topRow.addView(resBadge);

        body.addView(topRow);
        addDivider(body);

        // ---- 2. 2x2 Quick Action Tiles (Aerial, Sleep, Night Mode, Mute) ----
        boolean nightOn = NightCare.isNightViewingModeEnabled(ctx);
        boolean muted = snap.muted;

        LinearLayout row1 = new LinearLayout(ctx);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        row1.setClipChildren(false);
        row1.addView(actionTile(
                tr ? "Sinema Perdesi" : "Aerial Cinema",
                tr ? "Ekran koruyucuyu aç" : "Start screensaver",
                false, theme.accent,
                () -> {
                    closeImmediate();
                    if (actions != null) actions.onStartScreensaver();
                }), tileLp(true));
        row1.addView(actionTile(
                tr ? "TV'yi Uyut" : "Sleep TV",
                tr ? "Bekleme moduna al" : "Enter standby",
                false, Color.parseColor("#94A3B8"),
                () -> {
                    closeImmediate();
                    DeviceTweaks.sleepPanel(ctx);
                }), tileLp(false));
        body.addView(row1);

        LinearLayout row2 = new LinearLayout(ctx);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        row2.setClipChildren(false);
        LinearLayout.LayoutParams r2lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        r2lp.topMargin = UiKit.px(10);
        row2.addView(actionTile(
                tr ? "Gece Modu" : "Night Care",
                nightOn ? (tr ? "Açık" : "Active") : (tr ? "Kapalı" : "Off"),
                nightOn, Color.parseColor("#F59E0B"),
                () -> {
                    if (actions != null) actions.onToggleNightMode();
                    rebuildContent();
                }), tileLp(true));
        row2.addView(actionTile(
                muted ? (tr ? "Ses Kapalı" : "Muted") : (tr ? "Ses Açık" : "Sound On"),
                snap.volumePercent + "%",
                muted, Color.parseColor("#38BDF8"),
                () -> {
                    toggleMute();
                    TvSystemBrain.invalidateCache();
                    rebuildContent();
                }), tileLp(false));
        body.addView(row2, r2lp);

        // ---- 3. Apple TV Volume & Audio Output Card ----
        body.addView(buildAudioCard(snap, theme.accent, tr), sectionLp(14));

        // ---- 4. Instant 6-Room Photorealistic Theme Switcher ----
        TextView roomHdr = sectionLabel(tr ? "MEKAN TEMASI" : "ARCHITECTURAL ROOM");
        body.addView(roomHdr, sectionLp(16));

        LinearLayout swatchRow = new LinearLayout(ctx);
        swatchRow.setOrientation(LinearLayout.HORIZONTAL);
        swatchRow.setGravity(Gravity.CENTER_VERTICAL);
        swatchRow.setClipChildren(false);
        for (int i = 0; i < ThemeManager.THEMES.length; i++) {
            final ThemeManager.Theme t = ThemeManager.THEMES[i];
            boolean active = t.id.equals(theme.id);
            View sw = roomSwatch(t, active);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, UiKit.px(54), 1f);
            if (i > 0) slp.leftMargin = UiKit.px(8);
            swatchRow.addView(sw, slp);
        }
        body.addView(swatchRow, sectionLp(8));

        // ---- 5. Instant 4-Layout Switcher (for active room) ----
        TextView layHdr = sectionLabel(tr ? "ANA SAYFA YERLEŞİMİ" : "HOME LAYOUT");
        body.addView(layHdr, sectionLp(14));

        LinearLayout layGrid = new LinearLayout(ctx);
        layGrid.setOrientation(LinearLayout.VERTICAL);
        layGrid.setClipChildren(false);
        for (int rowIdx = 0; rowIdx < 2; rowIdx++) {
            LinearLayout lr = new LinearLayout(ctx);
            lr.setOrientation(LinearLayout.HORIZONTAL);
            lr.setClipChildren(false);
            for (int c = 0; c < 2; c++) {
                int idx = rowIdx * 2 + c;
                if (idx >= ThemeManager.HOME_LAYOUTS.length) break;
                final ThemeManager.HomeLayout hl = ThemeManager.HOME_LAYOUTS[idx];
                boolean active = hl.id.equals(layout.id);
                View chip = layoutChip(hl, active, theme.accent);
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, UiKit.px(44), 1f);
                if (c > 0) clp.leftMargin = UiKit.px(8);
                lr.addView(chip, clp);
            }
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (rowIdx > 0) rlp.topMargin = UiKit.px(8);
            layGrid.addView(lr, rlp);
        }
        body.addView(layGrid, sectionLp(8));

        // ---- 6. 104-Rule Optimizer & Settings Studio Bar ----
        int score = plan != null ? plan.healthScore : 94;
        int fired = plan != null ? plan.triggeredRules.size() : 0;
        String optSub = plan != null
                ? (tr ? (score + "/100 Sağlık · " + fired + "/" + OptimizationRuleEngine.RULE_COUNT + " kural aktif")
                      : (score + "/100 Health · " + fired + "/" + OptimizationRuleEngine.RULE_COUNT + " rules active"))
                : (tr ? (OptimizationRuleEngine.RULE_COUNT + " kurallı derin TV optimizasyonu")
                      : (OptimizationRuleEngine.RULE_COUNT + "-rule deep TV optimization"));

        LinearLayout footerRow = new LinearLayout(ctx);
        footerRow.setOrientation(LinearLayout.HORIZONTAL);
        footerRow.setClipChildren(false);
        footerRow.addView(actionTile(
                tr ? "Akıllı Optimize" : "Smart Optimize",
                optSub,
                false, Color.parseColor("#34D399"),
                () -> {
                    closeImmediate();
                    if (actions != null) actions.onQuickOptimize();
                }), new LinearLayout.LayoutParams(0, UiKit.px(74), 1.45f));

        LinearLayout.LayoutParams setLp = new LinearLayout.LayoutParams(0, UiKit.px(74), 1f);
        setLp.leftMargin = UiKit.px(10);
        footerRow.addView(actionTile(
                tr ? "Ayarlar" : "Settings",
                tr ? "Stüdyo" : "Studio",
                false, theme.accent,
                () -> {
                    closeImmediate();
                    if (actions != null) actions.onOpenSettings();
                }), setLp);
        body.addView(footerRow, sectionLp(14));

        scroll.addView(body, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        drawer.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        FrameLayout.LayoutParams dlp = new FrameLayout.LayoutParams(
                UiKit.px(476), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.END | Gravity.CENTER_VERTICAL);
        dlp.setMargins(0, UiKit.px(28), UiKit.px(28), UiKit.px(28));
        addView(drawer, dlp);
    }

    private View buildAudioCard(final TvSystemBrain.Snapshot snap, final int accent, final boolean tr) {
        final LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setFocusable(true);
        card.setClickable(true);
        card.setPadding(UiKit.px(18), UiKit.px(14), UiKit.px(18), UiKit.px(14));
        final Glass glass = new Glass(card, UiKit.pxf(22), Glass.Style.CONTROL);
        card.setBackground(glass);

        LinearLayout top = new LinearLayout(ctx);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        final TextView title = UiKit.bold(ctx, 16, UiKit.INK);
        title.setText(snap.activeAudioRoute);
        top.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final TextView volLabel = UiKit.bold(ctx, 15, tintAccentReadable(accent));
        volLabel.setText(snap.muted ? (tr ? "SESSİZ" : "MUTE") : (snap.volumePercent + "%"));
        top.addView(volLabel);
        card.addView(top);

        // Sleek tvOS horizontal volume track
        FrameLayout track = new FrameLayout(ctx);
        GradientDrawable trackBg = new GradientDrawable();
        trackBg.setCornerRadius(UiKit.pxf(6));
        trackBg.setColor(Color.argb(56, 255, 255, 255));
        track.setBackground(trackBg);
        final View fill = new View(ctx);
        GradientDrawable fillBg = new GradientDrawable();
        fillBg.setCornerRadius(UiKit.pxf(6));
        fillBg.setColor(snap.muted ? Color.argb(120, 148, 163, 184) : accent);
        fill.setBackground(fillBg);
        track.addView(fill, new FrameLayout.LayoutParams(
                Math.max(UiKit.px(12), UiKit.px(380 * (snap.muted ? 0f : snap.volumePercent / 100f))),
                ViewGroup.LayoutParams.MATCH_PARENT));
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, UiKit.px(8));
        tlp.topMargin = UiKit.px(10);
        card.addView(track, tlp);

        final TextView hint = UiKit.label(ctx, 12, UiKit.INK_FAINT);
        hint.setText(tr ? "◀ ▶ Ses seviyesi · OK: Ses / Bluetooth çıkışı" : "◀ ▶ Volume · OK: Audio / Bluetooth output");
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hlp.topMargin = UiKit.px(8);
        card.addView(hint, hlp);

        card.setOnFocusChangeListener((v, has) -> {
            glass.setStyle(has ? Glass.Style.FOCUSED : Glass.Style.CONTROL);
            title.setTextColor(has ? UiKit.INK_DARK : UiKit.INK);
            hint.setTextColor(has ? Color.argb(190, 18, 24, 38) : UiKit.INK_FAINT);
            UiKit.lift(v, has, 1.03f, 150);
            if (has) SystemAudio.tick(ctx);
        });
        card.setOnClickListener(v -> {
            SystemAudio.click(ctx);
            closeImmediate();
            TvSystemBrain.openBluetoothSettings(ctx);
        });
        card.setOnKeyListener((v, keyCode, event) -> {
            if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
            if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT || keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                adjustVolume(keyCode == KeyEvent.KEYCODE_DPAD_RIGHT ? AudioManager.ADJUST_RAISE : AudioManager.ADJUST_LOWER);
                TvSystemBrain.invalidateCache();
                TvSystemBrain.Snapshot updated = TvSystemBrain.inspect(ctx);
                volLabel.setText(updated.muted ? (tr ? "SESSİZ" : "MUTE") : (updated.volumePercent + "%"));
                ViewGroup.LayoutParams flp = fill.getLayoutParams();
                int tw = Math.max(UiKit.px(200), track.getWidth());
                flp.width = Math.max(UiKit.px(8), Math.round(tw * (updated.muted ? 0f : updated.volumePercent / 100f)));
                fill.setLayoutParams(flp);
                SystemAudio.tick(ctx);
                return true;
            }
            return false;
        });
        return card;
    }

    private View actionTile(String label, String sub, final boolean active, final int accent, final Runnable onClick) {
        final LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setFocusable(true);
        box.setClickable(true);
        box.setPadding(UiKit.px(16), UiKit.px(12), UiKit.px(16), UiKit.px(12));
        final Glass glass = new Glass(box, UiKit.pxf(22), active ? Glass.Style.PANEL : Glass.Style.CONTROL);
        box.setBackground(glass);

        // Small status dot
        LinearLayout top = new LinearLayout(ctx);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        View dot = new View(ctx);
        GradientDrawable dd = new GradientDrawable();
        dd.setShape(GradientDrawable.OVAL);
        dd.setColor(active ? accent : Color.argb(150, Color.red(accent), Color.green(accent), Color.blue(accent)));
        dot.setBackground(dd);
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(UiKit.px(10), UiKit.px(10));
        dotLp.rightMargin = UiKit.px(10);
        top.addView(dot, dotLp);

        final TextView tv = UiKit.bold(ctx, 16, UiKit.INK);
        tv.setSingleLine(true);
        tv.setEllipsize(android.text.TextUtils.TruncateAt.END);
        tv.setText(label);
        top.addView(tv);
        box.addView(top);

        final TextView sv = UiKit.label(ctx, 12, UiKit.INK_DIM);
        sv.setSingleLine(true);
        sv.setEllipsize(android.text.TextUtils.TruncateAt.END);
        sv.setText(sub);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = UiKit.px(4);
        box.addView(sv, slp);

        box.setOnFocusChangeListener((v, has) -> {
            glass.setStyle(has ? Glass.Style.FOCUSED : (active ? Glass.Style.PANEL : Glass.Style.CONTROL));
            tv.setTextColor(has ? UiKit.INK_DARK : UiKit.INK);
            sv.setTextColor(has ? Color.argb(195, 18, 24, 38) : UiKit.INK_DIM);
            UiKit.lift(v, has, 1.045f, 150);
            if (has) SystemAudio.tick(ctx);
        });
        box.setOnClickListener(v -> {
            SystemAudio.click(ctx);
            UiKit.pressBounce(v, onClick);
        });
        return box;
    }

    private View roomSwatch(final ThemeManager.Theme t, final boolean active) {
        final FrameLayout cell = new FrameLayout(ctx);
        cell.setFocusable(true);
        cell.setClickable(true);
        int topCol = (t.palette != null && t.palette.length > 0) ? t.palette[0] : Color.rgb(24, 28, 38);
        int botCol = (t.palette != null && t.palette.length > 1) ? t.palette[1] : Color.rgb(12, 14, 20);
        final GradientDrawable bg = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{topCol, botCol});
        bg.setCornerRadius(UiKit.pxf(16));
        bg.setStroke(active ? UiKit.px(3) : UiKit.px(1),
                active ? t.accent : Color.argb(65, 255, 255, 255));
        cell.setBackground(bg);

        // Accent bar at bottom edge representing room material signature
        View bar = new View(ctx);
        GradientDrawable barD = new GradientDrawable();
        barD.setCornerRadius(UiKit.pxf(4));
        barD.setColor(t.accent);
        bar.setBackground(barD);
        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(UiKit.px(26), UiKit.px(4), Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        blp.bottomMargin = UiKit.px(8);
        cell.addView(bar, blp);

        final TextView init = UiKit.bold(ctx, 13, Color.WHITE);
        init.setText(t.name.length() >= 2 ? t.name.substring(0, 2).toUpperCase(Locale.ROOT) : t.name);
        cell.addView(init, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));

        cell.setOnFocusChangeListener((v, has) -> {
            bg.setStroke(has ? UiKit.px(3) : (active ? UiKit.px(2) : UiKit.px(1)),
                    has ? Color.WHITE : (active ? t.accent : Color.argb(65, 255, 255, 255)));
            UiKit.lift(v, has, 1.12f, 140);
            if (has) {
                SystemAudio.tick(ctx);
                if (weatherLine != null) weatherLine.setText(t.name + (weatherText.isEmpty() ? "" : (" · " + weatherText)));
            }
        });
        cell.setOnClickListener(v -> {
            SystemAudio.toggle(ctx);
            if (actions != null) actions.onSelectTheme(t.id);
            rebuildContent();
            post(() -> {
                View first = firstFocusable(drawer);
                if (first != null) first.requestFocus();
            });
        });
        return cell;
    }

    private View layoutChip(final ThemeManager.HomeLayout hl, final boolean active, final int accent) {
        final TextView tv = UiKit.bold(ctx, 13, active ? Color.WHITE : UiKit.INK_DIM);
        tv.setGravity(Gravity.CENTER);
        tv.setSingleLine(true);
        tv.setEllipsize(android.text.TextUtils.TruncateAt.END);
        boolean tr = "tr".equalsIgnoreCase(Locale.getDefault().getLanguage());
        tv.setText(tr ? hl.nameTr : hl.nameEn);
        tv.setFocusable(true);
        tv.setClickable(true);
        tv.setPadding(UiKit.px(10), UiKit.px(6), UiKit.px(10), UiKit.px(6));
        final Glass glass = new Glass(tv, UiKit.pxf(14), active ? Glass.Style.PANEL : Glass.Style.CONTROL);
        tv.setBackground(glass);

        tv.setOnFocusChangeListener((v, has) -> {
            glass.setStyle(has ? Glass.Style.FOCUSED : (active ? Glass.Style.PANEL : Glass.Style.CONTROL));
            tv.setTextColor(has ? UiKit.INK_DARK : (active ? Color.WHITE : UiKit.INK_DIM));
            UiKit.lift(v, has, 1.05f, 130);
            if (has) SystemAudio.tick(ctx);
        });
        tv.setOnClickListener(v -> {
            SystemAudio.toggle(ctx);
            if (actions != null) actions.onSelectLayout(hl.id);
            rebuildContent();
        });
        return tv;
    }

    public boolean handleKey(KeyEvent e, View focused) {
        if (!isShowing()) return false;
        int kc = e.getKeyCode();
        if (kc == KeyEvent.KEYCODE_DPAD_CENTER || kc == KeyEvent.KEYCODE_ENTER || kc == KeyEvent.KEYCODE_NUMPAD_ENTER) {
            return false;
        }
        if (e.getAction() != KeyEvent.ACTION_DOWN) return true;
        if (kc == KeyEvent.KEYCODE_BACK || kc == KeyEvent.KEYCODE_ESCAPE || kc == KeyEvent.KEYCODE_MENU) {
            close();
            return true;
        }
        int dir;
        switch (kc) {
            case KeyEvent.KEYCODE_DPAD_UP: dir = View.FOCUS_UP; break;
            case KeyEvent.KEYCODE_DPAD_DOWN: dir = View.FOCUS_DOWN; break;
            case KeyEvent.KEYCODE_DPAD_LEFT: dir = View.FOCUS_LEFT; break;
            case KeyEvent.KEYCODE_DPAD_RIGHT: dir = View.FOCUS_RIGHT; break;
            default: return false;
        }
        if (focused == null || !isInside(focused)) {
            View first = firstFocusable(this);
            if (first != null) first.requestFocus();
            return true;
        }
        // Let the audio volume card handle Left/Right directly first
        View next = FocusFinder.getInstance().findNextFocus(this, focused, dir);
        if (next != null) {
            next.requestFocus();
            return true;
        }
        if (dir == View.FOCUS_LEFT) {
            // tvOS gesture: pressing Left at the left edge of Control Center dismisses it cleanly
            close();
            return true;
        }
        return true;
    }

    private void toggleMute() {
        try {
            AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
            if (am != null) {
                am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_TOGGLE_MUTE, 0);
            }
        } catch (Throwable ignored) {}
    }

    private void adjustVolume(int direction) {
        try {
            AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
            if (am != null) {
                am.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, 0);
            }
        } catch (Throwable ignored) {}
    }

    private String buildRoomWeatherLine() {
        ThemeManager.Theme t = ThemeManager.current(ctx);
        return weatherText.isEmpty() ? t.name : (t.name + " · " + weatherText);
    }

    private TextView sectionLabel(String text) {
        TextView tv = UiKit.bold(ctx, 12, UiKit.INK_FAINT);
        tv.setLetterSpacing(0.14f);
        tv.setText(text);
        return tv;
    }

    private void addDivider(LinearLayout parent) {
        View d = new View(ctx);
        d.setBackgroundColor(Color.argb(34, 255, 255, 255));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, UiKit.px(1)));
        lp.topMargin = UiKit.px(14);
        lp.bottomMargin = UiKit.px(14);
        parent.addView(d, lp);
    }

    private LinearLayout.LayoutParams tileLp(boolean left) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, UiKit.px(74), 1f);
        if (!left) lp.leftMargin = UiKit.px(10);
        return lp;
    }

    private LinearLayout.LayoutParams sectionLp(int topDesignPx) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = UiKit.px(topDesignPx);
        return lp;
    }

    private static int tintAccentReadable(int accent) {
        int r = Math.min(255, Math.round(Color.red(accent) * 0.65f + 255 * 0.35f));
        int g = Math.min(255, Math.round(Color.green(accent) * 0.65f + 255 * 0.35f));
        int b = Math.min(255, Math.round(Color.blue(accent) * 0.65f + 255 * 0.35f));
        return Color.rgb(r, g, b);
    }

    private boolean isInside(View v) {
        for (android.view.ViewParent p = v.getParent(); p != null; p = p.getParent()) {
            if (p == this) return true;
        }
        return false;
    }

    private static View firstFocusable(ViewGroup g) {
        if (g == null) return null;
        for (int i = 0; i < g.getChildCount(); i++) {
            View c = g.getChildAt(i);
            if (c.getVisibility() != VISIBLE) continue;
            if (c instanceof ViewGroup) {
                View f = firstFocusable((ViewGroup) c);
                if (f != null) return f;
            }
            if (c.isFocusable()) return c;
        }
        return null;
    }
}
