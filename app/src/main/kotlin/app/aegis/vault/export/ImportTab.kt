package app.aegis.vault.export

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.aegis.vault.TrezerColors

private data class PickedFile(val name: String, val size: Long)

@Composable
internal fun ImportTab(
    source: VaultContentSource, existingNames: List<String>, state: TransferUiState,
    onRefreshNames: () -> Unit, onExternalPickerOpen: (Boolean) -> Unit, onUserActivity: () -> Unit
) {
    val context = LocalContext.current
    var picked by remember { mutableStateOf<List<android.net.Uri>>(emptyList()) }
    var pickedInfo by remember { mutableStateOf<List<PickedFile>>(emptyList()) }

    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        onExternalPickerOpen(false)
        if (uris.isNullOrEmpty()) return@rememberLauncherForActivityResult
        onUserActivity(); picked = uris
        pickedInfo = uris.map { PickedFile(VaultImport.displayName(context, it), VaultImport.sizeOf(context, it)) }
        state.error = null; state.status = null
    }

    fun clear() { picked = emptyList(); pickedInfo = emptyList() }

    Column(Modifier.fillMaxSize()) {
        Text("Files are written encrypted into the container in a single commit with no temporary files on disk.", fontSize = 13.sp, color = TrezerColors.TextCaption)
        Spacer(Modifier.height(10.dp))
        if (picked.isEmpty()) {
            OutlinedButton(
                onClick = { onExternalPickerOpen(true); open.launch(arrayOf("*/*")) },
                enabled = !state.busy, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)
            ) { Text("Choose .txt or .md (multiple allowed)") }
        } else {
            LazyColumn(Modifier.weight(1f)) {
                items(pickedInfo) { p ->
                    Card(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                        Column(Modifier.padding(10.dp)) {
                            Text(p.name, fontWeight = FontWeight.Bold, color = TrezerColors.TextPrimary)
                            Text(if (p.size >= 0) "${p.size} B" else "unknown size", fontSize = 12.sp, color = TrezerColors.TextCaption)
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { clear() }, enabled = !state.busy, modifier = Modifier.weight(1f)) { Text("Clear selection") }
                Button(
                    onClick = { onUserActivity(); state.startImport(context, picked, source, existingNames) { clear(); onRefreshNames() } },
                    enabled = !state.busy, modifier = Modifier.weight(1f)
                ) { Text(if (state.busy) "Importing…" else "Import") }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text("Up to ${VaultImport.MAX_FILES} files per batch, up to ${VaultImport.MAX_BYTES / 1024} KB each (max ${VaultImport.TOTAL_MAX_BYTES / (1024 * 1024)} MB), UTF-8 only.", fontSize = 12.sp, color = TrezerColors.TextCaption)
    }
}
