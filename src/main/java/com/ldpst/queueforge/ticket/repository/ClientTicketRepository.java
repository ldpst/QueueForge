package com.ldpst.queueforge.ticket.repository;

import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.stereotype.Repository;

@Repository
public class ClientTicketRepository {
    public record SavedRequest(String hash, UUID ticketId) { }

    private final JdbcTemplate jdbc;

    public ClientTicketRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public UUID clientProfile(UUID userId) {
        return jdbc.query("select id from client_profiles where user_id=?",
                rs -> rs.next() ? rs.getObject(1, UUID.class) : null, userId);
    }

    public boolean activeService(UUID branchId, UUID serviceId) {
        return jdbc.query("""
                select 1 from organizations o join branches b on b.organization_id=o.id
                join queue_services s on s.branch_id=b.id
                where b.id=? and s.id=? and o.status='ACTIVE' and b.status='ACTIVE' and s.is_active
                for share of o,b,s
                """, (ResultSetExtractor<Boolean>) rs -> rs.next(), branchId, serviceId);
    }

    public boolean acceptingService(UUID branchId, UUID serviceId) {
        return jdbc.query("""
                select 1 from operator_windows w
                join operator_window_services ws on ws.operator_window_id=w.id
                where w.branch_id=? and ws.service_id=? and w.status='OPEN'
                for share of w
                """, (ResultSetExtractor<Boolean>) rs -> rs.next(), branchId, serviceId);
    }

    public boolean claim(UUID userId, String key, String hash) {
        return jdbc.update("""
                insert into ticket_issue_requests(user_id,request_key,request_hash)
                values (?,?,?) on conflict do nothing
                """, userId, key, hash) == 1;
    }

    public SavedRequest saved(UUID userId, String key) {
        return jdbc.query("""
                select request_hash,ticket_id from ticket_issue_requests
                where user_id=? and request_key=?
                """, rs -> rs.next() ? new SavedRequest(rs.getString(1), rs.getObject(2, UUID.class)) : null,
                userId, key);
    }

    public void complete(UUID userId, String key, UUID ticketId) {
        jdbc.update("update ticket_issue_requests set ticket_id=? where user_id=? and request_key=?",
                ticketId, userId, key);
    }
}
