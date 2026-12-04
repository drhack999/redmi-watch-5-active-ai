package dev.slava.watchai.data

enum class WatchButton(
    val title: String,
    val badge: String,
    val protocolHint: String,
    val isMusicScreen: Boolean
) {
    MUSIC_PREV(
        title = "Назад (Prev)",
        badge = "PREV",
        protocolHint = "Музыка 18,2 key=3",
        isMusicScreen = true
    ),
    MUSIC_PLAY_PAUSE(
        title = "Плей / Пауза",
        badge = "PLAY",
        protocolHint = "Музыка 18,2 key=0/1",
        isMusicScreen = true
    ),
    MUSIC_NEXT(
        title = "Вперёд (Next)",
        badge = "NEXT",
        protocolHint = "Музыка 18,2 key=4",
        isMusicScreen = true
    ),
    MUSIC_VOL_UP(
        title = "Громкость +",
        badge = "VOL+",
        protocolHint = "Музыка 18,2 key=5 (+)",
        isMusicScreen = true
    ),
    MUSIC_VOL_DOWN(
        title = "Громкость -",
        badge = "VOL-",
        protocolHint = "Музыка 18,2 key=5 (-)",
        isMusicScreen = true
    ),
    FIND_PHONE(
        title = "Найти телефон",
        badge = "FIND",
        protocolHint = "Система 2,17 (работает во всех профилях)",
        isMusicScreen = false
    ),
    CAMERA_SHUTTER(
        title = "Камера (HID спуск)",
        badge = "CAM",
        protocolHint = "HID 2,8 + Accessibility (во всех профилях)",
        isMusicScreen = false
    )
}

enum class ActionCategory(val title: String) {
    AI("Нейросеть"),
    MEDIA("Медиа и звук"),
    PHONE("Телефон"),
    TIMER("Таймер"),
    PC("ПК / Слайды"),
    INTEGRATIONS("Telegram / Webhook / Intent"),
    SYSTEM("Система / Штатно")
}

enum class ButtonActionType(
    val label: String,
    val watchLabel: String,
    val category: ActionCategory
) {
    NONE("Откл / Штатно (HID)", "NOOP", ActionCategory.SYSTEM),
    CLASSIC_FIND_PHONE("Классический поиск телефона", "RINGING", ActionCategory.SYSTEM),

    GEMINI_VOICE("Голосовой вызов ИИ", "AI VOICE", ActionCategory.AI),

    MEDIA_PLAY_PAUSE("Медиа: Плей / Пауза", "PLAY/PAUSE", ActionCategory.MEDIA),
    MEDIA_NEXT("Медиа: След. трек", "NEXT >>", ActionCategory.MEDIA),
    MEDIA_PREV("Медиа: Пред. трек", "<< PREV", ActionCategory.MEDIA),
    MEDIA_SEEK_BACK("Перемотка назад", "<< SEEK", ActionCategory.MEDIA),
    MEDIA_SEEK_FORWARD("Перемотка вперёд", "SEEK >>", ActionCategory.MEDIA),
    VOLUME_UP("Громкость +", "VOL +", ActionCategory.MEDIA),
    VOLUME_DOWN("Громкость -", "VOL -", ActionCategory.MEDIA),

    FLASHLIGHT_TOGGLE("Фонарик Вкл / Выкл", "LIGHT", ActionCategory.PHONE),
    RINGER_MODE_CYCLE("Режим звука (Звук/Вибро/Тихо)", "RINGER", ActionCategory.PHONE),
    TAKE_PHOTO("Сделать фото (Камера)", "PHOTO OK", ActionCategory.PHONE),
    TAKE_SCREENSHOT("Скриншот экрана", "SCRNSHOT", ActionCategory.PHONE),
    VOICE_MEMO_TOGGLE("Диктофон: Старт / Стоп", "REC", ActionCategory.PHONE),

    TIMER_TOGGLE("Таймер (Старт / Стоп)", "TIMER", ActionCategory.TIMER),

    PC_NEXT_SLIDE("ПК: След. слайд", "SLIDE >>", ActionCategory.PC),
    PC_PREV_SLIDE("ПК: Пред. слайд", "<< SLIDE", ActionCategory.PC),
    PC_START_F5("ПК: Показ (F5)", "PC F5", ActionCategory.PC),
    PC_BLACK_SCREEN("ПК: Чёрный экран (B)", "PC BLACK", ActionCategory.PC),
    PC_CUSTOM_KEY("ПК: Своя клавиша", "PC KEY", ActionCategory.PC),

    TELEGRAM_SEND("Сообщение в Telegram", "TG SENT", ActionCategory.INTEGRATIONS),
    WEBHOOK_HTTP("HTTP Webhook (GET/POST)", "WEBHOOK", ActionCategory.INTEGRATIONS),
    ANDROID_INTENT("Android Intent / Запуск", "INTENT", ActionCategory.INTEGRATIONS)
}

