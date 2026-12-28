package com.wiccansanctuary.viewer.core

/**
 * Inbound duplicate suppression for one LLUDP circuit.
 *
 * Live fault (0.3.0, Galaxy): every grid chat line appeared
 * exactly twice -- one Say showed "You (sent)" once but the
 * grid echo twice, a self private message likewise, and
 * object/HUD local-chat lines repeated exactly. Cause: the
 * sim sends chat/IM reliably and resends (same sequence
 * number, resent flag set) until it sees our ack. Acks only
 * piggybacked on the next outbound packet -- AgentUpdate
 * about once a second -- so the sim resent each reliable
 * packet once before the ack arrived, and nothing here
 * recognised the second copy as the same packet.
 *
 * The fix is packet identity, never message text: each
 * inbound sequence number is processed once per circuit.
 * Saying the same line twice on purpose arrives as two
 * different sequence numbers and still shows twice.
 *
 * The window is bounded (oldest evicted first), so sequence
 * wraparound after 2^32 packets cannot wedge it, and a new
 * circuit/session starts with a fresh instance (reset() is
 * also available). Duplicates must still be acked by the
 * caller so the sim stops resending.
 */
class InboundDedupe(private val windowSize: Int = 2048) {
    private val seen = LinkedHashSet<Int>()

    /**
     * True the first time a sequence number is seen on this
     * circuit, false for an exact re-delivery. Thread-safe:
     * the receive thread is the only caller today, but the
     * lock keeps that from becoming a silent assumption.
     */
    @Synchronized
    fun shouldProcess(sequence: Int): Boolean {
        if (!seen.add(sequence)) return false
        while (seen.size > windowSize) {
            val oldest = seen.iterator()
            oldest.next()
            oldest.remove()
        }
        return true
    }

    /** New session/circuit: forget every sequence number. */
    @Synchronized
    fun reset() {
        seen.clear()
    }
}

/**
 * Second-route IM suppression: if the same private message
 * ever arrives twice under different packet sequence numbers
 * (for example a sim re-queue), the message ID identifies
 * it. Keyed by sender + message ID, bounded like the packet
 * window. An all-zero message ID carries no identity, so it
 * is never deduped here -- packet dedupe still covers the
 * exact re-delivery case.
 */
class ImDedupe(private val windowSize: Int = 512) {
    private val seen = LinkedHashSet<String>()

    /**
     * True when this sender + dialog + message ID was already
     * shown. Dialog is part of the key so a friendship offer
     * and a later accept/decline that reuse an ID are never
     * mistaken for the same message.
     */
    @Synchronized
    fun isDuplicate(fromId: String, dialog: Int, imId: ByteArray): Boolean {
        if (imId.isEmpty() || imId.all { it.toInt() == 0 }) return false
        val key = fromId.lowercase() + ":" + dialog + ":" +
            imId.joinToString("") { "%02x".format(it.toInt() and 0xFF) }
        if (!seen.add(key)) return true
        while (seen.size > windowSize) {
            val oldest = seen.iterator()
            oldest.next()
            oldest.remove()
        }
        return false
    }

    @Synchronized
    fun reset() {
        seen.clear()
    }
}
