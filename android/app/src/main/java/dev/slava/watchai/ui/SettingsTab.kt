package dev.slava.watchai.ui

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.slava.watchai.data.AiProvider
import dev.slava.watchai.data.AppSettings
import dev.slava.watchai.data.TriggerMode
import dev.slava.watchai.data.WatchRuntimeState
import dev.slava.watchai.service.WatchMediaListenerService
import dev.slava.watchai.util.SystemProtectionHelper
import dev.slava.watchai.weather.WeatherSyncClient
import kotlinx.coroutines.launch

@SuppressLint("MissingPermission")
@Composable
fun SettingsTab(
    settings: AppSettings,
    runtime: WatchRuntimeState,
    hasBtPermissions: Boolean,
    isIgnoringBatteryOpt: Boolean = true,
    miFitnessInstalled: Boolean = false,
    onUpdateSettings: ((AppSettings) -> AppSettings) -> Unit,
    onReconnectWatch: () -> Unit,
    onTestPcConnection: () -> Unit,
    onSyncWeatherNow: () -> Unit
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    var showAuthKey by remember { mutableStateOf(false) }
    var showApiKey by remember { mutableStateOf(false) }
    var showSttKey by remember { mutableStateOf(false) }
    var portDraft by remember(settings.pcPort) { mutableStateOf(settings.pcPort.toString()) }
    var cityStatus by remember { mutableStateOf<String?>(null) }

    val bondedWatches = remember(hasBtPermissions) {
        if (!hasBtPermissions) emptyList()
        else runCatching {
            val bm = context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
            bm.adapter?.bondedDevices?.map { (it.name ?: "BT Device") to it.address }.orEmpty()
        }.getOrDefault(emptyList())
    }
    val hasMediaAccess = remember(settings.passThroughMusic) {
        WatchMediaListenerService.isPermissionGranted(context)
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Подключение часов", color = OledColors.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)

                    if (bondedWatches.isNotEmpty()) {
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            bondedWatches.forEach { (name, mac) ->
                                FilterChip(
                                    selected = settings.watchMac.equals(mac, ignoreCase = true),
                                    onClick = {
                                        onUpdateSettings { it.copy(watchName = name, watchMac = mac) }
                                    },
                                    label = { Text(name, fontSize = 11.sp) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = OledColors.AccentCyan.copy(alpha = 0.18f),
                                        selectedLabelColor = OledColors.AccentCyan
                                    )
                                )
                            }
                        }
                    }

                    OledInputField(
                        label = "Bluetooth MAC часов",
                        value = settings.watchMac,
                        onValueChange = { v -> onUpdateSettings { it.copy(watchMac = v) } },
                        mono = true
                    )

                    OledSecretField(
                        label = "Auth Key (32 hex-символа)",
                        value = settings.authKeyHex,
                        visible = showAuthKey,
                        onToggleVisible = { showAuthKey = !showAuthKey },
                        onPaste = {
                            clipboard.getText()?.text?.let { pasted ->
                                onUpdateSettings { it.copy(authKeyHex = pasted.trim()) }
                            }
                        },
                        onValueChange = { v -> onUpdateSettings { it.copy(authKeyHex = v) } }
                    )

                    SettingSwitchRow(
                        title = "Автопереподключение",
                        subtitle = "Держать фоновую SPP-сессию при обрыве",
                        checked = settings.autoConnect,
                        onCheckedChange = { c -> onUpdateSettings { it.copy(autoConnect = c) } }
                    )

                    OutlinedButton(
                        onClick = onReconnectWatch,
                        border = BorderStroke(1.dp, OledColors.BorderActive),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Применить и переподключить SPP", color = OledColors.AccentCyan)
                    }
                }
            }
        }

        item {
            GlassCard(
                modifier = Modifier.fillMaxWidth(),
                borderColor = if (!isIgnoringBatteryOpt || !hasBtPermissions) OledColors.AccentAmber.copy(alpha = 0.5f) else OledColors.BorderHairline
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Защита и стабильность в фоне (HyperOS)", color = OledColors.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)

                    ProtectionStatusRow(
                        title = "Разрешение Bluetooth",
                        detail = if (hasBtPermissions) "Выдано (BLUETOOTH_CONNECT)" else "Не выдано, фон не подключится",
                        ok = hasBtPermissions,
                        actionLabel = if (hasBtPermissions) null else "Настройки",
                        onAction = { SystemProtectionHelper.openAppDetails(context, context.packageName) }
                    )

                    ProtectionStatusRow(
                        title = "Батарея без ограничений",
                        detail = if (isIgnoringBatteryOpt) "Включено (Doze игнорируется)" else "Ограничено: HyperOS разорвёт сокет в сне",
                        ok = isIgnoringBatteryOpt,
                        actionLabel = if (isIgnoringBatteryOpt) "Открыть" else "Разрешить",
                        onAction = { SystemProtectionHelper.openIgnoreBatteryOptimizations(context) }
                    )

                    ProtectionStatusRow(
                        title = "Автозапуск HyperOS + Замок",
                        detail = "Включите Автозапуск и поставьте замок на Watch AI в списке Недавних",
                        ok = true,
                        actionLabel = "Автозапуск",
                        onAction = { SystemProtectionHelper.openXiaomiAutoStart(context) }
                    )

                    ProtectionStatusRow(
                        title = "Конфликт с Mi Fitness",
                        detail = if (miFitnessInstalled) {
                            "Если связь обрывается: в Mi Fitness -> Разрешения отключите ТОЛЬКО \"Устройства поблизости\" (часы НЕ отвязывать)"
                        } else {
                            "Mi Fitness не установлен"
                        },
                        ok = !miFitnessInstalled,
                        actionLabel = if (miFitnessInstalled) "Mi Fitness" else null,
                        onAction = { SystemProtectionHelper.openMiFitnessAppSettings(context) }
                    )
                }
            }
        }

        item {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Нейросеть и STT", color = OledColors.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)

                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        AiProvider.entries.forEach { p ->
                            FilterChip(
                                selected = settings.provider == p,
                                onClick = {
                                    onUpdateSettings { cur ->
                                        cur.copy(
                                            provider = p,
                                            customBaseUrl = p.defaultBaseUrl,
                                            model = p.defaultModel,
                                            sttModel = if (p.defaultSttModel.isNotEmpty()) p.defaultSttModel else cur.sttModel
                                        )
                                    }
                                },
                                label = { Text(p.displayName, fontSize = 12.sp) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = OledColors.AccentViolet.copy(alpha = 0.22f),
                                    selectedLabelColor = OledColors.AccentViolet
                                )
                            )
                        }
                    }

                    OledSecretField(
                        label = "API Key (${settings.provider.displayName})",
                        value = settings.apiKey,
                        visible = showApiKey,
                        onToggleVisible = { showApiKey = !showApiKey },
                        onPaste = {
                            clipboard.getText()?.text?.let { pasted ->
                                onUpdateSettings { it.copy(apiKey = pasted.trim()) }
                            }
                        },
                        onValueChange = { v -> onUpdateSettings { it.copy(apiKey = v) } }
                    )

                    OledInputField(
                        label = "Модель LLM",
                        value = settings.model,
                        onValueChange = { v -> onUpdateSettings { it.copy(model = v) } },
                        mono = true
                    )

                    OledInputField(
                        label = "Base URL",
                        value = settings.customBaseUrl,
                        onValueChange = { v -> onUpdateSettings { it.copy(customBaseUrl = v) } },
                        mono = true
                    )

                    if (settings.provider == AiProvider.OPENROUTER || settings.provider == AiProvider.CUSTOM) {
                        Text(
                            text = "Отдельный STT (например бесплатный Groq Whisper, если модель текстовая):",
                            color = OledColors.TextMuted,
                            fontSize = 11.sp
                        )
                        OledSecretField(
                            label = "STT API Key (опционально)",
                            value = settings.sttApiKey,
                            visible = showSttKey,
                            onToggleVisible = { showSttKey = !showSttKey },
                            onPaste = {
                                clipboard.getText()?.text?.let { pasted ->
                                    onUpdateSettings { it.copy(sttApiKey = pasted.trim()) }
                                }
                            },
                            onValueChange = { v -> onUpdateSettings { it.copy(sttApiKey = v) } }
                        )
                        OledInputField(
                            label = "STT Base URL",
                            value = settings.sttBaseUrl,
                            onValueChange = { v -> onUpdateSettings { it.copy(sttBaseUrl = v) } },
                            mono = true
                        )
                        OledInputField(
                            label = "STT Модель",
                            value = settings.sttModel,
                            onValueChange = { v -> onUpdateSettings { it.copy(sttModel = v) } },
                            mono = true
                        )
                    } else if (settings.provider == AiProvider.GROQ || settings.provider == AiProvider.OPENAI) {
                        OledInputField(
                            label = "STT Модель (Whisper)",
                            value = settings.sttModel,
                            onValueChange = { v -> onUpdateSettings { it.copy(sttModel = v) } },
                            mono = true
                        )
                    }

                    OledInputField(
                        label = "Системный промпт (под экран часов)",
                        value = settings.systemPrompt,
                        onValueChange = { v -> onUpdateSettings { it.copy(systemPrompt = v) } },
                        singleLine = false
                    )
                }
            }
        }

        item {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Режим запуска и вывод ответа", color = OledColors.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)

                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        TriggerMode.entries.forEach { mode ->
                            FilterChip(
                                selected = settings.triggerMode == mode,
                                onClick = {
                                    onUpdateSettings { cur ->
                                        val nextBindings = if (mode == TriggerMode.ALEXA_ONLY &&
                                            cur.buttonBindings[dev.slava.watchai.data.WatchButton.FIND_PHONE]?.action == dev.slava.watchai.data.ButtonActionType.GEMINI_VOICE
                                        ) {
                                            cur.buttonBindings.toMutableMap().apply {
                                                this[dev.slava.watchai.data.WatchButton.FIND_PHONE] =
                                                    dev.slava.watchai.data.ButtonBinding(dev.slava.watchai.data.ButtonActionType.CLASSIC_FIND_PHONE)
                                            }
                                        } else {
                                            cur.buttonBindings
                                        }
                                        cur.copy(triggerMode = mode, buttonBindings = nextBindings)
                                    }
                                },
                                label = { Text(mode.label, fontSize = 11.sp) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = OledColors.AccentEmerald.copy(alpha = 0.2f),
                                    selectedLabelColor = OledColors.AccentEmerald
                                )
                            )
                        }
                    }
                    Text(
                        text = "Действие кнопки Find Phone и пульта настраивается во вкладке Кнопки.",
                        color = OledColors.TextMuted,
                        fontSize = 11.sp
                    )

                    SettingSwitchRow(
                        title = "Озвучивать в динамик часов",
                        subtitle = if (settings.speakTtsToWatch) "Текст на экран + голос TTS в Bluetooth-динамик" else "Только текст на экран часов",
                        checked = settings.speakTtsToWatch,
                        onCheckedChange = { c -> onUpdateSettings { it.copy(speakTtsToWatch = c) } }
                    )

                    SettingSwitchRow(
                        title = "Дублировать ответ уведомлением",
                        subtitle = "Удобно для очень длинных ответов (разбивка по блокам)",
                        checked = settings.mirrorAsNotification,
                        onCheckedChange = { c -> onUpdateSettings { it.copy(mirrorAsNotification = c) } }
                    )

                    SettingSwitchRow(
                        title = "Сохранить штатную Музыку",
                        subtitle = "Экран Музыка (cmd=18) управляет плеером телефона как обычно",
                        checked = settings.passThroughMusic,
                        onCheckedChange = { c -> onUpdateSettings { it.copy(passThroughMusic = c) } }
                    )

                    if (settings.passThroughMusic && !hasMediaAccess) {
                        OutlinedButton(
                            onClick = { WatchMediaListenerService.openPermissionSettings(context) },
                            border = BorderStroke(1.dp, OledColors.AccentAmber.copy(alpha = 0.5f)),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Разрешить доступ к медиа (название трека на часах)", color = OledColors.AccentAmber, fontSize = 12.sp)
                        }
                    }
                }
            }
        }

        item {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Кликер презентаций (Слайды ПК)", color = OledColors.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = "Управление PowerPoint, PDF и браузером с экрана Музыка на часах",
                        color = OledColors.TextMuted,
                        fontSize = 11.sp
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Column(modifier = Modifier.weight(2f)) {
                            OledInputField(
                                label = "IP-адрес ПК (или host:port)",
                                value = settings.pcHost,
                                onValueChange = { v -> onUpdateSettings { it.copy(pcHost = v) } },
                                mono = true
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            OledInputField(
                                label = "Порт",
                                value = portDraft,
                                onValueChange = { v ->
                                    val digits = v.filter { it.isDigit() }.take(5)
                                    portDraft = digits
                                    digits.toIntOrNull()?.takeIf { it in 1..65535 }?.let { p ->
                                        onUpdateSettings { it.copy(pcPort = p) }
                                    }
                                },
                                mono = true
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedButton(
                            onClick = onTestPcConnection,
                            border = BorderStroke(1.dp, OledColors.BorderActive),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Проверить связь с ПК", color = OledColors.AccentCyan, fontSize = 12.sp)
                        }
                        if (runtime.pcProfileName.isNotBlank() || runtime.lastSlideAction.isNotBlank()) {
                            Text(
                                text = runtime.lastSlideAction.ifBlank { runtime.pcProfileName },
                                color = OledColors.AccentEmerald,
                                fontSize = 11.sp,
                                style = MonoTextStyle
                            )
                        }
                    }
                }
            }
        }

        item {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Погода (Open-Meteo -> часы)", color = OledColors.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)

                    SettingSwitchRow(
                        title = "Синхронизировать погоду (Open-Meteo -> часы)",
                        subtitle = "Отправлять температуру и условие на циферблат раз в 45 мин",
                        checked = settings.weatherSyncEnabled,
                        onCheckedChange = { c ->
                            onUpdateSettings { it.copy(weatherSyncEnabled = c) }
                            if (c) onSyncWeatherNow()
                        }
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.Bottom
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            OledInputField(
                                label = "Город",
                                value = settings.weatherCity,
                                onValueChange = { v -> onUpdateSettings { it.copy(weatherCity = v) } }
                            )
                        }
                        OutlinedButton(
                            onClick = {
                                val q = settings.weatherCity.trim()
                                if (q.isEmpty()) {
                                    cityStatus = "Введите название города"
                                    return@OutlinedButton
                                }
                                cityStatus = "Поиск..."
                                scope.launch {
                                    val found = WeatherSyncClient.geocodeCity(q)
                                    if (found != null) {
                                        onUpdateSettings {
                                            it.copy(
                                                weatherCity = found.name,
                                                weatherLat = found.lat,
                                                weatherLon = found.lon
                                            )
                                        }
                                        cityStatus = "${found.name}: %.2f, %.2f".format(found.lat, found.lon)
                                        if (settings.weatherSyncEnabled) onSyncWeatherNow()
                                    } else {
                                        cityStatus = "Город не найден"
                                    }
                                }
                            },
                            border = BorderStroke(1.dp, OledColors.BorderActive),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("Найти", color = OledColors.AccentCyan, fontSize = 12.sp)
                        }
                    }

                    Text(
                        text = cityStatus ?: if (settings.weatherLat == 0.0 && settings.weatherLon == 0.0) {
                            "Координаты не заданы (введите город и нажмите Найти)"
                        } else {
                            "Координаты: %.4f, %.4f".format(settings.weatherLat, settings.weatherLon)
                        },
                        color = OledColors.TextMuted,
                        fontSize = 11.sp,
                        style = MonoTextStyle
                    )

                    Button(
                        onClick = onSyncWeatherNow,
                        colors = ButtonDefaults.buttonColors(containerColor = OledColors.AccentCyan),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Отправить погоду на часы сейчас", color = OledColors.BgBase, fontWeight = FontWeight.SemiBold)
                    }

                    if (runtime.lastWeatherSummary.isNotBlank()) {
                        Text(
                            text = "На часах: ${runtime.lastWeatherSummary}",
                            color = OledColors.AccentEmerald,
                            fontSize = 12.sp,
                            style = MonoTextStyle
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ProtectionStatusRow(
    title: String,
    detail: String,
    ok: Boolean,
    actionLabel: String?,
    onAction: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = if (ok) "OK" else "!",
                    color = if (ok) OledColors.AccentEmerald else OledColors.AccentAmber,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    style = MonoTextStyle
                )
                Text(
                    text = title,
                    color = OledColors.TextPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium
                )
            }
            Text(text = detail, color = OledColors.TextMuted, fontSize = 11.sp)
        }
        if (actionLabel != null) {
            OutlinedButton(
                onClick = onAction,
                border = BorderStroke(1.dp, if (ok) OledColors.BorderHairline else OledColors.AccentAmber.copy(alpha = 0.6f)),
                shape = RoundedCornerShape(10.dp),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
            ) {
                Text(
                    text = actionLabel,
                    color = if (ok) OledColors.AccentCyan else OledColors.AccentAmber,
                    fontSize = 11.sp
                )
            }
        }
    }
}

