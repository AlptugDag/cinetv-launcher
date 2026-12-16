package com.cinetv.launcher.service;

import android.content.Context;
import android.graphics.Color;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Calendar;
import java.util.HashMap;
import java.util.Map;

/**
 * Themes are rooms: each has its own scenery (drawn by the app, so no photos to download), its own panel
 * material (clear glass, brushed metal, velvet, wood, neon, black) and grid density. Every theme keeps the
 * same CineTV home (DVD shelf, AI search, spatial depth, screensaver).
 *
 * The appearance (dark / light / auto) is stored separately from the theme, so picking a theme never
 * overwrites it as older builds did.
 */
public final class ThemeManager {

    public static final String DEFAULT_THEME = "glass";

    public static final class Theme {
        public final String id;
        public final String name;
        /** Slow ambient cycle behind the content (dark appearance). */
        public final int[] palette;
        /** Asset paths; several rotate hourly. Empty means a purely procedural environment. */
        public final String[] wallpapers;
        public final int columns;
        /** The signature watermark texture of the original CineTV look. */
        public final boolean signaturePattern;
        public final int accent;
        /** The focused item lights the room in its colour. */
        public final boolean wash;
        /** Pure #000 room, no glow, no watermark: pixels off on OLED panels. */
        public final boolean pureBlack;
        /** A room drawn by the app (ThemeArt) instead of a photo; null for none. */
        public String scene;
        /** What panels and buttons are made of in this room. */
        public String material = MAT_CLEAR;
        /** Furniture around the DVD row (ShelfSet): "cinema" curtains, the "closet" shelf; null for none. */
        public String furniture;
        /** Secondary palette highlight used in the Settings Theme Studio swatches and rim accents. */
        public int accentSecondary;
        /** Concise designer mood descriptions for the Settings Theme Studio. */
        public String taglineTr = "";
        public String taglineEn = "";
        /** Curated spacious Home spatial layout default for this architectural room. */
        public String defaultLayout = LAYOUT_GALLERY;

        Theme(String id, String name, int[] palette, String[] wallpapers, int columns, boolean signaturePattern, int accent,
              boolean wash, boolean pureBlack) {
            this.id = id;
            this.name = name;
            this.palette = palette;
            this.wallpapers = wallpapers;
            this.columns = columns;
            this.signaturePattern = signaturePattern;
            this.accent = accent;
            this.accentSecondary = accent;
            this.wash = wash;
            this.pureBlack = pureBlack;
        }

        Theme drawn(String scene, String material) {
            this.scene = scene;
            this.material = material;
            return this;
        }

        Theme furnished(String furniture) {
            this.furniture = furniture;
            return this;
        }

        Theme studio(int secondary, String tr, String en) {
            this.accentSecondary = secondary;
            this.taglineTr = tr;
            this.taglineEn = en;
            return this;
        }

        Theme layout(String defaultLayout) {
            this.defaultLayout = defaultLayout;
            return this;
        }
    }

    public static final String LAYOUT_GALLERY = "gallery";
    public static final String LAYOUT_CINEMA = "cinema";
    public static final String LAYOUT_PANORAMA = "panorama";
    public static final String LAYOUT_ATELIER = "atelier";

    /**
     * Spacious, zero-overhead Home spatial architectures. Every layout keeps the photorealistic 3D
     * DVD shelf as the physical centerpiece while tailoring viewport breathing room, shelf span,
     * hero case prominence, header alignment, and executive app dock rhythm per theme.
     */
    public static final class HomeLayout {
        public final String id;
        public final String nameTr;
        public final String nameEn;
        public final String descTr;
        public final String descEn;
        /** Horizontal outer breathing margin on 1920 design canvas. */
        public final int sidePadPx;
        /** Vertical top/bottom padding around the header & shelf. */
        public final int topPadPx;
        public final int headerPadVPx;
        public final int shelfLabelTopPx;
        public final int dockTopGapPx;
        /** Number of executive app tiles per row (4 = ultra-spacious, 5 = balanced wide). */
        public final int columns;
        /** Horizontal/vertical gutter around each app plaque (design px). */
        public final int tileGutterHPx;
        public final int tileGutterVPx;
        /** Centered theatrical shelf title & category rail vs editorial left-aligned. */
        public final boolean centeredStage;
        /** Photorealistic DVD shelf proportions: focused case prominence, neighbor air, shelf span. */
        public final float focusScale;
        public final float step1Factor;
        public final float stepNMaxFactor;
        public final float spanRatio;

