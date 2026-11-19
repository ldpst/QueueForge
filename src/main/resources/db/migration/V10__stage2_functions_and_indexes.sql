-- Critical database operations derived from the QueueForge use cases.

create or replace function issue_ticket(
    p_branch_id uuid,
    p_service_id uuid,
    p_priority integer default 0,
    p_client_profile_id uuid default null,
    p_now timestamptz default now()
) returns tickets language plpgsql as $$
declare
    v_business_date date;
    v_sequence integer;
    v_code varchar(32);
    v_number text;
    v_ticket tickets;
begin
    select (p_now at time zone b.timezone)::date, qs.code
    into v_business_date, v_code
    from branches b
    join queue_services qs on qs.branch_id = b.id
    where b.id = p_branch_id and qs.id = p_service_id
      and b.status = 'ACTIVE' and qs.is_active;
    if not found then
        raise exception using errcode = '23514', message = 'Active branch and service in the same branch are required';
    end if;
    if p_priority < 0 then
        raise exception using errcode = '23514', message = 'Priority cannot be negative';
    end if;

    insert into ticket_number_counters(branch_id, service_id, business_date, last_number, updated_at)
    values (p_branch_id, p_service_id, v_business_date, 1, p_now)
    on conflict (branch_id, service_id, business_date)
    do update set last_number = ticket_number_counters.last_number + 1, updated_at = excluded.updated_at
    returning last_number into v_sequence;

    v_number := v_code || '-' || lpad(v_sequence::text, greatest(3, length(v_sequence::text)), '0');
    if length(v_number) > 32 then
        raise exception using errcode = '23514', message = 'Ticket number exceeds 32 characters';
    end if;

    insert into tickets(branch_id, service_id, client_profile_id, business_date, ticket_number,
                        sequence_number, status, priority, created_at)
    values (p_branch_id, p_service_id, p_client_profile_id, v_business_date,
            v_number, v_sequence, 'WAITING', p_priority, p_now)
    returning * into v_ticket;

    insert into ticket_status_history(ticket_id, old_status, new_status, reason, changed_at)
    values (v_ticket.id, null, 'WAITING', 'Ticket issued by issue_ticket', p_now);

    insert into outbox_events(organization_id, branch_id, aggregate_type, aggregate_id,
                              event_type, payload, status, retry_count, created_at, available_at)
    select b.organization_id, v_ticket.branch_id, 'Ticket', v_ticket.id,
           'TICKET_ISSUED', jsonb_build_object('ticketId', v_ticket.id,
                                               'ticketNumber', v_ticket.ticket_number),
           'NEW', 0, p_now, p_now
    from branches b where b.id = v_ticket.branch_id;
    return v_ticket;
end $$;

create or replace function call_next_ticket(
    p_operator_window_id uuid,
    p_service_id uuid default null,
    p_now timestamptz default now()
) returns tickets language plpgsql as $$
declare
    v_window operator_windows;
    v_ticket tickets;
begin
    select * into v_window from operator_windows where id = p_operator_window_id for update;
    if not found or v_window.status <> 'OPEN' then
        raise exception using errcode = '23514', message = 'Operator window must be OPEN';
    end if;
    if not exists (select 1 from branches where id = v_window.branch_id and status = 'ACTIVE') then
        raise exception using errcode = '23514', message = 'Branch must be ACTIVE';
    end if;
    if exists (select 1 from tickets where operator_window_id = p_operator_window_id and status in ('CALLED', 'IN_SERVICE')) then
        raise exception using errcode = '23505', message = 'Operator window already has an active ticket';
    end if;

    select t.* into v_ticket
    from tickets t
    join operator_window_services ows
      on ows.operator_window_id = p_operator_window_id and ows.service_id = t.service_id
    join queue_services qs on qs.id = t.service_id and qs.is_active
    where t.branch_id = v_window.branch_id and t.status = 'WAITING'
      and (p_service_id is null or t.service_id = p_service_id)
    order by t.priority desc, t.created_at, t.id
    limit 1 for update of t skip locked;
    if not found then
        raise exception using errcode = 'P0002', message = 'No waiting ticket found';
    end if;

    update tickets set status = 'CALLED', operator_window_id = p_operator_window_id, called_at = p_now
    where id = v_ticket.id returning * into v_ticket;
    insert into ticket_status_history(ticket_id, old_status, new_status, reason, changed_at)
    values (v_ticket.id, 'WAITING', 'CALLED', 'Ticket called by call_next_ticket', p_now);

    insert into outbox_events(organization_id, branch_id, aggregate_type, aggregate_id,
                              event_type, payload, status, retry_count, created_at, available_at)
    select b.organization_id, v_ticket.branch_id, 'Ticket', v_ticket.id,
           'TICKET_CALLED', jsonb_build_object('ticketId', v_ticket.id,
                                               'windowId', p_operator_window_id),
           'NEW', 0, p_now, p_now
    from branches b where b.id = v_ticket.branch_id;
    return v_ticket;
