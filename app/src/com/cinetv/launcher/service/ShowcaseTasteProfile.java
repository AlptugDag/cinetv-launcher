package com.cinetv.launcher.service;

import android.content.Context;

import com.cinetv.launcher.service.MovieCatalog.Movie;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Local-only implicit cinema taste & watched-title memory for CineTV's Home Showcase ("Vitrin").
 *
 * Quietly learns from real viewer actions (launching films, inspecting DVD cases, dismissing
 * unfinished titles) with gentle exponential decay and strictly bounded scoring so personal taste
 * elevates Vitrin curation without ever locking the viewer inside a repetitive filter bubble.
 */
public final class ShowcaseTasteProfile {

    private static final String PREF_KEY = "showcase_taste_profile_v1";
    private static final int MAX_WATCHED = 240;
    private static final int MAX_DISMISSED = 80;
    private static final int MAX_DIRECTORS = 48;
    private static final double DECAY_PER_INTERACTION = 0.965;
    private static final Object LOCK = new Object();

    private static TasteSnapshot cached;

    /** Immutable, JVM-testable taste snapshot used during showcase re-ranking and prompt enrichment. */
    public static final class TasteSnapshot {
        public final Map<Integer, Double> genreWeights;
        public final Map<String, Double> directorWeights;
        public final Map<Integer, Double> decadeWeights;
        public final Set<String> watchedKeys;
        public final Set<String> dismissedKeys;
        public final List<String> recentWatchedTitles;

        public TasteSnapshot(
                Map<Integer, Double> genreWeights,
                Map<String, Double> directorWeights,
                Map<Integer, Double> decadeWeights,
                Set<String> watchedKeys,
                Set<String> dismissedKeys,
                List<String> recentWatchedTitles) {
            this.genreWeights = genreWeights != null ? genreWeights : Collections.emptyMap();
            this.directorWeights = directorWeights != null ? directorWeights : Collections.emptyMap();
            this.decadeWeights = decadeWeights != null ? decadeWeights : Collections.emptyMap();
            this.watchedKeys = watchedKeys != null ? watchedKeys : Collections.emptySet();
            this.dismissedKeys = dismissedKeys != null ? dismissedKeys : Collections.emptySet();
            this.recentWatchedTitles = recentWatchedTitles != null ? recentWatchedTitles : Collections.emptyList();
        }

        public boolean isEmpty() {
            return genreWeights.isEmpty() && directorWeights.isEmpty() && decadeWeights.isEmpty()
                    && watchedKeys.isEmpty() && dismissedKeys.isEmpty();
        }

        public boolean isWatched(Movie m) {
            if (m == null || watchedKeys.isEmpty()) return false;
            return matchesKeySet(m, watchedKeys);
        }

        public boolean isDismissed(Movie m) {
            if (m == null || dismissedKeys.isEmpty()) return false;
            return matchesKeySet(m, dismissedKeys);
        }

        /**
         * Bounded cinephile taste affinity bonus in {@code [-1.2, +1.5]} so viewer preferences
         * lift personally resonant picks without overwhelming objective quality or variety.
         */
        public double affinityBonus(Movie m) {
            if (m == null) return 0.0;
            if (isDismissed(m)) return -1.2;

            double bonus = 0.0;

            // 1. Genre affinity (normalized against strongest genre, capped at +0.75)
            if (m.genreIds != null && m.genreIds.length > 0 && !genreWeights.isEmpty()) {
                double maxG = maxPositive(genreWeights.values());
                if (maxG > 0.01) {
                    double sum = 0.0;
                    int matched = 0;
                    for (int g : m.genreIds) {
                        Double w = genreWeights.get(g);
                        if (w != null && w > 0) {
                            sum += w / maxG;
                            matched++;
                        }
                    }
                    if (matched > 0) {
                        double avg = sum / Math.max(1, Math.min(2, m.genreIds.length));
                        bonus += Math.min(0.75, avg * 0.65);
                    }
                }
            }

            // 2. Admired director affinity (gentle boost, capped at +0.45)
            String dir = normalizeDirector(m.director);
            if (!dir.isEmpty() && !directorWeights.isEmpty()) {
                Double dw = directorWeights.get(dir);
                if (dw != null && dw > 0) {
                    double maxD = maxPositive(directorWeights.values());
                    if (maxD > 0.01) {
                        bonus += Math.min(0.45, (dw / maxD) * 0.45);
                    }
                }
            }

            // 3. Era / decade affinity (gentle boost, capped at +0.30)
            int dec = (m.year >= 1920 && m.year <= 2099) ? (m.year / 10) * 10 : -1;
            if (dec > 0 && !decadeWeights.isEmpty()) {
                Double ew = decadeWeights.get(dec);
                if (ew != null && ew > 0) {
                    double maxE = maxPositive(decadeWeights.values());
                    if (maxE > 0.01) {
                        bonus += Math.min(0.30, (ew / maxE) * 0.30);
                    }
                }
            }

            return Math.max(-1.2, Math.min(1.5, bonus));
        }

