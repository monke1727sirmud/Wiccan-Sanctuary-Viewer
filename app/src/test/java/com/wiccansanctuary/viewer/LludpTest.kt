package com.wiccansanctuary.viewer

import com.wiccansanctuary.viewer.core.Lludp
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LludpTest {
    private fun ids() = Lludp.SessionIds(
        agentId = "11111111-2222-3333-4444-555555555555",
        sessionId = "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee",
        circuitCode = 42,
        avatarName = "Test Resident",
    )

    @Test
    fun packetLowAndAckCap() {
        val acks = (0 until 300).toList()
        val bytes = Lludp.packet(
            sequence = 7,
            messageId = Lludp.MSG_CHAT_FROM_VIEWER,
            body = byteArrayOf(1, 2),
            reliable = true,
            acks = acks,
        )
        assertEquals(
            Lludp.FLAG_RELIABLE or Lludp.FLAG_ACK,
            bytes[0].toInt() and (Lludp.FLAG_RELIABLE or Lludp.FLAG_ACK),
        )
        // Ack count byte is last, capped at 255.
        assertEquals(255, bytes[bytes.size - 1].toInt() and 0xFF)
        val parsed = Lludp.parseInbound(bytes)
        assertNotNull(parsed)
        assertEquals(Lludp.MSG_CHAT_FROM_VIEWER, parsed!!.messageId)
        assertEquals(Lludp.Frequency.LOW, parsed.frequency)
        assertArrayEquals(byteArrayOf(1, 2), parsed.body)
    }

    @Test
    fun inboundZerocodedWithAcks() {
        // Hand-built inbound wire packet as a sim sends it:
        // zerocoded payload, then appended acks (big-endian
        // sequence numbers, count byte last) NOT zerocoded.
        // Outbound packets are never zerocoded since 0.2.2.
        val body = Lludp.chatBody(ids(), "hi") + ByteArray(32)
        val payload = byteArrayOf(
            0xFF.toByte(), 0xFF.toByte(), 0,
            Lludp.MSG_CHAT_FROM_SIMULATOR.toByte(),
        ) + body
        val encoded = Lludp.KotlinZerocode.encode(payload)
        assertTrue(encoded.size < payload.size)
        val wire = byteArrayOf(
            (Lludp.FLAG_ZEROCODE or Lludp.FLAG_RELIABLE or Lludp.FLAG_ACK).toByte(),
            0, 0, 0, 9, 0,
        ) + encoded + byteArrayOf(0, 0, 0, 5, 1)
        val parsed = Lludp.parseInbound(wire)
        assertNotNull(parsed)
        assertEquals(Lludp.MSG_CHAT_FROM_SIMULATOR, parsed!!.messageId)
        assertArrayEquals(body, parsed.body)
    }

    @Test
    fun inboundAckVariantsAndMalformed() {
        val body = byteArrayOf(9, 8, 7)
        // No acks, unencoded.
        var wire = Lludp.packet(1, Lludp.MSG_CHAT_FROM_VIEWER, body, reliable = true)
        assertArrayEquals(body, Lludp.parseInbound(wire)!!.body)
        // 255 acks.
        wire = Lludp.packet(
            2, Lludp.MSG_CHAT_FROM_VIEWER, body,
            reliable = true, acks = (0 until 255).toList(),
        )
        assertEquals(255, wire[wire.size - 1].toInt() and 0xFF)
        assertArrayEquals(body, Lludp.parseInbound(wire)!!.body)
        // Ack count 0 with flag set: trailer is just the count.
        wire = Lludp.packet(3, Lludp.MSG_CHAT_FROM_VIEWER, body, reliable = true)
        wire[0] = (wire[0].toInt() or Lludp.FLAG_ACK).toByte()
        wire += byteArrayOf(0)
        assertArrayEquals(body, Lludp.parseInbound(wire)!!.body)
        // Impossible ack count rejected.
        wire = Lludp.packet(
            4, Lludp.MSG_CHAT_FROM_VIEWER, body,
            reliable = true, acks = listOf(5),
        )
        wire[wire.size - 1] = 200.toByte()
        assertNull(Lludp.parseInbound(wire))
        // Truncated and empty packets rejected, never crash.
        assertNull(Lludp.parseInbound(ByteArray(0)))
        assertNull(Lludp.parseInbound(byteArrayOf(0x40, 0, 0)))
        assertNull(Lludp.parseInbound(ByteArray(6)))
    }

    @Test
    fun zerocodeRoundtripAndTruncation() {
        val data = byteArrayOf(1, 0, 0, 0, 2, 0, 3)
        val encoded = Lludp.KotlinZerocode.encode(data)
        assertArrayEquals(data, Lludp.KotlinZerocode.decode(encoded))
        assertNull(Lludp.KotlinZerocode.decode(byteArrayOf(1, 0)))
        assertNull(Lludp.KotlinZerocode.decode(byteArrayOf(0, 0)))
        // Run longer than 255 splits into multiple runs.
        val zeros = ByteArray(600)
        assertArrayEquals(
            zeros,
            Lludp.KotlinZerocode.decode(Lludp.KotlinZerocode.encode(zeros)),
        )
    }

    @Test
    fun useCircuitCodeBodyShape() {
        val body = Lludp.useCircuitCodeBody(ids())
        assertEquals(4 + 16 + 16, body.size)
        // Circuit code little-endian first.
        assertEquals(42, body[0].toInt() and 0xFF)
        assertEquals(ids().sessionId, Lludp.uuidString(body, 4))
        assertEquals(ids().agentId, Lludp.uuidString(body, 20))
        val wire = Lludp.packet(1, Lludp.MSG_USE_CIRCUIT_CODE, body)
        val parsed = Lludp.parseInbound(wire)!!
        assertEquals(Lludp.MSG_USE_CIRCUIT_CODE, parsed.messageId)
        assertArrayEquals(body, parsed.body)
    }

    @Test
    fun chatFromViewerBodyShape() {
        val body = Lludp.chatBody(ids(), "hello")
        assertEquals(ids().agentId, Lludp.uuidString(body, 0))
        assertEquals(ids().sessionId, Lludp.uuidString(body, 16))
        val textLen = (body[32].toInt() and 0xFF) or ((body[33].toInt() and 0xFF) shl 8)
        // Message is null-terminated, terminator counted.
        assertEquals(6, textLen)
        assertEquals("hello", String(body, 34, 5, Charsets.UTF_8))
        assertEquals(0, body[39].toInt())
        assertEquals(1, body[40].toInt() and 0xFF) // chat type Say
        // Channel 0, little-endian.
        assertArrayEquals(byteArrayOf(0, 0, 0, 0), body.copyOfRange(41, 45))
    }

    @Test
    fun chatDecodeStrict() {
        fun chatFixture(name: String, text: String): ByteArray {
            val nameBytes = name.toByteArray(Charsets.UTF_8)
            var body = byteArrayOf(nameBytes.size.toByte()) + nameBytes
            body += ByteArray(32) // source + owner
            body += byteArrayOf(1, 1, 1) // source, type, audible
            body += ByteArray(12) // position
            val textBytes = text.toByteArray(Charsets.UTF_8)
            body += byteArrayOf(
                (textBytes.size and 0xFF).toByte(),
                ((textBytes.size shr 8) and 0xFF).toByte(),
            ) + textBytes
            return body
        }
        val chat = Lludp.decodeChat(chatFixture("Test Resident", "hello"))
        assertNotNull(chat)
        assertEquals("Test Resident", chat!!.fromName)
        assertEquals("hello", chat.text)
        assertEquals(1, chat.sourceType)
        // Control character in the name: rejected.
        val bad = chatFixture("Test Resident", "hello")
        bad[1] = 0x01
        assertNull(Lludp.decodeChat(bad))
        // Truncated: rejected.
        assertNull(Lludp.decodeChat(chatFixture("Test Resident", "hello").copyOf(10)))
        assertNull(Lludp.decodeChat(ByteArray(0)))
    }

    @Test
    fun imRoundtripShape() {
        val body = Lludp.imBody(ids(), ids().agentId, "hey", Lludp.DIALOG_IM, ByteArray(16) { 7 }, 123)
        val im = Lludp.decodeIm(body)
        assertNotNull(im)
        assertEquals("hey", im!!.text)
        assertEquals("Test Resident", im.fromName)
        assertEquals(ids().agentId, im.toId)
        assertEquals(Lludp.DIALOG_IM, im.dialog)
        assertNull(Lludp.decodeIm(ByteArray(10)))
    }

    @Test
    fun uuidNameReplyDecode() {
        val uuid = "11111111-2222-3333-4444-555555555555"
        var body = byteArrayOf(1) + Lludp.uuidBytes(uuid)
        body += byteArrayOf(3) + "Ann".toByteArray(Charsets.UTF_8)
        body += byteArrayOf(3) + "Ant".toByteArray(Charsets.UTF_8)
        val names = Lludp.decodeUuidNameReply(body)
        assertEquals(listOf(uuid to "Ann Ant"), names)
        // Truncated reply yields what it can, never crashes.
        assertTrue(Lludp.decodeUuidNameReply(body.copyOf(5)).isEmpty())
        assertTrue(Lludp.decodeUuidNameReply(ByteArray(0)).isEmpty())
    }

    @Test
    fun presenceDecode() {
        val uuid = "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee"
        val body = byteArrayOf(1) + Lludp.uuidBytes(uuid)
        assertEquals(listOf(uuid), Lludp.decodePresence(body))
        assertTrue(Lludp.decodePresence(byteArrayOf(3, 1, 2)).isEmpty())
    }

    @Test
    fun pingReplyAndHighFrequency() {
        val wire = Lludp.packet(
            sequence = 3,
            messageId = Lludp.MSG_COMPLETE_PING_CHECK,
            body = Lludp.pingReplyBody(77),
            reliable = false,
            frequency = Lludp.Frequency.HIGH,
        )
        val parsed = Lludp.parseInbound(wire)!!
        assertEquals(Lludp.Frequency.HIGH, parsed.frequency)
        assertEquals(Lludp.MSG_COMPLETE_PING_CHECK, parsed.messageId)
        assertEquals(77, parsed.body[0].toInt() and 0xFF)
    }

    @Test
    fun uuidRoundtrip() {
        val text = "11111111-2222-3333-4444-555555555555"
        assertEquals(text, Lludp.uuidString(Lludp.uuidBytes(text)))
        assertTrue(Lludp.isUuid(text))
        assertTrue(!Lludp.isUuid("nope"))
    }
}
