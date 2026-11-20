alter table organization_memberships
    add column role_id uuid references roles(id) on delete restrict;
