package app.aegis.vault.whisper

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import kotlin.math.abs

data class ImportOutcome(val ok: Boolean, val warning: String? = null)

object WhisperModelStore {
    private const val DIR = "llm"
    private const val MIN_BYTES = 25L * 1024L * 1024L
    private const val PART_SUFFIX = ".part"

    fun dir(ctx: Context): File =
        File(ctx.noBackupFilesDir, DIR).also { if (!it.isDirectory) it.mkdirs() }

    /** Migrate legacy single whisper.bin to the matching preset file. */
    fun migrateLegacyIfNeeded(ctx: Context) {
        val d = dir(ctx)
        val legacy = File(d, "whisper.bin")
        if (!legacy.isFile || legacy.length() < MIN_BYTES) return
        val targetPreset = WhisperPreset.all().minByOrNull { abs(it.expectedBytes - legacy.length()) } ?: WhisperPreset.BALANCE
        val dst = File(d, targetPreset.fileName)
        if (!dst.exists() && legacy.renameTo(dst)) {
            WhisperPresets.select(ctx, targetPreset)
        }
    }

    fun modelFile(ctx: Context, preset: WhisperPreset): File {
        migrateLegacyIfNeeded(ctx)
        return File(dir(ctx), preset.fileName)
    }

    fun isInstalled(ctx: Context, preset: WhisperPreset): Boolean {
        val f = modelFile(ctx, preset)
        return f.isFile && f.length() >= MIN_BYTES && hasGgmlMagic(f)
    }

    fun sizeBytes(ctx: Context, preset: WhisperPreset): Long =
        modelFile(ctx, preset).takeIf { it.isFile }?.length() ?: 0L

    fun totalBytes(ctx: Context): Long {
        migrateLegacyIfNeeded(ctx)
        return WhisperPreset.all().sumOf { sizeBytes(ctx, it) }
    }

    private fun hasGgmlMagic(f: File): Boolean = runCatching {
        FileInputStream(f).use { ins ->
            val h = ByteArray(4)
            ins.read(h) == 4 && h[0] == 0x6C.toByte() && h[1] == 0x6D.toByte() && h[2] == 0x67.toByte() && h[3] == 0x67.toByte()
        }
    }.getOrDefault(false)

    internal fun copyAndVerifyStream(
        ins: InputStream,
        out: OutputStream?,
        expectedBytes: Long,
        expectedSha256: String,
        wrongModelHint: String,
        totalHint: Long = expectedBytes,
        onProgress: (Long, Long) -> Unit = { _, _ -> }
    ): ImportOutcome {
        val digest = MessageDigest.getInstance("SHA-256")
        var written = 0L
        var magicOk = false
        val buf = ByteArray(1 shl 20)
        var read = ins.read(buf)
        while (read > 0) {
            if (written == 0L && read >= 4) {
                magicOk = buf[0] == 0x6C.toByte() && buf[1] == 0x6D.toByte() && buf[2] == 0x67.toByte() && buf[3] == 0x67.toByte()
            }
            out?.write(buf, 0, read)
            digest.update(buf, 0, read)
            written += read
            if (written > (expectedBytes * 1.05).toLong()) {
                return ImportOutcome(false, "File exceeds maximum allowed size ($wrongModelHint)")
            }
            onProgress(written, if (totalHint > 0) totalHint else written)
            read = ins.read(buf)
        }
        if (!magicOk || written != expectedBytes) {
            return ImportOutcome(false, "Invalid model file: $wrongModelHint")
        }
        if (expectedSha256.isNotEmpty()) {
            val actualHex = digest.digest().joinToString("") { "%02x".format(it) }
            if (!actualHex.equals(expectedSha256, ignoreCase = true)) {
                return ImportOutcome(false, "Model SHA-256 checksum mismatch ($wrongModelHint)")
            }
        }
        return ImportOutcome(true, null)
    }

    fun importFromUri(ctx: Context, preset: WhisperPreset, uri: Uri, onProgress: (Long, Long) -> Unit = { _, _ -> }): ImportOutcome {
        val resolver = ctx.contentResolver
        var total = 0L
        runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) { val idx = c.getColumnIndex(OpenableColumns.SIZE); if (idx >= 0 && !c.isNull(idx)) total = c.getLong(idx) }
            }
        }
        val dst = modelFile(ctx, preset)
        val part = File(dst.parentFile, dst.name + PART_SUFFIX)
        if (part.exists()) part.delete()
        val verifyRes = try {
            resolver.openInputStream(uri)?.use { ins ->
                FileOutputStream(part).use { out ->
                    val r = copyAndVerifyStream(ins, out, preset.expectedBytes, preset.expectedSha256, preset.wrongModelHint, total, onProgress)
                    if (r.ok) out.fd.sync()
                    r
                }
            } ?: return ImportOutcome(false, "Failed to open file")
        } catch (t: Throwable) {
            part.delete()
            return ImportOutcome(false, "Failed to read file")
        }

        if (!verifyRes.ok) {
            part.delete()
            return verifyRes
        }
        if (dst.exists()) dst.delete()
        if (!part.renameTo(dst)) return ImportOutcome(false, "Failed to save model")
        return ImportOutcome(true, null)
    }

    fun delete(ctx: Context, preset: WhisperPreset) {
        val f = modelFile(ctx, preset); f.delete(); File(f.parentFile, f.name + PART_SUFFIX).delete()
    }
}
