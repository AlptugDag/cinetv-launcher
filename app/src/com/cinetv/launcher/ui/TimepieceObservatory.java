package com.cinetv.launcher.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.view.View;

import java.util.Calendar;
import java.util.Locale;

/**
 * Photorealistic materials and sculpted weather diorama for the Home screen's top-left
 * Living Timepiece &amp; Weather Observatory area ({@code clock}, {@code date}, {@code weather},
 * and ceremonial {@code specialBadge}).
 *
 * <p>Every drawable and view caches its shaders and geometry per bounds/state so drawing
 * allocates zero objects per frame on Android TV GPUs.
 */
public final class TimepieceObservatory {
    private TimepieceObservatory() {}

    /**
     * Architectural material plaque behind the Home clock, date &amp; weather area.
     * Adapts seamlessly to all 6 photorealistic rooms (Liquid Glass, Brushed Titanium,
     * Cinema Hall, Film Closet, Neon Night, Red Carpet) and honors 10 Kasım mourning.
     */
    public static final class PlateDrawable extends Drawable {
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
        private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private final RectF inner = new RectF();

        private String themeId = "glass";
        private int accent = 0xFF7DD3FC;
        private boolean focused = false;
        private boolean mourning = false;

        private int lastW = -1, lastH = -1;
        private int lastLightBucket = Integer.MIN_VALUE;
        private boolean dirty = true;
        private Shader bodyShader, sheenShader, rimShader, focusBloomShader;

        public PlateDrawable() {
            stroke.setStyle(Paint.Style.STROKE);
            line.setStyle(Paint.Style.STROKE);
            SpatialOptics.registerListener(this::invalidateSelf);
        }

        public void setTheme(String themeId, int accent) {
            String next = themeId != null ? themeId : "glass";
            if (!next.equals(this.themeId) || this.accent != accent) {
                this.themeId = next;
                this.accent = accent;
                this.dirty = true;
                invalidateSelf();
            }
        }

        public void setFocused(boolean focused) {
            if (this.focused != focused) {
                this.focused = focused;
                this.dirty = true;
                invalidateSelf();
            }
        }

        public void setMourning(boolean mourning) {
            if (this.mourning != mourning) {
                this.mourning = mourning;
                this.dirty = true;
                invalidateSelf();
            }
        }

