package com.ldpst.queueforge.analytics.repository;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import com.ldpst.queueforge.analytics.model.EntityCount;
import com.ldpst.queueforge.analytics.model.LocalCount;

@Repository
public class ClientAnalyticsRepository {
    public record Base(long total, long completed, long cancelled,
                       BigDecimal averageWait, BigDecimal averageService) { }
    public record OtherStatuses(long waiting, long called, long inService, long skipped, long expired) { }
    public enum Dimension { ORGANIZATION, BRANCH, SERVICE }

    private final NamedParameterJdbcTemplate jdbc;

    public ClientAnalyticsRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public UUID profile(UUID userId) {
        return jdbc.query("select id from client_profiles where user_id=:userId",
                new MapSqlParameterSource("userId", userId), rs -> rs.next() ? rs.getObject(1, UUID.class) : null);
    }

    public Base base(UUID profileId, Instant from, Instant to) {
        return jdbc.query("""
                select * from client_statistics(cast(:profile as uuid),cast(:from as timestamptz),
                                                 cast(:to as timestamptz))
                """, params(profileId, from, to), rs -> {
                    rs.next();
                    return new Base(rs.getLong("total_tickets"), rs.getLong("completed_tickets"),
                            rs.getLong("cancelled_tickets"), rs.getBigDecimal("avg_wait_seconds"),
                            rs.getBigDecimal("avg_service_seconds"));
                });
    }

    public OtherStatuses otherStatuses(UUID profileId, Instant from, Instant to) {
        return jdbc.query("""
                select count(*) filter (where status='WAITING') as waiting,
                       count(*) filter (where status='CALLED') as called,
                       count(*) filter (where status='IN_SERVICE') as in_service,
                       count(*) filter (where status='SKIPPED') as skipped,
                       count(*) filter (where status='EXPIRED') as expired
                from tickets where client_profile_id=:profile and created_at>=:from and created_at<:to
                """, params(profileId, from, to), rs -> {
                    rs.next();
                    return new OtherStatuses(rs.getLong("waiting"), rs.getLong("called"),
                            rs.getLong("in_service"), rs.getLong("skipped"), rs.getLong("expired"));
                });
    }

    public long countDimension(UUID profileId, Instant from, Instant to, Dimension dimension) {
        String sql = "select count(*) from (" + dimensionSql(dimension) + ") groups";
        return jdbc.queryForObject(sql, params(profileId, from, to), Long.class);
    }

    public List<EntityCount> dimension(UUID profileId, Instant from, Instant to,
                                       Dimension dimension, int size, int offset) {
        var params = params(profileId, from, to).addValue("size", size).addValue("offset", offset);
        return jdbc.query("""
                select id,name,branch_id,branch_timezone,count from (
                """ + dimensionSql(dimension) + """
                ) groups order by count desc,lower(name),id limit :size offset :offset
                """, params, (rs, row) -> entity(rs));
    }

    public long countDays(UUID profileId, Instant from, Instant to) {
        return jdbc.queryForObject("select count(*) from (" + daysSql() + ") days",
                params(profileId, from, to), Long.class);
    }

    public List<LocalCount> days(UUID profileId, Instant from, Instant to, int size, int offset) {
        return jdbc.query("select * from (" + daysSql() + ") days "
                        + "order by local_date desc,branch_id limit :size offset :offset",
                params(profileId, from, to).addValue("size", size).addValue("offset", offset),
                (rs, row) -> new LocalCount(rs.getObject("branch_id", UUID.class),
                        rs.getString("branch_timezone"), rs.getObject("local_date", LocalDate.class),
                        null, rs.getLong("count")));
    }

    private String dimensionSql(Dimension dimension) {
        String keys = switch (dimension) {
            case ORGANIZATION -> "o.id as id,o.name as name,null::uuid as branch_id,null::text as branch_timezone";
            case BRANCH -> "b.id as id,b.name as name,b.id as branch_id,b.timezone as branch_timezone";
            case SERVICE -> "s.id as id,s.name as name,b.id as branch_id,b.timezone as branch_timezone";
        };
        return "select " + keys + ",count(*) as count from tickets t "
                + "join branches b on b.id=t.branch_id join organizations o on o.id=b.organization_id "
                + "join queue_services s on s.id=t.service_id "
                + "where t.client_profile_id=:profile and t.created_at>=:from and t.created_at<:to "
                + "group by 1,2,3,4";
    }

    private String daysSql() {
        return """
                select b.id as branch_id,b.timezone as branch_timezone,
                       (t.created_at at time zone b.timezone)::date as local_date,count(*) as count
                from tickets t join branches b on b.id=t.branch_id
                where t.client_profile_id=:profile and t.created_at>=:from and t.created_at<:to
                group by 1,2,3
                """;
    }

    private EntityCount entity(ResultSet rs) throws SQLException {
        return new EntityCount(rs.getObject("id", UUID.class), rs.getString("name"),
                rs.getObject("branch_id", UUID.class), rs.getString("branch_timezone"), rs.getLong("count"));
    }

    private MapSqlParameterSource params(UUID profileId, Instant from, Instant to) {
        return new MapSqlParameterSource("profile", profileId)
                .addValue("from", OffsetDateTime.ofInstant(from, ZoneOffset.UTC))
                .addValue("to", OffsetDateTime.ofInstant(to, ZoneOffset.UTC));
    }
}
