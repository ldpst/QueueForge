package com.ldpst.queueforge.organization.model;

import java.util.UUID;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record StaffInvitationRequest(
        @NotBlank @Email @Size(max = 320) String email,
        @NotNull @Pattern(regexp = "ORG_ADMIN|OPERATOR") String role,
        UUID branchId) {
}
