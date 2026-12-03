package de.pagurus.gast

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

// Farben der Webseite fewo-elbstrom.de
private val Navy = Color(0xFF14324A)
private val Navy2 = Color(0xFF1D4664)
private val Sea = Color(0xFF2F7A8C)
private val SeaHell = Color(0xFF7FC0CF)
private val Sand = Color(0xFFF5F0E6)
private val Sand2 = Color(0xFFEBE3D3)
private val Rot = Color(0xFFC4513A)
private val Ink = Color(0xFF1F2A33)
private val Muted = Color(0xFF5D6B75)
private val Serif = FontFamily.Serif

/** Alles skaliert mit dem Bildschirm: 1 u = 1/1280 der Breite (quer) bzw. 1/720 (hoch). */
internal val LocalU = compositionLocalOf { 1f }

@Composable private fun u(x: Number): Dp = (x.toFloat() * LocalU.current).dp
@Composable private fun s(x: Number): TextUnit = with(LocalDensity.current) { (x.toFloat() * LocalU.current).dp.toSp() }

@Composable
private fun T(text: String, size: Number, color: Color = Ink, weight: FontWeight = FontWeight.Normal,
              serif: Boolean = false, modifier: Modifier = Modifier, maxLines: Int = Int.MAX_VALUE,
              align: TextAlign = TextAlign.Start, spacing: Number = 0, lineH: Float = 1.3f) {
    BasicText(text, modifier, TextStyle(color = color, fontSize = s(size), fontWeight = weight,
        fontFamily = if (serif) Serif else FontFamily.Default, textAlign = align,
        letterSpacing = s(spacing), lineHeight = s(size.toFloat() * lineH)),
        maxLines = maxLines, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun Eyebrow(text: String, color: Color = Rot) =
    T(text.uppercase(Locale.GERMANY), 12, color, FontWeight.SemiBold, spacing = 1.6)

@Composable
private fun Karte(modifier: Modifier = Modifier, bg: Color = Sand, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.clip(RoundedCornerShape(u(14))).background(bg).padding(u(20)), content = content)
}

@Composable
fun App(repo: Repo, cfg: Config, act: MainActivity) {
    BoxWithConstraints(Modifier.fillMaxSize().background(Navy)) {
        val quer = maxWidth > maxHeight
        val uu = if (quer) minOf(maxWidth.value / 1280f, maxHeight.value / 720f)
                 else minOf(maxWidth.value / 720f, maxHeight.value / 1280f)
        CompositionLocalProvider(LocalU provides uu) {
            when (act.modus) {
                0 -> Anzeige(repo, cfg, quer, act.seite, { act.seite += it }, { act.geheimTipp() })
                1 -> PinEingabe(cfg, onOk = { act.modus = 2 }, onAbbruch = { act.modus = 0 })
                else -> Admin(repo, cfg, act)
            }
        }
    }
}

// ====================================================================== Anzeige
@Composable
internal fun Anzeige(repo: Repo, cfg: Config, quer: Boolean, seiteNr: Int, blaettern: (Int) -> Unit, geheim: () -> Unit) {
    var jetzt by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { jetzt = System.currentTimeMillis(); delay(1000L - jetzt % 1000) } }

    // Infokarten seitenweise, automatisch weiter
    val proSeite = 2
    val seiten = maxOf(1, (repo.karten.size + proSeite - 1) / proSeite)
    val seite = ((seiteNr % seiten) + seiten) % seiten
    LaunchedEffect(seiteNr, seiten) { delay(cfg.seiteSek * 1000L); blaettern(1) }

    // gegen Einbrennen: alle 3 Minuten ein paar Pixel verschieben
    val shift = ((jetzt / 180_000) % 5).toInt()
    val dx = listOf(0, 3, -3, 2, -2)[shift]; val dy = listOf(0, 2, -2, -3, 3)[shift]

    Column(
        Modifier.fillMaxSize().offset(u(dx), u(dy)).padding(horizontal = u(36), vertical = u(26))
            .pointerInput(Unit) {
                var summe = 0f
                detectHorizontalDragGestures(onDragEnd = {
                    if (summe < -60) blaettern(1) else if (summe > 60) blaettern(-1); summe = 0f
                }) { _, d -> summe += d }
            }
    ) {
        Kopf(repo.wlan?.gast, jetzt, quer, onUhr = geheim)
        Spacer(Modifier.height(u(20)))
        val karten = repo.karten.drop(seite * proSeite).take(proSeite)
        if (quer) {
            Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(u(20))) {
                WlanKarte(repo.wlan, cfg, Modifier.width(u(360)).fillMaxHeight())
                Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(u(20))) {
                    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(u(20))) {
                        WetterKarte(repo.wetter, Modifier.weight(1f).fillMaxHeight())
                        GezeitenKarte(repo.gezeiten, jetzt, Modifier.weight(1f).fillMaxHeight())
                    }
                    InfoSeite(karten, seite, seiten, Modifier.weight(1f).fillMaxWidth(), nebeneinander = true)
                }
            }
        } else {
            Column(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(u(20))) {
                WlanKarte(repo.wlan, cfg, Modifier.fillMaxWidth(), quer = false)
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(u(20))) {
                    WetterKarte(repo.wetter, Modifier.weight(1f).fillMaxHeight())
                    GezeitenKarte(repo.gezeiten, jetzt, Modifier.weight(1f).fillMaxHeight())
                }
                InfoSeite(karten, seite, seiten, Modifier.weight(1f).fillMaxWidth(), nebeneinander = false)
            }
        }
        Spacer(Modifier.height(u(14)))
        Fuss(repo)
    }
}

