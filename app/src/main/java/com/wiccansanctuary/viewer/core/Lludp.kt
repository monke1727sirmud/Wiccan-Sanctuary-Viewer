package com.wiccansanctuary.viewer.core

/**
 * LLUDP packet encode/decode, ported from Emerald Rain's proven
 * protocol core. Header: flags, sequence big-endian, extra-header
 * length. Low messages 0xFFFF0000|id, Medium 0xFF+U16, High one
 * byte. Body integers little-endian. Zerocoding is decoded
 * inbound only, never applied outbound (see packet()).
 * Appended acks are big-endian U32 sequence numbers with the
 * count byte LAST. Every inbound parse is bounds-checked:
 * packets return null and are dropped, never crash.
 */
object Lludp {
    const val FLAG_ZEROCODE: Int = 0x80
    const val FLAG_RELIABLE: Int = 0x40
    const val FLAG_RESENT: Int = 0x20
    const val FLAG_ACK: Int = 0x10

    // PacketAck is a Fixed-frequency message (0xFFFFFFFB in
    // the template): Packets variable block, count byte then
    // U32 packet IDs little-endian. Sent promptly so the sim
    // does not resend reliable chat/IM packets while waiting
    // for acks to piggyback on AgentUpdate (the 0.3.0
    // duplicate-echo fault).
    const val MSG_PACKET_ACK: Int = 0xFFFFFFFB.toInt()

    const val MSG_START_PING_CHECK: Int = 1 // High
    const val MSG_COMPLETE_PING_CHECK: Int = 2 // High
    const val MSG_USE_CIRCUIT_CODE: Int = 3
    const val MSG_AGENT_UPDATE: Int = 4 // High
    // Message numbers verified against the LLUDP message
    // template (message_template.msg): AvatarPickerRequest
    // Low 26, AvatarPickerReply Low 28, ImprovedInstantMessage
    // Low 254. ImprovedInstantMessage was 7 here before 0.2.3;
    // Low 7 is SubscribeLoad, so the sim ignored every IM and
    // friendship dialog we sent, and inbound IMs (Low 254)
    // were dropped as unknown. The self-IM line seen live was
    // only the app's own local record.
    const val MSG_AVATAR_PICKER_REQUEST: Int = 26
    const val MSG_AVATAR_PICKER_REPLY: Int = 28
    const val MSG_IMPROVED_IM: Int = 254
    const val MSG_CHAT_FROM_VIEWER: Int = 80
    const val MSG_AGENT_THROTTLE: Int = 81
    const val MSG_CHAT_FROM_SIMULATOR: Int = 139
    const val MSG_ONLINE: Int = 201
    const val MSG_OFFLINE: Int = 202
    const val MSG_TERMINATE_FRIENDSHIP: Int = 204
    const val MSG_UUID_NAME_REQUEST: Int = 235
    const val MSG_UUID_NAME_REPLY: Int = 236
    const val MSG_COMPLETE_AGENT_MOVEMENT: Int = 249
    const val MSG_AGENT_MOVEMENT_COMPLETE: Int = 250
    const val MSG_LOGOUT_REQUEST: Int = 252
    // Inventory over UDP (0.5.1 fallback when the
    // capability fetch fails): FetchInventoryDescendents
    // Low 277, InventoryDescendents Low 278, verified
    // against the message template.
    const val MSG_FETCH_INVENTORY_DESCENDENTS: Int = 277
    const val MSG_INVENTORY_DESCENDENTS: Int = 278

    const val DIALOG_IM: Int = 0
    const val DIALOG_FRIEND_OFFER: Int = 38
    const val DIALOG_FRIEND_ACCEPT: Int = 39
    const val DIALOG_FRIEND_DECLINE: Int = 40

    /** Text the other person sees with a friendship offer. */
    const val FRIEND_OFFER_MESSAGE: String =
        "Hello! Would you like to be friends?"

