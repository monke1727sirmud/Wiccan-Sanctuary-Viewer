package com.wiccansanctuary.viewer.core

/**
 * State handed from the Kotlin shell to the panels (Stage 3).
 *
 * Names and counts only. Never UUIDs, network addresses,
 * capability URLs, or the password: those never cross any
 * bridge. The React panel receives this as one JSON object
 * assigned to `window.__wiccanPanelState`; every string is
 * JSON-escaped here so a hostile avatar name (quotes, script
 * tags, line separators) stays inert data in the page.
 */
data class PanelProfile(
    val version: String,
    val gridName: String,
    /** Avatar name when logged in, null when logged out. */
    val avatarName: String?,
    val friendsCount: Int,
    val onlineCount: Int,
) {
    val loggedIn: Boolean get() = avatarName != null

    /** Plain summary line for the Panels tab. Names/counts only. */
    fun summaryLine(): String = if (avatarName == null) {
        "Not logged in."
    } else {
        "Signed in as $avatarName on $gridName. " +
            "$friendsCount friends, $onlineCount online."
    }

    /**
     * The bridge payload as JSON. Built by hand with full
     * escaping: `<`, `>` and `&` are unicode-escaped too, so
     * the result can never break out of a script context.
     */
    fun toBridgeJson(): String {
        val avatar = avatarName?.let { jsonString(it) } ?: "null"
        return "{" +
            "\"version\":${jsonString(version)}," +
            "\"gridName\":${jsonString(gridName)}," +
            "\"avatarName\":$avatar," +
            "\"friendsCount\":$friendsCount," +
            "\"onlineCount\":$onlineCount" +
            "}"
    }

    /**
     * The same names/counts state as a plain map for the
     * embedded Flutter panel's method channel
     * (`panels.state`). Avatar name is null when logged out,
     * so the panel says "Not logged in." Nothing else
     * crosses: no UUIDs, addresses, capability URLs or
     * password exist in this object to leak.
     */
    fun toFlutterMap(): Map<String, Any?> = mapOf(
        "version" to version,
        "gridName" to gridName,
        "avatarName" to avatarName,
        "friendsCount" to friendsCount,
        "onlineCount" to onlineCount,
    )

    /**
     * Script evaluated in the bundled React page. The only
     * interpolated value is [toBridgeJson], whose strings are
     * escaped above; no raw user data is spliced into code.
     */
    fun bridgeScript(): String =
        "window.__wiccanPanelState = ${toBridgeJson()};" +
            "window.dispatchEvent(new Event('wiccan-panel-state'));"

    companion object {
        /**
         * Builds the panel profile from live viewer state.
         * Logged out (including after Logout clears the
         * session and friends) gives "Not logged in" with
         * zero counts. Hypergrid address parts are stripped
         * from the avatar name, as everywhere on screen.
         */
        fun fromViewer(state: ViewerState): PanelProfile {
            val name = if (state.loggedIn) {
                stripGridAddress(state.avatarName).ifBlank { null }
            } else {
                null
            }
            val total = if (name == null) 0 else state.friends.size
            val online = if (name == null) {
                0
            } else {
                state.friends.onlineCount().coerceIn(0, total)
            }
            return PanelProfile(
                version = ModuleStatus.VERSION,
                gridName = ModuleStatus.GRID_NAME,
                avatarName = name,
                friendsCount = total.coerceAtLeast(0),
                onlineCount = online,
            )
        }
    }
}

/** JSON string literal with every dangerous character escaped. */
internal fun jsonString(value: String): String {
    val out = StringBuilder(value.length + 2)
    out.append('"')
    for (ch in value) {
        when (ch) {
            '"' -> out.append("\\\"")
            '\\' -> out.append("\\\\")
            '\n' -> out.append("\\n")
            '\r' -> out.append("\\r")
            '\t' -> out.append("\\t")
            '\b' -> out.append("\\b")
            '\u000C' -> out.append("\\f")
            // Script-context breakers and JS line separators.
            '<', '>', '&', '\u2028', '\u2029' ->
                out.append("\\u%04x".format(ch.code))
            else -> if (ch.code < 0x20) {
                out.append("\\u%04x".format(ch.code))
            } else {
                out.append(ch)
            }
        }
    }
    out.append('"')
    return out.toString()
}

/**
 * WebView navigation policy for the React panel: the bundled
 * page and nothing else. No external network loads, no other
 * files, no data:/javascript: URLs.
 */
object PanelWebPolicy {
    const val PANEL_URL: String = "file:///android_asset/web/index.html"

    fun isAllowedNavigation(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        if (url == "about:blank") return true
        // The bundled page itself, with an optional query or
        // fragment the page might set. Traversal, other asset
        // paths and every other scheme are refused.
        val base = url.substringBefore('?').substringBefore('#')
        return base == PANEL_URL
    }
}
