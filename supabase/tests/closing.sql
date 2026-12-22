\set ON_ERROR_STOP on
-- Valor de los créditos vendidos, vigencia de precios, disponibilidad por nivel, Yape irrepetible y avisos.
select test.reset();
delete from public.packages p where not exists (select 1 from public.payment_requests r where r.package_id = p.id);
select test.give(id, 0) from public.profiles;
update public.settings set free_monthly_budget_usd = 2;

create or replace function pg_temp.expect_error(stmt text, expected text) returns void language plpgsql as $$
begin
  begin execute stmt;
  exception when others then
    if position(expected in sqlerrm) = 0 then raise exception 'error inesperado en %: %', stmt, sqlerrm; end if;
    return;
  end;
  raise exception 'debió fallar (%): %', expected, stmt;
end $$;
create or replace function pg_temp.model(p text) returns uuid language sql as $$ select id from public.ai_models where provider_model = p and not is_demo $$;
create or replace function pg_temp.reserve(p_model text, p_out int default 1000) returns uuid language sql as $$
  select r_usage_id from public.reserve_usage('00000000-0000-0000-0000-00000000000b', pg_temp.model(p_model), false, 'openuncensored', 0, p_out, 100, 1000) $$;
create or replace function pg_temp.eco(p jsonb) returns void language sql as $$
  select public.admin_save_settings('00000000-0000-0000-0000-00000000000a', to_jsonb(s) || p) from public.settings s $$;
create or replace function pg_temp.buy(p_name text, p_op text) returns uuid language sql as $$
  select public.create_payment_request('00000000-0000-0000-0000-00000000000b', false,
    jsonb_build_object('package_id', id, 'amount_pen', price_pen, 'yape_operation', p_op)) from public.packages where name = p_name $$;
create or replace function pg_temp.approve(p_id uuid) returns void language sql as $$
  select public.resolve_payment_request('00000000-0000-0000-0000-00000000000a', false, jsonb_build_object('id', p_id, 'approve', true, 'amount_pen', amount_pen))
  from public.payment_requests where id = p_id $$;

do $$
declare
  a uuid := '00000000-0000-0000-0000-00000000000a';
  b uuid := '00000000-0000-0000-0000-00000000000b';
  chk jsonb := '{"input":1,"output":1,"routes":"x","available":true}';
  r1 uuid; r2 uuid; r3 uuid; u uuid; v int; n bigint; f record;
