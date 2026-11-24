package com.ldpst.queueforge.notification.repository;

import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class NotificationRepository {
    public record Preference(boolean enabled, List<String> events, UUID organizationId) { }
    public record Binding(String username) { }

    private final JdbcTemplate jdbc;

    public NotificationRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public UUID clientProfile(UUID userId, boolean lock) {
        return jdbc.query("select id from client_profiles where user_id=?" + (lock ? " for update" : ""),
                rs -> rs.next() ? rs.getObject(1, UUID.class) : null, userId);
    }

    public boolean organizationExists(UUID id) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "select exists(select 1 from organizations where id=?)", Boolean.class, id));
    }

    public Preference preference(UUID profileId, UUID organizationId, String channel) {
        return jdbc.query("""
                select enabled,events,organization_id from notification_preferences
                where client_profile_id=? and organization_id is not distinct from ? and channel=?
                """, rs -> rs.next() ? new Preference(rs.getBoolean(1),
                List.of((String[]) rs.getArray(2).getArray()), rs.getObject(3, UUID.class)) : null,
                profileId, organizationId, channel);
    }

    public void savePreference(UUID profileId, UUID organizationId, String channel,
                               boolean enabled, List<String> events) {
        jdbc.update(connection -> {
            var statement = connection.prepareStatement("""
                    insert into notification_preferences(client_profile_id,organization_id,channel,enabled,events)
                    values (?,?,?,?,?)
                    on conflict (client_profile_id,
                        (coalesce(organization_id,'00000000-0000-0000-0000-000000000000'::uuid)),channel)
                    do update set enabled=excluded.enabled,events=excluded.events,updated_at=now()
                    """);
            statement.setObject(1, profileId);
            statement.setObject(2, organizationId);
            statement.setString(3, channel);
            statement.setBoolean(4, enabled);
            statement.setArray(5, connection.createArrayOf("varchar", events.toArray(String[]::new)));
            return statement;
        });
    }

    public void deletePreference(UUID profileId, UUID organizationId, String channel) {
        jdbc.update("""
                delete from notification_preferences where client_profile_id=?
                and organization_id is not distinct from ? and channel=?
                """, profileId, organizationId, channel);
    }

    public Binding binding(UUID profileId) {
        return jdbc.query("""
                select telegram_username from telegram_bindings
                where client_profile_id=? and verification_status='VERIFIED'
                """, rs -> rs.next() ? new Binding(rs.getString(1)) : null, profileId);
    }

    public boolean bind(UUID profileId, long chatId, String username) {
        return jdbc.update("""
                insert into telegram_bindings(client_profile_id,telegram_chat_id,telegram_username,
                                              verification_status,verified_at)
                values (?,?,?,'VERIFIED',now()) on conflict do nothing
                """, profileId, chatId, username) == 1;
    }

    public void unlink(UUID profileId) {
        jdbc.update("delete from telegram_bindings where client_profile_id=?", profileId);
    }

    public void auditPreference(UUID userId, UUID organizationId, String action, String channel,
                                Preference before, Preference after) {
        jdbc.update("""
                insert into audit_logs(actor_id,organization_id,action,entity_type,entity_id,
                                       payload,old_data,new_data,created_at)
                values (?,?,?,'NOTIFICATION_PREFERENCE',?,
                    jsonb_build_object('channel',cast(? as text)),
                    case when cast(? as boolean) is null then null else
                        jsonb_build_object('enabled',cast(? as boolean),
                            'events',to_jsonb(string_to_array(cast(? as text),','))) end,
                    case when cast(? as boolean) is null then null else
                        jsonb_build_object('enabled',cast(? as boolean),
                            'events',to_jsonb(string_to_array(cast(? as text),','))) end,now())
                """, userId, organizationId, action, userId, channel,
                before == null ? null : before.enabled(), before == null ? null : before.enabled(),
                before == null ? null : String.join(",", before.events()),
                after == null ? null : after.enabled(), after == null ? null : after.enabled(),
                after == null ? null : String.join(",", after.events()));
    }

    public void auditBinding(UUID userId, String action) {
        jdbc.update("""
                insert into audit_logs(actor_id,action,entity_type,entity_id,created_at)
                values (?,?,'TELEGRAM_BINDING',?,now())
                """, userId, action, userId);
    }
}
