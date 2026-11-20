alter table users add column email_verified_at timestamptz;

create table account_tokens (
    id uuid primary key default gen_random_uuid(),
    user_id uuid not null references users(id) on delete cascade,
    purpose varchar(24) not null,
    token_hash char(64) not null unique,
    expires_at timestamptz not null,
    consumed_at timestamptz,
    created_at timestamptz not null default now(),
    constraint chk_account_token_purpose check (purpose in ('VERIFY_EMAIL', 'RESET_PASSWORD')),
    constraint chk_account_token_expiry check (expires_at > created_at)
);

create unique index uq_account_active_token
    on account_tokens(user_id, purpose) where consumed_at is null;
