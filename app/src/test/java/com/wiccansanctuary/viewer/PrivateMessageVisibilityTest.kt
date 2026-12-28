package com.wiccansanctuary.viewer

import com.wiccansanctuary.viewer.core.ImDedupe
import com.wiccansanctuary.viewer.core.InboundDedupe
import com.wiccansanctuary.viewer.core.Lludp
import com.wiccansanctuary.viewer.core.ViewerState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 0.4.1 regression tests. Live report (0.4.0, Galaxy): the
 * Chat screenshot showed "You -> Myself: Testing Private"
 * but not the delivered "Example Avatar: Testing Private"
 * line, which had been proven exactly once in 0.3.1.
 *
 * Audit result: no drop in the IM path. Outbound is still
 * ImprovedInstantMessage Low 254, dialog 0, with a fresh
 * random 16-byte message ID per send (Circuit.sendIm), and
 * the outbound record is never inserted into the inbound
 * dedupe sets, so the grid's delivered copy of a self IM
 * (same sender, same message ID) is not eaten. The fault
 * was visibility: Private messages sat under the whole
 * Local chat list on one scrolling page and the delivered
 * line was below the fold. These tests pin both halves:
 * delivery shows exactly once, and the newest private
 * lines are in the visible window.
 */
class PrivateMessageVisibilityTest {
    private fun ids() = Lludp.SessionIds(
        agentId = "11111111-2222-3333-4444-555555555555",
        sessionId = "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee",
        circuitCode = 42,
        avatarName = "Example Avatar",
    )

    private fun imId(seed: Int): ByteArray =
        ByteArray(16) { (seed + it).toByte() }

    /**
     * The circuit IM receive gate in miniature: sequence
     * dedupe, then sender+dialog+message-ID dedupe, then
     * decode. Returns the shown private lines.
     */
    private fun receiveIms(
        wires: List<ByteArray>,
        inbound: InboundDedupe = InboundDedupe(),
        imDedupe: ImDedupe = ImDedupe(),
    ): List<String> {
        val lines = mutableListOf<String>()
        for (wire in wires) {
            val packet = Lludp.parseInbound(wire)!!
            assertEquals(Lludp.Frequency.LOW, packet.frequency)
            assertEquals(Lludp.MSG_IMPROVED_IM, packet.messageId)
            if (!inbound.shouldProcess(packet.sequence)) continue
            val im = Lludp.decodeIm(packet.body)
            assertNotNull(im)
            if (!imDedupe.isDuplicate(im!!.fromId, im.dialog, im.imId)) {
                lines.add("${im.fromName}: ${im.text}")
            }
        }
        return lines
    }

    private fun selfImWire(
        sequence: Int,
        text: String,
        id: ByteArray,
        resent: Boolean = false,
    ): ByteArray {
        // The grid delivers a self IM back with the same
        // sender, dialog and message ID we sent.
        val body = Lludp.imBody(
            ids(),
            ids().agentId,
            text,
            Lludp.DIALOG_IM,
            id,
            timestamp = 1_700_000_000,
        )
        val wire = Lludp.packet(
            sequence,
            Lludp.MSG_IMPROVED_IM,
            body,
            reliable = true,
        )
        if (resent) wire[0] = (wire[0].toInt() or Lludp.FLAG_RESENT).toByte()
        return wire
    }

    @Test
    fun improvedInstantMessageIsStillLow254DialogZero() {
        assertEquals(254, Lludp.MSG_IMPROVED_IM)
        assertEquals(0, Lludp.DIALOG_IM)
    }

    @Test
    fun selfImDeliveredCopyWithSameMessageIdShowsExactlyOnce() {
        // Outbound record first, exactly as the Chat tab
        // adds it; it must not suppress the delivered copy.
        val state = ViewerState()
        state.addImLine("You \u2192 Myself: Testing Private")
        assertTrue(state.awaitingSelfDelivery())

        val lines = receiveIms(
            listOf(selfImWire(200, "Testing Private", imId(7))),
        )
        assertEquals(listOf("Example Avatar: Testing Private"), lines)
        lines.forEach { state.addImLine(it) }

        assertEquals(
            listOf(
                "You \u2192 Myself: Testing Private",
                "Example Avatar: Testing Private",
            ),
            state.visibleImLines(),
        )
        assertFalse(state.awaitingSelfDelivery())
    }

    @Test
    fun resentSelfImStillShowsOnce() {
        val lines = receiveIms(
            listOf(
                selfImWire(200, "Testing Private", imId(7)),
                selfImWire(200, "Testing Private", imId(7), resent = true),
                // Same message ID under a new sequence (sim
                // re-queue) is still the same message.
                selfImWire(201, "Testing Private", imId(7)),
            ),
        )
        assertEquals(listOf("Example Avatar: Testing Private"), lines)
    }

    @Test
    fun twoPrivateMessagesSameTextShowTwice() {
        // Each send gets a fresh random message ID, so two
        // identical texts are two real messages.
        val lines = receiveIms(
            listOf(
                selfImWire(200, "Testing Private", imId(7)),
                selfImWire(201, "Testing Private", imId(99)),
            ),
        )
        assertEquals(
            listOf(
                "Example Avatar: Testing Private",
                "Example Avatar: Testing Private",
            ),
            lines,
        )
    }

    @Test
    fun newestPrivateLinesStayInVisibleWindow() {
        val state = ViewerState()
        repeat(20) { state.addChatLine("HUD line $it") }
        state.addImLine("You \u2192 Myself: Testing Private")
        state.addImLine("Example Avatar: Testing Private")
        // However long Local chat grows, the private pair is
        // in the visible private window, in order.
        assertEquals(
            listOf(
                "You \u2192 Myself: Testing Private",
                "Example Avatar: Testing Private",
            ),
            state.visibleImLines(),
        )
        assertEquals(ViewerState.MAX_VISIBLE_LINES, state.visibleChatLines().size)
        assertEquals(20 - ViewerState.MAX_VISIBLE_LINES, state.hiddenChatLineCount())
        assertEquals(0, state.hiddenImLineCount())
        // Full logs are still kept.
        assertEquals(20, state.chatLines().size)
        assertEquals(2, state.imLines().size)
    }

    @Test
    fun visibleWindowKeepsNewestInOrder() {
        val state = ViewerState()
        repeat(10) { state.addImLine("line $it") }
        assertEquals(
            (4..9).map { "line $it" },
            state.visibleImLines(),
        )
        assertEquals(4, state.hiddenImLineCount())
    }

    @Test
    fun waitingNoteOnlyForUndeliveredSelfMessage() {
        val state = ViewerState()
        assertFalse(state.awaitingSelfDelivery())
        state.addImLine("You \u2192 A Friend: hello")
        assertFalse(state.awaitingSelfDelivery())
        state.addImLine("You \u2192 Myself: hello")
        assertTrue(state.awaitingSelfDelivery())
        state.addImLine("Example Avatar: hello")
        assertFalse(state.awaitingSelfDelivery())
        state.logout()
        assertFalse(state.awaitingSelfDelivery())
        assertTrue(state.visibleImLines().isEmpty())
        assertTrue(state.visibleChatLines().isEmpty())
    }
}
