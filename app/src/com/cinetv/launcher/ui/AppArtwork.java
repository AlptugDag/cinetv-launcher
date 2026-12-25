package com.cinetv.launcher.ui;

import com.cinetv.launcher.FontManager;
import com.cinetv.launcher.R;
import com.cinetv.launcher.service.AppCatalog;
import com.cinetv.launcher.service.AppLauncher;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.PorterDuffXfermode;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.util.LruCache;

import java.util.Locale;

/**
 * Apple tvOS / visionOS Liquid Glass & Chromatic Diversity Engine:
 * - Neutral smoked optical crystal card body (zero artificial blue cast).
 * - Always-on internal volumetric neon behind each logo using authentic, chromatically distinct brand hues.
 * - Wide-dispersion, low-density Gaussian hover bloom with Apple tvOS specular lens reflection on focus.
 * - Automatic Hue Separation for movie posters so adjacent items never repeat similar neon colors.
 */
public final class AppArtwork {

    public static final int CARD_W = 640;
    public static final int CARD_H = 360;
    private static final float CORNER = 36f;

    private static volatile int targetCardW = 320;
    private static volatile int targetCardH = 180;

    private static LruCache<String, Bitmap> CARD_CACHE = buildCardCache(6 * 1024);
    private static Bitmap cachedAddCard;

    private static LruCache<String, Bitmap> buildCardCache(int maxKb) {
        return new LruCache<String, Bitmap>(Math.max(1024, maxKb)) {
            @Override
            protected int sizeOf(String key, Bitmap value) {
                return Math.max(1, value.getByteCount() / 1024);
            }
        };
    }

    /** Re-sizes App Dock card bitmaps & LruCache ceiling for the device's RAM tier. */
    public static synchronized void configure(Context ctx) {
        if (ctx == null) return;
        boolean ultraLow = com.cinetv.launcher.device.PerformanceProfile.ultraLowRam(ctx);
        boolean lowMem = com.cinetv.launcher.device.PerformanceProfile.lowMemory(ctx);
        int nextW = com.cinetv.launcher.device.PerformanceProfile.appCardWidthFor(ultraLow, lowMem);
        int nextH = Math.max(90, Math.round(nextW * 9f / 16f));
        int nextKb = com.cinetv.launcher.device.PerformanceProfile.appCardCacheKbFor(ultraLow, lowMem);
        targetCardW = nextW;
        targetCardH = nextH;
        if (CARD_CACHE != null) {
            try { CARD_CACHE.evictAll(); } catch (Throwable ignored) {}
        }
        CARD_CACHE = buildCardCache(nextKb);
        cachedAddCard = null;
    }

    private AppArtwork() {}

    private static final java.util.concurrent.ConcurrentHashMap<String, Integer> ICON_COLOR_CACHE =
            new java.util.concurrent.ConcurrentHashMap<>();

    public static synchronized void clearCache() {
        CARD_CACHE.evictAll();
        ICON_COLOR_CACHE.clear();
        cachedAddCard = null;
    }

    /** Trims card cache to half on memory pressure without breaking active tiles. */
    public static synchronized void trimCache() {
        try {
            CARD_CACHE.trimToSize(Math.max(512, CARD_CACHE.size() / 2));
        } catch (Throwable ignored) {
            CARD_CACHE.evictAll();
        }
    }

    private static String activeMaterialKey() {
        return Glass.material != null ? Glass.material : com.cinetv.launcher.service.ThemeManager.MAT_CLEAR;
    }

    public static synchronized boolean isCardCached(String pkg, String label, boolean darkMode) {
        String key = "v4|" + activeMaterialKey() + "|" + (pkg != null ? pkg : "") + "|" + (label != null ? label : "") + "|" + darkMode + "|false";
        Bitmap b = CARD_CACHE.get(key);
        return b != null && !b.isRecycled();
    }

    public static boolean hasCustomVectorCard(String pkg) {
        if (pkg == null) return false;
        if (pkg.startsWith("com.cinetv.party.")) return true;
        if (AppLauncher.LIVE_TV.equals(pkg) || AppCatalog.isTizenTube(pkg)) return true;
        String lower = pkg.toLowerCase(java.util.Locale.ROOT);
        return lower.contains("turkcell.ott") || lower.contains("tvplus")
                || lower.contains("instantbits.cast")
                || lower.contains("nuvio") || lower.contains("alptugflix")
                || lower.contains("stremio")
                || lower.contains("dizipal") || lower.contains("lipter")
                || lower.contains("courville.nova")
                || lower.equals("com.android.vending")
                || lower.contains("airplay") || lower.contains("airscreen")
                || lower.contains("mediaplayer")
                || lower.contains("cloudstream") || lower.contains("turksinema")
                || lower.contains("chrome") || lower.contains("cromite");
    }

    /** Distinguishes the official Alptuğflix streaming experience from third-party/generic Nuvio installations. */
    public static boolean isAlptugflixPackage(String pkg, String rawLabel) {
        if (pkg == null) return false;
        String lower = pkg.toLowerCase(Locale.ROOT);
        String rawLow = (rawLabel != null ? rawLabel : "").toLowerCase(Locale.ROOT);
        if (lower.contains("rs") || rawLow.contains("rs")) return false;
        if (lower.contains("legacy") || rawLow.contains("legacy") || rawLow.contains("legach")) return false;
        if (lower.contains("stremio") || rawLow.contains("stremio")) return false;
        if (lower.contains("beta") || rawLow.contains("beta")) return false;

        if (lower.contains("alptugflix") || rawLow.contains("alptugflix") || rawLow.contains("alptuğflix")) return true;
        return AppLauncher.NUVIO.equalsIgnoreCase(pkg);
    }

    /** True for apps that have a distinct focused artwork state (e.g. Alptuğflix neon FLIX ignition). */
    public static boolean hasFocusedVariant(String pkg, String rawLabel) {
        if (pkg == null) return false;
        if (isAlptugflixPackage(pkg, rawLabel)) return true;
        String lower = pkg.toLowerCase(Locale.ROOT);
        return lower.contains("nuvio") || pkg.startsWith("com.cinetv.party.");
    }

    public static String getCleanLabel(String pkg, String originalLabel) {
        if (pkg == null) return "";
        String lower = pkg.toLowerCase(Locale.ROOT);
        if (AppLauncher.LIVE_TV.equals(pkg)) return originalLabel;
        if (AppCatalog.isTizenTube(pkg)) return "YouTube";
        if (lower.contains("turkcell.ott") || lower.contains("tvplus")) return "TV+";
        if (lower.contains("instantbits.cast")) return "Web Video Caster";
        if (lower.contains("nuvio") || lower.contains("alptugflix")) {
            String rawLow = (originalLabel != null ? originalLabel : "").toLowerCase(Locale.ROOT);
            if (rawLow.contains("rs") || lower.contains("rs")) return "Nuvio RS";
            if (rawLow.contains("legacy") || lower.contains("legacy") || rawLow.contains("legach")) return "Nuvio Legacy";
            if (rawLow.contains("beta") || lower.contains("beta")) return "Nuvio Beta";
            if (lower.contains("stremio") || rawLow.contains("stremio")) return "Stremio";

            if (isAlptugflixPackage(pkg, originalLabel)) {
                return "Alptuğflix";
            }
            if (originalLabel != null && !originalLabel.trim().isEmpty() && !originalLabel.contains(".")) {
                return originalLabel;
            }
            return "Nuvio";
        }
        if (lower.contains("stremio")) return "Stremio";
        if (lower.contains("dizipal") || lower.contains("lipter")) return "DİZİPAL";
        if (lower.contains("courville.nova")) return "NOVA";
        if (lower.equals("com.android.vending")) return "Google Play";
        if (lower.contains("airplay") || lower.contains("airscreen")) return "AirPlay";
        if (lower.contains("mediaplayer")) return "USB Medya";
        if (lower.contains("cloudstream") || lower.contains("turksinema")) return "Filmler";
        if (lower.contains("chrome") || lower.contains("cromite")) return "Chrome";
        if (originalLabel != null && !originalLabel.contains(".")) return originalLabel;
        return "Uygulama";
    }

    /**
     * Authentic, chromatically separated brand neon colors so no two neighboring apps share a similar hue.
     */
    public static int getAppNeonColor(String pkg) {
        if (pkg == null) return Color.parseColor("#E0AAFF");
        if (AppCatalog.PKG_PARTY_FOLDER.equals(pkg)) return Color.parseColor("#8B5CF6");
        if (AppCatalog.PKG_SNAKE.equals(pkg)) return Color.parseColor("#10B981");
        if (AppCatalog.PKG_QUIZ.equals(pkg)) return Color.parseColor("#8B5CF6");
        if (AppCatalog.PKG_ROULETTE.equals(pkg)) return Color.parseColor("#38BDF8");
        if (AppCatalog.PKG_SESSIZ.equals(pkg)) return Color.parseColor("#F59E0B");
        String lower = pkg.toLowerCase(Locale.ROOT);
        if (AppLauncher.LIVE_TV.equals(pkg)) {
            return Color.parseColor("#38BDF8"); // Broadcast Sky (Hue 199°)
        }
        if (lower.contains("turkcell.ott") || lower.contains("tvplus")) {
            return Color.parseColor("#FFD60A"); // Pure Solar Gold (Hue 50°)
        }
        if (lower.contains("instantbits.cast")) {
            return Color.parseColor("#FF6B00"); // Vibrant Tangerine Amber (Hue 25°)
        }
        if (isAlptugflixPackage(pkg, null)) {
            return Color.parseColor("#E50914"); // Alptugflix Netflix Signature Red (Hue 356°)
        }
        if (lower.contains("nuvio")) {
            if (lower.contains("rs")) return Color.parseColor("#00E5FF"); // Vibrant Electric Cyan
            if (lower.contains("legacy") || lower.contains("legach")) return Color.parseColor("#F59E0B"); // Warm Nuvio Legacy Gold
            return Color.parseColor("#06B6D4"); // Classic Nuvio Cyan
        }
        if (AppCatalog.isTizenTube(pkg)) {
            return Color.parseColor("#FF0033"); // Official YouTube Ruby Crimson (Hue 348°)
        }
        if (lower.contains("stremio")) {
            return Color.parseColor("#9D4EDD"); // Deep Amethyst Violet (Hue 273°)
        }
        if (lower.contains("dizipal") || lower.contains("lipter")) {
            return Color.parseColor("#FF2A85"); // Electric Rose Magenta (Hue 334°)
        }
        if (lower.equals("com.android.vending")) {
            return Color.parseColor("#00E676"); // Google Play Emerald Mint (Hue 151°)
        }
        if (lower.contains("mediaplayer")) {
            return Color.parseColor("#F4A261"); // Warm Cinema Terracotta/Copper (Hue 27°)
        }
        if (lower.contains("airplay") || lower.contains("airscreen")) {
            return Color.parseColor("#A5F3FC"); // Crisp Pearl Ice (Hue 186°)
        }
        if (lower.contains("courville.nova")) {
            return Color.parseColor("#C77DFF"); // Orchid Lavender (Hue 276°)
        }
        if (lower.contains("cloudstream") || lower.contains("turksinema")) {
            return Color.parseColor("#7F52FF"); // Electric TurkSinema Indigo
        }
        if (lower.contains("chrome") || lower.contains("cromite")) {
            return Color.parseColor("#4285F4"); // Google Chrome Blue
        }
        // Deterministic hue from package hash for any other app, avoiding pure blue
        int hash = lower.hashCode() & 0x7FFFFFFF;
        float hue = (hash % 300);
        if (hue > 195f && hue < 245f) hue = (hue + 90f) % 360f;
        return Color.HSVToColor(new float[]{hue, 0.82f, 0.98f});
    }

