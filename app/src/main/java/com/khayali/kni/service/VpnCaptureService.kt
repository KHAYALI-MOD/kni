package com.khayali.kni.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.VpnService
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import com.khayali.kni.KniApplication
import com.khayali.kni.R
import com.khayali.kni.db.TrafficEntity
import com.khayali.kni.net.DefaultOutboundConnectionManager
import com.khayali.kni.ui.VpnCaptureActivity
import com.khayali.kni.vpn.Socks5CaptureServer
import com.khayali.kni.vpn.Socks5DatagramProtector
import com.khayali.kni.vpn.Socks5ServerErrorSink
import com.khayali.kni.vpn.Socks5TcpConnector
import com.khayali.kni.vpn.Socks5TrafficSink
import com.khayali.kni.vpn.Socks5UdpResolver
import com.khayali.kni.vpn.Socks5UdpTarget
import com.khayali.kni.vpn.Socks5Upstream
import hev.htproxy.TProxyService
import java.io.File
import java.io.IOException
import java.net.DatagramSocket
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Optional, user-authorized VPN capture mode.
 *
 * Android normally permits one active VPN per user/profile. Establishing this
 * service replaces the active VPN; it never edits VPNIFY settings or attempts
 * to reconnect another VPN. The user must explicitly start this mode.
 */
class VpnCaptureService : VpnService() {
    private val worker = Executors.newSingleThreadExecutor { task ->
        Thread(task, "KNI-VPN-Service").apply { isDaemon = true }
    }
    private val mainHandler = Handler(Looper.getMainLooper())
    private val starting = AtomicBoolean(false)
    private val engineLock = Any()

