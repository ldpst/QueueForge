package com.ldpst.queueforge.catalog.model;

import java.util.UUID;

public record BranchSummary(UUID id, String name, String address, String timezone) {
}