@Composable
private fun Kopf(gast: String?, jetzt: Long, quer: Boolean, onUhr: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Logo(u(64))
        Spacer(Modifier.width(u(18)))
        Column(Modifier.weight(1f)) {
            Eyebrow("Haus Elbstrom · Ferienwohnung Nr. 5 · Cuxhaven-Döse", Color(0xFFFFD9B8))
            if (quer) T(if (gast.isNullOrBlank()) "Herzlich willkommen!" else "Herzlich willkommen, $gast!",
                40, Color.White, FontWeight.SemiBold, serif = true, maxLines = 1)
            else {
                T("Herzlich willkommen!", 34, Color.White, FontWeight.SemiBold, serif = true, maxLines = 1)
                if (!gast.isNullOrBlank()) T(gast, 24, Color.White, serif = true, maxLines = 1)
            }
        }
        Column(horizontalAlignment = Alignment.End,
            modifier = Modifier.clickable(remember { MutableInteractionSource() }, null, onClick = onUhr)) {
            T(SimpleDateFormat("HH:mm", Locale.GERMANY).format(Date(jetzt)), if (quer) 52 else 44, Color.White, FontWeight.Light)
            T(SimpleDateFormat(if (quer) "EEEE, d. MMMM" else "EEE, d. MMM", Locale.GERMANY).format(Date(jetzt)), 17, Sand2)
        }
    }
}

/** Logo wie favicon.svg der Webseite: zwei Wellen und rote Sonne. */
@Composable
private fun Logo(size: Dp) {
    androidx.compose.foundation.Canvas(Modifier.size(size).clip(RoundedCornerShape(size * 0.22f)).background(Navy2)) {
        val k = this.size.width / 64f
        fun welle(y: Float, c: Color) {
            val p = androidx.compose.ui.graphics.Path().apply {
                moveTo(10 * k, y * k)
                var x = 10f
                repeat(4) { i ->
                    val up = if (i % 2 == 0) -4f else 4f
                    cubicTo((x + 5) * k, y * k, (x + 5) * k, (y + up) * k, (x + 11) * k, (y + up) * k)
                    x += 11f
                }
            }
            drawPath(p, c, style = androidx.compose.ui.graphics.drawscope.Stroke(4 * k, cap = androidx.compose.ui.graphics.StrokeCap.Round))
        }
        welle(40f, Color.White); welle(50f, SeaHell)
        drawCircle(Rot, 8 * k, androidx.compose.ui.geometry.Offset(44 * k, 20 * k))
    }
}

