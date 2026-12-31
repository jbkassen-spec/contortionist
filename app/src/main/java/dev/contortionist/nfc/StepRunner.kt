package dev.contortionist.nfc

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.widget.Toast
import dev.contortionist.App
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Runs a sticker's steps. Screens open last, because this app leaves the front when they do. */
class StepRunner(private val activity: Activity) {
    private val app = activity.application as App

    fun run(sticker: Sticker) {
        toast(sticker.name)
        val (screens, others) = sticker.steps.partition { it is Step.OpenApp || it is Step.OpenUrl }
        (others + screens).forEach(::start)
    }

    private fun start(step: Step) {
        when (step) {
            is Step.OpenApp -> app.packageManager.getLaunchIntentForPackage(step.packageName)?.let(::open)
                ?: toast("${step.appName} is not installed")
            is Step.OpenUrl -> open(Intent(Intent.ACTION_VIEW, Uri.parse(step.url)))
            is Step.WebRequest -> app.scope.launch {
                val problem = withContext(Dispatchers.IO) { request(step) }
                if (problem != null) toast(problem)
            }
            Step.LockPc -> app.scope.launch {
                if (app.pc.ensureConnected()) app.pc.lock() else toast("Could not reach your PC")
            }
            Step.Torch -> toggleTorch()
            Step.PlayMusic -> {
                val audio = app.getSystemService(AudioManager::class.java)
                audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY))
                audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PLAY))
            }
        }
    }

    private fun open(intent: Intent) = try {
        activity.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: ActivityNotFoundException) {
        toast("Nothing on this phone can open that")
    }

    private fun request(step: Step.WebRequest): String? = try {
        (URL(step.url).openConnection() as HttpURLConnection).run {
            connectTimeout = 5000
            readTimeout = 5000
            try {
                if (step.post) {
                    requestMethod = "POST"
                    doOutput = true
                    if (step.body.trimStart().startsWith("{")) setRequestProperty("Content-Type", "application/json")
                    outputStream.use { it.write(step.body.toByteArray()) }
                }
                if (responseCode in 200..399) null else "The device answered with error $responseCode"
            } finally {
                disconnect()
            }
        }
    } catch (e: IOException) {
        "No answer from ${URL(step.url).host}"
    }

    private fun toggleTorch() {
        val cameras = app.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val torch = try {
            cameras.cameraIdList.firstOrNull {
                cameras.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
        } catch (e: CameraAccessException) {
            null
        } ?: return toast("This phone has no torch")
        // Android reports the current state right after registering, so read it once and flip it.
        cameras.registerTorchCallback(object : CameraManager.TorchCallback() {
            override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
                if (cameraId != torch) return
                cameras.unregisterTorchCallback(this)
                try {
                    cameras.setTorchMode(torch, !enabled)
                } catch (e: CameraAccessException) {
                    toast("The camera is using the torch")
                }
            }

            override fun onTorchModeUnavailable(cameraId: String) {
                if (cameraId != torch) return
                cameras.unregisterTorchCallback(this)
                toast("The camera is using the torch")
            }
        }, Handler(Looper.getMainLooper()))
    }

    private fun toast(text: String) = Toast.makeText(app, text, Toast.LENGTH_SHORT).show()
}
