package de.pagurus.tv

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

class AuthException : IOException("Anmeldung erforderlich")

/** Zugriff auf die Pagurus Cloud (FastAPI, Bearer-Token aus /api/login). */
class Api(base: String, private val token: String?) {
    private val base = base.trim().trimEnd('/').let { if (it.startsWith("http")) it else "http://$it" }

    private suspend fun call(path: String, method: String = "GET", body: JSONObject? = null): String =
        withContext(Dispatchers.IO) {
            val c = URL(base + path).openConnection() as HttpURLConnection
            try {
                c.requestMethod = method
                c.connectTimeout = 5000
                c.readTimeout = 10000
                c.setRequestProperty("Accept", "application/json")
                if (!token.isNullOrEmpty()) c.setRequestProperty("Authorization", "Bearer $token")
                if (body != null) {
                    c.doOutput = true
                    c.setRequestProperty("Content-Type", "application/json")
                    c.outputStream.use { it.write(body.toString().toByteArray()) }
                }
                val code = c.responseCode
                if (code == 401) throw AuthException()
                val txt = (if (code >= 400) c.errorStream else c.inputStream)?.bufferedReader()?.use { it.readText() } ?: ""
                if (code >= 400) {
                    val msg = runCatching { JSONObject(txt).optString("detail") }.getOrNull()
                    throw IOException(if (msg.isNullOrEmpty()) "HTTP $code" else msg)
                }
                txt
            } finally {
                c.disconnect()
            }
        }

    /** Liefert das Token (oder "" wenn die Cloud ohne Benutzer laeuft). */
    suspend fun login(name: String, password: String): String {
        val r = JSONObject(call("/api/login", "POST", JSONObject().put("name", name).put("password", password)))
        return r.optString("token", "")
    }

    suspend fun devices(): List<Device> {
        val arr = JSONArray(call("/api/devices"))
        // Kameras (comp camera:0) zeigen die Apps ueber 📷, nicht als Geraet
        return (0 until arr.length()).map { Device(arr.getJSONObject(it)) }.filter { !it.comp.startsWith("camera:") }
    }

    private fun sw(id: String) = "/api/devices/" + java.net.URLEncoder.encode(id, "UTF-8").replace("+", "%20") + "/switch"

    /** Umschalten (Rollladen: Auf/Stopp/Zu im Wechsel). */
    suspend fun toggle(id: String) { call(sw(id), "POST", JSONObject()) }
    /** Taster/Tueroeffner kurz ausloesen (Dauer stellt die Cloud ein). */
    suspend fun push(id: String) {
        call("/api/devices/" + java.net.URLEncoder.encode(id, "UTF-8").replace("+", "%20") + "/push", "POST", JSONObject())
    }
    suspend fun setOn(id: String, on: Boolean) { call(sw(id), "POST", JSONObject().put("on", on)) }
    suspend fun brightness(id: String, b: Int) { call(sw(id), "POST", JSONObject().put("brightness", b)) }
    /** action: open / stop / close */
    suspend fun cover(id: String, action: String) { call(sw(id), "POST", JSONObject().put("cover", action)) }
    suspend fun coverPos(id: String, pos: Int) { call(sw(id), "POST", JSONObject().put("pos", pos)) }

    // ---------- Szenen ----------
    suspend fun scenes(): List<Scene> {
        val arr = JSONArray(call("/api/scenes"))
        return (0 until arr.length()).map { Scene(arr.getJSONObject(it)) }
    }
    suspend fun runScene(id: Int) { call("/api/scenes/$id/run", "POST", JSONObject()) }
    /** Szene anlegen/ueberschreiben (Rolle admin). actions: [{target:"dev:ID", mode:"on"|"off"|"pos:NN"}] */
    suspend fun saveScene(id: Int?, name: String, sort: Int, actions: JSONArray) {
        val b = JSONObject().put("name", name).put("sort", sort).put("actions", actions)
        if (id != null) b.put("id", id)
        call("/api/scenes", "POST", b)
    }

