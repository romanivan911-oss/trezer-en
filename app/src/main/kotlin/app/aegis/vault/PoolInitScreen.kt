package app.aegis.vault

import android.app.Activity
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

@Composable
fun PoolInitScreen(
    storage: MultiVaultStorage,
    onCompleted: () -> Unit
) {
    val context = LocalContext.current
    val existingCount = remember { storage.listVaultFiles().size }
    var selectedSlots by remember { mutableStateOf(if (existingCount > 0) existingCount else Constants.DEFAULT_POOL_SLOTS) }
    var running by remember { mutableStateOf(existingCount > 0) }
    var progress by remember { mutableStateOf(0) }
    val scope = rememberCoroutineScope()

    DisposableEffect(running) {
        val window = (context as? Activity)?.window
        if (running) window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }

    LaunchedEffect(existingCount) {
        if (existingCount > 0 && !storage.isPoolInitialized(existingCount)) {
            running = true
            scope.launch(Dispatchers.IO) {
                storage.initializePool(existingCount) { pct -> progress = pct }
                onCompleted()
            }
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().background(TrezerColors.Background).statusBarsPadding().navigationBarsPadding().padding(horizontal = 20.dp, vertical = 20.dp)
    ) {
        Column(modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Storage pool initialization", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = Color.White)
            val secLevel = remember { storage.keyProvider.securityLevel() }
            val hwNote = if (secLevel in listOf("STRONGBOX", "TEE", "HARDWARE")) {
                "Envelope key protection: hardware security module ($secLevel)."
            } else {
                "Envelope key protection: software Android Keystore (headers cannot be accessed while the device is locked)."
            }
            Text(
                "All pool slots (256 MiB each) are filled with random noise once during setup. " +
                    "Once created, the file count and sizes never change, and occupied slots are indistinguishable from random noise.\n\n" +
                    hwNote + "\n" +
                    "Important: factory-resetting the phone or uninstalling the app destroys the Android Keystore key—making the pool unrecoverable even with your 7-word passphrase. Keep regular external backups.",
                fontSize = 14.sp, lineHeight = 20.sp, color = Color.White
            )
            Spacer(Modifier.height(8.dp))
            for (count in Constants.POOL_SLOT_PRESETS) {
                val selected = selectedSlots == count
                val totalLabel = when (count) {
                    3 -> "3 slots · 768 MiB"
                    5 -> "5 slots · 1.25 GiB (recommended)"
                    else -> "8 slots · 2.0 GiB"
                }
                Row(
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                        .background(if (selected) Color(0xFF2B2F3A) else Color(0xFF1F222A))
                        .border(if (selected) 2.dp else 1.dp, if (selected) Color.White else TrezerColors.ProgressTrack, RoundedCornerShape(12.dp))
                        .clickable(enabled = !running) { selectedSlots = count }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(selected = selected, onClick = if (running) null else ({ selectedSlots = count }))
                    Spacer(Modifier.width(8.dp))
                    Text(totalLabel, color = Color.White, fontSize = 15.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
                }
            }
        }

        Column(modifier = Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (running) {
                Text("Filling pool with random noise: $progress%", color = Color.White, fontSize = 14.sp)
                LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)))
            } else {
                TrezerPrimaryButton(
                    text = "Initialize pool",
                    onClick = {
                        running = true
                        scope.launch(Dispatchers.IO) {
                            storage.initializePool(selectedSlots) { pct -> progress = pct }
                            onCompleted()
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

