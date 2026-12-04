package dev.slava.watchai.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import java.io.File

data class SavedWatchAudio(
    val wavFile: File?,
    val oggFile: File?,
    val updatedAtMs: Long
) {
    val hasAny: Boolean get() = wavFile != null || oggFile != null
}

object WatchAudioStorage {
    private const val LAST_WAV_NAME = "last_watch_audio.wav"
    private const val LAST_OGG_NAME = "last_watch_audio.ogg"

    fun wavFile(context: Context): File = File(context.filesDir, LAST_WAV_NAME)
    fun oggFile(context: Context): File = File(context.filesDir, LAST_OGG_NAME)

    fun saveLastWatchAudio(
        context: Context,
        oggBytes: ByteArray?,
        wavBytes: ByteArray?
    ) {
        val wavTarget = wavFile(context)
        val oggTarget = oggFile(context)
        runCatching {
            if (wavBytes != null && wavBytes.isNotEmpty()) {
                wavTarget.writeBytes(wavBytes)
            } else if (wavTarget.exists()) {
                wavTarget.delete()
            }
        }
        runCatching {
            if (oggBytes != null && oggBytes.isNotEmpty()) {
                oggTarget.writeBytes(oggBytes)
            } else if (oggTarget.exists()) {
                oggTarget.delete()
            }
        }
    }

    fun getInfo(context: Context): SavedWatchAudio {
        val w = wavFile(context).takeIf { it.exists() && it.length() > 44 }
        val o = oggFile(context).takeIf { it.exists() && it.length() > 44 }
        val ts = maxOf(w?.lastModified() ?: 0L, o?.lastModified() ?: 0L)
        return SavedWatchAudio(wavFile = w, oggFile = o, updatedAtMs = ts)
    }
}

class WatchAudioPlayer {
    private var player: MediaPlayer? = null

    fun play(
        file: File,
        onPrepared: (durationMs: Int) -> Unit,
        onCompleted: () -> Unit,
        onError: (String) -> Unit
    ) {
        stop()
        runCatching {
            val mp = MediaPlayer()
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            mp.setDataSource(file.absolutePath)
            mp.setOnPreparedListener { ready ->
                onPrepared(ready.duration)
                ready.start()
            }
            mp.setOnCompletionListener {
                stop()
                onCompleted()
            }
            mp.setOnErrorListener { _, what, extra ->
                stop()
                onError("Ошибка воспроизведения ($what/$extra)")
                true
            }
            mp.prepareAsync()
            player = mp
        }.onFailure { err ->
            stop()
            onError(err.message ?: "Не удалось открыть аудиофайл")
        }
    }

    fun stop() {
        runCatching {
            player?.stop()
        }
        runCatching {
            player?.release()
        }
        player = null
    }
}