        private void rebuild(Rect b) {
            lastW = b.width();
            lastH = b.height();
            dirty = false;

            float ins = UiKit.pxf(1f);
            rect.set(b.left + ins, b.top + ins, b.right - ins, b.bottom - ins);
            float ins2 = UiKit.pxf(2.5f);
            inner.set(b.left + ins2, b.top + ins2, b.right - ins2, b.bottom - ins2);

            int topC, midC, botC;
            int rimHi, rimMid, rimLo;
            int aBoost = focused ? 96 : 0;

            if (mourning) {
                topC = Color.argb(56 + aBoost, 18, 21, 28);
                midC = Color.argb(72 + aBoost, 12, 14, 19);
                botC = Color.argb(86 + aBoost, 8, 9, 13);
                rimHi = Color.argb(focused ? 210 : 62, 203, 213, 225);
                rimMid = Color.argb(focused ? 115 : 24, 148, 163, 184);
                rimLo = Color.argb(focused ? 165 : 38, 226, 232, 240);
            } else if ("metal".equals(themeId)) {
                // CNC brushed dark titanium faceplate with warm anodized champagne hairline
                topC = Color.argb(52 + aBoost, 36, 42, 52);
                midC = Color.argb(66 + aBoost, 22, 26, 33);
                botC = Color.argb(82 + aBoost, 14, 17, 22);
                rimHi = Color.argb(focused ? 228 : 68, 226, 205, 170);
                rimMid = Color.argb(focused ? 120 : 26, 148, 163, 184);
                rimLo = Color.argb(focused ? 178 : 42, 241, 245, 249);
            } else if ("cinema".equals(themeId)) {
                // Deep espresso mahogany & brushed antique-brass cinema marquee plaque
                topC = Color.argb(54 + aBoost, 34, 18, 16);
                midC = Color.argb(70 + aBoost, 21, 11, 11);
                botC = Color.argb(86 + aBoost, 12, 7, 8);
                rimHi = Color.argb(focused ? 232 : 70, 240, 189, 94);
                rimMid = Color.argb(focused ? 118 : 26, 180, 115, 42);
                rimLo = Color.argb(focused ? 176 : 42, 253, 230, 138);
            } else if ("closet".equals(themeId)) {
                // Off-white ("kirli beyaz") alabaster gallery frosted plaque
                topC = Color.argb(72 + aBoost, 54, 54, 52);
                midC = Color.argb(88 + aBoost, 36, 36, 36);
                botC = Color.argb(102 + aBoost, 24, 24, 26);
                rimHi = Color.argb(focused ? 245 : 108, 255, 253, 248);
                rimMid = Color.argb(focused ? 150 : 48, 216, 211, 200);
                rimLo = Color.argb(focused ? 205 : 74, 245, 242, 235);
            } else if ("neon".equals(themeId)) {
                // Rain-slicked obsidian glass with rose-to-cyan hairline rim
                topC = Color.argb(50 + aBoost, 22, 12, 32);
                midC = Color.argb(68 + aBoost, 12, 10, 22);
                botC = Color.argb(84 + aBoost, 8, 12, 24);
                rimHi = Color.argb(focused ? 232 : 72, 251, 86, 117);
                rimMid = Color.argb(focused ? 126 : 30, 168, 85, 247);
                rimLo = Color.argb(focused ? 210 : 54, 56, 217, 238);
            } else if ("redcarpet".equals(themeId)) {
                // Deep crimson gala lacquer with champagne-gold mitered edge
                topC = Color.argb(56 + aBoost, 48, 10, 18);
                midC = Color.argb(72 + aBoost, 28, 7, 12);
                botC = Color.argb(88 + aBoost, 14, 5, 8);
                rimHi = Color.argb(focused ? 236 : 74, 247, 220, 136);
                rimMid = Color.argb(focused ? 126 : 28, 196, 136, 48);
                rimLo = Color.argb(focused ? 196 : 46, 255, 240, 178);
            } else {
                // Liquid Glass: whisper-translucent sapphire crystal capsule at rest
                topC = Color.argb(44 + aBoost, 22, 38, 60);
                midC = Color.argb(58 + aBoost, 12, 20, 34);
                botC = Color.argb(74 + aBoost, 8, 14, 24);
                rimHi = Color.argb(focused ? 230 : 68, 224, 242, 254);
                rimMid = Color.argb(focused ? 118 : 26, 138, 216, 255);
                rimLo = Color.argb(focused ? 182 : 42, 255, 255, 255);
            }

            float nx = SpatialOptics.focusNx();
            float ny = SpatialOptics.focusNy();
            lastLightBucket = SpatialOptics.lightBucket(nx, ny);
            float sx = SpatialOptics.specularShiftX(nx);
            float sy = SpatialOptics.specularShiftY(ny);

            bodyShader = new LinearGradient(b.left, b.top, b.left, b.bottom,
                    new int[]{topC, midC, botC},
                    new float[]{0f, 0.52f, 1f},
                    Shader.TileMode.CLAMP);

            sheenShader = new LinearGradient(
                    b.left + lastW * (0.12f + sx * 0.45f), b.top,
                    b.left + lastW * (0.48f + sx * 0.45f), b.top + lastH * (0.55f + sy * 0.2f),
                    new int[]{Color.argb(focused ? 58 : 24, 255, 255, 255), Color.TRANSPARENT},
                    new float[]{0f, 1f},
                    Shader.TileMode.CLAMP);

            rimShader = new LinearGradient(
                    b.left + lastW * (sx * 0.35f), b.top + lastH * (sy * 0.25f),
                    b.right + lastW * (sx * 0.35f), b.bottom + lastH * (sy * 0.25f),
                    new int[]{rimHi, rimMid, rimLo},
                    new float[]{0f, 0.50f, 1f},
                    Shader.TileMode.CLAMP);

            int bloomColor = mourning ? 0xFFCBD5E1 : accent;
            focusBloomShader = new RadialGradient(
                    b.left + lastW * (0.36f + sx * 0.45f),
                    b.top + lastH * (0.26f + sy * 0.32f),
                    Math.max(lastW, lastH) * 0.84f,
                    new int[]{
                            Color.argb(focused ? 62 : 18, Color.red(bloomColor), Color.green(bloomColor), Color.blue(bloomColor)),
                            Color.TRANSPARENT
                    },
                    new float[]{0f, 1f},
                    Shader.TileMode.CLAMP);
        }

