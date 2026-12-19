package app.aegis.vault

import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

object TrezerColors {
    val Background = Color(0xFF14161B)
    val BackgroundTopGlow = Color(0xFF2B303B)
    val BackgroundDeep = Color(0xFF0C0E12)
    val SurfaceCard = Color(0xD91E2129)
    val SurfaceBorder = Color(0xFF353B48)
    val TrezerButton = Color(0xFFB54CFF)
    val NeonLilac = Color(0xFFD580FF)
    val NeonLilacDim = Color(0x33B54CFF)
    val OnButton = Color(0xFFFFFFFF)
    val TextPrimary = Color(0xFFF3F5FA)
    val TextCaption = Color(0xFF9BA3B4)
    val CounterGray = Color(0xFF8A92A4)
    val ProgressTrack = Color(0xFF282C37)
    val ValidGreen = Color(0xFF4ADE80)
    val ErrorRed = Color(0xFFFF5C77)
}

@Composable
fun TrezerPrimaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    Button(
        onClick = onClick, enabled = enabled, shape = RoundedCornerShape(16.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = TrezerColors.TrezerButton, contentColor = TrezerColors.OnButton,
            disabledContainerColor = TrezerColors.ProgressTrack, disabledContentColor = TrezerColors.TextCaption
        ),
        modifier = modifier.fillMaxWidth().height(56.dp)
    ) { Text(text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold) }
}

@Composable
fun TrezerSecondaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    OutlinedButton(
        onClick = onClick, enabled = enabled, shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.5.dp, if (enabled) TrezerColors.NeonLilac else TrezerColors.ProgressTrack),
        colors = ButtonDefaults.outlinedButtonColors(containerColor = TrezerColors.SurfaceCard, contentColor = TrezerColors.NeonLilac),
        modifier = modifier.fillMaxWidth().height(56.dp)
    ) { Text(text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold) }
}

@Composable
fun TrezerProgressBar(progress: Float?, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(4.dp)
    Box(modifier = modifier.fillMaxWidth().height(8.dp).clip(shape).background(TrezerColors.ProgressTrack)) {
        if (progress != null) {
            Box(modifier = Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).fillMaxHeight().clip(shape).background(TrezerColors.TrezerButton))
        } else {
            val transition = rememberInfiniteTransition(label = "trezer_indeterminate")
            val offsetFraction by transition.animateFloat(
                initialValue = 0f, targetValue = 0.6f,
                animationSpec = infiniteRepeatable(animation = tween(900, easing = LinearEasing), repeatMode = RepeatMode.Reverse),
                label = "trezer_bar_offset"
            )
            Row(modifier = Modifier.fillMaxSize()) {
                if (offsetFraction > 0f) Spacer(modifier = Modifier.weight(offsetFraction))
                Box(modifier = Modifier.weight(0.4f).fillMaxHeight().clip(shape).background(TrezerColors.TrezerButton))
                val tail = (0.6f - offsetFraction).coerceAtLeast(0f)
                if (tail > 0f) Spacer(modifier = Modifier.weight(tail))
            }
        }
    }
}

@Composable
fun TrezerTopBar(title: String, showBack: Boolean, onBack: () -> Unit, onLock: (() -> Unit)? = null, modifier: Modifier = Modifier) {
    Row(modifier = modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
        if (showBack) {
            IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = TrezerColors.NeonLilac)
            }
        }
        Text(text = title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = TrezerColors.TextPrimary, modifier = Modifier.weight(1f).padding(start = if (showBack) 4.dp else 0.dp))
        if (onLock != null) {
            IconButton(onClick = onLock, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Filled.Lock, contentDescription = "Lock", tint = TrezerColors.NeonLilac)
            }
        }
    }
}

@Composable
fun TrezerBottomActions(modifier: Modifier = Modifier, bottomPadding: Dp = 28.dp, content: @Composable RowScope.() -> Unit) {
    Row(modifier = modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = bottomPadding), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically, content = content)
}
