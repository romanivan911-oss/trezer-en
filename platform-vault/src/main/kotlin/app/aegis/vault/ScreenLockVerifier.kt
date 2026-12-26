package app.aegis.vault

import java.security.MessageDigest


class ScreenLockVerifier(
    private val kdf: Argon2 = Argon2id(),
    private val random: RandomSource = Csprng(),
    private val params: Argon2Params = Argon2Params(mKib = 65_536, t = 3, p = 1)
) {
    companion object {
        const val MAX_FAILED_ATTEMPTS = 10

        fun isTrivialPin(pin: CharArray): Boolean {
            if (pin.size != 6) return true
            if (pin.any { it !in '0'..'9' }) return true
            if (pin.all { it == pin[0] }) return true
            if (pin[0] == pin[2] && pin[2] == pin[4] && pin[1] == pin[3] && pin[3] == pin[5]) return true
            if (pin[0] == pin[3] && pin[1] == pin[4] && pin[2] == pin[5]) return true
            val step = pin[1].code - pin[0].code
            if (step == 1 || step == -1) {
                var seq = true
                for (i in 2 until 6) {
                    if (pin[i].code - pin[i - 1].code != step) {
                        seq = false
                        break
                    }
                }
                if (seq) return true
            }
            return false
        }
    }

    private var salt: ByteArray? = null
    private var tag: ByteArray? = null
    private var failedAttempts: Int = 0

    @Synchronized
    fun isConfigured(): Boolean = salt != null && tag != null

    @Synchronized
    fun failedCount(): Int = failedAttempts

    
    @Synchronized
    fun setPin(newPin: CharArray): Boolean {
        if (isTrivialPin(newPin)) return false
        wipeInternal()
        val newSalt = random.bytes(32)
        val newTag = kdf.derive(newPin, newSalt, params)
        salt = newSalt
        tag = newTag
        failedAttempts = 0
        return true
    }

    /** P0-1: export the verifier (salt + Argon2id tag) into container settings. The PIN itself is not exported. */
    @Synchronized
    fun exportVerifier(): String? {
        val s = salt ?: return null
        val g = tag ?: return null
        return PinVerifier.format(s, g)
    }

    /** P0-1: restore the verifier from settings without re-running Argon2id. */
    @Synchronized
    fun restoreVerifier(encoded: String): Boolean {
        val parsed = PinVerifier.parse(encoded) ?: return false
        wipeInternal()
        salt = parsed.first
        tag = parsed.second
        failedAttempts = 0
        return true
    }

    sealed interface VerifyOutcome {
        object Valid : VerifyOutcome
        data class Invalid(val attemptsLeft: Int) : VerifyOutcome
        object TooManyAttemptsLocked : VerifyOutcome
        object NotConfigured : VerifyOutcome
    }

    @Synchronized
    fun verify(candidatePin: CharArray): VerifyOutcome {
        val curSalt = salt
        val curTag = tag
        if (curSalt == null || curTag == null) return VerifyOutcome.NotConfigured
        if (candidatePin.size != 6) {
            failedAttempts++
            return if (failedAttempts >= MAX_FAILED_ATTEMPTS) {
                wipeInternal()
                VerifyOutcome.TooManyAttemptsLocked
            } else {
                VerifyOutcome.Invalid(MAX_FAILED_ATTEMPTS - failedAttempts)
            }
        }
        val computed = kdf.derive(candidatePin, curSalt, params)
        val ok = try {
            MessageDigest.isEqual(computed, curTag)
        } finally {
            computed.fill(0)
        }
        return if (ok) {
            failedAttempts = 0
            VerifyOutcome.Valid
        } else {
            failedAttempts++
            if (failedAttempts >= MAX_FAILED_ATTEMPTS) {
                wipeInternal()
                VerifyOutcome.TooManyAttemptsLocked
            } else {
                VerifyOutcome.Invalid(MAX_FAILED_ATTEMPTS - failedAttempts)
            }
        }
    }

    @Synchronized
    fun wipe() {
        wipeInternal()
    }

    private fun wipeInternal() {
        salt?.fill(0)
        tag?.fill(0)
        salt = null
        tag = null
        failedAttempts = 0
    }
}


object AppScreenLockHolder {
    private var instance: ScreenLockVerifier? = null

    @Synchronized
    fun getOrCreate(): ScreenLockVerifier {
        val cur = instance
        if (cur != null) return cur
        val created = ScreenLockVerifier()
        instance = created
        return created
    }

    @Synchronized
    fun wipeIfInitialized() {
        instance?.wipe()
    }
}
