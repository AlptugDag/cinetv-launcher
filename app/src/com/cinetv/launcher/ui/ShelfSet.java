package com.cinetv.launcher.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ComposeShader;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.Shader;
import android.view.View;

import com.cinetv.launcher.service.Prefs;

/**
 * Solid, opaque furniture grounding the DVD cases for each room theme.
 * Completely opaque (no transparency); cases rest solidly on the shelf deck.
 * Renders entirely behind the cases (BACK_Z), so the shelf nosing never clips or passes in front of any DVD case.
 */
final class ShelfSet {
    static final float BACK_Z = -50f;

    static final float FRONT_Z = 220f;

    private ShelfSet() {}

    static View back(Context ctx, String scene, int caseW, float caseH) {
        return new Layer(ctx, scene, caseW, caseH);
    }

    static View front(Context ctx, String scene, int caseW, float caseH) {
        return new FrontFrame(ctx, scene);
    }

    /** The room's light on the cases: tailored cinematic lighting grade per theme. */
    static android.graphics.ColorMatrix grade(String scene) {
        if ("redcarpet".equals(scene)) {
            return new android.graphics.ColorMatrix(new float[]{
                    1.12f, 0.02f, 0f, 0, 10,
                    0.01f, 0.94f, 0.01f, 0, 3,
                    0f, 0.02f, 0.88f, 0, -2,
                    0, 0, 0, 1, 0});
        }
        if ("cinema".equals(scene)) {
            return new android.graphics.ColorMatrix(new float[]{
                    1.04f, 0.06f, 0f, 0, 8,
                    0.02f, 0.92f, 0.02f, 0, 6,
                    0f, 0.02f, 0.74f, 0, -8,
                    0, 0, 0, 1, 0});
        }
        if ("neon".equals(scene)) {
            return new android.graphics.ColorMatrix(new float[]{
                    1.08f, 0.02f, 0.04f, 0, 12,
                    0.01f, 0.92f, 0.02f, 0, -2,
                    0.04f, 0.02f, 1.12f, 0, 14,
                    0, 0, 0, 1, 0});
        }
        if ("metal".equals(scene)) {
            return new android.graphics.ColorMatrix(new float[]{
                    1.02f, 0.02f, 0.02f, 0, 2,
                    0.02f, 1.02f, 0.02f, 0, 2,
                    0.02f, 0.02f, 1.06f, 0, 6,
                    0, 0, 0, 1, 0});
        }
        if ("glass".equals(scene)) {
            return new android.graphics.ColorMatrix(new float[]{
                    0.96f, 0.02f, 0.02f, 0, 0,
                    0.01f, 0.98f, 0.03f, 0, 3,
                    0.02f, 0.04f, 1.08f, 0, 10,
                    0, 0, 0, 1, 0});
        }
        if ("closet".equals(scene)) {
            return new android.graphics.ColorMatrix(new float[]{
                    0.98f, 0.02f, 0.02f, 0, 3,
                    0.01f, 0.98f, 0.02f, 0, 4,
                    0.01f, 0.02f, 1.00f, 0, 4,
                    0, 0, 0, 1, 0});
        }
        return null;
    }

    static final class Layer extends View {
        private final String scene;
        private final int caseW;
        private final float caseH;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int[] loc = new int[2];
        private boolean spatial;

        private float[] ptsX = new float[32];
        private float[] ptsY = new float[32];
        private int ptCount = 0;

        private final Path deckPath = new Path();
        private final Path wallShadowPath = new Path();
        private final Path rimPath = new Path();
        private final Path fasciaPath = new Path();
        private final Path moldingPath = new Path();
        private final Path undercutPath = new Path();
        private final Path dropShadowPath = new Path();
        private final Path contactShadowPath = new Path();
        private final Path grain1Path = new Path();
        private final Path grain2Path = new Path();
        private final Path grain3Path = new Path();
        private final Path refractionPath = new Path();
        private final Path neonTubePath = new Path();

        private float cachedW = -1, cachedH = -1, cachedLb = -1, cachedRb = -1, cachedDeckD = -1, cachedNosingH = -1;
        private int cachedPtCount = -1;
        private boolean shadersDirty = true;
        private float cachedMinFloor, cachedMaxFloor, cachedCenterFloor;
        private float cachedLocX = Float.NaN;

        // Cached shaders — rebuilt only when layout/curve changes (zero per-frame allocations in onDraw)
        private Shader wallGradShader;
        private Shader deckComposeShader;
        private Shader grainGradShader;
        private Shader refractionGradShader;
        private Shader contactGradShader;
        private Shader rimGradShader;
        private Shader apexGradShader;
        private Shader faceComposeShader;
        private Shader moldingGradShader;
        private Shader undercutGradShader;
        private Shader neonWideShader, neonMidShader, neonCoreShader;
        private Shader dropShadowGradShader;
        private Shader underSpotShader, centerSpotShader;
        private Shader rearAlcoveShader;
        private Shader corbelBodyShader, corbelRimShader, floorCastShader;
        private int focusBounceColor = 0;
        private float focusBounceStrength = 0f;
        private Shader focusBounceShader;
        private int cachedBounceColor = 0;
        private float cachedBounceCenter = -1f, cachedBounceW = -1f;

        Layer(Context ctx, String scene, int caseW, float caseH) {
            super(ctx);
            this.scene = scene;
            this.caseW = caseW;
            this.caseH = caseH;
            this.spatial = false;
            setTranslationZ(BACK_Z);
            setFocusable(false);
            setClickable(false);
            setLayerType(LAYER_TYPE_NONE, null);
        }

        public void setSpatial(boolean on) {
            if (this.spatial) {
                this.spatial = false;
                cachedW = -1;
                shadersDirty = true;
                invalidate();
            }
        }

        /** Casts a soft reflected color bounce pool from the focused DVD cover onto the physical shelf deck. */
        public void setFocusBounce(int accentColor, float strength) {
            int clean = accentColor & 0x00FFFFFF;
            float clamped = Math.max(0f, Math.min(1f, strength));
            if (clean == focusBounceColor && Math.abs(clamped - focusBounceStrength) < 0.02f) return;
            focusBounceColor = clean;
            focusBounceStrength = clamped;
            invalidate();
        }

