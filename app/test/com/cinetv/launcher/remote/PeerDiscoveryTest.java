package com.cinetv.launcher.remote;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class PeerDiscoveryTest {

    @Test
    public void validatesPrivateLanIpv4AndComputesSubnetBroadcast() {
        assertTrue(PeerDiscovery.isValidLanIpv4("192.168.1.50"));
        assertTrue(PeerDiscovery.isValidLanIpv4("10.0.0.12"));
        assertTrue(PeerDiscovery.isValidLanIpv4("172.16.5.9"));
        assertTrue(PeerDiscovery.isValidLanIpv4("172.31.254.1"));

        assertFalse(PeerDiscovery.isValidLanIpv4("127.0.0.1"));
        assertFalse(PeerDiscovery.isValidLanIpv4("8.8.8.8"));
        assertFalse(PeerDiscovery.isValidLanIpv4("169.254.1.2"));
        assertFalse(PeerDiscovery.isValidLanIpv4("172.32.0.1"));
        assertFalse(PeerDiscovery.isValidLanIpv4("999.168.1.1"));
        assertFalse(PeerDiscovery.isValidLanIpv4(""));
        assertFalse(PeerDiscovery.isValidLanIpv4(null));

        assertEquals("192.168.1.", PeerDiscovery.subnetPrefix("192.168.1.50"));
        assertEquals("192.168.1.255", PeerDiscovery.directedBroadcast("192.168.1.50"));
        assertNull(PeerDiscovery.directedBroadcast("8.8.8.8"));
    }

    @Test
    public void buildsAndParsesUdpBeaconPacketsWhileSkippingSelf() {
        String pkt = PeerDiscovery.buildBeaconPacket(
                "Yatak Odası TV",
                "192.168.1.64",
                8080,
                "https://192-168-1-64.local-ip.sh:9443"
        );
        assertTrue(pkt.startsWith(PeerDiscovery.UDP_HERE_PREFIX));

        PeerDiscovery.PeerInfo parsed = PeerDiscovery.parseBeaconPacket(
                pkt, "192.168.1.64", "192.168.1.50", 8080, 123456L
        );
        assertNotNull(parsed);
        assertEquals("Yatak Odası TV", parsed.name);
        assertEquals("192.168.1.64", parsed.ip);
        assertEquals(8080, parsed.port);
        assertEquals("http://192.168.1.64:8080/", parsed.url);
        assertEquals("https://192-168-1-64.local-ip.sh:9443/", parsed.secureUrl);
        assertEquals("udp", parsed.method);

        // Self packet is ignored
        assertNull(PeerDiscovery.parseBeaconPacket(pkt, "192.168.1.64", "192.168.1.64", 8080, 123456L));
        // Unrelated/malformed packets are ignored
        assertNull(PeerDiscovery.parseBeaconPacket("RANDOM_PACKET", "192.168.1.64", "192.168.1.50", 8080, 123456L));
    }

    @Test
    public void parsesHttpInfoSweepResponsesAndRejectsNonCineTvServers() {
        String body = "{\"ok\":true,\"name\":\"Salon OLED\",\"secure\":\"https://192-168-1-77.local-ip.sh:9443\"}";
        PeerDiscovery.PeerInfo hit = PeerDiscovery.parseHttpInfoPeer(
                body, "192.168.1.77", 8080, "192.168.1.50", 8080, 999L
        );
        assertNotNull(hit);
        assertEquals("Salon OLED", hit.name);
        assertEquals("http://192.168.1.77:8080/", hit.url);
        assertEquals("https://192-168-1-77.local-ip.sh:9443/", hit.secureUrl);
        assertEquals("subnet", hit.method);

        // Rejects non-ok or non-CineTV JSON
        assertNull(PeerDiscovery.parseHttpInfoPeer("{\"ok\":false,\"name\":\"Router\"}", "192.168.1.1", 8080, "192.168.1.50", 8080, 999L));
        assertNull(PeerDiscovery.parseHttpInfoPeer("<html>router</html>", "192.168.1.1", 8080, "192.168.1.50", 8080, 999L));
        assertNull(PeerDiscovery.parseHttpInfoPeer(body, "192.168.1.50", 8080, "192.168.1.50", 8080, 999L));
    }
}
