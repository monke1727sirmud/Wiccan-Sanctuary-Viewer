package com.wiccansanctuary.viewer.core

import java.security.MessageDigest

/**
 * OpenSim login: XML-RPC `login_to_simulator`, ported from
 * Emerald Rain including its two live-grid lessons:
 * - passwd must be "$1$" + MD5 hex. The prefix tells the grid
 *   the value is already an MD5; a bare MD5 is rejected even
 *   with the correct password.
 * - Success is login="true" on OpenSim ("success" on some
 *   grids), never only "success", and a welcome message is
 *   not a failure message.
 * The password and its MD5 are never logged or stored here.
 */
object Login {
    const val CHANNEL: String = "Wiccan Sanctuary"

    fun passwdField(password: String): String {
        val digest = MessageDigest.getInstance("MD5")
            .digest(password.toByteArray(Charsets.UTF_8))
        val hex = digest.joinToString("") { byte ->
            (byte.toInt() and 0xFF).toString(16).padStart(2, '0')
        }
        return "\$1\$$hex"
    }

    fun isLoginSuccess(response: Map<String, XmlRpcValue>): Boolean {
        val login = response["login"]
        if (login != null) {
            return when (login) {
                is XmlRpcValue.BoolVal -> login.value
                is XmlRpcValue.IntVal -> login.value == 1
                is XmlRpcValue.Str -> login.value.trim().lowercase() in
                    setOf("true", "success", "ok", "1")
                else -> false
            }
        }
        // No login flag: a full session with no failure reason
        // is a success, not a failure.
        return response["agent_id"]?.stringValue != null &&
            response["session_id"]?.stringValue != null &&
            response["sim_ip"]?.stringValue != null
    }

    private fun xmlEscape(text: String): String = text
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")

    fun loginRequestBody(first: String, last: String, password: String): ByteArray {
        val options = listOf(
            "inventory-root", "inventory-skeleton", "inventory-lib-root",
            "inventory-lib-owner", "initial-outfit", "gestures",
            "event_categories", "event_notifications",
            "classified_categories", "buddy-list", "ui-config",
            "tutorial_settings", "login-flags", "global-textures",
        )
        val optionsXml = options.joinToString("") {
            "<value><string>$it</string></value>"
        }
        val fields = listOf(
            "first" to first,
            "last" to last,
            "passwd" to passwdField(password),
            "start" to "last",
            "channel" to CHANNEL,
            "version" to ModuleStatus.VERSION,
            "platform" to "Android",
            "mac" to "00:00:00:00:00:00",
            "id0" to "00000000-0000-0000-0000-000000000000",
            "agree_to_tos" to "true",
            "read_critical" to "true",
        )
        var members = fields.joinToString("") { (name, value) ->
            "<member><name>$name</name>" +
                "<value><string>${xmlEscape(value)}</string></value></member>"
        }
        members += "<member><name>options</name><value><array><data>" +
            "$optionsXml</data></array></value></member>"
        val body = "<?xml version=\"1.0\"?>" +
            "<methodCall><methodName>login_to_simulator</methodName>" +
            "<params><param><value><struct>$members</struct></value></param>" +
            "</params></methodCall>"
        return body.toByteArray(Charsets.UTF_8)
    }

    class BuddyEntry(
        val uuid: String,
        val name: String,
        val online: Boolean,
    )

    class Session(
        val agentId: String,
        val sessionId: String,
        val simHost: String,
        val simPort: Int,
        val circuitCode: Int,
        val seedCapability: String,
        val firstName: String,
        val lastName: String,
        val message: String,
        val buddyList: List<BuddyEntry>,
        /** Internal only; never shown. Empty when the grid
         * sent no inventory root at login. */
        val inventoryRootId: String = "",
        /** Folder names/parents from the login reply.
         * IDs inside stay internal. */
        val inventorySkeleton: List<InventoryFolder> = emptyList(),
    ) {
        val avatarName: String get() = "$firstName $lastName".trim()

        fun sessionIds(): Lludp.SessionIds =
            Lludp.SessionIds(agentId, sessionId, circuitCode, avatarName)
    }

    sealed class Result {
        class Success(val session: Session) : Result()
        class Failure(val message: String) : Result()
    }

