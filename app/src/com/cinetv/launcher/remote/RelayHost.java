package com.cinetv.launcher.remote;

import android.annotation.SuppressLint;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import com.cinetv.launcher.service.Http;
import com.cinetv.launcher.service.Prefs;

import org.json.JSONObject;

import java.io.InputStream;
import java.security.SecureRandom;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The phone link that works whatever the home network does: the phone page lives on GitHub (https, the
 * address is always reachable, no "not secure" warning, microphone and motion sensors allowed), and reaches
 * this TV over a direct WebRTC data channel that PeerJS's public broker only introduces. Local addresses,
 * guest networks, client isolation, phone VPNs and browsers that refuse plain http no longer matter.
 *
 * The TV's end is assets/remote/relay.html in a WebView nobody sees. Each request it receives is answered
 * by the same phone API as the local page (TvWebRemoteServer.answer), pairing token included.
 */
public final class RelayHost {
    /** The phone page on GitHub Pages; the QR code opens it with this TV's id and the pairing token. */
    public static final String PAGE = "https://alptugdag.github.io/cinetv-launcher/remote/";
    private static final String KEY = "relay_peer_id";
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static final ExecutorService work = Executors.newFixedThreadPool(4);
    private static WebView web;
    /** The engine was shut down to free memory while another app was in front; Home brings it back. */
    private static volatile boolean stoppedForMemory;
    private static volatile long lastActivityMs;
    /** Keep Relay WebView alive without pausing JS while a phone used it within the last 45 minutes. */
    static final long ACTIVE_SESSION_GRACE_MS = 45 * 60_000L;
    /** On ultra-low-RAM TVs under critical memory pressure, only keep the heavy Chromium WebView if used within 12 min. */
    static final long CRITICAL_ULTRA_LOW_GRACE_MS = 12 * 60_000L;

    /**
     * Pure testable policy: returns true when the Relay WebView must remain running (and never paused)
     * so mobile remote connections do not drop while switching into or out of apps like Nuvio or YouTube,
     * while still tearing down an idle 50-80 MB WebView under critical memory pressure on ultra-low-RAM TVs.
     */
    public static boolean shouldKeepAliveOnMemoryTrim(long nowMs, long lastUsedMs, boolean ultraLowRam, boolean criticalTrim) {
        long grace = (ultraLowRam && criticalTrim) ? CRITICAL_ULTRA_LOW_GRACE_MS : ACTIVE_SESSION_GRACE_MS;
        if (lastUsedMs > 0L && nowMs >= lastUsedMs && (nowMs - lastUsedMs) < grace) {
            return true;
        }
        return !ultraLowRam && !criticalTrim;
    }

    private static long latestUsedTimestamp(Context ctx) {
        long prefUsed = ctx != null ? Prefs.get(ctx).getLong(USED_AT, 0L) : 0L;
        return Math.max(lastActivityMs, prefUsed);
    }

    /**
     * Only tears down an idle (>45 min unused) Relay WebView under extreme memory pressure on ultra-low-RAM TVs.
     * Never calls {@code web.onPause()} on an active session because pausing WebView JS halts WebRTC DataChannel
     * heartbeats and causes the mobile remote to disconnect whenever the viewer opens or leaves an app.
     */
    public static void stopForMemory() {
        stopForMemory(false);
    }

    public static void stopForMemory(final boolean criticalTrim) {
        main.post(() -> {
            if (web == null) return;
            try {
                boolean ultraLow = app != null && com.cinetv.launcher.device.PerformanceProfile.ultraLowRam(app);
                long lastUsed = latestUsedTimestamp(app);
                if (shouldKeepAliveOnMemoryTrim(System.currentTimeMillis(), lastUsed, ultraLow, criticalTrim)) {
                    return;
                }
                stoppedForMemory = true;
                web.stopLoading();
                web.loadUrl("about:blank");
                web.onPause();
                web.pauseTimers();
                web.destroy();
                web = null;
            } catch (Throwable ignored) {
                web = null;
            }
        });
    }

    public static void resumeIfStopped(Context ctx) {
        final Context a = ctx != null ? ctx.getApplicationContext() : app;
        main.post(() -> {
            if (web != null) {
                try {
                    web.onResume();
                    web.resumeTimers();
                    web.evaluateJavascript("window.ensureRelayHealthy && window.ensureRelayHealthy()", null);
                } catch (Throwable ignored) {}
                return;
            }
            if ((stoppedForMemory || isRecentlyPaired(a)) && a != null) {
                stoppedForMemory = false;
                start(a);
            }
        });
    }

    /** Ensures the Relay bridge is up (even when CineTV is behind another app) if a phone used Relay recently. */
    public static void ensureRunning(Context ctx) {
        if (ctx == null) return;
        final Context a = ctx.getApplicationContext();
        app = a;
        if (!isRecentlyPaired(a) && !stoppedForMemory) return;
        resumeIfStopped(a);
    }

    private static boolean isRecentlyPaired(Context ctx) {
        if (ctx == null) return false;
        long used = latestUsedTimestamp(ctx);
        return used > 0L && (System.currentTimeMillis() - used) < 14L * 24 * 3600_000L;
    }

    private static Context app;

    private RelayHost() {}

