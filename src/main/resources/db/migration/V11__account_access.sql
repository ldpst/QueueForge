-- P2.1: account sessions remain in servlet memory; version revokes them after account changes.
alter table users
    add column last_login_at timestamptz,
    add column auth_version bigint not null default 0;

create table login_rate_limits (
    email_key char(64) primary key,
    failed_attempts integer not null default 0,
    locked_until timestamptz,
    updated_at timestamptz not null default now(),
    constraint chk_login_failed_attempts check (failed_attempts >= 0)
);

insert into roles(id, code, name) values
    ('10000000-0000-0000-0000-000000000004', 'CLIENT', 'Клиент'),
    ('10000000-0000-0000-0000-000000000003', 'OPERATOR', 'Оператор'),
    ('10000000-0000-0000-0000-000000000002', 'ORG_ADMIN', 'Администратор организации'),
    ('10000000-0000-0000-0000-000000000001', 'SYSTEM_ADMIN', 'Системный администратор')
on conflict (code) do nothing;
