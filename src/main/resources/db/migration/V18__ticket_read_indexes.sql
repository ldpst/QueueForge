create index idx_tickets_client_status_page
    on tickets(client_profile_id, created_at desc, id desc) include (status)
    where client_profile_id is not null;

create index idx_tickets_board_waiting
    on tickets(branch_id, business_date, priority desc, created_at, id)
    where status = 'WAITING';

create index idx_tickets_completed_duration
    on tickets(service_id) include (service_started_at, completed_at)
    where status = 'COMPLETED' and service_started_at is not null;
