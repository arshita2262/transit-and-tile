#!/bin/bash
# Fails unless invoked on this dedicated Compose fixture. Never accepts a DB URL or database name.
set -euo pipefail
test "$(docker compose port api 8443)" = "127.0.0.1:8443"
r=.phase9/restore
test ! -e "$r" || { echo 'Use a fresh rehearsal; will not overwrite a backup'; exit 1; }
umask 077; mkdir -m 700 "$r" "$r/keyring"
export GNUPGHOME="$PWD/$r/keyring"
openssl rand -base64 48 > .phase9/authority/restore_test_passphrase
mysqlroot(){ docker compose exec -T db sh -ec 'export MYSQL_PWD="$(cat /run/secrets/db_root_password)"; exec mysql --batch --skip-column-names -uroot "$@"' sh "$@"; }
dump(){ docker compose exec -T db sh -ec 'export MYSQL_PWD="$(cat /run/secrets/db_root_password)"; exec mysqldump --single-transaction --quick --hex-blob --order-by-primary --no-tablespaces --set-gtid-purged=OFF --skip-comments --skip-dump-date --skip-add-locks --skip-lock-tables --column-statistics=0 -uroot "$@"' sh "$@"; }
# Positive preconditions: not an empty database and an actual screenshot-free browser payment went through.
[[ "$(echo 'SELECT COUNT(*)>0 FROM sandbox_invoice' | mysqlroot transit_rehearsal)" == 1 ]]
[[ "$(echo 'SELECT COUNT(*)>=100000 FROM booking' | mysqlroot transit_rehearsal)" == 1 ]]
# Freeze writers rather than comparing a moving snapshot (background expiry / delivery included).
docker compose stop edge api
before="$(date +%s)"
dump transit_rehearsal | gzip -c | gpg --quiet --batch --pinentry-mode loopback --passphrase-file .phase9/authority/restore_test_passphrase --cipher-algo AES256 --symmetric --output "$r/snapshot.sql.gz.gpg"
echo 'CREATE DATABASE transit_rehearsal_restored' | mysqlroot
gpg --quiet --batch --pinentry-mode loopback --passphrase-file .phase9/authority/restore_test_passphrase --decrypt "$r/snapshot.sql.gz.gpg" | gzip -dc | mysqlroot transit_rehearsal_restored
facts(){
    dump --no-create-info --skip-triggers "$1" | sha256sum | cut -d' ' -f1
}
a="$(facts transit_rehearsal)"; b="$(facts transit_rehearsal_restored)"
[[ "$a" == "$b" ]] || { echo 'Restore rows do not match; keep writers stopped'; exit 1; }
facts_sql='SELECT (SELECT COUNT(*) FROM booking), (SELECT SUM(total_amount) FROM booking), (SELECT COUNT(*) FROM sandbox_invoice), (SELECT COUNT(*) FROM sandbox_payment_event), (SELECT COUNT(*) FROM sandbox_refund), (SELECT COUNT(*) FROM inventory_block), (SELECT COUNT(*) FROM booking_status_history);'
source_facts="$(echo "$facts_sql" | mysqlroot transit_rehearsal)"
[[ "$source_facts" == "$(echo "$facts_sql" | mysqlroot transit_rehearsal_restored)" ]]
echo "Verified encrypted logical restore: all table rows match, booking/payment/stock/history facts agree; rehearsal seconds=$(($(date +%s)-before))."
echo 'This controlled snapshot is not proof of a 15-minute live RPO.'
