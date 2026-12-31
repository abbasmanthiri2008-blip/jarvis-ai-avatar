package com.kvt.jarvis.automation

import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraManager
import android.net.Uri
import android.provider.AlarmClock
import android.provider.Settings

data class AutomationAction(
    val id: String,
    val title: String,
    val tamilSubtitle: String,
    val requiresConfirmation: Boolean = true
)

/**
 * Safe Android device automation module.
 * Enforces strict safety rules:
 * - Never accesses banking/payments.
 * - Never sends messages or places calls silently (dialer draft only after confirmation).
 */
class AutomationManager(private val context: Context) {

    private var torchOn = false

    fun availableActions(): List<AutomationAction> = listOf(
        AutomationAction("timer_5m", "Start 5-min Timer", "5 நிமிட டைமர் அமை"),
        AutomationAction("open_tts", "Open TTS Settings", "தமிழ் offline குரல் நிறுவ"),
        AutomationAction("open_dialer", "Open Dialer (No Auto-Call)", "அழைப்பான் திற (தானாக அழைக்காது)"),
        AutomationAction("toggle_torch", "Toggle Flashlight", "ஃப்ளாஷ்லைட் ஆன்/ஆஃப்"),
        AutomationAction("open_wifi", "Open Internet Settings", "இணைய அமைப்புகளைத் திற")
    )

    fun executeConfirmed(actionId: String): Result<String> = try {
        when (actionId) {
            "timer_5m" -> {
                val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
                    putExtra(AlarmClock.EXTRA_LENGTH, 300)
                    putExtra(AlarmClock.EXTRA_MESSAGE, "JARVIS Timer")
                    putExtra(AlarmClock.EXTRA_SKIP_UI, false)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
                Result.success("Opened Clock app with 5-minute timer")
            }
            "open_tts" -> {
                val intent = Intent("com.android.settings.TTS_SETTINGS").apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
                Result.success("Opened Android TTS Settings")
            }
            "open_dialer" -> {
                val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:")).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
                Result.success("Opened Dialer (no call placed)")
            }
            "toggle_torch" -> {
                val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
                val backCam = cm.cameraIdList.firstOrNull()
                    ?: return Result.failure(IllegalStateException("No camera flash available"))
                torchOn = !torchOn
                cm.setTorchMode(backCam, torchOn)
                Result.success(if (torchOn) "Flashlight ON" else "Flashlight OFF")
            }
            "open_wifi" -> {
                val intent = Intent(Settings.ACTION_WIFI_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
                Result.success("Opened Wi-Fi settings")
            }
            else -> Result.failure(IllegalArgumentException("Unknown action: $actionId"))
        }
    } catch (e: Exception) {
        Result.failure(e)
    }
}
