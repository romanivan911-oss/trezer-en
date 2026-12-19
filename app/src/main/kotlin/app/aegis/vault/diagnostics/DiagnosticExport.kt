package app.aegis.vault.diagnostics

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import androidx.core.content.FileProvider
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object DiagnosticExport {
    fun isDebugBuild(context: Context): Boolean =
        (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0

    fun cleanupCache(context: Context) {
        val dir = File(context.cacheDir, "diag_export")
        if (dir.exists()) dir.listFiles()?.forEach { runCatching { it.delete() } }
    }

    fun shareDebugLog(context: Context, onPickerOpen: (Boolean) -> Unit = {}): Result<Unit> = runCatching {
        check(isDebugBuild(context)) { "Log export is only available in debug builds" }
        cleanupCache(context)
        val ts = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val outFile = File(File(context.cacheDir, "diag_export"), "trezer-diag-$ts.log")
        DiagnosticLog.copyLogFilesTo(outFile)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.debug.fileprovider", outFile)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "Trezer Diagnostic Log ($ts)")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        onPickerOpen(true)
        val chooser = Intent.createChooser(send, "Share diagnostic log").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
        outFile.deleteOnExit()
    }
}
