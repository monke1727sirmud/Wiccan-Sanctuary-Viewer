package com.wiccansanctuary.viewer

import com.wiccansanctuary.viewer.core.AvatarSearch
import com.wiccansanctuary.viewer.core.AvatarSearchState
import com.wiccansanctuary.viewer.core.FriendStore
import com.wiccansanctuary.viewer.core.Lludp
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 0.2.3 Add-friend-by-name tests. Protocol numbers and block
 * layouts verified against the LLUDP message template:
 * AvatarPickerRequest Low 26, AvatarPickerReply Low 28,
 * ImprovedInstantMessage Low 254 (it was 7 before 0.2.3 --
 * Low 7 is SubscribeLoad, so IMs and friendship dialogs were
 * being ignored by the sim), friendship dialog types
 * offered 38 / accepted 39 / declined 40.
 */
class AddFriendTest {
    private val selfId = "11111111-2222-3333-4444-555555555555"
    private val sessionId = "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee"
    private val queryId = "12345678-9abc-def0-1234-56789abcdef0"
    private val otherId = "22222222-3333-4444-5555-666666666666"
    private val thirdId = "33333333-4444-5555-6666-777777777777"

    private fun ids() = Lludp.SessionIds(
        agentId = selfId,
        sessionId = sessionId,
        circuitCode = 42,
        avatarName = "Test Resident",
    )

    private fun var1(text: String, nullTerminated: Boolean = true): ByteArray {
        val bytes = text.toByteArray(Charsets.UTF_8) +
            if (nullTerminated) byteArrayOf(0) else ByteArray(0)
        return byteArrayOf(bytes.size.toByte()) + bytes
    }

    /** AvatarPickerReply body as the sim writes it. */
    private fun pickerReplyBody(
        entries: List<Triple<String, String, String>>,
        replyQueryId: String = queryId,
        nullTerminated: Boolean = true,
    ): ByteArray {
        var body = Lludp.uuidBytes(selfId) + Lludp.uuidBytes(replyQueryId)
        body += byteArrayOf(entries.size.toByte())
        for ((uuid, first, last) in entries) {
            body += Lludp.uuidBytes(uuid)
            body += var1(first, nullTerminated)
            body += var1(last, nullTerminated)
        }
        return body
    }

    @Test
    fun templateMessageNumbers() {
        assertEquals(26, Lludp.MSG_AVATAR_PICKER_REQUEST)
        assertEquals(28, Lludp.MSG_AVATAR_PICKER_REPLY)
        assertEquals(254, Lludp.MSG_IMPROVED_IM)
        assertEquals(38, Lludp.DIALOG_FRIEND_OFFER)
        assertEquals(39, Lludp.DIALOG_FRIEND_ACCEPT)
        assertEquals(40, Lludp.DIALOG_FRIEND_DECLINE)
    }

    @Test
    fun avatarPickerRequestExactShape() {
        val body = Lludp.avatarPickerRequestBody(ids(), queryId, "  Ann  ")
        val expected = Lludp.uuidBytes(selfId) +
            Lludp.uuidBytes(sessionId) +
            Lludp.uuidBytes(queryId) +
            var1("Ann")
        assertArrayEquals(expected, body)
        // On the wire it is a Low message: FFFF 001A.
        val wire = Lludp.packet(
            sequence = 9,
            messageId = Lludp.MSG_AVATAR_PICKER_REQUEST,
            body = body,
        )
        assertEquals(0xFF, wire[6].toInt() and 0xFF)
        assertEquals(0xFF, wire[7].toInt() and 0xFF)
        assertEquals(0, wire[8].toInt() and 0xFF)
        assertEquals(26, wire[9].toInt() and 0xFF)
        val parsed = Lludp.parseInbound(wire)!!
        assertEquals(Lludp.Frequency.LOW, parsed.frequency)
        assertEquals(26, parsed.messageId)
        assertArrayEquals(body, parsed.body)
    }