end $$;

create or replace function transition_ticket(
    p_ticket_id uuid,
    p_new_status varchar,
    p_reason varchar default null,
    p_changed_by uuid default null,
    p_now timestamptz default now()
) returns tickets language plpgsql as $$
declare
    v_ticket tickets;
    v_old_status varchar(32);
begin
    select * into v_ticket from tickets where id = p_ticket_id for update;
    if not found then raise exception using errcode = 'P0002', message = 'Ticket not found'; end if;
    v_old_status := v_ticket.status;
    if p_new_status = v_old_status then
        return v_ticket;
    end if;
    update tickets set
        status = p_new_status,
        service_started_at = case when p_new_status = 'IN_SERVICE' then p_now else service_started_at end,
        completed_at = case when p_new_status = 'COMPLETED' then p_now else completed_at end,
        skipped_at = case when p_new_status = 'SKIPPED' then p_now else skipped_at end,
        cancelled_at = case when p_new_status = 'CANCELLED' then p_now else cancelled_at end,
        expired_at = case when p_new_status = 'EXPIRED' then p_now else expired_at end
    where id = p_ticket_id returning * into v_ticket;
    insert into ticket_status_history(ticket_id, old_status, new_status, changed_by, reason, changed_at)
    values (p_ticket_id, v_old_status, p_new_status, p_changed_by, p_reason, p_now);

    insert into outbox_events(organization_id, branch_id, aggregate_type, aggregate_id,
                              event_type, payload, status, retry_count, created_at, available_at)
    select b.organization_id, v_ticket.branch_id, 'Ticket', v_ticket.id,
           'TICKET_' || p_new_status,
           jsonb_build_object('ticketId', v_ticket.id,
                              'oldStatus', v_old_status,
                              'newStatus', p_new_status),
           'NEW', 0, p_now, p_now
    from branches b where b.id = v_ticket.branch_id;
    return v_ticket;
end $$;

create or replace function cancel_client_ticket(
    p_ticket_id uuid,
    p_user_id uuid,
    p_now timestamptz default now()
) returns tickets language plpgsql as $$
declare
    v_ticket tickets;
begin
    select t.* into v_ticket
    from tickets t
    join client_profiles cp on cp.id = t.client_profile_id
    where t.id = p_ticket_id and cp.user_id = p_user_id
    for update of t;

    if not found then
        raise exception using errcode = '42501', message = 'Ticket does not belong to the client';
    end if;
    if v_ticket.status not in ('WAITING', 'CALLED') then
        raise exception using errcode = '23514', message = 'Ticket cannot be cancelled in its current state';
    end if;

    return transition_ticket(p_ticket_id, 'CANCELLED', 'Cancelled by client', p_user_id, p_now);
end $$;

create or replace procedure set_operator_window_status(
    p_operator_window_id uuid,
    p_new_status varchar,
    p_membership_id uuid default null,
    p_reason varchar default null,
    p_now timestamptz default now()
) language plpgsql as $$
begin
    perform set_config('queueforge.membership_id', coalesce(p_membership_id::text, ''), true);
    update operator_windows set status = p_new_status, updated_at = p_now where id = p_operator_window_id;
    if not found then raise exception using errcode = 'P0002', message = 'Operator window not found'; end if;
    update window_status_intervals set reason = p_reason
    where operator_window_id = p_operator_window_id and ended_at is null;
end $$;

