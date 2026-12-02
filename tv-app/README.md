# Pagurus TV – Google-TV-App

Zeigt auf Google TV / Android TV die Geräte aus der Pagurus Cloud: Zustände (an/aus, Rollladen,
Klima, Schlösser, Lüfter), Leistung und Tagesverbrauch sowie alle Temperaturen und Feuchten.
Aktualisiert alle 5 s.

![Räume](../docs/img/tv-app-raeume.png)
![Temperaturen](../docs/img/tv-app-temperaturen.png)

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

Push auf `main` mit Änderungen unter `tv-app/` → Workflow *TV-App* baut die APK. Bei neuer
`TV_VERSION` in `version.properties` (auch `TV_CODE` hochzählen!) entsteht ein Release `tv-<Version>`
und eine Sicherung in Google Drive.

Lokal: `cd tv-app && ./gradlew assembleRelease` (Android SDK in `local.properties` bzw. `ANDROID_HOME`).
