package com.cinetv.launcher.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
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
 * The complete movie-genre rail beneath the DVD shelf. Down from the shelf reaches it; each selection
 * requests a fresh set for that genre.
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
        row.setPadding(UiKit.px(56), UiKit.px(2), UiKit.px(64), UiKit.px(6));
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

    /** The shelf now on the DVD row, so its card carries the active accent bar. */
    public void setActive(String shelfName) {
        active = shelfName == null ? "" : shelfName.toUpperCase(Locale.getDefault());
        for (Card c : cards) c.invalidate();
    }

    public void setThemeAccent(int accent) {
        themeAccent = accent;
        for (Card c : cards) c.invalidate();
    }

    public void setCentered(boolean centered) {
        row.setPadding(UiKit.px(centered ? 108 : 12), UiKit.px(4), UiKit.px(64), UiKit.px(8));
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

    /** A theme-accented, D-pad focusable genre card. */
    private final class Card extends View {
        final String name;
        final MovieCatalog.Category category;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private float lift;

        Card(Context ctx, String name, MovieCatalog.Category category) {
            super(ctx);
            this.name = name;
            this.category = category;
            setFocusable(true);
            setClickable(true);
            setContentDescription(name);
            text.setTypeface(com.cinetv.launcher.FontManager.getBold(ctx));
            setOnFocusChangeListener((v, has) -> {
                animate().scaleX(has ? 1.04f : 1f).scaleY(has ? 1.04f : 1f).translationZ(has ? UiKit.pxf(8) : 0)
                        .setDuration(com.cinetv.launcher.device.PerformanceProfile.animationMs(getContext(), 180)).start();
                lift = has ? 1f : 0f;
                if (has) {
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
            text.setTextSize(UiKit.pxf(16));
            int w = Math.round(text.measureText(name) + UiKit.pxf(34));
            setMeasuredDimension(w, UiKit.px(44));
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), rad = UiKit.pxf(12);
            boolean focused = isFocused();
            boolean on = isActive();
            r.set(UiKit.pxf(2), UiKit.pxf(4), w - UiKit.pxf(2), h - UiKit.pxf(6));
            if (focused) {
                p.setColor(Color.WHITE);
                c.drawRoundRect(r, rad, rad, p);
            } else if (on) {
                p.setColor(Color.argb(38, 255, 255, 255));
                c.drawRoundRect(r, rad, rad, p);
            } else {
                p.setColor(Color.argb(24, 255, 255, 255));
                c.drawRoundRect(r, rad, rad, p);
            }
            text.setTextSize(UiKit.pxf(16));
            text.setColor(focused ? Color.BLACK : on ? Color.WHITE : Color.argb(175, 240, 244, 248));
            text.setShadowLayer(focused ? 0 : UiKit.pxf(8), 0, UiKit.pxf(1), Color.argb(210, 0, 0, 0));
            float tw = text.measureText(name);
            float tx = (w - tw) / 2f;
            float ty = (h - UiKit.pxf(2)) / 2f - (text.descent() + text.ascent()) / 2f;
            c.drawText(name, tx, ty, text);
            if (on && !focused) {
                p.setColor(themeAccent);
                float barW = Math.min(w - UiKit.pxf(24), tw * 0.65f);
                float bx = (w - barW) / 2f;
                r.set(bx, h - UiKit.pxf(4.5f), bx + barW, h - UiKit.pxf(2f));
                c.drawRoundRect(r, UiKit.pxf(2), UiKit.pxf(2), p);
            }
        }

    }
}
