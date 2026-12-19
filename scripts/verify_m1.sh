#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
python3 scripts/verify_fixtures.py
export DM_ADMIN_PASSWORD DM_APP_PASSWORD DM_MIGRATOR_PASSWORD
DM_ADMIN_PASSWORD=$(openssl rand -hex 24)
DM_MIGRATOR_PASSWORD=$(openssl rand -hex 24)
DM_APP_PASSWORD=$(openssl rand -hex 24)
export DM_PORT=0
suffix=$(openssl rand -hex 16)
project="dmtest$suffix"
compose() { docker compose --env-file /dev/null -f compose.yaml -p "$project" "$@"; }
compose config -q
docker info >/dev/null
trap 'compose down --volumes' EXIT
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
backend/mvnw -B -DskipTests package
evaluation=$(cli eval-ai local)
echo "$evaluation"
EVALUATION=$evaluation python3 - <<'PY'
import json, os
result = json.loads(os.environ['EVALUATION'])
assert result['extraction']['precision'] == {'numerator': 16, 'denominator': 16}
assert result['extraction']['recall'] == {'numerator': 16, 'denominator': 16}
assert result['extraction']['citations'] == {'numerator': 16, 'denominator': 16}
assert result['retrospective']['passed'] == {'numerator': 4, 'denominator': 4}
assert result['search']['postgresRecallAt5'] == {'numerator': 2, 'denominator': 5}
assert result['search']['semanticRecallAt5'] == {'numerator': 5, 'denominator': 5}
PY
cli migrate | grep -Fx 'migrations=2'
cli migrate | grep -Fx 'migrations=0'
DM_TEST_POSTGRES=1 backend/mvnw -B test
python3 - <<'PYTEST'
import xml.etree.ElementTree as ET
for name, minimum in (("PostgresTest", 4), ("SearchTest", 1)):
    suite = ET.parse(f"backend/target/surefire-reports/TEST-dm.{name}.xml").getroot()
    if int(suite.get("tests")) < minimum or int(suite.get("skipped")):
        raise SystemExit(f"PostgreSQL tests incomplete: {name}")
PYTEST
cli import-demo draft
cli approve DM-2026-001 1 approve
for name in T01 T02 T03 T04 T05 T06 T07 T08; do
    result=$(cli review-demo "$name" "$name")
    echo "$name $result"
    if [[ "$name" == T01 ]]; then first="$result"; fi
    python3 - "$name" "$result" <<'PY'
import csv, json, sys
name, payload = sys.argv[1:]
review = json.loads(payload)
with open("fixtures/expected.csv", encoding="utf-8") as f:
    expected = next(row for row in csv.DictReader(f) if row["case"] == name)
actual = {row["code"]: row["status"] for row in review["results"]}
if dict(actual, case=name, status=review["status"]) != expected:
    raise SystemExit(f"Unexpected result for {name}")
PY
done
counts() {
    compose exec -T db psql -XAt -U postgres -d memory -v ON_ERROR_STOP=1 <<'SQL'
SELECT (SELECT count(*) FROM decisions WHERE tenant_id='demo'),
       (SELECT count(*) FROM evidence WHERE tenant_id='demo'),
       (SELECT count(*) FROM decision_versions WHERE tenant_id='demo'),
       (SELECT count(*) FROM batches WHERE tenant_id='demo'),
       (SELECT count(*) FROM observations WHERE tenant_id='demo'),
       (SELECT count(*) FROM reviews WHERE tenant_id='demo'),
       (SELECT count(*) FROM requests WHERE tenant_id='demo'),
       (SELECT count(*) FROM audit_events WHERE tenant_id='demo');
SQL
}
before=$(counts)
echo "before=$before"
[[ "$before" == '1|1|1|8|24|8|10|10' ]]
[[ "$(cli review-demo T01 T01)" == "$first" ]]
after=$(counts)
echo "after=$after"
[[ "$before" == "$after" ]]
compose down --volumes
trap - EXIT
echo "PASS M1"
