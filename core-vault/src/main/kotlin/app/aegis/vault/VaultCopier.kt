package app.aegis.vault

import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest

data class CopyResult(
    val bytes: Long,
    val sha256: ByteArray
) {
    fun sha256Hex(): String = sha256.joinToString("") { "%02x".format(it) }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CopyResult) return false
        return bytes == other.bytes && sha256.contentEquals(other.sha256)
    }

    override fun hashCode(): Int = 31 * bytes.hashCode() + sha256.contentHashCode()
}

object VaultCopier {
    
    fun copy(
        source: File,
        out: OutputStream,
        buffer: Int = 64 * 1024,
        onProgress: (Long, Long) -> Unit = { _, _ -> }
    ): CopyResult {
        require(buffer > 0) { "Buffer size must be positive" }
        return Vault.withStableFile {
            val totalBytes = source.length()
            FileInputStream(source).use { input ->
                copyStream(input, totalBytes, out, buffer, onProgress)
            }
        }
    }

    fun copyStream(
        input: InputStream,
        totalBytes: Long,
        out: OutputStream,
        buffer: Int = 64 * 1024,
        onProgress: (Long, Long) -> Unit = { _, _ -> }
    ): CopyResult {
        require(buffer > 0) { "Buffer size must be positive" }
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(buffer)
        var copied = 0L
        try {
            onProgress(0L, totalBytes)
            while (true) {
                val read = input.read(buf)
                if (read < 0) break
                if (read == 0) continue
                digest.update(buf, 0, read)
                out.write(buf, 0, read)
                copied += read
                onProgress(copied, totalBytes)
            }
            if (copied == 0L && totalBytes == 0L) {
                onProgress(0L, 0L)
            }
            return CopyResult(bytes = copied, sha256 = digest.digest())
        } finally {
            buf.fill(0)
        }
    }

    fun sha256Stream(input: InputStream, buffer: Int = 64 * 1024): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(buffer)
        try {
            while (true) {
                val read = input.read(buf)
                if (read < 0) break
                if (read > 0) digest.update(buf, 0, read)
            }
            return digest.digest()
        } finally {
            buf.fill(0)
        }
    }
}
