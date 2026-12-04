package dev.slava.watchai.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Watch
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.slava.watchai.data.ChatEntry
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val timeFmt = SimpleDateFormat("dd.MM HH:mm:ss", Locale.ROOT)

@Composable
fun HistoryTab(
    history: List<ChatEntry>,
    onClearHistory: () -> Unit,
    onResendToWatch: (String) -> Unit
) {
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "История диалогов (${history.size})",
                color = OledColors.TextPrimary,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold
            )
            if (history.isNotEmpty()) {
                TextButton(onClick = onClearHistory) {
                    Icon(Icons.Rounded.DeleteOutline, contentDescription = null, tint = OledColors.AccentRose)
                    Text("Очистить", color = OledColors.AccentRose, fontSize = 12.sp)
                }
            }
        }

        if (history.isEmpty()) {
            GlassCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
            ) {
                Text(
                    text = "Пока нет диалогов. Откройте Alexa на часах (или нажмите «Найти телефон» в режиме Плана Б), чтобы задать первый вопрос.",
                    color = OledColors.TextSecondary,
                    fontSize = 13.sp
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(history, key = { it.id }) { entry ->
                    ChatEntryCard(entry = entry, onResendToWatch = { onResendToWatch(entry.assistantText) })
                }
            }
        }
    }
}

@Composable
fun ChatEntryCard(
    entry: ChatEntry,
    onResendToWatch: () -> Unit
) {
    val clipboard = LocalClipboardManager.current
    GlassCard(modifier = Modifier.fillMaxWidth(), contentPadding = 14.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    StatusPill(text = entry.source, color = OledColors.AccentCyan)
                    if (entry.providerName.isNotBlank()) {
                        StatusPill(text = entry.providerName, color = OledColors.AccentViolet)
                    }
                }
                Text(
                    text = timeFmt.format(Date(entry.timestampMs)),
                    color = OledColors.TextMuted,
                    fontSize = 11.sp,
                    style = MonoTextStyle
                )
            }

            Text(
                text = entry.userText,
                color = OledColors.TextPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium
            )

            if (entry.error != null) {
                Text(
                    text = "Ошибка: ${entry.error}",
                    color = OledColors.AccentRose,
                    fontSize = 12.sp
                )
            } else {
                Text(
                    text = entry.assistantText,
                    color = OledColors.TextSecondary,
                    fontSize = 13.sp,
                    lineHeight = 18.sp
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = buildString {
                        if (entry.audioDurationMs > 0) append("${entry.audioDurationMs / 1000.0}с аудио • ")
                        if (entry.latencyMs > 0) append("${entry.latencyMs} мс")
                    },
                    color = OledColors.TextMuted,
                    fontSize = 11.sp,
                    style = MonoTextStyle
                )
                Row {
                    if (entry.assistantText.isNotBlank()) {
                        IconButton(onClick = { clipboard.setText(AnnotatedString(entry.assistantText)) }) {
                            Icon(Icons.Rounded.ContentCopy, contentDescription = "Копировать", tint = OledColors.TextSecondary)
                        }
                        IconButton(onClick = onResendToWatch) {
                            Icon(Icons.Rounded.Watch, contentDescription = "Отправить на часы", tint = OledColors.AccentCyan)
                        }
                    }
                }
            }
        }
    }
}