        /** Compact 1-2 line taste context for AI curation prompts (mild hints + watched exclusions). */
        public String formatHintForPrompt() {
            if (isEmpty()) return "";
            StringBuilder sb = new StringBuilder();
            List<Map.Entry<Integer, Double>> topGenres = new ArrayList<>(genreWeights.entrySet());
            Collections.sort(topGenres, (a, b) -> Double.compare(b.getValue(), a.getValue()));
            List<String> gNames = new ArrayList<>();
            for (int i = 0; i < topGenres.size() && gNames.size() < 3; i++) {
                if (topGenres.get(i).getValue() < 0.8) break;
                String name = genreNameEn(topGenres.get(i).getKey());
                if (!name.isEmpty()) gNames.add(name);
            }

            List<Map.Entry<String, Double>> topDirs = new ArrayList<>(directorWeights.entrySet());
            Collections.sort(topDirs, (a, b) -> Double.compare(b.getValue(), a.getValue()));
            List<String> dNames = new ArrayList<>();
            for (int i = 0; i < topDirs.size() && dNames.size() < 3; i++) {
                if (topDirs.get(i).getValue() < 1.2) break;
                dNames.add(topDirs.get(i).getKey());
            }

            if (!gNames.isEmpty() || !dNames.isEmpty()) {
                sb.append("\nIMPLICIT VIEWING TASTE (soft affinity hint—still surprise the viewer with fresh discoveries):\n");
                if (!gNames.isEmpty()) sb.append("- Frequently gravitates toward: ").append(join(gNames, ", ")).append('\n');
                if (!dNames.isEmpty()) sb.append("- Recently explored directors: ").append(join(dNames, ", ")).append('\n');
            }
            if (!recentWatchedTitles.isEmpty()) {
                int from = Math.max(0, recentWatchedTitles.size() - 16);
                List<String> tail = recentWatchedTitles.subList(from, recentWatchedTitles.size());
                sb.append("- ALREADY WATCHED (NEVER recommend these exact titles again): ")
                        .append(join(tail, ", ")).append('\n');
            }
            return sb.toString();
        }
    }

    private ShowcaseTasteProfile() {}

    /** Strong positive signal + marks movie as already watched so Vitrin suppresses repeating it. */
    public static void recordWatch(Context ctx, Movie m) {
        recordSignal(ctx, m, 2.2, 1.8, 1.0, true, false);
    }

    /** Mild curiosity signal when the viewer opens a DVD case on the shelf to read/preview it. */
    public static void recordInspect(Context ctx, Movie m) {
        recordSignal(ctx, m, 0.7, 0.5, 0.3, false, false);
    }

    /** Soft negative signal when the viewer dismisses a film from Continue Watching. */
    public static void recordDismiss(Context ctx, Movie m) {
        recordSignal(ctx, m, -0.35, 0.0, 0.0, false, true);
    }

    public static TasteSnapshot snapshot(Context ctx) {
        if (ctx == null) {
            return new TasteSnapshot(null, null, null, null, null, null);
        }
        synchronized (LOCK) {
            TasteSnapshot base = loadLocked(ctx);
            // Also merge active unfinished WatchHistory titles into watchedKeys so they are never redundantly pitched
            Set<String> mergedWatched = new HashSet<>(base.watchedKeys);
            try {
                for (WatchHistory.Entry e : WatchHistory.all(ctx)) {
                    if (e != null && e.movie != null) addMovieKeys(e.movie, mergedWatched);
                }
            } catch (Throwable ignored) {}
            if (mergedWatched.size() == base.watchedKeys.size()) return base;
            return new TasteSnapshot(
                    base.genreWeights,
                    base.directorWeights,
                    base.decadeWeights,
                    mergedWatched,
                    base.dismissedKeys,
                    base.recentWatchedTitles);
        }
    }

    public static String formatHintForPrompt(Context ctx) {
        return snapshot(ctx).formatHintForPrompt();
    }

