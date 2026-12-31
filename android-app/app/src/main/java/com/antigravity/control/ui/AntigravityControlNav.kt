package com.antigravity.control.ui

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import com.antigravity.control.data.model.AppThemeMode
import com.antigravity.control.data.model.PermissionPreset
import com.antigravity.control.data.model.UpdateStatus
import com.antigravity.control.system.BiometricGate
import com.antigravity.control.ui.components.DevicesBottomSheet
import com.antigravity.control.ui.components.UpdateDialog
import com.antigravity.control.ui.components.ViewOptionsBottomSheet
import com.antigravity.control.ui.screens.BridgeTerminalScreen
import com.antigravity.control.ui.screens.FilesEditorScreen
import com.antigravity.control.ui.screens.GitHubCiScreen
import com.antigravity.control.ui.screens.GoogleSignInScreen
import com.antigravity.control.ui.screens.HomeScreen
import com.antigravity.control.ui.screens.PreviewScreen
import com.antigravity.control.ui.screens.QrScannerScreen
import com.antigravity.control.ui.screens.QuotaScreen
import com.antigravity.control.ui.screens.ReviewChangesScreen
import com.antigravity.control.ui.screens.SettingsScreen
import com.antigravity.control.ui.screens.ThreadScreen
import com.antigravity.control.ui.theme.AntigravityTheme

sealed class ActiveRoute {
    data object Home : ActiveRoute()
    data class Thread(val threadId: String) : ActiveRoute()
    data class Files(val projectName: String, val initialFile: String? = null) : ActiveRoute()
    data class Diff(val projectName: String) : ActiveRoute()
    data class Preview(val title: String, val projectName: String, val filePath: String) : ActiveRoute()
    data object QrScanner : ActiveRoute()
    data object Terminal : ActiveRoute()
    data object Settings : ActiveRoute()
    data object GoogleSignIn : ActiveRoute()
    data object Quota : ActiveRoute()
    data class GitHubCi(val repo: String) : ActiveRoute()
}

