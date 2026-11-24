package com.ldpst.queueforge.notification.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.ldpst.queueforge.account.repository.AccountRepository;
import com.ldpst.queueforge.notification.model.PreferenceRequest;
import com.ldpst.queueforge.notification.model.PreferenceView;
import com.ldpst.queueforge.notification.model.TelegramBindingView;
import com.ldpst.queueforge.notification.model.TelegramLinkView;
import com.ldpst.queueforge.notification.repository.NotificationRepository;

@Service
public class NotificationService {
    public enum ProblemKind { BAD_REQUEST, NOT_FOUND, CONFLICT, RATE_LIMIT, UNAVAILABLE }
    public static class Failure extends RuntimeException {
        private final ProblemKind kind;
        public Failure(ProblemKind kind, String detail) { super(detail); this.kind = kind; }
        public ProblemKind kind() { return kind; }
    }
    public record WebhookReply(long chatId, String text) { }

    private static final Set<String> CHANNELS = Set.of("EMAIL", "TELEGRAM");
    private static final Set<String> EVENTS = Set.of("TICKET_ISSUED", "TICKET_CALLED",
            "TICKET_CANCELLED", "QUEUE_ADVANCED");
    private static final String LINK_TELEGRAM = "LINK_TELEGRAM";
    private static final SecureRandom RANDOM = new SecureRandom();

    private final NotificationRepository repository;
    private final AccountRepository accounts;
    private final String botUsername;
    private final String webhookSecret;

    public NotificationService(NotificationRepository repository, AccountRepository accounts,
                               @Value("${TELEGRAM_BOT_USERNAME:}") String botUsername,
                               @Value("${TELEGRAM_WEBHOOK_SECRET:}") String webhookSecret) {
        this.repository = repository;
        this.accounts = accounts;
        this.botUsername = botUsername;
        this.webhookSecret = webhookSecret;
    }

    @Transactional(readOnly = true)
    public List<PreferenceView> preferences(UUID userId, UUID organizationId) {
        var profileId = profile(userId, false);
        checkOrganization(organizationId);
        return List.of(view(userId, profileId, organizationId, "EMAIL"),
                view(userId, profileId, organizationId, "TELEGRAM"));
    }

    @Transactional
    public PreferenceView save(UUID userId, String channel, PreferenceRequest request) {
        channel(channel);
        if (request.enabled() == null || request.events() == null || request.events().size() > EVENTS.size()
                || request.events().stream().anyMatch(event -> event == null || !EVENTS.contains(event))
                || request.events().stream().distinct().count() != request.events().size()
                || (request.enabled() && request.events().isEmpty())) {
            throw fail(ProblemKind.BAD_REQUEST, "Invalid enabled flag or event list");
        }
        checkOrganization(request.organizationId());
        var profileId = profile(userId, true);
        var before = repository.preference(profileId, request.organizationId(), channel);
        repository.savePreference(profileId, request.organizationId(), channel,
                request.enabled(), request.events());
        var after = repository.preference(profileId, request.organizationId(), channel);
        if (!java.util.Objects.equals(before, after))
            repository.auditPreference(userId, request.organizationId(), "NOTIFICATION_PREFERENCE_SAVED",
                    channel, before, after);
        return view(userId, profileId, request.organizationId(), channel);
    }

    @Transactional
    public void delete(UUID userId, String channel, UUID organizationId) {
        channel(channel);
        checkOrganization(organizationId);
        var profileId = profile(userId, true);
        var before = repository.preference(profileId, organizationId, channel);
        repository.deletePreference(profileId, organizationId, channel);
        if (before != null)
            repository.auditPreference(userId, organizationId, "NOTIFICATION_PREFERENCE_DELETED",
                    channel, before, null);
    }

    @Transactional(readOnly = true)
    public TelegramBindingView telegram(UUID userId) {
        var binding = repository.binding(profile(userId, false));
        return new TelegramBindingView(binding != null, binding == null ? null : binding.username());
    }

