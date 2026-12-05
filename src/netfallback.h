// Ersatz-IP bei DHCP-Ausfall (ESP8266 + ESP32, Pagurus OS ab 1.26.0)
//
// Im DHCP-Betrieb merkt sich das Geraet die zuletzt bezogene Adresse (IP, Maske, Gateway, DNS) – gespeichert wird
// nur, wenn sie sich aendert. Ist das Geraet mit dem Access Point verbunden, bekommt aber NF_WAIT_MS lang keine
// Adresse (DHCP-Server weg, z. B. Router-Neustart oder Lease abgelaufen), nimmt es diese Adresse statisch – oder,
// falls eingestellt, eine feste Ersatz-IP. Solange die Ersatz-IP aktiv ist, fragt es jede Minute mit einem
// DHCPDISCOVER nach, ob wieder ein DHCP-Server antwortet; dann zurueck auf DHCP. Das Nachfragen kostet keine
// Verbindungsunterbrechung, nur der eigentliche Wechsel (einmal, wenige Sekunden).
//
// Das Hauptprogramm liefert nur das Speichern: nfLoadLease()/nfSaveLease() und nimmt in startSTA() nf.addr() als
// statische Adresse, wenn nf.active gesetzt ist.
#pragma once
#include <WiFiUdp.h>

#ifndef NF_WAIT_MS
#define NF_WAIT_MS 20000UL       // so lange ohne DHCP-Antwort warten (verbunden mit dem AP)
#endif
#define NF_PROBE_MS 60000UL      // Abstand der DHCP-Nachfragen bei aktiver Ersatz-IP

struct NfAddr {
  uint32_t ip = 0, mask = 0, gw = 0, dns = 0;
  bool ok() const { return ip && mask && gw; }
  bool operator==(const NfAddr& o) const { return ip == o.ip && mask == o.mask && gw == o.gw && dns == o.dns; }
};

inline String nfStr(uint32_t a) { return a ? IPAddress(a).toString() : String(""); }
inline uint32_t nfParse(const String& s) { IPAddress a; return a.fromString(s) ? (uint32_t)a : 0; }

struct NetFallback {
  String mode = "last";          // last = letzte DHCP-Adresse | static = feste Ersatz-IP | off
  NfAddr fixed;                  // feste Ersatz-IP (mode static)
  NfAddr lease; String leaseSsid;// zuletzt per DHCP bezogen
  bool active = false;           // Ersatz-IP gerade in Benutzung
  volatile bool assoc = false;   // mit dem AP verbunden (unabhaengig von der IP)
  volatile uint32_t assocMs = 0;
  uint32_t probeMs = 0, xid = 0, activeSince = 0, uses = 0;
  bool udpOpen = false;
  WiFiUDP udp;

  // Adresse, die als Ersatz genommen wird (ungueltig = keine Ersatz-IP moeglich)
  NfAddr addr(const String& ssid) const {
    if (mode == "static" && fixed.ok()) return fixed;
    if (mode == "last" && lease.ok() && leaseSsid == ssid) return lease;
    return NfAddr();
  }

  void begin() {
#ifdef ESP8266
    static WiFiEventHandler h1, h2;
    h1 = WiFi.onStationModeConnected([this](const WiFiEventStationModeConnected&) { assoc = true; assocMs = millis(); });
    h2 = WiFi.onStationModeDisconnected([this](const WiFiEventStationModeDisconnected&) { assoc = false; });
#else
    WiFi.onEvent([this](WiFiEvent_t, WiFiEventInfo_t) { assoc = true; assocMs = millis(); }, ARDUINO_EVENT_WIFI_STA_CONNECTED);
    WiFi.onEvent([this](WiFiEvent_t, WiFiEventInfo_t) { assoc = false; }, ARDUINO_EVENT_WIFI_STA_DISCONNECTED);
#endif
  }

  void closeUdp() { if (udpOpen) { udp.stop(); udpOpen = false; } }

  // Per DHCP verbunden: Adresse merken. true = geaendert, Aufrufer speichert.
  bool noteLease(const String& ssid) {
    NfAddr a;
    a.ip = (uint32_t)WiFi.localIP(); a.mask = (uint32_t)WiFi.subnetMask(); a.gw = (uint32_t)WiFi.gatewayIP();
    a.dns = (uint32_t)WiFi.dnsIP(0);
    if (!a.ok() || (a == lease && leaseSsid == ssid)) return false;
    lease = a; leaseSsid = ssid;
    return true;
  }

