package dev.slava.watchai.protocol

import android.os.Build
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.GregorianCalendar
import java.util.Locale
import java.util.TimeZone

object XiaomiCmd {
    const val TYPE_AUTH = 1
    const val TYPE_SYSTEM = 2
    const val TYPE_WATCHFACE = 4
    const val TYPE_NOTIFICATION = 7
    const val TYPE_HEALTH = 8
    const val TYPE_WEATHER = 10
    const val TYPE_MUSIC = 18
    const val TYPE_ALEXA = 19
    const val TYPE_MASS = 22

    // Watchface subtypes
    const val WATCHFACE_LIST = 0
    const val WATCHFACE_SET = 1
    const val WATCHFACE_DELETE = 2
    const val WATCHFACE_INSTALL = 4
    const val WATCHFACE_INSTALL_RESULT = 5

    // Mass upload subtypes
    const val MASS_UPLOAD_START = 0
    const val MASS_TYPE_WATCHFACE = 16

    // Auth subtypes
    const val AUTH_NONCE = 26
    const val AUTH_CONFIRM = 27

    // System subtypes
    const val SYS_BATTERY = 1
    const val SYS_DEVICE_INFO = 2
    const val SYS_CLOCK = 3
    const val SYS_LANGUAGE = 6
    const val SYS_CAMERA_REMOTE_GET = 7
    const val SYS_CAMERA_REMOTE_SET = 8
    const val SYS_FIND_PHONE = 17
    const val SYS_SILENT_MODE_GET = 43
    const val SYS_SILENT_MODE_SET_PHONE = 44
    const val SYS_SILENT_MODE_SET_WATCH = 45

    // Notification subtypes
    const val NOTIF_SEND = 0

    // Music subtypes & keys
    const val MUSIC_GET = 0
    const val MUSIC_SEND = 1
    const val MUSIC_BUTTON = 2
    const val MEDIA_KEY_PLAY = 0
    const val MEDIA_KEY_PAUSE = 1
    const val MEDIA_KEY_PREV = 3
    const val MEDIA_KEY_NEXT = 4
    const val MEDIA_KEY_VOL = 5

    // Weather subtypes
    const val WEATHER_SET_CURRENT = 0
    const val WEATHER_SET_PREFS = 10

    // Alexa subtypes
    const val ALEXA_INSTRUCTION = 0
    const val ALEXA_SYNC_PING = 2

    // Alexa instruction resultTypes observed on Redmi Watch 5 Active
    const val ALEXA_RESULT_START_LISTENING = 0
    const val ALEXA_RESULT_THINKING = 1
    const val ALEXA_RESULT_ERROR = 80
    const val ALEXA_RESULT_SPEAK_TEXT = 262
    const val ALEXA_RESULT_CLEAR_INDICATOR = 265
}

data class MusicSnapshot(
    val isPlaying: Boolean,
    val title: String,
    val artist: String,
    val positionMs: Int,
    val durationMs: Int,
    val volumePercent: Int
)

data class WatchMediaKeyEvent(
    val key: Int,
    val rawVolume: Int,
    val isVolumeUp: Boolean
)

data class WatchfaceEntry(
    val id: String,
    val name: String,
    val active: Boolean,
    val canDelete: Boolean
)

data class MassUploadAck(
    val errno: Int,
    val resumePosition: Int,
    val chunkSize: Int
)

data class WatchfacePrepareReply(
    val status: Int,
    val cmdStatus: Int?,
    val prepareStatus: Int?,
    val expectedSliceLength: Int? = null,
    val prettyProto: String,
    val rawHex: String = "",
    val inferredProto3Zero: Boolean = false
)

object XiaomiMessages {
    private val notifTimestampFormat = SimpleDateFormat("yyyyMMdd'T'HHmmss", Locale.ROOT)

    fun buildAppVerify(phoneNonce: ByteArray): ByteArray = ProtoWriter().apply {
        writeInt32Field(1, XiaomiCmd.TYPE_AUTH)
        writeInt32Field(2, XiaomiCmd.AUTH_NONCE)
        writeMessageField(3) {
            writeMessageField(30) {
                writeBytesField(1, phoneNonce)
            }
        }
    }.toByteArray()

