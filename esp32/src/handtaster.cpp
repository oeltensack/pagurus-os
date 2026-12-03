// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 D.Koch – Pagurus OS
//
// Pagurus Handtaster (ESP-01S, Batterie): Taster drücken -> ESP wacht auf, verbindet sich mit dem WLAN, schickt
// Switch.Set {on:true, toggle_after:<s>} direkt an das Zielgerät (z. B. die Türfalle) und schläft wieder.
// Kein Server, keine Cloud nötig – das Zielgerät schaltet selbst wieder ab.
//
// Anschluss:  Taster zwischen RST und GND (Wecken aus dem Tiefschlaf geht beim ESP-01S nur über RST).
//             EN/CH_PD an VCC (beim ESP-01S schon auf der Platine). GPIO2 = blaue LED (Rückmeldung).
// Rückmeldung: 1× lang = ausgelöst, 3× kurz = Fehler (WLAN oder Zielgerät), Dauerblinken = Einrichtung.
// Einrichtung: beim ersten Start oder 2× kurz hintereinander drücken -> WLAN „Pagurus-Handtaster-XXXX“,
//             http://192.168.4.1 (nach 5 min ohne Eingabe schläft er wieder).
#ifdef DEV_HANDTASTER

#include <Arduino.h>
#include <ESP8266WiFi.h>
#include <ESP8266WebServer.h>
#include <ESP8266HTTPClient.h>
#include <EEPROM.h>

#define LED 2                 // blaue LED des ESP-01S, aktiv LOW
#define CFG_MAGIC 0x50414731  // "PAG1"
#define RTC_MAGIC 0x48545354  // "HTST"

struct Cfg {
  uint32_t magic;
  char ssid[33], pass[65];
  uint32_t ip, gw, mask, dns;   // 0 = DHCP
  char host[64];                // Zielgerät (IP oder Name)
  char tpass[33];               // Passwort des Zielgeräts (Benutzer admin), leer = ohne
  uint8_t sw;                   // Schaltkanal
  float secs;                   // Einschaltdauer
  uint8_t ch, bssid[6];         // zuletzt genutzter Zugangspunkt (schnelles Verbinden)
};
struct Rtc { uint32_t magic, armed; };

Cfg cfg;
ESP8266WebServer server(80);

static void led(bool on) { digitalWrite(LED, on ? LOW : HIGH); }
static void blink(int n, int ms) { for (int i = 0; i < n; i++) { led(true); delay(ms); led(false); delay(ms); } }

static void saveCfg() { EEPROM.put(0, cfg); EEPROM.commit(); }

static void sleepNow() {
  Rtc r = {RTC_MAGIC, 0};
  ESP.rtcUserMemoryWrite(0, (uint32_t*)&r, sizeof(r));
  led(false);
  WiFi.disconnect(true);
  ESP.deepSleep(0);           // bis zum nächsten Druck auf RST
  delay(100);
}

static String ip2s(uint32_t v) { return v ? IPAddress(v).toString() : String(""); }
static uint32_t s2ip(const String& s) { IPAddress a; return a.fromString(s) ? (uint32_t)a : 0; }
static String esc(const char* s) {
  String o; for (const char* p = s; *p; p++) { if (*p == '"') o += "&quot;"; else if (*p == '<') o += "&lt;"; else if (*p == '&') o += "&amp;"; else o += *p; }
  return o;
}