        @Override
        protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
            super.onLayout(changed, left, top, right, bottom);
            if (changed) {
                cachedLocX = Float.NaN;
                cachedW = -1;
                shadersDirty = true;
            }
        }

        public void setCurvePoints(float[] xs, float[] ys, int count) {
            if (count < 2) return;
            if (ptsX.length < count) {
                ptsX = new float[count + 8];
                ptsY = new float[count + 8];
            }
            System.arraycopy(xs, 0, ptsX, 0, count);
            System.arraycopy(ys, 0, ptsY, 0, count);
            this.ptCount = count;
            cachedW = -1; // force path & shader rebuild
            shadersDirty = true;
            invalidate();
        }

        private float resolveLocX() {
            if (Float.isNaN(cachedLocX)) {
                getLocationOnScreen(loc);
                cachedLocX = loc[0];
            }
            return cachedLocX;
        }

        private float leftBleed() {
            float lx = resolveLocX();
            return Math.max(UiKit.pxf(300), Math.max(0f, lx) + UiKit.pxf(160));
        }

        private float rightBleed() {
            float lx = resolveLocX();
            float screenW = getResources().getDisplayMetrics().widthPixels;
            float r = screenW - (lx + getWidth());
            return Math.max(UiKit.pxf(300), Math.max(0f, r) + UiKit.pxf(160));
        }

        private final float[] tmpDeckBackY = new float[128];
        private final float[] tmpWallShadowY = new float[128];
        private final float[] tmpNosingBotY = new float[128];
        private final float[] tmpDropShadowY = new float[128];
        private final float[] tmpContactShadowY = new float[128];
        private final float[] tmpMoldingY = new float[128];
        private final float[] tmpGrain1Y = new float[128];
        private final float[] tmpGrain2Y = new float[128];
        private final float[] tmpGrain3Y = new float[128];
        private final float[] tmpRefractionY = new float[128];

        private void buildSmoothCurveForward(Path path, float[] xs, float[] ys, int count) {
            if (count < 2) return;
            path.moveTo(xs[0], ys[0]);
            for (int i = 0; i < count - 1; i++) {
                float p0x = i > 0 ? xs[i - 1] : xs[0] - (xs[1] - xs[0]);
                float p0y = i > 0 ? ys[i - 1] : ys[0] - (ys[1] - ys[0]);
                float p1x = xs[i];
                float p1y = ys[i];
                float p2x = xs[i + 1];
                float p2y = ys[i + 1];
                float p3x = i < count - 2 ? xs[i + 2] : xs[count - 1] + (xs[count - 1] - xs[count - 2]);
                float p3y = i < count - 2 ? ys[i + 2] : ys[count - 1] + (ys[count - 1] - ys[count - 2]);

                float cp1x = p1x + (p2x - p0x) / 6f;
                float cp1y = p1y + (p2y - p0y) / 6f;
                float cp2x = p2x - (p3x - p1x) / 6f;
                float cp2y = p2y - (p3y - p1y) / 6f;
                path.cubicTo(cp1x, cp1y, cp2x, cp2y, p2x, p2y);
            }
        }

        private void buildSmoothCurveReverse(Path path, float[] xs, float[] ys, int count) {
            if (count < 2) return;
            for (int i = count - 1; i > 0; i--) {
                float p0x = i < count - 1 ? xs[i + 1] : xs[count - 1] + (xs[count - 1] - xs[count - 2]);
                float p0y = i < count - 1 ? ys[i + 1] : ys[count - 1] + (ys[count - 1] - ys[count - 2]);
                float p1x = xs[i];
                float p1y = ys[i];
                float p2x = xs[i - 1];
                float p2y = ys[i - 1];
                float p3x = i > 1 ? xs[i - 2] : xs[0] - (xs[1] - xs[0]);
                float p3y = i > 1 ? ys[i - 2] : ys[0] - (ys[1] - ys[0]);

                float cp1x = p1x + (p2x - p0x) / 6f;
                float cp1y = p1y + (p2y - p0y) / 6f;
                float cp2x = p2x - (p3x - p1x) / 6f;
                float cp2y = p2y - (p3y - p1y) / 6f;
                path.cubicTo(cp1x, cp1y, cp2x, cp2y, p2x, p2y);
            }
        }

