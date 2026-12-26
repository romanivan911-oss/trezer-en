package app.aegis.vault.diagnostics

import android.content.Context
import android.os.Process
import android.os.SystemClock
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object DiagnosticLog {
    private const val MAX_FILE_BYTES = 256L * 1024L
    private const val CURRENT_NAME = "diagnostic.log"
    private const val PREVIOUS_NAME = "diagnostic.log.1"

    enum class Event {
        APP_START,
        ACTIVITY_CREATE, ACTIVITY_START, ACTIVITY_RESUME, ACTIVITY_PAUSE, ACTIVITY_STOP, ACTIVITY_DESTROY,
        SCREEN_WELCOME, SCREEN_PHRASE_REVEAL, SCREEN_PHRASE_CHECK, SCREEN_UNLOCK,
        SCREEN_FILES, SCREEN_EDITOR, SCREEN_BACKUP, SCREEN_SECURITY, SCREEN_PIN_LOCK,
        LOCK_TIMEOUT, LOCK_BACKGROUND, LOCK_MANUAL,
        UNLOCK_START, UNLOCK_SUCCESS, UNLOCK_INVALID_PHRASE, UNLOCK_CORRUPT_CONTAINER,
        UNLOCK_ALREADY_WIPED, UNLOCK_DURESS, UNLOCK_TIMEOUT, UNLOCK_EXCEPTION,
        MIC_PERMISSION_REQUEST, MIC_PERMISSION_GRANTED, MIC_PERMISSION_DENIED,
        MIC_RECORD_START, MIC_RECORD_STOP, MIC_RECORD_ERROR,
        BACKUP_START, BACKUP_SUCCESS, BACKUP_ERROR,
        WIPE_START, WIPE_SUCCESS, WIPE_ERROR,
        NAV_BACK, STATE_INVARIANT_FAILED, UNCAUGHT_EXCEPTION, LOG_EXPORT_REQUEST,
        USB_DATA_MODE, LOCK_USB
    }

    private lateinit var directory: File
    private lateinit var currentFile: File
    private var initialized = false
    private var isDebugBuild = false
    private var previousHandler: Thread.UncaughtExceptionHandler? = null
    private val dateFormat = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSZ", Locale.US)

    @Synchronized
    fun initialize(context: Context) {
        if (initialized) return
        isDebugBuild = (context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
        directory = File(context.applicationContext.filesDir, "diagnostics")
        currentFile = File(directory, CURRENT_NAME)
        initialized = true
        if (!isDebugBuild) return
        installCrashHandler()
        event(Event.APP_START)
    }

    @Synchronized
    fun event(event: Event) { if (initialized) writeLine("EVENT", event.name) }
    @Synchronized fun event(event: Event, code: String) { if (initialized) writeLine("EVENT", "${event.name}\t${safeToken(code)}") }

    @Synchronized
    fun exception(event: Event, throwable: Throwable) {
        if (!initialized) return
        writeLine("ERROR", "${event.name} exception=${safeToken(throwable.javaClass.name)}")
        var current: Throwable? = throwable
        var depth = 0
        while (current != null && depth < 4) {
            for (frame in current.stackTrace.take(32)) {
                writeLine("FRAME", "depth=$depth class=${safeToken(frame.className)} method=${safeToken(frame.methodName)} file=${safeToken(frame.fileName ?: "unknown")} line=${frame.lineNumber}")
            }
            current = current.cause; depth++
        }
    }

    @Synchronized
    fun copyLogFilesTo(destination: File) {
        if (!initialized) return
        event(Event.LOG_EXPORT_REQUEST)
        destination.parentFile?.mkdirs()
        destination.outputStream().buffered().use { out ->
            File(directory, PREVIOUS_NAME).takeIf { it.isFile }?.inputStream()?.buffered()?.use { it.copyTo(out) }
            currentFile.takeIf { it.isFile }?.inputStream()?.buffered()?.use { it.copyTo(out) }
        }
    }

    private fun installCrashHandler() {
        if (previousHandler != null) return
        previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        val delegate = previousHandler
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                synchronized(this) {
                    if (initialized) {
                        writeLine("FATAL", "thread=${safeToken(thread.name)} exception=${safeToken(error.javaClass.name)}")
                        exception(Event.UNCAUGHT_EXCEPTION, error)
                    }
                }
            } catch (_: Throwable) {}
            if (delegate != null) delegate.uncaughtException(thread, error) else Process.killProcess(Process.myPid())
        }
    }

    @Synchronized
    fun wipeAll() {
        runCatching {
            if (::directory.isInitialized && directory.exists()) directory.deleteRecursively()
        }
    }

    private fun writeLine(kind: String, payload: String) {
        if (!isDebugBuild) return
        try {
            if (!directory.exists()) directory.mkdirs()
            if (currentFile.exists() && currentFile.length() >= MAX_FILE_BYTES) rotate()
            val line = "${dateFormat.format(Date())}\t+${SystemClock.elapsedRealtime()}ms\tpid=${Process.myPid()}\t$kind\t$payload\n"
            FileOutputStream(currentFile, true).bufferedWriter(Charsets.UTF_8).use { it.append(line) }
            android.util.Log.i("TrezerDiag", "$kind\t$payload")
            if (currentFile.length() > MAX_FILE_BYTES) rotate()
        } catch (_: Throwable) {}
    }

    private fun rotate() {
        val prev = File(directory, PREVIOUS_NAME)
        if (prev.exists()) prev.delete()
        if (currentFile.exists()) currentFile.renameTo(prev)
    }

    private fun safeToken(v: String): String = v.replace('\t', '_').replace('\n', '_').replace('\r', '_').take(180)
}
