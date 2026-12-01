package id.danzku.link

import android.Manifest
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import java.security.SecureRandom

class MainActivity : Activity(), WifiDirectController.Listener {

    private val backgroundColor = Color.rgb(10, 16, 25)
    private val panelColor = Color.rgb(20, 30, 43)
    private val accentColor = Color.rgb(101, 224, 177)
    private val primaryText = Color.rgb(241, 246, 250)
    private val secondaryText = Color.rgb(157, 172, 188)

    private lateinit var wifiDirect: WifiDirectController
    private var statusMessage = "Pilih peran untuk memulai koneksi."
    private var qrBitmap: Bitmap? = null
    private var pendingHostSession: HostSession? = null
    private var activeHostSession: HostSession? = null
    private var pendingPairing: WifiPairing? = null
    private var pendingPermissionAction: (() -> Unit)? = null
    private var waitingForVpnConsent = false
    private var clientStartRequested = false
    private var serviceReceiverRegistered = false

    private val serviceReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                HostRelayService.ACTION_STATUS -> {
                    val ready = intent.getBooleanExtra(HostRelayService.EXTRA_READY, false)
                    val message = intent.getStringExtra(HostRelayService.EXTRA_MESSAGE)
                        ?: "Status relay Host berubah."
                    if (ready) {
                        val session = pendingHostSession
                        if (session != null) {
                            activeHostSession = session
                            pendingHostSession = null
                            refreshHostQr()
                            statusMessage = "Relay Host aktif. Minta HP penerima scan QR."
                        } else {
                            statusMessage = message
                        }
                    } else {
                        pendingHostSession = null
                        activeHostSession = null
                        qrBitmap = null
                        statusMessage = message
                    }
                    render()
                }

