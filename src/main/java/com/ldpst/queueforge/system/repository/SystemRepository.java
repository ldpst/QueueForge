package com.ldpst.queueforge.system.repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import com.ldpst.queueforge.system.model.SystemOrganizationView;
import com.ldpst.queueforge.system.model.SystemMetricsView;
import com.ldpst.queueforge.system.model.SystemUserView;

@Repository
public class SystemRepository {
    public record UserStatus(UUID id, String status, boolean systemAdmin) { }
    public record OrganizationStatus(UUID id, String status) { }

    private final JdbcTemplate jdbc;

    public SystemRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public boolean systemAdministrator(UUID actor) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from users u join user_roles ur on ur.user_id=u.id
                    join roles r on r.id=ur.role_id and r.code='SYSTEM_ADMIN'
                    where u.id=? and u.status='ACTIVE')
                """, Boolean.class, actor));
    }

    public void lockSystemAdministrators() {
        jdbc.queryForList("""
                select u.id from users u join user_roles ur on ur.user_id=u.id
                join roles r on r.id=ur.role_id and r.code='SYSTEM_ADMIN'
                order by u.id for update of u
                """, UUID.class);
    }

    public int activeSystemAdministrators() {
        return jdbc.queryForObject("""
                select count(*) from users u join user_roles ur on ur.user_id=u.id
                join roles r on r.id=ur.role_id and r.code='SYSTEM_ADMIN'
                where u.status='ACTIVE'
                """, Integer.class);
    }

    public UserStatus lockUser(UUID id) {
        return jdbc.query("""
                select u.id,u.status,exists(select 1 from user_roles ur join roles r on r.id=ur.role_id
                    where ur.user_id=u.id and r.code='SYSTEM_ADMIN') as system_admin
                from users u where u.id=? for update of u
                """, rs -> rs.next() ? new UserStatus(rs.getObject(1, UUID.class),
                rs.getString(2), rs.getBoolean(3)) : null, id);
    }

    public void setUserStatus(UUID id, String status) {
        jdbc.update("update users set status=?,auth_version=auth_version+1,updated_at=now() where id=?", status, id);
    }

    public SystemUserView user(UUID id) {
        return jdbc.query("""
                select id,email,display_name,status,email_verified_at is not null,created_at
                from users where id=?
                """, rs -> rs.next() ? user(rs) : null, id);
    }

    public List<SystemUserView> users(String status, String q, int size, int offset) {
        return jdbc.query("""
                select id,email,display_name,status,email_verified_at is not null,created_at
                from users where (cast(? as varchar) is null or status=?)
                  and (?='' or position(? in lower(email))>0 or position(? in lower(display_name))>0)
                order by created_at desc,id desc limit ? offset ?
                """, (rs, row) -> user(rs), status, status, q, q, q, size, offset);
    }

    public long countUsers(String status, String q) {
        return jdbc.queryForObject("""
                select count(*) from users where (cast(? as varchar) is null or status=?)
                  and (?='' or position(? in lower(email))>0 or position(? in lower(display_name))>0)
                """, Long.class, status, status, q, q, q);
    }

    public OrganizationStatus lockOrganization(UUID id) {
        return jdbc.query("select id,status from organizations where id=? for update",
                rs -> rs.next() ? new OrganizationStatus(rs.getObject(1, UUID.class), rs.getString(2)) : null, id);
    }

    public void setOrganizationStatus(UUID id, String status) {
        jdbc.update("update organizations set status=?,updated_at=now() where id=?", status, id);
    }

    public SystemOrganizationView organization(UUID id) {
        return jdbc.query("select id,name,status,created_at from organizations where id=?",
                rs -> rs.next() ? organization(rs) : null, id);
    }

    public List<SystemOrganizationView> organizations(String status, String q, int size, int offset) {
        return jdbc.query("""
                select id,name,status,created_at from organizations
                where (cast(? as varchar) is null or status=?)
                  and (?='' or position(? in lower(name))>0)
                order by created_at desc,id desc limit ? offset ?
                """, (rs, row) -> organization(rs), status, status, q, q, size, offset);
    }

    public long countOrganizations(String status, String q) {
        return jdbc.queryForObject("""
                select count(*) from organizations where (cast(? as varchar) is null or status=?)
                  and (?='' or position(? in lower(name))>0)
                """, Long.class, status, status, q, q);
    }

    public void auditStatus(UUID actor, UUID organizationId, String action,
                            String entityType, UUID entityId, String oldStatus, String newStatus) {
        jdbc.update("""
                insert into audit_logs(actor_id,organization_id,action,entity_type,entity_id,
                                       old_data,new_data,created_at)
                values (?,?,?,?,?,jsonb_build_object('status',cast(? as text)),
                        jsonb_build_object('status',cast(? as text)),now())
                """, actor, organizationId, action, entityType, entityId, oldStatus, newStatus);
    }

    public SystemMetricsView metrics() {
        return jdbc.queryForObject("""
                select (select count(*) from outbox_events
                        where status in ('NEW','FAILED') and available_at<=now() and retry_count<3),
                       (select coalesce(extract(epoch from now()-min(created_at))::bigint,0)
                        from outbox_events
                        where status in ('NEW','FAILED') and available_at<=now() and retry_count<3),
                       (select count(*) from notifications where status='PENDING'),
                       (select count(*) from notifications where status='FAILED'),
                       (select count(*) from notification_attempts
                        where outcome in ('RETRY','FAILED') and finished_at>=now()-interval '1 hour'),
                       (select count(*) from tickets where status='WAITING')
                """, (rs, row) -> new SystemMetricsView(rs.getLong(1), rs.getLong(2),
                rs.getLong(3), rs.getLong(4), rs.getLong(5), rs.getLong(6)));
    }

    private SystemUserView user(ResultSet rs) throws SQLException {
        return new SystemUserView(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3),
                rs.getString(4), rs.getBoolean(5), rs.getTimestamp(6).toInstant());
    }

    private SystemOrganizationView organization(ResultSet rs) throws SQLException {
        return new SystemOrganizationView(rs.getObject(1, UUID.class), rs.getString(2),
                rs.getString(3), rs.getTimestamp(4).toInstant());
    }
}
