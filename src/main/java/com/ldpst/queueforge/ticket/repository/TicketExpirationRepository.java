package com.ldpst.queueforge.ticket.repository;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class TicketExpirationRepository {
    private final JdbcTemplate jdbc;

    public TicketExpirationRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<UUID> candidates(Instant now, int limit) {
        return jdbc.query("""
                select t.id from tickets t join branches b on b.id=t.branch_id
                where t.status='WAITING'
                  and t.business_date < (?::timestamptz at time zone b.timezone)::date
                order by t.business_date,t.id limit ?
                """, (rs, row) -> rs.getObject(1, UUID.class), at(now), limit);
    }

    public boolean lockExpired(UUID ticketId, Instant now) {
        return jdbc.query("""
                select 1 from tickets t join branches b on b.id=t.branch_id
                where t.id=? and t.status='WAITING'
                  and t.business_date < (?::timestamptz at time zone b.timezone)::date
                for update of t
                """, (org.springframework.jdbc.core.ResultSetExtractor<Boolean>) rs -> rs.next(),
                ticketId, at(now));
    }

    private OffsetDateTime at(Instant now) {
        return OffsetDateTime.ofInstant(now, ZoneOffset.UTC);
    }
}