begin
  -- ===== Economía versionada =====
  v := (select policy_version from public.settings);
  perform pg_temp.eco('{"free_daily_messages":5}');
  assert (select policy_version from public.settings) = v, 'un cambio no económico no crea versión';
  perform public.admin_save_package(a, '{"name":"Eco","tier":"standard","credits":"10","price_pen":"4","active":true}');
  r1 := pg_temp.buy('Eco', '70000001');   -- política antigua: 1000 créditos/USD, multiplicador 1
  r2 := pg_temp.buy('Eco', '70000002');
  perform pg_temp.approve(r1);
  perform pg_temp.eco('{"billing_multiplier":"2"}');
  assert (select policy_version from public.settings) > v, 'versión nueva por multiplicador';
  v := (select policy_version from public.settings);
  perform pg_temp.eco('{"usd_to_pen":"3.5"}');
  assert (select policy_version from public.settings) = v + 1, 'versión nueva por tipo de cambio';
  -- Solicitada antes del cambio y aprobada después: condiciones de la solicitud.
  perform pg_temp.approve(r2);
  assert (select count(*) from public.credit_lots where payment_id in (r1, r2) and billing_multiplier = 1 and usd_to_pen = 4
    and credits_per_usd = 1000 and price_pen = 4 and package_id is not null and yape_operation like '7000000_' and policy_version < v) = 2, 'condiciones originales';
  r3 := pg_temp.buy('Eco', '70000003');
  perform pg_temp.approve(r3);
  assert (select billing_multiplier = 2 and usd_to_pen = 3.5 and policy_version = v + 1 from public.credit_lots where payment_id = r3), 'compra nueva, condiciones nuevas';
  -- 1000 tokens a 1 USD/M = 0,001 USD: 1 crédito en el lote antiguo, 2 en el nuevo. FIFO.
  u := pg_temp.reserve('test-pro');
  assert public.settle_usage(u, 0.001, 0, 1000) = 1, 'el cambio de multiplicador no encarece lo ya vendido';
  -- Coste repartido: quedan 19 créditos antiguos (0,019 USD). 0,02 USD = 19 antiguos + 2 nuevos.
  update public.ai_models set input_usd_per_1m = 20, output_usd_per_1m = 20 where provider_model = 'test-pro';
  u := pg_temp.reserve('test-pro');
  assert (select string_agg(reserved::text, '+' order by seq) from public.usage_allocations where usage_id = u) = '9+10+2', 'reparto FIFO con cada condición';
  assert public.settle_usage(u, 0.0095, 0, 1000) = 10, 'liquidación por lote: 9 + 1';
  assert (select remaining from public.credit_lots where payment_id = r3) = 10, 'lo no usado vuelve a su lote';
  -- Coste superior a la reserva: no se cobra de más y queda registrado.
  u := pg_temp.reserve('test-pro', 500);
  n := (select credits from public.profiles where id = b);
  assert public.settle_usage(u, 0.5, 0, 1000) = (select reserved_credits from public.usage_events where id = u), 'exceso';
  assert (select credits from public.profiles where id = b) = n and (select unbilled_credits > 0 and note like '%supera la reserva%' from public.usage_events where id = u), 'exceso visible';
  update public.ai_models set input_usd_per_1m = 1, output_usd_per_1m = 1 where provider_model = 'test-pro';
  perform pg_temp.expect_error(format('update public.credit_lots set billing_multiplier = 9 where payment_id = %L', r1), 'IMMUTABLE');
  perform pg_temp.expect_error('update public.economic_policies set billing_multiplier = 9', 'IMMUTABLE');
  -- Quitar los parámetros frena ventas, no el uso de lo comprado.
  perform pg_temp.eco('{"billing_multiplier":""}');
  assert pg_temp.reserve('test-pro') is not null, 'lo comprado sigue sirviendo';
  perform public.release_usage((select id from public.usage_events where status = 'reserved'), 'fin');
  assert not (select sellable from public.package_report() p join public.packages k using (id) where k.name = 'Eco'), 'no se vende sin política';
  perform pg_temp.eco('{"billing_multiplier":"1","usd_to_pen":"4"}');
  perform public.admin_save_package(a, (select to_jsonb(k) || '{"active":true}' from public.packages k where k.name = 'Eco'));
  perform test.check();

  -- ===== Informe =====
  select * into f from public.finance_report();
  assert f.sales >= 3 and f.sales_pen >= 12 and f.consumed_usd = 2.228571 and f.paid_cost_usd = 0.5105 and f.margin_usd = 1.718071
    and f.credits_pending = (select sum(credits) from public.profiles) and f.credits_held = 0, 'informe económico';

  -- ===== Vigencia de precios: gratuitos y de pago =====
  update public.ai_models set price_checked_at = now() - interval '24 hours 1 minute' where provider_model in ('test-pro','test-free');
  perform pg_temp.expect_error($q$select pg_temp.reserve('test-pro')$q$, 'MODEL_PAUSED');
  perform pg_temp.expect_error($q$select pg_temp.reserve('test-free')$q$, 'MODEL_PAUSED');
  perform pg_temp.expect_error('update public.settings set price_max_age_hours = 25', 'check constraint');
  -- Una consulta fallida se registra, pero no renueva la vigencia ni pone precios a cero.
  assert public.record_model_check(pg_temp.model('test-pro'), '{"failed":true}') = 'failed', 'fallo registrado';
  assert (select checked_input_usd = 1 and price_checked_at < now() - interval '24 hours' from public.ai_models where provider_model = 'test-pro'), 'el fallo no toca los precios';
  perform pg_temp.expect_error($q$select pg_temp.reserve('test-pro')$q$, 'MODEL_PAUSED');
  assert public.record_model_check(pg_temp.model('test-pro'), chk || '{"input":0}') = 'no_price', 'precio cero';
  perform pg_temp.expect_error($q$select pg_temp.reserve('test-pro')$q$, 'MODEL_PAUSED');
  assert (select count(*) from public.claim_model_checks(pg_temp.model('test-pro'))) = 1
    and (select count(*) from public.claim_model_checks(pg_temp.model('test-pro'))) = 0, 'una sola comprobación por minuto';

  -- ===== Paquetes sin modelo de su nivel =====
  n := (select credits from public.profiles where id = b);
  assert not (select has_models or sellable from public.package_report() p join public.packages k using (id) where k.name = 'Eco'), 'no se ofrece';
  perform pg_temp.expect_error($q$select pg_temp.buy('Eco', '70000004')$q$, 'NO_MODELS');
  perform pg_temp.expect_error(format('select public.admin_save_package(%L,%L)', a, '{"name":"Tri","tier":"trial","credits":"1","price_pen":"9","active":true}'::jsonb), 'NO_MODELS');
  assert (select credits = n and tier = 'standard' from public.profiles where id = b), 'la avería no toca saldo ni nivel';
  assert public.record_model_check(pg_temp.model('test-pro'), chk) = 'ok' and public.record_model_check(pg_temp.model('test-free'), chk) = 'ok', 'recuperación';
  r1 := pg_temp.buy('Eco', '70000004');
  -- Avería después de pagar: la compra se acredita igual.
  perform public.record_model_check(pg_temp.model('test-pro'), chk || '{"available":false}');
  perform pg_temp.approve(r1);
  assert (select credits = n + 10 from public.profiles where id = b), 'compra respetada';
  perform public.record_model_check(pg_temp.model('test-pro'), chk);
  assert (select count(*) from public.model_checks) > 5, 'incidencias registradas';
  update public.ai_models set active = false where provider_model = 'test-pro';
  perform pg_temp.expect_error($q$select pg_temp.reserve('test-pro')$q$, 'MODEL_UNAVAILABLE');
  update public.ai_models set active = true where provider_model = 'test-pro';
  perform pg_temp.expect_error(format('select public.reserve_usage(%L, gen_random_uuid(), false, ''openuncensored'', 0, 100, 10, 100)', b), 'MODEL_UNAVAILABLE');

  -- ===== Yape: número irrepetible y correcciones =====
  r1 := pg_temp.buy('Eco', '80000001');
  perform public.resolve_payment_request(a, false, jsonb_build_object('id', r1, 'approve', false, 'reason', 'no aparece'));
  perform pg_temp.expect_error($q$select pg_temp.buy('Eco', '0080000001')$q$, 'DUPLICATE_PAYMENT');
  perform pg_temp.expect_error($q$select pg_temp.buy('Eco', 'YAPE 80000001')$q$, 'DUPLICATE_PAYMENT');
  perform pg_temp.expect_error($q$select pg_temp.buy('Eco', 'ABCDEF')$q$, 'BAD_OPERATION');
  perform pg_temp.expect_error(format('update public.payment_requests set status = ''pending'' where id = %L', r1), 'IMMUTABLE');
  perform pg_temp.expect_error(format('select public.correct_payment_request(%L,%L)', b, jsonb_build_object('id', r1, 'reason', 'x', 'reopen', true)), 'FORBIDDEN');
  perform pg_temp.expect_error(format('select public.correct_payment_request(%L,%L)', a, jsonb_build_object('id', r1, 'reopen', true)), 'REASON_REQUIRED');
  perform pg_temp.expect_error(format('select public.correct_payment_request(%L,%L)', a, jsonb_build_object('id', r1, 'reason', 'x', 'yape_operation', '70000001')), 'DUPLICATE_PAYMENT');
  perform public.correct_payment_request(a, jsonb_build_object('id', r1, 'reason', 'número mal escrito', 'yape_operation', '80000009', 'reopen', true));
  assert (select status = 'pending' and yape_operation = '80000009' and resolved_by is null from public.payment_requests where id = r1), 'reabierta';
  assert (select string_agg(status || ':' || yape_operation, '>' order by id) from public.payment_audit where request_id = r1)
    = 'pending:80000001>rejected:80000001>pending:80000009', 'corrección auditada';
  assert (select actor_id from public.payment_audit where request_id = r1 order by id desc limit 1) = a, 'actor de la corrección';

  -- Transacción interrumpida a mitad de la aprobación: no queda nada a medias.
  n := (select credits from public.profiles where id = b);
  create function test.fail() returns trigger language plpgsql as 'begin raise exception ''CORTE''; end';
  create trigger corte before insert on public.payment_audit for each row execute function test.fail();
  perform pg_temp.expect_error(format('select pg_temp.approve(%L)', r1), 'CORTE');
  drop trigger corte on public.payment_audit;
  assert (select credits = n from public.profiles where id = b) and not exists (select 1 from public.credit_lots where payment_id = r1)
    and not exists (select 1 from public.credit_ledger where payment_id = r1)
    and (select status = 'pending' from public.payment_requests where id = r1), 'reversión completa';
  perform pg_temp.approve(r1);
  perform pg_temp.expect_error(format('select public.correct_payment_request(%L,%L)', a, jsonb_build_object('id', r1, 'reason', 'x', 'reopen', true)), 'NOT_PENDING');

  -- ===== Avisos =====
  u := pg_temp.reserve('test-pro');
  perform public.mark_usage_review(u, 'detalle interno', null, null, null, 'timeout');
  assert (select kind = 'review' and reason = 'timeout' and held_credits = 2 and read_at is null from public.notifications where usage_id = u), 'aviso de revisión';
  perform public.resolve_usage(a, u, 'refund', 'no cobró');
  perform pg_temp.expect_error(format('select public.resolve_usage(%L,%L,''refund'',''otra vez'')', a, u), 'NOT_PENDING');
  assert (select string_agg(kind, '>' order by id) from public.notifications where usage_id = u) = 'review>returned', 'aviso del resultado';
  perform public.read_notifications(b);
  assert not exists (select 1 from public.notifications where user_id = b and read_at is null), 'leídos';
  perform test.check();
end $$;

set role authenticated;
set request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000a';
do $$ begin assert (select count(*) from public.notifications) = 0, 'avisos ajenos visibles'; end $$;
select pg_temp.expect_error('select billing_multiplier from public.credit_lots', 'permission denied');
select pg_temp.expect_error('select * from public.economic_policies', 'permission denied');
select pg_temp.expect_error('update public.notifications set read_at = now()', 'permission denied');
select pg_temp.expect_error($q$select public.correct_payment_request(auth.uid(), '{}')$q$, 'permission denied');
select pg_temp.expect_error($q$select public.record_model_check(auth.uid(), '{}')$q$, 'permission denied');
reset role;
do $$ begin
  assert not exists (select 1 from pg_proc p where p.pronamespace = 'public'::regnamespace
    and (has_function_privilege('anon', p.oid, 'execute') or has_function_privilege('authenticated', p.oid, 'execute'))), 'función expuesta';
end $$;
select test.reset();
update public.settings set free_monthly_budget_usd = 0;
\echo OK: cierre económico, precios, Yape y avisos
