package com.ldpst.queueforge.organization.model;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

public record QueueServiceRequest(
        @NotBlank @Pattern(regexp = "[A-Za-z0-9_-]{1,32}") String code,
        @NotBlank @Size(max = 255) String name,
        @Size(max = 2000) String description,
        @Positive Integer avgServiceTimeMinutes) {
}
