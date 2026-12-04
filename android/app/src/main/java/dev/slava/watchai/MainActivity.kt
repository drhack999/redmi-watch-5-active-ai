package dev.slava.watchai

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Watch
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import dev.slava.watchai.data.ButtonActionType
import dev.slava.watchai.data.WatchButton
import dev.slava.watchai.service.WatchAssistantService
import dev.slava.watchai.service.WatchHidAccessibilityService
import dev.slava.watchai.ui.AssistantTab
import dev.slava.watchai.ui.ButtonsTab
import dev.slava.watchai.ui.DebugTab
import dev.slava.watchai.ui.HistoryTab
import dev.slava.watchai.ui.OledColors
import dev.slava.watchai.ui.OledRootBackground
import dev.slava.watchai.ui.SettingsTab
import dev.slava.watchai.ui.WatchAiTheme
import dev.slava.watchai.ui.WatchfacesTab
import dev.slava.watchai.util.SystemProtectionHelper

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            WatchAiTheme {
                WatchAiRootScreen()
            }
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val settings = WatchAiApp.instance.store.settings.value
        val cameraBinding = settings.buttonBindings[WatchButton.CAMERA_SHUTTER]
        if (cameraBinding != null &&
            cameraBinding.action != ButtonActionType.NONE &&
            WatchHidAccessibilityService.isWatchInputDevice(event, settings.watchMac, settings.watchName) &&
            WatchHidAccessibilityService.isWatchedCameraKey(event.keyCode)
        ) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                WatchAssistantService.instance?.onWatchCameraShutterPressed()
            }
            return true
        }
        return super.dispatchKeyEvent(event)
    }
}

