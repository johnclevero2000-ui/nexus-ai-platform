-- Economía de créditos, lotes por nivel, concurrencia global y verificación de precios.
-- Incremental: sirve tanto en una base nueva (0001 -> 0004) como sobre 0003 ya aplicada.
do $$ begin
  if exists (select 1 from public.usage_events where status in ('reserved','review') and reserved_credits > 0)
    then raise exception 'Resuelve las operaciones pendientes en /admin antes de aplicar 0004'; end if;
end $$;

-- ===== Parámetros =====
-- 1 crédito = 1/credits_per_usd USD de consumo ya multiplicado. Única conversión: credits_for().
-- Multiplicador, tipo de cambio y margen no tienen valor inicial: sin ellos no se vende ni se cobra.
alter table public.settings
  add column credits_per_usd numeric(12,4) not null default 1000 check (credits_per_usd > 0 and credits_per_usd < 'NaN'),
  add column billing_multiplier numeric(8,4) check (billing_multiplier > 0 and billing_multiplier < 'NaN'),
  add column usd_to_pen numeric(10,4) check (usd_to_pen > 0 and usd_to_pen < 'NaN'),
  add column minimum_gross_margin_percent numeric(5,2) check (minimum_gross_margin_percent >= 0 and minimum_gross_margin_percent < 100),
  add column paid_monthly_budget_usd numeric(10,4) not null default 8 check (paid_monthly_budget_usd >= 0 and paid_monthly_budget_usd < 'NaN'),
  add column global_concurrency int not null default 24 check (global_concurrency between 1 and 1000),
  add column free_daily_per_network int not null default 20 check (free_daily_per_network between 1 and 10000),
  add column price_max_age_hours int not null default 24 check (price_max_age_hours between 1 and 720),
  add column support_contact text not null default '' check (char_length(support_contact) <= 120);

create function public.credits_for(p_cost numeric, p_per_usd numeric, p_multiplier numeric) returns bigint
language sql immutable set search_path = '' as $$ select ceil(p_cost * p_per_usd * p_multiplier)::bigint $$;

-- ===== Catálogo =====
update public.ai_models set active = false where not is_demo;
alter table public.ai_models drop column credit_cost,
  add column available boolean not null default false,
  add column routes text not null default '' check (char_length(routes) <= 500),
  add column checked_input_usd numeric(12,6) check (checked_input_usd > 0),
  add column checked_output_usd numeric(12,6) check (checked_output_usd > 0),
  add column price_checked_at timestamptz,
  -- Los precios configurados cubren siempre la ruta más cara comprobada.
  add constraint model_price_checked check (is_demo or not active or (price_checked_at is not null
    and checked_input_usd is not null and checked_output_usd is not null
    and input_usd_per_1m >= checked_input_usd and output_usd_per_1m >= checked_output_usd));
update public.ai_models set available = true where is_demo;

-- ===== Lotes de créditos =====
create table public.credit_lots (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references public.profiles(id) on delete cascade,
  tier text not null check (tier in ('trial','standard','advanced','premium')),
  granted bigint not null check (granted > 0),
  remaining bigint not null default 0 check (remaining between 0 and granted),
  source text not null check (source in ('purchase','admin','migration')),
  payment_id uuid unique references public.payment_requests(id),  -- una compra acredita una sola vez
  created_at timestamptz not null default now(),
  check ((source = 'purchase') = (payment_id is not null))
);
create index credit_lots_user_idx on public.credit_lots (user_id) where remaining > 0;

create table public.usage_allocations (
  usage_id uuid not null references public.usage_events(id) on delete cascade,
  lot_id uuid not null,
  reserved bigint not null check (reserved > 0),
  charged bigint not null default 0 check (charged between 0 and reserved),
  primary key (usage_id, lot_id)
);

-- El libro sobrevive a la eliminación de la cuenta (solo identificadores) y no se edita.
alter table public.credit_ledger drop constraint credit_ledger_user_id_fkey,
  add column lot_id uuid, add column usage_id uuid, add column payment_id uuid, add column balance bigint;
create trigger credit_ledger_immutable before update or delete or truncate on public.credit_ledger
  for each statement execute function public.forbid_change();

-- Único punto que mueve créditos: lote, saldo, nivel y libro en la misma transacción.
-- profiles.credits y profiles.tier son un resumen de los lotes; sin saldo el nivel es 'free'.
create function public.move_credits(p_lot uuid, p_delta bigint, p_reason text, p_actor uuid default null,
  p_usage uuid default null, p_payment uuid default null) returns void
language plpgsql security definer set search_path = '' as $$
declare v_user uuid; v_balance bigint;
begin
  if p_delta = 0 then return; end if;
  update public.credit_lots set remaining = remaining + p_delta where id = p_lot returning user_id into v_user;
  if not found then return; end if;  -- cuenta eliminada
  update public.profiles p set
    credits = (select coalesce(sum(l.remaining), 0) from public.credit_lots l where l.user_id = v_user),
    tier = coalesce((select l.tier from public.credit_lots l where l.user_id = v_user and l.remaining > 0
      order by public.tier_rank(l.tier) desc limit 1), 'free')
    where p.id = v_user returning p.credits into v_balance;
  insert into public.credit_ledger (user_id, actor_id, delta, reason, lot_id, usage_id, payment_id, balance)
  values (v_user, p_actor, p_delta, p_reason, p_lot, p_usage, p_payment, v_balance);
