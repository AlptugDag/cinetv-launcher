package com.cinetv.launcher.remote;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.util.Log;

import com.cinetv.launcher.TvKeyInterceptorService;
import com.cinetv.launcher.device.MemoryOptimizer;
import com.cinetv.launcher.service.AppLauncher;
import com.cinetv.launcher.service.Prefs;

import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.MulticastSocket;
import java.net.NetworkInterface;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * "Send to TV" from the YouTube app on any phone, into TizenTube. The phone's YouTube app finds TVs on
 * the home network with DIAL (the protocol smart TVs and consoles use), then asks the TV to start
 * YouTube with a pairing code and the video. The TV's own receiver would start the original YouTube app,
 * which CineTV switches off; this one answers as "<TV name> · YouTube" and starts TizenTube instead, with
 * the same pairing link, so the phone then controls playback (pause, seek, queue) as usual.
 *
 * Discovery is SSDP on 239.255.255.250:1900; the device description and the YouTube app live on the
 * phone companion's HTTP server under /dial/.
 */
public final class DialServer {
    private static final String TAG = "CineTvDial";
    private static final String ST = "urn:dial-multiscreen-org:service:dial:1";
    private static final String UUID_KEY = "dial_uuid";
    private static final long RUNNING_STATE_TTL_MS = 20L * 60L * 1000L;

    private static volatile boolean running;
    private static volatile String uuid;
    private static volatile long lastLaunchedAtMs;
    private static volatile long lastStoppedAtMs;
    private static volatile String lastAdditionalData = "";

    private DialServer() {}

    public static synchronized void start(final Context ctx) {
        if (running) return;
        running = true;
        final Context app = ctx.getApplicationContext();
        String id = Prefs.get(app).getString(UUID_KEY, null);
        if (id == null) {
            id = UUID.randomUUID().toString();
            Prefs.get(app).edit().putString(UUID_KEY, id).apply();
        }
        uuid = id;
        Thread t = new Thread(() -> ssdpLoop(app), "cinetv-dial");
        t.setDaemon(true);
        t.start();
    }

    /** Re-arms SSDP discovery if it was stopped or never started. */
    public static void ensureRunning(Context ctx) {
        if (!running && ctx != null) start(ctx);
    }

    private static void ssdpLoop(Context app) {
        WifiManager.MulticastLock lock = null;
        try {
            WifiManager wm = (WifiManager) app.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wm != null) {
                lock = wm.createMulticastLock("cinetv-dial");
                lock.setReferenceCounted(false);
                lock.acquire();
            }
        } catch (Throwable ignored) {
        }

