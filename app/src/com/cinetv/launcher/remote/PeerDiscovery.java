package com.cinetv.launcher.remote;

import android.content.Context;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.net.wifi.WifiManager;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Multi-layer LAN discovery so CineTV TVs on the same home Wi-Fi/Ethernet find each other reliably:
 * <ol>
 *   <li>UDP LAN broadcast beacon + active query/reply (port 41893) — fast, survives broken mDNS.</li>
 *   <li>Serialized DNS-SD ({@code _cinetv._tcp.}) via {@link NsdManager} with a resolve queue and
 *       {@link WifiManager.MulticastLock} — avoids Android's {@code FAILURE_ALREADY_ACTIVE} race.</li>
 *   <li>Active parallel {@code /24} HTTP subnet sweep on {@link #scanNow(Context, boolean)} — finds
 *       every reachable CineTV even on ISP routers that filter multicast/broadcast packets.</li>
 * </ol>
 */
public final class PeerDiscovery {

    private static final String TAG = "CineTvPeers";
    private static final String TYPE = "_cinetv._tcp.";
    static final int UDP_PORT = 41893;
    static final String UDP_PING = "CINETV_PING_V1";
    static final String UDP_HERE_PREFIX = "CINETV_HERE_V1|";
    private static final long STALE_MS = 180_000L;
    private static final long MIN_SCAN_COOLDOWN_MS = 3_500L;

    private static final Map<String, PeerInfo> peers = new ConcurrentHashMap<>();
    private static final ConcurrentLinkedQueue<NsdServiceInfo> resolveQueue = new ConcurrentLinkedQueue<>();
    private static final AtomicBoolean resolving = new AtomicBoolean(false);
    private static final Object SCAN_LOCK = new Object();

    private static volatile boolean started;
    private static volatile Context appCtx;
    private static volatile NsdManager.RegistrationListener regListener;
    private static volatile NsdManager.DiscoveryListener discListener;
    private static volatile String registeredName;
    private static volatile DatagramSocket udpSocket;
    private static volatile long lastScanCompletedAt;
    private static volatile boolean scanInProgress;

    static final class PeerInfo {
        final String name;
        final String ip;
        final int port;
        final String url;
        final String secureUrl;
        final String method;
        final long lastSeenMs;

        PeerInfo(String name, String ip, int port, String secureUrl, String method, long lastSeenMs) {
            this.name = (name == null || name.trim().isEmpty()) ? ip : name.trim();
            this.ip = ip;
            this.port = port > 0 ? port : 8080;
            this.url = "http://" + ip + ":" + this.port + "/";
            this.secureUrl = sanitizeSecureUrl(secureUrl);
            this.method = method != null ? method : "lan";
            this.lastSeenMs = lastSeenMs;
        }
    }

    private PeerDiscovery() {}

    // ---- Pure, JVM-testable protocol & LAN helpers ---------------------------------------------

    static String sanitizeSecureUrl(String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        if (s.isEmpty() || "null".equalsIgnoreCase(s)) return "";
        if (!s.startsWith("https://")) return "";
        return s.endsWith("/") ? s : (s + "/");
    }

    static boolean isValidLanIpv4(String ip) {
        if (ip == null || ip.isEmpty()) return false;
        String[] parts = ip.split("\\.");
        if (parts.length != 4) return false;
        int[] oct = new int[4];
        for (int i = 0; i < 4; i++) {
            if (parts[i].isEmpty() || parts[i].length() > 3) return false;
            try {
                oct[i] = Integer.parseInt(parts[i]);
            } catch (NumberFormatException e) {
                return false;
            }
            if (oct[i] < 0 || oct[i] > 255) return false;
        }
        // RFC1918 private LAN ranges: 10.0.0.0/8, 172.16.0.0/12, 192.168.0.0/16
        if (oct[0] == 10) return true;
        if (oct[0] == 192 && oct[1] == 168) return true;
        return oct[0] == 172 && oct[1] >= 16 && oct[1] <= 31;
    }

    static String subnetPrefix(String ip) {
        if (!isValidLanIpv4(ip)) return null;
        int lastDot = ip.lastIndexOf('.');
        return lastDot > 0 ? ip.substring(0, lastDot + 1) : null;
    }

    static String directedBroadcast(String ip) {
        String prefix = subnetPrefix(ip);
        return prefix != null ? prefix + "255" : null;
    }

    static String buildBeaconPacket(String name, String ip, int port, String secureUrl) {
        try {
            JSONObject obj = new JSONObject();
            obj.put("name", (name == null || name.trim().isEmpty()) ? "CineTV" : name.trim());
            if (ip != null && !ip.trim().isEmpty()) obj.put("ip", ip.trim());
            obj.put("port", port > 0 ? port : 8080);
            String sec = sanitizeSecureUrl(secureUrl);
            if (!sec.isEmpty()) obj.put("secure", sec);
            return UDP_HERE_PREFIX + obj.toString();
        } catch (Throwable ignored) {
            return UDP_HERE_PREFIX + "{\"name\":\"CineTV\",\"port\":8080}";
        }
    }

    static PeerInfo parseBeaconPacket(String payload, String senderIp, String selfIp, int selfPort, long nowMs) {
        if (payload == null || !payload.startsWith(UDP_HERE_PREFIX)) return null;
        String jsonStr = payload.substring(UDP_HERE_PREFIX.length()).trim();
        if (jsonStr.isEmpty()) return null;
        try {
            JSONObject obj = new JSONObject(jsonStr);
            String ip = obj.optString("ip", "").trim();
            if (!isValidLanIpv4(ip)) {
                ip = (senderIp != null && isValidLanIpv4(senderIp.trim())) ? senderIp.trim() : "";
            }
            if (ip.isEmpty()) return null;
            int port = obj.optInt("port", 8080);
            if (port <= 0 || port > 65535) port = 8080;
            if (ip.equals(selfIp) && port == selfPort) return null;
            String name = obj.optString("name", "").trim();
            String secure = sanitizeSecureUrl(obj.optString("secure", ""));
            return new PeerInfo(name.isEmpty() ? ip : name, ip, port, secure, "udp", nowMs);
        } catch (Throwable ignored) {
            return null;
        }
    }

    static PeerInfo parseHttpInfoPeer(String jsonBody, String ip, int port, String selfIp, int selfPort, long nowMs) {
        if (jsonBody == null || jsonBody.isEmpty() || !isValidLanIpv4(ip)) return null;
        if (ip.equals(selfIp) && port == selfPort) return null;
        try {
            JSONObject obj = new JSONObject(jsonBody);
            if (!obj.optBoolean("ok", false)) return null;
            String name = obj.optString("name", "").trim();
            if (name.isEmpty()) return null;
            String secure = obj.isNull("secure") ? "" : sanitizeSecureUrl(obj.optString("secure", ""));
            return new PeerInfo(name, ip, port, secure, "subnet", nowMs);
        } catch (Throwable ignored) {
            return null;
        }
    }

    // ---- Lifecycle & Discovery -----------------------------------------------------------------

    public static synchronized void refreshServiceName(Context ctx) {
        if (!started || ctx == null) return;
        appCtx = ctx.getApplicationContext();
        String currentName = RemotePairing.tvName(ctx);
        if (currentName == null || currentName.equals(registeredName)) return;
        registerNsd(appCtx, currentName);
        sendUdpAnnouncementAsync();
    }

    public static synchronized void start(Context ctx) {
        if (ctx == null) return;
        appCtx = ctx.getApplicationContext();
        if (started) return;
        started = true;
        startUdpDiscovery();
        startNsdDiscovery(appCtx);
        // Run one light discovery burst shortly after startup so peers are ready immediately
        Thread bootScan = new Thread(() -> {
            try {
                Thread.sleep(1500L);
                sendUdpBurst();
                scanNow(appCtx, false);
            } catch (Throwable ignored) {
            }
        }, "cinetv-peer-boot");
        bootScan.setDaemon(true);
        bootScan.start();
    }

    /** Stops background LAN peer discovery sockets and NSD listeners to save memory while playback runs. */
    public static synchronized void stop() {
        started = false;
        DatagramSocket sock = udpSocket;
        udpSocket = null;
        if (sock != null) {
            try { sock.close(); } catch (Throwable ignored) {}
        }
        Context ctx = appCtx;
        if (ctx != null) {
            try {
                NsdManager nsd = (NsdManager) ctx.getSystemService(Context.NSD_SERVICE);
                if (nsd != null) {
                    if (discListener != null) {
                        try { nsd.stopServiceDiscovery(discListener); } catch (Throwable ignored) {}
                        discListener = null;
                    }
                    if (regListener != null) {
                        try { nsd.unregisterService(regListener); } catch (Throwable ignored) {}
                        regListener = null;
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        resolveQueue.clear();
        resolving.set(false);
    }

    /**
     * Runs an active multi-layer LAN discovery pass (UDP broadcast + NSD refresh + fast /24 HTTP sweep).
     * Safe to call from HTTP request threads; coalesces overlapping scans.
     */
    public static JSONArray scanNow(Context ctx, boolean force) {
        if (ctx != null) appCtx = ctx.getApplicationContext();
        if (!started && appCtx != null) start(appCtx);

        long now = System.currentTimeMillis();
        if (!force && (now - lastScanCompletedAt) < MIN_SCAN_COOLDOWN_MS && !peers.isEmpty()) {
            return peers();
        }

        synchronized (SCAN_LOCK) {
            now = System.currentTimeMillis();
            if (!force && (now - lastScanCompletedAt) < MIN_SCAN_COOLDOWN_MS) {
                return peers();
            }
            if (scanInProgress) {
                return peers();
            }
            scanInProgress = true;
            WifiManager.MulticastLock mLock = acquireMulticastLock(appCtx);
            try {
                // 1. UDP broadcast ping + self announcement
                sendUdpBurst();
                // 2. Restart NSD browse if needed so newly booted TVs are rediscovered
                restartNsdBrowse(appCtx);
                // 3. Fast parallel /24 LAN HTTP sweep (works even when routers drop multicast/broadcast)
                Set<String> foundDuringSweep = sweepLocalSubnet();
                // 4. Prune peers that weren't seen recently and didn't respond to sweep
                long cutoff = System.currentTimeMillis();
                for (Map.Entry<String, PeerInfo> entry : peers.entrySet()) {
                    PeerInfo p = entry.getValue();
                    boolean fresh = (cutoff - p.lastSeenMs) < 12_000L;
                    if (!fresh && !foundDuringSweep.contains(entry.getKey()) && (cutoff - p.lastSeenMs) > STALE_MS) {
                        peers.remove(entry.getKey());
                    }
                }
                lastScanCompletedAt = System.currentTimeMillis();
            } catch (Throwable t) {
                Log.w(TAG, "Active peer scan warning: " + t.getMessage());
            } finally {
                scanInProgress = false;
                releaseMulticastLock(mLock);
            }
        }
        return peers();
    }

    // ---- Layer 1: UDP LAN Broadcast Beacon & Query/Reply ---------------------------------------

    private static void startUdpDiscovery() {
        Thread listener = new Thread(() -> {
            DatagramSocket sock = null;
            try {
                sock = new DatagramSocket(null);
                sock.setReuseAddress(true);
                sock.setBroadcast(true);
                sock.bind(new InetSocketAddress(UDP_PORT));
                udpSocket = sock;
                byte[] buf = new byte[1024];
                while (!sock.isClosed()) {
                    try {
                        DatagramPacket pkt = new DatagramPacket(buf, buf.length);
                        sock.receive(pkt);
                        String msg = new String(pkt.getData(), 0, pkt.getLength(), StandardCharsets.UTF_8).trim();
                        String senderIp = pkt.getAddress() != null ? pkt.getAddress().getHostAddress() : "";
                        String selfIp = RemotePairing.localIp();
                        int selfPort = TvWebRemoteServer.port();
                        if (msg.equals(UDP_PING)) {
                            if (senderIp != null && !senderIp.equals(selfIp)) {
                                String reply = buildSelfBeacon();
                                byte[] rb = reply.getBytes(StandardCharsets.UTF_8);
                                DatagramPacket resp = new DatagramPacket(rb, rb.length, pkt.getAddress(), pkt.getPort());
                                sock.send(resp);
                            }
                        } else if (msg.startsWith(UDP_HERE_PREFIX)) {
                            PeerInfo info = parseBeaconPacket(msg, senderIp, selfIp, selfPort, System.currentTimeMillis());
                            if (info != null) {
                                upsertPeer(info);
                            }
                        }
                    } catch (Throwable ignored) {
                    }
                }
            } catch (Throwable t) {
                Log.w(TAG, "UDP discovery listener unavailable: " + t.getMessage());
            } finally {
                if (sock != null) {
                    try { sock.close(); } catch (Throwable ignored) {}
                }
                udpSocket = null;
            }
        }, "cinetv-udp-peers");
        listener.setDaemon(true);
        listener.start();

        // Periodic quiet beacon every 35s so TVs on the LAN stay aware of each other
        Thread beacon = new Thread(() -> {
            while (started) {
                try {
                    Thread.sleep(35_000L);
                    sendUdpPacket(buildSelfBeacon());
                } catch (Throwable ignored) {
                }
            }
        }, "cinetv-udp-beacon");
        beacon.setDaemon(true);
        beacon.start();
    }

    private static String buildSelfBeacon() {
        Context c = appCtx;
        String name = c != null ? RemotePairing.tvName(c) : "CineTV";
        String ip = RemotePairing.localIp();
        int port = TvWebRemoteServer.port();
        String secure = TvWebRemoteServer.secureBaseUrl();
        return buildBeaconPacket(name, ip, port, secure);
    }

    private static void sendUdpAnnouncementAsync() {
        Thread t = new Thread(() -> sendUdpPacket(buildSelfBeacon()), "cinetv-udp-announce");
        t.setDaemon(true);
        t.start();
    }

    private static void sendUdpBurst() {
        sendUdpPacket(buildSelfBeacon());
        sendUdpPacket(UDP_PING);
        try { Thread.sleep(110L); } catch (InterruptedException ignored) {}
        sendUdpPacket(UDP_PING);
    }

    private static void sendUdpPacket(String payload) {
        if (payload == null) return;
        byte[] data = payload.getBytes(StandardCharsets.UTF_8);
        String selfIp = RemotePairing.localIp();
        String directed = directedBroadcast(selfIp);
        DatagramSocket sock = udpSocket;
        DatagramSocket temp = null;
        try {
            if (sock == null || sock.isClosed()) {
                temp = new DatagramSocket();
                temp.setBroadcast(true);
                sock = temp;
            }
            if (directed != null) {
                try {
                    sock.send(new DatagramPacket(data, data.length, InetAddress.getByName(directed), UDP_PORT));
                } catch (Throwable ignored) {
                }
            }
            try {
                sock.send(new DatagramPacket(data, data.length, InetAddress.getByName("255.255.255.255"), UDP_PORT));
            } catch (Throwable ignored) {
            }
        } catch (Throwable ignored) {
        } finally {
            if (temp != null) {
                try { temp.close(); } catch (Throwable ignored) {}
            }
        }
    }

    // ---- Layer 2: Serialized NsdManager (DNS-SD) -----------------------------------------------

    private static void startNsdDiscovery(Context ctx) {
        if (ctx == null) return;
        registerNsd(ctx, RemotePairing.tvName(ctx));
        restartNsdBrowse(ctx);
    }

    private static synchronized void registerNsd(Context ctx, String name) {
        try {
            final NsdManager nsd = (NsdManager) ctx.getSystemService(Context.NSD_SERVICE);
            if (nsd == null) return;
            if (regListener != null) {
                try { nsd.unregisterService(regListener); } catch (Throwable ignored) {}
            }
            NsdServiceInfo me = new NsdServiceInfo();
            registeredName = (name == null || name.trim().isEmpty()) ? "CineTV" : name.trim();
            me.setServiceName(registeredName);
            me.setServiceType(TYPE);
            me.setPort(TvWebRemoteServer.port());
            regListener = new NsdManager.RegistrationListener() {
                @Override public void onServiceRegistered(NsdServiceInfo i) {
                    if (i != null && i.getServiceName() != null) registeredName = i.getServiceName();
                }
                @Override public void onRegistrationFailed(NsdServiceInfo i, int e) {}
                @Override public void onServiceUnregistered(NsdServiceInfo i) {}
                @Override public void onUnregistrationFailed(NsdServiceInfo i, int e) {}
            };
            nsd.registerService(me, NsdManager.PROTOCOL_DNS_SD, regListener);
        } catch (Throwable t) {
            Log.w(TAG, "NSD register unavailable: " + t.getMessage());
        }
    }

    private static synchronized void restartNsdBrowse(Context ctx) {
        if (ctx == null) return;
        try {
            final NsdManager nsd = (NsdManager) ctx.getSystemService(Context.NSD_SERVICE);
            if (nsd == null) return;
            if (discListener != null) {
                try { nsd.stopServiceDiscovery(discListener); } catch (Throwable ignored) {}
                discListener = null;
            }
            discListener = new NsdManager.DiscoveryListener() {
                @Override
                public void onServiceFound(NsdServiceInfo info) {
                    if (info == null) return;
                    String foundName = info.getServiceName();
                    if (foundName != null && foundName.equals(registeredName)) return;
                    resolveQueue.offer(info);
                    drainResolveQueue(nsd);
                }

                @Override
                public void onServiceLost(NsdServiceInfo info) {
                    String lostName = info != null ? info.getServiceName() : null;
                    if (lostName == null) return;
                    for (Map.Entry<String, PeerInfo> e : peers.entrySet()) {
                        if (lostName.equals(e.getValue().name) && "mdns".equals(e.getValue().method)) {
                            peers.remove(e.getKey());
                        }
                    }
                }

                @Override public void onDiscoveryStarted(String t) {}
                @Override public void onDiscoveryStopped(String t) {}
                @Override public void onStartDiscoveryFailed(String t, int e) {}
                @Override public void onStopDiscoveryFailed(String t, int e) {}
            };
            nsd.discoverServices(TYPE, NsdManager.PROTOCOL_DNS_SD, discListener);
        } catch (Throwable t) {
            Log.w(TAG, "NSD browse unavailable: " + t.getMessage());
        }
    }

    /** Serializes NsdManager.resolveService calls to prevent Android's FAILURE_ALREADY_ACTIVE (error 3). */
    private static void drainResolveQueue(final NsdManager nsd) {
        if (!resolving.compareAndSet(false, true)) return;
        final NsdServiceInfo next = resolveQueue.poll();
        if (next == null) {
            resolving.set(false);
            return;
        }
        try {
            nsd.resolveService(next, new NsdManager.ResolveListener() {
                @Override
                public void onResolveFailed(NsdServiceInfo i, int errorCode) {
                    resolving.set(false);
                    drainResolveQueue(nsd);
                }

                @Override
                public void onServiceResolved(NsdServiceInfo i) {
                    try {
                        if (i != null && i.getHost() != null) {
                            String ip = i.getHost().getHostAddress();
                            int port = i.getPort();
                            if (isValidLanIpv4(ip) && port > 0
                                    && !(ip.equals(RemotePairing.localIp()) && port == TvWebRemoteServer.port())) {
                                String cleanName = i.getServiceName() != null ? i.getServiceName().trim() : ip;
                                upsertPeer(new PeerInfo(cleanName, ip, port, "", "mdns", System.currentTimeMillis()));
                                // Enrich with HTTPS secure URL and exact TV name in background
                                probeSingleHostAsync(ip, port);
                            }
                        }
                    } finally {
                        resolving.set(false);
                        drainResolveQueue(nsd);
                    }
                }
            });
        } catch (Throwable ignored) {
            resolving.set(false);
        }
    }

    // ---- Layer 3: Active Fast /24 LAN HTTP Subnet Sweep ----------------------------------------

    private static Set<String> sweepLocalSubnet() {
        Set<String> foundKeys = Collections.synchronizedSet(new HashSet<String>());
        final String selfIp = RemotePairing.localIp();
        final int selfPort = TvWebRemoteServer.port();
        final String prefix = subnetPrefix(selfIp);
        if (prefix == null) return foundKeys;

        final int[] probePorts = (selfPort == 8080) ? new int[]{8080} : new int[]{8080, selfPort};
        final ExecutorService pool = Executors.newFixedThreadPool(24);
        final CountDownLatch latch = new CountDownLatch(254);
        for (int host = 1; host <= 254; host++) {
            final String candidateIp = prefix + host;
            pool.execute(() -> {
                try {
                    if (candidateIp.equals(selfIp)) return;
                    for (int port : probePorts) {
                        PeerInfo hit = probeHttpPeer(candidateIp, port, selfIp, selfPort);
                        if (hit != null) {
                            upsertPeer(hit);
                            foundKeys.add(hit.ip + ":" + hit.port);
                            break;
                        }
                    }
                } finally {
                    latch.countDown();
                }
            });
        }
        try {
            latch.await(4200L, TimeUnit.MILLISECONDS);
        } catch (InterruptedException ignored) {
        } finally {
            pool.shutdownNow();
        }
        return foundKeys;
    }

    private static void probeSingleHostAsync(final String ip, final int port) {
        Thread t = new Thread(() -> {
            PeerInfo hit = probeHttpPeer(ip, port, RemotePairing.localIp(), TvWebRemoteServer.port());
            if (hit != null) upsertPeer(hit);
        }, "cinetv-peer-probe");
        t.setDaemon(true);
        t.start();
    }

    private static PeerInfo probeHttpPeer(String ip, int port, String selfIp, int selfPort) {
        // Quick TCP reachability check before full HTTP setup
        Socket s = null;
        try {
            s = new Socket();
            s.connect(new InetSocketAddress(ip, port), 260);
        } catch (Throwable ignored) {
            return null;
        } finally {
            if (s != null) {
                try { s.close(); } catch (Throwable ignored) {}
            }
        }

        HttpURLConnection conn = null;
        try {
            URL url = new URL("http://" + ip + ":" + port + "/api/info");
            conn = (HttpURLConnection) url.openConnection();
            conn.setConnectTimeout(350);
            conn.setReadTimeout(600);
            conn.setRequestMethod("GET");
            conn.setUseCaches(false);
            if (conn.getResponseCode() != 200) return null;
            StringBuilder sb = new StringBuilder();
            try (BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                char[] buf = new char[512];
                int n;
                while ((n = br.read(buf)) != -1 && sb.length() < 4096) {
                    sb.append(buf, 0, n);
                }
            }
            return parseHttpInfoPeer(sb.toString(), ip, port, selfIp, selfPort, System.currentTimeMillis());
        } catch (Throwable ignored) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static void upsertPeer(PeerInfo incoming) {
        if (incoming == null || !isValidLanIpv4(incoming.ip)) return;
        String key = incoming.ip + ":" + incoming.port;
        PeerInfo prev = peers.get(key);
        if (prev != null) {
            String bestName = (!incoming.name.equals(incoming.ip)) ? incoming.name : prev.name;
            String bestSecure = !incoming.secureUrl.isEmpty() ? incoming.secureUrl : prev.secureUrl;
            peers.put(key, new PeerInfo(bestName, incoming.ip, incoming.port, bestSecure, incoming.method, incoming.lastSeenMs));
        } else {
            peers.put(key, incoming);
        }
    }

    private static WifiManager.MulticastLock acquireMulticastLock(Context ctx) {
        if (ctx == null) return null;
        try {
            WifiManager wm = (WifiManager) ctx.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wm == null) return null;
            WifiManager.MulticastLock lock = wm.createMulticastLock("cinetv-peers");
            lock.setReferenceCounted(false);
            lock.acquire();
            return lock;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static void releaseMulticastLock(WifiManager.MulticastLock lock) {
        if (lock == null) return;
        try {
            if (lock.isHeld()) lock.release();
        } catch (Throwable ignored) {
        }
    }

    /** Other CineTV TVs here: [{name, url, secureUrl, ip, port, method, lastSeenMs}]. */
    public static JSONArray peers() {
        JSONArray out = new JSONArray();
        String selfIp = RemotePairing.localIp();
        int selfPort = TvWebRemoteServer.port();
        long now = System.currentTimeMillis();
        List<PeerInfo> sorted = new ArrayList<>();
        for (Map.Entry<String, PeerInfo> entry : peers.entrySet()) {
            PeerInfo p = entry.getValue();
            if (p.ip.equals(selfIp) && p.port == selfPort) continue;
            if ((now - p.lastSeenMs) > STALE_MS * 3L) {
                peers.remove(entry.getKey());
                continue;
            }
            sorted.add(p);
        }
        Collections.sort(sorted, new Comparator<PeerInfo>() {
            @Override
            public int compare(PeerInfo a, PeerInfo b) {
                return a.name.compareToIgnoreCase(b.name);
            }
        });
        for (PeerInfo p : sorted) {
            try {
                JSONObject item = new JSONObject()
                        .put("name", p.name)
                        .put("url", p.url)
                        .put("ip", p.ip)
                        .put("port", p.port)
                        .put("method", p.method)
                        .put("lastSeenMs", p.lastSeenMs);
                if (!p.secureUrl.isEmpty()) item.put("secureUrl", p.secureUrl);
                out.put(item);
            } catch (Throwable ignored) {
            }
        }
        return out;
    }
}
