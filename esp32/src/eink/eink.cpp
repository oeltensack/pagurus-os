// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 D.Koch – Pagurus OS
//
// Pagurus E-Ink-Gästeanzeige für den Seeed reTerminal E1001 (ESP32-S3, 7,5" 800x480 s/w, Akku 2000 mAh).
// Zeigt Gäste-WLAN (Name, Passwort, QR-Code) aus gaeste_wlan.py (/tv/<token>.json) und darunter Wetter
// und Ebbe/Flut aus heute.php. Zwischen zwei Abrufen Tiefschlaf; das Bild bleibt ohne Strom stehen.
//
//   Normalbetrieb: aufwachen -> WLAN -> Daten holen -> nur bei Änderung neu zeichnen -> schlafen
//                  (Intervall, früher wenn der WLAN-Wechsel "naechster_wechsel" ansteht)
//   Taste kurz:    sofort aktualisieren
//   Taste 5 s:     Einrichtung (Zugangspunkt pagurus-eink-xxxxxx, http://192.168.4.1, 10 min)
//   Ohne WLAN-Daten startet die Einrichtung von selbst.
//   MQTT (optional): <prefix>/status/devicepower:0 (Akku), <prefix>/status/eink:0, <prefix>/online
//   Update: einmal am Tag update/<variante>.json prüfen (SHA-256), bei Akku > 3,6 V installieren.
#include <Arduino.h>
#include <WiFi.h>
#include <WebServer.h>
#include <DNSServer.h>
#include <HTTPClient.h>
#include <WiFiClientSecure.h>
#include <Preferences.h>
#include <PubSubClient.h>
#include <ArduinoJson.h>
#include <Update.h>
#include <mbedtls/sha256.h>
#include <esp_sleep.h>
#include <time.h>
#include <vector>
#include <SPI.h>
#include <GxEPD2_BW.h>
#include <U8g2_for_Adafruit_GFX.h>
#include "qrcodegen.h"

#ifndef FW_VERSION
#define FW_VERSION "0.0.0"
#endif
#ifdef FW_VERSION_OVR
#undef FW_VERSION
#define FW_VERSION FW_VERSION_OVR
#endif
#define DEV_PREFIX  "pagurus-eink"
#define DEV_MODEL   "PAGURUS-EINK-E1001"
#define DEV_VARIANT "pagurus-eink-e1001"
#define DEF_UPD_URL "https://raw.githubusercontent.com/oeltensack/pagurus-os/main/update/" DEV_VARIANT ".json"
#define DEF_HEUTE   "https://fewo-elbstrom.de/heute.php"
#define TZ_BERLIN   "CET-1CEST,M3.5.0,M10.5.0/3"

// --- reTerminal E1001 (Seeed-Wiki) ---
#define EPD_SCK   7
#define EPD_MOSI  9
#define EPD_CS    10
#define EPD_DC    11
#define EPD_RST   12
#define EPD_BUSY  13
#define KEY0      3      // grün (oben rechts)
#define KEY1      4
#define KEY2      5
#define LED_PIN   6      // LOW = an
#define BAT_ADC   1
#define BAT_EN    21
#define BUZZER    45

#define BAT_EMPTY_V   3.30f
#define BAT_UPDATE_V  3.60f
#define SETUP_HOLD_MS 5000
#define SETUP_MINUTES 10

SPIClass hspi(HSPI);
GxEPD2_BW<GxEPD2_750_GDEY075T7, GxEPD2_750_GDEY075T7::HEIGHT> epd(GxEPD2_750_GDEY075T7(EPD_CS, EPD_DC, EPD_RST, EPD_BUSY));
U8G2_FOR_ADAFRUIT_GFX u8;
Preferences prefs;

struct Cfg {
  String name, ssid, pass, wlanUrl, heuteUrl, title, fbSsid, fbPass;
  int interval;                          // Minuten
  bool mqEnable; String mqServer, mqUser, mqPass, mqPrefix;
  String updUrl; bool updAuto;
} cfg;

// über den Tiefschlaf erhalten
RTC_DATA_ATTR uint32_t rtcHash = 0, rtcBoots = 0, rtcFails = 0;
RTC_DATA_ATTR time_t rtcLastUpd = 0, rtcLastNtp = 0;
RTC_DATA_ATTR int32_t rtcChannel = 0;
RTC_DATA_ATTR uint8_t rtcBssid[6] = {0};

String devId, lastErr;
float batV = 0;

// ======================= Konfiguration =======================
void loadCfg() {
  prefs.begin("eink", true);
  cfg.name = prefs.getString("name", "");
  cfg.ssid = prefs.getString("ssid", "");
  cfg.pass = prefs.getString("pass", "");
  cfg.wlanUrl = prefs.getString("wlanUrl", "");
  cfg.heuteUrl = prefs.getString("heute", DEF_HEUTE);
  cfg.title = prefs.getString("title", "Willkommen!");
  cfg.fbSsid = prefs.getString("fbSsid", "");
  cfg.fbPass = prefs.getString("fbPass", "");
  cfg.interval = prefs.getInt("intv", 30);
  cfg.mqEnable = prefs.getBool("mqEn", false);
  cfg.mqServer = prefs.getString("mqSrv", "192.168.4.102:1883");
  cfg.mqUser = prefs.getString("mqUser", "hermit");
  cfg.mqPass = prefs.getString("mqPass", "");
  cfg.mqPrefix = prefs.getString("mqPre", "");
  cfg.updUrl = prefs.getString("updUrl", DEF_UPD_URL);
  cfg.updAuto = prefs.getBool("updAuto", true);
  prefs.end();
  if (cfg.interval < 5) cfg.interval = 5;
  if (cfg.interval > 720) cfg.interval = 720;
}

void saveCfg() {
  prefs.begin("eink", false);
  prefs.putString("name", cfg.name);
  prefs.putString("ssid", cfg.ssid);
  prefs.putString("pass", cfg.pass);
  prefs.putString("wlanUrl", cfg.wlanUrl);
  prefs.putString("heute", cfg.heuteUrl);
  prefs.putString("title", cfg.title);
  prefs.putString("fbSsid", cfg.fbSsid);
  prefs.putString("fbPass", cfg.fbPass);
  prefs.putInt("intv", cfg.interval);
  prefs.putBool("mqEn", cfg.mqEnable);
  prefs.putString("mqSrv", cfg.mqServer);
  prefs.putString("mqUser", cfg.mqUser);
  prefs.putString("mqPass", cfg.mqPass);
  prefs.putString("mqPre", cfg.mqPrefix);
  prefs.putString("updUrl", cfg.updUrl);
  prefs.putBool("updAuto", cfg.updAuto);
  prefs.end();
}

