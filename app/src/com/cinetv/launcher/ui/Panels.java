package com.cinetv.launcher.ui;

import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.os.Build;
import android.os.Environment;
import android.text.InputType;
import android.view.Display;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

import org.json.JSONArray;
import org.json.JSONObject;

import com.cinetv.launcher.FontManager;
import com.cinetv.launcher.HomeGuard;
import com.cinetv.launcher.MainActivity;
import com.cinetv.launcher.R;
import com.cinetv.launcher.TvKeyInterceptorService;
import com.cinetv.launcher.ai.EmaLightningTts;
import com.cinetv.launcher.ai.LlmClient;
import com.cinetv.launcher.device.DeviceTweaks;
import com.cinetv.launcher.device.HardwareKeys;
import com.cinetv.launcher.device.MemoryOptimizer;
import com.cinetv.launcher.device.NuvioSetup;
import com.cinetv.launcher.device.PerformanceProfile;
import com.cinetv.launcher.device.PictureCalibration;
import com.cinetv.launcher.device.TvSystemBrain;
import com.cinetv.launcher.remote.RemotePairing;
import com.cinetv.launcher.service.AppCatalog;
import com.cinetv.launcher.service.AppLauncher;
import com.cinetv.launcher.service.AppUpdater;
import com.cinetv.launcher.service.MovieCatalog;
import com.cinetv.launcher.service.Prefs;
import com.cinetv.launcher.service.SecretStore;
import com.cinetv.launcher.service.ThemeManager;

import java.util.Locale;

/** The glass windows opened from the home screen: settings, pairing, keys, city, remote keys, benchmark. */
public final class Panels {

    /** Things a panel asks the home screen to do. */
    public interface Actions {
        void applyTheme(String id);
        void applyAppearance();
        void setSpatial(boolean on);
        void setDvdCases(boolean on);
        void setTrailerMoments(boolean on);
        void startTour();
        void onPerformanceChanged();
        void previewScreensaver();
        void curate(String mood);
        void refreshWeather();
        void onKeysChanged();
        void reboot();
        void search(String query);
        void onAppsChanged();
    }

    public interface PartyLauncher {
        void launchSnake();
        void launchQuiz();
        void launchRoulette();
        void launchSessiz();
    }

    private Panels() {}

    /** API 23-safe local functional interfaces (avoiding java.util.function.* which requires API 24+). */
    private interface CategoryRenderer { void render(int page, boolean animate); }
    private interface KeyActionChooser { void show(int keyCode, int scanCode); }

    // ---- Settings Studio (2-Pane Apple tvOS + Projectivy Kyant0 Liquid Glass Architecture) ------

    public static final int PAGE_THEMES = 0;
    public static final int PAGE_VISUAL = 1;
    public static final int PAGE_AI = 2;
    public static final int PAGE_SYSTEM = 3;
    public static final int PAGE_CONTROL = 4;
    public static final int PAGE_ABOUT = 5;

    private static final int CATEGORY_COUNT = 6;
    private static final int[] CATEGORY_ACCENTS = {
            0xFFF59E0B, // 0: Themes & Atmosphere (Amber Gold)
            0xFF38BDF8, // 1: Cinema & 3D Showcase (Optical Cyan)
            0xFFC084FC, // 2: Gemini AI & Voice (Iris Violet)
            0xFF34D399, // 3: TV System & Hardware (Emerald Signal)
            0xFF60A5FA, // 4: Performance & Control (Cobalt Blue)
            0xFFFB7185  // 5: About & Recovery (Ruby Rose)
    };

    public static void settings(final Context ctx, final ModalHost host, final Actions a) {
        host.push(() -> buildSettings(ctx, host, a, PAGE_THEMES, null));
    }

    private static View buildSettings(final Context ctx, final ModalHost host, final Actions a) {
        return buildSettings(ctx, host, a, PAGE_THEMES, null);
    }

    private static View buildSettings(final Context ctx, final ModalHost host, final Actions a, final String focusTag) {
        return buildSettings(ctx, host, a, inferSettingsPage(focusTag), focusTag);
    }

    private static int inferSettingsPage(String focusTag) {
        if (focusTag == null) return PAGE_THEMES;
        if (focusTag.startsWith("theme_") || focusTag.startsWith("layout_") || focusTag.startsWith("opt_night")) return PAGE_THEMES;
        if (focusTag.startsWith("opt_bevel") || focusTag.startsWith("opt_ambilight")
                || focusTag.startsWith("opt_trailers") || focusTag.startsWith("opt_cinematic")
                || focusTag.startsWith("opt_trailer") || focusTag.startsWith("opt_sys_audio")
                || focusTag.startsWith("opt_game") || focusTag.startsWith("opt_cinesub")
                || focusTag.startsWith("opt_dvd")) return PAGE_VISUAL;
        if (focusTag.startsWith("opt_ema") || focusTag.startsWith("opt_gamze")
                || focusTag.startsWith("opt_tts") || focusTag.startsWith("opt_ai")) return PAGE_AI;
        if (focusTag.startsWith("opt_sys_") || focusTag.startsWith("opt_cec")
                || focusTag.startsWith("opt_afr") || focusTag.startsWith("opt_allm")
                || focusTag.startsWith("opt_surround") || focusTag.startsWith("opt_livetv")
                || focusTag.startsWith("opt_input_")) return PAGE_SYSTEM;
        if (focusTag.startsWith("opt_nuvio") || focusTag.startsWith("opt_home")
                || focusTag.startsWith("opt_accessibility") || focusTag.startsWith("opt_adb")) return PAGE_CONTROL;
        return PAGE_THEMES;
    }

    private static View buildSettings(final Context ctx, final ModalHost host, final Actions a, final int initialPage, final String focusTag) {
        final android.util.DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
        final int settingsW = Math.round(dm.widthPixels * 0.88f);
        final int settingsH = Math.round(dm.heightPixels * 0.82f);
        final boolean tr = "tr".equals(Locale.getDefault().getLanguage());
        final ThemeManager.Theme curTheme = ThemeManager.current(ctx);
        final TvSystemBrain.Snapshot snap = TvSystemBrain.inspectCached(ctx);
        final int startPage = Math.max(0, Math.min(CATEGORY_COUNT - 1, initialPage));

        final LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setClipChildren(true);
        root.setClipToPadding(true);
        root.setLayoutParams(new LinearLayout.LayoutParams(settingsW, settingsH));

        // ── Top Studio Header Bar ────────────────────────────────────────────
        LinearLayout head = new LinearLayout(ctx);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(UiKit.px(32), UiKit.px(14), UiKit.px(32), UiKit.px(12));

        ImageView logo = new ImageView(ctx);
        logo.setImageBitmap(Brand.mark(ctx));
        head.addView(logo, new LinearLayout.LayoutParams(UiKit.px(34), UiKit.px(34)));

        TextView titleTv = UiKit.bold(ctx, 22, UiKit.INK);
        titleTv.setText(tr ? "  Ayarlar Stüdyosu" : "  Settings Studio");
        head.addView(titleTv);

        // Dual swatch badge for active theme
        View themeSwatch = makeThemeSwatchBadge(ctx, curTheme.accent, curTheme.accentSecondary, 14);
        LinearLayout.LayoutParams swLp = new LinearLayout.LayoutParams(UiKit.px(26), UiKit.px(14));
        swLp.setMargins(UiKit.px(16), 0, UiKit.px(8), 0);
        head.addView(themeSwatch, swLp);

        TextView statusTv = UiKit.label(ctx, 13, UiKit.INK_DIM);
        statusTv.setSingleLine(true);
        statusTv.setEllipsize(android.text.TextUtils.TruncateAt.END);
        statusTv.setText(themeName(ctx, curTheme) + "  ·  " + snap.compactStatusLine(tr) + "  ·  v" + AppUpdater.currentVersion(ctx));
        head.addView(statusTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView navHint = UiKit.label(ctx, 12, UiKit.withAlpha(UiKit.INK, 155));
        navHint.setText(tr ? "← / → Bölümler  ·  OK Seç  ·  Geri: Kapat" : "← / → Sections  ·  OK Select  ·  Back: Close");
        head.addView(navHint);
        root.addView(head);

        // Subtle horizontal optical hairline divider
        View divider = new View(ctx);
        divider.setBackgroundColor(UiKit.withAlpha(UiKit.INK, 26));
        LinearLayout.LayoutParams divLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, UiKit.px(1)));
        divLp.setMargins(UiKit.px(28), 0, UiKit.px(28), UiKit.px(8));
        root.addView(divider, divLp);

        // ── 2-Pane Architectural Workspace (Left Rail + Right Detail Stage) ──
        LinearLayout body = new LinearLayout(ctx);
        body.setOrientation(LinearLayout.HORIZONTAL);
        body.setClipChildren(false);
        body.setClipToPadding(false);
        body.setPadding(UiKit.px(24), UiKit.px(6), UiKit.px(24), UiKit.px(16));
        root.addView(body, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        final int railWidth = Math.max(UiKit.px(250), Math.min(UiKit.px(300), Math.round(settingsW * 0.245f)));
        final LinearLayout railBox = new LinearLayout(ctx);
        railBox.setOrientation(LinearLayout.VERTICAL);
        railBox.setClipChildren(false);
        railBox.setClipToPadding(false);
        railBox.setPadding(UiKit.px(12), UiKit.px(14), UiKit.px(12), UiKit.px(14));
        railBox.setBackground(new Glass(railBox, UiKit.pxf(22), Glass.Style.PANEL));
        LinearLayout.LayoutParams railLp = new LinearLayout.LayoutParams(railWidth, ViewGroup.LayoutParams.MATCH_PARENT);
        railLp.rightMargin = UiKit.px(18);
        body.addView(railBox, railLp);

        // Right Workspace container with scroll & indicators
        final FrameLayout rightFrame = new FrameLayout(ctx);
        rightFrame.setClipChildren(true);
        rightFrame.setClipToPadding(true);
        rightFrame.setBackground(new Glass(rightFrame, UiKit.pxf(22), Glass.Style.PANEL));
        body.addView(rightFrame, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));

        final LinearLayout workspace = new LinearLayout(ctx);
        workspace.setOrientation(LinearLayout.VERTICAL);
        workspace.setClipChildren(false);
        workspace.setClipToPadding(false);
        workspace.setPadding(UiKit.px(24), UiKit.px(18), UiKit.px(24), UiKit.px(28));

        final ScrollView scroll = new ScrollView(ctx);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setClipChildren(true);
        scroll.setClipToPadding(true);
        scroll.setFillViewport(true);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroll.addView(workspace, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        rightFrame.addView(scroll, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        final String[] catGlyphs = {"◈", "▶", "✦", "⚙", "⚡", "◎"};
        final String[] catTitles = {
                tr ? "Temalar & Atmosfer" : "Themes & Atmosphere",
                tr ? "Sinema & 3D Vitrin" : "Cinema & 3D Showcase",
                tr ? "Gemini AI & Ses" : "Gemini AI & Voice",
                tr ? "TV Sistemi & Donanım" : "TV System & Hardware",
                tr ? "Performans & Kontrol" : "Performance & Control",
                tr ? "Hakkında & Kurtarma" : "About & Recovery"
        };
        final String[] catSubs = {
                themeName(ctx, curTheme),
                tr ? "Liquid Glass · 3D · Ses" : "Liquid Glass · 3D · Audio",
                (LlmClient.isConfigured(ctx) ? "Gemini" : (tr ? "Kurulum Bekliyor" : "Setup Needed"))
                        + " · " + String.format(Locale.US, "%.2fx", EmaLightningTts.speechSpeed(ctx)),
                snap.resolutionBadge() + " · " + (snap.cecEnabled ? "CEC" : "TV"),
                ctx.getString(tierRes(PerformanceProfile.tier(ctx))),
                "v" + AppUpdater.currentVersion(ctx)
        };

        final int[] activePage = { -1 };
        final LinearLayout[] railItems = new LinearLayout[CATEGORY_COUNT];
        final Glass[] railGlasses = new Glass[CATEGORY_COUNT];
        final GradientDrawable[] railSelectedBgs = new GradientDrawable[CATEGORY_COUNT];
        final View[] railIndicators = new View[CATEGORY_COUNT];
        final GradientDrawable[] railIndicatorBgs = new GradientDrawable[CATEGORY_COUNT];
        final TextView[] railTitleViews = new TextView[CATEGORY_COUNT];
        final TextView[] railSubViews = new TextView[CATEGORY_COUNT];
        final TextView[] railGlyphViews = new TextView[CATEGORY_COUNT];
        final List<LinearLayout> currentRows = new ArrayList<>();

        final Runnable refreshRailStyles = () -> {
            for (int i = 0; i < CATEGORY_COUNT; i++) {
                boolean selected = (i == activePage[0]);
                boolean focused = railItems[i] != null && railItems[i].hasFocus();
                int accent = CATEGORY_ACCENTS[i % CATEGORY_ACCENTS.length];
                if (railItems[i] != null) {
                    if (focused && railGlasses[i] != null) {
                        railGlasses[i].setStyle(Glass.Style.FOCUSED);
                        railItems[i].setBackground(railGlasses[i]);
                    } else if (selected && railSelectedBgs[i] != null) {
                        railItems[i].setBackground(railSelectedBgs[i]);
                    } else {
                        railItems[i].setBackground(null);
                    }
                }
                if (railIndicators[i] != null && railIndicatorBgs[i] != null) {
                    railIndicatorBgs[i].setColor(focused ? Color.WHITE : accent);
                    railIndicators[i].setAlpha(selected || focused ? 1f : 0f);
                }
                if (railGlyphViews[i] != null) {
                    railGlyphViews[i].setTextColor(focused ? UiKit.INK_FOCUSED : (selected ? accent : UiKit.withAlpha(UiKit.INK, 155)));
                }
                if (railTitleViews[i] != null) {
                    railTitleViews[i].setTextColor(focused ? UiKit.INK_FOCUSED : (selected ? UiKit.INK : UiKit.withAlpha(UiKit.INK, 198)));
                }
                if (railSubViews[i] != null) {
                    railSubViews[i].setTextColor(focused ? UiKit.INK_FOCUSED_DIM : UiKit.INK_DIM);
                }
            }
        };

        final int workspaceCols = (settingsW - railWidth) >= UiKit.px(980) ? 2 : 2;
        final CategoryRenderer renderCategory = (page, animate) -> {
            if (activePage[0] == page && workspace.getChildCount() > 0) return;
            activePage[0] = page;
            refreshRailStyles.run();

            workspace.removeAllViews();
            workspace.setTag(null);
            currentRows.clear();
            scroll.scrollTo(0, 0);

            int accent = CATEGORY_ACCENTS[page % CATEGORY_ACCENTS.length];

            // Category Hero Banner inside Right Workspace
            LinearLayout catHero = new LinearLayout(ctx);
            catHero.setTag("cat_hero");
            catHero.setOrientation(LinearLayout.HORIZONTAL);
            catHero.setGravity(Gravity.CENTER_VERTICAL);
            catHero.setPadding(UiKit.px(6), UiKit.px(2), UiKit.px(6), UiKit.px(16));

            View accentPill = new View(ctx);
            GradientDrawable pillBg = new GradientDrawable();
            pillBg.setCornerRadius(UiKit.pxf(3));
            pillBg.setColor(accent);
            accentPill.setBackground(pillBg);
            LinearLayout.LayoutParams pillLp = new LinearLayout.LayoutParams(Math.max(UiKit.px(3.5f), 4), UiKit.px(28));
            pillLp.rightMargin = UiKit.px(13);
            catHero.addView(accentPill, pillLp);

            LinearLayout heroTexts = new LinearLayout(ctx);
            heroTexts.setOrientation(LinearLayout.VERTICAL);
            TextView hTitle = UiKit.bold(ctx, 24, UiKit.INK);
            hTitle.setText(catTitles[page]);
            heroTexts.addView(hTitle);
            TextView hSub = UiKit.label(ctx, 13, UiKit.INK_DIM);
            hSub.setText(categoryHeroCaption(page, tr));
            heroTexts.addView(hSub);
            catHero.addView(heroTexts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            workspace.addView(catHero);

            // Populate chosen category
            switch (page) {
                case PAGE_THEMES:
                    populateThemesCategory(ctx, host, a, workspace, tr);
                    break;
                case PAGE_VISUAL:
                    populateCinemaCategory(ctx, host, a, workspace, tr);
                    break;
                case PAGE_AI:
                    populateAiCategory(ctx, host, a, workspace, tr);
                    break;
                case PAGE_SYSTEM:
                    populateSystemBrainCategory(ctx, host, a, workspace, snap, tr);
                    break;
                case PAGE_CONTROL:
                    populateControlCategory(ctx, host, a, workspace, tr);
                    break;
                case PAGE_ABOUT:
                default:
                    populateAboutCategory(ctx, host, a, workspace, tr);
                    break;
            }

            // Gridify every section (skip child 0 which is catHero, and any custom telemetry banner tagged "raw_banner")
            int secIdx = page;
            for (int i = 1; i < workspace.getChildCount(); i++) {
                View child = workspace.getChildAt(i);
                if (child instanceof LinearLayout && !"raw_banner".equals(child.getTag())) {
                    gridify(ctx, (LinearLayout) child, workspaceCols, secIdx++, currentRows);
                }
            }

            // Wire ergonomic D-pad navigation: Left on col 0 jumps cleanly back to active Left Rail item
            for (int r = 0; r < currentRows.size(); r++) {
                final LinearLayout row = currentRows.get(r);
                final boolean isFirstRow = (r == 0);
                final boolean isLastRow = (r == currentRows.size() - 1);
                final int count = row.getChildCount();
                for (int c = 0; c < count; c++) {
                    final View tile = row.getChildAt(c);
                    final boolean isFirstCol = (c == 0);
                    final int colIdx = c;
                    tile.setOnKeyListener((v, keyCode, event) -> {
                        if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
                        if (isFirstCol && keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                            LinearLayout railBtn = railItems[activePage[0]];
                            if (railBtn != null) {
                                railBtn.requestFocus();
                                return true;
                            }
                        }
                        if (isFirstRow && keyCode == KeyEvent.KEYCODE_DPAD_UP && currentRows.size() > 1) {
                            scroll.scrollTo(0, workspace.getBottom());
                            LinearLayout lastRow = currentRows.get(currentRows.size() - 1);
                            int target = Math.min(colIdx, lastRow.getChildCount() - 1);
                            lastRow.getChildAt(target).post(() -> lastRow.getChildAt(target).requestFocus());
                            return true;
                        }
                        if (isLastRow && keyCode == KeyEvent.KEYCODE_DPAD_DOWN && currentRows.size() > 1) {
                            scroll.scrollTo(0, 0);
                            LinearLayout firstRow = currentRows.get(0);
                            int target = Math.min(colIdx, firstRow.getChildCount() - 1);
                            firstRow.getChildAt(target).post(() -> firstRow.getChildAt(target).requestFocus());
                            return true;
                        }
                        return false;
                    });
                }
            }

            if (animate) {
                MotionChoreographer.enterSlideHorizontal(workspace, 20f, 230);
                MotionChoreographer.staggerChildren(workspace, 36, 15, 6);
            }
        };

        final Runnable[] pendingSwitch = { null };
        final Runnable cancelPendingSwitch = () -> {
            if (pendingSwitch[0] != null) {
                railBox.removeCallbacks(pendingSwitch[0]);
                pendingSwitch[0] = null;
            }
        };

        // Build Left Navigation Rail Items
        for (int i = 0; i < CATEGORY_COUNT; i++) {
            final int idx = i;
            LinearLayout item = new LinearLayout(ctx);
            item.setOrientation(LinearLayout.HORIZONTAL);
            item.setGravity(Gravity.CENTER_VERTICAL);
            item.setFocusable(true);
            item.setClickable(true);
            item.setClipChildren(false);
            item.setClipToPadding(false);
            item.setPadding(UiKit.px(12), UiKit.px(13), UiKit.px(14), UiKit.px(13));
            Glass g = new Glass(item, UiKit.pxf(15), Glass.Style.FOCUSED);
            GradientDrawable selBg = new GradientDrawable();
            selBg.setCornerRadius(UiKit.pxf(15));
            selBg.setColor(Color.argb(26, 255, 255, 255));
            selBg.setStroke(Math.max(1, UiKit.px(1)), Color.argb(34, 255, 255, 255));
            item.setBackground(null);

            View ind = new View(ctx);
            GradientDrawable indBg = new GradientDrawable();
            indBg.setCornerRadius(UiKit.pxf(2));
            indBg.setColor(CATEGORY_ACCENTS[i]);
            ind.setBackground(indBg);
            LinearLayout.LayoutParams indLp = new LinearLayout.LayoutParams(Math.max(UiKit.px(3), 3), UiKit.px(24));
            indLp.rightMargin = UiKit.px(11);
            item.addView(ind, indLp);

            TextView glyph = UiKit.bold(ctx, 17, CATEGORY_ACCENTS[i]);
            glyph.setText(catGlyphs[i]);
            glyph.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams glLp = new LinearLayout.LayoutParams(UiKit.px(24), ViewGroup.LayoutParams.WRAP_CONTENT);
            glLp.rightMargin = UiKit.px(10);
            item.addView(glyph, glLp);

            LinearLayout texts = new LinearLayout(ctx);
            texts.setOrientation(LinearLayout.VERTICAL);
            TextView t = UiKit.bold(ctx, 15, UiKit.INK);
            t.setText(catTitles[i]);
            t.setSingleLine(true);
            t.setEllipsize(android.text.TextUtils.TruncateAt.END);
            texts.addView(t);

            TextView s = UiKit.label(ctx, 12, UiKit.INK_DIM);
            s.setText(catSubs[i]);
            s.setSingleLine(true);
            s.setEllipsize(android.text.TextUtils.TruncateAt.END);
            texts.addView(s);
            item.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            railItems[i] = item;
            railGlasses[i] = g;
            railSelectedBgs[i] = selBg;
            railIndicators[i] = ind;
            railIndicatorBgs[i] = indBg;
            railGlyphViews[i] = glyph;
            railTitleViews[i] = t;
            railSubViews[i] = s;

            item.setOnFocusChangeListener((v, has) -> {
                if (has) {
                    com.cinetv.launcher.device.SystemAudio.tick(ctx);
                    cancelPendingSwitch.run();
                    if (activePage[0] != idx) {
                        Runnable task = () -> {
                            pendingSwitch[0] = null;
                            if (activePage[0] != idx) renderCategory.render(idx, true);
                        };
                        pendingSwitch[0] = task;
                        railBox.postDelayed(task, 75L);
                    }
                }
                refreshRailStyles.run();
                UiKit.lift(v, has, 1.032f, PerformanceProfile.animationMs(ctx, 140));
            });

            item.setOnClickListener(v -> {
                com.cinetv.launcher.device.SystemAudio.click(ctx);
                cancelPendingSwitch.run();
                if (activePage[0] != idx) renderCategory.render(idx, true);
                if (!currentRows.isEmpty() && currentRows.get(0).getChildCount() > 0) {
                    currentRows.get(0).getChildAt(0).requestFocus();
                }
            });

            item.setOnKeyListener((v, keyCode, event) -> {
                if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
                if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                    cancelPendingSwitch.run();
                    if (activePage[0] != idx) renderCategory.render(idx, false);
                    if (!currentRows.isEmpty() && currentRows.get(0).getChildCount() > 0) {
                        currentRows.get(0).getChildAt(0).requestFocus();
                        return true;
                    }
                }
                if (keyCode == KeyEvent.KEYCODE_DPAD_UP && idx == 0) {
                    railItems[CATEGORY_COUNT - 1].requestFocus();
                    return true;
                }
                if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN && idx == CATEGORY_COUNT - 1) {
                    railItems[0].requestFocus();
                    return true;
                }
                return false;
            });

            LinearLayout.LayoutParams itemLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
            itemLp.bottomMargin = (i < CATEGORY_COUNT - 1) ? UiKit.px(8) : 0;
            railBox.addView(item, itemLp);
        }

        // Initial render & scroll arrows
        renderCategory.render(startPage, false);
        attachScrollArrows(ctx, rightFrame, scroll, workspace);

        root.post(() -> {
            if (focusTag != null) {
                View target = root.findViewWithTag(focusTag);
                if (target != null) {
                    target.requestFocus();
                    return;
                }
            }
            if (railItems[startPage] != null) {
                railItems[startPage].requestFocus();
            }
        });
        return root;
    }

    private static String categoryHeroCaption(int page, boolean tr) {
        switch (page) {
            case PAGE_THEMES:
                return tr ? "6 fotogerçekçi sinema odası, özel arka plan ve gece izleme atmosferi"
                          : "6 photorealistic cinema rooms, custom backdrop & night viewing ambiance";
            case PAGE_VISUAL:
                return tr ? "Kyant0 Liquid Glass optikleri, 3D DVD açılışı, Ambilight ve akustik ses"
                          : "Kyant0 Liquid Glass optics, 3D DVD opening, Ambilight & spatial audio";
            case PAGE_AI:
                return tr ? "Google Gemini ekosistemi, TMDB/MDBList anahtarları ve Gamze nöral TTS motoru"
                          : "Google Gemini ecosystem, TMDB/MDBList keys & Gamze neural TTS engine";
            case PAGE_SYSTEM:
                return tr ? "TV donanım beyni, canlı HDMI-CEC, AFR 24p, ALLM oyun modu, eARC ve fiziksel girişler"
                          : "TV hardware brain, live HDMI-CEC, AFR 24p, ALLM game mode, eARC & physical inputs";
            case PAGE_CONTROL:
                return tr ? "Performans profili, kumanda tuşları, başlatıcı kilidi, Nuvio ve güvenlik"
                          : "Performance tier, remote keys, launcher lock, Nuvio & security";
            default:
                return tr ? "CineTV rehberi, TV Denetçisi, güncellemeler ve güvenli kurtarma"
                          : "CineTV tour, TV Inspector, GitHub updates & safe recovery";
        }
    }

    /** Creates a sleek dual-orb palette badge previewing a theme's primary & secondary optical accents. */
    private static View makeThemeSwatchBadge(Context ctx, int primary, int secondary, int sizeDp) {
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        int sz = UiKit.px(sizeDp);

        View d1 = new View(ctx);
        GradientDrawable gd1 = new GradientDrawable();
        gd1.setShape(GradientDrawable.OVAL);
        gd1.setColor(primary);
        gd1.setStroke(Math.max(1, UiKit.px(1)), 0x88FFFFFF);
        d1.setBackground(gd1);
        box.addView(d1, new LinearLayout.LayoutParams(sz, sz));

        View d2 = new View(ctx);
        GradientDrawable gd2 = new GradientDrawable();
        gd2.setShape(GradientDrawable.OVAL);
        gd2.setColor(secondary);
        gd2.setStroke(Math.max(1, UiKit.px(1)), 0x88FFFFFF);
        d2.setBackground(gd2);
        LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(sz, sz);
        lp2.leftMargin = -UiKit.px(Math.max(3, sizeDp / 3));
        box.addView(d2, lp2);
        return box;
    }

    /** Designer Theme Studio card with dual color swatch, mood tagline & active glass highlight. */
    private static LinearLayout themeStudioTile(Context ctx, ThemeManager.Theme t, boolean active, boolean tr, View.OnClickListener onClick) {
        String tagline = tr ? t.taglineTr : t.taglineEn;
        if (tagline == null || tagline.isEmpty()) tagline = t.material;
        LinearLayout tile = Controls.tile(ctx, themeName(ctx, t), tagline, active, onClick);
        View topRow = tile.getChildCount() > 0 ? tile.getChildAt(0) : null;
        if (topRow instanceof LinearLayout) {
            View badge = makeThemeSwatchBadge(ctx, t.accent, t.accentSecondary, 16);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            blp.rightMargin = UiKit.px(10);
            ((LinearLayout) topRow).addView(badge, 0, blp);
        }
        return tile;
    }

    // ── Category 0: Temalar & Atmosfer ──────────────────────────────────────────────────────────
    private static void populateThemesCategory(final Context ctx, final ModalHost host, final Actions a, LinearLayout cols, final boolean tr) {
        LinearLayout c1 = column(ctx, cols, tr ? "Fotogerçekçi Sinema Odaları (6 Mekan)" : "Photorealistic Cinema Rooms (6 Spaces)", 0);
        ThemeManager.Theme current = ThemeManager.current(ctx);
        for (int k = 0; k < ThemeManager.THEMES.length; k++) {
            final ThemeManager.Theme t = ThemeManager.THEMES[k];
            final String themeTag = "theme_" + t.id;
            LinearLayout tile = themeStudioTile(ctx, t, t.id.equals(current.id), tr, v -> {
                a.applyTheme(t.id);
                host.replace(() -> buildSettings(ctx, host, a, PAGE_THEMES, themeTag));
            });
            tile.setTag(themeTag);
            c1.addView(tile);
        }

        boolean customBg = ThemeManager.usesCustomWallpaper(ctx);
        c1.addView(Controls.tile(ctx, ctx.getString(R.string.background),
                ctx.getString(customBg ? R.string.background_custom : R.string.background_hint), customBg,
                v -> host.push(() -> buildPairing(ctx, host, "background"))));
        if (customBg) {
            c1.addView(Controls.tile(ctx,
                    tr ? "Temanın Arka Planına Dön" : "Restore Theme Background",
                    tr ? "Özel fotoğrafı kaldırıp temanın mimari sahnesine dön" : "Remove custom picture and restore architectural room scene",
                    false, v -> {
                        a.applyTheme(ThemeManager.current(ctx).id);
                        host.replace(() -> buildSettings(ctx, host, a, PAGE_THEMES, "theme_" + ThemeManager.current(ctx).id));
                    }));
        }

        LinearLayout c2 = column(ctx, cols,
                tr ? "Gece İzleme & Uyku Atmosferi" : "Night Viewing & Sleep Ambiance", 0);
        boolean nightViewActive = com.cinetv.launcher.device.NightCare.isNightViewingModeActive(ctx);
        boolean visualPref = com.cinetv.launcher.device.NightCare.isVisualPrefEnabled(ctx);
        boolean audioPref = com.cinetv.launcher.device.NightCare.isAudioPrefEnabled(ctx);

        final LinearLayout visualTile = Controls.toggleTile(ctx,
                tr ? "↳ Gece Göz Koruma Filtresi" : "↳ Night Eye-Care Warm Tone",
                visualPref ? (tr ? "Açık · Sıcak amber ton" : "On · Warm amber tone") : (tr ? "Kapalı" : "Off"),
                visualPref, (newActive, subLabel, sw) -> {
                    com.cinetv.launcher.device.NightCare.setVisualActive(ctx, newActive);
                    subLabel.setText(newActive ? (tr ? "Açık · Sıcak amber ton" : "On · Warm amber tone") : (tr ? "Kapalı" : "Off"));
                    a.applyAppearance();
                });
        visualTile.setTag("opt_night_visual");

        final LinearLayout audioTileNight = Controls.toggleTile(ctx,
                tr ? "↳ Gece Dinamik Ses Dengeleme" : "↳ Night Dynamic Audio Leveling",
                audioPref ? (tr ? "Açık · Fısıltı & ses sınırı aktif" : "On · Volume capped & leveled") : (tr ? "Kapalı" : "Off"),
                audioPref, (newActive, subLabel, sw) -> {
                    com.cinetv.launcher.device.NightCare.setAudioActive(ctx, newActive);
                    subLabel.setText(newActive ? (tr ? "Açık · Fısıltı & ses sınırı aktif" : "On · Volume capped & leveled") : (tr ? "Kapalı" : "Off"));
                });
        audioTileNight.setTag("opt_night_audio");

        LinearLayout nightTile = Controls.toggleTile(ctx,
                tr ? "Gece İzleme Modu (23:00 - 05:00)" : "Night Viewing Mode (23:00 - 05:00)",
                nightViewActive ? (tr ? "Açık · 23:00-05:00 arası otomatik" : "On · Active 23:00-05:00") : (tr ? "Kapalı" : "Off"),
                nightViewActive, (newActive, subLabel, sw) -> {
                    com.cinetv.launcher.device.NightCare.setNightViewingMode(ctx, newActive);
                    subLabel.setText(newActive ? (tr ? "Açık · 23:00-05:00 arası otomatik" : "On · Active 23:00-05:00") : (tr ? "Kapalı" : "Off"));
                    visualTile.setAlpha(newActive ? 1.0f : 0.5f);
                    audioTileNight.setAlpha(newActive ? 1.0f : 0.5f);
                    a.applyAppearance();
                });
        nightTile.setTag("opt_night_view_mode");
        visualTile.setAlpha(nightViewActive ? 1.0f : 0.5f);
        audioTileNight.setAlpha(nightViewActive ? 1.0f : 0.5f);
        c2.addView(nightTile);
        c2.addView(visualTile);
        c2.addView(audioTileNight);
        c2.addView(Controls.tile(ctx, ctx.getString(R.string.night_title), nightState(ctx),
                com.cinetv.launcher.device.NightCare.sleepMinutesLeft(ctx) > 0,
                v -> host.push(() -> buildNight(ctx, host, a))));
    }

