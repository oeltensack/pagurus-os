package de.pagurus.tv

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Standbild der Kamera. Reolink (z. B. RLC-410): http://<ip>/cgi-bin/api.cgi?cmd=Snap&channel=0&user=…&password=…
 * Steht im Feld eine volle Adresse (http…), wird sie unveraendert benutzt (andere Kameras).
 */
/**
 * Eine Kamera: direkt (IP/Benutzer/Passwort in den TV-Einstellungen) oder aus der Pagurus Cloud
 * (cloudId gesetzt: Bild ueber /api/cameras/<id>/snap.jpg mit dem Token der App, Zugangsdaten bleiben in der Cloud).
 */
class Cam(val name: String, val host: String, val user: String, val pass: String, val cloudId: String? = null,
          val cloudSnap: String? = null, val token: String? = null) {
    constructor(j: org.json.JSONObject) : this(j.optString("name"), j.optString("host"), j.optString("user"), j.optString("pass"))
    fun json(): org.json.JSONObject = org.json.JSONObject().put("name", name).put("host", host).put("user", user).put("pass", pass)
    val ok get() = host.isNotBlank() || cloudSnap != null
    val key get() = cloudId ?: "local:$host"
}

object Camera {
    /** Klingel-Kamera = Kamera 1 */
    fun configured(p: Prefs) = p.cam(0).ok
    fun any(p: Prefs) = p.cams.any { it.ok }

    /** Alle Kameras: zuerst die aus der Cloud, dann die direkt eingetragenen (ohne doppelte IP). */
    suspend fun all(p: Prefs): List<Cam> {
        val cloud = runCatching { Api(p.url, p.token).cameras() }.getOrDefault(emptyList())
        val hosts = cloud.map { it.host }.toSet()
        return cloud + p.cams.filter { it.ok && it.host !in hosts }
    }

    fun snapUrl(c: Cam): String {
        c.cloudSnap?.let { return it + (if ('?' in it) "&" else "?") + "w=1280" }
        val h = c.host.trim()
        if (h.startsWith("http")) return h
        fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
        return "http://$h/cgi-bin/api.cgi?cmd=Snap&channel=0&rs=pg${System.currentTimeMillis() % 100000}" +
            "&user=${enc(c.user)}&password=${enc(c.pass)}&width=1280&height=720"
    }

    suspend fun snapshot(p: Prefs): Bitmap = snapshot(p.cam(0))

    /** Liefert ein Bild (verkleinert auf hoechstens ~1280 px Breite) oder wirft mit Fehlertext. */
    suspend fun snapshot(cam: Cam): Bitmap = withContext(Dispatchers.IO) {
        val c = URL(snapUrl(cam)).openConnection() as HttpURLConnection
        try {
            if (cam.cloudSnap != null && !cam.token.isNullOrEmpty()) c.setRequestProperty("Authorization", "Bearer ${cam.token}")
            c.connectTimeout = 4000
            c.readTimeout = 8000
            val code = c.responseCode
            if (code >= 400) throw java.io.IOException("Kamera: HTTP $code")
            val bytes = c.inputStream.use { it.readBytes() }
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
            if (o.outWidth <= 0) {
                // Reolink liefert bei falschem Passwort JSON statt JPEG
                val txt = String(bytes, 0, minOf(bytes.size, 300))
                throw java.io.IOException(if (txt.contains("login", true) || txt.contains("rspCode", true)) "Kamera: Anmeldung fehlgeschlagen" else "Kamera: kein Bild")
            }
            var s = 1
            while (o.outWidth / (s * 2) >= 1200) s *= 2
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = s })
                ?: throw java.io.IOException("Kamera: kein Bild")
        } finally {
            c.disconnect()
        }
    }
}
