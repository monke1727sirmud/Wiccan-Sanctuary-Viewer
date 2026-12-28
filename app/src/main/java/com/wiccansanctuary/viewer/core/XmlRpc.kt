package com.wiccansanctuary.viewer.core

/**
 * A small, bounds-checked XML tree parser plus XML-RPC value
 * decoding, enough for OpenSim login replies and LLSD capability
 * replies. No external XML library: Android's parsers differ
 * from the JVM test runtime, and this one behaves identically
 * in both. Malformed input returns null, never throws.
 */
class XmlNode(val name: String) {
    val children = mutableListOf<XmlNode>()
    var text: String = ""

    fun firstChild(named: String): XmlNode? = children.firstOrNull { it.name == named }

    fun children(named: String): List<XmlNode> = children.filter { it.name == named }

    fun descendants(named: String): List<XmlNode> {
        val out = mutableListOf<XmlNode>()
        fun walk(node: XmlNode) {
            if (node.name == named) out.add(node)
            node.children.forEach(::walk)
        }
        walk(this)
        return out
    }
}

object XmlTree {
    private const val MAX_DEPTH = 64

    // Bounded, but high enough for one large inventory
    // folder reply (thousands of items, each a map with a
    // nested permissions map). Input bytes are capped by
    // the caller, so this cannot grow without limit.
    private const val MAX_NODES = 800_000

    fun parse(data: ByteArray): XmlNode? = parse(String(data, Charsets.UTF_8))

    fun parse(text: String): XmlNode? {
        val parser = Parser(text)
        return try {
            parser.parseDocument()
        } catch (_: Exception) {
            // Malformed or hostile input is a null, never a crash.
            null
        } catch (_: StackOverflowError) {
            null
        }
    }

    private class Parser(private val text: String) {
        private var pos = 0
        private var nodes = 0

        fun parseDocument(): XmlNode? {
            skipMisc()
            val root = parseElement(0) ?: return null
            return root
        }

        private fun skipMisc() {
            while (true) {
                skipWhitespace()
                when {
                    startsWith("<?") -> skipUntil("?>")
                    startsWith("<!--") -> skipUntil("-->")
                    startsWith("<!DOCTYPE") -> skipUntil(">")
                    else -> return
                }
            }
        }

        private fun startsWith(prefix: String): Boolean =
            text.regionMatches(pos, prefix, 0, prefix.length)

        private fun skipUntil(marker: String) {
            val end = text.indexOf(marker, pos)
            if (end < 0) throw IllegalArgumentException("unterminated")
            pos = end + marker.length
        }

        private fun skipWhitespace() {
            while (pos < text.length && text[pos].isWhitespace()) pos++
        }

        private fun parseElement(depth: Int): XmlNode? {
            if (depth > MAX_DEPTH || ++nodes > MAX_NODES) return null
            if (pos >= text.length || text[pos] != '<') return null
            if (startsWith("</") || startsWith("<?") || startsWith("<!")) return null
            pos++ // consume '<'
            val name = readName() ?: return null
            val node = XmlNode(name)
            // Attributes: skipped, quote-aware.
            while (true) {
                skipWhitespace()
                if (pos >= text.length) return null
                when {
                    startsWith("/>") -> {
                        pos += 2
                        return node
                    }
                    text[pos] == '>' -> {
                        pos++
                        return parseContent(node, depth)
                    }
                    else -> skipAttribute()
                }
            }
        }

        private fun skipAttribute() {
            readName() ?: throw IllegalArgumentException("bad attribute")
            skipWhitespace()
            if (pos < text.length && text[pos] == '=') {
                pos++
                skipWhitespace()
                if (pos >= text.length) throw IllegalArgumentException("bad attribute")
                val quote = text[pos]
                if (quote != '"' && quote != '\'') {
                    throw IllegalArgumentException("bad attribute")
                }
                pos++
                val end = text.indexOf(quote, pos)
                if (end < 0) throw IllegalArgumentException("bad attribute")
                pos = end + 1
            }
        }

        private fun parseContent(node: XmlNode, depth: Int): XmlNode? {
            val textBuilder = StringBuilder()
            while (true) {
                if (pos >= text.length) return null
                when {
                    startsWith("</") -> {
                        pos += 2
                        val closing = readName() ?: return null
                        skipWhitespace()
                        if (pos >= text.length || text[pos] != '>') return null
                        pos++
                        if (closing != node.name) return null
                        node.text = textBuilder.toString()
                        return node
                    }
                    startsWith("<![CDATA[") -> {
                        pos += "<![CDATA[".length
                        val end = text.indexOf("]]>", pos)
                        if (end < 0) return null
                        textBuilder.append(text, pos, end)
                        pos = end + 3
                    }
                    startsWith("<!--") -> skipUntil("-->")
                    startsWith("<?") -> skipUntil("?>")
                    text[pos] == '<' -> {
                        val child = parseElement(depth + 1) ?: return null
                        node.children.add(child)
                    }
                    else -> {
                        val next = text.indexOf('<', pos)
                        val end = if (next < 0) text.length else next
                        textBuilder.append(decodeEntities(text.substring(pos, end)))
                        pos = end
                    }
                }
            }
        }