    // ── Category 1: Sinema & 3D Vitrin ──────────────────────────────────────────────────────────
    private static void populateCinemaCategory(final Context ctx, final ModalHost host, final Actions a, LinearLayout cols, final boolean tr) {
        LinearLayout cVisual = column(ctx, cols, tr ? "Optik Cam & 3D Vitrin Deneyimi" : "Optical Glass & 3D Showcase", 0);

        boolean bevel = Prefs.glassBevel(ctx);
        LinearLayout bevelTile = Controls.toggleTile(ctx, ctx.getString(R.string.glass_bevel),
                bevel ? (tr ? "Açık · Kyant0 Prizmatik Kristal Kırılma" : "On · Kyant0 Prismatic Refraction") : ctx.getString(R.string.state_off),
                bevel, (newActive, subLabel, sw) -> {
                    Prefs.setFlag(ctx, Prefs.GLASS_BEVEL, newActive);
                    subLabel.setText(newActive ? (tr ? "Açık · Kyant0 Prizmatik Kristal Kırılma" : "On · Kyant0 Prismatic Refraction") : ctx.getString(R.string.state_off));
                    GlassBevelView.setAberrationEnabled(newActive);
                });
        bevelTile.setTag("opt_bevel");
        cVisual.addView(bevelTile);

        boolean dvd = Prefs.dvdAnimation(ctx);
        LinearLayout dvdTile = Controls.toggleTile(ctx, ctx.getString(R.string.dvd_animation),
                dvd ? (tr ? "Açık · 3D Kapak Açılışı & Disk Işıltısı" : "On · 3D Case Opening & Disc Sheen") : ctx.getString(R.string.state_off),
                dvd, (newActive, subLabel, sw) -> {
                    Prefs.setFlag(ctx, Prefs.DVD_ANIMATION, newActive);
                    subLabel.setText(newActive ? (tr ? "Açık · 3D Kapak Açılışı & Disk Işıltısı" : "On · 3D Case Opening & Disc Sheen") : ctx.getString(R.string.state_off));
                });
        dvdTile.setTag("opt_dvd");
        cVisual.addView(dvdTile);

        boolean ambilight = com.cinetv.launcher.device.AmbilightSync.isEnabled(ctx);
        LinearLayout ambilightTile = Controls.toggleTile(ctx,
                tr ? "Ambilight & Arka Işık Senkronu" : "Ambilight & Backlight Sync",
                ambilight ? (tr ? "Açık · Ortam ışıkları vitrin renkleriyle senkron" : "On · Synced with poster colors") : (tr ? "Kapalı" : "Off"),
                ambilight, (newActive, subLabel, sw) -> {
                    com.cinetv.launcher.device.AmbilightSync.setEnabled(ctx, newActive);
                    subLabel.setText(newActive ? (tr ? "Açık · Ortam ışıkları vitrin renkleriyle senkron" : "On · Synced with poster colors") : (tr ? "Kapalı" : "Off"));
                });
        ambilightTile.setTag("opt_ambilight");
        cVisual.addView(ambilightTile);

        boolean trailers = Prefs.trailerMoments(ctx);
        LinearLayout trailersTile = Controls.toggleTile(ctx, ctx.getString(R.string.trailer_moments),
                trailers ? ctx.getString(R.string.trailer_moments_on) : ctx.getString(R.string.state_off),
                trailers, (newActive, subLabel, sw) -> {
                    Prefs.setFlag(ctx, Prefs.TRAILER_MOMENTS, newActive);
                    subLabel.setText(newActive ? ctx.getString(R.string.trailer_moments_on) : ctx.getString(R.string.state_off));
                    a.setTrailerMoments(newActive);
                });
        trailersTile.setTag("opt_trailers");
        cVisual.addView(trailersTile);

        boolean stageOn = Prefs.cinematicStage(ctx);
        final String stageSub = tr ? "Açık · Kaldığın yerden devam kartı" : "On · Continue watching card";
        LinearLayout stageTile = Controls.toggleTile(ctx, tr ? "Devam Kartı" : "Continue Card",
                stageOn ? stageSub : ctx.getString(R.string.state_off), stageOn, (newActive, subLabel, sw) -> {
                    Prefs.setFlag(ctx, Prefs.CINEMATIC_STAGE, newActive);
                    subLabel.setText(newActive ? stageSub : ctx.getString(R.string.state_off));
                    if (ctx instanceof MainActivity) ((MainActivity) ctx).applyCinematic();
                });
        stageTile.setTag("opt_cinematic_stage");
        cVisual.addView(stageTile);

        boolean ambient = Prefs.cinesubAmbient(ctx);
        LinearLayout ambientTile = Controls.toggleTile(ctx, tr ? "CineSUB Eşlik Modu" : "CineSUB Companion",
                ambient ? (tr ? "Açık · Sahneleri ve altyazıları otomatik tarar" : "On · Automatically scans scenes & subtitles")
                        : (tr ? "Kapalı · Sarı tuşla istediğinde açılır" : "Off · Yellow key opens on demand"),
                ambient, (newActive, subLabel, sw) -> {
                    Prefs.setCinesubAmbient(ctx, newActive);
                    subLabel.setText(newActive
                            ? (tr ? "Açık · Sahneleri ve altyazıları otomatik tarar" : "On · Automatically scans scenes & subtitles")
                            : (tr ? "Kapalı · Sarı tuşla istediğinde açılır" : "Off · Yellow key opens on demand"));
                });
        ambientTile.setTag("opt_cinesub_ambient");
        cVisual.addView(ambientTile);

        LinearLayout cAudio = column(ctx, cols, tr ? "Ses Tasarımı, Ekran Koruyucu & Tipografi" : "Sound Design, Screensaver & Typography", 0);

        boolean trailerAudio = Prefs.trailerAudio(ctx);
        LinearLayout audioTile = Controls.toggleTile(ctx, tr ? "Fragman Sesi" : "Trailer Audio",
                Prefs.trailerAudioLabel(ctx), trailerAudio, (newActive, subLabel, sw) -> {
                    Prefs.setTrailerAudio(ctx, newActive);
                    subLabel.setText(Prefs.trailerAudioLabel(ctx));
                });
        audioTile.setTag("opt_trailer_audio");
        cAudio.addView(audioTile);

        boolean sysAudio = com.cinetv.launcher.device.SystemAudio.isEnabled(ctx);
        LinearLayout sysAudioTile = Controls.toggleTile(ctx, tr ? "Arayüz & Sistem Sesleri" : "UI & System Audio",
                sysAudio ? (tr ? "Açık · Akustik sinema tınıları" : "On · Acoustic cinema chimes") : ctx.getString(R.string.state_off),
                sysAudio, (newActive, subLabel, sw) -> {
                    com.cinetv.launcher.device.SystemAudio.setEnabled(ctx, newActive);
                    subLabel.setText(newActive ? (tr ? "Açık · Akustik sinema tınıları" : "On · Acoustic cinema chimes") : ctx.getString(R.string.state_off));
                });
        sysAudioTile.setTag("opt_sys_audio");
        cAudio.addView(sysAudioTile);

        boolean gameAudio = com.cinetv.launcher.device.SystemAudio.isGameEnabled(ctx);
        LinearLayout gameAudioTile = Controls.toggleTile(ctx, tr ? "Oyun Sesleri" : "Game Sounds",
                gameAudio ? (tr ? "Açık · TV ve telefonlarda" : "On · TV and phones") : ctx.getString(R.string.state_off),
                gameAudio, (newActive, subLabel, sw) -> {
                    com.cinetv.launcher.device.SystemAudio.setGameEnabled(ctx, newActive);
                    subLabel.setText(newActive ? (tr ? "Açık · TV ve telefonlarda" : "On · TV and phones") : ctx.getString(R.string.state_off));
                });
        gameAudioTile.setTag("opt_game_audio");
        cAudio.addView(gameAudioTile);

        boolean gameVoice = Prefs.get(ctx).getBoolean("game_voice", true);
        LinearLayout gameVoiceTile = Controls.toggleTile(ctx, tr ? "Gamze Oyun Sunuculuğu" : "Gamze Hosts Games",
                gameVoice ? (tr ? "Açık · Soruları ve sonuçları okur" : "On · Reads questions and results") : ctx.getString(R.string.state_off),
                gameVoice, (newActive, subLabel, sw) -> {
                    Prefs.get(ctx).edit().putBoolean("game_voice", newActive).apply();
                    subLabel.setText(newActive ? (tr ? "Açık · Soruları ve sonuçları okur" : "On · Reads questions and results") : ctx.getString(R.string.state_off));
                });
        gameVoiceTile.setTag("opt_game_voice");
        cAudio.addView(gameVoiceTile);

        cAudio.addView(Controls.tile(ctx, ctx.getString(R.string.screensaver), screensaverLabel(ctx, tr), false,
                v -> host.push(() -> buildScreensaverPicker(ctx, host, a))));

        cAudio.addView(Controls.tile(ctx,
                tr ? "Arayüz Ölçeği & Yazı Boyutu" : "UI Scale & Typography Size",
                Prefs.uiScaleLabel(ctx) + " · " + Prefs.fontScaleLabel(ctx) + (tr ? " (Canlı Önizlemeli)" : " (Live Preview)"),
                false, v -> host.push(() -> buildScalePreviewModal(ctx, host, a))));
    }

    // ── Category 2: Gemini AI & Ses (TTS) ───────────────────────────────────────────────────────
    private static void populateAiCategory(final Context ctx, final ModalHost host, final Actions a, LinearLayout cols, final boolean tr) {
        LinearLayout cKeys = column(ctx, cols, tr ? "Google Gemini Ekosistemi & Veri Anahtarları" : "Google Gemini Ecosystem & API Keys", 0);

        String provider = LlmClient.providerName(ctx);
        LinearLayout aiKeyTile = Controls.tile(ctx, ctx.getString(R.string.ai_key),
                provider != null ? (provider + (tr ? " · Aktif (Arama, Küratörlük, CineSUB, TTS)" : " · Active (Search, Curation, CineSUB, TTS)"))
                                 : (tr ? "Ayarlı değil · Google Gemini API anahtarı gir" : "Not set · Enter Google Gemini API key"),
                provider != null, v -> host.push(() -> buildSecretInput(ctx, host, SecretStore.AI_KEY, R.string.ai_key, R.string.ai_key_hint)));
        aiKeyTile.setTag("opt_ai_key");
        cKeys.addView(aiKeyTile);

        boolean tmdb = MovieCatalog.hasTmdb(ctx);
        cKeys.addView(Controls.tile(ctx, ctx.getString(R.string.tmdb_key), ctx.getString(tmdb ? R.string.state_on : R.string.not_set), tmdb,
                v -> host.push(() -> buildSecretInput(ctx, host, SecretStore.TMDB_KEY, R.string.tmdb_key, R.string.tmdb_key_hint))));

        boolean mdb = SecretStore.has(ctx, SecretStore.MDBLIST_KEY);
        cKeys.addView(Controls.tile(ctx, ctx.getString(R.string.mdblist_key), ctx.getString(mdb ? R.string.state_on : R.string.not_set), mdb,
                v -> host.push(() -> buildSecretInput(ctx, host, SecretStore.MDBLIST_KEY, R.string.mdblist_key, R.string.mdblist_key_hint))));

        String city = Prefs.city(ctx);
        cKeys.addView(Controls.tile(ctx, ctx.getString(R.string.weather_city), city != null ? city : ctx.getString(R.string.weather_auto), city != null,
                v -> host.push(() -> buildCityInput(ctx, host, a))));

        LinearLayout cVoice = column(ctx, cols, tr ? "Gamze Sesli Asistan & Nöral TTS Motoru" : "Gamze Voice Assistant & Neural TTS Engine", 0);

        boolean emaOn = Prefs.emaTts(ctx);
        int level = Prefs.ttsLevel(ctx);
        String levelLabel = level == Prefs.TTS_LEVEL_SEARCH_ONLY ? (tr ? "Sadece Arama" : "Search Only")
                : level == Prefs.TTS_LEVEL_PROACTIVE ? (tr ? "Tam Proaktif" : "Full Proactive")
                : (tr ? "Dengeli" : "Balanced");
        LinearLayout emaTile = Controls.tile(ctx,
                tr ? "Gamze Sesli Asistan (Proaktif Seviye)" : "Gamze Voice Assistant (Proactivity)",
                emaOn ? ((tr ? "Açık · " : "On · ") + levelLabel + (tr ? " · Uzamsal ses aktif" : " · Spatial audio active"))
                      : (tr ? "Kapalı · Sesli yanıtları açmak için dokunun" : "Off · Tap to enable voice replies"),
                emaOn, v -> host.push(() -> buildTtsSettings(ctx, host, a)));
        emaTile.setTag("opt_ema_tts");
        cVoice.addView(emaTile);

        // Live TTS Speech Speed Cycler (0.85x · 1.00x · 1.15x · 1.25x)
        final float[] speeds = {0.85f, 1.00f, 1.15f, 1.25f};
        float curSpeed = EmaLightningTts.speechSpeed(ctx);
        LinearLayout speedTile = Controls.tile(ctx,
                tr ? "Konuşma Hızı (TTS)" : "Voice Speech Speed (TTS)",
                String.format(Locale.US, "%.2fx", curSpeed) + (tr ? " · Değiştirmek için OK'a basın" : " · Press OK to cycle"),
                Math.abs(curSpeed - 1.0f) > 0.02f, v -> {
                    float now = EmaLightningTts.speechSpeed(ctx);
                    int nextIdx = 0;
                    for (int s = 0; s < speeds.length; s++) {
                        if (Math.abs(speeds[s] - now) < 0.05f) {
                            nextIdx = (s + 1) % speeds.length;
                            break;
                        }
                    }
                    float next = speeds[nextIdx];
                    Prefs.get(ctx).edit().putFloat("tts_speed", next).apply();
                    UiKit.toast(ctx, (tr ? "Konuşma hızı: " : "Speech speed: ") + String.format(Locale.US, "%.2fx", next));
                    host.replace(() -> buildSettings(ctx, host, a, PAGE_AI, "opt_tts_speed"));
                });
        speedTile.setTag("opt_tts_speed");
        cVoice.addView(speedTile);

        // Live TTS Voice Source Cycler (EMA Lightning 48 kHz -> Offline TV System TTS)
        String curEngine = EmaLightningTts.engineMode(ctx);
        LinearLayout engineTile = Controls.tile(ctx,
                tr ? "TTS Ses Kaynağı" : "TTS Voice Source",
                ttsEngineLabel(curEngine, tr),
                !"system".equalsIgnoreCase(curEngine), v -> {
                    String now = EmaLightningTts.engineMode(ctx);
                    String next = "system".equalsIgnoreCase(now) ? "ema" : "system";
                    Prefs.get(ctx).edit().putString("tts_engine", next).apply();
                    UiKit.toast(ctx, ttsEngineLabel(next, tr));
                    host.replace(() -> buildSettings(ctx, host, a, PAGE_AI, "opt_tts_engine"));
                });
        engineTile.setTag("opt_tts_engine");
        cVoice.addView(engineTile);

        LinearLayout gamzeChatTile = Controls.tile(ctx,
                tr ? "Gamze · Sinema Sohbeti" : "Gamze · Cinema Chat",
                tr ? "Film analizi, felsefe ve anlık vitrin küratörlüğü için canlı sohbet"
                   : "Live multi-turn chat for film analysis & instant shelf curation",
                LlmClient.isConfigured(ctx),
                v -> host.push(() -> buildGamzeChatModal(ctx, host, a)));
        gamzeChatTile.setTag("opt_gamze_chat");
        cVoice.addView(gamzeChatTile);
    }

    private static String ttsEngineLabel(String mode, boolean tr) {
        if ("system".equalsIgnoreCase(mode)) return tr ? "Çevrimdışı TV Sistem Sesi" : "Offline TV System TTS";
        return tr ? "EMA Lightning · 48 kHz (canberk7/ema-lightning)" : "EMA Lightning · 48 kHz (canberk7/ema-lightning)";
    }

    // ── Category 3: TV Sistemi & Donanım Beyni ──────────────────────────────────────────────────
    private static void populateSystemBrainCategory(final Context ctx, final ModalHost host, final Actions a,
                                                    LinearLayout cols, final TvSystemBrain.Snapshot snap, final boolean tr) {
        // Live Hardware Telemetry Hero Banner (raw_banner — excluded from gridify)
        LinearLayout banner = new LinearLayout(ctx);
        banner.setTag("raw_banner");
        banner.setOrientation(LinearLayout.VERTICAL);
        banner.setPadding(UiKit.px(20), UiKit.px(16), UiKit.px(20), UiKit.px(16));
        banner.setBackground(new Glass(banner, UiKit.pxf(18), Glass.Style.CONTROL));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.bottomMargin = UiKit.px(18);

        TextView hwTitle = UiKit.bold(ctx, 17, 0xFF34D399);
        hwTitle.setText(snap.manufacturer + " " + snap.model + "  ·  " + snap.soc + " (" + snap.cpuCores + " Core)");
        banner.addView(hwTitle);

        TextView hwLine1 = UiKit.label(ctx, 14, UiKit.INK);
        hwLine1.setPadding(0, UiKit.px(6), 0, 0);
        hwLine1.setText((tr ? "Panel: " : "Panel: ") + snap.resolutionBadge() + " @ " + Math.round(snap.refreshHz) + "Hz"
                + "  ·  HDR: " + snap.hdrSummary()
                + "  ·  " + (tr ? "Ses Çıkışı: " : "Audio Route: ") + snap.activeAudioRoute + " (%" + snap.volumePercent + ")");
        banner.addView(hwLine1);

        TextView hwLine2 = UiKit.label(ctx, 13, UiKit.INK_DIM);
        hwLine2.setPadding(0, UiKit.px(4), 0, 0);
        hwLine2.setText("Android " + snap.androidVersion + " (API " + snap.apiLevel + ")"
                + "  ·  RAM: " + snap.ramAvailMb + " / " + snap.ramTotalMb + " MB " + (tr ? "boş" : "free")
                + "  ·  " + (tr ? "Depolama: " : "Storage: ") + snap.storageFreeGb + " / " + snap.storageTotalGb + " GB");
        banner.addView(hwLine2);
        cols.addView(banner, blp);

        // Section 3A: HDMI-CEC, Panel & Audio Passthrough Brain
        LinearLayout cBrain = column(ctx, cols, tr ? "HDMI-CEC, Görüntü Motoru & eARC Ses" : "HDMI-CEC, Display Engine & eARC Audio", 0);

        LinearLayout cecTile = Controls.toggleTile(ctx,
                tr ? "HDMI-CEC Kontrolü" : "HDMI-CEC Control",
                snap.cecEnabled ? (tr ? "Açık · TV, Soundbar ve cihazlar tek kumandayla senkron" : "On · TV, Soundbar & devices synced")
                                : (tr ? "Kapalı" : "Off"),
                snap.cecEnabled, (newActive, subLabel, sw) -> {
                    TvSystemBrain.setHdmiCecEnabled(ctx, newActive);
                    subLabel.setText(newActive
                            ? (tr ? "Açık · TV, Soundbar ve cihazlar tek kumandayla senkron" : "On · TV, Soundbar & devices synced")
                            : (tr ? "Kapalı" : "Off"));
                });
        cecTile.setTag("opt_cec_enabled");
        cBrain.addView(cecTile);

        LinearLayout cecWakeTile = Controls.toggleTile(ctx,
                tr ? "HDMI Otomatik Uyandırma" : "HDMI Auto-Wake",
                snap.cecAutoWake ? (tr ? "Açık · Cihaz açılınca TV otomatik uyanır" : "On · TV wakes with connected device")
                                 : (tr ? "Kapalı" : "Off"),
                snap.cecAutoWake, (newActive, subLabel, sw) -> {
                    TvSystemBrain.setHdmiAutoWake(ctx, newActive);
                    subLabel.setText(newActive
                            ? (tr ? "Açık · Cihaz açılınca TV otomatik uyanır" : "On · TV wakes with connected device")
                            : (tr ? "Kapalı" : "Off"));
                });
        cecWakeTile.setTag("opt_cec_wake");
        cBrain.addView(cecWakeTile);

        String afrSub = TvSystemBrain.matchFrameRateLabel(snap.matchFrameRateMode, tr);
        if (snap.afrBlocked && snap.afrBlockReason != null && !snap.afrBlockReason.isEmpty()) {
            afrSub = (tr ? "Engelli · " : "Blocked · ") + snap.afrBlockReason;
        } else if (snap.afrReadyForNuvio) {
            afrSub = afrSub + (tr ? " · Nuvio hazır" : " · Nuvio ready");
        }
        LinearLayout afrTile = Controls.tile(ctx,
                tr ? "Kare Hızı Eşleştirme (AFR 24p)" : "Match Content Frame Rate (AFR)",
                afrSub,
                snap.matchFrameRateMode != TvSystemBrain.AFR_NEVER && !snap.afrBlocked, v -> {
                    int next = TvSystemBrain.cycleMatchFrameRate(ctx);
                    UiKit.toast(ctx, TvSystemBrain.matchFrameRateLabel(next, tr));
                    host.replace(() -> buildSettings(ctx, host, a, PAGE_SYSTEM, "opt_afr_mode"));
                });
        afrTile.setTag("opt_afr_mode");
        cBrain.addView(afrTile);

        LinearLayout afrRepairTile = Controls.tile(ctx,
                tr ? "AFR & Nuvio Kare Hızı Sorununu Onar" : "Repair AFR & Nuvio Frame Rate",
                snap.afrBlocked
                        ? (tr ? "Sabit Hz kilidini kaldır, DisplayManager AFR'yi Nuvio için aç" : "Clear fixed-Hz locks and unlock DisplayManager AFR for Nuvio")
                        : (tr ? "Sistem AFR kilitlerini temizle ve DisplayManager'ı Nuvio için yenile" : "Reset OS refresh locks and commit Always AFR for Nuvio"),
                snap.afrBlocked, v -> {
                    TvSystemBrain.repairAdaptiveFrameRateForNuvio(ctx);
                    UiKit.toast(ctx, tr
                            ? "AFR onarıldı · Sabit Hz kilitleri temizlendi, Nuvio 24p algılaması açıldı"
                            : "AFR repaired · Fixed-Hz locks cleared, Nuvio 24p detection unlocked");
                    host.replace(() -> buildSettings(ctx, host, a, PAGE_SYSTEM, "opt_afr_repair"));
                });
        afrRepairTile.setTag("opt_afr_repair");
        cBrain.addView(afrRepairTile);

        LinearLayout allmTile = Controls.toggleTile(ctx,
                tr ? "ALLM Düşük Gecikmeli Oyun Modu" : "ALLM Low-Latency Game Mode",
                snap.allmEnabled ? (tr ? "Açık · Minimum görüntü işleme gecikmesi" : "On · Minimal post-processing latency")
                                 : (tr ? "Kapalı · Sinema görüntü işleme" : "Off · Cinema image processing"),
                snap.allmEnabled, (newActive, subLabel, sw) -> {
                    TvSystemBrain.setAllmGameMode(ctx, newActive);
                    subLabel.setText(newActive
                            ? (tr ? "Açık · Minimum görüntü işleme gecikmesi" : "On · Minimal post-processing latency")
                            : (tr ? "Kapalı · Sinema görüntü işleme" : "Off · Cinema image processing"));
                });
        allmTile.setTag("opt_allm_mode");
        cBrain.addView(allmTile);

        LinearLayout surroundTile = Controls.tile(ctx,
                tr ? "Surround & eARC Passthrough" : "Surround & eARC Passthrough",
                TvSystemBrain.surroundModeLabel(snap.surroundMode, tr),
                snap.surroundMode != TvSystemBrain.SURROUND_NEVER, v -> {
                    int next = TvSystemBrain.cycleSurroundMode(ctx);
                    UiKit.toast(ctx, TvSystemBrain.surroundModeLabel(next, tr));
                    host.replace(() -> buildSettings(ctx, host, a, PAGE_SYSTEM, "opt_surround_mode"));
                });
        surroundTile.setTag("opt_surround_mode");
        cBrain.addView(surroundTile);

        cBrain.addView(Controls.tile(ctx,
                tr ? "CEC Tek Tuşla Uyandırma Sinyali" : "Send CEC One-Touch-Play Pulse",
                tr ? "Bağlı AVR, Soundbar veya TV girişini anında aktif et" : "Instantly wake connected AVR, Soundbar or HDMI input",
                false, v -> {
                    TvSystemBrain.sendCecWakePulse(ctx);
                    UiKit.toast(ctx, tr ? "HDMI-CEC uyandırma sinyali gönderildi" : "HDMI-CEC wake pulse sent");
                }));

        if (AppLauncher.liveTvPackage(ctx.getPackageManager()) != null || AppLauncher.hasHdmiSource(ctx)) {
            boolean liveTv = AppCatalog.liveTvShown(ctx);
            LinearLayout liveTvTile = Controls.toggleTile(ctx, ctx.getString(R.string.live_tv_tile),
                    liveTv ? ctx.getString(R.string.live_tv_tile_on) : ctx.getString(R.string.state_off),
                    liveTv, (newActive, subLabel, sw) -> {
                        if (!newActive) AppCatalog.hide(ctx, AppLauncher.LIVE_TV);
                        else AppCatalog.addToHome(ctx, AppLauncher.LIVE_TV);
                        subLabel.setText(newActive ? ctx.getString(R.string.live_tv_tile_on) : ctx.getString(R.string.state_off));
                        a.onAppsChanged();
                    });
            liveTvTile.setTag("opt_livetv");
            cBrain.addView(liveTvTile);
        }

        // Section 3B: Live Physical HDMI & Tuner Inputs
        if (!snap.inputs.isEmpty()) {
            LinearLayout cInputs = column(ctx, cols, tr ? "Canlı Fiziksel TV Girişleri" : "Live Physical TV Inputs", 0);
            int maxIn = Math.min(snap.inputs.size(), 6);
            for (int i = 0; i < maxIn; i++) {
                final TvSystemBrain.HardwareInput hi = snap.inputs.get(i);
                String state = hi.connected ? (tr ? "Bağlı · Geçmek için OK" : "Connected · OK to switch")
                        : (hi.standby ? (tr ? "Beklemede" : "Standby") : (tr ? "Sinyal Yok" : "No Signal"));
                LinearLayout inTile = Controls.tile(ctx, hi.label + " (" + hi.kind + ")", state, hi.connected, v -> {
                    host.closeImmediate();
                    AppLauncher.openInput(ctx, hi.id);
                });
                inTile.setTag("opt_input_" + i);
                cInputs.addView(inTile);
            }
        }

        // Section 3C: Native TV OEM Settings Deep Links & Room Acoustics
        LinearLayout cNative = column(ctx, cols, tr ? "TV Yerel Sistem Ayarları & Akustik" : "Native TV System Settings & Acoustics", 0);
        cNative.addView(Controls.tile(ctx, tr ? "TV Görüntü & HDR Ayarları" : "TV Picture & HDR Settings",
                tr ? "Panel parlaklığı, renk modu ve HDR menüsünü aç" : "Open native TV picture, color & HDR settings",
                false, v -> TvSystemBrain.openPictureSettings(ctx)));
        cNative.addView(Controls.tile(ctx, tr ? "TV Ses & Hoparlör Ayarları" : "TV Sound & Speaker Settings",
                tr ? "Yerel ses çıkışı, eARC ve ekolayzer ayarları" : "Native audio output, eARC & equalizer settings",
                false, v -> TvSystemBrain.openSoundSettings(ctx)));
        cNative.addView(Controls.tile(ctx, tr ? "Bluetooth & Aksesuarlar" : "Bluetooth & Accessories",
                tr ? "Kulaklık, soundbar ve kumanda eşleştirme" : "Headphones, soundbar & remote pairing",
                false, v -> TvSystemBrain.openBluetoothSettings(ctx)));
        cNative.addView(Controls.tile(ctx, tr ? "Ağ & Wi-Fi Ayarları" : "Network & Wi-Fi Settings",
                tr ? "Bağlı ağ, Ethernet ve IP yapılandırması" : "Wi-Fi, Ethernet & IP configuration",
                false, v -> TvSystemBrain.openNetworkSettings(ctx)));
        cNative.addView(Controls.tile(ctx, tr ? "Depolama & Bellek" : "Storage & Memory",
                snap.storageFreeGb + " GB " + (tr ? "boş · TV depolama yöneticisini aç" : "free · Open TV storage manager"),
                false, v -> TvSystemBrain.openStorageSettings(ctx)));
        cNative.addView(Controls.tile(ctx, ctx.getString(R.string.tv_settings), ctx.getString(R.string.tv_settings_hint),
                false, v -> AppLauncher.openSystemSettings(ctx)));

        com.cinetv.launcher.device.AcousticsCalibrator.AudioOutputInfo outInfo = com.cinetv.launcher.device.AcousticsCalibrator.detectAudioOutput(ctx);
        boolean isCalibrated = com.cinetv.launcher.device.AcousticsCalibrator.isCalibrated(ctx);
        cNative.addView(Controls.tile(ctx,
                tr ? "Oda Akustiği & Ses Kalibrasyonu" : "Room Acoustics & Sound Calibration",
                isCalibrated ? ((tr ? "Kalibre Edildi · " : "Calibrated · ") + outInfo.name)
                             : (outInfo.name + (tr ? " · Test & kalibrasyon için dokunun" : " · Tap to test & calibrate")),
                isCalibrated || outInfo.isExternal,
                v -> host.push(() -> buildAcousticsCalibrationModal(ctx, host))));

        boolean notificationAccess = com.cinetv.launcher.service.NuvioPlaybackListenerService.hasNotificationAccess(ctx);
        cNative.addView(Controls.tile(ctx, ctx.getString(R.string.nuvio_progress_title),
                notificationAccess ? ctx.getString(R.string.nuvio_progress_enabled) : ctx.getString(R.string.nuvio_progress_hint),
                notificationAccess, v -> {
                    if (!AppLauncher.openNotificationAccessSettings(ctx)) {
                        UiKit.toast(ctx, R.string.nuvio_progress_settings_unavailable);
                    }
                }));
    }

    // ── Category 4: Performans & Kontrol ────────────────────────────────────────────────────────
    private static void populateControlCategory(final Context ctx, final ModalHost host, final Actions a, LinearLayout cols, final boolean tr) {
        LinearLayout cPerf = column(ctx, cols, tr ? "Performans, Başlatıcı & Kumanda" : "Performance, Launcher & Remote", 0);

        String perfMode = PerformanceProfile.mode(ctx);
        String perfSub = ctx.getString(perfModeRes(perfMode)) + " · " + ctx.getString(tierRes(PerformanceProfile.tier(ctx)));
        cPerf.addView(Controls.tile(ctx, ctx.getString(R.string.performance), perfSub,
                !PerformanceProfile.MODE_AUTO.equals(perfMode),
                v -> host.push(() -> buildPerformancePicker(ctx, host, a))));

        cPerf.addView(Controls.tile(ctx,
                tr ? "Görüntü, Ses, Ağ & Optimizasyon" : "Picture, Sound, Network & Optimization",
                tr ? "TV Denetçisi verilerine göre optimize et, DNS seç ve test et" : "Optimize from TV Inspector data, pick DNS & test",
                false, v -> setup(ctx, host, true)));

        boolean isHome = HomeGuard.isDefault(ctx);
        LinearLayout homeTile = Controls.tile(ctx, tr ? "Varsayılan Başlatıcı & Ana Ekran" : "Default Home Launcher",
                isHome ? (tr ? "CineTV varsayılan ana ekran · Yönetmek için dokunun" : "CineTV is default home · Tap to manage")
                       : (tr ? "CineTV'yi tek ana ekran yapmak için dokunun" : "Tap to make CineTV the default Home"),
                isHome, v -> host.push(() -> buildHomeLaunchers(ctx, host)));
        homeTile.setTag("opt_home_launchers");
        cPerf.addView(homeTile);

        boolean a11y = TvKeyInterceptorService.getInstance() != null;
        cPerf.addView(Controls.tile(ctx,
                tr ? "Fiziksel Kumanda & Renkli Tuşlar" : "Remote & Color Key Customization",
                a11y ? (tr ? "Renkli tuşlara CineSub veya eylem ata (Global servis aktif)" : "Assign CineSub & actions to colored keys (Active)")
                     : (tr ? "Kırmızı, Yeşil, Sarı, Mavi tuşlara eylem ata" : "Assign actions to colored remote keys"),
                a11y, v -> host.push(() -> buildKeyCapture(ctx, host, a))));

        LinearLayout a11yTile = Controls.tile(ctx, tr ? "Erişilebilirlik" : "Accessibility",
                tr ? "Kontrast, hareket azaltma, yazı boyutu ve TV erişilebilirliği" : "Contrast, reduce motion, scale & TV accessibility",
                false, v -> host.push(() -> buildAccessibility(ctx, host, a)));
        a11yTile.setTag("opt_accessibility");
        cPerf.addView(a11yTile);

        LinearLayout cNuvio = column(ctx, cols, tr ? "Nuvio Ekosistemi & Güvenlik" : "Nuvio Ecosystem & Security", 0);

        List<String> nuvioPkgs = AppLauncher.installedNuvioPackages(ctx);
        if (nuvioPkgs.size() > 1) {
            String currentSelected = AppLauncher.resolveNuvioPackage(ctx);
            String currentPkgLabel = AppArtwork.getCleanLabel(currentSelected, currentSelected);
            LinearLayout playerTile = Controls.tile(ctx,
                    tr ? "Varsayılan Film Oynatıcı" : "Default Movie Player",
                    currentPkgLabel, true, v -> {
                        int idx = nuvioPkgs.indexOf(currentSelected);
                        int nextIdx = (idx + 1) % nuvioPkgs.size();
                        Prefs.setPreferredNuvioPackage(ctx, nuvioPkgs.get(nextIdx));
                        host.replace(() -> buildSettings(ctx, host, a, PAGE_CONTROL, "opt_nuvio_player"));
                    });
            playerTile.setTag("opt_nuvio_player");
            cNuvio.addView(playerTile);
        }

        cNuvio.addView(Controls.tile(ctx,
                tr ? "Nuvio Eklentilerini Yönet & Kur" : "Manage & Install Nuvio Addons",
                tr ? "Küratörlü eklenti ve profil seçim penceresini aç" : "Select and install curated addons & profiles",
                false, v -> host.push(() -> buildNuvioUpdateAddons(ctx, host))));

        boolean adbActive = false;
        try {
            adbActive = android.provider.Settings.Global.getInt(ctx.getContentResolver(), android.provider.Settings.Global.ADB_ENABLED, 0) == 1;
        } catch (Throwable ignored) {}
        LinearLayout adbTile = Controls.toggleTile(ctx,
                tr ? "Geliştirici & Hata Ayıklama Güvenliği" : "Developer & Debugging Security",
                adbActive ? (tr ? "Açık (Ağda aktif) · Kapatıp TV'yi izole etmek için dokunun" : "Active on network · Tap to isolate TV")
                          : (tr ? "Kapalı (Güvenli) · Mobil kumanda güvenle çalışır" : "Disabled (Secure) · Mobile remote works"),
                adbActive, (newActive, subLabel, sw) -> {
                    try {
                        android.provider.Settings.Global.putInt(ctx.getContentResolver(), android.provider.Settings.Global.ADB_ENABLED, newActive ? 1 : 0);
                    } catch (Throwable ignored) {}
                    com.cinetv.launcher.remote.LocalAdb.shell(ctx, "settings put global adb_enabled " + (newActive ? "1" : "0"), 1500);
                    subLabel.setText(newActive
                            ? (tr ? "Açık (Ağda aktif) · Kapatıp TV'yi izole etmek için dokunun" : "Active on network · Tap to isolate TV")
                            : (tr ? "Kapalı (Güvenli) · Mobil kumanda güvenle çalışır" : "Disabled (Secure) · Mobile remote works"));
                    UiKit.toast(ctx, newActive
                            ? (tr ? "Ağda hata ayıklama etkinleştirildi" : "Debugging enabled")
                            : (tr ? "USB Hata ayıklama kapatıldı. TV'niz güvenli modda." : "USB debugging disabled. TV is secured."));
                });
        adbTile.setTag("opt_adb_sec");
        cNuvio.addView(adbTile);
    }

