-- NEXUS AI: esquema, RLS y contabilidad atómica de créditos.
create table public.profiles (
  id uuid primary key references auth.users(id) on delete cascade,
  email text not null,
  role text not null default 'user' check (role in ('user','admin')),
  credits bigint not null default 100 check (credits >= 0),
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
create table public.usage_events (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null,
  model text not null,
  provider text not null,
  status text not null default 'reserved' check (status in ('reserved','settled')),
  reserved_credits bigint not null check (reserved_credits >= 0),
  charged_credits bigint not null default 0,
  reserved_cost_usd numeric(14,8) not null check (reserved_cost_usd >= 0),
  cost_usd numeric(14,8) not null default 0,
  prompt_tokens int,
  completion_tokens int,
  created_at timestamptz not null default now()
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
  insert into public.credit_ledger (user_id, delta, reason) values (new.id, 100, 'Créditos de bienvenida');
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
grant all on public.profiles, public.conversations, public.messages, public.usage_events, public.credit_ledger to service_role;

create policy own_profile on public.profiles for select to authenticated using (id = (select auth.uid()));
create policy own_conversations on public.conversations for select to authenticated using (user_id = (select auth.uid()));
create policy delete_own_conversations on public.conversations for delete to authenticated using (user_id = (select auth.uid()));
create policy own_messages on public.messages for select to authenticated using (user_id = (select auth.uid()));
create policy own_usage on public.usage_events for select to authenticated using (user_id = (select auth.uid()));
create policy own_ledger on public.credit_ledger for select to authenticated using (user_id = (select auth.uid()));

-- Gasto del mes (UTC). Las reservas sin liquidar cuentan por su peor caso.
create function public.month_spend() returns numeric
language sql stable security definer set search_path = '' as $$
  select coalesce(sum(case when status = 'settled' then cost_usd else reserved_cost_usd end), 0)
  from public.usage_events
  where created_at >= (date_trunc('month', now() at time zone 'utc') at time zone 'utc')
$$;

create function public.reserve_usage(
  p_user uuid, p_model text, p_provider text, p_credits bigint, p_cost numeric,
  p_monthly_limit numeric, p_per_minute int
) returns uuid
language plpgsql security definer set search_path = '' as $$
declare
  prof public.profiles;
  new_id uuid;
begin
  -- Serializa todas las reservas para que el tope global no se pueda superar en paralelo.
  perform pg_catalog.pg_advisory_xact_lock(727001);
  select * into prof from public.profiles where id = p_user for update;
  if not found or prof.is_blocked then raise exception 'BLOCKED'; end if;
  if (select count(*) from public.usage_events where user_id = p_user
      and created_at > now() - interval '1 minute') >= p_per_minute then raise exception 'RATE_LIMIT'; end if;
  if (select count(*) from public.usage_events where user_id = p_user
      and created_at > now() - interval '24 hours') >= prof.daily_request_limit then raise exception 'DAILY_LIMIT'; end if;
  if (select count(*) from public.usage_events where user_id = p_user and status = 'reserved'
      and created_at > now() - interval '3 minutes') >= 2 then raise exception 'CONCURRENCY'; end if;
  if prof.credits < p_credits then raise exception 'NO_CREDITS'; end if;
  if p_cost > 0 and public.month_spend() + p_cost > p_monthly_limit then raise exception 'BUDGET'; end if;

  update public.profiles set credits = credits - p_credits where id = p_user;
  insert into public.usage_events (user_id, model, provider, reserved_credits, reserved_cost_usd)
  values (p_user, p_model, p_provider, p_credits, p_cost) returning id into new_id;
  return new_id;
end $$;

create function public.settle_usage(
  p_id uuid, p_credits bigint, p_cost numeric, p_prompt int, p_completion int
) returns bigint
language plpgsql security definer set search_path = '' as $$
declare
  ev public.usage_events;
  balance bigint;
begin
  select * into ev from public.usage_events where id = p_id and status = 'reserved' for update;
  if not found then return null; end if;
  update public.profiles set credits = greatest(0, credits + ev.reserved_credits - p_credits)
    where id = ev.user_id returning credits into balance;
  update public.usage_events set status = 'settled', charged_credits = p_credits, cost_usd = p_cost,
    prompt_tokens = p_prompt, completion_tokens = p_completion where id = p_id;
  return balance;
end $$;

create function public.admin_update_user(
  p_actor uuid, p_user uuid, p_delta bigint, p_blocked boolean, p_daily int
) returns void
language plpgsql security definer set search_path = '' as $$
declare
  old_credits bigint;
  new_credits bigint;
begin
  if not exists (select 1 from public.profiles where id = p_actor and role = 'admin' and not is_blocked)
    then raise exception 'FORBIDDEN'; end if;
  if p_actor = p_user and p_blocked then raise exception 'SELF_BLOCK'; end if;
  select credits into old_credits from public.profiles where id = p_user for update;
  if not found then raise exception 'NOT_FOUND'; end if;
  new_credits := greatest(0, old_credits + coalesce(p_delta, 0));
  update public.profiles set credits = new_credits,
    is_blocked = coalesce(p_blocked, is_blocked),
    daily_request_limit = coalesce(p_daily, daily_request_limit)
    where id = p_user;
  if new_credits <> old_credits then
    insert into public.credit_ledger (user_id, actor_id, delta, reason)
    values (p_user, p_actor, new_credits - old_credits, 'Ajuste administrativo');
  end if;
end $$;

revoke all on function public.handle_new_user(), public.month_spend(),
  public.reserve_usage(uuid,text,text,bigint,numeric,numeric,int),
  public.settle_usage(uuid,bigint,numeric,int,int),
  public.admin_update_user(uuid,uuid,bigint,boolean,int)
  from public, anon, authenticated;
grant execute on function public.month_spend(),
  public.reserve_usage(uuid,text,text,bigint,numeric,numeric,int),
  public.settle_usage(uuid,bigint,numeric,int,int),
  public.admin_update_user(uuid,uuid,bigint,boolean,int)
  to service_role;
