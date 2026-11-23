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
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.stereotype.Repository;

import com.ldpst.queueforge.analytics.model.EntityCount;
import com.ldpst.queueforge.analytics.model.LocalCount;
import com.ldpst.queueforge.analytics.model.StatusCounts;
import com.ldpst.queueforge.analytics.model.WindowLoadView;

@Repository
public class OrganizationAnalyticsRepository {
    public record Filter(UUID branchId, UUID serviceId, UUID windowId) { }
    public record Base(StatusCounts counts, BigDecimal averageWait, BigDecimal averageService) { }
    public record OtherMetrics(long distinctClients, BigDecimal medianWait, BigDecimal medianService) { }
    public enum Dimension { BRANCH, SERVICE }

    private static final String FUNCTION = "organization_analytics(cast(:organizationId as uuid),"
            + "cast(:from as timestamptz),cast(:to as timestamptz))";
    private final NamedParameterJdbcTemplate jdbc;

    public OrganizationAnalyticsRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public boolean administrator(UUID actor, UUID organizationId) {
        return Boolean.TRUE.equals(jdbc.query("""
                select 1 from organization_memberships m
                join roles r on r.id=m.role_id and r.code='ORG_ADMIN'
                join users u on u.id=m.user_id and u.status='ACTIVE'
                where m.user_id=:actor and m.organization_id=:organizationId
                  and m.branch_id is null and m.status='ACTIVE' and m.valid_from<=now()
                  and (m.valid_to is null or m.valid_to>now())
                """, new MapSqlParameterSource("actor", actor)
                .addValue("organizationId", organizationId), (ResultSetExtractor<Boolean>) rs -> rs.next()));
    }

    public boolean branchBelongs(UUID organizationId, UUID branchId) {
        return Boolean.TRUE.equals(jdbc.query("""
                select 1 from branches where organization_id=:organizationId and id=:branchId
                """, new MapSqlParameterSource("organizationId", organizationId).addValue("branchId", branchId),
                (ResultSetExtractor<Boolean>) rs -> rs.next()));
    }

    public UUID serviceBranch(UUID organizationId, UUID serviceId) {
        return jdbc.query("""
                select b.id from queue_services s join branches b on b.id=s.branch_id
                where b.organization_id=:organizationId and s.id=:serviceId
                """, new MapSqlParameterSource("organizationId", organizationId).addValue("serviceId", serviceId),
                rs -> rs.next() ? rs.getObject(1, UUID.class) : null);
    }

    public UUID windowBranch(UUID organizationId, UUID windowId) {
        return jdbc.query("""
                select b.id from operator_windows w join branches b on b.id=w.branch_id
                where b.organization_id=:organizationId and w.id=:windowId
                """, new MapSqlParameterSource("organizationId", organizationId).addValue("windowId", windowId),
                rs -> rs.next() ? rs.getObject(1, UUID.class) : null);
    }

    public Base base(UUID organizationId, Instant from, Instant to, Filter filter) {
        String sql = """
                with grouped as (select * from %s), samples as (
                    select t.branch_id,t.service_id,t.operator_window_id,t.status,
                           count(*) filter (where t.called_at is not null) as waits,
                           count(*) filter (where t.completed_at is not null
                                             and t.service_started_at is not null) as services
                    from tickets t join branches b on b.id=t.branch_id
                    where b.organization_id=:organizationId and t.created_at>=:from and t.created_at<:to
                """.formatted(FUNCTION) + clauses("t", filter) + """
                    group by t.branch_id,t.service_id,t.operator_window_id,t.status
                )
                select coalesce(sum(g.ticket_count),0) as total,
                       coalesce(sum(g.ticket_count) filter (where g.status='WAITING'),0) as waiting,
                       coalesce(sum(g.ticket_count) filter (where g.status='CALLED'),0) as called,
                       coalesce(sum(g.ticket_count) filter (where g.status='IN_SERVICE'),0) as in_service,
                       coalesce(sum(g.ticket_count) filter (where g.status='COMPLETED'),0) as completed,
                       coalesce(sum(g.ticket_count) filter (where g.status='SKIPPED'),0) as skipped,
                       coalesce(sum(g.ticket_count) filter (where g.status='CANCELLED'),0) as cancelled,
                       coalesce(sum(g.ticket_count) filter (where g.status='EXPIRED'),0) as expired,
                       round(sum(g.avg_wait_seconds * s.waits)/nullif(sum(s.waits),0),2) as average_wait,
                       round(sum(g.avg_service_seconds * s.services)/nullif(sum(s.services),0),2) as average_service
                from grouped g left join samples s on s.branch_id=g.branch_id
                    and s.service_id=g.service_id
                    and s.operator_window_id is not distinct from g.operator_window_id
                    and s.status=g.status
                where true
                """ + clauses("g", filter);
        return jdbc.query(sql, params(organizationId, from, to, filter), rs -> {
            rs.next();
            return new Base(counts(rs), rs.getBigDecimal("average_wait"),
                    rs.getBigDecimal("average_service"));
        });
    }

