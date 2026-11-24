package com.ldpst.queueforge.notification.repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import com.ldpst.queueforge.notification.model.DeliveryTask;

@Repository
public class DeliveryRepository {
    public record Event(UUID id, UUID ticketId, UUID branchId, UUID serviceId,
                        String type, String ticketStatus, Instant createdAt) { }

    private final JdbcTemplate jdbc;

    public DeliveryRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public Event lockEvent() {
        return jdbc.query("""
                select e.id,e.aggregate_id,t.branch_id,t.service_id,e.event_type,t.status,e.created_at
                from outbox_events e left join tickets t
                  on e.aggregate_type='Ticket' and t.id=e.aggregate_id
                where e.status in ('NEW','FAILED') and e.available_at<=now() and e.retry_count<3
                order by e.available_at,e.created_at,e.id
                limit 1 for update of e skip locked
                """, rs -> rs.next() ? new Event(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
                rs.getObject(3, UUID.class), rs.getObject(4, UUID.class), rs.getString(5),
                rs.getString(6), rs.getTimestamp(7).toInstant()) : null);
    }

    public void materialize(UUID eventId) {
        jdbc.update("""
                insert into notifications(organization_id,branch_id,client_profile_id,ticket_id,
                                          channel,recipient,template_code,payload,source_event_id)
                select e.organization_id,e.branch_id,t.client_profile_id,t.id,c.channel,
                       case when c.channel='EMAIL' then u.email else tb.telegram_chat_id::text end,
                       e.event_type,
                       jsonb_build_object('ticketNumber',t.ticket_number,'windowNumber',w.number),e.id
                from outbox_events e join tickets t on t.id=e.aggregate_id
                  and e.aggregate_type='Ticket'
                join client_profiles cp on cp.id=t.client_profile_id
                join users u on u.id=cp.user_id and u.status='ACTIVE'
                cross join (values ('EMAIL'),('TELEGRAM')) c(channel)
                left join lateral (
                    select p.enabled,p.events from notification_preferences p
                    where p.client_profile_id=cp.id and p.channel=c.channel
                      and (p.organization_id=e.organization_id or p.organization_id is null)
                    order by p.organization_id is not null desc limit 1
                ) p on true
                left join telegram_bindings tb on tb.client_profile_id=cp.id
                  and tb.verification_status='VERIFIED'
                left join operator_windows w on w.id=t.operator_window_id
                where e.id=? and p.enabled and e.event_type=any(p.events)
                  and ((c.channel='EMAIL' and u.email_verified_at is not null)
                    or (c.channel='TELEGRAM' and tb.id is not null))
                on conflict do nothing
                """, eventId);
    }

    public void createAdvanced(UUID branchId, UUID serviceId) {
        jdbc.update("""
                insert into outbox_events(aggregate_type,aggregate_id,event_type,payload,
                                          status,retry_count,created_at,available_at)
                select 'Ticket',q.id,'QUEUE_ADVANCED',jsonb_build_object('ticketId',q.id),
                       'NEW',0,now(),now()
                from tickets q join branches b on b.id=q.branch_id
                  join organizations o on o.id=b.organization_id
                where q.branch_id=? and q.service_id=? and q.status='WAITING'
                  and q.business_date=(now() at time zone b.timezone)::date
                  and b.status='ACTIVE' and o.status='ACTIVE'
                order by q.priority desc,q.created_at,q.id limit 3
                on conflict do nothing
                """, branchId, serviceId);
    }

    public void publish(UUID eventId) {
        jdbc.update("update outbox_events set status='PUBLISHED',published_at=now(),last_error=null where id=?", eventId);
    }

    public void deferEvent(UUID eventId) {
        jdbc.update("""
                update outbox_events set status='FAILED',retry_count=retry_count+1,
                    available_at=now()+(case when retry_count=0 then 60 else 300 end * interval '1 second'),
                    last_error='MATERIALIZATION_ERROR'
                where id=? and status in ('NEW','FAILED') and retry_count<3
                """, eventId);
    }

    @Transactional
    public DeliveryTask claim() {
        return jdbc.query("""
                update notifications n set status='SENDING',attempt_count=attempt_count+1,
                    lease_token=gen_random_uuid(),lease_started_at=now(),
                    lease_until=now()+interval '2 minutes'
                where n.id=(
                    select id from notifications where status='PENDING' and scheduled_at<=now()
                      and coalesce(next_attempt_at,scheduled_at)<=now() and attempt_count<3
                    order by coalesce(next_attempt_at,scheduled_at),created_at,id
                    limit 1 for update skip locked
                )
                returning n.id,n.lease_token,n.attempt_count,n.lease_started_at,
                          n.channel,n.recipient,n.template_code,
                          n.payload->>'ticketNumber' as ticket_number,
                          (n.payload->>'windowNumber')::integer as window_number
                """, rs -> rs.next() ? task(rs) : null);
    }

