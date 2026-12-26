package app.aegis.vault

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File
import kotlinx.coroutines.*

const val READ_UNLOCK_VISIBLE_MS = 2_500L

object UnlockCode {
    const val OPENED = "001"
    const val ALREADY_WIPED = "002"
    const val INVALID_PHRASE = "003"
    const val CORRUPT = "004"
    const val DURESS = "005"
    const val EXCEPTION = "006"
    const val TIMEOUT = "007"
    const val START = "008"
}

private const val KEYSTORE_TEXT = "Keystore unavailable. Restart the device."
private const val FAIL_TEXT = "Failed to open vault"

@Composable
fun UnlockScreen(
    coordinator: UnlockCoordinator? = null,
    multiCoordinator: MultiUnlockCoordinator? = null,
    expectedSeq: Long = -1L,
    dictionary: List<String> = Mnemonic.WORDS_LIST,
    isCryptoLockedAfterSession: Boolean = false,
    wipeScope: CoroutineScope? = null,
    showDiagCode: Boolean = false,
    onBack: () -> Unit = {},
    onUserActivity: () -> Unit = {},
    onDiag: (code: String, eventName: String) -> Unit = { _, _ -> },
    onDiagException: (String, Throwable) -> Unit = { _, _ -> },
    onCreateNewVault: (() -> Unit)? = null,
    onWipeRequested: (onProgress: (Float) -> Unit) -> Unit = {},
    onMultiUnlocked: ((VaultSession, File, ChunkIO, Long, Boolean) -> Unit)? = null,
    onUnlocked: (VaultSession, Long, Boolean) -> Unit = { _, _, _ -> }
) {
    val displayNums = remember { (1..7).toList() }
    val controller = remember(dictionary) { PhraseRowsController(displayNumbers = displayNums, expectedWords = null, dictionary = dictionary) }
    val proxyBuffer = remember { SecureKeyBuffer(32) }
    var rev by remember { mutableStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var failureText by remember { mutableStateOf<String?>(null) }
    var statusCode by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    fun clearInputs() { controller.wipe(); proxyBuffer.wipe(); rev++ }
    BackHandler { if (!busy) { if (controller.hasAnyInput()) clearInputs() else onBack() } }
    DisposableEffect(Unit) { onDispose { controller.wipe(); proxyBuffer.wipe() } }
    val allValid = remember(rev) { controller.isAllValid() }

    fun submitPhrase() {
        if (busy || !controller.isAllValid()) return
        val words = controller.exportAllWords()
        busy = true; failureText = null; statusCode = UnlockCode.START; onDiag(UnlockCode.START, "UNLOCK_START")
        var multiAttempt: MultiVaultStorage.OpenAttempt? = null
        scope.launch {
            val startedAt = System.nanoTime() / 1_000_000L
            var outcome: UnlockOutcome? = null; var failure: Throwable? = null
            try {
                outcome = withTimeoutOrNull(20_000L) {
                    withContext(Dispatchers.Default) {
                        if (multiCoordinator != null) {
                            multiAttempt = multiCoordinator.unlock(words, expectedSeq)
                            multiAttempt!!.outcome
                        } else {
                            coordinator!!.unlock(words, expectedSeq)
                        }
                    }
                }
            } catch (c: CancellationException) { throw c } catch (t: Throwable) { failure = t } finally { words.forEach { it.fill('\u0000') } }
            if (outcome !is UnlockOutcome.Opened) {
                val elapsed = System.nanoTime() / 1_000_000L - startedAt
                if (elapsed < READ_UNLOCK_VISIBLE_MS) delay(READ_UNLOCK_VISIBLE_MS - elapsed)
            }
            when {
                failure != null -> { statusCode = UnlockCode.EXCEPTION; onDiag(UnlockCode.EXCEPTION, "UNLOCK_EXCEPTION"); onDiagException("UNLOCK_EXCEPTION", failure); clearInputs(); failureText = FAIL_TEXT }
                outcome == null -> { statusCode = UnlockCode.TIMEOUT; onDiag(UnlockCode.TIMEOUT, "UNLOCK_TIMEOUT"); clearInputs(); failureText = FAIL_TEXT }
                else -> when (outcome) {
                    is UnlockOutcome.Opened -> {
                        statusCode = UnlockCode.OPENED; onDiag(UnlockCode.OPENED, "UNLOCK_SUCCESS"); clearInputs()
                        val vf = multiAttempt?.vaultFile
                        val vio = multiAttempt?.io
                        if (vf != null && vio != null && onMultiUnlocked != null) {
                            onMultiUnlocked(outcome.session, vf, vio, outcome.seq, outcome.stale)
                        } else {
                            onUnlocked(outcome.session, outcome.seq, outcome.stale)
                        }
                    }
                    UnlockOutcome.InvalidPhrase -> { statusCode = UnlockCode.INVALID_PHRASE; onDiag(UnlockCode.INVALID_PHRASE, "UNLOCK_INVALID_PHRASE"); clearInputs(); failureText = FAIL_TEXT }
                    UnlockOutcome.CorruptContainer -> { statusCode = UnlockCode.CORRUPT; onDiag(UnlockCode.CORRUPT, "UNLOCK_CORRUPT_CONTAINER"); clearInputs(); failureText = FAIL_TEXT }
                    UnlockOutcome.AlreadyWiped -> { statusCode = UnlockCode.ALREADY_WIPED; onDiag(UnlockCode.ALREADY_WIPED, "UNLOCK_ALREADY_WIPED"); clearInputs(); failureText = FAIL_TEXT }
                    UnlockOutcome.KeystoreUnavailable -> { statusCode = UnlockCode.EXCEPTION; onDiag(UnlockCode.EXCEPTION, "UNLOCK_EXCEPTION"); clearInputs(); failureText = KEYSTORE_TEXT }
                    UnlockOutcome.DuressTriggered -> {
                        statusCode = UnlockCode.DURESS; onDiag(UnlockCode.DURESS, "UNLOCK_DURESS"); clearInputs()
                        val done = CompletableDeferred<Unit>()
                        (wipeScope ?: scope).launch(Dispatchers.IO + NonCancellable) { try { onWipeRequested { _ -> } } finally { done.complete(Unit) } }
                        done.await(); failureText = FAIL_TEXT
                    }
                }
            }
            busy = false
        }
    }

    Column(modifier = Modifier.fillMaxSize().background(TrezerColors.Background).statusBarsPadding().windowInsetsPadding(WindowInsets.navigationBars), verticalArrangement = Arrangement.Bottom) {
        if (showDiagCode) Text(statusCode ?: "", fontSize = 11.sp, color = Color.White, modifier = Modifier.padding(start = 20.dp, top = 8.dp))
        Spacer(modifier = Modifier.weight(1f))
        Text("Enter your passphrase", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = Color.White, modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp))
        Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            for (i in 0 until controller.rowCount) {
                PhraseCheckRow(i, i + 1, controller, rev, controller.activeRow() == i, { if (!busy) { controller.selectRow(i); rev++; onUserActivity() } }, { controller.toggleVisibility(i); rev++ })
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        Box(modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).height(30.dp), contentAlignment = Alignment.CenterStart) {
            if (busy) Column(verticalArrangement = Arrangement.Center) { TrezerProgressBar(progress = null); Text("Loading…", fontSize = 13.sp, color = Color.White) }
            else if (failureText != null) Text(failureText!!, fontSize = 13.sp, color = TrezerColors.ErrorRed)
        }
        Spacer(modifier = Modifier.height(8.dp))
        TrezerBottomActions(bottomPadding = 0.dp) {
            if (onCreateNewVault != null && !controller.hasAnyInput()) {
                TrezerPrimaryButton(text = "Create vault", enabled = !busy, onClick = onCreateNewVault, modifier = Modifier.fillMaxWidth())
            } else {
                TrezerPrimaryButton(text = "Continue", enabled = allValid && !busy, onClick = { submitPhrase() }, modifier = Modifier.fillMaxWidth())
            }
        }
        Spacer(modifier = Modifier.height(28.dp))
        VaultKeyboard(
            buffer = proxyBuffer, revision = rev, dictionary = dictionary, mode = PhraseInputMode.Enter, showSpace = false, submitEnabled = allValid && !busy,
            onNextField = { if (!busy) { controller.moveNext(); rev++ } }, onBackspaceAction = { if (!busy) { controller.onBackspace(); rev++ } }, longPressDeletesWord = true, onLongBackspaceAction = { if (!busy) { controller.onLongBackspace(); rev++ } },
            onBufferChanged = { if (busy) return@VaultKeyboard; val raw = proxyBuffer.copyToCharArray(); proxyBuffer.wipe(); try { for (ch in raw) if (ch != ' ') controller.onChar(ch) } finally { raw.fill('\u0000') }; rev++; onUserActivity() },
            onSubmit = { submitPhrase() }
        )
    }
}