        HomeLayout(String id, String nameTr, String nameEn, String descTr, String descEn,
                   int sidePadPx, int topPadPx, int headerPadVPx, int shelfLabelTopPx, int dockTopGapPx,
                   int columns, int tileGutterHPx, int tileGutterVPx, boolean centeredStage,
                   float focusScale, float step1Factor, float stepNMaxFactor, float spanRatio) {
            this.id = id;
            this.nameTr = nameTr;
            this.nameEn = nameEn;
            this.descTr = descTr;
            this.descEn = descEn;
            this.sidePadPx = sidePadPx;
            this.topPadPx = topPadPx;
            this.headerPadVPx = headerPadVPx;
            this.shelfLabelTopPx = shelfLabelTopPx;
            this.dockTopGapPx = dockTopGapPx;
            this.columns = columns;
            this.tileGutterHPx = tileGutterHPx;
            this.tileGutterVPx = tileGutterVPx;
            this.centeredStage = centeredStage;
            this.focusScale = focusScale;
            this.step1Factor = step1Factor;
            this.stepNMaxFactor = stepNMaxFactor;
            this.spanRatio = spanRatio;
        }
    }

    public static final HomeLayout[] HOME_LAYOUTS = {
            new HomeLayout(LAYOUT_GALLERY,
                    "Ferah Galeri", "Airy Gallery",
                    "Geniş kenar boşluğu, havadar DVD raf aralığı ve dengeli 5'li uygulama sırası",
                    "Expansive margins, airy DVD shelf breathing room, balanced 5-tile dock",
                    82, 26, 16, 22, 18,
                    5, 14, 10, false,
                    1.54f, 1.22f, 0.50f, 0.48f),
            new HomeLayout(LAYOUT_CINEMA,
                    "Sinema Sahnesi", "Premiere Stage",
                    "Merkezi sahne başlığı, büyük başrol DVD kutusu ve sade alt uygulama şeridi",
                    "Centered theatrical title, commanding hero DVD case, streamlined bottom rail",
                    108, 22, 14, 18, 16,
                    5, 13, 10, true,
                    1.58f, 1.25f, 0.49f, 0.46f),
            new HomeLayout(LAYOUT_PANORAMA,
                    "Geniş Vitrin", "Wide Panorama",
                    "Uçtan uca panoramik raf, aynı anda daha fazla fiziksel DVD sırtı ve ince üst şerit",
                    "Edge-to-edge panoramic shelf displaying more physical spines across the room",
                    46, 16, 12, 14, 14,
                    5, 12, 9, false,
                    1.52f, 1.17f, 0.52f, 0.495f),
            new HomeLayout(LAYOUT_ATELIER,
                    "Minimalist Stüdyo", "Atelier Studio",
                    "Geniş 4'lü vitrin kutuları, bol mimari nefes alanı ve keskin stüdyo hizası",
                    "Large 4-column executive app plaques, generous negative space, crisp grid alignment",
                    96, 28, 18, 26, 24,
                    4, 16, 11, false,
                    1.53f, 1.24f, 0.50f, 0.47f),
    };

    public static final String MAT_GLASS = "glass", MAT_CLEAR = "clear", MAT_METAL = "metal", MAT_VELVET = "velvet",
            MAT_WOOD = "wood", MAT_NEON = "neon", MAT_BLACK = "black", MAT_REDCARPET = "redcarpet";

