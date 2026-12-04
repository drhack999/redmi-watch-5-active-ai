package dev.slava.watchai.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.atomic.AtomicLong

class AppStore(context: Context) {
    private val prefs = context.getSharedPreferences("watch_ai_prefs", Context.MODE_PRIVATE)
    private val historyFile = File(context.filesDir, "chat_history.json")
    private val logSeq = AtomicLong(1L)

    private val _settings = MutableStateFlow(loadSettings())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    private val _history = MutableStateFlow(loadHistory())
    val history: StateFlow<List<ChatEntry>> = _history.asStateFlow()

    private val _runtime = MutableStateFlow(WatchRuntimeState())
    val runtime: StateFlow<WatchRuntimeState> = _runtime.asStateFlow()

    private val _logs = MutableStateFlow<List<PacketLogEntry>>(emptyList())
    val logs: StateFlow<List<PacketLogEntry>> = _logs.asStateFlow()

    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        val next = transform(_settings.value)
        _settings.value = next
        saveSettings(next)
    }

    fun updateRuntime(transform: (WatchRuntimeState) -> WatchRuntimeState) {
        _runtime.value = transform(_runtime.value)
    }

    fun addChatEntry(entry: ChatEntry) {
        val updated = (listOf(entry) + _history.value).take(200)
        _history.value = updated
        saveHistory(updated)
    }

    fun clearHistory() {
        _history.value = emptyList()
        if (historyFile.exists()) historyFile.delete()
    }

    fun addLog(dir: String, tag: String, summary: String, rawHex: String = "") {
        val item = PacketLogEntry(
            id = logSeq.getAndIncrement(),
            timestampMs = System.currentTimeMillis(),
            dir = dir,
            tag = tag,
            summary = summary,
            rawHex = rawHex
        )
        val current = _logs.value
        val next = if (current.size >= 300) {
            listOf(item) + current.take(299)
        } else {
            listOf(item) + current
        }
        _logs.value = next
    }

    fun clearLogs() {
        _logs.value = emptyList()
    }

    private fun loadSettings(): AppSettings {
        val def = AppSettings()
        val providerName = prefs.getString("provider", def.provider.name) ?: def.provider.name
        val provider = runCatching { AiProvider.valueOf(providerName) }.getOrDefault(def.provider)
        val triggerName = prefs.getString("triggerMode", def.triggerMode.name) ?: def.triggerMode.name
        val trigger = runCatching { TriggerMode.valueOf(triggerName) }.getOrDefault(def.triggerMode)
        val mediaModeName = prefs.getString("mediaMode", def.mediaMode.name) ?: def.mediaMode.name
        val mediaMode = runCatching { MediaControlMode.valueOf(mediaModeName) }.getOrDefault(def.mediaMode)
        val bindingsRaw = prefs.getString("buttonBindingsJson", null)
        val bindings = ButtonBindingsCodec.decode(
            raw = bindingsRaw,
            findPhoneDefaultGemini = trigger != TriggerMode.ALEXA_ONLY
        )

        return AppSettings(
            watchMac = prefs.getString("watchMac", def.watchMac) ?: def.watchMac,
            watchName = prefs.getString("watchName", def.watchName) ?: def.watchName,
            authKeyHex = prefs.getString("authKeyHex", def.authKeyHex) ?: def.authKeyHex,
            provider = provider,
            apiKey = prefs.getString("apiKey", def.apiKey) ?: def.apiKey,
            customBaseUrl = prefs.getString("customBaseUrl", provider.defaultBaseUrl) ?: provider.defaultBaseUrl,
            model = prefs.getString("model", provider.defaultModel) ?: provider.defaultModel,
            sttBaseUrl = prefs.getString("sttBaseUrl", def.sttBaseUrl) ?: def.sttBaseUrl,
            sttApiKey = prefs.getString("sttApiKey", def.sttApiKey) ?: def.sttApiKey,
            sttModel = prefs.getString("sttModel", def.sttModel) ?: def.sttModel,
            systemPrompt = prefs.getString("systemPrompt", def.systemPrompt) ?: def.systemPrompt,
            triggerMode = trigger,
            speakTtsToWatch = prefs.getBoolean("speakTtsToWatch", def.speakTtsToWatch),
            mirrorAsNotification = prefs.getBoolean("mirrorAsNotification", def.mirrorAsNotification),
            passThroughMusic = prefs.getBoolean("passThroughMusic", def.passThroughMusic),
            autoConnect = prefs.getBoolean("autoConnect", def.autoConnect),
            mediaMode = mediaMode,
            pcHost = prefs.getString("pcHost", def.pcHost) ?: def.pcHost,
            pcPort = prefs.getInt("pcPort", def.pcPort),
            weatherSyncEnabled = prefs.getBoolean("weatherSyncEnabled", def.weatherSyncEnabled),
            weatherCity = prefs.getString("weatherCity", def.weatherCity) ?: def.weatherCity,
            weatherLat = prefs.getFloat("weatherLat", def.weatherLat.toFloat()).toDouble(),
            weatherLon = prefs.getFloat("weatherLon", def.weatherLon.toFloat()).toDouble(),
            tgBotToken = prefs.getString("tgBotToken", def.tgBotToken) ?: def.tgBotToken,
            tgChatId = prefs.getString("tgChatId", def.tgChatId) ?: def.tgChatId,
            buttonBindings = bindings
        )
    }

    private fun saveSettings(s: AppSettings) {
        prefs.edit()
            .putString("watchMac", s.watchMac.trim())
            .putString("watchName", s.watchName.trim())
            .putString("authKeyHex", s.authKeyHex.trim())
            .putString("provider", s.provider.name)
            .putString("apiKey", s.apiKey.trim())
            .putString("customBaseUrl", s.customBaseUrl.trim())
            .putString("model", s.model.trim())
            .putString("sttBaseUrl", s.sttBaseUrl.trim())
            .putString("sttApiKey", s.sttApiKey.trim())
            .putString("sttModel", s.sttModel.trim())
            .putString("systemPrompt", s.systemPrompt)
            .putString("triggerMode", s.triggerMode.name)
            .putBoolean("speakTtsToWatch", s.speakTtsToWatch)
            .putBoolean("mirrorAsNotification", s.mirrorAsNotification)
            .putBoolean("passThroughMusic", s.passThroughMusic)
            .putBoolean("autoConnect", s.autoConnect)
            .putString("mediaMode", s.mediaMode.name)
            .putString("pcHost", s.pcHost.trim())
            .putInt("pcPort", s.pcPort)
            .putBoolean("weatherSyncEnabled", s.weatherSyncEnabled)
            .putString("weatherCity", s.weatherCity.trim())
            .putFloat("weatherLat", s.weatherLat.toFloat())
            .putFloat("weatherLon", s.weatherLon.toFloat())
            .putString("tgBotToken", s.tgBotToken.trim())
            .putString("tgChatId", s.tgChatId.trim())
            .putString("buttonBindingsJson", ButtonBindingsCodec.encode(s.buttonBindings))
            .apply()
    }

    private fun loadHistory(): List<ChatEntry> {
        if (!historyFile.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(historyFile.readText(Charsets.UTF_8))
            List(arr.length()) { i ->
                val o = arr.getJSONObject(i)
                ChatEntry(
                    id = o.getString("id"),
                    timestampMs = o.getLong("timestampMs"),
                    source = o.getString("source"),
                    userText = o.getString("userText"),
                    assistantText = o.getString("assistantText"),
                    providerName = o.optString("providerName", ""),
                    latencyMs = o.optLong("latencyMs", 0L),
                    audioDurationMs = o.optLong("audioDurationMs", 0L),
                    error = if (o.isNull("error")) null else o.optString("error")
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun saveHistory(entries: List<ChatEntry>) {
        runCatching {
            val arr = JSONArray()
            for (e in entries) {
                arr.put(JSONObject().apply {
                    put("id", e.id)
                    put("timestampMs", e.timestampMs)
                    put("source", e.source)
                    put("userText", e.userText)
                    put("assistantText", e.assistantText)
                    put("providerName", e.providerName)
                    put("latencyMs", e.latencyMs)
                    put("audioDurationMs", e.audioDurationMs)
                    if (e.error != null) put("error", e.error) else put("error", JSONObject.NULL)
                })
            }
            historyFile.writeText(arr.toString(2), Charsets.UTF_8)
        }
    }
}
