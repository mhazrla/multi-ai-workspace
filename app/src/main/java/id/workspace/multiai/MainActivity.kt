package id.workspace.multiai

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import id.workspace.multiai.ui.components.SlotraLogo
import id.workspace.multiai.core.AiProvider
import id.workspace.multiai.core.AppSettings
import id.workspace.multiai.core.AppUpdater
import id.workspace.multiai.core.BroadcastTemplate
import id.workspace.multiai.core.DownloadEntry
import id.workspace.multiai.core.IpCheckResult
import id.workspace.multiai.core.LayoutMode
import id.workspace.multiai.core.NetworkUtils
import id.workspace.multiai.core.PoolLease
import id.workspace.multiai.core.PoolManager
import id.workspace.multiai.core.SecureVault
import id.workspace.multiai.core.SlotProfileCache
import id.workspace.multiai.core.SlotUsageEstimate
import id.workspace.multiai.core.Strings
import id.workspace.multiai.core.TalkClient
import id.workspace.multiai.core.TalkServerConfig
import id.workspace.multiai.core.UpdateManifest
import id.workspace.multiai.core.WebViewCompatCheck
import id.workspace.multiai.core.WorkspaceStore
import id.workspace.multiai.service.KeepAliveService
import id.workspace.multiai.service.SlotraFcmService
import id.workspace.multiai.service.TalkSyncWorker
import id.workspace.multiai.ui.components.AppIcons
import id.workspace.multiai.ui.screens.AccountsScreen
import id.workspace.multiai.ui.screens.ApiKeyVaultScreen
import id.workspace.multiai.ui.screens.BroadcastQueueState
import id.workspace.multiai.ui.screens.BroadcastScreen
import id.workspace.multiai.ui.screens.MonitorScreen
import id.workspace.multiai.ui.screens.OnboardingScreen
import id.workspace.multiai.ui.screens.SessionsScreen
import id.workspace.multiai.ui.screens.SettingsScreen
import id.workspace.multiai.ui.screens.TalkScreen
import id.workspace.multiai.ui.theme.LocalWorkspacePalette
import id.workspace.multiai.ui.theme.WorkspaceTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

private enum class SubScreen { NONE, BROADCAST, API_VAULT }

private data class RuntimeSnapshot(
    val leases: List<PoolLease>,
    val downloads: List<DownloadEntry>,
    val usages: Map<String, SlotUsageEstimate>,
    val profiles: Map<String, SlotProfileCache>
)

class MainActivity : ComponentActivity() {

    private var shouldStartKeepAliveOnGrant = false