        private boolean ensurePaths(float w, float h, float lb, float rb, float deckDepth, float nosingH) {
            if (w == cachedW && h == cachedH && lb == cachedLb && rb == cachedRb
                    && deckDepth == cachedDeckD && nosingH == cachedNosingH
                    && ptCount == cachedPtCount) {
                return false;
            }
            cachedW = w; cachedH = h; cachedLb = lb; cachedRb = rb;
            cachedDeckD = deckDepth; cachedNosingH = nosingH;
            cachedPtCount = ptCount;
            shadersDirty = true;

            float shadowH = UiKit.pxf(24);
            float contactH = UiKit.pxf(8);
            float wallShadowH = UiKit.pxf(14);

            deckPath.reset();
            wallShadowPath.reset();
            rimPath.reset();
            fasciaPath.reset();
            moldingPath.reset();
            undercutPath.reset();
            dropShadowPath.reset();
            contactShadowPath.reset();
            grain1Path.reset();
            grain2Path.reset();
            grain3Path.reset();
            refractionPath.reset();
            neonTubePath.reset();

            if (ptCount < 2) {
                float fl = h * 0.78f;
                cachedMinFloor = fl;
                cachedMaxFloor = fl;
                cachedCenterFloor = fl;
                float startX = -lb, endX = w + rb;
                wallShadowPath.addRect(startX, fl - deckDepth - wallShadowH, endX, fl - deckDepth, Path.Direction.CW);
                deckPath.addRect(startX, fl - deckDepth, endX, fl, Path.Direction.CW);
                rimPath.moveTo(startX, fl); rimPath.lineTo(endX, fl);
                fasciaPath.addRect(startX, fl, endX, fl + nosingH, Path.Direction.CW);
                moldingPath.moveTo(startX, fl + nosingH - UiKit.pxf(2.0f)); moldingPath.lineTo(endX, fl + nosingH - UiKit.pxf(2.0f));
                undercutPath.moveTo(startX, fl + nosingH); undercutPath.lineTo(endX, fl + nosingH);
                dropShadowPath.addRect(startX, fl + nosingH, endX, fl + nosingH + shadowH, Path.Direction.CW);
                contactShadowPath.addRect(startX, fl - contactH, endX, fl, Path.Direction.CW);
                grain1Path.moveTo(startX, fl - deckDepth * 0.72f); grain1Path.lineTo(endX, fl - deckDepth * 0.72f);
                grain2Path.moveTo(startX, fl - deckDepth * 0.46f); grain2Path.lineTo(endX, fl - deckDepth * 0.46f);
                grain3Path.moveTo(startX, fl - deckDepth * 0.22f); grain3Path.lineTo(endX, fl - deckDepth * 0.22f);
                refractionPath.moveTo(startX, fl - deckDepth * 0.10f); refractionPath.lineTo(endX, fl - deckDepth * 0.10f);
                neonTubePath.moveTo(startX, fl + nosingH + UiKit.pxf(1.0f)); neonTubePath.lineTo(endX, fl + nosingH + UiKit.pxf(1.0f));
                return true;
            }

            float minF = ptsY[0], maxF = ptsY[0];
            float maxDist = Math.max(1f, w * 0.5f + Math.max(lb, rb));
            for (int i = 0; i < ptCount; i++) {
                if (ptsY[i] < minF) minF = ptsY[i];
                if (ptsY[i] > maxF) maxF = ptsY[i];
                float dX = Math.abs(ptsX[i] - w * 0.5f);
                float norm = Math.min(1f, dX / maxDist);
                float persp = 1.0f - 0.65f * (norm * norm);

                float curDeckD = deckDepth * (0.32f + 0.68f * persp);
                float curNosingH = nosingH * (0.42f + 0.58f * persp);
                float curShadowH = shadowH * (0.45f + 0.55f * persp);
                float curContactH = contactH * (0.40f + 0.60f * persp);
                float curWallShadowH = wallShadowH * (0.45f + 0.55f * persp);

                tmpDeckBackY[i] = ptsY[i] - curDeckD;
                tmpWallShadowY[i] = tmpDeckBackY[i] - curWallShadowH;
                tmpNosingBotY[i] = ptsY[i] + curNosingH;
                tmpMoldingY[i] = ptsY[i] + curNosingH - UiKit.pxf(2.0f);
                tmpDropShadowY[i] = tmpNosingBotY[i] + curShadowH;
                tmpContactShadowY[i] = ptsY[i] - curContactH;

                tmpGrain1Y[i] = ptsY[i] - curDeckD * 0.74f;
                tmpGrain2Y[i] = ptsY[i] - curDeckD * 0.48f;
                tmpGrain3Y[i] = ptsY[i] - curDeckD * 0.24f;
                tmpRefractionY[i] = ptsY[i] - curDeckD * 0.12f;
            }
            cachedMinFloor = minF;
            cachedMaxFloor = maxF;
            cachedCenterFloor = ptsY[ptCount / 2];

            // Wall contact shadow
            wallShadowPath.moveTo(ptsX[0], tmpWallShadowY[0]);
            buildSmoothCurveForward(wallShadowPath, ptsX, tmpWallShadowY, ptCount);
            wallShadowPath.lineTo(ptsX[ptCount - 1], tmpDeckBackY[ptCount - 1]);
            buildSmoothCurveReverse(wallShadowPath, ptsX, tmpDeckBackY, ptCount);
            wallShadowPath.close();

            // 1. Deck polygon
            deckPath.moveTo(ptsX[0], tmpDeckBackY[0]);
            buildSmoothCurveForward(deckPath, ptsX, tmpDeckBackY, ptCount);
            deckPath.lineTo(ptsX[ptCount - 1], ptsY[ptCount - 1]);
            buildSmoothCurveReverse(deckPath, ptsX, ptsY, ptCount);
            deckPath.close();

            // 2. Rim catch line
            rimPath.moveTo(ptsX[0], ptsY[0]);
            buildSmoothCurveForward(rimPath, ptsX, ptsY, ptCount);

            // 3. Fascia nosing
            fasciaPath.moveTo(ptsX[0], ptsY[0]);
            buildSmoothCurveForward(fasciaPath, ptsX, ptsY, ptCount);
            fasciaPath.lineTo(ptsX[ptCount - 1], tmpNosingBotY[ptCount - 1]);
            buildSmoothCurveReverse(fasciaPath, ptsX, tmpNosingBotY, ptCount);
            fasciaPath.close();

            // 4. Molding line
            moldingPath.moveTo(ptsX[0], tmpMoldingY[0]);
            buildSmoothCurveForward(moldingPath, ptsX, tmpMoldingY, ptCount);

            // 5. Undercut line
            undercutPath.moveTo(ptsX[0], tmpNosingBotY[0]);
            buildSmoothCurveForward(undercutPath, ptsX, tmpNosingBotY, ptCount);

            // 6. Drop shadow polygon
            dropShadowPath.moveTo(ptsX[0], tmpNosingBotY[0]);
            buildSmoothCurveForward(dropShadowPath, ptsX, tmpNosingBotY, ptCount);
            dropShadowPath.lineTo(ptsX[ptCount - 1], tmpDropShadowY[ptCount - 1]);
            buildSmoothCurveReverse(dropShadowPath, ptsX, tmpDropShadowY, ptCount);
            dropShadowPath.close();

            // 7. Contact shadow under DVD cases
            contactShadowPath.moveTo(ptsX[0], tmpContactShadowY[0]);
            buildSmoothCurveForward(contactShadowPath, ptsX, tmpContactShadowY, ptCount);
            contactShadowPath.lineTo(ptsX[ptCount - 1], ptsY[ptCount - 1]);
            buildSmoothCurveReverse(contactShadowPath, ptsX, ptsY, ptCount);
            contactShadowPath.close();

            // 8. Procedural grain & refraction paths
            grain1Path.moveTo(ptsX[0], tmpGrain1Y[0]);
            buildSmoothCurveForward(grain1Path, ptsX, tmpGrain1Y, ptCount);

            grain2Path.moveTo(ptsX[0], tmpGrain2Y[0]);
            buildSmoothCurveForward(grain2Path, ptsX, tmpGrain2Y, ptCount);

            grain3Path.moveTo(ptsX[0], tmpGrain3Y[0]);
            buildSmoothCurveForward(grain3Path, ptsX, tmpGrain3Y, ptCount);

            refractionPath.moveTo(ptsX[0], tmpRefractionY[0]);
            buildSmoothCurveForward(refractionPath, ptsX, tmpRefractionY, ptCount);

            neonTubePath.moveTo(ptsX[0], tmpNosingBotY[0] + UiKit.pxf(1.0f));
            buildSmoothCurveForward(neonTubePath, ptsX, tmpNosingBotY, ptCount);
            return true;
        }

