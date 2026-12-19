package app.aegis.vault

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

@Composable
fun VaultEditorScreen(
    title: String, format: Format = Format.TXT, value: TextFieldValue, onChange: (TextFieldValue) -> Unit,
    onApplyBlockStyle: (BlockStyle) -> Unit = {}, dirty: Boolean, saveFailedReason: String?,
    statusMessage: String? = null, isHoldingMic: Boolean = false, voiceSeconds: Int = 0,
    onMicPressChanged: (Boolean) -> Unit = {}, onSave: () -> Unit, onRequestClose: () -> Unit,
    onUserActivity: () -> Unit, onLockNow: () -> Unit
) {
    val buffer = remember { SecureKeyBuffer(2048) }
    var rev by remember { mutableStateOf(0) }
    var showDiscard by remember { mutableStateOf(false) }
    var justSaved by remember { mutableStateOf(false) }
    DisposableEffect(Unit) { onDispose { buffer.wipe() } }
    LaunchedEffect(justSaved) { if (justSaved) { delay(1500L); justSaved = false } }
    androidx.activity.compose.BackHandler { if (dirty) showDiscard = true else onRequestClose() }

    if (showDiscard) {
        AlertDialog(
            onDismissRequest = { showDiscard = false }, title = { Text("Unsaved changes") }, text = { Text("Save before leaving?") },
            confirmButton = { TextButton(onClick = { showDiscard = false; onSave() }) { Text("Save") } },
            dismissButton = { Row { TextButton(onClick = { showDiscard = false; onRequestClose() }) { Text("Discard") }; TextButton(onClick = { showDiscard = false }) { Text("Cancel") } } }
        )
    }

    Surface(modifier = Modifier.fillMaxSize(), color = TrezerColors.Background) {
        Column(modifier = Modifier.fillMaxSize().statusBarsPadding().windowInsetsPadding(WindowInsets.navigationBars).padding(top = 56.dp)) {
            Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(title, fontWeight = FontWeight.Bold, maxLines = 1, color = TrezerColors.TextPrimary, modifier = Modifier.weight(1f))
                if (dirty) Text("unsaved", fontSize = 12.sp, color = TrezerColors.TextCaption)
            }
            Box(modifier = Modifier.fillMaxWidth().height(22.dp).padding(horizontal = 16.dp), contentAlignment = Alignment.CenterStart) {
                val msg = saveFailedReason ?: statusMessage
                if (msg != null) Text(msg, color = if (saveFailedReason != null) TrezerColors.ErrorRed else TrezerColors.TextCaption, fontSize = 13.sp, maxLines = 1)
            }
            Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (format == Format.MD) listOf(BlockStyle.PLAIN to "Text", BlockStyle.HEADING to "Heading", BlockStyle.BULLET_LIST to "List", BlockStyle.QUOTE to "Quote").forEach { (st, lbl) ->
                    Box(modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(TrezerColors.ProgressTrack).clickable { onUserActivity(); onApplyBlockStyle(st) }.padding(horizontal = 8.dp, vertical = 7.dp)) { Text(lbl, fontSize = 12.sp, color = TrezerColors.TextPrimary) }
                }
                Box(modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(TrezerColors.ProgressTrack).clickable { onUserActivity(); val c = value.selection.end.coerceIn(0, value.text.length); val p = if (c > 0 && value.text[c - 1] != '\n') "\n" else ""; val t = "$p| Column 1 | Column 2 |\n| --- | --- |\n|  |  |\n"; onChange(value.copy(text = value.text.substring(0, c) + t + value.text.substring(c), selection = TextRange(c + p.length + 28))) }.padding(horizontal = 8.dp, vertical = 7.dp)) { Text("+ Table", fontSize = 12.sp, color = TrezerColors.TextPrimary) }
                Box(modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(TrezerColors.ProgressTrack).clickable { onUserActivity(); val c = value.selection.end.coerceIn(0, value.text.length); val p = if (c > 0 && value.text[c - 1] != '\n') "\n" else ""; val r = "$p|  |  |\n"; onChange(value.copy(text = value.text.substring(0, c) + r + value.text.substring(c), selection = TextRange(c + p.length + 2))) }.padding(horizontal = 8.dp, vertical = 7.dp)) { Text("+ Row", fontSize = 12.sp, color = TrezerColors.TextPrimary) }
            }
            VaultEditorField(value = value, onChange = { v -> onChange(v); onUserActivity() }, modifier = Modifier.weight(1f).padding(horizontal = 16.dp, vertical = 6.dp))
            Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TrezerSecondaryButton(text = "Notes", onClick = { onUserActivity(); if (dirty) showDiscard = true else onRequestClose() }, modifier = Modifier.weight(1f))
                TrezerPrimaryButton(text = if (justSaved) "Saved ✓" else "Save", enabled = true, onClick = { onUserActivity(); onSave(); justSaved = true }, modifier = Modifier.weight(1f))
            }
            Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp).clip(RoundedCornerShape(10.dp)).background(if (isHoldingMic) MaterialTheme.colorScheme.errorContainer else TrezerColors.ProgressTrack).pointerInput(Unit) { detectTapGestures(onPress = { onMicPressChanged(true); tryAwaitRelease(); onMicPressChanged(false) }) }, contentAlignment = Alignment.Center) {
                    Text(if (isHoldingMic) "Recording: ${voiceSeconds}s / 30s" else "Hold to dictate", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
                FilledTonalButton(onClick = { buffer.wipe(); onLockNow() }, colors = ButtonDefaults.filledTonalButtonColors(containerColor = TrezerColors.ErrorRed, contentColor = Color.White), shape = RoundedCornerShape(10.dp), modifier = Modifier.defaultMinSize(minWidth = 144.dp, minHeight = 48.dp)) { Icon(Icons.Filled.Lock, contentDescription = null, tint = Color.White); Spacer(Modifier.width(6.dp)); Text("Lock", color = Color.White, fontWeight = FontWeight.Bold) }
            }
            VaultKeyboard(
                buffer = buffer, revision = rev, dictionary = emptyList(), mode = PhraseInputMode.Enter, showSpace = true, submitEnabled = true, submitLabel = "Save",
                onNextField = null, onBackspaceAction = { onChange(deleteCharBeforeCursor(value)); onUserActivity(); rev++ },
                onEnterAction = { val c = value.selection.end.coerceIn(0, value.text.length); onChange(value.copy(text = value.text.substring(0, c) + '\n' + value.text.substring(c), selection = TextRange(c + 1))); onUserActivity(); rev++ },
                longPressDeletesWord = false,
                onBufferChanged = { val raw = buffer.copyToCharArray(); buffer.wipe(); try { var cur = value; for (ch in raw) { val c = cur.selection.end.coerceIn(0, cur.text.length); cur = cur.copy(text = cur.text.substring(0, c) + ch + cur.text.substring(c), selection = TextRange(c + 1)) }; onChange(cur) } finally { raw.fill('\u0000') }; onUserActivity(); rev++ },
                onSubmit = { onSave(); justSaved = true }
            )
        }
    }
}

