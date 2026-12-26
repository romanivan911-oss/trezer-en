package app.aegis.vault

import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import java.nio.ByteOrder
import java.util.zip.CRC32

object Vault {
    private const val INDEX_CHUNKS = 2
    @PublishedApi
    internal val fileMutex = ReentrantLock()

    
    inline fun <T> withStableFile(block: () -> T): T = fileMutex.withLock(block)
    private const val PLAIN_PER_CHUNK = Constants.CHUNK - 16

    fun create(file: File, password: ByteArray, randomSource: RandomSource) {
        val raw = Header(
            Constants.MAGIC.toByteArray(Charsets.UTF_8), Constants.VERSION,
            ByteArray(32), randomSource.bytes(16), Argon2Params(65_536, 3, 4), ByteArray(32)
        ).toBytes()
        System.arraycopy(randomSource.bytes(24), 0, raw, 88, 24)
        System.arraycopy(Header.calculateGeomHash(raw), 0, raw, 24, 32)
        writeHeaderCrc(raw)
        if (file.exists()) file.delete()
        FileOutputStream(file).use { fos ->
            fos.write(raw)
            fos.write(ByteArray(Constants.CHUNK - raw.size))
            fos.fd.sync()
        }
    }

    sealed interface OpenResult {
        data class Ok(val session: VaultSession, val seq: Long, val stale: Boolean = false) : OpenResult
        object NoLayer : OpenResult
        object Corrupt : OpenResult
        object Wiped : OpenResult
        object Duress : OpenResult
    }