        private void rebuildShaders(int w, float startX, float endX, float deckDepth, float nosingH,
                                    int[] deckColors, float[] deckPos,
                                    int rimColor, int rimApexColor,
                                    int[] faceColors, float[] facePos,
                                    int moldingColor, int undercutColor,
                                    int spotColor, int contactShadowColor,
                                    int grainColor, boolean isGlass, boolean isNeon) {
            float minFloor = cachedMinFloor;
            float maxFloor = cachedMaxFloor;
            float flCenter = cachedCenterFloor;

            boolean lightShelf = "closet".equals(scene);
            int edgeDim = lightShelf ? Color.argb(255, 206, 202, 194) : Color.argb(255, 118, 120, 126);
            int midDim = lightShelf ? Color.argb(255, 236, 233, 226) : Color.argb(255, 214, 214, 220);
            Shader hDimMask = new LinearGradient(
                    startX, 0, endX, 0,
                    new int[]{edgeDim, midDim, Color.WHITE, midDim, edgeDim},
                    new float[]{0f, 0.28f, 0.5f, 0.72f, 1f},
                    Shader.TileMode.CLAMP);

            wallGradShader = new LinearGradient(0, minFloor - deckDepth - UiKit.pxf(14), 0, minFloor - deckDepth,
                    Color.TRANSPARENT, lightShelf ? Color.argb(74, 34, 32, 30) : Color.argb(158, 0, 0, 0), Shader.TileMode.CLAMP);

            Shader deckV = new LinearGradient(0, minFloor - deckDepth, 0, maxFloor,
                    deckColors, deckPos, Shader.TileMode.CLAMP);
            deckComposeShader = new ComposeShader(deckV, hDimMask, PorterDuff.Mode.MULTIPLY);

            grainGradShader = grainColor != 0
                    ? new LinearGradient(startX, 0, endX, 0,
                        new int[]{Color.TRANSPARENT, grainColor, Color.TRANSPARENT},
                        new float[]{0.1f, 0.5f, 0.9f}, Shader.TileMode.CLAMP)
                    : null;

            refractionGradShader = isGlass
                    ? new LinearGradient(startX, 0, endX, 0,
                        new int[]{
                                Color.argb(46, 56, 189, 248),
                                Color.argb(175, 224, 242, 254),
                                Color.argb(145, 244, 198, 255),
                                Color.argb(46, 56, 189, 248)
                        },
                        new float[]{0.05f, 0.44f, 0.62f, 0.95f}, Shader.TileMode.CLAMP)
                    : null;

            contactGradShader = contactShadowColor != 0
                    ? new LinearGradient(0, minFloor - UiKit.pxf(8), 0, maxFloor,
                        Color.TRANSPARENT, contactShadowColor, Shader.TileMode.CLAMP)
                    : null;

            float rimScale = lightShelf ? 0.80f : 0.46f;
            int rimDim = Color.argb(255,
                    (int) (Color.red(rimColor) * rimScale),
                    (int) (Color.green(rimColor) * rimScale),
                    (int) (Color.blue(rimColor) * rimScale));
            rimGradShader = new LinearGradient(
                    startX, 0, endX, 0,
                    new int[]{rimDim, rimColor, rimDim},
                    new float[]{0f, 0.5f, 1f},
                    Shader.TileMode.CLAMP);

            if (rimApexColor != 0) {
                int apexDim = Color.argb(18, Color.red(rimApexColor), Color.green(rimApexColor), Color.blue(rimApexColor));
                apexGradShader = new LinearGradient(startX, 0, endX, 0,
                        new int[]{apexDim, rimApexColor, apexDim},
                        new float[]{0.15f, 0.5f, 0.85f},
                        Shader.TileMode.CLAMP);
            } else {
                apexGradShader = null;
            }

            Shader faceV = new LinearGradient(0, minFloor, 0, maxFloor + nosingH,
                    faceColors, facePos, Shader.TileMode.CLAMP);
            faceComposeShader = new ComposeShader(faceV, hDimMask, PorterDuff.Mode.MULTIPLY);

            if (moldingColor != 0) {
                int moldDim = Color.argb(255,
                        (int) (Color.red(moldingColor) * rimScale),
                        (int) (Color.green(moldingColor) * rimScale),
                        (int) (Color.blue(moldingColor) * rimScale));
                moldingGradShader = new LinearGradient(
                        startX, 0, endX, 0,
                        new int[]{moldDim, moldingColor, moldDim},
                        new float[]{0f, 0.5f, 1f},
                        Shader.TileMode.CLAMP);
            } else {
                moldingGradShader = null;
            }

            undercutGradShader = undercutColor != 0
                    ? new LinearGradient(startX, 0, endX, 0,
                        new int[]{Color.argb(lightShelf ? 36 : 80, 0, 0, 0), undercutColor, Color.argb(lightShelf ? 36 : 80, 0, 0, 0)},
                        new float[]{0.1f, 0.5f, 0.9f}, Shader.TileMode.CLAMP)
                    : null;

            if (isNeon) {
                neonWideShader = new LinearGradient(startX, 0, endX, 0,
                        new int[]{Color.argb(22, 6, 182, 212), Color.argb(62, 6, 182, 212), Color.argb(22, 6, 182, 212)},
                        new float[]{0.1f, 0.5f, 0.9f}, Shader.TileMode.CLAMP);
                neonMidShader = new LinearGradient(startX, 0, endX, 0,
                        new int[]{Color.argb(54, 244, 114, 182), Color.argb(158, 244, 114, 182), Color.argb(54, 244, 114, 182)},
                        new float[]{0.15f, 0.5f, 0.85f}, Shader.TileMode.CLAMP);
                neonCoreShader = new LinearGradient(startX, 0, endX, 0,
                        new int[]{Color.argb(85, 255, 230, 250), Color.rgb(255, 240, 252), Color.argb(85, 255, 230, 250)},
                        new float[]{0.2f, 0.5f, 0.8f}, Shader.TileMode.CLAMP);
            } else {
                neonWideShader = neonMidShader = neonCoreShader = null;
            }

            dropShadowGradShader = new LinearGradient(0, minFloor + nosingH, 0, maxFloor + nosingH + UiKit.pxf(24),
                    lightShelf ? Color.argb(115, 28, 30, 34) : Color.argb(190, 0, 0, 0), Color.TRANSPARENT, Shader.TileMode.CLAMP);

            if (spotColor != 0) {
                float cx = w * 0.5f;
                underSpotShader = new android.graphics.RadialGradient(cx, flCenter + nosingH + UiKit.pxf(4), UiKit.pxf(210),
                        spotColor, Color.TRANSPARENT, Shader.TileMode.CLAMP);
                centerSpotShader = new android.graphics.RadialGradient(cx, flCenter - UiKit.pxf(12), UiKit.pxf(235),
                        spotColor, Color.TRANSPARENT, Shader.TileMode.CLAMP);
            } else {
                underSpotShader = centerSpotShader = null;
            }

            // Rear architectural alcove wash rising behind the shelf deck so the shelf feels recessed into the room wall
            float alcoveTop = Math.max(0f, minFloor - deckDepth - caseH * 0.92f);
            int alcoveBottomCol = lightShelf ? Color.argb(46, 38, 36, 34)
                    : ("cinema".equals(scene) || "redcarpet".equals(scene) ? Color.argb(122, 16, 3, 5)
                    : ("neon".equals(scene) ? Color.argb(128, 8, 6, 22) : Color.argb(112, 4, 8, 16)));
            int alcoveMidCol = lightShelf ? Color.argb(16, 48, 46, 42) : Color.argb(42, 0, 0, 0);
            rearAlcoveShader = new LinearGradient(0, alcoveTop, 0, minFloor - deckDepth,
                    new int[]{Color.TRANSPARENT, alcoveMidCol, alcoveBottomCol},
                    new float[]{0f, 0.62f, 1f}, Shader.TileMode.CLAMP);

            // Architectural shelf support brackets / corbels seated beneath the nosing
            float corbelBot = maxFloor + nosingH + UiKit.pxf(68);
            int cTop, cBot, cRim;
            if (lightShelf) {
                cTop = Color.rgb(194, 189, 179); cBot = Color.argb(0, 176, 171, 161); cRim = Color.argb(150, 255, 254, 250);
            } else if ("cinema".equals(scene)) {
                cTop = Color.rgb(42, 14, 10); cBot = Color.argb(0, 14, 4, 3); cRim = Color.argb(165, 228, 178, 72);
            } else if ("redcarpet".equals(scene)) {
                cTop = Color.rgb(52, 6, 14); cBot = Color.argb(0, 16, 2, 5); cRim = Color.argb(175, 248, 214, 118);
            } else if ("metal".equals(scene)) {
                cTop = Color.rgb(36, 41, 50); cBot = Color.argb(0, 12, 14, 18); cRim = Color.argb(165, 218, 202, 176);
            } else if ("neon".equals(scene)) {
                cTop = Color.rgb(16, 14, 32); cBot = Color.argb(0, 5, 5, 14); cRim = Color.argb(175, 56, 222, 248);
            } else {
                cTop = Color.rgb(14, 30, 56); cBot = Color.argb(0, 4, 10, 22); cRim = Color.argb(170, 125, 211, 252);
            }
            corbelBodyShader = new LinearGradient(0, minFloor + nosingH, 0, corbelBot, cTop, cBot, Shader.TileMode.CLAMP);
            corbelRimShader = new LinearGradient(0, minFloor + nosingH, 0, corbelBot, cRim, Color.TRANSPARENT, Shader.TileMode.CLAMP);

            // Deep ambient floor-cast shadow anchoring the shelf down into the room's depth plane
            floorCastShader = new LinearGradient(0, minFloor + nosingH, 0, maxFloor + nosingH + UiKit.pxf(84),
                    lightShelf ? Color.argb(58, 28, 30, 34) : Color.argb(122, 0, 0, 0),
                    Color.TRANSPARENT, Shader.TileMode.CLAMP);
            shadersDirty = false;
        }

