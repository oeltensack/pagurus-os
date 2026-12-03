package de.pagurus.gast

import android.graphics.Bitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

object Qr {
    private const val ESC = "\\;,\":"
    /** WLAN-QR wie wifi_text() in gaeste_wlan.py */
    fun wifiText(ssid: String, pw: String): String {
        fun esc(s: String) = s.map { if (it in ESC) "\\" + it else it.toString() }.joinToString("")
        return "WIFI:T:WPA;S:${esc(ssid)};P:${esc(pw)};;"
    }

    fun bild(text: String): ImageBitmap {
        val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0,
            mapOf(EncodeHintType.MARGIN to 1, EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M))
        val px = IntArray(m.width * m.height) { i -> if (m.get(i % m.width, i / m.width)) 0xFF14324A.toInt() else -1 }
        return Bitmap.createBitmap(px, m.width, m.height, Bitmap.Config.ARGB_8888).asImageBitmap()
    }
}
