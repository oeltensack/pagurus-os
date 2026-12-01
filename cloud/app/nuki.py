# SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
# Copyright (C) 2026 D.Koch – Pagurus OS
"""Nuki Smart Lock ueber die Nuki-MQTT-API (v1.6).

Das Schloss verbindet sich selbst mit dem Broker der Cloud (Nuki-App → Geraeteverwaltung → MQTT, Port 1883, nur LAN,
Benutzer/Passwort wie in der .env). Unterstuetzt: Smart Lock 3.0 Pro ab 3.5.12, alle Smart Locks ab 4. Generation.

Topics: nuki/<ID hex>/<topic>. Zustaende kommen retained mit QoS 0, Befehle gehen nach nuki/<ID>/lockAction
mit QoS 2 ohne retain. In der Cloud heisst das Geraet nuki-<id> mit der Komponente lock:0.

Ereignisse fuer Regeln (Ausloeser "Ereignis"): locked, unlocked, unlatched, lockngo, motor_blocked,
door_open, door_closed, door_tampered, battery_low, ring (Opener).
"""
import json
import threading
import time

from core import alert, dev_name, q

BUS = None
COMP = "lock:0"

STATE = {0: "nicht kalibriert", 1: "abgeschlossen", 2: "schließt auf …", 3: "aufgeschlossen", 4: "schließt ab …",
         5: "geöffnet (Falle)", 6: "aufgeschlossen (Lock 'n' Go)", 7: "öffnet …", 253: "startet",
         254: "Motor blockiert", 255: "unbekannt"}
STATE_OPENER = {0: "nicht eingelernt", 1: "online", 3: "Ring to Open aktiv", 5: "offen", 7: "öffnet …",
                255: "unbekannt"}
DOOR = {1: "deaktiviert", 2: "zu", 3: "offen", 4: "unbekannt", 5: "kalibriert …", 16: "nicht kalibriert",
        240: "manipuliert", 255: "unbekannt"}
ACTION = {1: "Aufschließen", 2: "Abschließen", 3: "Öffnen", 4: "Lock 'n' Go", 5: "Lock 'n' Go mit Öffnen",
          6: "Voll abschließen", 80: "Fob", 90: "Taste"}
TRIGGER = {0: "App/Bluetooth", 2: "Taste", 3: "Zeitsteuerung", 6: "Auto-Lock", 171: "HomeKit/Matter", 172: "MQTT"}
KEYPAD = {0: "Taste", 1: "Code", 2: "Fingerabdruck"}
TYPES = {0: "Nuki Smart Lock", 2: "Nuki Opener", 3: "Nuki Smart Door", 4: "Nuki Smart Lock 3.0/4.0",
         5: "Nuki Smart Lock Ultra/5. Gen/Go"}
CMD = {"unlock": 1, "lock": 2, "unlatch": 3, "lockngo": 4, "lockngo_unlatch": 5, "full_lock": 6}
STATE_EVENT = {1: "locked", 3: "unlocked", 5: "unlatched", 6: "lockngo", 254: "motor_blocked"}
DOOR_EVENT = {2: "door_closed", 3: "door_open", 240: "door_tampered"}

_topics = {}                 # dev -> gesehene Topics (zum Loeschen der retained Nachrichten)


def dev_id(nid):
    return "nuki-" + nid.lower()


def _val(raw):
    s = raw.decode("utf-8", "replace").strip()
    if s in ("true", "false"):
        return s == "true"
    try:
        return int(s)
    except ValueError:
        try:
            return float(s)
        except ValueError:
            return s


