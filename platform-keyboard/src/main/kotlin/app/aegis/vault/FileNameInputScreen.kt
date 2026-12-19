package app.aegis.vault

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.Alignment
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val FORBIDDEN_CHARS = setOf('/', '\\', ':', '*', '?', '"', '<', '>', '|')

@Composable
fun FileNameInputScreen(
    title: String,
    initial: String = "",
    caption: String? = null,
    maxLength: Int = 64,
    onCancel: () -> Unit,
    onConfirm: (String) -> Unit,
    validate: (String) -> String? = { null }
) {
    val buffer = remember(initial) {
        SecureKeyBuffer(maxLength + 8).also { b ->
            for (ch in initial) if (ch !in FORBIDDEN_CHARS && ch != ' ') b.onKey(Key.CharKey(ch))
        }
    }
    var rev by remember { mutableStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }

    DisposableEffect(Unit) { onDispose { buffer.wipe() } }

    val text = remember(rev) {
        val raw = buffer.copyToCharArray()
        try { String(raw) } finally { raw.fill('\u0000') }
    }

    fun sanitize() {
        val raw = buffer.copyToCharArray()
        try {
            val hasForbidden = raw.any { it in FORBIDDEN_CHARS }
            val clean = buildString { for (ch in raw) if (ch !in FORBIDDEN_CHARS) append(ch) }.take(maxLength)
            if (hasForbidden || clean.length != raw.size) {
                buffer.wipe()
                for (ch in clean) buffer.onKey(Key.CharKey(ch))
            }
        } finally { raw.fill('\u0000') }
    }

    fun submit() {
        val name = text.trim().trimEnd('.')
        if (name.isEmpty()) { error = "Enter a file name"; return }
        val custom = validate(name)
        if (custom != null) error = custom else onConfirm(name)
    }

    Column(modifier = Modifier.fillMaxSize().background(TrezerColors.Background).statusBarsPadding().windowInsetsPadding(WindowInsets.navigationBars), verticalArrangement = Arrangement.Bottom) {
        Row(modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 64.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { buffer.wipe(); onCancel() }) { Text("← Back") }
            Spacer(Modifier.width(8.dp))
            Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = Color.White)
        }
        Spacer(Modifier.weight(1f))
        if (caption != null) Text(caption, fontSize = 13.sp, color = TrezerColors.TextCaption, modifier = Modifier.padding(horizontal = 20.dp).padding(top = 4.dp))
        Spacer(Modifier.height(12.dp))
        VaultTextField(text = text, modifier = Modifier.padding(horizontal = 20.dp), placeholder = "File name", error = error != null)
        Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(top = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(error ?: "", fontSize = 12.sp, color = TrezerColors.ErrorRed, modifier = Modifier.weight(1f))
            Text("${text.length}/$maxLength", fontSize = 12.sp, color = TrezerColors.TextCaption)
        }
        Spacer(Modifier.height(8.dp))
        TrezerBottomActions(bottomPadding = 0.dp) {
            TrezerPrimaryButton(text = "Save", enabled = text.isNotBlank(), onClick = { submit() }, modifier = Modifier.fillMaxWidth())
        }
        Spacer(modifier = Modifier.height(28.dp))
        VaultKeyboard(
            buffer = buffer, revision = rev, dictionary = emptyList(), mode = PhraseInputMode.Enter,
            showSpace = false, submitEnabled = text.isNotBlank(),
            onNextField = null,
            onLongBackspaceAction = { buffer.onKey(Key.LongBackspace); rev++ },
            onBufferChanged = { sanitize(); error = null; rev++ },
            onSubmit = { submit() }
        )
    }
}