@Composable
private fun OledInputField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    mono: Boolean = false,
    singleLine: Boolean = true
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(text = label, color = OledColors.TextSecondary, fontSize = 11.sp)
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = singleLine,
            minLines = if (singleLine) 1 else 3,
            maxLines = if (singleLine) 1 else 5,
            textStyle = if (mono) MonoTextStyle.copy(fontSize = 13.sp, color = OledColors.TextPrimary) else androidx.compose.ui.text.TextStyle(fontSize = 13.sp, color = OledColors.TextPrimary),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth(),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = OledColors.AccentCyan,
                unfocusedBorderColor = OledColors.BorderHairline,
                focusedContainerColor = Color(0xFF0C0C0F),
                unfocusedContainerColor = Color(0xFF0C0C0F)
            )
        )
    }
}

@Composable
private fun OledSecretField(
    label: String,
    value: String,
    visible: Boolean,
    onToggleVisible: () -> Unit,
    onPaste: () -> Unit,
    onValueChange: (String) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(text = label, color = OledColors.TextSecondary, fontSize = 11.sp)
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
            textStyle = MonoTextStyle.copy(fontSize = 13.sp, color = OledColors.TextPrimary),
            trailingIcon = {
                Row {
                    IconButton(onClick = onPaste) {
                        Icon(Icons.Rounded.ContentPaste, contentDescription = "Вставить", tint = OledColors.AccentCyan)
                    }
                    IconButton(onClick = onToggleVisible) {
                        Icon(
                            if (visible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                            contentDescription = null,
                            tint = OledColors.TextSecondary
                        )
                    }
                }
            },
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth(),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = OledColors.AccentCyan,
                unfocusedBorderColor = OledColors.BorderHairline,
                focusedContainerColor = Color(0xFF0C0C0F),
                unfocusedContainerColor = Color(0xFF0C0C0F)
            )
        )
    }
}

@Composable
private fun SettingSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(text = title, color = OledColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Text(text = subtitle, color = OledColors.TextMuted, fontSize = 11.sp)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = OledColors.BgBase,
                checkedTrackColor = OledColors.AccentCyan
            )
        )
    }
}
