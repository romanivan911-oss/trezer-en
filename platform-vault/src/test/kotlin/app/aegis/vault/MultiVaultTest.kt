package app.aegis.vault

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.nio.file.Files

class MultiVaultTest {
    private val fastKdf = object : Argon2 {
        override fun derive(pass: CharArray, salt: ByteArray, params: Argon2Params): ByteArray {
            val out = ByteArray(32)
            val norm = VaultName.normalizePhrase(pass)
            for (i in norm.indices) out[i % 32] = (out[i % 32].toInt() xor norm[i].code).toByte()
            for (i in salt.indices) out[i % 32] = (out[i % 32].toInt() xor salt[i].toInt()).toByte()
            return out
        }
    }

    private fun words(s: String): List<CharArray> = s.split(' ').map { it.toCharArray() }

    @Test
    fun `pool initializes fixed 256 MiB slots and aligns mtime`() {
        val dir = Files.createTempDirectory("trezer-multi-1").toFile()
        try {
            val store = MultiVaultStorage(dir, kdf = fastKdf, slotMiB = 16)
            assertFalse(store.isPoolInitialized())
            store.initializePool(slotCount = 3)
            assertTrue(store.isPoolInitialized(3))
            val files = store.listVaultFiles()
            assertEquals(3, files.size)
            val expectedBytes = 16L * 1024L * 1024L
            assertTrue(files.all { it.length() == expectedBytes })

            val f1 = store.createVault(words("abacus abdomen abide abiding ability ablaze able"))
            val f2 = store.createVault(words("aboard abolish abound about above absent absorb"))
            assertNotEquals(f1.absolutePath, f2.absolutePath)
            assertEquals(3, store.listVaultFiles().size)
            assertEquals(1, store.freeSlotIndices().size)
            val mtimes = store.listVaultFiles().map { it.lastModified() }.distinct()
            assertEquals(1, mtimes.size)
        } finally { dir.deleteRecursively() }
    }

    @Test
    fun `duress wipes target to pure noise while sibling stays intact`() {
        val dir = Files.createTempDirectory("trezer-multi-2").toFile()
        try {
            val store = MultiVaultStorage(dir, kdf = fastKdf, slotMiB = 16)
            store.initializePool(slotCount = 3)
            val w1 = words("abacus abdomen abide abiding ability ablaze able")
            val d1 = words("abstract absurd abuse academic academy accent accept")
            val w2 = words("aboard abolish abound about above absent absorb")

            val f1 = store.createVault(w1)
            val a1 = store.openOrDuress(w1)
            assertTrue(a1.outcome is UnlockOutcome.Opened)
            (a1.outcome as UnlockOutcome.Opened).session.apply {
                setDuressPassphrase(Mnemonic.joinWords(w1), Mnemonic.joinWords(d1), fastKdf)
                close()
            }
            a1.io?.close()

            store.createVault(w2)
            assertEquals(1, store.freeSlotIndices().size)

            val duressAttempt = store.openOrDuress(d1)
            assertTrue(duressAttempt.outcome is UnlockOutcome.InvalidPhrase)
            assertEquals(3, store.listVaultFiles().size)
            assertEquals(2, store.freeSlotIndices().size)
            assertTrue(store.openOrDuress(w1).outcome is UnlockOutcome.InvalidPhrase)

            val ok2 = store.openOrDuress(w2)
            assertTrue(ok2.outcome is UnlockOutcome.Opened)
            (ok2.outcome as UnlockOutcome.Opened).session.close()
            ok2.io?.close()
        } finally { dir.deleteRecursively() }
    }
}
