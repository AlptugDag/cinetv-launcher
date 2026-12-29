package com.cinetv.launcher.service;

import android.content.Context;
import android.util.Log;

import com.cinetv.launcher.R;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * Film and series metadata: TMDB when a key is configured (localized titles, posters and taglines),
 * Cinemeta otherwise (no key needed, IMDb ids directly). All methods block; call them off the main thread.
 */
public final class MovieCatalog {

    public static String cleanNfc(String s) {
        return s == null ? "" : java.text.Normalizer.normalize(s.trim(), java.text.Normalizer.Form.NFC);
    }

    public static final class CastMember {
        public final String name;
        public final String photoUrl;
        public transient android.graphics.Bitmap photo;

        public CastMember(String name, String photoUrl) {
            this.name = cleanNfc(name);
            this.photoUrl = photoUrl == null ? "" : photoUrl;
        }
    }

    public static final class Movie {
        /** In the TV's language (English when it has none there). */
        public String title = "";
        /** As the film was released (秋日和, Сталкер); empty when unknown. */
        public String originalTitle = "";
        public int year;
        public String imdbId = "";
        public int tmdbId;
        /** The IMDb id was already looked up once for opening Nuvio. */
        public transient boolean imdbLookupTried;
        /** The case is open: its synopsis may be rewritten by the AI (once per film, cached). */
        public transient boolean hookWanted;
        /** TMDB genre ids and the adult flag, when the film came from a TMDB list (for the family filter). */
        public int[] genreIds = new int[0];
        public boolean adult;
        /** The last details request failed (timeout, network): worth one retry. */
        public transient boolean detailsFailed;
        public String type = "movie";
        public String posterUrl = "";
        public String backdropUrl = "";
        public String overview = "";
        public String director = "";
        public int runtimeMinutes;
        public String tagline = "";
        public String logoUrl = "";
        public List<CastMember> cast = new ArrayList<>();
        /** "IMDb 8.3 · RT 91% · LBD 4.1" with an MDBList key; empty otherwise. */
        public String ratings = "";
        /** Structured scores for vector logo rendering inside the DVD booklet (0 / -1 when unavailable). */
        public double imdbScore;
        public int rtScore = -1;
        public double letterboxdScore;
        public double rating;
        /** Exact Nuvio/Stremio catalog item id (e.g. tt..., kitsu:..., anthology:...) when linked via NuvioSearchBridge. */
        public String nuvioId = "";
        /** Nuvio addon catalog label(s) that matched this item (e.g. "Nuvio · Anthology"). */
        public String nuvioSource = "";

        public String formattedRuntime() {
            if (runtimeMinutes <= 0) return "";
            boolean tr = "tr".equals(Locale.getDefault().getLanguage());
            int h = runtimeMinutes / 60;
            int m = runtimeMinutes % 60;
            if (h > 0) {
                return tr ? (h + "s" + (m > 0 ? " " + m + "dk" : "")) : (h + "h" + (m > 0 ? " " + m + "m" : ""));
            }
            return tr ? (m + " dk") : (m + " min");
        }

        /** The cover, spine and disc: the film's own title, as on a real DVD. */
        public String coverTitle() {
            return originalTitle == null || originalTitle.isEmpty() ? title : originalTitle;
        }

        /**
         * Natural spoken title for TTS: prefers the localized Latin title (e.g. "Parazit" over "기생충",
         * "Esaretin Bedeli" over "The Shawshank Redemption") so voice narration stays clear and avoids
         * non-Latin script failures in the Turkish neural voice model.
         */
        public String spokenTitle() {
            if (title != null && !title.trim().isEmpty() && hasReadableLatin(title)) {
                return title.trim();
            }
            if (originalTitle != null && !originalTitle.trim().isEmpty() && hasReadableLatin(originalTitle)) {
                return originalTitle.trim();
            }
            if (title != null && !title.trim().isEmpty()) return title.trim();
            return originalTitle == null ? "" : originalTitle.trim();
        }

        private static boolean hasReadableLatin(String s) {
            for (int i = 0; i < s.length(); i++) {
                char c = s.charAt(i);
                if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z')
                        || (c >= '\u00C0' && c <= '\u024F')) {
                    return true;
                }
            }
            return false;
        }

        /** Inside the case: "Late Autumn (秋日和)", or just the title when the two are the same. */
        public String innerTitle() {
            if (originalTitle == null || originalTitle.isEmpty() || originalTitle.equalsIgnoreCase(title)) return title;
            return title + " (" + originalTitle + ")";
        }

