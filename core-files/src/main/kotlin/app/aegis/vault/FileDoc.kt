package app.aegis.vault


data class FileDoc(
    val id: String,
    val name: String,
    val format: Format,
    val text: String,
    val createdAt: Long,
    val updatedAt: Long
)


enum class Format {
    TXT,
    MD
}
