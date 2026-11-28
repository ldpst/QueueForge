package com.ldpst.queueforge.account.repository;

import java.util.List;
import java.util.UUID;
import java.time.Instant;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class AccountRepository {
    public record Account(UUID id, String email, String passwordHash, String displayName,
                          String status, long authVersion, boolean emailVerified) { }
    public record Limit(int failedAttempts, java.time.Instant lockedUntil) { }
    public record Token(UUID userId, Instant expiresAt, Instant consumedAt, Instant createdAt) { }
    public record Confirmation(UUID id, String hash, Instant expiresAt) { }
    public record ClientProfile(String displayName, String email, boolean emailVerified,
                                String language, String timezone) { }

    private final JdbcTemplate jdbc;

    public AccountRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public UUID createClient(String email, String passwordHash, String displayName) {
        UUID id = jdbc.queryForObject("""
                insert into users(email,password_hash,display_name)
                values (?,?,?) returning id
                """, UUID.class, email, passwordHash, displayName);
        jdbc.update("insert into user_roles(user_id,role_id) select ?,id from roles where code='CLIENT'", id);
        jdbc.update("insert into client_profiles(user_id,full_name) values (?,?)", id, displayName);
        return id;
    }

    public Account findByEmail(String email) {
        return jdbc.query("""
                select id,email,password_hash,display_name,status,auth_version,
                       email_verified_at is not null as email_verified
                from users where lower(email)=?
                """, rs -> rs.next() ? new Account(
                rs.getObject("id", UUID.class), rs.getString("email"), rs.getString("password_hash"),
                rs.getString("display_name"), rs.getString("status"), rs.getLong("auth_version"),
                rs.getBoolean("email_verified")) : null, email);
    }

    public Account findById(UUID id) {
        return jdbc.query("""
                select id,email,password_hash,display_name,status,auth_version,
                       email_verified_at is not null as email_verified
                from users where id=?
                """, rs -> rs.next() ? new Account(
                rs.getObject("id", UUID.class), rs.getString("email"), rs.getString("password_hash"),
                rs.getString("display_name"), rs.getString("status"), rs.getLong("auth_version"),
                rs.getBoolean("email_verified")) : null, id);
    }

    public boolean lockAccount(UUID id) {
        return !jdbc.queryForList("select id from users where id=? for update", UUID.class, id).isEmpty();
    }

    public Token findToken(String hash, String purpose, boolean lock) {
        String sql = """
                select user_id,expires_at,consumed_at,created_at from account_tokens
                where token_hash=? and purpose=?
                """ + (lock ? " for update" : "");
        return jdbc.query(sql, rs -> rs.next() ? new Token(rs.getObject(1, UUID.class),
                rs.getTimestamp(2).toInstant(),
                rs.getTimestamp(3) == null ? null : rs.getTimestamp(3).toInstant(),
                rs.getTimestamp(4).toInstant()) : null, hash, purpose);
    }

    public Instant activeTokenCreatedAt(UUID userId, String purpose) {
        return jdbc.query("""
                select created_at from account_tokens
                where user_id=? and purpose=? and consumed_at is null
                """, rs -> rs.next() ? rs.getTimestamp(1).toInstant() : null, userId, purpose);
    }

    public void replaceToken(UUID userId, String purpose, String hash, int ttlMinutes) {
        replaceToken(UUID.randomUUID(), userId, purpose, hash, ttlMinutes);
    }

    public void replaceToken(UUID id, UUID userId, String purpose, String hash, int ttlMinutes) {
        consumeTokens(userId, purpose);
        jdbc.update("""
                insert into account_tokens(id,user_id,purpose,token_hash,expires_at)
                values (?,?,?,?,now()+(? * interval '1 minute'))
                """, id, userId, purpose, hash, ttlMinutes);
    }

    public Confirmation activeConfirmation(UUID userId) {
        return jdbc.query("""
                select id,token_hash,expires_at from account_tokens
                where user_id=? and purpose='VERIFY_EMAIL' and consumed_at is null
                """, rs -> rs.next() ? new Confirmation(rs.getObject(1, UUID.class),
                rs.getString(2).trim(), rs.getTimestamp(3).toInstant()) : null, userId);
    }

    public void consumeTokens(UUID userId, String purpose) {
        jdbc.update("""
                update account_tokens set consumed_at=now()
                where user_id=? and purpose=? and consumed_at is null
                """, userId, purpose);
    }

    public void verifyEmail(UUID userId) {
        jdbc.update("update users set email_verified_at=now(), updated_at=now() where id=?", userId);
    }

    public ClientProfile clientProfile(UUID userId) {
        return jdbc.query("""
                select u.display_name,u.email,u.email_verified_at is not null,
                       cp.preferred_language,cp.timezone
                from users u join client_profiles cp on cp.user_id=u.id where u.id=?
                """, rs -> rs.next() ? new ClientProfile(rs.getString(1), rs.getString(2),
                rs.getBoolean(3), rs.getString(4), rs.getString(5)) : null, userId);
    }

    public void updateClientProfile(UUID userId, String name, String language, String timezone) {
        jdbc.update("update users set display_name=?,updated_at=now() where id=?", name, userId);
        jdbc.update("""
                update client_profiles set full_name=?,preferred_language=?,timezone=?,updated_at=now()
                where user_id=?
                """, name, language, timezone, userId);
    }

    public void auditProfile(UUID userId, String oldLanguage, String oldTimezone,
                             String language, String timezone) {
        jdbc.update("""
                insert into audit_logs(actor_id,action,entity_type,entity_id,old_data,new_data,created_at)
                values (?,'CLIENT_PROFILE_UPDATED','USER',?,
                    jsonb_build_object('language',cast(? as text),'timezone',cast(? as text)),
                    jsonb_build_object('language',cast(? as text),'timezone',cast(? as text)),now())
                """, userId, userId, oldLanguage, oldTimezone, language, timezone);
    }

    public void resetPassword(UUID userId, String passwordHash) {
        jdbc.update("""
                update users set password_hash=?, auth_version=auth_version+1, updated_at=now()
                where id=?
                """, passwordHash, userId);
    }

    public List<String> roles(UUID id) {
        return jdbc.queryForList("""
                select r.code from user_roles ur join roles r on r.id=ur.role_id
                where ur.user_id=? order by r.code
                """, String.class, id);
    }

    public void recordLogin(UUID id) {
        jdbc.update("update users set last_login_at=now() where id=?", id);
    }

    public Limit lockLimit(String emailKey) {
        jdbc.update("insert into login_rate_limits(email_key) values (?) on conflict do nothing", emailKey);
        return jdbc.queryForObject("""
                select failed_attempts,locked_until from login_rate_limits
                where email_key=? for update
                """, (rs, row) -> new Limit(rs.getInt(1),
                rs.getTimestamp(2) == null ? null : rs.getTimestamp(2).toInstant()), emailKey);
    }

    public void recordFailure(String emailKey, int count, boolean lock) {
        jdbc.update("""
                update login_rate_limits
                set failed_attempts=?, locked_until=case when ? then now()+interval '15 minutes' else null end,
                    updated_at=now()
                where email_key=?
                """, count, lock, emailKey);
    }

    public void clearFailures(String emailKey) {
        jdbc.update("delete from login_rate_limits where email_key=?", emailKey);
    }
}