    @Test
    fun avatarPickerReplyMultipleNullTerminated() {
        val body = pickerReplyBody(
            listOf(
                Triple(otherId, "Ann", "Ant"),
                Triple(thirdId, "Bob", "Bee"),
            ),
        )
        val reply = Lludp.decodeAvatarPickerReply(body)
        assertNotNull(reply)
        assertEquals(selfId, reply!!.agentId)
        assertEquals(queryId, reply.queryId)
        assertEquals(2, reply.results.size)
        assertEquals(otherId, reply.results[0].uuid)
        assertEquals("Ann Ant", reply.results[0].name)
        assertEquals("Bob Bee", reply.results[1].name)
        // No terminator variant also parses.
        val plain = Lludp.decodeAvatarPickerReply(
            pickerReplyBody(
                listOf(Triple(otherId, "Ann", "Ant")),
                nullTerminated = false,
            ),
        )
        assertEquals("Ann Ant", plain!!.results[0].name)
        // Empty last name (single-name avatars) is fine.
        val single = Lludp.decodeAvatarPickerReply(
            pickerReplyBody(listOf(Triple(otherId, "Ann", ""))),
        )
        assertEquals("Ann", single!!.results[0].name)
    }

    @Test
    fun avatarPickerReplyEmptyAndMalformed() {
        val empty = Lludp.decodeAvatarPickerReply(pickerReplyBody(emptyList()))
        assertNotNull(empty)
        assertTrue(empty!!.results.isEmpty())
        // Truncated header, truncated entry, count lying about
        // entries, empty first name, garbage: all dropped.
        val good = pickerReplyBody(listOf(Triple(otherId, "Ann", "Ant")))
        assertNull(Lludp.decodeAvatarPickerReply(good.copyOf(20)))
        assertNull(Lludp.decodeAvatarPickerReply(good.copyOf(good.size - 2)))
        val lying = good.copyOf()
        lying[32] = 5
        assertNull(Lludp.decodeAvatarPickerReply(lying))
        assertNull(
            Lludp.decodeAvatarPickerReply(
                pickerReplyBody(listOf(Triple(otherId, "", "Ant"))),
            ),
        )
        assertNull(Lludp.decodeAvatarPickerReply(ByteArray(0)))
        assertNull(Lludp.decodeAvatarPickerReply(ByteArray(64) { 0x7F }))
        // Invalid UTF-8 in a name drops the reply, never crashes.
        val badUtf8 = pickerReplyBody(listOf(Triple(otherId, "Ann", "Ant")))
        badUtf8[33 + 16 + 1] = 0xFF.toByte()
        assertNull(Lludp.decodeAvatarPickerReply(badUtf8))
    }

    @Test
    fun hypergridNamesStrippedForDisplay() {
        val reply = Lludp.decodeAvatarPickerReply(
            pickerReplyBody(
                listOf(Triple(otherId, "Ann@some-grid.example:8002", "Ant")),
            ),
        )!!
        val marked = AvatarSearch.markResults(
            reply.results, selfId, FriendStore(),
        )
        assertEquals("Ann", marked[0].shownName)
        assertFalse(marked[0].displayLine().contains("@"))
        assertFalse(marked[0].displayLine().contains("example"))
        // Internal identity is unchanged.
        assertEquals(otherId, marked[0].uuid)
        assertTrue(marked[0].canAdd)
    }

    @Test
    fun searchValidation() {
        assertEquals(
            "Log in first",
            AvatarSearch.searchProblem("Ann", loggedIn = false),
        )
        assertEquals(
            "Log in first",
            AvatarSearch.searchProblem("", loggedIn = false),
        )
        assertNotNull(AvatarSearch.searchProblem("", loggedIn = true))
        assertNotNull(AvatarSearch.searchProblem("  ", loggedIn = true))
        assertNotNull(AvatarSearch.searchProblem("An", loggedIn = true))
        assertNull(AvatarSearch.searchProblem("Ann", loggedIn = true))
        assertNull(AvatarSearch.searchProblem("  Ann Ant  ", loggedIn = true))
    }