        @Override
        protected void onDraw(Canvas c) {
            if ("redcarpet".equals(scene)) {
                redCarpetShelf(c);
            } else if ("cinema".equals(scene)) {
                cinemaShelf(c);
            } else if ("closet".equals(scene)) {
                closetShelf(c);
            } else if ("metal".equals(scene)) {
                metalShelf(c);
            } else if ("neon".equals(scene)) {
                neonShelf(c);
            } else {
                glassShelf(c);
            }
        }

        private void renderCurvedShelf(Canvas c, float deckDepth, float nosingH,
                                       int[] deckColors, float[] deckPos,
                                       int rimColor, float rimWidth,
                                       int rimApexColor,
                                       int[] faceColors, float[] facePos,
                                       int moldingColor,
                                       int undercutColor,
                                       int spotColor,
                                       int contactShadowColor,
                                       int grainColor,
                                       boolean isGlass,
                                       boolean isNeon) {
            int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            float lb = leftBleed(), rb = rightBleed();
            ensurePaths(w, h, lb, rb, deckDepth, nosingH);
            if (shadersDirty || deckComposeShader == null) {
                rebuildShaders(w, -lb, w + rb, deckDepth, nosingH,
                        deckColors, deckPos, rimColor, rimApexColor,
                        faceColors, facePos, moldingColor, undercutColor,
                        spotColor, contactShadowColor, grainColor, isGlass, isNeon);
            }

            // -1. Architectural rear-wall alcove & ambient occlusion wash rising behind the shelf
            if (rearAlcoveShader != null) {
                p.setStyle(Paint.Style.FILL);
                p.setShader(rearAlcoveShader);
                float alcoveTop = Math.max(0f, cachedMinFloor - deckDepth - caseH * 0.92f);
                c.drawRect(-lb, alcoveTop, w + rb, cachedMinFloor - deckDepth + UiKit.pxf(2), p);
            }

            // 0. Soft ambient contact shadow against the rear wall
            p.setStyle(Paint.Style.FILL);
            p.setShader(wallGradShader);
            c.drawPath(wallShadowPath, p);

            // 1. Deck surface
            p.setShader(deckComposeShader);
            c.drawPath(deckPath, p);

            // 1a. Procedural timber grain or brushed hairline passes
            if (grainGradShader != null) {
                c.save();
                c.clipPath(deckPath);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(UiKit.pxf(1.0f));
                p.setShader(grainGradShader);
                c.drawPath(grain1Path, p);
                c.drawPath(grain2Path, p);
                c.drawPath(grain3Path, p);
                c.restore();
            }

            // 1b. Optical glass internal refraction caustics
            if (refractionGradShader != null) {
                c.save();
                c.clipPath(deckPath);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(UiKit.pxf(1.6f));
                p.setShader(refractionGradShader);
                c.drawPath(refractionPath, p);
                c.restore();
            }

            // 2. Contact shadow under DVD cases
            if (contactGradShader != null) {
                p.setStyle(Paint.Style.FILL);
                p.setShader(contactGradShader);
                c.drawPath(contactShadowPath, p);
            }

            // 3. Solid front rim bullnose catch line
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(rimWidth);
            p.setShader(rimGradShader);
            c.drawPath(rimPath, p);

            // 3b. Razor-sharp specular apex highlight bead
            if (apexGradShader != null) {
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(UiKit.pxf(1.0f));
                p.setShader(apexGradShader);
                c.drawPath(rimPath, p);
            }

            // 4. Fascia nosing
            p.setStyle(Paint.Style.FILL);
            p.setShader(faceComposeShader);
            c.drawPath(fasciaPath, p);

            // 5. Decorative / joinery molding line
            if (moldingGradShader != null) {
                p.setShader(moldingGradShader);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(UiKit.pxf(1.8f));
                c.drawPath(moldingPath, p);
            }

            // 6. Undercut bottom chamfer line
            if (undercutGradShader != null) {
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(UiKit.pxf(1.2f));
                p.setShader(undercutGradShader);
                c.drawPath(undercutPath, p);
            }

            // 7. Sleek architectural LED diffuser strip & soft under-glow (Neon Night theme)
            if (isNeon && neonWideShader != null) {
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(UiKit.pxf(6.5f));
                p.setShader(neonWideShader);
                c.drawPath(neonTubePath, p);

                p.setStrokeWidth(UiKit.pxf(3.0f));
                p.setShader(neonMidShader);
                c.drawPath(neonTubePath, p);

                p.setStrokeWidth(UiKit.pxf(1.25f));
                p.setShader(neonCoreShader);
                c.drawPath(neonTubePath, p);
            }

            // 8. Deep room floor-cast shadow + cantilevered architectural shelf supports / corbels
            if (floorCastShader != null) {
                p.setStyle(Paint.Style.FILL);
                p.setShader(floorCastShader);
                c.drawRect(-lb, cachedMinFloor + nosingH, w + rb, cachedMaxFloor + nosingH + UiKit.pxf(84), p);
            }
            if (corbelBodyShader != null) {
                float cW = UiKit.pxf(18f);
                float cH = UiKit.pxf(62f);
                float baseY = cachedCenterFloor + nosingH - UiKit.pxf(1f);
                float leftX = w * 0.17f;
                float rightX = w * 0.83f;
                p.setStyle(Paint.Style.FILL);
                p.setShader(corbelBodyShader);
                c.drawRect(leftX - cW * 0.5f, baseY, leftX + cW * 0.5f, baseY + cH, p);
                c.drawRect(rightX - cW * 0.5f, baseY, rightX + cW * 0.5f, baseY + cH, p);
                if (corbelRimShader != null) {
                    p.setStyle(Paint.Style.STROKE);
                    p.setStrokeWidth(Math.max(1.2f, UiKit.pxf(1.5f)));
                    p.setShader(corbelRimShader);
                    c.drawLine(leftX - cW * 0.5f, baseY, leftX - cW * 0.5f, baseY + cH, p);
                    c.drawLine(leftX + cW * 0.5f, baseY, leftX + cW * 0.5f, baseY + cH, p);
                    c.drawLine(rightX - cW * 0.5f, baseY, rightX - cW * 0.5f, baseY + cH, p);
                    c.drawLine(rightX + cW * 0.5f, baseY, rightX + cW * 0.5f, baseY + cH, p);
                }
            }
            p.setStyle(Paint.Style.FILL);
            p.setShader(dropShadowGradShader);
            c.drawPath(dropShadowPath, p);

            // 8b. Atmospheric stage footlight / underglow wash
            if (underSpotShader != null) {
                float cx = w * 0.5f;
                float flCenter = cachedCenterFloor;
                float underR = UiKit.pxf(210);
                p.setStyle(Paint.Style.FILL);
                p.setShader(underSpotShader);
                c.save();
                c.clipPath(dropShadowPath);
                c.drawRect(cx - underR, flCenter + nosingH, cx + underR, flCenter + nosingH + UiKit.pxf(40), p);
                c.restore();
            }

            // 9. Center stage ambient pool + live bounced reflection color from focused DVD cover
            if (centerSpotShader != null) {
                float cx = w * 0.5f;
                float flCenter = cachedCenterFloor;
                float spotR = UiKit.pxf(235);
                p.setStyle(Paint.Style.FILL);
                p.setShader(centerSpotShader);
                c.save();
                c.clipPath(deckPath);
                c.drawRect(cx - spotR, flCenter - deckDepth * 1.5f, cx + spotR, flCenter + UiKit.pxf(10), p);
                if (focusBounceColor != 0 && focusBounceStrength > 0.02f) {
                    float reflGain = "glass".equals(scene) || "neon".equals(scene) ? 1.0f
                            : ("metal".equals(scene) || "redcarpet".equals(scene) ? 0.85f : 0.62f);
                    if (focusBounceShader == null || focusBounceColor != cachedBounceColor
                            || Math.abs(flCenter - cachedBounceCenter) > 1f || Math.abs(w - cachedBounceW) > 1f) {
                        cachedBounceColor = focusBounceColor;
                        cachedBounceCenter = flCenter;
                        cachedBounceW = w;
                        int rC = Color.red(focusBounceColor), gC = Color.green(focusBounceColor), bC = Color.blue(focusBounceColor);
                        float bR = Math.max(UiKit.pxf(145), caseW * 0.96f);
                        focusBounceShader = new android.graphics.RadialGradient(
                                cx, flCenter - deckDepth * 0.25f, bR,
                                new int[]{Color.argb(Math.round(78 * reflGain), rC, gC, bC),
                                        Color.argb(Math.round(28 * reflGain), rC, gC, bC), Color.TRANSPARENT},
                                new float[]{0f, 0.46f, 1f}, Shader.TileMode.CLAMP);
                    }
                    p.setShader(focusBounceShader);
                    p.setAlpha(Math.round(255f * focusBounceStrength));
                    c.drawRect(cx - spotR, flCenter - deckDepth * 1.5f, cx + spotR, flCenter + UiKit.pxf(10), p);
                    p.setAlpha(255);
                }
                c.restore();
            }
            p.setShader(null);
        }

