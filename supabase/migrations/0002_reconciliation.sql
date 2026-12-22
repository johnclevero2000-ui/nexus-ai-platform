-- Recuperación de reservas interrumpidas.
-- reserved -> settled                      (flujo normal)
-- reserved -> review                       (interrumpida: no se sabe si el proveedor cobró)
-- review   -> refunded | charged | waived  (decisión del administrador)
-- review   -> settled                      (la petición original termina tarde con datos)
alter table public.usage_events drop constraint usage_events_status_check;
alter table public.usage_events
  add constraint usage_events_status_check
    check (status in ('reserved','settled','review','refunded','charged','waived')),
  add column resolved_by uuid,
  add column note text check (char_length(note) <= 500);
create index usage_open_idx on public.usage_events (status, created_at) where status in ('reserved','review');

-- Auditoría de solo inserción: la escribe un trigger, así no se puede omitir ni editar.
create table public.usage_audit (
  id bigint generated always as identity primary key,
  usage_id uuid not null,
  user_id uuid not null,
  actor_id uuid,          -- null = sistema
  from_status text,
  to_status text not null,
  reserved_credits bigint not null,
  charged_credits bigint not null,
  cost_usd numeric(14,8) not null,
  note text,
  created_at timestamptz not null default now()
);
create index usage_audit_usage_idx on public.usage_audit (usage_id, id);
alter table public.usage_audit enable row level security;
revoke all on public.usage_audit from anon, authenticated, service_role;
grant select on public.usage_audit to service_role;

create function public.audit_usage() returns trigger
language plpgsql security definer set search_path = '' as $$
declare previous text;
begin
  if tg_op = 'UPDATE' then
    if new.status = old.status then return new; end if;
    previous := old.status;
  end if;
  insert into public.usage_audit (usage_id, user_id, actor_id, from_status, to_status, reserved_credits, charged_credits, cost_usd, note)
  values (new.id, new.user_id, new.resolved_by, previous, new.status, new.reserved_credits, new.charged_credits,
    case when new.status in ('reserved','review') then new.reserved_cost_usd else new.cost_usd end, new.note);
  return new;
end $$;
create trigger usage_audit_trigger after insert or update on public.usage_events
  for each row execute function public.audit_usage();

create or replace function public.month_spend() returns numeric
language sql stable security definer set search_path = '' as $$
  select coalesce(sum(case when status in ('reserved','review') then reserved_cost_usd else cost_usd end), 0)
  from public.usage_events
  where created_at >= (date_trunc('month', now() at time zone 'utc') at time zone 'utc')
$$;

-- El bloqueo de fila garantiza que solo una liquidación o resolución se aplique.
create or replace function public.settle_usage(
  p_id uuid, p_credits bigint, p_cost numeric, p_prompt int, p_completion int
) returns bigint
language plpgsql security definer set search_path = '' as $$
declare
  ev public.usage_events;
  balance bigint;
begin
  select * into ev from public.usage_events where id = p_id and status in ('reserved','review') for update;
  if not found then return null; end if;
  update public.profiles set credits = greatest(0, credits + ev.reserved_credits - p_credits)
    where id = ev.user_id returning credits into balance;
  update public.usage_events set status = 'settled', charged_credits = p_credits, cost_usd = p_cost,
    prompt_tokens = p_prompt, completion_tokens = p_completion, note = null where id = p_id;
  return balance;
end $$;

-- Retiene los créditos: no hay devolución automática.
create function public.mark_usage_review(p_id uuid, p_reason text) returns void
language sql security definer set search_path = '' as $$
  update public.usage_events set status = 'review', note = left(p_reason, 500)
  where id = p_id and status = 'reserved'
$$;

-- Reservas abandonadas (proceso caído o fallo al liquidar). Las peticiones duran como máximo 2 minutos.
create function public.sweep_stale_usage() returns int
language sql security definer set search_path = '' as $$
  with moved as (
    update public.usage_events set status = 'review', note = 'Reserva sin liquidar tras 10 minutos'
    where status = 'reserved' and created_at < now() - interval '10 minutes'
    returning 1
  )
  select count(*)::int from moved
$$;

-- refund: el proveedor no cobró. charge: sí cobró. waive: se devuelve al usuario, el gasto se mantiene.
create function public.resolve_usage(p_actor uuid, p_id uuid, p_action text, p_note text) returns void
language plpgsql security definer set search_path = '' as $$
declare ev public.usage_events;
begin
  if not exists (select 1 from public.profiles where id = p_actor and role = 'admin' and not is_blocked)
    then raise exception 'FORBIDDEN'; end if;
  if p_action is null or p_action not in ('refund','charge','waive') then raise exception 'BAD_ACTION'; end if;
  if coalesce(btrim(p_note), '') = '' then raise exception 'NOTE_REQUIRED'; end if;
  select * into ev from public.usage_events where id = p_id and status = 'review' for update;
  if not found then raise exception 'NOT_PENDING'; end if;
  if p_action <> 'charge' then
    update public.profiles set credits = credits + ev.reserved_credits where id = ev.user_id;
  end if;
  update public.usage_events set
    status = case p_action when 'refund' then 'refunded' when 'charge' then 'charged' else 'waived' end,
    charged_credits = case when p_action = 'charge' then ev.reserved_credits else 0 end,
    cost_usd = case when p_action = 'refund' then 0 else ev.reserved_cost_usd end,
    resolved_by = p_actor, note = left(btrim(p_note), 500)
    where id = p_id;
end $$;

revoke all on function public.audit_usage(), public.mark_usage_review(uuid,text),
  public.sweep_stale_usage(), public.resolve_usage(uuid,uuid,text,text)
  from public, anon, authenticated;
grant execute on function public.mark_usage_review(uuid,text),
  public.sweep_stale_usage(), public.resolve_usage(uuid,uuid,text,text)
  to service_role;