private fun deleteCharBeforeCursor(v: TextFieldValue): TextFieldValue {
    val t = v.text; val s = minOf(v.selection.start, v.selection.end).coerceIn(0, t.length); val e = maxOf(v.selection.start, v.selection.end).coerceIn(0, t.length)
    return if (s != e) v.copy(text = t.removeRange(s, e), selection = TextRange(s)) else if (e == 0) v else v.copy(text = t.removeRange(e - 1, e), selection = TextRange(e - 1))
}

@Composable
fun VaultEditorField(value: TextFieldValue, onChange: (TextFieldValue) -> Unit, modifier: Modifier = Modifier, fontSize: Int = 16) {
    val scroll = rememberScrollState()
    var layoutResult by remember { mutableStateOf<TextLayoutResult?>(null) }
    LaunchedEffect(value.text.length) { scroll.scrollTo(scroll.maxValue) }
    Box(modifier = modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(TrezerColors.Background).border(2.dp, TrezerColors.TextPrimary, RoundedCornerShape(12.dp)).verticalScroll(scroll).pointerInput(value.text) { detectTapGestures { offset -> layoutResult?.getOffsetForPosition(offset)?.let { pos -> onChange(value.copy(selection = TextRange(pos.coerceIn(0, value.text.length)))) } } }.padding(horizontal = 12.dp, vertical = 10.dp)) {
        val text = value.text; val cursor = value.selection.end.coerceIn(0, text.length)
        val shown = buildAnnotatedString { append(text.substring(0, cursor)); withStyle(SpanStyle(background = TrezerColors.TextPrimary, color = TrezerColors.Background)) { if (cursor < text.length) append(text[cursor].toString()) else append(" ") }; if (cursor < text.length) append(text.substring(cursor + 1)) }
        if (text.isEmpty()) Text("Empty. Type using the keyboard below.", color = TrezerColors.TextCaption, fontSize = fontSize.sp)
        else Text(shown, fontSize = fontSize.sp, fontFamily = FontFamily.Monospace, color = TrezerColors.TextPrimary, style = TextStyle(lineHeight = (fontSize + 8).sp), onTextLayout = { layoutResult = it })
    }
}
