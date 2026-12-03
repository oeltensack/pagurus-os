package de.pagurus.tv

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val BG2 = Color(0xFF1A2228)
private val FOC = Color(0xFF24313A)
private val TX = Color(0xFFECEFF1)
private val DM = Color(0xFF8A9AA5)
private val LAMP = Color(0xFFFFC940)
private val BL = Color(0xFF4EA8F0)
private val RD = Color(0xFFEF5350)

/** Namensanfang der Zeitplaene „Rollos nach Sonne“ (in der Cloud) */
private const val SUN = "TV-Sonne"
private val SCENE_SORT = listOf("Film", "Abend", "Aus")
private fun sceneIcon(n: String) = when {
    n.contains("film", true) || n.contains("kino", true) -> "🎬 "
    n.contains("abend", true) -> "🌙 "
    n.equals("aus", true) -> "⏻ "
    n.contains("morgen", true) -> "☀ "
    else -> ""
}

private val LIGHT_NAME = Regex("licht|lampe|leuchte|led|spot|strahler|beleuchtung|light|lamp|deckenl|stehl|nachtl|dimm", RegexOption.IGNORE_CASE)

/** Was die Schalt-App zeigt: Rollos immer, Licht = Dimmer/Lampen oder Name passt – bzw. eigene Auswahl. */
fun lightCandidate(d: Device) = d.switchable || d.isLight
fun defaultPick(d: Device) = d.isCover || d.isPush || d.isLight || (d.switchable && LIGHT_NAME.containsMatchIn(d.name))
fun picked(prefs: Prefs, d: Device): Boolean = prefs.selection?.contains(d.id) ?: defaultPick(d)

/** Alle Geraete inkl. zusammengefasster Kanaele als flache Liste. */
fun flat(list: List<Device>): List<Device> =
    list.filter { !it.meter_hiddenOnly() }.flatMap { if (it.channels.isEmpty()) listOf(it) else listOf(it) + it.channels }
        .distinctBy { it.id }

private fun Device.meter_hiddenOnly() = j.optBoolean("meter_hidden")

