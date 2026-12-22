-- Freemium: niveles, catálogo, paquetes, solicitudes de recarga por Yape y presupuestos separados.
-- profiles.credits son créditos comerciales. El nivel gratuito se mide en mensajes, no en créditos.
create function public.tier_rank(p text) returns int language sql immutable set search_path = '' as
$$ select array_position(array['free','trial','standard','advanced','premium'], p) $$;

alter table public.profiles add column tier text not null default 'free'
  check (tier in ('free','trial','standard','advanced','premium'));
alter table public.usage_events add column plan text not null default 'paid' check (plan in ('free','paid'));
alter table public.usage_events add constraint usage_plan_credits
  check (case when plan = 'free' then reserved_credits = 0 else reserved_credits > 0 end);
-- Una respuesta simulada nunca puede tocar créditos comerciales.
alter table public.usage_events add constraint usage_demo_free
  check (provider <> 'demo' or (plan = 'free' and reserved_credits = 0));

create table public.settings (
  id boolean primary key default true check (id),
  free_daily_messages int not null default 5 check (free_daily_messages between 0 and 1000),
  free_max_output_tokens int not null default 600 check (free_max_output_tokens between 64 and 4096),
  -- Se aparta del tope mensual total: lo gratuito y lo comercial no se consumen entre sí.
  free_monthly_budget_usd numeric(10,4) not null default 2 check (free_monthly_budget_usd >= 0 and free_monthly_budget_usd < 'NaN'),
  -- Precio máximo (USD por millón) para que un modelo pueda ser gratuito.
  free_max_input_price numeric(12,6) not null default 1 check (free_max_input_price >= 0 and free_max_input_price < 'NaN'),
  free_max_output_price numeric(12,6) not null default 2 check (free_max_output_price >= 0 and free_max_output_price < 'NaN'),
  yape_number text not null default '' check (yape_number ~ '^[0-9 +]{0,20}$'),
  yape_holder text not null default '' check (char_length(yape_holder) <= 80)
);
insert into public.settings default values;

create table public.ai_models (
  id uuid primary key default gen_random_uuid(),
  label text not null check (char_length(label) between 1 and 80),
  provider_model text not null check (char_length(provider_model) between 1 and 200),
  tier text not null check (tier in ('free','trial','standard','advanced','premium')),
  input_usd_per_1m numeric(12,6) not null check (input_usd_per_1m >= 0 and input_usd_per_1m < 'NaN'),
  output_usd_per_1m numeric(12,6) not null check (output_usd_per_1m >= 0 and output_usd_per_1m < 'NaN'),
  credit_cost int not null check (credit_cost between 1 and 100000),
  max_output_tokens int not null check (max_output_tokens between 64 and 4096),
  description text not null default '' check (char_length(description) <= 500),
  capabilities text not null default '' check (char_length(capabilities) <= 200),
  active boolean not null default false,
  -- Identificador, precios y condiciones de uso comprobados por un administrador.
  verified_at timestamptz,
  verified_by uuid,
  is_demo boolean not null default false,
  unique (provider_model, is_demo),
  check (not active or verified_at is not null),
  check (is_demo or (input_usd_per_1m > 0 and output_usd_per_1m > 0))
);
-- Solo modelos simulados. Los reales se cargan desde el panel tras verificarlos.
insert into public.ai_models (label, provider_model, tier, input_usd_per_1m, output_usd_per_1m, credit_cost, max_output_tokens, description, active, verified_at, is_demo) values
  ('Demo · Gratuito', 'demo-free', 'free', 0, 0, 1, 600, 'Respuestas simuladas', true, now(), true),
  ('Demo · Pro', 'demo-pro', 'standard', 0, 0, 2, 1024, 'Respuestas simuladas', true, now(), true);

create table public.packages (
  id uuid primary key default gen_random_uuid(),
  name text not null unique check (char_length(name) between 1 and 80),
  tier text not null check (tier in ('trial','standard','advanced','premium')),
  credits int not null check (credits between 1 and 1000000),
  price_pen numeric(10,2) not null check (price_pen > 0 and price_pen < 'NaN'),
  active boolean not null default true
);

