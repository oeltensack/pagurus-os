# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (C) 2026 D.Koch – Pagurus OS
"""Shelly Presence Gen4 (mmWave-Praesenzmelder) mit Original-Firmware ueber MQTT.

Der Melder hat keine Schalt-Komponente. Er meldet die Zonen als presencezone:2xx ({"value": bool,
"num_objects": n}) und die Helligkeit als illuminance:0. Die Hauptzone (presencezone:200) wird zu
"motion" (Bewegung/ruhig) und "persons" in der Geraetezeile, die Helligkeit zu "lux".
Regeln: Ereignis motion / no_motion (Hauptzone) bzw. presencezone:201.motion fuer weitere Zonen;
die Shelly-Ereignisse enter, leave, presence kommen wie bei allen Geraeten direkt an.
"""
import json

import engine
from core import q

COMP = "presence"
MAIN = "presencezone:200"


def _merge(dev, new):
    """Werte in die Geraetezeile uebernehmen, ohne eine Schalt-Komponente zu ueberschreiben."""
    from bus import ensure
    ensure(dev)
    r = q("SELECT status, comp FROM devices WHERE id=?", (dev,), one=True)
    if r["comp"] not in (None, "", COMP):
        return None                               # anderes Geraet mit eigener Hauptkomponente
    old = json.loads(r["status"] or "{}") if r["comp"] == COMP else {}
    q("UPDATE devices SET status=?, comp=? WHERE id=?", (json.dumps({**old, **new}), COMP, dev))
    return old


def zone(dev, comp, st, live=True):
    if not isinstance(st, dict) or "value" not in st:
        return
    b = bool(st["value"])
    if comp == MAIN:
        new = {"motion": b}
        if st.get("num_objects") is not None:
            new["persons"] = st["num_objects"]
        old = _merge(dev, new)
        prev = (old or {}).get("motion")
    else:
        r = q("SELECT status FROM devices WHERE id=?", (dev,), one=True)
        zs = (json.loads(r["status"] or "{}") if r else {}).get("zones") or {}
        prev = zs.get(comp)
        zs[comp] = b
        _merge(dev, {"zones": zs})
    if live and prev is not None and prev != b:
        engine.on_event(dev, "motion:0" if comp == MAIN else comp, "motion" if b else "no_motion")


def illuminance(dev, st):
    """Helligkeit in die Zeile des Praesenzmelders."""
    if not isinstance(st, dict):
        return
    new = {k: st[k] for k in ("lux", "illumination") if st.get(k) is not None}   # illumination: dark/twilight/bright
    r = q("SELECT comp FROM devices WHERE id=?", (dev,), one=True)
    if new and r and r["comp"] == COMP:           # erst wenn das Geraet als Melder erkannt ist
        _merge(dev, new)
