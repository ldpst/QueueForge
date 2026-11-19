package com.ldpst.queueforge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import com.ldpst.queueforge.ticket.repository.QueueCommandRepository;
import com.ldpst.queueforge.ticket.repository.StoredOperationException;
import com.ldpst.queueforge.ticket.model.StoredTicket;

@SpringBootTest
class P1QueueCommandIntegrationTest {
    @Autowired JdbcTemplate jdbc;
    @Autowired QueueCommandRepository commands;
    @Autowired TransactionTemplate transactions;

    @Test
    void fullFlowWritesOneHistoryAndOutboxEventPerTransition() {
        var f = fixture();
        var time = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        StoredTicket completed = inTransaction(() -> {
            commands.setActor(f.userId());
            var issued = commands.issueTicket(f.branchId(), f.serviceId(), 0, f.clientId(), time);
            assertThat(issued.clientProfileId()).isEqualTo(f.clientId());
            assertThat(issued.ticketNumber()).endsWith("-001");
            commands.setOperatorWindowStatus(f.windowA(), "OPEN", f.membershipId(), "Opening", time.plusSeconds(1));
            var called = commands.callNextTicket(f.windowA(), null, time.plusSeconds(2));
            assertThat(called.id()).isEqualTo(issued.id());
            commands.transitionTicket(called.id(), "IN_SERVICE", "Started", f.userId(), time.plusSeconds(3));
            return commands.transitionTicket(called.id(), "COMPLETED", "Done", f.userId(), time.plusSeconds(4));
        });

        assertThat(completed.status()).isEqualTo("COMPLETED");
        assertThat(completed.completedAt()).isEqualTo(time.plusSeconds(4));
        assertThat(history(completed.id())).containsExactly("WAITING", "CALLED", "IN_SERVICE", "COMPLETED");
        assertThat(events(completed.id())).containsExactly("TICKET_ISSUED", "TICKET_CALLED", "TICKET_IN_SERVICE", "TICKET_COMPLETED");
        assertThat(jdbc.queryForObject("select count(*) from ticket_status_history where ticket_id=? and changed_by=?", Integer.class,
                completed.id(), f.userId())).isEqualTo(2);
        assertThat(jdbc.queryForObject("select count(*) from audit_logs where entity_type='tickets' and entity_id=? and actor_id=?",
                Integer.class, completed.id(), f.userId())).isEqualTo(4);
        assertThat(jdbc.queryForObject("select count(*) from window_status_intervals where operator_window_id=? and status='OPEN' and changed_by_membership_id=?",
                Integer.class, f.windowA(), f.membershipId())).isEqualTo(1);

        inTransaction(() -> commands.transitionTicket(completed.id(), "COMPLETED", null, f.userId(), time.plusSeconds(5)));
        assertThat(history(completed.id())).hasSize(4);
        assertThat(events(completed.id())).hasSize(4);
    }