end $$;

-- Saldos anteriores a los lotes (ninguno en una base nueva).
do $$ declare p record; v_lot uuid; begin
  for p in select * from public.profiles where credits > 0 loop
    insert into public.credit_lots (user_id, tier, granted, source)
    values (p.id, case when p.tier = 'free' then 'trial' else p.tier end, p.credits, 'migration') returning id into v_lot;
    perform public.move_credits(v_lot, p.credits, 'Saldo anterior a los lotes');
  end loop;
end $$;

-- ===== Contabilidad por solicitud: tarifa aplicada y costes comparables =====
alter table public.usage_events
  add column input_usd_per_1m numeric(12,6), add column output_usd_per_1m numeric(12,6),
  add column credits_per_usd numeric(12,4), add column billing_multiplier numeric(8,4),
  add column reported_cost_usd numeric(14,8) check (reported_cost_usd >= 0 and reported_cost_usd < 'NaN'),
  add column calculated_cost_usd numeric(14,8) check (calculated_cost_usd >= 0 and calculated_cost_usd < 'NaN'),
  add column cost_source text check (cost_source in ('reported','calculated','estimated','admin')),
  add column client_hash text check (char_length(client_hash) <= 64);
create index usage_client_idx on public.usage_events (client_hash, created_at) where client_hash is not null;

-- ===== Concurrencia: concesiones con vencimiento =====
-- Las peticiones duran como máximo 120 s; una concesión huérfana deja de contar a los 180 s.
create table public.request_leases (
  usage_id uuid primary key references public.usage_events(id) on delete cascade,
  user_id uuid not null,
  plan text not null,
  expires_at timestamptz not null default now() + interval '180 seconds'
);
create index request_leases_expiry_idx on public.request_leases (expires_at);
create function public.release_lease() returns trigger language plpgsql security definer set search_path = '' as $$
begin
  if old.status = 'reserved' and new.status <> 'reserved' then
    delete from public.request_leases where usage_id = new.id;
  end if;
  return new;
end $$;
create trigger usage_release_lease after update on public.usage_events
  for each row execute function public.release_lease();

-- ===== Permisos =====
alter table public.credit_lots enable row level security;
alter table public.usage_allocations enable row level security;
alter table public.request_leases enable row level security;
revoke all on public.credit_lots, public.usage_allocations, public.request_leases from anon, authenticated, service_role;
grant select on public.credit_lots, public.usage_allocations, public.request_leases to service_role;
grant select on public.credit_lots to authenticated;
create policy own_lots on public.credit_lots for select to authenticated using (user_id = (select auth.uid()));
-- El cliente ve su consumo, no los costes, tarifas ni notas internas.
revoke select on public.usage_events from authenticated;
grant select (id, user_id, model, status, plan, reserved_credits, charged_credits, prompt_tokens, completion_tokens, created_at)
  on public.usage_events to authenticated;

-- ===== Liquidación =====
create function public.tokens_cost(ev public.usage_events, p_prompt int, p_completion int) returns numeric
language sql immutable set search_path = '' as $$
  select case when coalesce(p_prompt, 0) + coalesce(p_completion, 0) > 0
    then round((coalesce(p_prompt, 0) * ev.input_usd_per_1m + coalesce(p_completion, 0) * ev.output_usd_per_1m) / 1000000, 8) end
$$;

-- Cobra p_credits repartidos entre los lotes reservados y devuelve el resto a su lote de origen.
create function public.close_allocations(p_usage uuid, p_credits bigint, p_reason text, p_actor uuid default null) returns void
language plpgsql security definer set search_path = '' as $$
declare a record; v_left bigint := p_credits; v_take bigint;
begin
  for a in select al.* from public.usage_allocations al left join public.credit_lots l on l.id = al.lot_id
    where al.usage_id = p_usage order by public.tier_rank(l.tier), l.created_at, al.lot_id
  loop
    v_take := least(v_left, a.reserved);
    v_left := v_left - v_take;
    update public.usage_allocations set charged = v_take where usage_id = p_usage and lot_id = a.lot_id;
    perform public.move_credits(a.lot_id, a.reserved - v_take, p_reason, p_actor, p_usage);
  end loop;
end $$;

drop function public.settle_usage(uuid,bigint,numeric,int,int);
-- Respuesta entregada. Devuelve los créditos cobrados o null si ya estaba cerrada.
-- Coste: el informado si es > 0; si es 0 o falta, tokens x tarifa. Sin ninguno: COST_UNKNOWN (va a revisión).
create function public.settle_usage(p_id uuid, p_reported numeric, p_prompt int, p_completion int, p_estimated boolean default false)
returns bigint
language plpgsql security definer set search_path = '' as $$
declare
  ev public.usage_events;
  v_calc numeric;
  v_cost numeric;
  v_credits bigint := 0;
  v_charged bigint;