// ======================= Hilfen =======================
float readBattery() {
  pinMode(BAT_EN, OUTPUT); digitalWrite(BAT_EN, HIGH); delay(10);
  analogSetPinAttenuation(BAT_ADC, ADC_11db);
  uint32_t mv = 0; for (int i = 0; i < 8; i++) mv += analogReadMilliVolts(BAT_ADC);
  digitalWrite(BAT_EN, LOW);
  return mv / 8.0f / 1000.0f * 2.0f;
}
int batPercent(float v) {
  int p = (int)roundf((v - 3.27f) / (4.15f - 3.27f) * 100);
  return p < 0 ? 0 : p > 100 ? 100 : p;
}
bool timeValid() { return time(nullptr) > 1735689600; }   // nach 1.1.2025

// "2026-12-01T14:31:00+01:00" bzw. "2026-12-03T14:40+01:00" -> Unixzeit
static int64_t daysFromCivil(int y, unsigned m, unsigned d) {
  y -= m <= 2; const int era = (y >= 0 ? y : y - 399) / 400; const unsigned yoe = (unsigned)(y - era * 400);
  const unsigned doy = (153 * (m + (m > 2 ? -3 : 9)) + 2) / 5 + d - 1; const unsigned doe = yoe * 365 + yoe / 4 - yoe / 100 + doy;
  return (int64_t)era * 146097 + (int64_t)doe - 719468;
}
time_t parseIso(const char* s) {
  if (!s) return 0;
  int Y, M, D, h = 0, mi = 0, se = 0; char rest[16] = "";
  int n = sscanf(s, "%d-%d-%dT%d:%d:%d%15s", &Y, &M, &D, &h, &mi, &se, rest);
  if (n < 6) { se = 0; n = sscanf(s, "%d-%d-%dT%d:%d%15s", &Y, &M, &D, &h, &mi, rest); if (n < 5) return 0; }
  int off = 0;
  if (rest[0] == '+' || rest[0] == '-') { int oh = 0, om = 0; sscanf(rest + 1, "%d:%d", &oh, &om); off = (oh * 60 + om) * 60 * (rest[0] == '-' ? -1 : 1); }
  return (time_t)(daysFromCivil(Y, M, D) * 86400 + h * 3600 + mi * 60 + se - off);
}
String hhmm(time_t t) { struct tm lt; localtime_r(&t, &lt); char b[8]; strftime(b, sizeof b, "%H:%M", &lt); return b; }
String dayWord(time_t t) {
  struct tm a, b; time_t now = time(nullptr); localtime_r(&t, &a); localtime_r(&now, &b);
  int da = a.tm_year * 400 + a.tm_yday, db = b.tm_year * 400 + b.tm_yday;
  if (da == db) return "heute";
  if (da == db + 1 || (a.tm_yday == 0 && b.tm_mon == 11 && b.tm_mday == 31)) return "morgen";
  static const char* WD[] = {"So", "Mo", "Di", "Mi", "Do", "Fr", "Sa"};
  char buf[16]; snprintf(buf, sizeof buf, "%s %02d.%02d.", WD[a.tm_wday], a.tm_mday, a.tm_mon + 1); return buf;
}
String datumLang(time_t t) {
  static const char* WD[] = {"Sonntag", "Montag", "Dienstag", "Mittwoch", "Donnerstag", "Freitag", "Samstag"};
  static const char* MO[] = {"Januar", "Februar", "März", "April", "Mai", "Juni", "Juli", "August", "September", "Oktober", "November", "Dezember"};
  struct tm lt; localtime_r(&t, &lt);
  return String(WD[lt.tm_wday]) + ", " + lt.tm_mday + ". " + MO[lt.tm_mon];
}
String isoDateDe(const char* s) {       // "2026-12-09" -> "09.12."
  int y, m, d; if (!s || sscanf(s, "%d-%d-%d", &y, &m, &d) != 3) return "";
  char b[8]; snprintf(b, sizeof b, "%02d.%02d.", d, m); return b;
}
uint32_t fnv(uint32_t h, const String& s) { for (size_t i = 0; i < s.length(); i++) { h ^= (uint8_t)s[i]; h *= 16777619u; } return h; }

bool openUrl(HTTPClient& http, WiFiClientSecure& sec, WiFiClient& plain, const String& url, int timeout = 12000) {
  http.setFollowRedirects(HTTPC_STRICT_FOLLOW_REDIRECTS);
  http.setTimeout(timeout); http.setConnectTimeout(6000);
  if (url.startsWith("https")) { sec.setInsecure(); return http.begin(sec, url); }
  return http.begin(plain, url);
}

// ======================= Daten =======================
struct Wlan {
  bool ok = false, aktiv = false, cached = false;
  String ssid, pass, sec = "WPA", qr, gast, anreise, abreise, ab, bis, naechsteAnreise;
  time_t wechsel = 0;
} wlan;

struct WetterTag { bool ok = false; float min = NAN, max = NAN, wind = NAN; int regen = -1; String icon; };
struct Heute {
  bool wetterOk = false, pegelOk = false;
  float temp = NAN, wind = NAN; int richtung = -1; String icon;
  WetterTag heute, morgen;
  bool steigt = false; int pegelCm = 0;
  time_t letzteHW = 0, letzteNW = 0, naechsteHW = 0, naechsteNW = 0;
} heute;

bool parseWlan(const String& raw) {
  JsonDocument d; DeserializationError e = deserializeJson(d, raw);
  if (e) { lastErr = String("Gäste-WLAN: ") + e.c_str(); return false; }
  wlan = Wlan();
  wlan.ok = true;
  wlan.aktiv = d["aktiv"] | false;
  wlan.ssid = d["ssid"] | "";
  wlan.pass = d["passwort"] | "";
  wlan.sec = d["sicherheit"] | "WPA";
  wlan.qr = d["qr"] | "";
  wlan.gast = d["gast"] | "";
  wlan.anreise = d["anreise"] | "";
  wlan.abreise = d["abreise"] | "";
  wlan.ab = d["wlan_ab"] | "";
  wlan.bis = d["wlan_bis"] | "";
  wlan.naechsteAnreise = d["naechste_anreise"] | "";
  wlan.wechsel = d["naechster_wechsel"] | (int64_t)0;
  return true;
}

// Letzte gültige Antwort im Flash: bei Störung (VPN, LXC) bleibt das Passwort bis zum nächsten
// geplanten Wechsel sichtbar, statt zu verschwinden.
void wlanFromCache() {
  prefs.begin("einkc", true); String raw = prefs.getString("wlan", ""); prefs.end();
  if (!raw.length() || !parseWlan(raw)) { wlan = Wlan(); return; }
  time_t now = time(nullptr);
  if (wlan.wechsel && timeValid() && now >= wlan.wechsel) wlan = Wlan();   // Stand veraltet
  else wlan.cached = true;
}

