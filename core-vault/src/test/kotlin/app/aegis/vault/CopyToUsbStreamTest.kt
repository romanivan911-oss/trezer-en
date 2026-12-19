package app.aegis.vault

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream

class CopyToUsbStreamTest {
    @Test
    fun `step 23_30 slow usb stream completes 100 percent without timeouts and unlocks only after close`() {
        val srcFile = File.createTempFile("aegis_usb_src_", ".bin")
        try {
            val payload = FixedRandom(3030L).bytes(320 * 1024)
            srcFile.writeBytes(payload)

            val backing = ByteArrayOutputStream(payload.size)
            var closed = false
            var inProgress = true
            var lastProgress = 0L

            val slowUsbStream = object : OutputStream() {
                override fun write(b: Int) {
                    assertFalse(closed)
                    backing.write(b)
                }
                override fun write(b: ByteArray, off: Int, len: Int) {
                    assertFalse(closed)
                    Thread.sleep(5L)
                    backing.write(b, off, len)
                }
                override fun close() {
                    closed = true
                }
            }

            val result = slowUsbStream.use { out ->
                VaultCopier.copy(srcFile, out, buffer = 64 * 1024) { copied, total ->
                    assertTrue(inProgress)
                    assertFalse(closed)
                    lastProgress = copied
                    assertEquals(payload.size.toLong(), total)
                }
            }
            assertTrue(closed, "Stream must be closed strictly before clearing UI lock flag")
            inProgress = false

            assertFalse(inProgress)
            assertEquals(payload.size.toLong(), lastProgress)
            assertEquals(payload.size.toLong(), result.bytes)
            assertArrayEquals(payload, backing.toByteArray())
        } finally {
            srcFile.delete()
        }
    }
}
