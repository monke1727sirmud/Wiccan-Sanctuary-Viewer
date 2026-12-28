package com.wiccansanctuary.viewer

import com.wiccansanctuary.viewer.core.ImDedupe
import com.wiccansanctuary.viewer.core.InboundDedupe
import com.wiccansanctuary.viewer.core.Lludp
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 0.3.1 regression tests. Live fault (0.3.0, Galaxy): one
 * Say showed "You (sent)" once but the grid echo twice; one
 * self private message likewise; object/HUD lines repeated
 * exactly. Cause: reliable inbound packets were resent by
 * the sim before our piggybacked ack arrived (AgentUpdate
 * ~1s), and nothing recognised the resend (same sequence,
 * resent flag) as the same packet. Correct is exactly one
 * echo per Say and one delivered line per private message,
 * while saying the same line twice on purpose still shows
 * twice.
 */
class DuplicateEchoTest {
    private fun ids() = Lludp.SessionIds(
        agentId = "11111111-2222-3333-4444-555555555555",
        sessionId = "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee",
        circuitCode = 42,
        avatarName = "Test Resident",
    )

    /** ChatFromSimulator exactly as OpenSim writes it. */
    private fun simChatBody(name: String, text: String): ByteArray {
        val nameBytes = name.toByteArray(Charsets.UTF_8) + byteArrayOf(0)
        var body = byteArrayOf(nameBytes.size.toByte()) + nameBytes
        body += Lludp.uuidBytes(ids().agentId)
        body += Lludp.uuidBytes(ids().agentId)
        body += byteArrayOf(1, 1, 1) // source, chat type, audible
        body += ByteArray(12)
        val textBytes = text.toByteArray(Charsets.UTF_8) + byteArrayOf(0)
        body += byteArrayOf(
            (textBytes.size and 0xFF).toByte(),
            ((textBytes.size shr 8) and 0xFF).toByte(),
        ) + textBytes
        return body
    }

    private fun chatWire(sequence: Int, text: String, resent: Boolean): ByteArray {
        val wire = Lludp.packet(
            sequence,
            Lludp.MSG_CHAT_FROM_SIMULATOR,
            simChatBody("Test Resident", text),
            reliable = true,
        )
        if (resent) wire[0] = (wire[0].toInt() or Lludp.FLAG_RESENT).toByte()
        return wire
    }

    /**
     * The circuit receive gate in miniature: ack every
     * reliable copy, process each sequence once, decode chat.
     * Returns shown lines to acked sequences.
     */
    private fun receiveAll(
        wires: List<ByteArray>,
        dedupe: InboundDedupe = InboundDedupe(),
    ): Pair<List<String>, List<Int>> {
        val lines = mutableListOf<String>()
        val acked = mutableListOf<Int>()
        for (wire in wires) {
            val packet = Lludp.parseInbound(wire)!!
            if (packet.reliable) acked.add(packet.sequence)
            if (!dedupe.shouldProcess(packet.sequence)) continue
            Lludp.decodeChat(packet.body)?.let {
                lines.add("${it.fromName}: ${it.text}")
            }
        }
        return lines to acked
    }

    @Test
    fun resentEchoShowsOnceButAcksBothTimes() {
        val (lines, acked) = receiveAll(
            listOf(
                chatWire(100, "Testing Chat", resent = false),
                chatWire(100, "Testing Chat", resent = true),
            ),
        )
        assertEquals(listOf("Test Resident: Testing Chat"), lines)
        // Both copies acked so the sim stops resending.
        assertEquals(listOf(100, 100), acked)
    }

    @Test
    fun resentFlagIsParsed() {
        val first = Lludp.parseInbound(chatWire(7, "hi", resent = false))!!
        val resend = Lludp.parseInbound(chatWire(7, "hi", resent = true))!!
        assertTrue(first.reliable)
        assertFalse(first.resent)
        assertTrue(resend.reliable)
        assertTrue(resend.resent)
        assertEquals(first.sequence, resend.sequence)
    }

    @Test
    fun sameLineSaidTwiceOnPurposeShowsTwice() {
        // Different sequence numbers = two real messages,
        // even with identical text. Dedupe is by packet
        // identity, never by message text.
        val (lines, acked) = receiveAll(
            listOf(
                chatWire(100, "Testing Chat", resent = false),
                chatWire(101, "Testing Chat", resent = false),
            ),
        )
        assertEquals(
            listOf(
                "Test Resident: Testing Chat",
                "Test Resident: Testing Chat",
            ),
            lines,
        )
        assertEquals(listOf(100, 101), acked)
    }

