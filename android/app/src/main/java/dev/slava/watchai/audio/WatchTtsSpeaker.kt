package dev.slava.watchai.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale
import java.util.UUID

class WatchTtsSpeaker(
    private val context: Context,
    private val onLog: (dir: String, tag: String, summary: String) -> Unit = { _, _, _ -> }
) {
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var tts: TextToSpeech? = null
    private var isReady = false

    init {
        tts = TextToSpeech(context.applicationContext) { status ->
            isReady = (status == TextToSpeech.SUCCESS)
            if (!isReady) {
                onLog("SYS", "TTS", "Ошибка инициализации TTS: status=$status")
            } else {
                val ruAvail = runCatching { tts?.isLanguageAvailable(Locale("ru", "RU")) }.getOrNull()
                val detail = when (ruAvail) {
                    TextToSpeech.LANG_AVAILABLE,
                    TextToSpeech.LANG_COUNTRY_AVAILABLE,
                    TextToSpeech.LANG_COUNTRY_VAR_AVAILABLE -> "ru-RU доступен ($ruAvail)"
                    TextToSpeech.LANG_MISSING_DATA -> "нет голосового пакета ru-RU (LANG_MISSING_DATA)"
                    TextToSpeech.LANG_NOT_SUPPORTED -> "ru-RU не поддерживается (LANG_NOT_SUPPORTED)"
                    else -> "ru-RU status=$ruAvail"
                }
                onLog("SYS", "TTS", "TTS готов: $detail")
            }
        }
    }

    fun speak(text: String, routeToWatchSpeaker: Boolean, onDone: () -> Unit = {}) {
        val engine = tts ?: run {
            onLog("SYS", "TTS", "TTS движок не создан")
            onDone()
            return
        }
        if (!isReady || text.isBlank()) {
            if (!isReady) onLog("SYS", "TTS", "TTS не готов к озвучке")
            onDone()
            return
        }

        val hasCyrillic = text.any { it in '\u0400'..'\u04FF' }
        val targetLocale = if (hasCyrillic) Locale("ru", "RU") else Locale.US
        val langResult = engine.setLanguage(targetLocale)
        if (langResult == TextToSpeech.LANG_MISSING_DATA || langResult == TextToSpeech.LANG_NOT_SUPPORTED) {
            onLog("SYS", "TTS", "Локаль $targetLocale недоступна (code=$langResult), проверьте TTS-пакет в системе")
            val fallback = Locale.getDefault()
            engine.setLanguage(fallback)
        }

        var routedSco = false
        var routeLabel = "телефон"
        if (routeToWatchSpeaker) {
            val outputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            val hasA2dp = outputs.any { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP }
            if (hasA2dp) {
                routeLabel = "Bluetooth A2DP"
            } else {
                routedSco = routeAudioToBluetoothIfNeeded()
                routeLabel = if (routedSco) "Bluetooth SCO" else "телефон (SCO/A2DP недоступен)"
            }
        }
        onLog("SYS", "TTS", "Озвучка [$targetLocale -> $routeLabel]: ${text.take(60)}")

        val attrs = AudioAttributes.Builder()
            .setUsage(if (routedSco) AudioAttributes.USAGE_VOICE_COMMUNICATION else AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        engine.setAudioAttributes(attrs)

        val utteranceId = UUID.randomUUID().toString()
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) {}
            override fun onDone(id: String?) {
                if (routedSco) clearRouting()
                onDone()
            }

            override fun onError(utteranceId: String?, errorCode: Int) {
                onLog("SYS", "TTS", "Ошибка озвучки TTS: errorCode=$errorCode")
                if (routedSco) clearRouting()
                onDone()
            }

            @Deprecated("Deprecated in Java")
            override fun onError(id: String?) {
                onLog("SYS", "TTS", "Ошибка озвучки TTS")
                if (routedSco) clearRouting()
                onDone()
            }
        })

        val params = Bundle()
        val speakRes = engine.speak(text, TextToSpeech.QUEUE_FLUSH, params, utteranceId)
        if (speakRes == TextToSpeech.ERROR) {
            onLog("SYS", "TTS", "engine.speak вернул ERROR")
            if (routedSco) clearRouting()
            onDone()
        }
    }

    @Suppress("DEPRECATION")
    private fun routeAudioToBluetoothIfNeeded(): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val sco = audioManager.availableCommunicationDevices
                    .firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO }
                if (sco != null && audioManager.setCommunicationDevice(sco)) {
                    audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
                    return true
                }
            }
            false
        } catch (t: Throwable) {
            onLog("SYS", "TTS", "Ошибка маршрутизации Bluetooth SCO: ${t.message}")
            false
        }
    }

    private fun clearRouting() {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                audioManager.clearCommunicationDevice()
            }
            audioManager.mode = AudioManager.MODE_NORMAL
        }
    }

    fun shutdown() {
        runCatching {
            tts?.stop()
            tts?.shutdown()
        }
        tts = null
        isReady = false
    }
}