bool fetchWlan() {
  if (!cfg.wlanUrl.length()) {                          // ohne Schnittstelle: festes WLAN aus der Einrichtung
    if (!cfg.fbSsid.length()) { lastErr = "Keine Gäste-WLAN-Adresse eingerichtet"; return false; }
    wlan = Wlan(); wlan.ok = wlan.aktiv = true; wlan.ssid = cfg.fbSsid; wlan.pass = cfg.fbPass;
    wlan.sec = cfg.fbPass.length() ? "WPA" : "nopass";
    return true;
  }
  WiFiClientSecure sec; WiFiClient plain; HTTPClient http;
  if (!openUrl(http, sec, plain, cfg.wlanUrl)) { lastErr = "Gäste-WLAN-Adresse ungültig"; return false; }
  int code = http.GET();
  if (code != 200) { lastErr = "Gäste-WLAN: " + (code < 0 ? String("nicht erreichbar") : "HTTP " + String(code)); http.end(); return false; }
  String raw = http.getString(); http.end();
  if (!parseWlan(raw)) return false;
  // "stand" ändert sich bei jedem Abruf - nur bei echten Änderungen in den Flash schreiben
  JsonDocument d; deserializeJson(d, raw); d.remove("stand"); String norm; serializeJson(d, norm);
  prefs.begin("einkc", false);
  if (prefs.getString("wlan", "") != norm) prefs.putString("wlan", norm);
  prefs.end();
  return true;
}

void tiden(const std::vector<time_t>& t, const std::vector<float>& v, time_t jetzt) {
  // wie js/heute.js auswerten(): ±10 min glätten, Extrema im ±2-h-Fenster, nächste = letzte + 12,42 h
  size_t N = t.size(); std::vector<float> s(N);
  for (size_t i = 0; i < N; i++) {
    float sum = 0; int n = 0;
    for (int k = i; k >= 0 && t[i] - t[k] <= 600; k--) { sum += v[k]; n++; }
    for (size_t k = i + 1; k < N && t[k] - t[i] <= 600; k++) { sum += v[k]; n++; }
    s[i] = sum / n;
  }
  const time_t F = 120 * 60; time_t lastExt = 0; bool haveExt = false;
  time_t hw = 0, nw = 0;
  for (size_t i = 0; i < N; i++) {
    if (t[i] - t[0] < F || t[N - 1] - t[i] < 30 * 60) continue;
    bool mx = true, mn = true;
    for (int j = i - 1; j >= 0 && t[i] - t[j] <= F; j--) { if (s[j] > s[i]) mx = false; if (s[j] < s[i]) mn = false; }
    for (size_t j = i + 1; j < N && t[j] - t[i] <= F; j++) { if (s[j] >= s[i]) mx = false; if (s[j] <= s[i]) mn = false; }
    if ((mx || mn) && (!haveExt || t[i] - lastExt > 3 * 3600)) {
      lastExt = t[i]; haveExt = true;
      if (mx) hw = t[i]; else nw = t[i];
    }
  }
  size_t n = N - 1, k30 = n;
  while (k30 > 0 && t[n] - t[k30] < 30 * 60) k30--;
  const time_t HALB = (time_t)(12.42 * 3600);
  auto naechst = [&](time_t e) -> time_t { if (!e) return 0; time_t x = e; while (x < jetzt) x += HALB; return (x + 150) / 300 * 300; };
  heute.steigt = s[n] > s[k30];
  heute.pegelCm = (int)roundf(v[n]);
  heute.letzteHW = hw; heute.letzteNW = nw;
  heute.naechsteHW = naechst(hw); heute.naechsteNW = naechst(nw);
}

void wetterTag(JsonVariantConst o, WetterTag& w) {
  if (!o.is<JsonObjectConst>()) return;
  w.ok = true;
  w.min = o["min"].is<float>() ? o["min"].as<float>() : NAN;
  w.max = o["max"].is<float>() ? o["max"].as<float>() : NAN;
  w.wind = o["wind"].is<float>() ? o["wind"].as<float>() : NAN;
  w.regen = o["regen"].is<int>() ? o["regen"].as<int>() : -1;
  w.icon = o["icon"] | "";
}

bool fetchHeute() {
  if (!cfg.heuteUrl.length()) return false;
  WiFiClientSecure sec; WiFiClient plain; HTTPClient http;
  if (!openUrl(http, sec, plain, cfg.heuteUrl)) return false;
  http.useHTTP10(true);
  int code = http.GET();
  if (code != 200) { lastErr = "heute.php: HTTP " + String(code); http.end(); return false; }
  JsonDocument d;                                 // ~20 KB, liegt im PSRAM
  DeserializationError e = deserializeJson(d, http.getStream()); http.end();
  if (e) { lastErr = String("heute.php: ") + e.c_str(); return false; }
  JsonVariantConst w = d["wetter"];
  if (w["jetzt"].is<JsonObjectConst>()) {
    heute.wetterOk = true;
    heute.temp = w["jetzt"]["temp"].is<float>() ? w["jetzt"]["temp"].as<float>() : NAN;
    heute.wind = w["jetzt"]["wind"].is<float>() ? w["jetzt"]["wind"].as<float>() : NAN;
    heute.richtung = w["jetzt"]["richtung"].is<int>() ? w["jetzt"]["richtung"].as<int>() : -1;
    heute.icon = w["jetzt"]["icon"] | "";
    wetterTag(w["heute"], heute.heute);
    wetterTag(w["morgen"], heute.morgen);
  }
  JsonArrayConst p = d["pegel"];
  if (p.size() >= 100) {
    std::vector<time_t> t; std::vector<float> v; t.reserve(p.size()); v.reserve(p.size());
    for (JsonArrayConst x : p) { time_t tt = parseIso(x[0]); if (tt && x[1].is<float>()) { t.push_back(tt); v.push_back(x[1].as<float>()); } }
    if (t.size() >= 100) { tiden(t, v, time(nullptr)); heute.pegelOk = true; }
  }
  return true;
}

// ======================= Anzeige =======================
const char* iconText(const String& i) {
  if (i == "clear-day") return "sonnig";
  if (i == "clear-night") return "klar";
  if (i.startsWith("partly-cloudy")) return "teils bewölkt";
  if (i == "cloudy") return "bewölkt";
  if (i == "fog") return "Nebel";
  if (i == "wind") return "windig";
  if (i == "rain") return "Regen";
  if (i == "sleet") return "Schneeregen";
  if (i == "snow") return "Schnee";
  if (i == "hail") return "Hagel";
  if (i == "thunderstorm") return "Gewitter";
  return "";
}
int bft(float kmh) { static const int g[] = {1, 6, 12, 20, 29, 39, 50, 62, 75, 89, 103, 118}; for (int i = 0; i < 12; i++) if (kmh < g[i]) return i; return 12; }
const char* himmel(int gr) { static const char* r[] = {"N", "NO", "O", "SO", "S", "SW", "W", "NW"}; return gr < 0 ? "" : r[((gr + 22) / 45) % 8]; }
String grad(float x) { return isnan(x) ? "-" : String((int)lroundf(x)); }

