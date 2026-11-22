package com.ldpst.queueforge.ticket.controller;

import java.util.UUID;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.ldpst.queueforge.account.model.AccountSession;
import com.ldpst.queueforge.organization.model.WindowStatusRequest;
import com.ldpst.queueforge.organization.model.WindowView;
import com.ldpst.queueforge.ticket.model.TicketSkipRequest;
import com.ldpst.queueforge.ticket.model.TicketView;
import com.ldpst.queueforge.ticket.service.OperatorTicketService;

@RestController
@RequestMapping("/api/v1/operator/windows/{windowId}")
public class OperatorTicketController {
    private final OperatorTicketService tickets;

    public OperatorTicketController(OperatorTicketService tickets) {
        this.tickets = tickets;
    }

    @PutMapping("/status")
    public WindowView status(@PathVariable UUID windowId, @Valid @RequestBody WindowStatusRequest request,
                             Authentication authentication) {
        return tickets.status(actor(authentication), windowId, request.status(), request.reason());
    }

    @PostMapping("/call")
    public ResponseEntity<TicketView> call(@PathVariable UUID windowId,
                                           @RequestParam(required = false) UUID serviceId,
                                           Authentication authentication) {
        var ticket = tickets.call(actor(authentication), windowId, serviceId);
        return ticket == null ? ResponseEntity.noContent().build() : ResponseEntity.ok(ticket);
    }

    @PostMapping("/tickets/{ticketId}/start")
    public TicketView start(@PathVariable UUID windowId, @PathVariable UUID ticketId,
                            Authentication authentication) {
        return tickets.start(actor(authentication), windowId, ticketId);
    }

    @PostMapping("/tickets/{ticketId}/complete")
    public TicketView complete(@PathVariable UUID windowId, @PathVariable UUID ticketId,
                               Authentication authentication) {
        return tickets.complete(actor(authentication), windowId, ticketId);
    }

    @PostMapping("/tickets/{ticketId}/skip")
    public TicketView skip(@PathVariable UUID windowId, @PathVariable UUID ticketId,
                           @Valid @RequestBody(required = false) TicketSkipRequest request,
                           Authentication authentication) {
        return tickets.skip(actor(authentication), windowId, ticketId,
                request == null ? null : request.reason());
    }

    @ExceptionHandler(OperatorTicketService.Problem.class)
    public ProblemDetail ticketProblem(OperatorTicketService.Problem error) {
        return switch (error.kind()) {
            case NOT_FOUND -> ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND,
                    "Assigned window or ticket not found");
            case INVALID_STATE -> ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
                    "Window or ticket is in an invalid state");
            case ACTIVE_TICKET -> ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
                    "Window has an active ticket");
        };
    }

    private UUID actor(Authentication authentication) {
        return ((AccountSession) authentication.getPrincipal()).id();
    }
}
