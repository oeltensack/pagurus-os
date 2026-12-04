#!/bin/sh
# Erzeugt die Passwortdatei aus MQTT_USER/MQTT_PASS und startet Mosquitto.
set -e
CONF=/mosquitto/config/mosquitto.conf
cp "$(dirname "$0")/mosquitto.conf" "$CONF"     # eingebunden unter /pagurus (bis Cloud 1.37: /hermit)
if [ -n "$MQTT_USER" ]; then
  : > /mosquitto/config/passwd
  mosquitto_passwd -b /mosquitto/config/passwd "$MQTT_USER" "$MQTT_PASS"
  # Eigener Zugang fuer Nuki-Schloesser (Nuki erlaubt hoechstens 32 Zeichen fuer Benutzer und Passwort)
  if [ -n "$NUKI_MQTT_USER" ]; then
    mosquitto_passwd -b /mosquitto/config/passwd "$NUKI_MQTT_USER" "$NUKI_MQTT_PASS"
  fi
  chmod 0700 /mosquitto/config/passwd
  chown mosquitto:mosquitto /mosquitto/config/passwd 2>/dev/null || true
else
  echo "WARNUNG: MQTT_USER leer – Broker ohne Anmeldung" >&2
  sed -i 's/^password_file.*//; s/^allow_anonymous false/allow_anonymous true/' "$CONF"
fi
exec mosquitto -c "$CONF"
