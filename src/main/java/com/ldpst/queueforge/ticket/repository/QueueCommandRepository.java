package com.ldpst.queueforge.ticket.repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.ldpst.queueforge.ticket.model.StoredTicket;

import static com.ldpst.queueforge.ticket.repository.StoredOperationException.Kind;

@Repository
public class QueueCommandRepository {
    private final NamedParameterJdbcTemplate jdbc;

    public QueueCommandRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void setActor(UUID userId) {
        requireTransaction();
        jdbc.queryForObject("select set_config('queueforge.user_id', :userId, true)",
                new MapSqlParameterSource("userId", userId.toString()), String.class);
    }

    public StoredTicket issueTicket(UUID branchId, UUID serviceId, int priority, UUID clientProfileId, Instant now) {
        var params = at(now).addValue("branchId", branchId).addValue("serviceId", serviceId)
                .addValue("priority", priority).addValue("clientProfileId", clientProfileId);
        return query("issue_ticket", """
                with result as materialized (
                    select issue_ticket(cast(:branchId as uuid), cast(:serviceId as uuid),
                        :priority, cast(:clientProfileId as uuid), cast(:now as timestamptz)) as ticket
                ) select (ticket).* from result
                """, params);
    }

    public StoredTicket callNextTicket(UUID windowId, UUID serviceId, Instant now) {
        var params = at(now).addValue("windowId", windowId).addValue("serviceId", serviceId);
        return query("call_next_ticket", """
                with result as materialized (
                    select call_next_ticket(cast(:windowId as uuid), cast(:serviceId as uuid),
                        cast(:now as timestamptz)) as ticket
                ) select (ticket).* from result
                """, params);
    }

    public StoredTicket transitionTicket(UUID ticketId, String status, String reason, UUID actorId, Instant now) {
        var params = at(now).addValue("ticketId", ticketId).addValue("status", status)
                .addValue("reason", reason).addValue("actorId", actorId);
        return query("transition_ticket", """
                with result as materialized (
                    select transition_ticket(cast(:ticketId as uuid), cast(:status as varchar),
                        cast(:reason as varchar), cast(:actorId as uuid), cast(:now as timestamptz)) as ticket
                ) select (ticket).* from result
                """, params);
    }

    public StoredTicket cancelClientTicket(UUID ticketId, UUID userId, Instant now) {
        var params = at(now).addValue("ticketId", ticketId).addValue("userId", userId);
        return query("cancel_client_ticket", """
                with result as materialized (
                    select cancel_client_ticket(cast(:ticketId as uuid), cast(:userId as uuid),
                        cast(:now as timestamptz)) as ticket
                ) select (ticket).* from result
                """, params);
    }

    public StoredTicket ownedTicket(UUID ticketId, UUID userId) {
        return jdbc.query("""
                select t.* from tickets t join client_profiles cp on cp.id=t.client_profile_id
                where t.id=:ticketId and cp.user_id=:userId
                """, new MapSqlParameterSource("ticketId", ticketId).addValue("userId", userId),
                rs -> rs.next() ? map(rs) : null);
    }

    public void setOperatorWindowStatus(UUID windowId, String status, UUID membershipId, String reason, Instant now) {
        requireTransaction();
        var params = at(now).addValue("windowId", windowId).addValue("status", status)
                .addValue("membershipId", membershipId).addValue("reason", reason);
        try {
            jdbc.update("""
                    call set_operator_window_status(cast(:windowId as uuid), cast(:status as varchar),
                        cast(:membershipId as uuid), cast(:reason as varchar), cast(:now as timestamptz))
                    """, params);
        } catch (DataAccessException exception) {
            throw translate("set_operator_window_status", exception);
        }
    }

    private StoredTicket query(String operation, String sql, MapSqlParameterSource params) {
        requireTransaction();
        try {
            return jdbc.queryForObject(sql, params, (rs, rowNum) -> map(rs));
        } catch (DataAccessException exception) {
            throw translate(operation, exception);
        }
    }

    private MapSqlParameterSource at(Instant now) {
        return new MapSqlParameterSource("now", OffsetDateTime.ofInstant(now, ZoneOffset.UTC));
    }

    private void requireTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Queue command requires an active transaction");
        }
    }

    private RuntimeException translate(String operation, DataAccessException exception) {
        for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sql) {
                Kind kind = switch (sql.getSQLState()) {
                    case "P0002" -> operation.equals("call_next_ticket") ? Kind.EMPTY_QUEUE : Kind.NOT_FOUND;
                    case "42501" -> Kind.FORBIDDEN;
                    case "23505" -> Kind.CONFLICT;
                    case "23503", "23514" -> Kind.INVALID;
                    default -> null;
                };
                if (kind != null) return new StoredOperationException(kind, operation, exception);
            }
        }
        return exception;
    }

    private StoredTicket map(ResultSet rs) throws SQLException {
        return new StoredTicket(
                rs.getObject("id", UUID.class), rs.getObject("branch_id", UUID.class),
                rs.getObject("service_id", UUID.class), rs.getObject("client_profile_id", UUID.class),
                rs.getObject("operator_window_id", UUID.class), rs.getDate("business_date").toLocalDate(),
                rs.getString("ticket_number"), rs.getInt("sequence_number"), rs.getString("status"),
                rs.getInt("priority"), instant(rs, "created_at"), instant(rs, "called_at"),
                instant(rs, "service_started_at"), instant(rs, "completed_at"),
                instant(rs, "skipped_at"), instant(rs, "cancelled_at"), instant(rs, "expired_at"));
    }

    private Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }
}
