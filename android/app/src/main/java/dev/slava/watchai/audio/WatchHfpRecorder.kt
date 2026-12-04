package dev.slava.watchai.audio

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import kotlinx.coroutines.delay
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

/**
 * Plan B recorder: tries to route Bluetooth HFP SCO microphone from the watch first,
 * falling back cleanly to the phone microphone if SCO does not connect within 1.5s.
 */
class WatchHfpRecorder(private val context: Context) {
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    data class CaptureResult(
        val wavBytes: ByteArray,
        val durationMs: Long,
        val sourceLabel: String
    )

    @SuppressLint("MissingPermission")
    suspend fun recordWithVad(
        maxDurationMs: Long = 10_000L,
        silenceStopMs: Long = 1_300L,
        onRmsLevel: (Float) -> Unit
    ): CaptureResult {
        val usingSco = tryStartBluetoothSco()
        val sourceLabel = if (usingSco) "Watch HFP Mic" else "Phone Mic"

        val sampleRate = 16000
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(3200)

        val audioSource = if (usingSco) {
            MediaRecorder.AudioSource.VOICE_COMMUNICATION
        } else {
            MediaRecorder.AudioSource.VOICE_RECOGNITION
        }

        val recorder = AudioRecord(
            audioSource,
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            minBuf * 2
        )

        val pcmOut = ByteArrayOutputStream()
        val readBuf = ShortArray(640) // 40ms @ 16kHz
        val startTime = System.currentTimeMillis()
        var speechDetected = false
        var lastVoiceTime = startTime

        try {
            recorder.startRecording()
            while (true) {
                val now = System.currentTimeMillis()
                val elapsed = now - startTime
                if (elapsed >= maxDurationMs) break

                val n = recorder.read(readBuf, 0, readBuf.size)
                if (n > 0) {
                    var sumSq = 0.0
                    val bb = ByteBuffer.allocate(n * 2).order(ByteOrder.LITTLE_ENDIAN)
                    for (i in 0 until n) {
                        val s = readBuf[i]
                        bb.putShort(s)
                        sumSq += s.toDouble() * s.toDouble()
                    }
                    pcmOut.write(bb.array())

                    val rms = sqrt(sumSq / n)
                    val norm = (rms / 3000.0).toFloat().coerceIn(0f, 1f)
                    onRmsLevel(norm)

                    if (rms > 240.0) {
                        speechDetected = true
                        lastVoiceTime = now
                    } else if (speechDetected && (now - lastVoiceTime) >= silenceStopMs) {
                        break
                    } else if (!speechDetected && elapsed > 4_500L) {
                        break
                    }
                } else {
                    delay(20)
                }
            }
        } finally {
            runCatching { recorder.stop() }
            runCatching { recorder.release() }
            stopBluetoothSco()
        }

        val pcmBytes = pcmOut.toByteArray()
        val samples = ShortArray(pcmBytes.size / 2)
        ByteBuffer.wrap(pcmBytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(samples)
        val wav = OpusOggCodec.pcmToWav(samples, sampleRate)
        return CaptureResult(
            wavBytes = wav,
            durationMs = System.currentTimeMillis() - startTime,
            sourceLabel = sourceLabel
        )
    }

    @Suppress("DEPRECATION")
    private suspend fun tryStartBluetoothSco(): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val scoDevice = audioManager.availableCommunicationDevices
                    .firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO }
                if (scoDevice != null) {
                    val ok = audioManager.setCommunicationDevice(scoDevice)
                    if (ok) {
                        audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
                        delay(700)
                        return true
                    }
                }
            }
            if (audioManager.isBluetoothScoAvailableOffCall) {
                audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
                audioManager.startBluetoothSco()
                audioManager.isBluetoothScoOn = true
                delay(1_100)
                true
            } else {
                false
            }
        } catch (_: Throwable) {
            false
        }
    }

    @Suppress("DEPRECATION")
    private fun stopBluetoothSco() {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                audioManager.clearCommunicationDevice()
            } else {
                audioManager.isBluetoothScoOn = false
                audioManager.stopBluetoothSco()
            }
            audioManager.mode = AudioManager.MODE_NORMAL
        }
    }
}