        private fun readName(): String? {
            val start = pos
            while (pos < text.length) {
                val c = text[pos]
                if (c.isLetterOrDigit() || c == '_' || c == '-' || c == '.' || c == ':') {
                    pos++
                } else {
                    break
                }
            }
            return if (pos > start) text.substring(start, pos) else null
        }

        private fun decodeEntities(raw: String): String {
            if (!raw.contains('&')) return raw
            val out = StringBuilder(raw.length)
            var i = 0
            while (i < raw.length) {
                if (raw[i] == '&') {
                    val semi = raw.indexOf(';', i)
                    if (semi > i && semi - i <= 10) {
                        val entity = raw.substring(i + 1, semi)
                        val decoded: String? = when (entity) {
                            "amp" -> "&"
                            "lt" -> "<"
                            "gt" -> ">"
                            "quot" -> "\""
                            "apos" -> "'"
                            else -> decodeNumericEntity(entity)
                        }
                        if (decoded != null) {
                            out.append(decoded)
                            i = semi + 1
                            continue
                        }
                    }
                }
                out.append(raw[i])
                i++
            }
            return out.toString()
        }

        private fun decodeNumericEntity(entity: String): String? {
            val code: Int = when {
                entity.startsWith("#x") || entity.startsWith("#X") ->
                    entity.substring(2).toIntOrNull(16) ?: return null
                entity.startsWith("#") ->
                    entity.substring(1).toIntOrNull() ?: return null
                else -> return null
            }
            if (code !in 0..0x10FFFF) return null
            return String(Character.toChars(code))
        }
    }
}

sealed class XmlRpcValue {
    class Str(val value: String) : XmlRpcValue()
    class IntVal(val value: Int) : XmlRpcValue()
    class BoolVal(val value: Boolean) : XmlRpcValue()
    class DoubleVal(val value: Double) : XmlRpcValue()
    class ArrayVal(val values: List<XmlRpcValue>) : XmlRpcValue()
    class StructVal(val members: Map<String, XmlRpcValue>) : XmlRpcValue()

    val stringValue: String?
        get() = when (this) {
            is Str -> value
            is IntVal -> value.toString()
            is BoolVal -> if (value) "true" else "false"
            is DoubleVal -> value.toString()
            else -> null
        }

    val intValue: Int?
        get() = when (this) {
            is IntVal -> value
            is Str -> value.trim().toIntOrNull()
            is DoubleVal -> value.toInt()
            else -> null
        }

    val boolValue: Boolean?
        get() = when (this) {
            is BoolVal -> value
            is IntVal -> value != 0
            is Str -> when (value.trim().lowercase()) {
                "true", "1", "yes" -> true
                "false", "0", "no" -> false
                else -> null
            }
            else -> null
        }

    val structValue: Map<String, XmlRpcValue>?
        get() = (this as? StructVal)?.members
}

object XmlRpc {
    /** Parse a methodResponse into its single return value. */
    fun parseResponse(data: ByteArray): XmlRpcValue? {
        val root = XmlTree.parse(data) ?: return null
        val valueNode = root.descendants("value").firstOrNull() ?: return null
        return parseValue(valueNode)
    }

    fun parseValue(node: XmlNode): XmlRpcValue? {
        val child = node.children.firstOrNull()
            ?: return XmlRpcValue.Str(node.text)
        return when (child.name) {
            "string" -> XmlRpcValue.Str(child.text)
            "int", "i4" -> child.text.trim().toIntOrNull()
                ?.let { XmlRpcValue.IntVal(it) }
            "boolean" -> when (child.text.trim()) {
                "1", "true" -> XmlRpcValue.BoolVal(true)
                "0", "false" -> XmlRpcValue.BoolVal(false)
                else -> null
            }
            "double" -> child.text.trim().toDoubleOrNull()
                ?.let { XmlRpcValue.DoubleVal(it) }
            "array" -> {
                val dataNode = child.firstChild("data") ?: return null
                val values = dataNode.children("value").mapNotNull { parseValue(it) }
                XmlRpcValue.ArrayVal(values)
            }
            "struct" -> {
                val members = LinkedHashMap<String, XmlRpcValue>()
                for (member in child.children("member")) {
                    val name = member.firstChild("name")?.text ?: continue
                    val valueNode = member.firstChild("value") ?: continue
                    val value = parseValue(valueNode) ?: continue
                    members[name] = value
                }
                XmlRpcValue.StructVal(members)
            }
            "base64", "dateTime.iso8601" -> XmlRpcValue.Str(child.text)
            "nil" -> XmlRpcValue.Str("")
            else -> XmlRpcValue.Str(child.text)
        }
    }
}
