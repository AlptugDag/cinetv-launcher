package com.cinetv.launcher;

import android.content.Context;
import android.graphics.Typeface;

public final class FontManager {
    private static Typeface poppinsBlack;
    private static Typeface poppinsBold;
    private static Typeface poppinsMedium;
    private static Typeface marker;
    private static Typeface montserratBold;

    public static synchronized Typeface getMontserratBold(Context context) {
        if (montserratBold == null) {
            try {
                montserratBold = Typeface.createFromAsset(context.getAssets(), "fonts/Montserrat-Bold.ttf");
            } catch (Throwable t) {
                montserratBold = getBold(context);
            }
        }
        return montserratBold;
    }

    private FontManager() {}

    public static synchronized Typeface getBlack(Context context) {
        if (poppinsBlack == null) {
            try {
                poppinsBlack = Typeface.createFromAsset(context.getAssets(), "fonts/Poppins-Black.ttf");
            } catch ( Throwable t ) {
                poppinsBlack = Typeface.create("sans-serif-black", Typeface.BOLD);
            }
        }
        return poppinsBlack;
    }

    public static synchronized Typeface getBold(Context context) {
        if (poppinsBold == null) {
            try {
                poppinsBold = Typeface.createFromAsset(context.getAssets(), "fonts/Poppins-Bold.ttf");
            } catch ( Throwable t ) {
                poppinsBold = Typeface.create("sans-serif", Typeface.BOLD);
            }
        }
        return poppinsBold;
    }

    public static synchronized Typeface getMedium(Context context) {
        if (poppinsMedium == null) {
            try {
                poppinsMedium = Typeface.createFromAsset(context.getAssets(), "fonts/Poppins-Medium.ttf");
            } catch ( Throwable t ) {
                poppinsMedium = Typeface.create("sans-serif-medium", Typeface.NORMAL);
            }
        }
        return poppinsMedium;
    }

    public static Typeface bold(Context context) {
        return getBold(context);
    }

    public static Typeface regular(Context context) {
        return getMedium(context);
    }

    /** Caveat Brush: a felt-tip handwriting face (full Turkish coverage) for notes inside the DVD case. */
    public static synchronized Typeface getMarker(Context context) {
        if (marker == null) {
            try {
                marker = Typeface.createFromAsset(context.getAssets(), "fonts/CaveatBrush-Regular.ttf");
            } catch ( Throwable t ) {
                marker = Typeface.create("casual", Typeface.NORMAL);
            }
        }
        return marker;
    }

    /** Theme-harmonized typeface for the DVD inner booklet title (distinct per room). */
    public static Typeface getThemeBookletTitleTypeface(String theme, Context context) {
        String t = theme == null ? "" : theme.toLowerCase(java.util.Locale.ROOT);
        switch (t) {
            case "closet":
                return Typeface.create("serif", Typeface.NORMAL);
            case "cinema":
                return Typeface.create("serif", Typeface.BOLD_ITALIC);
            case "redcarpet":
                return Typeface.create("serif", Typeface.BOLD);
            case "glass":
                return getBold(context);
            case "metal":
                return Typeface.create("sans-serif-condensed", Typeface.BOLD);
            case "neon":
                return getBlack(context);
            case "oled":
                return Typeface.create("sans-serif-light", Typeface.BOLD);
            default:
                return getBold(context);
        }
    }

    /** Theme-harmonized typeface for the DVD inner booklet story, overview, director and cast credits. */
    public static Typeface getThemeBookletBodyTypeface(String theme, Context context) {
        String t = theme == null ? "" : theme.toLowerCase(java.util.Locale.ROOT);
        switch (t) {
            case "closet":
                return Typeface.create("sans-serif", Typeface.NORMAL);
            case "cinema":
                return Typeface.create("serif", Typeface.NORMAL);
            case "redcarpet":
                return Typeface.create("serif", Typeface.ITALIC);
            case "glass":
                return Typeface.create("sans-serif-light", Typeface.NORMAL);
            case "metal":
                return Typeface.create("monospace", Typeface.NORMAL);
            case "neon":
                return Typeface.create("sans-serif-condensed", Typeface.NORMAL);
            case "oled":
                return Typeface.create("sans-serif", Typeface.NORMAL);
            default:
                return getMedium(context);
        }
    }