// ---------------------------------------------------------------------- WLAN
@Composable
private fun WlanKarte(w: Wlan?, cfg: Config, modifier: Modifier, quer: Boolean = true) {
    val ssid = w?.ssid ?: cfg.ssid
    val pw = w?.passwort?.takeIf { w.aktiv }
    val qr = remember(ssid, pw) { pw?.let { runCatching { Qr.bild(Qr.wifiText(ssid, it)) }.getOrNull() } }
    Karte(modifier, bg = Color.White) {
        Eyebrow("WLAN")
        T(if (pw != null) "Einfach scannen und lossurfen" else "Internet in der Wohnung", 22, Navy, FontWeight.SemiBold, serif = true)
        Spacer(Modifier.height(u(12)))
        val text: @Composable ColumnScope.() -> Unit = {
            T("WLAN-Name", 13, Muted)
            T(ssid, 26, Ink, FontWeight.Bold)
            Spacer(Modifier.height(u(10)))
            if (pw != null) {
                T("Passwort", 13, Muted)
                T(pw, 26, Ink, FontWeight.Bold)
            } else {
                T(when {
                    w == null -> "Das Passwort gilt nur für Ihren Aufenthalt und wurde Ihnen von uns mitgeteilt."
                    w.anreise != null && w.ab != null -> "Das WLAN ist ab Ihrem Anreisetag um ${w.ab} Uhr aktiv."
                    else -> "Das WLAN ist während Ihres Aufenthalts aktiv. Das Passwort haben Sie von uns erhalten."
                }, 16, Muted)
            }
        }
        if (quer) {
            if (qr != null) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Image(qr, "WLAN-QR-Code", Modifier.fillMaxHeight().aspectRatio(1f), filterQuality = FilterQuality.None)
                }
                Spacer(Modifier.height(u(12)))
            } else Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { Logo(u(150)) }
            text()
            if (pw != null && w?.abreise != null) {
                Spacer(Modifier.height(u(8)))
                T("Gültig bis ${datum(w.abreise)}, ${w.bis ?: "11:00"} Uhr", 13, Muted)
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (qr != null) {
                    Image(qr, "WLAN-QR-Code", Modifier.size(u(220)), filterQuality = FilterQuality.None)
                    Spacer(Modifier.width(u(20)))
                }
                Column(Modifier.weight(1f), content = text)
            }
        }
    }
}

private fun datum(iso: String): String = runCatching {
    SimpleDateFormat("EEE, d.M.", Locale.GERMANY).format(SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(iso)!!)
}.getOrDefault(iso)

// ---------------------------------------------------------------------- Wetter
private val ICON = mapOf(
    "clear-day" to ("☀" to "sonnig"), "clear-night" to ("☾" to "klar"),
    "partly-cloudy-day" to ("⛅" to "teils bewölkt"), "partly-cloudy-night" to ("☁" to "teils bewölkt"),
    "cloudy" to ("☁" to "bewölkt"), "fog" to ("〰" to "Nebel"), "wind" to ("༄" to "windig"),
    "rain" to ("☂" to "Regen"), "sleet" to ("❄" to "Schneeregen"), "snow" to ("❄" to "Schnee"),
    "hail" to ("❄" to "Hagel"), "thunderstorm" to ("⚡" to "Gewitter"))

private fun bft(kmh: Double): Int { val g = intArrayOf(1, 6, 12, 20, 29, 39, 50, 62, 75, 89, 103, 118); return g.indexOfFirst { kmh < it }.let { if (it < 0) 12 else it } }
private fun richtung(gr: Double?) = gr?.let { arrayOf("N", "NO", "O", "SO", "S", "SW", "W", "NW")[((it / 45).roundToInt()) % 8] + " " } ?: ""
private fun grad(x: Double?) = x?.roundToInt()?.toString() ?: "–"

