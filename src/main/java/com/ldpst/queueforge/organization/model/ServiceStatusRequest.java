package com.ldpst.queueforge.organization.model;

import jakarta.validation.constraints.NotNull;

public record ServiceStatusRequest(@NotNull Boolean active) {
}
