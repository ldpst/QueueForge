package com.ldpst.queueforge.organization.repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.stereotype.Repository;

import com.ldpst.queueforge.organization.model.StaffInvitationView;
import com.ldpst.queueforge.organization.model.StaffMembershipView;
import com.ldpst.queueforge.organization.model.WindowOperatorView;
import com.ldpst.queueforge.organization.model.AssignedWindowView;

@Repository
public class StaffRepository {
    public record Invitation(UUID id, UUID organizationId, UUID branchId, String email, String role,
                             Instant expiresAt, Instant acceptedAt, Instant revokedAt, Instant lastSentAt) {
        public StaffInvitationView view() {
            String status = acceptedAt != null ? "ACCEPTED" : revokedAt != null ? "REVOKED"
                    : !expiresAt.isAfter(Instant.now()) ? "EXPIRED" : "PENDING";
            return new StaffInvitationView(id, email, role, branchId, expiresAt, status);
        }
    }

    private final JdbcTemplate jdbc;

    public StaffRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public UUID createInvitation(UUID actor, UUID organizationId, UUID branchId,
                                 String email, String role, String hash) {
        return jdbc.queryForObject("""
                insert into staff_invitations(organization_id,branch_id,email,role_id,token_hash,
                                              expires_at,invited_by)
                select ?,?,?,r.id,?,now()+interval '7 days',? from roles r where r.code=?
                returning id
                """, UUID.class, organizationId, branchId, email, hash, actor, role);
    }

    public long countAssignedWindows(UUID actor) {
        return jdbc.queryForObject("""
                select count(*) from operator_window_assignments a
                join organization_memberships m on m.id=a.membership_id
                join roles r on r.id=m.role_id and r.code='OPERATOR'
                join users u on u.id=m.user_id and u.status='ACTIVE'
                join organizations o on o.id=m.organization_id and o.status='ACTIVE'
                join branches b on b.id=a.branch_id and b.status='ACTIVE'
                join operator_windows w on w.id=a.operator_window_id and w.branch_id=b.id
                where m.user_id=? and m.branch_id=b.id and a.revoked_at is null
                  and m.status='ACTIVE' and m.valid_from<=now()
                  and (m.valid_to is null or m.valid_to>now())
                """, Long.class, actor);
    }

    public List<AssignedWindowView> assignedWindows(UUID actor, int limit, int offset) {
        return jdbc.query("""
                select w.id,w.number,w.name,w.status,o.id as organization_id,
                       o.name as organization_name,b.id as branch_id,b.name as branch_name,
                       b.timezone as branch_timezone,
                       coalesce((select array_agg(s.id order by lower(s.name),s.id)
                                 from operator_window_services ws
                                 join queue_services s on s.id=ws.service_id
                                 where ws.operator_window_id=w.id and s.branch_id=b.id
                                   and s.is_active), '{}'::uuid[]) as service_ids,
                       current_ticket.id as current_ticket_id,
                       current_ticket.ticket_number as current_ticket_number,
                       current_ticket.status as current_ticket_status
                from operator_window_assignments a
                join organization_memberships m on m.id=a.membership_id
                join roles r on r.id=m.role_id and r.code='OPERATOR'
                join users u on u.id=m.user_id and u.status='ACTIVE'
                join organizations o on o.id=m.organization_id and o.status='ACTIVE'
                join branches b on b.id=a.branch_id and b.status='ACTIVE'
                join operator_windows w on w.id=a.operator_window_id and w.branch_id=b.id
                left join lateral (
                    select t.id,t.ticket_number,t.status from tickets t
                    where t.operator_window_id=w.id and t.status in ('CALLED','IN_SERVICE')
                    order by t.called_at desc,t.id desc limit 1
                ) current_ticket on true
                where m.user_id=? and m.branch_id=b.id and a.revoked_at is null
                  and m.status='ACTIVE' and m.valid_from<=now()
                  and (m.valid_to is null or m.valid_to>now())
                order by lower(o.name),o.id,lower(b.name),b.id,w.number,w.id
                limit ? offset ?
                """, (rs, row) -> new AssignedWindowView(
                rs.getObject("id", UUID.class), rs.getInt("number"), rs.getString("name"),
                rs.getString("status"), rs.getObject("organization_id", UUID.class),
                rs.getString("organization_name"), rs.getObject("branch_id", UUID.class),
                rs.getString("branch_name"), rs.getString("branch_timezone"),
                List.of((UUID[]) rs.getArray("service_ids").getArray()),
                rs.getObject("current_ticket_id", UUID.class), rs.getString("current_ticket_number"),
                rs.getString("current_ticket_status")), actor, limit, offset);
    }