    /**
     * Draws a sculpted 3D tactile hardware app plaque physically matched to the active room theme,
     * complete with extruded 3D bottom chassis lip, convex specular dome, and theme-matched bevel collar:
     * - Liquid Glass (clear): deep optical sapphire crystal with luminous ice refraction.
     * - Metallic (metal): machined brushed-titanium ingot with anodized bevel & champagne seam.
     * - Cinema Hall (velvet): plush burgundy-velvet theatre plaque with twin antique-brass frame.
     * - Film Closet (wood): kirli-beyaz alabaster gallery collar framing a rich matte archival stone recess.
     * - Neon Night (neon): wet-obsidian cyber-acrylic slab with electric rose/cyan neon bevels.
     * - Red Carpet (redcarpet): royal crimson piano-lacquer gala plaque with 24k gilded trim.
     */
    private static void drawLiquidGlassCardBase(Canvas canvas, int brandColor, float glowCenterX, float glowCenterY) {
        int r = Color.red(brandColor);
        int g = Color.green(brandColor);
        int b = Color.blue(brandColor);
        String mat = activeMaterialKey();

        // 0. True 3D extruded lower chassis thickness (creates physical slab depth without shrinking artwork area)
        RectF fullRect = new RectF(2f, 2f, CARD_W - 2f, CARD_H - 2f);
        RectF faceRect = new RectF(2f, 2f, CARD_W - 2f, CARD_H - 12f);

        Paint body = new Paint(Paint.ANTI_ALIAS_FLAG);
        int[] bodyColors;
        int rimTop, rimMid, rimBottom;
        int lipColor, lipHighlight;
        int sheenTopAlpha;
        int brandPoolAlpha;
        boolean brushedMetal = false;
        boolean doubleBrassFrame = false;
        boolean dualNeonEdge = false;
        boolean alabasterCollar = false;

        if (com.cinetv.launcher.service.ThemeManager.MAT_METAL.equals(mat)) {
            bodyColors = new int[]{
                    Color.argb(102, 78, 90, 112),
                    Color.argb(120, 42, 49, 64),
                    Color.argb(138, 26, 31, 42),
                    Color.argb(162, 14, 18, 26)
            };
            rimTop = Color.argb(198, 240, 245, 252);
            rimMid = Color.argb(115, 216, 188, 146);
            rimBottom = Color.argb(135, 200, 210, 224);
            lipColor = Color.argb(175, 11, 14, 19);
            lipHighlight = Color.argb(130, 224, 232, 244);
            sheenTopAlpha = 48;
            brandPoolAlpha = 76;
            brushedMetal = true;
        } else if (com.cinetv.launcher.service.ThemeManager.MAT_VELVET.equals(mat)) {
            bodyColors = new int[]{
                    Color.argb(96, 86, 22, 34),
                    Color.argb(116, 48, 12, 20),
                    Color.argb(134, 30, 7, 13),
                    Color.argb(158, 16, 4, 8)
            };
            rimTop = Color.argb(196, 250, 206, 112);
            rimMid = Color.argb(112, 218, 158, 62);
            rimBottom = Color.argb(130, 196, 138, 52);
            lipColor = Color.argb(175, 14, 2, 5);
            lipHighlight = Color.argb(120, 246, 204, 112);
            sheenTopAlpha = 40;
            brandPoolAlpha = 74;
            doubleBrassFrame = true;
        } else if (com.cinetv.launcher.service.ThemeManager.MAT_WOOD.equals(mat)) {
            // Criterion Film Closet: rich dark archival walnut & smoked obsidian glass with warm antique bronze rim
            bodyColors = new int[]{
                    Color.argb(104, 54, 44, 36),
                    Color.argb(122, 34, 28, 23),
                    Color.argb(140, 22, 18, 15),
                    Color.argb(164, 13, 10, 8)
            };
            rimTop = Color.argb(185, 214, 194, 164);
            rimMid = Color.argb(115, 168, 140, 106);
            rimBottom = Color.argb(135, 142, 118, 88);
            lipColor = Color.argb(180, 14, 11, 8);
            lipHighlight = Color.argb(120, 206, 184, 150);
            sheenTopAlpha = 36;
            brandPoolAlpha = 0;
            alabasterCollar = false;
        } else if (com.cinetv.launcher.service.ThemeManager.MAT_NEON.equals(mat)) {
            bodyColors = new int[]{
                    Color.argb(92, 46, 28, 84),
                    Color.argb(112, 22, 19, 52),
                    Color.argb(132, 13, 14, 34),
                    Color.argb(156, 7, 8, 22)
            };
            rimTop = Color.argb(208, 255, 92, 132);
            rimMid = Color.argb(115, 168, 130, 255);
            rimBottom = Color.argb(195, 56, 228, 250);
            lipColor = Color.argb(168, 6, 7, 16);
            lipHighlight = Color.argb(155, 56, 228, 250);
            sheenTopAlpha = 44;
            brandPoolAlpha = 86;
            dualNeonEdge = true;
        } else if (com.cinetv.launcher.service.ThemeManager.MAT_REDCARPET.equals(mat)) {
            bodyColors = new int[]{
                    Color.argb(98, 104, 16, 32),
                    Color.argb(118, 62, 9, 20),
                    Color.argb(136, 38, 6, 13),
                    Color.argb(160, 20, 3, 8)
            };
            rimTop = Color.argb(206, 255, 230, 148);
            rimMid = Color.argb(122, 230, 178, 78);
            rimBottom = Color.argb(145, 212, 156, 62);
            lipColor = Color.argb(175, 18, 2, 5);
            lipHighlight = Color.argb(135, 255, 226, 142);
            sheenTopAlpha = 44;
            brandPoolAlpha = 74;
            doubleBrassFrame = true;
        } else {
            // Liquid Glass (MAT_CLEAR): genuinely translucent luminous optical sapphire crystal slab
            bodyColors = new int[]{
                    Color.argb(86, 56, 108, 168),
                    Color.argb(104, 24, 52, 96),
                    Color.argb(124, 13, 25, 50),
                    Color.argb(152, 7, 14, 30)
            };
            rimTop = Color.argb(205, 232, 246, 255);
            rimMid = Color.argb(118, 138, 216, 255);
            rimBottom = Color.argb(146, 186, 228, 255);
            lipColor = Color.argb(160, 6, 11, 22);
            lipHighlight = Color.argb(135, 168, 224, 255);
            sheenTopAlpha = 52;
            brandPoolAlpha = 82;
        }

        // Draw thick extruded 3D chassis under-lip only below the glass face so center stays transparent
        Paint lipPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        lipPaint.setColor(lipColor);
        canvas.save();
        canvas.clipRect(0f, faceRect.bottom - 6f, CARD_W, CARD_H);
        canvas.drawRoundRect(fullRect, CORNER, CORNER, lipPaint);
        canvas.restore();

        // Kirli-beyaz alabaster outer 3D gallery collar for Film Closet (stroked border keeps glass translucent)
        if (alabasterCollar) {
            Paint collar = new Paint(Paint.ANTI_ALIAS_FLAG);
            collar.setStyle(Paint.Style.STROKE);
            collar.setStrokeWidth(9f);
            collar.setShader(new LinearGradient(
                    0f, 0f, CARD_W, CARD_H,
                    new int[]{Color.argb(218, 245, 242, 234), Color.argb(192, 227, 222, 210), Color.argb(176, 207, 201, 187)},
                    new float[]{0f, 0.52f, 1f}, Shader.TileMode.CLAMP));
            RectF collarRect = new RectF(faceRect.left + 4.5f, faceRect.top + 4.5f, faceRect.right - 4.5f, faceRect.bottom - 4.5f);
            canvas.drawRoundRect(collarRect, CORNER - 3f, CORNER - 3f, collar);
            faceRect = new RectF(10f, 9f, CARD_W - 10f, CARD_H - 19f);
        }

        // Main sculpted upper translucent gradient face (4-stop diagonal shimmer)
        body.setShader(new LinearGradient(
                0f, 0f, CARD_W, CARD_H,
                bodyColors,
                new float[]{0f, 0.34f, 0.70f, 1f},
                Shader.TileMode.CLAMP
        ));
        float faceCorner = alabasterCollar ? CORNER - 7f : CORNER;
        canvas.drawRoundRect(faceRect, faceCorner, faceCorner, body);

        // Optional micro-brushed anodized texture for Metallic room
        if (brushedMetal) {
            Paint brush = new Paint(Paint.ANTI_ALIAS_FLAG);
            brush.setStrokeWidth(1.2f);
            canvas.save();
            Path clip = new Path();
            clip.addRoundRect(faceRect, faceCorner, faceCorner, Path.Direction.CW);
            canvas.clipPath(clip);
            for (int y = 8; y < CARD_H - 14; y += 6) {
                brush.setColor(Color.argb((y % 12 == 0) ? 14 : 6, 255, 255, 255));
                canvas.drawLine(4f, y, CARD_W - 4f, y, brush);
            }
            canvas.restore();
        }

        // 2. Keep glass card surface clean without artificial circular background blobs;
        //    true shape-hugging icon glow is emitted directly around each logo/icon silhouette.

        // 3. Convex 3D overhead specular dome glaze (top 42%)
        Paint sheen = new Paint(Paint.ANTI_ALIAS_FLAG);
        sheen.setShader(new LinearGradient(
                0f, faceRect.top, 0f, faceRect.top + faceRect.height() * 0.44f,
                new int[]{
                        Color.argb(sheenTopAlpha, 255, 255, 255),
                        Color.argb(sheenTopAlpha / 3, 255, 255, 255),
                        Color.argb(0, 255, 255, 255)
                },
                new float[]{0f, 0.46f, 1f},
                Shader.TileMode.CLAMP
        ));
        canvas.drawRoundRect(faceRect, faceCorner, faceCorner, sheen);

        // 4. Lower 3D bevel bounce edge along the bottom of the face
        Paint bottomEdge = new Paint(Paint.ANTI_ALIAS_FLAG);
        bottomEdge.setStyle(Paint.Style.STROKE);
        bottomEdge.setStrokeWidth(2.2f);
        bottomEdge.setShader(new LinearGradient(
                CARD_W * 0.14f, fullRect.bottom - 2f, CARD_W * 0.86f, fullRect.bottom - 2f,
                new int[]{Color.TRANSPARENT, lipHighlight, Color.TRANSPARENT},
                new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
        canvas.drawRoundRect(new RectF(3f, 3f, CARD_W - 3f, CARD_H - 3f), CORNER, CORNER, bottomEdge);

        // 5. Precision optical top crest line
        Paint topCrest = new Paint(Paint.ANTI_ALIAS_FLAG);
        topCrest.setStyle(Paint.Style.STROKE);
        topCrest.setStrokeWidth(1.6f);
        topCrest.setShader(new LinearGradient(
                CARD_W * 0.08f, faceRect.top + 1f, CARD_W * 0.92f, faceRect.top + 1f,
                new int[]{
                        Color.TRANSPARENT,
                        rimTop,
                        Color.argb(215, 255, 255, 255),
                        rimTop,
                        Color.TRANSPARENT
                },
                new float[]{0f, 0.22f, 0.50f, 0.78f, 1f},
                Shader.TileMode.CLAMP
        ));
        canvas.drawRoundRect(new RectF(faceRect.left + 1f, faceRect.top + 1f, faceRect.right - 1f, faceRect.bottom - 1f),
                faceCorner, faceCorner, topCrest);

        // 6. Multi-stop diagonal frosted gradient frame matched to room material + brand accent
        Paint rim = new Paint(Paint.ANTI_ALIAS_FLAG);
        rim.setStyle(Paint.Style.STROKE);
        rim.setStrokeWidth(2.6f);
        rim.setShader(new LinearGradient(
                0f, 0f, CARD_W, CARD_H,
                new int[]{
                        Color.argb(225, 255, 255, 255),
                        rimTop,
                        rimMid,
                        dualNeonEdge ? Color.argb(150, r, g, b) : Color.argb(88, r, g, b),
                        rimBottom
                },
                new float[]{0f, 0.22f, 0.48f, 0.76f, 1f},
                Shader.TileMode.CLAMP
        ));
        canvas.drawRoundRect(new RectF(faceRect.left + 1.2f, faceRect.top + 1.2f, faceRect.right - 1.2f, faceRect.bottom - 1.2f),
                faceCorner, faceCorner, rim);

        Paint innerRim = new Paint(Paint.ANTI_ALIAS_FLAG);
        innerRim.setStyle(Paint.Style.STROKE);
        innerRim.setStrokeWidth(1.1f);
        innerRim.setShader(new LinearGradient(
                0f, faceRect.top, CARD_W, faceRect.bottom,
                new int[]{Color.argb(90, 255, 255, 255), Color.argb(22, 255, 255, 255), Color.argb(65, r, g, b)},
                new float[]{0f, 0.52f, 1f},
                Shader.TileMode.CLAMP
        ));
        canvas.drawRoundRect(new RectF(faceRect.left + 4.5f, faceRect.top + 4.5f, faceRect.right - 4.5f, faceRect.bottom - 4.5f),
                Math.max(8f, faceCorner - 3.5f), Math.max(8f, faceCorner - 3.5f), innerRim);

        // Optional recessed gilded hairline frame for Cinema Hall & Red Carpet
        if (doubleBrassFrame) {
            Paint inset = new Paint(Paint.ANTI_ALIAS_FLAG);
            inset.setStyle(Paint.Style.STROKE);
            inset.setStrokeWidth(1.15f);
            inset.setColor(Color.argb(62, 248, 218, 138));
            canvas.drawRoundRect(new RectF(12f, 11f, CARD_W - 12f, CARD_H - 21f), CORNER - 6f, CORNER - 6f, inset);
        }
    }


    /**
     * Downsamples 640x360 designer cards to exact 320x180 16:9 layout dimensions,
     * reducing memory consumption from 921 KB to 230 KB (75% reduction) and immediately recycling the intermediate bitmap.
     */
    public static Bitmap scaleDownToTargetCard(Bitmap rawCard) {
        if (rawCard == null) return null;
        int w = targetCardW;
        int h = targetCardH;
        if (rawCard.getWidth() == w && rawCard.getHeight() == h) {
            return rawCard;
        }
        Bitmap scaled = Bitmap.createScaledBitmap(rawCard, w, h, true);
        if (scaled != rawCard && !rawCard.isRecycled()) {
            rawCard.recycle();
        }
        return scaled;
    }

    /**
     * 12-Bin Focal Color Histogram with Chromatic Hue Separation:
     * - Discards washed-out shadows, grey tones, and normalizes actor facial skin tones so
     *   signature graphic themes (Teal/Cyan, Magenta, Crimson, Royal Blue, Emerald, Gold) shine.
     * - Enforces chromatic separation against neighboring poster so every single movie in the vitrin
     *   radiates its own distinct, vibrant, customized neon bloom!
     */
    public static int sampleDistinctPosterColor(Bitmap bmp, int previousColor, int slotIndex) {
        if (bmp == null || bmp.isRecycled()) {
            int[] fallbackPalette = new int[]{
                Color.parseColor("#06B6D4"), // Electric Cyan
                Color.parseColor("#F43F5E"), // Hot Rose
                Color.parseColor("#3B82F6"), // Royal Blue
                Color.parseColor("#10B981"), // Emerald Neon
                Color.parseColor("#8B5CF6"), // Electric Violet
                Color.parseColor("#F59E0B"), // Golden Amber
                Color.parseColor("#EC4899"), // Neon Magenta
                Color.parseColor("#14B8A6")  // Vivid Teal
            };
            return fallbackPalette[slotIndex % fallbackPalette.length];
        }

        int w = bmp.getWidth();
        int h = bmp.getHeight();

        float[] binWeights = new float[12];
        float[] binSinSum = new float[12];
        float[] binCosSum = new float[12];
        float[] binSatSum = new float[12];
        float[] binValSum = new float[12];
        int[] binCount = new int[12];

        float[] hsv = new float[3];
        int stepX = Math.max(1, w / 28);
        int stepY = Math.max(1, h / 32);

        for (int y = stepY; y < h - stepY; y += stepY) {
            for (int x = stepX; x < w - stepX; x += stepX) {
                int pixel = bmp.getPixel(x, y);
                Color.RGBToHSV(Color.red(pixel), Color.green(pixel), Color.blue(pixel), hsv);
                float hue = hsv[0];
                float sat = hsv[1];
                float val = hsv[2];

                // Skip washed-out grey, dark black shadows, and pure white
                if (val < 0.18f || val > 0.96f || sat < 0.22f) continue;

                int bIdx = (int) (((hue + 15f) % 360f) / 30f);
                if (bIdx < 0 || bIdx >= 12) bIdx = 0;

                // Emphasize vibrant saturated color accents (cyan, magenta, red, blue, green)
                float weight = (sat * sat) * val;
                // Penalize ordinary human skin tones (bin 1: 15-45 deg) unless it's strongly stylized
                if (bIdx == 1) {
                    weight *= 0.35f;
                }

                double rad = Math.toRadians(hue);
                binWeights[bIdx] += weight;
                binSinSum[bIdx] += (float) (Math.sin(rad) * weight);
                binCosSum[bIdx] += (float) (Math.cos(rad) * weight);
                binSatSum[bIdx] += sat * weight;
                binValSum[bIdx] += val * weight;
                binCount[bIdx]++;
            }
        }

        // Determine previous hue for chromatic separation
        float prevHue = -1f;
        if (previousColor != 0) {
            float[] prevHsv = new float[3];
            Color.RGBToHSV(Color.red(previousColor), Color.green(previousColor), Color.blue(previousColor), prevHsv);
            prevHue = prevHsv[0];
        }

        // Rank bins by weight
        int bestBin = -1;
        float bestWeight = -1f;

        for (int i = 0; i < 12; i++) {
            if (binCount[i] == 0) continue;
            float weight = binWeights[i];
            float binCenterHue = (i * 30f) % 360f;

            // Chromatic separation: penalize bins that are too close to previous poster's hue
            if (prevHue >= 0f) {
                float diff = Math.abs(binCenterHue - prevHue);
                if (diff > 180f) diff = 360f - diff;
                if (diff < 48f) {
                    weight *= 0.20f;
                }
            }

            if (weight > bestWeight) {
                bestWeight = weight;
                bestBin = i;
            }
        }

        if (bestBin < 0 || binCount[bestBin] == 0 || binWeights[bestBin] <= 0f) {
            int[] fallbackPalette = new int[]{
                Color.parseColor("#06B6D4"), Color.parseColor("#F43F5E"),
                Color.parseColor("#3B82F6"), Color.parseColor("#10B981"),
                Color.parseColor("#8B5CF6"), Color.parseColor("#F59E0B"),
                Color.parseColor("#EC4899"), Color.parseColor("#14B8A6")
            };
            return fallbackPalette[slotIndex % fallbackPalette.length];
        }

        // Circular angular mean prevents 355° + 5° red wrap-around distortion (which previously averaged to green/cyan)
        double avgRad = Math.atan2(binSinSum[bestBin], binCosSum[bestBin]);
        float avgHue = (float) ((Math.toDegrees(avgRad) + 360.0) % 360.0);
        float avgSat = Math.min(1.0f, Math.max(0.85f, (binSatSum[bestBin] / binWeights[bestBin]) * 1.35f));
        float avgVal = Math.min(1.0f, Math.max(0.92f, (binValSum[bestBin] / binWeights[bestBin]) * 1.25f));

        return Color.HSVToColor(new float[]{avgHue, avgSat, avgVal});
    }

    public static Bitmap getCustomVectorCard(Context ctx, String pkg, boolean focused) {
        if (AppCatalog.PKG_PARTY_FOLDER.equals(pkg)) {
            return createPartyFolderCard(ctx, focused);
        } else if (AppCatalog.PKG_SNAKE.equals(pkg)) {
            return createSnakePhileCard(ctx, focused);
        } else if (AppCatalog.PKG_QUIZ.equals(pkg)) {
            return createCineQuizCard(ctx, focused);
        } else if (AppCatalog.PKG_ROULETTE.equals(pkg)) {
            return createCineRouletteCard(ctx, focused);
        } else if (AppCatalog.PKG_SESSIZ.equals(pkg)) {
            return createCineSessizCard(ctx, focused);
        }
        return null;
    }

    public static synchronized Drawable createDesignerLogoCard(Context ctx, String pkg, String rawLabel,
                                                  Drawable rawBanner, Drawable rawIcon, boolean darkMode) {
        return createDesignerLogoCard(ctx, pkg, rawLabel, rawBanner, rawIcon, darkMode, false);
    }

    public static synchronized Drawable createDesignerLogoCard(Context ctx, String pkg, String rawLabel,
                                                  Drawable rawBanner, Drawable rawIcon, boolean darkMode, boolean focused) {
        String cleanLabel = getCleanLabel(pkg, rawLabel);
        String cacheKey = "v4|" + activeMaterialKey() + "|" + (pkg != null ? pkg : "") + "|" + cleanLabel + "|" + darkMode + "|" + focused;
        Bitmap cached = CARD_CACHE.get(cacheKey);
        if (cached != null && !cached.isRecycled()) {
            return new BitmapDrawable(ctx.getResources(), cached);
        }

        String lower = pkg != null ? pkg.toLowerCase(java.util.Locale.ROOT) : "";
        Bitmap rawCard;

        if (AppLauncher.LIVE_TV.equals(pkg)) {
            rawCard = createLiveTvCard(ctx, rawLabel);
        } else if (AppCatalog.PKG_PARTY_FOLDER.equals(pkg)) {
            rawCard = createPartyFolderCard(ctx, focused);
        } else if (AppCatalog.PKG_SNAKE.equals(pkg)) {
            rawCard = createSnakePhileCard(ctx, focused);
        } else if (AppCatalog.PKG_QUIZ.equals(pkg)) {
            rawCard = createCineQuizCard(ctx, focused);
        } else if (AppCatalog.PKG_ROULETTE.equals(pkg)) {
            rawCard = createCineRouletteCard(ctx, focused);
        } else if (AppCatalog.PKG_SESSIZ.equals(pkg)) {
            rawCard = createCineSessizCard(ctx, focused);
        } else if (AppCatalog.isTizenTube(pkg)) {
            rawCard = createYouTubeCard(ctx);
        } else if (lower.contains("turkcell.ott") || lower.contains("tvplus")) {
            rawCard = createTvPlusCard(ctx);
        } else if (lower.contains("instantbits.cast")) {
            rawCard = createWebVideoCasterCard(ctx);
        } else if (isAlptugflixPackage(pkg, rawLabel)) {
            rawCard = createNuvioCard(ctx, focused, "Alptuğflix");
        } else if (lower.contains("nuvio")) {
            rawCard = createGenericNuvioCard(ctx, focused, cleanLabel);
        } else if (lower.contains("stremio")) {
            rawCard = createStremioCard(ctx);
        } else if (lower.contains("dizipal") || lower.contains("lipter")) {
            rawCard = createDizipalCard(ctx);
        } else if (lower.contains("courville.nova")) {
            rawCard = createNovaCard(ctx);
        } else if (lower.equals("com.android.vending")) {
            rawCard = createPlayStoreCard(ctx);
        } else if (lower.contains("airplay") || lower.contains("airscreen")) {
            rawCard = createAirPlayCard(ctx);
        } else if (lower.contains("mediaplayer")) {
            rawCard = createUsbMediaCard(ctx);
        } else if (lower.contains("cloudstream") || lower.contains("turksinema")) {
            rawCard = createTurkSinemaCard(ctx);
        } else if (lower.contains("chrome") || lower.contains("cromite")) {
            rawCard = createChromeCard(ctx);
        } else {
            rawCard = createGenericProportionalCard(ctx, pkg, cleanLabel, rawIcon, focused);
        }

        Bitmap scaled = scaleDownToTargetCard(rawCard);
        if (scaled != null) {
            CARD_CACHE.put(cacheKey, scaled);
        }
        return new BitmapDrawable(ctx.getResources(), scaled);
    }

    /**
     * Builds an executive room-matched hardware plaque for the "Ekle" (+) tile.
     */
    public static synchronized Drawable createAddCard(Context ctx) {
        if (cachedAddCard != null && !cachedAddCard.isRecycled()) {
            return new BitmapDrawable(ctx.getResources(), cachedAddCard);
        }
        Bitmap bmp = Bitmap.createBitmap(CARD_W, CARD_H, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);

        com.cinetv.launcher.service.ThemeManager.Theme cur = com.cinetv.launcher.service.ThemeManager.current(ctx);
        int accent = cur != null ? cur.accent : Color.parseColor("#CBD5E1");
        drawLiquidGlassCardBase(canvas, accent, CARD_W / 2f, CARD_H * 0.42f);

        float cx = CARD_W / 2f;
        float cy = CARD_H * 0.42f;
        // Machined circular emblem ring around "+"
        Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
        ring.setColor(Color.argb(26, 255, 255, 255));
        canvas.drawCircle(cx, cy, 42f, ring);
        Paint ringStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        ringStroke.setStyle(Paint.Style.STROKE);
        ringStroke.setStrokeWidth(2f);
        ringStroke.setColor(Color.argb(95, Color.red(accent), Color.green(accent), Color.blue(accent)));
        canvas.drawCircle(cx, cy, 42f, ringStroke);

        float arm = 20f;
        Paint plusPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        plusPaint.setColor(Color.parseColor("#F8FAFC"));
        plusPaint.setStrokeWidth(5.5f);
        plusPaint.setStrokeCap(Paint.Cap.ROUND);
        canvas.drawLine(cx - arm, cy, cx + arm, cy, plusPaint);
        canvas.drawLine(cx, cy - arm, cx, cy + arm, plusPaint);

        Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        textPaint.setTypeface(FontManager.getBold(ctx));
        textPaint.setTextSize(28f);
        textPaint.setLetterSpacing(0.06f);
        textPaint.setColor(Color.argb(220, 241, 245, 249));
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setShadowLayer(8f, 0f, 2f, Color.argb(150, 0, 0, 0));
        String label = ctx.getString(R.string.add).toUpperCase(Locale.getDefault());
        canvas.drawText(label, cx, CARD_H * 0.77f, textPaint);

        cachedAddCard = scaleDownToTargetCard(bmp);
        return new BitmapDrawable(ctx.getResources(), cachedAddCard);
    }

    /**
     * Metallic platinum/ivory executive typography with luminous brand neon halo:
     * vertical brushed platinum shader paired with subtle neon light spill.
     */
    public static Paint createCrispTextPaint(Context ctx, float sizePx, int neonGlowColor) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setTypeface(FontManager.getBold(ctx));
        p.setTextSize(sizePx);
        String mat = activeMaterialKey();
        boolean warmRoom = com.cinetv.launcher.service.ThemeManager.MAT_VELVET.equals(mat)
                || com.cinetv.launcher.service.ThemeManager.MAT_WOOD.equals(mat)
                || com.cinetv.launcher.service.ThemeManager.MAT_REDCARPET.equals(mat);
        int topCol = warmRoom ? Color.parseColor("#FFFDF8") : Color.parseColor("#FFFFFF");
        int midCol = warmRoom ? Color.parseColor("#F5EBD6") : Color.parseColor("#E5ECF4");
        int botCol = warmRoom ? Color.parseColor("#DCCAB0") : Color.parseColor("#C7D2E0");
        p.setColor(topCol);
        p.setShader(new LinearGradient(
                0f, -sizePx * 0.85f, 0f, sizePx * 0.25f,
                new int[]{topCol, midCol, botCol},
                new float[]{0f, 0.54f, 1f},
                Shader.TileMode.CLAMP));
        int glowCol = Color.argb(150, Color.red(neonGlowColor), Color.green(neonGlowColor), Color.blue(neonGlowColor));
        p.setShadowLayer(14f, 0f, 2f, glowCol);
        return p;
    }

    /**
     * Subtle Metallic Brand Paint:
     * Generates a tailored anisotropic metallic gradient preserving 100% of the brand's
     * signature hue while imparting a high-end specular crest and depth.
     */
    public static Paint createSubtleMetallicBrandPaint(float x0, float y0, float x1, float y1,
                                                      int topColor, int midColor, int bottomColor) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        p.setShader(new LinearGradient(
                x0, y0, x1, y1,
                new int[]{topColor, midColor, bottomColor, midColor},
                new float[]{0f, 0.38f, 0.78f, 1.0f},
                Shader.TileMode.CLAMP
        ));
        return p;
    }

