package com.cinetv.launcher.ui;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.BitmapDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.cinetv.launcher.R;
import com.cinetv.launcher.device.PerformanceProfile;
import com.cinetv.launcher.service.AppCatalog;
import com.cinetv.launcher.service.AppTileItem;

import java.util.Collections;
import java.util.List;

/**
 * Every app as glass platters in one list, row after row: the first row is simply the first apps of the
 * list, so a free place in a row is always filled by the next app (nothing waits below a half-empty row). Focus lifts a tile with the
 * app-coloured bloom; at rest the rows keep a gentle cylinder curvature when Spatial HUD is on.
 * Long-press OK opens Move / Hide / Uninstall / Info; in move mode the arrows carry the tile.
 */
public class AppGrid {

    public interface Host {
        void onTileFocused(View tile, int color);
        void onLaunch(AppTileItem item);
        void onEdgeUp();
        void showActions(AppTileItem item, boolean inDock, int index, View tile);
        void onAddToDock();
        void onOrderChanged();
        default void onShowAllApps() {}
    }

    private static final int TILE_W = 380, TILE_H = 214, BLOOM_PAD = 42;

    private final Context ctx;
    private final Host host;
    private final LinearLayout dockRow;
    private final LinearLayout gridBox;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private List<AppTileItem> dock;
    private List<AppTileItem> grid;
    private int columns = 4;
    private boolean spatial;

    private AppTileItem moving;
    private boolean movingInDock;
    private int movingIndex = -1;
    private int lastNavKey;
    private long lastNavAt;

    public AppGrid(Context ctx, Host host) {
        this.ctx = ctx;
        this.host = host;
        dockRow = new LinearLayout(ctx);
        dockRow.setOrientation(LinearLayout.HORIZONTAL);
        dockRow.setClipChildren(false);
        dockRow.setClipToPadding(false);
        gridBox = new LinearLayout(ctx);
        gridBox.setOrientation(LinearLayout.VERTICAL);
        gridBox.setClipChildren(false);
        gridBox.setClipToPadding(false);
    }

    public View dockView() { return dockRow; }
    public View gridView() { return gridBox; }

    /** The theme's density; more apps raise it so tiles stay one size on every row. */
    public void setColumns(int columns) { this.baseColumns = columns; }

    /** Applies the active theme layout's horizontal canvas inset and tile gutters with zero extra views. */
    public void setLayoutGeometry(int columns, int sidePadDesignPx, int tileGutterHDesignPx, int tileGutterVDesignPx) {
        boolean changed = this.baseColumns != columns
                || this.layoutSidePadDesign != sidePadDesignPx
                || this.tileGutterHDesign != tileGutterHDesignPx
                || this.tileGutterVDesign != tileGutterVDesignPx;
        this.baseColumns = columns;
        this.layoutSidePadDesign = sidePadDesignPx;
        this.tileGutterHDesign = tileGutterHDesignPx;
        this.tileGutterVDesign = tileGutterVDesignPx;
        if (changed && dock != null) render();
    }

    private int baseColumns = 5;
    private int layoutSidePadDesign = 82;
    private int tileGutterHDesign = 14;
    private int tileGutterVDesign = 10;

    private int columnsFor(int apps) {
        int c = baseColumns;
        if (apps > 14) c = Math.max(c, 5);
        if (apps > 20) c = Math.max(c, 6);
        return c;
    }
    public void setSpatial(boolean on) {
        if (this.spatial != on) {
            this.spatial = on;
            if (dock != null) render();
        }
    }

