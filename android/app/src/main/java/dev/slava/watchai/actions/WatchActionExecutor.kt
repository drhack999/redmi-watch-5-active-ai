package dev.slava.watchai.actions

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import dev.slava.watchai.data.AppSettings
import dev.slava.watchai.data.AppStore
import dev.slava.watchai.data.ButtonActionType
import dev.slava.watchai.data.ButtonBinding
import dev.slava.watchai.data.WatchButton
import dev.slava.watchai.presenter.PcPresenterClient
import dev.slava.watchai.service.WatchHidAccessibilityService
import dev.slava.watchai.service.WatchMediaListenerService
import dev.slava.watchai.ui.QuickSnapActivity
import dev.slava.watchai.util.SystemProtectionHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

data class ActionOutcome(
    val watchTitle: String,
    val detailLog: String,
    val needDelayedReset: Boolean = true
)

class WatchActionExecutor(
    private val context: Context,
    private val store: AppStore,
    private val onRequestMicrophoneElevation: ((Boolean) -> Unit)? = null
) {
    private val http = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()

    private val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
    private var torchCameraId: String? = null
    @Volatile
    private var torchEnabled = false

    private var voiceRecorder: MediaRecorder? = null
    private var voiceMemoUri: Uri? = null
    private var voiceMemoFile: File? = null

    private var ringPlayer: MediaPlayer? = null

    private val torchCallback = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
            if (cameraId == torchCameraId || torchCameraId == null) {
                torchEnabled = enabled
                store.updateRuntime { it.copy(flashlightOn = enabled) }
            }
        }
    }

    init {
        torchCameraId = findFlashCameraId()
        runCatching {
            cameraManager?.registerTorchCallback(torchCallback, Handler(Looper.getMainLooper()))
        }
    }

    fun release() {
        runCatching { cameraManager?.unregisterTorchCallback(torchCallback) }
        stopVoiceMemoInternal(save = true)
        stopClassicFindPhone()
    }

    suspend fun execute(
        button: WatchButton,
        binding: ButtonBinding,
        settings: AppSettings,
        onGeminiVoice: () -> Unit,
        onTimerToggle: (Int) -> ActionOutcome
    ): ActionOutcome {
        return when (binding.action) {
            ButtonActionType.NONE -> ActionOutcome(
                watchTitle = "PULT: READY",
                detailLog = "Кнопка ${button.title}: без действия",
                needDelayedReset = false
            )

            ButtonActionType.GEMINI_VOICE -> {
                onGeminiVoice()
                ActionOutcome(
                    watchTitle = "AI LISTEN...",
                    detailLog = "Запуск голосового ИИ с кнопки ${button.title}"
                )
            }

            ButtonActionType.MEDIA_PLAY_PAUSE -> {
                val playing = WatchMediaListenerService.togglePlayPause(context)
                ActionOutcome(
                    watchTitle = if (playing) "MEDIA: PLAY" else "MEDIA: PAUSE",
                    detailLog = if (playing) "Медиа: воспроизведение" else "Медиа: пауза"
                )
            }

            ButtonActionType.MEDIA_NEXT -> {
                WatchMediaListenerService.skipNext(context)
                ActionOutcome("MEDIA: NEXT >>", "Медиа: следующий трек")
            }

            ButtonActionType.MEDIA_PREV -> {
                WatchMediaListenerService.skipPrev(context)
                ActionOutcome("<< MEDIA PREV", "Медиа: предыдущий трек")
            }

            ButtonActionType.MEDIA_SEEK_BACK -> {
                val sec = binding.paramInt.coerceIn(1, 300)
                WatchMediaListenerService.seekBySeconds(context, -sec)
                ActionOutcome("<< SEEK -${sec}S", "Перемотка назад на ${sec}с")
            }

            ButtonActionType.MEDIA_SEEK_FORWARD -> {
                val sec = binding.paramInt.coerceIn(1, 300)
                WatchMediaListenerService.seekBySeconds(context, sec)
                ActionOutcome("SEEK +${sec}S >>", "Перемотка вперёд на ${sec}с")
            }

            ButtonActionType.VOLUME_UP -> {
                val pct = WatchMediaListenerService.adjustVolumeStep(context, raise = true, showUi = true)
                ActionOutcome("VOL + ($pct%)", "Громкость + -> $pct%")
            }

            ButtonActionType.VOLUME_DOWN -> {
                val pct = WatchMediaListenerService.adjustVolumeStep(context, raise = false, showUi = true)
                ActionOutcome("VOL - ($pct%)", "Громкость - -> $pct%")
            }

            ButtonActionType.FLASHLIGHT_TOGGLE -> toggleFlashlight()

            ButtonActionType.RINGER_MODE_CYCLE -> cycleRingerMode()

            ButtonActionType.TAKE_PHOTO -> triggerQuickPhoto()

            ButtonActionType.TAKE_SCREENSHOT -> triggerScreenshot()

            ButtonActionType.VOICE_MEMO_TOGGLE -> toggleVoiceMemo()

            ButtonActionType.TIMER_TOGGLE -> {
                val mins = binding.paramInt.coerceIn(1, 240)
                onTimerToggle(mins)
            }

            ButtonActionType.PC_NEXT_SLIDE -> sendPcCommand(settings.pcHost, settings.pcPort, "next")
            ButtonActionType.PC_PREV_SLIDE -> sendPcCommand(settings.pcHost, settings.pcPort, "prev")
            ButtonActionType.PC_START_F5 -> sendPcCommand(settings.pcHost, settings.pcPort, "f5")
            ButtonActionType.PC_BLACK_SCREEN -> sendPcCommand(settings.pcHost, settings.pcPort, "black")
            ButtonActionType.PC_CUSTOM_KEY -> {
                val combo = binding.paramText.trim().ifBlank { "Space" }
                sendPcCommand(settings.pcHost, settings.pcPort, "key", combo)
            }

            ButtonActionType.TELEGRAM_SEND -> sendTelegramMessage(settings, binding)

            ButtonActionType.WEBHOOK_HTTP -> callWebhook(binding)

            ButtonActionType.ANDROID_INTENT -> dispatchAndroidIntent(button, binding)

            ButtonActionType.CLASSIC_FIND_PHONE -> {
                startClassicFindPhone()
                ActionOutcome("RINGING...", "Классический поиск телефона запущен")
            }
        }
    }

    private fun findFlashCameraId(): String? {
        val cm = cameraManager ?: return null
        return runCatching {
            cm.cameraIdList.firstOrNull { id ->
                val ch = cm.getCameraCharacteristics(id)
                val hasFlash = ch.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                val back = ch.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
                hasFlash && back
            } ?: cm.cameraIdList.firstOrNull { id ->
                cm.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
        }.getOrNull()
    }

    private fun toggleFlashlight(): ActionOutcome {
        val cm = cameraManager ?: return ActionOutcome("NO FLASH", "CameraManager недоступен")
        val id = torchCameraId ?: findFlashCameraId()?.also { torchCameraId = it }
            ?: return ActionOutcome("NO FLASH", "Вспышка не найдена")
        val target = !torchEnabled
        return runCatching {
            cm.setTorchMode(id, target)
            torchEnabled = target
            store.updateRuntime { it.copy(flashlightOn = target) }
            ActionOutcome(
                watchTitle = if (target) "LIGHT ON" else "LIGHT OFF",
                detailLog = if (target) "Фонарик включен" else "Фонарик выключен"
            )
        }.getOrElse { err ->
            ActionOutcome("LIGHT ERR", "Ошибка фонарика: ${err.message}")
        }
    }

    private fun cycleRingerMode(): ActionOutcome {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val dndOk = SystemProtectionHelper.isDndPolicyGranted(context)
        val cur = am.ringerMode
        val next = when {
            cur == AudioManager.RINGER_MODE_NORMAL -> AudioManager.RINGER_MODE_VIBRATE
            cur == AudioManager.RINGER_MODE_VIBRATE && dndOk -> AudioManager.RINGER_MODE_SILENT
            else -> AudioManager.RINGER_MODE_NORMAL
        }
        return runCatching {
            am.ringerMode = next
            val (short, desc) = when (next) {
                AudioManager.RINGER_MODE_NORMAL -> "SND: NORMAL" to "Режим звука: Обычный"
                AudioManager.RINGER_MODE_VIBRATE -> "SND: VIBRATE" to "Режим звука: Вибрация"
                else -> "SND: SILENT" to "Режим звука: Без звука"
            }
            val note = if (!dndOk && cur == AudioManager.RINGER_MODE_VIBRATE) {
                "$desc (нет доступа 'Не беспокоить' для Без звука)"
            } else {
                desc
            }
            ActionOutcome(short, note)
        }.getOrElse { err ->
            ActionOutcome("SND ERR", "Ошибка смены режима звука: ${err.message}")
        }
    }

    private fun triggerQuickPhoto(): ActionOutcome {
        val intent = Intent(context, QuickSnapActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        }
        return runCatching {
            context.startActivity(intent)
            if (SystemProtectionHelper.hasCameraPermission(context)) {
                ActionOutcome("PHOTO...", "Запущена быстрая съёмка")
            } else {
                ActionOutcome("OPEN CAM", "Открыта камера (нет права CAMERA для тихого фото)")
            }
        }.getOrElse { err ->
            ActionOutcome("PHOTO ERR", "Не удалось запустить камеру: ${err.message}")
        }
    }

    private fun triggerScreenshot(): ActionOutcome {
        val acc = WatchHidAccessibilityService.instance
            ?: return ActionOutcome("NEED ACC", "Включите Watch AI в Спец. возможностях для скриншота")
        val ok = acc.takeSystemScreenshot()
        return if (ok) {
            ActionOutcome("SCRNSHOT OK", "Скриншот сделан")
        } else {
            ActionOutcome("SCRN ERR", "Не удалось сделать скриншот (требуется Android 9+)")
        }
    }

    private fun toggleVoiceMemo(): ActionOutcome {
        if (voiceRecorder != null) {
            val savedName = stopVoiceMemoInternal(save = true)
            onRequestMicrophoneElevation?.invoke(false)
            return ActionOutcome("REC SAVED", "Диктофон остановлен: $savedName")
        }

        val micGranted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!micGranted) {
            return ActionOutcome("NO MIC PERM", "Нет разрешения RECORD_AUDIO для диктофона")
        }

        onRequestMicrophoneElevation?.invoke(true)
        return runCatching {
            val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val fileName = "WatchAI_$ts.m4a"
            val recorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(context)
            } else {
                @Suppress("DEPRECATION")
                MediaRecorder()
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Audio.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Audio.Media.MIME_TYPE, "audio/mp4")
                    put(MediaStore.Audio.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MUSIC}/WatchAI")
                    put(MediaStore.Audio.Media.IS_PENDING, 1)
                }
                val uri = context.contentResolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
                    ?: throw IllegalStateException("MediaStore insert failed")
                val pfd = context.contentResolver.openFileDescriptor(uri, "w")
                    ?: throw IllegalStateException("FileDescriptor unavailable")
                voiceMemoUri = uri
                voiceMemoFile = null
                recorder.apply {
                    setAudioSource(MediaRecorder.AudioSource.MIC)
                    setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                    setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                    setAudioSamplingRate(16000)
                    setAudioEncodingBitRate(64000)
                    setOutputFile(pfd.fileDescriptor)
                    prepare()
                    start()
                }
                pfd.close()
            } else {
                val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_MUSIC), "WatchAI").apply { mkdirs() }
                val out = File(dir, fileName)
                voiceMemoUri = null
                voiceMemoFile = out
                recorder.apply {
                    setAudioSource(MediaRecorder.AudioSource.MIC)
                    setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                    setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                    setAudioSamplingRate(16000)
                    setAudioEncodingBitRate(64000)
                    setOutputFile(out.absolutePath)
                    prepare()
                    start()
                }
            }

            voiceRecorder = recorder
            store.updateRuntime { it.copy(voiceMemoRecording = true) }
            ActionOutcome("REC ON...", "Запись диктофона начата ($fileName)")
        }.getOrElse { err ->
            onRequestMicrophoneElevation?.invoke(false)
            store.updateRuntime { it.copy(voiceMemoRecording = false) }
            ActionOutcome("REC ERR", "Ошибка запуска диктофона: ${err.message}")
        }
    }

    private fun stopVoiceMemoInternal(save: Boolean): String {
        val rec = voiceRecorder
        voiceRecorder = null
        store.updateRuntime { it.copy(voiceMemoRecording = false) }
        if (rec != null) {
            runCatching { rec.stop() }
            runCatching { rec.release() }
        }
        val uri = voiceMemoUri
        voiceMemoUri = null
        val file = voiceMemoFile
        voiceMemoFile = null

        if (uri != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            if (save) {
                val cv = ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }
                runCatching { context.contentResolver.update(uri, cv, null, null) }
            } else {
                runCatching { context.contentResolver.delete(uri, null, null) }
            }
            return "Music/WatchAI"
        }
        return file?.name ?: "запись"
    }

    private suspend fun sendPcCommand(
        host: String,
        port: Int,
        action: String,
        combo: String? = null
    ): ActionOutcome {
        return runCatching {
            val res = PcPresenterClient.sendAction(host, port, action, combo)
            store.updateRuntime {
                it.copy(
                    lastSlideAction = res.statusTitle,
                    pcProfileName = res.profileName
                )
            }
            ActionOutcome(
                watchTitle = res.statusTitle.take(16),
                detailLog = "ПК [$host:$port] $action -> ${res.statusTitle}"
            )
        }.getOrElse { err ->
            ActionOutcome(
                watchTitle = "PC OFFLINE",
                detailLog = "ПК недоступен ($host:$port): ${err.message}"
            )
        }
    }

    private suspend fun sendTelegramMessage(
        settings: AppSettings,
        binding: ButtonBinding
    ): ActionOutcome = withContext(Dispatchers.IO) {
        val token = settings.tgBotToken.trim()
        val chatId = binding.paramExtra.trim().ifBlank { settings.tgChatId.trim() }
        val text = binding.paramText.trim().ifBlank { "Команда с Redmi Watch 5 Active" }

        if (token.isBlank() || chatId.isBlank()) {
            return@withContext ActionOutcome(
                watchTitle = "NO TG CFG",
                detailLog = "Укажите Bot Token и Chat ID для Telegram"
            )
        }

        val url = "https://api.telegram.org/bot$token/sendMessage"
        val json = JSONObject().apply {
            put("chat_id", chatId)
            put("text", text)
        }.toString()

        runCatching {
            val req = Request.Builder()
                .url(url)
                .post(json.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            http.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    ActionOutcome("TG SENT OK", "Telegram отправлено в $chatId")
                } else {
                    val errText = resp.body?.string()?.take(100).orEmpty()
                    ActionOutcome("TG ERR ${resp.code}", "Telegram HTTP ${resp.code}: $errText")
                }
            }
        }.getOrElse { err ->
            ActionOutcome("TG FAIL", "Ошибка Telegram: ${err.message}")
        }
    }

    private suspend fun callWebhook(binding: ButtonBinding): ActionOutcome = withContext(Dispatchers.IO) {
        val url = binding.paramText.trim()
        if (url.isBlank() || (!url.startsWith("http://") && !url.startsWith("https://"))) {
            return@withContext ActionOutcome("BAD URL", "Укажите http:// или https:// URL для Webhook")
        }
        val method = binding.paramMethod.trim().uppercase().let { if (it == "GET") "GET" else "POST" }
        val rawBody = binding.paramExtra.trim()

        runCatching {
            val builder = Request.Builder().url(url)
            if (method == "GET") {
                builder.get()
            } else {
                val payload = rawBody.ifBlank { "{}" }
                builder.post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
            }
            http.newCall(builder.build()).execute().use { resp ->
                if (resp.isSuccessful) {
                    ActionOutcome("HOOK ${resp.code}", "Webhook $method $url -> ${resp.code}")
                } else {
                    ActionOutcome("HOOK ERR ${resp.code}", "Webhook $method $url -> HTTP ${resp.code}")
                }
            }
        }.getOrElse { err ->
            ActionOutcome("HOOK FAIL", "Ошибка Webhook: ${err.message}")
        }
    }

    private fun dispatchAndroidIntent(button: WatchButton, binding: ButtonBinding): ActionOutcome {
        val target = binding.paramText.trim()
        val pkg = binding.paramExtra.trim()
        val mode = binding.paramMethod.trim().uppercase()

        if (target.isBlank() && pkg.isBlank()) {
            return ActionOutcome("NO INTENT", "Укажите Action или Package для Intent")
        }

        return runCatching {
            if (mode == "ACTIVITY") {
                val intent = if (target.isBlank() && pkg.isNotBlank()) {
                    context.packageManager.getLaunchIntentForPackage(pkg)
                        ?: throw IllegalStateException("Приложение $pkg не найдено")
                } else {
                    Intent(target).apply {
                        if (pkg.isNotBlank()) setPackage(pkg)
                    }
                }
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
                ActionOutcome("APP LAUNCH", "Intent Activity запущен: ${target.ifBlank { pkg }}")
            } else {
                val actionStr = target.ifBlank { "dev.slava.watchai.WATCH_BUTTON" }
                val intent = Intent(actionStr).apply {
                    if (pkg.isNotBlank()) setPackage(pkg)
                    putExtra("source", "redmi_watch_5_active")
                    putExtra("button", button.name)
                }
                context.sendBroadcast(intent)
                ActionOutcome("BCAST SENT", "Broadcast отправлен: $actionStr")
            }
        }.getOrElse { err ->
            ActionOutcome("INTENT ERR", "Ошибка Intent: ${err.message}")
        }
    }

    fun startClassicFindPhone() {
        stopClassicFindPhone()
        val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
        runCatching {
            val mp = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                setDataSource(context, uri)
                isLooping = true
                prepare()
                start()
            }
            ringPlayer = mp
        }
        vibratePulse(repeat = true)
        store.updateRuntime { it.copy(findPhoneRinging = true) }
    }

    fun stopClassicFindPhone() {
        runCatching { ringPlayer?.stop() }
        runCatching { ringPlayer?.release() }
        ringPlayer = null
        stopVibration()
        store.updateRuntime { it.copy(findPhoneRinging = false) }
    }

    fun buzzWatchAlarmOnPhone() {
        vibratePulse(repeat = false)
    }

    private fun vibratePulse(repeat: Boolean) {
        val pattern = longArrayOf(0, 400, 250, 400)
        val repeatIdx = if (repeat) 1 else -1
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
                vm.defaultVibrator.vibrate(VibrationEffect.createWaveform(pattern, repeatIdx))
            } else {
                @Suppress("DEPRECATION")
                val v = context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
                v.vibrate(VibrationEffect.createWaveform(pattern, repeatIdx))
            }
        }
    }

    private fun stopVibration() {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
                vm.defaultVibrator.cancel()
            } else {
                @Suppress("DEPRECATION")
                val v = context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
                v.cancel()
            }
        }
    }
}