    // ── Category 5: Hakkında & Kurtarma ─────────────────────────────────────────────────────────
    private static void populateAboutCategory(final Context ctx, final ModalHost host, final Actions a, LinearLayout cols, final boolean tr) {
        LinearLayout cInfo = column(ctx, cols, tr ? "Rehber, Denetçi & Güncellemeler" : "Guide, Inspector & Updates", 0);

        cInfo.addView(Controls.tile(ctx,
                tr ? "CineTV Turu" : "CineTV Tour",
                tr ? "Kumanda tuşları, vitrin ve tüm CineTV özelliklerini keşfet" : "Explore remote keys, shelves and all CineTV features",
                false, v -> {
                    host.closeImmediate();
                    if (a != null) a.startTour();
                }));

        cInfo.addView(Controls.tile(ctx,
                tr ? "Kurulum Sihirbazı & Bileşen Kontrolü" : "Setup Wizard & Component Health",
                tr ? "Eksik bileşenleri, anahtarları ve profilleri kontrol et" : "Check and setup components, keys & profiles",
                false, v -> wizard(ctx, host)));

        cInfo.addView(Controls.tile(ctx,
                tr ? "TV Denetçisi (Donanım, Panel & Telemetri)" : "TV Inspector (Hardware, Panel & Telemetry)",
                tr ? "Ekran, HDR, ses çözücüleri ve canlı kumanda tuşları" : "Display, HDR, audio codecs & live remote keys",
                false, v -> host.push(() -> buildTvInspector(ctx, host))));

        String curVer = AppUpdater.currentVersion(ctx);
        cInfo.addView(Controls.tile(ctx,
                tr ? "Sürüm & Güncelleme" : "Version & Updates",
                "v" + curVer + (tr ? " · Güncellemeleri Denetle" : " · Check for Updates"),
                false, v -> {
                    UiKit.toast(ctx, tr ? "GitHub güncellemeleri denetleniyor..." : "Checking GitHub updates...");
                    AppUpdater.checkForUpdates(ctx, new AppUpdater.UpdateCheckCallback() {
                        @Override
                        public void onUpdateAvailable(AppUpdater.ReleaseInfo info) {
                            if (ctx instanceof android.app.Activity) {
                                AppUpdater.showUpdateDialog((android.app.Activity) ctx, info);
                            }
                        }
                        @Override
                        public void onUpToDate(String currentVersion) {
                            UiKit.toast(ctx, tr
                                    ? "CineTV en güncel sürümde (v" + currentVersion + ")"
                                    : "CineTV is up to date (v" + currentVersion + ")");
                        }
                        @Override
                        public void onError(String message) {
                            UiKit.toast(ctx, tr
                                    ? "Güncelleme denetimi başarısız: " + message
                                    : "Update check failed: " + message);
                        }
                    });
                }));

        LinearLayout cDanger = column(ctx, cols, tr ? "Güç & Güvenli Kurtarma" : "Power & Safe Recovery", 0);
        cDanger.addView(Controls.tile(ctx, ctx.getString(R.string.reboot),
                tr ? "TV'yi temiz biçimde yeniden başlat" : "Cleanly restart the TV", false, v -> a.reboot()));
        cDanger.addView(Controls.alarm(ctx, ctx.getString(R.string.destroy), v -> host.push(() -> buildDestroy(ctx, host))));
    }

    private static LinearLayout column(Context ctx, LinearLayout cols, int titleRes, int widthDesign) {
        return column(ctx, cols, ctx.getString(titleRes), widthDesign);
    }

    private static LinearLayout column(Context ctx, LinearLayout cols, String titleStr, int widthDesign) {
        LinearLayout c = new LinearLayout(ctx);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setClipChildren(false);
        c.setClipToPadding(false);
        c.addView(Controls.header(ctx, titleStr));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = cols.getChildCount() == 0 ? 0 : UiKit.px(28);
        cols.addView(c, lp);
        return c;
    }

    private static final int[] SECTION_TINTS = {0xFFF59E0B, 0xFF38BDF8, 0xFFC084FC, 0xFF34D399, 0xFFFB7185, 0xFF60A5FA, 0xFFFBBF24, 0xFF2DD4BF, 0xFFA78BFA};

    /** Lays a section's tiles into full rows (no orphan gaps) that stretch to fill the width, tinted per section. */
    private static void gridify(Context ctx, LinearLayout section, int gridCols, int index) {
        gridify(ctx, section, gridCols, index, null);
    }

