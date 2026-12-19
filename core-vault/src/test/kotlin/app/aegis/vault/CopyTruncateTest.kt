package app.aegis.vault

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.io.File
import java.io.FileOutputStream

class CopyTruncateTest {
    @Test
    fun `step 23_22 writing to pre-populated target truncates tail completely`() {
        val srcFile = File.createTempFile("aegis_src_small_", ".bin")
        val dstFile = File.createTempFile("aegis_dst_large_", ".bin")
        try {
            val smallData = FixedRandom(111L).bytes(128 * 1024)
            srcFile.writeBytes(smallData)

            dstFile.writeBytes(ByteArray(512 * 1024) { 0xEE.toByte() })

            FileOutputStream(dstFile, false).use { fos ->
                fos.channel.truncate(0L)
                VaultCopier.copy(srcFile, fos)
            }

            assertEquals(smallData.size.toLong(), dstFile.length())
            assertArrayEquals(smallData, dstFile.readBytes())
        } finally {
            srcFile.delete()
            dstFile.delete()
        }
    }
}