    @Test
    fun markingSelfFriendPendingAndCanAdd() {
        val store = FriendStore()
        store.addBuddy(otherId, "Ann Ant", online = false)
        val waitingId = "44444444-5555-6666-7777-888888888888"
        val sentId = "55555555-6666-7777-8888-999999999999"
        store.handleDialog(Lludp.DIALOG_FRIEND_OFFER, waitingId, "Walt Wait")
        store.addPendingOutgoing(sentId, "Sue Sent")
        val results = listOf(
            Lludp.PickerResult(selfId, "Test Resident"),
            Lludp.PickerResult(otherId, "Ann Ant"),
            Lludp.PickerResult(waitingId, "Walt Wait"),
            Lludp.PickerResult(sentId, "Sue Sent"),
            Lludp.PickerResult(thirdId, "Bob Bee"),
            // Duplicate UUID collapses to one row.
            Lludp.PickerResult(thirdId, "Bob Bee"),
        )
        val marked = AvatarSearch.markResults(results, selfId, store)
        assertEquals(5, marked.size)
        assertEquals(
            AvatarSearch.Relation.SELF, marked[0].relation,
        )
        assertEquals("Test Resident — that's you", marked[0].displayLine())
        assertEquals(
            AvatarSearch.Relation.ALREADY_FRIEND, marked[1].relation,
        )
        assertEquals(
            "Ann Ant — already your friend", marked[1].displayLine(),
        )
        assertEquals(
            AvatarSearch.Relation.OFFER_WAITING, marked[2].relation,
        )
        assertEquals(
            AvatarSearch.Relation.REQUEST_SENT, marked[3].relation,
        )
        assertEquals(AvatarSearch.Relation.CAN_ADD, marked[4].relation)
        assertTrue(marked[4].canAdd)
        assertEquals("Bob Bee", marked[4].displayLine())
        assertNull(marked[4].cannotAddReason())
        assertNotNull(marked[0].cannotAddReason())
        assertNotNull(marked[1].cannotAddReason())
        // No UUID ever appears in a display line.
        assertTrue(marked.none { it.displayLine().contains(it.uuid) })
        assertEquals("No one found with that name.", AvatarSearch.resultsHeader(0))
        assertEquals("1 person found:", AvatarSearch.resultsHeader(1))
        assertEquals("5 people found:", AvatarSearch.resultsHeader(5))
    }

    @Test
    fun staleReplyAndTimeoutIgnored() {
        val state = AvatarSearchState()
        assertFalse(state.searching)
        assertFalse(state.onReply(queryId))
        state.begin(queryId)
        assertTrue(state.searching)
        // A reply for a different (stale) query is ignored and
        // the search stays pending.
        assertFalse(state.onReply(otherId))
        assertTrue(state.searching)
        // Timeout for a stale query does not cancel this one.
        assertFalse(state.onTimeout(otherId))
        assertTrue(state.searching)
        // Matching reply completes the search exactly once.
        assertTrue(state.onReply(queryId.uppercase()))
        assertFalse(state.searching)
        assertFalse(state.onReply(queryId))
        // Timeout path.
        state.begin(queryId)
        assertTrue(state.onTimeout(queryId))
        assertFalse(state.searching)
        // A reply arriving after the timeout is stale.
        assertFalse(state.onReply(queryId))
        // Clear (logout) drops the pending search.
        state.begin(queryId)
        state.clear()
        assertFalse(state.onReply(queryId))
        assertFalse(state.onTimeout(queryId))
    }