@Composable
fun AntigravityControlRoot(
    viewModel: AppViewModel,
    initialRouteOverride: ActiveRoute? = null,
    onConsumedRouteOverride: () -> Unit = {}
) {
    val context = LocalContext.current
    val ui by viewModel.ui.collectAsState()
    val settings by viewModel.settings.collectAsState()
    val threads by viewModel.threads.collectAsState()
    val updateState by viewModel.updateState.collectAsState()
    val quotaAccounts by viewModel.quotaAccounts.collectAsState()
    val modelCatalog by viewModel.modelCatalog.collectAsState()

    val themeMode = runCatching { AppThemeMode.valueOf(settings.themeMode) }.getOrDefault(AppThemeMode.DARK)
    val snackbarHostState = remember { SnackbarHostState() }

    var route by remember {
        mutableStateOf<ActiveRoute>(
            if (!settings.hasCompletedWelcome && !settings.hasGoogleAccount()) {
                ActiveRoute.GoogleSignIn
            } else {
                ActiveRoute.Home
            }
        )
    }
    var composerValue by remember { mutableStateOf(TextFieldValue("")) }
    var lastLocalTypeAtMs by remember { mutableStateOf(0L) }
    val setComposerPlainText: (String) -> Unit = { txt ->
        lastLocalTypeAtMs = System.currentTimeMillis()
        composerValue = TextFieldValue(text = txt, selection = TextRange(txt.length))
    }
    val handleLocalComposerChange: (TextFieldValue) -> Unit = { next ->
        val textChanged = next.text != composerValue.text
        composerValue = next
        if (textChanged) {
            lastLocalTypeAtMs = System.currentTimeMillis()
        }
        viewModel.broadcastLiveDraft(next.text, next.selection.start, next.selection.end)
    }
    var selectedModel by remember(settings.defaultModel) { mutableStateOf(settings.defaultModel) }
    var selectedEffort by remember(settings.defaultEffort) { mutableStateOf(settings.defaultEffort) }
    var permissionPreset by remember(settings.defaultPermission) {
        mutableStateOf(
            runCatching { PermissionPreset.valueOf(settings.defaultPermission) }.getOrDefault(PermissionPreset.REQUEST_REVIEW)
        )
    }

    var showDevicesSheet by remember { mutableStateOf(false) }
    var showViewOptionsSheet by remember { mutableStateOf(false) }
    var showUpdateDialog by remember { mutableStateOf(false) }
    var lastAutoPromptedTag by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(updateState.status, updateState.latestRelease?.tagName) {
        val rel = updateState.latestRelease
        if (updateState.status == UpdateStatus.NEEDS_INSTALL_PERMISSION) {
            showUpdateDialog = true
        } else if (updateState.status == UpdateStatus.UPDATE_AVAILABLE && rel != null && rel.tagName != lastAutoPromptedTag) {
            lastAutoPromptedTag = rel.tagName
            showUpdateDialog = true
        }
    }

    LaunchedEffect(initialRouteOverride) {
        if (initialRouteOverride != null) {
            route = initialRouteOverride
            onConsumedRouteOverride()
        }
    }

    LaunchedEffect(ui.prefilledPrompt) {
        if (ui.prefilledPrompt.isNotBlank()) {
            setComposerPlainText(ui.prefilledPrompt)
            viewModel.setPrefilledPrompt("")
        }
    }

    // Instant PC submit-clear: when Antigravity Zin sends the prompt, clear Android composer immediately (bypass 2.6s typing guard!)
    LaunchedEffect(ui.remoteLiveDraftClearSeq) {
        if (ui.remoteLiveDraftClearSeq > 0L) {
            if (composerValue.text.isNotEmpty()) {
                composerValue = TextFieldValue("")
                lastLocalTypeAtMs = 0L
            }
        }
    }

    // Real-time 2-way typing + exact text cursor mirror: PC Antigravity zin -> Android ComposerBar!
    // STRICT ANTI-OVERWRITE GUARD: never disturb active typing or Vietnamese Telex/VNI IME composition!
    LaunchedEffect(ui.remoteLiveDraftSeq) {
        if (ui.remoteLiveDraftSeq > 0L) {
            val now = System.currentTimeMillis()
            if (composerValue.composition != null) return@LaunchedEffect
            if ((now - lastLocalTypeAtMs) < 2600L) return@LaunchedEffect
            val remote = ui.remoteLiveDraft ?: ""
            val cStart = ui.remoteLiveDraftCursorStart.coerceIn(0, remote.length)
            val cEnd = ui.remoteLiveDraftCursorEnd.coerceIn(cStart, remote.length)
            val nextRange = TextRange(cStart, cEnd)
            if (composerValue.text != remote || composerValue.selection != nextRange) {
                composerValue = TextFieldValue(text = remote, selection = nextRange)
            }
        }
    }

    LaunchedEffect(ui.snackbarMessage) {
        val msg = ui.snackbarMessage
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearMessage()
        }
    }

    // Native Android Voice Dictation launcher (works on Android 8+)
    val voiceLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { res ->
        if (res.resultCode == Activity.RESULT_OK) {
            val spoken = res.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
            if (!spoken.isNullOrBlank()) {
                val next = if (composerValue.text.isBlank()) spoken else "${composerValue.text} $spoken"
                setComposerPlainText(next)
                viewModel.broadcastLiveDraft(next, next.length, next.length)
            }
        }
    }

    val startVoiceDictation: () -> Unit = {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Nói yêu cầu cho Antigravity…")
        }
        runCatching { voiceLauncher.launch(intent) }
            .onFailure { viewModel.showMessage("Thiết bị không có dịch vụ nhận diện giọng nói") }
        Unit
    }

    // Native Android File / Image attachment picker for "+ -> Files" in Composer
    val attachmentPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.addAttachmentFromUri(context, uri)
        }
    }
    val openAttachmentPicker: () -> Unit = {
        runCatching { attachmentPicker.launch(arrayOf("image/*", "text/*", "application/json", "*/*")) }
            .onFailure { viewModel.showMessage("Không mở được trình chọn tệp") }
        Unit
    }
    val openOfficialBrowser: () -> Unit = {
        runCatching {
            CustomTabsIntent.Builder().setShowTitle(true).build()
                .launchUrl(context, Uri.parse("https://antigravity.google.com"))
        }
        Unit
    }

    val activeProjectName = ui.selectedProjectName ?: ui.projects.firstOrNull()?.name ?: "Demo-Cloud-Workspace"
    val mentionableFiles by produceState<List<String>>(initialValue = emptyList(), key1 = activeProjectName, key2 = ui.projects.size) {
        value = withContext(Dispatchers.IO) { viewModel.listAllRelativeFiles(activeProjectName) }
    }

    val selectDeviceWithBiometricCheck: (String) -> Unit = { targetId ->
        val pc = settings.pairedComputers.find { it.id == targetId }
        if (pc != null && settings.requireBiometricForPc && targetId !in ui.unlockedPcIds) {
            val act = context as? FragmentActivity
            if (act != null) {
                BiometricGate.authenticate(
                    activity = act,
                    title = "Mở khóa ${pc.name}",
                    onSuccess = {
                        viewModel.markPcUnlocked(targetId)
                        viewModel.setSelectedDevice(targetId)
                        viewModel.refreshPcHealth()
                    },
                    onError = { err -> viewModel.showMessage("Đã hủy xác thực: $err") }
                )
            } else {
                viewModel.setSelectedDevice(targetId)
            }
        } else {
            viewModel.setSelectedDevice(targetId)
        }
    }

    AntigravityTheme(mode = themeMode, fontScale = settings.fontScale) {
        Scaffold(
            snackbarHost = { SnackbarHost(snackbarHostState) },
            containerColor = MaterialTheme.colorScheme.background
        ) { innerPadding ->
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                // Adaptive 2-pane Material 3 Split View on Tablets & Unfolded Foldables (>= 600dp)!
                val isWideScreen = maxWidth >= 600.dp

                if (isWideScreen && route !is ActiveRoute.Settings && route !is ActiveRoute.QrScanner && route !is ActiveRoute.GoogleSignIn) {
                    var leftFraction by remember { mutableFloatStateOf(0.40f) }
                    val density = LocalDensity.current
                    val totalWidthPx = with(density) { maxWidth.toPx() }

                    Row(modifier = Modifier.fillMaxSize()) {
                        Box(modifier = Modifier.weight(leftFraction).fillMaxHeight()) {
                            HomeScreen(
                                ui = ui,
                                settings = settings,
                                threads = threads,
                                composerValue = if (route is ActiveRoute.Home) composerValue else TextFieldValue(""),
                                onComposerValueChange = handleLocalComposerChange,
                                modelCatalog = modelCatalog,
                                selectedModel = selectedModel,
                                selectedEffort = selectedEffort,
                                onRefreshModels = { viewModel.refreshModelCatalog(silent = false) },
                                onSelectModelAndEffort = { model, eff ->
                                    selectedModel = model
                                    selectedEffort = eff
                                    viewModel.selectGlobalOrProjectModel(activeProjectName.takeIf { it.isNotBlank() }, model, eff)
                                },
                                permissionPreset = permissionPreset,
                                onSelectPermission = { next ->
                                    permissionPreset = next
                                    viewModel.updateSettings { it.copy(defaultPermission = next.name) }
                                },
                                mentionableFiles = mentionableFiles,
                                onSearchDriveFiles = { q -> viewModel.searchDriveFilesForComposer(q) },
                                onPickAttachment = openAttachmentPicker,
                                onRemoveAttachment = { viewModel.removeAttachment(it) },
                                onRemoveRemoteAttachment = { id, idx -> viewModel.removeRemoteDraftAttachment(id, idx) },
                                onOpenBrowser = openOfficialBrowser,
                                onOpenDevicesSheet = { showDevicesSheet = true },
                                onOpenViewOptions = { showViewOptionsSheet = true },
                                onSyncDrive = { viewModel.syncWithGoogleDrive() },
                                onOpenSettings = { route = ActiveRoute.Settings },
                                onOpenFiles = { route = ActiveRoute.Files(activeProjectName) },
                                onOpenProjectFiles = { proj ->
                                    viewModel.selectAndEnsureProjectSynced(proj)
                                    route = ActiveRoute.Files(proj)
                                },
                                onOpenReviewChanges = { route = ActiveRoute.Diff(activeProjectName) },
                                onOpenTerminal = { route = ActiveRoute.Terminal },
                                onOpenGitHubCi = {
                                    val repo = ui.projects.find { it.name == activeProjectName }?.githubRepo
                                        ?: settings.githubRepo
                                    route = ActiveRoute.GitHubCi(repo)
                                },
                                onOpenQrScanner = { route = ActiveRoute.QrScanner },
                                onSelectProject = { proj ->
                                    if (proj != null) viewModel.selectAndEnsureProjectSynced(proj)
                                    else viewModel.setSelectedProject(null)
                                },
                                onSearchChange = { viewModel.setSearchQuery(it) },
                                onClearNeedsYou = { viewModel.setOnlyNeedsYou(false) },
                                onOpenThread = { id ->
                                    viewModel.setActiveThread(id)
                                    route = ActiveRoute.Thread(id)
                                },
                                onNewConversation = {
                                    viewModel.startNewNativeConversation()
                                    setComposerPlainText("")
                                },
                                onVoiceInput = startVoiceDictation,
                                onSendNewRun = {
                                    val id = viewModel.startNewThreadAndSend(
                                        composerValue.text,
                                        ui.selectedProjectName,
                                        selectedModel,
                                        selectedEffort,
                                        permissionPreset
                                    )
                                    setComposerPlainText("")
                                    route = ActiveRoute.Thread(id)
                                },
                                updateState = updateState,
                                onOpenUpdateDialog = { showUpdateDialog = true },
                                onOpenGoogleSignIn = { route = ActiveRoute.GoogleSignIn },
                                quotaAccounts = quotaAccounts,
                                onOpenQuota = { route = ActiveRoute.Quota },
                                composerStatus = viewModel.resolveComposerStatus(
                                    threads.find { it.id == ui.activeThreadId } ?: threads.find { it.isSidebarActive },
                                    ui,
                                    settings
                                ),
                                onRetryFailedSend = { viewModel.retryLastFailedSend() },
                                showComposer = false
                            )
                        }

                        // Draggable Divider
                        Box(
                            modifier = Modifier
                                .width(6.dp)
                                .fillMaxHeight()
                                .background(MaterialTheme.colorScheme.outline.copy(alpha = 0.7f))
                                .pointerInput(Unit) {
                                    detectHorizontalDragGestures { change, dragAmount ->
                                        change.consume()
                                        val delta = dragAmount / totalWidthPx
                                        leftFraction = (leftFraction + delta).coerceIn(0.28f, 0.58f)
                                    }
                                }
                        )

                        Box(modifier = Modifier.weight(1f - leftFraction).fillMaxHeight()) {
                            val effectiveRightRoute = if (route is ActiveRoute.Home) {
                                val firstId = ui.activeThreadId ?: threads.firstOrNull()?.id
                                if (firstId != null) ActiveRoute.Thread(firstId) else ActiveRoute.Files(activeProjectName)
                            } else route

                            SecondaryPaneContent(
                                route = effectiveRightRoute,
                                showBackButton = effectiveRightRoute !is ActiveRoute.Thread,
                                viewModel = viewModel,
                                ui = ui,
                                settings = settings,
                                threads = threads,
                                activeProjectName = activeProjectName,
                                mentionableFiles = mentionableFiles,
                                composerValue = composerValue,
                                onComposerValueChange = handleLocalComposerChange,
                                onSetComposerSilent = setComposerPlainText,
                                onNavigate = { route = it },
                                onVoiceInput = startVoiceDictation,
                                onPickAttachment = openAttachmentPicker,
                                onOpenBrowser = openOfficialBrowser,
                                onBack = {
                                    val tid = ui.activeThreadId
                                    route = if (tid != null) ActiveRoute.Thread(tid) else ActiveRoute.Home
                                }
                            )
                        }
                    }
                } else {
                    // Single-hand Phone Layout
                    when (val r = route) {
                        is ActiveRoute.Home -> HomeScreen(
                            ui = ui,
                            settings = settings,
                            threads = threads,
                            composerValue = composerValue,
                            onComposerValueChange = handleLocalComposerChange,
                            modelCatalog = modelCatalog,
                            selectedModel = selectedModel,
                            selectedEffort = selectedEffort,
                            onRefreshModels = { viewModel.refreshModelCatalog(silent = false) },
                            onSelectModelAndEffort = { model, eff ->
                                selectedModel = model
                                selectedEffort = eff
                                viewModel.selectGlobalOrProjectModel(activeProjectName.takeIf { it.isNotBlank() }, model, eff)
                            },
                            permissionPreset = permissionPreset,
                            onSelectPermission = { next ->
                                permissionPreset = next
                                viewModel.updateSettings { it.copy(defaultPermission = next.name) }
                            },
                            mentionableFiles = mentionableFiles,
                            onSearchDriveFiles = { q -> viewModel.searchDriveFilesForComposer(q) },
                            onPickAttachment = openAttachmentPicker,
                            onRemoveAttachment = { viewModel.removeAttachment(it) },
                                onRemoveRemoteAttachment = { id, idx -> viewModel.removeRemoteDraftAttachment(id, idx) },
                            onOpenBrowser = openOfficialBrowser,
                            onOpenDevicesSheet = { showDevicesSheet = true },
                            onOpenViewOptions = { showViewOptionsSheet = true },
                            onSyncDrive = { viewModel.syncWithGoogleDrive() },
                            onOpenSettings = { route = ActiveRoute.Settings },
                            onOpenFiles = { route = ActiveRoute.Files(activeProjectName) },
                            onOpenProjectFiles = { proj ->
                                viewModel.selectAndEnsureProjectSynced(proj)
                                route = ActiveRoute.Files(proj)
                            },
                            onOpenReviewChanges = { route = ActiveRoute.Diff(activeProjectName) },
                            onOpenTerminal = { route = ActiveRoute.Terminal },
                            onOpenGitHubCi = {
                                val repo = ui.projects.find { it.name == activeProjectName }?.githubRepo
                                    ?: settings.githubRepo
                                route = ActiveRoute.GitHubCi(repo)
                            },
                            onOpenQrScanner = { route = ActiveRoute.QrScanner },
                            onSelectProject = { proj ->
                                if (proj != null) viewModel.selectAndEnsureProjectSynced(proj)
                                else viewModel.setSelectedProject(null)
                            },
                            onSearchChange = { viewModel.setSearchQuery(it) },
                            onClearNeedsYou = { viewModel.setOnlyNeedsYou(false) },
                            onOpenThread = { id ->
                                viewModel.setActiveThread(id)
                                route = ActiveRoute.Thread(id)
                            },
                            onNewConversation = {
                                viewModel.startNewNativeConversation()
                                setComposerPlainText("")
                            },
                            onVoiceInput = startVoiceDictation,
                            onSendNewRun = {
                                val id = viewModel.startNewThreadAndSend(
                                    composerValue.text,
                                    ui.selectedProjectName,
                                    selectedModel,
                                    selectedEffort,
                                    permissionPreset
                                )
                                setComposerPlainText("")
                                route = ActiveRoute.Thread(id)
                            },
                            updateState = updateState,
                            onOpenUpdateDialog = { showUpdateDialog = true },
                            onOpenGoogleSignIn = { route = ActiveRoute.GoogleSignIn },
                            quotaAccounts = quotaAccounts,
                            onOpenQuota = { route = ActiveRoute.Quota },
                            composerStatus = viewModel.resolveComposerStatus(
                                threads.find { it.id == ui.activeThreadId } ?: threads.find { it.isSidebarActive },
                                ui,
                                settings
                            ),
                            onRetryFailedSend = { viewModel.retryLastFailedSend() }
                        )

                        is ActiveRoute.GoogleSignIn -> GoogleSignInScreen(
                            settings = settings,
                            isSigningIn = ui.isSigningInGoogle,
                            onSignInWithGoogle = {
                                viewModel.signInWithGoogle(context) {
                                    route = ActiveRoute.Home
                                }
                            },
                            onSaveOAuthConfigAndSignIn = { cid, secret, mode ->
                                viewModel.updateSettings {
                                    it.copy(
                                        googleClientId = cid,
                                        googleClientSecret = secret,
                                        oauthRedirectMode = mode
                                    )
                                }
                                viewModel.signInWithGoogle(context) {
                                    route = ActiveRoute.Home
                                }
                            },
                            onOpenCloudConsole = { viewModel.openGoogleCloudConsole(context) },
                            onScanQrFromPc = { route = ActiveRoute.QrScanner },
                            onSyncDriveNow = {
                                viewModel.syncWithGoogleDrive()
                                route = ActiveRoute.Home
                            },
                            onSignOut = { viewModel.signOutGoogleDrive() },
                            onClose = {
                                viewModel.markWelcomeCompleted()
                                route = ActiveRoute.Home
                            }
                        )

                        is ActiveRoute.Settings -> SettingsScreen(
                            settings = settings,
                            updateState = updateState,
                            modelCatalog = modelCatalog,
                            isRefreshingModels = ui.isRefreshingModels,
                            onRefreshModels = { viewModel.refreshModelCatalog(silent = false) },
                            storageStats = ui.storageStats,
                            isCleaningCache = ui.isCleaningCache,
                            onClearLocalCache = { viewModel.clearLocalCacheNow() },
                            onUpdateCacheBudget = { mb -> viewModel.updateCacheBudget(mb) },
                            onUpdateSettings = { viewModel.updateSettings(it) },
                            onSignInDrive = { viewModel.signInWithGoogle(context) },
                            onOpenGoogleAccountScreen = { route = ActiveRoute.GoogleSignIn },
                            onSignOutDrive = { viewModel.signOutGoogleDrive() },
                            onSyncDriveNow = { viewModel.syncWithGoogleDrive() },
                            onOpenQrScanner = { route = ActiveRoute.QrScanner },
                            onAddManualPc = { n, l, ts, p, t -> viewModel.addManualComputer(n, l, ts, p, t) },
                            onRemovePc = { viewModel.removeComputer(it) },
                            onOpenOfficialWeb = {
                                CustomTabsIntent.Builder().setShowTitle(true).build()
                                    .launchUrl(context, Uri.parse("https://antigravity.google.com"))
                            },
                            onCheckUpdates = { viewModel.checkForUpdates(silent = false) },
                            onOpenUpdateDialog = { showUpdateDialog = true },
                            isSendingLogsTelegram = ui.isSendingLogsTelegram,
                            lastTelegramLogStatus = ui.lastTelegramLogStatus,
                            onSendBundledErrorsTelegram = { errorsOnly -> viewModel.sendBundledErrorsToTelegram(errorsOnly) },
                            onClearAppLogs = { viewModel.clearAppLogs() },
                            onCopiedLogs = { msg -> viewModel.showMessage(msg) },
                            onBack = { route = ActiveRoute.Home }
                        )

                        is ActiveRoute.QrScanner -> QrScannerScreen(
                            onQrDetected = { raw ->
                                viewModel.handleQrOrDeepLink(raw, context)
                                route = ActiveRoute.Home
                            },
                            onBack = { route = ActiveRoute.Home }
                        )

                        else -> SecondaryPaneContent(
                            route = r,
                            showBackButton = true,
                            viewModel = viewModel,
                            ui = ui,
                            settings = settings,
                            threads = threads,
                            activeProjectName = activeProjectName,
                            mentionableFiles = mentionableFiles,
                            composerValue = composerValue,
                            onComposerValueChange = handleLocalComposerChange,
                            onSetComposerSilent = setComposerPlainText,
                            onNavigate = { route = it },
                            onVoiceInput = startVoiceDictation,
                            onPickAttachment = openAttachmentPicker,
                            onOpenBrowser = openOfficialBrowser,
                            onBack = { route = ActiveRoute.Home }
                        )
                    }
                }
            }

            if (showDevicesSheet) {
                DevicesBottomSheet(
                    selectedDeviceId = ui.selectedDeviceId,
                    isDriveSignedIn = settings.isDriveSignedIn(),
                    driveEmail = settings.driveAccountEmail,
                    pairedComputers = settings.pairedComputers,
                    onSelectDevice = selectDeviceWithBiometricCheck,
                    onConnectComputer = { route = ActiveRoute.QrScanner },
                    onRefreshDevices = { viewModel.refreshPcHealth() },
                    onDismiss = { showDevicesSheet = false }
                )
            }

            if (showViewOptionsSheet) {
                ViewOptionsBottomSheet(
                    groupBy = ui.groupBy,
                    onlyNeedsYou = ui.onlyNeedsYou,
                    showArchived = ui.showArchived,
                    needsYouCount = threads.count { !it.archived && it.status == "NEEDS_YOU" },
                    onChangeGroupBy = { viewModel.setGroupBy(it) },
                    onToggleNeedsYou = { viewModel.setOnlyNeedsYou(it) },
                    onToggleArchived = { viewModel.setShowArchived(it) },
                    onDismiss = { showViewOptionsSheet = false }
                )
            }

            if (showUpdateDialog && updateState.latestRelease != null) {
                UpdateDialog(
                    state = updateState,
                    onDownloadAndInstall = { viewModel.downloadAndInstallUpdate(context) },
                    onInstallDownloaded = { viewModel.triggerInstallDownloadedApk(context) },
                    onCancelDownload = { viewModel.cancelUpdateDownload() },
                    onDismiss = { showUpdateDialog = false }
                )
            }
        }
    }
}

