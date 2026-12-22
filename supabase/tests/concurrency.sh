#!/usr/bin/env bash
# Carreras entre sesiones reales. Lo invoca run.sh después de recovery.sql.
set -euo pipefail
q() { psql -qtA -v ON_ERROR_STOP=1 "$DATABASE_URL" -c "$1"; }
race() { local pids=() i; for i in $(seq 20); do q "$1" >/dev/null 2>&1 & pids+=($!); done; for i in "${pids[@]}"; do wait "$i" || true; done; }
check() { [ "$(q "$1")" = "$2" ] || { echo "FALLO: $3 (obtenido $(q "$1"))"; exit 1; }; }
A=00000000-0000-0000-0000-00000000000a
B=00000000-0000-0000-0000-00000000000b
BAL="select credits from public.profiles where id='$B'"
new() {
  q "truncate public.usage_events, public.usage_audit; update public.profiles set credits=100, is_blocked=false where id='$B'" >/dev/null
  q "select public.reserve_usage('$B','m','p',30,0.03,10,100)"
}

I=$(new); q "select public.mark_usage_review('$I','x')" >/dev/null
race "select public.resolve_usage('$A','$I','refund','n')"
check "$BAL" 100 "devolución duplicada"
check "select count(*) from public.usage_audit where to_status='refunded'" 1 "auditoría duplicada"

I=$(new); q "update public.usage_events set created_at = now() - interval '1 hour'" >/dev/null
race "select public.sweep_stale_usage()"
check "select count(*) from public.usage_audit where to_status='review'" 1 "barrido duplicado"
check "$BAL" 70 "el barrido movió créditos"

# Liquidación tardía contra resolución del administrador: gana solo una.
for _ in 1 2 3 4 5; do
  I=$(new); q "select public.mark_usage_review('$I','x')" >/dev/null
  q "select public.settle_usage('$I',10,0.01,1,1)" >/dev/null 2>&1 & p1=$!
  q "select public.resolve_usage('$A','$I','refund','n')" >/dev/null 2>&1 & p2=$!
  wait $p1 || true; wait $p2 || true
  check "select (status='settled' and ($BAL)=90) or (status='refunded' and ($BAL)=100) from public.usage_events" t "doble aplicación"
  check "select count(*) from public.usage_audit where from_status='review'" 1 "dos cierres"
done
# Presupuesto: 20 reservas simultáneas de US$0.6 con tope 10, repartidas entre usuarios.
q "truncate public.usage_events, public.usage_audit; insert into auth.users select gen_random_uuid(), 'u'||g||'@test' from generate_series(1,20) g" >/dev/null
pids=()
for u in $(q "select id from public.profiles where email like 'u%@test'"); do
  q "select public.reserve_usage('$u','m','p',1,0.6,10,100)" >/dev/null 2>&1 & pids+=($!)
done
for p in "${pids[@]}"; do wait "$p" || true; done
check "select count(*)||'/'||public.month_spend()::float from public.usage_events" "16/9.6" "tope superado"

# Liquidaciones y reservas mezcladas: sin interbloqueos ni saldo inventado.
q "truncate public.usage_events, public.usage_audit; update public.profiles set credits=100, is_blocked=false where id='$B'" >/dev/null
I=$(q "select public.reserve_usage('$B','m','p',30,0.03,10,100)")
J=$(q "select public.reserve_usage('$B','m','p',30,0.03,10,100)")
log=$(mktemp); pids=()
for _ in $(seq 10); do
  q "select public.settle_usage('$I',500,0.5,1,1)" >/dev/null 2>>"$log" & pids+=($!)
  q "select public.settle_usage('$J',0,0,0,0)" >/dev/null 2>>"$log" & pids+=($!)
  q "select public.reserve_usage('$B','m','p',1,0.001,10,100)" >/dev/null 2>>"$log" & pids+=($!)
done
for p in "${pids[@]}"; do wait "$p" || true; done
! grep -q deadlock "$log" || { echo "FALLO: interbloqueo"; exit 1; }
rm -f "$log"
check "select ($BAL) = 70 - (select coalesce(sum(reserved_credits),0) from public.usage_events where status='reserved')" t "saldo inconsistente"
check "select count(*) from public.usage_audit where to_status='settled'" 2 "liquidación duplicada"
echo "OK: concurrencia"