    @Test
    void clientCancellationSkipExpiryAndInvalidTransitions() {
        var f = fixture();
        var time = Instant.now();
        var own = inTransaction(() -> commands.issueTicket(f.branchId(), f.serviceId(), 0, f.clientId(), time));
        assertThatThrownBy(() -> inTransaction(() -> commands.cancelClientTicket(own.id(), UUID.randomUUID(), time.plusSeconds(1))))
                .isInstanceOfSatisfying(StoredOperationException.class,
                        e -> assertThat(e.kind()).isEqualTo(StoredOperationException.Kind.FORBIDDEN));
        var cancelled = inTransaction(() -> commands.cancelClientTicket(own.id(), f.userId(), time.plusSeconds(2)));
        assertThat(cancelled.status()).isEqualTo("CANCELLED");
        assertThat(history(own.id())).containsExactly("WAITING", "CANCELLED");
        assertThat(events(own.id())).containsExactly("TICKET_ISSUED", "TICKET_CANCELLED");
        assertThatThrownBy(() -> inTransaction(() -> commands.cancelClientTicket(own.id(), f.userId(), time.plusSeconds(3))))
                .isInstanceOfSatisfying(StoredOperationException.class,
                        e -> assertThat(e.kind()).isEqualTo(StoredOperationException.Kind.INVALID));

        var expiring = inTransaction(() -> commands.issueTicket(f.branchId(), f.serviceId(), 0, f.clientId(), time));
        assertThatThrownBy(() -> inTransaction(() -> commands.transitionTicket(expiring.id(), "COMPLETED", null, f.userId(), time.plusSeconds(1))))
                .isInstanceOfSatisfying(StoredOperationException.class,
                        e -> assertThat(e.kind()).isEqualTo(StoredOperationException.Kind.INVALID));
        assertThat(inTransaction(() -> commands.transitionTicket(expiring.id(), "EXPIRED", null, f.userId(), time.plusSeconds(2))).status())
                .isEqualTo("EXPIRED");

        var skipped = inTransaction(() -> {
            commands.setOperatorWindowStatus(f.windowA(), "OPEN", f.membershipId(), null, time.plusSeconds(3));
            var issued = commands.issueTicket(f.branchId(), f.serviceId(), 0, f.clientId(), time.plusSeconds(3));
            var called = commands.callNextTicket(f.windowA(), f.serviceId(), time.plusSeconds(4));
            assertThat(called.id()).isEqualTo(issued.id());
            return commands.transitionTicket(called.id(), "SKIPPED", "Absent", f.userId(), time.plusSeconds(5));
        });
        assertThat(skipped.status()).isEqualTo("SKIPPED");
        assertThat(history(skipped.id())).containsExactly("WAITING", "CALLED", "SKIPPED");
    }

    @Test
    void rollbackRemovesCounterTicketHistoryAndEvent() {
        var f = fixture();
        assertThatThrownBy(() -> inTransaction(() -> {
            commands.issueTicket(f.branchId(), f.serviceId(), 0, f.clientId(), Instant.now());
            throw new IllegalStateException("force rollback");
        })).isInstanceOf(IllegalStateException.class).hasMessage("force rollback");
        assertThat(jdbc.queryForObject("select count(*) from tickets where branch_id=?", Integer.class, f.branchId())).isZero();
        assertThat(jdbc.queryForObject("select count(*) from ticket_number_counters where branch_id=?", Integer.class, f.branchId())).isZero();
        assertThat(jdbc.queryForObject("select count(*) from ticket_status_history h join tickets t on t.id=h.ticket_id where t.branch_id=?", Integer.class, f.branchId())).isZero();
        assertThat(jdbc.queryForObject("select count(*) from outbox_events where branch_id=?", Integer.class, f.branchId())).isZero();
        assertThat(inTransaction(() -> commands.issueTicket(f.branchId(), f.serviceId(), 0, f.clientId(), Instant.now())).sequenceNumber())
                .isEqualTo(1);
    }

