package app.aegis.vault

data class VaultFileItem(
    val id: Long,
    val name: String,
    val format: Format,
    val sizeBytes: Long,
    val updatedAt: Long
)

data class VaultFilesState(
    val files: List<VaultFileItem>,
    val usedBytes: Long,
    val capacityBytes: Long,
    val showStaleBanner: Boolean
)

sealed interface FileOpResult {
    data class Success(val seq: Long) : FileOpResult
    data class ValidationError(val reason: String) : FileOpResult
    object OutOfSpace : FileOpResult
    object NotFound : FileOpResult
}

object RenameValidator {
    fun validateRename(oldName: String, newName: String, existingNames: Set<String>): Format? {
        if (oldName !in existingNames) return null
        if (oldName == newName) throw IllegalArgumentException("New name is the same as the current name")
        if (newName in existingNames) throw IllegalArgumentException("A file with this name already exists")
        NameRules.validate(newName)
        return detectFormat(newName)
    }

    fun detectFormat(name: String): Format = when {
        name.lowercase().endsWith(".txt") -> Format.TXT
        name.lowercase().endsWith(".md") -> Format.MD
        else -> throw IllegalArgumentException("Only .txt and .md formats are supported")
    }

    fun formatToByte(format: Format): Byte = if (format == Format.MD) 2.toByte() else 1.toByte()
    fun byteToFormat(code: Byte): Format = if (code.toInt() == 2) Format.MD else Format.TXT
}

class FilesCoordinator(
    private val session: VaultSession,
    private val capacityBytes: Long,
    initialStale: Boolean = false
) {
    private var staleBannerVisible: Boolean = initialStale
    fun dismissStaleBanner() { staleBannerVisible = false }

    fun state(): VaultFilesState {
        val entries = session.listEntries()
        val items = entries.map { e ->
            VaultFileItem(e.id, e.name, RenameValidator.byteToFormat(e.format), e.sizeBytes, e.updatedAt)
        }
        return VaultFilesState(items, entries.sumOf { it.sizeBytes }, capacityBytes, staleBannerVisible)
    }

    fun importDocument(name: String, rawBytes: ByteArray, nowMs: Long): FileOpResult {
        if (name in session.listEntries().map { it.name }) {
            return FileOpResult.ValidationError("A file with this name already exists")
        }
        val format = try {
            NameRules.validate(name)
            RenameValidator.detectFormat(name)
        } catch (e: IllegalArgumentException) {
            return FileOpResult.ValidationError(e.message ?: "Invalid file name")
        }
        try {
            Utf8.decode(rawBytes)
        } catch (e: IllegalArgumentException) {
            return FileOpResult.ValidationError(e.message ?: "File is not valid UTF-8")
        }
        return when (val res = session.commit(listOf(CommitFile(name, RenameValidator.formatToByte(format), rawBytes, nowMs)))) {
            is CommitResult.Ok -> FileOpResult.Success(res.seq)
            CommitResult.OutOfSpace -> FileOpResult.OutOfSpace
            CommitResult.Corrupt -> FileOpResult.ValidationError("Container is corrupted")
        }
    }

    fun createEmpty(name: String, nowMs: Long): FileOpResult = importDocument(name, ByteArray(0), nowMs)

    fun renameDocument(oldName: String, newName: String, nowMs: Long): FileOpResult {
        val existing = session.listEntries().map { it.name }.toSet()
        if (oldName !in existing) return FileOpResult.NotFound
        val newFormat = try {
            RenameValidator.validateRename(oldName, newName, existing) ?: return FileOpResult.NotFound
        } catch (e: IllegalArgumentException) {
            return FileOpResult.ValidationError(e.message ?: "File name validation error")
        }
        val content = session.readFile(oldName) ?: return FileOpResult.NotFound
        return when (val res = session.commit(listOf(CommitFile(newName, RenameValidator.formatToByte(newFormat), content, nowMs)), setOf(oldName))) {
            is CommitResult.Ok -> FileOpResult.Success(res.seq)
            CommitResult.OutOfSpace -> FileOpResult.OutOfSpace
            CommitResult.Corrupt -> FileOpResult.ValidationError("Container is corrupted")
        }
    }

    fun deleteDocument(name: String): FileOpResult {
        if (session.listEntries().none { it.name == name }) return FileOpResult.NotFound
        return when (val res = session.commit(emptyList(), setOf(name))) {
            is CommitResult.Ok -> FileOpResult.Success(res.seq)
            CommitResult.OutOfSpace -> FileOpResult.OutOfSpace
            CommitResult.Corrupt -> FileOpResult.ValidationError("Container is corrupted")
        }
    }
}
