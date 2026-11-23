package com.ldpst.queueforge.ticket.controller;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.ldpst.queueforge.account.model.AccountSession;
import com.ldpst.queueforge.common.PageResult;
import com.ldpst.queueforge.ticket.model.BranchBoard;
import com.ldpst.queueforge.ticket.model.TicketDetails;
import com.ldpst.queueforge.ticket.model.TicketListItem;
import com.ldpst.queueforge.ticket.service.TicketReadService;

@RestController
public class TicketReadController {
    private final TicketReadService tickets;

    public TicketReadController(TicketReadService tickets) {
        this.tickets = tickets;
    }

    @GetMapping("/api/v1/tickets")
    public PageResult<TicketListItem> owned(@RequestParam(defaultValue = "active") String scope,
                                            @RequestParam(required = false) String status,
                                            @RequestParam(defaultValue = "0") int page,
                                            @RequestParam(defaultValue = "20") int size,
                                            Authentication authentication) {
        return tickets.owned(actor(authentication), scope, status, page, size);
    }

    @GetMapping("/api/v1/organizations/{organizationId}/branches/{branchId}/board")
    public BranchBoard board(@PathVariable UUID organizationId, @PathVariable UUID branchId,
                             @RequestParam(defaultValue = "0") int page,
                             @RequestParam(defaultValue = "20") int size) {
        return tickets.board(organizationId, branchId, page, size);
    }

    @ExceptionHandler(TicketReadService.NotFound.class)
    ProblemDetail missing() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, "Ticket or branch not found");
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ProblemDetail invalid() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Invalid scope, status, page or size");
    }

    private UUID actor(Authentication authentication) {
        return ((AccountSession) authentication.getPrincipal()).id();
    }
}