    public long countInvitations(UUID organizationId) {
        return jdbc.queryForObject("select count(*) from staff_invitations where organization_id=?",
                Long.class, organizationId);
    }

    public List<StaffInvitationView> invitations(UUID organizationId, int limit, int offset) {
        return jdbc.query("""
                select i.id,i.organization_id,i.branch_id,i.email,r.code as role,i.expires_at,
                       i.accepted_at,i.revoked_at,i.last_sent_at
                from staff_invitations i join roles r on r.id=i.role_id
                where i.organization_id=? order by i.created_at desc,i.id desc limit ? offset ?
                """, (rs, row) -> invitation(rs).view(), organizationId, limit, offset);
    }

    public Invitation invitation(UUID organizationId, UUID invitationId, boolean lock) {
        String sql = """
                select i.id,i.organization_id,i.branch_id,i.email,r.code as role,i.expires_at,
                       i.accepted_at,i.revoked_at,i.last_sent_at
                from staff_invitations i join roles r on r.id=i.role_id
                where i.organization_id=? and i.id=?
                """ + (lock ? " for update of i" : "");
        return jdbc.query(sql, rs -> rs.next() ? invitation(rs) : null, organizationId, invitationId);
    }

    public Invitation invitationByHash(String hash) {
        return jdbc.query("""
                select i.id,i.organization_id,i.branch_id,i.email,r.code as role,i.expires_at,
                       i.accepted_at,i.revoked_at,i.last_sent_at
                from staff_invitations i join roles r on r.id=i.role_id
                join organizations o on o.id=i.organization_id and o.status='ACTIVE'
                where i.token_hash=? for update of i
                """, rs -> rs.next() ? invitation(rs) : null, hash);
    }

    public void rotateInvitation(UUID invitationId, String hash) {
        jdbc.update("""
                update staff_invitations set token_hash=?,expires_at=now()+interval '7 days',last_sent_at=now()
                where id=?
                """, hash, invitationId);
    }

    public void revokeInvitation(UUID invitationId) {
        jdbc.update("update staff_invitations set revoked_at=now() where id=?", invitationId);
    }

    public void acceptInvitation(UUID invitationId, UUID userId) {
        jdbc.update("update staff_invitations set accepted_at=now(),accepted_by=? where id=?", userId, invitationId);
    }

    public UUID createMembership(UUID userId, Invitation invitation) {
        return jdbc.queryForObject("""
                insert into organization_memberships(user_id,organization_id,branch_id,role_id,status)
                select ?,i.organization_id,i.branch_id,i.role_id,'ACTIVE'
                from staff_invitations i where i.id=? returning id
                """, UUID.class, userId, invitation.id());
    }

    public void grantRole(UUID userId, String role) {
        jdbc.update("""
                insert into user_roles(user_id,role_id)
                select ?,id from roles where code=? on conflict do nothing
                """, userId, role);
    }

