package com.wiccansanctuary.viewer.net

import com.wiccansanctuary.viewer.core.ImDedupe
import com.wiccansanctuary.viewer.core.InboundDedupe
import com.wiccansanctuary.viewer.core.Lludp
import com.wiccansanctuary.viewer.core.Inventory
import com.wiccansanctuary.viewer.core.InventoryContents
import com.wiccansanctuary.viewer.core.Login
import com.wiccansanctuary.viewer.core.UdpInventoryAccumulator
import com.wiccansanctuary.viewer.core.NativeCore
import com.wiccansanctuary.viewer.core.OutboundReliability
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.security.SecureRandom
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The live LLUDP circuit to one simulator. Callbacks run on the
 * receive thread; the UI layer hops to the main thread before
 * touching Compose state. No network address is ever put in a
 * callback string. Malformed packets are dropped, never crash.
 *
 * Threading rule (the 0.2.0 login crash): Android throws
 * NetworkOnMainThreadException for socket work on the main
 * thread, and an uncaught exception on any thread kills the
 * app. So NO socket work ever runs on the caller's thread:
 * every send is queued onto one dedicated send thread (which
 * also keeps sequence numbers and ack order correct), the
 * receive loop contains every exception per packet, and no
 * public method here throws.
 */
class Circuit(
    private val session: Login.Session,
    private val listener: Listener,
) {
    interface Listener {
        fun onChat(message: Lludp.ChatMessage)
        fun onIm(message: Lludp.InstantMessage)
        fun onNames(names: List<Pair<String, String>>)
        fun onPresence(uuid: String, online: Boolean)
        fun onAvatarPickerReply(
            queryId: String,
            results: List<Lludp.PickerResult>,
        )
        fun onStatus(text: String)
    }

    private val ids = session.sessionIds()
    private val codec = NativeCore.zerocodeCodec
    private val lock = Any()
    private var socket: DatagramSocket? = null
    private var address: InetAddress? = null
    private var sequence = 0
    private val acks = ArrayDeque<Int>()

    // Duplicate suppression (0.3.1): one instance per circuit,
    // so a new login/session starts with a clean window. The
    // sim resends reliable packets (same sequence, resent
    // flag) until acked; without this every chat/IM line
    // showed exactly twice on the Galaxy.
    private val inboundDedupe = InboundDedupe()
    private val imDedupe = ImDedupe()
    // Retransmission for our reliable packets (0.4.2): a
    // private message used to be one UDP shot, so one lost
    // datagram silently ate its delivery on the Galaxy.
    private val outboundReliability = OutboundReliability()
    private val ackFlushQueued = AtomicBoolean(false)
    @Volatile private var stopped = false
    @Volatile var connected: Boolean = false
        private set
    private var lastAgentUpdateMs = 0L
    private val random = SecureRandom()
    private val closeStarted = AtomicBoolean(false)
    @Volatile private var lastSendErrorMs = 0L

    // One thread for every UDP send, so callers on the main
    // thread (Chat/Friends buttons, Logout, name requests)
    // only ever enqueue work.
    private val sendExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "WiccanSanctuarySend").apply { isDaemon = true }
    }

    private fun safeStatus(text: String) {
        try {
            listener.onStatus(text)
        } catch (_: Exception) {
            // A listener failure must never crash the circuit.
        }
    }

    /** Blocking connect; run off the main thread. Never throws. */
    fun connect() {
        var udp: DatagramSocket? = null
        try {
            val resolved = InetAddress.getByName(session.simHost)
            udp = DatagramSocket()
            udp.soTimeout = 500
            synchronized(lock) {
                address = resolved
                socket = udp
                stopped = false
            }
            connected = true
            send(Lludp.MSG_USE_CIRCUIT_CODE, Lludp.useCircuitCodeBody(ids))
            send(
                Lludp.MSG_COMPLETE_AGENT_MOVEMENT,
                Lludp.completeAgentMovementBody(ids),
            )
            // Standard viewer handshake step we never sent:
            // tell the sim our inbound throttle rates,
            // including the resend category.
            send(
                Lludp.MSG_AGENT_THROTTLE,
                Lludp.agentThrottleBody(ids),
            )
            val thread = Thread({ receiveLoop() }, "WiccanSanctuaryCircuit")
            thread.isDaemon = true
            thread.start()
            safeStatus("Circuit connected.")
        } catch (_: Exception) {
            connected = false
            try {
                udp?.close()
            } catch (_: Exception) {
                // Nothing useful left to do; the status line
                // below is the diagnostic.
            }
            synchronized(lock) {
                if (socket === udp) socket = null
                address = null
            }
            safeStatus(
                "Logged in, but the circuit could not connect: " +
                    "network error. Chat and friends may not work.",
            )
        }
    }

    /**
     * Queue one packet for the send thread. Safe to call from
     * any thread, including the main thread. Returns false
     * when the circuit is not connected or already closing.
     */
    private fun send(
        messageId: Int,
        body: ByteArray,
        reliable: Boolean = true,
        frequency: Lludp.Frequency = Lludp.Frequency.LOW,
        reportError: Boolean = true,
    ): Boolean {
        if (!connected || stopped) return false
        return try {
            sendExecutor.execute {
                sendNow(messageId, body, reliable, frequency, reportError)
            }
            true
        } catch (_: RejectedExecutionException) {
            false
        }
    }

    /** Runs only on the send thread. Contains every failure. */
    private fun sendNow(
        messageId: Int,
        body: ByteArray,
        reliable: Boolean,
        frequency: Lludp.Frequency,
        reportError: Boolean,
    ) {
        try {
            val udp: DatagramSocket
            val target: InetAddress
            val packetAcks: List<Int>
            val seq: Int
            synchronized(lock) {
                udp = socket ?: return
                target = address ?: return
                sequence++
                seq = sequence
                // At most 255 acks per packet; keep the rest.
                packetAcks = acks.take(255)
                repeat(packetAcks.size) { acks.removeFirst() }
            }
            val bytes = Lludp.packet(
                seq, messageId, body, reliable, packetAcks, frequency,
            )
            udp.send(DatagramPacket(bytes, bytes.size, target, session.simPort))
            if (reliable) {
                outboundReliability.track(
                    seq, bytes, System.currentTimeMillis(),
                )
            }
        } catch (_: Exception) {
            // A failed UDP send must never crash the app. Tell
            // the user the layer, at most once every 30 seconds
            // so AgentUpdate cannot spam the status line.
            if (reportError) {
                val now = System.currentTimeMillis()
                if (now - lastSendErrorMs > 30_000) {
                    lastSendErrorMs = now
                    try {
                        listener.onStatus(
                            "Message could not be sent: network error.",
                        )
                    } catch (_: Exception) {
                        // Listener failure must not kill the send thread.
                    }
                }
            }
        }
    }

    /**
     * Ack reliable inbound packets promptly with a standalone
     * PacketAck instead of waiting for the next outbound
     * packet to piggyback them. AgentUpdate only goes out
     * about once a second, and the sim resends unacked
     * reliable packets sooner than that -- each resend used
     * to display as a duplicate chat/IM line. Coalesced:
     * packets arriving while a flush is queued ride the same
     * PacketAck. Safe from the receive thread; the socket
     * work runs on the send thread. Never throws.
     */
    private fun scheduleAckFlush() {
        if (!connected || stopped) return
        if (!ackFlushQueued.compareAndSet(false, true)) return
        try {
            sendExecutor.execute {
                try {
                    flushAcksNow()
                } finally {
                    ackFlushQueued.set(false)
                    // Acks that arrived during the flush still
                    // need sending; queue one more pass.
                    val pending = synchronized(lock) { acks.isNotEmpty() }
                    if (pending) scheduleAckFlush()
                }
            }
        } catch (_: RejectedExecutionException) {
            ackFlushQueued.set(false)
        }
    }

    /** Runs only on the send thread. Contains every failure. */
    private fun flushAcksNow() {
        try {
            while (true) {
                val udp: DatagramSocket
                val target: InetAddress
                val batch: List<Int>
                val seq: Int
                synchronized(lock) {
                    if (acks.isEmpty()) return
                    udp = socket ?: return
                    target = address ?: return
                    batch = acks.take(255)
                    repeat(batch.size) { acks.removeFirst() }
                    sequence++
                    seq = sequence
                }
                val bytes = Lludp.packet(
                    seq,
                    Lludp.MSG_PACKET_ACK,
                    Lludp.packetAckBody(batch),
                    reliable = false,
                    acks = emptyList(),
                    frequency = Lludp.Frequency.FIXED,
                )
                udp.send(
                    DatagramPacket(bytes, bytes.size, target, session.simPort),
                )
            }
        } catch (_: Exception) {
            // A failed ack send must never crash the app; the
            // sim will resend and dedupe drops the copy, and
            // the next flush retries the ack.
        }
    }

    /** Returns false instead of throwing when not connected. */
    fun sendChat(text: String): Boolean {
        if (!connected) return false
        return send(Lludp.MSG_CHAT_FROM_VIEWER, Lludp.chatBody(ids, text))
    }

    /** Returns false instead of throwing when not connected. */
    fun sendIm(toId: String, text: String, dialog: Int = Lludp.DIALOG_IM): Boolean {
        if (!connected) return false
        val imId = ByteArray(16).also { random.nextBytes(it) }
        val timestamp = (System.currentTimeMillis() / 1000).toInt()
        return send(
            Lludp.MSG_IMPROVED_IM,
            Lludp.imBody(ids, toId, text, dialog, imId, timestamp),
        )
    }

    /**
     * Send a friendship offer (ImprovedInstantMessage dialog
     * 38, empty binary bucket). Returns false instead of
     * throwing when not connected. The other person still
     * has to accept; this only sends the request.
     */
    fun sendFriendRequest(toId: String): Boolean {
        if (!connected) return false
        return sendIm(toId, Lludp.FRIEND_OFFER_MESSAGE, Lludp.DIALOG_FRIEND_OFFER)
    }

    /**
     * Avatar picker search by name (AvatarPickerRequest,
     * Low 26). Returns the QueryID the reply will carry, or
     * null when not connected. Safe from the main thread:
     * the send is queued. Searching sends no friend request.
     */
    fun searchAvatars(name: String): String? {
        if (!connected) return null
        val queryId = java.util.UUID.randomUUID().toString()
        val queued = send(
            Lludp.MSG_AVATAR_PICKER_REQUEST,
            Lludp.avatarPickerRequestBody(ids, queryId, name),
        )
        return if (queued) queryId else null
    }

    // One UDP inventory fetch at a time (0.5.1 fallback):
    // the panel fetches one folder at a time on its own
    // executor, and replies carry no query ID to match on,
    // only the folder ID.
    private val inventoryLock = Any()
    private var pendingInventory: PendingInventory? = null

    private class PendingInventory(val folderId: String) {
        val accumulator = UdpInventoryAccumulator(folderId)
        val done = CountDownLatch(1)
    }

    /**
     * Fetch one folder over UDP (FetchInventoryDescendents
     * Low 277), the older route OpenSim still answers,
     * used only when the capability fetch fails. Blocking;
     * call off the main thread. Waits for the split
     * InventoryDescendents packets to reach the grid's
     * descendent total, or [timeoutMs]; a partial answer
     * is returned as real-but-truncated, no answer as
     * null. Never throws, and no address or ID reaches a
     * user-visible string.
     */
    fun fetchInventoryFolderUdp(
        folderId: String,
        timeoutMs: Long = 12_000L,
    ): InventoryContents? {
        if (!connected || stopped) return null
        val pending = PendingInventory(folderId)
        synchronized(inventoryLock) {
            if (pendingInventory != null) return null
            pendingInventory = pending
        }
        try {
            val queued = send(
                Lludp.MSG_FETCH_INVENTORY_DESCENDENTS,
                Lludp.fetchInventoryDescendentsBody(
                    ids,
                    folderId,
                    session.agentId,
                ),
                reportError = false,
            )
            if (!queued) return null
            val deadline = System.currentTimeMillis() + timeoutMs
            while (!stopped) {
                val remaining = deadline - System.currentTimeMillis()
                if (remaining <= 0) break
                if (pending.done.await(
                        minOf(remaining, 250L),
                        TimeUnit.MILLISECONDS,
                    )
                ) {
                    break
                }
            }
            return synchronized(inventoryLock) {
                pending.accumulator.result()
            }
        } catch (_: Exception) {
            return null
        } finally {
            synchronized(inventoryLock) {
                if (pendingInventory === pending) {
                    pendingInventory = null
                }
            }
        }
    }

    fun terminateFriendship(otherId: String): Boolean {
        if (!connected) return false
        return send(
            Lludp.MSG_TERMINATE_FRIENDSHIP,
            Lludp.terminateFriendshipBody(ids, otherId),
        )
    }

    /**
     * Ask the sim for First/Last names, in batches of 50 so one
     * packet stays well under the MTU. A sim that does not
     * answer leaves those friends as Loading… — no error.
     * Safe to call from the main thread: sends are queued.
     */
    fun requestNames(uuids: List<String>) {
        if (!connected) return
        val unique = uuids.filter { it.isNotEmpty() }.distinct()
        for (batch in unique.chunked(50)) {
            send(
                Lludp.MSG_UUID_NAME_REQUEST,
                Lludp.uuidNameRequestBody(batch),
                reportError = false,
            )
        }
    }

    private fun sendAgentUpdate() {
        if (!connected) return
        synchronized(lock) { lastAgentUpdateMs = System.currentTimeMillis() }
        send(
            Lludp.MSG_AGENT_UPDATE,
            Lludp.agentUpdateBody(ids),
            reliable = false,
            frequency = Lludp.Frequency.HIGH,
            reportError = false,
        )
    }

    /**
     * Queue retransmissions of reliable packets the sim has
     * not acked yet (same sequence, resent flag). Runs on
     * the receive thread; socket work stays on the send
     * thread. Never throws.
     */
    private fun pumpResends() {
        if (!connected || stopped) return
        val due = try {
            outboundReliability.dueResends(System.currentTimeMillis())
        } catch (_: Exception) {
            return
        }
        for (bytes in due) {
            try {
                sendExecutor.execute {
                    try {
                        val udp: DatagramSocket
                        val target: InetAddress
                        synchronized(lock) {
                            udp = socket ?: return@execute
                            target = address ?: return@execute
                        }
                        udp.send(
                            DatagramPacket(
                                bytes, bytes.size, target,
                                session.simPort,
                            ),
                        )
                    } catch (_: Exception) {
                        // A failed resend is retried on the
                        // next schedule step; never crash.
                    }
                }
            } catch (_: RejectedExecutionException) {
                return
            }
        }
    }

    private fun receiveLoop() {
        val buffer = ByteArray(65535)
        while (!stopped) {
            try {
                // AgentUpdate about once a second, so the sim
                // keeps the circuit alive and sends updates.
                val due = synchronized(lock) {
                    System.currentTimeMillis() - lastAgentUpdateMs > 1000
                }
                if (due) sendAgentUpdate()
                pumpResends()
                val udp = synchronized(lock) { socket } ?: break
                val packet = DatagramPacket(buffer, buffer.size)
                try {
                    udp.receive(packet)
                } catch (_: SocketTimeoutException) {
                    continue
                } catch (_: IOException) {
                    if (stopped) break
                    continue
                }
                handle(packet.data.copyOf(packet.length))
            } catch (_: Exception) {
                // One bad packet or callback must never kill
                // the app: drop it and keep receiving.
                if (stopped) break
            }
        }
    }

    private fun handle(data: ByteArray) {
        val packet = try {
            Lludp.parseInbound(data, codec)
        } catch (_: Exception) {
            null
        } ?: return
        if (packet.reliable) {
            synchronized(lock) {
                // Don't let the ack backlog grow without bound
                // while idle: oldest acks are least useful.
                if (acks.size < 2000) acks.addLast(packet.sequence)
            }
            // Ack promptly, duplicates included, so the sim
            // stops resending. Waiting for AgentUpdate to
            // piggyback acks caused exactly one resend -- and
            // one duplicate line -- per reliable packet.
            scheduleAckFlush()
        }
        // Exact re-delivery (same sequence number, usually
        // with the resent flag): already processed once on
        // this circuit, drop it. Identity is the packet, not
        // the text, so saying the same line twice on purpose
        // (two sequence numbers) still shows twice.
        // Acks for OUR reliable packets stop retransmission.
        // They ride appended trailers on any packet and
        // standalone PacketAck packets; both were ignored
        // before 0.4.2. Process them even on a duplicate
        // packet, before the dedupe drop below.
        if (packet.appendedAcks.isNotEmpty()) {
            outboundReliability.acknowledge(packet.appendedAcks)
        }
        if (packet.frequency == Lludp.Frequency.LOW &&
            packet.messageId == (Lludp.MSG_PACKET_ACK and 0xFFFF)
        ) {
            outboundReliability.acknowledge(
                Lludp.decodePacketAckBody(packet.body),
            )
            return
        }
        if (!inboundDedupe.shouldProcess(packet.sequence)) return
        // Frequency matters: High and Low messages can share a
        // number and mean different things.
        when (packet.frequency to packet.messageId) {
            Lludp.Frequency.HIGH to Lludp.MSG_START_PING_CHECK -> {
                if (packet.body.isNotEmpty()) {
                    val pingId = packet.body[0].toInt() and 0xFF
                    send(
                        Lludp.MSG_COMPLETE_PING_CHECK,
                        Lludp.pingReplyBody(pingId),
                        reliable = false,
                        frequency = Lludp.Frequency.HIGH,
                        reportError = false,
                    )
                }
            }
            Lludp.Frequency.LOW to Lludp.MSG_AVATAR_PICKER_REPLY -> {
                // Malformed replies decode to null and drop.
                // The reply is matched to our search by its
                // QueryID (a random UUID only we and the grid
                // know), filtered by the UI search state. The
                // echoed AgentID is NOT required to match: if
                // the grid echoes a different or zero AgentID,
                // dropping on that check would silently eat a
                // real answer (one suspect in the 0.2.3
                // no-answer failure).
                val reply = Lludp.decodeAvatarPickerReply(packet.body)
                if (reply != null) {
                    listener.onAvatarPickerReply(reply.queryId, reply.results)
                }
            }
            Lludp.Frequency.LOW to Lludp.MSG_UUID_NAME_REPLY -> {
                val names = Lludp.decodeUuidNameReply(packet.body)
                if (names.isNotEmpty()) listener.onNames(names)
            }
            Lludp.Frequency.LOW to Lludp.MSG_ONLINE -> {
                for (uid in Lludp.decodePresence(packet.body)) {
                    listener.onPresence(uid, true)
                }
            }
            Lludp.Frequency.LOW to Lludp.MSG_OFFLINE -> {
                for (uid in Lludp.decodePresence(packet.body)) {
                    listener.onPresence(uid, false)
                }
            }
            Lludp.Frequency.LOW to Lludp.MSG_IMPROVED_IM -> {
                // Second layer: the same message ID from the
                // same sender is the same private message,
                // even under a different packet sequence.
                val im = Lludp.decodeIm(packet.body)
                if (im != null &&
                    !imDedupe.isDuplicate(im.fromId, im.dialog, im.imId)
                ) {
                    listener.onIm(im)
                }
            }
            Lludp.Frequency.LOW to Lludp.MSG_CHAT_FROM_SIMULATOR -> {
                Lludp.decodeChat(packet.body)?.let { listener.onChat(it) }
            }
            Lludp.Frequency.LOW to Lludp.MSG_INVENTORY_DESCENDENTS -> {
                // UDP inventory fallback reply (possibly one
                // of several split packets for the folder).
                val contents = Inventory.parseUdpDescendents(packet.body)
                if (contents != null) {
                    synchronized(inventoryLock) {
                        val pending = pendingInventory
                        if (pending != null &&
                            pending.folderId == contents.folderId &&
                            pending.accumulator.add(contents)
                        ) {
                            pending.done.countDown()
                        }
                    }
                }
            }
            Lludp.Frequency.LOW to Lludp.MSG_AGENT_MOVEMENT_COMPLETE -> {
                listener.onStatus("In world.")
            }
            else -> Unit // Everything else is ignored safely.
        }
    }

    /**
     * Idempotent close, safe from the main thread: the
     * LogoutRequest and socket shutdown run on the send
     * thread, in order, never on the caller's thread.
     */
    fun close() {
        if (!closeStarted.compareAndSet(false, true)) return
        // Session over: forget dedupe windows so nothing from
        // this circuit can suppress a packet on the next one.
        inboundDedupe.reset()
        imDedupe.reset()
        outboundReliability.reset()
        val wasConnected = connected
        stopped = true
        connected = false
        try {
            sendExecutor.execute {
                try {
                    if (wasConnected) {
                        sendNow(
                            Lludp.MSG_LOGOUT_REQUEST,
                            Lludp.logoutBody(ids),
                            reliable = false,
                            frequency = Lludp.Frequency.LOW,
                            reportError = false,
                        )
                    }
                } finally {
                    synchronized(lock) {
                        try {
                            socket?.close()
                        } catch (_: Exception) {
                            // Already closed; nothing to report.
                        }
                        socket = null
                        address = null
                        acks.clear()
                    }
                }
            }
        } catch (_: RejectedExecutionException) {
            synchronized(lock) {
                try {
                    socket?.close()
                } catch (_: Exception) {
                    // Already closed; nothing to report.
                }
                socket = null
                address = null
                acks.clear()
            }
        } finally {
            sendExecutor.shutdown()
        }
    }
}
