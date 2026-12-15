package com.cinetv.launcher.remote;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;

import com.cinetv.launcher.CinePlayerActivity;
import com.cinetv.launcher.service.AppLauncher;
import com.cinetv.launcher.service.Http;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Seamless Phone-to-TV Film & Stream Casting Engine.
 *
 * Accepts raw share-sheet text, IMDb/TMDB links, YouTube URLs, direct streams (m3u8/mp4/mpd/mkv),
 * film pages, or plain movie titles:
 *  - IMDb / TMDB links -> immediately resolved to a CineTV 3D DVD / Nuvio title
 *  - YouTube links     -> opened in TizenTube / YouTube
 *  - Direct media URLs -> played instantly with full HTTP headers (Nova -> CinePlayerActivity -> system)
 *  - Film web pages    -> sniffed ad-free, ranked best-first, and played seamlessly with live status tracking
 */
public final class CastResolver {

    public enum InputKind {
        DIRECT_STREAM,
        YOUTUBE,
        IMDB_TITLE,
        TMDB_TITLE,
        WEB_PAGE,
        SEARCH_QUERY
    }

    public static final class CastIntent {
        public final InputKind kind;
        public final String url;
        public final String imdbId;
        public final int tmdbId;
        public final String mediaType;
        public final String query;

        public CastIntent(InputKind kind, String url, String imdbId, int tmdbId, String mediaType, String query) {
            this.kind = kind;
            this.url = url != null ? url : "";
            this.imdbId = imdbId != null ? imdbId : "";
            this.tmdbId = tmdbId;
            this.mediaType = mediaType != null ? mediaType : "movie";
            this.query = query != null ? query : "";
        }
    }

    public static final class Video {
        public final String url;
        public final String label;
        /** The page the stream was found on; many film hosts refuse a stream without it. */
        public final String referrer;

        Video(String url, String label) {
            this(url, label, null);
        }

        Video(String url, String label, String referrer) {
            this.url = url;
            this.label = label;
            this.referrer = referrer;
        }
    }

    // Live cast pipeline state exposed to the phone remote via /api/cast/status
    private static volatile String statusStage = "idle";
    private static volatile String statusMessage = "";
    private static volatile int statusVideoCount = 0;
    private static volatile long statusUpdatedAt = 0L;

    public static void updateStatus(String stage, String message, int videoCount) {
        statusStage = stage != null ? stage : "idle";
        statusMessage = message != null ? message : "";
        statusVideoCount = Math.max(0, videoCount);
        statusUpdatedAt = System.currentTimeMillis();
    }

    public static JSONObject statusJson() {
        JSONObject o = new JSONObject();
        try {
            o.put("ok", true);
            o.put("stage", statusStage);
            o.put("message", statusMessage);
            o.put("videoCount", statusVideoCount);
            o.put("updatedAt", statusUpdatedAt);
        } catch (Throwable ignored) {}
        return o;
    }

    static final String UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Safari/537.36";
    private static final Pattern URL_IN_TEXT = Pattern.compile("(?i)(https?://[^\\s<>\"'\\]\\)]+)");
    private static final Pattern BARE_DOMAIN = Pattern.compile("(?i)^(?:www\\.)?[a-z0-9-]+\\.[a-z]{2,}(?:/[^\\s]*)?$");
    private static final Pattern IMDB_PATTERN = Pattern.compile("(?i)imdb\\.com/(?:[a-z]{2}/)?title/(tt\\d{6,10})");
    private static final Pattern TMDB_PATTERN = Pattern.compile("(?i)themoviedb\\.org/(movie|tv)/(\\d{1,10})");
    private static final Pattern MEDIA_EXT = Pattern.compile("(?i)\\.(m3u8|mp4|m4v|mov|webm|mkv|mpd|ts|mp3|m4a|aac|flac)(\\?|#|$)");
    private static final Pattern[] PAGE_PATTERNS = {
            Pattern.compile("(?is)<(?:video|source)[^>]+src=[\"']([^\"']+)[\"']"),
            Pattern.compile("(?is)<meta[^>]+(?:property|name)=[\"'](?:og:video(?::secure_url|:url)?|twitter:player:stream)[\"'][^>]+content=[\"']([^\"']+)[\"']"),
            Pattern.compile("(?is)<meta[^>]+content=[\"']([^\"']+)[\"'][^>]+(?:property|name)=[\"'](?:og:video(?::secure_url|:url)?|twitter:player:stream)[\"']"),
            Pattern.compile("(?is)\"contentUrl\"\\s*:\\s*\"([^\"]+)\""),
            Pattern.compile("(?is)<a[^>]+href=[\"']([^\"']+?\\.(?:m3u8|mp4|m4v|webm|mkv|mov|mpd)(?:\\?[^\"']*)?)[\"']"),
            Pattern.compile("(?i)(https?:\\\\?/\\\\?/[^\\s\"'<>()]+?\\.(?:m3u8|mp4|mpd|webm)(?:\\?[^\\s\"'<>()]*)?)")};