@Composable
fun ControlScreen(
    prefs: Prefs, devices: List<Device>?, error: String?, updated: Long,
    onSettings: () -> Unit, act: (suspend (Api) -> Unit) -> Unit,
) {
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(1000) } }
    val shown = devices?.let { l -> flat(l).filter { (it.isCover || lightCandidate(it)) && picked(prefs, it) } }
    val scope = rememberCoroutineScope()

    // Szenen und Sonnen-Zeitplaene aus der Cloud
    var scenes by remember { mutableStateOf<List<Scene>>(emptyList()) }
    var sun by remember { mutableStateOf<List<org.json.JSONObject>>(emptyList()) }
    var reloadMeta by remember { mutableStateOf(0) }
    var note by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    LaunchedEffect(reloadMeta) {
        while (true) {
            runCatching {
                val api = Api(prefs.url, prefs.token)
                scenes = api.scenes()
                sun = api.schedules().filter { it.optString("name").startsWith(SUN) }
            }
            delay(60_000)
        }
    }
    LaunchedEffect(note) { if (note != null) { delay(8000); note = null } }
    val runApi: (suspend (Api) -> String?) -> Unit = { f ->
        scope.launch {
            note = try { f(Api(prefs.url, prefs.token)) } catch (e: Exception) { "Fehler: " + (e.message ?: e.javaClass.simpleName) }
            reloadMeta++
        }
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 48.dp, vertical = 24.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Licht & Rollos", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = TX)
            Spacer(Modifier.width(24.dp))
            val lightsOn = shown?.filter { !it.isCover && !it.isPush && it.on == true && it.online && !it.locked }.orEmpty()
            if (lightsOn.isNotEmpty()) SmallBtn("Alle Lichter aus (${lightsOn.size})") { act { a -> lightsOn.forEach { a.setOn(it.id, false) } } }
            Spacer(Modifier.width(8.dp))
            val covers = shown?.filter { it.isCover && it.online && !it.locked }.orEmpty()
            if (covers.isNotEmpty()) SmallBtn("☀ Rollos nach Sonne: " + if (sun.isNotEmpty()) "an" else "aus") {
                if (sun.isNotEmpty()) runApi { a -> sun.forEach { a.deleteSchedule(it.optInt("id")) }; "Rollos nach Sonne aus" }
                else runApi { a ->
                    covers.forEach {
                        a.saveSchedule("$SUN ▲ ${it.name}", "sunrise", "dev:${it.id}", "on")
                        a.saveSchedule("$SUN ▼ ${it.name}", "sunset", "dev:${it.id}", "off")
                    }
                    val t = a.schedules().filter { s -> s.optString("name").startsWith(SUN) }
                    val up = t.firstOrNull { s -> s.optString("time") == "sunrise" }?.optString("today")?.takeIf { s -> s.isNotEmpty() && s != "null" }
                    val dn = t.firstOrNull { s -> s.optString("time") == "sunset" }?.optString("today")?.takeIf { s -> s.isNotEmpty() && s != "null" }
                    if (up == null) "Angelegt – aber in der Cloud fehlt der Standort (Einstellungen → Standort), sonst fahren die Rollos nicht"
                    else "${covers.size} Rollos: auf $up, zu $dn"
                }
            }
            Spacer(Modifier.weight(1f))
            Text(
                when {
                    error != null -> "⚠ $error"
                    updated > 0 -> "aktualisiert " + SimpleDateFormat("HH:mm:ss", Locale.GERMANY).format(Date(updated))
                    else -> "verbinde …"
                },
                color = if (error != null) RD else DM, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 420.dp),
            )
            Spacer(Modifier.width(20.dp))
            Text(SimpleDateFormat("HH:mm", Locale.GERMANY).format(Date(now)), fontSize = 28.sp, color = TX)
            Spacer(Modifier.width(16.dp))
            OutlinedButton(onClick = onSettings) { Text("⚙", fontSize = 18.sp) }
        }
        Spacer(Modifier.height(10.dp))
        // Szenen: Cloud-Szenen + „Aus“, Zustand speichern als Szene
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Szenen", fontSize = 15.sp, color = DM)
            Spacer(Modifier.width(12.dp))
            if (saving) {
                Text("Jetzigen Zustand speichern als:", fontSize = 15.sp, color = TX)
                Spacer(Modifier.width(10.dp))
                (listOf("Film", "Abend", "Aus") + scenes.map { it.name }).distinct().forEach { n ->
                    SmallBtn(n) {
                        saving = false
                        val list = shown.orEmpty().filter { it.online && !it.locked }
                        runApi { a ->
                            val acts = org.json.JSONArray()
                            list.filter { !it.isPush }.forEach { d ->
                                when {
                                    d.isCover -> d.coverPos?.let { p -> acts.put(org.json.JSONObject().put("target", "dev:${d.id}").put("mode", "pos:$p")) }
                                    d.on != null -> acts.put(org.json.JSONObject().put("target", "dev:${d.id}").put("mode", if (d.on == true) "on" else "off"))
                                }
                            }
                            val old = scenes.firstOrNull { it.name.equals(n, true) }
                            a.saveScene(old?.id, n, old?.sort ?: SCENE_SORT.indexOf(n).let { if (it < 0) 9 else it }, acts)
                            "Szene „$n“ gespeichert (${acts.length()} Geräte)"
                        }
                    }
                    Spacer(Modifier.width(6.dp))
                }
                SmallBtn("Abbrechen") { saving = false }
            } else {
                scenes.forEach { sc ->
                    SmallBtn(sceneIcon(sc.name) + sc.name) { runApi { a -> a.runScene(sc.id); act { }; "„${sc.name}“ ausgeführt" } }
                    Spacer(Modifier.width(6.dp))
                }
                if (scenes.none { it.name.equals("Aus", true) }) {
                    SmallBtn("⏻ Aus") {
                        act { a -> shown.orEmpty().filter { !it.isCover && !it.isPush && it.on == true && it.online && !it.locked }.forEach { a.setOn(it.id, false) } }
                    }
                    Spacer(Modifier.width(6.dp))
                }
                SmallBtn("＋ Szene speichern") { saving = true }
            }
        }
        note?.let { Text(it, fontSize = 14.sp, color = if (it.startsWith("Fehler") || it.contains("fehlt")) RD else LAMP) }
        // Statusleiste: Lichter an, Fenster offen, Rollos in Fahrt
        devices?.let { l ->
            val all = flat(l)
            val on = all.filter { !it.isCover && !it.isPush && defaultPick(it) && it.on == true }
            val open = all.filter { it.contactOpen }
            val moving = all.filter { it.moving }
            val parts = buildList {
                add("💡 " + if (on.isEmpty()) "alle Lichter aus" else "${on.size} an: " + on.joinToString(", ") { it.name })
                add("🪟 " + if (open.isEmpty()) "alle Fenster zu" else "${open.size} offen: " + open.joinToString(", ") { it.name })
                if (moving.isNotEmpty()) add("⇅ " + moving.joinToString(", ") { it.name })
            }
            Spacer(Modifier.height(6.dp))
            Text(parts.joinToString("     "), fontSize = 15.sp, color = if (open.isNotEmpty()) LAMP else DM, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.height(12.dp))
        if (shown == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text(error ?: "Lade Geräte …", color = DM, fontSize = 22.sp) }
            return@Column
        }
        if (shown.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("Keine Lichter oder Rollos ausgewählt – ⚙ → Geräte auswählen", color = DM, fontSize = 22.sp)
            }
            return@Column
        }
        val groups = shown.groupBy { it.room }.toSortedMap(compareBy<String> { it.isEmpty() }.thenBy { it.lowercase() })
        LazyVerticalStaggeredGrid(
            columns = StaggeredGridCells.Adaptive(400.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalItemSpacing = 16.dp,
            contentPadding = PaddingValues(bottom = 32.dp, top = 4.dp),
        ) {
            groups.forEach { (room, devs) ->
                item(key = "r:$room") { ControlRoom(room, devs, act) }
            }
        }
    }
}

