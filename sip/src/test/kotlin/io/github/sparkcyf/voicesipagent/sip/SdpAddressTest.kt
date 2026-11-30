package io.github.sparkcyf.voicesipagent.sip

import org.junit.Assert.*
import org.junit.Test
import java.net.InetAddress
import java.net.InetSocketAddress

/**
 * SipUserAgent.sdpAddressFor() must never advertise 0.0.0.0 when a peer is known, and must
 * pick the address that routes to that peer (LAN peer -> hotspot-interface IP, internet
 * peer -> LTE IP). A 0.0.0.0 connection address tells a compliant UAC the stream is on
 * hold, so it sends no RTP at all (rx=0 for the whole call — the 2026-11-30 defect).
 * No sockets are bound here and no packets are sent, so these tests run in the sandbox.
 */
class SdpAddressTest {
    private val log = object : SipLog {
        override fun info(msg: String) {}
        override fun warn(msg: String, t: Throwable?) {}
    }

    private fun ua(provider: ((InetAddress) -> InetAddress?)? = null) =
        SipUserAgent(
            SipConfig(SipAccount("127.0.0.1", 5060, "test", "test"), localPort = 0, serverMode = true),
            log, provider,
        )

    @Test fun perPeerProviderAddressIsUsed() {
        // Hotspot peer -> hotspot IP; internet peer -> LTE IP.
        val u = ua { peer ->
            when (peer.hostAddress) {
                "10.70.176.78" -> InetAddress.getByName("10.119.161.118")
                "91.121.30.4" -> InetAddress.getByName("37.40.1.2")
                else -> null
            }
        }
        assertEquals("10.119.161.118", u.sdpAddressFor(InetSocketAddress("10.70.176.78", 5062)))
        assertEquals("37.40.1.2", u.sdpAddressFor(InetSocketAddress("91.121.30.4", 5060)))
    }

    @Test fun loopbackPeerRoutesToLoopback() {
        // The loopback peer is always answered with 127.0.0.1 — via the real
        // routeTo() path on a normal host, or via the peer-source fallback where
        // routeTo() only yields an IPv6 address (this sandbox's egress proxy).
        assertEquals("127.0.0.1", ua().sdpAddressFor(InetSocketAddress("127.0.0.1", 5062)))
    }

    @Test fun unroutablePeerNeverYieldsZeroAddress() {
        // No provider and localIp still 0.0.0.0 (never started): whatever the chain
        // returns — the routed address, a re-resolved localIp, or the peer's own
        // source address — it must never be 0.0.0.0.
        val got = ua().sdpAddressFor(InetSocketAddress("10.70.176.78", 5062))
        assertNotEquals("0.0.0.0", got)
    }

    @Test fun resolvedLocalIpIsUsedWhenNoPeer() {
        // The provider answers the resolveLocal() probe (8.8.8.8) with a fixed address,
        // so localIp becomes usable and is returned when there is no peer to route to.
        val u = ua { InetAddress.getByName("192.168.1.5") }
        assertEquals("192.168.1.5", u.sdpAddressFor(null))
    }
}
