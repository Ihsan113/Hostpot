package id.danzku.link

import org.json.JSONObject
import java.net.Inet4Address
import java.net.InetAddress

data class WifiPairing(
    val ssid: String,
    val p2pPassphrase: String,
    val hostAddress: String,
    val proxyPort: Int,
    val proxyUsername: String,
    val proxyPassword: String,
    val expiresAtMillis: Long
)

object PairingPayload {
    private const val APP_ID = "danzku-link"
    private const val VERSION = 2
    private const val VALIDITY_MILLIS = 5 * 60 * 1000L
    private const val MAX_PAYLOAD_LENGTH = 2048

    fun encode(
        ssid: String,
        p2pPassphrase: String,
        hostAddress: String,
        proxyPort: Int,
        proxyUsername: String,
        proxyPassword: String
    ): String {
        validate(ssid, p2pPassphrase, hostAddress, proxyPort, proxyUsername, proxyPassword)
        return JSONObject()
            .put("app", APP_ID)
            .put("v", VERSION)
            .put("ssid", ssid)
            .put("p2pPassphrase", p2pPassphrase)
            .put("hostAddress", hostAddress)
            .put("proxyPort", proxyPort)
            .put("proxyUsername", proxyUsername)
            .put("proxyPassword", proxyPassword)
            .put("expiresAt", System.currentTimeMillis() + VALIDITY_MILLIS)
            .toString()
    }

    fun decode(raw: String): WifiPairing {
        require(raw.length in 1..MAX_PAYLOAD_LENGTH) {
            "QR pairing terlalu panjang atau kosong."
        }

        val json = try {
            JSONObject(raw)
        } catch (_: Exception) {
            throw IllegalArgumentException("Format QR bukan pairing Danzku Link.")
        }

        require(json.optString("app") == APP_ID) {
            "QR ini bukan milik Danzku Link."
        }
        require(json.optInt("v", -1) == VERSION) {
            "Versi QR pairing tidak didukung. Minta Host membuat QR baru."
        }

        val ssid = json.optString("ssid")
        val p2pPassphrase = json.optString("p2pPassphrase")
        val hostAddress = json.optString("hostAddress")
        val proxyPort = json.optInt("proxyPort", -1)
        val proxyUsername = json.optString("proxyUsername")
        val proxyPassword = json.optString("proxyPassword")
        val expiry = json.optLong("expiresAt", 0L)

        validate(ssid, p2pPassphrase, hostAddress, proxyPort, proxyUsername, proxyPassword)

        val now = System.currentTimeMillis()
        require(expiry > now) {
            "QR pairing sudah kedaluwarsa. Minta Host memperbarui QR."
        }
        require(expiry - now <= VALIDITY_MILLIS + 30_000L) {
            "Masa berlaku QR tidak valid."
        }

        return WifiPairing(
            ssid,
            p2pPassphrase,
            hostAddress,
            proxyPort,
            proxyUsername,
            proxyPassword,
            expiry
        )
    }

    private fun validate(
        ssid: String,
        p2pPassphrase: String,
        hostAddress: String,
        proxyPort: Int,
        proxyUsername: String,
        proxyPassword: String
    ) {
        require(ssid.startsWith("DIRECT-") && ssid.length <= 32) {
            "Nama grup Wi-Fi Direct tidak valid."
        }
        require(p2pPassphrase.length in 8..63 &&
            p2pPassphrase.all { it.code in 32..126 }) {
            "Kata sandi Wi-Fi Direct tidak valid."
        }
        require(isPrivateIpv4(hostAddress)) {
            "Alamat Host pada QR tidak valid."
        }
        require(proxyPort in 1024..65535) {
            "Port relay pada QR tidak valid."
        }
        require(proxyUsername.matches(Regex("[A-Za-z0-9]{8,32}"))) {
            "Identitas relay pada QR tidak valid."
        }
        require(proxyPassword.matches(Regex("[A-Za-z0-9]{16,48}"))) {
            "Kata sandi relay pada QR tidak valid."
        }
    }

    private fun isPrivateIpv4(value: String): Boolean {
        if (!value.matches(Regex("[0-9]{1,3}(\\.[0-9]{1,3}){3}"))) return false
        val parts = value.split(".").map { it.toIntOrNull() ?: return false }
        if (parts.any { it !in 0..255 }) return false
        val address = try {
            InetAddress.getByAddress(parts.map { it.toByte() }.toByteArray())
        } catch (_: Exception) {
            return false
        }
        if (address !is Inet4Address || !address.isSiteLocalAddress || address.isLoopbackAddress) {
            return false
        }
        return true
    }
}