begin
  if not (p_reported >= 0 and p_reported < 'NaN') or p_prompt < 0 or p_completion < 0 or p_estimated is null
    then raise exception 'INVALID_AMOUNT'; end if;
  perform pg_catalog.pg_advisory_xact_lock(727001);
  select * into ev from public.usage_events where id = p_id and status in ('reserved','review') for update;
  if not found then return null; end if;

  if ev.provider = 'demo' then
    v_cost := 0;
  else
    v_calc := public.tokens_cost(ev, p_prompt, p_completion);
    v_cost := round(coalesce(nullif(p_reported, 0), nullif(v_calc, 0)), 8);
    if v_cost is null or v_cost = 0 then raise exception 'COST_UNKNOWN'; end if;
    if ev.plan = 'paid' then v_credits := public.credits_for(v_cost, ev.credits_per_usd, ev.billing_multiplier); end if;
  end if;
  v_charged := least(v_credits, ev.reserved_credits);
  perform public.close_allocations(p_id, v_charged, 'Reserva no consumida');
  update public.usage_events set status = 'settled', charged_credits = v_charged, unbilled_credits = v_credits - v_charged,
    cost_usd = v_cost, reported_cost_usd = p_reported, calculated_cost_usd = v_calc,
    cost_source = case when ev.provider = 'demo' then null when p_reported > 0 then 'reported'
      when p_estimated then 'estimated' else 'calculated' end,
    prompt_tokens = p_prompt, completion_tokens = p_completion,
    note = nullif(concat_ws('; ',
      case when v_cost > ev.reserved_cost_usd then 'El coste real supera la reserva' end,
      case when p_reported = 0 and v_calc > 0 then 'El proveedor informó coste 0 con tokens facturables' end,
      case when p_reported > v_calc * 1.01 then 'El coste informado supera el calculado' end), '')
    where id = p_id;
  return v_charged;
end $$;

-- El proveedor rechazó la petición antes de procesarla (o no llegó a enviarse).
create function public.release_usage(p_id uuid, p_reason text) returns void
language plpgsql security definer set search_path = '' as $$
begin
  perform pg_catalog.pg_advisory_xact_lock(727001);
  perform 1 from public.usage_events where id = p_id and status = 'reserved' for update;
  if not found then return; end if;
  perform public.close_allocations(p_id, 0, 'Solicitud no procesada');
  update public.usage_events set status = 'refunded', note = left(p_reason, 500) where id = p_id;
end $$;

-- p_cost: importe informado por el proveedor; null = desconocido.
create or replace function public.mark_usage_review(
  p_id uuid, p_reason text, p_cost numeric default null, p_prompt int default null, p_completion int default null
) returns void
language plpgsql security definer set search_path = '' as $$
begin
  if not (p_cost >= 0 and p_cost < 'NaN') or p_prompt < 0 or p_completion < 0 then raise exception 'INVALID_AMOUNT'; end if;
  perform pg_catalog.pg_advisory_xact_lock(727001);
  update public.usage_events ev set status = 'review', note = left(p_reason, 500),
    reported_cost_usd = p_cost, calculated_cost_usd = public.tokens_cost(ev, p_prompt, p_completion),
    cost_usd = coalesce(nullif(p_cost, 0), public.tokens_cost(ev, p_prompt, p_completion), 0),
    prompt_tokens = p_prompt, completion_tokens = p_completion
  where id = p_id and status = 'reserved';
end $$;

drop function public.resolve_usage(uuid,uuid,text,text);
-- refund: el proveedor no cobró. charge: cobró, se aplica la fórmula al coste. waive: se devuelve y el gasto se mantiene.
-- p_cost: importe comprobado en el proveedor. Para cobrar hace falta ese dato o uno ya registrado.
create function public.resolve_usage(p_actor uuid, p_id uuid, p_action text, p_note text, p_cost numeric default null) returns void
language plpgsql security definer set search_path = '' as $$
declare ev public.usage_events; v_cost numeric; v_credits bigint := 0; v_charged bigint;
begin
  perform public.assert_admin(p_actor);
  if p_action is null or p_action not in ('refund','charge','waive') then raise exception 'BAD_ACTION'; end if;
  if coalesce(btrim(p_note), '') = '' then raise exception 'NOTE_REQUIRED'; end if;
  if not (p_cost > 0 and p_cost <= 1000) then raise exception 'INVALID_AMOUNT'; end if;
  perform pg_catalog.pg_advisory_xact_lock(727001);
  select * into ev from public.usage_events where id = p_id and status = 'review' for update;
  if not found then raise exception 'NOT_PENDING'; end if;
  v_cost := case when p_action = 'refund' then 0 else coalesce(p_cost, nullif(ev.cost_usd, 0)) end;
  if p_action = 'charge' then
    if v_cost is null then raise exception 'COST_REQUIRED'; end if;
    if ev.plan = 'paid' then v_credits := public.credits_for(v_cost, ev.credits_per_usd, ev.billing_multiplier); end if;
  end if;
  v_charged := least(v_credits, ev.reserved_credits);
  perform public.close_allocations(p_id, v_charged, 'Resolución administrativa', p_actor);
  update public.usage_events set
    status = case p_action when 'refund' then 'refunded' when 'charge' then 'charged' else 'waived' end,
    charged_credits = v_charged, unbilled_credits = v_credits - v_charged,
    cost_usd = coalesce(v_cost, ev.reserved_cost_usd), cost_source = 'admin',
    resolved_by = p_actor, note = left(btrim(p_note), 500)
    where id = p_id;
