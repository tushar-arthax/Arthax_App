package ai.arthax.app.push

import ai.arthax.app.core.PhoneNumbers

/**
 * Whether a call asked for from the web CRM is placed straight away.
 *
 * The normal answer is yes: clicking Call on a lead in the browser makes the phone dial,
 * with nothing to tap. Which SIM is Android's decision, not this class's — the only SIM or
 * the default one is used, and the phone shows its own SIM picker when there are two and
 * no default.
 *
 * Because nobody confirms the call any more, the few cases where dialling by itself would
 * do harm still ask, the way every request used to:
 *
 *  - the phone cannot dial for the rep (signed out, or the Phone permission is missing);
 *  - the line is in use — a second call would put a live customer on hold;
 *  - the request is old, because the phone was off or offline when it was made;
 *  - the "number" is not one: a `*` or `#` code changes network settings such as call
 *    forwarding rather than calling anybody.
 *
 * Pure so the rule is unit-tested without a phone.
 */
class WebDialGate(private val clock: () -> Long = System::currentTimeMillis) {

    sealed interface Decision {
        /** Dial, with nothing to tap. */
        data object CallNow : Decision

        /** Show the sheet or the notification; [reason] goes in the activity log. */
        data class Ask(val reason: String) : Decision

        /** The same click again, moments after it was dialled. */
        data object Ignore : Decision
    }

    private var lastKey = ""
    private var lastAt = 0L

    /**
     * [sentAt] is when the push left the server, null when unknown; unknown counts as fresh,
     * as does a time in the future, which only means the phone's clock is behind.
     */
    @Synchronized
    fun decide(phone: String, sentAt: Long?, canPlaceCalls: Boolean, lineBusy: Boolean): Decision {
        val now = clock()
        val key = PhoneNumbers.matchKey(phone)

        // Before the busy check on purpose: the repeat of a double click arrives while the
        // first one is already dialling, and must not be asked about on top of it.
        if (key.isNotEmpty() && key == lastKey && now - lastAt in 0 until REPEAT_WINDOW_MILLIS) {
            return Decision.Ignore
        }

        val reason = when {
            !canPlaceCalls -> "this phone is signed out or the Phone permission is missing"
            !isDiallable(phone) -> "$phone is not an ordinary phone number"
            lineBusy -> "the phone was already on a call"
            sentAt != null && now - sentAt > MAX_AGE_MILLIS -> "the request reached this phone late"
            else -> null
        }
        if (reason != null) return Decision.Ask(reason)

        lastKey = key
        lastAt = now
        return Decision.CallNow
    }

    /** The call was not placed after all, so a repeat of it is not a repeat. */
    @Synchronized
    fun onNotPlaced() {
        lastKey = ""
        lastAt = 0L
    }

    private fun isDiallable(phone: String): Boolean =
        phone.none { it.isLetter() || it == '*' || it == '#' } &&
            phone.count { it in '0'..'9' } in MIN_DIGITS..MAX_DIGITS

    companion object {
        /**
         * Covers a double click and a push delivered twice. Shorter than it takes to dial,
         * hear a busy tone, hang up and click again, so a real redial always goes through.
         */
        const val REPEAT_WINDOW_MILLIS = 8_000L

        /**
         * Past this, whoever clicked has given up waiting, and a phone that starts calling
         * a customer by itself is a surprise rather than an answer.
         */
        const val MAX_AGE_MILLIS = 2L * 60 * 1000

        private const val MIN_DIGITS = 7

        /** The E.164 limit; more means two numbers in one field. */
        private const val MAX_DIGITS = 15
    }
}
