#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
scripts/verify_m1.sh
npm --prefix frontend ci --no-audit --no-fund
npm --prefix frontend run build

export DM_ADMIN_PASSWORD DM_APP_PASSWORD DM_MIGRATOR_PASSWORD
DM_ADMIN_PASSWORD=$(openssl rand -hex 24)
DM_MIGRATOR_PASSWORD=$(openssl rand -hex 24)
DM_APP_PASSWORD=$(openssl rand -hex 24)
export DM_PORT=0
suffix=$(openssl rand -hex 16)
project="dmm3$suffix"
compose() { docker compose --env-file /dev/null -f compose.yaml -p "$project" "$@"; }
logs=$(mktemp -d backend/target/m3-smoke.XXXXXX)
api_pid=""
vite_pid=""
cleanup() {
    if [[ -n "$vite_pid" ]]; then kill "$vite_pid" 2>/dev/null || true; wait "$vite_pid" 2>/dev/null || true; fi
    if [[ -n "$api_pid" ]]; then kill "$api_pid" 2>/dev/null || true; wait "$api_pid" 2>/dev/null || true; fi
    compose down --volumes >/dev/null 2>&1 || true
    rm -rf "$logs"
}
trap cleanup EXIT
compose up -d --wait --wait-timeout 90
address=$(compose port db 5432)
export DM_PORT=${address##*:}
[[ "$DM_PORT" =~ ^[1-9][0-9]*$ ]]
cli() (
    cd backend
    unset DM_ADMIN_PASSWORD
    if [[ $1 == migrate ]]; then unset DM_APP_PASSWORD; else unset DM_MIGRATOR_PASSWORD; fi
    java -jar target/memory.jar "$@"
)
cli migrate
cli import-demo draft
cli approve DM-2026-001 1 approve
review=$(cli review-demo T01 check)
review_id=$(python3 -c 'import json,sys; print(json.loads(sys.argv[1])["reviewId"])' "$review")
api_port=$(python3 -c 'import socket; s=socket.socket(); s.bind(("127.0.0.1",0)); print(s.getsockname()[1]); s.close()')
ui_port=$(python3 -c 'import socket; s=socket.socket(); s.bind(("127.0.0.1",0)); print(s.getsockname()[1]); s.close()')
export DM_TOKENS='demo-analyst:demo:analyst:analyst;demo-owner:demo:Руководитель закупок:owner;other:other:auditor:auditor'
start_api() {
    cd backend
    unset DM_ADMIN_PASSWORD DM_MIGRATOR_PASSWORD
    export DM_API_PORT="$api_port" DM_AI_PROVIDER="$1"
    exec java -jar target/memory.jar api
}
start_api local > "$logs/api.log" 2>&1 &
api_pid=$!
DM_API_TARGET="http://127.0.0.1:$api_port" node frontend/node_modules/vite/bin/vite.js frontend \
    --config frontend/vite.config.ts --host 127.0.0.1 --port "$ui_port" --strictPort > "$logs/vite.log" 2>&1 &
vite_pid=$!
base="http://127.0.0.1:$ui_port"
ready=""
for _ in {1..60}; do
    if curl -fsS "$base/api/v1/decisions" -H 'Authorization: Bearer demo-owner' > "$logs/registry.json" 2>/dev/null; then
        ready=1
        break
    fi
    sleep 0.5
done
[[ "$ready" == 1 ]]
curl -fsS "$base/" > "$logs/index.html"
python3 - "$logs/index.html" "$logs/registry.json" <<'PY'
import json, pathlib, sys
assert '<title>AI Decision Memory</title>' in pathlib.Path(sys.argv[1]).read_text()
registry = json.load(open(sys.argv[2]))
assert registry[0]['id'] == 'DM-2026-001' and registry[0]['approved']
PY

curl -fsS -X POST "$base/api/v1/evidence/extraction" \
    -H 'Authorization: Bearer demo-analyst' -H 'Idempotency-Key: extract-smoke' \
    -H 'Content-Type: application/json' -d '{"sourceId":"meeting-minutes/001.md","version":1}' > "$logs/extraction.json"
curl -fsS -X POST "$base/api/v1/decisions/DM-2026-001/retrospective" \
    -H 'Authorization: Bearer demo-owner' -H 'Idempotency-Key: retrospective-smoke' \
    -H 'Content-Type: application/json' -d "{\"reviewId\":\"$review_id\"}" > "$logs/retrospective.json"
curl -fsS -G "$base/api/v1/search/decisions" --data-urlencode 'q=сопровождение' \
    --data-urlencode 'mode=semantic' -H 'Authorization: Bearer demo-owner' > "$logs/search.json"
python3 - "$logs/extraction.json" "$logs/retrospective.json" "$logs/search.json" <<'PY'
import json, sys
extraction, retrospective, search = [json.load(open(path)) for path in sys.argv[1:]]
assert extraction['provider'] == 'local'
assert extraction['claims'][0]['value'] == 'Передать поддержку поставщику Б'
assert all(item['quote'] for item in extraction['claims'] if item['value'] is not None)
assert len(retrospective['observations']) == 3
assert retrospective['explanations'] == []
assert retrospective['questions'] == ['Почему метрика cost отклонилась от цели?']
assert search['results'][0]['id'] == 'DM-2026-001'
PY

kill "$api_pid"
wait "$api_pid" 2>/dev/null || true
api_pid=""
start_api manual > "$logs/api-manual.log" 2>&1 &
api_pid=$!
ready=""
for _ in {1..60}; do
    if curl -fsS "$base/api/v1/decisions" -H 'Authorization: Bearer demo-owner' > /dev/null 2>&1; then
        ready=1
        break
    fi
    sleep 0.5
done
[[ "$ready" == 1 ]]
status=$(curl -sS -o "$logs/manual-error.json" -w '%{http_code}' \
    -X POST "$base/api/v1/evidence/extraction" \
    -H 'Authorization: Bearer demo-analyst' -H 'Idempotency-Key: manual-smoke' \
    -H 'Content-Type: application/json' -d '{"sourceId":"meeting-minutes/001.md","version":1}')
[[ "$status" == 503 ]]
python3 - "$logs/manual-error.json" "$logs/manual-card.json" <<'PY'
import json, pathlib, sys
error = json.load(open(sys.argv[1]))
assert error == {'code': 'AI_DISABLED', 'message': 'Manual mode: use the draft form'}
card = json.load(open('fixtures/decisions/001.json'))
card['id'] = 'DM-MANUAL-001'
pathlib.Path(sys.argv[2]).write_text(json.dumps(card, ensure_ascii=False))
PY
curl -fsS -X POST "$base/api/v1/decisions" \
    -H 'Authorization: Bearer demo-analyst' -H 'Idempotency-Key: manual-card-smoke' \
    -H 'Content-Type: application/json' --data-binary "@$logs/manual-card.json" > "$logs/manual-result.json"
python3 - "$logs/manual-result.json" <<'PY'
import json, sys
result = json.load(open(sys.argv[1]))
assert result['id'] == 'DM-MANUAL-001' and result['version'] == 1
PY

compose down --volumes
trap - EXIT
cleanup
echo 'PASS M3'
