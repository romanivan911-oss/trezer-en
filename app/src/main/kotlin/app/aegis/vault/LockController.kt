package app.aegis.vault

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import app.aegis.vault.diagnostics.DiagnosticLog
import java.io.Closeable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

sealed interface LockState { object CryptoLocked : LockState; object ScreenLocked : LockState; object Unlocked : LockState }
enum class LockReason { Manual, CountdownExpired, ProcessDeath, Restart, Idle, Background, ScreenOff, UsbAttached }
fun interface ProcessKiller { fun killProcess(pid: Int) }

class LockController(
    private val myPid: Int,
    private val processKiller: ProcessKiller,
    private val onClearSearchIndex: () -> Unit = {},
    private val onClearClipboard: () -> Unit = {},
    private val onCloseSharedMemory: () -> Unit = {},
    private val onWipePinVerifier: () -> Unit = { AppScreenLockHolder.wipeIfInitialized() },
    private val clock: () -> Long = { System.nanoTime() / 1_000_000L },
    private val pinIdleTimeoutMs: Long = PIN_IDLE_MS,
    private var cryptoIdleTimeoutMs: Long = CRYPTO_IDLE_MS,
    private val llmIdleTimeoutMs: Long = LLM_IDLE_MS
) {
    companion object {
        const val PIN_IDLE_MS = 30_000L
        const val CRYPTO_IDLE_MS = 180_000L
        const val LLM_IDLE_MS = 1_800_000L
        const val COUNTDOWN_SAVE_BUDGET_MS = 300L
    }
    private var session: VaultSession? = null
    private var ioCloser: Closeable? = null
    private var llmPid: Int? = null
    @Volatile private var state: LockState = LockState.CryptoLocked
    @Volatile private var lockingInProgress: Boolean = false
    @Volatile var isCopyInProgress: Boolean = false
    private var lastReason: LockReason? = null
    private var isForeground: Boolean = true
    private var lockOnScreenOffEnabled: Boolean = true
    private var lockOnBackgroundEnabled: Boolean = true
    private var lastActivityMs: Long = 0L
    private var screenOffAtMs: Long = 0L
    private var lastLlmActivityMs: Long = 0L

    fun currentState(): LockState = if (lockingInProgress) LockState.CryptoLocked else state
    fun lastLockReason(): LockReason? = lastReason
    fun isForegroundNow(): Boolean = isForeground
    fun activeSession(): VaultSession? = session

    fun applyVaultSettings(s: VaultSettings) {
        cryptoIdleTimeoutMs = (s.autoLockMinutes.coerceIn(1, 5)) * 60_000L
        lockOnScreenOffEnabled = s.lockOnScreenOff
        lockOnBackgroundEnabled = s.lockOnBackground
    }

    fun registerLlmProcess(pid: Int?, nowMs: Long = clock()) { llmPid = pid; if (pid != null) lastLlmActivityMs = nowMs }
    fun onLlmActivity(nowMs: Long = clock()) { if (llmPid != null) lastLlmActivityMs = nowMs }
    fun onLlmTick(nowMs: Long = clock()) { val t = llmPid ?: return; if (lastLlmActivityMs > 0L && nowMs - lastLlmActivityMs >= llmIdleTimeoutMs) killLlmProcess(t) }
    private fun killLlmProcess(t: Int) { llmPid = null; lastLlmActivityMs = 0L; if (t != myPid) processKiller.killProcess(t) }

    fun onSessionOpened(newSession: VaultSession, closer: Closeable?, nowMs: Long = clock()) {
        session = newSession; ioCloser = closer; isForeground = true; lastReason = null; lastActivityMs = nowMs; screenOffAtMs = 0L; state = LockState.Unlocked
    }
    fun onUserActivity(nowMs: Long = clock()) { if (session != null && state == LockState.Unlocked && isForeground) { lastActivityMs = nowMs; screenOffAtMs = 0L } }
    fun remainingCountdownSeconds(nowMs: Long = clock()): Int {
        if (session == null || state != LockState.ScreenLocked || screenOffAtMs <= 0L) return 0
        val remMs = (cryptoIdleTimeoutMs - (nowMs - screenOffAtMs)).coerceAtLeast(0L)
        return ((remMs + 999L) / 1000L).toInt().coerceAtMost((cryptoIdleTimeoutMs / 1000L).toInt())
    }
    fun onScreenPinVerified(nowMs: Long = clock()) { if (session != null && state == LockState.ScreenLocked && lastReason == null) { lastActivityMs = nowMs; screenOffAtMs = 0L; state = LockState.Unlocked } }
    fun onTick(nowMs: Long = clock()) {
        if (session == null) return
        if (screenOffAtMs > 0L) { if (nowMs - screenOffAtMs >= cryptoIdleTimeoutMs) lockNow(LockReason.CountdownExpired); return }
        if (!isForeground) return
        val idleMs = nowMs - lastActivityMs
        if (idleMs >= cryptoIdleTimeoutMs) { lockNow(LockReason.CountdownExpired); return }
        if (state == LockState.Unlocked && idleMs >= pinIdleTimeoutMs) { screenOffAtMs = nowMs; state = LockState.ScreenLocked }
    }
    fun onStart(nowMs: Long = clock()) { isForeground = true; if (session != null && screenOffAtMs > 0L) { if (nowMs - screenOffAtMs >= cryptoIdleTimeoutMs) lockNow(LockReason.CountdownExpired) else state = LockState.ScreenLocked } }
    fun onStop(nowMs: Long = clock()) = onBackground(nowMs)
    fun onBackground(nowMs: Long = clock()) { isForeground = false; if (session == null || !lockOnBackgroundEnabled) return; if (screenOffAtMs == 0L) screenOffAtMs = nowMs; state = LockState.ScreenLocked }
    fun onScreenOff(nowMs: Long = clock()) { if (session == null || !lockOnScreenOffEnabled) return; if (screenOffAtMs == 0L) screenOffAtMs = nowMs; state = LockState.ScreenLocked }
    suspend fun onCountdownExpiredWithSave(saveDictationAction: (suspend () -> Unit)? = null) {
        lockingInProgress = true; state = LockState.CryptoLocked
        try { if (saveDictationAction != null && session != null) runCatching { withTimeoutOrNull(COUNTDOWN_SAVE_BUDGET_MS) { withContext(Dispatchers.IO) { saveDictationAction() } } } }
        finally { lockingInProgress = false; lockNow(LockReason.CountdownExpired) }
    }
    fun registerScreenOffReceiver(context: Context): BroadcastReceiver {
        val r = object : BroadcastReceiver() { override fun onReceive(ctx: Context?, intent: Intent?) { if (intent?.action == Intent.ACTION_SCREEN_OFF) onScreenOff(android.os.SystemClock.elapsedRealtime()) } }
        context.registerReceiver(r, IntentFilter(Intent.ACTION_SCREEN_OFF)); return r
    }
    fun unregisterScreenOffReceiver(context: Context, receiver: BroadcastReceiver) { runCatching { context.unregisterReceiver(receiver) } }
    fun onWipeCompleted() = lockNow(LockReason.Manual)
    fun cryptoLock() = lockNow(LockReason.Manual)
    fun lockNow(reason: LockReason) {
        DiagnosticLog.event(when (reason) { LockReason.CountdownExpired, LockReason.Idle -> DiagnosticLog.Event.LOCK_TIMEOUT; LockReason.Background, LockReason.ScreenOff -> DiagnosticLog.Event.LOCK_BACKGROUND; LockReason.UsbAttached -> DiagnosticLog.Event.LOCK_USB; else -> DiagnosticLog.Event.LOCK_MANUAL })
        isCopyInProgress = false; lastReason = reason
        val active = session; session = null; active?.close(); onWipePinVerifier()
        val closer = ioCloser; ioCloser = null; runCatching { closer?.close() }
        onClearSearchIndex(); onClearClipboard(); onCloseSharedMemory()
        if (reason != LockReason.Idle && reason != LockReason.CountdownExpired) { val t = llmPid; if (t != null) killLlmProcess(t) }
        lastActivityMs = 0L; screenOffAtMs = 0L; state = LockState.CryptoLocked
    }
}
