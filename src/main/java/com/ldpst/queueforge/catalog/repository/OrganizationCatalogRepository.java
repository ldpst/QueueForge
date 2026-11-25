package com.ldpst.queueforge.catalog.repository;

import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import com.ldpst.queueforge.catalog.model.OrganizationSummary;
import com.ldpst.queueforge.catalog.model.BranchSummary;
import com.ldpst.queueforge.catalog.model.ServiceSummary;
import com.ldpst.queueforge.catalog.model.QueueSnapshot;

@Repository
public class OrganizationCatalogRepository {
    public record QueueCapacity(long openWindows, long freeWindows, Integer durationMinutes) { }

    private final NamedParameterJdbcTemplate jdbc;

    public OrganizationCatalogRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public long countActive(String search) {
        var params = new MapSqlParameterSource("search", search);
        Long count = jdbc.queryForObject("""
                select count(*) from organizations
                where status = 'ACTIVE' and position(lower(:search) in lower(name)) > 0
                """, params, Long.class);
        return count == null ? 0 : count;
    }

    public List<OrganizationSummary> findActive(String search, int limit, int offset) {
        var params = new MapSqlParameterSource("search", search)
                .addValue("limit", limit).addValue("offset", offset);
        return jdbc.query("""
                select id, name, description from organizations
                where status = 'ACTIVE' and position(lower(:search) in lower(name)) > 0
                order by lower(name), id
                limit :limit offset :offset
                """, params, (rs, row) -> new OrganizationSummary(
                rs.getObject("id", java.util.UUID.class), rs.getString("name"), rs.getString("description")));
    }

    public OrganizationSummary findActive(UUID organizationId) {
        return jdbc.query("""
                select id,name,description from organizations where id=:id and status='ACTIVE'
                """, new MapSqlParameterSource("id", organizationId), rs -> rs.next()
                ? new OrganizationSummary(rs.getObject("id", UUID.class), rs.getString("name"),
                rs.getString("description")) : null);
    }

    public long countBranches(UUID organizationId, String search) {
        var params = new MapSqlParameterSource("organizationId", organizationId).addValue("search", search);
        return jdbc.queryForObject("""
                select count(*) from branches b join organizations o on o.id=b.organization_id
                where o.id=:organizationId and o.status='ACTIVE' and b.status='ACTIVE'
                  and position(lower(:search) in lower(b.name)) > 0
                """, params, Long.class);
    }

    public List<BranchSummary> branches(UUID organizationId, String search, int limit, int offset) {
        var params = new MapSqlParameterSource("organizationId", organizationId)
                .addValue("search", search).addValue("limit", limit).addValue("offset", offset);
        return jdbc.query("""
                select b.id,b.name,b.address,b.timezone from branches b
                join organizations o on o.id=b.organization_id
                where o.id=:organizationId and o.status='ACTIVE' and b.status='ACTIVE'
                  and position(lower(:search) in lower(b.name)) > 0
                order by lower(b.name),b.id limit :limit offset :offset
                """, params, (rs, row) -> branch(rs));
    }

    public BranchSummary branch(UUID organizationId, UUID branchId) {
        var params = new MapSqlParameterSource("organizationId", organizationId).addValue("branchId", branchId);
        return jdbc.query("""
                select b.id,b.name,b.address,b.timezone from branches b
                join organizations o on o.id=b.organization_id
                where o.id=:organizationId and o.status='ACTIVE'
                  and b.id=:branchId and b.status='ACTIVE'
                """, params, rs -> rs.next() ? branch(rs) : null);
    }

    public long countServices(UUID branchId, String search) {
        var params = new MapSqlParameterSource("branchId", branchId).addValue("search", search);
        return jdbc.queryForObject("""
                select count(*) from queue_services s where s.branch_id=:branchId and s.is_active
                  and position(lower(:search) in lower(s.name)) > 0
                """, params, Long.class);
    }

    public List<ServiceSummary> services(UUID branchId, String search, int limit, int offset) {
        var params = new MapSqlParameterSource("branchId", branchId)
                .addValue("search", search).addValue("limit", limit).addValue("offset", offset);
        return jdbc.query("""
                select id,code,name,description,avg_service_time_minutes from queue_services
                where branch_id=:branchId and is_active
                  and position(lower(:search) in lower(name)) > 0
                order by lower(name),id limit :limit offset :offset
                """, params, (rs, row) -> service(rs));
    }

