\set ON_ERROR_STOP on
-- Nivel gratuito, niveles de pago, Yape y presupuestos separados.
truncate public.usage_events, public.usage_audit;
delete from public.ai_models where not is_demo or label = 't';
update public.profiles set credits = 0, tier = 'free', is_blocked = false, daily_request_limit = 100,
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
  perform public.settle_usage(r.r_usage_id, r.r_credits, case when m.is_demo then 0 else p_cost end, 1, 1);
  return r.r_plan || ':' || r.r_credits || ':' || r.r_max_output;
end $$;

do $$
declare
  a uuid := '00000000-0000-0000-0000-00000000000a';
  b uuid := '00000000-0000-0000-0000-00000000000b';
  c uuid := '00000000-0000-0000-0000-00000000000c';
  pkg uuid; req uuid; req2 uuid; pay jsonb; ok jsonb;
begin
  -- Catálogo: validaciones. Los identificadores reales solo existen en el proveedor; estos son ficticios.
  perform pg_temp.expect_error(format('select public.admin_save_model(%L,%L)', a, '{"active":true,"verified":false}'::jsonb), 'NOT_VERIFIED');
  perform pg_temp.expect_error(format('select public.admin_save_model(%L,%L)', a, '{"active":true,"verified":true,"tier":"free","input_usd_per_1m":"5","output_usd_per_1m":"9"}'::jsonb), 'FREE_TOO_EXPENSIVE');
  perform pg_temp.expect_error(format('select public.admin_save_model(%L,%L)', b, '{}'::jsonb), 'FORBIDDEN');
  perform public.admin_save_model(a, '{"label":"F","provider_model":"test-free","tier":"free","input_usd_per_1m":"1","output_usd_per_1m":"1","credit_cost":"1","max_output_tokens":"4096","active":true,"verified":true}');
  perform public.admin_save_model(a, '{"label":"P","provider_model":"test-pro","tier":"standard","input_usd_per_1m":"1","output_usd_per_1m":"1","credit_cost":"2","max_output_tokens":"1024","active":true,"verified":true}');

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
  perform pg_temp.expect_error(format('select public.create_payment_request(%L,false,%L)', c, pay || '{"yape_operation":"OP123456"}'), 'DUPLICATE_PAYMENT');
  -- El paquete cambia después: se respeta lo solicitado.
  update public.packages set credits = 999, price_pen = 99, tier = 'premium' where id = pkg;
  ok := jsonb_build_object('id', req, 'approve', true, 'amount_pen', '20');
  perform pg_temp.expect_error(format('select public.resolve_payment_request(%L,false,%L)', b, ok), 'FORBIDDEN');
  perform pg_temp.expect_error(format('select public.resolve_payment_request(%L,true,%L)', a, ok), 'DEMO_MODE');
  perform pg_temp.expect_error(format('select public.resolve_payment_request(%L,false,%L)', a, ok || '{"amount_pen":"99"}'), 'AMOUNT_MISMATCH');
  perform public.resolve_payment_request(a, false, ok);
  perform pg_temp.expect_error(format('select public.resolve_payment_request(%L,false,%L)', a, ok), 'NOT_PENDING');
  assert (select credits = 3 and tier = 'standard' from public.profiles where id = b), 'acreditado';
  assert (select count(*) from public.credit_ledger where user_id = b and delta = 3) = 1, 'libro';

  -- Rechazo: exige motivo, no acredita y libera el número.
  update public.packages set credits = 3, price_pen = 20, tier = 'standard' where id = pkg;
  req2 := public.create_payment_request(b, false, pay || '{"yape_operation":"RECH-1"}');
  perform pg_temp.expect_error(format('select public.resolve_payment_request(%L,false,%L)', a, jsonb_build_object('id', req2, 'approve', false)), 'REASON_REQUIRED');
  perform public.resolve_payment_request(a, false, jsonb_build_object('id', req2, 'approve', false, 'reason', 'no llegó'));
  assert (select credits = 3 from public.profiles where id = b), 'rechazo sin crédito';
  perform public.create_payment_request(b, false, pay || '{"yape_operation":"RECH-1"}');
  assert (select string_agg(status, '>' order by id) from public.payment_audit where request_id = req2) = 'pending>rejected', 'auditoría';
  perform pg_temp.expect_error('update public.payment_audit set credits = 1', 'IMMUTABLE');
  perform pg_temp.expect_error('delete from public.payment_audit', 'IMMUTABLE');
  perform pg_temp.expect_error(format('update public.payment_requests set status = ''pending'' where id = %L', req), 'IMMUTABLE');

  -- Cliente de pago y regreso al gratuito.
  assert pg_temp.use('test-pro') = 'paid:2:1024', 'acceso Pro';
  perform pg_temp.expect_error($q$select pg_temp.use('test-pro')$q$, 'NO_CREDITS');
  assert pg_temp.use('test-free') = 'paid:1:1024', 'último crédito';
  assert pg_temp.use('test-free') = 'free:0:600', 'regreso al gratuito';

  -- Demo: un cliente con saldo no pierde créditos.
  update public.profiles set credits = 50, tier = 'premium' where id = b;
  truncate public.usage_events;
  assert pg_temp.use('demo-pro') = 'free:0:600', 'demo sin créditos';
  assert (select credits = 50 from public.profiles where id = b), 'saldo intacto en demo';
  perform pg_temp.expect_error(format('insert into public.usage_events (user_id,model,provider,reserved_credits,reserved_cost_usd) values (%L,''m'',''demo'',1,0)', b), 'usage_demo_free');

  -- Presupuestos separados. Total 10, gratuito 2, comercial 8.
  truncate public.usage_events;
  update public.profiles set credits = 0 where id = b;
  assert pg_temp.use('test-free', 2) = 'free:0:600', 'gratis real';
  perform pg_temp.expect_error($q$select pg_temp.use('test-free')$q$, 'FREE_BUDGET');
  update public.profiles set credits = 100, tier = 'premium' where id = b;
  assert pg_temp.use('test-pro', 8) = 'paid:2:1024', 'lo gratuito agotado no bloquea al que paga';
  perform pg_temp.expect_error($q$select pg_temp.use('test-pro')$q$, 'BUDGET');
  assert public.month_spend('free') = 2 and public.month_spend('paid') = 8, 'gasto separado';
  update public.profiles set credits = 0 where id = b;
  truncate public.usage_events;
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
truncate public.usage_events;
update public.settings set free_monthly_budget_usd = 0;
\echo OK: freemium, pagos y presupuestos
