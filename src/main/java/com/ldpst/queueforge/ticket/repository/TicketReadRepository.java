package com.ldpst.queueforge.ticket.repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import com.ldpst.queueforge.ticket.model.BranchBoard;
import com.ldpst.queueforge.ticket.model.TicketDetails;
import com.ldpst.queueforge.ticket.model.TicketListItem;

@Repository
public class TicketReadRepository {
    public record BoardScope(UUID organizationId, UUID branchId, String branchName,
                             String timezone, LocalDate businessDate, Instant asOf) { }
    public record QueueEstimate(boolean currentBusinessDay, boolean queueActive, int position, int openWindows,
                                int freeWindows, Integer durationMinutes) { }

    private final JdbcTemplate jdbc;

    public TicketReadRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public TicketDetails ownedDetails(UUID userId, UUID ticketId) {
        return jdbc.query("""
                select t.*,o.id as organization_id,o.name as organization_name,
                       b.name as branch_name,b.timezone as branch_timezone,
                       s.name as service_name,w.number as window_number
                from tickets t join client_profiles cp on cp.id=t.client_profile_id
                join branches b on b.id=t.branch_id join organizations o on o.id=b.organization_id
                join queue_services s on s.id=t.service_id
                left join operator_windows w on w.id=t.operator_window_id
                where t.id=? and cp.user_id=?
                """, rs -> rs.next() ? details(rs) : null, ticketId, userId);
    }

    public long countOwned(UUID userId, String statuses) {
        return jdbc.queryForObject(("""
                select count(*) from tickets t join client_profiles cp on cp.id=t.client_profile_id
                where cp.user_id=? and t.status in (%s)
                """).formatted(statuses), Long.class, userId);
    }

    public List<TicketListItem> owned(UUID userId, String statuses, int size, int offset) {
        return jdbc.query(("""
                select t.id,t.ticket_number,t.status,t.business_date,t.created_at,
                       o.id as organization_id,o.name as organization_name,
                       b.id as branch_id,b.name as branch_name,b.timezone as branch_timezone,
                       s.id as service_id,s.name as service_name
                from tickets t join client_profiles cp on cp.id=t.client_profile_id
                join branches b on b.id=t.branch_id join organizations o on o.id=b.organization_id
                join queue_services s on s.id=t.service_id
                where cp.user_id=? and t.status in (%s)
                order by t.created_at desc,t.id desc limit ? offset ?
                """).formatted(statuses), (rs, row) -> new TicketListItem(
                rs.getObject("id", UUID.class), rs.getString("ticket_number"), rs.getString("status"),
                rs.getDate("business_date").toLocalDate(), instant(rs, "created_at"),
                rs.getObject("organization_id", UUID.class), rs.getString("organization_name"),
                rs.getObject("branch_id", UUID.class), rs.getString("branch_name"),
                rs.getObject("service_id", UUID.class), rs.getString("service_name"),
                rs.getString("branch_timezone")), userId, size, offset);
    }

    public QueueEstimate estimate(UUID ticketId) {
        return jdbc.query("""
                select t.business_date=(now() at time zone b.timezone)::date as current_business_day,
                       o.status='ACTIVE' and b.status='ACTIVE' and s.is_active as queue_active,
                       (select count(*) from tickets q where q.branch_id=t.branch_id
                          and q.service_id=t.service_id and q.business_date=t.business_date
                          and q.status='WAITING' and (q.priority>t.priority or
                              (q.priority=t.priority and (q.created_at<t.created_at or
                                  (q.created_at=t.created_at and q.id<=t.id))))) as position,
                       (select count(*) from operator_windows w
                          join operator_window_services ws on ws.operator_window_id=w.id
                          where w.branch_id=t.branch_id and ws.service_id=t.service_id
                            and w.status='OPEN') as open_windows,
                       (select count(*) from operator_windows w
                          join operator_window_services ws on ws.operator_window_id=w.id
                          where w.branch_id=t.branch_id and ws.service_id=t.service_id
                            and w.status='OPEN' and not exists (
                              select 1 from tickets busy where busy.operator_window_id=w.id
                                and busy.status in ('CALLED','IN_SERVICE'))) as free_windows,
                       coalesce(s.avg_service_time_minutes,
                          (select ceil(avg(greatest(60,extract(epoch from (h.completed_at-h.service_started_at)))/60))::integer
                           from tickets h where h.service_id=t.service_id and h.status='COMPLETED'
                             and h.service_started_at is not null)) as duration_minutes
                from tickets t join queue_services s on s.id=t.service_id
                join branches b on b.id=t.branch_id join organizations o on o.id=b.organization_id
                where t.id=?
                """, rs -> rs.next() ? new QueueEstimate(rs.getBoolean("current_business_day"),
                rs.getBoolean("queue_active"), rs.getInt("position"),
                rs.getInt("open_windows"), rs.getInt("free_windows"),
                rs.getObject("duration_minutes", Integer.class)) : null, ticketId);
    }