    /** This TV's address on the broker: random and long, so it cannot be guessed. */
    public static String peerId(Context ctx) {
        String id = Prefs.get(ctx).getString(KEY, null);
        if (id == null) {
            byte[] b = new byte[12];
            new SecureRandom().nextBytes(b);
            StringBuilder sb = new StringBuilder("cinetv-");
            for (byte x : b) sb.append(String.format(java.util.Locale.ROOT, "%02x", x));
            id = sb.toString();
            Prefs.get(ctx).edit().putString(KEY, id).apply();
        }
        return id;
    }

    /** The QR code's address: the GitHub page, this TV and the pairing token (in the fragment, never sent to GitHub). */
    public static String pairingUrl(Context ctx, String section) {
        start(ctx);
        return PAGE + "#p=" + peerId(ctx) + "&k=" + RemotePairing.token(ctx) + (section != null ? "&s=" + section : "");
    }

    private static final String USED_AT = "relay_used_at";

    private static boolean isRecentlyPaired(Context ctx, long windowMs) {
        if (ctx == null) return false;
        long used = latestUsedTimestamp(ctx);
        return used > 0L && (System.currentTimeMillis() - used) < windowMs;
    }

    /**
     * After start-up: on normal TVs starts in 12 s when used within 14 days; on ultra-low-RAM TVs only
     * auto-spawns the heavy Chromium WebView if Relay was actually used within the last 24 hours (LAN
     * TvWebRemoteServer stays on immediately using ~200 KB with zero WebView).
     */
    public static void startLater(Context ctx) {
        final Context a = ctx.getApplicationContext();
        app = a;
        boolean ultraLow = com.cinetv.launcher.device.PerformanceProfile.ultraLowRam(a);
        boolean recent = ultraLow ? isRecentlyPaired(a, 24L * 3600_000L) : isRecentlyPaired(a);
        if (recent) {
            main.postDelayed(() -> {
                if (ultraLow && !com.cinetv.launcher.MainActivity.isInFront()) return;
                start(a);
            }, ultraLow ? 25_000L : 12_000L);
            return;
        }
        long wait = Math.max(40_000L, 120_000L - android.os.SystemClock.elapsedRealtime());
        if (!com.cinetv.launcher.device.PerformanceProfile.lowMemory(a)) {
            main.postDelayed(() -> start(a), wait);
        }
    }

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    public static void start(Context ctx) {
        app = ctx.getApplicationContext();
        main.post(() -> {
            if (web != null) {
                try {
                    web.onResume();
                    web.resumeTimers();
                    web.evaluateJavascript("window.ensureRelayHealthy && window.ensureRelayHealthy()", null);
                } catch (Throwable ignored) {}
                return;
            }
            try {
                WebView w = new WebView(app);
                WebSettings s = w.getSettings();
                s.setJavaScriptEnabled(true);
                s.setDomStorageEnabled(true);
                w.setWebViewClient(new WebViewClient() {
                    @Override
                    @android.annotation.TargetApi(26)
                    public boolean onRenderProcessGone(WebView view, android.webkit.RenderProcessGoneDetail detail) {
                        try {
                            view.destroy();
                        } catch (Throwable ignored) {}
                        if (web == view) web = null;
                        if (app != null) {
                            main.postDelayed(() -> start(app), 1500L);
                        }
                        return true;
                    }
                });
                w.addJavascriptInterface(new Bridge(), "Cine");
                String html;
                try (InputStream in = app.getAssets().open("remote/relay.html")) {
                    html = new String(Http.readAll(in), "UTF-8");
                }
                w.loadDataWithBaseURL("https://cinetv.relay/", html, "text/html", "utf-8", null);
                web = w;
            } catch (Throwable t) {
                web = null;
            }
        });
    }

    private static final class Bridge {
        @android.webkit.JavascriptInterface
        public String peerId() {
            return RelayHost.peerId(app);
        }

        @android.webkit.JavascriptInterface
        public void onClientConnected() {
            long now = System.currentTimeMillis();
            lastActivityMs = now;
            if (app != null) {
                Prefs.get(app).edit().putLong(USED_AT, now).apply();
            }
        }

        @android.webkit.JavascriptInterface
        public void request(final String id, final String path, final String query, final String from) {
            long now = System.currentTimeMillis();
            lastActivityMs = now;
            Prefs.get(app).edit().putLong(USED_AT, now).apply();
            work.execute(() -> {
                JSONObject body;
                try {
                    Map<String, String> q = new HashMap<>();
                    JSONObject o = new JSONObject(query);
                    for (Iterator<String> it = o.keys(); it.hasNext(); ) {
                        String k = it.next();
                        q.put(k, o.optString(k));
                    }
                    body = TvWebRemoteServer.answer(path, q, "Phone (" + (from.length() > 6 ? "remote" : "") + ")");
                } catch (Throwable t) {
                    try {
                        body = new JSONObject().put("ok", false).put("error", "relay");
                    } catch (Throwable e) {
                        return;
                    }
                }
                final String json = body.toString();
                main.post(() -> {
                    if (web != null) web.evaluateJavascript("reply(" + JSONObject.quote(id) + "," + json + ")", null);
                });
            });
        }
    }
}
