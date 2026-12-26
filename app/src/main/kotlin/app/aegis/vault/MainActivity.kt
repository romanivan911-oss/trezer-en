package app.aegis.vault

import android.content.*
import android.net.Uri
import android.os.*
import android.view.*
import androidx.activity.ComponentActivity
import androidx.activity.compose.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import app.aegis.vault.diagnostics.DiagnosticLog
import app.aegis.vault.ui.TrezerTheme
import app.aegis.vault.whisper.*
import app.aegis.vault.export.*
import java.io.File
import java.util.Locale
import kotlinx.coroutines.*

private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

object AppLockHolder {
    private var controller: LockController? = null
    private var llmClient: LlmIpcClient? = null
    var activeVaultFile: File? = null
    var activeIo: ChunkIO? = null
    var vaultSettings: VaultSettings = VaultSettings()

    @Synchronized
    fun getOrCreate(appContext: Context): Pair<LockController, LlmIpcClient> {
        val existingLc = controller
        val existingLlm = llmClient
        if (existingLc != null && existingLlm != null) return existingLc to existingLlm
        lateinit var lc: LockController
        val llm = LlmIpcClient(appContext) { pid -> lc.registerLlmProcess(pid, SystemClock.elapsedRealtime()) }
        lc = LockController(
            myPid = Process.myPid(),
            processKiller = { pid -> Process.killProcess(pid) },
            onClearClipboard = { runCatching { val cm = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager; if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) cm?.clearPrimaryClip() else cm?.setPrimaryClip(ClipData.newPlainText("", "")) } },
            onCloseSharedMemory = { llm.closeActiveShm() }
        )
        controller = lc
        llmClient = llm
        return lc to llm
    }
}

class MainActivity : ComponentActivity() {
    private lateinit var llmClient: LlmIpcClient
    private lateinit var lockController: LockController
    private var screenOffReceiver: BroadcastReceiver? = null
    private var usbGuardMonitor: UsbGuardMonitor? = null
    @Volatile private var pendingUsbLock = false
    override fun onCreate(savedInstanceState: Bundle?) {
        DiagnosticLog.event(DiagnosticLog.Event.ACTIVITY_CREATE); super.onCreate(savedInstanceState)
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        val pair = AppLockHolder.getOrCreate(applicationContext)
        lockController = pair.first
        llmClient = pair.second
        screenOffReceiver = lockController.registerScreenOffReceiver(this)
        // P1-6: USB data mode. If the app is in the foreground we do not flash the UI —
        // we defer the lock until the app goes to background (onStop).
        usbGuardMonitor = UsbGuardMonitor(applicationContext) {
            if (!AppLockHolder.vaultSettings.usbGuard) return@UsbGuardMonitor
            if (lockController.isForegroundNow()) pendingUsbLock = true
            else lockController.lockNow(LockReason.UsbAttached)
        }.also { it.start() }
        val storage = MultiVaultStorage(noBackupFilesDir, keyProvider = AndroidKeystorePoolKeyProvider()).apply {
            onDuressWipe = {
                DiagnosticLog.wipeAll()
                runCatching { applicationContext.deleteSharedPreferences("aegis_copy_state") }
                runCatching { applicationContext.deleteSharedPreferences("whisper_preset") }
                runCatching { applicationContext.deleteSharedPreferences("trezer_model_meta") }
            }
        }
        setContent {
            TrezerTheme {
                var showSplash by remember { mutableStateOf(true) }
                if (showSplash) {
                    TrezerSplashScreen(onFinished = { showSplash = false })
                } else {
                    TrezerGearsBackground {
                        Surface(Modifier.fillMaxSize(), color = androidx.compose.ui.graphics.Color.Transparent) {
                            AegisRootScaffold(storage, lockController, llmClient, { moveTaskToBack(true) }, { finish() })
                        }
                    }
                }
            }
        }
    }
    override fun dispatchTouchEvent(ev: MotionEvent?): Boolean {
        if (ev != null && (ev.actionMasked == MotionEvent.ACTION_DOWN || ev.actionMasked == MotionEvent.ACTION_MOVE || ev.actionMasked == MotionEvent.ACTION_POINTER_DOWN)) lockController.onUserActivity(SystemClock.elapsedRealtime())
        return super.dispatchTouchEvent(ev)
    }
    override fun onStart() { DiagnosticLog.event(DiagnosticLog.Event.ACTIVITY_START); super.onStart(); lockController.onStart(SystemClock.elapsedRealtime()) }
    override fun onResume() { DiagnosticLog.event(DiagnosticLog.Event.ACTIVITY_RESUME); super.onResume() }
    override fun onPause() { DiagnosticLog.event(DiagnosticLog.Event.ACTIVITY_PAUSE); super.onPause() }
    override fun onStop() {
        DiagnosticLog.event(DiagnosticLog.Event.ACTIVITY_STOP); super.onStop()
        lockController.onStop(SystemClock.elapsedRealtime())
        if (pendingUsbLock) { pendingUsbLock = false; lockController.lockNow(LockReason.UsbAttached) }
    }
    override fun onSaveInstanceState(outState: Bundle) { /* do not save state in system Bundle */ }
    override fun onDestroy() {
        DiagnosticLog.event(DiagnosticLog.Event.ACTIVITY_DESTROY)
        screenOffReceiver?.let { lockController.unregisterScreenOffReceiver(this, it) }; screenOffReceiver = null
         super.onDestroy()
    }
}