    public boolean hasOperatorAccess(UUID userId, UUID organizationId, UUID branchId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from organization_memberships m join roles r on r.id=m.role_id
                where m.user_id=? and m.organization_id=? and m.branch_id=? and r.code='OPERATOR'
                  and m.status in ('ACTIVE','SUSPENDED') and (m.valid_to is null or m.valid_to>now()))
                """, Boolean.class, userId, organizationId, branchId));
    }

    public UUID createOperator(UUID userId, UUID organizationId, UUID branchId) {
        return jdbc.queryForObject("""
                insert into organization_memberships(user_id,organization_id,branch_id,role_id,status)
                select ?,?,?,id,'ACTIVE' from roles where code='OPERATOR' returning id
                """, UUID.class, userId, organizationId, branchId);
    }

    public void removeUnusedRole(UUID userId, String role) {
        jdbc.update("""
                delete from user_roles ur using roles r
                where ur.user_id=? and ur.role_id=r.id and r.code=?
                  and not exists (
                      select 1 from organization_memberships m
                      where m.user_id=ur.user_id and m.role_id=r.id and m.status='ACTIVE'
                        and m.valid_from<=now() and (m.valid_to is null or m.valid_to>now())
                  )
                """, userId, role);
    }

    public long countMemberships(UUID organizationId) {
        return jdbc.queryForObject("select count(*) from organization_memberships where organization_id=?",
                Long.class, organizationId);
    }

    public List<StaffMembershipView> memberships(UUID organizationId, int limit, int offset) {
        return jdbc.query("""
                select m.id,m.user_id,m.organization_id,m.branch_id,r.code as role,m.status,
                       m.valid_from,m.valid_to,u.email,u.display_name
                from organization_memberships m left join roles r on r.id=m.role_id
                join users u on u.id=m.user_id
                where m.organization_id=? order by m.created_at desc,m.id desc limit ? offset ?
                """, (rs, row) -> membership(rs), organizationId, limit, offset);
    }

    public StaffMembershipView membership(UUID organizationId, UUID membershipId, boolean lock) {
        String sql = """
                select m.id,m.user_id,m.organization_id,m.branch_id,r.code as role,m.status,
                       m.valid_from,m.valid_to,u.email,u.display_name
                from organization_memberships m left join roles r on r.id=m.role_id
                join users u on u.id=m.user_id
                where m.organization_id=? and m.id=?
                """ + (lock ? " for update of m" : "");
        return jdbc.query(sql, rs -> rs.next() ? membership(rs) : null, organizationId, membershipId);
    }

    public void endMembership(UUID membershipId) {
        jdbc.update("""
                update organization_memberships
                set status='ENDED',valid_to=greatest(now(),valid_from+interval '1 microsecond')
                where id=?
                """, membershipId);
        jdbc.update("""
                update operator_window_assignments set revoked_at=now()
                where membership_id=? and revoked_at is null
                """, membershipId);
    }

    public boolean eligibleOperator(UUID organizationId, UUID branchId, UUID membershipId) {
        return jdbc.query("""
                select 1 from organization_memberships m
                join roles r on r.id=m.role_id and r.code='OPERATOR'
                join users u on u.id=m.user_id and u.status='ACTIVE'
                where m.id=? and m.organization_id=? and m.branch_id=?
                  and m.status='ACTIVE' and m.valid_from<=now()
                  and (m.valid_to is null or m.valid_to>now())
                for update of m
                """, (ResultSetExtractor<Boolean>) ResultSet::next, membershipId, organizationId, branchId);
    }

    public WindowOperatorView activeAssignment(UUID windowId) {
        return jdbc.query("""
                select a.id,a.membership_id,m.user_id,a.branch_id,a.operator_window_id,a.assigned_at
                from operator_window_assignments a join organization_memberships m on m.id=a.membership_id
                where a.operator_window_id=? and a.revoked_at is null
                """, rs -> rs.next() ? assignment(rs) : null, windowId);
    }

    public UUID assignWindow(UUID membershipId, UUID branchId, UUID windowId, UUID actor) {
        return jdbc.queryForObject("""
                insert into operator_window_assignments(membership_id,branch_id,operator_window_id,assigned_by)
                values (?,?,?,?) returning id
                """, UUID.class, membershipId, branchId, windowId, actor);
    }

    public void revokeAssignment(UUID assignmentId, UUID actor) {
        jdbc.update("""
                update operator_window_assignments set revoked_at=now(),revoked_by=?
                where id=? and revoked_at is null
                """, actor, assignmentId);
    }

    private Invitation invitation(ResultSet rs) throws SQLException {
        return new Invitation(rs.getObject("id", UUID.class), rs.getObject("organization_id", UUID.class),
                rs.getObject("branch_id", UUID.class), rs.getString("email"), rs.getString("role"),
                rs.getTimestamp("expires_at").toInstant(),
                instant(rs, "accepted_at"), instant(rs, "revoked_at"),
                rs.getTimestamp("last_sent_at").toInstant());
    }

    private StaffMembershipView membership(ResultSet rs) throws SQLException {
        return new StaffMembershipView(rs.getObject("id", UUID.class), rs.getObject("user_id", UUID.class),
                rs.getObject("organization_id", UUID.class), rs.getObject("branch_id", UUID.class),
                rs.getString("role"), rs.getString("status"), rs.getTimestamp("valid_from").toInstant(),
                instant(rs, "valid_to"), rs.getString("email"), rs.getString("display_name"));
    }

    private WindowOperatorView assignment(ResultSet rs) throws SQLException {
        return new WindowOperatorView(rs.getObject("id", UUID.class), rs.getObject("membership_id", UUID.class),
                rs.getObject("user_id", UUID.class), rs.getObject("branch_id", UUID.class),
                rs.getObject("operator_window_id", UUID.class), rs.getTimestamp("assigned_at").toInstant());
    }

    private Instant instant(ResultSet rs, String column) throws SQLException {
        var value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }
}
