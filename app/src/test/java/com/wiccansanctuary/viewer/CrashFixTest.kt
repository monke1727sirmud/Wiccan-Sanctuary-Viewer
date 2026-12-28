package com.wiccansanctuary.viewer

import com.wiccansanctuary.viewer.core.FriendStore
import com.wiccansanctuary.viewer.core.Lludp
import com.wiccansanctuary.viewer.core.Login
import com.wiccansanctuary.viewer.core.XmlTree
import com.wiccansanctuary.viewer.net.Circuit
import com.wiccansanctuary.viewer.net.GridClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/**
 * Regression tests for the 0.2.0 login crash ("Wiccan Sanctuary
 * keeps stopping" on the Galaxy): main-thread socket sends,
 * uncaught exceptions in background work, and real-shaped or
 * malformed grid replies must never crash the app.
 */
class CrashFixTest {
    private fun member(name: String, valueXml: String): String =
        "<member><name>$name</name><value>$valueXml</value></member>"

    private fun response(members: String): ByteArray =
        ("<?xml version=\"1.0\"?><methodResponse><params><param><value>" +
            "<struct>$members</struct></value></param></params></methodResponse>")
            .toByteArray(Charsets.UTF_8)

    @Test
    fun realShapedLoginResponseWithStringNumbersAndNestedExtras() {
        // Real OpenSim replies carry large nested extras
        // (inventory skeleton, gestures, login flags) and have
        // been seen with circuit_code/sim_port as strings.
        val buddy = "<array><data>" +
            "<value><struct>" +
            member("buddy_id", "<string>11111111-2222-3333-4444-555555555555</string>") +
            member("buddy_name", "<string>Ann Ant</string>") +
            member("online", "<boolean>1</boolean>") +
            member("rights_given", "<int>1</int>") +
            "</struct></value>" +
            // Duplicate buddy entry: must not duplicate the row.
            "<value><struct>" +
            member("buddy_id", "<string>11111111-2222-3333-4444-555555555555</string>") +
            "</struct></value>" +
            // Invalid buddy id: skipped, never shown.
            "<value><struct>" +
            member("buddy_id", "<string>not-a-uuid</string>") +
            "</struct></value>" +
            "</data></array>"
        val inventory = "<array><data><value><struct>" +
            member("folder_id", "<string>aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee</string>") +
            member("name", "<string>My Inventory</string>") +
            member("type_default", "<int>8</int>") +
            "</struct></value></data></array>"
        val data = response(
            member("login", "<string>true</string>") +
                member("agent_id", "<string>12345678-1234-1234-1234-123456789ABC</string>") +
                member("session_id", "<string>87654321-4321-4321-4321-CBA987654321</string>") +
                member("sim_ip", "<string>192.0.2.10</string>") +
                member("sim_port", "<string>9000</string>") +
                member("circuit_code", "<string>424242</string>") +
                member("seed_capability", "<string>http://example.invalid/caps</string>") +
                member("first_name", "<string>Ada</string>") +
                member("last_name", "<string>Resident</string>") +
                member("inventory-skeleton", inventory) +
                member("login-flags", "<array><data><value><struct>" +
                    member("ever_logged_in", "<string>Y</string>") +
                    "</struct></value></data></array>") +
                member("buddy-list", buddy),
        )
        val result = Login.parseLoginResponse(data, "Ada", "Resident")
        assertTrue(result is Login.Result.Success)
        val session = (result as Login.Result.Success).session
        assertEquals(9000, session.simPort)
        assertEquals(424242, session.circuitCode)
        assertEquals(2, session.buddyList.size)

        // Feeding the buddy list into the store de-duplicates.
        val store = FriendStore()
        for (entry in session.buddyList) {
            store.addBuddy(entry.uuid, entry.name, entry.online)
        }
        assertEquals(1, store.size)
        assertEquals(store.snapshot().size, store.listLines().size)
        assertEquals("1 friends, 1 online", store.headerText())
    }

