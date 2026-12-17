#!/bin/bash
set -euo pipefail
# Restricted to an ephemeral GitHub-hosted Actions job. Never uses a real cloud or live mail credentials.
[[ "${GITHUB_ACTIONS:-}" == true && "${RUNNER_ENVIRONMENT:-}" == github-hosted ]] || { echo 'Requires a disposable GitHub-hosted runner';exit 2; }
export COMPOSE_PROJECT_NAME="phase9${GITHUB_RUN_ID:?}x${GITHUB_RUN_ATTEMPT:?}"
test ! -e .phase9 || { echo 'Fresh checkout required';exit 2; }
bash deploy/make-rehearsal-secrets.sh
trap 'docker compose down -v --remove-orphans >/dev/null || true' EXIT
docker compose config --quiet
docker compose build --pull
docker compose up -d
for i in $(seq 1 90);do curl --noproxy '*' -fsS --cacert .phase9/tls/edge.crt https://localhost:8443/api/v1/session >/dev/null 2>&1 && break;sleep 2; done
python3 deploy/private-smoke.py https://localhost:8443 --ca .phase9/tls/edge.crt
bash deploy/prepare-synthetic-stage.sh
CHROMIUM_BINARY="$(command -v google-chrome)" python3 deploy/browser-rehearsal.py
# Profile the actual bounded query on the same synthetic MySQL table; retain normalized plan in CI logs (no customer data).
echo "EXPLAIN SELECT booking_id FROM booking WHERE room_type_id=5001 AND status='CONFIRMED' AND check_in<CURRENT_DATE+INTERVAL 14 DAY AND check_out>CURRENT_DATE+INTERVAL 12 DAY" | docker compose exec -T db sh -ec 'export MYSQL_PWD="$(cat /run/secrets/db_password)";mysql -urehearsal_app transit_rehearsal'
# Preserve the recovery exercise even if capacity checks fail, but never turn that failure green.
capacity=0;python3 deploy/load-rehearsal.py --ca .phase9/tls/edge.crt --workers 50 --seconds 900 --warmup 25 || capacity=$?
bash deploy/restore-rehearsal.sh
exit "$capacity"