    // ---------- Zeitplaene (Rollos nach Sonne) ----------
    suspend fun schedules(): List<JSONObject> {
        val arr = JSONArray(call("/api/schedules"))
        return (0 until arr.length()).map { arr.getJSONObject(it) }
    }
    suspend fun saveSchedule(name: String, time: String, target: String, action: String) {
        call("/api/schedules", "POST", JSONObject().put("name", name).put("enabled", true).put("days", 127)
            .put("time", time).put("target", target).put("action", action))
    }
    suspend fun deleteSchedule(id: Int) { call("/api/schedules/$id", "DELETE") }

    // ---------- Regeln (Klingel) ----------
    suspend fun rules(): List<JSONObject> {
        val arr = JSONArray(call("/api/rules"))
        return (0 until arr.length()).map { arr.getJSONObject(it) }
    }
    suspend fun saveRule(id: Int?, name: String, trig: JSONObject, action: JSONArray) {
        val b = JSONObject().put("name", name).put("enabled", true).put("trig", trig).put("action", action)
        if (id != null) b.put("id", id)
        call("/api/rules", "POST", b)
    }
    suspend fun deleteRule(id: Int) { call("/api/rules/$id", "DELETE") }

    // ---------- Kameras (Pagurus Cloud, falls vorhanden) ----------
    /** Kameras der Cloud; leer, wenn die Cloud (noch) keine Kameras kennt. */
    suspend fun cameras(): List<Cam> {
        val arr = try { JSONArray(call("/api/cameras")) } catch (e: AuthException) { throw e } catch (e: IOException) { return emptyList() }
        return (0 until arr.length()).map { arr.getJSONObject(it) }.map { j ->
            val id = j.optString("id")
            val snap = j.optString("snap").ifEmpty { "/api/cameras/$id/snap.jpg" }
            Cam(j.optString("name").ifEmpty { id }, j.optString("host"), "", "", id, if (snap.startsWith("http")) snap else base + snap, token)
        }
    }

    /** Kamera-Ereignisse der Cloud (kind ring/motion); null, wenn es den Endpunkt nicht gibt. */
    suspend fun cameraEvents(after: Long, timeout: Int = 25): Pair<List<JSONObject>, Long>? {
        val txt = try { callLong("/api/cameras/events/wait?after=$after&timeout=$timeout", (timeout + 10) * 1000) }
        catch (e: AuthException) { throw e } catch (e: IOException) { if (e.message == "HTTP 404") return null else throw e }
        val r = JSONObject(txt)
        val arr = r.optJSONArray("events") ?: JSONArray()
        return (0 until arr.length()).map { arr.getJSONObject(it) } to r.optLong("seq", after)
    }

    // ---------- Meldungen ----------
    /** Long-Polling: Meldungen mit id > after; liefert (Meldungen, hoechste id). */
    suspend fun alertsWait(after: Long, timeout: Int = 25): Pair<List<Alert>, Long> {
        val r = JSONObject(callLong("/api/alerts/wait?after=$after&timeout=$timeout", (timeout + 10) * 1000))
        val arr = r.optJSONArray("alerts") ?: JSONArray()
        return (0 until arr.length()).map { Alert(arr.getJSONObject(it)) } to r.optLong("last", after)
    }

    private suspend fun callLong(path: String, readMs: Int): String = withContext(Dispatchers.IO) {
        val c = URL(base + path).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 5000
            c.readTimeout = readMs
            c.setRequestProperty("Accept", "application/json")
            if (!token.isNullOrEmpty()) c.setRequestProperty("Authorization", "Bearer $token")
            val code = c.responseCode
            if (code == 401) throw AuthException()
            if (code >= 400) throw IOException("HTTP $code")
            c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }
}

class Scene(j: JSONObject) {
    val id = j.optInt("id")
    val name: String = j.optString("name")
    val sort = j.optInt("sort")
    val actions: JSONArray = j.optJSONArray("actions") ?: JSONArray()
}