    fun open(pass: CharArray, io: ChunkIO, kdf: Argon2, aead: Aead, random: RandomSource = Csprng(), expectedSeq: Long = -1L): OpenResult {
        val c0 = io.readChunk(0)
        // P0-3: "empty" and "corrupted" are distinct: a broken container is not masked as an empty slot.
        if (io.isCorrupt()) { c0.fill(0); return OpenResult.Corrupt }
        if (c0.size < Constants.HEADER) { c0.fill(0); return OpenResult.Corrupt }
        val hb = c0.copyOfRange(0, Constants.HEADER)
        c0.fill(0)
        var plainBufRef: ByteArray? = null
        var dekRef: ByteArray? = null
        var encodedRef: ByteArray? = null
        var handedOff = false
        try {
        if (!verifyHeaderCrc(hb)) return OpenResult.Corrupt
        if (VaultWiper.isWipedFlagSet(hb)) return OpenResult.Wiped
        val header = runCatching { Header.fromBytes(hb) }.getOrNull() ?: return OpenResult.Corrupt
        if (String(header.magic, Charsets.UTF_8) != Constants.MAGIC || header.version != Constants.VERSION) return OpenResult.Corrupt

        val dek = ByteArray(32).also { dekRef = it }
        var foundSlot: Int? = null
        val kek = kdf.derive(pass, header.salt, header.argon2Params)
        try {
            for (i in 0 until Constants.SLOT_COUNT) {
                val off = 128 + i * Constants.SLOT_SIZE
                val u = tryUnwrapSlot(hb.copyOfRange(off, off + Constants.SLOT_SIZE), kek, aead, header.geomHash, i)
                if (u != null) { if (WipeMarker.isWipeMarker(u)) { u.fill(0); dek.fill(0); return OpenResult.Duress }; if (foundSlot == null) { System.arraycopy(u, 0, dek, 0, 32); foundSlot = i } }
                u?.fill(0)
            }
        } finally { kek.fill(0) }
        if (foundSlot == null) { dek.fill(0); return OpenResult.NoLayer }

        val sbA = hb.copyOfRange(Constants.SB_A_AT, Constants.SB_A_AT + Constants.SB_SIZE)
        val sbB = hb.copyOfRange(Constants.SB_B_AT, Constants.SB_B_AT + Constants.SB_SIZE)
        val validSb = Superblock.pickLatest(sbA, sbB) ?: run { dek.fill(0); return OpenResult.Corrupt }
        val activeIsA = Superblock.fromBytesOrNull(sbA)?.seq == validSb.seq

        val idxStart = validSb.indexAt
        val idxCount = validSb.indexLen.coerceAtLeast(1)
        val totalChunks = (io.size() / Constants.CHUNK).toInt()
        if (idxStart < 1 || idxStart + idxCount > totalChunks) { dek.fill(0); return OpenResult.Corrupt }

        val baseNonce = hb.copyOfRange(88, 112)
        val plainBuf = ByteArray(idxCount * PLAIN_PER_CHUNK).also { plainBufRef = it }
        var pos = 0
        val sbNonces = listOf(validSb.nonce, validSb.nonce1)
        for (k in 0 until idxCount) {
            val ci = idxStart + k
            val cand = sbNonces.getOrNull(k)
            val chunkNonce = if (cand != null && cand.size == 24 && cand.any { it != 0.toByte() }) cand else deriveChunkNonce(baseNonce, ci.toLong())
            val opened = aead.openOrNull(dek, chunkNonce, io.readChunk(ci), Nonce.chunkAad(header.geomHash, ci.toLong()))
                ?: run { dek.fill(0); return OpenResult.Corrupt }
            val len = minOf(opened.size, plainBuf.size - pos)
            System.arraycopy(opened, 0, plainBuf, pos, len)
            pos += len
            opened.fill(0)
        }
        if (pos < 4) { dek.fill(0); return OpenResult.Corrupt }
        val payloadLen = ByteBuffer.wrap(plainBuf, 0, 4).order(ByteOrder.LITTLE_ENDIAN).int
        if (payloadLen < 0 || payloadLen > pos - 4) { dek.fill(0); return OpenResult.Corrupt }

        val encoded = plainBuf.copyOfRange(4, 4 + payloadLen).also { encodedRef = it }
        if (!Sha256Digest().sha256(encoded).contentEquals(validSb.bitmapHash)) { dek.fill(0); return OpenResult.Corrupt }
        val idx = IndexCodec.decodeOrNull(encoded) ?: run { dek.fill(0); return OpenResult.Corrupt }

        val idxChunks = (idxStart until idxStart + idxCount).toList()
        val session = VaultSession(io, hb.copyOf(), header.geomHash, baseNonce, dek, aead, random, Allocator(io.size(), idx.usedChunks + idxChunks), idx, idxChunks, validSb.seq, activeIsA)
        handedOff = true
        return OpenResult.Ok(session, validSb.seq, stale = if (expectedSeq < 0L) false else validSb.seq < expectedSeq)
        } finally {
            hb.fill(0)
            plainBufRef?.fill(0)
            encodedRef?.fill(0)
            if (!handedOff) dekRef?.fill(0)
        }
    }

    fun tryUnwrapSlot(slot: ByteArray, kek: ByteArray, aead: Aead, geomHash: ByteArray, idx: Int): ByteArray? {
        if (slot.size != Constants.SLOT_SIZE || (slot[0].toInt() and 0xFF) == 0) return null
        val aad = ByteBuffer.allocate(51).order(ByteOrder.LITTLE_ENDIAN).apply {
            put(Constants.MAGIC.toByteArray(Charsets.UTF_8)); putShort(Constants.VERSION.toShort()); put(idx.toByte()); put(slot, 36, 12); put(geomHash)
        }.array()
        return aead.openOrNull(kek, slot.copyOfRange(48, 72), slot.copyOfRange(72, 120), aad)
    }

    internal fun deriveChunkNonce(base: ByteArray, counter: Long): ByteArray = base.copyOf().also { res ->
        for (i in 0..7) res[res.size - 8 + i] = (res[res.size - 8 + i].toInt() xor ((counter ushr ((7 - i) * 8)) and 0xFFL).toInt()).toByte()
    }

    fun writeHeaderCrc(hb: ByteArray) {
        val v = CRC32().apply { update(hb, 0, Constants.CRC_AT) }.value.toInt()
        for (i in 0..3) hb[Constants.CRC_AT + i] = ((v shr (i * 8)) and 0xFF).toByte()
    }

