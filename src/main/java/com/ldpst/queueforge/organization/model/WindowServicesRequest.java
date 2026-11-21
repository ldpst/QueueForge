package com.ldpst.queueforge.organization.model;

import java.util.List;
import java.util.UUID;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record WindowServicesRequest(@NotNull @Size(max = 100) List<@NotNull UUID> serviceIds) {
}
