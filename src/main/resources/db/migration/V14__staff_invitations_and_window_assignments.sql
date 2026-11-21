create table staff_invitations (
    id uuid primary key default gen_random_uuid(),
    organization_id uuid not null references organizations(id) on delete cascade,
    branch_id uuid,
    email varchar(320) not null,
    role_id uuid not null references roles(id) on delete restrict,
    token_hash char(64) not null unique,
    expires_at timestamptz not null,
    accepted_at timestamptz,
    accepted_by uuid references users(id) on delete set null,
    revoked_at timestamptz,
    invited_by uuid references users(id) on delete set null,
    created_at timestamptz not null default now(),
    last_sent_at timestamptz not null default now(),
    constraint fk_staff_invitation_branch_organization
        foreign key (branch_id, organization_id) references branches(id, organization_id),
    constraint chk_staff_invitation_expiry check (expires_at > created_at),
    constraint chk_staff_invitation_end check (accepted_at is null or revoked_at is null)
);

create unique index uq_staff_pending_invitation
    on staff_invitations(organization_id, lower(email))
    where accepted_at is null and revoked_at is null;

alter table organization_memberships
    add constraint uq_membership_id_branch unique (id, branch_id);

create table operator_window_assignments (
    id uuid primary key default gen_random_uuid(),
    membership_id uuid not null,
    branch_id uuid not null,
    operator_window_id uuid not null,
    assigned_by uuid references users(id) on delete set null,
    assigned_at timestamptz not null default now(),
    revoked_by uuid references users(id) on delete set null,
    revoked_at timestamptz,
    constraint fk_assignment_membership_branch
        foreign key (membership_id, branch_id) references organization_memberships(id, branch_id),
    constraint fk_assignment_window_branch
        foreign key (operator_window_id, branch_id) references operator_windows(id, branch_id),
    constraint chk_assignment_revocation check (revoked_at is null or revoked_at >= assigned_at)
);

create unique index uq_window_active_operator
    on operator_window_assignments(operator_window_id) where revoked_at is null;