end $$;

-- ===== Reserva =====
drop function public.reserve_usage(uuid,uuid,boolean,text,int,int,numeric,int);
create function public.reserve_usage(
  p_user uuid, p_model uuid, p_demo boolean, p_provider text, p_input_tokens int, p_max_output int,
  p_monthly_limit numeric, p_per_minute int, p_client text default null
) returns table (r_usage_id uuid, r_model text, r_plan text, r_credits bigint, r_max_output int)
language plpgsql security definer set search_path = '' as $$
declare
  prof public.profiles;
  m public.ai_models;
  cfg public.settings;
  lot record;
  v_id uuid;
  v_plan text := 'free';
  v_credits bigint := 0;
  v_usable bigint;
  v_need bigint;
  v_out int;
  v_cost numeric;
  v_left bigint;
begin
  if p_user is null or p_model is null or p_demo is null or p_provider is null or p_input_tokens is null
     or p_max_output is null or p_monthly_limit is null or p_per_minute is null
     or p_input_tokens < 0 or p_max_output < 1 or p_per_minute < 0
     or not (p_monthly_limit >= 0 and p_monthly_limit < 'NaN') or p_demo <> (p_provider = 'demo')
    then raise exception 'INVALID_AMOUNT'; end if;

  perform pg_catalog.pg_advisory_xact_lock(727001);
  select * into prof from public.profiles where id = p_user for update;
  if not found or prof.is_blocked then raise exception 'BLOCKED'; end if;
  select * into m from public.ai_models where id = p_model and active and available and is_demo = p_demo;
  if not found then raise exception 'MODEL_UNAVAILABLE'; end if;
  select * into cfg from public.settings;

  v_out := least(m.max_output_tokens, p_max_output);
  if p_demo then
    -- Nunca usa créditos: solo respeta el nivel y la cuota diaria.
    if public.tier_rank(m.tier) > public.tier_rank(prof.tier) then raise exception 'TIER_FORBIDDEN'; end if;
    v_cost := 0;
  else
    v_cost := greatest(round((p_input_tokens * m.input_usd_per_1m + v_out * m.output_usd_per_1m) / 1000000, 8), 0.00000001);
    v_need := public.credits_for(v_cost, cfg.credits_per_usd, cfg.billing_multiplier);
    -- Solo cuentan los lotes cuyo nivel autoriza el modelo.
    select coalesce(sum(remaining), 0) into v_usable from public.credit_lots
      where user_id = p_user and public.tier_rank(tier) >= public.tier_rank(m.tier);
    if v_usable >= v_need then  -- falso si falta configurar la economía (v_need null)
      v_plan := 'paid';
      v_credits := v_need;
    elsif m.tier <> 'free' then
      if v_usable = 0 then raise exception 'TIER_FORBIDDEN'; end if;
      if v_need is null then raise exception 'MODEL_UNAVAILABLE'; end if;
      raise exception 'NO_CREDITS';
    end if;
  end if;
  if v_plan = 'free' then
    v_out := least(v_out, cfg.free_max_output_tokens);
    if not p_demo then
      v_cost := greatest(round((p_input_tokens * m.input_usd_per_1m + v_out * m.output_usd_per_1m) / 1000000, 8), 0.00000001);
    end if;
  end if;

  if (select count(*) from public.usage_events where user_id = p_user
      and created_at > now() - interval '1 minute') >= p_per_minute then raise exception 'RATE_LIMIT'; end if;
  delete from public.request_leases where expires_at <= now();
  if (select count(*) from public.request_leases where user_id = p_user and plan = v_plan)
      >= (case when v_plan = 'free' then 1 else 2 end) then raise exception 'CONCURRENCY'; end if;
  if (select count(*) from public.request_leases) >= cfg.global_concurrency then raise exception 'CAPACITY'; end if;

  if v_plan = 'free' then
    if not exists (select 1 from auth.users u where u.id = p_user and u.email_confirmed_at is not null)
      then raise exception 'EMAIL_UNVERIFIED'; end if;
    if not p_demo and (m.input_usd_per_1m > cfg.free_max_input_price or m.output_usd_per_1m > cfg.free_max_output_price)
      then raise exception 'MODEL_UNAVAILABLE'; end if;
    if public.free_used(p_user) >= cfg.free_daily_messages then raise exception 'FREE_LIMIT'; end if;
    -- Varias cuentas desde la misma red comparten un tope adicional.
    if p_client is not null and (select count(*) from public.usage_events where client_hash = p_client and plan = 'free'
        and status <> 'refunded'
        and created_at >= (date_trunc('day', now() at time zone 'America/Lima') at time zone 'America/Lima')) >= cfg.free_daily_per_network
      then raise exception 'NETWORK_LIMIT'; end if;
    if v_cost > 0 and public.month_spend('free') + v_cost > least(cfg.free_monthly_budget_usd, p_monthly_limit)
      then raise exception 'FREE_BUDGET'; end if;
  else
    if (select count(*) from public.usage_events where user_id = p_user and plan = 'paid'
        and created_at > now() - interval '24 hours') >= prof.daily_request_limit then raise exception 'DAILY_LIMIT'; end if;
    if public.month_spend('paid') + v_cost
        > least(cfg.paid_monthly_budget_usd, greatest(0, p_monthly_limit - cfg.free_monthly_budget_usd))
      then raise exception 'BUDGET'; end if;
  end if;

  insert into public.usage_events (user_id, model, provider, plan, reserved_credits, reserved_cost_usd,
    input_usd_per_1m, output_usd_per_1m, credits_per_usd, billing_multiplier, client_hash)
  values (p_user, m.provider_model, p_provider, v_plan, v_credits, v_cost,
    m.input_usd_per_1m, m.output_usd_per_1m, cfg.credits_per_usd, cfg.billing_multiplier, p_client)
  returning id into v_id;
  insert into public.request_leases (usage_id, user_id, plan) values (v_id, p_user, v_plan);

  -- Primero el nivel más bajo que autoriza el modelo y, dentro de él, el lote más antiguo.
  v_left := v_credits;
  for lot in select id, remaining from public.credit_lots
    where v_credits > 0 and user_id = p_user and remaining > 0 and public.tier_rank(tier) >= public.tier_rank(m.tier)
    order by public.tier_rank(tier), created_at, id for update
  loop
    exit when v_left = 0;
    insert into public.usage_allocations (usage_id, lot_id, reserved) values (v_id, lot.id, least(v_left, lot.remaining));
    perform public.move_credits(lot.id, -least(v_left, lot.remaining), 'Reserva de solicitud', null, v_id);
    v_left := v_left - least(v_left, lot.remaining);
  end loop;

  return query select v_id, m.provider_model, v_plan, v_credits, v_out;
