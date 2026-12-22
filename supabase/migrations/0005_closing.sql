-- Cierre técnico: precios vigentes, disponibilidad por nivel, política económica versionada,
-- operaciones Yape irrepetibles, avisos al cliente e informe económico.
-- Incremental sobre 0004; sirve en una base nueva y en una con datos.

-- ===== Política económica versionada =====
-- Cada combinación de parámetros es una versión inmutable. Cada lote conserva y usa la de su compra.
create table public.economic_policies (
  version int generated always as identity primary key,
  credits_per_usd numeric(12,4) not null check (credits_per_usd > 0),
  billing_multiplier numeric(8,4) not null check (billing_multiplier > 0),
  usd_to_pen numeric(10,4) not null check (usd_to_pen > 0),
  minimum_gross_margin_percent numeric(5,2) not null check (minimum_gross_margin_percent >= 0 and minimum_gross_margin_percent < 100),
  created_by uuid,
  created_at timestamptz not null default now()
);
create trigger economic_policies_immutable before update or delete or truncate on public.economic_policies
  for each statement execute function public.forbid_change();
alter table public.settings add column policy_version int references public.economic_policies(version);
with created as (
  insert into public.economic_policies (credits_per_usd, billing_multiplier, usd_to_pen, minimum_gross_margin_percent)
  select credits_per_usd, billing_multiplier, usd_to_pen, minimum_gross_margin_percent from public.settings
  where billing_multiplier is not null and usd_to_pen is not null and minimum_gross_margin_percent is not null
  returning version
) update public.settings set policy_version = (select version from created);

-- Los lotes sobreviven a la cuenta (solo identificadores): sin ellos el informe económico perdería ventas.
alter table public.credit_lots drop constraint credit_lots_user_id_fkey,
  add column policy_version int references public.economic_policies(version),
  add column credits_per_usd numeric(12,4) check (credits_per_usd > 0),
  add column billing_multiplier numeric(8,4) check (billing_multiplier > 0),
  add column usd_to_pen numeric(10,4) check (usd_to_pen > 0),
  add column package_id uuid references public.packages(id),
  add column price_pen numeric(10,2) check (price_pen > 0),
  add column yape_operation text,
  alter column created_at set default clock_timestamp();  -- orden FIFO estable
update public.credit_lots l set
  package_id = r.package_id, price_pen = r.amount_pen, yape_operation = r.yape_operation,
  credits_per_usd = (r.economics->>'credits_per_usd')::numeric, billing_multiplier = (r.economics->>'billing_multiplier')::numeric,
  usd_to_pen = (r.economics->>'usd_to_pen')::numeric
  from public.payment_requests r where r.id = l.payment_id;
update public.credit_lots l set credits_per_usd = s.credits_per_usd, billing_multiplier = s.billing_multiplier,
  usd_to_pen = s.usd_to_pen, policy_version = s.policy_version
  from public.settings s where l.billing_multiplier is null and s.policy_version is not null;
-- Solo un saldo anterior a la primera política puede carecer de condiciones: recibe las de esa primera política.
create function public.guard_lot() returns trigger language plpgsql set search_path = '' as $$
begin
  if (to_jsonb(new) - 'remaining') is distinct from (to_jsonb(old) - 'remaining')
     and not (old.billing_multiplier is null and (to_jsonb(new) - array['remaining','policy_version','credits_per_usd','billing_multiplier','usd_to_pen'])
       = (to_jsonb(old) - array['remaining','policy_version','credits_per_usd','billing_multiplier','usd_to_pen']))
    then raise exception 'IMMUTABLE'; end if;
  return new;
end $$;
create trigger credit_lots_guard before update on public.credit_lots for each row execute function public.guard_lot();
-- El cliente ve sus lotes, no el multiplicador ni la conversión.
revoke select on public.credit_lots from authenticated;
grant select (id, user_id, tier, granted, remaining, source, payment_id, price_pen, yape_operation, created_at)
  on public.credit_lots to authenticated;

-- rate = créditos por USD de coste según las condiciones del lote; seq = orden de consumo.
alter table public.usage_allocations add column rate numeric(20,8) check (rate > 0), add column seq int;
update public.usage_allocations al set rate = u.credits_per_usd * u.billing_multiplier, seq = o.n
  from public.usage_events u, (select a.usage_id, a.lot_id, row_number() over (partition by a.usage_id
      order by public.tier_rank(l.tier), l.created_at, a.lot_id) as n
    from public.usage_allocations a left join public.credit_lots l on l.id = a.lot_id) o
  where u.id = al.usage_id and o.usage_id = al.usage_id and o.lot_id = al.lot_id;
alter table public.usage_allocations alter column rate set not null, alter column seq set not null;
alter table public.usage_events drop column credits_per_usd, drop column billing_multiplier,
  add column review_reason text check (review_reason in ('empty','interrupted','stopped','timeout','unknown')),
  add column request_key uuid;
create unique index usage_request_key_idx on public.usage_events (user_id, request_key) where request_key is not null;
grant select (review_reason) on public.usage_events to authenticated;

-- Única conversión de coste a créditos. El redondeo a 9 decimales absorbe el error de las divisiones.
create function public.credits_at(p_cost numeric, p_rate numeric) returns bigint
language sql immutable set search_path = '' as $$ select ceil(round(p_cost * p_rate, 9))::bigint $$;

