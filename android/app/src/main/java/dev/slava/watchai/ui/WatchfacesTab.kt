package dev.slava.watchai.ui

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.FileOpen
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.material.icons.rounded.Watch
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.slava.watchai.data.AppSettings
import dev.slava.watchai.data.AssistantPhase
import dev.slava.watchai.data.WatchRuntimeState
import dev.slava.watchai.protocol.ParsedWatchface
import dev.slava.watchai.protocol.WatchfacePackageParser

private data class PickedWatchfaceFile(
    val fileName: String,
    val rawBytes: ByteArray,
    val parsed: ParsedWatchface?,
    val parseError: String?
)

@Composable
fun WatchfacesTab(
    settings: AppSettings,
    runtime: WatchRuntimeState,
    onInstallNothingV1: () -> Unit,
    onInstallCustomFile: (ByteArray, String) -> Unit,
    onRefreshList: () -> Unit,
    onSetActiveWatchface: (String) -> Unit,
    onDeleteWatchface: (String) -> Unit,
    onSyncWeatherNow: () -> Unit
) {
    val context = LocalContext.current
    val isConnected = runtime.phase != AssistantPhase.DISCONNECTED && runtime.phase != AssistantPhase.CONNECTING

    val previewBitmap = remember {
        runCatching {
            context.assets.open("watchfaces/preview_v1.png").use { stream ->
                BitmapFactory.decodeStream(stream)?.asImageBitmap()
            }
        }.getOrNull()
    }

    var pickedFile by remember { mutableStateOf<PickedWatchfaceFile?>(null) }

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            val fileName = resolveFileName(context, uri)
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: throw IllegalStateException("Не удалось прочитать файл")
            val res = WatchfacePackageParser.parse(bytes, fileName)
            pickedFile = PickedWatchfaceFile(
                fileName = fileName,
                rawBytes = bytes,
                parsed = res.getOrNull(),
                parseError = res.exceptionOrNull()?.message
            )
        }.onFailure { err ->
            pickedFile = PickedWatchfaceFile(
                fileName = "unknown",
                rawBytes = ByteArray(0),
                parsed = null,
                parseError = err.message ?: "Ошибка чтения файла"
            )
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (runtime.watchfaceUploadActive || runtime.watchfaceUploadStatus.isNotBlank()) {
            item {
                val isError = runtime.watchfaceUploadStatus.startsWith("Ошибка")
                val barColor = when {
                    isError -> OledColors.AccentRose
                    runtime.watchfaceUploadProgress >= 100 -> OledColors.AccentEmerald
                    else -> OledColors.AccentCyan
                }
                GlassCard(
                    modifier = Modifier.fillMaxWidth(),
                    borderColor = barColor.copy(alpha = 0.65f)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            SelectionContainer(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = runtime.watchfaceUploadStatus.ifBlank { "Загрузка циферблата..." },
                                    color = barColor,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            if (runtime.watchfaceUploadActive || runtime.watchfaceUploadProgress > 0) {
                                Text(
                                    text = "${runtime.watchfaceUploadProgress}%",
                                    color = barColor,
                                    fontSize = 12.sp,
                                    style = MonoTextStyle
                                )
                            }
                        }
                        if (runtime.watchfaceUploadActive) {
                            LinearProgressIndicator(
                                progress = { (runtime.watchfaceUploadProgress / 100f).coerceIn(0f, 1f) },
                                color = barColor,
                                trackColor = Color(0xFF27272F),
                                modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(4.dp))
                            )
                        }
                    }
                }
            }
        }

        item {
            GlassCard(
                modifier = Modifier.fillMaxWidth(),
                borderColor = OledColors.BorderActive
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "NothingRus V1 (320x385)",
                            color = OledColors.TextPrimary,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        StatusPill(text = "EasyFace v4.51", color = OledColors.AccentEmerald)
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (previewBitmap != null) {
                            Image(
                                bitmap = previewBitmap,
                                contentDescription = "Превью NothingRus V1",
                                contentScale = ContentScale.Fit,
                                filterQuality = FilterQuality.None,
                                modifier = Modifier
                                    .width(108.dp)
                                    .height(130.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(Color.Black)
                                    .border(1.dp, OledColors.BorderActive, RoundedCornerShape(14.dp))
                            )
                        }
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = "Собрано под Redmi Watch 5 Active",
                                color = OledColors.TextPrimary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = "ID: 167210065 | 71.5 КБ | 5A A5 34 12",
                                color = OledColors.TextMuted,
                                fontSize = 10.sp,
                                style = MonoTextStyle
                            )
                            Text(
                                text = "24ч время, русские дни недели (ПН-ВС), батарея %, шаги/км/ккал, температура и иконка неба.",
                                color = OledColors.TextSecondary,
                                fontSize = 11.sp
                            )
                            if (settings.weatherSyncEnabled && runtime.lastWeatherSummary.isNotBlank()) {
                                Text(
                                    text = "Погода: ${runtime.lastWeatherSummary}",
                                    color = OledColors.AccentCyan,
                                    fontSize = 10.sp,
                                    style = MonoTextStyle
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = onInstallNothingV1,
                            enabled = isConnected && !runtime.watchfaceUploadActive,
                            colors = ButtonDefaults.buttonColors(containerColor = OledColors.AccentCyan),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Rounded.Upload, contentDescription = null, tint = OledColors.BgBase)
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = if (isConnected) "Установить на часы" else "Подключите часы",
                                color = OledColors.BgBase,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 12.sp
                            )
                        }
                        OutlinedButton(
                            onClick = onSyncWeatherNow,
                            enabled = isConnected,
                            border = BorderStroke(1.dp, OledColors.BorderHairline),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("Погода", color = OledColors.AccentCyan, fontSize = 12.sp)
                        }
                    }
                }
            }
        }

        item {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Свой файл (.bin / .face / .mwz)",
                        color = OledColors.TextPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "Заливка напрямую через активное SPP V2 соединение. Выбирайте файлы строго под Redmi Watch 5 Active (320x385).",
                        color = OledColors.TextSecondary,
                        fontSize = 11.sp
                    )

                    OutlinedButton(
                        onClick = { filePicker.launch(arrayOf("*/*")) },
                        enabled = !runtime.watchfaceUploadActive,
                        border = BorderStroke(1.dp, OledColors.BorderActive),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Rounded.FileOpen, contentDescription = null, tint = OledColors.AccentCyan)
                        Spacer(Modifier.width(8.dp))
                        Text("Выбрать .bin / .face с телефона", color = OledColors.AccentCyan, fontSize = 12.sp)
                    }

                    val picked = pickedFile
                    if (picked != null) {
                        if (picked.parseError != null || picked.parsed == null) {
                            Text(
                                text = "Файл ${picked.fileName}: ${picked.parseError ?: "ошибка разбора"}",
                                color = OledColors.AccentRose,
                                fontSize = 11.sp
                            )
                        } else {
                            val p = picked.parsed
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = "${p.name} (${picked.fileName})",
                                    color = OledColors.TextPrimary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium
                                )
                                Text(
                                    text = "ID: ${p.id} | ${(p.bytes.size / 1024.0).let { "%.1f".format(it) }} КБ | ${p.magicHex}",
                                    color = if (p.isGen2Magic) OledColors.AccentEmerald else OledColors.AccentAmber,
                                    fontSize = 11.sp,
                                    style = MonoTextStyle
                                )
                                if (!p.isGen2Magic) {
                                    Text(
                                        text = "Заголовок отличается от Gen2 (5A A5 34 12). Убедитесь, что файл для Watch 5 Active.",
                                        color = OledColors.AccentAmber,
                                        fontSize = 11.sp
                                    )
                                }
                                Button(
                                    onClick = { onInstallCustomFile(picked.rawBytes, picked.fileName) },
                                    enabled = isConnected && !runtime.watchfaceUploadActive,
                                    colors = ButtonDefaults.buttonColors(containerColor = OledColors.AccentEmerald),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text("Прошить ${p.name}", color = OledColors.BgBase, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Установленные на часах (${runtime.watchfaces.size})",
                    color = OledColors.TextSecondary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
                OutlinedButton(
                    onClick = onRefreshList,
                    enabled = isConnected && !runtime.watchfaceUploadActive,
                    border = BorderStroke(1.dp, OledColors.BorderHairline),
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Icon(Icons.Rounded.Refresh, contentDescription = null, tint = OledColors.AccentCyan, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Обновить", color = OledColors.AccentCyan, fontSize = 11.sp)
                }
            }
        }

        if (runtime.watchfaces.isEmpty()) {
            item {
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(Icons.Rounded.Watch, contentDescription = null, tint = OledColors.TextMuted)
                        Text(
                            text = if (isConnected) "Список пуст. Нажмите «Обновить»." else "Подключите часы для просмотра тем.",
                            color = OledColors.TextMuted,
                            fontSize = 12.sp
                        )
                    }
                }
            }
        } else {
            items(runtime.watchfaces, key = { it.id }) { wf ->
                GlassCard(
                    modifier = Modifier.fillMaxWidth(),
                    borderColor = if (wf.active) OledColors.AccentEmerald.copy(alpha = 0.6f) else OledColors.BorderHairline
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(
                                text = wf.name,
                                color = OledColors.TextPrimary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "ID: ${wf.id}" + if (!wf.canDelete) " | системный" else "",
                                color = OledColors.TextMuted,
                                fontSize = 10.sp,
                                style = MonoTextStyle
                            )
                        }

                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (wf.active) {
                                StatusPill(text = "Активен", color = OledColors.AccentEmerald)
                            } else {
                                OutlinedButton(
                                    onClick = { onSetActiveWatchface(wf.id) },
                                    enabled = isConnected && !runtime.watchfaceUploadActive,
                                    border = BorderStroke(1.dp, OledColors.BorderActive),
                                    shape = RoundedCornerShape(8.dp),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                ) {
                                    Text("Выбрать", color = OledColors.AccentCyan, fontSize = 11.sp)
                                }
                                if (wf.canDelete) {
                                    IconButton(
                                        onClick = { onDeleteWatchface(wf.id) },
                                        enabled = isConnected && !runtime.watchfaceUploadActive
                                    ) {
                                        Icon(Icons.Rounded.DeleteOutline, contentDescription = "Удалить", tint = OledColors.AccentRose)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun resolveFileName(context: Context, uri: Uri): String {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) {
            val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0) {
                val n = c.getString(idx)
                if (!n.isNullOrBlank()) return n
            }
        }
    }
    return uri.lastPathSegment?.substringAfterLast('/') ?: "watchface.bin"
}
