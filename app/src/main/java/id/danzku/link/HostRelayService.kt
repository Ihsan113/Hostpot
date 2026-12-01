package id.danzku.link

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import hev.socks5.Socks5Service
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class HostRelayService : Service() {

    private val nativeWorker = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val stopRequested = AtomicBoolean(false)
    private val nativeStopped = AtomicBoolean(true)

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundCompat()

        if (intent == null || intent.action == ACTION_STOP) {
            stopRequested.set(true)
            nativeWorker.execute {
                stopRelayNative()
                report(false, "Berbagi internet dihentikan.", stopped = true)
                mainHandler.post {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelfResult(startId)
                }
            }
            return START_NOT_STICKY
        }

        stopRequested.set(false)
        val hostAddress = intent.getStringExtra(EXTRA_HOST_ADDRESS).orEmpty()
        val username = intent.getStringExtra(EXTRA_USERNAME).orEmpty()
        val password = intent.getStringExtra(EXTRA_PASSWORD).orEmpty()
        val port = intent.getIntExtra(EXTRA_PORT, DEFAULT_PORT)

        if (!isValidHostAddress(hostAddress) ||
            !username.matches(Regex("[A-Za-z0-9]{8,32}")) ||
            !password.matches(Regex("[A-Za-z0-9]{16,48}")) ||
            port !in 1024..65535
        ) {
            report(false, "Data koneksi tidak valid. Mulai ulang Host.")
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelfResult(startId)
            return START_NOT_STICKY
        }

        nativeWorker.execute {
            try {
                if (Socks5Service.Socks5IsRunning()) {
                    Socks5Service.Socks5StopService()
                }
                nativeStopped.set(true)
                if (stopRequested.get()) return@execute

                val config = buildString {
                    appendLine("main:")
                    appendLine("  workers: 2")
                    appendLine("  port: $port")
                    appendLine("  listen-address: '$hostAddress'")
                    appendLine("  listen-ipv6-only: false")
                    appendLine("  domain-address-type: unspec")
                    appendLine("auth:")
                    appendLine("  username: '$username'")
                    appendLine("  password: '$password'")
                    appendLine("misc:")
                    appendLine("  connect-timeout: 10000")
                    appendLine("  tcp-read-write-timeout: 300000")
                    appendLine("  udp-read-write-timeout: 60000")
                    appendLine("  log-level: error")
                }

                val configFile = File(filesDir, "danzku-socks5-server.yml")
                configFile.writeText(config, Charsets.UTF_8)

                if (stopRequested.get()) return@execute
                nativeStopped.set(false)
                if (!Socks5Service.Socks5StartService(configFile.absolutePath)) {
                    stopRelayNative()
                    report(false, "Berbagi internet tidak dapat dimulai. Coba lagi.")
                    mainHandler.post {
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        stopSelfResult(startId)
                    }
                    return@execute
                }

                val ready = awaitServer(hostAddress, port)
                if (stopRequested.get()) {
                    stopRelayNative()
                    return@execute
                }

                if (ready) {
                    report(true, "Berbagi internet siap.")
                } else {
                    stopRelayNative()
                    report(false, "Berbagi internet tidak merespons. Coba mulai ulang.")
                    mainHandler.post {
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        stopSelfResult(startId)
                    }
                }
            } catch (_: Throwable) {
                stopRelayNative()
                report(false, "Berbagi internet tidak dapat dimulai. Coba lagi.")
                mainHandler.post {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelfResult(startId)
                }
            }
        }

        return START_NOT_STICKY
    }

    private fun awaitServer(host: String, port: Int): Boolean {
        repeat(40) {
            if (stopRequested.get() || !Socks5Service.Socks5IsRunning()) return false
            try {
                Socket().use { socket ->
                    socket.connect(InetSocketAddress(host, port), 500)
                }
                return true
            } catch (_: Exception) {
                if (stopRequested.get()) return false
                Thread.sleep(250)
            }
        }
        return false
    }

    private fun isValidHostAddress(value: String): Boolean {
        if (!value.matches(Regex("[0-9]{1,3}(\\.[0-9]{1,3}){3}"))) return false
        val octets = value.split(".").map { it.toIntOrNull() ?: return false }
        return octets.all { it in 0..255 } &&
            (octets[0] == 10 ||
                (octets[0] == 172 && octets[1] in 16..31) ||
                (octets[0] == 192 && octets[1] == 168))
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

    private fun stopRelayNative() {
        try {
            if (Socks5Service.Socks5IsRunning()) {
                Socks5Service.Socks5StopService()
            }
        } catch (_: Throwable) {
            // Native shutdown is best-effort; never block the UI thread.
        } finally {
            nativeStopped.set(true)
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Danzku Link Host",
                NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun startForegroundCompat() {
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("Danzku Link · Host")
            .setContentText("Membagikan koneksi internet")
            .setSmallIcon(android.R.drawable.stat_sys_upload_done)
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

    override fun onDestroy() {
        stopRequested.set(true)
        if (!nativeStopped.get()) {
            try {
                nativeWorker.execute { stopRelayNative() }
            } catch (_: Exception) {
                // The process is already shutting down.
            }
        }
        nativeWorker.shutdown()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_STATUS = "id.danzku.link.HOST_RELAY_STATUS"
        const val ACTION_STOP = "id.danzku.link.STOP_HOST_RELAY"
        const val EXTRA_HOST_ADDRESS = "host_address"
        const val EXTRA_USERNAME = "proxy_username"
        const val EXTRA_PASSWORD = "proxy_password"
        const val EXTRA_PORT = "proxy_port"
        const val EXTRA_READY = "ready"
        const val EXTRA_MESSAGE = "message"
        const val EXTRA_STOPPED = "stopped"
        const val DEFAULT_PORT = 10808

        private const val CHANNEL_ID = "danzku_host_relay"
        private const val NOTIFICATION_ID = 2101
    }
}
