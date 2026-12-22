\set ON_ERROR_STOP on
-- Nivel gratuito, niveles de pago, Yape y presupuestos separados.
select test.reset();
delete from public.ai_models where not is_demo or label = 't';
select test.give(id, 0) from public.profiles;
update public.profiles set is_blocked = false, daily_request_limit = 100,
  role = case when email = 'a@test' then 'admin' else 'user' end;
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
-- Reserva y liquida; devuelve plan:créditos:salida.
create or replace function pg_temp.use(p_model text, p_cost numeric default 0.001, p_total numeric default 10,
  p_user uuid default '00000000-0000-0000-0000-00000000000b') returns text language plpgsql as $$
declare r record; m public.ai_models;
begin
  select * into m from public.ai_models where provider_model = p_model;
  select * into r from public.reserve_usage(p_user, m.id, m.is_demo,
    case when m.is_demo then 'demo' else 'openuncensored' end, 100, 1024, p_total, 1000);
  perform public.settle_usage(r.r_usage_id, p_cost, 1, 1);
  return r.r_plan || ':' || r.r_credits || ':' || r.r_max_output;
end $$;

do $$
declare
  a uuid := '00000000-0000-0000-0000-00000000000a';
  b uuid := '00000000-0000-0000-0000-00000000000b';
  c uuid := '00000000-0000-0000-0000-00000000000c';
  d uuid := '00000000-0000-0000-0000-00000000000d';
  t text; pkg uuid; req uuid; req2 uuid; pay jsonb; ok jsonb;
  chk jsonb := '{"input":1,"output":1,"routes":"x","available":true}';