    /**
     * Six photorealistic architectural cinema rooms: each room unifies its backdrop, lighting grade,
     * physical shelf deck, DVD case exterior & interior, home app plaques, UI panel material, and
     * curated default spacious Home layout.
     */
    public static final Theme[] THEMES = {
            // Optical sapphire-crystal atrium with prismatic refraction & glacial aurora caustics
            new Theme("glass", "Liquid Glass",
                    colors("#071428", "#0E2546", "#14315B", "#081832"),
                    new String[0], 5, false, parseHexColor("#8AD8FF"), true, false)
                    .drawn("glass", MAT_CLEAR).furnished("glass").layout(LAYOUT_GALLERY)
                    .studio(parseHexColor("#A5B4FC"),
                            "Optik kristal mimarisi · Prizmatik cam & kutup ışığı",
                            "Optical crystal atrium · Prismatic glass & aurora caustics"),
            // Leica / Bang & Olufsen anodized titanium monolith with warm champagne CNC chamfers
            new Theme("metal", "Metallic",
                    colors("#181D26", "#252C38", "#12161E", "#1F2530"),
                    new String[0], 4, false, parseHexColor("#EDF2F7"), true, false)
                    .drawn("metal", MAT_METAL).furnished("metal").layout(LAYOUT_ATELIER)
                    .studio(parseHexColor("#E6C99E"),
                            "Anodize titanyum salon · Fırçalanmış çelik & şampanya şerit",
                            "Anodized titanium studio · Brushed steel & champagne seam"),
            // Grand proscenium cinema hall with volumetric light shafts, brass trim & velvet acoustics
            new Theme("cinema", "Cinema Hall",
                    colors("#1E060B", "#310912", "#140307", "#26070E"),
                    new String[]{"themes/cinema.webp"}, 5, false, parseHexColor("#F5C76B"), true, false)
                    .drawn("cinema", MAT_VELVET).furnished("cinema").layout(LAYOUT_CINEMA)
                    .studio(parseHexColor("#DC2626"),
                            "Tarihi sinema salonu · Kadife perdeler & pirinç sahne ışığı",
                            "Grand cinema hall · Velvet drapes & warm brass stage light"),
            // Criterion-grade luminous off-white ("kirli beyaz") gallery film archive with chalk plaster & daylight
            new Theme("closet", "Film Closet",
                    colors("#DFDAD0", "#EBE7DE", "#D4CFC4", "#E5E0D6"),
                    new String[0], 4, false, parseHexColor("#F5F2EB"), true, false)
                    .drawn("closet", MAT_WOOD).furnished("closet").layout(LAYOUT_GALLERY)
                    .studio(parseHexColor("#CFC9BC"),
                            "Koleksiyoner film arşivi · Kirli beyaz galeri rafları & gün ışığı",
                            "Collector's film archive · Off-white gallery shelving & soft daylight"),
            // Rainy Tokyo-Noir architectural glass penthouse with wet-surface neon reflections
            new Theme("neon", "Neon Night",
                    colors("#090B1C", "#160F30", "#08162B", "#1C0B2E"),
                    new String[0], 5, false, parseHexColor("#FF5C82"), true, false)
                    .drawn("neon", MAT_NEON).furnished("neon").layout(LAYOUT_PANORAMA)
                    .studio(parseHexColor("#38F2FF"),
                            "Yağmurlu Tokyo-Noir · Islak cam yansıması & sinematik neon",
                            "Rainy Tokyo-Noir · Wet-glass reflection & cinematic neon"),
            // Cannes / Academy Awards gala salon with royal crimson lacquer & champagne gold beams
            new Theme("redcarpet", "Red Carpet",
                    colors("#24040A", "#3D0712", "#170206", "#30050E"),
                    new String[]{"themes/redcarpet.webp"}, 5, false, parseHexColor("#FFE494"), true, false)
                    .drawn("redcarpet", MAT_REDCARPET).furnished("redcarpet").layout(LAYOUT_CINEMA)
                    .studio(parseHexColor("#E11D48"),
                            "Gala & kırmızı halı · Şampanya altın ışık & kraliyet kadifesi",
                            "Premiere red carpet · Champagne gold beams & royal velvet"),
    };

    /** Ids of earlier builds' themes, kept so a TV that had one opens in its successor. */
    private static final String[][] FORMER = {
            {"cinetv", "glass"}, {"default", "glass"}, {"aurora", "metal"},
            {"six-columns", "cinema"}, {"scenes", "closet"}, {"dvdstore", "closet"},
            {"dussehra", "neon"}, {"oled", "redcarpet"}, {"amoled", "redcarpet"}
    };

    public static final String MODE_DARK = "dark";
    public static final String MODE_LIGHT = "light";
    public static final String MODE_AUTO = "auto";

    private static final Map<String, Map<String, String>> captionCache = new HashMap<>();

    private ThemeManager() {}

    public static HomeLayout layoutById(String id) {
        if (id != null) {
            for (HomeLayout l : HOME_LAYOUTS) {
                if (l.id.equalsIgnoreCase(id)) return l;
            }
        }
        return HOME_LAYOUTS[0];
    }

    /** Active Home spatial layout for a specific theme (falls back to that room's curated signature layout). */
    public static HomeLayout layoutForTheme(Context ctx, String themeId) {
        Theme t = byId(themeId);
        if (ctx == null) return layoutById(t.defaultLayout);
        String saved = Prefs.get(ctx).getString(Prefs.HOME_LAYOUT_PREFIX + t.id, null);
        return layoutById(saved != null ? saved : t.defaultLayout);
    }

    /** Persists a spacious Home spatial layout specifically for the given theme. */
    public static void setLayoutForTheme(Context ctx, String themeId, String layoutId) {
        if (ctx == null) return;
        Theme t = byId(themeId);
        HomeLayout l = layoutById(layoutId);
        Prefs.get(ctx).edit().putString(Prefs.HOME_LAYOUT_PREFIX + t.id, l.id).apply();
    }

