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

## Pagurus Licht & Rollos

![Licht & Rollos](../docs/img/tv-app-schalten.png)

- Je Raum: Lichter (OK = an/aus, bei Dimmern ◀ ▶ = Helligkeit ∓10 %), Rollos mit Zustand, Position,
  ▲ Auf / ■ Stopp / ▼ Zu / 50 %. Im Raumkopf „aus“ und „▲/▼ alle“, oben „Alle Lichter aus“.
- Welche Geräte: automatisch Rollos, Dimmer und Schalter mit Licht/Lampe/Leuchte/LED/Spot … im Namen;
  ⚙ → *Geräte auswählen …* für die eigene Auswahl. Gesperrte Geräte (🔒) lassen sich nicht schalten.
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