-- Solicitudes de recarga. Paquete, importe, créditos y nivel quedan fijados al crearlas.
create table public.payment_requests (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null,
  package_id uuid not null references public.packages(id),
  package_name text not null,
  tier text not null check (tier in ('trial','standard','advanced','premium')),
  credits int not null check (credits > 0),
  amount_pen numeric(10,2) not null check (amount_pen > 0),
  yape_operation text not null check (yape_operation ~ '^[0-9A-Z-]{4,40}$'),
  status text not null default 'pending' check (status in ('pending','approved','rejected')),
  reason text check (char_length(reason) <= 500),
  resolved_by uuid,
  resolved_at timestamptz,
  created_at timestamptz not null default now()
);
-- Una operación Yape solo puede estar pendiente o aprobada una vez.
create unique index payment_operation_idx on public.payment_requests (yape_operation) where status in ('pending','approved');
create index payment_user_idx on public.payment_requests (user_id, created_at desc);

create table public.payment_audit (
  id bigint generated always as identity primary key,
  request_id uuid not null,
  user_id uuid not null,
  actor_id uuid not null,
  status text not null,
  amount_pen numeric(10,2) not null,
  credits int not null,
  tier text not null,
  yape_operation text not null,
  reason text,
  created_at timestamptz not null default now()
);

create table public.admin_log (
  id bigint generated always as identity primary key,
  actor_id uuid not null,
  action text not null,
  data jsonb not null,
  created_at timestamptz not null default now()
);

alter table public.settings enable row level security;
alter table public.ai_models enable row level security;
alter table public.packages enable row level security;
alter table public.payment_requests enable row level security;
alter table public.payment_audit enable row level security;
alter table public.admin_log enable row level security;
revoke all on public.settings, public.ai_models, public.packages, public.payment_requests, public.payment_audit, public.admin_log from anon, authenticated, service_role;
grant select on public.settings, public.ai_models, public.packages, public.payment_requests, public.payment_audit, public.admin_log to service_role;
grant select on public.payment_requests to authenticated;
create policy own_payment_requests on public.payment_requests for select to authenticated using (user_id = (select auth.uid()));

create function public.forbid_change() returns trigger language plpgsql set search_path = '' as
$$ begin raise exception 'IMMUTABLE'; end $$;
create trigger payment_audit_immutable before update or delete or truncate on public.payment_audit
  for each statement execute function public.forbid_change();
create trigger admin_log_immutable before update or delete or truncate on public.admin_log
  for each statement execute function public.forbid_change();
-- Una solicitud resuelta no se reabre, edita ni borra.
create function public.guard_payment() returns trigger language plpgsql set search_path = '' as $$
begin
  if tg_op = 'DELETE' or old.status <> 'pending' then raise exception 'IMMUTABLE'; end if;
  return new;
end $$;
create trigger payment_guard before update or delete on public.payment_requests
  for each row execute function public.guard_payment();
create function public.audit_payment() returns trigger language plpgsql security definer set search_path = '' as $$
begin
  insert into public.payment_audit (request_id, user_id, actor_id, status, amount_pen, credits, tier, yape_operation, reason)
  values (new.id, new.user_id, coalesce(new.resolved_by, new.user_id), new.status, new.amount_pen, new.credits, new.tier, new.yape_operation, new.reason);
  return new;
end $$;
create trigger payment_audit_trigger after insert or update on public.payment_requests
  for each row execute function public.audit_payment();

-- Gasto del mes (UTC). Este tope no sustituye al límite configurado en la cuenta del proveedor.
create function public.month_spend(p_plan text default null) returns numeric
language sql stable security definer set search_path = '' as $$
  select coalesce(sum(case when status in ('reserved','review') then greatest(reserved_cost_usd, cost_usd) else cost_usd end), 0)
  from public.usage_events
  where created_at >= (date_trunc('month', now() at time zone 'utc') at time zone 'utc')
    and (p_plan is null or plan = p_plan)
$$;

-- Alias de un mismo buzón (+etiqueta, puntos en Gmail) comparten cuota gratuita.
create function public.canonical_email(p text) returns text language sql immutable set search_path = '' as $$
  select case when split_part(lower(p), '@', 2) in ('gmail.com', 'googlemail.com')
    then replace(split_part(split_part(lower(p), '@', 1), '+', 1), '.', '') || '@gmail.com'
    else split_part(split_part(lower(p), '@', 1), '+', 1) || '@' || split_part(lower(p), '@', 2) end
$$;

-- Mensajes gratuitos desde la medianoche de Lima. No cuentan los que seguro no se cobraron.
create function public.free_used(p_user uuid) returns int
language sql stable security definer set search_path = '' as $$
  select count(*)::int from public.usage_events
  where user_id in (select o.id from public.profiles o join public.profiles me on me.id = p_user
      where public.canonical_email(o.email) = public.canonical_email(me.email))
    and plan = 'free'
    and created_at >= (date_trunc('day', now() at time zone 'America/Lima') at time zone 'America/Lima')
    and not (status = 'refunded' or (provider <> 'demo' and status = 'settled' and cost_usd = 0))
