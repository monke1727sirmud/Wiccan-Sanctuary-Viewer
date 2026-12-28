package com.wiccansanctuary.viewer

import com.wiccansanctuary.viewer.core.AvatarSearch
import com.wiccansanctuary.viewer.core.AvatarSearchState
import com.wiccansanctuary.viewer.core.Caps
import com.wiccansanctuary.viewer.core.FriendStore
import com.wiccansanctuary.viewer.core.Lludp
import com.wiccansanctuary.viewer.net.GridClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 0.2.4 search-fix tests. Live failure in 0.2.3: a partial
 * name searched over the UDP AvatarPickerRequest got only
 * silence ("No answer from the grid") on Elysium Isles.
 * OpenSim's definite-answer route is the AvatarPickerSearch
 * capability (GET names/page_size/page, LLSD "agents" array,
 * empty array when nobody matches), so that is now primary
 * and the UDP picker is the fallback. These tests pin the
 * capability URL, reply parsing (empty vs malformed), the
 * seed->cap->GET flow, and the self-explaining UI logic.
 */
class SearchFixTest {
    private val otherId = "22222222-3333-4444-5555-666666666666"
    private val thirdId = "33333333-4444-5555-6666-777777777777"

    private fun pickerReply(agentsInner: String): ByteArray =
        ("<llsd><map><key>agents</key><array>" + agentsInner +
            "</array></map></llsd>").toByteArray(Charsets.UTF_8)

    private fun agentMap(
        id: String,
        first: String,
        last: String,
    ): String =
        "<map><key>id</key><uuid>$id</uuid>" +
            "<key>legacy_first_name</key><string>$first</string>" +
            "<key>legacy_last_name</key><string>$last</string>" +
            "<key>display_name</key><string>$first $last</string>" +
            "<key>username</key><string>user.name</string>" +
            "<key>is_display_name_default</key><boolean>1</boolean></map>"

    @Test
    fun capabilityUrlCarriesEncodedNameQuery() {
        assertEquals(
            "https://grid.example/CAPS/abc/?names=Tomi" +
                "&page_size=100&page=1",
            Caps.avatarPickerSearchUrl(
                "https://grid.example/CAPS/abc/",
                "Tomi",
            ),
        )
        // Spaces and specials are encoded, never raw.
        val url = Caps.avatarPickerSearchUrl(
            "https://grid.example/CAPS/abc/?x=1",
            "Ann & Bob",
        )
        assertTrue(url.contains("&names=Ann+%26+Bob&"))
        assertFalse(url.contains("Ann & Bob"))
    }

    @Test
    fun capabilityReplyParsesNamesOnly() {
        val results = Caps.parseAvatarPickerSearch(
            pickerReply(
                agentMap(otherId, "Timmy", "Bottoms") +
                    agentMap(thirdId, "Tomas", "Reed"),
            ),
        )
        assertNotNull(results)
        assertEquals(2, results!!.size)
        assertEquals(otherId, results[0].uuid)
        assertEquals("Timmy Bottoms", results[0].name)
        assertEquals("Tomas Reed", results[1].name)
    }

    @Test
    fun emptyCapabilityReplyIsAnAnswerNotATimeout() {
        // The grid answered, nobody matched: empty list, and
        // the wording is "No one found", never "No answer".
        val results = Caps.parseAvatarPickerSearch(pickerReply(""))
        assertNotNull(results)
        assertEquals(0, results!!.size)
        assertEquals(
            "No one found with that name.",
            AvatarSearch.resultsHeader(0),
        )
        assertEquals(
            "No answer from the grid — try again.",
            AvatarSearch.NO_ANSWER_MESSAGE,
        )
    }

    @Test
    fun malformedCapabilityReplyFallsBack() {
        // No agents array / not LLSD at all: null, so the
        // caller falls back to the UDP picker.
        assertNull(
            Caps.parseAvatarPickerSearch(
                ("<llsd><map><key>error</key><string>no</string>" +
                    "</map></llsd>").toByteArray(Charsets.UTF_8),
            ),
        )
        assertNull(Caps.parseAvatarPickerSearch(ByteArray(0)))
        assertNull(
            Caps.parseAvatarPickerSearch(
                "not xml".toByteArray(Charsets.UTF_8),
            ),
        )
        assertNull(
            Caps.parseAvatarPickerSearch(
                "<llsd><map><key>agents</key>".toByteArray(
                    Charsets.UTF_8,
                ),
            ),
        )
    }

    @Test
    fun capabilityEntriesWithoutValidIdOrNameAreSkipped() {
        val results = Caps.parseAvatarPickerSearch(
            pickerReply(
                agentMap("not-a-uuid", "Bad", "Entry") +
                    "<map><key>id</key><uuid>$otherId</uuid></map>" +
                    agentMap(thirdId, "Good", "Person"),
            ),
        )
        assertNotNull(results)
        assertEquals(1, results!!.size)
        assertEquals("Good Person", results[0].name)
    }

