package app.aegis.vault.export

sealed interface CommitOutcome {
    data object Ok : CommitOutcome
    data object OutOfSpace : CommitOutcome
    data object Corrupt : CommitOutcome
    data class Failed(val reason: String) : CommitOutcome

    val isOk: Boolean get() = this is Ok
    fun message(): String = when (this) {
        Ok -> ""
        OutOfSpace -> "Not enough space in container"
        Corrupt -> "Container corrupted — write cancelled"
        is Failed -> reason
    }
}
