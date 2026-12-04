package dev.slava.watchai.ai

import android.util.Base64
import dev.slava.watchai.data.AiProvider
import dev.slava.watchai.data.AppSettings
import dev.slava.watchai.data.ChatEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class AiReplyResult(
    val transcript: String,
    val answer: String,
    val latencyMs: Long
)

class AiPipeline {
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    suspend fun processAudio(
        settings: AppSettings,
        wavBytes: ByteArray?,
        oggBytes: ByteArray?,
        recentHistory: List<ChatEntry>,
        onLog: (String) -> Unit = {}
    ): AiReplyResult = withContext(Dispatchers.IO) {
        val started = System.currentTimeMillis()
        val key = settings.apiKey.trim()
        require(key.isNotEmpty()) { "API-ключ не задан в настройках" }

        val oggValid = oggBytes?.takeIf { it.isNotEmpty() }
        val wavValid = wavBytes?.takeIf { it.isNotEmpty() }
        // Prefer raw watch Ogg/Opus when available to avoid any lossy decode/resample artifacts,
        // falling back to WAV for Plan B HFP captures or providers requiring WAV.
        val preferOgg = oggValid != null
        val audioBytes = if (preferOgg) oggValid!! else (wavValid ?: throw IllegalStateException("Пустой буфер аудио"))
        val mime = if (preferOgg) "audio/ogg" else "audio/wav"
        val fileName = if (preferOgg) "voice.ogg" else "voice.wav"

        when (settings.provider) {
            AiProvider.GEMINI -> {
                onLog("Gemini Audio: $mime (${audioBytes.size} байт), модель=${settings.model.ifBlank { AiProvider.GEMINI.defaultModel }}")
                val (transcript, reply) = try {
                    callGeminiAudio(settings, audioBytes, mime, recentHistory)
                } catch (e: Throwable) {
                    if (preferOgg && wavValid != null && e.message?.contains("HTTP 400") == true) {
                        onLog("Gemini отклонил audio/ogg, повтор с audio/wav (${wavValid.size} байт)")
                        callGeminiAudio(settings, wavValid, "audio/wav", recentHistory)
                    } else {
                        throw e
                    }
                }
                AiReplyResult(transcript, cleanForWatch(reply), System.currentTimeMillis() - started)
            }

            AiProvider.GROQ, AiProvider.OPENAI -> {
                onLog("STT ($mime, ${audioBytes.size} байт) -> ${settings.provider.displayName}")
                val baseUrl = effectiveBaseUrl(settings)
                val sttModel = settings.sttModel.ifBlank { settings.provider.defaultSttModel }
                val transcript = transcribeOpenAiCompatible(
                    baseUrl = baseUrl,
                    apiKey = key,
                    model = sttModel,
                    audioBytes = audioBytes,
                    fileName = fileName,
                    mime = mime
                )
                val answer = if (transcript.isBlank()) {
                    "Не удалось распознать речь"
                } else {
                    chatOpenAiCompatible(settings, transcript, recentHistory)
                }
                AiReplyResult(
                    transcript = transcript.ifBlank { "(не распознано)" },
                    answer = cleanForWatch(answer),
                    latencyMs = System.currentTimeMillis() - started
                )
            }

            AiProvider.OPENROUTER, AiProvider.CUSTOM -> {
                val sttKey = settings.sttApiKey.trim()
                val sttBase = settings.sttBaseUrl.trim().trimEnd('/')
                if (sttKey.isNotEmpty() && sttBase.isNotEmpty()) {
                    onLog("STT ($mime, ${audioBytes.size} байт) -> $sttBase")
                    val transcript = transcribeOpenAiCompatible(
                        baseUrl = sttBase,
                        apiKey = sttKey,
                        model = settings.sttModel.ifBlank { "whisper-large-v3-turbo" },
                        audioBytes = audioBytes,
                        fileName = fileName,
                        mime = mime
                    )
                    val answer = if (transcript.isBlank()) {
                        "Не удалось распознать речь"
                    } else {
                        chatOpenAiCompatible(settings, transcript, recentHistory)
                    }
                    AiReplyResult(
                        transcript = transcript.ifBlank { "(не распознано)" },
                        answer = cleanForWatch(answer),
                        latencyMs = System.currentTimeMillis() - started
                    )
                } else {
                    // Multimodal OpenRouter / OpenAI input_audio fallback (requires WAV)
                    val wavForInput = wavValid
                        ?: throw IllegalStateException("Для OpenRouter/Custom без отдельного STT API нужен WAV (или укажите STT-ключ Groq в настройках)")
                    onLog("Audio input_audio (wav, ${wavForInput.size} байт)")
                    val answer = chatOpenAiAudioInput(settings, wavForInput, recentHistory)
                    AiReplyResult(
                        transcript = "(голосовой запрос)",
                        answer = cleanForWatch(answer),
                        latencyMs = System.currentTimeMillis() - started
                    )
                }
            }
        }
    }