@Composable
fun ScreenPinLockOverlay(
    verifier: ScreenLockVerifier = AppScreenLockHolder.getOrCreate(),
    remainingSecondsProvider: () -> Int = { 180 },
    onUnlocked: () -> Unit,
    onCryptoLock: () -> Unit
) {
    // P0-7: PIN not configured (or verifier wiped after 10 failures) — crypto-lock instead of passing through.
    LaunchedEffect(verifier) { if (!verifier.isConfigured()) onCryptoLock() }
    BackHandler { }
    val digits = remember { listOf('1', '2', '3', '4', '5', '6', '7', '8', '9') }
    val pinBuf = remember { SecureKeyBuffer(6) }
    var rev by remember { mutableStateOf(0) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var secondsLeft by remember { mutableStateOf(remainingSecondsProvider()) }

    LaunchedEffect(Unit) {
        while (true) { val rem = remainingSecondsProvider(); secondsLeft = rem; if (rem <= 0) { onCryptoLock(); break }; delay(1_000L) }
    }
    DisposableEffect(Unit) { onDispose { pinBuf.wipe() } }

    val pinScope = rememberCoroutineScope()
    var verifying by remember { mutableStateOf(false) }

    fun submitPin() {
        if (verifying || pinBuf.length != 6) return
        val entered = pinBuf.copyToCharArray()
        pinBuf.wipe(); rev++; verifying = true
        pinScope.launch {
            val res = try { withContext(Dispatchers.Default) { verifier.verify(entered) } } finally { entered.fill('\u0000'); verifying = false }
            when (res) {
                ScreenLockVerifier.VerifyOutcome.Valid -> onUnlocked()
                is ScreenLockVerifier.VerifyOutcome.Invalid -> errorMsg = "Incorrect PIN (attempts left: ${res.attemptsLeft})"
                ScreenLockVerifier.VerifyOutcome.NotConfigured -> onUnlocked()
                ScreenLockVerifier.VerifyOutcome.TooManyAttemptsLocked -> onCryptoLock()
            }
        }
    }

    fun pushDigit(d: Char) {
        if (verifying || pinBuf.length >= 6) return
        pinBuf.onKey(Key.CharKey(d)); rev++; errorMsg = null
        if (pinBuf.length == 6) submitPin()
    }

    TrezerGearsBackground(modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.navigationBars)) {
        Column(Modifier.fillMaxSize().statusBarsPadding().padding(horizontal = 20.dp, vertical = 24.dp), Arrangement.SpaceBetween, Alignment.CenterHorizontally) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("$secondsLeft", fontSize = 48.sp, fontWeight = FontWeight.Bold, color = if (secondsLeft <= 30) TrezerColors.ErrorRed else Color.White)
                Text("Seconds until lock. Enter PIN to continue", fontSize = 14.sp, color = Color.White, textAlign = TextAlign.Center)
                SecurePhraseBox(buffer = pinBuf, revision = rev, masked = true, placeholder = "••••••")
                if (errorMsg != null) Text(errorMsg!!, color = TrezerColors.ErrorRed, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                for (row in 0..2) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        for (col in 0..2) { val d = digits[row * 3 + col]; PinPadKey(d.toString(), Modifier.weight(1f)) { pushDigit(d) } }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    PinPadKey("Clear", Modifier.weight(1f)) { if (!verifying) { pinBuf.onKey(Key.Backspace); rev++; errorMsg = null } }
                    PinPadKey("0", Modifier.weight(1f)) { pushDigit('0') }
                    PinPadKey("Enter", Modifier.weight(1f)) { submitPin() }
                }
                Spacer(Modifier.height(4.dp))
                Button(
                    onClick = onCryptoLock,
                    colors = ButtonDefaults.buttonColors(containerColor = TrezerColors.ErrorRed, contentColor = Color.White),
                    modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 52.dp)
                ) { Text("Lock vault now", color = Color.White, fontWeight = FontWeight.Bold) }
            }
        }
    }
}

@Composable
private fun PinPadKey(label: String, modifier: Modifier, onClick: () -> Unit) {
    Box(modifier.defaultMinSize(minHeight = 52.dp).clip(RoundedCornerShape(10.dp)).background(Color.White).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Text(label, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF111111))
    }
}
