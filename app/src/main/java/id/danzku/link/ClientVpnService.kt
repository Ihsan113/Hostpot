package id.danzku.link

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.VpnService
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.ParcelFileDescriptor
import hev.htproxy.TProxyService
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class ClientVpnService : VpnService() {

    private val nativeWorker = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val stopRequested = AtomicBoolean(false)
    private val nativeStopped = AtomicBoolean(true)
    private var tunnelFd: ParcelFileDescriptor? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundCompat()

        if (intent == null || intent.action == ACTION_STOP) {
            requestStop(startId)
            return START_NOT_STICKY
        }

        stopRequested.set(false)
        val hostAddress = intent.getStringExtra(EXTRA_HOST_ADDRESS).orEmpty()
        val port = intent.getIntExtra(EXTRA_PORT, -1)
        val username = intent.getStringExtra(EXTRA_USERNAME).orEmpty()
        val password = intent.getStringExtra(EXTRA_PASSWORD).orEmpty()

        if (!hostAddress.matches(Regex("[0-9]{1,3}(\\.[0-9]{1,3}){3}")) ||
            port !in 1024..65535 ||
            !username.matches(Regex("[A-Za-z0-9]{8,32}")) ||
            !password.matches(Regex("[A-Za-z0-9]{16,48}"))
        ) {
            report(false, "Data koneksi tidak valid. Pindai kode Host sekali lagi.")
            finishStart(startId)
            return START_NOT_STICKY
        }

        try {
            closeTunnelFd()

            val builder = Builder()
                .setSession("Danzku Link")
                .setMtu(1400)
                .addAddress("198.18.0.1", 32)
                .addRoute("0.0.0.0", 0)
                .addDnsServer("198.18.0.2")
                .addAddress("fc00::1", 128)
                .addRoute("::", 0)

            // Exclude this app so the SOCKS connection can reach the Host without a VPN loop.
            builder.addDisallowedApplication(packageName)

            val pfd = builder.establish()
            if (pfd == null) {
                report(false, "Android tidak dapat mengaktifkan koneksi ini.")
                finishStart(startId)
                return START_NOT_STICKY
            }
            tunnelFd = pfd

            val config = buildString {
                appendLine("tunnel:")
                appendLine("  mtu: 1400")
                appendLine("  ipv4: 198.18.0.1")
                appendLine("  ipv6: 'fc00::1'")
                appendLine("  icmp: 'off'")
                appendLine("socks5:")
                appendLine("  port: $port")
                appendLine("  address: '$hostAddress'")
                appendLine("  udp: 'tcp'")
                appendLine("  username: '$username'")
                appendLine("  password: '$password'")
                appendLine("mapdns:")
                appendLine("  address: 198.18.0.2")
                appendLine("  port: 53")
                appendLine("  network: 240.0.0.0")
                appendLine("  netmask: 240.0.0.0")
                appendLine("  cache-size: 10000")
                appendLine("misc:")
                appendLine("  task-stack-size: 49152")
                appendLine("  tcp-buffer-size: 16384")
                appendLine("  connect-timeout: 10000")
                appendLine("  log-level: error")
            }

            val configFile = File(filesDir, "danzku-socks5-tunnel.yml")
            configFile.writeText(config, Charsets.UTF_8)

            nativeWorker.execute {
                try {
                    if (stopRequested.get()) return@execute
                    if (TProxyService.TProxyIsRunning()) {
                        TProxyService.TProxyStopService()
                    }
                    nativeStopped.set(true)
                    if (stopRequested.get()) return@execute

                    nativeStopped.set(false)
                    val started = TProxyService.TProxyStartService(configFile.absolutePath, pfd.fd)
                    if (!started) {
                        stopTunnelNative()
                        mainHandler.post {
                            closeTunnelFd()
                            report(false, "Koneksi internet tidak dapat diaktifkan. Coba lagi.")
                            finishStart(startId)
                        }
                        return@execute
                    }

                    if (stopRequested.get()) {
                        stopTunnelNative()
                        return@execute
                    }

                    mainHandler.post {
                        if (!stopRequested.get()) {
                            report(true, "Internet siap digunakan.")
                        }
                    }
                } catch (_: Throwable) {
                    stopTunnelNative()
                    mainHandler.post {
                        closeTunnelFd()
                        report(false, "Koneksi internet tidak dapat diaktifkan. Coba lagi.")
                        finishStart(startId)
                    }
                }
            }
        } catch (_: Throwable) {
            closeTunnelFd()
            report(false, "Koneksi internet tidak dapat disiapkan. Coba lagi.")
            finishStart(startId)
        }

        return START_NOT_STICKY
    }

    private fun requestStop(startId: Int?) {
        stopRequested.set(true)

        // Close the TUN descriptor immediately so Android drops the VPN route
        // before native worker shutdown completes.
        closeTunnelFd()

        nativeWorker.execute {
            stopTunnelNative()
            mainHandler.post {
                closeTunnelFd()
                report(false, "Koneksi internet dihentikan.", stopped = true)
                stopForeground(STOP_FOREGROUND_REMOVE)
                if (startId != null) {
                    stopSelfResult(startId)
                } else {
                    stopSelf()
                }
            }
        }
    }

    private fun finishStart(startId: Int) {
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelfResult(startId)
    }

    private fun report(ready: Boolean, message: String, stopped: Boolean = false) {
        sendBroadcast(
            Intent(ACTION_STATUS)
                .setPackage(packageName)
                .putExtra(EXTRA_READY, ready)
                .putExtra(EXTRA_MESSAGE, message)
                .putExtra(EXTRA_STOPPED, stopped)
        )
    }

    private fun stopTunnelNative() {
        try {
            if (TProxyService.TProxyIsRunning()) {
                TProxyService.TProxyStopService()
            }
        } catch (_: Throwable) {
            // Native shutdown is best-effort; never block the UI thread.
        } finally {
            nativeStopped.set(true)
        }
    }

    private fun closeTunnelFd() {
        try {
            tunnelFd?.close()
        } catch (_: Exception) {
        }
        tunnelFd = null
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Danzku Link Client",
                NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun startForegroundCompat() {
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("Danzku Link · Client")
            .setContentText("Menerima koneksi internet")
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    override fun onRevoke() {
        requestStop(null)
        super.onRevoke()
    }

    override fun onDestroy() {
        stopRequested.set(true)
        if (!nativeStopped.get()) {
            try {
                nativeWorker.execute {
                    stopTunnelNative()
                    closeTunnelFd()
                }
            } catch (_: Exception) {
                // The process is already shutting down.
            }
        } else {
            closeTunnelFd()
        }
        nativeWorker.shutdown()
        super.onDestroy()
    }

    companion object {
        const val ACTION_STATUS = "id.danzku.link.CLIENT_TUNNEL_STATUS"
        const val ACTION_STOP = "id.danzku.link.STOP_CLIENT_TUNNEL"
        const val EXTRA_HOST_ADDRESS = "host_address"
        const val EXTRA_USERNAME = "proxy_username"
        const val EXTRA_PASSWORD = "proxy_password"
        const val EXTRA_PORT = "proxy_port"
        const val EXTRA_READY = "ready"
        const val EXTRA_MESSAGE = "message"
        const val EXTRA_STOPPED = "stopped"

        private const val CHANNEL_ID = "danzku_client_tunnel"
        private const val NOTIFICATION_ID = 2102
    }
}