    suspend fun processText(
        settings: AppSettings,
        userText: String,
        recentHistory: List<ChatEntry>
    ): AiReplyResult = withContext(Dispatchers.IO) {
        val started = System.currentTimeMillis()
        val key = settings.apiKey.trim()
        require(key.isNotEmpty()) { "API-ключ не задан в настройках" }

        val answer = when (settings.provider) {
            AiProvider.GEMINI -> callGeminiText(settings, userText, recentHistory)
            else -> chatOpenAiCompatible(settings, userText, recentHistory)
        }
        AiReplyResult(
            transcript = userText,
            answer = cleanForWatch(answer),
            latencyMs = System.currentTimeMillis() - started
        )
    }

    private fun effectiveBaseUrl(settings: AppSettings): String =
        settings.customBaseUrl.trim().trimEnd('/').ifEmpty { settings.provider.defaultBaseUrl }

    private fun effectiveSystemPrompt(settings: AppSettings): String {
        val base = settings.systemPrompt.trim()
        val langRule = "Основной язык пользователя: русский (также возможен английский). Понимай русскую речь точно. Отвечай на языке пользователя кратко (до 140 символов), простым текстом без Markdown и без эмодзи."
        return if (base.isBlank()) langRule else "$base\n$langRule"
    }

    private fun readUtf8Body(resp: okhttp3.Response): String {
        val bytes = resp.body?.bytes() ?: return ""
        return String(bytes, Charsets.UTF_8)
    }

    private fun transcribeOpenAiCompatible(
        baseUrl: String,
        apiKey: String,
        model: String,
        audioBytes: ByteArray,
        fileName: String,
        mime: String
    ): String {
        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("model", model)
            .addFormDataPart("response_format", "json")
            .addFormDataPart("prompt", "Голосовой запрос на русском или английском языке.")
            .addFormDataPart(
                "file",
                fileName,
                audioBytes.toRequestBody(mime.toMediaType())
            )
            .build()

        val req = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/audio/transcriptions")
            .header("Authorization", "Bearer $apiKey")
            .post(body)
            .build()

        client.newCall(req).execute().use { resp ->
            val raw = readUtf8Body(resp)
            if (!resp.isSuccessful) {
                throw IllegalStateException("STT HTTP ${resp.code}: ${extractErrorMsg(raw)}")
            }
            return JSONObject(raw).optString("text", "").trim()
        }
    }

    private fun chatOpenAiCompatible(
        settings: AppSettings,
        userText: String,
        recentHistory: List<ChatEntry>
    ): String {
        val baseUrl = effectiveBaseUrl(settings)
        val model = settings.model.trim().ifEmpty { settings.provider.defaultModel }
        val messages = buildOpenAiMessages(settings, userText, recentHistory)

        val payload = JSONObject().apply {
            put("model", model)
            put("messages", messages)
            put("temperature", 0.5)
            put("max_tokens", 350)
        }

        val reqBuilder = Request.Builder()
            .url("$baseUrl/chat/completions")
            .header("Authorization", "Bearer ${settings.apiKey.trim()}")
            .header("Content-Type", "application/json; charset=utf-8")
            .post(payload.toString().toByteArray(Charsets.UTF_8).toRequestBody("application/json; charset=utf-8".toMediaType()))

        if (settings.provider == AiProvider.OPENROUTER) {
            reqBuilder.header("X-Title", "RedmiWatchAI")
        }

        client.newCall(reqBuilder.build()).execute().use { resp ->
            val raw = readUtf8Body(resp)
            if (!resp.isSuccessful) {
                throw IllegalStateException("LLM HTTP ${resp.code}: ${extractErrorMsg(raw)}")
            }
            val choices = JSONObject(raw).getJSONArray("choices")
            return choices.getJSONObject(0)
                .getJSONObject("message")
                .getString("content")
                .trim()
        }
    }

