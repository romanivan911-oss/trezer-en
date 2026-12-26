package app.aegis.vault.whisper

import android.app.ActivityManager
import android.content.Context
import java.io.File

private const val HF_BASE = "https://huggingface.co/URSco/trezer-en-whisper/resolve/main/"

enum class WhisperPreset(
    val id: String,
    val title: String,
    val quality: String,
    val fileName: String,
    val expectedBytes: Long,
    val expectedSha256: String,
    val approxMb: Int,
    val minAudioCtx: Int,
    val audioCtxPad: Int,
    val maxTokensCap: Int,
    val maxRecordSeconds: Int,
    val wrongModelHint: String,
    val downloadUrl: String
) {
    MAX(
        id = "max", title = "Max",
        quality = "small.en · q8_0 · 252 MB · up to 30 s — best accuracy (8–12 GB RAM)",
        fileName = "whisper_small_en_q8.bin", expectedBytes = 264_477_561L,
        expectedSha256 = "67a179f608ea6114bd3fdb9060e762b588a3fb3bd00c4387971be4d177958067", approxMb = 252,
        minAudioCtx = 320, audioCtxPad = 24, maxTokensCap = 448, maxRecordSeconds = 30,
        wrongModelHint = "requires ggml-small.en-q8_0.bin (264 477 561 bytes)",
        downloadUrl = HF_BASE + "ggml-small.en-q8_0.bin"
    ),
    BALANCE(
        id = "balance", title = "Balance",
        quality = "small.en · q5_1 · 181 MB · up to 30 s — high accuracy (6+ GB RAM)",
        fileName = "whisper_small_en_q5.bin", expectedBytes = 190_098_681L,
        expectedSha256 = "bfdff4894dcb76bbf647d56263ea2a96645423f1669176f4844a1bf8e478ad30", approxMb = 181,
        minAudioCtx = 256, audioCtxPad = 24, maxTokensCap = 384, maxRecordSeconds = 30,
        wrongModelHint = "requires ggml-small.en-q5_1.bin (190 098 681 bytes)",
        downloadUrl = HF_BASE + "ggml-small.en-q5_1.bin"
    ),
    FAST(
        id = "fast", title = "Fast",
        quality = "base.en · q5_1 · 59 MB · up to 15 s — optimal for 4 GB RAM",
        fileName = "whisper_base_en_q5.bin", expectedBytes = 59_721_011L,
        expectedSha256 = "4baf70dd0d7c4247ba2b81fafd9c01005ac77c2f9ef064e00dcf195d0e2fdd2f", approxMb = 59,
        minAudioCtx = 192, audioCtxPad = 24, maxTokensCap = 320, maxRecordSeconds = 15,
        wrongModelHint = "requires ggml-base.en-q5_1.bin (59 721 011 bytes)",
        downloadUrl = HF_BASE + "ggml-base.en-q5_1.bin"
    ),
    MINIMUM(
        id = "minimum", title = "Minimum",
        quality = "tiny.en · q5_1 · 32 MB · up to 15 s — for 3–4 GB RAM and slower CPUs",
        fileName = "whisper_tiny_en_q5.bin", expectedBytes = 32_166_155L,
        expectedSha256 = "c77c5766f1cef09b6b7d47f21b546cbddd4157886b3b5d6d4f709e91e66c7c2b", approxMb = 32,
        minAudioCtx = 192, audioCtxPad = 16, maxTokensCap = 256, maxRecordSeconds = 15,
        wrongModelHint = "requires ggml-tiny.en-q5_1.bin (32 166 155 bytes)",
        downloadUrl = HF_BASE + "ggml-tiny.en-q5_1.bin"
    );

    companion object {
        fun byId(id: String?): WhisperPreset = values().firstOrNull { it.id == id } ?: BALANCE
        fun all(): List<WhisperPreset> = values().toList()
    }
}

data class DeviceProfile(val ramMb: Int, val availMb: Int, val bigCores: Int) {
    val tier: Int get() = when {
        ramMb <= 4_600 -> 1
        ramMb <= 6_800 -> 2
        else -> 3
    }
    val recommendedThreads: Int get() = when (tier) {
        1 -> bigCores.coerceIn(2, 3)
        2 -> bigCores.coerceIn(2, 4)
        else -> bigCores.coerceIn(4, 6)
    }
    val maxAudioCtxCap: Int get() = when (tier) {
        1 -> 768
        2 -> 1152
        else -> 1500
    }
    val useFlashAttn: Boolean get() = tier >= 2
    val isRamSupported: Boolean get() = ramMb >= 2_800
}

object WhisperPresets {
    private const val PREF = "whisper_preset"
    private const val KEY_ID = "id"
    private const val KEY_MS_PER_TOK = "ms_per_ctx_tok"

    fun detect(context: Context): DeviceProfile {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val mi = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(mi)
        val totalMb = (mi.totalMem / (1024L * 1024L)).toInt().coerceAtLeast(1024)
        val availMb = (mi.availMem / (1024L * 1024L)).toInt().coerceAtLeast(256)
        return DeviceProfile(totalMb, availMb, bigCores())
    }

    fun bigCores(): Int {
        val freqs = (0 until 8).map { cpu ->
            runCatching { File("/sys/devices/system/cpu/cpu$cpu/cpufreq/cpuinfo_max_freq").readText().trim().toLongOrNull() ?: 0L }.getOrDefault(0L)
        }
        val max = freqs.maxOrNull() ?: 0L
        if (max <= 0L) return 3
        val big = freqs.count { it > 0 && it * 10 >= max * 7 }
        return big.coerceIn(2, 6)
    }

    fun recommend(context: Context): WhisperPreset = detect(context).let {
        when {
            it.ramMb <= 3_200 -> WhisperPreset.MINIMUM
            it.tier == 1 -> WhisperPreset.FAST
            it.tier == 2 -> WhisperPreset.BALANCE
            else -> WhisperPreset.MAX
        }
    }

    fun current(context: Context): WhisperPreset {
        val sp = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        val id = sp.getString(KEY_ID, null) ?: recommend(context).also { sp.edit().putString(KEY_ID, it.id).apply() }.id
        return WhisperPreset.byId(id)
    }

    fun select(context: Context, preset: WhisperPreset) {
        context.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putString(KEY_ID, preset.id).apply()
    }

    fun recordSpeed(context: Context, encMs: Long, audioCtx: Int) {
        if (encMs <= 0 || audioCtx <= 0) return
        context.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putFloat(KEY_MS_PER_TOK, encMs.toFloat() / audioCtx).apply()
    }

    fun speedMsPerCtxTok(context: Context): Float =
        context.getSharedPreferences(PREF, Context.MODE_PRIVATE).getFloat(KEY_MS_PER_TOK, 0f)

    fun estimateFiveSecondsMs(context: Context): Int =
        speedMsPerCtxTok(context).let { if (it <= 0f) 0 else (it * 266f).toInt() }
}
