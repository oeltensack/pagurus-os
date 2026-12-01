// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 D.Koch – Pagurus OS
//
// Alexa lokal (Zwischenloesung bis zur eigenen Sprachsteuerung), wie Tasmota "Emulation":
//   wemo – jeder Kanal als Belkin-WeMo-Steckdose (nur An/Aus). Kanal 1 auf Port 80, weitere ab 49153.
//   hue  – Hue-Bridge (API v1) auf Port 80, alle Kanaele als Lampen; Dimmer/Duo mit Helligkeit (Duo auch Farbtemperatur).
// Suche per SSDP (UDP 1900, 239.255.255.250). Kein Cloud-Skill noetig: "Alexa, suche Geräte".
// Wird aus main.cpp eingebunden (nutzt dort cfg, CH, setRelayC, Licht- und RF-Funktionen).
#pragma once
#include <WiFiUdp.h>

// 1-MB-Geraete: nur Hue (WeMo kostet Flash, das 1-MB-Update braucht Platz fuer Loader + Firmware)
#ifndef AX_WEMO
#define AX_WEMO (!FLASH_1M)
#endif
#define AX_MAX_WEMO 8                         // je WeMo ein eigener Port – bei mehr Geraeten Hue verwenden

WiFiUDP axUdp;
bool axUdpUp = false;
IPAddress axIp;
std::vector<ESP8266WebServer*> axSrv;         // WeMo ab Kanal 2 (Port 49153 …)
// Diagnose fuer Alexa.GetStatus: wo bleibt die Suche haengen?
struct { uint32_t search = 0, answered = 0, setup = 0, control = 0; String st, from, last; uint32_t lastMs = 0; } axDiag;
static void axNote(const String& what) { axDiag.last = what; axDiag.lastMs = millis(); }

static bool axWemo() { return AX_WEMO && cfg.alexa == "wemo"; }
static bool axHue() { return cfg.alexa == "hue"; }

// ---- Geraeteliste: Index i = 0..axN()-1, axKey(i) = feste Nummer (Hue-Lampe axKey+1) ----
#if HAS_RF
static RfEntry* axRf(int i) {
  int n = 0;
  for (auto& e : rfList) if (e.type == "switch" && n++ == i) return &e;
  return nullptr;
}
static int axN() { int n = 0; for (auto& e : rfList) if (e.type == "switch") n++; return n; }
static int axKey(int i) { RfEntry* e = axRf(i); return e ? e->id : -1; }
static String axName(int i) { RfEntry* e = axRf(i); return e && e->name.length() ? e->name : "Funk " + String(axKey(i)); }
static bool axOn(int i) { RfEntry* e = axRf(i); return e && e->state == 1; }
static int axDim() { return 0; }
static void axSet(int i, int on, int, int) { RfEntry* e = axRf(i); if (e && on >= 0) rfSwitch(*e, on, "alexa"); }
#else
static int axN() { return NCH; }
static int axKey(int i) { return i; }
static String axName(int i) {
  if (cfg.ch[i].name.length()) return cfg.ch[i].name;
  String n = cfg.name.length() ? cfg.name : devId;
  return NCH > 1 ? n + " " + String(i + 1) : n;
}
static bool axOn(int i) { return CH[i].on; }
#if HAS_LIGHT
static int axDim() { return 2; }              // Helligkeit + Farbtemperatur
static void axSet(int, int on, int bri, int ct) {
  if (bri >= 0 || ct >= 0) lightSet(bri, ct);
  if (on >= 0) setRelay(on, "alexa"); else if (bri >= 0 || ct >= 0) lightUpdate();
}
#elif HAS_DIM
static int axDim() { return 1; }              // Helligkeit
static void axSet(int, int on, int bri, int) {
  if (bri > 0) lightSet(bri);
  if (on >= 0) setRelay(on, "alexa"); else if (bri > 0) lightUpdate();
}
#else
static int axDim() { return 0; }
static void axSet(int i, int on, int, int) { if (on >= 0) setRelayC(i, on, "alexa"); }
#endif
#endif
static int axIdx(int key) { for (int i = 0; i < axN(); i++) if (axKey(i) == key) return i; return -1; }
static int axWemoN() { int n = axN(); return n > AX_MAX_WEMO ? AX_MAX_WEMO : n; }
static uint16_t axPort(int i) { return i == 0 ? 80 : 49152 + i; }

