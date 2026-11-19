create or replace function trg_fill_window_service_branch()
returns trigger language plpgsql as $$
declare
    v_window_branch uuid;
    v_service_branch uuid;
begin
    select branch_id into v_window_branch from operator_windows where id = new.operator_window_id;
    select branch_id into v_service_branch from queue_services where id = new.service_id;
    if v_window_branch is null or v_service_branch is null then
        raise exception using errcode = '23503', message = 'Unknown window or service';
    end if;
    if v_window_branch <> v_service_branch then
        raise exception using errcode = '23514', message = 'Window and service must belong to the same branch';
    end if;
    new.branch_id := v_window_branch;
    return new;
end $$;

create trigger fill_window_service_branch
before insert or update of operator_window_id, service_id on operator_window_services
for each row execute function trg_fill_window_service_branch();

create or replace function trg_validate_ticket_lifecycle()
returns trigger language plpgsql as $$
begin
    if tg_op = 'INSERT' and new.status <> 'WAITING' then
        raise exception using errcode = '23514', message = 'New ticket must have WAITING status';
    end if;

    if tg_op = 'UPDATE' and new.status is distinct from old.status then
        if not (
            (old.status = 'WAITING' and new.status in ('CALLED', 'CANCELLED', 'EXPIRED')) or
            (old.status = 'CALLED' and new.status in ('IN_SERVICE', 'SKIPPED', 'CANCELLED')) or
            (old.status = 'IN_SERVICE' and new.status = 'COMPLETED')
        ) then
            raise exception using errcode = '23514',
                message = format('Illegal ticket transition %s -> %s', old.status, new.status);
        end if;
    end if;

    if new.status in ('CALLED', 'IN_SERVICE', 'COMPLETED', 'SKIPPED') and new.operator_window_id is null then
        raise exception using errcode = '23514', message = 'Active or served ticket requires an operator window';
    end if;
    if new.called_at is not null and new.called_at < new.created_at then
        raise exception using errcode = '23514', message = 'called_at cannot precede created_at';
    end if;
    if new.service_started_at is not null and (new.called_at is null or new.service_started_at < new.called_at) then
        raise exception using errcode = '23514', message = 'service_started_at must follow called_at';
    end if;
    if new.completed_at is not null and (new.service_started_at is null or new.completed_at < new.service_started_at) then
        raise exception using errcode = '23514', message = 'completed_at must follow service_started_at';
    end if;
    if new.status = 'CALLED' and new.called_at is null then
        raise exception using errcode = '23514', message = 'CALLED ticket requires called_at';
    elsif new.status = 'IN_SERVICE' and new.service_started_at is null then
        raise exception using errcode = '23514', message = 'IN_SERVICE ticket requires service_started_at';
    elsif new.status = 'COMPLETED' and new.completed_at is null then
        raise exception using errcode = '23514', message = 'COMPLETED ticket requires completed_at';
    elsif new.status = 'SKIPPED' and new.skipped_at is null then
        raise exception using errcode = '23514', message = 'SKIPPED ticket requires skipped_at';
    elsif new.status = 'CANCELLED' and new.cancelled_at is null then
        raise exception using errcode = '23514', message = 'CANCELLED ticket requires cancelled_at';
    elsif new.status = 'EXPIRED' and new.expired_at is null then
        raise exception using errcode = '23514', message = 'EXPIRED ticket requires expired_at';
    end if;
    return new;
end $$;

create trigger validate_ticket_lifecycle
before insert or update on tickets
for each row execute function trg_validate_ticket_lifecycle();

create or replace function trg_window_status_interval()
returns trigger language plpgsql as $$
declare
    v_actor uuid;
    v_changed_at timestamptz := coalesce(new.updated_at, now());
    v_current_started_at timestamptz;