begin
  -- Catálogo: validaciones. Los identificadores reales solo existen en el proveedor; estos son ficticios.
  perform pg_temp.expect_error(format('select public.admin_save_model(%L,%L)', a, '{"active":true,"verified":false}'::jsonb), 'NOT_VERIFIED');
  perform pg_temp.expect_error(format('select public.admin_save_model(%L,%L)', a, '{"active":true,"verified":true,"tier":"free","input_usd_per_1m":"5","output_usd_per_1m":"9"}'::jsonb), 'FREE_TOO_EXPENSIVE');
  perform pg_temp.expect_error(format('select public.admin_save_model(%L,%L)', b, '{}'::jsonb), 'FORBIDDEN');
  perform public.admin_save_model(a, '{"label":"F","provider_model":"test-free","tier":"free","input_usd_per_1m":"1","output_usd_per_1m":"1","max_output_tokens":"4096","active":true,"verified":true}', chk);
  perform public.admin_save_model(a, '{"label":"P","provider_model":"test-pro","tier":"standard","input_usd_per_1m":"1","output_usd_per_1m":"1","max_output_tokens":"1024","active":true,"verified":true}', chk);

  perform pg_temp.expect_error(format('select public.admin_save_model(%L,%L)', a, '{"tier":"standard","input_usd_per_1m":"1","output_usd_per_1m":"1","active":true,"verified":true}'::jsonb), 'NOT_AVAILABLE');
  perform pg_temp.expect_error(format('select public.admin_save_model(%L,%L,%L)', a, '{"tier":"standard","input_usd_per_1m":"0.9","output_usd_per_1m":"1","active":true,"verified":true}'::jsonb, chk), 'PRICE_TOO_LOW');

  -- Cliente gratuito: 5 al día, sexto bloqueado, reinicio en Lima.
  for i in 1..5 loop assert pg_temp.use('test-free') = 'free:0:600', 'gratuito'; end loop;
  perform pg_temp.expect_error($q$select pg_temp.use('test-free')$q$, 'FREE_LIMIT');
  -- Un alias del mismo correo no estrena cuota.
  insert into auth.users (id, email) values (c, 'b+otro@test');
  perform pg_temp.expect_error(format('select pg_temp.use(''test-free'', 0.001, 10, %L)', c), 'FREE_LIMIT');
  update public.usage_events set created_at = (date_trunc('day', now() at time zone 'America/Lima') at time zone 'America/Lima') - interval '1 second';
  assert public.free_used(b) = 0 and pg_temp.use('test-free') = 'free:0:600', 'reinicio diario';
  perform pg_temp.expect_error($q$select pg_temp.use('test-pro')$q$, 'TIER_FORBIDDEN');
  update auth.users set email_confirmed_at = null where id = b;
  perform pg_temp.expect_error($q$select pg_temp.use('test-free')$q$, 'EMAIL_UNVERIFIED');
  update auth.users set email_confirmed_at = now() where id = b;

  -- Recargas.
  perform public.admin_save_package(a, '{"name":"Std","tier":"standard","credits":"3","price_pen":"20","active":true}');
  select id into pkg from public.packages where name = 'Std';
  pay := jsonb_build_object('package_id', pkg, 'amount_pen', '20', 'yape_operation', 'op 123456');
  perform pg_temp.expect_error(format('select public.create_payment_request(%L,true,%L)', b, pay), 'DEMO_MODE');
  perform pg_temp.expect_error(format('select public.create_payment_request(%L,false,%L)', b, pay || '{"amount_pen":"1"}'), 'AMOUNT_MISMATCH');
  req := public.create_payment_request(b, false, pay);
  assert (select credits = 0 from public.profiles where id = b), 'solicitar no acredita';
  -- Duplicada aun pendiente, también desde otra cuenta.
  perform pg_temp.expect_error(format('select public.create_payment_request(%L,false,%L)', c, pay || '{"yape_operation":"00OP-123456"}'), 'DUPLICATE_PAYMENT');
  -- El paquete cambia después: se respeta lo solicitado.
  update public.packages set credits = 999, price_pen = 99, tier = 'premium' where id = pkg;
  ok := jsonb_build_object('id', req, 'approve', true, 'amount_pen', '20');
  perform pg_temp.expect_error(format('select public.resolve_payment_request(%L,false,%L)', b, ok), 'FORBIDDEN');
  perform pg_temp.expect_error(format('select public.resolve_payment_request(%L,true,%L)', a, ok), 'DEMO_MODE');
  perform pg_temp.expect_error(format('select public.resolve_payment_request(%L,false,%L)', a, ok || '{"amount_pen":"99"}'), 'AMOUNT_MISMATCH');
  update public.profiles set is_blocked = true where id = a;
  perform pg_temp.expect_error(format('select public.resolve_payment_request(%L,false,%L)', a, ok), 'FORBIDDEN');
  update public.profiles set is_blocked = false where id = a;
  perform public.resolve_payment_request(a, false, ok);
  perform pg_temp.expect_error(format('select public.resolve_payment_request(%L,false,%L)', a, ok), 'NOT_PENDING');
  assert (select credits = 3 and tier = 'standard' from public.profiles where id = b), 'acreditado';
  assert (select count(*) from public.credit_lots where payment_id = req and granted = 3 and tier = 'standard') = 1, 'lote de la compra';
  assert (select count(*) from public.credit_ledger where user_id = b and delta = 3) = 1, 'libro';

  -- Rechazo: exige motivo, no acredita y el número queda usado para siempre.
  update public.packages set credits = 3, price_pen = 20, tier = 'standard' where id = pkg;
  req2 := public.create_payment_request(b, false, pay || '{"yape_operation":"RECH-1001"}');
  perform pg_temp.expect_error(format('select public.resolve_payment_request(%L,false,%L)', a, jsonb_build_object('id', req2, 'approve', false)), 'REASON_REQUIRED');
  perform public.resolve_payment_request(a, false, jsonb_build_object('id', req2, 'approve', false, 'reason', 'no llegó'));
  assert (select credits = 3 from public.profiles where id = b), 'rechazo sin crédito';
  perform pg_temp.expect_error(format('select public.create_payment_request(%L,false,%L)', b, pay || '{"yape_operation":"RECH-1001"}'), 'DUPLICATE_PAYMENT');
  assert (select string_agg(status, '>' order by id) from public.payment_audit where request_id = req2) = 'pending>rejected', 'auditoría';
  perform pg_temp.expect_error('update public.payment_audit set credits = 1', 'IMMUTABLE');
  perform pg_temp.expect_error('delete from public.payment_audit', 'IMMUTABLE');
  perform pg_temp.expect_error(format('update public.payment_requests set status = ''pending'' where id = %L', req), 'IMMUTABLE');

  -- Cliente de pago y regreso al gratuito.
  assert pg_temp.use('test-pro', 0.002) = 'paid:2:1024', 'acceso Pro';
  perform pg_temp.expect_error($q$select pg_temp.use('test-pro')$q$, 'NO_CREDITS');
  assert pg_temp.use('test-free') = 'free:0:600', 'regreso al gratuito';

  assert (select tier = 'standard' from public.profiles where id = b), 'conserva el nivel mientras quede saldo';
  perform public.admin_update_user(a, b, -1, 'standard', null, null);
  assert (select credits = 0 and tier = 'free' from public.profiles where id = b), 'saldo agotado: nivel gratuito';
  perform pg_temp.expect_error($q$select pg_temp.use('test-pro')$q$, 'TIER_FORBIDDEN');
  assert (select count(*) from public.payment_requests where user_id = b and status = 'approved') = 1, 'historial intacto';

  -- Niveles separados: cada crédito solo paga modelos de su nivel o inferiores.
  perform test.reset();
  foreach t in array array['advanced','premium'] loop
    perform public.admin_save_model(a, jsonb_build_object('label',t,'provider_model','test-'||t,'tier',t,'input_usd_per_1m','1',
      'output_usd_per_1m','1','max_output_tokens','1024','active',true,'verified',true), chk);
  end loop;
  perform public.admin_update_user(a, b, 100, 'standard', null, null);
  perform pg_temp.expect_error($q$select pg_temp.use('test-advanced')$q$, 'TIER_FORBIDDEN');
  perform public.admin_update_user(a, b, 2, 'premium', null, null);
  assert pg_temp.use('test-premium', 0.001) = 'paid:2:1024', 'premium con su lote';
  perform pg_temp.expect_error($q$select pg_temp.use('test-premium')$q$, 'NO_CREDITS');
  assert (select remaining from public.credit_lots where user_id = b and tier = 'standard' and granted = 100) = 100, 'Standard no paga Premium';
  assert pg_temp.use('test-pro', 0.002) = 'paid:2:1024', 'uso Standard';
  assert (select remaining from public.credit_lots where user_id = b and tier = 'premium') = 1, 'gasta antes el nivel más bajo';
  -- Una reserva repartida entre dos lotes devuelve a cada uno lo suyo.
  perform public.admin_update_user(a, b, -97, 'standard', null, null);
  assert pg_temp.use('test-pro', 0.001) = 'paid:2:1024', 'plan de pago';
  assert (select credits = 1 and tier = 'premium' from public.profiles where id = b), 'reparto entre lotes';
  perform public.admin_update_user(a, b, 5, 'advanced', null, null);
  assert pg_temp.use('test-advanced', 0.001) = 'paid:2:1024', 'plan de pago';
  assert (select sum(remaining) from public.credit_lots where user_id = b and tier = 'advanced') = 4, 'compra Advanced';
  perform test.check();

  -- Economía: sin parámetros o con margen insuficiente no se vende. 100 créditos = 0,1 USD; S/ 0,50 = 0,125 USD: 20 %.
  perform public.admin_save_settings(a, (select to_jsonb(s) || '{"minimum_gross_margin_percent":"30"}' from public.settings s));
  perform pg_temp.expect_error(format('select public.admin_save_package(%L,%L)', a, '{"name":"M","tier":"standard","credits":"100","price_pen":"0.5","active":true}'::jsonb), 'LOW_MARGIN');
  perform public.admin_save_settings(a, (select to_jsonb(s) || '{"minimum_gross_margin_percent":"20"}' from public.settings s));
  perform public.admin_save_package(a, '{"name":"M","tier":"standard","credits":"100","price_pen":"0.5","active":true}');
  assert (select margin_percent = 20 and cost_usd = 0.1 and revenue_usd = 0.125 and r.ok from public.package_report() r join public.packages k using (id) where k.name = 'M'), 'margen';
  -- Bajar el multiplicador encarece los créditos ya definidos: el paquete se retira solo.
  perform public.admin_save_settings(a, (select to_jsonb(s) || '{"billing_multiplier":"0.9"}' from public.settings s));
  assert (select not active from public.packages where name = 'M'), 'retirado por margen';
  perform public.admin_save_settings(a, (select to_jsonb(s) || '{"billing_multiplier":""}' from public.settings s));
  perform pg_temp.expect_error(format('select public.admin_save_package(%L,%L)', a, '{"name":"N","tier":"trial","credits":"1","price_pen":"9","active":true}'::jsonb), 'ECONOMICS_REQUIRED');
  perform pg_temp.expect_error(format('select public.admin_update_user(%L,%L,5,''trial'',null,null)', a, b), 'ECONOMICS_REQUIRED');
  perform public.admin_save_settings(a, (select to_jsonb(s) || '{"billing_multiplier":"1","minimum_gross_margin_percent":"0"}' from public.settings s));

  -- Precio por encima del configurado, sin precio o caído: el modelo queda en pausa y se recupera solo.
  assert public.record_model_check((select id from public.ai_models where provider_model = 'test-advanced'), chk || '{"output":2}', a) = 'price_above', 'precio superior';
  assert public.record_model_check((select id from public.ai_models where provider_model = 'test-premium'), null, a) = 'no_price', 'sin precios fiables';
  assert public.record_model_check((select id from public.ai_models where provider_model = 'test-pro'), chk || '{"available":false}', a) = 'unavailable', 'caído';
  assert (select bool_and(active and not available) from public.ai_models where provider_model in ('test-advanced','test-premium','test-pro')), 'pausados, no desactivados';
  perform test.give(b, 100);
  perform pg_temp.expect_error($q$select pg_temp.use('test-pro')$q$, 'MODEL_PAUSED');
  assert public.record_model_check((select id from public.ai_models where provider_model = 'test-pro'), chk) = 'ok', 'recuperado';

  -- Tope por red: cuentas distintas desde el mismo origen.
  perform test.reset(); perform test.give(b, 0);
  update public.settings set free_daily_per_network = 1;
  perform public.release_usage((select r_usage_id from public.reserve_usage(b, (select id from public.ai_models where provider_model='test-free'), false, 'openuncensored', 1, 600, 10, 100, 'red')), 'rechazo');
  perform public.settle_usage((select r_usage_id from public.reserve_usage(b, (select id from public.ai_models where provider_model='test-free'), false, 'openuncensored', 1, 600, 10, 100, 'red')), 0.001, 1, 1);
  insert into auth.users (id, email) values (d, 'distinto@test');
  perform pg_temp.expect_error(format('select public.reserve_usage(%L, (select id from public.ai_models where provider_model=''test-free''), false, ''openuncensored'', 1, 600, 10, 100, ''red'')', d), 'NETWORK_LIMIT');
  update public.settings set free_daily_per_network = 20;
  delete from auth.users where id = d;

  -- Demo: un cliente con saldo no pierde créditos.
  perform test.give(b, 50);
  perform test.reset();
  assert pg_temp.use('demo-pro') = 'free:0:600', 'demo sin créditos';
  assert (select credits = 50 from public.profiles where id = b), 'saldo intacto en demo';
  perform pg_temp.expect_error(format('insert into public.usage_events (user_id,model,provider,reserved_credits,reserved_cost_usd) values (%L,''m'',''demo'',1,0)', b), 'usage_demo_free');

  -- Presupuestos separados. Total 10, gratuito 2, comercial 8.
  perform test.reset();
  perform test.give(b, 0);
  assert pg_temp.use('test-free', 2) = 'free:0:600', 'gratis real';
  perform pg_temp.expect_error($q$select pg_temp.use('test-free')$q$, 'FREE_BUDGET');
  perform test.give(b, 10000);
  assert pg_temp.use('test-pro', 8) = 'paid:2:1024', 'lo gratuito agotado no bloquea al que paga';
  perform pg_temp.expect_error($q$select pg_temp.use('test-pro')$q$, 'BUDGET');
  assert public.month_spend('free') = 2 and public.month_spend('paid') = 8, 'gasto separado';
  perform test.give(b, 0);
  perform test.reset();
  assert pg_temp.use('test-free', 0.001) = 'free:0:600';
  update public.usage_events set cost_usd = 0;
  assert public.free_used(b) = 0, 'un fallo sin cargo no gasta mensaje';
  delete from auth.users where id = c;
end $$;

set role authenticated;
set request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000b';
select pg_temp.expect_error('update public.payment_requests set status = ''approved''', 'permission denied');
select pg_temp.expect_error('select * from public.payment_audit', 'permission denied');
select pg_temp.expect_error($q$select public.resolve_payment_request(auth.uid(), false, '{}')$q$, 'permission denied');
select pg_temp.expect_error($q$select public.create_payment_request(auth.uid(), false, '{}')$q$, 'permission denied');
select pg_temp.expect_error($q$update public.profiles set tier = 'premium'$q$, 'permission denied');
select pg_temp.expect_error('select * from public.ai_models', 'permission denied');
reset role;
set role service_role;
select pg_temp.expect_error($q$update public.profiles set tier = 'premium'$q$, 'permission denied');
select pg_temp.expect_error('update public.settings set free_daily_messages = 99', 'permission denied');
reset role;
select test.reset();
update public.settings set free_monthly_budget_usd = 0;
\echo OK: freemium, pagos y presupuestos
