package app.aegis.vault.whisper

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.security.MessageDigest

class WhisperModelPinningTest {
    @Test
    fun `all presets have valid 64-char sha256 hashes`() {
        for (p in WhisperPreset.all()) {
            assertEquals(64, p.expectedSha256.length, "Preset ${p.id} must have 64-char SHA-256")
            assertTrue(p.expectedSha256.all { it in '0'..'9' || it in 'a'..'f' }, "Preset ${p.id} hash must be lowercase hex")
        }
    }

    @Test
    fun `model with wrong sha256 hash is rejected even if magic and size match`() {
        val payload = ByteArray(1024) { 0x11 }
        payload[0] = 0x6C.toByte()
        payload[1] = 0x6D.toByte()
        payload[2] = 0x67.toByte()
        payload[3] = 0x67.toByte()

        val validSha = MessageDigest.getInstance("SHA-256").digest(payload).joinToString("") { "%02x".format(it) }
        val wrongSha = "0".repeat(64)

        val rejected = WhisperModelStore.copyAndVerifyStream(
            ins = ByteArrayInputStream(payload),
            out = null,
            expectedBytes = payload.size.toLong(),
            expectedSha256 = wrongSha,
            wrongModelHint = "test-model"
        )
        assertFalse(rejected.ok)
        assertTrue(rejected.warning?.contains("SHA-256") == true)

        val accepted = WhisperModelStore.copyAndVerifyStream(
            ins = ByteArrayInputStream(payload),
            out = null,
            expectedBytes = payload.size.toLong(),
            expectedSha256 = validSha,
            wrongModelHint = "test-model"
        )
        assertTrue(accepted.ok)
        assertNull(accepted.warning)
    }
}