    public OtherMetrics otherMetrics(UUID organizationId, Instant from, Instant to, Filter filter) {
        String sql = """
                select count(distinct t.client_profile_id) as distinct_clients,
                       round((percentile_cont(0.5) within group
                           (order by extract(epoch from (t.called_at-t.created_at)))
                           filter (where t.called_at is not null))::numeric,2) as median_wait,
                       round((percentile_cont(0.5) within group
                           (order by extract(epoch from (t.completed_at-t.service_started_at)))
                           filter (where t.completed_at is not null and t.service_started_at is not null))::numeric,2)
                           as median_service
                from tickets t join branches b on b.id=t.branch_id
                where b.organization_id=:organizationId and t.created_at>=:from and t.created_at<:to
                """ + clauses("t", filter);
        return jdbc.query(sql, params(organizationId, from, to, filter), rs -> {
            rs.next();
            return new OtherMetrics(rs.getLong("distinct_clients"), rs.getBigDecimal("median_wait"),
                    rs.getBigDecimal("median_service"));
        });
    }

    public long countDimension(UUID organizationId, Instant from, Instant to, Filter filter, Dimension dimension) {
        return jdbc.queryForObject("select count(*) from (" + dimensionSql(filter, dimension) + ") groups",
                params(organizationId, from, to, filter), Long.class);
    }

    public List<EntityCount> dimension(UUID organizationId, Instant from, Instant to,
                                       Filter filter, Dimension dimension, int size, int offset) {
        return jdbc.query("select * from (" + dimensionSql(filter, dimension) + ") groups "
                        + "order by count desc,lower(name),id limit :size offset :offset",
                params(organizationId, from, to, filter).addValue("size", size).addValue("offset", offset),
                (rs, row) -> new EntityCount(rs.getObject("id", UUID.class), rs.getString("name"),
                        rs.getObject("branch_id", UUID.class), rs.getString("branch_timezone"),
                        rs.getLong("count")));
    }

    public long countPeaks(UUID organizationId, Instant from, Instant to, Filter filter, boolean hourly) {
        return jdbc.queryForObject("select count(*) from (" + peaksSql(filter, hourly) + ") peaks",
                params(organizationId, from, to, filter), Long.class);
    }

    public List<LocalCount> peaks(UUID organizationId, Instant from, Instant to,
                                  Filter filter, boolean hourly, int size, int offset) {
        return jdbc.query("select * from (" + peaksSql(filter, hourly) + ") peaks "
                        + "order by count desc,local_date desc,branch_id,hour limit :size offset :offset",
                params(organizationId, from, to, filter).addValue("size", size).addValue("offset", offset),
                (rs, row) -> new LocalCount(rs.getObject("branch_id", UUID.class),
                        rs.getString("branch_timezone"), rs.getObject("local_date", LocalDate.class),
                        rs.getObject("hour", Integer.class), rs.getLong("count")));
    }

    public long countWindows(UUID organizationId, Filter filter) {
        String sql = """
                select count(*) from operator_windows w join branches b on b.id=w.branch_id
                where b.organization_id=:organizationId
                """ + windowClauses(filter);
        return jdbc.queryForObject(sql, params(organizationId, Instant.EPOCH, Instant.EPOCH, filter), Long.class);
    }