static String axSerial(int i) { char b[24]; snprintf(b, sizeof b, "201612K%08X%02X", ESP.getChipId(), axKey(i) & 0xFF); return b; }
static String axHueUuid() { String m = macStr; m.toLowerCase(); return "f6543a06-da50-11ba-8d8f-" + m; }
static String axHueBid() { return macStr.substring(0, 6) + "FFFE" + macStr.substring(6); }
static String axMacColon() {
  String m; for (int k = 0; k < 12; k += 2) { if (k) m += ':'; m += macStr.substring(k, k + 2); }
  m.toLowerCase(); return m;
}
static String axXml(String s) { s.replace("&", "&amp;"); s.replace("<", "&lt;"); s.replace(">", "&gt;"); return s; }

// Rumpf eines Requests (ESP8266WebServer legt ihn ausser bei Formularen immer unter "plain" ab)
static String axBody(ESP8266WebServer& s) { return s.arg("plain"); }

// ======================= WeMo =======================
static void wemoSetup(ESP8266WebServer& s, int i) {
  axDiag.setup++; axNote("setup.xml " + String(i) + " von " + s.client().remoteIP().toString());
  String x = F("<?xml version=\"1.0\"?><root xmlns=\"urn:Belkin:device-1-0\"><device>"
               "<deviceType>urn:Belkin:device:controllee:1</deviceType><friendlyName>");
  x += axXml(axName(i));
  x += F("</friendlyName><manufacturer>Belkin International Inc.</manufacturer><modelName>Socket</modelName>"
         "<modelNumber>3.1415</modelNumber><modelDescription>Belkin Plugin Socket 1.0</modelDescription><UDN>uuid:Socket-1_0-");
  x += axSerial(i); x += F("</UDN><serialNumber>"); x += axSerial(i);
  x += F("</serialNumber><presentationURL>http://"); x += WiFi.localIP().toString();
  x += F(":80/</presentationURL><binaryState>"); x += axOn(i) ? '1' : '0';
  x += F("</binaryState><serviceList><service><serviceType>urn:Belkin:service:basicevent:1</serviceType>"
         "<serviceId>urn:Belkin:serviceId:basicevent1</serviceId><controlURL>/upnp/control/basicevent1</controlURL>"
         "<eventSubURL>/upnp/event/basicevent1</eventSubURL><SCPDURL>/eventservice.xml</SCPDURL></service>"
         "<service><serviceType>urn:Belkin:service:metainfo:1</serviceType><serviceId>urn:Belkin:serviceId:metainfo1</serviceId>"
         "<controlURL>/upnp/control/metainfo1</controlURL><eventSubURL>/upnp/event/metainfo1</eventSubURL>"
         "<SCPDURL>/metainfoservice.xml</SCPDURL></service></serviceList></device></root>");
  s.send(200, "text/xml", x);
}

static void wemoControl(ESP8266WebServer& s, int i) {
  String b = axBody(s);
  axDiag.control++;
  const char* act = "Get";
  if (b.indexOf("SetBinaryState") >= 0) {
    act = "Set";
    int p = b.indexOf("<BinaryState>");
    if (p >= 0) { char v = b.charAt(p + 13); if (v == '1') axSet(i, 1, -1, -1); else if (v == '0') axSet(i, 0, -1, -1); }
  }
  axNote(String(act) + "BinaryState " + String(i) + " von " + s.client().remoteIP().toString());
  String x = F("<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" "
               "s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\"><s:Body><u:");
  x += act; x += F("BinaryStateResponse xmlns:u=\"urn:Belkin:service:basicevent:1\"><BinaryState>");
  x += axOn(i) ? '1' : '0';
  x += F("</BinaryState></u:"); x += act; x += F("BinaryStateResponse></s:Body></s:Envelope>");
  s.send(200, "text/xml", x);
}