end $$;

-- ===== Administración =====
drop function public.admin_update_user(uuid,uuid,bigint,boolean,int);
-- Sumar crea un lote del nivel indicado; restar descuenta de los lotes de ese nivel sin pasar de cero.
create function public.admin_update_user(
  p_actor uuid, p_user uuid, p_delta bigint, p_tier text, p_blocked boolean, p_daily int
) returns void
language plpgsql security definer set search_path = '' as $$
declare old public.profiles; lot record; v_lot uuid; v_left bigint := -coalesce(p_delta, 0);
begin
  perform public.assert_admin(p_actor);
  if coalesce(p_delta, 0) not between -1000000 and 1000000 then raise exception 'INVALID_AMOUNT'; end if;
  if coalesce(p_delta, 0) <> 0 and (p_tier is null or p_tier not in ('trial','standard','advanced','premium'))
    then raise exception 'BAD_TIER'; end if;
  if p_actor = p_user and p_blocked then raise exception 'SELF_BLOCK'; end if;
  perform pg_catalog.pg_advisory_xact_lock(727001);
  select * into old from public.profiles where id = p_user for update;
  if not found then raise exception 'NOT_FOUND'; end if;
  if p_delta > 0 then
    insert into public.credit_lots (user_id, tier, granted, source) values (p_user, p_tier, p_delta, 'admin') returning id into v_lot;
    perform public.move_credits(v_lot, p_delta, 'Ajuste administrativo', p_actor);
  elsif p_delta < 0 then
    for lot in select id, remaining from public.credit_lots where user_id = p_user and tier = p_tier and remaining > 0
      order by created_at, id for update
    loop
      exit when v_left = 0;
      perform public.move_credits(lot.id, -least(v_left, lot.remaining), 'Ajuste administrativo', p_actor);
      v_left := v_left - least(v_left, lot.remaining);
    end loop;
  end if;
  update public.profiles set is_blocked = coalesce(p_blocked, is_blocked),
    daily_request_limit = coalesce(p_daily, daily_request_limit) where id = p_user;
  if p_blocked <> old.is_blocked or p_daily <> old.daily_request_limit then
    insert into public.credit_ledger (user_id, actor_id, delta, reason)
    values (p_user, p_actor, 0, format('Ajuste administrativo (bloqueado: %s, límite diario: %s)',
      coalesce(p_blocked, old.is_blocked), coalesce(p_daily, old.daily_request_limit)));
  end if;
end $$;

-- Coste que representan los créditos, ingreso y margen bruto (antes de impuestos y otros gastos).
create function public.package_report() returns table (id uuid, cost_usd numeric, revenue_usd numeric, margin_percent numeric, ok boolean)
language sql stable security definer set search_path = '' as $$
  select e.id, round(e.cost, 6), round(e.revenue, 6), round(100 * (1 - e.cost / e.revenue), 2),
    coalesce(100 * (1 - e.cost / e.revenue) >= e.minimum, false)
  from (select p.id, p.credits / (s.credits_per_usd * s.billing_multiplier) as cost, p.price_pen / s.usd_to_pen as revenue,
          s.minimum_gross_margin_percent as minimum
        from public.packages p cross join public.settings s) e
$$;
-- Los paquetes anteriores deben volver a pasar el control de margen.
update public.packages set active = false;
alter table public.packages alter column active set default false;

