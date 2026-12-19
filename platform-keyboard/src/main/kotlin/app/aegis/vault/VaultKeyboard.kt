package app.aegis.vault

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.LocalTextInputService
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun NoSystemImeContainer(content: @Composable () -> Unit) {
    @Suppress("DEPRECATION")
    CompositionLocalProvider(LocalTextInputService provides null) {
        InterceptPlatformTextInput(interceptor = { _, _ -> awaitCancellation() }, content = content)
    }
}

object VaultLayout {
    val letters: List<List<Char>> by lazy { Layouts.rowsForMode(PhraseInputMode.Enter, Csprng(), false) }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun VaultKeyboard(
    buffer: SecureKeyBuffer, revision: Int, dictionary: List<String> = emptyList(),
    mode: PhraseInputMode = PhraseInputMode.Enter, showSpace: Boolean = true, submitEnabled: Boolean = true,
    onNextField: (() -> Unit)? = null, onLongBackspaceAction: (() -> Unit)? = null,
    onBackspaceAction: (() -> Unit)? = null, onEnterAction: (() -> Unit)? = null,
    longPressDeletesWord: Boolean = true, submitLabel: String = "Done",
    onBufferChanged: () -> Unit, onSubmit: () -> Unit, modifier: Modifier = Modifier
) {
    var layer by remember { mutableStateOf(KeyboardLayer.LETTERS_EN) }
    var shiftActive by remember { mutableStateOf(false) }
    val baseRows = remember { VaultLayout.letters }
    val letterRows = remember(baseRows, shiftActive) { if (shiftActive) baseRows.map { r -> r.map { it.uppercaseChar() } } else baseRows }
    val suggestions = remember(revision, dictionary, layer) {
        if (layer != KeyboardLayer.LETTERS_EN || dictionary.isEmpty()) emptyList()
        else { val p = buffer.currentWordPrefix(); try { Suggestions.filterWords(dictionary, p, limit = 3) } finally { p.fill('\u0000') } }
    }

    NoSystemImeContainer {
        Column(modifier = modifier.fillMaxWidth().background(Color(0xFF1A1D24)).padding(horizontal = 4.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (suggestions.isNotEmpty()) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (word in suggestions) {
                        Box(modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp).clip(RoundedCornerShape(8.dp)).background(Color.White).clickable { buffer.onKey(Key.SelectSuggestion(word)); shiftActive = false; onBufferChanged() }, contentAlignment = Alignment.Center) {
                            Text(word, style = MaterialTheme.typography.labelLarge, color = Color(0xFF111111), fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
            val rowsToDraw = if (layer == KeyboardLayer.LETTERS_EN) letterRows else Layouts.rowsForLayer(layer, shiftActive)
            for ((rowIdx, rowChars) in rowsToDraw.withIndex()) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (rowIdx == 2 && layer == KeyboardLayer.LETTERS_EN) KeyCap(if (shiftActive) "⇧" else "↑", Modifier.weight(1.3f), shiftActive) { shiftActive = !shiftActive }
                    for (ch in rowChars) {
                        val alt = Layouts.longPressMap[ch]
                        Box(modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp).clip(RoundedCornerShape(8.dp)).background(Color.White).combinedClickable(onClick = { buffer.onKey(Key.CharKey(ch)); if (shiftActive) shiftActive = false; onBufferChanged() }, onLongClick = { buffer.onKey(Key.CharKey(alt ?: ch)); if (shiftActive) shiftActive = false; onBufferChanged() }), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(ch.toString(), fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF111111))
                                if (alt != null) Text(alt.toString(), fontSize = 10.sp, color = Color(0xFF555555))
                            }
                        }
                    }
                    if (rowIdx == 2) BackspaceKey(
                        modifier = Modifier.weight(1.4f),
                        onDeleteOne = { if (onBackspaceAction != null) onBackspaceAction() else { buffer.onKey(Key.Backspace); onBufferChanged() } },
                        onDeleteWord = { if (onLongBackspaceAction != null) onLongBackspaceAction() else { buffer.onKey(Key.LongBackspace); onBufferChanged() } },
                        holdDeletesWord = longPressDeletesWord
                    )
                }
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                val switchLabel = when (layer) { KeyboardLayer.LETTERS_EN -> "?123"; KeyboardLayer.DIGITS -> "=<+"; KeyboardLayer.SYMBOLS -> "ABC" }
                KeyCap(switchLabel, Modifier.weight(1.4f), false) { layer = when (layer) { KeyboardLayer.LETTERS_EN -> KeyboardLayer.DIGITS; KeyboardLayer.DIGITS -> KeyboardLayer.SYMBOLS; KeyboardLayer.SYMBOLS -> KeyboardLayer.LETTERS_EN } }
                if (showSpace) {
                    KeyCap(",", Modifier.weight(0.8f), false, fontSize = 18.sp) { buffer.onKey(Key.CharKey(',')); onBufferChanged() }
                    KeyCap("TREZER EN", Modifier.weight(2.6f), false, fontSize = 9.sp) { buffer.onKey(Key.Space); onBufferChanged() }
                    KeyCap(".", Modifier.weight(0.8f), false, fontSize = 18.sp) { buffer.onKey(Key.CharKey('.')); onBufferChanged() }
                } else if (onNextField != null) KeyCap("Next", Modifier.weight(4.2f), false) { onNextField() }
                else Spacer(Modifier.weight(4.2f))
                if (onEnterAction != null) KeyCap("↵", Modifier.weight(1.8f), emphasized = true, fontSize = 20.sp) { onEnterAction() }
                else KeyCap(submitLabel, Modifier.weight(1.8f), emphasized = submitEnabled, enabled = submitEnabled) { if (submitEnabled && buffer.onKey(Key.Submit)) onSubmit() }
            }
        }
    }
}

