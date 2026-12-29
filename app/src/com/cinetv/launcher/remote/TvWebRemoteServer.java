package com.cinetv.launcher.remote;

import android.accessibilityservice.AccessibilityService;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import com.cinetv.launcher.TvKeyInterceptorService;
import com.cinetv.launcher.device.PictureCalibration;
import com.cinetv.launcher.service.AppCatalog;
import com.cinetv.launcher.service.AppLauncher;
import com.cinetv.launcher.service.Http;
import com.cinetv.launcher.service.MovieCatalog;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The phone companion: a tiny HTTP server on the LAN that serves the web app in assets/remote and its
 * JSON API. Every /api call must carry the pairing token; requests whose Host is not the TV itself are
 * refused (DNS-rebinding guard). A phone gets the token either from the TV's QR code or by asking:
 * the TV then shows "this phone wants to connect" and the viewer allows it with the remote, so the
 * page can always open straight to its home screen.
 */
public final class TvWebRemoteServer {

    /** What the phone can ask the home screen to do. Implemented by MainActivity; always called on the main thread. */
    public interface Controller {
        void openTitle(MovieCatalog.Movie movie);
        void searchOnTv(String query);
        void showSimilarOnTv(String title, List<MovieCatalog.Movie> movies);
        /** Spoken on the phone: a TV command, or a voice search. */
        void voiceOnTv(String said);
        void triggerVoiceOverlay();
        void showScreensaver();
        void showCalibrationPattern(String pattern);
        void onPhoneConnected();
        /** An unpaired phone asks to connect; call exactly one of allow / deny on the main thread. */
        void askPairing(String device, Runnable allow, Runnable deny);
        /** The phone is typing a search: mirror it in the TV's search bar. */
        void mirrorSearch(String text);
        /** A new backdrop arrived from the phone. */
        void onWallpaperChanged();
        void resetBackground();
        /** Someone suggested a movie for the household watch party. */
        void onWatchlistSuggested(String movieTitle, String userLabel);
        /** Someone is using the phone page: the TV is not idle. */
        void onPhoneActivity();
    }

    /** One pending "may this phone connect?" request at a time. */
    private static final class PairRequest {
        final String id = RemotePairing.randomHex(16);
        final long at = System.currentTimeMillis();
        volatile int state; // 0 pending, 1 allowed, -1 denied
    }

    private static volatile PairRequest pending;
    private static String aboutBio, aboutPhoto;

    private static final String TAG = "CineTvRemote";
    private static final int[] PORTS = {8080, 8081, 8765};
    private static final int MAX_HEADER_LINES = 64;
    /** 8443 is taken by the TV's own Cast receiver on many TVs. */
    private static final int[] SECURE_PORTS = {9443, 7443, 10443};
    private static volatile int securePort = SECURE_PORTS[0];
    private static final int MAX_UPLOAD = 12 * 1024 * 1024;
    private static volatile boolean secureUp;

    private static final Handler main = new Handler(Looper.getMainLooper());
    /** Party long polls park a thread each, so the pool grows on demand (bounded) instead of starving key presses. */
    private static final ExecutorService clients = new java.util.concurrent.ThreadPoolExecutor(4, 40, 30, java.util.concurrent.TimeUnit.SECONDS,
            new java.util.concurrent.SynchronousQueue<>(), new java.util.concurrent.ThreadPoolExecutor.CallerRunsPolicy());
    private static volatile ServerSocket server;
    private static volatile int port = PORTS[0];
    private static volatile Controller controller;
    private static Context app;

    private TvWebRemoteServer() {}

    public static int port() {
        return port;
    }

    public static String secureBaseUrl() {
        if (!secureUp) return null;
        return TlsCert.secureBase(RemotePairing.localIp(), securePort);
    }

    public static void setController(Controller c) {
        controller = c;
    }

    private static volatile boolean httpStarting;
    private static volatile boolean tlsStarting;

    public static synchronized void start(Context ctx) {
        if (ctx != null) app = ctx.getApplicationContext();
        if (app == null) return;
        RemotePairing.init(app);
        boolean httpAlive = server != null && !server.isClosed();
        if (!httpAlive && !httpStarting) {
            httpStarting = true;
            Thread t = new Thread(() -> {
                try {
                    acceptLoop();
                } finally {
                    httpStarting = false;
                }
            }, "cinetv-remote");
            t.setDaemon(true);
            t.start();
        }
        if (!secureUp && !tlsStarting) {
            tlsStarting = true;
            Thread tls = new Thread(() -> {
                try {
                    secureLoop();
                } finally {
                    tlsStarting = false;
                }
            }, "cinetv-remote-tls");
            tls.setDaemon(true);
            tls.start();
        }
        PeerDiscovery.start(app);
        RelayHost.startLater(app);
        DialServer.start(app);
    }

    /**
     * Pure testable policy: searching or browsing similar titles on the phone may only update/bring
     * CineTV Home forward when Home is ALREADY in front and nothing is actively playing (unless the
     * caller explicitly sets {@code forceTv}). Searching on the phone while watching YouTube, Nuvio,
     * CinePlayer, or Live TV must never cut off playback or yank Home to the foreground.
     */
    public static boolean shouldBringHomeForRemoteSearch(
            boolean homeInFront, boolean mediaPlaying, boolean inThirdPartyOrPlayer, boolean forceTv) {
        if (forceTv) return true;
        return homeInFront && !mediaPlaying && !inThirdPartyOrPlayer;
    }

    private static boolean canShowSearchOnTvNow(boolean forceTv) {
        boolean homeInFront = com.cinetv.launcher.MainActivity.isInFront();
        boolean mediaPlaying = com.cinetv.launcher.CinePlayerActivity.active
                || (app != null && com.cinetv.launcher.device.DeviceTweaks.isMediaPlaying(app));
        TvKeyInterceptorService svc = TvKeyInterceptorService.getInstance();
        boolean inOther = (svc != null && svc.isInMediaOrThirdPartyApp())
                || (app != null && TvKeyInterceptorService.isLiveTvOrTunerActive(app));
        return shouldBringHomeForRemoteSearch(homeInFront, mediaPlaying, inOther, forceTv);
    }

