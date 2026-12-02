package de.pagurus.tv

import android.content.Context
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

// ---------- Farben ----------
private val BG = Color(0xFF0F1418)
private val CARD = Color(0xFF1A2228)
private val CARD_F = Color(0xFF24313A)
private val TXT = Color(0xFFECEFF1)
private val DIM = Color(0xFF8A9AA5)
private val GREEN = Color(0xFF4CC38A)
private val BLUE = Color(0xFF4EA8F0)
private val YELLOW = Color(0xFFF0B429)
private val RED = Color(0xFFEF5350)

class Prefs(ctx: Context) {
    private val p = ctx.getSharedPreferences("pagurus", Context.MODE_PRIVATE)
    var url: String
        get() = p.getString("url", "http://192.168.4.102:8080")!!
        set(v) = p.edit().putString("url", v).apply()
    var user: String
        get() = p.getString("user", "admin")!!
        set(v) = p.edit().putString("user", v).apply()
    var token: String?
        get() = p.getString("token", null)
        set(v) = p.edit().putString("token", v).apply()
    var keepOn: Boolean
        get() = p.getBoolean("keepOn", true)
        set(v) = p.edit().putBoolean("keepOn", v).apply()
    var allowSwitch: Boolean
        get() = p.getBoolean("allowSwitch", false)
        set(v) = p.edit().putBoolean("allowSwitch", v).apply()
    /** Auswahl der Schalt-App: null = noch nicht gewaehlt (automatisch) */
    var selection: Set<String>?
        get() = if (p.contains("sel")) p.getStringSet("sel", emptySet())!!.toSet() else null
        set(v) = if (v == null) p.edit().remove("sel").apply() else p.edit().putStringSet("sel", v).apply()
    var tab: Int
        get() = p.getInt("tab", 0)
        set(v) = p.edit().putInt("tab", v).apply()
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = Prefs(this)
        applyKeepOn(prefs.keepOn)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(background = BG, surface = BG, onSurface = TXT, primary = GREEN)) {
                Box(Modifier.fillMaxSize().background(BG)) { App(prefs) { applyKeepOn(it) } }
            }
        }
    }

    private fun applyKeepOn(on: Boolean) {
        if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
}

