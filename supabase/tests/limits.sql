\set ON_ERROR_STOP on
-- Importes inválidos, excesos sobre la reserva y permisos. Se ejecuta después de recovery.sql.
truncate public.usage_events, public.usage_audit;
update public.profiles set credits = 100, is_blocked = false, role = case when email = 'a@test' then 'admin' else 'user' end;

create or replace function pg_temp.expect_error(stmt text, expected text) returns void language plpgsql as $$
begin
  begin execute stmt;
  exception when others then
    if position(expected in sqlerrm) = 0 then raise exception 'error inesperado en %: %', stmt, sqlerrm; end if;
    return;
  end;
  raise exception 'debió fallar (%): %', expected, stmt;
end $$;

-- Reservas inválidas: negativos, NaN, nulos, coste cero en modelo real o coste en demo.
select pg_temp.expect_error(format('select public.reserve_usage(''00000000-0000-0000-0000-00000000000b'',''m'',%s,10,100)', args), err)
from (values
  ('''p'',-1,0.01', 'INVALID_AMOUNT'), ('''p'',1,-0.01', 'INVALID_AMOUNT'), ('''p'',1,''NaN''', 'INVALID_AMOUNT'),
  ('''p'',null,0.01', 'INVALID_AMOUNT'), ('''p'',1,null', 'INVALID_AMOUNT'),
  ('''p'',1,0', 'INVALID_PRICE'), ('''p'',1,0.000000001', 'INVALID_PRICE'), ('''p'',0,0.01', 'INVALID_PRICE'),
  ('''demo'',1,0.01', 'INVALID_PRICE')) as t(args, err);
select pg_temp.expect_error($q$select public.reserve_usage('00000000-0000-0000-0000-00000000000b','m','p',1,0.01,null,100)$q$, 'INVALID_AMOUNT');
select pg_temp.expect_error($q$select public.reserve_usage('00000000-0000-0000-0000-00000000000b','m','p',1,0.01,'NaN',100)$q$, 'INVALID_AMOUNT');

do $$
declare
  a uuid := '00000000-0000-0000-0000-00000000000a';
  b uuid := '00000000-0000-0000-0000-00000000000b';
  i uuid; d uuid; bad text; bal bigint;
begin
  i := public.reserve_usage(b,'m','p',10,0.01,10,100);
  foreach bad in array array['-1,0,1,1', '1,-1,1,1', '1,''NaN'',1,1', '1,null,1,1', 'null,0,1,1', '1,0,-1,1', '1,0,1,-1'] loop
    perform pg_temp.expect_error(format('select public.settle_usage(%L,%s)', i, bad), 'INVALID_AMOUNT');
  end loop;
  perform pg_temp.expect_error(format('select public.mark_usage_review(%L,''x'',-1)', i), 'INVALID_AMOUNT');
  assert (select credits from public.profiles where id = b) = 90, 'un rechazo no mueve saldo';

  -- Coste real por encima de la reserva: se cobra solo lo reservado y se registra todo.
  bal := public.settle_usage(i, 500, 0.5, 10, 10);
  assert bal = 90, 'no cobra más que la reserva';
  assert (select charged_credits = 10 and unbilled_credits = 490 and cost_usd = 0.5 and reserved_cost_usd = 0.01
          and note is not null from public.usage_events where id = i), 'desviación visible';
  assert (select cost_usd = 0.5 and unbilled_credits = 490 from public.usage_audit where usage_id = i and to_status = 'settled'), 'desviación auditada';
  assert public.month_spend() = 0.5, 'el exceso consume presupuesto';
  perform pg_temp.expect_error(format('select public.reserve_usage(%L,''m'',''p'',1,0.01,0.5,100)', b), 'BUDGET');

  -- Coste conocido en una operación en revisión: cuenta y no se pierde al resolver.
  i := public.reserve_usage(b,'m','p',10,0.01,10,100);
  perform public.mark_usage_review(i, 'x', 0.2, 1, 1);
  assert public.month_spend() = 0.7, 'revisión con coste conocido';
  perform public.resolve_usage(a, i, 'charge', 'n');
  assert (select cost_usd = 0.2 and charged_credits = 10 from public.usage_events where id = i), 'cargo con coste real';

  d := public.reserve_usage(b,'demo-fast','demo',1,0,0,100);
  perform pg_temp.expect_error(format('select public.settle_usage(%L,1,0.01,1,1)', d), 'check constraint');
  perform public.settle_usage(d,1,0,null,null);

  perform pg_temp.expect_error(format('update public.usage_events set charged_credits = reserved_credits + 1 where id = %L', d), 'check constraint');
  perform pg_temp.expect_error(format('update public.profiles set credits = -1 where id = %L', b), 'check constraint');
  perform pg_temp.expect_error(format('select public.admin_update_user(%L,%L,5000000,null,null)', a, b), 'INVALID_AMOUNT');
  perform pg_temp.expect_error(format('select public.admin_update_user(%L,%L,1,null,null)', b, b), 'FORBIDDEN');
  perform public.admin_update_user(a, b, 0, true, null);
  assert (select count(*) from public.credit_ledger where user_id = b and actor_id = a and delta = 0) = 1, 'bloqueo auditado';
end $$;

-- El backend no puede saltarse las funciones.
set role service_role;
select pg_temp.expect_error('update public.profiles set credits = 999', 'permission denied');
select pg_temp.expect_error('update public.usage_events set cost_usd = 0', 'permission denied');
select pg_temp.expect_error('delete from public.usage_events', 'permission denied');
select pg_temp.expect_error('delete from public.credit_ledger', 'permission denied');
select pg_temp.expect_error('insert into public.usage_audit default values', 'permission denied');
reset role;

do $$ begin
  assert not exists (select 1 from pg_proc p where p.pronamespace = 'public'::regnamespace
    and (has_function_privilege('anon', p.oid, 'execute') or has_function_privilege('authenticated', p.oid, 'execute'))), 'función expuesta';
  assert not exists (select 1 from pg_class c where c.relnamespace = 'public'::regnamespace and c.relkind = 'r'
    and (not c.relrowsecurity or has_table_privilege('anon', c.oid, 'select,insert,update,delete')
      or has_table_privilege('authenticated', c.oid, 'insert,update,truncate'))), 'tabla expuesta';
end $$;
\echo OK: importes, excesos y permisos
