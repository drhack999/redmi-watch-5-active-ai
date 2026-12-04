package dev.slava.watchai.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Slideshow
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.slava.watchai.data.AppSettings
import dev.slava.watchai.data.AssistantPhase
import dev.slava.watchai.data.ChatEntry
import dev.slava.watchai.data.MediaControlMode
import dev.slava.watchai.data.WatchRuntimeState
import dev.slava.watchai.util.SystemProtectionHelper

@Composable
fun AssistantTab(
    settings: AppSettings,
    runtime: WatchRuntimeState,
    history: List<ChatEntry>,
    hasBtPermissions: Boolean,
    isIgnoringBatteryOpt: Boolean = true,
    onRequestPermissions: () -> Unit,
    onConnectClick: () -> Unit,
    onDisconnectClick: () -> Unit,
    onSendTextPrompt: (String) -> Unit,
    onSendTestAlexa: (String) -> Unit,
    onSelectMediaMode: (MediaControlMode) -> Unit,
    onTestPcClick: () -> Unit
) {
    val context = LocalContext.current
    var quickPrompt by remember { mutableStateOf("") }
    val isConnected = runtime.phase != AssistantPhase.DISCONNECTED && runtime.phase != AssistantPhase.CONNECTING

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            GlassCard(
                modifier = Modifier.fillMaxWidth(),
                borderColor = if (isConnected) OledColors.BorderActive else OledColors.BorderHairline
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = settings.watchName.ifBlank { "Redmi Watch 5 Active" },
                                color = OledColors.TextPrimary,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = buildString {
                                    append(settings.watchMac)
                                    if (runtime.firmware.isNotBlank()) append(" • v${runtime.firmware}")
                                },
                                color = OledColors.TextSecondary,
                                fontSize = 12.sp,
                                style = MonoTextStyle
                            )
                        }

                        if (runtime.batteryPercent != null) {
                            StatusPill(
                                text = "${runtime.batteryPercent}%",
                                color = OledColors.AccentEmerald
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val pillColor = when (runtime.phase) {
                            AssistantPhase.DISCONNECTED -> OledColors.TextMuted
                            AssistantPhase.CONNECTING -> OledColors.AccentAmber
                            AssistantPhase.READY -> OledColors.AccentCyan
                            AssistantPhase.LISTENING -> OledColors.AccentEmerald
                            AssistantPhase.THINKING -> OledColors.AccentViolet
                            AssistantPhase.SPEAKING -> OledColors.AccentCyan
                        }
                        StatusPill(text = runtime.phase.label, color = pillColor)
                        StatusPill(text = settings.provider.displayName, color = OledColors.AccentViolet)
                    }

                    Text(
                        text = runtime.statusDetail,
                        color = OledColors.TextSecondary,
                        fontSize = 12.sp
                    )

                    if (!hasBtPermissions) {
                        Button(
                            onClick = onRequestPermissions,
                            colors = ButtonDefaults.buttonColors(containerColor = OledColors.AccentAmber),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Выдать права Bluetooth и микрофона", color = OledColors.BgBase, fontWeight = FontWeight.SemiBold)
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = if (isConnected) onDisconnectClick else onConnectClick,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (isConnected) Color(0xFF27272A) else OledColors.AccentCyan
                                ),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = if (isConnected) Icons.Rounded.Refresh else Icons.Rounded.Bluetooth,
                                    contentDescription = null,
                                    tint = if (isConnected) OledColors.TextPrimary else OledColors.BgBase
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = if (isConnected) "Отключить" else "Подключить часы",
                                    color = if (isConnected) OledColors.TextPrimary else OledColors.BgBase,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }

                            if (isConnected) {
                                OutlinedButton(
                                    onClick = { onSendTestAlexa("Привет, тест 123") },
                                    border = BorderStroke(1.dp, OledColors.BorderActive),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Text("Тест экрана", color = OledColors.AccentCyan, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
            }
        }

        if (!isIgnoringBatteryOpt) {
            item {
                GlassCard(
                    modifier = Modifier.fillMaxWidth(),
                    borderColor = OledColors.AccentAmber.copy(alpha = 0.55f)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "Фоновая защита HyperOS не настроена",
                            color = OledColors.AccentAmber,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Снимите ограничение батареи и включите Автозапуск, чтобы HyperOS не убивала Bluetooth-связь в фоне.",
                            color = OledColors.TextSecondary,
                            fontSize = 11.sp
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = { SystemProtectionHelper.openIgnoreBatteryOptimizations(context) },
                                border = BorderStroke(1.dp, OledColors.AccentAmber.copy(alpha = 0.6f)),
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Text("Батарея: Без огранич.", color = OledColors.AccentAmber, fontSize = 11.sp)
                            }
                            OutlinedButton(
                                onClick = { SystemProtectionHelper.openXiaomiAutoStart(context) },
                                border = BorderStroke(1.dp, OledColors.BorderHairline),
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Text("Автозапуск", color = OledColors.TextPrimary, fontSize = 11.sp)
                            }
                        }
                    }
                }
            }
        }

        item {
            GlassCard(
                modifier = Modifier.fillMaxWidth(),
                borderColor = when (settings.mediaMode) {
                    MediaControlMode.SLIDES -> OledColors.AccentViolet.copy(alpha = 0.65f)
                    MediaControlMode.CUSTOM -> OledColors.AccentEmerald.copy(alpha = 0.65f)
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
                            text = "Экран «Музыка» на часах",
                            color = OledColors.TextPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        StatusPill(
                            text = settings.mediaMode.shortLabel,
                            color = when (settings.mediaMode) {
                                MediaControlMode.SLIDES -> OledColors.AccentViolet
                                MediaControlMode.CUSTOM -> OledColors.AccentEmerald
                                MediaControlMode.MUSIC -> OledColors.AccentCyan
                            }
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        val musicSelected = settings.mediaMode == MediaControlMode.MUSIC
                        val customSelected = settings.mediaMode == MediaControlMode.CUSTOM
                        val slidesSelected = settings.mediaMode == MediaControlMode.SLIDES

                        OutlinedButton(
                            onClick = { onSelectMediaMode(MediaControlMode.MUSIC) },
                            border = BorderStroke(
                                1.dp,
                                if (musicSelected) OledColors.AccentCyan else OledColors.BorderHairline
                            ),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = if (musicSelected) OledColors.AccentCyan.copy(alpha = 0.16f) else Color.Transparent
                            ),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                Icons.Rounded.MusicNote,
                                contentDescription = null,
                                tint = if (musicSelected) OledColors.AccentCyan else OledColors.TextSecondary
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = "Музыка",
                                color = if (musicSelected) OledColors.AccentCyan else OledColors.TextSecondary,
                                fontSize = 11.sp,
                                maxLines = 1,
                                fontWeight = if (musicSelected) FontWeight.SemiBold else FontWeight.Normal
                            )
                        }

                        OutlinedButton(
                            onClick = { onSelectMediaMode(MediaControlMode.CUSTOM) },
                            border = BorderStroke(
                                1.dp,
                                if (customSelected) OledColors.AccentEmerald else OledColors.BorderHairline
                            ),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = if (customSelected) OledColors.AccentEmerald.copy(alpha = 0.18f) else Color.Transparent
                            ),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                Icons.Rounded.TouchApp,
                                contentDescription = null,
                                tint = if (customSelected) OledColors.AccentEmerald else OledColors.TextSecondary
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = "Пульт",
                                color = if (customSelected) OledColors.AccentEmerald else OledColors.TextSecondary,
                                fontSize = 11.sp,
                                maxLines = 1,
                                fontWeight = if (customSelected) FontWeight.SemiBold else FontWeight.Normal
                            )
                        }

                        OutlinedButton(
                            onClick = { onSelectMediaMode(MediaControlMode.SLIDES) },
                            border = BorderStroke(
                                1.dp,
                                if (slidesSelected) OledColors.AccentViolet else OledColors.BorderHairline
                            ),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = if (slidesSelected) OledColors.AccentViolet.copy(alpha = 0.18f) else Color.Transparent
                            ),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                Icons.Rounded.Slideshow,
                                contentDescription = null,
                                tint = if (slidesSelected) OledColors.AccentViolet else OledColors.TextSecondary
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = "Слайды",
                                color = if (slidesSelected) OledColors.AccentViolet else OledColors.TextSecondary,
                                fontSize = 11.sp,
                                maxLines = 1,
                                fontWeight = if (slidesSelected) FontWeight.SemiBold else FontWeight.Normal
                            )
                        }
                    }

                    if (settings.mediaMode == MediaControlMode.CUSTOM) {
                        val timerNote = runtime.activeTimerRemainingSec?.let { rem ->
                            " | Таймер %02d:%02d".format(rem / 60, rem % 60)
                        }.orEmpty()
                        Text(
                            text = (runtime.lastCustomAction.ifBlank { "Активен кастомный пульт (см. вкладку Кнопки)" }) + timerNote,
                            color = OledColors.AccentEmerald,
                            fontSize = 11.sp,
                            style = MonoTextStyle
                        )
                    }

                    if (settings.mediaMode == MediaControlMode.SLIDES) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "ПК: ${settings.pcHost}:${settings.pcPort}",
                                    color = OledColors.TextSecondary,
                                    fontSize = 11.sp,
                                    style = MonoTextStyle
                                )
                                Text(
                                    text = runtime.lastSlideAction.ifBlank { "Нажмите Next / Prev / Play на часах" },
                                    color = OledColors.AccentEmerald,
                                    fontSize = 11.sp
                                )
                            }
                            OutlinedButton(
                                onClick = onTestPcClick,
                                border = BorderStroke(1.dp, OledColors.BorderActive),
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Text("Тест ПК", color = OledColors.AccentCyan, fontSize = 11.sp)
                            }
                        }
                    }
                }
            }
        }

        item {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    AiStateOrb(
                        phase = runtime.phase,
                        rmsLevel = runtime.activeRmsLevel
                    )
                    Text(
                        text = when (runtime.phase) {
                            AssistantPhase.LISTENING -> "Идет запись голоса с часов..."
                            AssistantPhase.THINKING -> "Обработка нейросетью (${settings.model})..."
                            AssistantPhase.SPEAKING -> "Озвучивание и отправка на экран..."
                            AssistantPhase.READY -> "Нажмите Alexa на часах (${settings.triggerMode.label})"
                            else -> "Ожидание подключения часов"
                        },
                        color = OledColors.TextSecondary,
                        fontSize = 13.sp
                    )

                    if (settings.passThroughMusic && runtime.currentMusicTitle.isNotBlank()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                Icons.Rounded.MusicNote,
                                contentDescription = null,
                                tint = OledColors.TextMuted
                            )
                            Text(
                                text = "${runtime.currentMusicTitle} - ${runtime.currentMusicArtist}".trimEnd('-', ' '),
                                color = OledColors.TextMuted,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }

        item {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Быстрый запрос с телефона на экран часов",
                        color = OledColors.TextSecondary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = quickPrompt,
                            onValueChange = { quickPrompt = it },
                            placeholder = { Text("Спросить нейросеть...", color = OledColors.TextMuted, fontSize = 13.sp) },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(14.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = OledColors.TextPrimary,
                                unfocusedTextColor = OledColors.TextPrimary,
                                focusedBorderColor = OledColors.AccentCyan,
                                unfocusedBorderColor = OledColors.BorderHairline,
                                focusedContainerColor = Color(0xFF0C0C0F),
                                unfocusedContainerColor = Color(0xFF0C0C0F)
                            )
                        )
                        IconButton(
                            onClick = {
                                val text = quickPrompt.trim()
                                if (text.isNotEmpty()) {
                                    quickPrompt = ""
                                    onSendTextPrompt(text)
                                }
                            }
                        ) {
                            Icon(
                                Icons.AutoMirrored.Rounded.Send,
                                contentDescription = "Отправить",
                                tint = OledColors.AccentCyan
                            )
                        }
                    }
                }
            }
        }

        if (history.isNotEmpty()) {
            item {
                Text(
                    text = "ПОСЛЕДНИЕ ДИАЛОГИ",
                    color = OledColors.TextMuted,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
            }
            items(history.take(3), key = { it.id }) { entry ->
                ChatEntryCard(entry = entry, onResendToWatch = { onSendTestAlexa(entry.assistantText) })
            }
        }
    }
}
