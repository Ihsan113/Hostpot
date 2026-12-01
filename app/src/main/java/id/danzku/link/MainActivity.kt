package id.danzku.link

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

class MainActivity : Activity() {

    private val backgroundColor = Color.rgb(10, 16, 25)
    private val panelColor = Color.rgb(20, 30, 43)
    private val accentColor = Color.rgb(101, 224, 177)
    private val primaryText = Color.rgb(241, 246, 250)
    private val secondaryText = Color.rgb(157, 172, 188)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = backgroundColor
        window.navigationBarColor = backgroundColor

        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(30), dp(22), dp(24))
            setBackgroundColor(backgroundColor)
        }

        page.addView(text(
            "DANZKU  /  LINK",
            size = 12f,
            color = accentColor,
            bold = true
        ), bottomMargin(18))

        page.addView(text(
            "Internet,\nlebih mudah dibagikan.",
            size = 30f,
            color = primaryText,
            bold = true
        ), bottomMargin(12))

        page.addView(text(
            "Satu aplikasi di kedua HP. Pilih peran untuk memulai.",
            size = 15f,
            color = secondaryText
        ), bottomMargin(28))

        page.addView(statusPanel(), bottomMargin(22))

        page.addView(modeCard(
            eyebrow = "MODE 01",
            title = "Bagikan Internet",
            description = "Gunakan HP ini sebagai pembagi koneksi.",
            tag = "HOST",
            onClick = {
                showStageInfo(
                    "Mode Host",
                    "Fondasi mode Host sudah disiapkan. Pembuatan Wi-Fi Direct group dan layanan penerusan internet belum diaktifkan pada build awal ini."
                )
            }
        ), bottomMargin(14))

        page.addView(modeCard(
            eyebrow = "MODE 02",
            title = "Terima Internet",
            description = "Hubungkan HP ini ke perangkat Host.",
            tag = "CLIENT",
            onClick = {
                showStageInfo(
                    "Mode Client",
                    "Fondasi mode Client sudah disiapkan. Pemindaian QR, koneksi ke Host, dan tunnel internet masih dalam tahap pengembangan."
                )
            }
        ), bottomMargin(24))

        val footer = text(
            "ANDROID 12+  •  TANPA ROOT (TARGET)  •  TANPA IKLAN",
            size = 10f,
            color = secondaryText,
            bold = true
        )
        footer.gravity = Gravity.CENTER
        page.addView(footer)

        setContentView(page)
    }

    private fun statusPanel(): View {
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(15), dp(16), dp(15))
            background = rounded(panelColor, 18)
        }

        panel.addView(text(
            "STATUS PROYEK",
            size = 10f,
            color = accentColor,
            bold = true
        ))

        panel.addView(text(
            "Prototype 0.1  ·  UI foundation",
            size = 15f,
            color = primaryText,
            bold = true
        ), topMargin(7))

        panel.addView(text(
            "Fitur berbagi internet belum aktif. Build ini dipakai untuk memulai struktur aplikasi dan pipeline APK.",
            size = 12f,
            color = secondaryText
        ), topMargin(5))

        return panel
    }

    private fun modeCard(
        eyebrow: String,
        title: String,
        description: String,
        tag: String,
        onClick: () -> Unit
    ): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(18))
            background = rounded(panelColor, 20, Color.rgb(39, 55, 70))
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }

        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val label = text(eyebrow, 10f, accentColor, true)
        topRow.addView(label, LinearLayout.LayoutParams(0, -2, 1f))

        val chip = text(tag, 10f, accentColor, true).apply {
            setPadding(dp(9), dp(5), dp(9), dp(5))
            background = rounded(Color.rgb(28, 62, 57), 50)
        }
        topRow.addView(chip)
        card.addView(topRow)

        card.addView(text(title, 20f, primaryText, true), topMargin(15))
        card.addView(text(description, 13f, secondaryText), topMargin(5))

        card.addView(text(
            "BUKA MODE  →",
            10f,
            accentColor,
            true
        ), topMargin(18))

        return card
    }

    private fun showStageInfo(title: String, message: String) {
        AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage(message)
            .setPositiveButton("Mengerti", null)
            .show()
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
        if (strokeColor != null) {
            setStroke(dp(1), strokeColor)
        }
    }

    private fun bottomMargin(value: Int) =
        LinearLayout.LayoutParams(-1, -2).apply {
            bottomMargin = dp(value)
        }

    private fun topMargin(value: Int) =
        LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = dp(value)
        }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()
}