    /**
     * Parse a login reply. [first]/[last] are what the user
     * typed. Never throws: a strange real-grid reply shape is
     * a plain failure message, never a crash.
     */
    fun parseLoginResponse(data: ByteArray, first: String, last: String): Result =
        try {
            parseLoginResponseChecked(data, first, last)
        } catch (_: Exception) {
            Result.Failure("Unexpected login response.")
        }

    private fun parseLoginResponseChecked(
        data: ByteArray,
        first: String,
        last: String,
    ): Result {
        val response = XmlRpc.parseResponse(data)?.structValue
            ?: return Result.Failure("Unexpected login response.")
        if (!isLoginSuccess(response)) {
            return Result.Failure(failureMessage(response))
        }
        fun field(vararg keys: String): String {
            for (key in keys) {
                val value = response[key]?.stringValue
                if (!value.isNullOrEmpty()) return value
            }
            return ""
        }
        val agentId = field("agent_id").lowercase()
        val sessionId = field("session_id").lowercase()
        val simHost = field("sim_ip", "sim-ip")
        if (agentId.isEmpty() || sessionId.isEmpty() || simHost.isEmpty()) {
            return Result.Failure("Login response was missing session details.")
        }
        val simPort = response["sim_port"]?.intValue
            ?: response["sim-port"]?.intValue ?: 0
        val circuitCode = response["circuit_code"]?.intValue
            ?: response["circuit-code"]?.intValue ?: 0
        if (simPort !in 1..65535) {
            return Result.Failure("Login response was missing session details.")
        }
        val (inventoryRootId, inventorySkeleton) =
            Inventory.parseSkeleton(response)
        return Result.Success(
            Session(
                agentId = agentId,
                sessionId = sessionId,
                simHost = simHost,
                simPort = simPort,
                circuitCode = circuitCode,
                seedCapability = field("seed_capability", "seed-capability"),
                firstName = field("first_name").ifEmpty { first },
                lastName = field("last_name").ifEmpty { last },
                message = field("message"),
                buddyList = parseBuddyList(
                    response["buddy-list"] ?: response["buddy_list"],
                ),
                inventoryRootId = inventoryRootId,
                inventorySkeleton = inventorySkeleton,
            ),
        )
    }

    /**
     * Show BOTH reason and message, plainly and short: reason
     * alone is a cryptic code ("presence", "key", "tos").
     */
    fun failureMessage(response: Map<String, XmlRpcValue>): String {
        val reason = (response["reason"]?.stringValue ?: "").trim()
        val message = (response["message"]?.stringValue ?: "").trim()
        var text = when {
            reason.isNotEmpty() && message.isNotEmpty() &&
                !message.lowercase().contains(reason.lowercase()) ->
                "$reason: $message"
            message.isNotEmpty() -> message
            reason.isNotEmpty() -> reason
            else -> "Login failed."
        }
        val hints = mapOf(
            "presence" to "You may still be logged in elsewhere. " +
                "Log out of any other viewer, wait a minute or two, then try again.",
            "key" to "Check your name and password, then try again.",
            "tos" to "The grid terms of service must be accepted.",
            "update" to "The grid asks for a newer viewer.",
        )
        val hint = hints[reason.lowercase()]
        if (hint != null && !text.contains(hint)) {
            text += " $hint"
        }
        return text
    }

    fun parseBuddyList(value: XmlRpcValue?): List<BuddyEntry> {
        val items: List<XmlRpcValue> = when (value) {
            is XmlRpcValue.ArrayVal -> value.values
            is XmlRpcValue.StructVal -> value.members.values.toList()
            else -> return emptyList()
        }
        val out = mutableListOf<BuddyEntry>()
        for (item in items) {
            val dict = item.structValue
            if (dict != null) {
                val uid = (dict["buddy_id"]?.stringValue
                    ?: dict["buddy"]?.stringValue
                    ?: dict["id"]?.stringValue ?: "").lowercase()
                if (uid.isEmpty() || !Lludp.isUuid(uid)) continue
                val name = dict["buddy_name"]?.stringValue
                    ?: dict["name"]?.stringValue ?: uid
                val online = dict["online"]?.boolValue
                    ?: dict["is_online"]?.boolValue ?: false
                out.add(BuddyEntry(uid, name, online))
            } else {
                val uid = (item.stringValue ?: "").lowercase()
                if (uid.isNotEmpty() && Lludp.isUuid(uid)) {
                    out.add(BuddyEntry(uid, uid, false))
                }
            }
        }
        return out
    }
}
