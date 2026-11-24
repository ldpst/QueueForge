package com.ldpst.queueforge;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

@SpringBootTest
class P0DatabaseIntegrationTest {
    @Autowired JdbcTemplate jdbc;
    @Autowired Flyway flyway;

    @Test
    void stage2SchemaAndRoutinesArePresent() {
        assertThat(jdbc.queryForList("""
                select table_name from information_schema.tables
                where table_schema = 'public' and table_type = 'BASE TABLE'
                  and table_name <> 'flyway_schema_history'
                """, String.class)).containsExactlyInAnyOrderElementsOf(Set.of(
                "organizations", "branches", "queue_services", "operator_windows",
                "ticket_number_counters", "tickets", "ticket_status_history", "audit_logs",
                "operator_window_services", "outbox_events", "users", "roles", "user_roles",
                "organization_memberships", "client_profiles", "window_status_intervals",
                "notification_preferences", "telegram_bindings", "notifications", "login_rate_limits",
                "account_tokens", "staff_invitations", "operator_window_assignments",
                "ticket_issue_requests", "notification_attempts"));

        assertThat(jdbc.queryForList("""
                select p.proname || ':' || p.prokind::text || ':' || l.lanname
                from pg_proc p
                join pg_namespace n on n.oid = p.pronamespace
                join pg_language l on l.oid = p.prolang
                where n.nspname = 'public'
                  and p.proname in ('issue_ticket', 'call_next_ticket', 'transition_ticket',
                      'cancel_client_ticket', 'set_operator_window_status', 'client_statistics',
                      'organization_analytics', 'window_load')
                """, String.class)).containsExactlyInAnyOrder(
                "issue_ticket:f:plpgsql", "call_next_ticket:f:plpgsql",
                "transition_ticket:f:plpgsql", "cancel_client_ticket:f:plpgsql",
                "set_operator_window_status:p:plpgsql", "client_statistics:f:sql",
                "organization_analytics:f:sql", "window_load:f:sql");

        assertThat(jdbc.queryForObject("""
                select count(*) from pg_trigger t
                join pg_class c on c.oid = t.tgrelid
                join pg_namespace n on n.oid = c.relnamespace
                where n.nspname = 'public' and not t.tgisinternal and t.tgname in (
                    'fill_window_service_branch', 'validate_ticket_lifecycle',
                    'maintain_window_status_interval', 'validate_telegram_notification',
                    'audit_ticket_changes', 'audit_window_changes', 'fill_outbox_context')
                """, Integer.class)).isEqualTo(7);
    }

    @Test
    void migrationsCanBeAppliedAgainWithoutChanges() {
        assertThat(flyway.info().applied()).hasSize(22);
        assertThat(flyway.migrate().migrationsExecuted).isZero();
        assertThat(jdbc.queryForObject("select count(*) from flyway_schema_history where success", Integer.class))
                .isEqualTo(22);
    }
}