    enum class Frequency { HIGH, MEDIUM, LOW, FIXED }

    /** Zerocoding is done by the C++ native core on device. */
    interface ZerocodeCodec {
        fun encode(data: ByteArray): ByteArray
        fun decode(data: ByteArray): ByteArray?
    }

    /** Pure Kotlin codec: fallback and unit-test reference. */
    object KotlinZerocode : ZerocodeCodec {
        override fun encode(data: ByteArray): ByteArray {
            val out = ArrayList<Byte>(data.size)
            var i = 0
            while (i < data.size) {
                if (data[i].toInt() == 0) {
                    var run = 0
                    while (i + run < data.size && data[i + run].toInt() == 0 && run < 255) {
                        run++
                    }
                    out.add(0)
                    out.add(run.toByte())
                    i += run
                } else {
                    out.add(data[i])
                    i++
                }
            }
            return ByteArray(out.size) { out[it] }
        }

        override fun decode(data: ByteArray): ByteArray? {
            val out = ArrayList<Byte>(data.size * 2)
            var i = 0
            while (i < data.size) {
                if (data[i].toInt() == 0) {
                    if (i + 1 >= data.size) return null
                    val run = data[i + 1].toInt() and 0xFF
                    if (run == 0 || out.size + run > 1024 * 1024) return null
                    repeat(run) { out.add(0) }
                    i += 2
                } else {
                    out.add(data[i])
                    i++
                }
            }
            return ByteArray(out.size) { out[it] }
        }
    }

    fun uuidBytes(text: String): ByteArray {
        val hex = text.replace("-", "")
        val out = ByteArray(16)
        if (hex.length != 32) return out
        for (i in 0 until 16) {
            out[i] = hex.substring(i * 2, i * 2 + 2).toIntOrNull(16)?.toByte() ?: 0
        }
        return out
    }

    fun uuidString(bytes: ByteArray, offset: Int = 0): String {
        if (offset < 0 || offset + 16 > bytes.size) return ""
        fun hex(index: Int): String =
            (bytes[offset + index].toInt() and 0xFF).toString(16).padStart(2, '0')
        return buildString {
            for (i in 0 until 16) {
                if (i == 4 || i == 6 || i == 8 || i == 10) append('-')
                append(hex(i))
            }
        }
    }

    fun isUuid(text: String): Boolean =
        text.length == 36 && text.withIndex().all { (i, c) ->
            if (i == 8 || i == 13 || i == 18 || i == 23) {
                c == '-'
            } else {
                c in '0'..'9' || c in 'a'..'f' || c in 'A'..'F'
            }
        }

    private fun var1(data: ByteArray): ByteArray {
        val count = minOf(data.size, 255)
        return byteArrayOf(count.toByte()) + data.copyOf(count)
    }

    private fun var2(data: ByteArray): ByteArray {
        val count = minOf(data.size, 65535)
        return byteArrayOf(
            (count and 0xFF).toByte(),
            ((count shr 8) and 0xFF).toByte(),
        ) + data.copyOf(count)
    }

    private fun le32(value: Int): ByteArray = byteArrayOf(
        (value and 0xFF).toByte(),
        ((value shr 8) and 0xFF).toByte(),
        ((value shr 16) and 0xFF).toByte(),
        ((value shr 24) and 0xFF).toByte(),
    )

    private fun be32(value: Int): ByteArray = byteArrayOf(
        ((value shr 24) and 0xFF).toByte(),
        ((value shr 16) and 0xFF).toByte(),
        ((value shr 8) and 0xFF).toByte(),
        (value and 0xFF).toByte(),
    )

