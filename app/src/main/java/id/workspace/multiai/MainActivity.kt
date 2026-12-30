package id.workspace.multiai

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import id.workspace.multiai.core.AiProvider
import id.workspace.multiai.core.DownloadEntry
import id.workspace.multiai.core.LayoutMode
import id.workspace.multiai.core.PoolLease
import id.workspace.multiai.core.PoolManager
import id.workspace.multiai.core.Strings
import id.workspace.multiai.core.WebViewCompatCheck
import id.workspace.multiai.core.WorkspaceStore
import id.workspace.multiai.service.KeepAliveService
import id.workspace.multiai.ui.components.AppIcons
import id.workspace.multiai.ui.screens.AccountsScreen
import id.workspace.multiai.ui.screens.MonitorScreen
import id.workspace.multiai.ui.screens.OnboardingScreen
import id.workspace.multiai.ui.screens.SessionsScreen
import id.workspace.multiai.ui.screens.SettingsScreen
import id.workspace.multiai.ui.theme.LocalWorkspacePalette
import id.workspace.multiai.ui.theme.WorkspaceTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val notifPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            KeepAliveService.start(this)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val webViewStatus = WebViewCompatCheck.inspect(this)

        setContent {
            val settings by WorkspaceStore.settingsFlow(this)
                .collectAsState(initial = id.workspace.multiai.core.AppSettings())
            val slots by WorkspaceStore.slotsFlow(this)
                .collectAsState(initial = emptyList())

            var liveLeases by remember { mutableStateOf<List<PoolLease>>(emptyList()) }
            var downloads by remember { mutableStateOf<List<DownloadEntry>>(emptyList()) }
            var currentTab by remember { mutableIntStateOf(0) }

            val snackbarHostState = remember { SnackbarHostState() }
            val scope = rememberCoroutineScope()

            LaunchedEffect(Unit) {
                while (true) {
                    liveLeases = WorkspaceStore.readAllPoolLeases(this@MainActivity)
                    downloads = WorkspaceStore.readDownloads(this@MainActivity)
                    delay(2000L)
                }
            }

            LaunchedEffect(settings.keepAliveEnabled) {
                if (settings.keepAliveEnabled) {
                    KeepAliveService.start(this@MainActivity)
                } else {
                    KeepAliveService.stop(this@MainActivity)
                }
            }

            WorkspaceTheme(themeId = settings.themeId) {
                val lang = settings.language
                val palette = LocalWorkspacePalette.current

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
                } else {
                    Scaffold(
                        snackbarHost = { SnackbarHost(snackbarHostState) },
                        bottomBar = {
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
                                    icon = { Icon(AppIcons.Monitor, contentDescription = null) },
                                    label = { Text(Strings.tabMonitor(lang)) }
                                )
                                NavigationBarItem(
                                    selected = currentTab == 2,
                                    onClick = { currentTab = 2 },
                                    icon = { Icon(AppIcons.Session, contentDescription = null) },
                                    label = { Text(Strings.tabSessions(lang)) }
                                )
                                NavigationBarItem(
                                    selected = currentTab == 3,
                                    onClick = { currentTab = 3 },
                                    icon = { Icon(AppIcons.Settings, contentDescription = null) },
                                    label = { Text(Strings.tabSettings(lang)) }
                                )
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
                                        PoolManager.openSlot(this@MainActivity, slot, settings)
                                    },
                                    onRenameSlot = { slot, newName ->
                                        scope.launch {
                                            WorkspaceStore.updateSlot(this@MainActivity, slot.slotId) {
                                                it.copy(name = newName)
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
                                    onFreeRamSlot = { poolIdx ->
                                        PoolManager.closePoolProcess(this@MainActivity, poolIdx)
                                    },
                                    onResetSlot = { slot ->
                                        liveLeases.firstOrNull { it.slotId == slot.slotId }?.let {
                                            PoolManager.closePoolProcess(this@MainActivity, it.poolIndex)
                                        }
                                        PoolManager.openSlot(this@MainActivity, slot, settings, resetData = true)
                                    },
                                    onRemoveSlot = { slot ->
                                        liveLeases.firstOrNull { it.slotId == slot.slotId }?.let {
                                            PoolManager.closePoolProcess(this@MainActivity, it.poolIndex)
                                        }
                                        scope.launch {
                                            WorkspaceStore.removeSlot(this@MainActivity, slot.slotId)
                                        }
                                    }
                                )

                                1 -> MonitorScreen(
                                    lang = lang,
                                    slots = slots,
                                    liveLeases = liveLeases,
                                    downloads = downloads
                                )

                                2 -> SessionsScreen(
                                    lang = lang,
                                    liveLeases = liveLeases,
                                    onFreePool = { poolIdx ->
                                        PoolManager.closePoolProcess(this@MainActivity, poolIdx)
                                    },
                                    onCloseAll = {
                                        PoolManager.closeAllPoolProcesses(this@MainActivity)
                                    }
                                )

                                3 -> SettingsScreen(
                                    settings = settings,
                                    webViewStatus = webViewStatus,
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
                                    onToggleKeepAlive = { enabled ->
                                        scope.launch {
                                            WorkspaceStore.updateSettings(this@MainActivity) {
                                                it.copy(keepAliveEnabled = enabled)
                                            }
                                        }
                                        if (enabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                            if (ContextCompat.checkSelfPermission(
                                                    this@MainActivity,
                                                    Manifest.permission.POST_NOTIFICATIONS
                                                ) != PackageManager.PERMISSION_GRANTED
                                            ) {
                                                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                            }
                                        }
                                    },
                                    onOpenBatteryOptimization = {
                                        runCatching {
                                            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