$$;

-- Autoriza y reserva en una sola transacción. Nivel, precio y créditos salen de la base de datos.
create function public.reserve_usage(
  p_user uuid, p_model uuid, p_demo boolean, p_provider text, p_input_tokens int, p_max_output int,
  p_monthly_limit numeric, p_per_minute int
) returns table (r_usage_id uuid, r_model text, r_plan text, r_credits bigint, r_max_output int,
  r_cost numeric, r_input_price numeric, r_output_price numeric)
language plpgsql security definer set search_path = '' as $$
declare
  prof public.profiles;
  m public.ai_models;
  cfg public.settings;
  v_plan text;
  v_credits bigint;
  v_out int;
  v_cost numeric;
begin
  if p_user is null or p_model is null or p_demo is null or p_provider is null or p_input_tokens is null
     or p_max_output is null or p_monthly_limit is null or p_per_minute is null
     or p_input_tokens < 0 or p_max_output < 1 or p_per_minute < 0
     or not (p_monthly_limit >= 0 and p_monthly_limit < 'NaN') or p_demo <> (p_provider = 'demo')
    then raise exception 'INVALID_AMOUNT'; end if;

  perform pg_catalog.pg_advisory_xact_lock(727001);
  select * into prof from public.profiles where id = p_user for update;
  if not found or prof.is_blocked then raise exception 'BLOCKED'; end if;
  select * into m from public.ai_models where id = p_model and active and is_demo = p_demo;
  if not found then raise exception 'MODEL_UNAVAILABLE'; end if;
  select * into cfg from public.settings;

  -- En demo nunca se usan créditos: solo se respeta el nivel y la cuota diaria.
  if p_demo then
    if public.tier_rank(m.tier) > public.tier_rank(case when prof.credits > 0 then prof.tier else 'free' end)
      then raise exception 'TIER_FORBIDDEN'; end if;
    v_plan := 'free';
    v_credits := 0;
  -- Comercial si el nivel alcanza y hay saldo; si no, gratuito solo para modelos gratuitos.
  elsif prof.tier <> 'free' and prof.credits >= m.credit_cost and public.tier_rank(m.tier) <= public.tier_rank(prof.tier) then
    v_plan := 'paid';
    v_credits := m.credit_cost;
  elsif m.tier = 'free' then
    v_plan := 'free';
    v_credits := 0;
  elsif prof.tier <> 'free' and public.tier_rank(m.tier) <= public.tier_rank(prof.tier) then
    raise exception 'NO_CREDITS';
  else
    raise exception 'TIER_FORBIDDEN';
  end if;

  v_out := least(m.max_output_tokens, p_max_output, case when v_plan = 'free' then cfg.free_max_output_tokens end);
  v_cost := case when p_demo then 0
    else greatest(round((p_input_tokens * m.input_usd_per_1m + v_out * m.output_usd_per_1m) / 1000000, 8), 0.00000001) end;

  if (select count(*) from public.usage_events where user_id = p_user
      and created_at > now() - interval '1 minute') >= p_per_minute then raise exception 'RATE_LIMIT'; end if;
  if (select count(*) from public.usage_events where user_id = p_user and status = 'reserved' and plan = v_plan
      and created_at > now() - interval '3 minutes') >= (case when v_plan = 'free' then 1 else 2 end)
    then raise exception 'CONCURRENCY'; end if;

  if v_plan = 'free' then
    if not exists (select 1 from auth.users u where u.id = p_user and u.email_confirmed_at is not null)
      then raise exception 'EMAIL_UNVERIFIED'; end if;
    if not p_demo and (m.input_usd_per_1m > cfg.free_max_input_price or m.output_usd_per_1m > cfg.free_max_output_price)
      then raise exception 'MODEL_UNAVAILABLE'; end if;
    if public.free_used(p_user) >= cfg.free_daily_messages then raise exception 'FREE_LIMIT'; end if;
    if v_cost > 0 and public.month_spend('free') + v_cost > least(cfg.free_monthly_budget_usd, p_monthly_limit)
      then raise exception 'FREE_BUDGET'; end if;
  else
    if (select count(*) from public.usage_events where user_id = p_user and plan = 'paid'
        and created_at > now() - interval '24 hours') >= prof.daily_request_limit then raise exception 'DAILY_LIMIT'; end if;
    if v_cost > 0 and public.month_spend('paid') + v_cost > greatest(0, p_monthly_limit - cfg.free_monthly_budget_usd)
      then raise exception 'BUDGET'; end if;
    update public.profiles set credits = credits - v_credits where id = p_user;
  end if;

  return query
    insert into public.usage_events (user_id, model, provider, plan, reserved_credits, reserved_cost_usd)
    values (p_user, m.provider_model, p_provider, v_plan, v_credits, v_cost)
    returning id, m.provider_model, v_plan, v_credits, v_out, v_cost, m.input_usd_per_1m, m.output_usd_per_1m;
