package com.ldpst.queueforge.account.repository;

import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class AccountRepository {
    public record Account(UUID id, String email, String passwordHash, String displayName,
                          String status, long authVersion) { }
    public record Limit(int failedAttempts, java.time.Instant lockedUntil) { }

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
                select id,email,password_hash,display_name,status,auth_version
                from users where lower(email)=?
                """, rs -> rs.next() ? new Account(
                rs.getObject("id", UUID.class), rs.getString("email"), rs.getString("password_hash"),
                rs.getString("display_name"), rs.getString("status"), rs.getLong("auth_version")) : null, email);
    }

    public Account findById(UUID id) {
        return jdbc.query("""
                select id,email,password_hash,display_name,status,auth_version
                from users where id=?
                """, rs -> rs.next() ? new Account(
                rs.getObject("id", UUID.class), rs.getString("email"), rs.getString("password_hash"),
                rs.getString("display_name"), rs.getString("status"), rs.getLong("auth_version")) : null, id);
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
