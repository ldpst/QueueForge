package com.ldpst.queueforge.account.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.DateTimeException;
import java.time.ZoneId;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Locale;
import java.util.UUID;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.ldpst.queueforge.account.model.AccountSession;
import com.ldpst.queueforge.account.model.AccountView;
import com.ldpst.queueforge.account.model.ClientProfileRequest;
import com.ldpst.queueforge.account.model.ClientProfileView;
import com.ldpst.queueforge.account.model.LoginRequest;
import com.ldpst.queueforge.account.model.ProfileFieldError;
import com.ldpst.queueforge.account.model.RegisterRequest;
import com.ldpst.queueforge.account.model.ResetPasswordRequest;
import com.ldpst.queueforge.account.repository.AccountRepository;

@Service
public class AccountService {
    public record LoginResult(AccountSession session, AccountView account) { }
    private static final Logger log = LoggerFactory.getLogger(AccountService.class);
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String VERIFY_EMAIL = "VERIFY_EMAIL";
    private static final String RESET_PASSWORD = "RESET_PASSWORD";

    private final AccountRepository repository;
    private final PasswordEncoder passwords;
    private final AccountMailer mailer;
    private final String dummyHash;

    public AccountService(AccountRepository repository, PasswordEncoder passwords, AccountMailer mailer) {
        this.repository = repository;
        this.passwords = passwords;
        this.mailer = mailer;
        this.dummyHash = passwords.encode(UUID.randomUUID().toString());
    }

