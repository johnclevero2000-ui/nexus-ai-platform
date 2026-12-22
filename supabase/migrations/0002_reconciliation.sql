-- Recuperación de reservas interrumpidas.
-- reserved -> settled                      (flujo normal)
-- reserved -> review                       (interrumpida: no se sabe si el proveedor cobró)
-- review   -> refunded | charged | waived  (decisión del administrador)
-- review   -> settled                      (la petición original termina tarde con datos)
alter table public.usage_events add column resolved_by uuid;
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
  unbilled_credits bigint not null,
  reserved_cost_usd numeric(14,8) not null,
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
  insert into public.usage_audit (usage_id, user_id, actor_id, from_status, to_status,
    reserved_credits, charged_credits, unbilled_credits, reserved_cost_usd, cost_usd, note)
  values (new.id, new.user_id, new.resolved_by, previous, new.status,
    new.reserved_credits, new.charged_credits, new.unbilled_credits, new.reserved_cost_usd, new.cost_usd, new.note);
  return new;
end $$;
create trigger usage_audit_trigger after insert or update on public.usage_events
  for each row execute function public.audit_usage();

-- Retiene los créditos: no hay devolución automática. Conserva el coste que ya se conozca.
create function public.mark_usage_review(
  p_id uuid, p_reason text, p_cost numeric default 0, p_prompt int default null, p_completion int default null
) returns void
language plpgsql security definer set search_path = '' as $$
begin
  if p_cost is null or not (p_cost >= 0 and p_cost < 'NaN') or p_prompt < 0 or p_completion < 0
    then raise exception 'INVALID_AMOUNT'; end if;
  perform pg_catalog.pg_advisory_xact_lock(727001);
  update public.usage_events set status = 'review', note = left(p_reason, 500), cost_usd = p_cost,
    prompt_tokens = p_prompt, completion_tokens = p_completion
  where id = p_id and status = 'reserved';
end $$;

-- Reservas abandonadas (proceso caído o fallo al liquidar). Las peticiones duran como máximo 2 minutos.
create function public.sweep_stale_usage() returns int
language sql security definer set search_path = '' as $$
  select pg_catalog.pg_advisory_xact_lock(727001);
  with moved as (
    update public.usage_events set status = 'review', note = 'Reserva sin liquidar tras 10 minutos'
    where status = 'reserved' and created_at < now() - interval '10 minutes'
    returning 1
  )
  select count(*)::int from moved
$$;

-- p_actor lo pone el backend desde la sesión verificada.
-- refund: el proveedor no cobró. charge: sí cobró. waive: se devuelve al usuario, el gasto se mantiene.
create function public.resolve_usage(p_actor uuid, p_id uuid, p_action text, p_note text) returns void
language plpgsql security definer set search_path = '' as $$
declare ev public.usage_events;
begin
  if not exists (select 1 from public.profiles where id = p_actor and role = 'admin' and not is_blocked)
    then raise exception 'FORBIDDEN'; end if;
  if p_action is null or p_action not in ('refund','charge','waive') then raise exception 'BAD_ACTION'; end if;
  if coalesce(btrim(p_note), '') = '' then raise exception 'NOTE_REQUIRED'; end if;
  perform pg_catalog.pg_advisory_xact_lock(727001);
  select * into ev from public.usage_events where id = p_id and status = 'review' for update;
  if not found then raise exception 'NOT_PENDING'; end if;
  if p_action <> 'charge' then
    update public.profiles set credits = credits + ev.reserved_credits where id = ev.user_id;
  end if;
  update public.usage_events set
    status = case p_action when 'refund' then 'refunded' when 'charge' then 'charged' else 'waived' end,
    charged_credits = case when p_action = 'charge' then ev.reserved_credits else 0 end,
    cost_usd = case when p_action = 'refund' then 0 else coalesce(nullif(ev.cost_usd, 0), ev.reserved_cost_usd) end,
    resolved_by = p_actor, note = left(btrim(p_note), 500)
    where id = p_id;
end $$;

revoke all on function public.audit_usage(), public.mark_usage_review(uuid,text,numeric,int,int),
  public.sweep_stale_usage(), public.resolve_usage(uuid,uuid,text,text)
  from public, anon, authenticated;
grant execute on function public.mark_usage_review(uuid,text,numeric,int,int),
  public.sweep_stale_usage(), public.resolve_usage(uuid,uuid,text,text)
  to service_role;
