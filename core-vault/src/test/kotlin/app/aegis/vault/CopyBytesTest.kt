package app.aegis.vault

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest

class CopyBytesTest {
    @Test
    fun `step 23_19 16 MiB copy is byte-identical sha256 matches and progress reaches 100 percent without overshoot`() {
        val tempFile = File.createTempFile("aegis_copy_16m_", ".bin")
        try {
            val sizeBytes = 16 * 1024 * 1024
            val rng = FixedRandom(12345L)
            tempFile.outputStream().use { fos ->
                repeat(sizeBytes / 65_536) {
                    fos.write(rng.bytes(65_536))
                }
            }

            val expectedBytes = tempFile.readBytes()
            val expectedSha = MessageDigest.getInstance("SHA-256").digest(expectedBytes)

            val out = ByteArrayOutputStream(sizeBytes)
            val progressLog = mutableListOf<Pair<Long, Long>>()
            val res = VaultCopier.copy(tempFile, out) { copied, total ->
                assertTrue(copied in 0..total, "Progress $copied exceeded $total")
                progressLog.add(copied to total)
            }

            assertEquals(sizeBytes.toLong(), res.bytes)
            assertArrayEquals(expectedSha, res.sha256)
            assertArrayEquals(expectedBytes, out.toByteArray())
            assertTrue(progressLog.isNotEmpty())
            assertEquals(sizeBytes.toLong() to sizeBytes.toLong(), progressLog.last())
        } finally {
            tempFile.delete()
        }
    }
}
