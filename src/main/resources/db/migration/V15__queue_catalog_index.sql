create index idx_tickets_queue_catalog
    on tickets(branch_id, service_id, business_date, status);

create index idx_branches_catalog_page
    on branches(organization_id, lower(name), id);

create index idx_services_catalog_page
    on queue_services(branch_id, lower(name), id);

create index idx_staff_invitations_org_page
    on staff_invitations(organization_id, created_at desc, id desc);

create index idx_memberships_org_page
    on organization_memberships(organization_id, created_at desc, id desc);