-- ===== Catálogo: vigencia y disponibilidad =====
alter table public.settings drop constraint settings_price_max_age_hours_check;
update public.settings set price_max_age_hours = least(price_max_age_hours, 24);
alter table public.settings add constraint settings_price_max_age_hours_check check (price_max_age_hours between 1 and 24);
-- active = decisión del administrador. available = resultado de la última comprobación; se recupera solo.
alter table public.ai_models drop constraint model_price_checked,
  add column check_status text not null default 'pending'
    check (check_status in ('pending','ok','unavailable','no_price','price_above')),
  add column check_claimed_at timestamptz,
  add constraint model_price_checked check (is_demo or not available or (verified_at is not null and price_checked_at is not null
    and checked_input_usd is not null and checked_output_usd is not null
    and input_usd_per_1m >= checked_input_usd and output_usd_per_1m >= checked_output_usd)) not valid;
update public.ai_models set available = false where not is_demo and (verified_at is null or price_checked_at is null
  or checked_input_usd is null or checked_output_usd is null
  or input_usd_per_1m < checked_input_usd or output_usd_per_1m < checked_output_usd);
alter table public.ai_models validate constraint model_price_checked;
update public.ai_models set check_status = 'ok' where available;

-- Historial de comprobaciones e incidencias del proveedor.
create table public.model_checks (
  id bigint generated always as identity primary key,
  model_id uuid not null references public.ai_models(id),
  actor_id uuid,          -- null = comprobación automática
  status text not null,   -- 'failed' = el proveedor no respondió: no cambia precios ni vigencia
  input_usd numeric(12,6), output_usd numeric(12,6),
  routes text not null default '',
  created_at timestamptz not null default now()
);
create index model_checks_idx on public.model_checks (created_at desc);
create trigger model_checks_immutable before update or delete or truncate on public.model_checks
  for each statement execute function public.forbid_change();

drop function public.admin_check_model(uuid,uuid,jsonb);
-- p_check: {input, output, routes, available}; null = sin modelo o sin precios fiables; {"failed": true} = sin respuesta.
create function public.record_model_check(p_model uuid, p_check jsonb, p_actor uuid default null) returns text
language plpgsql security definer set search_path = '' as $$
declare
  m public.ai_models;
  v_in numeric := (p_check->>'input')::numeric;
  v_out numeric := (p_check->>'output')::numeric;
  v_status text;
begin
  if p_actor is not null then perform public.assert_admin(p_actor); end if;
  select * into m from public.ai_models where id = p_model and not is_demo for update;
  if not found then raise exception 'NOT_FOUND'; end if;
  if (p_check->>'failed')::boolean then
    v_status := 'failed';
  else
    if not coalesce(v_in > 0 and v_in < 'NaN' and v_out > 0 and v_out < 'NaN', false) then
      v_in := null; v_out := null; v_status := 'no_price';
    elsif v_in > m.input_usd_per_1m or v_out > m.output_usd_per_1m then v_status := 'price_above';
    elsif (p_check->>'available')::boolean is not true then v_status := 'unavailable';
    else v_status := 'ok'; end if;
    update public.ai_models set available = (v_status = 'ok' and verified_at is not null), check_status = v_status,
      checked_input_usd = v_in, checked_output_usd = v_out, routes = coalesce(p_check->>'routes', ''), price_checked_at = now()
      where id = p_model;
  end if;
  insert into public.model_checks (model_id, actor_id, status, input_usd, output_usd, routes)
  values (p_model, p_actor, v_status, v_in, v_out, coalesce(p_check->>'routes', ''));
  return v_status;
end $$;

-- Modelos activos que conviene volver a comprobar: a media vigencia, vencidos o caídos.
-- Reclamarlos evita que varias instancias consulten a la vez el mismo modelo (como máximo una vez por minuto).
create function public.claim_model_checks(p_model uuid default null) returns table (id uuid, provider_model text)
language sql security definer set search_path = '' as $$
  update public.ai_models m set check_claimed_at = now()
  where not m.is_demo and m.active and (p_model is null or m.id = p_model)
    and (m.check_claimed_at is null or m.check_claimed_at < now() - interval '1 minute')
    and (not m.available or m.price_checked_at is null
      or m.price_checked_at < now() - make_interval(mins => (select s.price_max_age_hours * 30 from public.settings s)))
  returning m.id, m.provider_model
$$;

create function public.model_usable(m public.ai_models) returns boolean
language sql stable security definer set search_path = '' as $$
  select m.active and m.available and (m.is_demo or (m.verified_at is not null and m.input_usd_per_1m > 0 and m.output_usd_per_1m > 0
    and m.price_checked_at > now() - make_interval(hours => (select s.price_max_age_hours from public.settings s))))
$$;
-- Un paquete solo se ofrece si existe un modelo real utilizable de su mismo nivel.
create function public.tier_available(p_tier text) returns boolean
language sql stable security definer set search_path = '' as $$
  select exists (select 1 from public.ai_models m where not m.is_demo and m.tier = p_tier and public.model_usable(m))
$$;

