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
  q "select test.reset(); update public.profiles set is_blocked=false where id='$B'; select test.give('$B',100)" >/dev/null
  q "select test.reserve('$B',0.03,10,100)"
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
  q "select public.settle_usage('$I',0.01,1,1)" >/dev/null 2>&1 & p1=$!
  q "select public.resolve_usage('$A','$I','refund','n')" >/dev/null 2>&1 & p2=$!
  wait $p1 || true; wait $p2 || true
  check "select (status='settled' and ($BAL)=90) or (status='refunded' and ($BAL)=100) from public.usage_events" t "doble aplicación"
  check "select count(*) from public.usage_audit where from_status='review'" 1 "dos cierres"
done
# Presupuesto: 20 reservas simultáneas de US$0.6 con tope 10, repartidas entre usuarios.
q "select test.reset(); insert into auth.users select gen_random_uuid(), 'u'||g||'@test' from generate_series(1,20) g; select test.give(id,1000) from public.profiles where email like 'u%@test'" >/dev/null
pids=()
for u in $(q "select id from public.profiles where email like 'u%@test'"); do
  q "select test.reserve('$u',0.6,10,100)" >/dev/null 2>&1 & pids+=($!)
done
for p in "${pids[@]}"; do wait "$p" || true; done
check "select count(*)||'/'||public.month_spend()::float from public.usage_events" "16/9.6" "tope superado"

# Liquidaciones y reservas mezcladas: sin interbloqueos ni saldo inventado.
q "select test.reset(); update public.profiles set is_blocked=false where id='$B'; select test.give('$B',100)" >/dev/null
I=$(q "select test.reserve('$B',0.03,10,100)")
J=$(q "select test.reserve('$B',0.03,10,100)")
log=$(mktemp); pids=()
for _ in $(seq 10); do
  q "select public.settle_usage('$I',0.5,1,1)" >/dev/null 2>>"$log" & pids+=($!)
  q "select public.settle_usage('$J',0,1,0)" >/dev/null 2>>"$log" & pids+=($!)
  q "select test.reserve('$B',0.001,10,100)" >/dev/null 2>>"$log" & pids+=($!)
done
for p in "${pids[@]}"; do wait "$p" || true; done
! grep -q deadlock "$log" || { echo "FALLO: interbloqueo"; exit 1; }
rm -f "$log"
check "select ($BAL) = 69 - (select coalesce(sum(reserved_credits),0) from public.usage_events where status='reserved')" t "saldo inconsistente"
check "select count(*) from public.usage_audit where to_status='settled'" 2 "liquidación duplicada"
# Gratuito: 20 envíos a la vez del mismo usuario dejan una sola solicitud en curso.
q "select test.reset(); select test.give('$B',0)" >/dev/null
M=$(q "select id from public.ai_models where provider_model='demo-free'")
race "select * from public.reserve_usage('$B','$M',true,'demo',10,600,10,100)"
check "select count(*) from public.usage_events" 1 "solicitudes gratuitas simultáneas"

# 20 solicitudes a la vez con la misma operación crean una; 20 aprobaciones acreditan una vez.
C=30000000-0000-0000-0000-000000000001  # B ya agotó sus solicitudes diarias en las pruebas anteriores
q "insert into auth.users (id,email) values ('$C','carrera@test')" >/dev/null
K=$(q "insert into public.packages (name,tier,credits,price_pen,active) values ('race','standard',50,10,true) returning id")
race "select public.create_payment_request('$C', false, '{\"package_id\":\"$K\",\"amount_pen\":\"10\",\"yape_operation\":\"RACE-505050\"}')"
check "select count(*) from public.payment_requests where yape_operation='RACE505050'" 1 "solicitud duplicada"
P=$(q "select id from public.payment_requests where yape_operation='RACE505050'")
race "select public.resolve_payment_request('$A', false, '{\"id\":\"$P\",\"approve\":true,\"amount_pen\":\"10\"}')"
check "select credits from public.profiles where id='$C'" 50 "pago acreditado dos veces"
check "select count(*) from public.credit_lots where payment_id='$P'" 1 "lote duplicado"

# Límite global: 40 usuarios a la vez dejan exactamente 24 solicitudes en curso.
q "select test.reset(); insert into auth.users (id,email) select ('10000000-0000-0000-0000-'||lpad(i::text,12,'0'))::uuid, 'g'||i||'@test' from generate_series(1,40) i; select test.give(id,100) from public.profiles where email like 'g%@test'" >/dev/null
q "select test.give('$B',100)" >/dev/null
q "select public.release_usage(test.reserve('$B',0.001,100,100),'crea el modelo')" >/dev/null
flood() { local pids=() i; for i in $(seq 40); do q "select test.reserve('10000000-0000-0000-0000-$(printf %012d "$i")',0.001,100,100)" >/dev/null 2>&1 & pids+=($!); done; for i in "${pids[@]}"; do wait "$i" || true; done; }
flood
check "select count(*) from public.request_leases where released_at is null" 24 "límite global"
check "select count(*) from public.usage_events where status='reserved'" 24 "reservas sobre el límite global"
# Servidor caído: nadie liquida. Al vencer las concesiones, la capacidad vuelve sola y los créditos siguen retenidos.
q "update public.request_leases set expires_at = now() - interval '1 second'" >/dev/null
flood
check "select count(*) from public.request_leases where released_at is null" 24 "capacidad no recuperada"
check "select count(*) from public.usage_events where status='reserved'" 48 "reservas tras el vencimiento"
q "select public.settle_usage(id,0.001,1,1) from public.usage_events where status='reserved'" >/dev/null
check "select count(*) from public.request_leases where released_at is null" 0 "concesiones sin liberar"

# Último mensaje gratuito del día: dos solicitudes simultáneas, solo una pasa.
q "select test.reset(); select test.give('$B',0); update public.settings set free_daily_messages=1" >/dev/null
race "with r as (select * from public.reserve_usage('$B','$M',true,'demo',10,600,10,100)) select public.settle_usage(r_usage_id,0,1,1) from r"
check "select count(*) from public.usage_events" 1 "último mensaje gratuito"
q "select test.check()" >/dev/null
# 24 solicitudes exactas entran; la 25 se rechaza. El mismo envío repetido crea una sola reserva.
q "select test.reset(); update public.settings set free_daily_messages=5" >/dev/null
for i in $(seq 24); do q "select test.reserve('10000000-0000-0000-0000-$(printf %012d "$i")',0.001,100,100)" >/dev/null & done; wait
check "select count(*) from public.request_leases where released_at is null" 24 "24 simultáneas"
out=$(q "select test.reserve('10000000-0000-0000-0000-000000000025',0.001,100,100)" 2>&1 || true)
[[ $out == *CAPACITY* ]] || { echo "FALLO: la solicitud 25 debía rechazarse ($out)"; exit 1; }
q "select public.release_usage(id,'fin') from public.usage_events" >/dev/null
check "select count(*) from public.request_leases where release_reason='finished'" 24 "liberación registrada"
q "select test.reset(); select test.give('$B',100)" >/dev/null
X=$(q "select id from public.ai_models where provider_model='t-standard-0.001'")
race "select public.reserve_usage('$B','$X',false,'p',0,100,100,100,null,'20000000-0000-0000-0000-000000000001')"
check "select count(*) from public.usage_events" 1 "reserva duplicada"
q "select test.check()" >/dev/null
echo "OK: concurrencia"