create or replace function client_statistics(p_client_profile_id uuid, p_from timestamptz, p_to timestamptz)
returns table(total_tickets bigint, completed_tickets bigint, cancelled_tickets bigint,
              avg_wait_seconds numeric, avg_service_seconds numeric)
language sql stable as $$
    select count(*),
           count(*) filter (where status = 'COMPLETED'),
           count(*) filter (where status = 'CANCELLED'),
           round(avg(extract(epoch from (called_at - created_at))) filter (where called_at is not null), 2),
           round(avg(extract(epoch from (completed_at - service_started_at))) filter (where completed_at is not null), 2)
    from tickets where client_profile_id = p_client_profile_id and created_at >= p_from and created_at < p_to
$$;

create or replace function organization_analytics(p_organization_id uuid, p_from timestamptz, p_to timestamptz)
returns table(branch_id uuid, service_id uuid, operator_window_id uuid, status varchar,
              ticket_count bigint, avg_wait_seconds numeric, avg_service_seconds numeric)
language sql stable as $$
    select t.branch_id, t.service_id, t.operator_window_id, t.status,
           count(*),
           round(avg(extract(epoch from (t.called_at - t.created_at))) filter (where t.called_at is not null), 2),
           round(avg(extract(epoch from (t.completed_at - t.service_started_at))) filter (where t.completed_at is not null), 2)
    from tickets t join branches b on b.id = t.branch_id
    where b.organization_id = p_organization_id and t.created_at >= p_from and t.created_at < p_to
    group by t.branch_id, t.service_id, t.operator_window_id, t.status
$$;

create or replace function window_load(p_branch_id uuid, p_from timestamptz, p_to timestamptz)
returns table(operator_window_id uuid, open_seconds numeric, busy_seconds numeric, utilization numeric)
language sql stable as $$
    with bounds as (
        select wsi.operator_window_id, wsi.status,
               greatest(wsi.started_at, p_from) as s,
               least(coalesce(wsi.ended_at, p_to), p_to) as e
        from window_status_intervals wsi
        where wsi.branch_id = p_branch_id and wsi.started_at < p_to and coalesce(wsi.ended_at, p_to) > p_from
    ), open_time as (
        select operator_window_id, sum(extract(epoch from (e-s))) filter (where status = 'OPEN') open_seconds
        from bounds group by operator_window_id
    ), busy_time as (
        select t.operator_window_id,
               sum(extract(epoch from (
                   least(coalesce(t.completed_at, t.skipped_at, t.cancelled_at, p_to), b.e)
                   - greatest(t.called_at, b.s)
               ))) busy_seconds
        from tickets t join bounds b on b.operator_window_id = t.operator_window_id and b.status = 'OPEN'
        where t.branch_id = p_branch_id and t.called_at < b.e
          and coalesce(t.completed_at, t.skipped_at, t.cancelled_at, p_to) > b.s
        group by t.operator_window_id
    )
    select o.operator_window_id, round(coalesce(o.open_seconds,0),2), round(coalesce(b.busy_seconds,0),2),
           round(case when coalesce(o.open_seconds,0) = 0 then 0 else coalesce(b.busy_seconds,0) / o.open_seconds end,4)
    from open_time o left join busy_time b using(operator_window_id)
$$;

drop index if exists idx_tickets_next_waiting;

create index idx_tickets_client_created_at
    on tickets(client_profile_id, created_at desc) where client_profile_id is not null;
create index idx_tickets_branch_created_analytics
    on tickets(branch_id, created_at, service_id, status, operator_window_id);
create index idx_window_intervals_window_started
    on window_status_intervals(operator_window_id, started_at desc);
create index idx_window_intervals_branch_started
    on window_status_intervals(branch_id, started_at, ended_at);
create index idx_notifications_retry
    on notifications(next_attempt_at, created_at) where status in ('PENDING', 'FAILED');
create index idx_outbox_ready
    on outbox_events(available_at, created_at) where status in ('NEW', 'FAILED');
create index idx_audit_actor_created
    on audit_logs(actor_id, created_at desc) where actor_id is not null;
create index idx_audit_object_created
    on audit_logs(entity_type, entity_id, created_at desc);