    @Test
    fun objectLinesRepeatedExactlyShowOnce() {
        val (lines, _) = receiveAll(
            listOf(
                chatWire(50, "HUD ready", resent = false),
                chatWire(50, "HUD ready", resent = true),
                chatWire(51, "HUD ready", resent = false),
            ),
        )
        assertEquals(2, lines.size)
    }

    @Test
    fun windowEvictsOldestAndResetClears() {
        val dedupe = InboundDedupe(windowSize = 4)
        for (seq in 1..4) assertTrue(dedupe.shouldProcess(seq))
        assertFalse(dedupe.shouldProcess(4))
        // Fifth packet evicts sequence 1 (bounded window,
        // wraparound-safe); a very late copy of 1 would be
        // processed again rather than wedging the window.
        assertTrue(dedupe.shouldProcess(5))
        assertTrue(dedupe.shouldProcess(1))
        // New session/circuit: reset forgets everything, so
        // sequence numbers restarting low are not suppressed.
        dedupe.reset()
        assertTrue(dedupe.shouldProcess(5))
        assertFalse(dedupe.shouldProcess(5))
    }

    @Test
    fun sequenceWraparoundValuesAreDistinct() {
        val dedupe = InboundDedupe()
        assertTrue(dedupe.shouldProcess(Int.MAX_VALUE))
        assertTrue(dedupe.shouldProcess(Int.MIN_VALUE)) // wrapped
        assertTrue(dedupe.shouldProcess(-1))
        assertTrue(dedupe.shouldProcess(0))
        assertFalse(dedupe.shouldProcess(Int.MIN_VALUE))
    }

    @Test
    fun imDuplicateByMessageIdDroppedDistinctKept() {
        val dedupe = ImDedupe()
        val idA = ByteArray(16) { 1 }
        val idB = ByteArray(16) { 2 }
        val from = ids().agentId
        assertFalse(dedupe.isDuplicate(from, Lludp.DIALOG_IM, idA))
        // Same sender + dialog + message ID: same message.
        assertTrue(dedupe.isDuplicate(from, Lludp.DIALOG_IM, idA))
        // Distinct message kept; same ID under a friendship
        // dialog is a different message and kept.
        assertFalse(dedupe.isDuplicate(from, Lludp.DIALOG_IM, idB))
        assertFalse(
            dedupe.isDuplicate(from, Lludp.DIALOG_FRIEND_OFFER, idA),
        )
        // All-zero ID has no identity: never deduped here.
        assertFalse(dedupe.isDuplicate(from, Lludp.DIALOG_IM, ByteArray(16)))
        assertFalse(dedupe.isDuplicate(from, Lludp.DIALOG_IM, ByteArray(16)))
        dedupe.reset()
        assertFalse(dedupe.isDuplicate(from, Lludp.DIALOG_IM, idA))
    }

    @Test
    fun packetAckWireBytesAreExact() {
        // PacketAck Fixed 0xFFFFFFFB, unreliable, count byte
        // then little-endian U32 packet IDs.
        val wire = Lludp.packet(
            sequence = 9,
            messageId = Lludp.MSG_PACKET_ACK,
            body = Lludp.packetAckBody(listOf(100, 0x01020304)),
            reliable = false,
            acks = emptyList(),
            frequency = Lludp.Frequency.FIXED,
        )
        val expected = byteArrayOf(
            0, // flags: not reliable, no appended acks
            0, 0, 0, 9, // sequence big-endian
            0, // extra header length
            0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFB.toByte(),
            2, // two packet IDs
            100, 0, 0, 0, // 100 little-endian
            0x04, 0x03, 0x02, 0x01, // 0x01020304 little-endian
        )
        assertArrayEquals(expected, wire)
    }

    @Test
    fun packetAckBodyCapsAt255() {
        val body = Lludp.packetAckBody((1..300).toList())
        assertEquals(255, body[0].toInt() and 0xFF)
        assertEquals(1 + 255 * 4, body.size)
    }

    @Test
    fun appendedAckTrailerStillBigEndianCountLast() {
        val wire = Lludp.packet(
            sequence = 3,
            messageId = Lludp.MSG_CHAT_FROM_VIEWER,
            body = Lludp.chatBody(ids(), "hi"),
            reliable = true,
            acks = listOf(100),
        )
        // Trailer: 00 00 00 64 (100 big-endian), count 01 last.
        assertArrayEquals(
            byteArrayOf(0, 0, 0, 100, 1),
            wire.copyOfRange(wire.size - 5, wire.size),
        )
        assertEquals(
            Lludp.FLAG_RELIABLE or Lludp.FLAG_ACK,
            wire[0].toInt() and 0xFF,
        )
    }
}
