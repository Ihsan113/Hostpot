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
import android.os.SystemClock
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
    private var statusMessage = "Siap menghubungkan perangkat."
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
    private var qrGenerationToken = 0
    private var disconnecting = false
    private var hostStopAcknowledged = false
    private var clientStopAcknowledged = false
    private var wifiDisconnectAcknowledged = false
    private var disconnectWarning = false

    private val serviceReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                HostRelayService.ACTION_STATUS -> {
                    if (disconnecting) {
                        if (intent.getBooleanExtra(HostRelayService.EXTRA_STOPPED, false)) {
                            hostStopAcknowledged = true
                            completeDisconnectIfReady()
                        }
                        return
                    }
                    val ready = intent.getBooleanExtra(HostRelayService.EXTRA_READY, false)
                    val message = intent.getStringExtra(HostRelayService.EXTRA_MESSAGE)
                        ?: "Status berbagi internet berubah."

                    if (ready) {
                        val session = pendingHostSession
                        if (session != null) {
                            activeHostSession = session
                            pendingHostSession = null
                            hostStarting = false
                            refreshHostQr()
                            statusMessage = "Berbagi internet siap. Pindai kode dari perangkat lain."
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
                    if (disconnecting) {
                        if (intent.getBooleanExtra(ClientVpnService.EXTRA_STOPPED, false)) {
                            clientStopAcknowledged = true
                            completeDisconnectIfReady()
                        }
                        return
                    }
                    statusMessage = intent.getStringExtra(ClientVpnService.EXTRA_MESSAGE)
                        ?: "Status koneksi berubah."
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
            disconnecting -> renderDisconnectingScreen()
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
        brand.addView(text("INTERNET ANTARPERANGKAT", 8.5f, secondaryText, true).apply {
            letterSpacing = 0.11f
        }, topMargin(4))
        header.addView(brand, LinearLayout.LayoutParams(0, -2, 1f))
        page.addView(header, bottomMargin(14))

        val visualFrame = FrameLayout(this).apply {
            setBackgroundColor(backgroundColor)
            contentDescription = "Visualisasi gelombang koneksi Danzku Link"
        }
        visualFrame.addView(NetworkVisualizer(this, active = false), FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            dp(174)
        ))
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
            contentDescription = "Jaringan perangkat"
        }
        statusCard.addView(statusIcon, LinearLayout.LayoutParams(dp(32), dp(32)).apply {
            marginEnd = dp(12)
        })
        val statusCopy = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        statusCopy.addView(text("STATUS", 8.5f, accentColor, true))
        statusCopy.addView(text(
            statusMessage,
            11.5f,
            primaryText
        ), topMargin(5))
        statusCard.addView(statusCopy, LinearLayout.LayoutParams(0, -2, 1f))
        statusCard.addView(statusPill("SIAP", false))
        page.addView(statusCard, bottomMargin(19))

        page.addView(text("MULAI KONEKSI", 9f, accentColor, true).apply {
            letterSpacing = 0.04f
        }, bottomMargin(9))

        val hostCard = roleCard(
            R.drawable.ic_host,
            "HOST",
            "Bagikan Internet",
            "Gunakan perangkat ini untuk berbagi koneksi.",
            "MULAI HOST  →"
        ) {
            withWifiPermission {
                hostStarting = true
                statusMessage = "Menyiapkan koneksi..."
                render()
                wifiDirect.createGroup()
            }
        }

        val clientCard = roleCard(
            R.drawable.ic_client,
            "CLIENT",
            "Terima Internet",
            "Hubungkan perangkat ini ke Host melalui kode QR.",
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
        page.addView(screenTitle("Menyiapkan berbagi internet", "MEMULAI"))
        page.addView(text(
            "Sedang menyiapkan koneksi untuk perangkat lain.",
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
        card.addView(text("Menyiapkan koneksi", 16f, primaryText, true).apply {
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

        page.addView(screenTitle("Bagikan Internet", "SIAP"))
        page.addView(text(
            "Perangkat ini siap berbagi internet. Pindai kode dari perangkat lain.",
            13f,
            secondaryText
        ), bottomMargin(13))

        val networkCard = FrameLayout(this).apply {
            background = rounded(panelColor, 18, borderColor)
        }
        networkCard.addView(NetworkVisualizer(this, active = true), FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            dp(92)
        ))
        page.addView(networkCard, bottomMargin(14))

        val card = verticalCard().apply {
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(17), dp(17), dp(17), dp(16))
        }
        card.addView(text("HUBUNGKAN PERANGKAT", 9f, accentColor, true).apply {
            letterSpacing = 0.07f
        })
        card.addView(text(
            "Pindai kode ini dari perangkat yang ingin terhubung.",
            11.5f,
            secondaryText
        ), topMargin(5))

        val qrSize = dp((resources.configuration.screenWidthDp - 90).coerceIn(190, 252))
        if (qrBitmap != null) {
            val qrShell = LinearLayout(this).apply {
                gravity = Gravity.CENTER
                setPadding(dp(9), dp(9), dp(9), dp(9))
                background = rounded(Color.WHITE, 15)
            }
            val qrImage = ImageView(this).apply {
                setImageBitmap(qrBitmap)
                scaleType = ImageView.ScaleType.FIT_CENTER
                contentDescription = "Kode untuk menghubungkan perangkat."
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
        } else {
            val preparing = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                background = rounded(raisedPanelColor, 15, borderColor)
                setPadding(dp(16), dp(25), dp(16), dp(25))
            }
            val progress = ProgressBar(this).apply {
                indeterminateTintList = android.content.res.ColorStateList.valueOf(accentColor)
            }
            preparing.addView(progress, LinearLayout.LayoutParams(dp(32), dp(32)))
            preparing.addView(text("Menyiapkan kode aman…", 11.5f, secondaryText), topMargin(10))
            card.addView(preparing, topMargin(15))
        }
        page.addView(card, bottomMargin(16))

        page.addView(outlineButton("Buat Kode Baru", R.drawable.ic_refresh, true) {
            refreshHostQr()
            renderHostScreen()
        }, bottomMargin(16))

        page.addView(primaryButton("Akhiri Sesi Host") {
            disconnectAll()
        })
        page.addView(text(
            "Bagikan kode ini hanya kepada perangkat tepercaya.",
            10f,
            secondaryText
        ).apply {
            gravity = Gravity.CENTER
        }, topMargin(12))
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
                        clientErrorMessage = "Kode tidak valid atau sudah kedaluwarsa. Minta kode baru."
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
                    statusMessage = "Kode berhasil dipindai. Menghubungkan perangkat..."
                    render()
                    wifiDirect.joinGroup(pairing.ssid, pairing.p2pPassphrase)
                }
                .addOnCanceledListener {
                    statusMessage = "Pemindaian dibatalkan."
                    clientFlowActive = false
                    render()
                }
                .addOnFailureListener { error ->
                    statusMessage = "Kode tidak dapat dipindai. Periksa koneksi lalu coba lagi."
                    clientErrorMessage = statusMessage
                    clientFlowActive = false
                    render()
                }
        } catch (_: Exception) {
            statusMessage = "Pemindai kode tidak tersedia. Coba lagi."
            clientErrorMessage = statusMessage
            render()
        }
    }

    private fun renderClientConnectingScreen() {
        stopHostQrCountdown()
        val page = createPage()
        page.addView(screenTitle("Menghubungkan perangkat", "MEMPROSES"))
        page.addView(text(
            "Dekatkan kedua perangkat selama proses berlangsung.",
            13f,
            secondaryText
        ), bottomMargin(20))

        val stepsCard = verticalCard()
        stepsCard.addView(stepRow(
            "Kode diterima",
            clientQrVerified,
            clientQrVerified
        ), bottomMargin(14))
        stepsCard.addView(stepRow(
            "Menghubungkan perangkat",
            clientWifiConnected,
            !clientWifiConnected
        ), bottomMargin(14))
        stepsCard.addView(stepRow(
            "Mengamankan koneksi",
            clientVpnPermissionGranted,
            clientWifiConnected && !clientVpnPermissionGranted
        ), bottomMargin(14))
        stepsCard.addView(stepRow(
            "Menyiapkan internet",
            clientTunnelReady,
            clientStartRequested && !clientTunnelReady
        ), bottomMargin(14))
        stepsCard.addView(stepRow(
            "Siap digunakan",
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
        page.addView(screenTitle("Internet tersambung", "TERHUBUNG"))
        page.addView(text(
            "Internet dari perangkat Host siap digunakan.",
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
        bridgeRow.addView(NetworkVisualizer(this, active = true), LinearLayout.LayoutParams(0, dp(76), 1f).apply {
            marginStart = dp(5)
            marginEnd = dp(5)
        })
        val internetTile = iconTile(R.drawable.ic_globe, dp(43))
        bridgeRow.addView(internetTile)
        bridgeCard.addView(bridgeRow)
        bridgeCard.addView(text(
            "Koneksi internet aktif.",
            13f,
            primaryText
        ).apply {
            gravity = Gravity.CENTER
        }, topMargin(15))
        page.addView(bridgeCard, bottomMargin(15))

        val checklist = verticalCard()
        checklist.addView(stepRow("Kode diterima", true, false), bottomMargin(13))
        checklist.addView(stepRow("Menghubungkan perangkat", true, false), bottomMargin(13))
        checklist.addView(stepRow(
            "Koneksi diamankan",
            true,
            false
        ), bottomMargin(13))
        checklist.addView(stepRow("Menyiapkan internet", true, false), bottomMargin(13))
        checklist.addView(stepRow("Siap digunakan", true, false))
        page.addView(checklist, bottomMargin(19))

        page.addView(outlineButton("Putuskan Koneksi", R.drawable.ic_disconnect, true) {
            disconnectAll()
        })
        showPage(page)
    }

    private fun renderClientErrorScreen() {
        stopHostQrCountdown()
        val page = createPage()
        page.addView(screenTitle("Tidak dapat terhubung", "COBA LAGI"))
        page.addView(text(
            "Periksa kedua perangkat, lalu coba kembali.",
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
        errorCard.addView(text("Koneksi belum berhasil", 15f, primaryText, true))
        errorCard.addView(text(clientErrorMessage ?: statusMessage, 12f, secondaryText), topMargin(6))
        page.addView(errorCard, bottomMargin(17))

        page.addView(primaryButton("Coba Scan QR Lagi") {
            clearClientState()
            scanPairingQr()
        }, bottomMargin(10))
        page.addView(outlineButton("Kembali ke Beranda", null, true) {
            clearClientState()
            statusMessage = "Siap menghubungkan perangkat."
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
            statusMessage = "Izinkan akses perangkat sekitar untuk melanjutkan."
            clientErrorMessage = if (clientFlowActive) statusMessage else null
            render()
        }
    }

    override fun onStatus(message: String) {
        if (disconnecting) return
        statusMessage = message
        val lower = message.lowercase()
        val failed = listOf("gagal", "tidak didukung", "tidak tersedia", "belum tersedia", "tidak valid", "tidak dapat", "nonaktif", "terputus")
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
        statusMessage = "Menyiapkan berbagi internet..."
        render()

        val relayIntent = Intent(this, HostRelayService::class.java)
            .putExtra(HostRelayService.EXTRA_HOST_ADDRESS, hostAddress)
            .putExtra(HostRelayService.EXTRA_USERNAME, username)
            .putExtra(HostRelayService.EXTRA_PASSWORD, password)
            .putExtra(HostRelayService.EXTRA_PORT, session.proxyPort)
        startServiceCompat(relayIntent)
    }

    override fun onGroupRemovalComplete(success: Boolean) {
        if (!disconnecting) return
        wifiDisconnectAcknowledged = true
        if (!success) disconnectWarning = true
        completeDisconnectIfReady()
    }

    override fun onClientConnected(hostAddress: String) {
        if (clientStartRequested || waitingForVpnConsent) return
        val pairing = pendingPairing
        if (pairing == null) {
            clientErrorMessage = "Data koneksi tidak tersedia. Pindai kode Host sekali lagi."
            clientFlowActive = false
            render()
            return
        }
        if (hostAddress != pairing.hostAddress) {
            clientErrorMessage = "Perangkat tidak cocok dengan kode ini. Pindai kode Host yang benar."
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
            statusMessage = "Izinkan koneksi agar internet dapat diteruskan."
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
            clientErrorMessage = "Izin koneksi tidak diberikan. Internet belum dapat diteruskan."
            statusMessage = clientErrorMessage.orEmpty()
            render()
        }
    }

    private fun startClientTunnel() {
        val pairing = pendingPairing ?: return
        if (clientStartRequested) return
        clientStartRequested = true
        clientFlowActive = true
        statusMessage = "Mengamankan koneksi internet..."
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
        val payload = try {
            PairingPayload.encode(
                session.ssid,
                session.p2pPassphrase,
                session.hostAddress,
                session.proxyPort,
                session.proxyUsername,
                session.proxyPassword
            )
        } catch (_: Exception) {
            statusMessage = "Kode tidak dapat dibuat. Coba lagi."
            render()
            return
        }

        stopHostQrCountdown()
        qrBitmap?.recycle()
        qrBitmap = null
        val token = ++qrGenerationToken

        Thread({
            val generated = try {
                createQrBitmap(payload)
            } catch (_: Exception) {
                null
            }
            mainHandler.post {
                if (token != qrGenerationToken || isFinishing || isDestroyed ||
                    activeHostSession != session
                ) {
                    generated?.recycle()
                    return@post
                }

                if (generated == null) {
                    statusMessage = "Kode tidak dapat dibuat. Coba lagi."
                    render()
                    return@post
                }

                qrBitmap = generated
                hostQrExpiryAtMillis = System.currentTimeMillis() + 5 * 60 * 1000L
                statusMessage = "Kode siap dipindai."
                renderHostScreen()
            }
        }, "Danzku-QR").start()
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
                    "Kode kedaluwarsa. Buat kode baru."
                }
                if (remaining > 0L) mainHandler.postDelayed(this, 1_000L)
            }
        }
        if (qrBitmap == null) return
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
        if (disconnecting) return

        stopHostQrCountdown()
        qrGenerationToken++
        disconnecting = true
        hostStopAcknowledged = false
        clientStopAcknowledged = false
        wifiDisconnectAcknowledged = false
        disconnectWarning = false

        pendingHostSession = null
        activeHostSession = null
        qrBitmap?.recycle()
        qrBitmap = null
        hostStarting = false
        clearClientState()
        render()

        try {
            startServiceCompat(Intent(this, HostRelayService::class.java).setAction(HostRelayService.ACTION_STOP))
        } catch (_: Exception) {
            hostStopAcknowledged = true
            disconnectWarning = true
        }
        try {
            startServiceCompat(Intent(this, ClientVpnService::class.java).setAction(ClientVpnService.ACTION_STOP))
        } catch (_: Exception) {
            clientStopAcknowledged = true
            disconnectWarning = true
        }

        try {
            wifiDirect.removeGroup()
        } catch (_: Exception) {
            wifiDisconnectAcknowledged = true
            disconnectWarning = true
        }
        completeDisconnectIfReady()
    }

    private fun renderDisconnectingScreen() {
        val page = createPage()
        page.addView(screenTitle("Memutuskan koneksi", "TUNGGU"))

        val card = verticalCard().apply {
            gravity = Gravity.CENTER
            setPadding(dp(22), dp(28), dp(22), dp(28))
        }
        val progress = ProgressBar(this).apply {
            isIndeterminate = true
            indeterminateTintList = android.content.res.ColorStateList.valueOf(accentColor)
        }
        card.addView(progress, LinearLayout.LayoutParams(dp(42), dp(42)).apply {
            bottomMargin = dp(16)
        })
        card.addView(text("Mengakhiri sesi dengan aman", 16f, primaryText, true).apply {
            gravity = Gravity.CENTER
        })
        card.addView(text(
            "Koneksi akan ditutup sebelum Anda kembali ke beranda.",
            12f,
            secondaryText
        ).apply {
            gravity = Gravity.CENTER
        }, topMargin(7))
        page.addView(card, bottomMargin(16))
        showPage(page)
    }

    private fun completeDisconnectIfReady() {
        if (!disconnecting || !hostStopAcknowledged || !clientStopAcknowledged ||
            !wifiDisconnectAcknowledged
        ) return

        disconnecting = false
        statusMessage = if (disconnectWarning) {
            "Sesi diakhiri. Periksa Wi-Fi perangkat jika koneksi masih aktif."
        } else {
            "Koneksi terputus. Anda siap untuk memulai lagi."
        }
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

    private class NetworkVisualizer(
        context: Context,
        private val active: Boolean
    ) : View(context) {
        private val density = resources.displayMetrics.density
        private val routePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            strokeWidth = 1.15f * density
        }
        private val pulsePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.1f * density
        }
        private val nodePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
        private val curve = Path()

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return

            val time = SystemClock.uptimeMillis() / 1000f
            val cx = w * 0.5f
            val cy = h * 0.52f
            val left = w * 0.075f
            val right = w * 0.925f
            val intensity = if (active) 1f else 0.58f

            for (lane in -1..1) {
                val offset = lane * h * 0.22f
                curve.reset()
                curve.moveTo(left, cy)
                curve.cubicTo(w * 0.30f, cy - offset, w * 0.70f, cy + offset, right, cy)
                routePaint.color = Color.argb(
                    (if (lane == 0) 135f else 62f).toInt(),
                    126, 231, 113
                )
                routePaint.strokeWidth = (if (lane == 0) 1.8f else 1.0f) * density
                canvas.drawPath(curve, routePaint)
            }

            for (ring in 0..2) {
                val phase = (time * 0.34f + ring / 3f) % 1f
                val radius = (10f + phase * 30f) * density
                pulsePaint.color = Color.argb(
                    ((1f - phase) * 78f * intensity).toInt().coerceIn(0, 255),
                    139, 244, 145
                )
                canvas.drawCircle(cx, cy, radius, pulsePaint)
            }

            for (index in 0 until 8) {
                val progress = (time * (if (active) 0.23f else 0.12f) + index / 8f) % 1f
                val t = if (index % 2 == 0) progress else 1f - progress
                val point = pointOnCurve(
                    t, left, cy, w * 0.30f, cy - h * 0.17f,
                    w * 0.70f, cy + h * 0.17f, right, cy
                )
                val radius = (1.5f + (index % 3) * 0.55f) * density
                nodePaint.color = if (index % 3 == 0) {
                    Color.argb((230 * intensity).toInt(), 151, 249, 220)
                } else {
                    Color.argb((205 * intensity).toInt(), 158, 245, 126)
                }
                canvas.drawCircle(point.first, point.second, radius, nodePaint)
                if (index % 2 == 0) {
                    pulsePaint.color = Color.argb((52 * intensity).toInt(), 145, 242, 150)
                    canvas.drawCircle(point.first, point.second, radius * 2.7f, pulsePaint)
                }
            }

            for (x in floatArrayOf(left, right)) {
                pulsePaint.color = Color.argb((105 * intensity).toInt(), 146, 244, 136)
                canvas.drawCircle(x, cy, 6.5f * density, pulsePaint)
                nodePaint.color = Color.rgb(173, 251, 172)
                canvas.drawCircle(x, cy, 2.6f * density, nodePaint)
            }

            val hubRadius = 13f * density
            fillPaint.color = Color.rgb(126, 226, 83)
            canvas.drawCircle(cx, cy, hubRadius, fillPaint)
            fillPaint.color = Color.rgb(16, 30, 21)
            canvas.drawCircle(cx, cy, hubRadius * 0.78f, fillPaint)

            routePaint.color = Color.rgb(173, 251, 172)
            routePaint.strokeWidth = 1.35f * density
            val arcOne = RectF(
                cx - 6.6f * density, cy - 5.8f * density,
                cx + 6.6f * density, cy + 7.4f * density
            )
            val arcTwo = RectF(
                cx - 4.2f * density, cy - 2.5f * density,
                cx + 4.2f * density, cy + 5.8f * density
            )
            canvas.drawArc(arcOne, 222f, 96f, false, routePaint)
            canvas.drawArc(arcTwo, 222f, 96f, false, routePaint)
            nodePaint.color = Color.rgb(173, 251, 172)
            canvas.drawCircle(cx, cy + 4.4f * density, 1.25f * density, nodePaint)

            val satellites = arrayOf(
                Pair(w * 0.23f, h * 0.20f),
                Pair(w * 0.77f, h * 0.80f),
                Pair(w * 0.34f, h * 0.84f),
                Pair(w * 0.67f, h * 0.16f)
            )
            satellites.forEachIndexed { index, point ->
                val breathe = 0.65f + 0.35f * sin(time * 1.7f + index).toFloat()
                nodePaint.color = Color.argb(
                    (90f * intensity * breathe).toInt(),
                    149, 239, 173
                )
                canvas.drawCircle(point.first, point.second, (1.2f + breathe) * density, nodePaint)
            }

            if (isAttachedToWindow && visibility == VISIBLE) {
                postInvalidateOnAnimation()
            }
        }

        private fun pointOnCurve(
            t: Float,
            x0: Float, y0: Float,
            x1: Float, y1: Float,
            x2: Float, y2: Float,
            x3: Float, y3: Float
        ): Pair<Float, Float> {
            val u = 1f - t
            val uu = u * u
            val tt = t * t
            val x = uu * u * x0 + 3f * uu * t * x1 + 3f * u * tt * x2 + tt * t * x3
            val y = uu * u * y0 + 3f * uu * t * y1 + 3f * u * tt * y2 + tt * t * y3
            return Pair(x, y)
        }
    }

    companion object {
        private const val REQUEST_WIFI_PERMISSION = 4101
        private const val REQUEST_VPN_PERMISSION = 4102
    }
}
