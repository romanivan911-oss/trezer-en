package app.aegis.vault

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun OnboardingScreen(
    primaryPhrase: List<CharArray>,
    dictionary: List<String> = Mnemonic.WORDS_LIST,
    skipWelcome: Boolean = false,
    onCreateContainer: (primary: List<CharArray>, onProgress: (Int) -> Unit) -> Unit,
    onExitApp: () -> Unit,
    onCompleted: () -> Unit
) {
    var screen by remember { mutableStateOf(if (skipWelcome) 1 else 0) }
    var revealIdx by remember { mutableStateOf(0) }
    val checkIndices = remember(primaryPhrase) { pickThreeWordIndices(primaryPhrase.size) }
    var progressPct by remember { mutableStateOf(0) }
    var creating by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    DisposableEffect(Unit) { onDispose { Mnemonic.wipe(primaryPhrase) } }

    BackHandler {
        when (screen) {
            0 -> { Mnemonic.wipe(primaryPhrase); onExitApp() }
            1 -> if (revealIdx > 0) revealIdx-- else if (skipWelcome) { Mnemonic.wipe(primaryPhrase); onExitApp() } else screen = 0
            2 -> { revealIdx = (primaryPhrase.size - 1).coerceAtLeast(0); screen = 1 }
            3 -> Unit
        }
    }

    when (screen) {
        0 -> WelcomeScreen(onStartCreate = { revealIdx = 0; screen = 1 })
        1 -> PhraseRevealScreen(
            words = primaryPhrase, currentIndex = revealIdx,
            onPrevWord = { if (revealIdx > 0) revealIdx-- else if (skipWelcome) { Mnemonic.wipe(primaryPhrase); onExitApp() } else screen = 0 },
            onNextWord = { if (revealIdx < primaryPhrase.lastIndex) revealIdx++ else screen = 2 }
        )
        2 -> PhraseCheckScreen(
            expectedWords = primaryPhrase, selectedIndices = checkIndices, dictionary = dictionary,
            onBackToReveal = { revealIdx = (primaryPhrase.size - 1).coerceAtLeast(0); screen = 1 },
            onCompleted = { screen = 3 }
        )
        3 -> {
            LaunchedEffect(Unit) {
                if (creating) return@LaunchedEffect
                creating = true
                scope.launch {
                    withContext(Dispatchers.IO) { onCreateContainer(primaryPhrase) { pct -> progressPct = pct } }
                    Mnemonic.wipe(primaryPhrase); onCompleted()
                }
            }
            Column(
                modifier = Modifier.fillMaxSize().background(TrezerColors.Background).padding(horizontal = 20.dp),
                verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("Creating vault…", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = TrezerColors.TextPrimary)
                Spacer(Modifier.height(16.dp))
                TrezerProgressBar(progress = (progressPct.coerceIn(0, 100)) / 100f)
                Spacer(Modifier.height(8.dp))
                Text("$progressPct%", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = TrezerColors.TextPrimary)
            }
        }
    }
}
