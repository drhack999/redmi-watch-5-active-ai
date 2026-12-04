package dev.slava.watchai.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.slava.watchai.audio.WatchAudioPlayer
import dev.slava.watchai.audio.WatchAudioStorage
import dev.slava.watchai.data.PacketLogEntry
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val logTimeFmt = SimpleDateFormat("HH:mm:ss.SSS", Locale.ROOT)

@Composable
fun DebugTab(
    logs: List<PacketLogEntry>,
    onClearLogs: () -> Unit
) {
    val context = LocalContext.current
    var selectedTag by remember { mutableStateOf("ALL") }
    var paused by remember { mutableStateOf(false) }
    var expandedId by remember { mutableStateOf<Long?>(null) }

    val player = remember { WatchAudioPlayer() }
    var isPlayingFormat by remember { mutableStateOf<String?>(null) }
    var playbackStatus by remember { mutableStateOf<String?>(null) }
    val audioInfo = remember(logs.size) { WatchAudioStorage.getInfo(context) }

    DisposableEffect(Unit) {
        onDispose {
            player.stop()
        }
    }

    fun startPlayback(file: File, formatLabel: String) {
        if (isPlayingFormat == formatLabel) {
            player.stop()
            isPlayingFormat = null
            playbackStatus = "Остановлено"
            return
        }
        isPlayingFormat = formatLabel
        playbackStatus = "Загрузка $formatLabel..."
        player.play(
            file = file,
            onPrepared = { durMs ->
                playbackStatus = "Воспроизведение $formatLabel (${durMs / 1000.0}с)"
            },
            onCompleted = {
                isPlayingFormat = null
                playbackStatus = "Воспроизведение завершено ($formatLabel)"
            },
            onError = { err ->
                isPlayingFormat = null
                playbackStatus = err
            }
        )
    }

    val snapshotLogs = remember(logs, paused) { logs }
    val filtered = remember(snapshotLogs, selectedTag) {
        if (selectedTag == "ALL") snapshotLogs else snapshotLogs.filter { it.tag == selectedTag }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Bluetooth Log (${filtered.size})",
                color = OledColors.TextPrimary,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold
            )
            Row {
                IconButton(onClick = { paused = !paused }) {
                    Icon(
                        if (paused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                        contentDescription = "Пауза",
                        tint = if (paused) OledColors.AccentAmber else OledColors.TextSecondary
                    )
                }
                IconButton(onClick = onClearLogs) {
                    Icon(Icons.Rounded.DeleteSweep, contentDescription = "Очистить", tint = OledColors.AccentRose)
                }
            }
        }

        GlassCard(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
            cornerRadius = 14.dp,
            contentPadding = 12.dp
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val wav = audioInfo.wavFile
                val ogg = audioInfo.oggFile
                val summaryText = when {
                    wav != null && ogg != null -> "Последняя запись: WAV ${wav.length()} Б, OGG ${ogg.length()} Б"
                    wav != null -> "Последняя запись: WAV ${wav.length()} Б"
                    ogg != null -> "Последняя запись: OGG ${ogg.length()} Б"
                    else -> "Аудио с часов пока не записано"
                }
                Text(
                    text = summaryText,
                    color = OledColors.TextSecondary,
                    fontSize = 12.sp
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val primaryFile = wav ?: ogg
                    val primaryLabel = if (wav != null) "WAV" else "OGG"
                    Button(
                        onClick = {
                            val latest = WatchAudioStorage.getInfo(context)
                            val target = latest.wavFile ?: latest.oggFile
                            if (target != null) {
                                startPlayback(target, if (latest.wavFile != null) "WAV" else "OGG")
                            }
                        },
                        enabled = primaryFile != null,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (isPlayingFormat == primaryLabel) OledColors.AccentRose else OledColors.AccentCyan
                        ),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = if (isPlayingFormat == primaryLabel) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                            contentDescription = null,
                            tint = OledColors.BgBase
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = if (isPlayingFormat == primaryLabel) "Стоп" else "Прослушать последнее аудио с часов",
                            color = OledColors.BgBase,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    if (wav != null && ogg != null) {
                        OutlinedButton(
                            onClick = { startPlayback(ogg, "OGG") },
                            border = BorderStroke(
                                1.dp,
                                if (isPlayingFormat == "OGG") OledColors.AccentRose else OledColors.BorderActive
                            ),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text(
                                text = if (isPlayingFormat == "OGG") "Стоп OGG" else "OGG",
                                color = if (isPlayingFormat == "OGG") OledColors.AccentRose else OledColors.AccentCyan,
                                fontSize = 12.sp
                            )
                        }
                    }
                }
                if (playbackStatus != null) {
                    Text(
                        text = playbackStatus!!,
                        color = OledColors.AccentEmerald,
                        fontSize = 11.sp,
                        style = MonoTextStyle
                    )
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf("ALL", "WF", "AI", "ALEXA", "SLIDES", "WEATHER", "CH3", "TTS", "AUTH", "FIND", "MUSIC", "NOTIF", "SYS").forEach { tag ->
                FilterChip(
                    selected = selectedTag == tag,
                    onClick = { selectedTag = tag },
                    label = { Text(tag, fontSize = 11.sp, style = MonoTextStyle) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = OledColors.AccentCyan.copy(alpha = 0.2f),
                        selectedLabelColor = OledColors.AccentCyan
                    )
                )
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            items(filtered, key = { it.id }) { item ->
                val dirColor = when (item.dir) {
                    "TX" -> OledColors.AccentCyan
                    "RX" -> OledColors.AccentEmerald
                    else -> OledColors.AccentAmber
                }
                GlassCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            expandedId = if (expandedId == item.id) null else item.id
                        },
                    cornerRadius = 12.dp,
                    contentPadding = 10.dp
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(item.dir, color = dirColor, fontSize = 11.sp, fontWeight = FontWeight.Bold, style = MonoTextStyle)
                                Text("[${item.tag}]", color = OledColors.AccentViolet, fontSize = 11.sp, style = MonoTextStyle)
                            }
                            Text(logTimeFmt.format(Date(item.timestampMs)), color = OledColors.TextMuted, fontSize = 10.sp, style = MonoTextStyle)
                        }
                        Text(
                            text = item.summary,
                            color = OledColors.TextPrimary,
                            fontSize = 12.sp,
                            style = MonoTextStyle
                        )
                        if (expandedId == item.id && item.rawHex.isNotEmpty()) {
                            SelectionContainer {
                                Text(
                                    text = item.rawHex,
                                    color = OledColors.TextSecondary,
                                    fontSize = 10.sp,
                                    style = MonoTextStyle
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
