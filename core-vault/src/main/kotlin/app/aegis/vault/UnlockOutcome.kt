package app.aegis.vault

sealed interface UnlockOutcome {
    data class Opened(val session: VaultSession, val seq: Long, val stale: Boolean) : UnlockOutcome
    object InvalidPhrase : UnlockOutcome
    object CorruptContainer : UnlockOutcome
    object DuressTriggered : UnlockOutcome
    object AlreadyWiped : UnlockOutcome
    /** P0-2: the Keystore key/hardware is unavailable — this is NOT a "wrong phrase". */
    object KeystoreUnavailable : UnlockOutcome
}
