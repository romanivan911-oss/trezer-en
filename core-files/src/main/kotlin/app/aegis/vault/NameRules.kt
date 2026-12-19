package app.aegis.vault

import java.nio.charset.StandardCharsets

object NameRules {
    private const val MAX_NAME_LENGTH = 255

    fun validate(name: String) {
        if (name.isEmpty()) {
            throw IllegalArgumentException("File name cannot be empty")
        }
        if (name.all { it == '.' }) {
            throw IllegalArgumentException("File name cannot consist only of dots")
        }
        val utf8Bytes = name.toByteArray(StandardCharsets.UTF_8)
        if (utf8Bytes.size > MAX_NAME_LENGTH) {
            throw IllegalArgumentException("File name exceeds maximum length of $MAX_NAME_LENGTH bytes")
        }
        for (c in name) {
            if (c.code < 0x20 || c.code == 0x7F) {
                throw IllegalArgumentException("File name contains control character")
            }
            if (c == '/' || c == '\\') {
                throw IllegalArgumentException("File name contains forbidden character")
            }
        }
        if (".." in name) {
            throw IllegalArgumentException("File name contains '..'")
        }
    }
}