create or replace function public.admin_save_package(p_actor uuid, p jsonb) returns void
language plpgsql security definer set search_path = '' as $$
declare
  cfg public.settings;
  v_id uuid := coalesce(nullif(p->>'id', '')::uuid, gen_random_uuid());
  v_active boolean := coalesce((p->>'active')::boolean, false);
begin
  perform public.assert_admin(p_actor);
  perform pg_catalog.pg_advisory_xact_lock(727001);
  insert into public.packages (id, name, tier, credits, price_pen, active)
  values (v_id, p->>'name', p->>'tier', (p->>'credits')::int, (p->>'price_pen')::numeric, v_active)
  on conflict (id) do update set name = excluded.name, tier = excluded.tier, credits = excluded.credits,
    price_pen = excluded.price_pen, active = excluded.active;
  if v_active then
    select * into cfg from public.settings;
    if cfg.billing_multiplier is null or cfg.usd_to_pen is null or cfg.minimum_gross_margin_percent is null
      then raise exception 'ECONOMICS_REQUIRED'; end if;
    if not (select r.ok from public.package_report() r where r.id = v_id) then raise exception 'LOW_MARGIN'; end if;
  end if;
  insert into public.admin_log (actor_id, action, data) values (p_actor, 'package', p || jsonb_build_object('id', v_id));
end $$;

create or replace function public.admin_save_settings(p_actor uuid, p jsonb) returns void
language plpgsql security definer set search_path = '' as $$
declare v_off uuid[];
begin
  perform public.assert_admin(p_actor);
  perform pg_catalog.pg_advisory_xact_lock(727001);
  update public.settings set
    free_daily_messages = (p->>'free_daily_messages')::int,
    free_max_output_tokens = (p->>'free_max_output_tokens')::int,
    free_monthly_budget_usd = (p->>'free_monthly_budget_usd')::numeric,
    free_max_input_price = (p->>'free_max_input_price')::numeric,
    free_max_output_price = (p->>'free_max_output_price')::numeric,
    free_daily_per_network = (p->>'free_daily_per_network')::int,
    paid_monthly_budget_usd = (p->>'paid_monthly_budget_usd')::numeric,
    global_concurrency = (p->>'global_concurrency')::int,
    price_max_age_hours = (p->>'price_max_age_hours')::int,
    credits_per_usd = (p->>'credits_per_usd')::numeric,
    billing_multiplier = nullif(p->>'billing_multiplier', '')::numeric,
    usd_to_pen = nullif(p->>'usd_to_pen', '')::numeric,
    minimum_gross_margin_percent = nullif(p->>'minimum_gross_margin_percent', '')::numeric,
    yape_number = btrim(coalesce(p->>'yape_number', '')),
    yape_holder = btrim(coalesce(p->>'yape_holder', '')),
    support_contact = btrim(coalesce(p->>'support_contact', ''))
    where id;
  -- Un cambio de economía retira de la venta los paquetes que dejan de cumplir el margen.
  with off as (
    update public.packages k set active = false from public.package_report() r
    where r.id = k.id and k.active and not r.ok returning k.id
  ) select coalesce(array_agg(id), '{}') into v_off from off;
  insert into public.admin_log (actor_id, action, data)
  values (p_actor, 'settings', p || jsonb_build_object('packages_deactivated', to_jsonb(v_off)));
end $$;

drop function public.admin_save_model(uuid,jsonb);
-- p_check lo pone el servidor tras consultar al proveedor: {input, output, routes, available}. Nunca viene del navegador.
create function public.admin_save_model(p_actor uuid, p jsonb, p_check jsonb default null) returns void
language plpgsql security definer set search_path = '' as $$
declare
  cfg public.settings;
  v_id uuid := coalesce(nullif(p->>'id', '')::uuid, gen_random_uuid());
  v_active boolean := coalesce((p->>'active')::boolean, false);
  v_verified boolean := coalesce((p->>'verified')::boolean, false);
  v_in numeric := (p->>'input_usd_per_1m')::numeric;
  v_out numeric := (p->>'output_usd_per_1m')::numeric;