// kleine Wettersymbole (Linien), Mittelpunkt x,y, Größe r
void drawIcon(const String& i, int x, int y, int r) {
  auto sonne = [&](int cx, int cy, int rr) {
    epd.drawCircle(cx, cy, rr / 2, GxEPD_BLACK); epd.drawCircle(cx, cy, rr / 2 - 1, GxEPD_BLACK);
    for (int a = 0; a < 8; a++) { float w = a * PI / 4; epd.drawLine(cx + cosf(w) * rr * 0.7f, cy + sinf(w) * rr * 0.7f, cx + cosf(w) * rr, cy + sinf(w) * rr, GxEPD_BLACK); }
  };
  auto wolke = [&](int cx, int cy, int rr, bool fill) {
    uint16_t c = GxEPD_BLACK;
    if (fill) { epd.fillCircle(cx - rr / 2, cy, rr / 2, c); epd.fillCircle(cx + rr / 3, cy - rr / 4, rr * 2 / 3, c); epd.fillRect(cx - rr / 2, cy, rr * 3 / 2 - rr / 6, rr / 2, c); }
    else {
      epd.fillCircle(cx - rr / 2, cy, rr / 2, c); epd.fillCircle(cx + rr / 3, cy - rr / 4, rr * 2 / 3, c); epd.fillRect(cx - rr / 2, cy, rr * 3 / 2 - rr / 6, rr / 2, c);
      epd.fillCircle(cx - rr / 2, cy, rr / 2 - 2, GxEPD_WHITE); epd.fillCircle(cx + rr / 3, cy - rr / 4, rr * 2 / 3 - 2, GxEPD_WHITE); epd.fillRect(cx - rr / 2, cy, rr * 3 / 2 - rr / 6, rr / 2 - 2, GxEPD_WHITE);
    }
  };
  if (i == "clear-day") { sonne(x, y, r); return; }
  if (i == "clear-night") { epd.fillCircle(x, y, r * 2 / 3, GxEPD_BLACK); epd.fillCircle(x + r / 3, y - r / 4, r * 2 / 3, GxEPD_WHITE); return; }
  if (i.startsWith("partly-cloudy")) { sonne(x - r / 3, y - r / 3, r * 2 / 3); wolke(x + r / 6, y + r / 4, r * 2 / 3, false); return; }
  if (i == "fog") { for (int k = -2; k <= 2; k++) epd.fillRect(x - r, y + k * r / 3, 2 * r, 3, GxEPD_BLACK); return; }
  if (i == "wind") { for (int k = -1; k <= 1; k++) { epd.fillRect(x - r, y + k * r / 2, r * 3 / 2 - abs(k) * r / 3, 3, GxEPD_BLACK); } return; }
  wolke(x, y - r / 4, r * 3 / 4, i != "cloudy");
  if (i == "rain" || i == "thunderstorm" || i == "sleet" || i == "hail")
    for (int k = -1; k <= 1; k++) epd.drawLine(x + k * r / 2, y + r / 2, x + k * r / 2 - r / 5, y + r, GxEPD_BLACK);
  if (i == "snow" || i == "sleet" || i == "hail")
    for (int k = -1; k <= 1; k += 2) epd.fillCircle(x + k * r / 3, y + r * 3 / 4, 3, GxEPD_BLACK);
  if (i == "thunderstorm") { epd.drawLine(x, y + r / 3, x - r / 5, y + r * 2 / 3, GxEPD_BLACK); epd.drawLine(x - r / 5, y + r * 2 / 3, x + r / 8, y + r * 2 / 3, GxEPD_BLACK); epd.drawLine(x + r / 8, y + r * 2 / 3, x - r / 8, y + r, GxEPD_BLACK); }
}

void text(int x, int y, const uint8_t* font, const String& s) { u8.setFont(font); u8.setCursor(x, y); u8.print(s); }
int textW(const uint8_t* font, const String& s) { u8.setFont(font); return u8.getUTF8Width(s.c_str()); }
void textInv(int x, int y, const uint8_t* font, const String& s) {
  u8.setForegroundColor(GxEPD_WHITE); u8.setBackgroundColor(GxEPD_BLACK); text(x, y, font, s);
  u8.setForegroundColor(GxEPD_BLACK); u8.setBackgroundColor(GxEPD_WHITE);
}
// größte Schrift, in der s in w Pixel passt
const uint8_t* fit(const String& s, int w, std::initializer_list<const uint8_t*> fonts) {
  const uint8_t* last = nullptr;
  for (auto f : fonts) { last = f; if (textW(f, s) <= w) return f; }
  return last;
}

String qrEsc(const String& s) {
  String o; for (char c : s) { if (c == '\\' || c == ';' || c == ',' || c == ':' || c == '"') o += '\\'; o += c; } return o;
}

void drawQr(const String& payload, int x, int y, int size) {
  static uint8_t qr[qrcodegen_BUFFER_LEN_FOR_VERSION(15)], tmp[qrcodegen_BUFFER_LEN_FOR_VERSION(15)];
  if (!qrcodegen_encodeText(payload.c_str(), tmp, qr, qrcodegen_Ecc_MEDIUM, 1, 15, qrcodegen_Mask_AUTO, true)) return;
  int n = qrcodegen_getSize(qr), sc = size / (n + 2), off = (size - sc * n) / 2;
  for (int yy = 0; yy < n; yy++)
    for (int xx = 0; xx < n; xx++)
      if (qrcodegen_getModule(qr, xx, yy)) epd.fillRect(x + off + xx * sc, y + off + yy * sc, sc, sc, GxEPD_BLACK);
}

// Inhalt als Text für die Änderungsprüfung (ohne Uhrzeit des Abrufs)
uint32_t contentHash() {
  uint32_t h = 2166136261u;
  time_t now = time(nullptr); struct tm lt; localtime_r(&now, &lt);
  h = fnv(h, String(lt.tm_yday));                    // Datum in der Kopfzeile
  h = fnv(h, String(wlan.ok) + wlan.cached + wlan.aktiv + wlan.ssid + wlan.pass + wlan.qr + wlan.gast + wlan.abreise + wlan.naechsteAnreise + wlan.bis);
  h = fnv(h, String(heute.wetterOk) + grad(heute.temp) + heute.icon + bft(heute.wind) + himmel(heute.richtung));
  h = fnv(h, grad(heute.heute.min) + grad(heute.heute.max) + heute.heute.regen + heute.heute.icon + grad(heute.morgen.min) + grad(heute.morgen.max) + heute.morgen.icon);
  h = fnv(h, String(heute.pegelOk) + heute.steigt + (long)heute.naechsteHW + (long)heute.naechsteNW);
  h = fnv(h, String(batPercent(batV) < 15) + lastErr.length() + cfg.title);
  return h;
}

void epdBegin() {
  hspi.begin(EPD_SCK, -1, EPD_MOSI, -1);
  epd.epd2.selectSPI(hspi, SPISettings(4000000, MSBFIRST, SPI_MODE0));
  epd.init(0, true, 10, false);
  epd.setRotation(0);
  u8.begin(epd);
  u8.setFontMode(1); u8.setFontDirection(0);
  u8.setForegroundColor(GxEPD_BLACK); u8.setBackgroundColor(GxEPD_WHITE);
}

