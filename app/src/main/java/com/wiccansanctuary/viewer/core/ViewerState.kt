package com.wiccansanctuary.viewer.core

/**
 * Session state for the shell: login/logout, chat and IM logs,
 * and the friends store. Pure logic, no Android types, so the
 * logout-clearing and "Log in first" rules are unit-tested.
 *
 * Logout is idempotent and clears session, chat, IM and
 * friends. A generation counter discards a login that finishes
 * after logout (Emerald Rain behaviour).
 */
class ViewerState {
    var session: Login.Session? = null
        private set
    var generation: Int = 0
        private set

    val friends = FriendStore()

    /** Real inventory for this login, read-only (0.5.1).
     * Set from the login skeleton, filled lazily by the
     * Flutter panel fetch, cleared on logout. */
    val inventory = InventoryStore()
    private val chatLog = mutableListOf<String>()
    private val imLog = mutableListOf<String>()

    val loggedIn: Boolean get() = session != null

    val avatarName: String get() = session?.avatarName ?: ""

    fun chatLines(): List<String> = chatLog.toList()

    fun imLines(): List<String> = imLog.toList()

    /**
     * Newest lines for display, oldest first within the
     * window. Live fault (0.4.0, Galaxy): Private messages
     * sat under an ever-growing Local chat list on one
     * scrolling page, so the delivered private line was
     * below the fold and looked missing. The Chat tab now
     * shows each log directly under its own input, bounded
     * to the newest lines, so the latest line is visible
     * without hunting. Full logs are still kept (MAX_LINES).
     */
    fun visibleChatLines(): List<String> =
        chatLog.takeLast(MAX_VISIBLE_LINES)

    fun visibleImLines(): List<String> =
        imLog.takeLast(MAX_VISIBLE_LINES)

    fun hiddenChatLineCount(): Int =
        (chatLog.size - MAX_VISIBLE_LINES).coerceAtLeast(0)

    fun hiddenImLineCount(): Int =
        (imLog.size - MAX_VISIBLE_LINES).coerceAtLeast(0)

    /**
     * True while a private message to yourself has been
     * sent but the grid's delivered copy has not come back
     * yet. The sent line stands alone with a plain waiting
     * note; no fake delivered line is ever shown. A message
     * to a friend expects no delivered copy, so it never
     * waits.
     */
    fun awaitingSelfDelivery(): Boolean =
        imLog.lastOrNull()?.startsWith(SELF_SENT_PREFIX) == true

    private var awaitingSinceMs: Long = 0L

    /**
     * Plain waiting wording for a self private message, or
     * null when nothing is awaited. After
     * DELIVERY_TIMEOUT_MS the wording says plainly that the
     * grid still has not delivered it back and gives a next
     * step, instead of waiting forever silently (0.4.2).
     */
    fun deliveryWaitMessage(nowMs: Long): String? {
        if (!awaitingSelfDelivery()) return null
        return if (awaitingSinceMs > 0 &&
            nowMs - awaitingSinceMs >= DELIVERY_TIMEOUT_MS
        ) {
            STILL_WAITING_MESSAGE
        } else {
            WAITING_DELIVERY_MESSAGE
        }
    }

    /** Start a login attempt; returns its generation stamp. */
    fun beginLogin(): Int {
        generation++
        return generation
    }

    /**
     * Finish a login attempt. Returns false when the attempt is
     * stale (logout happened while it was in flight).
     */
    fun completeLogin(stamp: Int, newSession: Login.Session): Boolean {
        if (stamp != generation) return false
        session = newSession
        inventory.setSkeleton(
            newSession.inventoryRootId,
            newSession.inventorySkeleton,
        )
        friends.clear()
        for (buddy in newSession.buddyList) {
            friends.addBuddy(buddy.uuid, buddy.name, buddy.online)
        }
        return true
    }

    /**
     * Log out and clear everything. Safe to call when already
     * logged out. Returns the session that was closed, if any,
     * so the caller can send LogoutRequest on its circuit.
     */
    fun logout(): Login.Session? {
        generation++
        val closed = session
        session = null
        inventory.clear()
        friends.clear()
        chatLog.clear()
        imLog.clear()
        awaitingSinceMs = 0L
        return closed
    }

    /** Plain refusal for Say/IM before login, or null if allowed. */
    fun sayProblem(): String? = if (loggedIn) null else "Log in first"

    fun addChatLine(line: String) {
        chatLog.add(line)
        while (chatLog.size > MAX_LINES) chatLog.removeAt(0)
    }

    fun addImLine(
        line: String,
        nowMs: Long = System.currentTimeMillis(),
    ) {
        imLog.add(line)
        while (imLog.size > MAX_LINES) imLog.removeAt(0)
        awaitingSinceMs = if (awaitingSelfDelivery()) nowMs else 0L
    }

    companion object {
        const val MAX_LINES: Int = 500
        const val MAX_VISIBLE_LINES: Int = 6
        const val SELF_SENT_PREFIX: String = "You \u2192 Myself: "
        const val WAITING_DELIVERY_MESSAGE: String =
            "Waiting for the grid to deliver it back\u2026"
        const val DELIVERY_TIMEOUT_MS: Long = 30_000L
        const val STILL_WAITING_MESSAGE: String =
            "Still waiting \u2014 the grid hasn't delivered it " +
                "back yet. You can keep waiting, or log out " +
                "and back in and try again."
        const val LOGGED_OUT_MESSAGE: String =
            "Logged out. Wait a minute or two before logging in again " +
                "so the grid can clear your presence."
    }
}