@Composable
private fun KeyCap(label: String, modifier: Modifier, emphasized: Boolean, enabled: Boolean = true, fontSize: TextUnit = 15.sp, onClick: () -> Unit) {
    val bg = when { !enabled -> Color(0xFF2D313D); emphasized -> TrezerColors.TrezerButton; else -> Color.White }
    val fg = when { !enabled -> Color(0xFF7B8294); emphasized -> Color.White; else -> Color(0xFF111111) }
    Box(modifier.defaultMinSize(minHeight = 48.dp).clip(RoundedCornerShape(8.dp)).background(bg).then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier), contentAlignment = Alignment.Center) {
        Text(label, fontSize = fontSize, fontWeight = FontWeight.SemiBold, color = fg)
    }
}

@Composable
private fun BackspaceKey(modifier: Modifier, onDeleteOne: () -> Unit, onDeleteWord: () -> Unit, holdDeletesWord: Boolean) {
    var pressed by remember { mutableStateOf(false) }
    LaunchedEffect(pressed) {
        if (!pressed) return@LaunchedEffect
        onDeleteOne()
        delay(420L)
        if (holdDeletesWord) onDeleteWord() else while (pressed) { onDeleteOne(); delay(90L) }
    }
    Box(modifier = modifier.defaultMinSize(minHeight = 48.dp).clip(RoundedCornerShape(8.dp)).background(Color.White).pointerInput(Unit) { detectTapGestures(onPress = { pressed = true; tryAwaitRelease(); pressed = false }) }, contentAlignment = Alignment.Center) {
        Text("⌫", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Color(0xFF111111))
    }
}

@Composable
fun SecurePhraseBox(buffer: SecureKeyBuffer, revision: Int, masked: Boolean = true, placeholder: String = "Enter passphrase words", modifier: Modifier = Modifier) {
    val shown = remember(revision, masked) {
        val raw = buffer.copyToCharArray()
        try { if (raw.isEmpty()) placeholder else if (masked) buildString(raw.size) { for (ch in raw) append(if (ch == ' ') ' ' else '•') } else String(raw) } finally { raw.fill('\u0000') }
    }
    Box(modifier = modifier.fillMaxWidth().defaultMinSize(minHeight = 56.dp).clip(RoundedCornerShape(10.dp)).background(Color(0xFF1A1D24)).padding(horizontal = 14.dp, vertical = 12.dp), contentAlignment = Alignment.CenterStart) {
        Text(shown, fontSize = 18.sp, fontFamily = FontFamily.Monospace, color = if (revision == 0 && buffer.length == 0) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
fun PhraseSevenSlotsBox(controller: PhraseSlotController, revision: Int, masked: Boolean = true, modifier: Modifier = Modifier) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (i in 0 until 7) {
            val focused = remember(revision) { controller.activeSlotIndex() == i }
            val st = remember(revision) { controller.slotState(i) }
            val valid = st == SlotVisualState.ValidGreen
            val invalid = st == SlotVisualState.UnknownRed
            val borderColor = when {
                invalid -> TrezerColors.ErrorRed
                focused -> Color.White
                valid -> TrezerColors.ValidGreen
                else -> Color.White.copy(alpha = 0.75f)
            }
            val text = remember(revision, masked) {
                val raw = controller.slotChars(i)
                try { if (raw.isEmpty()) "" else if (masked) String(CharArray(raw.size) { '•' }) else String(raw) } finally { raw.fill('\u0000') }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(42.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0xFF1A1D24))
                    .border(if (focused || invalid) 2.dp else 1.dp, borderColor, RoundedCornerShape(10.dp))
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("${i + 1}", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = if (valid) TrezerColors.ValidGreen else if (invalid) TrezerColors.ErrorRed else Color.White, modifier = Modifier.width(24.dp))
                Text(if (text.isEmpty() && focused) "|" else text, fontSize = 15.sp, fontFamily = FontFamily.Monospace, color = Color.White, modifier = Modifier.weight(1f))
            }
        }
    }
}