  void sendDiscover() {
    if (!udpOpen) { udpOpen = udp.begin(68); if (!udpOpen) return; }
    uint8_t m[6]; WiFi.macAddress(m);
    xid = (uint32_t)m[3] << 24 ^ (uint32_t)m[4] << 16 ^ (uint32_t)m[5] << 8 ^ millis();
    uint8_t p[260]; memset(p, 0, sizeof(p));
    p[0] = 1; p[1] = 1; p[2] = 6;                              // BOOTREQUEST, Ethernet, 6 Byte MAC
    p[4] = xid >> 24; p[5] = xid >> 16; p[6] = xid >> 8; p[7] = xid;
    p[10] = 0x80;                                              // Broadcast-Flag: Antwort als Broadcast
    memcpy(p + 28, m, 6);
    p[236] = 99; p[237] = 130; p[238] = 83; p[239] = 99;       // Magic Cookie
    uint8_t* o = p + 240;
    *o++ = 53; *o++ = 1; *o++ = 1;                             // DHCPDISCOVER
    *o++ = 61; *o++ = 7; *o++ = 1; memcpy(o, m, 6); o += 6;    // Client-ID = MAC
    *o++ = 55; *o++ = 3; *o++ = 1; *o++ = 3; *o++ = 6;         // Maske, Router, DNS
    *o++ = 255;
    udp.beginPacket(IPAddress(255, 255, 255, 255), 67);
    udp.write(p, o - p);
    udp.endPacket();
  }

  // Antwort eines DHCP-Servers auf unsere Nachfrage?
  bool gotReply() {
    if (!udpOpen) return false;
    bool hit = false;
    int n;
    while ((n = udp.parsePacket()) > 0) {
      uint8_t p[16];
      if (n >= 240 && udp.read(p, 8) == 8 && p[0] == 2 &&
          (((uint32_t)p[4] << 24) | ((uint32_t)p[5] << 16) | ((uint32_t)p[6] << 8) | p[7]) == xid) hit = true;
    }
    return hit;
  }

  // Im loop() aufrufen. dhcp = Geraet ist auf DHCP eingestellt, up = hat eine IP.
  // true = Adressmodus wechseln (Aufrufer verbindet neu, startSTA() beachtet active).
  bool loop(bool dhcp, bool up, const String& ssid) {
    uint32_t now = millis();
    if (!dhcp) { if (active) { active = false; closeUdp(); } return false; }
    if (!active) {
      if (mode != "off" && assoc && !up && now - assocMs > NF_WAIT_MS && addr(ssid).ok()) {
        active = true; activeSince = now; uses++; probeMs = now - NF_PROBE_MS + 15000UL;
        return true;
      }
      return false;
    }
    if (mode == "off" || !addr(ssid).ok()) { active = false; closeUdp(); return true; }
    if (!up) return false;
    if (gotReply()) { active = false; closeUdp(); return true; }   // DHCP wieder da
    if (now - probeMs > NF_PROBE_MS) {
      probeMs = now; sendDiscover();
      // Port 68 nicht zu bekommen (sollte nicht vorkommen): dann alle 30 min DHCP direkt versuchen
      if (!udpOpen && now - activeSince > 1800000UL) { active = false; return true; }
    }
    return false;
  }

  void toJson(JsonObject f, bool withLast) const {
    f["mode"] = mode;
    f["ip"] = nfStr(fixed.ip); f["netmask"] = nfStr(fixed.mask); f["gw"] = nfStr(fixed.gw); f["nameserver"] = nfStr(fixed.dns);
    if (withLast && lease.ok()) {
      JsonObject l = f["last"].to<JsonObject>();
      l["ip"] = nfStr(lease.ip); l["netmask"] = nfStr(lease.mask); l["gw"] = nfStr(lease.gw); l["nameserver"] = nfStr(lease.dns);
      l["ssid"] = leaseSsid;
    }
  }

  // config.sta.fallback aus WiFi.SetConfig uebernehmen; Fehlertext oder "" bei Erfolg
  String fromJson(JsonVariantConst f) {
    if (!f.is<JsonObjectConst>()) return "";
    String m = f["mode"].is<const char*>() ? String(f["mode"].as<const char*>()) : mode;
    if (m != "last" && m != "static" && m != "off") return "fallback.mode: last, static oder off";
    NfAddr x = fixed;
    if (f["ip"].is<const char*>()) x.ip = nfParse(f["ip"].as<const char*>());
    if (f["netmask"].is<const char*>()) x.mask = nfParse(f["netmask"].as<const char*>());
    if (f["gw"].is<const char*>()) x.gw = nfParse(f["gw"].as<const char*>());
    if (f["nameserver"].is<const char*>()) x.dns = nfParse(f["nameserver"].as<const char*>());
    if (m == "static" && !x.ok()) return "Ersatz-IP: ip, netmask und gw nötig";
    mode = m; fixed = x;
    return "";
  }

  void status(JsonObject o) const {
    o["fallback"] = active;
    if (active) o["fallback_s"] = (millis() - activeSince) / 1000;
    o["fallback_uses"] = uses;
  }
};
