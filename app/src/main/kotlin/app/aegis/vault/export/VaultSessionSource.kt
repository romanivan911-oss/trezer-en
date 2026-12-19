package app.aegis.vault.export

import app.aegis.vault.CommitFile
import app.aegis.vault.CommitResult
import app.aegis.vault.VaultSession

class VaultSessionSource(
    private val session: VaultSession,
    private val listNames: () -> List<String>,
    private val now: () -> Long = { System.currentTimeMillis() }
) : VaultContentSource {
    override fun listNames(): List<String> = listNames.invoke()
    override fun readDecrypted(name: String): ByteArray = session.readFile(name) ?: ByteArray(0)
    override fun writeDecrypted(name: String, bytes: ByteArray): CommitOutcome =
        commitOutcome(listOf(CommitFile(name, formatByte(name), bytes, now())))
    override fun writeBatch(docs: List<Pair<String, ByteArray>>): CommitOutcome =
        if (docs.isEmpty()) CommitOutcome.Ok
        else commitOutcome(docs.map { (n, b) -> CommitFile(n, formatByte(n), b, now()) })

    private fun commitOutcome(files: List<CommitFile>): CommitOutcome = try {
        when (session.commit(files)) {
            is CommitResult.Ok -> CommitOutcome.Ok
            CommitResult.OutOfSpace -> CommitOutcome.OutOfSpace
            CommitResult.Corrupt -> CommitOutcome.Corrupt
        }
    } catch (t: Throwable) {
        CommitOutcome.Failed("Container write failed: ${t.javaClass.simpleName}")
    }

    companion object {
        fun formatByte(name: String): Byte = if (name.endsWith(".md", ignoreCase = true)) 2 else 1
    }
}