        private float shelfDeckDepth() {
            return Math.max(UiKit.pxf(44), caseW * 0.30f);
        }

        private void cinemaShelf(Canvas c) {
            // Grand proscenium dark mahogany & velvet stage ledge with antique-brass bullnose
            renderCurvedShelf(c, shelfDeckDepth() * 1.14f, UiKit.pxf(26),
                    new int[]{Color.rgb(20, 7, 6), Color.rgb(44, 15, 11), Color.rgb(66, 24, 16)},
                    new float[]{0f, 0.62f, 1f},
                    Color.rgb(242, 186, 73), UiKit.pxf(3.0f),
                    Color.rgb(255, 246, 202),
                    new int[]{Color.rgb(46, 17, 12), Color.rgb(26, 9, 7), Color.rgb(12, 4, 3)},
                    new float[]{0f, 0.5f, 1f},
                    Color.rgb(196, 146, 44),
                    Color.argb(235, 10, 4, 3),
                    Color.argb(68, 255, 206, 102),
                    Color.argb(155, 10, 3, 3),
                    Color.argb(34, 255, 210, 155),
                    false, false);
        }

        private void redCarpetShelf(Canvas c) {
            // Royal crimson premiere lacquer & plush velvet shelf with gilded champagne-gold lip
            renderCurvedShelf(c, shelfDeckDepth() * 1.12f, UiKit.pxf(24),
                    new int[]{Color.rgb(66, 5, 14), Color.rgb(116, 9, 23), Color.rgb(154, 13, 29)},
                    new float[]{0f, 0.65f, 1f},
                    Color.rgb(255, 224, 130), UiKit.pxf(2.8f),
                    Color.rgb(255, 252, 224),
                    new int[]{Color.rgb(40, 4, 11), Color.rgb(22, 2, 7), Color.rgb(11, 1, 4)},
                    new float[]{0f, 0.5f, 1f},
                    Color.rgb(218, 176, 68),
                    Color.argb(225, 16, 2, 5),
                    Color.argb(64, 255, 226, 130),
                    Color.argb(148, 28, 2, 6),
                    Color.argb(26, 255, 198, 202),
                    false, false);
        }

