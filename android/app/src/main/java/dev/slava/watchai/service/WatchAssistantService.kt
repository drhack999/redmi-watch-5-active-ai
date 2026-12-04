package dev.slava.watchai.service

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import dev.slava.watchai.MainActivity
import dev.slava.watchai.R
import dev.slava.watchai.WatchAiApp
import dev.slava.watchai.actions.ActionOutcome
import dev.slava.watchai.actions.WatchActionExecutor
import dev.slava.watchai.ai.AiPipeline
import dev.slava.watchai.audio.OpusOggCodec
import dev.slava.watchai.audio.WatchAudioStorage
import dev.slava.watchai.audio.WatchHfpRecorder
import dev.slava.watchai.audio.WatchTtsSpeaker
import dev.slava.watchai.data.AssistantPhase
import dev.slava.watchai.data.ButtonActionType
import dev.slava.watchai.data.ButtonBinding
import dev.slava.watchai.data.ChatEntry
import dev.slava.watchai.data.MediaControlMode
import dev.slava.watchai.data.TriggerMode
import dev.slava.watchai.data.WatchButton
import dev.slava.watchai.presenter.PcPresenterClient
import dev.slava.watchai.protocol.MassUploadAck
import dev.slava.watchai.protocol.MusicSnapshot
import dev.slava.watchai.protocol.ProtoMessage
import dev.slava.watchai.protocol.ProtoWire
import dev.slava.watchai.protocol.WatchfacePackageParser
import dev.slava.watchai.protocol.WatchfacePrepareReply
import dev.slava.watchai.protocol.XiaomiCmd
import dev.slava.watchai.protocol.XiaomiCrypto
import dev.slava.watchai.protocol.XiaomiMessages
import dev.slava.watchai.protocol.XiaomiSessionKeys
import dev.slava.watchai.protocol.XiaomiSppCodec
import dev.slava.watchai.util.SystemProtectionHelper
import dev.slava.watchai.weather.WeatherSyncClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Arrays
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

