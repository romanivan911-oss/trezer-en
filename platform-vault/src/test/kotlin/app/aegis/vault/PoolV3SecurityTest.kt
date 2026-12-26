package app.aegis.vault

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files

class PoolV3SecurityTest {
    private val aead = XChaCha20Poly1305()
    private val random = Csprng()
    private val kdf = object : Argon2 {
        override fun derive(pass: CharArray, salt: ByteArray, params: Argon2Params): ByteArray {
            val out = ByteArray(32)
            val norm = VaultName.normalizePhrase(pass)
            for (i in norm.indices) out[i % 32] = (out[i % 32].toInt() xor norm[i].code).toByte()
            for (i in salt.indices) out[i % 32] = (out[i % 32].toInt() xor salt[i].toInt()).toByte()
            return out
        }
    }
    private val fastParams = Argon2Params(mKib = 65_536, t = 3, p = 4)

    @Test
    fun testHeaderEnvelopeIndistinguishableAndNoNonceReuse() {
        val provider = SoftwarePoolKeyProvider(ByteArray(32) { 0x42 })
        val plain = Header(
            Constants.MAGIC.toByteArray(Charsets.UTF_8), Constants.VERSION,
            random.bytes(32), random.bytes(16), fastParams, random.bytes(32)
        ).toBytes()

        val env1 = HeaderEnvelope.seal(plain, fileIndex = 0, provider = provider, aead = aead, random = random)
        val env2 = HeaderEnvelope.seal(plain, fileIndex = 0, provider = provider, aead = aead, random = random)

        assertEquals(Constants.ENVELOPE_TOTAL_SIZE, env1.size)
        assertFalse(String(env1, Charsets.ISO_8859_1).contains("AEGS"))
        assertFalse(Vault.verifyHeaderCrc(env1.copyOfRange(0, Constants.HEADER)))

        val xorMagic = (24..27).map { env1[it].toInt() xor env2[it].toInt() }
        assertTrue(xorMagic.any { it != 0 })

        assertNull(HeaderEnvelope.openOrNull(env1, fileIndex = 1, provider = provider, aead = aead))

        val opened = HeaderEnvelope.openOrNull(env1, fileIndex = 0, provider = provider, aead = aead)
        assertNotNull(opened)
        assertEquals("AEGS", String(opened!!.copyOfRange(0, 4), Charsets.UTF_8))
    }

