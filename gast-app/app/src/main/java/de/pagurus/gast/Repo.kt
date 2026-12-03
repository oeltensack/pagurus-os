package de.pagurus.gast

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

/** Holt Gaestemappe, Wetter/Pegel und WLAN; letzter guter Stand liegt im App-Speicher (fuer Start ohne Netz). */
class Repo(private val ctx: Context, private val cfg: Config) {
    var karten by mutableStateOf<List<Karte>>(STANDARD)
    var wetter by mutableStateOf<Wetter?>(null)
    var gezeiten by mutableStateOf<Gezeiten?>(null)
    var wlan by mutableStateOf<Wlan?>(null)
    var fehler by mutableStateOf<Map<String, String>>(emptyMap())
    var stand by mutableStateOf<Map<String, Long>>(emptyMap())
    private var pegelRoh: org.json.JSONArray? = null

    private fun cache(name: String) = File(ctx.filesDir, "$name.cache")

    fun ausCache() {
        runCatching { cache("mappe").readText().let { Parser.mappe(it) }.takeIf { it.isNotEmpty() }?.let { karten = it } }
        runCatching { heuteSetzen(cache("heute").readText()) }
        runCatching { if (cfg.wlanUrl.isNotEmpty()) wlan = Parser.wlan(cache("wlan").readText(), cfg.ssid) }
    }

    private fun heuteSetzen(json: String) {
        val o = JSONObject(json)
        wetter = Parser.wetter(o.optJSONObject("wetter"))
        pegelRoh = o.optJSONArray("pegel")
        gezeitenNeu()
    }

    /** Naechste Zeiten weiterrechnen (wird auch ohne neuen Abruf jede Minute aufgerufen). */
    fun gezeitenNeu() { gezeiten = runCatching { Parser.gezeiten(pegelRoh, System.currentTimeMillis()) }.getOrNull() }

    private suspend fun hole(name: String, url: String, verarbeite: (String) -> Unit) {
        if (url.isBlank()) return
        val r = withContext(Dispatchers.IO) { runCatching { Net.get(url) } }
        r.onSuccess { txt ->
            runCatching { verarbeite(txt) }.onSuccess {
                runCatching { cache(name).writeText(txt) }
                fehler = fehler - name
                stand = stand + (name to System.currentTimeMillis())
            }.onFailure { fehler = fehler + (name to "Antwort unlesbar: ${it.message}") }
        }.onFailure { fehler = fehler + (name to (it.message ?: it.javaClass.simpleName)) }
    }

    suspend fun mappe() = hole("mappe", cfg.mappeUrl) { t -> Parser.mappe(t).also { require(it.isNotEmpty()) { "keine Karten" } }.let { karten = it } }
    suspend fun heute() = hole("heute", cfg.heuteUrl) { heuteSetzen(it) }
    suspend fun wlan() {
        if (cfg.wlanUrl.isBlank()) { wlan = null; return }
        hole("wlan", cfg.wlanUrl) { wlan = Parser.wlan(it, cfg.ssid) }
    }

    companion object {
        /** Stand der Gaestemappe vom 03.12.2026 – nur bis zum ersten erfolgreichen Abruf sichtbar. */
        val STANDARD = listOf(
            Karte("An- & Abreise", "Die Wohnung steht Ihnen am Anreisetag ab 14:00 Uhr zur Verfügung. Am Abreisetag bitten wir Sie, die Wohnung bis 10:00 Uhr zu räumen. Die Endreinigung ist inklusive."),
            Karte("Hausregeln", "Die Wohnung ist allergikerfreundlich – bitte rauchen Sie nicht in der Wohnung. Haustiere sind nicht erlaubt."),
            Karte("Müll", "Bitte trennen Sie Restmüll, Bio, Verpackungen und Papier. Die Müllboxen stehen am Haus und lassen sich mit Ihrem Schlüssel öffnen. Glas bringen Sie zum Glascontainer bei der Kugelbake, etwa 150 m entfernt."),
            Karte("Im Notfall", "• 112 – Notruf, Feuerwehr, Rettungsdienst\n• 110 – Polizei\n• 116 117 – ärztlicher Bereitschaftsdienst\n• 04721 46877 – Rettungsstation Kugelbake/Döse (Watt)"),
            Karte("Ihre Gastgeber", "Gerti und Bernd Koch\nTelefon: 06036 2802\nMobil: 0171 5126951\nE-Mail: buchung@fewo-elbstrom.de"),
        )
    }
}
