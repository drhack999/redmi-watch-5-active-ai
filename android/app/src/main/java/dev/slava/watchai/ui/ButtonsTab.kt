package dev.slava.watchai.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeDown
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PhonelinkRing
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Slideshow
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.slava.watchai.data.ActionCategory
import dev.slava.watchai.data.AppSettings
import dev.slava.watchai.data.ButtonActionType
import dev.slava.watchai.data.ButtonBinding
import dev.slava.watchai.data.MediaControlMode
import dev.slava.watchai.data.WatchButton
import dev.slava.watchai.data.WatchRuntimeState
import dev.slava.watchai.data.podcastVideoPreset
import dev.slava.watchai.data.utilityRemotePreset
import dev.slava.watchai.util.SystemProtectionHelper

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ButtonsTab(
    settings: AppSettings,
    runtime: WatchRuntimeState,
    isAccessibilityEnabled: Boolean,
    hasCameraPerm: Boolean,
    isDndPolicyGranted: Boolean,
    onSelectMediaMode: (MediaControlMode) -> Unit,
    onUpdateSettings: ((AppSettings) -> AppSettings) -> Unit,
    onTestButton: (WatchButton) -> Unit,
    onStopTimer: () -> Unit,
    onStopRinging: () -> Unit,
    onRequestCameraPerm: () -> Unit
) {
    val context = LocalContext.current
    var editingButton by remember { mutableStateOf<WatchButton?>(null) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (runtime.activeTimerRemainingSec != null) {
            item {
                val rem = runtime.activeTimerRemainingSec
                val mm = rem / 60
                val ss = rem % 60
                GlassCard(
                    modifier = Modifier.fillMaxWidth(),
                    borderColor = OledColors.AccentEmerald.copy(alpha = 0.65f)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(
                                text = "Активен таймер (${runtime.activeTimerTotalMin} мин)",
                                color = OledColors.AccentEmerald,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "%02d:%02d до вибро-уведомления на часах".format(mm, ss),
                                color = OledColors.TextSecondary,
                                fontSize = 12.sp,
                                style = MonoTextStyle
                            )
                        }
                        OutlinedButton(
                            onClick = onStopTimer,
                            border = BorderStroke(1.dp, OledColors.AccentRose.copy(alpha = 0.6f)),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text("Стоп", color = OledColors.AccentRose, fontSize = 12.sp)
                        }
                    }
                }
            }
        }

        if (runtime.findPhoneRinging) {
            item {
                GlassCard(
                    modifier = Modifier.fillMaxWidth(),
                    borderColor = OledColors.AccentRose.copy(alpha = 0.7f)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Поиск телефона: звучит сигнал",
                            color = OledColors.AccentRose,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Button(
                            onClick = onStopRinging,
                            colors = ButtonDefaults.buttonColors(containerColor = OledColors.AccentRose),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text("Выключить", color = OledColors.BgBase, fontSize = 12.sp)
                        }
                    }
                }
            }
        }

        item {
            GlassCard(
                modifier = Modifier.fillMaxWidth(),
                borderColor = when (settings.mediaMode) {
                    MediaControlMode.CUSTOM -> OledColors.AccentEmerald.copy(alpha = 0.6f)
                    MediaControlMode.SLIDES -> OledColors.AccentViolet.copy(alpha = 0.6f)
                    MediaControlMode.MUSIC -> OledColors.BorderHairline
                }
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Профиль экрана «Музыка»",
                            color = OledColors.TextPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        StatusPill(
                            text = settings.mediaMode.shortLabel,
                            color = when (settings.mediaMode) {
                                MediaControlMode.MUSIC -> OledColors.AccentCyan
                                MediaControlMode.CUSTOM -> OledColors.AccentEmerald
                                MediaControlMode.SLIDES -> OledColors.AccentViolet
                            }
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        ProfileModeButton(
                            label = "Музыка",
                            icon = Icons.Rounded.MusicNote,
                            selected = settings.mediaMode == MediaControlMode.MUSIC,
                            accent = OledColors.AccentCyan,
                            modifier = Modifier.weight(1f),
                            onClick = { onSelectMediaMode(MediaControlMode.MUSIC) }
                        )
                        ProfileModeButton(
                            label = "Пульт",
                            icon = Icons.Rounded.TouchApp,
                            selected = settings.mediaMode == MediaControlMode.CUSTOM,
                            accent = OledColors.AccentEmerald,
                            modifier = Modifier.weight(1f),
                            onClick = { onSelectMediaMode(MediaControlMode.CUSTOM) }
                        )
                        ProfileModeButton(
                            label = "Слайды",
                            icon = Icons.Rounded.Slideshow,
                            selected = settings.mediaMode == MediaControlMode.SLIDES,
                            accent = OledColors.AccentViolet,
                            modifier = Modifier.weight(1f),
                            onClick = { onSelectMediaMode(MediaControlMode.SLIDES) }
                        )
                    }

                    val modeDesc = when (settings.mediaMode) {
                        MediaControlMode.MUSIC -> "Кнопки Музыки управляют плеером телефона. Найти телефон и Камера всё равно работают по твоим биндам ниже."
                        MediaControlMode.CUSTOM -> "Кастомный пульт активен: все 5 кнопок экрана Музыка выполняют назначенные действия, а статус пишется прямо на часы."
                        MediaControlMode.SLIDES -> "Режим кликера ПК (${settings.pcHost}:${settings.pcPort}): Next / Prev / Black / F5 / Esc."
                    }
                    Text(text = modeDesc, color = OledColors.TextSecondary, fontSize = 11.sp)

                    if (settings.mediaMode == MediaControlMode.CUSTOM) {
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    onUpdateSettings { it.copy(buttonBindings = utilityRemotePreset(it.buttonBindings)) }
                                },
                                border = BorderStroke(1.dp, OledColors.AccentEmerald.copy(alpha = 0.5f)),
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                            ) {
                                Text("Пресет: Умный пульт", color = OledColors.AccentEmerald, fontSize = 11.sp)
                            }
                            OutlinedButton(
                                onClick = {
                                    onUpdateSettings { it.copy(buttonBindings = podcastVideoPreset(it.buttonBindings)) }
                                },
                                border = BorderStroke(1.dp, OledColors.AccentCyan.copy(alpha = 0.5f)),
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                            ) {
                                Text("Пресет: Подкасты/Видео", color = OledColors.AccentCyan, fontSize = 11.sp)
                            }
                        }
                    }

                    if (runtime.lastCustomAction.isNotBlank()) {
                        Text(
                            text = "Последнее: ${runtime.lastCustomAction}",
                            color = OledColors.AccentCyan,
                            fontSize = 11.sp,
                            style = MonoTextStyle
                        )
                    }
                }
            }
        }

        item {
            Text(
                text = "Кнопки экрана «Музыка» (профиль Пульт)",
                color = OledColors.TextSecondary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(top = 4.dp)
            )
        }

        items(WatchButton.entries.filter { it.isMusicScreen }) { button ->
            val binding = settings.buttonBindings[button] ?: ButtonBinding(ButtonActionType.NONE)
            ButtonBindingCard(
                button = button,
                binding = binding,
                icon = buttonIcon(button),
                dimmed = settings.mediaMode != MediaControlMode.CUSTOM,
                statusNote = if (settings.mediaMode == MediaControlMode.MUSIC) {
                    "Сейчас работает штатный плеер (включите Пульт)"
                } else null,
                onEditClick = { editingButton = button },
                onTestClick = { onTestButton(button) }
            )
        }

        item {
            Text(
                text = "Отдельные кнопки часов (работают в любом профиле)",
                color = OledColors.TextSecondary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(top = 4.dp)
            )
        }

        items(WatchButton.entries.filter { !it.isMusicScreen }) { button ->
            val binding = settings.buttonBindings[button] ?: ButtonBinding(ButtonActionType.NONE)
            val cameraNote = when {
                button != WatchButton.CAMERA_SHUTTER -> null
                binding.action == ButtonActionType.NONE -> "Штатный спуск камеры телефона (HID)"
                !isAccessibilityEnabled -> "Нужен HID-перехват в Спец. возможностях (нажмите ниже)"
                else -> "HID-перехват активен"
            }
            ButtonBindingCard(
                button = button,
                binding = binding,
                icon = buttonIcon(button),
                dimmed = false,
                statusNote = cameraNote,
                onEditClick = { editingButton = button },
                onTestClick = { onTestButton(button) }
            )
        }

        item {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Telegram Bot и права для спец-кнопок",
                        color = OledColors.TextPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold
                    )

                    OledMiniInput(
                        label = "Telegram Bot Token (общий для кнопок Telegram)",
                        value = settings.tgBotToken,
                        onValueChange = { tok -> onUpdateSettings { it.copy(tgBotToken = tok) } }
                    )
                    OledMiniInput(
                        label = "Telegram Chat ID по умолчанию",
                        value = settings.tgChatId,
                        onValueChange = { id -> onUpdateSettings { it.copy(tgChatId = id) } }
                    )

                    HorizontalDivider(color = OledColors.BorderHairline)

                    ButtonPermRow(
                        title = "Спец. возможности (HID Камера / Скриншот)",
                        ok = isAccessibilityEnabled,
                        btnLabel = if (isAccessibilityEnabled) "Открыть" else "Включить",
                        onClick = { SystemProtectionHelper.openAccessibilitySettings(context) }
                    )
                    ButtonPermRow(
                        title = "Камера (быстрое фото с кнопки)",
                        ok = hasCameraPerm,
                        btnLabel = if (hasCameraPerm) "Выдано" else "Выдать",
                        onClick = { if (!hasCameraPerm) onRequestCameraPerm() }
                    )
                    ButtonPermRow(
                        title = "Не беспокоить (режим Без звука)",
                        ok = isDndPolicyGranted,
                        btnLabel = if (isDndPolicyGranted) "Открыть" else "Разрешить",
                        onClick = { SystemProtectionHelper.openDndPolicySettings(context) }
                    )
                }
            }
        }
    }

    val targetBtn = editingButton
    if (targetBtn != null) {
        val currentBinding = settings.buttonBindings[targetBtn] ?: ButtonBinding(ButtonActionType.NONE)
        ButtonEditorSheet(
            button = targetBtn,
            initial = currentBinding,
            onDismiss = { editingButton = null },
            onSave = { updated ->
                onUpdateSettings { s ->
                    val nextMap = s.buttonBindings.toMutableMap().apply {
                        this[targetBtn] = updated
                    }
                    s.copy(buttonBindings = nextMap)
                }
                editingButton = null
            }
        )
    }
}