    @Test
    void concurrentIssueHasUniqueSequenceNumbers() throws Exception {
        var f = fixture();
        var pool = Executors.newFixedThreadPool(8);
        var start = new CountDownLatch(1);
        try {
            List<Future<Integer>> results = new ArrayList<>();
            for (int i = 0; i < 20; i++) {
                results.add(pool.submit(() -> {
                    start.await();
                    return inTransaction(() -> commands.issueTicket(f.branchId(), f.serviceId(), 0, f.clientId(), Instant.now()).sequenceNumber());
                }));
            }
            start.countDown();
            var numbers = new HashSet<Integer>();
            for (var result : results) numbers.add(result.get(30, TimeUnit.SECONDS));
            assertThat(numbers).containsExactlyInAnyOrderElementsOf(java.util.stream.IntStream.rangeClosed(1, 20).boxed().toList());
            assertThat(jdbc.queryForObject("select count(*) from tickets where branch_id=?", Integer.class, f.branchId())).isEqualTo(20);
            assertThat(jdbc.queryForObject("select count(*) from outbox_events where branch_id=? and event_type='TICKET_ISSUED'", Integer.class, f.branchId())).isEqualTo(20);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void concurrentWindowsCannotTakeTheSameTicketAndOneWindowCannotTakeTwo() throws Exception {
        var f = fixture();
        var time = Instant.now();
        inTransaction(() -> {
            commands.setOperatorWindowStatus(f.windowA(), "OPEN", f.membershipId(), null, time.plusSeconds(1));
            commands.setOperatorWindowStatus(f.windowB(), "OPEN", f.membershipId(), null, time.plusSeconds(1));
            commands.issueTicket(f.branchId(), f.serviceId(), 0, f.clientId(), time);
            return null;
        });
        var first = parallel(() -> commands.callNextTicket(f.windowA(), null, time.plusSeconds(2)),
                () -> commands.callNextTicket(f.windowB(), null, time.plusSeconds(2)));
        assertThat(first.stream().filter(StoredTicket.class::isInstance)).hasSize(1);
        assertThat(first.stream().filter(StoredOperationException.Kind.EMPTY_QUEUE::equals)).hasSize(1);
        assertThat(jdbc.queryForObject("select count(*) from tickets where branch_id=? and status='CALLED'", Integer.class, f.branchId())).isEqualTo(1);

        var other = first.get(0) instanceof StoredTicket ? f.windowB() : f.windowA();
        inTransaction(() -> commands.issueTicket(f.branchId(), f.serviceId(), 0, f.clientId(), time));
        assertThat(inTransaction(() -> commands.callNextTicket(other, null, time.plusSeconds(3))).status()).isEqualTo("CALLED");

        inTransaction(() -> {
            commands.transitionTicket(jdbc.queryForObject("select id from tickets where operator_window_id=? and status='CALLED'", UUID.class, f.windowA()),
                    "SKIPPED", null, f.userId(), time.plusSeconds(4));
            commands.issueTicket(f.branchId(), f.serviceId(), 0, f.clientId(), time);
            commands.issueTicket(f.branchId(), f.serviceId(), 0, f.clientId(), time);
            return null;
        });
        var sameWindow = parallel(() -> commands.callNextTicket(f.windowA(), null, time.plusSeconds(5)),
                () -> commands.callNextTicket(f.windowA(), null, time.plusSeconds(5)));
        assertThat(sameWindow.stream().filter(StoredTicket.class::isInstance)).hasSize(1);
        assertThat(sameWindow.stream().filter(StoredOperationException.Kind.CONFLICT::equals)).hasSize(1);
    }

    @Test
    void commandsRequireTransactionAndContextDoesNotLeak() {
        var f = fixture();
        assertThatThrownBy(() -> commands.issueTicket(f.branchId(), f.serviceId(), 0, f.clientId(), Instant.now()))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("active transaction");
        inTransaction(() -> {
            commands.setActor(f.userId());
            assertThat(jdbc.queryForObject("select current_setting('queueforge.user_id', true)", String.class))
                    .isEqualTo(f.userId().toString());
            return null;
        });
        assertThat(jdbc.queryForObject("select current_setting('queueforge.user_id', true)", String.class)).isBlank();
    }

    @Test
    void missingObjectsAndEmptyQueueAreDistinct() {
        var f = fixture();
        assertThatThrownBy(() -> inTransaction(() -> commands.transitionTicket(UUID.randomUUID(), "EXPIRED", null, f.userId(), Instant.now())))
                .isInstanceOfSatisfying(StoredOperationException.class,
                        e -> assertThat(e.kind()).isEqualTo(StoredOperationException.Kind.NOT_FOUND));
        assertThatThrownBy(() -> inTransaction(() -> {
            commands.setOperatorWindowStatus(UUID.randomUUID(), "OPEN", f.membershipId(), null, Instant.now());
            return null;
        })).isInstanceOfSatisfying(StoredOperationException.class,
                e -> assertThat(e.kind()).isEqualTo(StoredOperationException.Kind.NOT_FOUND));
        inTransaction(() -> {
            commands.setOperatorWindowStatus(f.windowA(), "OPEN", f.membershipId(), null, Instant.now());
            return null;
        });
        assertThatThrownBy(() -> inTransaction(() -> commands.callNextTicket(f.windowA(), null, Instant.now())))
                .isInstanceOfSatisfying(StoredOperationException.class,
                        e -> assertThat(e.kind()).isEqualTo(StoredOperationException.Kind.EMPTY_QUEUE));
    }

    @Test
    void revokedExecutePermissionHasNoJavaFallback() {
        Boolean isSuperuser = jdbc.queryForObject("select rolsuper from pg_roles where rolname=current_user", Boolean.class);
        assumeTrue(Boolean.TRUE.equals(isSuperuser), "Requires isolated superuser-owned test database");
        var f = fixture();
        assertThatThrownBy(() -> inTransaction(() -> {
            jdbc.execute("revoke execute on function issue_ticket(uuid,uuid,integer,uuid,timestamptz) from public");
            jdbc.execute("set local role pg_read_all_data");
            return commands.issueTicket(f.branchId(), f.serviceId(), 0, f.clientId(), Instant.now());
        })).isInstanceOfSatisfying(StoredOperationException.class,
                e -> assertThat(e.kind()).isEqualTo(StoredOperationException.Kind.FORBIDDEN));
        assertThat(jdbc.queryForObject("select count(*) from tickets where branch_id=?", Integer.class, f.branchId())).isZero();
        assertThat(jdbc.queryForObject("select count(*) from ticket_number_counters where branch_id=?", Integer.class, f.branchId())).isZero();
    }

    private <T> T inTransaction(Supplier<T> work) {
        return transactions.execute(status -> work.get());
    }

    private List<Object> parallel(Supplier<StoredTicket> left, Supplier<StoredTicket> right) throws Exception {
        var pool = Executors.newFixedThreadPool(2);
        var start = new CountDownLatch(1);
        try {
            Callable<Object> a = () -> callAfter(start, left);
            Callable<Object> b = () -> callAfter(start, right);
            var first = pool.submit(a);
            var second = pool.submit(b);
            start.countDown();
            return List.of(first.get(30, TimeUnit.SECONDS), second.get(30, TimeUnit.SECONDS));
        } finally {
            pool.shutdownNow();
        }
    }

    private Object callAfter(CountDownLatch start, Supplier<StoredTicket> command) throws InterruptedException {
        start.await();
        try {
            return inTransaction(command);
        } catch (StoredOperationException exception) {
            return exception.kind();
        }
    }

    private List<String> history(UUID ticketId) {
        return jdbc.queryForList("select new_status from ticket_status_history where ticket_id=? order by changed_at,id", String.class, ticketId);
    }

    private List<String> events(UUID ticketId) {
        return jdbc.queryForList("select event_type from outbox_events where aggregate_type='Ticket' and aggregate_id=? order by created_at,id", String.class, ticketId);
    }

    private Fixture fixture() {
        var org = UUID.randomUUID();
        var branch = UUID.randomUUID();
        var service = UUID.randomUUID();
        var windowA = UUID.randomUUID();
        var windowB = UUID.randomUUID();
        var user = UUID.randomUUID();
        var client = UUID.randomUUID();
        var membership = UUID.randomUUID();
        jdbc.update("insert into organizations(id,name,status,created_at,updated_at) values (?,?,'ACTIVE',now(),now())", org, "P1 " + org);
        jdbc.update("insert into branches(id,organization_id,name,address,timezone,status,created_at,updated_at) values (?,?,?,'A','Europe/Moscow','ACTIVE',now(),now())", branch, org, "Branch " + branch);
        jdbc.update("insert into queue_services(id,branch_id,code,name,is_active,created_at,updated_at) values (?,?,?,'Service',true,now(),now())", service, branch, "S" + service.toString().substring(0, 8));
        jdbc.update("insert into operator_windows(id,branch_id,number,status,created_at,updated_at) values (?,?,1,'CLOSED',now(),now()),(?,?,2,'CLOSED',now(),now())", windowA, branch, windowB, branch);
        jdbc.update("insert into users(id,email,display_name) values (?,?,?)", user, "p1-" + user + "@example.test", "P1 operator");
        jdbc.update("insert into client_profiles(id,user_id) values (?,?)", client, user);
        jdbc.update("insert into organization_memberships(id,user_id,organization_id,branch_id) values (?,?,?,?)", membership, user, org, branch);
        jdbc.update("insert into operator_window_services(operator_window_id,service_id,created_at) values (?,?,now()),(?,?,now())", windowA, service, windowB, service);
        return new Fixture(branch, service, windowA, windowB, user, client, membership);
    }

    private record Fixture(UUID branchId, UUID serviceId, UUID windowA, UUID windowB,
                           UUID userId, UUID clientId, UUID membershipId) { }
}
