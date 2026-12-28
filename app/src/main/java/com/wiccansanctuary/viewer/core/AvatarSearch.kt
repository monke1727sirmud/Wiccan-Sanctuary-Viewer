package com.wiccansanctuary.viewer.core

/**
 * Add-a-friend-by-name search logic: validation, result
 * marking (yourself / already a friend / offer pending), and
 * the pending-query state that ignores stale replies and
 * times out plainly. Pure logic, no Android types, so every
 * rule is unit-tested. Names only on screen: results carry
 * UUIDs internally for the offer, never for display, and any
 * hypergrid "@host" part is stripped before showing.
 */
object AvatarSearch {
    const val MIN_QUERY_LENGTH: Int = 3
    const val TIMEOUT_MS: Long = 10_000

    /** Plain steps shown in Add a friend (the user asked how
     * this works after the 0.2.3 search got no answer). */
    const val STEPS: String =
        "1. Type part of their name.\n" +
            "2. Tap Search. Searching is safe — it sends no " +
            "friend request.\n" +
            "3. Tap their name in the results.\n" +
            "4. Tap Send friend request and confirm. " +
            "Sending really sends it."

    const val SEARCHING_MESSAGE: String = "Searching…"

    /** Grid did not answer at all (distinct from an answered
     * search with zero results: resultsHeader(0)). */
    const val NO_ANSWER_MESSAGE: String =
        "No answer from the grid — try again."

    /**
     * Plain problem with a search, or null if it may be sent.
     * Searching before login refuses with "Log in first", the
     * same wording as Say/IM. Empty or too-short searches
     * send nothing.
     */
    fun searchProblem(query: String, loggedIn: Boolean): String? = when {
        !loggedIn -> "Log in first"
        query.trim().length < MIN_QUERY_LENGTH ->
            "Type at least $MIN_QUERY_LENGTH letters of their name."
        else -> null
    }

    enum class Relation {
        SELF,
        ALREADY_FRIEND,
        OFFER_WAITING,
        REQUEST_SENT,
        CAN_ADD,
    }

    class MarkedResult(
        val uuid: String,
        val name: String,
        val shownName: String,
        val relation: Relation,
    ) {
        val canAdd: Boolean get() = relation == Relation.CAN_ADD

        /** Exactly the line the Friends tab renders. */
        fun displayLine(): String = when (relation) {
            Relation.SELF -> "$shownName — that's you"
            Relation.ALREADY_FRIEND -> "$shownName — already your friend"
            Relation.OFFER_WAITING ->
                "$shownName — friend request waiting, use Accept above"
            Relation.REQUEST_SENT -> "$shownName — request already sent"
            Relation.CAN_ADD -> shownName
        }

        /** Result line, clearly marked when selected. */
        fun displayLine(selected: Boolean): String =
            if (selected) "Selected: ${displayLine()}" else displayLine()

        /** Plain reason this person cannot be added, or null. */
        fun cannotAddReason(): String? = when (relation) {
            Relation.SELF -> "That's you."
            Relation.ALREADY_FRIEND -> "$shownName is already your friend."
            Relation.OFFER_WAITING ->
                "$shownName already sent you a request. Use Accept above."
            Relation.REQUEST_SENT ->
                "You already sent $shownName a friend request."
            Relation.CAN_ADD -> null
        }
    }

    /**
     * Mark raw picker results against yourself and the friend
     * store. Duplicate UUIDs in one reply collapse to the
     * first entry. Order is the grid's order.
     */
    fun markResults(
        results: List<Lludp.PickerResult>,
        selfUuid: String,
        friends: FriendStore,
    ): List<MarkedResult> {
        val seen = mutableSetOf<String>()
        val out = mutableListOf<MarkedResult>()
        for (result in results) {
            val uuid = result.uuid.lowercase()
            if (!seen.add(uuid)) continue
            val shown = stripGridAddress(result.name)
                .ifBlank { "Loading…" }
            val friend = friends.friend(uuid)
            val relation = when {
                uuid == selfUuid.lowercase() -> Relation.SELF
                friend != null && friend.pendingIncoming ->
                    Relation.OFFER_WAITING
                friend != null && friend.pendingOutgoing ->
                    Relation.REQUEST_SENT
                friend != null -> Relation.ALREADY_FRIEND
                else -> Relation.CAN_ADD
            }
            out.add(MarkedResult(uuid, result.name, shown, relation))
        }
        return out
    }

    /**
     * The Send friend request button is enabled only when a
     * result is selected and that person can be added. In
     * 0.2.3 it sat enabled-looking with nothing selected,
     * which was confusing.
     */
    fun sendEnabled(selected: MarkedResult?): Boolean =
        selected?.canAdd == true

    /** Header text whose count always matches the result rows. */
    fun resultsHeader(count: Int): String = when (count) {
        0 -> "No one found with that name."
        1 -> "1 person found:"
        else -> "$count people found:"
    }
}

/**
 * One in-flight avatar search. A reply only counts when its
 * QueryID matches the pending search, so a late reply to an
 * earlier search (or after logout) is ignored. The timeout
 * only fires for the search that is still pending.
 */
class AvatarSearchState {
    var pendingQueryId: String? = null
        private set

    val searching: Boolean get() = pendingQueryId != null

    /** True while this exact search is still pending. */
    fun isPending(queryId: String): Boolean =
        pendingQueryId != null &&
            pendingQueryId == queryId.lowercase()

    fun begin(queryId: String) {
        pendingQueryId = queryId.lowercase()
    }

    /** True when this reply belongs to the pending search. */
    fun onReply(queryId: String): Boolean {
        if (pendingQueryId == null ||
            pendingQueryId != queryId.lowercase()
        ) {
            return false
        }
        pendingQueryId = null
        return true
    }

    /** True when the pending search timed out unanswered. */
    fun onTimeout(queryId: String): Boolean {
        if (pendingQueryId == null ||
            pendingQueryId != queryId.lowercase()
        ) {
            return false
        }
        pendingQueryId = null
        return true
    }

    fun clear() {
        pendingQueryId = null
    }
}