    /**
     * One outbound packet. Acks capped at 255 (count is one
     * byte); the caller keeps the rest for the next packet.
     */
    fun packet(
        sequence: Int,
        messageId: Int,
        body: ByteArray,
        reliable: Boolean = true,
        acks: List<Int> = emptyList(),
        frequency: Frequency = Frequency.LOW,
    ): ByteArray {
        val capped = acks.take(255)
        var flags = if (reliable) FLAG_RELIABLE else 0
        if (capped.isNotEmpty()) flags = flags or FLAG_ACK
        // Outbound packets are NEVER zerocoded, matching Emerald
        // Rain's proven Say. A zerocoded packet carrying a raw
        // appended-ack trailer is mangled by a sim that
        // zero-decodes everything after the header (the trailer's
        // zero bytes become run markers), which can silently drop
        // the packet -- local chat included. Our packets are
        // small; the saving is not worth the risk. Inbound
        // zerocoding is still decoded (parseInbound).
        val payload = when (frequency) {
            Frequency.HIGH -> byteArrayOf((messageId and 0xFF).toByte())
            Frequency.MEDIUM -> byteArrayOf(
                0xFF.toByte(),
                ((messageId shr 8) and 0xFF).toByte(),
                (messageId and 0xFF).toByte(),
            )
            Frequency.LOW -> be32(0xFFFF0000.toInt() or messageId)
            Frequency.FIXED -> be32(messageId)
        } + body
        var out = byteArrayOf(flags.toByte()) + be32(sequence) + byteArrayOf(0) + payload
        if (capped.isNotEmpty()) {
            // Appended acks: big-endian sequence numbers, count
            // byte last (packet layout spec; OpenSim writes them
            // with UIntToBytesBig). Little-endian acks ack the
            // wrong packets and make the sim resend.
            for (ack in capped) out += be32(ack)
            out += capped.size.toByte() // ack count byte last
        }
        return out
    }

    class SessionIds(
        val agentId: String,
        val sessionId: String,
        val circuitCode: Int,
        val avatarName: String,
    )

    fun useCircuitCodeBody(s: SessionIds): ByteArray =
        le32(s.circuitCode) + uuidBytes(s.sessionId) + uuidBytes(s.agentId)

    fun completeAgentMovementBody(s: SessionIds): ByteArray =
        uuidBytes(s.agentId) + uuidBytes(s.sessionId) + le32(s.circuitCode)

    fun logoutBody(s: SessionIds): ByteArray =
        uuidBytes(s.agentId) + uuidBytes(s.sessionId) + le32(0)

    // LLUDP strings are null-terminated and the terminator is
    // included in the variable length (the sim writes chat with
    // StringToBytes256/1024, which append the terminator).
    private fun cstr(text: String): ByteArray =
        text.toByteArray(Charsets.UTF_8) + byteArrayOf(0)

    fun chatBody(s: SessionIds, text: String, channel: Int = 0, chatType: Int = 1): ByteArray =
        uuidBytes(s.agentId) + uuidBytes(s.sessionId) +
            var2(cstr(text)) +
            byteArrayOf(chatType.toByte()) + le32(channel)

    fun imBody(
        s: SessionIds,
        toId: String,
        text: String,
        dialog: Int,
        imId: ByteArray,
        timestamp: Int,
    ): ByteArray {
        var out = uuidBytes(s.agentId) + uuidBytes(s.sessionId)
        out += byteArrayOf(0) // FromGroup
        out += uuidBytes(toId)
        out += le32(0) // ParentEstateID
        out += ByteArray(16) // RegionID
        out += ByteArray(12) // Position
        out += byteArrayOf(0) // Offline
        out += byteArrayOf(dialog.toByte())
        out += if (imId.size == 16) imId else ByteArray(16)
        out += le32(timestamp)
        out += var1(cstr(s.avatarName))
        out += var2(cstr(text))
        out += var2(ByteArray(0)) // BinaryBucket (empty for friendship dialogs)
        // Template trailer: EstateBlock (EstateID U32) and a
        // MetaData variable block (count byte, here zero).
        // Omitting them left the packet truncated for parsers
        // that read the full template.
        out += le32(0) // EstateID
        out += byteArrayOf(0) // MetaData count
        return out
    }

