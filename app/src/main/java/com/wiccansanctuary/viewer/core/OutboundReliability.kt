package com.wiccansanctuary.viewer.core

/**
 * Retransmission for OUR reliable outbound packets.
 *
 * Live fault (0.4.0/0.4.1, Galaxy): a private message to
 * yourself showed the sent line and the waiting note, but
 * the grid's delivered copy never arrived. The 0.4.1 audit
 * called it below-the-fold only; that was incomplete.
 *
 * Audit finding (0.4.2): every reliable packet we sent --
 * ImprovedInstantMessage included -- was a single UDP
 * shot. The reliable flag was set, but inbound acks
 * (appended-ack trailers and PacketAck packets) were
 * stripped/ignored and nothing was ever retransmitted.
 * One lost datagram, in either direction of the IM's
 * round trip, silently ate the delivery while local chat
 * (a different packet that happened to get through) kept
 * working. LLUDP reliability only works if the sender
 * resends unacked packets, keeping the same sequence
 * number and setting the resent flag; the sim's packet
 * archive drops the duplicate if the first copy did land.
 *
 * Pure logic with injected time, so the schedule is
 * unit-tested. Bounded: oldest entries are evicted past
 * [maxTracked], and each packet is resent at most
 * [maxResends] times with doubling delay.
 */
class OutboundReliability(
    private val maxTracked: Int = 512,
    private val maxResends: Int = 6,
    private val firstDelayMs: Long = 800L,
) {
    private class Entry(
        val bytes: ByteArray,
        var lastSentMs: Long,
        var resends: Int,
    )

    private val pending = LinkedHashMap<Int, Entry>()

    /** Remember one reliable packet just sent. */
    @Synchronized
    fun track(sequence: Int, bytes: ByteArray, nowMs: Long) {
        pending[sequence] = Entry(bytes.copyOf(), nowMs, 0)
        while (pending.size > maxTracked) {
            val oldest = pending.keys.iterator()
            oldest.next()
            oldest.remove()
        }
    }

    /** The sim acked these sequence numbers: stop resending. */
    @Synchronized
    fun acknowledge(sequences: Collection<Int>) {
        for (sequence in sequences) pending.remove(sequence)
    }

    fun pendingCount(): Int = synchronized(this) { pending.size }

    /**
     * Packets due for retransmission at [nowMs], resent flag
     * set, same sequence number and body. Calling this
     * records the resend, so the next one waits twice as
     * long. Packets past [maxResends] are given up on and
     * forgotten (the honest waiting wording covers the
     * user-visible side; nothing loops forever).
     */
    @Synchronized
    fun dueResends(nowMs: Long): List<ByteArray> {
        val due = mutableListOf<ByteArray>()
        val iterator = pending.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next().value
            var delay = firstDelayMs
            repeat(entry.resends) { delay *= 2 }
            if (nowMs - entry.lastSentMs < delay) continue
            if (entry.resends >= maxResends) {
                iterator.remove()
                continue
            }
            entry.resends++
            entry.lastSentMs = nowMs
            val resent = entry.bytes.copyOf()
            if (resent.isNotEmpty()) {
                resent[0] = (resent[0].toInt() or
                    Lludp.FLAG_RESENT).toByte()
            }
            due.add(resent)
        }
        return due
    }

    /** New session/circuit or logout: forget everything. */
    @Synchronized
    fun reset() {
        pending.clear()
    }
}