@Composable
fun ControlRoom(room: String, devs: List<Device>, act: (suspend (Api) -> Unit) -> Unit) {
    val pushes = devs.filter { it.isPush }.sortedBy { it.name.lowercase() }
    val lights = devs.filter { !it.isCover && !it.isPush }.sortedBy { it.name.lowercase() }
    val covers = devs.filter { it.isCover }.sortedBy { it.name.lowercase() }
    Column(Modifier.fillMaxWidth().background(BG2, RoundedCornerShape(16.dp)).padding(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 8.dp, end = 4.dp, top = 2.dp, bottom = 6.dp)) {
            Text(room.ifEmpty { "Ohne Raum" }, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = TX,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            val ok = { d: Device -> d.online && !d.locked }
            if (lights.count { ok(it) } > 1 && lights.any { it.on == true }) {
                SmallBtn("aus") { act { a -> lights.filter { ok(it) && it.on == true }.forEach { a.setOn(it.id, false) } } }
            }
            if (covers.count { ok(it) } > 1) {
                Spacer(Modifier.width(6.dp))
                SmallBtn("▲ alle") { act { a -> covers.filter(ok).forEach { a.cover(it.id, "open") } } }
                Spacer(Modifier.width(6.dp))
                SmallBtn("▼ alle") { act { a -> covers.filter(ok).forEach { a.cover(it.id, "close") } } }
            }
        }
        pushes.forEach { PushRow(it, act) }
        lights.forEach { LightRow(it, act) }
        covers.forEach { CoverRow(it, act) }
    }
}

@Composable
fun LightRow(d: Device, act: (suspend (Api) -> Unit) -> Unit) {
    val can = d.online && !d.locked
    val on = d.on == true
    var bri by remember(d.brightness) { mutableStateOf(d.brightness) }
    Surface(
        onClick = { if (can) act { it.toggle(d.id) } },
        modifier = Modifier.fillMaxWidth().onPreviewKeyEvent { e ->
            // Dimmer: links/rechts = Helligkeit -/+ 10 %
            val b = bri
            if (b == null || !can || e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            val step = when (e.key) { Key.DirectionLeft -> -10; Key.DirectionRight -> 10; else -> return@onPreviewKeyEvent false }
            val nb = ((if (on) b else 0) + step).coerceIn(0, 100)
            bri = nb
            act { it.brightness(d.id, nb) }
            true
        },
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(10.dp)),
        colors = ClickableSurfaceDefaults.colors(containerColor = Color.Transparent, focusedContainerColor = FOC,
            contentColor = TX, focusedContentColor = TX),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.02f),
        border = ClickableSurfaceDefaults.border(focusedBorder = Border(BorderStroke(2.dp, if (can) LAMP else FOC))),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp)) {
            Box(Modifier.size(14.dp).background(if (!d.online) RD else if (on) LAMP else Color(0xFF3A464E), CircleShape))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(d.name + if (d.locked) " 🔒" else "", fontSize = 17.sp, color = TX, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val sub = when {
                    !d.online -> "offline"
                    bri != null -> "◀ ▶ Helligkeit"
                    else -> ""
                }
                if (sub.isNotEmpty()) Text(sub, fontSize = 12.sp, color = DM)
            }
            Text(
                if (on) "AN" + (bri?.let { " · $it %" } ?: "") else "AUS",
                fontSize = 18.sp, fontWeight = FontWeight.Bold, color = if (on) LAMP else DM,
            )
        }
    }
}