data class ButtonBinding(
    val action: ButtonActionType,
    val paramInt: Int = 15,
    val paramText: String = "",
    val paramMethod: String = "POST",
    val paramExtra: String = ""
) {
    fun shortDescription(): String = when (action) {
        ButtonActionType.MEDIA_SEEK_BACK -> "Перемотка -${paramInt.coerceIn(1, 300)}с"
        ButtonActionType.MEDIA_SEEK_FORWARD -> "Перемотка +${paramInt.coerceIn(1, 300)}с"
        ButtonActionType.TIMER_TOGGLE -> "Таймер ${paramInt.coerceIn(1, 240)} мин"
        ButtonActionType.PC_CUSTOM_KEY -> "ПК клавиша: ${paramText.ifBlank { "Space" }}"
        ButtonActionType.TELEGRAM_SEND -> "TG: ${paramText.ifBlank { "Пинг с часов" }.take(24)}"
        ButtonActionType.WEBHOOK_HTTP -> "${paramMethod.uppercase()} ${paramText.ifBlank { "URL не задан" }.take(24)}"
        ButtonActionType.ANDROID_INTENT -> "Intent: ${paramText.ifBlank { paramExtra }.ifBlank { "не задан" }.take(24)}"
        else -> action.label
    }
}

fun defaultButtonBindings(findPhoneDefaultGemini: Boolean = true): Map<WatchButton, ButtonBinding> = mapOf(
    WatchButton.MUSIC_PREV to ButtonBinding(ButtonActionType.MEDIA_SEEK_BACK, paramInt = 15),
    WatchButton.MUSIC_PLAY_PAUSE to ButtonBinding(ButtonActionType.FLASHLIGHT_TOGGLE),
    WatchButton.MUSIC_NEXT to ButtonBinding(ButtonActionType.MEDIA_SEEK_FORWARD, paramInt = 15),
    WatchButton.MUSIC_VOL_UP to ButtonBinding(ButtonActionType.TIMER_TOGGLE, paramInt = 5),
    WatchButton.MUSIC_VOL_DOWN to ButtonBinding(ButtonActionType.RINGER_MODE_CYCLE),
    WatchButton.FIND_PHONE to ButtonBinding(
        if (findPhoneDefaultGemini) ButtonActionType.GEMINI_VOICE else ButtonActionType.CLASSIC_FIND_PHONE
    ),
    WatchButton.CAMERA_SHUTTER to ButtonBinding(ButtonActionType.NONE)
)

fun podcastVideoPreset(current: Map<WatchButton, ButtonBinding>): Map<WatchButton, ButtonBinding> =
    current.toMutableMap().apply {
        this[WatchButton.MUSIC_PREV] = ButtonBinding(ButtonActionType.MEDIA_SEEK_BACK, paramInt = 15)
        this[WatchButton.MUSIC_PLAY_PAUSE] = ButtonBinding(ButtonActionType.MEDIA_PLAY_PAUSE)
        this[WatchButton.MUSIC_NEXT] = ButtonBinding(ButtonActionType.MEDIA_SEEK_FORWARD, paramInt = 15)
        this[WatchButton.MUSIC_VOL_UP] = ButtonBinding(ButtonActionType.VOLUME_UP)
        this[WatchButton.MUSIC_VOL_DOWN] = ButtonBinding(ButtonActionType.VOLUME_DOWN)
    }

fun utilityRemotePreset(current: Map<WatchButton, ButtonBinding>): Map<WatchButton, ButtonBinding> =
    current.toMutableMap().apply {
        this[WatchButton.MUSIC_PREV] = ButtonBinding(ButtonActionType.TAKE_SCREENSHOT)
        this[WatchButton.MUSIC_PLAY_PAUSE] = ButtonBinding(ButtonActionType.FLASHLIGHT_TOGGLE)
        this[WatchButton.MUSIC_NEXT] = ButtonBinding(ButtonActionType.GEMINI_VOICE)
        this[WatchButton.MUSIC_VOL_UP] = ButtonBinding(ButtonActionType.TIMER_TOGGLE, paramInt = 5)
        this[WatchButton.MUSIC_VOL_DOWN] = ButtonBinding(ButtonActionType.RINGER_MODE_CYCLE)
    }

