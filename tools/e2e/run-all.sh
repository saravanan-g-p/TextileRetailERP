#!/usr/bin/env bash
# Runs every end-to-end suite in dependency order against a freshly migrated stack (empty schemas, empty Kafka).
# Passwords come from the TRE_E2E_* environment variables described in README.md; nothing is stored here.
# The first argument is the bootstrap admin password from identity-service.yml; it is changed to
# TRE_E2E_ADMIN_PASSWORD on the first login. Pass "-" if that has already happened.
set -euo pipefail
cd "$(dirname "$0")"
: "${TRE_E2E_ADMIN_PASSWORD:?set TRE_E2E_ADMIN_PASSWORD}"
if [ "${1:--}" != "-" ]; then
  python3 -c "import login,os,sys; login.login('admin', sys.argv[1], os.environ['TRE_E2E_ADMIN_PASSWORD'])" "$1"
fi
status=0
# Each suite prints PASS/FAIL lines and "n/m checks passed", and exits 1 if any check failed. Only the failures and
# the totals are shown here.
run() {
  echo "== $1"
  shift
  "$@" > "/tmp/tre-e2e-$$.out" 2>&1 || status=1
  grep -v '^PASS' "/tmp/tre-e2e-$$.out" || true
}
export TRE_E2E_REAL_INVENTORY=1
for t in t_org t_catalog t_purchase t_inventory t_sales; do run "$t" python3 "$t.py"; done
if [ -d node_modules/playwright ]; then
  run ui_smoke node ui_smoke.mjs
else
  echo "== ui_smoke skipped: run 'npm install' and 'npx playwright install chromium' in tools/e2e first"
fi
rm -f "/tmp/tre-e2e-$$.out"
exit $status
