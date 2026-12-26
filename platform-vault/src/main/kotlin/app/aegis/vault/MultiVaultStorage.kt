package app.aegis.vault

import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.concurrent.Executors

class MultiVaultStorage(
    val dir: File,
    private val kdf: Argon2 = Argon2id(),
    private val aead: Aead = XChaCha20Poly1305(),
    private val random: RandomSource = Csprng(),
    val keyProvider: PoolKeyProvider = SoftwarePoolKeyProvider(ByteArray(32) { (it + 1).toByte() }),
    val slotMiB: Int = Constants.POOL_SLOT_MIB
) {
    var onDuressWipe: (() -> Unit)? = null
    private val activeWipes = java.util.concurrent.atomic.AtomicInteger(0)
    fun awaitPendingWipes() { while (activeWipes.get() > 0) Thread.sleep(10L) }

    private val bgWipeExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "trezer-pool-wipe").also { it.isDaemon = true }
    }

    fun listVaultFiles(): List<File> {
        val all = dir.listFiles() ?: return emptyList()
        return all.filter { it.isFile && it.name.endsWith(".bin") && !it.name.endsWith(".tmp") }
            .sortedBy { it.name }
    }

    fun isPoolInitialized(expectedSlots: Int = 0): Boolean {
        val files = listVaultFiles()
        if (files.isEmpty()) return false
        if (expectedSlots > 0 && files.size < expectedSlots) return false
        val targetBytes = slotMiB.toLong() * 1024L * 1024L
        return files.all { it.length() >= targetBytes }
    }

    fun initializePool(slotCount: Int = Constants.DEFAULT_POOL_SLOTS, onProgress: (Int) -> Unit = {}) {
        if (!dir.exists()) dir.mkdirs()
        val targetBytes = slotMiB.toLong() * 1024L * 1024L
        val existing = listVaultFiles().toMutableList()
        while (existing.size < slotCount) {
            val hex = random.bytes(8).joinToString("") { "%02x".format(it) }
            val f = File(dir, "$hex.bin")
            if (!f.exists()) { f.createNewFile(); existing.add(f) }
        }
        val files = listVaultFiles().take(slotCount)
        val totalChunksPerFile = (targetBytes / Constants.CHUNK).toInt()
        val totalAllChunks = (files.size * totalChunksPerFile).coerceAtLeast(1)
        var doneChunks = 0
        for (file in files) {
            val curLen = file.length()
            val startChunk = (curLen / Constants.CHUNK).toInt()
            doneChunks += startChunk.coerceAtMost(totalChunksPerFile)
            if (curLen < targetBytes) {
                RandomAccessFile(file, "rw").use { raf ->
                    raf.seek(startChunk.toLong() * Constants.CHUNK)
                    for (ci in startChunk until totalChunksPerFile) {
                        raf.write(random.bytes(Constants.CHUNK))
                        doneChunks++
                        if (ci % 32 == 0 || ci == totalChunksPerFile - 1) {
                            onProgress(((doneChunks * 100L) / totalAllChunks).toInt().coerceIn(0, 99))
                        }
                    }
                    raf.fd.sync()
                }
            }
        }
        alignAllMtime()
        onProgress(100)
    }

    fun alignAllMtime(ts: Long = System.currentTimeMillis()) {
        for (f in listVaultFiles()) runCatching { f.setLastModified(ts) }
    }

    fun rotateAllHeaders(skipIndex: Int = -1) = Vault.withStableFile {
        val files = listVaultFiles()
        val rotKey = HeaderEnvelope.deriveMaskKey(keyProvider)
        try {
            for ((idx, file) in files.withIndex()) {
                if (idx == skipIndex || file.length() < Constants.CHUNK) continue
                val io = FileChannelIO.openExisting(file.toPath()) ?: continue
                try {
                    val raw0 = io.readChunk(0)
                    val plainHdr = HeaderEnvelope.openOrNull(raw0.copyOfRange(0, Constants.ENVELOPE_TOTAL_SIZE), idx, keyProvider, aead)
                    val updated0 = ByteArray(Constants.CHUNK)
                    if (plainHdr != null) {
                        val newEnv = HeaderEnvelope.sealWithKey(plainHdr, idx, rotKey, aead, random)
                        System.arraycopy(newEnv, 0, updated0, 0, Constants.ENVELOPE_TOTAL_SIZE)
                        val tail = random.bytes(Constants.CHUNK - Constants.ENVELOPE_TOTAL_SIZE)
                        System.arraycopy(tail, 0, updated0, Constants.ENVELOPE_TOTAL_SIZE, tail.size)
                        plainHdr.fill(0); newEnv.fill(0)
                    } else {
                        System.arraycopy(random.bytes(Constants.CHUNK), 0, updated0, 0, Constants.CHUNK)
                    }
                    io.writeChunk(0, updated0); io.fsync()
                    updated0.fill(0); raw0.fill(0)
                } finally { io.close() }
            }
        } finally {
            rotKey.fill(0)
        }
        alignAllMtime()
    }

    private fun seqGuardFile(): File = File(dir.parentFile ?: dir, ".trezer_seq_guard")
    private fun seqGuardBackupFile(): File = File(dir.parentFile ?: dir, ".trezer_seq_guard.bak")

    /** P1-7: the guard file exists but cannot be parsed (truncated/corrupt) — "corrupted", not "empty". */
    @Volatile var seqGuardCorrupt: Boolean = false
        private set

    private fun parseSeqGuard(f: File): Map<Int, Long>? {
        if (!f.isFile) return null
        return runCatching {
            val map = LinkedHashMap<Int, Long>()
            var seen = 0
            for (line in f.readLines()) {
                if (line.isBlank()) continue
                val p = line.split(':')
                if (p.size != 2) return null
                val k = p[0].toIntOrNull() ?: return null
                val v = p[1].toLongOrNull() ?: return null
                map[k] = v
                seen++
            }
            if (seen == 0) null else map
        }.getOrNull()
    }

    fun expectedSeqForSlot(slotIndex: Int): Long {
        if (slotIndex < 0) return -1L
        val main = seqGuardFile()
        val parsed = parseSeqGuard(main)
        if (parsed != null) { seqGuardCorrupt = false; return parsed[slotIndex] ?: -1L }
        if (!main.isFile) { seqGuardCorrupt = false; return -1L }   // the guard has not been created yet — "empty"
        // The file exists but does not parse: try the backup, otherwise report "corrupted".
        val bak = parseSeqGuard(seqGuardBackupFile())
        if (bak != null) {
            seqGuardCorrupt = false
            writeSeqGuardAtomically(bak)
            return bak[slotIndex] ?: -1L
        }
        seqGuardCorrupt = true
        return -1L
    }

    /** P1-7: temp file -> fsync -> (old copy to .bak) -> atomic replace. */
    private fun writeSeqGuardAtomically(map: Map<Int, Long>) {
        val f = seqGuardFile()
        val tmp = File(f.parentFile, f.name + ".tmp")
        runCatching {
            java.io.FileOutputStream(tmp).use { out ->
                out.write(map.entries.joinToString("\n") { "${it.key}:${it.value}" }.toByteArray(Charsets.UTF_8))
                out.flush()
                out.fd.sync()
            }
            if (f.isFile) runCatching {
                java.nio.file.Files.copy(f.toPath(), seqGuardBackupFile().toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
            }
            AtomicRename.replace(tmp.toPath(), f.toPath())
            seqGuardCorrupt = false
        }.onFailure { runCatching { tmp.delete() } }
    }

    fun recordSeqForFile(file: File, seq: Long) {
        val idx = listVaultFiles().indexOfFirst { it.absolutePath == file.absolutePath }
        if (idx < 0 || seq <= 0L) return
        val map = LinkedHashMap<Int, Long>()
        parseSeqGuard(seqGuardFile())?.let { map.putAll(it) }
        map[idx] = maxOf(map[idx] ?: 0L, seq)
        writeSeqGuardAtomically(map)
    }

    fun clearSeqGuardForSlot(slotIndex: Int) {
        if (slotIndex < 0) return
        val f = seqGuardFile()
        if (!f.isFile) return
        val map = LinkedHashMap<Int, Long>()
        parseSeqGuard(f)?.forEach { (k, v) -> if (k != slotIndex) map[k] = v }
        if (map.isEmpty()) clearSeqGuard() else writeSeqGuardAtomically(map)
    }

    fun clearSeqGuard() {
        runCatching {
            val f = seqGuardFile()
            if (f.exists()) { f.writeBytes(random.bytes(64)); f.delete() }
            val bak = seqGuardBackupFile()
            if (bak.exists()) { bak.writeBytes(random.bytes(64)); bak.delete() }
            seqGuardCorrupt = false
        }
    }

    private fun readUnmaskedHeader(file: File, fileIndex: Int): ByteArray? {
        if (!file.exists() || !file.isFile || file.length() < Constants.ENVELOPE_TOTAL_SIZE) return null
        val env = ByteArray(Constants.ENVELOPE_TOTAL_SIZE)
        val n = runCatching {
            RandomAccessFile(file, "r").use { raf ->
                var tot = 0
                while (tot < Constants.ENVELOPE_TOTAL_SIZE) {
                    val r = raf.read(env, tot, Constants.ENVELOPE_TOTAL_SIZE - tot)
                    if (r <= 0) break
                    tot += r
                }
                tot
            }
        }.getOrDefault(0)
        return if (n == Constants.ENVELOPE_TOTAL_SIZE) HeaderEnvelope.openOrNull(env, fileIndex, keyProvider, aead) else null
    }

    fun freeSlotIndices(): List<Int> {
        val free = mutableListOf<Int>()
        for ((idx, f) in listVaultFiles().withIndex()) {
            val hb = readUnmaskedHeader(f, idx)
            if (hb == null) free.add(idx) else hb.fill(0)
        }
        return free
    }

    fun nextCreatedSeq(): Long {
        var maxSeq = 0L
        for ((idx, f) in listVaultFiles().withIndex()) {
            val hb = readUnmaskedHeader(f, idx) ?: continue
            try {
                val s = Header.readCreatedSeq(hb)
                if (s > maxSeq) maxSeq = s
            } finally { hb.fill(0) }
        }
        return maxOf(System.currentTimeMillis(), maxSeq + 1L)
    }

    fun oldestSlotIndex(): Int {
        val files = listVaultFiles()
        if (files.isEmpty()) return 0
        var bestIdx = 0
        var bestSeq = Long.MAX_VALUE
        for ((idx, f) in files.withIndex()) {
            val hb = readUnmaskedHeader(f, idx)
            if (hb == null) return idx
            try {
                val s = Header.readCreatedSeq(hb)
                if (s < bestSeq) {
                    bestSeq = s
                    bestIdx = idx
                }
            } finally { hb.fill(0) }
        }
        return bestIdx
    }

    fun purgeLegacyV1Files(extraDirs: List<File> = emptyList()) {
        val poolNameRegex = Regex("^[0-9a-f]{16}\\.bin$")
        val minPoolBytes = slotMiB.toLong() * 1024L * 1024L
        val poolPaths = listVaultFiles()
            .filter { poolNameRegex.matches(it.name) && it.length() >= minPoolBytes }
            .map { it.absolutePath }
            .toSet()
        val scanDirs = (listOf(dir) + extraDirs).distinctBy { it.absolutePath }
        for (d in scanDirs) {
            if (!d.exists() || !d.isDirectory) continue
            d.walkBottomUp().onEnter { sub -> sub.name != "llm" }.forEach { entry ->
                if (entry == d || !entry.isFile) return@forEach
                if (entry.absolutePath in poolPaths) return@forEach
                val isLegacyAegs = runCatching {
                    if (entry.length() < 4L) false
                    else RandomAccessFile(entry, "r").use { raf ->
                        val m = ByteArray(4)
                        raf.readFully(m)
                        String(m, Charsets.UTF_8) == Constants.MAGIC
                    }
                }.getOrDefault(false)
                val isLegacyName = entry.name.endsWith(".aegis") || entry.name.endsWith(".trezer")
                if (isLegacyAegs || isLegacyName) {
                    runCatching {
                        val len = entry.length()
                        if (len > 0L) {
                            RandomAccessFile(entry, "rw").use { raf ->
                                var written = 0L
                                while (written < len) {
                                    val chunk = minOf(Constants.CHUNK.toLong(), len - written).toInt()
                                    raf.write(random.bytes(chunk))
                                    written += chunk
                                }
                                raf.fd.sync()
                            }
                        }
                        entry.delete()
                    }
                }
            }
        }
    }

    fun isPhraseTakenAsLogin(phrase: CharArray): Boolean {
        for ((idx, f) in listVaultFiles().withIndex()) {
            val hb = readUnmaskedHeader(f, idx) ?: continue
            try {
                if ((hb[128].toInt() and 0xFF) == 0) continue
                val saltGlobal = hb.copyOfRange(56, 72)
                if (MessageDigest.isEqual(VaultName.slotTag(keyProvider, saltGlobal, false, phrase), hb.copyOfRange(132, 164))) return true
            } finally { hb.fill(0) }
        }
        return false
    }

    fun isPhraseTakenAsDuress(phrase: CharArray): Boolean {
        for ((idx, f) in listVaultFiles().withIndex()) {
            val hb = readUnmaskedHeader(f, idx) ?: continue
            try {
                val off2 = 128 + 2 * Constants.SLOT_SIZE
                if ((hb[off2].toInt() and 0xFF) == 0) continue
                val saltGlobal = hb.copyOfRange(56, 72)
                if (MessageDigest.isEqual(VaultName.slotTag(keyProvider, saltGlobal, true, phrase), hb.copyOfRange(off2 + 4, off2 + 36))) return true
            } finally { hb.fill(0) }
        }
        return false
    }

    fun isPhraseAvailable(phrase: CharArray): Boolean = !isPhraseTakenAsLogin(phrase) && !isPhraseTakenAsDuress(phrase)

    fun createVault(words: List<CharArray>, onProgress: (Int) -> Unit = {}): File {
        if (!isPoolInitialized()) initializePool(Constants.DEFAULT_POOL_SLOTS)
        val joined = Mnemonic.joinWords(words)
        try {
            require(isPhraseAvailable(joined)) { "This passphrase is already in use in another container" }
            val free = freeSlotIndices()
            val chosenIdx = if (free.isNotEmpty()) {
                val pickRaw = random.bytes(4)
                val pickInt = ((pickRaw[0].toInt() and 0xFF) shl 24) or ((pickRaw[1].toInt() and 0xFF) shl 16) or ((pickRaw[2].toInt() and 0xFF) shl 8) or (pickRaw[3].toInt() and 0xFF)
                free[Math.floorMod(pickInt, free.size)]
            } else {
                oldestSlotIndex()
            }
            val seq = nextCreatedSeq()
            val target = listVaultFiles()[chosenIdx]
            val baseIo = FileChannelIO.openExisting(target.toPath()) ?: error("Failed to open pool slot")
            val poolIo = PoolChunkIO(baseIo, chosenIdx, keyProvider, aead, random)
            try {
                VaultInitializer.initialize(poolIo, joined, kdf, aead, random, bucketMiB = slotMiB, poolKeyProvider = keyProvider, createdSeq = seq, onProgress = onProgress)
            } finally { poolIo.close() }
            rotateAllHeaders(skipIndex = chosenIdx)
            return target
        } finally { joined.fill(' ') }
    }

    fun renameVaultAfterPrimaryChange(currentFile: File, newWords: List<CharArray>): File {
        val idx = listVaultFiles().indexOfFirst { it.absolutePath == currentFile.absolutePath }
        rotateAllHeaders(skipIndex = idx)
        return currentFile
    }

    data class OpenAttempt(val outcome: UnlockOutcome, val vaultFile: File?, val io: ChunkIO?)

    fun openOrDuress(words: List<CharArray>, expectedSeq: Long = -1L): OpenAttempt {
        val joined = Mnemonic.joinWords(words)
        try {
            if (joined.isEmpty()) return OpenAttempt(UnlockOutcome.InvalidPhrase, null, null)
            val files = listVaultFiles()
            var fallbackSalt: ByteArray? = null
            for ((idx, f) in files.withIndex()) {
                val hb = try {
                    readUnmaskedHeader(f, idx)
                } catch (e: java.security.GeneralSecurityException) {
                    // P0-2: Keystore unavailable — not a "wrong phrase".
                    return OpenAttempt(UnlockOutcome.KeystoreUnavailable, null, null)
                } catch (e: java.security.ProviderException) {
                    return OpenAttempt(UnlockOutcome.KeystoreUnavailable, null, null)
                } ?: continue
                val saltGlobal = hb.copyOfRange(56, 72)
                if (fallbackSalt == null) fallbackSalt = saltGlobal
                val off0 = 128; val off2 = 128 + 2 * Constants.SLOT_SIZE
                val matchLogin = (hb[off0].toInt() and 0xFF) != 0 && MessageDigest.isEqual(VaultName.slotTag(keyProvider, saltGlobal, false, joined), hb.copyOfRange(off0 + 4, off0 + 36))
                val matchDuress = (hb[off2].toInt() and 0xFF) != 0 && MessageDigest.isEqual(VaultName.slotTag(keyProvider, saltGlobal, true, joined), hb.copyOfRange(off2 + 4, off2 + 36))
                hb.fill(0)
                if (!matchLogin && !matchDuress) continue
                val baseIo = FileChannelIO.openExisting(f.toPath()) ?: continue
                val poolIo = PoolChunkIO(baseIo, idx, keyProvider, aead, random) { rotateAllHeaders(skipIndex = idx) }
                val effSeq = if (expectedSeq >= 0L) expectedSeq else expectedSeqForSlot(idx)
                when (val res = Vault.open(joined, poolIo, kdf, aead, random, effSeq)) {
                    is Vault.OpenResult.Ok -> {
                        res.session.poolKeyProvider = keyProvider
                        return OpenAttempt(UnlockOutcome.Opened(res.session, res.seq, res.stale), f, poolIo)
                    }
                    Vault.OpenResult.Duress -> {
                        activeWipes.incrementAndGet()
                        baseIo.writeChunk(0, random.bytes(Constants.CHUNK))
                        baseIo.fsync()
                        clearSeqGuard()
                        runCatching { onDuressWipe?.invoke() }
                        val totalChunks = (baseIo.size() / Constants.CHUNK).toInt().coerceAtLeast(1)
                        bgWipeExecutor.execute {
                            try {
                                for (ci in 1 until totalChunks) baseIo.writeChunk(ci, random.bytes(Constants.CHUNK))
                                baseIo.fsync()
                            } finally {
                                runCatching { poolIo.close() }
                                activeWipes.decrementAndGet()
                                rotateAllHeaders(skipIndex = idx)
                            }
                        }
                        return OpenAttempt(UnlockOutcome.InvalidPhrase, null, null)
                    }
                    Vault.OpenResult.Corrupt -> {
                        poolIo.close()
                        return OpenAttempt(UnlockOutcome.CorruptContainer, f, null)
                    }
                    Vault.OpenResult.Wiped -> {
                        poolIo.close()
                        return OpenAttempt(UnlockOutcome.AlreadyWiped, f, null)
                    }
                    else -> poolIo.close()
                }
            }
            val dummyKek = kdf.derive(joined, fallbackSalt ?: random.bytes(16), Argon2Params(mKib = 65_536, t = 3, p = 4))
            dummyKek.fill(0)
            return OpenAttempt(UnlockOutcome.InvalidPhrase, null, null)
        } finally { joined.fill(' ') }
    }

    fun copyUnmaskedToStream(file: File, out: OutputStream): Long = Vault.withStableFile {
        val idx = listVaultFiles().indexOfFirst { it.absolutePath == file.absolutePath }
        val baseIo = FileChannelIO.openExisting(file.toPath()) ?: error("Container file unavailable")
        val c0 = baseIo.readChunk(0)
        val plainHdr = if (idx >= 0) HeaderEnvelope.openOrNull(c0.copyOfRange(0, Constants.ENVELOPE_TOTAL_SIZE), idx, keyProvider, aead) ?: c0.copyOfRange(0, Constants.HEADER) else c0.copyOfRange(0, Constants.HEADER)
        val outChunk0 = ByteArray(Constants.CHUNK)
        var written = 0L
        try {
            System.arraycopy(plainHdr, 0, outChunk0, 0, Constants.HEADER)
            System.arraycopy(c0, Constants.HEADER, outChunk0, Constants.HEADER, Constants.CHUNK - Constants.HEADER)
            out.write(outChunk0); written += Constants.CHUNK
            val totalChunks = (baseIo.size() / Constants.CHUNK).toInt()
            for (ci in 1 until totalChunks) {
                val ch = baseIo.readChunk(ci)
                try { out.write(ch); written += ch.size } finally { ch.fill(0) }
            }
            out.flush(); written
        } finally { plainHdr.fill(0); outChunk0.fill(0); c0.fill(0); baseIo.close() }
    }

    fun importUnmaskedBackup(input: InputStream, phraseWords: List<CharArray>): Boolean = Vault.withStableFile {
        awaitPendingWipes()
        if (!isPoolInitialized()) initializePool(Constants.DEFAULT_POOL_SLOTS)
        val free = freeSlotIndices()
        val joined = Mnemonic.joinWords(phraseWords)
        try {
            if (!isPhraseAvailable(joined)) return@withStableFile false
            val targetBytes = slotMiB.toLong() * 1024L * 1024L
            val c0 = ByteArray(Constants.CHUNK)
            var off0 = 0
            while (off0 < Constants.CHUNK) { val r = input.read(c0, off0, Constants.CHUNK - off0); if (r <= 0) break; off0 += r }
            if (off0 < Constants.HEADER) return@withStableFile false
            val hb = c0.copyOfRange(0, Constants.HEADER)
            if (!Vault.verifyHeaderCrc(hb)) return@withStableFile false
            val header = runCatching { Header.fromBytes(hb) }.getOrNull() ?: return@withStableFile false
            val kek = runCatching { kdf.derive(joined, header.salt, header.argon2Params) }.getOrNull() ?: return@withStableFile false
            val dek = try { Vault.tryUnwrapSlot(hb.copyOfRange(128, 128 + Constants.SLOT_SIZE), kek, aead, header.geomHash, 0) } finally { kek.fill(0) }
            if (dek == null || WipeMarker.isWipeMarker(dek)) { dek?.fill(0); return@withStableFile false }
            dek.fill(0)
            System.arraycopy(VaultName.slotTag(keyProvider, header.salt, false, joined), 0, hb, 132, 32)
            hb.fill(0, 128 + Constants.SLOT_SIZE, 128 + 4 * Constants.SLOT_SIZE)
            Header.writeCreatedSeq(hb, nextCreatedSeq())
            Vault.writeHeaderCrc(hb)
            System.arraycopy(hb, 0, c0, 0, Constants.HEADER)
            val chosenIdx = if (free.isNotEmpty()) {
                val pickRaw = random.bytes(4)
                val pickInt = ((pickRaw[0].toInt() and 0xFF) shl 24) or ((pickRaw[1].toInt() and 0xFF) shl 16) or ((pickRaw[2].toInt() and 0xFF) shl 8) or (pickRaw[3].toInt() and 0xFF)
                free[Math.floorMod(pickInt, free.size)]
            } else {
                oldestSlotIndex()
            }
            val targetFile = listVaultFiles()[chosenIdx]
            val baseIo = FileChannelIO.openExisting(targetFile.toPath()) ?: return@withStableFile false
            val poolIo = PoolChunkIO(baseIo, chosenIdx, keyProvider, aead, random)
            try {
                poolIo.writeChunk(0, c0)
                val totalChunks = (targetBytes / Constants.CHUNK).toInt()
                val buf = ByteArray(Constants.CHUNK)
                for (ci in 1 until totalChunks) {
                    var read = 0
                    while (read < Constants.CHUNK) { val r = input.read(buf, read, Constants.CHUNK - read); if (r <= 0) break; read += r }
                    if (read < Constants.CHUNK) System.arraycopy(random.bytes(Constants.CHUNK - read), 0, buf, read, Constants.CHUNK - read)
                    poolIo.writeChunk(ci, buf)
                }
                buf.fill(0); poolIo.fsync()
            } finally { c0.fill(0); hb.fill(0); poolIo.close() }
            rotateAllHeaders(skipIndex = chosenIdx)
            true
        } finally { joined.fill(' ') }
    }

    fun verifyPhraseForFile(file: File, joinedPhrase: CharArray): Boolean {
        val files = listVaultFiles()
        val idx = files.indexOfFirst { it.absolutePath == file.absolutePath }
        if (idx < 0) return false
        val hb = readUnmaskedHeader(file, idx) ?: return false
        return try {
            val header = Header.fromBytes(hb)
            val expectedTag = VaultName.slotTag(keyProvider, header.salt, false, joinedPhrase)
            val actualTag = hb.copyOfRange(132, 164)
            if (!java.security.MessageDigest.isEqual(expectedTag, actualTag)) return false
            val kek = runCatching { kdf.derive(joinedPhrase, header.salt, header.argon2Params) }.getOrNull() ?: return false
            try {
                val dek = Vault.tryUnwrapSlot(hb.copyOfRange(128, 128 + Constants.SLOT_SIZE), kek, aead, header.geomHash, 0)
                val ok = dek != null && !WipeMarker.isWipeMarker(dek)
                dek?.fill(0)
                ok
            } finally {
                kek.fill(0)
            }
        } catch (_: Throwable) {
            false
        } finally {
            hb.fill(0)
        }
    }
}
