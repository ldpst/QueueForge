create index idx_audit_organization_created
    on audit_logs(organization_id, created_at desc, id desc)
    where organization_id is not null;

create index idx_audit_created_id
    on audit_logs(created_at desc, id desc);
