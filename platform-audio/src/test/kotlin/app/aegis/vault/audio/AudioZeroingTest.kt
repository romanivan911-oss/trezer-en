package app.aegis.vault.audio

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class AudioZeroingTest {
    @Test
    fun `ptt buffer enforces 30s auto-stop and zeroes memory on background or wipe`() {
        val ptt = PttAudioBuffer()
        ptt.start(nowMs = 1_000L)
        assertTrue(ptt.isRecording())

        val chunk = ByteArray(3_200) { 0x42 }
        assertTrue(ptt.append(chunk, nowMs = 1_100L))
        assertEquals(3_200, ptt.recordedBytes())

        val snap = ptt.snapshotCopy()
        assertEquals(3_200, snap.size)
        assertTrue(snap.all { it == 0x42.toByte() })
        snap.fill(0)

        assertFalse(ptt.append(chunk, nowMs = 31_000L))
        assertFalse(ptt.isRecording())

        ptt.onBackground()
        assertEquals(0, ptt.recordedBytes())
        assertEquals(0, ptt.snapshotCopy().size)
    }

    @Test
    fun `ptt buffer stops automatically when reaching 960000 bytes capacity`() {
        val ptt = PttAudioBuffer()
        ptt.start(nowMs = 0L)
        val half = ByteArray(AudioConstants.MAX_PCM_BYTES / 2) { 0x11 }
        assertTrue(ptt.append(half, nowMs = 5_000L))
        assertFalse(ptt.append(half, nowMs = 10_000L))
        assertFalse(ptt.isRecording())
        assertEquals(AudioConstants.MAX_PCM_BYTES, ptt.recordedBytes())

        ptt.wipe()
        assertEquals(0, ptt.recordedBytes())
    }
}
