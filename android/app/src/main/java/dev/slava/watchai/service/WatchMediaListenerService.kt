package dev.slava.watchai.service

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.view.KeyEvent
import dev.slava.watchai.protocol.MusicSnapshot
import dev.slava.watchai.protocol.WatchMediaKeyEvent
import dev.slava.watchai.protocol.XiaomiCmd

class WatchMediaListenerService : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        instance = this
    }

    override fun onListenerDisconnected() {
        if (instance === this) {
            instance = null
        }
        super.onListenerDisconnected()
    }

    companion object {
        @Volatile
        private var instance: WatchMediaListenerService? = null

        fun isPermissionGranted(context: Context): Boolean {
            val enabled = Settings.Secure.getString(
                context.contentResolver,
                "enabled_notification_listeners"
            ).orEmpty()
            return enabled.contains(context.packageName)
        }

        fun openPermissionSettings(context: Context) {
            val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }

        fun getMusicSnapshot(context: Context): MusicSnapshot {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            val curVol = am.getStreamVolume(AudioManager.STREAM_MUSIC)
            val volPct = ((curVol * 100f) / maxVol).toInt().coerceIn(0, 100)

            val controller = getActiveController(context)
            if (controller != null) {
                val meta = controller.metadata
                val state = controller.playbackState
                val title = meta?.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty()
                val artist = meta?.getString(MediaMetadata.METADATA_KEY_ARTIST)
                    ?: meta?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST).orEmpty()
                val duration = meta?.getLong(MediaMetadata.METADATA_KEY_DURATION)?.toInt() ?: 0
                val pos = state?.position?.toInt() ?: 0
                val playing = state?.state == PlaybackState.STATE_PLAYING
                return MusicSnapshot(
                    isPlaying = playing,
                    title = title,
                    artist = artist,
                    positionMs = pos,
                    durationMs = duration,
                    volumePercent = volPct
                )
            }

            return MusicSnapshot(
                isPlaying = am.isMusicActive,
                title = if (am.isMusicActive) "Музыка на телефоне" else "",
                artist = "",
                positionMs = 0,
                durationMs = 0,
                volumePercent = volPct
            )
        }

        fun handleWatchMediaButton(
            context: Context,
            event: WatchMediaKeyEvent
        ) {
            if (event.key == XiaomiCmd.MEDIA_KEY_VOL) {
                adjustVolumeStep(context, raise = event.isVolumeUp, showUi = false)
                return
            }

            val controller = getActiveController(context)
            if (controller != null) {
                val tc = controller.transportControls
                when (event.key) {
                    XiaomiCmd.MEDIA_KEY_PLAY -> tc.play()
                    XiaomiCmd.MEDIA_KEY_PAUSE -> tc.pause()
                    XiaomiCmd.MEDIA_KEY_PREV -> tc.skipToPrevious()
                    XiaomiCmd.MEDIA_KEY_NEXT -> tc.skipToNext()
                }
                return
            }

            val androidKey = when (event.key) {
                XiaomiCmd.MEDIA_KEY_PLAY -> KeyEvent.KEYCODE_MEDIA_PLAY
                XiaomiCmd.MEDIA_KEY_PAUSE -> KeyEvent.KEYCODE_MEDIA_PAUSE
                XiaomiCmd.MEDIA_KEY_PREV -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
                XiaomiCmd.MEDIA_KEY_NEXT -> KeyEvent.KEYCODE_MEDIA_NEXT
                else -> return
            }
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, androidKey))
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, androidKey))
        }

        fun togglePlayPause(context: Context): Boolean {
            val controller = getActiveController(context)
            if (controller != null) {
                val playing = controller.playbackState?.state == PlaybackState.STATE_PLAYING
                if (playing) {
                    controller.transportControls.pause()
                } else {
                    controller.transportControls.play()
                }
                return !playing
            }
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE))
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE))
            return !am.isMusicActive
        }

        fun skipNext(context: Context) {
            val controller = getActiveController(context)
            if (controller != null) {
                controller.transportControls.skipToNext()
                return
            }
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_NEXT))
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_NEXT))
        }

        fun skipPrev(context: Context) {
            val controller = getActiveController(context)
            if (controller != null) {
                controller.transportControls.skipToPrevious()
                return
            }
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PREVIOUS))
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PREVIOUS))
        }

        fun seekBySeconds(context: Context, deltaSeconds: Int): Boolean {
            val controller = getActiveController(context)
            if (controller != null) {
                val state = controller.playbackState
                val curPos = state?.position ?: -1L
                val tc = controller.transportControls
                if (curPos >= 0L) {
                    val target = (curPos + deltaSeconds * 1000L).coerceAtLeast(0L)
                    tc.seekTo(target)
                } else if (deltaSeconds >= 0) {
                    tc.fastForward()
                } else {
                    tc.rewind()
                }
                return true
            }
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val code = if (deltaSeconds >= 0) KeyEvent.KEYCODE_MEDIA_FAST_FORWARD else KeyEvent.KEYCODE_MEDIA_REWIND
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
            return false
        }

        fun adjustVolumeStep(context: Context, raise: Boolean, showUi: Boolean = true): Int {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val dir = if (raise) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER
            val flags = if (showUi) AudioManager.FLAG_SHOW_UI else 0
            am.adjustStreamVolume(AudioManager.STREAM_MUSIC, dir, flags)
            val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            val curVol = am.getStreamVolume(AudioManager.STREAM_MUSIC)
            return ((curVol * 100f) / maxVol).toInt().coerceIn(0, 100)
        }

        private fun getActiveController(context: Context): MediaController? {
            if (!isPermissionGranted(context)) return null
            return runCatching {
                val msm = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
                val cn = ComponentName(context, WatchMediaListenerService::class.java)
                val sessions = msm.getActiveSessions(cn)
                sessions.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
                    ?: sessions.firstOrNull()
            }.getOrNull()
        }
    }
}
