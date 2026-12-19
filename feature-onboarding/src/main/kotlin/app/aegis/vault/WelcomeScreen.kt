package app.aegis.vault

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun WelcomeScreen(onStartCreate: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().background(TrezerColors.Background).windowInsetsPadding(WindowInsets.navigationBars).padding(horizontal = 20.dp).padding(top = 24.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Column(
            modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("TREZER EN", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = TrezerColors.TextPrimary)
            Text("Offline encrypted vault", fontSize = 15.sp, fontWeight = FontWeight.Medium, color = TrezerColors.TextCaption)
            Spacer(Modifier.height(4.dp))
            Text("Everything you write stays in an encrypted pool on this phone. No account, no server, no sync: the app has no Internet permission and never asks for it. The only permission is the microphone, used for offline voice dictation.", fontSize = 15.sp, lineHeight = 21.sp, color = TrezerColors.TextPrimary)
            Text("Your key is never stored anywhere. It is derived from a seven-word passphrase generated on the next step. The passphrase exists only on the paper you write down or print: the app does not keep it and cannot recover it.", fontSize = 15.sp, lineHeight = 21.sp, color = TrezerColors.TextPrimary)
            Text(
                text = buildAnnotatedString {
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append("If the passphrase is lost, the container cannot be opened by anyone. ") }
                    append("There is no recovery—that is not an oversight, it is the condition under which encryption actually means something. Seven words provide 84 bits of entropy: brute-forcing is infeasible and guessing is impossible.")
                },
                fontSize = 15.sp, lineHeight = 21.sp, color = TrezerColors.TextPrimary, modifier = Modifier.padding(vertical = 4.dp)
            )
            Text("Data is encrypted with XChaCha20-Poly1305 and the key is derived via Argon2id. The strength of the whole scheme equals the strength of your passphrase and your habit of locking your phone.", fontSize = 15.sp, lineHeight = 21.sp, color = TrezerColors.TextPrimary)
            Text("What the app never does: never sends anything over the network, never shows note previews in Recents, blocks screenshots, keeps no cloud backups, and never asks for an account.", fontSize = 15.sp, lineHeight = 21.sp, color = TrezerColors.TextPrimary)
            Text("What comes next: you will receive a passphrase, verify its seven words, and create your vault. It takes about a minute.", fontSize = 15.sp, lineHeight = 21.sp, color = TrezerColors.TextPrimary)
        }
        Column(
            modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            TrezerPrimaryButton(text = "Create vault", onClick = onStartCreate)
            Text("The passphrase will be shown once. Write it down or print the card", fontSize = 13.sp, color = TrezerColors.TextCaption, textAlign = TextAlign.Center)
        }
    }
}
