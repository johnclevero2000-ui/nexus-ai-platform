-- NEXUS AI: esquema, RLS y contabilidad atómica de créditos.
create table public.profiles (
  id uuid primary key references auth.users(id) on delete cascade,
  email text not null,
  role text not null default 'user' check (role in ('user','admin')),
  credits bigint not null default 0 check (credits >= 0),
  daily_request_limit int not null default 100 check (daily_request_limit between 0 and 10000),
  is_blocked boolean not null default false,
  created_at timestamptz not null default now()
);

create table public.conversations (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references public.profiles(id) on delete cascade,
  title text not null check (char_length(title) <= 120),
  model text not null,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  unique (id, user_id)
);
create index conversations_user_idx on public.conversations (user_id, updated_at desc);

create table public.messages (
  id bigint generated always as identity primary key,
  conversation_id uuid not null,
  user_id uuid not null,
  role text not null check (role in ('user','assistant')),
  content text not null,
  attachments jsonb not null default '[]',
  model text,
  created_at timestamptz not null default now(),
  foreign key (conversation_id, user_id) references public.conversations(id, user_id) on delete cascade
);
create index messages_conversation_idx on public.messages (conversation_id, id);

-- Sin FK a conversations: borrar un chat no borra el registro de gasto.
-- 'NaN' supera a cualquier número en PostgreSQL: "< 'NaN'" lo excluye.
create table public.usage_events (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null,
  model text not null,
  provider text not null,
  status text not null default 'reserved'
    check (status in ('reserved','settled','review','refunded','charged','waived')),
  reserved_credits bigint not null check (reserved_credits >= 0),
  charged_credits bigint not null default 0 check (charged_credits >= 0),
  -- Créditos que el coste real justificaba por encima de la reserva y que no se cobran.
  unbilled_credits bigint not null default 0 check (unbilled_credits >= 0),
  reserved_cost_usd numeric(14,8) not null check (reserved_cost_usd >= 0 and reserved_cost_usd < 'NaN'),
  -- Coste real conocido del proveedor. Puede superar la reserva y se guarda íntegro.
  cost_usd numeric(14,8) not null default 0 check (cost_usd >= 0 and cost_usd < 'NaN'),
  prompt_tokens int check (prompt_tokens >= 0),
  completion_tokens int check (completion_tokens >= 0),
  note text check (char_length(note) <= 500),
  created_at timestamptz not null default now(),
  check (charged_credits <= reserved_credits),
  -- Demo sin coste; un modelo real siempre reserva coste y créditos.
  check (case when provider = 'demo' then reserved_cost_usd = 0 and cost_usd = 0
              else reserved_cost_usd > 0 end)
);
create index usage_user_idx on public.usage_events (user_id, created_at desc);
create index usage_created_idx on public.usage_events (created_at);

create table public.credit_ledger (
  id bigint generated always as identity primary key,
  user_id uuid not null references public.profiles(id) on delete cascade,
  actor_id uuid,
  delta bigint not null,
  reason text not null,
  created_at timestamptz not null default now()
);

create function public.handle_new_user() returns trigger
language plpgsql security definer set search_path = '' as $$
begin
  insert into public.profiles (id, email) values (new.id, coalesce(new.email, ''));
  return new;
end $$;
create trigger on_auth_user_created after insert on auth.users
  for each row execute function public.handle_new_user();

-- RLS: los usuarios solo leen lo suyo y borran sus chats. Las escrituras pasan por el servidor.
alter table public.profiles enable row level security;
alter table public.conversations enable row level security;
alter table public.messages enable row level security;
alter table public.usage_events enable row level security;
alter table public.credit_ledger enable row level security;

revoke all on public.profiles, public.conversations, public.messages, public.usage_events, public.credit_ledger from anon, authenticated;
grant select on public.profiles, public.conversations, public.messages, public.usage_events, public.credit_ledger to authenticated;
grant delete on public.conversations to authenticated;
-- El backend no puede tocar saldos, consumo ni libro directamente: solo mediante las funciones.
revoke all on public.profiles, public.conversations, public.messages, public.usage_events, public.credit_ledger from service_role;
grant select on public.profiles, public.usage_events, public.credit_ledger to service_role;
grant select, insert, update, delete on public.conversations, public.messages to service_role;

