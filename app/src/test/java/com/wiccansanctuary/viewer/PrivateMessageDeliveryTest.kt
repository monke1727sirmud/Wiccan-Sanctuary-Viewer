package com.wiccansanctuary.viewer

import com.wiccansanctuary.viewer.core.Lludp
import com.wiccansanctuary.viewer.core.OutboundReliability
import com.wiccansanctuary.viewer.core.ViewerState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 0.4.2 regression tests. Live report (0.4.0 and 0.4.1,
 * Galaxy): a private message to yourself showed the sent
 * line and "Waiting for the grid to deliver it back..."
 * but the delivered line never arrived, even after
 * waiting. It had been proven exactly once in 0.2.4 and
 * 0.3.1. The 0.4.1 audit called it below-the-fold only;
 * that was incomplete.
 *
 * Root-cause gaps found comparing proven 0.3.1 with
 * 0.4.x (IM construction/dispatch code was byte-identical;
 * only toolchain, password field and Flutter embedding
 * changed): reliable outbound packets were a single UDP
 * shot -- inbound acks were stripped/ignored and nothing
 * was ever retransmitted, so one lost datagram silently
 * ate an IM round trip -- and AgentThrottle, a standard
 * viewer handshake step, was never sent. These tests pin
 * retransmission, ack parsing, the throttle body, and
 * the honest still-waiting wording after 30 seconds.
 */
class PrivateMessageDeliveryTest {
    private fun ids() = Lludp.SessionIds(
        agentId = "11111111-2222-3333-4444-555555555555",
        sessionId = "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee",
        circuitCode = 42,
        avatarName = "Example Avatar",
    )

    private fun imPacket(sequence: Int): ByteArray = Lludp.packet(
        sequence,
        Lludp.MSG_IMPROVED_IM,
        Lludp.imBody(
            ids(), ids().agentId, "Testing Private",
            Lludp.DIALOG_IM, ByteArray(16) { (it + 1).toByte() },
            1_700_000_000,
        ),
        reliable = true,
    )

    @Test
    fun unackedImIsResentWithSameSequenceAndResentFlag() {
        val reliability = OutboundReliability()
        val wire = imPacket(7)
        reliability.track(7, wire, nowMs = 1_000)
        // Not due immediately.
        assertTrue(reliability.dueResends(1_500).isEmpty())
        // Due after the first delay: same sequence, resent
        // flag set, body identical.
        val due = reliability.dueResends(1_900)
        assertEquals(1, due.size)
        val resent = Lludp.parseInbound(due[0])!!
        assertEquals(7, resent.sequence)
        assertTrue(resent.resent)
        assertTrue(resent.reliable)
        assertEquals(Lludp.MSG_IMPROVED_IM, resent.messageId)
        val im = Lludp.decodeIm(resent.body)!!
        assertEquals("Testing Private", im.text)
        assertEquals(ids().agentId, im.toId)
    }

    @Test
    fun ackStopsRetransmission() {
        val reliability = OutboundReliability()
        reliability.track(7, imPacket(7), nowMs = 0)
        reliability.acknowledge(listOf(7))
        assertEquals(0, reliability.pendingCount())
        assertTrue(reliability.dueResends(60_000).isEmpty())
    }

    @Test
    fun resendsBackOffAndEventuallyGiveUp() {
        val reliability = OutboundReliability()
        reliability.track(9, imPacket(9), nowMs = 0)
        var now = 0L
        var resends = 0
        // Walk far into the future in small steps; the
        // packet must be resent a bounded number of times
        // and then forgotten, never looped forever.
        while (now < 600_000) {
            now += 100
            resends += reliability.dueResends(now).size
        }
        assertEquals(6, resends)
        assertEquals(0, reliability.pendingCount())
    }

    @Test
    fun appendedAcksAreParsedFromInboundTrailer() {
        // A sim packet acking our sequences 7 and 8 in the
        // big-endian trailer, count byte last.
        val wire = Lludp.packet(
            100,
            Lludp.MSG_CHAT_FROM_SIMULATOR,
            byteArrayOf(1, 2, 3),
            reliable = true,
            acks = listOf(7, 8),
        )
        val packet = Lludp.parseInbound(wire)!!
        assertEquals(listOf(7, 8), packet.appendedAcks)
        // And those acks stop retransmission of 7 and 8.
        val reliability = OutboundReliability()
        reliability.track(7, imPacket(7), nowMs = 0)
        reliability.track(8, imPacket(8), nowMs = 0)
        reliability.acknowledge(packet.appendedAcks)
        assertEquals(0, reliability.pendingCount())
    }

    @Test
    fun packetAckBodyDecodesLittleEndianIds() {
        val body = Lludp.packetAckBody(listOf(7, 300, 70_000))
        assertEquals(listOf(7, 300, 70_000), Lludp.decodePacketAckBody(body))
        assertTrue(Lludp.decodePacketAckBody(ByteArray(0)).isEmpty())
        // Truncated body decodes what fits, never throws.
        assertEquals(
            listOf(7),
            Lludp.decodePacketAckBody(body.copyOf(6)),
        )
    }

    @Test
    fun agentThrottleBodyMatchesTemplateLayout() {
        assertEquals(81, Lludp.MSG_AGENT_THROTTLE)
        val body = Lludp.agentThrottleBody(ids())
        // AgentID + SessionID + CircuitCode + GenCounter +
        // Variable1(28 bytes of F32 rates).
        assertEquals(16 + 16 + 4 + 4 + 1 + 28, body.size)
        assertEquals(ids().agentId, Lludp.uuidString(body, 0))
        assertEquals(ids().sessionId, Lludp.uuidString(body, 16))
        // CircuitCode little-endian at offset 32.
        assertEquals(42, body[32].toInt() and 0xFF)
        // Throttles variable length byte.
        assertEquals(28, body[40].toInt() and 0xFF)
        // First rate (resend) is a positive float.
        val bits = (body[41].toInt() and 0xFF) or
            ((body[42].toInt() and 0xFF) shl 8) or
            ((body[43].toInt() and 0xFF) shl 16) or
            ((body[44].toInt() and 0xFF) shl 24)
        assertTrue(Float.fromBits(bits) > 0f)
    }

    @Test
    fun waitingWordingTurnsPlainAfterThirtySeconds() {
        val state = ViewerState()
        assertNull(state.deliveryWaitMessage(0))
        state.addImLine(
            "You \u2192 Myself: Testing Private",
            nowMs = 10_000,
        )
        assertEquals(
            ViewerState.WAITING_DELIVERY_MESSAGE,
            state.deliveryWaitMessage(20_000),
        )
        assertEquals(
            ViewerState.STILL_WAITING_MESSAGE,
            state.deliveryWaitMessage(40_000),
        )
        // Delivered copy arrives: no waiting wording, and
        // no fake line was ever inserted.
        state.addImLine(
            "Example Avatar: Testing Private",
            nowMs = 41_000,
        )
        assertNull(state.deliveryWaitMessage(90_000))
        assertFalse(state.awaitingSelfDelivery())
        assertEquals(2, state.imLines().size)
    }

    @Test
    fun messageToFriendNeverWaits() {
        val state = ViewerState()
        state.addImLine("You \u2192 A Friend: hello", nowMs = 0)
        assertNull(state.deliveryWaitMessage(120_000))
    }
}