static const char WEMO_SCPD[] PROGMEM =
  "<?xml version=\"1.0\"?><scpd xmlns=\"urn:Belkin:service-1-0\"><specVersion><major>1</major><minor>0</minor></specVersion>"
  "<actionList><action><name>SetBinaryState</name><argumentList><argument><retval/><name>BinaryState</name>"
  "<relatedStateVariable>BinaryState</relatedStateVariable><direction>in</direction></argument></argumentList></action>"
  "<action><name>GetBinaryState</name><argumentList><argument><retval/><name>BinaryState</name>"
  "<relatedStateVariable>BinaryState</relatedStateVariable><direction>out</direction></argument></argumentList></action>"
  "</actionList><serviceStateTable><stateVariable sendEvents=\"yes\"><name>BinaryState</name><dataType>Boolean</dataType>"
  "<defaultValue>0</defaultValue></stateVariable></serviceStateTable></scpd>";

static const char WEMO_META[] PROGMEM =
  "<?xml version=\"1.0\"?><scpd xmlns=\"urn:Belkin:service-1-0\"><specVersion><major>1</major><minor>0</minor></specVersion>"
  "<actionList><action><name>GetMetaInfo</name><argumentList><retval/><name>GetMetaInfo</name>"
  "<relatedStateVariable>MetaInfo</relatedStateVariable><direction>in</direction></argumentList></action></actionList>"
  "<serviceStateTable><stateVariable sendEvents=\"yes\"><name>MetaInfo</name><dataType>string</dataType>"
  "<defaultValue>0</defaultValue></stateVariable></serviceStateTable></scpd>";

static bool wemoHttp(ESP8266WebServer& s, int i) {
  if (i >= axN()) return false;
  const String& u = s.uri();
  if (u == "/setup.xml") { wemoSetup(s, i); return true; }
  if (u == "/upnp/control/basicevent1") { wemoControl(s, i); return true; }
  if (u == "/eventservice.xml") { s.send_P(200, "text/xml", WEMO_SCPD); return true; }
  if (u == "/metainfoservice.xml") { s.send_P(200, "text/xml", WEMO_META); return true; }
  if (u == "/upnp/control/metainfo1") { s.send(200, "text/xml", ""); return true; }
  if (u == "/upnp/event/basicevent1") { s.send(200, "text/plain", ""); return true; }
  return false;
}

// ======================= Hue =======================
static void hueLight(JsonObject o, int i) {
  JsonObject st = o["state"].to<JsonObject>();
  st["on"] = axOn(i);
#if HAS_LIGHT || HAS_DIM
  int b = (int)lroundf(lBri * 254 / 100.0f); st["bri"] = b < 1 ? 1 : b;
#endif
#if HAS_LIGHT
  st["ct"] = (int)lroundf(1000000.0f / lCt); st["colormode"] = "ct";
#endif
  st["alert"] = "none"; st["mode"] = "homeautomation"; st["reachable"] = true;
  int d = axDim();
  o["type"] = d == 2 ? "Color temperature light" : d == 1 ? "Dimmable light" : "On/Off light";
  o["name"] = axName(i).substring(0, 32);
  o["modelid"] = d == 2 ? "LTW001" : d == 1 ? "LWB010" : "LOM001";
  o["manufacturername"] = "Philips";
  o["productname"] = d == 2 ? "Hue ambiance lamp" : d == 1 ? "Hue white lamp" : "Hue Smart plug";
  char u[8]; snprintf(u, sizeof u, "-%02x", (axKey(i) + 1) & 0xFF);
  o["uniqueid"] = axMacColon() + ":00:11" + u;
  o["swversion"] = "1.46.13_r26312";
}

static void hueLights(JsonObject o) { for (int i = 0; i < axN(); i++) hueLight(o[String(axKey(i) + 1)].to<JsonObject>(), i); }

static void hueConfig(JsonObject o) {
  o["name"] = "Pagurus"; o["bridgeid"] = axHueBid(); o["mac"] = axMacColon();
  o["ipaddress"] = WiFi.localIP().toString(); o["netmask"] = WiFi.subnetMask().toString(); o["gateway"] = WiFi.gatewayIP().toString();
  o["dhcp"] = !cfg.staticIp; o["modelid"] = "BSB002"; o["swversion"] = "1941132080"; o["apiversion"] = "1.17.0";
  o["datastoreversion"] = "98"; o["linkbutton"] = false; o["portalservices"] = false; o["zigbeechannel"] = 15;
  o["factorynew"] = false; o["replacesbridgeid"] = nullptr; o["starterkitid"] = "";
}

