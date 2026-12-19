package app.aegis.vault

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun PhraseCheckRow(
    rowIndex: Int,
    displayWordNumber: Int,
    controller: PhraseRowsController,
    revision: Int,
    isFocused: Boolean,
    onSelectRow: () -> Unit,
    onToggleEye: () -> Unit
) {
    val visual = remember(revision, rowIndex) { controller.rowVisualState(rowIndex) }
    val visible = remember(revision, rowIndex) { controller.isRowVisible(rowIndex) }
    val errorText = remember(revision, rowIndex) { controller.rowErrorMessage(rowIndex) }
    val displayText = remember(revision, visible, rowIndex) {
        val raw = controller.rowChars(rowIndex)
        try { if (raw.isEmpty()) "" else if (visible) String(raw) else String(CharArray(raw.size) { '•' }) } finally { raw.fill('\u0000') }
    }
    val borderColor = when {
        visual == RowCheckVisual.ValidGreen -> TrezerColors.ValidGreen
        visual == RowCheckVisual.ErrorRed || errorText != null -> TrezerColors.ErrorRed
        isFocused -> TrezerColors.TextPrimary
        else -> TrezerColors.ProgressTrack
    }
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().height(48.dp).clip(RoundedCornerShape(10.dp)).background(TrezerColors.Background)
                .border(if (visual == RowCheckVisual.ValidGreen || visual == RowCheckVisual.ErrorRed || errorText != null || isFocused) 2.dp else 1.dp, borderColor, RoundedCornerShape(10.dp))
                .clickable(onClick = onSelectRow).padding(start = 10.dp, end = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("$displayWordNumber", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Color.White, modifier = Modifier.width(28.dp))
            Text(
                text = if (displayText.isEmpty() && isFocused) "|" else if (isFocused) "$displayText|" else displayText,
                fontSize = 16.sp, fontFamily = FontFamily.Monospace,
                fontWeight = if (visual == RowCheckVisual.ValidGreen) FontWeight.SemiBold else FontWeight.Normal,
                color = TrezerColors.TextPrimary, maxLines = 1, modifier = Modifier.weight(1f)
            )
            if (visual == RowCheckVisual.ValidGreen) {
                Icon(Icons.Filled.Check, contentDescription = "Confirmed", tint = TrezerColors.ValidGreen, modifier = Modifier.size(20.dp).padding(end = 4.dp))
            }
            val eyeDesc = if (visible) "Hide word $displayWordNumber" else "Show word $displayWordNumber"
            IconButton(onClick = onToggleEye, modifier = Modifier.size(44.dp).semantics { contentDescription = eyeDesc }) {
                EyeGlyph(visible = visible)
            }
        }
        if (errorText != null) Text(errorText, fontSize = 12.sp, color = TrezerColors.ErrorRed, modifier = Modifier.padding(start = 38.dp, top = 2.dp))
    }
}

@Composable
private fun EyeGlyph(visible: Boolean) {
    Canvas(modifier = Modifier.size(20.dp)) {
        val w = size.width; val h = size.height
        val path = Path().apply {
            moveTo(w * 0.08f, h * 0.5f)
            quadraticTo(w * 0.5f, h * 0.12f, w * 0.92f, h * 0.5f)
            quadraticTo(w * 0.5f, h * 0.88f, w * 0.08f, h * 0.5f)
            close()
        }
        drawPath(path, color = TrezerColors.TextPrimary, style = Stroke(width = 1.8.dp.toPx()))
        drawCircle(color = TrezerColors.TextPrimary, radius = h * 0.14f, center = Offset(w * 0.5f, h * 0.5f))
        if (visible) drawLine(color = TrezerColors.TextPrimary, start = Offset(w * 0.16f, h * 0.84f), end = Offset(w * 0.84f, h * 0.16f), strokeWidth = 1.8.dp.toPx(), cap = StrokeCap.Round)
    }
}