    private static void secureLoop() {
        javax.net.ssl.SSLServerSocketFactory f = TlsCert.factory(app);
        if (f == null) return;
        ServerSocket bound = null;
        for (int p : SECURE_PORTS) {
            try {
                ServerSocket candidate = f.createServerSocket();
                candidate.setReuseAddress(true);
                candidate.bind(new InetSocketAddress(p));
                bound = candidate;
                securePort = p;
                break;
            } catch (Throwable ignored) {
            }
        }
        if (bound == null) return;
        try (ServerSocket s = bound) {
            secureUp = true;
            Log.i(TAG, "Phone remote (HTTPS) on port " + securePort);
            while (!s.isClosed()) {
                try {
                    final Socket client = s.accept();
                    client.setSoTimeout(15000);
                    clients.execute(() -> handle(client, true));
                } catch (Throwable e) {
                    if (s.isClosed()) break;
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "HTTPS server stopped: " + t);
        } finally {
            secureUp = false;
        }
    }

    public static synchronized void stop() {
        if (server != null) {
            try {
                server.close();
            } catch (Throwable ignored) {
            }
            server = null;
        }
    }

    private static void acceptLoop() {
        ServerSocket s = null;
        for (int p : PORTS) {
            try {
                s = new ServerSocket();
                s.setReuseAddress(true);
                s.bind(new InetSocketAddress(p));
                port = p;
                break;
            } catch (Throwable e) {
                s = null;
            }
        }
        if (s == null) {
            Log.w(TAG, "No free port for the phone remote");
            return;
        }
        server = s;
        Log.i(TAG, "Phone remote on port " + port);
        while (!s.isClosed()) {
            try {
                final Socket client = s.accept();
                client.setSoTimeout(15000);
                clients.execute(() -> handle(client, false));
            } catch (Throwable e) {
                if (s.isClosed()) break;
            }
        }
    }

    /** Reads one header line from the raw stream (bytes, so a request body can follow). */
    private static String readLine(java.io.InputStream in) throws java.io.IOException {
        java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
        int c;
        while ((c = in.read()) != -1) {
            if (c == '\n') break;
            if (c != '\r') b.write(c);
            if (b.size() > 8192) break;
        }
        if (c == -1 && b.size() == 0) return null;
        return b.toString("UTF-8");
    }

    private static void handle(Socket socket, boolean secure) {
        try (Socket sock = socket) {
            java.io.InputStream in = new java.io.BufferedInputStream(sock.getInputStream());
            String request = readLine(in);
            if (request == null) return;
            String[] parts = request.split(" ");
            if (parts.length < 2) return;
            String method = parts[0];
            String uri = parts[1];
            String host = null, tokenHeader = null, agent = "", origin = null;
            int length = 0;
            boolean chunked = false;
            String line;
            int lines = 0;
            while ((line = readLine(in)) != null && !line.isEmpty() && lines++ < MAX_HEADER_LINES) {
                String lower = line.toLowerCase(java.util.Locale.ROOT);
                if (lower.startsWith("host:")) host = line.substring(5).trim();
                else if (lower.startsWith("x-cinetv-token:")) tokenHeader = line.substring(15).trim();
                else if (lower.startsWith("user-agent:")) agent = line.substring(11).trim();
                else if (lower.startsWith("origin:")) origin = line.substring(7).trim();
                else if (lower.startsWith("content-length:")) length = parseInt(line.substring(15));
                else if (lower.startsWith("transfer-encoding:") && lower.contains("chunked")) chunked = true;
            }
            OutputStream out = sock.getOutputStream();
            final boolean headOnly = "HEAD".equals(method);
            if (!"GET".equals(method) && !headOnly && !"POST".equals(method) && !"DELETE".equals(method) && !"OPTIONS".equals(method)) {
                send(out, 405, "application/json", "{\"error\":\"method\"}".getBytes(StandardCharsets.UTF_8));
                return;
            }
            int qIdx = uri.indexOf('?');
            String path = qIdx >= 0 ? uri.substring(0, qIdx) : uri;
            String rawQuery = qIdx >= 0 && qIdx + 1 < uri.length() ? uri.substring(qIdx + 1) : "";
            if (path.startsWith("/dial/")) {
                // the phone's YouTube app: "Send to TV" opens TizenTube (DialServer); public on LAN, as DIAL is
                if (!isAllowedDialHost(host)) {
                    send(out, 403, "application/json", "{\"error\":\"host\"}".getBytes(StandardCharsets.UTF_8));
                    return;
                }
                String body = "";
                if ("POST".equals(method)) {
                    if (chunked) {
                        body = readChunkedBody(in, 16_384);
                    } else if (length > 0 && length < 16_384) {
                        byte[] b = new byte[length];
                        int read = 0, n;
                        while (read < length && (n = in.read(b, read, length - read)) > 0) read += n;
                        body = new String(b, 0, read, StandardCharsets.UTF_8);
                    }
                }
                DialServer.handle(app, method, path, rawQuery, body, out);
                return;
            }
            if ("OPTIONS".equals(method)) {
                send(out, 405, "application/json", "{\"error\":\"method\"}".getBytes(StandardCharsets.UTF_8));
                return;
            }
            if (!isAllowedHost(host)) {
                send(out, 403, "application/json", "{\"error\":\"host\"}".getBytes(StandardCharsets.UTF_8));
                return;
            }
            Map<String, String> q = query(uri);
            if ("DELETE".equals(method)) {
                send(out, 405, "application/json", "{\"error\":\"method\"}".getBytes(StandardCharsets.UTF_8));
                return;
            }

            // Serve PWA manifest, icons (including iOS touch icon probes & cache-fresh filename), and static JS
            // BEFORE any SPA HTML route (such as /cinetv-launcher/*) so icons never get hijacked as text/html.
            if (path.equals("/manifest.webmanifest") || path.endsWith("/manifest.webmanifest")
                    || path.equals("/manifest.json") || path.endsWith("/manifest.json")) {
                assetCacheable(out, "remote/manifest.webmanifest", "application/manifest+json; charset=utf-8", headOnly);
                return;
            }
            if (path.equals("/icon-192.png") || path.endsWith("/icon-192.png")) {
                assetCacheable(out, "remote/icon-192.png", "image/png", headOnly);
                return;
            }
            if (path.equals("/favicon.ico") || path.equals("/icon.png") || path.endsWith("/icon.png")) {
                assetCacheable(out, "remote/icon.png", "image/png", headOnly);
                return;
            }
            // iPhone and Android home-screen icons (including iOS automatic size probes and cache-fresh cinetv-ios-icon-180.png)
            if (path.matches(".*/(apple-touch-icon[^/]*|cinetv-(?:touch|ios)-icon[^/]*)\\.png")) {
                assetCacheable(out, "remote/apple-touch-icon.png", "image/png", headOnly);
                return;
            }
            if (path.matches(".*/icon-maskable-(192|512)\\.png")) {
                assetCacheable(out, "remote/" + path.substring(path.lastIndexOf('/') + 1), "image/png", headOnly);
                return;
            }
            if (path.equals("/sw.js") || path.endsWith("/sw.js")) {
                asset(out, "remote/sw.js", "application/javascript; charset=utf-8", headOnly);
                return;
            }
            if (path.equals("/remote-core.mjs") || path.endsWith("/remote-core.mjs")) {
                asset(out, "remote/remote-core.mjs", "application/javascript; charset=utf-8", headOnly);
                return;
            }
            if (path.equals("/jsqr.min.js") || path.endsWith("/jsqr.min.js")) {
                assetCacheable(out, "remote/jsqr.min.js", "application/javascript; charset=utf-8", headOnly);
                return;
            }
            if (path.equals("/") || path.equals("/index.html")
                    || path.equals("/static") || path.equals("/static/") || path.equals("/static/index.html")
                    || path.equals("/remote") || path.equals("/remote/") || path.equals("/remote/index.html")
                    || path.startsWith("/cinetv-launcher")) {
                asset(out, "remote/index.html", "text/html; charset=utf-8", headOnly);
                return;
            }
            if (path.equals("/me") || path.equals("/me/") || path.equals("/me.html")) {
                // The author's link page, opened by the single QR code on the TV's About page; public.
                asset(out, "remote/me.html", "text/html; charset=utf-8", headOnly);
                return;
            }
            if (path.equals("/companion.apk") || path.equals("/cinetv-companion.apk") || path.equals("/cinetv.apk")) {
                try {
                    java.io.File apkFile = new java.io.File(app.getApplicationInfo().sourceDir);
                    if (apkFile.exists()) {
                        String head = "HTTP/1.1 200 OK\r\nContent-Type: application/vnd.android.package-archive\r\n"
                                + "Content-Disposition: attachment; filename=\"CineTV-Companion.apk\"\r\n"
                                + "Content-Length: " + apkFile.length() + "\r\nConnection: close\r\n\r\n";
                        out.write(head.getBytes(StandardCharsets.UTF_8));
                        streamFileToOutput(apkFile, out);
                        out.flush();
                        return;
                    }
                } catch (Throwable t) {
                    Log.w(TAG, "Cannot serve companion APK: " + t);
                }
            }
            if (path.startsWith("/sfx/")) {
                // The game sounds, so every phone hears exactly what the TV plays.
                java.io.File f = com.cinetv.launcher.device.SystemAudio.file(app, path.substring(5));
                if (f == null || !f.exists()) {
                    send(out, 404, "text/plain", new byte[0]);
                    return;
                }
                String head = "HTTP/1.1 200 OK\r\nContent-Type: audio/wav\r\nCache-Control: public, max-age=604800\r\n"
                        + "Access-Control-Allow-Origin: *\r\nContent-Length: " + f.length() + "\r\nConnection: close\r\n\r\n";
                out.write(head.getBytes(StandardCharsets.UTF_8));
                streamFileToOutput(f, out);
                out.flush();
                return;
            }
            if (path.equals("/api/siri") || path.equals("/api/google/smarthome") || path.equals("/api/alexa")) {
                // Shortcuts and smart-home bridges control the TV: they carry the pairing token like the phone does.
                String key = q.containsKey("k") ? q.get("k") : tokenHeader;
                if (!constantTimeEquals(key, RemotePairing.token(app))) {
                    send(out, 401, "application/json", "{\"error\":\"token\"}".getBytes(StandardCharsets.UTF_8));
                    return;
                }
                JSONObject res = handleSmartHome(path, q);
                sendCors(out, res.toString(), origin);
                return;
            }
            if (path.equals("/api/ping")) {
                // The plain page asks whether the secure one is reachable from this phone; only that is shared.
                sendCors(out, "{\"ok\":true}", origin);
                return;
            }
            if (path.startsWith("/static/")) {
                String name = path.substring(8);
                if (name.startsWith("static/")) name = name.substring(7);
                if (!name.matches("[a-zA-Z0-9_.-]+")) {
                    send(out, 404, "text/plain", new byte[0]);
                    return;
                }
                asset(out, "remote/" + name, mime(name));
                return;
            }
            if (!path.startsWith("/api/")) {
                send(out, 404, "text/plain", new byte[0]);
                return;
            }
            JSONObject open = publicApi(path, q, agent);
            if (open != null) {
                json(out, open);
                return;
            }
            String token = q.containsKey("k") ? q.get("k") : tokenHeader;
            if (!constantTimeEquals(token, RemotePairing.token(app))) {
                send(out, 401, "application/json", "{\"error\":\"pair\"}".getBytes(StandardCharsets.UTF_8));
                return;
            }
            if ("POST".equals(method) && "/api/wallpaper".equals(path)) {
                sock.setSoTimeout(60_000);
                json(out, saveWallpaper(in, length));
                return;
            }
            if ("POST".equals(method) && "/api/files/upload".equals(path)) {
                sock.setSoTimeout(180_000);
                json(out, saveUploadedFile(in, length, q.get("dir"), q.get("name"), "1".equals(q.get("install")), "1".equals(q.get("append"))));
                return;
            }
            if ("GET".equals(method) && "/api/files/download".equals(path)) {
                sock.setSoTimeout(120_000);
                serveTvFileDownload(out, q.get("path"), "1".equals(q.get("inline")));
                return;
            }
            post(() -> {
                Controller c = controller;
                if (c != null) c.onPhoneActivity();
            });
            if ("/api/browse/frame".equals(path)) {
                // the page the TV is browsing for the phone, as a picture
                byte[] jpg = CastBrowser.frame();
                if (jpg == null) send(out, 204, "image/jpeg", new byte[0]);
                else send(out, 200, "image/jpeg", jpg);
                return;
            }
            json(out, api(path, q));
        } catch (Throwable t) {
            Log.d(TAG, "Request failed: " + t.getClass().getSimpleName());
        }
    }

    /**
     * One request from the phone over the relay (RelayHost): the same answers as over HTTP, pairing token
     * included; pictures (the cast page) come back as base64.
     */
    static JSONObject answer(String path, Map<String, String> q, String agent) throws Exception {
        JSONObject open = publicApi(path, q, agent);
        if (open != null) return open;
        if (!constantTimeEquals(q.get("k"), RemotePairing.token(app))) return new JSONObject().put("ok", false).put("error", "pair");
        post(() -> {
            Controller c = controller;
            if (c != null) c.onPhoneActivity();
        });
        if ("/api/browse/frame".equals(path)) {
            byte[] jpg = CastBrowser.frame();
            return new JSONObject().put("ok", jpg != null).put("img", jpg == null ? "" : android.util.Base64.encodeToString(jpg, android.util.Base64.NO_WRAP));
        }
        if ("/api/wallpaper64".equals(path)) {
            byte[] body = android.util.Base64.decode(q.get("data") == null ? "" : q.get("data"), android.util.Base64.DEFAULT);
            return saveWallpaper(new java.io.ByteArrayInputStream(body), body.length);
        }
        if ("/api/files/upload64".equals(path)) {
            byte[] body = android.util.Base64.decode(q.get("data") == null ? "" : q.get("data"), android.util.Base64.DEFAULT);
            return saveUploadedFile(new java.io.ByteArrayInputStream(body), body.length, q.get("dir"), q.get("name"), "1".equals(q.get("install")), "1".equals(q.get("append")));
        }
        return api(path, q);
    }

    /** A JPEG from the phone becomes the backdrop of Home. */
    private static JSONObject saveWallpaper(java.io.InputStream in, int length) throws Exception {
        if (length <= 0 || length > MAX_UPLOAD) return new JSONObject().put("ok", false).put("error", "size");
        byte[] body = new byte[length];
        int read = 0;
        while (read < length) {
            int n = in.read(body, read, length - read);
            if (n < 0) break;
            read += n;
        }
        if (read != length) return new JSONObject().put("ok", false).put("error", "short");
        android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        android.graphics.BitmapFactory.decodeByteArray(body, 0, body.length, o);
        if (o.outWidth <= 0) return new JSONObject().put("ok", false).put("error", "image");
        java.io.File f = com.cinetv.launcher.service.ThemeManager.customWallpaper(app);
        try (java.io.FileOutputStream fos = new java.io.FileOutputStream(f)) {
            fos.write(body);
        }
        com.cinetv.launcher.service.ThemeManager.useCustomWallpaper(app, true);
        post(() -> {
            Controller c = controller;
            if (c != null) c.onWallpaperChanged();
        });
        return new JSONObject().put("ok", true);
    }

    /** API-23-safe streaming copy that avoids loading large APKs or audio files into RAM. */
    private static void streamFileToOutput(java.io.File f, OutputStream out) throws Exception {
        byte[] buf = new byte[16384];
        try (java.io.FileInputStream fis = new java.io.FileInputStream(f)) {
            int n;
            while ((n = fis.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
        }
    }

    private static void sendCors(OutputStream out, String body, String origin) throws Exception {
        byte[] b = body.getBytes(StandardCharsets.UTF_8);
        String allow = origin != null && origin.startsWith("http://") ? origin : "*";
        String head = "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: " + b.length
                + "\r\nAccess-Control-Allow-Origin: " + allow + "\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n";
        out.write(head.getBytes(StandardCharsets.UTF_8));
        out.write(b);
        out.flush();
    }

    private static JSONObject handleSmartHome(String path, Map<String, String> q) {
        JSONObject r = new JSONObject();
        try {
            String act = q.get("action");
            if (act == null) act = q.get("command");
            if (act == null) act = "status";
            act = act.toLowerCase(java.util.Locale.ROOT).trim();

            switch (act) {
                case "play":
                case "pause":
                case "play_pause":
                    sendKey(85, false); // KEYCODE_MEDIA_PLAY_PAUSE
                    break;
                case "stop":
                    sendKey(86, false);
                    break;
                case "next":
                    sendKey(87, false);
                    break;
                case "prev":
                case "previous":
                    sendKey(88, false);
                    break;
                case "vol_up":
                case "volume_up":
                    sendKey(24, false);
                    break;
                case "vol_down":
                case "volume_down":
                    sendKey(25, false);
                    break;
                case "mute":
                case "unmute":
                    sendKey(164, false);
                    break;
                case "power":
                case "power_off":
                case "sleep":
                    sendKey(26, false);
                    break;
                case "home":
                    sendKey(3, false);
                    break;
                case "back":
                    sendKey(4, false);
                    break;
                case "nuvio":
                case "open_nuvio":
                    AppLauncher.launchFirst(app, AppLauncher.NUVIO_PACKAGES);
                    break;
                case "youtube":
                case "open_youtube":
                    AppLauncher.launchFirst(app, AppLauncher.YOUTUBE_PACKAGES);
                    break;
                case "search":
                    String query = q.get("q");
                    if (query != null && !query.trim().isEmpty()) {
                        post(() -> {
                            com.cinetv.launcher.MainActivity ma = com.cinetv.launcher.MainActivity.instance;
                            if (ma != null) ma.onSearch(query.trim());
                        });
                    }
                    break;
            }
            r.put("ok", true);
            r.put("endpoint", path);
            r.put("action", act);
            r.put("device", "CineTV");
        } catch (Throwable t) {
            try { r.put("ok", false).put("error", t.getMessage()); } catch (Throwable ignored) {}
        }
        return r;
    }

    /** Calls that work before pairing: asking to pair, and the About page. Null for everything else. */
    private static JSONObject publicApi(String path, Map<String, String> q, String agent) throws Exception {
        switch (path) {
            case "/api/pair/request": {
                // A phone asking again (a reload, or the page added to the home screen) joins the question
                // already on the TV instead of starting a second one — unless fresh=1 (explicit pairing reset).
                boolean fresh = "1".equals(q.get("fresh")) || "true".equalsIgnoreCase(q.get("fresh"));
                PairRequest p = pending;
                if (!fresh && p != null && p.state == 0 && System.currentTimeMillis() - p.at < 55_000L) {
                    return new JSONObject().put("ok", true).put("id", p.id);
                }
                final PairRequest req = new PairRequest();
                pending = req;
                final String device = deviceName(agent);
                post(() -> {
                    // Whatever is on screen, the question shows on top of it.
                    Runnable allow = () -> req.state = 1, deny = () -> req.state = -1;
                    com.cinetv.launcher.MainActivity ma = com.cinetv.launcher.MainActivity.instance;
                    Controller c = controller;
                    if (c != null && ma != null && com.cinetv.launcher.MainActivity.isInFront() && ma.canAskInPlace()) {
                        c.askPairing(device, allow, deny);
                        return;
                    }
                    if (PairingPrompt.show(app, device, allow, deny)) return;
                    // no overlay possible: bring CineTV forward and ask there
                    try {
                        app.startActivity(new Intent(app, com.cinetv.launcher.MainActivity.class)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT));
                    } catch (Throwable ignored) {
                    }
                    main.postDelayed(() -> {
                        Controller c2 = controller;
                        if (c2 != null) c2.askPairing(device, allow, deny);
                        else req.state = -1;
                    }, 600);
                });
                return new JSONObject().put("ok", true).put("id", req.id);
            }
            case "/api/pair/claim": {
                PairRequest p = pending;
                String id = clip(q.get("id"), 40);
                if (p == null || !constantTimeEquals(id, p.id) || System.currentTimeMillis() - p.at > 180_000L) {
                    return new JSONObject().put("ok", false).put("state", "expired");
                }
                if (p.state == 1) {
                    pending = null;
                    return new JSONObject().put("ok", true).put("state", "allowed").put("k", RemotePairing.token(app));
                }
                return new JSONObject().put("ok", true).put("state", p.state < 0 ? "denied" : "pending");
            }
            case "/api/info": {
                String ip = RemotePairing.localIp();
                String sec = secureUp ? TlsCert.secureBase(ip, securePort) : null;
                com.cinetv.launcher.service.ThemeManager.Theme activeTheme = com.cinetv.launcher.service.ThemeManager.current(app);
                return new JSONObject().put("ok", true).put("name", RemotePairing.tvName(app))
                        .put("version", com.cinetv.launcher.service.AppUpdater.currentVersion(app))
                        .put("ip", ip != null ? ip : JSONObject.NULL)
                        .put("port", port)
                        .put("secure", sec != null ? sec : JSONObject.NULL)
                        .put("relayPeerId", RelayHost.peerId(app))
                        .put("theme", activeTheme.id)
                        .put("themeName", activeTheme.name)
                        .put("accent", String.format(java.util.Locale.US, "#%06X", activeTheme.accent & 0xFFFFFF))
                        .put("accent2", String.format(java.util.Locale.US, "#%06X", activeTheme.accentSecondary & 0xFFFFFF))
                        .put("peers", PeerDiscovery.peers());
            }
            case "/api/peers": {
                boolean doScan = "1".equals(q.get("scan")) || "true".equalsIgnoreCase(q.get("scan"));
                JSONArray found = doScan ? PeerDiscovery.scanNow(app, true) : PeerDiscovery.peers();
                String ip = RemotePairing.localIp();
                String sec = secureUp ? TlsCert.secureBase(ip, securePort) : null;
                String tvName = RemotePairing.tvName(app);
                JSONObject selfObj = new JSONObject()
                        .put("name", tvName)
                        .put("ip", ip != null ? ip : JSONObject.NULL)
                        .put("port", port)
                        .put("secureUrl", sec != null ? sec : JSONObject.NULL)
                        .put("relayPeerId", RelayHost.peerId(app));
                return new JSONObject().put("ok", true)
                        .put("scanned", doScan)
                        .put("selfName", tvName)
                        .put("selfIp", ip != null ? ip : JSONObject.NULL)
                        .put("self", selfObj)
                        .put("peers", found);
            }
            case "/api/peers/scan": {
                JSONArray found = PeerDiscovery.scanNow(app, true);
                String ip = RemotePairing.localIp();
                String sec = secureUp ? TlsCert.secureBase(ip, securePort) : null;
                String tvName = RemotePairing.tvName(app);
                JSONObject selfObj = new JSONObject()
                        .put("name", tvName)
                        .put("ip", ip != null ? ip : JSONObject.NULL)
                        .put("port", port)
                        .put("secureUrl", sec != null ? sec : JSONObject.NULL)
                        .put("relayPeerId", RelayHost.peerId(app));
                return new JSONObject().put("ok", true)
                        .put("scanned", true)
                        .put("selfName", tvName)
                        .put("selfIp", ip != null ? ip : JSONObject.NULL)
                        .put("self", selfObj)
                        .put("peers", found);
            }
            case "/api/about":
                synchronized (TvWebRemoteServer.class) {
                    // TMDB is asked once per run; the page shows the rest instantly meanwhile.
                    if (aboutBio == null) {
                        aboutBio = MovieCatalog.personBio(app, com.cinetv.launcher.service.Creator.TMDB_PERSON, 4);
                        aboutPhoto = MovieCatalog.personPhoto(app, com.cinetv.launcher.service.Creator.TMDB_PERSON);
                    }
                }
                return new JSONObject().put("ok", true).put("bio", aboutBio).put("photo", aboutPhoto)
                        .put("name", com.cinetv.launcher.service.Creator.NAME)
                        .put("instagram", com.cinetv.launcher.service.Creator.INSTAGRAM)
                        .put("youtube", com.cinetv.launcher.service.Creator.YOUTUBE)
                        .put("imdb", com.cinetv.launcher.service.Creator.IMDB)
                        .put("tmdb", com.cinetv.launcher.service.Creator.TMDB_PERSON);
            default:
                return null;
        }
    }

    /** "iPhone", "Pixel 8", "Android phone"... from the browser's User-Agent. */
    static String deviceName(String agent) {
        if (agent == null) return "Phone";
        if (agent.contains("iPhone")) return "iPhone";
        if (agent.contains("iPad")) return "iPad";
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("Android [0-9.]+; ([^;)]+?)( Build|\\))").matcher(agent);
        if (m.find()) {
            String model = m.group(1).trim();
            if (!model.isEmpty() && !"K".equals(model)) return model;
        }
        if (agent.contains("Android")) return "Android";
        if (agent.contains("Macintosh")) return "Mac";
        if (agent.contains("Windows")) return "PC";
        return "Phone";
    }

    private static volatile String lastTyped = "";
    private static final List<JSONObject> sharedWatchlist = new ArrayList<>();

    private static synchronized void loadWatchlist() {
        if (!sharedWatchlist.isEmpty() || app == null) return;
        try {
            String raw = app.getSharedPreferences("cinetv_watchlist", Context.MODE_PRIVATE).getString("list", "[]");
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                sharedWatchlist.add(arr.getJSONObject(i));
            }
        } catch (Throwable ignored) {}
    }

    private static synchronized void saveWatchlist() {
        if (app == null) return;
        try {
            JSONArray arr = new JSONArray();
            for (JSONObject o : sharedWatchlist) arr.put(o);
            app.getSharedPreferences("cinetv_watchlist", Context.MODE_PRIVATE).edit().putString("list", arr.toString()).apply();
        } catch (Throwable ignored) {}
    }

    private static JSONObject api(String path, Map<String, String> q) throws Exception {
        RelayHost.notePhoneActive(app);
        JSONObject ok = new JSONObject().put("ok", true);
        final com.cinetv.launcher.party.CinePartyManager party = com.cinetv.launcher.party.CinePartyManager.get(app);
        switch (path) {
            case "/api/status":
                return ok.put("inputFocused", TvKeyInterceptorService.isInputFocused() || com.cinetv.launcher.MainActivity.isTvInputActive())
                        .put("shot", ScreenShot.id());
            case "/api/shot": {
                // the latest screenshot, inline so it also reaches a phone on the relay
                byte[] jpg = ScreenShot.latest();
                if (jpg == null) return new JSONObject().put("ok", false);
                return ok.put("id", ScreenShot.id())
                        .put("path", ScreenShot.lastSavedPath())
                        .put("jpg", android.util.Base64.encodeToString(jpg, android.util.Base64.NO_WRAP));
            }
            case "/api/shot/take": {
                if ("1".equals(q.get("sync"))) {
                    boolean taken = ScreenShot.takeSync(app);
                    byte[] jpg = ScreenShot.latest();
                    return new JSONObject()
                            .put("ok", taken && jpg != null)
                            .put("id", ScreenShot.id())
                            .put("path", ScreenShot.lastSavedPath())
                            .put("jpg", jpg == null ? "" : android.util.Base64.encodeToString(jpg, android.util.Base64.NO_WRAP))
                            .put("screenshots", ScreenShot.listSavedScreenshots());
                }
                ScreenShot.takeAsync(app, null);
                return ok;
            }
            case "/api/shot/list": {
                JSONArray shots = ScreenShot.listSavedScreenshots();
                return ok.put("screenshots", shots)
                        .put("items", shots)
                        .put("dir", ScreenShot.screenshotsDir().getAbsolutePath());
            }
            case "/api/files/list": {
                return listTvDirectory(q.get("dir"));
            }
            case "/api/files/delete": {
                return deleteTvFile(q.get("path"));
            }
            case "/api/files/rename": {
                return renameTvFile(q.get("path"), q.get("name"));
            }
            case "/api/files/mkdir": {
                return mkdirTvFolder(q.get("dir"), q.get("name"));
            }
            case "/api/files/open": {
                return openTvFile(q.get("path"));
            }
            case "/api/apk/install": {
                return installApkFile(q.get("path"));
            }
            case "/api/gamze/chat": {
                String msg = clip(q.get("q"), 1000);
                String mode = clip(q.get("mode"), 20);
                JSONObject chatRes = com.cinetv.launcher.ai.MovieAssistant.chatWithGamze(app, msg, mode);
                if ("1".equals(q.get("speak")) && chatRes.optBoolean("ok")) {
                    final String voice = chatRes.optString("voice", "").trim();
                    final String spoken = !voice.isEmpty() ? voice : chatRes.optString("reply", "").trim();
                    if (!spoken.isEmpty()) {
                        post(() -> com.cinetv.launcher.ai.EmaLightningTts.speak(app, spoken));
                    }
                }
                final JSONArray mvArr = chatRes.optJSONArray("movies");
                final String sTitle = chatRes.optString("shelfTitle", "");
                if (mvArr != null && mvArr.length() > 0 && com.cinetv.launcher.MainActivity.isInFront()) {
                    final List<MovieCatalog.Movie> tvMovies = new ArrayList<>();
                    for (int i = 0; i < mvArr.length(); i++) {
                        JSONObject mo = mvArr.optJSONObject(i);
                        if (mo == null) continue;
                        String poster = mo.optString("poster", "");
                        if (poster.isEmpty()) continue;
                        MovieCatalog.Movie m = new MovieCatalog.Movie();
                        m.title = mo.optString("title", "");
                        m.year = mo.optInt("year", 0);
                        m.posterUrl = poster;
                        m.imdbId = mo.optString("imdbId", "");
                        m.tmdbId = mo.optInt("tmdbId", 0);
                        m.type = mo.optString("type", "movie");
                        tvMovies.add(m);
                    }
                    if (!tvMovies.isEmpty()) {
                        post(() -> {
                            Controller c = controller;
                            if (c != null && com.cinetv.launcher.MainActivity.isInFront()) {
                                c.showSimilarOnTv(sTitle.isEmpty() ? "GAMZE SEÇKİSİ" : sTitle.toUpperCase(Locale.getDefault()), tvMovies);
                            }
                        });
                    }
                }
                return chatRes;
            }
            case "/api/gamze/history": {
                return ok.put("history", com.cinetv.launcher.ai.GamzeConversation.toJsonArray());
            }
            case "/api/gamze/clear": {
                com.cinetv.launcher.ai.GamzeConversation.clear();
                return ok.put("history", new JSONArray());
            }
            case "/api/system/restore-baseline": {
                final boolean handBackHome = "1".equals(q.get("home"));
                new Thread(() -> com.cinetv.launcher.device.DeviceTweaks.restoreAllToPreInstallState(app, handBackHome), "cinetv-web-baseline").start();
                return ok.put("restored", true);
            }
            case "/api/system/brain": {
                return ok.put("brain", com.cinetv.launcher.device.TvSystemBrain.snapshotJson(app));
            }
            case "/api/system/cec": {
                if (q.containsKey("enabled")) {
                    com.cinetv.launcher.device.TvSystemBrain.setHdmiCecEnabled(app, "1".equals(q.get("enabled")));
                }
                if (q.containsKey("wake")) {
                    com.cinetv.launcher.device.TvSystemBrain.setHdmiAutoWake(app, "1".equals(q.get("wake")));
                }
                if ("1".equals(q.get("pulse"))) {
                    com.cinetv.launcher.device.TvSystemBrain.sendCecWakePulse(app);
                }
                return ok.put("brain", com.cinetv.launcher.device.TvSystemBrain.snapshotJson(app));
            }
            case "/api/system/afr": {
                int mode = parseInt(q.get("mode"), com.cinetv.launcher.device.TvSystemBrain.AFR_ALWAYS);
                com.cinetv.launcher.device.TvSystemBrain.repairAdaptiveFrameRate(app, mode);
                return ok.put("matchFrameRate", mode)
                        .put("brain", com.cinetv.launcher.device.TvSystemBrain.snapshotJson(app));
            }
            case "/api/system/afr/repair": {
                com.cinetv.launcher.device.TvSystemBrain.repairAdaptiveFrameRateForNuvio(app);
                return ok.put("repaired", true)
                        .put("matchFrameRate", com.cinetv.launcher.device.TvSystemBrain.AFR_ALWAYS)
                        .put("brain", com.cinetv.launcher.device.TvSystemBrain.snapshotJson(app));
            }
            case "/api/system/allm": {
                boolean on = "1".equals(q.get("enabled"));
                com.cinetv.launcher.device.TvSystemBrain.setAllmGameMode(app, on);
                return ok.put("allm", on);
            }
            case "/api/system/surround": {
                int mode = parseInt(q.get("mode"), com.cinetv.launcher.device.TvSystemBrain.SURROUND_AUTO);
                com.cinetv.launcher.device.TvSystemBrain.setSurroundMode(app, mode);
                return ok.put("surroundMode", mode);
            }
            case "/api/nuvio/search": {
                String nq = clip(q.get("q"), 180);
                if (!nq.isEmpty()) {
                    if ("1".equals(q.get("open"))) {
                        com.cinetv.launcher.service.AppLauncher.openNuvioSearch(app, nq);
                        return ok.put("opened", true);
                    }
                    return ok.put("results", toJson(com.cinetv.launcher.service.NuvioSearchBridge.searchNuvio(app, nq, 24)));
                }
                return ok.put("results", new JSONArray());
            }
            case "/api/hello": {
                post(() -> {
                    Controller c = controller;
                    if (c != null) c.onPhoneConnected();
                });
                com.cinetv.launcher.service.ThemeManager.Theme activeTheme = com.cinetv.launcher.service.ThemeManager.current(app);
                return ok.put("name", RemotePairing.tvName(app))
                        .put("theme", activeTheme.id)
                        .put("themeName", activeTheme.name)
                        .put("accent", String.format(java.util.Locale.US, "#%06X", activeTheme.accent & 0xFFFFFF))
                        .put("accent2", String.format(java.util.Locale.US, "#%06X", activeTheme.accentSecondary & 0xFFFFFF))
                        .put("peers", PeerDiscovery.peers())
                        .put("shot", ScreenShot.id())
                        .put("tmdb", MovieCatalog.hasTmdb(app))
                        .put("calibration", PictureCalibration.capabilities(app))
                        .put("inputFocused", TvKeyInterceptorService.isInputFocused() || com.cinetv.launcher.MainActivity.isTvInputActive());
            }
            case "/api/catalog/trending": {
                String kind = clip(q.get("type"), 16);
                if (kind.isEmpty()) return ok.put("results", toJson(MovieCatalog.trending(app, 24)));
                return ok.put("results", toJson(MovieCatalog.trending(app, kind, parseInt(q.get("page"), 1), "1".equals(q.get("fresh")), parseInt(q.get("seed"), 0), 24)));
            }
            case "/api/catalog/search": {
                // The same assistant as the TV: people, themes, plots, series, or an answer.
                String text = clip(q.get("q"), 200);
                int page = parseInt(q.get("page"), 1);
                if (text.isEmpty()) return ok.put("results", new JSONArray());
                List<MovieCatalog.Movie> live = (page <= 1) ? com.cinetv.launcher.service.AnthologyLiveChannels.search(text, 6) : Collections.emptyList();
                String key = text.toLowerCase(java.util.Locale.ROOT);
                if (page > 1) {
                    List<MovieCatalog.Movie> shown;
                    synchronized (aiLists) {
                        shown = aiLists.get(key);
                    }
                    List<MovieCatalog.Movie> more = new ArrayList<>();
                    if (shown != null && !shown.isEmpty()) {
                        more = com.cinetv.launcher.ai.MovieAssistant.more(app, text, shown, 18);
                        more = freshOnly(more, shown);
                    }
                    if (more.isEmpty()) {
                        int startP = Math.max(1, page);
                        List<MovieCatalog.Movie> paged = MovieCatalog.searchRange(app, text, startP, 24);
                        if (shown != null && !shown.isEmpty()) {
                            more = freshOnly(paged, shown);
                        } else {
                            more = paged;
                        }
                    }
                    if (more.isEmpty() && shown != null && !shown.isEmpty()) {
                        more = freshOnly(similarTo(shown, page), shown);
                    }
                    synchronized (aiLists) {
                        if (shown != null) {
                            shown.addAll(more);
                        } else {
                            aiLists.put(key, new ArrayList<>(more));
                        }
                    }
                    return ok.put("results", toJson(more)).put("page", page).put("more", !more.isEmpty());
                }
                // While typing or quick search:
                if (!"1".equals(q.get("ai"))) {
                    List<MovieCatalog.Movie> found = new ArrayList<>(live);
                    List<MovieCatalog.Movie> s = MovieCatalog.searchRange(app, text, 1, 30);
                    found.addAll(s);
                    synchronized (aiLists) {
                        aiLists.put(key, new ArrayList<>(s));
                    }
                    return ok.put("results", toJson(found)).put("more", true);
                }
                com.cinetv.launcher.ai.MovieAssistant.Reply r = com.cinetv.launcher.ai.MovieAssistant.ask(app, text, 30);
                if (r.movies.isEmpty() && r.answer.isEmpty()) {
                    r.movies = MovieCatalog.searchRange(app, text, 1, 30);
                }
                synchronized (aiLists) {
                    aiLists.put(key, new ArrayList<>(r.movies));
                }
                List<MovieCatalog.Movie> merged = new ArrayList<>(live);
                merged.addAll(r.movies);
                return ok.put("results", toJson(merged)).put("title", r.title).put("answer", r.answer).put("more", !r.movies.isEmpty());
            }
            case "/api/catalog/similar": {
                int tmdb = parseInt(q.get("tmdb"), 0);
                String type = clip(q.get("type"), 16);
                String title = clip(q.get("title"), 200);
                List<MovieCatalog.Movie> sim = MovieCatalog.similar(app, tmdb, type, title, 30);
                return ok.put("results", toJson(sim)).put("title", title);
            }
            case "/api/catalog/details": {
                int tmdb = parseInt(q.get("tmdb"), 0);
                String imdb = clip(q.get("imdb"), 64);
                String type = clip(q.get("type"), 16);
                String title = clip(q.get("title"), 200);
                return MovieCatalog.fullCreditsAndDetails(app, tmdb, imdb, type, title);
            }
            case "/api/catalog/person": {
                int id = parseInt(q.get("id"), 0);
                String name = clip(q.get("name"), 120);
                String role = clip(q.get("role"), 32);
                List<MovieCatalog.Movie> credits = MovieCatalog.personCredits(app, id, name, role, 36);
                return ok.put("results", toJson(credits)).put("name", name).put("id", id);
            }
            case "/api/watchlist": {
                loadWatchlist();
                JSONArray arr = new JSONArray();
                for (JSONObject o : sharedWatchlist) arr.put(o);
                return ok.put("items", arr);
            }
            case "/api/watchlist/add": {
                loadWatchlist();
                final String title = clip(q.get("title"), 200);
                final String by = clip(q.get("by"), 100);
                final String poster = safeUrl(q.get("poster"));
                final int tmdb = parseInt(q.get("tmdb"), 0);
                final String type = clip(q.get("type"), 16);
                if (!title.isEmpty()) {
                    JSONObject item = new JSONObject()
                            .put("title", title)
                            .put("by", by.isEmpty() ? "Ev Halkı" : by)
                            .put("poster", poster)
                            .put("tmdb", tmdb)
                            .put("type", type)
                            .put("time", System.currentTimeMillis());
                    sharedWatchlist.add(0, item);
                    if (sharedWatchlist.size() > 50) sharedWatchlist.remove(sharedWatchlist.size() - 1);
                    saveWatchlist();
                    post(() -> {
                        Controller c = controller;
                        if (c != null) c.onWatchlistSuggested(title, by);
                    });
                }
                return ok;
            }
            case "/api/watchlist/remove": {
                loadWatchlist();
                final String title = clip(q.get("title"), 200);
                for (int i = 0; i < sharedWatchlist.size(); i++) {
                    if (title.equalsIgnoreCase(sharedWatchlist.get(i).optString("title"))) {
                        sharedWatchlist.remove(i);
                        break;
                    }
                }
                saveWatchlist();
                return ok;
            }
            case "/api/tv/similar": {
                final int tmdb = parseInt(q.get("tmdb"), 0);
                final String type = clip(q.get("type"), 16);
                final String title = clip(q.get("title"), 200);
                final boolean forceTv = "1".equals(q.get("force"));
                if (!canShowSearchOnTvNow(forceTv)) {
                    return ok.put("shownOnTv", false).put("reason", "playback_active");
                }
                post(() -> {
                    Controller c = controller;
                    if (c != null && canShowSearchOnTvNow(forceTv)) {
                        new Thread(() -> {
                            List<MovieCatalog.Movie> sim = MovieCatalog.similar(app, tmdb, type, title, 30);
                            if (!sim.isEmpty()) {
                                post(() -> {
                                    if (canShowSearchOnTvNow(forceTv)) {
                                        c.showSimilarOnTv((title.isEmpty() ? "Benzer Filmler" : title + " Benzeri").toUpperCase(Locale.getDefault()), sim);
                                    }
                                });
                            }
                        }).start();
                    }
                });
                return ok.put("shownOnTv", true);
            }
            case "/api/open": {
                final MovieCatalog.Movie m = new MovieCatalog.Movie();
                m.imdbId = clip(q.get("imdb"), 64);
                m.tmdbId = parseInt(q.get("tmdb"));
                m.type = "series".equals(q.get("type")) ? "series" : ("tv".equals(q.get("type")) ? "tv" : "movie");
                m.title = clip(q.get("title"), 200);
                m.posterUrl = safeUrl(q.get("poster"));
                final boolean direct = "1".equals(q.get("direct")) || "true".equalsIgnoreCase(q.get("direct"));
                if (!m.imdbId.startsWith("tt") && !m.imdbId.startsWith("tv:") && m.tmdbId > 0) {
                    m.imdbId = MovieCatalog.imdbFor(app, m.tmdbId, m.type);
                }
                if ((m.imdbId == null || (!m.imdbId.startsWith("tt") && !m.imdbId.startsWith("tv:"))) && !m.title.isEmpty()) {
                    try {
                        List<MovieCatalog.Movie> found = MovieCatalog.search(app, m.title, 4);
                        for (MovieCatalog.Movie cand : found) {
                            if (cand == null) continue;
                            String cid = cand.imdbId;
                            if ((cid == null || !cid.startsWith("tt")) && cand.tmdbId > 0) {
                                cid = MovieCatalog.imdbFor(app, cand.tmdbId, cand.type != null ? cand.type : m.type);
                            }
                            if (cid != null && (cid.startsWith("tt") || cid.startsWith("tv:"))) {
                                m.imdbId = cid;
                                if (m.tmdbId <= 0) m.tmdbId = cand.tmdbId;
                                if (m.posterUrl.isEmpty() && cand.posterUrl != null) m.posterUrl = cand.posterUrl;
                                break;
                            }
                        }
                    } catch (Throwable ignored) {}
                }
                if (m.imdbId == null || (!m.imdbId.startsWith("tt") && !m.imdbId.startsWith("tv:"))) {
                    if (!m.title.isEmpty()) {
                        CastResolver.updateStatus("playing", m.title + " aranıyor", 1);
                        post(() -> AppLauncher.openNuvioSearch(app, m.title));
                        return ok.put("fallback", "nuvio_search");
                    }
                    return new JSONObject().put("ok", false).put("error", "no_imdb");
                }
                CastResolver.updateStatus(direct ? "playing" : "opening_dvd", m.title.isEmpty() ? m.imdbId : m.title, 1);
                post(() -> {
                    Controller c = controller;
                    if (!direct && c != null) c.openTitle(m);
                    else AppLauncher.openInNuvio(app, m.title, m.imdbId, m.tmdbId, m.type, m.posterUrl);
                });
                return ok.put("imdb", m.imdbId).put("direct", direct);
            }
            case "/api/tv/voice_overlay": {
                post(() -> {
                    Controller c = controller;
                    if (c != null) c.triggerVoiceOverlay();
                    else AppLauncher.start(app, new Intent(app, com.cinetv.launcher.MainActivity.class)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT | Intent.FLAG_ACTIVITY_NO_ANIMATION)
                            .putExtra("action", "voice"));
                });
                return ok;
            }
            case "/api/wallpaper/reset": {
                com.cinetv.launcher.service.ThemeManager.resetCustomWallpaper(app);
                post(() -> {
                    Controller c = controller;
                    if (c != null) {
                        c.resetBackground();
                        c.onWallpaperChanged();
                    }
                });
                return ok;
            }
            case "/api/tv/search": {
                final String text = clip(q.get("q"), 200);
                final boolean forceTv = "1".equals(q.get("force"));
                if (text.isEmpty()) return ok.put("shownOnTv", false);
                if (!canShowSearchOnTvNow(forceTv)) {
                    return ok.put("shownOnTv", false).put("reason", "playback_active");
                }
                post(() -> {
                    if (!canShowSearchOnTvNow(forceTv)) return;
                    Controller c = controller;
                    if (c != null) c.searchOnTv(text);
                    else if (forceTv) AppLauncher.start(app, new Intent(app, com.cinetv.launcher.MainActivity.class)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT | Intent.FLAG_ACTIVITY_NO_ANIMATION)
                            .putExtra("action", "search").putExtra("query", text));
                });
                return ok.put("shownOnTv", true);
            }
            case "/api/cast/status": {
                return CastResolver.statusJson();
            }
            case "/api/cast/smart": {
                String raw = clip(q.get("url"), 2000);
                if (raw.isEmpty()) raw = clip(q.get("q"), 2000);
                if (raw.isEmpty()) return new JSONObject().put("ok", false).put("error", "empty");
                CastResolver.CastIntent ci = CastResolver.classifyCastInput(raw);
                if (ci.kind == CastResolver.InputKind.IMDB_TITLE || ci.kind == CastResolver.InputKind.TMDB_TITLE) {
                    final MovieCatalog.Movie m = new MovieCatalog.Movie();
                    m.imdbId = ci.imdbId;
                    m.tmdbId = ci.tmdbId;
                    m.type = ci.mediaType;
                    if (m.imdbId.isEmpty() && m.tmdbId > 0) {
                        m.imdbId = MovieCatalog.imdbFor(app, m.tmdbId, m.type);
                    }
                    if (m.tmdbId <= 0 && m.imdbId.startsWith("tt")) {
                        m.tmdbId = MovieCatalog.tmdbIdFromImdb(app, m.imdbId);
                    }
                    try {
                        MovieCatalog.Movie det = MovieCatalog.details(app, m);
                        if (det != null) {
                            if (det.title != null && !det.title.isEmpty()) m.title = det.title;
                            if (det.posterUrl != null && !det.posterUrl.isEmpty()) m.posterUrl = det.posterUrl;
                            if (det.year > 0) m.year = det.year;
                        }
                    } catch (Throwable ignored) {}
                    if (m.imdbId != null && (m.imdbId.startsWith("tt") || m.imdbId.startsWith("tv:"))) {
                        CastResolver.updateStatus("opening_dvd", m.title != null && !m.title.isEmpty() ? m.title : m.imdbId, 1);
                        post(() -> {
                            Controller c = controller;
                            if (c != null) c.openTitle(m);
                            else AppLauncher.openInNuvio(app, m.title, m.imdbId, m.tmdbId, m.type, m.posterUrl);
                        });
                        return ok.put("mode", "title").put("title", m.title == null ? "" : m.title).put("imdb", m.imdbId);
                    }
                }
                if (ci.kind == CastResolver.InputKind.YOUTUBE || ci.kind == CastResolver.InputKind.DIRECT_STREAM) {
                    final String u = ci.url;
                    if (!isPublicHttpUrl(u)) return new JSONObject().put("ok", false).put("error", "url");
                    final String title = clip(q.get("title"), 200);
                    post(() -> CastResolver.play(app, u, null, null, null, title.isEmpty() ? null : title));
                    return ok.put("mode", "play").put("url", u);
                }
                if (ci.kind == CastResolver.InputKind.SEARCH_QUERY && !ci.query.isEmpty()) {
                    try {
                        List<MovieCatalog.Movie> res = MovieCatalog.search(app, ci.query, 4);
                        if (!res.isEmpty()) {
                            final MovieCatalog.Movie top = res.get(0);
                            if ((top.imdbId == null || !top.imdbId.startsWith("tt")) && top.tmdbId > 0) {
                                top.imdbId = MovieCatalog.imdbFor(app, top.tmdbId, top.type != null ? top.type : "movie");
                            }
                            if (top.imdbId != null && top.imdbId.startsWith("tt")) {
                                CastResolver.updateStatus("opening_dvd", top.title, 1);
                                post(() -> {
                                    Controller c = controller;
                                    if (c != null) c.openTitle(top);
                                    else AppLauncher.openInNuvio(app, top.title, top.imdbId, top.tmdbId, top.type, top.posterUrl);
                                });
                                return ok.put("mode", "title").put("title", top.title).put("imdb", top.imdbId);
                            }
                        }
                    } catch (Throwable ignored) {}
                    final String queryText = ci.query;
                    post(() -> {
                        Controller c = controller;
                        if (c != null) c.searchOnTv(queryText);
                        else AppLauncher.openNuvioSearch(app, queryText);
                    });
                    return ok.put("mode", "search").put("query", queryText);
                }
                // Web page: return normalized URL so phone can launch embedded ad-skipping browser cleanly
                if (!ci.url.isEmpty() && isPublicHttpUrl(ci.url)) {
                    return ok.put("mode", "browse").put("url", ci.url);
                }
                return new JSONObject().put("ok", false).put("error", "url");
            }
            case "/api/cast/find": {
                String u = CastResolver.extractUrl(clip(q.get("url"), 2000));
                JSONArray videos = new JSONArray();
                if (isPublicHttpUrl(u)) {
                    for (CastResolver.Video v : CastResolver.find(app, u)) {
                        videos.put(new JSONObject().put("url", v.url).put("label", v.label).put("ref", v.referrer == null ? "" : v.referrer));
                    }
                }
                return ok.put("videos", videos);
            }
            case "/api/browse/open": {
                String u = CastResolver.extractUrl(clip(q.get("url"), 2000));
                if (u.isEmpty()) {
                    u = clip(q.get("url"), 2000);
                    if (!u.startsWith("http")) u = "https://" + u;
                }
                if (!isPublicHttpUrl(u)) return new JSONObject().put("ok", false).put("error", "url");
                String ref = clip(q.get("ref"), 2000);
                try {
                    CastBrowser.shape(Float.parseFloat(clip(q.get("ar"), 8)));
                } catch (Throwable ignored) {
                }
                CastBrowser.open(app, u, ref.startsWith("http") ? ref : null);
                return ok;
            }
            case "/api/browse/tap":
                CastBrowser.tap(parseFloat(q.get("x")), parseFloat(q.get("y")));
                return ok;
            case "/api/browse/scroll":
                CastBrowser.scroll(parseFloat(q.get("dy")));
                return ok;
            case "/api/browse/back":
                CastBrowser.back();
                return ok;
            case "/api/browse/reload":
                CastBrowser.reload();
                return ok;
            case "/api/browse/type":
                CastBrowser.type(clip(q.get("q"), 300), "1".equals(q.get("enter")));
                return ok;
            case "/api/browse/close":
                CastBrowser.close();
                return ok;
            case "/api/browse/status":
                return CastBrowser.status();
            case "/api/cast/play": {
                final String rawUrl = clip(q.get("url"), 2000);
                final String extracted = CastResolver.extractUrl(rawUrl);
                final String u = extracted.isEmpty() ? rawUrl : extracted;
                final String ref = clip(q.get("ref"), 2000);
                final String origin = clip(q.get("origin"), 500);
                final String cookie = clip(q.get("cookie"), 2000);
                final String title = clip(q.get("title"), 200);
                if (!u.startsWith("http://") && !u.startsWith("https://")) return new JSONObject().put("ok", false);
                post(() -> CastResolver.play(app, u, ref.isEmpty() ? null : ref, origin.isEmpty() ? null : origin,
                        cookie.isEmpty() ? null : cookie, title.isEmpty() ? null : title));
                return ok;
            }
            case "/api/tv/voice": {
                final String said = clip(q.get("q"), 200);
                if (!said.isEmpty()) post(() -> {
                    Controller c = controller;
                    if (c != null) c.voiceOnTv(said);
                });
                return ok;
            }
            case "/api/tv/typing": {
                final String text = clip(q.get("q"), 200);
                post(() -> {
                    Controller c = controller;
                    if (c != null && com.cinetv.launcher.MainActivity.isInFront()) c.mirrorSearch(text);
                });
                return ok;
            }
            case "/api/settings": {
                post(() -> {
                    com.cinetv.launcher.MainActivity ma = com.cinetv.launcher.MainActivity.instance;
                    if (ma != null && com.cinetv.launcher.MainActivity.isInFront()) {
                        ma.runOnUiThread(ma::onSettings);
                    } else {
                        AppLauncher.start(app, new Intent(app, com.cinetv.launcher.MainActivity.class)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT | Intent.FLAG_ACTIVITY_NO_ANIMATION)
                                .putExtra("action", "settings"));
                    }
                });
                return ok;
            }
            case "/api/keys":
            case "/api/setup": {
                final String tmdb = clip(q.get("tmdb"), 512);
                final String ai = clip(q.get("ai"), 512);
                final String mdblist = clip(q.get("mdblist"), 256);
                final String name = clip(q.get("name"), 60);
                boolean changed = false;
                if (!tmdb.isEmpty()) {
                    if (tmdb.length() > 60 || tmdb.startsWith("eyJ")) {
                        com.cinetv.launcher.service.SecretStore.put(app, com.cinetv.launcher.service.SecretStore.TMDB_READ_TOKEN, tmdb);
                    } else {
                        com.cinetv.launcher.service.SecretStore.put(app, com.cinetv.launcher.service.SecretStore.TMDB_KEY, tmdb);
                    }
                    changed = true;
                }
                if (!ai.isEmpty()) {
                    com.cinetv.launcher.service.SecretStore.put(app, com.cinetv.launcher.service.SecretStore.AI_KEY, ai);
                    changed = true;
                }
                if (!mdblist.isEmpty()) {
                    com.cinetv.launcher.service.SecretStore.put(app, com.cinetv.launcher.service.SecretStore.MDBLIST_KEY, mdblist);
                    changed = true;
                }
                if (!name.isEmpty()) {
                    com.cinetv.launcher.ai.GamzeMemory.setName(app, name);
                    changed = true;
                }
                if (changed) {
                    post(() -> {
                        com.cinetv.launcher.MainActivity ma = com.cinetv.launcher.MainActivity.instance;
                        if (ma != null) {
                            ma.onCredentialsUpdated();
                        }
                    });
                }
                return ok.put("hasTmdb", MovieCatalog.hasTmdb(app))
                        .put("hasAi", com.cinetv.launcher.service.SecretStore.has(app, com.cinetv.launcher.service.SecretStore.AI_KEY))
                        .put("name", com.cinetv.launcher.ai.GamzeMemory.name(app));
            }
            case "/api/cinesub": {
                final String csTitle = q.get("title");
                final String csInsight = q.get("insight");
                final String csQuery = q.get("query");
                post(() -> {
                    if (csQuery != null && !csQuery.trim().isEmpty()) {
                        com.cinetv.launcher.ui.CineSubOverlay.searchTriviaAndDiscovery(app, csQuery.trim(), null);
                    } else if (csInsight != null && !csInsight.isEmpty()) {
                        com.cinetv.launcher.ui.CineSubOverlay.showInsight(app, csTitle, csInsight);
                    } else {
                        com.cinetv.launcher.ui.CineSubOverlay.trigger(app);
                    }
                });
                return ok;
            }
            case "/api/party/join": {
                return party.join(q.get("id"), q.get("name"));
            }
            case "/api/party/leave": {
                party.leave(q.get("id"));
                return ok;
            }
            case "/api/party/state": {
                // Long poll: answers as soon as the room changes past the phone's version, or after 12 s.
                long seen = parseLong(q.get("v"));
                if (seen > 0 && seen >= party.version()) party.awaitChange(seen, 12_000);
                return party.state(q.get("id"));
            }
            case "/api/party/open": {
                final String game = q.get("game") == null ? "" : q.get("game");
                final boolean again = "1".equals(q.get("again"));
                post(() -> {
                    com.cinetv.launcher.MainActivity ma = com.cinetv.launcher.MainActivity.instance;
                    if (ma == null || !com.cinetv.launcher.MainActivity.isInFront()) {
                        String act = "snake".equalsIgnoreCase(game) ? "show_snakephile_live"
                                : "roulette".equalsIgnoreCase(game) ? "show_cineroulette_live"
                                : "sessiz".equalsIgnoreCase(game) ? "show_cinesessiz_live"
                                : "show_cinequiz_live";
                        AppLauncher.start(app, new Intent(app, com.cinetv.launcher.MainActivity.class)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT | Intent.FLAG_ACTIVITY_NO_ANIMATION)
                                .putExtra("action", act));
                        if (ma == null) return;
                    }
                    if ("snake".equals(game)) ma.showLiveSnakePhileScene();
                    else {
                        try {
                            com.cinetv.launcher.party.CinePartyManager.Mode m = com.cinetv.launcher.party.CinePartyManager.Mode.valueOf(game.toUpperCase(Locale.ROOT));
                            // "Play again": the same game starts over (opening the game already on screen does nothing)
                            if (again) party.open(m);
                            ma.showParty(m);
                        } catch (IllegalArgumentException ignored) {
                        }
                    }
                });
                return ok;
            }
            case "/api/party/close": {
                party.close();
                post(() -> {
                    com.cinetv.launcher.MainActivity ma = com.cinetv.launcher.MainActivity.instance;
                    if (ma != null) ma.hidePartyStage();
                });
                return ok;
            }
            case "/api/party/quiz/settings": {
                party.quizSettings(q.get("id"), q.get("minutes") == null ? -1 : (int) parseLong(q.get("minutes")),
                        (int) parseLong(q.get("seconds")), q.get("difficulty") == null ? -1 : (int) parseLong(q.get("difficulty")),
                        q.get("category") == null ? -1 : (int) parseLong(q.get("category")));
                return ok;
            }
            case "/api/party/quiz/end": {
                party.quizEnd(q.get("id"));
                return ok;
            }
            case "/api/party/quiz/start": {
                party.quizStart(q.get("id"));
                return ok;
            }
            case "/api/party/quiz/answer": {
                return new JSONObject().put("ok", party.quizAnswer(q.get("id"), q.get("answer")));
            }
            case "/api/party/pick": {
                return new JSONObject().put("ok", party.pickFilm(q.get("id"), q.get("title")));
            }
            case "/api/party/roulette/load": {
                String poster = q.get("poster");
                if (poster != null && !poster.startsWith("https://")) poster = null;
                return new JSONObject().put("ok", party.rouletteLoad(q.get("id"), clip(q.get("title"), 120), poster, (int) parseLong(q.get("year"))));
            }
            case "/api/party/roulette/fill": {
                party.rouletteFill(q.get("id"), q.get("mood"));
                return ok;
            }
            case "/api/party/roulette/start": {
                party.rouletteStart(q.get("id"));
                return ok;
            }
            case "/api/party/roulette/pull": {
                return new JSONObject().put("ok", party.roulettePull(q.get("id")));
            }
            case "/api/party/roulette/spin": {
                return new JSONObject().put("ok", party.rouletteSpin(q.get("id")));
            }
            case "/api/party/roulette/play": {
                String film = party.chosenFilm();
                if (!film.isEmpty()) party.launch(film);
                return ok;
            }
            case "/api/party/sessiz/start": {
                party.sessizStart(q.get("id"));
                return ok;
            }
            case "/api/party/sessiz/guess": {
                return new JSONObject().put("ok", true).put("correct", party.sessizGuess(q.get("id"), q.get("guess")));
            }
            case "/api/party/sessiz/choose": {
                return new JSONObject().put("ok", party.sessizChoose(q.get("id"), clip(q.get("title"), 120), clip(q.get("original"), 120),
                        q.get("image"), q.get("type"), clip(q.get("year"), 4)));
            }
            case "/api/party/sessiz/suggest": {
                party.sessizSuggest(q.get("id"));
                return ok;
            }
            case "/api/party/sessiz/pass": {
                party.sessizPass(q.get("id"));
                return ok;
            }
            case "/api/party/sessiz/hint": {
                party.sessizHint(q.get("id"));
                return ok;
            }
            case "/api/game/snake/launch": {
                post(() -> {
                    com.cinetv.launcher.MainActivity ma = com.cinetv.launcher.MainActivity.instance;
                    if (ma != null) ma.showLiveSnakePhileScene();
                });
                return ok;
            }
            case "/api/acoustics/sweep": {
                com.cinetv.launcher.device.AcousticsCalibrator.playSweep(app, null);
                return ok;
            }
            case "/api/acoustics/calibrate": {
                try {
                    org.json.JSONObject prof = new org.json.JSONObject();
                    for (Map.Entry<String, String> entry : q.entrySet()) {
                        prof.put(entry.getKey(), entry.getValue());
                    }
                    com.cinetv.launcher.device.AcousticsCalibrator.applyCalibrationProfile(app, prof);
                } catch (Throwable ignored) {}
                return ok;
            }
            case "/api/acoustics/reset": {
                com.cinetv.launcher.device.AcousticsCalibrator.resetCalibration(app);
                return ok;
            }
            case "/api/game/cinesub/launch": {
                post(() -> {
                    com.cinetv.launcher.ui.CineSubOverlay.trigger(app);
                });
                return ok;
            }
            case "/api/mouse": {
                // the air mouse: many small moves a second, applied on the main thread in order
                final float dx = parseFloat(q.get("dx")), dy = parseFloat(q.get("dy"));
                post(() -> AirMouse.move(app, dx, dy));
                return ok;
            }
            case "/api/mouse/click":
                AirMouse.click(app);
                return ok;
            case "/api/mouse/scroll":
                AirMouse.scroll(app, parseFloat(q.get("dy")));
                return ok;
            case "/api/mouse/off":
                AirMouse.off(app);
                return ok;
            case "/api/power/off":
                if (!KeyBridge.powerOff(app)) {
                    boolean adbPower = LocalAdb.isAvailable() && LocalAdb.shell(app, "svc power shutdown || reboot -p", 3_000);
                    if (!adbPower) {
                        com.cinetv.launcher.device.DeviceTweaks.sleepPanel(app);
                    }
                }
                return ok;
            case "/api/key":
                sendKey(parseInt(q.get("code")), "1".equals(q.get("long")));
                return ok;
            case "/api/sleep": {
                // the next sleep-timer choice (off, 15, 30 ... 120 minutes), or the minutes given
                final String m = q.get("min");
                final int minutes = m != null ? parseInt(m) : com.cinetv.launcher.device.NightCare.nextSleepChoice(app);
                post(() -> com.cinetv.launcher.device.NightCare.setSleep(app, Math.max(0, Math.min(240, minutes))));
                return new JSONObject().put("ok", true).put("minutes", Math.max(0, Math.min(240, minutes)));
            }
            case "/api/type": {
                final String text = clip(q.get("q"), 300);
                final String add = q.get("add");
                final String delStr = q.get("del");
                final boolean enter = "1".equals(q.get("enter"));
                boolean enterHandled = false;

                if (delStr != null || add != null) {
                    final int del = delStr != null ? parseInt(delStr) : 0;
                    // Primary ADB-free path: Accessibility ACTION_SET_TEXT & MainActivity EditText
                    boolean handledNatively = TvKeyInterceptorService.applyRemoteTyping(del, add, null, enter);
                    if (handledNatively && enter) enterHandled = true;
                    if (!handledNatively) {
                        if (del > 0 && !KeyBridge.delete(app, del) && !com.cinetv.launcher.MainActivity.isInFront() && LocalAdb.isAvailable()) {
                            LocalAdb.shell(app, "input keyevent 67", 1000);
                        }
                        if (add != null && !add.isEmpty() && !KeyBridge.text(app, add) && !com.cinetv.launcher.MainActivity.isInFront() && LocalAdb.isAvailable()) {
                            String safe = add.replace("'", "'\\''").replace(" ", "%s");
                            LocalAdb.shell(app, "input text '" + safe + "'", 1200);
                        }
                    }
                } else if (!text.isEmpty()) {
                    boolean replaced = TvKeyInterceptorService.applyRemoteTyping(0, null, text, enter);
                    if (replaced && enter) enterHandled = true;
                    if (!replaced) {
                        String prev = lastTyped;
                        if (prev == null) prev = "";
                        if (text.startsWith(prev)) {
                            String diff = text.substring(prev.length());
                            if (!diff.isEmpty() && !KeyBridge.text(app, diff) && !com.cinetv.launcher.MainActivity.isInFront() && LocalAdb.isAvailable()) {
                                LocalAdb.shell(app, "input text '" + diff.replace("'", "'\\''").replace(" ", "%s") + "'", 1200);
                            }
                        } else if (prev.startsWith(text)) {
                            int del = prev.length() - text.length();
                            if (del > 0 && !KeyBridge.delete(app, del) && !com.cinetv.launcher.MainActivity.isInFront() && LocalAdb.isAvailable()) {
                                LocalAdb.shell(app, "input keyevent 67", 1000);
                            }
                        } else {
                            int common = 0;
                            while (common < prev.length() && common < text.length() && prev.charAt(common) == text.charAt(common)) common++;
                            int del = prev.length() - common;
                            String diff = text.substring(common);
                            if (del > 0 && !KeyBridge.delete(app, del) && !com.cinetv.launcher.MainActivity.isInFront() && LocalAdb.isAvailable()) {
                                LocalAdb.shell(app, "input keyevent 67", 1000);
                            }
                            if (!diff.isEmpty() && !KeyBridge.text(app, diff) && !com.cinetv.launcher.MainActivity.isInFront() && LocalAdb.isAvailable()) {
                                LocalAdb.shell(app, "input text '" + diff.replace("'", "'\\''").replace(" ", "%s") + "'", 1200);
                            }
                        }
                    }
                    lastTyped = text;
                }

                if (enter) {
                    lastTyped = "";
                    if (!enterHandled) {
                        if (!KeyBridge.key(app, android.view.KeyEvent.KEYCODE_ENTER, false)) {
                            TvKeyInterceptorService keys = TvKeyInterceptorService.getInstance();
                            if (com.cinetv.launcher.MainActivity.isInFront()) {
                                post(() -> {
                                    com.cinetv.launcher.MainActivity ma = com.cinetv.launcher.MainActivity.instance;
                                    if (ma != null) {
                                        ma.dispatchKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_ENTER));
                                        ma.dispatchKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_ENTER));
                                    }
                                });
                            } else if (keys == null || !keys.dispatchAccessibilityKey(android.view.KeyEvent.KEYCODE_ENTER, false)) {
                                if (LocalAdb.isAvailable()) LocalAdb.shell(app, "input keyevent 66", 1000);
                            }
                        }
                    }
                    if (!text.isEmpty() && com.cinetv.launcher.MainActivity.isInFront() && !TvKeyInterceptorService.isInputFocused()) {
                        post(() -> {
                            Controller c = controller;
                            if (c != null) c.searchOnTv(text);
                        });
                    }
                }
                return ok;
            }
            case "/api/launch": {
                final String pkg = q.get("pkg");
                if (pkg != null && pkg.matches("[a-zA-Z0-9_.]{3,128}")) post(() -> AppLauncher.launch(app, pkg));
                return ok;
            }
            case "/api/apps": {
                JSONArray apps = new JSONArray();
                for (AppCatalog.Entry e : AppCatalog.allApps(app)) {
                    apps.put(new JSONObject().put("pkg", e.packageName).put("label", e.label));
                }
                return ok.put("apps", apps);
            }
            case "/api/screensaver":
                post(() -> {
                    Controller c = controller;
                    if (c != null) c.showScreensaver();
                });
                return ok;
            case "/api/calibration":
                return ok.put("calibration", PictureCalibration.capabilities(app));
            case "/api/calibration/set":
                PictureCalibration.set(app, clip(q.get("name"), 20), parseInt(q.get("value")));
                return ok;
            case "/api/calibration/warmth":
                PictureCalibration.setWarmth(app, parseInt(q.get("k")));
                return ok;
            case "/api/calibration/preset":
                PictureCalibration.applyPreset(app, clip(q.get("name"), 20));
                return ok.put("calibration", PictureCalibration.capabilities(app));
            case "/api/calibration/reset":
                PictureCalibration.reset(app);
                return ok.put("calibration", PictureCalibration.capabilities(app));
            case "/api/calibration/pattern": {
                final String pattern = clip(q.get("name"), 20);
                post(() -> {
                    Controller c = controller;
                    if (c != null) c.showCalibrationPattern(pattern);
                });
                return ok;
            }
            default:
                return new JSONObject().put("ok", false).put("error", "unknown");
        }
    }

    private static void sendKey(final int code, final boolean longPress) {
        if (code <= 0 || code > 400) return;
        AudioManager am = (AudioManager) app.getSystemService(Context.AUDIO_SERVICE);
        if (am != null && (code == 24 || code == 25 || code == 164)) {
            int dir = code == 24 ? AudioManager.ADJUST_RAISE : code == 25 ? AudioManager.ADJUST_LOWER : AudioManager.ADJUST_TOGGLE_MUTE;
            am.adjustStreamVolume(AudioManager.STREAM_MUSIC, dir, AudioManager.FLAG_SHOW_UI);
            return;
        }
        if (code == 3) {
            post(() -> AppLauncher.goHome(app));
            return;
        }
        // Fast 0ms UI-thread dispatch when CineTV is in front (except system power/input keys)
        com.cinetv.launcher.MainActivity ma = com.cinetv.launcher.MainActivity.instance;
        if (ma != null && com.cinetv.launcher.MainActivity.isInFront() && code != 26 && code != 178 && code != 176) {
            post(() -> {
                try {
                    if (longPress) {
                        long now = android.os.SystemClock.uptimeMillis();
                        ma.dispatchKeyEvent(new android.view.KeyEvent(now, now, android.view.KeyEvent.ACTION_DOWN, code, 0));
                        ma.dispatchKeyEvent(new android.view.KeyEvent(now, now + 600, android.view.KeyEvent.ACTION_DOWN, code, 1, 0, -1, 0, android.view.KeyEvent.FLAG_LONG_PRESS));
                        ma.dispatchKeyEvent(new android.view.KeyEvent(now, now + 650, android.view.KeyEvent.ACTION_UP, code, 0));
                    } else {
                        long now = android.os.SystemClock.uptimeMillis();
                        ma.dispatchKeyEvent(new android.view.KeyEvent(now, now, android.view.KeyEvent.ACTION_DOWN, code, 0));
                        ma.dispatchKeyEvent(new android.view.KeyEvent(now, now, android.view.KeyEvent.ACTION_UP, code, 0));
                    }
                } catch (Throwable ignored) {}
            });
            return;
        }
        // System-wide key injection in any foreground app (Nuvio, YouTube, Nova Player, live TV, settings)
        if (KeyBridge.key(app, code, longPress)) return;
        // System-wide media transport keys work across all media players via AudioManager even without ADB
        if (am != null && (code == 85 || code == 86 || code == 87 || code == 88 || code == 89 || code == 90 || code == 126 || code == 127)) {
            try {
                long now = android.os.SystemClock.uptimeMillis();
                am.dispatchMediaKeyEvent(new android.view.KeyEvent(now, now, android.view.KeyEvent.ACTION_DOWN, code, 0));
                am.dispatchMediaKeyEvent(new android.view.KeyEvent(now, now, android.view.KeyEvent.ACTION_UP, code, 0));
                return;
            } catch (Throwable ignored) {}
        }
        if (code == 176) {
            post(() -> AppLauncher.start(app, new Intent(android.provider.Settings.ACTION_SETTINGS)));
            return;
        }
        TvKeyInterceptorService keys = TvKeyInterceptorService.getInstance();
        if (keys != null && keys.dispatchAccessibilityKey(code, longPress)) return;
        // Fallback to LocalAdb keyevent injection only when ADB is available and Accessibility didn't handle it
        if (LocalAdb.isAvailable() && LocalAdb.shell(app, (longPress ? "input keyevent --longpress " : "input keyevent ") + code, 1000)) {
            return;
        }
        try {
            new Instrumentation().sendKeyDownUpSync(code);
        } catch (Throwable ignored) {
        }
    }

    /** Pages the TV may fetch for the phone: the internet, not this TV or other devices at home. */
    private static boolean isPublicHttpUrl(String u) {
        if (!u.startsWith("http://") && !u.startsWith("https://")) return false;
        String host = android.net.Uri.parse(u).getHost();
        if (host == null) return false;
        host = host.toLowerCase(java.util.Locale.ROOT);
        return !(host.equals("localhost") || host.endsWith(".local") || host.startsWith("127.") || host.startsWith("10.")
                || host.startsWith("192.168.") || host.matches("172\\.(1[6-9]|2[0-9]|3[01])\\..*") || host.startsWith("169.254.")
                || host.equals("0.0.0.0") || host.startsWith("["));
    }

    private static boolean isAllowedHost(String host) {
        if (host == null) return true;
        String h = host.contains(":") ? host.substring(0, host.lastIndexOf(':')) : host;
        if ("localhost".equals(h) || "127.0.0.1".equals(h)) return true;
        for (String localIp : RemotePairing.allLocalIps()) {
            if (h.equals(localIp) || TlsCert.isSecureHost(h, localIp)) return true;
        }
        return false;
    }

    /** Permits LAN/local IP hosts for DIAL while still blocking public-domain DNS rebinding. */
    private static boolean isAllowedDialHost(String host) {
        if (host == null || isAllowedHost(host)) return true;
        String h = host.trim().toLowerCase(java.util.Locale.ROOT);
        if (h.startsWith("[")) {
            int end = h.indexOf(']');
            if (end > 0) h = h.substring(1, end);
        } else if (h.contains(":")) {
            h = h.substring(0, h.lastIndexOf(':'));
        }
        return h.equals("localhost") || h.endsWith(".local") || h.startsWith("127.")
                || h.startsWith("10.") || h.startsWith("192.168.")
                || h.matches("172\\.(1[6-9]|2[0-9]|3[01])\\..*") || h.startsWith("169.254.")
                || h.startsWith("fe80:") || h.startsWith("fc") || h.startsWith("fd") || h.equals("::1");
    }

    /** Decodes an HTTP/1.1 Transfer-Encoding: chunked body up to maxBytes (used by mobile DIAL clients). */
    private static String readChunkedBody(java.io.InputStream in, int maxBytes) throws java.io.IOException {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        while (out.size() < maxBytes) {
            String sizeLine = readLine(in);
            if (sizeLine == null) break;
            int semi = sizeLine.indexOf(';');
            String hex = (semi >= 0 ? sizeLine.substring(0, semi) : sizeLine).trim();
            if (hex.isEmpty()) continue;
            int chunkLen;
            try {
                chunkLen = Integer.parseInt(hex, 16);
            } catch (NumberFormatException e) {
                break;
            }
            if (chunkLen <= 0) {
                readLine(in);
                break;
            }
            int remaining = chunkLen;
            byte[] buf = new byte[Math.min(remaining, 2048)];
            while (remaining > 0) {
                int n = in.read(buf, 0, Math.min(buf.length, remaining));
                if (n <= 0) break;
                int keep = Math.min(n, maxBytes - out.size());
                if (keep > 0) out.write(buf, 0, keep);
                remaining -= n;
            }
            readLine(in);
        }
        return out.toString("UTF-8");
    }

    private static boolean constantTimeEquals(String a, String b) {
        if (a == null || b == null) return false;
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }

    private static JSONArray toJson(List<MovieCatalog.Movie> list) {
        JSONArray arr = new JSONArray();
        for (MovieCatalog.Movie m : list) arr.put(m.toJson());
        return arr;
    }

    private static void asset(OutputStream out, String path, String mime) throws Exception {
        asset(out, path, mime, false);
    }

    private static void asset(OutputStream out, String path, String mime, boolean headOnly) throws Exception {
        try (InputStream in = app.getAssets().open(path)) {
            byte[] body = Http.readAll(in);
            if (headOnly) {
                String head = "HTTP/1.1 200 OK\r\n"
                        + "Content-Type: " + mime + "\r\n"
                        + "Content-Length: " + body.length + "\r\n"
                        + "Cache-Control: no-store\r\n"
                        + "Connection: close\r\n\r\n";
                out.write(head.getBytes(StandardCharsets.UTF_8));
                out.flush();
            } else {
                send(out, 200, mime, body);
            }
        } catch (java.io.FileNotFoundException e) {
            send(out, 404, "text/plain", new byte[0]);
        }
    }

    private static void assetCacheable(OutputStream out, String path, String mime) throws Exception {
        assetCacheable(out, path, mime, false);
    }

    private static void assetCacheable(OutputStream out, String path, String mime, boolean headOnly) throws Exception {
        try (InputStream in = app.getAssets().open(path)) {
            byte[] body = Http.readAll(in);
            String head = "HTTP/1.1 200 OK\r\n"
                    + "Content-Type: " + mime + "\r\n"
                    + "Content-Length: " + body.length + "\r\n"
                    + "Cache-Control: public, max-age=86400\r\n"
                    + "Access-Control-Allow-Origin: *\r\n"
                    + "X-Content-Type-Options: nosniff\r\n"
                    + "Connection: close\r\n\r\n";
            out.write(head.getBytes(StandardCharsets.UTF_8));
            if (!headOnly) out.write(body);
            out.flush();
        } catch (java.io.FileNotFoundException e) {
            send(out, 404, "text/plain", new byte[0]);
        }
    }

    private static void json(OutputStream out, JSONObject body) throws Exception {
        send(out, 200, "application/json; charset=utf-8", body.toString().getBytes(StandardCharsets.UTF_8));
    }

    private static void send(OutputStream out, int code, String mime, byte[] body) throws Exception {
        String head = "HTTP/1.1 " + code + " " + (code == 200 ? "OK" : "Error") + "\r\n"
                + "Content-Type: " + mime + "\r\n"
                + "Content-Length: " + body.length + "\r\n"
                + "Cache-Control: no-store\r\n"
                + "X-Content-Type-Options: nosniff\r\n"
                + "Referrer-Policy: no-referrer\r\n"
                + "Connection: close\r\n\r\n";
        out.write(head.getBytes(StandardCharsets.UTF_8));
        out.write(body);
        out.flush();
    }

    private static String mime(String name) {
        if (name.endsWith(".js")) return "application/javascript; charset=utf-8";
        if (name.endsWith(".css")) return "text/css; charset=utf-8";
        if (name.endsWith(".svg")) return "image/svg+xml";
        if (name.endsWith(".png")) return "image/png";
        if (name.endsWith(".jpg") || name.endsWith(".jpeg")) return "image/jpeg";
        if (name.endsWith(".webmanifest") || name.endsWith(".json")) return "application/manifest+json";
        return "application/octet-stream";
    }

    private static Map<String, String> query(String uri) {
        Map<String, String> out = new HashMap<>();
        int i = uri.indexOf('?');
        if (i < 0) return out;
        for (String pair : uri.substring(i + 1).split("&")) {
            int eq = pair.indexOf('=');
            if (eq <= 0) continue;
            try {
                out.put(pair.substring(0, eq), URLDecoder.decode(pair.substring(eq + 1), "UTF-8"));
            } catch (Throwable ignored) {
            }
        }
        return out;
    }

    /** The phone's last curated lists by request, so scrolling can continue them (a few kept, oldest dropped). */
    private static final java.util.Map<String, List<MovieCatalog.Movie>> aiLists = new java.util.LinkedHashMap<String, List<MovieCatalog.Movie>>(8, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(java.util.Map.Entry<String, List<MovieCatalog.Movie>> e) {
            return size() > 6;
        }
    };

    private static List<MovieCatalog.Movie> freshOnly(List<MovieCatalog.Movie> list, List<MovieCatalog.Movie> shown) {
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (MovieCatalog.Movie m : shown) seen.add(listKey(m));
        List<MovieCatalog.Movie> out = new ArrayList<>();
        for (MovieCatalog.Movie m : list) {
            if (m.posterUrl == null || m.posterUrl.isEmpty()) continue;
            if (seen.add(listKey(m))) out.add(m);
        }
        return out;
    }

    private static String listKey(MovieCatalog.Movie m) {
        return m.tmdbId > 0 ? "t" + m.tmdbId : (m.title + "|" + m.year).toLowerCase(java.util.Locale.ROOT);
    }

    /** Without the AI (no key, or its quota spent): films like the ones on the list, two of them per page. */
    private static List<MovieCatalog.Movie> similarTo(List<MovieCatalog.Movie> shown, int page) {
        List<MovieCatalog.Movie> out = new ArrayList<>();
        int from = Math.max(0, (page - 2) * 2);
        for (int i = from; i < shown.size() && i < from + 2; i++) {
            MovieCatalog.Movie m = shown.get(i);
            out.addAll(MovieCatalog.similar(app, m.tmdbId, m.type, m.title, 14));
        }
        return out;
    }

    private static String clip(String s, int max) {
        if (s == null) return "";
        s = s.trim();
        return s.length() > max ? s.substring(0, max) : s;
    }

    private static String safeUrl(String s) {
        s = clip(s, 400);
        return s.startsWith("https://") ? s : "";
    }

    private static long parseLong(String s) {
        try {
            return s == null ? 0 : Long.parseLong(s.trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static float parseFloat(String s) {
        try {
            float f = Float.parseFloat(s.trim());
            return Float.isNaN(f) ? 0 : Math.max(-2000, Math.min(2000, f));
        } catch (Throwable t) {
            return 0;
        }
    }

    private static int parseInt(String s) {
        return parseInt(s, 0);
    }

    private static int parseInt(String s, int fallback) {
        try {
            return s == null ? fallback : Integer.parseInt(s.trim());
        } catch (Throwable t) {
            return fallback;
        }
    }

    private static void post(Runnable r) {
        main.post(r);
    }

    // ---- TV File Manager & Screenshots Helpers (/sdcard & ADB-free App Storage) -------------------

    private static java.io.File appFallbackStorageRoot() {
        if (app != null) {
            java.io.File extFiles = app.getExternalFilesDir(null);
            if (extFiles != null) {
                if (!extFiles.exists()) extFiles.mkdirs();
                return extFiles;
            }
            java.io.File intFiles = app.getFilesDir();
            if (intFiles != null) {
                if (!intFiles.exists()) intFiles.mkdirs();
                return intFiles;
            }
        }
        return new java.io.File("/sdcard");
    }

    private static java.io.File safeSdcardRoot() {
        try {
            java.io.File ext = android.os.Environment.getExternalStorageDirectory();
            if (ext != null && ext.exists() && ext.listFiles() != null) {
                return ext;
            }
            java.io.File sd = new java.io.File("/sdcard");
            if (sd.exists() && sd.listFiles() != null) {
                return sd;
            }
        } catch (Throwable ignored) {}
        return appFallbackStorageRoot();
    }

    private static java.io.File writableDownloadDir() {
        try {
            java.io.File sdDl = new java.io.File(safeSdcardRoot(), "Download");
            if (!sdDl.exists()) sdDl.mkdirs();
            if (sdDl.exists() && sdDl.canWrite()) {
                java.io.File probe = new java.io.File(sdDl, ".cinetv_probe");
                if (probe.createNewFile() || probe.exists()) {
                    probe.delete();
                    return sdDl;
                }
            }
        } catch (Throwable ignored) {}
        java.io.File fallbackDl = new java.io.File(appFallbackStorageRoot(), "Download");
        if (!fallbackDl.exists()) fallbackDl.mkdirs();
        return fallbackDl;
    }

    private static java.io.File resolveSafeTvPath(String rawPath) {
        try {
            java.io.File root = safeSdcardRoot().getCanonicalFile();
            java.io.File appRoot = appFallbackStorageRoot().getCanonicalFile();
            if (rawPath == null || rawPath.trim().isEmpty() || "/sdcard".equals(rawPath.trim())) {
                return root;
            }
            String p = rawPath.trim();
            if ("/sdcard/Download".equals(p)) {
                java.io.File sdDl = new java.io.File(root, "Download");
                if (sdDl.exists() && sdDl.listFiles() != null) return sdDl.getCanonicalFile();
                return writableDownloadDir().getCanonicalFile();
            }
            if (p.startsWith("/sdcard/")) {
                p = new java.io.File(root, p.substring("/sdcard/".length())).getAbsolutePath();
            }
            java.io.File target = new java.io.File(p).getCanonicalFile();
            String rootPath = root.getPath();
            String appRootPath = appRoot.getPath();
            String targetPath = target.getPath();
            if (targetPath.equals(rootPath) || targetPath.startsWith(rootPath + java.io.File.separator)
                    || targetPath.equals(appRootPath) || targetPath.startsWith(appRootPath + java.io.File.separator)
                    || targetPath.startsWith("/storage/emulated/0") || targetPath.startsWith("/sdcard")) {
                return target;
            }
        } catch (Throwable ignored) {}
        return null;
    }

    private static JSONObject listTvDirectory(String rawDir) {
        JSONObject res = new JSONObject();
        try {
            java.io.File root = safeSdcardRoot().getCanonicalFile();
            java.io.File dir = resolveSafeTvPath(rawDir);
            if (dir == null || !dir.exists() || !dir.isDirectory() || dir.listFiles() == null) {
                if ("/sdcard/Download".equals(rawDir)) {
                    dir = writableDownloadDir().getCanonicalFile();
                } else {
                    dir = root;
                }
            }
            ScreenShot.screenshotsDir();
            writableDownloadDir();

            java.io.File[] children = dir.listFiles();
            List<java.io.File> list = new ArrayList<>();
            java.util.Set<String> seenNames = new java.util.HashSet<>();
            if (children != null) {
                for (java.io.File c : children) {
                    list.add(c);
                    seenNames.add(c.getName());
                }
            }
            // If listing Download on /sdcard, also merge files stored in app-specific Download fallback so ADB-free uploads always appear
            if ("Download".equalsIgnoreCase(dir.getName())) {
                java.io.File appDl = new java.io.File(appFallbackStorageRoot(), "Download");
                if (appDl.exists() && !appDl.getCanonicalPath().equals(dir.getCanonicalPath())) {
                    java.io.File[] extra = appDl.listFiles();
                    if (extra != null) {
                        for (java.io.File ef : extra) {
                            if (seenNames.add(ef.getName())) list.add(ef);
                        }
                    }
                }
            }
            list.sort((a, b) -> {
                if (a.isDirectory() != b.isDirectory()) return a.isDirectory() ? -1 : 1;
                return Long.compare(b.lastModified(), a.lastModified());
            });

            JSONArray items = new JSONArray();
            for (int i = 0; i < Math.min(list.size(), 250); i++) {
                java.io.File f = list.get(i);
                String name = f.getName();
                if (name.startsWith(".")) continue;
                JSONObject o = new JSONObject();
                o.put("name", name);
                o.put("path", f.getAbsolutePath());
                o.put("isDir", f.isDirectory());
                o.put("size", f.isDirectory() ? 0L : f.length());
                o.put("modified", f.lastModified());
                int dot = name.lastIndexOf('.');
                o.put("ext", (!f.isDirectory() && dot > 0) ? name.substring(dot + 1).toLowerCase(Locale.ROOT) : "");
                items.put(o);
            }

            long freeMb = dir.getUsableSpace() / (1024L * 1024L);
            long totalMb = dir.getTotalSpace() / (1024L * 1024L);
            String parentPath = "";
            if (!dir.getPath().equals(root.getPath()) && dir.getParentFile() != null) {
                java.io.File pf = resolveSafeTvPath(dir.getParentFile().getAbsolutePath());
                if (pf != null) parentPath = pf.getAbsolutePath();
            }

            res.put("ok", true);
            res.put("dir", dir.getAbsolutePath());
            res.put("root", root.getAbsolutePath());
            res.put("parent", parentPath);
            res.put("freeMb", freeMb);
            res.put("totalMb", totalMb);
            res.put("items", items);
            res.put("screenshotsDir", ScreenShot.screenshotsDir().getAbsolutePath());
        } catch (Throwable t) {
            try {
                res.put("ok", false);
                res.put("error", t.getMessage());
            } catch (Throwable ignored) {}
        }
        return res;
    }

    private static JSONObject deleteTvFile(String rawPath) {
        JSONObject res = new JSONObject();
        try {
            java.io.File root = safeSdcardRoot().getCanonicalFile();
            java.io.File target = resolveSafeTvPath(rawPath);
            if (target == null || !target.exists() || target.getPath().equals(root.getPath())) {
                return res.put("ok", false).put("error", "invalid_path");
            }
            boolean deleted = deleteRecursively(target, 0);
            return res.put("ok", deleted);
        } catch (Throwable t) {
            try { return res.put("ok", false).put("error", t.getMessage()); } catch (Throwable ignored) { return res; }
        }
    }

    private static boolean deleteRecursively(java.io.File f, int depth) {
        if (f == null || depth > 5) return false;
        if (f.isDirectory()) {
            java.io.File[] children = f.listFiles();
            if (children != null) {
                for (java.io.File c : children) deleteRecursively(c, depth + 1);
            }
        }
        return f.delete();
    }

    private static JSONObject renameTvFile(String rawPath, String newName) {
        JSONObject res = new JSONObject();
        try {
            java.io.File target = resolveSafeTvPath(rawPath);
            String cleanName = newName == null ? "" : newName.trim().replaceAll("[/\\\\:*?\"<>|]", "_");
            if (target == null || !target.exists() || cleanName.isEmpty()) {
                return res.put("ok", false).put("error", "invalid");
            }
            java.io.File dest = new java.io.File(target.getParentFile(), cleanName);
            boolean ok = target.renameTo(dest);
            return res.put("ok", ok).put("path", dest.getAbsolutePath());
        } catch (Throwable t) {
            try { return res.put("ok", false).put("error", t.getMessage()); } catch (Throwable ignored) { return res; }
        }
    }

    private static JSONObject mkdirTvFolder(String rawDir, String folderName) {
        JSONObject res = new JSONObject();
        try {
            java.io.File dir = resolveSafeTvPath(rawDir);
            String cleanName = folderName == null ? "" : folderName.trim().replaceAll("[/\\\\:*?\"<>|]", "_");
            if (dir == null || !dir.isDirectory() || cleanName.isEmpty()) {
                return res.put("ok", false).put("error", "invalid");
            }
            java.io.File target = new java.io.File(dir, cleanName);
            boolean ok = target.exists() || target.mkdirs();
            if (!ok) {
                target = new java.io.File(writableDownloadDir(), cleanName);
                ok = target.exists() || target.mkdirs();
            }
            return res.put("ok", ok).put("path", target.getAbsolutePath());
        } catch (Throwable t) {
            try { return res.put("ok", false).put("error", t.getMessage()); } catch (Throwable ignored) { return res; }
        }
    }

    private static JSONObject openTvFile(String rawPath) {
        JSONObject res = new JSONObject();
        try {
            final java.io.File target = resolveSafeTvPath(rawPath);
            if (target == null || !target.exists() || target.isDirectory()) {
                return res.put("ok", false).put("error", "not_found");
            }
            final String path = target.getAbsolutePath();
            final String low = target.getName().toLowerCase(Locale.ROOT);
            if (low.endsWith(".apk")) {
                return installApkFile(target.getAbsolutePath());
            }
            post(() -> {
                try {
                    android.os.StrictMode.setVmPolicy(new android.os.StrictMode.VmPolicy.Builder().build());
                    String mimeType = "*/*";
                    if (low.endsWith(".mp4") || low.endsWith(".mkv") || low.endsWith(".avi") || low.endsWith(".webm") || low.endsWith(".mov")) mimeType = "video/*";
                    else if (low.endsWith(".mp3") || low.endsWith(".flac") || low.endsWith(".wav") || low.endsWith(".m4a")) mimeType = "audio/*";
                    else if (low.endsWith(".jpg") || low.endsWith(".jpeg") || low.endsWith(".png") || low.endsWith(".webp")) mimeType = "image/*";
                    Intent viewIntent = new Intent(Intent.ACTION_VIEW);
                    viewIntent.setDataAndType(android.net.Uri.fromFile(target), mimeType);
                    viewIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    app.startActivity(viewIntent);
                } catch (Throwable t) {
                    if (LocalAdb.isAvailable()) {
                        LocalAdb.shell(app, "am start -a android.intent.action.VIEW -d 'file://" + path.replace("'", "'\\''") + "'", 2500);
                    }
                }
            });
            return res.put("ok", true).put("action", "opened_on_tv");
        } catch (Throwable t) {
            try { return res.put("ok", false).put("error", t.getMessage()); } catch (Throwable ignored) { return res; }
        }
    }

    private static JSONObject installApkFile(String rawPath) {
        JSONObject res = new JSONObject();
        try {
            final java.io.File target = resolveSafeTvPath(rawPath);
            if (target == null || !target.exists() || target.isDirectory()) {
                return res.put("ok", false).put("error", "not_found");
            }
            final String path = target.getAbsolutePath();
            final String escaped = path.replace("'", "'\\''");
            com.cinetv.launcher.service.AppUpdater.markSilentInstallPending(app);
            new Thread(() -> {
                boolean ok = false;
                if (LocalAdb.isAvailable()) {
                    ok = LocalAdb.shell(app,
                            "cp '" + escaped + "' /data/local/tmp/cinetv_push.apk && "
                            + "chmod 644 /data/local/tmp/cinetv_push.apk && "
                            + "pm install -r -g /data/local/tmp/cinetv_push.apk ; "
                            + "rm -f /data/local/tmp/cinetv_push.apk", 90_000);
                    if (!ok) {
                        ok = LocalAdb.shell(app, "pm install -r -g '" + escaped + "'", 60_000);
                    }
                }
                if (!ok) {
                    post(() -> launchNativeApkInstaller(target));
                }
            }, "cinetv-apk-install").start();
            return res.put("ok", true).put("action", "installing_apk").put("path", path).put("name", target.getName());
        } catch (Throwable t) {
            try { return res.put("ok", false).put("error", t.getMessage()); } catch (Throwable ignored) { return res; }
        }
    }

    /**
     * Launches Android's built-in Package Installer activity directly on the TV without needing ADB,
     * staging the APK through UpdateApkProvider (content://<pkg>.updates/...) on Android 7.0+ so
     * PackageInstaller receives read permission without file:// URI errors.
     */
    public static void launchNativeApkInstaller(java.io.File apkFile) {
        if (apkFile == null || !apkFile.exists() || app == null) return;
        try {
            com.cinetv.launcher.service.AppUpdater.markSilentInstallPending(app);
            android.os.StrictMode.setVmPolicy(new android.os.StrictMode.VmPolicy.Builder().build());
            android.net.Uri apkUri = (android.os.Build.VERSION.SDK_INT >= 24)
                    ? com.cinetv.launcher.service.UpdateApkProvider.stageApkForInstall(app, apkFile)
                    : android.net.Uri.fromFile(apkFile);
            if (apkUri == null) apkUri = android.net.Uri.fromFile(apkFile);

            Intent install = new Intent(Intent.ACTION_INSTALL_PACKAGE);
            install.setDataAndType(apkUri, "application/vnd.android.package-archive");
            install.putExtra(Intent.EXTRA_NOT_UNKNOWN_SOURCE, true);
            install.putExtra(Intent.EXTRA_RETURN_RESULT, false);
            install.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            if (install.resolveActivity(app.getPackageManager()) != null) {
                app.startActivity(install);
                return;
            }
            Intent view = new Intent(Intent.ACTION_VIEW);
            view.setDataAndType(apkUri, "application/vnd.android.package-archive");
            view.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            app.startActivity(view);
        } catch (Throwable t) {
            try {
                Intent fallback = new Intent(Intent.ACTION_VIEW);
                fallback.setDataAndType(android.net.Uri.fromFile(apkFile), "application/vnd.android.package-archive");
                fallback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION);
                app.startActivity(fallback);
            } catch (Throwable ignored) {}
        }
    }

    private static JSONObject saveUploadedFile(InputStream in, int length, String rawDir, String rawName, boolean autoInstall, boolean append) throws Exception {
        if (length <= 0 || length > 512 * 1024 * 1024) return new JSONObject().put("ok", false).put("error", "size");
        java.io.File dir = resolveSafeTvPath(rawDir);
        if (dir == null || !dir.isDirectory()) {
            dir = writableDownloadDir();
        }
        String cleanName = (rawName == null || rawName.trim().isEmpty())
                ? ("upload_" + System.currentTimeMillis() + ".bin")
                : rawName.trim().replaceAll("[/\\\\:*?\"<>|]", "_");
        java.io.File dest = new java.io.File(dir, cleanName);
        java.io.FileOutputStream fos = null;
        try {
            fos = new java.io.FileOutputStream(dest, append);
        } catch (Throwable writeDenied) {
            // Scoped Storage fallback when ADB is off and /sdcard is write-restricted
            java.io.File fallbackDir = writableDownloadDir();
            dest = new java.io.File(fallbackDir, cleanName);
            fos = new java.io.FileOutputStream(dest, append);
        }
        try (java.io.FileOutputStream outStream = fos) {
            byte[] buf = new byte[65536];
            int remaining = length;
            while (remaining > 0) {
                int r = in.read(buf, 0, Math.min(buf.length, remaining));
                if (r < 0) break;
                outStream.write(buf, 0, r);
                remaining -= r;
            }
            outStream.getFD().sync();
        }
        JSONObject out = new JSONObject().put("ok", true).put("path", dest.getAbsolutePath()).put("name", dest.getName()).put("size", dest.length());
        if (autoInstall && dest.getName().toLowerCase(Locale.ROOT).endsWith(".apk")) {
            installApkFile(dest.getAbsolutePath());
            out.put("installing", true);
        }
        return out;
    }

    private static void serveTvFileDownload(OutputStream out, String rawPath, boolean inline) throws Exception {
        java.io.File target = resolveSafeTvPath(rawPath);
        if (target == null || !target.exists() || !target.isFile() || target.length() > 512 * 1024 * 1024L) {
            send(out, 404, "text/plain", "Not Found".getBytes(StandardCharsets.UTF_8));
            return;
        }
        long fileLen = target.length();
        String contentType = mime(target.getName().toLowerCase(Locale.ROOT));
        String disp = (inline ? "inline" : "attachment") + "; filename=\"" + target.getName().replace("\"", "_") + "\"";
        String head = "HTTP/1.1 200 OK\r\nContent-Type: " + contentType + "\r\n"
                + "Content-Disposition: " + disp + "\r\n"
                + "Content-Length: " + fileLen + "\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n";
        out.write(head.getBytes(StandardCharsets.UTF_8));
        try (java.io.FileInputStream fis = new java.io.FileInputStream(target)) {
            byte[] buf = new byte[65536];
            int r;
            while ((r = fis.read(buf)) > 0) {
                out.write(buf, 0, r);
            }
        }
        out.flush();
    }
}
