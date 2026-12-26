package app.aegis.vault.export

import app.aegis.vault.*
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun TransferScreen(
    source: VaultContentSource, state: TransferUiState,
    validatePhrase: (CharArray) -> Boolean = { true },
    onExternalPickerOpen: (Boolean) -> Unit = {}, onClose: () -> Unit, onUserActivity: () -> Unit = {}
) {
    var names by remember(source) { mutableStateOf(source.listNames()) }
    Column(Modifier.fillMaxSize().background(TrezerColors.Background).statusBarsPadding().navigationBarsPadding().padding(start = 16.dp, end = 16.dp, top = 64.dp, bottom = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onClose, enabled = !state.busy) { Text("← Back") }
            Spacer(Modifier.width(8.dp))
            Text("Transfer files", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = Color.White)
        }
        TabRow(selectedTabIndex = state.tab, containerColor = TrezerColors.Background) {
            Tab(selected = state.tab == 0, onClick = { state.switchTab(0) }, text = { Text("Export") })
            Tab(selected = state.tab == 1, onClick = { state.switchTab(1) }, text = { Text("Import") })
        }
        Spacer(Modifier.height(6.dp))
        Box(Modifier.weight(1f)) {
            when (state.tab) {
                0 -> ExportTab(source, names, state, validatePhrase, onExternalPickerOpen, onUserActivity)
                else -> ImportTab(source, names, state, { names = source.listNames() }, onExternalPickerOpen, onUserActivity)
            }
        }
        if (state.busy) {
            val (done, total) = state.progress ?: (0 to 1)
            val fraction = if (total > 0) (done.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f
            Column(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    val label = buildString { append("Processing: $done of $total"); state.currentFile?.let { append(" · $it") } }
                    Text(label, color = TrezerColors.TextCaption, fontSize = 12.sp, modifier = Modifier.weight(1f))
                    OutlinedButton(onClick = { state.cancelTransfer() }) { Text("Cancel") }
                }
            }
        }
        state.error?.let { Text(it, color = TrezerColors.ErrorRed, fontSize = 13.sp) }
        state.status?.let { Text(it, color = TrezerColors.TextPrimary, fontSize = 13.sp) }
    }
}

@Composable
private fun ExportTab(
    source: VaultContentSource, names: List<String>, state: TransferUiState,
    validatePhrase: (CharArray) -> Boolean,
    onExternalPickerOpen: (Boolean) -> Unit, onUserActivity: () -> Unit
) {
    val context = LocalContext.current
    val selected = remember(names) { mutableStateListOf<String>().apply { addAll(names) } }
    val ctrl = remember { PhraseRowsController(displayNumbers = (1..7).toList(), expectedWords = null, dictionary = Mnemonic.WORDS_LIST) }
    val proxy = remember { SecureKeyBuffer(32) }
    var rev by remember { mutableStateOf(0) }
    var pendingPhrase by remember { mutableStateOf<CharArray?>(null) }
    DisposableEffect(Unit) { onDispose { ctrl.wipe(); proxy.wipe(); pendingPhrase?.fill('\u0000') } }
    fun ts(): String = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(VaultExport.MIME_ENCRYPTED)) { uri ->
        val pw = pendingPhrase; pendingPhrase = null
        if (uri == null || pw == null) { pw?.fill('\u0000'); onExternalPickerOpen(false); return@rememberLauncherForActivityResult }
        state.startExport(context, uri, source, selected.toList(), pw, true) { ctrl.wipe(); rev++ }
    }

    fun start() {
        onUserActivity(); state.error = null; state.status = null
        if (selected.isEmpty()) { state.error = "Select at least one file"; return }
        if (!ctrl.isAllValid()) { state.error = "Enter all 7 words of your passphrase"; return }
        val words = ctrl.exportAllWords()
        val joined = Mnemonic.joinWords(words); Mnemonic.wipe(words)
        if (!validatePhrase(joined)) { joined.fill('\u0000'); state.error = "Passphrase does not match this container"; return }
        pendingPhrase?.fill('\u0000'); pendingPhrase = joined
        onExternalPickerOpen(true); launcher.launch("trezer-export-${ts()}${VaultExport.EXT_ENCRYPTED}")
    }

    Column(Modifier.fillMaxSize()) {
        Text("Selected: ${selected.size} of ${names.size} · encrypted with passphrase", fontSize = 12.sp, color = TrezerColors.TextCaption)
        LazyColumn(Modifier.weight(1f)) {
            items(names) { name ->
                val checked = name in selected
                Row(Modifier.fillMaxWidth().clickable { if (checked) selected.remove(name) else selected.add(name) }.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = checked, onCheckedChange = { if (it) selected.add(name) else selected.remove(name) })
                    Text(name, color = TrezerColors.TextPrimary, fontSize = 14.sp)
                }
            }
        }
        Column(Modifier.weight(1.3f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            for (i in 0 until 7) {
                PhraseCheckRow(i, i + 1, ctrl, rev, ctrl.activeRow() == i, { ctrl.selectRow(i); rev++ }, { ctrl.toggleVisibility(i); rev++ })
            }
        }
        Spacer(Modifier.height(4.dp))
        VaultKeyboard(
            buffer = proxy, revision = rev, dictionary = Mnemonic.WORDS_LIST, mode = PhraseInputMode.Enter,
            showSpace = false, submitEnabled = ctrl.isAllValid() && !state.busy, submitLabel = "Export",
            onNextField = { ctrl.moveNext(); rev++ },
            onBackspaceAction = { ctrl.onBackspace(); rev++ }, longPressDeletesWord = true,
            onLongBackspaceAction = { ctrl.onLongBackspace(); rev++ },
            onBufferChanged = { val r = proxy.copyToCharArray(); proxy.wipe(); try { for (c in r) if (c != ' ') ctrl.onChar(c) } finally { r.fill(' ') }; rev++ },
            onSubmit = { start() }
        )
    }
}