static void hueSendJson(ESP8266WebServer& s, const JsonDocument& d) {
  String b; serializeJson(d, b); s.send(200, "application/json", b);
}

static void hueErr(ESP8266WebServer& s, int type, const String& addr, const String& desc) {
  JsonDocument d; JsonObject e = d.add<JsonObject>()["error"].to<JsonObject>();
  e["type"] = type; e["address"] = addr; e["description"] = desc;
  hueSendJson(s, d);
}

static void hueState(ESP8266WebServer& s, int key, int i) {
  axDiag.control++; axNote("Lampe " + String(key + 1) + " schalten von " + s.client().remoteIP().toString());
  JsonDocument req, res;
  if (deserializeJson(req, axBody(s)) || !req.is<JsonObject>()) { hueErr(s, 2, "/lights/" + String(key + 1) + "/state", "body contains invalid json"); return; }
  res.to<JsonArray>();
  String pre = "/lights/" + String(key + 1) + "/state/";
  int on = -1, bri = -1, ct = -1;
  if (req["on"].is<bool>()) { on = req["on"] ? 1 : 0; res.add<JsonObject>()["success"][pre + "on"] = (bool)on; }
#if HAS_LIGHT || HAS_DIM
  if (req["bri"].is<int>()) {
    int v = req["bri"]; v = v < 1 ? 1 : (v > 254 ? 254 : v);
    bri = (int)lroundf(v * 100 / 254.0f); if (bri < 1) bri = 1;
    res.add<JsonObject>()["success"][pre + "bri"] = v;
  }
#endif
#if HAS_LIGHT
  if (req["ct"].is<int>()) {
    int v = req["ct"]; v = v < 153 ? 153 : (v > 500 ? 500 : v);
    ct = (int)lroundf(1000000.0f / v);
    res.add<JsonObject>()["success"][pre + "ct"] = v;
  }
#endif
  axSet(i, on, bri, ct);
  hueSendJson(s, res);
}

static const char HUE_DESC[] PROGMEM =
  "<?xml version=\"1.0\"?><root xmlns=\"urn:schemas-upnp-org:device-1-0\"><specVersion><major>1</major><minor>0</minor></specVersion>"
  "<URLBase>http://%IP%:80/</URLBase><device><deviceType>urn:schemas-upnp-org:device:Basic:1</deviceType>"
  "<friendlyName>Pagurus (%IP%)</friendlyName><manufacturer>Royal Philips Electronics</manufacturer>"
  "<manufacturerURL>http://www.philips.com</manufacturerURL><modelDescription>Philips hue Personal Wireless Lighting</modelDescription>"
  "<modelName>Philips hue bridge 2012</modelName><modelNumber>929000226503</modelNumber><serialNumber>%SN%</serialNumber>"
  "<UDN>uuid:%UUID%</UDN></device></root>";

static bool hueHttp(ESP8266WebServer& s) {
  String u = s.uri();
  if (u == "/description.xml") {
    axDiag.setup++; axNote("description.xml von " + s.client().remoteIP().toString());
    String x = FPSTR(HUE_DESC);
    String m = macStr; m.toLowerCase();
    x.replace("%IP%", WiFi.localIP().toString()); x.replace("%SN%", m); x.replace("%UUID%", axHueUuid());
    s.send(200, "text/xml", x);
    return true;
  }
  if (u != "/api" && !u.startsWith("/api/")) return false;
  while (u.endsWith("/")) u.remove(u.length() - 1);
  if (u == "/api") {                           // Anmeldung: wie Tasmota ohne Link-Taste
    JsonDocument d; d.add<JsonObject>()["success"]["username"] = macStr;
    hueSendJson(s, d);
    return true;
  }
  // /api/<user>[/<bereich>[/<id>[/state]]]
  String rest = u.substring(5);
  int sl = rest.indexOf('/');
  String path = sl < 0 ? "" : rest.substring(sl + 1);
  JsonDocument d;
  if (path == "") {
    hueLights(d["lights"].to<JsonObject>()); d["groups"].to<JsonObject>();
    hueConfig(d["config"].to<JsonObject>());
    d["schedules"].to<JsonObject>(); d["scenes"].to<JsonObject>(); d["rules"].to<JsonObject>();
    d["sensors"].to<JsonObject>(); d["resourcelinks"].to<JsonObject>();
  } else if (path == "lights") hueLights(d.to<JsonObject>());
  else if (path == "config") hueConfig(d.to<JsonObject>());
  else if (path.startsWith("lights/")) {
    String sub = path.substring(7);
    int sl2 = sub.indexOf('/');
    int key = sub.substring(0, sl2 < 0 ? sub.length() : sl2).toInt() - 1;
    int i = axIdx(key);
    if (key < 0 || i < 0) { hueErr(s, 3, "/lights/" + sub, "resource, /lights/" + sub + ", not available"); return true; }
    if (sl2 >= 0 && sub.substring(sl2 + 1) == "state") {
      if (s.method() == HTTP_PUT || s.method() == HTTP_POST) { hueState(s, key, i); return true; }
      hueErr(s, 4, "/" + path, "method not available"); return true;
    }
    hueLight(d.to<JsonObject>(), i);
  } else d.to<JsonObject>();                   // groups, scenes … leer
  hueSendJson(s, d);
  return true;
}