    private CastResolver() {}

    /**
     * Extracts a clean HTTP(S) URL from arbitrary phone share-sheet text
     * (e.g. "Bunu izle! https://www.imdb.com/title/tt0816692/?ref=ext."), stripping trailing punctuation.
     * Returns empty string when the input is a plain film title rather than a link.
     */
    public static String extractUrl(String rawInput) {
        if (rawInput == null) return "";
        String s = rawInput.trim();
        if (s.isEmpty()) return "";
        Matcher m = URL_IN_TEXT.matcher(s);
        if (m.find()) {
            String u = m.group(1);
            while (u.length() > 8 && (u.endsWith(".") || u.endsWith(",") || u.endsWith(";")
                    || u.endsWith("!") || u.endsWith(")") || u.endsWith("]"))) {
                u = u.substring(0, u.length() - 1);
            }
            return u;
        }
        if (!s.contains(" ") && BARE_DOMAIN.matcher(s).matches()) {
            return "https://" + s;
        }
        return "";
    }

    /** Classifies any pasted phone string into a structured CastIntent (pure & unit-testable). */
    public static CastIntent classifyCastInput(String rawInput) {
        String trimmed = rawInput == null ? "" : rawInput.trim();
        if (trimmed.isEmpty()) {
            return new CastIntent(InputKind.SEARCH_QUERY, "", "", 0, "movie", "");
        }
        // Raw IMDb ID pasted directly (e.g., "tt0816692")
        if (trimmed.matches("(?i)^tt\\d{6,10}$")) {
            return new CastIntent(InputKind.IMDB_TITLE, "", trimmed.toLowerCase(Locale.ROOT), 0, "movie", trimmed);
        }
        String url = extractUrl(trimmed);
        if (url.isEmpty()) {
            return new CastIntent(InputKind.SEARCH_QUERY, "", "", 0, "movie", trimmed);
        }
        Matcher imdbM = IMDB_PATTERN.matcher(url);
        if (imdbM.find()) {
            return new CastIntent(InputKind.IMDB_TITLE, url, imdbM.group(1).toLowerCase(Locale.ROOT), 0, "movie", "");
        }
        Matcher tmdbM = TMDB_PATTERN.matcher(url);
        if (tmdbM.find()) {
            String type = "tv".equalsIgnoreCase(tmdbM.group(1)) ? "series" : "movie";
            int id = 0;
            try { id = Integer.parseInt(tmdbM.group(2)); } catch (Throwable ignored) {}
            return new CastIntent(InputKind.TMDB_TITLE, url, "", id, type, "");
        }
        if (isYouTube(url)) {
            return new CastIntent(InputKind.YOUTUBE, url, "", 0, "movie", "");
        }
        if (MEDIA_EXT.matcher(url).find()) {
            return new CastIntent(InputKind.DIRECT_STREAM, url, "", 0, "movie", "");
        }
        return new CastIntent(InputKind.WEB_PAGE, url, "", 0, "movie", "");
    }

    public static boolean isYouTube(String url) {
        if (url == null) return false;
        String u = url.toLowerCase(Locale.ROOT);
        return u.contains("youtube.com/") || u.contains("youtu.be/");
    }

