package dev.slava.watchai.service

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.slava.watchai.WatchAiApp

class WatchAutoConnectReceiver : BroadcastReceiver() {
    @SuppressLint("MissingPermission")
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val app = context.applicationContext as? WatchAiApp ?: WatchAiApp.instance
        val settings = app.store.settings.value

        when (action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_LOCKED_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_USER_PRESENT -> {
                WatchAiApp.ensureServiceStarted(context, "rx:$action", reconnectIfIdle = true)
            }

            BluetoothAdapter.ACTION_STATE_CHANGED -> {
                val state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
                if (state == BluetoothAdapter.STATE_ON) {
                    WatchAiApp.ensureServiceStarted(context, "bt_on", reconnectIfIdle = true)
                } else if (state == BluetoothAdapter.STATE_OFF || state == BluetoothAdapter.STATE_TURNING_OFF) {
                    WatchAssistantService.instance?.onBluetoothTurnedOff()
                }
            }

            BluetoothDevice.ACTION_ACL_CONNECTED -> {
                @Suppress("DEPRECATION")
                val dev: BluetoothDevice? = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                val targetMac = settings.watchMac.trim()
                val devAddr = runCatching { dev?.address }.getOrNull().orEmpty()
                if (targetMac.isBlank() || devAddr.equals(targetMac, ignoreCase = true)) {
                    WatchAiApp.ensureServiceStarted(context, "acl_connected:$devAddr", reconnectIfIdle = true)
                }
            }
        }
    }
}