    /**
     * Draws a sculpted 3D brand-colored hardware badge with multi-pass neon glow aura, extruded lower
     * bevel lip, anisotropic metallic sheen, glossy top dome meniscus, and precision chamfer chrome rim.
     */
    private static void drawMetallicBadge(Canvas canvas, RectF rect, float corner, Paint brandPaint, int neonColor) {
        int r = Color.red(neonColor), g = Color.green(neonColor), b = Color.blue(neonColor);

        // Multi-pass backplate neon glow halo
        Paint outerGlow = new Paint(Paint.ANTI_ALIAS_FLAG);
        outerGlow.setColor(Color.argb(85, r, g, b));
        outerGlow.setMaskFilter(new BlurMaskFilter(22f, BlurMaskFilter.Blur.NORMAL));
        canvas.drawRoundRect(rect, corner, corner, outerGlow);

        Paint innerGlow = new Paint(Paint.ANTI_ALIAS_FLAG);
        innerGlow.setColor(Color.argb(135, Math.min(255, r + 35), Math.min(255, g + 35), Math.min(255, b + 35)));
        innerGlow.setMaskFilter(new BlurMaskFilter(9f, BlurMaskFilter.Blur.NORMAL));
        canvas.drawRoundRect(rect, corner, corner, innerGlow);

        // 3D Extruded lower lip beneath the badge for real tactile thickness
        Paint extrude = new Paint(Paint.ANTI_ALIAS_FLAG);
        extrude.setColor(Color.argb(225,
                Math.max(0, r / 4),
                Math.max(0, g / 4),
                Math.max(0, b / 4)));
        extrude.setShadowLayer(20f, 0f, 9f, Color.argb(185, 0, 0, 0));
        canvas.drawRoundRect(new RectF(rect.left, rect.top + 5f, rect.right, rect.bottom + 6f), corner, corner, extrude);

        brandPaint.setShadowLayer(12f, 0f, 4f, Color.argb(140, 0, 0, 0));
        canvas.drawRoundRect(rect, corner, corner, brandPaint);

        // Anisotropic diagonal metallic sweep across the badge face
        Paint aniso = new Paint(Paint.ANTI_ALIAS_FLAG);
        aniso.setShader(new LinearGradient(
                rect.left, rect.top, rect.right, rect.bottom,
                new int[]{
                        Color.argb(42, 255, 255, 255),
                        Color.argb(0, 255, 255, 255),
                        Color.argb(34, 255, 255, 255),
                        Color.argb(0, 255, 255, 255)
                },
                new float[]{0f, 0.36f, 0.64f, 1f},
                Shader.TileMode.CLAMP));
        canvas.drawRoundRect(rect, corner, corner, aniso);

        // Top 44% Convex 3D Specular Meniscus Glaze
        Paint sheen = new Paint(Paint.ANTI_ALIAS_FLAG);
        sheen.setShader(new LinearGradient(
                rect.left, rect.top, rect.left, rect.top + rect.height() * 0.44f,
                new int[]{Color.argb(135, 255, 255, 255), Color.argb(34, 255, 255, 255), Color.argb(0, 255, 255, 255)},
                new float[]{0f, 0.55f, 1f},
                Shader.TileMode.CLAMP
        ));
        canvas.drawRoundRect(rect, corner, corner, sheen);

        // 2px Chrome Micro-Chamfer Bevel Rim
        Paint rim = new Paint(Paint.ANTI_ALIAS_FLAG);
        rim.setStyle(Paint.Style.STROKE);
        rim.setStrokeWidth(1.8f);
        rim.setShader(new LinearGradient(
                rect.left, rect.top, rect.right, rect.bottom,
                new int[]{
                    Color.argb(215, 255, 255, 255),
                    Color.argb(64, 255, 255, 255),
                    Color.argb(28, 255, 255, 255),
                    Color.argb(120, Math.min(255, r + 90), Math.min(255, g + 90), Math.min(255, b + 90))
                },
                new float[]{0f, 0.32f, 0.72f, 1.0f},
                Shader.TileMode.CLAMP
        ));
        canvas.drawRoundRect(rect, corner, corner, rim);
    }

