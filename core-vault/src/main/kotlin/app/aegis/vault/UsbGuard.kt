package app.aegis.vault

/**
 * P1-6. Decision function for ACTION_USB_STATE: should the session lock.
 * Data-transfer modes only (mtp / ptp / adb / rndis). Charging does not touch the session.
 */
object UsbGuard {
    val DATA_KEYS = listOf("mtp", "ptp", "adb", "rndis")

    fun shouldLock(extras: Map<String, Boolean>): Boolean = DATA_KEYS.any { extras[it] == true }

    /** ADB enabled in Developer options — a separate signal, not a data transfer by itself. */
    fun isAdbEnabled(globalAdbEnabled: Int): Boolean = globalAdbEnabled != 0
}