end $$;

create function public.assert_admin(p_actor uuid) returns void
language plpgsql security definer set search_path = '' as $$
begin
  if not exists (select 1 from public.profiles where id = p_actor and role = 'admin' and not is_blocked)
    then raise exception 'FORBIDDEN'; end if;
end $$;

-- p_actor lo pone siempre el backend desde la sesión verificada.
create function public.admin_save_settings(p_actor uuid, p jsonb) returns void
language plpgsql security definer set search_path = '' as $$
begin
  perform public.assert_admin(p_actor);
  perform pg_catalog.pg_advisory_xact_lock(727001);
  update public.settings set
    free_daily_messages = (p->>'free_daily_messages')::int,
    free_max_output_tokens = (p->>'free_max_output_tokens')::int,
    free_monthly_budget_usd = (p->>'free_monthly_budget_usd')::numeric,
    free_max_input_price = (p->>'free_max_input_price')::numeric,
    free_max_output_price = (p->>'free_max_output_price')::numeric,
    yape_number = btrim(coalesce(p->>'yape_number', yape_number)),
    yape_holder = btrim(coalesce(p->>'yape_holder', yape_holder))
    where id;
  insert into public.admin_log (actor_id, action, data) values (p_actor, 'settings', p);
end $$;

create function public.admin_save_model(p_actor uuid, p jsonb) returns void
language plpgsql security definer set search_path = '' as $$
declare
  cfg public.settings;
  v_id uuid := coalesce(nullif(p->>'id', '')::uuid, gen_random_uuid());
  v_active boolean := coalesce((p->>'active')::boolean, false);
  v_verified boolean := coalesce((p->>'verified')::boolean, false);
begin
  perform public.assert_admin(p_actor);
  if v_active and not v_verified then raise exception 'NOT_VERIFIED'; end if;
  select * into cfg from public.settings;
  if v_active and p->>'tier' = 'free' and ((p->>'input_usd_per_1m')::numeric > cfg.free_max_input_price
      or (p->>'output_usd_per_1m')::numeric > cfg.free_max_output_price) then raise exception 'FREE_TOO_EXPENSIVE'; end if;
  insert into public.ai_models as m (id, label, provider_model, tier, input_usd_per_1m, output_usd_per_1m, credit_cost,
    max_output_tokens, description, capabilities, active, verified_at, verified_by)
  values (v_id, p->>'label', btrim(p->>'provider_model'), p->>'tier', (p->>'input_usd_per_1m')::numeric,
    (p->>'output_usd_per_1m')::numeric, (p->>'credit_cost')::int, (p->>'max_output_tokens')::int,
    coalesce(p->>'description', ''), coalesce(p->>'capabilities', ''), v_active,
    case when v_verified then now() end, case when v_verified then p_actor end)
  on conflict (id) do update set label = excluded.label, provider_model = excluded.provider_model, tier = excluded.tier,
    input_usd_per_1m = excluded.input_usd_per_1m, output_usd_per_1m = excluded.output_usd_per_1m,
    credit_cost = excluded.credit_cost, max_output_tokens = excluded.max_output_tokens,
    description = excluded.description, capabilities = excluded.capabilities, active = excluded.active,
    verified_at = excluded.verified_at, verified_by = excluded.verified_by
    where not m.is_demo;
  insert into public.admin_log (actor_id, action, data) values (p_actor, 'model', p || jsonb_build_object('id', v_id));
end $$;

create function public.admin_save_package(p_actor uuid, p jsonb) returns void
language plpgsql security definer set search_path = '' as $$
declare v_id uuid := coalesce(nullif(p->>'id', '')::uuid, gen_random_uuid());
begin
  perform public.assert_admin(p_actor);
  insert into public.packages (id, name, tier, credits, price_pen, active)
  values (v_id, p->>'name', p->>'tier', (p->>'credits')::int, (p->>'price_pen')::numeric, coalesce((p->>'active')::boolean, false))
  on conflict (id) do update set name = excluded.name, tier = excluded.tier, credits = excluded.credits,
    price_pen = excluded.price_pen, active = excluded.active;
  insert into public.admin_log (actor_id, action, data) values (p_actor, 'package', p || jsonb_build_object('id', v_id));
