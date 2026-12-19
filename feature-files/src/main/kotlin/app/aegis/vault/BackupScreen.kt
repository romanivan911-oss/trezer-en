package app.aegis.vault

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
fun BackupScreen(
    containerSizeBytes: Long,
    currentSeq: Long,
    copyState: CopyState,
    isCopying: Boolean,
    copiedBytes: Long,
    totalBytes: Long,
    statusMessage: String?,
    errorMessage: String?,
    onSaveCopyClick: () -> Unit,
    onBack: () -> Unit
) {
    val sizeMiB = ((containerSizeBytes + (1024L * 1024L - 1)) / (1024L * 1024L)).coerceAtLeast(16L)
    val lastCopyLabel = formatCopyAge(copyState.lastCopyAt, System.currentTimeMillis())

    TrezerGearsBackground {
        Column(
            modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 52.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TextButton(enabled = !isCopying, onClick = onBack) { Text("← Back", color = TrezerColors.NeonLilac, fontWeight = FontWeight.Bold) }
                Spacer(Modifier.width(8.dp))
                Text("Container backup", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            }

            Text(
                "The file is encrypted; you can store the backup anywhere—without the passphrase it is useless.",
                style = MaterialTheme.typography.bodyMedium, color = Color.White
            )
            Text(
                "Keep your passphrase separate; a backup does not replace your paper recovery card.",
                style = MaterialTheme.typography.bodyMedium, color = Color.White
            )
            Text(
                "You can save the file to a USB drive or cloud folder—its contents remain encrypted.",
                style = MaterialTheme.typography.bodyMedium, color = Color.White,
                fontWeight = FontWeight.Medium
            )

            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Last backup: $lastCopyLabel", fontWeight = FontWeight.SemiBold)
                    if (copyState.hasUnbackedChanges(currentSeq)) {
                        Text(
                            "Unbacked changes since last backup",
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            Text(
                "Tip: save to Downloads so the file is accessible over USB cable.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (isCopying) {
                val fraction = if (totalBytes > 0L) (copiedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f
                val pct = (fraction * 100f).toInt()
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                    Text("Copying: $pct% ($copiedBytes / $totalBytes bytes)", style = MaterialTheme.typography.bodySmall)
                }
            }

            if (statusMessage != null) {
                Text(statusMessage, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
            }
            if (errorMessage != null) {
                Text(errorMessage, color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.SemiBold)
            }

            Spacer(Modifier.weight(1f))

            Button(
                enabled = !isCopying,
                onClick = onSaveCopyClick,
                modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 52.dp)
            ) {
                Text("Save backup · $sizeMiB MiB", fontWeight = FontWeight.Bold)
            }
        }
    }
}

private fun formatCopyAge(lastCopyAtMs: Long, nowMs: Long): String {
    if (lastCopyAtMs <= 0L) return "never"
    val diffDays = ((nowMs - lastCopyAtMs).coerceAtLeast(0L)) / (24L * 60L * 60L * 1000L)
    return when {
        diffDays == 0L -> "today"
        diffDays == 1L -> "1 day ago"
        diffDays in 2L..4L -> "$diffDays days ago"
        else -> "$diffDays days ago"
    }
}
