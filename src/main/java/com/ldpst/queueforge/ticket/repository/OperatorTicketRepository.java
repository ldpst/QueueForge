package com.ldpst.queueforge.ticket.repository;

import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.stereotype.Repository;

@Repository
public class OperatorTicketRepository {
    public record Access(UUID membershipId, UUID branchId) { }

    private final JdbcTemplate jdbc;

    public OperatorTicketRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Access access(UUID actor, UUID windowId) {
        return jdbc.query("""
                select a.membership_id,a.branch_id
                from operator_window_assignments a
                join organization_memberships m on m.id=a.membership_id
                join roles r on r.id=m.role_id and r.code='OPERATOR'
                join users u on u.id=m.user_id and u.status='ACTIVE'
                join organizations o on o.id=m.organization_id and o.status='ACTIVE'
                join branches b on b.id=a.branch_id and b.status='ACTIVE'
                where a.operator_window_id=? and m.user_id=? and a.revoked_at is null
                  and m.branch_id=a.branch_id and m.status='ACTIVE'
                  and m.valid_from<=now() and (m.valid_to is null or m.valid_to>now())
                for share of a,m,u,o,b
                """, rs -> rs.next() ? new Access(rs.getObject(1, UUID.class),
                rs.getObject(2, UUID.class)) : null, windowId, actor);
    }

    public boolean activeAssignedService(UUID windowId, UUID serviceId) {
        return jdbc.query("""
                select 1 from operator_window_services ws
                join queue_services s on s.id=ws.service_id and s.is_active
                where ws.operator_window_id=? and ws.service_id=?
                """, (ResultSetExtractor<Boolean>) rs -> rs.next(), windowId, serviceId);
    }

    public String lockTicketStatus(UUID windowId, UUID ticketId) {
        return jdbc.query("""
                select status from tickets where id=? and operator_window_id=? for update
                """, rs -> rs.next() ? rs.getString(1) : null, ticketId, windowId);
    }
}