    fun buildCompanionDevice(region: String = "GB"): ByteArray = ProtoWriter().apply {
        writeInt32Field(1, 0) // ANDROID
        writeFloatField(2, Build.VERSION.SDK_INT.toFloat())
        writeStringField(3, Build.MODEL ?: "Android")
        writeInt32Field(4, 92755689)
        writeStringField(5, region.take(2).uppercase(Locale.ROOT).ifEmpty { "GB" })
    }.toByteArray()

    fun buildAppConfirm(encryptedNonces: ByteArray, encryptedDeviceInfo: ByteArray): ByteArray = ProtoWriter().apply {
        writeInt32Field(1, XiaomiCmd.TYPE_AUTH)
        writeInt32Field(2, XiaomiCmd.AUTH_CONFIRM)
        writeMessageField(3) {
            writeMessageField(32) {
                writeBytesField(1, encryptedNonces)
                writeBytesField(2, encryptedDeviceInfo)
            }
        }
    }.toByteArray()

    fun buildSimpleSystem(subtype: Int): ByteArray = ProtoWriter().apply {
        writeInt32Field(1, XiaomiCmd.TYPE_SYSTEM)
        writeInt32Field(2, subtype)
    }.toByteArray()

    fun buildClockSync(): ByteArray {
        val now = GregorianCalendar.getInstance()
        val tz = TimeZone.getDefault()
        val zoneOffset15m = ((now.get(Calendar.ZONE_OFFSET) / 1000) / 60) / 15
        val dstOffset15m = ((now.get(Calendar.DST_OFFSET) / 1000) / 60) / 15

        return ProtoWriter().apply {
            writeInt32Field(1, XiaomiCmd.TYPE_SYSTEM)
            writeInt32Field(2, XiaomiCmd.SYS_CLOCK)
            writeMessageField(4) {
                writeMessageField(4) {
                    writeMessageField(1) {
                        writeInt32Field(1, now.get(Calendar.YEAR))
                        writeInt32Field(2, now.get(Calendar.MONTH) + 1)
                        writeInt32Field(3, now.get(Calendar.DAY_OF_MONTH))
                    }
                    writeMessageField(2) {
                        writeInt32Field(1, now.get(Calendar.HOUR_OF_DAY))
                        writeInt32Field(2, now.get(Calendar.MINUTE))
                        writeInt32Field(3, now.get(Calendar.SECOND))
                        writeInt32Field(4, now.get(Calendar.MILLISECOND))
                    }
                    writeMessageField(3) {
                        writeSint32Field(1, zoneOffset15m)
                        writeSint32Field(2, dstOffset15m)
                        writeStringField(3, tz.id)
                    }
                    writeBoolField(4, false)
                }
            }
        }.toByteArray()
    }

    fun buildFindPhoneAck(value: Int = 1): ByteArray = ProtoWriter().apply {
        writeInt32Field(1, XiaomiCmd.TYPE_SYSTEM)
        writeInt32Field(2, XiaomiCmd.SYS_FIND_PHONE)
        writeMessageField(4) {
            writeInt32Field(5, value)
        }
    }.toByteArray()

    fun buildCameraRemoteSet(enabled: Boolean): ByteArray = ProtoWriter().apply {
        writeInt32Field(1, XiaomiCmd.TYPE_SYSTEM)
        writeInt32Field(2, XiaomiCmd.SYS_CAMERA_REMOTE_SET)
        writeMessageField(4) {
            writeMessageField(15) {
                writeBoolField(1, enabled)
            }
        }
    }.toByteArray()

    fun buildPhoneSilentMode(silent: Boolean): ByteArray = ProtoWriter().apply {
        writeInt32Field(1, XiaomiCmd.TYPE_SYSTEM)
        writeInt32Field(2, XiaomiCmd.SYS_SILENT_MODE_SET_PHONE)
        writeMessageField(4) {
            writeMessageField(37) {
                writeMessageField(1) {
                    writeBoolField(1, silent)
                }
            }
        }
    }.toByteArray()