    /** Playable streams for a link, best first; the film before any trailer or ad. Blocks (network, up to ~25 s). */
    public static List<Video> find(Context ctx, String rawUrl) {
        String url = extractUrl(rawUrl);
        if (url.isEmpty()) url = rawUrl != null ? rawUrl.trim() : "";
        updateStatus("resolving", "Sayfa inceleniyor", 0);
        List<Video> out = findInSource(url);
        boolean film = false;
        for (Video v : out) film |= !CastSniffer.isAd(v.url) && VideoLength.knownLong(v.url, url);
        // The player starts only after a click, or sits in a player frame, or the page shows an ad first:
        // open the page, press play, skip the ad and catch the film's own stream.
        if (!film && !isYouTube(url) && !MEDIA_EXT.matcher(url).find()) {
            updateStatus("sniffing", "Reklamlar atlanıyor, film akışı yakalanıyor", out.size());
            Map<String, Video> all = new LinkedHashMap<>();
            for (Video v : CastSniffer.sniff(ctx, url)) all.put(v.url, v);
            for (Video v : out) if (!all.containsKey(v.url)) all.put(v.url, v);
            out = new ArrayList<>(all.values());
        }
        List<Video> clean = new ArrayList<>();
        // ads and trailers out: anything shorter than three minutes is not the film
        for (Video v : out) {
            if (CastSniffer.isAd(v.url)) continue;
            if (isYouTube(v.url) || VideoLength.longEnough(v.url, v.referrer != null ? v.referrer : url)) clean.add(v);
        }
        Collections.sort(clean, (a, b) -> Integer.compare(rank(a.url), rank(b.url)));
        List<Video> limited = clean.size() > 8 ? new ArrayList<>(clean.subList(0, 8)) : clean;
        updateStatus(limited.isEmpty() ? "error" : "ready",
                limited.isEmpty() ? "Film akışı bulunamadı" : (limited.size() + " akış hazır"),
                limited.size());
        return limited;
    }

    /** Streams written in the page's source itself. */
    private static List<Video> findInSource(String url) {
        List<Video> out = new ArrayList<>();
        if (!url.startsWith("http://") && !url.startsWith("https://")) return out;
        if (isYouTube(url)) {
            out.add(new Video(url, "YouTube"));
            return out;
        }
        if (MEDIA_EXT.matcher(url).find()) {
            out.add(new Video(url, label(url)));
            return out;
        }
        String html;
        try {
            Map<String, String> h = new HashMap<>();
            h.put("User-Agent", UA);
            h.put("Accept", "text/html,application/xhtml+xml");
            html = Http.getText(url, h, 9000);
        } catch (Throwable t) {
            return out;
        }
        if (html == null) return out;
        if (html.length() > 3_000_000) html = html.substring(0, 3_000_000);
        Map<String, Video> found = new LinkedHashMap<>();
        Uri base = Uri.parse(url);
        for (Pattern p : PAGE_PATTERNS) {
            Matcher m = p.matcher(html);
            while (m.find() && found.size() < 12) {
                String v = absolute(base, m.group(1).replace("\\/", "/").replace("&amp;", "&"));
                if (v == null || v.startsWith("blob:") || v.startsWith("data:")) continue;
                if (!found.containsKey(v)) found.put(v, new Video(v, label(v), url));
            }
        }
        out.addAll(found.values());
        // HLS first (adaptive quality), then other streams.
        Collections.sort(out, (a, b) -> Integer.compare(rank(a.url), rank(b.url)));
        return out;
    }

    /** Plays a stream full screen: YouTube in TizenTube/YouTube, everything else in Nova or built-in CinePlayerActivity. */
    public static boolean play(Context ctx, String url) {
        return play(ctx, url, null, null, null, null);
    }

    public static boolean play(Context ctx, String url, String referrer) {
        return play(ctx, url, referrer, null, null, null);
    }

    public static boolean play(Context ctx, String url, String referrer, String origin, String cookie) {
        return play(ctx, url, referrer, origin, cookie, null);
    }

    public static boolean play(Context ctx, String url, String referrer, String origin, String cookie, String title) {
        if (ctx == null || url == null || url.trim().isEmpty()) {
            updateStatus("error", "Geçersiz bağlantı", 0);
            return false;
        }
        String cleanUrl = extractUrl(url);
        if (!cleanUrl.isEmpty()) url = cleanUrl;
        if (isYouTube(url)) {
            updateStatus("playing", "YouTube açılıyor", 1);
            // Prefer TizenTube (ad-free YouTube on CineTV) if installed, then fallback to default YouTube handler
            Intent tt = new Intent(Intent.ACTION_VIEW, Uri.parse(url))
                    .setPackage("com.reisxd.tizentube.cobalt")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (AppLauncher.start(ctx, tt)) return true;
            return AppLauncher.start(ctx, new Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        }

        String low = url.toLowerCase(Locale.ROOT);
        String type = low.contains(".m3u8") || low.contains("master.txt") || low.contains("playlist.txt") || low.contains("/hls/")
                ? "application/x-mpegurl"
                : low.contains(".mpd") ? "application/dash+xml" : "video/*";
        Intent i = new Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(url), type).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);

