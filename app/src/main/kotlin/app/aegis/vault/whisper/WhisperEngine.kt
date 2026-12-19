package app.aegis.vault.whisper

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.util.Log
import app.aegis.vault.LlmEngineState
import java.util.concurrent.Executors

object TrezerWhisper {
    init { System.loadLibrary("gemma") }

    external fun nativeLoad(path: String): Int
    external fun nativeConfigure(minCtx: Int, pad: Int, maxTokensCap: Int, tempInc: Float)
    external fun nativeSetDeviceProfile(maxCtx: Int, threads: Int, flashAttn: Boolean, bestOf: Int)
    external fun nativeLastEncMs(): Long
    external fun nativeLastAudioCtx(): Int
    external fun nativeTranscribe(pcm: ByteArray, sampleRate: Int): String
    external fun nativeSetThreads(threads: Int)
    external fun nativeThreads(): Int
    external fun nativeFree()
}

class WhisperEngine(private val context: Context) {
    private val isDebuggable = (context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "trezer-whisper").also { it.isDaemon = true }
    }

    @Volatile private var state: LlmEngineState = LlmEngineState.NotInstalled
    @Volatile private var loadedPreset: WhisperPreset? = null
    @Volatile private var lastActivityAt: Long = 0L

    fun currentEngineState(): LlmEngineState {
        val preset = WhisperPresets.current(context)
        if (!isModelInstalled(preset)) {
            state = LlmEngineState.NotInstalled
            loadedPreset = null
        } else if (state is LlmEngineState.NotInstalled) {
            state = LlmEngineState.Loading
        }
        return state
    }

    fun loadedPreset(): WhisperPreset? = loadedPreset
    fun isModelInstalled(preset: WhisperPreset = WhisperPresets.current(context)): Boolean =
        WhisperModelStore.isInstalled(context, preset)

    fun preload(onDone: (() -> Unit)? = null) {
        lastActivityAt = SystemClock.elapsedRealtime()
        val preset = WhisperPresets.current(context)
        if (!isModelInstalled(preset)) { state = LlmEngineState.NotInstalled; onDone?.invoke(); return }
        if (state is LlmEngineState.Ready && loadedPreset == preset) { onDone?.invoke(); return }
        state = LlmEngineState.Loading
        worker.execute {
            runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO) }
            val rc = loadLocked(preset)
            main.post { onDone?.invoke() }
            if (isDebuggable) Log.i(TAG, "preload preset=${preset.id} rc=$rc state=$state")
        }
    }

    fun selectPreset(preset: WhisperPreset) {
        WhisperPresets.select(context, preset)
        worker.execute {
            runCatching { TrezerWhisper.nativeFree() }
            loadedPreset = null
            state = if (WhisperModelStore.isInstalled(context, preset)) LlmEngineState.Loading else LlmEngineState.NotInstalled
            if (isDebuggable) Log.i(TAG, "selectPreset ${preset.id}")
        }
    }

    private fun loadLocked(preset: WhisperPreset): Int {
        val prof = WhisperPresets.detect(context)
        if (!prof.isRamSupported) {
            state = LlmEngineState.Unavailable("Insufficient RAM (< 3 GB) for offline speech recognition")
            return -3
        }
        val f = WhisperModelStore.modelFile(context, preset)
        val effectiveMinCtx = preset.minAudioCtx.coerceAtMost(prof.maxAudioCtxCap)
        val bestOf = if (prof.tier >= 3 && preset == WhisperPreset.MAX) 2 else 1
        TrezerWhisper.nativeSetDeviceProfile(prof.maxAudioCtxCap, prof.recommendedThreads, prof.useFlashAttn, bestOf)
        TrezerWhisper.nativeConfigure(effectiveMinCtx, preset.audioCtxPad, preset.maxTokensCap, 0.2f)
        val rc = runCatching { TrezerWhisper.nativeLoad(f.absolutePath) }.getOrElse { -2 }
        state = when (rc) {
            0 -> LlmEngineState.Ready
            -1 -> LlmEngineState.Unavailable("model file not found")
            else -> LlmEngineState.Unavailable("whisper engine failed to load ($rc)")
        }
        if (rc == 0) loadedPreset = preset
        return rc
    }

    fun transcribe(pcm: ByteArray, onResult: (String) -> Unit) {
        lastActivityAt = SystemClock.elapsedRealtime()
        val preset = WhisperPresets.current(context)
        if (!isModelInstalled(preset)) {
            state = LlmEngineState.NotInstalled; pcm.fill(0); main.post { onResult("") }; return
        }
        worker.execute {
            runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO) }
            val t0 = SystemClock.elapsedRealtime()
            if (state !is LlmEngineState.Ready || loadedPreset != preset) {
                val rc = loadLocked(preset)
                if (rc != 0) { pcm.fill(0); main.post { onResult("") }; return@execute }
            }
            val text = try {
                TrezerWhisper.nativeTranscribe(pcm, SAMPLE_RATE)
            } catch (t: Throwable) {
                if (isDebuggable) Log.e(TAG, "nativeTranscribe: ${t.javaClass.simpleName}", t)
                state = LlmEngineState.Unavailable("transcription failed")
                ""
            } finally { pcm.fill(0) }
            val encMs = runCatching { TrezerWhisper.nativeLastEncMs() }.getOrDefault(0L)
            val ctxTok = runCatching { TrezerWhisper.nativeLastAudioCtx() }.getOrDefault(0)
            WhisperPresets.recordSpeed(context, encMs, ctxTok)
            if (isDebuggable) Log.i(TAG, "transcribe ${SystemClock.elapsedRealtime() - t0} ms, preset=${preset.id}")
            main.post { onResult(text) }
        }
    }

    fun onIdleTick(nowMs: Long, idleTimeoutMs: Long = IDLE_TIMEOUT_MS) {
        if (state is LlmEngineState.Ready && lastActivityAt > 0L && nowMs - lastActivityAt >= idleTimeoutMs) {
            if (isDebuggable) Log.i(TAG, "idle timeout reached, freeing whisper model")
            free()
        }
    }

    fun free() {
        lastActivityAt = 0L
        worker.execute {
            runCatching { TrezerWhisper.nativeFree() }
            loadedPreset = null
            state = LlmEngineState.NotInstalled
        }
    }

    companion object {
        private const val TAG = "TrezerWhisper"
        const val SAMPLE_RATE = 16000
        const val IDLE_TIMEOUT_MS = 1_800_000L
    }
}