    @Test
    fun friendshipOfferPacketShape() {
        val imId = ByteArray(16) { 7 }
        val body = Lludp.imBody(
            ids(), otherId, Lludp.FRIEND_OFFER_MESSAGE,
            Lludp.DIALOG_FRIEND_OFFER, imId, 123,
        )
        val im = Lludp.decodeIm(body)
        assertNotNull(im)
        assertEquals(Lludp.DIALOG_FRIEND_OFFER, im!!.dialog)
        assertEquals(otherId, im.toId)
        assertEquals(selfId, im.fromId)
        assertEquals("Test Resident", im.fromName)
        assertEquals(Lludp.FRIEND_OFFER_MESSAGE, im.text)
        assertArrayEquals(imId, im.imId)
        // Template trailer: EstateID U32 zero, MetaData count 0.
        assertArrayEquals(
            byteArrayOf(0, 0, 0, 0, 0),
            body.copyOfRange(body.size - 5, body.size),
        )
        // Binary bucket is empty: the two bytes before the
        // trailer are the Variable 2 length 0,0.
        assertEquals(0, body[body.size - 7].toInt())
        assertEquals(0, body[body.size - 6].toInt())
        // On the wire ImprovedInstantMessage is Low 254.
        val wire = Lludp.packet(
            sequence = 11,
            messageId = Lludp.MSG_IMPROVED_IM,
            body = body,
        )
        assertEquals(0xFF, wire[6].toInt() and 0xFF)
        assertEquals(0xFF, wire[7].toInt() and 0xFF)
        assertEquals(0, wire[8].toInt() and 0xFF)
        assertEquals(254, wire[9].toInt() and 0xFF)
        val parsed = Lludp.parseInbound(wire)!!
        assertEquals(254, parsed.messageId)
        assertArrayEquals(body, parsed.body)
    }

    @Test
    fun incomingOfferAcceptDeclineHandling() {
        val store = FriendStore()
        // Offer arrives from someone not yet a friend: surfaces
        // plainly and is pending for Accept/Decline.
        val offer = store.handleDialog(
            Lludp.DIALOG_FRIEND_OFFER, otherId, "Ann Ant",
        )
        assertEquals(
            "Friendship offer from Ann Ant. " +
                "Use Accept on the Friends tab.",
            offer,
        )
        assertTrue(store.friend(otherId)!!.pendingIncoming)
        assertTrue(
            store.listLines().any { it.contains("Ann Ant") },
        )
        // Accepting (our button) clears pending; they stay listed.
        store.clearPendingIncoming(otherId)
        assertFalse(store.friend(otherId)!!.pendingIncoming)
        assertNotNull(store.friend(otherId))

        // We send an offer: pending outgoing shows in the list.
        store.addPendingOutgoing(thirdId, "Bob Bee")
        assertTrue(store.friend(thirdId)!!.pendingOutgoing)
        assertTrue(
            store.listLines().any {
                it.contains("Bob Bee") && it.contains("offer pending")
            },
        )
        // They accept: pending clears, friend remains.
        val accepted = store.handleDialog(
            Lludp.DIALOG_FRIEND_ACCEPT, thirdId, "Bob Bee",
        )
        assertEquals("Bob Bee accepted your friendship offer.", accepted)
        assertFalse(store.friend(thirdId)!!.pendingOutgoing)
        assertNotNull(store.friend(thirdId))

        // They decline a pending request: entry is removed.
        val fourthId = "66666666-7777-8888-9999-aaaaaaaaaaaa"
        store.addPendingOutgoing(fourthId, "Dee Decline")
        val declined = store.handleDialog(
            Lludp.DIALOG_FRIEND_DECLINE, fourthId, "Dee Decline",
        )
        assertEquals("Dee Decline declined your friendship offer.", declined)
        assertNull(store.friend(fourthId))

        // Accept from someone never in the store still adds them.
        val fifthId = "77777777-8888-9999-aaaa-bbbbbbbbbbbb"
        store.handleDialog(Lludp.DIALOG_FRIEND_ACCEPT, fifthId, "Eve Extra")
        assertNotNull(store.friend(fifthId))
        assertEquals("Eve Extra", store.friend(fifthId)!!.shownName())
    }
}
