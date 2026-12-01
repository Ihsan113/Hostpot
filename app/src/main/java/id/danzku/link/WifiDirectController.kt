package id.danzku.link

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pGroup
import android.net.wifi.p2p.WifiP2pInfo
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import android.os.Looper

class WifiDirectController(
    private val context: Context,
    private val listener: Listener
) : WifiP2pManager.ChannelListener {

    interface Listener {
        fun onStatus(message: String)
        fun onHostCredentials(ssid: String, passphrase: String, hostAddress: String)
        fun onClientConnected(hostAddress: String)
    }

    private val manager =
        context.getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager

    private var channel: WifiP2pManager.Channel? =
        manager?.initialize(context, Looper.getMainLooper(), this)

    private var receiverRegistered = false
    private var lastCredentialFingerprint: String? = null
    private var lastClientAddress: String? = null

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION -> {
                    val state = intent.getIntExtra(WifiP2pManager.EXTRA_WIFI_STATE, -1)
                    listener.onStatus(
                        if (state == WifiP2pManager.WIFI_P2P_STATE_ENABLED) {
                            "Wi-Fi Direct aktif. Pilih Host atau Client."
                        } else {
                            "Wi-Fi Direct sedang nonaktif. Aktifkan Wi-Fi perangkat."
                        }
                    )
                }

                WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION -> refreshConnection()
            }
        }
    }

    fun registerReceiver() {
        if (receiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            context.registerReceiver(receiver, filter)
        }
        receiverRegistered = true
    }

    fun unregisterReceiver() {
        if (!receiverRegistered) return
        try {
            context.unregisterReceiver(receiver)
        } catch (_: IllegalArgumentException) {
            // Already unregistered by the Android lifecycle.
        }
        receiverRegistered = false
    }

    fun createGroup() {
        val p2p = manager
        val p2pChannel = channel
        if (p2p == null || p2pChannel == null) {
            listener.onStatus("Wi-Fi Direct tidak didukung oleh perangkat ini.")
            return
        }

        lastCredentialFingerprint = null
        lastClientAddress = null
        listener.onStatus("Meminta sistem membuat grup Wi-Fi Direct...")
        p2p.createGroup(p2pChannel, object : WifiP2pManager.ActionListener {
            override fun onSuccess() {
                listener.onStatus("Permintaan Host diterima. Menyiapkan grup Wi-Fi Direct...")
                refreshConnection()
            }

            override fun onFailure(reason: Int) {
                listener.onStatus("Gagal membuat grup Wi-Fi Direct: " + reasonText(reason))
            }
        })
    }

    fun joinGroup(ssid: String, passphrase: String) {
        val p2p = manager
        val p2pChannel = channel
        if (p2p == null || p2pChannel == null) {
            listener.onStatus("Wi-Fi Direct tidak didukung oleh perangkat ini.")
            return
        }

        try {
            val config = WifiP2pConfig.Builder()
                .setNetworkName(ssid)
                .setPassphrase(passphrase)
                .build()

            lastClientAddress = null
            p2p.connect(p2pChannel, config, object : WifiP2pManager.ActionListener {
                override fun onSuccess() {
                    listener.onStatus("Permintaan koneksi dikirim. Menunggu Host...")
                }

                override fun onFailure(reason: Int) {
                    listener.onStatus("Gagal bergabung ke grup: " + reasonText(reason))
                }
            })
        } catch (error: IllegalArgumentException) {
            listener.onStatus(error.message ?: "Kredensial Wi-Fi Direct tidak valid.")
        }
    }

    fun removeGroup() {
        val p2p = manager
        val p2pChannel = channel
        if (p2p == null || p2pChannel == null) {
            listener.onStatus("Pengelola Wi-Fi Direct tidak tersedia.")
            return
        }

        p2p.removeGroup(p2pChannel, object : WifiP2pManager.ActionListener {
            override fun onSuccess() {
                lastCredentialFingerprint = null
                lastClientAddress = null
                listener.onStatus("Grup Wi-Fi Direct diputus.")
            }

            override fun onFailure(reason: Int) {
                listener.onStatus("Tidak dapat memutus grup: " + reasonText(reason))
            }
        })
    }

    private fun refreshConnection() {
        val p2p = manager ?: return
        val p2pChannel = channel ?: return

        p2p.requestConnectionInfo(p2pChannel) { info: WifiP2pInfo? ->
            if (info == null || !info.groupFormed) return@requestConnectionInfo
            val ownerAddress = info.groupOwnerAddress?.hostAddress
            if (ownerAddress.isNullOrBlank()) {
                listener.onStatus("Grup terbentuk, tetapi alamat Host belum tersedia.")
                return@requestConnectionInfo
            }

            if (info.isGroupOwner) {
                requestHostCredentials(p2p, p2pChannel, ownerAddress)
            } else if (lastClientAddress != ownerAddress) {
                lastClientAddress = ownerAddress
                listener.onClientConnected(ownerAddress)
            }
        }
    }

    private fun requestHostCredentials(
        p2p: WifiP2pManager,
        p2pChannel: WifiP2pManager.Channel,
        hostAddress: String
    ) {
        p2p.requestGroupInfo(p2pChannel) { group: WifiP2pGroup? ->
            if (group == null) {
                listener.onStatus("Grup terbentuk, tetapi detail Wi-Fi Direct belum tersedia.")
                return@requestGroupInfo
            }

            val ssid = group.networkName.orEmpty()
            val passphrase = group.passphrase.orEmpty()
            if (ssid.isBlank() || passphrase.length < 8) {
                listener.onStatus("Sistem belum memberikan kredensial grup. Coba ulangi Host.")
                return@requestGroupInfo
            }

            val fingerprint = ssid + "|" + passphrase + "|" + hostAddress
            if (fingerprint != lastCredentialFingerprint) {
                lastCredentialFingerprint = fingerprint
                listener.onHostCredentials(ssid, passphrase, hostAddress)
            }
        }
    }

    override fun onChannelDisconnected() {
        channel = manager?.initialize(context, Looper.getMainLooper(), this)
        if (channel == null) {
            listener.onStatus("Kanal Wi-Fi Direct terputus. Mulai ulang aplikasi.")
        } else {
            listener.onStatus("Kanal Wi-Fi Direct dipulihkan. Coba ulangi koneksi.")
        }
    }

    fun release() {
        unregisterReceiver()
    }

    private fun reasonText(reason: Int): String = when (reason) {
        WifiP2pManager.ERROR -> "kesalahan internal"
        WifiP2pManager.P2P_UNSUPPORTED -> "Wi-Fi Direct tidak didukung"
        WifiP2pManager.BUSY -> "Wi-Fi Direct sedang sibuk"
        WifiP2pManager.NO_SERVICE_REQUESTS -> "tidak ada permintaan layanan"
        else -> "kode " + reason
    }
}
