\set ON_ERROR_STOP on
-- Nivel gratuito, niveles de pago, Yape y presupuestos separados.
truncate public.usage_events, public.usage_audit, public.payments;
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
-- Reserva demo/real y devuelve el plan usado; las filas quedan liquidadas.
create or replace function pg_temp.use(p_model text, p_cost numeric default 0.001, p_total numeric default 10) returns text language plpgsql as $$
declare r record; m public.ai_models;
begin
  select * into m from public.ai_models where provider_model = p_model;
  select * into r from public.reserve_usage('00000000-0000-0000-0000-00000000000b', m.id, m.is_demo,
    case when m.is_demo then 'demo' else 'openuncensored' end, 100, 1024, p_total, 1000);
  perform public.settle_usage(r.r_usage_id, r.r_credits, case when m.is_demo then 0 else p_cost end, 1, 1);
  return r.r_plan || ':' || r.r_credits || ':' || r.r_max_output;
end $$;

do $$
declare
  a uuid := '00000000-0000-0000-0000-00000000000a';
  b uuid := '00000000-0000-0000-0000-00000000000b';
  pkg uuid; pay jsonb;
begin
  -- Cinco gratuitos al día; el sexto se bloquea y el día de Lima reinicia.
  for i in 1..5 loop assert pg_temp.use('demo-free') = 'free:0:600', 'gratuito'; end loop;
  perform pg_temp.expect_error($q$select pg_temp.use('demo-free')$q$, 'FREE_LIMIT');
  update public.usage_events set created_at = (date_trunc('day', now() at time zone 'America/Lima') at time zone 'America/Lima') - interval '1 second';
  assert public.free_used(b) = 0 and pg_temp.use('demo-free') = 'free:0:600', 'reinicio diario';
  perform pg_temp.expect_error($q$select pg_temp.use('demo-pro')$q$, 'TIER_FORBIDDEN');
  update auth.users set email_confirmed_at = null where id = b;
  perform pg_temp.expect_error($q$select pg_temp.use('demo-free')$q$, 'EMAIL_UNVERIFIED');
  update auth.users set email_confirmed_at = now() where id = b;

  -- Pago aprobado: nivel y créditos.
  perform public.admin_save_package(a, '{"name":"Std","tier":"standard","credits":"3","price_pen":"20","active":true}');
  select id into pkg from public.packages where name = 'Std';
  pay := jsonb_build_object('email','b@test','package_id',pkg,'amount_pen','20','yape_operation','op-123456');
  perform pg_temp.expect_error(format('select public.approve_yape_payment(%L,%L)', b, pay), 'FORBIDDEN');
  perform pg_temp.expect_error(format('select public.approve_yape_payment(%L,%L)', a, pay || '{"amount_pen":"1"}'), 'AMOUNT_MISMATCH');
  perform public.approve_yape_payment(a, pay);
  perform pg_temp.expect_error(format('select public.approve_yape_payment(%L,%L)', a, pay || '{"yape_operation":" OP-123456 "}'), 'DUPLICATE_PAYMENT');
  assert (select credits = 3 and tier = 'standard' from public.profiles where id = b), 'acreditado';
  assert pg_temp.use('demo-pro') = 'paid:2:1024', 'acceso Pro';
  -- Queda 1 crédito: el modelo de 2 se bloquea; el gratuito de 1 lo consume y vuelve al plan gratis.
  perform pg_temp.expect_error($q$select pg_temp.use('demo-pro')$q$, 'NO_CREDITS');
  assert pg_temp.use('demo-free') = 'paid:1:600', 'último crédito';
  perform pg_temp.expect_error($q$select pg_temp.use('demo-pro')$q$, 'NO_CREDITS');
  assert pg_temp.use('demo-free') = 'free:0:600', 'regreso al gratuito';

  -- Catálogo real: exige verificación y precio bajo para lo gratuito.
  perform pg_temp.expect_error(format('select public.admin_save_model(%L,%L)', a, '{"active":true,"verified":false}'::jsonb), 'NOT_VERIFIED');
  perform pg_temp.expect_error(format('select public.admin_save_model(%L,%L)', a, '{"active":true,"verified":true,"tier":"free","input_usd_per_1m":"5","output_usd_per_1m":"9"}'::jsonb), 'FREE_TOO_EXPENSIVE');
  perform pg_temp.expect_error(format('select public.admin_save_model(%L,%L)', b, '{}'::jsonb), 'FORBIDDEN');
  -- Identificadores ficticios, solo en la base de pruebas.
  perform public.admin_save_model(a, '{"label":"F","provider_model":"test-free","tier":"free","input_usd_per_1m":"1","output_usd_per_1m":"1","credit_cost":"1","max_output_tokens":"4096","active":true,"verified":true}');
  perform public.admin_save_model(a, '{"label":"P","provider_model":"test-pro","tier":"premium","input_usd_per_1m":"10","output_usd_per_1m":"10","credit_cost":"5","max_output_tokens":"1024","active":true,"verified":true}');

  -- Presupuestos separados. Total 10, gratuito 2, comercial 8.
  truncate public.usage_events;
  update public.profiles set credits = 0 where id = b;
  assert pg_temp.use('test-free', 2) = 'free:0:600', 'gratis real';
  perform pg_temp.expect_error($q$select pg_temp.use('test-free')$q$, 'FREE_BUDGET');
  update public.profiles set credits = 100, tier = 'premium' where id = b;
  assert pg_temp.use('test-pro', 8) = 'paid:5:1024', 'lo gratuito agotado no bloquea al que paga';
  perform pg_temp.expect_error($q$select pg_temp.use('test-pro')$q$, 'BUDGET');
  assert public.month_spend('free') = 2 and public.month_spend('paid') = 8, 'gasto separado';
  update public.profiles set credits = 0 where id = b;
  truncate public.usage_events;
  assert pg_temp.use('test-free', 0.001) = 'free:0:600';
  update public.usage_events set cost_usd = 0;
  assert public.free_used(b) = 0, 'un fallo sin cargo no gasta mensaje';
end $$;

set role authenticated;
set request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000b';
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
