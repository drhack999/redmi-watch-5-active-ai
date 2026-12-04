package dev.slava.watchai.presenter

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class PcPresenterResponse(
    val ok: Boolean,
    val statusTitle: String,
    val profileName: String
)

object PcPresenterClient {
    private val http = OkHttpClient.Builder()
        .connectTimeout(1200, TimeUnit.MILLISECONDS)
        .readTimeout(1500, TimeUnit.MILLISECONDS)
        .build()

    fun normalizeBaseUrl(host: String, port: Int): String {
        val clean = host.trim()
            .removePrefix("http://")
            .removePrefix("https://")
            .trimEnd('/')
        if (clean.contains(':')) {
            return "http://$clean"
        }
        return "http://$clean:${port.coerceIn(1, 65535)}"
    }

    suspend fun ping(host: String, port: Int): PcPresenterResponse = withContext(Dispatchers.IO) {
        val base = normalizeBaseUrl(host, port)
        val req = Request.Builder().url("$base/ping").get().build()
        http.newCall(req).execute().use { resp ->
            val raw = resp.body?.bytes()?.toString(Charsets.UTF_8).orEmpty()
            if (!resp.isSuccessful) {
                throw IllegalStateException("ПК HTTP ${resp.code}")
            }
            val obj = JSONObject(raw)
            PcPresenterResponse(
                ok = obj.optBoolean("ok", true),
                statusTitle = obj.optString("label", "SLIDE: READY").take(16),
                profileName = obj.optString("profile", "PC")
            )
        }
    }

    suspend fun sendAction(
        host: String,
        port: Int,
        action: String,
        combo: String? = null
    ): PcPresenterResponse = withContext(Dispatchers.IO) {
        val base = normalizeBaseUrl(host, port)
        val encAction = URLEncoder.encode(action, Charsets.UTF_8.name())
        val query = if (!combo.isNullOrBlank()) {
            val encCombo = URLEncoder.encode(combo.trim(), Charsets.UTF_8.name())
            "action=$encAction&combo=$encCombo"
        } else {
            "action=$encAction"
        }
        val req = Request.Builder().url("$base/cmd?$query").get().build()
        http.newCall(req).execute().use { resp ->
            val raw = resp.body?.bytes()?.toString(Charsets.UTF_8).orEmpty()
            if (!resp.isSuccessful) {
                throw IllegalStateException("ПК HTTP ${resp.code}")
            }
            val obj = JSONObject(raw)
            PcPresenterResponse(
                ok = obj.optBoolean("ok", true),
                statusTitle = obj.optString("label", action.uppercase()).take(16),
                profileName = obj.optString("profile", "Slides")
            )
        }
    }

    suspend fun sendKeyCombo(host: String, port: Int, combo: String): PcPresenterResponse {
        return sendAction(host, port, "key", combo.ifBlank { "Space" })
    }
}
