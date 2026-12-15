package com.cinetv.launcher.remote;

import android.content.Context;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Several CineTV TVs on one network find each other (DNS-SD "_cinetv._tcp"), so the phone page can
 * list them and switch between them with one tap; each TV still pairs its phones on its own.
 */
public final class PeerDiscovery {

    private static final String TAG = "CineTvPeers";
    private static final String TYPE = "_cinetv._tcp.";
    private static final Map<String, PeerInfo> peers = new ConcurrentHashMap<>();
    private static boolean started;
    private static NsdManager.RegistrationListener regListener;
    private static String registeredName;

    private static final class PeerInfo {
        final String name;
        final String ip;
        final int port;
        final String url;

        PeerInfo(String name, String ip, int port) {
            this.name = name;
            this.ip = ip;
            this.port = port;
            this.url = "http://" + ip + ":" + port + "/";
        }
    }

    private PeerDiscovery() {}

    public static synchronized void refreshServiceName(Context ctx) {
        if (!started || ctx == null) return;
        String currentName = RemotePairing.tvName(ctx);
        if (currentName == null || currentName.equals(registeredName)) return;
        try {
            final NsdManager nsd = (NsdManager) ctx.getSystemService(Context.NSD_SERVICE);
            if (nsd == null) return;
            if (regListener != null) {
                try { nsd.unregisterService(regListener); } catch (Throwable ignored) {}
            }
            NsdServiceInfo me = new NsdServiceInfo();
            me.setServiceName(currentName);
            me.setServiceType(TYPE);
            me.setPort(TvWebRemoteServer.port());
            registeredName = currentName;
            regListener = new NsdManager.RegistrationListener() {
                @Override public void onServiceRegistered(NsdServiceInfo i) {}
                @Override public void onRegistrationFailed(NsdServiceInfo i, int e) {}
                @Override public void onServiceUnregistered(NsdServiceInfo i) {}
                @Override public void onUnregistrationFailed(NsdServiceInfo i, int e) {}
            };
            nsd.registerService(me, NsdManager.PROTOCOL_DNS_SD, regListener);
        } catch (Throwable ignored) {
        }
    }

    public static synchronized void start(Context ctx) {
        if (started) return;
        started = true;
        try {
            final NsdManager nsd = (NsdManager) ctx.getSystemService(Context.NSD_SERVICE);
            if (nsd == null) return;
            NsdServiceInfo me = new NsdServiceInfo();
            registeredName = RemotePairing.tvName(ctx);
            me.setServiceName(registeredName);
            me.setServiceType(TYPE);
            me.setPort(TvWebRemoteServer.port());
            regListener = new NsdManager.RegistrationListener() {
                @Override public void onServiceRegistered(NsdServiceInfo i) {}
                @Override public void onRegistrationFailed(NsdServiceInfo i, int e) {}
                @Override public void onServiceUnregistered(NsdServiceInfo i) {}
                @Override public void onUnregistrationFailed(NsdServiceInfo i, int e) {}
            };
            nsd.registerService(me, NsdManager.PROTOCOL_DNS_SD, regListener);
            nsd.discoverServices(TYPE, NsdManager.PROTOCOL_DNS_SD, new NsdManager.DiscoveryListener() {
                @Override
                public void onServiceFound(NsdServiceInfo info) {
                    try {
                        nsd.resolveService(info, new NsdManager.ResolveListener() {
                            @Override public void onResolveFailed(NsdServiceInfo i, int e) {}

                            @Override
                            public void onServiceResolved(NsdServiceInfo i) {
                                if (i.getHost() == null) return;
                                String ip = i.getHost().getHostAddress();
                                int port = i.getPort();
                                if (ip == null || port <= 0) return;
                                if (ip.equals(RemotePairing.localIp()) && port == TvWebRemoteServer.port()) return;
                                String cleanName = i.getServiceName() != null ? i.getServiceName().trim() : ip;
                                peers.put(ip + ":" + port, new PeerInfo(cleanName, ip, port));
                            }
                        });
                    } catch (Throwable ignored) {
                    }
                }

                @Override
                public void onServiceLost(NsdServiceInfo info) {
                    String lostName = info != null ? info.getServiceName() : null;
                    if (lostName == null) return;
                    for (Map.Entry<String, PeerInfo> e : peers.entrySet()) {
                        if (lostName.equals(e.getValue().name)) {
                            peers.remove(e.getKey());
                        }
                    }
                }

                @Override public void onDiscoveryStarted(String t) {}
                @Override public void onDiscoveryStopped(String t) {}
                @Override public void onStartDiscoveryFailed(String t, int e) {}
                @Override public void onStopDiscoveryFailed(String t, int e) {}
            });
        } catch (Throwable t) {
            Log.w(TAG, "Discovery unavailable: " + t);
        }
    }

    /** Other CineTV TVs here: [{name, url, ip, port}]. */
    public static JSONArray peers() {
        JSONArray out = new JSONArray();
        String selfIp = RemotePairing.localIp();
        int selfPort = TvWebRemoteServer.port();
        for (PeerInfo p : peers.values()) {
            if (p.ip.equals(selfIp) && p.port == selfPort) continue;
            try {
                out.put(new JSONObject()
                        .put("name", p.name)
                        .put("url", p.url)
                        .put("ip", p.ip)
                        .put("port", p.port));
            } catch (Throwable ignored) {
            }
        }
        return out;
    }
}