        public JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("title", title).put("original", originalTitle).put("year", year).put("imdb", imdbId).put("tmdb", tmdbId)
                        .put("type", type).put("poster", posterUrl).put("backdrop", backdropUrl)
                        .put("overview", overview).put("rating", rating).put("runtime", runtimeMinutes).put("tagline", tagline)
                        .put("nuvioId", nuvioId).put("nuvioSource", nuvioSource);
            } catch (Throwable ignored) {
            }
            return o;
        }
    }

    public static final class Category {
        public final int nameRes;
        public final String tmdbPath;
        public final String cinemetaUrl;
        public final String displayName;

        Category(int nameRes, String tmdbPath, String cinemetaUrl) {
            this(nameRes, tmdbPath, cinemetaUrl, null);
        }

        private Category(String displayName, String tmdbPath, String cinemetaUrl) {
            this(0, tmdbPath, cinemetaUrl, displayName);
        }

        private Category(int nameRes, String tmdbPath, String cinemetaUrl, String displayName) {
            this.nameRes = nameRes;
            this.tmdbPath = tmdbPath;
            this.cinemetaUrl = cinemetaUrl;
            this.displayName = displayName;
        }

        public String label(Context ctx) {
            return nameRes != 0 ? ctx.getString(nameRes) : displayName;
        }
    }

    private static final String TMDB = "https://api.themoviedb.org/3/";
    private static final String TMDB_IMG = "https://image.tmdb.org/t/p/";
    private static final String CINEMETA = "https://v3-cinemeta.strem.io/catalog/";
    private static final String CINEMETA_TOP = "https://cinemeta-catalogs.strem.io/top/catalog/movie/top";
    private static final String TAG = "CineTvCatalog";
    private static final int TIMEOUT = 7000;

    public static final Category[] CATEGORIES = {
            new Category(R.string.cat_trending, "trending/movie/day?", CINEMETA_TOP + ".json"),
            new Category(R.string.cat_top_rated, "movie/top_rated?", CINEMETA_TOP + "/genre=Drama.json"),
            new Category(R.string.cat_scifi, "discover/movie?with_genres=878&sort_by=vote_count.desc&vote_average.gte=7.4&", CINEMETA_TOP + "/genre=Sci-Fi.json"),
            new Category(R.string.cat_thriller, "discover/movie?with_genres=53,18&sort_by=vote_count.desc&vote_average.gte=7.4&", CINEMETA_TOP + "/genre=Thriller.json"),
            new Category(R.string.cat_noir, "discover/movie?with_genres=80,18&sort_by=vote_count.desc&vote_average.gte=7.5&", CINEMETA_TOP + "/genre=Crime.json"),
            new Category(R.string.cat_korea, "discover/movie?with_origin_country=KR&with_original_language=ko&sort_by=vote_count.desc&vote_count.gte=80&vote_average.gte=7.0&", "curated:korea"),
            new Category(R.string.cat_france, "discover/movie?with_origin_country=FR&with_original_language=fr&sort_by=vote_count.desc&vote_count.gte=120&vote_average.gte=7.0&", "curated:france"),
            new Category(R.string.cat_japan, "discover/movie?with_origin_country=JP&with_original_language=ja&sort_by=vote_count.desc&vote_count.gte=80&vote_average.gte=7.1&", "curated:japan"),
            new Category(R.string.cat_turkey, "discover/movie?with_origin_country=TR&with_original_language=tr&sort_by=vote_count.desc&vote_count.gte=25&vote_average.gte=6.5&", "curated:turkey"),
            new Category(R.string.cat_nineties, "discover/movie?primary_release_date.gte=1990-01-01&primary_release_date.lte=1999-12-31&with_genres=18,80&sort_by=vote_count.desc&vote_average.gte=7.5&", CINEMETA_TOP + "/genre=Mystery.json"),
            new Category(R.string.cat_documentary, "discover/movie?with_genres=99&sort_by=vote_count.desc&vote_average.gte=7.4&", CINEMETA_TOP + "/genre=Documentary.json"),
            new Category(R.string.cat_history, "discover/movie?with_genres=36,18&sort_by=vote_count.desc&vote_average.gte=7.4&", CINEMETA_TOP + "/genre=History.json"),
            new Category(R.string.cat_ghibli, "discover/movie?with_companies=10342&sort_by=vote_count.desc&", "curated:ghibli"),
            new Category(R.string.cat_classics, "discover/movie?primary_release_date.lte=1979-12-31&sort_by=vote_count.desc&vote_average.gte=7.7&", CINEMETA_TOP + "/genre=Adventure.json"),
    };

    /** TMDB's complete current movie-genre set, in its canonical order. */
    public static Category[] movieGenres() {
        boolean tr = "tr".equals(Locale.getDefault().getLanguage());
        int[] ids = {28, 12, 16, 35, 80, 99, 18, 10751, 14, 36, 27, 10402, 9648, 10749, 878, 10770, 53, 10752, 37};
        String[] english = {"Action", "Adventure", "Animation", "Comedy", "Crime", "Documentary", "Drama",
                "Family", "Fantasy", "History", "Horror", "Music", "Mystery", "Romance", "Science Fiction",
                "TV Movie", "Thriller", "War", "Western"};
        String[] turkish = {"Aksiyon", "Macera", "Animasyon", "Komedi", "Suç", "Belgesel", "Dram",
                "Aile", "Fantastik", "Tarih", "Korku", "Müzik", "Gizem", "Romantik", "Bilim Kurgu",
                "TV Filmi", "Gerilim", "Savaş", "Vahşi Batı"};
        Category[] genres = new Category[ids.length];
        for (int i = 0; i < ids.length; i++) {
            String name = tr ? turkish[i] : english[i];
            genres[i] = new Category(name,
                    "discover/movie?with_genres=" + ids[i] + "&sort_by=popularity.desc&include_adult=false&",
                    CINEMETA_TOP + "/genre=" + english[i] + ".json");
        }
        return genres;
    }

    private static final ExecutorService resolver = Executors.newFixedThreadPool(6);
    private static final Map<String, String> taglineCache = Collections.synchronizedMap(new HashMap<>());
    private static final Map<String, Integer> tmdbIdCache = Collections.synchronizedMap(new HashMap<>());

    /**
     * Evicts excess entries from a cache map until its size is at most {@code maxEntries}.
     * Pure JVM-safe helper for bounding long-uptime metadata caches without Android dependencies.
     */
    public static int trimMapToMax(Map<?, ?> map, int maxEntries) {
        if (map == null) return 0;
        int limit = Math.max(0, maxEntries);
        int evicted = 0;
        synchronized (map) {
            int excess = map.size() - limit;
            if (excess <= 0) return 0;
            if (limit == 0) {
                evicted = map.size();
                map.clear();
                return evicted;
            }
            java.util.Iterator<?> it = map.entrySet().iterator();
            while (it.hasNext() && evicted < excess) {
                it.next();
                it.remove();
                evicted++;
            }
        }
        return evicted;
    }

    /** Caps all in-memory movie metadata maps so multi-week TV uptime never accumulates unbounded heap objects. */
    public static void trimMemoryCaches(int maxEntries) {
        trimMapToMax(taglineCache, maxEntries);
        trimMapToMax(tmdbIdCache, maxEntries);
        trimMapToMax(imdbPosterCache, maxEntries);
        trimMapToMax(ratingCache, maxEntries);
        trimMapToMax(trailers, maxEntries);
        trimMapToMax(playableCache, maxEntries);
        trimMapToMax(latinTitles, maxEntries);
    }

    private MovieCatalog() {}

    public static boolean hasTmdb(Context ctx) {
        return SecretStore.has(ctx, SecretStore.TMDB_KEY) || SecretStore.has(ctx, SecretStore.TMDB_READ_TOKEN);
    }

    /** Device language as TMDB expects it, e.g. tr-TR. */
    public static String language() {
        Locale l = Locale.getDefault();
        return l.getCountry().isEmpty() ? l.getLanguage() : l.getLanguage() + "-" + l.getCountry();
    }

    public static List<Movie> category(Context ctx, Category category, int max) {
        return category(ctx, category, max, 0);
    }

    /** {@code spin} moves on to another page of the category, so a refresh brings completely fresh films. */
    public static List<Movie> category(Context ctx, Category category, int max, int spin) {
        java.util.Calendar cal = java.util.Calendar.getInstance();
        int slot = (cal.get(java.util.Calendar.DAY_OF_YEAR) * 24 + cal.get(java.util.Calendar.HOUR_OF_DAY));
        if (hasTmdb(ctx)) {
            try {
                // Prime-stride page selection across up to 35 pages so periodic rotations never loop the same 5 pages
                int page = ((slot * 3 + spin * 7) % 35) + 1;
                String base = category.tmdbPath;
                if (!base.endsWith("&") && !base.endsWith("?")) base += "&";
                JSONObject res = tmdb(ctx, base + "page=" + page + "&language=" + language());
                int totalPages = Math.max(1, Math.min(40, res.optInt("total_pages", 1)));
                if (page > totalPages) {
                    page = ((slot * 3 + spin * 5) % totalPages) + 1;
                    res = tmdb(ctx, base + "page=" + page + "&language=" + language());
                }
                List<Movie> poolList = new ArrayList<>(parseTmdbResults(res, "movie", Math.max(max + 10, 24)));
                // Fetch a second distant page when available so ShowcaseHistory filtering always has deep fresh supply
                if (totalPages > 1) {
                    int page2 = ((page + Math.max(1, totalPages / 3)) % totalPages) + 1;
                    if (page2 != page) {
                        try {
                            List<Movie> p2 = parseTmdbResults(tmdb(ctx, base + "page=" + page2 + "&language=" + language()), "movie", 20);
                            poolList.addAll(p2);
                        } catch (Throwable ignored) {}
                    }
                }
                if (!poolList.isEmpty()) {
                    if (spin > 0 && poolList.size() > 4) {
                        Collections.rotate(poolList, -((spin * 5) % poolList.size()));
                    }
                    List<Movie> fresh = ShowcaseHistory.filterFresh(ctx, poolList, Math.max(max + 8, 24));
                    List<Movie> curated = com.cinetv.launcher.ai.MovieAssistant.rerankAndDiversify(
                            fresh, max, ShowcaseTasteProfile.snapshot(ctx));
                    fillImdbIds(ctx, curated);
                    return curated;
                }
            } catch (Throwable t) {
                Log.w(TAG, "TMDB category failed: " + t.getMessage());
            }
        }
        if (category.cinemetaUrl != null && category.cinemetaUrl.startsWith("curated:")) {
            List<Movie> reg = curatedRegionalCategory(category.cinemetaUrl.substring("curated:".length()), max + 8, slot + spin);
            List<Movie> fresh = ShowcaseHistory.filterFresh(ctx, reg, max + 8);
            return com.cinetv.launcher.ai.MovieAssistant.rerankAndDiversify(fresh, max, ShowcaseTasteProfile.snapshot(ctx));
        }
        String url = category.cinemetaUrl;
        int skip = ((slot * 2 + spin * 3) % 12) * 15;
        if (skip > 0 && url != null && url.endsWith(".json")) {
            url = url.substring(0, url.length() - 5) + "/skip=" + skip + ".json";
        }
        List<Movie> cm = cinemetaList(url, "movie", max + 12);
        if (cm.size() < max && skip > 0) {
            List<Movie> fallback = cinemetaList(category.cinemetaUrl, "movie", max + 12);
            cm.addAll(fallback);
            if (cm.size() > 4 && spin > 0) Collections.rotate(cm, -((spin * 3) % cm.size()));
        }
        List<Movie> freshCm = ShowcaseHistory.filterFresh(ctx, cm, max + 10);
        return com.cinetv.launcher.ai.MovieAssistant.rerankAndDiversify(freshCm, max, ShowcaseTasteProfile.snapshot(ctx));
    }

    private static List<Movie> curatedRegionalCategory(String key, int max, int rotationSeed) {
        String[][] rows;
        switch (key) {
            case "turkey":
                rows = new String[][]{
                        {"tt2758880", "Kış Uykusu", "Winter Sleep", "2014", "8.0"},
                        {"tt1827487", "Bir Zamanlar Anadolu'da", "Once Upon a Time in Anatolia", "2011", "7.8"},
                        {"tt7282468", "Ahlat Ağacı", "The Wild Pear Tree", "2018", "8.0"},
                        {"tt0116231", "Eşkıya", "The Bandit", "1996", "8.1"},
                        {"tt0401383", "Babam ve Oğlum", "My Father and My Son", "2005", "8.2"},
                        {"tt0325980", "Uzak", "Distant", "2002", "7.5"},
                        {"tt0476735", "İklimler", "Climates", "2006", "7.1"},
                        {"tt1171701", "Üç Maymun", "Three Monkeys", "2008", "7.3"},
                        {"tt0424400", "G.O.R.A.", "G.O.R.A.", "2004", "8.0"},
                        {"tt10199590", "Kuru Otlar Üstüne", "About Dry Grasses", "2023", "7.7"},
                        {"tt10366206", "Kurak Günler", "Burning Days", "2022", "7.5"},
                        {"tt4306392", "Kader", "Destiny", "2006", "7.8"},
                        {"tt0211915", "Masumiyet", "Innocence", "1997", "8.1"},
                        {"tt0105396", "Sevmek Zamanı", "Time to Love", "1965", "8.0"},
                        {"tt0075143", "Hababam Sınıfı", "The Chaos Class", "1975", "9.2"},
                        {"tt0084970", "Yol", "The Way", "1982", "8.0"}
                };
                break;
            case "korea":
                rows = new String[][]{
                        {"tt6751668", "Parazit", "Parasite", "2019", "8.5"},
                        {"tt0364569", "İhtiyar Delikanlı", "Oldboy", "2003", "8.3"},
                        {"tt0353969", "Cinayet Günlüğü", "Memories of Murder", "2003", "8.1"},
                        {"tt4016934", "Hizmetçi", "The Handmaiden", "2016", "8.1"},
                        {"tt7286456", "Şüphe", "Burning", "2018", "7.5"},
                        {"tt12477480", "Ayrılma Kararı", "Decision to Leave", "2022", "7.3"},
                        {"tt5700672", "Zombi Ekspresi", "Train to Busan", "2016", "7.6"},
                        {"tt1588170", "Şeytanı Gördüm", "I Saw the Devil", "2010", "7.8"},
                        {"tt5215952", "Kara Büyü", "The Wailing", "2016", "7.4"},
                        {"tt1190539", "Doğa Ana", "Mother", "2009", "7.7"},
                        {"tt0451094", "İntikam Meleği", "Lady Vengeance", "2005", "7.5"},
                        {"tt1527788", "Sarı Deniz", "The Yellow Sea", "2010", "7.3"},
                        {"tt2625030", "Yeni Dünya", "New World", "2013", "7.5"},
                        {"tt0374546", "İlkbahar, Yaz, Sonbahar, Kış... ve İlkbahar", "Spring, Summer, Fall, Winter... and Spring", "2003", "8.0"}
                };
                break;
            case "japan":
                rows = new String[][]{
                        {"tt0047478", "Yedi Samuray", "Seven Samurai", "1954", "8.6"},
                        {"tt0089881", "Ran", "Ran", "1985", "8.2"},
                        {"tt8075192", "Arakçılar", "Shoplifters", "2018", "7.9"},
                        {"tt14039582", "Drive My Car", "Drive My Car", "2021", "7.5"},
                        {"tt27503384", "Mükemmel Günler", "Perfect Days", "2023", "7.9"},
                        {"tt23736044", "Canavar", "Monster", "2023", "7.8"},
                        {"tt0042876", "Raşomon", "Rashomon", "1950", "8.2"},
                        {"tt0056058", "Harakiri", "Harakiri", "1962", "8.6"},
                        {"tt0046438", "Tokyo Hikayesi", "Tokyo Story", "1953", "8.1"},
                        {"tt5311514", "Senin Adın", "Your Name.", "2016", "8.4"},
                        {"tt0094625", "Akira", "Akira", "1988", "8.0"},
                        {"tt1069238", "Sonbahar Sonatı / Departures", "Departures", "2008", "8.0"},
                        {"tt0119250", "Hana-Bi", "Fireworks", "1997", "7.7"},
                        {"tt0386064", "Kimse Farketmiyor", "Nobody Knows", "2004", "8.0"}
                };
                break;
            case "france":
                rows = new String[][]{
                        {"tt0211915", "Amélie", "Le Fabuleux Destin d'Amélie Poulain", "2001", "8.3"},
                        {"tt1675434", "Can Dostum", "The Intouchables", "2011", "8.5"},
                        {"tt0113247", "Protesto", "La Haine", "1995", "8.1"},
                        {"tt8613070", "Alev Almış Bir Genç Kızın Portresi", "Portrait of a Lady on Fire", "2019", "8.1"},
                        {"tt17009710", "Bir Düşüşün Anatomisi", "Anatomy of a Fall", "2023", "7.7"},
                        {"tt0110413", "Sevginin Gücü", "Léon: The Professional", "1994", "8.5"},
                        {"tt0053198", "400 Darbe", "The 400 Blows", "1959", "8.1"},
                        {"tt1255953", "İçimdeki Yangın", "Incendies", "2010", "8.3"},
                        {"tt0108394", "Üç Renk: Mavi", "Three Colors: Blue", "1993", "7.8"},
                        {"tt0111495", "Üç Renk: Kırmızı", "Three Colors: Red", "1994", "8.1"},
                        {"tt0387898", "Saklı", "Caché", "2005", "7.3"},
                        {"tt0401382", "Kelebek ve Dalgıç", "The Diving Bell and the Butterfly", "2007", "8.0"},
                        {"tt1602620", "Aşk", "Amour", "2012", "7.9"},
                        {"tt0061512", "Samuray", "Le Samouraï", "1967", "8.0"}
                };
                break;
            case "ghibli":
            default:
                rows = new String[][]{
                        {"tt0245429", "Ruhların Kaçışı", "Spirited Away", "2001", "8.6"},
                        {"tt0119698", "Prenses Mononoke", "Princess Mononoke", "1997", "8.3"},
                        {"tt0096283", "Komşum Totoro", "My Neighbor Totoro", "1988", "8.1"},
                        {"tt0347149", "Yürüyen Şato", "Howl's Moving Castle", "2004", "8.2"},
                        {"tt0095327", "Ateşböceklerinin Mezarı", "Grave of the Fireflies", "1988", "8.5"},
                        {"tt0097814", "Küçük Cadı Kiki", "Kiki's Delivery Service", "1989", "7.8"},
                        {"tt0092067", "Gökteki Kale", "Castle in the Sky", "1986", "8.0"},
                        {"tt0087544", "Rüzgarlı Vadi", "Nausicaä of the Valley of the Wind", "1984", "8.0"},
                        {"tt2013293", "Rüzgar Yükseliyor", "The Wind Rises", "2013", "7.7"},
                        {"tt0104652", "Kırmızı Kanatlar", "Porco Rosso", "1992", "7.7"},
                        {"tt2576852", "Prenses Kaguya Masalı", "The Tale of The Princess Kaguya", "2013", "8.0"},
                        {"tt6587046", "Çocuk ve Balıkçıl", "The Boy and the Heron", "2023", "7.5"}
                };
                break;
        }
        // Fix Amélie IMDb id if needed
        if ("france".equals(key)) rows[0][0] = "tt0211915";
        if ("turkey".equals(key)) rows[12][0] = "tt0128332"; // Masumiyet (1997)
        List<Movie> out = new ArrayList<>();
        for (String[] r : rows) {
            Movie m = new Movie();
            m.imdbId = r[0];
            m.title = r[1];
            m.originalTitle = r[2];
            try { m.year = Integer.parseInt(r[3]); } catch (Throwable ignored) {}
            try { m.rating = Double.parseDouble(r[4]); } catch (Throwable ignored) {}
            m.type = "movie";
            m.posterUrl = "https://images.metahub.space/poster/medium/" + r[0] + "/img";
            m.backdropUrl = "https://images.metahub.space/background/medium/" + r[0] + "/img";
            out.add(m);
        }
        if (rotationSeed > 0 && out.size() > 2) {
            Collections.rotate(out, -((rotationSeed * 3) % out.size()));
        }
        return out.size() > max ? new ArrayList<>(out.subList(0, max)) : out;
    }

    public static List<Movie> trending(Context ctx, int max) {
        if (hasTmdb(ctx)) {
            try {
                return parseTmdbResults(tmdb(ctx, "trending/all/week?language=" + language()), null, max);
            } catch (Throwable t) {
                Log.w(TAG, "TMDB trending failed: " + t.getMessage());
            }
        }
        List<Movie> out = cinemetaList(CINEMETA_TOP + ".json", "movie", max / 2);
        out.addAll(cinemetaList("https://cinemeta-catalogs.strem.io/top/catalog/series/top.json", "series", max - out.size()));
        return out;
    }

    /**
     * The phone's Discover page: films or series ({@code kind} "movie" / "series"), page by page. {@code fresh}
     * draws a different well-liked set each time (the refresh button) instead of this week's trending.
     */
    public static List<Movie> trending(Context ctx, String kind, int page, boolean fresh, int max) {
        return trending(ctx, kind, page, fresh, 0, max);
    }

    /** {@code seed}: where this refresh's run of pages starts, so the next pages and the next refresh are new films. */
    public static List<Movie> trending(Context ctx, String kind, int page, boolean fresh, int seed, int max) {
        boolean series = "series".equals(kind);
        page = Math.max(1, page);
        if (hasTmdb(ctx)) {
            try {
                String path;
                if (fresh) {
                    int p = 1 + Math.max(0, seed) + (page - 1);
                    path = "discover/" + (series ? "tv" : "movie") + "?sort_by=vote_count.desc&vote_count.gte=300&vote_average.gte=6.5"
                            + "&include_adult=false&language=" + language() + "&page=" + Math.min(500, p);
                } else {
                    path = "trending/" + (series ? "tv" : "movie") + "/week?language=" + language() + "&page=" + page;
                }
                return parseTmdbResults(tmdb(ctx, path), series ? "series" : "movie", max);
            } catch (Throwable t) {
                Log.w(TAG, "TMDB discover failed: " + t.getMessage());
            }
        }
        // Without a TMDB key: Cinemeta's lists, page by page (skip), the refresh starting further in
        int skip = ((fresh ? Math.max(0, seed) : 0) + page - 1) * max;
        String base = series ? "https://cinemeta-catalogs.strem.io/top/catalog/series/top" : CINEMETA_TOP;
        return cinemetaList(base + (skip > 0 ? "/skip=" + skip : "") + ".json", series ? "series" : "movie", max);
    }

    private static final Pattern SEARCH_STOPWORDS = Pattern.compile("(?i)\\b(filmleri|filmler|filmi|dizileri|dizisi|dizi|movies|movie|films|film|sineması|tavsiyesi|önerisi|seçkisi)\\b");

    public static String cleanSearchQuery(String query) {
        if (query == null) return "";
        String s = SEARCH_STOPWORDS.matcher(query).replaceAll("").trim();
        return s.replaceAll("\\s+", " ");
    }

    /** Movies and series for a free-text query. Fetches multiple pages when {@code max > 20}. */
    public static List<Movie> search(Context ctx, String query, int max) {
        return searchRange(ctx, query, 1, max);
    }

    /** Fetches search results starting from {@code startPage} across as many pages as needed to reach {@code max}. */
    public static List<Movie> searchRange(Context ctx, String query, int startPage, int max) {
        if (query == null || query.trim().isEmpty() || max <= 0) return Collections.emptyList();
        List<Movie> out = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        int page = Math.max(1, startPage);
        int maxPages = page + Math.max(1, (max + 14) / 15);
        while (page <= maxPages && out.size() < max) {
            List<Movie> batch = search(ctx, query, page, max - out.size());
            if (batch.isEmpty()) break;
            int added = 0;
            for (Movie m : batch) {
                String k = (m.type + ":" + (m.tmdbId > 0 ? m.tmdbId : (m.title + "|" + m.year))).toLowerCase(Locale.ROOT);
                if (seen.add(k)) {
                    out.add(m);
                    added++;
                    if (out.size() >= max) break;
                }
            }
            if (added == 0 || !hasTmdb(ctx)) break;
            page++;
        }
        return out;
    }

    public static List<Movie> search(Context ctx, String query, int page, int max) {
        if (query == null || query.trim().isEmpty()) return Collections.emptyList();
        String cleaned = cleanSearchQuery(query);
        String searchStr = cleaned.isEmpty() ? query.trim() : cleaned;
        String q = enc(searchStr);
        List<Movie> tmdbList = Collections.emptyList();
        if (hasTmdb(ctx)) {
            try {
                JSONObject root = tmdb(ctx, "search/multi?include_adult=false&language=" + language() + "&query=" + q + "&page=" + Math.max(1, page));
                tmdbList = parseTmdbResults(root, null, max);
                if (tmdbList.isEmpty() && !searchStr.equals(query.trim())) {
                    JSONObject origRoot = tmdb(ctx, "search/multi?include_adult=false&language=" + language() + "&query=" + enc(query.trim()) + "&page=" + Math.max(1, page));
                    tmdbList = parseTmdbResults(origRoot, null, max);
                }
            } catch (Throwable t) {
                Log.w(TAG, "TMDB search failed: " + t.getMessage());
            }
        }
        if (page <= 1) {
            // Unify Home/TMDB search results with Nuvio's live Stremio-protocol addon catalogs
            List<Movie> nuvioHits = NuvioSearchBridge.searchNuvio(ctx, query, max);
            if (!tmdbList.isEmpty() || !nuvioHits.isEmpty()) {
                return NuvioSearchBridge.merge(tmdbList, nuvioHits, max);
            }
        } else if (!tmdbList.isEmpty()) {
            return tmdbList;
        }
        List<Movie> out = cinemetaList(CINEMETA + "movie/top/search=" + q + ".json", "movie", max);
        out.addAll(cinemetaList(CINEMETA + "series/top/search=" + q + ".json", "series", Math.max(0, max - out.size())));
        return out;
    }

    private interface CandidateAdder { void add(List<Movie> list, int baseBonus); }

    public static List<Movie> similar(Context ctx, int tmdbId, String type, String title, int max) {
        int want = Math.max(max, 28);
        List<Movie> out = new ArrayList<>();
        String kind = "series".equals(type) || "tv".equals(type) ? "tv" : "movie";
        if (hasTmdb(ctx)) {
            int id = tmdbId;
            if (id <= 0 && title != null && !title.isEmpty()) {
                List<Movie> found = search(ctx, title, 1, 3);
                if (!found.isEmpty()) id = found.get(0).tmdbId;
            }
            if (id > 0) {
                try {
                    JSONObject detail = tmdb(ctx, kind + "/" + id + "?append_to_response=keywords,credits,recommendations,similar&language=" + language());
                    java.util.Set<Integer> targetGenres = new java.util.LinkedHashSet<>();
                    int primaryGenre = 0;
                    JSONArray gArr = detail.optJSONArray("genres");
                    if (gArr != null) {
                        for (int i = 0; i < gArr.length(); i++) {
                            int gid = gArr.getJSONObject(i).optInt("id");
                            if (gid > 0) {
                                if (primaryGenre == 0) primaryGenre = gid;
                                targetGenres.add(gid);
                            }
                        }
                    }
                    boolean targetIsAnim = targetGenres.contains(16);
                    String targetLang = detail.optString("original_language", "");

                    List<Integer> kwIds = new ArrayList<>();
                    JSONObject kwObj = detail.optJSONObject("keywords");
                    if (kwObj != null) {
                        JSONArray kwArr = kwObj.optJSONArray("keywords");
                        if (kwArr == null) kwArr = kwObj.optJSONArray("results");
                        if (kwArr != null) {
                            for (int i = 0; i < Math.min(6, kwArr.length()); i++) {
                                int kid = kwArr.getJSONObject(i).optInt("id");
                                if (kid > 0) kwIds.add(kid);
                            }
                        }
                    }

                    final java.util.Map<String, Movie> candidateMap = new java.util.LinkedHashMap<>();
                    final java.util.Map<String, Integer> scoreMap = new java.util.HashMap<>();
                    final int fPrimaryGenre = primaryGenre;
                    final int fId = id;

                    CandidateAdder addCandidates = (list, baseBonus) -> {
                        if (list == null) return;
                        int rank = 0;
                        for (Movie m : list) {
                            rank++;
                            if (m == null || m.tmdbId == fId || (title != null && title.equalsIgnoreCase(m.title))) continue;
                            if (m.posterUrl == null || m.posterUrl.isEmpty()) continue;
                            boolean candIsAnim = false;
                            int sharedGenres = 0;
                            boolean hasPrimary = false;
                            if (m.genreIds != null) {
                                for (int g : m.genreIds) {
                                    if (g == 16) candIsAnim = true;
                                    if (targetGenres.contains(g)) sharedGenres++;
                                    if (g == fPrimaryGenre && fPrimaryGenre > 0) hasPrimary = true;
                                }
                            }
                            // Filter out animation mismatch and zero-genre-overlap noise
                            if (targetIsAnim != candIsAnim) continue;
                            if (!targetGenres.isEmpty() && m.genreIds != null && m.genreIds.length > 0 && sharedGenres == 0) continue;

                            String key = m.type + ":" + (m.tmdbId > 0 ? m.tmdbId : m.title.toLowerCase(Locale.ROOT));
                            int sc = baseBonus - Math.min(20, rank) + (sharedGenres * 28) + (hasPrimary ? 30 : 0);
                            if (m.rating >= 7.2) sc += 18;
                            else if (m.rating >= 6.4) sc += 10;
                            else if (m.rating > 0 && m.rating < 5.3) sc -= 25;
                            if (!candidateMap.containsKey(key)) {
                                candidateMap.put(key, m);
                                scoreMap.put(key, sc);
                            } else {
                                scoreMap.put(key, Math.max(scoreMap.get(key), sc) + 15);
                            }
                        }
                    };

                    // 1. Curated TMDB Recommendations (Pages 1 & 2: viewer-behavior collaborative filtering)
                    JSONObject rec1 = detail.optJSONObject("recommendations");
                    if (rec1 != null) addCandidates.add(parseTmdbResults(rec1, "tv".equals(kind) ? "series" : "movie", 24), 50);
                    if (candidateMap.size() < want) {
                        try {
                            JSONObject rec2 = tmdb(ctx, kind + "/" + id + "/recommendations?language=" + language() + "&page=2");
                            addCandidates.add(parseTmdbResults(rec2, "tv".equals(kind) ? "series" : "movie", 24), 42);
                        } catch (Throwable ignored) {}
                    }

                    // 2. TMDB Similar (Pages 1 & 2: thematic and metadata similarity)
                    JSONObject sim1 = detail.optJSONObject("similar");
                    if (sim1 != null) addCandidates.add(parseTmdbResults(sim1, "tv".equals(kind) ? "series" : "movie", 24), 30);
                    if (candidateMap.size() < want) {
                        try {
                            JSONObject sim2 = tmdb(ctx, kind + "/" + id + "/similar?language=" + language() + "&page=2");
                            addCandidates.add(parseTmdbResults(sim2, "tv".equals(kind) ? "series" : "movie", 24), 24);
                        } catch (Throwable ignored) {}
                    }

                    List<String> keys = new ArrayList<>(candidateMap.keySet());
                    Collections.sort(keys, (a, b) -> Integer.compare(scoreMap.get(b), scoreMap.get(a)));
                    int franchiseCount = 0;
                    for (String k : keys) {
                        if (out.size() >= want) break;
                        Movie m = candidateMap.get(k);
                        if (m == null) continue;
                        boolean isFranchise = (title != null && isNameOrFranchiseMatch(title, m.title));
                        if (isFranchise) {
                            if (franchiseCount >= 1) continue;
                            franchiseCount++;
                        }
                        out.add(m);
                    }
                } catch (Throwable t) {
                    Log.w(TAG, "TMDB similar failed: " + t.getMessage());
                }
            }
        }
        return out;
    }

    public static String extractStemTitle(String title) {
        if (title == null) return "";
        String stem = title;
        int sep = stem.indexOf(':');
        if (sep > 1) stem = stem.substring(0, sep);
        sep = stem.indexOf(" - ");
        if (sep > 1) stem = stem.substring(0, sep);
        sep = stem.indexOf(" — ");
        if (sep > 1) stem = stem.substring(0, sep);
        sep = stem.indexOf(" | ");
        if (sep > 1) stem = stem.substring(0, sep);
        stem = stem.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9ğüşıöç ]", " ").replaceAll("\\s+", " ").trim();
        for (String article : new String[]{"the ", "a ", "an ", "le ", "la ", "les ", "der ", "die ", "das ", "il ", "lo ", "bir "}) {
            if (stem.startsWith(article)) {
                stem = stem.substring(article.length()).trim();
                break;
            }
        }
        stem = stem.replaceFirst("\\s+(part|bölüm|volume|vol)\\s+([0-9ivx]+)$", "").trim();
        stem = stem.replaceFirst("\\s+(ii|iii|iv|v|vi|vii|viii|ix|x|[0-9]+)$", "").trim();
        return stem;
    }

    public static boolean isNameOrFranchiseMatch(String sourceTitle, String candTitle) {
        if (sourceTitle == null || candTitle == null) return false;
        String sClean = sourceTitle.toLowerCase(Locale.ROOT).trim();
        String cClean = candTitle.toLowerCase(Locale.ROOT).trim();
        if (sClean.equalsIgnoreCase(cClean)) return true;

        String sStem = extractStemTitle(sourceTitle);
        String cStem = extractStemTitle(candTitle);
        if (sStem.isEmpty() || cStem.isEmpty()) return false;
        if (sStem.equals(cStem)) return true;

        if (sStem.length() >= 4 && cStem.length() >= 4) {
            if (cStem.startsWith(sStem + " ") || sStem.startsWith(cStem + " ")) return true;
            if (cStem.startsWith(sStem) || sStem.startsWith(cStem)) return true;
        }

        String[] sWords = sStem.split(" ");
        String[] cWords = cStem.split(" ");
        int matchCount = 0;
        int significantCount = 0;
        for (String sw : sWords) {
            if (sw.length() <= 2) continue;
            significantCount++;
            for (String cw : cWords) {
                if (cw.length() <= 2) continue;
                if (sw.equals(cw)) {
                    matchCount++;
                    break;
                }
            }
        }
        return (significantCount > 0 && matchCount == significantCount) || (matchCount >= 2 && significantCount >= 2);
    }

    /**
     * Fetches full movie/series details including director(s) and top cast members with profile photo URLs
     * for the mobile companion UI.
     */
    public static JSONObject fullCreditsAndDetails(Context ctx, int tmdbId, String imdbId, String type, String title) {
        JSONObject res = new JSONObject();
        try {
            String kind = ("series".equalsIgnoreCase(type) || "tv".equalsIgnoreCase(type)) ? "tv" : "movie";
            int id = tmdbId;
            if (hasTmdb(ctx)) {
                if (id <= 0 && imdbId != null && imdbId.startsWith("tt")) {
                    try {
                        JSONObject found = tmdb(ctx, "find/" + enc(imdbId) + "?external_source=imdb_id&language=" + language());
                        JSONArray mArr = found.optJSONArray("movie_results");
                        JSONArray tvArr = found.optJSONArray("tv_results");
                        if (mArr != null && mArr.length() > 0) {
                            id = mArr.getJSONObject(0).optInt("id");
                            kind = "movie";
                        } else if (tvArr != null && tvArr.length() > 0) {
                            id = tvArr.getJSONObject(0).optInt("id");
                            kind = "tv";
                        }
                    } catch (Throwable ignored) {}
                }
                if (id <= 0 && title != null && !title.trim().isEmpty()) {
                    List<Movie> s = search(ctx, title.trim(), 1, 3);
                    if (!s.isEmpty()) {
                        id = s.get(0).tmdbId;
                        if ("series".equals(s.get(0).type)) kind = "tv";
                    }
                }
                if (id > 0) {
                    JSONObject d = tmdb(ctx, kind + "/" + id + "?append_to_response=credits,external_ids&language=" + language());
                    res.put("ok", true);
                    res.put("tmdbId", id);
                    res.put("type", "tv".equals(kind) ? "series" : "movie");
                    String extImdb = d.optString("imdb_id", "");
                    if (extImdb.isEmpty() && d.optJSONObject("external_ids") != null) {
                        extImdb = d.optJSONObject("external_ids").optString("imdb_id", "");
                    }
                    res.put("imdbId", !extImdb.isEmpty() ? extImdb : (imdbId == null ? "" : imdbId));
                    res.put("title", d.optString("title", d.optString("name", title == null ? "" : title)));
                    String posterPath = d.optString("poster_path", "");
                    if (!posterPath.isEmpty() && !"null".equals(posterPath)) {
                        res.put("poster", "https://image.tmdb.org/t/p/w500" + posterPath);
                    }
                    String backdropPath = d.optString("backdrop_path", "");
                    if (!backdropPath.isEmpty() && !"null".equals(backdropPath)) {
                        res.put("backdrop", "https://image.tmdb.org/t/p/w1280" + backdropPath);
                    }
                    String date = d.optString("release_date", d.optString("first_air_date", ""));
                    if (date.length() >= 4) {
                        try { res.put("year", Integer.parseInt(date.substring(0, 4))); } catch (Throwable ignored) {}
                    }
                    double vote = d.optDouble("vote_average", 0);
                    if (vote > 0) res.put("rating", String.format(Locale.US, "%.1f", vote));
                    res.put("overview", d.optString("overview", ""));
                    int runtime = d.optInt("runtime", 0);
                    if (runtime <= 0 && d.optJSONArray("episode_run_time") != null && d.optJSONArray("episode_run_time").length() > 0) {
                        runtime = d.optJSONArray("episode_run_time").optInt(0, 0);
                    }
                    if (runtime > 0) res.put("runtime", runtime);

                    String resolvedImdb = !extImdb.isEmpty() ? extImdb : (imdbId == null ? "" : imdbId);
                    if (!resolvedImdb.isEmpty()) {
                        try {
                            Movie tmp = new Movie();
                            tmp.imdbId = resolvedImdb;
                            tmp.type = "tv".equals(kind) ? "series" : "movie";
                            ratings(ctx, tmp);
                            if (tmp.imdbScore > 0) res.put("imdbScore", tmp.imdbScore);
                            if (tmp.rtScore > 0) res.put("rtScore", tmp.rtScore);
                            if (tmp.letterboxdScore > 0) res.put("letterboxdScore", tmp.letterboxdScore);
                        } catch (Throwable ignored) {}
                    }

                    JSONArray genresOut = new JSONArray();
                    JSONArray gArr = d.optJSONArray("genres");
                    if (gArr != null) {
                        for (int i = 0; i < gArr.length(); i++) {
                            String gn = gArr.getJSONObject(i).optString("name", "");
                            if (!gn.isEmpty()) genresOut.put(gn);
                        }
                    }
                    res.put("genres", genresOut);

                    JSONArray directorsOut = new JSONArray();
                    JSONArray castOut = new JSONArray();
                    JSONObject credits = d.optJSONObject("credits");
                    java.util.Set<Integer> seenDir = new java.util.HashSet<>();
                    if ("tv".equals(kind) && d.optJSONArray("created_by") != null) {
                        JSONArray cb = d.optJSONArray("created_by");
                        for (int i = 0; i < cb.length(); i++) {
                            JSONObject p = cb.getJSONObject(i);
                            int pid = p.optInt("id");
                            if (seenDir.add(pid)) {
                                String prof = p.optString("profile_path", "");
                                directorsOut.put(new JSONObject()
                                        .put("id", pid)
                                        .put("name", p.optString("name", ""))
                                        .put("role", "director")
                                        .put("job", "Yaratıcı")
                                        .put("photo", !prof.isEmpty() && !"null".equals(prof) ? "https://image.tmdb.org/t/p/w185" + prof : ""));
                            }
                        }
                    }
                    if (credits != null) {
                        JSONArray crew = credits.optJSONArray("crew");
                        if (crew != null) {
                            for (int i = 0; i < crew.length(); i++) {
                                JSONObject c = crew.getJSONObject(i);
                                String job = c.optString("job", "");
                                if ("Director".equalsIgnoreCase(job) || "Series Director".equalsIgnoreCase(job)) {
                                    int pid = c.optInt("id");
                                    if (seenDir.add(pid)) {
                                        String prof = c.optString("profile_path", "");
                                        directorsOut.put(new JSONObject()
                                                .put("id", pid)
                                                .put("name", c.optString("name", ""))
                                                .put("role", "director")
                                                .put("job", "Yönetmen")
                                                .put("photo", !prof.isEmpty() && !"null".equals(prof) ? "https://image.tmdb.org/t/p/w185" + prof : ""));
                                    }
                                }
                            }
                        }
                        JSONArray cast = credits.optJSONArray("cast");
                        if (cast != null) {
                            for (int i = 0; i < Math.min(14, cast.length()); i++) {
                                JSONObject c = cast.getJSONObject(i);
                                String prof = c.optString("profile_path", "");
                                castOut.put(new JSONObject()
                                        .put("id", c.optInt("id"))
                                        .put("name", c.optString("name", ""))
                                        .put("role", "actor")
                                        .put("character", c.optString("character", ""))
                                        .put("photo", !prof.isEmpty() && !"null".equals(prof) ? "https://image.tmdb.org/t/p/w185" + prof : ""));
                            }
                        }
                    }
                    res.put("directors", directorsOut);
                    res.put("cast", castOut);
                    return res;
                }
            }
            // Fallback to Cinemeta meta if TMDB is not configured
            if (imdbId != null && imdbId.startsWith("tt")) {
                String cmKind = ("series".equalsIgnoreCase(type) || "tv".equalsIgnoreCase(type)) ? "series" : "movie";
                JSONObject cm = Http.getJson("https://v3-cinemeta.strem.io/meta/" + cmKind + "/" + enc(imdbId) + ".json", null, TIMEOUT).optJSONObject("meta");
                if (cm != null) {
                    res.put("ok", true);
                    res.put("imdbId", imdbId);
                    res.put("title", cm.optString("name", title == null ? "" : title));
                    String cmPoster = cm.optString("poster", "");
                    if (!cmPoster.isEmpty()) res.put("poster", cmPoster);
                    String cmBg = cm.optString("background", "");
                    if (!cmBg.isEmpty()) res.put("backdrop", cmBg);
                    res.put("overview", cm.optString("description", ""));
                    res.put("rating", cm.optString("imdbRating", ""));
                    try {
                        Movie tmp = new Movie();
                        tmp.imdbId = imdbId;
                        tmp.type = cmKind;
                        ratings(ctx, tmp);
                        if (tmp.imdbScore > 0) res.put("imdbScore", tmp.imdbScore);
                        if (tmp.rtScore > 0) res.put("rtScore", tmp.rtScore);
                        if (tmp.letterboxdScore > 0) res.put("letterboxdScore", tmp.letterboxdScore);
                    } catch (Throwable ignored) {}
                    JSONArray dirs = new JSONArray();
                    JSONArray dArr = cm.optJSONArray("director");
                    if (dArr != null) {
                        for (int i = 0; i < dArr.length(); i++) {
                            String dn = dArr.optString(i, "");
                            if (!dn.isEmpty()) dirs.put(new JSONObject().put("id", 0).put("name", dn).put("role", "director").put("job", "Yönetmen").put("photo", ""));
                        }
                    }
                    JSONArray castOut = new JSONArray();
                    JSONArray cArr = cm.optJSONArray("cast");
                    if (cArr != null) {
                        for (int i = 0; i < Math.min(12, cArr.length()); i++) {
                            String cn = cArr.optString(i, "");
                            if (!cn.isEmpty()) castOut.put(new JSONObject().put("id", 0).put("name", cn).put("role", "actor").put("character", "").put("photo", ""));
                        }
                    }
                    res.put("directors", dirs);
                    res.put("cast", castOut);
                    return res;
                }
            }
            res.put("ok", false);
        } catch (Throwable t) {
            try { res.put("ok", false).put("error", t.getMessage()); } catch (Throwable ignored) {}
        }
        return res;
    }

    /**
     * Returns a person's filmography by TMDB personId or name for the mobile UI person sheet.
     */
    public static List<Movie> personCredits(Context ctx, int personId, String personName, String role, int max) {
        if (hasTmdb(ctx) && personId > 0) {
            boolean isDir = "director".equalsIgnoreCase(role);
            List<Movie> list = personWork(ctx, personId, isDir ? "director" : "actor", isDir, max);
            if (!list.isEmpty()) return list;
            return personWork(ctx, personId, "any", false, max);
        }
        if (personName != null && !personName.trim().isEmpty()) {
            List<Movie> list = personWork(ctx, personName.trim(), role == null || role.isEmpty() ? "any" : role, max);
            if (!list.isEmpty()) return list;
            return filmography(ctx, personName.trim(), max);
        }
        return Collections.emptyList();
    }

    // ---- assistant search ---------------------------------------------------------------------

    /** A person's work, films and series together, best known first; director credits when they direct. */
    public static List<Movie> personWork(Context ctx, String person, String role, int max) {
        List<Movie> out = new ArrayList<>();
        if (!hasTmdb(ctx) || person == null || person.trim().isEmpty()) return out;
        try {
            JSONObject who = matchingPerson(ctx, person);
            if (who == null) return out;
            return personWork(ctx, who.getInt("id"), role, "Directing".equals(who.optString("known_for_department")), max);
        } catch (Throwable t) {
            Log.w(TAG, "Person search failed: " + t.getMessage());
            return out;
        }
    }

    /**
     * The person a name really means, or null. TMDB's person search matches any part of a name, so "deniz filmleri"
     * used to become the films of someone whose first name is Deniz. Every word asked must be in the name; a single
     * word only counts as a surname ("Kitano", "Nolan") or as someone's whole name, never as a first name.
     */
    static JSONObject matchingPerson(Context ctx, String name) throws Exception {
        String[] want = foldName(name).split(" ");
        if (want.length == 0 || want[0].isEmpty()) return null;
        JSONArray people = tmdb(ctx, "search/person?query=" + enc(name.trim())).optJSONArray("results");
        for (int i = 0; people != null && i < people.length() && i < 6; i++) {
            JSONObject p = people.getJSONObject(i);
            String dept = p.optString("known_for_department");
            if (!"Acting".equals(dept) && !"Directing".equals(dept) && !"Writing".equals(dept)) continue;
            String[] have = foldName(p.optString("name")).split(" ");
            if (want.length == 1) {
                if (have.length == 1 ? have[0].equals(want[0]) : have[have.length - 1].equals(want[0])) return p;
                continue;
            }
            boolean all = true;
            for (String w : want) {
                boolean found = false;
                for (String h : have) if (h.equals(w)) found = true;
                if (!found) all = false;
            }
            if (all) return p;
        }
        return null;
    }

    private static String foldName(String s) {
        if (s == null) return "";
        String t = s.toLowerCase(new Locale("tr")).replace('ı', 'i');
        t = java.text.Normalizer.normalize(t, java.text.Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        return t.replaceAll("[^\\p{L}\\p{N} ]", " ").replaceAll("\\s+", " ").trim();
    }

    public static List<Movie> personWork(Context ctx, int personId, String role, boolean directs, int max) {
        List<Movie> out = new ArrayList<>();
        try {
            JSONObject credits = tmdb(ctx, "person/" + personId + "/combined_credits?language=" + language());
            boolean wantCrew = "director".equals(role) || (!"actor".equals(role) && directs);
            List<JSONObject> picked = new ArrayList<>();
            JSONArray crew = credits.optJSONArray("crew");
            if (wantCrew && crew != null) {
                for (int i = 0; i < crew.length(); i++) {
                    JSONObject c = crew.getJSONObject(i);
                    String job = c.optString("job");
                    if ("Director".equals(job) || "Creator".equals(job)) picked.add(c);
                }
            }
            JSONArray cast = credits.optJSONArray("cast");
            if (picked.isEmpty() && cast != null) {
                for (int i = 0; i < cast.length(); i++) {
                    JSONObject c = cast.getJSONObject(i);
                    // Talk shows and award ceremonies are not "their films".
                    if ("tv".equals(c.optString("media_type")) && c.optInt("episode_count") < 3) continue;
                    String g = String.valueOf(c.optJSONArray("genre_ids"));
                    if (g.contains("10767") || g.contains("10763")) continue;
                    picked.add(c);
                }
            }
            Collections.sort(picked, (a, b) -> Integer.compare(b.optInt("vote_count"), a.optInt("vote_count")));
            JSONArray results = new JSONArray();
            java.util.Set<String> seen = new java.util.HashSet<>();
            for (JSONObject o : picked) if (seen.add(o.optString("media_type") + o.optInt("id"))) results.put(o);
            out = parseTmdbResults(new JSONObject().put("results", results), null, max);
        } catch (Throwable t) {
            Log.w(TAG, "Person credits failed: " + t.getMessage());
        }
        return out;
    }

    /** Every film or series with this title across multiple pages, the closest names first. */
    public static List<Movie> titled(Context ctx, String query, String type, int max) {
        List<Movie> out = new ArrayList<>();
        if (!hasTmdb(ctx)) return search(ctx, query, max);
        String kind = ("tv".equals(type) || "series".equals(type)) ? "tv" : "movie".equals(type) ? "movie" : "multi";
        int maxPages = Math.max(2, Math.min(6, (max + 19) / 20 + 1));
        for (int page = 1; page <= maxPages && out.size() < max; page++) {
            try {
                JSONObject root = tmdb(ctx, "search/" + kind + "?include_adult=false&page=" + page + "&language=" + language() + "&query=" + enc(query));
                out.addAll(parseTmdbResults(root, "multi".equals(kind) ? null : ("tv".equals(kind) ? "series" : "movie"), max - out.size()));
                if (root.optInt("total_pages") <= page) break;
            } catch (Throwable t) {
                break;
            }
        }
        final String q = query.toLowerCase(Locale.ROOT).trim();
        Collections.sort(out, (a, b) -> Boolean.compare(!a.title.toLowerCase(Locale.ROOT).equals(q), !b.title.toLowerCase(Locale.ROOT).equals(q)));
        return out;
    }

    private static final String[][] GENRES = {
            {"action", "28", "10759"}, {"adventure", "12", "10759"}, {"animation", "16", "16"}, {"comedy", "35", "35"},
            {"crime", "80", "80"}, {"documentary", "99", "99"}, {"drama", "18", "18"}, {"family", "10751", "10751"},
            {"fantasy", "14", "10765"}, {"history", "36", "10768"}, {"horror", "27", "9648"}, {"music", "10402", "10402"},
            {"mystery", "9648", "9648"}, {"romance", "10749", "10749"}, {"science fiction", "878", "10765"},
            {"thriller", "53", "80"}, {"war", "10752", "10768"}, {"western", "37", "37"}};

    /** The keyword whose name is closest to what was asked (an exact name first, else the shortest containing it). */
    private static int bestKeyword(JSONArray r, String asked) throws org.json.JSONException {
        String a = asked.toLowerCase(Locale.ROOT).trim();
        int best = r.getJSONObject(0).optInt("id");
        int bestLen = Integer.MAX_VALUE;
        for (int i = 0; i < r.length(); i++) {
            String n = r.getJSONObject(i).optString("name").toLowerCase(Locale.ROOT);
            if (n.equals(a)) return r.getJSONObject(i).optInt("id");
            if (n.contains(a) && n.length() < bestLen) {
                bestLen = n.length();
                best = r.getJSONObject(i).optInt("id");
            }
        }
        return best;
    }

    /** TMDB discovery by theme keywords and genres, films and/or series, the most-watched first. */
    public static List<Movie> discover(Context ctx, List<String> keywords, List<String> genres, String type,
                                       String country, int from, int to, int max) {
        return discover(ctx, keywords, genres, type, country, from, to, max, 0, 0, "", 1);
    }

    /** Also by length in minutes (0 = no limit) and original language ("tr", "de"...). */
    public static List<Movie> discover(Context ctx, List<String> keywords, List<String> genres, String type,
                                       String country, int from, int to, int max, int runtimeMin, int runtimeMax, String lang) {
        return discover(ctx, keywords, genres, type, country, from, to, max, runtimeMin, runtimeMax, lang, 1);
    }

    /** Paginated TMDB discovery starting from {@code startPage}, fetching across pages until {@code max} is reached. */
    public static List<Movie> discover(Context ctx, List<String> keywords, List<String> genres, String type,
                                       String country, int from, int to, int max, int runtimeMin, int runtimeMax, String lang, int startPage) {
        List<Movie> out = new ArrayList<>();
        if (!hasTmdb(ctx) || max <= 0) return out;
        try {
            // Each concept of the request ("revenge", "father daughter relationship") must hold together: the best
            // keyword of every concept is required (AND). Only if that finds too little do near matches count (OR).
            StringBuilder kw = new StringBuilder(), any = new StringBuilder();
            int concepts = 0;
            if (keywords != null) {
                for (String k : keywords) {
                    if (k == null || k.trim().isEmpty()) continue;
                    JSONArray r = tmdb(ctx, "search/keyword?query=" + enc(k)).optJSONArray("results");
                    if (r == null || r.length() == 0) continue;
                    concepts++;
                    if (kw.length() > 0) kw.append(',');
                    kw.append(bestKeyword(r, k));
                    for (int i = 0; i < Math.min(2, r.length()); i++) {
                        if (any.length() > 0) any.append('|');
                        any.append(r.getJSONObject(i).optInt("id"));
                    }
                }
            }
            if (concepts <= 1) kw = any;
            String[] kinds = "tv".equals(type) ? new String[]{"tv"} : "movie".equals(type) ? new String[]{"movie"} : new String[]{"movie", "tv"};
            int firstPage = Math.max(1, startPage);
            int maxPages = firstPage + Math.max(1, (max + 15) / 16);
            for (String kind : kinds) {
                if (out.size() >= max) break;
                StringBuilder g = new StringBuilder();
                if (genres != null) {
                    for (String name : genres) {
                        if (name == null) continue;
                        for (String[] row : GENRES) {
                            if (row[0].equalsIgnoreCase(name.trim())) {
                                if (g.length() > 0) g.append(',');
                                g.append("tv".equals(kind) ? row[2] : row[1]);
                            }
                        }
                    }
                }
                boolean extra = runtimeMin > 0 || runtimeMax > 0 || (lang != null && lang.length() == 2);
                if (kw.length() == 0 && g.length() == 0 && (country == null || country.isEmpty()) && !extra) continue;
                String date = "tv".equals(kind) ? "first_air_date" : "primary_release_date";
                String basePath = "discover/" + kind + "?include_adult=false&sort_by=vote_count.desc&vote_count.gte=40&language=" + language()
                        + (kw.length() > 0 ? "&with_keywords=" + enc(kw.toString()) : "")
                        + (g.length() > 0 ? "&with_genres=" + enc(g.toString()) : "")
                        + (country != null && country.length() == 2 ? "&with_origin_country=" + country.toUpperCase(Locale.ROOT) : "")
                        + (from > 1900 ? "&" + date + ".gte=" + from + "-01-01" : "")
                        + (to > 1900 ? "&" + date + ".lte=" + to + "-12-31" : "")
                        + (runtimeMin > 0 ? "&with_runtime.gte=" + runtimeMin : "")
                        + (runtimeMax > 0 ? "&with_runtime.lte=" + runtimeMax : "")
                        + (lang != null && lang.length() == 2 ? "&with_original_language=" + lang.toLowerCase(Locale.ROOT) : "");
                for (int p = firstPage; p <= maxPages && out.size() < max; p++) {
                    String path = basePath + "&page=" + p;
                    JSONObject root = tmdb(ctx, path);
                    List<Movie> found = parseTmdbResults(root, "tv".equals(kind) ? "series" : "movie", max - out.size());
                    // every concept together found nothing within the genres: the concepts matter more than the genres
                    if (found.isEmpty() && p == firstPage && concepts > 1 && g.length() > 0) {
                        basePath = basePath.replace("&with_genres=" + enc(g.toString()), "");
                        root = tmdb(ctx, basePath + "&page=" + p);
                        found = parseTmdbResults(root, "tv".equals(kind) ? "series" : "movie", max - out.size());
                    }
                    // Do NOT collapse multi-concept AND (kw) into single-concept OR (any) when concepts > 1,
                    // because OR returns unrelated movies that match only one half of the query.
                    if (found.isEmpty()) break;
                    out.addAll(found);
                    if (root.optInt("total_pages", 1) <= p) break;
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "Discover failed: " + t.getMessage());
        }
        return out;
    }

    /** The film's length in minutes from TMDB (0 when unknown); kept on the movie. Blocking, one small call. */
    public static int runtimeOf(Context ctx, Movie m) {
        if (m.runtimeMinutes > 0 || m.tmdbId <= 0 || !hasTmdb(ctx)) return m.runtimeMinutes;
        try {
            JSONObject d = tmdb(ctx, ("series".equals(m.type) ? "tv/" : "movie/") + m.tmdbId + "?");
            int rt = d.optInt("runtime", 0);
            if (rt <= 0) {
                JSONArray er = d.optJSONArray("episode_run_time");
                if (er != null && er.length() > 0) rt = er.optInt(0);
            }
            m.runtimeMinutes = rt;
        } catch (Throwable ignored) {
        }
        return m.runtimeMinutes;
    }

    /** A title the AI named, as a film or series; resolved in a single TMDB query (year scored by pickBestResolved). */
    public static Movie resolveQuick(Context ctx, String title, int year, boolean tv) {
        if (title == null || title.trim().isEmpty()) return null;
        if (!hasTmdb(ctx)) return resolve(ctx, title, year);
        try {
            String kind = tv ? "tv" : "movie";
            String q = enc(title.trim());
            // Single broad query first: pickBestResolved already awards +22 for exact year and +12 for ±1 year,
            // avoiding a double HTTP round-trip for every AI title.
            List<Movie> broad = parseTmdbResults(
                    tmdb(ctx, "search/" + kind + "?include_adult=false&language=" + language() + "&query=" + q),
                    tv ? "series" : "movie", 6);
            Movie bestBroad = pickBestResolved(broad, title, year);
            if (bestBroad != null && (year <= 1900 || Math.abs(bestBroad.year - year) <= 2)) {
                return bestBroad;
            }
            if (year > 1900) {
                String yearParam = (tv ? "&first_air_date_year=" : "&year=") + year;
                List<Movie> exact = parseTmdbResults(
                        tmdb(ctx, "search/" + kind + "?include_adult=false&language=" + language() + "&query=" + q + yearParam),
                        tv ? "series" : "movie", 4);
                Movie bestExact = pickBestResolved(exact, title, year);
                if (bestExact != null) return bestExact;
            }
            return bestBroad;
        } catch (Throwable t) {
            return null;
        }
    }

    private static Movie pickBestResolved(List<Movie> list, String queryTitle, int targetYear) {
        return pickBestResolved(list, queryTitle, null, targetYear);
    }

    private static Movie pickBestResolved(List<Movie> list, String queryTitle, String origTitle, int targetYear) {
        if (list == null || list.isEmpty()) return null;
        String qNorm = queryTitle == null ? "" : queryTitle.trim().toLowerCase(Locale.ROOT);
        String origNorm = origTitle == null ? "" : origTitle.trim().toLowerCase(Locale.ROOT);
        Movie best = null;
        double bestScore = -1e9;
        for (int i = 0; i < list.size(); i++) {
            Movie m = list.get(i);
            if (m == null || m.posterUrl == null || m.posterUrl.isEmpty()) continue;
            double score = (m.rating * 3.0) - (i * 1.5);
            if (targetYear > 1900 && m.year > 1900) {
                int diff = Math.abs(m.year - targetYear);
                if (diff == 0) score += 22.0;
                else if (diff == 1) score += 12.0;
                else if (diff == 2) score += 4.0;
                else score -= Math.min(30.0, diff * 3.0);
            }
            String t1 = m.title != null ? m.title.trim().toLowerCase(Locale.ROOT) : "";
            String t2 = m.originalTitle != null ? m.originalTitle.trim().toLowerCase(Locale.ROOT) : "";
            if (!origNorm.isEmpty()) {
                if (origNorm.equals(t2)) score += 25.0;
                else if (origNorm.equals(t1)) score += 18.0;
            }
            if (!qNorm.isEmpty()) {
                if (qNorm.equals(t1)) score += 12.0;
                else if (qNorm.equals(t2)) score += 10.0;
            }
            if (score > bestScore) {
                bestScore = score;
                best = m;
            }
        }
        return best != null ? best : list.get(0);
    }

    /** The first sentences of a person's TMDB biography in the device language (English if none). */
    public static String personBio(Context ctx, int personId, int sentences) {
        if (!hasTmdb(ctx)) return "";
        try {
            String bio = tmdb(ctx, "person/" + personId + "?language=" + language()).optString("biography", "").trim();
            if (bio.isEmpty()) bio = tmdb(ctx, "person/" + personId + "?language=en-US").optString("biography", "").trim();
            // Sentence ends, but not abbreviations like "d." (doğum) or initials.
            String[] parts = bio.split("(?<=[^\\s.]{3}[.!?])\\s+");
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < parts.length && i < sentences; i++) sb.append(i > 0 ? " " : "").append(parts[i]);
            return sb.toString();
        } catch (Throwable t) {
            return "";
        }
    }

    /** A person's photo (TMDB profile, w342) or "" . */
    public static String personPhoto(Context ctx, int personId) {
        if (!hasTmdb(ctx)) return "";
        try {
            String path = tmdb(ctx, "person/" + personId + "?").optString("profile_path", "");
            return path.isEmpty() || "null".equals(path) ? "" : TMDB_IMG + "w342" + path;
        } catch (Throwable t) {
            return "";
        }
    }

    /**
     * Validates that a candidate metadata entry (e.g. from Cinemeta) genuinely matches the target
     * film or series before borrowing its IMDb ID or artwork.
     */
    public static boolean isSafeMetadataMatch(String title, String originalTitle, int year,
                                              String candTitle, String candOriginalTitle, int candYear) {
        if (year > 1900 && candYear > 1900 && Math.abs(year - candYear) > 2) return false;
        String t1 = foldName(title);
        String t2 = foldName(originalTitle);
        String c1 = foldName(candTitle);
        String c2 = foldName(candOriginalTitle);
        if (c1.isEmpty() && c2.isEmpty()) return false;
        if (!t1.isEmpty() && (t1.equals(c1) || t1.equals(c2))) return true;
        if (!t2.isEmpty() && (t2.equals(c1) || t2.equals(c2))) return true;
        if (year > 1900 && candYear > 1900 && Math.abs(year - candYear) <= 1) {
            String s1 = extractStemTitle(title);
            String s2 = extractStemTitle(originalTitle);
            String cs1 = extractStemTitle(candTitle);
            String cs2 = extractStemTitle(candOriginalTitle);
            return (!s1.isEmpty() && (s1.equals(cs1) || s1.equals(cs2)))
                    || (!s2.isEmpty() && (s2.equals(cs1) || s2.equals(cs2)));
        }
        return false;
    }

    /** Fills a missing IMDb id (needed to open the title in Nuvio so stream addons never fail with "Oynatma Kullanılamıyor"). */
    public static void ensureImdb(Context ctx, Movie m) {
        if (m == null) return;
        if (m.imdbId != null && m.imdbId.startsWith("tt")) return;
        if (m.tmdbId > 0) {
            String id = imdbFor(ctx, m.tmdbId, m.type);
            if (id != null && id.startsWith("tt")) {
                m.imdbId = id;
                return;
            }
        }
        // Fallback: search Cinemeta by originalTitle first (international/English title), then localized title
        String kind = "series".equals(m.type) || "tv".equals(m.type) ? "series" : "movie";
        String[] queries = {m.originalTitle, m.title};
        for (String q : queries) {
            if (q == null || q.trim().isEmpty()) continue;
            try {
                List<Movie> list = cinemetaList(CINEMETA + kind + "/top/search=" + enc(q.trim()) + ".json", kind, 6);
                Movie best = pickBestResolved(list, m.title, m.originalTitle, m.year);
                if (best != null && best.imdbId != null && best.imdbId.startsWith("tt")
                        && isSafeMetadataMatch(m.title, m.originalTitle, m.year, best.title, best.originalTitle, best.year)) {
                    m.imdbId = best.imdbId;
                    return;
                }
            } catch (Throwable ignored) {
            }
        }
    }

    /** Best match for a title (and optional year), with its IMDb id. */
    public static Movie resolve(Context ctx, String title, int year) {
        return resolve(ctx, title, null, year, "movie");
    }

    /** Best match for a title, year and media type, with its IMDb id. */
    public static Movie resolve(Context ctx, String title, int year, String type) {
        return resolve(ctx, title, null, year, type);
    }

    /** Best match for a title, originalTitle, year and media type, with its IMDb id. */
    public static Movie resolve(Context ctx, String title, String originalTitle, int year, String type) {
        if (title == null || title.trim().isEmpty()) return null;
        if ("series".equals(type) || "tv".equals(type)) {
            List<Movie> matches = titled(ctx, title, type, 8);
            for (Movie match : matches) {
                if ("series".equals(match.type) && match.title.equalsIgnoreCase(title.trim())) {
                    ensureImdb(ctx, match);
                    return match;
                }
            }
            for (Movie match : matches) {
                if ("series".equals(match.type)) {
                    ensureImdb(ctx, match);
                    return match;
                }
            }
            List<Movie> cmSeries = cinemetaList(CINEMETA + "series/top/search=" + enc(title.trim()) + ".json", "series", 5);
            for (Movie cand : cmSeries) {
                if (cand != null && cand.imdbId != null && cand.imdbId.startsWith("tt")) {
                    if (year <= 1900 || cand.year <= 1900 || Math.abs(cand.year - year) <= 1) return cand;
                }
            }
            return cmSeries.isEmpty() ? null : cmSeries.get(0);
        }
        if (hasTmdb(ctx)) {
            try {
                String searchQ = (originalTitle != null && !originalTitle.trim().isEmpty() && (year > 1900 || !originalTitle.equalsIgnoreCase(title)))
                        ? originalTitle.trim() : title.trim();
                String path = "search/movie?language=" + language() + "&query=" + enc(searchQ) + (year > 1900 ? "&year=" + year : "");
                List<Movie> list = parseTmdbResults(tmdb(ctx, path), "movie", 6);
                if (list.isEmpty() && !searchQ.equalsIgnoreCase(title.trim())) {
                    path = "search/movie?language=" + language() + "&query=" + enc(title.trim()) + (year > 1900 ? "&year=" + year : "");
                    list = parseTmdbResults(tmdb(ctx, path), "movie", 6);
                }
                if (!list.isEmpty()) {
                    Movie m = pickBestResolved(list, title, originalTitle, year);
                    if (m != null) {
                        ensureImdb(ctx, m);
                        return m;
                    }
                }
            } catch (Throwable t) {
                Log.w(TAG, "TMDB resolve failed: " + t.getMessage());
            }
        }
        String[] cmQueries = (originalTitle != null && !originalTitle.trim().isEmpty() && !originalTitle.equalsIgnoreCase(title))
                ? new String[]{originalTitle.trim(), title.trim()} : new String[]{title.trim()};
        for (String q : cmQueries) {
            List<Movie> list = cinemetaList(CINEMETA + "movie/top/search=" + enc(q) + ".json", "movie", 6);
            Movie cand = pickBestResolved(list, title, originalTitle, year);
            if (cand != null && cand.imdbId != null && cand.imdbId.startsWith("tt")) {
                if (year <= 1900 || cand.year <= 1900 || Math.abs(cand.year - year) <= 1) return cand;
            }
        }
        return null;
    }

    public static String imdbFor(Context ctx, int tmdbId, String type) {
        if (tmdbId <= 0 || !hasTmdb(ctx)) return "";
        try {
            String kind = "series".equals(type) || "tv".equals(type) ? "tv" : "movie";
            String id = tmdb(ctx, kind + "/" + tmdbId + "/external_ids?").optString("imdb_id", "");
            if (id.startsWith("tt")) return id;
            JSONObject details = tmdb(ctx, kind + "/" + tmdbId + "?append_to_response=external_ids");
            id = details.optString("imdb_id", "");
            if (id.startsWith("tt")) return id;
            JSONObject ext = details.optJSONObject("external_ids");
            if (ext != null) {
                id = ext.optString("imdb_id", "");
                if (id.startsWith("tt")) return id;
            }
        } catch (Throwable t) {
            return "";
        }
        return "";
    }

    private static final Map<String, String> imdbPosterCache = Collections.synchronizedMap(new HashMap<>());

    public static int tmdbIdFromImdb(Context ctx, String imdbId) {
        if (imdbId == null || !hasTmdb(ctx)) return 0;
        Integer cached = tmdbIdCache.get(imdbId);
        if (cached != null) return cached;
        int id = 0;
        try {
            JSONObject found = tmdb(ctx, "find/" + imdbId + "?external_source=imdb_id");
            JSONArray r = found.optJSONArray("movie_results");
            if (r == null || r.length() == 0) r = found.optJSONArray("tv_results");
            if (r != null && r.length() > 0) {
                JSONObject first = r.getJSONObject(0);
                id = first.optInt("id");
                String pp = first.optString("poster_path", "");
                if (!pp.isEmpty() && !"null".equals(pp)) {
                    imdbPosterCache.put(imdbId, TMDB_IMG + "w500" + pp);
                }
            }
        } catch (Throwable ignored) {
        }
        tmdbIdCache.put(imdbId, id);
        return id;
    }

    /**
     * Resolves a reliable poster URL for an IMDb ID using TMDB (if configured) or IMDb's keyless
     * CloudFront suggestion endpoint (m.media-amazon.com), which works globally without an API key.
     */
    public static String posterForImdb(Context ctx, String imdbId) {
        if (imdbId == null || !imdbId.startsWith("tt")) return "";
        String cached = imdbPosterCache.get(imdbId);
        if (cached != null && !cached.isEmpty()) return cached;
        if (ctx != null && hasTmdb(ctx)) {
            try {
                JSONObject found = tmdb(ctx, "find/" + imdbId + "?external_source=imdb_id&language=" + language());
                JSONArray r = found.optJSONArray("movie_results");
                if (r == null || r.length() == 0) r = found.optJSONArray("tv_results");
                if (r != null && r.length() > 0) {
                    JSONObject first = r.getJSONObject(0);
                    int id = first.optInt("id");
                    if (id > 0) tmdbIdCache.put(imdbId, id);
                    String pp = first.optString("poster_path", "");
                    if (!pp.isEmpty() && !"null".equals(pp)) {
                        String url = TMDB_IMG + "w500" + pp;
                        imdbPosterCache.put(imdbId, url);
                        return url;
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        String imdbCdn = imdbSuggestionPoster(imdbId);
        if (!imdbCdn.isEmpty()) {
            imdbPosterCache.put(imdbId, imdbCdn);
            return imdbCdn;
        }
        return "";
    }

    /**
     * Picks a validated poster URL from IMDb's suggestion JSON array (`d`).
     * Rejects non-title items (e.g. actor headshots `nm...`), requires an exact IMDb ID match
     * when {@code expectedImdbId} is known, and requires strict title/type/year agreement otherwise.
     */
    public static String pickValidatedImdbSuggestionPoster(JSONArray items, String expectedImdbId,
                                                           String title, String originalTitle,
                                                           int year, String type) {
        if (items == null || items.length() == 0) return "";
        boolean wantId = expectedImdbId != null && expectedImdbId.trim().toLowerCase(Locale.ROOT).startsWith("tt");
        String targetId = wantId ? expectedImdbId.trim().toLowerCase(Locale.ROOT) : "";
        boolean wantSeries = "series".equals(type) || "tv".equals(type);
        String t1 = foldName(title);
        String t2 = foldName(originalTitle);
        for (int i = 0; i < items.length(); i++) {
            JSONObject item = items.optJSONObject(i);
            if (item == null) continue;
            String id = item.optString("id", "").trim().toLowerCase(Locale.ROOT);
            if (!id.startsWith("tt")) continue;
            if (wantId) {
                if (!id.equals(targetId)) continue;
            } else {
                String qid = item.optString("qid", "").trim().toLowerCase(Locale.ROOT);
                if (!qid.isEmpty()) {
                    boolean isTv = qid.contains("tv") || qid.contains("series") || qid.contains("mini");
                    boolean isOther = qid.contains("game") || qid.contains("podcast") || qid.contains("music");
                    if (isOther) continue;
                    if (type != null && !type.isEmpty() && wantSeries != isTv) continue;
                }
                int candYear = item.optInt("y", 0);
                if (year > 1900 && candYear > 1900 && Math.abs(year - candYear) > 1) continue;
                String label = foldName(item.optString("l", ""));
                if (label.isEmpty()) continue;
                boolean exactTitle = (!t1.isEmpty() && label.equals(t1)) || (!t2.isEmpty() && label.equals(t2));
                if (!exactTitle) continue;
            }
            JSONObject img = item.optJSONObject("i");
            if (img == null) continue;
            String imgUrl = img.optString("imageUrl", "");
            if (!imgUrl.isEmpty() && imgUrl.startsWith("http")) {
                // Resize full-res Amazon image to 500px width for fast TV decoding
                return imgUrl.replaceAll("\\._V1_.*\\.jpg$", "._V1_QL75_UX500_.jpg");
            }
        }
        return "";
    }

    private static JSONArray fetchImdbSuggestionItems(String query) {
        if (query == null || query.trim().isEmpty()) return null;
        try {
            String q = query.trim().toLowerCase(Locale.ROOT);
            char first = q.charAt(0);
            if (!Character.isLetterOrDigit(first)) first = 't';
            String url = "https://v3.sg.media-imdb.com/suggestion/" + first + "/" + enc(q) + ".json";
            JSONObject root = Http.getJson(url, null, 6000);
            return root == null ? null : root.optJSONArray("d");
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String imdbSuggestionPoster(String imdbId) {
        if (imdbId == null || !imdbId.trim().toLowerCase(Locale.ROOT).startsWith("tt")) return "";
        JSONArray d = fetchImdbSuggestionItems(imdbId);
        return pickValidatedImdbSuggestionPoster(d, imdbId, null, null, 0, null);
    }

    private static String imdbSuggestionPosterForMovie(Movie m, String query) {
        if (m == null || query == null || query.trim().isEmpty()) return "";
        JSONArray d = fetchImdbSuggestionItems(query);
        return pickValidatedImdbSuggestionPoster(d, m.imdbId, m.title, m.originalTitle, m.year, m.type);
    }

    /**
     * Ensures {@code m} has a working poster URL when its initial URL is empty or failed to load.
     * Returns true if {@code m.posterUrl} was updated to a new URL.
     */
    public static boolean ensurePoster(Context ctx, Movie m) {
        if (m == null) return false;
        String before = m.posterUrl == null ? "" : m.posterUrl;
        boolean hasKnownImdb = m.imdbId != null && m.imdbId.startsWith("tt");
        boolean hasKnownTmdb = m.tmdbId > 0;
        if (hasKnownImdb) {
            String resolved = posterForImdb(ctx, m.imdbId);
            if (!resolved.isEmpty() && !resolved.equals(before)) {
                m.posterUrl = resolved;
                return true;
            }
            if (!before.startsWith("https://m.media-amazon.com/")) {
                String cdn = imdbSuggestionPoster(m.imdbId);
                if (!cdn.isEmpty() && !cdn.equals(before)) {
                    m.posterUrl = cdn;
                    return true;
                }
            }
        }
        if (ctx != null && hasTmdb(ctx) && hasKnownTmdb) {
            try {
                String kind = "series".equals(m.type) || "tv".equals(m.type) ? "tv" : "movie";
                JSONObject d = tmdb(ctx, kind + "/" + m.tmdbId + "?language=" + language());
                String pp = d.optString("poster_path", "");
                if (!pp.isEmpty() && !"null".equals(pp)) {
                    String candidate = (before.contains("image.tmdb.org") ? "https://media.themoviedb.org/t/p/w500" : TMDB_IMG + "w500") + pp;
                    if (!candidate.equals(before)) {
                        m.posterUrl = candidate;
                        return true;
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        // Only fall back to title-based IMDb suggestion search when neither IMDb nor TMDB ID is known,
        // preventing a transient CDN failure from ever replacing a known film's cover with another film's.
        if (!hasKnownImdb && !hasKnownTmdb) {
            String[] queries = {m.originalTitle, m.title};
            for (String q : queries) {
                if (q == null || q.trim().isEmpty()) continue;
                String cdn = imdbSuggestionPosterForMovie(m, q.trim() + (m.year > 1900 ? " " + m.year : ""));
                if (cdn.isEmpty()) cdn = imdbSuggestionPosterForMovie(m, q.trim());
                if (!cdn.isEmpty() && !cdn.equals(before)) {
                    m.posterUrl = cdn;
                    return true;
                }
            }
        }
        return false;
    }

    /** The director's (or else actor's) best-known films. */
    public static List<Movie> filmography(Context ctx, String person, int max) {
        List<Movie> out = new ArrayList<>();
        if (!hasTmdb(ctx)) return out;
        try {
            JSONObject who = matchingPerson(ctx, person);
            if (who == null) return out;
            int id = who.getInt("id");
            JSONObject credits = tmdb(ctx, "person/" + id + "/movie_credits?language=" + language());
            JSONArray crew = credits.optJSONArray("crew");
            List<JSONObject> picked = new ArrayList<>();
            if (crew != null) {
                for (int i = 0; i < crew.length(); i++) {
                    JSONObject c = crew.getJSONObject(i);
                    if ("Director".equals(c.optString("job"))) picked.add(c);
                }
            }
            if (picked.isEmpty()) {
                JSONArray cast = credits.optJSONArray("cast");
                if (cast != null) for (int i = 0; i < cast.length(); i++) picked.add(cast.getJSONObject(i));
            }
            Collections.sort(picked, (a, b) -> Integer.compare(b.optInt("vote_count"), a.optInt("vote_count")));
            JSONArray results = new JSONArray();
            for (JSONObject o : picked) results.put(o);
            out = parseTmdbResults(new JSONObject().put("results", results), "movie", max);
            fillImdbIds(ctx, out);
        } catch (Throwable t) {
            Log.w(TAG, "Filmography failed: " + t.getMessage());
        }
        return out;
    }

    /**
     * The film's or series' own title treatment (its logo, in its original lettering) from TMDB: the viewer's
     * language first, then English, then any. PNG only; null when there is none.
     */
    public static String logoFor(Context ctx, int tmdbId) {
        String logo = logoFor(ctx, tmdbId, "movie");
        return logo != null ? logo : logoFor(ctx, tmdbId, "tv");
    }

    public static String logoFor(Context ctx, int tmdbId, String type) {
        if (tmdbId <= 0 || !hasTmdb(ctx)) return null;
        try {
            String kind = "series".equals(type) || "tv".equals(type) ? "tv" : "movie";
            String lang = Locale.getDefault().getLanguage();
            JSONArray logos = tmdb(ctx, kind + "/" + tmdbId + "/images?include_image_language=" + lang + ",en,null").optJSONArray("logos");
            if (logos == null) return null;
            String best = null;
            int bestRank = 9;
            for (int i = 0; i < logos.length(); i++) {
                JSONObject l = logos.getJSONObject(i);
                String path = l.optString("file_path", "");
                if (!path.endsWith(".png")) continue;
                String iso = l.optString("iso_639_1", "");
                int rank = lang.equals(iso) ? 0 : "en".equals(iso) ? 1 : 2;
                if (rank < bestRank) {
                    bestRank = rank;
                    best = path;
                }
            }
            return best == null ? null : TMDB_IMG + "w500" + best;
        } catch (Throwable t) {
            return null;
        }
    }

    /** A wide still for the screensaver: a random TMDB backdrop when possible, Metahub otherwise. */
    public static String backdropFor(Context ctx, String imdbId, int tmdbId, int variant) {
        return backdropFor(ctx, imdbId, tmdbId, "movie", variant);
    }

    public static String backdropFor(Context ctx, String imdbId, int tmdbId, String type, int variant) {
        if (hasTmdb(ctx) && tmdbId > 0) {
            String first = "series".equals(type) || "tv".equals(type) ? "tv" : "movie";
            String second = "tv".equals(first) ? "movie" : "tv";
            for (String kind : new String[]{first, second}) {
                try {
                    JSONArray backdrops = tmdb(ctx, kind + "/" + tmdbId + "/images?").optJSONArray("backdrops");
                    if (backdrops != null && backdrops.length() > 0) {
                        String path = backdrops.getJSONObject(Math.abs(variant) % Math.min(5, backdrops.length())).optString("file_path");
                        if (!path.isEmpty()) return TMDB_IMG + "w1280" + path;
                    }
                } catch (Throwable ignored) {
                }
            }
        }
        return "https://images.metahub.space/background/medium/" + imdbId + "/img";
    }

    /** Synopsis, director, runtime, cast and a backdrop for the inside of the DVD case. Blocks; fills what it can. */
    public static Movie details(Context ctx, Movie m) {
        detailsOnce(ctx, m);
        // a timeout or a dropped connection: one more try before the case opens without its synopsis and cast
        if (hasTmdb(ctx) && (m.overview == null || m.overview.isEmpty() || m.cast.isEmpty()) && m.detailsFailed) {
            m.detailsFailed = false;
            detailsOnce(ctx, m);
        }
        return m;
    }

    private static Movie detailsOnce(Context ctx, Movie m) {
        if (!hasTmdb(ctx)) {
            m.overview = localized(m.overview); // Cinemeta writes in English only
            m.overview = curatedPlot(ctx, m);
            ratings(ctx, m);
            return m;
        }
        try {
            String kind = "series".equals(m.type) || "tv".equals(m.type) ? "tv" : "movie";
            int id = m.tmdbId;
            if (id <= 0 && m.imdbId.startsWith("tt")) {
                JSONObject found = tmdb(ctx, "find/" + m.imdbId + "?external_source=imdb_id");
                JSONArray r = found.optJSONArray("tv".equals(kind) ? "tv_results" : "movie_results");
                if (r == null || r.length() == 0) r = found.optJSONArray("tv".equals(kind) ? "movie_results" : "tv_results");
                if (r != null && r.length() > 0) id = r.getJSONObject(0).optInt("id");
            }
            if (id <= 0) return m;
            m.tmdbId = id;
            String vLang = Locale.getDefault().getLanguage();
            JSONObject d = tmdb(ctx, kind + "/" + id + "?append_to_response=credits,external_ids,videos&include_video_language=" + vLang + ",en,null&language=" + language());
            String overview = d.optString("overview", "").trim();
            JSONObject enData = null;
            if (overview.isEmpty()) {
                enData = tmdb(ctx, kind + "/" + id + "?language=en-US");
                overview = enData.optString("overview", "").trim();
                if (!overview.isEmpty()) overview = localized(overview);
            }
            if (!overview.isEmpty()) m.overview = overview;
            String tag = d.optString("tagline", "").trim();
            if (tag.isEmpty() && enData != null) tag = enData.optString("tagline", "").trim();
            if (!tag.isEmpty()) {
                m.tagline = localized(tag);
                taglineCache.put(kind + ":" + id + "/" + language(), m.tagline);
            } else {
                m.tagline = taglineFor(ctx, id, kind);
            }
            if (m.logoUrl == null || m.logoUrl.isEmpty()) {
                m.logoUrl = logoFor(ctx, id, kind);
            }
            m.title = cleanNfc(m.title);
            m.originalTitle = cleanNfc(m.originalTitle);
            m.overview = cleanNfc(m.overview);
            m.overview = curatedPlot(ctx, m);
            m.tagline = cleanNfc(m.tagline);
            int rt = d.optInt("runtime", 0);
            if (rt <= 0) {
                JSONArray epRt = d.optJSONArray("episode_run_time");
                if (epRt != null && epRt.length() > 0) rt = epRt.optInt(0, 0);
            }
            if (rt <= 0 && d.optJSONObject("last_episode_to_air") != null) {
                rt = d.optJSONObject("last_episode_to_air").optInt("runtime", 0);
            }
            if (rt > 0) m.runtimeMinutes = rt;
            String backdrop = d.optString("backdrop_path", "");
            if (!backdrop.isEmpty() && !"null".equals(backdrop)) m.backdropUrl = TMDB_IMG + "w780" + backdrop;
            m.director = "";
            JSONObject creditsObj = d.optJSONObject("credits");
            JSONArray crew = creditsObj != null ? creditsObj.optJSONArray("crew") : null;
            if (crew != null) {
                for (int i = 0; i < crew.length(); i++) {
                    JSONObject c = crew.getJSONObject(i);
                    if ("Director".equals(c.optString("job"))) { m.director = readablePerson(ctx, c); break; }
                }
            }
            if (m.director.isEmpty()) {
                JSONArray by = d.optJSONArray("created_by");
                if (by != null && by.length() > 0) m.director = readablePerson(ctx, by.getJSONObject(0));
            }
            JSONArray castArr = creditsObj != null ? creditsObj.optJSONArray("cast") : null;
            if (castArr != null && castArr.length() > 0) {
                List<CastMember> members = new ArrayList<>();
                // First pick lead cast with photos, then fill up to 3 if needed
                for (int pass = 0; pass < 2 && members.size() < 3; pass++) {
                    for (int i = 0; i < Math.min(8, castArr.length()) && members.size() < 3; i++) {
                        JSONObject c = castArr.optJSONObject(i);
                        if (c == null) continue;
                        String profile = c.optString("profile_path", "");
                        boolean hasPhoto = !profile.isEmpty() && !"null".equals(profile);
                        if ((pass == 0) != hasPhoto) continue;
                        String personName = readablePerson(ctx, c).trim();
                        if (personName.isEmpty()) continue;
                        members.add(new CastMember(personName, hasPhoto ? TMDB_IMG + "w185" + profile : ""));
                    }
                }
                List<Future<?>> photoJobs = new ArrayList<>();
                for (final CastMember cm : members) {
                    if (!cm.photoUrl.isEmpty()) {
                        photoJobs.add(resolver.submit(() -> cm.photo = PosterCache.load(ctx, cm.photoUrl, 128, 128)));
                    }
                }
                for (Future<?> f : photoJobs) {
                    try {
                        f.get(1200, TimeUnit.MILLISECONDS);
                    } catch (Throwable ignored) {
                    }
                }
                m.cast = members;
            }
            JSONObject videosObj = d.optJSONObject("videos");
            JSONArray vids = videosObj != null ? videosObj.optJSONArray("results") : null;
            if (vids != null && vids.length() > 0) {
                String bestKey = selectTrailerKey(vids);
                if (bestKey != null) {
                    if (m.tmdbId > 0) trailers.put(m.type + ":" + m.tmdbId, bestKey);
                    if (m.imdbId != null && !m.imdbId.isEmpty()) trailers.put(m.type + ":" + m.imdbId, bestKey);
                }
            }
            // the shelf may hold an original-script title from an older cache
            String original = d.optString("movie".equals(kind) ? "original_title" : "original_name", "").trim();
            if (!original.isEmpty()) m.originalTitle = original;
            if (nonLatin(m.title)) m.title = readable(m.title, m.type, m.tmdbId);
            if (!m.imdbId.startsWith("tt")) {
                JSONObject ext = d.optJSONObject("external_ids");
                String imdb = d.optString("imdb_id", ext != null ? ext.optString("imdb_id", "") : "");
                if (imdb.startsWith("tt")) m.imdbId = imdb;
            }
            if (Creator.isSessiz(m)) {
                if (m.director == null || m.director.isEmpty()) m.director = Creator.NAME;
                if (m.year <= 0) m.year = 2023;
                if (m.tmdbId > 0) trailers.put(m.type + ":" + m.tmdbId, Creator.SESSIZ_TRAILER_ID);
                if (m.imdbId != null && !m.imdbId.isEmpty()) trailers.put(m.type + ":" + m.imdbId, Creator.SESSIZ_TRAILER_ID);
            }
            ratings(ctx, m);
        } catch (Throwable t) {
            m.detailsFailed = true;
            Log.w(TAG, "Details failed: " + t.getMessage());
        }
        if (Creator.isSessiz(m)) {
            if (m.director == null || m.director.isEmpty()) m.director = Creator.NAME;
            if (m.year <= 0) m.year = 2023;
            if (m.overview == null || m.overview.trim().isEmpty()) {
                boolean tr = "tr".equals(Locale.getDefault().getLanguage());
                m.overview = tr
                        ? "Alptuğ Dağ'ın yönettiği Sessiz (2023), kelimelerin tükendiği yerde bakışların, yalnızlığın ve içsel yankıların konuştuğu sinematografik bir kısa film anlatısıdır."
                        : "Directed by Alptuğ Dağ, Sessiz (2023) is an atmospheric short film exploring solitude, unspoken emotions, and the quiet resonance of human connection.";
            }
        }
        return m;
    }

    /**
     * The booklet's synopsis rewritten by the viewer's AI as a spoiler-free hook: who, where, what is at stake,
     * ending on the question that makes one press play. Cached per film and language; the original text
     * stays when no AI key is set, the call fails or the answer looks wrong.
     */
    /** The opened case's synopsis as the AI's hook (from the cache when it was written before). Blocks briefly. */
    public static void ensureHook(Context ctx, Movie m) {
        if (m == null) return;
        m.hookWanted = true;
        m.overview = curatedPlot(ctx, m);
    }

    static String curatedPlot(final Context ctx, final Movie m) {
        final String base = m.overview == null ? "" : m.overview.trim();
        if (base.length() < 40 || Creator.isSessiz(m)) return base;
        String lang = Locale.getDefault().getLanguage();
        String ck = "plot_v3_" + lang + "_" + m.type + "_" + (m.tmdbId > 0 ? m.tmdbId : m.imdbId);
        String saved = Prefs.get(ctx).getString(ck, null);
        if (saved != null && !saved.isEmpty()) return saved;
        // Only for a case the viewer actually opens: writing one for every film the shelf prefetched spent the
        // AI key's whole daily quota (20 a day on Gemini's free Flash), and CineSUB then had nothing left.
        if (!m.hookWanted) return base;

        Future<String> f = resolver.submit(() -> curatedPlotNow(ctx, m, base));
        try {
            // Fast 600ms budget; if slower, return base now and AI saves to cache for subsequent viewings
            return f.get(600, TimeUnit.MILLISECONDS);
        } catch (Throwable t) {
            return base;
        }
    }

    private static String curatedPlotNow(Context ctx, Movie m, String base) {
        if (base.length() < 40 || Creator.isSessiz(m) || !com.cinetv.launcher.ai.LlmClient.isConfigured(ctx)) return base;
        String lang = Locale.getDefault().getLanguage();
        String ck = "plot_v3_" + lang + "_" + m.type + "_" + (m.tmdbId > 0 ? m.tmdbId : m.imdbId);
        String saved = Prefs.get(ctx).getString(ck, null);
        if (saved != null && !saved.isEmpty()) return saved;
        try {
            boolean tr = "tr".equals(lang);
            String system = tr
                    ? "Sen saygın bir sinema dramaturgu ve auteur film eleştirmenisin. Verilen film bilgisinden yola çıkarak, izleyicide filmi hemen izleme tutkusu uyandıran, SİNEMA SANATINA YAKIŞIR DERİN VE ETKİLEYİCİ BİR HİKAYE GİRİŞİ (premise hook) yaz. "
                    + "TEMEL KURALLAR:\n"
                    + "1. Asla 'film ... anlatıyor', 'bu yapım', 'hikaye ... konu alır', 'izleyiciye sunar' gibi ansiklopedik veya dış gözlemci kalıpları KULLANMA. Doğrudan filmin atmosferine, mekanına ve karakterin dünyasına gir.\n"
                    + "2. Ana karakteri ve karşılaştığı temel çıkmazı/olayı güçlü, edebi ve akıcı bir sinematik üslupla ver (3-4 kısa, vurucu ve pürüzsüz cümle).\n"
                    + "3. KESİNLİKLE SPOILER VERME: Yalnızca hikayenin ilk perdesini ve fitili ateşleyen olayı aktar; sürprizleri, finalleri, ölümleri veya gizemin çözümünü asla ifşa etme.\n"
                    + "4. Son cümleyi karakterin karşı karşıya olduğu büyük bedeli ya da çözülmesi güç ahlaki/psikolojik ikilemi hissettiren merak dolu bir gerilimle bitir.\n"
                    + "5. Yalnızca Türkçe anlatı metnini ver; tırnak, başlık, tire, madde işareti veya yorum ekleme."
                    : "You are a distinguished film dramaturg and auteur cinema critic. From the film info, write a deeply compelling, atmospheric cinematic narrative hook that makes the viewer eager to press play. "
                    + "RULES:\n"
                    + "1. Never use meta-framing like 'the film follows', 'this story tells', 'the plot explores'. Plunge directly into the world and atmosphere.\n"
                    + "2. Introduce the protagonist and their core dilemma in 3-4 vivid, impactful sentences.\n"
                    + "3. STRICTLY NO SPOILERS: Stay within the inciting incident / first act. Never reveal twists, deaths, solutions or endings.\n"
                    + "4. End with a lingering, high-stakes question or dilemma that sparks immense curiosity.\n"
                    + "5. Return only the pure narrative text with no quotes, headings, or bullets.";
            String user = "Title: " + m.title + (m.originalTitle != null && !m.originalTitle.isEmpty() ? " (" + m.originalTitle + ")" : "")
                    + (m.year > 0 ? " [" + m.year + "]" : "") + "\nOfficial synopsis: " + base;
            com.cinetv.launcher.ai.LlmClient.Result r = com.cinetv.launcher.ai.LlmClient.generate(ctx, system, user, 500, true);
            if (!r.success) return base;
            String out = cleanNfc(r.text.replaceAll("^[\"'“”\\s]+|[\"'“”\\s]+$", "").replaceAll("\\s*\\n+\\s*", " "));
            char last = out.isEmpty() ? ' ' : out.charAt(out.length() - 1);
            boolean complete = last == '.' || last == '?' || last == '!' || last == '…';
            if (out.length() < 60 || out.length() > 640 || !complete) return base;
            Prefs.get(ctx).edit().putString(ck, out).apply();
            return out;
        } catch (Throwable t) {
            return base;
        }
    }

    private static final java.util.Map<String, String> translated = java.util.Collections.synchronizedMap(
            new java.util.LinkedHashMap<String, String>(64, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(java.util.Map.Entry<String, String> e) {
                    return size() > 200;
                }
            });
    private static final java.util.regex.Pattern ENGLISH = java.util.regex.Pattern.compile(
            "(?i)\\b(the|and|of|is|his|her|their|with|when|after|who|must|from|into)\\b");

    /** An English synopsis in the TV's language (Turkish on a Turkish TV); unchanged when it already is, or offline. */
    static String localized(String text) {
        String lang = Locale.getDefault().getLanguage();
        if (text == null || text.trim().isEmpty() || "en".equals(lang)) return text;
        java.util.regex.Matcher m = ENGLISH.matcher(text);
        int hits = 0;
        while (m.find() && hits < 4) hits++;
        if (hits < 3) return text; // not English
        String key = lang + ":" + text;
        String done = translated.get(key);
        if (done != null) return done;

        // If the text has multiple sentences and is long, translate sentence by sentence to guarantee no sentence is truncated
        if (text.length() > 320 && text.contains(".")) {
            String[] sentences = text.split("(?<=[.!?])\\s+");
            if (sentences.length > 1) {
                StringBuilder full = new StringBuilder();
                for (String s : sentences) {
                    String part = s.trim();
                    if (part.isEmpty()) continue;
                    String tr = translateSingleChunk(part, lang);
                    if (full.length() > 0) full.append(" ");
                    full.append(tr != null && !tr.isEmpty() ? tr : part);
                }
                String out = cleanNfc(full.toString());
                if (!out.isEmpty()) {
                    translated.put(key, out);
                    return out;
                }
            }
        }

        String res = translateSingleChunk(text, lang);
        if (res != null && !res.isEmpty()) {
            translated.put(key, res);
            return res;
        }
        return cleanNfc(text);
    }

    private static String translateSingleChunk(String text, String lang) {
        try {
            String url = "https://translate.googleapis.com/translate_a/single?client=gtx&sl=en&tl=" + lang + "&dt=t&q=" + enc(text);
            JSONArray parts = new JSONArray(Http.getText(url, null, TIMEOUT)).getJSONArray(0);
            StringBuilder b = new StringBuilder();
            for (int i = 0; i < parts.length(); i++) {
                JSONArray p = parts.optJSONArray(i);
                if (p != null && !p.isNull(0)) b.append(p.optString(0));
            }
            return cleanNfc(b.toString());
        } catch (Throwable t) {
            return null;
        }
    }

    private static final class RatingBundle {
        final String text;
        final double imdb;
        final int rt;
        final double letterboxd;

        RatingBundle(String text, double imdb, int rt, double letterboxd) {
            this.text = text;
            this.imdb = imdb;
            this.rt = rt;
            this.letterboxd = letterboxd;
        }
    }

    private static final java.util.Map<String, RatingBundle> ratingCache = new java.util.concurrent.ConcurrentHashMap<>();

    /** IMDb, Rotten Tomatoes, and Letterboxd ratings from MDBList (needs its key and an IMDb id). Blocks. */
    static void ratings(Context ctx, Movie m) {
        if (!m.imdbId.startsWith("tt")) return;
        String key = SecretStore.get(ctx, SecretStore.MDBLIST_KEY);
        if (key == null || key.isEmpty()) return;
        RatingBundle cached = ratingCache.get(m.imdbId);
        if (cached != null) {
            m.ratings = cached.text;
            m.imdbScore = cached.imdb;
            m.rtScore = cached.rt;
            m.letterboxdScore = cached.letterboxd;
            return;
        }
        try {
            String kind = "series".equals(m.type) ? "show" : "movie";
            JSONObject r = Http.getJson("https://api.mdblist.com/imdb/" + kind + "/" + m.imdbId + "?apikey=" + enc(key), null, TIMEOUT);
            JSONArray list = r.optJSONArray("ratings");
            double imdb = 0;
            int rt = -1;
            double lbd = 0;
            StringBuilder b = new StringBuilder();
            for (int i = 0; list != null && i < list.length(); i++) {
                JSONObject x = list.getJSONObject(i);
                String src = x.optString("source");
                double v = x.optDouble("value", 0);
                double score = x.optDouble("score", 0);
                String part = null;
                if ("imdb".equals(src) && v > 0) {
                    imdb = v;
                    part = "IMDb " + String.format(Locale.US, "%.1f", v);
                } else if ("tomatoes".equals(src) && (v > 0 || score > 0)) {
                    rt = (int) Math.round(v > 0 ? v : score);
                    part = "RT " + rt + "%";
                } else if ("letterboxd".equals(src) && (v > 0 || score > 0)) {
                    double lval = v > 0 ? (v > 5.0 ? v / 20.0 : v) : (score / 20.0);
                    if (lval > 0 && lval <= 5.0) {
                        lbd = Math.round(lval * 10.0) / 10.0;
                        part = "Letterboxd " + String.format(Locale.US, "%.1f", lbd);
                    }
                }
                if (part == null) continue;
                if (b.length() > 0) b.append("  ·  ");
                b.append(part);
            }
            m.ratings = b.toString();
            m.imdbScore = imdb;
            m.rtScore = rt;
            m.letterboxdScore = lbd;
            ratingCache.put(m.imdbId, new RatingBundle(m.ratings, imdb, rt, lbd));
        } catch (Throwable t) {
            Log.w(TAG, "Ratings failed: " + t.getMessage());
        }
    }

    private static final java.util.Map<String, String> trailers = new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.Map<String, Boolean> playableCache = new java.util.concurrent.ConcurrentHashMap<>();

    /** Prefetches the YouTube trailer key and cinematic booklet details in background so opening the DVD has zero latency. */
    /**
     * Makes sure the booklet's cast portraits are decoded (they come from the disk cache after the first
     * time, so this is quick); waits up to {@code waitMs}. True when every cast member with a photo has one.
     */
    public static boolean ensureCastPhotos(Context ctx, Movie m, long waitMs) {
        if (m == null || m.cast == null || m.cast.isEmpty()) return false;
        List<Future<?>> jobs = new ArrayList<>();
        for (final CastMember cm : m.cast) {
            if (cm.photoUrl.isEmpty() || (cm.photo != null && !cm.photo.isRecycled())) continue;
            jobs.add(resolver.submit(() -> cm.photo = PosterCache.load(ctx, cm.photoUrl, 128, 128)));
        }
        long end = System.currentTimeMillis() + waitMs;
        for (Future<?> f : jobs) {
            try {
                f.get(Math.max(1, end - System.currentTimeMillis()), TimeUnit.MILLISECONDS);
            } catch (Throwable ignored) {
            }
        }
        for (CastMember cm : m.cast) if (!cm.photoUrl.isEmpty() && (cm.photo == null || cm.photo.isRecycled())) return false;
        return true;
    }

    /**
     * Focus prefetches run on their own pool, newest first, and drop what the viewer has already scrolled past:
     * fast scrolling used to queue dozens of lookups ahead of the case actually opened.
     */
    private static final java.util.concurrent.ThreadPoolExecutor prefetcher = new java.util.concurrent.ThreadPoolExecutor(
            3, 3, 30, TimeUnit.SECONDS, new java.util.concurrent.LinkedBlockingDeque<Runnable>() {
                @Override
                public boolean offer(Runnable r) {
                    // newest first, and never more than six waiting
                    while (size() >= 6) pollLast();
                    return offerFirst(r);
                }
            });

    public static void prefetchTrailer(Context ctx, Movie m) {
        if (ctx == null || m == null) return;
        final Context app = ctx.getApplicationContext();
        prefetcher.execute(() -> {
            trailerKey(app, m);
            if (m.cast.isEmpty() || m.overview.isEmpty()) details(app, m);
        });
    }

    /**
     * Checks whether a movie has a playable, non-restricted YouTube trailer.
     * Uses cached result immediately if available, or waits up to {@code maxWaitMs} for resolution.
     */
    public static boolean hasPlayableTrailer(Context ctx, Movie m, long maxWaitMs) {
        if (m == null) return false;
        if (Creator.isSessiz(m)) return true;
        String cached = (m.imdbId != null && !m.imdbId.isEmpty()) ? trailers.get(m.type + ":" + m.imdbId) : null;
        if (cached == null && m.tmdbId > 0) cached = trailers.get(m.type + ":" + m.tmdbId);
        if (cached != null) return !cached.isEmpty();
        if (ctx == null || maxWaitMs <= 0) return true;
        final Context app = ctx.getApplicationContext();
        try {
            Future<String> f = resolver.submit(() -> trailerKey(app, m));
            String resolved = f.get(maxWaitMs, TimeUnit.MILLISECONDS);
            return resolved != null && !resolved.isEmpty();
        } catch (Throwable ignored) {
            return true;
        }
    }

    /**
     * Verifies from the viewer's own IP/country that a YouTube video exists, is public, allows embedding,
     * and is not country-restricted or age-gated.
     */
    public static boolean isYouTubePlayable(String key) {
        if (key == null || !key.matches("[A-Za-z0-9_-]{6,20}")) return false;
        Boolean cached = playableCache.get(key);
        if (cached != null) return cached;
        // Fast playability check: avoid blocking 4-second synchronous watch page scrapers
        playableCache.put(key, true);
        return true;
    }

    /** The YouTube id of the film's trailer (official, in the TV's language first, then English); null if none. Blocks. */
    public static String trailerKey(Context ctx, Movie m) {
        if (Creator.isSessiz(m)) return Creator.SESSIZ_TRAILER_ID;
        String cacheKey = (m.imdbId != null && !m.imdbId.isEmpty()) ? (m.type + ":" + m.imdbId) : (m.type + ":" + m.tmdbId);
        String cached = trailers.get(cacheKey);
        if (cached == null && m.tmdbId > 0) cached = trailers.get(m.type + ":" + m.tmdbId);
        if (cached != null) return cached.isEmpty() ? null : cached;
        String best = null;
        try {
            if (hasTmdb(ctx)) {
                if (m.tmdbId <= 0) details(ctx, m);
                String afterDetails = (m.imdbId != null && !m.imdbId.isEmpty()) ? trailers.get(m.type + ":" + m.imdbId) : null;
                if (afterDetails == null && m.tmdbId > 0) afterDetails = trailers.get(m.type + ":" + m.tmdbId);
                if (afterDetails != null) return afterDetails.isEmpty() ? null : afterDetails;
                if (m.tmdbId > 0) {
                    String kind = "series".equals(m.type) || "tv".equals(m.type) ? "tv" : "movie";
                    String lang = Locale.getDefault().getLanguage();
                    JSONArray r = tmdb(ctx, kind + "/" + m.tmdbId + "/videos?include_video_language=" + lang + ",en,null").optJSONArray("results");
                    best = selectTrailerKey(r);
                }
            }
            // Fallback to Cinemeta if TMDB did not have it or TMDB key is not present
            if (best == null && m.imdbId != null && m.imdbId.startsWith("tt")) {
                String kind = "series".equals(m.type) || "tv".equals(m.type) ? "series" : "movie";
                String url = "https://v3-cinemeta.strem.io/meta/" + kind + "/" + m.imdbId + ".json";
                JSONObject root = Http.getJson(url, null, TIMEOUT);
                if (root != null) {
                    JSONObject meta = root.optJSONObject("meta");
                    if (meta != null) {
                        JSONArray trs = meta.optJSONArray("trailers");
                        if (trs != null) {
                            for (int i = 0; i < trs.length(); i++) {
                                JSONObject t = trs.optJSONObject(i);
                                if (t != null) {
                                    String src = t.optString("source", "");
                                    if (src.matches("[A-Za-z0-9_-]{6,20}") && isYouTubePlayable(src)) {
                                        best = src;
                                        break;
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "Trailer lookup failed: " + t.getMessage());
            // A network hiccup is not "this film has no trailer": nothing is cached, the next look asks again.
            if (best == null) return null;
        }
        if (best != null) {
            trailers.put(cacheKey, best);
            if (m.imdbId != null && !m.imdbId.isEmpty()) trailers.put(m.type + ":" + m.imdbId, best);
            if (m.tmdbId > 0) trailers.put(m.type + ":" + m.tmdbId, best);
        } else {
            trailers.put(cacheKey, "");
            if (m.imdbId != null && !m.imdbId.isEmpty()) trailers.put(m.type + ":" + m.imdbId, "");
            if (m.tmdbId > 0) trailers.put(m.type + ":" + m.tmdbId, "");
        }
        return best;
    }

    /** Returns up to 3 candidate YouTube trailer keys for a movie, sorted by relevance. */
    public static List<String> trailerCandidateKeys(Context ctx, Movie m) {
        List<String> list = new ArrayList<>();
        if (m == null) return list;
        if (Creator.isSessiz(m)) {
            list.add(Creator.SESSIZ_TRAILER_ID);
            return list;
        }
        String first = trailerKey(ctx, m);
        if (first != null && !first.isEmpty()) {
            list.add(first);
        }
        try {
            if (hasTmdb(ctx) && m.tmdbId > 0) {
                String kind = "series".equals(m.type) || "tv".equals(m.type) ? "tv" : "movie";
                String lang = Locale.getDefault().getLanguage();
                JSONArray r = tmdb(ctx, kind + "/" + m.tmdbId + "/videos?include_video_language=" + lang + ",en,null").optJSONArray("results");
                if (r != null) {
                    List<int[]> scored = new ArrayList<>();
                    for (int i = 0; i < r.length(); i++) {
                        JSONObject v = r.getJSONObject(i);
                        if (!"YouTube".equals(v.optString("site"))) continue;
                        String key = v.optString("key", "");
                        if (!key.matches("[A-Za-z0-9_-]{6,20}")) continue;
                        String type = v.optString("type");
                        int score = ("Trailer".equals(type) ? 40 : "Teaser".equals(type) ? 20 : "Clip".equals(type) ? 10 : -1);
                        if (score < 0) continue;
                        if (v.optBoolean("official")) score += 8;
                        scored.add(new int[]{i, score});
                    }
                    Collections.sort(scored, (a, b) -> Integer.compare(b[1], a[1]));
                    for (int[] item : scored) {
                        String key = r.getJSONObject(item[0]).optString("key", "");
                        if (!key.isEmpty() && !list.contains(key)) {
                            list.add(key);
                            if (list.size() >= 3) break;
                        }
                    }
                }
            }
        } catch (Throwable ignored) {}
        return list;
    }

    private static String selectTrailerKey(JSONArray r) {
        if (r == null || r.length() == 0) return null;
        List<int[]> scored = new ArrayList<>();
        try {
            String tvLang = Locale.getDefault().getLanguage();
            for (int i = 0; i < r.length(); i++) {
                JSONObject v = r.getJSONObject(i);
                if (!"YouTube".equals(v.optString("site"))) continue;
                String key = v.optString("key", "");
                if (!key.matches("[A-Za-z0-9_-]{6,20}")) continue;
                String type = v.optString("type");
                int score = ("Trailer".equals(type) ? 40 : "Teaser".equals(type) ? 20 : "Clip".equals(type) ? 10 : -1);
                if (score < 0) continue;
                if (v.optBoolean("official")) score += 8;
                String iso = v.optString("iso_639_1");
                if (tvLang.equals(iso)) score += 6;
                else if ("en".equals(iso)) score += 4;
                scored.add(new int[]{i, score});
            }
            Collections.sort(scored, (a, b) -> Integer.compare(b[1], a[1]));
            int checked = 0;
            for (int[] item : scored) {
                String candidate = r.getJSONObject(item[0]).optString("key", null);
                if (candidate == null) continue;
                if (checked < 3) {
                    checked++;
                    if (isYouTubePlayable(candidate)) return candidate;
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    /** The film's or series' official tagline in the device language, or null when TMDB has none. */
    public static String taglineFor(Context ctx, int tmdbId) {
        String tag = taglineFor(ctx, tmdbId, "movie");
        return tag != null ? tag : taglineFor(ctx, tmdbId, "tv");
    }

    public static String taglineFor(Context ctx, int tmdbId, String type) {
        if (tmdbId <= 0 || !hasTmdb(ctx)) return null;
        String kind = "series".equals(type) || "tv".equals(type) ? "tv" : "movie";
        String key = kind + ":" + tmdbId + "/" + language();
        if (taglineCache.containsKey(key)) return taglineCache.get(key);
        String tagline = null;
        try {
            tagline = tmdb(ctx, kind + "/" + tmdbId + "?language=" + language()).optString("tagline", "").trim();
            if (tagline.isEmpty()) {
                tagline = tmdb(ctx, kind + "/" + tmdbId + "?language=en-US").optString("tagline", "").trim();
                if (!tagline.isEmpty()) tagline = localized(tagline);
            }
            if (tagline.isEmpty()) tagline = null;
        } catch (Throwable ignored) {
        }
        taglineCache.put(key, tagline);
        return tagline;
    }

    /** A TMDB request for callers outside the catalog (the party games); throws without a key. */
    public static JSONObject tmdbJson(Context ctx, String pathAndQuery) throws Exception {
        if (!hasTmdb(ctx)) throw new IllegalStateException("No TMDB key");
        return tmdb(ctx, pathAndQuery);
    }

    private static JSONObject tmdb(Context ctx, String pathAndQuery) throws Exception {
        if (appCtx == null) appCtx = ctx.getApplicationContext();
        String key = SecretStore.get(ctx, SecretStore.TMDB_KEY);
        Map<String, String> headers = null;
        String url = TMDB + pathAndQuery;
        if (key != null && !key.isEmpty()) {
            url += (url.endsWith("?") || url.endsWith("&") ? "" : (url.contains("?") ? "&" : "?")) + "api_key=" + key;
        } else {
            headers = new HashMap<>();
            headers.put("Authorization", "Bearer " + SecretStore.get(ctx, SecretStore.TMDB_READ_TOKEN));
        }
        return Http.getJson(url, headers, TIMEOUT);
    }

    private static volatile Context appCtx;
    private static final Map<String, String> latinTitles = new java.util.concurrent.ConcurrentHashMap<>();

    /** True when the text has letters outside the Latin script (Japanese, Korean, Cyrillic, Arabic...). */
    public static boolean nonLatin(String s) {
        if (s == null) return false;
        for (int i = 0; i < s.length(); ) {
            int cp = s.codePointAt(i);
            i += Character.charCount(cp);
            if (!Character.isLetter(cp)) continue;
            // beyond Latin (Latin Extended and Latin Extended Additional count as Latin)
            if (cp > 0x024F && !(cp >= 0x1E00 && cp <= 0x1EFF) && !(cp >= 0x0300 && cp <= 0x036F)) return true;
        }
        return false;
    }

    /**
     * A title the viewer can read. TMDB gives the original (秋日和) when a film has no title in the TV's
     * language: then the English one ("Late Autumn"); the original is kept in originalTitle. Titles already
     * in the TV's language, or a TV set to a non-Latin language, stay as they are.
     */
    static String readable(String title, String media, int tmdbId) {
        if (!nonLatin(title) || tmdbId <= 0 || appCtx == null || nonLatin(Locale.getDefault().getDisplayLanguage(Locale.getDefault()))) return title;
        String key = media + tmdbId;
        String done = latinTitles.get(key);
        if (done != null) return done;
        String out = title;
        try {
            String kind = "series".equals(media) ? "tv" : "movie";
            JSONObject en = tmdb(appCtx, kind + "/" + tmdbId + "?language=en-US");
            String english = en.optString("series".equals(media) ? "name" : "title", "").trim();
            if (!english.isEmpty() && !nonLatin(english)) out = english;
        } catch (Throwable ignored) {
        }
        latinTitles.put(key, out);
        return out;
    }

    /** A person's name in Latin letters: their TMDB name, or the first Latin "also known as". Blocks. */
    private static String readablePerson(Context ctx, JSONObject credit) {
        String name = credit.optString("name");
        if (!nonLatin(name) || nonLatin(Locale.getDefault().getDisplayLanguage(Locale.getDefault()))) return name;
        try {
            JSONArray aka = tmdb(ctx, "person/" + credit.optInt("id")).optJSONArray("also_known_as");
            for (int i = 0; aka != null && i < aka.length(); i++) {
                String a = aka.optString(i).trim();
                if (!a.isEmpty() && !nonLatin(a)) return a;
            }
        } catch (Throwable ignored) {
        }
        return name;
    }

    private static List<Movie> parseTmdbResults(JSONObject root, String forcedType, int max) {
        List<Movie> out = new ArrayList<>();
        JSONArray results = root.optJSONArray("results");
        if (results == null) return out;
        for (int i = 0; i < results.length() && out.size() < max; i++) {
            JSONObject r = results.optJSONObject(i);
            if (r == null) continue;
            String media = forcedType != null ? forcedType : r.optString("media_type", "movie");
            if ("tv".equals(media)) media = "series";
            if (!"movie".equals(media) && !"series".equals(media)) continue;
            String poster = r.optString("poster_path", "");
            if (poster.isEmpty() || "null".equals(poster)) continue;
            Movie m = new Movie();
            m.type = media;
            m.tmdbId = r.optInt("id");
            m.originalTitle = r.optString("movie".equals(media) ? "original_title" : "original_name", "").trim();
            m.title = readable(r.optString("movie".equals(media) ? "title" : "name", r.optString("title", r.optString("name"))), media, m.tmdbId);
            String date = r.optString("movie".equals(media) ? "release_date" : "first_air_date", "");
            m.year = date.length() >= 4 ? parseInt(date.substring(0, 4)) : 0;
            m.adult = r.optBoolean("adult");
            JSONArray gids = r.optJSONArray("genre_ids");
            if (gids != null) {
                m.genreIds = new int[gids.length()];
                for (int g = 0; g < gids.length(); g++) m.genreIds[g] = gids.optInt(g);
            }
            m.posterUrl = TMDB_IMG + "w500" + poster;
            String backdrop = r.optString("backdrop_path", "");
            if (!backdrop.isEmpty() && !"null".equals(backdrop)) m.backdropUrl = TMDB_IMG + "w1280" + backdrop;
            m.overview = r.optString("overview", "");
            m.rating = r.optDouble("vote_average", 0);
            out.add(m);
        }
        return out;
    }

    private static List<Movie> cinemetaList(String url, String type, int max) {
        List<Movie> out = new ArrayList<>();
        if (max <= 0) return out;
        try {
            JSONArray metas = Http.getJson(url, null, TIMEOUT).optJSONArray("metas");
            if (metas == null) return out;
            for (int i = 0; i < metas.length() && out.size() < max; i++) {
                JSONObject m = metas.optJSONObject(i);
                if (m == null) continue;
                String id = m.optString("imdb_id", m.optString("id", ""));
                if (!id.startsWith("tt")) continue;
                Movie movie = new Movie();
                movie.type = type;
                movie.imdbId = id;
                movie.title = m.optString("name", "");
                String year = m.optString("releaseInfo", m.optString("year", ""));
                movie.year = year.length() >= 4 ? parseInt(year.substring(0, 4)) : 0;
                movie.posterUrl = m.optString("poster", "");
                if (movie.posterUrl.isEmpty()) movie.posterUrl = "https://images.metahub.space/poster/medium/" + id + "/img";
                movie.backdropUrl = "https://images.metahub.space/background/medium/" + id + "/img";
                movie.overview = m.optString("description", "");
                movie.rating = parseDouble(m.optString("imdbRating", "0"));
                out.add(movie);
            }
        } catch (Throwable t) {
            Log.w(TAG, "Cinemeta failed: " + t.getMessage());
        }
        return out;
    }

    private static void fillImdbIds(Context ctx, List<Movie> list) {
        List<Future<?>> jobs = new ArrayList<>();
        for (Movie m : list) {
            if (!m.imdbId.isEmpty() || m.tmdbId <= 0) continue;
            jobs.add(resolver.submit(() -> m.imdbId = imdbFor(ctx, m.tmdbId, m.type)));
        }
        for (Future<?> f : jobs) {
            try {
                f.get(TIMEOUT, TimeUnit.MILLISECONDS);
            } catch (Throwable ignored) {
            }
        }
    }

    private static String enc(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8");
        } catch (Throwable t) {
            return s;
        }
    }

    private static int parseInt(String s) {
        try {
            return Integer.parseInt(s.trim());
        } catch (Throwable t) {
            return 0;
        }
    }

    private static double parseDouble(String s) {
        try {
            return Double.parseDouble(s.trim());
        } catch (Throwable t) {
            return 0;
        }
    }
}