void drawMain() {
  const int W = 800;
  time_t now = time(nullptr);
  // Kopfzeile
  epd.fillRect(0, 0, W, 64, GxEPD_BLACK);
  String titel = cfg.title;
  if (wlan.aktiv && wlan.gast.length()) titel += " " + wlan.gast;
  textInv(24, 44, fit(titel, 520, {u8g2_font_helvB24_tf, u8g2_font_helvB18_tf, u8g2_font_helvB14_tf}), titel);
  if (timeValid()) { String dt = datumLang(now); textInv(W - 24 - textW(u8g2_font_helvR18_tf, dt), 42, u8g2_font_helvR18_tf, dt); }

  // WLAN-Bereich
  const int top = 64, bottom = 352;
  if (wlan.ok && wlan.aktiv && wlan.ssid.length()) {
    String qr = wlan.qr.length() ? wlan.qr
                : "WIFI:T:" + String(wlan.pass.length() ? wlan.sec : "nopass") + ";S:" + qrEsc(wlan.ssid) + ";" + (wlan.pass.length() ? "P:" + qrEsc(wlan.pass) + ";" : "") + ";";
    drawQr(qr, W - 24 - 280, top + 4, 280);
    const int tw = 470;
    text(28, top + 50, u8g2_font_helvR14_tf, "WLAN");
    text(28, top + 96, fit(wlan.ssid, tw, {u8g2_font_helvB24_tf, u8g2_font_helvB18_tf, u8g2_font_helvB14_tf}), wlan.ssid);
    if (wlan.pass.length()) {
      text(28, top + 148, u8g2_font_helvR14_tf, "Passwort");
      // Schreibmaschinenschrift: l, I und 1 bzw. O und 0 bleiben unterscheidbar
      text(28, top + 196, fit(wlan.pass, tw, {u8g2_font_inb27_mf, u8g2_font_inb24_mf, u8g2_font_inb21_mf, u8g2_font_inb19_mf, u8g2_font_inb16_mf}), wlan.pass);
    }
    text(28, top + 240, u8g2_font_helvR14_tf, "Oder QR-Code mit der Handykamera scannen");
    if (wlan.abreise.length()) {
      String a = "Abreise " + isoDateDe(wlan.abreise.c_str()) + (wlan.bis.length() ? ", WLAN bis " + wlan.bis + " Uhr" : "");
      text(28, top + 272, u8g2_font_helvR12_tf, a);
    }
  } else {
    text(28, top + 80, u8g2_font_helvB24_tf, "Gäste-WLAN");
    String l1, l2;
    if (!wlan.ok) { l1 = "Die WLAN-Daten sind gerade nicht abrufbar."; l2 = "Bitte später noch einmal schauen."; }
    else {
      l1 = "Das Gäste-WLAN wird am Anreisetag eingeschaltet";
      l2 = wlan.ab.length() ? "(ab " + wlan.ab + " Uhr)." : ".";
      if (wlan.naechsteAnreise.length()) l2 = "Nächste Anreise: " + isoDateDe(wlan.naechsteAnreise.c_str()) + (wlan.ab.length() ? ", ab " + wlan.ab + " Uhr" : "");
    }
    text(28, top + 140, u8g2_font_helvR18_tf, l1);
    text(28, top + 176, u8g2_font_helvR18_tf, l2);
  }

  // untere Leiste: Wetter | Gezeiten
  epd.fillRect(0, bottom, W, 3, GxEPD_BLACK);
  epd.fillRect(W / 2 - 1, bottom + 14, 2, 480 - bottom - 28, GxEPD_BLACK);
  int y = bottom + 34;
  if (heute.wetterOk) {
    drawIcon(heute.icon, 52, y + 14, 26);
    String j = grad(heute.temp) + " °C";
    text(92, y + 10, u8g2_font_helvB24_tf, j);
    String k = String(iconText(heute.icon));
    if (!isnan(heute.wind)) k += (k.length() ? ", " : "") + String("Wind ") + himmel(heute.richtung) + " " + bft(heute.wind) + " Bft";
    text(92, y + 34, u8g2_font_helvR12_tf, k);
    auto tag = [&](int yy, const char* name, const WetterTag& t) {
      if (!t.ok) return;
      String s = String(name) + ": " + grad(t.min) + " bis " + grad(t.max) + " °C";
      if (t.icon.length() && iconText(t.icon)[0]) s += ", " + String(iconText(t.icon));
      if (t.regen >= 0) s += ", Regen " + String(t.regen) + " %";
      text(24, yy, fit(s, W / 2 - 40, {u8g2_font_helvR12_tf, u8g2_font_helvR10_tf, u8g2_font_helvR08_tf}), s);
    };
    tag(y + 66, "Heute", heute.heute);
    tag(y + 90, "Morgen", heute.morgen);
  } else text(24, y + 10, u8g2_font_helvR14_tf, "Wetter gerade nicht verfügbar");

  int x2 = W / 2 + 24;
  if (heute.pegelOk) {
    text(x2, y + 10, u8g2_font_helvB24_tf, heute.steigt ? "Flut" : "Ebbe");
    text(x2 + textW(u8g2_font_helvB24_tf, heute.steigt ? "Flut" : "Ebbe") + 12, y + 10, u8g2_font_helvR14_tf,
         heute.steigt ? "- das Wasser steigt" : "- das Wasser fällt");
    auto zeile = [&](int yy, const char* name, time_t t) {
      if (!t) return;
      text(x2, yy, u8g2_font_helvR12_tf, String(name));
      text(x2 + 140, yy, u8g2_font_helvB12_tf, "ca. " + dayWord(t) + ", " + hhmm(t) + " Uhr");
    };
    // das nähere Ereignis zuerst
    if (heute.naechsteHW && heute.naechsteNW && heute.naechsteNW < heute.naechsteHW) {
      zeile(y + 42, "Niedrigwasser", heute.naechsteNW); zeile(y + 66, "Hochwasser", heute.naechsteHW);
    } else { zeile(y + 42, "Hochwasser", heute.naechsteHW); zeile(y + 66, "Niedrigwasser", heute.naechsteNW); }
    text(x2, y + 90, u8g2_font_helvR10_tf, "Pegel Cuxhaven Steubenhöft, Zeiten geschätzt");
  } else text(x2, y + 10, u8g2_font_helvR14_tf, "Gezeiten gerade nicht verfügbar");

  // Hinweise ganz unten rechts (nur wenn nötig)
  String note;
  if (batPercent(batV) < 15) note = "Akku " + String(batPercent(batV)) + " % - bitte laden";
  else if (lastErr.length() && (!wlan.ok || wlan.cached)) note = lastErr;
  if (note.length()) { int w = textW(u8g2_font_helvR10_tf, note); epd.fillRect(W - w - 16, 480 - 22, w + 16, 22, GxEPD_WHITE); text(W - w - 8, 480 - 6, u8g2_font_helvR10_tf, note); }
}

