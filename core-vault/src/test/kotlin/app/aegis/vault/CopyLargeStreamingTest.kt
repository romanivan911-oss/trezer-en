package app.aegis.vault

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.InputStream
import java.io.OutputStream

class CopyLargeStreamingTest {
    @Test
    fun `step 23_23 streaming 64 MiB uses constant memory without allocating whole file`() {
        val totalSize = 64L * 1024L * 1024L
        val syntheticInput = object : InputStream() {
            private var pos = 0L
            override fun read(): Int = if (pos >= totalSize) -1 else { pos++; 0x5A }
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (pos >= totalSize) return -1
                val n = minOf(len.toLong(), totalSize - pos).toInt()
                b.fill(0x5A, off, off + n)
                pos += n
                return n
            }
        }
        var sinkCount = 0L
        val nullOut = object : OutputStream() {
            override fun write(b: Int) { sinkCount++ }
            override fun write(b: ByteArray, off: Int, len: Int) { sinkCount += len }
        }

        val rt = Runtime.getRuntime()
        System.gc()
        val beforeUsed = rt.totalMemory() - rt.freeMemory()

        val res = VaultCopier.copyStream(syntheticInput, totalSize, nullOut, buffer = 64 * 1024)

        val afterUsed = rt.totalMemory() - rt.freeMemory()
        val deltaMb = (afterUsed - beforeUsed) / (1024 * 1024)
        assertEquals(totalSize, res.bytes)
        assertEquals(totalSize, sinkCount)
        assertTrue(deltaMb < 16, "Streaming 64 MiB must not retain file in heap (growth $deltaMb MiB)")
    }
}