begin
  perform public.assert_admin(p_actor);
  if v_active then
    if not v_verified then raise exception 'NOT_VERIFIED'; end if;
    select * into cfg from public.settings;
    if p->>'tier' = 'free' and (v_in > cfg.free_max_input_price or v_out > cfg.free_max_output_price)
      then raise exception 'FREE_TOO_EXPENSIVE'; end if;
    if p_check is null or (p_check->>'available')::boolean is not true then raise exception 'NOT_AVAILABLE'; end if;
    if not coalesce(v_in >= (p_check->>'input')::numeric and v_out >= (p_check->>'output')::numeric, false)
      then raise exception 'PRICE_TOO_LOW'; end if;
  end if;
  insert into public.ai_models as m (id, label, provider_model, tier, input_usd_per_1m, output_usd_per_1m, max_output_tokens,
    description, capabilities, active, verified_at, verified_by, available, routes, checked_input_usd, checked_output_usd, price_checked_at)
  values (v_id, p->>'label', btrim(p->>'provider_model'), p->>'tier', v_in, v_out, (p->>'max_output_tokens')::int,
    coalesce(p->>'description', ''), coalesce(p->>'capabilities', ''), v_active,
    case when v_verified then now() end, case when v_verified then p_actor end,
    coalesce((p_check->>'available')::boolean, false), coalesce(p_check->>'routes', ''),
    (p_check->>'input')::numeric, (p_check->>'output')::numeric, case when p_check is not null then now() end)
  on conflict (id) do update set label = excluded.label, provider_model = excluded.provider_model, tier = excluded.tier,
    input_usd_per_1m = excluded.input_usd_per_1m, output_usd_per_1m = excluded.output_usd_per_1m,
    max_output_tokens = excluded.max_output_tokens, description = excluded.description, capabilities = excluded.capabilities,
    active = excluded.active, verified_at = excluded.verified_at, verified_by = excluded.verified_by,
    available = excluded.available, routes = excluded.routes, checked_input_usd = excluded.checked_input_usd,
    checked_output_usd = excluded.checked_output_usd, price_checked_at = excluded.price_checked_at
    where not m.is_demo;
  insert into public.admin_log (actor_id, action, data)
  values (p_actor, 'model', p || jsonb_build_object('id', v_id, 'check', p_check));
end $$;

-- Comprobación periódica. Sin precios fiables o con precios por encima de los configurados, el modelo se desactiva.
create function public.admin_check_model(p_actor uuid, p_model uuid, p_check jsonb) returns boolean
language plpgsql security definer set search_path = '' as $$
declare v_active boolean;
begin
  perform public.assert_admin(p_actor);
  update public.ai_models set
    active = active and coalesce(input_usd_per_1m >= (p_check->>'input')::numeric and output_usd_per_1m >= (p_check->>'output')::numeric, false),
    available = coalesce((p_check->>'available')::boolean, false), routes = coalesce(p_check->>'routes', ''),
    checked_input_usd = (p_check->>'input')::numeric, checked_output_usd = (p_check->>'output')::numeric, price_checked_at = now()
    where id = p_model and not is_demo returning active into v_active;
  if not found then raise exception 'NOT_FOUND'; end if;
  insert into public.admin_log (actor_id, action, data)
  values (p_actor, 'model_check', jsonb_build_object('id', p_model, 'check', p_check, 'active', v_active));
  return v_active;
end $$;

-- Coste orientativo de un mensaje: 1000 tokens de entrada y el máximo de salida.
create function public.model_estimates() returns table (id uuid, cost_usd numeric, credits bigint)
language sql stable security definer set search_path = '' as $$
  select m.id, round((1000 * m.input_usd_per_1m + m.max_output_tokens * m.output_usd_per_1m) / 1000000, 6),
    public.credits_for((1000 * m.input_usd_per_1m + m.max_output_tokens * m.output_usd_per_1m) / 1000000, s.credits_per_usd, s.billing_multiplier)
  from public.ai_models m cross join public.settings s
$$;

drop function public.usage_stats();
create function public.usage_stats() returns table (plan text, requests bigint, credits numeric, reserved_usd numeric, review_usd numeric,
  settled_usd numeric, estimated_usd numeric, unbilled_usd numeric, discrepancies bigint)
language sql stable security definer set search_path = '' as $$
  select u.plan, count(*), sum(u.charged_credits),
    coalesce(sum(u.reserved_cost_usd) filter (where u.status = 'reserved'), 0),
    coalesce(sum(greatest(u.reserved_cost_usd, u.cost_usd)) filter (where u.status = 'review'), 0),
    coalesce(sum(u.cost_usd) filter (where u.status in ('settled','charged','waived') and u.cost_source is distinct from 'estimated'), 0),
    coalesce(sum(u.cost_usd) filter (where u.cost_source = 'estimated'), 0),
    -- Gasto que ningún crédito cubre: plan gratuito, devoluciones de cortesía y excesos sobre la reserva.
    coalesce(sum(case when u.plan = 'free' or u.status = 'waived' then u.cost_usd
      when u.unbilled_credits > 0 then greatest(0, u.cost_usd - u.reserved_cost_usd) else 0 end)
      filter (where u.status in ('settled','charged','waived')), 0),
    count(*) filter (where (u.reported_cost_usd = 0 and u.calculated_cost_usd > 0) or u.reported_cost_usd > u.calculated_cost_usd * 1.01)
  from public.usage_events u
  where u.created_at >= (date_trunc('month', now() at time zone 'utc') at time zone 'utc') and u.provider <> 'demo'
  group by u.plan
$$;

-- ===== Recargas =====
alter table public.payment_requests add column economics jsonb;  -- parámetros vigentes al solicitar
revoke select on public.payment_requests from authenticated;
grant select (id, user_id, package_id, package_name, tier, credits, amount_pen, yape_operation, status, reason, created_at, resolved_at)
  on public.payment_requests to authenticated;
-- "0123", "123" y "1-23" son la misma operación.
drop index public.payment_operation_idx;
create unique index payment_operation_idx on public.payment_requests (ltrim(replace(yape_operation, '-', ''), '0'))
  where status in ('pending','approved');