void showMain() {
  epdBegin();
  epd.setFullWindow(); epd.firstPage();
  do { epd.fillScreen(GxEPD_WHITE); drawMain(); } while (epd.nextPage());
  epd.hibernate();
}

void showMessage(const String& t, const std::vector<String>& lines, const String& qr = "") {
  epdBegin();
  epd.setFullWindow(); epd.firstPage();
  do {
    epd.fillScreen(GxEPD_WHITE);
    epd.fillRect(0, 0, 800, 64, GxEPD_BLACK);
    textInv(24, 44, u8g2_font_helvB24_tf, t);
    int y = 120;
    for (auto& l : lines) { text(28, y, u8g2_font_helvR18_tf, l); y += 38; }
    if (qr.length()) drawQr(qr, 800 - 24 - 240, 90, 240);
    text(28, 466, u8g2_font_helvR10_tf, String("Pagurus E-Ink ") + FW_VERSION + "  ·  " + devId);
  } while (epd.nextPage());
  epd.hibernate();
}

// ======================= WLAN =======================
bool wifiConnect(uint32_t timeoutMs) {
  WiFi.mode(WIFI_STA); WiFi.setHostname(devId.c_str()); WiFi.persistent(false);
  if (rtcChannel > 0 && rtcFails == 0) WiFi.begin(cfg.ssid.c_str(), cfg.pass.c_str(), rtcChannel, rtcBssid);   // schneller Wiederanlauf
  else WiFi.begin(cfg.ssid.c_str(), cfg.pass.c_str());
  uint32_t t0 = millis();
  while (WiFi.status() != WL_CONNECTED && millis() - t0 < timeoutMs) {
    delay(50);
    if (rtcChannel > 0 && millis() - t0 > 5000 && millis() - t0 < 5100) { WiFi.disconnect(); WiFi.begin(cfg.ssid.c_str(), cfg.pass.c_str()); }
  }
  if (WiFi.status() != WL_CONNECTED) { rtcChannel = 0; return false; }
  rtcChannel = WiFi.channel(); memcpy(rtcBssid, WiFi.BSSID(), 6);
  return true;
}

void syncTime() {
  configTzTime(TZ_BERLIN, "pool.ntp.org", "time.google.com");
  time_t now = time(nullptr);
  if (timeValid() && now - rtcLastNtp < 12 * 3600) return;     // RTC läuft im Tiefschlaf weiter
  uint32_t t0 = millis();
  while (millis() - t0 < 6000) { struct tm tmp; if (getLocalTime(&tmp, 200) && timeValid()) break; }
  if (timeValid()) rtcLastNtp = time(nullptr);
}

// ======================= MQTT =======================
void mqttReport() {
  if (!cfg.mqEnable || !cfg.mqServer.length()) return;
  WiFiClient net; PubSubClient mq(net);
  String host = cfg.mqServer; int port = 1883; int c = host.indexOf(':');
  if (c > 0) { port = host.substring(c + 1).toInt(); host = host.substring(0, c); }
  mq.setServer(host.c_str(), port); mq.setBufferSize(1024); mq.setSocketTimeout(4);
  if (!mq.connect(devId.c_str(), cfg.mqUser.c_str(), cfg.mqPass.c_str())) return;
  String pre = cfg.mqPrefix.length() ? cfg.mqPrefix : devId;
  JsonDocument d; String s;
  d["id"] = 0; d["battery"]["V"] = roundf(batV * 100) / 100; d["battery"]["percent"] = batPercent(batV); d["external"]["present"] = false;
  serializeJson(d, s); mq.publish((pre + "/status/devicepower:0").c_str(), s.c_str(), true);
  d.clear(); s = "";
  d["wlan_ok"] = wlan.ok; d["aktiv"] = wlan.aktiv; d["ssid"] = wlan.ssid; d["wetter"] = heute.wetterOk; d["pegel"] = heute.pegelOk;
  d["rssi"] = WiFi.RSSI(); d["fw"] = FW_VERSION; d["boots"] = rtcBoots; if (lastErr.length()) d["error"] = lastErr;
  serializeJson(d, s); mq.publish((pre + "/status/eink:0").c_str(), s.c_str(), true);
  d.clear(); s = "";
  d["name"] = cfg.name.length() ? cfg.name : devId; d["id"] = devId; d["model"] = DEV_MODEL; d["app"] = "EInkGuest"; d["ver"] = FW_VERSION;
  d["mac"] = WiFi.macAddress(); d["ip"] = WiFi.localIP().toString(); d["sleepy"] = true; d["interval_min"] = cfg.interval;
  serializeJson(d, s); mq.publish((pre + "/info").c_str(), s.c_str(), true);
  mq.publish((pre + "/online").c_str(), "true", true);
  mq.loop(); delay(50); mq.disconnect();
}

// ======================= Update =======================
int verCmp(const String& a, const String& b) {
  int ia = 0, ib = 0;
  while (ia < (int)a.length() || ib < (int)b.length()) {
    int da = a.indexOf('.', ia), db = b.indexOf('.', ib);
    long na = a.substring(ia, da < 0 ? a.length() : da).toInt(), nb = b.substring(ib, db < 0 ? b.length() : db).toInt();
    if (na != nb) return na > nb ? 1 : -1;
    ia = da < 0 ? a.length() : da + 1; ib = db < 0 ? b.length() : db + 1;
  }
  return 0;
}
String resolveUrl(const String& base, const String& rel) {
  if (rel.startsWith("http")) return rel;
  return base.substring(0, base.lastIndexOf('/') + 1) + rel;
}

// true = Update installiert (Neustart folgt)
bool otaCheckInstall() {
  WiFiClientSecure sec; WiFiClient plain; HTTPClient http;
  if (!openUrl(http, sec, plain, cfg.updUrl)) return false;
  http.useHTTP10(true);
  if (http.GET() != 200) { http.end(); return false; }
  JsonDocument filter; filter["version"] = true; filter["files"][DEV_VARIANT] = true;
  JsonDocument d; DeserializationError e = deserializeJson(d, http.getStream(), DeserializationOption::Filter(filter)); http.end();
  if (e) return false;
  JsonVariantConst f = d["files"][DEV_VARIANT];
  String ver = f["version"] | (d["version"] | "");
  if (!ver.length() || !f["url"].is<const char*>() || verCmp(ver, FW_VERSION) <= 0) return false;
  String url = resolveUrl(cfg.updUrl, f["url"].as<const char*>()), sha = f["sha256"] | ""; sha.toLowerCase();
  WiFiClientSecure sec2; WiFiClient plain2; HTTPClient h2;
  if (!openUrl(h2, sec2, plain2, url, 20000)) return false;
  h2.useHTTP10(true);
  if (h2.GET() != 200) { h2.end(); return false; }
  int len = h2.getSize();
  if (!Update.begin(len > 0 ? len : UPDATE_SIZE_UNKNOWN)) { h2.end(); return false; }
  mbedtls_sha256_context ctx; mbedtls_sha256_init(&ctx); mbedtls_sha256_starts(&ctx, 0);
  WiFiClient* s = h2.getStreamPtr(); uint8_t buf[2048]; int got = 0; uint32_t last = millis();
  while ((len < 0 || got < len) && (h2.connected() || s->available())) {
    if (millis() - last > 20000) break;
    int n = s->available(); if (n > 0) n = s->read(buf, min(n, (int)sizeof buf));
    if (n > 0) { mbedtls_sha256_update(&ctx, buf, n); if (Update.write(buf, n) != (size_t)n) break; got += n; last = millis(); }
    else delay(2);
  }
  h2.end();
  uint8_t hh[32]; mbedtls_sha256_finish(&ctx, hh); mbedtls_sha256_free(&ctx);
  char hex[65]; for (int i = 0; i < 32; i++) sprintf(hex + i * 2, "%02x", hh[i]);
  if ((len > 0 && got != len) || (sha.length() && sha != hex)) { Update.abort(); lastErr = "Update verworfen"; return false; }
  return Update.end(true);
}

