package app.aegis.vault

import android.content.*
import android.os.*
import app.aegis.vault.audio.SharedMemoryPcmHolder
import app.aegis.vault.llm.GemmaModelStore
import app.aegis.vault.llm.GemmaService
import java.io.Closeable

class LlmIpcClient(
    private val context: Context,
    private val clock: () -> Long = { SystemClock.elapsedRealtime() },
    private val llmIdleTimeoutMs: Long = LockController.LLM_IDLE_MS,
    private val onKillRemotePid: (Int) -> Unit = { pid -> Process.killProcess(pid) },
    private val onRemotePid: (Int?) -> Unit
) : Closeable {
    private var serviceMessenger: Messenger? = null
    private var activeShm: SharedMemoryPcmHolder? = null
    private var pendingCallback: ((String) -> Unit)? = null
    private var pendingSent = false
    private var bound = false
    private var remotePid: Int? = null
    private var lastActivityMs: Long = 0L
    private val mainHandler = Handler(Looper.getMainLooper())
    private val sendTimeout = Runnable { if (pendingCallback != null && serviceMessenger != null && !pendingSent) finishPending("") }
    private val transcribeTimeout = Runnable { if (pendingCallback != null && pendingSent) finishPending("") }

    @Volatile
    private var engineState: LlmEngineState = if (GemmaModelStore.isModelInstalled(context.noBackupFilesDir)) LlmEngineState.Loading else LlmEngineState.NotInstalled

    fun currentEngineState(): LlmEngineState {
        if (!GemmaModelStore.isModelInstalled(context.noBackupFilesDir)) engineState = LlmEngineState.NotInstalled
        return engineState
    }

    private fun updateStateFromBundle(data: Bundle?) {
        val st = data?.getInt(GemmaService.KEY_STATE, -1) ?: -1
        val err = data?.getString(GemmaService.KEY_ERROR)
        engineState = when (st) {
            GemmaService.STATE_NOT_INSTALLED -> LlmEngineState.NotInstalled
            GemmaService.STATE_LOADING -> LlmEngineState.Loading
            GemmaService.STATE_READY -> LlmEngineState.Ready
            GemmaService.STATE_ERROR -> LlmEngineState.Unavailable(err ?: "Model unavailable")
            else -> engineState
        }
    }

    private val replyMessenger = Messenger(object : Handler(Looper.getMainLooper()) {
        override fun handleMessage(msg: Message) {
            when (msg.what) {
                GemmaService.MSG_PING_PID, GemmaService.MSG_LOAD_MODEL -> {
                    val pid = msg.data?.getInt(GemmaService.KEY_PID)
                    remotePid = pid; if (pid != null) lastActivityMs = clock()
                    updateStateFromBundle(msg.data); onRemotePid(pid)
                    if (engineState is LlmEngineState.Ready) sendPendingIfNeeded()
                }
                GemmaService.MSG_TRANSCRIBE -> {
                    lastActivityMs = clock(); updateStateFromBundle(msg.data)
                    finishPending(msg.data?.getString(GemmaService.KEY_TEXT).orEmpty())
                }
            }
        }
    })

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            serviceMessenger = Messenger(service); lastActivityMs = clock()
            engineState = if (GemmaModelStore.isModelInstalled(context.noBackupFilesDir)) LlmEngineState.Loading else LlmEngineState.NotInstalled
            runCatching { serviceMessenger?.send(Message.obtain(null, GemmaService.MSG_LOAD_MODEL).apply { replyTo = replyMessenger }) }
            sendPendingIfNeeded()
        }
        override fun onServiceDisconnected(name: ComponentName?) {
            serviceMessenger = null; remotePid = null; onRemotePid(null); closeActiveShm()
            engineState = if (GemmaModelStore.isModelInstalled(context.noBackupFilesDir)) LlmEngineState.Loading else LlmEngineState.NotInstalled
            finishPending("")
        }
    }

    fun ensureBound() {
        lastActivityMs = clock()
        if (!GemmaModelStore.isModelInstalled(context.noBackupFilesDir)) { engineState = LlmEngineState.NotInstalled; return }
        if (engineState !is LlmEngineState.Ready) engineState = LlmEngineState.Loading
        if (!bound) bound = context.bindService(Intent(context, GemmaService::class.java), connection, Context.BIND_AUTO_CREATE or Context.BIND_IMPORTANT)
    }

    fun transcribePcmAndWipe(pcmBytes: ByteArray, onResult: (String) -> Unit) {
        lastActivityMs = clock(); finishPending("")
        if (!GemmaModelStore.isModelInstalled(context.noBackupFilesDir)) { engineState = LlmEngineState.NotInstalled; pcmBytes.fill(0); onResult(""); return }
        activeShm = SharedMemoryPcmHolder.fromPcmAndWipeSource(pcmBytes); pendingCallback = onResult; pendingSent = false
        ensureBound(); if (serviceMessenger != null) sendPendingIfNeeded()
        mainHandler.removeCallbacks(sendTimeout); mainHandler.postDelayed(sendTimeout, 30_000L)
    }

    private fun sendPendingIfNeeded() {
        if (pendingSent) return
        val remote = serviceMessenger ?: return; val holder = activeShm ?: return
        if (pendingCallback == null) return
        val msg = Message.obtain(null, GemmaService.MSG_TRANSCRIBE).apply { replyTo = replyMessenger; data = Bundle().apply { putParcelable("shm", holder.sharedMemory); putInt("len", holder.lengthBytes) } }
        pendingSent = true; mainHandler.removeCallbacks(sendTimeout)
        runCatching { remote.send(msg) }.onFailure { finishPending("") }
        mainHandler.removeCallbacks(transcribeTimeout); mainHandler.postDelayed(transcribeTimeout, 60_000L)
    }

    private fun finishPending(text: String) {
        mainHandler.removeCallbacks(sendTimeout); mainHandler.removeCallbacks(transcribeTimeout)
        val cb = pendingCallback; pendingCallback = null; pendingSent = false; closeActiveShm(); cb?.invoke(text)
    }

    fun onIdleTick(nowMs: Long = clock()) { if (pendingCallback != null) { lastActivityMs = nowMs; return }; val pid = remotePid ?: return; if (lastActivityMs > 0L && nowMs - lastActivityMs >= llmIdleTimeoutMs) stopAndKillRemote(pid) }
    fun onModelStorageChanged() { val pid = remotePid; close(); if (pid != null && pid != Process.myPid()) onKillRemotePid(pid) }

    fun onStop() { val pid = remotePid; if (pid != null) stopAndKillRemote(pid) else close() }
    private fun stopAndKillRemote(pid: Int) { close(); if (pid != Process.myPid()) onKillRemotePid(pid) }
    fun closeActiveShm() { val s = activeShm; activeShm = null; s?.close() }
    override fun close() {
        finishPending("")
        if (bound) { runCatching { context.unbindService(connection) }; bound = false }
        serviceMessenger = null; remotePid = null; lastActivityMs = 0L
        engineState = if (GemmaModelStore.isModelInstalled(context.noBackupFilesDir)) LlmEngineState.Loading else LlmEngineState.NotInstalled
        onRemotePid(null)
    }
}