    @Transactional(readOnly = true)
    public boolean eligible(DeliveryTask task) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists (
                    select 1 from notifications n join tickets t on t.id=n.ticket_id
                    join branches b on b.id=t.branch_id
                    join organizations o on o.id=b.organization_id
                    join client_profiles cp on cp.id=n.client_profile_id
                    join users u on u.id=cp.user_id and u.status='ACTIVE'
                    left join lateral (
                        select p.enabled,p.events from notification_preferences p
                        where p.client_profile_id=cp.id and p.channel=n.channel
                          and (p.organization_id=n.organization_id or p.organization_id is null)
                        order by p.organization_id is not null desc limit 1
                    ) p on true
                    left join telegram_bindings tb on tb.client_profile_id=cp.id
                      and tb.verification_status='VERIFIED'
                    where n.id=? and n.status='SENDING' and n.lease_token=?
                      and n.created_at>=now()-interval '24 hours'
                      and b.status='ACTIVE' and o.status='ACTIVE'
                      and p.enabled and n.template_code=any(p.events)
                      and ((n.channel='EMAIL' and u.email_verified_at is not null and n.recipient=u.email)
                        or (n.channel='TELEGRAM' and n.recipient=tb.telegram_chat_id::text))
                      and ((n.template_code='TICKET_ISSUED' and t.status='WAITING')
                        or (n.template_code='TICKET_CALLED' and t.status='CALLED')
                        or (n.template_code='TICKET_CANCELLED' and t.status='CANCELLED')
                        or (n.template_code='QUEUE_ADVANCED' and t.status='WAITING' and
                            (select count(*) from tickets q where q.branch_id=t.branch_id
                               and q.service_id=t.service_id and q.business_date=t.business_date
                               and q.status='WAITING' and (q.priority>t.priority or
                                   (q.priority=t.priority and (q.created_at<t.created_at or
                                       (q.created_at=t.created_at and q.id<=t.id)))))<=3))
                )
                """, Boolean.class, task.id(), task.leaseToken()));
    }

    @Transactional
    public boolean finish(DeliveryTask task, String outcome, String errorCode,
                          String providerId, int retryDelaySeconds) {
        String status = switch (outcome) {
            case "SENT" -> "SENT";
            case "RETRY" -> "PENDING";
            case "CANCELLED" -> "CANCELLED";
            default -> "FAILED";
        };
        int changed = jdbc.update("""
                update notifications set status=?,last_error=?,
                    sent_at=case when ?='SENT' then now() else null end,
                    next_attempt_at=case when ?='RETRY' then now()+(? * interval '1 second') else null end,
                    lease_token=null,lease_started_at=null,lease_until=null
                where id=? and status='SENDING' and lease_token=?
                """, status, errorCode, outcome, outcome, retryDelaySeconds, task.id(), task.leaseToken());
        if (changed == 0) return false;
        jdbc.update("""
                insert into notification_attempts(notification_id,attempt_no,outcome,error_code,
                                                  provider_message_id,started_at)
                values (?,?,?,?,?,?)
                """, task.id(), task.attemptNo(), outcome, errorCode,
                providerId, java.sql.Timestamp.from(task.startedAt()));
        return true;
    }

    @Transactional
    public boolean recoverExpired() {
        DeliveryTask task = jdbc.query("""
                select id,lease_token,attempt_count,lease_started_at,channel,recipient,
                       template_code,payload->>'ticketNumber',
                       (payload->>'windowNumber')::integer
                from notifications where status='SENDING' and lease_until<now()
                order by lease_until,id limit 1 for update skip locked
                """, rs -> rs.next() ? task(rs) : null);
        if (task == null) return false;
        boolean retry = task.attemptNo() < 3;
        finish(task, retry ? "RETRY" : "FAILED", "LEASE_EXPIRED", null,
                retry ? (task.attemptNo() == 1 ? 60 : 300) : 0);
        return true;
    }

    private DeliveryTask task(ResultSet rs) throws SQLException {
        return new DeliveryTask(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
                rs.getInt(3), rs.getTimestamp(4).toInstant(), rs.getString(5),
                rs.getString(6), rs.getString(7), rs.getString(8),
                rs.getObject(9, Integer.class));
    }
}
