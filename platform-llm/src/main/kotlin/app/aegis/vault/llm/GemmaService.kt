package app.aegis.vault.llm

import android.app.ActivityManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.*
import android.provider.OpenableColumns
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.security.MessageDigest

object MemoryBudgetGuard {
    const val SAFETY_HEADROOM_BYTES: Long = 400L * 1024L * 1024L
    fun canLoadModel(availableRamBytes: Long, modelSizeBytes: Long): Boolean =
        modelSizeBytes > 0L && availableRamBytes > 0L && availableRamBytes >= modelSizeBytes + SAFETY_HEADROOM_BYTES
    fun isNativeHeapWithinBudget(availableRamBeforeBytes: Long, nativeHeapBeforeBytes: Long, nativeHeapAfterBytes: Long): Boolean {
        val delta = (nativeHeapAfterBytes - nativeHeapBeforeBytes).coerceAtLeast(0L)
        return availableRamBeforeBytes >= delta + SAFETY_HEADROOM_BYTES
    }
}

sealed interface ModelImportResult {
    data class Ready(val modelFile: File, val sizeBytes: Long, val sha256: String = "") : ModelImportResult
    data class Rejected(val reason: String) : ModelImportResult
}

data class InstalledModelMeta(val sizeBytes: Long, val sha256: String)

object GemmaModelStore {
    private const val MODEL_FILENAME = "gemma4_offline.bin"
    const val MIN_MODEL_BYTES = 25L * 1024L * 1024L
    const val DISK_HEADROOM_BYTES = 100L * 1024L * 1024L
    const val EXPECTED_GEMMA4_E2B_SHA256 = "181938105e0eefd105961417e8da75903eacda102c4fce9ce90f50b97139a63c"
    private const val PREFS_NAME = "trezer_model_meta"

    fun modelFile(noBackupDir: File): File = File(File(noBackupDir, "llm"), MODEL_FILENAME)

    fun isModelInstalled(noBackupDir: File): Boolean {
        val f = modelFile(noBackupDir)
        return f.exists() && f.isFile && f.length() >= MIN_MODEL_BYTES
    }

    fun readInstalledMeta(context: Context): InstalledModelMeta? {
        val f = modelFile(context.noBackupFilesDir)
        if (!isModelInstalled(context.noBackupFilesDir)) return null
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val sha = prefs.getString("sha256", "").orEmpty()
        return InstalledModelMeta(f.length(), sha)
    }

    fun deleteModel(context: Context): Boolean {
        val f = modelFile(context.noBackupFilesDir)
        val part = File(f.parentFile, "$MODEL_FILENAME.part")
        if (part.exists()) part.delete()
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().clear().apply()
        return !f.exists() || f.delete()
    }

    fun importFromUri(context: Context, uri: Uri, onProgress: (Int) -> Unit = {}): ModelImportResult {
        if (Build.SUPPORTED_64_BIT_ABIS.isEmpty()) return ModelImportResult.Rejected("A 64-bit device is required")
        var displayName = ""
        var reportedSize = -1L
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val si = c.getColumnIndex(OpenableColumns.SIZE)
                if (ni >= 0 && !c.isNull(ni)) displayName = c.getString(ni).orEmpty()
                if (si >= 0 && !c.isNull(si)) reportedSize = c.getLong(si)
            }
        }
        if (reportedSize in 0 until MIN_MODEL_BYTES) return ModelImportResult.Rejected("File is too small to be a valid model (< 25 MB)")
        val noBackup = context.noBackupFilesDir
        if (reportedSize > 0L && noBackup.usableSpace < reportedSize + DISK_HEADROOM_BYTES) {
            return ModelImportResult.Rejected("Insufficient free storage space")
        }
        val target = modelFile(noBackup)
        target.parentFile?.mkdirs()
        val part = File(target.parentFile, "$MODEL_FILENAME.part")
        if (part.exists()) part.delete()
        val digest = MessageDigest.getInstance("SHA-256")
        var total = 0L
        var lastPct = -1
        try {
            val input = context.contentResolver.openInputStream(uri) ?: return ModelImportResult.Rejected("Failed to open selected file")
            input.use { stream ->
                FileOutputStream(part).use { fos ->
                    val buf = ByteArray(1024 * 1024)
                    while (true) {
                        val n = stream.read(buf)
                        if (n <= 0) break
                        fos.write(buf, 0, n)
                        digest.update(buf, 0, n)
                        total += n
                        if (reportedSize > 0L) {
                            val pct = ((total * 100L) / reportedSize).toInt().coerceIn(0, 100)
                            if (pct != lastPct) { lastPct = pct; onProgress(pct) }
                        }
                    }
                    fos.flush()
                    fos.fd.sync()
                }
            }
            if (total < MIN_MODEL_BYTES) { part.delete(); return ModelImportResult.Rejected("File is too small to be a valid model (< 25 MB)") }
            val sha256 = digest.digest().joinToString("") { "%02x".format(it) }
            if (displayName.equals("gemma-4-E2B-it.litertlm", ignoreCase = true) && !sha256.equals(EXPECTED_GEMMA4_E2B_SHA256, ignoreCase = true)) {
                part.delete()
                return ModelImportResult.Rejected("SHA-256 checksum mismatch — file is corrupted")
            }
            if (target.exists()) target.delete()
            if (!part.renameTo(target)) { part.delete(); return ModelImportResult.Rejected("Failed to save model file") }
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putString("sha256", sha256).putLong("size", total).apply()
            return ModelImportResult.Ready(target, total, sha256)
        } catch (e: Exception) {
            part.delete()
            return ModelImportResult.Rejected("Model import error")
        }
    }
}