    @Transactional
    public TelegramLinkView link(UUID userId) {
        if (!botUsername.matches("[A-Za-z0-9_]{5,32}") || webhookSecret.isBlank()) {
            throw fail(ProblemKind.UNAVAILABLE, "Telegram integration is not configured");
        }
        accounts.lockAccount(userId);
        var profileId = profile(userId, true);
        if (repository.binding(profileId) != null) throw fail(ProblemKind.CONFLICT, "Telegram is already linked");
        var createdAt = accounts.activeTokenCreatedAt(userId, LINK_TELEGRAM);
        if (createdAt != null && createdAt.plus(Duration.ofMinutes(1)).isAfter(Instant.now())) {
            throw fail(ProblemKind.RATE_LIMIT, "Try again in one minute");
        }
        byte[] random = new byte[32];
        RANDOM.nextBytes(random);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(random);
        accounts.replaceToken(userId, LINK_TELEGRAM, sha256(token), 15);
        return new TelegramLinkView("https://t.me/" + botUsername + "?start=" + token,
                Instant.now().plus(Duration.ofMinutes(15)));
    }

    @Transactional
    public void unlink(UUID userId) {
        accounts.lockAccount(userId);
        var profileId = profile(userId, true);
        boolean linked = repository.binding(profileId) != null;
        repository.unlink(profileId);
        if (linked) repository.auditBinding(userId, "TELEGRAM_UNLINKED");
        accounts.consumeTokens(userId, LINK_TELEGRAM);
    }

    public boolean validWebhookSecret(String supplied) {
        return !webhookSecret.isBlank() && supplied != null
                && MessageDigest.isEqual(webhookSecret.getBytes(StandardCharsets.UTF_8),
                supplied.getBytes(StandardCharsets.UTF_8));
    }

    @Transactional
    public WebhookReply webhook(Map<String, Object> update) {
        if (update == null) return null;
        var message = object(update.get("message"));
        var chat = object(message.get("chat"));
        var from = object(message.get("from"));
        if (!"private".equals(chat.get("type")) || !(chat.get("id") instanceof Number chatNumber)
                || !(from.get("id") instanceof Number fromNumber) || Boolean.TRUE.equals(from.get("is_bot"))) return null;
        long chatId = chatNumber.longValue();
        if (chatId <= 0 || fromNumber.longValue() != chatId) return null;
        String text = message.get("text") instanceof String value ? value : "";
        if (!text.matches("/start [A-Za-z0-9_-]{43}")) return null;
        String hash = sha256(text.substring(7));
        var token = accounts.findToken(hash, LINK_TELEGRAM, false);
        if (token == null || !accounts.lockAccount(token.userId())) return null;
        token = accounts.findToken(hash, LINK_TELEGRAM, true);
        if (token == null || token.consumedAt() != null || !token.expiresAt().isAfter(Instant.now())) return null;
        var account = accounts.findById(token.userId());
        if (account == null || !"ACTIVE".equals(account.status())) return null;
        var profileId = profile(token.userId(), true);
        String username = from.get("username") instanceof String value ? value : "";
        if (username.length() > 64) username = username.substring(0, 64);
        if (!repository.bind(profileId, chatId, username.isBlank() ? null : username)) return null;
        repository.auditBinding(token.userId(), "TELEGRAM_LINKED");
        accounts.consumeTokens(token.userId(), LINK_TELEGRAM);
        return new WebhookReply(chatId, "Telegram привязан к QueueForge.");
    }

    private PreferenceView view(UUID userId, UUID profileId, UUID organizationId, String channel) {
        var preference = repository.preference(profileId, organizationId, channel);
        String source = preference == null ? "DEFAULT" : organizationId == null ? "GLOBAL" : "ORGANIZATION";
        if (preference == null && organizationId != null) {
            preference = repository.preference(profileId, null, channel);
            if (preference != null) source = "GLOBAL";
        }
        boolean ready = "EMAIL".equals(channel) ? accounts.findById(userId).emailVerified()
                : repository.binding(profileId) != null;
        return new PreferenceView(channel, organizationId, preference != null && preference.enabled(),
                preference == null ? List.of() : preference.events(), source, ready);
    }

    private UUID profile(UUID userId, boolean lock) {
        UUID id = repository.clientProfile(userId, lock);
        if (id == null) throw fail(ProblemKind.NOT_FOUND, "Client profile not found");
        return id;
    }

    private void checkOrganization(UUID id) {
        if (id != null && !repository.organizationExists(id))
            throw fail(ProblemKind.NOT_FOUND, "Organization not found");
    }

    private void channel(String channel) {
        if (!CHANNELS.contains(channel)) throw fail(ProblemKind.BAD_REQUEST, "Unsupported channel");
    }

    private static Failure fail(ProblemKind kind, String detail) { return new Failure(kind, detail); }

    private static Map<?, ?> object(Object value) {
        return value instanceof Map<?, ?> map ? map : Map.of();
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }
}