    public BoardScope boardScope(UUID organizationId, UUID branchId) {
        return jdbc.query("""
                select o.id as organization_id,b.id as branch_id,b.name,b.timezone,
                       (now() at time zone b.timezone)::date as business_date,now() as as_of
                from branches b join organizations o on o.id=b.organization_id
                where o.id=? and b.id=? and o.status='ACTIVE' and b.status='ACTIVE'
                """, rs -> rs.next() ? new BoardScope(rs.getObject("organization_id", UUID.class),
                rs.getObject("branch_id", UUID.class), rs.getString("name"), rs.getString("timezone"),
                rs.getDate("business_date").toLocalDate(), instant(rs, "as_of")) : null,
                organizationId, branchId);
    }

    public long countServices(UUID branchId) {
        return jdbc.queryForObject("select count(*) from queue_services where branch_id=? and is_active",
                Long.class, branchId);
    }

    public List<BranchBoard.ServiceLine> services(UUID branchId, LocalDate date, int size, int offset) {
        return jdbc.query("""
                select s.id,s.code,s.name,count(t.id) as waiting_count from queue_services s
                left join tickets t on t.service_id=s.id and t.business_date=? and t.status='WAITING'
                where s.branch_id=? and s.is_active group by s.id
                order by lower(s.name),s.id limit ? offset ?
                """, (rs, row) -> new BranchBoard.ServiceLine(rs.getObject("id", UUID.class),
                rs.getString("code"), rs.getString("name"), rs.getLong("waiting_count")),
                date, branchId, size, offset);
    }

    public long countWindows(UUID branchId) {
        return jdbc.queryForObject("select count(*) from operator_windows where branch_id=?",
                Long.class, branchId);
    }

    public List<BranchBoard.WindowLine> windows(UUID branchId, LocalDate date, int size, int offset) {
        return jdbc.query("""
                select w.id,w.number,w.name,w.status,t.ticket_number,t.status as ticket_status
                from operator_windows w left join lateral (
                    select ticket_number,status from tickets t where t.operator_window_id=w.id
                      and t.business_date=? and t.status in ('CALLED','IN_SERVICE')
                    order by t.called_at desc,t.id desc limit 1
                ) t on true where w.branch_id=? order by w.number,w.id limit ? offset ?
                """, (rs, row) -> new BranchBoard.WindowLine(rs.getObject("id", UUID.class),
                rs.getInt("number"), rs.getString("name"), rs.getString("status"),
                rs.getString("ticket_number"), rs.getString("ticket_status")),
                date, branchId, size, offset);
    }

    public long countWaiting(UUID branchId, LocalDate date) {
        return jdbc.queryForObject("""
                select count(*) from tickets t join queue_services s on s.id=t.service_id
                where t.branch_id=? and t.business_date=? and t.status='WAITING' and s.is_active
                """, Long.class, branchId, date);
    }

    public List<BranchBoard.WaitingLine> waiting(UUID branchId, LocalDate date, int size, int offset) {
        return jdbc.query("""
                select t.ticket_number,s.id as service_id,s.name as service_name from tickets t
                join queue_services s on s.id=t.service_id
                where t.branch_id=? and t.business_date=? and t.status='WAITING' and s.is_active
                order by t.priority desc,t.created_at,t.id limit ? offset ?
                """, (rs, row) -> new BranchBoard.WaitingLine(rs.getString("ticket_number"),
                rs.getObject("service_id", UUID.class), rs.getString("service_name")),
                branchId, date, size, offset);
    }

    private TicketDetails details(ResultSet rs) throws SQLException {
        return new TicketDetails(rs.getObject("id", UUID.class), rs.getObject("branch_id", UUID.class),
                rs.getObject("service_id", UUID.class), rs.getObject("operator_window_id", UUID.class),
                rs.getDate("business_date").toLocalDate(), rs.getString("ticket_number"), rs.getString("status"),
                instant(rs, "created_at"), instant(rs, "called_at"), instant(rs, "service_started_at"),
                instant(rs, "completed_at"), instant(rs, "skipped_at"), instant(rs, "cancelled_at"),
                instant(rs, "expired_at"), rs.getObject("organization_id", UUID.class),
                rs.getString("organization_name"), rs.getString("branch_name"),
                rs.getString("service_name"), rs.getString("branch_timezone"),
                rs.getObject("window_number", Integer.class), null, null, null);
    }

    private Instant instant(ResultSet rs, String column) throws SQLException {
        var value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }
}
