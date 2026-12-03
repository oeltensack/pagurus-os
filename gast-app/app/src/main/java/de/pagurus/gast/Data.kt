package de.pagurus.gast

import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Locale

/** Eine Karte aus der Gaestemappe (Ueberschrift + Text). */
data class Karte(val titel: String, val text: String)

data class WetterTag(val min: Double?, val max: Double?, val regen: Int?, val wind: Double?, val icon: String?)
data class Wetter(val temp: Double?, val icon: String?, val wind: Double?, val richtung: Double?,
                  val heute: WetterTag?, val morgen: WetterTag?)

data class Gezeiten(val steigt: Boolean, val letzteHW: Long?, val letzteNW: Long?,
                    val naechsteHW: Long?, val naechsteNW: Long?, val pegelCm: Int?)

/** Antwort von gaeste_wlan.py --web unter /tv/<token>.json */
data class Wlan(val aktiv: Boolean, val ssid: String, val passwort: String?, val gast: String?,
                val anreise: String?, val abreise: String?, val ab: String?, val bis: String?,
                val naechsteAnreise: String?)

object Parser {
    // ---------------------------------------------------------------- Gaestemappe
    /** Liest alle <div class="card"><h3>Titel</h3>…</div> der Gaestemappe. WLAN/Wetter/Pegel zeigt die App selbst. */
    fun mappe(html: String): List<Karte> {
        val main = Regex("(?s)<main.*?</main>").find(html)?.value ?: html
        val re = Regex("(?s)<div class=\"card\"[^>]*>(.*?)</div>")
        return re.findAll(main).mapNotNull { m ->
            val inner = m.groupValues[1]
            val h = Regex("(?s)<h3[^>]*>(.*?)</h3>").find(inner) ?: return@mapNotNull null
            val titel = text(h.groupValues[1])
            val rest = inner.substring(h.range.last + 1)
            val body = text(rest)
            if (titel.isBlank() || body.isBlank()) null else Karte(titel, body)
        }.filter { k ->
            val t = k.titel.lowercase()
            !t.contains("wlan") && !t.contains("wetter") && !t.contains("ebbe") && !t.contains("flut")
        }.toList()
    }

    fun text(html: String): String {
        var s = html.replace(Regex("(?i)\\s+(?=</?(li|ul|ol|p|div)[ >])"), "").replace(Regex("(?i)<br\\s*/?>"), "\n")
            .replace(Regex("(?i)<li[^>]*>"), "\n• ")
            .replace(Regex("(?i)</p>\\s*<p[^>]*>"), "\n\n")
            .replace(Regex("(?s)<[^>]+>"), "")
        s = s.replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
            .replace("&quot;", "\"").replace("&#39;", "'").replace("&ndash;", "–").replace("&shy;", "")
        s = Regex("&#(\\d+);").replace(s) { it.groupValues[1].toInt().toChar().toString() }
        s = s.replace(" (Karte)", "").replace("(Karte)", "")
        return s.lines().joinToString("\n") { it.replace(Regex("[ \\t]+"), " ").trim() }
            .replace(Regex("\n{3,}"), "\n\n").trim()
    }

    // ---------------------------------------------------------------- heute.php
    fun wetter(o: JSONObject?): Wetter? {
        val j = o?.optJSONObject("jetzt") ?: return null
        fun tag(t: JSONObject?) = t?.let {
            WetterTag(it.dbl("min"), it.dbl("max"), it.dbl("regen")?.toInt(), it.dbl("wind"), it.optString("icon", null))
        }
        return Wetter(j.dbl("temp"), j.optString("icon", null), j.dbl("wind"), j.dbl("richtung"),
            tag(o.optJSONObject("heute")), tag(o.optJSONObject("morgen")))
    }

    private fun JSONObject.dbl(k: String): Double? = if (isNull(k) || !has(k)) null else optDouble(k).takeIf { !it.isNaN() }

    private val iso = arrayOf("yyyy-MM-dd'T'HH:mm:ssXXX", "yyyy-MM-dd'T'HH:mm:ssZ")
    fun zeit(s: String): Long {
        // Android 5/6 kennt "XXX" nicht → Doppelpunkt der Zeitzone entfernen und mit Z parsen
        val t = s.replace(Regex("([+-]\\d\\d):(\\d\\d)$"), "$1$2")
        return SimpleDateFormat(iso[1], Locale.US).parse(t)!!.time
    }

    /** Wie auswerten() in js/heute.js der Webseite: Glaetten, Extrema, naechste Zeiten per 12,42 h. */
    fun gezeiten(roh: JSONArray?, jetzt: Long): Gezeiten? {
        if (roh == null || roh.length() < 100) return null
        val n0 = roh.length()
        val t = LongArray(n0) { zeit(roh.getJSONArray(it).getString(0)) }
        val v = DoubleArray(n0) { roh.getJSONArray(it).getDouble(1) }
        val s = DoubleArray(n0) { i ->
            var sum = 0.0; var n = 0
            var k = i
            while (k >= 0 && t[i] - t[k] <= 600000) { sum += v[k]; n++; k-- }
            k = i + 1
            while (k < n0 && t[k] - t[i] <= 600000) { sum += v[k]; n++; k++ }
            sum / n
        }
        data class Ext(val t: Long, val hw: Boolean)
        val ext = ArrayList<Ext>()
        val f = 120 * 60000L
        for (i in 0 until n0) {
            if (t[i] - t[0] < f || t[n0 - 1] - t[i] < 30 * 60000) continue
            var max = true; var min = true
            var j = i - 1
            while (j >= 0 && t[i] - t[j] <= f) { if (s[j] > s[i]) max = false; if (s[j] < s[i]) min = false; j-- }
            j = i + 1
            while (j < n0 && t[j] - t[i] <= f) { if (s[j] >= s[i]) max = false; if (s[j] <= s[i]) min = false; j++ }
            if ((max || min) && (ext.isEmpty() || t[i] - ext.last().t > 3 * 3600000)) ext.add(Ext(t[i], max))
        }
        val n = n0 - 1
        var k30 = n
        while (k30 > 0 && t[n] - t[k30] < 30 * 60000) k30--
        val halb = (12.42 * 3600000).toLong()
        val hw = ext.lastOrNull { it.hw }
        val nw = ext.lastOrNull { !it.hw }
        fun naechst(e: Ext?): Long? { if (e == null) return null; var x = e.t; while (x < jetzt) x += halb; return x }
        return Gezeiten(s[n] > s[k30], hw?.t, nw?.t, naechst(hw), naechst(nw), v[n].toInt())
    }

    // ---------------------------------------------------------------- WLAN
    fun wlan(json: String, ssidStandard: String): Wlan {
        val o = JSONObject(json)
        fun str(k: String) = if (o.isNull(k)) null else o.optString(k, "").ifEmpty { null }
        return Wlan(o.optBoolean("aktiv"), str("ssid") ?: ssidStandard, str("passwort"), str("gast"),
            str("anreise"), str("abreise"), str("wlan_ab"), str("wlan_bis"), str("naechste_anreise"))
    }
}