// ---------------- Einrichtung (Zugangspunkt) ----------------
static void portal() {
  char ap[32]; snprintf(ap, sizeof(ap), "Pagurus-Handtaster-%04X", (unsigned)(ESP.getChipId() & 0xFFFF));
  WiFi.persistent(false);
  WiFi.mode(WIFI_AP);
  WiFi.softAP(ap);
  server.on("/", HTTP_GET, []() {
    String h = F("<!doctype html><meta charset=utf-8><meta name=viewport content='width=device-width'>"
                 "<title>Pagurus Handtaster</title><style>body{font-family:sans-serif;max-width:420px;margin:20px auto;padding:0 12px}"
                 "input{width:100%;padding:6px;margin:2px 0 10px;box-sizing:border-box}button{padding:10px 20px}</style>"
                 "<h2>Pagurus Handtaster</h2><form method=post action=/save>");
    auto f = [&](const char* l, const char* n, const String& v, const char* t = "text") {
      h += "<label>"; h += l; h += "</label><input name="; h += n; h += " type="; h += t; h += " value=\""; h += v; h += "\">";
    };
    f("WLAN-Name", "ssid", esc(cfg.ssid));
    f("WLAN-Passwort (leer = unverändert)", "pass", "", "password");
    f("Feste IP (leer = DHCP, fest ist schneller)", "ip", ip2s(cfg.ip));
    f("Gateway", "gw", ip2s(cfg.gw));
    f("Netzmaske", "mask", ip2s(cfg.mask ? cfg.mask : (uint32_t)IPAddress(255, 255, 255, 0)));
    f("DNS", "dns", ip2s(cfg.dns));
    f("Zielgerät (IP)", "host", esc(cfg.host));
    f("Passwort Zielgerät (leer = ohne/unverändert)", "tpass", "", "password");
    f("Schaltkanal", "sw", String(cfg.sw));
    f("Einschaltdauer (s)", "secs", String(cfg.secs, 1));
    h += F("<button>Speichern</button></form><p><small>Pagurus OS " FW_VERSION "</small>");
    server.send(200, "text/html", h);
  });
  server.on("/save", HTTP_POST, []() {
    strlcpy(cfg.ssid, server.arg("ssid").c_str(), sizeof(cfg.ssid));
    if (server.arg("pass").length()) strlcpy(cfg.pass, server.arg("pass").c_str(), sizeof(cfg.pass));
    cfg.ip = s2ip(server.arg("ip")); cfg.gw = s2ip(server.arg("gw")); cfg.mask = s2ip(server.arg("mask")); cfg.dns = s2ip(server.arg("dns"));
    strlcpy(cfg.host, server.arg("host").c_str(), sizeof(cfg.host));
    if (server.arg("tpass").length()) strlcpy(cfg.tpass, server.arg("tpass").c_str(), sizeof(cfg.tpass));
    cfg.sw = server.arg("sw").toInt();
    cfg.secs = server.arg("secs").toFloat(); if (cfg.secs <= 0 || cfg.secs > 60) cfg.secs = 3;
    cfg.ch = 0; memset(cfg.bssid, 0, 6);
    cfg.magic = CFG_MAGIC;
    saveCfg();
    server.send(200, "text/html", F("<meta charset=utf-8>Gespeichert – der Taster schläft jetzt. Zum Testen drücken."));
    delay(500);
    sleepNow();
  });
  server.begin();
  uint32_t t0 = millis();
  while (millis() - t0 < 300000) {          // 5 min
    server.handleClient();
    led((millis() / 250) % 2);
    delay(2);
  }
  sleepNow();
}

// ---------------- Auslösen ----------------
static bool connect() {
  WiFi.persistent(false);
  WiFi.mode(WIFI_STA);
  if (cfg.ip) WiFi.config(IPAddress(cfg.ip), IPAddress(cfg.gw), IPAddress(cfg.mask), IPAddress(cfg.dns ? cfg.dns : cfg.gw));
  bool fast = cfg.ch > 0;
  for (int pass = 0; pass < 2; pass++) {
    if (fast) WiFi.begin(cfg.ssid, cfg.pass, cfg.ch, cfg.bssid, true);
    else WiFi.begin(cfg.ssid, cfg.pass);
    uint32_t t0 = millis();
    while (WiFi.status() != WL_CONNECTED && millis() - t0 < (fast ? 4000u : 10000u)) delay(10);
    if (WiFi.status() == WL_CONNECTED) {
      if (WiFi.channel() != cfg.ch || memcmp(WiFi.BSSID(), cfg.bssid, 6)) {   // Zugangspunkt merken
        cfg.ch = WiFi.channel(); memcpy(cfg.bssid, WiFi.BSSID(), 6); saveCfg();
      }
      return true;
    }
    if (!fast) break;
    fast = false;                             // gemerkter Zugangspunkt weg -> normal suchen
    WiFi.disconnect();
  }
  return false;
}

static bool trigger() {
  WiFiClient c;
  HTTPClient http;
  http.setTimeout(3000);
  String url = String("http://") + cfg.host + "/rpc/Switch.Set?id=" + cfg.sw + "&on=true&toggle_after=" + String(cfg.secs, 1);
  if (!http.begin(c, url)) return false;
  if (cfg.tpass[0]) http.setAuthorization("admin", cfg.tpass);
  int code = http.GET();
  http.end();
  return code == 200;
}

void setup() {
  pinMode(LED, OUTPUT);
  led(true);
  EEPROM.begin(sizeof(Cfg));
  EEPROM.get(0, cfg);
  if (cfg.magic != CFG_MAGIC) { memset(&cfg, 0, sizeof(cfg)); cfg.secs = 3; portal(); }

  // 2× kurz drücken -> Einrichtung: der erste Start ist noch "scharf", wenn der zweite kommt
  Rtc r;
  ESP.rtcUserMemoryRead(0, (uint32_t*)&r, sizeof(r));
  if (r.magic == RTC_MAGIC && r.armed) portal();
  r = {RTC_MAGIC, 1};
  ESP.rtcUserMemoryWrite(0, (uint32_t*)&r, sizeof(r));

  bool ok = connect() && trigger();
  led(false);
  if (ok) { delay(100); led(true); delay(700); led(false); }
  else blink(3, 150);
  sleepNow();
}

void loop() {}

#endif  // DEV_HANDTASTER
