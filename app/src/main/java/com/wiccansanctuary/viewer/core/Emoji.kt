package com.wiccansanctuary.viewer.core

/**
 * Emoticon and :shortcode: conversion on send, ported from the
 * Emerald Rain behaviour: URLs are never touched, unknown
 * shortcodes are left alone, converting twice is a no-op.
 */
object Emoji {
    private val emoticons: List<Pair<String, String>> = listOf(
        ":-)" to "😊", ":)" to "😊",
        ":-D" to "😄", ":D" to "😄",
        ":-(" to "😞", ":(" to "😞",
        ";-)" to "😉", ";)" to "😉",
        ":-P" to "😛", ":P" to "😛", ":-p" to "😛", ":p" to "😛",
        ":-O" to "😮", ":O" to "😮", ":-o" to "😮", ":o" to "😮",
        ":-/" to "😕", ":/" to "😕",
        ":-\\" to "😕", ":\\" to "😕",
        ":-|" to "😐", ":|" to "😐",
        "<3" to "❤️",
        ":'(" to "😢", ":'-)" to "😂",
        "XD" to "😆", "xD" to "😆",
    )

    private val shortcodes: Map<String, String> = mapOf(
        "smile" to "😊", "laughing" to "😆", "grin" to "😁",
        "wink" to "😉", "heart" to "❤️", "broken_heart" to "💔",
        "love" to "😍", "thumbsup" to "👍", "thumbsdown" to "👎",
        "fire" to "🔥", "star" to "⭐", "party" to "🎉",
        "wave" to "👋", "hug" to "🤗", "kiss" to "😘",
        "cry" to "😢", "angry" to "😠", "thinking" to "🤔",
        "cool" to "😎", "eyes" to "👀", "clap" to "👏",
        "pray" to "🙏", "ok" to "👌", "sun" to "☀️",
        "moon" to "🌙", "cat" to "🐱", "dog" to "🐶",
        "rose" to "🌹", "music" to "🎵", "coffee" to "☕",
    )

    fun convert(text: String, enabled: Boolean = true): String {
        if (!enabled || text.isEmpty()) return text

        // Mask URLs first so :/ inside http:// is never converted.
        val urls = mutableListOf<String>()
        val masked = StringBuilder()
        var rest = text
        while (true) {
            val found = listOf("https://", "http://", "www.")
                .mapNotNull { prefix ->
                    val at = rest.indexOf(prefix)
                    if (at >= 0) at else null
                }
                .minOrNull()
            if (found == null) {
                masked.append(rest)
                break
            }
            masked.append(rest.substring(0, found))
            val tail = rest.substring(found)
            val end = tail.indexOfFirst { it.isWhitespace() }
                .let { if (it < 0) tail.length else it }
            urls.add(tail.substring(0, end))
            masked.append("\u0000URL${urls.size - 1}\u0000")
            rest = tail.substring(end)
        }

        // Shortcodes: :heart: converts, :unknown: stays.
        val out = StringBuilder()
        var remaining = masked.toString()
        while (true) {
            val start = remaining.indexOf(':')
            if (start < 0) {
                out.append(remaining)
                break
            }
            out.append(remaining.substring(0, start))
            val tail = remaining.substring(start + 1)
            val end = tail.indexOf(':')
            val name = if (end > 0) tail.substring(0, end) else ""
            val validName = name.isNotEmpty() && name.all {
                it.isLetterOrDigit() && it.code < 128 || it == '_' || it == '+' || it == '-'
            }
            if (validName) {
                val emoji = shortcodes[name.lowercase()]
                if (emoji != null) {
                    out.append(emoji)
                } else {
                    out.append(':').append(name).append(':')
                }
                remaining = tail.substring(end + 1)
            } else {
                out.append(':')
                remaining = tail
            }
        }

        // Emoticons, longest first so :-) wins over :).
        var result = out.toString()
        for ((from, to) in emoticons.sortedByDescending { it.first.length }) {
            result = result.replace(from, to)
        }
        urls.forEachIndexed { index, url ->
            result = result.replace("\u0000URL$index\u0000", url)
        }
        return result
    }
}
