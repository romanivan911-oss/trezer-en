package app.aegis.vault

import android.Manifest
import android.view.View
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import app.aegis.vault.audio.PttRecorder
import kotlinx.coroutines.delay

@Composable
fun EditorScreen(
    coordinator: EditorCoordinator, onClose: () -> Unit, onUserActivity: () -> Unit,
    maxRecordSeconds: Int = 30,
    onVoiceRecorded: (pcmBytes: ByteArray, onTranscribed: (String) -> Unit) -> Unit = { b, _ -> b.fill(0) },
    onWarmupModel: () -> Unit = {},
    onLockNow: () -> Unit = {}, voiceEngineState: () -> LlmEngineState = { LlmEngineState.Ready },
    onDiagEvent: (String) -> Unit = {}
) {
    val context = LocalContext.current; val view: View = LocalView.current
    var state by remember { mutableStateOf(coordinator.currentState()) }
    val initEd = (state as? EditorState.Editing) ?: (state as? EditorState.SaveFailed)?.previous
    var fieldValue by remember { mutableStateOf(TextFieldValue(initEd?.text.orEmpty(), TextRange(initEd?.text?.length ?: 0))) }
    val recorder = remember { PttRecorder(context) }
    LaunchedEffect(maxRecordSeconds) { recorder.setMaxDurationSeconds(maxRecordSeconds) }
    var isHoldingMic by remember { mutableStateOf(false) }; var micDenied by remember { mutableStateOf(false) }
    var micGrantedHint by remember { mutableStateOf(false) }; var voiceSeconds by remember { mutableStateOf(0) }
    var voiceStatus by remember { mutableStateOf<String?>(null) }
    val micLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted -> micDenied = !granted; micGrantedHint = granted }
    LaunchedEffect(Unit) { onWarmupModel() }
    DisposableEffect(Unit) { onDispose { recorder.onBackground() } }
    DisposableEffect(isHoldingMic) { if (isHoldingMic) view.keepScreenOn = true; onDispose { view.keepScreenOn = false } }

    fun transcribe(pcm: ByteArray) {
        if (pcm.isEmpty()) { voiceStatus = "Recording is empty — no audio captured"; onDiagEvent("MIC_RECORD_ERROR"); return }
        voiceStatus = "Transcribing…"
        onVoiceRecorded(pcm) { recognized ->
            if (recognized.isNotBlank()) {
                val cur = fieldValue.text; val pos = fieldValue.selection.end.coerceIn(0, cur.length)
                val ins = (if (pos > 0 && !cur[pos - 1].isWhitespace()) " " else "") + recognized
                val next = cur.substring(0, pos) + ins + cur.substring(pos)
                fieldValue = TextFieldValue(next, TextRange(pos + ins.length)); coordinator.onTextChanged(next, pos, pos + ins.length); state = coordinator.currentState(); voiceStatus = null
            } else {
                voiceStatus = when (val e = voiceEngineState()) {
                    is LlmEngineState.NotInstalled -> "Speech recognition model is not installed"
                    is LlmEngineState.Loading -> "Model is still loading — try again in a few seconds"
                    is LlmEngineState.Unavailable -> "Speech recognition unavailable: ${e.reason}"
                    is LlmEngineState.Ready -> "No speech detected"
                }
                onDiagEvent("MIC_RECORD_ERROR")
            }
        }
    }

    fun stopRecording() { if (isHoldingMic) { isHoldingMic = false; val pcm = recorder.stopAndTake(); onDiagEvent("MIC_RECORD_STOP"); transcribe(pcm) } }

    LaunchedEffect(isHoldingMic) {
        if (!isHoldingMic) return@LaunchedEffect
        while (isHoldingMic && recorder.isRecording()) { delay(200L); voiceSeconds = (recorder.recordedBytes() / 32_000).coerceIn(0, 30) }
        if (isHoldingMic) stopRecording()
    }

    val editing = (state as? EditorState.Editing) ?: (state as? EditorState.SaveFailed)?.previous
    val bannerError = (state as? EditorState.SaveFailed)?.reason ?: when { micDenied -> "Voice dictation requires microphone access. Typing is always available"; micGrantedHint -> "Permission granted. Press and hold the dictation button again"; else -> null }

    VaultEditorScreen(
        title = editing?.docName ?: "", format = editing?.format ?: Format.TXT, value = fieldValue,
        onChange = { next -> val (f, t) = changedRange(fieldValue.text, next.text); fieldValue = next; coordinator.onTextChanged(next.text, f, t); state = coordinator.currentState() },
        onApplyBlockStyle = { st -> coordinator.onTextChanged(fieldValue.text, fieldValue.selection.start, fieldValue.selection.end); coordinator.applyBlockStyle(st); val upd = (coordinator.currentState() as? EditorState.Editing)?.text ?: fieldValue.text; fieldValue = TextFieldValue(upd, TextRange(upd.length)); state = coordinator.currentState() },
        dirty = editing?.dirty == true, saveFailedReason = bannerError, statusMessage = voiceStatus ?: if (isHoldingMic) "Recording… ($voiceSeconds / $maxRecordSeconds s)" else null,
        isHoldingMic = isHoldingMic, voiceSeconds = voiceSeconds,
        onMicPressChanged = { pressed ->
            if (pressed) {
                if (voiceStatus == "Transcribing…") return@VaultEditorScreen
                micGrantedHint = false
                if (!recorder.hasPermission()) micLauncher.launch(Manifest.permission.RECORD_AUDIO)
                else if (recorder.start()) { onWarmupModel(); micDenied = false; voiceSeconds = 0; voiceStatus = null; isHoldingMic = true; onDiagEvent("MIC_RECORD_START") }
                else { micDenied = true; isHoldingMic = false; voiceStatus = "Failed to start microphone"; onDiagEvent("MIC_RECORD_ERROR") }
            } else stopRecording()
        },
        onSave = { recorder.onBackground(); coordinator.save(System.currentTimeMillis()); state = coordinator.currentState() },
        onRequestClose = { recorder.onBackground(); onClose() }, onUserActivity = onUserActivity, onLockNow = { recorder.onBackground(); onLockNow() }
    )
}

private fun changedRange(old: String, new: String): Pair<Int, Int> {
    var prefix = 0; val m = minOf(old.length, new.length)
    while (prefix < m && old[prefix] == new[prefix]) prefix++
    var suffix = 0
    while (suffix < m - prefix && old[old.length - 1 - suffix] == new[new.length - 1 - suffix]) suffix++
    return prefix to (new.length - suffix)
}