@Composable
private fun SecondaryPaneContent(
    route: ActiveRoute,
    showBackButton: Boolean,
    viewModel: AppViewModel,
    ui: UiState,
    settings: com.antigravity.control.data.model.AppSettings,
    threads: List<com.antigravity.control.data.model.ConversationThread>,
    activeProjectName: String,
    mentionableFiles: List<String>,
    composerValue: TextFieldValue,
    onComposerValueChange: (TextFieldValue) -> Unit,
    onSetComposerSilent: (String) -> Unit = {},
    onNavigate: (ActiveRoute) -> Unit,
    onVoiceInput: () -> Unit,
    onPickAttachment: () -> Unit = {},
    onOpenBrowser: () -> Unit = {},
    onBack: () -> Unit
) {
    when (route) {
        is ActiveRoute.Thread -> {
            val thread = threads.find { it.id == route.threadId }
            if (thread == null) {
                onBack()
            } else {
                val modelCatalog by viewModel.modelCatalog.collectAsState()
                val quotaAccounts by viewModel.quotaAccounts.collectAsState()
                val ctx = LocalContext.current
                val threadMentionFiles by produceState<List<String>>(
                    initialValue = mentionableFiles,
                    key1 = thread.projectName,
                    key2 = mentionableFiles
                ) {
                    value = if (!thread.projectName.isNullOrBlank()) {
                        withContext(Dispatchers.IO) { viewModel.listAllRelativeFiles(thread.projectName) }
                    } else mentionableFiles
                }
                ThreadScreen(
                    thread = thread,
                    projects = ui.projects,
                    modelCatalog = modelCatalog,
                    isRefreshingModels = ui.isRefreshingModels,
                    onRefreshModels = { viewModel.refreshModelCatalog(silent = false) },
                    mentionableFiles = threadMentionFiles,
                    threadsForMention = threads,
                    driveSearchResults = ui.driveSearchResults,
                    isSearchingDriveFiles = ui.isSearchingDriveFiles,
                    onSearchDriveFiles = { q -> viewModel.searchDriveFilesForComposer(q) },
                    remoteDraftChips = ui.remoteLiveDraftChips,
                    resolvedDriveLabels = ui.resolvedDriveLabels,
                    attachments = ui.pendingAttachments,
                    remoteDraftAttachments = ui.remoteDraftAttachments,
                    onPickAttachment = onPickAttachment,
                    onRemoveAttachment = { viewModel.removeAttachment(it) },
                                onRemoveRemoteAttachment = { id, idx -> viewModel.removeRemoteDraftAttachment(id, idx) },
                    onOpenBrowser = onOpenBrowser,
                    onViewUsage = { onNavigate(ActiveRoute.Quota) },
                    quotaAccounts = quotaAccounts,
                    composerValue = composerValue,
                    onComposerValueChange = onComposerValueChange,
                    onBack = onBack,
                    onOpenFiles = { proj -> onNavigate(ActiveRoute.Files(proj)) },
                    onOpenDiff = { proj -> onNavigate(ActiveRoute.Diff(proj)) },
                    onOpenArtifactPreview = { proj, path ->
                        onNavigate(ActiveRoute.Preview(path.substringAfterLast('/'), proj, path))
                    },
                    onSyncProject = { proj -> viewModel.pushProjectToDrive(proj) },
                    onTogglePin = { viewModel.togglePinThread(thread.id) },
                    onToggleArchive = { viewModel.toggleArchiveThread(thread.id) },
                    onDelete = {
                        viewModel.deleteThread(thread.id)
                        onBack()
                    },
                    onResolveApproval = { dec -> viewModel.resolveApproval(thread.id, dec) },
                    onUndoToMessage = { msgId ->
                        val restored = viewModel.undoThreadToMessage(thread.id, msgId)
                        if (restored != null) {
                            onComposerValueChange(TextFieldValue(text = restored, selection = TextRange(restored.length)))
                        }
                    },
                    onRegenerateMessage = { msgId ->
                        viewModel.regenerateAssistantMessage(thread.id, msgId)
                    },
                    onCopiedMessage = { msg -> viewModel.showMessage(msg) },
                    onVoiceInput = onVoiceInput,
                    onSend = {
                        val txt = composerValue.text
                        onComposerValueChange(TextFieldValue(""))
                        viewModel.sendMessageInThread(thread.id, txt)
                    },
                    onStop = { viewModel.stopThread(thread.id) },
                    onUpdateThreadScope = { proj, model, eff, preset ->
                        viewModel.updateThreadScope(thread.id, proj, model, eff, preset)
                    },
                    queuedMessages = ui.queuedMessages,
                    onQueuedMessageAction = { action, index, item ->
                        viewModel.handleQueuedMessageAction(action, index, item) { restored ->
                            onSetComposerSilent(restored)
                        }
                    },
                    liveTimerState = ui.liveTimerState,
                    serverClockOffsetMs = ui.serverClockOffsetMs,
                    pendingReviewChanges = ui.pendingReviewChanges,
                    localProjectDiffs = if (!thread.projectName.isNullOrBlank()) ui.currentDiffs else emptyList(),
                    onAcceptAllChanges = {
                        viewModel.sendReviewChangesAction("accept_all", ui.pendingReviewChanges.projectName ?: thread.projectName, clearLocalImmediately = false)
                    },
                    onRejectAllChanges = {
                        viewModel.sendReviewChangesAction("reject_all", ui.pendingReviewChanges.projectName ?: thread.projectName, clearLocalImmediately = false)
                    },
                    onReviewDockDismissed = {
                        viewModel.finalizeClearReviewDock()
                    },
                    getCachedBitmap = { att -> viewModel.getCachedAttachmentBitmap(att) },
                    onLoadAttachmentBitmap = { att -> viewModel.loadAttachmentBitmap(att) },
                    onOpenAttachmentExternal = { att -> viewModel.openAttachmentExternally(ctx, att) },
                    composerStatus = viewModel.resolveComposerStatus(thread, ui, settings),
                    onRetryFailedSend = { viewModel.retryLastFailedSend() },
                    showBackButton = showBackButton
                )
            }
        }

        is ActiveRoute.Files -> FilesEditorScreen(
            projects = ui.projects,
            selectedProject = route.projectName,
            initialFilePath = route.initialFile,
            listNodes = { p, dir -> viewModel.listProjectFiles(p, dir) },
            onEnsureProjectIndex = { p -> viewModel.ensureProjectIndexLoaded(p) },
            onLoadFileOnDemand = { p, path -> viewModel.loadProjectFileOnDemand(p, path) },
            onSelectProject = { proj ->
                viewModel.setSelectedProject(proj)
                onNavigate(ActiveRoute.Files(proj))
            },
            onCreateProject = { name ->
                viewModel.createProjectLocally(name)
                onNavigate(ActiveRoute.Files(name))
            },
            onSaveFile = { p, path, content, push -> viewModel.saveProjectFile(p, path, content, push) },
            onPushProject = { p -> viewModel.pushProjectToDrive(p) },
            onOpenPreview = { p, path -> onNavigate(ActiveRoute.Preview(path.substringAfterLast('/'), p, path)) },
            onBack = onBack,
            showBackButton = showBackButton
        )

        is ActiveRoute.Diff -> {
            val projInfo = ui.projects.find { it.name == route.projectName }
            val defaultRepo = projInfo?.githubRepo?.takeIf { it.isNotBlank() } ?: settings.githubRepo
            val defaultBranch = projInfo?.gitBranch?.takeIf { it.isNotBlank() } ?: "main"
            ReviewChangesScreen(
                projectName = route.projectName,
                diffs = ui.currentDiffs,
                conflicts = ui.currentConflicts,
                defaultGithubRepo = defaultRepo,
                defaultGitBranch = defaultBranch,
                isPushingGitHub = ui.isPushingGitHub,
                isResolvingConflict = ui.isResolvingConflict,
                onRefresh = { viewModel.loadProjectDiffs(route.projectName) },
                onViewFile = { path -> onNavigate(ActiveRoute.Files(route.projectName, path)) },
                onRevertFile = { path -> viewModel.revertProjectFile(route.projectName, path) },
                onPushAllToDrive = { viewModel.pushProjectToDrive(route.projectName) },
                onCommitAndPushGitHub = { repo, branch, msg ->
                    viewModel.commitAndPushProjectToGitHub(route.projectName, repo, branch, msg)
                },
                onOpenGitHubCi = { repo -> onNavigate(ActiveRoute.GitHubCi(repo.ifBlank { settings.githubRepo })) },
                onResolveConflict = { conflict, strategy ->
                    viewModel.resolveProjectConflict(route.projectName, conflict, strategy)
                },
                onBack = onBack,
                showBackButton = showBackButton
            )
        }

        is ActiveRoute.GitHubCi -> {
            val ctx = LocalContext.current
            GitHubCiScreen(
                initialRepo = route.repo.ifBlank { settings.githubRepo },
                runs = ui.githubRuns,
                releases = ui.githubReleases,
                isLoading = ui.isLoadingGitHubCi,
                onRefresh = { repo -> viewModel.refreshGitHubCi(repo) },
                onOpenUrl = { url ->
                    if (url.startsWith("http")) {
                        CustomTabsIntent.Builder().setShowTitle(true).build().launchUrl(ctx, Uri.parse(url))
                    }
                },
                onBack = onBack,
                showBackButton = showBackButton
            )
        }

        is ActiveRoute.Preview -> PreviewScreen(
            title = route.title,
            htmlContent = viewModel.readProjectFile(route.projectName, route.filePath),
            onBack = onBack,
            showBackButton = showBackButton
        )

        is ActiveRoute.Terminal -> BridgeTerminalScreen(
            onlinePc = settings.pairedComputers.find { it.id == ui.selectedDeviceId && it.isOnline }
                ?: settings.pairedComputers.firstOrNull { it.isOnline },
            driveSignedIn = settings.isDriveSignedIn(),
            selectedProject = ui.selectedProjectName,
            output = ui.terminalOutput,
            isRunning = ui.terminalRunning,
            onRunCommand = { pc, proj, cmd -> viewModel.runBridgeTerminalCommand(pc, proj, cmd) },
            onRunCloudCommand = { proj, cmd, type -> viewModel.runCloudDriveCommand(proj, cmd, type) },
            onStop = { viewModel.stopBridgeTerminal() },
            onBack = onBack
        )

        is ActiveRoute.Quota -> {
            val quotaAccounts by viewModel.quotaAccounts.collectAsState()
            QuotaScreen(
                accounts = quotaAccounts,
                settings = settings,
                isRefreshing = ui.isRefreshingQuota,
                switchingEmail = ui.switchingQuotaEmail,
                remoteSwitchSession = ui.remoteSwitchSession,
                isScanningLaptops = ui.isScanningLaptops,
                discoveredHosts = ui.discoveredQuotaHosts,
                onRefreshAll = { viewModel.refreshQuotaAll(silent = false, forcePcRefresh = true) },
                onSwitchAccount = { email -> viewModel.switchQuotaAccount(email) },
                onOpenRemoteAuthUrl = { url -> viewModel.openExternalAuthUrl(url) },
                onSubmitRemoteAuthCode = { code -> viewModel.submitRemoteQuotaCode(code) },
                onCancelRemoteSwitch = { viewModel.cancelRemoteQuotaSwitch() },
                onChangeRefreshInterval = { sec -> viewModel.updateQuotaRefreshInterval(sec) },
                onScanLaptops = { viewModel.scanLaptopsForQuota() },
                onSyncFromHost = { host, port -> viewModel.syncQuotaFromHost(host, port) },
                onSyncFromDrive = { viewModel.syncQuotaFromDrive() },
                onWebQuotaCaptured = { raw -> viewModel.ingestWebQuotaJson(raw) },
                onRemoveAccount = { id -> viewModel.removeQuotaAccount(id) },
                onTogglePinNotification = { v -> viewModel.togglePinQuotaNotification(v) },
                onToggleShowClaude = { v -> viewModel.toggleShowClaudeQuota(v) },
                onBack = onBack,
                showBackButton = showBackButton
            )
        }

        else -> onBack()
    }
}