@Composable
private fun WatchAiRootScreen() {
    val context = LocalContext.current
    val store = WatchAiApp.instance.store
    val settings by store.settings.collectAsState()
    val runtime by store.runtime.collectAsState()
    val history by store.history.collectAsState()
    val logs by store.logs.collectAsState()

    val requiredPerms = remember {
        buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(Manifest.permission.BLUETOOTH_CONNECT)
                add(Manifest.permission.BLUETOOTH_SCAN)
            }
            add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }.toTypedArray()
    }

    var hasBtPermissions by remember {
        mutableStateOf(
            requiredPerms.all {
                ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
            }
        )
    }
    var isIgnoringBatteryOpt by remember {
        mutableStateOf(SystemProtectionHelper.isIgnoringBatteryOptimizations(context))
    }
    var miFitnessInstalled by remember {
        mutableStateOf(SystemProtectionHelper.isMiFitnessInstalled(context))
    }
    var isAccessibilityEnabled by remember {
        mutableStateOf(SystemProtectionHelper.isAccessibilityServiceEnabled(context))
    }
    var hasCameraPerm by remember {
        mutableStateOf(SystemProtectionHelper.hasCameraPermission(context))
    }
    var isDndPolicyGranted by remember {
        mutableStateOf(SystemProtectionHelper.isDndPolicyGranted(context))
    }

    val cameraPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasCameraPerm = granted || SystemProtectionHelper.hasCameraPermission(context)
    }

    val permLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        hasBtPermissions = requiredPerms.all { perm ->
            result[perm] == true ||
                ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
        }
        if (hasBtPermissions && settings.autoConnect) {
            WatchAiApp.ensureServiceStarted(context, "perm_granted", reconnectIfIdle = true)
        }
    }

    val lifecycleOwner = context as? LifecycleOwner
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasBtPermissions = requiredPerms.all {
                    ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
                }
                isIgnoringBatteryOpt = SystemProtectionHelper.isIgnoringBatteryOptimizations(context)
                miFitnessInstalled = SystemProtectionHelper.isMiFitnessInstalled(context)
                isAccessibilityEnabled = SystemProtectionHelper.isAccessibilityServiceEnabled(context)
                hasCameraPerm = SystemProtectionHelper.hasCameraPermission(context)
                isDndPolicyGranted = SystemProtectionHelper.isDndPolicyGranted(context)
            }
        }
        lifecycleOwner?.lifecycle?.addObserver(observer)
        onDispose {
            lifecycleOwner?.lifecycle?.removeObserver(observer)
        }
    }

    LaunchedEffect(hasBtPermissions, settings.autoConnect) {
        if (hasBtPermissions && settings.autoConnect) {
            WatchAiApp.ensureServiceStarted(context, "ui_open_or_perm", reconnectIfIdle = true)
        }
    }

    var selectedTab by remember { mutableIntStateOf(0) }
    var journalSubTab by remember { mutableIntStateOf(0) }

    OledRootBackground(modifier = Modifier.fillMaxSize()) {
        Scaffold(
            containerColor = Color.Transparent,
            bottomBar = {
                NavigationBar(
                    containerColor = Color(0xF00B0B0E),
                    tonalElevation = 0.dp
                ) {
                    val items = listOf(
                        "Ассистент" to Icons.Rounded.AutoAwesome,
                        "Кнопки" to Icons.Rounded.TouchApp,
                        "Циферб." to Icons.Rounded.Watch,
                        "Настройки" to Icons.Rounded.Tune,
                        "Журнал" to Icons.Rounded.Terminal
                    )
                    items.forEachIndexed { idx, (label, icon) ->
                        NavigationBarItem(
                            selected = selectedTab == idx,
                            onClick = { selectedTab = idx },
                            icon = { Icon(icon, contentDescription = label) },
                            label = { Text(label, fontSize = 10.sp, maxLines = 1, softWrap = false) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = OledColors.AccentCyan,
                                selectedTextColor = OledColors.AccentCyan,
                                unselectedIconColor = OledColors.TextMuted,
                                unselectedTextColor = OledColors.TextMuted,
                                indicatorColor = OledColors.AccentCyan.copy(alpha = 0.14f)
                            )
                        )
                    }
                }
            }
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                when (selectedTab) {
                    0 -> AssistantTab(
                        settings = settings,
                        runtime = runtime,
                        history = history,
                        hasBtPermissions = hasBtPermissions,
                        isIgnoringBatteryOpt = isIgnoringBatteryOpt,
                        onRequestPermissions = { permLauncher.launch(requiredPerms) },
                        onConnectClick = {
                            val intent = Intent(context, WatchAssistantService::class.java).apply {
                                action = WatchAssistantService.ACTION_START
                            }
                            ContextCompat.startForegroundService(context, intent)
                        },
                        onDisconnectClick = {
                            val intent = Intent(context, WatchAssistantService::class.java).apply {
                                action = WatchAssistantService.ACTION_STOP
                            }
                            context.startService(intent)
                        },
                        onSendTextPrompt = { prompt ->
                            WatchAssistantService.instance?.sendManualTextPrompt(prompt, viaAlexaScreen = true)
                                ?: run {
                                    store.addLog("SYS", "SYS", "Сначала запустите подключение к часам (или проверьте API-ключ)")
                                }
                        },
                        onSendTestAlexa = { txt ->
                            WatchAssistantService.instance?.sendRawTestToAlexa(txt)
                        },
                        onSelectMediaMode = { mode ->
                            val svc = WatchAssistantService.instance
                            if (svc != null) {
                                svc.setMediaMode(mode)
                            } else {
                                store.updateSettings { it.copy(mediaMode = mode) }
                            }
                        },
                        onTestPcClick = {
                            WatchAssistantService.instance?.testPcConnection()
                                ?: store.addLog("SYS", "SLIDES", "Сначала запустите сервис подключения")
                        }
                    )
                    1 -> ButtonsTab(
                        settings = settings,
                        runtime = runtime,
                        isAccessibilityEnabled = isAccessibilityEnabled,
                        hasCameraPerm = hasCameraPerm,
                        isDndPolicyGranted = isDndPolicyGranted,
                        onSelectMediaMode = { mode ->
                            val svc = WatchAssistantService.instance
                            if (svc != null) {
                                svc.setMediaMode(mode)
                            } else {
                                store.updateSettings { it.copy(mediaMode = mode) }
                            }
                        },
                        onUpdateSettings = { store.updateSettings(it) },
                        onTestButton = { btn ->
                            WatchAssistantService.instance?.executeWatchButton(btn, fromTestUi = true)
                                ?: store.addLog("SYS", "BTN", "Запустите сервис подключения (вкладка Ассистент) для теста")
                        },
                        onStopTimer = {
                            WatchAssistantService.instance?.stopTimer()
                        },
                        onStopRinging = {
                            WatchAssistantService.instance?.stopFindPhoneRinging()
                        },
                        onRequestCameraPerm = {
                            cameraPermLauncher.launch(Manifest.permission.CAMERA)
                        }
                    )
                    2 -> WatchfacesTab(
                        settings = settings,
                        runtime = runtime,
                        onInstallNothingV1 = {
                            WatchAssistantService.instance?.installBundledNothingV1()
                                ?: store.addLog("SYS", "WF", "Сначала подключите часы (вкладка Ассистент)")
                        },
                        onInstallCustomFile = { bytes, name ->
                            WatchAssistantService.instance?.installWatchfaceBytes(bytes, name)
                                ?: store.addLog("SYS", "WF", "Сначала подключите часы (вкладка Ассистент)")
                        },
                        onRefreshList = {
                            WatchAssistantService.instance?.requestWatchfaceList()
                        },
                        onSetActiveWatchface = { id ->
                            WatchAssistantService.instance?.setActiveWatchface(id)
                        },
                        onDeleteWatchface = { id ->
                            WatchAssistantService.instance?.deleteWatchface(id)
                        },
                        onSyncWeatherNow = {
                            WatchAssistantService.instance?.syncWeatherNow()
                        }
                    )
                    3 -> SettingsTab(
                        settings = settings,
                        runtime = runtime,
                        hasBtPermissions = hasBtPermissions,
                        isIgnoringBatteryOpt = isIgnoringBatteryOpt,
                        miFitnessInstalled = miFitnessInstalled,
                        onUpdateSettings = { store.updateSettings(it) },
                        onReconnectWatch = {
                            val intent = Intent(context, WatchAssistantService::class.java).apply {
                                action = WatchAssistantService.ACTION_RECONNECT
                            }
                            ContextCompat.startForegroundService(context, intent)
                        },
                        onTestPcConnection = {
                            WatchAssistantService.instance?.testPcConnection()
                                ?: store.addLog("SYS", "SLIDES", "Сначала запустите подключение в приложении")
                        },
                        onSyncWeatherNow = {
                            WatchAssistantService.instance?.syncWeatherNow()
                                ?: store.addLog("SYS", "WEATHER", "Сначала подключите часы")
                        }
                    )
                    4 -> Column(modifier = Modifier.fillMaxSize()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            FilterChip(
                                selected = journalSubTab == 0,
                                onClick = { journalSubTab = 0 },
                                label = { Text("История ИИ (${history.size})", fontSize = 12.sp) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = OledColors.AccentCyan.copy(alpha = 0.22f),
                                    selectedLabelColor = OledColors.AccentCyan
                                )
                            )
                            FilterChip(
                                selected = journalSubTab == 1,
                                onClick = { journalSubTab = 1 },
                                label = { Text("Логи пакетов (${logs.size})", fontSize = 12.sp) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = OledColors.AccentEmerald.copy(alpha = 0.22f),
                                    selectedLabelColor = OledColors.AccentEmerald
                                )
                            )
                        }
                        if (journalSubTab == 0) {
                            HistoryTab(
                                history = history,
                                onClearHistory = { store.clearHistory() },
                                onResendToWatch = { txt ->
                                    WatchAssistantService.instance?.sendRawTestToAlexa(txt)
                                }
                            )
                        } else {
                            DebugTab(
                                logs = logs,
                                onClearLogs = { store.clearLogs() }
                            )
                        }
                    }
                }
            }
        }
    }
}
