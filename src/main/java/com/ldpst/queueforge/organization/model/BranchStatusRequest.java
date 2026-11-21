package com.ldpst.queueforge.organization.model;

import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.NotNull;

public record BranchStatusRequest(@NotNull @Pattern(regexp = "ACTIVE|DISABLED") String status) {
}