    @Transactional
    public AccountView register(RegisterRequest request) {
        String email = normalizeEmail(request.email());
        validatePasswordBytes(request.password());
        try {
            UUID id = repository.createClient(email, passwords.encode(request.password()), request.displayName().trim());
            issueToken(id, email, VERIFY_EMAIL);
            return new AccountView(id, email, request.displayName().trim(), repository.roles(id), false);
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
    public ClientProfileView profile(UUID userId) {
        var profile = repository.clientProfile(userId);
        if (profile == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Client profile not found");
        return new ClientProfileView(profile.displayName(), profile.email(), profile.emailVerified(),
                profile.language(), profile.timezone());
    }

    @Transactional
    public ClientProfileView updateProfile(UUID userId, ClientProfileRequest request) {
        String name = request.displayName().trim();
        String language = request.language().trim();
        String timezone = request.timezone().trim();
        if (name.isEmpty()) throw new ProfileFieldError("displayName", "Invalid display name");
        if (!language.matches("[a-z]{2,3}(-[A-Z]{2})?"))
            throw new ProfileFieldError("language", "Invalid language");
        try {
            ZoneId.of(timezone);
        } catch (DateTimeException invalid) {
            throw new ProfileFieldError("timezone", "Invalid timezone");
        }
        var previous = repository.clientProfile(userId);
        if (previous == null)
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Client profile not found");
        if (!previous.displayName().equals(name) || !previous.language().equals(language)
                || !previous.timezone().equals(timezone)) {
            repository.updateClientProfile(userId, name, language, timezone);
            repository.auditProfile(userId, previous.language(), previous.timezone(), language, timezone);
        }
        return profile(userId);
    }

    @Transactional(readOnly = true)
    public boolean active(AccountSession session) {
        var account = repository.findById(session.id());
        return account != null && "ACTIVE".equals(account.status()) && account.authVersion() == session.authVersion();
    }

    @Transactional
    public void requestConfirmation(UUID userId) {
        if (!repository.lockAccount(userId)) return;
        var account = repository.findById(userId);
        if (account != null && "ACTIVE".equals(account.status()) && !account.emailVerified()) {
            issueToken(userId, account.email(), VERIFY_EMAIL);
        }
    }

    @Transactional(noRollbackFor = {InvalidToken.class, ResponseStatusException.class})
    public void confirmEmail(String email, String token) {
        String normalizedEmail = normalizeEmail(email);
        var account = repository.findByEmail(normalizedEmail);
        if (account != null) repository.lockAccount(account.id());
        String limitKey = sha256("confirm-email:" + normalizedEmail);
        var limit = repository.lockLimit(limitKey);
        if (limit.lockedUntil() != null && limit.lockedUntil().isAfter(Instant.now())) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Too many confirmation attempts");
        }
        if (account != null) account = repository.findById(account.id());
        var stored = account == null ? null : repository.activeConfirmation(account.id());
        boolean valid = account != null && "ACTIVE".equals(account.status()) && !account.emailVerified()
                && stored != null && stored.expiresAt().isAfter(Instant.now())
                && MessageDigest.isEqual(stored.hash().getBytes(StandardCharsets.UTF_8),
                    confirmationHash(account.id(), stored.id(), token).getBytes(StandardCharsets.UTF_8));
        if (!valid) {
            int failures = (limit.lockedUntil() == null ? limit.failedAttempts() : 0) + 1;
            repository.recordFailure(limitKey, failures, failures >= 5);
            if (failures >= 5) {
                throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Too many confirmation attempts");
            }
            throw new InvalidToken();
        }
        repository.verifyEmail(account.id());
        repository.consumeTokens(account.id(), VERIFY_EMAIL);
        repository.clearFailures(limitKey);
    }

    @Transactional
    public void requestPasswordReset(String email) {
        if (!mailer.configured()) return;
        var account = repository.findByEmail(normalizeEmail(email));
        if (account == null || !"ACTIVE".equals(account.status())) return;
        if (!repository.lockAccount(account.id())) return;
        account = repository.findById(account.id());
        if (account != null && "ACTIVE".equals(account.status())) {
            issueToken(account.id(), account.email(), RESET_PASSWORD);
        }
    }

    @Transactional
    public void resetPassword(ResetPasswordRequest request) {
        validatePasswordBytes(request.password());
        var stored = validToken(request.token(), RESET_PASSWORD);
        var account = repository.findById(stored.userId());
        if (account == null || !"ACTIVE".equals(account.status())) throw new InvalidToken();
        repository.resetPassword(account.id(), passwords.encode(request.password()));
        repository.consumeTokens(account.id(), RESET_PASSWORD);
        repository.clearFailures(sha256(normalizeEmail(account.email())));
    }

    private AccountRepository.Token validToken(String token, String purpose) {
        String hash = sha256(token);
        var found = repository.findToken(hash, purpose, false);
        if (found == null) throw new InvalidToken();
        if (!repository.lockAccount(found.userId())) throw new InvalidToken();
        var locked = repository.findToken(hash, purpose, true);
        if (locked == null || locked.consumedAt() != null || !locked.expiresAt().isAfter(Instant.now())) {
            throw new InvalidToken();
        }
        return locked;
    }

    private void issueToken(UUID userId, String email, String purpose) {
        if (!mailer.configured()) return;
        var createdAt = repository.activeTokenCreatedAt(userId, purpose);
        if (createdAt != null && createdAt.plus(Duration.ofMinutes(1)).isAfter(Instant.now())) return;
        byte[] random = new byte[32];
        RANDOM.nextBytes(random);
        String token = VERIFY_EMAIL.equals(purpose)
                ? String.format(Locale.ROOT, "%06d", RANDOM.nextInt(1_000_000))
                : Base64.getUrlEncoder().withoutPadding().encodeToString(random);
        UUID tokenId = UUID.randomUUID();
        String hash = VERIFY_EMAIL.equals(purpose) ? confirmationHash(userId, tokenId, token) : sha256(token);
        repository.replaceToken(tokenId, userId, purpose, hash, VERIFY_EMAIL.equals(purpose) ? 10 : 15);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCommit() {
                try {
                    mailer.send(email, purpose, token);
                } catch (TaskRejectedException rejected) {
                    log.warn("Account email queue is full");
                }
            }
        });
    }

    private void validatePasswordBytes(String password) {
        if (password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new IllegalArgumentException("Password exceeds 72 UTF-8 bytes");
        }
    }

    private String confirmationHash(UUID userId, UUID tokenId, String code) {
        return sha256(userId + ":" + tokenId + ":" + code);
    }

    private AccountView view(AccountRepository.Account account) {
        return new AccountView(account.id(), account.email(), account.displayName(), repository.roles(account.id()),
                account.emailVerified());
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
