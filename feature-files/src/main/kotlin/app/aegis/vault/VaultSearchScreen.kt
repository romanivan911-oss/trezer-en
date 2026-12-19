package app.aegis.vault

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun VaultSearchScreen(
    searchCoordinator: SearchCoordinator,
    files: List<VaultFileItem>,
    onOpenDocument: (VaultFileItem) -> Unit,
    onClose: () -> Unit,
    onUserActivity: () -> Unit
) {
    val buffer = remember { SecureKeyBuffer(128) }
    var rev by remember { mutableStateOf(0) }
    DisposableEffect(Unit) { onDispose { buffer.wipe() } }

    val query = remember(rev) {
        val raw = buffer.copyToCharArray()
        try { String(raw) } finally { raw.fill('\u0000') }
    }
    val hits = remember(query) {
        if (query.isBlank()) emptyList() else searchCoordinator.search(query.trim())
    }

    TrezerGearsBackground {
        Column(modifier = Modifier.fillMaxSize().statusBarsPadding().windowInsetsPadding(WindowInsets.navigationBars)) {
            Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { buffer.wipe(); onClose() }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = TrezerColors.NeonLilac)
                }
                Text("Search vault", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = TrezerColors.TextPrimary, modifier = Modifier.weight(1f))
                if (query.isNotEmpty()) {
                    TextButton(onClick = { buffer.wipe(); rev++; onUserActivity() }) {
                        Text("Clear", color = TrezerColors.NeonLilac)
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).clip(RoundedCornerShape(14.dp))
                    .background(TrezerColors.SurfaceCard).border(1.5.dp, TrezerColors.NeonLilac, RoundedCornerShape(14.dp)).padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Default.Search, contentDescription = null, tint = TrezerColors.NeonLilac)
                Spacer(Modifier.width(10.dp))
                Text(
                    text = if (query.isEmpty()) "Enter a word or phrase…" else query,
                    color = if (query.isEmpty()) TrezerColors.TextCaption else TrezerColors.TextPrimary,
                    fontSize = 16.sp, maxLines = 1, modifier = Modifier.weight(1f)
                )
            }
            LazyColumn(
                modifier = Modifier.weight(1f).padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (query.isBlank()) {
                    item {
                        Box(Modifier.fillParentMaxSize(), contentAlignment = Alignment.Center) {
                            Text("Index runs in memory —\nresults appear as you type", color = TrezerColors.TextCaption, fontSize = 14.sp)
                        }
                    }
                } else if (hits.isEmpty()) {
                    item {
                        Box(Modifier.fillParentMaxSize(), contentAlignment = Alignment.Center) {
                            Text("No matches found for '${query.trim()}'", color = TrezerColors.TextCaption, fontSize = 14.sp)
                        }
                    }
                } else {
                    items(hits, key = { it.docId }) { hit ->
                        Card(
                            colors = CardDefaults.cardColors(containerColor = TrezerColors.SurfaceCard),
                            border = BorderStroke(1.dp, TrezerColors.SurfaceBorder),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth().clickable {
                                onUserActivity()
                                files.firstOrNull { it.name == hit.name }?.let { doc -> buffer.wipe(); onOpenDocument(doc) }
                            }
                        ) {
                            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(hit.name, fontWeight = FontWeight.Bold, color = TrezerColors.NeonLilac, fontSize = 15.sp)
                                Text(highlightSnippet(hit.snippet, query), fontSize = 13.sp, color = TrezerColors.TextPrimary)
                            }
                        }
                    }
                }
            }
            VaultKeyboard(
                buffer = buffer, revision = rev, dictionary = emptyList(), mode = PhraseInputMode.Enter,
                showSpace = true, submitEnabled = query.isNotBlank(), submitLabel = "Search",
                onNextField = null,
                onLongBackspaceAction = { buffer.onKey(Key.LongBackspace); rev++; onUserActivity() },
                onBufferChanged = { rev++; onUserActivity() },
                onSubmit = { onUserActivity() }
            )
        }
    }
}

private fun highlightSnippet(snippet: String, query: String): AnnotatedString {
    val terms = query.trim().split(Regex("\\s+")).filter { it.length >= 2 }
    if (terms.isEmpty()) return AnnotatedString(snippet)
    return buildAnnotatedString {
        var idx = 0
        val lower = snippet.lowercase()
        while (idx < snippet.length) {
            var bestPos = -1
            var bestLen = 0
            for (t in terms) {
                val p = lower.indexOf(t.lowercase(), idx)
                if (p >= 0 && (bestPos < 0 || p < bestPos)) { bestPos = p; bestLen = t.length }
            }
            if (bestPos < 0) { append(snippet.substring(idx)); break }
            if (bestPos > idx) append(snippet.substring(idx, bestPos))
            withStyle(SpanStyle(color = TrezerColors.NeonLilac, background = TrezerColors.NeonLilacDim, fontWeight = FontWeight.Bold)) {
                append(snippet.substring(bestPos, bestPos + bestLen))
            }
            idx = bestPos + bestLen
        }
    }
}
