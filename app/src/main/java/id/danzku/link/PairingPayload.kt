package id.danzku.link

import org.json.JSONObject

data class WifiPairing(
    val ssid: String,
    val passphrase: String,
    val expiresAtMillis: Long
)

object PairingPayload {
    private const val APP_ID = "danzku-link"
    private const val VERSION = 1
    private const val VALIDITY_MILLIS = 5 * 60 * 1000L
    private const val MAX_PAYLOAD_LENGTH = 2048

    fun encode(ssid: String, passphrase: String): String {
        validateCredentials(ssid, passphrase)
        val expiry = System.currentTimeMillis() + VALIDITY_MILLIS
        return JSONObject()
            .put("app", APP_ID)
            .put("v", VERSION)
            .put("ssid", ssid)
            .put("passphrase", passphrase)
            .put("expiresAt", expiry)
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
            "Versi QR pairing tidak didukung."
        }

        val ssid = json.optString("ssid")
        val passphrase = json.optString("passphrase")
        val expiry = json.optLong("expiresAt", 0L)
        validateCredentials(ssid, passphrase)

        require(expiry > System.currentTimeMillis()) {
            "QR pairing sudah kedaluwarsa. Minta Host membuat QR baru."
        }
        require(expiry - System.currentTimeMillis() <= VALIDITY_MILLIS + 30_000L) {
            "Masa berlaku QR tidak valid."
        }

        return WifiPairing(ssid, passphrase, expiry)
    }

    private fun validateCredentials(ssid: String, passphrase: String) {
        require(ssid.startsWith("DIRECT-") && ssid.length <= 32) {
            "Nama grup Wi-Fi Direct tidak valid."
        }
        require(passphrase.length in 8..63 && passphrase.all { it.code in 32..126 }) {
            "Kata sandi Wi-Fi Direct tidak valid."
        }
    }
}