    fun parseMediaKeyEvent(cmd: ProtoMessage, lastSentVolume: Int = 50): WatchMediaKeyEvent? {
        if (cmd.firstInt(1) != XiaomiCmd.TYPE_MUSIC || cmd.firstInt(2) != XiaomiCmd.MUSIC_BUTTON) {
            return null
        }
        val mediaKey = cmd.firstMessage(20)?.firstMessage(2) ?: return null
        val key = mediaKey.firstInt(1) ?: return null
        val rawVol = mediaKey.firstInt(2) ?: lastSentVolume
        val isVolUp = when {
            key != XiaomiCmd.MEDIA_KEY_VOL -> false
            rawVol > lastSentVolume -> true
            rawVol < lastSentVolume -> false
            else -> rawVol >= 50
        }
        return WatchMediaKeyEvent(
            key = key,
            rawVolume = rawVol,
            isVolumeUp = isVolUp
        )
    }

    fun buildAlexaPing(): ByteArray = ProtoWriter().apply {
        writeInt32Field(1, XiaomiCmd.TYPE_ALEXA)
        writeInt32Field(2, XiaomiCmd.ALEXA_SYNC_PING)
    }.toByteArray()

    fun buildAlexaInstruction(resultType: Int, captionText: String? = null): ByteArray = ProtoWriter().apply {
        writeInt32Field(1, XiaomiCmd.TYPE_ALEXA)
        writeInt32Field(2, XiaomiCmd.ALEXA_INSTRUCTION)
        writeMessageField(21) {
            writeMessageField(1) {
                writeMessageField(1) {
                    writeInt32Field(1, resultType)
                    if (captionText != null) {
                        writeMessageField(6) {
                            writeStringField(1, captionText)
                        }
                    }
                }
            }
        }
    }.toByteArray()

    fun buildMusicInfo(snapshot: MusicSnapshot): ByteArray = ProtoWriter().apply {
        writeInt32Field(1, XiaomiCmd.TYPE_MUSIC)
        writeInt32Field(2, XiaomiCmd.MUSIC_SEND)
        writeMessageField(20) {
            writeMessageField(1) {
                val state = when {
                    snapshot.title.isEmpty() -> 0
                    snapshot.isPlaying -> 1
                    else -> 2
                }
                writeInt32Field(1, state)
                writeInt32Field(2, snapshot.volumePercent.coerceIn(0, 100))
                if (snapshot.title.isNotEmpty()) {
                    writeStringField(4, snapshot.title)
                    writeStringField(5, snapshot.artist)
                    writeInt32Field(6, (snapshot.positionMs / 1000).coerceAtLeast(0))
                    writeInt32Field(7, (snapshot.durationMs / 1000).coerceAtLeast(0))
                }
            }
        }
    }.toByteArray()

    fun buildNotification(
        id: Int,
        title: String,
        body: String,
        appName: String = "Watch AI",
        packageName: String = "dev.slava.watchai"
    ): ByteArray {
        val ts = notifTimestampFormat.format(Date())
        return ProtoWriter().apply {
            writeInt32Field(1, XiaomiCmd.TYPE_NOTIFICATION)
            writeInt32Field(2, XiaomiCmd.NOTIF_SEND)
            writeMessageField(9) {
                writeMessageField(3) {
                    writeMessageField(1) {
                        writeStringField(1, packageName)
                        writeStringField(2, appName)
                        writeStringField(3, title)
                        writeStringField(4, "")
                        writeStringField(5, body)
                        writeStringField(6, ts)
                        writeInt32Field(7, id)
                    }
                }
            }
        }.toByteArray()
    }

    fun buildWeatherPrefsCelsius(): ByteArray = ProtoWriter().apply {
        writeInt32Field(1, XiaomiCmd.TYPE_WEATHER)
        writeInt32Field(2, XiaomiCmd.WEATHER_SET_PREFS)
        writeMessageField(12) {
            writeMessageField(6) {
                writeInt32Field(1, 1) // 1 = Celsius
            }
        }
    }.toByteArray()

