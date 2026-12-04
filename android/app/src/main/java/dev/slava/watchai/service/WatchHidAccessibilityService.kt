package dev.slava.watchai.service

import android.accessibilityservice.AccessibilityService
import android.os.Build
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import dev.slava.watchai.WatchAiApp
import dev.slava.watchai.data.ButtonActionType
import dev.slava.watchai.data.WatchButton

class WatchHidAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        WatchAiApp.instance.store.addLog("SYS", "HID", "Accessibility HID сервис активен")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Not used; only hardware key events from watch HID are filtered
    }

    override fun onInterrupt() {
        // No ongoing feedback to interrupt
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        val store = WatchAiApp.instance.store
        val settings = store.settings.value
        val cameraBinding = settings.buttonBindings[WatchButton.CAMERA_SHUTTER]
        if (cameraBinding == null || cameraBinding.action == ButtonActionType.NONE) {
            return false
        }
        if (!isWatchInputDevice(event, settings.watchMac, settings.watchName)) {
            return false
        }
        if (!isWatchedCameraKey(event.keyCode)) {
            return false
        }

        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            store.addLog(
                "RX",
                "HID",
                "Watch HID key=${KeyEvent.keyCodeToString(event.keyCode)} dev=${event.device?.name}"
            )
            WatchAssistantService.instance?.onWatchCameraShutterPressed()
                ?: WatchAiApp.ensureServiceStarted(this, "hid_camera_key", reconnectIfIdle = true)
        }
        return true
    }

    fun takeSystemScreenshot(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false
        return runCatching { performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT) }.getOrDefault(false)
    }

    companion object {
        @Volatile
        var instance: WatchHidAccessibilityService? = null
            private set

        private val WATCH_HID_KEYCODES = setOf(
            KeyEvent.KEYCODE_VOLUME_UP,
            KeyEvent.KEYCODE_VOLUME_DOWN,
            KeyEvent.KEYCODE_CAMERA,
            KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_HEADSETHOOK
        )

        fun isWatchedCameraKey(keyCode: Int): Boolean = keyCode in WATCH_HID_KEYCODES

        fun isWatchInputDevice(
            event: KeyEvent,
            configuredMac: String,
            configuredName: String
        ): Boolean {
            val dev = event.device ?: return false
            if (!dev.isExternal) return false
            if (dev.vendorId == 0x0ac4 && dev.productId == 0xb009) return true
            val devName = dev.name.orEmpty()
            if (devName.contains("Redmi Watch", ignoreCase = true) ||
                devName.contains("Xiaomi Watch", ignoreCase = true)
            ) {
                return true
            }
            if (configuredName.isNotBlank() && devName.contains(configuredName.take(12), ignoreCase = true)) {
                return true
            }
            val macSuffix = configuredMac.trim().uppercase().takeLast(5).replace(":", "")
            return macSuffix.length == 4 && devName.contains(macSuffix, ignoreCase = true)
        }
    }
}