        if (origin == null && referrer != null && referrer.startsWith("http")) {
            Uri ru = Uri.parse(referrer);
            if (ru.getScheme() != null && ru.getAuthority() != null) {
                origin = ru.getScheme() + "://" + ru.getAuthority();
            }
        }

        List<String> headerPairs = new ArrayList<>();
        android.os.Bundle bundle = new android.os.Bundle();

        headerPairs.add("User-Agent");
        headerPairs.add(UA);
        bundle.putString("User-Agent", UA);

        if (referrer != null && referrer.startsWith("http")) {
            headerPairs.add("Referer");
            headerPairs.add(referrer);
            bundle.putString("Referer", referrer);
            i.putExtra("Referer", referrer);
            i.putExtra("referer", referrer);
        }
        if (origin != null && origin.startsWith("http")) {
            headerPairs.add("Origin");
            headerPairs.add(origin);
            bundle.putString("Origin", origin);
            i.putExtra("Origin", origin);
            i.putExtra("origin", origin);
        }
        if (cookie != null && !cookie.isEmpty()) {
            headerPairs.add("Cookie");
            headerPairs.add(cookie);
            bundle.putString("Cookie", cookie);
            i.putExtra("Cookie", cookie);
            i.putExtra("cookie", cookie);
        }

        String[] headersArr = headerPairs.toArray(new String[0]);
        i.putExtra("headers", headersArr);
        i.putExtra(android.provider.Browser.EXTRA_HEADERS, bundle);
        i.putExtra("android.media.intent.extra.HTTP_HEADERS", bundle);
        if (title != null && !title.trim().isEmpty()) {
            i.putExtra("title", title.trim());
            i.putExtra(Intent.EXTRA_TITLE, title.trim());
        }

        updateStatus("playing", "TV'de oynatılıyor", 1);

        // 1. CineTV's own hardware-accelerated ExoPlayer (CinePlayerActivity) with full header support & auto HDR/DV fallback!
        try {
            Intent builtin = new Intent(ctx, CinePlayerActivity.class);
            builtin.setAction(Intent.ACTION_VIEW);
            builtin.setDataAndType(Uri.parse(url), type);
            builtin.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            builtin.putExtra("headers", headersArr);
            if (title != null && !title.trim().isEmpty()) {
                builtin.putExtra("title", title.trim());
            }
            if (AppLauncher.start(ctx, builtin)) return true;
        } catch (Throwable ignored) {}

        // 2. Nova Video Player (plays HLS, DASH & nearly every codec)
        Intent nova = new Intent(i).setPackage("org.courville.nova");
        if (AppLauncher.start(ctx, nova)) return true;
        if (AppLauncher.start(ctx, new Intent(i).setDataAndType(Uri.parse(url), "video/*").setPackage("org.courville.nova"))) return true;

        // 3. Any installed system player fallback
        boolean started = AppLauncher.start(ctx, i) || AppLauncher.start(ctx, new Intent(i).setDataAndType(Uri.parse(url), "video/*"));
        if (!started) updateStatus("error", "Oynatıcı başlatılamadı", 0);
        return started;
    }

    private static int rank(String url) {
        String u = url.toLowerCase(Locale.ROOT);
        if (CastSniffer.isAd(u)) return 9;
        if (u.contains("trailer") || u.contains("fragman")) return 8;
        if (u.contains("master") && u.contains(".m3u8")) return -1;
        if (u.contains(".m3u8") || u.contains("/hls/")) return 0;
        if (u.contains(".mpd")) return 1;
        if (u.contains(".mp4") || u.contains(".webm")) return 2;
        return 3;
    }

    static String label(String url) {
        Uri u = Uri.parse(url);
        String name = u.getLastPathSegment();
        String host = u.getHost() == null ? "" : u.getHost();
        return (name == null ? "" : name) + (host.isEmpty() ? "" : " · " + host);
    }

    private static String absolute(Uri base, String ref) {
        try {
            if (ref.startsWith("//")) return base.getScheme() + ":" + ref;
            if (ref.startsWith("http://") || ref.startsWith("https://")) return ref;
            if (ref.startsWith("/")) return base.getScheme() + "://" + base.getEncodedAuthority() + ref;
            String path = base.getEncodedPath() == null ? "/" : base.getEncodedPath();
            return base.getScheme() + "://" + base.getEncodedAuthority() + path.substring(0, path.lastIndexOf('/') + 1) + ref;
        } catch (Throwable t) {
            return null;
        }
    }
}
