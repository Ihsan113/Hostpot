package id.danzku.link

import android.Manifest
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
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
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

class MainActivity : Activity(), WifiDirectController.Listener {

    private val backgroundColor = Color.rgb(13, 18, 18)
    private val panelColor = Color.rgb(24, 31, 29)
    private val raisedPanelColor = Color.rgb(31, 39, 36)
    private val accentColor = Color.rgb(150, 244, 125)
    private val softGreen = Color.rgb(173, 251, 172)
    private val primaryText = Color.rgb(241, 246, 243)
    private val secondaryText = Color.rgb(157, 172, 164)
    private val borderColor = Color.rgb(55, 67, 61)

    private val mainHandler = Handler(Looper.getMainLooper())
    private var hostQrCountdown: TextView? = null
    private var hostQrExpiryAtMillis = 0L
    private var countdownRunnable: Runnable? = null

    private lateinit var wifiDirect: WifiDirectController
    private var statusMessage = "Wi-Fi Direct siap. Pilih Host atau Client."
    private var qrBitmap: Bitmap? = null
    private var pendingHostSession: HostSession? = null
    private var activeHostSession: HostSession? = null
    private var pendingPairing: WifiPairing? = null
    private var pendingPermissionAction: (() -> Unit)? = null

    private var hostStarting = false
    private var waitingForVpnConsent = false
    private var clientFlowActive = false
    private var clientStartRequested = false
    private var clientTunnelReady = false
    private var clientWifiConnected = false
    private var clientVpnPermissionGranted = false
    private var clientQrVerified = false
    private var clientErrorMessage: String? = null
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
                            hostStarting = false
                            refreshHostQr()
                            statusMessage = "Relay Host aktif. Arahkan kamera Client ke QR ini."
                        } else {
                            statusMessage = message
                        }
                    } else {
                        pendingHostSession = null
                        activeHostSession = null
                        qrBitmap = null
                        hostStarting = false
                        statusMessage = message
                    }
                    render()
                }

                ClientVpnService.ACTION_STATUS -> {
                    statusMessage = intent.getStringExtra(ClientVpnService.EXTRA_MESSAGE)
                        ?: "Status tunnel Client berubah."
                    val ready = intent.getBooleanExtra(ClientVpnService.EXTRA_READY, false)
                    clientStartRequested = ready
                    clientTunnelReady = ready
                    waitingForVpnConsent = false

                    if (ready) {
                        clientFlowActive = true
                        clientErrorMessage = null
                    } else {
                        clientErrorMessage = statusMessage
                        clientFlowActive = false
                    }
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
        window.navigationBarColor = Color.BLACK
        window.decorView.systemUiVisibility = 0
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
        stopHostQrCountdown()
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
        when {
            activeHostSession != null -> renderHostScreen()
            clientErrorMessage != null -> renderClientErrorScreen()
            clientTunnelReady -> renderConnectedScreen()
            clientFlowActive -> renderClientConnectingScreen()
            hostStarting -> renderHostStartingScreen()
            else -> renderHomeScreen()
        }
    }

    // HOME -----------------------------------------------------------------

    private fun renderHomeScreen() {
        stopHostQrCountdown()
        val page = createPage()

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val logoTile = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            background = rounded(Color.rgb(32, 43, 37), 15, borderColor)
        }
        val logo = ImageView(this).apply {
            setImageResource(R.drawable.ic_danzku_logo)
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = "Logo Danzku Link"
        }
        logoTile.addView(logo, LinearLayout.LayoutParams(dp(42), dp(42)))
        header.addView(logoTile, LinearLayout.LayoutParams(dp(54), dp(54)).apply {
            marginEnd = dp(12)
        })

        val brand = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
        }
        brand.addView(text("DANZKU LINK", 14f, primaryText, true).apply {
            letterSpacing = 0.13f
        })
        brand.addView(text("WIRELESS INTERNET BRIDGE", 8.5f, secondaryText, true).apply {
            letterSpacing = 0.11f
        }, topMargin(4))
        header.addView(brand, LinearLayout.LayoutParams(0, -2, 1f))
        page.addView(header, bottomMargin(14))

        val visualFrame = FrameLayout(this).apply {
            setBackgroundColor(backgroundColor)
            contentDescription = "Visualisasi gelombang koneksi Danzku Link"
        }
        visualFrame.addView(NetworkVisualizer(this), FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            dp(174)
        ))
        val visualTag = TextView(this).apply {
            text = "VISUALISASI JARINGAN"
            textSize = 8f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(secondaryText)
            letterSpacing = 0.04f
            setPadding(dp(9), dp(6), dp(9), dp(6))
            background = rounded(Color.rgb(34, 43, 39), 18, borderColor)
        }
        visualFrame.addView(visualTag, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.END
        ).apply {
            topMargin = dp(4)
            marginEnd = dp(2)
        })
        page.addView(visualFrame, bottomMargin(8))

        val statusCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(15), dp(14), dp(14), dp(14))
            background = rounded(raisedPanelColor, 18, borderColor)
        }
        val statusIcon = ImageView(this).apply {
            setImageResource(R.drawable.ic_danzku_logo)
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = "Wi-Fi Direct"
        }
        statusCard.addView(statusIcon, LinearLayout.LayoutParams(dp(32), dp(32)).apply {
            marginEnd = dp(12)
        })
        val statusCopy = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        statusCopy.addView(text("STATUS KONEKSI", 8.5f, accentColor, true))
        statusCopy.addView(text(
            "Wi-Fi Direct aktif. Pilih Host atau Client.",
            11.5f,
            primaryText
        ), topMargin(5))
        statusCard.addView(statusCopy, LinearLayout.LayoutParams(0, -2, 1f))
        statusCard.addView(statusPill("STANDBY", false))
        page.addView(statusCard, bottomMargin(19))

        page.addView(text("PILIH PERAN", 9f, accentColor, true).apply {
            letterSpacing = 0.04f
        }, bottomMargin(9))

        val hostCard = roleCard(
            R.drawable.ic_host,
            "MODE HOST",
            "Bagikan Internet",
            "Jadikan HP ini sumber koneksi untuk perangkat lain.",
            "MULAI HOST  →"
        ) {
            withWifiPermission {
                hostStarting = true
                statusMessage = "Menyiapkan grup Wi-Fi Direct..."
                render()
                wifiDirect.createGroup()
            }
        }

        val clientCard = roleCard(
            R.drawable.ic_client,
            "MODE CLIENT",
            "Terima Internet",
            "Scan QR dari Host untuk menerima koneksi internet.",
            "SCAN QR  →"
        ) {
            withWifiPermission { scanPairingQr() }
        }

        val roles = LinearLayout(this).apply {
            orientation = if (resources.configuration.screenWidthDp >= 600) {
                LinearLayout.HORIZONTAL
            } else {
                LinearLayout.VERTICAL
            }
        }
        if (resources.configuration.screenWidthDp >= 600) {
            roles.addView(hostCard, LinearLayout.LayoutParams(0, -2, 1f).apply {
                marginEnd = dp(6)
            })
            roles.addView(clientCard, LinearLayout.LayoutParams(0, -2, 1f).apply {
                marginStart = dp(6)
            })
        } else {
            roles.addView(hostCard, bottomMargin(10))
            roles.addView(clientCard)
        }
        page.addView(roles, bottomMargin(12))

        val disconnectButton = outlineButton(
            "Putuskan koneksi",
            R.drawable.ic_disconnect,
            enabled = false
        ) {}
        disconnectButton.alpha = 0.58f
        page.addView(disconnectButton, bottomMargin(13))

        page.addView(text(
            "WI-FI DIRECT  •  SOCKS5  •  VPN TUNNEL\nANDROID 12+  ·  TANPA ROOT",
            8f,
            secondaryText,
            true
        ).apply {
            gravity = Gravity.CENTER
            letterSpacing = 0.07f
        })
        showPage(page)
    }

    private fun roleCard(
        iconRes: Int,
        eyebrow: String,
        title: String,
        description: String,
        actionLabel: String,
        action: () -> Unit
    ): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(13), dp(13), dp(13), dp(13))
            background = rounded(panelColor, 17, borderColor)
            isClickable = true
            isFocusable = true
            contentDescription = "$title. $description"
            setOnClickListener { action() }
        }
        val iconTile = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            background = rounded(Color.rgb(34, 48, 40), 13, Color.rgb(55, 71, 59))
        }
        val icon = ImageView(this).apply {
            setImageResource(iconRes)
            setColorFilter(accentColor)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        iconTile.addView(icon, LinearLayout.LayoutParams(dp(25), dp(25)))
        card.addView(iconTile, LinearLayout.LayoutParams(dp(46), dp(46)).apply {
            marginEnd = dp(12)
        })

        val copy = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        copy.addView(text(eyebrow, 8f, accentColor, true))
        copy.addView(text(title, 15.5f, primaryText, true), topMargin(4))
        copy.addView(text(description, 10.5f, secondaryText), topMargin(4))
        copy.addView(text(actionLabel, 8.5f, accentColor, true), topMargin(9))
        card.addView(copy, LinearLayout.LayoutParams(0, -2, 1f))
        return card
    }

    // HOST -----------------------------------------------------------------

    private fun renderHostStartingScreen() {
        stopHostQrCountdown()
        val page = createPage()
        page.addView(screenTitle("Menyiapkan Host", "MEMULAI"))
        page.addView(text(
            "Sedang menyiapkan koneksi lokal untuk perangkat Client.",
            13f,
            secondaryText
        ), bottomMargin(22))

        val card = verticalCard()
        val progress = ProgressBar(this).apply {
            isIndeterminate = true
            indeterminateTintList = android.content.res.ColorStateList.valueOf(accentColor)
        }
        card.addView(progress, LinearLayout.LayoutParams(dp(42), dp(42)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            bottomMargin = dp(15)
        })
        card.addView(text("Membuat grup Wi-Fi Direct", 16f, primaryText, true).apply {
            gravity = Gravity.CENTER
        })
        card.addView(text(statusMessage, 12f, secondaryText).apply {
            gravity = Gravity.CENTER
        }, topMargin(7))
        page.addView(card, bottomMargin(17))
        page.addView(outlineButton("Batalkan", null, true) {
            disconnectAll()
        })
        showPage(page)
    }

    private fun renderHostScreen() {
        val session = activeHostSession ?: return
        stopHostQrCountdown()
        val page = createPage()

        page.addView(screenTitle("Mode Host", "SIAP AKTIF"))
        page.addView(text(
            "Relay Host aktif. Arahkan kamera Client ke QR ini.",
            13f,
            secondaryText
        ), bottomMargin(18))

        val card = verticalCard().apply {
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(17), dp(17), dp(17), dp(16))
        }
        card.addView(text("KODE PAIRING", 9f, accentColor, true).apply {
            letterSpacing = 0.07f
        })
        card.addView(text(
            "Pindai kode untuk menghubungkan perangkat.",
            11.5f,
            secondaryText
        ), topMargin(5))

        val qrSize = dp((resources.configuration.screenWidthDp - 90).coerceIn(190, 252))
        val qrShell = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            setPadding(dp(9), dp(9), dp(9), dp(9))
            background = rounded(Color.WHITE, 15)
        }
        val qrImage = ImageView(this).apply {
            setImageBitmap(qrBitmap)
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = "QR pairing Danzku Link. Berlaku lima menit."
        }
        qrShell.addView(qrImage, LinearLayout.LayoutParams(qrSize, qrSize))
        card.addView(qrShell, topMargin(15))

        hostQrCountdown = TextView(this).apply {
            textSize = 12f
            setTextColor(secondaryText)
            gravity = Gravity.CENTER
            setPadding(0, dp(14), 0, 0)
        }
        card.addView(hostQrCountdown)
        page.addView(card, bottomMargin(16))

        page.addView(outlineButton("Perbarui Kode QR", R.drawable.ic_refresh, true) {
            refreshHostQr()
            renderHostScreen()
        }, bottomMargin(32))

        page.addView(primaryButton("Akhiri Sesi Host") {
            disconnectAll()
        })
        page.addView(text(
            "QR BERISI KREDENSIAL SEMENTARA · JANGAN DIBAGIKAN KE ORANG LAIN",
            8f,
            secondaryText,
            true
        ).apply {
            gravity = Gravity.CENTER
            letterSpacing = 0.035f
        }, topMargin(16))
        showPage(page)
        startHostQrCountdown()
    }

    // CLIENT ----------------------------------------------------------------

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
                        clientErrorMessage = error.message ?: "QR pairing tidak valid."
                        statusMessage = clientErrorMessage.orEmpty()
                        render()
                        return@addOnSuccessListener
                    }

                    pendingPairing = pairing
                    clientFlowActive = true
                    clientStartRequested = false
                    clientTunnelReady = false
                    clientWifiConnected = false
                    clientVpnPermissionGranted = false
                    clientQrVerified = true
                    clientErrorMessage = null
                    statusMessage = "QR berhasil diverifikasi. Menghubungkan ke Host..."
                    render()
                    wifiDirect.joinGroup(pairing.ssid, pairing.p2pPassphrase)
                }
                .addOnCanceledListener {
                    statusMessage = "Pemindaian QR dibatalkan."
                    clientFlowActive = false
                    render()
                }
                .addOnFailureListener { error ->
                    statusMessage = "Pemindai QR gagal: " +
                        (error.localizedMessage ?: "Google Play services tidak tersedia.")
                    clientErrorMessage = statusMessage
                    clientFlowActive = false
                    render()
                }
        } catch (_: Exception) {
            statusMessage = "Google Code Scanner tidak tersedia di perangkat ini."
            clientErrorMessage = statusMessage
            render()
        }
    }

    private fun renderClientConnectingScreen() {
        stopHostQrCountdown()
        val page = createPage()
        page.addView(screenTitle("Menghubungkan", "SEDANG PROSES"))
        page.addView(text(
            "Pastikan perangkat Host tetap berada di dekat perangkat ini.",
            13f,
            secondaryText
        ), bottomMargin(20))

        val stepsCard = verticalCard()
        stepsCard.addView(stepRow(
            "QR berhasil diverifikasi",
            clientQrVerified,
            clientQrVerified
        ), bottomMargin(14))
        stepsCard.addView(stepRow(
            "Menghubungkan Wi-Fi Direct",
            clientWifiConnected,
            !clientWifiConnected
        ), bottomMargin(14))
        stepsCard.addView(stepRow(
            "Meminta izin VPN jika diperlukan",
            clientVpnPermissionGranted,
            clientWifiConnected && !clientVpnPermissionGranted
        ), bottomMargin(14))
        stepsCard.addView(stepRow(
            "Mengaktifkan VPN tunnel",
            clientTunnelReady,
            clientStartRequested && !clientTunnelReady
        ), bottomMargin(14))
        stepsCard.addView(stepRow(
            "Koneksi siap digunakan",
            clientTunnelReady,
            false
        ))
        page.addView(stepsCard, bottomMargin(18))

        page.addView(text(statusMessage, 12f, secondaryText), bottomMargin(18))
        page.addView(outlineButton("Batalkan koneksi", R.drawable.ic_disconnect, true) {
            disconnectAll()
        })
        showPage(page)
    }

    private fun renderConnectedScreen() {
        stopHostQrCountdown()
        val page = createPage()
        page.addView(screenTitle("Danzku Link", "TERHUBUNG"))
        page.addView(text(
            "Terhubung ke Host · Client",
            13f,
            secondaryText
        ), bottomMargin(18))

        val bridgeCard = verticalCard().apply {
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(16), dp(17), dp(16), dp(17))
        }
        val bridgeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val wifiTile = iconTile(R.drawable.ic_danzku_logo, dp(43))
        bridgeRow.addView(wifiTile)
        bridgeRow.addView(BridgeVisualView(this), LinearLayout.LayoutParams(0, dp(56), 1f).apply {
            marginStart = dp(5)
            marginEnd = dp(5)
        })
        val internetTile = iconTile(R.drawable.ic_globe, dp(43))
        bridgeRow.addView(internetTile)
        bridgeCard.addView(bridgeRow)
        bridgeCard.addView(text(
            "Koneksi aktif melalui Wi-Fi Direct\ndan VPN tunnel.",
            13f,
            primaryText
        ).apply {
            gravity = Gravity.CENTER
        }, topMargin(15))
        page.addView(bridgeCard, bottomMargin(15))

        val checklist = verticalCard()
        checklist.addView(stepRow("QR berhasil diverifikasi", true, false), bottomMargin(13))
        checklist.addView(stepRow("Menghubungkan Wi-Fi Direct", true, false), bottomMargin(13))
        checklist.addView(stepRow(
            if (clientVpnPermissionGranted) "Izin VPN diberikan" else "Izin VPN siap digunakan",
            true,
            false
        ), bottomMargin(13))
        checklist.addView(stepRow("Mengaktifkan VPN tunnel", true, false), bottomMargin(13))
        checklist.addView(stepRow("Koneksi siap digunakan", true, false))
        page.addView(checklist, bottomMargin(19))

        page.addView(outlineButton("Putuskan Koneksi", R.drawable.ic_disconnect, true) {
            disconnectAll()
        })
        showPage(page)
    }

    private fun renderClientErrorScreen() {
        stopHostQrCountdown()
        val page = createPage()
        page.addView(screenTitle("Koneksi belum berhasil", "PERLU TINDAKAN"))
        page.addView(text(
            "Periksa pesan berikut, lalu coba sambungkan kembali.",
            13f,
            secondaryText
        ), bottomMargin(18))

        val errorCard = verticalCard()
        val errorMark = TextView(this).apply {
            text = "!"
            textSize = 24f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(255, 190, 145))
            gravity = Gravity.CENTER
            background = rounded(Color.rgb(62, 43, 34), 24)
        }
        errorCard.addView(errorMark, LinearLayout.LayoutParams(dp(44), dp(44)).apply {
            bottomMargin = dp(12)
        })
        errorCard.addView(text("Tidak dapat melanjutkan koneksi", 15f, primaryText, true))
        errorCard.addView(text(clientErrorMessage ?: statusMessage, 12f, secondaryText), topMargin(6))
        page.addView(errorCard, bottomMargin(17))

        page.addView(primaryButton("Coba Scan QR Lagi") {
            clearClientState()
            scanPairingQr()
        }, bottomMargin(10))
        page.addView(outlineButton("Kembali ke Beranda", null, true) {
            clearClientState()
            statusMessage = "Wi-Fi Direct siap. Pilih Host atau Client."
            render()
        })
        showPage(page)
    }

    private fun stepRow(label: String, complete: Boolean, active: Boolean): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val marker = TextView(this).apply {
            text = when {
                complete -> "✓"
                active -> "•"
                else -> "○"
            }
            textSize = if (active) 20f else 17f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(if (complete || active) accentColor else Color.rgb(103, 119, 109))
            gravity = Gravity.CENTER
            background = rounded(
                if (complete || active) Color.rgb(35, 57, 40) else Color.rgb(35, 42, 39),
                20
            )
        }
        row.addView(marker, LinearLayout.LayoutParams(dp(25), dp(25)).apply {
            marginEnd = dp(11)
        })
        row.addView(text(label, 12.5f, if (complete) primaryText else secondaryText))
        return row
    }

    private fun iconTile(iconRes: Int, size: Int): View {
        val tile = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            background = rounded(Color.rgb(36, 47, 42), 13, borderColor)
        }
        val image = ImageView(this).apply {
            setImageResource(iconRes)
            setColorFilter(accentColor)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        tile.addView(image, LinearLayout.LayoutParams(dp(25), dp(25)))
        tile.layoutParams = LinearLayout.LayoutParams(size, size)
        return tile
    }

    // SHARED UI -------------------------------------------------------------

    private fun createPage(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        val wide = resources.configuration.screenWidthDp >= 600
        setPadding(dp(if (wide) 30 else 22), dp(25), dp(if (wide) 30 else 22), dp(27))
        setBackgroundColor(backgroundColor)
    }

    private fun showPage(page: LinearLayout) {
        val scroll = ScrollView(this).apply {
            setBackgroundColor(backgroundColor)
            isFillViewport = true
            clipToPadding = false
        }
        val frame = FrameLayout(this)
        val widthDp = resources.configuration.screenWidthDp
        val contentWidth = if (widthDp >= 600) {
            minOf(dp(570), resources.displayMetrics.widthPixels - dp(48))
        } else {
            ViewGroup.LayoutParams.MATCH_PARENT
        }
        frame.addView(page, FrameLayout.LayoutParams(
            contentWidth,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.CENTER_HORIZONTAL
        ))
        scroll.addView(frame, ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        setContentView(scroll)
    }

    private fun screenTitle(title: String, badge: String): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        row.addView(text(title, 26f, primaryText, true), LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(statusPill(badge, true))
        return row.apply {
            setPadding(0, dp(39), 0, dp(10))
        }
    }

    private fun statusPill(label: String, active: Boolean): TextView = TextView(this).apply {
        text = label
        textSize = 9f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(if (active) Color.rgb(18, 39, 24) else secondaryText)
        setPadding(dp(11), dp(7), dp(11), dp(7))
        background = rounded(
            if (active) accentColor else Color.rgb(47, 57, 51),
            22
        )
    }

    private fun verticalCard(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(17), dp(17), dp(17), dp(17))
        background = rounded(panelColor, 19, borderColor)
    }

    private fun primaryButton(label: String, action: () -> Unit): View =
        TextView(this).apply {
            text = label
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(18, 39, 24))
            gravity = Gravity.CENTER
            minHeight = dp(50)
            setPadding(dp(18), dp(13), dp(18), dp(13))
            background = rounded(accentColor, 28)
            isClickable = true
            isFocusable = true
            contentDescription = label
            setOnClickListener { action() }
        }

    private fun outlineButton(
        label: String,
        iconRes: Int?,
        enabled: Boolean,
        action: () -> Unit
    ): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            minimumHeight = dp(49)
            setPadding(dp(15), dp(11), dp(15), dp(11))
            background = rounded(backgroundColor, 28, Color.rgb(161, 177, 166))
            isClickable = enabled
            isFocusable = enabled
            alpha = if (enabled) 1f else 0.6f
            contentDescription = label
            if (enabled) setOnClickListener { action() }
        }
        if (iconRes != null) {
            val icon = ImageView(this).apply {
                setImageResource(iconRes)
                setColorFilter(primaryText)
            }
            row.addView(icon, LinearLayout.LayoutParams(dp(18), dp(18)).apply {
                marginEnd = dp(8)
            })
        }
        row.addView(text(label, 13f, primaryText, false))
        return row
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
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { bottomMargin = dp(value) }

    private fun topMargin(value: Int) =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = dp(value) }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    // CONNECTION STATE ------------------------------------------------------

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
            clientErrorMessage = if (clientFlowActive) statusMessage else null
            render()
        }
    }

    override fun onStatus(message: String) {
        statusMessage = message
        val lower = message.lowercase()
        val failed = listOf("gagal", "tidak didukung", "tidak tersedia", "belum tersedia", "tidak valid", "tidak dapat")
            .any { lower.contains(it) }

        if (clientFlowActive && failed && !clientTunnelReady) {
            clientErrorMessage = message
            clientFlowActive = false
        }
        if (hostStarting && failed) {
            hostStarting = false
        }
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
        hostStarting = true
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
            clientErrorMessage = "Wi-Fi Direct tersambung, tetapi data pairing tidak tersedia. Scan QR ulang."
            clientFlowActive = false
            render()
            return
        }
        if (hostAddress != pairing.hostAddress) {
            clientErrorMessage = "Alamat Host tidak cocok dengan QR. Koneksi ditolak."
            clientFlowActive = false
            pendingPairing = null
            wifiDirect.removeGroup()
            render()
            return
        }

        clientWifiConnected = true
        val prepareIntent = VpnService.prepare(this)
        if (prepareIntent != null) {
            waitingForVpnConsent = true
            statusMessage = "Wi-Fi Direct tersambung. Izinkan VPN untuk meneruskan internet."
            render()
            startActivityForResult(prepareIntent, REQUEST_VPN_PERMISSION)
        } else {
            clientVpnPermissionGranted = true
            startClientTunnel()
        }
    }

    @Deprecated("Required for the system VPN consent result on the base Activity.")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_VPN_PERMISSION) return
        waitingForVpnConsent = false
        if (resultCode == RESULT_OK) {
            clientVpnPermissionGranted = true
            startClientTunnel()
        } else {
            clientStartRequested = false
            clientTunnelReady = false
            clientFlowActive = false
            clientErrorMessage = "Izin VPN tidak diberikan. Internet belum diteruskan."
            statusMessage = clientErrorMessage.orEmpty()
            render()
        }
    }

    private fun startClientTunnel() {
        val pairing = pendingPairing ?: return
        if (clientStartRequested) return
        clientStartRequested = true
        clientFlowActive = true
        statusMessage = "Mengaktifkan VPN tunnel menuju Host..."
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
            hostQrExpiryAtMillis = System.currentTimeMillis() + 5 * 60 * 1000L
        } catch (error: Exception) {
            qrBitmap = null
            statusMessage = "QR gagal dibuat: " + (error.localizedMessage ?: "kesalahan")
        }
    }

    private fun startHostQrCountdown() {
        stopHostQrCountdown()
        val label = hostQrCountdown ?: return
        val task = object : Runnable {
            override fun run() {
                val remaining = (hostQrExpiryAtMillis - System.currentTimeMillis()).coerceAtLeast(0L)
                val minutes = remaining / 60_000L
                val seconds = (remaining % 60_000L) / 1_000L
                label.text = if (remaining > 0L) {
                    "Berlaku 5 menit  ·  Sisa %02d:%02d".format(minutes, seconds)
                } else {
                    "QR kedaluwarsa  ·  Perbarui kode untuk melanjutkan"
                }
                if (remaining > 0L) mainHandler.postDelayed(this, 1_000L)
            }
        }
        countdownRunnable = task
        task.run()
    }

    private fun stopHostQrCountdown() {
        countdownRunnable?.let { mainHandler.removeCallbacks(it) }
        countdownRunnable = null
        hostQrCountdown = null
    }

    private fun clearClientState() {
        pendingPairing = null
        clientFlowActive = false
        clientStartRequested = false
        clientTunnelReady = false
        clientWifiConnected = false
        clientVpnPermissionGranted = false
        clientQrVerified = false
        clientErrorMessage = null
        waitingForVpnConsent = false
    }

    private fun disconnectAll() {
        stopHostQrCountdown()
        stopService(Intent(this, HostRelayService::class.java))
        stopService(Intent(this, ClientVpnService::class.java))
        pendingHostSession = null
        activeHostSession = null
        qrBitmap = null
        hostStarting = false
        clearClientState()
        wifiDirect.removeGroup()
        statusMessage = "Koneksi diputus. Pilih Host atau Client untuk memulai lagi."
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

    private class NetworkVisualizer(context: Context) : View(context) {
        private val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.3f
        }
        private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val orbitPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1f
        }
        private val particles = List(115) {
            val random = Random(it * 41 + 7)
            Particle(
                (random.nextFloat() * 2f - 1f),
                (random.nextFloat() * 2f - 1f),
                0.7f + random.nextFloat() * 1.5f
            )
        }

        private data class Particle(val x: Float, val y: Float, val radius: Float)

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val centerX = w * 0.52f
            val centerY = h * 0.52f
            val radius = h * 0.31f

            orbitPaint.color = Color.argb(95, 112, 245, 151)
            canvas.drawOval(
                RectF(centerX - radius * 1.45f, centerY - radius * 0.50f,
                    centerX + radius * 1.45f, centerY + radius * 0.50f),
                orbitPaint
            )
            canvas.save()
            canvas.rotate(-25f, centerX, centerY)
            canvas.drawOval(
                RectF(centerX - radius * 1.50f, centerY - radius * 0.53f,
                    centerX + radius * 1.50f, centerY + radius * 0.53f),
                orbitPaint
            )
            canvas.restore()

            orbitPaint.color = Color.argb(95, 157, 255, 191)
            canvas.drawCircle(centerX, centerY, radius * 0.92f, orbitPaint)
            canvas.drawOval(
                RectF(centerX - radius * 0.36f, centerY - radius,
                    centerX + radius * 0.36f, centerY + radius),
                orbitPaint
            )
            canvas.drawOval(
                RectF(centerX - radius * 0.77f, centerY - radius * 0.55f,
                    centerX + radius * 0.77f, centerY + radius * 0.55f),
                orbitPaint
            )

            particles.forEachIndexed { index, particle ->
                val px = centerX + particle.x * radius * 0.94f
                val py = centerY + particle.y * radius * 0.94f
                val depth = (1f - (particle.x * particle.x + particle.y * particle.y) * 0.35f)
                    .coerceIn(0.35f, 1f)
                dotPaint.color = Color.argb(
                    (75 + depth * 150).toInt().coerceIn(0, 255),
                    if (index % 3 == 0) 150 else 117,
                    249,
                    if (index % 4 == 0) 125 else 172
                )
                canvas.drawCircle(px, py, particle.radius * depth, dotPaint)
            }

            for (wave in 0..5) {
                val path = Path()
                val yBase = centerY + (wave - 2.5f) * (h * 0.032f)
                val amplitude = h * (0.045f + wave * 0.002f)
                for (step in 0..80) {
                    val x = w * step / 80f
                    val normalized = x / w
                    val envelope = 0.55f + 0.45f * sin(normalized * Math.PI).toFloat()
                    val y = yBase + sin(normalized.toDouble() * Math.PI * 4.6 + wave * 0.48).toFloat() *
                        amplitude * envelope
                    if (step == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                wavePaint.color = when (wave % 3) {
                    0 -> Color.argb(185, 128, 235, 90)
                    1 -> Color.argb(135, 153, 248, 145)
                    else -> Color.argb(120, 92, 222, 185)
                }
                wavePaint.strokeWidth = if (wave == 2 || wave == 3) 1.7f else 1f
                canvas.drawPath(path, wavePaint)
            }

            dotPaint.color = Color.rgb(173, 251, 172)
            canvas.drawCircle(centerX - radius * 1.12f, centerY - radius * 0.32f, 2.5f, dotPaint)
            canvas.drawCircle(centerX + radius * 1.10f, centerY + radius * 0.30f, 2.3f, dotPaint)
        }
    }

    private class BridgeVisualView(context: Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val left = w * 0.08f
            val right = w * 0.92f
            val deckY = h * 0.67f
            val towerTop = h * 0.16f
            val towerLeft = w * 0.34f
            val towerRight = w * 0.68f

            paint.color = Color.argb(145, 153, 244, 125)
            paint.strokeWidth = 1.3f
            canvas.drawLine(left, deckY, right, deckY, paint)

            paint.strokeWidth = 1.8f
            canvas.drawLine(towerLeft, towerTop, towerLeft, deckY, paint)
            canvas.drawLine(towerRight, towerTop, towerRight, deckY, paint)
            canvas.drawLine(towerLeft - w * 0.055f, deckY, towerLeft + w * 0.055f, deckY, paint)
            canvas.drawLine(towerRight - w * 0.055f, deckY, towerRight + w * 0.055f, deckY, paint)

            val cable = Path().apply {
                moveTo(left, deckY)
                cubicTo(w * 0.22f, h * 0.25f, towerLeft - w * 0.10f, h * 0.23f, towerLeft, towerTop)
                cubicTo(w * 0.47f, h * 0.26f, w * 0.54f, h * 0.26f, towerRight, towerTop)
                cubicTo(towerRight + w * 0.10f, h * 0.23f, w * 0.78f, h * 0.25f, right, deckY)
            }
            canvas.drawPath(cable, paint)

            paint.strokeWidth = 1f
            for (i in 0..4) {
                val ratio = i / 4f
                val x = left + (towerLeft - left) * ratio
                val cableY = deckY - (deckY - towerTop) * (1f - ratio) * (1f - ratio)
                canvas.drawLine(x, cableY, x, deckY, paint)
                val x2 = towerRight + (right - towerRight) * ratio
                val cableY2 = deckY - (deckY - towerTop) * ratio * ratio
                canvas.drawLine(x2, cableY2, x2, deckY, paint)
            }

            paint.style = Paint.Style.FILL
            paint.color = Color.rgb(173, 251, 172)
            canvas.drawCircle(left, deckY, 2.2f, paint)
            canvas.drawCircle(right, deckY, 2.2f, paint)
            paint.style = Paint.Style.STROKE
        }
    }

    companion object {
        private const val REQUEST_WIFI_PERMISSION = 4101
        private const val REQUEST_VPN_PERMISSION = 4102
    }
}
