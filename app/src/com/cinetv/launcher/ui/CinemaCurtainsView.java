package com.cinetv.launcher.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

import com.cinetv.launcher.service.PosterCache;

/**
 * Full-height theatrical velvet proscenium curtains framing the TV screen in Cinema Hall theme.
 * Positioned in front of the DVD showcase stage so outer DVD cases and shelf edges emerge from
 * behind the velvet curtains, while staying behind the header, showcase title, rail, and dock.
 * All shaders and matrices are cached per size (zero per-frame allocs).
 */
public final class CinemaCurtainsView extends View {

    private static final int FOLDS = 4;
    private static final int STEPS = 14;

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path foldPath = new Path();
    private final Matrix leftVelvetM = new Matrix();
    private final Matrix rightVelvetM = new Matrix();
    private static Bitmap velvetCache;

    private int cachedW = -1, cachedH = -1;
    private BitmapShader leftVelvetShader, rightVelvetShader;
    private final LinearGradient[] leftFoldGrad = new LinearGradient[FOLDS];
    private final LinearGradient[] rightFoldGrad = new LinearGradient[FOLDS];
    private LinearGradient leftShadowGrad, rightShadowGrad;

    private float flutter = 0f;
    private float wavePhase = 0f;
    private ValueAnimator flutterAnim;

    public CinemaCurtainsView(Context ctx) {
        super(ctx);
        setFocusable(false);
        setClickable(false);
        setTranslationZ(HomeScreen.Z_CINEMA_CURTAINS);
        setAlpha(1f);
    }

    @Override
    public boolean hasOverlappingRendering() {
        return false;
    }

    private Bitmap velvet() {
        if (velvetCache == null || velvetCache.isRecycled()) {
            velvetCache = PosterCache.decodeAsset(getContext(), "themes/velvet.webp", 240, 480);
            if (velvetCache == null) velvetCache = PosterCache.decodeAsset(getContext(), "themes/velvet.jpg", 240, 480);
        }
        return velvetCache;
    }

    /** Releases the cached velvet tile when leaving Cinema Hall or trimming background RAM. */
    public static void trimCache() {
        velvetCache = null;
    }

    /** Releases shader references and stops any flutter animation while Home is hidden. */
    public void releaseResources() {
        if (flutterAnim != null) {
            flutterAnim.cancel();
            flutterAnim = null;
        }
        flutter = 0f;
        leftVelvetShader = null;
        rightVelvetShader = null;
        leftShadowGrad = null;
        rightShadowGrad = null;
        for (int i = 0; i < FOLDS; i++) {
            leftFoldGrad[i] = null;
            rightFoldGrad[i] = null;
        }
        cachedW = -1;
        cachedH = -1;
    }

    /** Called on each vitrin frame with the shelf's motion velocity/direction. */
    public void setMotion(float lean) {
        if (getVisibility() != VISIBLE) return;
        float targetFlutter = Math.max(-12f, Math.min(12f, lean * 0.75f));
        if (Math.abs(targetFlutter) < 0.25f && Math.abs(flutter) < 0.25f) return;
        if (flutterAnim != null) flutterAnim.cancel();
        flutterAnim = ValueAnimator.ofFloat(flutter, targetFlutter, 0f);
        flutterAnim.setDuration(420);
        flutterAnim.setInterpolator(new DecelerateInterpolator(1.5f));
        flutterAnim.addUpdateListener(a -> {
            flutter = (float) a.getAnimatedValue();
            wavePhase += 0.12f;
            invalidate();
        });
        flutterAnim.start();
    }

    private void ensureShaders(int w, int h, float curtainW) {
        if (cachedW == w && cachedH == h && leftFoldGrad[0] != null) return;
        cachedW = w;
        cachedH = h;
        Bitmap v = velvet();
        if (v != null && !v.isRecycled()) {
            float sc = h / (float) Math.max(1, v.getHeight());
            leftVelvetShader = new BitmapShader(v, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT);
            leftVelvetM.setScale(sc, sc);
            leftVelvetShader.setLocalMatrix(leftVelvetM);

            rightVelvetShader = new BitmapShader(v, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT);
            rightVelvetM.setScale(sc, sc);
            rightVelvetM.postTranslate(w - curtainW, 0f);
            rightVelvetShader.setLocalMatrix(rightVelvetM);
        } else {
            leftVelvetShader = null;
            rightVelvetShader = null;
        }
        int ridgeAlpha = (v != null && !v.isRecycled()) ? 40 : 220;
        int[] foldCols = new int[]{
                Color.argb(210, 20, 2, 4),
                Color.argb(110, 48, 5, 9),
                Color.argb(ridgeAlpha, 148, 16, 29),
                Color.argb(120, 48, 5, 9),
                Color.argb(210, 20, 2, 4)
        };
        float[] foldStops = new float[]{0f, 0.22f, 0.50f, 0.78f, 1f};
        float fw = curtainW / FOLDS;
        float rx0 = w - curtainW;
        for (int i = 0; i < FOLDS; i++) {
            float lfx = i * fw;
            leftFoldGrad[i] = new LinearGradient(lfx, 0f, lfx + fw, 0f, foldCols, foldStops, Shader.TileMode.CLAMP);
            float rfx = rx0 + i * fw;
            rightFoldGrad[i] = new LinearGradient(rfx, 0f, rfx + fw, 0f, foldCols, foldStops, Shader.TileMode.CLAMP);
        }
        int[] shCols = new int[]{Color.argb(165, 6, 1, 2), Color.argb(65, 6, 1, 2), Color.TRANSPARENT};
        float[] shStops = new float[]{0f, 0.38f, 1f};
        leftShadowGrad = new LinearGradient(curtainW - UiKit.pxf(6), 0f, curtainW + UiKit.pxf(48), 0f, shCols, shStops, Shader.TileMode.CLAMP);
        rightShadowGrad = new LinearGradient(rx0, 0f, rx0 - UiKit.pxf(48), 0f, shCols, shStops, Shader.TileMode.CLAMP);
    }

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;

