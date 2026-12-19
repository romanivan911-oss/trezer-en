package app.aegis.vault.llm

import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

object LiteRtLmBackend : LlmBackend {
    private val lock = Any()
    private var engine: Engine? = null
    private var loadedPath: String? = null
    private var isWhisperLoaded = false
    @Volatile var lastError: String? = null

    private fun isGgmlWhisper(file: File): Boolean = runCatching {
        FileInputStream(file).use { fis ->
            val hdr = ByteArray(4)
            fis.read(hdr) == 4 && hdr[0] == 0x6c.toByte() && hdr[1] == 0x6d.toByte() && hdr[2] == 0x67.toByte() && hdr[3] == 0x67.toByte()
        }
    }.getOrDefault(false)

    override fun loadModel(path: String): Long = synchronized(lock) {
        val file = File(path)
        if (!file.exists() || !file.isFile) { lastError = "Model file not found"; return -2L }
        if (loadedPath == path && (isWhisperLoaded || engine?.isInitialized() == true)) return file.length()
        unloadLocked()
        if (isGgmlWhisper(file)) {
            val res = GemmaNativeEngine.loadModel(path)
            if (res > 0L) { isWhisperLoaded = true; loadedPath = path; lastError = null; return res }
            lastError = "Whisper load error ($res)"; return res
        }
        return try {
            val cachePath = File(file.parentFile, "cache").apply { mkdirs() }.absolutePath
            val cfg = EngineConfig(modelPath = path, backend = Backend.CPU(), audioBackend = Backend.CPU(), maxNumTokens = 256, cacheDir = cachePath)
            val eng = Engine(cfg); eng.initialize()
            engine = eng; isWhisperLoaded = false; loadedPath = path; lastError = null
            file.length()
        } catch (t: Throwable) {
            unloadLocked(); lastError = "${t.javaClass.simpleName}: ${t.message}"; -10L
        }
    }

    override fun transcribePcm(directBuffer: ByteBuffer, lengthBytes: Int, prompt: String): String = synchronized(lock) {
        if (isWhisperLoaded) return GemmaNativeEngine.transcribePcm(directBuffer, lengthBytes, prompt)
        val eng = engine ?: return ""
        if (lengthBytes <= 0 || directBuffer.capacity() < lengthBytes) return ""
        val pcm = ByteArray(lengthBytes)
        val dup = directBuffer.duplicate(); dup.position(0); dup.limit(lengthBytes); dup.get(pcm)
        for (i in 0 until lengthBytes) directBuffer.put(i, 0)
        val wav = wrapPcm16MonoToWav(pcm, 16_000); pcm.fill(0)
        return try {
            val sys = Contents.of(Content.Text("You are an offline English speech transcriber. Transcribe the audio verbatim in English without commentary."))
            eng.createConversation(ConversationConfig(systemInstruction = sys)).use { conv ->
                conv.sendMessage(Contents.of(Content.AudioBytes(wav), Content.Text(prompt.ifBlank { "Transcribe speech in English." }))).toString().trim()
            }
        } catch (t: Throwable) {
            lastError = "${t.javaClass.simpleName}: ${t.message}"; ""
        } finally { wav.fill(0) }
    }

    override fun unloadModel() = synchronized(lock) { unloadLocked() }
    private fun unloadLocked() {
        if (isWhisperLoaded) { runCatching { GemmaNativeEngine.unloadModel() }; isWhisperLoaded = false }
        runCatching { engine?.close() }; engine = null; loadedPath = null
    }

    private fun wrapPcm16MonoToWav(pcm: ByteArray, sampleRate: Int): ByteArray {
        val out = ByteArrayOutputStream(44 + pcm.size)
        val hdr = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        hdr.put("RIFF".toByteArray(Charsets.US_ASCII)); hdr.putInt(36 + pcm.size)
        hdr.put("WAVEfmt ".toByteArray(Charsets.US_ASCII)); hdr.putInt(16); hdr.putShort(1); hdr.putShort(1)
        hdr.putInt(sampleRate); hdr.putInt(sampleRate * 2); hdr.putShort(2); hdr.putShort(16)
        hdr.put("data".toByteArray(Charsets.US_ASCII)); hdr.putInt(pcm.size)
        out.write(hdr.array()); out.write(pcm); return out.toByteArray()
    }
}
