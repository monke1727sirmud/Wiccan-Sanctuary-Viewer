package com.wiccansanctuary.viewer.core

/**
 * CAPS GetDisplayNames name resolution, ported from Emerald
 * Rain. Flow: POST the seed capability with an LLSD array
 * ["GetDisplayNames"] -> reply maps name to capability URL ->
 * POST that URL with the UUIDs -> reply lists legacy first/last
 * name and/or display name / username. Prefer legacy, then
 * display, then username. Every failure returns empty silently:
 * a failed CAPS lookup must never break login, chat or IM.
 * This file is the pure parsing half; the HTTP half lives in
 * the net package.
 */
object Caps {
    /**
     * AvatarPickerSearch capability URL for one name search.
     * OpenSim's AvatarPickerSearchModule (enabled by default,
     * Cap_AvatarPickerSearch = "localhost" in OpenSimDefaults)
     * answers a GET with names/page_size/page query parameters
     * and an LLSD map with an "agents" array -- including an
     * empty array when nobody matches, so "no one found" is a
     * real answer, not a timeout. The UDP AvatarPickerRequest
     * route gives no such definite empty answer on OpenSim
     * (the 0.2.3 live failure: a partial name got only silence
     * and the app could not tell no-match from no-answer).
     */
    fun avatarPickerSearchUrl(capUrl: String, query: String): String {
        val separator = if (capUrl.contains('?')) "&" else "?"
        val encoded = java.net.URLEncoder.encode(query.trim(), "UTF-8")
        return capUrl + separator +
            "names=" + encoded + "&page_size=100&page=1"
    }

    /**
     * Parse an AvatarPickerSearch LLSD reply. Returns the
     * matching people (possibly an empty list: the grid
     * answered, nobody matched), or null when the reply is
     * not a picker reply at all (malformed, or no "agents"
     * array) so the caller can fall back to the UDP picker.
     * Names only for display; UUIDs stay internal. Entries
     * without a valid UUID or name are skipped. Never throws.
     */
    fun parseAvatarPickerSearch(
        data: ByteArray,
    ): List<Lludp.PickerResult>? = try {
        parseAvatarPickerSearchChecked(data)
    } catch (_: Exception) {
        null
    }

    private fun parseAvatarPickerSearchChecked(
        data: ByteArray,
    ): List<Lludp.PickerResult>? {
        val root = XmlTree.parse(data) ?: return null
        for (map in root.descendants("map")) {
            val children = map.children
            for (index in children.indices) {
                if (children[index].name != "key" ||
                    children[index].text != "agents" ||
                    index + 1 >= children.size ||
                    children[index + 1].name != "array"
                ) {
                    continue
                }
                val out = mutableListOf<Lludp.PickerResult>()
                for (agent in children[index + 1].children("map")) {
                    val pairs = scalarPairs(agent)
                    val uid = pairs["id"] ?: continue
                    if (!Lludp.isUuid(uid)) continue
                    val name = nameFromFields(pairs)
                    if (name.isEmpty()) continue
                    out.add(Lludp.PickerResult(uid.lowercase(), name))
                }
                return out
            }
        }
        return null
    }

    fun seedRequestBody(names: List<String>): ByteArray {
        val inner = names.joinToString("") { "<string>$it</string>" }
        return "<llsd><array>$inner</array></llsd>".toByteArray(Charsets.UTF_8)
    }

    fun displayNamesRequestBody(uuids: List<String>): ByteArray {
        val inner = uuids.joinToString("") {
            "<map><key>id</key><uuid>$it</uuid></map>"
        }
        return "<llsd><map><key>agents</key><array>$inner</array></map></llsd>"
            .toByteArray(Charsets.UTF_8)
    }

    /** Parse an LLSD map of key -> string (capability URLs). Never throws. */
    fun parseCapMap(data: ByteArray): Map<String, String> =
        try {
            parseCapMapChecked(data)
        } catch (_: Exception) {
            emptyMap()
        }

    private fun parseCapMapChecked(data: ByteArray): Map<String, String> {
        val root = XmlTree.parse(data) ?: return emptyMap()
        val out = mutableMapOf<String, String>()
        for (map in root.descendants("map")) {
            val children = map.children
            for (index in children.indices) {
                if (children[index].name != "key" || index + 1 >= children.size) {
                    continue
                }
                val next = children[index + 1]
                // Seed replies may wrap the URL in a <uri> element
                // as well as a plain <string>.
                if (next.name == "string" || next.name == "uri") {
                    val value = next.text.trim()
                    if (value.isNotEmpty()) out[children[index].text] = value
                }
            }
        }
        return out
    }

    fun nameFromFields(fields: Map<String, String>): String {
        val first = (fields["legacy_first_name"] ?: "").trim()
        val last = (fields["legacy_last_name"] ?: "").trim()
        if (first.isNotEmpty()) {
            return if (last.isEmpty()) first else "$first $last"
        }
        for (key in listOf("display_name", "username", "name")) {
            val value = (fields[key] ?: "").trim()
            if (value.isNotEmpty()) return value
        }
        return ""
    }

    /** Key/value pairs of one LLSD <map>, scalar values only. */
    private fun scalarPairs(map: XmlNode): Map<String, String> {
        val out = mutableMapOf<String, String>()
        val children = map.children
        for (index in children.indices) {
            if (children[index].name != "key" || index + 1 >= children.size) continue
            val next = children[index + 1]
            if (next.name != "map" && next.name != "array") {
                out[children[index].text] = next.text
            }
        }
        return out
    }

    /** Never throws: a strange reply is an empty map. */
    fun parseDisplayNames(data: ByteArray): Map<String, String> =
        try {
            parseDisplayNamesChecked(data)
        } catch (_: Exception) {
            emptyMap()
        }

    private fun parseDisplayNamesChecked(data: ByteArray): Map<String, String> {
        val root = XmlTree.parse(data) ?: return emptyMap()
        val out = mutableMapOf<String, String>()
        for (map in root.descendants("map")) {
            val pairs = scalarPairs(map)
            val uid = pairs["id"]
            if (uid != null) {
                val name = nameFromFields(pairs)
                if (name.isNotEmpty() && Lludp.isUuid(uid)) {
                    out[uid.lowercase()] = name
                }
                continue
            }
            // Map keyed by UUID, value is an agent map.
            val children = map.children
            for (index in children.indices) {
                if (children[index].name != "key" || index + 1 >= children.size) {
                    continue
                }
                val next = children[index + 1]
                val key = children[index].text
                if (next.name == "map" && Lludp.isUuid(key)) {
                    val name = nameFromFields(scalarPairs(next))
                    if (name.isNotEmpty()) out[key.lowercase()] = name
                }
            }
        }
        return out
    }
}