    private static void recordSignal(
            Context ctx, Movie m,
            double genreDelta, double dirDelta, double decadeDelta,
            boolean markWatched, boolean markDismissed) {
        if (ctx == null || m == null) return;
        synchronized (LOCK) {
            try {
                JSONObject root = readJsonLocked(ctx);

                // Apply gentle exponential decay to existing weights on positive interactions
                if (genreDelta > 0) {
                    decayMap(root.optJSONObject("g"));
                    decayMap(root.optJSONObject("d"));
                    decayMap(root.optJSONObject("e"));
                }

                if (m.genreIds != null && m.genreIds.length > 0 && Math.abs(genreDelta) > 0.001) {
                    JSONObject gObj = ensureObject(root, "g");
                    for (int gid : m.genreIds) {
                        if (gid <= 0) continue;
                        String k = String.valueOf(gid);
                        double next = Math.max(0.0, Math.min(20.0, gObj.optDouble(k, 0.0) + genreDelta));
                        if (next > 0.05) gObj.put(k, round2(next));
                        else gObj.remove(k);
                    }
                }

                String dir = normalizeDirector(m.director);
                if (!dir.isEmpty() && dirDelta > 0.001) {
                    JSONObject dObj = ensureObject(root, "d");
                    double next = Math.min(18.0, dObj.optDouble(dir, 0.0) + dirDelta);
                    dObj.put(dir, round2(next));
                    pruneSmallest(dObj, MAX_DIRECTORS);
                }

                int dec = (m.year >= 1920 && m.year <= 2099) ? (m.year / 10) * 10 : -1;
                if (dec > 0 && decadeDelta > 0.001) {
                    JSONObject eObj = ensureObject(root, "e");
                    String k = String.valueOf(dec);
                    eObj.put(k, round2(Math.min(18.0, eObj.optDouble(k, 0.0) + decadeDelta)));
                }

                if (markWatched) {
                    appendUniqueKeys(root, "w", movieKeysList(m), MAX_WATCHED);
                    String displayTitle = (m.originalTitle != null && !m.originalTitle.trim().isEmpty())
                            ? m.originalTitle.trim() : (m.title != null ? m.title.trim() : "");
                    if (!displayTitle.isEmpty()) {
                        appendUniqueKeys(root, "wt", Collections.singletonList(displayTitle), 64);
                    }
                }

                if (markDismissed) {
                    appendUniqueKeys(root, "x", movieKeysList(m), MAX_DISMISSED);
                }

                Prefs.get(ctx).edit().putString(PREF_KEY, root.toString()).apply();
                cached = parseSnapshot(root);
            } catch (Throwable ignored) {
            }
        }
    }

    private static TasteSnapshot loadLocked(Context ctx) {
        if (cached != null) return cached;
        cached = parseSnapshot(readJsonLocked(ctx));
        return cached;
    }

    private static JSONObject readJsonLocked(Context ctx) {
        try {
            String raw = Prefs.get(ctx).getString(PREF_KEY, "");
            if (raw != null && !raw.isEmpty()) return new JSONObject(raw);
        } catch (Throwable ignored) {}
        return new JSONObject();
    }

    private static TasteSnapshot parseSnapshot(JSONObject root) {
        Map<Integer, Double> genres = new HashMap<>();
        JSONObject gObj = root.optJSONObject("g");
        if (gObj != null) {
            Iterator<String> it = gObj.keys();
            while (it.hasNext()) {
                String k = it.next();
                try {
                    int id = Integer.parseInt(k);
                    double v = gObj.optDouble(k, 0.0);
                    if (v > 0.05) genres.put(id, v);
                } catch (Throwable ignored) {}
            }
        }

        Map<String, Double> dirs = new HashMap<>();
        JSONObject dObj = root.optJSONObject("d");
        if (dObj != null) {
            Iterator<String> it = dObj.keys();
            while (it.hasNext()) {
                String k = it.next();
                double v = dObj.optDouble(k, 0.0);
                if (v > 0.05) dirs.put(k, v);
            }
        }

        Map<Integer, Double> decs = new HashMap<>();
        JSONObject eObj = root.optJSONObject("e");
        if (eObj != null) {
            Iterator<String> it = eObj.keys();
            while (it.hasNext()) {
                String k = it.next();
                try {
                    int dec = Integer.parseInt(k);
                    double v = eObj.optDouble(k, 0.0);
                    if (v > 0.05) decs.put(dec, v);
                } catch (Throwable ignored) {}
            }
        }

        Set<String> watched = new HashSet<>();
        JSONArray wArr = root.optJSONArray("w");
        if (wArr != null) {
            for (int i = 0; i < wArr.length(); i++) {
                String s = wArr.optString(i, "");
                if (!s.isEmpty()) watched.add(s);
            }
        }

        Set<String> dismissed = new HashSet<>();
        JSONArray xArr = root.optJSONArray("x");
        if (xArr != null) {
            for (int i = 0; i < xArr.length(); i++) {
                String s = xArr.optString(i, "");
                if (!s.isEmpty()) dismissed.add(s);
            }
        }

        List<String> watchedTitles = new ArrayList<>();
        JSONArray wtArr = root.optJSONArray("wt");
        if (wtArr != null) {
            for (int i = 0; i < wtArr.length(); i++) {
                String s = wtArr.optString(i, "");
                if (!s.isEmpty()) watchedTitles.add(s);
            }
        }

        return new TasteSnapshot(
                Collections.unmodifiableMap(genres),
                Collections.unmodifiableMap(dirs),
                Collections.unmodifiableMap(decs),
                Collections.unmodifiableSet(watched),
                Collections.unmodifiableSet(dismissed),
                Collections.unmodifiableList(watchedTitles));
    }