@Composable
private fun WetterKarte(w: Wetter?, modifier: Modifier) {
    Karte(modifier) {
        Eyebrow("Wetter in Döse")
        if (w == null) { T("Wird geladen …", 18, Muted); return@Karte }
        val i = ICON[w.icon] ?: ("" to "")
        Row(verticalAlignment = Alignment.CenterVertically) {
            T(i.first, 44, Sea)
            Spacer(Modifier.width(u(10)))
            T("${grad(w.temp)} °C", 44, Navy, FontWeight.SemiBold, serif = true)
            Spacer(Modifier.width(u(14)))
            Column {
                T(i.second, 19, Ink, maxLines = 1)
                if (w.wind != null) T("Wind ${richtung(w.richtung)}${bft(w.wind)} Bft", 17, Muted, maxLines = 1)
            }
        }
        Spacer(Modifier.height(u(8)))
        listOf("Heute" to w.heute, "Morgen" to w.morgen).forEach { (name, d) ->
            if (d != null) {
                val ic = ICON[d.icon]?.first ?: ""
                T(buildString {
                    append("$name: $ic ${grad(d.min)} bis ${grad(d.max)} °C")
                    if (d.regen != null) append(" · Regen ${d.regen} %")
                }, 18, Ink, maxLines = 1)
            }
        }
    }
}

// ---------------------------------------------------------------------- Gezeiten
@Composable
private fun GezeitenKarte(g: Gezeiten?, jetzt: Long, modifier: Modifier) {
    Karte(modifier) {
        Eyebrow("Pegel Cuxhaven")
        if (g == null) { T("Wird geladen …", 18, Muted); return@Karte }
        Row(verticalAlignment = Alignment.Bottom) {
            T(if (g.steigt) "Flut" else "Ebbe", 40, Navy, FontWeight.SemiBold, serif = true)
            Spacer(Modifier.width(u(14)))
            T(if (g.steigt) "das Wasser steigt ↑" else "das Wasser fällt ↓", 19, Muted, maxLines = 1, modifier = Modifier.padding(bottom = u(7)))
        }
        Spacer(Modifier.height(u(8)))
        // die beiden naechsten Ereignisse in zeitlicher Reihenfolge
        listOfNotNull(g.naechsteHW?.let { "Hochwasser" to it }, g.naechsteNW?.let { "Niedrigwasser" to it })
            .sortedBy { it.second }.forEach { (n, t) -> T("$n: ca. ${wann(t, jetzt)}", 18, Ink, maxLines = 1) }
        T("geschätzt · verbindlich ist der Tidekalender", 12, Muted)
    }
}

private fun wann(ms: Long, jetzt: Long): String {
    val t = (ms / 300_000.0).roundToInt() * 300_000L
    val f = SimpleDateFormat("yyyyMMdd", Locale.US)
    val tag = when (f.format(Date(t))) {
        f.format(Date(jetzt)) -> "heute"
        f.format(Date(jetzt + 86_400_000)) -> "morgen"
        else -> SimpleDateFormat("EEE", Locale.GERMANY).format(Date(t))
    }
    return "$tag ${SimpleDateFormat("HH:mm", Locale.GERMANY).format(Date(t))} Uhr"
}

// ---------------------------------------------------------------------- Gaestemappe
@Composable
private fun InfoSeite(karten: List<Karte>, seite: Int, seiten: Int, modifier: Modifier, nebeneinander: Boolean) {
    Column(modifier) {
        AnimatedContent(seite to karten, Modifier.weight(1f).fillMaxWidth(), label = "info",
            transitionSpec = { fadeIn() togetherWith fadeOut() }) { (_, ks) ->
            val inhalt: @Composable (Karte, Modifier) -> Unit = { k, m ->
                Karte(m, bg = Sand2.copy(alpha = 0.97f)) {
                    Eyebrow("Gut zu wissen")
                    T(k.titel, 28, Navy, FontWeight.SemiBold, serif = true)
                    Spacer(Modifier.height(u(10)))
                    T(k.text, 21, Ink, lineH = 1.45f, modifier = Modifier.weight(1f, fill = false))
                }
            }
            if (nebeneinander) Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(u(20))) {
                ks.forEach { inhalt(it, Modifier.weight(1f).fillMaxHeight()) }
                if (ks.size == 1) Spacer(Modifier.weight(1f))
            } else Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(u(20))) {
                ks.forEach { inhalt(it, Modifier.weight(1f).fillMaxWidth()) }
                if (ks.size == 1) Spacer(Modifier.weight(1f))
            }
        }
        if (seiten > 1) {
            Spacer(Modifier.height(u(10)))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                repeat(seiten) { i ->
                    Box(Modifier.padding(horizontal = u(4)).size(u(9)).clip(CircleShape)
                        .background(if (i == seite) Color.White else Color.White.copy(alpha = 0.3f)))
                }
            }
        }
    }
}

