alter table notifications
    add column source_event_id uuid references outbox_events(id) on delete set null,
    add column lease_token uuid,
    add column lease_started_at timestamptz,
    add column lease_until timestamptz;

create unique index uq_notification_source_channel
    on notifications(source_event_id, channel) where source_event_id is not null;

create unique index uq_queue_advanced_once
    on outbox_events(aggregate_id)
    where aggregate_type='Ticket' and event_type='QUEUE_ADVANCED';

create index idx_notification_ready
    on notifications(coalesce(next_attempt_at,scheduled_at),created_at)
    where status='PENDING';

create index idx_notification_lease
    on notifications(lease_until) where status='SENDING';

create table notification_attempts (
    id uuid primary key default gen_random_uuid(),
    notification_id uuid not null references notifications(id) on delete cascade,
    attempt_no integer not null check (attempt_no > 0),
    outcome varchar(16) not null check (outcome in ('SENT','RETRY','FAILED','CANCELLED')),
    error_code varchar(64),
    provider_message_id varchar(128),
    started_at timestamptz not null,
    finished_at timestamptz not null default now(),
    unique(notification_id,attempt_no)
);
