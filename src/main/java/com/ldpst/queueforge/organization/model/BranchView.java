package com.ldpst.queueforge.organization.model;

import java.util.UUID;

public record BranchView(UUID id, String name, String address, String timezone, String status) {
}