        @Override
        public void draw(Canvas c) {
            Rect b = getBounds();
            if (b.width() <= 0 || b.height() <= 0) return;
            int bucket = SpatialOptics.lightBucket(SpatialOptics.focusNx(), SpatialOptics.focusNy());
            if (dirty || b.width() != lastW || b.height() != lastH || bucket != lastLightBucket) rebuild(b);

            float r = UiKit.pxf(20);

            // 1. Room-matched material body
            fill.setShader(bodyShader);
            c.drawRoundRect(rect, r, r, fill);

            // 2. Ambient key light / focus bloom
            fill.setShader(focusBloomShader);
            c.drawRoundRect(rect, r, r, fill);

            // 3. Optical top glass / brushed metal sheen
            fill.setShader(sheenShader);
            c.drawRoundRect(inner, r - UiKit.pxf(1.5f), r - UiKit.pxf(1.5f), fill);

            // 4. Subtle brushed grain streaks for Metal & Closet rooms when focused
            if (focused && !mourning && ("metal".equals(themeId) || "closet".equals(themeId))) {
                line.setStrokeWidth(Math.max(1f, UiKit.pxf(0.8f)));
                line.setColor("metal".equals(themeId)
                        ? Color.argb(14, 255, 255, 255)
                        : Color.argb(14, 224, 186, 134));
                float y1 = rect.top + rect.height() * 0.34f;
                float y2 = rect.top + rect.height() * 0.68f;
                c.drawLine(rect.left + r, y1, rect.right - r, y1, line);
                c.drawLine(rect.left + r, y2, rect.right - r, y2, line);
            }

            // 5. Outer specular chamfer rim (whisper hairline at rest, crisp on focus)
            stroke.setShader(rimShader);
            stroke.setStrokeWidth(Math.max(1f, UiKit.pxf(focused ? 1.75f : 0.95f)));
            c.drawRoundRect(rect, r, r, stroke);

            // 6. Crisp top-edge Fresnel catchlight highlight
            line.setStrokeWidth(Math.max(1f, UiKit.pxf(1.0f)));
            line.setColor(Color.argb(focused ? 118 : 38, 255, 255, 255));
            c.drawLine(rect.left + r * 0.9f, rect.top + UiKit.pxf(1.2f),
                    rect.right - r * 0.9f, rect.top + UiKit.pxf(1.2f), line);
        }