    private fun chatOpenAiAudioInput(
        settings: AppSettings,
        wavBytes: ByteArray,
        recentHistory: List<ChatEntry>
    ): String {
        val baseUrl = effectiveBaseUrl(settings)
        val model = settings.model.trim().ifEmpty { settings.provider.defaultModel }
        val messages = buildOpenAiMessages(settings, null, recentHistory)

        val b64 = Base64.encodeToString(wavBytes, Base64.NO_WRAP)
        val userContent = JSONArray().apply {
            put(JSONObject().apply {
                put("type", "input_audio")
                put("input_audio", JSONObject().apply {
                    put("data", b64)
                    put("format", "wav")
                })
            })
        }
        messages.put(JSONObject().apply {
            put("role", "user")
            put("content", userContent)
        })

        val payload = JSONObject().apply {
            put("model", model)
            put("messages", messages)
            put("temperature", 0.5)
            put("max_tokens", 350)
        }

        val req = Request.Builder()
            .url("$baseUrl/chat/completions")
            .header("Authorization", "Bearer ${settings.apiKey.trim()}")
            .header("Content-Type", "application/json; charset=utf-8")
            .post(payload.toString().toByteArray(Charsets.UTF_8).toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        client.newCall(req).execute().use { resp ->
            val raw = readUtf8Body(resp)
            if (!resp.isSuccessful) {
                throw IllegalStateException("LLM HTTP ${resp.code}: ${extractErrorMsg(raw)}")
            }
            val choices = JSONObject(raw).getJSONArray("choices")
            return choices.getJSONObject(0)
                .getJSONObject("message")
                .getString("content")
                .trim()
        }
    }

    private fun buildOpenAiMessages(
        settings: AppSettings,
        userText: String?,
        recentHistory: List<ChatEntry>
    ): JSONArray {
        val messages = JSONArray()
        messages.put(JSONObject().apply {
            put("role", "system")
            put("content", effectiveSystemPrompt(settings))
        })
        for (h in recentHistory.take(4).reversed()) {
            if (h.error == null && h.userText.isNotBlank() && h.assistantText.isNotBlank()) {
                messages.put(JSONObject().apply {
                    put("role", "user")
                    put("content", h.userText)
                })
                messages.put(JSONObject().apply {
                    put("role", "assistant")
                    put("content", h.assistantText)
                })
            }
        }
        if (userText != null) {
            messages.put(JSONObject().apply {
                put("role", "user")
                put("content", userText)
            })
        }
        return messages
    }

    private fun callGeminiAudio(
        settings: AppSettings,
        audioBytes: ByteArray,
        mime: String,
        recentHistory: List<ChatEntry>
    ): Pair<String, String> {
        val baseUrl = effectiveBaseUrl(settings)
        val model = settings.model.trim().ifEmpty { AiProvider.GEMINI.defaultModel }
        val url = "$baseUrl/models/$model:generateContent?key=${settings.apiKey.trim()}"
        val b64 = Base64.encodeToString(audioBytes, Base64.NO_WRAP)

        val contents = JSONArray()
        for (h in recentHistory.take(4).reversed()) {
            if (h.error == null && h.userText.isNotBlank() && h.assistantText.isNotBlank()) {
                contents.put(JSONObject().apply {
                    put("role", "user")
                    put("parts", JSONArray().put(JSONObject().put("text", h.userText)))
                })
                contents.put(JSONObject().apply {
                    put("role", "model")
                    put("parts", JSONArray().put(JSONObject().put("text", h.assistantText)))
                })
            }
        }
        val userParts = JSONArray().apply {
            put(JSONObject().apply {
                put("inline_data", JSONObject().apply {
                    put("mime_type", mime)
                    put("data", b64)
                })
            })
            put(JSONObject().put(
                "text",
                "Пользователь говорит по-русски или по-английски. Точно распознай речь в поле transcript (на языке оригинала, преимущественно по-русски) и верни краткий ответ в поле reply (строго до 140 символов, на языке пользователя, без Markdown и без эмодзи)."
            ))
        }
        contents.put(JSONObject().apply {
            put("role", "user")
            put("parts", userParts)
        })

        val payload = JSONObject().apply {
            put("systemInstruction", JSONObject().put(
                "parts",
                JSONArray().put(JSONObject().put("text", effectiveSystemPrompt(settings)))
            ))
            put("contents", contents)
            put("generationConfig", JSONObject().apply {
                put("temperature", 0.4)
                put("maxOutputTokens", 512)
                put("responseMimeType", "application/json")
                put("responseSchema", JSONObject().apply {
                    put("type", "OBJECT")
                    put("properties", JSONObject().apply {
                        put("transcript", JSONObject().put("type", "STRING"))
                        put("reply", JSONObject().put("type", "STRING"))
                    })
                    put("required", JSONArray().put("transcript").put("reply"))
                })
            })
        }

        val req = Request.Builder()
            .url(url)
            .header("Content-Type", "application/json; charset=utf-8")
            .post(payload.toString().toByteArray(Charsets.UTF_8).toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        client.newCall(req).execute().use { resp ->
            val raw = readUtf8Body(resp)
            if (!resp.isSuccessful) {
                throw IllegalStateException("Gemini HTTP ${resp.code}: ${extractErrorMsg(raw)}")
            }
            val text = JSONObject(raw)
                .getJSONArray("candidates")
                .getJSONObject(0)
                .getJSONObject("content")
                .getJSONArray("parts")
                .getJSONObject(0)
                .getString("text")
            val parsed = runCatching { JSONObject(text) }.getOrNull()
            return if (parsed != null) {
                val tr = parsed.optString("transcript", "(аудио)").ifBlank { "(аудио)" }
                val rp = parsed.optString("reply", "").ifBlank {
                    parsed.optString("answer", text)
                }
                tr to rp
            } else {
                "(аудио)" to text
            }
        }
    }

    private fun callGeminiText(
        settings: AppSettings,
        userText: String,
        recentHistory: List<ChatEntry>
    ): String {
        val baseUrl = effectiveBaseUrl(settings)
        val model = settings.model.trim().ifEmpty { AiProvider.GEMINI.defaultModel }
        val url = "$baseUrl/models/$model:generateContent?key=${settings.apiKey.trim()}"

        val contents = JSONArray()
        for (h in recentHistory.take(4).reversed()) {
            if (h.error == null && h.userText.isNotBlank() && h.assistantText.isNotBlank()) {
                contents.put(JSONObject().apply {
                    put("role", "user")
                    put("parts", JSONArray().put(JSONObject().put("text", h.userText)))
                })
                contents.put(JSONObject().apply {
                    put("role", "model")
                    put("parts", JSONArray().put(JSONObject().put("text", h.assistantText)))
                })
            }
        }
        contents.put(JSONObject().apply {
            put("role", "user")
            put("parts", JSONArray().put(JSONObject().put("text", userText)))
        })

        val payload = JSONObject().apply {
            put("systemInstruction", JSONObject().put(
                "parts",
                JSONArray().put(JSONObject().put("text", effectiveSystemPrompt(settings)))
            ))
            put("contents", contents)
            put("generationConfig", JSONObject().apply {
                put("temperature", 0.5)
                put("maxOutputTokens", 350)
            })
        }

        val req = Request.Builder()
            .url(url)
            .header("Content-Type", "application/json; charset=utf-8")
            .post(payload.toString().toByteArray(Charsets.UTF_8).toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        client.newCall(req).execute().use { resp ->
            val raw = readUtf8Body(resp)
            if (!resp.isSuccessful) {
                throw IllegalStateException("Gemini HTTP ${resp.code}: ${extractErrorMsg(raw)}")
            }
            return JSONObject(raw)
                .getJSONArray("candidates")
                .getJSONObject(0)
                .getJSONObject("content")
                .getJSONArray("parts")
                .getJSONObject(0)
                .getString("text")
                .trim()
        }
    }

    private fun extractErrorMsg(raw: String): String {
        return runCatching {
            val obj = JSONObject(raw)
            obj.optJSONObject("error")?.optString("message")
                ?: obj.optString("message", raw.take(180))
        }.getOrDefault(raw.take(180))
    }

    private fun cleanForWatch(raw: String): String {
        return raw
            .replace("**", "")
            .replace("__", "")
            .replace("`", "")
            .replace("—", "-")
            .replace("–", "-")
            .replace(Regex("[\\uD83C-\\uDBFF][\\uDC00-\\uDFFF]|[\\u2600-\\u27BF]"), "")
            .replace(Regex("\\n{3,}"), "\n\n")
            .trim()
    }
}
