package de.pagurus.gast

import android.content.Context
import android.content.Intent

/** Einstellungen (SharedPreferences). Per Admin-Menue oder per adb-Intent setzbar. */
class Config(ctx: Context) {
    private val p = ctx.getSharedPreferences("gast", Context.MODE_PRIVATE)

    var wlanUrl: String
        get() = p.getString("wlan_url", "")!!
        set(v) = p.edit().putString("wlan_url", v.trim()).apply()
    var mappeUrl: String
        get() = p.getString("mappe_url", MAPPE)!!
        set(v) = p.edit().putString("mappe_url", v.trim().ifEmpty { MAPPE }).apply()
    var heuteUrl: String
        get() = p.getString("heute_url", HEUTE)!!
        set(v) = p.edit().putString("heute_url", v.trim().ifEmpty { HEUTE }).apply()
    var ssid: String
        get() = p.getString("ssid", "Wohnung_5")!!
        set(v) = p.edit().putString("ssid", v.trim()).apply()
    var pin: String
        get() = p.getString("pin", "5555")!!
        set(v) = p.edit().putString("pin", v.trim().ifEmpty { "5555" }).apply()
    var seiteSek: Int
        get() = p.getInt("seite_sek", 15)
        set(v) = p.edit().putInt("seite_sek", v.coerceIn(5, 600)).apply()
    var kiosk: Boolean
        get() = p.getBoolean("kiosk", true)
        set(v) = p.edit().putBoolean("kiosk", v).apply()

    /** adb shell am start -n de.pagurus.gast/.MainActivity --es wlan_url "http://…" … */
    fun ausIntent(i: Intent?): Boolean {
        val e = i?.extras ?: return false
        var geaendert = false
        e.getString("wlan_url")?.let { wlanUrl = it; geaendert = true }
        e.getString("mappe_url")?.let { mappeUrl = it; geaendert = true }
        e.getString("heute_url")?.let { heuteUrl = it; geaendert = true }
        e.getString("ssid")?.let { ssid = it; geaendert = true }
        e.getString("pin")?.let { pin = it; geaendert = true }
        e.getString("seite_sek")?.toIntOrNull()?.let { seiteSek = it; geaendert = true }
        e.getString("kiosk")?.let { kiosk = it != "0" && it != "false"; geaendert = true }
        return geaendert
    }

    companion object {
        const val MAPPE = "https://fewo-elbstrom.de/gaestemappe/"
        const val HEUTE = "https://fewo-elbstrom.de/heute.php"
    }
}
