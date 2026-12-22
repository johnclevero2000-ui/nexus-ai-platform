\set ON_ERROR_STOP on
-- Importes inválidos, excesos sobre la reserva y permisos. Se ejecuta después de recovery.sql.
select test.reset();
select test.give(id, 100) from public.profiles;
update public.profiles set is_blocked = false, role = case when email = 'a@test' then 'admin' else 'user' end;

create or replace function pg_temp.expect_error(stmt text, expected text) returns void language plpgsql as $$
begin
  begin execute stmt;
  exception when others then
    if position(expected in sqlerrm) = 0 then raise exception 'error inesperado en %: %', stmt, sqlerrm; end if;
    return;
  end;
  raise exception 'debió fallar (%): %', expected, stmt;
end $$;

-- Reservas con parámetros inválidos y modelos sin precio.
select pg_temp.expect_error(format('select public.reserve_usage(''00000000-0000-0000-0000-00000000000b'',gen_random_uuid(),false,''p'',%s,100)', args), 'INVALID_AMOUNT')
from (values ('-1,100,10'), ('1,0,10'), ('1,100,-1'), ('1,100,''NaN'''), ('1,100,null'), ('null,100,10')) as t(args);
select pg_temp.expect_error($q$insert into public.ai_models (label,provider_model,tier,input_usd_per_1m,output_usd_per_1m,max_output_tokens) values ('x','x','free',0,1,600)$q$, 'check constraint');
select pg_temp.expect_error($q$insert into public.ai_models (label,provider_model,tier,input_usd_per_1m,output_usd_per_1m,max_output_tokens) values ('x','x','free',-1,1,600)$q$, 'check constraint');

do $$
declare
  a uuid := '00000000-0000-0000-0000-00000000000a';
  b uuid := '00000000-0000-0000-0000-00000000000b';
  i uuid; d uuid; bad text; bal bigint;
begin
  i := test.reserve(b,0.01,10,100);
  foreach bad in array array['-1,1,1', '''NaN'',1,1', '0,-1,1', '0,1,-1'] loop
    perform pg_temp.expect_error(format('select public.settle_usage(%L,%s)', i, bad), 'INVALID_AMOUNT');
  end loop;
  perform pg_temp.expect_error(format('select public.settle_usage(%L,null,null,null)', i), 'COST_UNKNOWN');
  perform pg_temp.expect_error(format('select public.settle_usage(%L,0,0,0)', i), 'COST_UNKNOWN');
  perform pg_temp.expect_error(format('select public.mark_usage_review(%L,''x'',-1)', i), 'INVALID_AMOUNT');
  assert (select credits from public.profiles where id = b) = 90, 'un rechazo no mueve saldo';

  -- Coste real por encima de la reserva: se cobra solo lo reservado y se registra todo.
  bal := public.settle_usage(i, 0.5, 10, 10);
  assert bal = 10 and (select credits from public.profiles where id = b) = 90, 'no cobra más que la reserva';
  assert (select charged_credits = 10 and unbilled_credits = 490 and cost_usd = 0.5 and reserved_cost_usd = 0.01
          and note is not null from public.usage_events where id = i), 'desviación visible';
  assert (select cost_usd = 0.5 and unbilled_credits = 490 from public.usage_audit where usage_id = i and to_status = 'settled'), 'desviación auditada';
  assert public.month_spend() = 0.5, 'el exceso consume presupuesto';
  perform pg_temp.expect_error(format('select test.reserve(%L,0.01,0.5,100)', b), 'BUDGET');

  -- Coste conocido en una operación en revisión: cuenta y no se pierde al resolver.
  i := test.reserve(b,0.01,10,100);
  perform public.mark_usage_review(i, 'x', 0.2, 1, 1);
  assert public.month_spend() = 0.7, 'revisión con coste conocido';
  perform public.resolve_usage(a, i, 'charge', 'n');
  assert (select cost_usd = 0.2 and charged_credits = 10 and unbilled_credits = 190 from public.usage_events where id = i), 'cargo con coste real';

  -- Coste informado 0 con tokens: se cobra lo calculado y queda señalado. 100 tokens a 100 USD/M = 0,01.
  i := test.reserve(b,0.01,10,100);
  assert public.settle_usage(i, 0, 0, 50) = 5, 'coste cero con tokens facturables';
  assert (select cost_usd = 0.005 and reported_cost_usd = 0 and calculated_cost_usd = 0.005 and cost_source = 'calculated' and note is not null
    from public.usage_events where id = i), 'diferencia auditada';
  -- Estimación documentada y rechazo antes de procesar.
  i := test.reserve(b,0.01,10,100);
  assert public.settle_usage(i, null, 0, 20, true) = 2, 'cobro estimado';
  assert (select cost_source = 'estimated' from public.usage_events where id = i), 'estimación';
  i := test.reserve(b,0.01,10,100);
  perform public.release_usage(i, 'El proveedor respondió 400');
  perform public.release_usage(i, 'otra vez');
  assert (select status = 'refunded' and cost_usd = 0 and note like '%400' from public.usage_events where id = i), 'rechazo registrado';
  assert (select credits from public.profiles where id = b) = 73, 'saldo exacto';

  d := test.reserve(b,0,0,100,true);
  assert public.settle_usage(d,0.01,1,1) = 0, 'demo sin cobro';
  assert (select cost_usd = 0 from public.usage_events where id = d), 'demo sin coste';

  perform pg_temp.expect_error(format('update public.usage_events set charged_credits = reserved_credits + 1 where id = %L', d), 'check constraint');
  perform pg_temp.expect_error(format('update public.profiles set credits = -1 where id = %L', b), 'check constraint');
  perform pg_temp.expect_error(format('select public.admin_update_user(%L,%L,5000000,''trial'',null,null)', a, b), 'INVALID_AMOUNT');
  perform pg_temp.expect_error(format('select public.admin_update_user(%L,%L,1,''trial'',null,null)', b, b), 'FORBIDDEN');
  perform public.admin_update_user(a, b, 0, null, true, null);
  assert (select count(*) from public.credit_ledger where user_id = b and actor_id = a and delta = 0) = 1, 'bloqueo auditado';
  perform pg_temp.expect_error(format('select public.admin_update_user(%L,%L,5,null,null,null)', a, b), 'BAD_TIER');
  perform public.admin_update_user(a, b, -500, 'premium', null, null);
  assert (select credits = 0 and tier = 'free' from public.profiles where id = b), 'nunca baja de cero';
  perform pg_temp.expect_error('delete from public.credit_ledger', 'IMMUTABLE');
  perform test.check();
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
