package com.wiccansanctuary.viewer

import com.wiccansanctuary.viewer.core.Caps
import com.wiccansanctuary.viewer.core.Login
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LoginTest {
    @Test
    fun passwdFieldIsDollarOneDollarMd5() {
        // MD5("password") is a well-known test vector.
        assertEquals(
            "\$1\$5f4dcc3b5aa765d61d8327deb882cf99",
            Login.passwdField("password"),
        )
        assertTrue(Login.passwdField("anything").startsWith("\$1\$"))
        assertEquals(3 + 32, Login.passwdField("anything").length)
    }

    @Test
    fun loginRequestBodyShape() {
        val body = String(
            Login.loginRequestBody("Ada", "Resident", "secret"),
            Charsets.UTF_8,
        )
        assertTrue(body.contains("<methodName>login_to_simulator</methodName>"))
        assertTrue(body.contains("<name>first</name>"))
        assertTrue(body.contains("<string>Ada</string>"))
        assertTrue(body.contains("<name>passwd</name>"))
        assertTrue(body.contains(Login.passwdField("secret")))
        assertFalse(body.contains("secret"))
        assertTrue(body.contains("<string>buddy-list</string>"))
        assertTrue(body.contains("<string>Wiccan Sanctuary</string>"))
        assertTrue(body.contains("<string>0.5.1</string>"))
    }

    private fun member(name: String, valueXml: String): String =
        "<member><name>$name</name><value>$valueXml</value></member>"

    private fun response(members: String): ByteArray =
        ("<?xml version=\"1.0\"?><methodResponse><params><param><value>" +
            "<struct>$members</struct></value></param></params></methodResponse>")
            .toByteArray(Charsets.UTF_8)

    @Test
    fun parseSuccessWithBuddyList() {
        val buddy = "<array><data>" +
            "<value><struct>" +
            member("buddy_id", "<string>11111111-2222-3333-4444-555555555555</string>") +
            member("buddy_name", "<string>Ann Ant</string>") +
            member("online", "<boolean>1</boolean>") +
            "</struct></value>" +
            "<value><struct>" +
            member("buddy_id", "<string>aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee</string>") +
            "</struct></value>" +
            "</data></array>"
        val data = response(
            member("login", "<string>true</string>") +
                member("agent_id", "<string>12345678-1234-1234-1234-123456789abc</string>") +
                member("session_id", "<string>87654321-4321-4321-4321-cba987654321</string>") +
                member("sim_ip", "<string>192.0.2.10</string>") +
                member("sim_port", "<int>9000</int>") +
                member("circuit_code", "<int>424242</int>") +
                member("seed_capability", "<string>http://example.invalid/caps</string>") +
                member("first_name", "<string>Ada</string>") +
                member("last_name", "<string>Resident</string>") +
                member("message", "<string>Welcome</string>") +
                member("buddy-list", buddy),
        )
        val result = Login.parseLoginResponse(data, "Ada", "Resident")
        assertTrue(result is Login.Result.Success)
        val session = (result as Login.Result.Success).session
        assertEquals("Ada Resident", session.avatarName)
        assertEquals(9000, session.simPort)
        assertEquals(424242, session.circuitCode)
        assertEquals(2, session.buddyList.size)
        assertEquals("Ann Ant", session.buddyList[0].name)
        assertTrue(session.buddyList[0].online)
        // Unnamed buddy keeps its UUID internally as placeholder.
        assertEquals(session.buddyList[1].uuid, session.buddyList[1].name)
        assertFalse(session.buddyList[1].online)
    }

    @Test
    fun parseFailureShowsReasonAndMessage() {
        val data = response(
            member("login", "<string>false</string>") +
                member("reason", "<string>presence</string>") +
                member("message", "<string>Already logged in</string>"),
        )
        val result = Login.parseLoginResponse(data, "Ada", "Resident")
        assertTrue(result is Login.Result.Failure)
        val message = (result as Login.Result.Failure).message
        assertTrue(message.contains("presence"))
        assertTrue(message.contains("Already logged in"))
        assertTrue(message.contains("minute or two"))
    }

    @Test
    fun parseKeyFailureHint() {
        val data = response(
            member("login", "<boolean>0</boolean>") +
                member("reason", "<string>key</string>") +
                member("message", "<string>Authentication failed</string>"),
        )
        val result = Login.parseLoginResponse(data, "Ada", "Resident")
        assertTrue(result is Login.Result.Failure)
        assertTrue(
            (result as Login.Result.Failure).message
                .contains("Check your name and password"),
        )
    }

    @Test
    fun parseGarbageIsPlainFailure() {
        val result = Login.parseLoginResponse(
            "not xml at all".toByteArray(Charsets.UTF_8),
            "Ada",
            "Resident",
        )
        assertTrue(result is Login.Result.Failure)
        assertEquals(
            "Unexpected login response.",
            (result as Login.Result.Failure).message,
        )
    }

    @Test
    fun capsParsers() {
        val seedReply = ("<llsd><map><key>GetDisplayNames</key>" +
            "<uri>http://example.invalid/names</uri></map></llsd>")
            .toByteArray(Charsets.UTF_8)
        assertEquals(
            "http://example.invalid/names",
            Caps.parseCapMap(seedReply)["GetDisplayNames"],
        )
        val namesReply = ("<llsd><map><key>agents</key><array><map>" +
            "<key>id</key><uuid>11111111-2222-3333-4444-555555555555</uuid>" +
            "<key>legacy_first_name</key><string>Ann</string>" +
            "<key>legacy_last_name</key><string>Ant</string>" +
            "<key>display_name</key><string>Annie</string>" +
            "</map></array></map></llsd>").toByteArray(Charsets.UTF_8)
        assertEquals(
            "Ann Ant",
            Caps.parseDisplayNames(namesReply)[
                "11111111-2222-3333-4444-555555555555",
            ],
        )
        assertTrue(Caps.parseCapMap("junk".toByteArray(Charsets.UTF_8)).isEmpty())
        assertTrue(Caps.parseDisplayNames(ByteArray(0)).isEmpty())
    }
}
