-- Stage 2 domain extension. Existing V1-V7 migrations remain immutable.

create table users (
    id uuid primary key default gen_random_uuid(),
    email varchar(320) not null,
    password_hash varchar(255),
    display_name varchar(255) not null,
    status varchar(32) not null default 'ACTIVE',
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now(),
    constraint chk_users_status check (status in ('ACTIVE', 'BLOCKED', 'DISABLED'))
);

create unique index uq_users_email_lower on users (lower(email));

create table roles (
    id uuid primary key default gen_random_uuid(),
    code varchar(64) not null unique,
    name varchar(255) not null,
    description text
);

create table user_roles (
    user_id uuid not null references users(id) on delete cascade,
    role_id uuid not null references roles(id) on delete restrict,
    granted_at timestamptz not null default now(),
    primary key (user_id, role_id)
);

create table organization_memberships (
    id uuid primary key default gen_random_uuid(),
    user_id uuid not null references users(id) on delete cascade,
    organization_id uuid not null references organizations(id) on delete cascade,
    branch_id uuid,
    position_name varchar(255),
    status varchar(32) not null default 'ACTIVE',
    valid_from timestamptz not null default now(),
    valid_to timestamptz,
    created_at timestamptz not null default now(),
    constraint chk_membership_status check (status in ('ACTIVE', 'SUSPENDED', 'ENDED')),
    constraint chk_membership_validity check (valid_to is null or valid_to > valid_from)
);

create table client_profiles (
    id uuid primary key default gen_random_uuid(),
    user_id uuid unique references users(id) on delete set null,
    external_ref varchar(128),
    full_name varchar(255),
    phone varchar(32),
    email varchar(320),
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now(),
    constraint chk_client_contact check (user_id is not null or phone is not null or email is not null or external_ref is not null)
);

create unique index uq_client_profiles_external_ref
    on client_profiles(external_ref) where external_ref is not null;

alter table tickets
    add column client_profile_id uuid references client_profiles(id) on delete set null;

create table window_status_intervals (
    id uuid primary key default gen_random_uuid(),
    operator_window_id uuid not null references operator_windows(id) on delete cascade,
    branch_id uuid not null references branches(id) on delete cascade,
    status varchar(32) not null,
    started_at timestamptz not null,
    ended_at timestamptz,
    changed_by_membership_id uuid references organization_memberships(id) on delete set null,
    reason varchar(500),
    constraint chk_window_interval_status check (status in ('OPEN', 'PAUSED', 'CLOSED')),
    constraint chk_window_interval_bounds check (ended_at is null or ended_at > started_at)
);

create unique index uq_window_status_intervals_open
    on window_status_intervals(operator_window_id) where ended_at is null;

create table notification_preferences (
    id uuid primary key default gen_random_uuid(),
    client_profile_id uuid not null references client_profiles(id) on delete cascade,
    organization_id uuid references organizations(id) on delete cascade,
    channel varchar(32) not null,
    enabled boolean not null default true,
    events varchar(64)[] not null default array['TICKET_CALLED']::varchar[],
    quiet_hours_start time,
    quiet_hours_end time,
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now(),
    constraint chk_notification_preference_channel check (channel in ('EMAIL', 'SMS', 'TELEGRAM', 'PUSH')),
    constraint chk_quiet_hours_pair check ((quiet_hours_start is null) = (quiet_hours_end is null))
);

create unique index uq_notification_preferences_scope
    on notification_preferences(client_profile_id, coalesce(organization_id, '00000000-0000-0000-0000-000000000000'::uuid), channel);

create table telegram_bindings (
    id uuid primary key default gen_random_uuid(),
    client_profile_id uuid not null unique references client_profiles(id) on delete cascade,
    telegram_chat_id bigint not null unique,
    telegram_username varchar(64),
    verification_status varchar(32) not null default 'PENDING',
    verified_at timestamptz,
    created_at timestamptz not null default now(),
    constraint chk_telegram_binding_status check (verification_status in ('PENDING', 'VERIFIED', 'REVOKED')),
    constraint chk_telegram_verified_at check (
        (verification_status <> 'VERIFIED' or verified_at is not null)
        and (verification_status <> 'PENDING' or verified_at is null)
    )
);

