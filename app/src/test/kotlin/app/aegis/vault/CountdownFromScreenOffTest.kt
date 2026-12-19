package app.aegis.vault

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class CountdownFromScreenOffTest {
    @Test
    fun `step 18B_42 countdown starts at screenOff 180s to 0s and pin resets countdown`() {
        var now = 1_000L
        val lc = LockController(myPid = 1, processKiller = { }, clock = { now })
        val dummySession = VaultSession(
            io = object : ChunkIO {
                override fun readChunk(i: Int) = ByteArray(Constants.CHUNK)
                override fun writeChunk(i: Int, b: ByteArray) = Unit
                override fun fsync() = Unit
                override fun size() = 16L * 1024 * 1024
            },
            hb = ByteArray(Constants.HEADER),
            geomHash = ByteArray(32),
            baseNonce = ByteArray(24),
            dek = ByteArray(32) { 7 },
            aead = object : Aead {
                override fun seal(k: ByteArray, n: ByteArray, p: ByteArray, a: ByteArray) = p
                override fun openOrNull(k: ByteArray, n: ByteArray, c: ByteArray, a: ByteArray) = c
                override fun verify(k: ByteArray, n: ByteArray, c: ByteArray, a: ByteArray) = true
            },
            random = FixedRandom(1L),
            allocator = Allocator(16L * 1024 * 1024, emptySet()),
            currentIndex = VaultIndex(emptyList(), emptySet()),
            currentIndexChunks = listOf(1, 2),
            seq = 1L,
            activeSbIsA = true
        )
        lc.onSessionOpened(dummySession, null, now)
        assertEquals(LockState.Unlocked, lc.currentState())

        lc.onScreenOff(now)
        assertEquals(LockState.ScreenLocked, lc.currentState())
        assertEquals(180, lc.remainingCountdownSeconds(now))

        now += 137_000L
        lc.onTick(now)
        assertEquals(LockState.ScreenLocked, lc.currentState())
        assertEquals(43, lc.remainingCountdownSeconds(now))

        lc.onScreenPinVerified(now)
        assertEquals(LockState.Unlocked, lc.currentState())

        lc.onScreenOff(now)
        now += 180_000L
        lc.onTick(now)
        assertEquals(LockState.CryptoLocked, lc.currentState())
        assertEquals(LockReason.CountdownExpired, lc.lastLockReason())
    }
}