    @Test
    fun seedThenCapabilityFlowReturnsResults() {
        var postedBody = ""
        var fetchedUrl = ""
        val results = GridClient.searchAvatarsViaCaps(
            seedCapability = "https://grid.example/CAPS/seed",
            query = "Tomi",
            poster = { _, body ->
                postedBody = String(body, Charsets.UTF_8)
                ("<llsd><map><key>AvatarPickerSearch</key>" +
                    "<uri>https://grid.example/CAPS/pick/</uri>" +
                    "</map></llsd>").toByteArray(Charsets.UTF_8)
            },
            getter = { url ->
                fetchedUrl = url
                pickerReply(agentMap(otherId, "Timmy", "Bottoms"))
            },
        )
        assertTrue(postedBody.contains("AvatarPickerSearch"))
        assertTrue(fetchedUrl.contains("names=Tomi"))
        assertNotNull(results)
        assertEquals(1, results!!.size)
        assertEquals("Timmy Bottoms", results[0].name)
    }

    @Test
    fun capabilityNotOfferedOrFailingReturnsNull() {
        // Seed reply without the capability: fall back.
        assertNull(
            GridClient.searchAvatarsViaCaps(
                seedCapability = "https://grid.example/CAPS/seed",
                query = "Tomi",
                poster = { _, _ ->
                    "<llsd><map></map></llsd>".toByteArray(
                        Charsets.UTF_8,
                    )
                },
                getter = { null },
            ),
        )
        // Transport failure: fall back, never throw.
        assertNull(
            GridClient.searchAvatarsViaCaps(
                seedCapability = "https://grid.example/CAPS/seed",
                query = "Tomi",
                poster = { _, _ -> null },
                getter = { null },
            ),
        )
        // No seed capability at all: fall back immediately.
        assertNull(
            GridClient.searchAvatarsViaCaps(
                seedCapability = "",
                query = "Tomi",
                poster = { _, _ -> ByteArray(0) },
                getter = { ByteArray(0) },
            ),
        )
    }

    @Test
    fun udpReplyAcceptedByQueryIdRegardlessOfAgentEcho() {
        // The reply decoder keeps the echoed AgentID, but the
        // search matches on QueryID: a zero/different AgentID
        // echo must not eat a real answer.
        val queryId = "12345678-9abc-def0-1234-56789abcdef0"
        var body = ByteArray(16) + Lludp.uuidBytes(queryId)
        body += byteArrayOf(1)
        body += Lludp.uuidBytes(otherId)
        body += byteArrayOf(6) + "Timmy".toByteArray() + byteArrayOf(0)
        body += byteArrayOf(8) + "Bottoms".toByteArray() + byteArrayOf(0)
        val reply = Lludp.decodeAvatarPickerReply(body)
        assertNotNull(reply)
        assertEquals(queryId, reply!!.queryId)
        assertEquals(1, reply.results.size)
        val state = AvatarSearchState()
        state.begin(queryId)
        assertTrue(state.isPending(queryId))
        assertTrue(state.onReply(reply.queryId))
        assertFalse(state.searching)
    }

    @Test
    fun stepsAndSendButtonLogicArePlain() {
        assertTrue(AvatarSearch.STEPS.contains("1. Type part of"))
        assertTrue(AvatarSearch.STEPS.contains("2. Tap Search"))
        assertTrue(AvatarSearch.STEPS.contains("3. Tap their name"))
        assertTrue(
            AvatarSearch.STEPS.contains("4. Tap Send friend request"),
        )
        assertEquals("Searching…", AvatarSearch.SEARCHING_MESSAGE)
        // Send disabled with nothing selected.
        assertFalse(AvatarSearch.sendEnabled(null))
        val store = FriendStore()
        val marked = AvatarSearch.markResults(
            listOf(Lludp.PickerResult(otherId, "Timmy Bottoms")),
            selfUuid = thirdId,
            friends = store,
        )
        assertEquals(1, marked.size)
        assertTrue(AvatarSearch.sendEnabled(marked[0]))
        assertEquals("Timmy Bottoms", marked[0].displayLine(false))
        assertEquals(
            "Selected: Timmy Bottoms",
            marked[0].displayLine(true),
        )
        // Already a friend: send stays disabled.
        store.addBuddy(otherId, "Timmy Bottoms", online = false)
        val friendMarked = AvatarSearch.markResults(
            listOf(Lludp.PickerResult(otherId, "Timmy Bottoms")),
            selfUuid = thirdId,
            friends = store,
        )
        assertFalse(AvatarSearch.sendEnabled(friendMarked[0]))
    }
}
