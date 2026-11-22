-- Keep the stage-2 command, limiting its candidate set to the branch's current day.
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
    if not exists (
        select 1 from branches b join organizations o on o.id = b.organization_id
        where b.id = v_window.branch_id and b.status = 'ACTIVE' and o.status = 'ACTIVE'
    ) then
        raise exception using errcode = '23514', message = 'Branch and organization must be ACTIVE';
    end if;
    if exists (
        select 1 from tickets
        where operator_window_id = p_operator_window_id and status in ('CALLED', 'IN_SERVICE')
    ) then
        raise exception using errcode = '23505', message = 'Operator window already has an active ticket';
    end if;

    select t.* into v_ticket
    from tickets t
    join branches b on b.id = t.branch_id
    join operator_window_services ows
      on ows.operator_window_id = p_operator_window_id and ows.service_id = t.service_id
    join queue_services qs on qs.id = t.service_id and qs.is_active
    where t.branch_id = v_window.branch_id and t.status = 'WAITING'
      and t.business_date = (p_now at time zone b.timezone)::date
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
