package app.aegis.vault

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.aegis.vault.diagnostics.DiagnosticExport

@Composable
fun HelpScreen(
    onClose: () -> Unit,
    onPickerOpen: (Boolean) -> Unit = {},
    onUserActivity: () -> Unit = {}
) {
    val context = LocalContext.current
    val isDebug = remember { DiagnosticExport.isDebugBuild(context) }
    val lines = remember {
        runCatching { context.assets.open("help_en.md").bufferedReader(Charsets.UTF_8).use { it.readLines() } }
            .getOrDefault(listOf("Help file not found."))
    }
    var confirmDiag by remember { mutableStateOf(false) }
    var diagMessage by remember { mutableStateOf<String?>(null) }

    DisposableEffect(Unit) {
        onDispose { if (isDebug) DiagnosticExport.cleanupCache(context) }
    }

    if (confirmDiag) {
        AlertDialog(
            onDismissRequest = { confirmDiag = false },
            title = { Text("Share debug log?") },
            text = { Text("The log contains only event codes and timings (no note text or passphrases). The temporary file is deleted automatically.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDiag = false
                    onUserActivity()
                    DiagnosticExport.shareDebugLog(context, onPickerOpen).fold(
                        onSuccess = { diagMessage = "Share sheet opened" },
                        onFailure = { diagMessage = "Export error: \${it.javaClass.simpleName}" }
                    )
                }) { Text("Share") }
            },
            dismissButton = { TextButton(onClick = { confirmDiag = false }) { Text("Cancel") } }
        )
    }

    Column(
        Modifier.fillMaxSize().background(TrezerColors.Background).statusBarsPadding().navigationBarsPadding().padding(16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Help", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = TrezerColors.TextPrimary, modifier = Modifier.weight(1f))
            TextButton(onClick = { onUserActivity(); onClose() }) { Text("Close") }
        }
        Spacer(Modifier.height(8.dp))
        Column(
            modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            var inCode = false
            for (raw in lines) {
                val line = raw.trimEnd()
                when {
                    line.startsWith("```") -> inCode = !inCode
                    inCode -> Text(line, fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = TrezerColors.TextPrimary)
                    line == "---" -> HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                    line.startsWith("# ") -> Text(line.removePrefix("# "), fontSize = 19.sp, fontWeight = FontWeight.Bold, color = TrezerColors.TextPrimary)
                    line.startsWith("## ") -> Text(line.removePrefix("## "), fontSize = 16.sp, fontWeight = FontWeight.Bold, color = TrezerColors.TextPrimary, modifier = Modifier.padding(top = 6.dp))
                    line.startsWith("### ") -> Text(line.removePrefix("### "), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = TrezerColors.TextPrimary, modifier = Modifier.padding(top = 4.dp))
                    line.isBlank() -> Spacer(Modifier.height(2.dp))
                    else -> Text(line.replace("**", ""), fontSize = 14.sp, color = TrezerColors.TextPrimary)
                }
            }
        }
        if (isDebug) {
            Spacer(Modifier.height(8.dp))
            diagMessage?.let { Text(it, fontSize = 12.sp, color = TrezerColors.TextCaption) }
            OutlinedButton(
                onClick = { onUserActivity(); confirmDiag = true },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text("Copy / share debug log (Debug)")
            }
        }
    }
}