begin
    if tg_op = 'UPDATE' and new.status is not distinct from old.status then
        return new;
    end if;
    if tg_op = 'UPDATE' and not (
        (old.status = 'CLOSED' and new.status = 'OPEN') or
        (old.status = 'OPEN' and new.status in ('PAUSED', 'CLOSED')) or
        (old.status = 'PAUSED' and new.status in ('OPEN', 'CLOSED'))
    ) then
        raise exception using errcode = '23514',
            message = format('Illegal operator window transition %s -> %s', old.status, new.status);
    end if;
    begin
        v_actor := nullif(current_setting('queueforge.membership_id', true), '')::uuid;
    exception when invalid_text_representation then
        v_actor := null;
    end;
    if tg_op = 'UPDATE' then
        select started_at into v_current_started_at
        from window_status_intervals
        where operator_window_id = new.id and ended_at is null
        for update;
        if v_current_started_at is not null then
            v_changed_at := greatest(v_changed_at, v_current_started_at + interval '1 microsecond');
        end if;
        update window_status_intervals
        set ended_at = v_changed_at
        where operator_window_id = new.id and ended_at is null;
    end if;
    insert into window_status_intervals(operator_window_id, branch_id, status, started_at, changed_by_membership_id)
    values (new.id, new.branch_id, new.status, v_changed_at, v_actor);
    return new;
end $$;

create trigger maintain_window_status_interval
after insert or update of status on operator_windows
for each row execute function trg_window_status_interval();

create or replace function trg_validate_telegram_notification()
returns trigger language plpgsql as $$
begin
    if new.channel = 'TELEGRAM' and not exists (
        select 1 from telegram_bindings tb
        where tb.client_profile_id = new.client_profile_id
          and tb.verification_status = 'VERIFIED'
          and tb.telegram_chat_id::text = new.recipient
    ) then
        raise exception using errcode = '23514', message = 'Telegram notification requires a verified binding';
    end if;
    return new;
end $$;

create trigger validate_telegram_notification
before insert or update of channel, recipient, client_profile_id on notifications
for each row execute function trg_validate_telegram_notification();

create or replace function trg_audit_critical_change()
returns trigger language plpgsql as $$
declare
    v_actor uuid;
    v_row jsonb;
    v_old jsonb;
    v_org uuid;
    v_branch uuid;
    v_entity_id uuid;
begin
    begin
        v_actor := nullif(current_setting('queueforge.user_id', true), '')::uuid;
    exception when invalid_text_representation then
        v_actor := null;
    end;
    v_row := case when tg_op = 'DELETE' then null else to_jsonb(new) end;
    v_old := case when tg_op = 'INSERT' then null else to_jsonb(old) end;
    v_entity_id := coalesce((v_row ->> 'id')::uuid, (v_old ->> 'id')::uuid);
    v_branch := coalesce((v_row ->> 'branch_id')::uuid, (v_old ->> 'branch_id')::uuid);
    if v_branch is not null then
        select organization_id into v_org from branches where id = v_branch;
    end if;
    insert into audit_logs(actor_id, organization_id, branch_id, action, entity_type, entity_id,
                           payload, old_data, new_data, created_at)
    values (v_actor, v_org, v_branch, tg_op, tg_table_name, v_entity_id,
            jsonb_build_object('source', 'database_trigger'), v_old, v_row, now());
    return coalesce(new, old);
end $$;

create trigger audit_ticket_changes
after insert or update or delete on tickets
for each row execute function trg_audit_critical_change();

create trigger audit_window_changes
after insert or update or delete on operator_windows
for each row execute function trg_audit_critical_change();

create or replace function trg_fill_outbox_context()
returns trigger language plpgsql as $$
begin
    if new.aggregate_type = 'Ticket' then
        select t.branch_id, b.organization_id
        into new.branch_id, new.organization_id
        from tickets t join branches b on b.id = t.branch_id
        where t.id = new.aggregate_id;
    end if;
    return new;
end $$;

create trigger fill_outbox_context
before insert or update of aggregate_type, aggregate_id on outbox_events
for each row execute function trg_fill_outbox_context();