    private val notifPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted && shouldStartKeepAliveOnGrant) {
            KeepAliveService.start(this)
        }
        shouldStartKeepAliveOnGrant = false
    }

    private fun requestNotificationPermissionIfNeeded(startKeepAliveOnGrant: Boolean = false) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.POST_NOTIFICATIONS
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                shouldStartKeepAliveOnGrant = startKeepAliveOnGrant
                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val webViewStatus = WebViewCompatCheck.inspect(this)

        setContent {
            val settings by WorkspaceStore.settingsFlow(this)
                .collectAsState(initial = AppSettings())
            val slots by WorkspaceStore.slotsFlow(this)
                .collectAsState(initial = emptyList())
            val apiKeys by WorkspaceStore.apiKeysFlow(this)
                .collectAsState(initial = emptyList())
            val templates by WorkspaceStore.templatesFlow(this)
                .collectAsState(initial = emptyList())

            var liveLeases by remember { mutableStateOf<List<PoolLease>>(emptyList()) }
            var downloads by remember { mutableStateOf<List<DownloadEntry>>(emptyList()) }
            var usages by remember { mutableStateOf<Map<String, SlotUsageEstimate>>(emptyMap()) }
            var profiles by remember { mutableStateOf<Map<String, SlotProfileCache>>(emptyMap()) }
            var currentTab by remember { mutableIntStateOf(0) }
            var subScreen by remember { mutableStateOf(SubScreen.NONE) }
            var inTalkChatRoom by remember { mutableStateOf(false) }
            var showSplash by remember { mutableStateOf(true) }

            LaunchedEffect(Unit) {
                delay(1100L)
                showSplash = false
            }

            var ipCheckResult by remember { mutableStateOf<IpCheckResult?>(null) }
            var isCheckingIp by remember { mutableStateOf(false) }
            var isCheckingUpdate by remember { mutableStateOf(false) }
            var updateProgress by remember { mutableStateOf<Float?>(null) }
            var availableUpdate by remember { mutableStateOf<UpdateManifest?>(null) }
            var broadcastQueue by remember { mutableStateOf<BroadcastQueueState?>(null) }

            val snackbarHostState = remember { SnackbarHostState() }
            val scope = rememberCoroutineScope()

            LaunchedEffect(Unit) {
                while (true) {
                    val snap = withContext(Dispatchers.IO) {
                        RuntimeSnapshot(
                            leases = WorkspaceStore.readAllPoolLeases(this@MainActivity),
                            downloads = WorkspaceStore.readDownloads(this@MainActivity),
                            usages = WorkspaceStore.readAllSlotUsages(this@MainActivity),
                            profiles = WorkspaceStore.readAllSlotProfiles(this@MainActivity)
                        )
                    }
                    liveLeases = snap.leases
                    downloads = snap.downloads
                    usages = snap.usages
                    profiles = snap.profiles

                    // Advance Assisted Broadcast queue when current slot returns a step result
                    val q = broadcastQueue
                    if (q != null && q.running) {
                        val step = WorkspaceStore.consumeBroadcastStepResult(this@MainActivity, q.jobId)
                        if (step != null) {
                            val updatedResults = q.results + (step.slotId to step.status)
                            if (step.status == "CANCEL") {
                                broadcastQueue = q.copy(results = updatedResults, running = false)
                            } else {
                                val nextIdx = q.currentIndex + 1
                                if (nextIdx < q.queueSlotIds.size) {
                                    val nextSlotId = q.queueSlotIds[nextIdx]
                                    val nextSlot = slots.firstOrNull { it.slotId == nextSlotId }
                                    broadcastQueue = q.copy(
                                        currentIndex = nextIdx,
                                        results = updatedResults
                                    )
                                    if (nextSlot != null) {
                                        PoolManager.openSlot(
                                            this@MainActivity,
                                            nextSlot,
                                            settings,
                                            broadcastJobId = q.jobId,
                                            broadcastPrompt = q.prompt
                                        )
                                    }
                                } else {
                                    broadcastQueue = q.copy(results = updatedResults, running = false)
                                }
                            }
                        }
                    }
                    delay(if (broadcastQueue?.running == true) 1000L else 2500L)
                }
            }

            LaunchedEffect(settings.talkConfig.workerUrl) {
                if (settings.talkConfig.workerUrl.isNotBlank()) {
                    requestNotificationPermissionIfNeeded(startKeepAliveOnGrant = false)
                    SlotraFcmService.syncTokenIfConfigured(this@MainActivity)
                }
            }

            LaunchedEffect(settings.keepAliveEnabled) {
                if (settings.keepAliveEnabled) {
                    KeepAliveService.start(this@MainActivity)
                } else {
                    KeepAliveService.stop(this@MainActivity)
                }
            }

            BackHandler(enabled = subScreen != SubScreen.NONE) {
                subScreen = SubScreen.NONE
            }

            WorkspaceTheme(themeId = settings.themeId) {
                val lang = settings.language
                val palette = LocalWorkspacePalette.current

                Box(modifier = Modifier.fillMaxSize()) {
                if (!settings.onboardingCompleted) {
                    Surface(
                        color = MaterialTheme.colorScheme.background,
                        modifier = Modifier.fillMaxSize()
                    ) {
                        OnboardingScreen(
                            settings = settings,
                            onSelectLanguage = { newLang ->
                                scope.launch {
                                    WorkspaceStore.updateSettings(this@MainActivity) {
                                        it.copy(language = newLang)
                                    }
                                }
                            },
                            onSelectTheme = { newTheme ->
                                scope.launch {
                                    WorkspaceStore.updateSettings(this@MainActivity) {
                                        it.copy(themeId = newTheme)
                                    }
                                }
                            },
                            onAddFirstAccount = {
                                scope.launch {
                                    WorkspaceStore.updateSettings(this@MainActivity) {
                                        it.copy(onboardingCompleted = true)
                                    }
                                    val created = WorkspaceStore.addNextSlot(
                                        this@MainActivity,
                                        AiProvider.MUSE
                                    )
                                    if (created != null) {
                                        PoolManager.openSlot(this@MainActivity, created, settings)
                                    }
                                }
                            },
                            onSkip = {
                                scope.launch {
                                    WorkspaceStore.updateSettings(this@MainActivity) {
                                        it.copy(onboardingCompleted = true)
                                    }
                                }
                            }
                        )
                    }
                } else if (subScreen == SubScreen.BROADCAST) {
                    Scaffold(snackbarHost = { SnackbarHost(snackbarHostState) }) { pad ->
                        Column(modifier = Modifier.fillMaxSize().padding(pad)) {
                            BroadcastScreen(
                                lang = lang,
                                slots = slots,
                                templates = templates,
                                queueState = broadcastQueue,
                                onBack = { subScreen = SubScreen.NONE },
                                onAddTemplate = { title, body ->
                                    scope.launch {
                                        val next = templates + BroadcastTemplate(
                                            id = UUID.randomUUID().toString(),
                                            title = title,
                                            body = body
                                        )
                                        WorkspaceStore.saveTemplates(this@MainActivity, next)
                                    }
                                },
                                onStartBroadcast = { prompt, chosen ->
                                    if (chosen.isNotEmpty()) {
                                        val jobId = UUID.randomUUID().toString()
                                        broadcastQueue = BroadcastQueueState(
                                            jobId = jobId,
                                            prompt = prompt,
                                            queueSlotIds = chosen.map { it.slotId },
                                            currentIndex = 0,
                                            results = emptyMap(),
                                            running = true
                                        )
                                        PoolManager.openSlot(
                                            this@MainActivity,
                                            chosen.first(),
                                            settings,
                                            broadcastJobId = jobId,
                                            broadcastPrompt = prompt
                                        )
                                    }
                                },
                                onCancelBroadcast = {
                                    broadcastQueue = broadcastQueue?.copy(running = false)
                                },
                                onRetryFailed = {
                                    val q = broadcastQueue ?: return@BroadcastScreen
                                    val failedIds = q.results.filterValues { it == "FAIL" }.keys.toList()
                                    val firstSlot = failedIds.firstOrNull()?.let { fid ->
                                        slots.firstOrNull { it.slotId == fid }
                                    }
                                    if (firstSlot != null) {
                                        val jobId = UUID.randomUUID().toString()
                                        broadcastQueue = BroadcastQueueState(
                                            jobId = jobId,
                                            prompt = q.prompt,
                                            queueSlotIds = failedIds,
                                            currentIndex = 0,
                                            results = emptyMap(),
                                            running = true
                                        )
                                        PoolManager.openSlot(
                                            this@MainActivity,
                                            firstSlot,
                                            settings,
                                            broadcastJobId = jobId,
                                            broadcastPrompt = q.prompt
                                        )
                                    }
                                }
                            )
                        }
                    }
                } else if (subScreen == SubScreen.API_VAULT) {
                    Scaffold(snackbarHost = { SnackbarHost(snackbarHostState) }) { pad ->
                        Column(modifier = Modifier.fillMaxSize().padding(pad)) {
                            ApiKeyVaultScreen(
                                lang = lang,
                                keys = apiKeys,
                                onBack = { subScreen = SubScreen.NONE },
                                onSaveKey = { item ->
                                    scope.launch {
                                        WorkspaceStore.saveApiKeys(this@MainActivity, apiKeys + item)
                                    }
                                },
                                onDeleteKey = { id ->
                                    scope.launch {
                                        WorkspaceStore.saveApiKeys(
                                            this@MainActivity,
                                            apiKeys.filterNot { it.id == id }
                                        )
                                    }
                                },
                                onCopied = { msg ->
                                    scope.launch { snackbarHostState.showSnackbar(msg) }
                                }
                            )
                        }
                    }
                } else {
                    Scaffold(
                        snackbarHost = { SnackbarHost(snackbarHostState) },
                        bottomBar = {
                            if (!inTalkChatRoom) {
                            Column {
                                androidx.compose.material3.HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                                NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                                NavigationBarItem(
                                    selected = currentTab == 0,
                                    onClick = { currentTab = 0 },
                                    icon = { Icon(AppIcons.Account, contentDescription = null) },
                                    label = { Text(Strings.tabAccounts(lang)) }
                                )
                                NavigationBarItem(
                                    selected = currentTab == 1,
                                    onClick = { currentTab = 1 },
                                    icon = { Icon(AppIcons.Chat, contentDescription = null) },
                                    label = { Text(Strings.tabTalk(lang)) }
                                )
                                NavigationBarItem(
                                    selected = currentTab == 2,
                                    onClick = { currentTab = 2 },
                                    icon = { Icon(AppIcons.Monitor, contentDescription = null) },
                                    label = { Text(Strings.tabMonitor(lang)) }
                                )
                                NavigationBarItem(
                                    selected = currentTab == 3,
                                    onClick = { currentTab = 3 },
                                    icon = { Icon(AppIcons.Session, contentDescription = null) },
                                    label = { Text(Strings.tabSessions(lang)) }
                                )
                                NavigationBarItem(
                                    selected = currentTab == 4,
                                    onClick = { currentTab = 4 },
                                    icon = { Icon(AppIcons.Settings, contentDescription = null) },
                                    label = { Text(Strings.tabSettings(lang)) }
                                )
                            }
                            }
                            }
                        }
                    ) { innerPadding ->
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(innerPadding)
                        ) {
                            if (!webViewStatus.isHealthy) {
                                Surface(
                                    color = palette.statusProcess.copy(alpha = 0.16f),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = Strings.webViewUpdateHint(lang),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = palette.statusProcess,
                                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                                    )
                                }
                            }

                            when (currentTab) {
                                0 -> AccountsScreen(
                                    settings = settings,
                                    slots = slots,
                                    profiles = profiles,
                                    liveLeases = liveLeases,
                                    onSelectProvider = { p ->
                                        scope.launch {
                                            WorkspaceStore.updateSettings(this@MainActivity) {
                                                it.copy(selectedProviderId = p.id)
                                            }
                                        }
                                    },
                                    onToggleLayout = {
                                        scope.launch {
                                            WorkspaceStore.updateSettings(this@MainActivity) {
                                                val next = if (it.layoutMode == LayoutMode.GRID) LayoutMode.LIST else LayoutMode.GRID
                                                it.copy(layoutMode = next)
                                            }
                                        }
                                    },
                                    onOpenBroadcast = { subScreen = SubScreen.BROADCAST },
                                    onAddSlot = { p ->
                                        scope.launch {
                                            val added = WorkspaceStore.addNextSlot(this@MainActivity, p)
                                            if (added != null) {
                                                PoolManager.openSlot(this@MainActivity, added, settings)
                                            } else {
                                                snackbarHostState.showSnackbar(
                                                    Strings.tr(lang, "Maksimal 10 slot per AI", "Maximum 10 slots per AI")
                                                )
                                            }
                                        }
                                    },
                                    onOpenSlot = { slot ->
                                        val prof = profiles[slot.slotId]
                                        val effName = if (slot.customRenamed) slot.name else (prof?.detectedName?.ifBlank { slot.name } ?: slot.name)
                                        PoolManager.openSlot(this@MainActivity, slot.copy(name = effName), settings)
                                    },
                                    onRenameSlot = { slot, newName ->
                                        scope.launch {
                                            WorkspaceStore.updateSlot(this@MainActivity, slot.slotId) {
                                                it.copy(name = newName, customRenamed = true)
                                            }
                                        }
                                    },
                                    onUpdateSlotTag = { slot, newTag ->
                                        scope.launch {
                                            WorkspaceStore.updateSlot(this@MainActivity, slot.slotId) {
                                                it.copy(tag = newTag)
                                            }
                                        }
                                    },
                                    onCycleAvatarColor = { slot ->
                                        scope.launch {
                                            WorkspaceStore.updateSlot(this@MainActivity, slot.slotId) {
                                                it.copy(avatarColorIndex = (it.avatarColorIndex + 1) % 6)
                                            }
                                        }
                                    },
                                    onToggleDesktopMode = { slot ->
                                        scope.launch {
                                            WorkspaceStore.updateSlot(this@MainActivity, slot.slotId) {
                                                it.copy(desktopMode = !it.desktopMode)
                                            }
                                        }
                                    },
                                    onUpdateSlotProxy = { slot, mode, cfg ->
                                        scope.launch {
                                            WorkspaceStore.updateSlot(this@MainActivity, slot.slotId) {
                                                it.copy(proxyMode = mode, customProxy = cfg)
                                            }
                                            liveLeases.firstOrNull { it.slotId == slot.slotId }?.let {
                                                PoolManager.closePoolProcess(this@MainActivity, it.poolIndex)
                                            }
                                            snackbarHostState.showSnackbar(
                                                Strings.tr(lang, "Proxy slot disimpan.", "Slot proxy saved.")
                                            )
                                        }
                                    },
                                    onFreeRamSlot = { poolIdx ->
                                        PoolManager.closePoolProcess(this@MainActivity, poolIdx)
                                    },
                                    onResetSlot = { slot ->
                                        liveLeases.firstOrNull { it.slotId == slot.slotId }?.let {
                                            PoolManager.closePoolProcess(this@MainActivity, it.poolIndex)
                                        }
                                        WorkspaceStore.clearSlotProfile(this@MainActivity, slot.slotId)
                                        PoolManager.openSlot(this@MainActivity, slot, settings, resetData = true)
                                    },
                                    onRemoveSlot = { slot ->
                                        liveLeases.firstOrNull { it.slotId == slot.slotId }?.let {
                                            PoolManager.closePoolProcess(this@MainActivity, it.poolIndex)
                                        }
                                        WorkspaceStore.clearSlotProfile(this@MainActivity, slot.slotId)
                                        scope.launch {
                                            WorkspaceStore.removeSlot(this@MainActivity, slot.slotId)
                                        }
                                    }
                                )

                                1 -> TalkScreen(
                                    settings = settings,
                                    slots = slots,
                                    profiles = profiles,
                                    onOpenSettings = { currentTab = 4 },
                                    onInChatRoomChanged = { inRoom -> inTalkChatRoom = inRoom }
                                )

                                2 -> MonitorScreen(
                                    lang = lang,
                                    slots = slots,
                                    profiles = profiles,
                                    liveLeases = liveLeases,
                                    usages = usages,
                                    downloads = downloads,
                                    onClearDownloads = {
                                        WorkspaceStore.clearDownloads(this@MainActivity)
                                        downloads = emptyList()
                                    }
                                )

                                3 -> SessionsScreen(
                                    lang = lang,
                                    liveLeases = liveLeases,
                                    profiles = profiles,
                                    onFreePool = { poolIdx ->
                                        PoolManager.closePoolProcess(this@MainActivity, poolIdx)
                                    },
                                    onCloseAll = {
                                        PoolManager.closeAllPoolProcesses(this@MainActivity)
                                    }
                                )

                                4 -> SettingsScreen(
                                    settings = settings,
                                    webViewStatus = webViewStatus,
                                    ipCheckResult = ipCheckResult,
                                    isCheckingIp = isCheckingIp,
                                    isCheckingUpdate = isCheckingUpdate,
                                    updateProgress = updateProgress,
                                    availableUpdate = availableUpdate,
                                    onSelectTheme = { t ->
                                        scope.launch {
                                            WorkspaceStore.updateSettings(this@MainActivity) {
                                                it.copy(themeId = t)
                                            }
                                        }
                                    },
                                    onSelectLanguage = { l ->
                                        scope.launch {
                                            WorkspaceStore.updateSettings(this@MainActivity) {
                                                it.copy(language = l)
                                            }
                                        }
                                    },
                                    onSelectLayout = { m ->
                                        scope.launch {
                                            WorkspaceStore.updateSettings(this@MainActivity) {
                                                it.copy(layoutMode = m)
                                            }
                                        }
                                    },
                                    onUpdateGlobalProxy = { cfg ->
                                        scope.launch {
                                            WorkspaceStore.updateSettings(this@MainActivity) {
                                                it.copy(globalProxy = cfg)
                                            }
                                            PoolManager.closeAllPoolProcesses(this@MainActivity)
                                            snackbarHostState.showSnackbar(
                                                Strings.tr(lang, "Proxy global disimpan.", "Global proxy saved.")
                                            )
                                        }
                                    },
                                    onUpdateIpCheckUrl = { url ->
                                        scope.launch {
                                            WorkspaceStore.updateSettings(this@MainActivity) {
                                                it.copy(ipCheckUrl = url)
                                            }
                                        }
                                    },
                                    onRunIpCheck = {
                                        scope.launch {
                                            isCheckingIp = true
                                            val active = settings.globalProxy.takeIf { it.isValid }
                                            val pass = active?.encryptedPassword?.takeIf { it.isNotBlank() }
                                                ?.let { SecureVault.decrypt(it) }.orEmpty()
                                            ipCheckResult = NetworkUtils.checkExitIp(
                                                this@MainActivity,
                                                active,
                                                pass,
                                                settings.ipCheckUrl
                                            )
                                            isCheckingIp = false
                                        }
                                    },
                                    onCheckUpdate = {
                                        if (!isCheckingUpdate && updateProgress == null) {
                                            scope.launch {
                                                isCheckingUpdate = true
                                                try {
                                                    val res = AppUpdater.fetchManifest(settings)
                                                    res.onSuccess { manifest ->
                                                        if (manifest.versionCode > BuildConfig.VERSION_CODE) {
                                                            availableUpdate = manifest
                                                        } else {
                                                            snackbarHostState.showSnackbar(Strings.upToDate(lang))
                                                        }
                                                    }.onFailure { err ->
                                                        snackbarHostState.showSnackbar(
                                                            Strings.updateCheckFailed(lang, err.message)
                                                        )
                                                    }
                                                } finally {
                                                    isCheckingUpdate = false
                                                }
                                            }
                                        }
                                    },
                                    onInstallAvailableUpdate = { manifest ->
                                        availableUpdate = null
                                        scope.launch {
                                            updateProgress = 0f
                                            val dl = AppUpdater.downloadAndVerifyApk(this@MainActivity, manifest) { p ->
                                                updateProgress = p
                                            }
                                            updateProgress = null
                                            dl.onSuccess { file ->
                                                val started = AppUpdater.installApk(this@MainActivity, file)
                                                if (!started) {
                                                    snackbarHostState.showSnackbar(Strings.grantInstallPerm(lang))
                                                }
                                            }.onFailure { err ->
                                                snackbarHostState.showSnackbar(
                                                    Strings.updateDownloadFailed(lang, err.message)
                                                )
                                            }
                                        }
                                    },
                                    onDismissAvailableUpdate = { availableUpdate = null },
                                    onToggleKeepAlive = { enabled ->
                                        scope.launch {
                                            WorkspaceStore.updateSettings(this@MainActivity) {
                                                it.copy(keepAliveEnabled = enabled)
                                            }
                                        }
                                        if (enabled) {
                                            requestNotificationPermissionIfNeeded(startKeepAliveOnGrant = true)
                                        }
                                    },
                                    onOpenBatteryOptimization = {
                                        runCatching {
                                            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                                        }
                                    },
                                    onOpenApiKeyVault = { subScreen = SubScreen.API_VAULT },
                                    onUpdateAutoApprove = { mode, urls ->
                                        scope.launch {
                                            WorkspaceStore.updateSettings(this@MainActivity) {
                                                it.copy(autoApproveMode = mode, autoApproveUrls = urls)
                                            }
                                        }
                                    },
                                    onTogglePrivacyIsolation = { enabled ->
                                        scope.launch {
                                            WorkspaceStore.updateSettings(this@MainActivity) {
                                                it.copy(privacyIsolationEnabled = enabled)
                                            }
                                        }
                                    },
                                    onUpdateTalkConfig = { newCfg ->
                                        scope.launch {
                                            val tok = SecureVault.decrypt(newCfg.encryptedToken)
                                            val detectedRole = if (newCfg.workerUrl.isNotBlank() && tok.isNotBlank()) {
                                                TalkClient.testConnection(newCfg.workerUrl, tok)
                                                    .getOrNull()?.role ?: newCfg.role
                                            } else {
                                                newCfg.role
                                            }
                                            val finalCfg = newCfg.copy(role = detectedRole)
                                            WorkspaceStore.updateSettings(this@MainActivity) {
                                                it.copy(talkConfig = finalCfg)
                                            }
                                            if (finalCfg.workerUrl.isNotBlank() && tok.isNotBlank()) {
                                                requestNotificationPermissionIfNeeded(startKeepAliveOnGrant = false)
                                                SlotraFcmService.syncTokenIfConfigured(this@MainActivity)
                                                TalkSyncWorker.schedule(this@MainActivity)
                                            } else {
                                                TalkSyncWorker.cancel(this@MainActivity)
                                            }
                                            snackbarHostState.showSnackbar(
                                                Strings.tr(lang, "Konfigurasi Muse Talk disimpan.", "Muse Talk config saved.")
                                            )
                                        }
                                    }
                                )
                            }
                        }
                    }
                }

                AnimatedVisibility(
                    visible = showSplash,
                    exit = fadeOut()
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.background)
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            SlotraLogo(size = 76.dp)
                            Text(
                                text = "Slotra",
                                style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.onBackground
                            )
                            Text(
                                text = Strings.tr(
                                    lang,
                                    "Semua akun AI dalam satu ruang terisolasi",
                                    "All your AI accounts in one isolated workspace"
                                ),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(Modifier.height(4.dp))
                            LinearProgressIndicator(modifier = Modifier.width(120.dp))
                        }
                    }
                }
                }
            }
        }
    }
}
