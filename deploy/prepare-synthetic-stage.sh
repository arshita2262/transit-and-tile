#!/bin/bash
# Requires the repository Compose model, localhost-only published port and a fresh private volume.
set -euo pipefail
r=.phase9
test "$(docker compose port api 8443)" = "127.0.0.1:8443"
sql(){ docker compose exec -T db sh -ec 'export MYSQL_PWD="$(cat /run/secrets/db_password)"; exec mysql --batch --skip-column-names -urehearsal_app transit_rehearsal'; }
[[ "$(echo 'SELECT DATABASE()' | sql)" == transit_rehearsal ]] || exit 1
[[ "$(echo 'SELECT COUNT(*) FROM hotel' | sql)" == 0 ]] || { echo "Refusing to seed a nonempty catalog";exit 1; }
cat backend/src/main/resources/data.sql backend/src/main/resources/data-phase2.sql | sql
if [ -e "$r/authority/staff.key" ] || [ -e "$r/secrets/staff_password" ]; then echo 'Refusing to overwrite a test identity'; exit 1;fi
umask 077
openssl req -newkey rsa:2048 -nodes -subj '/CN=Disposable release operator' -keyout "$r/authority/staff.key" -out "$r/authority/staff.csr" 2>/dev/null
printf 'extendedKeyUsage=clientAuth\nbasicConstraints=CA:FALSE\n' > "$r/authority/staff.ext"
openssl x509 -req -in "$r/authority/staff.csr" -CA "$r/tls/staff-ca.crt" -CAkey "$r/authority/staff-ca.key" -CAcreateserial -days 1 -extfile "$r/authority/staff.ext" -out "$r/authority/staff.crt" 2>/dev/null
chmod u+w "$r/secrets/staff_pins"
printf '900001=%s\n' "$(openssl x509 -in "$r/authority/staff.crt" -noout -fingerprint -sha256 | cut -d= -f2 | tr -d ':')" > "$r/secrets/staff_pins"
chmod 444 "$r/secrets/staff_pins"
openssl rand -hex 20 | tr -d '\n' > "$r/secrets/staff_password"
# Keep the password off the process command line. Only the bcrypt verifier enters SQL.
hash="$(htpasswd -niBC 12 phase9 < "$r/secrets/staff_password" | head -1 | cut -d: -f2)"
[[ "$hash" =~ ^\$2[aby]\$12\$[./A-Za-z0-9]{53}$ ]] || { echo 'Could not generate fixture password verifier'; exit 1; }
printf "INSERT INTO users(user_id,email_key,display_name,password_hash,role,state,version) VALUES(900001,'staff@example.test','Rehearsal staff','%s','PLATFORM_ADMIN','ACTIVE',0);\n" "$hash" | sql
# Bounded fixture: 500 hotels, 2,000 categories, 100,000 fictional reservations. Seeded only into the schema checked above.
read -r h c < <(echo 'SELECT (SELECT COUNT(*) FROM hotel), (SELECT COUNT(*) FROM room_type)' | sql)
python3 deploy/seed-volume.py "$h" "$c" | sql
echo 'SELECT (SELECT COUNT(*) FROM hotel), (SELECT COUNT(*) FROM room_type), (SELECT COUNT(*) FROM booking)' | sql | grep -qx $'500\t2000\t100000'
