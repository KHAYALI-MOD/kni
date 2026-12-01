package com.khayali.kni.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.khayali.kni.KniApplication
import com.khayali.kni.R
import com.khayali.kni.proxy.ProxyServer
import com.khayali.kni.ui.MainActivity

class ProxyForegroundService : Service() {
    private var proxyServer: ProxyServer? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopProxy()
            return START_NOT_STICKY
        }

        startForeground(NOTIFICATION_ID, buildNotification())
        if (proxyServer?.isRunning() != true) {
            try {
                val app = application as KniApplication
                val candidate = ProxyServer(
                    outbound = app.outboundConnectionManager,
                    trafficDao = app.database.trafficDao(),
                    listenPort = PROXY_PORT,
                )
                candidate.start()
                proxyServer = candidate
                getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                    .putBoolean(KEY_RUNNING, true)
                    .remove(KEY_ERROR)
                    .apply()
            } catch (error: Exception) {
                getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                    .putBoolean(KEY_RUNNING, false)
                    .putString(KEY_ERROR, error.message ?: error.javaClass.simpleName)
                    .apply()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        proxyServer?.stop()
        proxyServer = null
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_RUNNING, false).apply()
        super.onDestroy()
    }

    private fun stopProxy() {
        proxyServer?.stop()
        proxyServer = null
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_RUNNING, false).apply()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_channel_proxy),
                NotificationManager.IMPORTANCE_LOW,
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification() = NotificationCompat.Builder(this, CHANNEL_ID)
        .setSmallIcon(android.R.drawable.ic_menu_info_details)
        .setContentTitle(getString(R.string.notification_title))
        .setContentText(getString(R.string.notification_text))
        .setOngoing(true)
        .setContentIntent(
            PendingIntent.getActivity(
                this,
                0,
                Intent(this, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            ),
        )
        .build()

    companion object {
        const val PROXY_PORT = 8080
        const val ACTION_STOP = "com.khayali.kni.action.STOP_PROXY"
        const val PREFS = "kni_proxy_state"
        const val KEY_RUNNING = "proxy_running"
        const val KEY_ERROR = "proxy_error"
        private const val CHANNEL_ID = "kni_proxy_channel"
        private const val NOTIFICATION_ID = 4101
    }
}
