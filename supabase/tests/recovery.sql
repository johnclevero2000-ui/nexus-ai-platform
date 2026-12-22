\set ON_ERROR_STOP on
-- Interrupción, recuperación, resolución y auditoría. Se ejecuta después de security.sql.
truncate public.usage_events, public.usage_audit;
update public.profiles set credits = 100, role = case when email = 'a@test' then 'admin' else 'user' end;

create or replace function pg_temp.expect_error(stmt text, expected text) returns void language plpgsql as $$
begin
  begin execute stmt;
  exception when others then
    if position(expected in sqlerrm) = 0 then raise exception 'error inesperado: %', sqlerrm; end if;
    return;
  end;
  raise exception 'debió fallar (%): %', expected, stmt;
end $$;

do $$
declare
  a uuid := '00000000-0000-0000-0000-00000000000a';
  b uuid := '00000000-0000-0000-0000-00000000000b';
  i1 uuid; i2 uuid; i3 uuid; i4 uuid; i5 uuid;
  bal bigint;
begin
  i1 := public.reserve_usage(b,'m','p',10,0.01,10,100);
  i2 := public.reserve_usage(b,'m','p',10,0.01,10,100);
  assert public.sweep_stale_usage() = 0, 'una reserva reciente no se toca';
  update public.usage_events set created_at = now() - interval '11 minutes';
  assert public.sweep_stale_usage() = 2 and public.sweep_stale_usage() = 0, 'barrido idempotente';
  assert (select credits from public.profiles where id = b) = 80, 'sin devolución automática';
  i3 := public.reserve_usage(b,'m','p',10,0.01,10,100);
  perform public.mark_usage_review(i3, 'error 500');
  i4 := public.reserve_usage(b,'m','p',10,0.01,10,100);
  perform public.mark_usage_review(i4, 'timeout');
  assert public.month_spend() = 0.04, 'lo pendiente cuenta en el presupuesto';

  perform public.resolve_usage(a, i1, 'refund', 'no facturado');
  perform public.resolve_usage(a, i2, 'charge', 'facturado');
  perform public.resolve_usage(a, i3, 'waive', 'cortesía');
  assert (select credits from public.profiles where id = b) = 80, 'saldo tras resolver';
  assert public.month_spend() = 0.03, 'gasto tras resolver';
  assert public.settle_usage(i1,10,0.01,1,1) is null, 'una liquidación tardía no duplica';
  -- Liquidación tardía con datos reales antes de que decida el administrador.
  bal := public.settle_usage(i4,4,0.004,1,1);
  assert bal = 86, 'liquidación tardía';
  perform public.mark_usage_review(i4, 'x');
  assert (select status from public.usage_events where id = i4) = 'settled', 'lo cerrado no se reabre';

  assert (select string_agg(to_status, '>' order by id) from public.usage_audit where usage_id = i1)
    = 'reserved>review>refunded', 'auditoría';
  assert (select actor_id = a and note = 'no facturado' from public.usage_audit where usage_id = i1 and to_status = 'refunded'), 'actor';
  assert (select count(*) from public.usage_audit) = 12, 'una fila por transición';
  i5 := public.reserve_usage(b,'m','p',1,0.001,10,100);
  perform public.mark_usage_review(i5, 'x');
  perform pg_temp.expect_error(format('select public.resolve_usage(%L,%L,''refund'',''n'')', b, i5), 'FORBIDDEN');
  perform pg_temp.expect_error(format('select public.resolve_usage(%L,%L,''refund'',''  '')', a, i5), 'NOTE_REQUIRED');
  perform pg_temp.expect_error(format('select public.resolve_usage(%L,%L,null,''n'')', a, i5), 'BAD_ACTION');
  perform pg_temp.expect_error(format('select public.resolve_usage(%L,%L,''refund'',''n'')', a, i1), 'NOT_PENDING');
end $$;

set role service_role;
select pg_temp.expect_error('delete from public.usage_audit', 'permission denied');
select pg_temp.expect_error('update public.usage_audit set note = ''x''', 'permission denied');
reset role;
set role authenticated;
select pg_temp.expect_error('select * from public.usage_audit', 'permission denied');
select pg_temp.expect_error('select public.resolve_usage(gen_random_uuid(),gen_random_uuid(),''refund'',''n'')', 'permission denied');
select pg_temp.expect_error('select public.sweep_stale_usage()', 'permission denied');
select pg_temp.expect_error('select public.mark_usage_review(gen_random_uuid(),''x'')', 'permission denied');
reset role;
\echo OK: recuperación y auditoría