// ======================= HTTP auf Port 80 (aus handleNotFound) =======================
bool alexaHttp() {
  if (axWemo()) return wemoHttp(server, 0);
  if (axHue()) return hueHttp(server);
  return false;
}

// ======================= SSDP =======================
static void axSend(const String& r) {
  axUdp.beginPacket(axUdp.remoteIP(), axUdp.remotePort());
  axUdp.write((const uint8_t*)r.c_str(), r.length());
  axUdp.endPacket();
}

static void wemoAnswer(const String& st) {
  String ip = WiFi.localIP().toString();
  bool belkin = st.indexOf("belkin") >= 0;
  for (int i = 0; i < axWemoN(); i++) {
    String sti = belkin ? "urn:Belkin:device:**" : "upnp:rootdevice";
    String r = F("HTTP/1.1 200 OK\r\nCACHE-CONTROL: max-age=86400\r\nDATE: Fri, 15 Apr 2016 04:56:29 GMT\r\nEXT:\r\nLOCATION: http://");
    r += ip; r += ':'; r += axPort(i);
    r += F("/setup.xml\r\nOPT: \"http://schemas.upnp.org/upnp/1/0/\"; ns=01\r\n01-NLS: b9200ebb-736d-4b93-bf03-835149d13983\r\n"
           "SERVER: Unspecified, UPnP/1.0, Unspecified\r\nST: ");
    r += sti; r += F("\r\nUSN: uuid:Socket-1_0-"); r += axSerial(i); r += "::"; r += sti;
    r += F("\r\nX-User-Agent: redsonic\r\n\r\n");
    axSend(r);
    delay(1);
  }
}

static void hueAnswer() {
  String head = F("HTTP/1.1 200 OK\r\nHOST: 239.255.255.250:1900\r\nCACHE-CONTROL: max-age=100\r\nEXT:\r\nLOCATION: http://");
  head += WiFi.localIP().toString();
  head += F(":80/description.xml\r\nSERVER: Linux/3.14.0 UPnP/1.0 IpBridge/1.24.0\r\nhue-bridgeid: ");
  head += axHueBid(); head += "\r\n";
  String uu = axHueUuid();
  axSend(head + "ST: upnp:rootdevice\r\nUSN: uuid:" + uu + "::upnp:rootdevice\r\n\r\n");
  axSend(head + "ST: uuid:" + uu + "\r\nUSN: uuid:" + uu + "\r\n\r\n");
  axSend(head + "ST: urn:schemas-upnp-org:device:basic:1\r\nUSN: uuid:" + uu + "\r\n\r\n");
}

