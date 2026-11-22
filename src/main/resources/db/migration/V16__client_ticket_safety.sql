create table ticket_issue_requests (
    user_id uuid not null references users(id) on delete cascade,
    request_key varchar(128) not null,
    request_hash char(64) not null,
    ticket_id uuid references tickets(id),
    created_at timestamptz not null default now(),
    primary key (user_id, request_key)
);

create index idx_tickets_client_active_scope
    on tickets(client_profile_id, branch_id, service_id)
    where client_profile_id is not null and status in ('WAITING', 'CALLED', 'IN_SERVICE');

create or replace function trg_one_active_client_ticket()
returns trigger language plpgsql as $$
begin
    if new.client_profile_id is null then return new; end if;
    perform pg_advisory_xact_lock(hashtextextended(
        new.client_profile_id::text || ':' || new.branch_id::text || ':' || new.service_id::text, 0));
    if exists (
        select 1 from tickets t
        where t.client_profile_id = new.client_profile_id and t.branch_id = new.branch_id
          and t.service_id = new.service_id
          and t.status in ('WAITING', 'CALLED', 'IN_SERVICE')
    ) then
        raise exception using errcode = '23505', message = 'Client already has an active ticket';
    end if;
    return new;
end $$;

create trigger one_active_client_ticket
before insert on tickets
for each row execute function trg_one_active_client_ticket();