        @Override public void setAlpha(int a) { fill.setAlpha(a); }
        @Override public void setColorFilter(ColorFilter cf) { fill.setColorFilter(cf); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    /**
     * Photorealistic ceremonial satin-velvet ribbon badge for special national/holiday/memorial days
     * inside the Home timepiece plaque.
     */
    public static final class SpecialBadgeDrawable extends Drawable {
        private final boolean mourning;
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
        private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private int lastW = -1, lastH = -1;
        private Shader silkShader, sheenShader, rimShader;

        public SpecialBadgeDrawable(boolean mourning) {
            this.mourning = mourning;
            stroke.setStyle(Paint.Style.STROKE);
        }

        private void rebuild(Rect b) {
            lastW = b.width();
            lastH = b.height();
            float p = UiKit.pxf(1f);
            rect.set(b.left + p, b.top + p, b.right - p, b.bottom - p);

            silkShader = new LinearGradient(b.left, b.top, b.right, b.bottom,
                    mourning
                            ? new int[]{0xE81C1F27, 0xF2101217, 0xFA090A0E}
                            : new int[]{0xE8B90F1D, 0xF28F0B17, 0xFA5B0710},
                    new float[]{0f, 0.54f, 1f},
                    Shader.TileMode.CLAMP);

            sheenShader = new LinearGradient(b.left, b.top, b.left, b.top + lastH * 0.55f,
                    new int[]{Color.argb(56, 255, 255, 255), Color.TRANSPARENT},
                    new float[]{0f, 1f},
                    Shader.TileMode.CLAMP);

            rimShader = new LinearGradient(b.left, b.top, b.right, b.bottom,
                    mourning
                            ? new int[]{0xFFD1D5DB, 0xFF6B7280, 0xFFE5E7EB}
                            : new int[]{0xFFFFEBA8, 0xFFD99B3D, 0xFFFDE68A},
                    new float[]{0f, 0.5f, 1f},
                    Shader.TileMode.CLAMP);
        }

        @Override
        public void draw(Canvas c) {
            Rect b = getBounds();
            if (b.width() <= 0 || b.height() <= 0) return;
            if (b.width() != lastW || b.height() != lastH) rebuild(b);

            float r = UiKit.pxf(14);
            fill.setShader(silkShader);
            c.drawRoundRect(rect, r, r, fill);
            fill.setShader(sheenShader);
            c.drawRoundRect(rect, r, r, fill);
            stroke.setShader(rimShader);
            stroke.setStrokeWidth(Math.max(1f, UiKit.pxf(1.2f)));
            c.drawRoundRect(rect, r, r, stroke);
        }

        @Override public void setAlpha(int a) { fill.setAlpha(a); }
        @Override public void setColorFilter(ColorFilter cf) { fill.setColorFilter(cf); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    /**
     * Sculpted miniature photorealistic weather diorama icon (volumetric sun + corona,
     * 3D rim-lit cumulus clouds, glass raindrops, storm bolt, frost crystals, luminous crescent moon).
     * Automatically updates from any localized live weather string with zero per-frame allocations.
     */
    public static final class WeatherArtView extends View {
        public enum Condition {
            NONE, CLEAR_DAY, CLEAR_NIGHT, PARTLY_CLOUDY, CLOUDY, RAIN, STORM, SNOW, FOG
        }

        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
        private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path cloudPath = new Path();
        private final Path backCloudPath = new Path();
        private final Path moonPath = new Path();
        private final Path boltPath = new Path();

        private Condition condition = Condition.NONE;
        private int lastW = -1, lastH = -1;
        private boolean dirty = true;

        private Shader sunGlowShader, sunOrbShader, cloudShader, backCloudShader, moonShader, moonGlowShader;
        private float sunCx, sunCy, sunR;

        public WeatherArtView(Context ctx) {
            super(ctx);
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeCap(Paint.Cap.ROUND);
            stroke.setStrokeJoin(Paint.Join.ROUND);
            setVisibility(View.GONE);
        }

        /** Infers condition from localized live weather text (Turkish/English) and local hour. */
        public void updateFromText(CharSequence raw) {
            Condition next = parseCondition(raw);
            if (next != condition) {
                condition = next;
                dirty = true;
                setVisibility(next == Condition.NONE ? View.GONE : View.VISIBLE);
                invalidate();
            }
        }

        public static Condition parseCondition(CharSequence raw) {
            if (raw == null) return Condition.NONE;
            String s = raw.toString().trim().toLowerCase(Locale.ROOT);
            if (s.isEmpty()) return Condition.NONE;

            if (containsAny(s, "fırtına", "firtina", "gök gürült", "gok gurult", "şimşek", "simsek", "thunder", "storm")) {
                return Condition.STORM;
            }
            if (containsAny(s, "kar", "karlı", "karli", "tipi", "snow", "sleet", "blizzard")) {
                return Condition.SNOW;
            }
            if (containsAny(s, "yağmur", "yagmur", "sağanak", "saganak", "çise", "cise", "rain", "drizzle", "shower")) {
                return Condition.RAIN;
            }
            if (containsAny(s, "sis", "pus", "fog", "mist", "haze")) {
                return Condition.FOG;
            }
            if (containsAny(s, "parçalı", "parcali", "az bulut", "partly", "mostly clear", "few clouds")) {
                return Condition.PARTLY_CLOUDY;
            }
            if (containsAny(s, "bulut", "kapalı", "kapali", "cloud", "overcast")) {
                return Condition.CLOUDY;
            }
            if (containsAny(s, "gece", "night")) {
                return Condition.CLEAR_NIGHT;
            }
            int hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
            boolean night = (hour >= 20 || hour < 6);
            return night ? Condition.CLEAR_NIGHT : Condition.CLEAR_DAY;
        }

        private static boolean containsAny(String s, String... terms) {
            for (String t : terms) {
                if (s.contains(t)) return true;
            }
            return false;
        }

        private void rebuild(int w, int h) {
            lastW = w;
            lastH = h;
            dirty = false;
            float s = Math.min(w, h);
            float cx = w * 0.5f, cy = h * 0.5f;

            cloudPath.reset();
            backCloudPath.reset();
            moonPath.reset();
            boltPath.reset();

            // Sun coordinates (centered for clear day, upper-right peeking for partly cloudy)
            boolean peek = (condition == Condition.PARTLY_CLOUDY);
            sunCx = peek ? (cx + s * 0.16f) : cx;
            sunCy = peek ? (cy - s * 0.14f) : cy;
            sunR = peek ? (s * 0.23f) : (s * 0.27f);

            sunGlowShader = new RadialGradient(sunCx, sunCy, sunR * 1.95f,
                    new int[]{Color.argb(150, 253, 224, 71), Color.argb(46, 245, 158, 11), Color.TRANSPARENT},
                    new float[]{0f, 0.52f, 1f},
                    Shader.TileMode.CLAMP);

            sunOrbShader = new RadialGradient(sunCx - sunR * 0.30f, sunCy - sunR * 0.30f, sunR * 1.35f,
                    new int[]{0xFFFFFBEB, 0xFFFDE047, 0xFFF59E0B, 0xFFD97706},
                    new float[]{0f, 0.38f, 0.78f, 1f},
                    Shader.TileMode.CLAMP);

            // Lunar crescent
            float mr = s * 0.30f;
            moonPath.addCircle(cx - s * 0.03f, cy, mr, Path.Direction.CW);
            Path moonCut = new Path();
            moonCut.addCircle(cx + mr * 0.44f, cy - mr * 0.22f, mr * 0.84f, Path.Direction.CW);
            moonPath.op(moonCut, Path.Op.DIFFERENCE);

            moonGlowShader = new RadialGradient(cx, cy, s * 0.48f,
                    new int[]{Color.argb(95, 186, 230, 253), Color.TRANSPARENT},
                    new float[]{0f, 1f},
                    Shader.TileMode.CLAMP);

            moonShader = new LinearGradient(cx - mr, cy - mr, cx + mr, cy + mr,
                    new int[]{0xFFFFFBEB, 0xFFE2E8F0, 0xFF94A3B8},
                    new float[]{0f, 0.55f, 1f},
                    Shader.TileMode.CLAMP);

            // Sculpted foreground cumulus cloud
            float cBaseY = (condition == Condition.RAIN || condition == Condition.STORM || condition == Condition.SNOW)
                    ? (cy + s * 0.08f) : (cy + s * 0.20f);
            buildCloud(cloudPath, cx - s * 0.03f, cBaseY, s * 0.72f, s * 0.34f);
            buildCloud(backCloudPath, cx + s * 0.14f, cBaseY - s * 0.12f, s * 0.52f, s * 0.25f);

            boolean darkCloud = (condition == Condition.RAIN || condition == Condition.STORM);
            cloudShader = new LinearGradient(cx, cBaseY - s * 0.38f, cx, cBaseY + s * 0.04f,
                    darkCloud
                            ? new int[]{0xFFE2E8F0, 0xFF94A3B8, 0xFF475569}
                            : new int[]{0xFFFFFFFF, 0xFFE2ECF8, 0xFF9FB4CC},
                    new float[]{0f, 0.58f, 1f},
                    Shader.TileMode.CLAMP);

            backCloudShader = new LinearGradient(cx, cBaseY - s * 0.40f, cx, cBaseY,
                    new int[]{0xFFCBD5E1, 0xFF64748B},
                    new float[]{0f, 1f},
                    Shader.TileMode.CLAMP);

            // Storm lightning bolt
            boltPath.moveTo(cx + s * 0.02f, cBaseY - s * 0.02f);
            boltPath.lineTo(cx - s * 0.10f, cBaseY + s * 0.18f);
            boltPath.lineTo(cx - s * 0.01f, cBaseY + s * 0.18f);
            boltPath.lineTo(cx - s * 0.07f, cBaseY + s * 0.36f);
            boltPath.lineTo(cx + s * 0.11f, cBaseY + s * 0.12f);
            boltPath.lineTo(cx + s * 0.02f, cBaseY + s * 0.12f);
            boltPath.close();
        }

        private static void buildCloud(Path out, float cx, float baseY, float w, float h) {
            float l = cx - w * 0.5f, r = cx + w * 0.5f;
            float rad = h * 0.36f;
            out.addRoundRect(l, baseY - rad * 1.9f, r, baseY, rad, rad, Path.Direction.CW);
            out.addCircle(cx - w * 0.16f, baseY - h * 0.58f, h * 0.52f, Path.Direction.CW);
            out.addCircle(cx + w * 0.14f, baseY - h * 0.46f, h * 0.42f, Path.Direction.CW);
        }

        @Override
        protected void onDraw(Canvas c) {
            if (condition == Condition.NONE) return;
            int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            if (dirty || w != lastW || h != lastH) rebuild(w, h);

            float s = Math.min(w, h);
            float cx = w * 0.5f, cy = h * 0.5f;

            switch (condition) {
                case CLEAR_DAY:
                    drawSun(c);
                    break;
                case CLEAR_NIGHT:
                    drawMoon(c, cx, cy, s);
                    break;
                case PARTLY_CLOUDY:
                    drawSun(c);
                    drawCloud(c, cloudPath, cloudShader, s);
                    break;
                case CLOUDY:
                    drawCloud(c, backCloudPath, backCloudShader, s);
                    drawCloud(c, cloudPath, cloudShader, s);
                    break;
                case RAIN:
                    drawCloud(c, cloudPath, cloudShader, s);
                    drawRain(c, cx, cy, s);
                    break;
                case STORM:
                    drawCloud(c, cloudPath, cloudShader, s);
                    fill.setShader(null);
                    fill.setStyle(Paint.Style.FILL);
                    fill.setColor(0xFFFDE047);
                    c.drawPath(boltPath, fill);
                    break;
                case SNOW:
                    drawCloud(c, cloudPath, cloudShader, s);
                    drawSnowFlakes(c, cx, cy, s);
                    break;
                case FOG:
                    drawFog(c, cx, cy, s);
                    break;
                default:
                    break;
            }
        }

        private void drawSun(Canvas c) {
            fill.setStyle(Paint.Style.FILL);
            fill.setShader(sunGlowShader);
            c.drawCircle(sunCx, sunCy, sunR * 1.95f, fill);
            fill.setShader(sunOrbShader);
            c.drawCircle(sunCx, sunCy, sunR, fill);
        }

        private void drawMoon(Canvas c, float cx, float cy, float s) {
            fill.setStyle(Paint.Style.FILL);
            fill.setShader(moonGlowShader);
            c.drawCircle(cx, cy, s * 0.48f, fill);
            fill.setShader(moonShader);
            c.drawPath(moonPath, fill);
            // Two subtle twinkling star pinpoints
            fill.setShader(null);
            fill.setColor(Color.argb(220, 255, 251, 235));
            c.drawCircle(cx + s * 0.24f, cy - s * 0.22f, Math.max(1.2f, s * 0.045f), fill);
            fill.setColor(Color.argb(165, 186, 230, 253));
            c.drawCircle(cx + s * 0.30f, cy - s * 0.04f, Math.max(1f, s * 0.032f), fill);
        }

        private void drawCloud(Canvas c, Path path, Shader shader, float s) {
            fill.setStyle(Paint.Style.FILL);
            fill.setShader(shader);
            c.drawPath(path, fill);
            stroke.setShader(null);
            stroke.setStrokeWidth(Math.max(0.8f, s * 0.032f));
            stroke.setColor(Color.argb(120, 255, 255, 255));
            c.drawPath(path, stroke);
        }

        private void drawRain(Canvas c, float cx, float cy, float s) {
            stroke.setShader(null);
            stroke.setStrokeWidth(Math.max(1.3f, s * 0.068f));
            stroke.setColor(0xFF7DD3FC);
            float yTop = cy + s * 0.16f;
            float yBot = cy + s * 0.36f;
            float dx = -s * 0.07f;
            c.drawLine(cx - s * 0.18f, yTop, cx - s * 0.18f + dx, yBot, stroke);
            c.drawLine(cx + s * 0.01f, yTop + s * 0.03f, cx + s * 0.01f + dx, yBot + s * 0.03f, stroke);
            c.drawLine(cx + s * 0.19f, yTop, cx + s * 0.19f + dx, yBot, stroke);
        }

        private void drawSnowFlakes(Canvas c, float cx, float cy, float s) {
            fill.setShader(null);
            fill.setStyle(Paint.Style.FILL);
            fill.setColor(0xFFE0F2FE);
            float r = Math.max(1.5f, s * 0.060f);
            float y = cy + s * 0.25f;
            c.drawCircle(cx - s * 0.18f, y, r, fill);
            c.drawCircle(cx, y + s * 0.07f, r * 1.1f, fill);
            c.drawCircle(cx + s * 0.18f, y, r, fill);
        }

        private void drawFog(Canvas c, float cx, float cy, float s) {
            stroke.setShader(null);
            stroke.setStrokeWidth(Math.max(1.8f, s * 0.095f));
            stroke.setColor(Color.argb(190, 226, 232, 240));
            c.drawLine(cx - s * 0.30f, cy - s * 0.16f, cx + s * 0.24f, cy - s * 0.16f, stroke);
            stroke.setColor(Color.argb(225, 241, 245, 249));
            c.drawLine(cx - s * 0.36f, cy, cx + s * 0.36f, cy, stroke);
            stroke.setColor(Color.argb(150, 148, 163, 184));
            c.drawLine(cx - s * 0.22f, cy + s * 0.16f, cx + s * 0.28f, cy + s * 0.16f, stroke);
        }
    }
}