    private static void gridify(Context ctx, LinearLayout section, int gridCols, int index, List<LinearLayout> allRows) {
        int tint = SECTION_TINTS[index % SECTION_TINTS.length];
        View header = section.getChildAt(0);
        if (header instanceof TextView) {
            ((TextView) header).setTextColor(tint);
            ((TextView) header).setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, UiKit.px(19));
            header.setPadding(UiKit.px(6), 0, 0, UiKit.px(12));
        }
        List<View> tiles = new ArrayList<>();
        for (int i = 1; i < section.getChildCount(); i++) tiles.add(section.getChildAt(i));
        section.removeViews(1, section.getChildCount() - 1);
        int n = tiles.size();
        if (n == 0) return;
        int rows = (n + gridCols - 1) / gridCols;
        int base = n / rows, extra = n % rows, at = 0;
        final int gap = UiKit.px(14);
        for (int r = 0; r < rows; r++) {
            int count = base + (r < extra ? 1 : 0);
            LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setBaselineAligned(false);
            row.setClipChildren(false);
            row.setClipToPadding(false);
            for (int k = 0; k < count; k++) {
                View tile = tiles.get(at++);
                tile.setMinimumHeight(UiKit.px(108));
                if (tile instanceof ViewGroup) {
                    ((ViewGroup) tile).setClipChildren(false);
                    ((ViewGroup) tile).setClipToPadding(false);
                }
                if (tile instanceof LinearLayout) {
                    ((LinearLayout) tile).setGravity(Gravity.CENTER_VERTICAL);
                    View st = ((LinearLayout) tile).getChildCount() > 1 ? ((LinearLayout) tile).getChildAt(1) : null;
                    if (st instanceof TextView) {
                        ((TextView) st).setSingleLine(false);
                        ((TextView) st).setMaxLines(3);
                        ((TextView) st).setEllipsize(android.text.TextUtils.TruncateAt.END);
                    }
                }
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                lp.setMargins(UiKit.px(4), UiKit.px(4), k < count - 1 ? gap : UiKit.px(4), UiKit.px(4));
                row.addView(tile, lp);
            }
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.topMargin = UiKit.px(4);
            rlp.bottomMargin = gap;
            section.addView(row, rlp);
            if (allRows != null) {
                allRows.add(row);
            }
        }
    }

    /** Arrows around the page: up/down while it scrolls. Left/right removed for clean single-page UX. */
    private static void attachScrollArrows(final Context ctx, final FrameLayout frame, final ScrollView scroll, final LinearLayout content) {
        final TextView up = arrow(ctx, "▲", Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        final TextView down = arrow(ctx, "▼", Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        frame.addView(up);
        frame.addView(down);
        final Runnable update = () -> {
            up.setAlpha(scroll.canScrollVertically(-1) ? 1f : 0f);
            down.setAlpha(scroll.canScrollVertically(1) ? 1f : 0f);
        };
        scroll.getViewTreeObserver().addOnScrollChangedListener(update::run);
        frame.getViewTreeObserver().addOnGlobalFocusChangeListener((o, n) -> update.run());
        frame.addOnLayoutChangeListener((v, a, b, c, d, e, f, g, h) -> {
            // Content shorter than the window: grow the tile rows so the page has no empty bottom.
            int viewport = scroll.getHeight();
            int used = content.getHeight();
            if (viewport > 0 && used > 0 && used < viewport && content.getTag() == null) {
                content.setTag("stretched");
                int rowsCount = 0;
                for (int i = 0; i < content.getChildCount(); i++) {
                    View s = content.getChildAt(i);
                    Object tag = s.getTag();
                    if ("cat_hero".equals(tag) || "raw_banner".equals(tag)) continue;
                    if (s instanceof LinearLayout) rowsCount += Math.max(0, ((LinearLayout) s).getChildCount() - 1);
                }
                if (rowsCount > 0) {
                    int add = Math.min(UiKit.px(26), (viewport - used) / rowsCount);
                    if (add > 0) {
                        for (int i = 0; i < content.getChildCount(); i++) {
                            View s = content.getChildAt(i);
                            Object tag = s.getTag();
                            if ("cat_hero".equals(tag) || "raw_banner".equals(tag)) continue;
                            if (!(s instanceof LinearLayout)) continue;
                            LinearLayout sec = (LinearLayout) s;
                            for (int k = 1; k < sec.getChildCount(); k++) {
                                View row = sec.getChildAt(k);
                                if (row instanceof LinearLayout) {
                                    for (int t = 0; t < ((LinearLayout) row).getChildCount(); t++) {
                                        View tile = ((LinearLayout) row).getChildAt(t);
                                        tile.setMinimumHeight(tile.getMinimumHeight() + add);
                                    }
                                }
                            }
                        }
                    }
                }
            }
            update.run();
        });
        frame.post(update);
    }

    private static boolean isDescendant(View ancestor, View v) {
        for (android.view.ViewParent p = v.getParent(); p != null; p = p.getParent()) {
            if (p == ancestor) return true;
        }
        return false;
    }

    private static TextView arrow(Context ctx, String glyph, int gravity) {
        TextView t = UiKit.bold(ctx, 24, UiKit.INK);
        t.setText(glyph);
        t.setGravity(Gravity.CENTER);
        t.setBackground(new Glass(t, UiKit.pxf(22), Glass.Style.CONTROL));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(UiKit.px(44), UiKit.px(32), gravity);
        if ((gravity & Gravity.VERTICAL_GRAVITY_MASK) == Gravity.CENTER_VERTICAL) lp.height = UiKit.px(44);
        t.setLayoutParams(lp);
        t.setAlpha(0.18f);
        return t;
    }

    public static String themeName(Context ctx, ThemeManager.Theme t) {
        int id = ctx.getResources().getIdentifier("theme_" + t.id.replace('-', '_'), "string", ctx.getPackageName());
        return id != 0 ? ctx.getString(id) : t.name;
    }

    static int dnsRes(String choice) {
        if (com.cinetv.launcher.device.NetworkOptimizer.DNS_ADGUARD.equals(choice)) return R.string.dns_adguard;
        if (com.cinetv.launcher.device.NetworkOptimizer.DNS_CLOUDFLARE.equals(choice)) return R.string.dns_cloudflare;
        return R.string.dns_off;
    }

    private static int perfModeRes(String m) {
        if (PerformanceProfile.MODE_LOW.equals(m)) return R.string.perf_low;
        if (PerformanceProfile.MODE_MID.equals(m)) return R.string.perf_mid;
        if (PerformanceProfile.MODE_HIGH.equals(m)) return R.string.perf_high;
        return R.string.perf_auto;
    }

    private static int tierRes(PerformanceProfile.Tier t) {
        switch (t) {
            case LOW: return R.string.tier_low;
            case HIGH: return R.string.tier_high;
            default: return R.string.tier_mid;
        }
    }

    // ---- Performance --------------------------------------------------------------------------------

    /** Low, Medium or High, each adapting by itself; or a benchmark picks one. */
    /** Screensaver minutes; 0 means never. Read by Home and by the remote-button service over other apps. */
    public static final String SCREENSAVER_MINUTES = "screensaver_minutes";
    public static final String SCREENSAVER_OVER_APPS = "screensaver_over_apps";

    public static int screensaverMinutes(Context ctx) {
        return Prefs.get(ctx).getInt(SCREENSAVER_MINUTES, 5);
    }

    private static String screensaverLabel(Context ctx, boolean tr) {
        int m = screensaverMinutes(ctx);
        if (m <= 0) return tr ? "Kapalı" : "Off";
        return (tr ? m + " dakika sonra" : "After " + m + " min")
                + (Prefs.get(ctx).getBoolean(SCREENSAVER_OVER_APPS, true) ? (tr ? " · uygulamalarda da" : " · over apps too") : "");
    }

    private static View buildScreensaverPicker(final Context ctx, final ModalHost host, final Actions a) {
        final boolean tr = "tr".equals(java.util.Locale.getDefault().getLanguage());
        final LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.addView(Controls.header(ctx, ctx.getString(R.string.screensaver)));
        root.addView(Controls.tile(ctx, tr ? "Şimdi Önizle" : "Preview Now", ctx.getString(R.string.screensaver_preview), false, v -> {
            host.close();
            a.previewScreensaver();
        }));
        int current = screensaverMinutes(ctx);
        int[] options = {1, 3, 5, 10, 15, 30, 60, 0};
        for (final int m : options) {
            String title = m == 0 ? (tr ? "Hiçbir Zaman" : "Never") : (tr ? m + " Dakika" : m + " Minutes");
            String hint = m == 0 ? (tr ? "Ekran koruyucu kendiliğinden açılmaz" : "The screensaver never starts by itself")
                    : (tr ? "Kumandaya dokunulmazsa " + m + " dakika sonra açılır" : "Starts after " + m + " min without a key press");
            root.addView(Controls.tile(ctx, title, hint, m == current, v -> {
                Prefs.get(ctx).edit().putInt(SCREENSAVER_MINUTES, m).apply();
                host.replace(() -> buildScreensaverPicker(ctx, host, a));
            }));
        }
        boolean over = Prefs.get(ctx).getBoolean(SCREENSAVER_OVER_APPS, true);
        root.addView(Controls.toggleTile(ctx, tr ? "Uygulamaların Üzerinde de" : "Over Other Apps Too",
                over ? (tr ? "Açık · Nuvio/YouTube menülerinde boşta kalınca" : "On · when idle in Nuvio/YouTube menus") : ctx.getString(R.string.state_off),
                over, (newActive, subLabel, sw) -> {
                    Prefs.get(ctx).edit().putBoolean(SCREENSAVER_OVER_APPS, newActive).apply();
                    subLabel.setText(newActive ? (tr ? "Açık · Nuvio/YouTube menülerinde boşta kalınca" : "On · when idle in Nuvio/YouTube menus") : ctx.getString(R.string.state_off));
                }));
        root.setLayoutParams(new LinearLayout.LayoutParams(UiKit.px(680), ViewGroup.LayoutParams.WRAP_CONTENT));
        ScrollView sv = new ScrollView(ctx);
        sv.addView(root);
        return sv;
    }

    private static View buildPerformancePicker(final Context ctx, final ModalHost host, final Actions a) {
        final LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.addView(Controls.header(ctx, ctx.getString(R.string.performance)));
        String current = PerformanceProfile.mode(ctx);
        String[][] modes = {
                {PerformanceProfile.MODE_LOW, ctx.getString(R.string.perf_low), ctx.getString(R.string.perf_low_hint)},
                {PerformanceProfile.MODE_MID, ctx.getString(R.string.perf_mid), ctx.getString(R.string.perf_mid_hint)},
                {PerformanceProfile.MODE_HIGH, ctx.getString(R.string.perf_high), ctx.getString(R.string.perf_high_hint)}};
        for (final String[] m : modes) {
            root.addView(Controls.tile(ctx, m[1], m[2], m[0].equals(current), v -> {
                host.back();
                if (m[0].equals(PerformanceProfile.mode(ctx))) return;
                PerformanceProfile.setMode(ctx, m[0]);
                a.onPerformanceChanged();
            }));
        }
        root.addView(Controls.tile(ctx, ctx.getString(R.string.perf_detect),
                ctx.getString(R.string.perf_detect_hint, ctx.getString(tierRes(PerformanceProfile.detectedTier(ctx)))), false, v -> {
                    final TextView status = UiKit.label(ctx, 24, UiKit.INK_DIM);
                    status.setText(R.string.perf_detecting);
                    status.setPadding(0, UiKit.px(18), 0, 0);
                    root.addView(status);
                    new Thread(() -> {
                        final PerformanceProfile.Result r = PerformanceProfile.benchmark(ctx);
                        status.post(() -> {
                            status.setText(ctx.getString(R.string.perf_detected, ctx.getString(perfModeRes(PerformanceProfile.modeFor(r.tier))),
                                    r.cpuScore, r.drawScore, r.freeRamMb, r.totalRamMb));
                            status.postDelayed(() -> {
                                host.back();
                                a.onPerformanceChanged();
                            }, 2500);
                        });
                    }, "cinetv-perf").start();
                }));
        root.setLayoutParams(new LinearLayout.LayoutParams(UiKit.px(680), ViewGroup.LayoutParams.WRAP_CONTENT));
        return root;
    }

    // ---- Inputs ------------------------------------------------------------------------------------

    /** The TV's inputs by the names devices give themselves, folding empty ports. */
    public static void inputs(final Context ctx, final ModalHost host) {
        inputsView(ctx, host, false);
    }

    private static void inputsView(final Context ctx, final ModalHost host, final boolean showAll) {
        host.push(() -> {
            LinearLayout root = new LinearLayout(ctx);
            root.setOrientation(LinearLayout.VERTICAL);
            root.addView(Controls.header(ctx, ctx.getString(R.string.inputs)));
            List<com.cinetv.launcher.device.TvSources.Source> all = com.cinetv.launcher.device.TvSources.list(ctx);
            List<com.cinetv.launcher.device.TvSources.Source> connected = new ArrayList<>();
            List<com.cinetv.launcher.device.TvSources.Source> empty = new ArrayList<>();
            for (com.cinetv.launcher.device.TvSources.Source s : all) {
                if (s.connected || s.inputId == null) connected.add(s);
                else empty.add(s);
            }
            List<com.cinetv.launcher.device.TvSources.Source> toShow = (showAll || empty.isEmpty()) ? all : connected;
            for (final com.cinetv.launcher.device.TvSources.Source s : toShow) {
                String state = s.detail != null ? s.detail : null;
                if (s.connected && s.inputId != null) state = (state != null ? state + " · " : "") + ctx.getString(R.string.input_connected);
                root.addView(Controls.tile(ctx, s.name, state, false, v -> {
                    host.close();
                    com.cinetv.launcher.device.TvSources.open(ctx, s);
                }));
            }
            if (!showAll && !empty.isEmpty()) {
                boolean tr = "tr".equals(Locale.getDefault().getLanguage());
                root.addView(Controls.tile(ctx, tr ? "Diğer Girişler (" + empty.size() + " Boş Port)" : "Other Inputs (" + empty.size() + " Empty)",
                        tr ? "Boşta olan portları göster" : "Show unconnected ports", false, v -> {
                    host.replace(() -> buildInputsRoot(ctx, host, true));
                }));
            }
            root.addView(Controls.tile(ctx, ctx.getString(R.string.input_menu), null, false, v -> {
                host.close();
                AppLauncher.openTvInputs(ctx);
            }));
            root.setLayoutParams(new LinearLayout.LayoutParams(UiKit.px(640), ViewGroup.LayoutParams.WRAP_CONTENT));
            return root;
        });
    }

    private static View buildInputsRoot(final Context ctx, final ModalHost host, final boolean showAll) {
        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.addView(Controls.header(ctx, ctx.getString(R.string.inputs)));
        List<com.cinetv.launcher.device.TvSources.Source> all = com.cinetv.launcher.device.TvSources.list(ctx);
        List<com.cinetv.launcher.device.TvSources.Source> connected = new ArrayList<>();
        List<com.cinetv.launcher.device.TvSources.Source> empty = new ArrayList<>();
        for (com.cinetv.launcher.device.TvSources.Source s : all) {
            if (s.connected || s.inputId == null) connected.add(s);
            else empty.add(s);
        }
        List<com.cinetv.launcher.device.TvSources.Source> toShow = (showAll || empty.isEmpty()) ? all : connected;
        for (final com.cinetv.launcher.device.TvSources.Source s : toShow) {
            String state = s.detail != null ? s.detail : null;
            if (s.connected && s.inputId != null) state = (state != null ? state + " · " : "") + ctx.getString(R.string.input_connected);
            root.addView(Controls.tile(ctx, s.name, state, s.connected, v -> {
                host.close();
                com.cinetv.launcher.device.TvSources.open(ctx, s);
            }));
        }
        root.addView(Controls.tile(ctx, ctx.getString(R.string.input_menu), null, false, v -> {
            host.close();
            AppLauncher.openTvInputs(ctx);
        }));
        root.setLayoutParams(new LinearLayout.LayoutParams(UiKit.px(640), ViewGroup.LayoutParams.WRAP_CONTENT));
        return root;
    }

    // ---- Sleep timer -------------------------------------------------------------------------

    private static String nightState(Context ctx) {
        int left = com.cinetv.launcher.device.NightCare.sleepMinutesLeft(ctx);
        return left > 0 ? ctx.getString(R.string.sleep_in, left) : ctx.getString(R.string.sleep_off);
    }

    private static View buildNight(final Context ctx, final ModalHost host, final Actions a) {
        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.addView(Controls.header(ctx, ctx.getString(R.string.sleep_timer)));
        final int left = com.cinetv.launcher.device.NightCare.sleepMinutesLeft(ctx);
        for (final int m : com.cinetv.launcher.device.NightCare.SLEEP_CHOICES) {
            final String name = m == 0 ? ctx.getString(R.string.sleep_off) : ctx.getString(R.string.sleep_minutes, m);
            final boolean on = m == 0 ? left == 0 : left > 0 && Math.abs(left - m) < 1;
            root.addView(Controls.tile(ctx, name, null, on, v -> {
                com.cinetv.launcher.device.NightCare.setSleep(ctx, m);
                host.replace(() -> buildNight(ctx, host, a));
            }));
        }
        root.setLayoutParams(new LinearLayout.LayoutParams(UiKit.px(640), ViewGroup.LayoutParams.WRAP_CONTENT));
        return root;
    }

    // ---- Remove CineTV ------------------------------------------------------------------------------

    private static View buildDestroy(final Context ctx, final ModalHost host) {
        // First layer: red alarm glow along the screen edges, blinking; then a second "Are you sure?" layer.
        host.setAlarm(true);
        final boolean tr = "tr".equals(Locale.getDefault().getLanguage());
        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        TextView title = UiKit.bold(ctx, 34, Brand.TV_RED);
        title.setText(R.string.destroy_title);
        root.addView(title);
        TextView body = UiKit.label(ctx, 21, UiKit.INK_DIM);
        body.setText(R.string.destroy_body);
        body.setLineSpacing(UiKit.pxf(7), 1f);
        body.setPadding(0, UiKit.px(14), 0, UiKit.px(26));
        body.setMaxWidth(UiKit.px(760));
        root.addView(body);
        LinearLayout row = new LinearLayout(ctx);
        row.addView(Controls.button(ctx, ctx.getString(R.string.destroy_cancel), v -> host.back()));
        View sp = new View(ctx);
        row.addView(sp, new LinearLayout.LayoutParams(UiKit.px(16), 1));
        row.addView(Controls.alarmButton(ctx, ctx.getString(R.string.destroy_confirm), v -> host.push(() -> buildDestroyAreYouSure(ctx, host, tr))));
        root.addView(row);
        return root;
    }

    /** The second layer of Remove CineTV: "Emin misin?" with Yes / No. */
    private static View buildDestroyAreYouSure(final Context ctx, final ModalHost host, boolean tr) {
        host.setAlarm(true);
        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        TextView title = UiKit.bold(ctx, 46, Brand.TV_RED);
        title.setText(tr ? "Emin misin?" : "Are you sure?");
        title.setGravity(Gravity.CENTER);
        root.addView(title);
        TextView body = UiKit.label(ctx, 22, UiKit.INK_DIM);
        body.setText(tr
                ? "Tüm TV ayarları (görüntü, ses, DNS, animasyon, ekran/yazı ölçeği, zRAM) ve orijinal fabrika başlatıcısı APK kurulmadan önceki haline döndürülecek ve ardından CineTV kaldırılacak."
                : "All TV settings (picture, audio, DNS, animations, display/font scale, zRAM) and the stock launcher will be restored to their pre-APK state before CineTV is removed.");
        body.setGravity(Gravity.CENTER);
        body.setPadding(0, UiKit.px(14), 0, UiKit.px(30));
        body.setMaxWidth(UiKit.px(680));
        root.addView(body);
        LinearLayout row = new LinearLayout(ctx);
        final TextView no = Controls.button(ctx, tr ? "Hayır" : "No", v -> host.back());
        row.addView(no);
        View sp = new View(ctx);
        row.addView(sp, new LinearLayout.LayoutParams(UiKit.px(24), 1));
        row.addView(Controls.alarmButton(ctx, tr ? "Evet, Yok Et" : "Yes, Remove", v -> {
            new Thread(() -> {
                String problem = com.cinetv.launcher.device.Uninstaller.run(ctx);
                v.post(() -> {
                    if (problem != null) UiKit.toast(ctx, problem);
                    else host.close();
                });
            }, "cinetv-remove").start();
        }));
        root.addView(row);
        // Safe default: focus lands on "No".
        root.post(no::requestFocus);
        return root;
    }

    /** CineTV's author; opened from the signature at the top left of Home. */
    public static void about(Context ctx, ModalHost host, Actions a) {
        host.push(() -> buildAbout(ctx, host, a));
    }

    // ---- About ------------------------------------------------------------------------------------

    /** CineTV's author: photo and bio from TMDB, and QR codes to follow him from a phone. */
    private static View buildAbout(final Context ctx, final ModalHost host, final Actions a) {
        final boolean tr = "tr".equals(Locale.getDefault().getLanguage());
        LinearLayout root = new LinearLayout(ctx);
        root.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout left = new LinearLayout(ctx);
        left.setOrientation(LinearLayout.VERTICAL);

        LinearLayout headerRow = new LinearLayout(ctx);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);

        final ImageView photo = new ImageView(ctx);
        photo.setScaleType(ImageView.ScaleType.CENTER_CROP);
        photo.setClipToOutline(true);
        photo.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override
            public void getOutline(View v, android.graphics.Outline o) {
                o.setOval(0, 0, v.getWidth(), v.getHeight());
            }
        });
        photo.setBackground(new Glass(photo, UiKit.pxf(72), Glass.Style.CONTROL));
        try (java.io.InputStream is = ctx.getAssets().open("remote/creator.jpg")) {
            Bitmap localPortrait = android.graphics.BitmapFactory.decodeStream(is);
            if (localPortrait != null) photo.setImageBitmap(localPortrait);
        } catch (Throwable ignored) {}
        headerRow.addView(photo, new LinearLayout.LayoutParams(UiKit.px(136), UiKit.px(136)));

        LinearLayout titleCol = new LinearLayout(ctx);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        titleCol.setPadding(UiKit.px(22), 0, 0, 0);

        TextView name = UiKit.bold(ctx, 36, UiKit.INK);
        name.setText(com.cinetv.launcher.service.Creator.NAME);
        titleCol.addView(name);

        TextView handlePill = UiKit.bold(ctx, 16, Color.parseColor("#F472B6"));
        handlePill.setText("Instagram: @" + com.cinetv.launcher.service.Creator.INSTAGRAM + "  ·  YouTube: " + com.cinetv.launcher.service.Creator.YOUTUBE);
        handlePill.setPadding(0, UiKit.px(4), 0, UiKit.px(4));
        titleCol.addView(handlePill);

        TextView role = UiKit.bold(ctx, 14, Color.parseColor("#C4B5FD"));
        role.setLetterSpacing(0.09f);
        role.setText(ctx.getString(R.string.about_role).toUpperCase(Locale.getDefault()));
        titleCol.addView(role);

        headerRow.addView(titleCol);
        left.addView(headerRow);

        final TextView bio = UiKit.label(ctx, 18, UiKit.INK_DIM);
        bio.setText(R.string.about_bio);
        bio.setLineSpacing(UiKit.pxf(6), 1.08f);
        bio.setPadding(0, UiKit.px(18), 0, UiKit.px(20));
        bio.setMaxWidth(UiKit.px(620));
        left.addView(bio);

        LinearLayout buttons = new LinearLayout(ctx);
        buttons.setGravity(Gravity.CENTER_VERTICAL);
        buttons.addView(Controls.button(ctx, tr ? "▶ Kısa Filmi 'Sessiz'i İzle" : "▶ Watch Short Film 'Sessiz'", v -> {
            host.close();
            AppLauncher.openYouTubeVideo(ctx, com.cinetv.launcher.service.Creator.SESSIZ_YOUTUBE_URL);
        }));
        View sp1 = new View(ctx);
        buttons.addView(sp1, new LinearLayout.LayoutParams(UiKit.px(12), 1));
        buttons.addView(Controls.button(ctx, ctx.getString(R.string.his_films), v -> {
            host.close();
            a.search(com.cinetv.launcher.service.Creator.NAME + " filmleri");
        }));
        View sp2 = new View(ctx);
        buttons.addView(sp2, new LinearLayout.LayoutParams(UiKit.px(12), 1));
        buttons.addView(Controls.button(ctx, ctx.getString(R.string.done), v -> host.back()));
        left.addView(buttons);
        root.addView(left, new LinearLayout.LayoutParams(UiKit.px(630), ViewGroup.LayoutParams.WRAP_CONTENT));

        // Dual QR plates: 1) Direct Instagram @alptugdag QR for zero-friction follow, 2) Full Portfolio & Career links
        LinearLayout qrRow = new LinearLayout(ctx);
        qrRow.setOrientation(LinearLayout.HORIZONTAL);
        qrRow.setGravity(Gravity.CENTER_VERTICAL);

        View igQr = followCode(ctx, com.cinetv.launcher.service.Creator.INSTAGRAM_URL,
                tr ? "Instagram'da Takip Et" : "Follow on Instagram",
                "@alptugdag · Film & İletişim", 220, 36);
        qrRow.addView(igQr);

        String base = RemotePairing.baseUrl();
        String page = base == null ? com.cinetv.launcher.service.Creator.LINKEDIN_URL : base + "/me";
        View allQr = followCode(ctx, page,
                tr ? "Portfolyo & İş Birliği" : "Portfolio & Career",
                "LinkedIn · YouTube", 220, 24);
        qrRow.addView(allQr);

        root.addView(qrRow);

        final Context app = ctx.getApplicationContext();
        new Thread(() -> {
            String url = MovieCatalog.personPhoto(app, com.cinetv.launcher.service.Creator.TMDB_PERSON);
            Bitmap img = url.isEmpty() ? null : com.cinetv.launcher.service.PosterCache.load(app, url, UiKit.px(180), UiKit.px(180));
            bio.post(() -> {
                if (img != null) photo.setImageBitmap(img);
            });
        }, "cinetv-about").start();
        return root;
    }

    private static View followCode(Context ctx, String url, String site, String handle) {
        return followCode(ctx, url, site, handle, 280, 48);
    }

    private static View followCode(Context ctx, String url, String site, String handle, int sizeDp, int leftMarginDp) {
        LinearLayout col = new LinearLayout(ctx);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        FrameLayout plate = new FrameLayout(ctx);
        plate.setBackground(new Glass(plate, UiKit.pxf(24), Glass.Style.QR_PLATE));
        int size = UiKit.px(sizeDp);
        ImageView qr = new ImageView(ctx);
        Bitmap code = RemotePairing.qr(url, size, Color.parseColor("#0B1220"), Color.WHITE);
        if (code != null) qr.setImageBitmap(code);
        plate.addView(qr, new FrameLayout.LayoutParams(size, size, Gravity.CENTER));
        plate.setPadding(UiKit.px(14), UiKit.px(14), UiKit.px(14), UiKit.px(14));
        col.addView(plate, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView label = UiKit.bold(ctx, 19, UiKit.INK);
        label.setText(site);
        label.setGravity(Gravity.CENTER_HORIZONTAL);
        label.setPadding(0, UiKit.px(12), 0, 0);
        col.addView(label);
        TextView h = UiKit.label(ctx, 15, UiKit.INK_DIM);
        h.setText(handle);
        h.setGravity(Gravity.CENTER_HORIZONTAL);
        h.setMaxWidth(size + UiKit.px(28));
        col.addView(h);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(UiKit.px(leftMarginDp), 0, 0, 0);
        col.setLayoutParams(lp);
        return col;
    }

    // ---- Pairing (QR) -----------------------------------------------------------------------------

    private static View buildPairing(final Context ctx, final ModalHost host, final String section) {
        LinearLayout root = new LinearLayout(ctx);
        root.setGravity(Gravity.CENTER_VERTICAL);
        // the QR code opens the phone page on GitHub, linked to this TV directly (any network, any browser);
        // the local address stays written below for phones on the same Wi-Fi
        String url = RemotePairing.baseUrl() == null && !online(ctx) ? null : com.cinetv.launcher.remote.RelayHost.pairingUrl(ctx, section);

        FrameLayout qrPlate = new FrameLayout(ctx);
        qrPlate.setBackground(new Glass(qrPlate, UiKit.pxf(28), Glass.Style.QR_PLATE));
        ImageView qr = new ImageView(ctx);
        int size = UiKit.px(380);
        Bitmap code = url == null ? null : RemotePairing.qr(url, size, Color.parseColor("#0B1220"), Color.WHITE);
        if (code != null) qr.setImageBitmap(code);
        qrPlate.addView(qr, new FrameLayout.LayoutParams(size, size, Gravity.CENTER));
        qrPlate.setPadding(UiKit.px(22), UiKit.px(22), UiKit.px(22), UiKit.px(22));
        root.addView(qrPlate);

        LinearLayout text = new LinearLayout(ctx);
        text.setOrientation(LinearLayout.VERTICAL);
        text.setPadding(UiKit.px(48), 0, 0, 0);
        TextView title = UiKit.bold(ctx, 36, UiKit.INK);
        title.setText("cal".equals(section) ? R.string.calibration : "cast".equals(section) ? R.string.cast_from_phone
                : "background".equals(section) ? R.string.background : R.string.connect_phone);
        text.addView(title);
        TextView body = UiKit.label(ctx, 22, UiKit.INK_DIM);
        body.setText("cal".equals(section) ? R.string.pair_body_cal : "cast".equals(section) ? R.string.pair_body_cast
                : "background".equals(section) ? R.string.pair_body_background : R.string.pair_body);
        body.setLineSpacing(UiKit.pxf(8), 1f);
        body.setPadding(0, UiKit.px(16), 0, UiKit.px(16));
        body.setMaxWidth(UiKit.px(620));
        text.addView(body);
        TextView link = UiKit.label(ctx, 18, UiKit.INK_FAINT);
        link.setText(url == null ? ctx.getString(R.string.no_network) : RemotePairing.baseUrl());
        text.addView(link);
        if (url != null) {
            TextView trouble = UiKit.label(ctx, 17, UiKit.INK_FAINT);
            trouble.setText(R.string.pair_trouble);
            trouble.setMaxWidth(UiKit.px(620));
            trouble.setPadding(0, UiKit.px(10), 0, 0);
            text.addView(trouble);
        }
        LinearLayout buttons = new LinearLayout(ctx);
        buttons.setPadding(0, UiKit.px(26), 0, 0);
        buttons.addView(Controls.button(ctx, ctx.getString(R.string.done), v -> host.back()));
        View sp = new View(ctx);
        buttons.addView(sp, new LinearLayout.LayoutParams(UiKit.px(16), 1));
        buttons.addView(Controls.button(ctx, ctx.getString(R.string.new_code), v -> {
            RemotePairing.rotate(ctx);
            host.replace(() -> buildPairing(ctx, host, section));
        }));
        text.addView(buttons);
        root.addView(text);
        return root;
    }

    private static boolean online(Context ctx) {
        try {
            android.net.ConnectivityManager cm = (android.net.ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
            return cm != null && cm.getActiveNetwork() != null;
        } catch (Throwable t) {
            return true;
        }
    }

    public static void pairing(Context ctx, ModalHost host, String section) {
        host.push(() -> buildPairing(ctx, host, section));
    }

    public static void changelog(Context ctx, ModalHost host) {
        host.push(() -> buildChangelog(ctx, host));
    }

    /** One "What's new" for the whole app: the same panel the tour offers. */
    private static View buildChangelog(Context ctx, ModalHost host) {
        return buildCineTvTourModal(ctx, host);
    }

    // ---- Inputs -----------------------------------------------------------------------------------

    private static EditText field(Context ctx, String value, int hintRes, boolean secret) {
        final EditText et = new EditText(ctx);
        et.setTextColor(UiKit.INK);
        et.setHintTextColor(UiKit.INK_FAINT);
        et.setTypeface(FontManager.getMedium(ctx));
        et.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, UiKit.pxf(24));
        et.setSingleLine(true);
        et.setHint(hintRes);
        if (value != null) et.setText(value);
        et.setPadding(UiKit.px(24), UiKit.px(18), UiKit.px(24), UiKit.px(18));
        final Glass g = new Glass(et, UiKit.pxf(22), Glass.Style.CONTROL);
        et.setBackground(g);
        et.setImeOptions(EditorInfo.IME_ACTION_DONE);
        et.setShowSoftInputOnFocus(false);
        if (secret) et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        et.setOnFocusChangeListener((v, has) -> {
            g.setStyle(has ? Glass.Style.FOCUSED : Glass.Style.CONTROL);
            et.setTextColor(has ? UiKit.INK_FOCUSED : UiKit.INK);
            UiKit.lift(v, has, 1.03f, 120);
        });
        final Runnable openGlassKb = () -> {
            MainActivity ma = MainActivity.instance;
            if (ma != null && ma.getHome() != null && ma.getHome().keyboard != null) {
                ma.getHome().keyboard.showForField(et, () -> {
                    et.onEditorAction(EditorInfo.IME_ACTION_DONE);
                });
            }
        };
        et.setOnClickListener(v -> openGlassKb.run());
        et.setOnKeyListener((v, keyCode, event) -> {
            if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER) {
                if (event.getAction() == KeyEvent.ACTION_UP) {
                    openGlassKb.run();
                }
                return true;
            }
            return false;
        });
        return et;
    }

    private static View form(Context ctx, int titleRes, int bodyRes, EditText input, View.OnClickListener onSave) {
        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        TextView title = UiKit.bold(ctx, 32, UiKit.INK);
        title.setText(titleRes);
        root.addView(title);
        TextView body = UiKit.label(ctx, 20, UiKit.INK_DIM);
        body.setText(bodyRes);
        body.setPadding(0, UiKit.px(12), 0, UiKit.px(24));
        body.setMaxWidth(UiKit.px(760));
        root.addView(body);
        root.addView(input, new LinearLayout.LayoutParams(UiKit.px(760), ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout buttons = new LinearLayout(ctx);
        buttons.setPadding(0, UiKit.px(26), 0, 0);
        buttons.addView(Controls.button(ctx, ctx.getString(R.string.save), onSave));
        root.addView(buttons);
        input.setOnEditorActionListener((v, id, e) -> {
            onSave.onClick(v);
            return true;
        });
        return root;
    }

    /** Default launcher: every step needs the viewer's press and each one can be undone from the same page. */
    private static View buildHomeLaunchers(final Context ctx, final ModalHost host) {
        final boolean tr = "tr".equals(Locale.getDefault().getLanguage());
        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(UiKit.px(36), UiKit.px(28), UiKit.px(36), UiKit.px(28));
        TextView title = UiKit.bold(ctx, 28, UiKit.INK);
        title.setText(tr ? "Varsayılan Başlatıcı" : "Default Launcher");
        root.addView(title);
        TextView sub = UiKit.label(ctx, 14, UiKit.INK_DIM);
        sub.setMaxWidth(UiKit.px(820));
        sub.setText(tr ? "Diğer başlatıcıları kapatmak için kurulumdaki 'Ağ hata ayıklaması' açık olmalı. Hiçbir uygulama silinmez; "
                + "'TV'nin başlatıcısını geri getir' ya da 'CineTV'yi yok et' hepsini geri açar."
                : "Switching other launchers off needs network debugging from setup. Nothing is uninstalled; "
                + "'Bring back the TV's launcher' or 'Remove CineTV' switches them all on again.");
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        subLp.topMargin = UiKit.px(6);
        subLp.bottomMargin = UiKit.px(16);
        root.addView(sub, subLp);
        root.addView(Controls.tile(ctx, tr ? "CineTV'yi Varsayılan Yap" : "Make CineTV the Default",
                tr ? "Sistemin kendi onay penceresi açılır" : "Opens the system's own confirmation", false, v -> {
                    if (ctx instanceof android.app.Activity) com.cinetv.launcher.device.HomeLaunchers.requestDefault((android.app.Activity) ctx);
                }));
        final java.util.List<String> others = com.cinetv.launcher.device.HomeLaunchers.others(ctx);
        root.addView(Controls.tile(ctx, tr ? "Ana Ekranı CineTV'ye Kilitle" : "Lock Home to CineTV",
                others.isEmpty() ? (tr ? "Başka başlatıcı yok" : "No other launcher")
                        : (tr ? others.size() + " başlatıcı: " : others.size() + " launcher(s): ") + android.text.TextUtils.join(", ", others),
                false, v -> {
                    if (others.isEmpty()) return;
                    new Thread(() -> {
                        int n = com.cinetv.launcher.device.HomeLaunchers.disableOthers(ctx);
                        new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> UiKit.toast(ctx, n < 0
                                ? (tr ? "TV'nin ağ hata ayıklaması kapalı: kurulumdaki adımı yapıp tekrar deneyin" : "Network debugging is off: do the setup step and try again")
                                : (tr ? "Ana ekran tuşu artık CineTV'yi açar. TV'nin kendi başlatıcısı açık kalır; CineTV kaldırılırsa TV ona döner." : "Home now opens CineTV. The TV's own launcher stays on, so the TV returns to it if CineTV is removed.")));
                    }, "cinetv-home-off").start();
                }));
        root.addView(Controls.tile(ctx, tr ? "TV'nin Orijinal Başlatıcısını Kurtar ve Geri Getir" : "Recover & Bring Back the TV's Default Launcher",
                tr ? "Silinmiş veya devre dışı kalmış fabrika başlatıcısını sistemden geri yükler ve etkinleştirir"
                   : "Re-installs and re-enables the factory default launcher even if previously removed or disabled",
                false, v -> new Thread(() -> {
                    boolean ok = com.cinetv.launcher.device.HomeLaunchers.restoreOthers(ctx);
                    new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
                        UiKit.toast(ctx, ok ? (tr ? "TV'nin orijinal başlatıcısı kurtarıldı ve etkinleştirildi." : "The TV's default launcher was recovered and enabled.")
                                : (tr ? "TV'nin ağ hata ayıklaması kapalı; yine de sistem başlatıcı seçici açılıyor." : "Network debugging is off; opening system home settings."));
                        try {
                            ctx.startActivity(new android.content.Intent(android.provider.Settings.ACTION_HOME_SETTINGS).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
                        } catch (Throwable ignored) {
                        }
                    });
                }, "cinetv-home-on").start()));
        return root;
    }

    /** Accessibility: every switch is saved at once and applied to Home (a redraw where sizes or colours change). */
    private static View buildAccessibility(final Context ctx, final ModalHost host, final Actions a) {
        final boolean tr = "tr".equals(Locale.getDefault().getLanguage());
        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(UiKit.px(36), UiKit.px(28), UiKit.px(36), UiKit.px(28));
        TextView title = UiKit.bold(ctx, 28, UiKit.INK);
        title.setText(tr ? "Erişilebilirlik" : "Accessibility");
        root.addView(title);
        TextView sub = UiKit.label(ctx, 14, UiKit.INK_DIM);
        sub.setText(tr ? "Seçimler hemen kaydedilir ve ana ekrana uygulanır." : "Choices are saved at once and applied to Home.");
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        subLp.topMargin = UiKit.px(6);
        subLp.bottomMargin = UiKit.px(16);
        root.addView(sub, subLp);

        boolean contrast = Prefs.highContrast(ctx);
        LinearLayout contrastTile = Controls.toggleTile(ctx, tr ? "Yüksek Kontrast" : "High Contrast",
                contrast ? (tr ? "Açık · Yazılar tam beyaz, cam paneller daha koyu" : "On · Pure white text, darker glass") : ctx.getString(R.string.state_off),
                contrast, (on, label, sw) -> {
                    Prefs.setFlag(ctx, Prefs.HIGH_CONTRAST, on);
                    label.setText(on ? (tr ? "Açık · Yazılar tam beyaz, cam paneller daha koyu" : "On · Pure white text, darker glass") : ctx.getString(R.string.state_off));
                    if (ctx instanceof android.app.Activity) ((android.app.Activity) ctx).recreate();
                });
        root.addView(contrastTile);

        boolean still = Prefs.reduceMotion(ctx);
        LinearLayout motionTile = Controls.toggleTile(ctx, tr ? "Hareketi Azalt" : "Reduce Motion",
                still ? (tr ? "Açık · Kutu açılışı ve salınım kapalı, geçişler kısa" : "On · No case animation or sway, short transitions") : ctx.getString(R.string.state_off),
                still, (on, label, sw) -> {
                    Prefs.setFlag(ctx, Prefs.REDUCE_MOTION, on);
                    label.setText(on ? (tr ? "Açık · Kutu açılışı ve salınım kapalı, geçişler kısa" : "On · No case animation or sway, short transitions") : ctx.getString(R.string.state_off));
                });
        root.addView(motionTile);

        root.addView(Controls.tile(ctx, tr ? "Ekran Oranı ve Yazı Tipi Boyutu" : "Screen Scale & Font Size",
                Prefs.uiScaleLabel(ctx) + " · " + Prefs.fontScaleLabel(ctx)
                        + (tr ? " (En Küçük, Çok Küçük, Küçük, Standart, Büyük, Çok Büyük)" : " (Smallest to Extra Large)"), false,
                v -> host.push(() -> buildScalePreviewModal(ctx, host, a))));
        root.addView(Controls.tile(ctx, tr ? "TV'nin Erişilebilirlik Ayarları" : "TV Accessibility Settings",
                tr ? "Ekran okuyucu, altyazı stili, renk düzeltme" : "Screen reader, caption style, colour correction", false, v -> {
                    host.close();
                    com.cinetv.launcher.HomeGuard.openAccessibilitySettings(ctx);
                }));
        return root;
    }

    static View buildTtsSettings(final Context ctx, final ModalHost host, final Actions a) {
        final boolean tr = "tr".equals(Locale.getDefault().getLanguage());
        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(UiKit.px(36), UiKit.px(28), UiKit.px(36), UiKit.px(28));

        TextView title = UiKit.bold(ctx, 28, UiKit.INK);
        title.setText(tr ? "Gamze Sesli Asistan (Gamze AI & EMA TTS)" : "Gamze Voice Assistant (Gamze AI & EMA TTS)");
        root.addView(title);

        TextView sub = UiKit.label(ctx, 14, UiKit.INK_DIM);
        sub.setText(tr
                ? "Ölçülü, ağırbaşlı ve zeki sinematik asistanınız Gamze. Yalnızca ihtiyaç anında konuşur, asla bunaltıcı olmaz."
                : "A laconic, dignified cinematic assistant Gamze. Speaks only when asked, never overwhelming.");
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        subLp.topMargin = UiKit.px(6);
        subLp.bottomMargin = UiKit.px(16);
        root.addView(sub, subLp);

        String viewerName = com.cinetv.launcher.ai.GamzeMemory.name(ctx);
        root.addView(Controls.tile(ctx,
                tr ? "Gamze'nin Size Hitap Edeceği İsim" : "Name Gamze Uses for You",
                viewerName.isEmpty()
                        ? (tr ? "Ayarlanmadı · Adınızı tahmin etmez" : "Not set · Gamze will not guess your name")
                        : viewerName,
                !viewerName.isEmpty(),
                v -> host.push(() -> buildViewerNameInput(ctx, host, a))));
        root.addView(Controls.tile(ctx,
                tr ? "Gamze'nin Hafızası" : "Gamze's Memory",
                tr ? "Aramalarda, seçkilerde ve yanıtlarda kullanılan bu TV'ye özel notları gör veya temizle"
                        : "View or clear this TV-only profile used for searches, picks and answers",
                false, v -> host.push(() -> buildGamzeMemory(ctx, host, a))));

        boolean enabled = Prefs.emaTts(ctx);
        int currentLevel = Prefs.ttsLevel(ctx);

        // 1. Master Switch
        String masterTitle = tr ? "Gamze Asistanı Etkinleştir" : "Enable Gamze Assistant";
        String masterSub = enabled
                ? (tr ? "Açık · Gamze seçtiğiniz düzeyde konuşur" : "On · Gamze speaks according to your chosen activity level")
                : (tr ? "Kapalı · Gamze tamamen sessizdir" : "Off · Gamze is completely silent");
        root.addView(Controls.tile(ctx, masterTitle, masterSub, enabled, v -> {
            boolean next = !Prefs.emaTts(ctx);
            Prefs.setFlag(ctx, Prefs.EMA_TTS, next);
            if (next) {
                com.cinetv.launcher.ai.EmaLightningTts.speak(ctx, tr ? "Merhaba, ben Gamze. Sinematik asistanınız hazır." : "Hello, I am Gamze. Your cinema assistant is ready.");
            } else {
                com.cinetv.launcher.ai.EmaLightningTts.stop();
            }
            host.replace(() -> buildTtsSettings(ctx, host, a));
        }));

        // Divider
        View sep = new View(ctx);
        sep.setBackgroundColor(Color.argb(35, 255, 255, 255));
        LinearLayout.LayoutParams sepLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, UiKit.px(1));
        sepLp.setMargins(0, UiKit.px(12), 0, UiKit.px(12));
        root.addView(sep, sepLp);

        TextView levelHeader = UiKit.bold(ctx, 18, UiKit.INK);
        levelHeader.setText(tr ? "Aktiflik Düzeyi" : "Activity Level");
        root.addView(levelHeader);

        // Level 1: Search only
        boolean isL1 = enabled && currentLevel == Prefs.TTS_LEVEL_SEARCH_ONLY;
        String l1Title = tr ? "Sadece Sesli Arama (Minimal)" : "Voice Search Only (Minimal)";
        String l1Sub = tr
                ? "Yalnızca mikrofonla arama yaptığınızda arama sonuçlarını ve cevapları seslendirir."
                : "Only speaks when you search via the microphone.";
        root.addView(Controls.tile(ctx, l1Title, l1Sub, isL1, v -> {
            Prefs.setFlag(ctx, Prefs.EMA_TTS, true);
            Prefs.setTtsLevel(ctx, Prefs.TTS_LEVEL_SEARCH_ONLY);
            com.cinetv.launcher.ai.EmaLightningTts.speak(ctx, tr ? "Aktiflik düzeyi: Sadece sesli arama." : "Level set to Voice search only.");
            host.replace(() -> buildTtsSettings(ctx, host, a));
        }));

        // Level 2: Balanced / Gamze Mode (Recommended)
        boolean isL2 = enabled && currentLevel == Prefs.TTS_LEVEL_BALANCED;
        String l2Title = tr ? "Gamze Modu: Akıllı Arama & AI (Önerilen)" : "Gamze Mode: Smart Search & AI (Recommended)";
        String l2Sub = tr
                ? "Hem sesli hem TV/telefon kumandasından yapılan yazılı aramalarda ve AI sorularında ölçülü, zeki geri bildirim verir."
                : "Provides concise, smart spoken feedback for voice, TV and phone remote searches, and answers AI queries.";
        root.addView(Controls.tile(ctx, l2Title, l2Sub, isL2, v -> {
            Prefs.setFlag(ctx, Prefs.EMA_TTS, true);
            Prefs.setTtsLevel(ctx, Prefs.TTS_LEVEL_BALANCED);
            com.cinetv.launcher.ai.EmaLightningTts.speak(ctx, tr ? "Gamze modu devrede." : "Gamze mode active.");
            host.replace(() -> buildTtsSettings(ctx, host, a));
        }));

        // Level 3: Proactive Assistant
        boolean isL3 = enabled && currentLevel == Prefs.TTS_LEVEL_PROACTIVE;
        String l3Title = tr ? "Gelişmiş Asistan (Proaktif)" : "Advanced Assistant (Proactive)";
        String l3Sub = tr
                ? "Aramalar ve AI yanıtlarına ek olarak TV açılışında kısa ve sıcak bir selamlama."
                : "Search & AI responses plus a brief greeting when the TV wakes.";
        root.addView(Controls.tile(ctx, l3Title, l3Sub, isL3, v -> {
            Prefs.setFlag(ctx, Prefs.EMA_TTS, true);
            Prefs.setTtsLevel(ctx, Prefs.TTS_LEVEL_PROACTIVE);
            com.cinetv.launcher.ai.EmaLightningTts.speak(ctx, tr ? "Gelişmiş asistan devrede." : "Advanced assistant active.");
            host.replace(() -> buildTtsSettings(ctx, host, a));
        }));

        // Divider
        View sep2 = new View(ctx);
        sep2.setBackgroundColor(Color.argb(35, 255, 255, 255));
        LinearLayout.LayoutParams sepLp2 = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, UiKit.px(1));
        sepLp2.setMargins(0, UiKit.px(12), 0, UiKit.px(12));
        root.addView(sep2, sepLp2);

        root.addView(Controls.button(ctx, tr ? "Gamze'nin Sesini Test Et" : "Test Gamze's Voice", v -> {
            com.cinetv.launcher.ai.EmaLightningTts.speak(ctx, tr
                    ? "Merhaba, ben Gamze. CineTV sinematik asistanınız emrinizde."
                    : "Hello, I am Gamze. Your CineTV cinema assistant is at your service.");
        }));

        return root;
    }

    private static View buildGamzeMemory(final Context ctx, final ModalHost host, final Actions a) {
        final boolean tr = "tr".equals(Locale.getDefault().getLanguage());
        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(UiKit.px(36), UiKit.px(28), UiKit.px(36), UiKit.px(28));

        TextView title = UiKit.bold(ctx, 30, UiKit.INK);
        title.setText(tr ? "Gamze'nin Hafızası" : "Gamze's Memory");
        root.addView(title);

        TextView description = UiKit.label(ctx, 17, UiKit.INK_DIM);
        description.setText(tr
                ? "Yalnızca bu televizyonda saklanır. Gamze, açıkça paylaştığınız izleme tercihlerini sonraki arama, seçki ve yanıtlarında kullanır; oynattığınız filmleri beğeni saymaz."
                : "Stored only on this TV. Gamze uses viewing preferences you explicitly share in later searches, picks and answers; playing a title alone is not treated as a like.");
        description.setPadding(0, UiKit.px(12), 0, UiKit.px(18));
        description.setMaxWidth(UiKit.px(800));
        root.addView(description);

        TextView summary = UiKit.label(ctx, 18, UiKit.INK);
        summary.setText(com.cinetv.launcher.ai.GamzeMemory.settingsSummary(ctx, tr));
        summary.setMaxWidth(UiKit.px(800));
        root.addView(summary);

        LinearLayout buttons = new LinearLayout(ctx);
        buttons.setPadding(0, UiKit.px(24), 0, 0);
        buttons.addView(Controls.button(ctx, tr ? "Hafızayı ve hitap adını temizle" : "Clear memory and preferred name", v -> {
            com.cinetv.launcher.ai.GamzeMemory.clear(ctx);
            host.back();
            host.replace(() -> buildTtsSettings(ctx, host, a));
        }));
        buttons.addView(Controls.button(ctx, tr ? "Geri" : "Back", v -> host.back()));
        root.addView(buttons);
        return root;
    }

    private static View buildViewerNameInput(final Context ctx, final ModalHost host, final Actions a) {
        final boolean tr = "tr".equals(Locale.getDefault().getLanguage());
        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(UiKit.px(36), UiKit.px(28), UiKit.px(36), UiKit.px(28));

        TextView title = UiKit.bold(ctx, 30, UiKit.INK);
        title.setText(tr ? "Gamze Size Nasıl Hitap Etsin?" : "What Should Gamze Call You?");
        root.addView(title);

        TextView description = UiKit.label(ctx, 18, UiKit.INK_DIM);
        description.setText(tr
                ? "Adınızı yazın; yalnızca bu televizyonda saklanır. Boş bırakırsanız Gamze size isimle hitap etmez."
                : "Enter a preferred name; it is stored only on this TV. Leave it blank and Gamze will not use a name.");
        description.setPadding(0, UiKit.px(12), 0, UiKit.px(20));
        description.setMaxWidth(UiKit.px(760));
        root.addView(description);

        EditText input = field(ctx, com.cinetv.launcher.ai.GamzeMemory.name(ctx), R.string.viewer_name_hint, false);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        input.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(40)});
        root.addView(input, new LinearLayout.LayoutParams(UiKit.px(760), ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout buttons = new LinearLayout(ctx);
        buttons.setPadding(0, UiKit.px(24), 0, 0);
        buttons.addView(Controls.button(ctx, ctx.getString(R.string.save), v -> {
            com.cinetv.launcher.ai.GamzeMemory.setName(ctx, input.getText().toString());
            host.back();
            host.replace(() -> buildTtsSettings(ctx, host, a));
        }));
        buttons.addView(Controls.button(ctx, tr ? "İsmi Temizle" : "Clear Name", v -> {
            com.cinetv.launcher.ai.GamzeMemory.setName(ctx, "");
            host.back();
            host.replace(() -> buildTtsSettings(ctx, host, a));
        }));
        root.addView(buttons);
        return root;
    }

    private static View buildSecretInput(final Context ctx, final ModalHost host, final String name, int titleRes, int hintRes) {
        return buildSecretInput(ctx, host, name, titleRes, hintRes, null);
    }

    private static View buildSecretInput(final Context ctx, final ModalHost host, final String name, int titleRes, int hintRes, final Runnable onSaved) {
        final boolean tr = "tr".equals(Locale.getDefault().getLanguage());
        final EditText et = field(ctx, null, hintRes, false);

        LinearLayout outer = new LinearLayout(ctx);
        outer.setOrientation(LinearLayout.HORIZONTAL);
        outer.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);

        TextView title = UiKit.bold(ctx, 30, UiKit.INK);
        title.setText(ctx.getString(titleRes) + (tr ? " (%100 Ücretsiz)" : " (100% Free)"));
        root.addView(title);

        String guideText;
        String qrUrl;
        String qrSite;
        String qrSub;
        if (SecretStore.AI_KEY.equals(name)) {
            guideText = tr
                    ? "• Tamamen Ücretsizdir: Google AI Studio (aistudio.google.com/apikey) üzerinden kredi kartı gerekmeden 30 saniyede ücretsiz alınır.\n"
                    + "• Ne İşe Yarar? Sesli ve yazılı doğal dil aramalarını (\"Nolan'ın uzay filmini aç\", \"Yağmurlu bir gece için gerilim öner\"), saate ve hava durumuna göre akıllı DVD vitrin küratörlüğünü ve Türkçe sinema asistanını çalıştırır.\n"
                    + "• Nasıl Girilir? Yandaki QR kodu telefonunuzla okutup \"Create API Key\" düğmesiyle anahtarınızı alın; kumandanızla veya CineTV Telefon Kumandası klavyesiyle aşağıya girip Kaydet'e basın."
                    : "• 100% Free: Get it in 30 seconds at Google AI Studio (aistudio.google.com/apikey) with no credit card required.\n"
                    + "• What It Unlocks: Natural-language voice & text film search, time/weather-aware smart DVD shelf curation, and your AI cinema assistant.\n"
                    + "• How to Enter: Scan the QR code with your phone to get your key, then type or paste it via the CineTV Phone Remote below.";
            qrUrl = "https://aistudio.google.com/apikey";
            qrSite = "Google AI Studio";
            qrSub = "aistudio.google.com/apikey";
        } else if (SecretStore.TMDB_KEY.equals(name)) {
            guideText = tr
                    ? "• Tamamen Ücretsizdir: The Movie Database (themoviedb.org/settings/api) üzerinden ücretsiz hesap açarak anında alınır.\n"
                    + "• Ne İşe Yarar? 3B DVD kutularının yüksek çözünürlüklü afişlerini, açılan DVD kutusunun içindeki Türkçe film özetlerini, oyuncu/yönetmen kadrosunu, IMDb puanlarını ve fragman videolarını getirir.\n"
                    + "• Nasıl Girilir? Yandaki QR kodu telefonunuzla okutup ücretsiz API (v3 auth) anahtarınızı alın ve aşağıya girip Kaydet'e basın."
                    : "• 100% Free: Create a free account at The Movie Database (themoviedb.org/settings/api) to get your API key.\n"
                    + "• What It Unlocks: High-res 3D DVD cover art, inner booklet synopses, cast/director credits, ratings, and live trailer playback.\n"
                    + "• How to Enter: Scan the QR code with your phone, copy your API v3 key, and enter it below.";
            qrUrl = "https://www.themoviedb.org/settings/api";
            qrSite = "TMDB API (Ücretsiz)";
            qrSub = "themoviedb.org/settings/api";
        } else {
            guideText = tr
                    ? "• Tamamen Ücretsizdir: mdblist.com/preferences adresinden ücretsiz alınır.\n"
                    + "• Ne İşe Yarar? IMDb, Rotten Tomatoes ve Metacritic puanlarını ve özel film listelerini zenginleştirir."
                    : "• 100% Free: Available at mdblist.com/preferences to enrich IMDb & Rotten Tomatoes ratings.";
            qrUrl = "https://mdblist.com/preferences/";
            qrSite = "MDBList API";
            qrSub = "mdblist.com/preferences";
        }

        TextView body = UiKit.label(ctx, 18, UiKit.INK_DIM);
        body.setText(guideText);
        body.setLineSpacing(UiKit.pxf(6), 1.12f);
        body.setPadding(0, UiKit.px(12), 0, UiKit.px(20));
        body.setMaxWidth(UiKit.px(740));
        root.addView(body);

        root.addView(et, new LinearLayout.LayoutParams(UiKit.px(740), ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout buttons = new LinearLayout(ctx);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        buttons.setPadding(0, UiKit.px(22), 0, 0);

        final View.OnClickListener saveAction = v -> {
            String val = et.getText().toString().trim();
            if (!val.isEmpty()) {
                boolean ok;
                if (SecretStore.TMDB_KEY.equals(name) && (val.length() > 60 || val.startsWith("eyJ"))) {
                    ok = SecretStore.put(ctx, SecretStore.TMDB_READ_TOKEN, val);
                } else {
                    ok = SecretStore.put(ctx, name, val);
                }
                if (SecretStore.TMDB_KEY.equals(name) || SecretStore.TMDB_READ_TOKEN.equals(name)) {
                    new Thread(() -> NuvioSetup.deployConfigs(ctx), "cinetv-tmdb-sync").start();
                }
                UiKit.toast(ctx, ok ? R.string.saved_securely : R.string.save_failed);
            }
            host.back();
            if (onSaved != null) v.postDelayed(onSaved, 200);
        };

        buttons.addView(Controls.button(ctx, ctx.getString(R.string.save), saveAction));
        View sp = new View(ctx);
        buttons.addView(sp, new LinearLayout.LayoutParams(UiKit.px(16), 1));
        buttons.addView(Controls.button(ctx, tr ? "Geri Dön" : "Back", v -> host.back()));
        root.addView(buttons);

        et.setOnEditorActionListener((v, id, e) -> {
            saveAction.onClick(v);
            return true;
        });

        outer.addView(root, new LinearLayout.LayoutParams(UiKit.px(760), ViewGroup.LayoutParams.WRAP_CONTENT));
        outer.addView(followCode(ctx, qrUrl, qrSite, qrSub));
        return outer;
    }

    private static View buildCityInput(final Context ctx, final ModalHost host, final Actions a) {
        final EditText et = field(ctx, Prefs.city(ctx), R.string.weather_city_hint, false);
        return form(ctx, R.string.weather_city, R.string.weather_city_body, et, v -> {
            Prefs.putGlobal(ctx, Prefs.GLOBAL_CITY, et.getText().toString().trim());
            a.refreshWeather();
            host.back();
        });
    }

    private static View buildMoodPicker(final Context ctx, final ModalHost host, final Actions a) {
        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        TextView title = UiKit.bold(ctx, 32, UiKit.INK);
        title.setText(R.string.ai_curate);
        title.setPadding(0, 0, 0, UiKit.px(22));
        root.addView(title);
        String[] moods = ctx.getResources().getStringArray(R.array.moods);
        for (final String mood : moods) {
            root.addView(Controls.tile(ctx, mood, null, false, v -> {
                host.close();
                a.curate(mood);
            }), new LinearLayout.LayoutParams(UiKit.px(640), ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        final EditText custom = field(ctx, null, R.string.mood_custom_hint, false);
        custom.setOnEditorActionListener((v, id, e) -> {
            String text = custom.getText().toString().trim();
            if (!text.isEmpty()) {
                host.close();
                a.curate(text);
            }
            return true;
        });
        root.addView(custom, new LinearLayout.LayoutParams(UiKit.px(640), ViewGroup.LayoutParams.WRAP_CONTENT));
        return root;
    }

    // ---- UI Scale & Font Size Modal with Live Preview -----------------------------------------------

    public static View buildScalePreviewModal(final Context ctx, final ModalHost host, final Actions a) {
        final boolean tr = "tr".equals(Locale.getDefault().getLanguage());
        final android.util.DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
        final int modalW = Math.round(dm.widthPixels * 0.82f);
        final int modalH = Math.round(dm.heightPixels * 0.76f);

        final LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setClipChildren(true);
        root.setClipToPadding(true);
        root.setPadding(UiKit.px(24), UiKit.px(16), UiKit.px(24), UiKit.px(16));
        root.setLayoutParams(new LinearLayout.LayoutParams(modalW, modalH));

        // Header
        LinearLayout header = new LinearLayout(ctx);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = UiKit.bold(ctx, 24, UiKit.INK);
        title.setText(tr ? "Arayüz Ölçeği ve Yazı Boyutu Ayarı" : "UI Scale & Typography Size");
        header.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView closeHint = UiKit.label(ctx, 13, UiKit.INK_DIM);
        closeHint.setText(tr ? "Geri: İptal · Seç: Canlı İzle" : "Back: Cancel · Select: Live Preview");
        header.addView(closeHint);
        root.addView(header);

        // Body: Two columns
        LinearLayout body = new LinearLayout(ctx);
        body.setOrientation(LinearLayout.HORIZONTAL);
        body.setPadding(0, UiKit.px(16), 0, UiKit.px(14));
        LinearLayout.LayoutParams bodyLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        root.addView(body, bodyLp);

        final int[] curUi = new int[]{Prefs.uiScaleLevel(ctx)};
        final int[] curFont = new int[]{Prefs.fontScaleLevel(ctx)};

        // Right column: Live Interactive Preview Card
        final FrameLayout previewBox = new FrameLayout(ctx);
        previewBox.setBackground(new Glass(previewBox, UiKit.pxf(20), Glass.Style.CONTROL));
        previewBox.setPadding(UiKit.px(24), UiKit.px(20), UiKit.px(24), UiKit.px(20));
        LinearLayout.LayoutParams rightLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.15f);
        rightLp.leftMargin = UiKit.px(24);

        final Runnable updatePreview = () -> {
            previewBox.removeAllViews();
            float uiMultiplier = Prefs.uiScaleMultiplierForLevel(curUi[0]);
            float fontMultiplier = Prefs.fontScaleMultiplierForLevel(curFont[0]);

            LinearLayout card = new LinearLayout(ctx);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setGravity(Gravity.CENTER_VERTICAL);
            card.setPadding(Math.round(UiKit.px(18) * uiMultiplier), Math.round(UiKit.px(14) * uiMultiplier), Math.round(UiKit.px(18) * uiMultiplier), Math.round(UiKit.px(14) * uiMultiplier));

            TextView prevBadge = UiKit.bold(ctx, Math.round(12 * fontMultiplier), Color.parseColor("#34C759"));
            prevBadge.setText((tr ? "CANLI ÖNİZLEME · " : "LIVE PREVIEW · ")
                    + Prefs.uiScaleLabelForLevel(curUi[0], tr) + " / " + Prefs.fontScaleLabelForLevel(curFont[0], tr));
            card.addView(prevBadge);

            TextView prevTitle = UiKit.bold(ctx, Math.round(26 * fontMultiplier), UiKit.INK);
            prevTitle.setText("Interstellar");
            prevTitle.setPadding(0, Math.round(UiKit.px(6) * uiMultiplier), 0, 0);
            card.addView(prevTitle);

            TextView prevMeta = UiKit.label(ctx, Math.round(14 * fontMultiplier), UiKit.INK_DIM);
            prevMeta.setText("2014 · 2s 49dk · IMDb 8.7 · 4K HDR · Dolby Atmos");
            prevMeta.setPadding(0, Math.round(UiKit.px(4) * uiMultiplier), 0, Math.round(UiKit.px(8) * uiMultiplier));
            card.addView(prevMeta);

            TextView prevPlot = UiKit.label(ctx, Math.round(14 * fontMultiplier), UiKit.INK);
            prevPlot.setLineSpacing(UiKit.pxf(3) * fontMultiplier, 1f);
            prevPlot.setText(tr ? "İnsanlığın geleceği tehlikeye girdiğinde, bir grup astronot yaşanabilir yeni bir gezegen bulmak için solucan deliğinden geçer."
                                : "When human survival is at stake, a team of explorers undertakes the most important mission in history: traveling beyond this galaxy.");
            card.addView(prevPlot);

            LinearLayout btnRow = new LinearLayout(ctx);
            btnRow.setOrientation(LinearLayout.HORIZONTAL);
            btnRow.setPadding(0, Math.round(UiKit.px(14) * uiMultiplier), 0, 0);

            TextView btn1 = UiKit.bold(ctx, Math.round(14 * fontMultiplier), UiKit.INK);
            btn1.setText(tr ? "▶ Filmi Başlat" : "▶ Play Film");
            btn1.setPadding(Math.round(UiKit.px(16) * uiMultiplier), Math.round(UiKit.px(8) * uiMultiplier), Math.round(UiKit.px(16) * uiMultiplier), Math.round(UiKit.px(8) * uiMultiplier));
            btn1.setBackground(new Glass(btn1, UiKit.pxf(12), Glass.Style.CONTROL));
            btnRow.addView(btn1);

            TextView btn2 = UiKit.label(ctx, Math.round(14 * fontMultiplier), UiKit.INK);
            btn2.setText(tr ? "Fragman" : "Trailer");
            btn2.setPadding(Math.round(UiKit.px(16) * uiMultiplier), Math.round(UiKit.px(8) * uiMultiplier), Math.round(UiKit.px(16) * uiMultiplier), Math.round(UiKit.px(8) * uiMultiplier));
            btn2.setBackground(new Glass(btn2, UiKit.pxf(12), Glass.Style.CONTROL));
            LinearLayout.LayoutParams b2Lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            b2Lp.leftMargin = Math.round(UiKit.px(10) * uiMultiplier);
            btnRow.addView(btn2, b2Lp);

            card.addView(btnRow);
            previewBox.addView(card, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        };

        // Left column: Scrollable Options
        ScrollView optScroll = new ScrollView(ctx);
        optScroll.setVerticalScrollBarEnabled(false);
        LinearLayout leftCol = new LinearLayout(ctx);
        leftCol.setOrientation(LinearLayout.VERTICAL);

        // Section A: Ekran Oranı & Arayüz Ölçeği (6 levels: -2 to 3)
        TextView lblUi = UiKit.bold(ctx, 16, UiKit.INK);
        lblUi.setText(tr ? "1. Ekran Oranı & Arayüz Ölçeği" : "1. Screen Ratio & UI Scale");
        leftCol.addView(lblUi);

        final int[] uiLevels = {-2, -1, 0, 1, 2, 3};
        final String[] uiLabels = {
                tr ? "En Küçük (%72) · Maksimum Alan" : "Smallest (72%) · Maximum Space",
                tr ? "Çok Küçük (%80) · Ultra Kompakt" : "Extra Small (80%) · Ultra Compact",
                tr ? "Küçük (%88) · Kompakt" : "Small (88%) · Compact",
                tr ? "Standart (%100) · Varsayılan" : "Standard (100%) · Default",
                tr ? "Büyük (%114) · Rahat Okuma" : "Large (114%) · Comfy",
                tr ? "Çok Büyük (%128) · Uzak Ekran" : "Extra Large (128%) · Living Room"
        };
        final View[] uiButtons = new View[uiLevels.length];
        View initialFocusBtn = null;
        for (int i = 0; i < uiLevels.length; i++) {
            final int levelVal = uiLevels[i];
            final boolean isSel = (curUi[0] == levelVal);
            final TextView chip = UiKit.bold(ctx, 13.5f, isSel ? Color.parseColor("#34C759") : UiKit.INK);
            chip.setText((isSel ? "● " : "○ ") + uiLabels[i]);
            chip.setFocusable(true);
            chip.setClickable(true);
            chip.setPadding(UiKit.px(14), UiKit.px(7), UiKit.px(14), UiKit.px(7));
            final Glass cg = new Glass(chip, UiKit.pxf(14), isSel ? Glass.Style.PANEL : Glass.Style.CONTROL);
            chip.setBackground(cg);
            chip.setOnFocusChangeListener((v, has) -> {
                if (has) com.cinetv.launcher.device.SystemAudio.tick(ctx);
                cg.setStyle(has ? Glass.Style.FOCUSED : (curUi[0] == levelVal ? Glass.Style.PANEL : Glass.Style.CONTROL));
                chip.setTextColor(has ? UiKit.INK_FOCUSED : (curUi[0] == levelVal ? Color.parseColor("#34C759") : UiKit.INK));
                UiKit.lift(v, has, 1.03f, 120);
            });
            chip.setOnClickListener(v -> {
                com.cinetv.launcher.device.SystemAudio.click(ctx);
                curUi[0] = levelVal;
                for (int j = 0; j < uiLevels.length; j++) {
                    boolean sel = (curUi[0] == uiLevels[j]);
                    ((TextView) uiButtons[j]).setText((sel ? "● " : "○ ") + uiLabels[j]);
                    ((TextView) uiButtons[j]).setTextColor(sel ? Color.parseColor("#34C759") : UiKit.INK);
                }
                updatePreview.run();
            });
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.topMargin = UiKit.px(4);
            leftCol.addView(chip, clp);
            uiButtons[i] = chip;
            if (isSel) initialFocusBtn = chip;
        }

        // Section B: Yazı Tipi Boyutu (6 levels: -2 to 3)
        TextView lblFont = UiKit.bold(ctx, 16, UiKit.INK);
        lblFont.setText(tr ? "2. Yazı Tipi Boyutu" : "2. Font Size");
        lblFont.setPadding(0, UiKit.px(12), 0, 0);
        leftCol.addView(lblFont);

        final int[] fontLevels = {-2, -1, 0, 1, 2, 3};
        final String[] fontLabels = {
                tr ? "En Küçük (%75)" : "Smallest (75%)",
                tr ? "Çok Küçük (%82)" : "Extra Small (82%)",
                tr ? "Küçük (%90)" : "Small (90%)",
                tr ? "Normal (%100)" : "Normal (100%)",
                tr ? "Büyük (%115)" : "Large (115%)",
                tr ? "Çok Büyük (%130)" : "Extra Large (130%)"
        };
        final View[] fontButtons = new View[fontLevels.length];
        for (int i = 0; i < fontLevels.length; i++) {
            final int levelVal = fontLevels[i];
            final boolean isSel = (curFont[0] == levelVal);
            final TextView chip = UiKit.bold(ctx, 13.5f, isSel ? Color.parseColor("#34C759") : UiKit.INK);
            chip.setText((isSel ? "● " : "○ ") + fontLabels[i]);
            chip.setFocusable(true);
            chip.setClickable(true);
            chip.setPadding(UiKit.px(14), UiKit.px(7), UiKit.px(14), UiKit.px(7));
            final Glass cg = new Glass(chip, UiKit.pxf(14), isSel ? Glass.Style.PANEL : Glass.Style.CONTROL);
            chip.setBackground(cg);
            chip.setOnFocusChangeListener((v, has) -> {
                if (has) com.cinetv.launcher.device.SystemAudio.tick(ctx);
                cg.setStyle(has ? Glass.Style.FOCUSED : (curFont[0] == levelVal ? Glass.Style.PANEL : Glass.Style.CONTROL));
                chip.setTextColor(has ? UiKit.INK_FOCUSED : (curFont[0] == levelVal ? Color.parseColor("#34C759") : UiKit.INK));
                UiKit.lift(v, has, 1.03f, 120);
            });
            chip.setOnClickListener(v -> {
                com.cinetv.launcher.device.SystemAudio.click(ctx);
                curFont[0] = levelVal;
                for (int j = 0; j < fontLevels.length; j++) {
                    boolean sel = (curFont[0] == fontLevels[j]);
                    ((TextView) fontButtons[j]).setText((sel ? "● " : "○ ") + fontLabels[j]);
                    ((TextView) fontButtons[j]).setTextColor(sel ? Color.parseColor("#34C759") : UiKit.INK);
                }
                updatePreview.run();
            });
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.topMargin = UiKit.px(4);
            leftCol.addView(chip, clp);
            fontButtons[i] = chip;
        }

        optScroll.addView(leftCol);
        body.addView(optScroll, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        body.addView(previewBox, rightLp);

        // Footer buttons: Save & Cancel
        LinearLayout footer = new LinearLayout(ctx);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        footer.setPadding(0, UiKit.px(8), 0, 0);

        View btnCancel = Controls.button(ctx, tr ? "İptal" : "Cancel", v -> host.back());
        footer.addView(btnCancel, new LinearLayout.LayoutParams(UiKit.px(150), UiKit.px(46)));

        View btnSave = Controls.button(ctx, tr ? "Uygula ve Kaydet" : "Apply & Save", v -> {
            Prefs.setUiScaleLevel(ctx, curUi[0]);
            Prefs.setFontScaleLevel(ctx, curFont[0]);
            UiKit.init(ctx);
            a.applyAppearance();
            UiKit.toast(ctx, tr ? "Ekran oranı ve yazı boyutu başarıyla uygulandı" : "UI scale and font size applied");
            host.back();
        });
        LinearLayout.LayoutParams saveLp = new LinearLayout.LayoutParams(UiKit.px(210), UiKit.px(46));
        saveLp.leftMargin = UiKit.px(16);
        footer.addView(btnSave, saveLp);

        root.addView(footer);

        updatePreview.run();
        if (initialFocusBtn != null) initialFocusBtn.requestFocus();
        else uiButtons[3].requestFocus();
        return root;
    }

    // ---- Comprehensive Gamze Gemini Chatbot Modal (TV UI) -----------------------------------------

    public static View buildGamzeChatModal(final Context ctx, final ModalHost host, final Actions a) {
        final boolean tr = "tr".equals(Locale.getDefault().getLanguage());
        final android.util.DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
        final int modalW = Math.round(dm.widthPixels * 0.82f);
        final int modalH = Math.round(dm.heightPixels * 0.76f);

        final LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setClipChildren(true);
        root.setClipToPadding(true);
        root.setPadding(UiKit.px(28), UiKit.px(18), UiKit.px(28), UiKit.px(18));
        root.setBackground(Glass.panel(root, 26));
        root.setLayoutParams(new LinearLayout.LayoutParams(modalW, modalH));

        LinearLayout header = new LinearLayout(ctx);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        TextView title = UiKit.bold(ctx, 26, UiKit.INK);
        title.setText(tr ? "Gamze · Sinema & Sohbet Asistanı" : "Gamze · Cinema & Chat Assistant");
        header.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final String[] activeMode = {"balanced"};
        final TextView modeBtn = Controls.button(ctx, tr ? "Mod: Dengeli (4 Hydrogen)" : "Mode: Balanced (4 Hydrogen)", null);
        modeBtn.setOnClickListener(v -> {
            if ("balanced".equals(activeMode[0])) {
                activeMode[0] = "deep";
                modeBtn.setText(tr ? "Mod: Yoğun / Derin (4 Neon)" : "Mode: Heavy / Deep (4 Neon)");
            } else if ("deep".equals(activeMode[0])) {
                activeMode[0] = "fast";
                modeBtn.setText(tr ? "Mod: Ultra Hızlı (4 Hydrogen)" : "Mode: Ultra Fast (4 Hydrogen)");
            } else {
                activeMode[0] = "balanced";
                modeBtn.setText(tr ? "Mod: Dengeli (4 Hydrogen)" : "Mode: Balanced (4 Hydrogen)");
            }
        });
        header.addView(modeBtn);

        View spH = new View(ctx);
        header.addView(spH, new LinearLayout.LayoutParams(UiKit.px(12), 1));

        TextView clearBtn = Controls.button(ctx, tr ? "Sohbeti Temizle" : "Clear Chat", v -> {
            com.cinetv.launcher.ai.GamzeConversation.clear();
            host.replace(() -> buildGamzeChatModal(ctx, host, a));
        });
        header.addView(clearBtn);
        root.addView(header);

        final ScrollView chatScroll = new ScrollView(ctx);
        chatScroll.setVerticalScrollBarEnabled(false);
        final LinearLayout chatList = new LinearLayout(ctx);
        chatList.setOrientation(LinearLayout.VERTICAL);
        chatList.setPadding(0, UiKit.px(14), 0, UiKit.px(14));
        chatScroll.addView(chatList);
        root.addView(chatScroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        final Runnable renderHistory = () -> {
            chatList.removeAllViews();
            java.util.List<com.cinetv.launcher.ai.GamzeConversation.Turn> turns = com.cinetv.launcher.ai.GamzeConversation.entries();
            if (turns.isEmpty()) {
                TextView emptyTv = UiKit.label(ctx, 16, UiKit.INK_DIM);
                emptyTv.setText(tr
                        ? "Merhaba! Ben Gamze. Benimle filmler, yönetmenler, senaryo ve final analizleri, felsefe, bilim, genel kültür üzerine derinlemesine sohbet edebilir veya ruh halinize göre özel vitrin oluşturmamı isteyebilirsiniz."
                        : "Hello! I'm Gamze. Ask me anything about cinema, directors, ending explanations, philosophy, science, or ask me to curate a custom shelf.");
                emptyTv.setLineSpacing(UiKit.pxf(4), 1.15f);
                emptyTv.setPadding(UiKit.px(16), UiKit.px(14), UiKit.px(16), UiKit.px(14));
                emptyTv.setBackground(Glass.panel(emptyTv, 16));
                chatList.addView(emptyTv);
            } else {
                for (com.cinetv.launcher.ai.GamzeConversation.Turn t : turns) {
                    TextView uTv = UiKit.bold(ctx, 15, Color.parseColor("#38BDF8"));
                    uTv.setText((tr ? "Siz: " : "You: ") + t.viewer);
                    uTv.setPadding(UiKit.px(14), UiKit.px(8), UiKit.px(14), UiKit.px(4));
                    chatList.addView(uTv);

                    TextView gTv = UiKit.label(ctx, 15.5f, UiKit.INK);
                    gTv.setText("Gamze: " + t.gamze);
                    gTv.setLineSpacing(UiKit.pxf(3.5f), 1.14f);
                    gTv.setPadding(UiKit.px(16), UiKit.px(10), UiKit.px(16), UiKit.px(12));
                    gTv.setBackground(Glass.panel(gTv, 16));
                    LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    glp.bottomMargin = UiKit.px(10);
                    chatList.addView(gTv, glp);
                }
            }
            chatScroll.post(() -> chatScroll.fullScroll(View.FOCUS_DOWN));
        };
        renderHistory.run();

        LinearLayout inputRow = new LinearLayout(ctx);
        inputRow.setOrientation(LinearLayout.HORIZONTAL);
        inputRow.setGravity(Gravity.CENTER_VERTICAL);
        inputRow.setPadding(0, UiKit.px(8), 0, 0);

        final EditText input = field(ctx, "", R.string.search_hint, false);
        input.setHint(tr ? "Gamze'ye istediğinizi sorun (film analizi, öneri, genel kültür, sohbet)..." : "Ask Gamze anything...");
        inputRow.addView(input, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        View spIn = new View(ctx);
        inputRow.addView(spIn, new LinearLayout.LayoutParams(UiKit.px(12), 1));

        final View.OnClickListener sendAction = v -> {
            final String q = input.getText().toString().trim();
            if (q.isEmpty()) return;
            input.setText("");
            TextView thinking = UiKit.label(ctx, 15, Color.parseColor("#A78BFA"));
            thinking.setText(tr ? "Gamze düşünüyor..." : "Gamze is thinking...");
            thinking.setPadding(UiKit.px(14), UiKit.px(8), UiKit.px(14), UiKit.px(8));
            chatList.addView(thinking);
            chatScroll.post(() -> chatScroll.fullScroll(View.FOCUS_DOWN));

            new Thread(() -> {
                org.json.JSONObject res = com.cinetv.launcher.ai.MovieAssistant.chatWithGamze(ctx.getApplicationContext(), q, activeMode[0]);
                final String voice = res.optString("voice", "");
                new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
                    renderHistory.run();
                    if (!voice.isEmpty() && Prefs.emaTts(ctx)) {
                        com.cinetv.launcher.ai.EmaLightningTts.speak(ctx, voice);
                    }
                });
            }, "cinetv-gamze-chat").start();
        };

        TextView sendBtn = Controls.button(ctx, tr ? "Gönder" : "Send", sendAction);
        inputRow.addView(sendBtn);

        View spClose = new View(ctx);
        inputRow.addView(spClose, new LinearLayout.LayoutParams(UiKit.px(10), 1));

        TextView closeBtn = Controls.button(ctx, tr ? "Kapat" : "Close", v -> host.back());
        inputRow.addView(closeBtn);

        input.setOnEditorActionListener((v, id, e) -> {
            sendAction.onClick(v);
            return true;
        });

        root.addView(inputRow);
        root.post(input::requestFocus);
        return root;
    }

    // ---- Remote keys --------------------------------------------------------------------------------

    private static View buildKeyCapture(final Context ctx, final ModalHost host, final Actions a) {
        final boolean tr = "tr".equals(Locale.getDefault().getLanguage());
        final LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(UiKit.px(36), UiKit.px(24), UiKit.px(36), UiKit.px(24));

        TextView title = UiKit.bold(ctx, 28, UiKit.INK);
        title.setText(tr ? "Kumanda Tuşlarını Özelleştir" : "Customize Remote Buttons");
        root.addView(title);

        final TextView body = UiKit.label(ctx, 16, UiKit.INK_DIM);
        body.setText(tr ? "Aşağıdaki renkli tuşlardan birini seçin veya kumandanızdaki herhangi bir tuşa doğrudan basın:"
                        : "Select one of the color keys below, or press any button on your remote:");
        body.setPadding(0, UiKit.px(10), 0, UiKit.px(16));
        body.setMaxWidth(UiKit.px(760));
        root.addView(body);

        final LinearLayout choices = new LinearLayout(ctx);
        choices.setOrientation(LinearLayout.VERTICAL);

        final String[][] actions = {
                {HardwareKeys.CINESUB, tr ? "CineSub (İnteraktif Kültürel Altyazı & Sahne Taraması)" : "CineSub (Cultural Subtitles & Visual Inspector)"},
                {HardwareKeys.SIMILAR_MOVIES, tr ? "Gamze AI (Yapay Zekâ Sinema Asistanı & Arama)" : "Gamze AI (Cinema Assistant & Voice)"},
                {HardwareKeys.NUVIO, tr ? "Nuvio (Film & Dizi İzle)" : "Nuvio (Movies & TV)"},
                {HardwareKeys.YOUTUBE, tr ? "YouTube (Reklamsız Akış)" : "YouTube (Ad-free)"},
                {HardwareKeys.ROULETTE, tr ? "Film Öneri Ruleti (Çarkı Çevir)" : "Movie Roulette"},
                {HardwareKeys.CLEAN_RAM, tr ? "RAM Temizle & TV'yi Hızlandır" : "Optimize Memory & RAM"},
                {HardwareKeys.NIGHT_MODE, tr ? "Gece İzleme Modu (Aç / Kapat)" : "Toggle Night Viewing Mode"},
                {HardwareKeys.WEB_VIDEO, tr ? "Telefondan Web Video / Cast" : "Cast from Phone"},
                {HardwareKeys.ALL_APPS, tr ? "Tüm Uygulamalar" : "All Applications"}
        };

        final KeyActionChooser showActionChooser = (kc, sc) -> {
            choices.removeAllViews();
            TextView subH = UiKit.bold(ctx, 18, Color.parseColor("#34C759"));
            subH.setText(tr ? "Bu tuş basıldığında ne açılsın?" : "What should this button open?");
            subH.setPadding(0, 0, 0, UiKit.px(10));
            choices.addView(subH);

            for (final String[] act : actions) {
                choices.addView(Controls.tile(ctx, act[1], null, false, c -> {
                    HardwareKeys.bind(ctx, kc, sc, act[0]);
                    UiKit.toast(ctx, tr ? (act[1] + " tuşa atandı!") : ("Assigned to " + act[1]));
                    a.onKeysChanged();
                    host.back();
                }), new LinearLayout.LayoutParams(UiKit.px(580), ViewGroup.LayoutParams.WRAP_CONTENT));
            }
            if (choices.getChildCount() > 1) choices.getChildAt(1).requestFocus();
        };

        // Preset Remote Keys Grid (3 columns x 3 rows so buttons never overflow menu width or height)
        LinearLayout colorKeysGrid = new LinearLayout(ctx);
        colorKeysGrid.setOrientation(LinearLayout.VERTICAL);
        colorKeysGrid.setPadding(0, 0, 0, UiKit.px(12));

        final Object[][] presets = {
                {tr ? "Kırmızı Tuş" : "Red Button", KeyEvent.KEYCODE_PROG_RED, 183},
                {tr ? "Yeşil Tuş" : "Green Button", KeyEvent.KEYCODE_PROG_GREEN, 184},
                {tr ? "Sarı Tuş" : "Yellow Button", KeyEvent.KEYCODE_PROG_YELLOW, 185},
                {tr ? "Mavi Tuş" : "Blue Button", KeyEvent.KEYCODE_PROG_BLUE, 186},
                {"Netflix", KeyEvent.KEYCODE_BUTTON_1, 188},
                {"Prime Video", KeyEvent.KEYCODE_BUTTON_3, 192},
                {"YouTube", KeyEvent.KEYCODE_BUTTON_2, 190},
                {"Disney+ / App", KeyEvent.KEYCODE_BUTTON_4, 191},
                {tr ? "Rehber / TV" : "Guide / TV", KeyEvent.KEYCODE_GUIDE, 172}
        };

        LinearLayout currentRow = null;
        View firstKeyBtn = null;
        for (int i = 0; i < presets.length; i++) {
            if (i % 3 == 0) {
                currentRow = new LinearLayout(ctx);
                currentRow.setOrientation(LinearLayout.HORIZONTAL);
                currentRow.setBaselineAligned(false);
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                if (i > 0) rlp.topMargin = UiKit.px(10);
                colorKeysGrid.addView(currentRow, rlp);
            }
            final String name = (String) presets[i][0];
            final int pkc = (Integer) presets[i][1];
            final int psc = (Integer) presets[i][2];

            final TextView btn = UiKit.bold(ctx, 13.5f, UiKit.INK);
            String curAct = HardwareKeys.actionFor(ctx, pkc, psc);
            String actLabel = tr ? "Varsayılan" : "Default";
            if (curAct != null) {
                for (String[] act : actions) {
                    if (act[0].equals(curAct)) {
                        actLabel = act[1];
                        break;
                    }
                }
            }
            if (actLabel.length() > 22) actLabel = actLabel.substring(0, 20) + "...";
            btn.setText(name + "\n" + actLabel);
            btn.setGravity(Gravity.CENTER);
            btn.setFocusable(true);
            btn.setClickable(true);
            btn.setPadding(UiKit.px(16), UiKit.px(12), UiKit.px(16), UiKit.px(12));
            final Glass bg = new Glass(btn, UiKit.pxf(14), Glass.Style.CONTROL);
            btn.setBackground(bg);
            btn.setOnFocusChangeListener((v, has) -> {
                if (has) com.cinetv.launcher.device.SystemAudio.tick(ctx);
                bg.setStyle(has ? Glass.Style.FOCUSED : Glass.Style.CONTROL);
                btn.setTextColor(has ? UiKit.INK_FOCUSED : UiKit.INK);
                UiKit.lift(v, has, 1.03f, 120);
            });
            btn.setOnClickListener(v -> {
                com.cinetv.launcher.device.SystemAudio.click(ctx);
                body.setText(name + (tr ? " tuşu seçildi. Yeni görevini belirleyin:" : " selected. Choose action:"));
                colorKeysGrid.setVisibility(View.GONE);
                showActionChooser.show(pkc, psc);
            });
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i % 3 > 0) blp.leftMargin = UiKit.px(12);
            currentRow.addView(btn, blp);
            if (firstKeyBtn == null) firstKeyBtn = btn;
        }
        root.addView(colorKeysGrid, new LinearLayout.LayoutParams(UiKit.px(740), ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(choices);

        root.setOnKeyListener((v, keyCode, e) -> {
            if (e.getAction() != KeyEvent.ACTION_DOWN || HardwareKeys.isNavigation(keyCode) || choices.getChildCount() > 0) return false;
            final int kc = keyCode, sc = e.getScanCode();
            body.setText(ctx.getString(R.string.remote_keys_captured, kc, sc));
            colorKeysGrid.setVisibility(View.GONE);
            showActionChooser.show(kc, sc);
            return true;
        });

        final View focusTarget = firstKeyBtn;
        root.post(() -> {
            if (focusTarget != null) focusTarget.requestFocus();
            else root.requestFocus();
        });
        return root;
    }

    // ---- First-setup tuning: picture & sound, network, Nuvio quality ---------------------------------

    /** Detects the TV's picture/sound path, tests the network (Cloudflare) and recommends Nuvio settings. */
    public static void setup(final Context ctx, final ModalHost host, final boolean applyAv) {
        host.push(() -> buildSetup(ctx, host, applyAv));
    }

    private static View buildSetup(final Context ctx, final ModalHost host, final boolean applyAv) {
        final LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        TextView title = UiKit.bold(ctx, 24, UiKit.INK);
        title.setText(R.string.setup_tune);
        root.addView(title);

        final android.widget.ScrollView scroller = new android.widget.ScrollView(ctx);
        scroller.setVerticalScrollBarEnabled(false);
        final LinearLayout scrollContent = new LinearLayout(ctx);
        scrollContent.setOrientation(LinearLayout.VERTICAL);

        final TextView body = UiKit.label(ctx, 16, UiKit.INK_DIM);
        body.setText(R.string.setup_running);
        body.setLineSpacing(UiKit.pxf(4), 1f);
        body.setPadding(0, UiKit.px(10), 0, UiKit.px(14));
        body.setMaxWidth(UiKit.px(980));
        scrollContent.addView(body, new LinearLayout.LayoutParams(UiKit.px(980), ViewGroup.LayoutParams.WRAP_CONTENT));

        final LinearLayout buttons = new LinearLayout(ctx);
        buttons.setOrientation(LinearLayout.VERTICAL);
        buttons.setClipChildren(false);
        buttons.setClipToPadding(false);
        buttons.setPadding(UiKit.px(8), UiKit.px(6), UiKit.px(8), UiKit.px(12));
        buttons.setVisibility(View.INVISIBLE);
        scrollContent.addView(buttons, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        scroller.setClipChildren(true);
        scroller.setClipToPadding(true);
        scrollContent.setClipChildren(false);
        scrollContent.setClipToPadding(false);
        root.setClipChildren(true);
        root.setClipToPadding(true);
        scroller.addView(scrollContent, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(scroller, new LinearLayout.LayoutParams(UiKit.px(1040), UiKit.px(480)));
        final android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
        new Thread(() -> {
          try {
            final com.cinetv.launcher.device.AvOptimizer.Report av = applyAv
                    ? com.cinetv.launcher.device.AvOptimizer.optimize(ctx) : com.cinetv.launcher.device.AvOptimizer.detect(ctx);
            String dns = com.cinetv.launcher.device.NetworkOptimizer.choice(ctx);
            final boolean dnsOk = applyAv ? com.cinetv.launcher.device.NetworkOptimizer.apply(ctx, dns)
                    : com.cinetv.launcher.device.NetworkOptimizer.privateDnsActive(ctx, String.valueOf(com.cinetv.launcher.device.NetworkOptimizer.host(dns)));
            final String dnsLabel = ctx.getString(dnsRes(dns));
            // Optimize & test, merged: RAM/disk tuning and the benchmark run together with the picture/sound/network step.
            final MemoryOptimizer.Benchmark bench;
            final int tuned;
            if (applyAv) {
                tuned = MemoryOptimizer.tuneSystem(ctx);
                com.cinetv.launcher.service.PosterCache.trimDisk(ctx);
                bench = MemoryOptimizer.runBenchmark(ctx);
                com.cinetv.launcher.service.PosterCache.trimMemory();
                Glow.clear();
                // The performance mode follows the hardware the TV Inspector reports, unless the viewer chose one.
                if (PerformanceProfile.MODE_AUTO.equals(PerformanceProfile.mode(ctx))) {
                    PerformanceProfile.setMode(ctx, PerformanceProfile.modeFor(PerformanceProfile.detectedTier(ctx)));
                }
            } else {
                tuned = 0;
                bench = null;
            }
            final com.cinetv.launcher.device.NetworkProbe.Result net = com.cinetv.launcher.device.NetworkProbe.run();
            final com.cinetv.launcher.device.OptimizationRuleEngine.OptimizationPlan rulePlan = applyAv
                    ? com.cinetv.launcher.device.OptimizationRuleEngine.runFullOptimization(ctx, av, net)
                    : com.cinetv.launcher.device.OptimizationRuleEngine.evaluate(
                            com.cinetv.launcher.device.OptimizationRuleEngine.capture(ctx, av, net));
            final MemoryOptimizer.LiveOptimizationAudit liveAudit = (rulePlan != null && rulePlan.liveAudit != null)
                    ? rulePlan.liveAudit
                    : MemoryOptimizer.auditLiveOptimizations(ctx);
            final com.cinetv.launcher.service.StreamProfile profile = com.cinetv.launcher.service.StreamProfile.recommend(net, av);
            NuvioSetup.deployConfigs(ctx);
            Prefs.get(ctx).edit().putString("setup_report", av.toJson().toString())
                    .putFloat("setup_mbps", (float) net.downloadMbps).putBoolean(Prefs.FIRST_SETUP_DONE, true).apply();
            main.post(() -> {
                final boolean trLang = "tr".equals(Locale.getDefault().getLanguage());
                StringBuilder sb = new StringBuilder();
                if (liveAudit != null) {
                    sb.append(liveAudit.detailLines(trLang)).append("\n");
                }
                if (rulePlan != null) {
                    sb.append("  • ").append(rulePlan.torrentSummaryLine(trLang)).append("\n\n");
                    sb.append(trLang
                            ? ("Akıllı Optimizasyon Motoru (" + rulePlan.totalRulesEvaluated + " Kural): Sağlık Skoru "
                                    + rulePlan.healthScore + "/100  ·  " + rulePlan.triggeredRules.size() + " kural etkin")
                            : ("Smart Rule Engine (" + rulePlan.totalRulesEvaluated + " Rules): Health Score "
                                    + rulePlan.healthScore + "/100  ·  " + rulePlan.triggeredRules.size() + " rules active"))
                      .append('\n');
                    int shown = Math.min(5, rulePlan.triggeredRules.size());
                    for (int ri = 0; ri < shown; ri++) {
                        com.cinetv.launcher.device.OptimizationRuleEngine.TriggeredRule trRule = rulePlan.triggeredRules.get(ri);
                        sb.append("  • [").append(trRule.id).append("] ")
                          .append(trLang ? trRule.titleTr : trRule.titleEn)
                          .append(" — ").append(trLang ? trRule.actionTr : trRule.actionEn).append('\n');
                    }
                    sb.append('\n');
                }
                String hdr = (av.hdr10 ? "HDR10 " : "") + (av.hlg ? "HLG " : "") + (av.hdr10Plus ? "HDR10+ " : "") + (av.dolbyVision ? "Dolby Vision" : "");
                sb.append(ctx.getString(R.string.setup_picture, av.panelWidth > 0 ? av.panelClass() : av.uiWidth + "×" + av.uiHeight,
                        hdr.trim().isEmpty() ? "SDR" : hdr.trim(), Math.round(av.peakNits))).append('\n');
                sb.append(ctx.getString(R.string.setup_sound, av.hdmiAudio
                        ? (av.earc ? "HDMI eARC" : "HDMI ARC") + (av.encodings.isEmpty() ? "" : " · " + android.text.TextUtils.join(", ", av.encodings))
                        : ctx.getString(R.string.setup_tv_speakers))).append('\n');
                sb.append(ctx.getString(dnsOk ? R.string.setup_dns_ok : R.string.setup_dns_off, dnsLabel)).append('\n');
                sb.append(net.ok ? ctx.getString(R.string.setup_network, Math.round(net.downloadMbps), net.latencyMs, net.jitterMs)
                        : ctx.getString(R.string.setup_network_failed)).append('\n');
                if (!av.applied.isEmpty()) sb.append(ctx.getString(R.string.setup_applied, android.text.TextUtils.join(", ", av.applied))).append('\n');
                if (bench != null) {
                    sb.append('\n').append(ctx.getString(R.string.optimize_result, bench.freeRamMb, bench.totalRamMb, bench.freedRamMb, bench.killed,
                            String.format(Locale.US, "%.1f", bench.cpuMs), String.format(Locale.US, "%.0f", bench.diskMBs),
                            ctx.getString(tierRes(PerformanceProfile.tier(ctx))))).append('\n')
                            .append(ctx.getString(R.string.optimize_system, tuned)).append('\n');
                }
                sb.append('\n').append(ctx.getString(R.string.setup_recommend, ctx.getString(profile.labelRes)));
                if (av.is4kPanel() && av.uiWidth < 3840) sb.append('\n').append(ctx.getString(R.string.setup_ui_note));
                if (!"mediatek".equals(PictureCalibration.engine(ctx))) {
                    // The picture engine of this TV only takes values from its own menu: show the filmmaker checklist.
                    sb.append("\n\n").append(ctx.getString(R.string.setup_picture_manual));
                }
                body.setText(sb);
                buttons.removeAllViews();

                LinearLayout row1 = new LinearLayout(ctx);
                row1.setOrientation(LinearLayout.HORIZONTAL);
                row1.setGravity(Gravity.CENTER_VERTICAL);
                row1.setClipChildren(false);
                row1.setClipToPadding(false);

                TextView applyNuvioBtn = Controls.button(ctx, ctx.getString(R.string.setup_apply_nuvio), v -> {
                    UiKit.toast(ctx, trLang
                            ? "Görüntü, HDR, ses geçişi ve ağ önbellek ayarları Nuvio'ya uygulanıyor..."
                            : "Applying HDR, audio passthrough & network buffer settings to Nuvio...");
                    new Thread(() -> {
                        boolean ok = NuvioSetup.applyHardwareAndNetworkSettings(ctx, av, net, profile);
                        main.post(() -> {
                            UiKit.toast(ctx, ok
                                    ? (trLang ? "Görüntü, ses ve ağ ayarları Nuvio'ya başarıyla uygulandı" : "Picture, audio & network settings applied to Nuvio")
                                    : (trLang ? "Nuvio profili güncellendi" : "Nuvio profile updated"));
                            if (!profile.openInNuvio(ctx)) UiKit.toast(ctx, R.string.app_not_found);
                        });
                    }, "cinetv-apply-nuvio").start();
                });
                row1.addView(applyNuvioBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                if (!applyAv) {
                    View sp1 = new View(ctx);
                    row1.addView(sp1, new LinearLayout.LayoutParams(UiKit.px(14), 1));
                    TextView applyAvBtn = Controls.button(ctx, ctx.getString(R.string.setup_apply_av), v -> host.replace(() -> buildSetup(ctx, host, true)));
                    row1.addView(applyAvBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                }

                View sp2 = new View(ctx);
                row1.addView(sp2, new LinearLayout.LayoutParams(UiKit.px(14), 1));
                TextView restoreBtn = Controls.button(ctx, ctx.getString(R.string.setup_restore), v -> {
                    boolean done = com.cinetv.launcher.device.AvOptimizer.restore(ctx);
                    UiKit.toast(ctx, done ? R.string.setup_restored : R.string.setup_nothing_to_restore);
                });
                row1.addView(restoreBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                LinearLayout row2 = new LinearLayout(ctx);
                row2.setOrientation(LinearLayout.HORIZONTAL);
                row2.setGravity(Gravity.CENTER_VERTICAL);
                row2.setClipChildren(false);
                row2.setClipToPadding(false);
                LinearLayout.LayoutParams r2lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                r2lp.topMargin = UiKit.px(14);

                final TextView dnsBtn = Controls.button(ctx, ctx.getString(R.string.dns_title) + ": " + ctx.getString(dnsRes(com.cinetv.launcher.device.NetworkOptimizer.choice(ctx))), null);
                dnsBtn.setOnClickListener(v -> {
                    final String next = com.cinetv.launcher.device.NetworkOptimizer.next(com.cinetv.launcher.device.NetworkOptimizer.choice(ctx));
                    new Thread(() -> {
                        boolean ok = com.cinetv.launcher.device.NetworkOptimizer.apply(ctx, next);
                        v.post(() -> {
                            if (!ok && !com.cinetv.launcher.device.NetworkOptimizer.DNS_OFF.equals(next)) UiKit.toast(ctx, R.string.dns_blocked);
                            dnsBtn.setText(ctx.getString(R.string.dns_title) + ": " + ctx.getString(dnsRes(com.cinetv.launcher.device.NetworkOptimizer.choice(ctx))));
                        });
                    }, "cinetv-dns").start();
                });
                row2.addView(dnsBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.6f));

                View sp3 = new View(ctx);
                row2.addView(sp3, new LinearLayout.LayoutParams(UiKit.px(14), 1));
                TextView doneBtn = Controls.button(ctx, ctx.getString(R.string.done), v -> host.back());
                row2.addView(doneBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                buttons.addView(row1, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                buttons.addView(row2, r2lp);
                buttons.setVisibility(View.VISIBLE);
                applyNuvioBtn.requestFocus();
            });
          } catch (Throwable t) {
            // A TV that hides a setting must never crash Home in a loop: finish the setup without that step.
            android.util.Log.w("CineTvSetup", "tuning stopped", t);
            Prefs.get(ctx).edit().putBoolean(Prefs.FIRST_SETUP_DONE, true).apply();
            main.post(() -> {
                body.setText(R.string.setup_partial);
                buttons.removeAllViews();
                buttons.addView(Controls.button(ctx, ctx.getString(R.string.done), v -> host.back()));
                buttons.setVisibility(View.VISIBLE);
                buttons.getChildAt(0).requestFocus();
            });
          }
        }, "cinetv-setup").start();
        return root;
    }

    // ---- Benchmark ----------------------------------------------------------------------------------

    private static View buildBenchmark(final Context ctx, final ModalHost host) {
        final LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        TextView title = UiKit.bold(ctx, 32, UiKit.INK);
        title.setText(R.string.optimize);
        root.addView(title);
        final TextView body = UiKit.label(ctx, 22, UiKit.INK_DIM);
        body.setText(R.string.optimize_running);
        body.setPadding(0, UiKit.px(18), 0, UiKit.px(24));
        body.setLineSpacing(UiKit.pxf(10), 1f);
        root.addView(body);
        final TextView done = Controls.button(ctx, ctx.getString(R.string.done), v -> host.back());
        done.setVisibility(View.INVISIBLE);
        LinearLayout row = new LinearLayout(ctx);
        row.addView(done);
        root.addView(row);
        final android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
        new Thread(() -> {
          try {
            final int tuned = MemoryOptimizer.tuneSystem(ctx);
            com.cinetv.launcher.service.PosterCache.trimDisk(ctx);
            final MemoryOptimizer.Benchmark b = MemoryOptimizer.runBenchmark(ctx);
            com.cinetv.launcher.service.PosterCache.trimMemory();
            Glow.clear();
            main.post(() -> {
                body.setText(ctx.getString(R.string.optimize_result, b.freeRamMb, b.totalRamMb, b.freedRamMb, b.killed,
                        String.format(Locale.US, "%.1f", b.cpuMs), String.format(Locale.US, "%.0f", b.diskMBs),
                        ctx.getString(tierRes(PerformanceProfile.tier(ctx)))) + "\n\n" + ctx.getString(R.string.optimize_system, tuned));
                done.setVisibility(View.VISIBLE);
                done.requestFocus();
            });
          } catch (Throwable t) {
            android.util.Log.w("CineTvBench", "benchmark stopped", t);
            main.post(() -> {
                done.setVisibility(View.VISIBLE);
                done.requestFocus();
            });
          }
        }, "cinetv-bench").start();
        return root;
    }

    // ---- Mandatory Credentials & Post-Update Setup Screen ---------------------------------------------

    /**
     * Returns true only when all 3 mandatory credentials are configured on this TV:
     * 1. TMDB API Key (or Read Token)
     * 2. Google Gemini API Key (or AI key)
     * 3. Viewer Name for Gamze TTS addressing
     */
    public static boolean hasRequiredSetup(Context ctx) {
        if (ctx == null) return false;
        boolean hasTmdb = MovieCatalog.hasTmdb(ctx);
        boolean hasAi = SecretStore.has(ctx, SecretStore.AI_KEY);
        String userName = com.cinetv.launcher.ai.GamzeMemory.name(ctx);
        return com.cinetv.launcher.ai.GamzeMemory.hasRequiredCredentials(hasTmdb, hasAi, userName);
    }

    public static void requiredSetup(final Context ctx, final ModalHost host, final Runnable onComplete) {
        host.push(() -> buildRequiredSetupModal(ctx, host, onComplete));
    }

    private static View buildRequiredNameInput(final Context ctx, final ModalHost host, final Runnable onSaved) {
        final boolean tr = "tr".equals(Locale.getDefault().getLanguage());
        LinearLayout outer = new LinearLayout(ctx);
        outer.setOrientation(LinearLayout.HORIZONTAL);
        outer.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);

        TextView title = UiKit.bold(ctx, 28, UiKit.INK);
        title.setText(tr ? "1. Kullanıcı Adınız (Gamze TTS Hitap İsmi)" : "1. Your Name (For Gamze TTS Voice)");
        root.addView(title);

        TextView description = UiKit.label(ctx, 17, UiKit.INK_DIM);
        description.setLineSpacing(UiKit.pxf(5), 1.12f);
        description.setText(tr
                ? "• Gamze sesli asistanın (EMA Lightning TTS) açılışta, film önerilerinde ve sesli yanıtlarda size isminizle hitap edebilmesi için adınızı girin.\n"
                + "• Yalnızca bu televizyonda saklanır.\n"
                + "• Kumandanızla yazabilir veya yandaki Telefon Kumandası QR kodunu okutup telefon klavyenizden anında gönderebilirsiniz."
                : "• Enter your name so Gamze TTS can address you personally during greetings, film recommendations, and voice responses.\n"
                + "• Stored strictly on this TV.\n"
                + "• Type with your remote or scan the Phone Remote QR code to type from your phone.");
        description.setPadding(0, UiKit.px(12), 0, UiKit.px(18));
        description.setMaxWidth(UiKit.px(720));
        root.addView(description);

        final EditText input = field(ctx, com.cinetv.launcher.ai.GamzeMemory.name(ctx), R.string.viewer_name_hint, false);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        input.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(40)});
        root.addView(input, new LinearLayout.LayoutParams(UiKit.px(720), ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout buttons = new LinearLayout(ctx);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        buttons.setPadding(0, UiKit.px(22), 0, 0);

        final View.OnClickListener saveAction = v -> {
            String val = input.getText().toString().trim();
            if (!com.cinetv.launcher.ai.GamzeMemory.isValidViewerName(val)) {
                UiKit.toast(ctx, tr ? "Lütfen en az 2 harfli bir kullanıcı adı girin." : "Please enter a name (at least 2 characters).");
                return;
            }
            com.cinetv.launcher.ai.GamzeMemory.setName(ctx, val);
            UiKit.toast(ctx, tr ? ("Hitap ismi kaydedildi: " + com.cinetv.launcher.ai.GamzeMemory.name(ctx)) : "Name saved");
            host.back();
            if (onSaved != null) v.postDelayed(onSaved, 180);
        };

        buttons.addView(Controls.button(ctx, ctx.getString(R.string.save), saveAction));
        View sp = new View(ctx);
        buttons.addView(sp, new LinearLayout.LayoutParams(UiKit.px(16), 1));
        buttons.addView(Controls.button(ctx, tr ? "Geri Dön" : "Back", v -> host.back()));
        root.addView(buttons);

        input.setOnEditorActionListener((v, id, e) -> {
            saveAction.onClick(v);
            return true;
        });

        outer.addView(root, new LinearLayout.LayoutParams(UiKit.px(740), ViewGroup.LayoutParams.WRAP_CONTENT));
        outer.addView(followCode(ctx, com.cinetv.launcher.remote.RelayHost.pairingUrl(ctx, "keys"),
                tr ? "Telefondan Yaz" : "Type from Phone",
                tr ? "Telefon Kumandası QR" : "Phone Remote QR"));
        return outer;
    }

    public static View buildRequiredSetupModal(final Context ctx, final ModalHost host, final Runnable onComplete) {
        final boolean turkish = "tr".equals(Locale.getDefault().getLanguage());
        final String viewerName = com.cinetv.launcher.ai.GamzeMemory.name(ctx);
        final boolean hasName = com.cinetv.launcher.ai.GamzeMemory.isValidViewerName(viewerName);
        final boolean hasTmdb = MovieCatalog.hasTmdb(ctx);
        final String provider = LlmClient.providerName(ctx);
        final boolean hasAi = SecretStore.has(ctx, SecretStore.AI_KEY) || provider != null;
        final boolean allReady = hasName && hasTmdb && hasAi;
        final int readyCount = (hasName ? 1 : 0) + (hasTmdb ? 1 : 0) + (hasAi ? 1 : 0);

        // Setup is optional: allow closing anytime
        host.setCancelable(true, null);

        final ScrollView scroll = new ScrollView(ctx);
        scroll.setVerticalScrollBarEnabled(false);
        final LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setClipChildren(false);
        root.setPadding(UiKit.px(14), UiKit.px(8), UiKit.px(14), UiKit.px(10));
        scroll.addView(root);

        // Header Row
        LinearLayout head = new LinearLayout(ctx);
        head.setGravity(Gravity.CENTER_VERTICAL);
        ImageView logo = new ImageView(ctx);
        logo.setImageBitmap(Brand.mark(ctx));
        head.addView(logo, new LinearLayout.LayoutParams(UiKit.px(42), UiKit.px(42)));

        LinearLayout titleCol = new LinearLayout(ctx);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        titleCol.setPadding(UiKit.px(14), 0, 0, 0);

        TextView badge = UiKit.bold(ctx, 12, allReady ? Color.parseColor("#34D399") : Color.parseColor("#38BDF8"));
        badge.setText(allReady
                ? (turkish ? "✓ KURULUM VE ANAHTARLAR TAMAMLANDI (3/3 HAZIR)" : "✓ SETUP & KEYS COMPLETE (3/3 READY)")
                : (turkish ? ("ℹ️ KURULUM VE ANAHTARLAR (" + readyCount + "/3)")
                           : ("ℹ️ SETUP & KEYS (" + readyCount + "/3)")));
        titleCol.addView(badge);

        TextView title = UiKit.bold(ctx, 25, UiKit.INK);
        title.setText(turkish
                ? "TMDB Anahtarı, Yapay Zekâ API Anahtarı ve Hitap İsmi"
                : "TMDB Key, AI API Key & Viewer Name");
        titleCol.addView(title);
        head.addView(titleCol);
        root.addView(head);

        // System Notice Banner (Explains keys are optional but omitting may limit features)
        FrameLayout warnCard = new FrameLayout(ctx);
        android.graphics.drawable.GradientDrawable warnBg = new android.graphics.drawable.GradientDrawable();
        warnBg.setCornerRadius(UiKit.pxf(16));
        warnBg.setColor(allReady ? Color.argb(45, 16, 185, 129) : Color.argb(45, 56, 189, 248));
        warnBg.setStroke(UiKit.px(2), allReady ? Color.parseColor("#34D399") : Color.parseColor("#38BDF8"));
        warnCard.setBackground(warnBg);
        warnCard.setPadding(UiKit.px(18), UiKit.px(10), UiKit.px(18), UiKit.px(10));

        TextView warnTv = UiKit.label(ctx, 14.5f, UiKit.INK);
        warnTv.setLineSpacing(UiKit.pxf(3.5f), 1.12f);
        warnTv.setText(allReady
                ? (turkish
                    ? "✓ Harika! Kullanıcı adınız (" + viewerName + "), TMDB anahtarınız ve Yapay Zekâ API anahtarınız eksiksiz tanımlandı. Aşağıdaki butonla CineTV'yi başlatabilirsiniz."
                    : "✓ Great! Your name (" + viewerName + "), TMDB key, and AI API key are all set. Press the button below to launch CineTV.")
                : (turkish
                    ? "ℹ️ BİLGİLENDİRME: API anahtarları zorunlu değildir. Ancak anahtarlar girilmezse; afişler, fragmanlar, yapay zekâ vitrin önerileri, Gamze sesli asistan ve CineSUB kısıtlı veya hatalı çalışabilir. İsterseniz sağdaki QR kodları okutarak ücretsiz anahtarlarınızı alabilir ya da anahtarsız doğrudan devam edebilirsiniz."
                    : "ℹ️ NOTE: API keys are optional. However, if not provided; posters, trailers, AI shelves, Gamze voice assistant, and CineSUB may function with limitations or errors. You can scan the QR codes on the right to get your free keys, or continue directly without keys."));
        warnCard.addView(warnTv);
        LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        wlp.topMargin = UiKit.px(8);
        wlp.bottomMargin = UiKit.px(12);
        root.addView(warnCard, wlp);

        // Two-Column Body: Left = 3 Mandatory Inputs + Action Button, Right = 3 QR Code Cards
        final LinearLayout twoCols = new LinearLayout(ctx);
        twoCols.setOrientation(LinearLayout.HORIZONTAL);
        twoCols.setClipChildren(false);
        root.addView(twoCols);

        final LinearLayout leftCol = new LinearLayout(ctx);
        leftCol.setOrientation(LinearLayout.VERTICAL);
        leftCol.setClipChildren(false);
        leftCol.setClipToPadding(false);
        LinearLayout.LayoutParams leftLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.05f);
        twoCols.addView(leftCol, leftLp);

        final LinearLayout rightCol = new LinearLayout(ctx);
        rightCol.setOrientation(LinearLayout.VERTICAL);
        rightCol.setClipChildren(false);
        rightCol.setClipToPadding(false);
        LinearLayout.LayoutParams rightLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.15f);
        rightLp.leftMargin = UiKit.px(22);
        twoCols.addView(rightCol, rightLp);

        final Runnable refreshSelf = () -> host.replace(() -> buildRequiredSetupModal(ctx, host, onComplete));

        // 1. User Name (TTS Addressing)
        View nameTile = Controls.tile(ctx,
                turkish ? "1. Kullanıcı Adınız (TTS Hitap İsmi — İsteğe Bağlı)" : "1. Your Name (TTS Addressing — Optional)",
                hasName ? (turkish ? ("✓ Hazır: \"" + viewerName + "\" · Gamze size bu isimle hitap edecek")
                                   : ("✓ Ready: \"" + viewerName + "\" · Gamze will address you by this name"))
                        : (turkish ? "Dokunup Gamze'nin size hitap edeceği ismi belirleyin"
                                   : "Tap to set the name Gamze will address you with"),
                hasName,
                v -> host.push(() -> buildRequiredNameInput(ctx, host, refreshSelf)));
        leftCol.addView(nameTile);

        // 2. TMDB Key
        View tmdbTile = Controls.tile(ctx,
                turkish ? "2. TMDB API Anahtarı (Afiş, Fragman & Detaylar)" : "2. TMDB API Key (Posters, Trailers & Details)",
                hasTmdb ? (turkish ? "✓ Hazır ve Aktif · 3B DVD afişleri, özetler ve fragmanlar devrede"
                                   : "✓ Ready & Active · 3D DVD posters, synopses & trailers enabled")
                        : (turkish ? "Sağdaki 1. QR kodu okutup ücretsiz TMDB anahtarınızı girin"
                                   : "Scan QR #1 on the right and enter your free TMDB key"),
                hasTmdb,
                v -> host.push(() -> buildSecretInput(ctx, host, SecretStore.TMDB_KEY, R.string.tmdb_key, R.string.tmdb_key_hint, refreshSelf)));
        leftCol.addView(tmdbTile);

        // 3. AI Key
        View aiTile = Controls.tile(ctx,
                turkish ? "3. Yapay Zekâ API Anahtarı (CineSUB & Gamze)" : "3. AI API Key (CineSUB & Gamze)",
                hasAi ? (turkish ? ("✓ Hazır ve Aktif (" + (provider != null ? provider : "Aktif") + ") · Yapay zekâ ve CineSUB devrede")
                                 : ("✓ Ready & Active (" + (provider != null ? provider : "Active") + ")"))
                      : (turkish ? "Sağdaki 2. QR kodu okutup ücretsiz API anahtarınızı girin"
                                 : "Scan QR #2 on the right and enter your free API key"),
                hasAi,
                v -> host.push(() -> buildSecretInput(ctx, host, SecretStore.AI_KEY, R.string.ai_key, R.string.ai_key_hint, refreshSelf)));
        leftCol.addView(aiTile);

        // Primary Action Button + Optional Full Wizard Button
        LinearLayout actionRow = new LinearLayout(ctx);
        actionRow.setOrientation(LinearLayout.HORIZONTAL);
        actionRow.setPadding(0, UiKit.px(12), 0, 0);

        final TextView primaryBtn = Controls.button(ctx,
                allReady ? (turkish ? "✓ Kaydet ve CineTV'yi Başlat" : "✓ Save & Launch CineTV")
                         : (turkish ? "CineTV'yi Başlat (Anahtarsız Devam Et)" : "Launch CineTV (Continue Without Keys)"),
                v -> {
                    Prefs.get(ctx).edit().putBoolean("wizard_done", true).putBoolean(Prefs.FIRST_SETUP_DONE, true).apply();
                    new Thread(() -> {
                        NuvioSetup.deployConfigs(ctx);
                        MemoryOptimizer.applyTvOptimizations(ctx);
                    }, "cinetv-req-complete").start();
                    host.forceClose();
                    try {
                        if (hasName) {
                            com.cinetv.launcher.ai.EmaLightningTts.speak(ctx, turkish
                                    ? ("Teşekkürler " + viewerName + ". CineTV'ye hoş geldin!")
                                    : ("Thank you " + viewerName + ". Welcome to CineTV!"));
                        }
                    } catch (Throwable ignored) {}
                    if (onComplete != null) onComplete.run();
                });
        actionRow.addView(primaryBtn);

        View spBtn = new View(ctx);
        actionRow.addView(spBtn, new LinearLayout.LayoutParams(UiKit.px(14), 1));

        TextView wizBtn = Controls.button(ctx,
                turkish ? "Gelişmiş Kurulum Sihirbazı" : "Advanced Setup Wizard",
                v -> host.push(() -> buildWizard(ctx, host)));
        actionRow.addView(wizBtn);
        leftCol.addView(actionRow);

        // Right Column: 3 QR Codes Side-by-Side + Step-by-Step Guide
        FrameLayout qrPanel = new FrameLayout(ctx);
        qrPanel.setBackground(Glass.panel(qrPanel, 20));
        qrPanel.setPadding(UiKit.px(16), UiKit.px(12), UiKit.px(16), UiKit.px(12));

        LinearLayout qrCol = new LinearLayout(ctx);
        qrCol.setOrientation(LinearLayout.VERTICAL);

        TextView qrHead = UiKit.bold(ctx, 15, Color.parseColor("#38BDF8"));
        qrHead.setText(turkish
                ? "QR KODLAR İLE ÜCRETSİZ ANAHTAR ALIN & TELEFONDAN YAPIŞTIRIN"
                : "GET FREE KEYS & PASTE VIA PHONE QR CODES");
        qrCol.addView(qrHead);

        TextView qrSub = UiKit.label(ctx, 13.5f, UiKit.INK_DIM);
        qrSub.setLineSpacing(UiKit.pxf(3f), 1.12f);
        qrSub.setPadding(0, UiKit.px(4), 0, UiKit.px(10));
        qrSub.setText(turkish
                ? "1. TMDB ve Yapay Zekâ QR kodlarını telefonunuzla okutup ücretsiz anahtarlarınızı kopyalayın.\n"
                + "2. Sol listeden ilgili satıra tıklayıp 3. QR kod (Telefon Kumandası) ile telefonunuzdan TV'ye doğrudan yapıştırın."
                : "1. Scan the TMDB and AI QR codes with your phone to copy your free keys.\n"
                + "2. Click a row on the left and use QR #3 (Phone Remote) to paste directly from your phone into the TV.");
        qrCol.addView(qrSub);

        LinearLayout qrRow = new LinearLayout(ctx);
        qrRow.setOrientation(LinearLayout.HORIZONTAL);
        qrRow.setGravity(Gravity.CENTER_HORIZONTAL);

        qrRow.addView(followCode(ctx,
                "https://www.themoviedb.org/settings/api",
                turkish ? "1. TMDB Anahtarı Al" : "1. Get TMDB Key",
                "themoviedb.org/settings/api",
                122, 0));

        qrRow.addView(followCode(ctx,
                "https://aistudio.google.com/apikey",
                turkish ? "2. Yapay Zekâ Anahtarı Al" : "2. Get AI Key",
                "aistudio.google.com/apikey",
                122, 12));

        qrRow.addView(followCode(ctx,
                com.cinetv.launcher.remote.RelayHost.pairingUrl(ctx, "keys"),
                turkish ? "3. Telefondan Yapıştır" : "3. Paste from Phone",
                turkish ? "Telefon Kumandası QR" : "Phone Remote QR",
                122, 12));

        qrCol.addView(qrRow);
        qrPanel.addView(qrCol);
        rightCol.addView(qrPanel);

        root.post(() -> {
            if (!hasName) nameTile.requestFocus();
            else if (!hasTmdb) tmdbTile.requestFocus();
            else if (!hasAi) aiTile.requestFocus();
            else primaryBtn.requestFocus();
        });
        return scroll;
    }

    // ---- In-App Setup Wizard: ensures standalone installs are 100% self-sufficient --------------------

    public static void wizard(final Context ctx, final ModalHost host) {
        if (!Prefs.get(ctx).contains("nuvio_choice_made") && !AppLauncher.isLaunchable(ctx.getPackageManager(), AppLauncher.NUVIO)) {
            host.push(() -> buildNuvioPrompt(ctx, host));
        } else {
            host.push(() -> buildWizard(ctx, host));
        }
    }

    private static View buildNuvioPrompt(final Context ctx, final ModalHost host) {
        final LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setClipChildren(false);

        final boolean turkish = "tr".equals(Locale.getDefault().getLanguage());
        LinearLayout head = new LinearLayout(ctx);
        head.setGravity(Gravity.CENTER_VERTICAL);
        ImageView logo = new ImageView(ctx);
        logo.setImageBitmap(Brand.mark(ctx));
        head.addView(logo, new LinearLayout.LayoutParams(UiKit.px(44), UiKit.px(44)));
        TextView title = UiKit.bold(ctx, 30, UiKit.INK);
        title.setText(turkish ? "Nuvio Medya Merkezi Kurulsun mu?" : "Install Nuvio Media Center?");
        title.setPadding(UiKit.px(16), 0, 0, 0);
        head.addView(title);
        root.addView(head);

        TextView subtitle = UiKit.label(ctx, 18, UiKit.INK_DIM);
        subtitle.setText(turkish
                ? "CineTV film ve dizi kütüphanesini izleyebilmeniz için Nuvio Medya Merkezi ve Türkçe altyazı eklentileri (Netflix, TR Altyazı, Stremio) arka planda kurulsun mu?"
                : "Would you like CineTV to automatically install Nuvio and streaming addons in the background?");
        subtitle.setPadding(0, UiKit.px(14), 0, UiKit.px(24));
        root.addView(subtitle);

        LinearLayout buttons = new LinearLayout(ctx);
        buttons.setOrientation(LinearLayout.HORIZONTAL);

        buttons.addView(Controls.button(ctx, turkish ? "Evet, Kurulsun (Önerilen)" : "Yes, Install (Recommended)", v -> {
            Prefs.get(ctx).edit().putBoolean("nuvio_choice_made", true).putBoolean("nuvio_install_allowed", true).apply();
            UiKit.toast(ctx, turkish ? "Nuvio ve Türkçe eklentiler kuruluyor..." : "Installing Nuvio & addons...");
            new Thread(() -> {
                NuvioSetup.installNuvio(ctx, true);
                NuvioSetup.installPlayer(ctx, true);
            }, "cinetv-nuvio-bg").start();
            host.replace(() -> buildWizard(ctx, host));
        }));

        View space = new View(ctx);
        buttons.addView(space, new LinearLayout.LayoutParams(UiKit.px(20), 1));

        buttons.addView(Controls.button(ctx, turkish ? "Hayır, Şimdilik Geç" : "Skip for Now", v -> {
            Prefs.get(ctx).edit().putBoolean("nuvio_choice_made", true).putBoolean("nuvio_install_allowed", false).apply();
            host.replace(() -> buildWizard(ctx, host));
        }));

        root.addView(buttons);
        root.post(() -> {
            if (buttons.getChildCount() > 0) buttons.getChildAt(0).requestFocus();
        });
        return root;
    }

    public static View buildWizard(final Context ctx, final ModalHost host) {
        final ScrollView scroll = new ScrollView(ctx);
        scroll.setVerticalScrollBarEnabled(false);
        final LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setClipChildren(false);
        root.setPadding(UiKit.px(12), UiKit.px(8), UiKit.px(12), UiKit.px(12));
        scroll.addView(root);

        final boolean turkish = "tr".equals(Locale.getDefault().getLanguage());
        LinearLayout head = new LinearLayout(ctx);
        head.setGravity(Gravity.CENTER_VERTICAL);
        ImageView logo = new ImageView(ctx);
        logo.setImageBitmap(Brand.mark(ctx));
        head.addView(logo, new LinearLayout.LayoutParams(UiKit.px(44), UiKit.px(44)));
        TextView title = UiKit.bold(ctx, 28, UiKit.INK);
        title.setText(turkish ? "CineTV Kurulum Sihirbazı" : "CineTV Setup Wizard");
        title.setPadding(UiKit.px(16), 0, 0, 0);
        head.addView(title);
        root.addView(head);

        TextView subtitle = UiKit.label(ctx, 17, UiKit.INK_DIM);
        subtitle.setText(turkish
                ? "Sol sütundan sistem/medya bileşenlerini, sağ sütundan ise zorunlu Kullanıcı Adı (TTS), TMDB ve Yapay Zekâ anahtarlarınızı QR kodlarla kolayca yapılandırabilirsiniz:"
                : "Configure system & media components on the left, and set your required Name (TTS), TMDB & AI keys with QR codes on the right:");
        subtitle.setPadding(0, UiKit.px(8), 0, UiKit.px(14));
        root.addView(subtitle);

        final LinearLayout twoCols = new LinearLayout(ctx);
        twoCols.setOrientation(LinearLayout.HORIZONTAL);
        twoCols.setClipChildren(false);
        root.addView(twoCols);

        final LinearLayout list = new LinearLayout(ctx);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setClipChildren(false);
        list.setClipToPadding(false);
        LinearLayout.LayoutParams leftLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        twoCols.addView(list, leftLp);

        final LinearLayout rightCol = new LinearLayout(ctx);
        rightCol.setOrientation(LinearLayout.VERTICAL);
        rightCol.setClipChildren(false);
        rightCol.setClipToPadding(false);
        LinearLayout.LayoutParams rightLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        rightLp.leftMargin = UiKit.px(24);
        twoCols.addView(rightCol, rightLp);

        // 1. Home Launcher
        boolean isHome = HomeGuard.isDefault(ctx);
        list.addView(Controls.tile(ctx,
                turkish ? "1. Varsayılan Ana Ekran (Home Launcher)" : "1. Default Home Launcher",
                isHome ? (turkish ? "CineTV varsayılan ana ekran olarak devrede" : "CineTV is default home")
                       : (turkish ? "Kumanda Home tuşu için dokunun (Her zaman seçin)" : "Tap to set as default launcher (choose Always)"),
                isHome, v -> {
                    HomeGuard.promptHomeChooser(ctx);
                    v.postDelayed(() -> host.replace(() -> buildWizard(ctx, host)), 1500);
                }));

        // 2. Nuvio Media Center
        final boolean nuvioOk = AppLauncher.isLaunchable(ctx.getPackageManager(), AppLauncher.NUVIO);
        list.addView(Controls.tile(ctx,
                turkish ? "2. Nuvio Medya Merkezi & Türkçe Eklentiler" : "2. Nuvio Media Center & Addons",
                nuvioOk ? (turkish ? "Yüklü ve hazır (filmler, diziler, Türkçe eklentiler)" : "Installed and ready")
                        : (turkish ? "Yüklü değil (dokunarak arka planda indirin ve kurun)" : "Not installed (tap to download & install)"),
                nuvioOk, v -> {
                    if (nuvioOk) {
                        UiKit.toast(ctx, turkish ? "Nuvio eklentileri ve profilleri eşitleniyor..." : "Syncing Nuvio addons & configs...");
                        NuvioSetup.syncAddonsAndConfigs(ctx, true);
                    } else {
                        UiKit.toast(ctx, turkish ? "Nuvio ve eklentileri indiriliyor..." : "Installing Nuvio and addons...");
                        new Thread(() -> {
                            NuvioSetup.installNuvio(ctx, true);
                            v.post(() -> host.replace(() -> buildWizard(ctx, host)));
                        }, "cinetv-wiz-nuvio").start();
                    }
                }));

        // 3. Video Player
        final boolean playerOk = NuvioSetup.hasPlayer(ctx);
        list.addView(Controls.tile(ctx,
                turkish ? "3. Video Oynatıcı (Stream Player)" : "3. Video Stream Player",
                playerOk ? (turkish ? "Yayın oynatıcı mevcut ve hazır" : "Video player ready")
                         : (turkish ? "Nova Player yüklemek için dokunun (telefondan aktarım için)" : "Tap to install Nova Player"),
                playerOk, v -> {
                    if (!playerOk) {
                        UiKit.toast(ctx, turkish ? "Nova Player indiriliyor..." : "Downloading Nova Player...");
                        new Thread(() -> {
                            NuvioSetup.installPlayer(ctx, true);
                            v.post(() -> host.replace(() -> buildWizard(ctx, host)));
                        }, "cinetv-wiz-player").start();
                    }
                }));

        // 4. Remote Keys & System Integration
        list.addView(Controls.tile(ctx,
                turkish ? "4. Kumanda Tuşları & Sistem Uyumu" : "4. Remote Keys & System Integration",
                turkish ? "Doğrudan yerel kumanda kontrolü hazır (Erişilebilirlik zorunlu değil)" : "Native remote key navigation ready (Accessibility optional)",
                true, v -> {
                    com.cinetv.launcher.HomeGuard.ensureDefault(ctx);
                    HomeGuard.openAccessibilitySettings(ctx);
                    v.postDelayed(() -> host.replace(() -> buildWizard(ctx, host)), 2000);
                }));

        // 5. Background, Torrent & TV optimization (live OS-verified)
        MemoryOptimizer.LiveOptimizationAudit optAudit = MemoryOptimizer.auditLiveOptimizations(ctx);
        boolean optOk = optAudit.isVerifiedActive();
        list.addView(Controls.tile(ctx,
                turkish ? "5. Bellek, Torrent & Ağ Optimizasyonu" : "5. Memory, Torrent & Network Optimization",
                optOk ? (turkish ? (optAudit.verifiedChecks + "/" + optAudit.totalChecks + " sistem ayarı doğrulandı · Torrent TCP & Doze koruması aktif")
                                 : (optAudit.verifiedChecks + "/" + optAudit.totalChecks + " OS settings verified · Torrent TCP & Doze guard active"))
                      : (turkish ? ("Şu an " + optAudit.verifiedChecks + "/" + optAudit.totalChecks + " aktif · Uygulayıp doğrulamak için dokunun")
                                 : ("Currently " + optAudit.verifiedChecks + "/" + optAudit.totalChecks + " active · Tap to apply & verify")),
                optOk, v -> {
                    UiKit.toast(ctx, turkish ? "TV ve Torrent optimizasyonları uygulanıyor..." : "Applying TV & Torrent optimizations...");
                    new Thread(() -> {
                        MemoryOptimizer.applyTvOptimizations(ctx);
                        MemoryOptimizer.LiveOptimizationAudit after = MemoryOptimizer.auditLiveOptimizations(ctx);
                        v.post(() -> {
                            UiKit.toast(ctx, turkish
                                    ? ("Doğrulanan optimizasyon: " + after.verifiedChecks + "/" + after.totalChecks + " aktif")
                                    : ("Verified optimizations: " + after.verifiedChecks + "/" + after.totalChecks + " active"));
                            host.replace(() -> buildWizard(ctx, host));
                        });
                    }, "cinetv-wiz-opt").start();
                }));

        // Right Column: Mandatory Name, AI Key, TMDB Key & QR Codes
        String viewerName = com.cinetv.launcher.ai.GamzeMemory.name(ctx);
        boolean hasName = com.cinetv.launcher.ai.GamzeMemory.isValidViewerName(viewerName);
        rightCol.addView(Controls.tile(ctx,
                turkish ? "6. Kullanıcı Adınız (Gamze TTS Hitap İsmi — Zorunlu)" : "6. Your Name (Gamze TTS — Required)",
                hasName ? (turkish ? ("Aktif: \"" + viewerName + "\" · Değiştirmek için dokunun") : ("Active: \"" + viewerName + "\""))
                        : (turkish ? "Zorunlu · Gamze'nin size hitap edeceği ismi girmek için dokunun" : "Required · Tap to enter your name for TTS"),
                hasName, v -> host.push(() -> buildRequiredNameInput(ctx, host, () -> host.replace(() -> buildWizard(ctx, host))))));

        // 7. AI Key
        String provider = LlmClient.providerName(ctx);
        boolean hasAi = SecretStore.has(ctx, SecretStore.AI_KEY) || provider != null;
        rightCol.addView(Controls.tile(ctx,
                turkish ? "7. Yapay Zekâ API Anahtarı (%100 Ücretsiz — Zorunlu)" : "7. AI API Key (100% Free — Required)",
                hasAi ? (turkish ? "Aktif (" + (provider != null ? provider : "Yapay Zekâ") + ") · Değiştirmek için dokunun" : "Active (" + provider + ")")
                      : (turkish ? "aistudio.google.com/apikey · QR kodlu rehber ve anahtar girişi için dokunun" : "Tap for QR guide & key input (aistudio.google.com)"),
                hasAi, v -> host.push(() -> buildSecretInput(ctx, host, SecretStore.AI_KEY, R.string.ai_key, R.string.ai_key_hint,
                        () -> host.replace(() -> buildWizard(ctx, host))))));

        // 8. TMDB Key
        boolean hasTmdb = MovieCatalog.hasTmdb(ctx);
        rightCol.addView(Controls.tile(ctx,
                turkish ? "8. TMDB Film, Afiş & Fragman Anahtarı (%100 Ücretsiz — Zorunlu)" : "8. TMDB Poster & Trailer Key (100% Free — Required)",
                hasTmdb ? (turkish ? "Aktif (Yüksek çözünürlüklü afiş, özet ve fragmanlar devrede)" : "Active (Posters, synopses & trailers enabled)")
                        : (turkish ? "themoviedb.org/settings/api · QR kodlu rehber ve anahtar girişi için dokunun" : "Tap for QR guide & key input (themoviedb.org)"),
                hasTmdb, v -> host.push(() -> buildSecretInput(ctx, host, SecretStore.TMDB_KEY, R.string.tmdb_key, R.string.tmdb_key_hint,
                        () -> host.replace(() -> buildWizard(ctx, host))))));

        // 9. Unified Picture, Sound, DNS & Benchmark (TV Denetçisi)
        boolean avDone = Prefs.get(ctx).getBoolean(Prefs.FIRST_SETUP_DONE, false);
        rightCol.addView(Controls.tile(ctx,
                turkish ? "9. Görüntü, Ses, DNS & Ağ Optimizasyonu (TV Denetçisi)" : "9. Picture, Sound, DNS & Network Optimization",
                turkish ? "TV Denetçisi verileriyle panel, HDR, ses, DNS ve Nuvio akış kalitesini eşitle"
                        : "Sync panel, HDR, audio, DNS & Nuvio stream profile from TV Inspector",
                avDone, v -> setup(ctx, host, true)));

        // Compact QR row for instant key acquisition
        LinearLayout qrRow = new LinearLayout(ctx);
        qrRow.setOrientation(LinearLayout.HORIZONTAL);
        qrRow.setPadding(0, UiKit.px(8), 0, 0);
        qrRow.addView(followCode(ctx, "https://www.themoviedb.org/settings/api", "TMDB API QR", "themoviedb.org", 96, 0));
        qrRow.addView(followCode(ctx, "https://aistudio.google.com/apikey", "Yapay Zekâ QR", "aistudio.google.com", 96, 12));
        qrRow.addView(followCode(ctx, com.cinetv.launcher.remote.RelayHost.pairingUrl(ctx, "keys"),
                turkish ? "Telefondan Gir" : "Phone Input", "CineTV Remote", 96, 12));
        rightCol.addView(qrRow);

        // Footer buttons: Otomatik Tamamla & Geri Dön
        LinearLayout buttons = new LinearLayout(ctx);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        buttons.setPadding(0, UiKit.px(14), 0, 0);

        buttons.addView(Controls.button(ctx, turkish ? "Otomatik Tamamla" : "Auto-Setup All", v -> {
            UiKit.toast(ctx, turkish ? "Kurulum ve optimizasyonlar başlatılıyor..." : "Completing setup...");
            new Thread(() -> {
                if (!HomeGuard.isDefault(ctx)) {
                    v.post(() -> HomeGuard.promptHomeChooser(ctx));
                }
                if (Prefs.get(ctx).getBoolean("nuvio_install_allowed", true)) {
                    NuvioSetup.installNuvio(ctx, true);
                    NuvioSetup.installPlayer(ctx, true);
                }
                MemoryOptimizer.applyTvOptimizations(ctx);
                com.cinetv.launcher.device.AvOptimizer.optimize(ctx);
                NuvioSetup.deployConfigs(ctx);
                Prefs.get(ctx).edit().putBoolean("wizard_done", true).putBoolean(Prefs.FIRST_SETUP_DONE, true).apply();
                v.post(() -> {
                    UiKit.toast(ctx, turkish ? "Tüm bileşenler ve TV Denetçisi optimizasyonları başarıyla uygulandı!" : "All components & optimizations successfully applied!");
                    host.replace(() -> buildWizard(ctx, host));
                });
            }, "cinetv-wiz-auto").start();
        }));

        View space = new View(ctx);
        buttons.addView(space, new LinearLayout.LayoutParams(UiKit.px(20), 1));

        buttons.addView(Controls.button(ctx, turkish ? "Kaydet ve Bitir" : "Save & Finish", v -> {
            Prefs.get(ctx).edit().putBoolean("wizard_done", true).putBoolean(Prefs.FIRST_SETUP_DONE, true).apply();
            host.back();
            if (ctx instanceof com.cinetv.launcher.MainActivity) {
                ((com.cinetv.launcher.MainActivity) ctx).onWizardFinished();
            }
        }));

        root.addView(buttons);
        root.post(() -> {
            if (list.getChildCount() > 0) list.getChildAt(0).requestFocus();
        });
        return scroll;
    }

    // ---- TV Inspector (Hardware, Display, Decoders & Remote Key Inspector) -------------------------

    private static View buildTvInspector(final Context ctx, final ModalHost host) {
        final ScrollView scroll = new ScrollView(ctx);
        scroll.setVerticalScrollBarEnabled(false);
        final LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(UiKit.px(28), UiKit.px(20), UiKit.px(28), UiKit.px(24));
        int modalW = Math.round(ctx.getResources().getDisplayMetrics().widthPixels * 0.82f);
        scroll.addView(root, new ViewGroup.LayoutParams(modalW, ViewGroup.LayoutParams.WRAP_CONTENT));

        boolean tr = "tr".equals(Locale.getDefault().getLanguage());
        TextView title = UiKit.bold(ctx, 32, UiKit.INK);
        title.setText(tr ? "TV Denetçisi · Donanım & Panel Teşhisi" : "TV Inspector · Hardware & Panel Diagnostics");
        root.addView(title);

        TextView intro = UiKit.label(ctx, 18, UiKit.INK_DIM);
        intro.setText(tr ? "Gelişmiş donanım ve panel standardında ekran, çözücü yetenekleri, bellek ve canlı kumanda dedektörü"
                         : "Advanced hardware and panel display, decoders, memory & remote key diagnostics");
        intro.setPadding(0, UiKit.px(6), 0, UiKit.px(18));
        root.addView(intro);

        // Responsive 2-Column Balanced Dashboard
        LinearLayout twoCols = new LinearLayout(ctx);
        twoCols.setOrientation(LinearLayout.HORIZONTAL);
        twoCols.setClipChildren(false);
        twoCols.setClipToPadding(false);

        LinearLayout col1 = new LinearLayout(ctx);
        col1.setOrientation(LinearLayout.VERTICAL);

        LinearLayout col2 = new LinearLayout(ctx);
        col2.setOrientation(LinearLayout.VERTICAL);

        // 1. Ekran & Panel
        col1.addView(inspectorHeader(ctx, tr ? "Ekran & Panel Yetenekleri" : "Display & Panel"));
        WindowManager wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
        Display d = wm != null ? wm.getDefaultDisplay() : null;
        StringBuilder dispSb = new StringBuilder();
        final com.cinetv.launcher.device.AvOptimizer.Report av = com.cinetv.launcher.device.AvOptimizer.detect(ctx);
        int pw = av.panelWidth > 0 ? av.panelWidth : av.uiWidth, ph = av.panelHeight > 0 ? av.panelHeight : av.uiHeight;
        dispSb.append(tr ? "Panel Çözünürlüğü: " : "Panel Resolution: ").append(pw).append(" × ").append(ph).append(" (").append(av.panelClass()).append(")");
        if (av.uiWidth > 0 && (av.uiWidth != pw || av.uiHeight != ph)) {
            dispSb.append(tr ? "\nArayüz Katmanı: " : "\nUI Plane: ").append(av.uiWidth).append(" × ").append(av.uiHeight)
                    .append(tr ? " (video 4K panele doğrudan gider)" : " (video goes straight to the 4K panel)");
        }
        dispSb.append(tr ? "\nYenileme Hızı: " : "\nRefresh Rate: ").append(String.format(Locale.US, "%.0f Hz", av.maxRefresh));
        List<String> hdrs = new ArrayList<>();
        if (av.dolbyVision) hdrs.add("Dolby Vision");
        if (av.hdr10) hdrs.add("HDR10");
        if (av.hdr10Plus) hdrs.add("HDR10+");
        if (av.hlg) hdrs.add("HLG");
        if (!hdrs.isEmpty()) {
            dispSb.append(tr ? "\nHDR Formatları: " : "\nHDR Formats: ").append(android.text.TextUtils.join(", ", hdrs));
            if (av.peakNits > 0) dispSb.append(String.format(Locale.US, " · ~%.0f nit", av.peakNits));
        } else {
            dispSb.append(tr ? "\nHDR Desteği: Desteklenmiyor (SDR panel)" : "\nHDR Support: Unsupported (SDR panel)");
        }
        dispSb.append(tr ? "\nGeniş Renk Gamı (BT.2020): " : "\nWide Color Gamut (BT.2020): ")
                .append(av.wideGamut ? (tr ? "Destekleniyor" : "Supported") : (tr ? "Desteklenmiyor" : "Unsupported"));
        dispSb.append(tr ? "\nHDMI Ses: " : "\nHDMI Audio: ")
                .append(av.hdmiAudio ? (av.earc ? "eARC " : "ARC ") + (tr ? "Destekleniyor" : "Supported") : (tr ? "Desteklenmiyor (TV hoparlörü)" : "Unsupported (TV speakers)"));
        col1.addView(inspectorCard(ctx, dispSb.toString()));

        // 2. Bellek & Depolama
        col1.addView(inspectorHeader(ctx, tr ? "Bellek & Depolama" : "Memory & Storage"));
        ActivityManager am = (ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
        ActivityManager.MemoryInfo mem = new ActivityManager.MemoryInfo();
        if (am != null) am.getMemoryInfo(mem);
        StringBuilder memSb = new StringBuilder();
        long totalMb = mem.totalMem / (1024 * 1024);
        long availMb = mem.availMem / (1024 * 1024);
        memSb.append(tr ? "Toplam RAM: " : "Total RAM: ").append(totalMb).append(" MB");
        memSb.append(tr ? "\nKullanılabilir RAM: " : "\nAvailable RAM: ").append(availMb).append(" MB");
        memSb.append(tr ? "\nDüşük Bellek Cihazı: " : "\nLow RAM Device: ").append(am != null && am.isLowRamDevice() ? (tr ? "Evet" : "Yes") : (tr ? "Hayır" : "No"));
        memSb.append(tr ? "\nSıkıştırılmış bellek (root gerektirmez): " : "\nCompressed memory (no root needed): ").append(MemoryOptimizer.getZramInfo(ctx));
        File dataDir = Environment.getDataDirectory();
        long freeGb = dataDir.getFreeSpace() / (1024 * 1024 * 1024);
        long totalGb = dataDir.getTotalSpace() / (1024 * 1024 * 1024);
        memSb.append(tr ? "\nDahili Depolama: " : "\nInternal Storage: ").append(freeGb).append(" GB ").append(tr ? "boş / " : "free / ").append(totalGb).append(" GB");
        col1.addView(inspectorCard(ctx, memSb.toString()));

        // 3. Sistem & Anakart
        col1.addView(inspectorHeader(ctx, tr ? "Sistem & Anakart" : "System & Board"));
        StringBuilder sysSb = new StringBuilder();
        sysSb.append(tr ? "Cihaz: " : "Device: ").append(Build.MANUFACTURER).append(" ").append(Build.MODEL);
        sysSb.append(tr ? "\nAnakart: " : "\nBoard: ").append(Build.BOARD).append(" (").append(Build.HARDWARE).append(")");
        sysSb.append(tr ? "\nYonga / Profil: " : "\nSoC / Profile: ").append(av.socFamily.toUpperCase(Locale.US))
                .append(" · ").append(PerformanceProfile.boardProfile(ctx));
        sysSb.append(tr ? "\nAndroid TV: " : "\nAndroid TV: ").append("Android ").append(Build.VERSION.RELEASE).append(" (API ").append(Build.VERSION.SDK_INT).append(")");
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            sysSb.append(tr ? "\nGüvenlik Yaması: " : "\nSecurity Patch: ").append(Build.VERSION.SECURITY_PATCH);
        }
        sysSb.append(tr ? "\nİşlemci Mimarisi: " : "\nCPU ABI: ").append(Build.SUPPORTED_ABIS.length > 0 ? Build.SUPPORTED_ABIS[0] : "bilinmiyor");
        sysSb.append(tr ? "\nAğ Bağlantısı: " : "\nNetwork Link: ")
                .append(com.cinetv.launcher.device.NetworkOptimizer.inspect(ctx).summary(tr));
        col1.addView(inspectorCard(ctx, sysSb.toString()));

        // 4. Medya Çözücüler (Video & Audio Decoders)
        col2.addView(inspectorHeader(ctx, tr ? "Donanımsal Medya Çözücüler" : "Hardware Media Decoders"));
        String[][] probeCodecs = {
                {"video/av01", "AV1 (AOMedia)"},
                {"video/hevc", "HEVC / H.265 (4K/8K HDR)"},
                {"video/x-vnd.on2.vp9", "VP9 (YouTube 4K)"},
                {"video/avc", "AVC / H.264"},
                {"video/dolby-vision", "Dolby Vision Video"},
                {"audio/eac3-joc", "Dolby Atmos (E-AC3 JOC)"},
                {"audio/eac3", "Dolby Digital Plus (E-AC3)"},
                {"audio/ac3", "Dolby Digital (AC-3)"},
                {"audio/vnd.dts", "DTS Audio"},
                {"audio/vnd.dts.hd", "DTS-HD Master Audio"},
                {"audio/true-hd", "Dolby TrueHD"}
        };
        StringBuilder codecSb = new StringBuilder();
        try {
            MediaCodecList mcl = new MediaCodecList(MediaCodecList.ALL_CODECS);
            MediaCodecInfo[] infos = mcl.getCodecInfos();
            for (String[] pair : probeCodecs) {
                boolean supported = false;
                boolean isVideo = pair[0].startsWith("video/");
                for (MediaCodecInfo info : infos) {
                    if (info.isEncoder()) continue;
                    if (isVideo && !com.cinetv.launcher.device.AvOptimizer.isHardwareDecoder(info)) continue;
                    for (String type : info.getSupportedTypes()) {
                        if (type.equalsIgnoreCase(pair[0])) {
                            supported = true;
                            break;
                        }
                    }
                    if (supported) break;
                }
                codecSb.append(supported ? "✓ " : "✗ ").append(pair[1])
                        .append(supported ? (tr ? "  Destekleniyor\n" : "  Supported\n") : (tr ? "  Desteklenmiyor\n" : "  Unsupported\n"));
            }
        } catch (Throwable t) {
            codecSb.append(t.getMessage());
        }
        col2.addView(inspectorCard(ctx, codecSb.toString().trim()));

        // 5. Canlı Kumanda Tuş Dedektörü
        col2.addView(inspectorHeader(ctx, tr ? "Canlı Kumanda Tuş Dedektörü" : "Live Remote Key Inspector"));
        final FrameLayout keyBox = new FrameLayout(ctx);
        keyBox.setFocusable(true);
        keyBox.setClickable(true);
        final TextView keyResult = UiKit.bold(ctx, 20, Color.parseColor("#38BDF8"));
        keyResult.setText(tr ? "Kumandanızdan bir tuşa basın...\n(Tuş adı, KeyCode, ScanCode ve cihaz bilgisi anlık gösterilir)"
                             : "Press any remote button...\n(Key name, KeyCode, ScanCode and device info appear live)");
        keyResult.setLineSpacing(UiKit.pxf(6), 1.2f);
        keyResult.setPadding(UiKit.px(20), UiKit.px(16), UiKit.px(20), UiKit.px(16));
        keyBox.addView(keyResult);
        keyBox.setBackground(Glass.panel(keyBox, 20));
        keyBox.setOnKeyListener((v, keyCode, event) -> {
            if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
            String kName = KeyEvent.keyCodeToString(keyCode);
            int sc = event.getScanCode();
            String dev = event.getDevice() != null ? event.getDevice().getName() : "Remote";
            keyResult.setText(String.format(Locale.getDefault(),
                    (tr ? "Tuş: %s\nKeyCode: %d | ScanCode: %d\nCihaz: %s"
                        : "Key: %s\nKeyCode: %d | ScanCode: %d\nDevice: %s"),
                    kName, keyCode, sc, dev));
            return !HardwareKeys.isNavigation(keyCode);
        });
        col2.addView(keyBox);

        LinearLayout.LayoutParams c1lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        twoCols.addView(col1, c1lp);
        LinearLayout.LayoutParams c2lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        c2lp.leftMargin = UiKit.px(24);
        twoCols.addView(col2, c2lp);

        root.addView(twoCols);

        // Verification & Community Tested Device Feedback
        col2.addView(inspectorHeader(ctx, tr ? "Cihaz Uyumluluğu & Onay" : "Device Compatibility & Verification"));
        final TextView feedbackBtn = Controls.button(ctx, tr ? "Uyumluluk Raporu Gönder (Topluluk Listesine Ekle)" : "Submit Device Compatibility Report", v -> {
            com.cinetv.launcher.device.DeviceVerifier.submitFeedback(ctx, "Verified & Running Smoothly", new com.cinetv.launcher.device.DeviceVerifier.Callback() {
                @Override
                public void onSuccess(String msg) {
                    UiKit.toast(ctx, msg);
                    final String issueUrl = com.cinetv.launcher.device.DeviceVerifier.getVerificationIssueUrl(ctx, "Verified & Running Smoothly");
                    host.push(() -> {
                        LinearLayout box = new LinearLayout(ctx);
                        box.setGravity(Gravity.CENTER_VERTICAL);
                        box.setPadding(UiKit.px(24), UiKit.px(20), UiKit.px(24), UiKit.px(20));
                        FrameLayout qrPlate = new FrameLayout(ctx);
                        qrPlate.setBackground(new Glass(qrPlate, UiKit.pxf(24), Glass.Style.QR_PLATE));
                        int size = UiKit.px(380);
                        ImageView qr = new ImageView(ctx);
                        Bitmap code = RemotePairing.qr(issueUrl, size, Color.parseColor("#0B1220"), Color.WHITE);
                        if (code != null) qr.setImageBitmap(code);
                        qrPlate.addView(qr, new FrameLayout.LayoutParams(size, size, Gravity.CENTER));
                        qrPlate.setPadding(UiKit.px(24), UiKit.px(24), UiKit.px(24), UiKit.px(24));
                        box.addView(qrPlate);

                        LinearLayout info = new LinearLayout(ctx);
                        info.setOrientation(LinearLayout.VERTICAL);
                        info.setPadding(UiKit.px(36), 0, 0, 0);
                        TextView t = UiKit.bold(ctx, 28, UiKit.INK);
                        t.setText(tr ? "Doğrulanmış Cihaz Kaydı Hazır" : "Verified Device Profile Ready");
                        info.addView(t);
                        TextView sub = UiKit.label(ctx, 18, UiKit.INK_DIM);
                        sub.setText(tr
                                ? "Donanım raporunuz televizyona kaydedildi (/sdcard/Download/cinetv_verified_device.json).\n\nTelefonunuzla yandaki QR kodu okutarak televizyonunuzu tek dokunuşla resmi GitHub uyumluluk listesine ekleyebilirsiniz."
                                : "Hardware profile saved locally. Scan the QR code with your phone to add your TV to the official GitHub compatibility list in one tap.");
                        sub.setLineSpacing(UiKit.pxf(6), 1.15f);
                        sub.setMaxWidth(UiKit.px(620));
                        sub.setPadding(0, UiKit.px(12), 0, UiKit.px(24));
                        info.addView(sub);
                        TextView okBtn = Controls.button(ctx, tr ? "Tamam" : "Done", b -> host.back());
                        info.addView(okBtn);
                        box.addView(info);
                        box.post(okBtn::requestFocus);
                        return box;
                    });
                }
                @Override
                public void onError(String err) {
                    UiKit.toast(ctx, "Hata: " + err);
                }
            });
        });
        col2.addView(feedbackBtn);

        // Kapat Butonu
        final TextView close = Controls.button(ctx, tr ? "Kapat" : "Close", v -> host.close());
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(UiKit.px(320), ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.topMargin = UiKit.px(24);
        root.addView(close, clp);

        root.post(keyBox::requestFocus);
        return scroll;
    }

    // ---- Nuvio Addon Update Selection Window ----------------------------------------------------

    private static View buildNuvioUpdateAddons(final Context ctx, final ModalHost host) {
        final ScrollView scroll = new ScrollView(ctx);
        scroll.setVerticalScrollBarEnabled(false);
        final LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(UiKit.px(28), UiKit.px(20), UiKit.px(28), UiKit.px(20));
        scroll.addView(root);

        TextView title = UiKit.bold(ctx, 30, UiKit.INK);
        title.setText("Nuvio Eklenti ve Profil Güncellemesi");
        root.addView(title);

        TextView subtitle = UiKit.label(ctx, 18, UiKit.INK_DIM);
        subtitle.setText("CineTV güncellendi. Nuvio medya merkezinize aşağıdaki eklenti ve yapılandırmalardan hangilerinin kurulmasını istersiniz?");
        subtitle.setLineSpacing(UiKit.pxf(6), 1.15f);
        subtitle.setPadding(0, UiKit.px(12), 0, UiKit.px(20));
        subtitle.setMaxWidth(UiKit.px(980));
        root.addView(subtitle);

        final String[][] items = {
                {"Alptuğ'un Filmleri", "Alptuğ Dağ özel seçkin sinema ve dizi yayın eklentisi (AIOStreams)", NuvioSetup.ALPTUGUN_FILMLERI_MANIFEST},
                {"TR Altyazı", "Resmi Türkçe altyazı motoru (AltyaziTR, OpenSubtitles)", "tr-altyazi.altyazi.workers.dev/manifest.json"},
                {"Anthology", "Türkçe dizi, film ve canlı yayın kanalları", "falsisdev.github.io/anthology/stremio/manifest.json"},
                {"Netflix Catalog", "Popüler ve güncel streaming katalog düzeni", "7a82163c306e-stremio-netflix-catalog-addon.baby-beamup.club/bmZ4LGRucCxhdHAsaGJtLGFtcCxtYmk6OjoxNzkyODA2MTk4NzgwOjA6MDo%3D/manifest.json"},
                {"Xperience", "Gelişmiş kategori, afiş ve metadata sağlayıcısı", "xperience-app.com/manifest/3d7c0742-30bc-4285-8a05-2b9327cad6b0/eyJhbGciOiJIUzI1NiJ9.eyJwaWQiOiIzZDdjMDc0Mi0zMGJjLTQyODUtOGEwNS0yYjkzMjdjYWQ2YjAiLCJraWQiOiI1OTg2ZGMxYS00MzNhLTQ0MTQtYmU3Zi1iMzQ0M2NhZWY0NjQiLCJzY29wZSI6Im1hbmlmZXN0Iiwic3ViIjoiZjI3NmYwYjEtM2EzZC00ZGU1LTgwZDctZTljOWE3ZWE4YTFhIiwiaWF0IjowfQ.3KVz5c33icFDay9jjTLOtqJEl5m8huYoz9xYHPAwBhE/manifest.json"}
        };

        final boolean[] checked = new boolean[items.length];
        for (int i = 0; i < checked.length; i++) checked[i] = true;

        final LinearLayout list = new LinearLayout(ctx);
        list.setOrientation(LinearLayout.VERTICAL);

        for (int i = 0; i < items.length; i++) {
            final int idx = i;
            final LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setFocusable(true);
            row.setClickable(true);
            row.setPadding(UiKit.px(20), UiKit.px(12), UiKit.px(20), UiKit.px(12));

            final Glass g = new Glass(row, UiKit.pxf(14), Glass.Style.CONTROL);
            row.setBackground(g);

            final TextView checkIndicator = UiKit.bold(ctx, 22, 0xFF34D399);
            checkIndicator.setText("[✓]");
            checkIndicator.setPadding(0, 0, UiKit.px(16), 0);
            row.addView(checkIndicator);

            LinearLayout textCol = new LinearLayout(ctx);
            textCol.setOrientation(LinearLayout.VERTICAL);

            TextView itemTitle = UiKit.bold(ctx, 20, UiKit.INK);
            itemTitle.setText(items[i][0]);
            textCol.addView(itemTitle);

            TextView itemSub = UiKit.label(ctx, 15, UiKit.INK_DIM);
            itemSub.setText(items[i][1]);
            itemSub.setPadding(0, UiKit.px(2), 0, 0);
            textCol.addView(itemSub);

            row.addView(textCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            row.setOnFocusChangeListener((v, hasFocus) -> {
                g.setStyle(hasFocus ? Glass.Style.FOCUSED : Glass.Style.CONTROL);
                itemTitle.setTextColor(hasFocus ? UiKit.INK_FOCUSED : UiKit.INK);
                itemSub.setTextColor(hasFocus ? UiKit.INK_FOCUSED_DIM : UiKit.INK_DIM);
                UiKit.lift(v, hasFocus, 1.03f, PerformanceProfile.animationMs(ctx, 120));
            });

            row.setOnClickListener(v -> {
                checked[idx] = !checked[idx];
                checkIndicator.setText(checked[idx] ? "[✓]" : "[  ]");
                checkIndicator.setTextColor(checked[idx] ? 0xFF34D399 : 0xFF9CA3AF);
            });

            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.bottomMargin = UiKit.px(8);
            list.addView(row, rlp);
        }
        root.addView(list);

        LinearLayout buttons = new LinearLayout(ctx);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        buttons.setGravity(Gravity.CENTER_VERTICAL);
        buttons.setPadding(0, UiKit.px(16), 0, 0);

        buttons.addView(Controls.button(ctx, "Seçilenleri Kur", v -> {
            Prefs.get(ctx).edit()
                    .putBoolean("nuvio_addons_configured", true)
                    .putBoolean("nuvio_addons_dismissed", true)
                    .putBoolean("nuvio_update_prompt_v1_0_0_9b", true)
                    .apply();
            host.back();
            UiKit.toast(ctx, "Seçilen eklentiler Nuvio'ya aktarılıyor...");
            new Thread(() -> {
                try {
                    NuvioSetup.deployConfigs(ctx);
                    for (int i = 0; i < items.length; i++) {
                        if (!checked[i]) continue;
                        if ("deploy_configs".equals(items[i][2])) {
                            NuvioSetup.deployConfigs(ctx);
                        } else {
                            NuvioSetup.addAddon(ctx, items[i][2]);
                        }
                    }
                    new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
                        UiKit.toast(ctx, "Nuvio eklenti kurulumu tamamlandı.");
                    });
                } catch (Throwable t) {
                    android.util.Log.w("CineTvNuvio", "addon install error: " + t);
                }
            }, "nuvio-addon-installer").start();
        }));

        View spacer = new View(ctx);
        buttons.addView(spacer, new LinearLayout.LayoutParams(UiKit.px(16), 1));

        buttons.addView(Controls.button(ctx, "Şimdi Değil", v -> {
            Prefs.get(ctx).edit()
                    .putBoolean("nuvio_addons_configured", true)
                    .putBoolean("nuvio_addons_dismissed", true)
                    .putBoolean("nuvio_update_prompt_v1_0_0_9b", true)
                    .apply();
            host.back();
        }));

        root.addView(buttons);
        return scroll;
    }

    public static View buildNuvioInstallGuideModal(final Context ctx, final ModalHost host) {
        final boolean tr = "tr".equals(Locale.getDefault().getLanguage());
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setPadding(UiKit.px(32), UiKit.px(24), UiKit.px(32), UiKit.px(24));
        box.setBackground(Glass.panel(box, 24));

        FrameLayout qrPlate = new FrameLayout(ctx);
        qrPlate.setBackground(new Glass(qrPlate, UiKit.pxf(20), Glass.Style.QR_PLATE));
        int size = UiKit.px(340);
        ImageView qr = new ImageView(ctx);
        String url = "https://github.com/AlptugDag/cinetv-launcher/releases/latest";
        Bitmap code = RemotePairing.qr(url, size, Color.parseColor("#0B1220"), Color.WHITE);
        if (code != null) qr.setImageBitmap(code);
        qrPlate.addView(qr, new FrameLayout.LayoutParams(size, size, Gravity.CENTER));
        qrPlate.setPadding(UiKit.px(20), UiKit.px(20), UiKit.px(20), UiKit.px(20));
        box.addView(qrPlate);

        LinearLayout info = new LinearLayout(ctx);
        info.setOrientation(LinearLayout.VERTICAL);
        info.setPadding(UiKit.px(32), 0, 0, 0);

        TextView t = UiKit.bold(ctx, 28, UiKit.INK);
        t.setText(tr ? "Nuvio Kurulum Rehberi" : "Nuvio Setup Guide");
        info.addView(t);

        TextView sub = UiKit.label(ctx, 16, UiKit.INK_DIM);
        sub.setLineSpacing(UiKit.pxf(6), 1.15f);
        sub.setMaxWidth(UiKit.px(640));
        sub.setText(tr
                ? "1. Telefonunuzun kamerasıyla yandaki QR kodu okutun.\n"
                + "2. Açılan sayfadan Nuvio APK dosyasını indirin veya telefonunuzdaki 'Send Files to TV' uygulamasıyla TV'nize gönderip kurun.\n"
                + "3. Kurulum tamamlandıktan sonra CineTV vitrinindeki tüm filmler doğrudan 4K ve Türkçe altyazıyla açılacaktır."
                : "1. Scan the QR code on the left with your phone.\n"
                + "2. Download the Nuvio APK and install it on your Android TV.\n"
                + "3. Once installed, all CineTV movies will play seamlessly in 4K with auto subtitles.");
        sub.setPadding(0, UiKit.px(12), 0, UiKit.px(24));
        info.addView(sub);

        TextView okBtn = Controls.button(ctx, tr ? "Anladım / Geri Dön" : "Done / Back", b -> host.back());
        info.addView(okBtn);
        box.addView(info);
        box.post(okBtn::requestFocus);
        return box;
    }

    public static View buildCineTvTourModal(final Context ctx, final ModalHost host) {
        final boolean tr = "tr".equals(Locale.getDefault().getLanguage());
        final ScrollView scroll = new ScrollView(ctx);
        scroll.setVerticalScrollBarEnabled(false);
        final LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(UiKit.px(36), UiKit.px(24), UiKit.px(36), UiKit.px(24));
        root.setBackground(Glass.panel(root, 28));
        scroll.addView(root);

        TextView title = UiKit.bold(ctx, 30, UiKit.INK);
        String ver = "";
        try {
            ver = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0).versionName;
        } catch (Throwable ignored) {
        }
        title.setText((tr ? "CineTV Kapsamlı Rehber & Yenilikler · v" : "CineTV Comprehensive Guide & What's New · v") + ver);
        root.addView(title);

        TextView sub = UiKit.label(ctx, 16, UiKit.INK_DIM);
        sub.setPadding(0, UiKit.px(6), 0, UiKit.px(16));
        sub.setText(tr
                ? "Aşağıdaki butonla 16 adımlı, Gamze sesli anlatımlı ve canlı DVD kutusu gösterimli interaktif ekran turunu istediğiniz an başlatabilirsiniz."
                : "Start the 16-step interactive spotlight tour with Gamze voice narration and live 3D DVD showcase anytime using the button below.");
        root.addView(sub);

        LinearLayout topActions = new LinearLayout(ctx);
        topActions.setOrientation(LinearLayout.HORIZONTAL);
        topActions.setPadding(0, 0, 0, UiKit.px(18));

        TextView startTourBtn = Controls.button(ctx,
                tr ? "▶ İnteraktif Ekran Turunu Başlat (16 Adım · Sesli)" : "▶ Start Interactive Screen Tour (16 Steps · Voice)",
                v -> {
                    host.closeImmediate();
                    com.cinetv.launcher.MainActivity ma = com.cinetv.launcher.MainActivity.instance;
                    if (ma != null) {
                        v.postDelayed(ma::startTour, 180);
                    }
                });
        topActions.addView(startTourBtn);

        View spTop = new View(ctx);
        topActions.addView(spTop, new LinearLayout.LayoutParams(UiKit.px(16), 1));

        TextView keysBtn = Controls.button(ctx,
                tr ? "Anahtar & Hitap İsmi Kontrolü (QR)" : "Verify Keys & Name (QR)",
                v -> host.push(() -> buildRequiredSetupModal(ctx, host, null)));
        topActions.addView(keysBtn);
        root.addView(topActions);

        final String[][] features = tr ? new String[][]{
                {"BÖLÜM 1 · 3B DVD Vitrini, Kitapçık ve Sesli Fragman",
                 "Ana ekrandaki her kutu gerçek bir koleksiyon DVD'sidir. OK ile açtığınızda solda yönetmen, oyuncu kadrosu, IMDb/Rotten Tomatoes puanları ve Türkçe özet kitapçığı; sağda ise dönen disk ve kırpılmadan tam oturan sesli fragman penceresi yer alır. Kutu açıkken tekrar OK tuşu filmi doğrudan Nuvio'da başlatır; Aşağı ok ses/hız/en-boy ayarlarını açar."},
                {"BÖLÜM 2 · Kaldığın Yerden & Nuvio Tam Senkronu",
                 "İzlediğiniz film ve diziler sol üstteki 'Kaldığın Yerden' kartında dakikası ve kalan süresiyle görünür. Karta bastığınızda DVD kutusu açılmaz; Nuvio doğrudan kaldığınız dakikadan veya dizinin sıradaki bölümünden devam eder. Nuvio listenizden sildiğiniz içerikler otomatik temizlenir veya kart üzerinde Sil tuşuyla kaldırılabilir."},
                {"BÖLÜM 3 · Gamze Yapay Zekâ, EMA Lightning TTS ve Ev Hafızası",
                 "Kumandanın mikrofon tuşu doğrudan Gamze'yi açar. '90'lardan yağmurlu gecede geçen polisiye', 'Nuri Bilge Ceylan filmleri', 'Sesi 15 yap', '30 dakika sonra kapan', 'Belleği temizle' gibi hem sohbet/keşif hem de TV kontrol komutlarını anlar. EMA Lightning TTS motoru kurulumda girdiğiniz kullanıcı adınızla size doğal Türkçe sesle hitap eder."},
                {"BÖLÜM 4 · Kategoriler ve Ülke Sinemaları",
                 "Vitrin her zaman saate, mevsime ve şehrinizin hava durumuna göre 'Gamze'nin Seçimi' ile açılır. Üstteki sekmelerden Türk, Kore, Japon, Hint ve Avrupa sineması dahil tüm kategorilere geçebilirsiniz; her ülke kategorisi kendi orijinal dil filtresiyle ayrılmıştır. 'Vitrini Tazele' seçili kategorinin yeni sayfalarını getirir."},
                {"BÖLÜM 5 · CineSUB Canlı Sahne Analizi & Eşlik Modu (Sarı Tuş)",
                 "Herhangi bir oynatıcıda veya HDMI girişinde film izlerken kumandadan Sarı tuşa basın: Android donanım arabelleğiyle (~100 ms) sahne yakalanır; spoiler vermeden sahnedeki oyuncular, çekim mekânı, çalan müzik, kültürel göndermeler ve yönetmen detayları ekranda belirir."},
                {"BÖLÜM 6 · Telefon Kumandası, Klavye, AirMouse & Web Video Cast",
                 "Üst çubuktaki Telefon simgesinden QR kodu okutun: uygulama kurmadan HTTPS üzerinden tam kumanda, telefon klavyesiyle TV'ye anında yazma, jiroskoplu AirMouse ve herhangi bir film/video sayfasındaki yayını reklamları atlayarak TV'ye gönderme (Cast) özelliklerini kullanın. YouTube uygulamasından 'TV'de İzle' ile TizenTube reklamsız açılır."},
                {"BÖLÜM 7 · CineParty: Çok Oyunculu Sinema Oyunları Salonu",
                 "Salondaki herkes telefonundan QR kodu okutarak katılır: CineQuiz (TMDB sahneleriyle süreli bilgi yarışması; şampiyon gecenin filmini seçer), CineRoulette (6 film, 1 kurşunla grup film seçici), CineSessiz (yasaklı kelimelerle sinema tabusu) ve SnakePhile (kumandayla oynanan 3B sinefil yılan)."},
                {"BÖLÜM 8 · Donanım/Yazılım Otomatik Kalibrasyon ve zRAM Bellek",
                 "MediaTek, Amlogic ve Realtek görüntü motorları tespit edilerek keskinlik, hareket yumuşatma (MEMC), HDR ve renk sıcaklığı otomatik ayarlanır. HDMI eARC/ARC bit-perfect ses, AirPods uzamsal ses filtresi, Wi-Fi jitter önleme, DoT DNS ve zRAM uygulama sıkıştırması her güncellemede arka planda otomatik uygulanır."}
        } : new String[][]{
                {"CHAPTER 1 · 3D DVD Showcase, Booklet & Audio Trailers",
                 "Every item on the shelf is a 3D collector's DVD case. Press OK to open the left inner booklet (director, cast, IMDb/RT ratings, synopsis) and the right live trailer window with sound. Press OK again inside the case to launch the title in Nuvio; press Down for trailer audio/speed/aspect controls."},
                {"CHAPTER 2 · Continue Watching & Nuvio Sync",
                 "Your in-progress movies and series appear in the Continue Watching card with exact progress. Pressing OK skips the DVD case and resumes straight from your saved minute or next episode in Nuvio. Removing an item from Nuvio or pressing Delete removes it immediately."},
                {"CHAPTER 3 · Gamze AI, EMA Lightning TTS & Household Memory",
                 "The remote's microphone key opens Gamze directly. Ask for moods, plots, directors, or control the TV ('Set volume to 15', 'Sleep in 30 minutes', 'Clean RAM'). EMA Lightning TTS addresses you personally by the name you configured."},
                {"CHAPTER 4 · Categories & World Cinema",
                 "Home opens with Gamze's Pick tailored to the hour and weather. Switch tabs for Turkish, Korean, Japanese, Indian, and European cinema—each strictly filtered by original language. Refresh brings fresh pages for the active tab."},
                {"CHAPTER 5 · CineSUB Live Scene Inspector & Companion Mode (Yellow Key)",
                 "Press the Yellow button while watching any movie: captures the frame in ~100ms via hardware buffer and shows spoiler-free actor, location, music, and cultural trivia rings right over the video."},
                {"CHAPTER 6 · Phone Remote, Keyboard, AirMouse & Web Video Cast",
                 "Scan the Phone icon QR code on the top bar: zero-install HTTPS remote, instant phone keyboard typing, AirMouse, ad-skipping web video casting, and ad-free YouTube casting via TizenTube."},
                {"CHAPTER 7 · CineParty: Living Room Cinema Games",
                 "Everyone connects their phone via QR to play CineQuiz (timed trivia where the champion picks tonight's movie), CineRoulette (6 films, 1 bullet), CineSessiz (cinema taboo), and SnakePhile (3D poster snake)."},
                {"CHAPTER 8 · Automatic Hardware/AV Calibration & zRAM Memory",
                 "Automatically detects MediaTek/Amlogic/Realtek picture engines, HDMI eARC/ARC & AirPods spatial audio, Wi-Fi jitter throttling, DoT DNS, and rootless zRAM app compaction on every update."}
        };

        for (String[] f : features) {
            FrameLayout card = new FrameLayout(ctx);
            card.setBackground(Glass.panel(card, 16));
            card.setPadding(UiKit.px(20), UiKit.px(14), UiKit.px(20), UiKit.px(14));

            LinearLayout cl = new LinearLayout(ctx);
            cl.setOrientation(LinearLayout.VERTICAL);

            TextView ft = UiKit.bold(ctx, 18, Color.parseColor("#38BDF8"));
            ft.setText(f[0]);
            cl.addView(ft);

            TextView fd = UiKit.label(ctx, 15, UiKit.INK_DIM);
            fd.setText(f[1]);
            fd.setLineSpacing(UiKit.pxf(4), 1.15f);
            fd.setPadding(0, UiKit.px(6), 0, 0);
            cl.addView(fd);

            card.addView(cl);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.bottomMargin = UiKit.px(12);
            root.addView(card, clp);
        }

        LinearLayout bRow = new LinearLayout(ctx);
        bRow.setPadding(0, UiKit.px(14), 0, 0);
        TextView ok = Controls.button(ctx, tr ? "Harika / Geri Dön" : "Awesome / Back", v -> host.back());
        bRow.addView(ok);
        root.addView(bRow);

        root.post(startTourBtn::requestFocus);
        return scroll;
    }

    private static TextView inspectorHeader(Context ctx, String text) {
        TextView tv = UiKit.bold(ctx, 22, UiKit.INK);
        tv.setText(text);
        tv.setPadding(0, UiKit.px(16), 0, UiKit.px(8));
        return tv;
    }

    private static View inspectorCard(Context ctx, String text) {
        FrameLayout fl = new FrameLayout(ctx);
        fl.setBackground(Glass.panel(fl, 18));
        fl.setPadding(UiKit.px(20), UiKit.px(14), UiKit.px(20), UiKit.px(14));
        TextView tv = UiKit.label(ctx, 18, UiKit.INK_DIM);
        tv.setText(colorSupport(text));
        tv.setLineSpacing(UiKit.pxf(5), 1.15f);
        fl.addView(tv);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = UiKit.px(10);
        fl.setLayoutParams(lp);
        return fl;
    }

    /** "Destekleniyor"/"Supported" in green, "Desteklenmiyor"/"Unsupported" in red (the check marks too). */
    private static CharSequence colorSupport(String text) {
        android.text.SpannableString sp = new android.text.SpannableString(text);
        int red = Color.parseColor("#F87171"), green = Color.parseColor("#34D399");
        String[] bad = {"Desteklenmiyor", "Unsupported", "✗", "SDR Panel"};
        String[] good = {"Destekleniyor", "Supported", "✓"};
        for (String w : bad) paint(sp, text, w, red, null);
        for (String w : good) paint(sp, text, w, green, "Unsupported");
        return sp;
    }

    private static void paint(android.text.SpannableString sp, String text, String word, int color, String notInside) {
        int from = 0;
        while ((from = text.indexOf(word, from)) >= 0) {
            boolean inside = notInside != null && from >= 2 && text.regionMatches(true, from - 2, notInside, 0, notInside.length());
            if (!inside) {
                sp.setSpan(new android.text.style.ForegroundColorSpan(color), from, from + word.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                sp.setSpan(new android.text.style.StyleSpan(Typeface.BOLD), from, from + word.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            from += word.length();
        }
    }

    // ---- CineParty Games & Activities Folder Modal ------------------------------------------------

    public static View buildPartyGamesFolderModal(final Context ctx, final ModalHost host, final PartyLauncher launcher) {
        final boolean tr = "tr".equals(Locale.getDefault().getLanguage());
        final ScrollView scroll = new ScrollView(ctx);
        scroll.setVerticalScrollBarEnabled(false);
        final LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(UiKit.px(36), UiKit.px(24), UiKit.px(36), UiKit.px(24));
        root.setBackground(Glass.panel(root, 28));
        scroll.addView(root);

        // Header with CineParty branding (Zero emojis)
        LinearLayout head = new LinearLayout(ctx);
        head.setGravity(Gravity.CENTER_VERTICAL);

        TextView title = UiKit.text(ctx, 34, UiKit.INK, com.cinetv.launcher.FontManager.getBlack(ctx));
        title.setText(Brand.cinepartyWordmark());
        head.addView(title);

        TextView subBadge = UiKit.bold(ctx, 13, UiKit.INK_DIM);
        subBadge.setText(tr ? " · OYUNLAR VE ETKİNLİKLER" : " · GAMES & PARTY HUB");
        subBadge.setLetterSpacing(0.06f);
        head.addView(subBadge);
        root.addView(head);

        TextView sub = UiKit.label(ctx, 15, UiKit.INK_DIM);
        sub.setPadding(0, UiKit.px(6), 0, UiKit.px(16));
        sub.setText(tr
                ? "Salondaki herkes telefonlarıyla bağlanıp yarışabilir veya TV kumandasıyla tek başınıza oynayabilirsiniz."
                : "Everyone in the living room can connect their phones or play solo using the TV remote.");
        root.addView(sub);

        // Phone Pairing Status Banner
        FrameLayout pairCard = new FrameLayout(ctx);
        pairCard.setBackground(Glass.panel(pairCard, 18));
        pairCard.setPadding(UiKit.px(20), UiKit.px(14), UiKit.px(20), UiKit.px(14));

        LinearLayout pairLayout = new LinearLayout(ctx);
        pairLayout.setOrientation(LinearLayout.HORIZONTAL);
        pairLayout.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout pTextCol = new LinearLayout(ctx);
        pTextCol.setOrientation(LinearLayout.VERTICAL);
        pTextCol.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView pTitle = UiKit.bold(ctx, 15, Color.parseColor("#38BDF8"));
        pTitle.setText(tr ? "Çoklu Telefon Bağlantısı" : "Multi-Phone Pairing");
        pTextCol.addView(pTitle);

        final String pairingUrl = com.cinetv.launcher.remote.RelayHost.pairingUrl(ctx, "party");
        TextView pUrl = UiKit.label(ctx, 14, UiKit.INK);
        pUrl.setText(pairingUrl);
        pUrl.setPadding(0, UiKit.px(3), 0, 0);
        pTextCol.addView(pUrl);
        pairLayout.addView(pTextCol);

        TextView pairBtn = Controls.button(ctx, tr ? "Eşleşme QR Kodu" : "Pairing QR", v -> {
            Panels.pairing(ctx, host, "party");
        });
        pairLayout.addView(pairBtn);

        pairCard.addView(pairLayout);
        LinearLayout.LayoutParams pclp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pclp.bottomMargin = UiKit.px(20);
        root.addView(pairCard, pclp);

        final Object[][] games = {
                {AppCatalog.PKG_QUIZ,
                 Brand.cinequizWordmark(),
                 tr ? "Süreyi siz seçin; TMDB görselleriyle sahne, oyuncu ve yönetmen soruları. Herkes telefonundan cevaplar, cevaplar TV'de birlikte açılır. Kazanan gecenin filmini seçer."
                    : "You set the clock; scene, actor and director questions with real stills. Everyone answers on their phone, answers open together on the TV. The winner picks the film.",
                 (Runnable) () -> { if (launcher != null) launcher.launchQuiz(); },
                 (Runnable) () -> host.push(() -> buildCineQuizHowToPlayModal(ctx, host))},

                {AppCatalog.PKG_ROULETTE,
                 Brand.cinerouletteWordmark(),
                 tr ? "Altı hazne, altı film, tek kurşun. Boş çıkan film elenir, kurşunun çıktığı film bu gece izlenir. Süre her turda kısalır."
                    : "Six chambers, six films, one bullet. Every empty chamber knocks a film out; the bullet picks tonight's film. The clock gets shorter every turn.",
                 (Runnable) () -> { if (launcher != null) launcher.launchRoulette(); },
                 (Runnable) () -> host.push(() -> buildCineRouletteHowToPlayModal(ctx, host))},

                {AppCatalog.PKG_SESSIZ,
                 Brand.cinesessizWordmark(),
                 tr ? "Sen seç, onlar bilsin: anlatıcı salonun bileceği bir yapımı seçer, Gamze yasaklı kelimeleri koyar, salon telefondan tahmin eder. Süre ve soru sınırı yok."
                    : "You pick, they guess: the teller chooses something the room knows, Gamze sets the forbidden words, everyone guesses by phone. No timer, no limit.",
                 (Runnable) () -> { if (launcher != null) launcher.launchSessiz(); },
                 (Runnable) () -> host.push(() -> buildCineSessizHowToPlayModal(ctx, host))},

                {AppCatalog.PKG_SNAKE,
                 Brand.snakephileWordmark(),
                 tr ? "Kumandayla oynanan sinefil yılan: afişleri yedikçe uzar, kuyruğunu ısırdığında son afişin filmi açılmaya hazır."
                    : "The cinephile snake, played with the remote: it grows on posters; bite your tail and the last poster's film is ready to play.",
                 (Runnable) () -> { if (launcher != null) launcher.launchSnake(); },
                 (Runnable) () -> host.push(() -> buildSnakePhileHowToPlayModal(ctx, host))}
        };

        View firstPlayBtn = null;
        for (Object[] g : games) {
            final String pkg = (String) g[0];
            final CharSequence gTitle = (CharSequence) g[1];
            final String gDesc = (String) g[2];
            final Runnable onPlay = (Runnable) g[3];
            final Runnable onInfo = (Runnable) g[4];

            FrameLayout gCard = new FrameLayout(ctx);
            gCard.setBackground(Glass.panel(gCard, 18));
            gCard.setPadding(UiKit.px(16), UiKit.px(12), UiKit.px(16), UiKit.px(12));

            LinearLayout gRow = new LinearLayout(ctx);
            gRow.setOrientation(LinearLayout.HORIZONTAL);
            gRow.setGravity(Gravity.CENTER_VERTICAL);

            // Vector Art Preview Tile
            ImageView gArt = new ImageView(ctx);
            gArt.setScaleType(ImageView.ScaleType.FIT_XY);
            try {
                Bitmap bmp = AppArtwork.getCustomVectorCard(ctx, pkg, false);
                if (bmp != null) gArt.setImageBitmap(bmp);
            } catch (Throwable ignored) {}
            int artW = UiKit.px(96);
            int artH = UiKit.px(54);
            LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(artW, artH);
            alp.rightMargin = UiKit.px(18);
            gRow.addView(gArt, alp);

            LinearLayout tCol = new LinearLayout(ctx);
            tCol.setOrientation(LinearLayout.VERTICAL);
            tCol.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView gTitleTv = UiKit.bold(ctx, 18, UiKit.INK);
            gTitleTv.setText(gTitle);
            tCol.addView(gTitleTv);

            TextView gDescTv = UiKit.label(ctx, 13.5f, UiKit.INK_DIM);
            gDescTv.setText(gDesc);
            gDescTv.setLineSpacing(UiKit.pxf(3.5f), 1.15f);
            gDescTv.setPadding(0, UiKit.px(3), 0, 0);
            tCol.addView(gDescTv);
            gRow.addView(tCol);

            TextView playBtn = Controls.button(ctx, tr ? "Oyunu Başlat ›" : "Play Game ›", v -> onPlay.run());
            if (firstPlayBtn == null) firstPlayBtn = playBtn;
            gRow.addView(playBtn);

            View sp1 = new View(ctx);
            gRow.addView(sp1, new LinearLayout.LayoutParams(UiKit.px(12), 1));

            TextView infoBtn = Controls.button(ctx, tr ? "Nasıl Oynanır" : "Rules", v -> onInfo.run());
            gRow.addView(infoBtn);

            gCard.addView(gRow);
            LinearLayout.LayoutParams gclp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            gclp.bottomMargin = UiKit.px(12);
            root.addView(gCard, gclp);
        }

        LinearLayout bRow = new LinearLayout(ctx);
        bRow.setPadding(0, UiKit.px(12), 0, 0);
        TextView backBtn = Controls.button(ctx, tr ? "Kapat" : "Close", v -> host.back());
        bRow.addView(backBtn);
        root.addView(bRow);

        if (firstPlayBtn != null) {
            final View fp = firstPlayBtn;
            root.post(fp::requestFocus);
        }
        return scroll;
    }

    private static View buildRuleSectionCard(Context ctx, String badgeText, String title, String desc, int accentColor) {
        FrameLayout card = new FrameLayout(ctx);
        card.setBackground(Glass.panel(card, 18));
        card.setPadding(UiKit.px(20), UiKit.px(14), UiKit.px(20), UiKit.px(14));

        LinearLayout col = new LinearLayout(ctx);
        col.setOrientation(LinearLayout.VERTICAL);

        LinearLayout hRow = new LinearLayout(ctx);
        hRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView badge = UiKit.bold(ctx, 12, accentColor);
        badge.setText(badgeText);
        badge.setPadding(UiKit.px(10), UiKit.px(3), UiKit.px(10), UiKit.px(3));
        badge.setBackground(Glass.panel(badge, 999));
        hRow.addView(badge);

        View spB = new View(ctx);
        hRow.addView(spB, new LinearLayout.LayoutParams(UiKit.px(12), 1));

        TextView titleTv = UiKit.bold(ctx, 17, UiKit.INK);
        titleTv.setText(title);
        hRow.addView(titleTv);
        col.addView(hRow);

        TextView descTv = UiKit.label(ctx, 14.5f, UiKit.INK_DIM);
        descTv.setText(desc);
        descTv.setLineSpacing(UiKit.pxf(3.5f), 1.15f);
        descTv.setPadding(0, UiKit.px(6), 0, 0);
        col.addView(descTv);

        card.addView(col);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.bottomMargin = UiKit.px(12);
        card.setLayoutParams(clp);
        return card;
    }

    public static View buildSnakePhileHowToPlayModal(final Context ctx, final ModalHost host) {
        final boolean tr = "tr".equals(Locale.getDefault().getLanguage());
        final ScrollView scroll = new ScrollView(ctx);
        scroll.setVerticalScrollBarEnabled(false);
        final LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(UiKit.px(36), UiKit.px(24), UiKit.px(36), UiKit.px(24));
        root.setBackground(Glass.panel(root, 28));
        scroll.addView(root);

        TextView title = UiKit.bold(ctx, 28, UiKit.INK);
        title.setText(Brand.snakephileWordmark());
        root.addView(title);

        TextView sub = UiKit.bold(ctx, 14, Color.parseColor("#10B981"));
        sub.setText(tr ? "3D GERÇEKÇİ YILAN · NASIL OYNANIR?" : "3D REALISTIC SNAKE · HOW TO PLAY");
        sub.setPadding(0, UiKit.px(4), 0, UiKit.px(18));
        root.addView(sub);

        root.addView(buildRuleSectionCard(ctx, "01",
                tr ? "Oyunun Amacı & Kurgusu" : "Goal & Concept",
                tr ? "Gerçekçi 3D yılanı yöneterek ekranda beliren gerçek TMDB film afişlerini yiyin. Her afiş yendiğinde yılan uzar ve salonda sesli efekt çalar."
                   : "Guide the 3D snake to eat real movie posters. The snake grows longer with every eaten film poster.",
                Color.parseColor("#10B981")));

        root.addView(buildRuleSectionCard(ctx, "02",
                tr ? "TV Kumandası & Kontroller" : "TV Remote Controls",
                tr ? "TV Kumandasının Yön (D-Pad) tuşlarıyla yılanın yönünü anlık çevirin. [OK] tuşuna basarak yılanı hızlandırabilir, [BACK] tuşuyla oyundan çıkabilirsiniz."
                   : "Use the remote D-Pad arrows to steer. Hold [OK] to sprint and [BACK] to exit.",
                Color.parseColor("#10B981")));

        root.addView(buildRuleSectionCard(ctx, "03",
                tr ? "Telefonla Katılım & 3D Gyro" : "Phone Controls & Gyro",
                tr ? "Telefon kumandasındaki Oyunlar sekmesinden dokunmatik tuşlarla veya telefonu sağa-sola, öne-arkaya eğerek 3D jiroskop (gyro) sensörüyle yılanı yönetebilirsiniz!"
                   : "Play from the Party tab on your mobile remote using on-screen D-pad or 3D gyroscope tilt controls!",
                Color.parseColor("#10B981")));

        root.addView(buildRuleSectionCard(ctx, "04",
                tr ? "Akşamın Filmi Kuralı" : "Tonight's Movie Rule",
                tr ? "Yılan kendi kuyruğunu ısırdığında oyun biter. Yılanın en son yiyemediği afişin ait olduğu film, oyun biter bitmez televizyonda otomatik olarak açılır!"
                   : "When the snake bites itself, the game ends. The film poster the snake failed to eat is crowned and immediately launched on TV!",
                Color.parseColor("#10B981")));

        root.addView(buildRuleSectionCard(ctx, "05",
                tr ? "Gamze AI Film Lore'u" : "Gamze AI Film Lore",
                tr ? "Oyun bittiğinde Gamze AI devreye girer; o filme ait yönetmen notlarını, felsefi trivia'yı ve neden bu akşam izlenmesi gerektiğini akıllı rozet olarak sunar."
                   : "Upon game over, Gamze AI delivers deep director trivia and cinematic lore explaining why tonight's film was chosen.",
                Color.parseColor("#10B981")));

        LinearLayout bRow = new LinearLayout(ctx);
        bRow.setPadding(0, UiKit.px(10), 0, 0);
        TextView ok = Controls.button(ctx, tr ? "Anladım / Geri" : "Got It / Back", v -> host.back());
        bRow.addView(ok);
        root.addView(bRow);
        root.post(ok::requestFocus);
        return scroll;
    }

    public static View buildCineQuizHowToPlayModal(final Context ctx, final ModalHost host) {
        final boolean tr = "tr".equals(Locale.getDefault().getLanguage());
        return rulesModal(ctx, host, Brand.cinequizWordmark(), Brand.CINEQUIZ_PURPLE,
                tr ? "SÜRELİ SİNEMA BİLMECESİ" : "TIMED CINEMA TRIVIA", new String[][]{
                {tr ? "Süreyi siz seçin" : "You set the clock",
                 tr ? "Ev sahibi telefonundan oyunun süresini (3-15 dk) ve soru başına süreyi seçer. Süre bitene kadar sorular gelmeye devam eder."
                    : "The host picks the game length (3-15 min) and the time per question on their phone. Questions keep coming until time runs out."},
                {tr ? "Gerçek sahneler, gerçek oyuncular" : "Real stills, real actors",
                 tr ? "Sorular TMDB'den gelir: bu sahne hangi filmden, bu oyuncunun oynadığı bir film, bu filmde hangi oyuncu yok, yönetmen kim, hangi yıl. Gamze de kendi sorularını ekler."
                    : "Questions come from TMDB: which film is this still from, name a film with this actor, who isn't in this film, who directed it, what year. Gamze adds her own."},
                {tr ? "Herkes telefonundan" : "Everyone on their phone",
                 tr ? "Cevaplar telefondan verilir ve kilitlenir. Herkes cevaplayınca (ya da süre dolunca) tüm cevaplar TV'de birlikte açılır; doğru bilen +10 alır."
                    : "Answers are given and locked on the phones. When everyone has answered (or time is up) all answers open together on the TV; each right one is +10."},
                {tr ? "Kazanan filmi seçer" : "The winner picks the film",
                 tr ? "Süre bitince en çok doğru bilen şampiyon olur (eşitlikte daha hızlı olan). Şampiyonun telefonunda film arama açılır, seçtiği film TV'de başlar."
                    : "When time is up, the most right answers wins (the faster on a tie). The champion's phone opens a film search and their pick starts on the TV."}});
    }

    public static View buildCineRouletteHowToPlayModal(final Context ctx, final ModalHost host) {
        final boolean tr = "tr".equals(Locale.getDefault().getLanguage());
        return rulesModal(ctx, host, Brand.cinerouletteWordmark(), Brand.CINEROULETTE_BLUE,
                tr ? "ALTI FİLM, TEK KURŞUN" : "SIX FILMS, ONE BULLET", new String[][]{
                {tr ? "Tamburu doldurun" : "Load the cylinder",
                 tr ? "Herkes telefonundan bir film yükler; boş hazneleri Gamze, söylediğiniz ruh haline göre doldurur."
                    : "Everyone loads one film from their phone; Gamze fills the empty chambers to the mood you give her."},
                {tr ? "Tetik sırayla çekilir" : "Take turns on the trigger",
                 tr ? "Sırası gelen, namludaki haznenin tetiğini çeker. Boş çıkarsa o film elenir. Kurşun hangi filmdeyse bu gece o izlenir."
                    : "Whoever's turn it is pulls the trigger on the chamber under the hammer. Empty knocks that film out. The bullet picks tonight's film."},
                {tr ? "Risk ve çevirme hakkı" : "Risk and spins",
                 tr ? "Kendi filmin namluya gelirse? Çekersen kurşun onu seçebilir ya da eleyebilir. Her oyuncunun iki çevirme hakkı var: tambur rastgele bir hazneye döner."
                    : "Your own film under the hammer? Pull and the bullet may pick it, or knock it out. Each player has two spins: the cylinder turns to a random chamber."},
                {tr ? "Saat daralır" : "The clock closes in",
                 tr ? "Her turda süre bir saniye kısalır. Süre biterse tetik kendiliğinden çekilir ve 5 puan kaybedersin. Kumandada OK tetik, sağ ok çevirir."
                    : "Every turn is one second shorter. Run out and the trigger pulls itself, and you lose 5 points. On the remote, OK pulls and right spins."}});
    }

    public static View buildCineSessizHowToPlayModal(final Context ctx, final ModalHost host) {
        final boolean tr = "tr".equals(Locale.getDefault().getLanguage());
        return rulesModal(ctx, host, Brand.cinesessizWordmark(), Brand.CINESESSIZ_GOLD,
                tr ? "SİNEMA TABUSU · SÜRESİZ" : "CINEMA TABOO · NO TIMER", new String[][]{
                {tr ? "Anlatıcı seçer" : "The teller picks",
                 tr ? "Sırası gelen, salondakilerin bileceğini düşündüğü bir film, dizi ya da oyuncuyu telefonundan seçer (aklına gelmezse Gamze önerir). Gamze beş yasaklı kelime belirler; TV hiçbirini göstermez."
                    : "Whoever's turn it is picks a film, series or actor the room will know, on their phone (Gamze suggests one if they're stuck). Gamze sets five forbidden words; the TV shows none of it."},
                {tr ? "Diğerleri telefondan tahmin eder" : "Everyone else guesses by phone",
                 tr ? "Tahminler TV'deki akışta görünür. Yazım hataları, Türkçe ya da orijinal adlar sorun değil."
                    : "Guesses show on the TV feed. Typos, translated or original titles all count."},
                {tr ? "Puanlar" : "Points",
                 tr ? "İlk doğru tahmin +10, anlatıcı +5. Anlatıcı Gamze'den şifreli bir ipucu isterse kart 6 ve 3 puan değerindedir. Pas her zaman serbest."
                    : "First right guess +10, teller +5. If the teller asks Gamze for a cryptic hint the card is worth 6 and 3. Passing is always free."},
                {tr ? "Süre de sınır da yok" : "No timer, no limit",
                 tr ? "Her doğru tahminden sonra sıra bir sonraki oyuncuya geçer. İstediğiniz kadar oynayın."
                    : "After each right guess the next player tells. Play as long as you like."}});
    }

    private static View rulesModal(Context ctx, ModalHost host, CharSequence word, int accent, String tagline, String[][] rules) {
        final boolean tr = "tr".equals(Locale.getDefault().getLanguage());
        ScrollView scroll = new ScrollView(ctx);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(UiKit.px(36), UiKit.px(24), UiKit.px(36), UiKit.px(24));
        root.setBackground(Glass.panel(root, 28));
        scroll.addView(root);
        TextView title = UiKit.text(ctx, 34, UiKit.INK, com.cinetv.launcher.FontManager.getBlack(ctx));
        title.setText(word);
        root.addView(title);
        TextView sub = UiKit.bold(ctx, 14, accent);
        sub.setText(tagline);
        sub.setLetterSpacing(0.12f);
        sub.setPadding(0, UiKit.px(4), 0, UiKit.px(18));
        root.addView(sub);
        for (int i = 0; i < rules.length; i++) {
            root.addView(buildRuleSectionCard(ctx, String.format(Locale.ROOT, "%02d", i + 1), rules[i][0], rules[i][1], accent));
        }
        LinearLayout bRow = new LinearLayout(ctx);
        bRow.setPadding(0, UiKit.px(10), 0, 0);
        TextView ok = Controls.button(ctx, tr ? "Anladım" : "Got it", v -> host.back());
        bRow.addView(ok);
        root.addView(bRow);
        root.post(ok::requestFocus);
        return scroll;
    }

    public static View buildUpdateModal(final Context ctx, final ModalHost host, final com.cinetv.launcher.service.AppUpdater.ReleaseInfo info) {
        final boolean tr = "tr".equals(Locale.getDefault().getLanguage());
        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(UiKit.px(36), UiKit.px(26), UiKit.px(36), UiKit.px(26));
        root.setBackground(Glass.panel(root, 24));

        TextView title = UiKit.bold(ctx, 26, UiKit.INK);
        title.setText(tr ? ("CineTV Güncellemesi Hazır (" + info.tagName + ")") : ("CineTV Update Ready (" + info.tagName + ")"));
        root.addView(title);

        TextView notes = UiKit.label(ctx, 16, UiKit.INK_DIM);
        notes.setPadding(0, UiKit.px(10), 0, UiKit.px(22));
        notes.setLineSpacing(UiKit.pxf(5), 1.15f);
        notes.setMaxWidth(UiKit.px(740));
        String text = info.releaseNotes != null && !info.releaseNotes.isEmpty() ? info.releaseNotes : (tr ? "Performans iyileştirmeleri ve hata düzeltmeleri." : "Performance improvements and bug fixes.");
        if (text.length() > 320) text = text.substring(0, 318) + "...";
        notes.setText(text);
        root.addView(notes);

        LinearLayout btns = new LinearLayout(ctx);
        btns.setOrientation(LinearLayout.HORIZONTAL);

        TextView updateBtn = Controls.button(ctx, tr ? "Şimdi Güncelle" : "Update Now", v -> {
            host.closeImmediate();
            if (ctx instanceof android.app.Activity) {
                com.cinetv.launcher.service.AppUpdater.downloadAndInstall((android.app.Activity) ctx, info);
            }
        });
        btns.addView(updateBtn);

        View sp = new View(ctx);
        btns.addView(sp, new LinearLayout.LayoutParams(UiKit.px(16), 1));

        TextView closeBtn = Controls.button(ctx, tr ? "Daha Sonra / Kapat" : "Later / Close", v -> host.back());
        btns.addView(closeBtn);

        root.addView(btns);
        root.post(updateBtn::requestFocus);
        return root;
    }

    public static View buildAcousticsCalibrationModal(final Context ctx, final ModalHost host) {
        final boolean tr = "tr".equals(Locale.getDefault().getLanguage());
        final LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(UiKit.px(36), UiKit.px(24), UiKit.px(36), UiKit.px(24));
        root.setBackground(Glass.panel(root, 26));

        TextView badge = UiKit.bold(ctx, 13, Color.parseColor("#38BDF8"));
        badge.setText(tr ? "ODA AKUSTİĞİ & KALİBRASYON" : "ROOM ACOUSTICS & CALIBRATION");
        root.addView(badge);

        TextView title = UiKit.bold(ctx, 26, UiKit.INK);
        title.setText(tr ? "Oda Akustiğini Ayarla" : "Tune Living Room Acoustics");
        title.setPadding(0, UiKit.px(6), 0, UiKit.px(12));
        root.addView(title);

        final com.cinetv.launcher.device.AcousticsCalibrator.AudioOutputInfo outInfo =
                com.cinetv.launcher.device.AcousticsCalibrator.detectAudioOutput(ctx);
        boolean isCal = com.cinetv.launcher.device.AcousticsCalibrator.isCalibrated(ctx);

        TextView statusTv = UiKit.bold(ctx, 15, isCal ? Color.parseColor("#10B981") : UiKit.INK_DIM);
        statusTv.setText((tr ? "Ses Çıkışı: " : "Audio Output: ") + outInfo.name + " (" + outInfo.type + ")\n"
                + (isCal ? (tr ? "✓ Telefon ile kalibre edildi (Özel EQ aktif)" : "✓ Calibrated via phone mic (Active EQ)")
                         : (tr ? "Varsayılan Akustik Profil Devrede" : "Default Acoustics Profile Active")));
        statusTv.setPadding(0, 0, 0, UiKit.px(16));
        root.addView(statusTv);

        TextView desc = UiKit.label(ctx, 15, UiKit.INK_DIM);
        desc.setLineSpacing(UiKit.pxf(4), 1.15f);
        desc.setMaxWidth(UiKit.px(740));
        desc.setText(tr
                ? "Telefonunuzun mikrofonu ile TV'den çalınacak 4 saniyelik akustik test sesini dinleyerek salonunuzun yankı ve frekans profilini otomatik olarak hesaplayabilirsiniz.\n\n"
                + "1. Telefonunuzdan CineTV uzaktan kumandasını açın.\n"
                + "2. Ayar çarkına dokunup 'Oda Akustiğini Kalibre Et' butonuna basın.\n"
                + "3. TV'den gelen test sesini dinleyin; kalibrasyon saniyeler içinde tamamlanır."
                : "Tune living room reverb and frequency response automatically using your phone's microphone.\n\n"
                + "1. Open CineTV web remote on your phone.\n"
                + "2. Tap the gear icon and select 'Calibrate Room Acoustics'.\n"
                + "3. Listen to the 4-second sweep tone from the TV.");
        desc.setPadding(0, 0, 0, UiKit.px(20));
        root.addView(desc);

        LinearLayout btns = new LinearLayout(ctx);
        btns.setOrientation(LinearLayout.HORIZONTAL);

        TextView sweepBtn = Controls.button(ctx, tr ? "▶ Akustik Sweep Testi Çal" : "▶ Play Test Sweep", v -> {
            UiKit.toast(ctx, tr ? "Akustik test sinyali çalınıyor..." : "Playing acoustic sweep...");
            com.cinetv.launcher.device.AcousticsCalibrator.playSweep(ctx, () -> {
                UiKit.toast(ctx, tr ? "Akustik test tamamlandı." : "Sweep finished.");
            });
        });
        btns.addView(sweepBtn);

        View sp1 = new View(ctx);
        btns.addView(sp1, new LinearLayout.LayoutParams(UiKit.px(14), 1));

        TextView resetBtn = Controls.button(ctx, tr ? "Varsayılana Sıfırla" : "Reset to Default", v -> {
            com.cinetv.launcher.device.AcousticsCalibrator.resetCalibration(ctx);
            UiKit.toast(ctx, tr ? "Akustik kalibrasyon sıfırlandı." : "Calibration reset to defaults.");
            host.back();
        });
        btns.addView(resetBtn);

        View sp2 = new View(ctx);
        btns.addView(sp2, new LinearLayout.LayoutParams(UiKit.px(14), 1));

        TextView closeBtn = Controls.button(ctx, tr ? "Kapat" : "Close", v -> host.back());
        btns.addView(closeBtn);

        root.addView(btns);
        root.post(sweepBtn::requestFocus);
        return root;
    }

}
