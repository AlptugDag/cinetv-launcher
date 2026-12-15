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

    public static final String DEFAULT_THEME = "cinetv";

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
        public String material = MAT_GLASS;
        /** Furniture around the DVD row (ShelfSet): "cinema" curtains, the "closet" shelf; null for none. */
        public String furniture;
        /** Secondary palette highlight used in the Settings Theme Studio swatches and rim accents. */
        public int accentSecondary;
        /** Concise designer mood descriptions for the Settings Theme Studio. */
        public String taglineTr = "";
        public String taglineEn = "";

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
    }

    public static final String MAT_GLASS = "glass", MAT_CLEAR = "clear", MAT_METAL = "metal", MAT_VELVET = "velvet",
            MAT_WOOD = "wood", MAT_NEON = "neon", MAT_BLACK = "black", MAT_REDCARPET = "redcarpet";

    /**
     * Each theme is a distinct architectural room crafted by an art director: bespoke backdrop,
     * light grading, surface material, grid density, and optical accent harmony.
     */
    public static final Theme[] THEMES = {
            new Theme("cinetv", "Alptug Default",
                    colors("#0C0816", "#160813", "#130D08", "#07131A", "#110920"),
                    new String[0], 4, true, Color.parseColor("#38BDF8"), true, false)
                    .drawn("cinetv", MAT_GLASS)
                    .studio(Color.parseColor("#E11D48"),
                            "Obsidyen sinema stüdyosu · İmza filigranı & yakut ışık",
                            "Obsidian cinema studio · Signature watermark & ruby light"),
            new Theme("glass", "Liquid Glass",
                    colors("#050B16", "#081528", "#0C1C36", "#071222"),
                    new String[0], 4, false, Color.parseColor("#7DD3FC"), true, false)
                    .drawn("glass", MAT_CLEAR)
                    .studio(Color.parseColor("#A78BFA"),
                            "Kyant0 prizmatik kristal · Optik kırılma & kutup ışığı",
                            "Kyant0 prismatic crystal · Optical refraction & aurora caustics"),
            new Theme("metal", "Metallic",
                    colors("#14161A", "#1C1F24", "#111317", "#1E2228"),
                    new String[0], 5, false, Color.parseColor("#E2E8F0"), false, false)
                    .drawn("metal", MAT_METAL)
                    .studio(Color.parseColor("#D6B88C"),
                            "Anodize titanyum monolit · Fırçalanmış şampanya metal",
                            "Anodized titanium monolith · Brushed champagne metal"),
            // Grand proscenium cinema hall with warm brass & velvet acoustics
            new Theme("cinema", "Cinema Hall",
                    colors("#160305", "#24050A", "#0E0204", "#1B0407"),
                    new String[]{"themes/cinema.webp"}, 4, false, Color.parseColor("#F2BA49"), true, false)
                    .drawn(null, MAT_VELVET).furnished("cinema")
                    .studio(Color.parseColor("#B91C1C"),
                            "Tarihi sinema salonu · Kadife perdeler & pirinç sahne ışığı",
                            "Grand cinema hall · Velvet curtains & warm brass stage glow"),
            // Criterion-style archival film collector's gallery
            new Theme("closet", "Film Closet",
                    colors("#121210", "#1A1916", "#0E0E0D", "#171614"),
                    new String[0], 5, false, Color.parseColor("#F5EFE6"), false, false)
                    .drawn("closet", MAT_CLEAR).furnished("closet")
                    .studio(Color.parseColor("#D4A373"),
                            "Koleksiyoner film arşivi · Galeri rafları & sıcak tungsten",
                            "Collector's film archive · Gallery shelving & warm tungsten"),
            // Rainy Tokyo-Noir / Blade Runner 2049 architectural neon atmosphere
            new Theme("neon", "Neon Night",
                    colors("#060714", "#100921", "#050D1C", "#160824"),
                    new String[0], 5, false, Color.parseColor("#F43F5E"), true, false)
                    .drawn("neon", MAT_NEON)
                    .studio(Color.parseColor("#22D3EE"),
                            "Yağmurlu Tokyo-Noir · Islak cam bokeh & sinematik neon",
                            "Rainy Tokyo-Noir · Wet-glass bokeh & cinematic neon"),
            // Cannes / Academy Awards gala prestige
            new Theme("redcarpet", "Red Carpet",
                    colors("#1F0207", "#34040D", "#120104", "#29030A"),
                    new String[]{"themes/redcarpet.webp"}, 4, false, Color.parseColor("#FFE082"), true, false)
                    .drawn(null, MAT_REDCARPET).furnished("redcarpet")
                    .studio(Color.parseColor("#DC2626"),
                            "Gala & kırmızı halı · Şampanya altın parıltı & kraliyet kadifesi",
                            "Premiere red carpet · Champagne gold specular & royal velvet"),
    };

    /** Ids of earlier builds' themes, kept so a TV that had one opens in its successor. */
    private static final String[][] FORMER = {{"aurora", "metal"}, {"six-columns", "cinema"}, {"scenes", "closet"}, {"dvdstore", "closet"}, {"dussehra", "neon"}, {"oled", "redcarpet"}, {"amoled", "redcarpet"}};

    public static final String MODE_DARK = "dark";
    public static final String MODE_LIGHT = "light";
    public static final String MODE_AUTO = "auto";

    private static final Map<String, Map<String, String>> captionCache = new HashMap<>();

    private ThemeManager() {}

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

    private static int[] colors(String... hex) {
        int[] out = new int[hex.length];
        for (int i = 0; i < hex.length; i++) out[i] = Color.parseColor(hex[i]);
        return out;
    }

}
