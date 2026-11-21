package com.ldpst.queueforge.organization.model;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

public record WindowRequest(@NotNull @Positive Integer number, @Size(max = 255) String name) {
}
