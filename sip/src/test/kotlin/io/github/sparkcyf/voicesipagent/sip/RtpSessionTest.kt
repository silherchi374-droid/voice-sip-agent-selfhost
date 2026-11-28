package io.github.sparkcyf.voicesipagent.sip

import io.github.sparkcyf.voicesipagent.sip.media.AudioCodec
import io.github.sparkcyf.voicesipagent.sip.media.RtpParams
import io.github.sparkcyf.voicesipagent.sip.media.RtpSession
import java.net.InetAddress
import java.net.InetSocketAddress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Symmetric RTP (RFC 4961) source learning. These tests exercise RtpSession.acceptPacket
 * directly, with no UDP I/O: the sandbox blocks Java UDP sends, so the socket-level
 * behaviour (a real packet teaching the session) is verified on CI instead. The scenario:
 * the peer's SDP address may be an ICE srflx / CGNAT address that is not reachable,
 * while its packets arrive from its real socket (e.g. the iPhone on the hotspot LAN
 * advertises the carrier's public address but sends from 192.168.43.x). The session
 * must learn the send destination from the first decodable packet.
 */
class RtpSessionTest {
    private fun session(
        advertised: InetSocketAddress,
        onLearned: ((InetSocketAddress, InetSocketAddress) -> Unit)? = null,
    ): RtpSession {
        // Bound but never started: no receive thread runs, no packets are sent.
        val socket = RtpSession.bindSocket(InetAddress.getByName("127.0.0.1"))
        return RtpSession(socket, RtpParams(advertised, AudioCodec.PCMU, 0, 101, true), { _, _ -> }, onLearned)
    }

    @Test
    fun learnsRemoteFromFirstPacket() {
        val advertised = InetSocketAddress(InetAddress.getByName("203.0.113.7"), 9999)
        val real = InetSocketAddress(InetAddress.getByName("192.168.43.5"), 40002)
        var learned: InetSocketAddress? = null
        var advertisedSeen: InetSocketAddress? = null
        val s = session(advertised) { l, a -> learned = l; advertisedSeen = a }
        try {
            assertTrue("first decodable packet is accepted", s.acceptPacket(real, 0))
            assertEquals("send destination is the real socket", real, s.currentRemote)
            assertEquals(real, learned)
            assertEquals(advertised, advertisedSeen)
            // Packets from the learned source keep being accepted...
            assertTrue(s.acceptPacket(real, 0))
            // ...while a stranger is dropped.
            assertFalse(s.acceptPacket(InetSocketAddress(InetAddress.getByName("10.9.9.9"), 40002), 0))
            assertEquals(real, s.currentRemote)
        } finally {
            s.close()
        }
    }

    @Test
    fun keepsSdpRemoteWhenItMatches() {
        val sdpRemote = InetSocketAddress(InetAddress.getByName("192.168.43.5"), 40002)
        var learned: InetSocketAddress? = null
        val s = session(sdpRemote) { l, _ -> learned = l }
        try {
            assertTrue(s.acceptPacket(sdpRemote, 0))
            assertEquals("SDP address already correct: destination unchanged", sdpRemote, s.currentRemote)
            assertNull("no learn event when the SDP address already matches", learned)
        } finally {
            s.close()
        }
    }

    @Test
    fun unknownPayloadTypeDoesNotTeach() {
        val advertised = InetSocketAddress(InetAddress.getByName("203.0.113.7"), 9999)
        val real = InetSocketAddress(InetAddress.getByName("192.168.43.5"), 40002)
        var learned: InetSocketAddress? = null
        val s = session(advertised) { l, _ -> learned = l }
        try {
            assertFalse("undecodable payload type never teaches", s.acceptPacket(real, 96))
            assertNull(learned)
            assertEquals(advertised, s.currentRemote)
            // A later decodable packet still teaches.
            assertTrue(s.acceptPacket(real, 0))
            assertEquals(real, s.currentRemote)
        } finally {
            s.close()
        }
    }

    @Test
    fun newSdpAnswerForgetsTheOldRemote() {
        val advertised = InetSocketAddress(InetAddress.getByName("203.0.113.7"), 9999)
        val first = InetSocketAddress(InetAddress.getByName("192.168.43.5"), 40002)
        val second = InetSocketAddress(InetAddress.getByName("192.168.43.5"), 40004)
        val s = session(advertised)
        try {
            assertTrue(s.acceptPacket(first, 0))
            assertEquals(first, s.currentRemote)
            // A re-INVITE with a new SDP answer resets the learning...
            s.update(RtpParams(advertised, AudioCodec.PCMU, 0, 101, true))
            assertEquals(advertised, s.currentRemote)
            // ...and the next packet re-learns (here the peer moved to a new port).
            assertTrue(s.acceptPacket(second, 0))
            assertEquals(second, s.currentRemote)
        } finally {
            s.close()
        }
    }
}