    @Test
    fun malformedLoginResponsesArePlainFailuresNeverThrows() {
        val cases = listOf(
            ByteArray(0),
            "garbage".toByteArray(Charsets.UTF_8),
            "<methodResponse><params><param><value><struct>".toByteArray(Charsets.UTF_8),
            response(member("login", "<string>true</string>")),
            response(
                member("login", "<string>true</string>") +
                    member("agent_id", "<int>7</int>") +
                    member("session_id", "<array><data/></array>") +
                    member("sim_ip", "<boolean>1</boolean>") +
                    member("sim_port", "<string>not-a-port</string>"),
            ),
            ("<methodResponse><fault><value><struct>" +
                member("faultCode", "<int>4</int>") +
                member("faultString", "<string>nope</string>") +
                "</struct></value></fault></methodResponse>")
                .toByteArray(Charsets.UTF_8),
            // Deeply nested junk must not overflow the stack.
            ("<a>".repeat(5000) + "</a>".repeat(5000))
                .toByteArray(Charsets.UTF_8),
            // Mismatched tags and bad entities.
            "<struct><member></struct> &bogus; &#xZZ;".toByteArray(Charsets.UTF_8),
        )
        for (data in cases) {
            val result = Login.parseLoginResponse(data, "Ada", "Resident")
            assertTrue(result is Login.Result.Failure)
            val message = (result as Login.Result.Failure).message
            assertTrue(message.isNotBlank())
            assertFalse(message.contains("192.0.2"))
        }
        assertNull(XmlTree.parse("<a><b></a>"))
        assertNull(XmlTree.parse(""))
    }

    @Test
    fun zerocodeEdgeCases() {
        val codec = Lludp.KotlinZerocode
        assertTrue(codec.encode(ByteArray(0)).isEmpty())
        assertTrue(codec.decode(ByteArray(0))!!.isEmpty())
        val zeros = ByteArray(600)
        assertTrue(codec.decode(codec.encode(zeros))!!.contentEquals(zeros))
        assertNull(codec.decode(byteArrayOf(1, 0))) // truncated run
        assertNull(codec.decode(byteArrayOf(0, 0))) // zero-length run
        assertNull(codec.decode(byteArrayOf(0))) // lone marker
    }

    @Test
    fun throwingCodecCannotCrashPacketBuildOrParse() {
        val broken = object : Lludp.ZerocodeCodec {
            override fun encode(data: ByteArray): ByteArray =
                throw RuntimeException("native boom")

            override fun decode(data: ByteArray): ByteArray? =
                throw RuntimeException("native boom")
        }
        // Outbound packets are never zerocoded (0.2.2 local-chat
        // fix), so a broken native codec cannot affect sending.
        val packet = Lludp.packet(
            sequence = 1,
            messageId = Lludp.MSG_CHAT_FROM_VIEWER,
            body = ByteArray(32),
        )
        assertTrue(packet.isNotEmpty())
        assertEquals(0, packet[0].toInt() and Lludp.FLAG_ZEROCODE)
        // Decode failure drops the packet, never throws.
        val inbound = byteArrayOf(
            Lludp.FLAG_ZEROCODE.toByte(), 0, 0, 0, 1, 0,
            0xFF.toByte(), 0xFF.toByte(), 0, 80, 1, 2, 3,
        )
        assertNull(Lludp.parseInbound(inbound, broken))
    }