create or replace function public.create_payment_request(p_user uuid, p_demo boolean, p jsonb) returns uuid
language plpgsql security definer set search_path = '' as $$
declare
  pkg public.packages;
  v_operation text := upper(regexp_replace(coalesce(p->>'yape_operation', ''), '[\s-]', '', 'g'));
  v_id uuid;
begin
  if p_demo is distinct from false then raise exception 'DEMO_MODE'; end if;
  perform pg_catalog.pg_advisory_xact_lock(727001);
  if not exists (select 1 from public.profiles where id = p_user and not is_blocked) then raise exception 'BLOCKED'; end if;
  if v_operation !~ '^[0-9A-Z]{4,40}$' or ltrim(v_operation, '0') = '' then raise exception 'BAD_OPERATION'; end if;
  select * into pkg from public.packages where id = (p->>'package_id')::uuid and active;
  if not found then raise exception 'PACKAGE_UNAVAILABLE'; end if;
  -- El cliente confirma el importe que vio; si el precio cambió, debe volver a revisarlo.
  if (p->>'amount_pen')::numeric is distinct from pkg.price_pen then raise exception 'AMOUNT_MISMATCH'; end if;
  if exists (select 1 from public.payment_requests where status in ('pending','approved')
      and ltrim(replace(yape_operation, '-', ''), '0') = ltrim(v_operation, '0')) then raise exception 'DUPLICATE_PAYMENT'; end if;
  if (select count(*) from public.payment_requests where user_id = p_user and status = 'pending') >= 3
     or (select count(*) from public.payment_requests where user_id = p_user and created_at > now() - interval '24 hours') >= 10
    then raise exception 'TOO_MANY_REQUESTS'; end if;
  insert into public.payment_requests (user_id, package_id, package_name, tier, credits, amount_pen, yape_operation, economics)
  select p_user, pkg.id, pkg.name, pkg.tier, pkg.credits, pkg.price_pen, v_operation,
    jsonb_build_object('credits_per_usd', s.credits_per_usd, 'billing_multiplier', s.billing_multiplier, 'usd_to_pen', s.usd_to_pen)
  from public.settings s returning id into v_id;
  return v_id;
end $$;

-- El administrador comprueba en Yape antes de aprobar. Lote, saldo, libro, estado y auditoría: una sola transacción.
create or replace function public.resolve_payment_request(p_actor uuid, p_demo boolean, p jsonb) returns void
language plpgsql security definer set search_path = '' as $$
declare
  req public.payment_requests;
  v_lot uuid;
  v_approve boolean := (p->>'approve')::boolean;
  v_reason text := nullif(left(btrim(coalesce(p->>'reason', '')), 500), '');
begin
  perform public.assert_admin(p_actor);
  if v_approve is null then raise exception 'INVALID_AMOUNT'; end if;
  if v_approve and p_demo is distinct from false then raise exception 'DEMO_MODE'; end if;
  if not v_approve and v_reason is null then raise exception 'REASON_REQUIRED'; end if;
  perform pg_catalog.pg_advisory_xact_lock(727001);
  select * into req from public.payment_requests where id = (p->>'id')::uuid and status = 'pending' for update;
  if not found then raise exception 'NOT_PENDING'; end if;
  if v_approve then
    if (p->>'amount_pen')::numeric is distinct from req.amount_pen then raise exception 'AMOUNT_MISMATCH'; end if;
    if not exists (select 1 from public.profiles where id = req.user_id) then raise exception 'NOT_FOUND'; end if;
    insert into public.credit_lots (user_id, tier, granted, source, payment_id)
    values (req.user_id, req.tier, req.credits, 'purchase', req.id) returning id into v_lot;
    perform public.move_credits(v_lot, req.credits, 'Recarga Yape aprobada', p_actor, null, req.id);
  end if;
  update public.payment_requests set status = case when v_approve then 'approved' else 'rejected' end,
    reason = v_reason, resolved_by = p_actor, resolved_at = now() where id = req.id;
end $$;

revoke all on function public.credits_for(numeric,numeric,numeric), public.move_credits(uuid,bigint,text,uuid,uuid,uuid),
  public.release_lease(), public.tokens_cost(public.usage_events,int,int), public.close_allocations(uuid,bigint,text,uuid),
  public.settle_usage(uuid,numeric,int,int,boolean), public.release_usage(uuid,text),
  public.resolve_usage(uuid,uuid,text,text,numeric), public.reserve_usage(uuid,uuid,boolean,text,int,int,numeric,int,text),
  public.admin_update_user(uuid,uuid,bigint,text,boolean,int), public.package_report(), public.admin_save_model(uuid,jsonb,jsonb),
  public.admin_check_model(uuid,uuid,jsonb), public.model_estimates(), public.usage_stats()
  from public, anon, authenticated, service_role;
grant execute on function public.settle_usage(uuid,numeric,int,int,boolean), public.release_usage(uuid,text),
  public.resolve_usage(uuid,uuid,text,text,numeric), public.reserve_usage(uuid,uuid,boolean,text,int,int,numeric,int,text),
  public.admin_update_user(uuid,uuid,bigint,text,boolean,int), public.package_report(), public.admin_save_model(uuid,jsonb,jsonb),
  public.admin_check_model(uuid,uuid,jsonb), public.model_estimates(), public.usage_stats() to service_role;
