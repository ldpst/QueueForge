package com.ldpst.queueforge.ticket.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.ldpst.queueforge.ticket.model.TicketIssueRequest;
import com.ldpst.queueforge.ticket.model.TicketView;
import com.ldpst.queueforge.ticket.repository.ClientTicketRepository;
import com.ldpst.queueforge.ticket.repository.QueueCommandRepository;
import com.ldpst.queueforge.ticket.repository.StoredOperationException;

@Service
public class ClientTicketService {
    public enum ProblemKind { NOT_FOUND, NOT_ACCEPTING, CONFLICT, INVALID_KEY }

    public static class Problem extends RuntimeException {
        private final ProblemKind kind;
        public Problem(ProblemKind kind) { this.kind = kind; }
        public ProblemKind kind() { return kind; }
    }

    private final ClientTicketRepository access;
    private final QueueCommandRepository commands;

    public ClientTicketService(ClientTicketRepository access, QueueCommandRepository commands) {
        this.access = access;
        this.commands = commands;
    }

    @Transactional
    public TicketView issue(UUID actor, TicketIssueRequest request, String key) {
        if (key == null || key.isBlank() || key.length() > 128 || !key.matches("[A-Za-z0-9._:-]+")) {
            throw new Problem(ProblemKind.INVALID_KEY);
        }
        String hash = hash(request.branchId() + ":" + request.serviceId());
        if (!access.claim(actor, key, hash)) {
            var saved = access.saved(actor, key);
            if (saved == null || !saved.hash().equals(hash) || saved.ticketId() == null) {
                throw new Problem(ProblemKind.CONFLICT);
            }
            var original = commands.ownedTicket(saved.ticketId(), actor);
            if (original == null) throw new Problem(ProblemKind.CONFLICT);
            return TicketView.issued(original);
        }
        UUID profile = access.clientProfile(actor);
        if (profile == null) throw new Problem(ProblemKind.NOT_FOUND);
        if (!access.activeService(request.branchId(), request.serviceId())) {
            throw new Problem(ProblemKind.NOT_FOUND);
        }
        if (!access.acceptingService(request.branchId(), request.serviceId())) {
            throw new Problem(ProblemKind.NOT_ACCEPTING);
        }
        commands.setActor(actor);
        try {
            var ticket = commands.issueTicket(request.branchId(), request.serviceId(), 0, profile, Instant.now());
            access.complete(actor, key, ticket.id());
            return TicketView.issued(ticket);
        } catch (StoredOperationException error) {
            throw new Problem(error.kind() == StoredOperationException.Kind.CONFLICT
                    ? ProblemKind.CONFLICT : ProblemKind.NOT_FOUND);
        }
    }

    @Transactional(readOnly = true)
    public TicketView own(UUID actor, UUID ticketId) {
        var ticket = commands.ownedTicket(ticketId, actor);
        if (ticket == null) throw new Problem(ProblemKind.NOT_FOUND);
        return TicketView.from(ticket);
    }

    @Transactional
    public TicketView cancel(UUID actor, UUID ticketId) {
        commands.setActor(actor);
        try {
            return TicketView.from(commands.cancelClientTicket(ticketId, actor, Instant.now()));
        } catch (StoredOperationException error) {
            throw new Problem(error.kind() == StoredOperationException.Kind.INVALID
                    ? ProblemKind.CONFLICT : ProblemKind.NOT_FOUND);
        }
    }

    private String hash(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
