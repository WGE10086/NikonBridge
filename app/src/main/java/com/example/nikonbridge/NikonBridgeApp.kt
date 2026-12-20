package com.example.nikonbridge

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build

/** Application entry point: registers the foreground-service notification channel. */
class NikonBridgeApp : Application() {
    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "相机连接",
                NotificationManager.IMPORTANCE_LOW
            ).apply { description = "保持与尼康相机的 Wi-Fi / PTP 会话" }
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
    }

    companion object {
        const val CHANNEL_ID = "nikonbridge_connection"
    }
}