@Composable
private fun AegisRootScaffold(
    storage: MultiVaultStorage, lockController: LockController, llmClient: LlmIpcClient,
    onMoveToBackground: () -> Unit, onExitApp: () -> Unit
) {
    var poolReady by remember { mutableStateOf(storage.isPoolInitialized()) }
    if (!poolReady) {
        PoolInitScreen(storage = storage, onCompleted = { poolReady = true })
        return
    }
    var creatingVault by remember { mutableStateOf(false) }
    var activeVaultFile by remember { mutableStateOf(AppLockHolder.activeVaultFile) }
    var activeIo by remember { mutableStateOf(AppLockHolder.activeIo) }
    var vaultSettings by remember { mutableStateOf(AppLockHolder.vaultSettings) }
    var lockState by remember { mutableStateOf(lockController.currentState()) }
    var staleBanner by remember { mutableStateOf(false) }
    var openDoc by remember { mutableStateOf<VaultFileItem?>(null) }
    var showBackupScreen by remember { mutableStateOf(false) }
    var showTransferScreen by remember { mutableStateOf(false) }
    var showHelpScreen by remember { mutableStateOf(false) }
    var filesRev by remember { mutableStateOf(0) }
    var securitySubScreen by remember { mutableStateOf(0) }
    val ctx = LocalContext.current
    LaunchedEffect(storage) { withContext(Dispatchers.IO) { storage.purgeLegacyV1Files(listOf(ctx.filesDir)) } }
    val whisperEngine = remember { WhisperEngine(ctx) }
    var activePreset by remember { mutableStateOf(WhisperPresets.current(ctx)) }
    var installedIds by remember { mutableStateOf(WhisperPreset.all().filter { WhisperModelStore.isInstalled(ctx, it) }.map { it.id }.toSet()) }
    var pendingImportPreset by remember { mutableStateOf<WhisperPreset?>(null) }
    var importingPresetId by remember { mutableStateOf<String?>(null) }
    var modelImportPct by remember { mutableStateOf(0) }
    var modelHint by remember { mutableStateOf<String?>(null) }
    var modelError by remember { mutableStateOf<String?>(null) }
    val copyStore = remember { SharedPrefsCopyStateStore(ctx) }
    var copyState by remember { mutableStateOf(copyStore.load()) }
    var isCopying by remember { mutableStateOf(false) }
    var copiedBytes by remember { mutableStateOf(0L) }
    var totalBytes by remember { mutableStateOf(0L) }
    var copyStatus by remember { mutableStateOf<String?>(null) }
    var copyError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        while (true) {
            delay(1_000L); val now = SystemClock.elapsedRealtime()
            lockController.onTick(now); lockController.onLlmTick(now); llmClient.onIdleTick(now); whisperEngine.onIdleTick(now); lockState = lockController.currentState()
        }
    }
    if (creatingVault) {
        val phrase = remember {
            (1..32).asSequence().map { Mnemonic.generate(Csprng()) }.firstOrNull { w ->
                val j = Mnemonic.joinWords(w); try { storage.isPhraseAvailable(j) } finally { j.fill(' ') }
            } ?: Mnemonic.generate(Csprng())
        }
        OnboardingScreen(
            primaryPhrase = phrase,
            skipWelcome = true,
            onCreateContainer = { words, onProgress -> storage.createVault(words, onProgress) },
            onExitApp = { creatingVault = false },
            onCompleted = { creatingVault = false }
        )
        return
    }
    val multiUnlock = remember(storage) { MultiUnlockCoordinator(storage) }
    if (lockState == LockState.CryptoLocked) {
        if (lockController.activeSession() != null) { DiagnosticLog.event(DiagnosticLog.Event.STATE_INVARIANT_FAILED); lockController.cryptoLock() }
        LaunchedEffect(Unit) { DiagnosticLog.event(DiagnosticLog.Event.SCREEN_UNLOCK); withContext(Dispatchers.IO) { storage.alignAllMtime() } }
        openDoc = null; showBackupScreen = false; showTransferScreen = false; showHelpScreen = false; securitySubScreen = 0; activeVaultFile = null; activeIo = null
        UnlockScreen(
            multiCoordinator = multiUnlock, expectedSeq = -1L, wipeScope = appScope,
            onUserActivity = { lockController.onUserActivity(SystemClock.elapsedRealtime()) },
            onDiag = { code, name -> runCatching { DiagnosticLog.event(DiagnosticLog.Event.valueOf(name), code) } },
            onDiagException = { name, t -> runCatching { DiagnosticLog.exception(DiagnosticLog.Event.valueOf(name), t) } },
            isCryptoLockedAfterSession = lockController.lastLockReason() != null,
            onCreateNewVault = { creatingVault = true },
            onMultiUnlocked = { s, file, io, openedSeq, st ->
                if (!st) storage.recordSeqForFile(file, openedSeq)
                staleBanner = st; activeVaultFile = file; activeIo = io; AppLockHolder.activeVaultFile = file; AppLockHolder.activeIo = io
                val loaded = s.readSettings(); vaultSettings = loaded; AppLockHolder.vaultSettings = loaded; lockController.applyVaultSettings(loaded)
                // P0-1: settings hold only salt + Argon2id tag; the legacy plaintext pinCode is migrated once.
                val pinVerifier = AppScreenLockHolder.getOrCreate()
                if (loaded.pinVerifier.isNotEmpty()) {
                    pinVerifier.restoreVerifier(loaded.pinVerifier)
                } else if (loaded.legacyPinCode.length == 6) {
                    val pc = loaded.legacyPinCode.toCharArray()
                    val migrated = try { pinVerifier.setPin(pc) } finally { pc.fill('\u0000') }
                    if (migrated) {
                        val upd = loaded.copy(pinVerifier = pinVerifier.exportVerifier() ?: "", legacyPinCode = "")
                        vaultSettings = upd; AppLockHolder.vaultSettings = upd
                        appScope.launch(Dispatchers.IO) { runCatching { s.saveSettings(upd) } }
                    }
                }
                val pr = WhisperPreset.byId(loaded.whisperPresetId); if (WhisperModelStore.isInstalled(ctx, pr)) { whisperEngine.selectPreset(pr); activePreset = pr }
                lockController.onSessionOpened(s, io, SystemClock.elapsedRealtime()); lockState = lockController.currentState()
            }
        )
    } else {
        Box(modifier = Modifier.fillMaxSize()) {
            val session = lockController.activeSession() ?: run { LaunchedEffect(Unit) { DiagnosticLog.event(DiagnosticLog.Event.STATE_INVARIANT_FAILED); lockController.cryptoLock(); lockState = LockState.CryptoLocked }; return@Box }
            val currentFile = activeVaultFile ?: AppLockHolder.activeVaultFile ?: run { lockController.cryptoLock(); lockState = LockState.CryptoLocked; return@Box }
            val currentIoSize = activeIo?.size() ?: currentFile.length()
            val files = remember(session, staleBanner, filesRev, currentIoSize) { FilesCoordinator(session, currentIoSize, staleBanner) }
            val search = remember(session) { SearchCoordinator(session) }
            LaunchedEffect(session) { whisperEngine.preload() }
            val transferState = remember(session) { app.aegis.vault.export.TransferUiState(appScope, { open -> lockController.isCopyInProgress = open }) { filesRev++; search.rebuildIndex() } }
            val doc = openDoc
            BackHandler(enabled = lockState == LockState.Unlocked && doc == null) {
                lockController.onUserActivity(SystemClock.elapsedRealtime())
                when { securitySubScreen == 2 -> securitySubScreen = 1; securitySubScreen == 1 -> securitySubScreen = 0; showHelpScreen -> showHelpScreen = false; showTransferScreen -> if (!transferState.busy) showTransferScreen = false; showBackupScreen -> if (!isCopying) showBackupScreen = false; else -> onMoveToBackground() }
            }
            if (doc != null) {
                LaunchedEffect(doc.name) { DiagnosticLog.event(DiagnosticLog.Event.SCREEN_EDITOR) }
                val text = remember(doc.name) { val b = session.readFile(doc.name) ?: ByteArray(0); try { Utf8.decode(b) } finally { b.fill(0) } }
                val editor = remember(doc.name) { EditorCoordinator(session, doc.name, doc.format, text) }
                EditorScreen(
                    coordinator = editor,
                    onClose = { lockController.onUserActivity(SystemClock.elapsedRealtime()); openDoc = null; search.rebuildIndex() },
                    onUserActivity = {},
                    onWarmupModel = { whisperEngine.preload() },
                    maxRecordSeconds = activePreset.maxRecordSeconds,
                            onVoiceRecorded = { pcm, cb -> whisperEngine.transcribe(pcm, cb) },
                    voiceEngineState = { whisperEngine.currentEngineState() },
                    onDiagEvent = { name -> runCatching { DiagnosticLog.event(DiagnosticLog.Event.valueOf(name)) } },
                    onLockNow = { openDoc = null; showBackupScreen = false; securitySubScreen = 0; lockState = LockState.CryptoLocked; lockController.lockNow(LockReason.Manual); lockState = lockController.currentState() }
                )
            } else {
                val pickModelLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
                    val target = pendingImportPreset
                    if (uri == null || target == null) { pendingImportPreset = null; lockController.isCopyInProgress = false; return@rememberLauncherForActivityResult }
                    importingPresetId = target.id; modelImportPct = 0; modelError = null
                    appScope.launch(Dispatchers.IO) {
                        try {
                            val out = WhisperModelStore.importFromUri(ctx, target, uri) { done, tot -> modelImportPct = if (tot > 0) (done * 100 / tot).toInt() else 0 }
                            withContext(Dispatchers.Main) {
                                if (out.ok) {
                                    installedIds = WhisperPreset.all().filter { WhisperModelStore.isInstalled(ctx, it) }.map { it.id }.toSet()
                                    whisperEngine.selectPreset(target); activePreset = target; whisperEngine.preload()
                                    val upd = vaultSettings.copy(whisperPresetId = target.id); vaultSettings = upd; appScope.launch(Dispatchers.IO) { session.saveSettings(upd) }
                                    modelError = out.warning; modelHint = null
                                } else modelError = out.warning ?: "Model import failed"
                            }
                        } finally { withContext(Dispatchers.Main) { importingPresetId = null; pendingImportPreset = null }; lockController.isCopyInProgress = false }
                    }
                }
                val createDocLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri: Uri? ->
                    if (uri == null) { lockController.isCopyInProgress = false; return@rememberLauncherForActivityResult }
                    isCopying = true; copyStatus = null; copyError = null; copiedBytes = 0L; totalBytes = currentFile.length()
                    appScope.launch(Dispatchers.IO) {
                        try {
                            val outcome = VaultCopyTarget.copyUnmaskedToUri(ctx, storage, currentFile, uri) { done, tot -> copiedBytes = done; totalBytes = tot }
                            withContext(Dispatchers.Main) {
                                when (outcome) {
                                    is VaultCopyOutcome.Success -> { val u = CopyState(System.currentTimeMillis(), session.seq, outcome.result.bytes, true); copyStore.save(u); copyState = u; copyStatus = "Backup verified (${outcome.result.bytes} bytes)" }
                                    VaultCopyOutcome.Cancelled -> Unit
                                    is VaultCopyOutcome.Error -> copyError = outcome.message
                                }
                            }
                        } finally { withContext(Dispatchers.Main) { isCopying = false }; lockController.isCopyInProgress = false }
                    }
                }
                when {
                    securitySubScreen == 1 -> SecuritySettingsScreen(
                        currentPin = CharArray(0),
                        onVerifyOldPin = { entered -> AppScreenLockHolder.getOrCreate().verify(entered) == ScreenLockVerifier.VerifyOutcome.Valid },
                        onSaveNewPin = { newPin ->
                            val ok = AppScreenLockHolder.getOrCreate().setPin(newPin)
                            if (ok) {
                                val upd = vaultSettings.copy(pinVerifier = AppScreenLockHolder.getOrCreate().exportVerifier() ?: "", legacyPinCode = "")
                                vaultSettings = upd; AppLockHolder.vaultSettings = upd
                                appScope.launch(Dispatchers.IO) { session.saveSettings(upd) }
                            }
                            ok
                        },
                        onChangePrimaryPhrase = { curWords, nextWords ->
                            val c = Mnemonic.joinWords(curWords); val n = Mnemonic.joinWords(nextWords)
                            try {
                                if (!storage.isPhraseAvailable(n)) false
                                else {
                                    val ok = session.changePrimaryPassphrase(c, n, Argon2id()) == VaultSession.SlotOpResult.Ok
                                    if (ok) activeVaultFile = storage.renameVaultAfterPrimaryChange(currentFile, nextWords)
                                    ok
                                }
                            } finally { c.fill(' '); n.fill(' ') }
                        },
                        onOpenSlots = { lockController.onUserActivity(SystemClock.elapsedRealtime()); securitySubScreen = 2 },
                        vaultSettings = vaultSettings,
                        onUpdateVaultSettings = { next ->
                            vaultSettings = next; lockController.applyVaultSettings(next)
                            appScope.launch(Dispatchers.IO) { session.saveSettings(next) }
                        },
                        presets = WhisperPreset.all().map { pr ->
                            val msTok = WhisperPresets.speedMsPerCtxTok(ctx)
                            val rec = if (pr == WhisperPreset.MAX) (msTok > 0f && msTok < 4.0f) else (pr == WhisperPresets.recommend(ctx))
                            WhisperPresetUi(pr.id, pr.title, pr.quality, pr.wrongModelHint, installedIds.contains(pr.id), activePreset == pr, rec, pr.downloadUrl)
                        },
                        diskUsageLine = "Used: ${WhisperModelStore.totalBytes(ctx) / (1024 * 1024)} MB of 524 MB",
                        deviceSpeedLine = WhisperPresets.speedMsPerCtxTok(ctx).let { sp -> if (sp > 0f) String.format(Locale.US, "Speed: %.2f ms/token • 5 s phrase: ~%d ms", sp, WhisperPresets.estimateFiveSecondsMs(ctx)) else "" },
                        importingPresetId = importingPresetId, importPct = modelImportPct, modelHint = modelHint, modelError = modelError,
                        onSelectPreset = { id ->
                            val pr = WhisperPreset.byId(id); whisperEngine.selectPreset(pr); activePreset = pr; whisperEngine.preload()
                            val upd = vaultSettings.copy(whisperPresetId = pr.id); vaultSettings = upd; appScope.launch(Dispatchers.IO) { session.saveSettings(upd) }
                            modelError = null; modelHint = null
                        },
                        onImportPreset = { id -> val pr = WhisperPreset.byId(id); pendingImportPreset = pr; modelHint = "Import '${pr.title}': ${pr.wrongModelHint}"; modelError = null; lockController.onUserActivity(SystemClock.elapsedRealtime()); lockController.isCopyInProgress = true; pickModelLauncher.launch(arrayOf("*/*")) },
                        onDeletePreset = { id -> val pr = WhisperPreset.byId(id); WhisperModelStore.delete(ctx, pr); installedIds = WhisperPreset.all().filter { WhisperModelStore.isInstalled(ctx, it) }.map { it.id }.toSet(); if (activePreset == pr) whisperEngine.free(); modelError = null },
                        onBack = { lockController.onUserActivity(SystemClock.elapsedRealtime()); securitySubScreen = 0 }
                    )
                    securitySubScreen == 2 -> SlotSettingsScreen(
                        hasDuressSlot = session.isSlotConfigured(2),
                        isPhraseUnique = { words -> val j = Mnemonic.joinWords(words); try { storage.isPhraseAvailable(j) } finally { j.fill(' ') } },
                        onSetDuressPhrase = { p, d -> val pj = Mnemonic.joinWords(p); val dj = Mnemonic.joinWords(d); try { if (!storage.isPhraseAvailable(dj)) VaultSession.SlotOpResult.SameAsPrimary else session.setDuressPassphrase(pj, dj, Argon2id()) } finally { pj.fill(' '); dj.fill(' ') } },
                        onRemoveDuressSlot = { session.clearSlotAtomic(2) },
                        onBack = { lockController.onUserActivity(SystemClock.elapsedRealtime()); securitySubScreen = 1 }
                    )
                    showBackupScreen -> BackupScreen(
                        containerSizeBytes = currentFile.length(), currentSeq = session.seq, copyState = copyState,
                        isCopying = isCopying, copiedBytes = copiedBytes, totalBytes = totalBytes, statusMessage = copyStatus, errorMessage = copyError,
                        onSaveCopyClick = { lockController.onUserActivity(SystemClock.elapsedRealtime()); lockController.isCopyInProgress = true; createDocLauncher.launch(VaultCopyTarget.buildSuggestedFileName(session.seq)) },
                        onBack = { lockController.onUserActivity(SystemClock.elapsedRealtime()); if (!isCopying) showBackupScreen = false }
                    )
                    showHelpScreen -> HelpScreen(
                        onClose = { lockController.onUserActivity(SystemClock.elapsedRealtime()); showHelpScreen = false },
                        onPickerOpen = { open -> lockController.isCopyInProgress = open },
                        onUserActivity = { lockController.onUserActivity(SystemClock.elapsedRealtime()) }
                    )
                    showTransferScreen -> {
                        val transferSource = remember(session, filesRev) { VaultSessionSource(session, { files.state().files.map { it.name } }) }
                        TransferScreen(
                            source = transferSource, state = transferState,
                            validatePhrase = { ph -> storage.verifyPhraseForFile(currentFile, ph) },
                            onExternalPickerOpen = { open -> lockController.isCopyInProgress = open },
                            onClose = { lockController.onUserActivity(SystemClock.elapsedRealtime()); if (!transferState.busy) showTransferScreen = false },
                            onUserActivity = { lockController.onUserActivity(SystemClock.elapsedRealtime()) }
                        )
                    }
                    else -> {
                        LaunchedEffect(Unit) { DiagnosticLog.event(DiagnosticLog.Event.SCREEN_FILES) }
                        FilesScreen(
                            filesCoordinator = files, searchCoordinator = search,
                            onOpenDocument = { lockController.onUserActivity(SystemClock.elapsedRealtime()); openDoc = it },
                            onOpenSecurity = { lockController.onUserActivity(SystemClock.elapsedRealtime()); securitySubScreen = 1 },
                            onOpenBackup = { lockController.onUserActivity(SystemClock.elapsedRealtime()); copyStatus = null; copyError = null; showBackupScreen = true },
                            onOpenTransfer = { lockController.onUserActivity(SystemClock.elapsedRealtime()); showTransferScreen = true },
                            onOpenHelp = { lockController.onUserActivity(SystemClock.elapsedRealtime()); showHelpScreen = true },
                            onLockVault = { openDoc = null; showBackupScreen = false; showTransferScreen = false; securitySubScreen = 0; lockState = LockState.CryptoLocked; lockController.lockNow(LockReason.Manual); lockState = lockController.currentState() },
                            onUserActivity = { lockController.onUserActivity(SystemClock.elapsedRealtime()) }
                        )
                    }
                }
            }
            if (lockState == LockState.ScreenLocked) {
                val verifier = remember { AppScreenLockHolder.getOrCreate() }
                if (!verifier.isConfigured()) {
                    // P0-7: with no PIN configured the screen lock must not pass through — it crypto-locks the vault.
                    LaunchedEffect(Unit) {
                        lockController.cryptoLock()
                        lockState = lockController.currentState()
                    }
                } else {
                    LaunchedEffect(Unit) { DiagnosticLog.event(DiagnosticLog.Event.SCREEN_PIN_LOCK) }
                    ScreenPinLockOverlay(
                        verifier = verifier,
                        remainingSecondsProvider = { lockController.remainingCountdownSeconds(SystemClock.elapsedRealtime()) },
                        onUnlocked = { lockController.onScreenPinVerified(SystemClock.elapsedRealtime()); lockState = lockController.currentState() },
                        onCryptoLock = { openDoc = null; showBackupScreen = false; showTransferScreen = false; securitySubScreen = 0; lockController.cryptoLock(); lockState = lockController.currentState() }
                    )
                }
            }
        }
    }
}