    private static void decayMap(JSONObject obj) {
        if (obj == null) return;
        List<String> toRemove = new ArrayList<>();
        Iterator<String> it = obj.keys();
        while (it.hasNext()) {
            String k = it.next();
            double v = obj.optDouble(k, 0.0) * DECAY_PER_INTERACTION;
            if (v < 0.08) toRemove.add(k);
            else {
                try { obj.put(k, round2(v)); } catch (Throwable ignored) {}
            }
        }
        for (String k : toRemove) obj.remove(k);
    }

    private static void pruneSmallest(JSONObject obj, int maxSize) {
        if (obj == null || obj.length() <= maxSize) return;
        List<Map.Entry<String, Double>> entries = new ArrayList<>();
        Iterator<String> it = obj.keys();
        while (it.hasNext()) {
            String k = it.next();
            entries.add(new java.util.AbstractMap.SimpleEntry<>(k, obj.optDouble(k, 0.0)));
        }
        Collections.sort(entries, (a, b) -> Double.compare(a.getValue(), b.getValue()));
        int drop = entries.size() - maxSize;
        for (int i = 0; i < drop; i++) obj.remove(entries.get(i).getKey());
    }

    private static JSONObject ensureObject(JSONObject root, String key) throws org.json.JSONException {
        JSONObject obj = root.optJSONObject(key);
        if (obj == null) {
            obj = new JSONObject();
            root.put(key, obj);
        }
        return obj;
    }

    private static void appendUniqueKeys(JSONObject root, String key, List<String> additions, int maxLen)
            throws org.json.JSONException {
        if (additions == null || additions.isEmpty()) return;
        JSONArray arr = root.optJSONArray(key);
        List<String> items = new ArrayList<>((arr != null ? arr.length() : 0) + additions.size());
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                String v = arr.optString(i, "");
                if (!v.isEmpty()) items.add(v);
            }
        }
        for (String add : additions) {
            if (add == null || add.isEmpty()) continue;
            items.remove(add);
            items.add(add);
        }
        while (items.size() > maxLen) items.remove(0);
        JSONArray next = new JSONArray();
        for (String s : items) next.put(s);
        root.put(key, next);
    }

    public static List<String> movieKeysList(Movie m) {
        List<String> keys = new ArrayList<>(3);
        if (m == null) return keys;
        if (m.tmdbId > 0) keys.add("tmdb:" + m.tmdbId);
        if (m.imdbId != null && !m.imdbId.trim().isEmpty()) {
            keys.add("imdb:" + m.imdbId.trim().toLowerCase(Locale.ROOT));
        }
        String norm = ShowcaseHistory.normalizeKey(m);
        if (!norm.isEmpty() && !norm.equals("|0")) keys.add(norm);
        return keys;
    }

    private static void addMovieKeys(Movie m, Set<String> out) {
        for (String k : movieKeysList(m)) out.add(k);
    }

    private static boolean matchesKeySet(Movie m, Set<String> set) {
        for (String k : movieKeysList(m)) {
            if (set.contains(k)) return true;
        }
        return false;
    }

    private static double maxPositive(java.util.Collection<Double> vals) {
        double max = 0.0;
        for (Double d : vals) {
            if (d != null && d > max) max = d;
        }
        return max;
    }

    private static String normalizeDirector(String director) {
        if (director == null) return "";
        String d = director.trim().toLowerCase(Locale.ROOT);
        int comma = d.indexOf(',');
        if (comma > 0) d = d.substring(0, comma).trim();
        return d;
    }

    private static double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }

    private static String join(List<String> list, String sep) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) sb.append(sep);
            sb.append(list.get(i));
        }
        return sb.toString();
    }

    public static String genreNameEn(int id) {
        switch (id) {
            case 28: return "Action";
            case 12: return "Adventure";
            case 16: return "Animation";
            case 35: return "Comedy";
            case 80: return "Crime";
            case 99: return "Documentary";
            case 18: return "Drama";
            case 10751: return "Family";
            case 14: return "Fantasy";
            case 36: return "History";
            case 27: return "Horror";
            case 10402: return "Music";
            case 9648: return "Mystery";
            case 10749: return "Romance";
            case 878: return "Sci-Fi";
            case 53: return "Thriller";
            case 10752: return "War";
            case 37: return "Western";
            default: return "";
        }
    }
}