// ======================= Schlaf =======================
void goSleep(uint32_t seconds) {
  digitalWrite(LED_PIN, HIGH);
  WiFi.disconnect(true); WiFi.mode(WIFI_OFF);
  esp_sleep_enable_ext1_wakeup((1ULL << KEY0) | (1ULL << KEY1) | (1ULL << KEY2), ESP_EXT1_WAKEUP_ANY_LOW);
  if (seconds) esp_sleep_enable_timer_wakeup((uint64_t)seconds * 1000000ULL);
  Serial.printf("Schlafe %u s\n", seconds); Serial.flush();
  esp_deep_sleep_start();
}

uint32_t sleepSeconds() {
  uint32_t s = cfg.interval * 60;
  time_t now = time(nullptr);
  if (timeValid()) {
    // auf volle Intervalle ausrichten (z. B. :00/:30), damit die Anzeige zu festen Zeiten wechselt
    s = cfg.interval * 60 - (now % (cfg.interval * 60)) + 20;
    if (wlan.wechsel > now && (uint32_t)(wlan.wechsel - now) + 30 < s) s = wlan.wechsel - now + 30;   // WLAN-Wechsel nicht verpassen
  }
  if (rtcFails > 0) s = min<uint32_t>(s, rtcFails < 3 ? 300 : 900 * min<uint32_t>(rtcFails - 2, 4));   // bei Fehlern früher erneut
  return max<uint32_t>(s, 60);
}

// ======================= Einrichtung =======================
WebServer web(80);
DNSServer dns;

String esc(const String& s) { String o; for (char c : s) { if (c == '&') o += "&amp;"; else if (c == '<') o += "&lt;"; else if (c == '"') o += "&quot;"; else o += c; } return o; }
String field(const char* label, const char* name, const String& val, const char* type = "text", const char* hint = "") {
  return String("<label>") + label + "<input name=\"" + name + "\" type=\"" + type + "\" value=\"" + (strcmp(type, "password") ? esc(val) : "") +
         "\"" + (strcmp(type, "password") ? "" : " placeholder=\"(unverändert)\"") + "></label>" + (hint[0] ? String("<small>") + hint + "</small>" : "");
}

void handleRoot() {
  String h = F("<!doctype html><html lang=de><meta charset=utf-8><meta name=viewport content='width=device-width,initial-scale=1'>"
               "<title>Pagurus E-Ink</title><style>body{font:16px system-ui;margin:0 auto;max-width:560px;padding:16px;background:#f4f5f7;color:#111}"
               "h1{font-size:22px}fieldset{border:1px solid #ccd;border-radius:8px;margin:12px 0;background:#fff}label{display:block;margin:8px 0 2px}"
               "input,select{width:100%;box-sizing:border-box;padding:8px;font:inherit}small{color:#667}button{padding:10px 18px;font:inherit;margin-top:8px}</style>"
               "<h1>Pagurus E-Ink-Gästeanzeige</h1><form method=post action=/save>");
  h += "<p><small>" + devId + " · Version " FW_VERSION " · Akku " + String(batV, 2) + " V (" + batPercent(batV) + " %)</small></p>";
  h += "<fieldset><legend>WLAN des Geräts</legend>" + field("Name (SSID)", "ssid", cfg.ssid) + field("Passwort", "pass", "", "password") + "</fieldset>";
  h += "<fieldset><legend>Anzeige</legend>" + field("Gerätename", "name", cfg.name) + field("Überschrift", "title", cfg.title, "text", "Bei aktivem Aufenthalt wird der Gastname angehängt.") +
       field("Gäste-WLAN-Schnittstelle", "wlanUrl", cfg.wlanUrl, "text", "http://&lt;LXC-IP&gt;:8080/tv/&lt;tv_token&gt;.json aus gaeste_wlan.py") +
       field("Festes WLAN (nur ohne Schnittstelle): Name", "fbSsid", cfg.fbSsid) + field("Festes WLAN: Passwort", "fbPass", cfg.fbPass) +
       field("Wetter und Pegel", "heute", cfg.heuteUrl, "text", "heute.php der Ferienwohnungsseite, leer = aus") +
       field("Aktualisieren alle … Minuten", "intv", String(cfg.interval), "number", "5–720; 30 hält mit dem Akku etwa 3 Monate") + "</fieldset>";
  h += "<fieldset><legend>MQTT (Pagurus Cloud)</legend><label><input type=checkbox name=mqEn style='width:auto'" + String(cfg.mqEnable ? " checked" : "") + "> aktiv</label>" +
       field("Server:Port", "mqSrv", cfg.mqServer) + field("Benutzer", "mqUser", cfg.mqUser) + field("Passwort", "mqPass", "", "password") +
       field("Präfix", "mqPre", cfg.mqPrefix, "text", ("leer = " + devId).c_str()) + "</fieldset>";
  h += "<fieldset><legend>Update</legend><label><input type=checkbox name=updAuto style='width:auto'" + String(cfg.updAuto ? " checked" : "") +
       "> automatisch (einmal täglich)</label>" + field("update.json", "updUrl", cfg.updUrl) + "</fieldset>";
  h += F("<button>Speichern und neu starten</button></form>"
         "<fieldset><legend>Firmware von Hand</legend><form method=post action=/update enctype=multipart/form-data>"
         "<input type=file name=fw accept=.bin><button>Hochladen</button></form></fieldset></html>");
  web.send(200, "text/html; charset=utf-8", h);
}