create table notifications (
    id uuid primary key default gen_random_uuid(),
    organization_id uuid not null references organizations(id) on delete cascade,
    branch_id uuid not null references branches(id) on delete cascade,
    client_profile_id uuid not null references client_profiles(id) on delete cascade,
    ticket_id uuid references tickets(id) on delete cascade,
    channel varchar(32) not null,
    recipient varchar(320) not null,
    template_code varchar(64) not null,
    payload jsonb not null default '{}'::jsonb,
    status varchar(32) not null default 'PENDING',
    attempt_count integer not null default 0,
    scheduled_at timestamptz not null default now(),
    next_attempt_at timestamptz,
    sent_at timestamptz,
    last_error text,
    created_at timestamptz not null default now(),
    constraint chk_notifications_channel check (channel in ('EMAIL', 'SMS', 'TELEGRAM', 'PUSH')),
    constraint chk_notifications_status check (status in ('PENDING', 'SENDING', 'SENT', 'FAILED', 'CANCELLED')),
    constraint chk_notifications_attempt_count check (attempt_count >= 0),
    constraint chk_notifications_sent_at check ((status = 'SENT') = (sent_at is not null))
);

alter table audit_logs
    add column organization_id uuid references organizations(id) on delete set null,
    add column branch_id uuid references branches(id) on delete set null,
    add column old_data jsonb,
    add column new_data jsonb;

alter table outbox_events
    add column organization_id uuid references organizations(id) on delete set null,
    add column branch_id uuid references branches(id) on delete set null,
    add column available_at timestamptz not null default now();

alter table operator_window_services add column branch_id uuid;

update operator_window_services ows
set branch_id = ow.branch_id
from operator_windows ow
where ow.id = ows.operator_window_id;

alter table operator_window_services alter column branch_id set not null;

alter table branches add constraint uq_branches_id_organization unique (id, organization_id);
alter table queue_services add constraint uq_queue_services_id_branch unique (id, branch_id);
alter table operator_windows add constraint uq_operator_windows_id_branch unique (id, branch_id);
alter table tickets add constraint uq_tickets_id_branch unique (id, branch_id);

alter table organization_memberships
    add constraint fk_memberships_branch_organization
    foreign key (branch_id, organization_id) references branches(id, organization_id) on delete cascade;

alter table audit_logs
    add constraint fk_audit_actor foreign key (actor_id) references users(id) on delete set null,
    add constraint fk_audit_branch_organization
        foreign key (branch_id, organization_id) references branches(id, organization_id) on delete set null,
    add constraint chk_audit_branch_context check (branch_id is null or organization_id is not null);

alter table outbox_events
    add constraint fk_outbox_branch_organization
        foreign key (branch_id, organization_id) references branches(id, organization_id) on delete set null,
    add constraint chk_outbox_branch_context check (branch_id is null or organization_id is not null);

alter table ticket_number_counters
    add constraint fk_ticket_counters_service_branch
    foreign key (service_id, branch_id) references queue_services(id, branch_id) on delete cascade;

alter table tickets
    add constraint fk_tickets_service_branch
    foreign key (service_id, branch_id) references queue_services(id, branch_id) on delete restrict,
    add constraint fk_tickets_window_branch
    foreign key (operator_window_id, branch_id) references operator_windows(id, branch_id) on delete restrict;

alter table operator_window_services
    add constraint fk_window_services_window_branch
    foreign key (operator_window_id, branch_id) references operator_windows(id, branch_id) on delete cascade,
    add constraint fk_window_services_service_branch
    foreign key (service_id, branch_id) references queue_services(id, branch_id) on delete cascade;

alter table window_status_intervals
    add constraint fk_window_intervals_window_branch
    foreign key (operator_window_id, branch_id) references operator_windows(id, branch_id) on delete cascade;

alter table notifications
    add constraint fk_notifications_branch_organization
    foreign key (branch_id, organization_id) references branches(id, organization_id) on delete cascade,
    add constraint fk_notifications_ticket_branch
    foreign key (ticket_id, branch_id) references tickets(id, branch_id) on delete cascade;

create unique index uq_membership_user_org_all_branches
    on organization_memberships(user_id, organization_id)
    where branch_id is null and status <> 'ENDED';

create unique index uq_membership_user_org_branch
    on organization_memberships(user_id, organization_id, branch_id)
    where branch_id is not null and status <> 'ENDED';

