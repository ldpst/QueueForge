package com.ldpst.queueforge.organization.repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import com.ldpst.queueforge.organization.model.BranchView;
import com.ldpst.queueforge.organization.model.QueueServiceView;
import com.ldpst.queueforge.organization.model.WindowView;

@Repository
public class ConfigurationRepository {
    private final JdbcTemplate jdbc;

    public ConfigurationRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public long countBranches(UUID organizationId) {
        return jdbc.queryForObject("select count(*) from branches where organization_id=?", Long.class, organizationId);
    }

    public List<BranchView> branches(UUID organizationId, int limit, int offset) {
        return jdbc.query("""
                select id,name,address,timezone,status from branches
                where organization_id=? order by lower(name),id limit ? offset ?
                """, (rs, row) -> branch(rs), organizationId, limit, offset);
    }

    public BranchView branch(UUID organizationId, UUID branchId) {
        return jdbc.query("""
                select id,name,address,timezone,status from branches
                where organization_id=? and id=?
                """, rs -> rs.next() ? branch(rs) : null, organizationId, branchId);
    }

    public UUID insertBranch(UUID organizationId, String name, String address, String timezone) {
        return jdbc.queryForObject("""
                insert into branches(organization_id,name,address,timezone,status,created_at,updated_at)
                values (?,?,?,?,'ACTIVE',now(),now()) returning id
                """, UUID.class, organizationId, name, address, timezone);
    }

    public void updateBranch(UUID branchId, String name, String address, String timezone) {
        jdbc.update("update branches set name=?,address=?,timezone=?,updated_at=now() where id=?",
                name, address, timezone, branchId);
    }

    public void setBranchStatus(UUID branchId, String status) {
        jdbc.update("update branches set status=?,updated_at=now() where id=?", status, branchId);
    }

    public long countServices(UUID branchId) {
        return jdbc.queryForObject("select count(*) from queue_services where branch_id=?", Long.class, branchId);
    }

    public List<QueueServiceView> services(UUID branchId, int limit, int offset) {
        return jdbc.query("""
                select id,code,name,description,avg_service_time_minutes,is_active
                from queue_services where branch_id=? order by lower(name),id limit ? offset ?
                """, (rs, row) -> service(rs), branchId, limit, offset);
    }

    public QueueServiceView service(UUID branchId, UUID serviceId) {
        return jdbc.query("""
                select id,code,name,description,avg_service_time_minutes,is_active
                from queue_services where branch_id=? and id=?
                """, rs -> rs.next() ? service(rs) : null, branchId, serviceId);
    }

    public UUID insertService(UUID branchId, String code, String name, String description, Integer average) {
        return jdbc.queryForObject("""
                insert into queue_services(branch_id,code,name,description,avg_service_time_minutes,
                                           is_active,created_at,updated_at)
                values (?,?,?,?,?,true,now(),now()) returning id
                """, UUID.class, branchId, code, name, description, average);
    }

    public void updateService(UUID serviceId, String code, String name, String description, Integer average) {
        jdbc.update("""
                update queue_services set code=?,name=?,description=?,avg_service_time_minutes=?,updated_at=now()
                where id=?
                """, code, name, description, average, serviceId);
    }

    public void setServiceActive(UUID serviceId, boolean active) {
        jdbc.update("update queue_services set is_active=?,updated_at=now() where id=?", active, serviceId);
    }

    public long countWindows(UUID branchId) {
        return jdbc.queryForObject("select count(*) from operator_windows where branch_id=?", Long.class, branchId);
    }

    public List<WindowView> windows(UUID branchId, int limit, int offset) {
        return jdbc.query("""
                select id,number,name,status from operator_windows where branch_id=?
                order by number,id limit ? offset ?
                """, (rs, row) -> window(rs), branchId, limit, offset);
    }

    public WindowView window(UUID branchId, UUID windowId) {
        return jdbc.query("""
                select id,number,name,status from operator_windows where branch_id=? and id=?
                """, rs -> rs.next() ? window(rs) : null, branchId, windowId);
    }

    public WindowView lockWindow(UUID branchId, UUID windowId) {
        return jdbc.query("""
                select id,number,name,status from operator_windows
                where branch_id=? and id=? for update
                """, rs -> rs.next() ? window(rs) : null, branchId, windowId);
    }

    public boolean hasActiveTicket(UUID windowId) {
        return jdbc.query("""
                select 1 from tickets where operator_window_id=? and status in ('CALLED','IN_SERVICE')
                """, (org.springframework.jdbc.core.ResultSetExtractor<Boolean>) rs -> rs.next(), windowId);
    }

    public UUID insertWindow(UUID branchId, int number, String name) {
        return jdbc.queryForObject("""
                insert into operator_windows(branch_id,number,name,status,created_at,updated_at)
                values (?,?,?,'CLOSED',now(),now()) returning id
                """, UUID.class, branchId, number, name);
    }

    public List<UUID> windowServices(UUID windowId) {
        return jdbc.query("""
                select service_id from operator_window_services where operator_window_id=? order by service_id
                """, (rs, row) -> rs.getObject(1, UUID.class), windowId);
    }

    public void replaceWindowServices(UUID windowId, UUID branchId, List<UUID> serviceIds) {
        jdbc.update("delete from operator_window_services where operator_window_id=?", windowId);
        for (UUID serviceId : serviceIds) {
            jdbc.update("""
                    insert into operator_window_services(operator_window_id,service_id,branch_id)
                    values (?,?,?)
                    """, windowId, serviceId, branchId);
        }
    }

    public void audit(UUID actorId, UUID organizationId, UUID branchId,
                      String action, String entityType, UUID entityId) {
        jdbc.update("""
                insert into audit_logs(actor_id,organization_id,branch_id,action,entity_type,entity_id,created_at)
                values (?,?,?,?,?,?,now())
                """, actorId, organizationId, branchId, action, entityType, entityId);
    }

    private BranchView branch(ResultSet rs) throws SQLException {
        return new BranchView(rs.getObject("id", UUID.class), rs.getString("name"),
                rs.getString("address"), rs.getString("timezone"), rs.getString("status"));
    }

    private QueueServiceView service(ResultSet rs) throws SQLException {
        return new QueueServiceView(rs.getObject("id", UUID.class), rs.getString("code"),
                rs.getString("name"), rs.getString("description"),
                rs.getObject("avg_service_time_minutes", Integer.class), rs.getBoolean("is_active"));
    }

    private WindowView window(ResultSet rs) throws SQLException {
        return new WindowView(rs.getObject("id", UUID.class), rs.getInt("number"),
                rs.getString("name"), rs.getString("status"));
    }
}
