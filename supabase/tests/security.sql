\set ON_ERROR_STOP on
insert into auth.users values ('00000000-0000-0000-0000-00000000000a','a@test'), ('00000000-0000-0000-0000-00000000000b','b@test');

create function pg_temp.expect_error(stmt text, expected text) returns void language plpgsql as $$
begin
  begin execute stmt;
  exception when others then
    if position(expected in sqlerrm) = 0 then raise exception 'error inesperado: %', sqlerrm; end if;
    return;
  end;
  raise exception 'debió fallar (%): %', expected, stmt;
end $$;

select test.give(id, 100) from public.profiles;
set role service_role;
do $$
declare a uuid := '00000000-0000-0000-0000-00000000000a'; id uuid; bal bigint; conv uuid;
begin
  id := test.reserve(a,0.04,10,10);
  assert (select credits from public.profiles where profiles.id = a) = 60, 'reserva';
  bal := public.settle_usage(id,0.01,5,5);
  assert bal = 10 and (select credits from public.profiles where profiles.id = a) = 90, 'liquidación';
  assert public.settle_usage(id,0,0,0) is null, 'doble liquidación';
  assert public.month_spend() = 0.01, 'gasto';
  insert into public.conversations (user_id,title,model) values (a,'x','m') returning conversations.id into conv;
  insert into public.messages (conversation_id,user_id,role,content) values (conv,a,'user','secreto');
end $$;
select pg_temp.expect_error($q$select test.reserve('00000000-0000-0000-0000-00000000000a',0.999,10,10)$q$, 'NO_CREDITS');
select pg_temp.expect_error($q$select test.reserve('00000000-0000-0000-0000-00000000000a',0.02,0.015,10)$q$, 'BUDGET');
select pg_temp.expect_error($q$select test.reserve('00000000-0000-0000-0000-00000000000a',0.001,10,1)$q$, 'RATE_LIMIT');
select pg_temp.expect_error($q$insert into public.messages (conversation_id,user_id,role,content) select id,'00000000-0000-0000-0000-00000000000b','user','x' from public.conversations$q$, 'foreign key');
select pg_temp.expect_error($q$select public.admin_update_user('00000000-0000-0000-0000-00000000000a','00000000-0000-0000-0000-00000000000b',1,'trial',null,null)$q$, 'FORBIDDEN');

reset role;
set role authenticated;
set request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000b';
do $$ begin
  assert (select count(*) from public.profiles) = 1, 'perfil ajeno visible';
  assert (select count(*) from public.messages) = 0, 'mensajes ajenos visibles';
  assert (select count(*) from public.conversations) = 0, 'chats ajenos visibles';
  assert (select count(*) from public.usage_events) = 0, 'consumo ajeno visible';
  delete from public.conversations;
end $$;
select pg_temp.expect_error($q$update public.profiles set role='admin', credits=999999$q$, 'permission denied');
select pg_temp.expect_error($q$insert into public.conversations (user_id,title,model) values (auth.uid(),'x','m')$q$, 'permission denied');
select pg_temp.expect_error($q$select public.settle_usage(gen_random_uuid(),0,0,0)$q$, 'permission denied');
select pg_temp.expect_error($q$select public.reserve_usage(auth.uid(),gen_random_uuid(),true,'demo',1,1,10,10)$q$, 'permission denied');
select pg_temp.expect_error($q$select public.admin_update_user(auth.uid(),auth.uid(),999,'premium',null,null)$q$, 'permission denied');
select pg_temp.expect_error('select cost_usd from public.usage_events', 'permission denied');
select pg_temp.expect_error('select economics from public.payment_requests', 'permission denied');
select pg_temp.expect_error('update public.credit_lots set remaining = granted', 'permission denied');
do $$ begin assert (select count(*) from public.credit_lots) = 1, 'lotes ajenos visibles'; end $$;
reset role;
select test.check();
do $$ begin assert (select count(*) from public.conversations) = 1, 'b borró el chat de a'; end $$;
\echo OK: RLS y contabilidad
