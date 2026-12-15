package com.cinetv.launcher.service;

import android.content.Context;

import com.cinetv.launcher.service.MovieCatalog.Movie;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Persistent anti-repetition ledger for CineTV's Home Showcase ("Vitrin") and Screensaver.
 *
 * Tracks up to 360 shown titles across a 14-day rolling window by TMDB ID, IMDb ID, and normalized
 * title+year. Every showcase source (Gemini AI curation, TMDB category discovery, Cinemeta lists,
 * and shelf backfill) filters through this ledger so films do not repeat across refreshes, reboots,
 * or periodic rotations.
 */
public final class ShowcaseHistory {

    private static final String PREF_KEY = "showcase_history_v2";
    private static final String PREF_MOMENTS_KEY = "showcase_moments_v1";
    private static final int MAX_ENTRIES = 360;
    private static final long WINDOW_MS = 14L * 24L * 60L * 60L * 1000L; // 14 days

    private static final Object LOCK = new Object();
    private static List<Entry> cached;

    private static final class Entry {
        final String key;
        final String tmdbKey;
        final String imdbKey;
        final String title;
        final long shownAt;

        Entry(String key, String tmdbKey, String imdbKey, String title, long shownAt) {
            this.key = key;
            this.tmdbKey = tmdbKey;
            this.imdbKey = imdbKey;
            this.title = title;
            this.shownAt = shownAt;
        }
    }

    private ShowcaseHistory() {}

    public static String normalizeKey(Movie m) {
        if (m == null) return "";
        String t = (m.originalTitle != null && !m.originalTitle.trim().isEmpty()) ? m.originalTitle : m.title;
        if (t == null) t = "";
        t = t.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", " ").trim();
        return t + "|" + (m.year > 1900 ? m.year : 0);
    }

    private static String tmdbKey(Movie m) {
        return (m != null && m.tmdbId > 0) ? ("tmdb:" + m.tmdbId) : "";
    }

    private static String imdbKey(Movie m) {
        return (m != null && m.imdbId != null && !m.imdbId.trim().isEmpty()) ? ("imdb:" + m.imdbId.trim().toLowerCase(Locale.ROOT)) : "";
    }

