package app.aegis.vault

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class ScreenLockVerifierTest {
    @Test
    fun `step 18V_10 trivial pins are rejected before Argon2id and strong pin is accepted`() {
        val trivial = listOf("000000", "123456", "654321", "111111", "121212", "123123")
        for (p in trivial) {
            assertTrue(ScreenLockVerifier.isTrivialPin(p.toCharArray()), "PIN $p must be rejected as trivial")
        }
        assertFalse(ScreenLockVerifier.isTrivialPin("407318".toCharArray()))

        val verifier = ScreenLockVerifier(random = FixedRandom(18L))
        assertFalse(verifier.setPin("123456".toCharArray()))
        assertFalse(verifier.isConfigured())

        assertTrue(verifier.setPin("407318".toCharArray()))
        assertTrue(verifier.isConfigured())
    }

    @Test
    fun `step 18V_15 9 wrong pin attempts keep verifier alive and 10th wipes and locks`() {
        val verifier = ScreenLockVerifier(random = FixedRandom(19L))
        assertTrue(verifier.setPin("407318".toCharArray()))

        for (attempt in 1..9) {
            val res = verifier.verify("999999".toCharArray())
            assertTrue(res is ScreenLockVerifier.VerifyOutcome.Invalid)
            assertEquals(10 - attempt, (res as ScreenLockVerifier.VerifyOutcome.Invalid).attemptsLeft)
            assertTrue(verifier.isConfigured())
        }

        val tenth = verifier.verify("999999".toCharArray())
        assertEquals(ScreenLockVerifier.VerifyOutcome.TooManyAttemptsLocked, tenth)
        assertFalse(verifier.isConfigured(), "After 10 failed attempts verifier must wipe itself")
    }
}