    fun buildCurrentWeather(
        locationName: String,
        temperatureC: Int,
        conditionCode: Int,
        humidityPct: Int = 55,
        windBeaufort: Int = 2,
        pressureHpa: Float = 1013f
    ): ByteArray {
        val loc = locationName.trim().ifEmpty { "Watch" }
        val locKey = "accu:${kotlin.math.abs(loc.hashCode()) % 1000000}"
        val isoTs = formatIsoTimestampWithColons(Date())

        return ProtoWriter().apply {
            writeInt32Field(1, XiaomiCmd.TYPE_WEATHER)
            writeInt32Field(2, XiaomiCmd.WEATHER_SET_CURRENT)
            writeMessageField(12) {
                writeMessageField(1) {
                    writeMessageField(1) {
                        writeStringField(1, isoTs)
                        writeStringField(2, "")
                        writeStringField(3, loc)
                        writeStringField(4, locKey)
                        writeBoolField(5, true)
                    }
                    writeInt32Field(2, conditionCode.coerceAtLeast(0))
                    writeMessageField(3) {
                        writeStringField(1, "\u2103")
                        writeSint32Field(2, temperatureC)
                    }
                    writeMessageField(4) {
                        writeStringField(1, "%")
                        writeSint32Field(2, humidityPct.coerceIn(0, 100))
                    }
                    writeMessageField(5) {
                        writeStringField(1, "0")
                        writeSint32Field(2, windBeaufort.coerceAtLeast(0))
                    }
                    writeMessageField(6) {
                        writeStringField(1, "")
                        writeSint32Field(2, 0)
                    }
                    writeMessageField(7) {
                        writeStringField(1, "Unknown")
                        writeSint32Field(2, 0)
                    }
                    writeMessageField(8) {}
                    writeFloatField(9, pressureHpa * 100f)
                }
            }
        }.toByteArray()
    }

    fun buildWatchfaceListRequest(): ByteArray = ProtoWriter().apply {
        writeInt32Field(1, XiaomiCmd.TYPE_WATCHFACE)
        writeInt32Field(2, XiaomiCmd.WATCHFACE_LIST)
    }.toByteArray()

    fun buildWatchfaceSet(id: String): ByteArray = ProtoWriter().apply {
        writeInt32Field(1, XiaomiCmd.TYPE_WATCHFACE)
        writeInt32Field(2, XiaomiCmd.WATCHFACE_SET)
        writeMessageField(6) {
            writeStringField(2, id)
        }
    }.toByteArray()

    fun buildWatchfaceDelete(id: String): ByteArray = ProtoWriter().apply {
        writeInt32Field(1, XiaomiCmd.TYPE_WATCHFACE)
        writeInt32Field(2, XiaomiCmd.WATCHFACE_DELETE)
        writeMessageField(6) {
            writeStringField(2, id)
        }
    }.toByteArray()

    fun buildWatchfaceInstallStart(
        id: String,
        sizeBytes: Int,
        versionCode: Int? = 65536
    ): ByteArray = ProtoWriter().apply {
        writeInt32Field(1, XiaomiCmd.TYPE_WATCHFACE)
        writeInt32Field(2, XiaomiCmd.WATCHFACE_INSTALL)
        writeMessageField(6) {
            writeMessageField(6) {
                writeStringField(1, id)
                writeInt32Field(2, sizeBytes)
                if (versionCode != null) {
                    writeInt32Field(3, versionCode)
                }
            }
        }
    }.toByteArray()

    fun commandStatusLabel(code: Int): String = when (code) {
        0 -> "NO_ERROR"
        1 -> "NOT_SUPPORT"
        2 -> "DEPENDENCY_NOT_READY"
        3 -> "SET_FAILED"
        4 -> "PARAM_ERROR"
        5 -> "BUSY_IN_OTA"
        6 -> "BUSY_IN_UPLOAD_LOG"
        7 -> "BUSY_IN_A2DP"
        255 -> "UNKNOWN"
        else -> "CODE_$code"
    }