create or replace function public.admin_save_model(p_actor uuid, p jsonb, p_check jsonb default null) returns void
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
    if not coalesce((p_check->>'input')::numeric > 0 and (p_check->>'output')::numeric > 0
        and v_in >= (p_check->>'input')::numeric and v_out >= (p_check->>'output')::numeric, false)
      then raise exception 'PRICE_TOO_LOW'; end if;
  end if;
  insert into public.ai_models as m (id, label, provider_model, tier, input_usd_per_1m, output_usd_per_1m, max_output_tokens,
    description, capabilities, active, verified_at, verified_by)
  values (v_id, p->>'label', btrim(p->>'provider_model'), p->>'tier', v_in, v_out, (p->>'max_output_tokens')::int,
    coalesce(p->>'description', ''), coalesce(p->>'capabilities', ''), v_active,
    case when v_verified then now() end, case when v_verified then p_actor end)
  on conflict (id) do update set label = excluded.label, provider_model = excluded.provider_model, tier = excluded.tier,
    input_usd_per_1m = excluded.input_usd_per_1m, output_usd_per_1m = excluded.output_usd_per_1m,
    max_output_tokens = excluded.max_output_tokens, description = excluded.description, capabilities = excluded.capabilities,
    active = excluded.active, verified_at = excluded.verified_at, verified_by = excluded.verified_by,
    -- Cualquier cambio invalida la comprobación anterior; la nueva se registra a continuación.
    available = false, check_status = 'pending', check_claimed_at = null
    where not m.is_demo;
  if not found then raise exception 'NOT_FOUND'; end if;
  if p_check is not null then perform public.record_model_check(v_id, p_check, p_actor); end if;
  insert into public.admin_log (actor_id, action, data)
  values (p_actor, 'model', p || jsonb_build_object('id', v_id, 'check', p_check));
end $$;

-- ===== Concesiones: se conservan como registro =====
alter table public.request_leases add column created_at timestamptz not null default now(),
  add column released_at timestamptz, add column release_reason text check (release_reason in ('finished','expired'));
drop index public.request_leases_expiry_idx;
create index request_leases_open_idx on public.request_leases (expires_at) where released_at is null;
create or replace function public.release_lease() returns trigger language plpgsql security definer set search_path = '' as $$
begin
  if old.status = 'reserved' and new.status <> 'reserved' then
    update public.request_leases set released_at = now(), release_reason = 'finished' where usage_id = new.id and released_at is null;
  end if;
  return new;
end $$;

-- ===== Avisos persistentes para el cliente =====
create table public.notifications (
  id bigint generated always as identity primary key,
  user_id uuid not null references public.profiles(id) on delete cascade,
  usage_id uuid not null,
  kind text not null check (kind in ('review','returned','charged')),
  reason text,
  held_credits bigint not null,
  charged_credits bigint not null,
  created_at timestamptz not null default now(),
  read_at timestamptz,
  unique (usage_id, kind)
);
create index notifications_user_idx on public.notifications (user_id, id desc);
create function public.notify_usage() returns trigger language plpgsql security definer set search_path = '' as $$
begin
  if new.status = old.status or (new.status <> 'review' and old.status <> 'review') then return new; end if;
  insert into public.notifications (user_id, usage_id, kind, reason, held_credits, charged_credits)
  select new.user_id, new.id, case when new.status = 'review' then 'review' when new.status in ('refunded','waived') then 'returned' else 'charged' end,
    new.review_reason, new.reserved_credits, new.charged_credits
  where exists (select 1 from public.profiles where id = new.user_id);
  return new;
end $$;
create trigger usage_notify after update on public.usage_events for each row execute function public.notify_usage();
create function public.read_notifications(p_user uuid) returns void language sql security definer set search_path = '' as $$
  update public.notifications set read_at = now() where user_id = p_user and read_at is null
$$;

alter table public.economic_policies enable row level security;
alter table public.model_checks enable row level security;
alter table public.notifications enable row level security;
revoke all on public.economic_policies, public.model_checks, public.notifications from anon, authenticated, service_role;
grant select on public.economic_policies, public.model_checks, public.notifications to service_role;
grant select on public.notifications to authenticated;
create policy own_notifications on public.notifications for select to authenticated using (user_id = (select auth.uid()));

-- ===== Liquidación por lote =====
drop function public.close_allocations(uuid,bigint,text,uuid);
-- Reparte el coste entre los lotes reservados, cada uno con SUS condiciones, y devuelve el resto a su origen.
create function public.charge_allocations(p_usage uuid, p_cost numeric, p_reason text, p_actor uuid default null,
  out charged bigint, out unbilled bigint)
language plpgsql security definer set search_path = '' as $$
declare a record; v_left numeric := p_cost; v_take bigint; v_rate numeric;
begin
  charged := 0;
  for a in select * from public.usage_allocations where usage_id = p_usage order by seq loop
    v_rate := a.rate;
    v_take := least(a.reserved, public.credits_at(v_left, a.rate));
    v_left := greatest(0, v_left - v_take / a.rate);
    charged := charged + v_take;
    update public.usage_allocations set charged = v_take where usage_id = p_usage and lot_id = a.lot_id;
    perform public.move_credits(a.lot_id, a.reserved - v_take, p_reason, p_actor, p_usage);
  end loop;
  -- Exceso sobre la reserva, expresado con las condiciones del último lote. No se cobra.
  unbilled := coalesce(public.credits_at(v_left, v_rate), 0);
end $$;

