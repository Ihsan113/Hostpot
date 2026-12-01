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
        fun onGroupRemovalComplete(success: Boolean)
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
                            "Siap menghubungkan perangkat."
                        } else {
                            "Aktifkan Wi-Fi untuk menghubungkan perangkat."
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
            listener.onStatus("Perangkat ini tidak mendukung koneksi langsung.")
            return
        }

        lastCredentialFingerprint = null
        lastClientAddress = null
        listener.onStatus("Menyiapkan koneksi...")
        p2p.createGroup(p2pChannel, object : WifiP2pManager.ActionListener {
            override fun onSuccess() {
                listener.onStatus("Menghubungkan perangkat...")
                refreshConnection()
            }

            override fun onFailure(reason: Int) {
                listener.onStatus("Tidak dapat memulai berbagi internet. Coba lagi.")
            }
        })
    }

    fun joinGroup(ssid: String, passphrase: String) {
        val p2p = manager
        val p2pChannel = channel
        if (p2p == null || p2pChannel == null) {
            listener.onStatus("Perangkat ini tidak mendukung koneksi langsung.")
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
                    listener.onStatus("Permintaan terkirim. Menunggu perangkat Host...")
                }

                override fun onFailure(reason: Int) {
                    listener.onStatus("Tidak dapat terhubung ke Host. Periksa kode lalu coba lagi.")
                }
            })
        } catch (error: IllegalArgumentException) {
            listener.onStatus("Kode koneksi tidak valid. Pindai ulang.")
        }
    }

    fun removeGroup() {
        val p2p = manager
        val p2pChannel = channel
        if (p2p == null || p2pChannel == null) {
            listener.onStatus("Koneksi perangkat tidak tersedia.")
            listener.onGroupRemovalComplete(false)
            return
        }

        p2p.removeGroup(p2pChannel, object : WifiP2pManager.ActionListener {
            override fun onSuccess() {
                lastCredentialFingerprint = null
                lastClientAddress = null
                listener.onStatus("Koneksi perangkat dihentikan.")
                listener.onGroupRemovalComplete(true)
            }

            override fun onFailure(reason: Int) {
                listener.onStatus("Sistem belum dapat memutus koneksi.")
                listener.onGroupRemovalComplete(false)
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
                listener.onStatus("Alamat perangkat belum tersedia. Coba lagi.")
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
                listener.onStatus("Perangkat belum siap. Coba lagi.")
                return@requestGroupInfo
            }

            val ssid = group.networkName.orEmpty()
            val passphrase = group.passphrase.orEmpty()
            if (ssid.isBlank() || passphrase.length < 8) {
                listener.onStatus("Kode belum tersedia. Mulai ulang Host.")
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
            listener.onStatus("Koneksi perangkat terputus. Buka ulang aplikasi.")
        } else {
            listener.onStatus("Koneksi perangkat pulih. Coba lagi.")
        }
    }

    fun release() {
        unregisterReceiver()
    }

    private fun reasonText(reason: Int): String = when (reason) {
        WifiP2pManager.ERROR -> "terjadi kesalahan"
        WifiP2pManager.P2P_UNSUPPORTED -> "fitur koneksi tidak didukung"
        WifiP2pManager.BUSY -> "perangkat sedang sibuk"
        WifiP2pManager.NO_SERVICE_REQUESTS -> "layanan tidak tersedia"
        else -> "kode " + reason
    }
}