void handleSave() {
  auto arg = [&](const char* n, String& dst) { if (web.hasArg(n)) { dst = web.arg(n); dst.trim(); } };
  arg("ssid", cfg.ssid); arg("name", cfg.name); arg("title", cfg.title); arg("wlanUrl", cfg.wlanUrl);
  arg("fbSsid", cfg.fbSsid); arg("fbPass", cfg.fbPass); arg("heute", cfg.heuteUrl);
  arg("mqSrv", cfg.mqServer); arg("mqUser", cfg.mqUser); arg("mqPre", cfg.mqPrefix); arg("updUrl", cfg.updUrl);
  if (web.arg("pass").length()) cfg.pass = web.arg("pass");
  if (web.arg("mqPass").length()) cfg.mqPass = web.arg("mqPass");
  if (web.hasArg("intv")) cfg.interval = constrain(web.arg("intv").toInt(), 5, 720);
  cfg.mqEnable = web.hasArg("mqEn"); cfg.updAuto = web.hasArg("updAuto");
  if (!cfg.updUrl.length()) cfg.updUrl = DEF_UPD_URL;
  saveCfg();
  web.send(200, "text/html; charset=utf-8", "<meta charset=utf-8><p style='font:18px system-ui'>Gespeichert. Das Gerät startet neu und zeigt gleich die Gästeanzeige.</p>");
  rtcHash = 0; rtcChannel = 0; rtcFails = 0;
  delay(800); ESP.restart();
}

void setupMode() {
  uint8_t m[6]; WiFi.macAddress(m);
  char ap[32]; snprintf(ap, sizeof ap, "%s-%02x%02x%02x", DEV_PREFIX, m[3], m[4], m[5]);
  WiFi.mode(cfg.ssid.length() ? WIFI_AP_STA : WIFI_AP);
  WiFi.softAPConfig(IPAddress(192, 168, 4, 1), IPAddress(192, 168, 4, 1), IPAddress(255, 255, 255, 0));
  WiFi.softAP(ap);
  String ipSta;
  if (cfg.ssid.length()) {
    WiFi.begin(cfg.ssid.c_str(), cfg.pass.c_str());
    uint32_t t0 = millis(); while (WiFi.status() != WL_CONNECTED && millis() - t0 < 10000) delay(100);
    if (WiFi.status() == WL_CONNECTED) ipSta = WiFi.localIP().toString();
  }
  dns.start(53, "*", IPAddress(192, 168, 4, 1));
  web.on("/", handleRoot);
  web.on("/save", HTTP_POST, handleSave);
  web.on("/update", HTTP_POST, []() {
    bool ok = !Update.hasError();
    web.send(200, "text/plain; charset=utf-8", ok ? "Update ok – Neustart" : "Update fehlgeschlagen");
    delay(800); if (ok) ESP.restart();
  }, []() {
    HTTPUpload& u = web.upload();
    if (u.status == UPLOAD_FILE_START) Update.begin(UPDATE_SIZE_UNKNOWN);
    else if (u.status == UPLOAD_FILE_WRITE) Update.write(u.buf, u.currentSize);
    else if (u.status == UPLOAD_FILE_END) Update.end(true);
  });
  web.onNotFound([]() { web.sendHeader("Location", "http://192.168.4.1/"); web.send(302, "text/plain", ""); });
  web.begin();

  std::vector<String> l = {"1. Mit dem WLAN  " + String(ap) + "  verbinden", "2. http://192.168.4.1 öffnen (QR-Code)",
                           "3. WLAN, Gäste-WLAN-Adresse und MQTT eintragen"};
  if (ipSta.length()) l.push_back("Im Heimnetz auch: http://" + ipSta);
  l.push_back(""); l.push_back("Ohne Eingabe nach " + String(SETUP_MINUTES) + " Minuten zurück zur Anzeige.");
  showMessage("Einrichtung", l, "WIFI:T:nopass;S:" + qrEsc(ap) + ";;");
  digitalWrite(LED_PIN, LOW);
  uint32_t t0 = millis();
  while (millis() - t0 < SETUP_MINUTES * 60000UL) { dns.processNextRequest(); web.handleClient(); delay(2); }
  rtcHash = 0;
  if (!cfg.ssid.length()) goSleep(0);       // ohne Einrichtung nur per Taste wieder aufwachen
  ESP.restart();
}

// ======================= Ablauf =======================
bool buttonHeld(uint32_t ms) {
  uint32_t t0 = millis();
  while (millis() - t0 < ms) {
    if (digitalRead(KEY0) && digitalRead(KEY1) && digitalRead(KEY2)) return false;
    digitalWrite(LED_PIN, ((millis() - t0) / 250) % 2 ? HIGH : LOW);
    delay(20);
  }
  return true;
}

void setup() {
  Serial.begin(115200);
  rtcBoots++;
  pinMode(LED_PIN, OUTPUT); digitalWrite(LED_PIN, HIGH);
  pinMode(KEY0, INPUT_PULLUP); pinMode(KEY1, INPUT_PULLUP); pinMode(KEY2, INPUT_PULLUP);
  setenv("TZ", TZ_BERLIN, 1); tzset();
  uint8_t m[6]; WiFi.macAddress(m);
  char b[13]; snprintf(b, sizeof b, "%02x%02x%02x%02x%02x%02x", m[0], m[1], m[2], m[3], m[4], m[5]);
  devId = String(DEV_PREFIX) + "-" + b;
  loadCfg();
  batV = readBattery();
  esp_sleep_wakeup_cause_t why = esp_sleep_get_wakeup_cause();
  bool byButton = why == ESP_SLEEP_WAKEUP_EXT1;
  Serial.printf("\nPagurus E-Ink %s, Weckgrund %d, Akku %.2f V\n", FW_VERSION, (int)why, batV);

  if (byButton || why == ESP_SLEEP_WAKEUP_UNDEFINED) {
    digitalWrite(LED_PIN, LOW);
    if (buttonHeld(SETUP_HOLD_MS)) setupMode();
  }
  if (!cfg.ssid.length()) setupMode();
  if (batV > 2.5f && batV < BAT_EMPTY_V) {                  // bei 0 V hängt das Gerät am USB ohne Akku
    showMessage("Akku leer", {"Bitte über USB-C aufladen.", "Danach eine Taste drücken."});
    goSleep(0);
  }
  if (byButton) rtcHash = 0;                               // Tastendruck: auf jeden Fall neu zeichnen

  bool net = wifiConnect(15000);
  if (net) {
    syncTime();
    if (fetchWlan()) rtcFails = 0; else { rtcFails++; wlanFromCache(); }
    fetchHeute();
    mqttReport();
    time_t now = time(nullptr);
    if (cfg.updAuto && timeValid() && now - rtcLastUpd > 86400 && (batV < 2.5f || batV > BAT_UPDATE_V)) {
      rtcLastUpd = now;
      if (otaCheckInstall()) { showMessage("Update", {"Neue Firmware installiert.", "Startet neu ..."}); ESP.restart(); }
    }
  } else {
    rtcFails++; lastErr = "Kein WLAN (" + cfg.ssid + ")";
  }

  // Bild nur bei geänderten Inhalten neu zeichnen. Ohne Netz: altes Bild stehen lassen, erst nach
  // 3 Fehlversuchen mit dem gespeicherten WLAN-Stand und Hinweis neu zeichnen
  if (net || rtcFails >= 3) {
    if (!net) wlanFromCache();
    uint32_t h = contentHash();
    if (h != rtcHash) { showMain(); rtcHash = h; }
  }
  goSleep(sleepSeconds());
}

void loop() {}