    fun parseWatchfaceInstallReply(cmd: ProtoMessage, rawHex: String = ""): WatchfacePrepareReply {
        val cmdStatus = cmd.firstInt(100)
        val wfMsg = runCatching { cmd.firstMessage(6) }.getOrNull()
        val nestedPrepare = runCatching { wfMsg?.firstMessage(9) }.getOrNull()
        val prepareStatus = wfMsg?.firstInt(5) ?: nestedPrepare?.firstInt(2)
        val expectedSlice = nestedPrepare?.firstInt(4)
        val pretty = cmd.toPrettyString()

        if (cmdStatus != null && cmdStatus != 0) {
            return WatchfacePrepareReply(
                status = -(1000 + cmdStatus),
                cmdStatus = cmdStatus,
                prepareStatus = prepareStatus,
                expectedSliceLength = expectedSlice,
                prettyProto = pretty,
                rawHex = rawHex
            )
        }

        if (prepareStatus != null) {
            return WatchfacePrepareReply(
                status = prepareStatus,
                cmdStatus = cmdStatus,
                prepareStatus = prepareStatus,
                expectedSliceLength = expectedSlice,
                prettyProto = pretty,
                rawHex = rawHex
            )
        }

        if (wfMsg != null && wfMsg.fields.isEmpty() && (cmdStatus == null || cmdStatus == 0)) {
            return WatchfacePrepareReply(
                status = 0,
                cmdStatus = cmdStatus,
                prepareStatus = null,
                expectedSliceLength = expectedSlice,
                prettyProto = pretty,
                rawHex = rawHex,
                inferredProto3Zero = true
            )
        }

        return WatchfacePrepareReply(
            status = -1,
            cmdStatus = cmdStatus,
            prepareStatus = null,
            expectedSliceLength = expectedSlice,
            prettyProto = pretty,
            rawHex = rawHex
        )
    }

    fun buildMassUploadRequest(
        dataType: Int = XiaomiCmd.MASS_TYPE_WATCHFACE,
        md5: ByteArray,
        sizeBytes: Int
    ): ByteArray = ProtoWriter().apply {
        writeInt32Field(1, XiaomiCmd.TYPE_MASS)
        writeInt32Field(2, XiaomiCmd.MASS_UPLOAD_START)
        writeMessageField(24) {
            writeMessageField(1) {
                writeInt32Field(1, dataType)
                writeBytesField(2, md5)
                writeInt32Field(3, sizeBytes)
            }
        }
    }.toByteArray()

    fun parseWatchfaceList(cmd: ProtoMessage): List<WatchfaceEntry> {
        val listMsg = cmd.firstMessage(6)?.firstMessage(1) ?: return emptyList()
        return listMsg.allMessages(1).mapNotNull { wf ->
            val id = wf.firstString(1) ?: return@mapNotNull null
            WatchfaceEntry(
                id = id,
                name = wf.firstString(2)?.ifBlank { id } ?: id,
                active = wf.firstInt(3) == 1,
                canDelete = wf.firstInt(4) == 1
            )
        }
    }

    fun parseMassUploadAck(cmd: ProtoMessage): MassUploadAck? {
        val ack = cmd.firstMessage(24)?.firstMessage(2) ?: return null
        return MassUploadAck(
            errno = ack.firstInt(2) ?: 0,
            resumePosition = ack.firstInt(4) ?: 0,
            chunkSize = ack.firstInt(5) ?: 2048
        )
    }

    private fun formatIsoTimestampWithColons(date: Date): String {
        val base = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.ROOT).format(date)
        val tzOffsetMin = TimeZone.getDefault().getOffset(date.time) / 60_000
        val sign = if (tzOffsetMin >= 0) "+" else "-"
        val absMin = kotlin.math.abs(tzOffsetMin)
        val hh = absMin / 60
        val mm = absMin % 60
        return "%s%s%02d:%02d".format(Locale.ROOT, base, sign, hh, mm)
    }
}
