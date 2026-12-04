package dev.slava.watchai.ui

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.TotalCaptureResult
import android.media.ImageReader
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.HandlerThread
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.core.content.ContextCompat
import dev.slava.watchai.WatchAiApp
import dev.slava.watchai.service.WatchAssistantService
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class QuickSnapActivity : ComponentActivity() {

    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var imageReader: ImageReader? = null
    private var bgThread: HandlerThread? = null
    private var bgHandler: Handler? = null
    private var finished = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            runCatching {
                startActivity(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA))
            }
            WatchAssistantService.instance?.notifyExternalActionStatus("CAMERA OPEN", "Нет права CAMERA")
            finish()
            return
        }

        val thread = HandlerThread("QuickSnapCam").apply { start() }
        bgThread = thread
        val handler = Handler(thread.looper)
        bgHandler = handler

        handler.postDelayed({
            if (!finished) {
                WatchAssistantService.instance?.notifyExternalActionStatus("PHOTO TIMEOUT", "Таймаут камеры")
                cleanupAndFinish()
            }
        }, 6500L)

        takeRearPhoto(handler)
    }

    @Suppress("MissingPermission")
    private fun takeRearPhoto(handler: Handler) {
        val cm = getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val cameraId = cm.cameraIdList.firstOrNull { id ->
            cm.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING) ==
                CameraCharacteristics.LENS_FACING_BACK
        } ?: cm.cameraIdList.firstOrNull()

        if (cameraId == null) {
            WatchAssistantService.instance?.notifyExternalActionStatus("NO CAMERA", "Камера не найдена")
            cleanupAndFinish()
            return
        }

        val reader = ImageReader.newInstance(1280, 720, ImageFormat.JPEG, 2)
        imageReader = reader
        reader.setOnImageAvailableListener({ ir ->
            val img = ir.acquireLatestImage() ?: return@setOnImageAvailableListener
            try {
                val buf = img.planes[0].buffer
                val bytes = ByteArray(buf.remaining())
                buf.get(bytes)
                saveJpeg(bytes)
                WatchAiApp.instance.store.addLog("SYS", "BTN", "Фото сохранено в DCIM/WatchAI (${bytes.size / 1024} КБ)")
                WatchAssistantService.instance?.notifyExternalActionStatus("PHOTO OK", "Фото в DCIM/WatchAI")
            } catch (e: Throwable) {
                WatchAiApp.instance.store.addLog("SYS", "BTN", "Ошибка сохранения фото: ${e.message}")
                WatchAssistantService.instance?.notifyExternalActionStatus("PHOTO ERR", e.message ?: "Ошибка")
            } finally {
                img.close()
                cleanupAndFinish()
            }
        }, handler)

        runCatching {
            cm.openCamera(cameraId, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    cameraDevice = camera
                    runCatching {
                        val surfaces = listOf(reader.surface)
                        camera.createCaptureSession(surfaces, object : CameraCaptureSession.StateCallback() {
                            override fun onConfigured(session: CameraCaptureSession) {
                                captureSession = session
                                runCatching {
                                    val req = camera.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                                        addTarget(reader.surface)
                                        set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
                                        set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                                        set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                                    }
                                    session.capture(req.build(), object : CameraCaptureSession.CaptureCallback() {
                                        override fun onCaptureCompleted(
                                            s: CameraCaptureSession,
                                            r: CaptureRequest,
                                            res: TotalCaptureResult
                                        ) = Unit
                                    }, handler)
                                }.onFailure { err ->
                                    WatchAssistantService.instance?.notifyExternalActionStatus("PHOTO ERR", err.message ?: "Capture")
                                    cleanupAndFinish()
                                }
                            }

                            override fun onConfigureFailed(session: CameraCaptureSession) {
                                WatchAssistantService.instance?.notifyExternalActionStatus("PHOTO ERR", "Camera config")
                                cleanupAndFinish()
                            }
                        }, handler)
                    }.onFailure { err ->
                        WatchAssistantService.instance?.notifyExternalActionStatus("PHOTO ERR", err.message ?: "Session")
                        cleanupAndFinish()
                    }
                }

                override fun onDisconnected(camera: CameraDevice) = cleanupAndFinish()

                override fun onError(camera: CameraDevice, error: Int) {
                    WatchAssistantService.instance?.notifyExternalActionStatus("PHOTO ERR", "Cam err=$error")
                    cleanupAndFinish()
                }
            }, handler)
        }.onFailure { err ->
            WatchAiApp.instance.store.addLog("SYS", "BTN", "Не удалось открыть камеру: ${err.message}")
            WatchAssistantService.instance?.notifyExternalActionStatus("PHOTO BLOCK", "Откройте экран")
            cleanupAndFinish()
        }
    }

    private fun saveJpeg(bytes: ByteArray) {
        val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "WatchAI_$ts.jpg")
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_DCIM}/WatchAI")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        }
        val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return
        contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            contentResolver.update(uri, values, null, null)
        }
    }

    private fun cleanupAndFinish() {
        if (finished) return
        finished = true
        runCatching { captureSession?.close() }
        captureSession = null
        runCatching { cameraDevice?.close() }
        cameraDevice = null
        runCatching { imageReader?.close() }
        imageReader = null
        runCatching { bgThread?.quitSafely() }
        bgThread = null
        runOnUiThread { finish() }
    }

    override fun onDestroy() {
        cleanupAndFinish()
        super.onDestroy()
    }
}
