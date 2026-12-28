package com.wiccansanctuary.viewer

import com.wiccansanctuary.viewer.core.Emoji
import com.wiccansanctuary.viewer.core.FriendStore
import com.wiccansanctuary.viewer.core.Lludp
import com.wiccansanctuary.viewer.core.Login
import com.wiccansanctuary.viewer.core.ViewerState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FriendsEmojiStateTest {
    @Test
    fun namesOnlyOnlineFirst() {
        val store = FriendStore()
        store.addBuddy(
            "11111111-2222-3333-4444-555555555555",
            "11111111-2222-3333-4444-555555555555",
            online = false,
        )
        store.addBuddy("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee", "Zoe Zed", online = true)
        val sorted = store.sorted()
        assertEquals("Zoe Zed", sorted[0].shownName())
        assertEquals("Loading…", sorted[1].shownName())
        assertFalse(sorted[1].displayLine().contains("11111111"))
    }

    @Test
    fun twentyOneFriendsAllListedNumberedLoading() {
        val store = FriendStore()
        for (i in 0 until 21) {
            val uuid = "%08x-1111-2222-3333-444444444444".format(i)
            val name = if (i == 0) "Ace" else uuid
            store.addBuddy(uuid, name, online = false)
        }
        assertEquals(21, store.sorted().size)
        val lines = store.listLines()
        assertEquals(21, lines.size)
        assertTrue(lines[0].contains("Ace"))
        assertTrue(lines[1].contains("Loading… #1"))
        assertTrue(lines[20].contains("Loading… #20"))
        assertTrue(lines.none { it.contains("444444444444") })
        // Header count matches rows.
        assertEquals("21 friends, 0 online", store.headerText())
        assertEquals(lines.size, store.size)
    }

    @Test
    fun onlineFirstThenOfflineAlphabeticalAllListed() {
        val store = FriendStore()
        val entries = listOf(
            Triple("00000000-1111-2222-3333-444444444441", "Charlie", false),
            Triple("00000000-1111-2222-3333-444444444442", "Zoe", true),
            Triple("00000000-1111-2222-3333-444444444443", "bob", false),
            Triple("00000000-1111-2222-3333-444444444444", "Aaron", true),
            Triple("00000000-1111-2222-3333-444444444445", "Alice", false),
        )
        for ((uuid, name, online) in entries) store.addBuddy(uuid, name, online)
        val lines = store.listLines()
        assertEquals(5, lines.size)
        assertTrue(lines[0].startsWith("● Aaron"))
        assertTrue(lines[1].startsWith("● Zoe"))
        assertTrue(lines[2].startsWith("○ Alice"))
        assertTrue(lines[3].startsWith("○ bob"))
        assertTrue(lines[4].startsWith("○ Charlie"))
        assertTrue(lines[0].contains("online"))
        assertTrue(lines[2].contains("offline"))
        assertTrue(lines.none { it.contains("44444444444") })
        assertEquals("5 friends, 2 online", store.headerText())
    }

    @Test
    fun renameOnlyPlaceholderAndPresence() {
        val store = FriendStore()
        val uuid = "11111111-2222-3333-4444-555555555555"
        store.addBuddy(uuid, uuid, online = false)
        assertTrue(store.rename(uuid, "Ann Ant"))
        assertFalse(store.rename(uuid, "Other Name"))
        assertEquals("Ann Ant", store.sorted()[0].shownName())
        assertTrue(store.setPresence(uuid, online = true))
        assertFalse(store.setPresence(uuid, online = true))
        assertEquals(1, store.onlineCount())
    }

    @Test
    fun friendDialogs() {
        val store = FriendStore()
        val uuid = "11111111-2222-3333-4444-555555555555"
        val offer = store.handleDialog(Lludp.DIALOG_FRIEND_OFFER, uuid, "Ann Ant")
        assertTrue(offer!!.contains("Ann Ant"))
        assertTrue(store.friend(uuid)!!.pendingIncoming)
        store.clearPendingIncoming(uuid)
        assertFalse(store.friend(uuid)!!.pendingIncoming)
        assertNull(store.handleDialog(Lludp.DIALOG_IM, uuid, "Ann Ant"))
    }

    @Test
    fun emojiConvertsEmoticonsAndShortcodes() {
        assertEquals("hi 😊 ❤️", Emoji.convert("hi :) :heart:"))
        assertEquals("😊 😆 ❤️", Emoji.convert(":-) XD <3"))
    }

    @Test
    fun emojiUrlsUntouchedUnknownLeftAlone() {
        assertEquals(
            "see http://example.com/a:) and :nope:",
            Emoji.convert("see http://example.com/a:) and :nope:"),
        )
        assertEquals(
            "go https://example.com/:heart: now 😊",
            Emoji.convert("go https://example.com/:heart: now :)"),
        )
    }

    @Test
    fun emojiDisabledAndIdempotent() {
        assertEquals(":)", Emoji.convert(":)", enabled = false))
        val once = Emoji.convert("hi :) :smile:")
        assertEquals(once, Emoji.convert(once))
    }

    private fun fakeSession(): Login.Session = Login.Session(
        agentId = "12345678-1234-1234-1234-123456789abc",
        sessionId = "87654321-4321-4321-4321-cba987654321",
        simHost = "192.0.2.10",
        simPort = 9000,
        circuitCode = 42,
        seedCapability = "",
        firstName = "Ada",
        lastName = "Resident",
        message = "",
        buddyList = listOf(
            Login.BuddyEntry(
                "11111111-2222-3333-4444-555555555555",
                "Ann Ant",
                online = true,
            ),
        ),
    )

    @Test
    fun logoutClearsEverythingAndIsIdempotent() {
        val state = ViewerState()
        assertEquals("Log in first", state.sayProblem())
        val stamp = state.beginLogin()
        assertTrue(state.completeLogin(stamp, fakeSession()))
        assertTrue(state.loggedIn)
        assertNull(state.sayProblem())
        assertEquals(1, state.friends.size)
        state.addChatLine("Ann Ant: hello")
        state.addImLine("Ann Ant: hi")

        val closed = state.logout()
        assertTrue(closed != null)
        assertFalse(state.loggedIn)
        assertEquals(0, state.friends.size)
        assertTrue(state.chatLines().isEmpty())
        assertTrue(state.imLines().isEmpty())
        assertEquals("Log in first", state.sayProblem())

        // Second logout is a safe no-op.
        assertNull(state.logout())
        assertFalse(state.loggedIn)
    }

    @Test
    fun staleLoginAfterLogoutIsDiscarded() {
        val state = ViewerState()
        val stamp = state.beginLogin()
        state.logout()
        assertFalse(state.completeLogin(stamp, fakeSession()))
        assertFalse(state.loggedIn)
    }
}
