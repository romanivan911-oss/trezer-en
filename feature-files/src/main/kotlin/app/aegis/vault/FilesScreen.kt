package app.aegis.vault

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

private enum class InputKind { NewFile, Rename }

private data class InputRequest(
    val kind: InputKind,
    val title: String,
    val initial: String,
    val caption: String?,
    val target: VaultFileItem? = null
)

private const val MAX_FILE_NAME = 64

private fun allowedExtension(ext: String): Boolean = ext.equals("txt", true) || ext.equals("md", true)

internal fun normalizeNewFileName(raw: String): String = if (raw.contains('.')) raw else "$raw.txt"

private fun newFileError(raw: String, existing: List<VaultFileItem>): String? {
    val normalized = normalizeNewFileName(raw)
    val dot = normalized.lastIndexOf('.')
    val ext = if (dot > 0) normalized.substring(dot + 1) else ""
    return when {
        dot <= 0 || !allowedExtension(ext) -> "Only .txt or .md extensions allowed"
        normalized.length > MAX_FILE_NAME -> "Name is too long (max $MAX_FILE_NAME chars)"
        existing.any { it.name.equals(normalized, ignoreCase = true) } -> "A file with this name already exists"
        else -> null
    }
}

private fun renameError(raw: String, currentName: String?, existing: List<VaultFileItem>): String? {
    val normalized = normalizeNewFileName(raw)
    val dot = normalized.lastIndexOf('.')
    val ext = if (dot > 0) normalized.substring(dot + 1) else ""
    return when {
        dot <= 0 || !allowedExtension(ext) -> "Only .txt or .md extensions allowed"
        normalized.length > MAX_FILE_NAME -> "Name is too long (max $MAX_FILE_NAME chars)"
        normalized != currentName && existing.any { it.name.equals(normalized, ignoreCase = true) } -> "A file with this name already exists"
        else -> null
    }
}

@Composable
fun FilesScreen(
    filesCoordinator: FilesCoordinator,
    searchCoordinator: SearchCoordinator,
    onOpenDocument: (VaultFileItem) -> Unit,
    onOpenBackup: () -> Unit = {},
    onOpenTransfer: () -> Unit = {},
    onOpenSecurity: () -> Unit = {},
    onOpenHelp: () -> Unit = {},
    onLockVault: () -> Unit,
    onUserActivity: () -> Unit
) {
    var uiState by remember { mutableStateOf(filesCoordinator.state()) }
    var showSearch by remember { mutableStateOf(false) }
    var statusError by remember { mutableStateOf<String?>(null) }
    var input by remember { mutableStateOf<InputRequest?>(null) }

    LaunchedEffect(Unit) { searchCoordinator.rebuildIndex() }

    if (showSearch) {
        VaultSearchScreen(
            searchCoordinator = searchCoordinator,
            files = uiState.files,
            onOpenDocument = { doc -> showSearch = false; onOpenDocument(doc) },
            onClose = { showSearch = false },
            onUserActivity = onUserActivity
        )
        return
    }

    val request = input
    if (request != null) {
        FileNameInputScreen(
            title = request.title,
            initial = request.initial,
            caption = request.caption,
            validate = { value ->
                when (request.kind) {
                    InputKind.NewFile -> newFileError(value, uiState.files)
                    InputKind.Rename -> renameError(value, request.target?.name, uiState.files)
                }
            },
            onCancel = { input = null },
            onConfirm = { value ->
                onUserActivity(); statusError = null
                when (request.kind) {
                    InputKind.NewFile -> when (val res = filesCoordinator.createEmpty(normalizeNewFileName(value), System.currentTimeMillis())) {
                        is FileOpResult.Success -> { uiState = filesCoordinator.state(); searchCoordinator.rebuildIndex() }
                        is FileOpResult.ValidationError -> statusError = res.reason
                        FileOpResult.OutOfSpace -> statusError = "Not enough space in container"
                        FileOpResult.NotFound -> Unit
                    }
                    InputKind.Rename -> request.target?.let { target ->
                        when (val res = filesCoordinator.renameDocument(target.name, normalizeNewFileName(value), System.currentTimeMillis())) {
                            is FileOpResult.Success -> { uiState = filesCoordinator.state(); searchCoordinator.rebuildIndex() }
                            is FileOpResult.ValidationError -> statusError = res.reason
                            FileOpResult.OutOfSpace -> statusError = "Not enough space"
                            FileOpResult.NotFound -> statusError = "File no longer exists"
                        }
                    }
                }
                input = null
            }
        )
        return
    }

    TrezerGearsBackground(modifier = Modifier.windowInsetsPadding(WindowInsets.navigationBars)) {
        Column(modifier = Modifier.fillMaxSize().statusBarsPadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Notes (${uiState.files.size})", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1, modifier = Modifier.weight(1f))
                Text(
                    "Help",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = TrezerColors.NeonLilac,
                    maxLines = 1,
                    modifier = Modifier.clickable { onUserActivity(); onOpenHelp() }.padding(horizontal = 8.dp)
                )
                IconButton(onClick = { searchCoordinator.onContainerLocked(); onLockVault() }, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Default.Lock, contentDescription = "Lock vault", tint = Color.White)
                }
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = { onUserActivity(); onOpenSecurity() }, modifier = Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 4.dp)) { Text("Keys", maxLines = 1) }
                OutlinedButton(onClick = { onUserActivity(); onOpenBackup() }, modifier = Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 4.dp)) { Text("Backup", maxLines = 1) }
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = { onUserActivity(); onOpenTransfer() }, modifier = Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 4.dp)) { Text("Transfer", maxLines = 1) }
                OutlinedButton(onClick = { onUserActivity(); input = InputRequest(InputKind.NewFile, "New note", "", "File name (.txt or .md)") }, modifier = Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 4.dp)) { Text("+ Note", maxLines = 1) }
            }
            if (uiState.showStaleBanner) {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)) {
                    Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("Vault file may have been modified on another device", modifier = Modifier.weight(1f))
                        TextButton(onClick = { filesCoordinator.dismissStaleBanner(); uiState = filesCoordinator.state() }) { Text("Dismiss") }
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(TrezerColors.SurfaceCard)
                    .clickable { onUserActivity(); showSearch = true }
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("In-memory search (BM25)", color = TrezerColors.NeonLilac, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f), maxLines = 1)
            }
            if (statusError != null) Text(statusError!!, color = TrezerColors.ErrorRed)
            run {
                LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (uiState.files.isEmpty()) {
                        item {
                            Box(modifier = Modifier.fillParentMaxSize(), contentAlignment = Alignment.Center) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text("No notes yet", fontWeight = FontWeight.SemiBold, color = TrezerColors.TextPrimary)
                                    Text("Tap \"+ Note\" to create your first note", color = TrezerColors.TextCaption)
                                }
                            }
                        }
                    } else items(uiState.files, key = { it.id }) { item ->
                        Card(modifier = Modifier.fillMaxWidth().clickable { onUserActivity(); onOpenDocument(item) }) {
                            Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) { Text(item.name, fontWeight = FontWeight.SemiBold); Text("${item.sizeBytes} B • ${item.format}", style = MaterialTheme.typography.bodySmall) }
                                Row {
                                    TextButton(onClick = { onUserActivity(); input = InputRequest(InputKind.Rename, "Rename", item.name, "File name (.txt or .md)", item) }) { Text("Rename") }
                                    TextButton(onClick = { onUserActivity(); if (filesCoordinator.deleteDocument(item.name) is FileOpResult.Success) { uiState = filesCoordinator.state(); searchCoordinator.rebuildIndex() } }) { Text("Delete") }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
