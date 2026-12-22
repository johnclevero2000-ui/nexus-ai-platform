#!/usr/bin/env bash
# Rutas API reales + PostgREST real + proveedor SIMULADO. Nunca llama a OpenUncensored ni a Supabase.
set -euo pipefail
cd "$(dirname "$0")/../.."
: "${DATABASE_URL:?Base de datos VACÍA y desechable, como postgresql://postgres@127.0.0.1:5432/prueba}"
: "${POSTGREST:?Ruta al binario de PostgREST}"
psql -q -v ON_ERROR_STOP=1 "$DATABASE_URL" -o /dev/null -f supabase/tests/stub.sql $(printf -- '-f %s ' supabase/migrations/*.sql)
eval "$(node tests/integration/services.mjs env)"
log=$(mktemp); app=""
PGRST_DB_URI="$DATABASE_URL" PGRST_DB_SCHEMAS=public PGRST_DB_ANON_ROLE=anon PGRST_SERVER_PORT=3100 "$POSTGREST" >"$log.rest" 2>&1 & rest=$!
stop() { if [ -n "$app" ]; then kill -- -"$app" 2>/dev/null || true; wait "$app" 2>/dev/null || true; app=""; fi; }
trap 'stop; kill $rest 2>/dev/null || true' EXIT
run() { # modo, variables
  local mode=$1; shift
  set -m; env "$@" npx next dev -p 3200 >>"$log" 2>&1 & app=$!; set +m
  for _ in $(seq 60); do curl -s -o /dev/null http://localhost:3200/privacidad && break; sleep 1; done
  node tests/integration/api.mjs "$mode" || { tail -30 "$log"; exit 1; }
  stop
}
real=(AI_PROVIDER=openuncensored AI_BASE_URL=http://127.0.0.1:54400/v1 AI_API_KEY=sk-prueba AI_PROVIDER_AUTHORIZED=true RATE_LIMIT_PER_MINUTE=10)
run live "${real[@]}" AI_COMMERCIAL_USE_AUTHORIZED=true
run broken "${real[@]}" AI_COMMERCIAL_USE_AUTHORIZED=false
run demo AI_PROVIDER=demo AI_API_KEY=
! grep -qE "sk-prueba|$SUPABASE_SERVICE_ROLE_KEY|desde el proveedor simulado" "$log" || { echo "FALLO: secretos o conversaciones en el registro"; exit 1; }
echo "OK: registros sin claves ni conversaciones"
