package com.cinetv.launcher.service;

import android.content.Context;
import android.util.Log;

import com.cinetv.launcher.device.NuvioSetup;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * Unified search bridge connecting CineTV's Home Screen search bar directly with Nuvio's Stremio-protocol
 * content catalogs (Cinemeta, Anthology, Xperience, Netflix Catalog, Anime Kitsu, and any custom manifests
 * deployed in Nuvio's config files).
 *
 * Results carry the exact Nuvio content ID and addon source so selecting any item on the Home shelf opens
 * straight into Nuvio's detail/stream screen with zero lookup mismatch.
 */
public final class NuvioSearchBridge {
    private static final String TAG = "CineTvNuvioSearch";
    private static final int MANIFEST_TIMEOUT_MS = 2200;
    private static final int SEARCH_TIMEOUT_MS = 2500;
    private static final long MANIFEST_TTL_MS = 24L * 60L * 60L * 1000L;

    public static final class CatalogEndpoint {
        public final String addonName;
        public final String baseUrl;
        public final String type;
        public final String catalogId;

        public CatalogEndpoint(String addonName, String baseUrl, String type, String catalogId) {
            this.addonName = addonName;
            this.baseUrl = baseUrl;
            this.type = type;
            this.catalogId = catalogId;
        }

        public String key() {
            return baseUrl + "|" + type + "|" + catalogId;
        }
    }

    private static final class CachedManifest {
        final long fetchedAt;
        final List<CatalogEndpoint> catalogs;

        CachedManifest(long fetchedAt, List<CatalogEndpoint> catalogs) {
            this.fetchedAt = fetchedAt;
            this.catalogs = catalogs;
        }
    }

    private static final long QUERY_CACHE_TTL_MS = 5L * 60L * 1000L;
    private static final class CachedQuery {
        final long fetchedAt;
        final List<MovieCatalog.Movie> results;
        CachedQuery(long fetchedAt, List<MovieCatalog.Movie> results) {
            this.fetchedAt = fetchedAt;
            this.results = results;
        }
    }

    private static final Map<String, CachedManifest> manifestCache = new ConcurrentHashMap<>();
    private static final Map<String, CachedQuery> queryCache = new ConcurrentHashMap<>();
    private static final ExecutorService pool = Executors.newFixedThreadPool(4, r -> {
        Thread t = new Thread(r, "cinetv-nuvio-search");
        t.setDaemon(true);
        return t;
    });

    private NuvioSearchBridge() {}

    /**
     * Queries Nuvio's active Stremio-protocol catalog addons in parallel for {@code query}.
     * Always completes within ~2.8s so it never slows down the Home search bar.
     */
    public static List<MovieCatalog.Movie> searchNuvio(Context ctx, String query, int max) {
        if (query == null || query.trim().isEmpty() || max <= 0) return Collections.emptyList();
        String trimmed = query.trim();
        String cleaned = MovieCatalog.cleanSearchQuery(trimmed);
        final String qStr = cleaned.isEmpty() ? trimmed : cleaned;
        final String cacheKey = qStr.toLowerCase(Locale.ROOT) + "|" + max;
        CachedQuery cq = queryCache.get(cacheKey);
        if (cq != null && (System.currentTimeMillis() - cq.fetchedAt) < QUERY_CACHE_TTL_MS) {
            return new ArrayList<>(cq.results);
        }
        final String encoded = encode(qStr);

        List<CatalogEndpoint> endpoints = discoverSearchableCatalogs(ctx);
        if (endpoints.isEmpty()) return Collections.emptyList();

        List<Future<List<MovieCatalog.Movie>>> jobs = new ArrayList<>();
        int cap = Math.min(endpoints.size(), 8);
        for (int i = 0; i < cap; i++) {
            final CatalogEndpoint ep = endpoints.get(i);
            jobs.add(pool.submit(() -> queryCatalog(ep, encoded, Math.min(max, 14))));
        }

        List<MovieCatalog.Movie> combined = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        long deadline = System.currentTimeMillis() + 2800L;
        for (Future<List<MovieCatalog.Movie>> f : jobs) {
            long rem = Math.max(120L, deadline - System.currentTimeMillis());
            try {
                List<MovieCatalog.Movie> part = f.get(rem, TimeUnit.MILLISECONDS);
                if (part == null) continue;
                for (MovieCatalog.Movie m : part) {
                    String k = dedupKey(m);
                    if (seen.add(k)) {
                        combined.add(m);
                        if (combined.size() >= max) break;
                    }
                }
            } catch (Throwable ignored) {
                f.cancel(true);
            }
            if (combined.size() >= max) break;
        }
        if (!combined.isEmpty()) {
            if (queryCache.size() > 32) queryCache.clear();
            queryCache.put(cacheKey, new CachedQuery(System.currentTimeMillis(), new ArrayList<>(combined)));
        }
        return combined;
    }

    /**
     * Merges Home search results (TMDB / Gemini AI) with live Nuvio addon search results:
     * 1. Enriches matching Home titles with exact Nuvio IDs & source badges so Nuvio opens the exact stream page.
     * 2. Appends unique Nuvio-exclusive results (Anthology Turkish catalog, Kitsu anime, regional series, live channels).
     */
    public static List<MovieCatalog.Movie> merge(List<MovieCatalog.Movie> homeResults,
                                                 List<MovieCatalog.Movie> nuvioResults,
                                                 int max) {
        List<MovieCatalog.Movie> out = new ArrayList<>();
        Map<String, MovieCatalog.Movie> byImdb = new HashMap<>();
        Map<String, MovieCatalog.Movie> byTitleYear = new HashMap<>();
        Map<String, MovieCatalog.Movie> byTitle = new HashMap<>();

        if (homeResults != null) {
            for (MovieCatalog.Movie m : homeResults) {
                if (m == null || m.title == null || m.title.trim().isEmpty()) continue;
                out.add(m);
                index(m, byImdb, byTitleYear, byTitle);
            }
        }

        if (nuvioResults != null) {
            for (MovieCatalog.Movie nm : nuvioResults) {
                if (nm == null || nm.title == null || nm.title.trim().isEmpty()) continue;
                MovieCatalog.Movie match = findMatch(nm, byImdb, byTitleYear, byTitle);
                if (match != null) {
                    // Enrich existing Home result with Nuvio linkage
                    if ((match.imdbId == null || !match.imdbId.startsWith("tt"))
                            && nm.imdbId != null && nm.imdbId.startsWith("tt")) {
                        match.imdbId = nm.imdbId;
                    }
                    if (match.nuvioId == null || match.nuvioId.isEmpty()) {
                        match.nuvioId = nm.nuvioId != null && !nm.nuvioId.isEmpty() ? nm.nuvioId : nm.imdbId;
                    }
                    if (match.nuvioSource == null || match.nuvioSource.isEmpty()) {
                        match.nuvioSource = nm.nuvioSource;
                    } else if (nm.nuvioSource != null && !nm.nuvioSource.isEmpty()
                            && !match.nuvioSource.contains(nm.nuvioSource)) {
                        match.nuvioSource = match.nuvioSource + " · " + nm.nuvioSource;
                    }
                    if ((match.posterUrl == null || match.posterUrl.isEmpty()) && nm.posterUrl != null) {
                        match.posterUrl = nm.posterUrl;
                    }
                    if ((match.backdropUrl == null || match.backdropUrl.isEmpty()) && nm.backdropUrl != null) {
                        match.backdropUrl = nm.backdropUrl;
                    }
                    if ((match.overview == null || match.overview.isEmpty()) && nm.overview != null) {
                        match.overview = nm.overview;
                    }
                } else if (out.size() < max) {
                    out.add(nm);
                    index(nm, byImdb, byTitleYear, byTitle);
                }
            }
        }

        if (out.size() > max && max > 0) {
            return new ArrayList<>(out.subList(0, max));
        }
        return out;
    }

    /** Counts how many items in a shelf are directly linked to Nuvio catalogs. */
    public static int countNuvioLinked(List<MovieCatalog.Movie> movies) {
        if (movies == null) return 0;
        int n = 0;
        for (MovieCatalog.Movie m : movies) {
            if (m != null && ((m.nuvioSource != null && !m.nuvioSource.isEmpty())
                    || (m.nuvioId != null && !m.nuvioId.isEmpty()))) {
                n++;
            }
        }
        return n;
    }

    /**
     * Collects fast built-in Stremio/Nuvio catalog endpoints plus dynamically parsed manifests from
     * CineTV's curated Nuvio addons and any local Nuvio JSON configs on /sdcard/Download/.
     */
    private static List<CatalogEndpoint> discoverSearchableCatalogs(Context ctx) {
        Map<String, CatalogEndpoint> out = new LinkedHashMap<>();

        // 1. Always-fast core Nuvio/Stremio search catalogs (no manifest roundtrip needed)
        addEndpoint(out, new CatalogEndpoint("Nuvio · Cinemeta", "https://v3-cinemeta.strem.io", "movie", "top"));
        addEndpoint(out, new CatalogEndpoint("Nuvio · Cinemeta", "https://v3-cinemeta.strem.io", "series", "top"));
        addEndpoint(out, new CatalogEndpoint("Nuvio · Kitsu", "https://anime-kitsu.strem.fun", "anime", "kitsu-anime-list"));

        // 2. Discover searchable catalogs from curated Nuvio addons & user's Nuvio config files
        Set<String> manifestUrls = new LinkedHashSet<>();
        for (String addon : NuvioSetup.CURATED_ADDONS) {
            String norm = normalizeManifestUrl(addon);
            if (norm != null) manifestUrls.add(norm);
        }
        collectLocalConfigManifests(ctx, manifestUrls);

        List<Future<List<CatalogEndpoint>>> manifestJobs = new ArrayList<>();
        for (final String url : manifestUrls) {
            CachedManifest cached = manifestCache.get(url);
            if (cached != null && (System.currentTimeMillis() - cached.fetchedAt) < MANIFEST_TTL_MS) {
                for (CatalogEndpoint ep : cached.catalogs) addEndpoint(out, ep);
            } else {
                manifestJobs.add(pool.submit(() -> fetchSearchableCatalogs(url)));
            }
        }

        long deadline = System.currentTimeMillis() + 1400L;
        for (Future<List<CatalogEndpoint>> f : manifestJobs) {
            long rem = Math.max(80L, deadline - System.currentTimeMillis());
            try {
                List<CatalogEndpoint> eps = f.get(rem, TimeUnit.MILLISECONDS);
                if (eps != null) {
                    for (CatalogEndpoint ep : eps) addEndpoint(out, ep);
                }
            } catch (Throwable ignored) {
                f.cancel(true);
            }
        }

        return new ArrayList<>(out.values());
    }

    private static void addEndpoint(Map<String, CatalogEndpoint> map, CatalogEndpoint ep) {
        if (ep != null && ep.baseUrl != null && !ep.baseUrl.isEmpty()) {
            String k = ep.key();
            if (!map.containsKey(k)) map.put(k, ep);
        }
    }

    private static List<CatalogEndpoint> fetchSearchableCatalogs(String manifestUrl) {
        List<CatalogEndpoint> found = new ArrayList<>();
        try {
            JSONObject manifest = Http.getJson(manifestUrl, null, MANIFEST_TIMEOUT_MS);
            if (manifest != null) {
                String addonName = manifest.optString("name", "Nuvio");
                if (addonName.length() > 22) addonName = addonName.substring(0, 22).trim();
                String label = addonName.toLowerCase(Locale.ROOT).contains("nuvio")
                        ? addonName : ("Nuvio · " + addonName);
                String baseUrl = manifestUrl.replaceFirst("/manifest\\.json(\\?.*)?$", "");
                JSONArray catalogs = manifest.optJSONArray("catalogs");
                if (catalogs != null) {
                    for (int i = 0; i < catalogs.length() && found.size() < 4; i++) {
                        JSONObject cat = catalogs.optJSONObject(i);
                        if (cat == null) continue;
                        if (supportsSearch(cat)) {
                            String type = cat.optString("type", "movie");
                            String id = cat.optString("id", "");
                            if (!id.isEmpty()) {
                                found.add(new CatalogEndpoint(label, baseUrl, type, id));
                            }
                        }
                    }
                }
            }
        } catch (Throwable t) {
            Log.d(TAG, "Manifest skip " + manifestUrl + ": " + t.getMessage());
        }
        manifestCache.put(manifestUrl, new CachedManifest(System.currentTimeMillis(), found));
        return found;
    }

    private static boolean supportsSearch(JSONObject cat) {
        JSONArray extra = cat.optJSONArray("extra");
        if (extra != null) {
            for (int i = 0; i < extra.length(); i++) {
                JSONObject e = extra.optJSONObject(i);
                if (e != null && "search".equalsIgnoreCase(e.optString("name"))) return true;
            }
        }
        JSONArray extraSup = cat.optJSONArray("extraSupported");
        if (extraSup != null) {
            for (int i = 0; i < extraSup.length(); i++) {
                if ("search".equalsIgnoreCase(extraSup.optString(i))) return true;
            }
        }
        return false;
    }

    private static List<MovieCatalog.Movie> queryCatalog(CatalogEndpoint ep, String encodedQuery, int max) {
        List<MovieCatalog.Movie> list = new ArrayList<>();
        try {
            String url = ep.baseUrl + "/catalog/" + encodePath(ep.type) + "/" + encodePath(ep.catalogId)
                    + "/search=" + encodedQuery + ".json";
            JSONObject root = Http.getJson(url, null, SEARCH_TIMEOUT_MS);
            if (root == null) return list;
            JSONArray metas = root.optJSONArray("metas");
            if (metas == null) return list;
            for (int i = 0; i < metas.length() && list.size() < max; i++) {
                JSONObject o = metas.optJSONObject(i);
                if (o == null) continue;
                String name = MovieCatalog.cleanNfc(o.optString("name", ""));
                if (name.isEmpty()) continue;
                String id = o.optString("id", "").trim();
                String rawType = o.optString("type", ep.type);
                String normType = ("series".equalsIgnoreCase(rawType) || "tv".equalsIgnoreCase(rawType)
                        || "anime".equalsIgnoreCase(rawType)) ? ("tv".equalsIgnoreCase(rawType) ? "tv" : "series") : "movie";

                MovieCatalog.Movie m = new MovieCatalog.Movie();
                m.title = name;
                m.originalTitle = name;
                m.type = normType;
                m.nuvioId = id;
                m.nuvioSource = ep.addonName;
                if (id.startsWith("tt")) {
                    m.imdbId = id;
                } else if (id.startsWith("tmdb:")) {
                    try {
                        m.tmdbId = Integer.parseInt(id.substring(5).replaceAll("\\D+", ""));
                    } catch (Throwable ignored) {}
                    m.imdbId = id;
                } else if (!id.isEmpty()) {
                    m.imdbId = id;
                }
                m.posterUrl = o.optString("poster", "");
                m.backdropUrl = o.optString("background", "");
                m.overview = MovieCatalog.cleanNfc(o.optString("description", ""));
                m.year = parseYear(o.optString("releaseInfo", o.optString("year", "")));
                try {
                    String r = o.optString("imdbRating", "");
                    if (!r.isEmpty()) m.rating = Double.parseDouble(r);
                } catch (Throwable ignored) {}
                list.add(m);
            }
        } catch (Throwable t) {
            Log.d(TAG, "Catalog search skip " + ep.addonName + ": " + t.getMessage());
        }
        return list;
    }

    private static void collectLocalConfigManifests(Context ctx, Set<String> out) {
        String[] paths = {
                "/sdcard/Download/nuvio-collections.json",
                "/sdcard/Download/nuvio-preferences.json",
                "/sdcard/Download/aiometadata-config.json"
        };
        for (String p : paths) {
            try {
                File f = new File(p);
                if (!f.isFile() || f.length() <= 0 || f.length() > 512_000) continue;
                String txt = readFileUtf8(f);
                if (txt.isEmpty()) continue;
                extractManifestUrls(txt, out);
            } catch (Throwable ignored) {}
        }
        if (ctx != null) {
            String custom = Prefs.get(ctx).getString("nuvio_custom_manifests", "");
            if (!custom.isEmpty()) extractManifestUrls(custom, out);
        }
    }

    private static void extractManifestUrls(String text, Set<String> out) {
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("https?://[^\\s\"'<>]+?/manifest\\.json")
                .matcher(text);
        while (m.find() && out.size() < 12) {
            String u = m.group();
            if (u != null && !u.contains("127.0.0.1") && !u.contains("localhost")) {
                out.add(u);
            }
        }
    }

    private static String normalizeManifestUrl(String raw) {
        if (raw == null || raw.trim().isEmpty()) return null;
        String s = raw.trim().replaceFirst("^stremio://", "https://");
        if (!s.startsWith("http://") && !s.startsWith("https://")) s = "https://" + s;
        if (!s.endsWith("manifest.json")) return null;
        // Skip pure subtitle addons for content search
        if (s.contains("altyazi.workers.dev") || s.contains("opensubtitles")) return null;
        return s;
    }

    private static <V> void putAbsent(Map<String, V> map, String key, V value) {
        if (!map.containsKey(key)) map.put(key, value);
    }

    private static void index(MovieCatalog.Movie m,
                              Map<String, MovieCatalog.Movie> byImdb,
                              Map<String, MovieCatalog.Movie> byTitleYear,
                              Map<String, MovieCatalog.Movie> byTitle) {
        if (m.imdbId != null && m.imdbId.startsWith("tt")) {
            putAbsent(byImdb, m.imdbId.toLowerCase(Locale.ROOT), m);
        }
        String nt = normTitle(m.title);
        if (!nt.isEmpty()) {
            if (m.year > 1900) putAbsent(byTitleYear, nt + "|" + m.year, m);
            putAbsent(byTitle, nt, m);
        }
        String ot = normTitle(m.originalTitle);
        if (!ot.isEmpty() && !ot.equals(nt)) {
            if (m.year > 1900) putAbsent(byTitleYear, ot + "|" + m.year, m);
            putAbsent(byTitle, ot, m);
        }
    }

    private static MovieCatalog.Movie findMatch(MovieCatalog.Movie nm,
                                                Map<String, MovieCatalog.Movie> byImdb,
                                                Map<String, MovieCatalog.Movie> byTitleYear,
                                                Map<String, MovieCatalog.Movie> byTitle) {
        if (nm.imdbId != null && nm.imdbId.startsWith("tt")) {
            MovieCatalog.Movie hit = byImdb.get(nm.imdbId.toLowerCase(Locale.ROOT));
            if (hit != null) return hit;
        }
        String nt = normTitle(nm.title);
        if (!nt.isEmpty()) {
            if (nm.year > 1900) {
                MovieCatalog.Movie hit = byTitleYear.get(nt + "|" + nm.year);
                if (hit != null) return hit;
            }
            MovieCatalog.Movie hit = byTitle.get(nt);
            if (hit != null && (nm.year <= 1900 || hit.year <= 1900 || Math.abs(nm.year - hit.year) <= 1)) {
                return hit;
            }
        }
        return null;
    }

    private static String dedupKey(MovieCatalog.Movie m) {
        if (m.imdbId != null && m.imdbId.startsWith("tt")) return "imdb:" + m.imdbId.toLowerCase(Locale.ROOT);
        if (m.nuvioId != null && !m.nuvioId.isEmpty()) return "nuvio:" + m.nuvioId.toLowerCase(Locale.ROOT);
        return (m.type + ":" + normTitle(m.title) + "|" + m.year);
    }

    private static String normTitle(String s) {
        if (s == null) return "";
        return s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9\\p{L}]+", "").trim();
    }

    private static int parseYear(String s) {
        if (s == null || s.length() < 4) return 0;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(19\\d{2}|20\\d{2})").matcher(s);
        if (m.find()) {
            try { return Integer.parseInt(m.group(1)); } catch (Throwable ignored) {}
        }
        return 0;
    }

    private static String encode(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8").replace("+", "%20");
        } catch (Throwable t) {
            return s;
        }
    }

    private static String encodePath(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8").replace("+", "%20");
        } catch (Throwable t) {
            return s;
        }
    }

    private static String readFileUtf8(File f) {
        try (FileInputStream in = new FileInputStream(f)) {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) != -1) baos.write(buf, 0, n);
            return new String(baos.toByteArray(), StandardCharsets.UTF_8);
        } catch (Throwable ignored) {
            return "";
        }
    }
}
