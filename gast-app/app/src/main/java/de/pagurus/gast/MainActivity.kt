package de.pagurus.gast

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private lateinit var cfg: Config
    private lateinit var repo: Repo

    /** 0 = Anzeige, 1 = PIN-Eingabe, 2 = Admin-Menue */
    var modus by mutableIntStateOf(0)
    var seite by mutableIntStateOf(0)
    var kioskPause by mutableStateOf(false)
    private val backZeiten = ArrayDeque<Long>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        Net.init(this)
        cfg = Config(this)
        cfg.ausIntent(intent)
        repo = Repo(this, cfg).apply { ausCache() }

        lifecycleScope.launch { while (true) { repo.heute(); delay(if (repo.fehler.containsKey("heute")) 60_000 else 600_000) } }
        lifecycleScope.launch { while (true) { repo.mappe(); delay(if (repo.fehler.containsKey("mappe")) 120_000 else 3_600_000) } }
        lifecycleScope.launch { while (true) { repo.wlan(); delay(if (repo.fehler.containsKey("wlan")) 30_000 else 120_000) } }
        lifecycleScope.launch { while (true) { delay(60_000); repo.gezeitenNeu() } }

        setContent {
            App(repo, cfg, this)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (cfg.ausIntent(intent)) neuLaden()
    }

    override fun onResume() {
        super.onResume()
        vollbild()
        if (cfg.kiosk && !kioskPause) Kiosk.an(this)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) vollbild()
    }

    @Suppress("DEPRECATION")
    private fun vollbild() {
        window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_FULLSCREEN
            or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN)
    }

    fun neuLaden() {
        lifecycleScope.launch { repo.heute() }
        lifecycleScope.launch { repo.mappe() }
        lifecycleScope.launch { repo.wlan() }
    }

    /** Admin-Zugang: 5x Zurueck innerhalb von 4 s (Fernbedienung) oder 5x oben rechts auf die Uhr tippen. */
    fun geheimTipp() {
        val t = System.currentTimeMillis()
        backZeiten.addLast(t)
        while (backZeiten.isNotEmpty() && t - backZeiten.first() > 4000) backZeiten.removeFirst()
        if (backZeiten.size >= 5) { backZeiten.clear(); modus = 1 }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_BACK) {
            if (event.action == KeyEvent.ACTION_UP) {
                if (modus == 0) geheimTipp() else modus = 0
            }
            return true   // nie beenden
        }
        if (modus == 0 && event.action == KeyEvent.ACTION_DOWN) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_NEXT -> { seite++; return true }
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_PREVIOUS -> { seite--; return true }
                KeyEvent.KEYCODE_MENU -> { geheimTipp(); return true }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    // ---- Admin-Aktionen
    fun einstellungenOeffnen() {
        kioskPause = true
        Kiosk.aus(this)
        try { startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) { }
    }

    fun kioskBeenden() {
        kioskPause = true
        Kiosk.aus(this)
        modus = 0
    }

    fun ownerEntfernen() {
        kioskPause = true
        Kiosk.ownerEntfernen(this)
    }

    fun kioskWieder() {
        kioskPause = false
        Kiosk.an(this)
    }
}
