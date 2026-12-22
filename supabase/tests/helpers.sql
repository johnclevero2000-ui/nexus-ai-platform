-- Solo pruebas. Multiplicador, cambio y margen son valores de prueba, no una propuesta comercial.
create schema test;
insert into public.economic_policies (credits_per_usd, billing_multiplier, usd_to_pen, minimum_gross_margin_percent) values (1000, 1, 4, 0);
update public.settings set policy_version = 1, free_monthly_budget_usd = 0, paid_monthly_budget_usd = 100,
  billing_multiplier = 1, usd_to_pen = 4, minimum_gross_margin_percent = 0;
-- Reserva con la función real. Con 1000 créditos/USD y multiplicador 1, 0,01 USD = 10 créditos.
create function test.reserve(p_user uuid, p_cost numeric, p_limit numeric, p_per_minute int, p_demo boolean default false, p_tier text default 'standard')
returns uuid language plpgsql security definer set search_path = '' as $$
declare mid uuid;
begin
  insert into public.ai_models (label, provider_model, tier, input_usd_per_1m, output_usd_per_1m, max_output_tokens, active, verified_at, is_demo,
    available, checked_input_usd, checked_output_usd, price_checked_at)
  values ('t', format('t-%s-%s', p_tier, p_cost), p_tier, 1, p_cost * 10000, 4096, true, now(), p_demo, true, 0.5,
    case when p_cost > 0 then p_cost * 10000 end, now())
  on conflict (provider_model, is_demo) do update set active = true returning id into mid;
  return (select r_usage_id from public.reserve_usage(p_user, mid, p_demo, case when p_demo then 'demo' else 'p' end, 0, 100, p_limit, p_per_minute));
end $$;
-- Deja al usuario con un único lote del nivel indicado.
create function test.give(p_user uuid, p_credits bigint, p_tier text default 'premium') returns void
language plpgsql security definer set search_path = '' as $$
declare lot uuid;
begin
  delete from public.credit_lots where user_id = p_user;
  update public.profiles set credits = 0, tier = 'free' where id = p_user;
  if p_credits > 0 then
    insert into public.credit_lots (user_id, tier, granted, source, policy_version, credits_per_usd, billing_multiplier, usd_to_pen)
    values (p_user, p_tier, p_credits, 'admin', 1, 1000, 1, 4) returning id into lot;
    perform public.move_credits(lot, p_credits, 'prueba');
  end if;
end $$;
create function test.reset() returns void language sql security definer set search_path = '' as $$
  truncate public.usage_events, public.usage_audit, public.usage_allocations, public.request_leases, public.notifications $$;
-- Saldo = suma de lotes = suma del libro, siempre.
create function test.check() returns void language plpgsql security definer set search_path = '' as $$
begin
  assert not exists (select 1 from public.profiles p where p.credits <> (select coalesce(sum(remaining), 0) from public.credit_lots l where l.user_id = p.id)), 'saldo distinto de los lotes';
  assert not exists (select 1 from public.credit_lots l where l.remaining <> (select coalesce(sum(delta), 0) from public.credit_ledger g where g.lot_id = l.id)), 'lote distinto del libro';
  assert not exists (select 1 from public.request_leases r join public.usage_events u on u.id = r.usage_id where u.status <> 'reserved' and r.released_at is null), 'concesión sin liberar';
end $$;
grant usage on schema test to service_role;
