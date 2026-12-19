package app.aegis.vault

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.io.File
import java.security.MessageDigest

class WordlistInvariantsTest {
    companion object {
        const val EXPECTED_SHA256 = "045886d25a49be4c6696aa5aeaaf356ae782df44f98143528fdc4c49776a21af"
    }

    @Test
    fun `wordlist_en satisfies all strict invariants and exact sha256`() {
        val stream = Mnemonic::class.java.getResourceAsStream("/wordlist_en.txt")
        assertNotNull(stream, "Resource /wordlist_en.txt must be present")
        assertNull(Mnemonic::class.java.getResourceAsStream("/wordlist_ru.txt"), "Russian wordlist must not be bundled")
        val rawBytes = stream!!.use { it.readBytes() }

        val shaHex = MessageDigest.getInstance("SHA-256")
            .digest(rawBytes)
            .joinToString("") { "%02x".format(it) }
        assertEquals(EXPECTED_SHA256, shaHex, "Wordlist SHA-256 mismatch!")
        assertEquals(28264, rawBytes.size)

        assertFalse(rawBytes.size >= 3 && rawBytes[0] == 0xEF.toByte() && rawBytes[1] == 0xBB.toByte() && rawBytes[2] == 0xBF.toByte())
        assertFalse(rawBytes.contains('\r'.code.toByte()), "File must not contain CR (CRLF)")
        assertEquals('\n'.code.toByte(), rawBytes.last(), "File must end with LF")

        val list = Mnemonic.WORDS_LIST
        assertEquals(4096, list.size)
        assertEquals(list.sorted(), list, "wordlist_en.txt must be sorted alphabetically")

        val report = WordlistValidator.validateExact(list, expectedCount = 4096)
        assertTrue(report.valid, "Validation errors: ${report.errors}")

        for ((idx, w) in list.withIndex()) {
            assertEquals(idx, Mnemonic.indexOf(w.toCharArray()))
            assertEquals(listOf(idx), Mnemonic.resolve(w.toCharArray()))
            assertTrue(idx in Mnemonic.resolve(w.substring(0, 4).toCharArray()))
        }

        val stopFile = listOf(File("scripts/stop-words.txt"), File("../scripts/stop-words.txt")).firstOrNull { it.exists() }
        if (stopFile != null) {
            val stopWords = stopFile.readLines(Charsets.UTF_8).map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
            val hits = list.filter { it in stopWords }
            assertTrue(hits.isEmpty(), "Forbidden stop-words found: $hits")
        }
    }
}
