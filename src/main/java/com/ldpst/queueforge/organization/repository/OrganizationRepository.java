package com.ldpst.queueforge.organization.repository;

import java.util.UUID;
import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import com.ldpst.queueforge.organization.model.OrganizationView;

@Repository
public class OrganizationRepository {
    public record EditableProfile(UUID membershipId, String name, String description) {
    }

    private final JdbcTemplate jdbc;

    public OrganizationRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public boolean canCreate(UUID userId) {
        return jdbc.query("""
                select u.status='ACTIVE' and u.email_verified_at is not null and exists (
                    select 1 from user_roles ur join roles r on r.id=ur.role_id
                    where ur.user_id=u.id and r.code='CLIENT'
                )
                from users u where u.id=? for update
                """, rs -> rs.next() && rs.getBoolean(1), userId);
    }

    public UUID insert(String name, String description) {
        return jdbc.queryForObject("""
                insert into organizations(name,description,status,created_at,updated_at)
                values (?,?,'ACTIVE',now(),now()) returning id
                """, UUID.class, name, description);
    }

    public void assignAdministrator(UUID userId, UUID organizationId) {
        int added = jdbc.update("""
                insert into organization_memberships(user_id,organization_id,role_id,status,valid_from,created_at)
                select ?,?,r.id,'ACTIVE',now(),now() from roles r where r.code='ORG_ADMIN'
                """, userId, organizationId);
        if (added != 1) throw new IllegalStateException("ORG_ADMIN role is missing");
        jdbc.update("""
                insert into user_roles(user_id,role_id)
                select ?,r.id from roles r where r.code='ORG_ADMIN'
                on conflict do nothing
                """, userId);
    }

    public void auditCreation(UUID userId, UUID organizationId) {
        jdbc.update("""
                insert into audit_logs(actor_id,action,entity_type,entity_id,organization_id,created_at)
                values (?,'ORGANIZATION_CREATED','ORGANIZATION',?,?,now())
                """, userId, organizationId, organizationId);
    }

    public EditableProfile lockEditable(UUID userId, UUID organizationId) {
        return jdbc.query("""
                select m.id as membership_id,o.name,o.description from organizations o
                join organization_memberships m on m.organization_id=o.id
                join roles r on r.id=m.role_id and r.code='ORG_ADMIN'
                join users u on u.id=m.user_id and u.status='ACTIVE'
                where o.id=? and o.status='ACTIVE' and m.user_id=? and m.branch_id is null
                  and m.status='ACTIVE' and m.valid_from<=now()
                  and (m.valid_to is null or m.valid_to>now())
                for update of o,m
                """, rs -> rs.next() ? new EditableProfile(
                rs.getObject("membership_id", UUID.class), rs.getString("name"), rs.getString("description")) : null,
                organizationId, userId);
    }

    public void updateProfile(UUID organizationId, String name, String description) {
        jdbc.update("""
                update organizations set name=?,description=?,updated_at=now() where id=?
                """, name, description, organizationId);
    }

    public void auditProfileChange(UUID userId, UUID organizationId, EditableProfile previous,
                                   String name, String description) {
        jdbc.update("""
                insert into audit_logs(actor_id,action,entity_type,entity_id,organization_id,
                                       old_data,new_data,created_at)
                values (?,'ORGANIZATION_PROFILE_UPDATED','ORGANIZATION',?,?,
                        jsonb_build_object('name',cast(? as text),'description',cast(? as text)),
                        jsonb_build_object('name',cast(? as text),'description',cast(? as text)),now())
                """, userId, organizationId, organizationId,
                previous.name(), previous.description(), name, description);
    }

    public OrganizationView findForAdministrator(UUID userId, UUID organizationId) {
        return jdbc.query("""
                select o.id,o.name,o.description,o.status,
                       exists (
                           select 1 from branches b
                           join queue_services s on s.branch_id=b.id and s.is_active
                           join operator_windows w on w.branch_id=b.id
                           join operator_window_services ows
                             on ows.operator_window_id=w.id and ows.service_id=s.id
                           where b.organization_id=o.id and b.status='ACTIVE'
                       ) as ready
                from organizations o
                join organization_memberships m on m.organization_id=o.id
                join roles r on r.id=m.role_id and r.code='ORG_ADMIN'
                join users u on u.id=m.user_id and u.status='ACTIVE'
                where o.id=? and m.user_id=? and m.branch_id is null
                  and m.status='ACTIVE' and m.valid_from<=now()
                  and (m.valid_to is null or m.valid_to>now())
                """, rs -> rs.next() ? new OrganizationView(
                rs.getObject("id", UUID.class), rs.getString("name"),
                rs.getString("description"), rs.getString("status"), rs.getBoolean("ready")) : null,
                organizationId, userId);
    }

    public long countForAdministrator(UUID userId) {
        return jdbc.queryForObject("""
                select count(*) from organizations o where exists (
                    select 1 from organization_memberships m
                    join roles r on r.id=m.role_id and r.code='ORG_ADMIN'
                    join users u on u.id=m.user_id and u.status='ACTIVE'
                    where m.organization_id=o.id and m.user_id=? and m.branch_id is null
                      and m.status='ACTIVE' and m.valid_from<=now()
                      and (m.valid_to is null or m.valid_to>now())
                )
                """, Long.class, userId);
    }

    public List<OrganizationView> listForAdministrator(UUID userId, int limit, int offset) {
        return jdbc.query("""
                select o.id,o.name,o.description,o.status,
                       exists (
                           select 1 from branches b
                           join queue_services s on s.branch_id=b.id and s.is_active
                           join operator_windows w on w.branch_id=b.id
                           join operator_window_services ows
                             on ows.operator_window_id=w.id and ows.service_id=s.id
                           where b.organization_id=o.id and b.status='ACTIVE'
                       ) as ready
                from organizations o where exists (
                    select 1 from organization_memberships m
                    join roles r on r.id=m.role_id and r.code='ORG_ADMIN'
                    join users u on u.id=m.user_id and u.status='ACTIVE'
                    where m.organization_id=o.id and m.user_id=? and m.branch_id is null
                      and m.status='ACTIVE' and m.valid_from<=now()
                      and (m.valid_to is null or m.valid_to>now())
                )
                order by lower(o.name),o.id limit ? offset ?
                """, (rs, row) -> new OrganizationView(rs.getObject("id", UUID.class),
                rs.getString("name"), rs.getString("description"), rs.getString("status"),
                rs.getBoolean("ready")), userId, limit, offset);
    }
}