        private void closetShelf(Canvas c) {
            // Luminous off-white ("kirli beyaz") matte gallery alabaster & limestone collector deck
            renderCurvedShelf(c, shelfDeckDepth() * 1.04f, UiKit.pxf(23),
                    new int[]{Color.rgb(206, 201, 191), Color.rgb(228, 224, 215), Color.rgb(242, 239, 232)},
                    new float[]{0f, 0.58f, 1f},
                    Color.rgb(252, 250, 245), UiKit.pxf(2.6f),
                    Color.rgb(255, 255, 255),
                    new int[]{Color.rgb(218, 213, 203), Color.rgb(186, 180, 170), Color.rgb(138, 132, 123)},
                    new float[]{0f, 0.5f, 1f},
                    Color.rgb(244, 241, 234),
                    Color.argb(195, 58, 58, 60),
                    Color.argb(72, 255, 253, 246),
                    Color.argb(128, 28, 30, 34),
                    Color.argb(34, 255, 255, 250),
                    false, false);
        }

        private void metalShelf(Canvas c) {
            // Leica / B&O anodized gunmetal titanium with warm champagne-platinum CNC chamfer
            renderCurvedShelf(c, shelfDeckDepth(), UiKit.pxf(22),
                    new int[]{Color.rgb(26, 29, 36), Color.rgb(44, 49, 58), Color.rgb(66, 72, 84)},
                    new float[]{0f, 0.65f, 1f},
                    Color.rgb(228, 214, 190), UiKit.pxf(2.3f),
                    Color.rgb(255, 252, 246),
                    new int[]{Color.rgb(34, 38, 46), Color.rgb(21, 24, 30), Color.rgb(12, 14, 18)},
                    new float[]{0f, 0.5f, 1f},
                    Color.rgb(176, 154, 124),
                    Color.argb(225, 8, 10, 14),
                    Color.argb(48, 236, 224, 204),
                    Color.argb(136, 9, 11, 15),
                    Color.argb(34, 226, 232, 240),
                    false, false);
        }

