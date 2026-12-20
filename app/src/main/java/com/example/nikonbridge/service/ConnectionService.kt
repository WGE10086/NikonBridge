package com.example.nikonbridge.service

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.example.nikonbridge.MainActivity
import com.example.nikonbridge.NikonBridgeApp

/**
 * Foreground service that keeps the camera Wi-Fi association and PTP session
 * alive while the app is backgrounded during long transfers.
 */
class ConnectionService : Service() {

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val notification: Notification = NotificationCompat.Builder(this, NikonBridgeApp.CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle("尼康相机已连接")
            .setContentText("正在保持相机会话，传输完成后可关闭")
            .setContentIntent(open)
            .setOngoing(true)
            .build()
        startForeground(1, notification)
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