    /** Theme-harmonized typeface for DVD booklet colophon / metadata micro-headers. */
    public static Typeface getThemeBookletLabelTypeface(String theme, Context context) {
        String t = theme == null ? "" : theme.toLowerCase(java.util.Locale.ROOT);
        switch (t) {
            case "closet":
                return Typeface.create("monospace", Typeface.NORMAL);
            case "cinema":
                return Typeface.create("sans-serif-condensed", Typeface.BOLD);
            case "redcarpet":
                return Typeface.create("serif", Typeface.BOLD);
            case "metal":
                return Typeface.create("monospace", Typeface.BOLD);
            case "neon":
                return Typeface.create("monospace", Typeface.BOLD);
            case "glass":
            default:
                return getMedium(context);
        }
    }

    /** Theme-harmonized typeface for the trailer bay title above the screen. */
    public static Typeface getThemeTrailerLabelTypeface(String theme, Context context) {
        String t = theme == null ? "" : theme.toLowerCase(java.util.Locale.ROOT);
        switch (t) {
            case "closet":
                return getMarker(context);
            case "cinema":
                return Typeface.create("serif", Typeface.BOLD_ITALIC);
            case "redcarpet":
                return Typeface.create("serif", Typeface.BOLD);
            case "metal":
                return Typeface.create("monospace", Typeface.BOLD);
            case "neon":
                return getBlack(context);
            case "glass":
            default:
                return getBold(context);
        }
    }

    /** Theme-harmonized typeface for the DVD case spine title text. */
    public static Typeface getThemeSpineTypeface(String theme, Context context) {
        String t = theme == null ? "" : theme.toLowerCase(java.util.Locale.ROOT);
        switch (t) {
            case "closet":
                return Typeface.create("serif", Typeface.BOLD);
            case "cinema":
            case "redcarpet":
                return Typeface.create("serif", Typeface.BOLD);
            case "glass":
                return Typeface.create("sans-serif-condensed", Typeface.BOLD);
            case "metal":
                return Typeface.create("sans-serif-black", Typeface.BOLD);
            case "neon":
                return getBlack(context);
            case "oled":
                return Typeface.create("sans-serif", Typeface.BOLD);
            default:
                return getBlack(context);
        }
    }

    /** Theme-specific display typeface for the showcase title ("vitrin başlığı") — distinct per theme. */
    public static Typeface getThemeShowcaseTitleTypeface(String theme, Context context) {
        String t = theme == null ? "" : theme.toLowerCase(java.util.Locale.ROOT);
        switch (t) {
            case "metal":
                return Typeface.create("monospace", Typeface.BOLD);
            case "cinema":
                return Typeface.create("serif", Typeface.BOLD_ITALIC);
            case "closet":
                return Typeface.create("serif", Typeface.BOLD);
            case "neon":
                return getBlack(context);
            case "redcarpet":
                return Typeface.create("sans-serif-condensed", Typeface.BOLD);
            case "glass":
            default:
                return getMontserratBold(context);
        }
    }

    /** Theme-harmonized letter spacing for showcase title. */
    public static float getThemeShowcaseLetterSpacing(String theme) {
        String t = theme == null ? "" : theme.toLowerCase(java.util.Locale.ROOT);
        switch (t) {
            case "redcarpet":
                return 0.28f;
            case "cinema":
                return 0.22f;
            case "metal":
                return 0.26f;
            case "closet":
                return 0.20f;
            case "neon":
                return 0.16f;
            case "glass":
            default:
                return 0.22f;
        }
    }
}
