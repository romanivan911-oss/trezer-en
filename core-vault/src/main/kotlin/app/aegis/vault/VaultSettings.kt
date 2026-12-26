package app.aegis.vault

import java.nio.charset.StandardCharsets

enum class EditorTextSize(val code: Int, val label: String, val fontSp: Int) {
    SMALL(0, "Small", 14),
    NORMAL(1, "Normal", 17),
    LARGE(2, "Large", 21);
    companion object { fun fromCode(c: Int): EditorTextSize = entries.firstOrNull { it.code == c } ?: NORMAL }
}

enum class ClipboardClearMode(val code: Int, val label: String, val delayMs: Long) {
    IMMEDIATE(0, "Immediately", 0L),
    AFTER_30S(1, "After 30 s", 30_000L),
    NEVER(2, "Never", -1L);
    companion object { fun fromCode(c: Int): ClipboardClearMode = entries.firstOrNull { it.code == c } ?: IMMEDIATE }
}

data class VaultSettings(
    val textSize: EditorTextSize = EditorTextSize.NORMAL,
    val keyVibration: Boolean = true,
    val charCounter: Boolean = true,
    val autoLockMinutes: Int = 3,
    val lockOnScreenOff: Boolean = true,
    val lockOnBackground: Boolean = true,
    val clipboardClear: ClipboardClearMode = ClipboardClearMode.IMMEDIATE,
    val whisperPresetId: String = "max",
    /** P0-1: screen PIN verifier — "v1:<salt hex>:<tag hex>"; the PIN itself is never stored. */
    val pinVerifier: String = "",
    /** Migration only: before v1.1.2 the settings stored a plaintext PIN. */
    val legacyPinCode: String = "",
    /** P1-6: lock the session when USB switches to a data-transfer mode. */
    val usbGuard: Boolean = true
) {
    companion object {
        const val ENTRY_NAME = "__settings"
        const val ENTRY_FORMAT: Byte = 0x7F

        fun encode(s: VaultSettings): ByteArray {
            val mins = if (s.autoLockMinutes in listOf(1, 3, 5)) s.autoLockMinutes else 3
            val raw = listOf(
                "textSize=${s.textSize.code}",
                "keyVibration=${if (s.keyVibration) 1 else 0}",
                "charCounter=${if (s.charCounter) 1 else 0}",
                "autoLockMinutes=$mins",
                "lockOnScreenOff=${if (s.lockOnScreenOff) 1 else 0}",
                "lockOnBackground=${if (s.lockOnBackground) 1 else 0}",
                "clipboardClear=${s.clipboardClear.code}",
                "whisperPresetId=${s.whisperPresetId}",
                "pinVerifier=${s.pinVerifier}",
                "usbGuard=${if (s.usbGuard) 1 else 0}"
            ).joinToString("\n")
            return raw.toByteArray(StandardCharsets.UTF_8)
        }

        fun decode(bytes: ByteArray): VaultSettings {
            if (bytes.isEmpty()) return VaultSettings()
            val map = HashMap<String, String>()
            String(bytes, StandardCharsets.UTF_8).lines().forEach { line ->
                val eq = line.indexOf('=')
                if (eq > 0) map[line.substring(0, eq)] = line.substring(eq + 1)
            }
            val mins = map["autoLockMinutes"]?.toIntOrNull()?.takeIf { it in listOf(1, 3, 5) } ?: 3
            return VaultSettings(
                textSize = EditorTextSize.fromCode(map["textSize"]?.toIntOrNull() ?: 1),
                keyVibration = (map["keyVibration"]?.toIntOrNull() ?: 1) != 0,
                charCounter = (map["charCounter"]?.toIntOrNull() ?: 1) != 0,
                autoLockMinutes = mins,
                lockOnScreenOff = (map["lockOnScreenOff"]?.toIntOrNull() ?: 1) != 0,
                lockOnBackground = (map["lockOnBackground"]?.toIntOrNull() ?: 1) != 0,
                clipboardClear = ClipboardClearMode.fromCode(map["clipboardClear"]?.toIntOrNull() ?: 0),
                whisperPresetId = map["whisperPresetId"]?.takeIf { it.isNotBlank() } ?: "max",
                pinVerifier = map["pinVerifier"] ?: "",
                legacyPinCode = map["pinCode"]?.filter { it in '0'..'9' }?.take(6) ?: "",
                usbGuard = (map["usbGuard"]?.toIntOrNull() ?: 1) != 0
            )
        }
    }
}
