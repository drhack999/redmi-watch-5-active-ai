package dev.slava.watchai.service

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.core.content.ContextCompat
import dev.slava.watchai.WatchAiApp
import dev.slava.watchai.data.AssistantPhase
import dev.slava.watchai.data.MediaControlMode

class WatchAiTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        refreshTile()
    }

    override fun onClick() {
        super.onClick()
        val app = applicationContext as? WatchAiApp ?: WatchAiApp.instance
        val runtime = app.store.runtime.value
        val svc = WatchAssistantService.instance

        if (svc == null || runtime.phase == AssistantPhase.DISCONNECTED) {
            val intent = Intent(this, WatchAssistantService::class.java).apply {
                action = WatchAssistantService.ACTION_RECONNECT
            }
            runCatching { ContextCompat.startForegroundService(this, intent) }
                .onFailure { err ->
                    app.store.addLog("SYS", "SYS", "Tile start error: ${err.message}")
                }
        } else {
            svc.setMediaMode(app.store.settings.value.mediaMode.next())
        }
        refreshTile()
    }

    private fun refreshTile() {
        val tile = qsTile ?: return
        val app = applicationContext as? WatchAiApp ?: WatchAiApp.instance
        val runtime = app.store.runtime.value
        val mode = app.store.settings.value.mediaMode

        tile.label = "Watch AI"
        val isOnline = runtime.phase != AssistantPhase.DISCONNECTED && runtime.phase != AssistantPhase.CONNECTING
        tile.state = if (isOnline) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val bat = runtime.batteryPercent?.let { " $it%" }.orEmpty()
            tile.subtitle = when {
                isOnline -> "Подкл (${mode.shortLabel})$bat"
                runtime.phase == AssistantPhase.CONNECTING -> "Поиск..."
                else -> "Откл (нажмите)"
            }
        }
        tile.updateTile()
    }

    companion object {
        fun requestUpdate(context: Context) {
            runCatching {
                requestListeningState(
                    context.applicationContext,
                    ComponentName(context.applicationContext, WatchAiTileService::class.java)
                )
            }
        }
    }
}