@Composable
fun App(prefs: Prefs, onKeepOn: (Boolean) -> Unit) {
    var settings by remember { mutableStateOf(prefs.token == null) }
    var devices by remember { mutableStateOf<List<Device>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var updated by remember { mutableStateOf(0L) }
    var reload by remember { mutableStateOf(0) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(settings, reload) {
        if (settings) return@LaunchedEffect
        while (true) {
            try {
                devices = Api(prefs.url, prefs.token).devices()
                error = null
                updated = System.currentTimeMillis()
            } catch (e: AuthException) {
                error = "Anmeldung abgelaufen"
                settings = true
                return@LaunchedEffect
            } catch (e: Exception) {
                error = e.message ?: e.javaClass.simpleName
            }
            delay(if (BuildConfig.CONTROL && devices?.any { it.moving } == true) 1500 else if (BuildConfig.CONTROL) 3000 else 5000)
        }
    }

    var picker by remember { mutableStateOf(false) }
    val refresh: () -> Unit = {
        scope.launch {
            runCatching { devices = Api(prefs.url, prefs.token).devices(); updated = System.currentTimeMillis() }
        }
    }
    val act: (suspend (Api) -> Unit) -> Unit = { f ->
        scope.launch {
            try {
                val api = Api(prefs.url, prefs.token)
                f(api)
                delay(700)
                devices = api.devices()
                updated = System.currentTimeMillis()
            } catch (e: Exception) {
                error = e.message ?: e.javaClass.simpleName
            }
        }
    }

    if (settings) {
        BackHandler(enabled = prefs.token != null) { settings = false }
        SettingsScreen(prefs, error, onKeepOn, onPick = if (BuildConfig.CONTROL && devices != null) ({ settings = false; picker = true }) else null) {
            error = null; settings = false; reload++
        }
    } else if (picker && devices != null) {
        BackHandler { picker = false }
        PickerScreen(prefs, devices!!) { picker = false }
    } else if (BuildConfig.CONTROL) {
        ControlScreen(prefs, devices, error, updated, onSettings = { settings = true }, act = act)
    } else {
        MainScreen(
            prefs, devices, error, updated,
            onSettings = { settings = true },
            onToggle = { d -> act { it.toggle(d.id) } },
        )
    }
}

// ======================= Hauptansicht =======================
@Composable
fun MainScreen(
    prefs: Prefs, devices: List<Device>?, error: String?, updated: Long,
    onSettings: () -> Unit, onToggle: (Device) -> Unit,
) {
    var tab by remember { mutableStateOf(prefs.tab.coerceIn(0, 1)) }
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(1000) } }

    Column(Modifier.fillMaxSize().padding(horizontal = 48.dp, vertical = 24.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Pagurus", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = TXT)
            Spacer(Modifier.width(32.dp))
            TabRow(selectedTabIndex = tab) {
                listOf("Räume", "Temperaturen").forEachIndexed { i, t ->
                    Tab(selected = tab == i, onFocus = { tab = i; prefs.tab = i }) {
                        Text(t, fontSize = 18.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            val st = when {
                error != null -> "⚠ " + error
                updated > 0 -> "aktualisiert " + SimpleDateFormat("HH:mm:ss", Locale.GERMANY).format(Date(updated))
                else -> "verbinde …"
            }
            Text(st, color = if (error != null) RED else DIM, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 420.dp))
            Spacer(Modifier.width(20.dp))
            Text(SimpleDateFormat("HH:mm", Locale.GERMANY).format(Date(now)), fontSize = 28.sp, color = TXT)
            Spacer(Modifier.width(16.dp))
            OutlinedButton(onClick = onSettings) { Text("⚙", fontSize = 18.sp) }
        }
        Spacer(Modifier.height(16.dp))
        val list = devices
        if (list == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(error ?: "Lade Geräte …", color = DIM, fontSize = 22.sp)
            }
        } else if (tab == 0) {
            RoomsGrid(list.filter { !it.hiddenInList }, prefs.allowSwitch, onToggle)
        } else {
            TempGrid(list.filter { it.temperature != null && !it.hiddenInList })
        }
    }
}

@Composable
fun RoomsGrid(list: List<Device>, allowSwitch: Boolean, onToggle: (Device) -> Unit) {
    val groups = list.groupBy { it.room }.toSortedMap(compareBy<String> { it.isEmpty() }.thenBy { it.lowercase() })
    LazyVerticalStaggeredGrid(
        columns = StaggeredGridCells.Adaptive(400.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalItemSpacing = 16.dp,
        contentPadding = PaddingValues(bottom = 32.dp, top = 4.dp),
    ) {
        groups.forEach { (room, devs) ->
            item(key = "r:$room") { RoomPanel(room, devs, allowSwitch, onToggle) }
        }
    }
}

@Composable
fun RoomPanel(room: String, devs: List<Device>, allowSwitch: Boolean, onToggle: (Device) -> Unit) {
    Column(Modifier.fillMaxWidth().background(CARD, RoundedCornerShape(16.dp)).padding(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 8.dp, end = 8.dp, top = 4.dp, bottom = 6.dp)) {
            Text(room.ifEmpty { "Ohne Raum" }, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = TXT,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            val temps = devs.mapNotNull { it.temperature }
            if (temps.isNotEmpty()) Text(temps.joinToString(" / ") { t1(it) + " °C" }, fontSize = 20.sp, color = BLUE)
        }
        devs.forEach { d ->
            DeviceRow(d, d.name, allowSwitch, onToggle)
            d.channels.forEach { c -> DeviceRow(c, "   " + chName(c, d), allowSwitch, onToggle, sub = true) }
        }
    }
}

@Composable
fun DeviceRow(d: Device, title: String, allowSwitch: Boolean, onToggle: (Device) -> Unit, sub: Boolean = false) {
    val (state, color) = if (d.channels.isNotEmpty()) (d.chLabel + ": " + stateOf(d).first) to stateOf(d).second else stateOf(d)
    val canToggle = allowSwitch && d.online && !d.locked && d.hasOutput && !d.status.optBoolean("meter_only")
    Surface(
        onClick = { if (canToggle) onToggle(d) },
        modifier = Modifier.fillMaxWidth(),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(10.dp)),
        colors = ClickableSurfaceDefaults.colors(containerColor = Color.Transparent, focusedContainerColor = CARD_F,
            contentColor = TXT, focusedContentColor = TXT),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.02f),
        border = ClickableSurfaceDefaults.border(focusedBorder = Border(BorderStroke(2.dp, if (canToggle) GREEN else CARD_F))),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 8.dp, vertical = if (sub) 4.dp else 7.dp)) {
            if (!sub) Box(Modifier.size(9.dp).background(if (d.online) GREEN else RED, CircleShape)) else Spacer(Modifier.width(9.dp))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(title + if (d.locked) " 🔒" else "", fontSize = if (sub) 14.sp else 16.sp, color = if (sub) DIM else TXT,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                val vals = valuesOf(d)
                if (vals.isNotEmpty()) Text(vals, fontSize = 13.sp, color = DIM, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (state.isNotEmpty()) {
                Spacer(Modifier.width(10.dp))
                Text(state, fontSize = if (sub) 14.sp else 17.sp, fontWeight = FontWeight.Bold, color = color, maxLines = 1,
                    modifier = Modifier.widthIn(max = 190.dp), overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
fun TempGrid(list: List<Device>) {
    if (list.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("Keine Temperaturfühler gefunden", color = DIM, fontSize = 22.sp) }
        return
    }
    val sorted = list.sortedWith(compareBy<Device> { it.room.isEmpty() }.thenBy { it.room.lowercase() }.thenBy { it.name.lowercase() })
    LazyVerticalGrid(
        columns = GridCells.Adaptive(250.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        contentPadding = PaddingValues(bottom = 32.dp, top = 4.dp),
    ) {
        items(sorted, key = { it.id }) { d ->
            val t = d.temperature!!
            val col = when { t < 16 -> BLUE; t < 19 -> Color(0xFF7FC8F8); t <= 23.5 -> GREEN; t <= 26 -> YELLOW; else -> RED }
            Card(
                onClick = {},
                modifier = Modifier.fillMaxWidth().height(190.dp),
                shape = CardDefaults.shape(RoundedCornerShape(14.dp)),
                colors = CardDefaults.colors(containerColor = CARD, focusedContainerColor = CARD_F),
                scale = CardDefaults.scale(focusedScale = 1.04f),
            ) {
                Column(Modifier.fillMaxSize().padding(16.dp)) {
                    Text(d.room.ifEmpty { "Ohne Raum" }, fontSize = 14.sp, color = DIM, maxLines = 1)
                    Text(d.name, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = TXT, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.weight(1f))
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(t1(t), fontSize = 52.sp, fontWeight = FontWeight.Bold, color = if (d.online || d.isSensor) col else DIM)
                        Text(" °C", fontSize = 22.sp, color = DIM, modifier = Modifier.padding(bottom = 8.dp))
                        Spacer(Modifier.weight(1f))
                        d.humidity?.let { Text("${it.roundToInt()} %", fontSize = 24.sp, color = BLUE, modifier = Modifier.padding(bottom = 6.dp)) }
                    }
                    val extra = buildList {
                        if (d.isClimate) {
                            d.num(d.status, "target_C")?.let { add("Soll " + t1(it) + " °C") }
                            d.num(d.status, "outdoor_C")?.let { add("außen " + t1(it) + " °C") }
                        }
                        d.battery?.let { add("Batterie ${it.roundToInt()} %") }
                        if (d.isSensor) add(ago(d.lastSeen))
                        else if (!d.online) add("offline")
                    }
                    Text(extra.joinToString(" · "), fontSize = 13.sp, color = DIM, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

// ---------- Texte ----------
private val CLM = mapOf("cool" to "Kühlen", "heat" to "Heizen", "dry" to "Entfeuchten", "fan" to "Lüften", "auto" to "Automatik", "off" to "Aus")
private val CVS = mapOf("open" to "offen", "closed" to "geschlossen", "opening" to "öffnet …", "closing" to "schließt …",
    "stopped" to "angehalten", "calibrating" to "kalibriert …")

fun t1(v: Double) = String.format(Locale.GERMANY, "%.1f", v)

fun ago(ts: Double): String {
    if (ts <= 0) return "nie"
    val s = (System.currentTimeMillis() / 1000.0 - ts).toLong()
    return when {
        s < 90 -> "gerade eben"
        s < 3600 -> "vor ${s / 60} min"
        s < 86400 -> "vor ${s / 3600} h"
        else -> "vor ${s / 86400} d"
    }
}

fun chName(c: Device, b: Device): String {
    val p = b.name + " · "
    return if (c.name.startsWith(p)) c.name.substring(p.length) else c.name
}

fun stateOf(d: Device): Pair<String, Color> {
    val s = d.status
    return when {
        d.isCover -> {
            val pos = d.num(s, "current_pos")
            (CVS[s.optString("state")] ?: s.optString("state", "–")) + (pos?.let { " · ${it.roundToInt()} %" } ?: "") to BLUE
        }
        d.isClimate -> {
            if (s.has("link") && !s.optBoolean("link", true)) "keine Verbindung" to RED
            else {
                val m = s.optString("mode")
                val tgt = d.num(s, "target_C")
                (CLM[m] ?: m.ifEmpty { "–" }) + (tgt?.let { " · " + t1(it) + " °C" } ?: "") to if (m == "off" || m.isEmpty()) DIM else BLUE
            }
        }
        d.isLock -> s.optString("state_txt", "–") to when (s.optInt("state")) { 1 -> GREEN; 3, 5, 6 -> YELLOW; 254 -> RED; else -> TXT }
        d.isFan -> (if (s.has("output")) (if (s.optBoolean("output")) "Stufe " + s.optInt("speed") else "AUS") else "Ventilator") to
            if (s.optBoolean("output")) GREEN else DIM
        s.optBoolean("meter_only") && !s.optBoolean("output") -> "AUSGELÖST" to RED
        d.hasOutput -> {
            val on = s.optBoolean("output")
            val bri = if (on && s.has("brightness")) " · ${s.optInt("brightness")} %" else ""
            (if (on) "AN$bri" else "AUS") to if (on) GREEN else DIM
        }
        else -> "" to TXT
    }
}

fun valuesOf(d: Device): String {
    val s = d.status
    val out = mutableListOf<String>()
    d.power?.let { out += String.format(Locale.GERMANY, "%.1f W", it) }
    if (d.hasPower || d.meter != null) {
        val wh = if (d.channels.isNotEmpty()) (listOf(d) + d.channels).sumOf { it.todayWh } else d.meter?.optDouble("today_wh") ?: d.todayWh
        out += if (wh >= 1000) String.format(Locale.GERMANY, "heute %.2f kWh", wh / 1000) else "heute ${wh.roundToInt()} Wh"
    }
    if (!d.isClimate) d.temperature?.let { out += t1(it) + " °C" }
    if (d.isClimate) {
        d.num(s, "current_C")?.let { out += "Raum " + t1(it) + " °C" }
        d.num(s, "outdoor_C")?.let { out += "außen " + t1(it) + " °C" }
    }
    d.humidity?.let { out += "${it.roundToInt()} %rF" }
    d.num(s, "lux")?.let { out += "${it.roundToInt()} lx" }
    if (s.has("contact") && !s.isNull("contact")) out += if (s.optBoolean("contact")) "offen" else "zu"
    if (s.has("motion") && !s.isNull("motion")) out += if (s.optBoolean("motion")) "Bewegung" else "ruhig"
    if (s.has("moisture") && !s.isNull("moisture")) out += if (s.optBoolean("moisture")) "NASS" else "trocken"
    d.battery?.let { out += "Batt. ${it.roundToInt()} %" }
    if (d.isSensor) out += ago(d.lastSeen)
    if (!d.online && !d.isSensor) out.add(0, "offline")
    return out.joinToString(" · ")
}

// ======================= Einstellungen =======================
@Composable
fun SettingsScreen(prefs: Prefs, initialError: String?, onKeepOn: (Boolean) -> Unit, onPick: (() -> Unit)?, onDone: () -> Unit) {
    var url by remember { mutableStateOf(prefs.url) }
    var user by remember { mutableStateOf(prefs.user) }
    var pw by remember { mutableStateOf("") }
    var keepOn by remember { mutableStateOf(prefs.keepOn) }
    var allowSw by remember { mutableStateOf(prefs.allowSwitch) }
    var msg by remember { mutableStateOf(initialError) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(Modifier.width(560.dp)) {
            Text(if (BuildConfig.CONTROL) "Pagurus Licht & Rollos" else "Pagurus Cloud verbinden", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = TXT)
            Spacer(Modifier.height(20.dp))
            Field("Adresse", url, { url = it }, KeyboardType.Uri, Modifier.focusRequester(first))
            Field("Benutzer", user, { user = it })
            Field("Passwort", pw, { pw = it }, KeyboardType.Password, password = true)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick = { keepOn = !keepOn; prefs.keepOn = keepOn; onKeepOn(keepOn) }) {
                    Text("Bildschirm anlassen: " + if (keepOn) "an" else "aus")
                }
                if (!BuildConfig.CONTROL) OutlinedButton(onClick = { allowSw = !allowSw; prefs.allowSwitch = allowSw }) {
                    Text("Schalten mit OK: " + if (allowSw) "an" else "aus")
                }
                if (onPick != null) OutlinedButton(onClick = onPick) { Text("Geräte auswählen …") }
            }
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(enabled = !busy, onClick = {
                    busy = true; msg = "Verbinde …"
                    scope.launch {
                        try {
                            val tok = Api(url, null).login(user.trim(), pw)
                            Api(url, tok).devices()                 // Probe
                            prefs.url = url.trim(); prefs.user = user.trim(); prefs.token = tok
                            msg = null
                            onDone()
                        } catch (e: Exception) {
                            msg = "Fehler: " + (e.message ?: e.javaClass.simpleName)
                        } finally {
                            busy = false
                        }
                    }
                }) { Text("Anmelden") }
                if (prefs.token != null) OutlinedButton(onClick = onDone) { Text("Zurück") }
            }
            msg?.let { Spacer(Modifier.height(12.dp)); Text(it, color = if (it.startsWith("Fehler") || it.contains("abgelaufen")) RED else DIM, fontSize = 16.sp) }
            Spacer(Modifier.height(20.dp))
            Text("Version ${BuildConfig.VERSION_NAME}", color = DIM, fontSize = 12.sp)
        }
    }
}

@Composable
fun Field(
    label: String, value: String, onChange: (String) -> Unit,
    type: KeyboardType = KeyboardType.Text, modifier: Modifier = Modifier, password: Boolean = false,
) {
    var focused by remember { mutableStateOf(false) }
    Text(label, color = DIM, fontSize = 14.sp)
    BasicTextField(
        value = value, onValueChange = onChange, singleLine = true,
        textStyle = TextStyle(color = TXT, fontSize = 20.sp),
        cursorBrush = SolidColor(GREEN),
        keyboardOptions = KeyboardOptions(keyboardType = type, imeAction = ImeAction.Next),
        visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
        modifier = modifier.fillMaxWidth().padding(top = 4.dp, bottom = 14.dp)
            .onFocusChanged { focused = it.isFocused }
            .background(CARD, RoundedCornerShape(10.dp))
            .border(2.dp, if (focused) GREEN else CARD_F, RoundedCornerShape(10.dp))
            .padding(horizontal = 14.dp, vertical = 12.dp),
    )
}
