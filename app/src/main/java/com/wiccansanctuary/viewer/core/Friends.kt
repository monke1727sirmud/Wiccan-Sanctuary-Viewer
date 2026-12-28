package com.wiccansanctuary.viewer.core

/**
 * Friend list: identity is the UUID internally, the list shows
 * names only, unresolved is a numbered "Loading…" and never a
 * UUID, online first then offline alphabetical. Every friend is
 * listed whether online or offline. Ported from Emerald Rain.
 */
class Friend(
    val uuid: String,
    var name: String,
    var online: Boolean = false,
    var pendingOutgoing: Boolean = false,
    var pendingIncoming: Boolean = false,
) {
    val resolved: Boolean
        get() = name != uuid && name.isNotBlank()

    fun shownName(): String =
        if (resolved) stripGridAddress(name) else "Loading…"

    fun displayLine(loadingNumber: Int? = null): String {
        val dot = if (online) "●" else "○"
        val status = if (online) "online" else "offline"
        val pending = if (pendingOutgoing || pendingIncoming) " (offer pending)" else ""
        val shown = if (!resolved && loadingNumber != null) {
            "Loading… #$loadingNumber"
        } else {
            shownName()
        }
        return "$dot $shown — $status$pending"
    }
}

class FriendStore {
    private val lock = Any()
    private val friends = LinkedHashMap<String, Friend>()

    val size: Int get() = synchronized(lock) { friends.size }

    fun onlineCount(): Int = synchronized(lock) { friends.values.count { it.online } }

    /** Online first, then offline, alphabetical within each group. */
    fun sorted(): List<Friend> = synchronized(lock) {
        friends.values.sortedWith(
            compareByDescending<Friend> { it.online }
                .thenBy { it.shownName().lowercase() }
                .thenBy { it.uuid },
        )
    }

    /**
     * One consistent snapshot for rendering: the sorted
     * friends and their display lines from the SAME list, so
     * a presence/name update can never make the row count
     * and the lines disagree (which would crash rendering).
     */
    fun snapshot(): List<Pair<Friend, String>> {
        var loading = 0
        return sorted().map { friend ->
            val line = if (friend.resolved) {
                friend.displayLine()
            } else {
                loading += 1
                friend.displayLine(loading)
            }
            friend to line
        }
    }

    /** Exactly the lines the Friends tab renders, one per friend. */
    fun listLines(): List<String> = snapshot().map { it.second }

    /** Header text whose count always matches the rendered rows. */
    fun headerText(): String {
        val total = size
        val online = onlineCount()
        return "$total friends, $online online"
    }

    fun unresolvedUuids(): List<String> = synchronized(lock) {
        friends.values.filter { !it.resolved }.map { it.uuid }
    }

    fun friend(uuid: String): Friend? = synchronized(lock) { friends[uuid] }

    /**
     * Login buddy-list entry. A resolved name is never
     * overwritten by a UUID placeholder.
     */
    fun addBuddy(uuid: String, name: String, online: Boolean) {
        synchronized(lock) {
            val existing = friends[uuid]
            if (existing != null) {
                if (online) existing.online = true
                if (!existing.resolved && name != uuid && name.isNotBlank()) {
                    existing.name = name
                }
            } else {
                friends[uuid] = Friend(uuid, name.ifBlank { uuid }, online)
            }
        }
    }

    /** Apply a learned name; only replaces a placeholder. */
    fun rename(uuid: String, newName: String): Boolean {
        val trimmed = newName.trim()
        if (trimmed.isEmpty() || trimmed == uuid) return false
        synchronized(lock) {
            val friend = friends[uuid] ?: return false
            if (friend.resolved) return false
            friend.name = trimmed
            return true
        }
    }

    fun applyNames(names: Map<String, String>): Boolean {
        var changed = false
        for ((uuid, name) in names) {
            if (rename(uuid.lowercase(), name)) changed = true
        }
        return changed
    }

    fun setPresence(uuid: String, online: Boolean): Boolean {
        synchronized(lock) {
            val existing = friends[uuid]
            if (existing != null) {
                if (existing.online == online) return false
                existing.online = online
                return true
            }
            friends[uuid] = Friend(uuid, uuid, online)
            return true
        }
    }

    fun clearPendingIncoming(uuid: String) {
        synchronized(lock) { friends[uuid]?.pendingIncoming = false }
    }

    /**
     * Record a friendship offer we just sent, so the person
     * shows in the list as "(offer pending)", search results
     * mark them "request already sent", and a later accept
     * or decline dialog finds the entry.
     */
    fun addPendingOutgoing(uuid: String, name: String) {
        synchronized(lock) {
            val existing = friends[uuid]
            if (existing != null) {
                existing.pendingOutgoing = true
                if (!existing.resolved && name.isNotBlank()) {
                    existing.name = name
                }
            } else {
                friends[uuid] = Friend(
                    uuid,
                    name.ifBlank { uuid },
                    online = false,
                    pendingOutgoing = true,
                )
            }
        }
    }

    fun remove(uuid: String): Boolean = synchronized(lock) {
        friends.remove(uuid) != null
    }

    fun clear() {
        synchronized(lock) { friends.clear() }
    }

    /**
     * Handle a friendship dialog IM. Returns a user-visible
     * message, or null for an ordinary IM.
     */
    fun handleDialog(dialog: Int, fromId: String, fromName: String): String? {
        val safeName = stripGridAddress(fromName).ifBlank { "Someone" }
        return when (dialog) {
            Lludp.DIALOG_FRIEND_OFFER -> {
                synchronized(lock) {
                    val friend = friends.getOrPut(fromId) {
                        Friend(fromId, fromName.ifBlank { fromId })
                    }
                    if (!friend.resolved && fromName.isNotBlank()) {
                        friend.name = fromName
                    }
                    friend.pendingIncoming = true
                }
                "Friendship offer from $safeName. Use Accept on the Friends tab."
            }
            Lludp.DIALOG_FRIEND_ACCEPT -> {
                synchronized(lock) {
                    // They may not be in the store yet if the
                    // offer was sent from search results in an
                    // earlier session: add them as a friend.
                    val friend = friends.getOrPut(fromId) {
                        Friend(fromId, fromName.ifBlank { fromId })
                    }
                    if (!friend.resolved && fromName.isNotBlank()) {
                        friend.name = fromName
                    }
                    friend.pendingOutgoing = false
                    friend.pendingIncoming = false
                }
                "$safeName accepted your friendship offer."
            }
            Lludp.DIALOG_FRIEND_DECLINE -> {
                synchronized(lock) {
                    val friend = friends[fromId]
                    if (friend != null && friend.pendingOutgoing) {
                        // Only a pending request: take the entry
                        // back out of the list.
                        friends.remove(fromId)
                    }
                }
                "$safeName declined your friendship offer."
            }
            else -> null
        }
    }
}

/**
 * Hypergrid names arrive as "Name@grid-host:port". Standing
 * rule: no network address in any user-visible string, friends
 * by name only -- so display strips everything from the "@".
 * Internal identity (UUID, stored name) is unchanged.
 */
fun stripGridAddress(name: String): String =
    name.substringBefore('@').trim()
