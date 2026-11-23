package com.ldpst.queueforge.ticket.service;

import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import com.ldpst.queueforge.common.PageBounds;
import com.ldpst.queueforge.common.PageResult;
import com.ldpst.queueforge.ticket.model.BranchBoard;
import com.ldpst.queueforge.ticket.model.TicketDetails;
import com.ldpst.queueforge.ticket.model.TicketListItem;
import com.ldpst.queueforge.ticket.repository.TicketReadRepository;

@Service
public class TicketReadService {
    public static class NotFound extends RuntimeException { }

    private final TicketReadRepository repository;

    public TicketReadService(TicketReadRepository repository) {
        this.repository = repository;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public TicketDetails details(UUID actor, UUID ticketId) {
        var ticket = repository.ownedDetails(actor, ticketId);
        if (ticket == null) throw new NotFound();
        if (!ticket.status().equals("WAITING")) return ticket.withEstimate(null, null, "NOT_WAITING");
        var estimate = repository.estimate(ticketId);
        if (!estimate.currentBusinessDay()) {
            return ticket.withEstimate(null, null, "OUTSIDE_BUSINESS_DAY");
        }
        if (!estimate.queueActive()) return ticket.withEstimate(estimate.position(), null, "QUEUE_INACTIVE");
        if (estimate.openWindows() == 0) return ticket.withEstimate(estimate.position(), null, "NO_OPEN_WINDOW");
        if (estimate.durationMinutes() == null) return ticket.withEstimate(estimate.position(), null, "NO_DURATION_DATA");
        long remaining = Math.max(0, estimate.position() - estimate.freeWindows());
        long minutes = (remaining * estimate.durationMinutes() + estimate.openWindows() - 1)
                / estimate.openWindows();
        return ticket.withEstimate(estimate.position(), minutes, null);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageResult<TicketListItem> owned(UUID actor, String scope, String status, int page, int size) {
        var bounds = PageBounds.of(page, size);
        String statuses = statuses(scope, status);
        return new PageResult<>(repository.owned(actor, statuses, bounds.size(), bounds.offset()),
                page, size, repository.countOwned(actor, statuses));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public BranchBoard board(UUID organizationId, UUID branchId, int page, int size) {
        var bounds = PageBounds.of(page, size);
        var scope = repository.boardScope(organizationId, branchId);
        if (scope == null) throw new NotFound();
        return new BranchBoard(scope.organizationId(), scope.branchId(), scope.branchName(),
                scope.timezone(), scope.businessDate(), scope.asOf(),
                new PageResult<>(repository.services(branchId, scope.businessDate(), bounds.size(), bounds.offset()),
                        page, size, repository.countServices(branchId)),
                new PageResult<>(repository.windows(branchId, scope.businessDate(), bounds.size(), bounds.offset()),
                        page, size, repository.countWindows(branchId)),
                new PageResult<>(repository.waiting(branchId, scope.businessDate(), bounds.size(), bounds.offset()),
                        page, size, repository.countWaiting(branchId, scope.businessDate())));
    }

    private String statuses(String scope, String status) {
        Set<String> allowed = switch (scope) {
            case "active" -> Set.of("WAITING", "CALLED", "IN_SERVICE");
            case "history" -> Set.of("COMPLETED", "CANCELLED", "SKIPPED", "EXPIRED");
            default -> throw new IllegalArgumentException("Invalid ticket scope");
        };
        if (status == null) return switch (scope) {
            case "active" -> "'WAITING','CALLED','IN_SERVICE'";
            default -> "'COMPLETED','CANCELLED','SKIPPED','EXPIRED'";
        };
        if (!allowed.contains(status)) {
            throw new IllegalArgumentException("Invalid ticket status");
        }
        return "'" + status + "'";
    }
}