end $$;

create function public.create_payment_request(p_user uuid, p_demo boolean, p jsonb) returns uuid
language plpgsql security definer set search_path = '' as $$
declare
  pkg public.packages;
  v_operation text := upper(regexp_replace(coalesce(p->>'yape_operation', ''), '\s', '', 'g'));
  v_id uuid;
begin
  if p_demo is distinct from false then raise exception 'DEMO_MODE'; end if;
  perform pg_catalog.pg_advisory_xact_lock(727001);
  if not exists (select 1 from public.profiles where id = p_user and not is_blocked) then raise exception 'BLOCKED'; end if;
  if v_operation !~ '^[0-9A-Z-]{4,40}$' then raise exception 'BAD_OPERATION'; end if;
  select * into pkg from public.packages where id = (p->>'package_id')::uuid and active;
  if not found then raise exception 'PACKAGE_UNAVAILABLE'; end if;
  -- El cliente confirma el importe que vio; si el precio cambió, debe volver a revisarlo.
  if (p->>'amount_pen')::numeric is distinct from pkg.price_pen then raise exception 'AMOUNT_MISMATCH'; end if;
  if exists (select 1 from public.payment_requests where yape_operation = v_operation and status in ('pending','approved'))
    then raise exception 'DUPLICATE_PAYMENT'; end if;
  if (select count(*) from public.payment_requests where user_id = p_user and status = 'pending') >= 3
     or (select count(*) from public.payment_requests where user_id = p_user and created_at > now() - interval '24 hours') >= 10
    then raise exception 'TOO_MANY_REQUESTS'; end if;
  insert into public.payment_requests (user_id, package_id, package_name, tier, credits, amount_pen, yape_operation)
  values (p_user, pkg.id, pkg.name, pkg.tier, pkg.credits, pkg.price_pen, v_operation) returning id into v_id;
  return v_id;
end $$;

-- El administrador comprueba en Yape antes de aprobar. Crédito, nivel, estado y auditoría: una sola transacción.
create function public.resolve_payment_request(p_actor uuid, p_demo boolean, p jsonb) returns void
language plpgsql security definer set search_path = '' as $$
declare
  req public.payment_requests;
  prof public.profiles;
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
    select * into prof from public.profiles where id = req.user_id for update;
    if not found then raise exception 'NOT_FOUND'; end if;
    -- Con saldo se conserva el nivel más alto; sin saldo manda el paquete nuevo.
    update public.profiles set credits = credits + req.credits,
      tier = case when prof.credits > 0 and public.tier_rank(prof.tier) > public.tier_rank(req.tier) then prof.tier else req.tier end
      where id = prof.id;
    insert into public.credit_ledger (user_id, actor_id, delta, reason) values (prof.id, p_actor, req.credits, 'Recarga Yape aprobada');
  end if;
  update public.payment_requests set status = case when v_approve then 'approved' else 'rejected' end,
    reason = v_reason, resolved_by = p_actor, resolved_at = now() where id = req.id;
end $$;

create function public.usage_stats() returns table (plan text, requests bigint, cost_usd numeric, credits numeric)
language sql stable security definer set search_path = '' as $$
  select u.plan, count(*), sum(u.cost_usd), sum(u.charged_credits) from public.usage_events u
  where u.created_at >= (date_trunc('month', now() at time zone 'utc') at time zone 'utc') and u.provider <> 'demo'
  group by u.plan
$$;

revoke all on function public.tier_rank(text), public.month_spend(text), public.free_used(uuid), public.assert_admin(uuid),
  public.canonical_email(text), public.forbid_change(), public.guard_payment(), public.audit_payment(),
  public.reserve_usage(uuid,uuid,boolean,text,int,int,numeric,int), public.admin_save_settings(uuid,jsonb),
  public.admin_save_model(uuid,jsonb), public.admin_save_package(uuid,jsonb), public.create_payment_request(uuid,boolean,jsonb),
  public.resolve_payment_request(uuid,boolean,jsonb), public.usage_stats() from public, anon, authenticated;
grant execute on function public.month_spend(text), public.free_used(uuid),
  public.reserve_usage(uuid,uuid,boolean,text,int,int,numeric,int), public.admin_save_settings(uuid,jsonb),
  public.admin_save_model(uuid,jsonb), public.admin_save_package(uuid,jsonb), public.create_payment_request(uuid,boolean,jsonb),
  public.resolve_payment_request(uuid,boolean,jsonb), public.usage_stats() to service_role;