    @Test
    fun circuitSendsBeforeConnectReturnFalseNeverThrow() {
        // The 0.2.0 crash class: UI-thread sends and sends
        // racing logout. Every public send must be safe to
        // call from any thread in any state.
        val session = Login.Session(
            agentId = "12345678-1234-1234-1234-123456789abc",
            sessionId = "87654321-4321-4321-4321-cba987654321",
            simHost = "192.0.2.10",
            simPort = 9000,
            circuitCode = 42,
            seedCapability = "",
            firstName = "Ada",
            lastName = "Resident",
            message = "",
            buddyList = emptyList(),
        )
        val circuit = Circuit(
            session,
            object : Circuit.Listener {
                override fun onChat(message: Lludp.ChatMessage) = Unit
                override fun onIm(message: Lludp.InstantMessage) = Unit
                override fun onNames(names: List<Pair<String, String>>) = Unit
                override fun onPresence(uuid: String, online: Boolean) = Unit
                override fun onAvatarPickerReply(
                    queryId: String,
                    results: List<Lludp.PickerResult>,
                ) = Unit
                override fun onStatus(text: String) = Unit
            },
        )
        assertFalse(circuit.connected)
        assertFalse(circuit.sendChat("hello"))
        assertFalse(circuit.sendIm(session.agentId, "hello"))
        assertFalse(circuit.sendFriendRequest(session.agentId))
        assertNull(circuit.searchAvatars("Ann"))
        assertFalse(circuit.terminateFriendship(session.agentId))
        circuit.requestNames(listOf(session.agentId)) // no throw
        circuit.close()
        circuit.close() // idempotent
        assertFalse(circuit.sendChat("hello"))
    }

    @Test
    fun loginAttemptImmediatePathFailuresArePlainMessages() {
        // The crash was right after confirming the http
        // warning, before any logged-in message: request
        // construction, MD5, HTTP setup and parsing must all
        // be contained.
        val network = GridClient.loginAttempt("Ada", "Resident", "secret") {
            throw IOException("boom")
        }
        assertTrue(network is Login.Result.Failure)
        assertTrue(
            (network as Login.Result.Failure).message
                .contains("Login failed: network error"),
        )
        val runtime = GridClient.loginAttempt("Ada", "Resident", "secret") {
            throw RuntimeException("boom")
        }
        assertTrue(runtime is Login.Result.Failure)
        assertTrue(
            (runtime as Login.Result.Failure).message
                .contains("Login failed: unexpected error"),
        )
        val empty = GridClient.loginAttempt("Ada", "Resident", "secret") { null }
        assertTrue(empty is Login.Result.Failure)
        assertTrue(
            (empty as Login.Result.Failure).message
                .contains("unexpected response"),
        )
        val garbage = GridClient.loginAttempt("Ada", "Resident", "secret") {
            "not xml".toByteArray(Charsets.UTF_8)
        }
        assertTrue(garbage is Login.Result.Failure)
        // The request body carries the MD5 field, never the
        // password itself, even with special characters.
        var captured = ""
        GridClient.loginAttempt("A<da", "Res&ident", "p@ss<word>&\"") { body ->
            captured = String(body, Charsets.UTF_8)
            null
        }
        assertTrue(captured.contains(Login.passwdField("p@ss<word>&\"")))
        assertFalse(captured.contains("p@ss"))
        assertTrue(captured.contains("A&lt;da"))
        assertTrue(captured.contains("Res&amp;ident"))
        // And the constructed request is well-formed XML.
        assertTrue(XmlTree.parse(captured.toByteArray(Charsets.UTF_8)) != null)
    }

    @Test
    fun capsLookupWithGarbageSeedNeverThrows() {
        assertTrue(
            GridClient.resolveNamesViaCaps("not a url", listOf("x")).isEmpty(),
        )
        assertTrue(
            GridClient.resolveNamesViaCaps("ftp://example.invalid/", listOf("x"))
                .isEmpty(),
        )
        assertTrue(GridClient.resolveNamesViaCaps("", listOf("x")).isEmpty())
    }

    @Test
    fun friendsSnapshotRowsAndLinesAlwaysAgree() {
        val store = FriendStore()
        for (i in 0 until 21) {
            val uuid = "%08x-1111-2222-3333-444444444444".format(i)
            store.addBuddy(uuid, uuid, online = i % 7 == 0)
            // Duplicate add must not create a second row.
            store.addBuddy(uuid, uuid, online = false)
        }
        val snapshot = store.snapshot()
        assertEquals(21, snapshot.size)
        assertEquals(snapshot.size, store.listLines().size)
        assertEquals(snapshot.map { it.second }, store.listLines())
        assertTrue(snapshot.none { it.second.contains("444444444444") })
        assertEquals("21 friends, 3 online", store.headerText())
    }
}