        try {
            while (running) {
                // Shared with the TV's own receivers, which listen on 1900 too.
                // Outer retry loop ensures Wi-Fi reconnects / standby wakeups never kill DIAL permanently.
                try (MulticastSocket s = new MulticastSocket(null)) {
                    s.setReuseAddress(true);
                    s.bind(new InetSocketAddress(1900));
                    joinMulticastOnActiveInterfaces(s);
                    byte[] buf = new byte[2048];
                    while (running) {
                        DatagramPacket p = new DatagramPacket(buf, buf.length);
                        s.receive(p);
                        String msg = new String(p.getData(), 0, p.getLength(), StandardCharsets.UTF_8);
                        if (!msg.startsWith("M-SEARCH")) continue;
                        String lower = msg.toLowerCase(Locale.ROOT);
                        if (!lower.contains(ST) && !lower.contains("ssdp:all") && !lower.contains("upnp:rootdevice")) continue;
                        String ip = RemotePairing.localIp();
                        if (ip == null || ip.isEmpty()) continue;
                        String reply = "HTTP/1.1 200 OK\r\n"
                                + "CACHE-CONTROL: max-age=1800\r\n"
                                + "EXT:\r\n"
                                + "LOCATION: http://" + ip + ":" + TvWebRemoteServer.port() + "/dial/dd.xml\r\n"
                                + "SERVER: Linux/4.9 UPnP/1.1 CineTV/1.0\r\n"
                                + "ST: " + ST + "\r\n"
                                + "USN: uuid:" + uuid + "::" + ST + "\r\n"
                                + "BOOTID.UPNP.ORG: 1\r\n"
                                + "CONFIGID.UPNP.ORG: 1\r\n\r\n";
                        byte[] out = reply.getBytes(StandardCharsets.UTF_8);
                        s.send(new DatagramPacket(out, out.length, p.getAddress(), p.getPort()));
                    }
                } catch (Throwable t) {
                    Log.w(TAG, "DIAL discovery hiccup (retrying): " + t.getMessage());
                    if (!running) break;
                    try {
                        Thread.sleep(5_000L);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            }
        } finally {
            running = false;
            if (lock != null) {
                try {
                    lock.release();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private static void joinMulticastOnActiveInterfaces(MulticastSocket socket) throws Exception {
        InetAddress group = InetAddress.getByName("239.255.255.250");
        InetSocketAddress groupAddr = new InetSocketAddress(group, 1900);
        int joined = 0;
        try {
            for (NetworkInterface nif : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!nif.isUp() || nif.isLoopback() || !nif.supportsMulticast()) continue;
                String name = nif.getName() == null ? "" : nif.getName().toLowerCase(Locale.ROOT);
                if (name.contains("tun") || name.contains("p2p") || name.contains("dummy")
                        || name.startsWith("ap") || name.startsWith("swlan")) continue;
                boolean hasIpv4 = false;
                for (InetAddress addr : Collections.list(nif.getInetAddresses())) {
                    if (addr instanceof Inet4Address && !addr.isLoopbackAddress() && !addr.isLinkLocalAddress()) {
                        hasIpv4 = true;
                        break;
                    }
                }
                if (!hasIpv4) continue;
                try {
                    socket.joinGroup(groupAddr, nif);
                    joined++;
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable ignored) {
        }
        if (joined == 0) {
            //noinspection deprecation
            socket.joinGroup(group);
        }
    }

    /** Backward-compatible overload without separate URI query string. */
    static boolean handle(Context app, String method, String path, String body, OutputStream out) throws Exception {
        return handle(app, method, path, "", body, out);
    }

    /** True when the request was a DIAL one (and has been answered). */
    static boolean handle(Context app, String method, String path, String rawQuery, String body, OutputStream out) throws Exception {
        if (path == null || !path.startsWith("/dial/")) return false;
        if ("OPTIONS".equals(method)) {
            reply(out, 204, "text/plain", "", "Access-Control-Allow-Methods: GET, POST, DELETE, OPTIONS\r\nAccess-Control-Allow-Headers: *\r\n");
            return true;
        }
        String ip = RemotePairing.localIp();
        if (ip == null || ip.isEmpty()) ip = "127.0.0.1";
        String base = "http://" + ip + ":" + TvWebRemoteServer.port() + "/dial/apps/";
        if (path.equals("/dial/dd.xml")) {
            String name = xml(RemotePairing.tvName(app) + " · YouTube");
            String dd = "<?xml version=\"1.0\"?><root xmlns=\"urn:schemas-upnp-org:device-1-0\"><specVersion><major>1</major><minor>0</minor></specVersion>"
                    + "<device><deviceType>urn:dial-multiscreen-org:device:dial:1</deviceType><friendlyName>" + name + "</friendlyName>"
                    + "<manufacturer>CineTV</manufacturer><modelName>CineTV</modelName><UDN>uuid:" + uuid + "</UDN></device></root>";
            reply(out, 200, "text/xml; charset=utf-8", dd, "Application-URL: " + base + "\r\n");
            return true;
        }
        if (path.equals("/dial/apps/YouTube/dial_data") || path.startsWith("/dial/apps/YouTube/dial_data/")) {
            if ("POST".equals(method)) {
                lastAdditionalData = sanitizeDialParams(mergeDialParams(rawQuery, body));
                reply(out, 200, "text/plain", "", "");
                return true;
            }
            reply(out, 200, "text/plain", lastAdditionalData, "");
            return true;
        }
        if (path.equals("/dial/apps/YouTube") || path.startsWith("/dial/apps/YouTube/")) {
            if ("POST".equals(method)) {
                final String merged = mergeDialParams(rawQuery, body);
                lastLaunchedAtMs = System.currentTimeMillis();
                new Handler(Looper.getMainLooper()).post(() -> launch(app, merged));
                reply(out, 201, "text/plain", "", "Location: " + base + "YouTube/run\r\n");
            } else if ("DELETE".equals(method)) {
                lastStoppedAtMs = System.currentTimeMillis();
                reply(out, 200, "text/plain", "", "");
            } else {
                long now = System.currentTimeMillis();
                boolean active = isDialRunning(lastLaunchedAtMs, lastStoppedAtMs, now, RUNNING_STATE_TTL_MS);
                String state = buildAppStateXml(active, lastAdditionalData);
                reply(out, 200, "text/xml; charset=utf-8", state, "");
            }
            return true;
        }
        reply(out, 404, "text/plain", "", "");
        return true;
    }

    /** Pure state check for DIAL GET /dial/apps/YouTube polling after POST launch. */
    public static boolean isDialRunning(long launchedAtMs, long stoppedAtMs, long nowMs, long ttlMs) {
        return launchedAtMs > 0L && launchedAtMs >= stoppedAtMs
                && nowMs >= launchedAtMs && (nowMs - launchedAtMs) < ttlMs;
    }

    /** Pure DIAL 2.1 application state XML builder (reports running + run link after POST launch). */
    public static String buildAppStateXml(boolean isRunning, String additionalQuery) {
        StringBuilder sb = new StringBuilder();
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>")
                .append("<service xmlns=\"urn:dial-multiscreen-org:schemas:dial\" dialVer=\"2.1\">")
                .append("<name>YouTube</name><options allowStop=\"true\"/>")
                .append("<state>").append(isRunning ? "running" : "stopped").append("</state>");
        if (isRunning) {
            sb.append("<link rel=\"run\" href=\"run\"/>");
        }
        if (additionalQuery != null && !additionalQuery.isEmpty()) {
            Map<String, String> extras = parseParamsMap(additionalQuery);
            if (!extras.isEmpty()) {
                sb.append("<additionalData>");
                for (Map.Entry<String, String> e : extras.entrySet()) {
                    String tag = e.getKey().replaceAll("[^A-Za-z0-9_.-]", "");
                    if (tag.isEmpty() || !Character.isLetter(tag.charAt(0))) continue;
                    sb.append('<').append(tag).append('>').append(xml(e.getValue())).append("</").append(tag).append('>');
                }
                sb.append("</additionalData>");
            }
        }
        sb.append("</service>");
        return sb.toString();
    }

    /**
     * Pure sanitizer for YouTube DIAL payloads. Preserves valid query parameters (pairingCode, v, t,
     * list, theme, dialAdditionalData, etc.) even when modern YouTube mobile sends newlines, colons,
     * slashes, commas, or percent-encoded nested params instead of wiping the entire query to empty.
     */
    public static String sanitizeDialParams(String raw) {
        if (raw == null) return "";
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) return "";
        if (trimmed.startsWith("?")) trimmed = trimmed.substring(1);
        String normalized = trimmed.replace("\r\n", "&").replace('\n', '&').replace('\r', '&');
        String[] parts = normalized.split("&");
        StringBuilder out = new StringBuilder();
        for (String part : parts) {
            if (part == null) continue;
            String p = part.trim();
            if (p.isEmpty()) continue;
            int eq = p.indexOf('=');
            if (eq > 0) {
                String k = p.substring(0, eq).trim();
                String v = p.substring(eq + 1).trim();
                if (!k.matches("[A-Za-z0-9_.-]{1,64}")) continue;
                String safeVal = sanitizeParamValue(v);
                if (out.length() > 0) out.append('&');
                out.append(k).append('=').append(safeVal);
            } else if (p.matches("[A-Za-z0-9_.~%-]{1,64}")) {
                if (out.length() > 0) out.append('&');
                out.append(p);
            }
        }
        return out.toString();
    }

    private static String sanitizeParamValue(String v) {
        if (v == null || v.isEmpty()) return "";
        StringBuilder sb = new StringBuilder(v.length());
        for (int i = 0; i < v.length() && sb.length() < 1024; i++) {
            char c = v.charAt(i);
            if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')
                    || c == '-' || c == '_' || c == '.' || c == '~' || c == '%'
                    || c == '+' || c == ':' || c == '/' || c == ',' || c == '=' || c == ';') {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    /** Combines URI query parameters and POST body parameters cleanly without duplicating keys. */
    public static String mergeDialParams(String uriQuery, String bodyParams) {
        String q1 = sanitizeDialParams(uriQuery);
        String q2 = sanitizeDialParams(bodyParams);
        if (q1.isEmpty()) return q2;
        if (q2.isEmpty()) return q1;
        Map<String, String> merged = new LinkedHashMap<>();
        merged.putAll(parseParamsMap(q1));
        merged.putAll(parseParamsMap(q2));
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : merged.entrySet()) {
            if (sb.length() > 0) sb.append('&');
            sb.append(e.getKey());
            if (!e.getValue().isEmpty()) sb.append('=').append(e.getValue());
        }
        return sb.toString();
    }

    private static Map<String, String> parseParamsMap(String query) {
        Map<String, String> map = new LinkedHashMap<>();
        if (query == null || query.isEmpty()) return map;
        for (String pair : query.split("&")) {
            if (pair == null || pair.isEmpty()) continue;
            int eq = pair.indexOf('=');
            if (eq > 0) {
                map.put(pair.substring(0, eq), pair.substring(eq + 1));
            } else {
                map.put(pair, "");
            }
        }
        return map;
    }

    /** Pure query parameter lookup (safe for JVM unit tests without android.net.Uri). */
    public static String extractQueryParam(String query, String key) {
        if (query == null || key == null || key.isEmpty()) return null;
        String clean = sanitizeDialParams(query);
        for (String pair : clean.split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0 && key.equals(pair.substring(0, eq))) {
                String val = pair.substring(eq + 1);
                try {
                    return URLDecoder.decode(val, "UTF-8");
                } catch (Throwable ignored) {
                    return val;
                }
            }
        }
        return null;
    }

    /** Pure YouTube TV launch URL builder for TizenTube Cobalt / YouTube TV clients. */
    public static String buildYouTubeTvUrl(String rawParams) {
        String query = sanitizeDialParams(rawParams);
        return "https://www.youtube.com/tv" + (query.isEmpty() ? "" : "?" + query);
    }

    /**
     * Starts TizenTube (or the first ad-free YouTube app present) on the TV interface with the phone's
     * pairing code and video params, waking the screen and falling back cleanly if the installed
     * YouTube client expects a watch URL or explicit launcher intent instead of /tv ACTION_VIEW.
     */
    private static void launch(Context app, String params) {
        wakeScreenBrief(app);
        String query = sanitizeDialParams(params);
        String tvUrl = buildYouTubeTvUrl(query);
        String videoId = extractQueryParam(query, "v");
        String pairingCode = extractQueryParam(query, "pairingCode");
        Uri tvUri = Uri.parse(tvUrl);
        Uri watchUri = (videoId != null && !videoId.isEmpty())
                ? Uri.parse("https://www.youtube.com/watch?v=" + videoId)
                : null;

        PackageManager pm = app.getPackageManager();
        for (String pkg : AppLauncher.YOUTUBE_PACKAGES) {
            if (!isPackageInstalled(pm, pkg)) continue;
            TvKeyInterceptorService.launchedYouTubeFromCineTv = false;
            TvKeyInterceptorService.markYouTubeActive(pkg);
            MemoryOptimizer.prepareForPlayback(app, pkg);

            // 1. Standard DIAL / YouTube TV deep link (preferred for pairingCode + Lounge control)
            Intent tvView = new Intent(Intent.ACTION_VIEW, tvUri).setPackage(pkg)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            attachDialExtras(tvView, tvUrl, query, pairingCode, videoId);
            if (canResolve(pm, tvView) && AppLauncher.start(app, tvView)) return;

            // 2. Direct watch URL if a video ID was sent and the client filters /watch rather than /tv
            if (watchUri != null) {
                Intent watchView = new Intent(Intent.ACTION_VIEW, watchUri).setPackage(pkg)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                attachDialExtras(watchView, tvUrl, query, pairingCode, videoId);
                if (canResolve(pm, watchView) && AppLauncher.start(app, watchView)) return;
            }

            // 3. Explicit main/leanback launcher component carrying the /tv URI & DIAL extras
            //    (handles TizenTube Cobalt builds whose manifest only advertises LEANBACK_LAUNCHER)
            Intent explicitData = AppLauncher.launchIntent(pm, pkg);
            if (explicitData != null) {
                explicitData.setAction(Intent.ACTION_VIEW);
                explicitData.setData(tvUri);
                explicitData.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                attachDialExtras(explicitData, tvUrl, query, pairingCode, videoId);
                if (AppLauncher.start(app, explicitData)) return;
            }

            // 4. Guaranteed fallback: open the installed ad-free YouTube app with extras attached
            Intent plainLaunch = AppLauncher.launchIntent(pm, pkg);
            if (plainLaunch != null) {
                plainLaunch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
                attachDialExtras(plainLaunch, tvUrl, query, pairingCode, videoId);
                if (AppLauncher.start(app, plainLaunch)) return;
            }
        }

        // Last resort when no ad-free YouTube package is installed: try system handler (never self-loop)
        Uri fallbackUri = watchUri != null ? watchUri : tvUri;
        Intent generic = new Intent(Intent.ACTION_VIEW, fallbackUri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (canResolveExternal(pm, generic, app.getPackageName())) {
            AppLauncher.start(app, generic);
        }
    }

    private static void attachDialExtras(Intent intent, String tvUrl, String query, String pairingCode, String videoId) {
        intent.putExtra("url", tvUrl);
        if (query != null && !query.isEmpty()) intent.putExtra("dial_params", query);
        if (pairingCode != null && !pairingCode.isEmpty()) intent.putExtra("pairingCode", pairingCode);
        if (videoId != null && !videoId.isEmpty()) {
            intent.putExtra("v", videoId);
            intent.putExtra("video_id", videoId);
        }
    }

    private static boolean isPackageInstalled(PackageManager pm, String pkg) {
        try {
            return pm.getApplicationInfo(pkg, 0).enabled;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean canResolve(PackageManager pm, Intent intent) {
        try {
            return intent.resolveActivity(pm) != null;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean canResolveExternal(PackageManager pm, Intent intent, String selfPkg) {
        try {
            android.content.ComponentName cn = intent.resolveActivity(pm);
            return cn != null && !selfPkg.equals(cn.getPackageName());
        } catch (Throwable ignored) {
            return false;
        }
    }

    @SuppressWarnings("deprecation")
    private static void wakeScreenBrief(Context app) {
        try {
            PowerManager pm = (PowerManager) app.getSystemService(Context.POWER_SERVICE);
            if (pm != null) {
                PowerManager.WakeLock wl = pm.newWakeLock(
                        PowerManager.SCREEN_BRIGHT_WAKE_LOCK | PowerManager.ACQUIRE_CAUSES_WAKEUP,
                        "cinetv:dial-wake");
                wl.acquire(3_000L);
            }
        } catch (Throwable ignored) {
        }
    }

    private static String xml(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private static void reply(OutputStream out, int code, String mime, String body, String extra) throws Exception {
        byte[] b = body.getBytes(StandardCharsets.UTF_8);
        String status = code == 200 ? "OK" : code == 201 ? "Created" : code == 204 ? "No Content" : "Not Found";
        String head = "HTTP/1.1 " + code + " " + status + "\r\nContent-Type: " + mime + "\r\nContent-Length: " + b.length + "\r\n"
                + "Access-Control-Allow-Origin: *\r\n" + extra + "Connection: close\r\n\r\n";
        out.write(head.getBytes(StandardCharsets.UTF_8));
        if (b.length > 0) out.write(b);
        out.flush();
    }
}