create or replace function public.settle_usage(p_id uuid, p_reported numeric, p_prompt int, p_completion int, p_estimated boolean default false)
returns bigint
language plpgsql security definer set search_path = '' as $$
declare ev public.usage_events; v_calc numeric; v_cost numeric; c record;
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
  end if;
  select * into c from public.charge_allocations(p_id, v_cost, 'Reserva no consumida');
  update public.usage_events set status = 'settled', charged_credits = c.charged, unbilled_credits = c.unbilled,
    cost_usd = v_cost, reported_cost_usd = p_reported, calculated_cost_usd = v_calc,
    cost_source = case when ev.provider = 'demo' then null when p_reported > 0 then 'reported'
      when p_estimated then 'estimated' else 'calculated' end,
    prompt_tokens = p_prompt, completion_tokens = p_completion,
    note = nullif(concat_ws('; ',
      case when v_cost > ev.reserved_cost_usd then 'El coste real supera la reserva' end,
      case when p_reported = 0 and v_calc > 0 then 'El proveedor informó coste 0 con tokens facturables' end,
      case when p_reported > v_calc * 1.01 then 'El coste informado supera el calculado' end), '')
    where id = p_id;
  return c.charged;
end $$;

create or replace function public.release_usage(p_id uuid, p_reason text) returns void
language plpgsql security definer set search_path = '' as $$
begin
  perform pg_catalog.pg_advisory_xact_lock(727001);
  perform 1 from public.usage_events where id = p_id and status = 'reserved' for update;
  if not found then return; end if;
  perform public.charge_allocations(p_id, 0, 'Solicitud no procesada');
  update public.usage_events set status = 'refunded', note = left(p_reason, 500) where id = p_id;
end $$;

drop function public.mark_usage_review(uuid,text,numeric,int,int);
-- p_reason es interno; p_code es el motivo general que ve el cliente.
create function public.mark_usage_review(p_id uuid, p_reason text, p_cost numeric default null, p_prompt int default null,
  p_completion int default null, p_code text default 'unknown') returns void
language plpgsql security definer set search_path = '' as $$
begin
  if not (p_cost >= 0 and p_cost < 'NaN') or p_prompt < 0 or p_completion < 0 then raise exception 'INVALID_AMOUNT'; end if;
  perform pg_catalog.pg_advisory_xact_lock(727001);
  update public.usage_events ev set status = 'review', note = left(p_reason, 500), review_reason = p_code,
    reported_cost_usd = p_cost, calculated_cost_usd = public.tokens_cost(ev, p_prompt, p_completion),
    cost_usd = coalesce(nullif(p_cost, 0), public.tokens_cost(ev, p_prompt, p_completion), 0),
    prompt_tokens = p_prompt, completion_tokens = p_completion
  where id = p_id and status = 'reserved';
end $$;

create or replace function public.sweep_stale_usage() returns int
language sql security definer set search_path = '' as $$
  select pg_catalog.pg_advisory_xact_lock(727001);
  with moved as (
    update public.usage_events set status = 'review', note = 'Reserva sin liquidar tras 10 minutos', review_reason = 'unknown'
    where status = 'reserved' and created_at < now() - interval '10 minutes'
    returning 1
  )
  select count(*)::int from moved
$$;

create or replace function public.resolve_usage(p_actor uuid, p_id uuid, p_action text, p_note text, p_cost numeric default null) returns void
language plpgsql security definer set search_path = '' as $$
declare ev public.usage_events; v_cost numeric; c record;
begin
  perform public.assert_admin(p_actor);
  if p_action is null or p_action not in ('refund','charge','waive') then raise exception 'BAD_ACTION'; end if;
  if coalesce(btrim(p_note), '') = '' then raise exception 'NOTE_REQUIRED'; end if;
  if not (p_cost > 0 and p_cost <= 1000) then raise exception 'INVALID_AMOUNT'; end if;
  perform pg_catalog.pg_advisory_xact_lock(727001);
  select * into ev from public.usage_events where id = p_id and status = 'review' for update;
  if not found then raise exception 'NOT_PENDING'; end if;
  v_cost := case when p_action = 'refund' then 0 else coalesce(p_cost, nullif(ev.cost_usd, 0)) end;
  if p_action = 'charge' and v_cost is null then raise exception 'COST_REQUIRED'; end if;
  select * into c from public.charge_allocations(p_id, case when p_action = 'charge' then v_cost else 0 end, 'Resolución administrativa', p_actor);
  update public.usage_events set
    status = case p_action when 'refund' then 'refunded' when 'charge' then 'charged' else 'waived' end,
    charged_credits = c.charged, unbilled_credits = c.unbilled,
    cost_usd = coalesce(v_cost, ev.reserved_cost_usd), cost_source = 'admin',
    resolved_by = p_actor, note = left(btrim(p_note), 500)
    where id = p_id;
end $$;