        private void glassShelf(Canvas c) {
            // Optical sapphire-crystal floating architectural glass shelf with aurora caustics
            renderCurvedShelf(c, shelfDeckDepth() * 1.06f, UiKit.pxf(24),
                    new int[]{Color.rgb(5, 13, 28), Color.rgb(14, 29, 54), Color.rgb(25, 48, 84)},
                    new float[]{0f, 0.60f, 1f},
                    Color.rgb(125, 211, 252), UiKit.pxf(2.6f),
                    Color.rgb(245, 252, 255),
                    new int[]{Color.rgb(15, 29, 54), Color.rgb(9, 18, 34), Color.rgb(4, 9, 19)},
                    new float[]{0f, 0.5f, 1f},
                    Color.rgb(165, 180, 252),
                    Color.argb(205, 56, 189, 248),
                    Color.argb(72, 125, 211, 252),
                    Color.argb(122, 4, 10, 22),
                    0,
                    true, false);
        }

        private void neonShelf(Canvas c) {
            // Tokyo-Noir wet-obsidian architectural deck with crimson-rose & rain-cyan tube bounce
            renderCurvedShelf(c, shelfDeckDepth(), UiKit.pxf(22),
                    new int[]{Color.rgb(9, 10, 22), Color.rgb(18, 16, 36), Color.rgb(30, 22, 50)},
                    new float[]{0f, 0.65f, 1f},
                    Color.rgb(244, 63, 94), UiKit.pxf(2.5f),
                    Color.rgb(255, 228, 236),
                    new int[]{Color.rgb(16, 14, 28), Color.rgb(9, 9, 19), Color.rgb(4, 5, 11)},
                    new float[]{0f, 0.5f, 1f},
                    Color.rgb(34, 211, 238),
                    Color.argb(225, 5, 4, 12),
                    Color.argb(56, 244, 63, 94),
                    Color.argb(140, 5, 4, 14),
                    0,
                    false, true);
        }
    }

    /**
     * Subtle foreground outer-flank room framing (strictly outermost ~9% left & right edges, never
     * touching center or neighbor DVD cases) so the shelf physically sits INSIDE each 3D room.
     * Zero per-frame allocations; shaders rebuild only on size change.
     */
    static final class FrontFrame extends View {
        private final String scene;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private int cachedW = -1, cachedH = -1;
        private Shader leftFlank, rightFlank;
        private Shader leftRim, rightRim;

        FrontFrame(Context ctx, String scene) {
            super(ctx);
            this.scene = scene == null ? "glass" : scene;
            setTranslationZ(FRONT_Z);
            setFocusable(false);
            setClickable(false);
            setLayerType(LAYER_TYPE_NONE, null);
        }

        @Override
        public boolean hasOverlappingRendering() {
            return false;
        }

        private void ensureShaders(int w, int h) {
            if (w == cachedW && h == cachedH && leftFlank != null) return;
            cachedW = w;
            cachedH = h;
            float flankW = w * 0.095f;
            int outerCol, midCol, rimCol;
            switch (scene) {
                case "cinema":
                    outerCol = Color.argb(185, 28, 4, 8);
                    midCol = Color.argb(68, 52, 8, 14);
                    rimCol = Color.argb(95, 242, 186, 73);
                    break;
                case "redcarpet":
                    outerCol = Color.argb(185, 40, 3, 10);
                    midCol = Color.argb(64, 78, 8, 18);
                    rimCol = Color.argb(105, 255, 224, 130);
                    break;
                case "closet":
                    outerCol = Color.argb(115, 212, 207, 197);
                    midCol = Color.argb(38, 228, 224, 215);
                    rimCol = Color.argb(105, 255, 254, 250);
                    break;
                case "metal":
                    outerCol = Color.argb(165, 11, 14, 20);
                    midCol = Color.argb(52, 24, 28, 36);
                    rimCol = Color.argb(85, 214, 188, 146);
                    break;
                case "neon":
                    outerCol = Color.argb(175, 7, 7, 20);
                    midCol = Color.argb(54, 24, 10, 42);
                    rimCol = Color.argb(105, 56, 222, 248);
                    break;
                default: // glass
                    outerCol = Color.argb(155, 4, 12, 28);
                    midCol = Color.argb(46, 12, 32, 62);
                    rimCol = Color.argb(90, 125, 211, 252);
                    break;
            }
            leftFlank = new LinearGradient(0f, 0f, flankW, 0f,
                    new int[]{outerCol, midCol, Color.TRANSPARENT},
                    new float[]{0f, 0.36f, 1f}, Shader.TileMode.CLAMP);
            rightFlank = new LinearGradient(w, 0f, w - flankW, 0f,
                    new int[]{outerCol, midCol, Color.TRANSPARENT},
                    new float[]{0f, 0.36f, 1f}, Shader.TileMode.CLAMP);
            leftRim = new LinearGradient(0f, h * 0.14f, 0f, h * 0.88f,
                    new int[]{Color.TRANSPARENT, rimCol, Color.TRANSPARENT},
                    new float[]{0f, 0.50f, 1f}, Shader.TileMode.CLAMP);
            rightRim = leftRim;
        }

        @Override
        protected void onDraw(Canvas c) {
            int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            ensureShaders(w, h);
            float flankW = w * 0.095f;
            p.setStyle(Paint.Style.FILL);
            p.setShader(leftFlank);
            c.drawRect(0f, 0f, flankW, h, p);
            p.setShader(rightFlank);
            c.drawRect(w - flankW, 0f, w, h, p);

            // Delicate architectural vertical edge catchlight right along the inner frame edge
            float edgeInset = w * 0.016f;
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(Math.max(1.2f, UiKit.pxf(1.5f)));
            p.setShader(leftRim);
            c.drawLine(edgeInset, h * 0.14f, edgeInset, h * 0.88f, p);
            p.setShader(rightRim);
            c.drawLine(w - edgeInset, h * 0.14f, w - edgeInset, h * 0.88f, p);
            p.setShader(null);
        }
    }
}
