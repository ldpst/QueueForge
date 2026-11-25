package com.ldpst.queueforge.common;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
public class SpaController {
    @GetMapping({"/login", "/register", "/password/forgot", "/password/reset", "/email/confirm",
            "/app/tickets", "/app/tickets/{ticketId}", "/app/analytics", "/app/profile", "/app/notifications",
            "/admin/organizations", "/admin/organizations/{organizationId}",
            "/admin/organizations/{organizationId}/branches/{branchId}",
            "/admin/organizations/{organizationId}/staff", "/staff/invitations/accept",
            "/operator", "/operator/windows/{windowId}",
            "/admin/organizations/{organizationId}/analytics", "/admin/organizations/{organizationId}/audit",
            "/system/users", "/system/organizations", "/system/audit", "/system/metrics",
            "/organizations/{organizationId}",
            "/organizations/{organizationId}/branches/{branchId}",
            "/organizations/{organizationId}/branches/{branchId}/services/{serviceId}",
            "/organizations/{organizationId}/branches/{branchId}/board"})
    public String frontend() {
        return "forward:/index.html";
    }
}