def on_msg(topic, payload, retained):
    import bus
    import engine
    parts = topic.split("/")
    if len(parts) != 3 or not parts[1]:
        return
    nid, key = parts[1], parts[2]
    dev = dev_id(nid)
    _topics.setdefault(dev, set()).add(topic)
    if not payload:
        return
    live = not retained
    v = _val(payload)
    if not bus.known(dev):
        if key.startswith("homeassistant") or (retained and key == "connected" and v is False):
            return
        bus.ensure(dev)
        q("UPDATE devices SET comp=?, model=COALESCE(model, 'Nuki'), app='Nuki', gen=0, info=? WHERE id=?",
          (COMP, json.dumps({"nuki_id": nid}), dev))
    r = q("SELECT status, name FROM devices WHERE id=?", (dev,), one=True)
    old = json.loads(r["status"] or "{}")
    if key == "connected":
        bus.seen(dev, online=bool(v))
        bus.set_status(dev, COMP, {"connected": bool(v)}, merge=True, live=False)
        return
    if key == "name":
        if not r["name"]:
            q("UPDATE devices SET name=? WHERE id=?", (str(v), dev))
        bus.set_status(dev, COMP, {"lock_name": str(v)}, merge=True, live=False)
        return
    if key == "firmware":
        q("UPDATE devices SET ver=? WHERE id=?", (str(v), dev))
        return
    if key == "deviceType":
        q("UPDATE devices SET model=? WHERE id=?", (TYPES.get(v, f"Nuki Typ {v}"), dev))
        bus.set_status(dev, COMP, {"type": v}, merge=True, live=False)
        return
    st = {}
    opener = old.get("type") == 2
    if key == "state":
        st = {"state": v, "state_txt": (STATE_OPENER if opener else STATE).get(v, f"Zustand {v}"),
              "locked": v == 1}
    elif key == "doorsensorState":
        st = {"door": v, "door_txt": DOOR.get(v, f"Zustand {v}"),
              "contact": True if v == 3 else False if v == 2 else None}
    elif key == "batteryChargeState":
        st = {"battery": v}
    elif key == "batteryCritical":
        st = {"battery_critical": bool(v)}
    elif key == "batteryCharging":
        st = {"charging": bool(v)}
    elif key == "keypadBatteryCritical":
        st = {"keypad_battery_critical": bool(v)}
    elif key == "doorsensorBatteryCritical":
        st = {"door_battery_critical": bool(v)}
    elif key == "mode":
        st = {"mode": v}
    elif key == "serverConnected":
        st = {"server": bool(v)}
    elif key == "commandResponse":
        st = {"cmd_resp": v, "cmd_ts": time.time()}
    elif key == "ringactionTimestamp":
        st = {"ring_ts": str(v)}
    elif key == "lockActionEvent":
        st = {"last_action": _action_event(str(v)), "last_action_ts": time.time()}
    elif key == "timestamp":
        st = {"ts": str(v)}
    else:
        return
    bus.set_status(dev, COMP, st, merge=True, live=live)
    if not live:
        return
    name = dev_name(dev)
    if key == "state" and old.get("state") != v:
        ev = STATE_EVENT.get(v)
        if ev:
            engine.on_event(dev, COMP, ev)
        if v == 254:
            alert(dev, "lock", f"{name}: Motor blockiert")
    elif key == "doorsensorState" and old.get("door") != v:
        ev = DOOR_EVENT.get(v)
        if ev:
            engine.on_event(dev, COMP, ev)
        if v == 240:
            alert(dev, "lock", f"{name}: Türsensor manipuliert")
    elif key in ("batteryCritical", "keypadBatteryCritical", "doorsensorBatteryCritical") and v and not old.get(
            {"batteryCritical": "battery_critical", "keypadBatteryCritical": "keypad_battery_critical",
             "doorsensorBatteryCritical": "door_battery_critical"}[key]):
        what = {"batteryCritical": "Schloss", "keypadBatteryCritical": "Keypad",
                "doorsensorBatteryCritical": "Türsensor"}[key]
        alert(dev, "battery", f"{name}: Batterie {what} fast leer")
        engine.on_event(dev, COMP, "battery_low")
    elif key == "ringactionTimestamp" and old.get("ring_ts") != str(v):
        engine.on_event(dev, COMP, "ring")
    elif key == "commandResponse" and v not in (0, None):
        alert(dev, "lock", f"{name}: Befehl abgelehnt (Fehler {v})")


def _action_event(s):
    """'3,0,54321,12345,1' -> lesbarer Text."""
    p = [x.strip() for x in s.split(",")]
    try:
        a, t = int(p[0]), int(p[1])
    except (ValueError, IndexError):
        return {"raw": s}
    out = {"action": a, "action_txt": ACTION.get(a, f"Aktion {a}"), "trigger": t,
           "trigger_txt": TRIGGER.get(t, f"Auslöser {t}"), "raw": s}
    if len(p) > 3 and p[3] not in ("", "0"):           # Code-ID gesetzt: Keypad, X = Quelle
        out["code_id"] = p[3]
        out["via"] = "Keypad " + KEYPAD.get(int(p[4]) if len(p) > 4 and p[4].isdigit() else -1, "")
    elif len(p) > 2 and p[2] not in ("", "0"):
        out["auth_id"] = p[2]
    return out


def command(dev, action):
    """Schlossbefehl senden (QoS 2, ohne retain)."""
    if action not in CMD:
        raise ValueError("Unbekannter Befehl")
    r = q("SELECT info, online FROM devices WHERE id=?", (dev,), one=True)
    if not r:
        raise ValueError("Unbekanntes Schloss")
    nid = json.loads(r["info"] or "{}").get("nuki_id") or dev[len("nuki-"):].upper()
    if not BUS or not BUS.connected:
        raise RuntimeError("Broker nicht verbunden")
    BUS.c.publish(f"nuki/{nid}/lockAction", str(CMD[action]), qos=2, retain=False)
    return {"sent": action}


def forget(dev):
    """Retained Nachrichten eines geloeschten Schlosses beim Broker entfernen."""
    if not dev.startswith("nuki-") or not BUS or not BUS.connected:
        return 0
    r = q("SELECT info FROM devices WHERE id=?", (dev,), one=True)
    nid = (json.loads(r["info"] or "{}").get("nuki_id") if r else None) or dev[len("nuki-"):].upper()
    topics = set(_topics.pop(dev, set())) | {f"nuki/{nid}/{k}" for k in (
        "deviceType", "name", "firmware", "mode", "state", "batteryCritical", "batteryChargeState", "batteryCharging",
        "keypadBatteryCritical", "doorsensorState", "doorsensorBatteryCritical", "ringactionTimestamp",
        "serverConnected", "timestamp", "connected", "commandResponse", "lockActionEvent")}
    for t in topics:
        BUS.c.publish(t, b"", retain=True)
    return len(topics)


def start(bus_obj):
    global BUS
    BUS = bus_obj
