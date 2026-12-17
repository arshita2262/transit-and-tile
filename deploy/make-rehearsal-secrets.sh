#!/bin/sh
# Only ephemeral, localhost-labelled credentials. Never called by the application.
set -eu
umask 077
root=.phase9
mkdir -p "$root"
for d in "$root/secrets" "$root/tls" "$root/authority"; do
  [ ! -e "$d" ] || { echo "Existing credentials found; refusing to overwrite." >&2; exit 1; }
done
mkdir "$root/secrets" "$root/tls" "$root/authority"
for n in db_password db_root_password ops_token guest_key quote_key; do openssl rand -base64 32 | tr -d '\n' > "$root/secrets/$n"; done
: > "$root/secrets/staff_pins"
openssl req -x509 -newkey rsa:3072 -nodes -days 2 -subj /CN=localhost -addext 'subjectAltName=DNS:localhost,IP:127.0.0.1' -keyout "$root/tls/edge.key" -out "$root/tls/edge.crt" 2>/dev/null
openssl req -x509 -newkey rsa:3072 -nodes -days 2 -subj '/CN=Local rehearsal staff CA only' -addext 'basicConstraints=critical,CA:TRUE' -keyout "$root/authority/staff-ca.key" -out "$root/tls/staff-ca.crt" 2>/dev/null
# Files are mounted into non-root containers. Their *parent* .phase9 remains owner-only.
chmod 700 "$root"
chmod 755 "$root/tls"
chmod 444 "$root"/tls/* "$root"/secrets/*
echo "Loopback-only credentials prepared; the staff PIN list is intentionally empty."