    public List<WindowLoadView> windows(UUID organizationId, Instant from, Instant to,
                                        Filter filter, int size, int offset) {
        String sql = """
                with loads as (
                    select b.id as branch_id,b.timezone,w.id as window_id,w.number,
                           l.open_seconds,l.busy_seconds
                    from branches b cross join lateral window_load(b.id,:from,:to) l
                    join operator_windows w on w.id=l.operator_window_id
                    where b.organization_id=:organizationId
                """ + windowClauses(filter) + """
                ), report as (
                    select least(cast(:to as timestamptz),now()) as until
                ), service_busy as (
                    select t.operator_window_id,
                           sum(extract(epoch from (
                               least(coalesce(t.completed_at,r.until),coalesce(i.ended_at,r.until),r.until)
                               - greatest(t.service_started_at,i.started_at,:from)
                           ))) as seconds
                    from tickets t join window_status_intervals i
                      on i.operator_window_id=t.operator_window_id and i.status='OPEN'
                    cross join report r
                    where t.service_id=cast(:serviceId as uuid) and t.service_started_at is not null
                      and i.started_at<r.until and coalesce(i.ended_at,r.until)>:from
                      and t.service_started_at<least(coalesce(i.ended_at,r.until),r.until)
                      and coalesce(t.completed_at,r.until)>greatest(i.started_at,:from)
                    group by t.operator_window_id
                )
                select l.branch_id,l.timezone,l.window_id,l.number,l.open_seconds,
                       case when cast(:serviceId as uuid) is null then l.busy_seconds
                            else round(coalesce(sb.seconds,0),2) end as busy_seconds,
                       case when l.open_seconds>0 then round(
                           (case when cast(:serviceId as uuid) is null then l.busy_seconds
                                 else coalesce(sb.seconds,0) end)/l.open_seconds,4) end as utilization
                from loads l left join service_busy sb on sb.operator_window_id=l.window_id
                order by l.branch_id,l.number,l.window_id limit :size offset :offset
                """;
        return jdbc.query(sql, params(organizationId, from, to, filter)
                        .addValue("size", size).addValue("offset", offset),
                (rs, row) -> new WindowLoadView(rs.getObject("branch_id", UUID.class),
                        rs.getString("timezone"), rs.getObject("window_id", UUID.class), rs.getInt("number"),
                        rs.getBigDecimal("open_seconds"), rs.getBigDecimal("busy_seconds"),
                        rs.getBigDecimal("utilization")));
    }

    private String dimensionSql(Filter filter, Dimension dimension) {
        String projection = switch (dimension) {
            case BRANCH -> "b.id as id,b.name as name,b.id as branch_id,b.timezone as branch_timezone";
            case SERVICE -> "s.id as id,s.name as name,b.id as branch_id,b.timezone as branch_timezone";
        };
        return "select " + projection + ",sum(a.ticket_count) as count from " + FUNCTION + " a "
                + "join branches b on b.id=a.branch_id join queue_services s on s.id=a.service_id "
                + "where true " + clauses("a", filter) + "group by 1,2,3,4";
    }

    private String peaksSql(Filter filter, boolean hourly) {
        String hour = hourly ? "extract(hour from t.created_at at time zone b.timezone)::integer"
                : "null::integer";
        return "select b.id as branch_id,b.timezone as branch_timezone,"
                + "(t.created_at at time zone b.timezone)::date as local_date,"
                + hour + " as hour,count(*) as count from tickets t join branches b on b.id=t.branch_id "
                + "where b.organization_id=:organizationId and t.created_at>=:from and t.created_at<:to "
                + clauses("t", filter) + "group by 1,2,3,4";
    }

    private String clauses(String alias, Filter filter) {
        return (filter.branchId() == null ? "" : " and " + alias + ".branch_id=:branchId")
                + (filter.serviceId() == null ? "" : " and " + alias + ".service_id=:serviceId")
                + (filter.windowId() == null ? "" : " and " + alias + ".operator_window_id=:windowId") + " ";
    }

    private String windowClauses(Filter filter) {
        return (filter.branchId() == null ? "" : " and w.branch_id=:branchId")
                + (filter.windowId() == null ? "" : " and w.id=:windowId") + " ";
    }

    private StatusCounts counts(ResultSet rs) throws SQLException {
        return new StatusCounts(rs.getLong("total"), rs.getLong("waiting"), rs.getLong("called"),
                rs.getLong("in_service"), rs.getLong("completed"), rs.getLong("skipped"),
                rs.getLong("cancelled"), rs.getLong("expired"));
    }

    private MapSqlParameterSource params(UUID organizationId, Instant from, Instant to, Filter filter) {
        return new MapSqlParameterSource("organizationId", organizationId)
                .addValue("from", OffsetDateTime.ofInstant(from, ZoneOffset.UTC))
                .addValue("to", OffsetDateTime.ofInstant(to, ZoneOffset.UTC))
                .addValue("branchId", filter.branchId()).addValue("serviceId", filter.serviceId())
                .addValue("windowId", filter.windowId());
    }
}
