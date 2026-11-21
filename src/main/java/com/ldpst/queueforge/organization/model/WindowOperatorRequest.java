package com.ldpst.queueforge.organization.model;

import java.util.UUID;

import jakarta.validation.constraints.NotNull;

public record WindowOperatorRequest(@NotNull UUID membershipId) {
}