    /**
     * AvatarPickerRequest (Low 26): AgentData AgentID,
     * SessionID, QueryID; Data Name Variable 1. The name is
     * null-terminated with the terminator counted, as the
     * sim's string fields are written.
     */
    fun avatarPickerRequestBody(
        s: SessionIds,
        queryId: String,
        name: String,
    ): ByteArray =
        uuidBytes(s.agentId) + uuidBytes(s.sessionId) +
            uuidBytes(queryId) + var1(cstr(name.trim()))

    /**
     * FetchInventoryDescendents (Low 277): AgentData
     * AgentID, SessionID; InventoryData FolderID, OwnerID,
     * SortOrder S32, FetchFolders BOOL, FetchItems BOOL.
     * The older UDP inventory route OpenSim still answers;
     * used only when the capability fetch fails.
     */
    fun fetchInventoryDescendentsBody(
        s: SessionIds,
        folderId: String,
        ownerId: String,
    ): ByteArray =
        uuidBytes(s.agentId) + uuidBytes(s.sessionId) +
            uuidBytes(folderId) + uuidBytes(ownerId) +
            le32(0) + // SortOrder
            byteArrayOf(1, 1) // FetchFolders, FetchItems

    fun terminateFriendshipBody(s: SessionIds, otherId: String): ByteArray =
        uuidBytes(s.agentId) + uuidBytes(s.sessionId) + uuidBytes(otherId)

    fun uuidNameRequestBody(uuids: List<String>): ByteArray {
        val capped = uuids.take(255)
        var out = byteArrayOf(capped.size.toByte())
        for (uuid in capped) out += uuidBytes(uuid)
        return out
    }

    /**
     * PacketAck body: count byte, then each acked sequence
     * number as a little-endian U32 (template body integers
     * are little-endian; only appended-ack trailers are
     * big-endian). Capped at 255 by the count byte.
     */
    fun packetAckBody(ackIds: List<Int>): ByteArray {
        val capped = ackIds.take(255)
        var out = byteArrayOf(capped.size.toByte())
        for (id in capped) out += le32(id)
        return out
    }

    /** CompletePingCheck reply body: the ping id we were given. */
    fun pingReplyBody(pingId: Int): ByteArray = byteArrayOf(pingId.toByte())

    /**
     * AgentThrottle (Low 81): AgentData AgentID, SessionID,
     * CircuitCode; Throttle GenCounter U32, Throttles
     * Variable 1 holding seven little-endian F32 rates
     * (resend, land, wind, cloud, task, texture, asset).
     * Real viewers send this after CompleteAgentMovement;
     * we never did (found in the 0.4.2 delivery audit), so
     * the sim kept whatever default throttle it chose for
     * this circuit -- including the resend category that
     * carries re-sent reliable packets such as IMs.
     */
    fun agentThrottleBody(s: SessionIds): ByteArray {
        var out = uuidBytes(s.agentId) + uuidBytes(s.sessionId) +
            le32(s.circuitCode)
        out += le32(0) // GenCounter
        val rates = floatArrayOf(
            150_000f, 170_000f, 34_000f, 34_000f,
            446_000f, 446_000f, 220_000f,
        )
        var throttleBytes = ByteArray(0)
        for (rate in rates) throttleBytes += f32le(rate)
        out += var1(throttleBytes)
        return out
    }

    /**
     * Decode a PacketAck body (count byte, then little-endian
     * U32 sequence numbers): the sim acking OUR reliable
     * packets. Malformed/truncated bodies decode to what
     * fits, never throw.
     */
    fun decodePacketAckBody(body: ByteArray): List<Int> {
        if (body.isEmpty()) return emptyList()
        val count = body[0].toInt() and 0xFF
        val out = mutableListOf<Int>()
        var offset = 1
        repeat(count) {
            if (offset + 4 > body.size) return out
            out.add(
                (body[offset].toInt() and 0xFF) or
                    ((body[offset + 1].toInt() and 0xFF) shl 8) or
                    ((body[offset + 2].toInt() and 0xFF) shl 16) or
                    ((body[offset + 3].toInt() and 0xFF) shl 24),
            )
            offset += 4
        }
        return out
    }

