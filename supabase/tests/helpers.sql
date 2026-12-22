-- Solo pruebas: crea un modelo con el coste y créditos pedidos y reserva con la función real.
create schema test;
update public.settings set free_monthly_budget_usd = 0;
create function test.reserve(p_user uuid, p_credits int, p_cost numeric, p_limit numeric, p_per_minute int, p_demo boolean default false)
returns uuid language plpgsql security definer set search_path = '' as $$
declare mid uuid;
begin
  insert into public.ai_models (label, provider_model, tier, input_usd_per_1m, output_usd_per_1m, credit_cost, max_output_tokens, active, verified_at, is_demo)
  values ('t', format('t-%s-%s', p_credits, p_cost), 'standard', 1, p_cost * 10000, p_credits, 4096, true, now(), p_demo)
  on conflict (provider_model, is_demo) do update set active = true returning id into mid;
  return (select r_usage_id from public.reserve_usage(p_user, mid, p_demo, case when p_demo then 'demo' else 'p' end, 0, 100, p_limit, p_per_minute));
end $$;
grant usage on schema test to service_role;
