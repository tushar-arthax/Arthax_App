package ai.arthax.app.push

import ai.arthax.app.push.WebDialGate.Decision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** A click on Call in the web CRM dials by itself, except where that would do harm. */
class WebDialGateTest {

    private var now = 1_000_000_000L
    private val gate = WebDialGate(clock = { now })

    private fun decide(
        phone: String = "9876543210",
        sentAt: Long? = now,
        canPlaceCalls: Boolean = true,
        lineBusy: Boolean = false,
    ) = gate.decide(phone, sentAt, canPlaceCalls, lineBusy)

    private fun assertAsks(decision: Decision) = assertTrue("$decision", decision is Decision.Ask)

    @Test
    fun `a fresh request is dialled without asking`() {
        assertEquals(Decision.CallNow, decide())
    }

    @Test
    fun `numbers are accepted however the lead has them written`() {
        listOf("+91 98765 43210", "098765-43211", "(022) 2345 6789", "+1.415.555.0100", "\u202A+919876543212\u202C")
            .forEach { assertEquals(it, Decision.CallNow, decide(phone = it)) }
    }

    @Test
    fun `an unknown send time or a slow phone clock does not hold the call up`() {
        assertEquals(Decision.CallNow, decide(sentAt = null))
        assertEquals(Decision.CallNow, decide(phone = "9876543211", sentAt = now + 10 * 60_000))
    }

    @Test
    fun `without the permission or a session it asks`() {
        assertAsks(decide(canPlaceCalls = false))
    }

    @Test
    fun `it never dials over a call in progress`() {
        assertAsks(decide(lineBusy = true))
    }

    @Test
    fun `a request that arrives late asks`() {
        assertEquals(Decision.CallNow, decide(sentAt = now - WebDialGate.MAX_AGE_MILLIS))
        assertAsks(decide(phone = "9876543211", sentAt = now - WebDialGate.MAX_AGE_MILLIS - 1))
    }

    @Test
    fun `codes and things that are not one phone number are never dialled by themselves`() {
        listOf("**21*9876543210#", "*#06#", "112", "", "9876543210 / 9123456780", "9876543210 ext 4")
            .forEach { assertAsks(decide(phone = it)) }
    }

    @Test
    fun `a double click is one call, even once the line is busy with it`() {
        assertEquals(Decision.CallNow, decide())
        now += 1_000
        assertEquals(Decision.Ignore, decide(phone = "+91 98765 43210", lineBusy = true))
    }

    @Test
    fun `a redial after the first call ended goes through`() {
        assertEquals(Decision.CallNow, decide())
        now += WebDialGate.REPEAT_WINDOW_MILLIS
        assertEquals(Decision.CallNow, decide())
    }

    @Test
    fun `another lead straight after is not a repeat`() {
        assertEquals(Decision.CallNow, decide())
        now += 1_000
        assertAsks(decide(phone = "9123456780", lineBusy = true))
        assertEquals(Decision.CallNow, decide(phone = "9123456780"))
    }

    @Test
    fun `asking, or failing to dial, does not swallow the next click`() {
        assertAsks(decide(lineBusy = true))
        assertEquals(Decision.CallNow, decide())
        gate.onNotPlaced()
        assertEquals(Decision.CallNow, decide())
    }
}
