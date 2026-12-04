package dev.slava.watchai.data

import dev.slava.watchai.protocol.WatchfaceEntry

enum class AiProvider(
    val displayName: String,
    val defaultBaseUrl: String,
    val defaultModel: String,
    val defaultSttModel: String
) {
    GROQ(
        displayName = "Groq",
        defaultBaseUrl = "https://api.groq.com/openai/v1",
        defaultModel = "llama-3.3-70b-versatile",
        defaultSttModel = "whisper-large-v3-turbo"
    ),
    GEMINI(
        displayName = "Gemini",
        defaultBaseUrl = "https://generativelanguage.googleapis.com/v1beta",
        defaultModel = "gemini-2.5-flash",
        defaultSttModel = "gemini-2.5-flash"
    ),
    OPENAI(
        displayName = "OpenAI",
        defaultBaseUrl = "https://api.openai.com/v1",
        defaultModel = "gpt-4o-mini",
        defaultSttModel = "whisper-1"
    ),
    OPENROUTER(
        displayName = "OpenRouter",
        defaultBaseUrl = "https://openrouter.ai/api/v1",
        defaultModel = "google/gemini-2.5-flash",
        defaultSttModel = ""
    ),
    CUSTOM(
        displayName = "Custom URL",
        defaultBaseUrl = "https://api.openai.com/v1",
        defaultModel = "gpt-4o-mini",
        defaultSttModel = "whisper-1"
    )
}

enum class TriggerMode(val label: String) {
    ALEXA_ONLY("Только Alexa"),
    FIND_PHONE_ONLY("Только Find Phone"),
    BOTH("Alexa + Find Phone")
}

enum class AssistantPhase(val label: String) {
    DISCONNECTED("Часы отключены"),
    CONNECTING("Подключение SPP..."),
    READY("Готов к работе"),
    LISTENING("Слушаю..."),
    THINKING("Думаю..."),
    SPEAKING("Отвечаю...")
}

enum class MediaControlMode(val label: String, val shortLabel: String) {
    MUSIC("Музыка (штатно)", "Музыка"),
    CUSTOM("Кастомный пульт", "Пульт"),
    SLIDES("Слайды (ПК)", "Слайды");

    fun next(): MediaControlMode = when (this) {
        MUSIC -> CUSTOM
        CUSTOM -> SLIDES
        SLIDES -> MUSIC
    }
}

data class AppSettings(
    val watchMac: String = "",
    val watchName: String = "Redmi Watch 5 Active",
    val authKeyHex: String = "",
    val provider: AiProvider = AiProvider.GROQ,
    val apiKey: String = "",
    val customBaseUrl: String = AiProvider.GROQ.defaultBaseUrl,
    val model: String = AiProvider.GROQ.defaultModel,
    val sttBaseUrl: String = "https://api.groq.com/openai/v1",
    val sttApiKey: String = "",
    val sttModel: String = "whisper-large-v3-turbo",
    val systemPrompt: String = "Ты голосовой ассистент на экране умных часов. Пользователь говорит по-русски или по-английски. Отвечай на языке вопроса кратко, до 140 символов, простым текстом без Markdown и без эмодзи.",
    val triggerMode: TriggerMode = TriggerMode.BOTH,
    val speakTtsToWatch: Boolean = false,
    val mirrorAsNotification: Boolean = false,
    val passThroughMusic: Boolean = true,
    val autoConnect: Boolean = true,
    val mediaMode: MediaControlMode = MediaControlMode.MUSIC,
    val pcHost: String = "192.168.1.100",
    val pcPort: Int = 8765,
    val weatherSyncEnabled: Boolean = false,
    val weatherCity: String = "",
    val weatherLat: Double = 0.0,
    val weatherLon: Double = 0.0,
    val tgBotToken: String = "",
    val tgChatId: String = "",
    val buttonBindings: Map<WatchButton, ButtonBinding> = defaultButtonBindings()
)

data class ChatEntry(
    val id: String,
    val timestampMs: Long,
    val source: String, // "Alexa" | "FindPhone" | "App"
    val userText: String,
    val assistantText: String,
    val providerName: String,
    val latencyMs: Long,
    val audioDurationMs: Long = 0L,
    val error: String? = null
)

data class PacketLogEntry(
    val id: Long,
    val timestampMs: Long,
    val dir: String, // "TX" | "RX" | "SYS"
    val tag: String, // "AUTH" | "ALEXA" | "CH3" | "FIND" | "MUSIC" | "SYS" | "NOTIF"
    val summary: String,
    val rawHex: String = ""
)

data class WatchRuntimeState(
    val phase: AssistantPhase = AssistantPhase.DISCONNECTED,
    val batteryPercent: Int? = null,
    val firmware: String = "",
    val deviceModel: String = "",
    val statusDetail: String = "Сервис остановлен",
    val activeRmsLevel: Float = 0f,
    val currentMusicTitle: String = "",
    val currentMusicArtist: String = "",
    val currentMusicPlaying: Boolean = false,
    val lastSlideAction: String = "",
    val pcProfileName: String = "",
    val lastWeatherSummary: String = "",
    val activeTimerRemainingSec: Int? = null,
    val activeTimerTotalMin: Int = 0,
    val flashlightOn: Boolean = false,
    val voiceMemoRecording: Boolean = false,
    val findPhoneRinging: Boolean = false,
    val cameraRemoteSupported: Boolean? = null,
    val lastCustomAction: String = "",
    val watchfaces: List<WatchfaceEntry> = emptyList(),
    val watchfaceUploadActive: Boolean = false,
    val watchfaceUploadProgress: Int = 0,
    val watchfaceUploadStatus: String = ""
)