static void axSsdp() {
  int len = axUdp.parsePacket();
  if (len <= 0) return;
  char b[512];
  int n = axUdp.read(b, sizeof b - 1);
  if (n <= 0) return;
  b[n] = 0;
  String p(b); p.toLowerCase();
  if (p.indexOf("m-search") < 0) return;
  axDiag.search++;
  int k = p.indexOf("st:");
  while (k > 0 && p[k - 1] != '\n') k = p.indexOf("st:", k + 1);   // Kopfzeile "ST:", nicht "HOST:"
  int e = k < 0 ? -1 : p.indexOf('\r', k);
  String st = k < 0 ? "" : p.substring(k + 3, e < 0 ? p.length() : e); st.trim();
  axDiag.st = st; axDiag.from = axUdp.remoteIP().toString() + ":" + String(axUdp.remotePort());
  // wie Tasmota: nach Teilstrings suchen (Echos schreiben ST unterschiedlich)
  bool any = st.indexOf("rootdevice") >= 0 || st.indexOf("ssdp:all") >= 0 || st.indexOf("ssdpsearch:all") >= 0;
  bool ok = false;
  if (axWemo() && (any || st.indexOf("belkin") >= 0)) { delay(random(5, 40)); wemoAnswer(st); ok = true; }
  else if (axHue() && (any || st.indexOf(":device:basic:1") >= 0)) { delay(random(5, 40)); hueAnswer(); ok = true; }
  if (ok) { axDiag.answered++; axNote("Suche beantwortet: " + st + " an " + axDiag.from); }
}

// ======================= Ein/Aus, Schleife =======================
static void axStopSrv() { for (auto s : axSrv) { s->stop(); delete s; } axSrv.clear(); }

void alexaLoop() {
  if (!AX_WEMO && cfg.alexa == "wemo") cfg.alexa = "hue";   // 1 MB: WeMo-Einstellung von 1.20.0 weiterfuehren
  bool want = cfg.alexa != "off" && WiFi.status() == WL_CONNECTED && !apActive && axN() > 0;
  if (!want || axIp != WiFi.localIP()) {
    if (axUdpUp) { axUdp.stop(); axUdpUp = false; if (!want) WiFi.setSleepMode(WIFI_MODEM_SLEEP); }
    axStopSrv();
    if (!want) return;
  }
  if (!axUdpUp) {
    WiFi.setSleepMode(WIFI_NONE_SLEEP);        // im Modem-Schlaf gehen Multicast-Pakete (SSDP) verloren
    axIp = WiFi.localIP();
    axUdpUp = axUdp.beginMulticast(axIp, IPAddress(239, 255, 255, 250), 1900);
    if (!axUdpUp) return;
  }
  // WeMo: weitere Kanaele auf eigenen Ports (Anzahl kann sich bei der RF Bridge aendern)
  size_t extra = axWemo() && axWemoN() > 1 ? axWemoN() - 1 : 0;
  if (axSrv.size() != extra) {
    axStopSrv();
    for (size_t j = 0; j < extra; j++) {
      int i = j + 1;
      ESP8266WebServer* s = new ESP8266WebServer(axPort(i));
      s->onNotFound([s, i]() { if (!wemoHttp(*s, i)) s->send(404, "text/plain", "Nicht gefunden"); });
      s->begin();
      axSrv.push_back(s);
    }
  }
  for (auto s : axSrv) s->handleClient();
  axSsdp();
}

void alexaStatus(JsonObject o) {
  o["mode"] = cfg.alexa; o["active"] = axUdpUp;
  JsonArray md = o["modes"].to<JsonArray>(); md.add("off"); if (AX_WEMO) md.add("wemo"); md.add("hue");
  JsonArray a = o["devices"].to<JsonArray>();
  int n = axWemo() ? axWemoN() : axN();
  for (int i = 0; i < n; i++) {
    JsonObject x = a.add<JsonObject>();
    x["name"] = axName(i);
    if (axWemo()) x["port"] = axPort(i); else x["light"] = axKey(i) + 1;
    x["output"] = axOn(i);
  }
  if (axWemo() && axN() > AX_MAX_WEMO) o["skipped"] = axN() - AX_MAX_WEMO;
  if (axUdpUp) o["ip"] = axIp.toString();
  JsonObject g = o["diag"].to<JsonObject>();
  g["searches"] = axDiag.search; g["answered"] = axDiag.answered; g["setup_fetched"] = axDiag.setup; g["controls"] = axDiag.control;
  if (axDiag.st.length()) { g["last_st"] = axDiag.st; g["last_from"] = axDiag.from; }
  if (axDiag.last.length()) { g["last"] = axDiag.last; g["last_ago"] = (millis() - axDiag.lastMs) / 1000; }
}
