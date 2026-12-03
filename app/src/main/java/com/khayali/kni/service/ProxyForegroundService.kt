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
import com.khayali.kni.db.TrafficDao
import com.khayali.kni.db.TrafficEntity
import com.khayali.kni.proxy.ProxyServer
import com.khayali.kni.ui.MainActivity
import com.khayali.kni.vpn.Socks5CaptureServer
import com.khayali.kni.vpn.Socks5DatagramProtector
import com.khayali.kni.vpn.Socks5ServerErrorSink
import com.khayali.kni.vpn.Socks5TcpConnector
import com.khayali.kni.vpn.Socks5TrafficSink
import com.khayali.kni.vpn.Socks5UdpResolver
import com.khayali.kni.vpn.Socks5UdpTarget
import com.khayali.kni.vpn.Socks5Upstream
import java.net.BindException

class ProxyForegroundService : Service() {
    private var proxyServer: ProxyServer? = null
    private var socks5Server: Socks5CaptureServer? = null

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
        if (proxyServer?.isRunning() != true || socks5Server?.isRunning() != true) {
            val app = application as KniApplication
            val http = ProxyServer(
                outbound = app.outboundConnectionManager,
                trafficDao = app.database.trafficDao(),
                listenPort = PROXY_PORT,
            )
            var socks: Socks5CaptureServer? = null
            try {
                http.start()
                socks = newSocks5Server(app, SOCKS_PORT)
                try {
                    socks.start()
                } catch (error: BindException) {
                    socks.close()
                    socks = newSocks5Server(app, 0)
                    socks.start()
                }

                proxyServer = http
                socks5Server = socks
                getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                    .putBoolean(KEY_RUNNING, true)
                    .putInt(KEY_SOCKS_PORT, socks.port)
                    .remove(KEY_ERROR)
                    .remove(KEY_SOCKS_ERROR)
                    .apply()
                getSystemService(NotificationManager::class.java)
                    .notify(NOTIFICATION_ID, buildNotification(socks.port))
            } catch (error: Exception) {
                runCatching { socks?.close() }
                http.stop()
                proxyServer = null
                socks5Server = null
                getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                    .putBoolean(KEY_RUNNING, false)
                    .putString(KEY_ERROR, error.message ?: error.javaClass.simpleName)
                    .remove(KEY_SOCKS_PORT)
                    .apply()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun newSocks5Server(app: KniApplication, listenPort: Int): Socks5CaptureServer {
        val outbound = app.outboundConnectionManager
        val dao: TrafficDao = app.database.trafficDao()
        return Socks5CaptureServer(
            tcpConnector = Socks5TcpConnector { host, port ->
                val opened = outbound.openSocket(host, port)
                Socks5Upstream(
                    socket = opened.socket,
                    connectedIp = opened.connectedIp,
                    resolutionSource = opened.target.source.name,
                )
            },
            udpResolver = Socks5UdpResolver { host, port ->
                val target = outbound.resolve(host, port)
                Socks5UdpTarget(
                    originalHost = target.originalHostname,
                    port = target.port,
                    ip = target.resolvedIp,
                    resolutionSource = target.source.name,
                )
            },
            // Proxy Mode does not own a VpnService. Do not call protect(): KNI's
            // sockets must follow Android's normal route, including VPNIFY when
            // VPNIFY routes this application's UID through its tunnel.
            datagramProtector = Socks5DatagramProtector { true },
            trafficSink = Socks5TrafficSink { flow ->
                val hostForUrl = if (flow.hostname.contains(':')) "[\${flow.hostname}]" else flow.hostname
                dao.insert(
                    TrafficEntity(
                        createdAt = flow.startedAt,
                        method = flow.transport,
                        url = "\${flow.transport.lowercase()}://$hostForUrl:\${flow.port}",
                        hostname = flow.hostname,
                        port = flow.port,
                        connectedIp = flow.connectedIp,
                        resolutionSource = flow.resolutionSource?.let { "SOCKS5:$it" } ?: "SOCKS5",
                        protocol = "SOCKS5/\${flow.transport}",
                        statusCode = null,
                        requestHeaders = "SOCKS5 \${flow.transport} $hostForUrl:\${flow.port}\r\n",
                        responseHeaders = "",
                        requestBodyPreview = flow.requestPreview,
                        responseBodyPreview = flow.responsePreview,
                        requestBodyTruncated = flow.bytesUploaded > (flow.requestPreview?.size ?: 0),
                        responseBodyTruncated = flow.bytesDownloaded > (flow.responsePreview?.size ?: 0),
                        bytesUploaded = flow.bytesUploaded,
                        bytesDownloaded = flow.bytesDownloaded,
                        durationMs = flow.durationMs,
                        error = flow.error,
                    ),
                )
                dao.trimTo(ProxyServer.MAX_TRAFFIC_ROWS)
            },
            serverErrorSink = Socks5ServerErrorSink { error ->
                getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                    .putString(KEY_SOCKS_ERROR, error.message ?: error.javaClass.simpleName)
                    .apply()
            },
            listenPort = listenPort,
        )
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        socks5Server?.close()
        socks5Server = null
        proxyServer?.stop()
        proxyServer = null
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .putBoolean(KEY_RUNNING, false)
            .remove(KEY_SOCKS_PORT)
            .apply()
        super.onDestroy()
    }

    private fun stopProxy() {
        socks5Server?.close()
        socks5Server = null
        proxyServer?.stop()
        proxyServer = null
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .putBoolean(KEY_RUNNING, false)
            .remove(KEY_SOCKS_PORT)
            .apply()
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

    private fun buildNotification(socksPort: Int = SOCKS_PORT) = NotificationCompat.Builder(this, CHANNEL_ID)
        .setSmallIcon(android.R.drawable.ic_menu_info_details)
        .setContentTitle(getString(R.string.notification_title))
        .setContentText(getString(R.string.notification_text, socksPort))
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
        const val SOCKS_PORT = 1080
        const val ACTION_STOP = "com.khayali.kni.action.STOP_PROXY"
        const val PREFS = "kni_proxy_state"
        const val KEY_RUNNING = "proxy_running"
        const val KEY_ERROR = "proxy_error"
        const val KEY_SOCKS_ERROR = "socks5_proxy_error"
        const val KEY_SOCKS_PORT = "socks5_proxy_port"
        private const val CHANNEL_ID = "kni_proxy_channel"
        private const val NOTIFICATION_ID = 4101
    }
}
