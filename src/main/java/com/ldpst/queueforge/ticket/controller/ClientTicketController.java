package com.ldpst.queueforge.ticket.controller;

import java.net.URI;
import java.util.Map;
import java.util.UUID;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import com.ldpst.queueforge.account.model.AccountSession;
import com.ldpst.queueforge.ticket.model.TicketIssueRequest;
import com.ldpst.queueforge.ticket.model.TicketView;
import com.ldpst.queueforge.ticket.service.ClientTicketService;

@RestController
public class ClientTicketController {
    private final ClientTicketService tickets;

    public ClientTicketController(ClientTicketService tickets) {
        this.tickets = tickets;
    }

    @PostMapping("/api/v1/tickets")
    public ResponseEntity<TicketView> issue(@Valid @RequestBody TicketIssueRequest request,
                                            @RequestHeader(value = "Idempotency-Key", required = false) String key,
                                            Authentication authentication) {
        var ticket = tickets.issue(actor(authentication), request, key);
        return ResponseEntity.created(URI.create("/api/v1/tickets/" + ticket.id())).body(ticket);
    }

    @GetMapping("/api/v1/tickets/{ticketId}")
    public TicketView own(@PathVariable UUID ticketId, Authentication authentication) {
        return tickets.own(actor(authentication), ticketId);
    }

    @PostMapping("/api/v1/tickets/{ticketId}/cancel")
    public TicketView cancel(@PathVariable UUID ticketId, Authentication authentication) {
        return tickets.cancel(actor(authentication), ticketId);
    }

    @ExceptionHandler(ClientTicketService.Problem.class)
    public ProblemDetail ticketProblem(ClientTicketService.Problem error) {
        return switch (error.kind()) {
            case NOT_FOUND -> ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, "Ticket or service not found");
            case NOT_ACCEPTING -> ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, "Service is not accepting tickets");
            case CONFLICT -> ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
                    "Active ticket, request key or ticket state conflicts");
            case INVALID_KEY -> {
                var detail = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Invalid Idempotency-Key");
                detail.setProperty("fieldErrors", Map.of("Idempotency-Key", "Use 1–128 letters, digits or ._:-"));
                yield detail;
            }
        };
    }

    private UUID actor(Authentication authentication) {
        return ((AccountSession) authentication.getPrincipal()).id();
    }
}