create policy own_profile on public.profiles for select to authenticated using (id = (select auth.uid()));
create policy own_conversations on public.conversations for select to authenticated using (user_id = (select auth.uid()));
create policy delete_own_conversations on public.conversations for delete to authenticated using (user_id = (select auth.uid()));
create policy own_messages on public.messages for select to authenticated using (user_id = (select auth.uid()));
create policy own_usage on public.usage_events for select to authenticated using (user_id = (select auth.uid()));
create policy own_ledger on public.credit_ledger for select to authenticated using (user_id = (select auth.uid()));

-- Toda función que cambia usage_events toma el bloqueo 727001 antes que cualquier fila:
-- reservas, liquidaciones y resoluciones se ordenan entre sí y no hay interbloqueos.
-- Nunca cobra más de lo reservado, así que el saldo no puede superar el previo a la reserva.
-- El coste real se registra entero; el exceso de créditos queda en unbilled_credits.
create function public.settle_usage(
  p_id uuid, p_credits bigint, p_cost numeric, p_prompt int, p_completion int
) returns bigint
language plpgsql security definer set search_path = '' as $$
declare
  ev public.usage_events;
  balance bigint;
  charged bigint;
begin
  if p_credits is null or p_cost is null or p_credits < 0 or not (p_cost >= 0 and p_cost < 'NaN')
     or p_prompt < 0 or p_completion < 0
    then raise exception 'INVALID_AMOUNT'; end if;

  perform pg_catalog.pg_advisory_xact_lock(727001);
  select * into ev from public.usage_events where id = p_id and status in ('reserved','review') for update;
  if not found then return null; end if;
  charged := least(p_credits, ev.reserved_credits);
  update public.profiles set credits = credits + ev.reserved_credits - charged
    where id = ev.user_id returning credits into balance;
  update public.usage_events set status = 'settled', charged_credits = charged,
    unbilled_credits = p_credits - charged, cost_usd = p_cost,
    prompt_tokens = p_prompt, completion_tokens = p_completion,
    note = case when p_credits > ev.reserved_credits or round(p_cost, 8) > ev.reserved_cost_usd
      then 'El coste real supera la reserva' end
    where id = p_id;
  return balance;
end $$;

create function public.admin_update_user(
  p_actor uuid, p_user uuid, p_delta bigint, p_blocked boolean, p_daily int
) returns void
language plpgsql security definer set search_path = '' as $$
declare
  old public.profiles;
  new_credits bigint;
begin
  -- p_actor lo pone el backend a partir de la sesión verificada, nunca del cuerpo de la petición.
  if not exists (select 1 from public.profiles where id = p_actor and role = 'admin' and not is_blocked)
    then raise exception 'FORBIDDEN'; end if;
  if coalesce(p_delta, 0) not between -1000000 and 1000000 then raise exception 'INVALID_AMOUNT'; end if;
  if p_actor = p_user and p_blocked then raise exception 'SELF_BLOCK'; end if;
  select * into old from public.profiles where id = p_user for update;
  if not found then raise exception 'NOT_FOUND'; end if;
  new_credits := greatest(0, old.credits + coalesce(p_delta, 0));
  update public.profiles set credits = new_credits,
    is_blocked = coalesce(p_blocked, is_blocked),
    daily_request_limit = coalesce(p_daily, daily_request_limit)
    where id = p_user;
  if new_credits <> old.credits or p_blocked <> old.is_blocked or p_daily <> old.daily_request_limit then
    insert into public.credit_ledger (user_id, actor_id, delta, reason)
    values (p_user, p_actor, new_credits - old.credits,
      format('Ajuste administrativo (bloqueado: %s, límite diario: %s)',
        coalesce(p_blocked, old.is_blocked), coalesce(p_daily, old.daily_request_limit)));
  end if;
end $$;

revoke all on function public.handle_new_user(),
  public.settle_usage(uuid,bigint,numeric,int,int),
  public.admin_update_user(uuid,uuid,bigint,boolean,int)
  from public, anon, authenticated;
grant execute on function
  public.settle_usage(uuid,bigint,numeric,int,int),
  public.admin_update_user(uuid,uuid,bigint,boolean,int)
  to service_role;