    private static List<Entry> loadLocked(Context ctx) {
        if (cached != null) return cached;
        List<Entry> list = new ArrayList<>();
        if (ctx != null) {
            try {
                String raw = Prefs.get(ctx).getString(PREF_KEY, "");
                if (!raw.isEmpty()) {
                    long cutoff = System.currentTimeMillis() - WINDOW_MS;
                    JSONArray arr = new JSONArray(raw);
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject o = arr.optJSONObject(i);
                        if (o == null) continue;
                        long at = o.optLong("at", 0L);
                        if (at > 0 && at < cutoff) continue;
                        list.add(new Entry(
                                o.optString("k", ""),
                                o.optString("t", ""),
                                o.optString("i", ""),
                                o.optString("n", ""),
                                at));
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        cached = list;
        return list;
    }

    private static void saveLocked(Context ctx, List<Entry> list) {
        if (ctx == null) return;
        try {
            JSONArray arr = new JSONArray();
            for (Entry e : list) {
                JSONObject o = new JSONObject();
                o.put("k", e.key);
                if (!e.tmdbKey.isEmpty()) o.put("t", e.tmdbKey);
                if (!e.imdbKey.isEmpty()) o.put("i", e.imdbKey);
                if (!e.title.isEmpty()) o.put("n", e.title);
                o.put("at", e.shownAt);
                arr.put(o);
            }
            Prefs.get(ctx).edit().putString(PREF_KEY, arr.toString()).apply();
        } catch (Throwable ignored) {
        }
    }

    /** Records a displayed showcase list so these titles stay out of upcoming refreshes. */
    public static void record(Context ctx, List<Movie> movies) {
        if (ctx == null || movies == null || movies.isEmpty()) return;
        long now = System.currentTimeMillis();
        synchronized (LOCK) {
            List<Entry> list = loadLocked(ctx);
            long cutoff = now - WINDOW_MS;
            List<Entry> pruned = new ArrayList<>(list.size() + movies.size());
            Set<String> newKeys = new HashSet<>();
            for (Movie m : movies) {
                if (m == null) continue;
                String k = normalizeKey(m);
                String tk = tmdbKey(m);
                String ik = imdbKey(m);
                if (!k.isEmpty()) newKeys.add(k);
                if (!tk.isEmpty()) newKeys.add(tk);
                if (!ik.isEmpty()) newKeys.add(ik);
            }
            for (Entry e : list) {
                if (e.shownAt > 0 && e.shownAt < cutoff) continue;
                if ((!e.key.isEmpty() && newKeys.contains(e.key))
                        || (!e.tmdbKey.isEmpty() && newKeys.contains(e.tmdbKey))
                        || (!e.imdbKey.isEmpty() && newKeys.contains(e.imdbKey))) {
                    continue; // will re-append with latest timestamp at the end
                }
                pruned.add(e);
            }
            for (Movie m : movies) {
                if (m == null) continue;
                String title = (m.originalTitle != null && !m.originalTitle.trim().isEmpty())
                        ? m.originalTitle.trim() : (m.title != null ? m.title.trim() : "");
                if (title.isEmpty()) continue;
                pruned.add(new Entry(normalizeKey(m), tmdbKey(m), imdbKey(m), title, now));
            }
            while (pruned.size() > MAX_ENTRIES) {
                pruned.remove(0);
            }
            cached = pruned;
            saveLocked(ctx, pruned);
        }
    }

    /** Returns true if this movie was already featured in the showcase within the rolling window. */
    public static boolean wasRecentlyShown(Context ctx, Movie m) {
        if (ctx == null || m == null) return false;
        String k = normalizeKey(m);
        String tk = tmdbKey(m);
        String ik = imdbKey(m);
        synchronized (LOCK) {
            long cutoff = System.currentTimeMillis() - WINDOW_MS;
            for (Entry e : loadLocked(ctx)) {
                if (e.shownAt > 0 && e.shownAt < cutoff) continue;
                if ((!k.isEmpty() && k.equals(e.key))
                        || (!tk.isEmpty() && tk.equals(e.tmdbKey))
                        || (!ik.isEmpty() && ik.equals(e.imdbKey))) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Filters candidates so completely unseen titles always come first, deduplicating within the list.
     * Only if unseen candidates cannot fill {@code desiredCount} does it backfill with the OLDEST-seen
     * items (never back-to-back repeats from the last few refreshes).
     */
    public static List<Movie> filterFresh(Context ctx, List<Movie> candidates, int desiredCount) {
        if (candidates == null || candidates.isEmpty()) return new ArrayList<>();
        Map<String, Long> seenAt = new HashMap<>();
        synchronized (LOCK) {
            long cutoff = System.currentTimeMillis() - WINDOW_MS;
            for (Entry e : loadLocked(ctx)) {
                if (e.shownAt > 0 && e.shownAt < cutoff) continue;
                if (!e.key.isEmpty()) seenAt.put(e.key, e.shownAt);
                if (!e.tmdbKey.isEmpty()) seenAt.put(e.tmdbKey, e.shownAt);
                if (!e.imdbKey.isEmpty()) seenAt.put(e.imdbKey, e.shownAt);
            }
        }
        List<Movie> fresh = new ArrayList<>();
        List<Movie> aged = new ArrayList<>();
        Map<Movie, Long> agedTimestamp = new HashMap<>();
        Set<String> localKeys = new HashSet<>();

        for (Movie m : candidates) {
            if (m == null) continue;
            String k = normalizeKey(m);
            String tk = tmdbKey(m);
            String ik = imdbKey(m);
            if ((!k.isEmpty() && !localKeys.add(k))
                    || (!tk.isEmpty() && !localKeys.add(tk))
                    || (!ik.isEmpty() && !localKeys.add(ik))) {
                continue;
            }
            Long last = seenAt.get(k);
            if (last == null && !tk.isEmpty()) last = seenAt.get(tk);
            if (last == null && !ik.isEmpty()) last = seenAt.get(ik);
            if (last == null) {
                fresh.add(m);
            } else {
                aged.add(m);
                agedTimestamp.put(m, last);
            }
        }

        List<Movie> out = new ArrayList<>(Math.max(desiredCount, fresh.size()));
        out.addAll(fresh);
        if (out.size() < desiredCount && !aged.isEmpty()) {
            // Backfill oldest-shown first so nothing shown recently reappears prematurely
            Collections.sort(aged, (a, b) -> {
                Long ta = agedTimestamp.get(a);
                Long tb = agedTimestamp.get(b);
                return Long.compare(ta != null ? ta : 0L, tb != null ? tb : 0L);
            });
            for (Movie m : aged) {
                if (out.size() >= desiredCount) break;
                out.add(m);
            }
        }
        if (desiredCount > 0 && out.size() > desiredCount) {
            return new ArrayList<>(out.subList(0, desiredCount));
        }
        return out;
    }

    /** Returns up to {@code limit} most recently shown titles formatted for Gemini exclusion prompts. */
    public static String recentTitlesForPrompt(Context ctx, int limit) {
        if (ctx == null || limit <= 0) return "";
        synchronized (LOCK) {
            List<Entry> list = loadLocked(ctx);
            if (list.isEmpty()) return "";
            StringBuilder sb = new StringBuilder();
            int start = Math.max(0, list.size() - limit);
            int count = 0;
            for (int i = list.size() - 1; i >= start; i--) {
                String n = list.get(i).title;
                if (n == null || n.isEmpty()) continue;
                if (count > 0) sb.append(", ");
                sb.append(n);
                count++;
                if (sb.length() >= 3200) break;
            }
            return sb.toString();
        }
    }

    /** Rotates screensaver moments so recently displayed stills are placed at the back of the deck. */
    public static List<CinemaMoments.Moment> orderFreshMoments(Context ctx, List<CinemaMoments.Moment> moments) {
        if (ctx == null || moments == null || moments.size() <= 1) return moments;
        Set<String> recent = new HashSet<>();
        try {
            String raw = Prefs.get(ctx).getString(PREF_MOMENTS_KEY, "");
            if (!raw.isEmpty()) {
                for (String id : raw.split(",")) {
                    if (!id.trim().isEmpty()) recent.add(id.trim());
                }
            }
        } catch (Throwable ignored) {}

        List<CinemaMoments.Moment> fresh = new ArrayList<>();
        List<CinemaMoments.Moment> seen = new ArrayList<>();
        for (CinemaMoments.Moment m : moments) {
            if (m != null && m.imdbId != null && recent.contains(m.imdbId)) seen.add(m);
            else if (m != null) fresh.add(m);
        }
        Collections.shuffle(fresh);
        Collections.shuffle(seen);
        List<CinemaMoments.Moment> ordered = new ArrayList<>(moments.size());
        ordered.addAll(fresh);
        ordered.addAll(seen);

        // Remember the next batch we're about to show so the following screensaver wakes up fresh
        try {
            List<String> updated = new ArrayList<>();
            int recordN = Math.min(18, ordered.size());
            for (int i = 0; i < recordN; i++) {
                String id = ordered.get(i).imdbId;
                if (id != null && !id.isEmpty()) updated.add(id);
            }
            for (String old : recent) {
                if (updated.size() >= 36) break;
                if (!updated.contains(old)) updated.add(old);
            }
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < updated.size(); i++) {
                if (i > 0) sb.append(',');
                sb.append(updated.get(i));
            }
            Prefs.get(ctx).edit().putString(PREF_MOMENTS_KEY, sb.toString()).apply();
        } catch (Throwable ignored) {}

        return ordered;
    }
}
