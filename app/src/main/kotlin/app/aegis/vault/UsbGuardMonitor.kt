package app.aegis.vault

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.provider.Settings
import app.aegis.vault.diagnostics.DiagnosticLog

/**
 * P1-6. Listens to ACTION_USB_STATE and reports that USB switched to a data-transfer mode.
 * Registered for the Activity lifetime; the caller decides when to lock.
 */
class UsbGuardMonitor(private val context: Context, private val onDataMode: () -> Unit) {
    private var receiver: BroadcastReceiver? = null

    fun start() {
        if (receiver != null) return
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                if (intent.action != ACTION_USB_STATE) return
                val extras = HashMap<String, Boolean>()
                for (key in UsbGuard.DATA_KEYS) {
                    if (intent.hasExtra(key)) extras[key] = intent.getBooleanExtra(key, false)
                }
                if (UsbGuard.shouldLock(extras)) {
                    DiagnosticLog.event(DiagnosticLog.Event.USB_DATA_MODE)
                    onDataMode()
                }
            }
        }
        val filter = IntentFilter(ACTION_USB_STATE)
        val ok = runCatching {
            if (Build.VERSION.SDK_INT >= 33) context.registerReceiver(r, filter, Context.RECEIVER_NOT_EXPORTED)
            else @Suppress("UnspecifiedRegisterReceiverFlag") context.registerReceiver(r, filter)
        }.isSuccess
        if (ok) receiver = r
    }

    fun stop() {
        receiver?.let { runCatching { context.unregisterReceiver(it) } }
        receiver = null
    }

    companion object {
        const val ACTION_USB_STATE = "android.hardware.usb.action.USB_STATE"

        fun isAdbEnabled(context: Context): Boolean = runCatching {
            Settings.Global.getInt(context.contentResolver, Settings.Global.ADB_ENABLED, 0) != 0
        }.getOrDefault(false)
    }
}