class GemmaService : Service() {
    companion object {
        const val MSG_PING_PID = 1
        const val MSG_TRANSCRIBE = 2
        const val MSG_LOAD_MODEL = 3
        const val KEY_PID = "pid"
        const val KEY_TEXT = "text"
        const val KEY_STATE = "state"
        const val KEY_ERROR = "error"
        const val STATE_NOT_INSTALLED = 0
        const val STATE_LOADING = 1
        const val STATE_READY = 2
        const val STATE_ERROR = 3
    }

    internal var backend: LlmBackend = LiteRtLmBackend
    @Volatile
    private var modelReady: Boolean = false

    private fun queryAvailableRamBytes(): Long {
        val am = getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return 0L
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        return info.availMem
    }

    private fun ensureModelLoaded(): Pair<Int, String?> {
        val file = GemmaModelStore.modelFile(noBackupFilesDir)
        if (!file.exists() || file.length() < GemmaModelStore.MIN_MODEL_BYTES) {
            modelReady = false
            return STATE_NOT_INSTALLED to "Model not installed"
        }
        if (modelReady) return STATE_READY to null
        val availBefore = queryAvailableRamBytes()
        val nativeBefore = Debug.getNativeHeapAllocatedSize()
        val loadedBytes = backend.loadModel(file.absolutePath)
        if (loadedBytes <= 0L) {
            modelReady = false
            return STATE_ERROR to (LiteRtLmBackend.lastError ?: "Engine load error ($loadedBytes)")
        }
        val nativeAfter = Debug.getNativeHeapAllocatedSize()
        if (!MemoryBudgetGuard.isNativeHeapWithinBudget(availBefore, nativeBefore, nativeAfter)) {
            backend.unloadModel()
            modelReady = false
            return STATE_ERROR to "Insufficient free RAM after loading model (400 MB headroom required)"
        }
        modelReady = true
        return STATE_READY to null
    }

    private val workerThread = HandlerThread("trezer-llm-worker").apply { start() }
    private val incomingHandler = object : Handler(workerThread.looper) {
        override fun handleMessage(msg: Message) {
            val replyTo = msg.replyTo ?: return
            when (msg.what) {
                MSG_PING_PID, MSG_LOAD_MODEL -> {
                    val (st, err) = ensureModelLoaded()
                    val reply = Message.obtain(null, msg.what).apply {
                        data = Bundle().apply { putInt(KEY_PID, Process.myPid()); putInt(KEY_STATE, st); if (err != null) putString(KEY_ERROR, err) }
                    }
                    runCatching { replyTo.send(reply) }
                }
                MSG_TRANSCRIBE -> {
                    val (st, err) = ensureModelLoaded()
                    if (st != STATE_READY) {
                        val reply = Message.obtain(null, MSG_TRANSCRIBE).apply {
                            data = Bundle().apply { putInt(KEY_STATE, st); putString(KEY_TEXT, ""); if (err != null) putString(KEY_ERROR, err) }
                        }
                        runCatching { replyTo.send(reply) }
                        return
                    }
                    val shm = msg.data?.getParcelable("shm", SharedMemory::class.java)
                    val len = msg.data?.getInt("len", 0) ?: 0
                    val prompt = msg.data?.getString("prompt").orEmpty()
                    var outText = ""
                    if (shm != null && len > 0) {
                        val mapped = runCatching { shm.mapReadWrite() }.getOrNull()
                        try { if (mapped != null) outText = backend.transcribePcm(mapped, len, prompt) } finally { if (mapped != null) SharedMemory.unmap(mapped); shm.close() }
                    }
                    val errStr = if (outText.isBlank()) LiteRtLmBackend.lastError else null
                    val reply = Message.obtain(null, MSG_TRANSCRIBE).apply { data = Bundle().apply { putInt(KEY_STATE, STATE_READY); putString(KEY_TEXT, outText); if (errStr != null) putString(KEY_ERROR, errStr) } }
                    runCatching { replyTo.send(reply) }
                }
            }
        }
    }

    private val messenger = Messenger(incomingHandler)
    override fun onBind(intent: Intent?): IBinder = messenger.binder
    override fun onDestroy() { backend.unloadModel(); modelReady = false; workerThread.quitSafely(); super.onDestroy() }
}