-- ===== Reserva =====
drop function public.reserve_usage(uuid,uuid,boolean,text,int,int,numeric,int,text);
create function public.reserve_usage(
  p_user uuid, p_model uuid, p_demo boolean, p_provider text, p_input_tokens int, p_max_output int,
  p_monthly_limit numeric, p_per_minute int, p_client text default null, p_request uuid default null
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
  v_out int;
  v_cost numeric;
  v_left numeric;
  v_take bigint;
  v_lots uuid[] := '{}';
  v_takes bigint[] := '{}';
  v_rates numeric[] := '{}';
begin
  if p_user is null or p_model is null or p_demo is null or p_provider is null or p_input_tokens is null
     or p_max_output is null or p_monthly_limit is null or p_per_minute is null
     or p_input_tokens < 0 or p_max_output < 1 or p_per_minute < 0
     or not (p_monthly_limit >= 0 and p_monthly_limit < 'NaN') or p_demo <> (p_provider = 'demo')
    then raise exception 'INVALID_AMOUNT'; end if;

  perform pg_catalog.pg_advisory_xact_lock(727001);
  select * into prof from public.profiles where id = p_user for update;
  if not found or prof.is_blocked then raise exception 'BLOCKED'; end if;
  if p_request is not null and exists (select 1 from public.usage_events where user_id = p_user and request_key = p_request)
    then raise exception 'DUPLICATE_REQUEST'; end if;
  -- El modelo no cambia de precio ni de estado mientras se reserva.
  select * into m from public.ai_models where id = p_model and active and is_demo = p_demo for share;
  if not found then raise exception 'MODEL_UNAVAILABLE'; end if;
  select * into cfg from public.settings;

  v_out := least(m.max_output_tokens, p_max_output);
  if p_demo then
    -- Nunca usa créditos: solo respeta el nivel y la cuota diaria.
    if public.tier_rank(m.tier) > public.tier_rank(prof.tier) then raise exception 'TIER_FORBIDDEN'; end if;
    v_cost := 0;
  else
    if public.tier_rank(m.tier) > public.tier_rank(prof.tier) then raise exception 'TIER_FORBIDDEN'; end if;
    -- Gratuitos y de pago: sin precio comprobado y vigente no hay solicitud.
    if not coalesce(public.model_usable(m), false) then raise exception 'MODEL_PAUSED'; end if;
    v_cost := greatest(round((p_input_tokens * m.input_usd_per_1m + v_out * m.output_usd_per_1m) / 1000000, 8), 0.00000001);
    -- Lotes cuyo nivel autoriza el modelo: primero el nivel más bajo y, dentro de él, el más antiguo (FIFO).
    -- Cada lote cubre su parte del coste con las condiciones de su compra.
    v_left := v_cost;
    for lot in select l.id, l.remaining, l.credits_per_usd * l.billing_multiplier as rate from public.credit_lots l
      where l.user_id = p_user and l.remaining > 0 and l.billing_multiplier is not null
        and public.tier_rank(l.tier) >= public.tier_rank(m.tier)
      order by public.tier_rank(l.tier), l.created_at, l.id for update
    loop
      v_take := least(lot.remaining, public.credits_at(v_left, lot.rate));
      exit when v_take = 0;
      v_lots := v_lots || lot.id; v_takes := v_takes || v_take; v_rates := v_rates || lot.rate;
      v_credits := v_credits + v_take;
      v_left := greatest(0, v_left - v_take / lot.rate);
    end loop;
    if v_credits > 0 and round(v_left, 12) = 0 then
      v_plan := 'paid';
    elsif m.tier <> 'free' then
      raise exception 'NO_CREDITS';
    else
      v_credits := 0;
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
  update public.request_leases set released_at = now(), release_reason = 'expired' where released_at is null and expires_at <= now();
  if (select count(*) from public.request_leases where released_at is null and user_id = p_user and plan = v_plan)
      >= (case when v_plan = 'free' then 1 else 2 end) then raise exception 'CONCURRENCY'; end if;
  if (select count(*) from public.request_leases where released_at is null) >= cfg.global_concurrency then raise exception 'CAPACITY'; end if;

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
    input_usd_per_1m, output_usd_per_1m, client_hash, request_key)
  values (p_user, m.provider_model, p_provider, v_plan, v_credits, v_cost, m.input_usd_per_1m, m.output_usd_per_1m, p_client, p_request)
  returning id into v_id;
  insert into public.request_leases (usage_id, user_id, plan) values (v_id, p_user, v_plan);
  if v_plan = 'paid' then
    for i in 1..cardinality(v_lots) loop
      insert into public.usage_allocations (usage_id, lot_id, reserved, rate, seq) values (v_id, v_lots[i], v_takes[i], v_rates[i], i);
      perform public.move_credits(v_lots[i], -v_takes[i], 'Reserva de solicitud', null, v_id);
    end loop;
  end if;
  return query select v_id, m.provider_model, v_plan, v_credits, v_out;
end $$;

-- ===== Administración =====
create or replace function public.admin_update_user(
  p_actor uuid, p_user uuid, p_delta bigint, p_tier text, p_blocked boolean, p_daily int
) returns void
language plpgsql security definer set search_path = '' as $$
declare old public.profiles; cfg public.settings; lot record; v_lot uuid; v_left bigint := -coalesce(p_delta, 0);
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
    select * into cfg from public.settings;
    if cfg.policy_version is null then raise exception 'ECONOMICS_REQUIRED'; end if;
    insert into public.credit_lots (user_id, tier, granted, source, policy_version, credits_per_usd, billing_multiplier, usd_to_pen)
    values (p_user, p_tier, p_delta, 'admin', cfg.policy_version, cfg.credits_per_usd, cfg.billing_multiplier, cfg.usd_to_pen)
    returning id into v_lot;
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

drop function public.package_report();
-- ok = cumple el margen con la política vigente. has_models = hay modelo utilizable de su nivel. Se ofrece si ambos.
create function public.package_report() returns table (id uuid, cost_usd numeric, revenue_usd numeric, margin_percent numeric,
  ok boolean, has_models boolean, sellable boolean, sold bigint, sold_pen numeric)