    @Volatile private var tunFd: ParcelFileDescriptor? = null
    @Volatile private var socksServer: Socks5CaptureServer? = null
    @Volatile private var configFile: File? = null
    @Volatile private var connectivityManager: ConnectivityManager? = null
    @Volatile private var networkCallbackRegistered = false

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = refreshUnderlyingNetworks()
        override fun onLost(network: Network) = refreshUnderlyingNetworks()
        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) =
            refreshUnderlyingNetworks()
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        connectivityManager = getSystemService(ConnectivityManager::class.java)
        registerNetworkCallback()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            worker.execute {
                cleanupEngine()
                updateState(running = false)
                mainHandler.post {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf(startId)
                }
            }
            return START_NOT_STICKY
        }

        if (tunFd != null) return START_NOT_STICKY
        startForeground(NOTIFICATION_ID, buildNotification())
        if (!starting.compareAndSet(false, true)) return START_NOT_STICKY

        val capturePcap = intent?.getBooleanExtra(EXTRA_CAPTURE_PCAP, false) ?: false
        val requestedPackages = intent
            ?.getStringArrayListExtra(EXTRA_ALLOWED_PACKAGES)
            .orEmpty()
            .filter { it.isNotBlank() && it != packageName }
            .distinct()

        worker.execute {
            try {
                startCapture(requestedPackages, capturePcap)
                updateState(
                    running = true,
                    mode = if (requestedPackages.isEmpty()) "ALL_EXCEPT_KNI" else "SELECTED_APPS",
                )
            } catch (error: Throwable) {
                cleanupEngine()
                updateState(running = false, error = error.message ?: error.javaClass.simpleName)
                mainHandler.post {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf(startId)
                }
            } finally {
                starting.set(false)
            }
        }
        return START_NOT_STICKY
    }

    private fun startCapture(requestedPackages: List<String>, capturePcap: Boolean) = synchronized(engineLock) {
        if (tunFd != null) return@synchronized
        if (VpnService.prepare(this) != null) {
            throw IllegalStateException(
                "Android VPN authorization has not been granted; return to KNI and approve the system dialog",
            )
        }

        val underlays = findUnderlyingNetworks()
        val selectedUnderlay = underlays.firstOrNull()
            ?: throw IOException("No active non-VPN network with Internet capability is available")
        val app = application as KniApplication

        // Keep all KNI-owned resolver sockets on a physical underlay, not on the
        // DNS address routed into this TUN. This prevents DNS self-recursion.
        app.dnsNetworkBinding.install { findUnderlyingNetworks().firstOrNull() }

        val outbound = DefaultOutboundConnectionManager(
            pipeline = app.resolutionPipeline,
            socketProtector = { socket -> protectAndBind(socket) },
        )

        val trafficSink = Socks5TrafficSink { flow ->
            val hostForUrl = if (flow.hostname.contains(':')) "[${flow.hostname}]" else flow.hostname
            val requestPreview = flow.requestPreview
            val responsePreview = flow.responsePreview
            val dao = app.database.trafficDao()
            dao.insert(
                TrafficEntity(
                    createdAt = flow.startedAt,
                    method = flow.transport,
                    url = "${flow.transport.lowercase()}://$hostForUrl:${flow.port}",
                    hostname = flow.hostname,
                    port = flow.port,
                    connectedIp = flow.connectedIp,
                    resolutionSource = flow.resolutionSource,
                    protocol = "VPN/${flow.transport}",
                    statusCode = null,
                    requestHeaders = "",
                    responseHeaders = "",
                    requestBodyPreview = requestPreview,
                    responseBodyPreview = responsePreview,
                    requestBodyTruncated = flow.bytesUploaded > (requestPreview?.size ?: 0),
                    responseBodyTruncated = flow.bytesDownloaded > (responsePreview?.size ?: 0),
                    bytesUploaded = flow.bytesUploaded,
                    bytesDownloaded = flow.bytesDownloaded,
                    durationMs = flow.durationMs,
                    error = flow.error,
                ),
            )
            dao.trimTo(MAX_TRAFFIC_ROWS)
        }

        val relay = Socks5CaptureServer(
            tcpConnector = Socks5TcpConnector { host, port ->
                val opened = outbound.openSocket(host, port)
                Socks5Upstream(opened.socket, opened.connectedIp, opened.target.source.name)
            },
            udpResolver = Socks5UdpResolver { host, port ->
                val target = outbound.resolve(host, port)
                Socks5UdpTarget(
                    originalHost = target.originalHostname,
                    port = port,
                    ip = target.resolvedIp,
                    resolutionSource = target.source.name,
                )
            },
            datagramProtector = Socks5DatagramProtector { socket -> protectAndBind(socket) },
            trafficSink = trafficSink,
            serverErrorSink = Socks5ServerErrorSink { error ->
                getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                    .putString(KEY_ERROR, error.message ?: error.javaClass.simpleName)
                    .apply()
            },
        )
        relay.start()
        socksServer = relay

        val installedPackages = requestedPackages.filter { requested ->
            runCatching { packageManager.getApplicationInfo(requested, 0) }.isSuccess
        }
        if (requestedPackages.isNotEmpty() && installedPackages.isEmpty()) {
            throw IOException("None of the selected applications is currently installed")
        }

        val builder = Builder()
            .setSession("KNI VPN Capture")
            .setMtu(TUN_MTU)
            .setBlocking(false)
            .addAddress(TUN_IPV4, 30)
            .addRoute("0.0.0.0", 0)
            .addDnsServer(MAPPED_DNS_IPV4)
            .addAddress(TUN_IPV6, 126)
            .addRoute("::", 0)
            .setUnderlyingNetworks(underlays.toTypedArray())

        if (installedPackages.isEmpty()) {
            // Global capture excludes KNI so its protected upstream sockets do not recurse.
            builder.addDisallowedApplication(packageName)
        } else {
            installedPackages.forEach { builder.addAllowedApplication(it) }
        }

        tunFd = builder.establish()
            ?: throw IOException("Android refused to create the TUN interface")
        setUnderlyingNetworks(findUnderlyingNetworks().toTypedArray())

        val tunnelConfig = createTunnelConfig(relay.port)
        configFile = tunnelConfig

        val pcapFile = if (capturePcap) createPcapOutputFile() else null
        val pcapLimit = if (pcapFile != null) MAX_PCAP_BYTES else 0L
        if (!TProxyService.TProxyConfigurePcap(pcapFile?.absolutePath, pcapLimit)) {
            throw IOException("Native PCAP configuration was rejected")
        }
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().apply {
            putBoolean(KEY_PCAP_ENABLED, capturePcap)
            if (pcapFile != null) putString(KEY_PCAP_PATH, pcapFile.absolutePath)
        }.apply()

        if (!TProxyService.TProxyStartService(tunnelConfig.absolutePath, tunFd!!.fd)) {
            throw IOException("HevSocks5Tunnel refused to start")
        }

        awaitNativeEngineStart()
    }

    private fun awaitNativeEngineStart() {
        val deadline = SystemClock.elapsedRealtime() + NATIVE_START_TIMEOUT_MS
        var continuouslyRunningSince: Long? = null
        while (SystemClock.elapsedRealtime() < deadline) {
            if (Thread.currentThread().isInterrupted) {
                throw InterruptedException("VPN capture startup was interrupted")
            }
            val now = SystemClock.elapsedRealtime()
            if (TProxyService.TProxyIsRunning()) {
                if (continuouslyRunningSince == null) {
                    continuouslyRunningSince = now
                } else if (now - continuouslyRunningSince >= NATIVE_START_STABILITY_MS) {
                    return
                }
            } else {
                continuouslyRunningSince = null
            }
            SystemClock.sleep(NATIVE_START_POLL_MS)
        }
        throw IOException("HevSocks5Tunnel did not remain running during initialization; inspect files/kni-vpn-tunnel.log")
    }

    private fun createPcapOutputFile(): File {
        val directory = File(filesDir, "captures")
        if (!directory.exists() && !directory.mkdirs()) {
            throw IOException("Could not create the private PCAP directory")
        }
        return File.createTempFile("kni-", ".pcap", directory)
    }

    private fun createTunnelConfig(socksPort: Int): File {
        val logFile = File(filesDir, "kni-vpn-tunnel.log")
        val content = """
            tunnel:
              mtu: $TUN_MTU
              ipv4: '$TUN_IPV4'
              ipv6: '$TUN_IPV6'
              icmp: 'reply'

            socks5:
              port: $socksPort
              address: '127.0.0.1'
              udp: 'udp'

            mapdns:
              address: $MAPPED_DNS_IPV4
              port: 53
              network: 100.64.0.0
              netmask: 255.192.0.0
              cache-size: 4096

            misc:
              max-session-count: 512
              connect-timeout: 10000
              tcp-read-write-timeout: 120000
              udp-new-timeout: 10000
              udp-read-write-timeout: 60000
              log-file: '${logFile.absolutePath}'
              log-level: info
        """.trimIndent() + "\n"

        val destination = File(cacheDir, "kni-vpn-tunnel.yml")
        val temporary = File(cacheDir, "kni-vpn-tunnel.yml.tmp")
        temporary.writeText(content, Charsets.UTF_8)
        if (!temporary.renameTo(destination)) {
            temporary.copyTo(destination, overwrite = true)
            temporary.delete()
        }
        return destination
    }

    private fun findUnderlyingNetworks(): List<Network> {
        val manager = connectivityManager ?: return emptyList()
        val active = manager.activeNetwork
        return manager.allNetworks
            .mapNotNull { network ->
                val capabilities = manager.getNetworkCapabilities(network) ?: return@mapNotNull null
                if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return@mapNotNull null
                if (!capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return@mapNotNull null
                network to capabilities
            }
            .sortedWith(
                compareBy<Pair<Network, NetworkCapabilities>> {
                    when {
                        it.first == active -> 0
                        it.second.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) &&
                            it.second.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> 1
                        it.second.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) &&
                            it.second.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> 2
                        it.second.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) -> 3
                        it.second.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> 4
                        it.second.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> 5
                        else -> 6
                    }
                },
            )
            .map { it.first }
    }

    private fun protectAndBind(socket: Socket): Boolean {
        if (!protect(socket)) return false
        val network = findUnderlyingNetworks().firstOrNull() ?: return false
        network.bindSocket(socket)
        return true
    }

    private fun protectAndBind(socket: DatagramSocket): Boolean {
        if (!protect(socket)) return false
        val network = findUnderlyingNetworks().firstOrNull() ?: return false
        network.bindSocket(socket)
        return true
    }

    private fun registerNetworkCallback() {
        val manager = connectivityManager ?: return
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        runCatching {
            manager.registerNetworkCallback(request, networkCallback)
            networkCallbackRegistered = true
        }.onFailure { error ->
            updateState(running = false, error = "Network monitor: ${error.message}")
        }
    }

    private fun refreshUnderlyingNetworks() {
        val networks = findUnderlyingNetworks()
        if (tunFd != null) {
            runCatching { setUnderlyingNetworks(networks.toTypedArray()) }
        }
    }

    override fun onRevoke() {
        worker.execute {
            cleanupEngine()
            updateState(running = false)
            mainHandler.post {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        super.onRevoke()
    }

    override fun onDestroy() {
        worker.shutdownNow()
        runCatching { worker.awaitTermination(2, TimeUnit.SECONDS) }
        cleanupEngine()
        connectivityManager?.let { manager ->
            if (networkCallbackRegistered) {
                runCatching { manager.unregisterNetworkCallback(networkCallback) }
            }
        }
        updateState(running = false)
        super.onDestroy()
    }

    private fun cleanupEngine() = synchronized(engineLock) {
        // Stop also joins a native worker that exited early and left a joinable pthread.
        runCatching { TProxyService.TProxyStopService() }
        tunFd?.let { descriptor -> runCatching { descriptor.close() } }
        tunFd = null
        runCatching { socksServer?.close() }
        socksServer = null
        configFile?.delete()
        configFile = null
        (application as? KniApplication)?.dnsNetworkBinding?.install(null)
    }

    private fun updateState(
        running: Boolean,
        mode: String? = null,
        error: String? = null,
    ) {
        val editor = getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .putBoolean(KEY_RUNNING, running)
        if (mode != null) editor.putString(KEY_MODE, mode)
        if (error != null) editor.putString(KEY_ERROR, error) else if (running) editor.remove(KEY_ERROR)
        editor.apply()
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
        .setContentTitle("KNI VPN Capture")
        .setContentText("Optional L4 capture is active · VPN slot in use")
        .setOngoing(true)
        .setContentIntent(
            PendingIntent.getActivity(
                this,
                1,
                Intent(this, VpnCaptureActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            ),
        )
        .build()

    companion object {
        const val ACTION_STOP = "com.khayali.kni.action.STOP_VPN_CAPTURE"
        const val EXTRA_ALLOWED_PACKAGES = "allowed_packages"
        const val EXTRA_CAPTURE_PCAP = "capture_raw_pcap"
        const val PREFS = "kni_vpn_capture_state"
        const val KEY_RUNNING = "vpn_capture_running"
        const val KEY_ERROR = "vpn_capture_error"
        const val KEY_MODE = "vpn_capture_mode"
        const val KEY_PCAP_ENABLED = "pcap_enabled"
        const val KEY_PCAP_PATH = "pcap_path"

        private const val CHANNEL_ID = "kni_vpn_capture_channel"
        private const val NOTIFICATION_ID = 4102
        private const val TUN_MTU = 1500
        private const val TUN_IPV4 = "198.18.0.1"
        private const val MAPPED_DNS_IPV4 = "198.18.0.2"
        private const val TUN_IPV6 = "fc00::1"
        private const val NATIVE_START_TIMEOUT_MS = 2_500L
        private const val NATIVE_START_STABILITY_MS = 500L
        private const val NATIVE_START_POLL_MS = 50L
        private const val MAX_TRAFFIC_ROWS = 20_000
        private const val MAX_PCAP_BYTES = 128L * 1024L * 1024L
    }
}
