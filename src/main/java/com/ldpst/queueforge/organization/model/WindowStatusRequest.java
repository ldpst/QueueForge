package com.ldpst.queueforge.organization.model;

import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record WindowStatusRequest(
        @NotNull @Pattern(regexp = "OPEN|PAUSED|CLOSED") String status,
        @Size(max = 500) String reason) {
}