@Composable
private fun ProfileModeButton(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    accent: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    OutlinedButton(
        onClick = onClick,
        border = BorderStroke(1.dp, if (selected) accent else OledColors.BorderHairline),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = if (selected) accent.copy(alpha = 0.18f) else Color.Transparent
        ),
        shape = RoundedCornerShape(12.dp),
        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp),
        modifier = modifier
    ) {
        Icon(icon, contentDescription = null, tint = if (selected) accent else OledColors.TextSecondary)
        Spacer(Modifier.width(4.dp))
        Text(
            text = label,
            color = if (selected) accent else OledColors.TextSecondary,
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun ButtonBindingCard(
    button: WatchButton,
    binding: ButtonBinding,
    icon: ImageVector,
    dimmed: Boolean,
    statusNote: String?,
    onEditClick: () -> Unit,
    onTestClick: () -> Unit
) {
    GlassCard(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onEditClick),
        borderColor = if (!dimmed && binding.action != ButtonActionType.NONE) OledColors.BorderActive else OledColors.BorderHairline
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier.weight(1f).padding(end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = OledColors.AccentCyan.copy(alpha = if (dimmed) 0.06f else 0.14f)
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = if (dimmed) OledColors.TextMuted else OledColors.AccentCyan,
                        modifier = Modifier.padding(8.dp)
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = button.title,
                        color = OledColors.TextPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = binding.shortDescription(),
                        color = if (binding.action == ButtonActionType.NONE) OledColors.TextMuted else OledColors.AccentEmerald,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = statusNote ?: button.protocolHint,
                        color = OledColors.TextMuted,
                        fontSize = 10.sp
                    )
                }
            }

            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                OutlinedButton(
                    onClick = onEditClick,
                    border = BorderStroke(1.dp, OledColors.BorderHairline),
                    shape = RoundedCornerShape(8.dp),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Text("Изменить", color = OledColors.TextPrimary, fontSize = 10.sp)
                }
                if (binding.action != ButtonActionType.NONE) {
                    OutlinedButton(
                        onClick = onTestClick,
                        border = BorderStroke(1.dp, OledColors.AccentCyan.copy(alpha = 0.45f)),
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Text("Тест", color = OledColors.AccentCyan, fontSize = 10.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun ButtonPermRow(
    title: String,
    ok: Boolean,
    btnLabel: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text(text = title, color = OledColors.TextPrimary, fontSize = 12.sp)
            Text(
                text = if (ok) "Готово" else "Требуется включение",
                color = if (ok) OledColors.AccentEmerald else OledColors.AccentAmber,
                fontSize = 10.sp
            )
        }
        OutlinedButton(
            onClick = onClick,
            border = BorderStroke(1.dp, if (ok) OledColors.BorderHairline else OledColors.AccentAmber.copy(alpha = 0.6f)),
            shape = RoundedCornerShape(8.dp),
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
        ) {
            Text(
                text = btnLabel,
                color = if (ok) OledColors.AccentCyan else OledColors.AccentAmber,
                fontSize = 11.sp
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun ButtonEditorSheet(
    button: WatchButton,
    initial: ButtonBinding,
    onDismiss: () -> Unit,
    onSave: (ButtonBinding) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var selectedCategory by remember { mutableStateOf(initial.action.category) }
    var selectedAction by remember { mutableStateOf(initial.action) }
    var paramIntText by remember { mutableStateOf(initial.paramInt.toString()) }
    var paramText by remember { mutableStateOf(initial.paramText) }
    var paramMethod by remember { mutableStateOf(initial.paramMethod) }
    var paramExtra by remember { mutableStateOf(initial.paramExtra) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Color(0xFF111116),
        contentColor = OledColors.TextPrimary
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "Настройка: ${button.title}",
                color = OledColors.TextPrimary,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold
            )

            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                ActionCategory.entries.forEach { cat ->
                    FilterChip(
                        selected = selectedCategory == cat,
                        onClick = { selectedCategory = cat },
                        label = { Text(cat.title, fontSize = 11.sp) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = OledColors.AccentCyan.copy(alpha = 0.22f),
                            selectedLabelColor = OledColors.AccentCyan
                        )
                    )
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                ButtonActionType.entries.filter { it.category == selectedCategory }.forEach { act ->
                    FilterChip(
                        selected = selectedAction == act,
                        onClick = {
                            selectedAction = act
                            if (act == ButtonActionType.TIMER_TOGGLE && (paramIntText.toIntOrNull() ?: 0) !in listOf(1, 5, 10, 25)) {
                                paramIntText = "5"
                            }
                            if ((act == ButtonActionType.MEDIA_SEEK_BACK || act == ButtonActionType.MEDIA_SEEK_FORWARD) &&
                                (paramIntText.toIntOrNull() ?: 0) <= 0
                            ) {
                                paramIntText = "15"
                            }
                            if (act == ButtonActionType.WEBHOOK_HTTP && paramMethod !in listOf("GET", "POST")) {
                                paramMethod = "POST"
                            }
                            if (act == ButtonActionType.ANDROID_INTENT && paramMethod !in listOf("BROADCAST", "ACTIVITY")) {
                                paramMethod = "BROADCAST"
                            }
                        },
                        label = { Text(act.label, fontSize = 11.sp) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = OledColors.AccentEmerald.copy(alpha = 0.22f),
                            selectedLabelColor = OledColors.AccentEmerald
                        )
                    )
                }
            }

            when (selectedAction) {
                ButtonActionType.TIMER_TOGGLE -> {
                    Text("Длительность таймера (минут)", color = OledColors.TextSecondary, fontSize = 11.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(1, 5, 10, 25).forEach { mins ->
                            FilterChip(
                                selected = paramIntText == mins.toString(),
                                onClick = { paramIntText = mins.toString() },
                                label = { Text("${mins}м", fontSize = 11.sp) }
                            )
                        }
                    }
                    OledMiniInput(
                        label = "Своё время (минуты)",
                        value = paramIntText,
                        keyboardType = KeyboardType.Number,
                        onValueChange = { paramIntText = it.filter { ch -> ch.isDigit() } }
                    )
                }

                ButtonActionType.MEDIA_SEEK_BACK, ButtonActionType.MEDIA_SEEK_FORWARD -> {
                    Text("Шаг перемотки (секунд)", color = OledColors.TextSecondary, fontSize = 11.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(5, 10, 15, 30, 60).forEach { sec ->
                            FilterChip(
                                selected = paramIntText == sec.toString(),
                                onClick = { paramIntText = sec.toString() },
                                label = { Text("${sec}с", fontSize = 11.sp) }
                            )
                        }
                    }
                }

                ButtonActionType.PC_CUSTOM_KEY -> {
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf("Space", "F5", "Esc", "Right", "Left", "Ctrl+Shift+M").forEach { combo ->
                            FilterChip(
                                selected = paramText.equals(combo, ignoreCase = true),
                                onClick = { paramText = combo },
                                label = { Text(combo, fontSize = 11.sp) }
                            )
                        }
                    }
                    OledMiniInput(
                        label = "Клавиша или комбинация (напр. Ctrl+Alt+P)",
                        value = paramText,
                        onValueChange = { paramText = it }
                    )
                }

                ButtonActionType.TELEGRAM_SEND -> {
                    OledMiniInput(
                        label = "Текст сообщения",
                        value = paramText,
                        onValueChange = { paramText = it }
                    )
                    OledMiniInput(
                        label = "Chat ID (пусто = из общих настроек)",
                        value = paramExtra,
                        onValueChange = { paramExtra = it }
                    )
                }

                ButtonActionType.WEBHOOK_HTTP -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("POST", "GET").forEach { m ->
                            FilterChip(
                                selected = paramMethod == m,
                                onClick = { paramMethod = m },
                                label = { Text(m, fontSize = 11.sp) }
                            )
                        }
                    }
                    OledMiniInput(
                        label = "Webhook URL (http://... или https://...)",
                        value = paramText,
                        onValueChange = { paramText = it }
                    )
                    if (paramMethod == "POST") {
                        OledMiniInput(
                            label = "JSON Body (опционально)",
                            value = paramExtra,
                            onValueChange = { paramExtra = it }
                        )
                    }
                }

                ButtonActionType.ANDROID_INTENT -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("BROADCAST", "ACTIVITY").forEach { m ->
                            FilterChip(
                                selected = paramMethod == m,
                                onClick = { paramMethod = m },
                                label = { Text(m, fontSize = 11.sp) }
                            )
                        }
                    }
                    OledMiniInput(
                        label = "Intent Action (пусто = запуск пакета ниже)",
                        value = paramText,
                        onValueChange = { paramText = it }
                    )
                    OledMiniInput(
                        label = "Package name (опционально, напр. com.whatsapp)",
                        value = paramExtra,
                        onValueChange = { paramExtra = it }
                    )
                }

                else -> Unit
            }

            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onDismiss,
                    border = BorderStroke(1.dp, OledColors.BorderHairline),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Отмена", color = OledColors.TextSecondary)
                }
                Button(
                    onClick = {
                        val fallbackInt = if (selectedAction == ButtonActionType.TIMER_TOGGLE) 5 else 15
                        onSave(
                            ButtonBinding(
                                action = selectedAction,
                                paramInt = paramIntText.toIntOrNull()?.coerceIn(1, 300) ?: fallbackInt,
                                paramText = paramText,
                                paramMethod = paramMethod,
                                paramExtra = paramExtra
                            )
                        )
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = OledColors.AccentCyan),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Сохранить", color = OledColors.BgBase, fontWeight = FontWeight.SemiBold)
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun OledMiniInput(
    label: String,
    value: String,
    keyboardType: KeyboardType = KeyboardType.Text,
    onValueChange: (String) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(text = label, color = OledColors.TextSecondary, fontSize = 11.sp)
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
            textStyle = MonoTextStyle.copy(fontSize = 12.sp, color = OledColors.TextPrimary),
            shape = RoundedCornerShape(10.dp),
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

private fun buttonIcon(button: WatchButton): ImageVector = when (button) {
    WatchButton.MUSIC_PREV -> Icons.Rounded.SkipPrevious
    WatchButton.MUSIC_PLAY_PAUSE -> Icons.Rounded.PlayArrow
    WatchButton.MUSIC_NEXT -> Icons.Rounded.SkipNext
    WatchButton.MUSIC_VOL_UP -> Icons.AutoMirrored.Rounded.VolumeUp
    WatchButton.MUSIC_VOL_DOWN -> Icons.AutoMirrored.Rounded.VolumeDown
    WatchButton.FIND_PHONE -> Icons.Rounded.PhonelinkRing
    WatchButton.CAMERA_SHUTTER -> Icons.Rounded.CameraAlt
}
