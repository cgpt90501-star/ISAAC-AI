package com.mutebi.isaacai

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat

/**
 * Keeps Android aware that a user-requested ISAAC task is active.
 * The task plan is persisted separately so it can be resumed safely
 * if Android or the user closes the app.
 */
class IsaacTaskForegroundService : Service() {

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "ISAAC task progress",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Shows when a phone task requested by you is running."
                setShowBadge(false)
            }
            getSystemService(NotificationManager::class.java)
                .createNotificationChannel(channel)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_popup_sync)
            .setContentTitle("MUTEBI ISAAC AI is working")
            .setContentText("A task you requested is in progress. Open ISAAC to monitor or stop it.")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

        startForeground(NOTIFICATION_ID, notification)
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val CHANNEL_ID = "isaac_task_progress"
        private const val NOTIFICATION_ID = 260917
    }
}