                ClientVpnService.ACTION_STATUS -> {
                    statusMessage = intent.getStringExtra(ClientVpnService.EXTRA_MESSAGE)
                        ?: "Status tunnel Client berubah."
                    clientStartRequested = intent.getBooleanExtra(
                        ClientVpnService.EXTRA_READY,
                        false
                    )
                    render()
                }
            }
        }
    }

    private data class HostSession(
        val ssid: String,
        val p2pPassphrase: String,
        val hostAddress: String,
        val proxyPort: Int,
        val proxyUsername: String,
        val proxyPassword: String
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = backgroundColor
        window.navigationBarColor = backgroundColor
        wifiDirect = WifiDirectController(this, this)
        render()
    }

    override fun onStart() {
        super.onStart()
        registerServiceReceiver()
    }

    override fun onStop() {
        unregisterServiceReceiver()
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        wifiDirect.registerReceiver()
    }

    override fun onPause() {
        wifiDirect.unregisterReceiver()
        super.onPause()
    }

    override fun onDestroy() {
        wifiDirect.release()
        super.onDestroy()
    }

    private fun registerServiceReceiver() {
        if (serviceReceiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(HostRelayService.ACTION_STATUS)
            addAction(ClientVpnService.ACTION_STATUS)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(serviceReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(serviceReceiver, filter)
        }
        serviceReceiverRegistered = true
    }

    private fun unregisterServiceReceiver() {
        if (!serviceReceiverRegistered) return
        try {
            unregisterReceiver(serviceReceiver)
        } catch (_: IllegalArgumentException) {
        }
        serviceReceiverRegistered = false
    }

    private fun render() {
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(28), dp(22), dp(24))
            setBackgroundColor(backgroundColor)
        }

        page.addView(text("DANZKU  /  LINK", 12f, accentColor, true), bottomMargin(16))
        page.addView(text("Internet,\nlebih mudah dibagikan.", 29f, primaryText, true), bottomMargin(10))
        page.addView(text(
            "Satu APK untuk dua HP. Hubungkan lewat Wi-Fi Direct, lalu teruskan trafik melalui tunnel.",
            14f,
            secondaryText
        ), bottomMargin(22))

        val statusCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(15), dp(16), dp(15))
            background = rounded(panelColor, 18)
        }
        statusCard.addView(text("STATUS KONEKSI", 10f, accentColor, true))
        statusCard.addView(text(statusMessage, 14f, primaryText), topMargin(7))
        page.addView(statusCard, bottomMargin(18))

        qrBitmap?.let { bitmap ->
            val qrCard = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(16), dp(16), dp(16), dp(16))
                background = rounded(Color.WHITE, 18)
            }
            val qrImage = ImageView(this).apply {
                setImageBitmap(bitmap)
                scaleType = ImageView.ScaleType.FIT_CENTER
                contentDescription = "QR pairing Danzku Link"
            }
            qrCard.addView(qrImage, LinearLayout.LayoutParams(dp(232), dp(232)))
            val caption = TextView(this).apply {
                text = "SCAN DARI HP PENERIMA • BERLAKU 5 MENIT"
                textSize = 10f
                setTextColor(Color.rgb(25, 42, 48))
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
            }
            qrCard.addView(caption, topMargin(8))
            page.addView(qrCard, bottomMargin(14))
        }

        page.addView(actionCard(
            "MODE HOST",
            "Bagikan Internet",
            "Buat grup Wi-Fi Direct dan mulai relay internet.",
            "MULAI HOST  →"
        ) {
            withWifiPermission { wifiDirect.createGroup() }
        }, bottomMargin(12))

        page.addView(actionCard(
            "MODE CLIENT",
            "Terima Internet",
            "Scan QR Host, gabung ke jaringan, lalu aktifkan VPN.",
            "SCAN QR  →"
        ) {
            withWifiPermission { scanPairingQr() }
        }, bottomMargin(12))

        if (activeHostSession != null) {
            page.addView(actionCard(
                "PAIRING",
                "Perbarui QR",
                "Buat kode pairing baru dengan masa berlaku lima menit.",
                "BUAT QR BARU"
            ) {
                refreshHostQr()
                statusMessage = "QR pairing baru siap dipindai."
                render()
            }, bottomMargin(12))
        }

        page.addView(actionCard(
            "KONEKSI",
            "Putuskan koneksi",
            "Matikan relay Host/VPN Client dan hapus grup Wi-Fi Direct.",
            "DISCONNECT"
        ) {
            disconnectAll()
        }, bottomMargin(18))

        val footnote = text(
            "ANDROID 12+  •  TANPA ROOT  •  TANPA IKLAN\nWI-FI DIRECT + SOCKS5 + VPN TUNNEL",
            9f,
            secondaryText,
            true
        )
        footnote.gravity = Gravity.CENTER
        page.addView(footnote)

        val scroll = ScrollView(this).apply {
            setBackgroundColor(backgroundColor)
            addView(page)
        }
        setContentView(scroll)
    }

    private fun actionCard(
        eyebrow: String,
        title: String,
        description: String,
        actionLabel: String,
        action: () -> Unit
    ): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(17), dp(16), dp(17), dp(16))
            background = rounded(panelColor, 18, Color.rgb(39, 55, 70))
            isClickable = true
            isFocusable = true
            setOnClickListener { action() }
        }
        card.addView(text(eyebrow, 10f, accentColor, true))
        card.addView(text(title, 19f, primaryText, true), topMargin(7))
        card.addView(text(description, 12f, secondaryText), topMargin(4))
        card.addView(text(actionLabel, 10f, accentColor, true), topMargin(15))
        return card
    }

    private fun withWifiPermission(action: () -> Unit) {
        val permission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.NEARBY_WIFI_DEVICES
        } else {
            Manifest.permission.ACCESS_FINE_LOCATION
        }

        if (checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED) {
            action()
        } else {
            pendingPermissionAction = action
            requestPermissions(arrayOf(permission), REQUEST_WIFI_PERMISSION)
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQUEST_WIFI_PERMISSION) return

        val granted = grantResults.isNotEmpty() &&
            grantResults[0] == PackageManager.PERMISSION_GRANTED
        val action = pendingPermissionAction
        pendingPermissionAction = null

        if (granted) {
            action?.invoke()
        } else {
            statusMessage = "Izin perangkat sekitar diperlukan untuk Wi-Fi Direct."
            render()
        }
    }

    private fun scanPairingQr() {
        val options = GmsBarcodeScannerOptions.Builder()
            .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
            .build()

        try {
            GmsBarcodeScanning.getClient(this, options)
                .startScan()
                .addOnSuccessListener { barcode ->
                    val pairing = try {
                        PairingPayload.decode(barcode.rawValue.orEmpty())
                    } catch (error: IllegalArgumentException) {
                        statusMessage = error.message ?: "QR pairing tidak valid."
                        render()
                        return@addOnSuccessListener
                    }
                    pendingPairing = pairing
                    clientStartRequested = false
                    statusMessage = "QR valid. Menghubungkan ke grup Wi-Fi Direct..."
                    render()
                    wifiDirect.joinGroup(pairing.ssid, pairing.p2pPassphrase)
                }
                .addOnCanceledListener {
                    statusMessage = "Pemindaian QR dibatalkan."
                    render()
                }
                .addOnFailureListener { error ->
                    statusMessage = "Pemindai QR gagal: " +
                        (error.localizedMessage ?: "Google Play services tidak tersedia.")
                    render()
                }
        } catch (_: Exception) {
            statusMessage = "Google Code Scanner tidak tersedia di perangkat ini."
            render()
        }
    }

    override fun onStatus(message: String) {
        statusMessage = message
        render()
    }

    override fun onHostCredentials(ssid: String, passphrase: String, hostAddress: String) {
        val username = randomToken(12)
        val password = randomToken(28)
        val session = HostSession(
            ssid = ssid,
            p2pPassphrase = passphrase,
            hostAddress = hostAddress,
            proxyPort = HostRelayService.DEFAULT_PORT,
            proxyUsername = username,
            proxyPassword = password
        )
        pendingHostSession = session
        activeHostSession = null
        qrBitmap = null
        statusMessage = "Grup Wi-Fi Direct siap. Menyalakan relay internet Host..."
        render()

        val relayIntent = Intent(this, HostRelayService::class.java)
            .putExtra(HostRelayService.EXTRA_HOST_ADDRESS, hostAddress)
            .putExtra(HostRelayService.EXTRA_USERNAME, username)
            .putExtra(HostRelayService.EXTRA_PASSWORD, password)
            .putExtra(HostRelayService.EXTRA_PORT, session.proxyPort)
        startServiceCompat(relayIntent)
    }

    override fun onClientConnected(hostAddress: String) {
        if (clientStartRequested || waitingForVpnConsent) return
        val pairing = pendingPairing
        if (pairing == null) {
            statusMessage = "Wi-Fi Direct tersambung, tetapi data pairing tidak tersedia. Scan QR ulang."
            render()
            return
        }
        if (hostAddress != pairing.hostAddress) {
            statusMessage = "Alamat Host tidak cocok dengan QR. Koneksi ditolak."
            pendingPairing = null
            wifiDirect.removeGroup()
            render()
            return
        }

        val prepareIntent = VpnService.prepare(this)
        if (prepareIntent != null) {
            waitingForVpnConsent = true
            statusMessage = "Wi-Fi Direct tersambung. Izinkan VPN untuk meneruskan internet."
            render()
            startActivityForResult(prepareIntent, REQUEST_VPN_PERMISSION)
        } else {
            startClientTunnel()
        }
    }

    @Deprecated("Required for the system VPN consent result on the base Activity.")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_VPN_PERMISSION) return
        waitingForVpnConsent = false
        if (resultCode == RESULT_OK) {
            startClientTunnel()
        } else {
            clientStartRequested = false
            statusMessage = "Izin VPN tidak diberikan. Internet belum diteruskan."
            render()
        }
    }

    private fun startClientTunnel() {
        val pairing = pendingPairing ?: return
        if (clientStartRequested) return
        clientStartRequested = true
        statusMessage = "Menyalakan VPN tunnel menuju Host..."
        render()

        val vpnIntent = Intent(this, ClientVpnService::class.java)
            .putExtra(ClientVpnService.EXTRA_HOST_ADDRESS, pairing.hostAddress)
            .putExtra(ClientVpnService.EXTRA_PORT, pairing.proxyPort)
            .putExtra(ClientVpnService.EXTRA_USERNAME, pairing.proxyUsername)
            .putExtra(ClientVpnService.EXTRA_PASSWORD, pairing.proxyPassword)
        pendingPairing = null
        startServiceCompat(vpnIntent)
    }

    private fun refreshHostQr() {
        val session = activeHostSession ?: return
        try {
            val payload = PairingPayload.encode(
                session.ssid,
                session.p2pPassphrase,
                session.hostAddress,
                session.proxyPort,
                session.proxyUsername,
                session.proxyPassword
            )
            qrBitmap = createQrBitmap(payload)
        } catch (error: Exception) {
            qrBitmap = null
            statusMessage = "QR gagal dibuat: " + (error.localizedMessage ?: "kesalahan")
        }
    }

    private fun disconnectAll() {
        stopService(Intent(this, HostRelayService::class.java))
        stopService(Intent(this, ClientVpnService::class.java))
        pendingHostSession = null
        activeHostSession = null
        pendingPairing = null
        qrBitmap = null
        clientStartRequested = false
        waitingForVpnConsent = false
        wifiDirect.removeGroup()
        statusMessage = "Memutuskan relay dan Wi-Fi Direct..."
        render()
    }

    private fun startServiceCompat(intent: Intent) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }
    }

    private fun randomToken(length: Int): String {
        val alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789"
        val random = SecureRandom()
        return buildString(length) {
            repeat(length) { append(alphabet[random.nextInt(alphabet.length)]) }
        }
    }

    private fun createQrBitmap(value: String): Bitmap {
        val hints = mapOf(
            EncodeHintType.MARGIN to 2,
            EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M
        )
        val matrix = QRCodeWriter().encode(value, BarcodeFormat.QR_CODE, 720, 720, hints)
        val pixels = IntArray(matrix.width * matrix.height)
        for (y in 0 until matrix.height) {
            for (x in 0 until matrix.width) {
                pixels[y * matrix.width + x] = if (matrix[x, y]) Color.BLACK else Color.WHITE
            }
        }
        return Bitmap.createBitmap(pixels, matrix.width, matrix.height, Bitmap.Config.ARGB_8888)
    }

    private fun text(
        value: String,
        size: Float,
        color: Int,
        bold: Boolean = false
    ) = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(color)
        if (bold) setTypeface(typeface, Typeface.BOLD)
        includeFontPadding = true
    }

    private fun rounded(
        color: Int,
        radiusDp: Int,
        strokeColor: Int? = null
    ) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radiusDp).toFloat()
        if (strokeColor != null) setStroke(dp(1), strokeColor)
    }

    private fun bottomMargin(value: Int) =
        LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(value) }

    private fun topMargin(value: Int) =
        LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(value) }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    companion object {
        private const val REQUEST_WIFI_PERMISSION = 4101
        private const val REQUEST_VPN_PERMISSION = 4102
    }
}