    /**
     * Applies subtle metallic luster to bitmap icons without changing or desaturating
     * their authentic brand colors.
     */
    public static Bitmap applySubtleMetallicLusterToBitmap(Bitmap src) {
        if (src == null || src.isRecycled()) return src;
        int w = src.getWidth();
        int h = src.getHeight();
        Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(out);

        // 1. Draw base glyph in original, vibrant brand colors
        Paint basePaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        canvas.drawBitmap(src, 0f, 0f, basePaint);

        // 2. Upper 40% specular liquid meniscus glaze
        Paint meniscus = new Paint(Paint.ANTI_ALIAS_FLAG);
        meniscus.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP));
        meniscus.setShader(new LinearGradient(
                0f, 0f, 0f, h * 0.40f,
                new int[]{Color.argb(80, 255, 255, 255), Color.argb(0, 255, 255, 255)},
                new float[]{0f, 1.0f},
                Shader.TileMode.CLAMP
        ));
        canvas.drawRect(0f, 0f, w, h * 0.40f, meniscus);

        // 3. Diagonal anisotropic metallic luster sweep
        Paint luster = new Paint(Paint.ANTI_ALIAS_FLAG);
        luster.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP));
        luster.setShader(new LinearGradient(
                0f, 0f, w, h,
                new int[]{
                    Color.argb(60, 255, 255, 255),
                    Color.argb(10, 255, 255, 255),
                    Color.argb(45, 255, 255, 255),
                    Color.argb(0, 255, 255, 255)
                },
                new float[]{0f, 0.35f, 0.65f, 1.0f},
                Shader.TileMode.CLAMP
        ));
        canvas.drawRect(0f, 0f, w, h, luster);

        return out;
    }

    /** 1. YouTube Liquid Glass Card: Liquid Glass crystal + Authentic Ruby Crimson Badge + Pure White Play Icon */
    public static Bitmap createYouTubeCard(Context ctx) {
        Bitmap bmp = Bitmap.createBitmap(CARD_W, CARD_H, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);
        int neon = Color.parseColor("#FF0033");
        drawLiquidGlassCardBase(canvas, neon, 200f, CARD_H / 2f);

        float iconW = 122f;
        float iconH = 86f;
        float left = 114f;
        float top = (CARD_H - iconH) / 2f;
        RectF badgeRect = new RectF(left, top, left + iconW, top + iconH);

        // Authentic YouTube Ruby Crimson with subtle metallic luster
        Paint badgePaint = createSubtleMetallicBrandPaint(
                left, top, left, top + iconH,
                Color.parseColor("#FF2438"), // specular crimson crest
                Color.parseColor("#FF0000"), // iconic YouTube ruby red
                Color.parseColor("#CC0029")  // deep cinema red
        );
        drawMetallicBadge(canvas, badgeRect, 25f, badgePaint, neon);

        // Classic Pure White Play Triangle with micro drop-shadow
        Paint triPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        triPaint.setColor(Color.WHITE);
        triPaint.setShadowLayer(4f, 0f, 2f, Color.argb(120, 0, 0, 0));
        Path tri = new Path();
        float cx = left + iconW * 0.53f;
        float cy = top + iconH * 0.5f;
        tri.moveTo(cx - 15f, cy - 20f);
        tri.lineTo(cx - 15f, cy + 20f);
        tri.lineTo(cx + 20f, cy);
        tri.close();
        canvas.drawPath(tri, triPaint);

        // Crisp Platinum White Wordmark with Ruby neon glow
        Paint text = createCrispTextPaint(ctx, 60f, neon);
        text.setLetterSpacing(-0.03f);
        Paint.FontMetrics fm = text.getFontMetrics();
        float ty = (CARD_H / 2f) - ((fm.ascent + fm.descent) / 2f);
        canvas.drawText("YouTube", left + iconW + 24f, ty, text);
        return bmp;
    }

    /** 2. TV+ Liquid Glass Card: Liquid Glass crystal + Authentic TV+ Solar Gold '+' + Crisp Platinum 'TV' */
    private static Bitmap createTvPlusCard(Context ctx) {
        Bitmap bmp = Bitmap.createBitmap(CARD_W, CARD_H, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);
        int neon = Color.parseColor("#FFD60A");
        drawLiquidGlassCardBase(canvas, neon, CARD_W / 2f + 35f, CARD_H / 2f);

        String tvStr = "TV";
        Paint tvMeasure = new Paint(Paint.ANTI_ALIAS_FLAG);
        tvMeasure.setTypeface(FontManager.getBlack(ctx));
        tvMeasure.setTextSize(102f);
        float tvW = tvMeasure.measureText(tvStr);
        float startX = (CARD_W - (tvW + 78f)) / 2f;
        Paint.FontMetrics fm = tvMeasure.getFontMetrics();
        float ty = (CARD_H / 2f) - ((fm.ascent + fm.descent) / 2f);

        // Crisp Platinum 'TV' with Solar Gold neon glow
        Paint tvPaint = createCrispTextPaint(ctx, 102f, neon);
        tvPaint.setLetterSpacing(-0.02f);
        canvas.drawText(tvStr, startX, ty, tvPaint);

        // Authentic Turkcell TV+ Solar Gold '+' with subtle 24k polished gold metallic luster
        float px = startX + tvW + 44f;
        float py = CARD_H / 2f - 6f;

        Paint goldPaint = createSubtleMetallicBrandPaint(
                px - 32f, py - 32f, px + 32f, py + 32f,
                Color.parseColor("#FFF066"), // specular 24k gold crest
                Color.parseColor("#FFD60A"), // authentic Turkcell TV+ solar gold
                Color.parseColor("#EAB308")  // rich warm amber gold
        );
        goldPaint.setShadowLayer(34f, 0f, 0f, Color.argb(245, 255, 214, 10));

        RectF hBar = new RectF(px - 32f, py - 9f, px + 32f, py + 9f);
        RectF vBar = new RectF(px - 9f, py - 32f, px + 9f, py + 32f);
        canvas.drawRoundRect(hBar, 9f, 9f, goldPaint);
        canvas.drawRoundRect(vBar, 9f, 9f, goldPaint);

        // Delicate top-lit specular sheen on the gold cross
        Paint goldSheen = new Paint(Paint.ANTI_ALIAS_FLAG);
        goldSheen.setShader(new LinearGradient(
                px - 32f, py - 32f, px + 32f, py,
                new int[]{Color.argb(90, 255, 255, 255), Color.argb(0, 255, 255, 255)},
                new float[]{0f, 1f},
                Shader.TileMode.CLAMP
        ));
        canvas.drawRoundRect(hBar, 9f, 9f, goldSheen);
        canvas.drawRoundRect(vBar, 9f, 9f, goldSheen);
        return bmp;
    }

    /** 3. Web Video Caster Liquid Glass Card: Liquid Glass crystal + Authentic Tangerine Amber Badge + White Cast Icon */
    private static Bitmap createWebVideoCasterCard(Context ctx) {
        Bitmap bmp = Bitmap.createBitmap(CARD_W, CARD_H, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);
        int neon = Color.parseColor("#FF6B00");
        drawLiquidGlassCardBase(canvas, neon, 175f, CARD_H / 2f);

        float box = 102f;
        float left = 112f;
        float top = (CARD_H - box) / 2f;
        RectF badgeRect = new RectF(left, top, left + box, top + box);

        // Authentic Caster Tangerine Amber with metallic luster
        Paint badgePaint = createSubtleMetallicBrandPaint(
                left, top, left, top + box,
                Color.parseColor("#FF944D"), // specular amber crest
                Color.parseColor("#FF6B00"), // authentic Caster amber
                Color.parseColor("#D95300")  // rich warm bronze
        );
        drawMetallicBadge(canvas, badgeRect, 26f, badgePaint, neon);

        // Pure White Cast/Play Symbol with micro drop-shadow
        Paint tri = new Paint(Paint.ANTI_ALIAS_FLAG);
        tri.setColor(Color.WHITE);
        tri.setShadowLayer(4f, 0f, 2f, Color.argb(120, 0, 0, 0));
        Path p = new Path();
        float cx = left + box * 0.53f;
        float cy = top + box * 0.5f;
        p.moveTo(cx - 15f, cy - 21f);
        p.lineTo(cx - 15f, cy + 21f);
        p.lineTo(cx + 21f, cy);
        p.close();
        canvas.drawPath(p, tri);

        // Crisp Typography
        Paint t1 = createCrispTextPaint(ctx, 44f, neon);
        canvas.drawText("Web Video", left + box + 26f, CARD_H / 2f - 6f, t1);

        Paint t2 = new Paint(Paint.ANTI_ALIAS_FLAG);
        t2.setTypeface(FontManager.getBlack(ctx));
        t2.setTextSize(32f);
        t2.setLetterSpacing(0.12f);
        t2.setColor(Color.parseColor("#FF944D"));
        t2.setShadowLayer(22f, 0f, 0f, Color.argb(220, 255, 107, 0));
        canvas.drawText("CASTER", left + box + 28f, CARD_H / 2f + 36f, t2);
        return bmp;
    }

    /**
     * Renders a true multi-pass volumetric neon halo and 3D elevation drop-shadow behind an ARGB_8888 bitmap
     * on software Canvas (where Paint.setShadowLayer is ignored for color bitmaps).
     */
    private static void drawBitmapNeonGlow(Canvas canvas, Bitmap src, float left, float top,
                                           int glowColor, float outerRadius, float innerRadius) {
        if (src == null || src.isRecycled()) return;
        Bitmap alpha = src.extractAlpha();
        if (alpha == null) return;

        int r = Color.red(glowColor);
        int g = Color.green(glowColor);
        int b = Color.blue(glowColor);

        // Pass 1: Wide atmospheric neon bloom
        Paint outer = new Paint(Paint.ANTI_ALIAS_FLAG);
        outer.setColor(Color.argb(210, r, g, b));
        outer.setMaskFilter(new BlurMaskFilter(Math.max(1f, outerRadius), BlurMaskFilter.Blur.NORMAL));
        canvas.drawBitmap(alpha, left, top, outer);

        // Pass 2: Intense core neon corona
        Paint inner = new Paint(Paint.ANTI_ALIAS_FLAG);
        inner.setColor(Color.argb(245, Math.min(255, r + 35), Math.min(255, g + 35), Math.min(255, b + 35)));
        inner.setMaskFilter(new BlurMaskFilter(Math.max(1f, innerRadius), BlurMaskFilter.Blur.NORMAL));
        canvas.drawBitmap(alpha, left, top, inner);

        // Pass 3: Subtle 3D elevation contact shadow so the emblem floats above the crystal surface
        Paint drop = new Paint(Paint.ANTI_ALIAS_FLAG);
        drop.setColor(Color.argb(150, 0, 0, 0));
        drop.setMaskFilter(new BlurMaskFilter(5f, BlurMaskFilter.Blur.NORMAL));
        canvas.drawBitmap(alpha, left, top + 2.5f, drop);

        alpha.recycle();
    }

    /**
     * Authentic Alptugflix Wordmark processor:
     * - Preserves 100% of the crisp 3D Argent Chrome "ALPTUG" glyphs without distortion.
     * - When focused, ignites every pixel of the "FLIX" neon tube (starting cleanly at 61.8% width
     *   and matching its crimson hue) into blazing incandescent Cinema Neon Red (#FF1736 with hot core).
     */
    private static Bitmap processAlptugflixWordmark(Bitmap src, boolean focused) {
        if (src == null || src.isRecycled()) return src;
        int w = src.getWidth();
        int h = src.getHeight();
        int[] pixels = new int[w * h];
        src.getPixels(pixels, 0, w, 0, 0, w, h);

        int splitX = Math.round(w * 0.618f);
        if (focused) {
            for (int y = 0; y < h; y++) {
                for (int x = splitX; x < w; x++) {
                    int idx = y * w + x;
                    int c = pixels[idx];
                    int a = (c >>> 24) & 0xFF;
                    if (a < 8) continue;

                    int r = (c >> 16) & 0xFF;
                    int g = (c >> 8) & 0xFF;
                    int b = c & 0xFF;
                    // Only ignite FLIX's crimson pixels (never accidentally tint the right edge of silver 'G')
                    if (x < Math.round(w * 0.642f) && r <= g + 12) continue;

                    // Preserve internal bevel shading while lighting the tube to bright neon crimson with a luminous core
                    float lum = Math.min(1f, (r * 0.65f + g * 0.25f + b * 0.10f) / 185f);
                    int nr = 255;
                    int ng = Math.min(135, Math.round(18 + lum * lum * 95));
                    int nb = Math.min(148, Math.round(32 + lum * lum * 92));
                    int na = Math.min(255, Math.max(a, (int) (a * 1.45f + 45)));
                    pixels[idx] = (na << 24) | (nr << 16) | (ng << 8) | nb;
                }
            }
        }

        Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        out.setPixels(pixels, 0, w, 0, 0, w, h);
        return out;
    }

    public static Bitmap createNuvioCard(Context ctx) {
        return createNuvioCard(ctx, false, "Alptuğflix");
    }

    public static Bitmap createNuvioCard(Context ctx, boolean focused) {
        return createNuvioCard(ctx, focused, "Alptuğflix");
    }

    /** 4. Alptugflix (Nuvio) 3D Card: Sculpted theme plaque + Authentic 3D Chrome ALPTUG & Neon-Ignited FLIX Wordmark */
    public static Bitmap createNuvioCard(Context ctx, boolean focused, String cleanLabel) {
        Bitmap bmp = Bitmap.createBitmap(CARD_W, CARD_H, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);
        int neon = Color.parseColor("#E50914"); // Authentic Netflix / Cinema Ruby
        drawLiquidGlassCardBase(canvas, neon, CARD_W * 0.66f, CARD_H / 2f);

        // Focused mode: flood the right side of the plaque with electric crimson neon spill from FLIX
        if (focused) {
            Paint neonSpill = new Paint(Paint.ANTI_ALIAS_FLAG);
            neonSpill.setShader(new RadialGradient(
                    CARD_W * 0.68f, CARD_H * 0.50f, 245f,
                    new int[]{
                            Color.argb(148, 255, 16, 46),
                            Color.argb(72, 229, 9, 20),
                            Color.argb(0, 229, 9, 20)
                    },
                    new float[]{0f, 0.52f, 1f}, Shader.TileMode.CLAMP));
            canvas.drawRoundRect(new RectF(4f, 4f, CARD_W - 4f, CARD_H - 12f), CORNER, CORNER, neonSpill);
        }

        Drawable wordmark = null;
        try {
            wordmark = ctx.getResources().getDrawable(R.drawable.ic_nuvio_wordmark, ctx.getTheme());
        } catch (Throwable ignored) {
        }

        if (wordmark != null) {
            int w = wordmark.getIntrinsicWidth();
            int h = wordmark.getIntrinsicHeight();
            if (w <= 0 || h <= 0) { w = 540; h = 200; }
            float maxW = 412f;
            float maxH = 152f;
            float scale = Math.min(maxW / w, maxH / h);
            int targetW = Math.max(1, Math.round(w * scale));
            int targetH = Math.max(1, Math.round(h * scale));
            int left = (CARD_W - targetW) / 2;
            int top = (CARD_H - targetH) / 2 - 2;
            Bitmap rawBmp = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888);
            Canvas wmCanvas = new Canvas(rawBmp);
            wordmark.setBounds(0, 0, targetW, targetH);
            wordmark.draw(wmCanvas);

            Bitmap wmBmp = processAlptugflixWordmark(rawBmp, focused);
            if (wmBmp != rawBmp && !rawBmp.isRecycled()) rawBmp.recycle();

            // 1. Deep 3D Bevel Extrusion Shadow underneath the entire wordmark
            Paint shadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
            shadowPaint.setColorFilter(new PorterDuffColorFilter(Color.argb(215, 0, 0, 0), PorterDuff.Mode.SRC_IN));
            canvas.drawBitmap(wmBmp, left, top + 6f, shadowPaint);

            // 2. Focused mode: Vivid multi-layer crimson neon tube glow behind FLIX
            if (focused) {
                int splitX = Math.round(targetW * 0.618f);
                Bitmap flixBmp = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888);
                Canvas fc = new Canvas(flixBmp);
                fc.save();
                fc.clipRect(splitX, 0, targetW, targetH);
                fc.drawBitmap(wmBmp, 0, 0, null);
                fc.restore();
                drawBitmapNeonGlow(canvas, flixBmp, left, top, Color.parseColor("#FF0A2E"), 44f, 18f);
                drawBitmapNeonGlow(canvas, flixBmp, left, top, Color.parseColor("#FF2E52"), 20f, 8f);
                flixBmp.recycle();
            }

            // 3. Crisp authentic 3D wordmark on top
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
            canvas.drawBitmap(wmBmp, left, top, p);
            wmBmp.recycle();
        } else {
            String leftPart = "ALPTUĞ";
            String rightPart = "FLIX";
            Paint pLeft = createCrispTextPaint(ctx, 56f, neon);
            pLeft.setLetterSpacing(0.06f);
            Paint pRight = createCrispTextPaint(ctx, 56f, neon);
            pRight.setLetterSpacing(0.06f);
            pRight.setColor(focused ? Color.parseColor("#FF2442") : Color.parseColor("#B54B52"));
            if (focused) pRight.setShadowLayer(26f, 0f, 0f, Color.parseColor("#FF002B"));
            float lw = pLeft.measureText(leftPart);
            float rw = pRight.measureText(rightPart);
            float sx = (CARD_W - (lw + rw)) / 2f;
            Paint.FontMetrics fm = pLeft.getFontMetrics();
            float ty = (CARD_H / 2f) - ((fm.ascent + fm.descent) / 2f);
            canvas.drawText(leftPart, sx, ty, pLeft);
            canvas.drawText(rightPart, sx + lw, ty, pRight);
        }

        return bmp;
    }

    /**
     * Dedicated Liquid Glass Card for third-party / generic Nuvio installations (Nuvio RS, Nuvio Legacy, generic Nuvio).
     * Prevents Alptuğflix branding/logo from ever being stamped onto the user's independent Nuvio apps.
     */
    public static Bitmap createGenericNuvioCard(Context ctx, boolean focused, String cleanLabel) {
        Bitmap bmp = Bitmap.createBitmap(CARD_W, CARD_H, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);

        String upperLabel = cleanLabel != null ? cleanLabel.toUpperCase(Locale.ROOT) : "NUVIO";
        int neon;
        if (upperLabel.contains("RS")) {
            neon = Color.parseColor("#00E5FF"); // Vibrant Electric Cyan
        } else if (upperLabel.contains("LEGACY") || upperLabel.contains("LEGACH")) {
            neon = Color.parseColor("#F59E0B"); // Warm Vintage Amber Gold
        } else {
            neon = Color.parseColor("#06B6D4"); // Pure Nuvio Cyan
        }

        drawLiquidGlassCardBase(canvas, neon, CARD_W * 0.5f, CARD_H * 0.45f);

        // Render clean, modern typographic "NUVIO" brand title
        Paint textPaint = createCrispTextPaint(ctx, 58f, Color.WHITE);
        textPaint.setTypeface(android.graphics.Typeface.create("sans-serif-black", android.graphics.Typeface.BOLD));
        textPaint.setLetterSpacing(0.08f);
        if (focused) {
            textPaint.setShadowLayer(16f, 0, 0, neon);
        } else {
            textPaint.setShadowLayer(8f, 0, 4f, Color.argb(160, 0, 0, 0));
        }
        float tw = textPaint.measureText("NUVIO");
        Paint.FontMetrics fm = textPaint.getFontMetrics();
        float ty = (CARD_H / 2f) - ((fm.ascent + fm.descent) / 2f);
        canvas.drawText("NUVIO", (CARD_W - tw) / 2f, ty, textPaint);

        // Distinctive upper-right badge for variant (RS, Legacy, Beta)
        String badgeText = null;
        int badgeColor = neon;
        if (upperLabel.contains("RS")) {
            badgeText = "RS";
            badgeColor = Color.parseColor("#00E5FF");
        } else if (upperLabel.contains("LEGACY") || upperLabel.contains("LEGACH")) {
            badgeText = "LEGACY";
            badgeColor = Color.parseColor("#F59E0B");
        } else if (upperLabel.contains("BETA")) {
            badgeText = "BETA";
            badgeColor = Color.parseColor("#8B5CF6");
        }

        if (badgeText != null) {
            Paint bp = createCrispTextPaint(ctx, 22f, Color.WHITE);
            bp.setTypeface(android.graphics.Typeface.create("sans-serif-black", android.graphics.Typeface.BOLD));
            float bw = bp.measureText(badgeText) + 26f;
            float bh = 34f;
            float bx = CARD_W - bw - 22f;
            float by = 22f;
            RectF br = new RectF(bx, by, bx + bw, by + bh);

            Paint badgeBg = new Paint(Paint.ANTI_ALIAS_FLAG);
            badgeBg.setColor(Color.argb(220, Color.red(badgeColor), Color.green(badgeColor), Color.blue(badgeColor)));
            badgeBg.setStyle(Paint.Style.FILL);
            canvas.drawRoundRect(br, 8f, 8f, badgeBg);

            Paint badgeBorder = new Paint(Paint.ANTI_ALIAS_FLAG);
            badgeBorder.setColor(Color.argb(220, 255, 255, 255));
            badgeBorder.setStyle(Paint.Style.STROKE);
            badgeBorder.setStrokeWidth(2f);
            canvas.drawRoundRect(br, 8f, 8f, badgeBorder);

            Paint.FontMetrics bfm = bp.getFontMetrics();
            float bty = by + (bh / 2f) - ((bfm.ascent + bfm.descent) / 2f);
            canvas.drawText(badgeText, bx + 13f, bty, bp);
        }

        return bmp;
    }

    /** 5. Stremio Liquid Glass Card: Liquid Glass crystal + Authentic Violet Diamond + Pure White Play Icon */
    private static Bitmap createStremioCard(Context ctx) {
        Bitmap bmp = Bitmap.createBitmap(CARD_W, CARD_H, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);
        int neon = Color.parseColor("#9D4EDD");
        drawLiquidGlassCardBase(canvas, neon, 175f, CARD_H / 2f);

        float cx = 162f;
        float cy = CARD_H / 2f;
        canvas.save();
        canvas.rotate(45f, cx, cy);

        RectF dRect = new RectF(cx - 42f, cy - 42f, cx + 42f, cy + 42f);
        Paint dPaint = createSubtleMetallicBrandPaint(
                cx - 42f, cy - 42f, cx + 42f, cy + 42f,
                Color.parseColor("#C084FC"),
                Color.parseColor("#9333EA"),
                Color.parseColor("#6B21A8")
        );
        drawMetallicBadge(canvas, dRect, 16f, dPaint, neon);
        canvas.restore();

        Paint tri = new Paint(Paint.ANTI_ALIAS_FLAG);
        tri.setColor(Color.WHITE);
        tri.setShadowLayer(4f, 0f, 2f, Color.argb(120, 0, 0, 0));
        Path p = new Path();
        p.moveTo(cx - 10f, cy - 16f);
        p.lineTo(cx - 10f, cy + 16f);
        p.lineTo(cx + 16f, cy);
        p.close();
        canvas.drawPath(p, tri);

        Paint text = createCrispTextPaint(ctx, 52f, neon);
        text.setLetterSpacing(0.06f);
        Paint.FontMetrics fm = text.getFontMetrics();
        float ty = (CARD_H / 2f) - ((fm.ascent + fm.descent) / 2f);
        canvas.drawText("STREMIO", 238f, ty, text);
        return bmp;
    }

    /** 6. DİZİPAL Liquid Glass Card: Liquid Glass crystal + Authentic Magenta Accent + Crisp White Text */
    private static Bitmap createDizipalCard(Context ctx) {
        Bitmap bmp = Bitmap.createBitmap(CARD_W, CARD_H, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);
        int neon = Color.parseColor("#FF2A85");
        drawLiquidGlassCardBase(canvas, neon, CARD_W / 2f, CARD_H / 2f);

        RectF accentRect = new RectF(116f, 122f, 134f, CARD_H - 122f);
        Paint accent = createSubtleMetallicBrandPaint(
                116f, 122f, 116f, CARD_H - 122f,
                Color.parseColor("#FF66AA"),
                Color.parseColor("#FF2A85"),
                Color.parseColor("#C2185B")
        );
        drawMetallicBadge(canvas, accentRect, 9f, accent, neon);

        Paint text = createCrispTextPaint(ctx, 72f, neon);
        text.setLetterSpacing(0.04f);
        Paint.FontMetrics fm = text.getFontMetrics();
        float ty = (CARD_H / 2f) - ((fm.ascent + fm.descent) / 2f);
        canvas.drawText("DİZİPAL", 160f, ty, text);
        return bmp;
    }

    /** 7. NOVA Liquid Glass Card: Liquid Glass crystal + Authentic Ocean Cyan Circle + White Play Icon */
    private static Bitmap createNovaCard(Context ctx) {
        Bitmap bmp = Bitmap.createBitmap(CARD_W, CARD_H, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);
        int neon = Color.parseColor("#06B6D4");
        drawLiquidGlassCardBase(canvas, neon, 190f, CARD_H / 2f);

        RectF cRect = new RectF(140f, CARD_H / 2f - 44f, 228f, CARD_H / 2f + 44f);
        Paint badge = createSubtleMetallicBrandPaint(
                140f, CARD_H / 2f - 44f, 228f, CARD_H / 2f + 44f,
                Color.parseColor("#67E8F9"),
                Color.parseColor("#06B6D4"),
                Color.parseColor("#0E7490")
        );
        drawMetallicBadge(canvas, cRect, 44f, badge, neon);

        Paint tri = new Paint(Paint.ANTI_ALIAS_FLAG);
        tri.setColor(Color.WHITE);
        tri.setShadowLayer(4f, 0f, 2f, Color.argb(120, 0, 0, 0));
        Path p = new Path();
        p.moveTo(174f, CARD_H / 2f - 18f);
        p.lineTo(174f, CARD_H / 2f + 18f);
        p.lineTo(204f, CARD_H / 2f);
        p.close();
        canvas.drawPath(p, tri);

        Paint text = createCrispTextPaint(ctx, 70f, neon);
        text.setLetterSpacing(0.06f);
        Paint.FontMetrics fm = text.getFontMetrics();
        float ty = (CARD_H / 2f) - ((fm.ascent + fm.descent) / 2f);
        canvas.drawText("NOVA", 252f, ty, text);
        return bmp;
    }

    /** 8. Google Play Liquid Glass Card: Liquid Glass crystal + Authentic Emerald Emblem + Crisp White Text */
    private static Bitmap createPlayStoreCard(Context ctx) {
        Bitmap bmp = Bitmap.createBitmap(CARD_W, CARD_H, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);
        int neon = Color.parseColor("#00E676");
        drawLiquidGlassCardBase(canvas, neon, 165f, CARD_H / 2f);

        Paint tri = createSubtleMetallicBrandPaint(
                124f, CARD_H / 2f - 46f, 202f, CARD_H / 2f + 46f,
                Color.parseColor("#69F0AE"),
                Color.parseColor("#00E676"),
                Color.parseColor("#00B0FF")
        );
        tri.setShadowLayer(30f, 0f, 0f, Color.argb(230, 0, 230, 118));
        Path p = new Path();
        p.moveTo(124f, CARD_H / 2f - 46f);
        p.lineTo(124f, CARD_H / 2f + 46f);
        p.lineTo(202f, CARD_H / 2f);
        p.close();
        canvas.drawPath(p, tri);

        Paint text = createCrispTextPaint(ctx, 48f, neon);
        Paint.FontMetrics fm = text.getFontMetrics();
        float ty = (CARD_H / 2f) - ((fm.ascent + fm.descent) / 2f);
        canvas.drawText("Google Play", 224f, ty, text);
        return bmp;
    }

    /** 9. AirPlay Liquid Glass Card: Liquid Glass crystal + Apple Silver/Platinum Arcs & Triangle */
    private static Bitmap createAirPlayCard(Context ctx) {
        Bitmap bmp = Bitmap.createBitmap(CARD_W, CARD_H, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);
        int neon = Color.parseColor("#A5F3FC");
        drawLiquidGlassCardBase(canvas, neon, 175f, CARD_H / 2f);

        Paint iconPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        iconPaint.setStyle(Paint.Style.STROKE);
        iconPaint.setStrokeWidth(7f);
        iconPaint.setColor(Color.WHITE);
        iconPaint.setShadowLayer(28f, 0f, 0f, Color.argb(240, 165, 243, 252));
        float cy = CARD_H / 2f;
        canvas.drawArc(new RectF(132f, cy - 44f, 208f, cy + 32f), 195f, 150f, false, iconPaint);
        canvas.drawArc(new RectF(148f, cy - 28f, 192f, cy + 16f), 195f, 150f, false, iconPaint);

        Paint tri = new Paint(Paint.ANTI_ALIAS_FLAG);
        tri.setColor(Color.WHITE);
        tri.setStyle(Paint.Style.FILL);
        tri.setShadowLayer(20f, 0f, 0f, Color.argb(240, 165, 243, 252));
        Path p = new Path();
        p.moveTo(170f, cy + 4f);
        p.lineTo(148f, cy + 38f);
        p.lineTo(192f, cy + 38f);
        p.close();
        canvas.drawPath(p, tri);

        Paint text = createCrispTextPaint(ctx, 60f, neon);
        Paint.FontMetrics fm = text.getFontMetrics();
        float ty = (CARD_H / 2f) - ((fm.ascent + fm.descent) / 2f);
        canvas.drawText("AirPlay", 230f, ty, text);
        return bmp;
    }

    /** 10. USB Media Liquid Glass Card: Liquid Glass crystal + Warm Terracotta Badge + Pure White Icon */
    private static Bitmap createUsbMediaCard(Context ctx) {
        Bitmap bmp = Bitmap.createBitmap(CARD_W, CARD_H, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);
        int neon = Color.parseColor("#F4A261");
        drawLiquidGlassCardBase(canvas, neon, 180f, CARD_H / 2f);

        float cy = CARD_H / 2f;
        RectF badgeRect = new RectF(136f, cy - 40f, 216f, cy + 40f);
        Paint badge = createSubtleMetallicBrandPaint(
                136f, cy - 40f, 216f, cy + 40f,
                Color.parseColor("#FDBA74"),
                Color.parseColor("#F97316"),
                Color.parseColor("#C2410C")
        );
        drawMetallicBadge(canvas, badgeRect, 20f, badge, neon);

        Paint text = createCrispTextPaint(ctx, 56f, neon);
        Paint.FontMetrics fm = text.getFontMetrics();
        float ty = (CARD_H / 2f) - ((fm.ascent + fm.descent) / 2f);
        canvas.drawText("USB Medya", 240f, ty, text);
        return bmp;
    }

    /** The TV's own channels: a sky-blue screen with its antenna, and the label. */
    private static Bitmap createLiveTvCard(Context ctx, String label) {
        Bitmap bmp = Bitmap.createBitmap(CARD_W, CARD_H, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);
        int neon = Color.parseColor("#38BDF8");
        drawLiquidGlassCardBase(canvas, neon, 180f, CARD_H / 2f);

        float cy = CARD_H / 2f + 8f;
        RectF screen = new RectF(128f, cy - 34f, 228f, cy + 38f);
        Paint badge = createSubtleMetallicBrandPaint(
                screen.left, screen.top, screen.right, screen.bottom,
                Color.parseColor("#BAE6FD"),
                Color.parseColor("#0EA5E9"),
                Color.parseColor("#0369A1")
        );
        drawMetallicBadge(canvas, screen, 14f, badge, neon);
        Paint antenna = new Paint(Paint.ANTI_ALIAS_FLAG);
        antenna.setColor(Color.parseColor("#E0F2FE"));
        antenna.setStrokeWidth(7f);
        antenna.setStrokeCap(Paint.Cap.ROUND);
        antenna.setShadowLayer(14f, 0f, 0f, neon);
        canvas.drawLine(178f, screen.top - 4f, 152f, screen.top - 34f, antenna);
        canvas.drawLine(178f, screen.top - 4f, 204f, screen.top - 34f, antenna);
        Paint glass = new Paint(Paint.ANTI_ALIAS_FLAG);
        glass.setColor(Color.argb(150, 255, 255, 255));
        canvas.drawRoundRect(new RectF(screen.left + 14f, screen.top + 12f, screen.right - 14f, screen.bottom - 12f), 8f, 8f, glass);

        Paint text = createCrispTextPaint(ctx, label.length() > 9 ? 48f : 56f, neon);
        Paint.FontMetrics fm = text.getFontMetrics();
        float ty = (CARD_H / 2f) - ((fm.ascent + fm.descent) / 2f);
        canvas.drawText(label, 252f, ty, text);
        return bmp;
    }

    /**
     * Generic Proportional 3D App Card:
     * Preserves 100% of every third-party app logo's original colors, proportions, and sharp artwork
     * while seating it inside a sculpted 3D theme-harmonized jewel housing (with extruded base shadow,
     * room-matched bevel rim, and subtle non-destructive crystal dome luster).
     */
    /**
     * Extracts the most prominent vibrant color directly from an app icon bitmap via circular HSV binning.
     */
    public static int extractDominantIconColor(Bitmap bmp, int fallback) {
        if (bmp == null || bmp.isRecycled()) return fallback;
        int w = bmp.getWidth(), h = bmp.getHeight();
        if (w <= 0 || h <= 0) return fallback;
        float[] binW = new float[12];
        float[] sinS = new float[12];
        float[] cosS = new float[12];
        float[] satS = new float[12];
        float[] valS = new float[12];
        int[] cnt = new int[12];
        float[] hsv = new float[3];
        int stepX = Math.max(1, w / 24);
        int stepY = Math.max(1, h / 24);
        for (int y = 0; y < h; y += stepY) {
            for (int x = 0; x < w; x += stepX) {
                int px = bmp.getPixel(x, y);
                int a = (px >>> 24) & 0xFF;
                if (a < 110) continue;
                int r = (px >> 16) & 0xFF, g = (px >> 8) & 0xFF, b = px & 0xFF;
                Color.RGBToHSV(r, g, b, hsv);
                float sat = hsv[1], val = hsv[2];
                if (val < 0.16f || sat < 0.18f) continue;
                int bi = (int) (((hsv[0] + 15f) % 360f) / 30f);
                if (bi < 0 || bi >= 12) bi = 0;
                float weight = (sat * sat) * (0.4f + 0.6f * val) * (a / 255f);
                double rad = Math.toRadians(hsv[0]);
                binW[bi] += weight;
                sinS[bi] += (float) (Math.sin(rad) * weight);
                cosS[bi] += (float) (Math.cos(rad) * weight);
                satS[bi] += sat * weight;
                valS[bi] += val * weight;
                cnt[bi]++;
            }
        }
        int best = -1;
        float bestW = 0f;
        for (int i = 0; i < 12; i++) {
            if (cnt[i] > 0 && binW[i] > bestW) {
                bestW = binW[i];
                best = i;
            }
        }
        if (best < 0 || bestW <= 0f) return fallback;
        float avgHue = (float) ((Math.toDegrees(Math.atan2(sinS[best], cosS[best])) + 360.0) % 360.0);
        float avgSat = Math.min(1f, Math.max(0.55f, (satS[best] / bestW) * 1.15f));
        float avgVal = Math.min(1f, Math.max(0.85f, (valS[best] / bestW) * 1.12f));
        return Color.HSVToColor(new float[]{avgHue, avgSat, avgVal});
    }

    /** Resolves an app's authentic accent color directly from its icon when available, cached per package. */
    public static int resolveAppAccentColor(Context ctx, String pkg, Drawable rawIcon) {
        if (pkg != null) {
            if (hasCustomVectorCard(pkg)) return getAppNeonColor(pkg);
            Integer cached = ICON_COLOR_CACHE.get(pkg);
            if (cached != null) return cached;
        }
        int fallback = getAppNeonColor(pkg);
        if (rawIcon == null) return fallback;
        try {
            Bitmap sample = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888);
            Canvas sc = new Canvas(sample);
            rawIcon.setBounds(0, 0, 48, 48);
            rawIcon.draw(sc);
            int extracted = extractDominantIconColor(sample, fallback);
            sample.recycle();
            if (pkg != null) ICON_COLOR_CACHE.put(pkg, extracted);
            return extracted;
        } catch (Throwable ignored) {
            return fallback;
        }
    }

    /**
     * Generic Proportional 3D App Card:
     * Preserves 100% of every third-party app logo's original colors and silhouette, emitting a true
     * shape-hugging glow derived directly from the icon's own prominent colors (no artificial box/oval glow).
     */
    private static Bitmap createGenericProportionalCard(Context ctx, String pkg, String label, Drawable rawIcon, boolean focused) {
        int neon = resolveAppAccentColor(ctx, pkg, rawIcon);
        Bitmap bmp = Bitmap.createBitmap(CARD_W, CARD_H, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);
        drawLiquidGlassCardBase(canvas, neon, 164f, CARD_H / 2f);

        if (rawIcon != null) {
            int iconBox = 128;
            int left = 88;
            int top = (CARD_H - iconBox) / 2 - 4;

            int iw = rawIcon.getIntrinsicWidth();
            int ih = rawIcon.getIntrinsicHeight();
            int drawW = iconBox, drawH = iconBox;
            if (iw > 0 && ih > 0 && iw != ih) {
                float sc = Math.min(iconBox / (float) iw, iconBox / (float) ih);
                drawW = Math.max(1, Math.round(iw * sc));
                drawH = Math.max(1, Math.round(ih * sc));
            }
            int dx = left + (iconBox - drawW) / 2;
            int dy = top + (iconBox - drawH) / 2;

            Bitmap iconBmp = Bitmap.createBitmap(drawW, drawH, Bitmap.Config.ARGB_8888);
            Canvas icCanvas = new Canvas(iconBmp);
            rawIcon.setBounds(0, 0, drawW, drawH);
            rawIcon.draw(icCanvas);

            // Re-extract dominant color directly from the rendered icon for 100% color fidelity
            neon = extractDominantIconColor(iconBmp, neon);
            if (pkg != null) ICON_COLOR_CACHE.put(pkg, neon);

            // 1. Shape-hugging glow strictly following the icon's own contour & dominant colors
            try {
                Bitmap alpha = iconBmp.extractAlpha();
                if (alpha != null) {
                    int nr = Color.red(neon), ng = Color.green(neon), nb = Color.blue(neon);
                    // Pass A: Soft outer halo hugging the icon's exact silhouette
                    Paint outerGlow = new Paint(Paint.ANTI_ALIAS_FLAG);
                    outerGlow.setColor(Color.argb(focused ? 165 : 92, nr, ng, nb));
                    outerGlow.setMaskFilter(new BlurMaskFilter(focused ? 24f : 16f, BlurMaskFilter.Blur.NORMAL));
                    canvas.drawBitmap(alpha, dx, dy, outerGlow);

                    // Pass B: Tight core aura right around the icon edges
                    Paint innerGlow = new Paint(Paint.ANTI_ALIAS_FLAG);
                    innerGlow.setColor(Color.argb(focused ? 205 : 120, Math.min(255, nr + 25), Math.min(255, ng + 25), Math.min(255, nb + 25)));
                    innerGlow.setMaskFilter(new BlurMaskFilter(focused ? 10f : 7f, BlurMaskFilter.Blur.NORMAL));
                    canvas.drawBitmap(alpha, dx, dy, innerGlow);

                    // Pass C: Subtle grounded contact shadow so the icon floats cleanly over the glass
                    Paint drop = new Paint(Paint.ANTI_ALIAS_FLAG);
                    drop.setColor(Color.argb(135, 0, 0, 0));
                    drop.setMaskFilter(new BlurMaskFilter(6f, BlurMaskFilter.Blur.NORMAL));
                    canvas.drawBitmap(alpha, dx, dy + 3.5f, drop);
                    alpha.recycle();
                }

                // Multi-color icon radiance: soft downscaled blurred echo of the icon itself so multicolored icons
                // emit each region's own real color right along its silhouette!
                int bw = Math.max(12, drawW / 4), bh = Math.max(12, drawH / 4);
                Bitmap tiny = Bitmap.createScaledBitmap(iconBmp, bw, bh, true);
                Paint colorEcho = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
                colorEcho.setAlpha(focused ? 130 : 75);
                float pad = focused ? 10f : 6f;
                canvas.drawBitmap(tiny, null, new RectF(dx - pad, dy - pad, dx + drawW + pad, dy + drawH + pad), colorEcho);
                if (tiny != iconBmp && !tiny.isRecycled()) tiny.recycle();
            } catch (Throwable ignored) {}

            // 2. Draw crisp, authentic icon directly on top (zero artificial box/pod housing)
            Paint icPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
            canvas.drawBitmap(iconBmp, dx, dy, icPaint);
            if (!iconBmp.isRecycled()) iconBmp.recycle();

            Paint text = createCrispTextPaint(ctx, label.length() > 13 ? 36f : (label.length() > 9 ? 42f : 46f), neon);
            float maxTextW = CARD_W - (left + iconBox + 48f) - 28f;
            String drawn = label;
            while (drawn.length() > 3 && text.measureText(drawn) > maxTextW) {
                drawn = drawn.substring(0, drawn.length() - 1);
            }
            if (!drawn.equals(label)) drawn = drawn.trim() + "…";
            Paint.FontMetrics fm = text.getFontMetrics();
            float ty = (CARD_H / 2f) - ((fm.ascent + fm.descent) / 2f) - 4f;
            canvas.drawText(drawn, left + iconBox + 40f, ty, text);
            return bmp;
        }

        Paint text = createCrispTextPaint(ctx, 48f, neon);
        float tw = text.measureText(label);
        Paint.FontMetrics fm = text.getFontMetrics();
        float ty = (CARD_H / 2f) - ((fm.ascent + fm.descent) / 2f) - 4f;
        canvas.drawText(label, (CARD_W - tw) / 2f, ty, text);
        return bmp;
    }

    /** TurkSinema / CloudStream TR Liquid Glass Card: Authentic Sapphire Indigo Badge + Pure White Play Icon */
    private static Bitmap createTurkSinemaCard(Context ctx) {
        Bitmap bmp = Bitmap.createBitmap(CARD_W, CARD_H, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);
        int neon = Color.parseColor("#7F52FF");
        drawLiquidGlassCardBase(canvas, neon, 175f, CARD_H / 2f);

        float box = 104f;
        float left = 108f;
        float top = (CARD_H - box) / 2f;
        RectF bRect = new RectF(left, top, left + box, top + box);
        Paint badge = createSubtleMetallicBrandPaint(
                left, top, left, top + box,
                Color.parseColor("#A5B4FC"),
                Color.parseColor("#6366F1"),
                Color.parseColor("#4338CA")
        );
        drawMetallicBadge(canvas, bRect, 26f, badge, neon);

        Paint tri = new Paint(Paint.ANTI_ALIAS_FLAG);
        tri.setColor(Color.WHITE);
        tri.setShadowLayer(4f, 0f, 2f, Color.argb(120, 0, 0, 0));
        Path p = new Path();
        float cx = left + box * 0.53f;
        float cy = top + box * 0.5f;
        p.moveTo(cx - 15f, cy - 20f);
        p.lineTo(cx - 15f, cy + 20f);
        p.lineTo(cx + 20f, cy);
        p.close();
        canvas.drawPath(p, tri);

        Paint t1 = createCrispTextPaint(ctx, 48f, neon);
        t1.setLetterSpacing(0.01f);
        canvas.drawText("Filmler", left + box + 24f, CARD_H / 2f - 4f, t1);

        Paint t2 = new Paint(Paint.ANTI_ALIAS_FLAG);
        t2.setTypeface(FontManager.getBold(ctx));
        t2.setTextSize(24f);
        t2.setLetterSpacing(0.08f);
        t2.setColor(Color.parseColor("#C4B5FD"));
        t2.setShadowLayer(20f, 0f, 0f, Color.argb(210, 127, 82, 255));
        canvas.drawText("5 TÜRKÇE KAYNAK", left + box + 26f, CARD_H / 2f + 36f, t2);
        return bmp;
    }

    /** Google Chrome Liquid Glass Card: Authentic 4 Google Colors + Pure White/Blue Center */
    private static Bitmap createChromeCard(Context ctx) {
        Bitmap bmp = Bitmap.createBitmap(CARD_W, CARD_H, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);
        int neon = Color.parseColor("#4285F4");
        drawLiquidGlassCardBase(canvas, neon, 175f, CARD_H / 2f);

        float cx = 168f;
        float cy = CARD_H / 2f;
        float r = 52f;

        // Chrome orb neon halo
        Paint orbNeon = new Paint(Paint.ANTI_ALIAS_FLAG);
        orbNeon.setColor(Color.argb(115, 66, 133, 244));
        orbNeon.setMaskFilter(new BlurMaskFilter(20f, BlurMaskFilter.Blur.NORMAL));
        canvas.drawCircle(cx, cy, r, orbNeon);

        Paint arcPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        RectF arcRect = new RectF(cx - r, cy - r, cx + r, cy + r);

        arcPaint.setColor(Color.parseColor("#EA4335"));
        canvas.drawArc(arcRect, 210f, 120f, true, arcPaint);

        arcPaint.setColor(Color.parseColor("#FBBC05"));
        canvas.drawArc(arcRect, 330f, 120f, true, arcPaint);

        arcPaint.setColor(Color.parseColor("#34A853"));
        canvas.drawArc(arcRect, 90f, 120f, true, arcPaint);

        // Center Medallion: Pure white ring + Google Blue center
        Paint whiteRing = new Paint(Paint.ANTI_ALIAS_FLAG);
        whiteRing.setColor(Color.WHITE);
        whiteRing.setShadowLayer(16f, 0f, 0f, Color.argb(200, 66, 133, 244));
        canvas.drawCircle(cx, cy, 27f, whiteRing);

        Paint blueCenter = new Paint(Paint.ANTI_ALIAS_FLAG);
        blueCenter.setColor(Color.parseColor("#4285F4"));
        canvas.drawCircle(cx, cy, 21f, blueCenter);

        // Delicate top-lit specular meniscus & machined chrome bezel over the Chrome orb
        Paint meniscus = new Paint(Paint.ANTI_ALIAS_FLAG);
        meniscus.setShader(new LinearGradient(
                cx, cy - r, cx, cy,
                new int[]{Color.argb(110, 255, 255, 255), Color.argb(0, 255, 255, 255)},
                new float[]{0f, 1f},
                Shader.TileMode.CLAMP
        ));
        canvas.drawCircle(cx, cy, r, meniscus);

        Paint orbRim = new Paint(Paint.ANTI_ALIAS_FLAG);
        orbRim.setStyle(Paint.Style.STROKE);
        orbRim.setStrokeWidth(2f);
        orbRim.setShader(new LinearGradient(
                cx - r, cy - r, cx + r, cy + r,
                new int[]{Color.argb(210, 255, 255, 255), Color.argb(40, 255, 255, 255), Color.argb(145, 66, 133, 244)},
                new float[]{0f, 0.55f, 1f},
                Shader.TileMode.CLAMP));
        canvas.drawCircle(cx, cy, r, orbRim);

        Paint text = createCrispTextPaint(ctx, 58f, neon);
        text.setLetterSpacing(0.01f);
        Paint.FontMetrics fm = text.getFontMetrics();
        float ty = (CARD_H / 2f) - ((fm.ascent + fm.descent) / 2f);
        canvas.drawText("Chrome", 248f, ty, text);
        return bmp;
    }

    /** CineParty & Games Hub Liquid Glass Folder Card */
    public static Bitmap createPartyFolderCard(Context ctx, boolean focused) {
        Bitmap bmp = Bitmap.createBitmap(CARD_W, CARD_H, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);
        int neon = Color.parseColor("#8B5CF6");
        drawLiquidGlassCardBase(canvas, neon, 175f, CARD_H / 2f);

        float cx = 165f;
        float cy = CARD_H / 2f;

        // 3D Liquid Glass Folder Backplate
        Paint folderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        folderPaint.setShader(new LinearGradient(
                cx - 50f, cy - 45f, cx + 50f, cy + 45f,
                new int[]{Color.parseColor("#7C3AED"), Color.parseColor("#4C1D95"), Color.parseColor("#2E1065")},
                null, Shader.TileMode.CLAMP
        ));
        folderPaint.setShadowLayer(18f, 0f, 6f, Color.argb(170, 139, 92, 246));

        // Folder tab
        Path folderPath = new Path();
        folderPath.moveTo(cx - 48f, cy - 36f);
        folderPath.lineTo(cx - 10f, cy - 36f);
        folderPath.lineTo(cx + 2f, cy - 24f);
        folderPath.lineTo(cx + 48f, cy - 24f);
        folderPath.quadTo(cx + 52f, cy - 24f, cx + 52f, cy - 20f);
        folderPath.lineTo(cx + 52f, cy + 38f);
        folderPath.quadTo(cx + 52f, cy + 42f, cx + 48f, cy + 42f);
        folderPath.lineTo(cx - 48f, cy + 42f);
        folderPath.quadTo(cx - 52f, cy + 42f, cx - 52f, cy + 38f);
        folderPath.lineTo(cx - 52f, cy - 32f);
        folderPath.quadTo(cx - 52f, cy - 36f, cx - 48f, cy - 36f);
        folderPath.close();
        canvas.drawPath(folderPath, folderPaint);

        // Front glass pocket
        Paint pocketPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        pocketPaint.setColor(Color.argb(90, 255, 255, 255));
        canvas.drawRoundRect(new RectF(cx - 48f, cy - 10f, cx + 48f, cy + 40f), 10f, 10f, pocketPaint);

        // 4 Glowing Game Dots inside folder
        int[] dotColors = {
            Color.parseColor("#10B981"), // SnakePhile
            Color.parseColor("#8B5CF6"), // CineQuiz
            Color.parseColor("#38BDF8"), // CineRoulette
            Color.parseColor("#F59E0B")  // CineSessiz
        };
        float[][] dotCoords = {
            {cx - 24f, cy + 6f},
            {cx + 24f, cy + 6f},
            {cx - 24f, cy + 24f},
            {cx + 24f, cy + 24f}
        };
        Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        for (int i = 0; i < 4; i++) {
            dotPaint.setColor(dotColors[i]);
            dotPaint.setShadowLayer(10f, 0f, 0f, dotColors[i]);
            canvas.drawCircle(dotCoords[i][0], dotCoords[i][1], 7f, dotPaint);
            Paint core = new Paint(Paint.ANTI_ALIAS_FLAG);
            core.setColor(Color.WHITE);
            canvas.drawCircle(dotCoords[i][0], dotCoords[i][1], 2.5f, core);
        }

        // Folder Rim Highlight
        Paint rim = new Paint(Paint.ANTI_ALIAS_FLAG);
        rim.setStyle(Paint.Style.STROKE);
        rim.setStrokeWidth(2.5f);
        rim.setColor(Color.argb(160, 255, 255, 255));
        canvas.drawPath(folderPath, rim);

        boolean tr = "tr".equals(Locale.getDefault().getLanguage());
        Paint textWhite = createCrispTextPaint(ctx, 48f, neon);
        Paint subPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        subPaint.setTypeface(FontManager.getMedium(ctx));
        subPaint.setTextSize(22f);
        subPaint.setColor(Color.parseColor("#C4B5FD"));
        subPaint.setShadowLayer(8f, 0f, 2f, Color.argb(150, 0, 0, 0));

        float tx = 248f;
        float ty = CARD_H / 2f - 4f;
        canvas.drawText(tr ? "Parti & Oyunlar" : "Party & Games", tx, ty, textWhite);
        canvas.drawText(tr ? "CineParty · 5 Oyun" : "CineParty · 5 Games", tx, ty + 34f, subPaint);
        return bmp;
    }

    /** SnakePhile Liquid Glass Card */
    public static Bitmap createSnakePhileCard(Context ctx, boolean focused) {
        Bitmap bmp = Bitmap.createBitmap(CARD_W, CARD_H, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);
        int neon = Color.parseColor("#10B981");
        drawLiquidGlassCardBase(canvas, neon, 175f, CARD_H / 2f);

        float cx = 165f;
        float cy = CARD_H / 2f;

        // 3D Emerald Metallic Coiled Serpent Badge
        Paint snakeBadge = new Paint(Paint.ANTI_ALIAS_FLAG);
        snakeBadge.setShader(new LinearGradient(
                cx - 45f, cy - 45f, cx + 45f, cy + 45f,
                new int[]{Color.parseColor("#34D399"), Color.parseColor("#10B981"), Color.parseColor("#064E3B")},
                null, Shader.TileMode.CLAMP
        ));
        snakeBadge.setShadowLayer(22f, 0f, 4f, Color.argb(180, 16, 185, 129));
        canvas.drawCircle(cx, cy, 46f, snakeBadge);

        // Serpent curve
        Paint serpent = new Paint(Paint.ANTI_ALIAS_FLAG);
        serpent.setStyle(Paint.Style.STROKE);
        serpent.setStrokeWidth(10f);
        serpent.setStrokeCap(Paint.Cap.ROUND);
        serpent.setColor(Color.WHITE);
        serpent.setShadowLayer(8f, 0f, 0f, Color.parseColor("#A7F3D0"));
        Path sp = new Path();
        sp.moveTo(cx - 24f, cy + 18f);
        sp.cubicTo(cx - 10f, cy + 30f, cx + 18f, cy + 12f, cx + 14f, cy - 8f);
        sp.cubicTo(cx + 10f, cy - 24f, cx - 18f, cy - 22f, cx - 12f, cy - 8f);
        sp.lineTo(cx + 8f, cy - 8f);
        canvas.drawPath(sp, serpent);

        // Serpent head & glowing ruby/specular eye
        Paint head = new Paint(Paint.ANTI_ALIAS_FLAG);
        head.setColor(Color.WHITE);
        canvas.drawCircle(cx + 16f, cy - 8f, 8f, head);
        Paint eye = new Paint(Paint.ANTI_ALIAS_FLAG);
        eye.setColor(Color.parseColor("#EF4444"));
        canvas.drawCircle(cx + 18f, cy - 10f, 2.5f, eye);

        Paint textWhite = createCrispTextPaint(ctx, 48f, neon);
        Paint textGreen = createCrispTextPaint(ctx, 48f, neon);
        textGreen.setColor(Color.parseColor("#10B981"));

        Paint subPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        subPaint.setTypeface(FontManager.getMedium(ctx));
        subPaint.setTextSize(22f);
        subPaint.setColor(Color.parseColor("#6EE7B7"));
        subPaint.setShadowLayer(8f, 0f, 2f, Color.argb(150, 0, 0, 0));

        float tx = 248f;
        float ty = CARD_H / 2f - 4f;
        canvas.drawText("Snake", tx, ty, textWhite);
        float sw = textWhite.measureText("Snake");
        canvas.drawText("Phile", tx + sw, ty, textGreen);
        boolean tr = "tr".equals(Locale.getDefault().getLanguage());
        canvas.drawText(tr ? "3D Gerçekçi Yılan & Afiş Avı" : "3D Realistic Movie Snake", tx, ty + 34f, subPaint);
        return bmp;
    }

    /** CineQuiz Liquid Glass Card */
    public static Bitmap createCineQuizCard(Context ctx, boolean focused) {
        Bitmap bmp = Bitmap.createBitmap(CARD_W, CARD_H, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);
        int neon = Color.parseColor("#8B5CF6");
        drawLiquidGlassCardBase(canvas, neon, 175f, CARD_H / 2f);

        float cx = 165f;
        float cy = CARD_H / 2f;

        // 3D Golden/Purple Trophy Buzzer Dome
        Paint dome = new Paint(Paint.ANTI_ALIAS_FLAG);
        dome.setShader(new LinearGradient(
                cx - 45f, cy - 45f, cx + 45f, cy + 45f,
                new int[]{Color.parseColor("#C084FC"), Color.parseColor("#8B5CF6"), Color.parseColor("#4C1D95")},
                null, Shader.TileMode.CLAMP
        ));
        dome.setShadowLayer(22f, 0f, 4f, Color.argb(180, 139, 92, 246));
        canvas.drawCircle(cx, cy, 46f, dome);

        // Trophy Cup Glyph
        Paint cup = new Paint(Paint.ANTI_ALIAS_FLAG);
        cup.setColor(Color.parseColor("#FDE68A"));
        cup.setShadowLayer(8f, 0f, 0f, Color.parseColor("#F59E0B"));
        Path cp = new Path();
        cp.moveTo(cx - 20f, cy - 22f);
        cp.lineTo(cx + 20f, cy - 22f);
        cp.lineTo(cx + 15f, cy + 2f);
        cp.quadTo(cx, cy + 18f, cx - 15f, cy + 2f);
        cp.close();
        canvas.drawPath(cp, cup);

        // Cup stem and base
        canvas.drawRect(cx - 4f, cy + 14f, cx + 4f, cy + 24f, cup);
        canvas.drawRoundRect(new RectF(cx - 18f, cy + 22f, cx + 18f, cy + 28f), 3f, 3f, cup);

        Paint textWhite = createCrispTextPaint(ctx, 48f, neon);
        Paint textPurple = createCrispTextPaint(ctx, 48f, neon);
        textPurple.setColor(Color.parseColor("#8B5CF6"));

        Paint subPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        subPaint.setTypeface(FontManager.getMedium(ctx));
        subPaint.setTextSize(22f);
        subPaint.setColor(Color.parseColor("#DDD6FE"));
        subPaint.setShadowLayer(8f, 0f, 2f, Color.argb(150, 0, 0, 0));

        float tx = 248f;
        float ty = CARD_H / 2f - 4f;
        canvas.drawText("Cine", tx, ty, textWhite);
        float cw = textWhite.measureText("Cine");
        canvas.drawText("Quiz", tx + cw, ty, textPurple);
        boolean tr = "tr".equals(Locale.getDefault().getLanguage());
        canvas.drawText(tr ? "Canlı Sinefil Bilmecesi & Buzzer" : "Live Cinephile Trivia & Buzzers", tx, ty + 34f, subPaint);
        return bmp;
    }

    /** CineRoulette Liquid Glass Card */
    public static Bitmap createCineRouletteCard(Context ctx, boolean focused) {
        Bitmap bmp = Bitmap.createBitmap(CARD_W, CARD_H, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);
        int neon = Color.parseColor("#38BDF8");
        drawLiquidGlassCardBase(canvas, neon, 175f, CARD_H / 2f);

        float cx = 165f;
        float cy = CARD_H / 2f;

        // 3D Gunmetal Revolver Cylinder
        Paint cyl = new Paint(Paint.ANTI_ALIAS_FLAG);
        cyl.setShader(new LinearGradient(
                cx - 45f, cy - 45f, cx + 45f, cy + 45f,
                new int[]{Color.parseColor("#7DD3FC"), Color.parseColor("#0284C7"), Color.parseColor("#0C4A6E")},
                null, Shader.TileMode.CLAMP
        ));
        cyl.setShadowLayer(22f, 0f, 4f, Color.argb(180, 56, 189, 248));
        canvas.drawCircle(cx, cy, 46f, cyl);

        // 6 Revolver chambers
        Paint chPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        chPaint.setColor(Color.parseColor("#090D14"));
        Paint brassRim = new Paint(Paint.ANTI_ALIAS_FLAG);
        brassRim.setStyle(Paint.Style.STROKE);
        brassRim.setStrokeWidth(2f);
        brassRim.setColor(Color.parseColor("#F59E0B"));

        for (int i = 0; i < 6; i++) {
            double ang = i * Math.PI / 3;
            float chx = cx + (float) Math.cos(ang) * 26f;
            float chy = cy + (float) Math.sin(ang) * 26f;
            canvas.drawCircle(chx, chy, 9f, chPaint);
            canvas.drawCircle(chx, chy, 9f, brassRim);
        }

        // Center Ratchet Extractor Pin
        Paint pin = new Paint(Paint.ANTI_ALIAS_FLAG);
        pin.setColor(Color.parseColor("#E0F2FE"));
        canvas.drawCircle(cx, cy, 9f, pin);
        Paint core = new Paint(Paint.ANTI_ALIAS_FLAG);
        core.setColor(Color.parseColor("#0284C7"));
        canvas.drawCircle(cx, cy, 4f, core);

        Paint textWhite = createCrispTextPaint(ctx, 48f, neon);
        Paint textBlue = createCrispTextPaint(ctx, 48f, neon);
        textBlue.setColor(Color.parseColor("#38BDF8"));

        Paint subPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        subPaint.setTypeface(FontManager.getMedium(ctx));
        subPaint.setTextSize(22f);
        subPaint.setColor(Color.parseColor("#BAE6FD"));
        subPaint.setShadowLayer(8f, 0f, 2f, Color.argb(150, 0, 0, 0));

        float tx = 248f;
        float ty = CARD_H / 2f - 4f;
        canvas.drawText("Cine", tx, ty, textWhite);
        float cw = textWhite.measureText("Cine");
        canvas.drawText("Roulette", tx + cw, ty, textBlue);
        boolean tr = "tr".equals(Locale.getDefault().getLanguage());
        canvas.drawText(tr ? "3D Revolver Ruleti & Film Seçici" : "3D Revolver Cinema Roulette", tx, ty + 34f, subPaint);
        return bmp;
    }

    /** CineSessiz Liquid Glass Card */
    public static Bitmap createCineSessizCard(Context ctx, boolean focused) {
        Bitmap bmp = Bitmap.createBitmap(CARD_W, CARD_H, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);
        int neon = Color.parseColor("#F59E0B");
        drawLiquidGlassCardBase(canvas, neon, 175f, CARD_H / 2f);

        float cx = 165f;
        float cy = CARD_H / 2f;

        // 3D Warm Gold Cinema Mask Badge
        Paint maskBadge = new Paint(Paint.ANTI_ALIAS_FLAG);
        maskBadge.setShader(new LinearGradient(
                cx - 45f, cy - 45f, cx + 45f, cy + 45f,
                new int[]{Color.parseColor("#FDE68A"), Color.parseColor("#F59E0B"), Color.parseColor("#78350F")},
                null, Shader.TileMode.CLAMP
        ));
        maskBadge.setShadowLayer(22f, 0f, 4f, Color.argb(180, 245, 158, 11));
        canvas.drawCircle(cx, cy, 46f, maskBadge);

        // Mask Face Outlines
        Paint maskOutline = new Paint(Paint.ANTI_ALIAS_FLAG);
        maskOutline.setStyle(Paint.Style.STROKE);
        maskOutline.setStrokeWidth(3.5f);
        maskOutline.setColor(Color.WHITE);
        canvas.drawOval(new RectF(cx - 24f, cy - 20f, cx + 6f, cy + 22f), maskOutline);
        // Eyes and smile
        Paint feat = new Paint(Paint.ANTI_ALIAS_FLAG);
        feat.setColor(Color.WHITE);
        canvas.drawCircle(cx - 15f, cy - 6f, 3.5f, feat);
        canvas.drawCircle(cx - 3f, cy - 6f, 3.5f, feat);
        Paint smile = new Paint(Paint.ANTI_ALIAS_FLAG);
        smile.setStyle(Paint.Style.STROKE);
        smile.setStrokeWidth(3f);
        smile.setColor(Color.WHITE);
        canvas.drawArc(new RectF(cx - 16f, cy + 2f, cx - 2f, cy + 14f), 10f, 160f, false, smile);

        Paint textWhite = createCrispTextPaint(ctx, 48f, neon);
        Paint textGold = createCrispTextPaint(ctx, 48f, neon);
        textGold.setColor(Color.parseColor("#F59E0B"));

        Paint subPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        subPaint.setTypeface(FontManager.getMedium(ctx));
        subPaint.setTextSize(22f);
        subPaint.setColor(Color.parseColor("#FDE68A"));
        subPaint.setShadowLayer(8f, 0f, 2f, Color.argb(150, 0, 0, 0));

        float tx = 248f;
        float ty = CARD_H / 2f - 4f;
        canvas.drawText("Cine", tx, ty, textWhite);
        float cw = textWhite.measureText("Cine");
        canvas.drawText("Sessiz", tx + cw, ty, textGold);
        boolean tr = "tr".equals(Locale.getDefault().getLanguage());
        canvas.drawText(tr ? "Sinema & Dizi Sessiz Sinema (Tabu)" : "Cinema Charades & Movie Taboo", tx, ty + 34f, subPaint);
        return bmp;
    }

}