    /** A picture the viewer sent from the phone (Settings › Background). */
    public static java.io.File customWallpaper(Context ctx) {
        return new java.io.File(ctx.getFilesDir(), "custom_wallpaper.jpg");
    }

    public static boolean hasCustomWallpaper(Context ctx) {
        return customWallpaper(ctx).isFile();
    }

    /** The phone's picture is the backdrop until a theme is picked again. */
    public static boolean usesCustomWallpaper(Context ctx) {
        return hasCustomWallpaper(ctx) && Prefs.get(ctx).getBoolean(Prefs.CUSTOM_WALLPAPER, false);
    }

    public static void useCustomWallpaper(Context ctx, boolean on) {
        Prefs.get(ctx).edit().putBoolean(Prefs.CUSTOM_WALLPAPER, on).apply();
    }

    public static void resetCustomWallpaper(Context ctx) {
        Prefs.get(ctx).edit().putBoolean(Prefs.CUSTOM_WALLPAPER, false).apply();
        try {
            java.io.File f = customWallpaper(ctx);
            if (f.exists()) f.delete();
        } catch (Throwable ignored) {}
    }

    public static Theme current(Context ctx) {
        return byId(Prefs.get(ctx).getString(Prefs.THEME, DEFAULT_THEME));
    }

    public static Theme byId(String id) {
        for (String[] f : FORMER) if (f[0].equalsIgnoreCase(id)) id = f[1];
        for (Theme t : THEMES) if (t.id.equalsIgnoreCase(id)) return t;
        return THEMES[0];
    }

    public static void setTheme(Context ctx, String id) {
        Prefs.get(ctx).edit().putString(Prefs.THEME, byId(id).id).putBoolean(Prefs.CUSTOM_WALLPAPER, false).apply();
    }

    /** dark, light or auto. Earlier builds wrote theme ids into this key; those read as dark. */
    public static String appearance(Context ctx) {
        String v = Prefs.globalOrLocal(ctx, Prefs.GLOBAL_APPEARANCE, MODE_DARK).toLowerCase(java.util.Locale.ROOT);
        if (MODE_LIGHT.equals(v) || MODE_AUTO.equals(v)) return v;
        return MODE_DARK;
    }

    public static void setAppearance(Context ctx, String mode) {
        Prefs.putGlobal(ctx, Prefs.GLOBAL_APPEARANCE, mode);
    }

    public static String nextAppearance(String mode) {
        if (MODE_DARK.equals(mode)) return MODE_AUTO;
        if (MODE_AUTO.equals(mode)) return MODE_LIGHT;
        return MODE_DARK;
    }

    /** Every room is dark, as a cinema is: there is no light mode. */
    public static boolean isLight(Context ctx) {
        return false;
    }

    /** The wallpaper for this hour; multi-picture themes advance once an hour. */
    public static String wallpaperNow(Theme theme) {
        if (theme.wallpapers.length == 0) return null;
        long hours = System.currentTimeMillis() / 3_600_000L;
        return theme.wallpapers[(int) (hours % theme.wallpapers.length)];
    }

    /** Photo credit or place name for the picture, from the theme's captions.txt (required for CC BY photos). */
    public static synchronized String caption(Context ctx, String wallpaperPath) {
        if (wallpaperPath == null) return null;
        int slash = wallpaperPath.lastIndexOf('/');
        String dir = wallpaperPath.substring(0, slash + 1);
        String file = wallpaperPath.substring(slash + 1);
        Map<String, String> captions = captionCache.get(dir);
        if (captions == null) {
            captions = new HashMap<>();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(
                    ctx.getAssets().open(dir + "captions.txt"), StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null) {
                    int tab = line.indexOf('\t');
                    if (!line.startsWith("#") && tab > 0) captions.put(line.substring(0, tab), line.substring(tab + 1));
                }
            } catch (Throwable ignored) {
            }
            captionCache.put(dir, captions);
        }
        return captions.get(file);
    }

    private static int parseHexColor(String hex) {
        if (hex == null || hex.isEmpty() || hex.charAt(0) != '#') return 0xFF000000;
        long val = Long.parseLong(hex.substring(1), 16);
        if (hex.length() == 7) val |= 0xFF000000L;
        return (int) val;
    }

    private static int[] colors(String... hex) {
        int[] out = new int[hex.length];
        for (int i = 0; i < hex.length; i++) out[i] = parseHexColor(hex[i]);
        return out;
    }

}