    public ServiceSummary service(UUID branchId, UUID serviceId) {
        var params = new MapSqlParameterSource("branchId", branchId).addValue("serviceId", serviceId);
        return jdbc.query("""
                select id,code,name,description,avg_service_time_minutes from queue_services
                where branch_id=:branchId and id=:serviceId and is_active
                """, params, rs -> rs.next() ? service(rs) : null);
    }

    public QueueSnapshot queue(UUID organizationId, UUID branchId, UUID serviceId) {
        var params = new MapSqlParameterSource("organizationId", organizationId)
                .addValue("branchId", branchId).addValue("serviceId", serviceId);
        return jdbc.query("""
                select b.id as branch_id,s.id as service_id,
                       (now() at time zone b.timezone)::date as business_date,
                       counts.waiting,counts.called,counts.in_service,
                       last_call.ticket_number as last_called_ticket_number,now() as as_of
                from organizations o join branches b on b.organization_id=o.id
                join queue_services s on s.branch_id=b.id
                left join lateral (
                    select count(*) filter (where t.status='WAITING') as waiting,
                           count(*) filter (where t.status='CALLED') as called,
                           count(*) filter (where t.status='IN_SERVICE') as in_service
                    from tickets t where t.branch_id=b.id and t.service_id=s.id
                      and t.business_date=(now() at time zone b.timezone)::date
                ) counts on true
                left join lateral (
                    select t.ticket_number from tickets t
                    where t.branch_id=b.id and t.service_id=s.id
                      and t.business_date=(now() at time zone b.timezone)::date
                      and t.called_at is not null
                    order by t.called_at desc,t.id desc limit 1
                ) last_call on true
                where o.id=:organizationId and o.status='ACTIVE'
                  and b.id=:branchId and b.status='ACTIVE'
                  and s.id=:serviceId and s.is_active
                """, params, rs -> rs.next() ? new QueueSnapshot(
                rs.getObject("branch_id", UUID.class), rs.getObject("service_id", UUID.class),
                rs.getDate("business_date").toLocalDate(), rs.getLong("waiting"),
                rs.getLong("called"), rs.getLong("in_service"),
                rs.getString("last_called_ticket_number"), rs.getTimestamp("as_of").toInstant(),
                null, null) : null);
    }

    public QueueCapacity queueCapacity(UUID branchId, UUID serviceId) {
        var params = new MapSqlParameterSource("branchId", branchId).addValue("serviceId", serviceId);
        return jdbc.query("""
                select capacity.open_windows,capacity.free_windows,
                       coalesce(s.avg_service_time_minutes,
                           (select ceil(avg(greatest(60,extract(epoch from
                               (h.completed_at-h.service_started_at)))/60))::integer
                            from tickets h where h.service_id=s.id and h.status='COMPLETED'
                              and h.service_started_at is not null)) as duration_minutes
                from queue_services s
                cross join lateral (
                    select count(*) filter (where w.status='OPEN') as open_windows,
                           count(*) filter (where w.status='OPEN' and not exists (
                               select 1 from tickets busy where busy.operator_window_id=w.id
                                 and busy.status in ('CALLED','IN_SERVICE'))) as free_windows
                    from operator_windows w
                    join operator_window_services ws on ws.operator_window_id=w.id
                    where w.branch_id=s.branch_id and ws.service_id=s.id
                ) capacity
                where s.id=:serviceId and s.branch_id=:branchId
                """, params, rs -> rs.next() ? new QueueCapacity(rs.getLong("open_windows"),
                rs.getLong("free_windows"), rs.getObject("duration_minutes", Integer.class)) : null);
    }

    private BranchSummary branch(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new BranchSummary(rs.getObject("id", UUID.class), rs.getString("name"),
                rs.getString("address"), rs.getString("timezone"));
    }

    private ServiceSummary service(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new ServiceSummary(rs.getObject("id", UUID.class), rs.getString("code"),
                rs.getString("name"), rs.getString("description"),
                rs.getObject("avg_service_time_minutes", Integer.class));
    }
}
