package app.aegis.vault

import android.app.Activity
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun PhraseRevealScreen(
    words: List<CharArray>,
    currentIndex: Int,
    onPrevWord: () -> Unit,
    onNextWord: () -> Unit
) {
    val context = LocalContext.current
    DisposableEffect(Unit) {
        val window = (context as? Activity)?.window
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }

    val safeIndex = currentIndex.coerceIn(0, (words.size - 1).coerceAtLeast(0))
    val wordStr = remember(safeIndex, words) { String(words[safeIndex]) }
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current

    Column(
        modifier = Modifier.fillMaxSize().background(TrezerColors.Background).windowInsetsPadding(WindowInsets.navigationBars).padding(horizontal = 20.dp).padding(top = 24.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.SpaceBetween,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(Modifier.height(12.dp))
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            BoxWithConstraints(
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(TrezerColors.TrezerButton).padding(horizontal = 20.dp, vertical = 32.dp)
            ) {
                val availablePx = with(density) { (maxWidth - 56.dp - 12.dp).toPx().coerceAtLeast(120f) }
                val fittedSp = remember(wordStr, availablePx) {
                    var candidate = 44
                    while (candidate > 20) {
                        val res = measurer.measure(wordStr, TextStyle(fontSize = candidate.sp, fontWeight = FontWeight.Bold), maxLines = 1, softWrap = false)
                        if (!res.didOverflowWidth && res.size.width <= availablePx) break
                        candidate -= 2
                    }
                    candidate.coerceIn(20, 44)
                }
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("${safeIndex + 1}", fontSize = 40.sp, fontWeight = FontWeight.Bold, color = Color.White.copy(alpha = 0.45f), modifier = Modifier.width(56.dp))
                    Spacer(Modifier.width(12.dp))
                    Text(wordStr, fontSize = fittedSp.sp, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1, softWrap = false, overflow = TextOverflow.Clip)
                }
            }
        }
        Row(modifier = Modifier.fillMaxWidth().padding(bottom = 28.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TrezerSecondaryButton(text = "Back", onClick = onPrevWord, modifier = Modifier.weight(1f))
            TrezerPrimaryButton(text = if (safeIndex < words.lastIndex) "Next word" else "Continue", onClick = onNextWord, modifier = Modifier.weight(1f))
        }
    }
}