object ButtonBindingsCodec {
    fun encode(map: Map<WatchButton, ButtonBinding>): String {
        val sb = StringBuilder("{")
        var firstEntry = true
        for (btn in WatchButton.entries) {
            val b = map[btn] ?: continue
            if (!firstEntry) sb.append(',')
            firstEntry = false
            appendJsonString(sb, btn.name)
            sb.append(":{")
            sb.append("\"action\":"); appendJsonString(sb, b.action.name)
            sb.append(",\"paramInt\":").append(b.paramInt)
            sb.append(",\"paramText\":"); appendJsonString(sb, b.paramText)
            sb.append(",\"paramMethod\":"); appendJsonString(sb, b.paramMethod)
            sb.append(",\"paramExtra\":"); appendJsonString(sb, b.paramExtra)
            sb.append('}')
        }
        sb.append('}')
        return sb.toString()
    }

    fun decode(raw: String?, findPhoneDefaultGemini: Boolean = true): Map<WatchButton, ButtonBinding> {
        val base = defaultButtonBindings(findPhoneDefaultGemini).toMutableMap()
        if (raw.isNullOrBlank()) return base
        return runCatching {
            val root = MiniJsonParser(raw).parseObject()
            for (btn in WatchButton.entries) {
                val obj = root[btn.name] as? Map<*, *> ?: continue
                val actionStr = obj["action"] as? String ?: continue
                val act = runCatching { ButtonActionType.valueOf(actionStr) }.getOrNull() ?: continue
                val parsedInt = (obj["paramInt"] as? Number)?.toInt()
                    ?: if (act == ButtonActionType.TIMER_TOGGLE) 5 else 15
                base[btn] = ButtonBinding(
                    action = act,
                    paramInt = parsedInt,
                    paramText = obj["paramText"] as? String ?: "",
                    paramMethod = obj["paramMethod"] as? String ?: "POST",
                    paramExtra = obj["paramExtra"] as? String ?: ""
                )
            }
            base
        }.getOrDefault(base)
    }

    private fun appendJsonString(sb: StringBuilder, s: String) {
        sb.append('"')
        for (ch in s) {
            when (ch) {
                '\\' -> sb.append("\\\\")
                '"' -> sb.append("\\\"")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                '\b' -> sb.append("\\b")
                else -> if (ch.code < 0x20) {
                    sb.append("\\u%04x".format(ch.code))
                } else {
                    sb.append(ch)
                }
            }
        }
        sb.append('"')
    }

    private class MiniJsonParser(private val src: String) {
        private var pos = 0

        fun parseObject(): Map<String, Any?> {
            skipWs()
            if (pos >= src.length || src[pos] != '{') throw IllegalArgumentException("Expected '{'")
            pos++
            val map = LinkedHashMap<String, Any?>()
            skipWs()
            if (pos < src.length && src[pos] == '}') {
                pos++
                return map
            }
            while (pos < src.length) {
                skipWs()
                val key = parseString()
                skipWs()
                if (pos >= src.length || src[pos] != ':') throw IllegalArgumentException("Expected ':'")
                pos++
                skipWs()
                val value = parseValue()
                map[key] = value
                skipWs()
                if (pos < src.length && src[pos] == ',') {
                    pos++
                    continue
                }
                if (pos < src.length && src[pos] == '}') {
                    pos++
                    return map
                }
                throw IllegalArgumentException("Malformed object at $pos")
            }
            return map
        }

        private fun parseValue(): Any? {
            skipWs()
            if (pos >= src.length) return null
            return when (src[pos]) {
                '{' -> parseObject()
                '"' -> parseString()
                't' -> { pos += 4; true }
                'f' -> { pos += 5; false }
                'n' -> { pos += 4; null }
                else -> parseLong()
            }
        }

        private fun parseString(): String {
            if (src[pos] != '"') throw IllegalArgumentException("Expected '\"'")
            pos++
            val sb = StringBuilder()
            while (pos < src.length) {
                val ch = src[pos++]
                if (ch == '"') return sb.toString()
                if (ch == '\\' && pos < src.length) {
                    val esc = src[pos++]
                    when (esc) {
                        '"', '\\', '/' -> sb.append(esc)
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000C')
                        'u' -> if (pos + 4 <= src.length) {
                            sb.append(src.substring(pos, pos + 4).toInt(16).toChar())
                            pos += 4
                        }
                        else -> sb.append(esc)
                    }
                } else {
                    sb.append(ch)
                }
            }
            return sb.toString()
        }

        private fun parseLong(): Long {
            val start = pos
            if (src[pos] == '-') pos++
            while (pos < src.length && src[pos].isDigit()) pos++
            return src.substring(start, pos).toLong()
        }

        private fun skipWs() {
            while (pos < src.length && src[pos].isWhitespace()) pos++
        }
    }
}
