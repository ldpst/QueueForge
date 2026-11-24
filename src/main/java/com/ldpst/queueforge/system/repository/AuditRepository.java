package com.ldpst.queueforge.system.repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import com.ldpst.queueforge.system.model.AuditEntry;

@Repository
public class AuditRepository {
    public record Filter(Instant from, Instant to, UUID actorId, UUID organizationId,
                         UUID branchId, String action, String entityType) { }

    private static final String CONDITIONS = """
            from audit_logs a where (cast(:from as timestamptz) is null or a.created_at >= cast(:from as timestamptz))
              and (cast(:to as timestamptz) is null or a.created_at < cast(:to as timestamptz))
              and (cast(:actorId as uuid) is null or a.actor_id = cast(:actorId as uuid))
              and (cast(:organizationId as uuid) is null or a.organization_id = cast(:organizationId as uuid))
              and (cast(:branchId as uuid) is null or a.branch_id = cast(:branchId as uuid))
              and (cast(:action as varchar) is null or a.action = :action)
              and (cast(:entityType as varchar) is null or a.entity_type = :entityType)
            """;
    private static final String SAFE_JSON = " - 'password_hash' - 'token_hash' - 'recipient'"
            + " - 'telegram_chat_id' - 'email' - 'phone' - 'full_name' - 'external_ref'"
            + " - 'client_profile_id'";

    private final NamedParameterJdbcTemplate jdbc;

    public AuditRepository(NamedParameterJdbcTemplate jdbc) { this.jdbc = jdbc; }

    public List<AuditEntry> entries(Filter filter, int size, int offset) {
        var params = params(filter).addValue("size", size).addValue("offset", offset);
        String sql = "select a.id,a.actor_id,a.organization_id,a.branch_id,a.action,a.entity_type,"
                + "a.entity_id,(a.payload" + SAFE_JSON + ")::text,"
                + "(a.old_data" + SAFE_JSON + ")::text,"
                + "(a.new_data" + SAFE_JSON + ")::text,a.created_at "
                + CONDITIONS + " order by a.created_at desc,a.id desc limit :size offset :offset";
        return jdbc.query(sql, params, (rs, row) -> entry(rs));
    }

    public long count(Filter filter) {
        return jdbc.queryForObject("select count(*) " + CONDITIONS, params(filter), Long.class);
    }

    private MapSqlParameterSource params(Filter filter) {
        return new MapSqlParameterSource()
                .addValue("from", filter.from() == null ? null : filter.from().toString())
                .addValue("to", filter.to() == null ? null : filter.to().toString())
                .addValue("actorId", filter.actorId()).addValue("organizationId", filter.organizationId())
                .addValue("branchId", filter.branchId()).addValue("action", filter.action())
                .addValue("entityType", filter.entityType());
    }

    private AuditEntry entry(ResultSet rs) throws SQLException {
        return new AuditEntry(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
                rs.getObject(3, UUID.class), rs.getObject(4, UUID.class), rs.getString(5),
                rs.getString(6), rs.getObject(7, UUID.class), rs.getString(8), rs.getString(9),
                rs.getString(10), rs.getTimestamp(11).toInstant());
    }
}
