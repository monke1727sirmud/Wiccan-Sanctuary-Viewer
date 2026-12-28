package com.wiccansanctuary.viewer

import com.wiccansanctuary.viewer.core.FriendStore
import com.wiccansanctuary.viewer.core.Lludp
import com.wiccansanctuary.viewer.core.stripGridAddress
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 0.2.2 regression tests. Live fault: Say sent, Local chat
 * stayed "Nothing yet" on the Galaxy. Causes found in code:
 * the sim null-terminates chat name/message (counted in the
 * length) and strict validation rejected the NUL; outbound
 * zerocoding mangled the raw appended-ack trailer at the sim;
 * appended ack numbers were little-endian, not big-endian.
 */
class LocalChatFixTest {
    private fun ids() = Lludp.SessionIds(
        agentId = "11111111-2222-3333-4444-555555555555",
        sessionId = "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee",
        circuitCode = 42,
        avatarName = "Test Resident",
    )

    /** ChatFromSimulator exactly as OpenSim writes it. */
    private fun simChatFixture(
        name: String,
        text: String,
        sourceType: Int = 1,
        chatType: Int = 1,
        audible: Int = 1,
    ): ByteArray {
        // StringToBytes256/1024: terminator included in length.
        val nameBytes = name.toByteArray(Charsets.UTF_8) + byteArrayOf(0)
        var body = byteArrayOf(nameBytes.size.toByte()) + nameBytes
        body += Lludp.uuidBytes(ids().agentId) // SourceID: own avatar
        body += Lludp.uuidBytes(ids().agentId) // OwnerID
        body += byteArrayOf(
            sourceType.toByte(), chatType.toByte(), audible.toByte(),
        )
        body += ByteArray(12) // position
        val textBytes = text.toByteArray(Charsets.UTF_8) + byteArrayOf(0)
        body += byteArrayOf(
            (textBytes.size and 0xFF).toByte(),
            ((textBytes.size shr 8) and 0xFF).toByte(),
        ) + textBytes
        return body
    }

    @Test
    fun ownChatEchoWithNullTerminatorsDecodes() {
        val chat = Lludp.decodeChat(simChatFixture("Test Resident", "hello grid"))
        assertNotNull(chat)
        assertEquals("Test Resident", chat!!.fromName)
        assertEquals("hello grid", chat.text)
        assertEquals(1, chat.sourceType)
        assertEquals(1, chat.chatType)
    }

    @Test
    fun chatEchoWithoutTerminatorsStillDecodes() {
        val nameBytes = "Test Resident".toByteArray(Charsets.UTF_8)
        var body = byteArrayOf(nameBytes.size.toByte()) + nameBytes
        body += ByteArray(32)
        body += byteArrayOf(1, 1, 1)
        body += ByteArray(12)
        val textBytes = "hi".toByteArray(Charsets.UTF_8)
        body += byteArrayOf(2, 0) + textBytes
        val chat = Lludp.decodeChat(body)
        assertNotNull(chat)
        assertEquals("hi", chat!!.text)
    }

    @Test
    fun chatValidationStillRejectsGarbage() {
        // Control character inside the name (not the terminator).
        val bad = simChatFixture("Test Resident", "hello")
        bad[2] = 0x01
        assertNull(Lludp.decodeChat(bad))
        // Name that is only the terminator.
        assertNull(Lludp.decodeChat(simChatFixture("", "hello")))
        // Impossible source/chat/audible values.
        assertNull(Lludp.decodeChat(simChatFixture("A B", "hi", sourceType = 9)))
        assertNull(Lludp.decodeChat(simChatFixture("A B", "hi", chatType = 9)))
        assertNull(Lludp.decodeChat(simChatFixture("A B", "hi", audible = 7)))
    }

    @Test
    fun outboundChatPacketIsNeverZerocodedAndAcksAreBigEndian() {
        val wire = Lludp.packet(
            sequence = 7,
            messageId = Lludp.MSG_CHAT_FROM_VIEWER,
            body = Lludp.chatBody(ids(), "hello"),
            reliable = true,
            acks = listOf(0x01020304, 5),
        )
        // No zerocode flag, ever, even with a zero-heavy body.
        assertEquals(0, wire[0].toInt() and Lludp.FLAG_ZEROCODE)
        assertEquals(
            Lludp.FLAG_RELIABLE or Lludp.FLAG_ACK,
            wire[0].toInt() and (Lludp.FLAG_RELIABLE or Lludp.FLAG_ACK),
        )
        // Trailer: big-endian ack numbers, count byte last.
        assertArrayEquals(
            byteArrayOf(1, 2, 3, 4, 0, 0, 0, 5, 2),
            wire.copyOfRange(wire.size - 9, wire.size),
        )
        // And it round-trips through the inbound parser intact.
        val parsed = Lludp.parseInbound(wire)
        assertNotNull(parsed)
        assertArrayEquals(Lludp.chatBody(ids(), "hello"), parsed!!.body)
    }

    @Test
    fun chatBodyExactShape() {
        val body = Lludp.chatBody(ids(), "hi")
        assertEquals(32 + 2 + 3 + 1 + 4, body.size)
        // Variable-2 length includes the null terminator.
        assertEquals(3, body[32].toInt() and 0xFF)
        assertEquals(0, body[33].toInt() and 0xFF)
        assertEquals("hi", String(body, 34, 2, Charsets.UTF_8))
        assertEquals(0, body[36].toInt())
        assertEquals(1, body[37].toInt() and 0xFF) // Type: normal Say
        assertArrayEquals(byteArrayOf(0, 0, 0, 0), body.copyOfRange(38, 42))
    }

    @Test
    fun hypergridNamesStripGridAddress() {
        assertEquals("Cait.Lynx", stripGridAddress("Cait.Lynx@grid.example:8002"))
        assertEquals("Hastiel.Davencourt", stripGridAddress("Hastiel.Davencourt @grid.example:8002"))
        assertEquals("Ace Wolfe", stripGridAddress("Ace Wolfe"))
        assertEquals("", stripGridAddress("@grid.example:8002"))

        val store = FriendStore()
        store.addBuddy(
            "11111111-2222-3333-4444-555555555555",
            "Cait.Lynx@grid.example:8002",
            online = false,
        )
        store.addBuddy(
            "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee",
            "Ace Wolfe",
            online = false,
        )
        val lines = store.listLines()
        assertEquals(2, lines.size)
        assertTrue(lines.none { it.contains('@') })
        assertTrue(lines.any { it.contains("Cait.Lynx") })
        // Internal identity unchanged.
        assertEquals(
            "Cait.Lynx@grid.example:8002",
            store.friend("11111111-2222-3333-4444-555555555555")!!.name,
        )
        assertFalse(store.headerText().contains('@'))
    }
}