language sql stable security definer set search_path = '' as $$
  select e.id, round(e.cost, 6), round(e.revenue, 6), round(100 * (1 - e.cost / e.revenue), 2), e.ok, e.has_models,
    e.active and e.ok and e.has_models, e.sold, e.sold_pen
  from (select p.id, p.active, public.tier_available(p.tier) as has_models,
          p.credits / (s.credits_per_usd * s.billing_multiplier) as cost, p.price_pen / s.usd_to_pen as revenue,
          coalesce(100 * (1 - (p.credits / (s.credits_per_usd * s.billing_multiplier)) / (p.price_pen / s.usd_to_pen))
            >= s.minimum_gross_margin_percent, false) as ok,
          (select count(*) from public.payment_requests r where r.package_id = p.id and r.status = 'approved') as sold,
          (select coalesce(sum(r.amount_pen), 0) from public.payment_requests r where r.package_id = p.id and r.status = 'approved') as sold_pen
        from public.packages p cross join public.settings s) e
$$;

create or replace function public.admin_save_package(p_actor uuid, p jsonb) returns void
language plpgsql security definer set search_path = '' as $$
declare
  r record;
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
    if (select policy_version from public.settings) is null then raise exception 'ECONOMICS_REQUIRED'; end if;
    select * into r from public.package_report() q where q.id = v_id;
    if not r.ok then raise exception 'LOW_MARGIN'; end if;
    if not r.has_models then raise exception 'NO_MODELS'; end if;
  end if;
  insert into public.admin_log (actor_id, action, data) values (p_actor, 'package', p || jsonb_build_object('id', v_id));
end $$;

create or replace function public.admin_save_settings(p_actor uuid, p jsonb) returns void
language plpgsql security definer set search_path = '' as $$
declare v_off uuid[]; old public.settings; cfg public.settings; v_version int;
begin
  perform public.assert_admin(p_actor);
  perform pg_catalog.pg_advisory_xact_lock(727001);
  select * into old from public.settings;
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
    where id returning * into cfg;
  -- Un cambio económico crea una versión nueva: afecta a compras futuras, nunca a lotes existentes.
  if (cfg.credits_per_usd, cfg.billing_multiplier, cfg.usd_to_pen, cfg.minimum_gross_margin_percent)
     is distinct from (old.credits_per_usd, old.billing_multiplier, old.usd_to_pen, old.minimum_gross_margin_percent) then
    if cfg.billing_multiplier is not null and cfg.usd_to_pen is not null and cfg.minimum_gross_margin_percent is not null then
      insert into public.economic_policies (credits_per_usd, billing_multiplier, usd_to_pen, minimum_gross_margin_percent, created_by)
      values (cfg.credits_per_usd, cfg.billing_multiplier, cfg.usd_to_pen, cfg.minimum_gross_margin_percent, p_actor) returning version into v_version;
      update public.credit_lots set policy_version = v_version, credits_per_usd = cfg.credits_per_usd,
        billing_multiplier = cfg.billing_multiplier, usd_to_pen = cfg.usd_to_pen where billing_multiplier is null;
    end if;
    update public.settings set policy_version = v_version where id;
  end if;
  with off as (
    update public.packages k set active = false from public.package_report() r
    where r.id = k.id and k.active and not r.ok returning k.id
  ) select coalesce(array_agg(id), '{}') into v_off from off;
  insert into public.admin_log (actor_id, action, data)
  values (p_actor, 'settings', p || jsonb_build_object('policy_version', coalesce(v_version, old.policy_version), 'packages_deactivated', to_jsonb(v_off)));
end $$;

drop function public.model_estimates();
-- Mensaje orientativo (1000 tokens de entrada y salida máxima) con las condiciones del lote que se gastaría primero.
create function public.model_estimates(p_user uuid default null) returns table (id uuid, cost_usd numeric, credits bigint)
language sql stable security definer set search_path = '' as $$
  select e.id, round(e.cost, 6), public.credits_at(e.cost, coalesce((
      select l.credits_per_usd * l.billing_multiplier from public.credit_lots l
      where l.user_id = p_user and l.remaining > 0 and public.tier_rank(l.tier) >= public.tier_rank(e.tier)
      order by public.tier_rank(l.tier), l.created_at, l.id limit 1), s.credits_per_usd * s.billing_multiplier))
  from (select m.id, m.tier, (1000 * m.input_usd_per_1m + m.max_output_tokens * m.output_usd_per_1m) / 1000000 as cost from public.ai_models m) e
  cross join public.settings s
$$;
drop function public.credits_for(numeric,numeric,numeric);

-- Informe del mes (UTC). El margen compara el ingreso de los créditos ya consumidos con el coste comercial de IA.
create function public.finance_report() returns table (sales bigint, sales_pen numeric, sales_usd numeric, credits_sold numeric,
  credits_consumed numeric, consumed_usd numeric, paid_cost_usd numeric, free_cost_usd numeric, margin_usd numeric, margin_percent numeric,
  credits_pending numeric, pending_cost_usd numeric, credits_held numeric)