@Composable
private fun Fuss(repo: Repo) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        T("Wir wünschen Ihnen einen schönen Aufenthalt an der Nordsee!", 16, Sand2, modifier = Modifier.weight(1f))
        if (repo.fehler.isNotEmpty()) T("● offline", 13, Color(0xFFFFB4A2))
    }
}

// ====================================================================== PIN
@Composable
private fun PinEingabe(cfg: Config, onOk: () -> Unit, onAbbruch: () -> Unit) {
    var pin by remember { mutableStateOf("") }
    var falsch by remember { mutableStateOf(false) }
    val erster = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { erster.requestFocus() } }
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        T("Verwaltung – PIN eingeben", 28, Color.White, FontWeight.SemiBold, serif = true)
        Spacer(Modifier.height(u(12)))
        T(if (falsch) "Falsche PIN" else "•".repeat(pin.length).ifEmpty { " " }, 32, if (falsch) Color(0xFFFFB4A2) else Color.White)
        Spacer(Modifier.height(u(16)))
        val tasten = listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf("✕", "0", "OK"))
        tasten.forEachIndexed { zi, zeile ->
            Row {
                zeile.forEachIndexed { si, t ->
                    Knopf(t, Modifier.padding(u(6)).width(u(96)),
                        fr = if (zi == 0 && si == 0) erster else null) {
                        falsch = false
                        when (t) {
                            "✕" -> if (pin.isEmpty()) onAbbruch() else pin = pin.dropLast(1)
                            "OK" -> if (pin == cfg.pin) onOk() else { falsch = true; pin = "" }
                            else -> if (pin.length < 12) pin += t
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(u(12)))
        T("Zurück = abbrechen", 14, Sand2)
    }
}

@Composable
private fun Knopf(text: String, modifier: Modifier = Modifier, fr: FocusRequester? = null, aktiv: Boolean = true, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    val fokus by src.collectIsFocusedAsState()
    Box(
        modifier.let { if (fr != null) it.focusRequester(fr) else it }
            .clip(RoundedCornerShape(u(10)))
            .background(if (fokus) Sand else Navy2)
            .border(u(2), if (fokus) Rot else Color.Transparent, RoundedCornerShape(u(10)))
            .clickable(src, null, enabled = aktiv, onClick = onClick)
            .padding(horizontal = u(16), vertical = u(12)),
        contentAlignment = Alignment.Center
    ) { T(text, 18, if (fokus) Navy else Color.White, FontWeight.SemiBold, align = TextAlign.Center) }
}

// ====================================================================== Admin
@Composable
private fun Admin(repo: Repo, cfg: Config, act: MainActivity) {
    val ctx = LocalContext.current
    var wlanUrl by remember { mutableStateOf(cfg.wlanUrl) }
    var mappe by remember { mutableStateOf(cfg.mappeUrl) }
    var heute by remember { mutableStateOf(cfg.heuteUrl) }
    var ssid by remember { mutableStateOf(cfg.ssid) }
    var pin by remember { mutableStateOf(cfg.pin) }
    var sek by remember { mutableStateOf(cfg.seiteSek.toString()) }
    var ownerFrage by remember { mutableStateOf(false) }
    val erster = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { erster.requestFocus() } }

    fun speichern() {
        cfg.wlanUrl = wlanUrl; cfg.mappeUrl = mappe; cfg.heuteUrl = heute; cfg.ssid = ssid; cfg.pin = pin
        sek.toIntOrNull()?.let { cfg.seiteSek = it }
        act.neuLaden()
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(u(36))) {
        T("Verwaltung", 32, Color.White, FontWeight.SemiBold, serif = true)
        val owner = Kiosk.istOwner(ctx)
        T("Version ${BuildConfig.VERSION_NAME} · Device Owner: ${if (owner) "ja" else "nein"} · Kiosk: ${if (owner && !act.kioskPause) "an" else "aus"} · IP ${ip(ctx)}", 15, Sand2)
        Spacer(Modifier.height(u(16)))
        Row(horizontalArrangement = Arrangement.spacedBy(u(10))) {
            Knopf("Speichern & zurück", fr = erster) { speichern(); act.modus = 0 }
            Knopf("Neu laden") { speichern() }
            Knopf("Android-Einstellungen (WLAN)") { speichern(); act.einstellungenOeffnen() }
        }
        Spacer(Modifier.height(u(10)))
        Row(horizontalArrangement = Arrangement.spacedBy(u(10))) {
            if (act.kioskPause) Knopf("Kiosk wieder an") { act.kioskWieder() }
            else Knopf("Kiosk beenden (bis Neustart)") { act.kioskBeenden() }
            if (owner) Knopf(if (ownerFrage) "Wirklich? Nochmal drücken" else "Device Owner entfernen") {
                if (ownerFrage) { act.ownerEntfernen(); ownerFrage = false } else ownerFrage = true
            }
        }
        Spacer(Modifier.height(u(20)))
        Feld("WLAN-Daten (gaeste_wlan.py): http://<LXC-IP>:8080/tv/<tv_token>.json – leer = nur WLAN-Name", wlanUrl) { wlanUrl = it }
        Feld("WLAN-Name, falls keine WLAN-Daten", ssid) { ssid = it }
        Feld("Gästemappe", mappe) { mappe = it }
        Feld("Wetter & Pegel (heute.php)", heute) { heute = it }
        Feld("PIN für dieses Menü", pin) { pin = it }
        Feld("Sekunden pro Infoseite", sek) { sek = it }
        Spacer(Modifier.height(u(16)))
        T("Abruf", 20, Color.White, FontWeight.SemiBold)
        val f = SimpleDateFormat("dd.MM. HH:mm", Locale.GERMANY)
        listOf("mappe" to "Gästemappe", "heute" to "Wetter/Pegel", "wlan" to "WLAN").forEach { (k, n) ->
            val st = repo.stand[k]?.let { f.format(Date(it)) } ?: "–"
            T("$n: zuletzt OK $st${repo.fehler[k]?.let { "  ·  Fehler: $it" } ?: ""}", 15,
                if (repo.fehler.containsKey(k)) Color(0xFFFFB4A2) else Sand2)
        }
        repo.wlan?.let { T("WLAN: ${if (it.aktiv) "aktiv" else "aus"} · ${it.ssid} · Anreise ${it.anreise ?: it.naechsteAnreise ?: "–"}", 15, Sand2) }
    }
}

@Composable
private fun Feld(label: String, wert: String, onChange: (String) -> Unit) {
    val src = remember { MutableInteractionSource() }
    val fokus by src.collectIsFocusedAsState()
    Column(Modifier.padding(vertical = u(6))) {
        T(label, 14, Sand2)
        BasicTextField(wert, onChange, singleLine = true, interactionSource = src,
            textStyle = TextStyle(color = Ink, fontSize = s(18)), cursorBrush = SolidColor(Rot),
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(u(8))).background(if (fokus) Color.White else Sand2)
                .border(u(2), if (fokus) Rot else Color.Transparent, RoundedCornerShape(u(8))).padding(u(10)))
    }
}

@Suppress("DEPRECATION")
private fun ip(ctx: android.content.Context): String = runCatching {
    java.net.NetworkInterface.getNetworkInterfaces().toList().flatMap { it.inetAddresses.toList() }
        .firstOrNull { !it.isLoopbackAddress && it is java.net.Inet4Address }?.hostAddress
}.getOrNull() ?: "–"
