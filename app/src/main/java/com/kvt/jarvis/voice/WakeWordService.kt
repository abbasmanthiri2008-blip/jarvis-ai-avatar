package com.kvt.jarvis.voice

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.content.ContextCompat

/**
 * Contract for plugging in a real offline keyword-spotting engine
 * (e.g., Picovoice Porcupine with a licensed custom "Hey JARVIS" .ppn model).
 */
interface WakeWordDetector {
    fun start(onDetected: () -> Unit)
    fun stop()
}

/**
 * Preserved v0.1 foreground microphone service shell.
 * Intentionally does NOT secretly record or stream microphone audio until a
 * licensed offline wake-word detector model is attached.
 */
class WakeWordService : Service() {

    override fun onCreate() {
        super.onCreate()
        val hasAudio = ContextCompat.checkSelfPermission(
            this, Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasAudio) {
            stopSelf()
            return
        }

        try {
            createChannel()
            val notification = Notification.Builder(this, CHANNEL_ID)
                .setContentTitle("JARVIS Wake-Word Service")
                .setContentText("Foreground ready • Attach offline keyword model (e.g. Porcupine)")
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setOngoing(true)
                .build()

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (_: Throwable) {
            stopSelf()
        }
    }

    private fun createChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID, "JARVIS Wake Word", NotificationManager.IMPORTANCE_LOW
        )
        getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            try { stopForeground(STOP_FOREGROUND_REMOVE) } catch (_: Throwable) {}
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_STOP = "com.kvt.jarvis.action.STOP_WAKE_WORD"
        private const val CHANNEL_ID = "jarvis_wake_word"
        private const val NOTIFICATION_ID = 1001
    }
}