    fun verifyHeaderCrc(hb: ByteArray): Boolean {
        if (hb.size < Constants.HEADER) return false
        val v = CRC32().apply { update(hb, 0, Constants.CRC_AT) }.value.toInt()
        var exp = 0
        for (i in 0..3) exp = exp or ((hb[Constants.CRC_AT + i].toInt() and 0xFF) shl (i * 8))
        return v == exp
    }
}

class VaultSession(
    private val io: ChunkIO, private val hb: ByteArray, private val geomHash: ByteArray, private val baseNonce: ByteArray,
    private val dek: ByteArray, private val aead: Aead, private val random: RandomSource, private var allocator: Allocator,
    private var currentIndex: VaultIndex, private var currentIndexChunks: List<Int>, var seq: Long, private var activeSbIsA: Boolean
) {
    companion object { private const val INDEX_CHUNKS = 2; private const val PLAIN_PER_CHUNK = Constants.CHUNK - 16 }
    fun listEntries(): List<VaultEntry> = currentIndex.entries.filter { !it.deleted && it.name != VaultSettings.ENTRY_NAME }

    fun readSettings(): VaultSettings {
        val raw = readFile(VaultSettings.ENTRY_NAME) ?: return VaultSettings()
        return try { VaultSettings.decode(raw) } finally { raw.fill(0) }
    }

    fun saveSettings(settings: VaultSettings): CommitResult {
        val data = VaultSettings.encode(settings)
        return try {
            commit(listOf(CommitFile(VaultSettings.ENTRY_NAME, VaultSettings.ENTRY_FORMAT, data, System.currentTimeMillis())))
        } finally { data.fill(0) }
    }

    fun readFile(name: String): ByteArray? {
        val entry = currentIndex.entries.firstOrNull { !it.deleted && it.name == name } ?: return null
        val out = ByteArray(entry.sizeBytes.toInt())
        var off = 0
        for ((pIdx, ci) in entry.chunks.withIndex()) {
            val storedNonce = entry.nonces.getOrNull(pIdx)
            val chunkNonce = if (storedNonce != null && storedNonce.size == 24 && storedNonce.any { it != 0.toByte() }) storedNonce else Vault.deriveChunkNonce(baseNonce, ci.toLong())
            val plain = aead.openOrNull(dek, chunkNonce, io.readChunk(ci), Nonce.chunkAad(geomHash, ci.toLong())) ?: return null
            val n = minOf(plain.size, out.size - off)
            System.arraycopy(plain, 0, out, off, n); off += n; plain.fill(0)
        }
        return out
    }

    @Volatile private var closed = false

    fun commit(files: List<CommitFile>, deletedNames: Set<String> = emptySet()): CommitResult = Vault.withStableFile {
        if (closed) return@withStableFile CommitResult.Corrupt
        val needs = files.map { if (it.data.isEmpty()) 0 else (it.data.size + PLAIN_PER_CHUNK - 1) / PLAIN_PER_CHUNK }
        val totalReq = needs.sum() + INDEX_CHUNKS
        if (allocator.freeCount() < totalReq) return CommitResult.OutOfSpace

        val totalChunks = (io.size() / Constants.CHUNK).toInt()
        val freeList = (1 until totalChunks).filter { !allocator.isUsed(it) }.toMutableList()
        val adj = (1 until totalChunks - 1).filter { !allocator.isUsed(it) && !allocator.isUsed(it + 1) }.toMutableList()
        val pairStart = pickRandom(adj, 1)?.first() ?: return CommitResult.OutOfSpace
        val newIdxChunks = listOf(pairStart, pairStart + 1)
        freeList.removeAll(newIdxChunks)
        val dataPool = pickRandom(freeList, needs.sum()) ?: return CommitResult.OutOfSpace

        val replaced = files.map { it.name }.toSet() + deletedNames
        val obsolete = mutableListOf<Int>()
        val kept = mutableListOf<VaultEntry>()
        for (e in currentIndex.entries) if (!e.deleted && e.name in replaced) obsolete.addAll(e.chunks) else if (!e.deleted) kept.add(e)
        obsolete.addAll(currentIndexChunks)

        var cur = 0; var nextId = (currentIndex.entries.maxOfOrNull { it.id } ?: 0L) + 1L
        val entries = ArrayList<VaultEntry>(kept.size + files.size).apply { addAll(kept) }
        for (i in files.indices) {
            val f = files[i]; val need = needs[i]; val assigned = dataPool.subList(cur, cur + need).toList(); cur += need
            val assignedNonces = ArrayList<ByteArray>(need)
            for (p in 0 until need) {
                val ci = assigned[p]; val blk = ByteArray(PLAIN_PER_CHUNK); val src = p * PLAIN_PER_CHUNK
                val n = minOf(PLAIN_PER_CHUNK, f.data.size - src)
                if (n > 0) System.arraycopy(f.data, src, blk, 0, n)
                val chunkNonce = random.bytes(24)
                assignedNonces.add(chunkNonce)
                io.writeChunk(ci, aead.seal(dek, chunkNonce, blk, Nonce.chunkAad(geomHash, ci.toLong())))
                blk.fill(0)
            }
            entries.add(VaultEntry(nextId++, f.name, f.format, assigned, f.data.size.toLong(), f.updatedAt, false, assignedNonces))
        }
        fixate()

        val newIdx = VaultIndex(entries, entries.flatMap { it.chunks }.toSet())
        val encoded = IndexCodec.encode(newIdx)
        val idxCapacity = INDEX_CHUNKS * PLAIN_PER_CHUNK
        // P0-4: the index size is checked BEFORE allocating the buffer and BEFORE writing to the container.
        if (encoded.size + 4 > idxCapacity) return CommitResult.OutOfSpace
        val hash = Sha256Digest().sha256(encoded)
        val padded = ByteArray(idxCapacity)
        ByteBuffer.wrap(padded, 0, 4).order(ByteOrder.LITTLE_ENDIAN).putInt(encoded.size)
        System.arraycopy(encoded, 0, padded, 4, encoded.size)
        val idxNonce0 = random.bytes(24)
        val idxNonce1 = random.bytes(24)
        val idxNonces = listOf(idxNonce0, idxNonce1)
        // P0-4: one reusable buffer instead of a copyOfRange per index chunk.
        val part = ByteArray(PLAIN_PER_CHUNK)
        for (p in 0 until INDEX_CHUNKS) {
            val ci = newIdxChunks[p]
            System.arraycopy(padded, p * PLAIN_PER_CHUNK, part, 0, PLAIN_PER_CHUNK)
            io.writeChunk(ci, aead.seal(dek, idxNonces[p], part, Nonce.chunkAad(geomHash, ci.toLong())))
            part.fill(0)
        }
        padded.fill(0)
        fixate()

        val nextSeq = seq + 1L
        val sbBytes = Superblock(nextSeq, newIdxChunks.first(), INDEX_CHUNKS, hash, idxNonce0, idxNonce1).toBytes()
        System.arraycopy(sbBytes, 0, hb, if (activeSbIsA) Constants.SB_B_AT else Constants.SB_A_AT, Constants.SB_SIZE)
        Vault.writeHeaderCrc(hb)
        val c0 = io.readChunk(0)   // P0-4: no redundant copy
        hb.fill(0, 2048, 2112)
        System.arraycopy(hb, 0, c0, 0, Constants.HEADER)
        io.writeChunk(0, c0)
        fixate()

        allocator.free(obsolete, dek, geomHash, baseNonce, random, aead, io)
        fixate()

        allocator = Allocator(io.size(), newIdx.usedChunks + newIdxChunks)
        currentIndex = newIdx; currentIndexChunks = newIdxChunks; seq = nextSeq; activeSbIsA = !activeSbIsA
        return CommitResult.Ok(seq)
    }

    
    private fun fixate() { io.fsync() }

    private fun pickRandom(pool: MutableList<Int>, count: Int): List<Int>? {
        if (pool.size < count) return null
        return List(count) {
            val r = random.bytes(4)
            val raw = ((r[0].toInt() and 0xFF) shl 24) or ((r[1].toInt() and 0xFF) shl 16) or ((r[2].toInt() and 0xFF) shl 8) or (r[3].toInt() and 0xFF)
            pool.removeAt((raw ushr 1) % pool.size)
        }
    }

    fun grow(newBucketMiB: Int): Boolean {
        val target = Constants.BUCKETS_MIB.filter { it >= newBucketMiB }.minOrNull() ?: return false
        val curChunks = (io.size() / Constants.CHUNK).toInt()
        val tgtChunks = ((target.toLong() * 1024L * 1024L) / Constants.CHUNK).toInt()
        if (tgtChunks <= curChunks) return false
        for (i in curChunks until tgtChunks) Garbage.fillFreeChunk(i, dek, geomHash, baseNonce, random, aead, io)
        fixate(); allocator.onGrow(tgtChunks.toLong() * Constants.CHUNK); return true
    }


    sealed interface SlotOpResult {
        object Ok : SlotOpResult
        object InvalidCurrentPhrase : SlotOpResult
        object SameAsPrimary : SlotOpResult
    }

    fun isSlotConfigured(slotIndex: Int): Boolean {
        if (slotIndex !in 0 until Constants.SLOT_COUNT) return false
        val off = 128 + slotIndex * Constants.SLOT_SIZE
        return (hb[off].toInt() and 0xFF) != 0
    }

    
    var poolKeyProvider: PoolKeyProvider? = null

    fun setSlotAtomic(
        targetIndex: Int,
        newPass: CharArray,
        kdf: Argon2,
        params: Argon2Params = Header.fromBytes(hb).argon2Params,
        isDuress: Boolean = false
    ) = Vault.withStableFile {
        require(targetIndex == 0 || targetIndex == 2) { "Target slot must be 0 or 2" }
        val saltGlobal = hb.copyOfRange(56, 72)
        val secret32 = if (isDuress) WipeMarker.MARKER else dek
        val newSlotBytes = sealSlotBytes(targetIndex, newPass, saltGlobal, params, secret32, kdf)
        val stagingSlotBytes = sealSlotBytes(3, newPass, saltGlobal, params, secret32, kdf)

        val offTarget = 128 + targetIndex * Constants.SLOT_SIZE
        val offStaging = 128 + 3 * Constants.SLOT_SIZE

        System.arraycopy(stagingSlotBytes, 0, hb, offStaging, Constants.SLOT_SIZE)
        System.arraycopy(newSlotBytes, 0, hb, offTarget, Constants.SLOT_SIZE)
        hb.fill(0, offStaging, offStaging + Constants.SLOT_SIZE)
        flushHeaderChunk()
    }

    fun changePrimaryPassphrase(
        currentPass: CharArray,
        newPass: CharArray,
        kdf: Argon2,
        params: Argon2Params = Header.fromBytes(hb).argon2Params
    ): SlotOpResult = Vault.withStableFile {
        val saltGlobal = hb.copyOfRange(56, 72)
        val curKek = kdf.derive(currentPass, saltGlobal, params)
        val verified = try {
            val unwrapped = Vault.tryUnwrapSlot(hb.copyOfRange(128, 128 + Constants.SLOT_SIZE), curKek, aead, geomHash, 0)
            val ok = unwrapped != null && unwrapped.contentEquals(dek)
            unwrapped?.fill(0)
            ok
        } finally {
            curKek.fill(0)
        }
        if (!verified) return@withStableFile SlotOpResult.InvalidCurrentPhrase
        setSlotAtomic(targetIndex = 0, newPass = newPass, kdf = kdf, params = params, isDuress = false)
        SlotOpResult.Ok
    }

    
    fun setDuressPassphrase(
        primaryPass: CharArray,
        duressPass: CharArray,
        kdf: Argon2,
        params: Argon2Params = Header.fromBytes(hb).argon2Params
    ): SlotOpResult = Vault.withStableFile {
        val saltGlobal = hb.copyOfRange(56, 72)
        val primaryKek = kdf.derive(primaryPass, saltGlobal, params)
        val duressKek = kdf.derive(duressPass, saltGlobal, params)
        try {
            if (primaryKek.contentEquals(duressKek)) {
                return@withStableFile SlotOpResult.SameAsPrimary
            }
        } finally {
            primaryKek.fill(0)
            duressKek.fill(0)
        }
        setSlotAtomic(targetIndex = 2, newPass = duressPass, kdf = kdf, params = params, isDuress = true)
        SlotOpResult.Ok
    }

    fun clearSlotAtomic(targetIndex: Int) = Vault.withStableFile {
        require(targetIndex == 2) { "Only duress slot (2) can be removed" }
        val off = 128 + targetIndex * Constants.SLOT_SIZE
        hb.fill(0, off, off + Constants.SLOT_SIZE)
        flushHeaderChunk()
    }

    fun readScreenLockCredentials(): Pair<ByteArray, ByteArray>? {
        val salt = hb.copyOfRange(2048, 2080)
        val hash = hb.copyOfRange(2080, 2112)
        if (salt.all { it == 0.toByte() } && hash.all { it == 0.toByte() }) return null
        return salt to hash
    }

    
    fun updateScreenLockCredentials(newPin: CharArray, kdf: Argon2) {
        newPin.fill('\u0000')
    }

    private fun sealSlotBytes(
        slotIndex: Int,
        pass: CharArray,
        saltGlobal: ByteArray,
        params: Argon2Params,
        secret32: ByteArray,
        kdf: Argon2
    ): ByteArray {
        val kek = kdf.derive(pass, saltGlobal, params)
        try {
            val slot = ByteArray(Constants.SLOT_SIZE).apply { this[0] = 1 }
            val kp = poolKeyProvider
            val v32 = if (kp != null) VaultName.slotTag(kp, saltGlobal, secret32 === WipeMarker.MARKER, pass) else if (secret32 === WipeMarker.MARKER) VaultName.duressVerifier(saltGlobal, pass) else random.bytes(32)
            System.arraycopy(v32, 0, slot, 4, 32)
            ByteBuffer.wrap(slot, 36, 12).order(ByteOrder.LITTLE_ENDIAN).apply {
                putInt(params.mKib); putInt(params.t); putInt(params.p)
            }
            val slotNonce = random.bytes(24)
            System.arraycopy(slotNonce, 0, slot, 48, 24)
            val aad = ByteBuffer.allocate(51).order(ByteOrder.LITTLE_ENDIAN).apply {
                put(Constants.MAGIC.toByteArray(Charsets.UTF_8))
                putShort(Constants.VERSION.toShort())
                put(slotIndex.toByte())
                put(slot, 36, 12)
                put(geomHash)
            }.array()
            System.arraycopy(aead.seal(kek, slotNonce, secret32, aad), 0, slot, 72, 48)
            return slot
        } finally {
            kek.fill(0)
        }
    }

    private fun flushHeaderChunk() {
        Vault.writeHeaderCrc(hb)
        val c0 = io.readChunk(0)
        System.arraycopy(hb, 0, c0, 0, Constants.HEADER)
        io.writeChunk(0, c0)
        fixate()
    }

    fun close() = Vault.withStableFile { closed = true; dek.fill(0); baseNonce.fill(0) }
}

data class CommitFile(val name: String, val format: Byte, val data: ByteArray, val updatedAt: Long)
sealed interface CommitResult {
    data class Ok(val seq: Long) : CommitResult
    object OutOfSpace : CommitResult
    object Corrupt : CommitResult
}
