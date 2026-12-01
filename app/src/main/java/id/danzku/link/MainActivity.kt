package id.danzku.link

import android.Manifest
import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.content.pm.PackageManager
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

class MainActivity : Activity(), WifiDirectController.Listener {

    private val backgroundColor = Color.rgb(10, 16, 25)
    private val panelColor = Color.rgb(20, 30, 43)
    private val accentColor = Color.rgb(101, 224, 177)
    private val primaryText = Color.rgb(241, 246, 250)
    private val secondaryText = Color.rgb(157, 172, 188)

    private lateinit var wifiDirect: WifiDirectController
    private var statusMessage = "Pilih peran untuk memulai koneksi lokal."
    private var qrBitmap: Bitmap? = null
    private var pendingPermissionAction: (() -> Unit)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = backgroundColor
        window.navigationBarColor = backgroundColor
        wifiDirect = WifiDirectController(this, this)
        render()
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

    private fun render() {
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(28), dp(22), dp(24))
            setBackgroundColor(backgroundColor)
        }

        page.addView(text("DANZKU  /  LINK", 12f, accentColor, true), bottomMargin(16))
        page.addView(text("Internet,\nlebih mudah dibagikan.", 29f, primaryText, true), bottomMargin(10))
        page.addView(text(
            "Gunakan aplikasi yang sama di kedua HP. Hubungkan lewat Wi-Fi Direct dan QR.",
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
                text = "SCAN DARI HP PENERIMA"
                textSize = 11f
                setTextColor(Color.rgb(25, 42, 48))
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
            }
            qrCard.addView(caption, topMargin(8))
            page.addView(qrCard, bottomMargin(18))
        }

        page.addView(actionCard(
            "MODE HOST",
            "Bagikan Internet",
            "Buat grup Wi-Fi Direct lalu tampilkan QR pairing.",
            "MULAI HOST  →"
        ) {
            withWifiPermission { wifiDirect.createGroup() }
        }, bottomMargin(12))

        page.addView(actionCard(
            "MODE CLIENT",
            "Terima Internet",
            "Scan QR dari HP Host untuk bergabung ke grup.",
            "SCAN QR  →"
        ) {
            withWifiPermission { scanPairingQr() }
        }, bottomMargin(12))

        page.addView(actionCard(
            "KONEKSI",
            "Putuskan koneksi",
            "Hentikan grup Wi-Fi Direct yang sedang digunakan.",
            "DISCONNECT"
        ) {
            qrBitmap = null
            wifiDirect.removeGroup()
        }, bottomMargin(20))

        val footnote = text(
            "ANDROID 12+  •  TANPA ROOT  •  TANPA IKLAN\nPAIRING LOKAL • INTERNET FORWARDING BELUM AKTIF",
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
                    statusMessage = "QR valid. Menghubungkan ke Wi-Fi Direct..."
                    render()
                    wifiDirect.joinGroup(pairing.ssid, pairing.passphrase)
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

    override fun onHostCredentials(ssid: String, passphrase: String) {
        try {
            val payload = PairingPayload.encode(ssid, passphrase)
            qrBitmap = createQrBitmap(payload)
            statusMessage = "Grup Wi-Fi Direct siap. Minta HP penerima scan QR ini."
        } catch (error: Exception) {
            qrBitmap = null
            statusMessage = "QR gagal dibuat: " +
                (error.localizedMessage ?: "kesalahan tidak diketahui.")
        }
        render()
    }

    override fun onClientConnected() {
        qrBitmap = null
        statusMessage = "Wi-Fi Direct tersambung. Penerusan internet belum aktif pada versi ini."
        render()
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
    }
}
