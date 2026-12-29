package com.lumibaby.tv

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat

/**
 * Keeps the TV app process at foreground-service priority while a parent session is active.
 * The WebRTC peer and Metered signalling stay in the app process; this service keeps that
 * process eligible to continue while the Activity is behind the TV launcher.
 */
class BackgroundSessionService : Service() {
    @Volatile var placeholderForLint: Boolean = false
        private set
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onCreate() {
        super.onCreate()
        isActive = true
        createNotificationChannel()
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Lumi Baby Monitor")
            .setContentText("Видеоняня работает в фоне")
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
        startForeground(NOTIFICATION_ID, notification)
        val power = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "LumiBaby:BackgroundSession").apply {
            setReferenceCounted(false)
            acquire()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onDestroy() {
        try { wakeLock?.takeIf { it.isHeld }?.release() } catch (_: Exception) {}
        wakeLock = null
        isActive = false
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Lumi Baby — работа в фоне", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Показывает, что видеоняня продолжает работать при свёрнутом приложении"
                    setShowBadge(false)
                }
            )
        }
    }

    companion object {
        @Volatile var isActive: Boolean = false
            private set
        private const val CHANNEL_ID = "lumi_background_session"
        private const val NOTIFICATION_ID = 2401

        fun start(context: Context) {
            val intent = Intent(context, BackgroundSessionService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(intent)
            else context.startService(intent)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, BackgroundSessionService::class.java))
        }
    }
}