class WatchAssistantService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val store by lazy { WatchAiApp.instance.store }
    private val aiPipeline = AiPipeline()
    private lateinit var hfpRecorder: WatchHfpRecorder
    private lateinit var ttsSpeaker: WatchTtsSpeaker
    private lateinit var actionExecutor: WatchActionExecutor

    private var connectionLoopJob: Job? = null
    private val reconnectSignal = Channel<Boolean>(Channel.CONFLATED)
    private var activeSocket: BluetoothSocket? = null
    private var inStreamRef: InputStream? = null
    private var outStream: OutputStream? = null
    private val writeLock = Any()

    private var sessionKeys: XiaomiSessionKeys? = null
    @Volatile
    private var authVerified = false
    @Volatile
    private var sessionReachedAuth = false
    @Volatile
    private var lastRxMs = 0L
    @Volatile
    private var lastTxMs = 0L
    @Volatile
    private var disconnectReason: String? = null
    private var phoneNonce: ByteArray? = null
    private val txSeq = AtomicInteger(0)
    private val notifIdGen = AtomicInteger(100)

    // Active Alexa Channel 3 voice capture state
    private val voiceCaptureLock = Any()
    private var alexaCapturing = false
    private var alexaCaptureStartMs = 0L
    private var alexaLastSpeechMs = 0L
    private var alexaSpeechDetected = false
    private val alexaOpusFrames = mutableListOf<ByteArray>()
    private val alexaPcmOut = ByteArrayOutputStream()
    private var streamingDecoder: MediaCodec? = null
    private var streamingDecoderSampleRate = 48000
    private var streamingDecoderChannels = 1
    private var streamingPtsUs = 0L
    private var alexaVadJob: Job? = null
    private var aiJob: Job? = null
    private var keepAliveJob: Job? = null
    private var weatherSyncJob: Job? = null
    private var slideResetJob: Job? = null
    private var customScreenResetJob: Job? = null
    private var timerJob: Job? = null
    private var uploadJob: Job? = null
    private val uploadWindow = XiaomiSppCodec.SppV2SlidingWindow()
    private val uploadAckSignal = Channel<Unit>(Channel.CONFLATED)
    @Volatile
    private var watchfaceInstallStatusWaiter: CompletableDeferred<WatchfacePrepareReply>? = null
    @Volatile
    private var massUploadAckWaiter: CompletableDeferred<MassUploadAck>? = null
    @Volatile
    private var watchfaceInstallResultWaiter: CompletableDeferred<Int>? = null
    @Volatile
    private var lastWatchfaceTxHex: String = ""
    @Volatile
    private var lastWatchfaceTxPretty: String = ""
    private var slideToggleActive = true
    @Volatile
    private var lastSentWatchVolume = 50
    private var lastStatusNotificationText = "Инициализация Watch AI..."
    private val runtimeEventReceiver = WatchAutoConnectReceiver()
    private var runtimeReceiverRegistered = false

    override fun onCreate() {
        super.onCreate()
        instance = this
        hfpRecorder = WatchHfpRecorder(this)
        ttsSpeaker = WatchTtsSpeaker(this) { dir, tag, msg ->
            store.addLog(dir, tag, msg)
        }
        actionExecutor = WatchActionExecutor(this, store) { needMic ->
            runCatching { startForegroundCompat(lastStatusNotificationText, includeMicrophone = needMic) }
        }
        createNotificationChannel()
        registerRuntimeReceivers()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        if (action == ACTION_STOP) {
            disconnectAndStop()
            return START_NOT_STICKY
        }

        startForegroundCompat(lastStatusNotificationText)
        ensureConnectionLoopRunning()

        when (action) {
            ACTION_TOGGLE_MEDIA_MODE -> toggleMediaMode()
            ACTION_RECONNECT -> forceReconnect("Ручное переподключение")
            ACTION_CONNECT_IF_IDLE -> wakeReconnectIfIdle("Событие системы")
            ACTION_START -> {
                if (activeSocket == null) {
                    reconnectSignal.trySend(true)
                }
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        unregisterRuntimeReceivers()
        keepAliveJob?.cancel()
        weatherSyncJob?.cancel()
        slideResetJob?.cancel()
        customScreenResetJob?.cancel()
        timerJob?.cancel()
        connectionLoopJob?.cancel()
        closeSocket()
        stopStreamingOpusDecoder()
        actionExecutor.release()
        ttsSpeaker.shutdown()
        serviceScope.cancel()
        WatchAiTileService.requestUpdate(this)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun registerRuntimeReceivers() {
        if (runtimeReceiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(runtimeEventReceiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                registerReceiver(runtimeEventReceiver, filter)
            }
            runtimeReceiverRegistered = true
        }
    }

    private fun unregisterRuntimeReceivers() {
        if (!runtimeReceiverRegistered) return
        runCatching { unregisterReceiver(runtimeEventReceiver) }
        runtimeReceiverRegistered = false
    }

    private fun startForegroundCompat(text: String, includeMicrophone: Boolean = false) {
        lastStatusNotificationText = text
        val notif = buildForegroundNotification(text)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val baseType = ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            val types = if (includeMicrophone && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                baseType or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            } else {
                baseType
            }
            startForeground(FG_NOTIFICATION_ID, notif, types)
        } else {
            startForeground(FG_NOTIFICATION_ID, notif)
        }
    }

    private fun updateForegroundNotification(text: String) {
        lastStatusNotificationText = text
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(FG_NOTIFICATION_ID, buildForegroundNotification(text))
    }

    private fun buildForegroundNotification(text: String): Notification {
        val runtime = store.runtime.value
        val mode = store.settings.value.mediaMode
        val batteryStr = runtime.batteryPercent?.let { " ($it%)" }.orEmpty()
        val stateTitle = when (runtime.phase) {
            AssistantPhase.DISCONNECTED -> "Watch AI - Отключено"
            AssistantPhase.CONNECTING -> "Watch AI - Подключение..."
            else -> "Watch AI - Подключено$batteryStr"
        }

        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val reconnectIntent = PendingIntent.getService(
            this,
            3,
            Intent(this, WatchAssistantService::class.java).apply { action = ACTION_RECONNECT },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val toggleIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, WatchAssistantService::class.java).apply { action = ACTION_TOGGLE_MEDIA_MODE },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, WatchAssistantService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val modeActionLabel = "Режим: ${mode.shortLabel}"
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(stateTitle)
            .setContentText("Кнопки: ${mode.shortLabel} - $text")
            .setSmallIcon(R.drawable.ic_launcher_vector)
            .setContentIntent(openIntent)
            .addAction(0, "Переподключить", reconnectIntent)
            .addAction(0, modeActionLabel, toggleIntent)
            .addAction(0, "Отключить", stopIntent)
            .setOngoing(true)
            .setSilent(true)
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(
                CHANNEL_ID,
                "Watch AI Bluetooth Link",
                NotificationManager.IMPORTANCE_LOW
            )
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(ch)
        }
    }

    private data class SessionOutcome(
        val authReached: Boolean,
        val waitForBluetoothOn: Boolean = false
    )

    private fun ensureConnectionLoopRunning() {
        if (connectionLoopJob?.isActive == true) return
        connectionLoopJob = serviceScope.launch {
            val backoffMs = longArrayOf(2_000L, 4_000L, 8_000L, 15_000L, 30_000L)
            var backoffIdx = 0

            while (isActive) {
                val settings = store.settings.value
                if (settings.watchMac.isBlank()) {
                    setPhase(AssistantPhase.DISCONNECTED, "Укажите Bluetooth MAC часов в Настройках")
                    store.addLog("SYS", "SYS", "Ожидание Bluetooth MAC адреса часов в Настройках")
                    withTimeoutOrNull(8_000L) { reconnectSignal.receive() }
                    continue
                }
                val authKeyBytes = runCatching { XiaomiCrypto.parseHexKey(settings.authKeyHex) }.getOrNull()
                if (authKeyBytes == null) {
                    setPhase(AssistantPhase.DISCONNECTED, "Укажите 32-hex Auth Key в настройках")
                    store.addLog("SYS", "AUTH", "Ожидание корректного Auth Key (32 hex-символа)")
                    withTimeoutOrNull(8_000L) { reconnectSignal.receive() }
                    continue
                }

                if (!SystemProtectionHelper.hasBtConnectPermission(this@WatchAssistantService)) {
                    setPhase(AssistantPhase.DISCONNECTED, "Нужно право Bluetooth Connect")
                    store.addLog("SYS", "SYS", "Нет права BLUETOOTH_CONNECT")
                    withTimeoutOrNull(8_000L) { reconnectSignal.receive() }
                    continue
                }

                val outcome = runSingleSession(settings.watchMac, authKeyBytes)
                if (!isActive) break

                if (outcome.authReached) {
                    backoffIdx = 0
                }

                if (!store.settings.value.autoConnect) {
                    setPhase(AssistantPhase.DISCONNECTED, "Автопереподключение выключено")
                    reconnectSignal.receive()
                    backoffIdx = 0
                    continue
                }

                if (outcome.waitForBluetoothOn) {
                    setPhase(AssistantPhase.DISCONNECTED, "Bluetooth выключен (ожидание)")
                    reconnectSignal.receive()
                    backoffIdx = 0
                    continue
                }

                val delayMs = backoffMs[backoffIdx.coerceAtMost(backoffMs.lastIndex)]
                if (!outcome.authReached && backoffIdx < backoffMs.lastIndex) {
                    backoffIdx++
                }
                store.addLog("SYS", "SYS", "Повторное подключение через ${delayMs / 1000}с...")
                setPhase(AssistantPhase.DISCONNECTED, "Переподключение через ${delayMs / 1000}с")
                val manualWake = withTimeoutOrNull(delayMs) { reconnectSignal.receive() }
                if (manualWake == true) {
                    backoffIdx = 0
                }
            }
        }
    }

    fun forceReconnect(reason: String) {
        disconnectReason = reason
        store.addLog("SYS", "SYS", "Принудительное переподключение: $reason")
        closeSocket()
        reconnectSignal.trySend(true)
    }

    fun wakeReconnectIfIdle(reason: String) {
        if (!store.settings.value.autoConnect) return
        if (activeSocket == null && !authVerified) {
            store.addLog("SYS", "SYS", "Пробуждение автоподключения: $reason")
            reconnectSignal.trySend(true)
        }
    }

    fun onBluetoothTurnedOff() {
        disconnectReason = "Bluetooth выключен на телефоне"
        store.addLog("SYS", "SYS", "Bluetooth выключен -> закрытие SPP сокета")
        closeSocket()
    }

    @SuppressLint("MissingPermission")
    private suspend fun runSingleSession(mac: String, authKey: ByteArray): SessionOutcome {
        closeSocket()
        resetSessionState()
        setPhase(AssistantPhase.CONNECTING, "Подключение SPP к $mac...")
        store.addLog("SYS", "SYS", "Подключение RFCOMM SPP к $mac...")

        val btMgr = getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
        val adapter: BluetoothAdapter? = btMgr.adapter
        if (adapter == null || !adapter.isEnabled) {
            store.addLog("SYS", "SYS", "Bluetooth выключен на телефоне")
            return SessionOutcome(authReached = false, waitForBluetoothOn = true)
        }

        val device = runCatching { adapter.getRemoteDevice(mac.trim().uppercase()) }.getOrNull()
        if (device == null) {
            setPhase(AssistantPhase.DISCONNECTED, "Некорректный MAC: $mac")
            return SessionOutcome(authReached = false)
        }

        // Cancel active BT discovery before RFCOMM connect to avoid Service discovery failed errors
        runCatching {
            if (adapter.isDiscovering) {
                adapter.cancelDiscovery()
            }
        }

        val socket = try {
            device.createRfcommSocketToServiceRecord(SPP_UUID)
        } catch (e: Throwable) {
            setPhase(AssistantPhase.DISCONNECTED, "Нет прав BT или ошибка сокета: ${e.message}")
            store.addLog("SYS", "SYS", "createRfcommSocket (${e.javaClass.simpleName}): ${e.message}")
            return SessionOutcome(authReached = false)
        }

        var readStream: InputStream? = null
        return try {
            val connectTimeoutJob = serviceScope.launch {
                delay(12_000L)
                if (activeSocket == null) {
                    disconnectReason = "SocketTimeout: таймаут connect > 12с"
                    runCatching { socket.close() }
                }
            }
            try {
                socket.connect()
            } finally {
                connectTimeoutJob.cancel()
            }

            synchronized(writeLock) {
                activeSocket = socket
                readStream = socket.inputStream
                inStreamRef = readStream
                outStream = socket.outputStream
            }
            val now = System.currentTimeMillis()
            lastRxMs = now
            lastTxMs = now
            store.addLog("SYS", "SYS", "RFCOMM сокет подключен, отправка V1 version probe")

            writeRaw(XiaomiSppCodec.V1_VERSION_PROBE)

            // Fallback timer in case V1 response is slow
            val versionTimeout = serviceScope.launch {
                delay(2_200)
                if (sessionKeys == null && phoneNonce == null && activeSocket === socket) {
                    store.addLog("SYS", "AUTH", "V1 probe timeout, запуск SessionConfig V2")
                    sendSessionStart()
                }
            }

            val streamBuf = XiaomiSppCodec.StreamBuffer()
            val rxChunk = ByteArray(2048)
            val stream = readStream!!
            while (serviceScope.isActive && activeSocket === socket) {
                val read = stream.read(rxChunk)
                if (read == -1) {
                    if (disconnectReason == null) {
                        disconnectReason = "EOF (удалённая сторона: часы или Mi Fitness закрыли сокет)"
                    }
                    break
                }
                if (read == 0) continue
                lastRxMs = System.currentTimeMillis()
                val items = streamBuf.append(rxChunk, read)
                for (item in items) {
                    when (item) {
                        is XiaomiSppCodec.StreamItem.V1Version -> {
                            versionTimeout.cancel()
                            store.addLog(
                                "RX",
                                "AUTH",
                                "V1 Version: ${item.raw.toHex()}",
                                item.raw.toHex()
                            )
                            sendSessionStart()
                        }
                        is XiaomiSppCodec.StreamItem.V2Frame -> {
                            handleV2Frame(item.frame, authKey)
                        }
                    }
                }
            }
            versionTimeout.cancel()
            SessionOutcome(authReached = sessionReachedAuth)
        } catch (e: IOException) {
            if (disconnectReason == null) {
                val msg = e.message.orEmpty()
                disconnectReason = when {
                    msg.contains("read failed", ignoreCase = true) ||
                        msg.contains("bt socket closed", ignoreCase = true) ->
                        "IOException (read failed / socket closed): сокет перехвачен Mi Fitness или часы вне зоны"
                    msg.contains("Connection reset", ignoreCase = true) ->
                        "IOException (Connection reset): часы сбросили SPP соединение"
                    msg.contains("Software caused connection abort", ignoreCase = true) ->
                        "IOException (Connection abort): BT-стек прервал сокет"
                    msg.contains("timeout", ignoreCase = true) ->
                        "SocketTimeout (IOException): $msg"
                    else -> "IOException (${e.javaClass.simpleName}): $msg"
                }
            }
            store.addLog("SYS", "SYS", "Разрыв SPP: $disconnectReason")
            SessionOutcome(authReached = sessionReachedAuth)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            if (disconnectReason == null) {
                disconnectReason = "${e.javaClass.simpleName}: ${e.message}"
            }
            store.addLog("SYS", "SYS", "Session error: $disconnectReason")
            SessionOutcome(authReached = sessionReachedAuth)
        } finally {
            keepAliveJob?.cancel()
            weatherSyncJob?.cancel()
            val finalReason = disconnectReason ?: "Сессия завершена"
            store.addLog("SYS", "SYS", "Отключено: $finalReason")
            closeSocket()
            resetSessionState()
            setPhase(AssistantPhase.DISCONNECTED, finalReason.take(64))
        }
    }

    private fun resetSessionState() {
        sessionKeys = null
        authVerified = false
        sessionReachedAuth = false
        phoneNonce = null
        txSeq.set(0)
        uploadJob?.cancel()
        uploadWindow.clear()
        watchfaceInstallStatusWaiter?.cancel()
        massUploadAckWaiter?.cancel()
        watchfaceInstallResultWaiter?.cancel()
        store.updateRuntime { it.copy(watchfaceUploadActive = false) }
        cancelAlexaCapture(sendInterruptLog = false)
    }

    private fun sendSessionStart() {
        val frame = XiaomiSppCodec.encodeSessionStart()
        synchronized(writeLock) {
            txSeq.set(0)
            writeRawLocked(frame)
        }
        store.addLog("TX", "AUTH", "SESSION_CONFIG START", frame.toHex())
    }

    private fun handleV2Frame(frame: XiaomiSppCodec.Frame, authKey: ByteArray) {
        when (frame.type) {
            XiaomiSppCodec.TYPE_ACK -> {
                lastRxMs = System.currentTimeMillis()
                if (uploadWindow.onAck(frame.seq) > 0) {
                    uploadAckSignal.trySend(Unit)
                }
            }
            XiaomiSppCodec.TYPE_NACK -> {
                val expected = frame.seq and 0xFF
                store.addLog("RX", "SYS", "Watch NACK expectedSeq=$expected (local=${txSeq.get() and 0xFF})")
                if (!uploadWindow.isEmpty()) {
                    val toResend = uploadWindow.onNack(expected)
                    uploadAckSignal.trySend(Unit)
                    if (toResend.isNotEmpty()) {
                        synchronized(writeLock) {
                            for (pkt in toResend) {
                                if (!writeRawLocked(pkt)) break
                            }
                        }
                    }
                } else {
                    synchronized(writeLock) {
                        txSeq.set(expected)
                    }
                }
            }
            XiaomiSppCodec.TYPE_SESSION_CONFIG -> {
                val op = frame.payload.firstOrNull()?.toInt()?.and(0xFF) ?: -1
                store.addLog("RX", "AUTH", "SESSION_CONFIG op=$op", frame.payload.toHex())
                if (op == 2 && phoneNonce == null) {
                    val nonce = XiaomiCrypto.randomBytes(16)
                    phoneNonce = nonce
                    val cmd = XiaomiMessages.buildAppVerify(nonce)
                    sendPlaintextAuth(cmd, "AppVerify (1,26)")
                }
            }
            XiaomiSppCodec.TYPE_DATA -> {
                // Immediately ACK inbound DATA so the watch TX window (3) stays open
                writeRaw(XiaomiSppCodec.encodeAck(frame.seq))

                val dataPkt = XiaomiSppCodec.decodeDataPayload(frame.payload) ?: return
                val plainBody = if (dataPkt.opCode == XiaomiSppCodec.OP_ENCRYPTED) {
                    val keys = sessionKeys ?: run {
                        store.addLog("RX", "SYS", "Получен шифрованный пакет до завершения Auth")
                        return
                    }
                    XiaomiCrypto.aesCtrV2(keys.decryptionKey, dataPkt.body, encrypt = false)
                } else {
                    dataPkt.body
                }

                when (dataPkt.channel) {
                    XiaomiSppCodec.CHANNEL_PROTOBUF -> handleProtobufPacket(plainBody, authKey)
                    XiaomiSppCodec.CHANNEL_VOICE -> handleVoiceChannelPacket(plainBody)
                    else -> store.addLog(
                        "RX",
                        "CH${dataPkt.channel}",
                        "Data len=${plainBody.size}",
                        plainBody.takeHex(32)
                    )
                }
            }
        }
    }

    private fun handleProtobufPacket(plainBytes: ByteArray, authKey: ByteArray) {
        val cmd = runCatching { ProtoWire.parse(plainBytes) }.getOrElse {
            store.addLog("RX", "SYS", "Protobuf parse error: ${it.message}", plainBytes.takeHex(32))
            return
        }
        val type = cmd.firstInt(1) ?: -1
        val subtype = cmd.firstInt(2) ?: -1

        when (type) {
            XiaomiCmd.TYPE_AUTH -> handleAuthCommand(subtype, cmd, authKey)
            XiaomiCmd.TYPE_SYSTEM -> handleSystemCommand(subtype, cmd)
            XiaomiCmd.TYPE_WATCHFACE -> handleWatchfaceCommand(subtype, cmd, plainBytes)
            XiaomiCmd.TYPE_MUSIC -> handleMusicCommand(subtype, cmd)
            XiaomiCmd.TYPE_MASS -> handleMassCommand(subtype, cmd, plainBytes)
            XiaomiCmd.TYPE_WEATHER -> {
                store.addLog("RX", "WEATHER", "Weather 10,$subtype ${cmd.toPrettyString()}")
                if (subtype == 3 && store.settings.value.weatherSyncEnabled) {
                    syncWeatherNow()
                }
            }
            XiaomiCmd.TYPE_ALEXA -> {
                store.addLog("RX", "ALEXA", "CMD 19,$subtype ${cmd.toPrettyString()}")
            }
            else -> {
                store.addLog("RX", "SYS", "CMD $type,$subtype ${cmd.toPrettyString()}")
            }
        }
    }

    private fun handleAuthCommand(subtype: Int, cmd: ProtoMessage, authKey: ByteArray) {
        val auth = cmd.firstMessage(3) ?: return
        when (subtype) {
            XiaomiCmd.AUTH_NONCE -> {
                val devVerify = auth.firstMessage(31) ?: return
                val wNonce = devVerify.firstBytes(1) ?: return
                val wHmac = devVerify.firstBytes(2) ?: return
                val pNonce = phoneNonce ?: return

                val keys = XiaomiCrypto.deriveSessionKeys(authKey, pNonce, wNonce)
                val expectedHmac = XiaomiCrypto.hmacSha256(keys.decryptionKey, wNonce + pNonce)
                if (!Arrays.equals(expectedHmac, wHmac)) {
                    disconnectReason = "Неверный Auth Key (HMAC mismatch)"
                    store.addLog("RX", "AUTH", "ОШИБКА: HMAC часов не совпал! Проверьте Auth Key!")
                    setPhase(AssistantPhase.DISCONNECTED, "Неверный Auth Key")
                    closeSocket()
                    return
                }
                sessionKeys = keys
                store.addLog("RX", "AUTH", "DeviceVerify HMAC OK, отправка AppConfirm")

                val encNonces = XiaomiCrypto.hmacSha256(keys.encryptionKey, pNonce + wNonce)
                val companion = XiaomiMessages.buildCompanionDevice("GB")
                val encDevInfo = XiaomiCrypto.aesCcmEncrypt(keys.encryptionKey, keys.encryptionNonce, 0, companion)
                sendPlaintextAuth(XiaomiMessages.buildAppConfirm(encNonces, encDevInfo), "AppConfirm (1,27)")
            }

            XiaomiCmd.AUTH_CONFIRM -> {
                authVerified = true
                sessionReachedAuth = true
                disconnectReason = null
                store.addLog("RX", "AUTH", "Авторизация успешна! Канал зашифрован.")
                setPhase(AssistantPhase.READY, "Подключено к Redmi Watch 5 Active")
                sendPostAuthInit()
            }
        }
    }

    private fun sendPostAuthInit() {
        serviceScope.launch {
            sendEncryptedCommand(XiaomiMessages.buildSimpleSystem(XiaomiCmd.SYS_DEVICE_INFO), "SYS", "GetDeviceInfo (2,2)")
            delay(80)
            sendEncryptedCommand(XiaomiMessages.buildSimpleSystem(XiaomiCmd.SYS_BATTERY), "SYS", "GetBattery (2,1)")
            delay(80)
            sendEncryptedCommand(XiaomiMessages.buildClockSync(), "SYS", "ClockSync (2,3)")
            delay(80)
            sendEncryptedCommand(XiaomiMessages.buildSimpleSystem(XiaomiCmd.SYS_CAMERA_REMOTE_GET), "SYS", "GetCameraRemote (2,7)")
            delay(80)
            sendEncryptedCommand(XiaomiMessages.buildCameraRemoteSet(true), "SYS", "EnableCameraRemote (2,8)")
            delay(80)
            sendEncryptedCommand(XiaomiMessages.buildAlexaPing(), "ALEXA", "AlexaInit (19,2)")
            delay(80)
            sendEncryptedCommand(XiaomiMessages.buildWatchfaceListRequest(), "WF", "GetWatchfaces (4,0)")
            delay(100)
            if (store.settings.value.mediaMode != MediaControlMode.MUSIC) {
                refreshWatchMediaScreen()
            }
            startKeepAliveLoop()
            startWeatherSyncLoop()
        }
    }

    private fun startKeepAliveLoop() {
        keepAliveJob?.cancel()
        keepAliveJob = serviceScope.launch {
            while (isActive && authVerified) {
                delay(45_000L)
                if (!authVerified || activeSocket == null) break
                val now = System.currentTimeMillis()
                if (now - lastRxMs > 140_000L) {
                    if (uploadJob?.isActive == true) continue
                    disconnectReason = "KeepAlive Timeout: нет ответа от часов >140с"
                    store.addLog("SYS", "SYS", disconnectReason!!)
                    closeSocket()
                    break
                }
                if (now - lastTxMs >= 40_000L && now - lastRxMs >= 40_000L) {
                    sendEncryptedCommand(
                        XiaomiMessages.buildSimpleSystem(XiaomiCmd.SYS_BATTERY),
                        "SYS",
                        "KeepAlive GetBattery (2,1)"
                    )
                }
            }
        }
    }

    private fun handleSystemCommand(subtype: Int, cmd: ProtoMessage) {
        when (subtype) {
            XiaomiCmd.SYS_BATTERY -> {
                val level = cmd.firstMessage(4)?.firstMessage(2)?.firstMessage(1)?.firstInt(1)
                if (level != null) {
                    store.updateRuntime { it.copy(batteryPercent = level) }
                    store.addLog("RX", "SYS", "Батарея часов: $level%")
                    updateForegroundNotification("Подключено - Батарея $level%")
                    WatchAiTileService.requestUpdate(this)
                }
            }
            XiaomiCmd.SYS_CLOCK -> {
                store.addLog("RX", "SYS", "Запрос времени от часов (2,3) -> ответ ClockSync")
                sendEncryptedCommand(XiaomiMessages.buildClockSync(), "SYS", "ClockSync reply (2,3)")
            }
            XiaomiCmd.SYS_DEVICE_INFO -> {
                val info = cmd.firstMessage(4)?.firstMessage(3)
                val fw = info?.firstString(2).orEmpty()
                val model = info?.firstString(4).orEmpty()
                store.updateRuntime { it.copy(firmware = fw, deviceModel = model) }
                store.addLog("RX", "SYS", "DeviceInfo: $model fw=$fw")
            }
            XiaomiCmd.SYS_CAMERA_REMOTE_GET -> {
                val enabled = cmd.firstMessage(4)?.firstMessage(15)?.firstInt(1) == 1
                store.updateRuntime { it.copy(cameraRemoteSupported = true) }
                store.addLog("RX", "SYS", "CameraRemote supported, enabled=$enabled")
                if (!enabled) {
                    sendEncryptedCommand(XiaomiMessages.buildCameraRemoteSet(true), "SYS", "EnableCameraRemote (2,8)")
                }
            }
            XiaomiCmd.SYS_CAMERA_REMOTE_SET -> {
                store.addLog("RX", "SYS", "CameraRemote SET status=${cmd.firstInt(100)}")
            }
            XiaomiCmd.SYS_SILENT_MODE_GET -> {
                val am = getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
                val silent = am.ringerMode != android.media.AudioManager.RINGER_MODE_NORMAL
                sendEncryptedCommand(XiaomiMessages.buildPhoneSilentMode(silent), "SYS", "PhoneSilentMode reply=$silent")
            }
            XiaomiCmd.SYS_SILENT_MODE_SET_WATCH -> {
                val silent = cmd.firstMessage(4)?.firstMessage(37)?.firstMessage(1)?.firstInt(1) == 1
                store.addLog("RX", "SYS", "Watch SilentMode toggle=$silent")
            }
            XiaomiCmd.SYS_FIND_PHONE -> {
                val state = cmd.firstMessage(4)?.firstInt(5) ?: 0
                store.addLog("RX", "FIND", "FindPhone signal=$state")
                val binding = store.settings.value.buttonBindings[WatchButton.FIND_PHONE]
                    ?: ButtonBinding(ButtonActionType.GEMINI_VOICE)
                if (state == 0) {
                    if (binding.action == ButtonActionType.CLASSIC_FIND_PHONE) {
                        actionExecutor.startClassicFindPhone()
                    } else {
                        sendEncryptedCommand(XiaomiMessages.buildFindPhoneAck(1), "FIND", "Ack FindPhone (2,17)")
                        if (binding.action != ButtonActionType.NONE) {
                            executeWatchButton(WatchButton.FIND_PHONE)
                        }
                    }
                } else {
                    actionExecutor.stopClassicFindPhone()
                }
            }
            else -> {
                store.addLog("RX", "SYS", "SYS 2,$subtype ${cmd.toPrettyString()}")
            }
        }
    }

    private fun handleMusicCommand(subtype: Int, cmd: ProtoMessage) {
        val settings = store.settings.value
        when (settings.mediaMode) {
            MediaControlMode.SLIDES -> {
                handleSlidesMediaCommand(subtype, cmd)
                return
            }
            MediaControlMode.CUSTOM -> {
                handleCustomMediaCommand(subtype, cmd)
                return
            }
            MediaControlMode.MUSIC -> Unit
        }
        if (!settings.passThroughMusic) {
            store.addLog("RX", "MUSIC", "Игнор Music 18,$subtype (отключено в настройках)")
            return
        }
        when (subtype) {
            XiaomiCmd.MUSIC_GET -> {
                val snap = WatchMediaListenerService.getMusicSnapshot(this)
                lastSentWatchVolume = snap.volumePercent
                store.updateRuntime {
                    it.copy(
                        currentMusicTitle = snap.title,
                        currentMusicArtist = snap.artist,
                        currentMusicPlaying = snap.isPlaying
                    )
                }
                sendEncryptedCommand(
                    XiaomiMessages.buildMusicInfo(snap),
                    "MUSIC",
                    "MusicSync play=${snap.isPlaying} '${snap.title.take(20)}'"
                )
            }
            XiaomiCmd.MUSIC_BUTTON -> {
                val ev = XiaomiMessages.parseMediaKeyEvent(cmd, lastSentWatchVolume)
                if (ev == null) {
                    store.addLog("RX", "MUSIC", "Unknown MusicButton: ${cmd.toPrettyString()}")
                    return
                }
                store.addLog("RX", "MUSIC", "MusicButton key=${ev.key} vol=${ev.rawVolume} (up=${ev.isVolumeUp})")
                WatchMediaListenerService.handleWatchMediaButton(this, ev)
                serviceScope.launch {
                    delay(120)
                    val snap = WatchMediaListenerService.getMusicSnapshot(this@WatchAssistantService)
                    lastSentWatchVolume = snap.volumePercent
                    sendEncryptedCommand(XiaomiMessages.buildMusicInfo(snap), "MUSIC", "MusicUpdate")
                }
            }
            else -> {
                store.addLog("RX", "MUSIC", "Music 18,$subtype ${cmd.toPrettyString()}")
            }
        }
    }

    private fun handleCustomMediaCommand(subtype: Int, cmd: ProtoMessage) {
        when (subtype) {
            XiaomiCmd.MUSIC_GET -> {
                pushCustomIdleScreen()
            }
            XiaomiCmd.MUSIC_BUTTON -> {
                val ev = XiaomiMessages.parseMediaKeyEvent(cmd, lastSentWatchVolume)
                if (ev == null) {
                    store.addLog("RX", "PULT", "Unknown MusicButton: ${cmd.toPrettyString()}")
                    return
                }
                val btn = when (ev.key) {
                    XiaomiCmd.MEDIA_KEY_PREV -> WatchButton.MUSIC_PREV
                    XiaomiCmd.MEDIA_KEY_PLAY, XiaomiCmd.MEDIA_KEY_PAUSE -> WatchButton.MUSIC_PLAY_PAUSE
                    XiaomiCmd.MEDIA_KEY_NEXT -> WatchButton.MUSIC_NEXT
                    XiaomiCmd.MEDIA_KEY_VOL -> if (ev.isVolumeUp) WatchButton.MUSIC_VOL_UP else WatchButton.MUSIC_VOL_DOWN
                    else -> {
                        store.addLog("RX", "PULT", "Неизвестная кнопка key=${ev.key} vol=${ev.rawVolume}")
                        return
                    }
                }
                executeWatchButton(btn)
            }
            else -> {
                store.addLog("RX", "PULT", "Pult 18,$subtype ${cmd.toPrettyString()}")
            }
        }
    }

    private fun handleSlidesMediaCommand(subtype: Int, cmd: ProtoMessage) {
        val settings = store.settings.value
        when (subtype) {
            XiaomiCmd.MUSIC_GET -> {
                val artistLabel = store.runtime.value.pcProfileName
                    .ifBlank { "${settings.pcHost}:${settings.pcPort}" }
                    .take(16)
                val snap = MusicSnapshot(
                    isPlaying = slideToggleActive,
                    title = "SLIDE: READY",
                    artist = artistLabel,
                    positionMs = 0,
                    durationMs = 0,
                    volumePercent = 50
                )
                sendEncryptedCommand(XiaomiMessages.buildMusicInfo(snap), "SLIDES", "SlidesSync")
            }
            XiaomiCmd.MUSIC_BUTTON -> {
                val ev = XiaomiMessages.parseMediaKeyEvent(cmd, lastSentWatchVolume)
                if (ev == null) {
                    store.addLog("RX", "SLIDES", "Unknown Slides button: ${cmd.toPrettyString()}")
                    return
                }
                val action = when (ev.key) {
                    XiaomiCmd.MEDIA_KEY_NEXT -> "next"
                    XiaomiCmd.MEDIA_KEY_PREV -> "prev"
                    XiaomiCmd.MEDIA_KEY_PLAY, XiaomiCmd.MEDIA_KEY_PAUSE -> {
                        slideToggleActive = !slideToggleActive
                        "play"
                    }
                    XiaomiCmd.MEDIA_KEY_VOL -> if (ev.isVolumeUp) "vol_up" else "vol_down"
                    else -> {
                        store.addLog("RX", "SLIDES", "Неизвестная кнопка key=${ev.key} vol=${ev.rawVolume}")
                        return
                    }
                }
                val instantLabel = when (action) {
                    "next" -> ">> Next"
                    "prev" -> "<< Prev"
                    "play" -> "[F5 / Black]"
                    "vol_up" -> "[Start F5]"
                    else -> "[Blank / Esc]"
                }
                store.addLog("RX", "SLIDES", "Кнопка часов key=${ev.key} -> $action (${settings.pcHost}:${settings.pcPort})")
                lastSentWatchVolume = 50

                sendEncryptedCommand(
                    XiaomiMessages.buildMusicInfo(
                        MusicSnapshot(
                            isPlaying = slideToggleActive,
                            title = instantLabel.take(16),
                            artist = store.runtime.value.pcProfileName.ifBlank { "Slides PC" }.take(16),
                            positionMs = 0,
                            durationMs = 0,
                            volumePercent = 50
                        )
                    ),
                    "SLIDES",
                    "Confirm $instantLabel"
                )

                slideResetJob?.cancel()
                slideResetJob = serviceScope.launch {
                    runCatching {
                        val res = PcPresenterClient.sendAction(settings.pcHost, settings.pcPort, action)
                        store.updateRuntime {
                            it.copy(
                                lastSlideAction = res.statusTitle,
                                pcProfileName = res.profileName
                            )
                        }
                        store.addLog("SYS", "SLIDES", "ПК OK [${res.profileName}]: ${res.statusTitle}")
                        if (authVerified && store.settings.value.mediaMode == MediaControlMode.SLIDES) {
                            sendEncryptedCommand(
                                XiaomiMessages.buildMusicInfo(
                                    MusicSnapshot(
                                        isPlaying = slideToggleActive,
                                        title = res.statusTitle.take(16),
                                        artist = res.profileName.take(16),
                                        positionMs = 0,
                                        durationMs = 0,
                                        volumePercent = 50
                                    )
                                ),
                                "SLIDES",
                                "PC Reply: ${res.statusTitle}"
                            )
                            delay(1_400)
                            if (authVerified && store.settings.value.mediaMode == MediaControlMode.SLIDES) {
                                sendEncryptedCommand(
                                    XiaomiMessages.buildMusicInfo(
                                        MusicSnapshot(
                                            isPlaying = slideToggleActive,
                                            title = "SLIDE: READY",
                                            artist = res.profileName.take(16),
                                            positionMs = 0,
                                            durationMs = 0,
                                            volumePercent = 50
                                        )
                                    ),
                                    "SLIDES",
                                    "Reset ready"
                                )
                            }
                        }
                    }.onFailure { err ->
                        store.addLog("SYS", "SLIDES", "ПК недоступен: ${err.message}")
                        store.updateRuntime { it.copy(lastSlideAction = "Нет связи с ПК") }
                        if (authVerified && store.settings.value.mediaMode == MediaControlMode.SLIDES) {
                            sendEncryptedCommand(
                                XiaomiMessages.buildMusicInfo(
                                    MusicSnapshot(
                                        isPlaying = slideToggleActive,
                                        title = "PC OFFLINE!",
                                        artist = "${settings.pcHost}:${settings.pcPort}".take(16),
                                        positionMs = 0,
                                        durationMs = 0,
                                        volumePercent = 50
                                    )
                                ),
                                "SLIDES",
                                "PC Offline"
                            )
                        }
                    }
                }
            }
            else -> {
                store.addLog("RX", "SLIDES", "Slides 18,$subtype ${cmd.toPrettyString()}")
            }
        }
    }

    /**
     * Channel 3 voice binary protocol observed on Redmi Watch 5 Active:
     * 00 01 ...            -> Watch pressed Alexa / request voice capture
     * 00 02 <u16be> <opus> -> Audio chunk (400B = 5x 80B 16kHz WB Opus frames)
     * 00 03                -> End of speech
     * 00 04                -> User cancelled / closed Alexa screen
     */
    private fun handleVoiceChannelPacket(payload: ByteArray) {
        if (payload.size < 2) return
        val cmdId = ((payload[0].toInt() and 0xFF) shl 8) or (payload[1].toInt() and 0xFF)
        when (cmdId) {
            1 -> {
                store.addLog("RX", "CH3", "Alexa Start Request (cmd=1)", payload.toHex())
                val mode = store.settings.value.triggerMode
                if (mode == TriggerMode.FIND_PHONE_ONLY) {
                    sendEncryptedCommand(
                        XiaomiMessages.buildAlexaInstruction(XiaomiCmd.ALEXA_RESULT_ERROR),
                        "ALEXA",
                        "Alexa disabled (FindPhone mode)"
                    )
                    return
                }
                beginAlexaVoiceCapture()
            }
            2 -> {
                if (payload.size < 4) return
                val dataLen = ((payload[2].toInt() and 0xFF) shl 8) or (payload[3].toInt() and 0xFF)
                val endIdx = minOf(4 + dataLen, payload.size)
                val audioSlice = payload.copyOfRange(4, endIdx)
                appendAlexaAudioChunk(audioSlice)
            }
            3 -> {
                store.addLog("RX", "CH3", "Alexa Speech End (cmd=3)", payload.toHex())
                finishAlexaVoiceCapture(reason = "watch cmd=3")
            }
            4 -> {
                store.addLog("RX", "CH3", "Alexa Cancel/Interrupt (cmd=4)", payload.toHex())
                cancelAlexaCapture(sendInterruptLog = true)
            }
            else -> {
                store.addLog("RX", "CH3", "Unknown cmd=$cmdId len=${payload.size}", payload.takeHex(24))
            }
        }
    }

    private fun beginAlexaVoiceCapture() {
        aiJob?.cancel()
        synchronized(voiceCaptureLock) {
            alexaOpusFrames.clear()
            alexaPcmOut.reset()
            alexaSpeechDetected = false
            val now = System.currentTimeMillis()
            alexaCaptureStartMs = now
            alexaLastSpeechMs = now
            alexaCapturing = true
            startStreamingOpusDecoder()
        }

        setPhase(AssistantPhase.LISTENING, "Alexa слушает (говорите в часы)...")
        sendEncryptedCommand(
            XiaomiMessages.buildAlexaInstruction(XiaomiCmd.ALEXA_RESULT_START_LISTENING),
            "ALEXA",
            "StartListening (resultType=0)"
        )

        alexaVadJob?.cancel()
        alexaVadJob = serviceScope.launch {
            while (isActive) {
                delay(250)
                val shouldFinishReason: String? = synchronized(voiceCaptureLock) {
                    if (!alexaCapturing) return@synchronized null
                    val now = System.currentTimeMillis()
                    val elapsed = now - alexaCaptureStartMs
                    val silentFor = now - alexaLastSpeechMs
                    when {
                        alexaSpeechDetected && silentFor >= 1_600L -> "VAD silence (${silentFor}ms)"
                        !alexaSpeechDetected && elapsed >= 6_500L -> "no speech timeout"
                        elapsed >= 15_000L -> "max capture 15s"
                        else -> null
                    }
                }
                if (shouldFinishReason != null) {
                    finishAlexaVoiceCapture(shouldFinishReason)
                    break
                }
            }
        }
    }

    private fun appendAlexaAudioChunk(audioBytes: ByteArray) {
        val frames = OpusOggCodec.splitWatchAudioFrames(audioBytes)
        var rmsNorm = 0f
        synchronized(voiceCaptureLock) {
            if (!alexaCapturing) return
            alexaOpusFrames.addAll(frames)
            val pcmChunk = decodeFramesStreaming(frames)
            if (pcmChunk.isNotEmpty()) {
                val bb = ByteBuffer.allocate(pcmChunk.size * 2).order(ByteOrder.LITTLE_ENDIAN)
                for (s in pcmChunk) bb.putShort(s)
                alexaPcmOut.write(bb.array())

                val rms = OpusOggCodec.computeRms(pcmChunk)
                rmsNorm = (rms / 2400.0).toFloat().coerceIn(0f, 1f)
                val now = System.currentTimeMillis()
                if (rms > 115.0) {
                    alexaSpeechDetected = true
                    alexaLastSpeechMs = now
                }
            }
        }
        store.updateRuntime { it.copy(activeRmsLevel = rmsNorm) }
        if (alexaOpusFrames.size % 10 == 0) {
            store.addLog("RX", "CH3", "Opus frames: ${alexaOpusFrames.size} (${alexaOpusFrames.size * 20}ms)")
        }
    }

    private fun finishAlexaVoiceCapture(reason: String) {
        val framesCopy: List<ByteArray>
        val pcmBytesCopy: ByteArray
        val durationMs: Long
        synchronized(voiceCaptureLock) {
            if (!alexaCapturing) return
            alexaCapturing = false
            alexaVadJob?.cancel()
            framesCopy = alexaOpusFrames.toList()
            pcmBytesCopy = alexaPcmOut.toByteArray()
            durationMs = (framesCopy.size * 20L).coerceAtLeast(System.currentTimeMillis() - alexaCaptureStartMs)
            stopStreamingOpusDecoder()
        }

        store.updateRuntime { it.copy(activeRmsLevel = 0f) }
        store.addLog("SYS", "ALEXA", "Запись завершена ($reason): ${framesCopy.size} фреймов (${durationMs}мс)")

        if (framesCopy.size < 8) {
            sendEncryptedCommand(
                XiaomiMessages.buildAlexaInstruction(XiaomiCmd.ALEXA_RESULT_SPEAK_TEXT, "Не расслышал, повторите."),
                "ALEXA",
                "Too short -> prompt retry"
            )
            setPhase(AssistantPhase.READY, "Подключено")
            return
        }

        setPhase(AssistantPhase.THINKING, "Думаю...")
        sendEncryptedCommand(
            XiaomiMessages.buildAlexaInstruction(XiaomiCmd.ALEXA_RESULT_THINKING),
            "ALEXA",
            "Thinking (resultType=1)"
        )

        aiJob = serviceScope.launch {
            val oggBytes = OpusOggCodec.muxToOgg(framesCopy, 16000)
            val fullDecoded = OpusOggCodec.decodeFramesWithInfo(framesCopy)
            val mono16k = if (fullDecoded.samples.isNotEmpty()) {
                OpusOggCodec.normalizeToMono16k(fullDecoded.samples, fullDecoded.sampleRate, fullDecoded.channelCount)
            } else if (pcmBytesCopy.size >= 3200) {
                ShortArray(pcmBytesCopy.size / 2).also { arr ->
                    ByteBuffer.wrap(pcmBytesCopy).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(arr)
                }
            } else {
                ShortArray(0)
            }
            val wavBytes = if (mono16k.isNotEmpty()) OpusOggCodec.pcmToWav(mono16k, 16000) else null
            WatchAudioStorage.saveLastWatchAudio(this@WatchAssistantService, oggBytes, wavBytes)
            store.addLog(
                "SYS",
                "CH3",
                "Аудио сохранено: MediaCodec=${fullDecoded.sampleRate}Hz/${fullDecoded.channelCount}ch, ogg=${oggBytes.size}B, wav=${wavBytes?.size ?: 0}B"
            )

            runAiAndDeliver(
                sourceLabel = "Alexa",
                wavBytes = wavBytes,
                oggBytes = oggBytes,
                audioDurationMs = durationMs,
                deliverViaAlexaScreen = true
            )
        }
    }

    private fun cancelAlexaCapture(sendInterruptLog: Boolean) {
        synchronized(voiceCaptureLock) {
            alexaCapturing = false
            alexaVadJob?.cancel()
            alexaOpusFrames.clear()
            alexaPcmOut.reset()
            stopStreamingOpusDecoder()
        }
        aiJob?.cancel()
        store.updateRuntime { it.copy(activeRmsLevel = 0f) }
        if (sendInterruptLog && authVerified) {
            setPhase(AssistantPhase.READY, "Запрос отменён с часов")
        }
    }

    private fun startPlanBFindPhoneVoiceSession() {
        aiJob?.cancel()
        aiJob = serviceScope.launch {
            try {
                runCatching { startForegroundCompat("План Б: запись с микрофона...", includeMicrophone = true) }
                setPhase(AssistantPhase.LISTENING, "План Б: слушаю (HFP / микрофон)...")
                store.addLog("SYS", "FIND", "Запуск записи с HFP/микрофона по сигналу Find Phone")
                val capture = hfpRecorder.recordWithVad(
                    maxDurationMs = 10_000L,
                    silenceStopMs = 1_300L,
                    onRmsLevel = { rms -> store.updateRuntime { it.copy(activeRmsLevel = rms) } }
                )
                store.updateRuntime { it.copy(activeRmsLevel = 0f) }
                WatchAudioStorage.saveLastWatchAudio(this@WatchAssistantService, null, capture.wavBytes)
                store.addLog("SYS", "FIND", "Запись (${capture.sourceLabel}): ${capture.durationMs}мс, ${capture.wavBytes.size} байт")

                setPhase(AssistantPhase.THINKING, "Думаю...")
                runAiAndDeliver(
                    sourceLabel = "FindPhone (${capture.sourceLabel})",
                    wavBytes = capture.wavBytes,
                    oggBytes = null,
                    audioDurationMs = capture.durationMs,
                    deliverViaAlexaScreen = false
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                store.updateRuntime { it.copy(activeRmsLevel = 0f) }
                store.addLog("SYS", "FIND", "Ошибка Plan B: ${e.message}")
                sendWatchNotification("Watch AI", "Ошибка записи: ${e.message}")
                setPhase(AssistantPhase.READY, "Ошибка: ${e.message}")
            } finally {
                runCatching { startForegroundCompat(lastStatusNotificationText, includeMicrophone = false) }
            }
        }
    }

    private suspend fun runAiAndDeliver(
        sourceLabel: String,
        wavBytes: ByteArray?,
        oggBytes: ByteArray?,
        audioDurationMs: Long,
        deliverViaAlexaScreen: Boolean
    ) {
        val settings = store.settings.value
        try {
            val result = aiPipeline.processAudio(
                settings = settings,
                wavBytes = wavBytes,
                oggBytes = oggBytes,
                recentHistory = store.history.value,
                onLog = { msg -> store.addLog("SYS", "AI", msg) }
            )
            store.addLog(
                "SYS",
                "AI",
                "[$sourceLabel] STT: \"${result.transcript}\" -> Reply: \"${result.answer}\" (${result.latencyMs}ms)"
            )
            store.addChatEntry(
                ChatEntry(
                    id = UUID.randomUUID().toString(),
                    timestampMs = System.currentTimeMillis(),
                    source = sourceLabel,
                    userText = result.transcript,
                    assistantText = result.answer,
                    providerName = settings.provider.displayName,
                    latencyMs = result.latencyMs,
                    audioDurationMs = audioDurationMs
                )
            )
            deliverAnswerToWatch(result.answer, deliverViaAlexaScreen)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            val errMsg = e.message ?: "Ошибка AI API"
            store.addLog("SYS", "ALEXA", "AI Error: $errMsg")
            store.addChatEntry(
                ChatEntry(
                    id = UUID.randomUUID().toString(),
                    timestampMs = System.currentTimeMillis(),
                    source = sourceLabel,
                    userText = "(аудио)",
                    assistantText = "",
                    providerName = settings.provider.displayName,
                    latencyMs = 0L,
                    audioDurationMs = audioDurationMs,
                    error = errMsg
                )
            )
            val watchErr = "Ошибка: ${errMsg.take(120)}"
            if (deliverViaAlexaScreen) {
                sendEncryptedCommand(
                    XiaomiMessages.buildAlexaInstruction(XiaomiCmd.ALEXA_RESULT_SPEAK_TEXT, watchErr),
                    "ALEXA",
                    "Error to Alexa screen"
                )
            } else {
                sendWatchNotification("Watch AI", watchErr)
            }
            setPhase(AssistantPhase.READY, "Ошибка: $errMsg")
        }
    }

    fun sendManualTextPrompt(query: String, viaAlexaScreen: Boolean = true) {
        if (query.isBlank()) return
        serviceScope.launch {
            val settings = store.settings.value
            setPhase(AssistantPhase.THINKING, "Запрос к ${settings.provider.displayName}...")
            if (viaAlexaScreen && authVerified) {
                sendEncryptedCommand(
                    XiaomiMessages.buildAlexaInstruction(XiaomiCmd.ALEXA_RESULT_THINKING),
                    "ALEXA",
                    "Thinking (19,0 -> 1)"
                )
            }
            try {
                val res = aiPipeline.processText(settings, query, store.history.value)
                store.addChatEntry(
                    ChatEntry(
                        id = UUID.randomUUID().toString(),
                        timestampMs = System.currentTimeMillis(),
                        source = "App",
                        userText = res.transcript,
                        assistantText = res.answer,
                        providerName = settings.provider.displayName,
                        latencyMs = res.latencyMs
                    )
                )
                deliverAnswerToWatch(res.answer, viaAlexaScreen)
            } catch (e: Throwable) {
                store.addLog("SYS", "ALEXA", "Text prompt error: ${e.message}")
                setPhase(if (authVerified) AssistantPhase.READY else AssistantPhase.DISCONNECTED, "Ошибка: ${e.message}")
            }
        }
    }

    fun sendRawTestToAlexa(text: String) {
        if (!authVerified) {
            store.addLog("SYS", "ALEXA", "Нельзя отправить тест: часы не подключены")
            return
        }
        serviceScope.launch {
            sendEncryptedCommand(
                XiaomiMessages.buildAlexaInstruction(XiaomiCmd.ALEXA_RESULT_SPEAK_TEXT, text),
                "ALEXA",
                "Test Speak (262): $text"
            )
            if (store.settings.value.speakTtsToWatch) {
                setPhase(AssistantPhase.SPEAKING, "Озвучивание...")
                ttsSpeaker.speak(text, routeToWatchSpeaker = true) {
                    setPhase(AssistantPhase.READY, "Подключено")
                }
            }
        }
    }

    private suspend fun deliverAnswerToWatch(answer: String, viaAlexaScreen: Boolean) {
        val settings = store.settings.value
        if (authVerified) {
            if (viaAlexaScreen) {
                sendEncryptedCommand(
                    XiaomiMessages.buildAlexaInstruction(XiaomiCmd.ALEXA_RESULT_SPEAK_TEXT, answer),
                    "ALEXA",
                    "Speak (262): ${answer.take(60)}"
                )
                if (settings.mirrorAsNotification) {
                    delay(120)
                    sendWatchNotification("Watch AI", answer)
                }
            } else {
                sendWatchNotification("Watch AI", answer)
            }
        }

        if (settings.speakTtsToWatch) {
            setPhase(AssistantPhase.SPEAKING, "Озвучивание ответа...")
            ttsSpeaker.speak(answer, routeToWatchSpeaker = true) {
                setPhase(
                    if (authVerified) AssistantPhase.READY else AssistantPhase.DISCONNECTED,
                    if (authVerified) "Подключено" else "Часы отключены"
                )
            }
        } else {
            setPhase(
                if (authVerified) AssistantPhase.READY else AssistantPhase.DISCONNECTED,
                if (authVerified) "Ответ отправлен на часы" else "Ответ сохранён (часы оффлайн)"
            )
        }
    }

    private suspend fun sendWatchNotification(title: String, body: String) {
        val chunks = splitTextIntoChunks(body, maxLen = 210)
        chunks.forEachIndexed { idx, part ->
            val prefix = if (chunks.size > 1) "[${idx + 1}/${chunks.size}] " else ""
            val payload = XiaomiMessages.buildNotification(
                id = notifIdGen.getAndIncrement(),
                title = title,
                body = prefix + part
            )
            sendEncryptedCommand(payload, "NOTIF", "Push ${idx + 1}/${chunks.size}: ${part.take(40)}")
            if (idx + 1 < chunks.size) delay(150)
        }
    }

    private fun splitTextIntoChunks(text: String, maxLen: Int): List<String> {
        if (text.length <= maxLen) return listOf(text)
        val result = mutableListOf<String>()
        var remaining = text.trim()
        while (remaining.isNotEmpty()) {
            if (remaining.length <= maxLen) {
                result.add(remaining)
                break
            }
            var splitAt = remaining.lastIndexOf(' ', maxLen)
            if (splitAt < maxLen / 2) splitAt = maxLen
            result.add(remaining.substring(0, splitAt).trim())
            remaining = remaining.substring(splitAt).trim()
        }
        return result
    }

    private fun sendPlaintextAuth(pbBytes: ByteArray, label: String) {
        val seq: Int
        val sent: Boolean
        synchronized(writeLock) {
            if (outStream == null) return
            seq = txSeq.getAndIncrement() and 0xFF
            val frame = XiaomiSppCodec.encodeDataFrame(
                seq = seq,
                channel = XiaomiSppCodec.CHANNEL_PROTOBUF,
                opCode = XiaomiSppCodec.OP_PLAINTEXT,
                body = pbBytes
            )
            sent = writeRawLocked(frame)
        }
        if (sent) {
            store.addLog("TX", "AUTH", "$label seq=$seq", pbBytes.toHex())
        }
    }

    private fun sendEncryptedCommand(pbBytes: ByteArray, tag: String, label: String) {
        val keys = sessionKeys ?: return
        val encrypted = XiaomiCrypto.aesCtrV2(keys.encryptionKey, pbBytes, encrypt = true)
        val seq: Int
        val sent: Boolean
        synchronized(writeLock) {
            if (outStream == null) return
            seq = txSeq.getAndIncrement() and 0xFF
            val frame = XiaomiSppCodec.encodeDataFrame(
                seq = seq,
                channel = XiaomiSppCodec.CHANNEL_PROTOBUF,
                opCode = XiaomiSppCodec.OP_ENCRYPTED,
                body = encrypted
            )
            sent = writeRawLocked(frame)
        }
        if (sent) {
            val hex = if (tag == "WF" || pbBytes.size <= 512) pbBytes.toHex() else pbBytes.takeHex(48)
            store.addLog("TX", tag, "$label seq=$seq", hex)
            if (tag == "WF") {
                val pretty = runCatching { ProtoWire.parse(pbBytes).toPrettyString() }.getOrElse { it.message ?: "?" }
                Log.d("WatchAiWf", "TX [$tag] $label seq=$seq len=${pbBytes.size} pb=$pretty hex=$hex")
                if (label.contains("(4,4)")) {
                    lastWatchfaceTxHex = hex
                    lastWatchfaceTxPretty = pretty
                }
            }
        }
    }

    private fun writeRaw(bytes: ByteArray): Boolean {
        return synchronized(writeLock) {
            writeRawLocked(bytes)
        }
    }

    private fun writeRawLocked(bytes: ByteArray): Boolean {
        val stream = outStream ?: return false
        return try {
            stream.write(bytes)
            stream.flush()
            lastTxMs = System.currentTimeMillis()
            true
        } catch (e: IOException) {
            if (disconnectReason == null) {
                disconnectReason = "TX IOException: ${e.message ?: e.javaClass.simpleName}"
            }
            store.addLog("SYS", "SYS", "Ошибка записи SPP: $disconnectReason")
            closeSocketLocked()
            false
        }
    }

    private fun startStreamingOpusDecoder() {
        stopStreamingOpusDecoder()
        runCatching {
            val codec = MediaCodec.createDecoderByType("audio/opus")
            val format = MediaFormat.createAudioFormat("audio/opus", 48000, 1).apply {
                setByteBuffer("csd-0", ByteBuffer.wrap(OpusOggCodec.buildOpusHead(16000, 1, 0)))
                setByteBuffer(
                    "csd-1",
                    ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(0L).apply { flip() }
                )
                setByteBuffer(
                    "csd-2",
                    ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(80_000_000L).apply { flip() }
                )
            }
            codec.configure(format, null, null, 0)
            codec.start()
            streamingDecoder = codec
            streamingDecoderSampleRate = runCatching {
                codec.outputFormat.takeIf { it.containsKey(MediaFormat.KEY_SAMPLE_RATE) }
                    ?.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            }.getOrNull() ?: 48000
            streamingDecoderChannels = runCatching {
                codec.outputFormat.takeIf { it.containsKey(MediaFormat.KEY_CHANNEL_COUNT) }
                    ?.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            }.getOrNull() ?: 1
            streamingPtsUs = 0L
        }.onFailure { err ->
            store.addLog("SYS", "CH3", "Opus MediaCodec недоступен: ${err.message}")
        }
    }

    private fun decodeFramesStreaming(frames: List<ByteArray>): ShortArray {
        val codec = streamingDecoder ?: return ShortArray(0)
        val rawOut = ByteArrayOutputStream()
        val info = MediaCodec.BufferInfo()

        return runCatching {
            for (fr in frames) {
                val inIdx = codec.dequeueInputBuffer(5_000)
                if (inIdx >= 0) {
                    val inBuf = codec.getInputBuffer(inIdx)!!
                    inBuf.clear()
                    inBuf.put(fr)
                    codec.queueInputBuffer(inIdx, 0, fr.size, streamingPtsUs, 0)
                    streamingPtsUs += 20_000L
                }
                while (true) {
                    val outIdx = codec.dequeueOutputBuffer(info, 2_000)
                    if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        val fmt = codec.outputFormat
                        if (fmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            streamingDecoderSampleRate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        }
                        if (fmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            streamingDecoderChannels = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        }
                    } else if (outIdx >= 0) {
                        runCatching {
                            val fmt = codec.outputFormat
                            if (fmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                                streamingDecoderSampleRate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            }
                            if (fmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                                streamingDecoderChannels = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                            }
                        }
                        if (info.size > 0) {
                            val ob = codec.getOutputBuffer(outIdx)!!
                            ob.position(info.offset)
                            ob.limit(info.offset + info.size)
                            val chunk = ByteArray(info.size)
                            ob.get(chunk)
                            rawOut.write(chunk)
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                    } else {
                        break
                    }
                }
            }
            val rawBytes = rawOut.toByteArray()
            val count = rawBytes.size / 2
            val samples = ShortArray(count)
            ByteBuffer.wrap(rawBytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(samples)
            OpusOggCodec.normalizeToMono16k(
                samples = samples,
                srcSampleRate = streamingDecoderSampleRate,
                srcChannels = streamingDecoderChannels
            )
        }.getOrDefault(ShortArray(0))
    }

    private fun stopStreamingOpusDecoder() {
        val codec = streamingDecoder ?: return
        streamingDecoder = null
        runCatching { codec.stop() }
        runCatching { codec.release() }
    }

    private fun closeSocket() {
        synchronized(writeLock) {
            closeSocketLocked()
        }
    }

    private fun closeSocketLocked() {
        keepAliveJob?.cancel()
        keepAliveJob = null
        weatherSyncJob?.cancel()
        weatherSyncJob = null
        runCatching { inStreamRef?.close() }
        inStreamRef = null
        runCatching { outStream?.close() }
        outStream = null
        runCatching { activeSocket?.close() }
        activeSocket = null
    }

    private fun disconnectAndStop() {
        disconnectReason = "Остановлено пользователем"
        connectionLoopJob?.cancel()
        connectionLoopJob = null
        closeSocket()
        resetSessionState()
        setPhase(AssistantPhase.DISCONNECTED, "Сервис остановлен")
        WatchAiTileService.requestUpdate(this)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    fun toggleMediaMode() {
        val next = store.settings.value.mediaMode.next()
        setMediaMode(next)
    }

    fun setMediaMode(mode: MediaControlMode) {
        store.updateSettings { it.copy(mediaMode = mode) }
        store.addLog("SYS", "PULT", "Профиль кнопок -> ${mode.label}")
        updateForegroundNotification(lastStatusNotificationText)
        WatchAiTileService.requestUpdate(this)
        if (authVerified) {
            serviceScope.launch {
                if (mode == MediaControlMode.SLIDES) {
                    val s = store.settings.value
                    runCatching { PcPresenterClient.ping(s.pcHost, s.pcPort) }
                        .onSuccess { res ->
                            store.updateRuntime { it.copy(pcProfileName = res.profileName, lastSlideAction = "Готов (${res.profileName})") }
                        }
                }
                refreshWatchMediaScreen()
            }
        }
    }

    fun refreshWatchMediaScreen() {
        if (!authVerified) return
        val settings = store.settings.value
        when (settings.mediaMode) {
            MediaControlMode.SLIDES -> {
                val sub = store.runtime.value.pcProfileName
                    .ifBlank { "${settings.pcHost}:${settings.pcPort}" }
                    .take(16)
                lastSentWatchVolume = 50
                sendEncryptedCommand(
                    XiaomiMessages.buildMusicInfo(
                        MusicSnapshot(
                            isPlaying = slideToggleActive,
                            title = "SLIDE: READY",
                            artist = sub,
                            positionMs = 0,
                            durationMs = 0,
                            volumePercent = 50
                        )
                    ),
                    "SLIDES",
                    "Push SLIDE: READY"
                )
            }
            MediaControlMode.CUSTOM -> pushCustomIdleScreen()
            MediaControlMode.MUSIC -> if (settings.passThroughMusic) {
                val snap = WatchMediaListenerService.getMusicSnapshot(this)
                lastSentWatchVolume = snap.volumePercent
                sendEncryptedCommand(
                    XiaomiMessages.buildMusicInfo(snap),
                    "MUSIC",
                    "Restore Music '${snap.title.take(20)}'"
                )
            }
        }
    }

    private fun pushCustomIdleScreen() {
        if (!authVerified) return
        val remSec = store.runtime.value.activeTimerRemainingSec
        val title = if (remSec != null) {
            val mm = remSec / 60
            val ss = remSec % 60
            "TMR %02d:%02d".format(mm, ss)
        } else {
            "PULT: READY"
        }
        val sub = store.runtime.value.lastCustomAction.ifBlank { "Кастом пульт" }.take(16)
        lastSentWatchVolume = 50
        sendEncryptedCommand(
            XiaomiMessages.buildMusicInfo(
                MusicSnapshot(
                    isPlaying = slideToggleActive,
                    title = title.take(16),
                    artist = sub,
                    positionMs = 0,
                    durationMs = 0,
                    volumePercent = 50
                )
            ),
            "PULT",
            "Custom idle: $title"
        )
    }

    private fun pushWatchActionFeedback(watchTitle: String, subLabel: String, resetDelayMs: Long = 1600L) {
        if (!authVerified) return
        val mode = store.settings.value.mediaMode
        if (mode != MediaControlMode.CUSTOM && mode != MediaControlMode.SLIDES) return
        lastSentWatchVolume = 50
        sendEncryptedCommand(
            XiaomiMessages.buildMusicInfo(
                MusicSnapshot(
                    isPlaying = slideToggleActive,
                    title = watchTitle.take(16),
                    artist = subLabel.take(16),
                    positionMs = 0,
                    durationMs = 0,
                    volumePercent = 50
                )
            ),
            "PULT",
            "Watch hint: $watchTitle"
        )
        customScreenResetJob?.cancel()
        customScreenResetJob = serviceScope.launch {
            delay(resetDelayMs)
            if (authVerified && store.settings.value.mediaMode != MediaControlMode.MUSIC) {
                refreshWatchMediaScreen()
            }
        }
    }

    fun executeWatchButton(button: WatchButton, fromTestUi: Boolean = false) {
        serviceScope.launch {
            val settings = store.settings.value
            val binding = settings.buttonBindings[button] ?: return@launch
            slideToggleActive = !slideToggleActive
            val src = if (fromTestUi) "Тест UI" else "Кнопка"
            val outcome = actionExecutor.execute(
                button = button,
                binding = binding,
                settings = settings,
                onGeminiVoice = { startPlanBFindPhoneVoiceSession() },
                onTimerToggle = { mins -> toggleTimer(mins) }
            )
            store.addLog("SYS", "BTN", "$src [${button.badge}] -> ${outcome.detailLog}")
            store.updateRuntime { it.copy(lastCustomAction = "${button.badge}: ${outcome.watchTitle}") }
            if (outcome.needDelayedReset) {
                pushWatchActionFeedback(outcome.watchTitle, button.badge)
            } else if (store.settings.value.mediaMode == MediaControlMode.CUSTOM) {
                pushCustomIdleScreen()
            }
        }
    }

    fun onWatchCameraShutterPressed() {
        executeWatchButton(WatchButton.CAMERA_SHUTTER)
    }

    fun notifyExternalActionStatus(watchTitle: String, detailLog: String) {
        store.updateRuntime { it.copy(lastCustomAction = watchTitle) }
        store.addLog("SYS", "BTN", detailLog)
        pushWatchActionFeedback(watchTitle, "PHOTO")
    }

    fun stopFindPhoneRinging() {
        actionExecutor.stopClassicFindPhone()
        if (authVerified) {
            sendEncryptedCommand(XiaomiMessages.buildFindPhoneAck(1), "FIND", "Stop FindPhone from UI")
        }
    }

    fun stopTimer() {
        timerJob?.cancel()
        timerJob = null
        store.updateRuntime { it.copy(activeTimerRemainingSec = null, activeTimerTotalMin = 0) }
        store.addLog("SYS", "TIMER", "Таймер остановлен пользователем")
        if (store.settings.value.mediaMode == MediaControlMode.CUSTOM) {
            pushWatchActionFeedback("TMR STOPPED", "TIMER")
        }
    }

    private fun toggleTimer(minutes: Int): ActionOutcome {
        if (timerJob?.isActive == true) {
            timerJob?.cancel()
            timerJob = null
            store.updateRuntime { it.copy(activeTimerRemainingSec = null, activeTimerTotalMin = 0) }
            return ActionOutcome("TMR STOPPED", "Таймер отменён")
        }
        val totalSec = (minutes.coerceIn(1, 240)) * 60
        timerJob = serviceScope.launch {
            var rem = totalSec
            store.updateRuntime { it.copy(activeTimerRemainingSec = rem, activeTimerTotalMin = minutes) }
            while (isActive && rem > 0) {
                delay(1_000L)
                rem--
                store.updateRuntime { it.copy(activeTimerRemainingSec = rem) }
                if (authVerified && store.settings.value.mediaMode == MediaControlMode.CUSTOM && (rem % 15 == 0 || (rem in 1..5))) {
                    pushCustomIdleScreen()
                }
            }
            if (!isActive) return@launch
            store.updateRuntime { it.copy(activeTimerRemainingSec = null, activeTimerTotalMin = 0) }
            actionExecutor.buzzWatchAlarmOnPhone()
            store.addLog("SYS", "TIMER", "Таймер $minutes мин завершен!")
            if (authVerified) {
                sendWatchNotification("Таймер ($minutes мин)", "Время вышло!")
                if (store.settings.value.mediaMode == MediaControlMode.CUSTOM) {
                    pushWatchActionFeedback("TMR DONE!", "${minutes}M END", resetDelayMs = 3000L)
                }
            }
        }
        return ActionOutcome("TMR ${minutes}M START", "Таймер запущен на $minutes мин")
    }

    fun testPcConnection() {
        val s = store.settings.value
        serviceScope.launch {
            runCatching {
                val res = PcPresenterClient.ping(s.pcHost, s.pcPort)
                store.updateRuntime {
                    it.copy(
                        pcProfileName = res.profileName,
                        lastSlideAction = "Связь ОК (${res.profileName})"
                    )
                }
                store.addLog("SYS", "SLIDES", "ПК на связи: ${s.pcHost}:${s.pcPort} [${res.profileName}]")
                if (authVerified && store.settings.value.mediaMode == MediaControlMode.SLIDES) {
                    refreshWatchMediaScreen()
                }
            }.onFailure { err ->
                store.updateRuntime { it.copy(lastSlideAction = "Ошибка: ${err.message}") }
                store.addLog("SYS", "SLIDES", "Нет связи с ПК (${s.pcHost}:${s.pcPort}): ${err.message}")
            }
        }
    }

    private fun startWeatherSyncLoop() {
        weatherSyncJob?.cancel()
        if (!store.settings.value.weatherSyncEnabled) return
        weatherSyncJob = serviceScope.launch {
            while (isActive && authVerified) {
                if (store.settings.value.weatherSyncEnabled) {
                    pushWeatherToWatchOnce()
                }
                delay(45 * 60_000L)
            }
        }
    }

    fun syncWeatherNow() {
        serviceScope.launch {
            pushWeatherToWatchOnce()
        }
    }

    private fun handleWatchfaceCommand(subtype: Int, cmd: ProtoMessage, rawBytes: ByteArray) {
        val rawHex = rawBytes.toHex()
        val pretty = cmd.toPrettyString()
        Log.d("WatchAiWf", "RX (4,$subtype) len=${rawBytes.size} pb=$pretty hex=$rawHex")

        when (subtype) {
            XiaomiCmd.WATCHFACE_LIST -> {
                val list = XiaomiMessages.parseWatchfaceList(cmd)
                store.updateRuntime { it.copy(watchfaces = list) }
                store.addLog("RX", "WF", "Список циферблатов (${list.size} шт): $pretty", rawHex)
            }
            XiaomiCmd.WATCHFACE_SET -> {
                val ack = cmd.firstMessage(6)?.firstInt(4) ?: cmd.firstInt(100)
                store.addLog("RX", "WF", "Смена циферблата ack=$ack pb=$pretty", rawHex)
                sendEncryptedCommand(XiaomiMessages.buildWatchfaceListRequest(), "WF", "Refresh Watchfaces (4,0)")
            }
            XiaomiCmd.WATCHFACE_DELETE -> {
                val ack = cmd.firstMessage(6)?.firstInt(4) ?: cmd.firstInt(100)
                store.addLog("RX", "WF", "Удаление циферблата ack=$ack pb=$pretty", rawHex)
                sendEncryptedCommand(XiaomiMessages.buildWatchfaceListRequest(), "WF", "Refresh Watchfaces (4,0)")
            }
            XiaomiCmd.WATCHFACE_INSTALL -> {
                val reply = XiaomiMessages.parseWatchfaceInstallReply(cmd, rawHex)
                val inferredTag = if (reply.inferredProto3Zero) " [proto3-zero]" else ""
                val sliceTag = reply.expectedSliceLength?.let { " slice=$it" } ?: ""
                store.addLog(
                    "RX",
                    "WF",
                    "WatchfaceInstall (4,4) status=${reply.status}$inferredTag$sliceTag cmdStatus=${reply.cmdStatus} prepStatus=${reply.prepareStatus} pb=$pretty",
                    rawHex
                )
                watchfaceInstallStatusWaiter?.complete(reply)
            }
            XiaomiCmd.WATCHFACE_INSTALL_RESULT -> {
                val wf = runCatching { cmd.firstMessage(6) }.getOrNull()
                val fin = runCatching { wf?.firstMessage(7) ?: wf?.firstMessage(9) }.getOrNull()
                val code = when {
                    fin != null -> fin.firstInt(2) ?: 0
                    cmd.firstInt(100) != null -> -(1000 + cmd.firstInt(100)!!)
                    else -> -1
                }
                store.addLog("RX", "WF", "WatchfaceInstallResult (4,5) code=$code pb=$pretty", rawHex)
                watchfaceInstallResultWaiter?.complete(code)
            }
            else -> {
                store.addLog("RX", "WF", "WF 4,$subtype $pretty", rawHex)
            }
        }
    }

    private fun handleMassCommand(subtype: Int, cmd: ProtoMessage, rawBytes: ByteArray) {
        val rawHex = rawBytes.toHex()
        val pretty = cmd.toPrettyString()
        Log.d("WatchAiWf", "RX (22,$subtype) len=${rawBytes.size} pb=$pretty hex=$rawHex")

        if (subtype == XiaomiCmd.MASS_UPLOAD_START) {
            val ack = XiaomiMessages.parseMassUploadAck(cmd)
            if (ack != null) {
                store.addLog(
                    "RX",
                    "WF",
                    "MassAck errno=${ack.errno} resume=${ack.resumePosition} chunk=${ack.chunkSize} pb=$pretty",
                    rawHex
                )
                massUploadAckWaiter?.complete(ack)
                return
            }
            val cmdStatus = cmd.firstInt(100)
            if (cmdStatus != null && cmdStatus != 0) {
                store.addLog("RX", "WF", "MassAck cmdStatus=$cmdStatus pb=$pretty", rawHex)
                massUploadAckWaiter?.complete(
                    MassUploadAck(errno = -(1000 + cmdStatus), resumePosition = 0, chunkSize = 2048)
                )
                return
            }
        }
        store.addLog("RX", "WF", "MASS 22,$subtype $pretty", rawHex)
    }

    fun requestWatchfaceList() {
        if (!authVerified) return
        sendEncryptedCommand(XiaomiMessages.buildWatchfaceListRequest(), "WF", "GetWatchfaces (4,0)")
    }

    fun setActiveWatchface(id: String) {
        if (!authVerified) return
        sendEncryptedCommand(XiaomiMessages.buildWatchfaceSet(id), "WF", "SetWatchface $id (4,1)")
    }

    fun deleteWatchface(id: String) {
        if (!authVerified) return
        sendEncryptedCommand(XiaomiMessages.buildWatchfaceDelete(id), "WF", "DeleteWatchface $id (4,2)")
    }

    fun installBundledNothingV1() {
        if (!authVerified) {
            store.updateRuntime { it.copy(watchfaceUploadStatus = "Сначала подключите часы") }
            return
        }
        runCatching {
            assets.open("watchfaces/NothingRus_V1.bin").use { it.readBytes() }
        }.onSuccess { bytes ->
            installWatchfaceBytes(bytes, "NothingRus_V1.bin")
        }.onFailure { err ->
            store.addLog("SYS", "WF", "Не найден встроенный циферблат: ${err.message}")
            store.updateRuntime { it.copy(watchfaceUploadStatus = "Ошибка чтения ассета: ${err.message}") }
        }
    }

    fun installWatchfaceBytes(rawBytes: ByteArray, fileName: String) {
        if (!authVerified) {
            store.updateRuntime { it.copy(watchfaceUploadStatus = "Часы не подключены по SPP") }
            return
        }
        if (uploadJob?.isActive == true) {
            store.addLog("SYS", "WF", "Установка циферблата уже идет")
            return
        }

        val parsed = WatchfacePackageParser.parse(rawBytes, fileName).getOrElse { err ->
            store.addLog("SYS", "WF", "Проверка .bin провалена: ${err.message}")
            store.updateRuntime {
                it.copy(
                    watchfaceUploadActive = false,
                    watchfaceUploadProgress = 0,
                    watchfaceUploadStatus = "Ошибка файла: ${err.message}"
                )
            }
            return
        }

        uploadJob = serviceScope.launch {
            uploadWindow.clear()
            store.updateRuntime {
                it.copy(
                    watchfaceUploadActive = true,
                    watchfaceUploadProgress = 0,
                    watchfaceUploadStatus = "Подготовка ${parsed.name} (${parsed.bytes.size / 1024} КБ)..."
                )
            }
            store.addLog("SYS", "WF", "Старт установки '${parsed.name}' id=${parsed.id} magic=${parsed.magicHex} size=${parsed.bytes.size}")

            try {
                val installWaiter = CompletableDeferred<WatchfacePrepareReply>().also { watchfaceInstallStatusWaiter = it }
                sendEncryptedCommand(
                    XiaomiMessages.buildWatchfaceInstallStart(parsed.id, parsed.bytes.size),
                    "WF",
                    "InstallStart id=${parsed.id} (4,4)"
                )
                val prepareReply = withTimeoutOrNull(10_000L) { installWaiter.await() }
                    ?: throw IllegalStateException("Таймаут ответа WatchfaceInstall (4,4)")
                if (prepareReply.status != 0) {
                    store.addLog(
                        "SYS",
                        "WF",
                        "Диагностика 4,4 | TX: $lastWatchfaceTxPretty | RX: ${prepareReply.prettyProto}",
                        "TX_HEX=$lastWatchfaceTxHex\nRX_HEX=${prepareReply.rawHex}"
                    )
                    val reason = when {
                        prepareReply.cmdStatus != null && prepareReply.cmdStatus != 0 ->
                            "Часы отклонили 4,4: cmdStatus=${prepareReply.cmdStatus} (${XiaomiMessages.commandStatusLabel(prepareReply.cmdStatus)}) | RX ${prepareReply.prettyProto}"
                        prepareReply.status == 2 ->
                            "Этот ID (${parsed.id}) уже установлен на часах (удалите старый из списка)"
                        else ->
                            "Часы отклонили подготовку (installStatus=${prepareReply.status}) | RX ${prepareReply.prettyProto}"
                    }
                    throw IllegalStateException(reason)
                }

                val massWaiter = CompletableDeferred<MassUploadAck>().also { massUploadAckWaiter = it }
                sendEncryptedCommand(
                    XiaomiMessages.buildMassUploadRequest(
                        dataType = XiaomiCmd.MASS_TYPE_WATCHFACE,
                        md5 = parsed.md5,
                        sizeBytes = parsed.bytes.size
                    ),
                    "WF",
                    "MassRequest type=16 size=${parsed.bytes.size} (22,0)"
                )
                val massAck = withTimeoutOrNull(10_000L) { massWaiter.await() }
                    ?: throw IllegalStateException("Таймаут ответа MassUpload (22,0)")
                if (massAck.errno != 0) {
                    val reason = when {
                        massAck.errno < -1000 -> {
                            val code = -massAck.errno - 1000
                            "Ошибка Mass cmdStatus=$code (${XiaomiMessages.commandStatusLabel(code)})"
                        }
                        massAck.errno == 1 -> "Часы заняты"
                        massAck.errno == 2 -> "Файл уже загружен на часы"
                        massAck.errno == 3 -> "Недостаточно памяти на часах"
                        massAck.errno == 4 -> "Слишком низкий заряд часов"
                        massAck.errno == 6 -> "Формат не поддерживается прошивкой"
                        massAck.errno == 7 -> "Лимит циферблатов на часах (удалите лишний)"
                        else -> "Ошибка Mass errno=${massAck.errno}"
                    }
                    throw IllegalStateException(reason)
                }

                val massPayload = WatchfacePackageParser.buildMassUploadPayload(
                    fileBytes = parsed.bytes,
                    md5 = parsed.md5,
                    dataType = XiaomiCmd.MASS_TYPE_WATCHFACE,
                    resumePosition = massAck.resumePosition
                )
                val effectiveChunkSize = listOfNotNull(
                    massAck.chunkSize.takeIf { it > 0 },
                    prepareReply.expectedSliceLength?.takeIf { it > 0 }
                ).minOrNull() ?: 2048
                val chunks = WatchfacePackageParser.splitMassChunks(massPayload, effectiveChunkSize)
                store.addLog(
                    "SYS",
                    "WF",
                    "Передача ${chunks.size} чанков по Channel 2 (chunkSize=${massAck.chunkSize}, sliceHint=${prepareReply.expectedSliceLength}, used=$effectiveChunkSize)..."
                )
                Log.d("WatchAiWf", "Upload start chunks=${chunks.size} chunkSize=${massAck.chunkSize} used=$effectiveChunkSize payloadLen=${massPayload.size}")

                val resultWaiter = CompletableDeferred<Int>().also { watchfaceInstallResultWaiter = it }
                pumpMassChunks(chunks) { sentCount, totalCount ->
                    val pct = ((sentCount * 95f) / totalCount).toInt().coerceIn(1, 96)
                    store.updateRuntime {
                        it.copy(
                            watchfaceUploadProgress = pct,
                            watchfaceUploadStatus = "Загрузка: $pct% ($sentCount/$totalCount)"
                        )
                    }
                }

                store.updateRuntime {
                    it.copy(
                        watchfaceUploadProgress = 98,
                        watchfaceUploadStatus = "Проверка на часах..."
                    )
                }
                val resultCode = withTimeoutOrNull(10_000L) { resultWaiter.await() }
                if (resultCode != null && resultCode != 2 && resultCode != 3) {
                    val errText = when (resultCode) {
                        0 -> "Часы забраковали файл (ошибка проверки 4,5 code=0)"
                        1 -> "Ошибка записи циферблата на часах (4,5 code=1)"
                        else -> "Неизвестный код установки 4,5 code=$resultCode"
                    }
                    throw IllegalStateException(errText)
                }

                delay(150)
                sendEncryptedCommand(XiaomiMessages.buildWatchfaceSet(parsed.id), "WF", "Activate ${parsed.id} (4,1)")
                delay(200)
                sendEncryptedCommand(XiaomiMessages.buildWatchfaceListRequest(), "WF", "Refresh list (4,0)")

                store.updateRuntime {
                    it.copy(
                        watchfaceUploadActive = false,
                        watchfaceUploadProgress = 100,
                        watchfaceUploadStatus = "Установлен: ${parsed.name}"
                    )
                }
                store.addLog("SYS", "WF", "Циферблат '${parsed.name}' успешно загружен и активирован!")
            } catch (e: CancellationException) {
                store.updateRuntime {
                    it.copy(watchfaceUploadActive = false, watchfaceUploadStatus = "Загрузка отменена")
                }
                throw e
            } catch (e: Throwable) {
                val msg = e.message ?: "Ошибка загрузки"
                store.addLog("SYS", "WF", "Сбой установки: $msg")
                store.updateRuntime {
                    it.copy(
                        watchfaceUploadActive = false,
                        watchfaceUploadProgress = 0,
                        watchfaceUploadStatus = "Ошибка: $msg"
                    )
                }
            } finally {
                watchfaceInstallStatusWaiter = null
                massUploadAckWaiter = null
                watchfaceInstallResultWaiter = null
                uploadWindow.clear()
            }
        }
    }

    private suspend fun pumpMassChunks(
        chunks: List<ByteArray>,
        onProgress: (sent: Int, total: Int) -> Unit
    ) {
        val total = chunks.size
        var idx = 0
        var lastAckProgressMs = System.currentTimeMillis()
        var timeoutsInRow = 0

        while (idx < total || !uploadWindow.isEmpty()) {
            if (!authVerified || activeSocket == null) {
                throw IOException("SPP соединение разорвано во время передачи")
            }

            while (idx < total && uploadWindow.size() < 8) {
                val chunkBody = chunks[idx]
                val ok: Boolean
                synchronized(writeLock) {
                    val seq = txSeq.getAndIncrement() and 0xFF
                    val frame = XiaomiSppCodec.encodeDataFrame(
                        seq = seq,
                        channel = XiaomiSppCodec.CHANNEL_DATA,
                        opCode = XiaomiSppCodec.OP_PLAINTEXT,
                        body = chunkBody
                    )
                    uploadWindow.onSent(seq, frame)
                    ok = writeRawLocked(frame)
                }
                if (!ok) {
                    throw IOException("Ошибка записи чанка ${idx + 1}/$total")
                }
                lastAckProgressMs = System.currentTimeMillis()
                timeoutsInRow = 0
                idx++
                if (idx % 3 == 0 || idx == total) {
                    onProgress(idx, total)
                }
            }

            if (uploadWindow.isEmpty()) continue

            val gotAck = withTimeoutOrNull(350L) {
                uploadAckSignal.receive()
                true
            } ?: false

            if (gotAck) {
                lastAckProgressMs = System.currentTimeMillis()
                timeoutsInRow = 0
            } else if (!uploadWindow.isEmpty() && System.currentTimeMillis() - lastAckProgressMs > 5_000L) {
                timeoutsInRow++
                if (timeoutsInRow >= 3) {
                    throw IOException("Часы не подтвердили пакеты после 3 попыток")
                }
                val pending = uploadWindow.unackedFrames()
                store.addLog("SYS", "WF", "Таймаут ACK, переотправка ${pending.size} чанков (попытка $timeoutsInRow/3)")
                synchronized(writeLock) {
                    for (pkt in pending) {
                        if (!writeRawLocked(pkt)) {
                            throw IOException("Ошибка переотправки чанка")
                        }
                    }
                }
                lastAckProgressMs = System.currentTimeMillis()
            }
        }
    }

    private suspend fun pushWeatherToWatchOnce() {
        val settings = store.settings.value
        if (!authVerified) {
            store.addLog("SYS", "WEATHER", "Погода не отправлена: часы не подключены")
            return
        }
        if (settings.weatherCity.isBlank() || (settings.weatherLat == 0.0 && settings.weatherLon == 0.0)) {
            store.addLog("SYS", "WEATHER", "Погода не отправлена: укажите город и координаты в Настройках")
            return
        }
        runCatching {
            val w = WeatherSyncClient.fetchCurrentWeather(settings.weatherLat, settings.weatherLon)
            sendEncryptedCommand(XiaomiMessages.buildWeatherPrefsCelsius(), "WEATHER", "WeatherPrefs Celsius (10,10)")
            delay(80)
            sendEncryptedCommand(
                XiaomiMessages.buildCurrentWeather(
                    locationName = settings.weatherCity,
                    temperatureC = w.temperatureC,
                    conditionCode = w.xiaomiCondition,
                    humidityPct = w.humidityPct,
                    windBeaufort = w.windBeaufort,
                    pressureHpa = w.pressureHpa
                ),
                "WEATHER",
                "Weather ${settings.weatherCity}: ${w.temperatureC}C wmo=${w.wmoCode}->${w.xiaomiCondition}"
            )
            val summary = "${settings.weatherCity}: ${if (w.temperatureC > 0) "+" else ""}${w.temperatureC}°C (${w.humidityPct}%)"
            store.updateRuntime { it.copy(lastWeatherSummary = summary) }
        }.onFailure { err ->
            store.addLog("SYS", "WEATHER", "Ошибка Open-Meteo: ${err.message}")
        }
    }

    private fun setPhase(phase: AssistantPhase, detail: String) {
        store.updateRuntime { it.copy(phase = phase, statusDetail = detail) }
        updateForegroundNotification("${phase.label} - $detail")
        WatchAiTileService.requestUpdate(this)
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
    private fun ByteArray.takeHex(maxBytes: Int): String =
        take(maxBytes).joinToString("") { "%02x".format(it) } + if (size > maxBytes) "..." else ""

    companion object {
        private const val CHANNEL_ID = "watch_ai_link_channel"
        private const val FG_NOTIFICATION_ID = 707
        private val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805f9b34fb")

        const val ACTION_START = "dev.slava.watchai.START"
        const val ACTION_STOP = "dev.slava.watchai.STOP"
        const val ACTION_RECONNECT = "dev.slava.watchai.RECONNECT"
        const val ACTION_CONNECT_IF_IDLE = "dev.slava.watchai.CONNECT_IF_IDLE"
        const val ACTION_TOGGLE_MEDIA_MODE = "dev.slava.watchai.TOGGLE_MEDIA_MODE"

        @Volatile
        var instance: WatchAssistantService? = null
            private set
    }
}
