package com.ldpst.queueforge.ticket.service;

import java.time.Instant;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.ldpst.queueforge.organization.model.WindowView;
import com.ldpst.queueforge.organization.repository.ConfigurationRepository;
import com.ldpst.queueforge.ticket.model.TicketView;
import com.ldpst.queueforge.ticket.repository.OperatorTicketRepository;
import com.ldpst.queueforge.ticket.repository.QueueCommandRepository;
import com.ldpst.queueforge.ticket.repository.StoredOperationException;

@Service
public class OperatorTicketService {
    public enum ProblemKind { NOT_FOUND, INVALID_STATE, ACTIVE_TICKET }

    public static class Problem extends RuntimeException {
        private final ProblemKind kind;
        public Problem(ProblemKind kind) { this.kind = kind; }
        public ProblemKind kind() { return kind; }
    }

    private record Window(UUID membershipId, UUID branchId, WindowView view) { }

    private final OperatorTicketRepository operators;
    private final ConfigurationRepository configuration;
    private final QueueCommandRepository commands;

    public OperatorTicketService(OperatorTicketRepository operators, ConfigurationRepository configuration,
                                 QueueCommandRepository commands) {
        this.operators = operators;
        this.configuration = configuration;
        this.commands = commands;
    }

    @Transactional
    public WindowView status(UUID actor, UUID windowId, String status, String reason) {
        var window = window(actor, windowId);
        if (window.view().status().equals(status)) return window.view();
        if (!status.equals("OPEN") && configuration.hasActiveTicket(windowId)) {
            throw new Problem(ProblemKind.ACTIVE_TICKET);
        }
        commands.setActor(actor);
        try {
            commands.setOperatorWindowStatus(windowId, status, window.membershipId(), reason, Instant.now());
        } catch (StoredOperationException error) {
            throw new Problem(ProblemKind.INVALID_STATE);
        }
        return configuration.window(window.branchId(), windowId);
    }

    @Transactional
    public TicketView call(UUID actor, UUID windowId, UUID serviceId) {
        var window = window(actor, windowId);
        if (!window.view().status().equals("OPEN")) throw new Problem(ProblemKind.INVALID_STATE);
        if (serviceId != null && !operators.activeAssignedService(windowId, serviceId)) {
            throw new Problem(ProblemKind.NOT_FOUND);
        }
        commands.setActor(actor);
        try {
            return TicketView.from(commands.callNextTicket(windowId, serviceId, Instant.now()));
        } catch (StoredOperationException error) {
            if (error.kind() == StoredOperationException.Kind.EMPTY_QUEUE) return null;
            throw new Problem(error.kind() == StoredOperationException.Kind.CONFLICT
                    ? ProblemKind.ACTIVE_TICKET : ProblemKind.INVALID_STATE);
        }
    }

    @Transactional
    public TicketView start(UUID actor, UUID windowId, UUID ticketId) {
        return transition(actor, windowId, ticketId, "CALLED", "IN_SERVICE", null);
    }

    @Transactional
    public TicketView complete(UUID actor, UUID windowId, UUID ticketId) {
        return transition(actor, windowId, ticketId, "IN_SERVICE", "COMPLETED", null);
    }

    @Transactional
    public TicketView skip(UUID actor, UUID windowId, UUID ticketId, String reason) {
        return transition(actor, windowId, ticketId, "CALLED", "SKIPPED", reason);
    }

    private TicketView transition(UUID actor, UUID windowId, UUID ticketId,
                                  String expected, String target, String reason) {
        window(actor, windowId);
        String state = operators.lockTicketStatus(windowId, ticketId);
        if (state == null) throw new Problem(ProblemKind.NOT_FOUND);
        if (!state.equals(expected)) throw new Problem(ProblemKind.INVALID_STATE);
        commands.setActor(actor);
        try {
            return TicketView.from(commands.transitionTicket(ticketId, target, reason, actor, Instant.now()));
        } catch (StoredOperationException error) {
            throw new Problem(ProblemKind.INVALID_STATE);
        }
    }

    private Window window(UUID actor, UUID windowId) {
        var access = operators.access(actor, windowId);
        if (access == null) throw new Problem(ProblemKind.NOT_FOUND);
        var view = configuration.lockWindow(access.branchId(), windowId);
        if (view == null) throw new Problem(ProblemKind.NOT_FOUND);
        return new Window(access.membershipId(), access.branchId(), view);
    }
}
