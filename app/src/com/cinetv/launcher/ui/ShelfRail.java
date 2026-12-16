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
 * The complete movie-genre rail beneath the DVD shelf. Each genre capsule uses live spatial
 * frosted glass ({@link Glass}) with focus-tracked specular shine, volumetric accent glow,
 * layered depth shadow, and smooth 3D lift.
 */
public final class ShelfRail extends HorizontalScrollView {

    public interface Listener {
        /** A genre card; the listener always fetches a fresh batch for that genre. */
        void onShelf(String name, MovieCatalog.Category category);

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

    /** The shelf now on the DVD row, so its card carries the active luminous accent bar. */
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

    public void focusFirst() {
        for (Card c : cards) {
            if (c.isActive()) {
                c.requestFocus();
                return;
            }
        }
        if (!cards.isEmpty()) cards.get(0).requestFocus();
    }

    /** A spatial frosted-glass, D-pad focusable genre capsule. */
    private final class Card extends View {
        final String name;
        final MovieCatalog.Category category;
        private final Glass glass;
        private final Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private Shader activeBarShader;
        private int lastBarW = -1;
        private int lastBarAccent = 0;

        Card(Context ctx, String name, MovieCatalog.Category category) {
            super(ctx);
            this.name = name;
            this.category = category;
            setFocusable(true);
            setClickable(true);
            setContentDescription(name);
            text.setTypeface(com.cinetv.launcher.FontManager.getBold(ctx));
            glass = new Glass(this, UiKit.pxf(21), Glass.Style.CONTROL);
            setBackground(null);

            setOnFocusChangeListener((v, has) -> {
                refreshSurface();
                UiKit.lift(v, has, 1.06f, 180);
                if (has) {
                    com.cinetv.launcher.device.SystemAudio.tick(getContext());
                    SpatialEnvironment env = SpatialEnvironment.current();
                    if (env != null) env.focusOn(v, themeAccent);
                    int[] loc = new int[2];
                    getLocationOnScreen(loc);
                    int w = ShelfRail.this.getWidth();
                    if (loc[0] < UiKit.px(80) || loc[0] + getWidth() > w - UiKit.px(80)) {
                        ShelfRail.this.smoothScrollTo(Math.max(0, getLeft() - w / 2 + getWidth() / 2), 0);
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
            int w = Math.round(text.measureText(name) + UiKit.pxf(34));
            setMeasuredDimension(w, UiKit.px(42));
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            boolean focused = isFocused();
            boolean on = isActive();

            text.setTextSize(UiKit.pxf(15));
            text.setColor(focused ? UiKit.INK_FOCUSED : on ? Color.WHITE : Color.argb(176, 232, 238, 248));
            text.setShadowLayer(focused ? UiKit.pxf(8) : UiKit.pxf(6), 0, UiKit.pxf(1), Color.argb(focused ? 210 : 185, 0, 0, 0));
            float tw = text.measureText(name);
            float tx = (w - tw) / 2f;
            float ty = h * 0.5f - (text.descent() + text.ascent()) * 0.5f;
            c.drawText(name, tx, ty, text);

            if (on || focused) {
                float barW = Math.min(w - UiKit.pxf(28), tw * (focused ? 0.72f : 0.58f));
                float bx = (w - barW) / 2f;
                int bwInt = Math.round(barW);
                if (bwInt != lastBarW || themeAccent != lastBarAccent || activeBarShader == null) {
                    lastBarW = bwInt;
                    lastBarAccent = themeAccent;
                    int rC = Color.red(themeAccent), gC = Color.green(themeAccent), bC = Color.blue(themeAccent);
                    activeBarShader = new LinearGradient(bx, 0, bx + barW, 0,
                            new int[]{Color.TRANSPARENT, Color.argb(235, rC, gC, bC), Color.argb(255, Math.min(255, rC + 55), Math.min(255, gC + 55), Math.min(255, bC + 55)), Color.argb(235, rC, gC, bC), Color.TRANSPARENT},
                            new float[]{0f, 0.22f, 0.5f, 0.78f, 1f}, Shader.TileMode.CLAMP);
                }
                barPaint.setShader(activeBarShader);
                r.set(bx, h - UiKit.pxf(4.0f), bx + barW, h - UiKit.pxf(1.5f));
                c.drawRoundRect(r, UiKit.pxf(2), UiKit.pxf(2), barPaint);
            }
        }
    }
}