@Composable
fun PushRow(d: Device, act: (suspend (Api) -> Unit) -> Unit) {
    val can = d.online && !d.locked
    val on = d.on == true
    Surface(
        onClick = { if (can) act { it.push(d.id) } },
        modifier = Modifier.fillMaxWidth(),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(10.dp)),
        colors = ClickableSurfaceDefaults.colors(containerColor = Color.Transparent, focusedContainerColor = FOC,
            contentColor = TX, focusedContentColor = TX),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.02f),
        border = ClickableSurfaceDefaults.border(focusedBorder = Border(BorderStroke(2.dp, if (can) BL else FOC))),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp)) {
            Text("🚪", fontSize = 16.sp)
            Spacer(Modifier.width(10.dp))
            Text(d.name + if (d.locked) " 🔒" else "", fontSize = 17.sp, color = TX, maxLines = 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text(
                if (!d.online) "offline" else if (on) "offen …" else "OK = " + d.pushLabel,
                fontSize = 18.sp, fontWeight = FontWeight.Bold, color = if (!d.online) RD else if (on) LAMP else BL,
            )
        }
    }
}

@Composable
fun CoverRow(d: Device, act: (suspend (Api) -> Unit) -> Unit) {
    val can = d.online && !d.locked
    val s = d.status
    val pos = d.coverPos
    val st = mapOf("open" to "offen", "closed" to "zu", "opening" to "öffnet …", "closing" to "schließt …",
        "stopped" to "angehalten", "calibrating" to "kalibriert …")[s.optString("state")] ?: s.optString("state", "–")
    Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(d.name + if (d.locked) " 🔒" else "", fontSize = 17.sp, color = TX, maxLines = 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text(if (!d.online) "offline" else st + (pos?.let { " · $it %" } ?: ""), fontSize = 17.sp, fontWeight = FontWeight.Bold,
                color = if (!d.online) RD else if (d.moving) LAMP else BL)
        }
        if (pos != null) {
            Spacer(Modifier.height(6.dp))
            Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(Color(0xFF2E3A42))) {
                Box(Modifier.fillMaxWidth(pos / 100f).fillMaxHeight().background(BL))
            }
        }
        if (can) {
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SmallBtn("▲ Auf") { act { it.cover(d.id, "open") } }
                SmallBtn("■ Stopp") { act { it.cover(d.id, "stop") } }
                SmallBtn("▼ Zu") { act { it.cover(d.id, "close") } }
                if (s.optBoolean("pos_control") || pos != null) SmallBtn("50 %") { act { it.coverPos(d.id, 50) } }
            }
        }
    }
}

@Composable
fun SmallBtn(label: String, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
        modifier = Modifier.height(36.dp)) {
        Text(label, fontSize = 14.sp)
    }
}

// ======================= Auswahl =======================
@Composable
fun PickerScreen(prefs: Prefs, devices: List<Device>, onDone: () -> Unit) {
    val cands = flat(devices).filter { it.isCover || lightCandidate(it) }
        .sortedWith(compareBy<Device> { it.room.isEmpty() }.thenBy { it.room.lowercase() }.thenBy { it.isCover }.thenBy { it.name.lowercase() })
    var sel by remember { mutableStateOf(cands.filter { picked(prefs, it) }.map { it.id }.toSet()) }
    Column(Modifier.fillMaxSize().padding(horizontal = 48.dp, vertical = 24.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Geräte auswählen", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = TX)
            Spacer(Modifier.weight(1f))
            OutlinedButton(onClick = { prefs.selection = null; sel = cands.filter { defaultPick(it) }.map { it.id }.toSet() }) { Text("Automatisch") }
            Spacer(Modifier.width(12.dp))
            Button(onClick = { prefs.selection = sel; onDone() }) { Text("Fertig") }
        }
        Text("OK = anzeigen / ausblenden", color = DM, fontSize = 14.sp)
        Spacer(Modifier.height(12.dp))
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp), contentPadding = PaddingValues(bottom = 32.dp)) {
            items(cands, key = { it.id }) { d ->
                val on = d.id in sel
                Surface(
                    onClick = { sel = if (on) sel - d.id else sel + d.id },
                    modifier = Modifier.fillMaxWidth(),
                    shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(10.dp)),
                    colors = ClickableSurfaceDefaults.colors(containerColor = BG2, focusedContainerColor = FOC,
                        contentColor = TX, focusedContentColor = TX),
                    scale = ClickableSurfaceDefaults.scale(focusedScale = 1.01f),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                        Text(if (on) "☑" else "☐", fontSize = 22.sp, color = if (on) LAMP else DM)
                        Spacer(Modifier.width(14.dp))
                        Text(d.room.ifEmpty { "Ohne Raum" }, fontSize = 15.sp, color = DM, modifier = Modifier.width(200.dp), maxLines = 1)
                        Text(d.name, fontSize = 17.sp, color = TX, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(if (d.isCover) "Rollo" else if (d.isPush) "Taster" else if (d.isLight) "Dimmer" else "Schalter", fontSize = 14.sp, color = DM)
                    }
                }
            }
        }
    }
}
