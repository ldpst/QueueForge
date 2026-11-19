package com.ldpst.queueforge.account.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;
import java.util.UUID;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.ldpst.queueforge.account.model.AccountSession;
import com.ldpst.queueforge.account.model.AccountView;
import com.ldpst.queueforge.account.model.LoginRequest;
import com.ldpst.queueforge.account.model.RegisterRequest;
import com.ldpst.queueforge.account.repository.AccountRepository;

@Service
public class AccountService {
    public record LoginResult(AccountSession session, AccountView account) { }

    private final AccountRepository repository;
    private final PasswordEncoder passwords;
    private final String dummyHash;

    public AccountService(AccountRepository repository, PasswordEncoder passwords) {
        this.repository = repository;
        this.passwords = passwords;
        this.dummyHash = passwords.encode(UUID.randomUUID().toString());
    }

    @Transactional
    public AccountView register(RegisterRequest request) {
        String email = normalizeEmail(request.email());
        if (request.password().getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new IllegalArgumentException("Password exceeds 72 UTF-8 bytes");
        }
        try {
            UUID id = repository.createClient(email, passwords.encode(request.password()), request.displayName().trim());
            return new AccountView(id, email, request.displayName().trim(), repository.roles(id));
        } catch (DuplicateKeyException duplicate) {
            throw new DuplicateEmail(duplicate);
        }
    }

    @Transactional(noRollbackFor = LoginFailure.class)
    public LoginResult login(LoginRequest request) {
        String email = normalizeEmail(request.email());
        String key = sha256(email);
        var limit = repository.lockLimit(key);
        if (limit.lockedUntil() != null && limit.lockedUntil().isAfter(java.time.Instant.now())) {
            throw new LoginFailure(true);
        }
        var account = repository.findByEmail(email);
        String storedHash = account == null || account.passwordHash() == null ? dummyHash : account.passwordHash();
        boolean valid = passwords.matches(request.password(), storedHash);
        if (!valid || account == null || !"ACTIVE".equals(account.status())) {
            int failures = limit.failedAttempts() + 1;
            repository.recordFailure(key, failures, failures >= 5);
            throw new LoginFailure(failures >= 5);
        }
        repository.clearFailures(key);
        repository.recordLogin(account.id());
        return new LoginResult(new AccountSession(account.id(), account.authVersion()), view(account));
    }

    @Transactional(readOnly = true)
    public AccountView get(UUID id) {
        var account = repository.findById(id);
        if (account == null || !"ACTIVE".equals(account.status())) {
            throw new LoginFailure(false);
        }
        return view(account);
    }

    @Transactional(readOnly = true)
    public boolean active(AccountSession session) {
        var account = repository.findById(session.id());
        return account != null && "ACTIVE".equals(account.status()) && account.authVersion() == session.authVersion();
    }

    private AccountView view(AccountRepository.Account account) {
        return new AccountView(account.id(), account.email(), account.displayName(), repository.roles(account.id()));
    }

    private String normalizeEmail(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }

    private String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }
}