/** Eine Meldung aus /api/alerts (Tabelle alerts + Geraetename). */
class Alert(j: JSONObject) {
    val id = j.optLong("id")
    val ts = j.optDouble("ts", 0.0)
    val dev: String = j.optString("dev")
    val kind: String = j.optString("kind")
    val text: String = j.optString("text")
    val name: String = j.optString("name").let { if (it == "null") "" else it }
    val isBell get() = text.contains(BELL_MARK)
}

/** Text der Cloud-Regel, an dem die Apps das Klingeln erkennen. */
const val BELL_MARK = "Es klingelt"

/** Eine Zeile aus /api/devices (dev_row in pagurus_cloud.py). */
class Device(val j: JSONObject) {
    val id: String = j.optString("id")
    val name: String = j.optString("name").ifEmpty { id }
    val room: String = j.optString("room")
    val online = j.optBoolean("online")
    val comp: String = j.optString("comp")
    val model: String = j.optString("model").let { if (it == "null") "" else it }
    val lastSeen = j.optDouble("last_seen", 0.0)
    val status: JSONObject = j.optJSONObject("status") ?: JSONObject()
    val locked = j.optBoolean("locked")
    /** Taster/Tueroeffner: Sekunden (0 = normaler Schalter) */
    val push = j.optDouble("push", 0.0).takeIf { !it.isNaN() } ?: 0.0
    val pushLabel: String = j.optString("push_label", "Öffnen")
    val isPush get() = push > 0
    val hiddenInList = j.optBoolean("meter_hidden") || j.has("combined_into")
    val channels: List<Device> = j.optJSONArray("channels")?.let { a -> (0 until a.length()).map { Device(a.getJSONObject(it)) } } ?: emptyList()
    val chLabel: String = j.optString("ch_label", "Kanal 1")
    val todayWh = j.optDouble("today_wh", 0.0)
    val meter: JSONObject? = j.optJSONObject("meter")

    val isCover get() = comp.startsWith("cover:")
    val isClimate get() = comp.startsWith("climate:")
    val isSensor get() = comp == "sensor:0"
    val isLock get() = comp == "lock:0"
    val isFan get() = comp.startsWith("fan:")
    val isPm1 get() = comp.startsWith("pm1:")
    val hasOutput get() = status.has("output")
    val hasPower get() = status.has("apower")

    /** Temperatur im Geraet (Elektronik) – wird nicht angezeigt. */
    private val chipTemp get() = hasOutput || hasPower || isCover || isPm1 || isClimate

    fun num(o: JSONObject?, k: String): Double? =
        if (o != null && o.has(k) && !o.isNull(k)) o.optDouble(k).takeIf { !it.isNaN() } else null

    val temperature: Double?
        get() = when {
            isClimate -> num(status, "current_C") ?: num(status, "ext_temperature_C")
            chipTemp -> null
            else -> num(status.optJSONObject("temperature"), "tC")
        }
    val humidity: Double?
        get() = num(status.optJSONObject("humidity"), "rh") ?: if (isClimate) num(status, "ext_humidity") else null
    val battery: Double? get() = num(status, "battery")
    val power: Double?
        get() = if (channels.isNotEmpty()) (listOf(this) + channels).sumOf { num(it.status, "apower") ?: 0.0 }
        else num(status, "apower") ?: meter?.let { num(it, "apower") }
    val isLight get() = comp.startsWith("light:") || comp.startsWith("cct:") || status.has("brightness")
    val switchable get() = hasOutput && !isClimate && !isLock && !isFan && !isCover && !status.optBoolean("meter_only")
    val moving get() = isCover && status.optString("state") in setOf("opening", "closing", "calibrating")
    val coverPos: Int? get() = num(status, "current_pos")?.toInt()
    val brightness: Int? get() = if (status.has("brightness")) status.optInt("brightness") else null
    val on: Boolean? get() = if (hasOutput) status.optBoolean("output") else null
    /** Fenster-/Tuerkontakt offen */
    val contactOpen get() = status.has("contact") && !status.isNull("contact") && status.optBoolean("contact")
}