language sql stable security definer set search_path = '' as $$
  with since as (select date_trunc('month', now() at time zone 'utc') at time zone 'utc' as t),
  sold as (select count(*) n, coalesce(sum(l.price_pen), 0) pen, coalesce(sum(l.price_pen / l.usd_to_pen), 0) usd, coalesce(sum(l.granted), 0) credits
    from public.credit_lots l, since where l.source = 'purchase' and l.created_at >= since.t),
  used as (select coalesce(sum(a.charged), 0) credits,
      coalesce(sum(a.charged * l.price_pen / l.usd_to_pen / l.granted) filter (where l.source = 'purchase'), 0) usd
    from public.usage_allocations a join public.usage_events u on u.id = a.usage_id join public.credit_lots l on l.id = a.lot_id, since
    where u.created_at >= since.t),
  spent as (select coalesce(sum(u.cost_usd) filter (where u.plan = 'paid'), 0) paid, coalesce(sum(u.cost_usd) filter (where u.plan = 'free'), 0) free
    from public.usage_events u, since where u.created_at >= since.t),
  pending as (select coalesce(sum(l.remaining), 0) credits, coalesce(sum(l.remaining / (l.credits_per_usd * l.billing_multiplier)), 0) usd
    from public.credit_lots l join public.profiles p on p.id = l.user_id),
  held as (select coalesce(sum(reserved_credits), 0) credits from public.usage_events where status in ('reserved','review'))
  select sold.n, sold.pen, round(sold.usd, 4), sold.credits, used.credits, round(used.usd, 6), spent.paid, spent.free,
    round(used.usd - spent.paid, 6), round(100 * (used.usd - spent.paid) / nullif(used.usd, 0), 2),
    pending.credits, round(pending.usd, 4), held.credits
  from sold, used, spent, pending, held
$$;

-- ===== Recargas: una operación Yape se registra una sola vez, para siempre =====
-- Solo cuentan las cifras, sin ceros iniciales: "OP-00123" y "123" son la misma operación.
create function public.yape_key(p text) returns text language sql immutable set search_path = '' as
$$ select ltrim(regexp_replace(coalesce(p, ''), '[^0-9]', '', 'g'), '0') $$;
alter table public.payment_requests add column operation_key text, add column updated_by uuid;
-- Registros anteriores: si un número rechazado se reutilizó, conserva la clave la solicitud vigente o la más reciente.
alter table public.payment_requests disable trigger user;
update public.payment_requests r set operation_key = public.yape_key(r.yape_operation)
  where r.id = (select o.id from public.payment_requests o where public.yape_key(o.yape_operation) = public.yape_key(r.yape_operation)
    order by (o.status = 'approved') desc, (o.status = 'pending') desc, o.created_at desc, o.id limit 1);
alter table public.payment_requests enable trigger user;
drop index public.payment_operation_idx;
create unique index payment_operation_idx on public.payment_requests (operation_key);
alter table public.payment_requests add constraint payment_operation_key check (operation_key is not null or status = 'rejected');

create or replace function public.guard_payment() returns trigger language plpgsql set search_path = '' as $$
begin
  if tg_op = 'DELETE' or old.status = 'approved'
     -- Una rechazada solo cambia mediante la corrección administrativa.
     or (old.status = 'rejected' and (coalesce(current_setting('nexus.correction', true), '') <> old.id::text or new.status = 'approved'))
     or (to_jsonb(new) - array['status','reason','resolved_by','resolved_at','yape_operation','operation_key','updated_by'])
        <> (to_jsonb(old) - array['status','reason','resolved_by','resolved_at','yape_operation','operation_key','updated_by'])
    then raise exception 'IMMUTABLE'; end if;
  return new;
end $$;
create or replace function public.audit_payment() returns trigger language plpgsql security definer set search_path = '' as $$
begin
  insert into public.payment_audit (request_id, user_id, actor_id, status, amount_pen, credits, tier, yape_operation, reason)
  values (new.id, new.user_id, coalesce(new.updated_by, new.user_id), new.status, new.amount_pen, new.credits, new.tier, new.yape_operation, new.reason);
  return new;
end $$;

create or replace function public.create_payment_request(p_user uuid, p_demo boolean, p jsonb) returns uuid
language plpgsql security definer set search_path = '' as $$
declare
  pkg public.packages;
  v_operation text := upper(regexp_replace(coalesce(p->>'yape_operation', ''), '[\s-]', '', 'g'));
  v_key text := public.yape_key(p->>'yape_operation');
  v_id uuid;
begin
  if p_demo is distinct from false then raise exception 'DEMO_MODE'; end if;
  perform pg_catalog.pg_advisory_xact_lock(727001);
  if not exists (select 1 from public.profiles where id = p_user and not is_blocked) then raise exception 'BLOCKED'; end if;
  if v_operation !~ '^[0-9A-Z]{4,40}$' or char_length(v_key) < 3 then raise exception 'BAD_OPERATION'; end if;
  select * into pkg from public.packages where id = (p->>'package_id')::uuid and active;
  if not found then raise exception 'PACKAGE_UNAVAILABLE'; end if;
  if not public.tier_available(pkg.tier) then raise exception 'NO_MODELS'; end if;
  if (select policy_version from public.settings) is null then raise exception 'PACKAGE_UNAVAILABLE'; end if;
  -- El cliente confirma el importe que vio; si el precio cambió, debe volver a revisarlo.
  if (p->>'amount_pen')::numeric is distinct from pkg.price_pen then raise exception 'AMOUNT_MISMATCH'; end if;
  if exists (select 1 from public.payment_requests where operation_key = v_key) then raise exception 'DUPLICATE_PAYMENT'; end if;
  if (select count(*) from public.payment_requests where user_id = p_user and status = 'pending') >= 3
     or (select count(*) from public.payment_requests where user_id = p_user and created_at > now() - interval '24 hours') >= 10
    then raise exception 'TOO_MANY_REQUESTS'; end if;
  insert into public.payment_requests (user_id, package_id, package_name, tier, credits, amount_pen, yape_operation, operation_key, economics)
  select p_user, pkg.id, pkg.name, pkg.tier, pkg.credits, pkg.price_pen, v_operation, v_key,
    jsonb_build_object('policy_version', s.policy_version, 'credits_per_usd', s.credits_per_usd,
      'billing_multiplier', s.billing_multiplier, 'usd_to_pen', s.usd_to_pen)
  from public.settings s returning id into v_id;
  return v_id;
