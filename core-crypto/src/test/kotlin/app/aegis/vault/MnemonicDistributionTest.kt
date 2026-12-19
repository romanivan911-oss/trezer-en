package app.aegis.vault

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class MnemonicDistributionTest {
    @Test
    fun `step 20_12 generating 100000 indices hits all 4096 words`() {
        val rng = FixedRandom(20260409L)
        val seenIndices = HashSet<Int>(4096)
        repeat(15_000) {
            val words = Mnemonic.generate(rng)
            for (w in words) {
                val idx = Mnemonic.indexOf(w)
                if (idx >= 0) seenIndices.add(idx)
                w.fill(' ')
            }
        }
        assertEquals(4096, seenIndices.size, "All 4096 wordlist entries must appear across 105,000 generated indices")
    }
}
