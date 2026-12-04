package dev.slava.watchai

import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import androidx.core.content.ContextCompat
import dev.slava.watchai.data.AppStore
import dev.slava.watchai.service.WatchAssistantService
import dev.slava.watchai.service.WatchAutoConnectReceiver
import dev.slava.watchai.util.SystemProtectionHelper

class WatchAiApp : Application() {
    lateinit var store: AppStore
        private set

    private val userPresentReceiver = WatchAutoConnectReceiver()

    override fun onCreate() {
        super.onCreate()
        instance = this
        store = AppStore(this)

        runCatching {
            val filter = IntentFilter(Intent.ACTION_USER_PRESENT)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(userPresentReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                registerReceiver(userPresentReceiver, filter)
            }
        }

        ensureServiceStarted(this, "app_launch", reconnectIfIdle = false)
    }

    companion object {
        lateinit var instance: WatchAiApp
            private set

        fun ensureServiceStarted(context: Context, reason: String, reconnectIfIdle: Boolean = true) {
            val app = (context.applicationContext as? WatchAiApp) ?: instance
            val settings = app.store.settings.value
            if (!SystemProtectionHelper.canAutoConnectNow(context, settings)) {
                return
            }

            val svc = WatchAssistantService.instance
            if (svc != null) {
                if (reconnectIfIdle) {
                    svc.wakeReconnectIfIdle(reason)
                }
                return
            }

            val intent = Intent(context, WatchAssistantService::class.java).apply {
                action = if (reconnectIfIdle) {
                    WatchAssistantService.ACTION_CONNECT_IF_IDLE
                } else {
                    WatchAssistantService.ACTION_START
                }
            }
            runCatching {
                ContextCompat.startForegroundService(context, intent)
                app.store.addLog("SYS", "SYS", "Автостарт сервиса ($reason)")
            }.onFailure { err ->
                app.store.addLog("SYS", "SYS", "Фоновый автостарт ограничен ОС ($reason): ${err.message}")
            }
        }
    }
}
