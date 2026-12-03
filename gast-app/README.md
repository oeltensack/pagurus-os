# Haus Elbstrom – Gäste-Anzeige (Android TV und Tablet)

Kiosk-App für die Ferienwohnung in Cuxhaven-Döse (`de.pagurus.gast`). Läuft auf einem Android-TV-Stick
(z. B. waipu.tv 4K Stick) oder einem alten Android-Tablet (ab Android 5), ohne Root.

Was angezeigt wird:

| Bereich | Quelle |
|---|---|
| Begrüßung, Uhr, Datum | Gastname aus dem Gäste-WLAN-Programm (optional) |
| WLAN-Name, Passwort, QR-Code | `gaeste_wlan.py --web` → `/tv/<tv_token>.json` |
| Wetter in Döse | `https://fewo-elbstrom.de/heute.php` (wie die Webseite) |
| Ebbe/Flut, nächstes Hoch-/Niedrigwasser | `heute.php` (Pegel Steubenhöft), Auswertung wie `js/heute.js` |
| „Gut zu wissen“ (Hausregeln, Müll, An-/Abreise, Notfall …) | Karten der Gästemappe `https://fewo-elbstrom.de/gaestemappe/` |

Ändert man die Gästemappe auf der Webseite, ändert sich die Anzeige spätestens nach einer Stunde.
Ohne Netz zeigt die App den letzten guten Stand.

## Einrichtung (adb, einmalig)

Voraussetzung: [Android Platform-Tools](https://developer.android.com/tools/releases/platform-tools) auf dem PC.

1. **Konten entfernen.** Device Owner geht nur, wenn auf dem Gerät kein Konto angemeldet ist
   (Einstellungen → Konten → Google-Konto entfernen). Sonst: auf Werkseinstellungen zurücksetzen und
   bei der Einrichtung die Google-Anmeldung überspringen.
2. **Entwickleroptionen an.** Einstellungen → Geräteeinstellungen → Info → 7× auf „Build“ drücken.
   Dann Entwickleroptionen → „USB-Debugging“ (TV-Stick: zusätzlich „Netzwerk-Debugging“, falls vorhanden) an.
   Tablet per USB anschließen.
3. **Verbinden** (TV-Stick, IP steht unter Einstellungen → Netzwerk):
   ```
   adb connect 192.168.30.xxx:5555
   ```
   Auf dem Fernseher „Zulassen“ bestätigen. Prüfen mit `adb devices`.
4. **Installieren:**
   ```
   adb install -r pagurus-gast-1.0.0.apk
   ```
5. **Zum Device Owner machen** (das ist der Kiosk-Schritt):
   ```
   adb shell dpm set-device-owner de.pagurus.gast/.AdminReceiver
   ```
   Antwort `Success: Device owner set to package …`. Meldet er `already some accounts on the device`, siehe Schritt 1.
6. **WLAN-Adresse und PIN setzen:**
   ```
   adb shell am start -n de.pagurus.gast/.MainActivity --es wlan_url "http://<LXC-IP>:8080/tv/<tv_token>.json" --es pin "1234"
   ```
   Weitere Schlüssel: `ssid`, `mappe_url`, `heute_url`, `seite_sek` (Sekunden pro Infoseite), `kiosk` (`0` = aus).
7. **Neu starten:** `adb reboot` – die Anzeige kommt danach von selbst (sie ist jetzt der Startbildschirm,
   der Home-Knopf führt immer zu ihr, Statusleiste und Sperrbildschirm sind aus, der Bildschirm bleibt an).

Netz: Der Stick muss ins WLAN **Home50** (VLAN 30), damit er über das Site-to-Site-VPN den LXC
`gaeste-wlan` erreicht. Im Gäste-WLAN geht nur Wetter, Pegel und Gästemappe. Ggf. in Omada eine ACL
VLAN 30 (Cuxhaven) → LXC Port 8080 erlauben.

## Bedienung

- **Gäste:** nichts zu tun. Mit ←/→ (Fernbedienung) bzw. Wischen (Tablet) blättern die Infokarten, sonst automatisch.
- **Verwaltung:** 5× „Zurück“ innerhalb von 4 Sekunden (Fernbedienung) oder 5× auf die Uhr oben rechts tippen (Tablet),
  dann PIN (Standard `5555` – bitte in Schritt 6 ändern). Dort: Adressen ändern, neu laden,
  Android-Einstellungen öffnen (z. B. WLAN wechseln), Kiosk beenden, Device Owner entfernen, Abrufstatus.

## Wieder entfernen

Verwaltung → „Device Owner entfernen“ (zweimal drücken), danach normal deinstallieren:
```
adb uninstall de.pagurus.gast
```

## Gäste-WLAN-Programm

`gaeste_wlan.py --web` liefert unter `/tv/<tv_token>.json` (ohne Login, nur mit Geheimnis aus `[web] tv_token`):

```json
{"aktiv": true, "ssid": "Wohnung_5", "sicherheit": "WPA", "passwort": "Anker-Boje-42",
 "qr": "WIFI:T:WPA;S:Wohnung_5;P:Anker-Boje-42;;", "gast": "Familie Müller",
 "anreise": "2026-12-05", "abreise": "2026-12-09", "wlan_ab": "13:00", "wlan_bis": "11:00",
 "naechste_anreise": null, "naechster_wechsel": 1796551200, "stand": "2026-12-03T14:49+01:00"}
```
Außerhalb eines Aufenthalts ist `aktiv` false und `passwort`/`qr` null.

## Bauen / Release

`gast-app/version.properties` (`GAST_VERSION`, `GAST_CODE`) hochzählen und nach `main` pushen →
Workflow „Gast-App“ baut, erstellt das Release `gast-<Version>` und sichert nach Drive
(`Pagurus Sicherung/Releases/Gast-App/<Version>`). Signiert mit demselben festen Schlüssel wie die TV-Apps
(`tv-app/signing/pagurus-tv.jks`).
