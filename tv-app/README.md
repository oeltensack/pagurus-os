# Pagurus TV – Google-TV-Apps

Zwei Apps aus einem Code (Gradle-Flavors):

| App | Paket | Release-Tag | Zweck |
|---|---|---|---|
| Pagurus | `de.pagurus.tv` | `tv-<Version>` | Anzeige: Zustände, Leistung, Temperaturen |
| Pagurus Licht & Rollos | `de.pagurus.tv.schalten` | `tv-schalten-<Version>` | Licht und Rollos schalten |

## Pagurus (Anzeige)

Zeigt auf Google TV / Android TV die Geräte aus der Pagurus Cloud: Zustände (an/aus, Rollladen,
Klima, Schlösser, Lüfter), Leistung und Tagesverbrauch sowie alle Temperaturen und Feuchten.
Aktualisiert alle 5 s.

![Räume](../docs/img/tv-app-raeume.png)
![Temperaturen](../docs/img/tv-app-temperaturen.png)

### Übersicht, Kameras, Meldungen (ab 1.1.0)

- Reiter **Übersicht**: Kacheln für Strom jetzt/heute, PV jetzt/heute (Geräte mit PV, Solar, Balkonkraftwerk,
  Wechselrichter im Namen), Außen- und Innentemperatur, Luftfeuchte, Lichter an, Fenster/Türen offen, offline.
- **📷 Kameras**: Live-Bild (1 Bild/s), Kameras einzeln, *Abwechselnd* (10 s) oder *Beide*. Quelle: Kameras der
  Pagurus Cloud (`/api/cameras`, sobald vorhanden) und/oder direkt eingetragene Reolink-Kameras
  (⚙ → IP, Benutzer, Passwort; Kamera 1 = Klingel-Kamera).
- **Meldungen über allen Apps**: ein Hintergrunddienst holt die Cloud-Meldungen (`/api/alerts/wait`) und blendet
  sie oben rechts ein, z. B. „Waschmaschine fertig“, Fenster offen. Online/Offline-Meldungen bleiben stumm.
- **Klingel**: ⚙ → *Klingel einrichten …* → Shelly mit dem Klingeltaster und Eingang wählen → *Speichern* legt
  in der Cloud die Regel „TV-Klingel“ an (Ereignis `single_push`, Meldung „Es klingelt …“) und zusätzlich
  „TV-Klingel (URL)“ als Webhook. Beim Klingeln erscheint auf allen Fernsehern das Kamerabild (60 s).
- Einblenden über anderen Apps braucht die Freigabe:
  `adb shell appops set de.pagurus.tv SYSTEM_ALERT_WINDOW allow`. Ohne sie erscheinen Meldungen nur in der App.
- Einstellungen per adb: `adb shell am start -n de.pagurus.tv/.MainActivity --es cam1_host 192.168.0.11
  --es cam1_name Eingang --es cam1_user … --es cam1_pass …` (ebenso `cam2_…`, `notify 0/1`).

## Pagurus Licht & Rollos

![Licht & Rollos](../docs/img/tv-app-schalten.png)

- Je Raum: Lichter (OK = an/aus, bei Dimmern ◀ ▶ = Helligkeit ∓10 %), Rollos mit Zustand, Position,
  ▲ Auf / ■ Stopp / ▼ Zu / 50 %. Im Raumkopf „aus“ und „▲/▼ alle“, oben „Alle Lichter aus“.
- Welche Geräte: automatisch Rollos, Dimmer und Schalter mit Licht/Lampe/Leuchte/LED/Spot … im Namen;
  ⚙ → *Geräte auswählen …* für die eigene Auswahl. Gesperrte Geräte (🔒) lassen sich nicht schalten.
- **Szenen** (ab 1.1.0): Knöpfe für alle Szenen der Cloud (🎬 Film, 🌙 Abend, ⏻ Aus …). *＋ Szene speichern*
  speichert den jetzigen Zustand der angezeigten Lichter und Rollos als Film, Abend oder Aus (Rolle *admin*).
  Ohne Cloud-Szene „Aus“ schaltet ⏻ Aus alle angezeigten Lichter aus.
- **☀ Rollos nach Sonne**: legt in der Cloud je Rollo zwei Zeitpläne an (Auf bei Sonnenaufgang, Zu bei
  Sonnenuntergang, Name „TV-Sonne …“); nochmal drücken löscht sie. Braucht den Standort in der Cloud.
- **Statusleiste**: welche Lichter an sind, welche Fenster offen, welche Rollos gerade fahren.
- Interne Gerätetemperaturen werden in keiner der Apps angezeigt.

## Installation

APK aus dem GitHub-Release `tv-<Version>` (oder Drive: *Pagurus Sicherung/Releases/TV-App*) auf den
Fernseher bringen, z. B.:

- `adb connect <tv-ip>` und `adb install -r pagurus-tv-<version>.apk` (Entwickleroptionen → USB-/Netzwerk-Debugging)
- oder die App *Downloader* mit der Release-Adresse

Neue Versionen lassen sich über die alte installieren (fester Signierschlüssel `signing/pagurus-tv.jks`).

## Bedienung

- Erster Start: Adresse der Cloud (Standard `http://192.168.4.102:8080`), Benutzer, Passwort → *Anmelden*.
  Die App holt sich über `/api/login` ein Token und benutzt danach nur noch `Authorization: Bearer …`.
- Oben: Reiter *Räume* / *Temperaturen*, Uhr, ⚙ für die Einstellungen.
- *Bildschirm anlassen*: TV geht nicht in den Bildschirmschoner (Standard an).
- *Schalten mit OK*: Geräte mit Relais lassen sich mit OK umschalten (Standard aus, braucht Rolle *user*).
  Gesperrte Geräte (🔒) bleiben unberührt.

## Bauen

Push auf `main` mit Änderungen unter `tv-app/` → Workflow *TV-App* baut beide APKs. Bei neuer
`TV_VERSION` bzw. `CTRL_VERSION` in `version.properties` (auch `TV_CODE`/`CTRL_CODE` hochzählen!)
entsteht ein Release und eine Sicherung in Google Drive.

Lokal: `cd tv-app && ./gradlew assembleStatusRelease assembleControlRelease` (Android SDK in `local.properties` bzw. `ANDROID_HOME`).