end $$;

-- Lote (con las condiciones vigentes al solicitar), saldo, nivel, libro, estado y auditoría en una sola transacción.
-- No exige modelos disponibles: una avería posterior al pago no invalida la compra.
create or replace function public.resolve_payment_request(p_actor uuid, p_demo boolean, p jsonb) returns void
language plpgsql security definer set search_path = '' as $$
declare
  req public.payment_requests;
  v_eco jsonb;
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
    if req.operation_key is distinct from public.yape_key(req.yape_operation) then raise exception 'BAD_OPERATION'; end if;
    if (p->>'amount_pen')::numeric is distinct from req.amount_pen then raise exception 'AMOUNT_MISMATCH'; end if;
    if not exists (select 1 from public.profiles where id = req.user_id) then raise exception 'NOT_FOUND'; end if;
    v_eco := case when req.economics->>'billing_multiplier' is not null then req.economics
      else (select to_jsonb(s) from public.settings s) end;
    if v_eco->>'billing_multiplier' is null or v_eco->>'usd_to_pen' is null then raise exception 'ECONOMICS_REQUIRED'; end if;
    insert into public.credit_lots (user_id, tier, granted, source, payment_id, package_id, price_pen, yape_operation,
      policy_version, credits_per_usd, billing_multiplier, usd_to_pen)
    values (req.user_id, req.tier, req.credits, 'purchase', req.id, req.package_id, req.amount_pen, req.yape_operation,
      (v_eco->>'policy_version')::int, (v_eco->>'credits_per_usd')::numeric, (v_eco->>'billing_multiplier')::numeric, (v_eco->>'usd_to_pen')::numeric)
    returning id into v_lot;
    perform public.move_credits(v_lot, req.credits, 'Recarga Yape aprobada', p_actor, null, req.id);
  end if;
  update public.payment_requests set status = case when v_approve then 'approved' else 'rejected' end,
    reason = v_reason, resolved_by = p_actor, resolved_at = now(), updated_by = p_actor where id = req.id;
end $$;

-- Error de escritura o rechazo equivocado: corrige el número o reabre la MISMA solicitud. Nunca toca una aprobada.
create function public.correct_payment_request(p_actor uuid, p jsonb) returns void
language plpgsql security definer set search_path = '' as $$
declare
  req public.payment_requests;
  v_reason text := nullif(left(btrim(coalesce(p->>'reason', '')), 500), '');
  v_operation text := upper(regexp_replace(coalesce(p->>'yape_operation', ''), '[\s-]', '', 'g'));
  v_key text;
  v_reopen boolean := coalesce((p->>'reopen')::boolean, false);
begin
  perform public.assert_admin(p_actor);
  if v_reason is null then raise exception 'REASON_REQUIRED'; end if;
  perform pg_catalog.pg_advisory_xact_lock(727001);
  select * into req from public.payment_requests where id = (p->>'id')::uuid and status in ('pending','rejected') for update;
  if not found then raise exception 'NOT_PENDING'; end if;
  if v_operation = '' then v_operation := req.yape_operation; end if;
  v_key := public.yape_key(v_operation);
  if v_operation !~ '^[0-9A-Z-]{4,40}$' or char_length(v_key) < 3 then raise exception 'BAD_OPERATION'; end if;
  if exists (select 1 from public.payment_requests where operation_key = v_key and id <> req.id) then raise exception 'DUPLICATE_PAYMENT'; end if;
  v_reopen := v_reopen or req.status = 'pending';
  perform pg_catalog.set_config('nexus.correction', req.id::text, true);  -- habilita guard_payment solo aquí
  update public.payment_requests set yape_operation = v_operation, operation_key = v_key, reason = v_reason, updated_by = p_actor,
    status = case when v_reopen then 'pending' else 'rejected' end,
    resolved_by = case when not v_reopen then resolved_by end, resolved_at = case when not v_reopen then resolved_at end
    where id = req.id;
  perform pg_catalog.set_config('nexus.correction', '', true);
end $$;

revoke all on function public.guard_lot(), public.credits_at(numeric,numeric), public.record_model_check(uuid,jsonb,uuid),
  public.claim_model_checks(uuid), public.model_usable(public.ai_models), public.tier_available(text), public.notify_usage(),
  public.read_notifications(uuid), public.charge_allocations(uuid,numeric,text,uuid), public.mark_usage_review(uuid,text,numeric,int,int,text),
  public.reserve_usage(uuid,uuid,boolean,text,int,int,numeric,int,text,uuid), public.package_report(), public.model_estimates(uuid),
  public.finance_report(), public.yape_key(text), public.correct_payment_request(uuid,jsonb)
  from public, anon, authenticated, service_role;
grant execute on function public.record_model_check(uuid,jsonb,uuid), public.claim_model_checks(uuid), public.read_notifications(uuid),
  public.mark_usage_review(uuid,text,numeric,int,int,text), public.reserve_usage(uuid,uuid,boolean,text,int,int,numeric,int,text,uuid),
  public.package_report(), public.model_estimates(uuid), public.finance_report(), public.correct_payment_request(uuid,jsonb) to service_role;