        float curtainW = UiKit.pxf(138);
        ensureShaders(w, h, curtainW);

        drawProsceniumCurtain(c, 0f, curtainW, 0f, h, false, leftVelvetShader, leftFoldGrad, leftShadowGrad);
        drawProsceniumCurtain(c, w - curtainW, w, 0f, h, true, rightVelvetShader, rightFoldGrad, rightShadowGrad);
    }

    private void drawProsceniumCurtain(Canvas c, float x0, float x1, float topY, float botY, boolean isRight,
                                       BitmapShader velvetShader, LinearGradient[] foldGrads, LinearGradient shadowGrad) {
        float curtainW = x1 - x0;
        float fw = curtainW / FOLDS;
        float billow = flutter * UiKit.pxf(0.8f);
        boolean staticCurtain = Math.abs(billow) < 0.15f;

        if (velvetShader != null) {
            p.setShader(velvetShader);
            p.setAlpha(255);
            c.drawRect(x0, topY, x1, botY, p);
            p.setShader(null);
            p.setAlpha(255);
        } else {
            p.setColor(Color.argb(255, 72, 7, 13));
            c.drawRect(x0, topY, x1, botY, p);
        }

        float dy = (botY - topY) / STEPS;
        for (int i = 0; i < FOLDS; i++) {
            float fx = x0 + i * fw;
            p.setShader(foldGrads[i]);
            if (staticCurtain) {
                c.drawRect(fx, topY, fx + fw, botY, p);
            } else {
                float innerProximity = isRight ? (1f - (float) i / FOLDS) : ((float) (i + 1) / FOLDS);
                foldPath.reset();
                foldPath.moveTo(fx, topY);
                for (int s = 0; s <= STEPS; s++) {
                    float y = topY + s * dy;
                    float wave = (float) Math.sin((y / (botY - topY)) * Math.PI * 3f + wavePhase) * billow * innerProximity;
                    foldPath.lineTo(fx + fw + wave, y);
                }
                foldPath.lineTo(fx + fw, botY);
                foldPath.lineTo(fx, botY);
                for (int s = STEPS; s >= 0; s--) {
                    float y = topY + s * dy;
                    float wave = (float) Math.sin((y / (botY - topY)) * Math.PI * 3f + wavePhase) * billow * innerProximity;
                    foldPath.lineTo(fx + wave, y);
                }
                foldPath.close();
                c.drawPath(foldPath, p);
            }
        }

        float pipeX = isRight ? x0 : x1;
        p.setShader(null);
        p.setColor(Color.argb(200, 175, 24, 38));
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(UiKit.pxf(3f));
        if (staticCurtain) {
            c.drawLine(pipeX, topY, pipeX, botY, p);
        } else {
            foldPath.reset();
            foldPath.moveTo(pipeX, topY);
            for (int s = 0; s <= STEPS; s++) {
                float y = topY + s * dy;
                float wave = (float) Math.sin((y / (botY - topY)) * Math.PI * 3f + wavePhase) * billow;
                foldPath.lineTo(pipeX + wave, y);
            }
            c.drawPath(foldPath, p);
        }
        p.setStyle(Paint.Style.FILL);

        float shadowStart = isRight ? x0 : x1 - UiKit.pxf(6);
        float shadowEnd = isRight ? x0 - UiKit.pxf(48) : x1 + UiKit.pxf(48);
        p.setShader(shadowGrad);
        c.drawRect(Math.min(shadowStart, shadowEnd), topY, Math.max(shadowStart, shadowEnd), botY, p);
        p.setShader(null);
    }
}