    private static final java.util.concurrent.ExecutorService artworker = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "cinetv-app-artwork");
        t.setPriority(Thread.NORM_PRIORITY - 1);
        return t;
    });
    private int appsGen;

    public void setApps(List<AppTileItem> dock, List<AppTileItem> grid) {
        this.dock = dock;
        this.grid = grid;
        rebalance();
        boolean ready = true;
        for (AppTileItem item : this.dock) if (item.bannerDrawable == null) ready = false;
        for (AppTileItem item : this.grid) if (item.bannerDrawable == null) ready = false;
        if (ready) {
            render();
            return;
        }
        // The dock's 5 visible tiles are drawn first and shown immediately; off-screen grid rows follow behind.
        final int g = ++appsGen;
        final List<AppTileItem> d = new java.util.ArrayList<>(this.dock);
        final List<AppTileItem> gr = new java.util.ArrayList<>(this.grid);
        artworker.execute(() -> {
            for (AppTileItem item : d) {
                if (g != appsGen) return;
                ensureArtwork(item);
            }
            if (!gr.isEmpty()) {
                dockRow.post(() -> {
                    if (g != appsGen) return;
                    renderDockImmediate();
                });
            }
            for (AppTileItem item : gr) {
                if (g != appsGen) return;
                ensureArtwork(item);
            }
            dockRow.post(() -> {
                if (g != appsGen) return;
                render();
            });
        });
    }

    private void renderDockImmediate() {
        if (dock == null || dock.isEmpty()) return;
        int slots = Math.max(columns, dock.size());
        boolean wasEmpty = dockRow.getChildCount() == 0;
        dockRow.removeAllViews();
        dockRow.setWeightSum(slots);
        dockRow.setGravity(Gravity.CENTER_HORIZONTAL);
        for (int i = 0; i < dock.size(); i++) {
            dockRow.addView(tile(dock.get(i), true, i, columns), tileParams(1f));
        }
        if (grid.isEmpty() && dock.size() < columns) dockRow.addView(addTile(dock.size(), true), tileParams(1f));
        if (wasEmpty) {
            dockRow.setAlpha(0f);
            dockRow.animate().alpha(1f).setDuration(200).start();
        }
    }

    private void ensureArtwork(AppTileItem item) {
        if (item.bannerDrawable != null) return;
        item.label = AppArtwork.getCleanLabel(item.packageName, item.label);
        item.neonColor = AppArtwork.getAppNeonColor(item.packageName);
        android.graphics.drawable.Drawable icon = null, banner = null;
        if (!AppArtwork.hasCustomVectorCard(item.packageName)
                && !AppArtwork.isCardCached(item.packageName, item.label, true)) {
            try {
                icon = ctx.getPackageManager().getApplicationIcon(item.packageName);
            } catch (Throwable ignored) {
            }
        }
        item.bannerDrawable = AppArtwork.createDesignerLogoCard(ctx, item.packageName, item.label, banner, icon, true, false);
        boolean wantFocused = AppArtwork.hasFocusedVariant(item.packageName, item.label)
                || !PerformanceProfile.lowMemory(ctx);
        item.bannerFocusedDrawable = wantFocused
                ? AppArtwork.createDesignerLogoCard(ctx, item.packageName, item.label, banner, icon, true, true)
                : null;
    }

    public void focusDock(int index) {
        if (dockRow.getChildCount() == 0) return;
        dockRow.getChildAt(Math.max(0, Math.min(index, dockRow.getChildCount() - 1))).requestFocus();
    }

    public boolean isMoving() { return moving != null; }

    /** One list: the first row takes the first {@code columns} apps, the rows below the rest, in order. */
    private void rebalance() {
        java.util.ArrayList<AppTileItem> all = new java.util.ArrayList<>(dock);
        all.addAll(grid);
        columns = columnsFor(all.size() + 1);
        dock = new java.util.ArrayList<>(all.subList(0, Math.min(columns, all.size())));
        grid = new java.util.ArrayList<>(all.subList(Math.min(columns, all.size()), all.size()));
    }

    private int total() {
        return dock.size() + grid.size();
    }

    public void render() {
        if (dock == null) return;
        rebalance();
        // Every tile has the same size; a row with fewer apps than columns is centred, never left with a gap.
        int slots = Math.max(columns, dock.size());
        dockRow.removeAllViews();
        dockRow.setWeightSum(slots);
        dockRow.setGravity(Gravity.CENTER_HORIZONTAL);
        for (int i = 0; i < dock.size(); i++) {
            dockRow.addView(tile(dock.get(i), true, i, columns), tileParams(1f));
        }
        // a short list: "Add" sits right after the last app in the first row
        if (grid.isEmpty() && dock.size() < columns) dockRow.addView(addTile(dock.size(), true), tileParams(1f));

        // Circular wrap-around navigation for dock row
        if (dockRow.getChildCount() > 1) {
            final View first = dockRow.getChildAt(0);
            final View last = dockRow.getChildAt(dockRow.getChildCount() - 1);
            first.setOnKeyListener((v, keyCode, event) -> {
                if (event.getAction() == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                    last.requestFocus();
                    return true;
                }
                return false;
            });
            last.setOnKeyListener((v, keyCode, event) -> {
                if (event.getAction() == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                    first.requestFocus();
                    return true;
                }
                return false;
            });
        }

        // The grid always ends with the "Add" tile, right after the last app.
        gridBox.removeAllViews();
        LinearLayout row = null;
        int cells = gridCells();
        for (int i = 0; i < cells; i++) {
            if (i % columns == 0) {
                row = new LinearLayout(ctx);
                row.setWeightSum(columns);
                row.setGravity(Gravity.CENTER_HORIZONTAL);
                row.setClipChildren(false);
                row.setClipToPadding(false);
                gridBox.addView(row);
            }
            row.addView(i < grid.size() ? tile(grid.get(i), false, i, columns) : addTile(i, false), tileParams(1f));
        }

        // Circular wrap-around for each grid row
        for (int r = 0; r < gridBox.getChildCount(); r++) {
            View child = gridBox.getChildAt(r);
            if (child instanceof LinearLayout) {
                LinearLayout rRow = (LinearLayout) child;
                if (rRow.getChildCount() > 1) {
                    final View f = rRow.getChildAt(0);
                    final View l = rRow.getChildAt(rRow.getChildCount() - 1);
                    f.setOnKeyListener((v, keyCode, event) -> {
                        if (event.getAction() == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                            l.requestFocus();
                            return true;
                        }
                        return false;
                    });
                    l.setOnKeyListener((v, keyCode, event) -> {
                        if (event.getAction() == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                            f.requestFocus();
                            return true;
                        }
                        return false;
                    });
                }
            }
        }
    }

    /** Grid apps plus the trailing "Add" tile (which is in the first row while the list fits there). */
    private int gridCells() {
        return grid.isEmpty() && dock.size() < columns ? 0 : grid.size() + 1;
    }

    private LinearLayout.LayoutParams tileParams(float weight) {
        // 16:9 executive tiles sized cleanly from the active theme layout's canvas width and gutters.
        float rowDesignW = Math.max(1200f, 1920f - layoutSidePadDesign * 2f);
        float w = rowDesignW / Math.max(1, columns) - tileGutterHDesign * 2f;
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, UiKit.px(w * TILE_H / TILE_W), weight);
        lp.setMargins(UiKit.px(tileGutterHDesign), UiKit.px(tileGutterVDesign), UiKit.px(tileGutterHDesign), UiKit.px(tileGutterVDesign));
        return lp;
    }

    /** Resting pose on a gentle panoramic HUD arc that cradles the shelf without harsh downward tilt. */
    private float[] restPose(boolean inDock, int index, int count) {
        int col = inDock ? index : index % columns;
        int row = inDock ? 0 : index / columns + 1;
        int n = Math.max(1, rowCount(inDock, index));
        float mid = (n - 1) / 2f;
        float norm = n <= 1 ? 0 : (col - mid) / mid;
        float rotY = -norm * (spatial ? 11.5f : 5.0f);
        float rotX = spatial ? (-3.2f - Math.min(2, row) * 1.2f) : -1.2f;
        float z = (1f - norm * norm) * (spatial ? 8f : 4f) - (spatial ? 5f : 2f);
        float yArc = norm * norm * UiKit.pxf(spatial ? 3.5f : 1.5f);
        return new float[]{rotY, rotX, z, yArc};
    }

    /** How many tiles (apps and the "Add" tile) the row of this tile holds. */
    private int rowCount(boolean inDock, int index) {
        if (inDock) return dock.size() + (grid.isEmpty() && dock.size() < columns ? 1 : 0);
        int cells = gridCells(), rowStart = (index / columns) * columns;
        return Math.min(columns, cells - rowStart);
    }

    private View tile(final AppTileItem item, final boolean inDock, final int index, int count) {
        final FrameLayout frame = new FrameLayout(ctx);
        frame.setFocusable(true);
        frame.setClipChildren(false);
        frame.setClipToPadding(false);
        frame.setCameraDistance(ctx.getResources().getDisplayMetrics().density * 2800f);
        frame.setElevation(UiKit.pxf(18));
        frame.setTranslationZ(UiKit.pxf(12));

        final ImageView bloom = new ImageView(ctx);
        bloom.setScaleType(ImageView.ScaleType.FIT_XY);
        bloom.setAlpha(0f);
        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(
                UiKit.px(TILE_W) + Glow.padH(UiKit.px(BLOOM_PAD)) * 2, UiKit.px(TILE_H) + UiKit.px(BLOOM_PAD) * 2, Gravity.CENTER);
        blp.setMargins(-Glow.padH(UiKit.px(BLOOM_PAD)), -UiKit.px(BLOOM_PAD), -Glow.padH(UiKit.px(BLOOM_PAD)), -UiKit.px(BLOOM_PAD));
        frame.addView(bloom, blp);

        // Artwork and bevel are cached together as one GPU texture; the bloom stays outside the layer
        // because it spreads beyond the tile. Moving the shelf then costs one quad per tile.
        final FrameLayout face = new FrameLayout(ctx);
        final ImageView art = new ImageView(ctx);
        art.setScaleType(ImageView.ScaleType.FIT_XY);
        art.setImageDrawable(item.bannerDrawable);
        face.addView(art, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        if (item.bannerFocusedDrawable != null && item.bannerFocusedDrawable != item.bannerDrawable) {
            final ImageView artFocused = new ImageView(ctx);
            artFocused.setTag("art_focused");
            artFocused.setScaleType(ImageView.ScaleType.FIT_XY);
            artFocused.setImageDrawable(item.bannerFocusedDrawable);
            artFocused.setAlpha(0f);
            face.addView(artFocused, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
        final GlassBevelView bevel = new GlassBevelView(ctx, UiKit.pxf(22), false);
        face.addView(bevel, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Apple tvOS / flow-launcher-tv diagonal specular glass sheen that sweeps across on focus
        final View sheen = new View(ctx) {
            private final android.graphics.Paint sp = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            private int lastW;

            @Override
            protected void onDraw(android.graphics.Canvas c) {
                int w = getWidth(), h = getHeight();
                if (w <= 0 || h <= 0) return;
                if (w != lastW) {
                    lastW = w;
                    sp.setShader(new android.graphics.LinearGradient(
                            0, 0, w * 0.85f, h,
                            new int[]{Color.TRANSPARENT, Color.argb(46, 255, 255, 255), Color.argb(18, 255, 255, 255), Color.TRANSPARENT},
                            new float[]{0f, 0.42f, 0.58f, 1f},
                            android.graphics.Shader.TileMode.CLAMP));
                }
                c.drawRoundRect(0, 0, w, h, UiKit.pxf(22), UiKit.pxf(22), sp);
            }
        };
        sheen.setTag("flow_sheen");
        sheen.setAlpha(0f);
        face.addView(sheen, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        face.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        face.setAlpha(0.90f);
        face.setElevation(UiKit.pxf(10));
        frame.addView(face, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        final float[] rest = restPose(inDock, index, count);
        frame.setRotationY(rest[0]);
        frame.setRotationX(rest[1]);
        frame.setTranslationZ(rest[2]);
        frame.setTranslationY(rest[3]);
        boolean carried = moving != null && moving.packageName.equals(item.packageName);
        if (carried) {
            applyFocus(frame, bloom, face, item, true, rest);
            bevel.setFocusedState(true);
        }

        frame.setOnFocusChangeListener((v, has) -> {
            if (moving != null && !carried) return;
            if (has) com.cinetv.launcher.device.SystemAudio.tick(ctx);
            applyFocus(frame, bloom, face, item, has, rest);
            bevel.setFocusedState(has);
            if (has) host.onTileFocused(v, item.neonColor);
        });
        final boolean[] longPressed = {false};
        final Runnable longPress = () -> {
            longPressed[0] = true;
            host.showActions(item, inDock, index, frame);
        };
        frame.setOnLongClickListener(v -> {
            longPressed[0] = true;
            host.showActions(item, inDock, index, frame);
            return true;
        });
        frame.setOnClickListener(v -> {
            if (longPressed[0]) {
                longPressed[0] = false;
                return;
            }
            com.cinetv.launcher.device.SystemAudio.click(ctx);
            UiKit.pressBounce(frame, () -> host.onLaunch(item));
        });

        frame.setOnKeyListener((v, keyCode, e) -> {
            if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER) {
                if (e.getAction() == KeyEvent.ACTION_DOWN) {
                    if (e.getRepeatCount() == 0) {
                        longPressed[0] = false;
                        handler.postDelayed(longPress, 450);
                    } else if (e.getRepeatCount() >= 4 || (e.getFlags() & KeyEvent.FLAG_LONG_PRESS) != 0) {
                        if (!longPressed[0]) {
                            handler.removeCallbacks(longPress);
                            longPress.run();
                        }
                        return true;
                    }
                } else if (e.getAction() == KeyEvent.ACTION_UP) {
                    handler.removeCallbacks(longPress);
                    if (longPressed[0]) {
                        handler.postDelayed(() -> longPressed[0] = false, 250);
                        return true;
                    }
                }
                return longPressed[0];
            }
            if (keyCode == KeyEvent.KEYCODE_MENU && e.getAction() == KeyEvent.ACTION_DOWN) {
                host.showActions(item, inDock, index, frame);
                return true;
            }
            if (e.getAction() != KeyEvent.ACTION_DOWN || moving != null) return false;
            if (e.getRepeatCount() > 0 && (keyCode == KeyEvent.KEYCODE_DPAD_DOWN || keyCode == KeyEvent.KEYCODE_DPAD_UP)) {
                return true;
            }
            return navigate(keyCode, inDock, index);
        });
        return frame;
    }

    private final float[] focusTiltTmp = new float[2];

    private void applyFocus(View frame, ImageView bloom, View art, AppTileItem item, boolean has, float[] rest) {
        int ms = Math.max(MotionChoreographer.reduced(ctx) ? 90 : 360, PerformanceProfile.animationMs(ctx, 420));
        bloom.animate().cancel();
        if (has) {
            bloom.setImageBitmap(Glow.bloom(UiKit.px(TILE_W), UiKit.px(TILE_H), UiKit.px(BLOOM_PAD), UiKit.pxf(32), item.neonColor));
            bloom.animate().alpha(UiKit.isLight() ? 0.14f : 0.24f).setDuration(ms).setInterpolator(MotionChoreographer.EASE_SILK).start();
        } else {
            bloom.animate().alpha(0f).setDuration(ms).setInterpolator(MotionChoreographer.EASE_SILK)
                    .withEndAction(() -> { if (!frame.hasFocus()) bloom.setImageDrawable(null); }).start();
        }
        art.animate().cancel();
        art.animate().alpha(has ? 1f : 0.90f).setDuration(ms).setInterpolator(MotionChoreographer.EASE_SILK).start();
        if (art instanceof ViewGroup) {
            View focusedArt = ((ViewGroup) art).findViewWithTag("art_focused");
            if (focusedArt != null) {
                focusedArt.animate().cancel();
                focusedArt.animate().alpha(has ? 1f : 0f).setDuration(ms).setInterpolator(MotionChoreographer.EASE_SILK).start();
            }
            View sheen = ((ViewGroup) art).findViewWithTag("flow_sheen");
            if (sheen != null) {
                sheen.animate().cancel();
                if (has) {
                    sheen.setTranslationX(-UiKit.pxf(38));
                    sheen.animate().alpha(0.68f).translationX(UiKit.pxf(18)).setDuration(ms + 200).setInterpolator(MotionChoreographer.EASE_SILK).start();
                } else {
                    sheen.animate().alpha(0f).translationX(0f).setDuration(ms).setInterpolator(MotionChoreographer.EASE_SILK).start();
                }
            }
        }
        pushNeighbours(frame, has, ms);
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            if (has) {
                frame.setOutlineSpotShadowColor(SpatialOptics.tintedShadowColor(item.neonColor, 220));
                frame.setOutlineAmbientShadowColor(SpatialOptics.tintedShadowColor(item.neonColor, 175));
            } else {
                frame.setOutlineSpotShadowColor(Color.argb(185, 0, 0, 0));
                frame.setOutlineAmbientShadowColor(Color.argb(120, 0, 0, 0));
            }
        }
        float focusRotY = 0f;
        float focusRotX = 0f;
        if (has && !MotionChoreographer.reduced(ctx)) {
            SpatialOptics.focusTiltDegrees(SpatialOptics.focusNx(), SpatialOptics.focusNy(), 2.6f, focusTiltTmp);
            focusRotX = focusTiltTmp[0];
            focusRotY = focusTiltTmp[1];
        }
        frame.animate().cancel();
        frame.animate().scaleX(has ? 1.085f : 1f).scaleY(has ? 1.085f : 1f)
                .rotationY(has ? focusRotY : rest[0]).rotationX(has ? focusRotX : rest[1])
                .translationY(has ? -UiKit.pxf(12) : rest[3]).translationZ(has ? UiKit.pxf(46) : rest[2])
                .setDuration(has ? ms : Math.round(ms * 0.92f))
                .setInterpolator(MotionChoreographer.EASE_SILK).start();
    }

    /** The focused tile grows; its row-mates move aside smoothly without abrupt snaps. */
    private void pushNeighbours(View tile, boolean has, int ms) {
        if (!(tile.getParent() instanceof ViewGroup)) return;
        ViewGroup row = (ViewGroup) tile.getParent();
        int at = row.indexOfChild(tile);
        float shift = tile.getWidth() * 0.045f + UiKit.pxf(5);
        for (int i = 0; i < row.getChildCount(); i++) {
            View n = row.getChildAt(i);
            if (n == tile) continue;
            n.animate().cancel();
            n.animate().translationX(has ? (i < at ? -shift : shift) : 0f)
                    .setDuration(ms).setInterpolator(MotionChoreographer.EASE_SILK).start();
        }
    }

    private View addTile(final int index, final boolean inDock) {
        final FrameLayout frame = new FrameLayout(ctx);
        frame.setFocusable(true);
        frame.setClipChildren(false);
        frame.setClipToPadding(false);
        frame.setCameraDistance(ctx.getResources().getDisplayMetrics().density * 2800f);

        final ImageView bloom = new ImageView(ctx);
        bloom.setScaleType(ImageView.ScaleType.FIT_XY);
        bloom.setAlpha(0f);
        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(
                UiKit.px(TILE_W) + Glow.padH(UiKit.px(BLOOM_PAD)) * 2, UiKit.px(TILE_H) + UiKit.px(BLOOM_PAD) * 2, Gravity.CENTER);
        blp.setMargins(-Glow.padH(UiKit.px(BLOOM_PAD)), -UiKit.px(BLOOM_PAD), -Glow.padH(UiKit.px(BLOOM_PAD)), -UiKit.px(BLOOM_PAD));
        frame.addView(bloom, blp);

        final FrameLayout face = new FrameLayout(ctx);
        final ImageView art = new ImageView(ctx);
        art.setScaleType(ImageView.ScaleType.FIT_XY);
        art.setImageDrawable(AppArtwork.createAddCard(ctx));
        face.addView(art, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        final GlassBevelView bevel = new GlassBevelView(ctx, UiKit.pxf(22), false);
        face.addView(bevel, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        face.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        face.setAlpha(0.90f);
        frame.addView(face, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        final float[] rest = restPose(inDock, index, columns);
        frame.setRotationY(rest[0]);
        frame.setRotationX(rest[1]);
        frame.setTranslationZ(rest[2]);
        frame.setTranslationY(rest[3]);

        final int neonColor = Color.parseColor("#CBD5E1");

        frame.setOnFocusChangeListener((v, has) -> {
            int ms = Math.max(MotionChoreographer.reduced(ctx) ? 80 : 280, PerformanceProfile.animationMs(ctx, 330));
            if (has) {
                bloom.setImageBitmap(Glow.bloom(UiKit.px(TILE_W), UiKit.px(TILE_H), UiKit.px(BLOOM_PAD), UiKit.pxf(32), neonColor));
                bloom.animate().alpha(UiKit.isLight() ? 0.12f : 0.22f).setDuration(ms).setInterpolator(MotionChoreographer.EASE_OUT_EXPO).start();
            } else {
                bloom.animate().alpha(0f).setDuration(ms).setInterpolator(MotionChoreographer.EASE_OUT_EXPO).withEndAction(() -> bloom.setImageDrawable(null)).start();
            }
            bevel.setFocusedState(has);
            face.animate().alpha(has ? 1f : 0.90f).setDuration(ms).setInterpolator(MotionChoreographer.EASE_OUT_EXPO).start();
            pushNeighbours(frame, has, ms);
            frame.animate().scaleX(has ? 1.07f : 1f).scaleY(has ? 1.07f : 1f)
                    .rotationY(has ? 0f : rest[0]).rotationX(has ? 0f : rest[1])
                    .translationY(has ? -UiKit.pxf(10) : rest[3]).translationZ(has ? UiKit.pxf(40) : rest[2])
                    .setDuration(ms).setInterpolator(MotionChoreographer.EASE_OUT_EXPO).start();
            if (has) {
                com.cinetv.launcher.device.SystemAudio.tick(ctx);
                host.onTileFocused(v, neonColor);
            }
        });
        frame.setOnClickListener(v -> {
            com.cinetv.launcher.device.SystemAudio.click(ctx);
            host.onAddToDock();
        });
        frame.setOnKeyListener((v, keyCode, e) -> {
            if (e.getAction() != KeyEvent.ACTION_DOWN || moving != null) return false;
            if (e.getRepeatCount() > 0 && (keyCode == KeyEvent.KEYCODE_DPAD_DOWN || keyCode == KeyEvent.KEYCODE_DPAD_UP)) {
                return true;
            }
            return navigate(keyCode, inDock, index);
        });
        return frame;
    }

    /** Wrap-around navigation inside the dock and grid; up from the dock goes to the shelf. */
    private boolean navigate(int keyCode, boolean inDock, int index) {
        if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT
                || keyCode == KeyEvent.KEYCODE_DPAD_UP || keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
            lastNavKey = keyCode;
            lastNavAt = android.os.SystemClock.uptimeMillis();
        }
        if (inDock) {
            int n = dockRow.getChildCount();
            if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT && index == 0) { dockRow.getChildAt(n - 1).requestFocus(); return true; }
            if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT && index == n - 1) { dockRow.getChildAt(0).requestFocus(); return true; }
            if (keyCode == KeyEvent.KEYCODE_DPAD_UP) { host.onEdgeUp(); return true; }
            if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                host.onShowAllApps();
                return true;
            }
            return false;
        }
        int col = index % columns, cells = gridCells();
        if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT && col == 0) { focusGrid(Math.min(index + columns - 1, cells - 1)); return true; }
        if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT && (col == columns - 1 || index == cells - 1)) { focusGrid(index - col); return true; }
        if (keyCode == KeyEvent.KEYCODE_DPAD_UP && index < columns) {
            if (dockRow.getChildCount() == 0) host.onEdgeUp();
            else focusDock(Math.min(col, dockRow.getChildCount() - 1));
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN && index + columns >= cells) {
            if (index + columns < ((cells + columns - 1) / columns) * columns) { focusGrid(cells - 1); return true; }
            return true;
        }
        return false;
    }

    private void focusGrid(int flat) {
        int row = flat / columns, col = flat % columns;
        if (row < gridBox.getChildCount()) {
            ViewGroup r = (ViewGroup) gridBox.getChildAt(row);
            if (col < r.getChildCount()) r.getChildAt(col).requestFocus();
        }
    }

    // ---- move mode --------------------------------------------------------------------------------

    public void startMove(AppTileItem item, boolean inDock, int index) {
        moving = item;
        movingInDock = inDock;
        movingIndex = index;
        render();
        refocusMoving();
    }

    public void stopMove() {
        if (moving == null) return;
        moving = null;
        AppCatalog.saveOrder(ctx, dock, grid);
        render();
        host.onOrderChanged();
    }

    /** Arrow keys while carrying a tile, through the one list. Returns true when consumed. */
    public boolean handleMoveKey(int keyCode) {
        if (moving == null) return false;
        java.util.ArrayList<AppTileItem> all = new java.util.ArrayList<>(dock);
        all.addAll(grid);
        int at = movingInDock ? movingIndex : dock.size() + movingIndex;
        int target = at;
        switch (keyCode) {
            case KeyEvent.KEYCODE_DPAD_LEFT: target = at - 1; break;
            case KeyEvent.KEYCODE_DPAD_RIGHT: target = at + 1; break;
            case KeyEvent.KEYCODE_DPAD_UP: target = at - columns; break;
            case KeyEvent.KEYCODE_DPAD_DOWN: target = Math.min(all.size() - 1, at + columns); break;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_BACK:
                stopMove();
                return true;
            default:
                return true;
        }
        if (target >= 0 && target < all.size() && target != at) {
            AppTileItem item = all.remove(at);
            all.add(target, item);
            at = target;
        }
        dock = new java.util.ArrayList<>(all);
        grid = new java.util.ArrayList<>();
        rebalance();
        movingInDock = at < dock.size();
        movingIndex = movingInDock ? at : at - dock.size();
        render();
        refocusMoving();
        return true;
    }

    private void refocusMoving() {
        handler.post(() -> {
            if (movingInDock) focusDock(movingIndex);
            else focusGrid(movingIndex);
        });
    }

    /** An app added to Home goes to the end of the list, in the first free place. */
    public void addToDock(AppTileItem item) {
        dock.remove(item);
        grid.remove(item);
        grid.add(item);
        rebalance();
        AppCatalog.saveOrder(ctx, dock, grid);
        render();
    }

    public List<AppTileItem> dockItems() { return dock; }
    public List<AppTileItem> gridItems() { return grid; }
}