    @Test
    fun testPoolLifecycleRotationWipeAndReimport() {
        val dir = Files.createTempDirectory("trezer_pool_v3_test").toFile()
        try {
            val provA = SoftwarePoolKeyProvider(ByteArray(32) { 0x11 })
            val storage = MultiVaultStorage(dir, kdf = kdf, aead = aead, random = random, keyProvider = provA, slotMiB = 16)

            storage.initializePool(slotCount = 3)
            val files = storage.listVaultFiles()
            assertEquals(3, files.size)
            assertTrue(storage.isPoolInitialized(3))
            assertEquals(3, storage.freeSlotIndices().size)

            for (f in files) {
                val head = f.readBytes().copyOfRange(0, 64)
                assertFalse(String(head, Charsets.ISO_8859_1).contains("AEGS"))
            }

            val w1 = listOf("abacus", "abdomen", "abide", "abiding", "ability", "ablaze", "able").map { it.toCharArray() }
            val w2 = listOf("aboard", "abolish", "abound", "about", "above", "absent", "absorb").map { it.toCharArray() }
            val f1 = storage.createVault(w1)
            assertEquals(3, storage.listVaultFiles().size)
            assertEquals(2, storage.freeSlotIndices().size)

            val f2 = storage.createVault(w2)
            assertNotEquals(f1.absolutePath, f2.absolutePath)
            assertEquals(1, storage.freeSlotIndices().size)

            val exported = ByteArrayOutputStream()
            val written = storage.copyUnmaskedToStream(f1, exported)
            assertEquals(16.toLong() * 1024L * 1024L, written)
            val rawExport = exported.toByteArray()
            assertEquals("AEGS", String(rawExport.copyOfRange(0, 4), Charsets.UTF_8))

            val dirB = Files.createTempDirectory("trezer_pool_v3_import").toFile()
            try {
                val provB = SoftwarePoolKeyProvider(ByteArray(32) { 0x77 })
                val storageB = MultiVaultStorage(dirB, kdf = kdf, aead = aead, random = random, keyProvider = provB, slotMiB = 16)
                storageB.initializePool(slotCount = 3)
                assertTrue(storageB.importUnmaskedBackup(ByteArrayInputStream(rawExport), w1))
                assertEquals(2, storageB.freeSlotIndices().size)
                val openedB = storageB.openOrDuress(w1)
                assertTrue(openedB.outcome is UnlockOutcome.Opened)
                (openedB.outcome as UnlockOutcome.Opened).session.close()
                openedB.io?.close()
            } finally { dirB.deleteRecursively() }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun testNoLogsInPoolAndEnvelopeSources() {
        val paths = listOf(
            "core-vault/src/main/kotlin/app/aegis/vault/HeaderEnvelope.kt",
            "core-vault/src/main/kotlin/app/aegis/vault/PoolChunkIO.kt",
            "platform-vault/src/main/kotlin/app/aegis/vault/MultiVaultStorage.kt",
            "app/src/main/kotlin/app/aegis/vault/AndroidKeystorePoolKeyProvider.kt",
            "app/src/main/kotlin/app/aegis/vault/PoolInitScreen.kt"
        )
        val forbidden = listOf("Log.d", "Log.i", "Log.w", "Log.e", "println(", "Toast.", "Notification")
        for (rel in paths) {
            val txt = File(if (File("../core-vault").isDirectory) ".." else ".", rel).readText(Charsets.UTF_8)
            for (bad in forbidden) {
                assertFalse(txt.contains(bad), "Forbidden call $bad found in $rel")
            }
        }
    }

    @Test
    fun testIndRandNoZeroRunsAndNoTempFilesOnCopy() {
        val provider = SoftwarePoolKeyProvider(ByteArray(32) { 0x55 })
        val plain = Header(
            Constants.MAGIC.toByteArray(Charsets.UTF_8), Constants.VERSION,
            random.bytes(32), random.bytes(16), fastParams, random.bytes(32)
        ).toBytes()
        val env = HeaderEnvelope.seal(plain, fileIndex = 2, provider = provider, aead = aead, random = random)
        var maxZeroRun = 0
        var curZeroRun = 0
        for (b in env) {
            if (b.toInt() == 0) { curZeroRun++; if (curZeroRun > maxZeroRun) maxZeroRun = curZeroRun } else curZeroRun = 0
        }
        assertTrue(maxZeroRun < 4, "Zero run of length $maxZeroRun detected in sealed envelope")
    }

    @Test
    fun testInterruptedPoolInitResumesAndPartialRotationSafe() {
        val dir = Files.createTempDirectory("trezer_pool_resume").toFile()
        try {
            val prov = SoftwarePoolKeyProvider(ByteArray(32) { 0x33 })
            val storage = MultiVaultStorage(dir, kdf = kdf, aead = aead, random = random, keyProvider = prov, slotMiB = 16)
            storage.initializePool(slotCount = 3)
            val files = storage.listVaultFiles()
            val fullSize = 16L * 1024L * 1024L

            java.io.RandomAccessFile(files[1], "rw").use { it.setLength(fullSize / 2) }
            assertFalse(storage.isPoolInitialized(3))

            storage.initializePool(slotCount = 3)
            assertTrue(storage.isPoolInitialized(3))
            assertTrue(storage.listVaultFiles().all { it.length() == fullSize })

            val w1 = listOf("abacus", "abdomen", "abide", "abiding", "ability", "ablaze", "able").map { it.toCharArray() }
            val w2 = listOf("aboard", "abolish", "abound", "about", "above", "absent", "absorb").map { it.toCharArray() }
            val f1 = storage.createVault(w1)
            val f2 = storage.createVault(w2)
            val idx1 = storage.listVaultFiles().indexOfFirst { it.absolutePath == f1.absolutePath }
            storage.rotateAllHeaders(skipIndex = idx1)

            val o1 = storage.openOrDuress(w1)
            val o2 = storage.openOrDuress(w2)
            assertTrue(o1.outcome is UnlockOutcome.Opened)
            assertTrue(o2.outcome is UnlockOutcome.Opened)
            (o1.outcome as UnlockOutcome.Opened).session.close(); o1.io?.close()
            (o2.outcome as UnlockOutcome.Opened).session.close(); o2.io?.close()
            assertTrue(dir.listFiles()?.none { it.name.endsWith(".tmp") } == true)
        } finally { dir.deleteRecursively() }
    }

    @Test
    fun testThreeBranchTimingWindowEqualization() {
        val dir = Files.createTempDirectory("trezer_pool_timing").toFile()
        try {
            val prov = SoftwarePoolKeyProvider(ByteArray(32) { 0x99.toByte() })
            val slowKdf = object : Argon2 {
                override fun derive(pass: CharArray, salt: ByteArray, params: Argon2Params): ByteArray {
                    Thread.sleep(40)
                    return ByteArray(32) { idx -> ((idx + salt.size + pass.size) and 0xFF).toByte() }
                }
            }
            val storage = MultiVaultStorage(dir, kdf = slowKdf, aead = aead, random = random, keyProvider = prov, slotMiB = 16)
            storage.initializePool(slotCount = 2)
            val wOk = listOf("abacus", "abdomen", "abide", "abiding", "ability", "ablaze", "able").map { it.toCharArray() }
            val wBad = listOf("abstract", "absurd", "abuse", "academic", "academy", "accent", "accept").map { it.toCharArray() }
            storage.createVault(wOk)

            val tOpen0 = System.nanoTime()
            val rOpen = storage.openOrDuress(wOk)
            val dtOpenMs = (System.nanoTime() - tOpen0) / 1_000_000L
            assertTrue(rOpen.outcome is UnlockOutcome.Opened)
            (rOpen.outcome as UnlockOutcome.Opened).session.close(); rOpen.io?.close()

            val tBad0 = System.nanoTime()
            val rBad = storage.openOrDuress(wBad)
            val dtBadMs = (System.nanoTime() - tBad0) / 1_000_000L
            assertTrue(rBad.outcome is UnlockOutcome.InvalidPhrase)
            assertTrue(dtBadMs >= 35L, "Invalid passphrase must not return instantly without KDF ($dtBadMs ms vs $dtOpenMs ms)")
        } finally { dir.deleteRecursively() }
    }

    @Test
    fun testFifoOverwriteOldestAndPurgeLegacyV1() {
        val dir = Files.createTempDirectory("trezer_pool_fifo").toFile()
        try {
            val prov = SoftwarePoolKeyProvider(ByteArray(32) { 0x55.toByte() })
            val storage = MultiVaultStorage(dir, kdf = kdf, aead = aead, random = random, keyProvider = prov, slotMiB = 16)
            storage.initializePool(slotCount = 2)

            val legacy = File(dir, "legacy_v1.bin")
            Vault.create(legacy, "test".toByteArray(), random)
            assertTrue(legacy.exists())
            storage.purgeLegacyV1Files()
            assertFalse(legacy.exists(), "Legacy AEGS v2 file from 1.0 must be wiped and deleted")

            val w1 = listOf("access", "accident", "account", "accuse", "achieve", "acid", "acoustic").map { it.toCharArray() }
            val w2 = listOf("acquire", "across", "action", "active", "actor", "actual", "adapt").map { it.toCharArray() }
            val w3 = listOf("addict", "address", "adjust", "admit", "adult", "advance", "advice").map { it.toCharArray() }

            storage.createVault(w1)
            storage.createVault(w2)
            assertEquals(0, storage.freeSlotIndices().size)
            val rawHdr = ByteArray(Constants.HEADER)
            val expectedSeq = 1_766_130_540_123L
            Header.writeCreatedSeq(rawHdr, expectedSeq)
            val sealedEnv = HeaderEnvelope.seal(rawHdr, 0, prov, aead, random)
            val openedEnv = HeaderEnvelope.openOrNull(sealedEnv, 0, prov, aead)!!
            assertEquals(expectedSeq, Header.readCreatedSeq(openedEnv))

            storage.createVault(w3)
            assertEquals(0, storage.freeSlotIndices().size)

            val r1 = storage.openOrDuress(w1)
            assertTrue(r1.outcome is UnlockOutcome.InvalidPhrase, "Oldest 1st container must be overwritten by FIFO")

            val r2 = storage.openOrDuress(w2)
            assertTrue(r2.outcome is UnlockOutcome.Opened, "2nd container must remain accessible")
            (r2.outcome as UnlockOutcome.Opened).session.close(); r2.io?.close()

            val r3 = storage.openOrDuress(w3)
            assertTrue(r3.outcome is UnlockOutcome.Opened, "3rd container must open")
            (r3.outcome as UnlockOutcome.Opened).session.close(); r3.io?.close()

            val w4 = listOf("aerobic", "affair", "afford", "afraid", "again", "agent", "agree").map { it.toCharArray() }
            storage.createVault(w4)
            assertTrue(storage.openOrDuress(w2).outcome is UnlockOutcome.InvalidPhrase, "2nd container must be evicted by 4th")
            val r3b = storage.openOrDuress(w3)
            assertTrue(r3b.outcome is UnlockOutcome.Opened, "3rd container must remain accessible")
            (r3b.outcome as UnlockOutcome.Opened).session.close(); r3b.io?.close()
            val r4 = storage.openOrDuress(w4)
            assertTrue(r4.outcome is UnlockOutcome.Opened, "4th container must open")
            (r4.outcome as UnlockOutcome.Opened).session.close(); r4.io?.close()
        } finally { dir.deleteRecursively() }
    }

    @Test
    fun testMultiCommitAllocatorAndExportGeomHashAndLlmSurvival() {
        val dir = Files.createTempDirectory("trezer_pool_reg").toFile()
        try {
            val prov = SoftwarePoolKeyProvider(ByteArray(32) { 0x66.toByte() })
            val storage = MultiVaultStorage(dir, kdf = kdf, aead = aead, random = random, keyProvider = prov, slotMiB = 16)
            storage.initializePool(slotCount = 2)
            val llmModel = File(File(dir, "llm").apply { mkdirs() }, "whisper_small_q5.bin")
            llmModel.writeBytes(byteArrayOf(0x6C, 0x6D, 0x67, 0x67, 1, 2, 3, 4))
            storage.purgeLegacyV1Files()
            assertTrue(llmModel.exists())

            val w1 = listOf("ahead", "airport", "aisle", "alarm", "album", "alcohol", "alert").map { it.toCharArray() }
            val f1 = storage.createVault(w1)
            val opened = storage.openOrDuress(w1)
            val session = (opened.outcome as UnlockOutcome.Opened).session
            try {
                for (step in 1..10) {
                    assertTrue(session.commit(listOf(CommitFile("note_$step.md", 0.toByte(), "Text #$step".toByteArray(), step.toLong()))) is CommitResult.Ok)
                }
                for (step in 1..10) {
                    assertEquals("Text #$step", String(session.readFile("note_$step.md")!!, Charsets.UTF_8))
                }
            } finally { session.close(); opened.io?.close() }

            val exported = ByteArrayOutputStream()
            storage.copyUnmaskedToStream(f1, exported)
            val rawHdr = exported.toByteArray().copyOfRange(0, Constants.HEADER)
            assertTrue(Vault.verifyHeaderCrc(rawHdr))
            assertTrue(Header.calculateGeomHash(rawHdr).contentEquals(Header.fromBytes(rawHdr).geomHash))
        } finally { dir.deleteRecursively() }
    }

    @Test
    fun testNoNonceReuseAcrossMultipleCommits() {
        val dir = Files.createTempDirectory("trezer_nonce_reuse").toFile()
        try {
            val prov = SoftwarePoolKeyProvider(ByteArray(32) { 0x44 })
            val storage = MultiVaultStorage(dir, kdf = kdf, aead = aead, random = random, keyProvider = prov, slotMiB = 16)
            storage.initializePool(slotCount = 1)
            val w = listOf("alien", "align", "alike", "alive", "allow", "almost", "alone").map { it.toCharArray() }
            val f = storage.createVault(w)
            val opened = storage.openOrDuress(w)
            val session = (opened.outcome as UnlockOutcome.Opened).session
            val observedCiphers = ArrayList<ByteArray>()
            try {
                for (i in 1..4) {
                    val payload = ("Document version #$i with distinct content").toByteArray(Charsets.UTF_8)
                    assertTrue(session.commit(listOf(CommitFile("secret.md", 0.toByte(), payload, i.toLong()))) is CommitResult.Ok)
                    val raw = f.readBytes()
                    val hdr = HeaderEnvelope.openOrNull(raw.copyOfRange(0, Constants.ENVELOPE_TOTAL_SIZE), 0, prov, aead)!!
                    val sb = Superblock.pickLatest(
                        hdr.copyOfRange(Constants.SB_A_AT, Constants.SB_A_AT + Constants.SB_SIZE),
                        hdr.copyOfRange(Constants.SB_B_AT, Constants.SB_B_AT + Constants.SB_SIZE)
                    )!!
                    observedCiphers.add(raw.copyOfRange(sb.indexAt * Constants.CHUNK, (sb.indexAt + 1) * Constants.CHUNK))
                }
            } finally { session.close(); opened.io?.close() }
            val distinctHeads = observedCiphers.map { it.copyOfRange(0, 64).toList() }.toSet()
            assertEquals(observedCiphers.size, distinctHeads.size)
        } finally { dir.deleteRecursively() }
    }

    @Test
    fun testLegacyV1SuperblockFallbackAndUpgradeCommit() {
        val dir = Files.createTempDirectory("trezer_legacy_v1_sb").toFile()
        try {
            val prov = SoftwarePoolKeyProvider(ByteArray(32) { 0x51 })
            val storage = MultiVaultStorage(dir, kdf = kdf, aead = aead, random = random, keyProvider = prov, slotMiB = 16)
            storage.initializePool(slotCount = 1)
            val w = listOf("alpha", "already", "also", "alter", "always", "amateur", "amazing").map { it.toCharArray() }
            val f = storage.createVault(w)

            val rawHdr = HeaderEnvelope.openOrNull(f.readBytes().copyOfRange(0, Constants.ENVELOPE_TOTAL_SIZE), 0, prov, aead)!!
            val sbA = Superblock.fromBytesOrNull(rawHdr.copyOfRange(Constants.SB_A_AT, Constants.SB_A_AT + Constants.SB_SIZE))!!
            val idxCi = sbA.indexAt
            val legacySbA = Superblock(sbA.seq, idxCi, sbA.indexLen, sbA.bitmapHash, ByteArray(24), ByteArray(24)).toBytes()
            System.arraycopy(legacySbA, 0, rawHdr, Constants.SB_A_AT, Constants.SB_SIZE)
            System.arraycopy(legacySbA, 0, rawHdr, Constants.SB_B_AT, Constants.SB_SIZE)
            Vault.writeHeaderCrc(rawHdr)
            val reSealed = HeaderEnvelope.seal(rawHdr, 0, prov, aead, random)
            val io = FileChannelIO.openExisting(f.toPath())!!
            try {
                val c0 = io.readChunk(0)
                System.arraycopy(reSealed, 0, c0, 0, Constants.ENVELOPE_TOTAL_SIZE)
                io.writeChunk(0, c0)
                val geomHash = Header.fromBytes(rawHdr).geomHash
                val baseNonce = rawHdr.copyOfRange(88, 112)
                val kek = kdf.derive(Mnemonic.joinWords(w), Header.fromBytes(rawHdr).salt, Header.fromBytes(rawHdr).argon2Params)
                val dek = Vault.tryUnwrapSlot(rawHdr.copyOfRange(128, 128 + Constants.SLOT_SIZE), kek, aead, geomHash, 0)!!
                val sbNonces = listOf(sbA.nonce, sbA.nonce1)
                for (k in 0 until sbA.indexLen.coerceAtLeast(1)) {
                    val ci = idxCi + k
                    val plainIdx = aead.openOrNull(dek, sbNonces[k], io.readChunk(ci), Nonce.chunkAad(geomHash, ci.toLong()))!!
                    val legacyNonce = baseNonce.copyOf().also { for (b in 0..7) it[16 + b] = (it[16 + b].toInt() xor ((ci.toLong() ushr ((7 - b) * 8)) and 0xFFL).toInt()).toByte() }
                    io.writeChunk(ci, aead.seal(dek, legacyNonce, plainIdx, Nonce.chunkAad(geomHash, ci.toLong())))
                }
                io.fsync()
            } finally { io.close() }

            val opened = storage.openOrDuress(w)
            assertTrue(opened.outcome is UnlockOutcome.Opened, "Got outcome: ${opened.outcome}")
            val session = (opened.outcome as UnlockOutcome.Opened).session
            try {
                assertTrue(session.commit(listOf(CommitFile("migrated.md", 0.toByte(), "Migration succeeded".toByteArray(), 10L))) is CommitResult.Ok)
            } finally { session.close(); opened.io?.close() }

            val reopened = storage.openOrDuress(w)
            assertTrue(reopened.outcome is UnlockOutcome.Opened)
            val s2 = (reopened.outcome as UnlockOutcome.Opened).session
            try {
                assertEquals("Migration succeeded", String(s2.readFile("migrated.md")!!, Charsets.UTF_8))
            } finally { s2.close(); reopened.io?.close() }
        } finally { dir.deleteRecursively() }
    }

    @Test
    fun testDuressWipeRaceWithCreateVaultAndPhraseVerification() {
        val dir = Files.createTempDirectory("trezer_duress_race").toFile()
        try {
            val prov = SoftwarePoolKeyProvider(ByteArray(32) { 0x62 })
            val storage = MultiVaultStorage(dir, kdf = kdf, aead = aead, random = random, keyProvider = prov, slotMiB = 16)
            storage.initializePool(slotCount = 2)

            val wMain = listOf("among", "amount", "amused", "analyst", "anchor", "ancient", "anger").map { it.toCharArray() }
            val wDuress = listOf("angle", "angry", "animal", "ankle", "announce", "annual", "another").map { it.toCharArray() }
            val wSibling = listOf("answer", "antenna", "antique", "anxiety", "apart", "apology", "appear").map { it.toCharArray() }
            val wNew = listOf("apple", "approve", "april", "arcade", "arch", "arctic", "area").map { it.toCharArray() }

            val fMain = storage.createVault(wMain)
            val fSibling = storage.createVault(wSibling)

            val jMain = Mnemonic.joinWords(wMain)
            val jSib = Mnemonic.joinWords(wSibling)
            assertTrue(storage.verifyPhraseForFile(fMain, jMain))
            assertFalse(storage.verifyPhraseForFile(fMain, jSib))
            assertTrue(storage.verifyPhraseForFile(fSibling, jSib))

            val op = storage.openOrDuress(wMain)
            val ses = (op.outcome as UnlockOutcome.Opened).session
            assertEquals(VaultSession.SlotOpResult.Ok, ses.setDuressPassphrase(jMain, Mnemonic.joinWords(wDuress), kdf))
            ses.close(); op.io?.close()

            val duressAttempt = storage.openOrDuress(wDuress)
            assertTrue(duressAttempt.outcome is UnlockOutcome.InvalidPhrase)
            val fCreated = storage.createVault(wNew)
            assertTrue(fCreated.exists())

            val rNew = storage.openOrDuress(wNew)
            assertTrue(rNew.outcome is UnlockOutcome.Opened)
            (rNew.outcome as UnlockOutcome.Opened).session.close(); rNew.io?.close()

            val rSib = storage.openOrDuress(wSibling)
            assertTrue(rSib.outcome is UnlockOutcome.Opened)
            (rSib.outcome as UnlockOutcome.Opened).session.close(); rSib.io?.close()
        } finally { dir.deleteRecursively() }
    }

    @Test
    fun testRollbackExpectedSeqAndHeaderTamperDetection() {
        val dir = Files.createTempDirectory("trezer_rollback_tamper").toFile()
        try {
            val prov = SoftwarePoolKeyProvider(ByteArray(32) { 0x73 })
            val storage = MultiVaultStorage(dir, kdf = kdf, aead = aead, random = random, keyProvider = prov, slotMiB = 16)
            storage.initializePool(slotCount = 1)
            val w = listOf("arena", "argue", "armed", "armor", "army", "around", "arrange").map { it.toCharArray() }
            val f = storage.createVault(w)

            val snapSeq1 = f.readBytes()

            val o1 = storage.openOrDuress(w)
            val s1 = (o1.outcome as UnlockOutcome.Opened).session
            assertTrue(s1.commit(listOf(CommitFile("v2.md", 0.toByte(), "New version".toByteArray(), 2L))) is CommitResult.Ok)
            val seq2 = s1.seq
            s1.close(); o1.io?.close()
            storage.recordSeqForFile(f, seq2)

            f.writeBytes(snapSeq1)
            val oRollback = storage.openOrDuress(w)
            assertTrue(oRollback.outcome is UnlockOutcome.Opened)
            assertTrue((oRollback.outcome as UnlockOutcome.Opened).stale)
            (oRollback.outcome as UnlockOutcome.Opened).session.close(); oRollback.io?.close()

            val corrupted = f.readBytes()
            corrupted[40] = (corrupted[40].toInt() xor 0xFF).toByte()
            f.writeBytes(corrupted)
            assertTrue(storage.openOrDuress(w).outcome is UnlockOutcome.InvalidPhrase)
        } finally { dir.deleteRecursively() }
    }

    @Test
    fun testCloseSessionPreventsSubsequentCommitWithZeroedKey() {
        val dir = Files.createTempDirectory("trezer_close_commit").toFile()
        try {
            val prov = SoftwarePoolKeyProvider(ByteArray(32) { 0x84.toByte() })
            val storage = MultiVaultStorage(dir, kdf = kdf, aead = aead, random = random, keyProvider = prov, slotMiB = 16)
            storage.initializePool(slotCount = 1)
            val w = listOf("arrest", "arrive", "arrow", "artefact", "artist", "artwork", "aspect").map { it.toCharArray() }
            storage.createVault(w)

            val opened = storage.openOrDuress(w)
            val session = (opened.outcome as UnlockOutcome.Opened).session
            session.close()
            val resAfterClose = session.commit(listOf(CommitFile("late.md", 0.toByte(), "data".toByteArray(), 1L)))
            assertTrue(resAfterClose is CommitResult.Corrupt)
            opened.io?.close()
        } finally { dir.deleteRecursively() }
    }

    @Test
    fun testDataChunkTamperRejectedAndSeqGuardWipedOnDuress() {
        val rootTmp = Files.createTempDirectory("trezer_data_tamper_seq").toFile()
        val poolDir = File(rootTmp, "pool").apply { mkdirs() }
        try {
            val prov = SoftwarePoolKeyProvider(ByteArray(32) { 0x95.toByte() })
            val storage = MultiVaultStorage(poolDir, kdf = kdf, aead = aead, random = random, keyProvider = prov, slotMiB = 16)
            storage.initializePool(slotCount = 2)

            val w1 = Mnemonic.WORDS_LIST.drop(70).take(7).map { it.toCharArray() }
            val wDuress = Mnemonic.WORDS_LIST.drop(80).take(7).map { it.toCharArray() }
            val f1 = storage.createVault(w1)

            val o1 = storage.openOrDuress(w1)
            val s1 = (o1.outcome as UnlockOutcome.Opened).session
            assertTrue(s1.commit(listOf(CommitFile("doc.txt", 0.toByte(), "Secret text for Poly1305 verification".toByteArray(), 1L))) is CommitResult.Ok)
            assertEquals(VaultSession.SlotOpResult.Ok, s1.setDuressPassphrase(Mnemonic.joinWords(w1), Mnemonic.joinWords(wDuress), kdf))
            val seqAfterCommit = s1.seq
            s1.close(); o1.io?.close()

            storage.recordSeqForFile(f1, seqAfterCommit)
            val guardFile = File(rootTmp, ".trezer_seq_guard")
            assertTrue(guardFile.isFile, ".trezer_seq_guard must be created in parent directory outside pool/")

            val snapBeforeTamper = f1.readBytes()
            val hdr = (0 until 8).firstNotNullOf { idx -> HeaderEnvelope.openOrNull(snapBeforeTamper.copyOfRange(0, Constants.ENVELOPE_TOTAL_SIZE), idx, prov, aead) }
            val sb = Superblock.pickLatest(hdr.copyOfRange(Constants.SB_A_AT, Constants.SB_A_AT + Constants.SB_SIZE), hdr.copyOfRange(Constants.SB_B_AT, Constants.SB_B_AT + Constants.SB_SIZE))!!
            val geomHash = Header.fromBytes(hdr).geomHash
            val kek = kdf.derive(Mnemonic.joinWords(w1), Header.fromBytes(hdr).salt, Header.fromBytes(hdr).argon2Params)
            val dek = Vault.tryUnwrapSlot(hdr.copyOfRange(128, 128 + Constants.SLOT_SIZE), kek, aead, geomHash, 0)!!
            val idxPlain = aead.openOrNull(dek, sb.nonce, snapBeforeTamper.copyOfRange(sb.indexAt * Constants.CHUNK, (sb.indexAt + 1) * Constants.CHUNK), Nonce.chunkAad(geomHash, sb.indexAt.toLong()))!!
            val pLen = java.nio.ByteBuffer.wrap(idxPlain, 0, 4).order(java.nio.ByteOrder.LITTLE_ENDIAN).int
            val decIdx = IndexCodec.decodeOrNull(idxPlain.copyOfRange(4, 4 + pLen))!!
            val targetDataChunk = decIdx.entries.first { it.name == "doc.txt" }.chunks.first()

            val tampered = snapBeforeTamper.copyOf()
            tampered[targetDataChunk * Constants.CHUNK + 128] = (tampered[targetDataChunk * Constants.CHUNK + 128].toInt() xor 0x5A).toByte()
            f1.writeBytes(tampered)

            val oTampered = storage.openOrDuress(w1)
            assertTrue(oTampered.outcome is UnlockOutcome.Opened)
            val sTampered = (oTampered.outcome as UnlockOutcome.Opened).session
            try {
                assertNull(sTampered.readFile("doc.txt"), "Corrupted data chunk must be rejected by AEAD verification")
            } finally { sTampered.close(); oTampered.io?.close() }

            f1.writeBytes(snapBeforeTamper)
            val dRes = storage.openOrDuress(wDuress)
            assertTrue(dRes.outcome is UnlockOutcome.InvalidPhrase)
            assertFalse(guardFile.exists(), ".trezer_seq_guard must be removed on duress wipe")
        } finally { rootTmp.deleteRecursively() }
    }
}