    private fun f32le(value: Float): ByteArray =
        le32(if (value.isFinite()) value.toRawBits() else 0)

    /**
     * AgentUpdate (High 4) about once a second: camera only,
     * zero control flags, the avatar does not walk in this stage.
     */
    fun agentUpdateBody(s: SessionIds): ByteArray {
        var out = uuidBytes(s.agentId) + uuidBytes(s.sessionId)
        repeat(6) { out += f32le(0f) } // body+head rotation xyz
        out += byteArrayOf(0) // State
        for (value in floatArrayOf(128f, 128f, 40f)) out += f32le(value) // camera centre
        for (value in floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)) {
            out += f32le(value) // at, left, up
        }
        out += f32le(256f) // far
        out += le32(0) // control flags
        out += byteArrayOf(0) // flags
        return out
    }

    class Inbound(
        val sequence: Int,
        val reliable: Boolean,
        val resent: Boolean,
        val frequency: Frequency,
        val messageId: Int,
        val body: ByteArray,
        // Sequence numbers of OUR reliable packets that the
        // sim appended-acked on this packet (big-endian
        // trailer, count byte last). Empty when no trailer.
        val appendedAcks: List<Int> = emptyList(),
    )

    /** Appended acks are not zerocoded: strip before decode. */
    fun parseInbound(data: ByteArray, codec: ZerocodeCodec = KotlinZerocode): Inbound? {
        if (data.size < 7) return null
        val flags = data[0].toInt() and 0xFF
        val sequence = ((data[1].toInt() and 0xFF) shl 24) or
            ((data[2].toInt() and 0xFF) shl 16) or
            ((data[3].toInt() and 0xFF) shl 8) or
            (data[4].toInt() and 0xFF)
        val offset = 6 + (data[5].toInt() and 0xFF)
        if (offset >= data.size) return null
        var rest = data.copyOfRange(offset, data.size)
        var appendedAcks: List<Int> = emptyList()
        if (flags and FLAG_ACK != 0) {
            // Appended acks: U32 sequence numbers big-endian,
            // count byte last. A count that cannot fit is
            // malformed. These ack OUR reliable packets and
            // drive retransmission (0.4.2); before, they were
            // stripped and thrown away.
            if (rest.isEmpty()) return null
            val count = rest[rest.size - 1].toInt() and 0xFF
            val trailer = 1 + count * 4
            if (trailer >= rest.size) return null
            val trailerStart = rest.size - trailer
            appendedAcks = (0 until count).map { i ->
                val o = trailerStart + i * 4
                ((rest[o].toInt() and 0xFF) shl 24) or
                    ((rest[o + 1].toInt() and 0xFF) shl 16) or
                    ((rest[o + 2].toInt() and 0xFF) shl 8) or
                    (rest[o + 3].toInt() and 0xFF)
            }
            rest = rest.copyOf(trailerStart)
        }
        if (flags and FLAG_ZEROCODE != 0) {
            rest = try {
                codec.decode(rest)
            } catch (_: Exception) {
                null
            } ?: return null
        }
        if (rest.isEmpty()) return null
        val first = rest[0].toInt() and 0xFF
        val frequency: Frequency
        val messageId: Int
        val bodyOffset: Int
        if (first == 0xFF) {
            if (rest.size < 3) return null
            if ((rest[1].toInt() and 0xFF) == 0xFF) {
                if (rest.size < 4) return null
                frequency = Frequency.LOW
                messageId = ((rest[2].toInt() and 0xFF) shl 8) or (rest[3].toInt() and 0xFF)
                bodyOffset = 4
            } else {
                frequency = Frequency.MEDIUM
                messageId = ((rest[1].toInt() and 0xFF) shl 8) or (rest[2].toInt() and 0xFF)
                bodyOffset = 3
            }
        } else {
            frequency = Frequency.HIGH
            messageId = first
            bodyOffset = 1
        }
        return Inbound(
            sequence = sequence,
            reliable = flags and FLAG_RELIABLE != 0,
            resent = flags and FLAG_RESENT != 0,
            frequency = frequency,
            messageId = messageId,
            body = rest.copyOfRange(bodyOffset, rest.size),
            appendedAcks = appendedAcks,
        )
    }

    fun decodePresence(body: ByteArray): List<String> {
        if (body.isEmpty()) return emptyList()
        val count = body[0].toInt() and 0xFF
        val out = mutableListOf<String>()
        var offset = 1
        repeat(count) {
            if (offset + 16 > body.size) return out
            out.add(uuidString(body, offset))
            offset += 16
        }
        return out
    }

    fun decodeUuidNameReply(body: ByteArray): List<Pair<String, String>> {
        if (body.isEmpty()) return emptyList()
        val count = body[0].toInt() and 0xFF
        val out = mutableListOf<Pair<String, String>>()
        var offset = 1
        repeat(count) {
            if (offset + 16 > body.size) return out
            val uid = uuidString(body, offset)
            offset += 16
            if (offset >= body.size) return out
            val firstLen = body[offset].toInt() and 0xFF
            offset += 1
            if (offset + firstLen > body.size) return out
            val first = String(body, offset, firstLen, Charsets.UTF_8)
                .trimEnd('\u0000').trim()
            offset += firstLen
            if (offset >= body.size) return out
            val lastLen = body[offset].toInt() and 0xFF
            offset += 1
            if (offset + lastLen > body.size) return out
            val last = String(body, offset, lastLen, Charsets.UTF_8)
                .trimEnd('\u0000').trim()
            offset += lastLen
            if (first.isNotEmpty()) {
                out.add(uid to if (last.isEmpty()) first else "$first $last")
            }
        }
        return out
    }

    class PickerResult(
        val uuid: String,
        val name: String,
    )

    class PickerReply(
        val agentId: String,
        val queryId: String,
        val results: List<PickerResult>,
    )

    /**
     * AvatarPickerReply (Low 28): AgentData AgentID, QueryID;
     * then a Variable Data block (count byte), each entry
     * AvatarID, FirstName Variable 1, LastName Variable 1.
     * Names may be null-terminated with the terminator counted
     * (the 0.2.2 chat lesson), so terminators are stripped.
     * Any malformed or truncated entry drops the whole reply
     * (null) rather than showing half-parsed names; the search
     * then times out with a plain message. Never throws.
     */
    fun decodeAvatarPickerReply(body: ByteArray): PickerReply? {
        if (body.size < 32 + 1) return null
        val agentId = uuidString(body, 0)
        val queryId = uuidString(body, 16)
        val count = body[32].toInt() and 0xFF
        val out = mutableListOf<PickerResult>()
        var offset = 33
        repeat(count) {
            if (offset + 16 > body.size) return null
            val uid = uuidString(body, offset)
            offset += 16
            if (offset >= body.size) return null
            val firstLen = body[offset].toInt() and 0xFF
            offset += 1
            if (offset + firstLen > body.size) return null
            val first = (decodeUtf8Strict(body, offset, firstLen) ?: return null)
                .trimEnd('\u0000').trim()
            offset += firstLen
            if (offset >= body.size) return null
            val lastLen = body[offset].toInt() and 0xFF
            offset += 1
            if (offset + lastLen > body.size) return null
            val last = (decodeUtf8Strict(body, offset, lastLen) ?: return null)
                .trimEnd('\u0000').trim()
            offset += lastLen
            if (first.isEmpty()) return null
            out.add(
                PickerResult(
                    uid,
                    if (last.isEmpty()) first else "$first $last",
                ),
            )
        }
        return PickerReply(agentId, queryId, out)
    }

    class InstantMessage(
        val fromId: String,
        val fromName: String,
        val toId: String,
        val text: String,
        val dialog: Int,
        val imId: ByteArray,
    )

    fun decodeIm(body: ByteArray): InstantMessage? {
        if (body.size <= 32 + 1 + 16 + 4 + 16 + 12 + 2 + 16 + 4) return null
        val fromId = uuidString(body, 0)
        var offset = 32 + 1
        val toId = uuidString(body, offset)
        offset += 16 + 4 + 16 + 12
        if (offset + 1 >= body.size) return null
        val dialog = body[offset + 1].toInt() and 0xFF
        offset += 2
        if (offset + 16 > body.size) return null
        val imId = body.copyOfRange(offset, offset + 16)
        offset += 16 + 4
        if (offset >= body.size) return null
        val nameLen = body[offset].toInt() and 0xFF
        offset += 1
        if (offset + nameLen + 2 > body.size) return null
        val fromName = String(body, offset, nameLen, Charsets.UTF_8)
            .trimEnd('\u0000')
        offset += nameLen
        val textLen = (body[offset].toInt() and 0xFF) or
            ((body[offset + 1].toInt() and 0xFF) shl 8)
        offset += 2
        if (offset + textLen > body.size) return null
        val text = String(body, offset, textLen, Charsets.UTF_8)
            .trimEnd('\u0000')
        return InstantMessage(fromId, fromName, toId, text, dialog, imId)
    }

    class ChatMessage(
        val fromName: String,
        val sourceType: Int,
        val chatType: Int,
        val text: String,
    )

    /**
     * ChatFromSimulator, strictly validated as in Emerald Rain:
     * a misparsed attachment packet must not become chat.
     */
    fun decodeChat(body: ByteArray): ChatMessage? {
        if (body.size < 1 + 1 + 32 + 3 + 12 + 2) return null
        val nameLen = body[0].toInt() and 0xFF
        if (nameLen == 0 || nameLen > 63 || 1 + nameLen > body.size) return null
        // The sim null-terminates FromName and Message and counts
        // the terminator in the length. Strip it BEFORE the
        // printable-name check: a trailing NUL is not printable,
        // and rejecting it dropped every real chat echo (the
        // 0.2.1 local-chat fault -- Say sent, nothing appeared).
        val fromName = (decodeUtf8Strict(body, 1, nameLen) ?: return null)
            .trimEnd('\u0000')
        if (fromName.isEmpty()) return null
        if (!fromName.all { (it.code in 32 until 127) || it.code == 0xA0 }) return null
        val messageOffset = 1 + nameLen + 32 + 3 + 12
        if (messageOffset + 2 > body.size) return null
        val sourceType = body[messageOffset - 15].toInt() and 0xFF
        val chatType = body[messageOffset - 14].toInt() and 0xFF
        val audible = body[messageOffset - 13].toInt() and 0xFF
        if (sourceType > 2 || chatType > 8 || audible !in intArrayOf(0, 1, 255)) {
            return null
        }
        val messageLen = (body[messageOffset].toInt() and 0xFF) or
            ((body[messageOffset + 1].toInt() and 0xFF) shl 8)
        if (messageLen == 0 || messageLen > 1024 ||
            messageOffset + 2 + messageLen > body.size
        ) {
            return null
        }
        val text = (decodeUtf8Strict(body, messageOffset + 2, messageLen)
            ?: return null).trimEnd('\u0000')
        if (text.isBlank()) return null
        return ChatMessage(fromName, sourceType, chatType, text)
    }

    private fun decodeUtf8Strict(body: ByteArray, offset: Int, length: Int): String? {
        val decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
            .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
        return try {
            decoder.decode(java.nio.ByteBuffer.wrap(body, offset, length)).toString()
        } catch (_: java.nio.charset.CharacterCodingException) {
            null
        }
    }
}
